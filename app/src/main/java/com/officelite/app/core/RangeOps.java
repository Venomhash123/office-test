package com.officelite.app.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Fill and sort helpers for a rectangular range (inclusive bounds). */
public final class RangeOps {

    private RangeOps() {
    }

    public static void fillDown(Sheet sheet, int r0, int c0, int r1, int c1) {
        for (int c = c0; c <= c1; c++) {
            Cell src = sheet.get(r0, c);
            for (int r = r0 + 1; r <= r1; r++) {
                sheet.set(r, c, shifted(src, r - r0, 0));
            }
        }
    }

    public static void fillRight(Sheet sheet, int r0, int c0, int r1, int c1) {
        for (int r = r0; r <= r1; r++) {
            Cell src = sheet.get(r, c0);
            for (int c = c0 + 1; c <= c1; c++) {
                sheet.set(r, c, shifted(src, 0, c - c0));
            }
        }
    }

    private static Cell shifted(Cell src, int dRow, int dCol) {
        Cell n = src.copy();
        if (n.isFormula()) {
            n.rawContent = FormulaShifter.shift(n.rawContent, dRow, dCol);
            n.importedCache = null;
        }
        return n;
    }

    /**
     * Sorts the rows of the range by the values in column keyCol (absolute column index).
     * Numbers come before text, blanks always last. Computed values must be current
     * (recalculate first). Relative references inside moved formulas follow their row.
     */
    public static void sortRows(final Sheet sheet, int r0, final int c0, int r1, int c1,
                                final int keyCol, final boolean ascending) {
        final List<Integer> order = new ArrayList<>();
        final Cell[][] rows = new Cell[r1 - r0 + 1][c1 - c0 + 1];
        for (int r = r0; r <= r1; r++) {
            order.add(r - r0);
            for (int c = c0; c <= c1; c++) rows[r - r0][c - c0] = sheet.get(r, c).copy();
        }
        Collections.sort(order, new Comparator<Integer>() {
            public int compare(Integer a, Integer b) {
                Cell ka = rows[a][keyCol - c0], kb = rows[b][keyCol - c0];
                boolean ea = ka.isEmpty(), eb = kb.isEmpty();
                if (ea || eb) return ea == eb ? 0 : (ea ? 1 : -1);
                int cmp;
                if (ka.isNumeric && kb.isNumeric) cmp = Double.compare(ka.computedNumber, kb.computedNumber);
                else if (ka.isNumeric != kb.isNumeric) cmp = ka.isNumeric ? -1 : 1;
                else cmp = ka.displayText().compareToIgnoreCase(kb.displayText());
                return ascending ? cmp : -cmp;
            }
        });
        for (int i = 0; i < order.size(); i++) {
            int from = order.get(i);
            for (int c = c0; c <= c1; c++) {
                Cell cell = rows[from][c - c0];
                if (cell.isFormula() && from != i) {
                    cell.rawContent = FormulaShifter.shift(cell.rawContent, i - from, 0);
                    cell.importedCache = null;
                }
                sheet.set(r0 + i, c, cell);
            }
        }
    }
}
