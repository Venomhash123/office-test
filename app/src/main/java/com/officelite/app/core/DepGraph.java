package com.officelite.app.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Which formula cells read which cells / ranges. Lets an edit recalculate only the cells that can change
 * instead of the whole workbook.
 */
final class DepGraph {
    /** A rectangular range on one sheet (sheet = index in Workbook.sheets). */
    static final class RK {
        final int s, r0, c0, r1, c1;

        RK(int s, int r0, int c0, int r1, int c1) {
            this.s = s;
            this.r0 = r0;
            this.c0 = c0;
            this.r1 = r1;
            this.c1 = c1;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof RK)) return false;
            RK k = (RK) o;
            return s == k.s && r0 == k.r0 && c0 == k.c0 && r1 == k.r1 && c1 == k.c1;
        }

        @Override
        public int hashCode() {
            return (((s * 31 + r0) * 31 + c0) * 31 + r1) * 31 + c1;
        }
    }

    private static final int BUCKET = 64;
    private static final String[] ARRAY_FUNCS = {"FILTER(", "SORT(", "SORTBY(", "UNIQUE(", "SEQUENCE(", "RANDARRAY(",
            "TRANSPOSE(", "VSTACK(", "HSTACK(", "TOCOL(", "TOROW(", "TAKE(", "DROP(", "CHOOSEROWS(", "CHOOSECOLS(",
            "MAKEARRAY(", "MAP(", "SCAN(", "BYROW(", "BYCOL(", "MMULT(", "#"};
    private static final String[] VOLATILE = {"TODAY(", "NOW(", "RAND(", "RANDBETWEEN(", "RANDARRAY(", "INDIRECT(",
            "OFFSET("};

    final Map<Long, Set<Long>> points = new HashMap<>();
    final Map<RK, Set<Long>> ranges = new HashMap<>();
    private final Map<Long, List<RK>> buckets = new HashMap<>();
    private final Map<Long, Object[]> edges = new HashMap<>();
    final Set<Long> volatileCells = new HashSet<>();
    boolean hasArrays;
    final List<Sheet> sheets;
    private final IdentityHashMap<Sheet, Integer> index = new IdentityHashMap<>();

    DepGraph(Workbook wb) {
        sheets = new ArrayList<>(wb.sheets);
        for (int i = 0; i < sheets.size(); i++) index.put(sheets.get(i), i);
    }

    boolean matches(Workbook wb) {
        if (wb.sheets.size() != sheets.size()) return false;
        for (int i = 0; i < sheets.size(); i++) if (wb.sheets.get(i) != sheets.get(i)) return false;
        return true;
    }

    int indexOf(Sheet s) {
        Integer i = index.get(s);
        return i == null ? -1 : i;
    }

    static long pack(int si, int r, int c) {
        return ((long) si << 56) | Sheet.key(r, c);
    }

    static int sheetOf(long p) {
        return (int) (p >>> 56);
    }

    static int rowOf(long p) {
        return (int) ((p & ((1L << 56) - 1)) >>> 32);
    }

    static int colOf(long p) {
        return (int) (p & 0xFFFFFFFFL);
    }

    private static long bucketKey(int s, int bucket) {
        return ((long) s << 32) | bucket;
    }

    void add(FormulaEngine e, int si, Sheet sh, int r, int c, String body) {
        long me = pack(si, r, c);
        remove(me);
        if (body.indexOf('(') >= 0 || body.indexOf('#') >= 0) {
            String up = body.toUpperCase(Locale.ROOT);
            for (String v : VOLATILE) {
                if (up.contains(v)) {
                    volatileCells.add(me);
                    break;
                }
            }
            for (String a : ARRAY_FUNCS) {
                if (up.contains(a)) {
                    hasArrays = true;
                    break;
                }
            }
        }
        List<FormulaEngine.Rng> refs = e.referencesOf(body, sh, 8);
        if (refs.isEmpty()) return;
        Set<Object> uniq = new java.util.LinkedHashSet<>();
        for (FormulaEngine.Rng g : refs) {
            int ti = indexOf(g.sh);
            if (ti < 0) continue;
            if (g.single()) uniq.add(pack(ti, g.r0, g.c0));
            else uniq.add(new RK(ti, g.r0, g.c0, g.r1, g.c1));
        }
        for (Object o : uniq) {
            if (o instanceof Long) {
                Set<Long> s = points.get(o);
                if (s == null) points.put((Long) o, s = new HashSet<>());
                s.add(me);
            } else {
                RK k = (RK) o;
                Set<Long> s = ranges.get(k);
                if (s == null) {
                    ranges.put(k, s = new HashSet<>());
                    for (int b = k.r0 / BUCKET; b <= k.r1 / BUCKET; b++) {
                        long bk = bucketKey(k.s, b);
                        List<RK> l = buckets.get(bk);
                        if (l == null) buckets.put(bk, l = new ArrayList<>());
                        l.add(k);
                    }
                }
                s.add(me);
            }
        }
        edges.put(me, uniq.toArray());
    }

    void remove(long me) {
        volatileCells.remove(me);
        Object[] old = edges.remove(me);
        if (old == null) return;
        for (Object o : old) {
            if (o instanceof Long) {
                Set<Long> s = points.get(o);
                if (s != null) {
                    s.remove(me);
                    if (s.isEmpty()) points.remove(o);
                }
            } else {
                RK k = (RK) o;
                Set<Long> s = ranges.get(k);
                if (s == null) continue;
                s.remove(me);
                if (s.isEmpty()) {
                    ranges.remove(k);
                    for (int b = k.r0 / BUCKET; b <= k.r1 / BUCKET; b++) {
                        List<RK> l = buckets.get(bucketKey(k.s, b));
                        if (l != null) l.remove(k);
                    }
                }
            }
        }
    }

    /** The seeds plus every formula cell that (directly or indirectly) reads one of them. */
    Set<Long> affected(Collection<Long> seeds) {
        Set<Long> out = new HashSet<>();
        ArrayDeque<Long> q = new ArrayDeque<>();
        for (Long s : seeds) if (out.add(s)) q.add(s);
        while (!q.isEmpty()) {
            long p = q.poll();
            Set<Long> d = points.get(p);
            if (d != null) for (Long x : d) if (out.add(x)) q.add(x);
            int si = sheetOf(p), r = rowOf(p), c = colOf(p);
            List<RK> l = buckets.get(bucketKey(si, r / BUCKET));
            if (l == null) continue;
            for (int i = 0; i < l.size(); i++) {
                RK k = l.get(i);
                if (r >= k.r0 && r <= k.r1 && c >= k.c0 && c <= k.c1) {
                    Set<Long> dd = ranges.get(k);
                    if (dd != null) for (Long x : dd) if (out.add(x)) q.add(x);
                }
            }
        }
        return out;
    }
}
