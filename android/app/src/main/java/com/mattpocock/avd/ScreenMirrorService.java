package com.mattpocock.avd;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.Manifest;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.AudioManager;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.view.Display;
import android.view.Surface;

import com.mattpocock.avd.camstream.CamStream;

import org.json.JSONObject;

/**
 * 投螢幕（OpenSpec screen-mirror-hotspot）：手機螢幕即時編碼成 H.264，經熱點送到電視上的「AVD 鏡頭接收」。
 *
 * <ul>
 *   <li>D2：VirtualDisplay 只建一次（Android 14 起同一個 MediaProjection 只能建一次），之後只換 Surface、resize。</li>
 *   <li>D3：送出尺寸依內容方向縮到 1920×1080 以內；手機轉向、分享內容大小改變時重建編碼器。</li>
 *   <li>D4：前景服務（mediaProjection），通知列有「停止」；狀態以 JSON 推給前端。</li>
 *   <li>screen-mirror-audio D2：連上支援聲音的接收端時同時擷取手機播放的聲音；無法擷取時只投畫面並註明原因。</li>
 *   <li>screen-mirror-av-sync D5：聲音送到電視時可把手機媒體音量設為 0，結束時還原（使用者自己調過就不蓋回）。</li>
 *   <li>screen-mirror-dim：畫面送到電視時可把手機亮度調到最低、螢幕保持亮著，結束時還原（{@link PhoneDimmer}）。</li>
 * </ul>
 */
public class ScreenMirrorService extends Service implements HotspotCameraLink.Listener {

    private static final String TAG = "ScreenMirror";
    private static final String CHANNEL = "screen_mirror";
    private static final int NOTIFICATION_ID = 4109;
    private static final String ACTION_STOP = "com.mattpocock.avd.SCREEN_MIRROR_STOP";
    private static final String EXTRA_RESULT_CODE = "resultCode";
    private static final String EXTRA_DATA = "data";
    private static final String EXTRA_TV_HOST = "tvHost";
    private static final String EXTRA_MUTE_PHONE = "mutePhone";
    private static final String ACTION_SET_MUTE = "com.mattpocock.avd.SCREEN_MIRROR_SET_MUTE";
    private static final String EXTRA_DIM_PHONE = "dimPhone";
    private static final String ACTION_SET_DIM = "com.mattpocock.avd.SCREEN_MIRROR_SET_DIM";
    private static final String PREFS = "screen_mirror";
    /** 靜音前的媒體音量；有值代表手機目前是被我們靜音的（服務被殺時下次啟動據此還原）。 */
    private static final String KEY_SAVED_VOLUME = "savedMusicVolume";

    private static volatile boolean serviceRunning;
    private static final int MAX_LONG = 1920;
    private static final int MAX_SHORT = 1080;

    /** 狀態推給前端（{@link ScreenMirrorPlugin}）。 */
    interface StatusListener {
        void onMirrorStatus(JSONObject status);
    }

    private static volatile StatusListener statusListener;
    private static volatile JSONObject lastStatus = status(false, "stopped", "", 0, 0, 0, false, "", "");

    static void setStatusListener(StatusListener l) {
        statusListener = l;
    }

    static JSONObject currentStatus() {
        return lastStatus;
    }

    static void start(Context context, int resultCode, Intent data, String tvHost, boolean mutePhone, boolean dimPhone) {
        Intent intent = new Intent(context, ScreenMirrorService.class);
        intent.putExtra(EXTRA_RESULT_CODE, resultCode);
        intent.putExtra(EXTRA_MUTE_PHONE, mutePhone);
        intent.putExtra(EXTRA_DIM_PHONE, dimPhone);
        intent.putExtra(EXTRA_DATA, data);
        if (tvHost != null) intent.putExtra(EXTRA_TV_HOST, tvHost);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    /** 投放中切換「投螢幕時手機靜音」；沒在投放時不做事（偏好由前端保存，下次開始時帶入）。 */
    static void setMutePhone(Context context, boolean mute) {
        if (!serviceRunning) return;
        Intent intent = new Intent(context, ScreenMirrorService.class).setAction(ACTION_SET_MUTE)
                .putExtra(EXTRA_MUTE_PHONE, mute);
        try {
            context.startService(intent);
        } catch (Exception e) {
            Log.w(TAG, "切換手機靜音失敗", e);
        }
    }

    /**
     * 投放中切換「投螢幕時手機調暗」，或從系統設定授權回來後重試（dim 為 null 時沿用目前設定）。
     * 沒在投放時不做事。
     */
    static void setDimPhone(Context context, Boolean dim) {
        if (!serviceRunning) return;
        Intent intent = new Intent(context, ScreenMirrorService.class).setAction(ACTION_SET_DIM);
        if (dim != null) intent.putExtra(EXTRA_DIM_PHONE, dim.booleanValue());
        try {
            context.startService(intent);
        } catch (Exception e) {
            Log.w(TAG, "切換手機調暗失敗", e);
        }
    }

    /** App 啟動時：服務沒在跑卻留有靜音或調暗紀錄（上次被強制關閉），把音量與亮度還原。 */
    static void restoreVolumeIfIdle(Context context) {
        if (serviceRunning) return;
        restoreSavedVolume(context);
        PhoneDimmer.restoreSaved(context);
    }

    /**
     * 還原靜音前的媒體音量：只在目前仍是 0（我們設的）時還原；使用者已自己調過就不動。
     * 回傳 true 表示使用者自己調過音量。
     */
    private static boolean restoreSavedVolume(Context context) {
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        int saved = p.getInt(KEY_SAVED_VOLUME, -1);
        if (saved < 0) return false;
        p.edit().remove(KEY_SAVED_VOLUME).commit();
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return false;
        try {
            int current = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            if (current != 0) {
                Log.i(TAG, "手機音量已被使用者調成 " + current + "，不還原");
                return true;
            }
            am.setStreamVolume(AudioManager.STREAM_MUSIC, saved, 0);
            Log.i(TAG, "手機媒體音量還原為 " + saved);
        } catch (Exception e) {
            Log.w(TAG, "還原手機音量失敗", e);
        }
        return false;
    }

    static void stop(Context context) {
        Intent intent = new Intent(context, ScreenMirrorService.class).setAction(ACTION_STOP);
        try {
            context.startService(intent);
        } catch (Exception e) {
            // 服務沒在跑（背景限制下 startService 會丟例外）：沒有東西要停
            Log.w(TAG, "停止投螢幕：服務未執行", e);
        }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private MediaProjection projection;
    private MediaProjection.Callback projectionCallback;
    private VirtualDisplay virtualDisplay;
    private HotspotCameraLink link;
    private DisplayManager displayManager;
    private boolean running;
    /** 分享內容的大小：單一 App 分享時由 onCapturedContentResize 提供，否則取手機螢幕大小。 */
    private int contentWidth;
    private int contentHeight;
    private boolean contentSizeFromProjection;
    private int encodeWidth;
    private int encodeHeight;
    private int sendFps;
    private ScreenAudioCapture audio;
    /** 電視沒有聲音的原因；有聲或尚未連上時為空。 */
    private String audioNote = "";
    /** 使用者要「投螢幕時手機靜音」。 */
    private boolean mutePhoneWanted = true;
    /** 手機目前被我們靜音中。 */
    private boolean phoneMuted;
    /** 這次投放中使用者自己調過音量：不再自動靜音。 */
    private boolean userOverrodeVolume;
    /** 使用者要「投螢幕時手機調暗」。 */
    private boolean dimPhoneWanted;
    private PhoneDimmer dimmer;

    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override
        public void onDisplayAdded(int displayId) {
        }

        @Override
        public void onDisplayRemoved(int displayId) {
        }

        @Override
        public void onDisplayChanged(int displayId) {
            if (displayId != Display.DEFAULT_DISPLAY || contentSizeFromProjection) return;
            int[] size = screenSize();
            setContentSize(size[0], size[1]);
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || ACTION_STOP.equals(intent.getAction())) {
            finish("已停止投螢幕");
            return START_NOT_STICKY;
        }
        if (ACTION_SET_MUTE.equals(intent.getAction())) {
            if (running) {
                mutePhoneWanted = intent.getBooleanExtra(EXTRA_MUTE_PHONE, true);
                if (mutePhoneWanted) {
                    userOverrodeVolume = false; // 使用者明確要靜音
                    if (audio != null) mutePhone();
                } else {
                    unmutePhone();
                }
                publish("connected", "");
            } else {
                stopSelf(); // 沒在投放：不留下空的服務
            }
            return START_NOT_STICKY;
        }
        if (ACTION_SET_DIM.equals(intent.getAction())) {
            if (running) {
                if (intent.hasExtra(EXTRA_DIM_PHONE)) {
                    dimPhoneWanted = intent.getBooleanExtra(EXTRA_DIM_PHONE, false);
                    if (dimPhoneWanted) dimmer.reset(); // 使用者明確要調暗
                }
                applyDim();
                publish("connected", "");
            } else {
                stopSelf();
            }
            return START_NOT_STICKY;
        }
        if (running) {
            // 已在投放：只更新電視位址提示
            if (link != null) link.setHintHost(intent.getStringExtra(EXTRA_TV_HOST));
            return START_NOT_STICKY;
        }
        restoreSavedVolume(this); // 上次被強制結束留下的靜音
        PhoneDimmer.restoreSaved(this); // 與調暗
        mutePhoneWanted = intent.getBooleanExtra(EXTRA_MUTE_PHONE, true);
        dimPhoneWanted = intent.getBooleanExtra(EXTRA_DIM_PHONE, false);
        dimmer = new PhoneDimmer(this);
        userOverrodeVolume = false;
        phoneMuted = false;
        try {
            goForeground("尋找電視上的「AVD 鏡頭接收」…", hasRecordAudio());
            int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED);
            Intent data = intent.getParcelableExtra(EXTRA_DATA);
            MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            if (mpm == null || data == null || resultCode != Activity.RESULT_OK) {
                throw new IllegalStateException("沒有取得螢幕擷取授權");
            }
            projection = mpm.getMediaProjection(resultCode, data);
            if (projection == null) throw new IllegalStateException("無法取得螢幕擷取");
            // Android 14 起，建立 VirtualDisplay 前必須先註冊 Callback
            projectionCallback = new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    // 使用者從狀態列停止分享，或系統收回
                    finish("螢幕分享已停止");
                }

                @Override
                public void onCapturedContentResize(int width, int height) {
                    // API 34：分享內容（整個螢幕或單一 App）的實際大小
                    if (width <= 0 || height <= 0) return;
                    contentSizeFromProjection = true;
                    setContentSize(width, height);
                }
            };
            projection.registerCallback(projectionCallback, main);

            int[] screen = screenSize();
            contentWidth = screen[0];
            contentHeight = screen[1];
            int[] size = CamStream.fitWithin(contentWidth, contentHeight, MAX_LONG, MAX_SHORT);
            // 先不接 Surface：沒連上電視時不編碼（D2）
            virtualDisplay = projection.createVirtualDisplay("AVD-ScreenMirror", size[0], size[1],
                    getResources().getDisplayMetrics().densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, null, null, main);
            displayManager = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
            displayManager.registerDisplayListener(displayListener, main);

            link = new HotspotCameraLink(this, this);
            link.setHintHost(intent.getStringExtra(EXTRA_TV_HOST));
            running = true;
            serviceRunning = true;
            link.start();
            publish("searching", "尋找電視上的「AVD 鏡頭接收」…");
        } catch (Exception e) {
            Log.e(TAG, "無法開始投螢幕", e);
            finish("無法開始投螢幕：" + e.getMessage());
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        finish(null);
        super.onDestroy();
    }

    // ---- 尺寸 ----

    private int[] screenSize() {
        DisplayManager dm = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
        Display d = dm == null ? null : dm.getDisplay(Display.DEFAULT_DISPLAY);
        Point p = new Point();
        if (d != null) d.getRealSize(p);
        if (p.x <= 0 || p.y <= 0) {
            p.x = getResources().getDisplayMetrics().widthPixels;
            p.y = getResources().getDisplayMetrics().heightPixels;
        }
        return new int[]{p.x, p.y};
    }

    private void setContentSize(int width, int height) {
        if (width == contentWidth && height == contentHeight) return;
        contentWidth = width;
        contentHeight = height;
        Log.i(TAG, "分享內容大小 " + width + "x" + height);
        if (running && link != null && link.isConnected()) attachEncoder();
    }

    /** 依目前內容大小建編碼器並接到 VirtualDisplay；尺寸不變且已接上時不動。 */
    private void attachEncoder() {
        if (virtualDisplay == null || link == null) return;
        int[] size = CamStream.fitWithin(contentWidth, contentHeight, MAX_LONG, MAX_SHORT);
        if (size[0] == encodeWidth && size[1] == encodeHeight && virtualDisplay.getSurface() != null) return;
        virtualDisplay.setSurface(null); // 先拿掉舊 Surface，再釋放舊編碼器
        Surface surface = link.startScreenEncoder(size[0], size[1]);
        if (surface == null) {
            encodeWidth = 0;
            encodeHeight = 0;
            return;
        }
        encodeWidth = size[0];
        encodeHeight = size[1];
        virtualDisplay.resize(size[0], size[1], getResources().getDisplayMetrics().densityDpi);
        virtualDisplay.setSurface(surface);
    }

    private void detachEncoder() {
        if (virtualDisplay != null) virtualDisplay.setSurface(null);
        if (link != null) link.releaseEncoder();
        encodeWidth = 0;
        encodeHeight = 0;
        sendFps = 0;
    }

    // ---- HotspotCameraLink.Listener ----

    @Override
    public void onLinkConnected(String name, int width, int height) {
        if (!running) return;
        Log.i(TAG, "已連上電視：" + name);
        attachEncoder();
        startAudio();
        applyDim();
        publish("connected", "");
    }

    @Override
    public void onLinkDisconnected(String reason) {
        if (!running) return;
        detachEncoder();
        stopAudio();
        if (dimmer != null) dimmer.undim();
        audioNote = "";
        publish("searching", "電視已中斷（" + reason + "），重新尋找…");
    }

    @Override
    public void onStreamSize(int width, int height) {
        publish("connected", "");
    }

    @Override
    public void onEncoderFailed(int width, int height) {
        publish("error", "無法建立 " + width + "×" + height + " 的編碼器");
    }

    @Override
    public void onSendRate(int fps) {
        if (!running || fps == sendFps) return;
        sendFps = fps;
        publish("connected", "");
    }

    // ---- 聲音（screen-mirror-audio）----

    private boolean hasRecordAudio() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    /** 連上電視後開始擷取聲音；做不到時記下原因，照常只投畫面。 */
    private void startAudio() {
        stopCapture();
        final HotspotCameraLink l = link;
        if (l == null || projection == null) return;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            audioNote = "手機需 Android 10 以上";
        } else if (!hasRecordAudio()) {
            audioNote = "未允許錄音";
        } else if (!l.tvSupportsAudio()) {
            audioNote = "請更新電視上的 AVD 鏡頭接收";
        } else {
            try {
                ScreenAudioCapture a = new ScreenAudioCapture(projection, new ScreenAudioCapture.Sink() {
                    @Override
                    public void onAudioConfig(int sampleRate, int channels, byte[] csd, int offset, int length) {
                        l.sendAudioConfig(sampleRate, channels, csd, offset, length);
                    }

                    @Override
                    public void onAudio(long ptsUs, byte[] data, int offset, int length) {
                        l.sendAudio(ptsUs, data, offset, length);
                    }
                });
                a.start();
                audio = a;
                audioNote = "";
                mutePhone();
                return;
            } catch (Exception e) {
                Log.e(TAG, "無法擷取聲音，只投畫面", e);
                audioNote = "無法擷取聲音";
            }
        }
        Log.i(TAG, "電視無聲：" + audioNote);
    }

    /** 停止擷取聲音並還原手機音量（電視斷線或結束）。 */
    private void stopAudio() {
        stopCapture();
        unmutePhone();
    }

    private void stopCapture() {
        ScreenAudioCapture a = audio;
        audio = null;
        if (a != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) a.stop(); // 只在 Android 10 起建立
    }

    // ---- 手機調暗（screen-mirror-dim）----

    /** 依開關與連線狀態調暗或還原：畫面正送到電視時才調暗。 */
    private void applyDim() {
        if (dimmer == null) return;
        boolean sending = link != null && link.isConnected() && encodeWidth > 0;
        if (dimPhoneWanted && sending) {
            dimmer.dim();
        } else {
            dimmer.undim();
        }
    }

    /** 想調暗卻沒有「修改系統設定」權限時的說明；其餘為空。 */
    private String dimNote() {
        return dimPhoneWanted && !PhoneDimmer.canWriteSettings(this) ? "需允許修改系統設定" : "";
    }

    // ---- 手機靜音（screen-mirror-av-sync D5）----

    /** 聲音已送到電視：記下媒體音量並設為 0（耳機也會安靜）。 */
    private void mutePhone() {
        if (!mutePhoneWanted || userOverrodeVolume || phoneMuted) return;
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am == null || am.isVolumeFixed()) return;
        try {
            int current = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            if (current > 0) {
                getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_SAVED_VOLUME, current).commit();
                am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);
                Log.i(TAG, "投螢幕時手機靜音（原媒體音量 " + current + "）");
            }
            phoneMuted = true;
        } catch (Exception e) {
            Log.w(TAG, "無法把手機靜音", e);
            getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_SAVED_VOLUME).commit();
        }
    }

    private void unmutePhone() {
        if (!phoneMuted) return;
        phoneMuted = false;
        if (restoreSavedVolume(this)) userOverrodeVolume = true;
    }

    // ---- 結束 ----

    private void finish(String message) {
        boolean wasRunning = running;
        running = false;
        serviceRunning = false;
        stopAudio();
        if (dimmer != null) dimmer.undim();
        audioNote = "";
        if (link != null) {
            link.stop(); // 電視收起畫面（BYE）
            link.releaseEncoder();
            link = null;
        }
        if (displayManager != null) {
            displayManager.unregisterDisplayListener(displayListener);
            displayManager = null;
        }
        if (virtualDisplay != null) {
            virtualDisplay.release();
            virtualDisplay = null;
        }
        if (projection != null) {
            MediaProjection p = projection;
            projection = null;
            try {
                if (projectionCallback != null) p.unregisterCallback(projectionCallback);
                p.stop();
            } catch (Exception e) {
                Log.w(TAG, "停止螢幕擷取失敗", e);
            }
        }
        encodeWidth = 0;
        encodeHeight = 0;
        sendFps = 0;
        if (message != null || wasRunning) {
            lastStatus = status(false, message != null && message.startsWith("無法") ? "error" : "stopped",
                    "", 0, 0, 0, false, "", message == null ? "已停止投螢幕" : message);
            StatusListener l = statusListener;
            if (l != null) main.post(() -> l.onMirrorStatus(lastStatus));
        }
        try {
            stopForeground(true);
        } catch (Exception ignored) {
        }
        stopSelf();
    }

    // ---- 狀態與通知 ----

    private static JSONObject status(boolean active, String state, String tvName, int width, int height, int fps,
                                     boolean audio, String audioNote, String message) {
        JSONObject o = new JSONObject();
        try {
            o.put("active", active);
            o.put("state", state);
            o.put("tvName", tvName);
            o.put("width", width);
            o.put("height", height);
            o.put("fps", fps);
            o.put("audio", audio);
            o.put("audioNote", audioNote);
            o.put("message", message);
        } catch (Exception ignored) {
        }
        return o;
    }

    private void publish(String state, String message) {
        if (!running) return;
        boolean connected = link != null && link.isConnected();
        String name = connected ? link.tvName() : "";
        boolean withAudio = connected && audio != null;
        String note = connected ? audioNote : "";
        JSONObject s = status(true, state, name, connected ? encodeWidth : 0, connected ? encodeHeight : 0,
                connected ? sendFps : 0, withAudio, note, message);
        try {
            s.put("phoneMuted", withAudio && phoneMuted);
            s.put("mutePhone", mutePhoneWanted);
            s.put("phoneDimmed", dimmer != null && dimmer.isDimmed());
            s.put("dimPhone", dimPhoneWanted);
            s.put("dimNote", dimNote());
        } catch (Exception ignored) {
        }
        lastStatus = s;
        StatusListener l = statusListener;
        if (l != null) l.onMirrorStatus(s);
        String text = connected && encodeWidth > 0
                ? "投到 " + (name.isEmpty() ? "電視" : name) + "　" + encodeWidth + "×" + encodeHeight
                + (sendFps > 0 ? " @" + sendFps : "")
                + (withAudio ? (phoneMuted ? "　有聲（手機靜音）" : "　有聲") : note.isEmpty() ? "" : "　電視無聲：" + note)
                : (message == null || message.isEmpty() ? "尋找電視上的「AVD 鏡頭接收」…" : message);
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIFICATION_ID, buildNotification(text));
    }

    private Notification buildNotification(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(new NotificationChannel(CHANNEL, "投螢幕", NotificationManager.IMPORTANCE_LOW));
            }
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }
        PendingIntent stop = PendingIntent.getService(this, 0,
                new Intent(this, ScreenMirrorService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return b.setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("投螢幕到電視")
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "停止", stop).build())
                .build();
    }

    /**
     * Android 14 起前景服務錄音需要 microphone 類型；但沒有錄音權限時宣告 microphone 會被系統拒絕啟動，
     * 所以只在已允許錄音時加上（screen-mirror-audio D2）。
     */
    private void goForeground(String text, boolean withMicrophone) {
        Notification n = buildNotification(text);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && withMicrophone) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                    | ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIFICATION_ID, n);
        }
    }
}
