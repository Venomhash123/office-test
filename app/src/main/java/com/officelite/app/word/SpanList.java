package com.officelite.app.word;

import android.text.Spannable;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;

/**
 * Text plus spans collected in a plain list. A SpannableStringBuilder re-sorts all its spans on every setSpan,
 * so filling one span at a time takes quadratic time on a big document. Collect here, then copy once with
 * {@code new SpannableStringBuilder(list)}.
 */
final class SpanList implements Spannable {

    private static final class Entry {
        final Object what;
        final int start, end, flags;

        Entry(Object what, int start, int end, int flags) {
            this.what = what;
            this.start = start;
            this.end = end;
            this.flags = flags;
        }
    }

    private final StringBuilder text = new StringBuilder();
    private final List<Entry> entries = new ArrayList<>();
    private final IdentityHashMap<Object, Entry> byObject = new IdentityHashMap<>();
    private boolean sorted = true;

    SpanList append(CharSequence s) {
        text.append(s);
        return this;
    }

    SpanList append(char c) {
        text.append(c);
        return this;
    }

    @Override
    public void setSpan(Object what, int start, int end, int flags) {
        Entry e = new Entry(what, start, end, flags);
        if (!entries.isEmpty() && entries.get(entries.size() - 1).start > start) sorted = false;
        entries.add(e);
        byObject.put(what, e);
    }

    @Override
    public void removeSpan(Object what) {
        Entry e = byObject.remove(what);
        if (e != null) entries.remove(e);
    }

    /** All spans touching [start, end], ordered by start position. */
    @SuppressWarnings("unchecked")
    @Override
    public <T> T[] getSpans(int start, int end, Class<T> type) {
        if (!sorted) {
            Collections.sort(entries, (a, b) -> Integer.compare(a.start, b.start)); // stable
            sorted = true;
        }
        List<Object> out = new ArrayList<>();
        for (Entry e : entries) {
            if (e.start <= end && e.end >= start && (type == null || type.isInstance(e.what))) out.add(e.what);
        }
        return out.toArray((T[]) Array.newInstance(type == null ? (Class<T>) Object.class : type, out.size()));
    }

    @Override
    public int getSpanStart(Object tag) {
        Entry e = byObject.get(tag);
        return e == null ? -1 : e.start;
    }

    @Override
    public int getSpanEnd(Object tag) {
        Entry e = byObject.get(tag);
        return e == null ? -1 : e.end;
    }

    @Override
    public int getSpanFlags(Object tag) {
        Entry e = byObject.get(tag);
        return e == null ? 0 : e.flags;
    }

    @Override
    @SuppressWarnings("rawtypes")
    public int nextSpanTransition(int start, int limit, Class type) {
        for (Entry e : entries) {
            if (type != null && !type.isInstance(e.what)) continue;
            if (e.start > start && e.start < limit) limit = e.start;
            if (e.end > start && e.end < limit) limit = e.end;
        }
        return limit;
    }

    @Override
    public int length() {
        return text.length();
    }

    @Override
    public char charAt(int index) {
        return text.charAt(index);
    }

    @Override
    public CharSequence subSequence(int start, int end) {
        return text.substring(start, end);
    }

    @Override
    public String toString() {
        return text.toString();
    }
}
