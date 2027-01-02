package com.officelite.app.word;

import android.content.Context;
import android.util.AttributeSet;

import androidx.appcompat.widget.AppCompatEditText;

/** EditText that reports selection changes so the ribbon can show the font and size at the cursor. */
public class RichEditText extends AppCompatEditText {

    public interface SelectionListener {
        void onSelectionChanged(int start, int end);
    }

    private SelectionListener selectionListener;

    /** Show/Hide paragraph marks. */
    public boolean showMarks;
    /** Line numbers in the left margin (Layout > Line numbers). */
    public boolean showLineNumbers;
    /** Page background extras (Design tab): watermark text and page border, drawn lightly in the editor. */
    public String watermark;
    public int borderStyle, borderColor;
    private final android.graphics.Paint markPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

    public RichEditText(Context context) {
        super(context);
    }

    public RichEditText(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public RichEditText(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    // ---- fling: an EditText only follows the finger, it never keeps gliding after a quick swipe ----
    private android.widget.OverScroller flinger;
    private android.view.VelocityTracker velocity;
    private int downScrollY;
    private boolean twoFingers;

    @Override
    public boolean onTouchEvent(android.view.MotionEvent e) {
        int action = e.getActionMasked();
        if (action == android.view.MotionEvent.ACTION_DOWN) {
            if (flinger != null) flinger.forceFinished(true); // a touch stops the gliding
            if (velocity == null) velocity = android.view.VelocityTracker.obtain();
            velocity.clear();
            downScrollY = getScrollY();
            twoFingers = false;
        } else if (action == android.view.MotionEvent.ACTION_POINTER_DOWN) {
            twoFingers = true;
        }
        if (velocity != null) velocity.addMovement(e);
        boolean used = super.onTouchEvent(e);
        if (action == android.view.MotionEvent.ACTION_UP && velocity != null && !twoFingers && getScrollY() != downScrollY && getLayout() != null) {
            android.view.ViewConfiguration cfg = android.view.ViewConfiguration.get(getContext());
            velocity.computeCurrentVelocity(1000, cfg.getScaledMaximumFlingVelocity());
            float vy = velocity.getYVelocity();
            int max = getLayout().getHeight() + getCompoundPaddingTop() + getCompoundPaddingBottom() - getHeight();
            if (Math.abs(vy) > cfg.getScaledMinimumFlingVelocity() && max > 0) {
                if (flinger == null) flinger = new android.widget.OverScroller(getContext());
                flinger.fling(getScrollX(), getScrollY(), 0, (int) (-vy * 1.5f), getScrollX(), getScrollX(), 0, max);
                postInvalidateOnAnimation();
            }
        }
        return used;
    }

    @Override
    public void computeScroll() {
        if (flinger != null && flinger.computeScrollOffset()) {
            scrollTo(getScrollX(), flinger.getCurrY());
            postInvalidateOnAnimation();
        } else {
            super.computeScroll();
        }
    }

    // ---- pages ----

    /** Told which page is at the top part of the screen. */
    public interface PageListener {
        void page(int current, int total);
    }

    private PageListener pageListener;
    private float pageHeight; // pixels of text on one page; 0 = no page marks
    private int[] pageStarts = {0}; // first line of each page
    private android.text.Layout pagedLayout;
    private int pagedLines, pagedHeight, shownPage, shownTotal;

    public void setPageListener(PageListener l) {
        pageListener = l;
    }

    public void setPageHeight(float px) {
        if (px == pageHeight) return;
        pageHeight = px;
        pagedLayout = null;
        invalidate();
    }

    /** Which lines start a new page: whatever no longer fits, and the line after a page break. */
    private int[] pages() {
        android.text.Layout l = getLayout();
        if (l == null || pageHeight <= 0) return new int[]{0};
        if (l == pagedLayout && l.getLineCount() == pagedLines && l.getHeight() == pagedHeight) return pageStarts;
        CharSequence t = getText();
        java.util.ArrayList<Integer> starts = new java.util.ArrayList<>();
        starts.add(0);
        int top = 0, first = 0;
        boolean broken = false;
        for (int i = 0; i < l.getLineCount(); i++) {
            if (i > first && (broken || l.getLineBottom(i) - top > pageHeight)) {
                starts.add(i);
                first = i;
                top = l.getLineTop(i);
            }
            int at = l.getLineStart(i);
            broken = at < t.length() && t.charAt(at) == '\f';
        }
        pageStarts = new int[starts.size()];
        for (int i = 0; i < pageStarts.length; i++) pageStarts[i] = starts.get(i);
        pagedLayout = l;
        pagedLines = l.getLineCount();
        pagedHeight = l.getHeight();
        return pageStarts;
    }

    private void drawPageMarks(android.graphics.Canvas c) {
        android.text.Layout l = getLayout();
        if (l == null || pageHeight <= 0) return;
        int[] starts = pages();
        float d = getResources().getDisplayMetrics().density;
        int top = getCompoundPaddingTop();
        markPaint.setTextSize(10 * d);
        markPaint.setStrokeWidth(d);
        markPaint.setColor(0xFF8A96A8);
        for (int i = 1; i < starts.length; i++) {
            float y = top + l.getLineTop(starts[i]);
            if (y < getScrollY() - 20 * d || y > getScrollY() + getHeight() + 20 * d) continue;
            c.drawLine(getScrollX(), y, getScrollX() + getWidth(), y, markPaint);
            String label = "page " + (i + 1);
            c.drawText(label, getScrollX() + getWidth() - markPaint.measureText(label) - 4 * d, y - 2 * d, markPaint);
        }
        // the status line follows the page a third of the way down the screen
        int line = l.getLineForVertical(getScrollY() + getHeight() / 3);
        int page = java.util.Arrays.binarySearch(starts, line);
        page = page >= 0 ? page + 1 : -page - 1;
        if (pageListener != null && (page != shownPage || starts.length != shownTotal)) {
            shownPage = page;
            shownTotal = starts.length;
            final int p = page, n = starts.length;
            post(() -> pageListener.page(p, n));
        }
    }

    public void setSelectionListener(SelectionListener l) {
        selectionListener = l;
    }

    @Override
    protected void onSelectionChanged(int selStart, int selEnd) {
        super.onSelectionChanged(selStart, selEnd);
        if (selectionListener != null) selectionListener.onSelectionChanged(selStart, selEnd);
    }

    @Override
    protected void onDraw(android.graphics.Canvas c) {
        drawBackdrop(c);
        super.onDraw(c);
        drawUnderlines(c);
        drawLineNumbers(c);
        drawPageMarks(c);
        if (!showMarks || getLayout() == null) return;
        android.text.Layout l = getLayout();
        CharSequence t = getText();
        markPaint.setColor(0xFF7A8CA5);
        markPaint.setTextSize(getTextSize());
        for (int i = 0; i < l.getLineCount(); i++) {
            int end = l.getLineEnd(i);
            boolean paraEnd = end >= t.length() || (end > 0 && t.charAt(end - 1) == '\n');
            float x = getCompoundPaddingLeft() + l.getLineRight(i) + 2;
            float y = getCompoundPaddingTop() + l.getLineBaseline(i);
            if (paraEnd) c.drawText("\u00B6", x, y, markPaint);
            for (int k = l.getLineStart(i); k < end && k < t.length(); k++) {
                if (t.charAt(k) == '\t') c.drawText("\u2192", getCompoundPaddingLeft() + l.getPrimaryHorizontal(k), y, markPaint);
            }
        }
    }

    private void drawBackdrop(android.graphics.Canvas c) {
        float w = getWidth(), h = getHeight();
        float sx = getScrollX(), sy = getScrollY();
        if (watermark != null && !watermark.isEmpty()) {
            android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            p.setColor(0x33808080);
            p.setTextAlign(android.graphics.Paint.Align.CENTER);
            p.setFakeBoldText(true);
            p.setTextSize(100f);
            float tw = p.measureText(watermark);
            p.setTextSize(Math.max(20f, 100f * Math.min(1f, w * 0.85f / Math.max(1f, tw))));
            c.save();
            c.rotate(-35, sx + w / 2, sy + h / 2);
            c.drawText(watermark, sx + w / 2, sy + h / 2 + p.getTextSize() / 3, p);
            c.restore();
        }
        if (borderStyle > 0) {
            android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setColor(borderColor);
            float d = getResources().getDisplayMetrics().density;
            p.setStrokeWidth((borderStyle == 3 ? 3f : 1.2f) * d);
            if (borderStyle == 4) p.setPathEffect(new android.graphics.DashPathEffect(new float[]{8 * d, 5 * d}, 0));
            if (borderStyle == 5) p.setPathEffect(new android.graphics.DashPathEffect(new float[]{2 * d, 4 * d}, 0));
            float m = 4 * d;
            c.drawRect(sx + m, sy + m, sx + w - m, sy + h - m, p);
            if (borderStyle == 2) c.drawRect(sx + m + 4 * d, sy + m + 4 * d, sx + w - m - 4 * d, sy + h - m - 4 * d, p);
        }
    }

    private void drawLineNumbers(android.graphics.Canvas c) {
        android.text.Layout l = getLayout();
        if (!showLineNumbers || l == null) return;
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFF9AA0A6);
        p.setTextSize(getTextSize() * 0.6f);
        p.setTextAlign(android.graphics.Paint.Align.RIGHT);
        android.graphics.Rect clip = new android.graphics.Rect();
        if (!c.getClipBounds(clip)) return;
        int top = getCompoundPaddingTop();
        int first = l.getLineForVertical(Math.max(0, clip.top - top)), last = Math.min(l.getLineCount() - 1, l.getLineForVertical(Math.max(0, clip.bottom - top)));
        float x = getScrollX() + getCompoundPaddingLeft() - 4;
        for (int i = first; i <= last; i++) c.drawText(String.valueOf(i + 1), x, top + l.getLineBaseline(i), p);
    }

    /** Draws double, dotted, dashed, wavy and thick underlines (Android's own underline is single only). */
    private void drawUnderlines(android.graphics.Canvas c) {
        android.text.Layout l = getLayout();
        CharSequence t = getText();
        if (l == null || !(t instanceof android.text.Spanned)) return;
        android.text.Spanned sp = (android.text.Spanned) t;
        android.graphics.Rect clip = new android.graphics.Rect();
        if (!c.getClipBounds(clip)) return;
        int top = getCompoundPaddingTop(), left = getCompoundPaddingLeft();
        int firstLine = l.getLineForVertical(Math.max(0, clip.top - top));
        int lastLine = l.getLineForVertical(Math.max(0, clip.bottom - top));
        int from = l.getLineStart(firstLine), to = l.getLineEnd(lastLine);
        ParaSpans.UlKind[] spans = sp.getSpans(from, to, ParaSpans.UlKind.class);
        if (spans.length == 0) return;
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setStyle(android.graphics.Paint.Style.STROKE);
        float unit = getTextSize() / 15f;
        for (ParaSpans.UlKind u : spans) {
            int a = Math.max(from, sp.getSpanStart(u)), b = Math.min(to, sp.getSpanEnd(u));
            int color = getCurrentTextColor();
            for (android.text.style.ForegroundColorSpan f : sp.getSpans(a, Math.max(a + 1, b), android.text.style.ForegroundColorSpan.class)) {
                if (sp.getSpanStart(f) <= a && sp.getSpanEnd(f) > a) color = f.getForegroundColor();
            }
            p.setColor(color);
            for (int line = l.getLineForOffset(a); line <= l.getLineForOffset(Math.max(a, b - (b > a && t.charAt(b - 1) == '\n' ? 1 : 0))) && line <= lastLine; line++) {
                int ls = Math.max(a, l.getLineStart(line));
                int le = Math.min(b, l.getLineEnd(line));
                if (le > ls && t.charAt(le - 1) == '\n') le--;
                if (le <= ls) continue;
                float x1 = left + l.getPrimaryHorizontal(ls);
                float x2 = left + (le >= l.getLineEnd(line) - 1 ? l.getLineRight(line) : l.getPrimaryHorizontal(le));
                if (x2 < x1) {
                    float tmp = x1;
                    x1 = x2;
                    x2 = tmp;
                }
                float y = top + l.getLineBaseline(line) + 2.5f * unit;
                p.setPathEffect(null);
                p.setStrokeWidth(Math.max(1f, 1f * unit));
                switch (u.kind) {
                    case 1:
                        c.drawLine(x1, y - unit, x2, y - unit, p);
                        c.drawLine(x1, y + 1.5f * unit, x2, y + 1.5f * unit, p);
                        break;
                    case 2:
                        p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                        p.setStrokeWidth(Math.max(1.5f, 1.4f * unit));
                        p.setPathEffect(new android.graphics.DashPathEffect(new float[]{0.1f, 3.5f * unit}, 0));
                        c.drawLine(x1, y, x2, y, p);
                        break;
                    case 3:
                        p.setPathEffect(new android.graphics.DashPathEffect(new float[]{5f * unit, 3f * unit}, 0));
                        c.drawLine(x1, y, x2, y, p);
                        break;
                    case 4: {
                        android.graphics.Path w = new android.graphics.Path();
                        float step = 3f * unit;
                        w.moveTo(x1, y);
                        boolean up = true;
                        for (float x = x1 + step; x <= x2 + step; x += step) {
                            w.lineTo(Math.min(x, x2), y + (up ? -1.5f : 1.5f) * unit);
                            up = !up;
                        }
                        c.drawPath(w, p);
                        break;
                    }
                    default:
                        p.setStrokeWidth(Math.max(2f, 2.2f * unit));
                        c.drawLine(x1, y, x2, y, p);
                }
            }
        }
    }
}
