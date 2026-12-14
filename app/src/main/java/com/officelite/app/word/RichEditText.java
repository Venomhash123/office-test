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
}
