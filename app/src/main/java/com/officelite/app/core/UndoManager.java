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

    private static final class Entry {
        final List<Part> parts = new ArrayList<>();
        long size() {
            long n = 1;
            for (Part p : parts) n += p.cells.size() + (p.layout == null ? 0 : 50);
            return n;
        }
    }

    private final int maxSteps;
    private final long budget;
    private final ArrayDeque<Entry> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private List<Sheet> pendSheets;
    private List<Sheet.State> pendBases;

    public UndoManager(int maxSteps, long cellBudget) {
        this.maxSteps = maxSteps;
        this.budget = cellBudget;
    }

    public void clear() {
        undo.clear();
        redo.clear();
        pendSheets = null;
        pendBases = null;
    }

    /** Call before every edit. The first sheet is the one being edited; others are also tracked. */
    public void checkpoint(List<Sheet> sheets) {
        finalizePending();
        pendSheets = new ArrayList<>(sheets);
        pendBases = new ArrayList<>();
        for (Sheet s : sheets) pendBases.add(s.saveState());
        redo.clear();
    }

    public void checkpoint(Sheet s) {
        List<Sheet> l = new ArrayList<>();
        l.add(s);
        checkpoint(l);
    }

    private void finalizePending() {
        if (pendSheets == null) return;
        Entry e = new Entry();
        for (int i = 0; i < pendSheets.size(); i++) {
            Part p = diff(pendSheets.get(i), pendBases.get(i));
            if (p != null) e.parts.add(p);
        }
        pendSheets = null;
        pendBases = null;
        if (!e.parts.isEmpty()) {
            undo.push(e);
            trim(undo);
        }
    }

    private static Part diff(Sheet sheet, Sheet.State base) {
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
            p.layout.cells = new HashMap<>();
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
        return e.parts.get(0).sheet;
    }

    public Sheet redo() {
        finalizePending();
        if (redo.isEmpty()) return null;
        Entry e = redo.pop();
        undo.push(apply(e));
        trim(undo);
        return e.parts.get(0).sheet;
    }

    public int undoSteps() {
        return undo.size();
    }

    public int redoSteps() {
        return redo.size();
    }
}
