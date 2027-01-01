package com.officelite.app.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Mail merge: a recipient list and the expansion of merge fields written in the text as «Name».
 * Special tokens: «AddressBlock», «GreetingLine|Dear», «IF|field|op|value|then|else», «SKIPIF|field|op|value», «NEXT».
 */
public final class MailMerge {
    public static final int LETTERS = 0, EMAIL = 1, ENVELOPES = 2, LABELS = 3;
    public static final String OPEN = "\u00AB", CLOSE = "\u00BB";
    public static final String[] DEFAULT_COLUMNS = {"Title", "First Name", "Last Name", "Company", "Address", "City", "State", "PIN", "Email"};
    public static final String[] OPERATORS = {"equals", "is not", "contains", "is empty", "is not empty", "greater than", "less than"};

    private static final Pattern TOKEN = Pattern.compile("\u00AB([^\u00AB\u00BB]*)\u00BB");

    /** The recipient list: column names and one row per recipient. */
    public static final class Data {
        public final List<String> headers = new ArrayList<>();
        public final List<String[]> rows = new ArrayList<>();

        public int size() {
            return rows.size();
        }

        public int column(String name) {
            for (int i = 0; i < headers.size(); i++) if (headers.get(i).equalsIgnoreCase(name.trim())) return i;
            return -1;
        }

        public String get(int row, int col) {
            if (row < 0 || row >= rows.size() || col < 0) return "";
            String[] r = rows.get(row);
            return col < r.length && r[col] != null ? r[col] : "";
        }

        /** Value of the first of these column names that exists (names compared without spaces or case). */
        public String any(int row, String... names) {
            for (String n : names) {
                for (int i = 0; i < headers.size(); i++) {
                    if (key(headers.get(i)).equals(key(n))) {
                        String v = get(row, i).trim();
                        if (!v.isEmpty()) return v;
                    }
                }
            }
            return "";
        }

        private static String key(String s) {
            return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
        }

        public String toCsv() {
            StringBuilder sb = new StringBuilder();
            appendCsv(sb, headers.toArray(new String[0]), headers.size());
            for (String[] r : rows) appendCsv(sb, r, headers.size());
            return sb.toString();
        }

        private static void appendCsv(StringBuilder sb, String[] r, int n) {
            for (int i = 0; i < n; i++) {
                if (i > 0) sb.append(',');
                String v = i < r.length && r[i] != null ? r[i] : "";
                if (v.indexOf(',') >= 0 || v.indexOf('"') >= 0 || v.indexOf('\n') >= 0 || v.indexOf('\r') >= 0) {
                    sb.append('"').append(v.replace("\"", "\"\"")).append('"');
                } else {
                    sb.append(v);
                }
            }
            sb.append("\r\n");
        }
    }

    private MailMerge() {
    }

    /** CSV / TSV / semicolon list; the first line holds the column names. */
    public static Data parseCsv(String text) {
        Data d = new Data();
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        int nl = text.indexOf('\n');
        String first = nl < 0 ? text : text.substring(0, nl);
        char delim = ',';
        if (count(first, '\t') > 0) delim = '\t';
        else if (count(first, ';') > count(first, ',')) delim = ';';
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i <= text.length(); i++) {
            char ch = i < text.length() ? text.charAt(i) : '\n';
            if (quoted && i < text.length()) {
                if (ch == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cell.append(ch);
                }
            } else if (ch == '"' && cell.length() == 0) {
                quoted = true;
            } else if (ch == delim) {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (ch == '\n') {
                row.add(cell.toString());
                cell.setLength(0);
                addRow(d, row);
                row.clear();
            } else if (ch != '\r') {
                cell.append(ch);
            }
        }
        return d;
    }

    private static int count(String s, char c) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == c) n++;
        return n;
    }

    private static void addRow(Data d, List<String> row) {
        boolean empty = true;
        for (String v : row) if (!v.trim().isEmpty()) empty = false;
        if (empty) return;
        if (d.headers.isEmpty()) {
            for (int i = 0; i < row.size(); i++) {
                String h = row.get(i).trim().replaceAll("[\u00AB\u00BB|]", "");
                d.headers.add(h.isEmpty() ? "Column " + (i + 1) : h);
            }
        } else {
            String[] r = new String[d.headers.size()];
            for (int i = 0; i < r.length; i++) r[i] = i < row.size() ? row.get(i) : "";
            d.rows.add(r);
        }
    }

    /** The first visible sheet: first used row = column names. */
    public static Data fromWorkbook(Workbook wb) {
        Sheet s = wb.firstVisible();
        s.ensureLoaded();
        Data d = new Data();
        int maxR = s.usedMaxRow(), maxC = s.usedMaxCol();
        List<String> row = new ArrayList<>();
        for (int r = 0; r <= maxR; r++) {
            row.clear();
            for (int c = 0; c <= maxC; c++) {
                Cell x = s.getIfPresent(r, c);
                row.add(x == null || x.isEmpty() ? "" : x.displayText());
            }
            addRow(d, row);
        }
        return d;
    }

    /** True when the document text holds at least one merge field. */
    public static boolean hasFields(String text) {
        return TOKEN.matcher(text).find();
    }

    public static String addressBlock(Data d, int row) {
        StringBuilder sb = new StringBuilder();
        String name = d.any(row, "Name", "Full Name");
        if (name.isEmpty()) name = join(" ", d.any(row, "Title"), d.any(row, "First Name", "First"), d.any(row, "Last Name", "Last", "Surname"));
        add(sb, name);
        add(sb, d.any(row, "Company", "Organisation", "Organization"));
        add(sb, d.any(row, "Address", "Address Line 1", "Street"));
        add(sb, d.any(row, "Address Line 2"));
        add(sb, join(", ", d.any(row, "City", "District"), join(" - ", d.any(row, "State"), d.any(row, "PIN", "Pin Code", "Zip", "Postal Code"))));
        add(sb, d.any(row, "Country"));
        return sb.toString();
    }

    public static String greeting(Data d, int row, String word) {
        String title = d.any(row, "Title"), last = d.any(row, "Last Name", "Surname", "Last");
        String who = !title.isEmpty() && !last.isEmpty() ? title + " " + last : d.any(row, "First Name", "First", "Name", "Full Name");
        return (word.isEmpty() ? "Dear" : word) + " " + (who.isEmpty() ? "Sir/Madam" : who) + ",";
    }

    private static void add(StringBuilder sb, String line) {
        if (line.isEmpty()) return;
        if (sb.length() > 0) sb.append('\n');
        sb.append(line);
    }

    private static String join(String sep, String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (sb.length() > 0) sb.append(sep);
            sb.append(p);
        }
        return sb.toString();
    }

    public static boolean test(String value, String op, String wanted) {
        String v = value.trim(), w = wanted.trim();
        switch (op) {
            case "equals": return v.equalsIgnoreCase(w);
            case "is not": return !v.equalsIgnoreCase(w);
            case "contains": return v.toLowerCase(Locale.ROOT).contains(w.toLowerCase(Locale.ROOT));
            case "is empty": return v.isEmpty();
            case "is not empty": return !v.isEmpty();
            default: {
                boolean greater = op.equals("greater than");
                try {
                    int c = Double.compare(Double.parseDouble(v.replace(",", "")), Double.parseDouble(w.replace(",", "")));
                    return greater ? c > 0 : c < 0;
                } catch (NumberFormatException e) {
                    int c = v.compareToIgnoreCase(w);
                    return greater ? c > 0 : c < 0;
                }
            }
        }
    }

    /** Text for one token (without the «»). Unknown names stay as they are. */
    public static String expand(String token, Data d, int row) {
        String[] p = token.split("\\|", -1);
        if (p[0].equals("AddressBlock")) return addressBlock(d, row);
        if (p[0].equals("GreetingLine")) return greeting(d, row, p.length > 1 ? p[1] : "Dear");
        if (p[0].equals("IF") && p.length >= 6) {
            return test(d.get(row, d.column(p[1])), p[2], p[3]) ? p[4] : p[5];
        }
        if (p[0].equals("SKIPIF") || p[0].equals("NEXT")) return "";
        int c = d.column(token);
        return c < 0 ? OPEN + token + CLOSE : d.get(row, c);
    }

    private static boolean skipped(DocModel t, Data d, int row) {
        for (DocModel.Para p : t.paras) {
            Matcher m = TOKEN.matcher(p.text());
            while (m.find()) {
                String[] a = m.group(1).split("\\|", -1);
                if (a[0].equals("SKIPIF") && a.length >= 4 && test(d.get(row, d.column(a[1])), a[2], a[3])) return true;
            }
        }
        return false;
    }

    /**
     * Builds the merged document for rows [from, to). Letters, e-mails and envelopes start each record on a new page;
     * labels follow one another, each gapPt points high, filling the columns of the page.
     */
    public static DocModel merge(DocModel template, Data d, int from, int to, int kind, int gapPt) {
        DocModel out = new DocModel();
        out.copyPageFrom(template);
        out.paras.clear();
        int row = Math.max(0, from), end = Math.min(d.size(), to);
        boolean first = true;
        int table = 0;
        while (row < end) {
            if (skipped(template, d, row)) {
                row++;
                continue;
            }
            if (!first && kind != LABELS) {
                DocModel.Para br = new DocModel.Para();
                br.pageBreak = true;
                out.paras.add(br);
            }
            first = false;
            int[] cur = {row};
            int startAt = out.paras.size();
            java.util.Map<Integer, Integer> tableIds = new java.util.HashMap<>();
            for (DocModel.Para p : template.paras) {
                DocModel.Para q = copy(p);
                if (q.tableId > 0) {
                    Integer id = tableIds.get(q.tableId);
                    if (id == null) {
                        id = ++table;
                        tableIds.put(q.tableId, id);
                    }
                    q.tableId = id;
                }
                boolean had = !q.runs.isEmpty();
                fill(q, d, cur, end);
                // a line that held only empty fields is left out (like Word's address lines)
                if (had && q.text().trim().isEmpty() && p.text().contains(OPEN) && q.image == null && q.tableId == 0) continue;
                splitLines(q, out.paras);
            }
            if (kind == LABELS && out.paras.size() > startAt && gapPt > 0) {
                // pad every label to the same height (about 14 pt per line), so labels stay in their rows
                DocModel.Para last = out.paras.get(out.paras.size() - 1);
                last.afterPt = Math.max(0, last.afterPt) + Math.max(4, gapPt - (out.paras.size() - startAt) * 14);
            }
            row = cur[0] + 1;
        }
        if (out.paras.isEmpty()) out.paras.add(new DocModel.Para());
        return out;
    }

    private static DocModel.Para copy(DocModel.Para p) {
        DocModel.Para q = like(p);
        q.pageBreak = p.pageBreak;
        q.image = p.image;
        for (DocModel.Run r : p.runs) {
            DocModel.Run n = r.copyStyle();
            n.text = r.text;
            n.bookmark = null;
            q.runs.add(n);
        }
        return q;
    }

    private static DocModel.Para like(DocModel.Para p) {
        DocModel.Para q = new DocModel.Para();
        q.align = p.align;
        q.indentPt = p.indentPt;
        q.rightPt = p.rightPt;
        q.firstPt = p.firstPt;
        q.beforePt = p.beforePt;
        q.afterPt = p.afterPt;
        q.spacingPct = p.spacingPct;
        q.shade = p.shade;
        q.border = p.border;
        q.style = p.style;
        q.tableId = p.tableId;
        q.colWidths = p.colWidths;
        q.tocTab = p.tocTab;
        return q;
    }

    /** Replaces the tokens of one paragraph; a token may span several runs (the value takes the style of its first). */
    private static void fill(DocModel.Para p, Data d, int[] row, int end) {
        String all = p.text();
        if (all.indexOf('\u00AB') < 0) return;
        Matcher m = TOKEN.matcher(all);
        List<int[]> spans = new ArrayList<>();
        List<String> values = new ArrayList<>();
        while (m.find()) {
            spans.add(new int[]{m.start(), m.end()});
            String tok = m.group(1);
            if (tok.equals("NEXT")) {
                row[0] = row[0] + 1;
                values.add("");
            } else {
                String v = row[0] < end ? expand(tok, d, row[0]) : "";
                if (p.tableId > 0) v = v.replace('\n', ' ').replace('\t', ' ');
                values.add(v);
            }
        }
        int pos = 0;
        for (DocModel.Run r : p.runs) {
            int s = pos, e = pos + r.text.length();
            pos = e;
            StringBuilder sb = new StringBuilder();
            int at = s;
            for (int i = 0; i < spans.size(); i++) {
                int a = spans.get(i)[0], b = spans.get(i)[1];
                if (b <= s || a >= e) continue;
                if (a > at) sb.append(all, at, a);
                if (a >= s) sb.append(values.get(i));
                at = Math.min(b, e);
            }
            if (at < e) sb.append(all, at, e);
            r.text = sb.toString();
        }
    }

    /** A value with several lines (an address block) becomes several paragraphs. */
    private static void splitLines(DocModel.Para p, List<DocModel.Para> out) {
        if (p.tableId > 0 || p.text().indexOf('\n') < 0) {
            out.add(p);
            return;
        }
        DocModel.Para cur = like(p);
        cur.beforePt = p.beforePt;
        cur.afterPt = 0;
        for (DocModel.Run r : p.runs) {
            String[] parts = r.text.split("\n", -1);
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) {
                    out.add(cur);
                    cur = like(p);
                    cur.beforePt = 0;
                    cur.afterPt = 0;
                }
                if (parts[i].isEmpty()) continue;
                DocModel.Run n = r.copyStyle();
                n.text = parts[i];
                cur.runs.add(n);
            }
        }
        cur.afterPt = p.afterPt;
        out.add(cur);
    }

    /** Rows that contain the text in any column. */
    public static List<Integer> find(Data d, String query) {
        List<Integer> out = new ArrayList<>();
        String q = query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return out;
        for (int r = 0; r < d.size(); r++) {
            for (int c = 0; c < d.headers.size(); c++) {
                if (d.get(r, c).toLowerCase(Locale.ROOT).contains(q)) {
                    out.add(r);
                    break;
                }
            }
        }
        return out;
    }
}
