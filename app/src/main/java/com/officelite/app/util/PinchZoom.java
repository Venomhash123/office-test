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

    /**
     * For views that are costly to redo: whileMoving gets the factor since the pinch began (for a cheap preview,
     * usually by scaling the view), atEnd gets the final factor once when a finger is lifted.
     */
    public static void attachOnRelease(View v, final Listener whileMoving, final Listener atEnd) {
        final float[] start = {0f}, total = {1f};
        final boolean[] pinched = {false};
        v.setOnTouchListener((view, e) -> {
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) pinched[0] = false;
            if (e.getPointerCount() > 1 && view.getParent() != null) view.getParent().requestDisallowInterceptTouchEvent(true);
            // after a pinch the finger that stays down must not scroll, select or tap
            if (e.getPointerCount() < 2) return pinched[0];
            if (!pinched[0]) {
                pinched[0] = true;
                MotionEvent cancel = MotionEvent.obtain(e);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                view.onTouchEvent(cancel);
                cancel.recycle();
            }
            // positions are relative to the view, which the preview scales, so measure in screen terms
            float span = (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)) * view.getScaleX();
            if (action == MotionEvent.ACTION_POINTER_DOWN) {
                start[0] = span;
                total[0] = 1f;
            } else if (action == MotionEvent.ACTION_MOVE && start[0] > 0) {
                total[0] = clamp(span / start[0], 0.2f, 5f);
                whileMoving.onZoom(total[0]);
            } else if ((action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_CANCEL) && start[0] > 0) {
                start[0] = 0;
                atEnd.onZoom(total[0]);
            }
            return true;
        });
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
