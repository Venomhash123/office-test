package com.officelite.app.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Reads every worksheet of a .xlsx (Excel, Google Sheets, LibreOffice, ...):
 * values, shared/inline strings, formulas (including shared formulas), number
 * formats, bold/italic and fill colours. Formulas the engine cannot evaluate keep
 * the value stored in the file.
 */
public class XlsxReader {

    private static final long MAX_ENTRY_BYTES = 80L * 1024 * 1024;

    private static final class Xf {
        int numFmtId, fontId, fillId, borderId, hAlign;
    }

    private Map<Integer, String> numFmts = new HashMap<>();
    private List<boolean[]> fonts = new ArrayList<>(); // {bold, italic, underline}
    private List<int[]> fontExtra = new ArrayList<>(); // {size, colour}
    private List<Boolean> borders = new ArrayList<>();
    private List<Integer> fills = new ArrayList<>();
    private List<Xf> xfs = new ArrayList<>();

    public Workbook read(InputStream in) throws IOException {
        Map<String, byte[]> files = unzip(in);
        if (!files.containsKey("xl/workbook.xml")) {
            throw new IOException("Not a valid .xlsx file (xl/workbook.xml missing)");
        }
        parseStyles(files.get("xl/styles.xml"));
        List<String> shared = parseSharedStrings(files.get("xl/sharedStrings.xml"));

        Map<String, String> rels = parseRels(files.get("xl/_rels/workbook.xml.rels"));
        Document wbDoc = parseXml(files.get("xl/workbook.xml"));
        NodeList sheetNodes = wbDoc.getElementsByTagName("sheet");

        Workbook wb = new Workbook(true);
        for (int i = 0; i < sheetNodes.getLength(); i++) {
            Element se = (Element) sheetNodes.item(i);
            String name = se.getAttribute("name");
            String rid = se.getAttribute("r:id");
            String target = rels.get(rid);
            if (target == null) target = "worksheets/sheet" + (i + 1) + ".xml";
            String path = target.startsWith("/") ? target.substring(1) : "xl/" + target;
            path = path.replace("xl/../", "");
            byte[] data = files.get(path);
            if (data == null) continue; // chartsheets etc.
            Sheet parsed = parseSheet(name, data, shared);
            String state = se.getAttribute("state");
            parsed.hidden = "hidden".equals(state) || "veryHidden".equals(state);
            wb.sheets.add(parsed);
        }
        if (wb.sheets.isEmpty()) wb.sheets.add(new Sheet("Sheet1", Workbook.MAX_ROWS, Workbook.MAX_COLS));
        wb.firstVisible(); // a workbook must show at least one sheet
        return wb;
    }

    // ---------------- zip / xml helpers ----------------

    private Map<String, byte[]> unzip(InputStream in) throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        ZipInputStream zip = new ZipInputStream(in);
        ZipEntry entry;
        while ((entry = zip.getNextEntry()) != null) {
            if (entry.isDirectory()) continue;
            String name = entry.getName();
            if (!(name.startsWith("xl/") || name.equals("[Content_Types].xml"))) continue;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            long total = 0;
            while ((n = zip.read(buf)) != -1) {
                total += n;
                if (total > MAX_ENTRY_BYTES) throw new IOException("File too large to open");
                bos.write(buf, 0, n);
            }
            out.put(name, bos.toByteArray());
        }
        return out;
    }

    private Document parseXml(byte[] xml) throws IOException {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(false);
            try {
                f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            } catch (Exception ignored) {
                // not supported by every parser (Android's); fine
            }
            DocumentBuilder b = f.newDocumentBuilder();
            return b.parse(new ByteArrayInputStream(xml));
        } catch (Exception e) {
            throw new IOException("Malformed XML in .xlsx: " + e.getMessage(), e);
        }
    }

    private Map<String, String> parseRels(byte[] xml) throws IOException {
        Map<String, String> m = new HashMap<>();
        if (xml == null) return m;
        NodeList l = parseXml(xml).getElementsByTagName("Relationship");
        for (int i = 0; i < l.getLength(); i++) {
            Element e = (Element) l.item(i);
            m.put(e.getAttribute("Id"), e.getAttribute("Target"));
        }
        return m;
    }

    /** Text of an <si> or <is>: direct <t> and rich-text <r><t>, skipping phonetic runs. */
    private String richText(Element el) {
        StringBuilder sb = new StringBuilder();
        for (Node n = el.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            String nm = n.getNodeName();
            if (nm.equals("t")) {
                sb.append(n.getTextContent());
            } else if (nm.equals("r")) {
                for (Node k = n.getFirstChild(); k != null; k = k.getNextSibling()) {
                    if (k.getNodeType() == Node.ELEMENT_NODE && k.getNodeName().equals("t")) {
                        sb.append(k.getTextContent());
                    }
                }
            }
        }
        return sb.toString();
    }

    private List<String> parseSharedStrings(byte[] xml) throws IOException {
        List<String> out = new ArrayList<>();
        if (xml == null) return out;
        NodeList si = parseXml(xml).getElementsByTagName("si");
        for (int i = 0; i < si.getLength(); i++) out.add(richText((Element) si.item(i)));
        return out;
    }

    // ---------------- styles ----------------

    private void parseStyles(byte[] xml) throws IOException {
        numFmts.clear();
        fonts.clear();
        fontExtra.clear();
        borders.clear();
        fills.clear();
        xfs.clear();
        if (xml == null) return;
        Document d = parseXml(xml);

        NodeList nf = d.getElementsByTagName("numFmt");
        for (int i = 0; i < nf.getLength(); i++) {
            Element e = (Element) nf.item(i);
            try {
                numFmts.put(Integer.parseInt(e.getAttribute("numFmtId")), e.getAttribute("formatCode"));
            } catch (NumberFormatException ignored) {
                // skip malformed entry
            }
        }
        Element fontsEl = firstElement(d, "fonts");
        if (fontsEl != null) {
            for (Element f : childElements(fontsEl, "font")) {
                fonts.add(new boolean[]{flag(f, "b"), flag(f, "i"), flag(f, "u")});
                int size = 0, colour = 0;
                Element sz = firstChild(f, "sz");
                if (sz != null) {
                    try {
                        size = (int) Math.round(Double.parseDouble(sz.getAttribute("val")));
                    } catch (NumberFormatException ignored) {
                        size = 0;
                    }
                    if (size == 11) size = 0;
                }
                Element col = firstChild(f, "color");
                if (col != null && col.hasAttribute("rgb")) {
                    try {
                        int rgb = (int) Long.parseLong(col.getAttribute("rgb"), 16) & 0xFFFFFF;
                        if (rgb != 0) colour = rgb | 0xFF000000;
                    } catch (NumberFormatException ignored) {
                        colour = 0;
                    }
                }
                fontExtra.add(new int[]{size, colour});
            }
        }
        Element fillsEl = firstElement(d, "fills");
        if (fillsEl != null) {
            for (Element f : childElements(fillsEl, "fill")) {
                int color = 0;
                Element pf = firstChild(f, "patternFill");
                if (pf != null && "solid".equals(pf.getAttribute("patternType"))) {
                    Element fg = firstChild(pf, "fgColor");
                    if (fg != null && fg.hasAttribute("rgb")) {
                        try {
                            color = (int) Long.parseLong(fg.getAttribute("rgb"), 16) | 0xFF000000;
                        } catch (NumberFormatException ignored) {
                            color = 0;
                        }
                    }
                }
                fills.add(color);
            }
        }
        Element bordersEl = firstElement(d, "borders");
        if (bordersEl != null) {
            for (Element b : childElements(bordersEl, "border")) {
                boolean any = false;
                for (String side : new String[]{"left", "right", "top", "bottom"}) {
                    Element se = firstChild(b, side);
                    if (se != null && !se.getAttribute("style").isEmpty()) any = true;
                }
                borders.add(any);
            }
        }
        Element xfsEl = firstElement(d, "cellXfs");
        if (xfsEl != null) {
            for (Element x : childElements(xfsEl, "xf")) {
                Xf xf = new Xf();
                xf.numFmtId = intAttr(x, "numFmtId");
                xf.fontId = intAttr(x, "fontId");
                xf.fillId = intAttr(x, "fillId");
                xf.borderId = intAttr(x, "borderId");
                Element al = firstChild(x, "alignment");
                if (al != null) {
                    String h = al.getAttribute("horizontal");
                    xf.hAlign = h.equals("left") ? 1 : h.equals("center") || h.equals("centerContinuous") ? 2
                            : h.equals("right") ? 3 : 0;
                }
                xfs.add(xf);
            }
        }
    }

    private boolean flag(Element font, String tag) {
        Element e = firstChild(font, tag);
        if (e == null) return false;
        String v = e.getAttribute("val");
        return !(v.equals("0") || v.equals("false"));
    }

    private int intAttr(Element e, String a) {
        try {
            return Integer.parseInt(e.getAttribute(a));
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private Element firstElement(Document d, String tag) {
        NodeList l = d.getElementsByTagName(tag);
        return l.getLength() == 0 ? null : (Element) l.item(0);
    }

    private Element firstChild(Element parent, String tag) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() == Node.ELEMENT_NODE && n.getNodeName().equals(tag)) return (Element) n;
        }
        return null;
    }

    private List<Element> childElements(Element parent, String tag) {
        List<Element> out = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() == Node.ELEMENT_NODE && n.getNodeName().equals(tag)) out.add((Element) n);
        }
        return out;
    }

    private static final Pattern STRIP = Pattern.compile("\"[^\"]*\"|\\[[^\\]]*\\]|\\\\.");

    CellFormat formatFor(int id) {
        switch (id) {
            case 0: return CellFormat.GENERAL;
            case 1: case 3: return CellFormat.INTEGER;
            case 2: case 4: return CellFormat.NUMBER;
            case 9: case 10: return CellFormat.PERCENTAGE;
            case 5: case 6: case 7: case 8: case 41: case 42: case 43: case 44: return CellFormat.CURRENCY;
            case 14: case 15: case 16: case 17: case 22: case 45: case 46: case 47: return CellFormat.DATE;
            case 49: return CellFormat.TEXT;
            default:
        }
        String code = numFmts.get(id);
        if (code == null) return CellFormat.GENERAL;
        String c = STRIP.matcher(code).replaceAll("").toLowerCase();
        if (c.contains("y") || (c.contains("d") && c.contains("m") && !c.contains("h"))) return CellFormat.DATE;
        if (c.contains("@")) return CellFormat.TEXT;
        if (c.contains("%")) return CellFormat.PERCENTAGE;
        String noLocale = code.replaceAll("\\[\\$-[^\\]]*\\]", "");
        if (noLocale.matches("(?s).*[$\u20B9\u20AC\u00A3\u00A5].*") || noLocale.contains("Rs")) {
            return CellFormat.CURRENCY;
        }
        if (c.contains("0.0") || c.contains("#.0")) return CellFormat.NUMBER;
        if (c.contains("0")) return CellFormat.INTEGER;
        return CellFormat.GENERAL;
    }

    private void applyStyle(Cell cell, int styleIdx) {
        if (styleIdx < 0 || styleIdx >= xfs.size()) return;
        Xf xf = xfs.get(styleIdx);
        cell.format = formatFor(xf.numFmtId);
        if (xf.fontId >= 0 && xf.fontId < fonts.size()) {
            cell.bold = fonts.get(xf.fontId)[0];
            cell.italic = fonts.get(xf.fontId)[1];
            cell.underline = fonts.get(xf.fontId)[2];
            if (xf.fontId < fontExtra.size()) {
                cell.fontSize = fontExtra.get(xf.fontId)[0];
                cell.textColor = fontExtra.get(xf.fontId)[1];
            }
        }
        cell.hAlign = xf.hAlign;
        if (xf.borderId > 0 && xf.borderId < borders.size()) cell.border = borders.get(xf.borderId);
        if (xf.fillId >= 0 && xf.fillId < fills.size()) cell.bgColor = fills.get(xf.fillId);
    }

    // ---------------- sheet ----------------

    private static final class Shared {
        String formula;
        int row, col;
    }

    private Sheet parseSheet(String name, byte[] xml, List<String> shared) throws IOException {
        Document doc = parseXml(xml);
        NodeList cellNodes = doc.getElementsByTagName("c");

        List<Object[]> loaded = new ArrayList<>(); // {row, col, Cell}
        Map<String, Shared> masters = new HashMap<>();
        int maxRow = 0, maxCol = 0;

        for (int i = 0; i < cellNodes.getLength(); i++) {
            Element c = (Element) cellNodes.item(i);
            String ref = c.getAttribute("r");
            int[] rc = parseRef(ref);
            if (rc == null) continue;
            maxRow = Math.max(maxRow, rc[0]);
            maxCol = Math.max(maxCol, rc[1]);

            Cell cell = new Cell();
            applyStyle(cell, c.hasAttribute("s") ? intAttr(c, "s") : 0);

            String type = c.getAttribute("t");
            Element fEl = firstChild(c, "f");
            Element vEl = firstChild(c, "v");
            String v = vEl == null ? null : vEl.getTextContent();

            if (fEl != null) {
                String text = fEl.getTextContent();
                if (text != null) text = text.replace("_xlfn.", "").replace("_xlws.", "").trim();
                String ftype = fEl.getAttribute("t");
                String si = fEl.getAttribute("si");
                if ("shared".equals(ftype) && !si.isEmpty()) {
                    if (text != null && !text.isEmpty()) {
                        Shared m = new Shared();
                        m.formula = text;
                        m.row = rc[0];
                        m.col = rc[1];
                        masters.put(si, m);
                    } else if (masters.containsKey(si)) {
                        Shared m = masters.get(si);
                        text = FormulaShifter.shift(m.formula, rc[0] - m.row, rc[1] - m.col);
                    }
                }
                if (text != null && !text.isEmpty()) {
                    cell.rawContent = "=" + text;
                    // A formula stored in a Text-formatted cell is still a formula in the file.
                    if (cell.format == CellFormat.TEXT) cell.format = CellFormat.GENERAL;
                    if (v != null) {
                        cell.importedCache = "b".equals(type) ? (v.trim().equals("1") ? "TRUE" : "FALSE") : v;
                    }
                    loaded.add(new Object[]{rc[0], rc[1], cell});
                    continue;
                }
            }

            switch (type) {
                case "s": {
                    int idx;
                    try {
                        idx = Integer.parseInt(v == null ? "-1" : v.trim());
                    } catch (NumberFormatException e) {
                        idx = -1;
                    }
                    cell.rawContent = idx >= 0 && idx < shared.size() ? shared.get(idx) : "";
                    textGuard(cell);
                    break;
                }
                case "inlineStr": {
                    Element is = firstChild(c, "is");
                    cell.rawContent = is == null ? "" : richText(is);
                    textGuard(cell);
                    break;
                }
                case "str":
                    cell.rawContent = v == null ? "" : v;
                    textGuard(cell);
                    break;
                case "b":
                    cell.rawContent = v != null && v.trim().equals("1") ? "TRUE" : "FALSE";
                    break;
                case "e":
                    cell.rawContent = v == null ? "" : v;
                    if (!cell.rawContent.isEmpty()) cell.format = CellFormat.TEXT;
                    break;
                default:
                    cell.rawContent = v == null ? "" : v.trim();
            }
            loaded.add(new Object[]{rc[0], rc[1], cell});
        }

        int rows = Math.max(Workbook.MAX_ROWS, maxRow + 1);
        int cols = Math.max(Workbook.MAX_COLS, maxCol + 1);
        Sheet sheet = new Sheet(name == null || name.isEmpty() ? "Sheet" : name, rows, cols);
        for (Object[] o : loaded) sheet.set((Integer) o[0], (Integer) o[1], (Cell) o[2]);

        NodeList colNodes = doc.getElementsByTagName("col");
        for (int i = 0; i < colNodes.getLength(); i++) {
            Element ce = (Element) colNodes.item(i);
            try {
                int min = Integer.parseInt(ce.getAttribute("min")) - 1;
                int maxAll = Integer.parseInt(ce.getAttribute("max")) - 1;
                if (isTrue(ce.getAttribute("hidden"))) {
                    for (int c = Math.max(0, min); c <= maxAll && c < cols; c++) sheet.hiddenCols.add(c);
                }
                if (ce.hasAttribute("style")) {
                    int st = intAttr(ce, "style");
                    if (st > 0) {
                        Cell tpl = new Cell();
                        applyStyle(tpl, st);
                        if (tpl.hasStyle()) {
                            for (int c = Math.max(0, min); c <= maxAll && c < cols; c++) sheet.colStyles.put(c, tpl.copy());
                        }
                    }
                }
                if (ce.getAttribute("width").isEmpty()) continue;
                int max = Math.min(maxAll, min + 200);
                double chars = Double.parseDouble(ce.getAttribute("width"));
                float dp = (float) Math.max(20, Math.min(600, chars * 10 + 12));
                for (int c = Math.max(0, min); c <= max && c < cols; c++) sheet.colWidths.put(c, dp);
            } catch (NumberFormatException ignored) {
                // skip malformed column definition
            }
        }
        NodeList rowNodes = doc.getElementsByTagName("row");
        for (int i = 0; i < rowNodes.getLength(); i++) {
            Element re = (Element) rowNodes.item(i);
            if (isTrue(re.getAttribute("customFormat")) && re.hasAttribute("s")) {
                try {
                    int sr = Integer.parseInt(re.getAttribute("r")) - 1;
                    Cell tpl = new Cell();
                    applyStyle(tpl, intAttr(re, "s"));
                    if (sr >= 0 && sr < rows && tpl.hasStyle()) sheet.rowStyles.put(sr, tpl);
                } catch (NumberFormatException ignored) {
                    // skip malformed row
                }
            }
            if (isTrue(re.getAttribute("hidden"))) {
                try {
                    int hr = Integer.parseInt(re.getAttribute("r")) - 1;
                    if (hr >= 0 && hr < rows) sheet.hiddenRows.add(hr);
                } catch (NumberFormatException ignored) {
                    // skip malformed row
                }
            }
            if (!"1".equals(re.getAttribute("customHeight")) || re.getAttribute("ht").isEmpty()) continue;
            try {
                int r = Integer.parseInt(re.getAttribute("r")) - 1;
                float dp = (float) Math.max(12, Math.min(400, Double.parseDouble(re.getAttribute("ht")) * 2.5));
                if (r >= 0 && r < rows) sheet.rowHeights.put(r, dp);
            } catch (NumberFormatException ignored) {
                // skip malformed row definition
            }
        }
        NodeList mergeNodes = doc.getElementsByTagName("mergeCell");
        for (int i = 0; i < mergeNodes.getLength(); i++) {
            String ref = ((Element) mergeNodes.item(i)).getAttribute("ref");
            int colon = ref.indexOf(':');
            if (colon < 0) continue;
            int[] a = parseRef(ref.substring(0, colon)), b = parseRef(ref.substring(colon + 1));
            if (a == null || b == null) continue;
            int r0 = Math.min(a[0], b[0]), r1 = Math.max(a[0], b[0]);
            int c0 = Math.min(a[1], b[1]), c1 = Math.max(a[1], b[1]);
            if (r1 >= rows || c1 >= cols) continue;
            if (r0 != r1 || c0 != c1) sheet.merges.add(new int[]{r0, c0, r1, c1});
        }
        return sheet;
    }

    private static boolean isTrue(String v) {
        return "1".equals(v) || "true".equalsIgnoreCase(v);
    }

    /** Text that merely looks like a number stays text (IDs like 007). */
    private void textGuard(Cell cell) {
        if (cell.format == CellFormat.GENERAL
                && (FormulaEngine.NUMERIC_TEXT.matcher(cell.rawContent.trim()).matches()
                || cell.rawContent.startsWith("="))) {
            cell.format = CellFormat.TEXT;
        }
    }

    private int[] parseRef(String ref) {
        if (ref == null || ref.isEmpty()) return null;
        int i = 0;
        while (i < ref.length() && Character.isLetter(ref.charAt(i))) i++;
        if (i == 0 || i == ref.length()) return null;
        try {
            return new int[]{Integer.parseInt(ref.substring(i)) - 1, Sheet.lettersToCol(ref.substring(0, i))};
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
