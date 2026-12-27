package com.officelite.app.sheet;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import com.officelite.app.core.Cell;
import com.officelite.app.core.CondFormat;
import com.officelite.app.core.FloatObj;
import com.officelite.app.core.Pivot;
import com.officelite.app.core.PageSetup;
import com.officelite.app.core.Sheet;
import com.officelite.app.core.Workbook;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Draws a sheet the way it prints: paper, margins, scale, print area, repeated title rows / columns, headers and footers,
 * gridlines, headings, centring and manual page breaks. Used by print preview, printing, PDF export and image export.
 * Page units are points (1/72 inch); layout units of the sheet are dp (160 per inch).
 */
public final class PrintRender {
    public final Sheet sheet;
    public final Workbook workbook;
    public final String fileName;
    public final PageSetup setup;
    public final PageSetup.Pages pages;
    private final boolean useCf;

    private final Paint fill = new Paint();
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Date now = new Date();

    /** area may be null (the sheet's own print area, else its used range). */
    public PrintRender(Workbook wb, Sheet s, String fileName, int[] area) {
        workbook = wb;
        sheet = s;
        this.fileName = fileName == null ? "" : fileName;
        setup = s.page.copy();
        if (area != null) setup.printArea = area.clone();
        pages = setup.compute(s);
        useCf = CondFormat.hasRules(s);
    }

    public int pageCount() {
        return pages.count();
    }

    public float pageW() {
        return (float) (setup.paperW() * 72);
    }

    public float pageH() {
        return (float) (setup.paperH() * 72);
    }

    // ---------------- helpers ----------------

    private float colDp(int c) {
        if (sheet.hiddenCols.contains(c)) return 0;
        Float w = sheet.colWidths.get(c);
        return w != null ? w : 100;
    }

    private float rowDp(int r) {
        if (sheet.hiddenRows.contains(r)) return 0;
        Float h = sheet.rowHeights.get(r);
        return h != null ? h : 38;
    }

    private static int[] range(int from, int to, boolean cols, PrintRender pr) {
        List<Integer> l = new ArrayList<>();
        for (int i = from; i <= to; i++) if ((cols ? pr.colDp(i) : pr.rowDp(i)) > 0) l.add(i);
        int[] a = new int[l.size()];
        for (int i = 0; i < a.length; i++) a[i] = l.get(i);
        return a;
    }

    private static int[] concat(int[] a, int[] b) {
        int[] r = new int[a.length + b.length];
        System.arraycopy(a, 0, r, 0, a.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    // ---------------- one printed page ----------------

    public void drawPage(Canvas cv, int index) {
        float pw = pageW(), ph = pageH();
        cv.drawColor(Color.WHITE);
        int nRows = pages.rowStarts.length;
        int ci = index / nRows, ri = index % nRows;
        int c0 = pages.colStarts[ci], c1 = ci + 1 < pages.colStarts.length ? pages.colStarts[ci + 1] - 1 : pages.c1;
        int r0 = pages.rowStarts[ri], r1 = ri + 1 < pages.rowStarts.length ? pages.rowStarts[ri + 1] - 1 : pages.r1;
        int[] rows = range(r0, r1, false, this), cols = range(c0, c1, true, this);
        if (pages.titleRows != null && r0 > pages.titleRows[1]) rows = concat(range(pages.titleRows[0], pages.titleRows[1], false, this), rows);
        if (pages.titleCols != null && c0 > pages.titleCols[1]) cols = concat(range(pages.titleCols[0], pages.titleCols[1], true, this), cols);
        float k = (float) (pages.scale * 72.0 / PageSetup.DP_PER_INCH);
        float left = (float) (setup.left * 72), top = (float) (setup.top * 72);
        float availW = pw - left - (float) (setup.right * 72), availH = ph - top - (float) (setup.bottom * 72);
        float headW = setup.printHeadings ? 22f : 0f, headH = setup.printHeadings ? 14f : 0f;
        float totalW = headW, totalH = headH;
        for (int c : cols) totalW += colDp(c) * k;
        for (int r : rows) totalH += rowDp(r) * k;
        float x0 = left + (setup.centerH ? Math.max(0, (availW - totalW) / 2f) : 0);
        float y0 = top + (setup.centerV ? Math.max(0, (availH - totalH) / 2f) : 0);
        cv.save();
        cv.clipRect(left - 2, top - 2, left + availW + 2, top + availH + 2);
        if (setup.printHeadings) drawHeadings(cv, rows, cols, x0, y0, headW, headH, k);
        drawBlock(cv, rows, cols, x0 + headW, y0 + headH, k, setup.printGridlines, true);
        cv.restore();
        drawHeaderFooter(cv, index + 1, pageCount(), pw, ph);
    }

    private void drawHeadings(Canvas cv, int[] rows, int[] cols, float x0, float y0, float hw, float hh, float k) {
        fill.setColor(0xFFEDEDED);
        text.setTypeface(Typeface.DEFAULT);
        text.setColor(Color.BLACK);
        text.setTextSize(8f);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(0.4f);
        line.setColor(0xFF888888);
        float x = x0 + hw;
        for (int c : cols) {
            float w = colDp(c) * k;
            cv.drawRect(x, y0, x + w, y0 + hh, fill);
            cv.drawRect(x, y0, x + w, y0 + hh, line);
            String s = Sheet.colToLetters(c);
            cv.drawText(s, x + (w - text.measureText(s)) / 2f, y0 + hh - 3.5f, text);
            x += w;
        }
        float y = y0 + hh;
        for (int r : rows) {
            float h = rowDp(r) * k;
            cv.drawRect(x0, y, x0 + hw, y + h, fill);
            cv.drawRect(x0, y, x0 + hw, y + h, line);
            String s = String.valueOf(r + 1);
            cv.drawText(s, x0 + (hw - text.measureText(s)) / 2f, y + h / 2f + 3f, text);
            y += h;
        }
    }

    private void drawHeaderFooter(Canvas cv, int page, int pages, float pw, float ph) {
        text.setTypeface(Typeface.DEFAULT);
        text.setColor(Color.BLACK);
        text.setTextSize(9f);
        text.setFakeBoldText(false);
        text.setUnderlineText(false);
        text.setStrikeThruText(false);
        text.setTextSkewX(0);
        float l = (float) (setup.left * 72), r = pw - (float) (setup.right * 72);
        drawHF(cv, setup.header, page, pages, l, r, Math.max(14f, (float) (setup.top * 72) * 0.5f));
        drawHF(cv, setup.footer, page, pages, l, r, ph - Math.max(8f, (float) (setup.bottom * 72) * 0.4f));
    }

    private void drawHF(Canvas cv, String spec, int page, int pages, float l, float r, float baseline) {
        if (spec == null || spec.isEmpty()) return;
        String[] part = PageSetup.splitHF(spec);
        for (int i = 0; i < 3; i++) {
            String t = PageSetup.expandHF(part[i], page, pages, sheet.name, fileName, now);
            if (t.isEmpty()) continue;
            float w = text.measureText(t);
            float x = i == 0 ? l : i == 1 ? (l + r - w) / 2f : r - w;
            cv.drawText(t, x, baseline, text);
        }
    }

    // ---------------- charts, slicers and timelines ----------------

    private int[] fCols, fRows;
    private float[] fXs, fYs;
    private float fK = 1f;

    private float axis(int idx, int[] list, float[] pos, boolean cols) {
        for (int i = 0; i < list.length; i++) if (list[i] == idx) return pos[i];
        if (list.length == 0) return pos[0];
        if (idx < list[0]) {
            float x = pos[0];
            for (int i = idx; i < list[0]; i++) x -= (cols ? colDp(i) : rowDp(i)) * fK;
            return x;
        }
        float x = pos[list.length];
        for (int i = list[list.length - 1] + 1; i < idx; i++) x += (cols ? colDp(i) : rowDp(i)) * fK;
        return x;
    }

    private final FloatLayer.Geo geo = new FloatLayer.Geo() {
        @Override
        public float x(int col) {
            return axis(col, fCols, fXs, true);
        }

        @Override
        public float y(int row) {
            return axis(row, fRows, fYs, false);
        }

        @Override
        public int colAt(float x) {
            return 0;
        }

        @Override
        public int rowAt(float y) {
            return 0;
        }

        @Override
        public float unit() {
            return fK;
        }
    };

    private final FloatLayer.Callback fcb = new FloatLayer.Callback() {
        @Override
        public void before() {
        }

        @Override
        public void changed(boolean persistent) {
        }

        @Override
        public void edit(FloatObj o, int action, int index, double a, double b) {
        }

        @Override
        public void menu(FloatObj o) {
        }

        @Override
        public Pivot pivotOf(FloatObj o) {
            for (Pivot p : sheet.pivots) if (p.name.equals(o.pivot)) return p;
            return null;
        }

        @Override
        public void refreshChart(FloatObj o) {
            o.refreshRange(workbook, sheet);
        }
    };

    private void drawFloats(Canvas cv, int[] rows, int[] cols, float[] xs, float[] ys, float k) {
        if (sheet.floats.isEmpty() || rows.length == 0 || cols.length == 0) return;
        fCols = cols;
        fRows = rows;
        fXs = xs;
        fYs = ys;
        fK = k;
        FloatLayer fl = new FloatLayer(geo, fcb, k);
        fl.setSheet(sheet);
        fl.draw(cv, Integer.MAX_VALUE / 2, Integer.MAX_VALUE / 2);
    }

    // ---------------- cells ----------------

    private CondFormat.Result cf(int r, int c) {
        return useCf ? CondFormat.evaluate(workbook, sheet, r, c) : null;
    }

    private static Cell overlay(Cell cell, CondFormat.Result res) {
        if (res == null || res.style == null) return cell;
        Cell f = res.style;
        if (f.textColor() == 0 && !f.bold() && !f.italic() && !f.underline() && !f.strike()) return cell;
        Cell e = cell.copy();
        if (f.textColor() != 0) e.textColor(f.textColor());
        e.bold(e.bold() | f.bold());
        e.italic(e.italic() | f.italic());
        e.underline(e.underline() | f.underline());
        e.strike(e.strike() | f.strike());
        return e;
    }

    /**
     * Draws the given rows x columns (hidden ones already left out) with their top-left corner at (x0, y0).
     * k = output units per dp (so a 100 dp column is 100 * k wide).
     */
    private void drawBlock(Canvas cv, int[] rows, int[] cols, float x0, float y0, float k, boolean gridlines, boolean textOn) {
        float[] xs = new float[cols.length + 1], ys = new float[rows.length + 1];
        Map<Integer, Integer> colPos = new HashMap<>(), rowPos = new HashMap<>();
        xs[0] = x0;
        for (int i = 0; i < cols.length; i++) {
            xs[i + 1] = xs[i] + colDp(cols[i]) * k;
            colPos.put(cols[i], i);
        }
        ys[0] = y0;
        for (int i = 0; i < rows.length; i++) {
            ys[i + 1] = ys[i] + rowDp(rows[i]) * k;
            rowPos.put(rows[i], i);
        }
        // merged blocks that touch this block: top-left position -> {r0,c0,r1,c1}; covered cells are skipped
        Map<Long, int[]> mergeTop = new HashMap<>();
        java.util.Set<Long> covered = new java.util.HashSet<>();
        for (int[] m : sheet.merges) {
            boolean any = false;
            for (int r : rows) {
                if (r < m[0] || r > m[2]) continue;
                for (int c : cols) if (c >= m[1] && c <= m[3]) { any = true; break; }
                if (any) break;
            }
            if (!any) continue;
            for (int r : rows) {
                if (r < m[0] || r > m[2]) continue;
                for (int c : cols) if (c >= m[1] && c <= m[3]) covered.add(((long) r << 20) | c);
            }
            mergeTop.put(((long) m[0] << 20) | m[1], m);
        }
        line.setStyle(Paint.Style.STROKE);
        // pass 1: fills (+ grid lines)
        for (int ri = 0; ri < rows.length; ri++) {
            for (int ci = 0; ci < cols.length; ci++) {
                int r = rows[ri], c = cols[ci];
                long key = ((long) r << 20) | c;
                float l = xs[ci], t = ys[ri], rt = xs[ci + 1], b = ys[ri + 1];
                int[] m = mergeTop.get(key);
                if (covered.contains(key) && m == null) continue;
                Cell cell = sheet.getIfPresent(r, c);
                CondFormat.Result res = cf(r, c);
                if (m != null) {
                    int lastC = cols[cols.length - 1], lastR = rows[rows.length - 1];
                    Integer ec = colPos.get(Math.min(m[3], lastC)), er = rowPos.get(Math.min(m[2], lastR));
                    if (ec != null) rt = xs[ec + 1];
                    if (er != null) b = ys[er + 1];
                }
                int bg = cell != null ? cell.bgColor() : 0;
                if (res != null) {
                    if (res.style != null && res.style.bgColor() != 0) bg = res.style.bgColor();
                    else if (res.scaleColor != 0) bg = res.scaleColor;
                }
                if (bg != 0) {
                    fill.setColor(bg | 0xFF000000);
                    cv.drawRect(l, t, rt, b, fill);
                }
                if (res != null && res.hasBar) {
                    fill.setColor((res.barColor & 0x00FFFFFF) | 0xB0000000);
                    float pv = (b - t) * 0.14f;
                    cv.drawRect(l + 1.5f, t + pv, l + 1.5f + Math.max(1f, (rt - l - 3f) * (float) res.barFrac), b - pv, fill);
                }
                if (gridlines) {
                    line.setColor(0xFFC8C8C8);
                    line.setStrokeWidth(0.4f);
                    line.setPathEffect(null);
                    cv.drawRect(l, t, rt, b, line);
                }
            }
        }
        // pass 2: borders, then text
        for (int ri = 0; ri < rows.length; ri++) {
            for (int ci = 0; ci < cols.length; ci++) {
                int r = rows[ri], c = cols[ci];
                long key = ((long) r << 20) | c;
                if (covered.contains(key) && !mergeTop.containsKey(key)) continue;
                Cell cell = sheet.getIfPresent(r, c);
                if (cell == null) continue;
                float l = xs[ci], t = ys[ri], rt = xs[ci + 1], b = ys[ri + 1];
                int[] m = mergeTop.get(key);
                if (m != null) {
                    int lastC = cols[cols.length - 1], lastR = rows[rows.length - 1];
                    Integer ec = colPos.get(Math.min(m[3], lastC)), er = rowPos.get(Math.min(m[2], lastR));
                    if (ec != null) rt = xs[ec + 1];
                    if (er != null) b = ys[er + 1];
                }
                drawBorders(cv, cell, l, t, rt, b, k);
                if (textOn && !cell.isEmpty()) {
                    // text may run on over empty cells to the right (left aligned) or to the left (right aligned)
                    float limitR = rt, limitL = l;
                    if (m == null && !cell.wrap()) {
                        int j = ci + 1;
                        while (j < cols.length && isBlank(r, cols[j]) && !covered.contains(((long) r << 20) | cols[j])) j++;
                        limitR = xs[j];
                        int q = ci - 1;
                        while (q >= 0 && isBlank(r, cols[q]) && !covered.contains(((long) r << 20) | cols[q])) q--;
                        limitL = xs[q + 1];
                    }
                    drawText(cv, overlay(cell, cf(r, c)), l, t, rt - l, b - t, limitL, limitR, k);
                }
            }
        }
        drawSparklines(cv, rows, cols, xs, ys, colPos, rowPos, k);
        drawFloats(cv, rows, cols, xs, ys, k);
    }

    private final Paint sparkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.RectF sparkRect = new android.graphics.RectF();

    private void drawSparklines(Canvas cv, int[] rows, int[] cols, float[] xs, float[] ys, Map<Integer, Integer> colPos, Map<Integer, Integer> rowPos, float k) {
        if (sheet.sparklines.isEmpty()) return;
        for (com.officelite.app.core.Sparkline sp : sheet.sparklines) {
            double[] gr = sp.sameScale ? sp.groupRange(workbook, sheet) : null;
            for (int r = sp.loc[0]; r <= sp.loc[2]; r++) {
                Integer ri = rowPos.get(r);
                if (ri == null) continue;
                for (int c = sp.loc[1]; c <= sp.loc[3]; c++) {
                    Integer ci = colPos.get(c);
                    if (ci == null) continue;
                    double[] v = sp.values(workbook, sheet, r, c);
                    if (v == null) continue;
                    sparkRect.set(xs[ci], ys[ri], xs[ci + 1], ys[ri + 1]);
                    ChartPainter.drawSparkline(cv, sparkRect, v, sp, gr == null ? Double.NaN : gr[0], gr == null ? Double.NaN : gr[1], k, sparkPaint);
                }
            }
        }
    }

    private boolean isBlank(int r, int c) {
        Cell x = sheet.getIfPresent(r, c);
        return x == null || x.isEmpty();
    }

    private void drawBorders(Canvas cv, Cell cell, float l, float t, float r, float b, float k) {
        for (int side = 0; side < 4; side++) {
            int st = cell.sideStyle(side);
            if (st == 0) continue;
            int col = cell.sideColor(side);
            line.setColor(col == 0 ? Color.BLACK : col | 0xFF000000);
            line.setStyle(Paint.Style.STROKE);
            line.setPathEffect(null);
            float u = Math.max(0.5f, k * 0.6f);
            float wd = st == 2 ? 2f * u : st == 3 ? 3.5f * u : u;
            if (st == 4) line.setPathEffect(new DashPathEffect(new float[]{4 * u, 3 * u}, 0));
            if (st == 5) line.setPathEffect(new DashPathEffect(new float[]{u, 2 * u}, 0));
            line.setStrokeWidth(st == 6 ? u * 0.8f : wd);
            if (side == 0 || side == 2) {
                float y = side == 0 ? t : b;
                if (st == 6) {
                    cv.drawLine(l, y - 1.2f * u, r, y - 1.2f * u, line);
                    cv.drawLine(l, y + 1.2f * u, r, y + 1.2f * u, line);
                } else {
                    cv.drawLine(l, y, r, y, line);
                }
            } else {
                float x = side == 1 ? l : r;
                if (st == 6) {
                    cv.drawLine(x - 1.2f * u, t, x - 1.2f * u, b, line);
                    cv.drawLine(x + 1.2f * u, t, x + 1.2f * u, b, line);
                } else {
                    cv.drawLine(x, t, x, b, line);
                }
            }
        }
        line.setPathEffect(null);
    }

    private boolean rightAligned(Cell cell) {
        if (cell.hAlign() == 3) return true;
        return cell.hAlign() == 0 && cell.isNumeric && cell.error == null;
    }

    private void drawText(Canvas cv, Cell cell, float left, float top, float cw, float ch, float limitL, float limitR, float k) {
        String s = cell.displayText();
        if (s == null || s.isEmpty()) return;
        float size = (cell.fontSize() == 0 ? 11f : cell.fontSize()) * (k * (float) PageSetup.DP_PER_INCH / 72f);
        text.setTextSize(size);
        text.setTypeface(FontMap.get(cell.fontName(), cell.bold(), cell.italic()));
        text.setFakeBoldText(false);
        text.setTextSkewX(0f);
        text.setUnderlineText(cell.underline());
        text.setStrikeThruText(cell.strike());
        text.setColor(cell.textColor() != 0 ? cell.textColor() | 0xFF000000 : Color.BLACK);
        float pad = 2f * k * 1.6f;
        float indent = cell.indent() * 10f * k;
        Paint.FontMetrics fm = text.getFontMetrics();
        if (cell.wrap()) {
            int w = (int) Math.max(4f, cw - 2 * pad - indent);
            Layout.Alignment al = rightAligned(cell) ? Layout.Alignment.ALIGN_OPPOSITE
                    : cell.hAlign() == 2 ? Layout.Alignment.ALIGN_CENTER : Layout.Alignment.ALIGN_NORMAL;
            StaticLayout sl = StaticLayout.Builder.obtain(s, 0, s.length(), text, w).setAlignment(al).build();
            float y;
            if (sl.getHeight() >= ch) y = top;
            else if (cell.vAlign() == 1) y = top + pad / 2f;
            else if (cell.vAlign() == 3) y = top + ch - sl.getHeight() - pad / 2f;
            else y = top + (ch - sl.getHeight()) / 2f;
            cv.save();
            cv.clipRect(left, top, left + cw, top + ch);
            cv.translate(left + pad + (rightAligned(cell) ? 0f : indent), y);
            sl.draw(cv);
            cv.restore();
            return;
        }
        float tw = text.measureText(s);
        float x, cl = left, cr = left + cw;
        if (rightAligned(cell)) {
            x = left + cw - pad - tw - indent;
            if (x < left + pad) {
                x = Math.max(limitL + pad, x);
                cl = Math.min(left, x);
            }
        } else if (cell.hAlign() == 2) {
            x = left + (cw - tw) / 2f;
            if (x < left + pad) x = left + pad;
        } else {
            x = left + pad + indent;
            if (tw + 2 * pad + indent > cw) cr = Math.max(cr, Math.min(limitR, x + tw + pad));
        }
        float base;
        if (cell.vAlign() == 1) base = top + pad / 2f - fm.ascent;
        else if (cell.vAlign() == 3) base = top + ch - pad / 2f - fm.descent;
        else base = top + ch / 2f - (fm.ascent + fm.descent) / 2f;
        cv.save();
        cv.clipRect(cl, top, cr, top + ch);
        cv.drawText(s, x, base, text);
        cv.restore();
    }

    // ---------------- image export ----------------

    /** Renders the cells of the area (the print area / used range when null) into one bitmap. */
    public static Bitmap image(Workbook wb, Sheet s, int[] area, boolean gridlines, boolean headings) {
        PrintRender pr = new PrintRender(wb, s, "", area);
        int[] a = pr.setup.areaOf(s);
        int[] rows = range(a[0], a[2], false, pr), cols = range(a[1], a[3], true, pr);
        float dpW = 0, dpH = 0;
        for (int c : cols) dpW += pr.colDp(c);
        for (int r : rows) dpH += pr.rowDp(r);
        float hw = headings ? 30f : 0f, hh = headings ? 20f : 0f;
        float k = 2f;
        float maxEdge = 7000f, maxPx = 40_000_000f;
        while (k > 0.3f && ((dpW * k + hw) > maxEdge || (dpH * k + hh) > maxEdge || (dpW * k + hw) * (dpH * k + hh) > maxPx)) k *= 0.8f;
        int w = Math.max(1, (int) Math.ceil(dpW * k + hw)), h = Math.max(1, (int) Math.ceil(dpH * k + hh));
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        cv.drawColor(Color.WHITE);
        if (headings) pr.drawHeadings(cv, rows, cols, 0, 0, hw, hh, k);
        pr.drawBlock(cv, rows, cols, hw, hh, k, gridlines, true);
        return bmp;
    }
}
