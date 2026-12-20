package com.officelite.app.sheet;

import android.content.Context;
import android.graphics.Canvas;
import android.view.MotionEvent;
import android.view.View;

import java.util.List;

/** View around ChartPainter: the chart dialog. Tap a category to read its values. */
public final class PivotChartView extends View {
    public static final int COLUMN = ChartPainter.COLUMN, STACKED = ChartPainter.STACKED, BAR = ChartPainter.BAR,
            LINE = ChartPainter.LINE, PIE = ChartPainter.PIE;
    public static final String[] TYPE_NAMES = ChartPainter.TYPE_NAMES;

    private final ChartPainter painter;
    private final float density;

    public PivotChartView(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        painter = new ChartPainter(density);
        setBackgroundColor(0xFFFFFFFF);
    }

    public void setData(String title, List<String> categories, List<String> seriesNames, List<double[]> values) {
        painter.setData(title, categories, seriesNames, values);
        invalidate();
    }

    public void setType(int t) {
        painter.setType(t);
        invalidate();
    }

    @Override
    protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        int height = MeasureSpec.getMode(h) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(h) : Math.round(330 * density);
        setMeasuredDimension(width, height);
    }

    @Override
    protected void onDraw(Canvas c) {
        painter.draw(c, getWidth(), getHeight());
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getAction() != MotionEvent.ACTION_UP) return true;
        int pick = painter.hit(e.getX(), e.getY());
        painter.setSelected(pick == painter.selected() ? -1 : pick);
        invalidate();
        performClick();
        return true;
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
