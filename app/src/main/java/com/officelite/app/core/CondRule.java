package com.officelite.app.core;

import java.util.ArrayList;
import java.util.List;

/** One conditional-formatting rule (highlight, top/bottom, bars, scales, icons, formula). */
public final class CondRule {
    public enum Type {
        CELL_IS, TEXT, DUPLICATE, UNIQUE, TOP, BOTTOM, ABOVE_AVG, BELOW_AVG, BLANKS, NON_BLANKS, ERRORS, FORMULA,
        DATA_BAR, COLOR_SCALE, ICON_SET
    }

    public enum Op { GT, LT, GE, LE, EQ, NE, BETWEEN, NOT_BETWEEN }

    public enum TextOp { CONTAINS, NOT_CONTAINS, BEGINS, ENDS }

    public Type type = Type.CELL_IS;
    /** Ranges {r0, c0, r1, c1} the rule applies to. */
    public final List<int[]> ranges = new ArrayList<>();
    public Op op = Op.GT;
    public TextOp textOp = TextOp.CONTAINS;
    /** Operands: a number, text, or a formula starting with '='. For TEXT v1 is the search text. For FORMULA v1 is the expression (with leading '='). */
    public String v1 = "", v2 = "";
    /** TOP / BOTTOM: how many; percent = n is a percentage. */
    public int n = 10;
    public boolean percent;
    public boolean stopIfTrue;
    /** Format applied when the rule matches (rules of the highlight kind). */
    public Cell fmt = new Cell();

    // data bar
    public int barColor = 0xFF638EC6;
    public boolean showValue = true;
    // colour scale: 2 or 3 colours (low, [mid], high)
    public int[] scale = {0xFFF8696B, 0xFFFFEB84, 0xFF63BE7B};
    // icon set
    public int iconSet;
    public boolean iconReverse;
    /** Thresholds for icons 2..n: percentages of the min..max span, or absolute numbers when iconNum. */
    public double[] iconThr = {33, 67};
    public boolean iconNum;

    public static final String[] ICON_NAMES = {"3Arrows", "3TrafficLights1", "3Symbols", "3Flags", "4Arrows",
            "5Arrows", "3Stars", "3Triangles", "4TrafficLights", "5Quarters"};
    public static final String[] ICON_LABELS = {"3 Arrows", "3 Traffic lights", "3 Symbols", "3 Flags", "4 Arrows",
            "5 Arrows", "3 Stars", "3 Triangles", "4 Traffic lights", "5 Ratings"};
    public static final int[] ICON_COUNT = {3, 3, 3, 3, 4, 5, 3, 3, 4, 5};

    public static double[] defaultThresholds(int count) {
        double[] t = new double[count - 1];
        for (int i = 1; i < count; i++) t[i - 1] = i * 100.0 / count;
        return t;
    }

    public CondRule copy() {
        CondRule r = new CondRule();
        r.type = type;
        for (int[] a : ranges) r.ranges.add(a.clone());
        r.op = op;
        r.textOp = textOp;
        r.v1 = v1;
        r.v2 = v2;
        r.n = n;
        r.percent = percent;
        r.stopIfTrue = stopIfTrue;
        r.fmt = fmt.copy();
        r.barColor = barColor;
        r.showValue = showValue;
        r.scale = scale.clone();
        r.iconSet = iconSet;
        r.iconReverse = iconReverse;
        r.iconThr = iconThr.clone();
        r.iconNum = iconNum;
        return r;
    }

    /** Stable text identifying every setting; used to compare rule lists (undo) and as a cache key. */
    public String key() {
        StringBuilder sb = new StringBuilder();
        sb.append(type).append('|').append(op).append('|').append(textOp).append('|').append(v1).append('|')
                .append(v2).append('|').append(n).append('|').append(percent).append('|').append(stopIfTrue)
                .append('|').append(CellStyles.serialize(fmt)).append('|').append(barColor).append('|')
                .append(showValue).append('|').append(java.util.Arrays.toString(scale)).append('|').append(iconSet)
                .append('|').append(iconReverse).append('|').append(java.util.Arrays.toString(iconThr)).append('|')
                .append(iconNum);
        for (int[] a : ranges) sb.append('|').append(java.util.Arrays.toString(a));
        return sb.toString();
    }

    /** a minus each cut rectangle; the remaining pieces are appended to out. */
    public static void subtract(int[] a, List<int[]> cuts, List<int[]> out) {
        List<int[]> pieces = new ArrayList<>();
        pieces.add(a.clone());
        for (int[] cut : cuts) {
            List<int[]> next = new ArrayList<>();
            for (int[] p : pieces) {
                int r0 = Math.max(p[0], cut[0]), c0 = Math.max(p[1], cut[1]);
                int r1 = Math.min(p[2], cut[2]), c1 = Math.min(p[3], cut[3]);
                if (r0 > r1 || c0 > c1) {
                    next.add(p);
                    continue;
                }
                if (p[0] < r0) next.add(new int[]{p[0], p[1], r0 - 1, p[3]});
                if (r1 < p[2]) next.add(new int[]{r1 + 1, p[1], p[2], p[3]});
                if (p[1] < c0) next.add(new int[]{r0, p[1], r1, c0 - 1});
                if (c1 < p[3]) next.add(new int[]{r0, c1 + 1, r1, p[3]});
            }
            pieces = next;
        }
        out.addAll(pieces);
    }

    /** Removes the given rectangle from every rule of the sheet (rules left without cells are dropped). */
    public static void clearArea(Sheet s, int r0, int c0, int r1, int c1) {
        List<int[]> cut = new ArrayList<>();
        cut.add(new int[]{r0, c0, r1, c1});
        List<CondRule> keep = new ArrayList<>();
        for (CondRule r : s.condRules) {
            List<int[]> left = new ArrayList<>();
            for (int[] a : r.ranges) subtract(a, cut, left);
            if (left.isEmpty()) continue;
            r.ranges.clear();
            r.ranges.addAll(left);
            keep.add(r);
        }
        s.condRules.clear();
        s.condRules.addAll(keep);
    }

    /**
     * Copies the rules that cover the source rectangle onto the destination (as when pasting formats).
     * Existing rules on the destination area are removed first. Relative formulas follow the copy.
     */
    public static void copyRules(Sheet src, int sr, int sc, int rows, int cols, Sheet dst, int dr, int dc,
                                 boolean transpose, boolean removeFromSource) {
        List<CondRule> made = new ArrayList<>();
        int sr1 = sr + rows - 1, sc1 = sc + cols - 1;
        for (CondRule r : new ArrayList<>(src.condRules)) {
            CondRule n = r.copy();
            n.ranges.clear();
            for (int[] a : r.ranges) {
                int r0 = Math.max(a[0], sr), c0 = Math.max(a[1], sc), r1 = Math.min(a[2], sr1), c1 = Math.min(a[3], sc1);
                if (r0 > r1 || c0 > c1) continue;
                int[] d = transpose
                        ? new int[]{dr + (c0 - sc), dc + (r0 - sr), dr + (c1 - sc), dc + (r1 - sr)}
                        : new int[]{dr + (r0 - sr), dc + (c0 - sc), dr + (r1 - sr), dc + (c1 - sc)};
                if (d[2] >= dst.rowCount) d[2] = dst.rowCount - 1;
                if (d[3] >= dst.colCount) d[3] = dst.colCount - 1;
                if (d[0] > d[2] || d[1] > d[3]) continue;
                n.ranges.add(d);
            }
            if (n.ranges.isEmpty()) continue;
            if (n.type == Type.FORMULA && !r.ranges.isEmpty()) {
                int[] ob = r.ranges.get(0), nb = n.ranges.get(0);
                n.v1 = FormulaShifter.shift(n.v1.startsWith("=") ? n.v1.substring(1) : n.v1, nb[0] - ob[0],
                        nb[1] - ob[1]);
                n.v1 = "=" + n.v1;
            }
            made.add(n);
        }
        if (removeFromSource) clearArea(src, sr, sc, sr1, sc1);
        int dRows = transpose ? cols : rows, dCols = transpose ? rows : cols;
        clearArea(dst, dr, dc, dr + dRows - 1, dc + dCols - 1);
        dst.condRules.addAll(0, made);
    }

    /** Fill-drag: rules covering the source area also cover the filled target area. */
    public static void extendRules(Sheet s, int sr0, int sc0, int sr1, int sc1, int tr0, int tc0, int tr1, int tc1) {
        for (CondRule r : s.condRules) {
            boolean hit = false;
            for (int[] a : r.ranges) {
                if (a[0] <= sr1 && a[2] >= sr0 && a[1] <= sc1 && a[3] >= sc0) hit = true;
            }
            if (hit) r.ranges.add(new int[]{tr0, tc0, tr1, tc1});
        }
    }

    public boolean contains(int r, int c) {
        for (int[] a : ranges) {
            if (r >= a[0] && r <= a[2] && c >= a[1] && c <= a[3]) return true;
        }
        return false;
    }

    public boolean isStyleRule() {
        return type != Type.DATA_BAR && type != Type.COLOR_SCALE && type != Type.ICON_SET;
    }

    // ---- human readable summary for the Manage Rules list ----

    private static String opName(Op o) {
        switch (o) {
            case GT: return "greater than";
            case LT: return "less than";
            case GE: return "greater than or equal to";
            case LE: return "less than or equal to";
            case EQ: return "equal to";
            case NE: return "not equal to";
            case BETWEEN: return "between";
            default: return "not between";
        }
    }

    public String rangeText() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ranges.size(); i++) {
            int[] a = ranges.get(i);
            if (i > 0) sb.append(',');
            String s1 = Sheet.colToLetters(a[1]) + (a[0] + 1), s2 = Sheet.colToLetters(a[3]) + (a[2] + 1);
            sb.append(s1.equals(s2) ? s1 : s1 + ":" + s2);
        }
        return sb.toString();
    }

    public String describe() {
        switch (type) {
            case CELL_IS:
                return "Cell value " + opName(op) + " " + v1
                        + (op == Op.BETWEEN || op == Op.NOT_BETWEEN ? " and " + v2 : "");
            case TEXT:
                String t = textOp == TextOp.CONTAINS ? "contains" : textOp == TextOp.NOT_CONTAINS ? "does not contain"
                        : textOp == TextOp.BEGINS ? "begins with" : "ends with";
                return "Text " + t + " \"" + v1 + "\"";
            case DUPLICATE: return "Duplicate values";
            case UNIQUE: return "Unique values";
            case TOP: return "Top " + n + (percent ? "%" : "");
            case BOTTOM: return "Bottom " + n + (percent ? "%" : "");
            case ABOVE_AVG: return "Above average";
            case BELOW_AVG: return "Below average";
            case BLANKS: return "Blank cells";
            case NON_BLANKS: return "Non-blank cells";
            case ERRORS: return "Cells with errors";
            case FORMULA: return "Formula: " + v1;
            case DATA_BAR: return "Data bar";
            case COLOR_SCALE: return scale.length == 3 ? "3-colour scale" : "2-colour scale";
            default: return "Icon set: " + ICON_LABELS[Math.max(0, Math.min(ICON_LABELS.length - 1, iconSet))];
        }
    }
}
