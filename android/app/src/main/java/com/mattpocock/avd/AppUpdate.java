package com.mattpocock.avd;

import android.app.ActivityManager;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Build;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.FileProvider;

import com.mattpocock.avd.appupdate.ApkInstaller;
import com.mattpocock.avd.appupdate.UpdateHttp;
import com.mattpocock.avd.appupdate.UpdateLogic;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 手機 AVD 的自動更新（OpenSpec app-auto-update D2／D3）。
 *
 * 背景：{@link AppUpdateJobService} 每 15 分鐘（不計量網路）呼叫 {@link #runCheck}，有新版就下載，
 * App 閒置時以 PackageInstaller 更新自己（Android 12 以上免確認）。
 * 前景：「立即更新」經 {@link #installInteractive} 走同一套安裝方式，失敗退回系統安裝畫面。
 */
public final class AppUpdate {

    private static final String TAG = "AppUpdate";

    private static final String PREFS = "app_update";
    static final String KEY_AUTO_UPDATE = "autoUpdate";
    static final String KEY_LAST_CHECK = "lastCheck";
    private static final String KEY_ETAG = "etag";
    private static final String KEY_RELEASE_JSON = "releaseJson";
    private static final String KEY_INSTALLING_VERSION = "installingVersion";
    private static final String KEY_PENDING_NOTIFIED_AT = "pendingNotifiedAt";

    static final String ACTION_INSTALL_STATUS = "com.mattpocock.avd.APP_UPDATE_STATUS";
    static final String EXTRA_INTERACTIVE = "interactive";
    static final String EXTRA_VERSION = "version";
    static final String EXTRA_APK_PATH = "apkPath";

    private static final int JOB_ID = 7301;
    private static final long JOB_INTERVAL_MS = 15 * 60_000L;
    /** 這段時間內有鬧鐘要響就先不裝（早報鬧鐘用 setAlarmClock）。 */
    private static final long ALARM_GUARD_MS = 15 * 60_000L;

    private static final String CHANNEL_ID = "AppUpdateChannel";
    private static final int NOTIFICATION_ID = 4120;

    private AppUpdate() {
    }

    static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean autoUpdateEnabled(Context context) {
        return prefs(context).getBoolean(KEY_AUTO_UPDATE, true);
    }

    static String currentVersion(Context context) {
        String v = ApkInstaller.installedVersion(context, context.getPackageName());
        return v == null ? "" : v;
    }

    // ---- 排程 ----

    /** 依開關登錄或取消週期工作。 */
    static void schedule(Context context) {
        Context app = context.getApplicationContext();
        JobScheduler scheduler = (JobScheduler) app.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (scheduler == null) return;
        try {
            if (!autoUpdateEnabled(app)) {
                scheduler.cancel(JOB_ID);
                return;
            }
            JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(app, AppUpdateJobService.class))
                    .setPeriodic(JOB_INTERVAL_MS)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                    .setPersisted(true)
                    .build();
            JobInfo existing = scheduler.getPendingJob(JOB_ID);
            if (existing != null && existing.getIntervalMillis() == JOB_INTERVAL_MS && existing.isPersisted()) {
                return; // 已登錄：重新登錄會把下一次執行往後推
            }
            scheduler.schedule(job);
        } catch (Exception e) {
            Log.e(TAG, "failed to schedule update job", e);
        }
    }

    // ---- 背景檢查（design.md D2）----

    /** 一次檢查：查詢 → 下載 → 閒置時安裝。在背景執行緒呼叫。 */
    static void runCheck(Context context, UpdateHttp.Cancel cancel) {
        Context app = context.getApplicationContext();
        if (!autoUpdateEnabled(app)) return;
        SharedPreferences p = prefs(app);
        String current = currentVersion(app);
        UpdateLogic.Release release;
        try {
            UpdateHttp.Latest latest = UpdateHttp.fetchLatest(p.getString(KEY_ETAG, null));
            String json = latest.notModified ? p.getString(KEY_RELEASE_JSON, null) : latest.body;
            if (json == null) {
                // 有 ETag 卻沒有存下的內容（不應發生）：清掉 ETag，下次重新取完整內容
                p.edit().remove(KEY_ETAG).apply();
                return;
            }
            if (!latest.notModified) {
                p.edit().putString(KEY_ETAG, latest.etag).putString(KEY_RELEASE_JSON, json).apply();
            }
            release = UpdateLogic.parseRelease(json);
        } catch (Exception e) {
            Log.w(TAG, "update check failed", e);
            setLastCheck(app, "檢查失敗（" + e.getMessage() + "）");
            return;
        }
        if (release == null || !UpdateLogic.isNewer(release.version, current)) {
            setLastCheck(app, "已是最新 v" + current);
            clearCache(app);
            return;
        }
        UpdateLogic.Asset asset = UpdateLogic.pickAsset(release, UpdateLogic.PREFIX_AVD);
        if (asset == null) {
            setLastCheck(app, "v" + release.version + " 的安裝檔還沒上傳");
            return;
        }
        File apk = new File(cacheDir(app), UpdateLogic.safeFileName(asset.name));
        if (!apk.exists() || (asset.size > 0 && apk.length() != asset.size)) {
            if (isMetered(app)) {
                setLastCheck(app, "有新版 v" + release.version + "，等 Wi-Fi 再下載");
                return;
            }
            try {
                clearCache(app);
                setLastCheck(app, "正在下載 v" + release.version);
                UpdateHttp.download(asset.url, apk, asset.size, cancel);
            } catch (Exception e) {
                Log.w(TAG, "update download failed", e);
                setLastCheck(app, "下載 v" + release.version + " 失敗（" + e.getMessage() + "）");
                return;
            }
        }
        String bad = ApkInstaller.verify(app, apk, app.getPackageName());
        if (bad != null) {
            Log.w(TAG, "downloaded apk rejected: " + bad);
            //noinspection ResultOfMethodCallIgnored
            apk.delete();
            setLastCheck(app, "v" + release.version + " 安裝檔無效（" + bad + "）");
            return;
        }
        String busy = busyReason(app);
        if (busy != null) {
            setLastCheck(app, "v" + release.version + " 已下載，等 App 閒置時安裝（" + busy + "）");
            return;
        }
        // 同一版已在等使用者點通知：6 小時內不重複提交
        if (release.version.equals(p.getString(KEY_INSTALLING_VERSION, ""))
                && !UpdateLogic.backoffElapsed(p.getLong(KEY_PENDING_NOTIFIED_AT, 0),
                UpdateLogic.DECLINE_BACKOFF_MS, System.currentTimeMillis())) {
            setLastCheck(app, "v" + release.version + " 已下載，等你點通知安裝");
            return;
        }
        commit(app, apk, release.version, false);
    }

    /** 不閒置的原因；閒置回 null（design.md D2）。 */
    static String busyReason(Context context) {
        ActivityManager.RunningAppProcessInfo info = new ActivityManager.RunningAppProcessInfo();
        ActivityManager.getMyMemoryState(info);
        // 可見畫面 100／200、前景服務（下載、鬧鐘、投放、錄影、投螢幕、車機連線）125
        if (info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE) return "正在使用中";
        if (KeepAliveService.runningTasks > 0) return "正在下載";
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        AlarmManager.AlarmClockInfo next = am == null ? null : am.getNextAlarmClock();
        if (next != null) {
            long until = next.getTriggerTime() - System.currentTimeMillis();
            if (until >= 0 && until < ALARM_GUARD_MS) return "鬧鐘快響了";
        }
        return null;
    }

    // ---- 安裝 ----

    /** 「立即更新」：前景安裝，Android 12 以上免確認；建立工作階段失敗時直接退回系統安裝畫面。 */
    static void installInteractive(Context context, File apk) {
        Context app = context.getApplicationContext();
        String version = versionOf(app, apk);
        try {
            commitOrThrow(app, apk, version, true);
        } catch (Exception e) {
            Log.w(TAG, "session install failed, fall back to system installer", e);
            app.startActivity(viewIntent(app, apk));
        }
    }

    private static void commit(Context app, File apk, String version, boolean interactive) {
        try {
            commitOrThrow(app, apk, version, interactive);
            setLastCheck(app, "正在安裝 v" + version);
        } catch (Exception e) {
            Log.w(TAG, "background install failed", e);
            setLastCheck(app, "安裝 v" + version + " 失敗（" + e.getMessage() + "）");
            notifyManualInstall(app, apk, version, "自動更新失敗，點一下手動安裝 v" + version);
        }
    }

    private static void commitOrThrow(Context app, File apk, String version, boolean interactive) throws Exception {
        prefs(app).edit().putString(KEY_INSTALLING_VERSION, version).remove(KEY_PENDING_NOTIFIED_AT).apply();
        Intent status = new Intent(app, AppUpdateReceiver.class)
                .setAction(ACTION_INSTALL_STATUS)
                .putExtra(EXTRA_INTERACTIVE, interactive)
                .putExtra(EXTRA_VERSION, version)
                .putExtra(EXTRA_APK_PATH, apk.getPath());
        PendingIntent pi = ApkInstaller.statusIntent(app, status, interactive ? 1 : 0);
        ApkInstaller.commit(app, apk, app.getPackageName(), true, pi);
    }

    /** 安裝結果（{@link AppUpdateReceiver}，design.md D2）。 */
    @SuppressWarnings("deprecation")
    static void onStatus(Context context, Intent intent) {
        Context app = context.getApplicationContext();
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        boolean interactive = intent.getBooleanExtra(EXTRA_INTERACTIVE, false);
        String version = intent.getStringExtra(EXTRA_VERSION);
        String path = intent.getStringExtra(EXTRA_APK_PATH);
        String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        Log.i(TAG, "install status " + status + " (" + message + ") interactive=" + interactive + " v" + version);
        switch (status) {
            case PackageInstaller.STATUS_PENDING_USER_ACTION: {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm == null) return;
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (interactive) {
                    try {
                        app.startActivity(confirm);
                        return;
                    } catch (Exception e) {
                        Log.w(TAG, "cannot open confirm screen", e);
                    }
                }
                prefs(app).edit().putLong(KEY_PENDING_NOTIFIED_AT, System.currentTimeMillis()).apply();
                setLastCheck(app, "v" + version + " 已下載，等你點通知安裝");
                notifyUpdate(app, "AVD v" + version + " 已下載", "點一下安裝",
                        PendingIntent.getActivity(app, 2, confirm,
                                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
                return;
            }
            case PackageInstaller.STATUS_SUCCESS:
                return; // 本程序會被系統結束，由新版的 MY_PACKAGE_REPLACED 發通知
            case PackageInstaller.STATUS_FAILURE_ABORTED:
                setLastCheck(app, "v" + version + " 安裝已取消");
                return;
            default: {
                File apk = path == null ? null : new File(path);
                setLastCheck(app, "安裝 v" + version + " 失敗（" + message + "）");
                if (apk == null || !apk.exists()) return;
                if (interactive) {
                    try {
                        app.startActivity(viewIntent(app, apk));
                        return;
                    } catch (Exception e) {
                        Log.w(TAG, "cannot open system installer", e);
                    }
                }
                notifyManualInstall(app, apk, version, "自動更新失敗，點一下手動安裝 v" + version);
            }
        }
    }

    /** 新版啟動（MY_PACKAGE_REPLACED）：是自動更新裝上的就發「已更新」通知並清掉快取。 */
    static void onPackageReplaced(Context context) {
        Context app = context.getApplicationContext();
        SharedPreferences p = prefs(app);
        String installing = p.getString(KEY_INSTALLING_VERSION, "");
        String current = currentVersion(app);
        if (!installing.isEmpty() && installing.equals(current)) {
            Intent open = app.getPackageManager().getLaunchIntentForPackage(app.getPackageName());
            if (open != null) {
                notifyUpdate(app, "AVD 已更新到 v" + current, "點一下開啟",
                        PendingIntent.getActivity(app, 3, open,
                                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            }
            setLastCheck(app, "已更新到 v" + current);
        }
        p.edit().remove(KEY_INSTALLING_VERSION).remove(KEY_PENDING_NOTIFIED_AT).apply();
        clearCache(app);
        schedule(app);
    }

    // ---- 小工具 ----

    private static String versionOf(Context context, File apk) {
        android.content.pm.PackageInfo info = ApkInstaller.archiveInfo(context, apk);
        return info == null || info.versionName == null ? "" : info.versionName;
    }

    private static boolean isMetered(Context context) {
        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        return cm == null || cm.isActiveNetworkMetered();
    }

    private static File cacheDir(Context context) {
        File dir = new File(context.getCacheDir(), "appupdate");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return dir;
    }

    private static void clearCache(Context context) {
        File[] files = cacheDir(context).listFiles();
        if (files == null) return;
        for (File f : files) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    private static void setLastCheck(Context context, String text) {
        String at = new SimpleDateFormat("HH:mm", Locale.US).format(new Date());
        prefs(context).edit().putString(KEY_LAST_CHECK, at + " " + text).apply();
    }

    private static Intent viewIntent(Context context, File apk) {
        Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".fileprovider", apk);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
    }

    private static void notifyManualInstall(Context app, File apk, String version, String title) {
        try {
            notifyUpdate(app, title, "會開啟系統安裝畫面",
                    PendingIntent.getActivity(app, 4, viewIntent(app, apk),
                            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        } catch (Exception e) {
            Log.w(TAG, "cannot post manual install notification for v" + version, e);
        }
    }

    private static void notifyUpdate(Context app, String title, String text, PendingIntent action) {
        if (!NotificationManagerCompat.from(app).areNotificationsEnabled()) return;
        NotificationManager manager = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel channel =
                        new NotificationChannel(CHANNEL_ID, "App 更新", NotificationManager.IMPORTANCE_DEFAULT);
                channel.setDescription("自動更新完成、需要你點一下安裝時通知");
                manager.createNotificationChannel(channel);
            }
            Notification n = new NotificationCompat.Builder(app, CHANNEL_ID)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentIntent(action)
                    .setAutoCancel(true)
                    .build();
            manager.notify(NOTIFICATION_ID, n);
        } catch (Exception e) {
            Log.e(TAG, "failed to post update notification", e);
        }
    }
}
