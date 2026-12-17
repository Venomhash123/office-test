package com.officelite.app.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
    /** Hidden rows / columns (0-based). */
    public final Set<Integer> hiddenRows = new HashSet<>();
    public final Set<Integer> hiddenCols = new HashSet<>();
    /** Merged ranges as {row0, col0, row1, col1}; content lives in the top-left cell. */
    public final List<int[]> merges = new ArrayList<>();
    /** A hidden sheet is not shown as a tab (formulas can still use it). */
    public boolean hidden;

    /** Operations that would touch more cells than this are refused by the UI. */
    public static final int MAX_OP_CELLS = 1_000_000;

    private int modCount;
    private int extentMod = -1, extentRow = -1, extentCol = -1;

    public void copySizesFrom(Sheet o) {
        colWidths.clear();
        colWidths.putAll(o.colWidths);
        rowHeights.clear();
        rowHeights.putAll(o.rowHeights);
        hiddenRows.clear();
        hiddenRows.addAll(o.hiddenRows);
        hiddenCols.clear();
        hiddenCols.addAll(o.hiddenCols);
        merges.clear();
        for (int[] m : o.merges) merges.add(m.clone());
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
        modCount++;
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
        long area = (long) (r1 - r0 + 1) * (c1 - c0 + 1);
        if (area > cells.size()) {
            // huge range (whole column, select-all): walk the stored cells instead
            for (Long k : snapshotKeys()) {
                int r = rowOf(k), c = colOf(k);
                if (r < r0 || r > r1 || c < c0 || c > c1) continue;
                Cell cell = cells.get(k);
                if (cell != null) {
                    cell.rawContent = "";
                    cell.importedCache = null;
                    set(r, c, cell);
                }
            }
            return;
        }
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
        modCount++;
        cells.clear();
        for (Map.Entry<Long, Cell> e : snap.entrySet()) cells.put(e.getKey(), e.getValue().copy());
    }

    public Map<Long, Cell> rawMap() {
        return cells;
    }

    public int cellCount() {
        return cells.size();
    }

    private void computeExtent() {
        if (extentMod == modCount) return;
        int mr = -1, mc = -1;
        for (Map.Entry<Long, Cell> e : cells.entrySet()) {
            Cell c = e.getValue();
            if (!c.isEmpty() || c.hasStyle()) {
                mr = Math.max(mr, rowOf(e.getKey()));
                mc = Math.max(mc, colOf(e.getKey()));
            }
        }
        extentRow = mr;
        extentCol = mc;
        extentMod = modCount;
    }

    /** Last row holding content or formatting, or -1. Cached until the sheet changes. */
    public int usedMaxRow() {
        computeExtent();
        return extentRow;
    }

    public int usedMaxCol() {
        computeExtent();
        return extentCol;
    }

    /**
     * Clamps a huge range (whole rows / columns / select-all) to the used area so that
     * operations never walk 1,048,576 x 16,384 positions. Ranges that are already small
     * are returned unchanged. Result: {r0, c0, r1, c1}.
     */
    public int[] effectiveRange(int r0, int c0, int r1, int c1) {
        int er = r1, ec = c1;
        if (r1 >= rowCount - 1) er = Math.max(r0, usedMaxRow());
        if (c1 >= colCount - 1) ec = Math.max(c0, usedMaxCol());
        return new int[]{r0, c0, Math.min(er, r1), Math.min(ec, c1)};
    }

    // ---- full state (cells + layout) for undo ----

    /** Everything undo needs: cells, merges, hidden rows/cols, sizes, hidden flag. */
    public static final class State {
        public Map<Long, Cell> cells;
        public List<int[]> merges;
        public Set<Integer> hiddenRows, hiddenCols;
        public Map<Integer, Float> colWidths, rowHeights;
        public int cellCount() {
            return cells.size();
        }
    }

    public State saveState() {
        State st = new State();
        st.cells = snapshot();
        st.merges = new ArrayList<>();
        for (int[] m : merges) st.merges.add(m.clone());
        st.hiddenRows = new HashSet<>(hiddenRows);
        st.hiddenCols = new HashSet<>(hiddenCols);
        st.colWidths = new HashMap<>(colWidths);
        st.rowHeights = new HashMap<>(rowHeights);
        return st;
    }

    public void restoreState(State st) {
        restore(st.cells);
        merges.clear();
        for (int[] m : st.merges) merges.add(m.clone());
        hiddenRows.clear();
        hiddenRows.addAll(st.hiddenRows);
        hiddenCols.clear();
        hiddenCols.addAll(st.hiddenCols);
        colWidths.clear();
        colWidths.putAll(st.colWidths);
        rowHeights.clear();
        rowHeights.putAll(st.rowHeights);
    }

    // ---- merged cells ----

    /** The merge covering (row, col) or null. */
    public int[] mergeAt(int row, int col) {
        for (int[] m : merges) {
            if (row >= m[0] && row <= m[2] && col >= m[1] && col <= m[3]) return m;
        }
        return null;
    }

    /**
     * Merges the range into one cell. Only the top-left value is kept (like Excel). Existing
     * merges that overlap the range are dissolved first. Returns false for a single cell.
     */
    public boolean merge(int r0, int c0, int r1, int c1) {
        if (r0 > r1 || c0 > c1 || (r0 == r1 && c0 == c1)) return false;
        unmerge(r0, c0, r1, c1);
        int[] er = effectiveRange(r0, c0, r1, c1);
        for (Long k : snapshotKeys()) {
            int r = rowOf(k), c = colOf(k);
            if (r < r0 || r > r1 || c < c0 || c > c1 || (r == r0 && c == c0)) continue;
            Cell cell = cells.get(k);
            if (cell != null) {
                cell.rawContent = "";
                cell.importedCache = null;
                cell.bgColor = 0;
                cell.border = false;
                set(r, c, cell);
            }
        }
        merges.add(new int[]{r0, c0, r1, c1});
        modCount++;
        return true;
    }

    /** True if merging would discard content from cells other than the top-left one. */
    public boolean mergeWouldDiscard(int r0, int c0, int r1, int c1) {
        for (Map.Entry<Long, Cell> e : cells.entrySet()) {
            int r = rowOf(e.getKey()), c = colOf(e.getKey());
            if (r < r0 || r > r1 || c < c0 || c > c1 || (r == r0 && c == c0)) continue;
            if (!e.getValue().isEmpty()) return true;
        }
        return false;
    }

    /** Removes every merge that intersects the range. Returns how many were removed. */
    public int unmerge(int r0, int c0, int r1, int c1) {
        int n = 0;
        for (Iterator<int[]> it = merges.iterator(); it.hasNext(); ) {
            int[] m = it.next();
            if (m[0] <= r1 && m[2] >= r0 && m[1] <= c1 && m[3] >= c0) {
                it.remove();
                n++;
            }
        }
        return n;
    }

    // ---- hide / unhide ----

    public void setRowsHidden(int r0, int r1, boolean hide) {
        for (int r = r0; r <= r1; r++) {
            if (hide) hiddenRows.add(r);
            else hiddenRows.remove(r);
        }
    }

    public void setColsHidden(int c0, int c1, boolean hide) {
        for (int c = c0; c <= c1; c++) {
            if (hide) hiddenCols.add(c);
            else hiddenCols.remove(c);
        }
    }

    // ---- insert / delete cells (shift) ----

    /**
     * Inserts blank cells in the range and shifts the cells below (shiftDown) or to the right
     * of it. Formulas keep their text; references are NOT rewritten for partial shifts.
     * Returns false (and changes nothing) if a merged range would be cut by the shift.
     */
    public boolean insertCells(int r0, int c0, int r1, int c1, boolean shiftDown) {
        return shiftCells(r0, c0, r1, c1, shiftDown, true);
    }

    /** Deletes the cells in the range and shifts the following ones up or left. */
    public boolean deleteCells(int r0, int c0, int r1, int c1, boolean shiftUp) {
        return shiftCells(r0, c0, r1, c1, shiftUp, false);
    }

    private boolean shiftCells(int r0, int c0, int r1, int c1, boolean vertical, boolean insert) {
        // axis a = the direction cells move along, axis b = the band of columns/rows that moves
        final int aLo = vertical ? 0 : 1, aHi = vertical ? 2 : 3, bLo = vertical ? 1 : 0, bHi = vertical ? 3 : 2;
        final int start = vertical ? r0 : c0, end = vertical ? r1 : c1;
        final int bandStart = vertical ? c0 : r0, bandEnd = vertical ? c1 : r1;
        final int len = end - start + 1;
        final int limit = vertical ? rowCount : colCount;

        List<int[]> moving = new ArrayList<>();
        List<int[]> dying = new ArrayList<>();
        for (int[] m : merges) {
            if (m[bHi] < bandStart || m[bLo] > bandEnd) {
                // outside the band: cells there do not move
                continue;
            }
            if (m[aHi] < start) continue; // entirely before the edit
            boolean inBand = m[bLo] >= bandStart && m[bHi] <= bandEnd;
            if (!inBand) return false; // partly inside the band: would be cut
            if (insert) {
                if (m[aLo] >= start) moving.add(m);
                else return false; // straddles the insertion point
            } else {
                if (m[aLo] >= start && m[aHi] <= end) dying.add(m);
                else if (m[aLo] > end) moving.add(m);
                else return false; // overlaps the deleted block only partly
            }
        }
        modCount++;
        Map<Long, Cell> moved = new HashMap<>();
        for (Map.Entry<Long, Cell> e : cells.entrySet()) {
            int r = rowOf(e.getKey()), c = colOf(e.getKey());
            int band = vertical ? c : r;
            if (band < bandStart || band > bandEnd) {
                moved.put(e.getKey(), e.getValue());
                continue;
            }
            int pos = vertical ? r : c;
            int np;
            if (insert) {
                np = pos >= start ? pos + len : pos;
            } else if (pos >= start && pos <= end) {
                continue;
            } else {
                np = pos > end ? pos - len : pos;
            }
            if (np >= limit) continue;
            moved.put(vertical ? key(np, c) : key(r, np), e.getValue());
        }
        cells.clear();
        cells.putAll(moved);
        merges.removeAll(dying);
        int d = insert ? len : -len;
        for (int[] m : moving) {
            m[aLo] += d;
            m[aHi] += d;
        }
        return true;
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

    private static int mapIndex(int pos, int at, int n, boolean insert) {
        if (insert) return pos >= at ? pos + n : pos;
        if (pos >= at && pos < at + n) return -1;
        return pos >= at + n ? pos - n : pos;
    }

    private void restructureLayout(boolean rows, int at, int n, boolean insert) {
        Map<Integer, Float> sizes = rows ? rowHeights : colWidths;
        Set<Integer> hid = rows ? hiddenRows : hiddenCols;
        Map<Integer, Float> ns = new HashMap<>();
        int limit = rows ? rowCount : colCount;
        for (Map.Entry<Integer, Float> e : sizes.entrySet()) {
            int np = mapIndex(e.getKey(), at, n, insert);
            if (np >= 0 && np < limit) ns.put(np, e.getValue());
        }
        sizes.clear();
        sizes.putAll(ns);
        Set<Integer> nh = new HashSet<>();
        for (int i : hid) {
            int np = mapIndex(i, at, n, insert);
            if (np >= 0 && np < limit) nh.add(np);
        }
        hid.clear();
        hid.addAll(nh);
        int lo = rows ? 0 : 1, hi = rows ? 2 : 3;
        for (Iterator<int[]> it = merges.iterator(); it.hasNext(); ) {
            int[] m = it.next();
            if (insert) {
                if (at <= m[lo]) {
                    m[lo] += n;
                    m[hi] += n;
                } else if (at <= m[hi]) {
                    m[hi] += n;
                }
            } else {
                int a = m[lo], b = m[hi];
                int na = a < at ? a : (a >= at + n ? a - n : at);
                int nb = b < at ? b : (b >= at + n ? b - n : at - 1);
                if (nb < na) {
                    it.remove();
                    continue;
                }
                m[lo] = na;
                m[hi] = nb;
            }
            if (m[0] == m[2] && m[1] == m[3]) it.remove();
        }
    }

    private void restructure(boolean rows, int at, int n, boolean insert) {
        modCount++;
        restructureLayout(rows, at, n, insert);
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
