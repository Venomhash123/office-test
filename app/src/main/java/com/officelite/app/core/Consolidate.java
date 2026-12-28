package com.officelite.app.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Data > Consolidate: combines the same kind of table from several ranges / sheets into one summary (values, not links). */
public final class Consolidate {
    private Consolidate() {
    }

    public static final int SUM = 0, COUNT = 1, AVERAGE = 2, MAX = 3, MIN = 4, PRODUCT = 5;
    public static final String[] FUNCTIONS = {"Sum", "Count", "Average", "Max", "Min", "Product"};

    private static final class Acc {
        double sum, prod = 1, max = Double.NEGATIVE_INFINITY, min = Double.POSITIVE_INFINITY;
        int n;

        void add(double v) {
            sum += v;
            prod *= v;
            max = Math.max(max, v);
            min = Math.min(min, v);
            n++;
        }

        String result(int fn) {
            if (n == 0) return "";
            double v;
            switch (fn) {
                case COUNT: v = n; break;
                case AVERAGE: v = sum / n; break;
                case MAX: v = max; break;
                case MIN: v = min; break;
                case PRODUCT: v = prod; break;
                default: v = sum;
            }
            return GoalSeek.fmt(v);
        }
    }

    public static final class Result {
        public int rows, cols;
        public String message;
    }

    private static String text(Sheet s, int r, int c) {
        Cell x = s.getIfPresent(r, c);
        return x == null ? "" : x.displayText().trim();
    }

    private static Double num(Sheet s, int r, int c) {
        Cell x = s.getIfPresent(r, c);
        if (x == null || x.rawContent.isEmpty()) return null;
        if (x.isNumeric) return x.computedNumber;
        return null;
    }

    /** Result goes to dest at (dr, dc); sources are {sheet, r0, c0, r1, c1}. Labels are matched ignoring case. */
    public static Result run(List<RefText> src, int fn, boolean topRow, boolean leftCol, Sheet dest, int dr, int dc) {
        Result res = new Result();
        if (src.isEmpty()) {
            res.message = "Add at least one range.";
            return res;
        }
        if (!topRow && !leftCol) {
            int rows = 0, cols = 0;
            for (RefText s : src) {
                rows = Math.max(rows, s.range[2] - s.range[0] + 1);
                cols = Math.max(cols, s.range[3] - s.range[1] + 1);
            }
            if ((long) rows * cols > 500000) {
                res.message = "The ranges are too large.";
                return res;
            }
            Acc[][] a = new Acc[rows][cols];
            for (RefText s : src)
                for (int i = 0; i <= s.range[2] - s.range[0]; i++)
                    for (int j = 0; j <= s.range[3] - s.range[1]; j++) {
                        Double v = num(s.sheet, s.range[0] + i, s.range[1] + j);
                        if (v == null) continue;
                        if (a[i][j] == null) a[i][j] = new Acc();
                        a[i][j].add(v);
                    }
            for (int i = 0; i < rows; i++)
                for (int j = 0; j < cols; j++) if (a[i][j] != null) dest.setRawContent(dr + i, dc + j, a[i][j].result(fn));
            res.rows = rows;
            res.cols = cols;
            return res;
        }
        // labels: row keys come from the left column, column keys from the top row
        Map<String, String> rowKeys = new LinkedHashMap<>(), colKeys = new LinkedHashMap<>();
        Map<String, Acc> acc = new LinkedHashMap<>();
        int posCols = 0, posRows = 0;
        for (RefText s : src) {
            int r0 = s.range[0] + (topRow ? 1 : 0), c0 = s.range[1] + (leftCol ? 1 : 0);
            posCols = Math.max(posCols, s.range[3] - c0 + 1);
            posRows = Math.max(posRows, s.range[2] - r0 + 1);
            for (int c = c0; c <= s.range[3]; c++) {
                String ck = topRow ? text(s.sheet, s.range[0], c).toLowerCase(Locale.ROOT) : "#" + (c - c0);
                if (topRow && ck.isEmpty()) continue;
                if (!colKeys.containsKey(ck)) colKeys.put(ck, topRow ? text(s.sheet, s.range[0], c) : "");
                for (int r = r0; r <= s.range[2]; r++) {
                    String rk = leftCol ? text(s.sheet, r, s.range[1]).toLowerCase(Locale.ROOT) : "#" + (r - r0);
                    if (leftCol && rk.isEmpty()) continue;
                    if (!rowKeys.containsKey(rk)) rowKeys.put(rk, leftCol ? text(s.sheet, r, s.range[1]) : "");
                    Double v = num(s.sheet, r, c);
                    if (v == null) continue;
                    String k = rk + "\u0001" + ck;
                    Acc x = acc.get(k);
                    if (x == null) {
                        x = new Acc();
                        acc.put(k, x);
                    }
                    x.add(v);
                }
            }
        }
        int oc = leftCol ? 1 : 0, or = topRow ? 1 : 0;
        if ((long) (rowKeys.size() + 1) * (colKeys.size() + 1) > 500000) {
            res.message = "The result would be too large.";
            return res;
        }
        int j = 0;
        for (Map.Entry<String, String> ce : colKeys.entrySet()) {
            if (topRow) dest.setRawContent(dr, dc + oc + j, ce.getValue());
            int i = 0;
            for (Map.Entry<String, String> re : rowKeys.entrySet()) {
                if (j == 0 && leftCol) dest.setRawContent(dr + or + i, dc, re.getValue());
                Acc x = acc.get(re.getKey() + "\u0001" + ce.getKey());
                if (x != null) dest.setRawContent(dr + or + i, dc + oc + j, x.result(fn));
                i++;
            }
            j++;
        }
        if (colKeys.isEmpty() && leftCol) {
            int i = 0;
            for (String v : rowKeys.values()) dest.setRawContent(dr + or + i++, dc, v);
        }
        res.rows = rowKeys.size() + or;
        res.cols = colKeys.size() + oc;
        return res;
    }
}
