package com.officelite.app.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Group &amp; outline of rows or columns. Each line has a level (0 = not grouped, max 8). A "run" is a block of
 * consecutive lines with level &gt;= L; its summary line sits below (or above) it. Collapsed runs are stored by
 * summaryLine * 16 + level, and the lines they hide are kept in sheet.hiddenRows / hiddenCols.
 */
public final class Outline {
    private Outline() {
    }

    public static final int MAX_LEVEL = 8;

    /** One group: {level, start, end, summary}. */
    public static List<int[]> runs(Sheet sh, boolean rows) {
        Map<Integer, Integer> lv = rows ? sh.rowLevel : sh.colLevel;
        boolean below = rows ? sh.summaryBelow : sh.summaryRight;
        TreeMap<Integer, Integer> sorted = new TreeMap<>(lv);
        List<int[]> out = new ArrayList<>();
        int max = 0;
        for (int v : sorted.values()) max = Math.max(max, v);
        for (int level = 1; level <= max; level++) {
            int start = -1, prev = -2;
            for (Map.Entry<Integer, Integer> e : sorted.entrySet()) {
                if (e.getValue() < level) continue;
                int i = e.getKey();
                if (start < 0) {
                    start = i;
                } else if (i != prev + 1) {
                    out.add(new int[]{level, start, prev, below ? prev + 1 : start - 1});
                    start = i;
                }
                prev = i;
            }
            if (start >= 0) out.add(new int[]{level, start, prev, below ? prev + 1 : start - 1});
        }
        Collections.sort(out, (a, b) -> a[1] != b[1] ? Integer.compare(a[1], b[1]) : Integer.compare(a[0], b[0]));
        return out;
    }

    public static int levelOf(Sheet sh, boolean rows, int i) {
        Integer v = (rows ? sh.rowLevel : sh.colLevel).get(i);
        return v == null ? 0 : v;
    }

    public static int maxLevel(Sheet sh, boolean rows) {
        int m = 0;
        for (int v : (rows ? sh.rowLevel : sh.colLevel).values()) m = Math.max(m, v);
        return m;
    }

    private static int key(int summary, int level) {
        return summary * 16 + level;
    }

    public static boolean isCollapsed(Sheet sh, boolean rows, int[] run) {
        return (rows ? sh.collapsedRows : sh.collapsedCols).contains(key(run[3], run[0]));
    }

    /** Recomputes which grouped lines are hidden from the collapsed state. Lines with level 0 are left alone. */
    public static void refresh(Sheet sh, boolean rows) {
        Set<Integer> hid = rows ? sh.hiddenRows : sh.hiddenCols;
        Set<Integer> coll = rows ? sh.collapsedRows : sh.collapsedCols;
        Map<Integer, Integer> lv = rows ? sh.rowLevel : sh.colLevel;
        List<int[]> runs = runs(sh, rows);
        // drop collapsed flags of groups that no longer exist
        Set<Integer> live = new java.util.HashSet<>();
        for (int[] r : runs) live.add(key(r[3], r[0]));
        coll.retainAll(live);
        Set<Integer> shouldHide = new java.util.HashSet<>();
        for (int[] r : runs) {
            if (coll.contains(key(r[3], r[0]))) {
                for (int i = r[1]; i <= r[2]; i++) shouldHide.add(i);
            }
        }
        for (int i : lv.keySet()) {
            if (shouldHide.contains(i)) hid.add(i);
            else hid.remove(i);
        }
        sh.touch();
    }

    public static void group(Sheet sh, boolean rows, int a, int b) {
        Map<Integer, Integer> lv = rows ? sh.rowLevel : sh.colLevel;
        for (int i = Math.min(a, b); i <= Math.max(a, b); i++) lv.put(i, Math.min(MAX_LEVEL, levelOf(sh, rows, i) + 1));
        refresh(sh, rows);
    }

    public static void ungroup(Sheet sh, boolean rows, int a, int b) {
        Map<Integer, Integer> lv = rows ? sh.rowLevel : sh.colLevel;
        Set<Integer> hid = rows ? sh.hiddenRows : sh.hiddenCols;
        for (int i = Math.min(a, b); i <= Math.max(a, b); i++) {
            int l = levelOf(sh, rows, i) - 1;
            if (l <= 0) {
                lv.remove(i);
                hid.remove(i);
            } else {
                lv.put(i, l);
            }
        }
        refresh(sh, rows);
    }

    public static void clearAll(Sheet sh, boolean rows) {
        (rows ? sh.rowLevel : sh.colLevel).clear();
        (rows ? sh.collapsedRows : sh.collapsedCols).clear();
    }

    /** Collapses / expands the group(s) whose summary line is the given one. Returns false if there is none. */
    public static boolean toggle(Sheet sh, boolean rows, int summary) {
        Set<Integer> coll = rows ? sh.collapsedRows : sh.collapsedCols;
        List<int[]> mine = new ArrayList<>();
        for (int[] r : runs(sh, rows)) if (r[3] == summary) mine.add(r);
        if (mine.isEmpty()) return false;
        Collections.sort(mine, (x, y) -> Integer.compare(y[0], x[0])); // innermost first
        boolean allCollapsed = true;
        for (int[] r : mine) allCollapsed &= coll.contains(key(r[3], r[0]));
        if (allCollapsed) {
            for (int[] r : mine) coll.remove(key(r[3], r[0]));
        } else {
            for (int[] r : mine) {
                if (!coll.contains(key(r[3], r[0]))) {
                    coll.add(key(r[3], r[0]));
                    break;
                }
            }
        }
        refresh(sh, rows);
        return true;
    }

    /** Collapses (hide = true) or expands every group touching lines a..b. */
    public static void setDetail(Sheet sh, boolean rows, int a, int b, boolean hide) {
        Set<Integer> coll = rows ? sh.collapsedRows : sh.collapsedCols;
        int lo = Math.min(a, b), hi = Math.max(a, b);
        for (int[] r : runs(sh, rows)) {
            boolean touches = (r[1] <= hi && r[2] >= lo) || (r[3] >= lo && r[3] <= hi);
            if (!touches) continue;
            if (hide) coll.add(key(r[3], r[0]));
            else coll.remove(key(r[3], r[0]));
        }
        refresh(sh, rows);
    }

    /** Shows only lines up to the given level (1 = only ungrouped lines). */
    public static void showLevel(Sheet sh, boolean rows, int n) {
        Set<Integer> coll = rows ? sh.collapsedRows : sh.collapsedCols;
        coll.clear();
        for (int[] r : runs(sh, rows)) {
            if (r[0] >= n) coll.add(key(r[3], r[0]));
        }
        refresh(sh, rows);
    }

    /** True if some group on the sheet has this line as its summary line. */
    public static boolean isSummary(Sheet sh, boolean rows, int line) {
        for (int[] r : runs(sh, rows)) if (r[3] == line) return true;
        return false;
    }

    /** Decodes a collapsed key set after loading: marks groups whose summary line is flagged collapsed. */
    public static void markCollapsed(Sheet sh, boolean rows, Set<Integer> flaggedSummaries) {
        Set<Integer> coll = rows ? sh.collapsedRows : sh.collapsedCols;
        Set<Integer> hid = rows ? sh.hiddenRows : sh.hiddenCols;
        for (int[] r : runs(sh, rows)) {
            if (flaggedSummaries.contains(r[3]) && hid.contains(r[1])) coll.add(key(r[3], r[0]));
        }
    }

    /** Summary lines with at least one collapsed group (for saving). */
    public static Set<Integer> collapsedSummaries(Sheet sh, boolean rows) {
        Set<Integer> out = new java.util.HashSet<>();
        for (int k : (rows ? sh.collapsedRows : sh.collapsedCols)) out.add(Math.floorDiv(k, 16));
        return out;
    }
}
