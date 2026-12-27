package com.officelite.app.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Find and replace over cells: text, numbers and formulas; sheet / workbook / selection; wildcards * ? ~; case and whole-cell options. */
public final class FindReplace {
    public static final int SHEET = 0, WORKBOOK = 1, SELECTION = 2;

    public String find = "", replace = "";
    public boolean matchCase, wholeCell, wildcards;
    /** True: look at the cell content (formulas as typed). False: look at the displayed values. */
    public boolean inFormulas = true;
    public boolean byRows = true;
    public int scope = SHEET;
    /** {r0, c0, r1, c1} for SELECTION. */
    public int[] selection;

    public static final class Hit {
        public final Sheet sheet;
        public final int row, col;

        public Hit(Sheet s, int r, int c) {
            sheet = s;
            row = r;
            col = c;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Hit && ((Hit) o).sheet == sheet && ((Hit) o).row == row && ((Hit) o).col == col;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(sheet) * 31 + row * 7919 + col;
        }
    }

    /** Excel wildcard text to a regex: * any run, ? one character, ~ escapes the next * ? ~. */
    static String wildcardRegex(String q) {
        StringBuilder sb = new StringBuilder();
        StringBuilder lit = new StringBuilder();
        for (int i = 0; i < q.length(); i++) {
            char ch = q.charAt(i);
            boolean special = ch == '*' || ch == '?';
            if (ch == '~' && i + 1 < q.length() && "*?~".indexOf(q.charAt(i + 1)) >= 0) {
                lit.append(q.charAt(++i));
            } else if (special) {
                if (lit.length() > 0) {
                    sb.append(Pattern.quote(lit.toString()));
                    lit.setLength(0);
                }
                sb.append(ch == '*' ? "[\\s\\S]*?" : "[\\s\\S]");
            } else {
                lit.append(ch);
            }
        }
        if (lit.length() > 0) sb.append(Pattern.quote(lit.toString()));
        return sb.toString();
    }

    /** Null when there is nothing to search for. */
    public Pattern pattern() {
        if (find == null || find.isEmpty()) return null;
        String re = wildcards ? wildcardRegex(find) : Pattern.quote(find);
        int flags = matchCase ? 0 : Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
        try {
            return Pattern.compile(re, flags);
        } catch (PatternSyntaxException e) {
            return null;
        }
    }

    private boolean textMatches(Pattern p, String text) {
        if (text == null) return false;
        Matcher m = p.matcher(text);
        return wholeCell ? m.matches() : m.find();
    }

    /** Does this cell match? (Empty cells never match.) */
    public boolean matches(Pattern p, Cell c) {
        if (c == null || c.isEmpty()) return false;
        return textMatches(p, inFormulas ? c.rawContent : c.displayText());
    }

    private List<Sheet> sheetsToSearch(Workbook wb, Sheet cur) {
        List<Sheet> l = new ArrayList<>();
        if (scope == WORKBOOK) {
            for (Sheet s : wb.sheets) if (!s.hidden || s == cur) l.add(s);
        } else {
            l.add(cur);
        }
        return l;
    }

    private List<Long> orderedKeys(Sheet s) {
        List<Long> keys = new ArrayList<>(s.snapshotKeys());
        final boolean rows = byRows;
        Collections.sort(keys, (a, b) -> {
            int ra = Sheet.rowOf(a), rb = Sheet.rowOf(b), ca = Sheet.colOf(a), cb = Sheet.colOf(b);
            if (rows) return ra != rb ? Integer.compare(ra, rb) : Integer.compare(ca, cb);
            return ca != cb ? Integer.compare(ca, cb) : Integer.compare(ra, rb);
        });
        return keys;
    }

    private boolean inSelection(int r, int c) {
        return scope != SELECTION || selection == null
                || (r >= selection[0] && r <= selection[2] && c >= selection[1] && c <= selection[3]);
    }

    /** Progress callback while scanning (sheet index, sheet count). */
    public interface Progress {
        void sheet(int index, int count, String name);
    }

    /** Every match, in search order (sheet by sheet). Sheets still in the file are loaded first. */
    public List<Hit> findAll(Workbook wb, Sheet cur, Progress prog) {
        List<Hit> out = new ArrayList<>();
        Pattern p = pattern();
        if (p == null) return out;
        List<Sheet> list = sheetsToSearch(wb, cur);
        for (int i = 0; i < list.size(); i++) {
            Sheet s = list.get(i);
            if (prog != null) prog.sheet(i, list.size(), s.name);
            if (!s.isLoaded()) s.ensureLoaded();
            for (Long k : orderedKeys(s)) {
                int r = Sheet.rowOf(k), c = Sheet.colOf(k);
                if (!inSelection(r, c)) continue;
                Cell cc = s.getIfPresent(r, c);
                // formulas hidden by sheet protection are searched by their value only, so the search cannot reveal them
                if (hiddenFormula(s, cc) ? textMatches(p, cc.displayText()) : matches(p, cc)) out.add(new Hit(s, r, c));
            }
        }
        return out;
    }

    /**
     * The first match after (row, col) of the current sheet in search order, wrapping around (and moving on through the
     * sheets for a workbook search). Null when nothing matches.
     */
    public Hit next(Workbook wb, Sheet cur, int row, int col, boolean forward, Progress prog) {
        List<Hit> all = findAll(wb, cur, prog);
        if (all.isEmpty()) return null;
        // position of the current cell in the same ordering
        int pos = -1;
        for (int i = 0; i < all.size(); i++) {
            Hit h = all.get(i);
            int cmp = compare(wb, h, cur, row, col);
            if (forward ? cmp > 0 : cmp < 0) {
                if (forward) return h;
                pos = i;
            }
        }
        if (forward) return all.get(0);
        return pos >= 0 ? all.get(pos) : all.get(all.size() - 1);
    }

    private int compare(Workbook wb, Hit h, Sheet cur, int row, int col) {
        int a = wb.sheets.indexOf(h.sheet), b = wb.sheets.indexOf(cur);
        if (scope != WORKBOOK) a = b;
        if (a != b) return Integer.compare(a, b);
        if (byRows) return h.row != row ? Integer.compare(h.row, row) : Integer.compare(h.col, col);
        return h.col != col ? Integer.compare(h.col, col) : Integer.compare(h.row, row);
    }

    /** The replaced content, or null when the cell does not match (or cannot be replaced). */
    public String replaced(Cell c) {
        Pattern p = pattern();
        if (p == null || c == null || c.isEmpty()) return null;
        if (!inFormulas && c.isFormula()) return null; // a calculated value cannot be edited
        String raw = c.rawContent;
        Matcher m = p.matcher(raw);
        String rep = replace == null ? "" : replace;
        String out;
        if (wholeCell) {
            if (!m.matches()) return null;
            out = rep;
        } else {
            if (!m.find()) return null;
            m.reset();
            out = m.replaceAll(Matcher.quoteReplacement(rep));
        }
        return out.equals(raw) ? null : out;
    }

    /** A formula that the protection of its sheet keeps hidden. */
    public static boolean hiddenFormula(Sheet s, Cell c) {
        return s != null && c != null && s.protection != null && c.formulaHidden() && c.isFormula();
    }

    /** Replaces in one cell. Returns true when it changed. */
    public boolean replaceAt(Hit h) {
        Cell c = h.sheet.getIfPresent(h.row, h.col);
        String n = replaced(c);
        if (n == null || !h.sheet.canEdit(h.row, h.col) || hiddenFormula(h.sheet, c)) return false;
        h.sheet.setRawContent(h.row, h.col, n);
        return true;
    }

    /** Replaces every match; returns {replaced, skipped (locked or not editable)}. */
    public int[] replaceAll(Workbook wb, Sheet cur, Progress prog) {
        int done = 0, skipped = 0;
        for (Hit h : findAll(wb, cur, prog)) {
            Cell c = h.sheet.getIfPresent(h.row, h.col);
            if (replaced(c) == null) {
                skipped++;
                continue;
            }
            if (replaceAt(h)) done++;
            else skipped++;
        }
        return new int[]{done, skipped};
    }
}
