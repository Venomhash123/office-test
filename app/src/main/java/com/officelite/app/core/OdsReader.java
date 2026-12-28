package com.officelite.app.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Reads OpenDocument spreadsheets (.ods, .fods is not covered): values, text, dates, percentages, formulas, basic styles
 * (bold, italic, colours, fill, alignment, wrap), merged cells, column widths, row heights and hidden rows/columns/sheets.
 * Charts, pictures, validation and everything else in the file are skipped.
 */
public final class OdsReader {
    private static final class Sty {
        boolean bold, italic, underline, strike, wrap;
        int color, bg, hAlign, fontSize;
        String dataStyle = "";
        double width = -1, height = -1;
        String parent = "";
        boolean tableHidden;
    }

    private static final class Pending {
        int r, c;
        String raw, style, type;
        boolean text;
        int spanC = 1, spanR = 1;
    }

    private final Map<String, Sty> styles = new HashMap<>();
    private final Map<String, String> dataCodes = new HashMap<>(); // date/time data style -> Excel format code
    private final Map<String, String> dataKinds = new HashMap<>(); // data style name -> date|time|percentage|currency|number|text

    public Workbook read(File f) throws IOException {
        try (ZipFile zf = new ZipFile(f)) {
            ZipEntry ce = zf.getEntry("content.xml");
            if (ce == null) throw new IOException("Not an .ods file (content.xml missing)");
            ZipEntry se = zf.getEntry("styles.xml");
            if (se != null) {
                try (InputStream in = zf.getInputStream(se)) {
                    parse(in, null);
                } catch (Exception ignore) {
                    // the common styles are optional
                }
            }
            Workbook wb = new Workbook(true);
            wb.needsRecalc = true;
            try (InputStream in = zf.getInputStream(ce)) {
                parse(in, wb);
            }
            if (wb.sheets.isEmpty()) wb.sheets.add(new Sheet("Sheet1", Workbook.MAX_ROWS, Workbook.MAX_COLS));
            boolean vis = false;
            for (Sheet s : wb.sheets) if (!s.hidden) vis = true;
            if (!vis) wb.sheets.get(0).hidden = false;
            return wb;
        }
    }

    private void parse(InputStream in, final Workbook wb) throws IOException {
        try {
            javax.xml.parsers.SAXParserFactory pf = javax.xml.parsers.SAXParserFactory.newInstance();
            pf.setNamespaceAware(false);
            try {
                pf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            } catch (Exception ignore) {
            }
            pf.newSAXParser().parse(in, new Handler(wb));
        } catch (org.xml.sax.SAXException | javax.xml.parsers.ParserConfigurationException e) {
            throw new IOException("Damaged .ods file: " + e.getMessage(), e);
        }
    }

    private static double len(String v) {
        if (v == null || v.isEmpty()) return -1;
        try {
            if (v.endsWith("cm")) return Double.parseDouble(v.substring(0, v.length() - 2)) / 2.54 * PageSetup.DP_PER_INCH;
            if (v.endsWith("mm")) return Double.parseDouble(v.substring(0, v.length() - 2)) / 25.4 * PageSetup.DP_PER_INCH;
            if (v.endsWith("in")) return Double.parseDouble(v.substring(0, v.length() - 2)) * PageSetup.DP_PER_INCH;
            if (v.endsWith("pt")) return Double.parseDouble(v.substring(0, v.length() - 2)) / 72.0 * PageSetup.DP_PER_INCH;
        } catch (NumberFormatException ignore) {
        }
        return -1;
    }

    private static int rgb(String v) {
        if (v == null || !v.startsWith("#") || v.length() != 7) return 0;
        try {
            return 0xFF000000 | Integer.parseInt(v.substring(1), 16);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static int intAttr(org.xml.sax.Attributes a, String n, int def) {
        String v = a.getValue(n);
        if (v == null) return def;
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    /** Days from 1899-12-30 (Excel serial 0) for a calendar date. */
    static long serial(int y, int m, int d) {
        long yy = m <= 2 ? y - 1 : y;
        long era = (yy >= 0 ? yy : yy - 399) / 400;
        long yoe = yy - era * 400;
        long doy = (153L * (m + (m > 2 ? -3 : 9)) + 2) / 5 + d - 1;
        long doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
        long days = era * 146097 + doe - 719468; // since 1970-01-01
        return days + 25569;
    }

    private static String num(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) return Long.toString((long) v);
        return Double.toString(v);
    }

    private final class Handler extends org.xml.sax.helpers.DefaultHandler {
        final Workbook wb;
        // style parsing
        Sty cur;
        String curName, curDataName, curDataKind;
        boolean inStyles;
        // body
        List<Pending> cells = new ArrayList<>();
        String tableName;
        boolean tableHidden;
        int row, col;
        List<double[]> colDefs = new ArrayList<>(); // {first, last, width, hidden}
        Map<Integer, double[]> rowDefs = new HashMap<>(); // row -> {height, hidden}
        int rowRepeat;
        List<Integer> rowCellStart = new ArrayList<>();
        Pending pc;
        StringBuilder text = new StringBuilder();
        int paras;
        boolean inText, inCell, inTable;
        int maxRow, maxCol;
        List<int[]> merges = new ArrayList<>();
        int rowFirstCell;
        double rowHeight;
        boolean rowHidden;

        Handler(Workbook wb) {
            this.wb = wb;
        }

        @Override
        public void startElement(String uri, String ln, String q, org.xml.sax.Attributes a) {
            switch (q) {
                case "style:style": {
                    cur = new Sty();
                    curName = a.getValue("style:name");
                    String ds = a.getValue("style:data-style-name");
                    cur.dataStyle = ds == null ? "" : ds;
                    String pr = a.getValue("style:parent-style-name");
                    cur.parent = pr == null ? "" : pr;
                    if (curName != null) styles.put(curName, cur);
                    break;
                }
                case "style:table-cell-properties":
                    if (cur != null) {
                        String bg = a.getValue("fo:background-color");
                        if (bg != null && !bg.equals("transparent")) cur.bg = rgb(bg);
                        if ("true".equals(a.getValue("fo:wrap-option")) || "wrap".equals(a.getValue("fo:wrap-option"))) cur.wrap = true;
                    }
                    break;
                case "style:text-properties":
                    if (cur != null) {
                        if ("bold".equals(a.getValue("fo:font-weight"))) cur.bold = true;
                        if ("italic".equals(a.getValue("fo:font-style"))) cur.italic = true;
                        String ul = a.getValue("style:text-underline-style");
                        if (ul != null && !ul.equals("none")) cur.underline = true;
                        String st = a.getValue("style:text-line-through-style");
                        if (st != null && !st.equals("none")) cur.strike = true;
                        if (a.getValue("fo:color") != null) cur.color = rgb(a.getValue("fo:color"));
                        String fs = a.getValue("fo:font-size");
                        if (fs != null && fs.endsWith("pt")) {
                            try {
                                int s = (int) Math.round(Double.parseDouble(fs.substring(0, fs.length() - 2)));
                                cur.fontSize = s == 10 || s == 11 ? 0 : s;
                            } catch (NumberFormatException ignore) {
                            }
                        }
                    }
                    break;
                case "style:paragraph-properties":
                    if (cur != null) {
                        String ta = a.getValue("fo:text-align");
                        if (ta != null) cur.hAlign = ta.equals("start") || ta.equals("left") ? 1 : ta.equals("center") ? 2 : ta.equals("end") || ta.equals("right") ? 3 : ta.equals("justify") ? 4 : 0;
                    }
                    break;
                case "style:table-properties":
                    if (cur != null && "false".equals(a.getValue("table:display"))) cur.tableHidden = true;
                    break;
                case "style:table-column-properties":
                    if (cur != null) cur.width = len(a.getValue("style:column-width"));
                    break;
                case "style:table-row-properties":
                    if (cur != null) cur.height = len(a.getValue("style:row-height"));
                    break;
                case "number:date-style": case "number:time-style": case "number:percentage-style": case "number:currency-style": case "number:number-style": case "number:text-style":
                    curDataName = a.getValue("style:name");
                    curDataKind = q.substring(7, q.indexOf("-style"));
                    if (curDataName != null) dataKinds.put(curDataName, curDataKind);
                    codeBuf = (curDataKind.equals("date") || curDataKind.equals("time")) ? new StringBuilder() : null;
                    break;
                case "number:year":
                    if (codeBuf != null) codeBuf.append("long".equals(a.getValue("number:style")) ? "yyyy" : "yy");
                    break;
                case "number:month":
                    if (codeBuf != null) {
                        boolean lg = "long".equals(a.getValue("number:style"));
                        codeBuf.append("true".equals(a.getValue("number:textual")) ? (lg ? "mmmm" : "mmm") : (lg ? "mm" : "m"));
                    }
                    break;
                case "number:day":
                    if (codeBuf != null) codeBuf.append("long".equals(a.getValue("number:style")) ? "dd" : "d");
                    break;
                case "number:day-of-week":
                    if (codeBuf != null) codeBuf.append("long".equals(a.getValue("number:style")) ? "dddd" : "ddd");
                    break;
                case "number:hours":
                    if (codeBuf != null) codeBuf.append("long".equals(a.getValue("number:style")) ? "hh" : "h");
                    break;
                case "number:minutes":
                    if (codeBuf != null) codeBuf.append("long".equals(a.getValue("number:style")) ? "mm" : "m");
                    break;
                case "number:seconds":
                    if (codeBuf != null) codeBuf.append("long".equals(a.getValue("number:style")) ? "ss" : "s");
                    break;
                case "number:am-pm":
                    if (codeBuf != null) codeBuf.append("AM/PM");
                    break;
                case "number:text":
                    if (codeBuf != null) {
                        inDataText = true;
                        text.setLength(0);
                    }
                    break;
                case "table:table":
                    if (wb == null) break;
                    inTable = true;
                    tableName = a.getValue("table:name");
                    cells = new ArrayList<>();
                    colDefs.clear();
                    rowDefs.clear();
                    merges.clear();
                    row = 0;
                    maxRow = 0;
                    maxCol = 0;
                    break;
                case "table:table-column": {
                    if (!inTable) break;
                    int rep = Math.min(intAttr(a, "table:number-columns-repeated", 1), 1024);
                    Sty s = styles.get(a.getValue("table:style-name"));
                    boolean hid = "collapse".equals(a.getValue("table:visibility")) || "filter".equals(a.getValue("table:visibility"));
                    int first = colDefs.isEmpty() ? 0 : (int) colDefs.get(colDefs.size() - 1)[1] + 1;
                    colDefs.add(new double[]{first, first + rep - 1, s == null ? -1 : s.width, hid ? 1 : 0});
                    break;
                }
                case "table:table-row": {
                    if (!inTable) break;
                    rowRepeat = intAttr(a, "table:number-rows-repeated", 1);
                    col = 0;
                    Sty s = styles.get(a.getValue("table:style-name"));
                    rowHeight = s == null ? -1 : s.height;
                    rowHidden = "collapse".equals(a.getValue("table:visibility")) || "filter".equals(a.getValue("table:visibility"));
                    rowFirstCell = cells.size();
                    break;
                }
                case "table:table-cell": case "table:covered-table-cell": {
                    if (!inTable) break;
                    int rep = intAttr(a, "table:number-columns-repeated", 1);
                    if (q.equals("table:covered-table-cell")) {
                        col += rep;
                        break;
                    }
                    inCell = true;
                    pc = new Pending();
                    pc.c = col;
                    pc.style = a.getValue("table:style-name");
                    pc.type = a.getValue("office:value-type");
                    pc.spanC = intAttr(a, "table:number-columns-spanned", 1);
                    pc.spanR = intAttr(a, "table:number-rows-spanned", 1);
                    String formula = a.getValue("table:formula");
                    String vt = pc.type;
                    if (formula != null && !formula.isEmpty()) {
                        pc.raw = "=" + convertFormula(formula);
                        pc.text = false;
                    } else if (vt == null) {
                        pc.raw = null;
                    } else if (vt.equals("float") || vt.equals("percentage") || vt.equals("currency")) {
                        String v = a.getValue("office:value");
                        pc.raw = v == null ? null : num(parse(v));
                    } else if (vt.equals("boolean")) {
                        pc.raw = "true".equals(a.getValue("office:boolean-value")) ? "TRUE" : "FALSE";
                    } else if (vt.equals("date")) {
                        pc.raw = dateSerial(a.getValue("office:date-value"));
                    } else if (vt.equals("time")) {
                        pc.raw = timeSerial(a.getValue("office:time-value"));
                    } else if (vt.equals("string")) {
                        pc.text = true;
                        String sv = a.getValue("office:string-value");
                        pc.raw = sv; // else taken from the paragraphs
                    }
                    text.setLength(0);
                    paras = 0;
                    pcRepeat = rep;
                    break;
                }
                case "text:p":
                    if (inCell) {
                        if (paras++ > 0) text.append('\n');
                        inText = true;
                    }
                    break;
                case "text:s":
                    if (inText) {
                        int n = intAttr(a, "text:c", 1);
                        for (int i = 0; i < n && i < 500; i++) text.append(' ');
                    }
                    break;
                case "text:tab":
                    if (inText) text.append('\t');
                    break;
                case "text:line-break":
                    if (inText) text.append('\n');
                    break;
                case "table:table-row-group":
                default:
            }
            if (q.equals("table:table") && wb != null) {
                Sty ts = styles.get(a.getValue("table:style-name"));
                tableHidden = "false".equals(a.getValue("table:display")) || ts != null && ts.tableHidden;
            }
        }

        int pcRepeat = 1;
        StringBuilder codeBuf;
        boolean inDataText;

        private double parse(String v) {
            try {
                return Double.parseDouble(v);
            } catch (NumberFormatException e) {
                return 0;
            }
        }

        @Override
        public void characters(char[] ch, int s, int l) {
            if (inText || inDataText) text.append(ch, s, l);
        }

        @Override
        public void endElement(String uri, String ln, String q) {
            switch (q) {
                case "style:style":
                    cur = null;
                    break;
                case "text:p":
                    inText = false;
                    break;
                case "number:text":
                    if (inDataText && codeBuf != null) {
                        String tx = text.toString();
                        for (int i = 0; i < tx.length(); i++) {
                            char x = tx.charAt(i);
                            if (Character.isLetter(x)) codeBuf.append('\\');
                            codeBuf.append(x);
                        }
                        text.setLength(0);
                    }
                    inDataText = false;
                    break;
                case "number:date-style": case "number:time-style":
                    if (codeBuf != null && curDataName != null) dataCodes.put(curDataName, codeBuf.toString());
                    codeBuf = null;
                    break;
                case "table:table-cell": {
                    if (!inCell) break;
                    inCell = false;
                    if (pc.text && (pc.raw == null || pc.raw.isEmpty()) && pc.raw != "") pc.raw = text.toString();
                    else if (pc.text && pc.raw == null) pc.raw = text.toString();
                    boolean has = pc.raw != null && !(pc.raw.isEmpty() && !pc.text);
                    Sty s = styles.get(pc.style);
                    boolean styled = s != null && (s.bg != 0 || s.bold || s.italic || s.underline || s.color != 0 || s.hAlign != 0 || s.wrap || s.fontSize != 0 || !s.dataStyle.isEmpty());
                    if ((has && pc.raw != null) || styled) {
                        int reps = has ? Math.min(pcRepeat, 256) : Math.min(pcRepeat, 64);
                        for (int i = 0; i < reps; i++) {
                            Pending p = new Pending();
                            p.c = pc.c + i;
                            p.raw = has ? pc.raw : null;
                            p.style = pc.style;
                            p.type = pc.type;
                            p.text = pc.text;
                            p.spanC = pc.spanC;
                            p.spanR = pc.spanR;
                            cells.add(p);
                        }
                    }
                    if (pc.spanC > 1 || pc.spanR > 1) merges.add(new int[]{row, pc.c, row + pc.spanR - 1, pc.c + pc.spanC - 1});
                    col += pcRepeat;
                    maxCol = Math.max(maxCol, col);
                    break;
                }
                case "table:table-row": {
                    if (!inTable) break;
                    int reps = rowRepeat;
                    boolean rowHasCells = cells.size() > rowFirstCell;
                    if (rowHeight > 0 || rowHidden) {
                        for (int i = 0; i < Math.min(reps, 5000); i++) rowDefs.put(row + i, new double[]{rowHeight, rowHidden ? 1 : 0});
                    }
                    if (rowHasCells && reps > 1) {
                        int n = cells.size();
                        int copies = Math.min(reps, 1000) - 1;
                        for (int k = 1; k <= copies; k++) {
                            for (int i = rowFirstCell; i < n; i++) {
                                Pending o = cells.get(i), p = new Pending();
                                p.r = row + k;
                                p.c = o.c;
                                p.raw = o.raw;
                                p.style = o.style;
                                p.type = o.type;
                                p.text = o.text;
                                cells.add(p);
                            }
                        }
                    }
                    for (int i = rowFirstCell; i < cells.size() && i < rowFirstCell + 100000; i++) {
                        if (cells.get(i).r == 0 && i < rowFirstCell + (cells.size() - rowFirstCell)) {
                            // cells of the first copy still carry r == 0: set it now
                        }
                    }
                    for (int i = rowFirstCell; i < cells.size(); i++) {
                        Pending p = cells.get(i);
                        if (p.r == 0) p.r = row;
                    }
                    if (rowHasCells) maxRow = Math.max(maxRow, row + Math.min(reps, 1000));
                    row += reps;
                    break;
                }
                case "table:table": {
                    if (wb == null || !inTable) break;
                    inTable = false;
                    wb.sheets.add(build());
                    break;
                }
                default:
            }
        }

        private Sheet build() {
            int rows = Math.max(Workbook.MAX_ROWS, maxRow + 1), cols = Math.max(Workbook.MAX_COLS, maxCol + 1);
            String nm = tableName == null || tableName.isEmpty() ? "Sheet" + (wb.sheets.size() + 1) : tableName;
            Sheet sh = new Sheet(nm.length() > 31 ? nm.substring(0, 31) : nm, rows, cols);
            sh.hidden = tableHidden;
            for (double[] d : colDefs) {
                for (int c = (int) d[0]; c <= (int) d[1] && c < cols && c < (int) d[0] + 300; c++) {
                    if (d[3] != 0) sh.hiddenCols.add(c);
                    else if (d[2] > 0 && d[1] - d[0] < 30) sh.colWidths.put(c, (float) Math.max(20, Math.min(600, d[2])));
                }
            }
            for (Map.Entry<Integer, double[]> e : rowDefs.entrySet()) {
                if (e.getKey() >= rows) continue;
                if (e.getValue()[1] != 0) sh.hiddenRows.add(e.getKey());
                else if (e.getValue()[0] > 0) sh.rowHeights.put(e.getKey(), (float) Math.max(12, Math.min(400, e.getValue()[0])));
            }
            for (Pending p : cells) {
                if (p.r >= rows || p.c >= cols) continue;
                Cell cell;
                if (p.raw != null) {
                    sh.setRawContent(p.r, p.c, p.raw);
                    cell = sh.getIfPresent(p.r, p.c);
                } else {
                    cell = new Cell();
                }
                if (cell == null) continue;
                Sty s = styles.get(p.style);
                applyStyle(cell, s, p);
                if (p.raw == null) {
                    if (cell.hasStyle()) sh.set(p.r, p.c, cell);
                } else if (p.text && cell.format != CellFormat.TEXT && XlsReader.looksLikeValue(p.raw)) {
                    cell.format = CellFormat.TEXT;
                }
            }
            for (int[] m : merges) if (m[2] < rows && m[3] < cols) sh.merges.add(m);
            return sh;
        }

        private String dataCodeOf(Sty s) {
            if (s == null) return null;
            String ds = s.dataStyle;
            if (ds.isEmpty() && !s.parent.isEmpty() && styles.get(s.parent) != null) ds = styles.get(s.parent).dataStyle;
            return dataCodes.get(ds);
        }

        private void applyStyle(Cell cell, Sty s, Pending p) {
            String kind = null;
            if (s != null) {
                String ds = s.dataStyle;
                if (ds.isEmpty() && !s.parent.isEmpty() && styles.get(s.parent) != null) ds = styles.get(s.parent).dataStyle;
                kind = dataKinds.get(ds);
            }
            if (kind == null && p.type != null) {
                kind = p.type.equals("date") ? "date" : p.type.equals("time") ? "time" : p.type.equals("percentage") ? "percentage" : p.type.equals("currency") ? "currency" : null;
            }
            if (kind != null && p.raw != null && !p.raw.startsWith("=") && !p.text) {
                switch (kind) {
                    case "date": case "time": {
                        String code = dataCodeOf(s);
                        if (code != null && !code.equals("yyyy-mm-dd") && !code.equals("hh:mm:ss")) {
                            cell.format = CellFormat.CUSTOM;
                            cell.numFmt(code);
                        } else {
                            cell.format = kind.equals("date") ? CellFormat.DATE : CellFormat.TIME;
                        }
                        break;
                    }
                    case "percentage": cell.format = CellFormat.PERCENTAGE; break;
                    case "currency": cell.format = CellFormat.CURRENCY; break;
                    default:
                }
            } else if (kind != null && p.raw != null && p.raw.startsWith("=")) {
                switch (kind) {
                    case "date": cell.format = CellFormat.DATE; break;
                    case "percentage": cell.format = CellFormat.PERCENTAGE; break;
                    case "currency": cell.format = CellFormat.CURRENCY; break;
                    default:
                }
            }
            if (s == null) return;
            Sty base = s.parent.isEmpty() ? null : styles.get(s.parent);
            boolean bold = s.bold || base != null && base.bold, italic = s.italic || base != null && base.italic;
            cell.bold(bold);
            cell.italic(italic);
            cell.underline(s.underline);
            cell.strike(s.strike);
            int color = s.color != 0 ? s.color : base != null ? base.color : 0;
            if (color != 0 && color != 0xFF000000) cell.textColor(color);
            int bg = s.bg != 0 ? s.bg : base != null ? base.bg : 0;
            if (bg != 0) cell.bgColor(bg);
            cell.hAlign(s.hAlign != 0 ? s.hAlign : base != null ? base.hAlign : 0);
            cell.wrap(s.wrap || base != null && base.wrap);
            cell.fontSize(s.fontSize);
        }
    }

    private static String dateSerial(String v) {
        if (v == null || v.length() < 10) return null;
        try {
            int y = Integer.parseInt(v.substring(0, 4)), m = Integer.parseInt(v.substring(5, 7)), d = Integer.parseInt(v.substring(8, 10));
            double s = serial(y, m, d);
            if (v.length() >= 19) {
                int hh = Integer.parseInt(v.substring(11, 13)), mm = Integer.parseInt(v.substring(14, 16)), ss = Integer.parseInt(v.substring(17, 19));
                s += (hh * 3600 + mm * 60 + ss) / 86400.0;
            }
            return num(s);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String timeSerial(String v) {
        if (v == null || !v.startsWith("PT")) return null;
        try {
            double h = 0, m = 0, s = 0;
            String t = v.substring(2);
            int i;
            if ((i = t.indexOf('H')) >= 0) {
                h = Double.parseDouble(t.substring(0, i));
                t = t.substring(i + 1);
            }
            if ((i = t.indexOf('M')) >= 0) {
                m = Double.parseDouble(t.substring(0, i));
                t = t.substring(i + 1);
            }
            if ((i = t.indexOf('S')) >= 0) s = Double.parseDouble(t.substring(0, i));
            return num((h * 3600 + m * 60 + s) / 86400.0);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** "of:=SUM([.A1:.B2];[$Sheet2.C3])" -> "SUM(A1:B2,Sheet2!C3)". */
    static String convertFormula(String f) {
        String t = f.trim();
        int eq = t.indexOf('=');
        if (eq >= 0 && eq < 8) t = t.substring(eq + 1);
        StringBuilder out = new StringBuilder();
        boolean q = false;
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if (ch == '"') {
                q = !q;
                out.append(ch);
            } else if (q) {
                out.append(ch);
            } else if (ch == '[') {
                int j = t.indexOf(']', i);
                if (j < 0) {
                    out.append(ch);
                    continue;
                }
                out.append(convertRef(t.substring(i + 1, j)));
                i = j;
            } else if (ch == ';') {
                out.append(',');
            } else {
                out.append(ch);
            }
        }
        return out.toString();
    }

    private static String convertRef(String inner) {
        String[] parts = inner.split(":", 2);
        String first = oneRef(parts[0], null);
        String sheet = lastSheet;
        if (parts.length == 1) return (sheet == null ? "" : sheet) + first;
        String second = oneRef(parts[1], sheet);
        return (sheet == null ? "" : sheet) + first + ":" + second;
    }

    private static String lastSheet;

    private static String oneRef(String p, String keep) {
        String s = p;
        String sheet = null;
        if (s.startsWith("$") && s.length() > 1 && s.charAt(1) != '.') s = s.substring(1); // $Sheet.A1: the sheet is absolute
        if (s.startsWith(".")) {
            s = s.substring(1);
        } else {
            int dot;
            if (s.startsWith("'")) {
                int e = s.indexOf("'.", 1);
                dot = e < 0 ? -1 : e + 1;
            } else {
                dot = s.lastIndexOf('.');
            }
            if (dot > 0) {
                String nm = s.substring(0, dot);
                s = s.substring(dot + 1);
                if (nm.startsWith("'")) sheet = nm + "!";
                else sheet = nm.matches("[A-Za-z_][A-Za-z0-9_]*") ? nm + "!" : "'" + nm + "'!";
            }
        }
        if (keep == null) lastSheet = sheet;
        return s;
    }

    /** Spools a stream into memory (ods files are zips that need random access). */
    static byte[] bytes(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] b = new byte[65536];
        int n;
        while ((n = in.read(b)) != -1) bo.write(b, 0, n);
        return bo.toByteArray();
    }
}
