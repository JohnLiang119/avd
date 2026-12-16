package com.mattpocock.avd;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import org.json.JSONObject;

/**
 * 錄網頁影片（android-screen-record design.md D9）：全螢幕橫向開啟網址，找到影片後請使用者同意
 * 螢幕擷取，開始錄影再讓影片自動播放，播完（或達到時長上限、被使用者中斷）自動停止並存檔。
 *
 * 流程：LOADING（等網頁出現 video）→ CONSENT（系統授權視窗）→ STARTING（錄影服務啟動中）
 * → PLAYING（影片播放中）→ ENDING（等存檔結果）。畫面上刻意沒有任何自己的控制項，免得被錄進去；
 * 返回鍵會結束並保存已錄的部分。
 */
public class WebRecordActivity extends AppCompatActivity implements ScreenRecordManager.Listener {

    static final String EXTRA_URL = "url";
    static final String EXTRA_MAX_SEC = "maxDurationSec";
    static final String EXTRA_AUDIO = "audio";

    private static final String TAG = "WebRecordActivity";
    /** 等網頁出現 video 的最長時間。 */
    private static final long FIND_VIDEO_TIMEOUT_MS = 90_000L;
    /** 呼叫 play() 之後等待真的開始播放的最長時間。 */
    private static final long PLAY_TIMEOUT_MS = 30_000L;
    /** 送出停止後等存檔結果的最長時間。 */
    private static final long SAVE_TIMEOUT_MS = 15_000L;
    private static final int MAX_PLAY_RETRIES = 3;

    private enum Phase { LOADING, CONSENT, STARTING, PLAYING, ENDING }

    private final Handler main = new Handler(Looper.getMainLooper());
    private WebView webView;
    private Phase phase = Phase.LOADING;
    private int maxDurationSec;
    private boolean audio;
    private int playRetries;
    private boolean finished;
    private ActivityResultLauncher<Intent> captureLauncher;

    private final Runnable findTimeout = new Runnable() {
        @Override
        public void run() {
            if (phase == Phase.LOADING) fail("找不到網頁上的影片，已取消（網站可能需要登入或不支援）");
        }
    };
    private final Runnable playTimeout = new Runnable() {
        @Override
        public void run() {
            if (phase == Phase.STARTING) {
                stopRecording();
                toast("影片沒有開始播放，已停止錄影");
            }
        }
    };
    private final Runnable saveTimeout = new Runnable() {
        @Override
        public void run() {
            finishNow();
        }
    };

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String url = getIntent().getStringExtra(EXTRA_URL);
        maxDurationSec = getIntent().getIntExtra(EXTRA_MAX_SEC, ScreenRecordProfile.WEB_DEFAULT_MAX_SEC);
        audio = getIntent().getBooleanExtra(EXTRA_AUDIO, false);
        if (!ScreenRecordProfile.isHttpUrl(url) || ScreenRecordManager.get().isActive()) {
            toast(ScreenRecordManager.get().isActive() ? "已經在錄影" : "網址不正確");
            finish();
            return;
        }

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemBars();

        webView = new WebView(this);
        webView.setBackgroundColor(0xFF000000);
        setContentView(webView);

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
                view.evaluateJavascript(WebRecordScript.SOURCE, null);
            }
        });

        captureLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            Intent data = result.getData();
            if (result.getResultCode() != Activity.RESULT_OK || data == null) {
                toast("已取消錄影");
                finishNow();
                return;
            }
            phase = Phase.STARTING;
            int[] size = ScreenRecordService.screenSize(this);
            ScreenRecordService.start(this, result.getResultCode(), data, maxDurationSec, 0, audio, size[0], size[1]);
            main.postDelayed(playTimeout, PLAY_TIMEOUT_MS + 10_000L);
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (ScreenRecordManager.get().isActive()) {
                    stopRecording(); // 保存已錄的部分，存好後由狀態回報結束頁面
                } else {
                    finishNow();
                }
            }
        });

        ScreenRecordManager.get().addListener(this);
        main.postDelayed(findTimeout, FIND_VIDEO_TIMEOUT_MS);
        webView.loadUrl(url.trim());
    }

    private void hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        View decor = getWindow().getDecorView();
        WindowInsetsControllerCompat c = WindowCompat.getInsetsController(getWindow(), decor);
        c.hide(WindowInsetsCompat.Type.systemBars());
        c.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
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
        if (finished) return;
        switch (type) {
            case "ready":
                if (phase == Phase.LOADING) {
                    main.removeCallbacks(findTimeout);
                    phase = Phase.CONSENT;
                    requestCapture();
                }
                break;
            case "playing":
                if (phase == Phase.STARTING) {
                    main.removeCallbacks(playTimeout);
                    phase = Phase.PLAYING;
                }
                break;
            case "ended":
                if (phase == Phase.PLAYING) stopRecording();
                break;
            case "playError":
                if (phase == Phase.STARTING && playRetries < MAX_PLAY_RETRIES) {
                    playRetries++;
                    Log.w(TAG, "play() 被拒，重試 " + playRetries + "：" + json);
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

    private void requestCapture() {
        try {
            MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            if (mpm == null) {
                fail("這支手機不支援螢幕錄影");
                return;
            }
            captureLauncher.launch(mpm.createScreenCaptureIntent());
        } catch (Exception e) {
            Log.e(TAG, "無法開啟螢幕擷取授權", e);
            fail("無法開始錄影：" + e.getMessage());
        }
    }

    private void callPlay() {
        if (webView != null && !finished) webView.evaluateJavascript("window.__avdPlay&&window.__avdPlay()", null);
    }

    // ---- 錄影狀態 ----

    @Override
    public void onRecordStatus(final JSONObject status) {
        main.post(new Runnable() {
            @Override
            public void run() {
                handleRecordStatus(status);
            }
        });
    }

    private void handleRecordStatus(JSONObject status) {
        if (finished) return;
        if (status.optBoolean("recording") && phase == Phase.STARTING) {
            // 錄影已開始才讓影片播放，開頭才不會漏掉；稍等一下讓畫面穩定
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    callPlay();
                }
            }, 600L);
            return;
        }
        if (status.optBoolean("saved")) {
            toast("錄影已儲存到 " + status.optString("location", "Movies/AVD") + "：" + status.optString("fileName"));
            finishNow();
        } else if (status.optBoolean("error")) {
            toast(status.optString("message", "錄影失敗"));
            finishNow();
        }
    }

    private void stopRecording() {
        if (phase == Phase.ENDING) return;
        phase = Phase.ENDING;
        main.removeCallbacks(playTimeout);
        ScreenRecordService.stop(this);
        main.postDelayed(saveTimeout, SAVE_TIMEOUT_MS);
    }

    private void fail(String message) {
        toast(message);
        if (ScreenRecordManager.get().isActive()) {
            stopRecording();
        } else {
            finishNow();
        }
    }

    private void toast(String message) {
        Toast.makeText(getApplicationContext(), message, Toast.LENGTH_LONG).show();
    }

    private void finishNow() {
        if (finished) return;
        finished = true;
        main.removeCallbacksAndMessages(null);
        finish();
    }

    @Override
    protected void onDestroy() {
        ScreenRecordManager.get().removeListener(this);
        main.removeCallbacksAndMessages(null);
        // 頁面被系統收掉時，錄影不能留在無人看管的狀態
        if (ScreenRecordManager.get().isActive() && phase != Phase.ENDING) {
            ScreenRecordService.stop(this);
        }
        if (webView != null) {
            webView.loadUrl("about:blank");
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
