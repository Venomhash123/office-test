package com.officelite.app.core;

/** Goal Seek: finds the value of one input cell that makes a formula cell reach a target value. */
public final class GoalSeek {
    private GoalSeek() {
    }

    public static final class Result {
        public boolean found;
        public double value;
        public double reached;
        public String message;
        public int steps;
        /** True when nothing could be tried (bad cells, formula errors for every start value). */
        public boolean aborted;
    }

    private static double eval(Workbook wb, Sheet s, int ir, int ic, int tr, int tc, double x, FormulaEngine eng) {
        s.setRawContent(ir, ic, fmt(x));
        if (!eng.recalculateAfterEdit(wb, s, ir, ic)) {
            wb.needsRecalc = true;
            eng.recalculate(wb);
        }
        Cell t = s.getIfPresent(tr, tc);
        if (t == null) return Double.NaN;
        if (t.error != null && !t.error.isEmpty()) return Double.NaN;
        return t.computedNumber;
    }

    public static String fmt(double x) {
        if (x == Math.rint(x) && Math.abs(x) < 1e15) return Long.toString((long) x);
        return Double.toString(x);
    }

    /**
     * Leaves the best value in the input cell (found or not); the caller restores the old content when the user cancels.
     * Uses the secant method and falls back to bisection when a sign change was bracketed.
     */
    public static Result run(Workbook wb, Sheet s, int tr, int tc, double goal, int ir, int ic) {
        Result res = new Result();
        Cell t = s.getIfPresent(tr, tc);
        if (t == null || !t.isFormula()) {
            res.message = "The cell to set must contain a formula.";
            res.aborted = true;
            return res;
        }
        Cell in = s.getIfPresent(ir, ic);
        if (in != null && in.isFormula()) {
            res.message = "The cell to change must hold a number, not a formula.";
            res.aborted = true;
            return res;
        }
        if (tr == ir && tc == ic) {
            res.message = "Choose two different cells.";
            res.aborted = true;
            return res;
        }
        FormulaEngine eng = new FormulaEngine();
        double x0 = 0;
        if (in != null && in.isNumeric) x0 = in.computedNumber;
        else if (in != null) {
            try {
                x0 = Double.parseDouble(in.rawContent.trim());
            } catch (NumberFormatException ignored) {
                if (!in.rawContent.trim().isEmpty()) {
                    res.message = "The cell to change must hold a number.";
                    res.aborted = true;
                    return res;
                }
            }
        }
        double f0 = eval(wb, s, ir, ic, tr, tc, x0, eng) - goal;
        res.steps = 1;
        if (Double.isNaN(f0)) {
            // try a few other starting points
            double[] alt = {1, 10, 100, -1, 0.5};
            for (double a : alt) {
                x0 = a;
                f0 = eval(wb, s, ir, ic, tr, tc, x0, eng) - goal;
                res.steps++;
                if (!Double.isNaN(f0)) break;
            }
            if (Double.isNaN(f0)) {
                res.message = "The formula gives an error for the starting values.";
                res.aborted = true;
                return res;
            }
        }
        double tol = Math.max(1e-9, Math.abs(goal) * 1e-10);
        if (Math.abs(f0) <= tol) return done(res, x0, f0 + goal);
        double step = Math.abs(x0) > 1e-6 ? Math.abs(x0) * 0.1 : 1;
        double x1 = x0 + step;
        double f1 = eval(wb, s, ir, ic, tr, tc, x1, eng) - goal;
        res.steps++;
        double lo = Double.NaN, hi = Double.NaN, flo = 0, fhi = 0;
        if (!Double.isNaN(f1) && Math.signum(f0) != Math.signum(f1)) {
            lo = x0; flo = f0; hi = x1; fhi = f1;
        }
        double bestX = Math.abs(f1) < Math.abs(f0) || Double.isNaN(f0) ? x1 : x0, bestF = Math.min(Math.abs(f0), Double.isNaN(f1) ? Double.MAX_VALUE : Math.abs(f1));
        for (int it = 0; it < 200 && bestF > tol; it++) {
            double x2;
            if (Double.isNaN(f1) || f1 == f0) {
                x2 = x1 + step * (it + 1);
            } else {
                x2 = x1 - f1 * (x1 - x0) / (f1 - f0);
                if (Double.isNaN(x2) || Double.isInfinite(x2)) x2 = x1 + step;
            }
            if (!Double.isNaN(lo) && (x2 <= Math.min(lo, hi) || x2 >= Math.max(lo, hi))) x2 = (lo + hi) / 2;
            double f2 = eval(wb, s, ir, ic, tr, tc, x2, eng) - goal;
            res.steps++;
            if (!Double.isNaN(f2)) {
                if (Math.abs(f2) < bestF) {
                    bestF = Math.abs(f2);
                    bestX = x2;
                }
                if (Double.isNaN(lo)) {
                    if (Math.signum(f2) != Math.signum(f1) && !Double.isNaN(f1)) { lo = x1; flo = f1; hi = x2; fhi = f2; }
                } else if (Math.signum(f2) == Math.signum(flo)) {
                    lo = x2; flo = f2;
                } else {
                    hi = x2; fhi = f2;
                }
            }
            x0 = x1; f0 = f1; x1 = x2; f1 = f2;
        }
        // polish with bisection when bracketed and still not exact
        if (bestF > tol && !Double.isNaN(lo)) {
            for (int it = 0; it < 100 && bestF > tol; it++) {
                double m = (lo + hi) / 2;
                double fm = eval(wb, s, ir, ic, tr, tc, m, eng) - goal;
                res.steps++;
                if (Double.isNaN(fm)) break;
                if (Math.abs(fm) < bestF) { bestF = Math.abs(fm); bestX = m; }
                if (Math.signum(fm) == Math.signum(flo)) { lo = m; flo = fm; } else { hi = m; fhi = fm; }
            }
        }
        double fin = eval(wb, s, ir, ic, tr, tc, bestX, eng);
        res.steps++;
        res.value = bestX;
        res.reached = fin;
        res.found = Math.abs(fin - goal) <= Math.max(tol, Math.abs(goal) * 1e-7 + 1e-9);
        if (!res.found) res.message = "No exact solution found. Closest value tried: " + fmt(bestX) + " (gives " + fin + ").";
        return res;
    }

    private static Result done(Result r, double x, double reached) {
        r.found = true;
        r.value = x;
        r.reached = reached;
        return r;
    }

    /** Puts back the original raw content of the input cell. */
    public static void restore(Workbook wb, Sheet s, int ir, int ic, String raw) {
        s.setRawContent(ir, ic, raw);
        wb.needsRecalc = true;
        new FormulaEngine().recalculate(wb);
    }
}
