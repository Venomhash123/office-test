package com.officelite.app.sheet;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.OverScroller;

import com.officelite.app.core.Cell;
import com.officelite.app.core.FormulaEngine;
import com.officelite.app.core.Sheet;
import com.officelite.app.core.Workbook;

/**
 * Spreadsheet grid with its own scrolling: pinch zoom, per-column widths (drag the header
 * border or double-tap it to auto-fit), frozen row/column headers, fling, tap to select,
 * long-press + drag to select a range, header taps to select a whole row/column.
 * Only visible cells are drawn, so large sheets stay fast.
 */
public class SpreadsheetView extends View {

    public interface Listener {
        void onSelectionChanged();

        /** Column width, row height or zoom changed. */
        default void onLayoutChanged() {
        }

        /** Zoom level changed (pinch or buttons). */
        default void onZoomChanged() {
        }
    }

    public static final float MIN_ZOOM = 0.4f, MAX_ZOOM = 3f;
    private static final float DEF_COL_DP = 100f, DEF_ROW_DP = 38f;

    private Workbook workbook;
    private Sheet sheet;
    private final FormulaEngine engine = new FormulaEngine();
    private Listener listener;

    private float density;
    private float headerW, headerH, textPx, pad;
    private float offX, offY;
    private float zoom = 1f;
    private float[] colX = new float[]{0}, rowY = new float[]{0};

    private int anchorRow, anchorCol, curRow, curCol;
    private boolean rangeMode, dragSelecting;
    private int resizingCol = -1;

    private GestureDetector detector;
    private ScaleGestureDetector scaleDetector;
    private OverScroller scroller;

    private final Paint fill = new Paint();
    private final Paint line = new Paint();
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint measure = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint headerText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cellBorder = new Paint();

    public SpreadsheetView(Context context) {
        this(context, null);
    }

    public SpreadsheetView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    private void init(Context context) {
        density = context.getResources().getDisplayMetrics().density;
        headerW = 44 * density;
        headerH = 30 * density;
        textPx = 15 * density;
        pad = 6 * density;

        line.setColor(Color.rgb(218, 220, 224));
        line.setStrokeWidth(1f);
        headerText.setTextSize(textPx * 0.85f);
        headerText.setTextAlign(Paint.Align.CENTER);
        headerText.setColor(Color.rgb(70, 75, 85));
        border.setStyle(Paint.Style.STROKE);
        border.setColor(Color.rgb(26, 115, 232));
        cellBorder.setStyle(Paint.Style.STROKE);
        cellBorder.setColor(Color.BLACK);
        cellBorder.setStrokeWidth(Math.max(1f, density));

        scroller = new OverScroller(context);
        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(ScaleGestureDetector d) {
                resizingCol = -1;
                dragSelecting = false;
                scroller.forceFinished(true);
                return true;
            }

            @Override
            public boolean onScale(ScaleGestureDetector d) {
                setZoomAround(zoom * d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                return true;
            }
        });
        detector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                scroller.forceFinished(true);
                resizingCol = headerBorderAt(e.getX(), e.getY());
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                if (resizingCol >= 0) {
                    resizeColumnBy(resizingCol, -dx);
                    return true;
                }
                offX += dx;
                offY += dy;
                clampScroll();
                invalidate();
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (resizingCol >= 0) return true;
                scroller.fling((int) offX, (int) offY, (int) -vx, (int) -vy, 0, maxOffX(), 0, maxOffY());
                postInvalidateOnAnimation();
                return true;
            }

            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                if (resizingCol < 0) handleTap(e.getX(), e.getY());
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (sheet == null) return false;
                int border = headerBorderAt(e.getX(), e.getY());
                if (border >= 0) {
                    autoFitColumns(border, border);
                    return true;
                }
                if (e.getY() < headerH && e.getX() > headerW) {
                    int c = colAt(e.getX());
                    if (c >= selMinCol() && c <= selMaxCol()) autoFitColumns(selMinCol(), selMaxCol());
                    else autoFitColumns(c, c);
                    return true;
                }
                return false;
            }

            @Override
            public void onLongPress(MotionEvent e) {
                if (resizingCol < 0) startDragSelect(e.getX(), e.getY());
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
        rebuildLayout();
        engine.recalculate(wb);
        invalidate();
        notifySelection();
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

    // ---------------- layout, zoom, sizes ----------------

    private float colWidthPx(int c) {
        Float w = sheet.colWidths.get(c);
        return (w != null ? w : DEF_COL_DP) * density * zoom;
    }

    private float rowHeightPx(int r) {
        Float h = sheet.rowHeights.get(r);
        return (h != null ? h : DEF_ROW_DP) * density * zoom;
    }

    private void rebuildLayout() {
        if (sheet == null) {
            colX = new float[]{0};
            rowY = new float[]{0};
            return;
        }
        colX = new float[sheet.colCount + 1];
        for (int c = 0; c < sheet.colCount; c++) colX[c + 1] = colX[c] + colWidthPx(c);
        rowY = new float[sheet.rowCount + 1];
        for (int r = 0; r < sheet.rowCount; r++) rowY[r + 1] = rowY[r] + rowHeightPx(r);
    }

    private static int indexAt(float[] a, float pos) {
        int lo = 0, hi = a.length - 2;
        if (hi < 0) return 0;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (a[mid] <= pos) lo = mid;
            else hi = mid - 1;
        }
        return lo;
    }

    public float getZoom() {
        return zoom;
    }

    public void setZoom(float z) {
        setZoomAround(z, headerW + (getWidth() - headerW) / 2f, headerH + (getHeight() - headerH) / 2f);
    }

    public void zoomBy(float factor) {
        setZoom(zoom * factor);
    }

    private void setZoomAround(float z, float fx, float fy) {
        z = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, z));
        if (Math.abs(z - zoom) < 0.001f) return;
        float k = z / zoom;
        float cx = fx - headerW + offX, cy = fy - headerH + offY;
        zoom = z;
        if (sheet != null) {
            rebuildLayout();
            offX = cx * k - (fx - headerW);
            offY = cy * k - (fy - headerH);
            clampScroll();
        }
        invalidate();
        if (listener != null) listener.onZoomChanged();
    }

    /** Sets the width of every selected column, in dp at 100% zoom. */
    public void setColumnWidthDp(int dp) {
        if (sheet == null) return;
        for (int c = selMinCol(); c <= selMaxCol(); c++) sheet.colWidths.put(c, (float) dp);
        relayout();
    }

    /** Sets the height of every selected row, in dp at 100% zoom. */
    public void setRowHeightDp(int dp) {
        if (sheet == null) return;
        for (int r = selMinRow(); r <= selMaxRow(); r++) sheet.rowHeights.put(r, (float) dp);
        relayout();
    }

    /** Grows (never shrinks) the selected rows so text of the given point size fits. */
    public void fitRowsToFont(int fontPt) {
        if (sheet == null) return;
        float need = Math.max(DEF_ROW_DP, (fontPt == 0 ? 11 : fontPt) * 3.1f);
        for (int r = selMinRow(); r <= selMaxRow(); r++) {
            Float cur = sheet.rowHeights.get(r);
            if (cur == null || cur < need) sheet.rowHeights.put(r, need);
        }
        relayout();
    }

    private void relayout() {
        float ox = offX, oy = offY;
        rebuildLayout();
        offX = ox;
        offY = oy;
        clampScroll();
        invalidate();
        notifyLayout();
    }

    private int headerBorderAt(float x, float y) {
        if (sheet == null || y > headerH || x <= headerW) return -1;
        float slop = 14 * density;
        int c = colAt(x);
        float right = headerW + colX[c + 1] - offX, left = headerW + colX[c] - offX;
        if (Math.abs(x - right) < slop) return c;
        if (c > 0 && Math.abs(x - left) < slop) return c - 1;
        return -1;
    }

    private void resizeColumnBy(int c, float deltaPx) {
        float cur = sheet.colWidths.containsKey(c) ? sheet.colWidths.get(c) : DEF_COL_DP;
        float dp = Math.max(20f, Math.min(600f, cur + deltaPx / (density * zoom)));
        sheet.colWidths.put(c, dp);
        relayout();
    }

    /** Sizes columns c0..c1 to fit their widest cell. */
    public void autoFitColumns(int c0, int c1) {
        if (sheet == null) return;
        c0 = Math.max(0, c0);
        c1 = Math.min(sheet.colCount - 1, c1);
        float[] best = new float[c1 - c0 + 1];
        for (Long k : sheet.snapshotKeys()) {
            int c = Sheet.colOf(k);
            if (c < c0 || c > c1) continue;
            Cell cell = sheet.getIfPresent(Sheet.rowOf(k), c);
            if (cell == null || cell.isEmpty()) continue;
            String s = cell.displayText();
            if (s.isEmpty()) continue;
            styleText(measure, cell, 1f);
            float w = measure.measureText(s) + 2 * pad;
            if (w > best[c - c0]) best[c - c0] = w;
        }
        for (int c = c0; c <= c1; c++) {
            float dp = best[c - c0] == 0 ? DEF_COL_DP : Math.max(40f, Math.min(500f, best[c - c0] / density + 6f));
            sheet.colWidths.put(c, dp);
        }
        relayout();
    }

    public void autoFitSelection() {
        autoFitColumns(selMinCol(), selMaxCol());
    }

    public void autoFitAll() {
        if (sheet != null) autoFitColumns(0, Math.max(0, sheet.usedMaxCol()));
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
        notifySelection();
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
        notifySelection();
    }

    private void notifySelection() {
        if (listener != null) listener.onSelectionChanged();
    }

    private void notifyLayout() {
        if (listener != null) listener.onLayoutChanged();
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    // ---------------- scrolling ----------------

    private int maxOffX() {
        return (int) Math.max(0, colX[colX.length - 1] - (getWidth() - headerW));
    }

    private int maxOffY() {
        return (int) Math.max(0, rowY[rowY.length - 1] - (getHeight() - headerH));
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
        float left = colX[col], right = colX[col + 1];
        if (left < offX) offX = left;
        else if (right > offX + viewW) offX = right - viewW;
        float top = rowY[row], bottom = rowY[row + 1];
        if (top < offY) offY = top;
        else if (bottom > offY + viewH) offY = bottom - viewH;
        clampScroll();
    }

    // ---------------- touch ----------------

    private int colAt(float x) {
        return clamp(indexAt(colX, x - headerW + offX), 0, sheet.colCount - 1);
    }

    private int rowAt(float y) {
        return clamp(indexAt(rowY, y - headerH + offY), 0, sheet.rowCount - 1);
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
            notifySelection();
        } else if (inRowHeader) {
            int r = rowAt(y);
            anchorCol = 0;
            curCol = sheet.colCount - 1;
            anchorRow = curRow = r;
            invalidate();
            notifySelection();
        } else {
            int r = rowAt(y), c = colAt(x);
            if (rangeMode) {
                curRow = r;
                curCol = c;
                rangeMode = false;
                invalidate();
                notifySelection();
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
        notifySelection();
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
        scaleDetector.onTouchEvent(ev);
        if (scaleDetector.isInProgress() || ev.getPointerCount() > 1) return true;
        if (dragSelecting) {
            int a = ev.getActionMasked();
            if (a == MotionEvent.ACTION_MOVE) {
                extendTo(ev.getX(), ev.getY());
                return true;
            }
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                dragSelecting = false;
                notifySelection();
                return true;
            }
        }
        boolean handled = detector.onTouchEvent(ev) || super.onTouchEvent(ev);
        int a = ev.getActionMasked();
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) resizingCol = -1;
        return handled;
    }

    // ---------------- drawing ----------------

    private void styleText(Paint p, Cell cell, float scale) {
        float ratio = cell.fontSize == 0 ? 1f : cell.fontSize / 11f;
        p.setTextSize(textPx * ratio * scale);
        p.setFakeBoldText(cell.bold);
        p.setTextSkewX(cell.italic ? -0.25f : 0f);
        p.setUnderlineText(cell.underline);
    }

    private boolean isRightAligned(Cell cell) {
        if (cell.hAlign == 3) return true;
        return cell.hAlign == 0 && cell.isNumeric && cell.error == null;
    }

    /** Draws one cell's text inside [left, left+cw) x [top, top+ch); rightLimit allows text to overflow. */
    private void drawCellText(Canvas canvas, Cell cell, float left, float top, float cw, float ch, float rightLimit) {
        if (cell.isEmpty()) return;
        String s = cell.displayText();
        if (s.isEmpty()) return;
        styleText(text, cell, zoom);
        int color = cell.error != null ? Color.rgb(200, 30, 30) : cell.textColor != 0 ? cell.textColor : Color.BLACK;
        text.setColor(color);
        float tw = text.measureText(s);
        float padZ = pad * Math.min(1f, zoom + 0.3f);
        float x;
        float clipRight = left + cw;
        if (isRightAligned(cell)) {
            x = left + cw - padZ - tw;
            if (x < left + padZ) x = left + padZ;
        } else if (cell.hAlign == 2) {
            x = left + (cw - tw) / 2f;
            if (x < left + padZ) x = left + padZ;
        } else {
            x = left + padZ;
            if (tw + 2 * padZ > cw) clipRight = Math.max(clipRight, Math.min(rightLimit, x + tw + padZ));
        }
        Paint.FontMetrics fm = text.getFontMetrics();
        float baseline = top + ch / 2f - (fm.ascent + fm.descent) / 2f;
        canvas.save();
        canvas.clipRect(left + 1, top + 1, clipRight - 1, top + ch - 1);
        canvas.drawText(s, x, baseline, text);
        canvas.restore();
        text.setFakeBoldText(false);
        text.setTextSkewX(0f);
        text.setUnderlineText(false);
    }

    /** Right edge text may overflow to: through following empty cells. */
    private float overflowLimit(int r, int c, float viewRight) {
        float limit = headerW + colX[c + 1] - offX;
        int c2 = c + 1;
        while (c2 < sheet.colCount && limit < viewRight && c2 < c + 40) {
            Cell n = sheet.getIfPresent(r, c2);
            if (n != null && !n.isEmpty()) break;
            limit += colX[c2 + 1] - colX[c2];
            c2++;
        }
        return limit;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (sheet == null) return;
        int w = getWidth(), h = getHeight();
        canvas.drawColor(Color.WHITE);

        int firstCol = indexAt(colX, offX);
        int lastCol = indexAt(colX, offX + w - headerW);
        int firstRow = indexAt(rowY, offY);
        int lastRow = indexAt(rowY, offY + h - headerH);
        int sMinR = selMinRow(), sMaxR = selMaxRow(), sMinC = selMinCol(), sMaxC = selMaxCol();

        canvas.save();
        canvas.clipRect(headerW, headerH, w, h);

        // 1. backgrounds
        for (int r = firstRow; r <= lastRow; r++) {
            float top = headerH + rowY[r] - offY, ch = rowY[r + 1] - rowY[r];
            for (int c = firstCol; c <= lastCol; c++) {
                Cell cell = sheet.getIfPresent(r, c);
                if (cell == null || cell.bgColor == 0) continue;
                float left = headerW + colX[c] - offX;
                fill.setColor(cell.bgColor);
                canvas.drawRect(left, top, left + colX[c + 1] - colX[c], top + ch, fill);
            }
        }

        // 2. grid lines
        for (int r = firstRow; r <= lastRow + 1 && r < rowY.length; r++) {
            float y = headerH + rowY[r] - offY;
            canvas.drawLine(headerW, y, w, y, line);
        }
        for (int c = firstCol; c <= lastCol + 1 && c < colX.length; c++) {
            float x = headerW + colX[c] - offX;
            canvas.drawLine(x, headerH, x, h, line);
        }

        // 3. text and cell borders
        for (int r = firstRow; r <= lastRow; r++) {
            float top = headerH + rowY[r] - offY, ch = rowY[r + 1] - rowY[r];
            for (int c = firstCol; c <= lastCol; c++) {
                Cell cell = sheet.getIfPresent(r, c);
                if (cell == null) continue;
                float left = headerW + colX[c] - offX, cw = colX[c + 1] - colX[c];
                if (!cell.isEmpty()) {
                    drawCellText(canvas, cell, left, top, cw, ch, overflowLimit(r, c, w));
                }
                if (cell.border) canvas.drawRect(left, top, left + cw, top + ch, cellBorder);
            }
        }

        // 4. selection
        float sl = headerW + colX[sMinC] - offX, st = headerH + rowY[sMinR] - offY;
        float sr = headerW + colX[sMaxC + 1] - offX, sb = headerH + rowY[sMaxR + 1] - offY;
        boolean multi = sMinR != sMaxR || sMinC != sMaxC;
        if (multi) {
            fill.setColor(Color.argb(40, 26, 115, 232));
            canvas.drawRect(sl, st, sr, sb, fill);
            // keep the active cell un-tinted
            float al = headerW + colX[anchorCol] - offX, at = headerH + rowY[anchorRow] - offY;
            float aw = colX[anchorCol + 1] - colX[anchorCol], ah = rowY[anchorRow + 1] - rowY[anchorRow];
            Cell ac = sheet.getIfPresent(anchorRow, anchorCol);
            fill.setColor(ac != null && ac.bgColor != 0 ? ac.bgColor : Color.WHITE);
            canvas.drawRect(al + 2, at + 2, al + aw - 2, at + ah - 2, fill);
            if (ac != null) drawCellText(canvas, ac, al, at, aw, ah, al + aw);
        }
        border.setStrokeWidth(multi ? 2 * density : 2.5f * density);
        canvas.drawRect(sl, st, sr, sb, border);
        canvas.restore();

        // ---- column header ----
        fill.setColor(Color.rgb(241, 243, 244));
        canvas.drawRect(headerW, 0, w, headerH, fill);
        for (int c = firstCol; c <= lastCol; c++) {
            float left = headerW + colX[c] - offX, cw = colX[c + 1] - colX[c];
            boolean selected = c >= sMinC && c <= sMaxC;
            if (selected) {
                fill.setColor(Color.rgb(211, 227, 253));
                canvas.drawRect(left, 0, left + cw, headerH, fill);
            }
            headerText.setFakeBoldText(selected);
            canvas.drawText(Sheet.colToLetters(c), left + cw / 2f,
                    headerH / 2f - (headerText.ascent() + headerText.descent()) / 2f, headerText);
            canvas.drawLine(left, 0, left, headerH, line);
        }
        canvas.drawLine(headerW, headerH, w, headerH, line);

        // ---- row header ----
        fill.setColor(Color.rgb(241, 243, 244));
        canvas.drawRect(0, headerH, headerW, h, fill);
        for (int r = firstRow; r <= lastRow; r++) {
            float top = headerH + rowY[r] - offY, ch = rowY[r + 1] - rowY[r];
            boolean selected = r >= sMinR && r <= sMaxR;
            if (selected) {
                fill.setColor(Color.rgb(211, 227, 253));
                canvas.drawRect(0, top, headerW, top + ch, fill);
            }
            headerText.setFakeBoldText(selected);
            canvas.drawText(String.valueOf(r + 1), headerW / 2f,
                    top + ch / 2f - (headerText.ascent() + headerText.descent()) / 2f, headerText);
            canvas.drawLine(0, top, headerW, top, line);
        }
        canvas.drawLine(headerW, headerH, headerW, h, line);
        headerText.setFakeBoldText(false);

        // corner
        fill.setColor(Color.rgb(232, 234, 237));
        canvas.drawRect(0, 0, headerW, headerH, fill);
    }
}
