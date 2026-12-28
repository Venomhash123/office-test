package com.officelite.app.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes an old binary Excel file (.xls, BIFF8). Cells, text, numbers, dates, formulas (translated to Excel's token form; a formula
 * that cannot be translated is saved as its value), fonts, fills, borders, alignment, number formats, merges, widths, heights,
 * hidden rows/columns/sheets and frozen panes are kept. Charts, pivots, pictures, validation and protection are not written.
 * The limits of the format apply: 65536 rows and 256 columns per sheet (cells outside are dropped).
 */
public final class XlsWriter {
    private static final Charset LATIN1 = Charset.forName("ISO-8859-1");

    /** Number of cells that did not fit (outside 65536 x 256) in the last write. */
    public int droppedCells;
    /** Number of formulas that were saved as values. */
    public int formulasAsValues;

    private static final class Buf extends ByteArrayOutputStream {
        void u8(int v) {
            write(v & 0xFF);
        }

        void u16(int v) {
            write(v & 0xFF);
            write((v >> 8) & 0xFF);
        }

        void u32(long v) {
            for (int i = 0; i < 4; i++) write((int) (v >> (8 * i)) & 0xFF);
        }

        void f64(double d) {
            long b = Double.doubleToLongBits(d);
            for (int i = 0; i < 8; i++) write((int) (b >> (8 * i)) & 0xFF);
        }

        void bytes(byte[] b) {
            write(b, 0, b.length);
        }

        /** BIFF8 string with a 1 or 2 byte length. */
        void str(String s, boolean len16) {
            boolean wide = false;
            for (int i = 0; i < s.length(); i++) if (s.charAt(i) > 0xFF) wide = true;
            if (len16) u16(s.length());
            else u8(s.length());
            u8(wide ? 1 : 0);
            for (int i = 0; i < s.length(); i++) {
                if (wide) u16(s.charAt(i));
                else u8(s.charAt(i));
            }
        }
    }

    private static void rec(Buf out, int id, Buf data) {
        byte[] d = data.toByteArray();
        out.u16(id);
        out.u16(d.length);
        out.bytes(d);
    }

    private static Buf b() {
        return new Buf();
    }

    // ---- style tables ----
    private final List<String> fontKeys = new ArrayList<>();
    private final List<int[]> fontData = new ArrayList<>();     // {height, flags, colorIdx, bold, underline}
    private final List<String> fontNames = new ArrayList<>();
    private final Map<String, Integer> fmtIds = new LinkedHashMap<>();
    private final Map<String, Integer> xfIndex = new HashMap<>();
    private final List<int[]> xfList = new ArrayList<>();       // {font, fmt, flags, align, rot, indent, borders, bcol1, bcol2, fill}
    private final List<Integer> palette = new ArrayList<>();
    private final Map<String, Integer> sstIndex = new LinkedHashMap<>();
    private final List<String> sst = new ArrayList<>();
    private int sstRefs;
    private Workbook wb;

    private int colorIndex(int argb) {
        if (argb == 0) return 64;
        int rgb = argb & 0xFFFFFF;
        int best = 0, bd = Integer.MAX_VALUE;
        for (int i = 0; i < palette.size(); i++) {
            int p = palette.get(i);
            int dr = ((p >> 16) & 255) - ((rgb >> 16) & 255), dg = ((p >> 8) & 255) - ((rgb >> 8) & 255), db = (p & 255) - (rgb & 255);
            int d = dr * dr + dg * dg + db * db;
            if (d < bd) {
                bd = d;
                best = i;
            }
        }
        return 8 + best;
    }

    private void collectColors(Cell c, Map<Integer, Integer> use) {
        int[] cols = {c.textColor(), c.bgColor(), c.cTop(), c.cLeft(), c.cBottom(), c.cRight()};
        for (int col : cols) if (col != 0) use.merge(col & 0xFFFFFF, 1, Integer::sum);
    }

    private int fmtId(Cell c) {
        switch (c.format) {
            case GENERAL: return 0;
            case INTEGER: return 1;
            case NUMBER: return 2;
            case PERCENTAGE: return 10;
            case TEXT: return 49;
            case CURRENCY: return custom("\"\u20B9\" #,##0.00");
            case DATE: return custom("yyyy\\-mm\\-dd");
            case TIME: return custom("hh:mm:ss");
            default: {
                String code = c.numFmt();
                return code.isEmpty() ? 0 : custom(code);
            }
        }
    }

    private int custom(String code) {
        Integer id = fmtIds.get(code);
        if (id == null) {
            id = 164 + fmtIds.size();
            fmtIds.put(code, id);
        }
        return id;
    }

    private int fontIndex(Cell c) {
        int size = c.fontSize() == 0 ? 11 : c.fontSize();
        String name = c.fontName() == null || c.fontName().isEmpty() ? "Calibri" : c.fontName();
        int col = c.textColor() == 0 ? 0x7FFF : colorIndex(c.textColor());
        String key = size + "|" + c.bold() + "|" + c.italic() + "|" + c.underline() + "|" + c.strike() + "|" + col + "|" + name;
        int at = fontKeys.indexOf(key);
        if (at < 0) {
            fontKeys.add(key);
            fontData.add(new int[]{size * 20, (c.italic() ? 2 : 0) | (c.strike() ? 8 : 0), col, c.bold() ? 700 : 400, c.underline() ? 1 : 0});
            fontNames.add(name);
            at = fontKeys.size() - 1;
        }
        return at < 4 ? at : at + 1; // font index 4 does not exist in BIFF
    }

    private static int borderCode(int style) {
        switch (style) {
            case 1: return 1;
            case 2: return 2;
            case 3: return 5;
            case 4: return 3;
            case 5: return 4;
            case 6: return 6;
            default: return 0;
        }
    }

    private int xfOf(Cell c) {
        if (c == null) return 15;
        int font = fontIndex(c), fmt = fmtId(c);
        int h = c.hAlign(), v = c.vAlign();
        int align = (h == 1 ? 1 : h == 2 ? 2 : h == 3 ? 3 : h == 4 ? 5 : 0) | (c.wrap() ? 8 : 0) | ((v == 1 ? 0 : v == 2 ? 1 : 2) << 4);
        int rot = c.rotation() < 0 ? 90 - c.rotation() : c.rotation();
        int bl = borderCode(c.sideStyle(1)), br = borderCode(c.sideStyle(3)), bt = borderCode(c.sideStyle(0)), bb = borderCode(c.sideStyle(2));
        int borders = bl | br << 4 | bt << 8 | bb << 12;
        int bc1 = (bl != 0 ? colorIndex(c.sideColor(1)) : 0) & 0x7F | ((br != 0 ? colorIndex(c.sideColor(3)) : 0) & 0x7F) << 7;
        int bc2 = (bt != 0 ? colorIndex(c.sideColor(0)) : 0) & 0x7F | ((bb != 0 ? colorIndex(c.sideColor(2)) : 0) & 0x7F) << 7;
        int fill = c.bgColor() != 0 ? colorIndex(c.bgColor()) : -1;
        int flags = (c.unlocked() ? 0 : 1) | (c.formulaHidden() ? 2 : 0);
        String key = font + "|" + fmt + "|" + flags + "|" + align + "|" + rot + "|" + c.indent() + "|" + borders + "|" + bc1 + "|" + bc2 + "|" + fill;
        Integer at = xfIndex.get(key);
        if (at == null) {
            xfList.add(new int[]{font, fmt, flags, align, rot, c.indent(), borders, bc1, bc2, fill});
            at = 15 + xfList.size();
            xfIndex.put(key, at);
        }
        return at;
    }

    private int sstOf(String s) {
        sstRefs++;
        Integer i = sstIndex.get(s);
        if (i == null) {
            i = sst.size();
            sst.add(s);
            sstIndex.put(s, i);
        }
        return i;
    }

    // ---- sheet references for formulas ----
    private final List<Integer> xtiSheets = new ArrayList<>();

    private PtgCompiler.Ctx ctx() {
        return name -> {
            int idx = -1;
            for (int i = 0; i < wb.sheets.size(); i++) if (wb.sheets.get(i).name.equalsIgnoreCase(name)) idx = i;
            if (idx < 0) return -1;
            int at = xtiSheets.indexOf(idx);
            if (at < 0) {
                xtiSheets.add(idx);
                at = xtiSheets.size() - 1;
            }
            return at;
        };
    }

    // ---------------- main ----------------

    public void write(Workbook workbook, OutputStream out) throws IOException {
        wb = workbook;
        droppedCells = 0;
        formulasAsValues = 0;
        for (Sheet s : wb.sheets) s.ensureLoaded();
        fontKeys.clear();
        fontData.clear();
        fontNames.clear();
        fmtIds.clear();
        xfIndex.clear();
        xfList.clear();
        palette.clear();
        sstIndex.clear();
        sst.clear();
        sstRefs = 0;
        xtiSheets.clear();
        // default font (index 0)
        fontKeys.add("11|false|false|false|false|" + 0x7FFF + "|Calibri");
        fontData.add(new int[]{220, 0, 0x7FFF, 400, 0});
        fontNames.add("Calibri");
        for (int i = 1; i < 4; i++) { // fonts 1..3 must exist too
            fontKeys.add("dummy" + i);
            fontData.add(new int[]{220, 0, 0x7FFF, 400, 0});
            fontNames.add("Calibri");
        }
        // palette: the most used colours of the workbook first, the standard ones after them
        Map<Integer, Integer> use = new HashMap<>();
        for (Sheet s : wb.sheets) {
            for (Long k : s.snapshotKeys()) {
                Cell c = s.getIfPresent(Sheet.rowOf(k), Sheet.colOf(k));
                if (c != null) collectColors(c, use);
            }
        }
        List<Map.Entry<Integer, Integer>> order = new ArrayList<>(use.entrySet());
        java.util.Collections.sort(order, (x, y) -> y.getValue() - x.getValue());
        for (Map.Entry<Integer, Integer> e : order) if (palette.size() < 40) palette.add(e.getKey());
        int[] std = {0x000000, 0xFFFFFF, 0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0xFF00FF, 0x00FFFF, 0x808080, 0xC0C0C0, 0x800000, 0x008000, 0x000080, 0x808000, 0x800080, 0x008080};
        for (int c : std) if (palette.size() < 56 && !palette.contains(c)) palette.add(c);
        int[] def = {0x993366, 0xFFFFCC, 0xCCFFFF, 0x660066, 0xFF8080, 0x0066CC, 0xCCCCFF, 0x00CCFF, 0xCCFFCC, 0xFFFF99, 0x99CCFF, 0xFF99CC, 0xCC99FF, 0xFFCC99, 0x3366FF, 0x33CCCC};
        for (int c : def) if (palette.size() < 56 && !palette.contains(c)) palette.add(c);
        int fill = 0x123456;
        while (palette.size() < 56) palette.add(fill++);

        // 1. sheets first (they fill the style, string and reference tables)
        List<byte[]> sheetBytes = new ArrayList<>();
        for (int i = 0; i < wb.sheets.size(); i++) sheetBytes.add(sheetStream(wb.sheets.get(i), i));

        // 2. workbook globals (twice: the sheet offsets depend on the globals' size)
        byte[] g = globals(new int[wb.sheets.size()]);
        int[] offs = new int[wb.sheets.size()];
        int pos = g.length;
        for (int i = 0; i < offs.length; i++) {
            offs[i] = pos;
            pos += sheetBytes.get(i).length;
        }
        g = globals(offs);
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        all.write(g);
        for (byte[] sb : sheetBytes) all.write(sb);
        OleWriter.write(all.toByteArray(), out);
    }

    private byte[] globals(int[] offs) throws IOException {
        Buf o = b();
        Buf d = b();
        d.u16(0x0600);
        d.u16(0x0005);
        d.u16(0x0DBB);
        d.u16(0x07CC);
        d.u32(0);
        d.u32(6);
        rec(o, 0x0809, d);
        d = b();
        d.u16(0x04B0);
        rec(o, 0x00E1, d);
        d = b();
        d.u16(0);
        d.u16(0);
        rec(o, 0x00C1, d);
        rec(o, 0x00E2, b());
        d = b();
        d.u16(0x04B0);
        rec(o, 0x0042, d);
        d = b();
        d.u16(0);
        rec(o, 0x0022, d);
        d = b();
        d.u16(1);
        rec(o, 0x000E, d);
        d = b(); // WINDOW1
        d.u16(0x0168);
        d.u16(0x010E);
        d.u16(0x5C70);
        d.u16(0x2A0C);
        d.u16(0x0038);
        int firstVisible = 0;
        for (int i = 0; i < wb.sheets.size(); i++) if (!wb.sheets.get(i).hidden) {
            firstVisible = i;
            break;
        }
        d.u16(firstVisible);
        d.u16(0);
        d.u16(1);
        d.u16(0x0258);
        rec(o, 0x003D, d);
        for (int i = 0; i < fontData.size(); i++) {
            int[] f = fontData.get(i);
            d = b();
            d.u16(f[0]);
            d.u16(f[1]);
            d.u16(f[2]);
            d.u16(f[3]);
            d.u16(0);
            d.u8(f[4]);
            d.u8(0);
            d.u8(0);
            d.u8(0);
            d.str(fontNames.get(i), false);
            rec(o, 0x0031, d);
        }
        for (Map.Entry<String, Integer> e : fmtIds.entrySet()) {
            d = b();
            d.u16(e.getValue());
            d.str(e.getKey(), true);
            rec(o, 0x041E, d);
        }
        for (int i = 0; i < 16; i++) { // 15 style XFs and the default cell XF
            d = b();
            d.u16(0);
            d.u16(0);
            d.u16(i < 15 ? 0xFFF5 : 0x0001);
            d.u8(0x20);
            d.u8(0);
            d.u8(0);
            d.u8(i < 15 ? 0xF4 : 0x00);
            d.u16(0);
            d.u16(0);
            d.u16(0);
            d.u16(0);
            d.u16(0x20C0);
            rec(o, 0x00E0, d);
        }
        for (int[] x : xfList) {
            d = b();
            d.u16(x[0]);
            d.u16(x[1]);
            d.u16(x[2]); // locked / hidden, parent style 0
            d.u8(x[3]);
            d.u8(x[4]);
            d.u8(x[5] & 0x0F);
            d.u8(0xFC);
            d.u16(x[6]);
            d.u16(x[7]);
            d.u16(x[8]);
            int pat = x[9] >= 0 ? 1 : 0;
            d.u16(pat << 10);
            d.u16(x[9] >= 0 ? (x[9] & 0x7F) | 65 << 7 : 64 | 65 << 7);
            rec(o, 0x00E0, d);
        }
        d = b();
        d.u16(0x8000);
        d.u8(0);
        d.u8(0xFF);
        rec(o, 0x0293, d);
        d = b();
        d.u16(56);
        for (int i = 0; i < 56; i++) {
            int c = palette.get(i);
            d.u8(c >> 16);
            d.u8(c >> 8);
            d.u8(c);
            d.u8(0);
        }
        rec(o, 0x0092, d);
        for (int i = 0; i < wb.sheets.size(); i++) {
            Sheet s = wb.sheets.get(i);
            d = b();
            d.u32(offs[i]);
            d.u8(s.hidden ? 1 : 0);
            d.u8(0);
            String nm = s.name.length() > 31 ? s.name.substring(0, 31) : s.name;
            d.str(nm, false);
            rec(o, 0x0085, d);
        }
        d = b();
        d.u16(wb.sheets.size());
        d.u16(0x0401);
        rec(o, 0x01AE, d);
        d = b();
        d.u16(xtiSheets.size());
        for (int ix : xtiSheets) {
            d.u16(0);
            d.u16(ix);
            d.u16(ix);
        }
        rec(o, 0x0017, d);
        writeSst(o);
        rec(o, 0x000A, b());
        return o.toByteArray();
    }

    /** SST with CONTINUE records; a string that does not fit is split with a new encoding flag, as the format wants. */
    private void writeSst(Buf o) {
        final int MAX = 8224;
        List<Buf> chunks = new ArrayList<>();
        Buf cur = b();
        cur.u32(sstRefs);
        cur.u32(sst.size());
        for (String s : sst) {
            boolean wide = false;
            for (int i = 0; i < s.length(); i++) if (s.charAt(i) > 0xFF) wide = true;
            if (cur.size() + 4 > MAX) {
                chunks.add(cur);
                cur = b();
            }
            cur.u16(s.length());
            cur.u8(wide ? 1 : 0);
            int i = 0;
            while (i < s.length()) {
                int room = MAX - cur.size();
                int per = wide ? 2 : 1;
                if (room < per) {
                    chunks.add(cur);
                    cur = b();
                    cur.u8(wide ? 1 : 0);
                    continue;
                }
                int n = Math.min(s.length() - i, room / per);
                for (int k = 0; k < n; k++) {
                    if (wide) cur.u16(s.charAt(i + k));
                    else cur.u8(s.charAt(i + k));
                }
                i += n;
                if (i < s.length()) {
                    chunks.add(cur);
                    cur = b();
                    cur.u8(wide ? 1 : 0);
                }
            }
        }
        chunks.add(cur);
        for (int i = 0; i < chunks.size(); i++) rec(o, i == 0 ? 0x00FC : 0x003C, chunks.get(i));
    }

    private byte[] sheetStream(Sheet s, int index) throws IOException {
        Buf o = b();
        Buf d = b();
        d.u16(0x0600);
        d.u16(0x0010);
        d.u16(0x0DBB);
        d.u16(0x07CC);
        d.u32(0);
        d.u32(6);
        rec(o, 0x0809, d);
        d = b();
        d.u16(1);
        rec(o, 0x000D, d);
        d = b();
        d.u16(100);
        rec(o, 0x000C, d);
        d = b();
        d.u16(1);
        rec(o, 0x000F, d);
        d = b();
        d.u16(0);
        rec(o, 0x0011, d);
        d = b();
        d.u16(1);
        rec(o, 0x005F, d);
        d = b();
        d.u16(8);
        rec(o, 0x0055, d);
        int maxR = Math.min(s.usedMaxRow(), 65535), maxC = Math.min(s.usedMaxCol(), 255);
        // column info
        for (int c = 0; c <= maxC; c++) {
            Float w = s.colWidths.get(c);
            boolean hid = s.hiddenCols.contains(c);
            if (w == null && !hid) continue;
            d = b();
            d.u16(c);
            d.u16(c);
            d.u16(w == null ? 2340 : (int) Math.max(0, Math.min(65535, (w - 12) / 10.0 * 256)));
            d.u16(15);
            d.u16(hid ? 1 : 0);
            d.u16(0);
            rec(o, 0x007D, d);
        }
        d = b();
        d.u32(0);
        d.u32(maxR + 1);
        d.u16(0);
        d.u16(maxC + 1);
        d.u16(0);
        rec(o, 0x0200, d);
        // collect rows
        Map<Integer, List<Long>> rows = new java.util.TreeMap<>();
        for (Long k : s.snapshotKeys()) {
            int r = Sheet.rowOf(k), c = Sheet.colOf(k);
            if (r > 65535 || c > 255) {
                Cell x = s.getIfPresent(r, c);
                if (x != null && !x.isEmpty()) droppedCells++;
                continue;
            }
            rows.computeIfAbsent(r, z -> new ArrayList<>()).add(k);
        }
        for (Integer r : s.rowHeights.keySet()) if (r <= 65535) rows.computeIfAbsent(r, z -> new ArrayList<>());
        for (Integer r : s.hiddenRows) if (r <= 65535) rows.computeIfAbsent(r, z -> new ArrayList<>());
        PtgCompiler.Ctx cx = ctx();
        for (Map.Entry<Integer, List<Long>> e : rows.entrySet()) {
            int r = e.getKey();
            List<Long> keys = e.getValue();
            java.util.Collections.sort(keys, (a, c) -> Integer.compare(Sheet.colOf(a), Sheet.colOf(c)));
            int first = keys.isEmpty() ? 0 : Sheet.colOf(keys.get(0)), last = keys.isEmpty() ? 0 : Sheet.colOf(keys.get(keys.size() - 1)) + 1;
            Float h = s.rowHeights.get(r);
            boolean hid = s.hiddenRows.contains(r);
            d = b();
            d.u16(r);
            d.u16(first);
            d.u16(last);
            d.u16(h == null ? 0x00FF : (int) Math.min(8190, Math.round(h / 2.5 * 20)));
            d.u16(0);
            d.u16(0);
            d.u32(0x00000100L | (hid ? 0x20 : 0) | (h != null ? 0x40 : 0));
            rec(o, 0x0208, d);
            for (Long k : keys) cell(o, s, r, Sheet.colOf(k), s.getIfPresent(r, Sheet.colOf(k)), cx);
        }
        // merged cells (at most 1027 per record)
        List<int[]> merges = new ArrayList<>();
        for (int[] m : s.merges) if (m[2] <= 65535 && m[3] <= 255) merges.add(m);
        for (int i = 0; i < merges.size(); i += 1027) {
            int n = Math.min(1027, merges.size() - i);
            d = b();
            d.u16(n);
            for (int k = 0; k < n; k++) {
                int[] m = merges.get(i + k);
                d.u16(m[0]);
                d.u16(m[2]);
                d.u16(m[1]);
                d.u16(m[3]);
            }
            rec(o, 0x00E5, d);
        }
        d = b(); // WINDOW2
        boolean frozen = s.freezeRows > 0 || s.freezeCols > 0;
        d.u16(0x0000 | (s.showFormulas ? 1 : 0) | (s.showGrid ? 2 : 0) | (s.showHeadings ? 4 : 0) | (frozen ? 0x0108 : 0) | 0x0010 | 0x0020 | (index == firstVisibleIndex() ? 0x0600 : 0));
        d.u16(0);
        d.u16(0);
        d.u16(0x40);
        d.u32(0);
        d.u16(0);
        d.u16(100);
        d.u32(0);
        rec(o, 0x023E, d);
        if (frozen) {
            d = b();
            d.u16(s.freezeCols);
            d.u16(s.freezeRows);
            d.u16(s.freezeRows);
            d.u16(s.freezeCols);
            d.u8(s.freezeRows > 0 && s.freezeCols > 0 ? 0 : s.freezeRows > 0 ? 2 : 1);
            d.u8(0);
            rec(o, 0x0041, d);
        }
        rec(o, 0x000A, b());
        return o.toByteArray();
    }

    private int firstVisibleIndex() {
        for (int i = 0; i < wb.sheets.size(); i++) if (!wb.sheets.get(i).hidden) return i;
        return 0;
    }

    private void cell(Buf o, Sheet s, int r, int c, Cell cell, PtgCompiler.Ctx cx) {
        if (cell == null) return;
        int xf = xfOf(cell);
        Buf d = b();
        if (cell.isEmpty()) {
            if (xf == 15) return;
            d.u16(r);
            d.u16(c);
            d.u16(xf);
            rec(o, 0x0201, d);
            return;
        }
        if (cell.isFormula()) {
            byte[] tokens = PtgCompiler.compile(cell.rawContent, cx, false);
            if (tokens != null && tokens.length < 8000) {
                d.u16(r);
                d.u16(c);
                d.u16(xf);
                String strResult = null;
                if (cell.error != null) {
                    d.u8(2);
                    d.u8(0);
                    d.u8(errCode(cell.error));
                    d.u8(0);
                    d.u16(0);
                    d.u16(0xFFFF);
                } else if (cell.isBool) {
                    d.u8(1);
                    d.u8(0);
                    d.u8(cell.computedNumber != 0 ? 1 : 0);
                    d.u8(0);
                    d.u16(0);
                    d.u16(0xFFFF);
                } else if (cell.isNumeric) {
                    d.f64(cell.computedNumber);
                } else {
                    strResult = cell.computedText == null ? "" : cell.computedText;
                    d.u8(0);
                    d.u8(0);
                    d.u32(0);
                    d.u16(0xFFFF);
                }
                d.u16(0x0002); // recalculate when opened
                d.u32(0);
                d.u16(tokens.length);
                d.bytes(tokens);
                rec(o, 0x0006, d);
                if (strResult != null) {
                    Buf st = b();
                    st.str(strResult.length() > 32000 ? strResult.substring(0, 32000) : strResult, true);
                    rec(o, 0x0207, st);
                }
                return;
            }
            formulasAsValues++;
        }
        d.u16(r);
        d.u16(c);
        d.u16(xf);
        if (cell.error != null) {
            d.u8(errCode(cell.error));
            d.u8(1);
            rec(o, 0x0205, d);
        } else if (cell.isBool) {
            d.u8(cell.computedNumber != 0 ? 1 : 0);
            d.u8(0);
            rec(o, 0x0205, d);
        } else if (cell.isNumeric) {
            d.f64(cell.computedNumber);
            rec(o, 0x0203, d);
        } else {
            String t = cell.isFormula() ? (cell.computedText == null ? "" : cell.computedText) : cell.rawContent;
            d.u32(sstOf(t.length() > 32000 ? t.substring(0, 32000) : t));
            rec(o, 0x00FD, d);
        }
    }

    private static int errCode(String e) {
        switch (e) {
            case "#NULL!": return 0x00;
            case "#DIV/0!": return 0x07;
            case "#REF!": return 0x17;
            case "#NAME?": return 0x1D;
            case "#NUM!": return 0x24;
            case "#N/A": return 0x2A;
            default: return 0x0F;
        }
    }
}
