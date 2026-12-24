package com.mattpocock.avd;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import com.mattpocock.avd.camstream.CamStream;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 手錶通知（OpenSpec watch-notify）：發一般 Android 通知，由「小米運動健康」轉送到小米手錶。
 *
 * 設定由原生端持有（design.md D2）：鬧鐘、車機、定時問電視都在 WebView 之外發生。
 * 電視記憶體分類由 {@link WatchNotifyReceiver} 每 15 分鐘觸發 {@link #pollTv}。
 */
public final class WatchNotify {

    private static final String TAG = "WatchNotify";

    public static final String CAT_DOWNLOAD = "download";
    public static final String CAT_TV_MEMORY = "tvMemory";
    public static final String CAT_RADIO = "radio";
    public static final String CAT_CAR_BLUETOOTH = "carBluetooth";
    static final String[] CATEGORIES = {CAT_DOWNLOAD, CAT_TV_MEMORY, CAT_RADIO, CAT_CAR_BLUETOOTH};

    static final String KEY_ENABLED = "enabled";
    static final String KEY_TV_HOST = "tvHost";
    static final String KEY_TV_CHECK = "tvCheck";
    private static final String KEY_TV_CLEAN_TS = "tvCleanTs";
    private static final String KEY_TV_RED_NOTIFIED = "tvRedNotified";
    private static final String KEY_TV_POLL_TS = "tvPollTs";

    private static final String PREFS = "watch_notify";
    private static final String CHANNEL_ID = "WatchNotifyChannel";
    private static final int NOTIFICATION_ID_BASE = 4200;
    private static final int NOTIFICATION_ID_COUNT = 20;
    private static final AtomicInteger NEXT_ID = new AtomicInteger();

    static final String ACTION_POLL_TV = "com.mattpocock.avd.WATCH_POLL_TV";
    private static final long POLL_INTERVAL_MS = AlarmManager.INTERVAL_FIFTEEN_MINUTES;
    private static final int CONNECT_TIMEOUT_MS = 3000;
    private static final int READ_TIMEOUT_MS = 5000;

    private WatchNotify() {
    }

    static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** 總開關與該分類都開著才回 true；分類預設開。 */
    static boolean isEnabled(Context context, String category) {
        SharedPreferences p = prefs(context);
        return p.getBoolean(KEY_ENABLED, true) && p.getBoolean(category, true);
    }

    static boolean notificationsAllowed(Context context) {
        return NotificationManagerCompat.from(context).areNotificationsEnabled();
    }

    /** 依開關發一則手錶通知；關閉、沒有權限或失敗都只記 log。回傳是否已發出。 */
    public static boolean post(Context context, String category, String title, String text) {
        if (!isEnabled(context, category)) return false;
        return show(context, title, text);
    }

    /** 不看開關直接發（測試通知用）。 */
    static boolean show(Context context, String title, String text) {
        Context app = context.getApplicationContext();
        if (!notificationsAllowed(app)) {
            Log.w(TAG, "notifications disabled, skip: " + title);
            return false;
        }
        NotificationManager manager = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return false;
        try {
            ensureChannel(manager);
            String body = WatchNotifyLogic.clip(text);
            Notification notification = new NotificationCompat.Builder(app, CHANNEL_ID)
                    .setContentTitle(WatchNotifyLogic.clip(title))
                    .setContentText(body)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                    .setSmallIcon(android.R.drawable.ic_popup_reminder)
                    .setContentIntent(openAppIntent(app))
                    .setAutoCancel(true)
                    .setShowWhen(true)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .build();
            int id = NOTIFICATION_ID_BASE + Math.floorMod(NEXT_ID.getAndIncrement(), NOTIFICATION_ID_COUNT);
            manager.notify(id, notification);
            return true;
        } catch (Exception e) {
            Log.e(TAG, "failed to post watch notification", e);
            return false;
        }
    }

    private static void ensureChannel(NotificationManager manager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "手錶通知", NotificationManager.IMPORTANCE_DEFAULT);
        channel.setDescription("下載、電視記憶體、鬧鐘、車機藍牙的提醒；小米運動健康會轉送到手錶");
        manager.createNotificationChannel(channel);
    }

    private static PendingIntent openAppIntent(Context context) {
        Intent intent = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
        if (intent == null) intent = new Intent(context, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    // ---- 設定 ----

    /** 更新電視位址；位址改變時重設紅燈去重狀態（design.md D2）。 */
    static void setTvHost(Context context, String host) {
        String h = host == null ? "" : host.trim();
        SharedPreferences p = prefs(context);
        if (h.equals(p.getString(KEY_TV_HOST, ""))) return;
        p.edit()
                .putString(KEY_TV_HOST, h)
                .remove(KEY_TV_CHECK)
                .remove(KEY_TV_CLEAN_TS)
                .remove(KEY_TV_RED_NOTIFIED)
                .remove(KEY_TV_POLL_TS)
                .apply();
    }

    // ---- 電視記憶體（design.md D3）----

    /** 依目前設定登錄或取消每 15 分鐘的詢問。 */
    static void reschedule(Context context) {
        Context app = context.getApplicationContext();
        AlarmManager manager = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
        if (manager == null) return;
        PendingIntent operation = pollIntent(app);
        String host = prefs(app).getString(KEY_TV_HOST, "");
        try {
            if (isEnabled(app, CAT_TV_MEMORY) && host != null && !host.isEmpty()) {
                manager.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        SystemClock.elapsedRealtime() + POLL_INTERVAL_MS, POLL_INTERVAL_MS, operation);
            } else {
                manager.cancel(operation);
            }
        } catch (Exception e) {
            Log.e(TAG, "failed to schedule tv poll", e);
        }
    }

    private static PendingIntent pollIntent(Context context) {
        Intent intent = new Intent(context, WatchNotifyReceiver.class).setAction(ACTION_POLL_TV);
        return PendingIntent.getBroadcast(context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** 問一次電視、依結果發通知並記住狀態。在背景執行緒呼叫。 */
    static void pollTv(Context context) {
        SharedPreferences p = prefs(context);
        String host = p.getString(KEY_TV_HOST, "");
        if (host == null || host.isEmpty() || !isEnabled(context, CAT_TV_MEMORY)) return;
        long now = System.currentTimeMillis();
        long offset = TimeZone.getDefault().getOffset(now);
        try {
            String json = queryTv(host);
            WatchNotifyLogic.TvState prev = new WatchNotifyLogic.TvState(
                    p.getLong(KEY_TV_CLEAN_TS, -1), p.getBoolean(KEY_TV_RED_NOTIFIED, false), p.getLong(KEY_TV_POLL_TS, -1));
            WatchNotifyLogic.TvResult r = WatchNotifyLogic.evaluateTv(json, prev, offset);
            p.edit()
                    .putLong(KEY_TV_CLEAN_TS, r.state.cleanTs)
                    .putBoolean(KEY_TV_RED_NOTIFIED, r.state.redNotified)
                    .putLong(KEY_TV_POLL_TS, r.state.pollTs)
                    .putString(KEY_TV_CHECK, r.summary)
                    .apply();
            Log.d(TAG, "tv poll: " + r.summary + (r.title != null ? " → " + r.title : ""));
            if (r.title != null) post(context, CAT_TV_MEMORY, r.title, r.text);
        } catch (Exception e) {
            Log.w(TAG, "tv poll failed: " + host, e);
            p.edit().putString(KEY_TV_CHECK, WatchNotifyLogic.unreachableSummary(now, offset, host)).apply();
        }
    }

    /** 測試用：只問一次電視、回傳說明，不改去重狀態也不發通知。 */
    static String checkTvOnce(Context context) {
        String host = prefs(context).getString(KEY_TV_HOST, "");
        if (host == null || host.isEmpty()) return null;
        long now = System.currentTimeMillis();
        long offset = TimeZone.getDefault().getOffset(now);
        try {
            return WatchNotifyLogic.evaluateTv(queryTv(host), WatchNotifyLogic.UNKNOWN, offset).summary;
        } catch (Exception e) {
            return WatchNotifyLogic.unreachableSummary(now, offset, host);
        }
    }

    /** 連電視送 AVDMEM01，讀回一行 JSON（上限 {@link WatchNotifyLogic#TV_REPLY_MAX}）。 */
    static String queryTv(String host) throws IOException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, CamStream.PORT), CONNECT_TIMEOUT_MS);
            socket.setSoTimeout(READ_TIMEOUT_MS);
            OutputStream out = socket.getOutputStream();
            out.write(WatchNotifyLogic.TV_MAGIC);
            out.flush();
            InputStream in = socket.getInputStream();
            ByteArrayOutputStream line = new ByteArrayOutputStream(4096);
            byte[] buf = new byte[4096];
            while (true) {
                int n = in.read(buf);
                if (n < 0) throw new IOException("電視在回應前中斷");
                for (int i = 0; i < n; i++) {
                    if (buf[i] == '\n') {
                        line.write(buf, 0, i);
                        return new String(line.toByteArray(), StandardCharsets.UTF_8);
                    }
                }
                line.write(buf, 0, n);
                if (line.size() > WatchNotifyLogic.TV_REPLY_MAX) throw new IOException("電視回應過長");
            }
        }
    }
}
