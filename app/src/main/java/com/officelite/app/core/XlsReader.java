package com.officelite.app.core;

import java.io.IOException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads old binary Excel files (.xls, BIFF8; BIFF5 text cells too): values, text, dates and number formats, formulas
 * (shared formulas included), fonts, fills, borders, alignment, merged cells, column widths, row heights, hidden rows/columns
 * and sheets. Features that are not understood (charts, macros, pictures, array constants...) are skipped, never fatal: a
 * formula that cannot be translated keeps its saved result as a plain value.
 */
public final class XlsReader {
    private static final Charset LATIN1 = Charset.forName("ISO-8859-1");
    private byte[] wbs;            // the workbook stream
    private boolean date1904;
    private int biff = 8;
    private Charset ansi = Charset.forName("windows-1252");

    private final List<String> sst = new ArrayList<>();
    private final Map<Integer, String> fmtCodes = new HashMap<>();
    private final List<int[]> fonts = new ArrayList<>(); // {size, bold, italic, underline, strike, colorIdx}
    private final List<String> fontNames = new ArrayList<>();
    private final List<int[]> xfs = new ArrayList<>();   // see readXf
    private final int[] palette = DEFAULT_PALETTE.clone();
    private final List<int[]> xti = new ArrayList<>();   // {supbook, firstSheet, lastSheet}
    private final List<Boolean> supInternal = new ArrayList<>();
    private final List<String> names = new ArrayList<>();
    private final List<String> sheetNames = new ArrayList<>();

    private static final int[] DEFAULT_PALETTE = new int[64];

    static {
        int[] p = {0x000000, 0xFFFFFF, 0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0xFF00FF, 0x00FFFF, 0x800000, 0x008000, 0x000080, 0x808000,
                0x800080, 0x008080, 0xC0C0C0, 0x808080, 0x9999FF, 0x993366, 0xFFFFCC, 0xCCFFFF, 0x660066, 0xFF8080, 0x0066CC, 0xCCCCFF,
                0x000080, 0xFF00FF, 0xFFFF00, 0x00FFFF, 0x800080, 0x800000, 0x008080, 0x0000FF, 0x00CCFF, 0xCCFFFF, 0xCCFFCC, 0xFFFF99,
                0x99CCFF, 0xFF99CC, 0xCC99FF, 0xFFCC99, 0x3366FF, 0x33CCCC, 0x99CC00, 0xFFCC00, 0xFF9900, 0xFF6600, 0x666699, 0x969696,
                0x003366, 0x339966, 0x003300, 0x333300, 0x993300, 0x993366, 0x333399, 0x333333};
        // palette indexes 8..63
        for (int i = 0; i < 8; i++) DEFAULT_PALETTE[i] = p[i];
        for (int i = 0; i < p.length; i++) DEFAULT_PALETTE[8 + i] = p[i];
    }

    private static final class Sheetinfo {
        String name;
        int offset, hidden, type;
    }

    public Workbook read(byte[] file) throws IOException {
        OleReader ole = new OleReader(file);
        wbs = ole.stream("Workbook", "Book");
        if (wbs == null || wbs.length < 8) throw new IOException("No workbook stream in this .xls file");
        // pass 1: globals
        List<Sheetinfo> sheets = new ArrayList<>();
        int pos = 0;
        int depth = 0;
        int firstSheetPos = -1;
        while (pos + 4 <= wbs.length) {
            int id = u16(pos), len = u16(pos + 2);
            int d = pos + 4;
            if (d + len > wbs.length) break;
            if (id == 0x0809) {
                if (depth == 0 && len >= 4) biff = u16(d) >= 0x0600 ? 8 : 5;
                depth++;
            } else if (id == 0x000A) {
                depth--;
                if (depth <= 0) {
                    firstSheetPos = d + len;
                    break;
                }
            } else if (depth == 1) {
                globalRecord(id, d, len, pos, sheets);
            }
            pos = d + len;
        }
        Workbook wb = new Workbook(true);
        wb.needsRecalc = true;
        for (Sheetinfo si : sheets) {
            if (si.type != 0) continue; // chart sheets, macro sheets
            Sheet sh = readSheet(si);
            sh.hidden = si.hidden != 0;
            wb.sheets.add(sh);
        }
        if (wb.sheets.isEmpty()) wb.sheets.add(new Sheet("Sheet1", Workbook.MAX_ROWS, Workbook.MAX_COLS));
        boolean anyVisible = false;
        for (Sheet s : wb.sheets) if (!s.hidden) anyVisible = true;
        if (!anyVisible) wb.sheets.get(0).hidden = false;
        return wb;
    }

    // ---------------- low level ----------------

    private int u16(int o) {
        return (wbs[o] & 0xFF) | (wbs[o + 1] & 0xFF) << 8;
    }

    private static int u16(byte[] b, int o) {
        return (b[o] & 0xFF) | (b[o + 1] & 0xFF) << 8;
    }

    private int u32(int o) {
        return u16(o) | u16(o + 2) << 16;
    }

    private double f64(int o) {
        long v = 0;
        for (int i = 7; i >= 0; i--) v = v << 8 | (wbs[o + i] & 0xFF);
        return Double.longBitsToDouble(v);
    }

    /** A BIFF8 string: cch (1 or 2 bytes), flags, chars. Returns {string, bytesUsed} through the holder. */
    private String uniString(int o, boolean cch16, int[] used) {
        int cch = cch16 ? u16(o) : wbs[o] & 0xFF;
        int p = o + (cch16 ? 2 : 1);
        int flags = wbs[p++] & 0xFF;
        boolean wide = (flags & 1) != 0, rich = (flags & 8) != 0, ext = (flags & 4) != 0;
        int runs = 0, extLen = 0;
        if (rich) {
            runs = u16(p);
            p += 2;
        }
        if (ext) {
            extLen = u32(p);
            p += 4;
        }
        String s;
        if (wide) {
            s = new String(wbs, p, Math.min(cch * 2, wbs.length - p), Charset.forName("UTF-16LE"));
            p += cch * 2;
        } else {
            s = new String(wbs, p, Math.min(cch, wbs.length - p), biff >= 8 ? LATIN1 : ansi);
            p += cch;
        }
        p += runs * 4 + extLen;
        if (used != null) used[0] = p - o;
        return s;
    }

    private static final String[] ERR = {"#NULL!", "#DIV/0!", "#VALUE!", "#REF!", "#NAME?", "#NUM!", "#N/A"};

    private static String errName(int code) {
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

    // ---------------- globals ----------------

    private void globalRecord(int id, int d, int len, int recPos, List<Sheetinfo> sheets) {
        try {
            switch (id) {
                case 0x0042: { // CODEPAGE
                    int cp = u16(d);
                    try {
                        ansi = Charset.forName(cp == 1200 || cp == 1252 ? "windows-1252" : cp == 10000 ? "MacRoman" : "windows-" + cp);
                    } catch (Exception e) {
                        ansi = Charset.forName("windows-1252");
                    }
                    break;
                }
                case 0x0022:
                    date1904 = u16(d) == 1;
                    break;
                case 0x0085: { // BOUNDSHEET
                    Sheetinfo si = new Sheetinfo();
                    si.offset = u32(d);
                    si.hidden = wbs[d + 4] & 3;
                    si.type = wbs[d + 5] & 0xFF;
                    int cch = wbs[d + 6] & 0xFF;
                    if (biff >= 8) {
                        si.name = uniString(d + 6, false, null);
                    } else {
                        si.name = new String(wbs, d + 7, Math.min(cch, len - 7), ansi);
                    }
                    sheets.add(si);
                    sheetNames.add(si.name);
                    break;
                }
                case 0x00FC:
                    readSst(recPos);
                    break;
                case 0x041E: { // FORMAT
                    int idx = u16(d);
                    fmtCodes.put(idx, uniString(d + 2, true, null));
                    break;
                }
                case 0x0031: { // FONT
                    int[] f = new int[6];
                    f[0] = u16(d) / 20;
                    int fl = u16(d + 2);
                    f[2] = (fl & 2) != 0 ? 1 : 0;
                    f[4] = (fl & 8) != 0 ? 1 : 0;
                    f[5] = u16(d + 4);
                    f[1] = u16(d + 6) >= 600 ? 1 : 0;
                    f[3] = (wbs[d + 10] & 0xFF) != 0 ? 1 : 0;
                    fonts.add(f);
                    String nm = "";
                    try {
                        int cch = wbs[d + 14] & 0xFF;
                        nm = biff >= 8 ? uniString(d + 14, false, null) : new String(wbs, d + 15, Math.min(cch, len - 15), ansi);
                    } catch (RuntimeException ignore) {
                    }
                    fontNames.add(nm);
                    break;
                }
                case 0x00E0: { // XF
                    int[] x = new int[12];
                    x[0] = u16(d);               // font
                    x[1] = u16(d + 2);           // format
                    int fl = u16(d + 4);
                    x[2] = (fl & 1) != 0 ? 0 : 1; // unlocked
                    x[3] = (fl & 2) != 0 ? 1 : 0; // formula hidden
                    int al = wbs[d + 6] & 0xFF;
                    x[4] = al & 7;               // horizontal
                    x[5] = (al & 8) != 0 ? 1 : 0; // wrap
                    x[6] = (al >> 4) & 7;        // vertical
                    x[7] = wbs[d + 7] & 0xFF;    // rotation
                    x[8] = wbs[d + 8] & 0x0F;    // indent
                    if (biff >= 8 && len >= 20) {
                        int b = u16(d + 10);
                        x[9] = b;                // border styles (left, right, top, bottom nibbles)
                        long colors = (long) u16(d + 12) | (long) u16(d + 14) << 16 | (long) u16(d + 16) << 32;
                        int bc = u16(d + 12), tb = u16(d + 14), tb2 = u16(d + 16);
                        // border colours: left, right (d+12), top, bottom (d+14)
                        x[10] = (bc & 0x7F) | ((bc >> 7) & 0x7F) << 8 | (tb & 0x7F) << 16 | ((tb >> 7) & 0x7F) << 24;
                        int pat = (tb2 >> 10) & 0x3F; // fill pattern (bits 26-31 of the dword at d+14)
                        int fg = u16(d + 18) & 0x7F;
                        x[11] = pat == 0 ? -1 : fg;
                        if (pat > 1 && pat != 0) x[11] = fg; // patterned fills: use the foreground colour
                    } else {
                        x[11] = -1;
                    }
                    xfs.add(x);
                    break;
                }
                case 0x0092: { // PALETTE
                    int n = u16(d);
                    for (int i = 0; i < n && i < 56 && d + 2 + i * 4 + 3 < d + len + 1; i++) {
                        palette[8 + i] = (wbs[d + 2 + i * 4] & 0xFF) << 16 | (wbs[d + 3 + i * 4] & 0xFF) << 8 | (wbs[d + 4 + i * 4] & 0xFF);
                    }
                    break;
                }
                case 0x01AE: { // SUPBOOK
                    int n = u16(d);
                    boolean internal = len == 4 && (u16(d + 2) == 0x0401);
                    supInternal.add(internal);
                    break;
                }
                case 0x0017: { // EXTERNSHEET
                    int n = u16(d);
                    for (int i = 0; i < n && d + 2 + i * 6 + 5 < d + len + 1; i++) {
                        xti.add(new int[]{u16(d + 2 + i * 6), u16(d + 4 + i * 6), u16(d + 6 + i * 6)});
                    }
                    break;
                }
                case 0x0018: { // NAME (only the text is kept, to write it back in formulas)
                    int cch = wbs[d + 3] & 0xFF;
                    String nm = new String(wbs, d + 15 + 1, 0);
                    int p = d + 14;
                    int flags = wbs[p] & 0xFF;
                    // the name text starts after the fixed 14 bytes and a 1 byte flag
                    boolean wide = (wbs[d + 14] & 1) != 0;
                    if (wide) nm = new String(wbs, d + 15, Math.min(cch * 2, len - 15), Charset.forName("UTF-16LE"));
                    else nm = new String(wbs, d + 15, Math.min(cch, len - 15), ansi);
                    names.add(nm);
                    break;
                }
                default:
            }
        } catch (RuntimeException e) {
            // a damaged record in the globals is skipped
        }
    }

    /** The shared string table, which may be spread over CONTINUE records. */
    private void readSst(int recPos) {
        // gather the SST record and its CONTINUE records
        List<int[]> chunks = new ArrayList<>(); // {start, end}
        int pos = recPos;
        int id = u16(pos), len = u16(pos + 2);
        chunks.add(new int[]{pos + 4, pos + 4 + len});
        pos += 4 + len;
        while (pos + 4 <= wbs.length && u16(pos) == 0x003C) {
            int l = u16(pos + 2);
            chunks.add(new int[]{pos + 4, pos + 4 + l});
            pos += 4 + l;
        }
        int unique = u32(chunks.get(0)[0] + 4);
        int[] st = {0, chunks.get(0)[0] + 8}; // chunk index, position
        for (int n = 0; n < unique; n++) {
            if (!ensure(chunks, st, 3)) break;
            int cch = take16(chunks, st);
            int flags = take8(chunks, st);
            boolean wide = (flags & 1) != 0, rich = (flags & 8) != 0, ext = (flags & 4) != 0;
            int runs = 0, extLen = 0;
            if (rich) runs = take16(chunks, st);
            if (ext) extLen = take16(chunks, st) | take16(chunks, st) << 16;
            StringBuilder sb = new StringBuilder(cch);
            int left = cch;
            while (left > 0) {
                if (st[1] >= chunks.get(st[0])[1]) {
                    if (st[0] + 1 >= chunks.size()) break;
                    st[0]++;
                    st[1] = chunks.get(st[0])[0];
                    wide = (wbs[st[1]++] & 1) != 0; // a continued string repeats its encoding flag
                }
                int avail = chunks.get(st[0])[1] - st[1];
                int per = wide ? 2 : 1;
                int take = Math.min(left, avail / per);
                if (take == 0) {
                    st[1] = chunks.get(st[0])[1];
                    continue;
                }
                if (wide) sb.append(new String(wbs, st[1], take * 2, Charset.forName("UTF-16LE")));
                else sb.append(new String(wbs, st[1], take, biff >= 8 ? LATIN1 : ansi));
                st[1] += take * per;
                left -= take;
            }
            skip(chunks, st, runs * 4 + extLen);
            sst.add(sb.toString());
        }
    }

    private boolean ensure(List<int[]> ch, int[] st, int n) {
        while (st[1] >= ch.get(st[0])[1]) {
            if (st[0] + 1 >= ch.size()) return false;
            st[0]++;
            st[1] = ch.get(st[0])[0];
        }
        return true;
    }

    private int take8(List<int[]> ch, int[] st) {
        ensure(ch, st, 1);
        return wbs[st[1]++] & 0xFF;
    }

    private int take16(List<int[]> ch, int[] st) {
        return take8(ch, st) | take8(ch, st) << 8;
    }

    private void skip(List<int[]> ch, int[] st, int n) {
        while (n > 0) {
            if (st[1] >= ch.get(st[0])[1]) {
                if (st[0] + 1 >= ch.size()) return;
                st[0]++;
                st[1] = ch.get(st[0])[0];
            }
            int k = Math.min(n, ch.get(st[0])[1] - st[1]);
            st[1] += k;
            n -= k;
        }
    }

    // ---------------- styles ----------------

    private static final String[] BUILTIN = new String[50];

    static {
        BUILTIN[3] = "#,##0";
        BUILTIN[4] = "#,##0.00";
        BUILTIN[9] = "0%";
        BUILTIN[11] = "0.00E+00";
        BUILTIN[12] = "# ?/?";
        BUILTIN[13] = "# ??/??";
        BUILTIN[15] = "d-mmm-yy";
        BUILTIN[16] = "d-mmm";
        BUILTIN[17] = "mmm-yy";
        BUILTIN[18] = "h:mm AM/PM";
        BUILTIN[19] = "h:mm:ss AM/PM";
        BUILTIN[20] = "h:mm";
        BUILTIN[21] = "h:mm:ss";
        BUILTIN[22] = "m/d/yyyy h:mm";
        BUILTIN[37] = "#,##0 ;(#,##0)";
        BUILTIN[38] = "#,##0 ;[Red](#,##0)";
        BUILTIN[39] = "#,##0.00;(#,##0.00)";
        BUILTIN[40] = "#,##0.00;[Red](#,##0.00)";
        BUILTIN[45] = "mm:ss";
        BUILTIN[46] = "[h]:mm:ss";
        BUILTIN[47] = "mm:ss.0";
        BUILTIN[48] = "##0.0E+0";
    }

    private void numFmt(Cell cell, int id) {
        cell.numFmt("");
        switch (id) {
            case 0: cell.format = CellFormat.GENERAL; return;
            case 1: cell.format = CellFormat.INTEGER; return;
            case 2: cell.format = CellFormat.NUMBER; return;
            case 10: cell.format = CellFormat.PERCENTAGE; return;
            case 5: case 6: case 7: case 8: case 41: case 42: case 43: case 44: cell.format = CellFormat.CURRENCY; return;
            case 14: cell.format = CellFormat.DATE; return;
            case 49: cell.format = CellFormat.TEXT; return;
            default:
        }
        String code = fmtCodes.get(id);
        if (code == null && id >= 0 && id < BUILTIN.length) code = BUILTIN[id];
        if (code == null) {
            cell.format = CellFormat.GENERAL;
            return;
        }
        String t = code.trim();
        if (t.equalsIgnoreCase("general")) cell.format = CellFormat.GENERAL;
        else if (t.equals("@")) cell.format = CellFormat.TEXT;
        else if (id == 21 || t.equals("hh:mm:ss")) cell.format = CellFormat.TIME;
        else {
            cell.format = CellFormat.CUSTOM;
            cell.numFmt(code);
        }
    }

    private int colorOf(int idx) {
        if (idx == 64 || idx == 0x7FFF) return 0;
        if (idx == 65) return 0xFFFFFFFF;
        if (idx < 0 || idx >= palette.length) return 0;
        return 0xFF000000 | palette[idx];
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
        numFmt(cell, x[1]);
        int fi = x[0] >= 4 ? x[0] - 1 : x[0]; // font index 4 does not exist
        if (fi >= 0 && fi < fonts.size()) {
            int[] f = fonts.get(fi);
            cell.bold(f[1] != 0);
            cell.italic(f[2] != 0);
            cell.underline(f[3] != 0);
            cell.strike(f[4] != 0);
            cell.fontSize(f[0] == 10 || f[0] == 11 ? 0 : f[0]);
            cell.textColor(colorOf(f[5]));
            String nm = fontNames.get(fi);
            if (nm != null && !nm.isEmpty() && !nm.equalsIgnoreCase("Arial") && !nm.equalsIgnoreCase("Calibri")) cell.fontName(nm);
        }
        int h = x[4];
        cell.hAlign(h == 1 ? 1 : h == 2 || h == 6 ? 2 : h == 3 ? 3 : h == 4 || h == 5 ? 4 : 0);
        int v = x[6];
        cell.vAlign(v == 0 ? 1 : v == 1 ? 2 : v == 2 ? 3 : 0);
        cell.wrap(x[5] != 0);
        cell.indent(x[8]);
        int rot = x[7];
        cell.rotation(rot == 255 ? 255 : rot <= 90 ? rot : rot <= 180 ? 90 - rot : 0);
        cell.unlocked(x[2] != 0);
        cell.formulaHidden(x[3] != 0);
        if (biff >= 8) {
            int b = x[9];
            int[] col = {x[10] & 0xFF, (x[10] >> 8) & 0xFF, (x[10] >> 16) & 0xFF, (x[10] >> 24) & 0xFF}; // left, right, top, bottom
            int l = borderStyle(b & 0xF), r = borderStyle((b >> 4) & 0xF), t = borderStyle((b >> 8) & 0xF), bo = borderStyle((b >> 12) & 0xF);
            if (t != 0) cell.setSide(0, t, colorOf(col[2]));
            if (l != 0) cell.setSide(1, l, colorOf(col[0]));
            if (bo != 0) cell.setSide(2, bo, colorOf(col[3]));
            if (r != 0) cell.setSide(3, r, colorOf(col[1]));
            if (x[11] >= 0) cell.bgColor(colorOf(x[11]));
        }
    }

    private boolean isDateFormat(int xfi) {
        if (xfi < 0 || xfi >= xfs.size()) return false;
        int id = xfs.get(xfi)[1];
        if (id >= 14 && id <= 22 || id >= 45 && id <= 47) return true;
        String c = fmtCodes.get(id);
        if (c == null) return false;
        String t = c.replaceAll("\"[^\"]*\"|\\[[^\\]]*\\]|\\\\.", "").toLowerCase();
        return t.matches(".*[dmyhs].*") && !t.contains("0") && !t.contains("#");
    }

    // ---------------- sheet ----------------

    private final class CellRec {
        int row, col, xf;
        String text;
    }

    private Sheet readSheet(Sheetinfo si) {
        int pos = si.offset;
        int dimRows = 0, dimCols = 0;
        // first look for DIMENSIONS so that the sheet is big enough
        int depth = 0;
        for (int p = pos; p + 4 <= wbs.length; ) {
            int id = u16(p), len = u16(p + 2);
            if (id == 0x0809) depth++;
            else if (id == 0x000A) {
                depth--;
                if (depth <= 0) break;
            } else if (id == 0x0200 && depth == 1) {
                if (biff >= 8) {
                    dimRows = u32(p + 4 + 4);
                    dimCols = u16(p + 4 + 10);
                } else {
                    dimRows = u16(p + 4 + 2);
                    dimCols = u16(p + 4 + 6);
                }
                break;
            }
            p += 4 + len;
        }
        Sheet sh = new Sheet(si.name == null || si.name.isEmpty() ? "Sheet" : si.name, Math.max(Workbook.MAX_ROWS, dimRows + 1), Math.max(Workbook.MAX_COLS, dimCols + 1));
        final int rows = sh.rowCount, cols = sh.colCount;
        depth = 0;
        Map<Long, int[]> sharedAt = new HashMap<>();             // master cell -> shared formula record {pos, len, r0, r1, c0, c1}
        List<int[]> formulaCells = new ArrayList<>();            // {row, col, xf, recPos, len}
        List<double[]> formulaCache = new ArrayList<>();
        int lastFormulaIdx = -1;
        int p = pos;
        while (p + 4 <= wbs.length) {
            int id = u16(p), len = u16(p + 2), d = p + 4;
            if (d + len > wbs.length) break;
            if (id == 0x0809) {
                depth++;
            } else if (id == 0x000A) {
                depth--;
                if (depth <= 0) break;
            } else if (depth == 1) {
                try {
                    switch (id) {
                        case 0x0203: { // NUMBER
                            int r = u16(d), c = u16(d + 2), xf = u16(d + 4);
                            putNumber(sh, r, c, xf, f64(d + 6), rows, cols);
                            break;
                        }
                        case 0x027E: { // RK
                            int r = u16(d), c = u16(d + 2), xf = u16(d + 4);
                            putNumber(sh, r, c, xf, rk(u32(d + 6)), rows, cols);
                            break;
                        }
                        case 0x00BD: { // MULRK
                            int r = u16(d), c0 = u16(d + 2);
                            int n = (len - 6) / 6;
                            for (int i = 0; i < n; i++) {
                                putNumber(sh, r, c0 + i, u16(d + 4 + i * 6), rk(u32(d + 6 + i * 6)), rows, cols);
                            }
                            break;
                        }
                        case 0x00FD: { // LABELSST
                            int r = u16(d), c = u16(d + 2), xf = u16(d + 4), i = u32(d + 6);
                            if (i >= 0 && i < sst.size()) putText(sh, r, c, xf, sst.get(i), rows, cols);
                            break;
                        }
                        case 0x0204: { // LABEL
                            int r = u16(d), c = u16(d + 2), xf = u16(d + 4);
                            String s;
                            if (biff >= 8) s = uniString(d + 6, true, null);
                            else s = new String(wbs, d + 8, Math.min(u16(d + 6), len - 8), ansi);
                            putText(sh, r, c, xf, s, rows, cols);
                            break;
                        }
                        case 0x0205: { // BOOLERR
                            int r = u16(d), c = u16(d + 2), xf = u16(d + 4);
                            boolean err = (wbs[d + 7] & 0xFF) != 0;
                            int v = wbs[d + 6] & 0xFF;
                            putSpecial(sh, r, c, xf, err ? errName(v) : v != 0 ? "TRUE" : "FALSE", err, rows, cols);
                            break;
                        }
                        case 0x0006: { // FORMULA
                            int r = u16(d), c = u16(d + 2), xf = u16(d + 4);
                            formulaCells.add(new int[]{r, c, xf, p, len});
                            lastFormulaIdx = formulaCells.size() - 1;
                            break;
                        }
                        case 0x0207: { // STRING: text result of the formula before it
                            if (lastFormulaIdx >= 0) {
                                int[] fc = formulaCells.get(lastFormulaIdx);
                                String s = biff >= 8 ? uniString(d, true, null) : new String(wbs, d + 2, Math.min(u16(d), len - 2), ansi);
                                // remembered by writing a marker into a side map below
                                stringResults.put(((long) fc[0] << 20) | fc[1], s);
                            }
                            break;
                        }
                        case 0x04BC: { // SHRFMLA
                            int r0 = u16(d), r1 = u16(d + 2), c0 = wbs[d + 4] & 0xFF, c1 = wbs[d + 5] & 0xFF;
                            sharedAt.put(((long) r0 << 20) | c0, new int[]{d, len, r0, r1, c0, c1});
                            break;
                        }
                        case 0x0201: { // BLANK
                            int r = u16(d), c = u16(d + 2), xf = u16(d + 4);
                            putBlank(sh, r, c, xf, rows, cols);
                            break;
                        }
                        case 0x00BE: { // MULBLANK
                            int r = u16(d), c0 = u16(d + 2);
                            int n = (len - 6) / 2;
                            for (int i = 0; i < n; i++) putBlank(sh, r, c0 + i, u16(d + 4 + i * 2), rows, cols);
                            break;
                        }
                        case 0x00E5: { // MERGEDCELLS
                            int n = u16(d);
                            for (int i = 0; i < n && d + 2 + i * 8 + 7 < d + len + 1; i++) {
                                int r0 = u16(d + 2 + i * 8), r1 = u16(d + 4 + i * 8), c0 = u16(d + 6 + i * 8), c1 = u16(d + 8 + i * 8);
                                if (r1 < rows && c1 < cols && (r1 > r0 || c1 > c0)) sh.merges.add(new int[]{r0, c0, r1, c1});
                            }
                            break;
                        }
                        case 0x007D: { // COLINFO
                            int c0 = u16(d), c1 = u16(d + 2), w = u16(d + 4), opt = u16(d + 8);
                            boolean hid = (opt & 1) != 0;
                            for (int c = c0; c <= c1 && c < cols && c - c0 < 300; c++) {
                                if (hid) sh.hiddenCols.add(c);
                                else if (w > 0) {
                                    float dp = (float) Math.max(20, Math.min(600, w / 256.0 * 10 + 12));
                                    if (Math.abs(dp - 96.3f) > 3f) sh.colWidths.put(c, dp); // the default width is not stored
                                }
                            }
                            break;
                        }
                        case 0x0208: { // ROW
                            int r = u16(d), ht = u16(d + 6);
                            int opt = u32(d + 12);
                            if (r >= rows) break;
                            if ((opt & 0x20) != 0) sh.hiddenRows.add(r);
                            else if ((ht & 0x8000) == 0 && (opt & 0x40) != 0) sh.rowHeights.put(r, (float) Math.max(12, Math.min(400, (ht / 20.0) * 2.5)));
                            break;
                        }
                        case 0x0042:
                            break;
                        default:
                    }
                } catch (RuntimeException e) {
                    // a damaged record is skipped
                }
            }
            p = d + len;
        }
        // formulas (after the whole sheet, so shared formula records are known)
        for (int[] fc : formulaCells) {
            try {
                putFormula(sh, fc, sharedAt, rows, cols);
            } catch (RuntimeException e) {
                // keep going
            }
        }
        stringResults.clear();
        return sh;
    }

    private final Map<Long, String> stringResults = new HashMap<>();

    private static double rk(int v) {
        double x;
        if ((v & 2) != 0) x = v >> 2;
        else x = Double.longBitsToDouble(((long) (v & 0xFFFFFFFC)) << 32);
        return (v & 1) != 0 ? x / 100 : x;
    }

    private static String num(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) return Long.toString((long) v);
        return Double.toString(v);
    }

    private Cell cellAt(Sheet sh, int r, int c, int xf, String raw) {
        sh.setRawContent(r, c, raw);
        Cell cell = sh.getIfPresent(r, c);
        if (cell == null) return null;
        applyXf(cell, xf);
        return cell;
    }

    private void putNumber(Sheet sh, int r, int c, int xf, double v, int rows, int cols) {
        if (r >= rows || c >= cols) return;
        if (Double.isNaN(v) || Double.isInfinite(v)) return;
        double val = v;
        // the 1904 date system is converted to the 1900 one
        if (date1904 && isDateFormat(xf)) val += 1462;
        cellAt(sh, r, c, xf, num(val));
    }

    private void putText(Sheet sh, int r, int c, int xf, String s, int rows, int cols) {
        if (r >= rows || c >= cols) return;
        Cell cell = cellAt(sh, r, c, xf, s);
        if (cell != null && cell.format != CellFormat.TEXT && looksLikeValue(s)) cell.format = CellFormat.TEXT; // keep "007" as text
    }

    static boolean looksLikeValue(String s) {
        String t = s.trim();
        if (t.isEmpty()) return false;
        if (t.startsWith("=") || t.startsWith("'")) return true;
        if (t.equalsIgnoreCase("TRUE") || t.equalsIgnoreCase("FALSE")) return true;
        if (t.startsWith("#") && t.endsWith("!") || t.equals("#N/A") || t.equals("#NAME?")) return true;
        return FormulaEngine.NUMERIC_TEXT.matcher(t).matches() || NumFmt.parseDateTime(t) != null;
    }

    private void putSpecial(Sheet sh, int r, int c, int xf, String text, boolean err, int rows, int cols) {
        if (r >= rows || c >= cols) return;
        Cell cell = cellAt(sh, r, c, xf, text);
        if (cell != null && err) {
            cell.error = text;
            cell.computedText = text;
            cell.isNumeric = false;
        }
    }

    private void putBlank(Sheet sh, int r, int c, int xf, int rows, int cols) {
        if (r >= rows || c >= cols || xf < 0 || xf >= xfs.size()) return;
        int[] x = xfs.get(xf);
        if (x[11] < 0 && x[9] == 0) return; // no fill and no borders: nothing to keep
        Cell cell = new Cell();
        applyXf(cell, xf);
        if (cell.hasStyle()) sh.set(r, c, cell);
    }

    // ---------------- formulas ----------------

    private void putFormula(Sheet sh, int[] fc, Map<Long, int[]> shared, int rows, int cols) {
        int r = fc[0], c = fc[1], xf = fc[2], recPos = fc[3], len = fc[4];
        if (r >= rows || c >= cols) return;
        int d = recPos + 4;
        // cached result: 8 bytes; a string / bool / error / empty result is flagged by 0xFFFF in the last two bytes
        boolean special = (wbs[d + 13] & 0xFF) == 0xFF && (wbs[d + 12] & 0xFF) == 0xFF;
        int kind = wbs[d + 6] & 0xFF;
        String text = null;
        boolean isErr = false;
        String cachedRaw;
        if (!special) {
            double v = f64(d + 6);
            if (date1904 && isDateFormat(xf)) v += 1462;
            cachedRaw = num(v);
        } else if (kind == 0) {
            cachedRaw = stringResults.containsKey(((long) r << 20) | c) ? stringResults.get(((long) r << 20) | c) : "";
            text = cachedRaw;
        } else if (kind == 1) {
            cachedRaw = (wbs[d + 8] & 0xFF) != 0 ? "TRUE" : "FALSE";
        } else if (kind == 2) {
            cachedRaw = errName(wbs[d + 8] & 0xFF);
            isErr = true;
        } else {
            cachedRaw = "";
        }
        int cce = u16(d + 20);
        String formula = null;
        try {
            if (cce > 0 && d + 22 + cce <= wbs.length) formula = decompile(d + 22, cce, r, c, shared, false);
        } catch (RuntimeException e) {
            formula = null;
        }
        if (formula != null) {
            Cell cell = cellAt(sh, r, c, xf, "=" + formula);
            if (cell != null) cell.importedCache = null;
        } else if (text != null) {
            putText(sh, r, c, xf, text, rows, cols);
        } else if (isErr) {
            putSpecial(sh, r, c, xf, cachedRaw, true, rows, cols);
        } else if (special && kind == 1) {
            putSpecial(sh, r, c, xf, cachedRaw, false, rows, cols);
        } else if (!cachedRaw.isEmpty()) {
            cellAt(sh, r, c, xf, cachedRaw);
        }
    }

    static final String[] FN = new String[400];
    static final int[] FIXED = new int[400];

    /** Function id of a worksheet function name (as used in BIFF files), or -1. */
    static int fnId(String name) {
        for (int i = 0; i < FN.length; i++) if (FN[i] != null && FN[i].equalsIgnoreCase(name)) return i;
        return -1;
    }

    private static void fn(int id, String name, int fixed) {
        FN[id] = name;
        FIXED[id] = fixed;
    }

    static {
        java.util.Arrays.fill(FIXED, -1);
        fn(0, "COUNT", -1); fn(1, "IF", -1); fn(2, "ISNA", 1); fn(3, "ISERROR", 1); fn(4, "SUM", -1); fn(5, "AVERAGE", -1);
        fn(6, "MIN", -1); fn(7, "MAX", -1); fn(8, "ROW", -1); fn(9, "COLUMN", -1); fn(10, "NA", 0); fn(11, "NPV", -1);
        fn(12, "STDEV", -1); fn(13, "DOLLAR", -1); fn(14, "FIXED", -1); fn(15, "SIN", 1); fn(16, "COS", 1); fn(17, "TAN", 1);
        fn(18, "ATAN", 1); fn(19, "PI", 0); fn(20, "SQRT", 1); fn(21, "EXP", 1); fn(22, "LN", 1); fn(23, "LOG10", 1);
        fn(24, "ABS", 1); fn(25, "INT", 1); fn(26, "SIGN", 1); fn(27, "ROUND", 2); fn(28, "LOOKUP", -1); fn(29, "INDEX", -1);
        fn(30, "REPT", 2); fn(31, "MID", 3); fn(32, "LEN", 1); fn(33, "VALUE", 1); fn(34, "TRUE", 0); fn(35, "FALSE", 0);
        fn(36, "AND", -1); fn(37, "OR", -1); fn(38, "NOT", 1); fn(39, "MOD", 2); fn(46, "VAR", -1); fn(48, "TEXT", 2);
        fn(56, "PV", -1); fn(57, "FV", -1); fn(58, "NPER", -1); fn(59, "PMT", -1); fn(60, "RATE", -1); fn(62, "IRR", -1);
        fn(63, "RAND", 0); fn(64, "MATCH", -1); fn(65, "DATE", 3); fn(66, "TIME", 3); fn(67, "DAY", 1); fn(68, "MONTH", 1);
        fn(69, "YEAR", 1); fn(70, "WEEKDAY", -1); fn(71, "HOUR", 1); fn(72, "MINUTE", 1); fn(73, "SECOND", 1); fn(74, "NOW", 0);
        fn(75, "AREAS", 1); fn(76, "ROWS", 1); fn(77, "COLUMNS", 1); fn(78, "OFFSET", -1); fn(82, "SEARCH", -1); fn(83, "TRANSPOSE", 1);
        fn(86, "TYPE", 1); fn(97, "ATAN2", 2); fn(98, "ASIN", 1); fn(99, "ACOS", 1); fn(100, "CHOOSE", -1); fn(101, "HLOOKUP", -1);
        fn(102, "VLOOKUP", -1); fn(105, "ISREF", 1); fn(109, "LOG", -1); fn(111, "CHAR", 1); fn(112, "LOWER", 1); fn(113, "UPPER", 1);
        fn(114, "PROPER", 1); fn(115, "LEFT", -1); fn(116, "RIGHT", -1); fn(117, "EXACT", 2); fn(118, "TRIM", 1); fn(119, "REPLACE", 4);
        fn(120, "SUBSTITUTE", -1); fn(121, "CODE", 1); fn(124, "FIND", -1); fn(125, "CELL", -1); fn(126, "ISERR", 1); fn(127, "ISTEXT", 1);
        fn(128, "ISNUMBER", 1); fn(129, "ISBLANK", 1); fn(130, "T", 1); fn(131, "N", 1); fn(140, "DATEVALUE", 1); fn(141, "TIMEVALUE", 1);
        fn(148, "INDIRECT", -1); fn(162, "CLEAN", 1); fn(165, "MMULT", 2); fn(169, "COUNTA", -1); fn(183, "PRODUCT", -1); fn(184, "FACT", 1);
        fn(190, "ISNONTEXT", 1); fn(193, "STDEVP", -1); fn(194, "VARP", -1); fn(197, "TRUNC", -1); fn(198, "ISLOGICAL", 1);
        fn(212, "ROUNDUP", 2); fn(213, "ROUNDDOWN", 2); fn(216, "RANK", -1); fn(219, "ADDRESS", -1); fn(220, "DAYS360", -1);
        fn(221, "TODAY", 0); fn(227, "MEDIAN", -1); fn(228, "SUMPRODUCT", -1); fn(229, "SINH", 1); fn(230, "COSH", 1); fn(231, "TANH", 1);
        fn(232, "ASINH", 1); fn(233, "ACOSH", 1); fn(234, "ATANH", 1); fn(252, "FREQUENCY", 2); fn(261, "ERROR.TYPE", 1);
        fn(269, "AVEDEV", -1); fn(276, "COMBIN", 2); fn(279, "EVEN", 1); fn(285, "FLOOR", 2); fn(288, "CEILING", 2); fn(298, "ODD", 1);
        fn(299, "PERMUT", 2); fn(307, "CORREL", 2); fn(308, "COVAR", 2); fn(309, "FORECAST", 3); fn(311, "INTERCEPT", 2); fn(312, "PEARSON", 2);
        fn(313, "RSQ", 2); fn(315, "SLOPE", 2); fn(318, "DEVSQ", -1); fn(319, "GEOMEAN", -1); fn(320, "HARMEAN", -1); fn(321, "SUMSQ", -1);
        fn(325, "LARGE", 2); fn(326, "SMALL", 2); fn(327, "QUARTILE", 2); fn(328, "PERCENTILE", 2); fn(330, "MODE", -1);
        fn(336, "CONCATENATE", -1); fn(337, "POWER", 2); fn(342, "RADIANS", 1); fn(343, "DEGREES", 1); fn(344, "SUBTOTAL", -1);
        fn(345, "SUMIF", -1); fn(346, "COUNTIF", 2); fn(347, "COUNTBLANK", 1); fn(351, "DATEDIF", 3); fn(359, "HYPERLINK", -1);
        fn(361, "AVERAGEA", -1); fn(362, "MAXA", -1); fn(363, "MINA", -1); fn(364, "STDEVPA", -1); fn(365, "VARPA", -1);
        fn(366, "STDEVA", -1); fn(367, "VARA", -1);
    }

    private static final String[] BIN = {null, null, null, "+", "-", "*", "/", "^", "&", "<", "<=", "=", ">=", ">", "<>", " ", ",", ":"};

    private static String colName(int c) {
        return Sheet.colToLetters(c);
    }

    private String sheetPrefix(int ixti) {
        if (ixti < 0 || ixti >= xti.size()) throw new IllegalStateException("bad ixti");
        int[] x = xti.get(ixti);
        if (x[0] < supInternal.size() && !supInternal.get(x[0])) throw new IllegalStateException("external book");
        if (x[1] != x[2]) throw new IllegalStateException("3-D range");
        if (x[1] < 0 || x[1] >= sheetNames.size()) throw new IllegalStateException("bad sheet");
        String n = sheetNames.get(x[1]);
        boolean plain = n.matches("[A-Za-z_][A-Za-z0-9_.]*");
        return (plain ? n : "'" + n.replace("'", "''") + "'") + "!";
    }

    private String ref(int row, int colw, boolean rel, int cellR, int cellC) {
        boolean rowRel = (colw & 0x8000) != 0, colRel = (colw & 0x4000) != 0;
        int r, c;
        if (rel) { // shared-formula (RefN): offsets from the cell
            r = rowRel ? (cellR + (short) row) & 0xFFFF : row;
            c = colRel ? (cellC + (byte) (colw & 0xFF)) & 0xFF : colw & 0xFF;
        } else {
            r = row;
            c = colw & 0x3FFF;
        }
        return (colRel ? "" : "$") + colName(c) + (rowRel ? "" : "$") + (r + 1);
    }

    /** Translates the formula tokens at wbs[p, p+cce) into A1 text; throws when a token is not understood. */
    private String decompile(int p0, int cce, int cellR, int cellC, Map<Long, int[]> shared, boolean inShared) {
        int p = p0, end = p0 + cce;
        List<String> st = new ArrayList<>();
        while (p < end) {
            int ptg = wbs[p++] & 0xFF;
            int base = ptg >= 0x20 ? ((ptg & 0x1F) | 0x20) : ptg;
            if (ptg == 0x01) { // PtgExp: shared (or array) formula master
                if (inShared) throw new IllegalStateException("nested");
                int r = u16(p), c = u16(p + 2);
                int[] sf = shared.get(((long) r << 20) | c);
                if (sf == null) throw new IllegalStateException("array formula");
                // cell must be inside the shared range
                return decompile(sf[0] + 10, u16(sf[0] + 8), cellR, cellC, shared, true);
            }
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
                    int cch = wbs[p] & 0xFF;
                    boolean wide = biff >= 8 && (wbs[p + 1] & 1) != 0;
                    String s = biff >= 8 ? new String(wbs, p + 2, wide ? cch * 2 : cch, wide ? Charset.forName("UTF-16LE") : LATIN1)
                            : new String(wbs, p + 1, cch, ansi);
                    p += biff >= 8 ? 2 + (wide ? cch * 2 : cch) : 1 + cch;
                    st.add("\"" + s.replace("\"", "\"\"") + "\"");
                    break;
                }
                case 0x19: { // PtgAttr
                    int type = wbs[p] & 0xFF;
                    int data = u16(p + 1);
                    p += 3;
                    if ((type & 0x04) != 0) p += (data + 1) * 2; // choose: jump table
                    else if ((type & 0x10) != 0) st.add("SUM(" + st.remove(st.size() - 1) + ")");
                    break;
                }
                case 0x1C: st.add(errName(wbs[p++] & 0xFF)); break;
                case 0x1D: st.add((wbs[p++] & 0xFF) != 0 ? "TRUE" : "FALSE"); break;
                case 0x1E: st.add(Integer.toString(u16(p))); p += 2; break;
                case 0x1F: st.add(num(f64(p))); p += 8; break;
                case 0x21: { // fixed-argument function
                    int id = u16(p);
                    p += 2;
                    if (id >= FN.length || FN[id] == null || FIXED[id] < 0) throw new IllegalStateException("function " + id);
                    st.add(call(FN[id], st, FIXED[id]));
                    break;
                }
                case 0x22: {
                    int n = wbs[p] & 0x7F;
                    int id = u16(p + 1) & 0x7FFF;
                    p += 3;
                    if (id == 255) { // user function / name: first argument is the name
                        if (n < 1) throw new IllegalStateException("udf");
                        List<String> args = new ArrayList<>(st.subList(st.size() - n, st.size()));
                        for (int i = 0; i < n; i++) st.remove(st.size() - 1);
                        String name = args.remove(0);
                        st.add(name + "(" + join(args) + ")");
                        break;
                    }
                    if (id >= FN.length || FN[id] == null) throw new IllegalStateException("function " + id);
                    st.add(call(FN[id], st, n));
                    break;
                }
                case 0x23: { // name
                    int idx = u32(p);
                    p += 4;
                    if (idx < 1 || idx > names.size()) throw new IllegalStateException("name");
                    st.add(names.get(idx - 1));
                    break;
                }
                case 0x24: st.add(ref(u16(p), u16(p + 2), false, cellR, cellC)); p += 4; break;
                case 0x25: {
                    st.add(ref(u16(p), u16(p + 4), false, cellR, cellC) + ":" + ref(u16(p + 2), u16(p + 6), false, cellR, cellC));
                    p += 8;
                    break;
                }
                case 0x2A: p += 4; st.add("#REF!"); break;
                case 0x2B: p += 8; st.add("#REF!"); break;
                case 0x2C: st.add(ref(u16(p), u16(p + 2), true, cellR, cellC)); p += 4; break;
                case 0x2D: {
                    st.add(ref(u16(p), u16(p + 4), true, cellR, cellC) + ":" + ref(u16(p + 2), u16(p + 6), true, cellR, cellC));
                    p += 8;
                    break;
                }
                case 0x3A: st.add(sheetPrefix(u16(p)) + ref(u16(p + 2), u16(p + 4), false, cellR, cellC)); p += 6; break;
                case 0x3B: {
                    st.add(sheetPrefix(u16(p)) + ref(u16(p + 2), u16(p + 6), false, cellR, cellC) + ":" + ref(u16(p + 4), u16(p + 8), false, cellR, cellC));
                    p += 10;
                    break;
                }
                case 0x3C: p += 6; st.add("#REF!"); break;
                case 0x3D: p += 10; st.add("#REF!"); break;
                case 0x39: { // NameX: add-in function name or external name
                    p += 6;
                    throw new IllegalStateException("external name");
                }
                default:
                    throw new IllegalStateException("token " + ptg);
            }
        }
        if (st.size() != 1) throw new IllegalStateException("stack " + st.size());
        return st.get(0);
    }

    private static String join(List<String> a) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < a.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(a.get(i));
        }
        return sb.toString();
    }

    private static String call(String name, List<String> st, int n) {
        if (n > st.size()) throw new IllegalStateException("args");
        List<String> args = new ArrayList<>(st.subList(st.size() - n, st.size()));
        for (int i = 0; i < n; i++) st.remove(st.size() - 1);
        return name + "(" + join(args) + ")";
    }
}
