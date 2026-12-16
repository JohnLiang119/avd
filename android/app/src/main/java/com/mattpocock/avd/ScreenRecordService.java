package com.mattpocock.avd;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.WindowManager;

import androidx.core.app.NotificationCompat;

import java.io.File;
import java.util.Date;
import java.util.TimeZone;

/**
 * 螢幕錄影的前景服務（android-screen-record design.md D2、D3、D5）。
 *
 * 流程：外掛取得系統授權結果 → {@link #start} → 本服務先 startForeground（型別 mediaProjection）
 * 再 getMediaProjection、註冊 Callback、建立 VirtualDisplay 並開始 MediaRecorder。
 * 所有操作都在主執行緒進行。
 */
public class ScreenRecordService extends Service {

    private static final String TAG = "ScreenRecordService";
    private static final String CHANNEL_ID = "ScreenRecordChannel";
    private static final int NOTIFICATION_ID = 4106;
    private static final String LOCATION = "Movies/AVD";

    private static final String ACTION_START = "com.mattpocock.avd.screenrecord.START";
    private static final String ACTION_STOP = "com.mattpocock.avd.screenrecord.STOP";
    private static final String EXTRA_RESULT_CODE = "resultCode";
    private static final String EXTRA_DATA = "data";
    private static final String EXTRA_MAX_SEC = "maxDurationSec";
    private static final String EXTRA_DELAY_SEC = "delaySec";
    private static final String EXTRA_AUDIO = "audio";
    private static final String EXTRA_WIDTH = "width";
    private static final String EXTRA_HEIGHT = "height";

    private final Handler main = new Handler(Looper.getMainLooper());

    private MediaProjection projection;
    private MediaProjection.Callback projectionCallback;
    private VirtualDisplay virtualDisplay;
    private MediaRecorder recorder;
    private ParcelFileDescriptor outputFd;
    private Uri outputUri; // API 29+ 的 MediaStore 項目
    private File outputFile; // API 24–28 的檔案
    private String outputName = "";
    private boolean recording;
    /** 授權後等待倒數結束、尚未開始錄影。 */
    private boolean countingDown;
    private boolean autoStopped;
    private int maxDurationSec;
    /** 本次是否錄麥克風（design.md D8）。 */
    private boolean withAudio;
    /** 由呼叫端指定的螢幕尺寸（橫向網頁錄影用）；0 表示由服務自己查。 */
    private int forcedWidth;
    private int forcedHeight;
    private Runnable pendingBegin;
    private Runnable autoStopTask;

    static void start(Context context, int resultCode, Intent data, int maxDurationSec, int delaySec, boolean audio) {
        start(context, resultCode, data, maxDurationSec, delaySec, audio, 0, 0);
    }

    static void start(Context context, int resultCode, Intent data, int maxDurationSec, int delaySec,
                      boolean audio, int width, int height) {
        Intent intent = new Intent(context, ScreenRecordService.class);
        intent.setAction(ACTION_START);
        intent.putExtra(EXTRA_RESULT_CODE, resultCode);
        intent.putExtra(EXTRA_DATA, data);
        intent.putExtra(EXTRA_MAX_SEC, ScreenRecordProfile.clampMaxDurationSec(maxDurationSec));
        intent.putExtra(EXTRA_DELAY_SEC, ScreenRecordProfile.clampDelaySec(delaySec));
        intent.putExtra(EXTRA_AUDIO, audio);
        intent.putExtra(EXTRA_WIDTH, width);
        intent.putExtra(EXTRA_HEIGHT, height);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Exception e) {
            Log.e(TAG, "無法啟動錄影服務", e);
            ScreenRecordManager.get().onFailed("無法啟動錄影：" + e.getMessage());
        }
    }

    static void stop(Context context) {
        if (!ScreenRecordManager.get().isActive()) return;
        Intent intent = new Intent(context, ScreenRecordService.class);
        intent.setAction(ACTION_STOP);
        try {
            context.startService(intent);
        } catch (Exception e) {
            Log.w(TAG, "無法送出停止指令", e);
        }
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
            if (recording) {
                finishRecording();
            } else if (countingDown) {
                cancelCountdown();
            } else {
                stopSelf();
            }
            return START_NOT_STICKY;
        }
        if (!ACTION_START.equals(action) || recording || countingDown) {
            // 系統重啟服務（沒有授權資料）或重複啟動：不處理
            if (!recording && !countingDown) stopSelf();
            return START_NOT_STICKY;
        }
        final int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED);
        final Intent data = intent.getParcelableExtra(EXTRA_DATA);
        maxDurationSec = ScreenRecordProfile.clampMaxDurationSec(intent.getIntExtra(EXTRA_MAX_SEC, 0));
        int delaySec = ScreenRecordProfile.clampDelaySec(intent.getIntExtra(EXTRA_DELAY_SEC, 0));
        withAudio = intent.getBooleanExtra(EXTRA_AUDIO, false);
        forcedWidth = intent.getIntExtra(EXTRA_WIDTH, 0);
        forcedHeight = intent.getIntExtra(EXTRA_HEIGHT, 0);
        if (delaySec <= 0) {
            beginRecording(resultCode, data);
            return START_NOT_STICKY;
        }
        // 倒數：先進前景（通知顯示倒數與「取消」），時間到才取得投影並開始（design.md D6）
        countingDown = true;
        long startsAt = System.currentTimeMillis() + delaySec * 1000L;
        try {
            goForeground(buildCountdownNotification(delaySec));
        } catch (Exception e) {
            Log.e(TAG, "倒數階段進入前景失敗", e);
            countingDown = false;
            abort("無法開始錄影：" + e.getMessage());
            return START_NOT_STICKY;
        }
        ScreenRecordManager.get().onCountdown(startsAt);
        pendingBegin = new Runnable() {
            @Override
            public void run() {
                pendingBegin = null;
                countingDown = false;
                beginRecording(resultCode, data);
            }
        };
        main.postDelayed(pendingBegin, delaySec * 1000L);
        return START_NOT_STICKY;
    }

    private void cancelCountdown() {
        if (pendingBegin != null) main.removeCallbacks(pendingBegin);
        pendingBegin = null;
        countingDown = false;
        ScreenRecordManager.get().onCancelled();
        stopForegroundCompat();
        stopSelf();
    }

    @Override
    public void onDestroy() {
        if (pendingBegin != null) main.removeCallbacks(pendingBegin);
        pendingBegin = null;
        if (countingDown) {
            countingDown = false;
            ScreenRecordManager.get().onCancelled();
        }
        // 服務被系統結束時，若還在錄就盡力收尾（讓已錄的內容可播放）
        if (recording) finishRecording();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ---- 開始 ----

    private void beginRecording(int resultCode, Intent data) {
        try {
            long startedAt = System.currentTimeMillis();
            goForeground(buildNotification(startedAt));

            MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            if (mpm == null || data == null || resultCode != Activity.RESULT_OK) {
                throw new IllegalStateException("沒有取得螢幕擷取授權");
            }
            projection = mpm.getMediaProjection(resultCode, data);
            if (projection == null) throw new IllegalStateException("無法取得螢幕擷取");
            // Android 14 起，建立 VirtualDisplay 前必須先註冊 Callback（design.md D2）
            projectionCallback = new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    // 使用者從狀態列停止分享，或系統回收投影：保存已錄內容
                    if (recording) finishRecording();
                }
            };
            projection.registerCallback(projectionCallback, main);

            int[] screen = forcedWidth > 0 && forcedHeight > 0
                    ? new int[]{forcedWidth, forcedHeight} : screenSize(this);
            int[] size = ScreenRecordProfile.outputSize(screen[0], screen[1]);
            prepareOutput();
            recorder = createRecorder(size[0], size[1]);
            virtualDisplay = projection.createVirtualDisplay(
                    "AVDScreenRecord", size[0], size[1], getResources().getDisplayMetrics().densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, recorder.getSurface(), null, null);
            recorder.start();
            recording = true;
            autoStopped = false;
            if (maxDurationSec > 0) {
                // 時長上限：時間到自動停止並存檔（design.md D7）
                autoStopTask = new Runnable() {
                    @Override
                    public void run() {
                        autoStopTask = null;
                        if (recording) {
                            autoStopped = true;
                            finishRecording();
                        }
                    }
                };
                main.postDelayed(autoStopTask, maxDurationSec * 1000L);
            }
            ScreenRecordManager.get().onStarted(outputName, maxDurationSec, withAudio);
        } catch (Exception e) {
            Log.e(TAG, "開始錄影失敗", e);
            abort("無法開始錄影：" + e.getMessage());
        }
    }

    private void goForeground(Notification notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
            // 錄麥克風時前景服務型別必須含 microphone（API 30 起；Android 14 起缺了會被拒用麥克風）
            if (withAudio && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
            }
            startForeground(NOTIFICATION_ID, notification, type);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    /** 螢幕目前的實際像素尺寸（含系統列）；服務與網頁錄影頁面共用。 */
    static int[] screenSize(Context context) {
        WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.graphics.Rect b = wm.getMaximumWindowMetrics().getBounds();
            return new int[]{b.width(), b.height()};
        }
        DisplayMetrics dm = new DisplayMetrics();
        if (wm != null) {
            wm.getDefaultDisplay().getRealMetrics(dm);
        } else {
            dm = context.getResources().getDisplayMetrics();
        }
        return new int[]{dm.widthPixels, dm.heightPixels};
    }

    /** 決定輸出位置並開啟檔案描述元（design.md D3）。 */
    private void prepareOutput() throws Exception {
        outputName = ScreenRecordProfile.fileName(new Date(), TimeZone.getDefault());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver resolver = getContentResolver();
            ContentValues values = new ContentValues();
            values.put(MediaStore.Video.Media.DISPLAY_NAME, outputName);
            values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
            values.put(MediaStore.Video.Media.RELATIVE_PATH, LOCATION);
            values.put(MediaStore.Video.Media.IS_PENDING, 1);
            outputUri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
            if (outputUri == null) throw new IllegalStateException("無法在 " + LOCATION + " 建立檔案");
            outputFd = resolver.openFileDescriptor(outputUri, "rw");
            if (outputFd == null) throw new IllegalStateException("無法寫入 " + LOCATION);
        } else {
            File dir = getExternalFilesDir(Environment.DIRECTORY_MOVIES);
            if (dir == null) throw new IllegalStateException("沒有可用的儲存空間");
            if (!dir.exists() && !dir.mkdirs()) throw new IllegalStateException("無法建立資料夾");
            outputFile = new File(dir, outputName);
        }
    }

    private MediaRecorder createRecorder(int width, int height) throws Exception {
        MediaRecorder r = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ? new MediaRecorder(this) : new MediaRecorder();
        // 音訊來源必須在 setOutputFormat 之前設定
        if (withAudio) r.setAudioSource(MediaRecorder.AudioSource.MIC);
        r.setVideoSource(MediaRecorder.VideoSource.SURFACE);
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
        r.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
        r.setVideoSize(width, height);
        r.setVideoFrameRate(ScreenRecordProfile.FRAME_RATE);
        r.setVideoEncodingBitRate(ScreenRecordProfile.bitRate(width, height));
        if (withAudio) {
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            r.setAudioEncodingBitRate(ScreenRecordProfile.AUDIO_BIT_RATE);
            r.setAudioSamplingRate(ScreenRecordProfile.AUDIO_SAMPLE_RATE);
            r.setAudioChannels(1);
        }
        if (outputFd != null) {
            r.setOutputFile(outputFd.getFileDescriptor());
        } else {
            r.setOutputFile(outputFile.getAbsolutePath());
        }
        r.prepare();
        return r;
    }

    // ---- 結束 ----

    /** 停止並存檔，結果一律回報給 {@link ScreenRecordManager}（畫面不在時沒有監聽者，狀態仍會更新）。 */
    private void finishRecording() {
        boolean wasRecording = recording;
        recording = false;
        if (autoStopTask != null) main.removeCallbacks(autoStopTask);
        autoStopTask = null;
        boolean valid = false;
        try {
            if (wasRecording && recorder != null) {
                recorder.stop();
                valid = true;
            }
        } catch (RuntimeException e) {
            // 錄得太短，沒有任何畫面時 stop() 會丟例外（design.md D5）
            Log.w(TAG, "MediaRecorder.stop 失敗（可能錄得太短）", e);
        }
        releaseAll();

        String uriText = null;
        if (valid) {
            valid = finalizeOutput();
            uriText = outputUri == null ? "" : outputUri.toString();
        } else {
            discardOutput();
        }
        if (valid) {
            ScreenRecordManager.get().onSaved(outputName, uriText, LOCATION, autoStopped);
        } else {
            ScreenRecordManager.get().onFailed("錄影時間太短，沒有儲存");
        }
        stopForegroundCompat();
        stopSelf();
    }

    /** 開始階段失敗：清掉所有東西並回報。 */
    private void abort(String message) {
        recording = false;
        if (autoStopTask != null) main.removeCallbacks(autoStopTask);
        autoStopTask = null;
        releaseAll();
        discardOutput();
        ScreenRecordManager.get().onFailed(message);
        stopForegroundCompat();
        stopSelf();
    }

    private void releaseAll() {
        try {
            if (virtualDisplay != null) virtualDisplay.release();
        } catch (Exception e) {
            Log.w(TAG, "釋放 VirtualDisplay 失敗", e);
        }
        virtualDisplay = null;
        try {
            if (recorder != null) recorder.release();
        } catch (Exception e) {
            Log.w(TAG, "釋放 MediaRecorder 失敗", e);
        }
        recorder = null;
        try {
            if (projection != null) {
                if (projectionCallback != null) projection.unregisterCallback(projectionCallback);
                projection.stop();
            }
        } catch (Exception e) {
            Log.w(TAG, "釋放 MediaProjection 失敗", e);
        }
        projection = null;
        projectionCallback = null;
        try {
            if (outputFd != null) outputFd.close();
        } catch (Exception e) {
            Log.w(TAG, "關閉輸出檔失敗", e);
        }
        outputFd = null;
    }

    /** API 29+ 把 IS_PENDING 設回 0 讓相簿看得到；回傳是否成功。 */
    private boolean finalizeOutput() {
        if (outputUri == null) return outputFile != null && outputFile.exists();
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Video.Media.IS_PENDING, 0);
            getContentResolver().update(outputUri, values, null, null);
            return true;
        } catch (Exception e) {
            Log.e(TAG, "無法完成檔案", e);
            return false;
        }
    }

    private void discardOutput() {
        try {
            if (outputUri != null) getContentResolver().delete(outputUri, null, null);
            if (outputFile != null && outputFile.exists() && !outputFile.delete()) {
                Log.w(TAG, "無法刪除半成品檔案");
            }
        } catch (Exception e) {
            Log.w(TAG, "刪除半成品失敗", e);
        }
    }

    @SuppressWarnings("deprecation")
    private void stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(Service.STOP_FOREGROUND_REMOVE);
            } else {
                stopForeground(true);
            }
        } catch (Exception e) {
            Log.w(TAG, "stopForeground 失敗", e);
        }
    }

    // ---- 通知 ----

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "螢幕錄影", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("螢幕錄影進行中的持續性通知，含計時與停止按鈕");
        manager.createNotificationChannel(channel);
    }

    private Notification buildNotification(long startedAtMs) {
        Intent stopIntent = new Intent(this, ScreenRecordService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(
                this, 0, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("螢幕錄影中")
                .setContentText(maxDurationSec > 0
                        ? "最長 " + describeDuration(maxDurationSec) + "，點「停止」可提早結束"
                        : "點「停止」結束並存到 " + LOCATION)
                .setSubText(withAudio ? "含麥克風聲音" : null)
                .setSmallIcon(android.R.drawable.presence_video_online)
                .setContentIntent(RadioAlarmScheduler.buildShowIntent(this))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setUsesChronometer(true)
                .setWhen(startedAtMs)
                .addAction(0, "停止", stopPending)
                .build();
    }

    private Notification buildCountdownNotification(int delaySec) {
        Intent stopIntent = new Intent(this, ScreenRecordService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(
                this, 1, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("螢幕錄影即將開始")
                .setContentText(delaySec + " 秒後開始錄影，點「取消」放棄")
                .setSmallIcon(android.R.drawable.presence_video_online)
                .setContentIntent(RadioAlarmScheduler.buildShowIntent(this))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(0, "取消", stopPending)
                .build();
    }

    /** 通知用的時長文字：整分鐘顯示「N 分鐘」，其餘「N 秒」。 */
    static String describeDuration(int seconds) {
        if (seconds >= 60 && seconds % 60 == 0) return (seconds / 60) + " 分鐘";
        return seconds + " 秒";
    }
}
