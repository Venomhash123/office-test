package com.officelite.app.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * An AutoFilter / Advanced Filter on one sheet: a header row plus data rows, with one criteria
 * per filtered column. Applying it hides the non-matching rows (and remembers which ones it hid).
 */
public final class DataFilter {
    public static final int OP_EQ = 0, OP_NE = 1, OP_GT = 2, OP_GE = 3, OP_LT = 4, OP_LE = 5,
            OP_CONTAINS = 6, OP_NOT_CONTAINS = 7, OP_BEGINS = 8, OP_NOT_BEGINS = 9, OP_ENDS = 10, OP_NOT_ENDS = 11;
    public static final int K_VALUES = 0, K_CUSTOM = 1, K_TOP = 2, K_DYNAMIC = 3, K_COLOR = 4;

    /** Filter condition of one column. */
    public static final class Criteria {
        public int kind;
        /** K_VALUES: the visible values (lower-case display text). */
        public Set<String> values = new LinkedHashSet<>();
        public boolean blanks = true;
        /** K_CUSTOM: up to two conditions joined by AND / OR. */
        public int op1 = -1, op2 = -1;
        public String v1 = "", v2 = "";
        public boolean and = true;
        /** K_TOP: top / bottom N items or percent. */
        public boolean top = true, percent;
        public int n = 10;
        /** K_DYNAMIC: aboveAverage, belowAverage, today, thisMonth, Q1, M3, ... */
        public String dynamic = "";
        /** K_COLOR: cell fill (or font colour) equals color (0 = no fill / automatic). */
        public boolean fill = true;
        public int color;

        public Criteria copy() {
            Criteria c = new Criteria();
            c.kind = kind;
            c.values = new LinkedHashSet<>(values);
            c.blanks = blanks;
            c.op1 = op1;
            c.op2 = op2;
            c.v1 = v1;
            c.v2 = v2;
            c.and = and;
            c.top = top;
            c.percent = percent;
            c.n = n;
            c.dynamic = dynamic;
            c.fill = fill;
            c.color = color;
            return c;
        }

        public String key() {
            return kind + "|" + values + "|" + blanks + "|" + op1 + v1 + "|" + op2 + v2 + "|" + and + "|" + top
                    + percent + n + "|" + dynamic + "|" + fill + color;
        }
    }

    /** {row0 (header), col0, row1, col1}. */
    public final int[] range;
    public final Map<Integer, Criteria> cols = new TreeMap<>();
    /** Rows this filter currently hides. */
    public final Set<Integer> hidden = new HashSet<>();
    /** Advanced filter: list range and criteria range {r0,c0,r1,c1}, else null. */
    public int[] advList, advCrit;
    public boolean advUnique;

    public DataFilter(int r0, int c0, int r1, int c1) {
        range = new int[]{r0, c0, r1, c1};
    }

    public DataFilter copy() {
        DataFilter f = new DataFilter(range[0], range[1], range[2], range[3]);
        for (Map.Entry<Integer, Criteria> e : cols.entrySet()) f.cols.put(e.getKey(), e.getValue().copy());
        f.hidden.addAll(hidden);
        f.advList = advList == null ? null : advList.clone();
        f.advCrit = advCrit == null ? null : advCrit.clone();
        f.advUnique = advUnique;
        return f;
    }

    public String key() {
        StringBuilder sb = new StringBuilder(java.util.Arrays.toString(range));
        for (Map.Entry<Integer, Criteria> e : cols.entrySet()) sb.append(';').append(e.getKey()).append('=').append(e.getValue().key());
        sb.append(advList == null ? "" : java.util.Arrays.toString(advList)).append(advCrit == null ? "" : java.util.Arrays.toString(advCrit));
        sb.append(advUnique).append(hidden);
        return sb.toString();
    }

    public boolean active() {
        return !cols.isEmpty() || advList != null;
    }

    public boolean inRange(int row, int col) {
        return row >= range[0] && row <= range[2] && col >= range[1] && col <= range[3];
    }

    // ---------------- apply ----------------

    /** Re-evaluates the criteria and hides / shows the rows of the range. */
    public void apply(Sheet sh) {
        apply(sh, todaySerial());
    }

    public static double todaySerial() {
        return Math.floor(System.currentTimeMillis() / 86400000.0) + FnMath.EPOCH;
    }

    public void apply(Sheet sh, double today) {
        for (int r : hidden) sh.hiddenRows.remove(r);
        hidden.clear();
        if (advList != null && advCrit != null) {
            Set<Integer> keep = new HashSet<>(DataOps.advancedMatches(sh, advList, advCrit, advUnique));
            for (int r = range[0] + 1; r <= range[2]; r++) {
                if (!keep.contains(r)) {
                    hidden.add(r);
                    sh.hiddenRows.add(r);
                }
            }
            sh.touch();
            return;
        }
        if (cols.isEmpty()) {
            sh.touch();
            return;
        }
        Map<Integer, Prep> prep = new HashMap<>();
        for (Map.Entry<Integer, Criteria> e : cols.entrySet()) prep.put(e.getKey(), prepare(sh, e.getKey(), e.getValue(), today));
        for (int r = range[0] + 1; r <= range[2]; r++) {
            boolean ok = true;
            for (Map.Entry<Integer, Criteria> e : cols.entrySet()) {
                if (!matches(sh.get(r, e.getKey()), e.getValue(), prep.get(e.getKey()))) {
                    ok = false;
                    break;
                }
            }
            if (!ok) {
                hidden.add(r);
                sh.hiddenRows.add(r);
            }
        }
        sh.touch();
    }

    /** Shows every row again and forgets all criteria. */
    public void clear(Sheet sh) {
        cols.clear();
        advList = null;
        advCrit = null;
        for (int r : hidden) sh.hiddenRows.remove(r);
        hidden.clear();
        sh.touch();
    }

    // ---------------- matching ----------------

    private static final class Prep {
        double lo = Double.NEGATIVE_INFINITY, hi = Double.POSITIVE_INFINITY;
        double thr;
        boolean none;
        int month = -1, quarter = -1;
    }

    private static List<Double> numbers(Sheet sh, int col, int r0, int r1) {
        List<Double> v = new ArrayList<>();
        for (int r = r0 + 1; r <= r1; r++) {
            Cell c = sh.get(r, col);
            if (c.isNumeric && !c.isBool && c.error == null && !c.isEmpty()) v.add(c.computedNumber);
        }
        return v;
    }

    private Prep prepare(Sheet sh, int col, Criteria cr, double today) {
        Prep p = new Prep();
        if (cr.kind == K_TOP) {
            List<Double> v = numbers(sh, col, range[0], range[2]);
            if (v.isEmpty()) {
                p.none = true;
                return p;
            }
            Collections.sort(v);
            int k = cr.percent ? Math.max(1, (int) Math.floor(v.size() * cr.n / 100.0)) : Math.max(1, cr.n);
            k = Math.min(k, v.size());
            p.thr = cr.top ? v.get(v.size() - k) : v.get(k - 1);
        } else if (cr.kind == K_DYNAMIC) {
            String d = cr.dynamic;
            if (d.equals("aboveAverage") || d.equals("belowAverage")) {
                List<Double> v = numbers(sh, col, range[0], range[2]);
                double s = 0;
                for (double x : v) s += x;
                p.thr = v.isEmpty() ? 0 : s / v.size();
                p.none = v.isEmpty();
            } else if (d.matches("Q[1-4]")) {
                p.quarter = d.charAt(1) - '1';
            } else if (d.matches("M([1-9]|1[0-2])")) {
                p.month = Integer.parseInt(d.substring(1)) - 1;
            } else {
                double[] r = dateRange(d, today);
                if (r == null) p.none = true;
                else {
                    p.lo = r[0];
                    p.hi = r[1];
                }
            }
        }
        return p;
    }

    /** [lo, hi) serial range of a dynamic date filter, or null if unknown. */
    static double[] dateRange(String d, double today) {
        double t = Math.floor(today);
        long[] ymd = FormulaEngine.civilFromDays((long) t - FnMath.EPOCH);
        int y = (int) ymd[0], m = (int) ymd[1];
        switch (d) {
            case "today": return new double[]{t, t + 1};
            case "yesterday": return new double[]{t - 1, t};
            case "tomorrow": return new double[]{t + 1, t + 2};
            case "yearToDate": return new double[]{monthStart(y, 1), t + 1};
            case "thisWeek": case "lastWeek": case "nextWeek": {
                double dow = ((long) t - 1) % 7; // Sunday = 0
                double ws = t - dow + (d.equals("lastWeek") ? -7 : d.equals("nextWeek") ? 7 : 0);
                return new double[]{ws, ws + 7};
            }
            case "thisMonth": return new double[]{monthStart(y, m), monthStart(y, m + 1)};
            case "lastMonth": return new double[]{monthStart(y, m - 1), monthStart(y, m)};
            case "nextMonth": return new double[]{monthStart(y, m + 1), monthStart(y, m + 2)};
            case "thisQuarter": case "lastQuarter": case "nextQuarter": {
                int q0 = ((m - 1) / 3) * 3 + 1 + (d.equals("lastQuarter") ? -3 : d.equals("nextQuarter") ? 3 : 0);
                return new double[]{monthStart(y, q0), monthStart(y, q0 + 3)};
            }
            case "thisYear": return new double[]{monthStart(y, 1), monthStart(y + 1, 1)};
            case "lastYear": return new double[]{monthStart(y - 1, 1), monthStart(y, 1)};
            case "nextYear": return new double[]{monthStart(y + 1, 1), monthStart(y + 2, 1)};
            default: return null;
        }
    }

    private static double monthStart(int y, int m) {
        while (m < 1) {
            m += 12;
            y--;
        }
        while (m > 12) {
            m -= 12;
            y++;
        }
        return FormulaEngine.daysFromCivil(y, m, 1) + FnMath.EPOCH;
    }

    private static boolean matches(Cell cell, Criteria cr, Prep p) {
        switch (cr.kind) {
            case K_VALUES: {
                String t = cell.displayText();
                if (cell.isEmpty() || t.isEmpty()) return cr.blanks;
                if (cr.values.contains(t.toLowerCase(Locale.ROOT))) return true;
                return cell.isNumeric && !cell.isBool && cr.values.contains(FormulaEngine.general(cell.computedNumber).toLowerCase(Locale.ROOT));
            }
            case K_CUSTOM: {
                boolean a = test(cell, cr.op1, cr.v1);
                if (cr.op2 < 0) return a;
                boolean b = test(cell, cr.op2, cr.v2);
                return cr.and ? a && b : a || b;
            }
            case K_TOP:
                if (p.none || !cell.isNumeric || cell.isBool || cell.isEmpty() || cell.error != null) return false;
                return cr.top ? cell.computedNumber >= p.thr : cell.computedNumber <= p.thr;
            case K_DYNAMIC: {
                if (p.none || !cell.isNumeric || cell.isBool || cell.isEmpty() || cell.error != null) return false;
                double v = cell.computedNumber;
                String d = cr.dynamic;
                if (d.equals("aboveAverage")) return v > p.thr;
                if (d.equals("belowAverage")) return v < p.thr;
                if (p.quarter >= 0 || p.month >= 0) {
                    long m = FormulaEngine.civilFromDays((long) Math.floor(v) - FnMath.EPOCH)[1] - 1;
                    return p.quarter >= 0 ? m / 3 == p.quarter : m == p.month;
                }
                return v >= p.lo && v < p.hi;
            }
            case K_COLOR:
                return (cr.fill ? cell.bgColor() : cell.textColor()) == cr.color;
            default:
                return true;
        }
    }

    static Double parseNumber(String s) {
        String t = s.trim();
        if (t.isEmpty()) return null;
        if (FormulaEngine.NUMERIC_TEXT.matcher(t).matches()) {
            try {
                return Double.parseDouble(t);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return NumFmt.parseDateTime(t);
    }

    /** Wildcard match (* and ?) of the whole text, case-insensitive. */
    static boolean wildcard(String text, String pat) {
        int t = 0, p = 0, star = -1, mark = 0;
        text = text.toLowerCase(Locale.ROOT);
        pat = pat.toLowerCase(Locale.ROOT);
        while (t < text.length()) {
            if (p < pat.length() && (pat.charAt(p) == '?' || pat.charAt(p) == text.charAt(t))) {
                p++;
                t++;
            } else if (p < pat.length() && pat.charAt(p) == '*') {
                star = p++;
                mark = t;
            } else if (star >= 0) {
                p = star + 1;
                t = ++mark;
            } else {
                return false;
            }
        }
        while (p < pat.length() && pat.charAt(p) == '*') p++;
        return p == pat.length();
    }

    /** Tests one custom condition against a cell. */
    public static boolean test(Cell cell, int op, String operand) {
        if (op < 0) return true;
        String text = cell.displayText();
        String lt = text.toLowerCase(Locale.ROOT), lo = operand.toLowerCase(Locale.ROOT);
        boolean empty = cell.isEmpty();
        switch (op) {
            case OP_CONTAINS: return lt.contains(lo);
            case OP_NOT_CONTAINS: return !lt.contains(lo);
            case OP_BEGINS: return lt.startsWith(lo);
            case OP_NOT_BEGINS: return !lt.startsWith(lo);
            case OP_ENDS: return lt.endsWith(lo);
            case OP_NOT_ENDS: return !lt.endsWith(lo);
            default:
        }
        Double num = parseNumber(operand);
        boolean cellNum = cell.isNumeric && !cell.isBool && !empty && cell.error == null;
        int cmp;
        if (cellNum && num != null) {
            cmp = Double.compare(cell.computedNumber, num);
            if (Math.abs(cell.computedNumber - num) < 1e-12) cmp = 0;
        } else {
            if (op == OP_EQ || op == OP_NE) {
                boolean eq = (operand.indexOf('*') >= 0 || operand.indexOf('?') >= 0) ? wildcard(text, operand) : lt.equals(lo);
                return op == OP_EQ ? eq : !eq;
            }
            if (empty) return false;
            cmp = lt.compareTo(lo);
        }
        switch (op) {
            case OP_EQ: return cmp == 0;
            case OP_NE: return cmp != 0;
            case OP_GT: return cmp > 0;
            case OP_GE: return cmp >= 0;
            case OP_LT: return cmp < 0;
            case OP_LE: return cmp <= 0;
            default: return true;
        }
    }

    // ---------------- helpers for the UI ----------------

    /** Distinct display values of a column's data rows (numbers first, then text); blank flag in out[0]. */
    public static List<String> distinct(Sheet sh, int col, int r0, int r1, boolean[] hasBlank) {
        final Map<String, Cell> seen = new java.util.LinkedHashMap<>();
        boolean blank = false;
        for (int r = r0; r <= r1; r++) {
            Cell c = sh.get(r, col);
            String t = c.displayText();
            if (c.isEmpty() || t.isEmpty()) {
                blank = true;
                continue;
            }
            String k = t.toLowerCase(Locale.ROOT);
            if (!seen.containsKey(k)) seen.put(k, c);
        }
        if (hasBlank != null && hasBlank.length > 0) hasBlank[0] = blank;
        final List<String> keys = new ArrayList<>(seen.keySet());
        Collections.sort(keys, new Comparator<String>() {
            public int compare(String a, String b) {
                Cell x = seen.get(a), y = seen.get(b);
                boolean nx = x.isNumeric && !x.isBool, ny = y.isNumeric && !y.isBool;
                if (nx != ny) return nx ? -1 : 1;
                if (nx) return Double.compare(x.computedNumber, y.computedNumber);
                return a.compareTo(b);
            }
        });
        List<String> out = new ArrayList<>();
        for (String k : keys) out.add(seen.get(k).displayText());
        return out;
    }

    /** Distinct non-default fill (or font) colours used in a column's data rows. */
    public static List<Integer> colors(Sheet sh, int col, int r0, int r1, boolean fill) {
        Set<Integer> s = new LinkedHashSet<>();
        for (int r = r0; r <= r1; r++) {
            Cell c = sh.get(r, col);
            s.add(fill ? c.bgColor() : c.textColor());
        }
        return new ArrayList<>(s);
    }
}
