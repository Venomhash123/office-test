package com.officelite.app.core;

import static com.officelite.app.core.FormulaEngine.bool;
import static com.officelite.app.core.FormulaEngine.compare;
import static com.officelite.app.core.FormulaEngine.num;
import static com.officelite.app.core.FormulaEngine.str;

import com.officelite.app.core.FormulaEngine.Arr;
import com.officelite.app.core.FormulaEngine.Ctx;
import com.officelite.app.core.FormulaEngine.Err;
import com.officelite.app.core.FormulaEngine.FormulaError;
import com.officelite.app.core.FormulaEngine.Rng;
import com.officelite.app.core.FormulaParser.Node;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Function table and shared helpers; the function groups live in FnMath, FnText and FnArray. */
final class FormulaFunctions {
    private FormulaFunctions() {
    }

    interface Fn {
        Object call(Object[] a, Ctx c, FormulaEngine e);
    }

    interface Lz {
        Object call(Node[] a, Ctx c, FormulaEngine e);
    }

    static final class Spec {
        final int min, max;
        final boolean lift;
        final Fn fn;
        final Lz lazy;

        Spec(int min, int max, boolean lift, Fn fn, Lz lazy) {
            this.min = min;
            this.max = max;
            this.lift = lift;
            this.fn = fn;
            this.lazy = lazy;
        }
    }

    private static final Map<String, Spec> M = new HashMap<>();

    static Spec get(String name) {
        return M.get(name);
    }

    static boolean exists(String name) {
        return M.containsKey(name);
    }

    static java.util.Set<String> names() {
        return M.keySet();
    }

    /** Scalar function: arguments are dereferenced and the function is applied element-wise to arrays. */
    static void s(String name, int min, int max, Fn f) {
        M.put(name, new Spec(min, max, true, f, null));
    }

    /** Raw function: receives references / arrays untouched. */
    static void r(String name, int min, int max, Fn f) {
        M.put(name, new Spec(min, max, false, f, null));
    }

    /** Lazy function: receives the argument expressions. */
    static void z(String name, int min, int max, Lz f) {
        M.put(name, new Spec(min, max, false, null, f));
    }

    static void alias(String alias, String name) {
        M.put(alias, M.get(name));
    }

    static final int MANY = 255;

    static {
        registerCore();
        FnMath.register();
        FnText.register();
        FnArray.register();
    }

    // ---------------- helpers ----------------

    static boolean has(Object[] a, int i) {
        return i < a.length && a[i] != FormulaEngine.MISSING;
    }

    static double nd(Object[] a, int i, double def) {
        return has(a, i) ? num(a[i]) : def;
    }

    static int ni(Object[] a, int i, int def) {
        return has(a, i) ? (int) Math.floor(num(a[i])) : def;
    }

    static String sd(Object[] a, int i, String def) {
        return has(a, i) ? str(a[i]) : def;
    }

    static boolean bd(Object[] a, int i, boolean def) {
        return has(a, i) ? bool(a[i]) : def;
    }

    static FormulaError fe(String code) {
        return new FormulaError(code);
    }

    interface Visit {
        void on(Object v, boolean direct);
    }

    /** Visits every non-blank value in references / arrays; scalars are visited as direct arguments. */
    static void each(FormulaEngine e, Object arg, Visit v) {
        if (arg instanceof Rng) {
            Rng r = (Rng) arg;
            long area = (long) r.rows() * r.cols();
            if (area > 20000) {
                for (Long k : r.sh.snapshotKeys()) {
                    int row = Sheet.rowOf(k), col = Sheet.colOf(k);
                    if (row < r.r0 || row > r.r1 || col < r.c0 || col > r.c1) continue;
                    Object val = e.cellValue(r.sh, row, col);
                    if (val != null) v.on(val, false);
                }
            } else {
                for (int i = r.r0; i <= r.r1; i++) {
                    for (int j = r.c0; j <= r.c1; j++) {
                        Object val = e.cellValue(r.sh, i, j);
                        if (val != null) v.on(val, false);
                    }
                }
            }
        } else if (arg instanceof Arr) {
            for (Object[] row : ((Arr) arg).v) {
                for (Object val : row) {
                    if (val != null) v.on(val, false);
                }
            }
        } else if (arg != FormulaEngine.MISSING) {
            v.on(arg, true);
        }
    }

    /** Numbers of the arguments: references/arrays contribute numbers only, direct arguments are coerced. */
    static List<Double> numbers(FormulaEngine e, Object[] a, int from) {
        final List<Double> out = new ArrayList<>();
        for (int i = from; i < a.length; i++) {
            each(e, a[i], (val, direct) -> {
                if (val instanceof Err) throw fe(((Err) val).code);
                if (direct) {
                    out.add(num(val));
                } else if (val instanceof Double) {
                    out.add((Double) val);
                }
            });
        }
        return out;
    }

    static double[] toDoubles(List<Double> l) {
        double[] d = new double[l.size()];
        for (int i = 0; i < d.length; i++) d[i] = l.get(i);
        return d;
    }

    /** Wildcard pattern (* ? ~) as a case-insensitive regex. */
    static Pattern wildcard(String w, boolean anchoredWhole) {
        StringBuilder rx = new StringBuilder();
        for (int i = 0; i < w.length(); i++) {
            char ch = w.charAt(i);
            if (ch == '~' && i + 1 < w.length()) {
                rx.append(Pattern.quote(String.valueOf(w.charAt(++i))));
            } else if (ch == '*') {
                rx.append(".*");
            } else if (ch == '?') {
                rx.append('.');
            } else {
                rx.append(Pattern.quote(String.valueOf(ch)));
            }
        }
        return Pattern.compile(rx.toString(), Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    }

    static boolean hasWildcard(String s) {
        return s.indexOf('*') >= 0 || s.indexOf('?') >= 0 || s.indexOf('~') >= 0;
    }

    interface Pred {
        boolean test(Object v);
    }

    /** Criteria as used by COUNTIF / SUMIF families. */
    static Pred criteria(Object crit) {
        if (crit instanceof Err) throw fe(((Err) crit).code);
        if (crit instanceof Double) {
            final double d = (Double) crit;
            return v -> v instanceof Double && (Double) v == d;
        }
        if (crit instanceof Boolean) {
            final boolean b = (Boolean) crit;
            return v -> v instanceof Boolean && (Boolean) v == b;
        }
        String s = crit == null ? "" : String.valueOf(crit);
        String op = "=", operand = s;
        for (String o : new String[]{">=", "<=", "<>", ">", "<", "="}) {
            if (s.startsWith(o)) {
                op = o;
                operand = s.substring(o.length());
                break;
            }
        }
        final String fop = op;
        final String fo = operand;
        if (FormulaEngine.NUMERIC_TEXT.matcher(operand.trim()).matches()) {
            final double x = Double.parseDouble(operand.trim());
            return v -> {
                if (!(v instanceof Double)) return fop.equals("<>");
                double y = (Double) v;
                switch (fop) {
                    case ">=": return y >= x;
                    case "<=": return y <= x;
                    case "<>": return y != x;
                    case ">": return y > x;
                    case "<": return y < x;
                    default: return y == x;
                }
            };
        }
        if (fo.isEmpty() && (fop.equals("=") || fop.equals("<>"))) {
            return v -> {
                boolean blank = v == null || (v instanceof String && ((String) v).isEmpty());
                return fop.equals("=") ? blank : !blank;
            };
        }
        final Pattern pat = (fop.equals("=") || fop.equals("<>")) && hasWildcard(fo) ? wildcard(fo, true) : null;
        return v -> {
            if (v instanceof Err) return fop.equals("<>");
            String t = v == null ? null : v instanceof Double ? null : v instanceof Boolean ? str(v) : (String) v;
            switch (fop) {
                case "=":
                    if (t == null) return false;
                    return pat != null ? pat.matcher(t).matches() : t.equalsIgnoreCase(fo);
                case "<>":
                    if (t == null) return true;
                    return pat != null ? !pat.matcher(t).matches() : !t.equalsIgnoreCase(fo);
                default:
                    if (t == null) return false;
                    int cmp = t.compareToIgnoreCase(fo);
                    return fop.equals(">") ? cmp > 0 : fop.equals("<") ? cmp < 0 : fop.equals(">=") ? cmp >= 0
                            : cmp <= 0;
            }
        };
    }

    /** Equality used by lookups: same type only; text ignores case, optional wildcards. */
    static boolean looseEq(Object cell, Object key, Pattern wild) {
        if (cell == null || key == null) return false;
        if (key instanceof Double) return cell instanceof Double && ((Double) cell).doubleValue() == (Double) key;
        if (key instanceof Boolean) return cell instanceof Boolean && cell.equals(key);
        if (key instanceof String && cell instanceof String) {
            if (wild != null) return wild.matcher((String) cell).matches();
            return ((String) cell).equalsIgnoreCase((String) key);
        }
        return false;
    }

    /** Position of key in a vector: mode 0 exact, -1 exact or next smaller, 1 exact or next larger. */
    static int findIn(Object[] vec, Object key, int mode, boolean wildcards, boolean reverse) {
        if (key instanceof Err) throw fe(((Err) key).code);
        if (key == null) key = 0.0;
        Pattern wild = wildcards && key instanceof String && hasWildcard((String) key)
                ? wildcard((String) key, true) : null;
        int best = -1;
        Object bestVal = null;
        int n = vec.length;
        for (int k = 0; k < n; k++) {
            int i = reverse ? n - 1 - k : k;
            Object v = vec[i];
            if (v == null || v instanceof Err) continue;
            if (looseEq(v, key, wild)) return i;
            if (mode == 0) continue;
            if (rankOf(v) != rankOf(key)) continue;
            int cmp = compare(v, key);
            if (mode < 0 && cmp < 0 && (bestVal == null || compare(v, bestVal) > 0)) {
                best = i;
                bestVal = v;
            } else if (mode > 0 && cmp > 0 && (bestVal == null || compare(v, bestVal) < 0)) {
                best = i;
                bestVal = v;
            }
        }
        return best;
    }

    private static int rankOf(Object o) {
        return o instanceof Double ? 0 : o instanceof String ? 1 : 2;
    }

    static Object[] column(Arr a, int col) {
        Object[] o = new Object[a.rows()];
        for (int i = 0; i < o.length; i++) o[i] = a.v[i][col];
        return o;
    }

    static Arr scalarArr(Object v) {
        return new Arr(new Object[][]{{v}});
    }

    // ---------------- logical, information, lookup ----------------

    private static Object softValue(FormulaEngine e, Node n, Ctx c) {
        Object v = e.evalSoft(n, c);
        try {
            return e.deref(v);
        } catch (FormulaError fe) {
            return new Err(fe.getMessage());
        }
    }

    private static void soft(String name, FormulaEngine.F1 f) {
        z(name, 1, 1, (a, c, e) -> e.lift1(softValue(e, a[0], c), f));
    }

    private static void registerCore() {
        // ---- logical ----
        z("IF", 2, 3, (a, c, e) -> {
            Object cv = e.deref(e.eval(a[0], c));
            if (cv instanceof Arr) {
                Object t = e.deref(e.eval(a[1], c));
                Object f = a.length > 2 ? e.deref(e.eval(a[2], c)) : (Object) Boolean.FALSE;
                final Object tt = t == FormulaEngine.MISSING ? (Object) 0.0 : t;
                final Object ff = f == FormulaEngine.MISSING ? (Object) 0.0 : f;
                return e.lift2(cv, e.lift2(tt, ff, (x, y) -> new Object[]{x, y}), (cnd, pair) -> {
                    Object[] p = (Object[]) pair;
                    return bool(cnd) ? p[0] : p[1];
                });
            }
            if (bool(cv)) {
                Object v = e.eval(a[1], c);
                return v == FormulaEngine.MISSING ? (Object) 0.0 : v;
            }
            if (a.length < 3) return false;
            Object v = e.eval(a[2], c);
            return v == FormulaEngine.MISSING ? (Object) 0.0 : v;
        });
        z("IFS", 2, MANY, (a, c, e) -> {
            if (a.length % 2 != 0) throw fe("#VALUE!");
            for (int i = 0; i < a.length; i += 2) {
                if (bool(e.firstValue(e.eval(a[i], c)))) return e.eval(a[i + 1], c);
            }
            throw fe("#N/A");
        });
        z("SWITCH", 3, MANY, (a, c, e) -> {
            Object x = e.firstValue(e.eval(a[0], c));
            int pairs = (a.length - 1) / 2;
            for (int i = 0; i < pairs; i++) {
                Object y = e.firstValue(e.eval(a[1 + 2 * i], c));
                if (x instanceof Err) throw fe(((Err) x).code);
                if (rankOf(x == null ? "" : x) == rankOf(y == null ? "" : y) && compare(x, y) == 0) {
                    return e.eval(a[2 + 2 * i], c);
                }
            }
            if ((a.length - 1) % 2 == 1) return e.eval(a[a.length - 1], c);
            throw fe("#N/A");
        });
        z("IFERROR", 2, 2, (a, c, e) -> errorSwap(a, c, e, false));
        z("IFNA", 2, 2, (a, c, e) -> errorSwap(a, c, e, true));
        z("CHOOSE", 2, MANY, (a, c, e) -> {
            int idx = (int) Math.floor(num(e.firstValue(e.eval(a[0], c))));
            if (idx < 1 || idx >= a.length) throw fe("#VALUE!");
            return e.eval(a[idx], c);
        });
        r("AND", 1, MANY, (a, c, e) -> logicalFold(a, e, 0));
        r("OR", 1, MANY, (a, c, e) -> logicalFold(a, e, 1));
        r("XOR", 1, MANY, (a, c, e) -> logicalFold(a, e, 2));
        s("NOT", 1, 1, (a, c, e) -> !bool(a[0]));
        s("TRUE", 0, 0, (a, c, e) -> true);
        s("FALSE", 0, 0, (a, c, e) -> false);
        s("NA", 0, 0, (a, c, e) -> {
            throw fe("#N/A");
        });

        // ---- information ----
        soft("ISBLANK", x -> x == null);
        soft("ISNUMBER", x -> x instanceof Double);
        soft("ISTEXT", x -> x instanceof String);
        soft("ISNONTEXT", x -> !(x instanceof String));
        soft("ISLOGICAL", x -> x instanceof Boolean);
        soft("ISERROR", x -> x instanceof Err);
        soft("ISERR", x -> x instanceof Err && !((Err) x).code.equals("#N/A"));
        soft("ISNA", x -> x instanceof Err && ((Err) x).code.equals("#N/A"));
        z("ISREF", 1, 1, (a, c, e) -> {
            Object v = e.evalSoft(a[0], c);
            return v instanceof Rng;
        });
        soft("TYPE", x -> x instanceof Double ? 1.0 : x instanceof String ? 2.0 : x instanceof Boolean ? 4.0
                : x instanceof Err ? 16.0 : x instanceof Arr ? 64.0 : 1.0);
        s("ISEVEN", 1, 1, (a, c, e) -> Math.floor(Math.abs(num(a[0]))) % 2 == 0);
        s("ISODD", 1, 1, (a, c, e) -> Math.floor(Math.abs(num(a[0]))) % 2 == 1);
        s("N", 1, 1, (a, c, e) -> a[0] instanceof Double ? a[0] : a[0] instanceof Boolean ? (Object) (bool(a[0]) ? 1.0 : 0.0)
                : (Object) 0.0);
        s("T", 1, 1, (a, c, e) -> a[0] instanceof String ? a[0] : "");
        r("ISFORMULA", 1, 1, (a, c, e) -> {
            if (!(a[0] instanceof Rng)) throw fe("#VALUE!");
            Rng r = (Rng) a[0];
            Cell cell = r.sh.getIfPresent(r.r0, r.c0);
            return cell != null && cell.isFormula();
        });
        r("FORMULATEXT", 1, 1, (a, c, e) -> {
            if (!(a[0] instanceof Rng)) throw fe("#N/A");
            Rng r = (Rng) a[0];
            Cell cell = r.sh.getIfPresent(r.r0, r.c0);
            if (cell == null || !cell.isFormula()) throw fe("#N/A");
            return cell.rawContent;
        });
        r("SHEET", 0, 1, (a, c, e) -> {
            Sheet sh = a.length > 0 && a[0] instanceof Rng ? ((Rng) a[0]).sh : c.sheet;
            return (double) (e.wb.sheets.indexOf(sh) + 1);
        });
        r("SHEETS", 0, 1, (a, c, e) -> (double) e.wb.sheets.size());

        // ---- reference helpers ----
        r("ROW", 0, 1, (a, c, e) -> {
            if (a.length == 0) return (double) (c.row + 1);
            if (!(a[0] instanceof Rng)) throw fe("#VALUE!");
            Rng r = (Rng) a[0];
            if (r.rows() == 1) return (double) (r.r0 + 1);
            Object[][] o = new Object[r.rows()][1];
            for (int i = 0; i < o.length; i++) o[i][0] = (double) (r.r0 + i + 1);
            return new Arr(o);
        });
        r("COLUMN", 0, 1, (a, c, e) -> {
            if (a.length == 0) return (double) (c.col + 1);
            if (!(a[0] instanceof Rng)) throw fe("#VALUE!");
            Rng r = (Rng) a[0];
            if (r.cols() == 1) return (double) (r.c0 + 1);
            Object[][] o = new Object[1][r.cols()];
            for (int j = 0; j < o[0].length; j++) o[0][j] = (double) (r.c0 + j + 1);
            return new Arr(o);
        });
        r("ROWS", 1, 1, (a, c, e) -> (double) (a[0] instanceof Rng ? ((Rng) a[0]).rows() : e.toArr(a[0]).rows()));
        r("COLUMNS", 1, 1, (a, c, e) -> (double) (a[0] instanceof Rng ? ((Rng) a[0]).cols() : e.toArr(a[0]).cols()));
        s("ADDRESS", 2, 5, (a, c, e) -> {
            int row = (int) num(a[0]), col = (int) num(a[1]);
            int abs = ni(a, 2, 1);
            boolean a1 = bd(a, 3, true);
            if (row < 1 || col < 1) throw fe("#VALUE!");
            String ref;
            if (a1) {
                ref = ((abs == 1 || abs == 3) ? "$" : "") + Sheet.colToLetters(col - 1)
                        + ((abs == 1 || abs == 2) ? "$" : "") + row;
            } else {
                ref = "R" + ((abs == 1 || abs == 2) ? String.valueOf(row) : "[" + row + "]")
                        + "C" + ((abs == 1 || abs == 3) ? String.valueOf(col) : "[" + col + "]");
            }
            if (has(a, 4)) {
                String sh = str(a[4]);
                return (sh.matches("[A-Za-z0-9_]+") ? sh : "'" + sh.replace("'", "''") + "'") + "!" + ref;
            }
            return ref;
        });
        r("INDIRECT", 1, 2, (a, c, e) -> {
            String t = str(e.firstValue(a[0])).trim();
            boolean a1 = !has(a, 1) || bool(e.firstValue(a[1]));
            if (!a1) t = r1c1ToA1(t, c.row, c.col);
            Node n;
            try {
                n = FormulaParser.parseClean(t);
            } catch (RuntimeException ex) {
                throw fe("#REF!");
            }
            if (n instanceof FormulaParser.Ref || n instanceof FormulaParser.Name || n instanceof FormulaParser.RangeOp) {
                try {
                    return e.eval(n, new Ctx(c.sheet, c.row, c.col, null));
                } catch (FormulaError fe) {
                    throw fe("#REF!");
                }
            }
            throw fe("#REF!");
        });
        r("OFFSET", 3, 5, (a, c, e) -> {
            if (!(a[0] instanceof Rng)) throw fe("#VALUE!");
            Rng r = (Rng) a[0];
            int dr = (int) Math.floor(num(e.firstValue(a[1]))), dc = (int) Math.floor(num(e.firstValue(a[2])));
            int h = has(a, 3) ? (int) Math.floor(num(e.firstValue(a[3]))) : r.rows();
            int w = has(a, 4) ? (int) Math.floor(num(e.firstValue(a[4]))) : r.cols();
            if (h < 1 || w < 1) throw fe("#REF!");
            int r0 = r.r0 + dr, c0 = r.c0 + dc;
            if (r0 < 0 || c0 < 0) throw fe("#REF!");
            return e.makeRange(r.sh, r0, c0, r0 + h - 1, c0 + w - 1);
        });

        // ---- lookups ----
        r("VLOOKUP", 3, 4, (a, c, e) -> vhLookup(a, c, e, true));
        r("HLOOKUP", 3, 4, (a, c, e) -> vhLookup(a, c, e, false));
        r("LOOKUP", 2, 3, (a, c, e) -> {
            Object key = e.firstValue(a[0]);
            Arr look = e.toArr(a[1]);
            Object[] vec = look.rows() >= look.cols() ? column(look, 0) : look.v[0];
            int idx = findIn(vec, key, -1, false, false);
            if (idx < 0) throw fe("#N/A");
            if (a.length > 2) {
                Arr res = e.toArr(a[2]);
                Object[] rv = res.rows() >= res.cols() ? column(res, 0) : res.v[0];
                if (idx >= rv.length) throw fe("#N/A");
                return rv[idx];
            }
            if (look.cols() > look.rows() && look.rows() > 1) return look.v[look.rows() - 1][idx];
            return look.rows() >= look.cols() ? (look.cols() > 1 ? look.v[idx][look.cols() - 1] : vec[idx]) : vec[idx];
        });
        r("MATCH", 2, 3, (a, c, e) -> {
            Object key = e.firstValue(a[0]);
            Object[] vec = vector(e, a[1]);
            int type = (int) Math.signum(nd(a, 2, 1));
            int idx;
            if (type == 0) idx = findIn(vec, key, 0, true, false);
            else idx = findIn(vec, key, type > 0 ? -1 : 1, false, false);
            if (idx < 0) throw fe("#N/A");
            return (double) (idx + 1);
        });
        r("XMATCH", 2, 4, (a, c, e) -> {
            Object key = e.firstValue(a[0]);
            Object[] vec = vector(e, a[1]);
            int mode = ni(a, 2, 0);
            int search = ni(a, 3, 1);
            int idx = findIn(vec, key, mode == 2 ? 0 : mode, mode == 2, search < 0);
            if (idx < 0) throw fe("#N/A");
            return (double) (idx + 1);
        });
        r("XLOOKUP", 3, 6, (a, c, e) -> {
            Object key = e.deref(a[0]);
            if (key instanceof Arr) {
                Arr ka = (Arr) key;
                Object[][] out = new Object[ka.rows()][ka.cols()];
                for (int i = 0; i < ka.rows(); i++) {
                    for (int j = 0; j < ka.cols(); j++) {
                        Object[] args = a.clone();
                        args[0] = ka.v[i][j];
                        try {
                            out[i][j] = e.firstValue(xlookup(args, e));
                        } catch (FormulaError ex) {
                            out[i][j] = new Err(ex.getMessage());
                        }
                    }
                }
                return new Arr(out);
            }
            return xlookup(a, e);
        });
        r("INDEX", 2, 4, (a, c, e) -> index(a, e));
    }

    private static Object[] vector(FormulaEngine e, Object o) {
        Arr arr = e.toArr(o);
        if (arr.cols() == 1) return column(arr, 0);
        if (arr.rows() == 1) return arr.v[0];
        throw fe("#N/A");
    }

    private static Object xlookup(Object[] a, FormulaEngine e) {
        Object key = e.firstValue(a[0]);
        Arr look = e.toArr(a[1]);
        Arr ret = e.toArr(a[2]);
        boolean vertical = look.cols() == 1;
        if (!vertical && look.rows() != 1) throw fe("#VALUE!");
        Object[] vec = vertical ? column(look, 0) : look.v[0];
        int mode = ni(a, 4, 0);
        int search = ni(a, 5, 1);
        int idx = findIn(vec, key, mode == 2 ? 0 : mode, mode == 2, search < 0);
        if (idx < 0) {
            if (has(a, 3)) return a[3];
            throw fe("#N/A");
        }
        if (vertical) {
            if (ret.rows() != vec.length) throw fe("#VALUE!");
            return ret.cols() == 1 ? ret.v[idx][0] : new Arr(new Object[][]{ret.v[idx].clone()});
        }
        if (ret.cols() != vec.length) throw fe("#VALUE!");
        if (ret.rows() == 1) return ret.v[0][idx];
        Object[][] o = new Object[ret.rows()][1];
        for (int i = 0; i < o.length; i++) o[i][0] = ret.v[i][idx];
        return new Arr(o);
    }

    private static Object vhLookup(Object[] a, Ctx c, FormulaEngine e, boolean vertical) {
        Object key = e.firstValue(a[0]);
        Arr t = e.toArr(a[1]);
        int idxArg = (int) Math.floor(num(e.firstValue(a[2])));
        boolean approx = !has(a, 3) || bool(e.firstValue(a[3]));
        int limit = vertical ? t.cols() : t.rows();
        if (idxArg < 1) throw fe("#VALUE!");
        if (idxArg > limit) throw fe("#REF!");
        Object[] first = vertical ? column(t, 0) : t.v[0];
        int pos = findIn(first, key, approx ? -1 : 0, !approx, false);
        if (pos < 0) throw fe("#N/A");
        return vertical ? t.v[pos][idxArg - 1] : t.v[idxArg - 1][pos];
    }

    private static Object index(Object[] a, FormulaEngine e) {
        Object src = a[0];
        int rows, cols;
        if (src instanceof Rng) {
            rows = ((Rng) src).rows();
            cols = ((Rng) src).cols();
        } else {
            Arr ar = e.toArr(src);
            src = ar;
            rows = ar.rows();
            cols = ar.cols();
        }
        int ri = has(a, 1) ? (int) Math.floor(num(e.firstValue(a[1]))) : 0;
        int ci = has(a, 2) ? (int) Math.floor(num(e.firstValue(a[2]))) : 0;
        boolean colGiven = has(a, 2);
        if (!colGiven && rows == 1 && cols > 1) { // one-row array: the single index picks a column
            ci = ri;
            ri = 0;
            if (ci == 0) ri = 0;
        }
        if (ri < 0 || ci < 0 || ri > rows || ci > cols) throw fe("#REF!");
        int r0 = ri == 0 ? 0 : ri - 1, r1 = ri == 0 ? rows - 1 : ri - 1;
        int c0 = ci == 0 ? 0 : ci - 1, c1 = ci == 0 ? cols - 1 : ci - 1;
        if (src instanceof Rng) {
            Rng r = (Rng) src;
            return new Rng(r.sh, r.r0 + r0, r.c0 + c0, r.r0 + r1, r.c0 + c1);
        }
        Arr ar = (Arr) src;
        Object[][] o = new Object[r1 - r0 + 1][c1 - c0 + 1];
        for (int i = r0; i <= r1; i++) {
            for (int j = c0; j <= c1; j++) o[i - r0][j - c0] = ar.v[i][j];
        }
        return o.length == 1 && o[0].length == 1 ? o[0][0] : new Arr(o);
    }

    private static Object errorSwap(Node[] a, Ctx c, FormulaEngine e, boolean onlyNA) {
        Object v;
        try {
            v = e.eval(a[0], c);
            v = e.deref(v);
        } catch (FormulaError ex) {
            v = new Err(ex.getMessage());
        }
        final boolean na = onlyNA;
        if (v instanceof Arr) {
            Arr ar = (Arr) v;
            Object alt = null;
            boolean needAlt = false;
            for (Object[] row : ar.v) {
                for (Object o : row) {
                    if (o instanceof Err && (!na || ((Err) o).code.equals("#N/A"))) needAlt = true;
                }
            }
            if (needAlt) alt = e.deref(e.eval(a[1], c));
            final Object altf = alt;
            return e.lift1(v, x -> (x instanceof Err && (!na || ((Err) x).code.equals("#N/A"))) ? altf : x);
        }
        if (v instanceof Err && (!na || ((Err) v).code.equals("#N/A"))) return e.eval(a[1], c);
        return v;
    }

    private static Object logicalFold(Object[] a, FormulaEngine e, final int kind) {
        final boolean[] state = {kind == 0, false};
        final boolean[] any = {false};
        for (Object arg : a) {
            each(e, arg, (v, direct) -> {
                boolean b;
                if (v instanceof Err) throw fe(((Err) v).code);
                if (direct) b = bool(v);
                else if (v instanceof Boolean) b = (Boolean) v;
                else if (v instanceof Double) b = (Double) v != 0;
                else return;
                any[0] = true;
                if (kind == 0) state[0] = state[0] && b;
                else if (kind == 1) state[1] = state[1] || b;
                else state[1] ^= b;
            });
        }
        if (!any[0]) throw fe("#VALUE!");
        return kind == 0 ? state[0] : state[1];
    }

    private static String r1c1ToA1(String t, int row, int col) {
        java.util.regex.Matcher m = Pattern.compile("(?i)R(\\[-?\\d+\\]|\\d+)?C(\\[-?\\d+\\]|\\d+)?").matcher(t);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String rp = m.group(1), cp = m.group(2);
            int r = rp == null ? row : rp.startsWith("[") ? row + Integer.parseInt(rp.substring(1, rp.length() - 1))
                    : Integer.parseInt(rp) - 1;
            int cc = cp == null ? col : cp.startsWith("[") ? col + Integer.parseInt(cp.substring(1, cp.length() - 1))
                    : Integer.parseInt(cp) - 1;
            if (r < 0 || cc < 0) throw fe("#REF!");
            m.appendReplacement(sb, Sheet.colToLetters(cc) + (r + 1));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    static String upper(String s) {
        return s.toUpperCase(Locale.ROOT);
    }
}
