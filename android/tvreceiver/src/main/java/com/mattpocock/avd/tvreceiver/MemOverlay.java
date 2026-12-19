package com.mattpocock.avd.tvreceiver;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.os.Build;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

import java.util.Objects;

/**
 * 右上角的記憶體浮窗（OpenSpec tv-memory-monitor design.md D5）。只在主執行緒使用。
 *
 * 全程只有一個 View、只 addView 一次；狀態改變時更新文字與顏色。綠：半透明小圓點；黃／紅：膠囊顯示可用量與前幾名。
 * 以軟體繪製（不初始化 RenderThread／EGL），不可聚焦、不攔截按鍵。
 */
final class MemOverlay {

    private static final String TAG = ReceiverService.TAG;

    private final WindowManager wm;
    private final BadgeView view;
    private final WindowManager.LayoutParams lp;
    private final float density;
    private boolean attached;
    private int shiftIndex;

    MemOverlay(Context base) {
        Context ctx = softwareRendering(base);
        wm = (WindowManager) base.getSystemService(Context.WINDOW_SERVICE);
        density = base.getResources().getDisplayMetrics().density;
        view = new BadgeView(ctx);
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

    private void applyPosition() {
        lp.x = dp(MemLogic.OVERLAY_INSET_DP + MemLogic.shiftDx(shiftIndex));
        lp.y = dp(MemLogic.OVERLAY_INSET_DP + MemLogic.shiftDy(shiftIndex));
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

    /** availMb 只在黃／紅時使用；top 為 null 時不顯示第二行。 */
    void show(int level, int availMb, String top) {
        view.setContent(level, availMb, top);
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

    /** 自訂 View＋Canvas；只在內容改變時重新量測與繪製。 */
    static final class BadgeView extends View {

        private static final int DOT_GREEN = 0x8022C55E;   // 綠，alpha 0.5
        private static final int BG_YELLOW = 0xD9FACC15;   // 黃，alpha 約 0.85
        private static final int BG_RED = 0xD9DC2626;      // 紅，alpha 約 0.85
        private static final int TEXT_DARK = 0xFF111827;
        private static final int TEXT_LIGHT = 0xFFFFFFFF;

        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text1 = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text2 = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final int dot;
        private final int padH;
        private final int padV;
        private final int gap;
        private final float corner;

        private int level = MemLogic.GREEN;
        private String line1 = "";
        private String line2;

        BadgeView(Context c) {
            super(c);
            float d = c.getResources().getDisplayMetrics().density;
            dot = Math.round(12 * d);
            padH = Math.round(12 * d);
            padV = Math.round(6 * d);
            gap = Math.round(2 * d);
            corner = 12 * d;
            text1.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 20, c.getResources().getDisplayMetrics()));
            text1.setFakeBoldText(true);
            text2.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 15, c.getResources().getDisplayMetrics()));
        }

        void setContent(int newLevel, int availMb, String top) {
            boolean green = newLevel != MemLogic.YELLOW && newLevel != MemLogic.RED;
            int lvl = green ? MemLogic.GREEN : newLevel;
            String l1 = green ? "" : MemLogic.availLine(availMb);
            String l2 = green ? null : top;
            if (lvl == level && l1.equals(line1) && Objects.equals(l2, line2)) return;
            level = lvl;
            line1 = l1;
            line2 = l2;
            requestLayout();
            invalidate();
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            Log.i(TAG, "記憶體浮窗已顯示（硬體加速=" + isHardwareAccelerated() + "）");
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            if (level == MemLogic.GREEN) {
                setMeasuredDimension(dot, dot);
                return;
            }
            float w = text1.measureText(line1);
            int h = (int) Math.ceil(text1.descent() - text1.ascent());
            if (line2 != null) {
                w = Math.max(w, text2.measureText(line2));
                h += gap + (int) Math.ceil(text2.descent() - text2.ascent());
            }
            setMeasuredDimension((int) Math.ceil(w) + 2 * padH, h + 2 * padV);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (level == MemLogic.GREEN) {
                fill.setColor(DOT_GREEN);
                canvas.drawCircle(w / 2f, h / 2f, Math.min(w, h) / 2f, fill);
                return;
            }
            boolean red = level == MemLogic.RED;
            fill.setColor(red ? BG_RED : BG_YELLOW);
            rect.set(0, 0, w, h);
            float r = line2 == null ? h / 2f : corner;
            canvas.drawRoundRect(rect, r, r, fill);
            int color = red ? TEXT_LIGHT : TEXT_DARK;
            text1.setColor(color);
            text2.setColor(color);
            float y = padV - text1.ascent();
            canvas.drawText(line1, padH, y, text1);
            if (line2 != null) {
                y += text1.descent() + gap - text2.ascent();
                canvas.drawText(line2, padH, y, text2);
            }
        }
    }
}
