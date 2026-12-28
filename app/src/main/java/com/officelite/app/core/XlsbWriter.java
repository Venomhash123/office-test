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
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Writes a binary Excel workbook (.xlsb, BIFF12): cells, text, numbers, dates, formulas (a formula that cannot be translated is
 * saved as its value), fonts, fills, borders, alignment, number formats, merges, widths, heights and hidden rows/columns/sheets.
 * Charts, pivots, pictures, validation and protection are not written.
 */
public final class XlsbWriter {
    private static final Charset U16 = Charset.forName("UTF-16LE");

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

        void wide(String s) {
            u32(s.length());
            bytes(s.getBytes(U16));
        }

        void color(int argb, boolean auto) {
            if (auto || argb == 0) {
                u8(3);
                u8(64); // indexed 64 = automatic
                u16(0);
                u32(0);
            } else {
                u8(5); // RGB
                u8(0);
                u16(0);
                u8(argb >> 16);
                u8(argb >> 8);
                u8(argb);
                u8(255);
            }
        }
    }

    private static void rec(ByteArrayOutputStream out, int id, Buf data) {
        byte[] d = data == null ? new byte[0] : data.toByteArray();
        if (id < 128) out.write(id);
        else {
            out.write((id & 0x7F) | 0x80);
            out.write(id >> 7);
        }
        int len = d.length;
        do {
            int b = len & 0x7F;
            len >>= 7;
            out.write(len > 0 ? b | 0x80 : b);
        } while (len > 0);
        out.write(d, 0, d.length);
    }

    private static Buf b() {
        return new Buf();
    }

    private Workbook wb;
    private final List<String> sst = new ArrayList<>();
    private final Map<String, Integer> sstIx = new HashMap<>();
    private int sstRefs;
    private final Map<String, Integer> fmtIds = new LinkedHashMap<>();
    private final List<String> fontKeys = new ArrayList<>();
    private final List<Cell> fontCells = new ArrayList<>();
    private final List<Integer> fillKeys = new ArrayList<>();
    private final List<int[]> borderList = new ArrayList<>();
    private final Map<String, Integer> borderIx = new HashMap<>();
    private final Map<String, Integer> xfIx = new HashMap<>();
    private final List<int[]> xfs = new ArrayList<>();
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

    private int custom(String code) {
        Integer id = fmtIds.get(code);
        if (id == null) {
            id = 164 + fmtIds.size();
            fmtIds.put(code, id);
        }
        return id;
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
            default: return c.numFmt().isEmpty() ? 0 : custom(c.numFmt());
        }
    }

    private int fontIx(Cell c) {
        String key = (c.fontSize() == 0 ? 11 : c.fontSize()) + "|" + c.bold() + "|" + c.italic() + "|" + c.underline() + "|" + c.strike() + "|" + c.textColor() + "|" + c.fontName();
        int at = fontKeys.indexOf(key);
        if (at < 0) {
            fontKeys.add(key);
            fontCells.add(c.copy());
            at = fontKeys.size() - 1;
        }
        return at + 1; // file font 0 is the default font
    }

    private int fillIx(Cell c) {
        if (c.bgColor() == 0) return 0;
        int at = fillKeys.indexOf(c.bgColor());
        if (at < 0) {
            fillKeys.add(c.bgColor());
            at = fillKeys.size() - 1;
        }
        return at + 2; // fills 0 and 1 are the required "none" and "gray125"
    }

    private int borderIx(Cell c) {
        int[] k = new int[8];
        boolean any = false;
        for (int side = 0; side < 4; side++) {
            k[side * 2] = c.sideStyle(side);
            k[side * 2 + 1] = c.sideStyle(side) != 0 ? c.sideColor(side) : 0;
            if (k[side * 2] != 0) any = true;
        }
        if (!any) return 0;
        String key = java.util.Arrays.toString(k);
        Integer at = borderIx.get(key);
        if (at == null) {
            borderList.add(k);
            at = borderList.size(); // 0 is the empty border
            borderIx.put(key, at);
        }
        return at;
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
        if (c == null) return 0;
        int fmt = fmtId(c), font = fontIx(c), fill = fillIx(c), bd = borderIx(c);
        int h = c.hAlign(), v = c.vAlign();
        int alc = h == 1 ? 1 : h == 2 ? 2 : h == 3 ? 3 : h == 4 ? 5 : 0, alcV = v == 1 ? 0 : v == 2 ? 1 : 2;
        String key = fmt + "|" + font + "|" + fill + "|" + bd + "|" + alc + "|" + alcV + "|" + c.wrap() + "|" + c.unlocked() + "|" + c.formulaHidden() + "|" + c.rotation() + "|" + c.indent();
        Integer at = xfIx.get(key);
        if (at == null) {
            xfs.add(new int[]{fmt, font, fill, bd, alc, alcV, c.wrap() ? 1 : 0, c.unlocked() ? 0 : 1, c.formulaHidden() ? 1 : 0, c.rotation() < 0 ? 90 - c.rotation() : c.rotation(), c.indent()});
            at = xfs.size(); // xf 0 is the default
            xfIx.put(key, at);
        }
        return at;
    }

    private int sstOf(String s) {
        sstRefs++;
        Integer i = sstIx.get(s);
        if (i == null) {
            i = sst.size();
            sst.add(s);
            sstIx.put(s, i);
        }
        return i;
    }

    public void write(Workbook workbook, OutputStream out) throws IOException {
        wb = workbook;
        formulasAsValues = 0;
        for (Sheet s : wb.sheets) s.ensureLoaded();
        sst.clear();
        sstIx.clear();
        sstRefs = 0;
        fmtIds.clear();
        fontKeys.clear();
        fontCells.clear();
        fillKeys.clear();
        borderList.clear();
        borderIx.clear();
        xfIx.clear();
        xfs.clear();
        xtiSheets.clear();
        List<byte[]> sheets = new ArrayList<>();
        for (Sheet s : wb.sheets) sheets.add(sheetBin(s));
        ZipOutputStream z = new ZipOutputStream(out);
        put(z, "[Content_Types].xml", contentTypes());
        put(z, "_rels/.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.bin\"/></Relationships>");
        put(z, "xl/_rels/workbook.bin.rels", workbookRels());
        putBin(z, "xl/workbook.bin", workbookBin());
        putBin(z, "xl/styles.bin", stylesBin());
        putBin(z, "xl/sharedStrings.bin", sstBin());
        for (int i = 0; i < sheets.size(); i++) putBin(z, "xl/worksheets/sheet" + (i + 1) + ".bin", sheets.get(i));
        z.finish();
        z.flush();
    }

    private static void put(ZipOutputStream z, String name, String text) throws IOException {
        putBin(z, name, text.getBytes("UTF-8"));
    }

    private static void putBin(ZipOutputStream z, String name, byte[] d) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(d);
        z.closeEntry();
    }

    private String contentTypes() {
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
                .append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
                .append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
                .append("<Default Extension=\"bin\" ContentType=\"application/vnd.ms-excel.sheet.binary.macroEnabled.main\"/>")
                .append("<Override PartName=\"/xl/workbook.bin\" ContentType=\"application/vnd.ms-excel.sheet.binary.macroEnabled.main\"/>")
                .append("<Override PartName=\"/xl/styles.bin\" ContentType=\"application/vnd.ms-excel.styles\"/>")
                .append("<Override PartName=\"/xl/sharedStrings.bin\" ContentType=\"application/vnd.ms-excel.sharedStrings\"/>");
        for (int i = 1; i <= wb.sheets.size(); i++) {
            sb.append("<Override PartName=\"/xl/worksheets/sheet").append(i).append(".bin\" ContentType=\"application/vnd.ms-excel.worksheet\"/>");
        }
        return sb.append("</Types>").toString();
    }

    private String workbookRels() {
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
        int n = wb.sheets.size();
        for (int i = 1; i <= n; i++) {
            sb.append("<Relationship Id=\"rId").append(i).append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet").append(i).append(".bin\"/>");
        }
        sb.append("<Relationship Id=\"rId").append(n + 1).append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.bin\"/>");
        sb.append("<Relationship Id=\"rId").append(n + 2).append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/sharedStrings\" Target=\"sharedStrings.bin\"/>");
        return sb.append("</Relationships>").toString();
    }

    private byte[] workbookBin() {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        rec(o, 131, null); // BrtBeginBook
        Buf d = b(); // BrtFileVersion
        d.u16(0);
        d.u16(0);
        d.u16(0);
        d.u16(0);
        d.u32(0);
        d.u32(0);
        d.wide("xl");
        d.wide("OfficeLite");
        d.wide("");
        d.wide("");
        rec(o, 128, d);
        d = b(); // BrtWbProp
        d.u32(0);
        d.u32(0);
        d.u32(0);
        d.wide("");
        rec(o, 153, d);
        rec(o, 143, null);
        int n = 0;
        for (Sheet s : wb.sheets) {
            n++;
            d = b();
            d.u32(s.hidden ? 1 : 0);
            d.u32(n);
            d.wide("rId" + n);
            d.wide(s.name.length() > 31 ? s.name.substring(0, 31) : s.name);
            rec(o, 156, d);
        }
        rec(o, 144, null);
        if (!xtiSheets.isEmpty()) {
            rec(o, 353, null); // BrtBeginExternals
            rec(o, 357, null); // BrtSupSelf
            d = b();
            d.u32(xtiSheets.size());
            for (int ix : xtiSheets) {
                d.u32(0);
                d.u32(ix);
                d.u32(ix);
            }
            rec(o, 362, d);
            rec(o, 354, null);
        }
        d = b(); // BrtCalcProp: recalculate when opened
        d.u32(0);
        d.u32(1);
        d.u32(100);
        d.f64(0.001);
        d.u32(0xFFFFFFFFL);
        d.u16(0x000B);
        rec(o, 157, d);
        rec(o, 132, null);
        return o.toByteArray();
    }

    private byte[] sstBin() {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        Buf d = b();
        d.u32(sstRefs);
        d.u32(sst.size());
        rec(o, 159, d);
        for (String s : sst) {
            d = b();
            d.u8(0);
            d.wide(s.length() > 32767 ? s.substring(0, 32767) : s);
            rec(o, 19, d);
        }
        rec(o, 160, null);
        return o.toByteArray();
    }

    private byte[] stylesBin() {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        rec(o, 278, null);
        Buf d = b();
        d.u32(fmtIds.size());
        rec(o, 615, d);
        for (Map.Entry<String, Integer> e : fmtIds.entrySet()) {
            d = b();
            d.u16(e.getValue());
            d.wide(e.getKey());
            rec(o, 44, d);
        }
        rec(o, 616, null);
        d = b();
        d.u32(fontKeys.size() + 1);
        rec(o, 611, d);
        font(o, null);
        for (Cell c : fontCells) font(o, c);
        rec(o, 612, null);
        d = b();
        d.u32(fillKeys.size() + 2);
        rec(o, 603, d);
        fill(o, 0, false);
        fill(o, 0, true);
        for (int c : fillKeys) fill(o, c, false);
        rec(o, 604, null);
        d = b();
        d.u32(borderList.size() + 1);
        rec(o, 613, d);
        border(o, null);
        for (int[] k : borderList) border(o, k);
        rec(o, 614, null);
        d = b();
        d.u32(1);
        rec(o, 626, d);
        xf(o, new int[]{0, 0, 0, 0, 0, 2, 0, 0, 0, 0, 0}, 0xFFFF);
        rec(o, 627, null);
        d = b();
        d.u32(xfs.size() + 1);
        rec(o, 617, d);
        xf(o, new int[]{0, 0, 0, 0, 0, 2, 0, 0, 0, 0, 0}, 0);
        for (int[] x : xfs) xf(o, x, 0);
        rec(o, 618, null);
        d = b();
        d.u32(1);
        rec(o, 619, d);
        d = b();
        d.u32(0);
        d.u16(1);
        d.u8(0);
        d.u8(255);
        d.wide("Normal");
        rec(o, 48, d);
        rec(o, 620, null);
        rec(o, 279, null);
        return o.toByteArray();
    }

    private void font(ByteArrayOutputStream o, Cell c) {
        Buf d = b();
        int size = c == null || c.fontSize() == 0 ? 11 : c.fontSize();
        d.u16(size * 20);
        d.u16(c == null ? 0 : (c.italic() ? 2 : 0) | (c.strike() ? 8 : 0));
        d.u16(c != null && c.bold() ? 700 : 400);
        d.u16(0);
        d.u8(c != null && c.underline() ? 1 : 0);
        d.u8(2);
        d.u8(0);
        d.u8(0);
        d.color(c == null ? 0 : c.textColor(), c == null || c.textColor() == 0);
        d.u8(0);
        d.wide(c == null || c.fontName() == null || c.fontName().isEmpty() ? "Calibri" : c.fontName());
        rec(o, 43, d);
    }

    private void fill(ByteArrayOutputStream o, int color, boolean gray125) {
        Buf d = b();
        d.u32(color != 0 ? 1 : gray125 ? 17 : 0);
        d.color(color, color == 0);
        d.color(0, true);
        d.u32(0);
        for (int i = 0; i < 4; i++) d.f64(0);
        d.u32(0);
        rec(o, 45, d);
    }

    private void border(ByteArrayOutputStream o, int[] k) {
        Buf d = b();
        d.u8(0);
        int[] order = {0, 2, 1, 3}; // file order: top, bottom, left, right (ours: top 0, left 1, bottom 2, right 3)
        int[] ours = {0, 2, 1, 3};
        for (int i = 0; i < 4; i++) {
            int side = ours[i];
            int style = k == null ? 0 : borderCode(k[side * 2]);
            int col = k == null ? 0 : k[side * 2 + 1];
            d.color(col, style == 0 || col == 0);
            d.u16(style);
        }
        d.color(0, true); // diagonal
        d.u16(0);
        rec(o, 46, d);
    }

    private void xf(ByteArrayOutputStream o, int[] x, int parent) {
        Buf d = b();
        d.u16(parent);
        d.u16(x[0]);
        d.u16(x[1]);
        d.u16(x[2]);
        d.u16(x[3]);
        d.u8(x[9]);
        d.u8(x[10] & 0x0F);
        d.u8(x[4] | x[5] << 3 | x[6] << 6);
        d.u8((x[7] == 0 ? 0x10 : 0) | (x[8] != 0 ? 0x20 : 0));
        d.u16(0x3F);
        rec(o, 47, d);
    }

    private byte[] sheetBin(Sheet s) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        rec(o, 129, null);
        int maxR = Math.min(s.usedMaxRow(), 1048575), maxC = Math.min(s.usedMaxCol(), 16383);
        for (int[] m : s.merges) {
            maxR = Math.max(maxR, m[2]);
            maxC = Math.max(maxC, m[3]);
        }
        Buf d = b();
        d.u32(0);
        d.u32(maxR);
        d.u32(0);
        d.u32(maxC);
        rec(o, 148, d);
        boolean anyCol = false;
        for (int c = 0; c <= maxC; c++) if (s.colWidths.containsKey(c) || s.hiddenCols.contains(c)) anyCol = true;
        if (anyCol) {
            rec(o, 390, null);
            for (int c = 0; c <= maxC; c++) {
                Float w = s.colWidths.get(c);
                boolean hid = s.hiddenCols.contains(c);
                if (w == null && !hid) continue;
                d = b();
                d.u32(c);
                d.u32(c);
                d.u32(w == null ? 2340 : (long) Math.max(0, Math.min(65535, (w - 12) / 10.0 * 256)));
                d.u32(0);
                d.u16(hid ? 1 : 0);
                rec(o, 60, d);
            }
            rec(o, 391, null);
        }
        rec(o, 145, null);
        Map<Integer, List<Long>> rows = new java.util.TreeMap<>();
        for (Long k : s.snapshotKeys()) {
            int r = Sheet.rowOf(k), c = Sheet.colOf(k);
            if (r > 1048575 || c > 16383) continue;
            rows.computeIfAbsent(r, z -> new ArrayList<>()).add(k);
        }
        for (Integer r : s.rowHeights.keySet()) rows.computeIfAbsent(r, z -> new ArrayList<>());
        for (Integer r : s.hiddenRows) rows.computeIfAbsent(r, z -> new ArrayList<>());
        PtgCompiler.Ctx cx = ctx();
        for (Map.Entry<Integer, List<Long>> e : rows.entrySet()) {
            int r = e.getKey();
            List<Long> keys = e.getValue();
            java.util.Collections.sort(keys, (a, c) -> Integer.compare(Sheet.colOf(a), Sheet.colOf(c)));
            Float h = s.rowHeights.get(r);
            boolean hid = s.hiddenRows.contains(r);
            d = b();
            d.u32(r);
            d.u32(0);
            d.u16(h == null ? 300 : (int) Math.min(8190, Math.round(h / 2.5 * 20)));
            d.u8(0);
            d.u8((hid ? 0x10 : 0) | (h != null ? 0x20 : 0));
            d.u8(0);
            d.u32(0);
            rec(o, 0, d);
            for (Long k : keys) cell(o, Sheet.colOf(k), s.getIfPresent(r, Sheet.colOf(k)), cx);
        }
        rec(o, 146, null);
        if (!s.merges.isEmpty()) {
            d = b();
            d.u32(s.merges.size());
            rec(o, 177, d);
            for (int[] m : s.merges) {
                d = b();
                d.u32(m[0]);
                d.u32(m[2]);
                d.u32(m[1]);
                d.u32(m[3]);
                rec(o, 176, d);
            }
            rec(o, 178, null);
        }
        rec(o, 130, null);
        return o.toByteArray();
    }

    private static void head(Buf d, int col, int xf) {
        d.u32(col);
        d.u8(xf);
        d.u8(xf >> 8);
        d.u8(xf >> 16);
        d.u8(0);
    }

    private void cell(ByteArrayOutputStream o, int c, Cell cell, PtgCompiler.Ctx cx) {
        if (cell == null) return;
        int xf = xfOf(cell);
        Buf d = b();
        if (cell.isEmpty()) {
            if (xf == 0) return;
            head(d, c, xf);
            rec(o, 1, d);
            return;
        }
        if (cell.isFormula()) {
            byte[] tokens = PtgCompiler.compile(cell.rawContent, cx, true);
            if (tokens != null && tokens.length < 8000) {
                head(d, c, xf);
                int id;
                if (cell.error != null) {
                    d.u8(errCode(cell.error));
                    id = 11;
                } else if (cell.isBool) {
                    d.u8(cell.computedNumber != 0 ? 1 : 0);
                    id = 10;
                } else if (cell.isNumeric) {
                    d.f64(cell.computedNumber);
                    id = 9;
                } else {
                    d.wide(cell.computedText == null ? "" : cell.computedText);
                    id = 8;
                }
                d.u16(1); // always recalculate
                d.u32(tokens.length);
                d.bytes(tokens);
                d.u32(0);
                rec(o, id, d);
                return;
            }
            formulasAsValues++;
        }
        head(d, c, xf);
        if (cell.error != null) {
            d.u8(errCode(cell.error));
            rec(o, 3, d);
        } else if (cell.isBool) {
            d.u8(cell.computedNumber != 0 ? 1 : 0);
            rec(o, 4, d);
        } else if (cell.isNumeric) {
            d.f64(cell.computedNumber);
            rec(o, 5, d);
        } else {
            String t = cell.isFormula() ? (cell.computedText == null ? "" : cell.computedText) : cell.rawContent;
            d.u32(sstOf(t.length() > 32767 ? t.substring(0, 32767) : t));
            rec(o, 7, d);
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
