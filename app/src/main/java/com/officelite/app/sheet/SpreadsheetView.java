package com.officelite.app.sheet;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.OverScroller;

import com.officelite.app.core.Cell;
import com.officelite.app.core.FormulaEngine;
import com.officelite.app.core.Sheet;
import com.officelite.app.core.Workbook;

/**
 * Spreadsheet grid with its own scrolling: frozen row/column headers, fling,
 * tap to select, long-press + drag to select a range, header taps to select a
 * whole row/column. Only visible cells are drawn, so large sheets stay fast.
 */
public class SpreadsheetView extends View {

    public interface Listener {
        void onSelectionChanged();
    }

    private Workbook workbook;
    private Sheet sheet;
    private final FormulaEngine engine = new FormulaEngine();
    private Listener listener;

    private float density;
    private float cellW, cellH, headerW, headerH, textPx, pad;
    private float offX, offY;

    private int anchorRow, anchorCol, curRow, curCol;
    private boolean rangeMode, dragSelecting;

    private GestureDetector detector;
    private OverScroller scroller;

    private final Paint fill = new Paint();
    private final Paint line = new Paint();
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint headerText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);

    public SpreadsheetView(Context context) {
        this(context, null);
    }

    public SpreadsheetView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    private void init(Context context) {
        density = context.getResources().getDisplayMetrics().density;
        cellW = 100 * density;
        cellH = 38 * density;
        headerW = 44 * density;
        headerH = 30 * density;
        textPx = 15 * density;
        pad = 6 * density;

        line.setColor(Color.rgb(218, 220, 224));
        line.setStrokeWidth(1f);
        text.setTextSize(textPx);
        headerText.setTextSize(textPx * 0.85f);
        headerText.setTextAlign(Paint.Align.CENTER);
        headerText.setColor(Color.rgb(70, 75, 85));
        border.setStyle(Paint.Style.STROKE);
        border.setColor(Color.rgb(26, 115, 232));

        scroller = new OverScroller(context);
        detector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                scroller.forceFinished(true);
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                offX += dx;
                offY += dy;
                clampScroll();
                invalidate();
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                scroller.fling((int) offX, (int) offY, (int) -vx, (int) -vy, 0, maxOffX(), 0, maxOffY());
                postInvalidateOnAnimation();
                return true;
            }

            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                handleTap(e.getX(), e.getY());
                return true;
            }

            @Override
            public void onLongPress(MotionEvent e) {
                startDragSelect(e.getX(), e.getY());
            }
        });
    }

    // ---------------- data ----------------

    public void setData(Workbook wb, Sheet s) {
        this.workbook = wb;
        this.sheet = s;
        anchorRow = curRow = 0;
        anchorCol = curCol = 0;
        offX = offY = 0;
        rangeMode = false;
        engine.recalculate(wb);
        invalidate();
        notifyChanged();
    }

    public Sheet getSheet() {
        return sheet;
    }

    public Workbook getWorkbook() {
        return workbook;
    }

    public void setListener(Listener l) {
        listener = l;
    }

    public void recalculate() {
        if (workbook != null) engine.recalculate(workbook);
        invalidate();
    }

    public void setColumnWidthDp(int dp) {
        cellW = dp * density;
        clampScroll();
        invalidate();
    }

    // ---------------- selection API ----------------

    public int getActiveRow() {
        return anchorRow;
    }

    public int getActiveCol() {
        return anchorCol;
    }

    public int selMinRow() {
        return Math.min(anchorRow, curRow);
    }

    public int selMaxRow() {
        return Math.max(anchorRow, curRow);
    }

    public int selMinCol() {
        return Math.min(anchorCol, curCol);
    }

    public int selMaxCol() {
        return Math.max(anchorCol, curCol);
    }

    public String activeCellRawContent() {
        return sheet == null ? "" : sheet.get(anchorRow, anchorCol).rawContent;
    }

    public void commitActiveCellContent(String raw) {
        sheet.setRawContent(anchorRow, anchorCol, raw);
        recalculate();
    }

    public void startRangeMode() {
        rangeMode = true;
    }

    public void selectCell(int row, int col) {
        anchorRow = curRow = clamp(row, 0, sheet.rowCount - 1);
        anchorCol = curCol = clamp(col, 0, sheet.colCount - 1);
        ensureVisible(anchorRow, anchorCol);
        invalidate();
        notifyChanged();
    }

    public void moveSelection(int dRow, int dCol) {
        selectCell(anchorRow + dRow, anchorCol + dCol);
    }

    public void selectAll() {
        anchorRow = 0;
        anchorCol = 0;
        curRow = sheet.rowCount - 1;
        curCol = sheet.colCount - 1;
        invalidate();
        notifyChanged();
    }

    private void notifyChanged() {
        if (listener != null) listener.onSelectionChanged();
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    // ---------------- scrolling ----------------

    private int maxOffX() {
        return (int) Math.max(0, sheet.colCount * cellW - (getWidth() - headerW));
    }

    private int maxOffY() {
        return (int) Math.max(0, sheet.rowCount * cellH - (getHeight() - headerH));
    }

    private void clampScroll() {
        if (sheet == null) return;
        offX = Math.max(0, Math.min(offX, maxOffX()));
        offY = Math.max(0, Math.min(offY, maxOffY()));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        clampScroll();
    }

    @Override
    public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            offX = scroller.getCurrX();
            offY = scroller.getCurrY();
            clampScroll();
            postInvalidateOnAnimation();
        }
    }

    private void ensureVisible(int row, int col) {
        float viewW = getWidth() - headerW, viewH = getHeight() - headerH;
        if (viewW <= 0 || viewH <= 0) return;
        float left = col * cellW, right = left + cellW;
        if (left < offX) offX = left;
        else if (right > offX + viewW) offX = right - viewW;
        float top = row * cellH, bottom = top + cellH;
        if (top < offY) offY = top;
        else if (bottom > offY + viewH) offY = bottom - viewH;
        clampScroll();
    }

    // ---------------- touch ----------------

    private int colAt(float x) {
        return clamp((int) ((x - headerW + offX) / cellW), 0, sheet.colCount - 1);
    }

    private int rowAt(float y) {
        return clamp((int) ((y - headerH + offY) / cellH), 0, sheet.rowCount - 1);
    }

    private void handleTap(float x, float y) {
        if (sheet == null) return;
        boolean inColHeader = y < headerH, inRowHeader = x < headerW;
        if (inColHeader && inRowHeader) {
            selectAll();
        } else if (inColHeader) {
            int c = colAt(x);
            anchorRow = 0;
            curRow = sheet.rowCount - 1;
            anchorCol = curCol = c;
            invalidate();
            notifyChanged();
        } else if (inRowHeader) {
            int r = rowAt(y);
            anchorCol = 0;
            curCol = sheet.colCount - 1;
            anchorRow = curRow = r;
            invalidate();
            notifyChanged();
        } else {
            int r = rowAt(y), c = colAt(x);
            if (rangeMode) {
                curRow = r;
                curCol = c;
                rangeMode = false;
                invalidate();
                notifyChanged();
            } else {
                selectCell(r, c);
            }
        }
    }

    private void startDragSelect(float x, float y) {
        if (sheet == null || x < headerW || y < headerH) return;
        anchorRow = curRow = rowAt(y);
        anchorCol = curCol = colAt(x);
        dragSelecting = true;
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        invalidate();
        notifyChanged();
    }

    private void extendTo(float x, float y) {
        float edge = 40 * density, step = 18 * density;
        if (x > getWidth() - edge) offX += step;
        else if (x < headerW + edge) offX -= step;
        if (y > getHeight() - edge) offY += step;
        else if (y < headerH + edge) offY -= step;
        clampScroll();
        curRow = rowAt(Math.max(y, headerH));
        curCol = colAt(Math.max(x, headerW));
        invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (dragSelecting) {
            int a = ev.getActionMasked();
            if (a == MotionEvent.ACTION_MOVE) {
                extendTo(ev.getX(), ev.getY());
                return true;
            }
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                dragSelecting = false;
                notifyChanged();
                return true;
            }
        }
        return detector.onTouchEvent(ev) || super.onTouchEvent(ev);
    }

    // ---------------- drawing ----------------

    @Override
    protected void onDraw(Canvas canvas) {
        if (sheet == null) return;
        int w = getWidth(), h = getHeight();
        canvas.drawColor(Color.WHITE);

        int firstCol = Math.max(0, (int) (offX / cellW));
        int lastCol = Math.min(sheet.colCount - 1, (int) ((offX + w - headerW) / cellW));
        int firstRow = Math.max(0, (int) (offY / cellH));
        int lastRow = Math.min(sheet.rowCount - 1, (int) ((offY + h - headerH) / cellH));
        int sMinR = selMinRow(), sMaxR = selMaxRow(), sMinC = selMinCol(), sMaxC = selMaxCol();

        // ---- cells ----
        canvas.save();
        canvas.clipRect(headerW, headerH, w, h);
        Paint.FontMetrics fm = text.getFontMetrics();
        float baselineOffset = cellH / 2f - (fm.ascent + fm.descent) / 2f;

        for (int r = firstRow; r <= lastRow; r++) {
            float top = headerH + r * cellH - offY;
            for (int c = firstCol; c <= lastCol; c++) {
                float left = headerW + c * cellW - offX;
                Cell cell = sheet.getIfPresent(r, c);
                if (cell == null) continue;
                if (cell.bgColor != 0) {
                    fill.setColor(cell.bgColor);
                    canvas.drawRect(left, top, left + cellW, top + cellH, fill);
                }
                if (cell.isEmpty()) continue;
                String s = cell.displayText();
                if (s.isEmpty()) continue;
                text.setFakeBoldText(cell.bold);
                text.setTextSkewX(cell.italic ? -0.25f : 0f);
                text.setColor(cell.error != null ? Color.rgb(200, 30, 30) : Color.BLACK);
                float x = left + pad;
                if (cell.isNumeric && cell.error == null) {
                    x = left + cellW - pad - text.measureText(s);
                }
                canvas.save();
                canvas.clipRect(left + 1, top + 1, left + cellW - 1, top + cellH - 1);
                canvas.drawText(s, x, top + baselineOffset, text);
                canvas.restore();
            }
        }
        text.setFakeBoldText(false);
        text.setTextSkewX(0f);

        // grid lines
        for (int r = firstRow; r <= lastRow + 1; r++) {
            float y = headerH + r * cellH - offY;
            canvas.drawLine(headerW, y, w, y, line);
        }
        for (int c = firstCol; c <= lastCol + 1; c++) {
            float x = headerW + c * cellW - offX;
            canvas.drawLine(x, headerH, x, h, line);
        }

        // selection
        float sl = headerW + sMinC * cellW - offX, st = headerH + sMinR * cellH - offY;
        float sr = headerW + (sMaxC + 1) * cellW - offX, sb = headerH + (sMaxR + 1) * cellH - offY;
        boolean multi = sMinR != sMaxR || sMinC != sMaxC;
        if (multi) {
            fill.setColor(Color.argb(40, 26, 115, 232));
            canvas.drawRect(sl, st, sr, sb, fill);
        }
        border.setStrokeWidth(multi ? 2 * density : 2.5f * density);
        canvas.drawRect(sl, st, sr, sb, border);
        if (multi) {
            float al = headerW + anchorCol * cellW - offX, at = headerH + anchorRow * cellH - offY;
            fill.setColor(Color.WHITE);
            canvas.drawRect(al + 2, at + 2, al + cellW - 2, at + cellH - 2, fill);
            Cell ac = sheet.getIfPresent(anchorRow, anchorCol);
            if (ac != null && !ac.isEmpty()) {
                text.setColor(Color.BLACK);
                text.setFakeBoldText(ac.bold);
                String s = ac.displayText();
                float x = ac.isNumeric && ac.error == null ? al + cellW - pad - text.measureText(s) : al + pad;
                canvas.save();
                canvas.clipRect(al + 2, at + 2, al + cellW - 2, at + cellH - 2);
                canvas.drawText(s, x, at + baselineOffset, text);
                canvas.restore();
                text.setFakeBoldText(false);
            }
        }
        canvas.restore();

        // ---- column header ----
        fill.setColor(Color.rgb(241, 243, 244));
        canvas.drawRect(headerW, 0, w, headerH, fill);
        for (int c = firstCol; c <= lastCol; c++) {
            float left = headerW + c * cellW - offX;
            boolean selected = c >= sMinC && c <= sMaxC;
            if (selected) {
                fill.setColor(Color.rgb(211, 227, 253));
                canvas.drawRect(left, 0, left + cellW, headerH, fill);
            }
            headerText.setFakeBoldText(selected);
            canvas.drawText(Sheet.colToLetters(c), left + cellW / 2f, headerH / 2f - (headerText.ascent() + headerText.descent()) / 2f, headerText);
            canvas.drawLine(left, 0, left, headerH, line);
        }
        canvas.drawLine(headerW, headerH, w, headerH, line);

        // ---- row header ----
        fill.setColor(Color.rgb(241, 243, 244));
        canvas.drawRect(0, headerH, headerW, h, fill);
        for (int r = firstRow; r <= lastRow; r++) {
            float top = headerH + r * cellH - offY;
            boolean selected = r >= sMinR && r <= sMaxR;
            if (selected) {
                fill.setColor(Color.rgb(211, 227, 253));
                canvas.drawRect(0, top, headerW, top + cellH, fill);
            }
            headerText.setFakeBoldText(selected);
            canvas.drawText(String.valueOf(r + 1), headerW / 2f, top + cellH / 2f - (headerText.ascent() + headerText.descent()) / 2f, headerText);
            canvas.drawLine(0, top, headerW, top, line);
        }
        canvas.drawLine(headerW, headerH, headerW, h, line);
        headerText.setFakeBoldText(false);

        // corner
        fill.setColor(Color.rgb(232, 234, 237));
        canvas.drawRect(0, 0, headerW, headerH, fill);
    }
}
