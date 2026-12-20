package com.mattpocock.avd.tvreceiver;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.util.TypedValue;
import android.view.View;

/**
 * 等待畫面「最近 60 分鐘」的可用記憶體折線圖（OpenSpec tv-memory-panel D4）。
 *
 * X 軸最近 60 分鐘（右端是現在，不足 60 筆左邊留空），Y 軸 0～總記憶體；500 MB 與 300 MB 兩條虛線。
 * 每一段線與點依該分鐘的狀態上色。不做動畫、不接受觸控與焦點；Paint 與陣列都預先配置，onDraw 不配置物件。
 */
final class MemChartView extends View {

    static final int MINUTES = 60;

    private static final int COLOR_GREEN = 0xFF22C55E;
    private static final int COLOR_YELLOW = 0xFFFACC15;
    private static final int COLOR_RED = 0xFFEF4444;
    private static final int COLOR_GUIDE = 0xFF475569;
    private static final int COLOR_LABEL = 0xFF64748B;

    private final long[] minutes = new long[MINUTES];
    private final int[] avail = new int[MINUTES];
    private final byte[] levels = new byte[MINUTES];
    private int count;
    private int totalMb;
    private long nowMinute;

    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guide = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint frame = new Paint();
    private final float density;
    private final int maxWidth;
    private final int height;
    private final float labelWidth;

    MemChartView(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        maxWidth = Math.round(560 * density);
        height = Math.round(56 * density);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(2 * density);
        line.setStrokeCap(Paint.Cap.ROUND);
        dot.setStyle(Paint.Style.FILL);
        guide.setStyle(Paint.Style.STROKE);
        guide.setStrokeWidth(density);
        guide.setColor(COLOR_GUIDE);
        guide.setPathEffect(new DashPathEffect(new float[]{4 * density, 4 * density}, 0));
        label.setColor(COLOR_LABEL);
        label.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11, c.getResources().getDisplayMetrics()));
        labelWidth = label.measureText("500") + 4 * density;
        frame.setStyle(Paint.Style.STROKE);
        frame.setStrokeWidth(density);
        frame.setColor(COLOR_GUIDE);
        setFocusable(false);
        setClickable(false);
    }

    /** 從監控的紀錄更新（主執行緒）；totalMb 是 Y 軸上限。 */
    void update(MemMonitor monitor, int totalMb) {
        count = monitor == null ? 0 : monitor.copyHistory(MINUTES, minutes, avail, levels);
        this.totalMb = totalMb;
        nowMinute = System.currentTimeMillis() / 60_000;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = maxWidth;
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            w = Math.min(w, MeasureSpec.getSize(widthMeasureSpec));
        }
        setMeasuredDimension(w, height);
    }

    private static int colorOf(int level) {
        if (level == MemLogic.RED) return COLOR_RED;
        if (level == MemLogic.YELLOW) return COLOR_YELLOW;
        return COLOR_GREEN;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float left = labelWidth;
        float right = getWidth() - 3 * density;
        float top = 3 * density;
        float bottom = getHeight() - 3 * density;
        canvas.drawRect(left, top, right, bottom, frame);
        if (totalMb <= 0) return;
        float h = bottom - top;
        // 門檻虛線與標示
        float y500 = bottom - h * MemLogic.YELLOW_BELOW_MB / totalMb;
        float y300 = bottom - h * MemLogic.RED_BELOW_MB / totalMb;
        canvas.drawLine(left, y500, right, y500, guide);
        canvas.drawLine(left, y300, right, y300, guide);
        canvas.drawText("500", 0, y500 - label.ascent() / 2, label);
        canvas.drawText("300", 0, y300 - label.ascent() / 2, label);
        if (count == 0) return;
        float span = right - left;
        long first = nowMinute - (MINUTES - 1);
        float prevX = 0, prevY = 0;
        for (int i = 0; i < count; i++) {
            float x = left + span * (minutes[i] - first) / (MINUTES - 1);
            float y = bottom - h * Math.min(avail[i], totalMb) / totalMb;
            int color = colorOf(levels[i]);
            if (i > 0) {
                line.setColor(color);
                canvas.drawLine(prevX, prevY, x, y, line);
            }
            dot.setColor(color);
            canvas.drawCircle(x, y, 2 * density, dot);
            prevX = x;
            prevY = y;
        }
    }
}
