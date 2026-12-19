package com.mattpocock.avd;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Presentation;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Log;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.OrientationEventListener;
import android.view.Surface;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.OptIn;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.AspectRatio;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.Preview;
import androidx.camera.core.resolutionselector.AspectRatioStrategy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.video.ExperimentalPersistentRecording;
import androidx.camera.video.FallbackStrategy;
import androidx.camera.video.FileOutputOptions;
import androidx.camera.video.MediaStoreOutputOptions;
import androidx.camera.video.PendingRecording;
import androidx.camera.video.Quality;
import androidx.camera.video.QualitySelector;
import androidx.camera.video.Recorder;
import androidx.camera.video.Recording;
import androidx.camera.video.VideoCapture;
import androidx.camera.video.VideoRecordEvent;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.common.util.concurrent.ListenableFuture;

import java.io.File;
import java.util.Date;
import java.util.Map;
import java.util.TimeZone;

/**
 * 即時鏡頭（OpenSpec live-camera-tv）：手機鏡頭的畫面即時顯示在 Miracast 連上的電視（Presentation），同時可錄影。
 *
 * 設計重點見 design.md：
 * D2 同一個 Preview 在「電視上的 PreviewView」與「手機上的 PreviewView」之間換 SurfaceProvider，錄影不受影響；
 * D3 電視預覽的方向取自方向感測器（手機實際拿的方向），手機預覽則用手機螢幕方向；
 * D4 DisplayListener 偵測電視連上／中斷，Presentation 在電視移除時由系統自動收掉。
 */
public class LiveCameraActivity extends AppCompatActivity {

    private static final String TAG = "LiveCamera";
    /** 結果：本次存好的錄影檔數，前端據此重新整理錄影檔清單。 */
    static final String EXTRA_SAVED_COUNT = "savedCount";
    /** 參數：上次投放影片用的電視位址，經熱點尋找接收端時先試它（live-camera-hotspot D5）。 */
    static final String EXTRA_TV_HOST = "tvHost";

    private final Handler main = new Handler(Looper.getMainLooper());

    private PreviewView phonePreview;
    private TextView tvNotice;
    private TextView statusLine;
    private TextView hintLine;
    private TextView timerLine;
    private Button permissionButton;
    private Button recordButton;
    private Button switchButton;
    /** 經熱點送電視的畫質 1080p／4K（live-camera-4k）；只在接收端能解 4K 時顯示。 */
    private Button qualityButton;
    private Button closeButton;

    private DisplayManager displayManager;
    private OrientationEventListener orientationListener;
    private ActivityResultLauncher<String[]> permissionLauncher;

    private ProcessCameraProvider cameraProvider;
    private Preview preview;
    private Recorder recorder;
    private VideoCapture<Recorder> videoCapture;
    private boolean useFrontCamera;
    private boolean hasBack;
    private boolean hasFront;

    private Recording recording;
    private boolean stopping;
    private boolean finishAfterSave;
    private String recordingName = "";
    private int savedCount;

    /** 手機實際拿的方向（LiveCameraLogic.ROTATION_*），電視預覽與錄影檔用它。 */
    private int physicalRotation = LiveCameraLogic.ROTATION_0;

    private TvPresentation presentation;
    /** 經熱點送到電視上的「AVD 鏡頭接收」（live-camera-hotspot）；投屏優先。 */
    private HotspotCameraLink link;
    private Preview.SurfaceProvider linkProvider;
    /** 目前接在 Preview 上的 SurfaceProvider；相同就不重設，避免畫面重新開始。 */
    private Preview.SurfaceProvider currentProvider;
    /** 使用者選了 4K（預設 1080p，每次開啟都從 1080p 開始）。 */
    private boolean want4k;
    /** 剛切到 4K、等鏡頭回報實際尺寸以確認是否真的是 4K。 */
    private boolean checking4k;
    /** 最近一秒實際送出的影格數。 */
    private int sendFps;
    /** onStart～onStop 之間；只有畫面在前景時才把鏡頭畫面放到電視。 */
    private boolean started;

    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override
        public void onDisplayAdded(int displayId) {
            refreshDisplay();
        }

        @Override
        public void onDisplayRemoved(int displayId) {
            refreshDisplay();
        }

        @Override
        public void onDisplayChanged(int displayId) {
            refreshDisplay();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 手機畫面固定直式：轉向時 Activity 重建會中斷鏡頭與錄影（design.md D3）
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(buildLayout());
        setResult(RESULT_OK, new Intent().putExtra(EXTRA_SAVED_COUNT, 0));

        displayManager = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
        link = new HotspotCameraLink(this, new HotspotCameraLink.Listener() {
            @Override
            public void onLinkConnected(String name, int width, int height) {
                if (presentation != null || !started) {
                    link.stop();
                    return;
                }
                Log.i(TAG, "鏡頭畫面經熱點送到電視：" + name);
                refreshDisplay();
            }

            @Override
            public void onLinkDisconnected(String reason) {
                sendFps = 0;
                if (presentation == null) onTvLost();
                refreshDisplay();
                if (want4k && recording == null && !stopping) setQuality(false); // 沒有電視時回到預設 1080p
            }

            @Override
            public void onStreamSize(int width, int height) {
                if (!checking4k) return;
                checking4k = false;
                if (want4k && !LiveCameraLogic.isUhd(width, height)) {
                    Log.w(TAG, "要求 4K，鏡頭只給 " + width + "x" + height + "，退回 1080p");
                    fallBackTo1080p();
                } else {
                    updateStatusLine();
                }
            }

            @Override
            public void onEncoderFailed(int width, int height) {
                if (want4k) {
                    fallBackTo1080p();
                } else {
                    showHint("無法建立 " + width + "×" + height + " 的編碼器，電視收不到畫面");
                }
            }

            @Override
            public void onSendRate(int fps) {
                sendFps = fps;
                updateStatusLine();
            }
        });
        link.setHintHost(getIntent().getStringExtra(EXTRA_TV_HOST));
        linkProvider = link.surfaceProvider();
        orientationListener = new OrientationEventListener(this) {
            @Override
            public void onOrientationChanged(int orientation) {
                int next = LiveCameraLogic.rotationForOrientation(orientation, physicalRotation);
                if (next != physicalRotation) {
                    physicalRotation = next;
                    applyRotation();
                }
            }
        };

        permissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestMultiplePermissions(), this::onPermissionResult);

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                requestClose();
            }
        });

        statusLine.setText(LiveCameraLogic.NO_DISPLAY_STATUS);
        if (hasPermission(Manifest.permission.CAMERA)) {
            startCamera();
        } else {
            permissionLauncher.launch(new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO});
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        displayManager.registerDisplayListener(displayListener, main);
        if (orientationListener.canDetectOrientation()) orientationListener.enable();
        // 從系統設定授權回來
        if (cameraProvider == null && hasPermission(Manifest.permission.CAMERA)) startCamera();
        refreshDisplay();
    }

    @Override
    protected void onStop() {
        // 離開畫面（切到別的 App、關螢幕）：鏡頭會被系統停掉，先把錄影存檔
        if (recording != null && !isChangingConfigurations()) stopRecording();
        started = false;
        displayManager.unregisterDisplayListener(displayListener);
        orientationListener.disable();
        dismissPresentation();
        link.stop(); // 電視收起畫面（BYE）
        attachPreview();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        dismissPresentation();
        link.stop();
        if (recording != null) {
            try {
                recording.stop();
            } catch (Exception e) {
                Log.w(TAG, "停止錄影失敗", e);
            }
            recording = null;
        }
        super.onDestroy();
    }

    // ---- 版面 ----

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private View buildLayout() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        phonePreview = new PreviewView(this);
        phonePreview.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        phonePreview.setScaleType(PreviewView.ScaleType.FIT_CENTER);
        root.addView(phonePreview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        tvNotice = new TextView(this);
        tvNotice.setText("鏡頭畫面顯示在電視上");
        tvNotice.setTextColor(0xFF94A3B8);
        tvNotice.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tvNotice.setGravity(Gravity.CENTER);
        tvNotice.setVisibility(View.GONE);
        root.addView(tvNotice, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setBackgroundColor(0x99000000);
        top.setPadding(dp(16), dp(12), dp(16), dp(12));
        TextView title = text("即時鏡頭", 18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(title);
        statusLine = text("", 13);
        top.addView(statusLine);
        hintLine = text("", 14);
        hintLine.setTextColor(0xFFFDE68A);
        top.addView(hintLine);
        timerLine = text("", 14);
        timerLine.setTextColor(0xFFFCA5A5);
        timerLine.setVisibility(View.GONE);
        top.addView(timerLine);
        permissionButton = button("重新授權");
        permissionButton.setVisibility(View.GONE);
        permissionButton.setOnClickListener(v -> requestCameraPermissionAgain());
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = dp(8);
        top.addView(permissionButton, plp);
        root.addView(top, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER);
        bottom.setBackgroundColor(0x99000000);
        bottom.setPadding(dp(12), dp(12), dp(12), dp(12));
        recordButton = button("錄影");
        recordButton.setOnClickListener(v -> toggleRecording());
        switchButton = button("切換鏡頭");
        switchButton.setOnClickListener(v -> switchCamera());
        qualityButton = button("1080p");
        qualityButton.setOnClickListener(v -> toggleQuality());
        qualityButton.setVisibility(View.GONE);
        closeButton = button("結束");
        closeButton.setOnClickListener(v -> requestClose());
        for (Button b : new Button[]{recordButton, switchButton, qualityButton, closeButton}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(6), 0, dp(6), 0);
            bottom.addView(b, lp);
        }
        root.addView(bottom, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        // targetSdk 35+ 一律延伸到系統列底下：上下區塊各自避開狀態列與導覽列
        final int padTop = dp(12), padBottom = dp(12);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            top.setPadding(dp(16) + bars.left, padTop + bars.top, dp(16) + bars.right, dp(12));
            bottom.setPadding(dp(12) + bars.left, dp(12), dp(12) + bars.right, padBottom + bars.bottom);
            return insets;
        });

        updateButtons();
        return root;
    }

    private TextView text(String s, int sp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        return t;
    }

    private Button button(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        return b;
    }

    private void updateButtons() {
        boolean cameraReady = videoCapture != null;
        boolean active = recording != null;
        recordButton.setEnabled(cameraReady && !stopping);
        recordButton.setText(stopping ? "存檔中…" : active ? "停止" : "錄影");
        // 錄影中停用切換鏡頭（design.md D8）
        switchButton.setEnabled(cameraReady && !active && !stopping && hasBack && hasFront);
        closeButton.setEnabled(!stopping || !finishAfterSave);
        if (presentation != null) presentation.setRecording(active && !stopping);
        if (link != null) link.setRecording(active && !stopping);
        // 1080p／4K：只在經熱點送到能解 4K 的接收端時顯示；換畫質要重新綁定鏡頭，錄影中停用
        boolean show4k = presentation == null && link != null && link.tvSupports4k();
        qualityButton.setVisibility(show4k ? View.VISIBLE : View.GONE);
        qualityButton.setText(want4k ? "4K" : "1080p");
        qualityButton.setEnabled(cameraReady && !active && !stopping);
        timerLine.setVisibility(active ? View.VISIBLE : View.GONE);
    }

    private void showHint(String message) {
        hintLine.setText(message == null ? "" : message);
    }

    // ---- 權限 ----

    private boolean hasPermission(String permission) {
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED;
    }

    private void onPermissionResult(Map<String, Boolean> result) {
        if (hasPermission(Manifest.permission.CAMERA)) {
            permissionButton.setVisibility(View.GONE);
            startCamera();
        } else {
            showHint("需要相機權限才能拍攝並顯示到電視。請按「重新授權」，或到系統設定允許 AVD 使用相機。");
            boolean canAsk = shouldShowRequestPermissionRationale(Manifest.permission.CAMERA);
            permissionButton.setText(canAsk ? "重新授權" : "前往設定");
            permissionButton.setVisibility(View.VISIBLE);
        }
    }

    private void requestCameraPermissionAgain() {
        if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            permissionLauncher.launch(new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO});
            return;
        }
        // 使用者勾了「不再詢問」：只能去系統設定開
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null));
            startActivity(intent);
        } catch (Exception e) {
            Log.w(TAG, "無法開啟 App 設定", e);
            permissionLauncher.launch(new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO});
        }
    }

    // ---- 鏡頭 ----

    private void startCamera() {
        if (cameraProvider != null) return;
        final ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            try {
                cameraProvider = future.get();
                hasBack = cameraProvider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA);
                hasFront = cameraProvider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA);
                if (!hasBack && hasFront) useFrontCamera = true;
                if (!hasBack && !hasFront) {
                    showHint("這支手機沒有可用的鏡頭");
                    return;
                }
                buildUseCases();
                bindCamera();
            } catch (Exception e) {
                Log.e(TAG, "無法啟動鏡頭", e);
                showHint("無法啟動鏡頭：" + e.getMessage());
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void buildUseCases() {
        preview = buildPreview();
        recorder = new Recorder.Builder()
                .setQualitySelector(QualitySelector.from(Quality.FHD,
                        FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD)))
                .setAspectRatio(AspectRatio.RATIO_16_9)
                .build();
        videoCapture = new VideoCapture.Builder<>(recorder).build();
        applyRotation();
    }

    /**
     * 預覽（也是送電視的畫面）明確指定解析度（live-camera-4k D1）：預設 1920x1080，4K 時 3840x2160。
     * CameraX 1.7 的 Preview 預設取最高可用解析度，不指定的話不一定是 1080p。錄影檔不受影響，維持 1080p。
     */
    private Preview buildPreview() {
        ResolutionStrategy strategy = want4k
                ? new ResolutionStrategy(new android.util.Size(3840, 2160), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER)
                : new ResolutionStrategy(new android.util.Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER);
        ResolutionSelector selector = new ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(strategy)
                .build();
        return new Preview.Builder()
                .setResolutionSelector(selector)
                .build();
    }

    private void toggleQuality() {
        if (recording != null || stopping) return;
        if (!want4k && !HotspotCameraLink.canEncode(3840, 2160, 30)) {
            showHint(LiveCameraLogic.NO_4K_HINT);
            return;
        }
        setQuality(!want4k);
    }

    /** 換畫質：重建預覽並重新綁定鏡頭（錄影中不換）。 */
    private void setQuality(boolean uhd) {
        if (recording != null || stopping || want4k == uhd) return;
        want4k = uhd;
        checking4k = uhd;
        if (!uhd) {
            CharSequence hint = hintLine.getText();
            if (!LiveCameraLogic.NO_4K_HINT.contentEquals(hint)) showHint("");
        }
        if (preview != null) {
            preview.setSurfaceProvider(null);
            preview = buildPreview();
            currentProvider = null;
            bindCamera();
        }
        updateButtons();
    }

    private void fallBackTo1080p() {
        checking4k = false;
        setQuality(false);
        showHint(LiveCameraLogic.NO_4K_HINT);
    }

    private void bindCamera() {
        if (cameraProvider == null || preview == null || videoCapture == null) return;
        CameraSelector selector = useFrontCamera ? CameraSelector.DEFAULT_FRONT_CAMERA : CameraSelector.DEFAULT_BACK_CAMERA;
        try {
            cameraProvider.unbindAll();
            cameraProvider.bindToLifecycle(this, selector, preview, videoCapture);
            link.setMirror(useFrontCamera);
            attachPreview();
            if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
                showHint("未允許麥克風，錄影不會有聲音（可到系統設定允許 AVD 使用麥克風）");
            }
        } catch (Exception e) {
            Log.e(TAG, "綁定鏡頭失敗", e);
            showHint("無法使用" + (useFrontCamera ? "前" : "後") + "鏡頭：" + e.getMessage());
        }
        updateButtons();
    }

    private void switchCamera() {
        if (recording != null || !hasBack || !hasFront) return;
        useFrontCamera = !useFrontCamera;
        bindCamera();
    }

    /**
     * 預覽方向：在電視上用手機實際拿的方向（畫面相對真實世界是正的，橫拿填滿、直拿留黑邊）；
     * 在手機上用手機螢幕本身的方向（固定直式），預覽才像一扇窗。錄影檔用手機實際方向（錄影中不改）。
     */
    private void applyRotation() {
        if (preview != null) {
            preview.setTargetRotation(onTv() ? toSurfaceRotation(physicalRotation) : phoneDisplayRotation());
        }
        if (videoCapture != null && recording == null) videoCapture.setTargetRotation(toSurfaceRotation(physicalRotation));
    }

    /** LiveCameraLogic 的 0–3 換成 Surface.ROTATION_*（數值相同，明確對應給 CameraX 的參數檢查）。 */
    private static int toSurfaceRotation(int rotation) {
        switch (rotation) {
            case LiveCameraLogic.ROTATION_90: return Surface.ROTATION_90;
            case LiveCameraLogic.ROTATION_180: return Surface.ROTATION_180;
            case LiveCameraLogic.ROTATION_270: return Surface.ROTATION_270;
            default: return Surface.ROTATION_0;
        }
    }

    private int phoneDisplayRotation() {
        Display d = phonePreview.getDisplay();
        if (d == null) d = displayManager.getDisplay(Display.DEFAULT_DISPLAY);
        return d == null ? Surface.ROTATION_0 : d.getRotation();
    }

    /** 鏡頭畫面目前在電視上（投屏或經熱點）。 */
    private boolean onTv() {
        return presentation != null || (link != null && link.isConnected());
    }

    /** 預覽接到電視（投屏優先，其次經熱點）或手機（design.md D2）。換 SurfaceProvider 不影響錄影。 */
    private void attachPreview() {
        if (preview == null) return;
        applyRotation();
        Preview.SurfaceProvider target;
        if (presentation != null) {
            target = presentation.previewView.getSurfaceProvider();
        } else if (link != null && link.isConnected()) {
            target = linkProvider;
        } else {
            target = phonePreview.getSurfaceProvider();
        }
        boolean tv = target != phonePreview.getSurfaceProvider();
        phonePreview.setVisibility(tv ? View.INVISIBLE : View.VISIBLE);
        tvNotice.setVisibility(tv ? View.VISIBLE : View.GONE);
        if (target != currentProvider) {
            currentProvider = target;
            preview.setSurfaceProvider(target);
        }
    }

    // ---- 電視（Presentation）----

    /** 挑選電視：Presentation 類別、非手機本身、非私有、未關閉，且不是 AVD 自己的虛擬螢幕（網頁錄影）。 */
    private Display pickDisplay() {
        Display[] displays = displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION);
        for (Display d : displays) {
            if (d.getDisplayId() == Display.DEFAULT_DISPLAY) continue;
            if ((d.getFlags() & Display.FLAG_PRIVATE) != 0) continue;
            if (d.getState() == Display.STATE_OFF) continue;
            if (LiveCameraLogic.isOwnVirtualDisplay(d.getName())) continue;
            return d;
        }
        return null;
    }

    private void refreshDisplay() {
        if (isFinishing() || isDestroyed()) return;
        Display tv = pickDisplay();
        if (presentation != null && (tv == null || presentation.getDisplay().getDisplayId() != tv.getDisplayId())) {
            // 電視換了或不見了；系統通常已自動收掉 Presentation，這裡保險起見再收一次
            dismissPresentation();
            if (tv == null) onTvLost();
        }
        if (tv != null && presentation == null && started) showPresentation(tv);
        // 投屏優先；沒有投屏時經熱點尋找電視上的「AVD 鏡頭接收」
        if (presentation != null) link.stop();
        else if (started) link.start();
        if (presentation != null || link.isConnected()) {
            if (presentation != null) {
                Display d = presentation.getDisplay();
                android.graphics.Point size = new android.graphics.Point();
                d.getRealSize(size);
                statusLine.setText(LiveCameraLogic.describeDisplay(d.getName(), size.x, size.y));
            } else {
                updateStatusLine();
            }
            CharSequence hint = hintLine.getText();
            if (LiveCameraLogic.NO_DISPLAY_HINT.contentEquals(hint)
                    || LiveCameraLogic.TV_LOST_WHILE_RECORDING.contentEquals(hint)) {
                showHint("");
            }
        } else {
            statusLine.setText(LiveCameraLogic.NO_DISPLAY_STATUS);
            if (hintLine.getText().length() == 0) showHint(LiveCameraLogic.NO_DISPLAY_HINT);
        }
        attachPreview();
        updateStatusLine();
        updateButtons();
    }

    /** 經熱點時的狀態列：實際送出的尺寸與每秒影格數（live-camera-4k D6）。 */
    private void updateStatusLine() {
        if (presentation != null || link == null || !link.isConnected()) return;
        android.util.Size size = currentProvider == linkProvider ? link.encodeSize() : null;
        statusLine.setText(LiveCameraLogic.describeLink(link.tvName(),
                size == null ? 0 : size.getWidth(), size == null ? 0 : size.getHeight(), sendFps));
    }

    private void showPresentation(Display display) {
        TvPresentation p = new TvPresentation(this, display);
        p.setOnDismissListener(dialog -> {
            // 自己收掉的（dismissPresentation 先把 presentation 設成 null）不算電視中斷
            if (presentation != p) return;
            // 電視中斷：系統自動收掉 Presentation
            presentation = null;
            onTvLost();
            main.post(this::refreshDisplay);
        });
        try {
            p.show();
            presentation = p;
            p.setRecording(recording != null && !stopping);
            Log.i(TAG, "鏡頭畫面改到電視：" + display.getName());
        } catch (Exception e) {
            // 例如 WindowManager.InvalidDisplayException：電視剛好斷了
            Log.w(TAG, "無法在電視上顯示", e);
            presentation = null;
        }
    }

    private void dismissPresentation() {
        TvPresentation p = presentation;
        if (p == null) return;
        presentation = null;
        try {
            p.dismiss();
        } catch (Exception e) {
            Log.w(TAG, "收掉電視畫面失敗", e);
        }
        attachPreview();
    }

    private void onTvLost() {
        attachPreview();
        if (recording != null && !stopping) showHint(LiveCameraLogic.TV_LOST_WHILE_RECORDING);
        else showHint(LiveCameraLogic.NO_DISPLAY_HINT);
    }

    // ---- 錄影 ----

    private void toggleRecording() {
        if (recording != null) {
            stopRecording();
        } else {
            startRecording();
        }
    }

    @SuppressLint("MissingPermission") // 已先檢查 RECORD_AUDIO 才 withAudioEnabled
    @OptIn(markerClass = ExperimentalPersistentRecording.class)
    private void startRecording() {
        if (recorder == null || recording != null || stopping) return;
        recordingName = LiveCameraLogic.fileName(new Date(), TimeZone.getDefault());
        try {
            videoCapture.setTargetRotation(toSurfaceRotation(physicalRotation)); // 影片方向＝開始錄影時拿手機的方向
            PendingRecording pending;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Video.Media.DISPLAY_NAME, recordingName);
                values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
                values.put(MediaStore.Video.Media.RELATIVE_PATH, RecordOutput.LOCATION);
                MediaStoreOutputOptions options = new MediaStoreOutputOptions.Builder(
                        getContentResolver(), MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
                        .setContentValues(values)
                        .build();
                pending = recorder.prepareRecording(this, options);
            } else {
                File dir = getExternalFilesDir(Environment.DIRECTORY_MOVIES);
                if (dir == null) throw new IllegalStateException("沒有可用的儲存空間");
                if (!dir.exists() && !dir.mkdirs()) throw new IllegalStateException("無法建立資料夾");
                pending = recorder.prepareRecording(this,
                        new FileOutputOptions.Builder(new File(dir, recordingName)).build());
            }
            boolean withAudio = hasPermission(Manifest.permission.RECORD_AUDIO);
            if (withAudio) pending = pending.withAudioEnabled();
            // 換 SurfaceProvider、電視中斷時都不會自動停止；只在使用者按停止或離開畫面時停（design.md D2）
            pending = pending.asPersistentRecording();
            recording = pending.start(ContextCompat.getMainExecutor(this), this::onRecordEvent);
            timerLine.setText("● 錄影中 00:00");
            showHint(withAudio ? "" : "錄影中（未允許麥克風，不含聲音）");
        } catch (Exception e) {
            Log.e(TAG, "無法開始錄影", e);
            recording = null;
            showHint("無法開始錄影：" + e.getMessage());
        }
        updateButtons();
    }

    private void stopRecording() {
        Recording r = recording;
        if (r == null || stopping) return;
        stopping = true;
        try {
            r.stop();
        } catch (Exception e) {
            Log.w(TAG, "停止錄影失敗", e);
        }
        updateButtons();
    }

    private void onRecordEvent(VideoRecordEvent event) {
        if (event instanceof VideoRecordEvent.Status) {
            long nanos = event.getRecordingStats().getRecordedDurationNanos();
            timerLine.setText("● 錄影中 " + LiveCameraLogic.formatElapsed(nanos / 1_000_000L));
        } else if (event instanceof VideoRecordEvent.Finalize) {
            VideoRecordEvent.Finalize f = (VideoRecordEvent.Finalize) event;
            int error = f.getError();
            if (error != VideoRecordEvent.Finalize.ERROR_NONE) Log.w(TAG, "錄影結束，錯誤碼 " + error, f.getCause());
            recording = null;
            stopping = false;
            if (LiveCameraLogic.isSaved(error)) {
                savedCount++;
                setResult(RESULT_OK, new Intent().putExtra(EXTRA_SAVED_COUNT, savedCount));
            }
            showHint(LiveCameraLogic.finishMessage(error, recordingName));
            applyRotation();
            updateButtons();
            if (finishAfterSave) finish();
        }
    }

    // ---- 結束 ----

    private void requestClose() {
        if (recording != null) {
            finishAfterSave = true;
            showHint("正在存檔，完成後關閉…");
            stopRecording();
            return;
        }
        finish();
    }

    /** 電視上的畫面：只有鏡頭畫面與錄影小紅點，沒有任何按鈕或文字。 */
    static final class TvPresentation extends Presentation {
        final PreviewView previewView;
        private final View dot;

        TvPresentation(Context outer, Display display) {
            super(outer, display);
            Context c = getContext();
            previewView = new PreviewView(c);
            previewView.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
            previewView.setScaleType(PreviewView.ScaleType.FIT_CENTER);
            previewView.setBackgroundColor(Color.BLACK);
            dot = new View(c);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(0xFFEF4444);
            dot.setBackground(circle);
            dot.setVisibility(View.GONE);
        }

        @Override
        protected void onCreate(Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);
            float density = getContext().getResources().getDisplayMetrics().density;
            FrameLayout root = new FrameLayout(getContext());
            root.setBackgroundColor(Color.BLACK);
            root.addView(previewView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            int size = Math.round(16 * density);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.END);
            int margin = Math.round(24 * density);
            lp.setMargins(margin, margin, margin, margin);
            root.addView(dot, lp);
            setContentView(root);
            if (getWindow() != null) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }

        void setRecording(boolean on) {
            dot.setVisibility(on ? View.VISIBLE : View.GONE);
        }
    }
}
