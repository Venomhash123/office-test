package com.officelite.app.util;

import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

/**
 * Two-finger pinch zoom for any view, shared by Word, Slides and the other editors.
 * The view keeps handling its own touches (scroll, select); only the pinch is reported.
 */
public final class PinchZoom {
    public interface Listener {
        /** factor > 1 when the fingers move apart, < 1 when they come together (relative to the last call). */
        void onZoom(float factor);
    }

    private PinchZoom() {
    }

    /** Told once when the fingers are lifted, with the total factor of the whole pinch. For views that are costly to redo. */
    public static void attachOnRelease(View v, final Listener whileMoving, final Listener atEnd) {
        final float[] total = {1f};
        attach(v, new Listener() {
            @Override
            public void onZoom(float factor) {
                total[0] = clamp(total[0] * factor, 0.2f, 5f);
                whileMoving.onZoom(total[0]);
            }
        }, () -> {
            if (total[0] != 1f) atEnd.onZoom(total[0]);
            total[0] = 1f;
        });
    }

    public static void attach(View v, final Listener l) {
        attach(v, l, null);
    }

    private static void attach(View v, final Listener l, final Runnable end) {
        final ScaleGestureDetector det = new ScaleGestureDetector(v.getContext(), new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                float f = d.getScaleFactor();
                if (f > 0.5f && f < 2f) l.onZoom(f);
                return true;
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector d) {
                if (end != null) end.run();
            }
        });
        v.setOnTouchListener((view, e) -> {
            // a scrolling parent must not take the gesture away once a second finger is down
            if (e.getPointerCount() > 1 && view.getParent() != null) view.getParent().requestDisallowInterceptTouchEvent(true);
            det.onTouchEvent(e);
            // once two fingers are down, the pinch owns the gesture so the text is not selected or scrolled
            return det.isInProgress() && e.getPointerCount() > 1;
        });
    }

    /** Clamps a size to [min, max]. */
    public static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }
}
