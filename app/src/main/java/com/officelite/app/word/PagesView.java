package com.officelite.app.word;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** Shows the pages produced by PageRenderer on screen (Print layout). */
final class PagesView extends View {
    interface Decor {
        void draw(Canvas c, int pageNo);
    }

    private final PageRenderer renderer;
    private final int pageW, pageH;
    private final Decor decor;
    private float zoom = 1f; // 1 = page as wide as the screen
    private final Paint paper = new Paint(), shadow = new Paint();

    PagesView(Context ctx, PageRenderer r, int pageW, int pageH, Decor decor) {
        super(ctx);
        this.renderer = r;
        this.pageW = pageW;
        this.pageH = pageH;
        this.decor = decor;
        paper.setColor(0xFFFFFFFF);
        shadow.setColor(0x33000000);
        setClickable(true); // without this the view gets no more touch events after the first one, so pinch never worked
    }

    /** Told which page is on screen (1-based) whenever the view scrolls. */
    interface PageListener {
        void page(int current, int total);
    }

    PageListener pageListener;
    private final android.graphics.Rect visible = new android.graphics.Rect();
    // only the visible pages are drawn, so the view must draw again whenever it scrolls
    private final android.view.ViewTreeObserver.OnScrollChangedListener onScroll = () -> {
        invalidate();
        reportPage();
    };

    private void reportPage() {
        if (pageListener == null || !getLocalVisibleRect(visible)) return;
        float pad = 12 * getResources().getDisplayMetrics().density;
        int i = (int) ((visible.top + visible.height() / 3f) / (pageH * scale() + pad));
        pageListener.page(Math.max(1, Math.min(renderer.pageCount(), i + 1)), renderer.pageCount());
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnScrollChangedListener(onScroll);
    }

    @Override
    protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnScrollChangedListener(onScroll);
        super.onDetachedFromWindow();
    }

    private static float clampZoom(float z) {
        return Math.max(0.5f, Math.min(4f, z));
    }

    /** While the fingers move only the drawn picture is scaled (no redraw), so the pinch follows at once. */
    void preview(float f) {
        if (getScaleX() == 1f && getLocalVisibleRect(visible)) {
            setPivotX(visible.exactCenterX());
            setPivotY(visible.exactCenterY());
        }
        float s = clampZoom(zoom * f) / zoom;
        setScaleX(s);
        setScaleY(s);
    }

    /** Applies the zoom and keeps the same place of the document in the middle of the screen. */
    void zoomBy(float f) {
        setScaleX(1f);
        setScaleY(1f);
        float z = clampZoom(zoom * f);
        if (z == zoom) return;
        final boolean seen = getLocalVisibleRect(visible);
        final float fx = seen && getWidth() > 0 ? visible.exactCenterX() / getWidth() : 0.5f;
        final float fy = seen && getHeight() > 0 ? visible.exactCenterY() / getHeight() : 0f;
        final int halfW = visible.width() / 2, halfH = visible.height() / 2;
        zoom = z;
        requestLayout();
        invalidate();
        if (seen) {
            post(() -> {
                if (!(getParent() instanceof android.widget.HorizontalScrollView)) return;
                android.widget.HorizontalScrollView hs = (android.widget.HorizontalScrollView) getParent();
                hs.scrollTo(Math.round(fx * getWidth()) - halfW, 0);
                if (hs.getParent() instanceof android.widget.ScrollView) {
                    ((android.widget.ScrollView) hs.getParent()).scrollTo(0, Math.round(fy * getHeight()) - halfH);
                }
            });
        }
    }

    private float scale() {
        int screen = getResources().getDisplayMetrics().widthPixels;
        return (screen - 24 * getResources().getDisplayMetrics().density) / pageW * zoom;
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        float s = scale();
        float pad = 12 * getResources().getDisplayMetrics().density;
        int w = Math.round(pageW * s + 2 * pad);
        int h = Math.round(renderer.pageCount() * (pageH * s + pad) + pad);
        setMeasuredDimension(Math.max(w, MeasureSpec.getSize(wSpec) > 0 && MeasureSpec.getMode(wSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(wSpec) : w), h);
    }

    @Override
    protected void onDraw(Canvas c) {
        c.drawColor(0xFFC9CDD2);
        float s = scale();
        float pad = 12 * getResources().getDisplayMetrics().density;
        // the clip of a hardware canvas is the whole (very tall) view, so ask for the part on screen
        android.graphics.Rect clip = visible;
        if (!getLocalVisibleRect(clip)) return;
        for (int i = 0; i < renderer.pageCount(); i++) {
            float top = pad + i * (pageH * s + pad);
            if (top > clip.bottom || top + pageH * s < clip.top) continue;
            c.save();
            c.translate(pad, top);
            c.drawRect(3, 3, pageW * s + 3, pageH * s + 3, shadow);
            c.drawRect(0, 0, pageW * s, pageH * s, paper);
            c.scale(s, s);
            c.clipRect(0, 0, pageW, pageH);
            renderer.drawPage(c, i);
            if (decor != null) decor.draw(c, i + 1);
            c.restore();
        }
    }
}
