package com.officelite.app.core;

import static com.officelite.app.core.FormulaFunctions.*;
import static com.officelite.app.core.FormulaEngine.bool;
import static com.officelite.app.core.FormulaEngine.compare;
import static com.officelite.app.core.FormulaEngine.num;
import static com.officelite.app.core.FormulaEngine.str;

import com.officelite.app.core.FormulaEngine.Arr;
import com.officelite.app.core.FormulaEngine.Err;
import com.officelite.app.core.FormulaEngine.Rng;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Random;

/** Math, statistical and date functions. */
final class FnMath {
    private FnMath() {
    }

    private static final Random RND = new Random();

    interface D1 {
        double f(double x);
    }

    private static void m1(String name, D1 f) {
        s(name, 1, 1, (a, c, e) -> {
            double v = f.f(num(a[0]));
            if (Double.isNaN(v) || Double.isInfinite(v)) throw fe("#NUM!");
            return v;
        });
    }

    static double round(double x, int digits, RoundingMode mode) {
        if (Double.isNaN(x) || Double.isInfinite(x)) return x;
        BigDecimal b = BigDecimal.valueOf(x).setScale(digits, mode);
        return b.doubleValue();
    }

    private static double gcd(double a, double b) {
        a = Math.floor(Math.abs(a));
        b = Math.floor(Math.abs(b));
        while (b != 0) {
            double t = a % b;
            a = b;
            b = t;
        }
        return a;
    }

    private static double fact(int n) {
        if (n < 0 || n > 170) throw fe("#NUM!");
        double r = 1;
        for (int i = 2; i <= n; i++) r *= i;
        return r;
    }

    private static double[] sorted(List<Double> l) {
        double[] d = toDoubles(l);
        Arrays.sort(d);
        return d;
    }

    private static double percentile(double[] d, double k) {
        if (d.length == 0 || k < 0 || k > 1) throw fe("#NUM!");
        double pos = k * (d.length - 1);
        int lo = (int) Math.floor(pos);
        int hi = (int) Math.ceil(pos);
        return d[lo] + (d[hi] - d[lo]) * (pos - lo);
    }

    private static double variance(double[] d, boolean sample) {
        int n = d.length;
        if (n < (sample ? 2 : 1)) throw fe("#DIV/0!");
        double mean = 0;
        for (double x : d) mean += x;
        mean /= n;
        double ss = 0;
        for (double x : d) ss += (x - mean) * (x - mean);
        return ss / (sample ? n - 1 : n);
    }

    static void register() {
        // ---- aggregates ----
        r("SUM", 1, MANY, (a, c, e) -> {
            double t = 0;
            for (double x : numbers(e, a, 0)) t += x;
            return t;
        });
        r("PRODUCT", 1, MANY, (a, c, e) -> {
            double t = 1;
            List<Double> l = numbers(e, a, 0);
            if (l.isEmpty()) return 0.0;
            for (double x : l) t *= x;
            return t;
        });
        r("SUMSQ", 1, MANY, (a, c, e) -> {
            double t = 0;
            for (double x : numbers(e, a, 0)) t += x * x;
            return t;
        });
        r("AVERAGE", 1, MANY, (a, c, e) -> {
            List<Double> l = numbers(e, a, 0);
            if (l.isEmpty()) throw fe("#DIV/0!");
            double t = 0;
            for (double x : l) t += x;
            return t / l.size();
        });
        r("MIN", 1, MANY, (a, c, e) -> {
            List<Double> l = numbers(e, a, 0);
            if (l.isEmpty()) return 0.0;
            double m = Double.MAX_VALUE;
            for (double x : l) m = Math.min(m, x);
            return m;
        });
        r("MAX", 1, MANY, (a, c, e) -> {
            List<Double> l = numbers(e, a, 0);
            if (l.isEmpty()) return 0.0;
            double m = -Double.MAX_VALUE;
            for (double x : l) m = Math.max(m, x);
            return m;
        });
        r("COUNT", 1, MANY, (a, c, e) -> {
            final int[] n = {0};
            for (Object o : a) each(e, o, (v, d) -> {
                if (v instanceof Double || (d && !(v instanceof Err) && FormulaEngine.NUMERIC_TEXT.matcher(str(v).trim()).matches())) n[0]++;
            });
            return (double) n[0];
        });
        r("COUNTA", 1, MANY, (a, c, e) -> {
            final int[] n = {0};
            for (Object o : a) each(e, o, (v, d) -> n[0]++);
            return (double) n[0];
        });
        r("COUNTBLANK", 1, 1, (a, c, e) -> {
            Arr arr = e.toArr(a[0]);
            int n = 0;
            for (Object[] row : arr.v) for (Object v : row) if (v == null || "".equals(v)) n++;
            return (double) n;
        });
        r("MEDIAN", 1, MANY, (a, c, e) -> {
            double[] d = sorted(numbers(e, a, 0));
            if (d.length == 0) throw fe("#NUM!");
            return percentile(d, 0.5);
        });
        r("MODE", 1, MANY, (a, c, e) -> {
            double[] d = sorted(numbers(e, a, 0));
            double best = 0;
            int bc = 1;
            for (int i = 0; i < d.length; ) {
                int j = i;
                while (j < d.length && d[j] == d[i]) j++;
                if (j - i > bc) {
                    bc = j - i;
                    best = d[i];
                }
                i = j;
            }
            if (bc < 2) throw fe("#N/A");
            return best;
        });
        alias("MODE.SNGL", "MODE");
        for (String nm : new String[]{"STDEV", "STDEV.S", "STDEVP", "STDEV.P", "VAR", "VAR.S", "VARP", "VAR.P"}) {
            final boolean sample = !nm.endsWith("P") && !nm.endsWith(".P");
            final boolean sd = nm.startsWith("STDEV");
            r(nm, 1, MANY, (a, c, e) -> {
                double v = variance(toDoubles(numbers(e, a, 0)), sample);
                return sd ? Math.sqrt(v) : v;
            });
        }
        r("LARGE", 2, 2, (a, c, e) -> {
            double[] d = sorted(numbers(e, new Object[]{a[0]}, 0));
            int k = (int) Math.ceil(num(e.firstValue(a[1])));
            if (k < 1 || k > d.length) throw fe("#NUM!");
            return d[d.length - k];
        });
        r("SMALL", 2, 2, (a, c, e) -> {
            double[] d = sorted(numbers(e, new Object[]{a[0]}, 0));
            int k = (int) Math.ceil(num(e.firstValue(a[1])));
            if (k < 1 || k > d.length) throw fe("#NUM!");
            return d[k - 1];
        });
        for (String nm : new String[]{"RANK", "RANK.EQ", "RANK.AVG"}) {
            final boolean avg = nm.endsWith("AVG");
            r(nm, 2, 3, (a, c, e) -> {
                double x = num(e.firstValue(a[0]));
                double[] d = sorted(numbers(e, new Object[]{a[1]}, 0));
                boolean asc = has(a, 2) && num(e.firstValue(a[2])) != 0;
                int less = 0, eq = 0;
                for (double v : d) {
                    if (v == x) eq++;
                    else if (asc ? v < x : v > x) less++;
                }
                if (eq == 0) throw fe("#N/A");
                return avg ? less + (eq + 1) / 2.0 : (double) (less + 1);
            });
        }
        for (String nm : new String[]{"PERCENTILE", "PERCENTILE.INC", "QUARTILE", "QUARTILE.INC"}) {
            final boolean q = nm.startsWith("QUARTILE");
            r(nm, 2, 2, (a, c, e) -> {
                double[] d = sorted(numbers(e, new Object[]{a[0]}, 0));
                double k = num(e.firstValue(a[1]));
                if (q) {
                    if (k < 0 || k > 4) throw fe("#NUM!");
                    k = Math.floor(k) / 4;
                }
                return percentile(d, k);
            });
        }
        r("SUMPRODUCT", 1, MANY, (a, c, e) -> {
            Arr[] ar = new Arr[a.length];
            for (int i = 0; i < a.length; i++) {
                ar[i] = e.toArr(a[i]);
                if (ar[i].rows() != ar[0].rows() || ar[i].cols() != ar[0].cols()) throw fe("#VALUE!");
            }
            double t = 0;
            for (int i = 0; i < ar[0].rows(); i++) {
                for (int j = 0; j < ar[0].cols(); j++) {
                    double p = 1;
                    for (Arr x : ar) {
                        Object v = x.v[i][j];
                        if (v instanceof Err) throw fe(((Err) v).code);
                        p *= v instanceof Double ? (Double) v : v instanceof Boolean ? 0 : 0;
                    }
                    t += p;
                }
            }
            return t;
        });
        r("SUBTOTAL", 2, MANY, (a, c, e) -> {
            int code = (int) num(e.firstValue(a[0]));
            boolean ignoreHidden = code >= 101;
            int fn = code % 100;
            String[] names = {"", "AVERAGE", "COUNT", "COUNTA", "MAX", "MIN", "PRODUCT", "STDEV", "STDEVP", "SUM", "VAR", "VARP"};
            if (fn < 1 || fn > 11 || (code > 11 && code < 101) || code > 111) throw fe("#VALUE!");
            Object[] rest = new Object[a.length - 1];
            for (int i = 1; i < a.length; i++) rest[i - 1] = e.subtotalArg(a[i], ignoreHidden);
            return get(names[fn]).fn.call(rest, c, e);
        });

        // ---- criteria family ----
        r("COUNTIF", 2, 2, (a, c, e) -> {
            Pred p = criteria(e.firstValue(a[1]));
            Arr arr = e.toArr(a[0]);
            int n = 0;
            for (Object[] row : arr.v) for (Object v : row) if (p.test(v)) n++;
            return (double) n;
        });
        r("COUNTIFS", 2, MANY, (a, c, e) -> (double) matchMask(a, 0, e, null).count);
        r("SUMIF", 2, 3, (a, c, e) -> {
            Arr rg = e.toArr(a[0]);
            Pred p = criteria(e.firstValue(a[1]));
            Arr sum = a.length > 2 ? shifted(a[0], a[2], e) : rg;
            double t = 0;
            for (int i = 0; i < rg.rows(); i++)
                for (int j = 0; j < rg.cols(); j++)
                    if (p.test(rg.v[i][j]) && sum.v[i][j] instanceof Double) t += (Double) sum.v[i][j];
            return t;
        });
        r("AVERAGEIF", 2, 3, (a, c, e) -> {
            Arr rg = e.toArr(a[0]);
            Pred p = criteria(e.firstValue(a[1]));
            Arr sum = a.length > 2 ? shifted(a[0], a[2], e) : rg;
            double t = 0;
            int n = 0;
            for (int i = 0; i < rg.rows(); i++)
                for (int j = 0; j < rg.cols(); j++)
                    if (p.test(rg.v[i][j]) && sum.v[i][j] instanceof Double) {
                        t += (Double) sum.v[i][j];
                        n++;
                    }
            if (n == 0) throw fe("#DIV/0!");
            return t / n;
        });
        r("SUMIFS", 3, MANY, (a, c, e) -> {
            Mask m = matchMask(a, 1, e, e.toArr(a[0]));
            double t = 0;
            for (double x : m.vals) t += x;
            return t;
        });
        r("AVERAGEIFS", 3, MANY, (a, c, e) -> {
            Mask m = matchMask(a, 1, e, e.toArr(a[0]));
            if (m.vals.isEmpty()) throw fe("#DIV/0!");
            double t = 0;
            for (double x : m.vals) t += x;
            return t / m.vals.size();
        });
        r("MAXIFS", 3, MANY, (a, c, e) -> {
            Mask m = matchMask(a, 1, e, e.toArr(a[0]));
            if (m.vals.isEmpty()) return 0.0;
            double b = -Double.MAX_VALUE;
            for (double x : m.vals) b = Math.max(b, x);
            return b;
        });
        r("MINIFS", 3, MANY, (a, c, e) -> {
            Mask m = matchMask(a, 1, e, e.toArr(a[0]));
            if (m.vals.isEmpty()) return 0.0;
            double b = Double.MAX_VALUE;
            for (double x : m.vals) b = Math.min(b, x);
            return b;
        });

        // ---- scalar math ----
        m1("ABS", Math::abs);
        m1("SQRT", Math::sqrt);
        m1("INT", Math::floor);
        m1("SIGN", Math::signum);
        m1("LN", Math::log);
        m1("LOG10", Math::log10);
        m1("EXP", Math::exp);
        m1("SIN", Math::sin);
        m1("COS", Math::cos);
        m1("TAN", Math::tan);
        m1("ASIN", Math::asin);
        m1("ACOS", Math::acos);
        m1("ATAN", Math::atan);
        m1("SINH", Math::sinh);
        m1("COSH", Math::cosh);
        m1("TANH", Math::tanh);
        m1("DEGREES", Math::toDegrees);
        m1("RADIANS", Math::toRadians);
        s("PI", 0, 0, (a, c, e) -> Math.PI);
        s("ATAN2", 2, 2, (a, c, e) -> Math.atan2(num(a[1]), num(a[0])));
        s("LOG", 1, 2, (a, c, e) -> {
            double b = nd(a, 1, 10);
            double v = Math.log(num(a[0])) / Math.log(b);
            if (Double.isNaN(v) || Double.isInfinite(v)) throw fe("#NUM!");
            return v;
        });
        s("POWER", 2, 2, (a, c, e) -> {
            double v = Math.pow(num(a[0]), num(a[1]));
            if (Double.isNaN(v) || Double.isInfinite(v)) throw fe("#NUM!");
            return v;
        });
        s("MOD", 2, 2, (a, c, e) -> {
            double n = num(a[0]), d = num(a[1]);
            if (d == 0) throw fe("#DIV/0!");
            return n - d * Math.floor(n / d);
        });
        s("QUOTIENT", 2, 2, (a, c, e) -> {
            double d = num(a[1]);
            if (d == 0) throw fe("#DIV/0!");
            double q = num(a[0]) / d;
            return q < 0 ? Math.ceil(q) : Math.floor(q);
        });
        s("ROUND", 2, 2, (a, c, e) -> round(num(a[0]), (int) num(a[1]), RoundingMode.HALF_UP));
        s("ROUNDUP", 2, 2, (a, c, e) -> round(num(a[0]), (int) num(a[1]), RoundingMode.UP));
        s("ROUNDDOWN", 2, 2, (a, c, e) -> round(num(a[0]), (int) num(a[1]), RoundingMode.DOWN));
        s("TRUNC", 1, 2, (a, c, e) -> round(num(a[0]), ni(a, 1, 0), RoundingMode.DOWN));
        s("CEILING", 1, 2, (a, c, e) -> {
            double x = num(a[0]), sg = nd(a, 1, x < 0 ? -1 : 1);
            if (sg == 0) return 0.0;
            if (x > 0 && sg < 0) throw fe("#NUM!");
            return Math.ceil(x / sg) * sg;
        });
        s("FLOOR", 1, 2, (a, c, e) -> {
            double x = num(a[0]), sg = nd(a, 1, x < 0 ? -1 : 1);
            if (sg == 0) throw fe("#DIV/0!");
            if (x > 0 && sg < 0) throw fe("#NUM!");
            return Math.floor(x / sg) * sg;
        });
        alias("CEILING.MATH", "CEILING");
        alias("FLOOR.MATH", "FLOOR");
        s("MROUND", 2, 2, (a, c, e) -> {
            double x = num(a[0]), m = num(a[1]);
            if (m == 0) return 0.0;
            if (x * m < 0) throw fe("#NUM!");
            return Math.round(x / m) * m;
        });
        s("EVEN", 1, 1, (a, c, e) -> {
            double x = num(a[0]);
            double r = Math.ceil(Math.abs(x) / 2) * 2;
            return x < 0 ? -r : r;
        });
        s("ODD", 1, 1, (a, c, e) -> {
            double x = num(a[0]);
            double r = Math.ceil((Math.abs(x) - 1) / 2) * 2 + 1;
            return x < 0 ? -r : r;
        });
        s("FACT", 1, 1, (a, c, e) -> fact((int) Math.floor(num(a[0]))));
        s("COMBIN", 2, 2, (a, c, e) -> {
            int n = (int) num(a[0]), k = (int) num(a[1]);
            if (n < 0 || k < 0 || k > n) throw fe("#NUM!");
            double r = 1;
            for (int i = 1; i <= k; i++) r = r * (n - k + i) / i;
            return Math.rint(r);
        });
        s("PERMUT", 2, 2, (a, c, e) -> {
            int n = (int) num(a[0]), k = (int) num(a[1]);
            if (n < 0 || k < 0 || k > n) throw fe("#NUM!");
            double r = 1;
            for (int i = 0; i < k; i++) r *= (n - i);
            return r;
        });
        r("GCD", 1, MANY, (a, c, e) -> {
            double g = 0;
            for (double x : numbers(e, a, 0)) {
                if (x < 0) throw fe("#NUM!");
                g = gcd(g, x);
            }
            return g;
        });
        r("LCM", 1, MANY, (a, c, e) -> {
            double l = 1;
            for (double x : numbers(e, a, 0)) {
                if (x < 0) throw fe("#NUM!");
                if (x == 0) return 0.0;
                l = l / gcd(l, x) * Math.floor(x);
            }
            return l;
        });
        s("RAND", 0, 0, (a, c, e) -> RND.nextDouble());
        s("RANDBETWEEN", 2, 2, (a, c, e) -> {
            double lo = Math.ceil(num(a[0])), hi = Math.floor(num(a[1]));
            if (hi < lo) throw fe("#NUM!");
            return lo + Math.floor(RND.nextDouble() * (hi - lo + 1));
        });

        registerDates();
    }

    // ---- criteria helpers ----

    static final class Mask {
        int count;
        final List<Double> vals = new ArrayList<>();
    }

    private static Arr shifted(Object base, Object target, FormulaEngine e) {
        if (base instanceof Rng && target instanceof Rng) {
            Rng b = (Rng) base, t = (Rng) target;
            return e.toArr(e.makeRange(t.sh, t.r0, t.c0, t.r0 + b.rows() - 1, t.c0 + b.cols() - 1));
        }
        return e.toArr(target);
    }

    /** Evaluates (range, criteria) pairs starting at argument index `from`. */
    private static Mask matchMask(Object[] a, int from, FormulaEngine e, Arr sumArr) {
        if ((a.length - from) % 2 != 0) throw fe("#VALUE!");
        Arr first = null;
        List<Arr> rs = new ArrayList<>();
        List<Pred> ps = new ArrayList<>();
        for (int i = from; i < a.length; i += 2) {
            Arr r = e.toArr(a[i]);
            if (first == null) first = r;
            else if (r.rows() != first.rows() || r.cols() != first.cols()) throw fe("#VALUE!");
            rs.add(r);
            ps.add(criteria(e.firstValue(a[i + 1])));
        }
        if (sumArr != null && (sumArr.rows() != first.rows() || sumArr.cols() != first.cols())) throw fe("#VALUE!");
        Mask m = new Mask();
        for (int i = 0; i < first.rows(); i++) {
            for (int j = 0; j < first.cols(); j++) {
                boolean ok = true;
                for (int k = 0; k < rs.size() && ok; k++) ok = ps.get(k).test(rs.get(k).v[i][j]);
                if (!ok) continue;
                m.count++;
                if (sumArr != null && sumArr.v[i][j] instanceof Double) m.vals.add((Double) sumArr.v[i][j]);
            }
        }
        return m;
    }

    // ---------------- dates ----------------

    static final long EPOCH = 25569;

    static double serial(long y, long m, long d) {
        // normalise month overflow like Excel
        long yy = y + Math.floorDiv(m - 1, 12);
        long mm = Math.floorMod(m - 1, 12) + 1;
        return daysFromCivil(yy, mm, 1) + (d - 1) + EPOCH;
    }

    static long[] ymd(double serial) {
        return civilFromDays((long) Math.floor(serial) - EPOCH);
    }

    private static boolean leap(long y) {
        return (y % 4 == 0 && y % 100 != 0) || y % 400 == 0;
    }

    private static int dim(long y, long m) {
        int[] d = {31, leap(y) ? 29 : 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
        return d[(int) m - 1];
    }

    private static long daysFromCivil(long y, long m, long d) {
        return FormulaEngine.daysFromCivil(y, m, d);
    }

    private static long[] civilFromDays(long z) {
        return FormulaEngine.civilFromDays(z);
    }

    private static double now() {
        Calendar cal = Calendar.getInstance();
        double days = serial(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH));
        double secs = cal.get(Calendar.HOUR_OF_DAY) * 3600 + cal.get(Calendar.MINUTE) * 60 + cal.get(Calendar.SECOND);
        return days + secs / 86400.0;
    }

    private static int weekday(double serial, int type) {
        int dow = (int) Math.floorMod((long) Math.floor(serial) - 1, 7L); // 0=Sunday, serial 1 = Sunday? (1900-01-01 was treated as Sunday)
        // serial 1 -> Sunday in Excel's calendar; verified via 2000-01-01 (serial 36526) = Saturday
        switch (type) {
            case 1: return dow + 1;
            case 2: return (dow + 6) % 7 + 1;
            case 3: return (dow + 6) % 7;
            default:
                if (type >= 11 && type <= 17) {
                    int start = type - 10; // 11: Monday=1 ... 17: Sunday=1
                    int mondayBased = (dow + 6) % 7 + 1; // Monday=1
                    return (mondayBased - start + 7) % 7 + 1;
                }
                throw fe("#NUM!");
        }
    }

    private static double dateArg(Object o) {
        if (o instanceof String) {
            Double d = NumFmt.parseDateTime((String) o);
            if (d == null) throw fe("#VALUE!");
            return d;
        }
        return num(o);
    }

    private static List<Double> holidays(Object[] a, int i, FormulaEngine e) {
        List<Double> h = new ArrayList<>();
        if (i < a.length && a[i] != FormulaEngine.MISSING) {
            each(e, a[i], (v, d) -> {
                if (v instanceof Err) throw fe(((Err) v).code);
                h.add(Math.floor(dateArg(v)));
            });
        }
        return h;
    }

    private static boolean workday(double s, boolean[] weekend, List<Double> hol) {
        int dow = (int) Math.floorMod((long) Math.floor(s) - 1, 7L); // 0=Sun
        return !weekend[dow] && !hol.contains(Math.floor(s));
    }

    private static boolean[] weekendMask(Object[] a, int i) {
        boolean[] w = new boolean[7]; // index 0=Sunday
        if (!has(a, i)) {
            w[0] = w[6] = true;
            return w;
        }
        Object o = a[i];
        if (o instanceof String && ((String) o).length() == 7) {
            String m = (String) o; // Monday first
            for (int k = 0; k < 7; k++) w[(k + 1) % 7] = m.charAt(k) == '1';
            return w;
        }
        int t = (int) num(o);
        if (t == 1) {
            w[0] = w[6] = true;
        } else if (t >= 2 && t <= 7) {
            int first = t - 2; // Monday-based index of first weekend day
            w[(first + 1) % 7] = true;
            w[(first + 2) % 7] = true;
        } else if (t >= 11 && t <= 17) {
            w[(t - 11 + 1) % 7] = true;
        } else {
            throw fe("#NUM!");
        }
        return w;
    }

    private static void registerDates() {
        s("TODAY", 0, 0, (a, c, e) -> Math.floor(now()));
        s("NOW", 0, 0, (a, c, e) -> now());
        s("DATE", 3, 3, (a, c, e) -> {
            long y = (long) Math.floor(num(a[0])), m = (long) Math.floor(num(a[1])), d = (long) Math.floor(num(a[2]));
            if (y >= 0 && y < 1900) y += 1900;
            if (y < 0 || y > 9999) throw fe("#NUM!");
            return serial(y, m, d);
        });
        s("TIME", 3, 3, (a, c, e) -> {
            double t = Math.floor(num(a[0])) * 3600 + Math.floor(num(a[1])) * 60 + Math.floor(num(a[2]));
            if (t < 0) throw fe("#NUM!");
            return (t % 86400) / 86400.0;
        });
        s("YEAR", 1, 1, (a, c, e) -> (double) ymd(dateArg(a[0]))[0]);
        s("MONTH", 1, 1, (a, c, e) -> (double) ymd(dateArg(a[0]))[1]);
        s("DAY", 1, 1, (a, c, e) -> (double) ymd(dateArg(a[0]))[2]);
        s("HOUR", 1, 1, (a, c, e) -> {
            double v = dateArg(a[0]);
            return (double) (Math.round((v - Math.floor(v)) * 86400) / 3600 % 24);
        });
        s("MINUTE", 1, 1, (a, c, e) -> {
            double v = dateArg(a[0]);
            return (double) (Math.round((v - Math.floor(v)) * 86400) / 60 % 60);
        });
        s("SECOND", 1, 1, (a, c, e) -> {
            double v = dateArg(a[0]);
            return (double) (Math.round((v - Math.floor(v)) * 86400) % 60);
        });
        s("WEEKDAY", 1, 2, (a, c, e) -> (double) weekday(dateArg(a[0]), ni(a, 1, 1)));
        s("DATEVALUE", 1, 1, (a, c, e) -> {
            Double d = NumFmt.parseDateTime(str(a[0]));
            if (d == null) throw fe("#VALUE!");
            return Math.floor(d);
        });
        s("TIMEVALUE", 1, 1, (a, c, e) -> {
            Double d = NumFmt.parseDateTime(str(a[0]));
            if (d == null) throw fe("#VALUE!");
            return d - Math.floor(d);
        });
        s("DAYS", 2, 2, (a, c, e) -> Math.floor(dateArg(a[0])) - Math.floor(dateArg(a[1])));
        s("EDATE", 2, 2, (a, c, e) -> {
            long[] p = ymd(dateArg(a[0]));
            long total = p[0] * 12 + (p[1] - 1) + (long) num(a[1]);
            long y = Math.floorDiv(total, 12), m = Math.floorMod(total, 12) + 1;
            return serial(y, m, Math.min(p[2], dim(y, m)));
        });
        s("EOMONTH", 2, 2, (a, c, e) -> {
            long[] p = ymd(dateArg(a[0]));
            long total = p[0] * 12 + (p[1] - 1) + (long) num(a[1]);
            long y = Math.floorDiv(total, 12), m = Math.floorMod(total, 12) + 1;
            return serial(y, m, dim(y, m));
        });
        s("DATEDIF", 3, 3, (a, c, e) -> {
            double s0 = Math.floor(dateArg(a[0])), e0 = Math.floor(dateArg(a[1]));
            if (s0 > e0) throw fe("#NUM!");
            long[] s = ymd(s0), t = ymd(e0);
            long months = (t[0] - s[0]) * 12 + (t[1] - s[1]);
            if (t[2] < s[2]) months--;
            switch (str(a[2]).toUpperCase()) {
                case "Y": return (double) (months / 12);
                case "M": return (double) months;
                case "D": return e0 - s0;
                case "MD": {
                    long d = t[2] - s[2];
                    if (d < 0) {
                        long pm = t[1] == 1 ? 12 : t[1] - 1;
                        long py = t[1] == 1 ? t[0] - 1 : t[0];
                        d += dim(py, pm);
                    }
                    return (double) d;
                }
                case "YM": return (double) (months % 12);
                case "YD": {
                    long y = t[0];
                    double sd = serial(y, s[1], Math.min(s[2], dim(y, s[1])));
                    if (sd > e0) {
                        y--;
                        sd = serial(y, s[1], Math.min(s[2], dim(y, s[1])));
                    }
                    return e0 - sd;
                }
                default: throw fe("#NUM!");
            }
        });
        r("NETWORKDAYS", 2, 3, (a, c, e) -> networkdays(a, e, null));
        r("NETWORKDAYS.INTL", 2, 4, (a, c, e) -> networkdays(a, e, weekendMask(a, 2)));
        r("WORKDAY", 2, 3, (a, c, e) -> workdayShift(a, e, null, 2));
        r("WORKDAY.INTL", 2, 4, (a, c, e) -> workdayShift(a, e, weekendMask(a, 2), 3));
        s("WEEKNUM", 1, 2, (a, c, e) -> {
            double v = Math.floor(dateArg(a[0]));
            long[] p = ymd(v);
            double jan1 = serial(p[0], 1, 1);
            int startType = ni(a, 1, 1);
            if (startType == 21) return isoWeek(v);
            int first = weekday(jan1, startType == 2 || startType == 11 ? 2 : 1) - 1;
            return Math.floor((v - jan1 + first) / 7) + 1;
        });
        s("ISOWEEKNUM", 1, 1, (a, c, e) -> isoWeek(Math.floor(dateArg(a[0]))));
        s("YEARFRAC", 2, 3, (a, c, e) -> {
            double s0 = Math.floor(dateArg(a[0])), e0 = Math.floor(dateArg(a[1]));
            if (s0 > e0) {
                double t = s0;
                s0 = e0;
                e0 = t;
            }
            int basis = ni(a, 2, 0);
            long[] s = ymd(s0), t = ymd(e0);
            switch (basis) {
                case 0: {
                    long d1 = Math.min(s[2], 30), d2 = t[2];
                    if (d1 == 30 && d2 == 31) d2 = 30;
                    return ((t[0] - s[0]) * 360 + (t[1] - s[1]) * 30 + (d2 - d1)) / 360.0;
                }
                case 4: {
                    long d1 = Math.min(s[2], 30), d2 = Math.min(t[2], 30);
                    return ((t[0] - s[0]) * 360 + (t[1] - s[1]) * 30 + (d2 - d1)) / 360.0;
                }
                case 2: return (e0 - s0) / 360.0;
                case 3: return (e0 - s0) / 365.0;
                case 1: {
                    double yrs = t[0] - s[0] + 1, days = serial(t[0] + 1, 1, 1) - serial(s[0], 1, 1);
                    return (e0 - s0) / (days / yrs);
                }
                default: throw fe("#NUM!");
            }
        });
    }

    private static double isoWeek(double v) {
        int wd = weekday(v, 2); // Monday=1
        double thursday = v + (4 - wd);
        long y = ymd(thursday)[0];
        return Math.floor((thursday - serial(y, 1, 1)) / 7) + 1;
    }

    private static Object networkdays(Object[] a, FormulaEngine e, boolean[] mask) {
        double s0 = Math.floor(dateArg(e.firstValue(a[0]))), e0 = Math.floor(dateArg(e.firstValue(a[1])));
        boolean[] w = mask != null ? mask : weekendMask(new Object[0], 0);
        List<Double> hol = holidays(a, mask != null ? 3 : 2, e);
        double lo = Math.min(s0, e0), hi = Math.max(s0, e0);
        int n = 0;
        for (double d = lo; d <= hi; d++) if (workday(d, w, hol)) n++;
        return (double) (s0 <= e0 ? n : -n);
    }

    private static Object workdayShift(Object[] a, FormulaEngine e, boolean[] mask, int holIdx) {
        double d = Math.floor(dateArg(e.firstValue(a[0])));
        int n = (int) num(e.firstValue(a[1]));
        boolean[] w = mask != null ? mask : weekendMask(new Object[0], 0);
        List<Double> hol = holidays(a, holIdx, e);
        int step = n < 0 ? -1 : 1;
        int left = Math.abs(n);
        int guard = 0;
        while (left > 0 && guard++ < 100000) {
            d += step;
            if (workday(d, w, hol)) left--;
        }
        return d;
    }
}
