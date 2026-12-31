package com.officelite.app.core;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Writes a Workbook (or one Sheet) as a standards-compliant .xlsx file using
 * only java.util.zip. Keeps number formats, bold, italic and fill colour.
 * With valuesOnly=true every formula is replaced by its computed value --
 * the "extract sheet with values only" export.
 * Computed values must be current (run FormulaEngine.recalculate first).
 */
public class XlsxWriter {

    private static final String NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";

    // ---- style table built while writing ----
    private final List<String> xfKeys = new ArrayList<>();
    private final List<int[]> xfs = new ArrayList<>(); // numFmtId, fontId, fillId
    private final List<String> fontKeys = new ArrayList<>();
    private final List<Integer> fills = new ArrayList<>();
    private final List<String> borderKeys = new ArrayList<>();
    private final List<String> customFmts = new ArrayList<>(); // ids from 166
    private final List<String> dxfKeys = new ArrayList<>();
    private final List<Cell> dxfCells = new ArrayList<>();
    private final List<String> styleNames = new ArrayList<>();
    private final List<int[]> styleXfs = new ArrayList<>(); // one per named style: numFmt, font, fill, border

    public void write(Sheet sheet, OutputStream out, boolean valuesOnly) throws IOException {
        Workbook wb = new Workbook(true);
        wb.sheets.add(sheet);
        write(wb, out, valuesOnly);
    }

    /** xlsx (default), xlsm, xltx or xltm: the kind of file written (macros are kept for xlsm/xltm when the file had them). */
    public String variant = "xlsx";
    private boolean withVba;

    public void write(Workbook wb, OutputStream out, boolean valuesOnly) throws IOException {
        withVba = wb.vbaProject != null && (variant.equals("xlsm") || variant.equals("xltm"));
        for (Sheet s : wb.sheets) s.ensureLoaded(); // lazily read sheets are read now (row sizes etc. come with the cells)
        xfKeys.clear();
        xfs.clear();
        fontKeys.clear();
        fills.clear();
        borderKeys.clear();
        customFmts.clear();
        styleNames.clear();
        styleXfs.clear();
        dxfKeys.clear();
        dxfCells.clear();
        borderKeys.add("0|0|0|0|0|0|0|0");
        fontKeys.add("0|0|0|0|11|0|");
        fills.add(0);
        fills.add(-1); // gray125 placeholder required by the spec
        xfKeys.add("0|0|0|0");
        xfs.add(new int[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0});

        List<String> names = uniqueNames(wb);
        parts = new XlsxParts(wb.sheets.size());
        if (!valuesOnly) {
            PivotXlsx.add(wb, names, parts);
            FloatXlsx.add(wb, names, parts);
        }
        linkRids.clear();
        for (int i = 0; i < wb.sheets.size(); i++) {
            for (java.util.Map.Entry<Long, CellLink> le : wb.sheets.get(i).links.entrySet()) {
                if (le.getValue().internal) continue;
                linkRids.put(i + ":" + le.getKey(), parts.sheetRelExternal(i, XlsxParts.REL + "hyperlink", xml(le.getValue().target)));
            }
        }
        ZipOutputStream zip = new ZipOutputStream(out);
        put(zip, "[Content_Types].xml", contentTypes(wb.sheets.size()));
        put(zip, "_rels/.rels", ROOT_RELS);
        put(zip, "xl/workbook.xml", workbookXml(names, wb));
        put(zip, "xl/_rels/workbook.xml.rels", workbookRels(wb.sheets.size()));
        if (withVba) {
            zip.putNextEntry(new ZipEntry("xl/vbaProject.bin"));
            zip.write(wb.vbaProject);
            zip.closeEntry();
        }
        for (java.util.Map.Entry<String, String> en : parts.files.entrySet()) put(zip, en.getKey(), en.getValue());
        for (java.util.Map.Entry<Integer, List<String[]>> en : parts.sheetRels().entrySet()) {
            put(zip, "xl/worksheets/_rels/sheet" + (en.getKey() + 1) + ".xml.rels", XlsxParts.relsXml(en.getValue()));
        }
        // sheets are streamed one after the other (a big sheet is never held as one string); styles.xml is
        // written afterwards because the styles in use are only known once every cell has been written
        for (int i = 0; i < wb.sheets.size(); i++) {
            sheetIdx = i;
            zip.putNextEntry(new ZipEntry("xl/worksheets/sheet" + (i + 1) + ".xml"));
            sheetXml(wb.sheets.get(i), valuesOnly, zip);
            zip.closeEntry();
        }
        put(zip, "xl/styles.xml", stylesXml());
        String pivots = Pivot.writeAll(wb);
        if (pivots != null) put(zip, "xl/officelite-pivots.xml", pivots);
        String floats = valuesOnly ? null : FloatObj.writeAll(wb);
        if (floats != null) put(zip, "xl/officelite-floats.xml", floats);
        zip.finish();
    }

    private XlsxParts parts = new XlsxParts(0);
    private int sheetIdx;

    private List<String> uniqueNames(Workbook wb) {
        List<String> names = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (Sheet s : wb.sheets) {
            String base = Workbook.sanitizeName(s.name);
            if (base.isEmpty()) base = "Sheet";
            String n = base;
            int i = 2;
            while (used.contains(n.toLowerCase())) {
                String suffix = "_" + i++;
                n = (base.length() + suffix.length() > 31 ? base.substring(0, 31 - suffix.length()) : base) + suffix;
            }
            used.add(n.toLowerCase());
            names.add(n);
        }
        return names;
    }

    private void put(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    // ---- sheet ----

    private void sheetXml(Sheet sheet, boolean valuesOnly, java.io.OutputStream os) throws IOException {
        StringBuilder sb = new StringBuilder(HEAD);
        sb.append("<worksheet xmlns=\"").append(NS).append("\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">");
        if (!sheet.summaryBelow || !sheet.summaryRight || sheet.tabColor != 0 || sheet.page.fitWidth) {
            sb.append("<sheetPr>");
            if (sheet.tabColor != 0) sb.append("<tabColor rgb=\"").append(String.format("%08X", sheet.tabColor | 0xFF000000)).append("\"/>");
            if (!sheet.summaryBelow || !sheet.summaryRight) {
                sb.append("<outlinePr summaryBelow=\"").append(sheet.summaryBelow ? 1 : 0)
                        .append("\" summaryRight=\"").append(sheet.summaryRight ? 1 : 0).append("\"/>");
            }
            if (sheet.page.fitWidth) sb.append("<pageSetUpPr fitToPage=\"1\"/>");
            sb.append("</sheetPr>");
        }
        sheetViewXml(sb, sheet, sheetIdx);
        int maxRowLevel = Outline.maxLevel(sheet, true), maxColLevel = Outline.maxLevel(sheet, false);
        if (maxRowLevel > 0 || maxColLevel > 0) {
            sb.append("<sheetFormatPr defaultRowHeight=\"15\"");
            if (maxRowLevel > 0) sb.append(" outlineLevelRow=\"").append(maxRowLevel).append("\"");
            if (maxColLevel > 0) sb.append(" outlineLevelCol=\"").append(maxColLevel).append("\"");
            sb.append("/>");
        }
        java.util.Set<Integer> collapsedCols = Outline.collapsedSummaries(sheet, false);
        if (!sheet.colWidths.isEmpty() || !sheet.hiddenCols.isEmpty() || !sheet.colStyles.isEmpty()
                || !sheet.colLevel.isEmpty() || !collapsedCols.isEmpty()) {
            sb.append("<cols>");
            java.util.TreeSet<Integer> colKeys = new java.util.TreeSet<>(sheet.colWidths.keySet());
            colKeys.addAll(sheet.hiddenCols);
            colKeys.addAll(sheet.colStyles.keySet());
            colKeys.addAll(sheet.colLevel.keySet());
            for (int cc : collapsedCols) if (cc >= 0 && cc < sheet.colCount) colKeys.add(cc);
            for (int col : colKeys) {
                Float w = sheet.colWidths.get(col);
                double chars = w == null ? 9.14 : Math.max(1.0, (w - 12.0) / 10.0);
                sb.append("<col min=\"").append(col + 1).append("\" max=\"").append(col + 1)
                        .append("\" width=\"").append(String.format(java.util.Locale.US, "%.2f", chars)).append("\"");
                if (w != null) sb.append(" customWidth=\"1\"");
                Cell ct = sheet.colStyles.get(col);
                if (ct != null && styleIndex(ct) != 0) sb.append(" style=\"").append(styleIndex(ct)).append("\"");
                if (sheet.hiddenCols.contains(col)) sb.append(" hidden=\"1\"");
                int cl = Outline.levelOf(sheet, false, col);
                if (cl > 0) sb.append(" outlineLevel=\"").append(cl).append("\"");
                if (collapsedCols.contains(col)) sb.append(" collapsed=\"1\"");
                sb.append("/>");
            }
            sb.append("</cols>");
        }
        sb.append("<sheetData>");
        os.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        sb.setLength(0);
        java.util.Set<Long> keySet = sheet.rawMap().keySet();
        long[] sortedKeys = new long[keySet.size()];
        int nk = 0;
        for (Long k : keySet) sortedKeys[nk++] = k;
        java.util.Arrays.sort(sortedKeys, 0, nk);
        // rows that carry no cells but have a custom height or are hidden still need a <row>
        java.util.TreeSet<Integer> extraRows = new java.util.TreeSet<>(sheet.rowHeights.keySet());
        extraRows.addAll(sheet.hiddenRows);
        extraRows.addAll(sheet.rowStyles.keySet());
        extraRows.addAll(sheet.rowLevel.keySet());
        collapsedRowSet = Outline.collapsedSummaries(sheet, true);
        for (int cr : collapsedRowSet) if (cr >= 0 && cr < sheet.rowCount) extraRows.add(cr);
        int currentRow = -1;
        for (int ki = 0; ki < nk; ki++) {
            long key = sortedKeys[ki];
            int r = Sheet.rowOf(key), c = Sheet.colOf(key);
            Cell cell = sheet.getIfPresent(r, c);
            if (cell == null) continue;
            if (sb.length() > (1 << 16)) {
                os.write(sb.toString().getBytes(StandardCharsets.UTF_8));
                sb.setLength(0);
            }
            if (cell.isEmpty() && !cell.hasStyle() && sheet.styleTemplate(r, c) == null) continue;
            if (r != currentRow) {
                if (currentRow >= 0) sb.append("</row>");
                while (!extraRows.isEmpty() && extraRows.first() < r) {
                    int er = extraRows.pollFirst();
                    if (er == currentRow) continue;
                    openRow(sb, sheet, er);
                    sb.append("</row>");
                }
                extraRows.remove(r);
                openRow(sb, sheet, r);
                currentRow = r;
            }
            appendCell(sb, cell, Sheet.cellRef(r, c), valuesOnly);
        }
        if (currentRow >= 0) sb.append("</row>");
        for (int er : extraRows) {
            if (er <= currentRow) continue;
            openRow(sb, sheet, er);
            sb.append("</row>");
        }
        sb.append("</sheetData>");
        if (sheet.protection != null) sb.append(sheet.protection.toXml());
        scenariosXml(sb, sheet);
        filterXml(sb, sheet);
        if (!sheet.merges.isEmpty()) {
            sb.append("<mergeCells count=\"").append(sheet.merges.size()).append("\">");
            for (int[] m : sheet.merges) {
                sb.append("<mergeCell ref=\"").append(Sheet.cellRef(m[0], m[1])).append(":")
                        .append(Sheet.cellRef(m[2], m[3])).append("\"/>");
            }
            sb.append("</mergeCells>");
        }
        condXml(sb, sheet);
        validationXml(sb, sheet);
        linksXml(sb, sheet);
        pageXml(sb, sheet);
        sb.append(parts.tailOf(sheetIdx));
        sb.append("</worksheet>");
        os.write(sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    private void openRow(StringBuilder sb, Sheet sheet, int r) {
        sb.append("<row r=\"").append(r + 1).append("\"");
        Float rh = sheet.rowHeights.get(r);
        if (rh != null) {
            sb.append(" ht=\"").append(String.format(java.util.Locale.US, "%.1f", rh / 2.5))
                    .append("\" customHeight=\"1\"");
        }
        Cell rt = sheet.rowStyles.get(r);
        if (rt != null && styleIndex(rt) != 0) sb.append(" s=\"").append(styleIndex(rt)).append("\" customFormat=\"1\"");
        if (sheet.hiddenRows.contains(r)) sb.append(" hidden=\"1\"");
        int rl = Outline.levelOf(sheet, true, r);
        if (rl > 0) sb.append(" outlineLevel=\"").append(rl).append("\"");
        if (collapsedRowSet.contains(r)) sb.append(" collapsed=\"1\"");
        sb.append(">");
    }

    private java.util.Set<Integer> collapsedRowSet = new java.util.HashSet<>();

    // ---- auto filter ----

    private static String rangeRef(int[] r) {
        return Sheet.cellRef(r[0], r[1]) + ":" + Sheet.cellRef(r[2], r[3]);
    }

    private static String filterOp(int op) {
        switch (op) {
            case DataFilter.OP_NE: case DataFilter.OP_NOT_CONTAINS: case DataFilter.OP_NOT_BEGINS: case DataFilter.OP_NOT_ENDS:
                return " operator=\"notEqual\"";
            case DataFilter.OP_GT: return " operator=\"greaterThan\"";
            case DataFilter.OP_GE: return " operator=\"greaterThanOrEqual\"";
            case DataFilter.OP_LT: return " operator=\"lessThan\"";
            case DataFilter.OP_LE: return " operator=\"lessThanOrEqual\"";
            default: return "";
        }
    }

    private static String filterVal(int op, String v) {
        String t = v;
        if (op == DataFilter.OP_CONTAINS || op == DataFilter.OP_NOT_CONTAINS) t = "*" + v + "*";
        else if (op == DataFilter.OP_BEGINS || op == DataFilter.OP_NOT_BEGINS) t = v + "*";
        else if (op == DataFilter.OP_ENDS || op == DataFilter.OP_NOT_ENDS) t = "*" + v;
        else {
            Double d = DataFilter.parseNumber(v);
            if (d != null && !v.trim().isEmpty()) t = ClipboardManager.plain(d);
        }
        return xml(t);
    }

    private void customXml(StringBuilder sb, DataFilter.Criteria cr) {
        sb.append("<customFilters").append(cr.op2 >= 0 && cr.and ? " and=\"1\"" : "").append(">");
        sb.append("<customFilter").append(filterOp(cr.op1)).append(" val=\"").append(filterVal(cr.op1, cr.v1)).append("\"/>");
        if (cr.op2 >= 0) sb.append("<customFilter").append(filterOp(cr.op2)).append(" val=\"").append(filterVal(cr.op2, cr.v2)).append("\"/>");
        sb.append("</customFilters>");
    }

    private void filterXml(StringBuilder sb, Sheet sheet) {
        DataFilter f = sheet.filter;
        if (f == null) return;
        sb.append("<autoFilter ref=\"").append(rangeRef(f.range)).append("\"");
        java.util.List<String> cols = new java.util.ArrayList<>();
        for (java.util.Map.Entry<Integer, DataFilter.Criteria> e : f.cols.entrySet()) {
            int col = e.getKey();
            if (col < f.range[1] || col > f.range[3]) continue;
            DataFilter.Criteria cr = e.getValue();
            StringBuilder cb = new StringBuilder("<filterColumn colId=\"").append(col - f.range[1]).append("\">");
            switch (cr.kind) {
                case DataFilter.K_VALUES: {
                    java.util.Map<String, String> real = new java.util.HashMap<>();
                    for (int r = f.range[0] + 1; r <= f.range[2]; r++) {
                        Cell c = sheet.get(r, col);
                        String t = c.displayText();
                        if (!t.isEmpty()) real.put(t.toLowerCase(java.util.Locale.ROOT),
                                c.isNumeric && !c.isBool && c.error == null ? FormulaEngine.general(c.computedNumber) : t);
                    }
                    cb.append("<filters").append(cr.blanks ? " blank=\"1\"" : "").append(">");
                    for (String v : cr.values) cb.append("<filter val=\"").append(xml(real.containsKey(v) ? real.get(v) : v)).append("\"/>");
                    cb.append("</filters>");
                    break;
                }
                case DataFilter.K_CUSTOM:
                    customXml(cb, cr);
                    break;
                case DataFilter.K_TOP:
                    cb.append("<top10").append(cr.top ? "" : " top=\"0\"").append(cr.percent ? " percent=\"1\"" : "")
                            .append(" val=\"").append(cr.n).append("\"/>");
                    break;
                case DataFilter.K_DYNAMIC:
                    cb.append("<dynamicFilter type=\"").append(xml(cr.dynamic)).append("\"/>");
                    break;
                case DataFilter.K_COLOR: {
                    if (cr.color == 0) continue; // "no fill" has no dxf form; the rows stay hidden
                    Cell t = new Cell();
                    if (cr.fill) t.bgColor(cr.color);
                    else t.textColor(cr.color);
                    cb.append("<colorFilter dxfId=\"").append(dxfId(t)).append("\"").append(cr.fill ? "" : " cellColor=\"0\"").append("/>");
                    break;
                }
                default:
                    continue;
            }
            cb.append("</filterColumn>");
            cols.add(cb.toString());
        }
        if (cols.isEmpty()) {
            sb.append("/>");
            return;
        }
        sb.append(">");
        for (String c : cols) sb.append(c);
        sb.append("</autoFilter>");
    }

    // ---- data validation ----

    private static String valOperand(DataValidation v, String f) {
        if (f == null || f.isEmpty()) return "";
        if (f.startsWith("=")) return xml(f.substring(1));
        if (v.type == DataValidation.T_LIST) return "&quot;" + xml(f) + "&quot;";
        if (v.type == DataValidation.T_DATE || v.type == DataValidation.T_TIME) {
            Double d = DataFilter.parseNumber(f);
            if (d != null) return ClipboardManager.plain(d);
        }
        return xml(f);
    }

    private final java.util.Map<String, String> linkRids = new java.util.HashMap<>();

    private void linksXml(StringBuilder sb, Sheet sheet) {
        if (sheet.links.isEmpty()) return;
        sb.append("<hyperlinks>");
        java.util.TreeMap<Long, CellLink> sorted = new java.util.TreeMap<>(sheet.links);
        for (java.util.Map.Entry<Long, CellLink> e : sorted.entrySet()) {
            CellLink l = e.getValue();
            String ref = Sheet.cellRef(Sheet.rowOf(e.getKey()), Sheet.colOf(e.getKey()));
            sb.append("<hyperlink ref=\"").append(ref).append("\"");
            if (l.internal) sb.append(" location=\"").append(xml(l.target)).append("\"");
            else {
                String id = linkRids.get(sheetIdx + ":" + e.getKey());
                if (id == null) continue;
                sb.append(" r:id=\"").append(id).append("\"");
            }
            if (!l.tip.isEmpty()) sb.append(" tooltip=\"").append(xml(l.tip)).append("\"");
            sb.append("/>");
        }
        sb.append("</hyperlinks>");
    }

    private void scenariosXml(StringBuilder sb, Sheet sheet) {
        if (sheet.scenarios.isEmpty()) return;
        sb.append("<scenarios>");
        for (Scenario sc : sheet.scenarios) {
            sb.append("<scenario name=\"").append(xml(sc.name)).append("\" count=\"").append(sc.cells.size()).append("\"");
            if (!sc.comment.isEmpty()) sb.append(" comment=\"").append(xml(sc.comment)).append("\"");
            sb.append(">");
            for (int i = 0; i < sc.cells.size(); i++) {
                sb.append("<inputCells r=\"").append(Sheet.cellRef(sc.cells.get(i)[0], sc.cells.get(i)[1])).append("\" val=\"").append(xml(sc.values.get(i))).append("\"/>");
            }
            sb.append("</scenario>");
        }
        sb.append("</scenarios>");
    }

    private void validationXml(StringBuilder sb, Sheet sheet) {
        java.util.List<DataValidation> list = new java.util.ArrayList<>();
        for (DataValidation v : sheet.validations) {
            if (!v.ranges.isEmpty() && (v.type != DataValidation.T_ANY || !v.inMsg.isEmpty() || !v.inTitle.isEmpty())) list.add(v);
        }
        if (list.isEmpty()) return;
        sb.append("<dataValidations count=\"").append(list.size()).append("\">");
        String[] types = {"none", "whole", "decimal", "list", "date", "time", "textLength", "custom"};
        String[] ops = {"between", "notBetween", "equal", "notEqual", "greaterThan", "lessThan", "greaterThanOrEqual", "lessThanOrEqual"};
        String[] styles = {"stop", "warning", "information"};
        for (DataValidation v : list) {
            sb.append("<dataValidation");
            if (v.type != DataValidation.T_ANY) sb.append(" type=\"").append(types[v.type]).append("\"");
            if (v.errorStyle != DataValidation.E_STOP) sb.append(" errorStyle=\"").append(styles[v.errorStyle]).append("\"");
            if (v.op != DataValidation.OP_BETWEEN) sb.append(" operator=\"").append(ops[v.op]).append("\"");
            if (v.allowBlank) sb.append(" allowBlank=\"1\"");
            if (v.type == DataValidation.T_LIST && !v.dropdown) sb.append(" showDropDown=\"1\"");
            if (v.showInput) sb.append(" showInputMessage=\"1\"");
            if (v.showError) sb.append(" showErrorMessage=\"1\"");
            if (!v.errTitle.isEmpty()) sb.append(" errorTitle=\"").append(xml(v.errTitle)).append("\"");
            if (!v.errMsg.isEmpty()) sb.append(" error=\"").append(xml(v.errMsg)).append("\"");
            if (!v.inTitle.isEmpty()) sb.append(" promptTitle=\"").append(xml(v.inTitle)).append("\"");
            if (!v.inMsg.isEmpty()) sb.append(" prompt=\"").append(xml(v.inMsg)).append("\"");
            sb.append(" sqref=\"");
            for (int i = 0; i < v.ranges.size(); i++) {
                int[] r = v.ranges.get(i);
                if (i > 0) sb.append(' ');
                sb.append(r[0] == r[2] && r[1] == r[3] ? Sheet.cellRef(r[0], r[1]) : rangeRef(r));
            }
            sb.append("\">");
            String a = valOperand(v, v.f1), b = valOperand(v, v.f2);
            if (!a.isEmpty()) sb.append("<formula1>").append(a).append("</formula1>");
            if (!b.isEmpty() && (v.op == DataValidation.OP_BETWEEN || v.op == DataValidation.OP_NOT_BETWEEN)
                    && v.type != DataValidation.T_LIST && v.type != DataValidation.T_CUSTOM) {
                sb.append("<formula2>").append(b).append("</formula2>");
            }
            sb.append("</dataValidation>");
        }
        sb.append("</dataValidations>");
    }

    private void appendCell(StringBuilder sb, Cell cell, String ref, boolean valuesOnly) {
        int style = styleIndex(cell);
        String s = style == 0 ? "" : " s=\"" + style + "\"";
        if (cell.isEmpty()) {
            sb.append("<c r=\"").append(ref).append("\"").append(s).append("/>");
            return;
        }
        if (cell.spillAnchor >= 0) { // a value that a dynamic-array formula spilled here
            if (cell.error != null) {
                sb.append("<c r=\"").append(ref).append("\"").append(s).append(" t=\"e\"><v>")
                        .append(xml(cell.error)).append("</v></c>");
            } else if (cell.isBool) {
                sb.append("<c r=\"").append(ref).append("\"").append(s).append(" t=\"b\"><v>")
                        .append(cell.computedNumber != 0 ? "1" : "0").append("</v></c>");
            } else if (cell.isNumeric) {
                sb.append("<c r=\"").append(ref).append("\"").append(s).append("><v>")
                        .append(ClipboardManager.plain(cell.computedNumber)).append("</v></c>");
            } else if (cell.computedText == null || cell.computedText.isEmpty()) {
                sb.append("<c r=\"").append(ref).append("\"").append(s).append("/>");
            } else {
                inline(sb, ref, s, cell.computedText);
            }
            return;
        }
        boolean formula = cell.isFormula() && !valuesOnly;
        if (formula) {
            String f = xml(XlsxFormulas.toFile(cell.rawContent.substring(1)));
            String fTag = "<f>";
            if (cell.spillRows > 0 && (cell.spillRows > 1 || cell.spillCols > 1)) {
                int[] rc = cellPos(ref);
                fTag = "<f t=\"array\" ref=\"" + ref + ":" + Sheet.cellRef(rc[0] + cell.spillRows - 1, rc[1] + cell.spillCols - 1) + "\">";
            }
            if (cell.error != null) {
                sb.append("<c r=\"").append(ref).append("\"").append(s).append(" t=\"e\">").append(fTag).append(f)
                        .append("</f><v>").append(xml(cell.error)).append("</v></c>");
            } else if (cell.isBool) {
                sb.append("<c r=\"").append(ref).append("\"").append(s).append(" t=\"b\">").append(fTag).append(f)
                        .append("</f><v>").append(cell.computedNumber != 0 ? "1" : "0").append("</v></c>");
            } else if (cell.isNumeric) {
                sb.append("<c r=\"").append(ref).append("\"").append(s).append(">").append(fTag).append(f)
                        .append("</f><v>").append(ClipboardManager.plain(cell.computedNumber)).append("</v></c>");
            } else {
                sb.append("<c r=\"").append(ref).append("\"").append(s).append(" t=\"str\">").append(fTag).append(f)
                        .append("</f><v>").append(xml(cell.computedText)).append("</v></c>");
            }
            return;
        }
        // plain value (or formula flattened to its value)
        if (cell.isFormula()) {
            if (cell.error != null) {
                sb.append("<c r=\"").append(ref).append("\"").append(s).append(" t=\"e\"><v>")
                        .append(xml(cell.error)).append("</v></c>");
                return;
            }
            if (cell.isBool) {
                sb.append("<c r=\"").append(ref).append("\"").append(s).append(" t=\"b\"><v>")
                        .append(cell.computedNumber != 0 ? "1" : "0").append("</v></c>");
                return;
            }
            if (cell.isNumeric) {
                sb.append("<c r=\"").append(ref).append("\"").append(s).append("><v>")
                        .append(ClipboardManager.plain(cell.computedNumber)).append("</v></c>");
                return;
            }
            if (cell.computedText == null || cell.computedText.isEmpty()) {
                // the formula gives nothing (""): keep only the look of the cell, not an empty text value
                sb.append("<c r=\"").append(ref).append("\"").append(s).append("/>");
                return;
            }
            inline(sb, ref, s, cell.computedText);
            return;
        }
        if (cell.isBool && cell.format != CellFormat.TEXT) {
            sb.append("<c r=\"").append(ref).append("\"").append(s).append(" t=\"b\"><v>")
                    .append(cell.computedNumber != 0 ? "1" : "0").append("</v></c>");
        } else if (cell.isNumeric && cell.format != CellFormat.TEXT) {
            sb.append("<c r=\"").append(ref).append("\"").append(s).append("><v>")
                    .append(ClipboardManager.plain(cell.computedNumber)).append("</v></c>");
        } else {
            inline(sb, ref, s, cell.rawContent);
        }
    }

    private static int[] cellPos(String ref) {
        int i = 0;
        while (i < ref.length() && Character.isLetter(ref.charAt(i))) i++;
        return new int[]{Integer.parseInt(ref.substring(i)) - 1, Sheet.lettersToCol(ref.substring(0, i))};
    }

    private void inline(StringBuilder sb, String ref, String s, String text) {
        sb.append("<c r=\"").append(ref).append("\"").append(s).append(" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                .append(xml(text)).append("</t></is></c>");
    }

    // ---- conditional formatting ----

    private static String rgb(int argb) {
        return String.format("%08X", argb | 0xFF000000);
    }

    private int dxfId(Cell f) {
        String k = CellStyles.serialize(f);
        int i = dxfKeys.indexOf(k);
        if (i < 0) {
            dxfKeys.add(k);
            dxfCells.add(f.copy());
            i = dxfKeys.size() - 1;
        }
        return i;
    }

    private void dxfXml(StringBuilder sb, Cell f) {
        sb.append("<dxf>");
        if (f.bold() || f.italic() || f.strike() || f.underline() || f.textColor() != 0) {
            sb.append("<font>");
            if (f.bold()) sb.append("<b/>");
            if (f.italic()) sb.append("<i/>");
            if (f.strike()) sb.append("<strike/>");
            if (f.underline()) sb.append("<u/>");
            if (f.textColor() != 0) sb.append("<color rgb=\"").append(rgb(f.textColor())).append("\"/>");
            sb.append("</font>");
        }
        if (f.bgColor() != 0) {
            sb.append("<fill><patternFill patternType=\"solid\"><fgColor rgb=\"").append(rgb(f.bgColor()))
                    .append("\"/><bgColor rgb=\"").append(rgb(f.bgColor())).append("\"/></patternFill></fill>");
        }
        boolean any = false;
        for (int i = 0; i < 4; i++) any |= f.sideStyle(i) != 0;
        if (any) {
            sb.append("<border>");
            String[] tags = {"top", "left", "bottom", "right"};
            int[] order = {1, 3, 0, 2};
            for (int o : order) {
                String nm = borderName(f.sideStyle(o));
                if (nm == null) continue;
                sb.append("<").append(tags[o]).append(" style=\"").append(nm).append("\">");
                int col = f.sideColor(o);
                sb.append(col == 0 ? "<color auto=\"1\"/>" : "<color rgb=\"" + rgb(col) + "\"/>");
                sb.append("</").append(tags[o]).append(">");
            }
            sb.append("</border>");
        }
        sb.append("</dxf>");
    }

    private static final String[] OPS = {"greaterThan", "lessThan", "greaterThanOrEqual", "lessThanOrEqual", "equal",
            "notEqual", "between", "notBetween"};

    /** Operand as written in a <formula>: numbers as is, formulas without '=', text in quotes. */
    private static String cfOperand(String v) {
        String t = v == null ? "" : v.trim();
        if (t.startsWith("=")) return xml(t.substring(1));
        if (FormulaEngine.NUMERIC_TEXT.matcher(t).matches()) return xml(t);
        return xml("\"" + t.replace("\"", "\"\"") + "\"");
    }

    private static String quote(String v) {
        return "\"" + (v == null ? "" : v).replace("\"", "\"\"") + "\"";
    }

    private void condXml(StringBuilder sb, Sheet sheet) {
        int prio = 1;
        for (CondRule r : sheet.condRules) {
            if (r.ranges.isEmpty()) continue;
            StringBuilder sq = new StringBuilder();
            for (int[] a : r.ranges) {
                if (sq.length() > 0) sq.append(' ');
                String s1 = Sheet.cellRef(a[0], a[1]), s2 = Sheet.cellRef(a[2], a[3]);
                sq.append(s1.equals(s2) ? s1 : s1 + ":" + s2);
            }
            String tl = Sheet.cellRef(r.ranges.get(0)[0], r.ranges.get(0)[1]);
            sb.append("<conditionalFormatting sqref=\"").append(sq).append("\"><cfRule");
            String body = "";
            String attrs = "";
            switch (r.type) {
                case CELL_IS:
                    attrs = " type=\"cellIs\" operator=\"" + OPS[r.op.ordinal()] + "\"";
                    body = "<formula>" + cfOperand(r.v1) + "</formula>";
                    if (r.op == CondRule.Op.BETWEEN || r.op == CondRule.Op.NOT_BETWEEN) {
                        body += "<formula>" + cfOperand(r.v2) + "</formula>";
                    }
                    break;
                case TEXT: {
                    String q = quote(r.v1), t = xml(r.v1);
                    if (r.textOp == CondRule.TextOp.CONTAINS) {
                        attrs = " type=\"containsText\" operator=\"containsText\" text=\"" + t + "\"";
                        body = "<formula>" + xml("NOT(ISERROR(SEARCH(" + q + "," + tl + ")))") + "</formula>";
                    } else if (r.textOp == CondRule.TextOp.NOT_CONTAINS) {
                        attrs = " type=\"notContainsText\" operator=\"notContains\" text=\"" + t + "\"";
                        body = "<formula>" + xml("ISERROR(SEARCH(" + q + "," + tl + "))") + "</formula>";
                    } else if (r.textOp == CondRule.TextOp.BEGINS) {
                        attrs = " type=\"beginsWith\" operator=\"beginsWith\" text=\"" + t + "\"";
                        body = "<formula>" + xml("LEFT(" + tl + ",LEN(" + q + "))=" + q) + "</formula>";
                    } else {
                        attrs = " type=\"endsWith\" operator=\"endsWith\" text=\"" + t + "\"";
                        body = "<formula>" + xml("RIGHT(" + tl + ",LEN(" + q + "))=" + q) + "</formula>";
                    }
                    break;
                }
                case DUPLICATE: attrs = " type=\"duplicateValues\""; break;
                case UNIQUE: attrs = " type=\"uniqueValues\""; break;
                case TOP:
                case BOTTOM:
                    attrs = " type=\"top10\" rank=\"" + r.n + "\"" + (r.percent ? " percent=\"1\"" : "")
                            + (r.type == CondRule.Type.BOTTOM ? " bottom=\"1\"" : "");
                    break;
                case ABOVE_AVG: attrs = " type=\"aboveAverage\""; break;
                case BELOW_AVG: attrs = " type=\"aboveAverage\" aboveAverage=\"0\""; break;
                case BLANKS:
                    attrs = " type=\"containsBlanks\"";
                    body = "<formula>" + xml("LEN(TRIM(" + tl + "))=0") + "</formula>";
                    break;
                case NON_BLANKS:
                    attrs = " type=\"notContainsBlanks\"";
                    body = "<formula>" + xml("LEN(TRIM(" + tl + "))>0") + "</formula>";
                    break;
                case ERRORS:
                    attrs = " type=\"containsErrors\"";
                    body = "<formula>" + xml("ISERROR(" + tl + ")") + "</formula>";
                    break;
                case FORMULA:
                    attrs = " type=\"expression\"";
                    body = "<formula>" + xml(r.v1.trim().startsWith("=") ? r.v1.trim().substring(1) : r.v1.trim())
                            + "</formula>";
                    break;
                case DATA_BAR:
                    attrs = " type=\"dataBar\"";
                    body = "<dataBar" + (r.showValue ? "" : " showValue=\"0\"")
                            + "><cfvo type=\"min\"/><cfvo type=\"max\"/><color rgb=\"" + rgb(r.barColor)
                            + "\"/></dataBar>";
                    break;
                case COLOR_SCALE: {
                    StringBuilder cs = new StringBuilder("<colorScale><cfvo type=\"min\"/>");
                    if (r.scale.length == 3) cs.append("<cfvo type=\"percentile\" val=\"50\"/>");
                    cs.append("<cfvo type=\"max\"/>");
                    for (int col : r.scale) cs.append("<color rgb=\"").append(rgb(col)).append("\"/>");
                    cs.append("</colorScale>");
                    attrs = " type=\"colorScale\"";
                    body = cs.toString();
                    break;
                }
                default: {
                    int set = Math.max(0, Math.min(CondRule.ICON_NAMES.length - 1, r.iconSet));
                    StringBuilder ic = new StringBuilder("<iconSet iconSet=\"" + CondRule.ICON_NAMES[set] + "\"");
                    if (!r.showValue) ic.append(" showValue=\"0\"");
                    if (r.iconReverse) ic.append(" reverse=\"1\"");
                    ic.append("><cfvo type=\"percent\" val=\"0\"/>");
                    String ty = r.iconNum ? "num" : "percent";
                    for (double th : r.iconThr) {
                        ic.append("<cfvo type=\"").append(ty).append("\" val=\"")
                                .append(FormulaEngine.general(th)).append("\"/>");
                    }
                    ic.append("</iconSet>");
                    attrs = " type=\"iconSet\"";
                    body = ic.toString();
                }
            }
            sb.append(attrs);
            if (r.isStyleRule()) sb.append(" dxfId=\"").append(dxfId(r.fmt)).append("\"");
            sb.append(" priority=\"").append(prio++).append("\"");
            if (r.stopIfTrue) sb.append(" stopIfTrue=\"1\"");
            sb.append(">").append(body).append("</cfRule></conditionalFormatting>");
        }
    }

    // ---- styles ----

    private int styleIndex(Cell cell) {
        if (!cell.hasStyle()) return 0;
        StringBuilder bk = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            if (i > 0) bk.append('|');
            bk.append(cell.sideStyle(i)).append('|').append(cell.sideColor(i));
        }
        String bks = bk.toString();
        int borderId = borderKeys.indexOf(bks);
        if (borderId < 0) {
            borderKeys.add(bks);
            borderId = borderKeys.size() - 1;
        }
        String fk = (cell.bold() ? "1" : "0") + "|" + (cell.italic() ? "1" : "0") + "|" + (cell.underline() ? "1" : "0")
                + "|" + (cell.strike() ? "1" : "0") + "|" + (cell.fontSize() == 0 ? 11 : cell.fontSize()) + "|"
                + cell.textColor() + "|" + cell.fontName();
        int fontId = fontKeys.indexOf(fk);
        if (fontId < 0) {
            fontKeys.add(fk);
            fontId = fontKeys.size() - 1;
        }
        int fillId = 0;
        if (cell.bgColor() != 0) {
            fillId = -1;
            // slots 0 (none) and 1 (gray125) are reserved; a white fill (-1) must not match the placeholder
            for (int fi = 2; fi < fills.size(); fi++) {
                if (fills.get(fi) == cell.bgColor()) {
                    fillId = fi;
                    break;
                }
            }
            if (fillId < 0) {
                fills.add(cell.bgColor());
                fillId = fills.size() - 1;
            }
        }
        int nf = numFmtIdFor(cell);
        String key = nf + "|" + fontId + "|" + fillId + "|" + cell.hAlign() + "|" + borderId + "|" + cell.vAlign() + "|"
                + (cell.wrap() ? 1 : 0) + "|" + cell.indent() + "|" + cell.rotation() + "|" + cell.styleName();
        key += "|" + (cell.unlocked() ? 1 : 0) + (cell.formulaHidden() ? 1 : 0);
        int idx = xfKeys.indexOf(key);
        if (idx >= 0) return idx;
        int xfId = 0;
        if (!cell.styleName().isEmpty()) {
            int si = styleNames.indexOf(cell.styleName());
            if (si < 0) {
                styleNames.add(cell.styleName());
                styleXfs.add(new int[]{nf, fontId, fillId, borderId});
                si = styleNames.size() - 1;
            }
            xfId = si + 1;
        }
        xfKeys.add(key);
        xfs.add(new int[]{nf, fontId, fillId, cell.hAlign(), borderId, cell.vAlign(), cell.wrap() ? 1 : 0, cell.indent(),
                cell.rotation(), xfId, cell.unlocked() ? 1 : 0, cell.formulaHidden() ? 1 : 0});
        return xfKeys.size() - 1;
    }

    private int numFmtIdFor(Cell cell) {
        if (cell.format == CellFormat.TIME) return 21;
        if (cell.format == CellFormat.CUSTOM) {
            String code = cell.numFmt() == null || cell.numFmt().isEmpty() ? "General" : cell.numFmt();
            if (code.equalsIgnoreCase("general")) return 0;
            int i = customFmts.indexOf(code);
            if (i < 0) {
                customFmts.add(code);
                i = customFmts.size() - 1;
            }
            return 166 + i;
        }
        return numFmtId(cell.format);
    }

    private static String borderName(int st) {
        switch (st) {
            case 1: return "thin";
            case 2: return "medium";
            case 3: return "thick";
            case 4: return "dashed";
            case 5: return "dotted";
            case 6: return "double";
            default: return null;
        }
    }

    static int numFmtId(CellFormat f) {
        switch (f) {
            case INTEGER: return 1;
            case NUMBER: return 2;
            case PERCENTAGE: return 10;
            case TEXT: return 49;
            case CURRENCY: return 164;
            case DATE: return 165;
            default: return 0;
        }
    }

    private String stylesXml() {
        StringBuilder sb = new StringBuilder(HEAD);
        sb.append("<styleSheet xmlns=\"").append(NS).append("\">");
        sb.append("<numFmts count=\"").append(2 + customFmts.size()).append("\">")
                .append("<numFmt numFmtId=\"164\" formatCode=\"&quot;₹&quot; #,##0.00\"/>")
                .append("<numFmt numFmtId=\"165\" formatCode=\"yyyy\\-mm\\-dd\"/>");
        for (int i = 0; i < customFmts.size(); i++) {
            sb.append("<numFmt numFmtId=\"").append(166 + i).append("\" formatCode=\"")
                    .append(xml(customFmts.get(i))).append("\"/>");
        }
        sb.append("</numFmts>");
        sb.append("<fonts count=\"").append(fontKeys.size()).append("\">");
        for (String fk : fontKeys) {
            String[] p = fk.split("\\|");
            sb.append("<font>");
            if (p[0].equals("1")) sb.append("<b/>");
            if (p[1].equals("1")) sb.append("<i/>");
            if (p[3].equals("1")) sb.append("<strike/>");
            if (p[2].equals("1")) sb.append("<u/>");
            sb.append("<sz val=\"").append(p[4]).append("\"/>");
            int tc = Integer.parseInt(p[5]);
            if (tc != 0) sb.append("<color rgb=\"").append(String.format("%08X", tc | 0xFF000000)).append("\"/>");
            String fname = p.length > 6 && !p[6].isEmpty() ? p[6] : "Calibri";
            sb.append("<name val=\"").append(xml(fname)).append("\"/></font>");
        }
        sb.append("</fonts><fills count=\"").append(fills.size()).append("\">");
        for (int i = 0; i < fills.size(); i++) {
            int col = fills.get(i);
            if (i == 0) sb.append("<fill><patternFill patternType=\"none\"/></fill>");
            else if (i == 1) sb.append("<fill><patternFill patternType=\"gray125\"/></fill>");
            else sb.append("<fill><patternFill patternType=\"solid\"><fgColor rgb=\"")
                    .append(String.format("%08X", col | 0xFF000000))
                    .append("\"/><bgColor indexed=\"64\"/></patternFill></fill>");
        }
        sb.append("</fills><borders count=\"").append(borderKeys.size()).append("\">");
        String[] sideTags = {"top", "left", "bottom", "right"};
        for (String bk : borderKeys) {
            String[] p = bk.split("\\|");
            sb.append("<border>");
            // schema order: left, right, top, bottom
            int[] order = {1, 3, 0, 2};
            for (int o : order) {
                int st = Integer.parseInt(p[o * 2]);
                int col = Integer.parseInt(p[o * 2 + 1]);
                String nm = borderName(st);
                if (nm == null) {
                    sb.append("<").append(sideTags[o]).append("/>");
                } else {
                    sb.append("<").append(sideTags[o]).append(" style=\"").append(nm).append("\">");
                    if (col == 0) sb.append("<color auto=\"1\"/>");
                    else sb.append("<color rgb=\"").append(String.format("%08X", col | 0xFF000000)).append("\"/>");
                    sb.append("</").append(sideTags[o]).append(">");
                }
            }
            sb.append("<diagonal/></border>");
        }
        sb.append("</borders>");
        sb.append("<cellStyleXfs count=\"").append(1 + styleXfs.size())
                .append("\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/>");
        for (int[] sx : styleXfs) {
            sb.append("<xf numFmtId=\"").append(sx[0]).append("\" fontId=\"").append(sx[1]).append("\" fillId=\"")
                    .append(sx[2]).append("\" borderId=\"").append(sx[3]).append("\"/>");
        }
        sb.append("</cellStyleXfs>");
        sb.append("<cellXfs count=\"").append(xfs.size()).append("\">");
        for (int[] x : xfs) {
            sb.append("<xf numFmtId=\"").append(x[0]).append("\" fontId=\"").append(x[1])
                    .append("\" fillId=\"").append(x[2]).append("\" borderId=\"").append(x[4]).append("\" xfId=\"").append(x[9]).append("\"")
                    .append(" applyNumberFormat=\"1\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\"");
            boolean al = x[3] != 0 || x[5] != 0 || x[6] != 0 || x[7] != 0 || x[8] != 0;
            boolean prot = x.length > 11 && (x[10] != 0 || x[11] != 0);
            if (prot && !al) {
                sb.append(" applyProtection=\"1\"><protection locked=\"").append(x[10] != 0 ? 0 : 1).append("\" hidden=\"").append(x[11]).append("\"/></xf>");
            } else if (al) {
                if (prot) sb.append(" applyProtection=\"1\"");
                sb.append(" applyAlignment=\"1\"><alignment");
                if (x[3] != 0) {
                    String h = x[3] == 1 ? "left" : x[3] == 2 ? "center" : x[3] == 3 ? "right" : "justify";
                    sb.append(" horizontal=\"").append(h).append("\"");
                }
                if (x[5] != 0) {
                    sb.append(" vertical=\"").append(x[5] == 1 ? "top" : x[5] == 2 ? "center" : "bottom").append("\"");
                }
                if (x[6] != 0) sb.append(" wrapText=\"1\"");
                if (x[7] != 0) sb.append(" indent=\"").append(x[7]).append("\"");
                if (x[8] != 0) sb.append(" textRotation=\"").append(x[8]).append("\"");
                sb.append("/>");
                if (prot) sb.append("<protection locked=\"").append(x[10] != 0 ? 0 : 1).append("\" hidden=\"").append(x[11]).append("\"/>");
                sb.append("</xf>");
            } else {
                sb.append("/>");
            }
        }
        sb.append("</cellXfs><cellStyles count=\"").append(1 + styleNames.size())
                .append("\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/>");
        for (int i = 0; i < styleNames.size(); i++) {
            sb.append("<cellStyle name=\"").append(xml(styleNames.get(i))).append("\" xfId=\"").append(i + 1)
                    .append("\"/>");
        }
        sb.append("</cellStyles>");
        if (!dxfCells.isEmpty()) {
            sb.append("<dxfs count=\"").append(dxfCells.size()).append("\">");
            for (Cell f : dxfCells) dxfXml(sb, f);
            sb.append("</dxfs>");
        }
        sb.append("</styleSheet>");
        return sb.toString();
    }

    // ---- package parts ----

    private String workbookXml(List<String> names, Workbook wb) {
        StringBuilder sb = new StringBuilder(HEAD);
        sb.append("<workbook xmlns=\"").append(NS)
                .append("\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">");
        if (wb.lockStructure) {
            sb.append("<workbookProtection lockStructure=\"1\"");
            if (!wb.structureHash.isEmpty()) sb.append(" workbookPassword=\"").append(wb.structureHash).append("\"");
            sb.append("/>");
        }
        sb.append("<sheets>");
        boolean anyVisible = false;
        for (Sheet sh : wb.sheets) anyVisible |= !sh.hidden;
        for (int i = 0; i < names.size(); i++) {
            sb.append("<sheet name=\"").append(xml(names.get(i))).append("\" sheetId=\"").append(i + 1)
                    .append("\" r:id=\"rId").append(i + 1).append("\"")
                    .append(wb.sheets.get(i).hidden && anyVisible ? " state=\"hidden\"" : "").append("/>");
        }
        sb.append("</sheets>");
        boolean anyPrint = false;
        for (Sheet ps : wb.sheets) if (ps.page.printArea != null || ps.page.titleRows != null || ps.page.titleCols != null) anyPrint = true;
        if (!wb.names.isEmpty() || anyPrint) {
            sb.append("<definedNames>");
            for (int si = 0; si < wb.sheets.size(); si++) {
                PageSetup pg = wb.sheets.get(si).page;
                if (pg.titleRows != null || pg.titleCols != null) {
                    String q = "'" + wb.sheets.get(si).name.replace("'", "''") + "'!";
                    StringBuilder v = new StringBuilder();
                    if (pg.titleCols != null) v.append(q).append("$").append(Sheet.colToLetters(pg.titleCols[0])).append(":$").append(Sheet.colToLetters(pg.titleCols[1]));
                    if (pg.titleRows != null) {
                        if (v.length() > 0) v.append(",");
                        v.append(q).append("$").append(pg.titleRows[0] + 1).append(":$").append(pg.titleRows[1] + 1);
                    }
                    sb.append("<definedName name=\"_xlnm.Print_Titles\" localSheetId=\"").append(si).append("\">").append(xml(v.toString())).append("</definedName>");
                }
                int[] pa = pg.printArea;
                if (pa == null) continue;
                String sn = wb.sheets.get(si).name.replace("'", "''");
                sb.append("<definedName name=\"_xlnm.Print_Area\" localSheetId=\"").append(si).append("\">'").append(xml(sn)).append("'!$")
                        .append(Sheet.colToLetters(pa[1])).append("$").append(pa[0] + 1).append(":$").append(Sheet.colToLetters(pa[3])).append("$").append(pa[2] + 1)
                        .append("</definedName>");
            }
            for (java.util.Map.Entry<String, String> en : wb.names.entrySet()) {
                sb.append("<definedName name=\"").append(xml(en.getKey())).append("\">")
                        .append(xml(XlsxFormulas.toFile(en.getValue()))).append("</definedName>");
            }
            sb.append("</definedNames>");
        }
        sb.append("<calcPr calcId=\"191029\" fullCalcOnLoad=\"1\"/>").append(parts.workbookTail).append("</workbook>");
        return sb.toString();
    }

    private static String num(double d) {
        return String.format(java.util.Locale.US, "%s", d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d));
    }

    /** View settings: zoom, grid lines, headings, formulas, page layout mode and frozen / split panes. */
    private void sheetViewXml(StringBuilder sb, Sheet sh, int idx) {
        sb.append("<sheetViews><sheetView");
        if (!sh.showGrid) sb.append(" showGridLines=\"0\"");
        if (!sh.showHeadings) sb.append(" showRowColHeaders=\"0\"");
        if (sh.showFormulas) sb.append(" showFormulas=\"1\"");
        if (idx == 0) sb.append(" tabSelected=\"1\"");
        if (sh.viewMode == 1) sb.append(" view=\"pageLayout\"");
        else if (sh.viewMode == 2) sb.append(" view=\"pageBreakPreview\"");
        int z = Math.max(10, Math.min(400, sh.zoomPct));
        sb.append(" zoomScale=\"").append(z).append("\" zoomScaleNormal=\"").append(z).append("\" workbookViewId=\"0\"");
        boolean frozen = sh.freezeRows > 0 || sh.freezeCols > 0;
        boolean split = !frozen && (sh.splitRows > 0 || sh.splitCols > 0);
        if (!frozen && !split) {
            sb.append("/></sheetViews>");
            return;
        }
        int fr = frozen ? sh.freezeRows : sh.splitRows, fc = frozen ? sh.freezeCols : sh.splitCols;
        sb.append("><pane");
        if (fc > 0) sb.append(" xSplit=\"").append(frozen ? String.valueOf(fc) : num(twips(sh, fc, true))).append("\"");
        if (fr > 0) sb.append(" ySplit=\"").append(frozen ? String.valueOf(fr) : num(twips(sh, fr, false))).append("\"");
        sb.append(" topLeftCell=\"").append(Sheet.cellRef(fr, fc)).append("\" activePane=\"")
                .append(fr > 0 && fc > 0 ? "bottomRight" : fr > 0 ? "bottomLeft" : "topRight").append("\" state=\"")
                .append(frozen ? "frozen" : "split").append("\"/></sheetView></sheetViews>");
    }

    /** Distance from the top / left edge to the start of row / column n, in twentieths of a point. */
    private static double twips(Sheet sh, int n, boolean cols) {
        double dp = 0;
        for (int i = 0; i < n; i++) {
            Float w = cols ? sh.colWidths.get(i) : sh.rowHeights.get(i);
            dp += w != null ? w : (cols ? 100 : 38);
        }
        return Math.round(dp * 72.0 / PageSetup.DP_PER_INCH * 20.0);
    }

    private void pageXml(StringBuilder sb, Sheet sh) {
        PageSetup p = sh.page;
        if (p.centerH || p.centerV || p.printHeadings || p.printGridlines) {
            sb.append("<printOptions");
            if (p.centerH) sb.append(" horizontalCentered=\"1\"");
            if (p.centerV) sb.append(" verticalCentered=\"1\"");
            if (p.printHeadings) sb.append(" headings=\"1\"");
            if (p.printGridlines) sb.append(" gridLines=\"1\"");
            sb.append("/>");
        }
        sb.append("<pageMargins left=\"").append(num(p.left)).append("\" right=\"").append(num(p.right)).append("\" top=\"").append(num(p.top))
                .append("\" bottom=\"").append(num(p.bottom)).append("\" header=\"0.3\" footer=\"0.3\"/>");
        sb.append("<pageSetup paperSize=\"").append(p.paper).append("\" orientation=\"").append(p.landscape ? "landscape" : "portrait").append("\"");
        if (p.scale != 100) sb.append(" scale=\"").append(p.scale).append("\"");
        if (p.fitWidth) sb.append(" fitToWidth=\"1\" fitToHeight=\"0\"");
        sb.append("/>");
        if (!p.header.isEmpty() || !p.footer.isEmpty()) {
            sb.append("<headerFooter>");
            if (!p.header.isEmpty()) sb.append("<oddHeader>").append(xml(p.header)).append("</oddHeader>");
            if (!p.footer.isEmpty()) sb.append("<oddFooter>").append(xml(p.footer)).append("</oddFooter>");
            sb.append("</headerFooter>");
        }
        if (!p.rowBreaks.isEmpty()) {
            sb.append("<rowBreaks count=\"").append(p.rowBreaks.size()).append("\" manualBreakCount=\"").append(p.rowBreaks.size()).append("\">");
            for (int b : p.rowBreaks) sb.append("<brk id=\"").append(b + 1).append("\" max=\"16383\" man=\"1\"/>");
            sb.append("</rowBreaks>");
        }
        if (!p.colBreaks.isEmpty()) {
            sb.append("<colBreaks count=\"").append(p.colBreaks.size()).append("\" manualBreakCount=\"").append(p.colBreaks.size()).append("\">");
            for (int b : p.colBreaks) sb.append("<brk id=\"").append(b + 1).append("\" max=\"1048575\" man=\"1\"/>");
            sb.append("</colBreaks>");
        }
        if (!sh.ignoredChecks.isEmpty()) {
            StringBuilder ig = new StringBuilder();
            for (java.util.Map.Entry<Long, Integer> e : sh.ignoredChecks.entrySet()) {
                int m = e.getValue();
                if ((m & (ErrorCheck.EVAL_ERROR | ErrorCheck.TEXT_NUMBER | ErrorCheck.INCONSISTENT | ErrorCheck.OMITTED | ErrorCheck.UNLOCKED | ErrorCheck.EMPTY_REF)) == 0) continue;
                ig.append("<ignoredError sqref=\"").append(Sheet.cellRef(Sheet.rowOf(e.getKey()), Sheet.colOf(e.getKey()))).append("\"");
                if ((m & ErrorCheck.EVAL_ERROR) != 0) ig.append(" evalError=\"1\"");
                if ((m & ErrorCheck.INCONSISTENT) != 0) ig.append(" formula=\"1\"");
                if ((m & ErrorCheck.OMITTED) != 0) ig.append(" formulaRange=\"1\"");
                if ((m & ErrorCheck.UNLOCKED) != 0) ig.append(" unlockedFormula=\"1\"");
                if ((m & ErrorCheck.TEXT_NUMBER) != 0) ig.append(" numberStoredAsText=\"1\"");
                if ((m & ErrorCheck.EMPTY_REF) != 0) ig.append(" emptyCellReference=\"1\"");
                ig.append("/>");
            }
            if (ig.length() > 0) sb.append("<ignoredErrors>").append(ig).append("</ignoredErrors>");
        }
    }

    private String workbookRels(int n) {
        StringBuilder sb = new StringBuilder(HEAD);
        sb.append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
        for (int i = 1; i <= n; i++) {
            sb.append("<Relationship Id=\"rId").append(i).append("\" ")
                    .append("Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" ")
                    .append("Target=\"worksheets/sheet").append(i).append(".xml\"/>");
        }
        sb.append("<Relationship Id=\"rId").append(n + 1).append("\" ")
                .append("Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" ")
                .append("Target=\"styles.xml\"/>");
        if (withVba) {
            sb.append("<Relationship Id=\"rIdVba\" Type=\"http://schemas.microsoft.com/office/2006/relationships/vbaProject\" Target=\"vbaProject.bin\"/>");
        }
        for (String[] r : parts.workbookRels) {
            sb.append("<Relationship Id=\"").append(r[0]).append("\" Type=\"").append(r[1]).append("\" Target=\"").append(r[2]).append("\"/>");
        }
        sb.append("</Relationships>");
        return sb.toString();
    }

    private String mainType() {
        switch (variant) {
            case "xlsm": return "application/vnd.ms-excel.sheet.macroEnabled.main+xml";
            case "xltx": return "application/vnd.openxmlformats-officedocument.spreadsheetml.template.main+xml";
            case "xltm": return "application/vnd.ms-excel.template.macroEnabled.main+xml";
            default: return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml";
        }
    }

    private String contentTypes(int n) {
        StringBuilder sb = new StringBuilder(HEAD);
        sb.append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
                .append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
                .append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
                .append(withVba ? "<Default Extension=\"bin\" ContentType=\"application/vnd.ms-office.vbaProject\"/>" : "")
                .append("<Override PartName=\"/xl/workbook.xml\" ContentType=\"").append(mainType()).append("\"/>")
                .append("<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>");
        for (int i = 1; i <= n; i++) {
            sb.append("<Override PartName=\"/xl/worksheets/sheet").append(i)
                    .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
        }
        for (String[] o : parts.overrides) {
            sb.append("<Override PartName=\"").append(o[0]).append("\" ContentType=\"").append(o[1]).append("\"/>");
        }
        sb.append("</Types>");
        return sb.toString();
    }

    private static final String ROOT_RELS = HEAD
            + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
            + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
            + "</Relationships>";

    static String xml(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '&': sb.append("&amp;"); break;
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '"': sb.append("&quot;"); break;
                default:
                    // drop characters that are illegal in XML 1.0
                    if (ch >= 0x20 || ch == '\t' || ch == '\n' || ch == '\r') sb.append(ch);
            }
        }
        return sb.toString();
    }
}
