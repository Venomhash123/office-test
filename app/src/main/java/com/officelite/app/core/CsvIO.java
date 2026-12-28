package com.officelite.app.core;

import java.io.IOException;
import java.io.Writer;

/** CSV export of a sheet (RFC 4180 quoting). */
public final class CsvIO {
    private CsvIO() {
    }

    /**
     * Writes the cells of the range (or the used area when range is null).
     * displayed: the text as shown on the sheet; otherwise the stored content (formulas stay formulas).
     */
    public static int write(Sheet s, int[] range, char delim, boolean displayed, boolean skipHidden, Writer w) throws IOException {
        int r0 = 0, c0 = 0, r1 = s.usedMaxRow(), c1 = s.usedMaxCol();
        if (range != null) {
            r0 = range[0];
            c0 = range[1];
            r1 = range[2];
            c1 = range[3];
        }
        int rows = 0;
        for (int r = r0; r <= r1; r++) {
            if (skipHidden && s.hiddenRows.contains(r)) continue;
            boolean first = true;
            for (int c = c0; c <= c1; c++) {
                if (skipHidden && s.hiddenCols.contains(c)) continue;
                if (!first) w.write(delim);
                first = false;
                Cell cell = s.getIfPresent(r, c);
                String t = cell == null || cell.isEmpty() ? "" : displayed ? cell.displayText() : cell.rawContent;
                if (t == null) t = "";
                w.write(quote(t, delim));
            }
            w.write("\r\n");
            rows++;
        }
        return rows;
    }

    static String quote(String t, char delim) {
        boolean need = false;
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if (ch == delim || ch == '"' || ch == '\n' || ch == '\r') {
                need = true;
                break;
            }
        }
        if (!need) return t;
        return "\"" + t.replace("\"", "\"\"") + "\"";
    }

    /** Parses delimited text (quotes, doubled quotes, line breaks inside quotes) into a one-sheet workbook. delim 0 = detect. */
    public static Workbook read(java.io.Reader rd, char delim, String sheetName) throws IOException {
        StringBuilder all = new StringBuilder();
        char[] buf = new char[65536];
        int n;
        while ((n = rd.read(buf)) != -1) {
            all.append(buf, 0, n);
            if (all.length() > 200_000_000) throw new IOException("File too large to open");
        }
        String s = all.toString();
        if (!s.isEmpty() && s.charAt(0) == '\uFEFF') s = s.substring(1);
        if (delim == 0) delim = detect(s);
        java.util.List<java.util.List<String>> rows = new java.util.ArrayList<>();
        java.util.List<String> row = new java.util.ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean q = false, quotedField = false;
        int maxCols = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (q) {
                if (ch == '"') {
                    if (i + 1 < s.length() && s.charAt(i + 1) == '"') {
                        cur.append('"');
                        i++;
                    } else {
                        q = false;
                    }
                } else {
                    cur.append(ch);
                }
            } else if (ch == '"' && cur.length() == 0) {
                q = true;
                quotedField = true;
            } else if (ch == delim) {
                row.add(cur.toString());
                cur.setLength(0);
                quotedField = false;
            } else if (ch == '\n' || ch == '\r') {
                if (ch == '\r' && i + 1 < s.length() && s.charAt(i + 1) == '\n') i++;
                row.add(cur.toString());
                cur.setLength(0);
                quotedField = false;
                maxCols = Math.max(maxCols, row.size());
                rows.add(row);
                row = new java.util.ArrayList<>();
            } else {
                cur.append(ch);
            }
        }
        if (cur.length() > 0 || !row.isEmpty()) {
            row.add(cur.toString());
            maxCols = Math.max(maxCols, row.size());
            rows.add(row);
        }
        Workbook wb = new Workbook(true);
        wb.needsRecalc = true;
        Sheet sh = new Sheet(sheetName == null || sheetName.isEmpty() ? "Sheet1" : sheetName, Math.max(Workbook.MAX_ROWS, rows.size() + 1), Math.max(Workbook.MAX_COLS, maxCols + 1));
        for (int r = 0; r < rows.size(); r++) {
            java.util.List<String> cells = rows.get(r);
            for (int c = 0; c < cells.size(); c++) {
                String v = cells.get(c);
                if (v.isEmpty()) continue;
                sh.setRawContent(r, c, v);
                Cell cell = sh.getIfPresent(r, c);
                // "007" and long digit strings (phone, account numbers) stay text, as a number would lose their zeros
                if (cell != null && (v.matches("0\\d+") || v.matches("\\d{16,}"))) cell.format = CellFormat.TEXT;
            }
        }
        wb.sheets.add(sh);
        return wb;
    }

    static char detect(String s) {
        int[] cnt = new int[3];
        char[] cand = {',', ';', '\t'};
        int lines = 0;
        boolean q = false;
        for (int i = 0; i < s.length() && lines < 20; i++) {
            char ch = s.charAt(i);
            if (ch == '"') q = !q;
            else if (!q) {
                if (ch == '\n') lines++;
                for (int k = 0; k < 3; k++) if (ch == cand[k]) cnt[k]++;
            }
        }
        int best = 0;
        for (int k = 1; k < 3; k++) if (cnt[k] > cnt[best]) best = k;
        return cand[best];
    }
}
