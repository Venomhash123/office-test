package com.officelite.app.core;

import java.util.ArrayList;
import java.util.List;

/** A data-validation rule applied to one or more ranges of a sheet. */
public final class DataValidation {
    public static final int T_ANY = 0, T_WHOLE = 1, T_DECIMAL = 2, T_LIST = 3, T_DATE = 4, T_TIME = 5, T_LENGTH = 6, T_CUSTOM = 7;
    public static final int OP_BETWEEN = 0, OP_NOT_BETWEEN = 1, OP_EQ = 2, OP_NE = 3, OP_GT = 4, OP_LT = 5, OP_GE = 6, OP_LE = 7;
    public static final int E_STOP = 0, E_WARNING = 1, E_INFO = 2;

    public final List<int[]> ranges = new ArrayList<>();
    public int type = T_ANY;
    public int op = OP_BETWEEN;
    /** Operands: a number / date / time text, a formula starting with '=', or for lists "a,b,c" or "=range". */
    public String f1 = "", f2 = "";
    public boolean allowBlank = true;
    public boolean dropdown = true;
    public boolean showInput = true, showError = true;
    public int errorStyle = E_STOP;
    public String errTitle = "", errMsg = "", inTitle = "", inMsg = "";

    public DataValidation copy() {
        DataValidation v = new DataValidation();
        for (int[] r : ranges) v.ranges.add(r.clone());
        v.type = type;
        v.op = op;
        v.f1 = f1;
        v.f2 = f2;
        v.allowBlank = allowBlank;
        v.dropdown = dropdown;
        v.showInput = showInput;
        v.showError = showError;
        v.errorStyle = errorStyle;
        v.errTitle = errTitle;
        v.errMsg = errMsg;
        v.inTitle = inTitle;
        v.inMsg = inMsg;
        return v;
    }

    public String key() {
        StringBuilder sb = new StringBuilder();
        for (int[] r : ranges) sb.append(java.util.Arrays.toString(r));
        return sb.append(type).append(op).append(f1).append('|').append(f2).append(allowBlank).append(dropdown)
                .append(showInput).append(showError).append(errorStyle).append(errTitle).append('|').append(errMsg)
                .append('|').append(inTitle).append('|').append(inMsg).toString();
    }

    public boolean covers(int row, int col) {
        for (int[] r : ranges) {
            if (row >= r[0] && row <= r[2] && col >= r[1] && col <= r[3]) return true;
        }
        return false;
    }

    /** The cell the relative references of the formulas are written for (top-left of the first range). */
    public int[] anchor() {
        return ranges.isEmpty() ? new int[]{0, 0} : new int[]{ranges.get(0)[0], ranges.get(0)[1]};
    }

    public boolean isListFromRange() {
        return type == T_LIST && f1.startsWith("=");
    }

    // ---------------- checking ----------------

    private String shifted(String f, int row, int col) {
        if (!f.startsWith("=")) return f;
        int[] a = anchor();
        if (a[0] == row && a[1] == col) return f;
        return FormulaShifter.shift(f, row - a[0], col - a[1]);
    }

    /** Value of an operand (number, date, time, or formula), NaN if it cannot be worked out. */
    private double operand(String f, Workbook wb, FormulaEngine eng, Sheet sh, int row, int col) {
        if (f == null || f.trim().isEmpty()) return Double.NaN;
        String t = shifted(f.trim(), row, col);
        if (t.startsWith("=")) {
            try {
                Object v = eng.evaluate(wb, sh, row, col, t.substring(1));
                if (v instanceof Double) return (Double) v;
                if (v instanceof Boolean) return ((Boolean) v) ? 1 : 0;
                Double d = DataFilter.parseNumber(String.valueOf(v));
                return d == null ? Double.NaN : d;
            } catch (RuntimeException e) {
                return Double.NaN;
            }
        }
        Double d = DataFilter.parseNumber(t);
        return d == null ? Double.NaN : d;
    }

    /** The allowed items of a list rule, as display text. */
    public List<String> listItems(Workbook wb, FormulaEngine eng, Sheet sh, int row, int col) {
        List<String> out = new ArrayList<>();
        if (f1 == null || f1.isEmpty()) return out;
        if (f1.startsWith("=")) {
            try {
                for (Object o : eng.evaluateList(wb, sh, row, col, shifted(f1, row, col).substring(1))) {
                    if (o == null) continue;
                    String s = o instanceof Double ? FormulaEngine.general((Double) o) : String.valueOf(o);
                    if (!s.isEmpty()) out.add(s);
                }
            } catch (RuntimeException e) {
                // bad source: empty list
            }
        } else {
            for (String p : f1.split(",")) {
                String s = p.trim();
                if (!s.isEmpty()) out.add(s);
            }
        }
        return out;
    }

    /**
     * Checks a candidate value. value is Double, Boolean, String or null (blank). For existing cells and typed
     * entries alike.
     */
    public boolean ok(Workbook wb, FormulaEngine eng, Sheet sh, int row, int col, Object value) {
        if (type == T_ANY) return true;
        boolean blank = value == null || (value instanceof String && ((String) value).isEmpty());
        if (blank) return allowBlank;
        switch (type) {
            case T_LIST: {
                String s = value instanceof Double ? FormulaEngine.general((Double) value)
                        : value instanceof Boolean ? (((Boolean) value) ? "TRUE" : "FALSE") : String.valueOf(value);
                boolean literal = !f1.startsWith("=");
                for (String it : listItems(wb, eng, sh, row, col)) {
                    if (literal ? it.equals(s) : it.equalsIgnoreCase(s)) return true;
                }
                return false;
            }
            case T_CUSTOM: {
                if (f1 == null || f1.isEmpty()) return true;
                try {
                    Object r = eng.evaluate(wb, sh, row, col, shifted(f1, row, col).substring(f1.startsWith("=") ? 1 : 0));
                    if (r instanceof Boolean) return (Boolean) r;
                    if (r instanceof Double) return (Double) r != 0;
                    return false;
                } catch (RuntimeException e) {
                    return false;
                }
            }
            case T_LENGTH: {
                String s = value instanceof Double ? FormulaEngine.general((Double) value) : String.valueOf(value);
                return compare(s.length(), operand(f1, wb, eng, sh, row, col), operand(f2, wb, eng, sh, row, col));
            }
            default:
        }
        if (!(value instanceof Double)) return false;
        double x = (Double) value;
        if (type == T_WHOLE && Math.abs(x - Math.rint(x)) > 1e-9) return false;
        return compare(x, operand(f1, wb, eng, sh, row, col), operand(f2, wb, eng, sh, row, col));
    }

    private boolean compare(double x, double a, double b) {
        if (Double.isNaN(a)) return true; // incomplete rule: nothing to enforce
        switch (op) {
            case OP_BETWEEN: return !Double.isNaN(b) && x >= a - 1e-12 && x <= b + 1e-12;
            case OP_NOT_BETWEEN: return !Double.isNaN(b) && (x < a - 1e-12 || x > b + 1e-12);
            case OP_EQ: return Math.abs(x - a) < 1e-9;
            case OP_NE: return Math.abs(x - a) >= 1e-9;
            case OP_GT: return x > a;
            case OP_LT: return x < a;
            case OP_GE: return x >= a - 1e-12;
            case OP_LE: return x <= a + 1e-12;
            default: return true;
        }
    }

    /** Value of an already-stored cell, for "circle invalid data". */
    public static Object valueOf(Cell c) {
        if (c.isEmpty()) return null;
        if (c.error != null) return c.error;
        if (c.isBool) return c.computedNumber != 0;
        if (c.isNumeric) return c.computedNumber;
        return c.displayText();
    }

    /** Default message when the rule has no custom error text. */
    public String defaultError() {
        switch (type) {
            case T_LIST: return "The value is not in the list.";
            case T_WHOLE: return "Enter a whole number" + describe() + ".";
            case T_DECIMAL: return "Enter a number" + describe() + ".";
            case T_DATE: return "Enter a date" + describe() + ".";
            case T_TIME: return "Enter a time" + describe() + ".";
            case T_LENGTH: return "The text length must be" + describe() + ".";
            default: return "This value doesn't match the data validation rules for this cell.";
        }
    }

    private String describe() {
        String[] w = {" between " + f1 + " and " + f2, " not between " + f1 + " and " + f2, " equal to " + f1,
                " not equal to " + f1, " greater than " + f1, " less than " + f1, " greater than or equal to " + f1,
                " less than or equal to " + f1};
        return op >= 0 && op < w.length ? w[op] : "";
    }
}
