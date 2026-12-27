package com.officelite.app.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Undo / redo that stores only what each step changed. One full baseline copy of the sheet(s)
 * is kept for the step in progress; when the next step begins (or undo is pressed) the
 * difference against that baseline becomes the undo entry. Memory therefore grows with the
 * number of changed cells, not with sheet size x number of steps.
 */
public final class UndoManager {

    private static final class Part {
        Sheet sheet;
        Map<Long, Cell> cells = new HashMap<>(); // value to put back; null = remove
        Sheet.State layout;                      // null = layout unchanged
    }

    /** Sheet list of the workbook: which sheets exist, in which order, with name / hidden / tab colour. */
    private static final class Struct {
        List<Sheet> list;
        String[] names;
        boolean[] hidden;
        int[] tab;

        static Struct of(Workbook wb) {
            Struct s = new Struct();
            int n = wb.sheets.size();
            s.list = new ArrayList<>(wb.sheets);
            s.names = new String[n];
            s.hidden = new boolean[n];
            s.tab = new int[n];
            for (int i = 0; i < n; i++) {
                Sheet sh = wb.sheets.get(i);
                s.names[i] = sh.name;
                s.hidden[i] = sh.hidden;
                s.tab[i] = sh.tabColor;
            }
            return s;
        }

        boolean same(Struct o) {
            if (list.size() != o.list.size()) return false;
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i) != o.list.get(i) || !names[i].equals(o.names[i]) || hidden[i] != o.hidden[i] || tab[i] != o.tab[i]) return false;
            }
            return true;
        }

        void restoreInto(Workbook wb) {
            wb.sheets.clear();
            wb.sheets.addAll(list);
            for (int i = 0; i < list.size(); i++) {
                Sheet sh = list.get(i);
                sh.name = names[i];
                sh.hidden = hidden[i];
                sh.tabColor = tab[i];
            }
        }
    }

    private static final class Entry {
        final List<Part> parts = new ArrayList<>();
        String label = "";
        Struct struct; // sheet list before this step (null = unchanged)
        long size() {
            long n = 1;
            for (Part p : parts) n += p.cells.size() + (p.layout == null ? 0 : 50);
            return n;
        }
    }

    private int maxSteps;
    private final long budget;
    private final ArrayDeque<Entry> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private List<Sheet> pendSheets;
    private List<Sheet.State> pendBases;
    private Struct pendStruct;
    private String pendLabel;
    private Workbook wb;
    /** The sheet the user is looking at: returned for steps that only changed the sheet list. */
    public Sheet preferred;

    public void bind(Workbook w) {
        wb = w;
    }

    public int getMaxSteps() {
        return maxSteps;
    }

    public void setMaxSteps(int n) {
        maxSteps = Math.max(1, n);
        trim(undo);
        trim(redo);
    }

    public UndoManager(int maxSteps, long cellBudget) {
        this.maxSteps = maxSteps;
        this.budget = cellBudget;
    }

    public void clear() {
        undo.clear();
        redo.clear();
        pendSheets = null;
        pendBases = null;
        pendStruct = null;
        pendLabel = null;
    }

    /** Call before every edit. The first sheet is the one being edited; others are also tracked. */
    /** Returns true when the previous step turned out to contain a change. */
    public boolean checkpoint(List<Sheet> sheets) {
        return checkpoint(sheets, null);
    }

    /** As above, with a name for the step that follows (shown in the history list). A null label keeps an earlier one. */
    public boolean checkpoint(List<Sheet> sheets, String label) {
        if (pendSheets != null && pendSheets.equals(sheets) && !changedSincePending()) { // nothing happened: keep the baseline
            if (label != null && !label.isEmpty()) pendLabel = label;
            return false;
        }
        boolean had = finalizePending();
        pendLabel = label;
        pendSheets = new ArrayList<>(sheets);
        pendBases = new ArrayList<>();
        for (Sheet s : sheets) pendBases.add(s.saveState());
        pendStruct = wb == null ? null : Struct.of(wb);
        return had;
    }

    private boolean changedSincePending() {
        if (pendStruct != null && wb != null && !pendStruct.same(Struct.of(wb))) return true;
        for (int i = 0; i < pendSheets.size(); i++) {
            if (diff(pendSheets.get(i), pendBases.get(i), true) != null) return true;
        }
        return false;
    }

    public boolean checkpoint(Sheet s) {
        List<Sheet> l = new ArrayList<>();
        l.add(s);
        return checkpoint(l);
    }

    /** Turns the changes since the baseline into an undo step. Returns true when there was a change. */
    private boolean finalizePending() {
        if (pendSheets == null) return false;
        Entry e = new Entry();
        for (int i = 0; i < pendSheets.size(); i++) {
            Part p = diff(pendSheets.get(i), pendBases.get(i));
            if (p != null) e.parts.add(p);
        }
        if (pendStruct != null && wb != null && !pendStruct.same(Struct.of(wb))) e.struct = pendStruct;
        e.label = pendLabel != null && !pendLabel.isEmpty() ? pendLabel : describe(e);
        pendLabel = null;
        pendSheets = null;
        pendBases = null;
        pendStruct = null;
        if (!e.parts.isEmpty() || e.struct != null) {
            undo.push(e);
            redo.clear(); // a new change starts a new branch
            trim(undo);
            return true;
        }
        return false;
    }

    private static Part diff(Sheet sheet, Sheet.State base) {
        return diff(sheet, base, false);
    }

    /** With peek = true the baseline is left untouched (only used to ask whether anything changed). */
    private static Part diff(Sheet sheet, Sheet.State base, boolean peek) {
        Part p = new Part();
        p.sheet = sheet;
        Map<Long, Cell> cur = sheet.rawMap();
        for (Map.Entry<Long, Cell> e : cur.entrySet()) {
            Cell b = base.cells.get(e.getKey());
            if (b == null || !b.sameStored(e.getValue())) p.cells.put(e.getKey(), b == null ? null : b.copy());
        }
        for (Map.Entry<Long, Cell> e : base.cells.entrySet()) {
            if (!cur.containsKey(e.getKey())) p.cells.put(e.getKey(), e.getValue().copy());
        }
        if (!sheet.sameLayout(base)) {
            p.layout = base;
            if (!peek) p.layout.cells = new HashMap<>();
        }
        return p.cells.isEmpty() && p.layout == null ? null : p;
    }

    private void trim(ArrayDeque<Entry> d) {
        while (d.size() > maxSteps) d.removeLast();
        long total = 0;
        for (Entry e : d) total += e.size();
        while (d.size() > 1 && total > budget) total -= d.removeLast().size();
    }

    private Entry apply(Entry e) {
        Entry inv = new Entry();
        inv.label = e.label;
        if (e.struct != null && wb != null) {
            inv.struct = Struct.of(wb);
            e.struct.restoreInto(wb);
        }
        for (Part p : e.parts) {
            Part q = new Part();
            q.sheet = p.sheet;
            if (p.layout != null) {
                q.layout = p.sheet.saveLayout();
                p.sheet.restoreLayout(p.layout);
            }
            q.cells = p.sheet.swapCells(p.cells);
            inv.parts.add(q);
        }
        return inv;
    }

    /** Undoes the last step; returns the main sheet affected, or null if there was nothing to undo. */
    public Sheet undo() {
        finalizePending();
        if (undo.isEmpty()) return null;
        Entry e = undo.pop();
        redo.push(apply(e));
        trim(redo);
        return affected(e);
    }

    private static String describe(Entry e) {
        if (e.parts.isEmpty()) return e.struct != null ? "Sheets changed" : "Change";
        long n = 0;
        for (Part p : e.parts) n += p.cells.size();
        return n > 0 ? n + (n == 1 ? " cell changed" : " cells changed") : "Layout changed";
    }

    /** Names of the steps that can be undone, newest first. */
    public List<String> undoLabels() {
        finalizePending();
        List<String> l = new ArrayList<>();
        for (Entry e : undo) l.add(e.label);
        return l;
    }

    /** Names of the steps that can be redone, next one first. */
    public List<String> redoLabels() {
        finalizePending();
        List<String> l = new ArrayList<>();
        for (Entry e : redo) l.add(e.label);
        return l;
    }

    private Sheet affected(Entry e) {
        if (!e.parts.isEmpty()) return e.parts.get(0).sheet;
        if (wb != null && preferred != null && wb.sheets.contains(preferred)) return preferred;
        return wb == null ? null : wb.firstVisible();
    }

    public Sheet redo() {
        finalizePending();
        if (redo.isEmpty()) return null;
        Entry e = redo.pop();
        undo.push(apply(e));
        trim(undo);
        return affected(e);
    }

    public int undoSteps() {
        return undo.size();
    }

    public int redoSteps() {
        if (pendSheets != null && changedSincePending()) return 0;
        return redo.size();
    }
}
