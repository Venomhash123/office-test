package com.officelite.app.core;

import java.util.Locale;

/** Trendline fits and error-bar amounts for charts. */
public final class ChartMath {
    private ChartMath() {
    }

    public static final int T_NONE = 0, T_LINEAR = 1, T_EXP = 2, T_POLY = 3, T_MOVING = 4, T_LOG = 5, T_POWER = 6;
    public static final String[] TREND_NAMES = {"None", "Linear", "Exponential", "Polynomial", "Moving average", "Logarithmic", "Power"};
    public static final int E_NONE = 0, E_FIXED = 1, E_PERCENT = 2, E_STDDEV = 3, E_STDERR = 4;
    public static final String[] ERR_NAMES = {"None", "Fixed value", "Percentage", "Standard deviation", "Standard error"};

    /** Result of a trendline fit: y for every x, an equation text and R squared (NaN when not defined). */
    public static final class Fit {
        public double[] y;
        public String equation = "";
        public double r2 = Double.NaN;
    }

    private static String num(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return "?";
        double a = Math.abs(v);
        if (a != 0 && (a >= 1e6 || a < 1e-3)) return String.format(Locale.ROOT, "%.4g", v);
        String s = String.format(Locale.ROOT, "%.4f", v);
        s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
        return s.equals("-0") ? "0" : s;
    }

    private static double r2Of(double[] xs, double[] ys, double[] fit) {
        int n = 0;
        double mean = 0;
        for (int i = 0; i < ys.length; i++) if (!Double.isNaN(ys[i]) && !Double.isNaN(fit[i])) {
            mean += ys[i];
            n++;
        }
        if (n < 2) return Double.NaN;
        mean /= n;
        double ssTot = 0, ssRes = 0;
        for (int i = 0; i < ys.length; i++) {
            if (Double.isNaN(ys[i]) || Double.isNaN(fit[i])) continue;
            ssTot += (ys[i] - mean) * (ys[i] - mean);
            ssRes += (ys[i] - fit[i]) * (ys[i] - fit[i]);
        }
        return ssTot == 0 ? 1 : 1 - ssRes / ssTot;
    }

    /** Least squares polynomial of a given order; coefficients c[0] + c[1] x + ... ; null if not solvable. */
    public static double[] polyFit(double[] xs, double[] ys, int order) {
        int m = order + 1;
        double[][] a = new double[m][m + 1];
        int n = 0;
        for (int i = 0; i < xs.length; i++) {
            if (Double.isNaN(xs[i]) || Double.isNaN(ys[i])) continue;
            n++;
            double[] pw = new double[2 * m];
            pw[0] = 1;
            for (int k = 1; k < 2 * m; k++) pw[k] = pw[k - 1] * xs[i];
            for (int r = 0; r < m; r++) {
                for (int c = 0; c < m; c++) a[r][c] += pw[r + c];
                a[r][m] += pw[r] * ys[i];
            }
        }
        if (n < m) return null;
        for (int c = 0; c < m; c++) {
            int piv = c;
            for (int r = c + 1; r < m; r++) if (Math.abs(a[r][c]) > Math.abs(a[piv][c])) piv = r;
            if (Math.abs(a[piv][c]) < 1e-12) return null;
            double[] t = a[c];
            a[c] = a[piv];
            a[piv] = t;
            for (int r = 0; r < m; r++) {
                if (r == c) continue;
                double f = a[r][c] / a[c][c];
                for (int k = c; k <= m; k++) a[r][k] -= f * a[c][k];
            }
        }
        double[] out = new double[m];
        for (int i = 0; i < m; i++) out[i] = a[i][m] / a[i][i];
        return out;
    }

    private static double evalPoly(double[] c, double x) {
        double v = 0;
        for (int i = c.length - 1; i >= 0; i--) v = v * x + c[i];
        return v;
    }

    /**
     * Fits a trendline through (xs, ys). kind is one of T_*; n is the polynomial order (2-6) or the moving-average period.
     * Returns null when the fit is not possible (too few points, non-positive values for exp / log / power).
     */
    public static Fit fit(double[] xs, double[] ys, int kind, int n) {
        int len = ys.length;
        Fit f = new Fit();
        f.y = new double[len];
        java.util.Arrays.fill(f.y, Double.NaN);
        switch (kind) {
            case T_LINEAR:
            case T_POLY: {
                int order = kind == T_LINEAR ? 1 : Math.max(2, Math.min(6, n));
                double[] c = polyFit(xs, ys, order);
                if (c == null) return null;
                for (int i = 0; i < len; i++) if (!Double.isNaN(xs[i])) f.y[i] = evalPoly(c, xs[i]);
                StringBuilder sb = new StringBuilder("y = ");
                boolean firstTerm = true;
                for (int k = order; k >= 0; k--) {
                    double v = Math.abs(c[k]) < 1e-9 ? 0 : c[k];
                    if (v == 0 && !(k == 0 && firstTerm)) continue;
                    String term = k == 0 ? num(Math.abs(v)) : (Math.abs(Math.abs(v) - 1) < 1e-12 ? "" : num(Math.abs(v))) + (k == 1 ? "x" : "x^" + k);
                    if (firstTerm) sb.append(v < 0 ? "-" : "").append(term);
                    else sb.append(v < 0 ? " - " : " + ").append(term);
                    firstTerm = false;
                }
                f.equation = sb.toString();
                f.r2 = r2Of(xs, ys, f.y);
                return f;
            }
            case T_EXP:
            case T_POWER:
            case T_LOG: {
                double[] tx = new double[len], ty = new double[len];
                for (int i = 0; i < len; i++) {
                    double x = xs[i], y = ys[i];
                    boolean bad = Double.isNaN(x) || Double.isNaN(y);
                    if (kind != T_LOG && y <= 0) bad = true;
                    if (kind != T_EXP && x <= 0) bad = true;
                    tx[i] = bad ? Double.NaN : (kind == T_EXP ? x : Math.log(x));
                    ty[i] = bad ? Double.NaN : (kind == T_LOG ? y : Math.log(y));
                }
                double[] c = polyFit(tx, ty, 1);
                if (c == null) return null;
                for (int i = 0; i < len; i++) {
                    double x = xs[i];
                    if (Double.isNaN(x)) continue;
                    if (kind == T_EXP) f.y[i] = Math.exp(c[0]) * Math.exp(c[1] * x);
                    else if (kind == T_POWER) f.y[i] = x > 0 ? Math.exp(c[0]) * Math.pow(x, c[1]) : Double.NaN;
                    else f.y[i] = x > 0 ? c[1] * Math.log(x) + c[0] : Double.NaN;
                }
                if (kind == T_EXP) f.equation = "y = " + num(Math.exp(c[0])) + "e^" + num(c[1]) + "x";
                else if (kind == T_POWER) f.equation = "y = " + num(Math.exp(c[0])) + "x^" + num(c[1]);
                else f.equation = "y = " + num(c[1]) + " ln(x) " + (c[0] < 0 ? "- " : "+ ") + num(Math.abs(c[0]));
                f.r2 = r2Of(xs, ys, f.y);
                return f;
            }
            case T_MOVING: {
                int p = Math.max(2, n);
                for (int i = p - 1; i < len; i++) {
                    double s = 0;
                    int cnt = 0;
                    for (int k = i - p + 1; k <= i; k++) if (!Double.isNaN(ys[k])) {
                        s += ys[k];
                        cnt++;
                    }
                    if (cnt == p) f.y[i] = s / p;
                }
                f.equation = "";
                return f;
            }
            default:
                return null;
        }
    }

    /** Error bar amount for a point: fixed value, percentage of the value, or from the spread of the series. */
    public static double errorAmount(double[] ys, int i, int type, double val) {
        double v = ys[i];
        switch (type) {
            case E_FIXED:
                return Math.abs(val);
            case E_PERCENT:
                return Double.isNaN(v) ? 0 : Math.abs(v) * val / 100.0;
            case E_STDDEV:
            case E_STDERR: {
                double s = 0;
                int n = 0;
                for (double y : ys) if (!Double.isNaN(y)) {
                    s += y;
                    n++;
                }
                if (n < 2) return 0;
                double mean = s / n, q = 0;
                for (double y : ys) if (!Double.isNaN(y)) q += (y - mean) * (y - mean);
                double sd = Math.sqrt(q / (n - 1));
                return (type == E_STDDEV ? sd : sd / Math.sqrt(n)) * (val > 0 ? val : 1);
            }
            default:
                return 0;
        }
    }
}
