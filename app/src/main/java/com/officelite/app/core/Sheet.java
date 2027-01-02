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
    private final CellMap cellMap = new CellMap();
    /** Set while the cells of this sheet are still in the file (lazy loading); run once, on first access. */
    private volatile Runnable lazyCells;

    /** Defers loading the cells until something reads or writes them. */
    public void setLazyCells(Runnable loader) {
        lazyCells = loader;
    }

    /** Makes room for about n cells up front (avoids repeated table growth while loading). */
    public void reserveCells(int n) {
        cellMap.reserve(n);
    }

    public boolean isLoaded() {
        return lazyCells == null;
    }

    /** One sheet is read at a time: the readers share state. */
    private static final Object LOAD_LOCK = new Object();
    private Thread loading;
    /**
     * Formula cells of this sheet whose inputs changed but which have not been calculated again yet; that
     * happens when the sheet is shown (or before saving, printing and the like).
     */
    public final Set<Long> pending = new java.util.LinkedHashSet<>();

    /** Loads the cells now if they are still in the file. */
    public void ensureLoaded() {
        if (lazyCells == null) return;
        // may run on a background thread: anyone else who needs these cells waits here until they are all in
        synchronized (LOAD_LOCK) {
            Runnable r = lazyCells;
            if (r == null || loading == Thread.currentThread()) return;
            loading = Thread.currentThread();
            try {
                r.run();
            } finally {
                lazyCells = null;
                loading = null;
            }
        }
    }

    private CellMap cells() {
        if (lazyCells != null) ensureLoaded();
        return cellMap;
    }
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
    // ---- view settings (not part of undo) ----
    /** Frozen panes: this many top rows / left columns stay in place while the rest scrolls. */
    public int freezeRows, freezeCols;
    /** Split window (not frozen): the top rows / left columns form panes that scroll on their own. */
    public int splitRows, splitCols;
    public boolean showGrid = true, showHeadings = true, showFormulas;
    /** 0 normal, 1 page layout, 2 page break preview. */
    public int viewMode;
    /** Zoom of this sheet in percent, 10 - 400. */
    public int zoomPct = 100;
    /** Page setup; part of the undo state. */
    public PageSetup page = new PageSetup();

    public void copyViewFrom(Sheet o) {
        freezeRows = o.freezeRows;
        freezeCols = o.freezeCols;
        splitRows = o.splitRows;
        splitCols = o.splitCols;
        showGrid = o.showGrid;
        showHeadings = o.showHeadings;
        showFormulas = o.showFormulas;
        viewMode = o.viewMode;
        zoomPct = o.zoomPct;
    }

    /** Tab colour (ARGB), 0 = none. */
    public int tabColor;
    /** Sheet protection, null = not protected. */
    public SheetProtection protection;
    /** Style applied to every cell of a whole column / row (Excel column & row formats). */
    public final Map<Integer, Cell> colStyles = new HashMap<>();
    public final Map<Integer, Cell> rowStyles = new HashMap<>();
    /** The edit that last restructured this sheet, so the workbook can fix references in other sheets. */
    public RefAdjust.Op lastOp;

    public boolean isProtected() {
        return protection != null;
    }

    /** Whether the cell may be edited: always on an unprotected sheet, otherwise only when it is unlocked. */
    public boolean canEdit(int row, int col) {
        if (protection == null) return true;
        Cell c = getIfPresent(row, col);
        if (c != null && c.unlocked()) return true;
        Cell cs = colStyles.get(col), rs = rowStyles.get(row);
        if (c == null) return (rs != null && rs.unlocked()) || (cs != null && cs.unlocked());
        return false;
    }

    /** True when every cell of the range may be edited. Blocks above 20000 cells count as locked. */
    public boolean canEditRange(int r0, int c0, int r1, int c1) {
        if (protection == null) return true;
        long area = (long) (r1 - r0 + 1) * (c1 - c0 + 1);
        if (area <= 20000) {
            for (int r = r0; r <= r1; r++) for (int c = c0; c <= c1; c++) if (!canEdit(r, c)) return false;
            return true;
        }
        return false; // a huge block on a protected sheet is never fully unlocked in practice
    }

    /** AutoFilter / advanced filter of this sheet, or null. */
    public DataFilter filter;
    /** Data-validation rules. */
    public final List<DataValidation> validations = new ArrayList<>();
    /** Outline levels of rows / columns (0 = none) and the collapsed groups (summaryLine * 16 + level). */
    public final Map<Integer, Integer> rowLevel = new HashMap<>(), colLevel = new HashMap<>();
    public final Set<Integer> collapsedRows = new HashSet<>(), collapsedCols = new HashSet<>();
    public boolean summaryBelow = true, summaryRight = true;
    /** Pivot tables that live on this sheet. */
    public final List<Pivot> pivots = new ArrayList<>();
    /** Embedded charts, slicer and timeline panels floating over the grid. */
    public final List<FloatObj> floats = new ArrayList<>();
    /** Sparkline groups (tiny charts inside cells). */
    public final List<Sparkline> sparklines = new ArrayList<>();
    /** The row/column edit that last restructured this sheet: {1 = rows else 0, at, n, 1 = insert else 0}. */
    public int[] lastStruct;

    /** The validation rule that covers the cell, or null. */
    public DataValidation validationAt(int row, int col) {
        for (int i = validations.size() - 1; i >= 0; i--) {
            if (validations.get(i).covers(row, col)) return validations.get(i);
        }
        return null;
    }

    /** Cells where the user chose "Ignore error": key -> mask of ErrorCheck rules. */
    public final Map<Long, Integer> ignoredChecks = new HashMap<>();

    /** Hyperlinks by cell key. */
    public final Map<Long, CellLink> links = new HashMap<>();
    /** What-if scenarios saved on this sheet. */
    public final List<Scenario> scenarios = new ArrayList<>();

    private void copyDataFrom(Sheet o) {
        links.clear();
        for (Map.Entry<Long, CellLink> e : o.links.entrySet()) links.put(e.getKey(), e.getValue().copy());
        scenarios.clear();
        for (Scenario sc : o.scenarios) scenarios.add(sc.copy());
        ignoredChecks.clear();
        ignoredChecks.putAll(o.ignoredChecks);
        filter = o.filter == null ? null : o.filter.copy();
        validations.clear();
        for (DataValidation v : o.validations) validations.add(v.copy());
        rowLevel.clear();
        rowLevel.putAll(o.rowLevel);
        colLevel.clear();
        colLevel.putAll(o.colLevel);
        collapsedRows.clear();
        collapsedRows.addAll(o.collapsedRows);
        collapsedCols.clear();
        collapsedCols.addAll(o.collapsedCols);
        summaryBelow = o.summaryBelow;
        summaryRight = o.summaryRight;
        pivots.clear();
        for (Pivot p : o.pivots) pivots.add(p.copy());
        floats.clear();
        for (FloatObj f : o.floats) floats.add(f.copy());
        sparklines.clear();
        for (Sparkline sp : o.sparklines) sparklines.add(sp.copy());
        page = o.page.copy();
    }

    /** Style template for a cell that has no stored data (column style wins over row style), or null. */
    public Cell styleTemplate(int row, int col) {
        if (colStyles.isEmpty() && rowStyles.isEmpty()) return null;
        Cell t = colStyles.get(col);
        return t != null ? t : rowStyles.get(row);
    }

    private Cell blankCell(int row, int col) {
        Cell c = new Cell();
        Cell t = styleTemplate(row, col);
        if (t != null) c.copyStyleFrom(t);
        return c;
    }

    /** Operations that would touch more cells than this are refused by the UI. */
    public static final int MAX_OP_CELLS = 1_000_000;

    private int modCount;
    /** Conditional-formatting rules in priority order (first = highest). */
    public final List<CondRule> condRules = new ArrayList<>();

    /** Changes whenever cells change; lets caches know when to recompute. */
    public int version() {
        return modCount;
    }
    private int extentMod = -1, extentRow = -1, extentCol = -1;

    public void touch() {
        modCount++;
    }

    /** Moves hyperlinks and scenario cells when rows or columns are inserted or deleted. */
    private void adjustLinks(boolean rows, int at, int n, boolean insert) {
        if (!links.isEmpty()) {
            Map<Long, CellLink> moved = new HashMap<>();
            for (Map.Entry<Long, CellLink> e : links.entrySet()) {
                int r = rowOf(e.getKey()), c = colOf(e.getKey());
                int p = rows ? r : c;
                if (insert) {
                    if (p >= at) p += n;
                } else if (p >= at + n) {
                    p -= n;
                } else if (p >= at) {
                    continue;
                }
                moved.put(rows ? key(p, c) : key(r, p), e.getValue());
            }
            links.clear();
            links.putAll(moved);
        }
        for (Scenario sc : scenarios) {
            for (int i = sc.cells.size() - 1; i >= 0; i--) {
                int[] c = sc.cells.get(i);
                int p = rows ? c[0] : c[1];
                if (insert) {
                    if (p >= at) p += n;
                } else if (p >= at + n) {
                    p -= n;
                } else if (p >= at) {
                    sc.cells.remove(i);
                    sc.values.remove(i);
                    continue;
                }
                if (rows) c[0] = p; else c[1] = p;
            }
        }
    }

    public void copySizesFrom(Sheet o) {
        copyDataFrom(o);
        condRules.clear();
        for (CondRule cr : o.condRules) condRules.add(cr.copy());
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
        colStyles.clear();
        for (Map.Entry<Integer, Cell> e : o.colStyles.entrySet()) colStyles.put(e.getKey(), e.getValue().copy());
        rowStyles.clear();
        for (Map.Entry<Integer, Cell> e : o.rowStyles.entrySet()) rowStyles.put(e.getKey(), e.getValue().copy());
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
        Cell c = cells().getL(key(row, col));
        return c == null ? blankCell(row, col) : c;
    }

    public Cell getIfPresent(int row, int col) {
        return cells().getL(key(row, col));
    }

    public void set(int row, int col, Cell cell) {
        modCount++;
        if (cell == null || (cell.isEmpty() && !cell.hasStyle() && styleTemplate(row, col) == null)) {
            cells().removeL(key(row, col));
        } else {
            cells().putL(key(row, col), cell);
        }
    }

    public void setRawContent(int row, int col, String rawContent) {
        Cell existing = cells().get(key(row, col));
        if (existing == null) existing = blankCell(row, col);
        existing.rawContent = rawContent == null ? "" : rawContent;
        if (!existing.rawContent.isEmpty()) existing.spillAnchor = -1; // typed content replaces a spilled value
        existing.importedCache = null;
        set(row, col, existing);
    }

    public void clearContents(int r0, int c0, int r1, int c1) {
        long area = (long) (r1 - r0 + 1) * (c1 - c0 + 1);
        if (area > cells().size()) {
            // huge range (whole column, select-all): walk the stored cells instead
            for (Long k : snapshotKeys()) {
                int r = rowOf(k), c = colOf(k);
                if (r < r0 || r > r1 || c < c0 || c > c1) continue;
                Cell cell = cells().get(k);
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
                Cell cell = cells().get(key(r, c));
                if (cell != null) {
                    cell.rawContent = "";
                    cell.importedCache = null;
                    set(r, c, cell);
                }
            }
        }
    }

    public Iterable<Map.Entry<Long, Cell>> entries() {
        return cells().entrySet();
    }

    public List<Long> snapshotKeys() {
        return new ArrayList<>(cells().keySet());
    }

    /** Deep copy of all cells, for undo. */
    public Map<Long, Cell> snapshot() {
        Map<Long, Cell> copy = new HashMap<>();
        for (Map.Entry<Long, Cell> e : cells().entrySet()) copy.put(e.getKey(), e.getValue().copy());
        return copy;
    }

    public void restore(Map<Long, Cell> snap) {
        modCount++;
        cells().clear();
        for (Map.Entry<Long, Cell> e : snap.entrySet()) cells().put(e.getKey(), e.getValue().copy());
    }

    public Map<Long, Cell> rawMap() {
        return cells();
    }

    public int cellCount() {
        return cells().size();
    }

    private void computeExtent() {
        if (extentMod == modCount) return;
        int mr = -1, mc = -1;
        for (Map.Entry<Long, Cell> e : cells().entrySet()) {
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
        public Map<Integer, Cell> colStyles, rowStyles;
        public List<CondRule> condRules = new ArrayList<>();
        public int freezeRows, freezeCols, splitRows, splitCols;
        public Sheet data; // holds filter / validations / outline copies
        public int cellCount() {
            return cells.size();
        }
    }

    /** Layout only (no cells): merges, hidden lines, sizes, row/column styles. */
    public State saveLayout() {
        State st = new State();
        st.cells = new HashMap<>();
        st.merges = new ArrayList<>();
        for (int[] m : merges) st.merges.add(m.clone());
        st.hiddenRows = new HashSet<>(hiddenRows);
        st.hiddenCols = new HashSet<>(hiddenCols);
        st.colWidths = new HashMap<>(colWidths);
        st.rowHeights = new HashMap<>(rowHeights);
        st.colStyles = new HashMap<>();
        for (Map.Entry<Integer, Cell> e : colStyles.entrySet()) st.colStyles.put(e.getKey(), e.getValue().copy());
        st.rowStyles = new HashMap<>();
        for (Map.Entry<Integer, Cell> e : rowStyles.entrySet()) st.rowStyles.put(e.getKey(), e.getValue().copy());
        for (CondRule cr : condRules) st.condRules.add(cr.copy());
        st.freezeRows = freezeRows; st.freezeCols = freezeCols; st.splitRows = splitRows; st.splitCols = splitCols;
        st.data = new Sheet("", 1, 1);
        st.data.copyDataFrom(this);
        return st;
    }

    public void restoreLayout(State st) {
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
        colStyles.clear();
        for (Map.Entry<Integer, Cell> e : st.colStyles.entrySet()) colStyles.put(e.getKey(), e.getValue().copy());
        rowStyles.clear();
        for (Map.Entry<Integer, Cell> e : st.rowStyles.entrySet()) rowStyles.put(e.getKey(), e.getValue().copy());
        condRules.clear();
        for (CondRule cr : st.condRules) condRules.add(cr.copy());
        freezeRows = st.freezeRows; freezeCols = st.freezeCols; splitRows = st.splitRows; splitCols = st.splitCols;
        if (st.data != null) copyDataFrom(st.data);
        modCount++;
    }

    public boolean sameLayout(State o) {
        if (merges.size() != o.merges.size()) return false;
        for (int i = 0; i < merges.size(); i++) {
            if (!java.util.Arrays.equals(merges.get(i), o.merges.get(i))) return false;
        }
        return freezeRows == o.freezeRows && freezeCols == o.freezeCols && splitRows == o.splitRows && splitCols == o.splitCols
                && hiddenRows.equals(o.hiddenRows) && hiddenCols.equals(o.hiddenCols)
                && colWidths.equals(o.colWidths) && rowHeights.equals(o.rowHeights)
                && sameStyles(colStyles, o.colStyles) && sameStyles(rowStyles, o.rowStyles)
                && sameRules(o.condRules) && sameData(o.data);
    }

    private boolean sameData(Sheet d) {
        if (d == null) return true;
        if ((filter == null) != (d.filter == null)) return false;
        if (filter != null && !filter.key().equals(d.filter.key())) return false;
        if (validations.size() != d.validations.size()) return false;
        for (int i = 0; i < validations.size(); i++) {
            if (!validations.get(i).key().equals(d.validations.get(i).key())) return false;
        }
        if (pivots.size() != d.pivots.size()) return false;
        for (int i = 0; i < pivots.size(); i++) if (!pivots.get(i).sig().equals(d.pivots.get(i).sig())) return false;
        if (floats.size() != d.floats.size()) return false;
        for (int i = 0; i < floats.size(); i++) if (!floats.get(i).sig().equals(d.floats.get(i).sig())) return false;
        if (sparklines.size() != d.sparklines.size()) return false;
        for (int i = 0; i < sparklines.size(); i++) if (!sparklines.get(i).sig().equals(d.sparklines.get(i).sig())) return false;
        if (links.size() != d.links.size()) return false;
        for (Map.Entry<Long, CellLink> e : links.entrySet()) {
            CellLink x = d.links.get(e.getKey());
            if (x == null || !x.sig().equals(e.getValue().sig())) return false;
        }
        if (scenarios.size() != d.scenarios.size()) return false;
        for (int i = 0; i < scenarios.size(); i++) if (!scenarios.get(i).sig().equals(d.scenarios.get(i).sig())) return false;
        if (!page.sig().equals(d.page.sig())) return false;
        return rowLevel.equals(d.rowLevel) && colLevel.equals(d.colLevel) && collapsedRows.equals(d.collapsedRows)
                && collapsedCols.equals(d.collapsedCols) && summaryBelow == d.summaryBelow && summaryRight == d.summaryRight;
    }

    private boolean sameRules(List<CondRule> o) {
        if (condRules.size() != o.size()) return false;
        for (int i = 0; i < o.size(); i++) {
            if (!condRules.get(i).key().equals(o.get(i).key())) return false;
        }
        return true;
    }

    private static boolean sameStyles(Map<Integer, Cell> a, Map<Integer, Cell> b) {
        if (a.size() != b.size()) return false;
        for (Map.Entry<Integer, Cell> e : a.entrySet()) {
            if (!e.getValue().sameStored(b.get(e.getKey()))) return false;
        }
        return true;
    }

    public State saveState() {
        State st = saveLayout();
        st.cells = snapshot();
        return st;
    }

    public void restoreState(State st) {
        restore(st.cells);
        restoreLayout(st);
    }

    /**
     * Applies a cell diff (key -> value to put, null = remove) and returns the inverse diff.
     * Used by undo so a step only stores the cells it changed.
     */
    public Map<Long, Cell> swapCells(Map<Long, Cell> diff) {
        modCount++;
        Map<Long, Cell> inverse = new HashMap<>();
        for (Map.Entry<Long, Cell> e : diff.entrySet()) {
            Cell cur = cells().get(e.getKey());
            inverse.put(e.getKey(), cur == null ? null : cur.copy());
            if (e.getValue() == null) cells().remove(e.getKey());
            else cells().put(e.getKey(), e.getValue().copy());
        }
        return inverse;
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
            Cell cell = cells().get(k);
            if (cell != null) {
                cell.rawContent = "";
                cell.importedCache = null;
                cell.bgColor(0);
                cell.border(false);
                set(r, c, cell);
            }
        }
        merges.add(new int[]{r0, c0, r1, c1});
        modCount++;
        return true;
    }

    /** True if merging would discard content from cells other than the top-left one. */
    public boolean mergeWouldDiscard(int r0, int c0, int r1, int c1) {
        for (Map.Entry<Long, Cell> e : cells().entrySet()) {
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
        for (Map.Entry<Long, Cell> e : cells().entrySet()) {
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
        cells().clear();
        cells().putAll(moved);
        final RefAdjust.Op op = RefAdjust.cellShift(vertical, insert, start, end, bandStart, bandEnd);
        lastOp = op;
        for (Cell cell : cells().values()) {
            if (cell.isFormula()) {
                String adj = RefAdjust.apply(cell.rawContent, op, null);
                if (!adj.equals(cell.rawContent)) {
                    cell.rawContent = adj;
                    cell.importedCache = null;
                }
            }
        }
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
        Map<Integer, Cell> styles = rows ? rowStyles : colStyles;
        Map<Integer, Cell> nst = new HashMap<>();
        for (Map.Entry<Integer, Cell> e : styles.entrySet()) {
            int np = mapIndex(e.getKey(), at, n, insert);
            if (np >= 0 && np < limit) nst.put(np, e.getValue());
        }
        styles.clear();
        styles.putAll(nst);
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

    /** Moves / resizes a block {r0,c0,r1,c1} for an insert or delete; false if the block vanished. */
    private static boolean adjustBlock(int[] m, boolean rows, int at, int n, boolean insert) {
        int lo = rows ? 0 : 1, hi = rows ? 2 : 3;
        if (insert) {
            if (at <= m[lo]) {
                m[lo] += n;
                m[hi] += n;
            } else if (at <= m[hi]) {
                m[hi] += n;
            }
            return true;
        }
        int a = m[lo], b = m[hi];
        int na = a < at ? a : (a >= at + n ? a - n : at);
        int nb = b < at ? b : (b >= at + n ? b - n : at - 1);
        if (nb < na) return false;
        m[lo] = na;
        m[hi] = nb;
        return true;
    }

    private void restructureData(boolean rows, int at, int n, boolean insert, RefAdjust.Op op) {
        int limit = rows ? rowCount : colCount;
        // outline levels + collapsed groups
        Map<Integer, Integer> lv = rows ? rowLevel : colLevel;
        Map<Integer, Integer> nl = new HashMap<>();
        for (Map.Entry<Integer, Integer> e : lv.entrySet()) {
            int np = mapIndex(e.getKey(), at, n, insert);
            if (np >= 0 && np < limit) nl.put(np, e.getValue());
        }
        if (insert) {
            int above = nl.containsKey(at - 1) ? nl.get(at - 1) : 0, below = nl.containsKey(at + n) ? nl.get(at + n) : 0;
            int fill = Math.min(above, below);
            if (fill > 0) for (int i = at; i < at + n && i < limit; i++) nl.put(i, fill);
        }
        lv.clear();
        lv.putAll(nl);
        Set<Integer> coll = rows ? collapsedRows : collapsedCols;
        Set<Integer> nc = new HashSet<>();
        for (int k : coll) {
            int sm = Math.floorDiv(k, 16), level = Math.floorMod(k, 16);
            int ns = sm < 0 ? sm : mapIndex(sm, at, n, insert);
            if (ns >= -1) nc.add(ns * 16 + level);
        }
        coll.clear();
        coll.addAll(nc);
        // filter
        if (filter != null) {
            boolean headerGone = rows && !insert && filter.range[0] >= at && filter.range[0] < at + n;
            if (headerGone || !adjustBlock(filter.range, rows, at, n, insert)) {
                filter = null;
            } else {
                Set<Integer> hs = new HashSet<>();
                if (rows) {
                    for (int r : filter.hidden) {
                        int np = mapIndex(r, at, n, insert);
                        if (np >= 0 && np < limit) hs.add(np);
                    }
                    filter.hidden.clear();
                    filter.hidden.addAll(hs);
                }
                Map<Integer, DataFilter.Criteria> nm = new java.util.TreeMap<>();
                if (!rows) {
                    for (Map.Entry<Integer, DataFilter.Criteria> e : filter.cols.entrySet()) {
                        int np = mapIndex(e.getKey(), at, n, insert);
                        if (np >= 0) nm.put(np, e.getValue());
                    }
                    filter.cols.clear();
                    filter.cols.putAll(nm);
                }
                if (filter.advList != null && (!adjustBlock(filter.advList, rows, at, n, insert)
                        || filter.advCrit == null || !adjustBlock(filter.advCrit, rows, at, n, insert))) {
                    filter.advList = null;
                    filter.advCrit = null;
                }
            }
        }
        // pivot tables: source range and output position follow the edit
        for (Iterator<Pivot> it = pivots.iterator(); it.hasNext(); ) {
            Pivot p = it.next();
            if (p.srcSheet.equalsIgnoreCase(name) && !adjustBlock(p.src, rows, at, n, insert)) {
                it.remove();
                continue;
            }
            if (p.lastRect != null) {
                if (adjustBlock(p.lastRect, rows, at, n, insert)) {
                    p.destRow = p.lastRect[0];
                    p.destCol = p.lastRect[1];
                } else {
                    p.lastRect = null;
                }
            }
        }
        page.adjust(rows, at, n, insert);
        for (FloatObj fo : floats) fo.adjust(rows, at, n, insert);
        adjustLinks(rows, at, n, insert);
        for (java.util.Iterator<Sparkline> it = sparklines.iterator(); it.hasNext(); ) if (!it.next().adjust(rows, at, n, insert)) it.remove();
        // validations
        for (Iterator<DataValidation> it = validations.iterator(); it.hasNext(); ) {
            DataValidation v = it.next();
            for (Iterator<int[]> ri = v.ranges.iterator(); ri.hasNext(); ) {
                if (!adjustBlock(ri.next(), rows, at, n, insert)) ri.remove();
            }
            if (v.ranges.isEmpty()) {
                it.remove();
                continue;
            }
            if (v.f1.startsWith("=")) v.f1 = RefAdjust.apply(v.f1, op, null);
            if (v.f2.startsWith("=")) v.f2 = RefAdjust.apply(v.f2, op, null);
        }
    }

    private void restructureRules(boolean rows, int at, int n, boolean insert, RefAdjust.Op op) {
        int lo = rows ? 0 : 1, hi = rows ? 2 : 3;
        for (Iterator<CondRule> it = condRules.iterator(); it.hasNext(); ) {
            CondRule cr = it.next();
            for (Iterator<int[]> ri = cr.ranges.iterator(); ri.hasNext(); ) {
                int[] m = ri.next();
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
                        ri.remove();
                        continue;
                    }
                    m[lo] = na;
                    m[hi] = nb;
                }
            }
            if (cr.ranges.isEmpty()) {
                it.remove();
                continue;
            }
            if (cr.v1.startsWith("=")) cr.v1 = RefAdjust.apply(cr.v1, op, null);
            if (cr.v2.startsWith("=")) cr.v2 = RefAdjust.apply(cr.v2, op, null);
        }
    }

    private void restructure(boolean rows, int at, int n, boolean insert) {
        modCount++;
        restructureLayout(rows, at, n, insert);
        final RefAdjust.Op op = insert ? RefAdjust.insert(rows, at, n) : RefAdjust.delete(rows, at, n);
        restructureRules(rows, at, n, insert, op);
        restructureData(rows, at, n, insert, op);
        lastOp = op;
        lastStruct = new int[]{rows ? 1 : 0, at, n, insert ? 1 : 0};
        Map<Long, Cell> moved = new HashMap<>();
        for (Map.Entry<Long, Cell> e : cells().entrySet()) {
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
                cell.rawContent = RefAdjust.apply(cell.rawContent, op, null);
                cell.importedCache = null;
            }
            moved.put(rows ? key(newPos, c) : key(r, newPos), cell);
        }
        cells().clear();
        cells().putAll(moved);
    }

    /** Moves the source range of pivots on this sheet that read from the edited sheet. */
    public void applyPivotSources(Sheet edited) {
        int[] st = edited.lastStruct;
        if (st == null || edited == this) return;
        for (Iterator<Pivot> it = pivots.iterator(); it.hasNext(); ) {
            Pivot p = it.next();
            if (p.srcSheet.equalsIgnoreCase(edited.name) && !adjustBlock(p.src, st[0] == 1, st[1], st[2], st[3] == 1)) it.remove();
        }
    }

    /** Fixes references that point at sheet `target` (written Sheet!A1) after it was restructured. */
    public void applyPrefixed(String target, RefAdjust.Op op) {
        if (op == null) return;
        for (Cell cell : cells().values()) {
            if (cell.isFormula() && cell.rawContent.indexOf('!') >= 0) {
                String adj = RefAdjust.apply(cell.rawContent, op, target);
                if (!adj.equals(cell.rawContent)) {
                    cell.rawContent = adj;
                    cell.importedCache = null;
                }
            }
        }
        modCount++;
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
