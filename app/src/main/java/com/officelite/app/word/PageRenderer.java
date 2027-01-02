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
        ParaSpans.maxHeight = Math.max(60, pg.pageH - pg.marginTop - pg.marginBottom - 4);
        try {
            collectNotes(source);
            for (int pass = 0; pass < 3; pass++) {
                blocks.clear();
                layoutAll(source);
                if (!computeReserve(source)) break;
            }
        } finally {
            ParaSpans.unit = Float.NaN;
            ParaSpans.maxWidth = Float.NaN;
            ParaSpans.maxHeight = Float.NaN;
        }
    }

    /** Offset in the source text of the first paragraph that starts on this page (1-based). */
    int offsetOfPage(int page) {
        int off = 0;
        for (Block b : blocks) {
            if (b.src >= 0) off = b.src;
            if (b.page >= page - 1) break;
        }
        return off;
    }

    /** Page (1-based) on which the paragraph starting at this offset of the source text begins. */
    int pageOf(int paraStart) {
        for (Block b : blocks) if (b.src == paraStart) return b.page + 1;
        return 1;
    }

    // ---- footnotes at the bottom of the page ----
    private static final class NoteItem {
        int off, page;
        String label, text;
        StaticLayout layout;
    }

    private final List<NoteItem> notes = new ArrayList<>();
    private float[] reserve = new float[0];

    private float reserveFor(int page) {
        return page >= 0 && page < reserve.length ? reserve[page] : 0;
    }

    private void collectNotes(Spanned source) {
        notes.clear();
        ParaSpans.Foot[] fs = source.getSpans(0, source.length(), ParaSpans.Foot.class);
        java.util.Arrays.sort(fs, (a, b) -> source.getSpanStart(a) - source.getSpanStart(b));
        int n = 0;
        for (ParaSpans.Foot f : fs) {
            if (f.kind != 1) continue;
            NoteItem it = new NoteItem();
            it.off = source.getSpanStart(f);
            it.label = String.valueOf(++n);
            it.text = f.text.replace('\n', ' ');
            notes.add(it);
        }
    }

    /** Page (0-based) that holds the character at this offset of the source text. */
    private int pageOfOffset(int off) {
        Block best = null;
        for (Block b : blocks) {
            if (b.src < 0 || b.src > off) continue;
            int rel = off - b.src;
            if (rel > b.layout.getText().length()) continue;
            int line = b.layout.getLineForOffset(Math.min(rel, Math.max(0, b.layout.getText().length() - 1)));
            if (line >= b.firstLine && line < b.endLine) {
                best = b;
                break;
            }
        }
        return best == null ? 0 : best.page;
    }

    /** Works out how much room each page needs for its footnotes; true when that changed (the text must be laid out again). */
    private boolean computeReserve(Spanned source) {
        if (notes.isEmpty()) return false;
        float[] need = new float[pages + 1];
        TextPaint np = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        np.setColor(Color.BLACK);
        np.setTextSize(9);
        int fullW = pg.pageW - pg.marginLeft - pg.marginRight;
        float maxReserve = (pg.pageH - pg.marginTop - pg.marginBottom) * 0.5f;
        for (NoteItem it : notes) {
            it.page = Math.min(pages - 1, pageOfOffset(it.off));
            it.layout = StaticLayout.Builder.obtain(it.label + " " + it.text, 0, it.label.length() + 1 + it.text.length(), np, Math.max(60, fullW)).build();
            need[it.page] += it.layout.getHeight();
        }
        boolean changed = reserve.length != need.length;
        for (int i = 0; i < need.length; i++) {
            if (need[i] > 0) need[i] = Math.min(maxReserve, need[i] + 10);
            if (!changed && Math.abs(need[i] - reserve[i]) > 1f) changed = true;
        }
        reserve = need;
        return changed;
    }

    private void drawNotes(Canvas c, int index) {
        float top = pg.pageH - pg.marginBottom - reserveFor(index);
        boolean any = false;
        float y = top + 8;
        for (NoteItem it : notes) {
            if (it.page != index || it.layout == null) continue;
            if (!any) {
                Paint line = new Paint();
                line.setColor(0xFF555555);
                line.setStrokeWidth(0.5f);
                c.drawLine(pg.marginLeft, top + 3, pg.marginLeft + (pg.pageW - pg.marginLeft - pg.marginRight) / 3f, top + 3, line);
                any = true;
            }
            c.save();
            c.translate(pg.marginLeft, y);
            it.layout.draw(c);
            c.restore();
            y += it.layout.getHeight();
        }
    }

    int pageCount() {
        return pages;
    }

    private void layoutAll(Spanned source) {
        // copied through a SpanList: changing spans one by one in a big SpannableStringBuilder is very slow
        SpanList copy = new SpanList();
        copy.append(source.toString());
        java.util.Set<Object> rowTabs = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (ParaSpans.Row row : source.getSpans(0, source.length(), ParaSpans.Row.class)) {
            for (TabStopSpan t : source.getSpans(source.getSpanStart(row), source.getSpanEnd(row), TabStopSpan.class)) rowTabs.add(t);
        }
        for (Object o : source.getSpans(0, source.length(), Object.class)) {
            if (rowTabs.contains(o)) continue;
            int st = source.getSpanStart(o), en = source.getSpanEnd(o), fl = source.getSpanFlags(o);
            if (o instanceof AbsoluteSizeSpan) {
                // editor sizes are in dp (pt * SCALE); the page is in points
                copy.setSpan(new AbsoluteSizeSpan(Math.round(((AbsoluteSizeSpan) o).getSize() / DocBridge.SCALE), false), st, en, fl);
            } else if (!(o instanceof android.text.NoCopySpan) && !(o instanceof android.text.TextWatcher)) {
                copy.setSpan(o, st, en, fl);
            }
            if (o instanceof ParaSpans.Row) {
                ParaSpans.Row row = (ParaSpans.Row) o;
                for (int c = 1; c < row.widths.length; c++) copy.setSpan(new TabStopSpan.Standard(Math.round(row.stop(c))), st, en, Spanned.SPAN_PARAGRAPH);
            }
        }
        SpannableStringBuilder text = new SpannableStringBuilder(copy);
        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.BLACK);
        paint.setTextSize(DocBridge.DEFAULT_PT);

        final int nCols = Math.max(1, pg.columns);
        final float fullH = Math.max(60, pg.pageH - pg.marginTop - pg.marginBottom);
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
                    if (y + h > fullH - reserveFor(page) && y > 0) {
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
                        float avail = fullH - reserveFor(page) - y;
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
        ParaSpans.maxHeight = Math.max(60, pg.pageH - pg.marginTop - pg.marginBottom - 4);
        try {
            drawBackground(c);
            drawNotes(c, index);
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
            ParaSpans.maxHeight = Float.NaN;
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
