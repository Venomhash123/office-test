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
    /** Rows {first, last} repeated at the top of every page / columns {first, last} repeated at the left, or null. */
    public int[] titleRows, titleCols;
    /** Header / footer in Excel notation: &L left &C centre &R right; &P page, &N pages, &D date, &T time, &F file, &A sheet. */
    public String header = "", footer = "";
    public boolean printGridlines, printHeadings, centerH, centerV;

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
        p.titleRows = titleRows == null ? null : titleRows.clone();
        p.titleCols = titleCols == null ? null : titleCols.clone();
        p.header = header;
        p.footer = footer;
        p.printGridlines = printGridlines;
        p.printHeadings = printHeadings;
        p.centerH = centerH;
        p.centerV = centerV;
        p.rowBreaks.addAll(rowBreaks);
        p.colBreaks.addAll(colBreaks);
        return p;
    }

    public String sig() {
        return paper + "|" + landscape + "|" + left + "|" + right + "|" + top + "|" + bottom + "|" + scale + "|" + fitWidth + "|"
                + (printArea == null ? "-" : java.util.Arrays.toString(printArea)) + "|" + rowBreaks + "|" + colBreaks
                + "|" + (titleRows == null ? "-" : java.util.Arrays.toString(titleRows)) + (titleCols == null ? "-" : java.util.Arrays.toString(titleCols))
                + "|" + header + "|" + footer + "|" + printGridlines + printHeadings + centerH + centerV;
    }

    /** Splits an Excel header / footer string into {left, centre, right} (raw, codes not expanded). */
    public static String[] splitHF(String s) {
        String[] out = {"", "", ""};
        if (s == null || s.isEmpty()) return out;
        int cur = 1; // text before any section code counts as centre
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '&' && i + 1 < s.length()) {
                char n = s.charAt(i + 1);
                if (n == 'L' || n == 'C' || n == 'R') {
                    out[cur] = sb.toString();
                    sb.setLength(0);
                    cur = n == 'L' ? 0 : n == 'C' ? 1 : 2;
                    i++;
                    continue;
                }
                sb.append(ch).append(n);
                i++;
                continue;
            }
            sb.append(ch);
        }
        out[cur] = sb.toString();
        return out;
    }

    public static String joinHF(String l, String c, String r) {
        StringBuilder sb = new StringBuilder();
        if (!l.isEmpty()) sb.append("&L").append(l);
        if (!c.isEmpty()) sb.append("&C").append(c);
        if (!r.isEmpty()) sb.append("&R").append(r);
        return sb.toString();
    }

    /** Replaces the codes of one header / footer section by their values; font and style codes are dropped. */
    public static String expandHF(String text, int page, int pages, String sheet, String file, java.util.Date now) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch != '&' || i + 1 >= text.length()) {
                sb.append(ch);
                continue;
            }
            char n = text.charAt(++i);
            switch (n) {
                case 'P': sb.append(page); break;
                case 'N': sb.append(pages); break;
                case 'D': sb.append(new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(now)); break;
                case 'T': sb.append(new java.text.SimpleDateFormat("HH:mm", Locale.US).format(now)); break;
                case 'F': sb.append(file); break;
                case 'A': sb.append(sheet); break;
                case '&': sb.append('&'); break;
                case '"': {
                    int e = text.indexOf('"', i + 1);
                    i = e < 0 ? text.length() : e;
                    break;
                }
                case 'K': i = Math.min(text.length() - 1, i + 6); break;
                default:
                    if (Character.isDigit(n)) {
                        while (i + 1 < text.length() && Character.isDigit(text.charAt(i + 1))) i++;
                    } // other codes (&B &I &U &S &X &Y &G &Z &H &E) have no text
            }
        }
        return sb.toString();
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
        /** Rows / columns repeated on every page (copied from the setup), or null. */
        public int[] titleRows, titleCols;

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
        p.titleRows = titleRows == null ? null : titleRows.clone();
        p.titleCols = titleCols == null ? null : titleCols.clone();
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
        int[] ti = cols ? titleCols : titleRows;
        double titleSize = 0;
        if (ti != null) {
            for (int i = ti[0]; i <= ti[1]; i++) titleSize += (cols ? colDp(s, i) : rowDp(s, i)) / DP_PER_INCH;
            if (titleSize >= cap * 0.8) { // titles that fill the page would leave no room for data
                ti = null;
                titleSize = 0;
            }
        }
        starts.add(from);
        manual.add(false);
        double acc = ti != null && from > ti[1] ? titleSize : 0;
        for (int i = from; i <= to; i++) {
            double w = (cols ? colDp(s, i) : rowDp(s, i)) / DP_PER_INCH;
            if (acc + w > cap && acc > 0 && i > starts.get(starts.size() - 1)) {
                starts.add(i);
                manual.add(false);
                acc = ti != null && i > ti[1] ? titleSize : 0;
            }
            acc += w;
            if (br.contains(i) && i < to) {
                starts.add(i + 1);
                manual.add(true);
                acc = ti != null && i + 1 > ti[1] ? titleSize : 0;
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
        int[] ti = rows ? titleRows : titleCols;
        if (ti != null && !adjustPair(ti, at, n, insert)) {
            if (rows) titleRows = null; else titleCols = null;
        }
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

    /** Moves a {first, last} index pair for inserted / deleted lines; false when the whole pair was deleted. */
    private static boolean adjustPair(int[] ab, int at, int n, boolean insert) {
        int a = ab[0], b = ab[1];
        if (insert) {
            if (at <= a) {
                a += n;
                b += n;
            } else if (at <= b) {
                b += n;
            }
        } else {
            int na = a < at ? a : (a >= at + n ? a - n : at);
            int nb = b < at ? b : (b >= at + n ? b - n : at - 1);
            if (nb < na) return false;
            a = na;
            b = nb;
        }
        ab[0] = a;
        ab[1] = b;
        return true;
    }

    @Override
    public String toString() {
        return String.format(Locale.US, "%s %s %d%%", PAPER_NAMES[paperIndex()], landscape ? "landscape" : "portrait", scale);
    }
}
