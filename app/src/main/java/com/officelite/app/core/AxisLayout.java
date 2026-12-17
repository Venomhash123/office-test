package com.officelite.app.core;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Positions of rows (or columns) in a grid of up to a million lines. Only lines whose size
 * differs from the default (custom size, or hidden = size 0) are stored, so rebuilding after
 * a zoom or resize costs O(custom lines), not O(1,048,576). Positions are doubles because
 * 1M rows at 3x zoom exceed float precision.
 */
public final class AxisLayout {

    private int count;
    private double def;
    private int[] idx = new int[0];
    private double[] sz = new double[0];
    /** cum[k] = sum over j &lt; k of (sz[j] - def). */
    private double[] cum = new double[]{0};

    /**
     * @param count   number of lines
     * @param defSize default size in pixels
     * @param sizes   custom sizes in dp, multiplied by scale (may be null)
     * @param hidden  hidden line indexes (may be null)
     * @param scale   pixels per dp (density * zoom)
     */
    public void rebuild(int count, double defSize, Map<Integer, Float> sizes, Set<Integer> hidden, double scale) {
        this.count = count;
        this.def = defSize;
        TreeMap<Integer, Double> m = new TreeMap<>();
        if (sizes != null) {
            for (Map.Entry<Integer, Float> e : sizes.entrySet()) {
                if (e.getKey() >= 0 && e.getKey() < count) m.put(e.getKey(), e.getValue() * scale);
            }
        }
        if (hidden != null) {
            for (int h : hidden) {
                if (h >= 0 && h < count) m.put(h, 0.0);
            }
        }
        idx = new int[m.size()];
        sz = new double[m.size()];
        cum = new double[m.size() + 1];
        int k = 0;
        for (Map.Entry<Integer, Double> e : m.entrySet()) {
            idx[k] = e.getKey();
            sz[k] = e.getValue();
            cum[k + 1] = cum[k] + (sz[k] - def);
            k++;
        }
    }

    public int count() {
        return count;
    }

    private int lowerBound(int i) {
        int lo = 0, hi = idx.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (idx[mid] < i) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    /** Start position of line i (i may equal count: the total size). */
    public double start(int i) {
        if (i <= 0) return 0;
        if (i > count) i = count;
        return i * def + cum[lowerBound(i)];
    }

    public double size(int i) {
        int k = lowerBound(i);
        if (k < idx.length && idx[k] == i) return sz[k];
        return def;
    }

    public boolean isHidden(int i) {
        return size(i) <= 0;
    }

    public double total() {
        return start(count);
    }

    /** Line containing position pos (clamped); hidden lines are skipped. */
    public int indexAt(double pos) {
        if (count == 0) return 0;
        if (pos <= 0) return firstVisible();
        int lo = 0, hi = count - 1;
        while (lo < hi) {
            int mid = (int) (((long) lo + hi + 1) >>> 1);
            if (start(mid) <= pos) lo = mid;
            else hi = mid - 1;
        }
        int i = lo;
        while (i > 0 && size(i) <= 0) i--;
        return i;
    }

    private int firstVisible() {
        int i = 0;
        while (i < count - 1 && size(i) <= 0) i++;
        return i;
    }

    /** Next visible line from i in direction dir (+1/-1); returns i if none. */
    public int nextVisible(int i, int dir) {
        int j = i + dir;
        while (j >= 0 && j < count && size(j) <= 0) j += dir;
        return (j < 0 || j >= count) ? i : j;
    }
}
