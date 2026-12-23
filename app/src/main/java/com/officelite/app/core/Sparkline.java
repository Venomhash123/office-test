package com.officelite.app.core;

import org.w3c.dom.Element;

/** A group of sparklines (tiny charts inside cells): line, column or win/loss. */
public final class Sparkline {
    public static final int LINE = 0, COLUMN = 1, WINLOSS = 2;
    public static final String[] TYPE_NAMES = {"Line", "Column", "Win/Loss"};

    public int type;
    /** Data cells {r0, c0, r1, c1} and the cells that show the sparklines {r0, c0, r1, c1}. */
    public int[] data = new int[4], loc = new int[4];
    public int color = 0xFF376092, negColor = 0xFFD00000, markColor = 0xFFD00000;
    public boolean markers, high, low, first, last, negative, sameScale;
    /** Source sheet of the data (empty = the sheet holding the sparkline). */
    public String dataSheet = "";

    public Sparkline copy() {
        Sparkline s = new Sparkline();
        s.type = type;
        s.data = data.clone();
        s.loc = loc.clone();
        s.color = color;
        s.negColor = negColor;
        s.markColor = markColor;
        s.markers = markers;
        s.high = high;
        s.low = low;
        s.first = first;
        s.last = last;
        s.negative = negative;
        s.sameScale = sameScale;
        s.dataSheet = dataSheet;
        return s;
    }

    public String sig() {
        return type + java.util.Arrays.toString(data) + java.util.Arrays.toString(loc) + color + "," + negColor + "," + markColor + ","
                + markers + high + low + first + last + negative + sameScale + dataSheet;
    }

    public boolean covers(int row, int col) {
        return row >= loc[0] && row <= loc[2] && col >= loc[1] && col <= loc[3];
    }

    /** The data range behind one cell of the group, {r0,c0,r1,c1}, or null when the cell is not part of it. */
    public int[] rangeFor(int row, int col) {
        if (!covers(row, col)) return null;
        int lr = loc[2] - loc[0] + 1, lc = loc[3] - loc[1] + 1;
        int dr = data[2] - data[0] + 1, dc = data[3] - data[1] + 1;
        if (lr == 1 && lc == 1) return data.clone();
        if (lc == 1) { // a column of cells: one data row (or column) per cell
            int i = row - loc[0];
            if (dr == lr) return new int[]{data[0] + i, data[1], data[0] + i, data[3]};
            if (dc == lr) return new int[]{data[0], data[1] + i, data[2], data[1] + i};
        } else if (lr == 1) { // a row of cells
            int j = col - loc[1];
            if (dc == lc) return new int[]{data[0], data[1] + j, data[2], data[1] + j};
            if (dr == lc) return new int[]{data[0] + j, data[1], data[0] + j, data[3]};
        }
        return null;
    }

    /** Values behind a cell (NaN for empty / text cells), or null. */
    public double[] values(Workbook wb, Sheet host, int row, int col) {
        int[] r = rangeFor(row, col);
        if (r == null) return null;
        Sheet s = dataSheet.isEmpty() ? host : wb.find(dataSheet);
        if (s == null) return null;
        int n = (r[2] - r[0] + 1) * (r[3] - r[1] + 1);
        double[] v = new double[n];
        int k = 0;
        for (int i = r[0]; i <= r[2]; i++) {
            for (int j = r[1]; j <= r[3]; j++) {
                Cell c = s.getIfPresent(i, j);
                v[k++] = c != null && !c.isEmpty() && c.isNumeric && !c.isBool ? c.computedNumber : Double.NaN;
            }
        }
        return v;
    }

    /** Smallest and largest value over the whole group {min, max}; used when all sparklines share one scale. */
    public double[] groupRange(Workbook wb, Sheet host) {
        double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
        for (int r = loc[0]; r <= loc[2]; r++) {
            for (int c = loc[1]; c <= loc[3]; c++) {
                double[] v = values(wb, host, r, c);
                if (v == null) continue;
                for (double d : v) if (!Double.isNaN(d)) {
                    lo = Math.min(lo, d);
                    hi = Math.max(hi, d);
                }
            }
        }
        return lo > hi ? null : new double[]{lo, hi};
    }

    private static boolean adj(int[] m, boolean rows, int at, int n, boolean insert) {
        int a = rows ? 0 : 1, b = rows ? 2 : 3;
        if (insert) {
            if (m[a] >= at) m[a] += n;
            if (m[b] >= at) m[b] += n;
        } else {
            int end = at + n - 1;
            if (m[a] >= at && m[b] <= end) return false;
            if (m[a] > end) m[a] -= n;
            else if (m[a] >= at) m[a] = at;
            if (m[b] > end) m[b] -= n;
            else if (m[b] >= at) m[b] = at - 1;
            if (m[b] < m[a]) return false;
        }
        return true;
    }

    /** Follows inserted / deleted rows or columns; false when the group has nothing left. */
    public boolean adjust(boolean rows, int at, int n, boolean insert) {
        return adj(loc, rows, at, n, insert) && adj(data, rows, at, n, insert);
    }

    // ---------------- xml (own part) ----------------

    private static String rng(int[] r) {
        return r[0] + "," + r[1] + "," + r[2] + "," + r[3];
    }

    private static int[] parse(String s) {
        String[] p = s.split(",");
        int[] r = new int[4];
        for (int i = 0; i < 4 && i < p.length; i++) {
            try {
                r[i] = Integer.parseInt(p[i].trim());
            } catch (NumberFormatException e) {
                r[i] = 0;
            }
        }
        return r;
    }

    String toXml(String sheetName) {
        return "<spark sheet=\"" + FloatObj.esc(sheetName) + "\" type=\"" + type + "\" data=\"" + rng(data) + "\" loc=\"" + rng(loc) + "\" color=\"" + color
                + "\" neg=\"" + negColor + "\" mark=\"" + markColor + "\" flags=\"" + (markers ? "m" : "") + (high ? "h" : "") + (low ? "l" : "") + (first ? "f" : "")
                + (last ? "e" : "") + (negative ? "n" : "") + (sameScale ? "s" : "") + "\" dsheet=\"" + FloatObj.esc(dataSheet) + "\"/>";
    }

    static Sparkline fromXml(Element e) {
        Sparkline s = new Sparkline();
        s.type = FloatObj.iv(e, "type", 0);
        s.data = parse(e.getAttribute("data"));
        s.loc = parse(e.getAttribute("loc"));
        s.color = FloatObj.iv(e, "color", s.color);
        s.negColor = FloatObj.iv(e, "neg", s.negColor);
        s.markColor = FloatObj.iv(e, "mark", s.markColor);
        String f = e.getAttribute("flags");
        s.markers = f.contains("m");
        s.high = f.contains("h");
        s.low = f.contains("l");
        s.first = f.contains("f");
        s.last = f.contains("e");
        s.negative = f.contains("n");
        s.sameScale = f.contains("s");
        s.dataSheet = e.getAttribute("dsheet");
        return s;
    }
}
