package com.officelite.app.util;

import android.content.Context;
import android.view.MotionEvent;
import android.widget.FrameLayout;

/**
 * Takes a two-finger pinch before the scrolling views inside it can: once a second finger is down, nothing
 * underneath gets the gesture (no scrolling, no tapping) until every finger is lifted.
 */
public class ZoomFrame extends FrameLayout {
    public interface Pinch {
        /** factor since the pinch began; (x, y) is the middle of the two fingers when it began. */
        void moving(float factor, float x, float y);

        void done(float factor, float x, float y);
    }

    private Pinch pinch;
    private boolean pinching, over;
    private float start, factor, focusX, focusY;

    public ZoomFrame(Context context) {
        super(context);
    }

    public void setPinch(Pinch p) {
        pinch = p;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            pinching = false;
            over = false;
        }
        if (!pinching && e.getPointerCount() > 1 && pinch != null) {
            pinching = true;
            MotionEvent cancel = MotionEvent.obtain(e);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            cancel.recycle();
            start = span(e);
            factor = 1f;
            focusX = (e.getX(0) + e.getX(1)) / 2;
            focusY = (e.getY(0) + e.getY(1)) / 2;
            return true;
        }
        if (!pinching) return super.dispatchTouchEvent(e);
        if (!over) {
            if (action == MotionEvent.ACTION_MOVE && e.getPointerCount() > 1 && start > 0) {
                factor = PinchZoom.clamp(span(e) / start, 0.2f, 5f);
                pinch.moving(factor, focusX, focusY);
            } else if (action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                over = true;
                pinch.done(factor, focusX, focusY);
            }
        }
        return true;
    }

    private static float span(MotionEvent e) {
        return (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
    }
}
