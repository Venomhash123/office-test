package com.officelite.app.core;

import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;

/**
 * Compact long -> Cell map (open addressing, two parallel arrays). A java.util.HashMap spends about 70 bytes
 * on every entry (node + boxed key); this uses 12-24, which matters for sheets with millions of cells.
 */
final class CellMap extends AbstractMap<Long, Cell> {
    private static final Cell DELETED = new Cell();
    private long[] keys;
    private Cell[] vals;
    private int size, used; // used = live + deleted slots

    CellMap() {
        keys = new long[16];
        vals = new Cell[16];
    }

    private static int mix(long k) {
        long h = k * 0x9E3779B97F4A7C15L;
        return (int) (h >>> 32);
    }

    private int find(long k) {
        int mask = keys.length - 1;
        int i = mix(k) & mask;
        while (true) {
            Cell v = vals[i];
            if (v == null) return -1;
            if (v != DELETED && keys[i] == k) return i;
            i = (i + 1) & mask;
        }
    }

    Cell getL(long k) {
        int i = find(k);
        return i < 0 ? null : vals[i];
    }

    Cell putL(long k, Cell value) {
        if ((used + 1) * 4 > keys.length * 3) rehash(size * 2 >= keys.length ? keys.length * 2 : keys.length);
        int mask = keys.length - 1;
        int i = mix(k) & mask, firstFree = -1;
        while (true) {
            Cell v = vals[i];
            if (v == null) break;
            if (v == DELETED) {
                if (firstFree < 0) firstFree = i;
            } else if (keys[i] == k) {
                Cell old = vals[i];
                vals[i] = value;
                return old;
            }
            i = (i + 1) & mask;
        }
        if (firstFree >= 0) {
            i = firstFree;
        } else {
            used++;
        }
        keys[i] = k;
        vals[i] = value;
        size++;
        return null;
    }

    Cell removeL(long k) {
        int i = find(k);
        if (i < 0) return null;
        Cell old = vals[i];
        vals[i] = DELETED;
        size--;
        return old;
    }

    void reserve(int n) {
        int cap = 16;
        while (cap * 3 < n * 4 + 4) cap <<= 1;
        if (cap > keys.length) rehash(cap);
    }

    private void rehash(int cap) {
        long[] ok = keys;
        Cell[] ov = vals;
        keys = new long[cap];
        vals = new Cell[cap];
        used = 0;
        size = 0;
        for (int i = 0; i < ov.length; i++) {
            if (ov[i] != null && ov[i] != DELETED) putL(ok[i], ov[i]);
        }
    }

    @Override
    public int size() {
        return size;
    }

    @Override
    public Cell get(Object key) {
        return key instanceof Long ? getL((Long) key) : null;
    }

    @Override
    public boolean containsKey(Object key) {
        return key instanceof Long && find((Long) key) >= 0;
    }

    @Override
    public Cell put(Long key, Cell value) {
        return putL(key, value);
    }

    @Override
    public Cell remove(Object key) {
        return key instanceof Long ? removeL((Long) key) : null;
    }

    @Override
    public void clear() {
        keys = new long[16];
        vals = new Cell[16];
        size = used = 0;
    }

    @Override
    public Set<Entry<Long, Cell>> entrySet() {
        return new AbstractSet<Entry<Long, Cell>>() {
            @Override
            public int size() {
                return size;
            }

            @Override
            public Iterator<Entry<Long, Cell>> iterator() {
                return new Iterator<Entry<Long, Cell>>() {
                    int pos = 0, last = -1;

                    private void skip() {
                        while (pos < vals.length && (vals[pos] == null || vals[pos] == DELETED)) pos++;
                    }

                    @Override
                    public boolean hasNext() {
                        skip();
                        return pos < vals.length;
                    }

                    @Override
                    public Entry<Long, Cell> next() {
                        skip();
                        if (pos >= vals.length) throw new NoSuchElementException();
                        last = pos++;
                        final int slot = last;
                        return new SimpleEntry<Long, Cell>(keys[slot], vals[slot]) {
                            @Override
                            public Cell setValue(Cell v) {
                                if (vals[slot] != null && vals[slot] != DELETED && keys[slot] == getKey()) vals[slot] = v;
                                return super.setValue(v);
                            }
                        };
                    }

                    @Override
                    public void remove() {
                        if (last < 0) throw new IllegalStateException();
                        if (vals[last] != null && vals[last] != DELETED) {
                            vals[last] = DELETED;
                            size--;
                        }
                        last = -1;
                    }
                };
            }
        };
    }
}
