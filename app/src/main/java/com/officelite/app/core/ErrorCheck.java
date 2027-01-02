package com.officelite.app.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Error checking rules (like Excel's green triangles), fixes for them and plain-language explanations of formula errors. */
public final class ErrorCheck {
    private ErrorCheck() {
    }

    public static final int EVAL_ERROR = 1, TEXT_NUMBER = 2, INCONSISTENT = 4, OMITTED = 8, UNLOCKED = 16, EMPTY_REF = 32, CIRCULAR = 64;
    public static final int DEFAULT_RULES = EVAL_ERROR | TEXT_NUMBER | INCONSISTENT | OMITTED | UNLOCKED | CIRCULAR;
    public static final int ALL_RULES = DEFAULT_RULES | EMPTY_REF;
    public static final int[] RULE_LIST = {EVAL_ERROR, CIRCULAR, TEXT_NUMBER, INCONSISTENT, OMITTED, UNLOCKED, EMPTY_REF};

    public static final class Issue {
        public final Sheet sheet;
        public final int row, col, rule;

        public Issue(Sheet s, int r, int c, int rule) {
            sheet = s;
            row = r;
            col = c;
            this.rule = rule;
        }
    }

    public static String ruleName(int rule) {
        switch (rule) {
            case EVAL_ERROR: return "Cells containing formulas that result in an error";
            case CIRCULAR: return "Circular reference";
            case TEXT_NUMBER: return "Numbers formatted as text or preceded by an apostrophe";
            case INCONSISTENT: return "Formulas inconsistent with other formulas in the region";
            case OMITTED: return "Formulas which omit cells in a region";
            case UNLOCKED: return "Unlocked cells containing formulas";
            default: return "Formulas referring to empty cells";
        }
    }

    public static String title(int rule) {
        switch (rule) {
            case EVAL_ERROR: return "Formula error";
            case CIRCULAR: return "Circular reference";
            case TEXT_NUMBER: return "Number stored as text";
            case INCONSISTENT: return "Inconsistent formula";
            case OMITTED: return "Formula omits adjacent cells";
            case UNLOCKED: return "Unlocked cell with a formula";
            default: return "Formula refers to empty cells";
        }
    }

    // ---------------- rules ----------------

    private static final Pattern NUM = Pattern.compile("^[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?$");
    private static final Pattern RANGE_FN = Pattern.compile(
            "^=\\s*(SUM|AVERAGE|MIN|MAX|COUNT|PRODUCT)\\(\\s*\\$?([A-Za-z]{1,3})\\$?(\\d+)\\s*:\\s*\\$?([A-Za-z]{1,3})\\$?(\\d+)\\s*\\)\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern REF = Pattern.compile("(?<![A-Za-z0-9_.!'])(\\$?)([A-Za-z]{1,3})(\\$?)(\\d+)(?![A-Za-z0-9_(])");

    /** Bit mask of the enabled rules that the cell breaks (checks the user chose to ignore are left out). */
    public static int rulesAt(Workbook wb, Sheet s, int r, int c, int enabled) {
        return rulesAt(s, r, c, enabled, null);
    }

    private static int rulesAt(Sheet s, int r, int c, int enabled, Map<Long, String> seen) {
        Cell cell = s.getIfPresent(r, c);
        if (cell == null || cell.isEmpty()) return 0;
        int m = 0;
        if (cell.isFormula()) {
            if (cell.error != null) m |= "#CIRCULAR!".equals(cell.error) ? CIRCULAR : EVAL_ERROR;
            if ((enabled & INCONSISTENT) != 0 && inconsistent(s, r, c, seen)) m |= INCONSISTENT;
            if ((enabled & OMITTED) != 0 && omittedSide(s, r, c) != 0) m |= OMITTED;
            if ((enabled & UNLOCKED) != 0 && cell.unlocked()) m |= UNLOCKED;
            if ((enabled & EMPTY_REF) != 0 && refersToEmpty(s, r, c)) m |= EMPTY_REF;
        } else if (isTextNumber(cell)) {
            m |= TEXT_NUMBER;
        }
        m &= enabled;
        Integer ig = s.ignoredChecks.get(Sheet.key(r, c));
        if (ig != null) m &= ~ig;
        return m;
    }

    public static boolean isTextNumber(Cell cell) {
        if (cell.isFormula() || cell.isNumeric || cell.isBool || cell.error != null) return false;
        String t = cell.rawContent.trim();
        if (t.startsWith("'")) t = t.substring(1).trim();
        return !t.isEmpty() && NUM.matcher(t).matches();
    }

    /** The formula with every relative reference written as an offset, so equal patterns compare equal. */
    static String relative(String f, int r, int c) {
        // parsed by hand: a regex matcher per character was very slow on phones with long formulas
        int n = f.length();
        StringBuilder out = new StringBuilder(n + 16);
        boolean quoted = false;
        int i = 0;
        while (i < n) {
            char ch = f.charAt(i);
            if (ch == '"') {
                quoted = !quoted;
                out.append(ch);
                i++;
                continue;
            }
            if (quoted) {
                out.append(ch);
                i++;
                continue;
            }
            if ((ch == '$' || isLetter(ch)) && (i == 0 || !Character.isLetterOrDigit(f.charAt(i - 1)) && f.charAt(i - 1) != '_' && f.charAt(i - 1) != '.')) {
                int p = i;
                boolean absCol = f.charAt(p) == '$';
                if (absCol) p++;
                int l0 = p, col = 0;
                while (p < n && p - l0 < 3 && isLetter(f.charAt(p))) col = col * 26 + (Character.toUpperCase(f.charAt(p++)) - 'A' + 1);
                if (p > l0) {
                    boolean absRow = p < n && f.charAt(p) == '$';
                    if (absRow) p++;
                    int d0 = p, row = 0;
                    while (p < n && f.charAt(p) >= '0' && f.charAt(p) <= '9') row = Math.min(100_000_000, row * 10 + (f.charAt(p++) - '0'));
                    char next = p < n ? f.charAt(p) : ' ';
                    if (p > d0 && !isLetter(next) && next != '_' && next != '(') {
                        col--;
                        row--;
                        if (absCol) out.append('C').append(col);
                        else out.append("C[").append(col - c).append(']');
                        if (absRow) out.append('R').append(row);
                        else out.append("R[").append(row - r).append(']');
                        i = p;
                        continue;
                    }
                }
            }
            out.append(Character.toUpperCase(ch));
            i++;
        }
        return out.toString();
    }

    private static boolean isLetter(char ch) {
        return ch >= 'A' && ch <= 'Z' || ch >= 'a' && ch <= 'z';
    }

    private static int colIndex(String letters) {
        int n = 0;
        for (int i = 0; i < letters.length(); i++) n = n * 26 + (Character.toUpperCase(letters.charAt(i)) - 'A' + 1);
        return n - 1;
    }

    private static String relAt(Sheet s, int r, int c) {
        return relAt(s, r, c, null);
    }

    private static String relAt(Sheet s, int r, int c, Map<Long, String> seen) {
        if (r < 0 || c < 0) return null;
        Cell x = s.getIfPresent(r, c);
        if (x == null || !x.isFormula()) return null;
        if (seen == null) return relative(x.rawContent, r, c);
        Long k = Sheet.key(r, c);
        String v = seen.get(k);
        if (v == null) seen.put(k, v = relative(x.rawContent, r, c));
        return v;
    }

    /** A formula that differs from its two neighbours (above and below, or left and right) which agree with each other. */
    static boolean inconsistent(Sheet s, int r, int c) {
        return inconsistent(s, r, c, null);
    }

    private static boolean inconsistent(Sheet s, int r, int c, Map<Long, String> seen) {
        String me = relAt(s, r, c, seen);
        String a = relAt(s, r - 1, c, seen), b = relAt(s, r + 1, c, seen);
        if (a != null && a.equals(b) && !a.equals(me)) return true;
        String l = relAt(s, r, c - 1, seen), rt = relAt(s, r, c + 1, seen);
        return l != null && l.equals(rt) && !l.equals(me);
    }

    /** 0 none, 1 a number sits right before the range, 2 right after it (column ranges); 3 / 4 the same for row ranges. */
    static int omittedSide(Sheet s, int r, int c) {
        Cell cell = s.getIfPresent(r, c);
        Matcher m = RANGE_FN.matcher(cell.rawContent);
        if (!m.matches()) return 0;
        int c0 = colIndex(m.group(2)), r0 = Integer.parseInt(m.group(3)) - 1, c1 = colIndex(m.group(4)), r1 = Integer.parseInt(m.group(5)) - 1;
        if (c0 == c1 && r1 > r0 || c0 == c1 && r1 == r0) {
            if (isNumberConst(s, r1 + 1, c0) && !(r1 + 1 == r && c0 == c)) return 2;
            if (isNumberConst(s, r0 - 1, c0) && !(r0 - 1 == r && c0 == c)) return 1;
        } else if (r0 == r1) {
            if (isNumberConst(s, r0, c1 + 1) && !(r0 == r && c1 + 1 == c)) return 4;
            if (isNumberConst(s, r0, c0 - 1) && !(r0 == r && c0 - 1 == c)) return 3;
        }
        return 0;
    }

    private static boolean isNumberConst(Sheet s, int r, int c) {
        if (r < 0 || c < 0) return false;
        Cell x = s.getIfPresent(r, c);
        return x != null && !x.isFormula() && x.isNumeric && !x.isBool && x.error == null;
    }

    private static boolean refersToEmpty(Sheet s, int r, int c) {
        String f = s.getIfPresent(r, c).rawContent;
        Matcher m = REF.matcher(f);
        while (m.find()) {
            int before = m.start();
            if (before > 0 && f.charAt(before - 1) == ':' ) continue;
            if (m.end() < f.length() && f.charAt(m.end()) == ':') continue; // part of a range
            int cc = colIndex(m.group(2)), rr = Integer.parseInt(m.group(4)) - 1;
            Cell x = s.getIfPresent(rr, cc);
            if (x == null || x.isEmpty()) return true;
        }
        return false;
    }

    /** Every problem of the enabled rules on the sheet, in reading order (one issue per rule and cell). */
    /** Told how far a scan is (0..100). */
    public interface Progress {
        void at(int percent);
    }

    public static List<Issue> scan(Workbook wb, Sheet s, int enabled) {
        return scan(wb, s, enabled, null);
    }

    public static List<Issue> scan(Workbook wb, Sheet s, int enabled, Progress progress) {
        List<Long> keys = new ArrayList<>(s.snapshotKeys());
        Collections.sort(keys, (a, b) -> {
            int ra = Sheet.rowOf(a), rb = Sheet.rowOf(b);
            return ra != rb ? Integer.compare(ra, rb) : Integer.compare(Sheet.colOf(a), Sheet.colOf(b));
        });
        List<Issue> out = new ArrayList<>();
        Map<Long, String> seen = new HashMap<>();
        int done = 0, shown = -1;
        for (Long k : keys) {
            if (progress != null) {
                int pct = (int) (100L * done++ / Math.max(1, keys.size()));
                if (pct != shown) progress.at(shown = pct);
            }
            int r = Sheet.rowOf(k), c = Sheet.colOf(k);
            int m = rulesAt(s, r, c, enabled, seen);
            if (m == 0) continue;
            for (int rule : RULE_LIST) if ((m & rule) != 0) out.add(new Issue(s, r, c, rule));
        }
        return out;
    }

    // ---------------- messages ----------------

    public static String message(Workbook wb, Issue is) {
        Cell cell = is.sheet.getIfPresent(is.row, is.col);
        switch (is.rule) {
            case EVAL_ERROR:
            case CIRCULAR:
                return cell == null ? "" : explain(wb, is.sheet, is.row, is.col);
            case TEXT_NUMBER:
                return "This number is stored as text, so formulas such as SUM ignore it. Convert it to a number.";
            case INCONSISTENT:
                return "This formula does not follow the pattern of the formulas next to it. If that is on purpose, ignore the error; otherwise copy the pattern.";
            case OMITTED:
                return "The formula leaves out a neighbouring cell that holds a number. Extend the range if it should be counted.";
            case UNLOCKED:
                return "This cell has a formula but is unlocked, so it can be changed when the sheet is protected.";
            default:
                return "The formula refers to a cell that is empty.";
        }
    }

    /** What an error value means and what to do about it, in plain words. Names the exact cause when it can be found. */
    public static String explain(Workbook wb, Sheet s, int r, int c) {
        Cell cell = s.getIfPresent(r, c);
        if (cell == null || cell.error == null) return "";
        String e = cell.error;
        String formula = cell.isFormula() && !(s.protection != null && cell.formulaHidden()) ? cell.rawContent : "";
        switch (e) {
            case "#DIV/0!":
                return "#DIV/0! - the formula divides by zero or by an empty cell. Check that the divisor is not 0 or blank, or write =IFERROR(" + strip(formula) + ", 0).";
            case "#VALUE!":
                return "#VALUE! - a value has the wrong type, for example text where a number is needed, or a whole range where a single value is needed. Check the cells the formula uses.";
            case "#REF!":
                return "#REF! - the formula refers to a cell that no longer exists (it was deleted, or rows/columns were removed). Retype the reference.";
            case "#NAME?": {
                String d = FormulaCheck.unknownNames(formula);
                return "#NAME? - " + (d.isEmpty() ? "the formula uses a name or function the app does not know. Check the spelling." : d);
            }
            case "#NUM!":
                return "#NUM! - a number is not valid for this function, for example the square root of a negative number, or a result that is too big or small.";
            case "#N/A":
                return "#N/A - a value is not available. For lookups (VLOOKUP, MATCH...) the value was not found; check the lookup value and the table. IFNA() can hide this on purpose.";
            case "#NULL!":
                return "#NULL! - two ranges that do not overlap were combined with a space. Use a colon (A1:B2) or a comma between ranges.";
            case "#SPILL!":
                return "#SPILL! - the result needs more cells than are free. Clear the cells next to or below the formula.";
            case "#CALC!":
                return "#CALC! - the calculation could not be completed (for example an empty array). Check the inputs.";
            case "#CIRCULAR!":
                return "#CIRCULAR! - the formula refers to its own cell, directly or through other cells. Change one of the formulas in the loop. " + cycleText(wb, s, r, c);
            default: {
                String v = FormulaCheck.validate(formula);
                return "#ERROR! - the formula could not be understood" + (v == null ? ". Check brackets, commas and quotes." : ": " + v);
            }
        }
    }

    private static String strip(String f) {
        return f.startsWith("=") ? f.substring(1) : f;
    }

    // ---------------- circular references ----------------

    /** The loop through (r, c), e.g. "Loop: B2 -> C2 -> B2", or "" when it cannot be followed. */
    public static String cycleText(Workbook wb, Sheet s, int r, int c) {
        List<String> path = cycle(wb, s, r, c);
        if (path.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("Loop: ");
        for (int i = 0; i < path.size(); i++) {
            if (i > 0) sb.append(" \u2192 ");
            sb.append(path.get(i));
        }
        return sb.toString();
    }

    /** Depth-first search from the cell through the cells its formula reads until it comes back to the start. */
    public static List<String> cycle(Workbook wb, Sheet s, int r, int c) {
        List<String> path = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        if (dfs(wb, s, r, c, s, r, c, path, seen, 0)) {
            path.add(0, label(wb, s, s, r, c));
            return path;
        }
        return new ArrayList<>();
    }

    private static String label(Workbook wb, Sheet home, Sheet s, int r, int c) {
        return (s == home ? "" : s.name + "!") + Sheet.cellRef(r, c);
    }

    private static boolean dfs(Workbook wb, Sheet home, int hr, int hc, Sheet s, int r, int c, List<String> path, java.util.Set<String> seen, int depth) {
        if (depth > 60) return false;
        for (FormulaTrace.Link l : FormulaTrace.precedents(wb, s, r, c)) {
            if (l.sheet < 0 || l.sheet >= wb.sheets.size()) continue;
            Sheet ts = wb.sheets.get(l.sheet);
            long area = (long) (l.r1 - l.r0 + 1) * (l.c1 - l.c0 + 1);
            if (area > 400) {
                // big range: the loop closes when it holds the start cell; otherwise follow only the formula cells inside it
                if (ts == home && hr >= l.r0 && hr <= l.r1 && hc >= l.c0 && hc <= l.c1) {
                    path.add(label(wb, home, ts, hr, hc));
                    return true;
                }
                for (Long k : ts.snapshotKeys()) {
                    int rr = Sheet.rowOf(k), cc = Sheet.colOf(k);
                    if (rr < l.r0 || rr > l.r1 || cc < l.c0 || cc > l.c1) continue;
                    Cell x = ts.getIfPresent(rr, cc);
                    if (x == null || !x.isFormula()) continue;
                    String key = System.identityHashCode(ts) + ":" + rr + ":" + cc;
                    if (!seen.add(key)) continue;
                    path.add(label(wb, home, ts, rr, cc));
                    if (dfs(wb, home, hr, hc, ts, rr, cc, path, seen, depth + 1)) return true;
                    path.remove(path.size() - 1);
                }
                continue;
            }
            for (int rr = l.r0; rr <= l.r1; rr++) {
                for (int cc = l.c0; cc <= l.c1; cc++) {
                    path.add(label(wb, home, ts, rr, cc));
                    if (ts == home && rr == hr && cc == hc) return true;
                    String key = System.identityHashCode(ts) + ":" + rr + ":" + cc;
                    if (seen.add(key)) {
                        Cell x = ts.getIfPresent(rr, cc);
                        if (x != null && x.isFormula() && dfs(wb, home, hr, hc, ts, rr, cc, path, seen, depth + 1)) return true;
                    }
                    path.remove(path.size() - 1);
                }
            }
        }
        return false;
    }

    /** Cells of the sheet that are part of a circular reference. */
    public static List<int[]> circularCells(Sheet s) {
        List<int[]> out = new ArrayList<>();
        for (Long k : s.snapshotKeys()) {
            Cell x = s.getIfPresent(Sheet.rowOf(k), Sheet.colOf(k));
            if (x != null && "#CIRCULAR!".equals(x.error)) out.add(new int[]{Sheet.rowOf(k), Sheet.colOf(k)});
        }
        Collections.sort(out, (a, b) -> a[0] != b[0] ? Integer.compare(a[0], b[0]) : Integer.compare(a[1], b[1]));
        return out;
    }

    /** First cell that the error comes from: a precedent that itself holds an error (or null when this cell is the source). */
    public static int[] traceErrorSource(Workbook wb, Sheet s, int r, int c) {
        java.util.Set<String> seen = new java.util.HashSet<>();
        int[] cur = {r, c};
        for (int depth = 0; depth < 100; depth++) {
            if (!seen.add(cur[0] + ":" + cur[1])) return cur;
            int[] next = null;
            outer:
            for (FormulaTrace.Link l : FormulaTrace.precedents(wb, s, cur[0], cur[1])) {
                if (l.sheet != wb.sheets.indexOf(s)) continue;
                for (int rr = l.r0; rr <= l.r1 && (long) (rr - l.r0) * (l.c1 - l.c0 + 1) < 5000; rr++) {
                    for (int cc = l.c0; cc <= l.c1; cc++) {
                        Cell x = s.getIfPresent(rr, cc);
                        if (x != null && x.error != null && (rr != cur[0] || cc != cur[1])) {
                            next = new int[]{rr, cc};
                            break outer;
                        }
                    }
                }
            }
            if (next == null) return cur;
            cur = next;
        }
        return cur;
    }

    // ---------------- fixes ----------------

    /** Makes a number-as-text a real number. Returns true when it changed. */
    public static boolean fixTextNumber(Sheet s, int r, int c) {
        Cell cell = s.getIfPresent(r, c);
        if (cell == null || !isTextNumber(cell)) return false;
        String t = cell.rawContent.trim();
        if (t.startsWith("'")) t = t.substring(1).trim();
        if (cell.format == CellFormat.TEXT) cell.format = CellFormat.GENERAL;
        s.setRawContent(r, c, t);
        return true;
    }

    /** Copies the pattern of the neighbouring formulas into this cell. */
    public static boolean fixInconsistent(Sheet s, int r, int c) {
        String a = relAt(s, r - 1, c), b = relAt(s, r + 1, c);
        int nr = r, nc = c;
        if (a != null && a.equals(b)) nr = r - 1;
        else {
            String l = relAt(s, r, c - 1), rt = relAt(s, r, c + 1);
            if (l != null && l.equals(rt)) nc = c - 1;
            else return false;
        }
        String src = s.getIfPresent(nr, nc).rawContent;
        s.setRawContent(r, c, FormulaShifter.shift(src, r - nr, c - nc));
        return true;
    }

    /** Extends the range of SUM / AVERAGE... to include the neighbouring number. */
    public static boolean fixOmitted(Sheet s, int r, int c) {
        int side = omittedSide(s, r, c);
        if (side == 0) return false;
        Cell cell = s.getIfPresent(r, c);
        Matcher m = RANGE_FN.matcher(cell.rawContent);
        if (!m.matches()) return false;
        int c0 = colIndex(m.group(2)), r0 = Integer.parseInt(m.group(3)) - 1, c1 = colIndex(m.group(4)), r1 = Integer.parseInt(m.group(5)) - 1;
        if (side == 1) r0--;
        else if (side == 2) r1++;
        else if (side == 3) c0--;
        else c1++;
        s.setRawContent(r, c, "=" + m.group(1).toUpperCase(Locale.ROOT) + "(" + Sheet.cellRef(r0, c0) + ":" + Sheet.cellRef(r1, c1) + ")");
        return true;
    }

    public static void fixUnlocked(Sheet s, int r, int c) {
        Cell cell = s.getIfPresent(r, c);
        if (cell != null) cell.unlocked(false);
    }

    public static void ignore(Sheet s, int r, int c, int rule) {
        long k = Sheet.key(r, c);
        Integer old = s.ignoredChecks.get(k);
        s.ignoredChecks.put(k, (old == null ? 0 : old) | rule);
    }

    public static void clearIgnored(Sheet s) {
        s.ignoredChecks.clear();
    }

    /** Applies the fix that belongs to the rule. Returns true when something changed. */
    public static boolean fix(Sheet s, int r, int c, int rule) {
        switch (rule) {
            case TEXT_NUMBER: return fixTextNumber(s, r, c);
            case INCONSISTENT: return fixInconsistent(s, r, c);
            case OMITTED: return fixOmitted(s, r, c);
            case UNLOCKED:
                fixUnlocked(s, r, c);
                return true;
            default: return false;
        }
    }

    public static String fixLabel(int rule) {
        switch (rule) {
            case TEXT_NUMBER: return "Convert to number";
            case INCONSISTENT: return "Copy formula from neighbours";
            case OMITTED: return "Update formula to include cells";
            case UNLOCKED: return "Lock cell";
            default: return null;
        }
    }
}
