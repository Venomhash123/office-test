package com.officelite.app.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A sparse spreadsheet grid; cells are created lazily. */
public class Sheet {

    public String name;
    public final int rowCount;
    public final int colCount;
    private final Map<Long, Cell> cells = new HashMap<>();
    /** Custom column widths in dp (at 100% zoom), by column index. */
    public final Map<Integer, Float> colWidths = new HashMap<>();
    /** Custom row heights in dp (at 100% zoom), by row index. */
    public final Map<Integer, Float> rowHeights = new HashMap<>();

    public void copySizesFrom(Sheet o) {
        colWidths.clear();
        colWidths.putAll(o.colWidths);
        rowHeights.clear();
        rowHeights.putAll(o.rowHeights);
    }

    public Sheet(String name, int rowCount, int colCount) {
        this.name = name;
        this.rowCount = rowCount;
        this.colCount = colCount;
    }

    public static long key(int row, int col) {
        return ((long) row << 32) | (col & 0xffffffffL);
    }

    public static int rowOf(long key) {
        return (int) (key >> 32);
    }

    public static int colOf(long key) {
        return (int) key;
    }

    /** Returns the stored cell or a fresh unstored empty one. */
    public Cell get(int row, int col) {
        Cell c = cells.get(key(row, col));
        return c == null ? new Cell() : c;
    }

    public Cell getIfPresent(int row, int col) {
        return cells.get(key(row, col));
    }

    public void set(int row, int col, Cell cell) {
        if (cell == null || (cell.isEmpty() && !cell.hasStyle())) {
            cells.remove(key(row, col));
        } else {
            cells.put(key(row, col), cell);
        }
    }

    public void setRawContent(int row, int col, String rawContent) {
        Cell existing = cells.get(key(row, col));
        if (existing == null) existing = new Cell();
        existing.rawContent = rawContent == null ? "" : rawContent;
        existing.importedCache = null;
        set(row, col, existing);
    }

    public void clearContents(int r0, int c0, int r1, int c1) {
        for (int r = r0; r <= r1; r++) {
            for (int c = c0; c <= c1; c++) {
                Cell cell = cells.get(key(r, c));
                if (cell != null) {
                    cell.rawContent = "";
                    cell.importedCache = null;
                    set(r, c, cell);
                }
            }
        }
    }

    public Iterable<Map.Entry<Long, Cell>> entries() {
        return cells.entrySet();
    }

    public List<Long> snapshotKeys() {
        return new ArrayList<>(cells.keySet());
    }

    /** Deep copy of all cells, for undo. */
    public Map<Long, Cell> snapshot() {
        Map<Long, Cell> copy = new HashMap<>();
        for (Map.Entry<Long, Cell> e : cells.entrySet()) copy.put(e.getKey(), e.getValue().copy());
        return copy;
    }

    public void restore(Map<Long, Cell> snap) {
        cells.clear();
        for (Map.Entry<Long, Cell> e : snap.entrySet()) cells.put(e.getKey(), e.getValue().copy());
    }

    public Map<Long, Cell> rawMap() {
        return cells;
    }

    public int usedMaxRow() {
        int m = -1;
        for (Map.Entry<Long, Cell> e : cells.entrySet()) {
            if (!e.getValue().isEmpty() || e.getValue().hasStyle()) m = Math.max(m, rowOf(e.getKey()));
        }
        return m;
    }

    public int usedMaxCol() {
        int m = -1;
        for (Map.Entry<Long, Cell> e : cells.entrySet()) {
            if (!e.getValue().isEmpty() || e.getValue().hasStyle()) m = Math.max(m, colOf(e.getKey()));
        }
        return m;
    }

    // ---- structure edits (formula references on this sheet are adjusted) ----

    public void insertRows(int at, int n) {
        restructure(true, at, n, true);
    }

    public void deleteRows(int at, int n) {
        restructure(true, at, n, false);
    }

    public void insertCols(int at, int n) {
        restructure(false, at, n, true);
    }

    public void deleteCols(int at, int n) {
        restructure(false, at, n, false);
    }

    private void restructure(boolean rows, int at, int n, boolean insert) {
        Map<Long, Cell> moved = new HashMap<>();
        for (Map.Entry<Long, Cell> e : cells.entrySet()) {
            int r = rowOf(e.getKey()), c = colOf(e.getKey());
            int pos = rows ? r : c;
            int newPos;
            if (insert) {
                newPos = pos >= at ? pos + n : pos;
            } else if (pos >= at && pos < at + n) {
                continue; // deleted
            } else {
                newPos = pos >= at + n ? pos - n : pos;
            }
            int limit = rows ? rowCount : colCount;
            if (newPos >= limit) continue;
            Cell cell = e.getValue();
            if (cell.isFormula()) {
                cell.rawContent = insert
                        ? FormulaShifter.onInsert(cell.rawContent, rows, at, n)
                        : FormulaShifter.onDelete(cell.rawContent, rows, at, n);
                cell.importedCache = null;
            }
            moved.put(rows ? key(newPos, c) : key(r, newPos), cell);
        }
        cells.clear();
        cells.putAll(moved);
    }

    // ---- A1 helpers ----

    public static String colToLetters(int col) {
        StringBuilder sb = new StringBuilder();
        int c = col;
        do {
            sb.insert(0, (char) ('A' + (c % 26)));
            c = c / 26 - 1;
        } while (c >= 0);
        return sb.toString();
    }

    public static int lettersToCol(String letters) {
        int col = 0;
        for (int i = 0; i < letters.length(); i++) {
            col = col * 26 + (Character.toUpperCase(letters.charAt(i)) - 'A' + 1);
        }
        return col - 1;
    }

    public static String cellRef(int row, int col) {
        return colToLetters(col) + (row + 1);
    }
}
