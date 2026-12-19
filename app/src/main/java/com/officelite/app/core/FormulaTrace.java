package com.officelite.app.core;

import java.util.ArrayList;
import java.util.List;

/** Trace Precedents / Dependents: which cells feed a formula, and which formulas read a cell. */
public final class FormulaTrace {
    private FormulaTrace() {
    }

    /** A block of cells on one sheet (sheet = index in Workbook.sheets). */
    public static final class Link {
        public final int sheet, r0, c0, r1, c1;

        Link(int sheet, int r0, int c0, int r1, int c1) {
            this.sheet = sheet;
            this.r0 = r0;
            this.c0 = c0;
            this.r1 = r1;
            this.c1 = c1;
        }

        public boolean single() {
            return r0 == r1 && c0 == c1;
        }
    }

    private static FormulaEngine engine(Workbook wb) {
        FormulaEngine e = new FormulaEngine();
        e.wb = wb;
        return e;
    }

    /** First range a defined name points at (for Go to), or null. */
    public static Link nameTarget(Workbook wb, String name) {
        String def = wb.nameDefinition(name);
        if (def == null || wb.sheets.isEmpty()) return null;
        List<FormulaEngine.Rng> l = engine(wb).referencesOf(def.startsWith("=") ? def.substring(1) : def, wb.sheets.get(0), 4);
        if (l.isEmpty()) return null;
        FormulaEngine.Rng g = l.get(0);
        return new Link(wb.sheets.indexOf(g.sh), g.r0, g.c0, g.r1, g.c1);
    }

    /** Ranges the formula in (s, r, c) reads. Empty when the cell holds no formula. */
    public static List<Link> precedents(Workbook wb, Sheet s, int r, int c) {
        List<Link> out = new ArrayList<>();
        Cell cell = s.getIfPresent(r, c);
        if (cell == null) return out;
        if (cell.spillAnchor >= 0) { // a spilled value depends on its anchor
            int ar = Sheet.rowOf(cell.spillAnchor), ac = Sheet.colOf(cell.spillAnchor);
            out.add(new Link(wb.sheets.indexOf(s), ar, ac, ar, ac));
            return out;
        }
        if (!cell.isFormula()) return out;
        for (FormulaEngine.Rng g : engine(wb).referencesOf(cell.rawContent.substring(1), s, 8)) {
            out.add(new Link(wb.sheets.indexOf(g.sh), g.r0, g.c0, g.r1, g.c1));
        }
        return out;
    }

    /** Formula cells (anywhere in the workbook) that read the given cell. */
    public static List<Link> dependents(Workbook wb, Sheet s, int r, int c) {
        List<Link> out = new ArrayList<>();
        FormulaEngine e = engine(wb);
        int si = wb.sheets.indexOf(s);
        for (int k = 0; k < wb.sheets.size(); k++) {
            Sheet sh = wb.sheets.get(k);
            for (Long key : sh.snapshotKeys()) {
                int rr = Sheet.rowOf(key), cc = Sheet.colOf(key);
                Cell cell = sh.getIfPresent(rr, cc);
                if (cell == null || !cell.isFormula()) continue;
                if (cell.rawContent.indexOf('(') < 0 && cell.rawContent.length() < 2) continue;
                for (FormulaEngine.Rng g : e.referencesOf(cell.rawContent.substring(1), sh, 8)) {
                    if (wb.sheets.indexOf(g.sh) == si && r >= g.r0 && r <= g.r1 && c >= g.c0 && c <= g.c1) {
                        out.add(new Link(k, rr, cc, rr, cc));
                        break;
                    }
                }
            }
        }
        return out;
    }
}
