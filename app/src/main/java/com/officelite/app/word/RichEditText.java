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

    // ---- pages: the text is shown on separate sheets, like the page view ----

    /** Told which page is at the top part of the screen. */
    public interface PageListener {
        void page(int current, int total);
    }

    /** Draws header, footer and page number; the canvas is in points with the page's corner at (0, 0). */
    public interface PageDecor {
        void draw(android.graphics.Canvas c, int pageHeightPt, int pageNo);
    }

    /**
     * Extra height above the line that starts a page: the rest of the previous page, the grey space between
     * sheets and the margins. It is never copied or saved.
     */
    private static final class PageGap implements android.text.style.LineHeightSpan, android.text.style.UpdateLayout,
            android.text.NoCopySpan {
        final int extra, rest; // rest = unused space at the foot of the previous page

        PageGap(int extra, int rest) {
            this.extra = extra;
            this.rest = rest;
        }

        @Override
        public void chooseHeight(CharSequence text, int start, int end, int spanstartv, int v, android.graphics.Paint.FontMetricsInt fm) {
            // runs for every line of the paragraph: the other lines must get their own height back
            LineMetrics.begin(fm, start);
            if (start != ((android.text.Spanned) text).getSpanStart(this)) return;
            fm.ascent -= extra;
            fm.top -= extra;
            LineMetrics.end(fm);
        }
    }

    private static final int SHEET_SPACE_DP = 10;
    private PageListener pageListener;
    private PageDecor pageDecor;
    private float pageHeight; // pixels of text on one page; 0 = no pages
    private float pointPx = 1;
    private int marginTopPx, marginBottomPx;
    private int[] pageTops = {0}; // first line of each page
    private android.text.Layout pagedLayout;
    private int pagedLines = -1, pagedHeight, shownPage, shownTotal;
    private boolean pagingPosted;
    private final Runnable paginate = this::paginate;

    public void setPageListener(PageListener l) {
        pageListener = l;
    }

    public void setPageDecor(PageDecor d) {
        pageDecor = d;
    }

    /** textPx: height of one page's text; pxPerPoint: how margins, header and footer are scaled. */
    public void setPages(float textPx, int marginTop, int marginBottom, float pxPerPoint) {
        pageHeight = textPx;
        marginTopPx = marginTop;
        marginBottomPx = marginBottom;
        pointPx = pxPerPoint;
        pagedLayout = null;
        invalidate();
    }

    private void schedulePaging() {
        android.text.Layout l = getLayout();
        if (l == null || pageHeight <= 0 || pagingPosted) return;
        if (l == pagedLayout && l.getLineCount() == pagedLines && l.getHeight() == pagedHeight) return;
        pagingPosted = true;
        // at once for a newly shown text, after a pause while typing in a long one
        postDelayed(paginate, l != pagedLayout || length() < 8000 ? 30 : 900);
    }

    /** Decides where pages start and moves only the gaps that changed (each one lays out just its paragraph). */
    private void paginate() {
        pagingPosted = false;
        android.text.Layout l = getLayout();
        android.text.Editable ed = getText();
        if (l == null || ed == null || pageHeight <= 0) return;
        PageGap[] old = ed.getSpans(0, ed.length(), PageGap.class);
        java.util.HashMap<Integer, PageGap> at = new java.util.HashMap<>();
        for (PageGap g : old) {
            int st = ed.getSpanStart(g);
            if (at.containsKey(st)) ed.removeSpan(g);
            else at.put(st, g);
        }
        int space = Math.round(SHEET_SPACE_DP * getResources().getDisplayMetrics().density);
        java.util.LinkedHashMap<Integer, int[]> want = new java.util.LinkedHashMap<>();
        want.put(0, new int[]{marginTopPx, 0}); // the top margin of the first page
        float used = 0;
        boolean broken = false;
        for (int i = 0; i < l.getLineCount(); i++) {
            int start = l.getLineStart(i);
            PageGap g = at.get(start);
            float h = l.getLineBottom(i) - l.getLineTop(i) - (g != null ? g.extra : 0);
            if (i > 0 && (broken || used + h > pageHeight && used > 0) && start < ed.length()) {
                int rest = Math.max(0, Math.round(pageHeight - used));
                want.put(start, new int[]{rest + marginBottomPx + space + marginTopPx, rest});
                used = 0;
            }
            used += h;
            broken = start < ed.length() && ed.charAt(start) == '\f';
        }
        for (java.util.Map.Entry<Integer, PageGap> e : at.entrySet()) {
            int[] w = want.get(e.getKey());
            if (w != null && Math.abs(w[0] - e.getValue().extra) <= 1) want.remove(e.getKey());
            else ed.removeSpan(e.getValue());
        }
        int end = ed.length();
        for (java.util.Map.Entry<Integer, int[]> e : want.entrySet()) {
            ed.setSpan(new PageGap(e.getValue()[0], e.getValue()[1]), e.getKey(), Math.min(end, e.getKey() + 1),
                    android.text.Spanned.SPAN_INCLUSIVE_EXCLUSIVE);
        }
        pagedLayout = getLayout();
        if (pagedLayout == null) return;
        pagedLines = pagedLayout.getLineCount();
        pagedHeight = pagedLayout.getHeight();
        PageGap[] now = ed.getSpans(0, ed.length(), PageGap.class);
        int[] tops = new int[now.length];
        for (int i = 0; i < now.length; i++) tops[i] = pagedLayout.getLineForOffset(ed.getSpanStart(now[i]));
        java.util.Arrays.sort(tops);
        pageTops = tops.length == 0 ? new int[]{0} : tops;
        invalidate();
    }

    /** Paints the space between sheets over whatever is there (the cursor is as tall as the first line's space). */
    private void drawPageMarks(android.graphics.Canvas c) {
        android.text.Layout l = getLayout();
        if (l == null || pageHeight <= 0) return;
        schedulePaging();
        android.text.Editable ed = getText();
        int space = Math.round(SHEET_SPACE_DP * getResources().getDisplayMetrics().density);
        int paper = getBackground() instanceof android.graphics.drawable.ColorDrawable
                ? ((android.graphics.drawable.ColorDrawable) getBackground()).getColor() : 0xFFFFFFFF;
        int pageHeightPt = Math.round((marginTopPx + marginBottomPx + pageHeight) / pointPx);
        int pad = getCompoundPaddingTop();
        float left = getScrollX(), right = left + getWidth(), from = getScrollY(), to = from + getHeight();
        android.graphics.Paint fill = new android.graphics.Paint();
        int line = l.getLineForVertical(Math.max(0, getScrollY() + getHeight() / 3 - pad));
        int page = java.util.Arrays.binarySearch(pageTops, line);
        page = page >= 0 ? page + 1 : -page - 1;
        PageGap[] gaps = ed.getSpans(0, ed.length(), PageGap.class);
        // all the paper first, then headers and footers, so that one sheet never paints over another's footer
        for (PageGap g : gaps) {
            int ln = l.getLineForOffset(ed.getSpanStart(g));
            float y = pad + l.getLineTop(ln);
            if (ln == 0 || y > to || y + g.extra < from) continue;
            float grey = y + g.rest + marginBottomPx;
            fill.setColor(paper);
            c.drawRect(left, y, right, grey, fill);
            c.drawRect(left, grey + space, right, y + g.extra, fill);
            fill.setColor(0xFFC9CDD2);
            c.drawRect(left, grey, right, grey + space, fill);
        }
        if (pageDecor != null) {
            for (PageGap g : gaps) {
                int ln = l.getLineForOffset(ed.getSpanStart(g));
                int no = java.util.Arrays.binarySearch(pageTops, ln) + 1;
                float top = pad + l.getLineTop(ln) + g.extra - marginTopPx;
                if (no <= 0 || top > to || top + pageHeightPt * pointPx < from) continue;
                c.save();
                c.translate(0, top);
                c.scale(pointPx, pointPx);
                pageDecor.draw(c, pageHeightPt, no);
                c.restore();
            }
        }
        if (pageListener != null && (page != shownPage || pageTops.length != shownTotal)) {
            shownPage = page;
            shownTotal = pageTops.length;
            final int p = Math.max(1, page), n = pageTops.length;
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
