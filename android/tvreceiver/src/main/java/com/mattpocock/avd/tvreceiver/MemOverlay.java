package com.mattpocock.avd.tvreceiver;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.os.Build;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

/**
 * 右上角的浮窗（OpenSpec tv-memory-monitor design.md D5；tv-memory-overlay-dot D1；tv-overlay-net-speed D3）。
 * 只在主執行緒使用。
 *
 * 全程只有一個 View、只 addView 一次。右邊是表示記憶體狀態的半透明圓點（綠點 12 dp；黃／紅大 20%、同圓心），
 * 左邊同一排是日期與時間、連線名稱、訊號強度、CPU 使用率與網路速度
 * 「2026/12/23(三) 3:45  客廳5G -47  CPU 23%  ↓ 1.2 MB/s  ↑ 0.3 MB/s」
 * （tv-overlay-date、tv-overlay-clock、tv-overlay-net-name、tv-overlay-wifi-rssi、tv-overlay-cpu）。
 * 視窗大小建立時算好（含名稱的最大寬度）、之後不變，狀態、時間、名稱或速度改變只重畫；
 * 圓點在螢幕上的位置與只有圓點時相同。以軟體繪製（不初始化 RenderThread／EGL），不可聚焦、不攔截按鍵。
 */
final class MemOverlay {

    private static final String TAG = ReceiverService.TAG;

    private final WindowManager wm;
    private final OverlayView view;
    private final WindowManager.LayoutParams lp;
    private final float density;
    private boolean attached;
    private int shiftIndex;

    MemOverlay(Context base) {
        Context ctx = softwareRendering(base);
        wm = (WindowManager) base.getSystemService(Context.WINDOW_SERVICE);
        density = base.getResources().getDisplayMetrics().density;
        view = new OverlayView(ctx, Math.round(MemLogic.OVERLAY_DOT_DP * density));
        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.RIGHT;
        lp.setTitle("AVD 記憶體");
        applyPosition();
    }

    @SuppressWarnings("deprecation")
    private static int overlayType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    /**
     * WindowManagerGlobal.addView 依 View 的 Context 的 ApplicationInfo 決定是否加上 FLAG_HARDWARE_ACCELERATED；
     * 只把該旗標清掉，浮窗就改用軟體繪製。整個 App 不能關硬體加速（鏡頭畫面的 TextureView 需要）。
     */
    private static Context softwareRendering(Context base) {
        final ApplicationInfo info = new ApplicationInfo(base.getApplicationInfo());
        info.flags &= ~ApplicationInfo.FLAG_HARDWARE_ACCELERATED;
        return new ContextWrapper(base) {
            @Override
            public ApplicationInfo getApplicationInfo() {
                return info;
            }
        };
    }

    private int dp(int v) {
        return Math.round(v * density);
    }

    /**
     * 圓點在視窗最右一欄、垂直置中；視窗往左上補償，綠點的圓心就與以前（12 dp 視窗內縮 24 dp）相同。
     */
    private void applyPosition() {
        lp.x = dp(MemLogic.OVERLAY_INSET_DP + MemLogic.shiftDx(shiftIndex)) - (view.dotSize - view.greenPx) / 2;
        lp.y = dp(MemLogic.OVERLAY_INSET_DP + MemLogic.shiftDy(shiftIndex)) - (view.height - view.greenPx) / 2;
    }

    boolean isAttached() {
        return attached;
    }

    /** 掛上浮窗；失敗（沒有權限等）回傳 false，不丟例外。 */
    boolean attach() {
        if (attached) return true;
        try {
            wm.addView(view, lp);
            attached = true;
        } catch (Exception e) {
            Log.w(TAG, "無法顯示記憶體浮窗：" + e);
        }
        return attached;
    }

    void detach() {
        if (!attached) return;
        attached = false;
        try {
            wm.removeViewImmediate(view);
        } catch (Exception e) {
            Log.w(TAG, "移除記憶體浮窗失敗：" + e);
        }
    }

    /** 依狀態換圓點顏色與大小。 */
    void show(int level) {
        view.setLevel(level);
    }

    /**
     * 日期、星期與時間（「2026/12/23(三) 3:45」）、連線名稱（空字串不顯示）、Wi-Fi 訊號強度（dBm；無效不顯示，
     * tv-overlay-wifi-rssi）、整機 CPU 使用率（0～100；讀不到不顯示，tv-overlay-cpu）與網路速度的兩個數字
     * （已格式化，例如 "1.2"、"12"、"0.0"）。
     */
    void showStatus(String clock, String name, int rssi, int cpu, String down, String up) {
        view.setStatus(clock, name, rssi, cpu, down, up);
    }

    /** 防燒屏：依固定順序換到下一個位置（±4 dp 內）。 */
    void shift() {
        shiftIndex = (shiftIndex + 1) % MemLogic.shiftCount();
        applyPosition();
        if (!attached) return;
        try {
            wm.updateViewLayout(view, lp);
        } catch (Exception e) {
            Log.w(TAG, "移動記憶體浮窗失敗：" + e);
        }
    }

    /**
     * 自訂 View＋Canvas：固定大小，由右到左為圓點欄、8 dp、網速區塊（「  ↓ 」、下載數字欄、「 MB/s  ↑ 」、
     * 上傳數字欄、「 MB/s」，位置固定）、CPU 欄（「CPU 」與靠右的數字，固定寬度，數字依高低上色；讀不到時不佔位置；
     * tv-overlay-cpu D6）、兩個空白、Wi-Fi 訊號強度（依強弱上色；tv-overlay-wifi-rssi D3）、
     * 一個空白、連線名稱（最寬 160 dp，過長以「…」截斷；沒有訊號強度時直接接在右邊的欄位前）、兩個空白、
     * 日期、星期與時間（靠右貼著名稱；沒有名稱時貼著網速；tv-overlay-date D2、tv-overlay-weekday D2）。數字在固定寬度的欄位裡靠右；只在內容改變時重畫（tv-overlay-net-name D2）。
     */
    static final class OverlayView extends View {

        private static final String DOWN_PREFIX = "  \u2193 ";
        private static final String MIDDLE = " MB/s  \u2191 ";
        private static final String UNIT = " MB/s";
        private static final int TEXT_SP = 15;
        private static final int GAP_DP = 8;
        /** 連線名稱最寬多少 dp，超過以「…」截斷。 */
        private static final int NAME_MAX_DP = 160;
        /** 時間與名稱之間。 */
        private static final String NAME_GAP = "  ";
        /** 名稱與訊號強度之間。 */
        private static final String RSSI_GAP = " ";
        /** CPU 欄的標籤，以及它與左邊欄位之間的空白（tv-overlay-cpu D6）。 */
        private static final String CPU_LABEL = "CPU ";
        private static final String CPU_GAP = "  ";
        private static final int OUTLINE_COLOR = 0x99000000;

        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);
        /** 綠點直徑（px）。 */
        final int greenPx;
        /** 黃／紅圓點直徑＝圓點欄寬（px）。 */
        final int dotSize;
        final int width;
        final int height;
        private final float pad;
        private final float clockWidth;
        private final float numWidth;
        private final float nameMaxWidth;
        private final float nameGapWidth;
        private final float rssiGapWidth;
        private final float cpuLabelWidth;
        /** CPU 數字欄的寬度（「100%」）。 */
        private final float cpuNumWidth;
        private final float cpuGapWidth;
        /** 網速區塊的左緣（固定）。 */
        private final float speedLeft;
        private final float baseline;

        private int level = MemLogic.GREEN;
        /** 還沒算出時間前不畫。 */
        private String clock = "";
        private String down = "0.0";
        private String up = "0.0";
        /** 原始名稱與截斷後實際畫出的文字、寬度。 */
        private String name = "";
        private String nameText = "";
        private float nameWidth;
        /** Wi-Fi 訊號強度與畫出的文字（無效時為空字串）、寬度、顏色。 */
        private int rssi = NetSpeed.RSSI_NONE;
        private String rssiText = "";
        private float rssiWidth;
        private int rssiColor = NetSpeed.RSSI_COLOR_GOOD;
        /** 整機 CPU 使用率與畫出的文字（讀不到時為空字串）、顏色。 */
        private int cpu = CpuUsage.NONE;
        private String cpuText = "";
        private int cpuColor = NetSpeed.RSSI_COLOR_GOOD;

        OverlayView(Context c, int greenPx) {
            super(c);
            this.greenPx = greenPx;
            dotSize = MemLogic.alertDotPx(greenPx);
            float density = c.getResources().getDisplayMetrics().density;
            text.setColor(0xFFFFFFFF);
            text.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, TEXT_SP,
                    c.getResources().getDisplayMetrics()));
            text.setFontFeatureSettings("tnum"); // 等寬數字（字型支援時）
            outline.set(text);
            outline.setColor(OUTLINE_COLOR);
            outline.setStyle(Paint.Style.STROKE);
            outline.setStrokeJoin(Paint.Join.ROUND);
            float stroke = Math.max(2f, Math.round(1.5f * density));
            outline.setStrokeWidth(stroke);
            pad = stroke;
            numWidth = Math.max(text.measureText("99.9"),
                    Math.max(text.measureText(String.valueOf(NetSpeed.MAX_WHOLE)), text.measureText(NetSpeed.UNAVAILABLE)));
            // 日期與時間欄以「8888/88/88(星) 88:88」為準（數字與星期字取最寬者），靠右貼著名稱或網速；
            // 浮窗以右上角為錨點，加寬只往左延伸（tv-overlay-weekday D2）
            float digit = 0;
            for (char ch = '0'; ch <= '9'; ch++) digit = Math.max(digit, text.measureText(String.valueOf(ch)));
            float weekday = 0;
            for (int i = 0; i < MemLogic.WEEKDAYS.length(); i++) {
                weekday = Math.max(weekday, text.measureText(MemLogic.WEEKDAYS.substring(i, i + 1)));
            }
            clockWidth = 12 * digit + 2 * text.measureText("/") + text.measureText("(") + weekday
                    + text.measureText(")") + text.measureText(" ") + text.measureText(":");
            nameMaxWidth = NAME_MAX_DP * density;
            nameGapWidth = text.measureText(NAME_GAP);
            rssiGapWidth = text.measureText(RSSI_GAP);
            // 訊號強度欄以「 -126」為準（tv-overlay-wifi-rssi D3）
            float rssiMaxWidth = rssiGapWidth + text.measureText("-") + 3 * digit;
            // CPU 欄以「  CPU 100%」為準（tv-overlay-cpu D6）
            cpuLabelWidth = text.measureText(CPU_LABEL);
            cpuNumWidth = 3 * digit + text.measureText("%");
            cpuGapWidth = text.measureText(CPU_GAP);
            float cpuMaxWidth = cpuGapWidth + cpuLabelWidth + cpuNumWidth;
            speedLeft = pad + clockWidth + nameGapWidth + nameMaxWidth + rssiMaxWidth + cpuMaxWidth;
            // 文字總寬即「2026/12/31(四) 12:59  （最長的名稱） -126  CPU 100%  ↓ 99.9 MB/s  ↑ 99.9 MB/s」
            float speedWidth = text.measureText(DOWN_PREFIX) + numWidth + text.measureText(MIDDLE) + numWidth
                    + text.measureText(UNIT);
            float textWidth = clockWidth + nameGapWidth + nameMaxWidth + rssiMaxWidth + cpuMaxWidth + speedWidth;
            Paint.FontMetrics fm = text.getFontMetrics();
            int textHeight = (int) Math.ceil(fm.descent - fm.ascent + 2 * stroke);
            width = (int) Math.ceil(pad + textWidth) + Math.round(GAP_DP * density) + dotSize;
            height = Math.max(dotSize, textHeight);
            baseline = height / 2f - (fm.ascent + fm.descent) / 2f;
        }

        void setLevel(int newLevel) {
            int lvl = newLevel == MemLogic.YELLOW || newLevel == MemLogic.RED ? newLevel : MemLogic.GREEN;
            if (lvl == level) return;
            level = lvl;
            invalidate();
        }

        void setStatus(String newClock, String newName, int newRssi, int newCpu, String newDown, String newUp) {
            if (newClock.equals(clock) && newName.equals(name) && newRssi == rssi && newCpu == cpu
                    && newDown.equals(down) && newUp.equals(up)) return;
            clock = newClock;
            if (newCpu != cpu) {
                cpu = newCpu;
                cpuText = CpuUsage.text(newCpu);
                cpuColor = CpuUsage.color(newCpu);
            }
            if (newRssi != rssi) {
                rssi = newRssi;
                rssiText = NetSpeed.rssiText(newRssi);
                rssiWidth = text.measureText(rssiText);
                rssiColor = NetSpeed.rssiColor(newRssi);
            }
            down = newDown;
            up = newUp;
            if (!newName.equals(name)) {
                // 只在名稱改變時截斷與量測
                name = newName;
                nameText = newName.isEmpty() ? ""
                        : TextUtils.ellipsize(newName, text, nameMaxWidth, TextUtils.TruncateAt.END).toString();
                nameWidth = text.measureText(nameText);
            }
            invalidate();
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            Log.i(TAG, "記憶體浮窗已顯示（硬體加速=" + isHardwareAccelerated() + "，" + width + "×" + height + " px）");
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            setMeasuredDimension(width, height);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float x = speedLeft;
            // 由網速左緣往左：CPU、訊號強度、名稱、時間（tv-overlay-cpu D6、tv-overlay-wifi-rssi D3）
            float right = x;
            // 右邊緊鄰的是名稱或訊號強度時，下一欄之前還要留空白（CPU 欄自己含左邊的空白）
            boolean needGap = false;
            if (!cpuText.isEmpty()) {
                drawLeft(canvas, cpuText, right - text.measureText(cpuText), cpuColor);
                drawLeft(canvas, CPU_LABEL, right - cpuNumWidth - cpuLabelWidth);
                right -= cpuNumWidth + cpuLabelWidth + cpuGapWidth;
            }
            if (!rssiText.isEmpty()) {
                drawLeft(canvas, rssiText, right - rssiWidth, rssiColor);
                right -= rssiWidth;
                needGap = true;
            }
            if (!nameText.isEmpty()) {
                if (needGap) right -= rssiGapWidth;
                drawRight(canvas, nameText, right);
                right -= nameWidth;
                needGap = true;
            }
            if (!clock.isEmpty()) drawRight(canvas, clock, needGap ? right - nameGapWidth : right);
            x = drawLeft(canvas, DOWN_PREFIX, x);
            x += numWidth;
            drawRight(canvas, down, x);
            x = drawLeft(canvas, MIDDLE, x);
            x += numWidth;
            drawRight(canvas, up, x);
            drawLeft(canvas, UNIT, x);

            float d = level == MemLogic.GREEN ? greenPx : dotSize;
            fill.setColor(MemLogic.overlayDotColor(level));
            canvas.drawCircle(width - dotSize / 2f, height / 2f, d / 2f, fill);
        }

        /** 由 x 開始畫，先描邊再白字；回傳結束位置。 */
        private float drawLeft(Canvas canvas, String s, float x) {
            canvas.drawText(s, x, baseline, outline);
            canvas.drawText(s, x, baseline, text);
            return x + text.measureText(s);
        }

        /** 同 {@link #drawLeft(Canvas, String, float)}，但字用指定顏色（描邊不變）。 */
        private void drawLeft(Canvas canvas, String s, float x, int color) {
            text.setColor(color);
            drawLeft(canvas, s, x);
            text.setColor(0xFFFFFFFF);
        }

        /** 靠右對齊到 right。 */
        private void drawRight(Canvas canvas, String s, float right) {
            drawLeft(canvas, s, right - text.measureText(s));
        }
    }
}
