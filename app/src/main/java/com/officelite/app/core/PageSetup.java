package com.officelite.app.core;

import java.util.Locale;
import java.util.TreeSet;

/** Paper, margins, scale, print area and page breaks of a sheet, and the page grid they give. */
public final class PageSetup {
    public static final int[] PAPER_CODES = {9, 8, 11, 1, 5};
    public static final String[] PAPER_NAMES = {"A4", "A3", "A5", "Letter", "Legal"};
    private static final double[][] PAPER_IN = {{8.27, 11.69}, {11.69, 16.54}, {5.83, 8.27}, {8.5, 11}, {8.5, 14}};
    /** Layout units are dp (160 per inch). */
    public static final double DP_PER_INCH = 160.0;

    public int paper = 9;
    public boolean landscape;
    /** Margins in inches. */
    public double left = 0.7, right = 0.7, top = 0.75, bottom = 0.75;
    public int scale = 100;
    /** Shrink the print so all columns fit one page wide. */
    public boolean fitWidth;
    /** {r0, c0, r1, c1} or null for the used range. */
    public int[] printArea;
    /** A manual break after the stored row / column index (the next page starts at index + 1). */
    public final TreeSet<Integer> rowBreaks = new TreeSet<>(), colBreaks = new TreeSet<>();

    public PageSetup copy() {
        PageSetup p = new PageSetup();
        p.paper = paper;
        p.landscape = landscape;
        p.left = left;
        p.right = right;
        p.top = top;
        p.bottom = bottom;
        p.scale = scale;
        p.fitWidth = fitWidth;
        p.printArea = printArea == null ? null : printArea.clone();
        p.rowBreaks.addAll(rowBreaks);
        p.colBreaks.addAll(colBreaks);
        return p;
    }

    public String sig() {
        return paper + "|" + landscape + "|" + left + "|" + right + "|" + top + "|" + bottom + "|" + scale + "|" + fitWidth + "|"
                + (printArea == null ? "-" : java.util.Arrays.toString(printArea)) + "|" + rowBreaks + "|" + colBreaks;
    }

    public int paperIndex() {
        for (int i = 0; i < PAPER_CODES.length; i++) if (PAPER_CODES[i] == paper) return i;
        return 0;
    }

    public double paperW() {
        double[] d = PAPER_IN[paperIndex()];
        return landscape ? d[1] : d[0];
    }

    public double paperH() {
        double[] d = PAPER_IN[paperIndex()];
        return landscape ? d[0] : d[1];
    }

    public static final class Pages {
        public int r0, c0, r1, c1;
        public int[] colStarts, rowStarts;
        /** manualCol[i] / manualRow[i]: the page boundary that starts at colStarts[i] / rowStarts[i] is a manual break. */
        public boolean[] manualCol, manualRow;
        public double scale = 1;

        public int count() {
            return colStarts.length * rowStarts.length;
        }
    }

    /** Printed area: the print area, else the cells that hold data. */
    public int[] areaOf(Sheet s) {
        if (printArea != null) return printArea.clone();
        int mr = 0, mc = 0;
        boolean any = false;
        for (Long k : s.snapshotKeys()) {
            int r = Sheet.rowOf(k), c = Sheet.colOf(k);
            Cell cell = s.getIfPresent(r, c);
            if (cell == null || cell.isEmpty()) continue;
            any = true;
            if (r > mr) mr = r;
            if (c > mc) mc = c;
        }
        return any ? new int[]{0, 0, mr, mc} : new int[]{0, 0, 0, 0};
    }

    private static double colDp(Sheet s, int c) {
        if (s.hiddenCols.contains(c)) return 0;
        Float w = s.colWidths.get(c);
        return w != null ? w : 100;
    }

    private static double rowDp(Sheet s, int r) {
        if (s.hiddenRows.contains(r)) return 0;
        Float h = s.rowHeights.get(r);
        return h != null ? h : 38;
    }

    /** Splits the area into pages (automatic breaks plus the manual ones). */
    public Pages compute(Sheet s) {
        Pages p = new Pages();
        int[] a = areaOf(s);
        p.r0 = a[0];
        p.c0 = a[1];
        p.r1 = a[2];
        p.c1 = a[3];
        double pw = Math.max(0.5, paperW() - left - right), ph = Math.max(0.5, paperH() - top - bottom);
        double totalW = 0;
        for (int c = p.c0; c <= p.c1; c++) totalW += colDp(s, c) / DP_PER_INCH;
        double sc = scale / 100.0;
        if (fitWidth && totalW > 0) sc = Math.min(1.0, pw / totalW);
        sc = Math.max(0.1, Math.min(4.0, sc));
        p.scale = sc;
        double capW = pw / sc, capH = ph / sc;
        java.util.ArrayList<Integer> cs = new java.util.ArrayList<>(), rs = new java.util.ArrayList<>();
        java.util.ArrayList<Boolean> cm = new java.util.ArrayList<>(), rm = new java.util.ArrayList<>();
        split(p.c0, p.c1, capW, true, s, cs, cm);
        split(p.r0, p.r1, capH, false, s, rs, rm);
        p.colStarts = toArray(cs);
        p.rowStarts = toArray(rs);
        p.manualCol = toBools(cm);
        p.manualRow = toBools(rm);
        return p;
    }

    private void split(int from, int to, double cap, boolean cols, Sheet s, java.util.List<Integer> starts, java.util.List<Boolean> manual) {
        TreeSet<Integer> br = cols ? colBreaks : rowBreaks;
        starts.add(from);
        manual.add(false);
        double acc = 0;
        for (int i = from; i <= to; i++) {
            double w = (cols ? colDp(s, i) : rowDp(s, i)) / DP_PER_INCH;
            if (acc + w > cap && acc > 0 && i > starts.get(starts.size() - 1)) {
                starts.add(i);
                manual.add(false);
                acc = 0;
            }
            acc += w;
            if (br.contains(i) && i < to) {
                starts.add(i + 1);
                manual.add(true);
                acc = 0;
            }
        }
    }

    private static int[] toArray(java.util.List<Integer> l) {
        int[] r = new int[l.size()];
        for (int i = 0; i < r.length; i++) r[i] = l.get(i);
        return r;
    }

    private static boolean[] toBools(java.util.List<Boolean> l) {
        boolean[] r = new boolean[l.size()];
        for (int i = 0; i < r.length; i++) r[i] = l.get(i);
        return r;
    }

    /** Shifts the print area and the manual breaks after rows / columns were inserted or deleted. */
    void adjust(boolean rows, int at, int n, boolean insert) {
        TreeSet<Integer> br = rows ? rowBreaks : colBreaks;
        TreeSet<Integer> nb = new TreeSet<>();
        for (int b : br) {
            int nbIdx;
            if (insert) nbIdx = b >= at ? b + n : b;
            else if (b < at) nbIdx = b;
            else if (b >= at + n) nbIdx = b - n;
            else continue;
            nb.add(nbIdx);
        }
        br.clear();
        br.addAll(nb);
        if (printArea != null) {
            int lo = rows ? 0 : 1, hi = rows ? 2 : 3;
            int a = printArea[lo], b = printArea[hi];
            if (insert) {
                if (at <= a) {
                    a += n;
                    b += n;
                } else if (at <= b) {
                    b += n;
                }
            } else {
                int na = a < at ? a : (a >= at + n ? a - n : at);
                int nb2 = b < at ? b : (b >= at + n ? b - n : at - 1);
                if (nb2 < na) {
                    printArea = null;
                    return;
                }
                a = na;
                b = nb2;
            }
            printArea[lo] = a;
            printArea[hi] = b;
        }
    }

    @Override
    public String toString() {
        return String.format(Locale.US, "%s %s %d%%", PAPER_NAMES[paperIndex()], landscape ? "landscape" : "portrait", scale);
    }
}
