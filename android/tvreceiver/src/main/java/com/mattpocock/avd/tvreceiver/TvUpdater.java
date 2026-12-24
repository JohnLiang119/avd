package com.mattpocock.avd.tvreceiver;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.PowerManager;
import android.util.Log;

import com.mattpocock.avd.appupdate.ApkInstaller;
import com.mattpocock.avd.appupdate.UpdateHttp;
import com.mattpocock.avd.appupdate.UpdateLogic;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * 電視端自動更新（OpenSpec app-auto-update D4）：每 10 分鐘檢查 GitHub 最新 Release，
 * 有較新的 TVReceiver 或（已安裝時）PrimeKey 就下載；等畫面閒置時依序開系統安裝畫面，用遙控器按「安裝」。
 *
 * 電視是 Android 9，系統不允許免確認安裝；先裝 PrimeKey，再裝自己（裝自己時本程序會被結束，
 * {@link BootReceiver} 收到 MY_PACKAGE_REPLACED 會把服務叫回來）。
 */
final class TvUpdater {

    private static final String TAG = ReceiverService.TAG;

    static final String ACTION_CHECK = "com.mattpocock.avd.tvreceiver.CHECK_UPDATE";
    static final String ACTION_STATUS = "com.mattpocock.avd.tvreceiver.UPDATE_STATUS";
    static final String EXTRA_PACKAGE = "package";
    static final String EXTRA_VERSION = "version";
    static final String PRIME_KEY_PACKAGE = "com.mattpocock.primekey";
    private static final String PERMISSION_DUMP = "android.permission.DUMP";

    private static final long FIRST_DELAY_MS = 2 * 60_000L;
    private static final long INTERVAL_MS = 10 * 60_000L;
    /** 安裝畫面開著等使用者按的最長時間；過了視為沒有在等（使用者可能按了返回）。 */
    private static final long INSTALL_WAIT_MS = 10 * 60_000L;

    private static final String PREFS = "tv_update";
    private static final String KEY_ETAG = "etag";
    private static final String KEY_RELEASE_JSON = "releaseJson";
    private static final String KEY_DECLINED_VERSION = "declinedVersion";
    private static final String KEY_DECLINED_AT = "declinedAt";
    private static final String KEY_FAILED_AT = "failedAt";

    static volatile TvUpdater instance;

    private static final class Item {
        final String pkg;
        final String label;
        final File apk;

        Item(String pkg, String label, File apk) {
            this.pkg = pkg;
            this.label = label;
            this.apk = apk;
        }
    }

    private final Context context;
    private final SharedPreferences prefs;
    private HandlerThread thread;
    private Handler handler;
    private BroadcastReceiver checkReceiver;

    // 以下只在 handler 執行緒存取
    private final ArrayDeque<Item> queue = new ArrayDeque<>();
    private String queueVersion = "";
    private long installingSince;
    private String lastLog = "";

    TvUpdater(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    void start() {
        thread = new HandlerThread("avd-update");
        thread.start();
        handler = new Handler(thread.getLooper());
        instance = this;
        handler.postDelayed(this::tick, FIRST_DELAY_MS);
        registerCheckReceiver();
    }

    void stop() {
        instance = null;
        if (checkReceiver != null) {
            try {
                context.unregisterReceiver(checkReceiver);
            } catch (Exception ignored) {
            }
            checkReceiver = null;
        }
        if (thread != null) thread.quitSafely();
    }

    /** adb：am broadcast -a com.mattpocock.avd.tvreceiver.CHECK_UPDATE（需要 DUMP 權限）。 */
    private void registerCheckReceiver() {
        checkReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                Log.i(TAG, "自動更新：收到立即檢查指令");
                lastLog = "";
                check();
            }
        };
        IntentFilter filter = new IntentFilter(ACTION_CHECK);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(checkReceiver, filter, PERMISSION_DUMP, handler, Context.RECEIVER_EXPORTED);
            } else {
                context.registerReceiver(checkReceiver, filter, PERMISSION_DUMP, handler);
            }
        } catch (Exception e) {
            checkReceiver = null;
            Log.w(TAG, "自動更新：無法註冊立即檢查指令：" + e);
        }
    }

    private void tick() {
        try {
            check();
        } catch (Exception e) {
            Log.w(TAG, "自動更新：檢查發生錯誤", e);
        }
        if (handler != null) handler.postDelayed(this::tick, INTERVAL_MS);
    }

    /** 只在內容改變時寫 log，避免每 10 分鐘洗版。 */
    private void log(String msg) {
        if (msg.equals(lastLog)) return;
        lastLog = msg;
        Log.i(TAG, "自動更新：" + msg);
    }

    private void check() {
        long now = System.currentTimeMillis();
        if (installingSince > 0) {
            if (now - installingSince < INSTALL_WAIT_MS) return; // 安裝畫面開著，等使用者按
            log("安裝畫面沒有回應，下次重新開始");
            installingSince = 0;
            queue.clear();
        }
        UpdateLogic.Release release;
        try {
            UpdateHttp.Latest latest = UpdateHttp.fetchLatest(prefs.getString(KEY_ETAG, null));
            String json = latest.notModified ? prefs.getString(KEY_RELEASE_JSON, null) : latest.body;
            if (json == null) {
                prefs.edit().remove(KEY_ETAG).apply();
                return;
            }
            if (!latest.notModified) {
                prefs.edit().putString(KEY_ETAG, latest.etag).putString(KEY_RELEASE_JSON, json).apply();
            }
            release = UpdateLogic.parseRelease(json);
        } catch (Exception e) {
            log("檢查失敗（" + e.getMessage() + "）");
            return;
        }
        if (release == null) return;

        List<Item> items = new ArrayList<>();
        // 先 PrimeKey、後自己：裝自己時本程序會被結束
        addIfNewer(items, release, PRIME_KEY_PACKAGE, "PrimeKey", UpdateLogic.PREFIX_PRIME_KEY);
        addIfNewer(items, release, context.getPackageName(), "TVReceiver", UpdateLogic.PREFIX_TV_RECEIVER);
        if (items.isEmpty()) {
            log("已是最新 v" + ApkInstaller.installedVersion(context, context.getPackageName()));
            clearCache();
            return;
        }
        if (!UpdateLogic.backoffElapsed(prefs.getLong(KEY_FAILED_AT, 0), UpdateLogic.FAILURE_BACKOFF_MS, now)) return;
        if (release.version.equals(prefs.getString(KEY_DECLINED_VERSION, ""))
                && !UpdateLogic.backoffElapsed(prefs.getLong(KEY_DECLINED_AT, 0), UpdateLogic.DECLINE_BACKOFF_MS, now)) {
            log("v" + release.version + " 已按過取消，6 小時後再問");
            return;
        }
        String busy = busyReason();
        if (busy != null) {
            log("v" + release.version + " 已下載，等畫面閒置時安裝（" + busy + "）");
            return;
        }
        queue.clear();
        queue.addAll(items);
        queueVersion = release.version;
        installNext();
    }

    /** 已安裝且較舊才加入；下載並驗證，失敗只記 log。 */
    private void addIfNewer(List<Item> items, UpdateLogic.Release release, String pkg, String label, String prefix) {
        String installed = ApkInstaller.installedVersion(context, pkg);
        if (!UpdateLogic.isNewer(release.version, installed)) return;
        UpdateLogic.Asset asset = UpdateLogic.pickAsset(release, prefix);
        if (asset == null) {
            log("v" + release.version + " 還沒有 " + label + " 安裝檔");
            return;
        }
        File apk = new File(cacheDir(), UpdateLogic.safeFileName(asset.name));
        try {
            if (!apk.exists() || (asset.size > 0 && apk.length() != asset.size)) {
                Log.i(TAG, "自動更新：下載 " + asset.name + "（目前 v" + installed + "）");
                UpdateHttp.download(asset.url, apk, asset.size, null);
            }
        } catch (Exception e) {
            log("下載 " + asset.name + " 失敗（" + e.getMessage() + "）");
            return;
        }
        String bad = ApkInstaller.verify(context, apk, pkg);
        if (bad != null) {
            log(asset.name + " 無效（" + bad + "）");
            //noinspection ResultOfMethodCallIgnored
            apk.delete();
            return;
        }
        items.add(new Item(pkg, label, apk));
    }

    /** 不適合跳出安裝畫面的原因；可以時回 null。 */
    private String busyReason() {
        PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        if (pm != null && !pm.isInteractive()) return "螢幕關著";
        MemMonitor m = ReceiverService.memMonitor();
        if (m != null && m.isDreaming()) return "螢幕保護中";
        if (ReceiverService.current() != null) return "手機投放中";
        return null;
    }

    private void installNext() {
        Item item = queue.poll();
        if (item == null) {
            installingSince = 0;
            return;
        }
        installingSince = System.currentTimeMillis();
        Intent status = new Intent(context, UpdateStatusReceiver.class)
                .setAction(ACTION_STATUS)
                .putExtra(EXTRA_PACKAGE, item.pkg)
                .putExtra(EXTRA_VERSION, queueVersion);
        try {
            ApkInstaller.commit(context, item.apk, item.pkg, true, ApkInstaller.statusIntent(context, status, 0));
            Log.i(TAG, "自動更新：開啟 " + item.label + " v" + queueVersion + " 的安裝畫面，請用遙控器按「安裝」");
        } catch (Exception e) {
            Log.w(TAG, "自動更新：無法安裝 " + item.label, e);
            prefs.edit().putLong(KEY_FAILED_AT, System.currentTimeMillis()).apply();
            queue.clear();
            installingSince = 0;
        }
    }

    /** 安裝結果（{@link UpdateStatusReceiver} 已處理開確認畫面），在 handler 執行緒更新狀態。 */
    void onStatus(final Intent intent) {
        Handler h = handler;
        if (h == null) return;
        h.post(() -> {
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            String pkg = intent.getStringExtra(EXTRA_PACKAGE);
            String version = intent.getStringExtra(EXTRA_VERSION);
            String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            switch (status) {
                case PackageInstaller.STATUS_PENDING_USER_ACTION:
                    installingSince = System.currentTimeMillis();
                    return;
                case PackageInstaller.STATUS_SUCCESS:
                    Log.i(TAG, "自動更新：" + pkg + " 已更新到 v" + version);
                    installNext();
                    return;
                case PackageInstaller.STATUS_FAILURE_ABORTED:
                    Log.i(TAG, "自動更新：" + pkg + " v" + version + " 安裝已取消，6 小時後再問");
                    prefs.edit().putString(KEY_DECLINED_VERSION, version)
                            .putLong(KEY_DECLINED_AT, System.currentTimeMillis()).apply();
                    break;
                default:
                    Log.w(TAG, "自動更新：" + pkg + " 安裝失敗（" + status + "，" + message + "），1 小時後再試");
                    prefs.edit().putLong(KEY_FAILED_AT, System.currentTimeMillis()).apply();
                    break;
            }
            queue.clear();
            installingSince = 0;
        });
    }

    private File cacheDir() {
        File dir = new File(context.getCacheDir(), "appupdate");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return dir;
    }

    private void clearCache() {
        File[] files = cacheDir().listFiles();
        if (files == null) return;
        for (File f : files) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }
}
