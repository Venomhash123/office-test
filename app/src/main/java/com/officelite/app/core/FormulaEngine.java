package com.officelite.app.core;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.officelite.app.core.FormulaParser.Node;

/**
 * Evaluates every formula in a workbook.
 *
 * Values: numbers, text, logicals, errors, arrays (dynamic arrays spill into the cells below / right),
 * references, and lambdas. Names (workbook scope), LET and LAMBDA are supported.
 * Function list: see FunctionCatalog. Errors: #DIV/0! #REF! #NAME? #VALUE! #NUM! #CIRCULAR! #ERROR! #N/A #SPILL! #CALC!
 */
public class FormulaEngine {

    public static final Pattern NUMERIC_TEXT =
            Pattern.compile("^[-+]?(?:[0-9]+\\.?[0-9]*|\\.[0-9]+)(?:[eE][-+]?[0-9]+)?$");

    public static class FormulaError extends RuntimeException {
        public FormulaError(String code) {
            super(code);
        }
    }

    // ---------------- value model ----------------

    static final Object MISSING = new Object() {
        @Override
        public String toString() {
            return "<missing>";
        }
    };

    static final class Err {
        final String code;

        Err(String code) {
            this.code = code;
        }
    }

    static final class Arr {
        final Object[][] v;

        Arr(Object[][] v) {
            this.v = v;
        }

        int rows() {
            return v.length;
        }

        int cols() {
            return v.length == 0 ? 0 : v[0].length;
        }
    }

    static final class Rng {
        final Sheet sh;
        final int r0, c0, r1, c1;

        Rng(Sheet sh, int r0, int c0, int r1, int c1) {
            this.sh = sh;
            this.r0 = r0;
            this.c0 = c0;
            this.r1 = r1;
            this.c1 = c1;
        }

        int rows() {
            return r1 - r0 + 1;
        }

        int cols() {
            return c1 - c0 + 1;
        }

        boolean single() {
            return r0 == r1 && c0 == c1;
        }
    }

    static final class Env {
        final String name;
        final Object val;
        final Env up;

        Env(String name, Object val, Env up) {
            this.name = name;
            this.val = val;
            this.up = up;
        }
    }

    static final class Lam {
        final String[] params;
        final Node body;
        final Env env;

        Lam(String[] params, Node body, Env env) {
            this.params = params;
            this.body = body;
            this.env = env;
        }
    }

    static final class Ctx {
        final Sheet sheet;
        final int row, col;
        final Env env;

        Ctx(Sheet sheet, int row, int col, Env env) {
            this.sheet = sheet;
            this.row = row;
            this.col = col;
            this.env = env;
        }

        Ctx with(Env e) {
            return new Ctx(sheet, row, col, e);
        }
    }

    // ---------------- state ----------------

    Workbook wb;
    private Set<Cell> visiting = Collections.newSetFromMap(new IdentityHashMap<Cell, Boolean>());
    private Set<Cell> done = Collections.newSetFromMap(new IdentityHashMap<Cell, Boolean>());
    private boolean trust;
    private boolean spilled;
    private int depth;
    private final Map<String, Node> parseCache = new HashMap<>();
    private Set<Cell> stale; // non-null during an incremental recalculation: only these cells are re-evaluated
    private DepGraph graph;
    private GraphBuilder builder;
    private boolean blocked;

    /** True when the idle graph build is waiting for a sheet that has not been loaded yet. */
    public boolean graphBlocked() {
        return blocked;
    }

    // ---------------- public API ----------------

    public void recalculate(Sheet sheet) {
        Workbook w = new Workbook(true);
        w.sheets.add(sheet);
        recalculate(w);
    }

    public void recalculate(Workbook workbook) {
        recalculate(workbook, false);
    }

    /** Recalculates every value but keeps the dependency graph (for changes that cannot alter any formula). */
    public void recalculateValues(Workbook workbook) {
        recalculate(workbook, true);
    }

    private void recalculate(Workbook workbook, boolean keepGraph) {
        wb = workbook;
        trust = false;
        if (!keepGraph || graph == null || !graph.matches(workbook)) {
            graph = null; // formulas may have changed: dependencies are rebuilt in the background
            builder = null;
        }
        stale = null;
        workbook.needsRecalc = false;
        clearSpills();
        spilled = false;
        pass();
        if (spilled) {
            pass(); // formulas that read a spilled array need a second look
            pass();
        }
        for (Sheet s : wb.sheets) {
            s.pending.clear();
            s.touch(); // computed values changed: drop cached conditional-format statistics
        }
    }

    private void pass() {
        visiting = Collections.newSetFromMap(new IdentityHashMap<Cell, Boolean>());
        done = Collections.newSetFromMap(new IdentityHashMap<Cell, Boolean>());
        ranges = new HashMap<>();
        for (Sheet s : wb.sheets) {
            for (Long k : s.snapshotKeys()) {
                int r = Sheet.rowOf(k), c = Sheet.colOf(k);
                Cell cell = s.getIfPresent(r, c);
                if (cell != null) {
                    try {
                        evalCell(s, cell, r, c);
                    } catch (FormulaError ignored) {
                        // only thrown for cycles detected on a dependency; the cell has its own error
                    }
                }
            }
        }
        ranges = null;
    }

    private void clearSpills() {
        for (Sheet s : wb.sheets) {
            for (Long k : s.snapshotKeys()) {
                int r = Sheet.rowOf(k), c = Sheet.colOf(k);
                Cell cell = s.getIfPresent(r, c);
                if (cell == null) continue;
                if (cell.spillAnchor >= 0) {
                    if (cell.rawContent == null || cell.rawContent.isEmpty()) {
                        s.set(r, c, null);
                        // keep formatting of the cell if it has some
                        if (cell.hasStyle()) {
                            cell.spillAnchor = -1;
                            cell.isNumeric = false;
                            cell.isBool = false;
                            cell.computedText = "";
                            cell.computedNumber = 0;
                            cell.error = null;
                            s.set(r, c, cell);
                        }
                    } else {
                        cell.spillAnchor = -1;
                    }
                }
                cell.spillRows = 0;
                cell.spillCols = 0;
            }
        }
    }

    /**
     * Evaluates an expression (no leading '=') against already-computed cells. Used by conditional formats
     * and previews. Returns Double, String or Boolean; throws FormulaError for errors.
     */
    public Object evaluate(Workbook workbook, Sheet sheet, String expr) {
        return evaluate(workbook, sheet, 0, 0, expr);
    }

    public Object evaluate(Workbook workbook, Sheet sheet, int row, int col, String expr) {
        wb = workbook;
        boolean old = trust;
        trust = true;
        try {
            Object v = eval(parse(expr), new Ctx(sheet, row, col, null));
            v = firstValue(v);
            if (v instanceof Err) throw new FormulaError(((Err) v).code);
            if (v == null || v == MISSING) return 0.0;
            if (v instanceof Lam) throw new FormulaError("#CALC!");
            return v;
        } catch (FormulaParser.ParseError pe) {
            throw new FormulaError("#ERROR!");
        } finally {
            trust = old;
        }
    }

    /** Evaluates an expression to a flat list of values (row by row); blanks are null. Used for list sources. */
    public List<Object> evaluateList(Workbook workbook, Sheet sheet, int row, int col, String expr) {
        wb = workbook;
        boolean old = trust;
        trust = true;
        try {
            Object v = eval(parse(expr), new Ctx(sheet, row, col, null));
            Arr a = toArr(v);
            List<Object> out = new ArrayList<>();
            for (Object[] r : a.v) {
                for (Object o : r) {
                    if (o instanceof Err || o == MISSING) o = null;
                    out.add(o);
                }
            }
            return out;
        } catch (FormulaParser.ParseError pe) {
            throw new FormulaError("#ERROR!");
        } finally {
            trust = old;
        }
    }

    /** SUBTOTAL: leaves out filtered rows, nested SUBTOTALs and (for 101-111) manually hidden rows. */
    Object subtotalArg(Object arg, boolean ignoreHidden) {
        if (!(arg instanceof Rng)) return arg;
        Rng r = (Rng) arg;
        Object[][] o = new Object[r.rows()][r.cols()];
        for (int i = 0; i < o.length; i++) {
            int row = r.r0 + i;
            boolean skipRow = (r.sh.filter != null && r.sh.filter.hidden.contains(row))
                    || (ignoreHidden && r.sh.hiddenRows.contains(row));
            for (int j = 0; j < o[i].length; j++) {
                if (skipRow) continue;
                Cell c = r.sh.getIfPresent(row, r.c0 + j);
                if (c != null && c.isFormula() && c.rawContent.toUpperCase(Locale.ROOT).contains("SUBTOTAL(")) continue;
                o[i][j] = cellValue(r.sh, row, r.c0 + j);
            }
        }
        return new Arr(o);
    }

    // ---------------- parsing ----------------

    Node parse(String body) {
        Node n = parseCache.get(body);
        if (n == null) {
            n = FormulaParser.parseClean(body);
            if (parseCache.size() > 200_000) parseCache.clear();
            parseCache.put(body, n);
        }
        return n;
    }

    // ---------------- cells ----------------

    private static final java.util.Set<String> DATE_FUNCS = new java.util.HashSet<>(java.util.Arrays.asList(
            "TODAY", "DATE", "EDATE", "EOMONTH", "WORKDAY", "DATEVALUE"));

    private void evalCell(Sheet sheet, Cell cell, int r, int c) {
        if (trust) return;
        if (stale != null && !stale.contains(cell)) return;
        if (done.contains(cell)) return;
        if (cell.spillAnchor >= 0) return; // filled in by its anchor
        if (visiting.contains(cell)) throw new FormulaError("#CIRCULAR!");
        cell.error = null;
        cell.isBool = false;

        if (!cell.isFormula()) {
            if (cell.spillRows > 0) removeSpill(sheet, r, c, cell);
            setConstant(cell);
            done.add(cell);
            return;
        }

        visiting.add(cell);
        try {
            if (cell.spillRows > 0) removeSpill(sheet, r, c, cell);
            Node root = parse(cell.rawContent.substring(1));
            Object res = eval(root, new Ctx(sheet, r, c, null));
            if (res instanceof Rng) res = rngValue((Rng) res);
            if (res instanceof Arr) {
                Arr a = (Arr) res;
                if (a.rows() == 0 || a.cols() == 0) throw new FormulaError("#CALC!");
                if (a.rows() > 1 || a.cols() > 1) placeSpill(sheet, cell, r, c, a);
                res = a.v[0][0];
            }
            if (res instanceof Lam) throw new FormulaError("#CALC!");
            boolean dateHint = cell.format == CellFormat.GENERAL && root instanceof FormulaParser.Call
                    && ((FormulaParser.Call) root).callee == null
                    && DATE_FUNCS.contains(((FormulaParser.Call) root).name);
            boolean nowHint = cell.format == CellFormat.GENERAL && root instanceof FormulaParser.Call
                    && ((FormulaParser.Call) root).callee == null && ((FormulaParser.Call) root).name.equals("NOW");
            storeValue(cell, res, dateHint ? 1 : nowHint ? 2 : 0);
        } catch (FormulaError fe) {
            applyError(cell, fe.getMessage());
        } catch (FormulaParser.ParseError pe) {
            applyError(cell, "#ERROR!");
        } catch (RuntimeException | StackOverflowError re) {
            applyError(cell, "#ERROR!");
        } finally {
            visiting.remove(cell);
            done.add(cell);
        }
    }


    /** Computed value of a cell that holds a constant (number, text, TRUE/FALSE, date text). */
    /** Digits only (optional leading minus, at most 15 digits): the common case in big sheets, no regex needed. */
    private static boolean plainInteger(String s) {
        int n = s.length();
        if (n == 0) return false;
        int i = s.charAt(0) == '-' ? 1 : 0;
        if (n == i || n - i > 15) return false;
        for (; i < n; i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    static void setConstant(Cell cell) {
            String t = cell.rawContent.trim();
            if (cell.isEmpty()) {
                cell.isNumeric = false;
                cell.computedText = "";
                cell.computedNumber = 0;
            } else if (cell.format == CellFormat.TEXT) {
                cell.isNumeric = false;
                cell.computedText = cell.rawContent;
                cell.computedNumber = 0;
            } else if (plainInteger(t) || NUMERIC_TEXT.matcher(t).matches()) {
                cell.computedNumber = Double.parseDouble(t);
                cell.isNumeric = true;
                String shown = formatCell(cell.computedNumber, cell);
                cell.computedText = shown.equals(cell.rawContent) ? cell.rawContent : shown; // one String for both
            } else if (t.equalsIgnoreCase("TRUE") || t.equalsIgnoreCase("FALSE")) {
                cell.isBool = true;
                cell.isNumeric = true;
                cell.computedNumber = t.equalsIgnoreCase("TRUE") ? 1 : 0;
                cell.computedText = t.toUpperCase(Locale.ROOT);
            } else {
                Double dt = isDateLike(cell) ? NumFmt.parseDateTime(t) : null;
                if (dt != null) {
                    cell.computedNumber = dt;
                    cell.isNumeric = true;
                    cell.computedText = formatCell(dt, cell);
                } else {
                    cell.isNumeric = false;
                    cell.computedText = cell.rawContent;
                    cell.computedNumber = 0;
                }
            }
    }

    private void storeValue(Cell cell, Object v, int hint) {
        cell.error = null;
        cell.isBool = false;
        if (v instanceof Err) {
            applyError(cell, ((Err) v).code);
        } else if (v instanceof Double) {
            double d = (Double) v;
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                applyError(cell, "#NUM!");
                return;
            }
            cell.computedNumber = d;
            cell.isNumeric = true;
            cell.computedText = hint == 1 ? NumFmt.format(d, "yyyy-mm-dd")
                    : hint == 2 ? NumFmt.format(d, "yyyy-mm-dd hh:mm") : formatCell(d, cell);
        } else if (v instanceof Boolean) {
            cell.isBool = true;
            cell.isNumeric = true;
            cell.computedNumber = ((Boolean) v) ? 1 : 0;
            cell.computedText = ((Boolean) v) ? "TRUE" : "FALSE";
        } else if (v == null || v == MISSING) {
            cell.computedNumber = 0;
            cell.isNumeric = true;
            cell.computedText = formatCell(0, cell);
        } else {
            cell.computedNumber = 0;
            cell.isNumeric = false;
            cell.computedText = String.valueOf(v);
        }
    }

    private static boolean isDateLike(Cell c) {
        return c.format == CellFormat.DATE || c.format == CellFormat.TIME
                || (c.format == CellFormat.CUSTOM && NumFmt.isDateCode(c.numFmt()));
    }

    private void applyError(Cell cell, String code) {
        if (cell.importedCache != null && ("#NAME?".equals(code)
                || ("#VALUE!".equals(code) || "#ERROR!".equals(code)) && cell.rawContent.indexOf('{') >= 0)) {
            String v = cell.importedCache;
            cell.isBool = false;
            if (NUMERIC_TEXT.matcher(v.trim()).matches()) {
                cell.computedNumber = Double.parseDouble(v.trim());
                cell.isNumeric = true;
                cell.computedText = formatCell(cell.computedNumber, cell);
            } else {
                cell.isNumeric = false;
                cell.computedNumber = 0;
                cell.computedText = v;
            }
            cell.error = null;
            return;
        }
        cell.isBool = false;
        cell.error = code;
        cell.computedText = code;
        cell.isNumeric = false;
        cell.computedNumber = 0;
    }

    // ---------------- spilling ----------------

    private void removeSpill(Sheet sh, int r, int c, Cell anchor) {
        long key = Sheet.key(r, c);
        for (int i = 0; i < anchor.spillRows; i++) {
            for (int j = 0; j < anchor.spillCols; j++) {
                if (i == 0 && j == 0) continue;
                Cell sc = sh.getIfPresent(r + i, c + j);
                if (sc != null && sc.spillAnchor == key) {
                    sc.spillAnchor = -1;
                    sc.isNumeric = false;
                    sc.isBool = false;
                    sc.error = null;
                    sc.computedText = "";
                    sc.computedNumber = 0;
                    if (sc.isEmpty() && !sc.hasStyle()) sh.set(r + i, c + j, null);
                }
            }
        }
        anchor.spillRows = 0;
        anchor.spillCols = 0;
    }

    private void placeSpill(Sheet sh, Cell anchor, int r, int c, Arr a) {
        int rows = a.rows(), cols = a.cols();
        if ((long) rows * cols > 1_000_000L || r + rows > sh.rowCount || c + cols > sh.colCount) {
            throw new FormulaError("#SPILL!");
        }
        long key = Sheet.key(r, c);
        for (int i = 0; i < rows; i++) {
            for (int j = 0; j < cols; j++) {
                if (i == 0 && j == 0) continue;
                Cell ex = sh.getIfPresent(r + i, c + j);
                if (ex != null && ex.spillAnchor != key && !ex.isEmpty()) throw new FormulaError("#SPILL!");
            }
        }
        for (int i = 0; i < rows; i++) {
            for (int j = 0; j < cols; j++) {
                if (i == 0 && j == 0) continue;
                Cell sc = sh.get(r + i, c + j);
                sc.spillAnchor = key;
                sc.rawContent = "";
                setComputed(sc, a.v[i][j]);
                sh.set(r + i, c + j, sc);
            }
        }
        anchor.spillRows = rows;
        anchor.spillCols = cols;
        spilled = true;
    }

    private void setComputed(Cell sc, Object v) {
        sc.error = null;
        sc.isBool = false;
        if (v instanceof Err) {
            applyError(sc, ((Err) v).code);
        } else if (v instanceof Lam) {
            applyError(sc, "#CALC!");
        } else {
            storeValue(sc, v, 0);
        }
    }

    // ---------------- references and values ----------------

    Object cellValue(Sheet sh, int r, int c) {
        if (r < 0 || c < 0 || r >= sh.rowCount || c >= sh.colCount) return new Err("#REF!");
        Cell cell = sh.getIfPresent(r, c);
        if (cell == null || cell.isEmpty()) return null;
        evalCell(sh, cell, r, c);
        return valueOf(cell);
    }

    static Object valueOf(Cell c) {
        if (c.error != null) return new Err(c.error);
        if (c.isBool) return c.computedNumber != 0;
        if (c.isNumeric) return c.computedNumber;
        return c.computedText;
    }

    private Sheet sheetNamed(String name, Ctx c) {
        if (name == null) return c.sheet;
        Sheet s = wb.find(name);
        if (s == null) throw new FormulaError("#REF!");
        return s;
    }

    Rng makeRange(Sheet sh, int r0, int c0, int r1, int c1) {
        if (r1 == FormulaParser.END) r1 = sh.rowCount - 1;
        if (c1 == FormulaParser.END) c1 = sh.colCount - 1;
        if (r0 < 0 || c0 < 0 || r0 >= sh.rowCount || c0 >= sh.colCount) throw new FormulaError("#REF!");
        if (r1 >= sh.rowCount || c1 >= sh.colCount) throw new FormulaError("#REF!");
        // Huge ranges (A:A, 1:1, A1:XFD1048576): only the used area can hold data.
        if ((long) (r1 - r0 + 1) * (c1 - c0 + 1) > 200_000L) {
            r1 = Math.min(r1, Math.max(r0, sh.usedMaxRow()));
            c1 = Math.min(c1, Math.max(c0, sh.usedMaxCol()));
        }
        return new Rng(sh, r0, c0, r1, c1);
    }

    Object rngValue(Rng r) {
        if (r.single()) return cellValue(r.sh, r.r0, r.c0);
        return toArr(r);
    }

    /** Ranges already read during the running recalculation (many SUMIFS read the same big columns). Null otherwise. */
    private Map<RangeKey, Arr> ranges;

    private static final class RangeKey {
        final Sheet sh;
        final int r0, c0, r1, c1;

        RangeKey(Rng r) {
            sh = r.sh;
            r0 = r.r0;
            c0 = r.c0;
            r1 = r.r1;
            c1 = r.c1;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof RangeKey)) return false;
            RangeKey k = (RangeKey) o;
            return k.sh == sh && k.r0 == r0 && k.c0 == c0 && k.r1 == r1 && k.c1 == c1;
        }

        @Override
        public int hashCode() {
            return (((System.identityHashCode(sh) * 31 + r0) * 31 + c0) * 31 + r1) * 31 + c1;
        }
    }

    Arr toArr(Object v) {
        if (v instanceof Arr) return (Arr) v;
        if (v instanceof Rng) {
            Rng r = (Rng) v;
            RangeKey key = null;
            if (ranges != null && !trust && !spilled && (long) r.rows() * r.cols() >= 32) {
                key = new RangeKey(r);
                Arr hit = ranges.get(key);
                if (hit != null) return hit;
            }
            Object[][] o = new Object[r.rows()][r.cols()];
            for (int i = 0; i < o.length; i++) {
                for (int j = 0; j < o[i].length; j++) o[i][j] = cellValue(r.sh, r.r0 + i, r.c0 + j);
            }
            Arr a = new Arr(o);
            if (key != null && !spilled && ranges != null) ranges.put(key, a);
            return a;
        }
        return new Arr(new Object[][]{{v == MISSING ? null : v}});
    }

    /** References become their value (a single value or an array); everything else is unchanged. */
    Object deref(Object v) {
        if (v instanceof Rng) return rngValue((Rng) v);
        if (v instanceof Arr) {
            Arr a = (Arr) v;
            if (a.rows() == 1 && a.cols() == 1) return a.v[0][0];
        }
        return v;
    }

    /** Value for places that need exactly one value: top-left element of an array. */
    Object firstValue(Object v) {
        v = deref(v);
        if (v instanceof Arr) {
            Arr a = (Arr) v;
            return a.rows() == 0 || a.cols() == 0 ? null : a.v[0][0];
        }
        return v;
    }

    // ---------------- coercion ----------------

    static double num(Object v) {
        if (v == null || v == MISSING) return 0;
        if (v instanceof Double) return (Double) v;
        if (v instanceof Boolean) return ((Boolean) v) ? 1 : 0;
        if (v instanceof String) {
            String t = ((String) v).trim();
            if (NUMERIC_TEXT.matcher(t).matches()) return Double.parseDouble(t);
            if (t.endsWith("%") && NUMERIC_TEXT.matcher(t.substring(0, t.length() - 1).trim()).matches()) {
                return Double.parseDouble(t.substring(0, t.length() - 1).trim()) / 100;
            }
            Double dt = t.isEmpty() ? null : NumFmt.parseDateTime(t);
            if (dt != null) return dt;
            throw new FormulaError("#VALUE!");
        }
        if (v instanceof Err) throw new FormulaError(((Err) v).code);
        throw new FormulaError("#VALUE!");
    }

    static String str(Object v) {
        if (v == null || v == MISSING) return "";
        if (v instanceof String) return (String) v;
        if (v instanceof Double) return general((Double) v);
        if (v instanceof Boolean) return ((Boolean) v) ? "TRUE" : "FALSE";
        if (v instanceof Err) throw new FormulaError(((Err) v).code);
        throw new FormulaError("#VALUE!");
    }

    static boolean bool(Object v) {
        if (v == null || v == MISSING) return false;
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Double) return (Double) v != 0;
        if (v instanceof String) {
            String t = ((String) v).trim();
            if (t.equalsIgnoreCase("TRUE")) return true;
            if (t.equalsIgnoreCase("FALSE")) return false;
            throw new FormulaError("#VALUE!");
        }
        if (v instanceof Err) throw new FormulaError(((Err) v).code);
        throw new FormulaError("#VALUE!");
    }

    /** Excel ordering: numbers < text < logicals; blank behaves like 0 / "" / FALSE. */
    static int compare(Object a, Object b) {
        if (a instanceof Err) throw new FormulaError(((Err) a).code);
        if (b instanceof Err) throw new FormulaError(((Err) b).code);
        if (a == null || a == MISSING) a = b instanceof String ? (Object) "" : b instanceof Boolean ? (Object) false : (Object) 0.0;
        if (b == null || b == MISSING) b = a instanceof String ? (Object) "" : a instanceof Boolean ? (Object) false : (Object) 0.0;
        int ra = rank(a), rb = rank(b);
        if (ra != rb) return ra < rb ? -1 : 1;
        if (a instanceof Double) return Double.compare((Double) a, (Double) b) == 0 ? 0 : (Double) a < (Double) b ? -1 : 1;
        if (a instanceof String) {
            int c = ((String) a).compareToIgnoreCase((String) b);
            return c < 0 ? -1 : c > 0 ? 1 : 0;
        }
        return Boolean.compare((Boolean) a, (Boolean) b);
    }

    private static int rank(Object o) {
        return o instanceof Double ? 0 : o instanceof String ? 1 : 2;
    }

    // ---------------- evaluation ----------------

    Object eval(Node n, Ctx c) {
        if (n instanceof FormulaParser.Num) return ((FormulaParser.Num) n).v;
        if (n instanceof FormulaParser.Str) return ((FormulaParser.Str) n).v;
        if (n instanceof FormulaParser.Bool) return ((FormulaParser.Bool) n).v;
        if (n instanceof FormulaParser.ErrLit) return new Err(((FormulaParser.ErrLit) n).code);
        if (n instanceof FormulaParser.Missing) return MISSING;
        if (n instanceof FormulaParser.Ref) {
            FormulaParser.Ref r = (FormulaParser.Ref) n;
            return makeRange(sheetNamed(r.sheet, c), r.r0, r.c0, r.r1, r.c1);
        }
        if (n instanceof FormulaParser.Name) return resolveName(((FormulaParser.Name) n).name, c);
        if (n instanceof FormulaParser.Unary) return unary((FormulaParser.Unary) n, c);
        if (n instanceof FormulaParser.Binary) return binary((FormulaParser.Binary) n, c);
        if (n instanceof FormulaParser.RangeOp) {
            FormulaParser.RangeOp ro = (FormulaParser.RangeOp) n;
            Object a = eval(ro.a, c), b = eval(ro.b, c);
            if (!(a instanceof Rng) || !(b instanceof Rng) || ((Rng) a).sh != ((Rng) b).sh) {
                throw new FormulaError("#VALUE!");
            }
            Rng x = (Rng) a, y = (Rng) b;
            return makeRange(x.sh, Math.min(x.r0, y.r0), Math.min(x.c0, y.c0), Math.max(x.r1, y.r1),
                    Math.max(x.c1, y.c1));
        }
        if (n instanceof FormulaParser.ArrLit) {
            Node[][] rows = ((FormulaParser.ArrLit) n).rows;
            Object[][] o = new Object[rows.length][];
            for (int i = 0; i < rows.length; i++) {
                o[i] = new Object[rows[i].length];
                for (int j = 0; j < rows[i].length; j++) o[i][j] = firstValue(eval(rows[i][j], c));
            }
            return new Arr(o);
        }
        if (n instanceof FormulaParser.Call) return call((FormulaParser.Call) n, c);
        throw new FormulaError("#ERROR!");
    }

    /** Evaluates, turning an error into an Err value instead of throwing. */
    Object evalSoft(Node n, Ctx c) {
        try {
            Object v = eval(n, c);
            if (v instanceof Rng && ((Rng) v).single()) return v;
            return v;
        } catch (FormulaError e) {
            return new Err(e.getMessage());
        }
    }

    private Object resolveName(String name, Ctx c) {
        String u = name.toUpperCase(Locale.ROOT);
        for (Env e = c.env; e != null; e = e.up) {
            if (e.name.equals(u)) return e.val;
        }
        String def = wb.nameDefinition(name);
        if (def == null) throw new FormulaError("#NAME?");
        if (++depth > 60) {
            depth = 0;
            throw new FormulaError("#CALC!");
        }
        try {
            return eval(parse(def.startsWith("=") ? def.substring(1) : def), new Ctx(c.sheet, c.row, c.col, null));
        } catch (FormulaParser.ParseError pe) {
            throw new FormulaError("#NAME?");
        } finally {
            if (depth > 0) depth--;
        }
    }

    private Object unary(FormulaParser.Unary u, Ctx c) {
        Object v = eval(u.a, c);
        switch (u.op) {
            case '#': {
                if (!(v instanceof Rng) || !((Rng) v).single()) throw new FormulaError("#REF!");
                Rng r = (Rng) v;
                Cell a = r.sh.getIfPresent(r.r0, r.c0);
                if (a == null || a.spillRows <= 0) throw new FormulaError("#REF!");
                if (!trust) evalCell(r.sh, a, r.r0, r.c0);
                return new Rng(r.sh, r.r0, r.c0, r.r0 + a.spillRows - 1, r.c0 + a.spillCols - 1);
            }
            case '@': {
                if (v instanceof Rng && !((Rng) v).single()) {
                    Rng r = (Rng) v;
                    if (r.cols() == 1 && c.row >= r.r0 && c.row <= r.r1) return cellValue(r.sh, c.row, r.c0);
                    if (r.rows() == 1 && c.col >= r.c0 && c.col <= r.c1) return cellValue(r.sh, r.r0, c.col);
                    throw new FormulaError("#VALUE!");
                }
                return firstValue(v);
            }
            case '+':
                return deref(v);
            case '%':
                return lift1(deref(v), x -> num(x) / 100);
            default:
                return lift1(deref(v), x -> -num(x));
        }
    }

    interface F1 {
        Object apply(Object x);
    }

    interface F2 {
        Object apply(Object x, Object y);
    }

    Object lift1(Object v, F1 f) {
        if (!(v instanceof Arr)) return f.apply(v);
        Arr a = (Arr) v;
        Object[][] o = new Object[a.rows()][a.cols()];
        for (int i = 0; i < o.length; i++) {
            for (int j = 0; j < o[i].length; j++) {
                try {
                    o[i][j] = f.apply(a.v[i][j]);
                } catch (FormulaError e) {
                    o[i][j] = new Err(e.getMessage());
                }
            }
        }
        return new Arr(o);
    }

    Object lift2(Object a, Object b, F2 f) {
        if (!(a instanceof Arr) && !(b instanceof Arr)) return f.apply(a, b);
        Arr x = toArr(a), y = toArr(b);
        int rows = x.rows() == 1 ? y.rows() : y.rows() == 1 ? x.rows() : Math.max(x.rows(), y.rows());
        int cols = x.cols() == 1 ? y.cols() : y.cols() == 1 ? x.cols() : Math.max(x.cols(), y.cols());
        Object[][] o = new Object[rows][cols];
        for (int i = 0; i < rows; i++) {
            for (int j = 0; j < cols; j++) {
                try {
                    Object p = pick(x, i, j), q = pick(y, i, j);
                    if (p == NA_MARK || q == NA_MARK) throw new FormulaError("#N/A");
                    o[i][j] = f.apply(p, q);
                } catch (FormulaError e) {
                    o[i][j] = new Err(e.getMessage());
                }
            }
        }
        return new Arr(o);
    }

    private static final Object NA_MARK = new Object();

    private static Object pick(Arr a, int i, int j) {
        int r = a.rows() == 1 ? 0 : i, c = a.cols() == 1 ? 0 : j;
        if (r >= a.rows() || c >= a.cols()) return NA_MARK;
        return a.v[r][c];
    }

    private Object binary(FormulaParser.Binary b, Ctx c) {
        Object x = deref(eval(b.a, c)), y = deref(eval(b.b, c));
        final String op = b.op;
        return lift2(x, y, (p, q) -> {
            switch (op) {
                case "+": return num(p) + num(q);
                case "-": return num(p) - num(q);
                case "*": return num(p) * num(q);
                case "/": {
                    double d = num(q);
                    double n = num(p);
                    if (d == 0) throw new FormulaError("#DIV/0!");
                    return n / d;
                }
                case "^": {
                    double base = num(p), ex = num(q);
                    if (base == 0 && ex == 0) throw new FormulaError("#NUM!");
                    double r = Math.pow(base, ex);
                    if (Double.isNaN(r) || Double.isInfinite(r)) throw new FormulaError("#NUM!");
                    return r;
                }
                case "&": return str(p) + str(q);
                case "=": return compare(p, q) == 0;
                case "<>": return compare(p, q) != 0;
                case "<": return compare(p, q) < 0;
                case ">": return compare(p, q) > 0;
                case "<=": return compare(p, q) <= 0;
                default: return compare(p, q) >= 0;
            }
        });
    }

    // ---------------- calls ----------------

    private Object call(FormulaParser.Call n, Ctx c) {
        if (n.callee != null) {
            Object f = eval(n.callee, c);
            return applyLambda(f, evalArgs(n.args, c), c);
        }
        String name = n.name;
        for (Env e = c.env; e != null; e = e.up) {
            if (e.name.equals(name) && e.val instanceof Lam) return applyLambda(e.val, evalArgs(n.args, c), c);
        }
        FormulaFunctions.Spec sp = FormulaFunctions.get(name);
        if (sp != null) {
            int cnt = n.args.length;
            if (cnt < sp.min || cnt > sp.max) throw new FormulaError("#VALUE!");
            if (sp.lazy != null) return sp.lazy.call(n.args, c, this);
            Object[] a = evalArgs(n.args, c);
            if (sp.lift) return liftCall(sp, a, c);
            return sp.fn.call(a, c, this);
        }
        String def = wb.nameDefinition(name);
        if (def != null) {
            Object f = resolveName(name, c);
            if (f instanceof Lam) return applyLambda(f, evalArgs(n.args, c), c);
        }
        throw new FormulaError("#NAME?");
    }

    Object[] evalArgs(Node[] args, Ctx c) {
        Object[] a = new Object[args.length];
        for (int i = 0; i < a.length; i++) a[i] = eval(args[i], c);
        return a;
    }

    private Object liftCall(FormulaFunctions.Spec sp, Object[] raw, Ctx c) {
        Object[] a = new Object[raw.length];
        boolean arrays = false;
        for (int i = 0; i < a.length; i++) {
            a[i] = deref(raw[i]);
            if (a[i] instanceof Arr) arrays = true;
        }
        if (!arrays) return sp.fn.call(a, c, this);
        int rows = 1, cols = 1;
        for (Object o : a) {
            if (o instanceof Arr) {
                Arr x = (Arr) o;
                rows = Math.max(rows, x.rows());
                cols = Math.max(cols, x.cols());
            }
        }
        Object[][] out = new Object[rows][cols];
        for (int i = 0; i < rows; i++) {
            for (int j = 0; j < cols; j++) {
                Object[] el = new Object[a.length];
                boolean na = false;
                for (int k = 0; k < a.length; k++) {
                    if (a[k] instanceof Arr) {
                        Object p = pick((Arr) a[k], i, j);
                        if (p == NA_MARK) na = true;
                        el[k] = p;
                    } else {
                        el[k] = a[k];
                    }
                }
                try {
                    if (na) throw new FormulaError("#N/A");
                    Object r = sp.fn.call(el, c, this);
                    out[i][j] = firstValue(r);
                } catch (FormulaError e) {
                    out[i][j] = new Err(e.getMessage());
                }
            }
        }
        return new Arr(out);
    }

    Object applyLambda(Object f, Object[] args, Ctx c) {
        if (!(f instanceof Lam)) throw new FormulaError("#VALUE!");
        Lam l = (Lam) f;
        if (args.length > l.params.length) throw new FormulaError("#VALUE!");
        if (++depth > 120) {
            depth = 0;
            throw new FormulaError("#CALC!");
        }
        try {
            Env e = l.env;
            for (int i = 0; i < l.params.length; i++) {
                e = new Env(l.params[i], i < args.length ? args[i] : MISSING, e);
            }
            return eval(l.body, c.with(e));
        } finally {
            if (depth > 0) depth--;
        }
    }

    // ---------------- number formatting ----------------

    /** Display text of a number using the cell's number format. */
    public static String formatCell(double value, Cell cell) {
        if (cell.format == CellFormat.CUSTOM) return NumFmt.format(value, cell.numFmt());
        return formatNumber(value, cell.format);
    }

    public static String formatNumber(double value, CellFormat format) {
        if (Double.isNaN(value) || Double.isInfinite(value)) return "#NUM!";
        switch (format) {
            case INTEGER:
                return String.valueOf(Math.round(value));
            case CURRENCY:
                return String.format(Locale.US, "₹ %,.2f", value);
            case PERCENTAGE:
                return String.format(Locale.US, "%.2f%%", value * 100);
            case NUMBER:
                return String.format(Locale.US, "%.2f", value);
            case DATE: {
                long[] ymd = civilFromDays((long) Math.floor(value) - 25569L);
                return String.format(Locale.US, "%04d-%02d-%02d", ymd[0], ymd[1], ymd[2]);
            }
            case TIME:
                return NumFmt.format(value, "hh:mm:ss");
            default:
                return general(value);
        }
    }

    public static String general(double value) {
        double a = Math.abs(value);
        if (a < 1e15 && value == Math.rint(value)) return String.valueOf((long) value);
        if (a >= 1e15 || (a < 1e-6 && a > 0)) return String.format(Locale.US, "%.6E", value);
        return new BigDecimal(value).round(new MathContext(10)).stripTrailingZeros().toPlainString();
    }

    // Howard Hinnant's civil-date algorithms (days since 1970-01-01)
    static long daysFromCivil(long y, long m, long d) {
        y -= m <= 2 ? 1 : 0;
        long era = (y >= 0 ? y : y - 399) / 400;
        long yoe = y - era * 400;
        long doy = (153 * (m + (m > 2 ? -3 : 9)) + 2) / 5 + d - 1;
        long doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
        return era * 146097 + doe - 719468;
    }

    static long[] civilFromDays(long z) {
        z += 719468;
        long era = (z >= 0 ? z : z - 146096) / 146097;
        long doe = z - era * 146097;
        long yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
        long y = yoe + era * 400;
        long doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
        long mp = (5 * doy + 2) / 153;
        long d = doy - (153 * mp + 2) / 5 + 1;
        long m = mp + (mp < 10 ? 3 : -9);
        return new long[]{y + (m <= 2 ? 1 : 0), m, d};
    }

    /** Names of every cell range a formula text refers to (used by tracing). */
    List<Rng> referencesOf(String body, Sheet home, int depthLeft) {
        List<Rng> out = new ArrayList<>();
        try {
            collect(parse(body), home, out, depthLeft);
        } catch (RuntimeException ignored) {
            // unparsable formula: no references
        }
        return out;
    }

    private void collect(Node n, Sheet home, List<Rng> out, int depthLeft) {
        if (n instanceof FormulaParser.Ref) {
            FormulaParser.Ref r = (FormulaParser.Ref) n;
            Sheet sh = r.sheet == null ? home : wb.find(r.sheet);
            if (sh == null) return;
            int r1 = r.r1 == FormulaParser.END ? sh.rowCount - 1 : r.r1;
            int c1 = r.c1 == FormulaParser.END ? sh.colCount - 1 : r.c1;
            if (r.r0 < sh.rowCount && r.c0 < sh.colCount) {
                out.add(new Rng(sh, r.r0, r.c0, Math.min(r1, sh.rowCount - 1), Math.min(c1, sh.colCount - 1)));
            }
        } else if (n instanceof FormulaParser.Name) {
            String def = wb.nameDefinition(((FormulaParser.Name) n).name);
            if (def != null && depthLeft > 0) {
                try {
                    collect(FormulaParser.parseClean(def.startsWith("=") ? def.substring(1) : def), home, out,
                            depthLeft - 1);
                } catch (RuntimeException ignored) {
                    // bad definition
                }
            }
        } else if (n instanceof FormulaParser.Unary) {
            collect(((FormulaParser.Unary) n).a, home, out, depthLeft);
        } else if (n instanceof FormulaParser.Binary) {
            collect(((FormulaParser.Binary) n).a, home, out, depthLeft);
            collect(((FormulaParser.Binary) n).b, home, out, depthLeft);
        } else if (n instanceof FormulaParser.RangeOp) {
            collect(((FormulaParser.RangeOp) n).a, home, out, depthLeft);
            collect(((FormulaParser.RangeOp) n).b, home, out, depthLeft);
        } else if (n instanceof FormulaParser.Call) {
            FormulaParser.Call cl = (FormulaParser.Call) n;
            if (cl.callee != null) collect(cl.callee, home, out, depthLeft);
            for (Node a : cl.args) collect(a, home, out, depthLeft);
        } else if (n instanceof FormulaParser.ArrLit) {
            for (Node[] row : ((FormulaParser.ArrLit) n).rows) {
                for (Node a : row) collect(a, home, out, depthLeft);
            }
        }
    }

    // ---------------- incremental recalculation ----------------

    private final class GraphBuilder {
        final DepGraph g;
        final Workbook w;
        int sheetIdx;
        List<Long> keys;
        int pos;

        GraphBuilder(Workbook w) {
            this.w = w;
            this.g = new DepGraph(w);
        }

        /** Returns true when the whole graph is built. */
        boolean step(long untilNanos, boolean allowLoad) {
            blocked = false;
            while (sheetIdx < w.sheets.size()) {
                Sheet sh = w.sheets.get(sheetIdx);
                if (keys == null) {
                    if (!allowLoad && !sh.isLoaded()) {
                        // reading it now would parse the whole sheet on the UI thread: wait until the user opens it
                        blocked = true;
                        return false;
                    }
                    keys = new ArrayList<>(sh.snapshotKeys());
                    pos = 0;
                }
                while (pos < keys.size()) {
                    long k = keys.get(pos++);
                    int r = Sheet.rowOf(k), c = Sheet.colOf(k);
                    Cell cell = sh.getIfPresent(r, c);
                    if (cell != null && cell.isFormula()) {
                        g.add(FormulaEngine.this, sheetIdx, sh, r, c, cell.rawContent.substring(1));
                    }
                    if ((pos & 63) == 0 && System.nanoTime() > untilNanos) return false;
                }
                keys = null;
                sheetIdx++;
            }
            return true;
        }
    }

    /** True once the dependency graph for this workbook is complete. */
    public boolean graphReady(Workbook w) {
        return graph != null && builder == null && graph.matches(w);
    }

    /**
     * Builds the dependency graph a little at a time (call repeatedly from the UI thread's idle time).
     * Returns true when it is complete.
     */
    public boolean buildGraphStep(Workbook w, int budgetMs) {
        return buildGraphStep(w, budgetMs, false);
    }

    public boolean buildGraphStep(Workbook w, int budgetMs, boolean allowLoad) {
        wb = w;
        if (graphReady(w)) return true;
        if (builder == null || builder.w != w || !builder.g.matches(w)) {
            graph = null;
            builder = new GraphBuilder(w);
        }
        if (builder.step(System.nanoTime() + budgetMs * 1_000_000L, allowLoad)) {
            graph = builder.g;
            builder = null;
            return true;
        }
        return false;
    }

    private boolean ensureGraph(Workbook w) {
        try {
            while (!buildGraphStep(w, 1000, true)) {
                // keep going: the user edited before the idle build finished
            }
            return true;
        } catch (RuntimeException e) {
            graph = null;
            builder = null;
            return false;
        }
    }

    /**
     * Recalculates after ONE cell was edited: only that cell, the formulas that read it (directly or through
     * other formulas) and volatile formulas are evaluated. Returns false when the caller must do a full
     * {@link #recalculate(Workbook)} (arrays / spills involved, or no graph possible); in that case nothing
     * has been left half-done.
     */
    public boolean recalculateAfterEdit(Workbook w, Sheet sheet, int r, int c) {
        wb = w;
        if (!ensureGraph(w) || graph == null || graph.hasArrays) return false;
        int si = graph.indexOf(sheet);
        if (si < 0) return false;
        long me = DepGraph.pack(si, r, c);
        Cell edited = sheet.getIfPresent(r, c);
        graph.remove(me);
        if (edited != null && edited.isFormula()) {
            graph.add(this, si, sheet, r, c, edited.rawContent.substring(1));
            if (graph.hasArrays) return false;
        }
        Set<Long> seeds = new HashSet<>(graph.volatileCells);
        seeds.add(me);
        Set<Long> aff = graph.affected(seeds);

        List<Object[]> work = new ArrayList<>(aff.size());
        // cells still waiting from earlier edits count as stale too, in case something calculated now reads them
        Set<Cell> st = pendingCells(wb);
        boolean[] sheetTouched = new boolean[wb.sheets.size()];
        for (Long p : aff) {
            int s = DepGraph.sheetOf(p);
            if (s >= wb.sheets.size()) return false;
            Sheet sh = wb.sheets.get(s);
            int rr = DepGraph.rowOf(p), cc = DepGraph.colOf(p);
            Cell cell = sh.getIfPresent(rr, cc);
            if (cell == null) continue;
            st.add(cell);
            // only the edited sheet is calculated now; the others when they are shown
            if (sh == sheet) work.add(new Object[]{sh, cell, rr, cc});
            else sh.pending.add(Sheet.key(rr, cc));
        }
        sheetTouched[si] = true;
        visiting = Collections.newSetFromMap(new IdentityHashMap<Cell, Boolean>());
        done = Collections.newSetFromMap(new IdentityHashMap<Cell, Boolean>());
        stale = st;
        trust = false;
        spilled = false;
        ranges = new HashMap<>();
        try {
            for (Object[] o : work) {
                try {
                    evalCell((Sheet) o[0], (Cell) o[1], (Integer) o[2], (Integer) o[3]);
                } catch (FormulaError ignored) {
                    // cycle: the cell carries its own error
                }
            }
        } finally {
            stale = null;
            ranges = null;
        }
        if (spilled) { // an implicit array appeared: values may spill, take the safe full path from now on
            graph.hasArrays = true;
            return false;
        }
        for (int i = 0; i < sheetTouched.length; i++) if (sheetTouched[i]) wb.sheets.get(i).touch();
        forgetDone(wb);
        return true;
    }

    private static Set<Cell> pendingCells(Workbook w) {
        Set<Cell> st = Collections.newSetFromMap(new IdentityHashMap<Cell, Boolean>());
        for (Sheet s : w.sheets) {
            if (s.pending.isEmpty()) continue;
            for (Long k : s.pending) {
                Cell c = s.getIfPresent(Sheet.rowOf(k), Sheet.colOf(k));
                if (c != null) st.add(c);
            }
        }
        return st;
    }

    /** Takes the cells that have just been calculated off the waiting lists. */
    private void forgetDone(Workbook w) {
        for (Sheet s : w.sheets) {
            if (s.pending.isEmpty()) continue;
            boolean changed = false;
            for (java.util.Iterator<Long> it = s.pending.iterator(); it.hasNext(); ) {
                long k = it.next();
                Cell c = s.getIfPresent(Sheet.rowOf(k), Sheet.colOf(k));
                if (c == null || done.contains(c)) {
                    it.remove();
                    changed = true;
                }
            }
            if (changed) s.touch();
        }
    }

    public static boolean hasPending(Workbook w) {
        for (Sheet s : w.sheets) if (!s.pending.isEmpty()) return true;
        return false;
    }

    /** Receives the share of the waiting cells that has been calculated, 0-100. */
    public interface Step {
        void at(int percent);
    }

    /** Calculates the cells waiting on one sheet, or on every sheet when {@code only} is null. */
    public void calculatePending(Workbook w, Sheet only, Step progress) {
        wb = w;
        List<Object[]> work = new ArrayList<>();
        for (Sheet s : w.sheets) {
            if (only != null && s != only || s.pending.isEmpty()) continue;
            for (Long k : new ArrayList<>(s.pending)) {
                int r = Sheet.rowOf(k), c = Sheet.colOf(k);
                Cell cell = s.getIfPresent(r, c);
                if (cell != null && cell.isFormula()) work.add(new Object[]{s, cell, r, c});
                else s.pending.remove(k);
            }
        }
        if (work.isEmpty()) return;
        visiting = Collections.newSetFromMap(new IdentityHashMap<Cell, Boolean>());
        done = Collections.newSetFromMap(new IdentityHashMap<Cell, Boolean>());
        stale = pendingCells(w);
        trust = false;
        spilled = false;
        ranges = new HashMap<>();
        try {
            int n = 0;
            for (Object[] o : work) {
                try {
                    evalCell((Sheet) o[0], (Cell) o[1], (Integer) o[2], (Integer) o[3]);
                } catch (FormulaError ignored) {
                    // cycle: the cell carries its own error
                }
                if (progress != null && (++n & 127) == 0) progress.at(100 * n / work.size());
            }
        } finally {
            stale = null;
            ranges = null;
        }
        if (spilled) {
            recalculate(w);
            return;
        }
        forgetDone(w);
    }
}
