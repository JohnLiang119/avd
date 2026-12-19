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
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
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
import androidx.camera.camera2.interop.Camera2CameraControl;
import androidx.camera.camera2.interop.Camera2CameraInfo;
import androidx.camera.camera2.interop.CaptureRequestOptions;
import androidx.camera.camera2.interop.ExperimentalCamera2Interop;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraInfo;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.DynamicRange;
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
import androidx.camera.video.VideoCapabilities;
import androidx.camera.video.VideoCapture;
import androidx.camera.video.VideoRecordEvent;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.common.util.concurrent.ListenableFuture;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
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
    /** 使用者選了 4K（預設 1080p，每次開啟都從 1080p 開始）：錄影 4K；電視能解時送電視也 4K。 */
    private boolean want4k;
    /** 目前綁定的預覽（送電視的畫面）／錄影是否為 4K。 */
    private boolean previewUhd;
    private boolean recorderUhd;
    /** 這次開啟中，手機已證實無法 4K 送電視（鏡頭給不出或編碼器開不起來）；之後只錄 4K、送 1080p。 */
    private boolean streamUhdBlocked;
    /** 手機的 H.264 編碼器能否即時 4K@30；第一次需要時才查。 */
    private Boolean phoneEncodes4k;
    /** 剛換成 4K 預覽、等鏡頭回報實際尺寸以確認是否真的是 4K。 */
    private boolean checking4k;
    /** 微距（OpenSpec live-camera-uhd-macro）：挑近拍放大最多的後鏡頭，支援時用微距自動對焦。 */
    private Button macroButton;
    private boolean macroOn;
    private LiveCameraLogic.Lens macroLens;
    private final List<LiveCameraLogic.Lens> backLenses = new ArrayList<>();
    private Camera camera;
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
                refreshDisplay(); // 內含 reconcileUseCases：沒有電視時預覽回到 1080p，錄影維持使用者的選擇
            }

            @Override
            public void onStreamSize(int width, int height) {
                if (!checking4k) return;
                checking4k = false;
                if (previewUhd && !LiveCameraLogic.isUhd(width, height)) {
                    Log.w(TAG, "要求 4K 預覽，鏡頭只給 " + width + "x" + height + "，電視改送 1080p");
                    streamUhdBlocked = true;
                    showHint(LiveCameraLogic.NO_4K_STREAM_HINT);
                    reconcileUseCases();
                } else {
                    updateStatusLine();
                }
            }

            @Override
            public void onEncoderFailed(int width, int height) {
                if (previewUhd) {
                    streamUhdBlocked = true;
                    showHint("此手機無法即時編碼 4K，電視改送 1080p" + (want4k ? "（錄影仍是 4K）" : ""));
                    reconcileUseCases();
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
        paint(permissionButton, COLOR_ACCENT);
        // 這顆是 wrap_content，不能自動縮字
        androidx.core.widget.TextViewCompat.setAutoSizeTextTypeWithDefaults(
                permissionButton, androidx.core.widget.TextViewCompat.AUTO_SIZE_TEXT_TYPE_NONE);
        permissionButton.setPadding(dp(20), dp(10), dp(20), dp(10));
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
        bottom.setPadding(dp(8), dp(12), dp(8), dp(12));
        recordButton = button("● 錄影");
        paint(recordButton, COLOR_RECORD);
        recordButton.setOnClickListener(v -> toggleRecording());
        switchButton = button("換鏡頭");
        switchButton.setOnClickListener(v -> switchCamera());
        qualityButton = button("1080p");
        qualityButton.setOnClickListener(v -> toggleQuality());
        qualityButton.setVisibility(View.GONE);
        macroButton = button("微距");
        macroButton.setOnClickListener(v -> toggleMacro());
        macroButton.setVisibility(View.GONE);
        closeButton = button("結束");
        paint(closeButton, COLOR_CLOSE);
        closeButton.setOnClickListener(v -> requestClose());
        for (Button b : new Button[]{recordButton, switchButton, macroButton, qualityButton, closeButton}) {
            // 自動縮字需要固定的寬高：等寬、固定 48dp 高
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1f);
            lp.setMargins(dp(4), 0, dp(4), 0);
            bottom.addView(b, lp);
        }
        root.addView(bottom, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        // targetSdk 35+ 一律延伸到系統列底下：上下區塊各自避開狀態列與導覽列
        final int padTop = dp(12), padBottom = dp(12);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            top.setPadding(dp(16) + bars.left, padTop + bars.top, dp(16) + bars.right, dp(12));
            bottom.setPadding(dp(8) + bars.left, dp(12), dp(8) + bars.right, padBottom + bars.bottom);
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

    // 按鈕配色（圓角膠囊、白字）
    private static final int COLOR_RECORD = 0xFFDC2626;   // 紅：錄影
    private static final int COLOR_STOP = 0xFF7F1D1D;     // 深紅：停止
    private static final int COLOR_NEUTRAL = 0xFF334155;  // 石板灰：一般
    private static final int COLOR_MACRO_ON = 0xFF0D9488; // 青綠：微距開啟
    private static final int COLOR_UHD = 0xFF4F46E5;      // 靛藍：4K
    private static final int COLOR_CLOSE = 0xFF475569;    // 灰：結束
    private static final int COLOR_ACCENT = 0xFF2563EB;   // 藍：重新授權

    private Button button(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setSingleLine(true);
        b.setGravity(Gravity.CENTER);
        // 拿掉系統按鈕的最小尺寸、陰影與主題底色，改用自己的圓角底色
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setStateListAnimator(null);
        b.setBackgroundTintList(null);
        b.setPadding(dp(6), dp(12), dp(6), dp(12));
        // 窄螢幕放五顆時字自動縮小，不換行
        androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                b, 10, 15, 1, TypedValue.COMPLEX_UNIT_SP);
        paint(b, COLOR_NEUTRAL);
        return b;
    }

    /** 圓角膠囊底色＋按下時的水波紋；停用時半透明。 */
    private void paint(Button b, int color) {
        Object tag = b.getTag();
        if (tag instanceof Integer && (Integer) tag == color) return;
        b.setTag(color);
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.RECTANGLE);
        shape.setCornerRadius(dp(24));
        shape.setColor(color);
        b.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x55FFFFFF), shape, null));
    }

    private static void dim(Button b) {
        b.setAlpha(b.isEnabled() ? 1f : 0.4f);
    }

    private void updateButtons() {
        boolean cameraReady = videoCapture != null;
        boolean active = recording != null;
        recordButton.setEnabled(cameraReady && !stopping);
        recordButton.setText(stopping ? "存檔中…" : active ? "■ 停止" : "● 錄影");
        paint(recordButton, active || stopping ? COLOR_STOP : COLOR_RECORD);
        // 錄影中停用切換鏡頭（design.md D8）
        switchButton.setEnabled(cameraReady && !active && !stopping && hasBack && hasFront);
        closeButton.setEnabled(!stopping || !finishAfterSave);
        if (presentation != null) presentation.setRecording(active && !stopping);
        if (link != null) link.setRecording(active && !stopping);
        // 1080p／4K、微距：換了要重新綁定鏡頭，錄影中停用
        qualityButton.setVisibility(cameraReady ? View.VISIBLE : View.GONE);
        qualityButton.setText(want4k ? "4K" : "1080p");
        qualityButton.setEnabled(cameraReady && !active && !stopping);
        macroButton.setVisibility(cameraReady && hasBack ? View.VISIBLE : View.GONE);
        macroButton.setText(macroOn ? "微距 ✓" : "微距");
        macroButton.setEnabled(cameraReady && !active && !stopping);
        paint(qualityButton, want4k ? COLOR_UHD : COLOR_NEUTRAL);
        paint(macroButton, macroOn ? COLOR_MACRO_ON : COLOR_NEUTRAL);
        for (Button b : new Button[]{recordButton, switchButton, macroButton, qualityButton, closeButton}) dim(b);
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
        previewUhd = desiredPreviewUhd();
        recorderUhd = want4k;
        checking4k = previewUhd;
        preview = buildPreview(previewUhd);
        videoCapture = buildVideoCapture(recorderUhd);
        applyRotation();
    }

    /**
     * 預覽（也是送電視的畫面）明確指定解析度（live-camera-4k D1）：預設 1920x1080，4K 時 3840x2160。
     * CameraX 1.7 的 Preview 預設取最高可用解析度，不指定的話不一定是 1080p。
     */
    private Preview buildPreview(boolean uhd) {
        ResolutionStrategy strategy = uhd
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

    /** 錄影檔：預設 1080p；選 4K 時 UHD（live-camera-uhd-macro D1；鏡頭不支援時 CameraX 自動取較低畫質）。 */
    private VideoCapture<Recorder> buildVideoCapture(boolean uhd) {
        Quality q = uhd ? Quality.UHD : Quality.FHD;
        recorder = new Recorder.Builder()
                .setQualitySelector(QualitySelector.from(q, FallbackStrategy.lowerQualityOrHigherThan(q)))
                .setAspectRatio(AspectRatio.RATIO_16_9)
                .build();
        return new VideoCapture.Builder<>(recorder).build();
    }

    /** 送電視的畫面要不要 4K：選了 4K、經熱點、接收端能解、手機能即時編碼，且這次還沒證實做不到。 */
    private boolean desiredPreviewUhd() {
        if (!want4k || streamUhdBlocked || presentation != null || link == null || !link.tvSupports4k()) return false;
        if (phoneEncodes4k == null) phoneEncodes4k = HotspotCameraLink.canEncode(3840, 2160, 30);
        return phoneEncodes4k;
    }

    /** 依目前的選擇與電視狀態，必要時重建預覽／錄影並重新綁定；錄影中不動，錄完再對齊。 */
    private void reconcileUseCases() {
        if (cameraProvider == null || preview == null || recording != null || stopping) return;
        boolean wantPreview = desiredPreviewUhd();
        boolean changed = false;
        if (wantPreview != previewUhd) {
            preview.setSurfaceProvider(null);
            previewUhd = wantPreview;
            preview = buildPreview(previewUhd);
            currentProvider = null;
            checking4k = previewUhd;
            changed = true;
        }
        if (want4k != recorderUhd) {
            recorderUhd = want4k;
            videoCapture = buildVideoCapture(recorderUhd);
            changed = true;
        }
        if (changed) bindCamera();
    }

    private void toggleQuality() {
        if (recording != null || stopping) return;
        if (want4k) {
            want4k = false;
            showHint("");
        } else {
            if (!supportsUhdRecording()) {
                showHint(LiveCameraLogic.NO_4K_HINT);
                return;
            }
            want4k = true;
            streamUhdBlocked = false;
            boolean linked = presentation == null && link.isConnected();
            if (desiredPreviewUhd()) showHint("4K：錄影與送電視都是 3840×2160");
            else if (linked && !link.tvSupports4k()) showHint("4K 錄影；電視接收端不支援 4K，仍送 1080p");
            else if (linked) showHint("4K 錄影；此手機無法即時編碼 4K，電視仍送 1080p");
            else showHint("4K 錄影");
        }
        reconcileUseCases();
        updateButtons();
    }

    /** 目前的鏡頭能不能錄 4K。 */
    private boolean supportsUhdRecording() {
        if (camera == null) return false;
        try {
            VideoCapabilities caps = Recorder.getVideoCapabilities(camera.getCameraInfo());
            boolean ok = caps.isQualitySupported(Quality.UHD, DynamicRange.SDR);
            Log.i(TAG, "可錄畫質 " + caps.getSupportedQualities(DynamicRange.SDR) + "，4K=" + ok);
            return ok;
        } catch (Exception e) {
            Log.w(TAG, "查詢錄影畫質失敗", e);
            return false;
        }
    }

    private void bindCamera() {
        if (cameraProvider == null || preview == null || videoCapture == null) return;
        try {
            cameraProvider.unbindAll();
            camera = cameraProvider.bindToLifecycle(this, currentSelector(), preview, videoCapture);
            applyFocusMode();
            link.setMirror(useFrontCamera);
            attachPreview();
            if (!hasPermission(Manifest.permission.RECORD_AUDIO) && hintLine.getText().length() == 0) {
                showHint("未允許麥克風，錄影不會有聲音（可到系統設定允許 AVD 使用麥克風）");
            }
        } catch (Exception e) {
            Log.e(TAG, "綁定鏡頭失敗", e);
            if (macroOn) {
                // 微距鏡頭（實體鏡頭）綁不起來：改回一般後鏡頭
                macroOn = false;
                macroLens = null;
                showHint("無法使用微距鏡頭（" + e.getMessage() + "），已改回主鏡頭");
                bindCamera();
                return;
            }
            showHint("無法使用" + (useFrontCamera ? "前" : "後") + "鏡頭：" + e.getMessage());
        }
        updateButtons();
    }

    private void switchCamera() {
        if (recording != null || !hasBack || !hasFront) return;
        useFrontCamera = !useFrontCamera;
        if (useFrontCamera && macroOn) {
            macroOn = false;
            macroLens = null;
        }
        bindCamera();
    }

    // ---- 微距（live-camera-uhd-macro）----

    /** 目前要綁定的鏡頭：前鏡頭、預設後鏡頭，或微距用的（實體）後鏡頭。 */
    @OptIn(markerClass = ExperimentalCamera2Interop.class)
    private CameraSelector currentSelector() {
        if (useFrontCamera) return CameraSelector.DEFAULT_FRONT_CAMERA;
        if (!macroOn || macroLens == null) return CameraSelector.DEFAULT_BACK_CAMERA;
        final String id = macroLens.cameraId;
        CameraSelector.Builder b = new CameraSelector.Builder()
                .requireLensFacing(CameraSelector.LENS_FACING_BACK)
                .addCameraFilter(infos -> {
                    List<CameraInfo> out = new ArrayList<>();
                    for (CameraInfo i : infos) {
                        if (id.equals(cameraIdOf(i))) out.add(i);
                    }
                    return out;
                });
        if (macroLens.physicalId != null) b.setPhysicalCameraId(macroLens.physicalId);
        return b.build();
    }

    @OptIn(markerClass = ExperimentalCamera2Interop.class)
    private static String cameraIdOf(CameraInfo info) {
        try {
            return Camera2CameraInfo.from(info).getCameraId();
        } catch (Exception e) {
            return null;
        }
    }

    /** 微距鏡頭支援 CONTROL_AF_MODE_MACRO 時改用微距自動對焦；其他情況回到 CameraX 預設的連續對焦。 */
    @OptIn(markerClass = ExperimentalCamera2Interop.class)
    private void applyFocusMode() {
        if (camera == null) return;
        try {
            Camera2CameraControl control = Camera2CameraControl.from(camera.getCameraControl());
            if (macroOn && macroLens != null && macroLens.macroAf) {
                control.setCaptureRequestOptions(new CaptureRequestOptions.Builder()
                        .setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_MACRO)
                        .build());
            } else {
                control.clearCaptureRequestOptions();
            }
        } catch (Exception e) {
            Log.w(TAG, "設定對焦模式失敗", e);
        }
    }

    /** 列出 App 看得到的後鏡頭（邏輯鏡頭與其底下的實體鏡頭）與對焦規格；小米常不開放輔助鏡頭給其他 App。 */
    @OptIn(markerClass = ExperimentalCamera2Interop.class)
    private String loadBackLenses() {
        backLenses.clear();
        String defaultId = null;
        try {
            List<CameraInfo> all = cameraProvider.getAvailableCameraInfos();
            List<CameraInfo> def = CameraSelector.DEFAULT_BACK_CAMERA.filter(all);
            if (!def.isEmpty()) defaultId = cameraIdOf(def.get(0));
            for (CameraInfo info : all) {
                if (info.getLensFacing() != CameraSelector.LENS_FACING_BACK) continue;
                try {
                    Camera2CameraInfo c2 = Camera2CameraInfo.from(info);
                    backLenses.add(toLens(c2.getCameraId(), null, c2));
                    Set<CameraInfo> physical = info.getPhysicalCameraInfos();
                    if (physical.size() > 1) {
                        for (CameraInfo p : physical) {
                            Camera2CameraInfo pc = Camera2CameraInfo.from(p);
                            backLenses.add(toLens(c2.getCameraId(), pc.getCameraId(), pc));
                        }
                    }
                } catch (Exception e) {
                    Log.w(TAG, "讀取鏡頭規格失敗", e);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "列出鏡頭失敗", e);
        }
        for (LiveCameraLogic.Lens l : backLenses) Log.i(TAG, "後鏡頭 " + LiveCameraLogic.describeLens(l));
        return defaultId;
    }

    @OptIn(markerClass = ExperimentalCamera2Interop.class)
    private static LiveCameraLogic.Lens toLens(String id, String physicalId, Camera2CameraInfo c) {
        float[] focal = c.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
        Float minFocus = c.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
        int[] afModes = c.getCameraCharacteristic(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
        android.util.Size pixels = c.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE);
        float f = 0;
        if (focal != null) for (float v : focal) f = Math.max(f, v);
        boolean macroAf = false;
        if (afModes != null) for (int m : afModes) if (m == CameraMetadata.CONTROL_AF_MODE_MACRO) macroAf = true;
        float mp = pixels == null ? 0 : pixels.getWidth() * (float) pixels.getHeight() / 1_000_000f;
        return new LiveCameraLogic.Lens(id, physicalId, f, minFocus == null ? 0 : minFocus, macroAf, mp);
    }

    private void toggleMacro() {
        if (recording != null || stopping || !hasBack) return;
        if (macroOn) {
            macroOn = false;
            macroLens = null;
            showHint("");
            bindCamera();
            return;
        }
        String defaultId = loadBackLenses();
        StringBuilder list = new StringBuilder();
        for (LiveCameraLogic.Lens l : backLenses) list.append("\n・").append(LiveCameraLogic.describeLens(l));
        LiveCameraLogic.Lens best = LiveCameraLogic.pickMacroLens(backLenses);
        if (best == null) {
            showHint("找不到可對焦的後鏡頭，無法切換微距。App 看得到的後鏡頭：" + list);
            return;
        }
        boolean dedicated = best.physicalId != null || !best.cameraId.equals(defaultId);
        if (!dedicated && !best.macroAf) {
            showHint("這支手機沒有開放微距鏡頭或微距對焦給其他 App；主鏡頭最近約 " + best.closestCm()
                    + "cm，請保持這個距離以上。App 看得到的後鏡頭：" + list);
            return;
        }
        macroOn = true;
        macroLens = best;
        useFrontCamera = false;
        bindCamera();
        if (macroOn) {
            showHint((dedicated ? "微距：改用" + LiveCameraLogic.describeLens(best)
                    : "微距：主鏡頭微距對焦，最近約 " + best.closestCm() + "cm") + "。App 看得到的後鏡頭：" + list);
        }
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
        reconcileUseCases(); // 電視連上／斷線：送電視的畫面在 1080p／4K 之間切換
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
            if (finishAfterSave) {
                finish();
                return;
            }
            reconcileUseCases(); // 錄影中延後的畫質變更（例如電視中途連上或斷線）
            updateButtons();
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
