package com.officelite.app.word;

import android.content.Context;
import android.util.AttributeSet;

import androidx.appcompat.widget.AppCompatEditText;

/** EditText that reports selection changes so the ribbon can show the font and size at the cursor. */
public class RichEditText extends AppCompatEditText {

    public interface SelectionListener {
        void onSelectionChanged(int start, int end);
    }

    private SelectionListener selectionListener;

    /** Show/Hide paragraph marks. */
    public boolean showMarks;
    private final android.graphics.Paint markPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

    public RichEditText(Context context) {
        super(context);
    }

    public RichEditText(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public RichEditText(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setSelectionListener(SelectionListener l) {
        selectionListener = l;
    }

    @Override
    protected void onSelectionChanged(int selStart, int selEnd) {
        super.onSelectionChanged(selStart, selEnd);
        if (selectionListener != null) selectionListener.onSelectionChanged(selStart, selEnd);
    }

    @Override
    protected void onDraw(android.graphics.Canvas c) {
        super.onDraw(c);
        if (!showMarks || getLayout() == null) return;
        android.text.Layout l = getLayout();
        CharSequence t = getText();
        markPaint.setColor(0xFF7A8CA5);
        markPaint.setTextSize(getTextSize());
        for (int i = 0; i < l.getLineCount(); i++) {
            int end = l.getLineEnd(i);
            boolean paraEnd = end >= t.length() || (end > 0 && t.charAt(end - 1) == '\n');
            float x = getCompoundPaddingLeft() - getScrollX() + l.getLineRight(i) + 2;
            float y = getCompoundPaddingTop() - getScrollY() + l.getLineBaseline(i);
            if (paraEnd) c.drawText("\u00B6", x, y, markPaint);
            for (int k = l.getLineStart(i); k < end && k < t.length(); k++) {
                if (t.charAt(k) == '\t') c.drawText("\u2192", getCompoundPaddingLeft() - getScrollX() + l.getPrimaryHorizontal(k), y, markPaint);
            }
        }
    }
}
