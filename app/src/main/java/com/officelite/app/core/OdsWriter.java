package com.officelite.app.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Writes an OpenDocument spreadsheet (.ods): values, formulas, dates, basic cell styles, merges, widths, heights, hidden parts. */
public final class OdsWriter {
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private final Map<String, String> cellStyles = new LinkedHashMap<>(); // key -> name
    private final Map<String, String> colStyles = new LinkedHashMap<>();
    private final Map<String, String> rowStyles = new LinkedHashMap<>();

    public void write(Workbook wb, OutputStream out) throws IOException {
        StringBuilder body = new StringBuilder();
        int idx = 0;
        for (Sheet s : wb.sheets) {
            if (!s.isLoaded()) s.ensureLoaded();
            sheet(body, s, idx++);
        }
        StringBuilder c = new StringBuilder();
        c.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<office:document-content xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\" ")
                .append("xmlns:style=\"urn:oasis:names:tc:opendocument:xmlns:style:1.0\" xmlns:text=\"urn:oasis:names:tc:opendocument:xmlns:text:1.0\" ")
                .append("xmlns:table=\"urn:oasis:names:tc:opendocument:xmlns:table:1.0\" xmlns:fo=\"urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0\" ")
                .append("xmlns:number=\"urn:oasis:names:tc:opendocument:xmlns:datastyle:1.0\" xmlns:of=\"urn:oasis:names:tc:opendocument:xmlns:of:1.2\" office:version=\"1.2\">")
                .append("<office:automatic-styles>")
                .append("<number:date-style style:name=\"NDate\"><number:year number:style=\"long\"/><number:text>-</number:text><number:month number:style=\"long\"/><number:text>-</number:text><number:day number:style=\"long\"/></number:date-style>")
                .append("<number:time-style style:name=\"NTime\"><number:hours number:style=\"long\"/><number:text>:</number:text><number:minutes number:style=\"long\"/><number:text>:</number:text><number:seconds number:style=\"long\"/></number:time-style>")
                .append("<number:percentage-style style:name=\"NPct\"><number:number number:decimal-places=\"2\" number:min-integer-digits=\"1\"/><number:text>%</number:text></number:percentage-style>")
                .append("<number:currency-style style:name=\"NCur\"><number:currency-symbol>\u20B9</number:currency-symbol><number:number number:decimal-places=\"2\" number:min-integer-digits=\"1\" number:grouping=\"true\"/></number:currency-style>");
        for (Map.Entry<String, String> e : colStyles.entrySet()) {
            c.append("<style:style style:name=\"").append(e.getValue()).append("\" style:family=\"table-column\"><style:table-column-properties style:column-width=\"")
                    .append(e.getKey()).append("\"/></style:style>");
        }
        for (Map.Entry<String, String> e : rowStyles.entrySet()) {
            c.append("<style:style style:name=\"").append(e.getValue()).append("\" style:family=\"table-row\"><style:table-row-properties style:row-height=\"")
                    .append(e.getKey()).append("\" style:use-optimal-row-height=\"false\"/></style:style>");
        }
        c.append("<style:style style:name=\"tabHidden\" style:family=\"table\"><style:table-properties table:display=\"false\"/></style:style>");
        for (Map.Entry<String, String> e : cellStyles.entrySet()) c.append(e.getKey().isEmpty() ? "" : styleXml(e.getKey(), e.getValue()));
        c.append("</office:automatic-styles><office:body><office:spreadsheet>").append(body).append("</office:spreadsheet></office:body></office:document-content>");

        ZipOutputStream z = new ZipOutputStream(out);
        byte[] mt = "application/vnd.oasis.opendocument.spreadsheet".getBytes(UTF8);
        ZipEntry me = new ZipEntry("mimetype");
        me.setMethod(ZipEntry.STORED);
        me.setSize(mt.length);
        me.setCompressedSize(mt.length);
        CRC32 crc = new CRC32();
        crc.update(mt);
        me.setCrc(crc.getValue());
        z.putNextEntry(me);
        z.write(mt);
        z.closeEntry();
        put(z, "META-INF/manifest.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<manifest:manifest xmlns:manifest=\"urn:oasis:names:tc:opendocument:xmlns:manifest:1.0\" manifest:version=\"1.2\">"
                + "<manifest:file-entry manifest:full-path=\"/\" manifest:media-type=\"application/vnd.oasis.opendocument.spreadsheet\"/>"
                + "<manifest:file-entry manifest:full-path=\"content.xml\" manifest:media-type=\"text/xml\"/>"
                + "<manifest:file-entry manifest:full-path=\"styles.xml\" manifest:media-type=\"text/xml\"/></manifest:manifest>");
        put(z, "styles.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<office:document-styles xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\" office:version=\"1.2\"/>");
        put(z, "content.xml", c.toString());
        z.finish();
        z.flush();
    }

    private static void put(ZipOutputStream z, String name, String text) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(text.getBytes(UTF8));
        z.closeEntry();
    }

    private static String esc(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '&': sb.append("&amp;"); break;
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '"': sb.append("&quot;"); break;
                default:
                    if (ch >= 0x20 || ch == '\t' || ch == '\n' || ch == '\r') sb.append(ch);
            }
        }
        return sb.toString();
    }

    private static String cm(double dp) {
        return String.format(Locale.US, "%.3fcm", dp / PageSetup.DP_PER_INCH * 2.54);
    }

    private static String color(int argb) {
        return String.format(Locale.US, "#%06x", argb & 0xFFFFFF);
    }

    private String styleOf(Cell c) {
        if (c == null || !c.hasStyle() && c.format == CellFormat.GENERAL) return null;
        String key = (c.bold() ? "b" : "") + (c.italic() ? "i" : "") + (c.underline() ? "u" : "") + (c.strike() ? "s" : "") + "|" + c.textColor() + "|" + c.bgColor() + "|" + c.hAlign()
                + "|" + (c.wrap() ? 1 : 0) + "|" + c.fontSize() + "|" + c.format.name() + "|" + (dateCustom(c) ? c.numFmt() : "");
        if (key.equals("|0|0|0|0|0|GENERAL|")) return null;
        String n = cellStyles.get(key);
        if (n == null) {
            n = "ce" + (cellStyles.size() + 1);
            cellStyles.put(key, n);
        }
        return n;
    }

    static boolean dateCustom(Cell c) {
        return c.format == CellFormat.CUSTOM && NumFmt.isDateCode(c.numFmt());
    }

    static boolean hasDatePart(String code) {
        String c = code.toLowerCase(Locale.ROOT).replaceAll("\"[^\"]*\"|\\[[^\\]]*\\]", "");
        return c.contains("y") || c.contains("d") || c.contains("mmm");
    }

    private static boolean nextIsSeconds(String c, int from) {
        for (int j = from; j < c.length(); j++) {
            char x = Character.toLowerCase(c.charAt(j));
            if (x == 's') return true;
            if (x == 'y' || x == 'd' || x == 'm' || x == 'h') return false;
        }
        return false;
    }

    /** An ODF date/time style that shows like the Excel format code. */
    private static String dateStyle(String name, String code) {
        String c = code.replaceAll("\\[[^\\]]*\\]", "");
        boolean hasDate = hasDatePart(code);
        StringBuilder sb = new StringBuilder();
        sb.append(hasDate ? "<number:date-style" : "<number:time-style").append(" style:name=\"").append(name).append("\">");
        int i = 0;
        boolean afterHour = false;
        while (i < c.length()) {
            char ch = c.charAt(i);
            char lc = Character.toLowerCase(ch);
            int n = 1;
            while (i + n < c.length() && Character.toLowerCase(c.charAt(i + n)) == lc && lc != '"' && lc != '\\') n++;
            if (lc == 'y') {
                sb.append("<number:year").append(n >= 3 ? " number:style=\"long\"" : "").append("/>");
            } else if (lc == 'm') {
                if (afterHour || nextIsSeconds(c, i + n)) sb.append("<number:minutes").append(n >= 2 ? " number:style=\"long\"" : "").append("/>");
                else if (n >= 3) sb.append("<number:month number:textual=\"true\"").append(n >= 4 ? " number:style=\"long\"" : "").append("/>");
                else sb.append("<number:month").append(n == 2 ? " number:style=\"long\"" : "").append("/>");
            } else if (lc == 'd') {
                if (n >= 3) sb.append("<number:day-of-week").append(n >= 4 ? " number:style=\"long\"" : "").append("/>");
                else sb.append("<number:day").append(n == 2 ? " number:style=\"long\"" : "").append("/>");
            } else if (lc == 'h') {
                sb.append("<number:hours").append(n >= 2 ? " number:style=\"long\"" : "").append("/>");
                afterHour = true;
            } else if (lc == 's') {
                sb.append("<number:seconds").append(n >= 2 ? " number:style=\"long\"" : "").append("/>");
                afterHour = false;
            } else if (ch == 'A' && c.regionMatches(true, i, "AM/PM", 0, 5)) {
                sb.append("<number:am-pm/>");
                n = 5;
            } else if (ch == '"') {
                int e = c.indexOf('"', i + 1);
                if (e < 0) e = c.length() - 1;
                sb.append("<number:text>").append(esc(c.substring(i + 1, e))).append("</number:text>");
                n = e - i + 1;
            } else if (ch == '\\' && i + 1 < c.length()) {
                sb.append("<number:text>").append(esc(String.valueOf(c.charAt(i + 1)))).append("</number:text>");
                n = 2;
            } else {
                sb.append("<number:text>").append(esc(String.valueOf(ch))).append("</number:text>");
            }
            i += n;
        }
        return sb.append(hasDate ? "</number:date-style>" : "</number:time-style>").toString();
    }

    private static String styleXml(String key, String name) {
        String[] p = key.split("\\|", -1);
        StringBuilder sb = new StringBuilder();
        String fmt = p[6];
        String custom = p.length > 7 ? p[7] : "";
        if (!custom.isEmpty()) sb.append(dateStyle("ND" + name, custom));
        sb.append("<style:style style:name=\"").append(name).append("\" style:family=\"table-cell\"");
        if (!custom.isEmpty()) sb.append(" style:data-style-name=\"ND").append(name).append("\"");
        else if (fmt.equals("DATE"))
 sb.append(" style:data-style-name=\"NDate\"");
        else if (fmt.equals("TIME")) sb.append(" style:data-style-name=\"NTime\"");
        else if (fmt.equals("PERCENTAGE")) sb.append(" style:data-style-name=\"NPct\"");
        else if (fmt.equals("CURRENCY")) sb.append(" style:data-style-name=\"NCur\"");
        sb.append(">");
        int bg = Integer.parseInt(p[2]), ha = Integer.parseInt(p[3]);
        sb.append("<style:table-cell-properties");
        if (bg != 0) sb.append(" fo:background-color=\"").append(color(bg)).append("\"");
        if (p[4].equals("1")) sb.append(" fo:wrap-option=\"wrap\"");
        sb.append("/>");
        if (ha != 0) {
            sb.append("<style:paragraph-properties fo:text-align=\"").append(ha == 1 ? "start" : ha == 2 ? "center" : ha == 3 ? "end" : "justify").append("\"/>");
        }
        sb.append("<style:text-properties");
        if (p[0].contains("b")) sb.append(" fo:font-weight=\"bold\"");
        if (p[0].contains("i")) sb.append(" fo:font-style=\"italic\"");
        if (p[0].contains("u")) sb.append(" style:text-underline-style=\"solid\" style:text-underline-type=\"single\"");
        if (p[0].contains("s")) sb.append(" style:text-line-through-style=\"solid\"");
        int tc = Integer.parseInt(p[1]);
        if (tc != 0) sb.append(" fo:color=\"").append(color(tc)).append("\"");
        int fs = Integer.parseInt(p[5]);
        if (fs > 0) sb.append(" fo:font-size=\"").append(fs).append("pt\"");
        sb.append("/></style:style>");
        return sb.toString();
    }

    private void sheet(StringBuilder b, Sheet s, int idx) {
        int maxR = s.usedMaxRow(), maxC = s.usedMaxCol();
        for (int[] mg : s.merges) {
            maxR = Math.max(maxR, mg[2]);
            maxC = Math.max(maxC, mg[3]);
        }
        b.append("<table:table table:name=\"").append(esc(s.name)).append("\"");
        if (s.hidden) b.append(" table:style-name=\"tabHidden\"");
        b.append(">");
        for (int c = 0; c <= maxC; c++) {
            b.append("<table:table-column");
            Float w = s.colWidths.get(c);
            if (w != null) {
                String key = cm(w), n = colStyles.get(key);
                if (n == null) {
                    n = "co" + (colStyles.size() + 1);
                    colStyles.put(key, n);
                }
                b.append(" table:style-name=\"").append(n).append("\"");
            }
            if (s.hiddenCols.contains(c)) b.append(" table:visibility=\"collapse\"");
            b.append("/>");
        }
        for (int r = 0; r <= maxR; r++) {
            b.append("<table:table-row");
            Float h = s.rowHeights.get(r);
            if (h != null) {
                String key = cm(h), n = rowStyles.get(key);
                if (n == null) {
                    n = "ro" + (rowStyles.size() + 1);
                    rowStyles.put(key, n);
                }
                b.append(" table:style-name=\"").append(n).append("\"");
            }
            if (s.hiddenRows.contains(r)) b.append(" table:visibility=\"collapse\"");
            b.append(">");
            int emptyRun = 0;
            for (int c = 0; c <= maxC; c++) {
                int[] m = s.mergeAt(r, c);
                Cell cell = s.getIfPresent(r, c);
                boolean covered = m != null && (m[0] != r || m[1] != c);
                boolean blank = !covered && (cell == null || cell.isEmpty() && styleOf(cell) == null) && m == null;
                if (blank) {
                    emptyRun++;
                    continue;
                }
                flushEmpty(b, emptyRun);
                emptyRun = 0;
                if (covered) {
                    b.append("<table:covered-table-cell/>");
                    continue;
                }
                cellXml(b, cell, m);
            }
            flushEmpty(b, emptyRun);
            b.append("</table:table-row>");
        }
        b.append("</table:table>");
    }

    private static void flushEmpty(StringBuilder b, int n) {
        if (n <= 0) return;
        b.append("<table:table-cell");
        if (n > 1) b.append(" table:number-columns-repeated=\"").append(n).append("\"");
        b.append("/>");
    }

    private void cellXml(StringBuilder b, Cell cell, int[] m) {
        b.append("<table:table-cell");
        String st = styleOf(cell);
        if (st != null) b.append(" table:style-name=\"").append(st).append("\"");
        if (m != null) {
            if (m[3] > m[1]) b.append(" table:number-columns-spanned=\"").append(m[3] - m[1] + 1).append("\"");
            if (m[2] > m[0]) b.append(" table:number-rows-spanned=\"").append(m[2] - m[0] + 1).append("\"");
        }
        if (cell == null || cell.isEmpty()) {
            b.append("/>");
            return;
        }
        boolean formula = cell.isFormula();
        if (formula) b.append(" table:formula=\"of:=").append(esc(toOdf(cell.rawContent.substring(1)))).append("\"");
        String shown = cell.displayText();
        if (cell.error != null) {
            b.append(" office:value-type=\"string\" office:string-value=\"").append(esc(cell.error)).append("\"><text:p>").append(esc(cell.error)).append("</text:p></table:table-cell>");
        } else if (cell.isBool) {
            boolean t = cell.computedNumber != 0;
            b.append(" office:value-type=\"boolean\" office:boolean-value=\"").append(t).append("\"><text:p>").append(t ? "TRUE" : "FALSE").append("</text:p></table:table-cell>");
        } else if (cell.isNumeric) {
            double v = cell.computedNumber;
            String n = v == Math.rint(v) && Math.abs(v) < 1e15 ? Long.toString((long) v) : Double.toString(v);
            if (dateCustom(cell)) {
                if (hasDatePart(cell.numFmt())) b.append(" office:value-type=\"date\" office:date-value=\"").append(isoDate(v)).append("\"");
                else b.append(" office:value-type=\"time\" office:time-value=\"").append(isoTime(v)).append("\"");
            } else if (cell.format == CellFormat.DATE) {
                b.append(" office:value-type=\"date\" office:date-value=\"").append(isoDate(v)).append("\"");
            } else if (cell.format == CellFormat.TIME) {
                b.append(" office:value-type=\"time\" office:time-value=\"").append(isoTime(v)).append("\"");
            } else if (cell.format == CellFormat.PERCENTAGE) {
                b.append(" office:value-type=\"percentage\" office:value=\"").append(n).append("\"");
            } else {
                b.append(" office:value-type=\"float\" office:value=\"").append(n).append("\"");
            }
            b.append("><text:p>").append(esc(shown)).append("</text:p></table:table-cell>");
        } else {
            b.append(" office:value-type=\"string\"><text:p>");
            String t = formula ? cell.computedText : cell.rawContent;
            if (t == null) t = "";
            String[] lines = t.split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                if (i > 0) b.append("</text:p><text:p>");
                b.append(esc(lines[i]));
            }
            b.append("</text:p></table:table-cell>");
        }
    }

    static String isoDate(double serial) {
        long day = (long) Math.floor(serial);
        double frac = serial - day;
        // civil date from days since 1970-01-01
        long z = day - 25569 + 719468;
        long era = (z >= 0 ? z : z - 146096) / 146097;
        long doe = z - era * 146097;
        long yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
        long y = yoe + era * 400;
        long doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
        long mp = (5 * doy + 2) / 153;
        long d = doy - (153 * mp + 2) / 5 + 1;
        long m = mp < 10 ? mp + 3 : mp - 9;
        if (m <= 2) y++;
        String date = String.format(Locale.US, "%04d-%02d-%02d", y, m, d);
        if (frac > 1e-9) {
            int secs = (int) Math.round(frac * 86400);
            return date + String.format(Locale.US, "T%02d:%02d:%02d", secs / 3600 % 24, secs / 60 % 60, secs % 60);
        }
        return date;
    }

    static String isoTime(double v) {
        int secs = (int) Math.round((v - Math.floor(v)) * 86400);
        return String.format(Locale.US, "PT%02dH%02dM%02dS", secs / 3600 % 24, secs / 60 % 60, secs % 60);
    }

    private static final Pattern REF = Pattern.compile("(?<![A-Za-z0-9_.$])((?:'[^']+'|[A-Za-z_][A-Za-z0-9_.]*)!)?(\\$?[A-Za-z]{1,3}\\$?\\d+)(:\\$?[A-Za-z]{1,3}\\$?\\d+)?(?![A-Za-z0-9_(])");

    /** "SUM(A1:B2,Sheet2!C3)" -> "SUM([.A1:.B2];[$Sheet2.C3])". */
    static String toOdf(String f) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < f.length()) {
            int q = f.indexOf('"', i);
            String plain = q < 0 ? f.substring(i) : f.substring(i, q);
            out.append(convertPlain(plain));
            if (q < 0) break;
            int e = q + 1;
            while (e < f.length()) {
                if (f.charAt(e) == '"') {
                    if (e + 1 < f.length() && f.charAt(e + 1) == '"') {
                        e += 2;
                        continue;
                    }
                    break;
                }
                e++;
            }
            out.append(f, q, Math.min(f.length(), e + 1));
            i = e + 1;
        }
        return out.toString();
    }

    private static String convertPlain(String s) {
        Matcher m = REF.matcher(s);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (m.find()) {
            sb.append(s, last, m.start()).append(s.substring(last, last).isEmpty() ? "" : "");
            String sheet = m.group(1);
            String a = m.group(2), b = m.group(3);
            sb.append('[');
            if (sheet != null) sb.append('$').append(sheet, 0, sheet.length() - 1);
            sb.append('.').append(a);
            if (b != null) sb.append(":.").append(b.substring(1));
            sb.append(']');
            last = m.end();
        }
        sb.append(s.substring(last));
        return sb.toString().replace(',', ';');
    }
}
