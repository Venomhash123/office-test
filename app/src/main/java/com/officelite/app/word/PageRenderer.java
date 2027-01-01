package com.officelite.app.word;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Build;
import android.text.Layout;
import android.text.Spanned;
import android.text.SpannableStringBuilder;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.TabStopSpan;

import com.officelite.app.core.DocModel;

import java.util.ArrayList;
import java.util.List;

/**
 * Print layout: lays the document out page by page, paragraph by paragraph, in points.
 * Unlike the editor it honours right indents, columns, page size and margins, line numbers,
 * justified paragraphs (Android 8+) and pictures that float left or right with text wrapped beside them.
 * Used for the Print layout view and for PDF export, so both look the same.
 */
final class PageRenderer {
    private static final int GAP = 18;
    private static final int FLOAT_PAD = 8;

    private static final class Block {
        StaticLayout layout;
        int firstLine, endLine, page;
        float x, y, w, h, top;
        int firstNumber; // line number of firstLine (0 = none)
        int src = -1; // offset in the source text where the paragraph starts
    }

    private final List<Block> blocks = new ArrayList<>();
    private final DocModel pg;
    private final int colW;
    private int pages = 1;
    private final TextPaint numPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    PageRenderer(Spanned source, DocModel pg) {
        this.pg = pg;
        int cols = Math.max(1, pg.columns);
        int fullW = pg.pageW - pg.marginLeft - pg.marginRight;
        colW = Math.max(60, (fullW - GAP * (cols - 1)) / cols);
        numPaint.setColor(0xFF888888);
        numPaint.setTextSize(7);
        numPaint.setTextAlign(Paint.Align.RIGHT);
        ParaSpans.unit = 1f;
        ParaSpans.maxWidth = colW;
        try {
            layoutAll(source);
        } finally {
            ParaSpans.unit = Float.NaN;
            ParaSpans.maxWidth = Float.NaN;
        }
    }

    /** Page (1-based) on which the paragraph starting at this offset of the source text begins. */
    int pageOf(int paraStart) {
        for (Block b : blocks) if (b.src == paraStart) return b.page + 1;
        return 1;
    }

    int pageCount() {
        return pages;
    }

    private void layoutAll(Spanned source) {
        SpannableStringBuilder text = new SpannableStringBuilder(source);
        // editor sizes are in dp (pt * SCALE); the page is in points
        for (AbsoluteSizeSpan s : text.getSpans(0, text.length(), AbsoluteSizeSpan.class)) {
            int st = text.getSpanStart(s), en = text.getSpanEnd(s), fl = text.getSpanFlags(s);
            int pt = Math.round(s.getSize() / DocBridge.SCALE);
            text.removeSpan(s);
            text.setSpan(new AbsoluteSizeSpan(pt, false), st, en, fl);
        }
        for (ParaSpans.Row row : text.getSpans(0, text.length(), ParaSpans.Row.class)) {
            int rs = text.getSpanStart(row), re = text.getSpanEnd(row);
            for (TabStopSpan t : text.getSpans(rs, re, TabStopSpan.class)) text.removeSpan(t);
            for (int c = 1; c < row.widths.length; c++) text.setSpan(new TabStopSpan.Standard(Math.round(row.stop(c))), rs, re, Spanned.SPAN_PARAGRAPH);
        }
        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.BLACK);
        paint.setTextSize(DocBridge.DEFAULT_PT);

        final int nCols = Math.max(1, pg.columns);
        final float contentH = Math.max(60, pg.pageH - pg.marginTop - pg.marginBottom);
        int page = 0, col = 0;
        float y = 0;
        boolean anyOnPage = false;
        // active float: side 0 none, 1 left, 2 right
        int fSide = 0;
        float fBottom = 0, fW = 0;
        int number = 0;

        int ps = 0, len = text.length();
        while (true) {
            int nl = -1;
            for (int i = ps; i < len; i++) {
                if (text.charAt(i) == '\n') {
                    nl = i;
                    break;
                }
            }
            int pe = nl < 0 ? len : nl;
            SpannableStringBuilder slice = new SpannableStringBuilder(text, ps, pe);
            // page break paragraph
            if (slice.length() == 1 && slice.charAt(0) == '\f') {
                if (anyOnPage || y > 0) {
                    page++;
                }
                col = 0;
                y = 0;
                anyOnPage = false;
                fSide = 0;
            } else {
                ParaSpans.Img[] imgs = slice.length() == 1 && slice.charAt(0) == '\uFFFC' ? slice.getSpans(0, 1, ParaSpans.Img.class) : new ParaSpans.Img[0];
                if (imgs.length > 0 && imgs[0].floatSide != 0) {
                    ParaSpans.Img im = imgs[0];
                    float w = Math.min(im.wPt, colW * 0.5f), h = im.hPt * (w / im.wPt);
                    if (y + h > contentH && y > 0) {
                        col++;
                        if (col >= nCols) {
                            col = 0;
                            page++;
                        }
                        y = 0;
                        anyOnPage = false;
                    }
                    Block b = new Block();
                    b.src = ps;
                    b.layout = build(slice, paint, (int) Math.ceil(w) + 4, false);
                    b.firstLine = 0;
                    b.endLine = b.layout.getLineCount();
                    b.page = page;
                    b.x = col * (colW + GAP) + (im.floatSide == 2 ? colW - w : 0);
                    b.y = y;
                    b.w = w + 4;
                    b.h = Math.max(h, b.layout.getHeight());
                    b.top = 0;
                    blocks.add(b);
                    anyOnPage = true;
                    fSide = im.floatSide;
                    fW = w;
                    fBottom = y + h + FLOAT_PAD;
                } else {
                    int right = 0;
                    for (ParaSpans.RightIndent r : slice.getSpans(0, slice.length(), ParaSpans.RightIndent.class)) right = r.pt;
                    boolean isRow = slice.getSpans(0, Math.min(1, slice.length()), ParaSpans.Row.class).length > 0;
                    boolean justify = slice.getSpans(0, slice.length(), ParaSpans.Justify.class).length > 0;
                    int line = 0;
                    StaticLayout layout = null;
                    float offX = 0;
                    int layoutFor = -1; // float state the layout was built for
                    while (true) {
                        boolean wrap = fSide != 0 && !isRow && y < fBottom;
                        int state = wrap ? fSide : 0;
                        if (layout == null || state != layoutFor) {
                            float avail = colW - right - (wrap ? fW + FLOAT_PAD : 0);
                            offX = wrap && fSide == 1 ? fW + FLOAT_PAD : 0;
                            layout = build(slice, paint, Math.max(40, Math.round(avail)), justify);
                            layoutFor = state;
                            line = Math.min(line, layout.getLineCount());
                        }
                        int count = layout.getLineCount();
                        if (line >= count) break;
                        float top = layout.getLineTop(line);
                        int end = line;
                        float avail = contentH - y;
                        while (end < count && layout.getLineBottom(end) - top <= avail) end++;
                        if (end == line) {
                            if (y > 0) {
                                col++;
                                if (col >= nCols) {
                                    col = 0;
                                    page++;
                                }
                                y = 0;
                                anyOnPage = false;
                                fSide = 0;
                                continue;
                            }
                            end = line + 1;
                        }
                        Block b = new Block();
                        b.src = ps;
                        b.layout = layout;
                        b.firstLine = line;
                        b.endLine = end;
                        b.page = page;
                        b.x = col * (colW + GAP) + offX;
                        b.y = y;
                        b.w = layout.getWidth();
                        b.h = layout.getLineBottom(end - 1) - top;
                        b.top = top;
                        b.firstNumber = number + 1;
                        number += end - line;
                        blocks.add(b);
                        anyOnPage = true;
                        y += b.h;
                        line = end;
                        if (line < count) {
                            col++;
                            if (col >= nCols) {
                                col = 0;
                                page++;
                            }
                            y = 0;
                            anyOnPage = false;
                            fSide = 0;
                        }
                    }
                }
            }
            if (nl < 0) break;
            ps = nl + 1;
        }
        pages = page + 1;
    }

    private StaticLayout build(CharSequence s, TextPaint paint, int width, boolean justify) {
        StaticLayout.Builder b = StaticLayout.Builder.obtain(s, 0, s.length(), paint, width)
                .setHyphenationFrequency(pg.hyphenate ? Layout.HYPHENATION_FREQUENCY_NORMAL : Layout.HYPHENATION_FREQUENCY_NONE);
        if (justify && Build.VERSION.SDK_INT >= 26) b.setJustificationMode(1);
        return b.build();
    }

    /** Draws one page's text (without header and footer) in page points, origin at the page's top-left corner. */
    void drawPage(Canvas c, int index) {
        ParaSpans.unit = 1f;
        ParaSpans.maxWidth = colW;
        try {
            drawBackground(c);
            for (Block b : blocks) {
                if (b.page != index) continue;
                float ox = pg.marginLeft + b.x, oy = pg.marginTop + b.y;
                c.save();
                c.translate(ox, oy);
                c.clipRect(0, 0, b.w, b.h + 1);
                c.translate(0, -b.top);
                b.layout.draw(c);
                c.restore();
                if (pg.lineNumbers && b.firstNumber > 0) {
                    for (int l = b.firstLine; l < b.endLine; l++) {
                        c.drawText(String.valueOf(b.firstNumber + l - b.firstLine), ox - 6, oy + b.layout.getLineBaseline(l) - b.top, numPaint);
                    }
                }
            }
        } finally {
            ParaSpans.unit = Float.NaN;
            ParaSpans.maxWidth = Float.NaN;
        }
    }

    /** Page colour, watermark and page border (Design tab), drawn before the text. */
    private void drawBackground(Canvas c) {
        if (pg.pageColor != 0) {
            Paint f = new Paint();
            f.setColor(0xFF000000 | pg.pageColor);
            c.drawRect(0, 0, pg.pageW, pg.pageH, f);
        }
        if (pg.watermark != null && !pg.watermark.isEmpty()) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(0x40808080);
            p.setTextAlign(Paint.Align.CENTER);
            p.setFakeBoldText(true);
            p.setTextSize(100f);
            float tw = p.measureText(pg.watermark);
            float diag = (float) Math.sqrt((double) pg.pageW * pg.pageW + (double) pg.pageH * pg.pageH);
            p.setTextSize(Math.max(20f, 100f * Math.min(1f, diag * 0.7f / Math.max(1f, tw))));
            c.save();
            c.rotate(-45, pg.pageW / 2f, pg.pageH / 2f);
            c.drawText(pg.watermark, pg.pageW / 2f, pg.pageH / 2f + p.getTextSize() / 3, p);
            c.restore();
        }
        if (pg.pageBorder > 0) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE);
            p.setColor(0xFF000000 | pg.borderColor);
            p.setStrokeWidth(pg.pageBorder == 3 ? 2.25f : 1f);
            if (pg.pageBorder == 4) p.setPathEffect(new android.graphics.DashPathEffect(new float[]{6, 4}, 0));
            if (pg.pageBorder == 5) p.setPathEffect(new android.graphics.DashPathEffect(new float[]{1.5f, 3f}, 0));
            c.drawRect(24, 24, pg.pageW - 24, pg.pageH - 24, p);
            if (pg.pageBorder == 2) c.drawRect(28, 28, pg.pageW - 28, pg.pageH - 28, p);
        }
    }
}
