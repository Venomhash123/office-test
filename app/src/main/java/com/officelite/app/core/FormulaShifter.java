package com.officelite.app.core;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rewrites cell references inside formula text: relative shifting on
 * paste/fill, and adjustment when rows or columns are inserted/deleted.
 * String literals ("..." and '...') are left untouched.
 */
public final class FormulaShifter {

    private static final String REF = "\\$?[A-Za-z]{1,3}\\$?[0-9]+";
    // Used for copy/paste shifting: sheet-prefixed refs ARE shifted.
    private static final Pattern SHIFT_PATTERN = Pattern.compile(
            "(?<![A-Za-z0-9_.])(" + REF + ")(?::(" + REF + "))?(?![A-Za-z0-9_(!])");
    // Used for insert/delete: only refs without a sheet prefix (same-sheet refs).
    private static final Pattern STRUCT_PATTERN = Pattern.compile(
            "(?<![A-Za-z0-9_.!])(" + REF + ")(?::(" + REF + "))?(?![A-Za-z0-9_(!])");
    private static final Pattern PARTS = Pattern.compile("(\\$?)([A-Za-z]{1,3})(\\$?)([0-9]+)");

    private FormulaShifter() {
    }

    private interface Mapper {
        String map(Matcher m);
    }

    private static String transform(String formula, Pattern p, Mapper mapper) {
        StringBuilder out = new StringBuilder();
        StringBuilder seg = new StringBuilder();
        char quote = 0;
        for (int i = 0; i < formula.length(); i++) {
            char ch = formula.charAt(i);
            if (quote == 0 && (ch == '"' || ch == '\'')) {
                out.append(apply(seg.toString(), p, mapper));
                seg.setLength(0);
                quote = ch;
                out.append(ch);
            } else if (quote != 0) {
                out.append(ch);
                if (ch == quote) quote = 0;
            } else {
                seg.append(ch);
            }
        }
        out.append(apply(seg.toString(), p, mapper));
        return out.toString();
    }

    private static String apply(String text, Pattern p, Mapper mapper) {
        Matcher m = p.matcher(text);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (m.find()) {
            sb.append(text, last, m.start());
            sb.append(mapper.map(m));
            last = m.end();
        }
        sb.append(text.substring(last));
        return sb.toString();
    }

    private static String fmt(boolean colAbs, int col, boolean rowAbs, int row) {
        return (colAbs ? "$" : "") + Sheet.colToLetters(col) + (rowAbs ? "$" : "") + (row + 1);
    }

    /** Shifts relative references by (dRow, dCol), as when pasting a formula elsewhere. */
    public static String shift(String formula, final int dRow, final int dCol) {
        if (dRow == 0 && dCol == 0) return formula;
        return transform(formula, SHIFT_PATTERN, new Mapper() {
            public String map(Matcher m) {
                StringBuilder sb = new StringBuilder();
                for (int g = 1; g <= 2; g++) {
                    String ref = m.group(g);
                    if (ref == null) continue;
                    Matcher pm = PARTS.matcher(ref);
                    pm.matches();
                    boolean ca = !pm.group(1).isEmpty(), ra = !pm.group(3).isEmpty();
                    int col = Sheet.lettersToCol(pm.group(2));
                    int row = Integer.parseInt(pm.group(4)) - 1;
                    if (!ca) col += dCol;
                    if (!ra) row += dRow;
                    if (col < 0 || row < 0) return "#REF!";
                    if (g == 2) sb.append(':');
                    sb.append(fmt(ca, col, ra, row));
                }
                return sb.toString();
            }
        });
    }

    public static String onInsert(String formula, final boolean rows, final int at, final int n) {
        return transform(formula, STRUCT_PATTERN, new Mapper() {
            public String map(Matcher m) {
                StringBuilder sb = new StringBuilder();
                for (int g = 1; g <= 2; g++) {
                    String ref = m.group(g);
                    if (ref == null) continue;
                    Matcher pm = PARTS.matcher(ref);
                    pm.matches();
                    boolean ca = !pm.group(1).isEmpty(), ra = !pm.group(3).isEmpty();
                    int col = Sheet.lettersToCol(pm.group(2));
                    int row = Integer.parseInt(pm.group(4)) - 1;
                    if (rows && row >= at) row += n;
                    if (!rows && col >= at) col += n;
                    if (g == 2) sb.append(':');
                    sb.append(fmt(ca, col, ra, row));
                }
                return sb.toString();
            }
        });
    }

    public static String onDelete(String formula, final boolean rows, final int at, final int n) {
        return transform(formula, STRUCT_PATTERN, new Mapper() {
            public String map(Matcher m) {
                String r1 = m.group(1), r2 = m.group(2);
                Matcher p1 = PARTS.matcher(r1);
                p1.matches();
                boolean ca1 = !p1.group(1).isEmpty(), ra1 = !p1.group(3).isEmpty();
                int col1 = Sheet.lettersToCol(p1.group(2));
                int row1 = Integer.parseInt(p1.group(4)) - 1;
                if (r2 == null) {
                    int pos = rows ? row1 : col1;
                    if (pos >= at && pos < at + n) return "#REF!";
                    if (pos >= at + n) pos -= n;
                    return rows ? fmt(ca1, col1, ra1, pos) : fmt(ca1, pos, ra1, row1);
                }
                Matcher p2 = PARTS.matcher(r2);
                p2.matches();
                boolean ca2 = !p2.group(1).isEmpty(), ra2 = !p2.group(3).isEmpty();
                int col2 = Sheet.lettersToCol(p2.group(2));
                int row2 = Integer.parseInt(p2.group(4)) - 1;
                int s = rows ? row1 : col1, e = rows ? row2 : col2;
                int lo = Math.min(s, e), hi = Math.max(s, e);
                int newLo = lo < at ? lo : (lo < at + n ? at : lo - n);
                int newHi = hi < at ? hi : (hi < at + n ? at - 1 : hi - n);
                if (newLo > newHi) return "#REF!";
                if (s <= e) {
                    s = newLo;
                    e = newHi;
                } else {
                    s = newHi;
                    e = newLo;
                }
                if (rows) {
                    row1 = s;
                    row2 = e;
                } else {
                    col1 = s;
                    col2 = e;
                }
                return fmt(ca1, col1, ra1, row1) + ":" + fmt(ca2, col2, ra2, row2);
            }
        });
    }
}
