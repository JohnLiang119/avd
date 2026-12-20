package com.mattpocock.avd.tvreceiver;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mattpocock.avd.camstream.CamStream;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.Locale;

/**
 * 電視上的全螢幕畫面（OpenSpec live-camera-hotspot）。
 *
 * 有手機連線時只顯示鏡頭畫面（錄影中左上角小紅點；右上角留給記憶體浮窗）；手機結束或斷線時關閉，電視回到原本的畫面。
 * 從應用程式清單直接開啟、尚未連線時顯示等待畫面與這台電視的位址；記憶體浮窗未授權時另顯示授權指令。
 *
 * 等待畫面下方另有記憶體區塊（OpenSpec tv-memory-panel）：畫面可見（onResume～onPause）且等待畫面顯示時，
 * 才向 {@link MemMonitor} 註冊接收明細；串流開始或離開畫面立即取消，不留計時器。
 */
public class ReceiverActivity extends Activity implements ReceiverSession.Listener {

    static final String EXTRA_STREAM = "stream";

    private final Handler main = new Handler(Looper.getMainLooper());

    private TextureView textureView;
    private LinearLayout waiting;
    private TextView waitingStatus;
    private TextView overlayHint;
    private View dot;

    // ---- 記憶體區塊（tv-memory-panel）----
    private static final int MEM_TEXT = 0xFF94A3B8;
    private static final int MEM_TITLE = 0xFFCBD5E1;
    private LinearLayout memPanel;
    private TextView memTitle;
    private TextView memAvail;
    private TextView memSwap;
    private TextView memUpdated;
    private final TextView[] memTop = new TextView[MemLogic.TOP_COUNT];
    private MemChartView memChart;
    private boolean resumed;
    private MemMonitor panelMonitor;
    private final MemMonitor.PanelListener panelListener = this::onMemPanel;
    private final Runnable retryPanel = this::updateMemPanel;
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());

    private Surface surface;
    private ReceiverSession session;
    private ReceiverSession.Format format;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(buildLayout());
        ReceiverService.start(this);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        bindSession();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        updateOverlayHint();
        bindSession();
        updateMemPanel();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        updateMemPanel(); // 離開畫面立即停止更新
    }

    /** 記憶體浮窗未授權時顯示 adb 指令（電視沒有「顯示在其他應用程式上層」設定頁；tv-memory-monitor D6）。 */
    private void updateOverlayHint() {
        boolean granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this);
        overlayHint.setVisibility(granted ? View.GONE : View.VISIBLE);
    }

    @Override
    protected void onStop() {
        super.onStop();
        // 使用者在電視上按返回或回主畫面：結束這次連線，手機會改回顯示在手機上
        if (!isChangingConfigurations()) {
            ReceiverSession s = session;
            unbindSession();
            if (s != null) s.close("電視端已離開");
            finish();
        }
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private View buildLayout() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        textureView = new TextureView(this);
        textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                surface = new Surface(st);
                applyTransform();
                ReceiverSession s = session;
                if (s != null) s.setSurface(surface);
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
                applyTransform();
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                ReceiverSession s = session;
                if (s != null) s.setSurface(null);
                if (surface != null) surface.release();
                surface = null;
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture st) {
            }
        });
        root.addView(textureView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        waiting = new LinearLayout(this);
        waiting.setOrientation(LinearLayout.VERTICAL);
        waiting.setGravity(Gravity.CENTER);
        waiting.addView(text("AVD 鏡頭接收", 40, Color.WHITE));
        waitingStatus = text("等待手機連線…", 26, 0xFFFDE68A);
        waiting.addView(waitingStatus);
        waiting.addView(text("在手機的 AVD 按「鏡頭」或「投螢幕」，會自動連到這台電視", 22, 0xFFCBD5E1));
        waiting.addView(text("這台電視：" + localAddress() + "（" + CamStream.PORT + " 埠）", 20, 0xFF94A3B8));
        HardwareDecoder dec = HardwareDecoder.get();
        waiting.addView(text("解碼器：" + (dec.name.isEmpty() ? "找不到硬體解碼器" : dec.name)
                + (dec.maxDecode.isEmpty() ? "" : "，最大 " + dec.maxDecode), 18, 0xFF94A3B8));
        waiting.addView(text("按返回鍵離開；之後在背景待命，手機一連就會自動開啟", 18, 0xFF64748B));
        // 版號（screen-mirror-av-sync D6）：等待畫面在串流播放時本來就隱藏
        waiting.addView(text("v" + ReceiverService.BuildConfigHolder.versionLabel(this), 16, 0xFF64748B));
        overlayHint = text("記憶體浮窗未授權，請執行：\nadb shell appops set " + getPackageName() + " SYSTEM_ALERT_WINDOW allow",
                18, 0xFFFCA5A5);
        overlayHint.setVisibility(View.GONE);
        waiting.addView(overlayHint);
        root.addView(waiting, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 記憶體區塊貼在畫面底部，不放進置中的文字欄，原有各行位置不變
        memPanel = buildMemPanel();
        FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        mlp.setMargins(dp(24), 0, dp(24), dp(16));
        root.addView(memPanel, mlp);

        dot = new View(this);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(0xFFEF4444);
        dot.setBackground(circle);
        dot.setVisibility(View.GONE);
        // 右上角是記憶體浮窗的位置，錄影紅點放左上角以免重疊（tv-memory-monitor D5）
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.TOP | Gravity.START);
        lp.setMargins(dp(24), dp(24), dp(24), dp(24));
        root.addView(dot, lp);
        return root;
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(6), 0, dp(6));
        return t;
    }

    // ---- 記憶體區塊（tv-memory-panel）----

    private TextView memText(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setSingleLine(true);
        t.setPadding(0, dp(1), 0, dp(1));
        t.setFocusable(false);
        return t;
    }

    private LinearLayout memColumn() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setFocusable(false);
        return col;
    }

    /** 三欄：狀態／可用／交換區／更新時間｜前 3 名｜最近 60 分鐘折線圖。不可聚焦、文字不可選取。 */
    private LinearLayout buildMemPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.HORIZONTAL);
        panel.setFocusable(false);
        panel.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        panel.setPadding(dp(16), dp(8), dp(16), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x1F94A3B8);
        bg.setCornerRadius(dp(12));
        panel.setBackground(bg);

        LinearLayout c1 = memColumn();
        memTitle = memText("記憶體　—", 16, MEM_TITLE);
        memTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        memAvail = memText(MemLogic.panelAvailLine(-1, -1), 14, MEM_TEXT);
        memSwap = memText("", 14, MEM_TEXT);
        memUpdated = memText("", 13, 0xFF64748B);
        c1.addView(memTitle);
        c1.addView(memAvail);
        c1.addView(memSwap);
        c1.addView(memUpdated);

        LinearLayout c2 = memColumn();
        c2.addView(memText("吃記憶體前 " + MemLogic.TOP_COUNT + " 名", 14, MEM_TITLE));
        for (int i = 0; i < memTop.length; i++) {
            memTop[i] = memText(i == 0 ? "（查詢中…）" : "", 14, MEM_TEXT);
            c2.addView(memTop[i]);
        }

        LinearLayout c3 = memColumn();
        c3.addView(memText("最近 60 分鐘", 14, MEM_TITLE));
        memChart = new MemChartView(this);
        c3.addView(memChart);

        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gap.setMargins(0, 0, dp(28), 0);
        panel.addView(c1, gap);
        LinearLayout.LayoutParams gap2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gap2.setMargins(0, 0, dp(28), 0);
        panel.addView(c2, gap2);
        panel.addView(c3);
        return panel;
    }

    /** 等待畫面可見且 Activity 在前景時才接收明細；其餘情況立即取消註冊、不留計時器。 */
    private void updateMemPanel() {
        main.removeCallbacks(retryPanel);
        boolean waitingShown = waiting.getVisibility() == View.VISIBLE;
        memPanel.setVisibility(waitingShown ? View.VISIBLE : View.GONE);
        boolean active = resumed && waitingShown;
        MemMonitor m = active ? ReceiverService.memMonitor() : null;
        if (m != panelMonitor) {
            if (panelMonitor != null) panelMonitor.setPanelListener(null);
            panelMonitor = m;
            if (m != null) m.setPanelListener(panelListener);
        }
        // 剛開啟時服務可能還在啟動：可見期間每秒再試，離開畫面時上面就會移除
        if (active && m == null) main.postDelayed(retryPanel, 1000);
    }

    private void onMemPanel(MemMonitor.Panel p) {
        if (panelMonitor == null) return;
        SpannableStringBuilder title = new SpannableStringBuilder("記憶體　");
        int start = title.length();
        title.append(MemLogic.levelText(p.level));
        int color = p.level == MemLogic.RED ? 0xFFEF4444 : p.level == MemLogic.YELLOW ? 0xFFFACC15
                : p.level == MemLogic.GREEN ? 0xFF22C55E : MEM_TEXT;
        title.setSpan(new ForegroundColorSpan(color), start, title.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        memTitle.setText(title);
        memAvail.setText(MemLogic.panelAvailLine(p.availMb, p.totalMb));
        memSwap.setText(MemLogic.panelSwapLine(p.swapUsedMb, p.swapTotalMb));
        memUpdated.setText(p.sampledAtMs > 0 ? "更新於 " + clock.format(new Date(p.sampledAtMs)) : "");
        for (int i = 0; i < memTop.length; i++) {
            String line;
            if (p.topState == MemMonitor.Panel.TOP_OK) {
                line = i < p.topLabels.length ? MemLogic.panelTopLine(p.topLabels[i], p.topMb[i]) : "";
            } else if (i == 0) {
                line = p.topState == MemMonitor.Panel.TOP_UNAVAILABLE ? "（無法取得）" : "（查詢中…）";
            } else {
                line = "";
            }
            memTop[i].setText(line);
        }
        memChart.update(panelMonitor, p.totalMb);
    }

    private static String localAddress() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) return a.getHostAddress();
                }
            }
        } catch (Exception ignored) {
        }
        return "（未連網）";
    }

    // ---- 連線 ----

    private void bindSession() {
        ReceiverSession s = ReceiverService.current();
        if (s == session) return;
        unbindSession();
        session = s;
        format = null;
        if (s == null) {
            showWaiting("等待手機連線…");
            return;
        }
        showWaiting("手機已連上，準備畫面…");
        s.setListener(this);
        if (surface != null) s.setSurface(surface);
    }

    private void unbindSession() {
        ReceiverSession s = session;
        session = null;
        if (s != null) {
            s.setListener(null);
            s.setSurface(null);
        }
    }

    private void showWaiting(String status) {
        waitingStatus.setText(status);
        waiting.setVisibility(View.VISIBLE);
        dot.setVisibility(View.GONE);
        updateMemPanel();
    }

    // ---- ReceiverSession.Listener（在背景執行緒呼叫，轉回主執行緒）----

    @Override
    public void onFormat(ReceiverSession.Format f) {
        main.post(() -> {
            format = f;
            applyTransform();
        });
    }

    @Override
    public void onRecording(boolean recording) {
        main.post(() -> dot.setVisibility(recording && waiting.getVisibility() != View.VISIBLE ? View.VISIBLE : View.GONE));
    }

    @Override
    public void onFirstFrame() {
        main.post(() -> {
            waiting.setVisibility(View.GONE);
            updateMemPanel(); // 串流開始：記憶體區塊停止更新
        });
    }

    @Override
    public void onEnded(String reason) {
        main.post(() -> {
            if (session == null || !session.isClosed()) return;
            unbindSession();
            ReceiverSession next = ReceiverService.current();
            if (next != null) {
                bindSession();
                return;
            }
            boolean openedForStream = getIntent() != null && getIntent().getBooleanExtra(EXTRA_STREAM, false);
            if (openedForStream) {
                finish(); // 回到電視原本的畫面
            } else {
                showWaiting("手機已結束（" + reason + "），等待下一次連線…");
            }
        });
    }

    /** 以中心縮放成「轉向後剛好放進螢幕」的大小，再以中心旋轉；前鏡頭左右鏡像（design.md D4）。 */
    private void applyTransform() {
        ReceiverSession.Format f = format;
        int vw = textureView.getWidth(), vh = textureView.getHeight();
        if (f == null || vw == 0 || vh == 0) return;
        float[] size = CamStream.fitBeforeRotation(f.width, f.height, f.rotation, vw, vh);
        Matrix m = new Matrix();
        float cx = vw / 2f, cy = vh / 2f;
        m.setScale(size[0] / vw, size[1] / vh, cx, cy);
        m.postRotate(f.rotation, cx, cy);
        if (f.mirror) m.postScale(-1f, 1f, cx, cy);
        textureView.setTransform(m);
    }
}
