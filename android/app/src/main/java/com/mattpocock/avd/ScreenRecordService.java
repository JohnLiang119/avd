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

    static void start(Context context, int resultCode, Intent data) {
        Intent intent = new Intent(context, ScreenRecordService.class);
        intent.setAction(ACTION_START);
        intent.putExtra(EXTRA_RESULT_CODE, resultCode);
        intent.putExtra(EXTRA_DATA, data);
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
        if (!ScreenRecordManager.get().isRecording()) return;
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
            } else {
                stopSelf();
            }
            return START_NOT_STICKY;
        }
        if (!ACTION_START.equals(action) || recording) {
            // 系統重啟服務（沒有授權資料）或重複啟動：不處理
            if (!recording) stopSelf();
            return START_NOT_STICKY;
        }
        int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED);
        Intent data = intent.getParcelableExtra(EXTRA_DATA);
        beginRecording(resultCode, data);
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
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
            Notification notification = buildNotification(startedAt);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }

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

            int[] screen = screenSize();
            int[] size = ScreenRecordProfile.outputSize(screen[0], screen[1]);
            prepareOutput();
            recorder = createRecorder(size[0], size[1]);
            virtualDisplay = projection.createVirtualDisplay(
                    "AVDScreenRecord", size[0], size[1], getResources().getDisplayMetrics().densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, recorder.getSurface(), null, null);
            recorder.start();
            recording = true;
            ScreenRecordManager.get().onStarted(outputName);
        } catch (Exception e) {
            Log.e(TAG, "開始錄影失敗", e);
            abort("無法開始錄影：" + e.getMessage());
        }
    }

    private int[] screenSize() {
        WindowManager wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.graphics.Rect b = wm.getMaximumWindowMetrics().getBounds();
            return new int[]{b.width(), b.height()};
        }
        DisplayMetrics dm = new DisplayMetrics();
        if (wm != null) {
            wm.getDefaultDisplay().getRealMetrics(dm);
        } else {
            dm = getResources().getDisplayMetrics();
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
        r.setVideoSource(MediaRecorder.VideoSource.SURFACE);
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
        r.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
        r.setVideoSize(width, height);
        r.setVideoFrameRate(ScreenRecordProfile.FRAME_RATE);
        r.setVideoEncodingBitRate(ScreenRecordProfile.bitRate(width, height));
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
            ScreenRecordManager.get().onSaved(outputName, uriText, LOCATION);
        } else {
            ScreenRecordManager.get().onFailed("錄影時間太短，沒有儲存");
        }
        stopForegroundCompat();
        stopSelf();
    }

    /** 開始階段失敗：清掉所有東西並回報。 */
    private void abort(String message) {
        recording = false;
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
                .setContentText("點「停止」結束並存到 " + LOCATION)
                .setSmallIcon(android.R.drawable.presence_video_online)
                .setContentIntent(RadioAlarmScheduler.buildShowIntent(this))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setUsesChronometer(true)
                .setWhen(startedAtMs)
                .addAction(0, "停止", stopPending)
                .build();
    }
}
