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
}
