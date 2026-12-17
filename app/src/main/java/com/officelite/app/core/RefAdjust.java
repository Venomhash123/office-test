package com.officelite.app.core;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rewrites the references inside a formula when rows / columns / blocks of cells are inserted
 * or deleted. Understands A1, $A$1, A1:B5, whole-column (A:A) and whole-row (1:1) ranges, and
 * optionally sheet-qualified references (Sheet2!A1, 'My Sheet'!A1:B2).
 */
public final class RefAdjust {

    /** How one kind of edit moves references. Return null for "the reference is gone" (#REF!). */
    public interface Op {
        int[] cell(int row, int col);

        /** Ordered range: returns {r1, c1, r2, c2}. */
        int[] range(int r1, int c1, int r2, int c2);

        int[] cols(int c1, int c2);

        int[] rows(int r1, int r2);
    }

    private RefAdjust() {
    }

    // ---------- operations ----------

    /** Inserts n rows (or columns) at index at. */
    public static Op insert(final boolean rows, final int at, final int n) {
        return new Op() {
            int m(int p) {
                return p >= at ? p + n : p;
            }

            public int[] cell(int r, int c) {
                return rows ? new int[]{m(r), c} : new int[]{r, m(c)};
            }

            public int[] range(int r1, int c1, int r2, int c2) {
                return rows ? new int[]{m(r1), c1, m(r2), c2} : new int[]{r1, m(c1), r2, m(c2)};
            }

            public int[] cols(int c1, int c2) {
                return rows ? new int[]{c1, c2} : new int[]{m(c1), m(c2)};
            }

            public int[] rows(int r1, int r2) {
                return rows ? new int[]{m(r1), m(r2)} : new int[]{r1, r2};
            }
        };
    }

    /** Deletes n rows (or columns) starting at index at. */
    public static Op delete(final boolean rows, final int at, final int n) {
        return new Op() {
            public int[] cell(int r, int c) {
                int p = rows ? r : c;
                if (p >= at && p < at + n) return null;
                if (p >= at + n) p -= n;
                return rows ? new int[]{p, c} : new int[]{r, p};
            }

            public int[] range(int r1, int c1, int r2, int c2) {
                int[] s = shrink(rows ? r1 : c1, rows ? r2 : c2, at, n);
                if (s == null) return null;
                return rows ? new int[]{s[0], c1, s[1], c2} : new int[]{r1, s[0], r2, s[1]};
            }

            public int[] cols(int c1, int c2) {
                if (rows) return new int[]{c1, c2};
                return shrink(c1, c2, at, n);
            }

            public int[] rows(int r1, int r2) {
                if (!rows) return new int[]{r1, r2};
                return shrink(r1, r2, at, n);
            }
        };
    }

    /**
     * Moves a block of cells: vertical = cells below (insert/delete) shift along rows within the
     * column band [bandStart, bandEnd]; otherwise cells to the right shift along columns within
     * the row band. [start, end] is the inserted / deleted span on the shifting axis.
     */
    public static Op cellShift(final boolean vertical, final boolean insert, final int start, final int end,
                               final int bandStart, final int bandEnd) {
        final int len = end - start + 1;
        return new Op() {
            boolean inBand(int b) {
                return b >= bandStart && b <= bandEnd;
            }

            /** -1 = deleted. */
            int map(int p) {
                if (insert) return p >= start ? p + len : p;
                if (p >= start && p <= end) return -1;
                return p > end ? p - len : p;
            }

            public int[] cell(int r, int c) {
                int band = vertical ? c : r;
                if (!inBand(band)) return new int[]{r, c};
                int p = map(vertical ? r : c);
                if (p < 0) return null;
                return vertical ? new int[]{p, c} : new int[]{r, p};
            }

            public int[] range(int r1, int c1, int r2, int c2) {
                int b1 = vertical ? c1 : r1, b2 = vertical ? c2 : r2;
                if (!(inBand(b1) && inBand(b2))) return new int[]{r1, c1, r2, c2};
                int a1 = vertical ? r1 : c1, a2 = vertical ? r2 : c2;
                int n1, n2;
                if (insert) {
                    n1 = map(a1);
                    n2 = map(a2);
                } else {
                    int[] s = shrink(a1, a2, start, len);
                    if (s == null) return null;
                    n1 = s[0];
                    n2 = s[1];
                }
                return vertical ? new int[]{n1, c1, n2, c2} : new int[]{r1, n1, r2, n2};
            }

            public int[] cols(int c1, int c2) {
                return new int[]{c1, c2};
            }

            public int[] rows(int r1, int r2) {
                return new int[]{r1, r2};
            }
        };
    }

    /** Range [lo, hi] after deleting n lines at 'at'; null if nothing is left. */
    static int[] shrink(int lo, int hi, int at, int n) {
        int a = Math.min(lo, hi), b = Math.max(lo, hi);
        int na = a < at ? a : (a < at + n ? at : a - n);
        int nb = b < at ? b : (b < at + n ? at - 1 : b - n);
        if (na > nb) return null;
        return lo <= hi ? new int[]{na, nb} : new int[]{nb, na};
    }

    // ---------- formula rewriting ----------

    private static final String CELL = "(\\$?)([A-Za-z]{1,3})(\\$?)([0-9]+)";
    private static final String CORE = CELL + "(?::" + CELL + ")?"          // groups 1-4, 5-8
            + "|(\\$?)([A-Za-z]{1,3}):(\\$?)([A-Za-z]{1,3})"                 // 9-12
            + "|(\\$?)([0-9]+):(\\$?)([0-9]+)";                              // 13-16
    private static final Pattern SAME = Pattern.compile(
            "(?<![A-Za-z0-9_.!$'])(?:" + CORE + ")(?![A-Za-z0-9_(!])");
    private static final Pattern PREFIXED = Pattern.compile(
            "(?<![A-Za-z0-9_.])((?:'(?:[^']|'')+'|[A-Za-z_][A-Za-z0-9_.]*)!)(?:" + CORE + ")(?![A-Za-z0-9_(!])");

    /**
     * Applies op to the references in formula. With sheetName == null only unqualified references
     * (pointing at the formula's own sheet) are changed; otherwise only references qualified with
     * that sheet name.
     */
    public static String apply(String formula, final Op op, final String sheetName) {
        if (formula == null || formula.length() < 2) return formula;
        final boolean prefixed = sheetName != null;
        final Pattern p = prefixed ? PREFIXED : SAME;
        final int off = prefixed ? 1 : 0;
        // split on string literals ("..."); in unprefixed mode single quotes also start a literal
        StringBuilder out = new StringBuilder();
        StringBuilder seg = new StringBuilder();
        char quote = 0;
        for (int i = 0; i < formula.length(); i++) {
            char ch = formula.charAt(i);
            boolean opens = ch == '"' || (!prefixed && ch == '\'');
            if (quote == 0 && opens) {
                out.append(rewrite(seg.toString(), p, off, op, prefixed ? sheetName : null));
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
        out.append(rewrite(seg.toString(), p, off, op, prefixed ? sheetName : null));
        return out.toString();
    }

    private static String rewrite(String text, Pattern p, int off, Op op, String sheetName) {
        Matcher m = p.matcher(text);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (m.find()) {
            sb.append(text, last, m.start());
            String prefix = off == 1 ? m.group(1) : "";
            if (sheetName != null && !sameSheet(prefix, sheetName)) {
                sb.append(m.group());
            } else {
                sb.append(prefix).append(mapRef(m, off, op));
            }
            last = m.end();
        }
        sb.append(text.substring(last));
        return sb.toString();
    }

    private static boolean sameSheet(String prefix, String name) {
        String n = prefix.substring(0, prefix.length() - 1);
        if (n.startsWith("'")) n = n.substring(1, n.length() - 1).replace("''", "'");
        return n.toLowerCase(Locale.ROOT).equals(name.toLowerCase(Locale.ROOT));
    }

    private static String fmt(String ca, int col, String ra, int row) {
        return ca + Sheet.colToLetters(col) + ra + (row + 1);
    }

    private static String mapRef(Matcher m, int o, Op op) {
        if (m.group(o + 2) != null) { // A1 or A1:B2
            String ca1 = m.group(o + 1), cl1 = m.group(o + 2), ra1 = m.group(o + 3), rw1 = m.group(o + 4);
            int c1 = Sheet.lettersToCol(cl1), r1 = Integer.parseInt(rw1) - 1;
            if (m.group(o + 6) == null) {
                int[] n = op.cell(r1, c1);
                return n == null ? "#REF!" : fmt(ca1, n[1], ra1, n[0]);
            }
            String ca2 = m.group(o + 5), cl2 = m.group(o + 6), ra2 = m.group(o + 7), rw2 = m.group(o + 8);
            int c2 = Sheet.lettersToCol(cl2), r2 = Integer.parseInt(rw2) - 1;
            int[] n = op.range(r1, c1, r2, c2);
            if (n == null) return "#REF!";
            return fmt(ca1, n[1], ra1, n[0]) + ":" + fmt(ca2, n[3], ra2, n[2]);
        }
        if (m.group(o + 10) != null) { // A:B
            String ca1 = m.group(o + 9), ca2 = m.group(o + 11);
            int c1 = Sheet.lettersToCol(m.group(o + 10)), c2 = Sheet.lettersToCol(m.group(o + 12));
            int[] n = op.cols(c1, c2);
            if (n == null) return "#REF!";
            return ca1 + Sheet.colToLetters(n[0]) + ":" + ca2 + Sheet.colToLetters(n[1]);
        }
        String ra1 = m.group(o + 13), ra2 = m.group(o + 15);
        int r1 = Integer.parseInt(m.group(o + 14)) - 1, r2 = Integer.parseInt(m.group(o + 16)) - 1;
        int[] n = op.rows(r1, r2);
        if (n == null) return "#REF!";
        return ra1 + (n[0] + 1) + ":" + ra2 + (n[1] + 1);
    }
}
