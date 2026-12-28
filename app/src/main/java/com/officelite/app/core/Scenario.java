package com.officelite.app.core;

import java.util.ArrayList;
import java.util.List;

/** What-if scenario: a named set of values for some changing cells of one sheet. */
public final class Scenario {
    public String name = "";
    public String comment = "";
    /** {row, col} of each changing cell. */
    public final List<int[]> cells = new ArrayList<>();
    /** Raw content to put in each changing cell. */
    public final List<String> values = new ArrayList<>();

    public Scenario copy() {
        Scenario s = new Scenario();
        s.name = name;
        s.comment = comment;
        for (int[] c : cells) s.cells.add(c.clone());
        s.values.addAll(values);
        return s;
    }

    String sig() {
        StringBuilder b = new StringBuilder(name).append('|').append(comment);
        for (int i = 0; i < cells.size(); i++) b.append('|').append(cells.get(i)[0]).append(',').append(cells.get(i)[1]).append('=').append(values.get(i));
        return b.toString();
    }

    /** New scenario holding the CURRENT contents of the given cells. */
    public static Scenario capture(Sheet s, String name, String comment, List<int[]> cells) {
        Scenario sc = new Scenario();
        sc.name = name;
        sc.comment = comment == null ? "" : comment;
        for (int[] c : cells) {
            Cell x = s.getIfPresent(c[0], c[1]);
            sc.cells.add(c.clone());
            sc.values.add(x == null ? "" : x.rawContent);
        }
        return sc;
    }

    /** Writes the scenario's values into the sheet; returns the contents that were replaced (for undo / "restore"). */
    public List<String> show(Sheet s) {
        List<String> old = new ArrayList<>();
        for (int i = 0; i < cells.size(); i++) {
            Cell x = s.getIfPresent(cells.get(i)[0], cells.get(i)[1]);
            old.add(x == null ? "" : x.rawContent);
            s.setRawContent(cells.get(i)[0], cells.get(i)[1], values.get(i));
        }
        return old;
    }

    /**
     * Summary report: a new sheet with one column per scenario (plus "Current values") for the changing cells and the result cells.
     * Every scenario is shown, the values are calculated, and the sheet is left as it was.
     */
    public static Sheet summary(Workbook wb, Sheet s, List<int[]> results) {
        List<int[]> chg = new ArrayList<>();
        for (Scenario sc : s.scenarios) for (int[] c : sc.cells) {
            boolean have = false;
            for (int[] x : chg) if (x[0] == c[0] && x[1] == c[1]) have = true;
            if (!have) chg.add(c);
        }
        FormulaEngine eng = new FormulaEngine();
        Sheet out = new Sheet(uniqueName(wb, "Scenario Summary"), Math.max(Workbook.MAX_ROWS, 10 + chg.size() + results.size()), Workbook.MAX_COLS);
        int ncol = s.scenarios.size() + 1;
        out.setRawContent(0, 0, "Scenario Summary");
        out.get(0, 0).bold(true);
        out.setRawContent(2, 0, "Changing cells:");
        out.get(2, 0).bold(true);
        List<String> current = new ArrayList<>();
        for (int[] c : chg) {
            Cell x = s.getIfPresent(c[0], c[1]);
            current.add(x == null ? "" : x.rawContent);
        }
        List<List<String>> res = new ArrayList<>();
        for (int k = -1; k < s.scenarios.size(); k++) {
            List<String> before = new ArrayList<>();
            for (int[] c : chg) {
                Cell x = s.getIfPresent(c[0], c[1]);
                before.add(x == null ? "" : x.rawContent);
            }
            if (k >= 0) s.scenarios.get(k).show(s);
            wb.needsRecalc = true;
            eng.recalculate(wb);
            List<String> col = new ArrayList<>();
            for (int[] c : chg) {
                Cell x = s.getIfPresent(c[0], c[1]);
                col.add(x == null ? "" : x.rawContent);
            }
            for (int[] c : results) {
                Cell x = s.getIfPresent(c[0], c[1]);
                col.add(x == null ? "" : x.displayText());
            }
            res.add(col);
            for (int i = 0; i < chg.size(); i++) s.setRawContent(chg.get(i)[0], chg.get(i)[1], before.get(i));
        }
        wb.needsRecalc = true;
        eng.recalculate(wb);
        out.setRawContent(1, 1, "Current values");
        for (int k = 0; k < s.scenarios.size(); k++) out.setRawContent(1, 2 + k, s.scenarios.get(k).name);
        for (int j = 0; j < ncol; j++) out.get(1, 1 + j).bold(true);
        int r = 3;
        for (int i = 0; i < chg.size(); i++, r++) {
            out.setRawContent(r, 0, s.name + "!" + Sheet.cellRef(chg.get(i)[0], chg.get(i)[1]));
            for (int j = 0; j < ncol; j++) put(out, r, 1 + j, res.get(j).get(i));
        }
        r++;
        out.setRawContent(r, 0, "Result cells:");
        out.get(r, 0).bold(true);
        r++;
        for (int i = 0; i < results.size(); i++, r++) {
            out.setRawContent(r, 0, s.name + "!" + Sheet.cellRef(results.get(i)[0], results.get(i)[1]));
            for (int j = 0; j < ncol; j++) put(out, r, 1 + j, res.get(j).get(chg.size() + i));
        }
        out.colWidths.put(0, 170f);
        return out;
    }

    private static void put(Sheet out, int r, int c, String v) {
        // a formula is shown as text (leading space), never as a live formula
        out.setRawContent(r, c, v.startsWith("=") ? " " + v : v);
    }

    static String uniqueName(Workbook wb, String base) {
        String n = base;
        int i = 2;
        while (wb.find(n) != null) n = base + " " + i++;
        return n;
    }
}
