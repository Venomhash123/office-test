package com.officelite.app.core;

import static com.officelite.app.core.FormulaFunctions.*;
import static com.officelite.app.core.FormulaEngine.bool;
import static com.officelite.app.core.FormulaEngine.compare;
import static com.officelite.app.core.FormulaEngine.num;
import static com.officelite.app.core.FormulaEngine.str;

import com.officelite.app.core.FormulaEngine.Arr;
import com.officelite.app.core.FormulaEngine.Ctx;
import com.officelite.app.core.FormulaEngine.Env;
import com.officelite.app.core.FormulaEngine.Err;
import com.officelite.app.core.FormulaEngine.Lam;
import com.officelite.app.core.FormulaParser.Node;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

/** Dynamic-array functions plus LET and LAMBDA. */
final class FnArray {
    private FnArray() {
    }

    private static final Random RND = new Random();

    private static Object[][] grid(int rows, int cols) {
        return new Object[rows][cols];
    }

    private static Object unwrap(Object[][] o) {
        if (o.length == 0 || o[0].length == 0) throw fe("#CALC!");
        return o.length == 1 && o[0].length == 1 ? o[0][0] : new Arr(o);
    }

    private static Object[] row(Arr a, int i) {
        return a.v[i].clone();
    }

    private static boolean truthy(Object o) {
        if (o instanceof Err) throw fe(((Err) o).code);
        return o instanceof Boolean ? (Boolean) o : o instanceof Double && (Double) o != 0;
    }

    private static String key(Object[] r) {
        StringBuilder b = new StringBuilder();
        for (Object o : r) {
            b.append(o == null ? "n:" : o instanceof Double ? "d:" + o : o instanceof Boolean ? "b:" + o
                    : "s:" + String.valueOf(o).toLowerCase(Locale.ROOT)).append('\u0001');
        }
        return b.toString();
    }

    private static Arr lamArr(Object o, FormulaEngine e) {
        return e.toArr(e.deref(o));
    }

    static void register() {
        // ---- LET / LAMBDA ----
        z("LET", 3, MANY, (a, c, e) -> {
            if (a.length % 2 == 0) throw fe("#VALUE!");
            Env env = c.env;
            for (int i = 0; i + 1 < a.length; i += 2) {
                if (!(a[i] instanceof FormulaParser.Name)) throw fe("#NAME?");
                String nm = ((FormulaParser.Name) a[i]).name.toUpperCase(Locale.ROOT);
                Object v = e.eval(a[i + 1], c.with(env));
                env = new Env(nm, v, env);
            }
            return e.eval(a[a.length - 1], c.with(env));
        });
        z("LAMBDA", 1, MANY, (a, c, e) -> {
            String[] ps = new String[a.length - 1];
            for (int i = 0; i < ps.length; i++) {
                if (!(a[i] instanceof FormulaParser.Name)) throw fe("#VALUE!");
                ps[i] = ((FormulaParser.Name) a[i]).name.toUpperCase(Locale.ROOT);
            }
            return new Lam(ps, a[a.length - 1], c.env);
        });

        // ---- constructors ----
        r("SEQUENCE", 1, 4, (a, c, e) -> {
            int rows = (int) num(e.firstValue(a[0]));
            int cols = has(a, 1) ? (int) num(e.firstValue(a[1])) : 1;
            double start = has(a, 2) ? num(e.firstValue(a[2])) : 1;
            double step = has(a, 3) ? num(e.firstValue(a[3])) : 1;
            if (rows < 1 || cols < 1) throw fe("#CALC!");
            if ((long) rows * cols > 1_000_000) throw fe("#NUM!");
            Object[][] o = grid(rows, cols);
            for (int i = 0; i < rows; i++)
                for (int j = 0; j < cols; j++) o[i][j] = start + step * (i * cols + j);
            return unwrap(o);
        });
        r("RANDARRAY", 0, 5, (a, c, e) -> {
            int rows = has(a, 0) ? (int) num(e.firstValue(a[0])) : 1;
            int cols = has(a, 1) ? (int) num(e.firstValue(a[1])) : 1;
            double lo = has(a, 2) ? num(e.firstValue(a[2])) : 0, hi = has(a, 3) ? num(e.firstValue(a[3])) : 1;
            boolean whole = has(a, 4) && bool(e.firstValue(a[4]));
            if (rows < 1 || cols < 1 || (long) rows * cols > 1_000_000) throw fe("#CALC!");
            Object[][] o = grid(rows, cols);
            for (int i = 0; i < rows; i++)
                for (int j = 0; j < cols; j++) {
                    double v = lo + RND.nextDouble() * (hi - lo);
                    o[i][j] = whole ? Math.floor(lo + RND.nextDouble() * (hi - lo + 1)) : v;
                }
            return unwrap(o);
        });
        r("TRANSPOSE", 1, 1, (a, c, e) -> {
            Arr x = e.toArr(a[0]);
            Object[][] o = grid(x.cols(), x.rows());
            for (int i = 0; i < x.rows(); i++)
                for (int j = 0; j < x.cols(); j++) o[j][i] = x.v[i][j];
            return unwrap(o);
        });

        // ---- filtering / ordering ----
        r("FILTER", 2, 3, (a, c, e) -> {
            Arr x = e.toArr(a[0]), inc = e.toArr(a[1]);
            boolean byRow = inc.cols() == 1 && inc.rows() == x.rows();
            boolean byCol = !byRow && inc.rows() == 1 && inc.cols() == x.cols();
            if (!byRow && !byCol) throw fe("#VALUE!");
            List<Integer> keep = new ArrayList<>();
            int n = byRow ? x.rows() : x.cols();
            for (int k = 0; k < n; k++) if (truthy(byRow ? inc.v[k][0] : inc.v[0][k])) keep.add(k);
            if (keep.isEmpty()) {
                if (has(a, 2)) return a[2];
                throw fe("#CALC!");
            }
            Object[][] o = byRow ? grid(keep.size(), x.cols()) : grid(x.rows(), keep.size());
            for (int k = 0; k < keep.size(); k++) {
                if (byRow) o[k] = row(x, keep.get(k));
                else for (int i = 0; i < x.rows(); i++) o[i][k] = x.v[i][keep.get(k)];
            }
            return unwrap(o);
        });
        r("SORT", 1, 4, (a, c, e) -> {
            Arr x = e.toArr(a[0]);
            int idx = has(a, 1) ? (int) num(e.firstValue(a[1])) : 1;
            int ord = has(a, 2) ? (int) num(e.firstValue(a[2])) : 1;
            boolean byCol = has(a, 3) && bool(e.firstValue(a[3]));
            if (ord != 1 && ord != -1) throw fe("#VALUE!");
            if (byCol) x = transpose(x);
            if (idx < 1 || idx > x.cols()) throw fe("#VALUE!");
            final int col = idx - 1;
            final int sg = ord;
            List<Object[]> rows = new ArrayList<>();
            for (int i = 0; i < x.rows(); i++) rows.add(row(x, i));
            Collections.sort(rows, (p, q) -> sg * cmp(p[col], q[col]));
            Arr res = new Arr(rows.toArray(new Object[0][]));
            return unwrap((byCol ? transpose(res) : res).v);
        });
        r("SORTBY", 2, MANY, (a, c, e) -> {
            final Arr x = e.toArr(a[0]);
            final List<Arr> keys = new ArrayList<>();
            final List<Integer> ords = new ArrayList<>();
            for (int i = 1; i < a.length; i += 2) {
                Arr k = e.toArr(a[i]);
                if (k.rows() != x.rows() || k.cols() != 1) throw fe("#VALUE!");
                keys.add(k);
                ords.add(i + 1 < a.length ? (int) num(e.firstValue(a[i + 1])) : 1);
            }
            Integer[] order = new Integer[x.rows()];
            for (int i = 0; i < order.length; i++) order[i] = i;
            Arrays.sort(order, (p, q) -> {
                for (int k = 0; k < keys.size(); k++) {
                    int d = ords.get(k) * cmp(keys.get(k).v[p][0], keys.get(k).v[q][0]);
                    if (d != 0) return d;
                }
                return 0;
            });
            Object[][] o = grid(x.rows(), x.cols());
            for (int i = 0; i < order.length; i++) o[i] = row(x, order[i]);
            return unwrap(o);
        });
        r("UNIQUE", 1, 3, (a, c, e) -> {
            Arr x = e.toArr(a[0]);
            boolean byCol = has(a, 1) && bool(e.firstValue(a[1]));
            boolean once = has(a, 2) && bool(e.firstValue(a[2]));
            if (byCol) x = transpose(x);
            List<Object[]> rows = new ArrayList<>();
            List<String> keys = new ArrayList<>();
            List<Integer> counts = new ArrayList<>();
            for (int i = 0; i < x.rows(); i++) {
                String k = key(x.v[i]);
                int at = keys.indexOf(k);
                if (at < 0) {
                    keys.add(k);
                    rows.add(row(x, i));
                    counts.add(1);
                } else {
                    counts.set(at, counts.get(at) + 1);
                }
            }
            List<Object[]> out = new ArrayList<>();
            for (int i = 0; i < rows.size(); i++) if (!once || counts.get(i) == 1) out.add(rows.get(i));
            if (out.isEmpty()) throw fe("#CALC!");
            Arr res = new Arr(out.toArray(new Object[0][]));
            return unwrap((byCol ? transpose(res) : res).v);
        });

        // ---- stacking / shaping ----
        r("VSTACK", 1, MANY, (a, c, e) -> {
            int cols = 0, rows = 0;
            List<Arr> l = new ArrayList<>();
            for (Object o : a) {
                Arr x = e.toArr(o);
                l.add(x);
                cols = Math.max(cols, x.cols());
                rows += x.rows();
            }
            Object[][] out = grid(rows, cols);
            int r = 0;
            for (Arr x : l) for (int i = 0; i < x.rows(); i++, r++)
                for (int j = 0; j < cols; j++) out[r][j] = j < x.cols() ? x.v[i][j] : new Err("#N/A");
            return unwrap(out);
        });
        r("HSTACK", 1, MANY, (a, c, e) -> {
            int cols = 0, rows = 0;
            List<Arr> l = new ArrayList<>();
            for (Object o : a) {
                Arr x = e.toArr(o);
                l.add(x);
                rows = Math.max(rows, x.rows());
                cols += x.cols();
            }
            Object[][] out = grid(rows, cols);
            int cc = 0;
            for (Arr x : l) {
                for (int j = 0; j < x.cols(); j++, cc++)
                    for (int i = 0; i < rows; i++) out[i][cc] = i < x.rows() ? x.v[i][j] : new Err("#N/A");
            }
            return unwrap(out);
        });
        r("TOCOL", 1, 3, (a, c, e) -> flatten(e.toArr(a[0]), true, has(a, 1) ? (int) num(e.firstValue(a[1])) : 0,
                has(a, 2) && bool(e.firstValue(a[2]))));
        r("TOROW", 1, 3, (a, c, e) -> flatten(e.toArr(a[0]), false, has(a, 1) ? (int) num(e.firstValue(a[1])) : 0,
                has(a, 2) && bool(e.firstValue(a[2]))));
        r("TAKE", 2, 3, (a, c, e) -> {
            Arr x = e.toArr(a[0]);
            int rr = (int) num(e.firstValue(a[1]));
            int cc = has(a, 2) ? (int) num(e.firstValue(a[2])) : 0;
            int r0 = rr >= 0 ? 0 : Math.max(0, x.rows() + rr), r1 = rr >= 0 ? Math.min(x.rows(), rr) : x.rows();
            int c0 = 0, c1 = x.cols();
            if (has(a, 2)) {
                c0 = cc >= 0 ? 0 : Math.max(0, x.cols() + cc);
                c1 = cc >= 0 ? Math.min(x.cols(), cc) : x.cols();
            }
            if (rr == 0 && has(a, 1) && a[1] != FormulaEngine.MISSING && !has(a, 2)) throw fe("#CALC!");
            return sub(x, r0, r1, c0, c1);
        });
        r("DROP", 2, 3, (a, c, e) -> {
            Arr x = e.toArr(a[0]);
            int rr = has(a, 1) ? (int) num(e.firstValue(a[1])) : 0;
            int cc = has(a, 2) ? (int) num(e.firstValue(a[2])) : 0;
            int r0 = rr > 0 ? Math.min(rr, x.rows()) : 0, r1 = rr < 0 ? Math.max(0, x.rows() + rr) : x.rows();
            int c0 = cc > 0 ? Math.min(cc, x.cols()) : 0, c1 = cc < 0 ? Math.max(0, x.cols() + cc) : x.cols();
            return sub(x, r0, r1, c0, c1);
        });
        r("CHOOSEROWS", 2, MANY, (a, c, e) -> {
            Arr x = e.toArr(a[0]);
            Object[][] o = grid(a.length - 1, x.cols());
            for (int k = 1; k < a.length; k++) {
                int i = (int) num(e.firstValue(a[k]));
                if (i < 0) i += x.rows() + 1;
                if (i < 1 || i > x.rows()) throw fe("#VALUE!");
                o[k - 1] = row(x, i - 1);
            }
            return unwrap(o);
        });
        r("CHOOSECOLS", 2, MANY, (a, c, e) -> {
            Arr x = e.toArr(a[0]);
            Object[][] o = grid(x.rows(), a.length - 1);
            for (int k = 1; k < a.length; k++) {
                int j = (int) num(e.firstValue(a[k]));
                if (j < 0) j += x.cols() + 1;
                if (j < 1 || j > x.cols()) throw fe("#VALUE!");
                for (int i = 0; i < x.rows(); i++) o[i][k - 1] = x.v[i][j - 1];
            }
            return unwrap(o);
        });

        // ---- lambda helpers ----
        r("MAKEARRAY", 3, 3, (a, c, e) -> {
            int rows = (int) num(e.firstValue(a[0])), cols = (int) num(e.firstValue(a[1]));
            if (rows < 1 || cols < 1 || (long) rows * cols > 1_000_000) throw fe("#CALC!");
            Object[][] o = grid(rows, cols);
            for (int i = 0; i < rows; i++)
                for (int j = 0; j < cols; j++)
                    o[i][j] = scalar(e, e.applyLambda(a[2], new Object[]{(double) (i + 1), (double) (j + 1)}, c));
            return unwrap(o);
        });
        r("MAP", 2, MANY, (a, c, e) -> {
            int n = a.length - 1;
            Arr[] xs = new Arr[n];
            int rows = 1, cols = 1;
            for (int k = 0; k < n; k++) {
                xs[k] = lamArr(a[k], e);
                rows = Math.max(rows, xs[k].rows());
                cols = Math.max(cols, xs[k].cols());
            }
            for (Arr x : xs) if (x.rows() != rows || x.cols() != cols) throw fe("#VALUE!");
            Object[][] o = grid(rows, cols);
            for (int i = 0; i < rows; i++)
                for (int j = 0; j < cols; j++) {
                    Object[] args = new Object[n];
                    for (int k = 0; k < n; k++) args[k] = xs[k].v[i][j];
                    o[i][j] = scalar(e, e.applyLambda(a[n], args, c));
                }
            return unwrap(o);
        });
        r("REDUCE", 3, 3, (a, c, e) -> {
            Object acc = e.deref(a[0]);
            if (a[0] == FormulaEngine.MISSING) acc = null;
            Arr x = lamArr(a[1], e);
            for (Object[] rw : x.v) for (Object v : rw) acc = e.deref(e.applyLambda(a[2], new Object[]{acc, v}, c));
            return acc;
        });
        r("SCAN", 3, 3, (a, c, e) -> {
            Object acc = e.deref(a[0]);
            Arr x = lamArr(a[1], e);
            Object[][] o = grid(x.rows(), x.cols());
            for (int i = 0; i < x.rows(); i++)
                for (int j = 0; j < x.cols(); j++) {
                    acc = e.deref(e.applyLambda(a[2], new Object[]{acc, x.v[i][j]}, c));
                    o[i][j] = scalar(e, acc);
                }
            return unwrap(o);
        });
        r("BYROW", 2, 2, (a, c, e) -> {
            Arr x = lamArr(a[0], e);
            Object[][] o = grid(x.rows(), 1);
            for (int i = 0; i < x.rows(); i++)
                o[i][0] = scalar(e, e.applyLambda(a[1], new Object[]{new Arr(new Object[][]{row(x, i)})}, c));
            return unwrap(o);
        });
        r("BYCOL", 2, 2, (a, c, e) -> {
            Arr x = transpose(lamArr(a[0], e));
            Object[][] o = grid(1, x.rows());
            for (int i = 0; i < x.rows(); i++)
                o[0][i] = scalar(e, e.applyLambda(a[1], new Object[]{new Arr(new Object[][]{row(x, i)}) }, c));
            return unwrap(o);
        });
    }

    private static Object scalar(FormulaEngine e, Object v) {
        return e.firstValue(v);
    }

    private static int cmp(Object x, Object y) {
        if (x == null && y == null) return 0;
        if (x == null) return 1;  // blanks sort last
        if (y == null) return -1;
        return compare(x, y);
    }

    private static Arr transpose(Arr x) {
        Object[][] o = grid(x.cols(), x.rows());
        for (int i = 0; i < x.rows(); i++) for (int j = 0; j < x.cols(); j++) o[j][i] = x.v[i][j];
        return new Arr(o);
    }

    private static Object sub(Arr x, int r0, int r1, int c0, int c1) {
        if (r1 <= r0 || c1 <= c0) throw fe("#CALC!");
        Object[][] o = grid(r1 - r0, c1 - c0);
        for (int i = r0; i < r1; i++) for (int j = c0; j < c1; j++) o[i - r0][j - c0] = x.v[i][j];
        return unwrap(o);
    }

    private static Object flatten(Arr x, boolean asCol, int ignore, boolean byCol) {
        List<Object> l = new ArrayList<>();
        if (byCol) {
            for (int j = 0; j < x.cols(); j++) for (int i = 0; i < x.rows(); i++) l.add(x.v[i][j]);
        } else {
            for (Object[] rw : x.v) for (Object v : rw) l.add(v);
        }
        List<Object> out = new ArrayList<>();
        for (Object v : l) {
            if ((ignore == 1 || ignore == 3) && v == null) continue;
            if ((ignore == 2 || ignore == 3) && v instanceof Err) continue;
            out.add(v);
        }
        if (out.isEmpty()) throw fe("#CALC!");
        Object[][] o = asCol ? grid(out.size(), 1) : grid(1, out.size());
        for (int k = 0; k < out.size(); k++) {
            if (asCol) o[k][0] = out.get(k);
            else o[0][k] = out.get(k);
        }
        return unwrap(o);
    }
}
