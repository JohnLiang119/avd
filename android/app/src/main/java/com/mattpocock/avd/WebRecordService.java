package com.mattpocock.avd;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Presentation;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Base64;
import android.util.Log;
import android.view.Display;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.core.app.NotificationCompat;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;

/**
 * 背景錄網頁影片（android-screen-record design.md D9）。
 *
 * 網頁不顯示在真實螢幕，而是在 App 自己建立的虛擬螢幕（VirtualDisplay）上以 Presentation 視窗播放，
 * 虛擬螢幕的畫面直接餵給 MediaRecorder。因為錄的不是真實螢幕，不需要螢幕擷取授權，
 * 錄影期間使用者可以照常操作手機、使用其他 App。
 *
 * 流程：LOADING（載入網頁、等 video 出現）→ STARTING（開始錄影、要求播放）→ PLAYING → ENDING。
 * 先開始錄影再播放，開頭才不會漏；播完自動停止存檔。
 */
public class WebRecordService extends Service {

    private static final String TAG = "WebRecordService";
    private static final String CHANNEL_ID = "ScreenRecordChannel";
    private static final int NOTIFICATION_ID = 4107;
    private static final int DONE_NOTIFICATION_ID = 4108;

    private static final String ACTION_START = "com.mattpocock.avd.webrecord.START";
    private static final String ACTION_STOP = "com.mattpocock.avd.webrecord.STOP";
    private static final String EXTRA_URL = "url";
    private static final String EXTRA_MAX_SEC = "maxDurationSec";
    private static final String EXTRA_AUDIO = "audio";
    private static final String EXTRA_AUDIO_MODE = "audioMode";
    private static final String EXTRA_MUTE = "mute";
    private static final String EXTRA_LOCK = "lockVolume";
    private static final String EXTRA_START_AT = "startAtSec";
    private static final String EXTRA_RESULT_CODE = "resultCode";
    private static final String EXTRA_DATA = "data";

    /** 虛擬螢幕：1920×1080、2x 密度（網頁看到的視窗約 960×540 CSS 像素，會得到手機版版面）。 */
    private static final int WIDTH = 1920;
    private static final int HEIGHT = 1080;
    private static final int DENSITY_DPI = 320;

    private static final long FIND_VIDEO_TIMEOUT_MS = 90_000L;
    private static final long PLAY_TIMEOUT_MS = 120_000L;
    private static final int MAX_PLAY_RETRIES = 3;

    /** 預覽縮圖：與虛擬螢幕同為 16:9，每秒一張。 */
    private static final int PREVIEW_W = 480;
    private static final int PREVIEW_H = 270;
    private static final long PREVIEW_INTERVAL_MS = 1000L;
    private static final int PREVIEW_JPEG_QUALITY = 55;

    /** 讓外掛把使用者在預覽圖上的點擊轉成網頁觸控（單一服務實例）。 */
    private static WebRecordService instance;

    /** 在虛擬螢幕的網頁上點一下；x、y 為 0..1 的相對位置（預覽圖與虛擬螢幕同為 16:9）。 */
    static boolean tap(float nx, float ny) {
        WebRecordService s = instance;
        if (s == null || s.phase == Phase.IDLE || s.phase == Phase.ENDING) return false;
        s.main.post(new TapTask(s, nx, ny));
        return true;
    }

    private static final class TapTask implements Runnable {
        private final WebRecordService service;
        private final float nx;
        private final float ny;

        TapTask(WebRecordService service, float nx, float ny) {
            this.service = service;
            this.nx = nx;
            this.ny = ny;
        }

        @Override
        public void run() {
            service.dispatchTap(nx, ny);
        }
    }

    private void dispatchTap(float nx, float ny) {
        final WebView wv = webView;
        if (wv == null || wv.getWidth() <= 0 || wv.getHeight() <= 0) return;
        final float x = Math.max(0f, Math.min(1f, nx)) * wv.getWidth();
        final float y = Math.max(0f, Math.min(1f, ny)) * wv.getHeight();
        long t = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0);
        down.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        wv.dispatchTouchEvent(down);
        down.recycle();
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                long u = SystemClock.uptimeMillis();
                MotionEvent up = MotionEvent.obtain(t, u, MotionEvent.ACTION_UP, x, y, 0);
                up.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
                wv.dispatchTouchEvent(up);
                up.recycle();
            }
        }, 80L);
    }

    private enum Phase { IDLE, LOADING, STARTING, PLAYING, ENDING }

    private final Handler main = new Handler(Looper.getMainLooper());
    private Phase phase = Phase.IDLE;

    private PowerManager.WakeLock wakeLock;
    private RecordOutput output;
    private MediaRecorder recorder;
    private VirtualDisplay virtualDisplay;
    private WebPresentation presentation;
    private WebView webView;

    private boolean recording;
    private boolean autoStopped;
    private boolean withAudio;
    /** 內部音訊（design.md D15）：需要一次螢幕擷取授權，只擷取本 App 自己的播放。 */
    private boolean internalAudioRequested;
    private boolean muteWhileRecording;
    private boolean lockVolume;
    /** 續錄：網頁影片開始播放前先跳到這個秒數（0＝從頭）。 */
    private int startAtSec;
    private android.media.projection.MediaProjection projection;
    private android.media.projection.MediaProjection.Callback projectionCallback;
    private InternalAudio internalAudio;
    private long videoStartNs;
    /** 「錄製時靜音」被手機拒絕：階段文字要持續提醒使用者自己調低音量。 */
    private boolean muteRefused;
    private int projectionResultCode;
    private Intent projectionData;
    private int maxDurationSec;
    private int playRetries;
    private boolean previewBusy;

    private final Runnable findTimeout = new Runnable() {
        @Override
        public void run() {
            if (phase == Phase.LOADING) fail("找不到網頁上的影片，已取消（網站可能需要登入或不支援）");
        }
    };
    private final Runnable playTimeout = new Runnable() {
        @Override
        public void run() {
            if (phase == Phase.STARTING) fail("影片沒有開始播放，已取消錄影");
        }
    };
    private final Runnable autoStopTask = new Runnable() {
        @Override
        public void run() {
            if (recording) {
                autoStopped = true;
                finishRecording();
            }
        }
    };

    /** 每秒擷取一張預覽縮圖給畫面（畫面不在看、或沒有監聽者時略過）。 */
    private final Runnable previewTask = new Runnable() {
        @Override
        public void run() {
            if (phase == Phase.ENDING || phase == Phase.IDLE) return;
            ScreenRecordManager m = ScreenRecordManager.get();
            if (m.isPreviewEnabled() && m.hasListeners() && !previewBusy) capturePreview();
            main.postDelayed(this, PREVIEW_INTERVAL_MS);
        }
    };

    static void start(Context context, String url, int maxDurationSec, String audioMode, boolean mute, boolean lockVolume, int startAtSec,
                      int projectionResultCode, Intent projectionData) {
        Intent intent = new Intent(context, WebRecordService.class);
        intent.setAction(ACTION_START);
        intent.putExtra(EXTRA_URL, url);
        intent.putExtra(EXTRA_MAX_SEC, ScreenRecordProfile.webMaxDurationSec(maxDurationSec));
        intent.putExtra(EXTRA_AUDIO_MODE, audioMode);
        intent.putExtra(EXTRA_MUTE, mute);
        intent.putExtra(EXTRA_LOCK, lockVolume);
        intent.putExtra(EXTRA_START_AT, Math.max(0, startAtSec));
        if (projectionData != null) {
            intent.putExtra(EXTRA_RESULT_CODE, projectionResultCode);
            intent.putExtra(EXTRA_DATA, projectionData);
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Exception e) {
            Log.e(TAG, "無法啟動網頁錄影服務", e);
            ScreenRecordManager.get().onFailed("無法啟動網頁錄影：" + e.getMessage());
        }
    }

    static void stop(Context context) {
        if (!ScreenRecordManager.get().isActive()) return;
        Intent intent = new Intent(context, WebRecordService.class);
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
        instance = this;
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            if (phase == Phase.LOADING || phase == Phase.STARTING && !recording) {
                cancel("已取消網頁錄影");
            } else if (recording) {
                finishRecording();
            } else {
                stopSelf();
            }
            return START_NOT_STICKY;
        }
        if (!ACTION_START.equals(action) || phase != Phase.IDLE) {
            if (phase == Phase.IDLE) stopSelf();
            return START_NOT_STICKY;
        }
        String url = intent.getStringExtra(EXTRA_URL);
        maxDurationSec = ScreenRecordProfile.webMaxDurationSec(intent.getIntExtra(EXTRA_MAX_SEC, 0));
        String audioMode = intent.getStringExtra(EXTRA_AUDIO_MODE);
        withAudio = "mic".equals(audioMode);
        projectionData = intent.getParcelableExtra(EXTRA_DATA);
        projectionResultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED);
        internalAudioRequested = "internal".equals(audioMode) && projectionData != null
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;
        muteWhileRecording = internalAudioRequested && intent.getBooleanExtra(EXTRA_MUTE, false);
        lockVolume = muteWhileRecording && intent.getBooleanExtra(EXTRA_LOCK, false);
        startAtSec = Math.max(0, intent.getIntExtra(EXTRA_START_AT, 0));
        if (!ScreenRecordProfile.isHttpUrl(url)) {
            ScreenRecordManager.get().onFailed("網址不正確");
            stopSelf();
            return START_NOT_STICKY;
        }
        phase = Phase.LOADING;
        ScreenRecordManager.get().onPreparing("正在載入網頁…");
        try {
            goForeground(buildNotification("正在開啟網頁…"));
            acquireWakeLock();
            setup(url.trim());
            main.postDelayed(findTimeout, FIND_VIDEO_TIMEOUT_MS);
            main.postDelayed(previewTask, PREVIEW_INTERVAL_MS);
        } catch (Exception e) {
            Log.e(TAG, "建立虛擬螢幕失敗", e);
            fail("這支手機無法背景錄製網頁：" + e.getMessage());
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        // 被系統結束時，若還在錄就盡力收尾（讓已錄的內容可播放）
        if (recording) {
            finishRecording();
        } else if (phase != Phase.IDLE && phase != Phase.ENDING) {
            cancel("網頁錄影已中止");
        }
        releaseAll();
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ---- 建立虛擬螢幕與網頁 ----

    private void setup(String url) throws Exception {
        output = RecordOutput.create(this);
        if (internalAudioRequested) acquireProjection();
        recorder = createRecorder();
        DisplayManager dm = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
        // PRESENTATION：可放 Presentation 視窗；OWN_CONTENT_ONLY：只顯示自己的內容，不鏡射真實螢幕
        int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
                | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY;
        virtualDisplay = dm.createVirtualDisplay("AVDWebRecord", WIDTH, HEIGHT, DENSITY_DPI,
                recorder.getSurface(), flags);
        if (virtualDisplay == null) throw new IllegalStateException("無法建立虛擬螢幕");
        presentation = new WebPresentation(this, virtualDisplay.getDisplay(), url);
        presentation.show();
    }

    /** 內部音訊：取得投影（只用來擷取播放聲音，不建立螢幕鏡像），先註冊 Callback（Android 14 規定）。 */
    private void acquireProjection() throws Exception {
        android.media.projection.MediaProjectionManager mpm = (android.media.projection.MediaProjectionManager)
                getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        if (mpm == null) throw new IllegalStateException("這支手機不支援內部音訊擷取");
        projection = mpm.getMediaProjection(projectionResultCode, projectionData);
        if (projection == null) throw new IllegalStateException("無法取得音訊擷取授權");
        projectionCallback = new android.media.projection.MediaProjection.Callback() {
            @Override
            public void onStop() {
                // 使用者從狀態列停止分享：保存已錄內容
                if (recording) finishRecording();
            }
        };
        projection.registerCallback(projectionCallback, main);
    }

    private void startInternalAudio() {
        if (!internalAudioRequested || projection == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        try {
            internalAudio = InternalAudio.start(this, projection, true, muteWhileRecording, lockVolume);
            muteRefused = muteWhileRecording && !internalAudio.muteEffective;
        } catch (Exception e) {
            Log.e(TAG, "無法擷取內部音訊，這次只錄畫面", e);
            internalAudio = null;
        }
    }

    private void attachInternalAudio() {
        if (output == null || !output.usesTemp()) return;
        java.io.File audio = null;
        long shiftUs = 0;
        if (internalAudio != null) {
            audio = internalAudio.handOff();
            shiftUs = (internalAudio.startNs - videoStartNs) / 1000L;
        }
        output.attachAudio(audio, shiftUs);
    }

    private MediaRecorder createRecorder() throws Exception {
        MediaRecorder r = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ? new MediaRecorder(this) : new MediaRecorder();
        if (withAudio) r.setAudioSource(MediaRecorder.AudioSource.MIC);
        r.setVideoSource(MediaRecorder.VideoSource.SURFACE);
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
        r.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
        r.setVideoSize(WIDTH, HEIGHT);
        r.setVideoFrameRate(ScreenRecordProfile.FRAME_RATE);
        r.setVideoEncodingBitRate(ScreenRecordProfile.bitRate(WIDTH, HEIGHT));
        if (withAudio) {
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            r.setAudioEncodingBitRate(ScreenRecordProfile.AUDIO_BIT_RATE);
            r.setAudioSamplingRate(ScreenRecordProfile.AUDIO_SAMPLE_RATE);
            r.setAudioChannels(1);
        }
        if (internalAudioRequested) {
            output.applyToTemp(r); // 影片先寫暫存檔，結束時與內部音訊合併
        } else {
            output.applyTo(r);
        }
        r.prepare();
        return r;
    }

    /** 放在虛擬螢幕上的視窗，內容只有一個 WebView。 */
    private final class WebPresentation extends Presentation {
        private final String url;

        WebPresentation(Context outer, Display display, String url) {
            super(outer, display, android.R.style.Theme_Black_NoTitleBar);
            this.url = url;
        }

        @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
        @Override
        protected void onCreate(Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);
            webView = new WebView(getContext());
            webView.setBackgroundColor(Color.BLACK);
            setContentView(webView, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            if (getWindow() != null) {
                getWindow().setBackgroundDrawable(new ColorDrawable(Color.BLACK));
                getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            }
            WebSettings ws = webView.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            ws.setMediaPlaybackRequiresUserGesture(false); // 讓 play() 不必等使用者點擊
            ws.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
            CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);
            webView.addJavascriptInterface(new Bridge(), "AvdRec");
            webView.setWebChromeClient(new WebChromeClient());
            webView.setWebViewClient(new WebViewClient() {
                @Override
                public void onPageFinished(WebView view, String finishedUrl) {
                    view.evaluateJavascript("window.__avdStart=" + startAtSec + ";" + WebRecordScript.SOURCE, null);
                }
            });
            webView.loadUrl(url);
        }
    }

    // ---- 網頁回報 ----

    private final class Bridge {
        @JavascriptInterface
        public void onEvent(final String type, final String json) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    handleWebEvent(type, json);
                }
            });
        }
    }

    private void handleWebEvent(String type, String json) {
        switch (type) {
            case "clicked":
                if (phase == Phase.LOADING) {
                    ScreenRecordManager.get().onStage("已點擊「" + labelOf(json) + "」，等待影片出現…");
                }
                break;
            case "tapAt":
                try {
                    JSONObject o = new JSONObject(json);
                    dispatchTap((float) o.optDouble("x", -1), (float) o.optDouble("y", -1));
                    if (phase == Phase.LOADING || phase == Phase.STARTING) {
                        ScreenRecordManager.get().onStage("已點擊「" + labelOf(json) + "」，等待播放…");
                    }
                } catch (Exception ignored) {
                    // 座標格式錯誤就略過
                }
                break;
            case "seeked":
                try {
                    ScreenRecordManager.get().onStage("已跳到第 " + new JSONObject(json).optInt("sec", 0) + " 秒，等待播放…");
                } catch (Exception ignored) {
                    // 格式錯誤就略過
                }
                break;
            case "ready":
                if (phase == Phase.LOADING) beginRecording();
                break;
            case "playing":
                if (phase == Phase.STARTING) {
                    main.removeCallbacks(playTimeout);
                    phase = Phase.PLAYING;
                    ScreenRecordManager.get().onStage("播放中，錄影進行中" + muteNote());
                }
                break;
            case "ended":
                if (phase == Phase.PLAYING && recording) {
                    ScreenRecordManager.get().onStage("影片播完，正在存檔…");
                    finishRecording();
                }
                break;
            case "playError":
                if (phase == Phase.STARTING && playRetries < MAX_PLAY_RETRIES) {
                    playRetries++;
                    Log.w(TAG, "play() 被拒，重試 " + playRetries + "：" + json);
                    ScreenRecordManager.get().onStage("播放被網站擋下，重試 " + playRetries + "/" + MAX_PLAY_RETRIES + "…");
                    main.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            callPlay();
                        }
                    }, 2000L);
                }
                break;
            default:
                break;
        }
    }

    private static String labelOf(String json) {
        try {
            return new JSONObject(json).optString("label", "播放");
        } catch (Exception e) {
            return "播放";
        }
    }

    /** 找到影片：先開始錄影，再要求播放（開頭才不會漏）。 */
    private void beginRecording() {
        main.removeCallbacks(findTimeout);
        startInternalAudio();
        try {
            recorder.start();
            videoStartNs = android.os.SystemClock.elapsedRealtimeNanos();
        } catch (Exception e) {
            Log.e(TAG, "MediaRecorder.start 失敗", e);
            fail("無法開始錄影：" + e.getMessage());
            return;
        }
        recording = true;
        phase = Phase.STARTING;
        ScreenRecordManager.get().onStarted(output.name, maxDurationSec, withAudio || internalAudio != null);
        ScreenRecordManager.get().onStage("找到影片，已開始錄影，等待播放…（沒開始請點預覽畫面上的播放鍵）" + muteNote());
        updateNotification(buildNotification("錄影中，可以繼續使用手機"));
        main.postDelayed(autoStopTask, maxDurationSec * 1000L);
        main.postDelayed(playTimeout, PLAY_TIMEOUT_MS);
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                callPlay();
            }
        }, 600L);
    }

    private String muteNote() {
        return muteRefused ? "（手機沒接受靜音，請手動把媒體音量調到 0）" : "";
    }

    private void callPlay() {
        if (webView != null && phase == Phase.STARTING) {
            webView.evaluateJavascript("window.__avdPlay&&window.__avdPlay()", null);
        }
    }

    // ---- 結束 ----

    /** 停止並存檔（播完、時長上限、使用者停止）。 */
    private void finishRecording() {
        if (phase == Phase.ENDING) return;
        phase = Phase.ENDING;
        recording = false;
        boolean valid = false;
        try {
            recorder.stop();
            valid = true;
            attachInternalAudio();
        } catch (RuntimeException e) {
            // 錄得太短，沒有任何畫面時 stop() 會丟例外
            Log.w(TAG, "MediaRecorder.stop 失敗（可能錄得太短）", e);
        }
        releaseAll();
        if (valid) valid = output != null && output.finalizeOutput();
        if (valid) {
            ScreenRecordManager.get().onSaved(output.name, output.uriString(), RecordOutput.LOCATION, autoStopped);
            notifyDone("錄影已儲存", output.name + "（" + RecordOutput.LOCATION + "）");
        } else {
            if (output != null) output.discard();
            ScreenRecordManager.get().onFailed("錄影時間太短，沒有儲存");
        }
        endService();
    }

    /** 失敗：停止並刪掉半成品。 */
    private void fail(String message) {
        if (phase == Phase.ENDING) return;
        phase = Phase.ENDING;
        recording = false;
        releaseAll();
        if (output != null) output.discard();
        ScreenRecordManager.get().onFailed(message);
        notifyDone("網頁錄影失敗", message);
        endService();
    }

    /** 使用者在尚未開始錄影時取消：不產生檔案，也不當成錯誤。 */
    private void cancel(String message) {
        if (phase == Phase.ENDING) return;
        phase = Phase.ENDING;
        recording = false;
        releaseAll();
        if (output != null) output.discard();
        ScreenRecordManager.get().onCancelled();
        endService();
    }

    private void endService() {
        main.removeCallbacksAndMessages(null);
        stopForegroundCompat();
        stopSelf();
    }

    // ---- 預覽 ----

    /**
     * 擷取虛擬螢幕上網頁視窗的縮圖。優先用 PixelCopy（會含影片圖層）；不支援或失敗時退回 WebView.draw
     * （影片區域可能是黑的，但頁面其餘部分仍能看出載入到什麼）。
     */
    private void capturePreview() {
        final Bitmap bmp = Bitmap.createBitmap(PREVIEW_W, PREVIEW_H, Bitmap.Config.ARGB_8888);
        previewBusy = true;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && presentation != null
                    && presentation.getWindow() != null) {
                PixelCopy.request(presentation.getWindow(), null, bmp, new PixelCopy.OnPixelCopyFinishedListener() {
                    @Override
                    public void onPixelCopyFinished(int result) {
                        if (result != PixelCopy.SUCCESS) drawFallback(bmp);
                        publishPreview(bmp);
                    }
                }, main);
                return;
            }
            drawFallback(bmp);
            publishPreview(bmp);
        } catch (Exception e) {
            Log.w(TAG, "擷取預覽失敗", e);
            previewBusy = false;
        }
    }

    private void drawFallback(Bitmap bmp) {
        try {
            if (webView == null || webView.getWidth() <= 0 || webView.getHeight() <= 0) return;
            Canvas c = new Canvas(bmp);
            c.drawColor(Color.BLACK);
            c.scale(PREVIEW_W / (float) webView.getWidth(), PREVIEW_H / (float) webView.getHeight());
            webView.draw(c);
        } catch (Exception e) {
            Log.w(TAG, "WebView.draw 預覽失敗", e);
        }
    }

    private void publishPreview(Bitmap bmp) {
        try {
            if (phase == Phase.ENDING || phase == Phase.IDLE) return;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, PREVIEW_JPEG_QUALITY, out);
            ScreenRecordManager.get().onPreview(
                    "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP));
        } catch (Exception e) {
            Log.w(TAG, "送出預覽失敗", e);
        } finally {
            bmp.recycle();
            previewBusy = false;
        }
    }

    private void releaseAll() {
        if (internalAudio != null) {
            internalAudio.release();
            internalAudio = null;
        }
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
        previewBusy = false;
        main.removeCallbacks(previewTask);
        main.removeCallbacks(autoStopTask);
        main.removeCallbacks(findTimeout);
        main.removeCallbacks(playTimeout);
        try {
            if (presentation != null) presentation.dismiss();
        } catch (Exception e) {
            Log.w(TAG, "關閉 Presentation 失敗", e);
        }
        presentation = null;
        try {
            if (webView != null) {
                webView.loadUrl("about:blank");
                webView.destroy();
            }
        } catch (Exception e) {
            Log.w(TAG, "釋放 WebView 失敗", e);
        }
        webView = null;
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
        if (output != null) output.closeFd();
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Exception e) {
            Log.w(TAG, "釋放 WakeLock 失敗", e);
        }
        wakeLock = null;
    }

    private void acquireWakeLock() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm == null) return;
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "avd::WebRecordWakeLock");
        wakeLock.setReferenceCounted(false);
        // 螢幕關掉後仍要繼續播放與錄影；設上限避免異常時永久持有
        wakeLock.acquire((maxDurationSec + 300L) * 1000L);
    }

    // ---- 通知 ----

    private void goForeground(Notification notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK;
            if ((withAudio || internalAudioRequested) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
            }
            // 取得 MediaProjection 前，前景服務型別必須含 mediaProjection（Android 14 規定）
            if (internalAudioRequested) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
            startForeground(NOTIFICATION_ID, notification, type);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void updateNotification(Notification notification) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(NOTIFICATION_ID, notification);
    }

    private void notifyDone(String title, String text) {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm == null) return;
            nm.notify(DONE_NOTIFICATION_ID, new NotificationCompat.Builder(this, CHANNEL_ID)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setSmallIcon(android.R.drawable.presence_video_online)
                    .setContentIntent(RadioAlarmScheduler.buildShowIntent(this))
                    .setAutoCancel(true)
                    .build());
        } catch (Exception e) {
            Log.w(TAG, "無法顯示完成通知", e);
        }
    }

    private Notification buildNotification(String text) {
        Intent stopIntent = new Intent(this, WebRecordService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(
                this, 2, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("背景錄製網頁影片")
                .setContentText(text)
                .setSubText(withAudio ? "含麥克風聲音" : null)
                .setSmallIcon(android.R.drawable.presence_video_online)
                .setContentIntent(RadioAlarmScheduler.buildShowIntent(this))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(0, "停止", stopPending)
                .build();
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        manager.createNotificationChannel(
                new NotificationChannel(CHANNEL_ID, "螢幕錄影", NotificationManager.IMPORTANCE_LOW));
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
}
