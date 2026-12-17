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
        formula = transform(formula, WHOLE_COLS, new Mapper() {
            public String map(Matcher m) {
                boolean a1 = !m.group(1).isEmpty(), a2 = !m.group(3).isEmpty();
                int c1 = Sheet.lettersToCol(m.group(2)) + (a1 ? 0 : dCol);
                int c2 = Sheet.lettersToCol(m.group(4)) + (a2 ? 0 : dCol);
                if (c1 < 0 || c2 < 0) return "#REF!";
                return m.group(1) + Sheet.colToLetters(c1) + ":" + m.group(3) + Sheet.colToLetters(c2);
            }
        });
        formula = transform(formula, WHOLE_ROWS, new Mapper() {
            public String map(Matcher m) {
                boolean a1 = !m.group(1).isEmpty(), a2 = !m.group(3).isEmpty();
                int r1 = Integer.parseInt(m.group(2)) + (a1 ? 0 : dRow);
                int r2 = Integer.parseInt(m.group(4)) + (a2 ? 0 : dRow);
                if (r1 < 1 || r2 < 1) return "#REF!";
                return m.group(1) + r1 + ":" + m.group(3) + r2;
            }
        });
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

    private static final Pattern WHOLE_COLS = Pattern.compile(
            "(?<![A-Za-z0-9_.$])(\\$?)([A-Za-z]{1,3}):(\\$?)([A-Za-z]{1,3})(?![A-Za-z0-9_(])");
    private static final Pattern WHOLE_ROWS = Pattern.compile(
            "(?<![A-Za-z0-9_.$])(\\$?)([0-9]+):(\\$?)([0-9]+)(?![A-Za-z0-9_(.])");

    /** Row/column insert on the formula's own sheet (also handles A:A and 1:1). */
    public static String onInsert(String formula, boolean rows, int at, int n) {
        return RefAdjust.apply(formula, RefAdjust.insert(rows, at, n), null);
    }

    public static String onDelete(String formula, boolean rows, int at, int n) {
        return RefAdjust.apply(formula, RefAdjust.delete(rows, at, n), null);
    }
}
