package com.officelite.app.core;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Evaluates every formula in a workbook.
 *
 * Operators: + - * / ^ % comparisons (= <> < > <= >=), parentheses.
 * References: A1, $A$1, A1:B5, Sheet2!A1, 'My Sheet'!A1:B3.
 * Functions: SUM AVERAGE COUNT COUNTA MIN MAX PRODUCT MEDIAN IF IFERROR AND OR NOT
 * SUMIF COUNTIF ROUND ABS SQRT INT SIGN POWER MOD LN LOG10 EXP PI TODAY NOW
 * DATE YEAR MONTH DAY.
 * Phase 2: text (& operator, LEFT RIGHT MID UPPER LOWER PROPER TRIM CONCAT SUBSTITUTE REPT TEXT LEN FIND SEARCH),
 * lookups (VLOOKUP HLOOKUP INDEX MATCH CHOOSE), SUMIFS COUNTIFS AVERAGEIF SUMPRODUCT LARGE SMALL etc.
 * Errors: #DIV/0! #REF! #NAME? #VALUE! #NUM! #CIRCULAR! #ERROR! #N/A
 */
public class FormulaEngine {

    private static final Pattern FUNC = Pattern.compile("^([A-Z][A-Z0-9.]*)\\s*\\(");
    private static final Pattern SHEETPFX = Pattern.compile("^(?:'((?:[^']|'')+)'|([A-Z_][A-Z0-9_.]*))!");
    private static final Pattern CELL = Pattern.compile("^\\$?([A-Z]{1,3})\\$?([0-9]+)(?![A-Z0-9_(])");
    private static final Pattern RANGE = Pattern.compile(
            "^\\$?([A-Z]{1,3})\\$?([0-9]+):\\$?([A-Z]{1,3})\\$?([0-9]+)(?![A-Z0-9_(])");
    private static final Pattern COLRANGE = Pattern.compile(
            "^\\$?([A-Z]{1,3}):\\$?([A-Z]{1,3})(?![A-Z0-9_(])");
    private static final Pattern ROWRANGE = Pattern.compile(
            "^\\$?([0-9]+):\\$?([0-9]+)(?![A-Z0-9_(.])");
    private static final Pattern NUMBER = Pattern.compile("^(?:[0-9]+\\.?[0-9]*|\\.[0-9]+)(?:E[+-]?[0-9]+)?");
    public static final Pattern NUMERIC_TEXT =
            Pattern.compile("^[-+]?(?:[0-9]+\\.?[0-9]*|\\.[0-9]+)(?:[eE][-+]?[0-9]+)?$");

    public static class FormulaError extends RuntimeException {
        public FormulaError(String code) {
            super(code);
        }
    }

    private static final Object BLANK = new Object();
    private static final Set<String> POLY = new java.util.HashSet<>(java.util.Arrays.asList(
            "IF", "IFERROR", "CHOOSE", "VLOOKUP", "HLOOKUP", "INDEX", "LEFT", "RIGHT", "MID", "UPPER",
            "LOWER", "PROPER", "TRIM", "CONCAT", "CONCATENATE", "SUBSTITUTE", "REPT", "TEXT"));

    private Workbook wb;
    private Set<Cell> visiting;
    private Set<Cell> done;

    public void recalculate(Sheet sheet) {
        Workbook w = new Workbook(true);
        w.sheets.add(sheet);
        recalculate(w);
    }

    public void recalculate(Workbook workbook) {
        wb = workbook;
        visiting = Collections.newSetFromMap(new IdentityHashMap<Cell, Boolean>());
        done = Collections.newSetFromMap(new IdentityHashMap<Cell, Boolean>());
        for (Sheet s : wb.sheets) {
            for (Long k : s.snapshotKeys()) {
                Cell c = s.getIfPresent(Sheet.rowOf(k), Sheet.colOf(k));
                if (c != null) {
                    try {
                        evalCell(s, c);
                    } catch (FormulaError ignored) {
                        // only thrown for cycles detected on a dependency; the cell has its own error
                    }
                }
            }
            s.touch(); // computed values changed: drop cached conditional-format statistics
        }
    }

    private boolean trust;

    /** Evaluates an expression (no leading '=') against already-computed cells. Used by conditional formats. */
    public Object evaluate(Workbook workbook, Sheet sheet, String expr) {
        wb = workbook;
        boolean old = trust;
        trust = true;
        try {
            return new Parser(sheet, expr).parseTopAny();
        } finally {
            trust = old;
        }
    }

    private void evalCell(Sheet sheet, Cell cell) {
        if (trust) return;
        if (done.contains(cell)) return;
        if (visiting.contains(cell)) throw new FormulaError("#CIRCULAR!");
        cell.error = null;

        if (!cell.isFormula()) {
            String t = cell.rawContent.trim();
            if (cell.isEmpty()) {
                cell.isNumeric = false;
                cell.computedText = "";
                cell.computedNumber = 0;
            } else if (cell.format == CellFormat.TEXT) {
                cell.isNumeric = false;
                cell.computedText = cell.rawContent;
                cell.computedNumber = 0;
            } else if (NUMERIC_TEXT.matcher(t).matches()) {
                cell.computedNumber = Double.parseDouble(t);
                cell.isNumeric = true;
                cell.computedText = formatCell(cell.computedNumber, cell);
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
            done.add(cell);
            return;
        }

        visiting.add(cell);
        try {
            Parser p = new Parser(sheet, cell.rawContent.substring(1));
            Object res = p.parseTopAny();
            if (res instanceof String) {
                cell.computedNumber = 0;
                cell.isNumeric = false;
                cell.computedText = (String) res;
            } else {
                double value = res instanceof Double ? (Double) res : 0;
                cell.computedNumber = value;
                cell.isNumeric = true;
                cell.computedText = formatCell(value, cell);
            }
        } catch (FormulaError fe) {
            applyError(cell, fe.getMessage());
        } catch (RuntimeException re) {
            applyError(cell, "#ERROR!");
        } finally {
            visiting.remove(cell);
            done.add(cell);
        }
    }

    private static boolean isDateLike(Cell c) {
        return c.format == CellFormat.DATE || c.format == CellFormat.TIME
                || (c.format == CellFormat.CUSTOM && NumFmt.isDateCode(c.numFmt));
    }

    private void applyError(Cell cell, String code) {
        if (cell.importedCache != null && ("#NAME?".equals(code)
                || ("#VALUE!".equals(code) || "#ERROR!".equals(code)) && cell.rawContent.indexOf('{') >= 0)) {
            String v = cell.importedCache;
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
        cell.error = code;
        cell.computedText = code;
        cell.isNumeric = false;
        cell.computedNumber = 0;
    }

    // ---------------- number formatting ----------------

    /** Display text of a number using the cell's number format. */
    public static String formatCell(double value, Cell cell) {
        if (cell.format == CellFormat.CUSTOM) return NumFmt.format(value, cell.numFmt);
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

    // ---------------- parser ----------------

    private static final class Rect {
        Sheet sh;
        int r1, c1, r2, c2;
    }

    private class Parser {
        final Sheet sheet;
        final String src;
        int pos = 0;
        int skip = 0;

        final String orig;

        Parser(Sheet sheet, String body) {
            this.sheet = sheet;
            this.orig = body;
            StringBuilder u = new StringBuilder(body.length());
            for (int i = 0; i < body.length(); i++) u.append(Character.toUpperCase(body.charAt(i)));
            this.src = u.toString();
        }

        boolean atEnd() {
            return pos >= src.length();
        }

        void ws() {
            while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) pos++;
        }

        char peek() {
            return pos < src.length() ? src.charAt(pos) : '\0';
        }

        void expect(char c) {
            ws();
            if (peek() != c) throw new FormulaError("#ERROR!");
            pos++;
        }

        double err(String code) {
            if (skip > 0) return 0;
            throw new FormulaError(code);
        }

        double parseTop() {
            double v = parseExpr();
            ws();
            if (!atEnd()) throw new FormulaError("#ERROR!");
            if (Double.isNaN(v) || Double.isInfinite(v)) throw new FormulaError("#NUM!");
            return v;
        }

        double parseExpr() {
            double left;
            int saveExpr = pos;
            Object tl = atom("<>=");
            if (tl != null) {
                left = compareObjects(tl);
            } else {
                pos = saveExpr;
                left = parseSum();
            }
            while (true) {
                ws();
                String op = null;
                if (src.startsWith("<>", pos)) op = "<>";
                else if (src.startsWith("<=", pos)) op = "<=";
                else if (src.startsWith(">=", pos)) op = ">=";
                else if (peek() == '<') op = "<";
                else if (peek() == '>') op = ">";
                else if (peek() == '=') op = "=";
                if (op == null) return left;
                pos += op.length();
                double right = parseSum();
                boolean r;
                switch (op) {
                    case "<>": r = left != right; break;
                    case "<=": r = left <= right; break;
                    case ">=": r = left >= right; break;
                    case "<": r = left < right; break;
                    case ">": r = left > right; break;
                    default: r = left == right;
                }
                left = r ? 1 : 0;
            }
        }

        double parseSum() {
            double v = parseTerm();
            ws();
            while (peek() == '+' || peek() == '-') {
                char op = src.charAt(pos++);
                double rhs = parseTerm();
                v = op == '+' ? v + rhs : v - rhs;
                ws();
            }
            return v;
        }

        double parseTerm() {
            double v = parsePower();
            ws();
            while (peek() == '*' || peek() == '/') {
                char op = src.charAt(pos++);
                double rhs = parsePower();
                if (op == '*') {
                    v = v * rhs;
                } else if (rhs == 0) {
                    v = err("#DIV/0!");
                } else {
                    v = v / rhs;
                }
                ws();
            }
            return v;
        }

        double parsePower() {
            double v = parseUnary();
            ws();
            while (peek() == '^') {
                pos++;
                v = Math.pow(v, parseUnary());
                ws();
            }
            return v;
        }

        double parseUnary() {
            ws();
            if (peek() == '-') {
                pos++;
                return -parseUnary();
            }
            if (peek() == '+') {
                pos++;
                return parseUnary();
            }
            double v = parsePrimary();
            ws();
            while (peek() == '%') {
                pos++;
                v /= 100;
                ws();
            }
            return v;
        }

        double parsePrimary() {
            ws();
            if (atEnd()) throw new FormulaError("#ERROR!");
            char c = peek();
            if (c == '(') {
                pos++;
                double v = parseExpr();
                expect(')');
                return v;
            }
            if (c == '"') throw new FormulaError("#VALUE!");
            if (c == '#') throw new FormulaError("#REF!");
            String rest = src.substring(pos);
            Matcher nm = NUMBER.matcher(rest);
            if (nm.find()) {
                pos += nm.end();
                return Double.parseDouble(nm.group());
            }
            Matcher fm = FUNC.matcher(rest);
            if (fm.find()) {
                pos += fm.end();
                double v = evalFunction(fm.group(1));
                expect(')');
                return v;
            }
            Sheet target = sheet;
            Matcher sm = SHEETPFX.matcher(rest);
            if (sm.find()) {
                target = resolveSheet(sm);
                pos += sm.end();
                rest = src.substring(pos);
            }
            Matcher cm = CELL.matcher(rest);
            if (cm.find()) {
                pos += cm.end();
                return refValue(target, Integer.parseInt(cm.group(2)) - 1, Sheet.lettersToCol(cm.group(1)));
            }
            if (rest.startsWith("TRUE") && !Character.isLetterOrDigit(rest.length() > 4 ? rest.charAt(4) : ' ')) {
                pos += 4;
                return 1;
            }
            if (rest.startsWith("FALSE") && !Character.isLetterOrDigit(rest.length() > 5 ? rest.charAt(5) : ' ')) {
                pos += 5;
                return 0;
            }
            throw new FormulaError("#NAME?");
        }

        Sheet resolveSheet(Matcher sm) {
            String name = sm.group(1) != null ? sm.group(1).replace("''", "'") : sm.group(2);
            Sheet s = wb.find(name);
            if (s == null) throw new FormulaError("#REF!");
            return s;
        }

        double refValue(Sheet target, int row, int col) {
            if (skip > 0) return 0;
            if (row < 0 || col < 0 || row >= target.rowCount || col >= target.colCount) {
                throw new FormulaError("#REF!");
            }
            Cell c = target.getIfPresent(row, col);
            if (c == null || c.isEmpty()) return 0;
            evalCell(target, c);
            if (c.error != null) throw new FormulaError(c.error);
            if (!c.isNumeric) throw new FormulaError("#VALUE!");
            return c.computedNumber;
        }

        // ---- ranges ----

        /** Parses a range (optionally sheet-prefixed) or a single cell at pos; null if neither. */
        Rect tryRange() {
            int save = pos;
            ws();
            Sheet target = sheet;
            Matcher sm = SHEETPFX.matcher(src.substring(pos));
            if (sm.find()) {
                target = resolveSheet(sm);
                pos += sm.end();
            }
            String rest = src.substring(pos);
            Matcher rm = RANGE.matcher(rest);
            if (rm.find()) {
                pos += rm.end();
                return rect(target, rm.group(1), rm.group(2), rm.group(3), rm.group(4));
            }
            Matcher colm = COLRANGE.matcher(rest);
            if (colm.find()) {
                pos += colm.end();
                return rect(target, colm.group(1), "1", colm.group(2), String.valueOf(target.rowCount));
            }
            Matcher rowm = ROWRANGE.matcher(rest);
            if (rowm.find()) {
                pos += rowm.end();
                return rect(target, "A", rowm.group(1), Sheet.colToLetters(target.colCount - 1), rowm.group(2));
            }
            Matcher cm = CELL.matcher(rest);
            if (cm.find()) {
                int after = pos + cm.end();
                int p = after;
                while (p < src.length() && Character.isWhitespace(src.charAt(p))) p++;
                char nx = p < src.length() ? src.charAt(p) : ')';
                if (nx == ',' || nx == ')') {
                    pos = after;
                    return rect(target, cm.group(1), cm.group(2), cm.group(1), cm.group(2));
                }
            }
            pos = save;
            return null;
        }

        Rect rect(Sheet t, String l1, String n1, String l2, String n2) {
            Rect r = new Rect();
            r.sh = t;
            int ca = Sheet.lettersToCol(l1), cb = Sheet.lettersToCol(l2);
            int ra = Integer.parseInt(n1) - 1, rb = Integer.parseInt(n2) - 1;
            r.r1 = Math.min(ra, rb);
            r.r2 = Math.max(ra, rb);
            r.c1 = Math.min(ca, cb);
            r.c2 = Math.max(ca, cb);
            if (r.r1 < 0 || r.c1 < 0 || r.r2 >= t.rowCount || r.c2 >= t.colCount) {
                if (skip == 0) throw new FormulaError("#REF!");
                r.r1 = r.c1 = 0;
                r.r2 = r.c2 = -1;
            }
            // Huge ranges (A:A, 1:1, A1:XFD1048576): only the used area can hold data.
            if ((long) (r.r2 - r.r1 + 1) * (r.c2 - r.c1 + 1) > 200_000L) {
                r.r2 = Math.min(r.r2, Math.max(r.r1, t.usedMaxRow()));
                r.c2 = Math.min(r.c2, Math.max(r.c1, t.usedMaxCol()));
            }
            return r;
        }

        /** Collects numeric values (text ignored) or, if countText, 1.0 per non-empty cell. */
        void addRange(List<Double> out, Rect r, boolean countText) {
            if (skip > 0) return;
            for (int row = r.r1; row <= r.r2; row++) {
                for (int col = r.c1; col <= r.c2; col++) {
                    Cell c = r.sh.getIfPresent(row, col);
                    if (c == null || c.isEmpty()) continue;
                    evalCell(r.sh, c);
                    if (c.error != null) {
                        if (countText) {
                            out.add(1.0);
                            continue;
                        }
                        throw new FormulaError(c.error);
                    }
                    if (c.isNumeric) out.add(c.computedNumber);
                    else if (countText) out.add(1.0);
                }
            }
        }

        List<Double> parseArgList(boolean countText) {
            List<Double> out = new ArrayList<>();
            ws();
            if (peek() == ')') return out;
            while (true) {
                Rect r = tryRange();
                if (r != null) addRange(out, r, countText);
                else out.add(parseExpr());
                ws();
                if (peek() == ',') {
                    pos++;
                    continue;
                }
                return out;
            }
        }

        Rect requireRange() {
            Rect r = tryRange();
            if (r == null) {
                ws();
                // single cell followed by something else, e.g. A1 handled above; otherwise invalid
                throw new FormulaError("#VALUE!");
            }
            return r;
        }

        // ---- functions ----

        double evalBranch(boolean evaluate) {
            if (!evaluate) skip++;
            try {
                return parseExpr();
            } finally {
                if (!evaluate) skip--;
            }
        }

        double evalFunction(String name) {
            switch (name) {
                case "SUMIF": case "COUNTIF": case "AVERAGEIF": case "SUMIFS": case "COUNTIFS":
                    return condAgg(name);
                case "SUM": case "AVERAGE": case "COUNT": case "MIN": case "MAX":
                case "PRODUCT": case "MEDIAN":
                    return reduce(name, parseArgList(false));
                case "COUNTA":
                    return parseArgList(true).size();
                case "AND": case "OR": {
                    List<Double> a = parseArgList(false);
                    boolean and = name.equals("AND");
                    boolean res = and;
                    for (double d : a) {
                        if (and) res = res && d != 0;
                        else res = res || d != 0;
                    }
                    return res ? 1 : 0;
                }
                case "NOT":
                    return one() == 0 ? 1 : 0;
                case "ABS":
                    return Math.abs(one());
                case "SQRT": {
                    double v = one();
                    return v < 0 ? err("#NUM!") : Math.sqrt(v);
                }
                case "INT":
                    return Math.floor(one());
                case "SIGN":
                    return Math.signum(one());
                case "LN": {
                    double v = one();
                    return v <= 0 ? err("#NUM!") : Math.log(v);
                }
                case "LOG10": {
                    double v = one();
                    return v <= 0 ? err("#NUM!") : Math.log10(v);
                }
                case "EXP":
                    return Math.exp(one());
                case "PI":
                    return noArgs(Math.PI);
                case "TODAY":
                    return noArgs(Math.floor(System.currentTimeMillis() / 86400000.0) + 25569);
                case "NOW":
                    return noArgs(System.currentTimeMillis() / 86400000.0 + 25569);
                case "ROUND": {
                    double[] a = two();
                    if (Double.isNaN(a[0]) || Double.isInfinite(a[0])) return err("#NUM!");
                    return new BigDecimal(a[0]).setScale((int) a[1], RoundingMode.HALF_UP).doubleValue();
                }
                case "POWER": {
                    double[] a = two();
                    return Math.pow(a[0], a[1]);
                }
                case "MOD": {
                    double[] a = two();
                    if (a[1] == 0) return err("#DIV/0!");
                    return a[0] - a[1] * Math.floor(a[0] / a[1]);
                }
                case "DATE": {
                    List<Double> a = parseArgList(false);
                    if (a.size() != 3) return err("#VALUE!");
                    long y = a.get(0).longValue(), m = a.get(1).longValue(), d = a.get(2).longValue();
                    long ym = y * 12 + (m - 1);
                    long yy = Math.floorDiv(ym, 12L), mm = Math.floorMod(ym, 12L) + 1;
                    return daysFromCivil(yy, mm, 1) + (d - 1) + 25569;
                }
                case "YEAR": case "MONTH": case "DAY": {
                    long[] ymd = civilFromDays((long) Math.floor(one()) - 25569L);
                    return name.equals("YEAR") ? ymd[0] : name.equals("MONTH") ? ymd[1] : ymd[2];
                }
                default:
                    return evalMore(name);
            }
        }

        double one() {
            List<Double> a = parseArgList(false);
            if (a.size() != 1) return err("#VALUE!");
            return a.get(0);
        }

        double[] two() {
            List<Double> a = parseArgList(false);
            if (a.size() != 2) {
                err("#VALUE!");
                return new double[]{0, 0};
            }
            return new double[]{a.get(0), a.get(1)};
        }

        double noArgs(double v) {
            ws();
            if (peek() != ')') throw new FormulaError("#ERROR!");
            return v;
        }

        double reduce(String fn, List<Double> v) {
            if (skip > 0) return 0;
            if (v.isEmpty()) {
                switch (fn) {
                    case "AVERAGE": throw new FormulaError("#DIV/0!");
                    case "MEDIAN": throw new FormulaError("#NUM!");
                    default: return 0;
                }
            }
            switch (fn) {
                case "SUM": {
                    double s = 0;
                    for (double d : v) s += d;
                    return s;
                }
                case "AVERAGE": {
                    double s = 0;
                    for (double d : v) s += d;
                    return s / v.size();
                }
                case "COUNT":
                    return v.size();
                case "MIN": {
                    double m = Double.POSITIVE_INFINITY;
                    for (double d : v) m = Math.min(m, d);
                    return m;
                }
                case "MAX": {
                    double m = Double.NEGATIVE_INFINITY;
                    for (double d : v) m = Math.max(m, d);
                    return m;
                }
                case "PRODUCT": {
                    double p = 1;
                    for (double d : v) p *= d;
                    return p;
                }
                default: { // MEDIAN
                    List<Double> s = new ArrayList<>(v);
                    Collections.sort(s);
                    int n = s.size();
                    return n % 2 == 1 ? s.get(n / 2) : (s.get(n / 2 - 1) + s.get(n / 2)) / 2;
                }
            }
        }

        // ================= text / lookup support =================

        Object parseTopAny() {
            ws();
            Object v = parseAnyConcat();
            ws();
            if (!atEnd()) throw new FormulaError("#ERROR!");
            if (v == BLANK) return 0.0;
            if (v instanceof Double) {
                double d = (Double) v;
                if (Double.isNaN(d) || Double.isInfinite(d)) throw new FormulaError("#NUM!");
            }
            return v;
        }

        char nextNonWs(int i) {
            while (i < src.length() && Character.isWhitespace(src.charAt(i))) i++;
            return i < src.length() ? src.charAt(i) : '\0';
        }

        int matchParen(int open) {
            int depth = 0;
            boolean q = false;
            for (int i = open; i < orig.length(); i++) {
                char ch = orig.charAt(i);
                if (ch == '"') {
                    q = !q;
                    continue;
                }
                if (q) continue;
                if (ch == '(') depth++;
                else if (ch == ')') {
                    depth--;
                    if (depth == 0) return i;
                }
            }
            return -1;
        }

        String literal() {
            StringBuilder sb = new StringBuilder();
            pos++; // opening quote
            while (true) {
                if (pos >= orig.length()) throw new FormulaError("#ERROR!");
                char ch = orig.charAt(pos++);
                if (ch == '"') {
                    if (pos < orig.length() && orig.charAt(pos) == '"') {
                        sb.append('"');
                        pos++;
                        continue;
                    }
                    break;
                }
                sb.append(ch);
            }
            return sb.toString();
        }

        /**
         * Parses a standalone operand (string literal, text/lookup function call or single cell)
         * if it is directly followed by one of the characters in {@code follow}; otherwise returns
         * null and leaves pos unchanged. '\0' in follow means "end of formula".
         */
        Object atom(String follow) {
            ws();
            if (atEnd()) return null;
            int save = pos;
            char c = peek();
            if (c == '"') {
                String s = literal();
                if (follow.indexOf(nextNonWs(pos)) >= 0) return s;
                pos = save;
                return null;
            }
            String rest = src.substring(pos);
            Matcher fm = FUNC.matcher(rest);
            if (fm.find()) {
                String name = fm.group(1);
                if (!POLY.contains(name)) return null;
                int open = pos + fm.end() - 1;
                int close = matchParen(open);
                if (close < 0 || follow.indexOf(nextNonWs(close + 1)) < 0) return null;
                pos += fm.end();
                Object v = evalPoly(name);
                expect(')');
                return v;
            }
            Sheet target = sheet;
            int p = pos;
            Matcher sm = SHEETPFX.matcher(rest);
            if (sm.find()) {
                target = resolveSheet(sm);
                p += sm.end();
                rest = src.substring(p);
            }
            Matcher cm = CELL.matcher(rest);
            if (cm.find()) {
                int after = p + cm.end();
                if (follow.indexOf(nextNonWs(after)) < 0) return null;
                pos = after;
                return cellObj(target, Integer.parseInt(cm.group(2)) - 1, Sheet.lettersToCol(cm.group(1)));
            }
            return null;
        }

        Object parseAny() {
            Object a = atom(",)&\0");
            if (a != null) return a;
            return parseExpr();
        }

        Object parseAnyConcat() {
            Object v = parseAny();
            ws();
            if (peek() != '&') return v;
            StringBuilder sb = new StringBuilder(str(v));
            while (peek() == '&') {
                pos++;
                sb.append(str(parseAny()));
                ws();
            }
            return sb.toString();
        }

        Object branch(boolean evaluate) {
            if (!evaluate) skip++;
            try {
                return parseAnyConcat();
            } finally {
                if (!evaluate) skip--;
            }
        }

        Object cellObj(Sheet t, int row, int col) {
            if (skip > 0) return 0.0;
            if (row < 0 || col < 0 || row >= t.rowCount || col >= t.colCount) throw new FormulaError("#REF!");
            Cell c = t.getIfPresent(row, col);
            if (c == null || c.isEmpty()) return BLANK;
            evalCell(t, c);
            if (c.error != null) throw new FormulaError(c.error);
            if (c.isNumeric) return c.computedNumber;
            return c.computedText;
        }

        /** Value of a cell for lookups: null for blank/error cells. */
        Object lookupVal(Sheet t, int row, int col) {
            Cell c = t.getIfPresent(row, col);
            if (c == null || c.isEmpty()) return null;
            evalCell(t, c);
            if (c.error != null) return null;
            return c.isNumeric ? (Object) c.computedNumber : c.computedText;
        }

        String str(Object o) {
            if (o == BLANK || o == null) return "";
            if (o instanceof Double) return General.fmt((Double) o);
            return o.toString();
        }

        double num(Object o) {
            if (o == BLANK || o == null) return 0;
            if (o instanceof Double) return (Double) o;
            String s = o.toString().trim();
            if (NUMERIC_TEXT.matcher(s).matches()) return Double.parseDouble(s);
            throw new FormulaError("#VALUE!");
        }

        double compareObjects(Object l) {
            ws();
            String op = null;
            if (src.startsWith("<>", pos)) op = "<>";
            else if (src.startsWith("<=", pos)) op = "<=";
            else if (src.startsWith(">=", pos)) op = ">=";
            else if (peek() == '<') op = "<";
            else if (peek() == '>') op = ">";
            else if (peek() == '=') op = "=";
            if (op == null) throw new FormulaError("#ERROR!");
            pos += op.length();
            Object r = parseAny();
            if (skip > 0) return 0;
            int cmp;
            if (l instanceof String || r instanceof String) {
                cmp = str(l).compareToIgnoreCase(str(r));
            } else {
                double a = num(l), b = num(r);
                cmp = a < b ? -1 : a > b ? 1 : 0;
            }
            boolean res;
            switch (op) {
                case "<>": res = cmp != 0; break;
                case "<=": res = cmp <= 0; break;
                case ">=": res = cmp >= 0; break;
                case "<": res = cmp < 0; break;
                case ">": res = cmp > 0; break;
                default: res = cmp == 0;
            }
            return res ? 1 : 0;
        }

        List<Object> anyArgs() {
            List<Object> out = new ArrayList<>();
            ws();
            if (peek() == ')') return out;
            while (true) {
                out.add(parseAnyConcat());
                ws();
                if (peek() == ',') {
                    pos++;
                    continue;
                }
                return out;
            }
        }

        void need(List<Object> a, int min, int max) {
            if (a.size() < min || a.size() > max) throw new FormulaError("#VALUE!");
        }

        // ---- functions that may return text ----

        Object evalPoly(String name) {
            switch (name) {
                case "IF": {
                    double cond = parseExpr();
                    boolean c = cond != 0;
                    expect(',');
                    Object a = branch(c);
                    Object b = 0.0;
                    ws();
                    if (peek() == ',') {
                        pos++;
                        b = branch(!c);
                    }
                    return c ? a : b;
                }
                case "IFERROR": {
                    int save = pos;
                    Object v = null;
                    boolean failed = false;
                    try {
                        v = parseAnyConcat();
                    } catch (FormulaError fe) {
                        failed = true;
                        pos = save;
                        skip++;
                        try {
                            parseAnyConcat();
                        } finally {
                            skip--;
                        }
                    }
                    expect(',');
                    Object alt = branch(failed);
                    return failed ? alt : v;
                }
                case "CHOOSE": {
                    int k = (int) parseExpr();
                    Object res = null;
                    int i = 1;
                    ws();
                    while (peek() == ',') {
                        pos++;
                        boolean pick = i == k;
                        Object v = branch(pick);
                        if (pick) res = v;
                        i++;
                        ws();
                    }
                    if (skip > 0) return 0.0;
                    if (res == null) throw new FormulaError("#VALUE!");
                    return res;
                }
                case "VLOOKUP":
                case "HLOOKUP": {
                    Object key = parseAnyConcat();
                    expect(',');
                    Rect t = requireRange();
                    expect(',');
                    int k = (int) parseExpr();
                    boolean approx = true;
                    ws();
                    if (peek() == ',') {
                        pos++;
                        approx = parseExpr() != 0;
                    }
                    if (skip > 0) return 0.0;
                    boolean vert = name.equals("VLOOKUP");
                    int span = vert ? t.c2 - t.c1 + 1 : t.r2 - t.r1 + 1;
                    if (k < 1) throw new FormulaError("#VALUE!");
                    if (k > span) throw new FormulaError("#REF!");
                    int at = findIndex(t, key, vert, approx ? 1 : 0);
                    if (at < 0) throw new FormulaError("#N/A");
                    return vert ? cellObj(t.sh, t.r1 + at, t.c1 + k - 1) : cellObj(t.sh, t.r1 + k - 1, t.c1 + at);
                }
                case "INDEX": {
                    Rect t = requireRange();
                    List<Double> ix = new ArrayList<>();
                    ws();
                    while (peek() == ',') {
                        pos++;
                        ix.add(parseExpr());
                        ws();
                    }
                    if (skip > 0) return 0.0;
                    int rows = t.r2 - t.r1 + 1, cols = t.c2 - t.c1 + 1;
                    int r, c;
                    if (ix.size() == 1) {
                        if (cols == 1) {
                            r = ix.get(0).intValue();
                            c = 1;
                        } else if (rows == 1) {
                            r = 1;
                            c = ix.get(0).intValue();
                        } else {
                            throw new FormulaError("#REF!");
                        }
                    } else if (ix.size() == 2) {
                        r = ix.get(0).intValue();
                        c = ix.get(1).intValue();
                    } else {
                        throw new FormulaError("#VALUE!");
                    }
                    if (r < 1 || c < 1) throw new FormulaError("#VALUE!");
                    if (r > rows || c > cols) throw new FormulaError("#REF!");
                    return cellObj(t.sh, t.r1 + r - 1, t.c1 + c - 1);
                }
                default:
                    break;
            }

            List<Object> a = anyArgs();
            if (skip > 0) return 0.0;
            switch (name) {
                case "LEFT": case "RIGHT": {
                    need(a, 1, 2);
                    String t = str(a.get(0));
                    int n = a.size() > 1 ? (int) num(a.get(1)) : 1;
                    if (n < 0) throw new FormulaError("#VALUE!");
                    n = Math.min(n, t.length());
                    return name.equals("LEFT") ? t.substring(0, n) : t.substring(t.length() - n);
                }
                case "MID": {
                    need(a, 3, 3);
                    String t = str(a.get(0));
                    int start = (int) num(a.get(1)), n = (int) num(a.get(2));
                    if (start < 1 || n < 0) throw new FormulaError("#VALUE!");
                    if (start > t.length()) return "";
                    return t.substring(start - 1, Math.min(t.length(), start - 1 + n));
                }
                case "UPPER":
                    need(a, 1, 1);
                    return str(a.get(0)).toUpperCase(Locale.ROOT);
                case "LOWER":
                    need(a, 1, 1);
                    return str(a.get(0)).toLowerCase(Locale.ROOT);
                case "PROPER": {
                    need(a, 1, 1);
                    String t = str(a.get(0));
                    StringBuilder sb = new StringBuilder();
                    boolean startWord = true;
                    for (int i = 0; i < t.length(); i++) {
                        char ch = t.charAt(i);
                        if (Character.isLetter(ch)) {
                            sb.append(startWord ? Character.toUpperCase(ch) : Character.toLowerCase(ch));
                            startWord = false;
                        } else {
                            sb.append(ch);
                            startWord = true;
                        }
                    }
                    return sb.toString();
                }
                case "TRIM":
                    need(a, 1, 1);
                    return str(a.get(0)).trim().replaceAll(" {2,}", " ");
                case "CONCAT": case "CONCATENATE": {
                    StringBuilder sb = new StringBuilder();
                    for (Object o : a) sb.append(str(o));
                    return sb.toString();
                }
                case "SUBSTITUTE": {
                    need(a, 3, 4);
                    String t = str(a.get(0)), from = str(a.get(1)), to = str(a.get(2));
                    if (from.isEmpty()) return t;
                    if (a.size() == 4) {
                        int which = (int) num(a.get(3)), seen = 0, from0 = 0;
                        int idx;
                        while ((idx = t.indexOf(from, from0)) >= 0) {
                            seen++;
                            if (seen == which) return t.substring(0, idx) + to + t.substring(idx + from.length());
                            from0 = idx + from.length();
                        }
                        return t;
                    }
                    return t.replace(from, to);
                }
                case "REPT": {
                    need(a, 2, 2);
                    int n = (int) num(a.get(1));
                    if (n < 0 || n > 10000) throw new FormulaError("#VALUE!");
                    StringBuilder sb = new StringBuilder();
                    String t = str(a.get(0));
                    for (int i = 0; i < n; i++) sb.append(t);
                    return sb.toString();
                }
                case "TEXT": {
                    need(a, 2, 2);
                    return textFormat(num(a.get(0)), str(a.get(1)));
                }
                default:
                    throw new FormulaError("#NAME?");
            }
        }

        /** Index (0-based) along the first column/row, or -1. mode: 0 exact, 1 largest <= key, -1 smallest >= key. */
        int findIndex(Rect t, Object key, boolean vertical, int mode) {
            if (key == BLANK) key = 0.0;
            int len = vertical ? t.r2 - t.r1 + 1 : t.c2 - t.c1 + 1;
            int best = -1;
            Object bestVal = null;
            for (int i = 0; i < len; i++) {
                Object v = vertical ? lookupVal(t.sh, t.r1 + i, t.c1) : lookupVal(t.sh, t.r1, t.c1 + i);
                if (v == null) continue;
                Integer cmp = compareValues(v, key);
                if (cmp == null) continue;
                if (mode == 0) {
                    if (cmp == 0) return i;
                } else if (mode > 0) {
                    if (cmp <= 0) {
                        Integer vsBest = bestVal == null ? Integer.valueOf(1) : compareValues(v, bestVal);
                        if (vsBest != null && vsBest >= 0) {
                            best = i;
                            bestVal = v;
                        }
                    }
                } else {
                    if (cmp >= 0) {
                        Integer vsBest = bestVal == null ? Integer.valueOf(-1) : compareValues(v, bestVal);
                        if (vsBest != null && vsBest <= 0) {
                            best = i;
                            bestVal = v;
                        }
                    }
                }
            }
            return best;
        }

        Integer compareValues(Object a, Object b) {
            if (a instanceof Double && b instanceof Double) {
                double x = (Double) a, y = (Double) b;
                return x < y ? -1 : x > y ? 1 : 0;
            }
            if (a instanceof String && b instanceof String) {
                int c = ((String) a).compareToIgnoreCase((String) b);
                return c < 0 ? -1 : c > 0 ? 1 : 0;
            }
            return null;
        }

        String textFormat(double v, String f) {
            String lf = f.toLowerCase(Locale.ROOT);
            boolean dateLike = (lf.contains("yy") || lf.contains("dd") || lf.contains("mmm"))
                    || (lf.contains("mm") && !lf.contains("0") && !lf.contains("#"));
            if (dateLike) {
                long[] ymd = civilFromDays((long) Math.floor(v) - 25569L);
                final String[] months = {"January", "February", "March", "April", "May", "June", "July",
                        "August", "September", "October", "November", "December"};
                StringBuilder sb = new StringBuilder();
                int i = 0;
                while (i < lf.length()) {
                    char ch = lf.charAt(i);
                    int j = i;
                    while (j < lf.length() && lf.charAt(j) == ch) j++;
                    int n = j - i;
                    if (ch == 'y') {
                        sb.append(n >= 4 ? String.format(Locale.US, "%04d", ymd[0])
                                : String.format(Locale.US, "%02d", ymd[0] % 100));
                    } else if (ch == 'm') {
                        if (n == 1) sb.append(ymd[1]);
                        else if (n == 2) sb.append(String.format(Locale.US, "%02d", ymd[1]));
                        else {
                            String nm = months[(int) ymd[1] - 1];
                            sb.append(n == 3 ? nm.substring(0, 3) : nm);
                        }
                    } else if (ch == 'd') {
                        sb.append(n == 1 ? String.valueOf(ymd[2]) : String.format(Locale.US, "%02d", ymd[2]));
                    } else {
                        sb.append(f, i, j);
                    }
                    i = j;
                }
                return sb.toString();
            }
            int first = -1;
            for (int i = 0; i < f.length(); i++) {
                char ch = f.charAt(i);
                if (ch == '0' || ch == '#') {
                    first = i;
                    break;
                }
            }
            String prefix = first > 0 ? f.substring(0, first).replace("\"", "") : "";
            boolean pct = f.trim().endsWith("%");
            double x = pct ? v * 100 : v;
            int dot = f.indexOf('.');
            int dec = 0;
            if (dot >= 0) {
                for (int k = dot + 1; k < f.length(); k++) {
                    char ch = f.charAt(k);
                    if (ch == '0' || ch == '#') dec++;
                    else break;
                }
            }
            String pat = (f.contains(",") ? "%," : "%") + "." + dec + "f";
            return prefix + String.format(Locale.US, pat, x) + (pct ? "%" : "");
        }

        // ---- numeric functions added in phase 2 ----

        double evalMore(String name) {
            switch (name) {
                case "WEEKDAY": {
                    List<Double> a = parseArgList(false);
                    if (skip > 0) return 0;
                    if (a.isEmpty() || a.size() > 2) throw new FormulaError("#VALUE!");
                    int dow = (int) Math.floorMod((long) Math.floor(a.get(0)) - 1, 7L); // 0 = Sunday
                    int type = a.size() > 1 ? a.get(1).intValue() : 1;
                    if (type == 2) return (dow + 6) % 7 + 1;
                    if (type == 3) return (dow + 6) % 7;
                    return dow + 1;
                }
                case "LEN": {
                    List<Object> a = anyArgs();
                    if (skip > 0) return 0;
                    need(a, 1, 1);
                    return str(a.get(0)).length();
                }
                case "FIND": case "SEARCH": {
                    List<Object> a = anyArgs();
                    if (skip > 0) return 0;
                    need(a, 2, 3);
                    String f = str(a.get(0)), w = str(a.get(1));
                    int start = a.size() > 2 ? (int) num(a.get(2)) - 1 : 0;
                    if (start < 0 || start > w.length()) throw new FormulaError("#VALUE!");
                    int idx = name.equals("FIND") ? w.indexOf(f, start)
                            : w.toLowerCase(Locale.ROOT).indexOf(f.toLowerCase(Locale.ROOT), start);
                    if (idx < 0) throw new FormulaError("#VALUE!");
                    return idx + 1;
                }
                case "VALUE": {
                    List<Object> a = anyArgs();
                    if (skip > 0) return 0;
                    need(a, 1, 1);
                    return num(a.get(0));
                }
                case "EXACT": {
                    List<Object> a = anyArgs();
                    if (skip > 0) return 0;
                    need(a, 2, 2);
                    return str(a.get(0)).equals(str(a.get(1))) ? 1 : 0;
                }
                case "ISBLANK": case "ISNUMBER": case "ISTEXT": {
                    List<Object> a = anyArgs();
                    if (skip > 0) return 0;
                    need(a, 1, 1);
                    Object o = a.get(0);
                    if (name.equals("ISBLANK")) return o == BLANK ? 1 : 0;
                    if (name.equals("ISNUMBER")) return o instanceof Double ? 1 : 0;
                    return o instanceof String ? 1 : 0;
                }
                case "ISERROR": case "ISNA": {
                    int save = pos;
                    boolean failed = false;
                    String code = null;
                    try {
                        parseAnyConcat();
                    } catch (FormulaError fe) {
                        failed = true;
                        code = fe.getMessage();
                        pos = save;
                        skip++;
                        try {
                            parseAnyConcat();
                        } finally {
                            skip--;
                        }
                    }
                    if (skip > 0) return 0;
                    if (name.equals("ISNA")) return failed && "#N/A".equals(code) ? 1 : 0;
                    return failed ? 1 : 0;
                }
                case "ROUNDUP": case "ROUNDDOWN": {
                    double[] a = two();
                    if (skip > 0) return 0;
                    return new BigDecimal(a[0]).setScale((int) a[1],
                            name.equals("ROUNDUP") ? RoundingMode.UP : RoundingMode.DOWN).doubleValue();
                }
                case "CEILING": case "FLOOR": {
                    double[] a = two();
                    if (a[1] == 0) return 0;
                    return (name.equals("CEILING") ? Math.ceil(a[0] / a[1]) : Math.floor(a[0] / a[1])) * a[1];
                }
                case "LARGE": case "SMALL": {
                    Rect r = requireRange();
                    expect(',');
                    int k = (int) parseExpr();
                    if (skip > 0) return 0;
                    List<Double> v = new ArrayList<>();
                    addRange(v, r, false);
                    if (k < 1 || k > v.size()) throw new FormulaError("#NUM!");
                    Collections.sort(v);
                    return name.equals("SMALL") ? v.get(k - 1) : v.get(v.size() - k);
                }
                case "MATCH": {
                    Object key = parseAnyConcat();
                    expect(',');
                    Rect r = requireRange();
                    int type = 1;
                    ws();
                    if (peek() == ',') {
                        pos++;
                        type = (int) parseExpr();
                    }
                    if (skip > 0) return 0;
                    boolean vert = r.r2 > r.r1 || r.c2 == r.c1;
                    int at = findIndex(r, key, vert, type);
                    if (at < 0) throw new FormulaError("#N/A");
                    return at + 1;
                }
                case "SUMPRODUCT": {
                    List<Rect> rs = new ArrayList<>();
                    ws();
                    while (true) {
                        rs.add(requireRange());
                        ws();
                        if (peek() == ',') {
                            pos++;
                            continue;
                        }
                        break;
                    }
                    if (skip > 0) return 0;
                    Rect f = rs.get(0);
                    int h = f.r2 - f.r1 + 1, w = f.c2 - f.c1 + 1;
                    for (Rect r : rs) {
                        if (r.r2 - r.r1 + 1 != h || r.c2 - r.c1 + 1 != w) throw new FormulaError("#VALUE!");
                    }
                    double total = 0;
                    for (int i = 0; i < h; i++) {
                        for (int j = 0; j < w; j++) {
                            double prod = 1;
                            for (Rect r : rs) {
                                Object v = lookupVal(r.sh, r.r1 + i, r.c1 + j);
                                prod *= v instanceof Double ? (Double) v : 0;
                            }
                            total += prod;
                        }
                    }
                    return total;
                }
                case "COUNTBLANK": {
                    Rect r = requireRange();
                    if (skip > 0) return 0;
                    int blanks = 0;
                    for (int i = r.r1; i <= r.r2; i++) {
                        for (int j = r.c1; j <= r.c2; j++) {
                            Cell c = r.sh.getIfPresent(i, j);
                            if (c == null || c.isEmpty()) blanks++;
                        }
                    }
                    return blanks;
                }
                default:
                    if (POLY.contains(name)) {
                        Object o = evalPoly(name);
                        if (o instanceof Double) return (Double) o;
                        if (o == BLANK) return 0;
                        return num(o);
                    }
                    throw new FormulaError("#NAME?");
            }
        }

        // ---- SUMIF family ----

        String parseCrit() {
            Object o = parseAnyConcat();
            if (o instanceof String) return (String) o;
            if (o == BLANK) return "";
            return "=" + General.fmt((Double) o);
        }

        boolean critMatches(Sheet sh, int r, int c, String crit) {
            Cell cell = sh.getIfPresent(r, c);
            if (cell == null || cell.isEmpty()) return false;
            String op = "=";
            String operand = crit;
            for (String o : new String[]{">=", "<=", "<>", ">", "<", "="}) {
                if (crit.startsWith(o)) {
                    op = o;
                    operand = crit.substring(o.length());
                    break;
                }
            }
            boolean numericOperand = NUMERIC_TEXT.matcher(operand.trim()).matches();
            double opNum = numericOperand ? Double.parseDouble(operand.trim()) : 0;
            evalCell(sh, cell);
            if (cell.error != null) return false;
            if (cell.isNumeric && numericOperand) {
                double x = cell.computedNumber;
                switch (op) {
                    case ">=": return x >= opNum;
                    case "<=": return x <= opNum;
                    case "<>": return x != opNum;
                    case ">": return x > opNum;
                    case "<": return x < opNum;
                    default: return x == opNum;
                }
            }
            if (!cell.isNumeric && !numericOperand) {
                String text = cell.displayText();
                boolean eq;
                if ((operand.indexOf('*') >= 0 || operand.indexOf('?') >= 0) && (op.equals("=") || op.equals("<>"))) {
                    StringBuilder rx = new StringBuilder();
                    for (int i = 0; i < operand.length(); i++) {
                        char ch = operand.charAt(i);
                        if (ch == '*') rx.append(".*");
                        else if (ch == '?') rx.append('.');
                        else rx.append(Pattern.quote(String.valueOf(ch)));
                    }
                    eq = Pattern.compile(rx.toString(), Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(text).matches();
                } else {
                    eq = text.equalsIgnoreCase(operand);
                }
                return op.equals("=") ? eq : op.equals("<>") && !eq;
            }
            return op.equals("<>");
        }

        double condAgg(String name) {
            boolean multi = name.endsWith("IFS");
            List<Rect> ranges = new ArrayList<>();
            List<String> crits = new ArrayList<>();
            Rect value = null;
            if (multi) {
                if (name.equals("SUMIFS")) {
                    value = requireRange();
                    expect(',');
                }
                while (true) {
                    ranges.add(requireRange());
                    expect(',');
                    crits.add(parseCrit());
                    ws();
                    if (peek() == ',') {
                        pos++;
                        continue;
                    }
                    break;
                }
            } else {
                ranges.add(requireRange());
                expect(',');
                crits.add(parseCrit());
                ws();
                if (peek() == ',') {
                    pos++;
                    value = requireRange();
                }
            }
            if (skip > 0) return 0;
            Rect first = ranges.get(0);
            int h = first.r2 - first.r1 + 1, w = first.c2 - first.c1 + 1;
            for (Rect r : ranges) {
                if (r.r2 - r.r1 + 1 != h || r.c2 - r.c1 + 1 != w) throw new FormulaError("#VALUE!");
            }
            boolean needsValue = name.equals("SUMIF") || name.equals("SUMIFS") || name.equals("AVERAGEIF");
            if (needsValue && value == null) value = first;
            if (value != null && (value.r2 - value.r1 + 1 != h || value.c2 - value.c1 + 1 != w)) {
                // Excel resizes the value range from its top-left cell; do the same.
                Rect nv = new Rect();
                nv.sh = value.sh;
                nv.r1 = value.r1;
                nv.c1 = value.c1;
                nv.r2 = value.r1 + h - 1;
                nv.c2 = value.c1 + w - 1;
                value = nv;
            }
            double total = 0;
            int count = 0, numCount = 0;
            for (int i = 0; i < h; i++) {
                for (int j = 0; j < w; j++) {
                    boolean all = true;
                    for (int k = 0; k < ranges.size() && all; k++) {
                        Rect r = ranges.get(k);
                        all = critMatches(r.sh, r.r1 + i, r.c1 + j, crits.get(k));
                    }
                    if (!all) continue;
                    count++;
                    if (value != null) {
                        Cell vc = value.sh.getIfPresent(value.r1 + i, value.c1 + j);
                        if (vc != null && !vc.isEmpty()) {
                            evalCell(value.sh, vc);
                            if (vc.error == null && vc.isNumeric) {
                                total += vc.computedNumber;
                                numCount++;
                            }
                        }
                    }
                }
            }
            switch (name) {
                case "SUMIF": case "SUMIFS": return total;
                case "AVERAGEIF":
                    if (numCount == 0) throw new FormulaError("#DIV/0!");
                    return total / numCount;
                default: return count;
            }
        }
    }

    /** Tiny helper so criteria built from numbers format consistently. */
    private static final class General {
        static String fmt(double v) {
            return general(v);
        }
    }
}
