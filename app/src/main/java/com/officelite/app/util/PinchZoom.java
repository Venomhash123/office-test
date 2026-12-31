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

    public static void attach(View v, final Listener l) {
        final ScaleGestureDetector det = new ScaleGestureDetector(v.getContext(), new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                float f = d.getScaleFactor();
                if (f > 0.5f && f < 2f) l.onZoom(f);
                return true;
            }
        });
        v.setOnTouchListener((view, e) -> {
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
