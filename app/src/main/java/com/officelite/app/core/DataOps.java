package com.officelite.app.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Sort, remove duplicates, text to columns, advanced filter, subtotals and validation helpers. */
public final class DataOps {
    private DataOps() {
    }

    // ================= regions =================

    private static boolean anyIn(Sheet sh, int r0, int c0, int r1, int c1) {
        r0 = Math.max(0, r0);
        c0 = Math.max(0, c0);
        r1 = Math.min(sh.rowCount - 1, r1);
        c1 = Math.min(sh.colCount - 1, c1);
        for (int r = r0; r <= r1; r++) {
            for (int c = c0; c <= c1; c++) {
                Cell cell = sh.getIfPresent(r, c);
                if (cell != null && !cell.isEmpty()) return true;
            }
        }
        return false;
    }

    /** The block of data around a cell, bounded by empty rows and columns ({r0,c0,r1,c1}). */
    public static int[] currentRegion(Sheet sh, int r, int c) {
        int r0 = r, c0 = c, r1 = r, c1 = c;
        int maxR = sh.usedMaxRow(), maxC = sh.usedMaxCol();
        boolean grew = true;
        while (grew) {
            grew = false;
            if (r0 > 0 && anyIn(sh, r0 - 1, c0 - 1, r0 - 1, c1 + 1)) { r0--; grew = true; }
            if (r1 < maxR && anyIn(sh, r1 + 1, c0 - 1, r1 + 1, c1 + 1)) { r1++; grew = true; }
            if (c0 > 0 && anyIn(sh, r0 - 1, c0 - 1, r1 + 1, c0 - 1)) { c0--; grew = true; }
            if (c1 < maxC && anyIn(sh, r0 - 1, c1 + 1, r1 + 1, c1 + 1)) { c1++; grew = true; }
        }
        return new int[]{r0, c0, r1, c1};
    }

    /** Guesses whether the first row of a block is a header (all text, below it numbers or it is bold). */
    public static boolean detectHeader(Sheet sh, int r0, int c0, int r1, int c1) {
        if (r1 <= r0) return false;
        boolean any = false, differs = false;
        for (int c = c0; c <= c1; c++) {
            Cell a = sh.get(r0, c), b = sh.get(r0 + 1, c);
            if (a.isEmpty()) continue;
            if (a.isNumeric) return false;
            any = true;
            if ((b.isNumeric && !b.isEmpty()) || a.bold()) differs = true;
        }
        return any && differs;
    }

    // ================= sort =================

    public static final int BY_VALUE = 0, BY_FILL = 1, BY_FONT = 2, BY_LIST = 3;

    public static final String[][] BUILTIN_LISTS = {
            {"Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"},
            {"Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"},
            {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"},
            {"January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"},
    };

    /** One level of a sort: the column (or row, when sorting left to right) and how to order it. */
    public static final class SortKey {
        public int index;
        public boolean asc = true;
        public int by = BY_VALUE;
        public int color;
        public boolean colorOnTop = true;
        public String[] list;

        public SortKey() {
        }

        public SortKey(int index, boolean asc) {
            this.index = index;
            this.asc = asc;
        }
    }

    private static int rank(Cell c) {
        if (c.error != null) return 3;
        if (c.isBool) return 2;
        if (c.isNumeric) return 0;
        return 1;
    }

    private static int listIndex(Cell c, String[] list) {
        String t = c.displayText().trim();
        for (int i = 0; i < list.length; i++) if (list[i].equalsIgnoreCase(t)) return i;
        return -1;
    }

    private static int compareValue(Cell a, Cell b) {
        int ra = rank(a), rb = rank(b);
        if (ra != rb) return Integer.compare(ra, rb);
        if (ra == 1 || ra == 3) return a.displayText().compareToIgnoreCase(b.displayText());
        return Double.compare(a.computedNumber, b.computedNumber);
    }

    private static int compareKey(Cell a, Cell b, SortKey k) {
        if (k.by == BY_FILL || k.by == BY_FONT) {
            boolean ma = (k.by == BY_FILL ? a.bgColor() : a.textColor()) == k.color;
            boolean mb = (k.by == BY_FILL ? b.bgColor() : b.textColor()) == k.color;
            if (ma == mb) return 0;
            return (ma == k.colorOnTop) ? -1 : 1;
        }
        boolean ea = a.isEmpty(), eb = b.isEmpty();
        if (ea || eb) return ea == eb ? 0 : (ea ? 1 : -1); // blanks always last
        int cmp;
        if (k.by == BY_LIST && k.list != null) {
            int ia = listIndex(a, k.list), ib = listIndex(b, k.list);
            if (ia < 0) ia = k.list.length;
            if (ib < 0) ib = k.list.length;
            cmp = ia != ib ? Integer.compare(ia, ib) : compareValue(a, b);
            if (ia != ib) return k.asc ? cmp : -cmp;
            return k.asc ? cmp : -cmp;
        }
        cmp = compareValue(a, b);
        return k.asc ? cmp : -cmp;
    }

    /**
     * Sorts the range by the given keys. byColumns sorts the columns left to right using the values of the key
     * rows. With a header, the first line is left in place. Only visible lines move when a filter or hidden lines
     * are present. Returns an error message, or null when done. Computed values must be current.
     */
    public static String sort(Sheet sh, int r0, int c0, int r1, int c1, List<SortKey> keys, boolean header, boolean byColumns) {
        if (keys == null || keys.isEmpty()) return "Choose a column to sort by.";
        for (int[] m : sh.merges) {
            if (m[0] <= r1 && m[2] >= r0 && m[1] <= c1 && m[3] >= c0) {
                return "To do this, all the merged cells need to be the same size. Unmerge the cells first.";
            }
        }
        final int lineLo = byColumns ? c0 : r0, lineHi = byColumns ? c1 : r1;
        final int crossLo = byColumns ? r0 : c0, crossHi = byColumns ? r1 : c1;
        final int start = header ? lineLo + 1 : lineLo;
        for (SortKey k : keys) {
            if (k.index < crossLo || k.index > crossHi) return "The sort column is outside the selected range.";
        }
        final List<Integer> pos = new ArrayList<>();
        Set<Integer> hid = byColumns ? sh.hiddenCols : sh.hiddenRows;
        for (int l = start; l <= lineHi; l++) if (!hid.contains(l)) pos.add(l);
        if (pos.size() < 2) return null;
        final int n = pos.size(), w = crossHi - crossLo + 1;
        final Cell[][] data = new Cell[n][w];
        for (int i = 0; i < n; i++) {
            for (int x = 0; x < w; x++) {
                data[i][x] = byColumns ? sh.get(crossLo + x, pos.get(i)).copy() : sh.get(pos.get(i), crossLo + x).copy();
            }
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < n; i++) order.add(i);
        final List<SortKey> ks = keys;
        Collections.sort(order, new Comparator<Integer>() {
            public int compare(Integer a, Integer b) {
                for (SortKey k : ks) {
                    int c = compareKey(data[a][k.index - crossLo], data[b][k.index - crossLo], k);
                    if (c != 0) return c;
                }
                return 0;
            }
        });
        for (int i = 0; i < n; i++) {
            int from = order.get(i);
            int d = pos.get(i) - pos.get(from);
            for (int x = 0; x < w; x++) {
                Cell cell = data[from][x];
                if (cell.isFormula() && d != 0) {
                    cell.rawContent = byColumns ? FormulaShifter.shift(cell.rawContent, 0, d) : FormulaShifter.shift(cell.rawContent, d, 0);
                    cell.importedCache = null;
                }
                if (byColumns) sh.set(crossLo + x, pos.get(i), cell);
                else sh.set(pos.get(i), crossLo + x, cell);
            }
        }
        sh.touch();
        return null;
    }

    // ================= remove duplicates =================

    /**
     * Removes rows of the range whose values in the chosen columns repeat an earlier row. Returns
     * {removed, remaining} (remaining = unique data rows).
     */
    public static int[] removeDuplicates(Sheet sh, int r0, int c0, int r1, int c1, int[] cols, boolean header) {
        int start = header ? r0 + 1 : r0;
        Set<String> seen = new HashSet<>();
        List<Integer> keep = new ArrayList<>();
        for (int r = start; r <= r1; r++) {
            StringBuilder k = new StringBuilder();
            for (int c : cols) {
                Cell cell = sh.get(r, c);
                k.append(cell.isEmpty() ? "" : cell.displayText().toLowerCase(Locale.ROOT)).append('\u0001');
            }
            if (seen.add(k.toString())) keep.add(r);
        }
        int removed = (r1 - start + 1) - keep.size();
        if (removed == 0) return new int[]{0, keep.size()};
        Cell[][] data = new Cell[keep.size()][c1 - c0 + 1];
        for (int i = 0; i < keep.size(); i++) {
            for (int c = c0; c <= c1; c++) data[i][c - c0] = sh.get(keep.get(i), c).copy();
        }
        for (int i = 0; i < keep.size(); i++) {
            int d = start + i - keep.get(i);
            for (int c = c0; c <= c1; c++) {
                Cell cell = data[i][c - c0];
                if (cell.isFormula() && d != 0) {
                    cell.rawContent = FormulaShifter.shift(cell.rawContent, d, 0);
                    cell.importedCache = null;
                }
                sh.set(start + i, c, cell);
            }
        }
        for (int r = start + keep.size(); r <= r1; r++) {
            for (int c = c0; c <= c1; c++) sh.set(r, c, null);
        }
        sh.touch();
        return new int[]{removed, keep.size()};
    }

    // ================= text to columns =================

    public static final class SplitSpec {
        public boolean fixed;
        public boolean tab, semicolon, comma, space;
        public String other = "";
        public boolean consecutive;
        /** Text qualifier, 0 = none. */
        public char qualifier = '"';
        /** Fixed width: character positions where a new column starts. */
        public int[] breaks = new int[0];
        /** Per output column: 0 general, 1 text, 2 date, 3 skip. */
        public int[] colFormat = new int[0];
    }

    private static boolean isDelim(char ch, SplitSpec s) {
        return (s.tab && ch == '\t') || (s.semicolon && ch == ';') || (s.comma && ch == ',')
                || (s.space && ch == ' ') || (!s.other.isEmpty() && s.other.indexOf(ch) >= 0);
    }

    /** Splits one line of text into its fields. */
    public static List<String> split(String line, SplitSpec s) {
        List<String> out = new ArrayList<>();
        if (s.fixed) {
            int[] b = s.breaks.clone();
            java.util.Arrays.sort(b);
            int prev = 0;
            for (int p : b) {
                if (p <= prev || p > line.length()) continue;
                out.add(line.substring(prev, p));
                prev = p;
            }
            out.add(prev <= line.length() ? line.substring(prev) : "");
            return out;
        }
        int i = 0, n = line.length();
        StringBuilder cur = new StringBuilder();
        boolean lastWasDelim = false;
        while (i <= n) {
            if (i == n) {
                if (!(s.consecutive && lastWasDelim && cur.length() == 0 && !out.isEmpty())) out.add(cur.toString());
                break;
            }
            char ch = line.charAt(i);
            if (s.qualifier != 0 && ch == s.qualifier && cur.length() == 0) {
                i++;
                while (i < n) {
                    char q = line.charAt(i);
                    if (q == s.qualifier) {
                        if (i + 1 < n && line.charAt(i + 1) == s.qualifier) {
                            cur.append(q);
                            i += 2;
                            continue;
                        }
                        i++;
                        break;
                    }
                    cur.append(q);
                    i++;
                }
                lastWasDelim = false;
                continue;
            }
            if (isDelim(ch, s)) {
                if (!(s.consecutive && lastWasDelim)) out.add(cur.toString());
                cur.setLength(0);
                lastWasDelim = true;
                i++;
                continue;
            }
            cur.append(ch);
            lastWasDelim = false;
            i++;
        }
        return out;
    }

    private static int fmtOf(SplitSpec s, int j) {
        return j < s.colFormat.length ? s.colFormat[j] : 0;
    }

    /** Number of output columns the data in rows r0..r1 of column col would need. */
    public static int splitWidth(Sheet sh, int col, int r0, int r1, SplitSpec s) {
        int w = 0;
        for (int r = r0; r <= r1; r++) w = Math.max(w, split(sh.get(r, col).displayText(), s).size());
        return w;
    }

    /** True if writing would overwrite non-empty cells outside the source column. */
    public static boolean splitOverwrites(Sheet sh, int col, int r0, int r1, int destR, int destC, SplitSpec s) {
        int w = splitWidth(sh, col, r0, r1, s);
        for (int r = r0; r <= r1; r++) {
            for (int j = 0; j < w; j++) {
                if (fmtOf(s, j) == 3) continue;
                int dr = destR + (r - r0), dc = destC + j;
                if (dr == r && dc == col) continue;
                if (!sh.get(dr, dc).isEmpty()) return true;
            }
        }
        return false;
    }

    /** Splits column col, rows r0..r1, into columns starting at (destR, destC). Returns the columns written. */
    public static int textToColumns(Sheet sh, int col, int r0, int r1, int destR, int destC, SplitSpec s) {
        List<List<String>> parts = new ArrayList<>();
        int w = 0;
        for (int r = r0; r <= r1; r++) {
            List<String> p = split(sh.get(r, col).displayText(), s);
            parts.add(p);
            w = Math.max(w, p.size());
        }
        if (destC + w > sh.colCount) w = sh.colCount - destC;
        int written = 0;
        for (int i = 0; i < parts.size(); i++) {
            List<String> p = parts.get(i);
            for (int j = 0; j < w && j < p.size(); j++) {
                int f = fmtOf(s, j);
                if (f == 3) continue;
                Cell cc = sh.get(destR + i, destC + j).copy();
                String t = p.get(j);
                if (f == 1) {
                    cc.format = CellFormat.TEXT;
                    cc.rawContent = t;
                } else if (f == 2) {
                    Double d = NumFmt.parseDateTime(t.trim());
                    if (d != null) {
                        cc.rawContent = ClipboardManager.plain(d);
                        cc.format = d == Math.floor(d) ? CellFormat.DATE : CellFormat.GENERAL;
                        if (cc.format == CellFormat.GENERAL) {
                            cc.format = CellFormat.CUSTOM;
                            cc.numFmt("yyyy-mm-dd hh:mm");
                        }
                    } else {
                        cc.rawContent = t;
                    }
                } else {
                    if (cc.format == CellFormat.TEXT) cc.format = CellFormat.GENERAL;
                    cc.rawContent = t;
                }
                cc.importedCache = null;
                cc.spillAnchor = -1;
                sh.set(destR + i, destC + j, cc);
            }
        }
        for (int j = 0; j < w; j++) if (fmtOf(s, j) != 3) written++;
        sh.touch();
        return written;
    }

    // ================= advanced filter =================

    private static boolean critTest(Cell cell, String crit) {
        String c = crit.trim();
        if (c.isEmpty()) return true;
        String op = "";
        for (String o : new String[]{"<=", ">=", "<>", "<", ">", "="}) {
            if (c.startsWith(o)) {
                op = o;
                break;
            }
        }
        String operand = c.substring(op.length());
        if (op.isEmpty()) {
            if (DataFilter.parseNumber(operand) != null && cell.isNumeric && !cell.isEmpty()) {
                return DataFilter.test(cell, DataFilter.OP_EQ, operand);
            }
            if (operand.indexOf('*') >= 0 || operand.indexOf('?') >= 0) return DataFilter.wildcard(cell.displayText(), operand);
            return cell.displayText().toLowerCase(Locale.ROOT).startsWith(operand.toLowerCase(Locale.ROOT));
        }
        if (operand.isEmpty()) {
            boolean empty = cell.isEmpty() || cell.displayText().isEmpty();
            return op.equals("=") ? empty : op.equals("<>") ? !empty : false;
        }
        int code;
        switch (op) {
            case "<=": code = DataFilter.OP_LE; break;
            case ">=": code = DataFilter.OP_GE; break;
            case "<>": code = DataFilter.OP_NE; break;
            case "<": code = DataFilter.OP_LT; break;
            case ">": code = DataFilter.OP_GT; break;
            default: code = DataFilter.OP_EQ;
        }
        return DataFilter.test(cell, code, operand);
    }

    /**
     * Rows of the list (header in the first row of list) that satisfy the criteria range (header row + one or
     * more criteria rows; rows are OR-ed, cells in a row are AND-ed). With unique, repeated records count once.
     */
    public static List<Integer> advancedMatches(Sheet sh, int[] list, int[] crit, boolean unique) {
        List<Integer> out = new ArrayList<>();
        // map criteria columns to list columns by header text
        int[] map = new int[crit[3] - crit[1] + 1];
        for (int j = 0; j < map.length; j++) {
            map[j] = -1;
            String h = sh.get(crit[0], crit[1] + j).displayText().trim();
            if (h.isEmpty()) continue;
            for (int c = list[1]; c <= list[3]; c++) {
                if (sh.get(list[0], c).displayText().trim().equalsIgnoreCase(h)) {
                    map[j] = c;
                    break;
                }
            }
        }
        Set<String> seen = new HashSet<>();
        for (int r = list[0] + 1; r <= list[2]; r++) {
            boolean any = false, hasRow = false;
            for (int cr = crit[0] + 1; cr <= crit[2]; cr++) {
                boolean rowOk = true, rowHas = false;
                for (int j = 0; j < map.length; j++) {
                    String t = sh.get(cr, crit[1] + j).displayText();
                    if (t.trim().isEmpty()) continue;
                    rowHas = true;
                    if (map[j] < 0 || !critTest(sh.get(r, map[j]), t)) {
                        rowOk = false;
                        break;
                    }
                }
                if (rowHas) hasRow = true;
                if (rowHas && rowOk) {
                    any = true;
                    break;
                }
            }
            if (!hasRow) any = true; // an empty criteria range matches everything
            if (!any) continue;
            if (unique) {
                StringBuilder k = new StringBuilder();
                for (int c = list[1]; c <= list[3]; c++) k.append(sh.get(r, c).displayText().toLowerCase(Locale.ROOT)).append('\u0001');
                if (!seen.add(k.toString())) continue;
            }
            out.add(r);
        }
        return out;
    }

    /** Filters the list in place (hides non-matching rows). */
    public static void advancedFilterInPlace(Sheet sh, int[] list, int[] crit, boolean unique) {
        DataFilter f = new DataFilter(list[0], list[1], list[2], list[3]);
        f.advList = list.clone();
        f.advCrit = crit.clone();
        f.advUnique = unique;
        if (sh.filter != null) sh.filter.clear(sh);
        sh.filter = f;
        f.apply(sh);
    }

    /** Copies the matching records (with the header) to destR / destC. Returns the number of records copied. */
    public static int advancedFilterCopy(Sheet sh, int[] list, int[] crit, boolean unique, int destR, int destC) {
        List<Integer> rows = advancedMatches(sh, list, crit, unique);
        int w = list[3] - list[1] + 1;
        for (int c = 0; c < w; c++) sh.set(destR, destC + c, sh.get(list[0], list[1] + c).copy());
        for (int i = 0; i < rows.size(); i++) {
            for (int c = 0; c < w; c++) {
                Cell cell = sh.get(rows.get(i), list[1] + c).copy();
                if (cell.isFormula()) cell.rawContent = FormulaShifter.shift(cell.rawContent, destR + 1 + i - rows.get(i), destC - list[1]);
                sh.set(destR + 1 + i, destC + c, cell);
            }
        }
        sh.touch();
        return rows.size();
    }

    // ================= data validation =================

    /** Value of typed input: number, date, boolean or text; formulas are evaluated; null if it cannot be judged. */
    public static Object typedValue(Workbook wb, FormulaEngine eng, Sheet sh, int r, int c, String input) {
        String t = input == null ? "" : input;
        if (t.trim().isEmpty()) return null;
        if (t.startsWith("=") && t.length() > 1) {
            try {
                return eng.evaluate(wb, sh, r, c, t.substring(1));
            } catch (RuntimeException e) {
                return "#ERROR";
            }
        }
        Cell tmp = new Cell(t);
        Cell old = sh.get(r, c);
        tmp.format = old.format;
        tmp.numFmt(old.numFmt());
        FormulaEngine.setConstant(tmp);
        if (tmp.isBool) return tmp.computedNumber != 0;
        if (tmp.isNumeric) return tmp.computedNumber;
        Double d = NumFmt.parseDateTime(t.trim());
        if (d != null) return d;
        return t;
    }

    /** The rule an entry would break, or null if it is allowed (or there is no rule). */
    public static DataValidation validateInput(Workbook wb, FormulaEngine eng, Sheet sh, int r, int c, String input) {
        DataValidation v = sh.validationAt(r, c);
        if (v == null || v.type == DataValidation.T_ANY) return null;
        Object val = typedValue(wb, eng, sh, r, c, input);
        if (val instanceof String && ((String) val).equals("#ERROR")) return null;
        if (v.type == DataValidation.T_CUSTOM && !input.startsWith("=")) {
            // the formula must see the candidate value in the cell (e.g. COUNTIF uniqueness checks)
            Cell old = sh.getIfPresent(r, c);
            Cell cand = sh.get(r, c).copy();
            cand.rawContent = input;
            FormulaEngine.setConstant(cand);
            sh.set(r, c, cand);
            try {
                return v.ok(wb, eng, sh, r, c, val) ? null : v;
            } finally {
                sh.set(r, c, old);
            }
        }
        return v.ok(wb, eng, sh, r, c, val) ? null : v;
    }

    /** All cells (row, col) holding values that break their rule. */
    public static List<int[]> invalidCells(Workbook wb, FormulaEngine eng, Sheet sh) {
        List<int[]> out = new ArrayList<>();
        for (DataValidation v : sh.validations) {
            if (v.type == DataValidation.T_ANY) continue;
            for (int[] rg : v.ranges) {
                int[] e = sh.effectiveRange(rg[0], rg[1], rg[2], rg[3]);
                for (int r = e[0]; r <= e[2]; r++) {
                    for (int c = e[1]; c <= e[3]; c++) {
                        Cell cell = sh.getIfPresent(r, c);
                        if (cell == null || cell.isEmpty()) continue;
                        if (!v.ok(wb, eng, sh, r, c, DataValidation.valueOf(cell))) out.add(new int[]{r, c});
                    }
                }
            }
        }
        return out;
    }

    /** Applies a rule to the given ranges, replacing the rule on any cells it overlaps. */
    public static void setValidation(Sheet sh, DataValidation v, List<int[]> ranges) {
        clearValidation(sh, ranges);
        if (v == null || (v.type == DataValidation.T_ANY && v.inMsg.isEmpty() && v.inTitle.isEmpty())) return;
        DataValidation n = v.copy();
        n.ranges.clear();
        for (int[] r : ranges) n.ranges.add(sh.effectiveRange(r[0], r[1], r[2], r[3]));
        // relative references are written for the top-left cell of the first range
        sh.validations.add(n);
        sh.touch();
    }

    /** Removes validation from the cells of the ranges (rules are cut around the cleared area). */
    public static void clearValidation(Sheet sh, List<int[]> ranges) {
        List<DataValidation> keep = new ArrayList<>();
        for (DataValidation v : sh.validations) {
            List<int[]> left = new ArrayList<>(v.ranges);
            for (int[] cut : ranges) {
                int[] cc = sh.effectiveRange(cut[0], cut[1], cut[2], cut[3]);
                List<int[]> next = new ArrayList<>();
                for (int[] a : left) subtract(a, cc, next);
                left = next;
            }
            if (!left.isEmpty()) {
                v.ranges.clear();
                v.ranges.addAll(left);
                keep.add(v);
            }
        }
        sh.validations.clear();
        sh.validations.addAll(keep);
        sh.touch();
    }

    private static void subtract(int[] a, int[] c, List<int[]> out) {
        if (c[0] > a[2] || c[2] < a[0] || c[1] > a[3] || c[3] < a[1]) {
            out.add(a);
            return;
        }
        if (c[0] > a[0]) out.add(new int[]{a[0], a[1], c[0] - 1, a[3]});
        if (c[2] < a[2]) out.add(new int[]{c[2] + 1, a[1], a[2], a[3]});
        int top = Math.max(a[0], c[0]), bot = Math.min(a[2], c[2]);
        if (c[1] > a[1]) out.add(new int[]{top, a[1], bot, c[1] - 1});
        if (c[3] < a[3]) out.add(new int[]{top, c[3] + 1, bot, a[3]});
    }

    // ================= subtotals =================

    public static final String[] SUBTOTAL_NAMES = {"", "Average", "Count", "Count Numbers", "Max", "Min", "Product", "StdDev", "StdDevp", "Sum", "Var", "Varp"};

    private static String subtotalLabel(int func, String text, boolean grand) {
        String word = func == 9 ? "Total" : SUBTOTAL_NAMES[func];
        if (func == 3) word = "Count";
        return grand ? "Grand " + word : text + " " + word;
    }

    /**
     * Inserts a subtotal row for every change of the value in groupCol (data must already be sorted by it), with
     * SUBTOTAL(func, ...) in each chosen column, plus a grand total. The range's first row is the header. Returns
     * the number of groups, or -1 when there is nothing to subtotal.
     */
    public static int subtotal(Workbook wb, Sheet sh, int r0, int c0, int r1, int c1, int groupCol, int func,
                               int[] cols, boolean replace, boolean summaryBelow, boolean grandTotal) {
        if (func < 1 || func > 11) return -1;
        if (replace) {
            int[] after = removeSubtotals(wb, sh, r0, c0, r1, c1);
            r1 = after[0];
        }
        sh.summaryBelow = summaryBelow;
        int start = r0 + 1;
        if (r1 < start) return -1;
        List<int[]> groups = new ArrayList<>();
        int gs = start;
        for (int r = start + 1; r <= r1 + 1; r++) {
            boolean change = r > r1 || !sh.get(r, groupCol).displayText().equalsIgnoreCase(sh.get(gs, groupCol).displayText());
            if (change) {
                groups.add(new int[]{gs, r - 1});
                gs = r;
            }
        }
        int g = groups.size();
        // grand total first: its row sits just outside the data and is pushed down by the group rows later
        if (grandTotal) {
            int gr, fa, fb;
            if (summaryBelow) {
                gr = r1 + 1;
                fa = start;
                fb = r1;
                wb.insertRows(sh, gr, 1);
            } else {
                gr = r0 + 1;
                wb.insertRows(sh, gr, 1);
                for (int[] x : groups) {
                    x[0]++;
                    x[1]++;
                }
                fa = start + 1;
                fb = r1 + 1;
            }
            Cell lc = new Cell(subtotalLabel(func, "", true));
            lc.bold(true);
            sh.set(gr, groupCol, lc);
            for (int c : cols) {
                String colL = Sheet.colToLetters(c);
                Cell f = new Cell("=SUBTOTAL(" + func + "," + colL + (fa + 1) + ":" + colL + (fb + 1) + ")");
                f.bold(true);
                sh.set(gr, c, f);
            }
        }
        for (int i = g - 1; i >= 0; i--) {
            int a = groups.get(i)[0], b = groups.get(i)[1];
            int at = summaryBelow ? b + 1 : a;
            wb.insertRows(sh, at, 1);
            int dataA = summaryBelow ? a : a + 1, dataB = summaryBelow ? b : b + 1;
            String label = sh.get(dataA, groupCol).displayText();
            Cell lc = new Cell(subtotalLabel(func, label, false));
            lc.bold(true);
            sh.set(at, groupCol, lc);
            for (int c : cols) {
                String colL = Sheet.colToLetters(c);
                Cell f = new Cell("=SUBTOTAL(" + func + "," + colL + (dataA + 1) + ":" + colL + (dataB + 1) + ")");
                f.bold(true);
                sh.set(at, c, f);
            }
        }
        // outline: each group's data rows go one level deeper
        for (int i = 0; i < g; i++) {
            int shift = summaryBelow ? i : i + 1;
            for (int r = groups.get(i)[0] + shift; r <= groups.get(i)[1] + shift; r++) {
                sh.rowLevel.put(r, Math.min(Outline.MAX_LEVEL, Outline.levelOf(sh, true, r) + 1));
            }
        }
        Outline.refresh(sh, true);
        sh.touch();
        return g;
    }

    /** Deletes the subtotal rows in the range and clears its outline. Returns {newLastRow}. */
    public static int[] removeSubtotals(Workbook wb, Sheet sh, int r0, int c0, int r1, int c1) {
        int last = r1;
        for (int r = r1; r > r0; r--) {
            boolean isSub = false;
            for (int c = c0; c <= c1 && !isSub; c++) {
                Cell cell = sh.getIfPresent(r, c);
                if (cell != null && cell.isFormula() && cell.rawContent.toUpperCase(Locale.ROOT).contains("SUBTOTAL(")) isSub = true;
            }
            if (isSub) {
                wb.deleteRows(sh, r, 1);
                last--;
            }
        }
        for (int r = r0; r <= last + 1; r++) {
            sh.rowLevel.remove(r);
            sh.hiddenRows.remove(r);
        }
        Outline.refresh(sh, true);
        sh.touch();
        return new int[]{last};
    }
}
