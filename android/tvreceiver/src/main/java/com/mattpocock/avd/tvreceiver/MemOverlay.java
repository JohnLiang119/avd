package com.mattpocock.avd.tvreceiver;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.os.Build;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

/**
 * 右上角的記憶體浮窗（OpenSpec tv-memory-monitor design.md D5；tv-memory-overlay-dot D1）。只在主執行緒使用。
 *
 * 全程只有一個 View、只 addView 一次。只顯示一個半透明圓點，以顏色表示狀態，沒有任何文字：
 * 綠點 12 dp；黃／紅大 20%、與綠點同圓心。視窗固定為大圓點的大小，狀態改變只重畫，不重新量測或調整視窗。
 * 以軟體繪製（不初始化 RenderThread／EGL），不可聚焦、不攔截按鍵。
 */
final class MemOverlay {

    private static final String TAG = ReceiverService.TAG;

    private final WindowManager wm;
    private final DotView view;
    private final WindowManager.LayoutParams lp;
    private final float density;
    private boolean attached;
    private int shiftIndex;

    MemOverlay(Context base) {
        Context ctx = softwareRendering(base);
        wm = (WindowManager) base.getSystemService(Context.WINDOW_SERVICE);
        density = base.getResources().getDisplayMetrics().density;
        view = new DotView(ctx, Math.round(MemLogic.OVERLAY_DOT_DP * density));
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

    /** 視窗比綠點大，往外移半個差距，綠點的圓心就與以前（12 dp 視窗內縮 24 dp）相同。 */
    private void applyPosition() {
        int out = (view.size - view.greenPx) / 2;
        lp.x = dp(MemLogic.OVERLAY_INSET_DP + MemLogic.shiftDx(shiftIndex)) - out;
        lp.y = dp(MemLogic.OVERLAY_INSET_DP + MemLogic.shiftDy(shiftIndex)) - out;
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

    /** 自訂 View＋Canvas：固定大小，畫一個圓點；只在狀態改變時重畫。 */
    static final class DotView extends View {

        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        /** 綠點直徑（px）。 */
        final int greenPx;
        /** 視窗邊長（px）＝黃／紅圓點直徑。 */
        final int size;

        private int level = MemLogic.GREEN;

        DotView(Context c, int greenPx) {
            super(c);
            this.greenPx = greenPx;
            size = MemLogic.alertDotPx(greenPx);
        }

        void setLevel(int newLevel) {
            int lvl = newLevel == MemLogic.YELLOW || newLevel == MemLogic.RED ? newLevel : MemLogic.GREEN;
            if (lvl == level) return;
            level = lvl;
            invalidate();
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            Log.i(TAG, "記憶體浮窗已顯示（硬體加速=" + isHardwareAccelerated() + "）");
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            setMeasuredDimension(size, size);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float d = level == MemLogic.GREEN ? greenPx : size;
            fill.setColor(MemLogic.overlayDotColor(level));
            canvas.drawCircle(getWidth() / 2f, getHeight() / 2f, d / 2f, fill);
        }
    }
}
