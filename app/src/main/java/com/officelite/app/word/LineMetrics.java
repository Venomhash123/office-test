package com.officelite.app.word;

import android.graphics.Paint;

/**
 * Android hands the metrics that a LineHeightSpan changed on one line on to the next line of the same paragraph
 * (StaticLayout "preserves" them), so extra space meant for one line appeared on every line after it. Each span
 * calls {@link #begin} first, which takes the added space off again on a new line, and {@link #end} afterwards.
 */
final class LineMetrics {
    private LineMetrics() {
    }

    private static Paint.FontMetricsInt last;
    private static int lineStart;
    private static int a0, d0, t0, b0; // the line's own metrics
    private static int a1, d1, t1, b1; // as the spans left them

    static void begin(Paint.FontMetricsInt fm, int start) {
        if (fm == last) {
            if (start == lineStart) {
                // a second span working on the same line keeps what was recorded for it
                if (fm.ascent == a1 && fm.descent == d1 && fm.top == t1 && fm.bottom == b1) return;
            } else {
                if (fm.ascent == a1) fm.ascent = a0;
                if (fm.descent == d1) fm.descent = d0;
                if (fm.top == t1) fm.top = t0;
                if (fm.bottom == b1) fm.bottom = b0;
            }
        }
        last = fm;
        lineStart = start;
        a0 = a1 = fm.ascent;
        d0 = d1 = fm.descent;
        t0 = t1 = fm.top;
        b0 = b1 = fm.bottom;
    }

    static void end(Paint.FontMetricsInt fm) {
        a1 = fm.ascent;
        d1 = fm.descent;
        t1 = fm.top;
        b1 = fm.bottom;
    }
}
