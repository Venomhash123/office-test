package com.officelite.app.core;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Reads binary Excel workbooks (.xlsb, BIFF12): values, text, dates, number formats, formulas (common ones; the rest keep their
 * saved value), fonts, fills, borders, alignment, merged cells, widths, heights, hidden rows/columns/sheets. Everything else is
 * skipped without failing.
 */
public final class XlsbReader {
    private static final Charset U16 = Charset.forName("UTF-16LE");

    private final List<String> sst = new ArrayList<>();
    private final Map<Integer, String> fmts = new HashMap<>();
    private final List<int[]> fonts = new ArrayList<>();   // {height, flags, bold, underline, color}
    private final List<String> fontNames = new ArrayList<>();
    private final List<Integer> fills = new ArrayList<>();
    private final List<int[]> borders = new ArrayList<>(); // {top, topc, left, leftc, bottom, bottomc, right, rightc}
    private final List<int[]> xfs = new ArrayList<>();     // {fmt, font, fill, border, alc, alcV, wrap, locked, hidden, rot, indent}
    private final List<int[]> xti = new ArrayList<>();
    private final List<String> sheetNames = new ArrayList<>();
    private boolean date1904;

    // ---- record reader ----
    private static final class R {
        final byte[] d;
        int p;
        int id, len, start;

        R(byte[] d) {
            this.d = d;
        }

        boolean next() {
            if (p >= d.length) return false;
            int b = d[p++] & 0xFF;
            id = b & 0x7F;
            if ((b & 0x80) != 0 && p < d.length) id |= (d[p++] & 0x7F) << 7;
            int l = 0, shift = 0;
            for (int i = 0; i < 4 && p < d.length; i++) {
                int x = d[p++] & 0xFF;
                l |= (x & 0x7F) << shift;
                shift += 7;
                if ((x & 0x80) == 0) break;
            }
            len = l;
            start = p;
            if (start + len > d.length) len = d.length - start;
            p = start + len;
            return true;
        }

        int u8(int o) {
            return d[start + o] & 0xFF;
        }

        int u16(int o) {
            return u8(o) | u8(o + 1) << 8;
        }

        int i32(int o) {
            return u16(o) | u16(o + 2) << 16;
        }

        double f64(int o) {
            long v = 0;
            for (int i = 7; i >= 0; i--) v = v << 8 | u8(o + i);
            return Double.longBitsToDouble(v);
        }

        /** XLWideString at offset o; returns the string, the length in bytes goes to used[0]. */
        String wide(int o, int[] used) {
            int n = i32(o);
            if (n < 0 || (long) o + 4 + (long) n * 2 > len) n = Math.max(0, Math.min(Math.max(n, 0), (len - o - 4) / 2));
            String s = new String(d, start + o + 4, n * 2, U16);
            if (used != null) used[0] = 4 + n * 2;
            return s;
        }
    }

    private static byte[] bytes(ZipFile zf, String name) throws IOException {
        ZipEntry e = zf.getEntry(name);
        if (e == null) return null;
        try (InputStream in = zf.getInputStream(e)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] b = new byte[65536];
            int n;
            while ((n = in.read(b)) != -1) bo.write(b, 0, n);
            return bo.toByteArray();
        }
    }

    public Workbook read(File f) throws IOException {
        try (ZipFile zf = new ZipFile(f)) {
            byte[] wbb = bytes(zf, "xl/workbook.bin");
            if (wbb == null) throw new IOException("Not an .xlsb file (xl/workbook.bin missing)");
            Map<String, String> rels = new HashMap<>();
            byte[] rb = bytes(zf, "xl/_rels/workbook.bin.rels");
            if (rb != null) {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("<Relationship\\s[^>]*>").matcher(new String(rb, "UTF-8"));
                while (m.find()) {
                    String t = m.group();
                    String id = attr(t, "Id"), target = attr(t, "Target");
                    if (id != null && target != null) rels.put(id, target);
                }
            }
            List<String[]> sheets = new ArrayList<>(); // {name, path, state}
            R r = new R(wbb);
            while (r.next()) {
                switch (r.id) {
                    case 153: // BrtWbProp
                        date1904 = (r.i32(0) & 1) != 0;
                        break;
                    case 156: { // BrtBundleSh
                        int state = r.i32(0);
                        int[] u = new int[1];
                        String rid = r.wide(8, u);
                        String name = r.wide(8 + u[0], null);
                        String target = rels.get(rid);
                        sheets.add(new String[]{name, target == null ? null : target.startsWith("/") ? target.substring(1) : "xl/" + target, Integer.toString(state)});
                        sheetNames.add(name);
                        break;
                    }
                    case 362: { // BrtExternSheet
                        int n = r.i32(0);
                        for (int i = 0; i < n && 4 + i * 12 + 11 < r.len; i++) xti.add(new int[]{r.i32(4 + i * 12), r.i32(8 + i * 12), r.i32(12 + i * 12)});
                        break;
                    }
                    default:
                }
            }
            byte[] sb = bytes(zf, "xl/sharedStrings.bin");
            if (sb != null) readSst(sb);
            byte[] st = bytes(zf, "xl/styles.bin");
            if (st != null) readStyles(st);
            Workbook wb = new Workbook(true);
            wb.needsRecalc = true;
            for (String[] s : sheets) {
                byte[] data = s[1] == null ? null : bytes(zf, s[1]);
                if (data == null) continue;
                Sheet sh = readSheet(s[0], data);
                sh.hidden = !s[2].equals("0");
                wb.sheets.add(sh);
            }
            if (wb.sheets.isEmpty()) wb.sheets.add(new Sheet("Sheet1", Workbook.MAX_ROWS, Workbook.MAX_COLS));
            boolean vis = false;
            for (Sheet s : wb.sheets) if (!s.hidden) vis = true;
            if (!vis) wb.sheets.get(0).hidden = false;
            return wb;
        }
    }

    private static String attr(String tag, String name) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\b" + name + "=\"([^\"]*)\"").matcher(tag);
        return m.find() ? m.group(1).replace("&amp;", "&") : null;
    }

    private void readSst(byte[] b) {
        R r = new R(b);
        while (r.next()) {
            if (r.id == 19) sst.add(r.wide(1, null));
        }
    }

    private static int color(R r, int o) {
        int f = r.u8(o), type = f >> 1;
        if (type == 2) return 0xFF000000 | r.u8(o + 4) << 16 | r.u8(o + 5) << 8 | r.u8(o + 6);
        return 0;
    }

    private void readStyles(byte[] b) {
        R r = new R(b);
        boolean inCellXfs = false;
        while (r.next()) {
            switch (r.id) {
                case 44: // BrtFmt
                    fmts.put(r.u16(0), r.wide(2, null));
                    break;
                case 43: { // BrtFont
                    int[] f = new int[5];
                    f[0] = r.u16(0) / 20;
                    f[1] = r.u16(2);
                    f[2] = r.u16(4) >= 600 ? 1 : 0;
                    f[3] = r.u8(8) != 0 ? 1 : 0;
                    f[4] = color(r, 12);
                    fonts.add(f);
                    fontNames.add(r.len > 25 ? r.wide(21, null) : "");
                    break;
                }
                case 45: // BrtFill
                    fills.add(r.i32(0) == 1 ? color(r, 4) : 0);
                    break;
                case 46: { // BrtBorder: top, bottom, left, right
                    int[] bd = new int[8];
                    int[][] order = {{0, 1}, {4, 5}, {2, 3}, {6, 7}}; // top, left, bottom, right in our order
                    int[] srcOrder = {1, 3, 2, 4}; // position in file: top=1, bottom=2, left=3, right=4 -> mapped below
                    int[] ours = {0, 2, 1, 3}; // ours: top, left, bottom, right = file index top(0), left(2), bottom(1), right(3)
                    for (int i = 0; i < 4; i++) {
                        int fi = ours[i];
                        int o = 1 + fi * 10;
                        if (o + 10 > r.len) break;
                        bd[i * 2] = borderStyle(r.u16(o + 8));
                        bd[i * 2 + 1] = color(r, o);
                    }
                    borders.add(bd);
                    break;
                }
                case 617: inCellXfs = true; break;
                case 618: inCellXfs = false; break;
                case 47: { // BrtXF
                    if (!inCellXfs) break;
                    int[] x = new int[11];
                    x[0] = r.u16(2);
                    x[1] = r.u16(4);
                    x[2] = r.u16(6);
                    x[3] = r.u16(8);
                    x[9] = r.u8(10);
                    x[10] = r.u8(11) & 0x0F;
                    int a = r.u8(12), b2 = r.u8(13);
                    x[4] = a & 7;
                    x[5] = (a >> 3) & 7;
                    x[6] = (a >> 6) & 1;
                    x[7] = (b2 & 0x10) != 0 ? 1 : 0; // locked
                    x[8] = (b2 & 0x20) != 0 ? 1 : 0; // hidden
                    xfs.add(x);
                    break;
                }
                default:
            }
        }
    }

    private static int borderStyle(int s) {
        switch (s) {
            case 1: return 1;
            case 2: return 2;
            case 5: return 3;
            case 3: case 8: case 9: case 10: case 11: case 12: case 13: return 4;
            case 4: case 7: return 5;
            case 6: return 6;
            default: return 0;
        }
    }

    private void applyXf(Cell cell, int xfi) {
        if (xfi < 0 || xfi >= xfs.size()) return;
        int[] x = xfs.get(xfi);
        // number format
        cell.numFmt("");
        int id = x[0];
        switch (id) {
            case 0: cell.format = CellFormat.GENERAL; break;
            case 1: cell.format = CellFormat.INTEGER; break;
            case 2: cell.format = CellFormat.NUMBER; break;
            case 10: cell.format = CellFormat.PERCENTAGE; break;
            case 14: cell.format = CellFormat.DATE; break;
            case 49: cell.format = CellFormat.TEXT; break;
            case 5: case 6: case 7: case 8: case 41: case 42: case 43: case 44: cell.format = CellFormat.CURRENCY; break;
            default: {
                String code = fmts.get(id);
                if (code == null) {
                    if (id >= 15 && id <= 22) code = id == 15 ? "d-mmm-yy" : id == 16 ? "d-mmm" : id == 17 ? "mmm-yy" : id == 18 ? "h:mm AM/PM" : id == 19 ? "h:mm:ss AM/PM" : id == 20 ? "h:mm" : id == 21 ? "h:mm:ss" : "m/d/yyyy h:mm";
                    else if (id == 3) code = "#,##0";
                    else if (id == 4) code = "#,##0.00";
                    else if (id == 9) code = "0%";
                    else if (id == 45) code = "mm:ss";
                    else if (id == 46) code = "[h]:mm:ss";
                }
                if (code == null || code.equalsIgnoreCase("general")) cell.format = CellFormat.GENERAL;
                else if (code.equals("@")) cell.format = CellFormat.TEXT;
                else if (code.equals("hh:mm:ss")) cell.format = CellFormat.TIME;
                else {
                    cell.format = CellFormat.CUSTOM;
                    cell.numFmt(code);
                }
            }
        }
        if (x[1] >= 0 && x[1] < fonts.size()) {
            int[] f = fonts.get(x[1]);
            cell.bold(f[2] != 0);
            cell.italic((f[1] & 2) != 0);
            cell.strike((f[1] & 8) != 0);
            cell.underline(f[3] != 0);
            cell.fontSize(f[0] == 10 || f[0] == 11 ? 0 : f[0]);
            if (f[4] != 0 && f[4] != 0xFF000000) cell.textColor(f[4]);
            String nm = fontNames.get(x[1]);
            if (nm != null && !nm.isEmpty() && !nm.equalsIgnoreCase("Calibri") && !nm.equalsIgnoreCase("Arial")) cell.fontName(nm);
        }
        if (x[2] >= 2 && x[2] < fills.size() && fills.get(x[2]) != 0) cell.bgColor(fills.get(x[2]));
        if (x[3] > 0 && x[3] < borders.size()) {
            int[] bd = borders.get(x[3]);
            for (int side = 0; side < 4; side++) if (bd[side * 2] != 0) cell.setSide(side, bd[side * 2], bd[side * 2 + 1]);
        }
        int h = x[4];
        cell.hAlign(h == 1 ? 1 : h == 2 || h == 6 ? 2 : h == 3 ? 3 : h == 4 || h == 5 ? 4 : 0);
        int v = x[5];
        cell.vAlign(v == 0 ? 1 : v == 1 ? 2 : v == 2 ? 3 : 0);
        cell.wrap(x[6] != 0);
        cell.indent(x[10]);
        cell.unlocked(x[7] == 0);
        cell.formulaHidden(x[8] != 0);
    }

    private boolean isDate(int xfi) {
        if (xfi < 0 || xfi >= xfs.size()) return false;
        int id = xfs.get(xfi)[0];
        if (id >= 14 && id <= 22 || id >= 45 && id <= 47) return true;
        String c = fmts.get(id);
        return c != null && NumFmt.isDateCode(c);
    }

    private static String num(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) return Long.toString((long) v);
        return Double.toString(v);
    }

    private Sheet readSheet(String name, byte[] data) {
        // first pass: dimensions
        int maxRow = 0, maxCol = 0;
        R r = new R(data);
        while (r.next()) {
            if (r.id == 148 && r.len >= 16) {
                maxRow = r.i32(4);
                maxCol = r.i32(12);
                break;
            }
            if (r.id == 145) break;
        }
        Sheet sh = new Sheet(name.length() > 31 ? name.substring(0, 31) : name, Math.max(Workbook.MAX_ROWS, maxRow + 2), Math.max(Workbook.MAX_COLS, maxCol + 2));
        final int rows = sh.rowCount, cols = sh.colCount;
        r = new R(data);
        int row = 0;
        while (r.next()) {
            try {
                switch (r.id) {
                    case 0: { // BrtRowHdr
                        row = r.i32(0);
                        int ht = r.u16(8);
                        int fl = r.len > 11 ? r.u8(11) : 0;
                        if (row < rows) {
                            if ((fl & 0x10) != 0) sh.hiddenRows.add(row);
                            else if ((fl & 0x20) != 0 && ht > 0) sh.rowHeights.put(row, (float) Math.max(12, Math.min(400, ht / 20.0 * 2.5)));
                        }
                        break;
                    }
                    case 1: // blank
                        blank(sh, row, r.i32(0), r.u16(4) | r.u8(6) << 16, rows, cols);
                        break;
                    case 2: { // RK
                        int rk = r.i32(8);
                        double v = (rk & 2) != 0 ? (rk >> 2) : Double.longBitsToDouble(((long) (rk & 0xFFFFFFFC)) << 32);
                        if ((rk & 1) != 0) v /= 100;
                        number(sh, row, r.i32(0), r.u16(4) | r.u8(6) << 16, v, rows, cols);
                        break;
                    }
                    case 3: // error
                        special(sh, row, r.i32(0), r.u16(4) | r.u8(6) << 16, err(r.u8(8)), true, rows, cols);
                        break;
                    case 4:
                        special(sh, row, r.i32(0), r.u16(4) | r.u8(6) << 16, r.u8(8) != 0 ? "TRUE" : "FALSE", false, rows, cols);
                        break;
                    case 5:
                        number(sh, row, r.i32(0), r.u16(4) | r.u8(6) << 16, r.f64(8), rows, cols);
                        break;
                    case 6:
                        text(sh, row, r.i32(0), r.u16(4) | r.u8(6) << 16, r.wide(8, null), rows, cols);
                        break;
                    case 7: {
                        int i = r.i32(8);
                        if (i >= 0 && i < sst.size()) text(sh, row, r.i32(0), r.u16(4) | r.u8(6) << 16, sst.get(i), rows, cols);
                        break;
                    }
                    case 8: case 9: case 10: case 11:
                        formula(sh, r, row, rows, cols);
                        break;
                    case 60: { // ColInfo
                        int c0 = r.i32(0), c1 = r.i32(4), w = r.i32(8);
                        boolean hid = (r.u16(16) & 1) != 0;
                        for (int c = c0; c <= c1 && c < cols && c - c0 < 300; c++) {
                            if (hid) sh.hiddenCols.add(c);
                            else if (w > 0) {
                                float dp = (float) Math.max(20, Math.min(600, w / 256.0 * 10 + 12));
                                if (Math.abs(dp - 96.3f) > 3f) sh.colWidths.put(c, dp);
                            }
                        }
                        break;
                    }
                    case 176: { // MergeCell
                        int r0 = r.i32(0), r1 = r.i32(4), c0 = r.i32(8), c1 = r.i32(12);
                        if (r1 < rows && c1 < cols) sh.merges.add(new int[]{r0, c0, r1, c1});
                        break;
                    }
                    default:
                }
            } catch (RuntimeException e) {
                // a damaged record is skipped
            }
        }
        return sh;
    }

    private static String err(int code) {
        switch (code) {
            case 0x00: return "#NULL!";
            case 0x07: return "#DIV/0!";
            case 0x0F: return "#VALUE!";
            case 0x17: return "#REF!";
            case 0x1D: return "#NAME?";
            case 0x24: return "#NUM!";
            case 0x2A: return "#N/A";
            default: return "#VALUE!";
        }
    }

    private Cell put(Sheet sh, int r, int c, int xf, String raw, int rows, int cols) {
        if (r >= rows || c >= cols || r < 0 || c < 0) return null;
        sh.setRawContent(r, c, raw);
        Cell cell = sh.getIfPresent(r, c);
        if (cell != null) applyXf(cell, xf);
        return cell;
    }

    private void number(Sheet sh, int r, int c, int xf, double v, int rows, int cols) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return;
        put(sh, r, c, xf, num(date1904 && isDate(xf) ? v + 1462 : v), rows, cols);
    }

    private void text(Sheet sh, int r, int c, int xf, String s, int rows, int cols) {
        Cell cell = put(sh, r, c, xf, s, rows, cols);
        if (cell != null && cell.format != CellFormat.TEXT && XlsReader.looksLikeValue(s)) cell.format = CellFormat.TEXT;
    }

    private void special(Sheet sh, int r, int c, int xf, String t, boolean err, int rows, int cols) {
        Cell cell = put(sh, r, c, xf, t, rows, cols);
        if (cell != null && err) {
            cell.error = t;
            cell.computedText = t;
            cell.isNumeric = false;
        }
    }

    private void blank(Sheet sh, int r, int c, int xf, int rows, int cols) {
        if (r >= rows || c >= cols || xf <= 0 || xf >= xfs.size()) return;
        Cell cell = new Cell();
        applyXf(cell, xf);
        if (cell.hasStyle()) sh.set(r, c, cell);
    }

    private void formula(Sheet sh, R r, int row, int rows, int cols) {
        int col = r.i32(0), xf = r.u16(4) | r.u8(6) << 16;
        int after; // offset after the cached value
        String cached;
        boolean isErr = false, isStr = false;
        switch (r.id) {
            case 8: {
                int[] u = new int[1];
                cached = r.wide(8, u);
                after = 8 + u[0];
                isStr = true;
                break;
            }
            case 9:
                cached = num(r.f64(8));
                after = 16;
                break;
            case 10:
                cached = r.u8(8) != 0 ? "TRUE" : "FALSE";
                after = 9;
                break;
            default:
                cached = err(r.u8(8));
                isErr = true;
                after = 9;
        }
        int o = after + 2;
        String f = null;
        try {
            int cce = r.i32(o);
            if (cce > 0 && o + 4 + cce <= r.len) f = decompile(r, o + 4, cce);
        } catch (RuntimeException e) {
            f = null;
        }
        if (f != null) {
            put(sh, row, col, xf, "=" + f, rows, cols);
        } else if (isStr) {
            text(sh, row, col, xf, cached, rows, cols);
        } else if (isErr || r.id == 10) {
            special(sh, row, col, xf, cached, isErr, rows, cols);
        } else {
            double v = Double.parseDouble(cached);
            number(sh, row, col, xf, v, rows, cols);
        }
    }

    private static String cell(int row, int cw) {
        boolean rowRel = (cw & 0x8000) != 0, colRel = (cw & 0x4000) != 0;
        return (colRel ? "" : "$") + Sheet.colToLetters(cw & 0x3FFF) + (rowRel ? "" : "$") + (row + 1);
    }

    private String prefix(int ixti) {
        if (ixti < 0 || ixti >= xti.size()) throw new IllegalStateException("ixti");
        int[] x = xti.get(ixti);
        if (x[1] != x[2] || x[1] < 0 || x[1] >= sheetNames.size()) throw new IllegalStateException("3d");
        String n = sheetNames.get(x[1]);
        return (n.matches("[A-Za-z_][A-Za-z0-9_.]*") ? n : "'" + n.replace("'", "''") + "'") + "!";
    }

    private static final String[] BIN = {null, null, null, "+", "-", "*", "/", "^", "&", "<", "<=", "=", ">=", ">", "<>", " ", ",", ":"};

    private String decompile(R r, int off, int cce) {
        int p = off, end = off + cce;
        List<String> st = new ArrayList<>();
        while (p < end) {
            int ptg = r.u8(p++);
            int base = ptg >= 0x20 ? ((ptg & 0x1F) | 0x20) : ptg;
            if (ptg >= 3 && ptg <= 0x11) {
                String b = st.remove(st.size() - 1), a = st.remove(st.size() - 1);
                st.add(a + BIN[ptg] + b);
                continue;
            }
            switch (base) {
                case 0x12: st.add("+" + st.remove(st.size() - 1)); break;
                case 0x13: st.add("-" + st.remove(st.size() - 1)); break;
                case 0x14: st.add(st.remove(st.size() - 1) + "%"); break;
                case 0x15: st.add("(" + st.remove(st.size() - 1) + ")"); break;
                case 0x16: st.add(""); break;
                case 0x17: {
                    int n = r.u16(p);
                    String s = new String(r.d, r.start + p + 2, n * 2, U16);
                    p += 2 + n * 2;
                    st.add("\"" + s.replace("\"", "\"\"") + "\"");
                    break;
                }
                case 0x19: {
                    int type = r.u8(p), data = r.u16(p + 1);
                    p += 3;
                    if ((type & 0x04) != 0) p += (data + 1) * 4;
                    else if ((type & 0x10) != 0) st.add("SUM(" + st.remove(st.size() - 1) + ")");
                    break;
                }
                case 0x1C: st.add(err(r.u8(p++))); break;
                case 0x1D: st.add(r.u8(p++) != 0 ? "TRUE" : "FALSE"); break;
                case 0x1E: st.add(Integer.toString(r.u16(p))); p += 2; break;
                case 0x1F: st.add(num(r.f64(p))); p += 8; break;
                case 0x21: {
                    int id = r.u16(p);
                    p += 2;
                    if (id >= XlsReader.FN.length || XlsReader.FN[id] == null || XlsReader.FIXED[id] < 0) throw new IllegalStateException("fn");
                    st.add(call(XlsReader.FN[id], st, XlsReader.FIXED[id]));
                    break;
                }
                case 0x22: {
                    int n = r.u8(p) & 0x7F, id = r.u16(p + 1) & 0x7FFF;
                    p += 3;
                    if (id >= XlsReader.FN.length || XlsReader.FN[id] == null) throw new IllegalStateException("fn");
                    st.add(call(XlsReader.FN[id], st, n));
                    break;
                }
                case 0x24: st.add(cell(r.i32(p), r.u16(p + 4))); p += 6; break;
                case 0x25:
                    st.add(cell(r.i32(p), r.u16(p + 8)) + ":" + cell(r.i32(p + 4), r.u16(p + 10)));
                    p += 12;
                    break;
                case 0x3A: st.add(prefix(r.u16(p)) + cell(r.i32(p + 2), r.u16(p + 6))); p += 8; break;
                case 0x3B:
                    st.add(prefix(r.u16(p)) + cell(r.i32(p + 2), r.u16(p + 10)) + ":" + cell(r.i32(p + 6), r.u16(p + 12)));
                    p += 14;
                    break;
                default:
                    throw new IllegalStateException("token " + ptg);
            }
        }
        if (st.size() != 1) throw new IllegalStateException("stack");
        return st.get(0);
    }

    private static String call(String name, List<String> st, int n) {
        if (n > st.size()) throw new IllegalStateException("args");
        List<String> args = new ArrayList<>(st.subList(st.size() - n, st.size()));
        for (int i = 0; i < n; i++) st.remove(st.size() - 1);
        StringBuilder sb = new StringBuilder(name).append('(');
        for (int i = 0; i < args.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(args.get(i));
        }
        return sb.append(')').toString();
    }
}
