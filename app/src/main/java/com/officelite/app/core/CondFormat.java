package com.officelite.app.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Evaluates a sheet's conditional-formatting rules for one cell. */
public final class CondFormat {
    private CondFormat() {
    }

    /** What the rules do to one cell. */
    public static final class Result {
        /** Merged format of the matching highlight rules (first rule wins per property); null if none. */
        public Cell style;
        public boolean hasBar;
        public double barFrac;
        public int barColor;
        public boolean barShowValue = true;
        /** Colour-scale fill (0 = none). */
        public int scaleColor;
        public int iconSet = -1, iconIndex;
        public boolean iconShowValue = true;
    }

    private static final class Stats {
        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY, sum, mid;
        int count;
        double[] sorted = new double[0];
        double topThreshold, bottomThreshold;
        Map<String, Integer> counts;
    }

    private static final FormulaEngine ENGINE = new FormulaEngine();
    private static final Map<Sheet, Map<String, Stats>> CACHE = new java.util.WeakHashMap<>();
    private static final Map<Sheet, Integer> CACHE_VERSION = new java.util.WeakHashMap<>();

    public static boolean hasRules(Sheet s) {
        return !s.condRules.isEmpty();
    }

    // ---------------- statistics ----------------

    private static Stats stats(Sheet s, CondRule rule) {
        Integer ver = CACHE_VERSION.get(s);
        if (ver == null || ver != s.version()) {
            CACHE.remove(s);
            CACHE_VERSION.put(s, s.version());
        }
        Map<String, Stats> m = CACHE.get(s);
        if (m == null) {
            m = new HashMap<>();
            CACHE.put(s, m);
        }
        String k = rule.key();
        Stats st = m.get(k);
        if (st == null) {
            st = compute(s, rule);
            m.put(k, st);
        }
        return st;
    }

    private static Stats compute(Sheet s, CondRule rule) {
        Stats st = new Stats();
        List<Double> vals = new ArrayList<>();
        boolean dup = rule.type == CondRule.Type.DUPLICATE || rule.type == CondRule.Type.UNIQUE;
        if (dup) st.counts = new HashMap<>();
        for (Long key : s.snapshotKeys()) {
            int r = Sheet.rowOf(key), c = Sheet.colOf(key);
            if (!rule.contains(r, c)) continue;
            Cell cell = s.getIfPresent(r, c);
            if (cell == null || cell.isEmpty()) continue;
            if (dup) {
                String dk = dupKey(cell);
                Integer cur = st.counts.get(dk);
                st.counts.put(dk, cur == null ? 1 : cur + 1);
            }
            if (cell.isNumeric && cell.error == null) {
                double v = cell.computedNumber;
                vals.add(v);
                st.sum += v;
                st.count++;
                if (v < st.min) st.min = v;
                if (v > st.max) st.max = v;
            }
        }
        if (st.count > 0) {
            double[] arr = new double[vals.size()];
            for (int i = 0; i < arr.length; i++) arr[i] = vals.get(i);
            Arrays.sort(arr);
            st.sorted = arr;
            st.mid = arr.length % 2 == 1 ? arr[arr.length / 2] : (arr[arr.length / 2 - 1] + arr[arr.length / 2]) / 2;
            if (rule.type == CondRule.Type.TOP || rule.type == CondRule.Type.BOTTOM) {
                int n = rule.percent ? (int) Math.max(1, Math.floor(arr.length * rule.n / 100.0)) : rule.n;
                n = Math.max(1, Math.min(arr.length, n));
                st.topThreshold = arr[arr.length - n];
                st.bottomThreshold = arr[n - 1];
            }
        }
        return st;
    }

    private static String dupKey(Cell c) {
        if (c.isNumeric && c.error == null) return "n:" + c.computedNumber;
        return "s:" + c.computedText.toLowerCase(Locale.ROOT);
    }

    // ---------------- operands ----------------

    private static Object operand(Workbook wb, Sheet s, String v) {
        if (v == null) return "";
        String t = v.trim();
        if (t.startsWith("=")) {
            try {
                return ENGINE.evaluate(wb, s, t.substring(1));
            } catch (RuntimeException e) {
                return "";
            }
        }
        if (FormulaEngine.NUMERIC_TEXT.matcher(t).matches()) return Double.parseDouble(t);
        if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) return t.substring(1, t.length() - 1);
        return t;
    }

    private static boolean cellIs(CondRule rule, Cell cell, Object a, Object b) {
        if (cell.error != null) return false;
        Object val = cell.isNumeric ? (Object) cell.computedNumber : cell.computedText;
        switch (rule.op) {
            case BETWEEN:
                return cmp(val, a) >= 0 && cmp(val, b) <= 0;
            case NOT_BETWEEN:
                return cmp(val, a) < 0 || cmp(val, b) > 0;
            case GT: return cmp(val, a) > 0;
            case LT: return cmp(val, a) < 0;
            case GE: return cmp(val, a) >= 0;
            case LE: return cmp(val, a) <= 0;
            case EQ: return cmp(val, a) == 0;
            default: return cmp(val, a) != 0;
        }
    }

    /** Numbers compare numerically and sort before text; text compares case-insensitively. */
    private static int cmp(Object x, Object y) {
        boolean nx = x instanceof Double, ny = y instanceof Double;
        if (nx && ny) return Double.compare((Double) x, (Double) y);
        if (nx) return -1;
        if (ny) return 1;
        return String.valueOf(x).compareToIgnoreCase(String.valueOf(y));
    }

    // ---------------- evaluation ----------------

    /** Returns null when no rule affects the cell. */
    public static Result evaluate(Workbook wb, Sheet s, int r, int c) {
        if (s.condRules.isEmpty()) return null;
        Result res = null;
        Cell cell = null;
        boolean cellLoaded = false;
        for (CondRule rule : s.condRules) {
            if (!rule.contains(r, c)) continue;
            if (!cellLoaded) {
                cell = s.getIfPresent(r, c);
                cellLoaded = true;
            }
            if (cell == null) {
                // empty cells only matter to BLANKS / FORMULA rules
                if (rule.type != CondRule.Type.BLANKS && rule.type != CondRule.Type.FORMULA) continue;
                cell = new Cell();
            }
            boolean matched = false;
            switch (rule.type) {
                case DATA_BAR:
                    if (!cell.isNumeric || cell.error != null || cell.isEmpty()) continue;
                    if (res == null) res = new Result();
                    if (!res.hasBar) {
                        Stats st = stats(s, rule);
                        double lo = Math.min(0, st.min), span = st.max - lo;
                        res.hasBar = true;
                        res.barColor = rule.barColor;
                        res.barShowValue = rule.showValue;
                        res.barFrac = span <= 0 ? 1 : Math.max(0.02, (cell.computedNumber - lo) / span);
                    }
                    continue;
                case COLOR_SCALE:
                    if (!cell.isNumeric || cell.error != null || cell.isEmpty()) continue;
                    if (res == null) res = new Result();
                    if (res.scaleColor == 0) res.scaleColor = scaleColor(stats(s, rule), rule, cell.computedNumber);
                    continue;
                case ICON_SET:
                    if (!cell.isNumeric || cell.error != null || cell.isEmpty()) continue;
                    if (res == null) res = new Result();
                    if (res.iconSet < 0) {
                        res.iconSet = Math.max(0, Math.min(CondRule.ICON_COUNT.length - 1, rule.iconSet));
                        res.iconShowValue = rule.showValue;
                        res.iconIndex = iconIndex(stats(s, rule), rule, cell.computedNumber);
                    }
                    continue;
                default:
                    matched = matches(wb, s, rule, cell, r, c);
            }
            if (!matched) continue;
            if (res == null) res = new Result();
            merge(res, rule.fmt);
            if (rule.stopIfTrue) break;
        }
        return res;
    }

    private static boolean matches(Workbook wb, Sheet s, CondRule rule, Cell cell, int r, int c) {
        switch (rule.type) {
            case CELL_IS:
                if (cell.isEmpty()) return false;
                return cellIs(rule, cell, operand(wb, s, rule.v1), operand(wb, s, rule.v2));
            case TEXT: {
                if (cell.isEmpty()) return false;
                String t = cell.computedText.toLowerCase(Locale.ROOT);
                Object o = operand(wb, s, rule.v1);
                String q = (o instanceof Double ? FormulaEngine.general((Double) o) : String.valueOf(o))
                        .toLowerCase(Locale.ROOT);
                switch (rule.textOp) {
                    case CONTAINS: return t.contains(q);
                    case NOT_CONTAINS: return !t.contains(q);
                    case BEGINS: return t.startsWith(q);
                    default: return t.endsWith(q);
                }
            }
            case DUPLICATE:
            case UNIQUE: {
                if (cell.isEmpty()) return false;
                Stats st = stats(s, rule);
                Integer n = st.counts.get(dupKey(cell));
                boolean dup = n != null && n > 1;
                return rule.type == CondRule.Type.DUPLICATE ? dup : !dup;
            }
            case TOP:
                if (!cell.isNumeric || cell.error != null || cell.isEmpty()) return false;
                return cell.computedNumber >= stats(s, rule).topThreshold && stats(s, rule).count > 0;
            case BOTTOM:
                if (!cell.isNumeric || cell.error != null || cell.isEmpty()) return false;
                return cell.computedNumber <= stats(s, rule).bottomThreshold && stats(s, rule).count > 0;
            case ABOVE_AVG:
            case BELOW_AVG: {
                if (!cell.isNumeric || cell.error != null || cell.isEmpty()) return false;
                Stats st = stats(s, rule);
                if (st.count == 0) return false;
                double avg = st.sum / st.count;
                return rule.type == CondRule.Type.ABOVE_AVG ? cell.computedNumber > avg : cell.computedNumber < avg;
            }
            case BLANKS:
                return cell.isEmpty();
            case NON_BLANKS:
                return !cell.isEmpty();
            case ERRORS:
                return cell.error != null;
            case FORMULA: {
                int[] base = rule.ranges.isEmpty() ? new int[]{0, 0, 0, 0} : rule.ranges.get(0);
                String f = rule.v1.trim();
                if (f.startsWith("=")) f = f.substring(1);
                f = FormulaShifter.shift(f, r - base[0], c - base[1]);
                try {
                    Object o = ENGINE.evaluate(wb, s, f);
                    if (o instanceof Boolean) return (Boolean) o;
                    if (o instanceof Double) return (Double) o != 0;
                    return o instanceof String && "TRUE".equalsIgnoreCase((String) o);
                } catch (RuntimeException e) {
                    return false;
                }
            }
            default:
                return false;
        }
    }

    private static void merge(Result res, Cell f) {
        if (res.style == null) res.style = new Cell();
        Cell t = res.style;
        if (t.bgColor() == 0) t.bgColor(f.bgColor());
        if (t.textColor() == 0) t.textColor(f.textColor());
        t.bold(t.bold() | (f.bold()));
        t.italic(t.italic() | (f.italic()));
        t.underline(t.underline() | (f.underline()));
        t.strike(t.strike() | (f.strike()));
        for (int i = 0; i < 4; i++) {
            if (t.sideStyle(i) == 0 && f.sideStyle(i) != 0) t.setSide(i, f.sideStyle(i), f.sideColor(i));
        }
    }

    private static int lerp(int a, int b, double t) {
        int r = (int) Math.round(((a >> 16) & 255) + (((b >> 16) & 255) - ((a >> 16) & 255)) * t);
        int g = (int) Math.round(((a >> 8) & 255) + (((b >> 8) & 255) - ((a >> 8) & 255)) * t);
        int bl = (int) Math.round((a & 255) + ((b & 255) - (a & 255)) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    private static int scaleColor(Stats st, CondRule rule, double v) {
        if (st.count == 0) return 0;
        if (rule.scale.length == 3) {
            double mid = st.mid;
            if (v <= mid) {
                double span = mid - st.min;
                return lerp(rule.scale[0], rule.scale[1], span <= 0 ? 1 : (v - st.min) / span);
            }
            double span = st.max - mid;
            return lerp(rule.scale[1], rule.scale[2], span <= 0 ? 1 : (v - mid) / span);
        }
        double span = st.max - st.min;
        return lerp(rule.scale[0], rule.scale[1], span <= 0 ? 1 : (v - st.min) / span);
    }

    private static int iconIndex(Stats st, CondRule rule, double v) {
        int count = CondRule.ICON_COUNT[Math.max(0, Math.min(CondRule.ICON_COUNT.length - 1, rule.iconSet))];
        double span = st.max - st.min;
        double pos = rule.iconNum ? v : (span <= 0 ? 100 : (v - st.min) / span * 100.0);
        int idx = 0;
        for (int i = 0; i < count - 1 && i < rule.iconThr.length; i++) {
            if (pos >= rule.iconThr[i] - 1e-9) idx = i + 1;
        }
        return rule.iconReverse ? count - 1 - idx : idx;
    }
}
