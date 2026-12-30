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
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.util.Log;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Locale;

/**
 * 電視上的全螢幕畫面（OpenSpec live-camera-hotspot）。
 *
 * 有手機連線時只顯示鏡頭畫面（錄影中左上角小紅點；右上角留給記憶體浮窗）；手機結束或斷線時關閉，電視回到原本的畫面。
 * 從應用程式清單直接開啟、尚未連線時顯示等待畫面與這台電視的位址；記憶體浮窗未授權時另顯示授權指令。
 *
 * 等待畫面下方另有記憶體區塊（OpenSpec tv-memory-panel、tv-memory-panel-detail）：畫面可見（onResume～onPause）
 * 且等待畫面顯示時，才向 {@link MemMonitor} 註冊接收明細；串流開始或離開畫面立即取消，不留計時器。
 * 左欄狀態（寬度依樣板文字量測）、右欄 3 × 4 明細（名稱／MB／佔總記憶體百分比）；欄寬只依字級與螢幕寬度，
 * 與資料無關，資料晚到也不會被舊欄寬截斷（tv-memory-panel-detail D1、tv-memory-panel-wide D1）。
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
    private static final int MEM_NOTE = 0xFF64748B;
    /** 左欄寬度的量測樣板：比實際資料略寬，第一次排版就是最終寬度（tv-memory-panel-wide D1）。 */
    private static final String LEFT_SAMPLE_AVAIL = "可用 9999 MB（99%）／共 9999 MB";
    private static final String LEFT_SAMPLE_SWAP = "交換區 9999／9999 MB（100%）";
    /** 自動清理那行的最長樣板（tv-auto-clean D4）。 */
    private static final String LEFT_SAMPLE_CLEAN = "上次自動清理：23:59 殺 3 個，+9999M";
    private LinearLayout memPanel;
    private LinearLayout memLeft;
    private TextView memTitle;
    private TextView memAvail;
    private TextView memSwap;
    private TextView memUpdated;
    /** 「上次自動清理：HH:mm 殺 N 個，+XXM」；還沒清理過不顯示（tv-auto-clean D4）。 */
    private TextView memClean;
    /** 明細 3 欄 × 4 列，第 i 筆在第 i / TOP_ROWS 欄、第 i % TOP_ROWS 列（先由上到下填第 1 欄）。 */
    private static final int TOP_ROWS = 4;
    private static final int TOP_COLS = 3;
    private final TextView[] memTopName = new TextView[MemLogic.TOP_COUNT];
    private final TextView[] memTopMb = new TextView[MemLogic.TOP_COUNT];
    private final TextView[] memTopPct = new TextView[MemLogic.TOP_COUNT];
    /** 區塊內所有文字與其原始字級（sp），放不下時整塊等比例縮小用。 */
    private final ArrayList<TextView> memTexts = new ArrayList<>();
    private final ArrayList<Float> memSizes = new ArrayList<>();
    /** 區塊字級倍率；只會縮小。最小 0.7 倍（14 sp → 約 10 sp）。 */
    private static final float MEM_MIN_SCALE = 0.7f;
    private float memScale = 1f;
    /** 上次記到 logcat 的倍率（每個倍率只記一次）。 */
    private float memLoggedScale = -1f;
    private boolean resumed;
    /**
     * 這個畫面何時開始顯示（System.currentTimeMillis）；沒有在顯示為 0。
     * 自動更新在無法判斷前景 App 時，據此決定能否跳安裝畫面（OpenSpec tv-update-quiet D1）。
     */
    static volatile long resumedSinceMs;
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
        resumedSinceMs = System.currentTimeMillis();
        updateOverlayHint();
        bindSession();
        updateMemPanel();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        resumedSinceMs = 0;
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

        // 記憶體區塊貼在畫面底部，不放進置中的文字欄，原有各行位置不變。
        // 寬度固定（扣左右邊距），不依文字決定；下緣留 24 dp 避開 overscan（tv-memory-panel-detail D1）
        memPanel = buildMemPanel();
        FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        mlp.setMargins(dp(48), 0, dp(48), dp(24));
        root.addView(memPanel, mlp);
        // 繪製前檢查區塊是否蓋到置中文字；只在畫面要重畫時執行，沒有計時器（tv-memory-panel-wide D4）
        root.getViewTreeObserver().addOnPreDrawListener(this::fitMemPanel);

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

    /**
     * 單行；超出欄寬時由 TextView 依實際繪製寬度在結尾加「…」。行高只用主要字型（不為中文備援字型加大），
     * 每行不加內距，讓 5 行的區塊不比 v1.0.175 高（tv-memory-panel-wide D1）。
     */
    private TextView memText(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(0, 0, 0, 0);
        if (Build.VERSION.SDK_INT >= 28) t.setFallbackLineSpacing(false);
        t.setFocusable(false);
        memTexts.add(t);
        memSizes.add((float) sp);
        return t;
    }

    /** 文字 sample 以 t 目前字級畫出來的寬度（無條件進位）。 */
    private static int textWidth(TextView t, String sample) {
        return (int) Math.ceil(t.getPaint().measureText(sample));
    }

    /** MB 欄：容納「1234 MB」；百分比欄：容納「100%」並含左側 6 dp 間隔。數字靠右，更新時欄寬不變。 */
    private int mbWidth(TextView t) {
        return textWidth(t, "1234 MB") + dp(2);
    }

    private int pctWidth(TextView t) {
        return textWidth(t, "100%") + dp(6);
    }

    /** 左欄寬度：兩個樣板取最寬加 4 dp，上限為區塊內寬的 35%。只依字級，與資料無關。 */
    private int leftWidth() {
        int w = Math.max(textWidth(memAvail, LEFT_SAMPLE_AVAIL), textWidth(memSwap, LEFT_SAMPLE_SWAP));
        w = Math.max(w, textWidth(memTitle, "記憶體　充足"));
        w = Math.max(w, textWidth(memClean, LEFT_SAMPLE_CLEAN));
        int inner = getResources().getDisplayMetrics().widthPixels - dp(96) - dp(24);
        return Math.min(w + dp(4), Math.max(dp(120), inner * 35 / 100));
    }

    private LinearLayout memColumn() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setFocusable(false);
        return col;
    }

    private static LinearLayout.LayoutParams fullWidth() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** 寬度由父層與權重決定（寬 0 加 weight），與內容無關。 */
    private static LinearLayout.LayoutParams weighted(float weight) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
    }

    /**
     * 左欄（依樣板文字寬度）狀態／可用／交換區／更新於（／上次自動清理）｜右欄（其餘寬度）吃記憶體明細 3 欄 × 4 列。
     * 不可聚焦、文字不可選取（tv-memory-panel-wide D1）。
     */
    private LinearLayout buildMemPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.HORIZONTAL);
        panel.setFocusable(false);
        panel.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        panel.setPadding(dp(12), dp(6), dp(12), dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x1F94A3B8);
        bg.setCornerRadius(dp(12));
        panel.setBackground(bg);

        memLeft = memColumn();
        memTitle = memText("記憶體　—", 16, MEM_TITLE);
        memTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        memAvail = memText(MemLogic.panelAvailLine(-1, -1), 14, MEM_TEXT);
        memSwap = memText("", 14, MEM_TEXT);
        memUpdated = memText("", 13, MEM_NOTE);
        memClean = memText("", 13, MEM_NOTE);
        memClean.setVisibility(View.GONE);
        memLeft.addView(memTitle, fullWidth());
        memLeft.addView(memAvail, fullWidth());
        memLeft.addView(memSwap, fullWidth());
        memLeft.addView(memUpdated, fullWidth());
        memLeft.addView(memClean, fullWidth());
        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(leftWidth(), ViewGroup.LayoutParams.WRAP_CONTENT);
        leftLp.setMargins(0, 0, dp(16), 0);
        panel.addView(memLeft, leftLp);

        LinearLayout right = memColumn();
        SpannableStringBuilder heading = new SpannableStringBuilder("吃記憶體明細");
        int noteStart = heading.length();
        heading.append("（佔總記憶體）");
        heading.setSpan(new RelativeSizeSpan(0.85f), noteStart, heading.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        heading.setSpan(new ForegroundColorSpan(MEM_NOTE), noteStart, heading.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        TextView headingView = memText("", 13, MEM_TITLE);
        headingView.setText(heading);
        right.addView(headingView, fullWidth());
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.HORIZONTAL);
        grid.setFocusable(false);
        for (int c = 0; c < TOP_COLS; c++) {
            LinearLayout col = memColumn();
            for (int r = 0; r < TOP_ROWS; r++) {
                int i = c * TOP_ROWS + r;
                if (i >= memTopName.length) break;
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setFocusable(false);
                // 名稱吃剩下的寬度；MB 與百分比固定寬度、各自靠右
                memTopName[i] = memText(i == 0 ? "（查詢中…）" : "", 15, MEM_TEXT);
                memTopName[i].setPadding(0, 0, dp(6), 0);
                memTopName[i].setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                row.addView(memTopName[i], weighted(1f));
                memTopMb[i] = memText("", 15, MEM_TEXT);
                memTopMb[i].setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
                row.addView(memTopMb[i], new LinearLayout.LayoutParams(mbWidth(memTopMb[i]), ViewGroup.LayoutParams.WRAP_CONTENT));
                memTopPct[i] = memText("", 15, MEM_TEXT);
                memTopPct[i].setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
                row.addView(memTopPct[i], new LinearLayout.LayoutParams(pctWidth(memTopPct[i]), ViewGroup.LayoutParams.WRAP_CONTENT));
                col.addView(row, fullWidth());
            }
            LinearLayout.LayoutParams colLp = weighted(1f);
            if (c < TOP_COLS - 1) colLp.setMargins(0, 0, dp(12), 0);
            grid.addView(col, colLp);
        }
        right.addView(grid, fullWidth());
        panel.addView(right, weighted(1f));
        return panel;
    }

    /**
     * 繪製前檢查（tv-memory-panel-wide D4）：置中文字（標題、位址、解碼器、版號）位置不動；區塊若會蓋到
     * 最下面那行文字，依比例一次算出需要的字級倍率（最小 {@link #MEM_MIN_SCALE}），並跳過這次繪製，
     * 不畫出中間大小。電視的字型與 density 各家不同，所以在實際版面配置後量測，而不是寫死高度。
     * 每個最終倍率在 logcat 記一行，方便對照實機。
     */
    private boolean fitMemPanel() {
        if (waiting.getVisibility() != View.VISIBLE || memPanel.getVisibility() != View.VISIBLE
                || memPanel.getHeight() == 0) return true;
        int textBottom = 0;
        for (int i = 0; i < waiting.getChildCount(); i++) {
            View c = waiting.getChildAt(i);
            if (c.getVisibility() != View.VISIBLE) continue;
            textBottom = Math.max(textBottom, waiting.getTop() + c.getBottom() - c.getPaddingBottom());
        }
        int top = memPanel.getTop();
        int over = textBottom + dp(4) - top;
        if (over > 0 && memScale > MEM_MIN_SCALE) {
            float content = memPanel.getHeight() - memPanel.getPaddingTop() - memPanel.getPaddingBottom();
            float want = content > over ? memScale * (content - over) / content * 0.98f : MEM_MIN_SCALE;
            setMemScale(Math.max(MEM_MIN_SCALE, Math.min(memScale - 0.02f, want)));
            return false; // 跳過這次繪製；下一次配置後再檢查
        }
        if (memScale != memLoggedScale) {
            memLoggedScale = memScale;
            Log.i(ReceiverService.TAG, String.format(Locale.US,
                    "記憶體區塊字級 %.2f 倍（區塊上緣 %d px、置中文字底 %d px、%s、density %.2f）", memScale, top,
                    textBottom, over > 0 ? "仍重疊 " + over + " px" : "未重疊", getResources().getDisplayMetrics().density));
        }
        return true;
    }

    private void setMemScale(float scale) {
        memScale = scale;
        for (int i = 0; i < memTexts.size(); i++) {
            memTexts.get(i).setTextSize(TypedValue.COMPLEX_UNIT_SP, memSizes.get(i) * scale);
        }
        for (int i = 0; i < memTopMb.length; i++) {
            if (memTopMb[i] != null) memTopMb[i].getLayoutParams().width = mbWidth(memTopMb[i]);
            if (memTopPct[i] != null) memTopPct[i].getLayoutParams().width = pctWidth(memTopPct[i]);
        }
        memLeft.getLayoutParams().width = leftWidth();
        memPanel.requestLayout();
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
        setIfChanged(memClean, p.cleanLine);
        int cleanVisibility = p.cleanLine.isEmpty() ? View.GONE : View.VISIBLE;
        if (memClean.getVisibility() != cleanVisibility) memClean.setVisibility(cleanVisibility);
        for (int i = 0; i < memTopName.length; i++) {
            String name, mb, pct;
            if (p.topState == MemMonitor.Panel.TOP_OK) {
                boolean has = i < p.topLabels.length && i < p.topMb.length; // 不足 12 筆只顯示有的，其餘留白
                name = has ? p.topLabels[i] : "";
                mb = has ? MemLogic.panelMb(p.topMb[i]) : "";
                pct = has ? MemLogic.panelPercent(p.topMb[i], p.totalMb) : "";
            } else {
                name = i == 0 ? (p.topState == MemMonitor.Panel.TOP_UNAVAILABLE ? "（無法取得）" : "（查詢中…）") : "";
                mb = "";
                pct = "";
            }
            setIfChanged(memTopName[i], name);
            setIfChanged(memTopMb[i], mb);
            setIfChanged(memTopPct[i], pct);
        }
    }

    private static void setIfChanged(TextView t, String s) {
        if (!TextUtils.equals(t.getText(), s)) t.setText(s);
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
