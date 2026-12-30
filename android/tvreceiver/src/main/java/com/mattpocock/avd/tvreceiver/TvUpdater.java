package com.mattpocock.avd.tvreceiver;

import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import com.mattpocock.avd.appupdate.ApkInstaller;
import com.mattpocock.avd.appupdate.UpdateHttp;
import com.mattpocock.avd.appupdate.UpdateLogic;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 電視端自動更新（OpenSpec app-auto-update D4、tv-update-quiet）：每 10 分鐘檢查 GitHub 最新 Release，
 * 有較新的 TVReceiver 或（已安裝且內容有變時）PrimeKey 就下載；等電視閒置時依序開系統安裝畫面，用遙控器按「安裝」。
 *
 * 不打斷看電視（tv-update-quiet）：
 * - 只在前景是桌面或自己的畫面、已停留 3 分鐘、沒有聲音、沒有投放時才開安裝畫面（D1）。
 * - 同一版只問一次：按取消、返回或按 Home 離開後，該版不再自動詢問（D2）。
 * - PrimeKey 與已安裝的內容相同（只有版號、簽章不同）時不更新（D3）。
 * - adb 廣播可關閉自動更新，或立即檢查並安裝（D4）。
 *
 * 電視是 Android 9，系統不允許免確認安裝；先裝 PrimeKey，再裝自己（裝自己時本程序會被結束，
 * {@link BootReceiver} 收到 MY_PACKAGE_REPLACED 會把服務叫回來）。
 */
final class TvUpdater {

    private static final String TAG = ReceiverService.TAG;

    static final String ACTION_CHECK = "com.mattpocock.avd.tvreceiver.CHECK_UPDATE";
    static final String ACTION_AUTO = "com.mattpocock.avd.tvreceiver.AUTO_UPDATE";
    static final String ACTION_STATUS = "com.mattpocock.avd.tvreceiver.UPDATE_STATUS";
    static final String EXTRA_ENABLED = "enabled";
    static final String EXTRA_PACKAGE = "package";
    static final String EXTRA_VERSION = "version";
    static final String PRIME_KEY_PACKAGE = "com.mattpocock.primekey";
    private static final String PERMISSION_DUMP = "android.permission.DUMP";

    private static final long FIRST_DELAY_MS = 2 * 60_000L;
    private static final long INTERVAL_MS = 10 * 60_000L;
    /** 有新版等著安裝、或安裝畫面開著時，多久看一次電視的狀態（只查本機，不連網）。 */
    private static final long WATCH_MS = 60_000L;
    /** 第一次找前景 App 時往回查多久的使用記錄。 */
    private static final long FOREGROUND_LOOKBACK_MS = 3 * 86_400_000L;
    private static final long FOREGROUND_OVERLAP_MS = 2_000L;

    private static final String PREFS = "tv_update";
    private static final String KEY_ETAG = "etag";
    private static final String KEY_RELEASE_JSON = "releaseJson";
    /** 使用者取消過（或離開安裝畫面）的版號：不再自動詢問。 */
    private static final String KEY_DECLINED_VERSION = "declinedVersion";
    private static final String KEY_FAILED_AT = "failedAt";
    private static final String KEY_AUTO_ENABLED = "autoEnabled";
    /** ＋套件名：內容與已安裝相同、不必更新的「已安裝版號>Release 版號」。 */
    private static final String KEY_SAME_CONTENT = "sameContent.";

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

    /** 已送出、等使用者在安裝畫面按的那一個。 */
    private static final class Prompt {
        final Item item;
        final String version;
        final int sessionId;
        final UpdatePolicy.Dialog dialog;

        Prompt(Item item, String version, int sessionId, long startedAtMs, long startedWallMs) {
            this.item = item;
            this.version = version;
            this.sessionId = sessionId;
            this.dialog = new UpdatePolicy.Dialog(startedAtMs, startedWallMs);
        }
    }

    private final Context context;
    private final SharedPreferences prefs;
    private HandlerThread thread;
    private Handler handler;
    private BroadcastReceiver commandReceiver;

    // 以下只在 handler 執行緒存取
    private final ArrayDeque<Item> queue = new ArrayDeque<>();
    private String queueVersion = "";
    /** 這一批的補充說明（例如 PrimeKey 為什麼要更新），接在 log 後面。 */
    private String queueNote = "";
    /** 這一批是 adb 要求立即安裝的：不等閒置。 */
    private boolean forced;
    private Prompt prompt;
    private final UpdatePolicy.Foreground foreground = new UpdatePolicy.Foreground();
    /** 使用記錄已經查到哪個時間（System.currentTimeMillis）；還沒查過為 0。 */
    private long foregroundQueriedUntil;
    /** 從何時起連續看到「沒有不能跳的原因」（SystemClock.elapsedRealtime）；目前有原因或沒在看為 0。 */
    private long quietSince;
    /** 上次判斷電視狀態的時間（SystemClock.elapsedRealtime）。 */
    private long lastJudgedAt;
    private String lastLog = "";
    private final Runnable watchRunnable = this::watch;

    TvUpdater(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    void start() {
        thread = new HandlerThread("avd-update");
        thread.start();
        handler = new Handler(thread.getLooper());
        instance = this;
        handler.post(this::abandonStaleSessions);
        handler.postDelayed(this::tick, FIRST_DELAY_MS);
        registerCommandReceiver();
    }

    void stop() {
        instance = null;
        if (commandReceiver != null) {
            try {
                context.unregisterReceiver(commandReceiver);
            } catch (Exception ignored) {
            }
            commandReceiver = null;
        }
        if (thread != null) thread.quitSafely();
    }

    /**
     * adb 指令（發送端需要 DUMP 權限；tv-update-quiet D4）：
     * am broadcast -a com.mattpocock.avd.tvreceiver.CHECK_UPDATE（立即檢查並安裝）、
     * am broadcast -a com.mattpocock.avd.tvreceiver.AUTO_UPDATE --ez enabled false（關閉；true 開啟；不帶參數只回報）。
     */
    private void registerCommandReceiver() {
        commandReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                String reply = onCommand(intent);
                if (reply != null && isOrderedBroadcast()) setResultData(reply);
            }
        };
        IntentFilter filter = new IntentFilter(ACTION_CHECK);
        filter.addAction(ACTION_AUTO);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(commandReceiver, filter, PERMISSION_DUMP, handler, Context.RECEIVER_EXPORTED);
            } else {
                context.registerReceiver(commandReceiver, filter, PERMISSION_DUMP, handler);
            }
        } catch (Exception e) {
            commandReceiver = null;
            Log.w(TAG, "自動更新：無法註冊 adb 指令：" + e);
        }
    }

    /** 在 handler 執行緒執行；回傳給 am broadcast 顯示的文字。連網的工作另外排程，不讓廣播等。 */
    private String onCommand(Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_CHECK.equals(action)) {
            Log.i(TAG, "自動更新：收到立即檢查指令");
            lastLog = "";
            handler.post(() -> safeCheck(true));
            return "自動更新：開始檢查，有新版會直接開安裝畫面（進度見 logcat）";
        }
        if (!ACTION_AUTO.equals(action)) return null;
        Boolean enabled = booleanExtra(intent, EXTRA_ENABLED);
        if (enabled != null) {
            prefs.edit().putBoolean(KEY_AUTO_ENABLED, enabled).apply();
            lastLog = "";
            if (enabled) {
                handler.post(() -> safeCheck(false));
            } else if (!forced) {
                queue.clear(); // 已經開著的安裝畫面不動
            }
        }
        String reply = "自動更新：" + (autoEnabled() ? "已開啟" : "已關閉（CHECK_UPDATE 仍可手動更新）");
        Log.i(TAG, reply);
        return reply;
    }

    /** --ez 的布林值；也接受 --es 的 true／false／1／0。沒有或看不懂回 null。 */
    private static Boolean booleanExtra(Intent intent, String key) {
        // 真的是布林值時，兩種預設值讀出來相同；不是布林值（或沒有）時各自回傳預設值
        boolean whenTrue = intent.getBooleanExtra(key, true);
        if (whenTrue == intent.getBooleanExtra(key, false)) return whenTrue;
        String s = intent.getStringExtra(key);
        if (s == null) return null;
        s = s.trim();
        if (s.equalsIgnoreCase("true") || s.equals("1")) return Boolean.TRUE;
        if (s.equalsIgnoreCase("false") || s.equals("0")) return Boolean.FALSE;
        return null;
    }

    private boolean autoEnabled() {
        return prefs.getBoolean(KEY_AUTO_ENABLED, true);
    }

    private void tick() {
        if (autoEnabled()) {
            safeCheck(false);
        } else {
            log("已關閉，不檢查（adb 廣播 AUTO_UPDATE --ez enabled true 可重新開啟）");
        }
        if (handler != null) handler.postDelayed(this::tick, INTERVAL_MS);
    }

    private void safeCheck(boolean force) {
        try {
            check(force);
        } catch (Exception e) {
            Log.w(TAG, "自動更新：檢查發生錯誤", e);
        }
    }

    /** 只在內容改變時寫 log，避免每次檢查洗版。 */
    private void log(String msg) {
        if (msg.equals(lastLog)) return;
        lastLog = msg;
        Log.i(TAG, "自動更新：" + msg);
    }

    /**
     * @param forceNow adb 要求：不管是否關閉、是否取消過、是否在退避期，也不等電視閒置
     */
    private void check(boolean forceNow) {
        // adb 要求的那一批還在等螢幕亮：定期檢查不能把它降回一般的
        final boolean force = forceNow || (forced && !queue.isEmpty());
        if (prompt != null) {
            if (!forceNow) return; // 安裝畫面開著，等使用者按
            closePrompt();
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

        if (forceNow) {
            prefs.edit().remove(KEY_DECLINED_VERSION).remove(KEY_FAILED_AT).apply();
        } else if (release.version.equals(prefs.getString(KEY_DECLINED_VERSION, ""))) {
            queue.clear();
            log("v" + release.version + " 已取消過，這一版不再詢問（下一版或 adb 廣播 CHECK_UPDATE 才會再安裝）");
            return;
        }

        List<Item> items = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        // 先 PrimeKey、後自己：裝自己時本程序會被結束
        boolean missing = collect(items, notes, release, PRIME_KEY_PACKAGE, "PrimeKey", UpdateLogic.PREFIX_PRIME_KEY,
                true);
        missing |= collect(items, notes, release, context.getPackageName(), "TVReceiver",
                UpdateLogic.PREFIX_TV_RECEIVER, false);
        String note = notes.isEmpty() ? "" : "（" + String.join("；", notes) + "）";
        queue.clear();
        forced = false;
        if (items.isEmpty()) {
            if (missing) {
                log("v" + release.version + " 還不能安裝" + note);
                return;
            }
            log("已是最新 v" + ApkInstaller.installedVersion(context, context.getPackageName()) + note);
            clearCache();
            return;
        }
        if (!force && !UpdateLogic.backoffElapsed(prefs.getLong(KEY_FAILED_AT, 0), UpdateLogic.FAILURE_BACKOFF_MS,
                System.currentTimeMillis())) {
            log("v" + release.version + " 上次安裝失敗，1 小時內不重試（adb 廣播 CHECK_UPDATE 可立即重試）");
            return;
        }
        queue.addAll(items);
        queueVersion = release.version;
        queueNote = note;
        forced = force;
        tryPrompt();
    }

    /**
     * 已安裝且較舊才加入；下載並驗證，失敗只記在 notes。
     *
     * @param skipSameContent 內容與已安裝的相同（只有版號、簽章不同）時不更新（tv-update-quiet D3）
     * @return 需要更新但安裝檔還拿不到（還沒上傳、下載失敗或無效）
     */
    private boolean collect(List<Item> items, List<String> notes, UpdateLogic.Release release, String pkg,
                            String label, String prefix, boolean skipSameContent) {
        String installed = ApkInstaller.installedVersion(context, pkg);
        if (!UpdateLogic.isNewer(release.version, installed)) return false;
        String sameKey = KEY_SAME_CONTENT + pkg;
        String sameValue = installed + ">" + release.version;
        String unchanged = label + " 內容沒變，維持 v" + installed;
        if (skipSameContent && sameValue.equals(prefs.getString(sameKey, ""))) {
            notes.add(unchanged);
            return false;
        }
        UpdateLogic.Asset asset = UpdateLogic.pickAsset(release, prefix);
        if (asset == null) {
            notes.add("還沒有 " + label + " 安裝檔");
            return true;
        }
        File apk = new File(cacheDir(), UpdateLogic.safeFileName(asset.name));
        try {
            if (!apk.exists() || (asset.size > 0 && apk.length() != asset.size)) {
                Log.i(TAG, "自動更新：下載 " + asset.name + "（目前 v" + installed + "）");
                UpdateHttp.download(asset.url, apk, asset.size, null);
            }
        } catch (Exception e) {
            notes.add("下載 " + asset.name + " 失敗：" + e.getMessage());
            return true;
        }
        String bad = ApkInstaller.verify(context, apk, pkg);
        if (bad != null) {
            notes.add(asset.name + " 無效：" + bad);
            //noinspection ResultOfMethodCallIgnored
            apk.delete();
            return true;
        }
        if (skipSameContent) {
            File current = installedApk(pkg);
            String diff = current == null ? "找不到已安裝的 APK" : ApkContent.difference(current, apk);
            if (diff == null) {
                prefs.edit().putString(sameKey, sameValue).apply();
                //noinspection ResultOfMethodCallIgnored
                apk.delete();
                notes.add(unchanged);
                return false;
            }
            notes.add(label + " 有變：" + diff);
        }
        items.add(new Item(pkg, label, apk));
        return false;
    }

    private File installedApk(String pkg) {
        try {
            String path = context.getPackageManager().getApplicationInfo(pkg, 0).sourceDir;
            return path == null ? null : new File(path);
        } catch (Exception e) {
            return null;
        }
    }

    /** 沒有安裝畫面開著、而且電視閒置（或 adb 要求）時，開下一個安裝畫面；否則排定稍後再看。 */
    private void tryPrompt() {
        if (prompt != null || queue.isEmpty()) return;
        String busy = busyReason();
        if (busy != null) {
            log("v" + queueVersion + queueNote + " 已下載，等電視閒置時安裝（" + busy + "）");
            scheduleWatch();
            return;
        }
        installNext();
    }

    /** 不適合跳出安裝畫面的原因；可以時回 null（tv-update-quiet D1）。 */
    private String busyReason() {
        UpdatePolicy.Screen s = new UpdatePolicy.Screen();
        s.interactive = isInteractive();
        MemMonitor m = ReceiverService.memMonitor();
        s.dreaming = m != null && m.isDreaming();
        s.casting = ReceiverService.current() != null;
        if (!forced) {
            AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            s.musicActive = audio != null && audio.isMusicActive();
            s.usageAccess = refreshForeground();
            s.foreground = foreground.pkg;
            s.foregroundSinceMs = foreground.sinceMs;
            s.foregroundIdle = UpdatePolicy.isIdleForeground(foreground.pkg, context.getPackageName(), homePackages());
            s.selfResumedSinceMs = ReceiverActivity.resumedSinceMs;
        }
        // 連續看到沒有原因多久了：中間隔太久沒看（沒有新版在等）就重新算起
        long elapsed = SystemClock.elapsedRealtime();
        if (elapsed - lastJudgedAt > 2 * WATCH_MS) quietSince = 0;
        lastJudgedAt = elapsed;
        if (UpdatePolicy.blocker(s, forced) != null) {
            quietSince = 0;
        } else if (quietSince == 0) {
            quietSince = elapsed;
        }
        s.quietForMs = quietSince == 0 ? 0 : elapsed - quietSince;
        return UpdatePolicy.busyReason(s, System.currentTimeMillis(), forced);
    }

    private boolean isInteractive() {
        PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        return pm == null || pm.isInteractive();
    }

    /**
     * 由使用記錄的「移到前景」事件更新 {@link #foreground}。沒有使用記錄存取權回 false。
     * 第一次往回查 3 天，之後只查上次之後的事件。
     */
    @SuppressWarnings("deprecation")
    private boolean refreshForeground() {
        try {
            if (!AutoCleaner.hasUsageAccess(context)) return false;
            UsageStatsManager usm = (UsageStatsManager) context.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return false;
            long now = System.currentTimeMillis();
            if (foregroundQueriedUntil > now) { // 系統時間倒退：重新查
                foreground.clear();
                foregroundQueriedUntil = 0;
            }
            // 很久沒查時也只往回查 3 天：這段期間沒有事件，表示前景沒有換過
            long from = Math.max(foregroundQueriedUntil - FOREGROUND_OVERLAP_MS, now - FOREGROUND_LOOKBACK_MS);
            UsageEvents events = usm.queryEvents(from, now);
            if (events == null) return false;
            Prompt p = prompt;
            UsageEvents.Event e = new UsageEvents.Event();
            while (events.hasNextEvent()) {
                events.getNextEvent(e);
                if (e.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                    foreground.onEvent(e.getPackageName(), e.getTimeStamp());
                    if (p != null) p.dialog.onForegroundEvent(e.getPackageName(), e.getTimeStamp());
                }
            }
            foregroundQueriedUntil = now;
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 所有桌面 App（預設的與另外安裝的），不含系統設定的備援桌面。 */
    private Set<String> homePackages() {
        Set<String> out = new HashSet<>();
        try {
            PackageManager pm = context.getPackageManager();
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            ResolveInfo def = pm.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            if (def != null && def.activityInfo != null) out.add(def.activityInfo.packageName);
            List<ResolveInfo> all = pm.queryIntentActivities(home, 0);
            if (all != null) {
                for (ResolveInfo ri : all) {
                    if (ri.activityInfo != null) out.add(ri.activityInfo.packageName);
                }
            }
        } catch (Exception ignored) {
            // 查不到就當作沒有桌面：不跳安裝畫面（保守）
        }
        out.remove("android"); // 沒有預設桌面時的選擇畫面
        out.remove("com.android.settings");
        out.remove("com.android.tv.settings");
        return out;
    }

    private void scheduleWatch() {
        Handler h = handler;
        if (h == null) return;
        h.removeCallbacks(watchRunnable);
        h.postDelayed(watchRunnable, WATCH_MS);
    }

    /** 每分鐘：安裝畫面開著時看使用者是否離開了；有新版等著時看電視是否閒置了。 */
    private void watch() {
        try {
            if (prompt != null) {
                watchPrompt();
            } else if (!queue.isEmpty()) {
                if (forced || autoEnabled()) {
                    tryPrompt();
                } else {
                    queue.clear();
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "自動更新：檢查電視狀態發生錯誤", e);
        }
        if (prompt != null || !queue.isEmpty()) scheduleWatch();
    }

    private void watchPrompt() {
        Prompt p = prompt;
        boolean usage = refreshForeground();
        MemMonitor m = ReceiverService.memMonitor();
        boolean watching = isInteractive() && !(m != null && m.isDreaming());
        int state = p.dialog.state(usage, foreground, watching, SystemClock.elapsedRealtime(),
                System.currentTimeMillis());
        switch (state) {
            case UpdatePolicy.DIALOG_LEFT:
                decline(p.version, "安裝畫面被關掉了（按了 Home 或開了 " + foreground.pkg + "），視同取消");
                break;
            case UpdatePolicy.DIALOG_NO_ANSWER:
                decline(p.version, "安裝畫面 10 分鐘沒有結果，視同取消");
                break;
            case UpdatePolicy.DIALOG_NEVER_SHOWN:
                Log.w(TAG, "自動更新：" + p.item.label + " 的安裝畫面沒有出現（應由 " + p.dialog.pkg
                        + " 顯示，前景是 " + foreground.pkg + "），1 小時後再試");
                prefs.edit().putLong(KEY_FAILED_AT, System.currentTimeMillis()).apply();
                break;
            default:
                return; // 繼續等
        }
        closePrompt();
        queue.clear();
        forced = false;
    }

    /** 記下這一版不再自動詢問（tv-update-quiet D2）。 */
    private void decline(String version, String why) {
        Log.i(TAG, "自動更新：" + why + "；v" + version + " 不再詢問（下一版或 adb 廣播 CHECK_UPDATE 才會再安裝）");
        prefs.edit().putString(KEY_DECLINED_VERSION, version).apply();
    }

    /** 不再等目前的安裝畫面：放棄它的工作階段。之後系統回報的「已中止」因為對不上而不會被當成使用者取消。 */
    private void closePrompt() {
        Prompt p = prompt;
        prompt = null;
        if (p != null) abandon(p.sessionId);
    }

    private void abandon(int sessionId) {
        try {
            context.getPackageManager().getPackageInstaller().abandonSession(sessionId);
        } catch (Exception ignored) {
            // 已經結束的工作階段不能再放棄
        }
    }

    /** 啟動時清掉先前留下、沒有結束的工作階段（舊版每 10 分鐘重開安裝畫面時會留下）。 */
    private void abandonStaleSessions() {
        try {
            List<PackageInstaller.SessionInfo> mine = context.getPackageManager().getPackageInstaller().getMySessions();
            if (mine == null || mine.isEmpty()) return;
            for (PackageInstaller.SessionInfo info : mine) abandon(info.getSessionId());
            Log.i(TAG, "自動更新：清掉 " + mine.size() + " 個沒有結束的安裝工作階段");
        } catch (Exception e) {
            Log.w(TAG, "自動更新：無法清理安裝工作階段：" + e);
        }
    }

    private void installNext() {
        Item item = queue.poll();
        if (item == null) {
            forced = false;
            return;
        }
        Intent status = new Intent(context, UpdateStatusReceiver.class)
                .setAction(ACTION_STATUS)
                .putExtra(EXTRA_PACKAGE, item.pkg)
                .putExtra(EXTRA_VERSION, queueVersion);
        try {
            long startedAt = SystemClock.elapsedRealtime();
            long startedWall = System.currentTimeMillis();
            int sessionId = ApkInstaller.commit(context, item.apk, item.pkg, true,
                    ApkInstaller.statusIntent(context, status, 0));
            prompt = new Prompt(item, queueVersion, sessionId, startedAt, startedWall);
            Log.i(TAG, "自動更新：開啟 " + item.label + " v" + queueVersion + queueNote
                    + " 的安裝畫面，請用遙控器按「安裝」");
            scheduleWatch();
        } catch (Exception e) {
            Log.w(TAG, "自動更新：無法安裝 " + item.label, e);
            prefs.edit().putLong(KEY_FAILED_AT, System.currentTimeMillis()).apply();
            queue.clear();
            forced = false;
        }
    }

    /** 安裝結果（{@link UpdateStatusReceiver} 已處理開確認畫面），在 handler 執行緒更新狀態。 */
    void onStatus(final Intent intent) {
        Handler h = handler;
        if (h == null) return;
        h.post(() -> handleStatus(intent));
    }

    private void handleStatus(Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        int sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1);
        Prompt p = prompt;
        // 只處理目前這一個安裝畫面的結果；自己放棄的工作階段也會回報「已中止」，不能當成使用者取消
        if (p == null || (sessionId != -1 && sessionId != p.sessionId)) return;
        String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        switch (status) {
            case PackageInstaller.STATUS_PENDING_USER_ACTION:
                p.dialog.pkg = dialogPackage(intent);
                // 連續第二個安裝畫面時，前景本來就是安裝程式，不一定會再有「移到前景」事件
                if (refreshForeground() && p.dialog.pkg != null && p.dialog.pkg.equals(foreground.pkg)) {
                    p.dialog.seen = true;
                }
                Log.i(TAG, "自動更新：安裝畫面由 " + p.dialog.pkg + " 顯示");
                return;
            case PackageInstaller.STATUS_SUCCESS:
                Log.i(TAG, "自動更新：" + p.item.label + " 已更新到 v" + p.version);
                prompt = null;
                installNext();
                return;
            case PackageInstaller.STATUS_FAILURE_ABORTED:
                decline(p.version, p.item.label + " 的安裝已取消");
                break;
            default:
                Log.w(TAG, "自動更新：" + p.item.label + " 安裝失敗（" + status + "，" + message + "），1 小時後再試");
                prefs.edit().putLong(KEY_FAILED_AT, System.currentTimeMillis()).apply();
                break;
        }
        prompt = null;
        queue.clear();
        forced = false;
    }

    /** 系統安裝畫面所屬的套件（用來判斷使用者是否離開了安裝畫面）；取不到回 null。 */
    @SuppressWarnings("deprecation")
    private String dialogPackage(Intent status) {
        try {
            Intent confirm = status.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm == null) return null;
            if (confirm.getPackage() != null) return confirm.getPackage();
            ComponentName c = confirm.getComponent();
            if (c == null) c = confirm.resolveActivity(context.getPackageManager());
            return c == null ? null : c.getPackageName();
        } catch (Exception e) {
            return null;
        }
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
