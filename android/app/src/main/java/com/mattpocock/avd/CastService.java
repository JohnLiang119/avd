package com.mattpocock.avd;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

import androidx.core.app.NotificationCompat;

/**
 * 投放期間的前景服務（design.md D8）：讓串流伺服器與 Cast 連線在畫面關閉、App 退到背景時繼續運作，
 * 並在通知列提供「停止」。服務本身不持有投放狀態，狀態都在 {@link TvCastManager}。
 */
public class CastService extends Service {

    private static final String TAG = "CastService";
    private static final String CHANNEL_ID = "TvCastChannel";
    private static final int NOTIFICATION_ID = 4105;
    /** 投放可能是整部電影；仍設上限，避免異常時永久持有。 */
    private static final long WAKE_LOCK_TIMEOUT_MS = 6 * 60 * 60 * 1000L;

    private static final String ACTION_SHOW = "com.mattpocock.avd.cast.SHOW";
    private static final String ACTION_STOP = "com.mattpocock.avd.cast.STOP";
    private static final String EXTRA_DEVICE = "device";
    private static final String EXTRA_TITLE = "title";

    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;

    static void start(Context context, String deviceName, String title) {
        Intent intent = new Intent(context, CastService.class);
        intent.setAction(ACTION_SHOW);
        intent.putExtra(EXTRA_DEVICE, deviceName);
        intent.putExtra(EXTRA_TITLE, title);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Exception e) {
            // 無法進前景（例如系統限制）不應讓投放失敗，只是畫面關掉後可能被中斷
            Log.w(TAG, "無法啟動前景服務", e);
        }
    }

    static void stop(Context context) {
        context.stopService(new Intent(context, CastService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            // 交給管理者收尾；它會再呼叫 stop(context) 結束本服務
            TvCastManager.get(this).stop();
            return START_NOT_STICKY;
        }
        String device = intent == null ? null : intent.getStringExtra(EXTRA_DEVICE);
        String title = intent == null ? null : intent.getStringExtra(EXTRA_TITLE);
        try {
            startForeground(NOTIFICATION_ID, buildNotification(device, title));
        } catch (Exception e) {
            Log.e(TAG, "startForeground 失敗", e);
        }
        acquireLocks();
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        releaseLocks();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void acquireLocks() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "avd::TvCastWakeLock");
                    wakeLock.setReferenceCounted(false);
                }
            }
            if (wakeLock != null) wakeLock.acquire(WAKE_LOCK_TIMEOUT_MS);
        } catch (Exception e) {
            Log.w(TAG, "無法取得 WakeLock", e);
        }
        try {
            if (wifiLock == null) {
                WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                if (wm != null) {
                    wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "avd::TvCastWifiLock");
                    wifiLock.setReferenceCounted(false);
                }
            }
            if (wifiLock != null && !wifiLock.isHeld()) wifiLock.acquire();
        } catch (Exception e) {
            Log.w(TAG, "無法取得 WifiLock", e);
        }
    }

    private void releaseLocks() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Exception e) {
            Log.w(TAG, "釋放 WakeLock 失敗", e);
        }
        wakeLock = null;
        try {
            if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        } catch (Exception e) {
            Log.w(TAG, "釋放 WifiLock 失敗", e);
        }
        wifiLock = null;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "投放到電視", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("影片在電視上播放時的持續性通知，含停止按鈕");
        manager.createNotificationChannel(channel);
    }

    private Notification buildNotification(String device, String title) {
        Intent stopIntent = new Intent(this, CastService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(
                this, 0, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String name = title == null || title.isEmpty() ? "影片" : title;
        String where = device == null || device.isEmpty() ? "電視" : device;
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("投放中：" + name)
                .setContentText("正在「" + where + "」播放")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentIntent(RadioAlarmScheduler.buildShowIntent(this))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(0, "停止", stopPending)
                .build();
    }
}
