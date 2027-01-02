package com.officelite.app.sheet;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.graphics.Paint;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.OverScroller;

import com.officelite.app.core.AxisLayout;
import com.officelite.app.core.Cell;
import com.officelite.app.core.CondFormat;
import com.officelite.app.core.ErrorCheck;
import com.officelite.app.core.CondRule;
import com.officelite.app.core.DataFilter;
import com.officelite.app.core.DataValidation;
import com.officelite.app.core.Outline;
import com.officelite.app.core.FillSeries;
import com.officelite.app.core.FloatObj;
import com.officelite.app.core.FormulaEngine;
import com.officelite.app.core.PageSetup;
import com.officelite.app.core.Pivot;
import com.officelite.app.core.Sparkline;
import com.officelite.app.core.ErrorCheck;
import com.officelite.app.core.Sheet;
import com.officelite.app.core.SheetProtection;
import com.officelite.app.core.Workbook;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Spreadsheet grid for up to 1,048,576 x 16,384 cells. Only visible cells are drawn and row /
 * column positions come from {@link AxisLayout}, so the grid size costs nothing.
 *
 * Features: own scrolling + fling, pinch zoom, tap / long-press-drag / header selection,
 * multi-range selection ("multi-select" mode), drag-to-resize column and row borders
 * (double-tap = auto-fit), hidden rows/columns, merged cells and a fill handle that
 * auto-fills series (the actual fill is done by the activity through the Listener).
 */
public class SpreadsheetView extends View {

    public interface Listener {
        void onSelectionChanged();

        /** Column width, row height, hidden state or zoom changed. */
        default void onLayoutChanged() {
        }

        /** Zoom level changed (pinch or buttons). */
        default void onZoomChanged() {
        }

        /** Called right before the view itself changes sheet structure (sizes, hide...), for undo. */
        default void onBeforeChange() {
        }

        /** The fill handle was dragged: fill `count` rows/columns beyond the range in direction dir. */
        default void onFillRequested(int r0, int c0, int r1, int c1, int dir, int count) {
        }

        /** The drop-down button of a filter header cell was tapped. */
        default void onFilterButton(int col) {
        }

        /** The drop-down arrow of the active cell (list validation) was tapped. */
        default void onValidationArrow(int row, int col) {
        }

        /** A slicer item, timeline period or clear button on the sheet was tapped (see FloatLayer.A_*). */
        default void onFloatEdit(FloatObj o, int action, int index, double a, double b) {
        }

        /** Long press on a chart / slicer / timeline floating over the sheet. */
        default void onFloatMenu(FloatObj o) {
        }

        /** Long press released on a cell: show the context menu (x, y in view pixels). */
        default void onContextMenu(float x, float y) {
        }

        /** A button of the floating toolbar was tapped (see TB_*). */
        default void onToolbarAction(int action) {
        }

        /** Three-finger swipe: -1 = previous sheet, +1 = next sheet. */
        default void onSheetSwipe(int dir) {
        }

        /** A floating object was moved or resized (the sheet content changed, mark the file dirty). */
        default void onFloatMoved() {
        }
    }

    public static final int TB_CUT = 0, TB_COPY = 1, TB_PASTE = 2, TB_PASTE_VALUES = 3, TB_PASTE_SPECIAL = 4, TB_CLEAR = 5,
            TB_PAINTER = 6, TB_FILL_DOWN = 7, TB_SUM = 8, TB_MORE = 9;
    private static final String[] TB_LABELS = {"Cut", "Copy", "Paste", "Values", "Special", "Clear", "Painter", "Fill \u2193", "\u03A3 Sum", "More"};
    private static final int TB_COLS = 5;
    /** True while the Format Painter holds a copied format: its button then reads "Paint". */
    public boolean painterArmed;

    public static final float MIN_ZOOM = 0.1f, MAX_ZOOM = 4f;
    public static final float DEF_COL_DP = 100f, DEF_ROW_DP = 38f;
    private static final float BIG = 100000f;

    private Workbook workbook;
    private Sheet sheet;
    private final FormulaEngine engine = new FormulaEngine();
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private List<Sheet> shownSheets = new ArrayList<>();
    /** Builds the formula dependency graph in small slices while the user looks at the sheet. */
    private final Runnable graphStep = new Runnable() {
        @Override
        public void run() {
            if (workbook == null) return;
            boolean done;
            try {
                done = engine.buildGraphStep(workbook, 8);
            } catch (RuntimeException e) {
                return; // an edit will build it when needed
            }
            // small slices with pauses: scrolling must stay smooth while this runs; it waits (does not read) for sheets not opened yet
            if (done) com.officelite.app.util.AppLog.i("sheet", "formula links ready");
            else if (engine.graphBlocked()) preload(workbook);
            else uiHandler.postDelayed(this, 24);
        }
    };

    private Workbook preloaded;

    /**
     * Reads the sheets that were not opened yet on a background thread, so that the first edit does not have to
     * read them all while the screen waits.
     */
    private void preload(final Workbook wb) {
        if (preloaded == wb) return;
        preloaded = wb;
        final List<Sheet> todo = new ArrayList<>(wb.sheets);
        Thread t = new Thread(() -> {
            long t0 = System.currentTimeMillis();
            try {
                for (Sheet s : todo) {
                    Runtime rt = Runtime.getRuntime();
                    // a very large file: leave the other sheets until they are opened
                    if (rt.totalMemory() - rt.freeMemory() > rt.maxMemory() / 2) return;
                    s.ensureLoaded();
                }
                com.officelite.app.util.AppLog.i("sheet", "other sheets read in background in " + (System.currentTimeMillis() - t0) + " ms "
                        + com.officelite.app.util.AppLog.mem());
            } catch (Throwable e) {
                com.officelite.app.util.AppLog.e("sheet", "background reading failed", e);
                return;
            }
            uiHandler.post(() -> {
                if (workbook == wb) scheduleGraph();
            });
        }, "preload");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        t.start();
    }

    private void scheduleGraph() {
        uiHandler.removeCallbacks(graphStep);
        if (workbook != null && !engine.graphReady(workbook)) uiHandler.postDelayed(graphStep, 400);
    }

    private boolean sameSheets(Workbook wb) {
        if (shownSheets.size() != wb.sheets.size()) return false;
        for (int i = 0; i < shownSheets.size(); i++) if (shownSheets.get(i) != wb.sheets.get(i)) return false;
        return true;
    }
    private Listener listener;
    private FloatLayer floatLayer;

    /** The object (chart / slicer / timeline) selected on the sheet, or null. */
    public FloatObj selectedFloat() {
        return floatLayer == null ? null : floatLayer.selected();
    }

    private FloatLayer floats() {
        if (floatLayer == null) {
            floatLayer = new FloatLayer(new FloatLayer.Geo() {
                @Override
                public float x(int col) {
                    return X(col);
                }

                @Override
                public float y(int row) {
                    return Y(row);
                }

                @Override
                public int colAt(float x) {
                    return SpreadsheetView.this.colAt(x);
                }

                @Override
                public int rowAt(float y) {
                    return SpreadsheetView.this.rowAt(y);
                }

                @Override
                public float unit() {
                    return density * zoom;
                }
            }, new FloatLayer.Callback() {
                @Override
                public void before() {
                    SpreadsheetView.this.before();
                }

                @Override
                public void changed(boolean persistent) {
                    if (persistent && listener != null) listener.onFloatMoved();
                    invalidate();
                }

                @Override
                public void edit(FloatObj o, int action, int index, double a, double b) {
                    if (listener != null) listener.onFloatEdit(o, action, index, a, b);
                }

                @Override
                public void menu(FloatObj o) {
                    if (listener != null) listener.onFloatMenu(o);
                }

                @Override
                public void refreshChart(FloatObj o) {
                    if (workbook == null || sheet == null) return;
                    Sheet src = o.srcSheet.isEmpty() ? sheet : workbook.find(o.srcSheet);
                    int v = src == null ? -2 : src.version();
                    if (o.seenVersion == v) return;
                    o.seenVersion = v;
                    o.refreshRange(workbook, sheet);
                }

                @Override
                public Pivot pivotOf(FloatObj o) {
                    if (sheet == null) return null;
                    for (Pivot p : sheet.pivots) if (p.name.equals(o.pivot)) return p;
                    return null;
                }
            }, density);
            floatLayer.setSheet(sheet);
        }
        return floatLayer;
    }

    private float density;
    private float headerW, headerH, textPx, pad;
    private float baseHeaderW, baseHeaderH, rowOutW, colOutH;
    private List<int[]> circles = new ArrayList<>();
    private final Paint ovl = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path ovlPath = new Path();
    private double offX, offY;
    /** Split window: the top panes scroll sideways on their own, the left panes scroll up and down on their own. */
    private double offXTop, offYLeft;
    /** Pane the code is drawing in right now (used by X() and Y()). */
    private boolean ctxTop, ctxLeft;
    /** Last touch position, used to know which pane a tap or drag belongs to. */
    private float hitX = -1, hitY = -1;
    private float zoom = 1f;
    private final AxisLayout colsL = new AxisLayout(), rowsL = new AxisLayout();

    private int anchorRow, anchorCol, curRow, curCol;
    /** Earlier ranges of a multi-range selection: {r0, c0, r1, c1}. */
    private final List<int[]> extra = new ArrayList<>();
    private boolean multiMode;
    private boolean rangeMode, dragSelecting;
    private int resizingCol = -1, resizingRow = -1;
    private boolean resizePushed;

    // fill handle drag
    private boolean fillDragging, fillMoved;
    private int fillDir = -1, fillCount;
    private float downX, downY;

    private String pinchText;
    private final Runnable clearPinch = new Runnable() {
        @Override
        public void run() {
            pinchText = null;
            invalidate();
        }
    };

    /** Haptic tick, unless the user switched haptic feedback off. */
    public boolean hapticsOn = true;

    private void haptic(int kind) {
        if (hapticsOn) performHapticFeedback(kind);
    }

    /** Two fingers on the grid scroll four times faster. */
    private boolean fastScroll;
    private int pressRow, pressCol;
    private float pressX, pressY;
    private boolean snapDone = true, touching, multiTouch;
    private float panLX, panLY;
    /** Snap the scroll position to whole rows / columns after a scroll. */
    public boolean snapScroll;
    private boolean toolbarOn, handlesOn;
    private int toolbarDown = -1, dragHandle;
    private float midX, midY, swipeX;
    private int lastPointers;
    private final RectF[] tbRects = new RectF[10];
    private int lastNotifyRow = -1, lastNotifyCol = -1;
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
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint layoutPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dashed = new Paint(Paint.ANTI_ALIAS_FLAG);

    public SpreadsheetView(Context context) {
        this(context, null);
    }

    public SpreadsheetView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    private void init(Context context) {
        density = context.getResources().getDisplayMetrics().density;
        baseHeaderW = headerW = 48 * density;
        baseHeaderH = headerH = 30 * density;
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
        dashed.setStyle(Paint.Style.STROKE);
        dashed.setColor(Color.rgb(26, 115, 232));
        dashed.setStrokeWidth(2f * density);
        dashed.setPathEffect(new DashPathEffect(new float[]{8 * density, 6 * density}, 0));

        scroller = new OverScroller(context);
        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(ScaleGestureDetector d) {
                resizingCol = -1;
                resizingRow = -1;
                dragSelecting = false;
                scroller.forceFinished(true);
                return true;
            }

            @Override
            public boolean onScale(ScaleGestureDetector d) {
                float before = zoom;
                setZoomAround(zoom * d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                hitX = d.getFocusX();
                hitY = d.getFocusY();
                if (sheet != null && d.getFocusX() > headerW && d.getFocusY() > headerH) {
                    pinchText = Sheet.cellRef(rowAt(d.getFocusY()), colAt(d.getFocusX())) + "  \u00b7  " + Math.round(zoom * 100) + "%";
                    if ((before < 1f && zoom >= 1f) || (before > 1f && zoom <= 1f)) haptic(HapticFeedbackConstants.KEYBOARD_TAP);
                    invalidate();
                }
                return true;
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector d) {
                uiHandler.removeCallbacks(clearPinch);
                uiHandler.postDelayed(clearPinch, 900);
            }
        });
        detector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                scroller.forceFinished(true);
                snapDone = false;
                downX = e.getX();
                downY = e.getY();
                uiHandler.removeCallbacks(quickPress);
                if (e.getX() > headerW && e.getY() > headerH) uiHandler.postDelayed(quickPress, 230);
                resizingCol = headerColBorderAt(e.getX(), e.getY());
                resizingRow = resizingCol >= 0 ? -1 : headerRowBorderAt(e.getX(), e.getY());
                resizePushed = false;
                if (resizingCol >= 0 && !permits(SheetProtection.FORMAT_COLS)) resizingCol = -1;
                if (resizingRow >= 0 && !permits(SheetProtection.FORMAT_ROWS)) resizingRow = -1;
                // a touch on a row number / column letter selects that whole row / column at once (no tap detection needed)
                if (sheet != null && resizingCol < 0 && resizingRow < 0 && !multiTouch) {
                    if (e.getX() < headerW && e.getY() > headerH) {
                        beginHeaderDrag();
                        anchorRow = curRow = rowAt(e.getY());
                        anchorCol = 0; curCol = sheet.colCount - 1;
                        snapToMerges(); invalidate(); notifySelection();
                    } else if (e.getY() < headerH && e.getX() > headerW) {
                        beginHeaderDrag();
                        anchorCol = curCol = colAt(e.getX());
                        anchorRow = 0; curRow = sheet.rowCount - 1;
                        snapToMerges(); invalidate(); notifySelection();
                    }
                }
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                if (Math.hypot(e2.getX() - downX, e2.getY() - downY) > 8 * density) uiHandler.removeCallbacks(quickPress);
                if (resizingCol < 0 && resizingRow < 0 && e1 != null && sheet != null) {
                    // dragging along the row / column numbers selects several whole rows / columns right away
                    if (e1.getX() < headerW && e1.getY() > headerH) {
                        int r0 = rowAt(e1.getY()), r1 = rowAt(Math.max(e2.getY(), headerH));
                        autoScrollNear(headerW + 1, e2.getY());
                        beginHeaderDrag();
                        anchorRow = r0; curRow = r1; anchorCol = 0; curCol = sheet.colCount - 1;
                        invalidate(); notifySelection();
                        return true;
                    }
                    if (e1.getY() < headerH && e1.getX() > headerW) {
                        int c0 = colAt(e1.getX()), c1 = colAt(Math.max(e2.getX(), headerW));
                        autoScrollNear(e2.getX(), headerH + 1);
                        beginHeaderDrag();
                        anchorCol = c0; curCol = c1; anchorRow = 0; curRow = sheet.rowCount - 1;
                        invalidate(); notifySelection();
                        return true;
                    }
                }
                if (resizingCol >= 0) {
                    pushOnce();
                    resizeColumnBy(resizingCol, -dx);
                    return true;
                }
                if (resizingRow >= 0) {
                    pushOnce();
                    resizeRowBy(resizingRow, -dy);
                    return true;
                }
                float ex = e1 != null ? e1.getX() : downX, ey = e1 != null ? e1.getY() : downY;
                boolean inLeft = inLeftPane(ex), inTop = inTopPane(ey);
                float k = fastScroll ? 4f : 1f;
                if (Math.abs(dx) + Math.abs(dy) > 2 * density) toolbarOn = false;
                if (!inLeft) {
                    if (inTop && isSplit()) offXTop += dx * k;
                    else offX += dx * k;
                }
                if (!inTop) {
                    if (inLeft && isSplit()) offYLeft += dy * k;
                    else offY += dy * k;
                }
                clampScroll();
                invalidate();
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (resizingCol >= 0 || resizingRow >= 0) return true;
                boolean inLeft = inLeftPane(downX), inTop = inTopPane(downY);
                boolean lockX = inLeft || (inTop && isSplit()), lockY = inTop || (inLeft && isSplit());
                if (lockX && lockY) return true;
                snapDone = false;
                scroller.fling((int) offX, (int) offY, lockX ? 0 : (int) -vx, lockY ? 0 : (int) -vy, 0, maxOffX(), 0, maxOffY());
                postInvalidateOnAnimation();
                return true;
            }

            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                if (resizingCol < 0 && resizingRow < 0) handleTap(e.getX(), e.getY());
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (sheet == null) return false;
                int bc = headerColBorderAt(e.getX(), e.getY());
                if (bc >= 0) {
                    autoFitColumns(bc, bc);
                    return true;
                }
                int br = headerRowBorderAt(e.getX(), e.getY());
                if (br >= 0) {
                    autoFitRows(br, br);
                    return true;
                }
                if (e.getY() < headerH && e.getX() > headerW) {
                    int c = colAt(e.getX());
                    if (c >= selMinCol() && c <= selMaxCol()) autoFitColumns(selMinCol(), selMaxCol());
                    else autoFitColumns(c, c);
                    return true;
                }
                if (e.getX() < headerW && e.getY() > headerH) {
                    int r = rowAt(e.getY());
                    if (r >= selMinRow() && r <= selMaxRow()) autoFitRows(selMinRow(), selMaxRow());
                    else autoFitRows(r, r);
                    return true;
                }
                return false;
            }

            @Override
            public void onLongPress(MotionEvent e) {
                if (dragSelecting) return;
                if (floatLayer != null && floatLayer.any() && permits(SheetProtection.OBJECTS) && e.getX() > headerW && e.getY() > headerH && floatLayer.longPress(e.getX(), e.getY())) {
                    invalidate();
                    return;
                }
                if (resizingCol < 0 && resizingRow < 0) {
                    startDragSelect(e.getX(), e.getY());
                    pressRow = curRow;
                    pressCol = curCol;
                    pressX = e.getX();
                    pressY = e.getY();
                }
            }
        });
    }

    private void before() {
        if (listener != null) listener.onBeforeChange();
    }

    private void pushOnce() {
        if (!resizePushed) {
            resizePushed = true;
            before();
        }
    }

    // ---------------- data ----------------

    private Runnable afterFirstDraw;

    /** Runs once, right after the next frame has been drawn (used to keep a wait dialog up until data is visible). */
    public void runAfterNextDraw(Runnable r) {
        afterFirstDraw = r;
        invalidate();
    }

    public void setData(Workbook wb, Sheet s) {
        boolean newBook = this.workbook != wb;
        this.workbook = wb;
        this.sheet = s;
        if (floatLayer != null) floatLayer.setSheet(s);
        anchorRow = curRow = 0;
        anchorCol = curCol = 0;
        offX = offY = offXTop = offYLeft = 0;
        zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, s.zoomPct / 100f));
        rangeMode = false;
        extra.clear();
        traceArrows.clear();
        rebuildLayout();
        if (listener != null) listener.onZoomChanged();
        // A freshly opened file already carries every result: no calculation is needed to show it, and
        // switching sheets never recalculates.
        if (wb.needsRecalc || !sameSheets(wb) && !(newBook && wb.savedResults)) engine.recalculate(wb);
        shownSheets = new ArrayList<>(wb.sheets);
        snapToMerges();
        invalidate();
        notifySelection();
        scheduleGraph();
    }

    public Sheet getSheet() {
        return sheet;
    }

    public interface Progress {
        void update(int percent, String text);
    }

    /** True when showing this sheet needs work (formulas to calculate, conditional formats to evaluate) that is best done off the UI thread. */
    public boolean needsWarm(Workbook wb, Sheet s) {
        if (wb.needsRecalc || !s.pending.isEmpty() || !s.floats.isEmpty() && FormulaEngine.hasPending(wb)) return true;
        if (!s.condRules.isEmpty()) {
            CfStore st = cfStores.get(s);
            return st == null || st.version != s.version() || st.map.isEmpty();
        }
        return false;
    }

    /**
     * Does the slow part of showing a sheet on the calling (worker) thread: calculates formulas if needed and
     * evaluates the conditional formats of the used area, so that the first draw and the first scrolls are quick.
     * The UI thread must not touch the workbook meanwhile (the wait dialog is modal).
     */
    public void warm(Workbook wb, Sheet s, Progress p) {
        try {
            if (wb.needsRecalc) {
                if (p != null) p.update(55, "Calculating formulas\u2026");
                // an engine of its own: the view's engine may still be working for the screen
                new FormulaEngine().recalculate(wb);
            } else if (!s.pending.isEmpty() || !s.floats.isEmpty() && FormulaEngine.hasPending(wb)) {
                long t0 = System.currentTimeMillis();
                int n = s.pending.size();
                if (p != null) p.update(55, "Calculating formulas\u2026");
                // charts on this sheet may draw numbers of other sheets
                new FormulaEngine().calculatePending(wb, s.floats.isEmpty() ? s : null,
                        pc -> { if (p != null) p.update(55 + pc / 5, null); });
                com.officelite.app.util.AppLog.i("sheet", n + " changed formulas of " + s.name + " calculated in " + (System.currentTimeMillis() - t0) + " ms");
            }
            if (!s.condRules.isEmpty()) {
                if (p != null) p.update(75, "Preparing formats\u2026");
                int maxR = Math.min(s.rowCount - 1, s.usedMaxRow() + 40), maxC = Math.min(s.colCount - 1, s.usedMaxCol() + 8);
                CfStore st = cfStoreFor(s);
                int budget = 40000;
                for (int r = 0; r <= maxR && budget > 0; r++) {
                    for (int c = 0; c <= maxC && budget > 0; c++, budget--) {
                        long k = Sheet.key(r, c);
                        if (st.map.containsKey(k)) continue;
                        CondFormat.Result res = CondFormat.evaluate(wb, s, r, c);
                        st.map.put(k, res == null ? NO_CF : res);
                    }
                    if (p != null && (r & 7) == 0) p.update(75 + 24 * r / Math.max(1, maxR), null);
                }
            }
        } catch (RuntimeException e) {
            // the normal draw path will compute what is missing
        }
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
        scheduleGraph();
    }

    /** Redraws after a change that cannot alter formulas (formatting, conditional formats). */
    public void refreshValues() {
        if (workbook != null) engine.recalculateValues(workbook);
        invalidate();
    }

    /** Re-reads sizes / hidden / merges from the sheet (after undo, paste, structure changes). */
    public void refreshLayout() {
        if (sheet == null) return;
        relayout();
    }

    // ---------------- layout, zoom, sizes ----------------

    /** Room for the outline (group) buttons left of the row numbers / above the column letters. */
    private void updateOutlineMetrics() {
        boolean hd = sheet.showHeadings;
        baseHeaderW = hd ? 48 * density : 0;
        baseHeaderH = hd ? 30 * density : 0;
        int rl = hd ? Outline.maxLevel(sheet, true) : 0, cl = hd ? Outline.maxLevel(sheet, false) : 0;
        rowOutW = rl > 0 ? (Math.min(rl, 4) * 5 + 10) * density : 0;
        colOutH = cl > 0 ? (Math.min(cl, 4) * 5 + 10) * density : 0;
        headerW = baseHeaderW + rowOutW;
        headerH = baseHeaderH + colOutH;
    }

    private void rebuildLayout() {
        if (sheet == null) return;
        updateOutlineMetrics();
        double scale = density * zoom;
        colsL.rebuild(sheet.colCount, DEF_COL_DP * scale, sheet.colWidths, sheet.hiddenCols, scale);
        rowsL.rebuild(sheet.rowCount, DEF_ROW_DP * scale, sheet.rowHeights, sheet.hiddenRows, scale);
    }

    // ---- Trace Precedents / Dependents arrows: {sheetIndex, srcR0, srcC0, srcR1, srcC1, targetRow, targetCol} ----
    private final List<int[]> traceArrows = new ArrayList<>();
    private final Paint tracePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path tracePath = new Path();

    public void setTraceArrows(List<int[]> arrows) {
        traceArrows.clear();
        if (arrows != null) traceArrows.addAll(arrows);
        invalidate();
    }

    public boolean hasTraceArrows() {
        return !traceArrows.isEmpty();
    }

    private void drawTraceArrows(Canvas canvas, int w, int h) {
        if (traceArrows.isEmpty() || workbook == null || sheet == null) return;
        int me = workbook.sheets.indexOf(sheet);
        int blue = Color.rgb(26, 115, 232);
        tracePaint.setColor(blue);
        for (int[] a : traceArrows) {
            if (a[0] != me) continue;
            float l = clampPx(X(a[2])), t = clampPx(Y(a[1])), r = clampPx(X(a[4] + 1)), b = clampPx(Y(a[3] + 1));
            boolean single = a[1] == a[3] && a[2] == a[4];
            if (!single) {
                tracePaint.setStyle(Paint.Style.STROKE);
                tracePaint.setStrokeWidth(1.5f * density);
                tracePaint.setPathEffect(new DashPathEffect(new float[]{6 * density, 4 * density}, 0));
                canvas.drawRect(l, t, r, b, tracePaint);
            }
            tracePaint.setPathEffect(null);
            float sx = Math.max(headerW, Math.min(w, (l + r) / 2f)), sy = Math.max(headerH, Math.min(h, (t + b) / 2f));
            float tx = (clampPx(X(a[6])) + clampPx(X(a[6] + 1))) / 2f, ty = (clampPx(Y(a[5])) + clampPx(Y(a[5] + 1))) / 2f;
            tracePaint.setStyle(Paint.Style.STROKE);
            tracePaint.setStrokeWidth(1.5f * density);
            canvas.drawLine(sx, sy, tx, ty, tracePaint);
            tracePaint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(sx, sy, 3.5f * density, tracePaint);
            double ang = Math.atan2(ty - sy, tx - sx);
            float len = 9 * density, spread = 0.45f;
            tracePath.reset();
            tracePath.moveTo(tx, ty);
            tracePath.lineTo(tx - len * (float) Math.cos(ang - spread), ty - len * (float) Math.sin(ang - spread));
            tracePath.lineTo(tx - len * (float) Math.cos(ang + spread), ty - len * (float) Math.sin(ang + spread));
            tracePath.close();
            canvas.drawPath(tracePath, tracePaint);
        }
    }

    // ---- panes (frozen or split) ----

    private int paneCols() {
        return sheet == null ? 0 : sheet.freezeCols > 0 || sheet.freezeRows > 0 ? sheet.freezeCols : sheet.splitCols;
    }

    private int paneRows() {
        return sheet == null ? 0 : sheet.freezeCols > 0 || sheet.freezeRows > 0 ? sheet.freezeRows : sheet.splitRows;
    }

    private boolean isFrozen() {
        return sheet != null && (sheet.freezeRows > 0 || sheet.freezeCols > 0);
    }

    private boolean isSplit() {
        return sheet != null && !isFrozen() && (sheet.splitRows > 0 || sheet.splitCols > 0);
    }

    /** Width / height in pixels of the left / top panes. */
    private double paneW() {
        int n = paneCols();
        return n > 0 ? colsL.start(Math.min(n, sheet.colCount)) : 0;
    }

    private double paneH() {
        int n = paneRows();
        return n > 0 ? rowsL.start(Math.min(n, sheet.rowCount)) : 0;
    }

    /** Horizontal scroll that applies to the columns right of the left panes, in the given vertical pane. */
    private double xOff(boolean top) {
        return top && isSplit() && sheet.splitRows > 0 ? offXTop : offX;
    }

    private double yOff(boolean left) {
        return left && isSplit() && sheet.splitCols > 0 ? offYLeft : offY;
    }

    private float X(int c) {
        // the right edge of the left pane belongs to the pane (it must not move with the scroll)
        if (c < paneCols() || (ctxLeft && c == paneCols())) return headerW + (float) colsL.start(c);
        return headerW + (float) (colsL.start(c) - xOff(ctxTop));
    }

    private float Y(int r) {
        if (r < paneRows() || (ctxTop && r == paneRows())) return headerH + (float) rowsL.start(r);
        return headerH + (float) (rowsL.start(r) - yOff(ctxLeft));
    }

    private static float clampPx(float v) {
        return Math.max(-BIG, Math.min(BIG, v));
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
        double k = z / zoom;
        double cx = fx - headerW + offX, cy = fy - headerH + offY;
        zoom = z;
        if (sheet != null) sheet.zoomPct = Math.max(10, Math.min(400, Math.round(z * 100)));
        if (sheet != null) {
            rebuildLayout();
            offX = cx * k - (fx - headerW);
            offY = cy * k - (fy - headerH);
            clampScroll();
        }
        invalidate();
        if (listener != null) listener.onZoomChanged();
    }

    public float getColumnWidthDp(int c) {
        Float w = sheet.colWidths.get(c);
        return w != null ? w : DEF_COL_DP;
    }

    public float getRowHeightDp(int r) {
        Float h = sheet.rowHeights.get(r);
        return h != null ? h : DEF_ROW_DP;
    }

    /** Whole-sheet selections would create millions of entries; limit to the used area then. */
    private int clampSizeEnd(boolean rows, int a, int b) {
        if (b - a + 1 <= 50000) return b;
        int used = rows ? sheet.usedMaxRow() : sheet.usedMaxCol();
        return Math.max(a, Math.min(b, used));
    }

    /** Sets the width (dp at 100% zoom) of the selected columns; dp <= 0 resets to default. */
    public void setColumnWidthDp(float dp) {
        if (sheet == null) return;
        before();
        for (int[] rg : selectionRanges()) {
            for (int c = rg[1]; c <= clampSizeEnd(false, rg[1], rg[3]); c++) {
                if (dp <= 0) sheet.colWidths.remove(c);
                else sheet.colWidths.put(c, Math.max(4f, Math.min(1000f, dp)));
            }
        }
        relayout();
    }

    /** Sets the height (dp at 100% zoom) of the selected rows; dp <= 0 resets to default. */
    public void setRowHeightDp(float dp) {
        if (sheet == null) return;
        before();
        for (int[] rg : selectionRanges()) {
            for (int r = rg[0]; r <= clampSizeEnd(true, rg[0], rg[2]); r++) {
                if (dp <= 0) sheet.rowHeights.remove(r);
                else sheet.rowHeights.put(r, Math.max(4f, Math.min(800f, dp)));
            }
        }
        relayout();
    }

    /** Grows (never shrinks) the selected rows so text of the given point size fits. */
    public void fitRowsToFont(int fontPt) {
        if (sheet == null) return;
        float need = Math.max(DEF_ROW_DP, (fontPt == 0 ? 11 : fontPt) * 3.1f);
        for (int[] rg : selectionRanges()) {
            for (int r = rg[0]; r <= clampSizeEnd(true, rg[0], rg[2]); r++) {
                Float cur = sheet.rowHeights.get(r);
                if (cur == null || cur < need) sheet.rowHeights.put(r, need);
            }
        }
        relayout();
    }

    private void relayout() {
        double ox = offX, oy = offY;
        rebuildLayout();
        offX = ox;
        offY = oy;
        clampScroll();
        invalidate();
        notifyLayout();
    }

    private int headerColBorderAt(float x, float y) {
        if (sheet == null || y > headerH || x <= headerW) return -1;
        float slop = 14 * density;
        int c = colAt(x);
        float right = X(c + 1), left = X(c);
        if (Math.abs(x - right) < slop) return c;
        if (Math.abs(x - left) < slop) {
            int p = colsL.nextVisible(c, -1);
            if (p != c) return p;
        }
        return -1;
    }

    private int headerRowBorderAt(float x, float y) {
        if (sheet == null || x > headerW || y <= headerH) return -1;
        float slop = 12 * density;
        int r = rowAt(y);
        float bottom = Y(r + 1), top = Y(r);
        if (Math.abs(y - bottom) < slop) return r;
        if (Math.abs(y - top) < slop) {
            int p = rowsL.nextVisible(r, -1);
            if (p != r) return p;
        }
        return -1;
    }

    private boolean fullColumnsSelected() {
        return selMinRow() == 0 && selMaxRow() == sheet.rowCount - 1;
    }

    private boolean fullRowsSelected() {
        return selMinCol() == 0 && selMaxCol() == sheet.colCount - 1;
    }

    private void resizeColumnBy(int c, float deltaPx) {
        float cur = getColumnWidthDp(c);
        float dp = Math.max(8f, Math.min(1000f, cur + deltaPx / (density * zoom)));
        if (fullColumnsSelected() && c >= selMinCol() && c <= selMaxCol()) {
            for (int k = selMinCol(); k <= clampSizeEnd(false, selMinCol(), selMaxCol()); k++) {
                sheet.colWidths.put(k, dp);
            }
        } else {
            sheet.colWidths.put(c, dp);
        }
        relayout();
    }

    private void resizeRowBy(int r, float deltaPx) {
        float cur = getRowHeightDp(r);
        float dp = Math.max(6f, Math.min(800f, cur + deltaPx / (density * zoom)));
        if (fullRowsSelected() && r >= selMinRow() && r <= selMaxRow()) {
            for (int k = selMinRow(); k <= clampSizeEnd(true, selMinRow(), selMaxRow()); k++) {
                sheet.rowHeights.put(k, dp);
            }
        } else {
            sheet.rowHeights.put(r, dp);
        }
        relayout();
    }

    /** Sizes columns c0..c1 to fit their widest cell (merged cells are ignored). */
    public void autoFitColumns(int c0, int c1) {
        if (sheet == null) return;
        c0 = Math.max(0, c0);
        c1 = Math.min(sheet.colCount - 1, c1);
        if (c1 - c0 > 50000) c1 = Math.max(c0, Math.min(c1, sheet.usedMaxCol()));
        before();
        float[] best = new float[c1 - c0 + 1];
        for (Long k : sheet.snapshotKeys()) {
            int c = Sheet.colOf(k);
            if (c < c0 || c > c1) continue;
            int r = Sheet.rowOf(k);
            Cell cell = sheet.getIfPresent(r, c);
            if (cell == null || cell.isEmpty()) continue;
            int[] m = sheet.mergeAt(r, c);
            if (m != null && m[1] != m[3]) continue;
            String s = cell.displayText();
            if (s.isEmpty()) continue;
            styleText(measure, cell, 1f);
            float w = measure.measureText(s) + 2 * pad;
            if (w > best[c - c0]) best[c - c0] = w;
        }
        for (int c = c0; c <= c1; c++) {
            if (best[c - c0] == 0) {
                sheet.colWidths.remove(c);
            } else {
                sheet.colWidths.put(c, Math.max(40f, Math.min(500f, best[c - c0] / density + 6f)));
            }
        }
        relayout();
    }

    /** Sizes rows r0..r1 to fit their tallest font (rows without content return to default height). */
    public void autoFitRows(int r0, int r1) {
        if (sheet == null) return;
        r0 = Math.max(0, r0);
        r1 = Math.min(sheet.rowCount - 1, r1);
        before();
        Map<Integer, Float> maxNeed = new HashMap<>();
        for (Long k : sheet.snapshotKeys()) {
            int r = Sheet.rowOf(k);
            if (r < r0 || r > r1) continue;
            int c = Sheet.colOf(k);
            Cell cell = sheet.getIfPresent(r, c);
            if (cell == null || cell.isEmpty()) continue;
            int pt = cell.fontSize() == 0 ? 11 : cell.fontSize();
            float need = pt * 3.1f;
            int[] m = sheet.mergeAt(r, c);
            if (cell.wrap() && cell.rotation() == 0 && (m == null || m[1] == m[3])) {
                Float cwDp = sheet.colWidths.get(c);
                float wdp = cwDp != null ? cwDp : DEF_COL_DP;
                need = Math.max(need, wrappedHeightPx(cell, wdp) / density + 10f);
            } else if (cell.rotation() != 0 && cell.rotation() != 255) {
                float tw = measure.measureText(cell.displayText());
                styleText(measure, cell, 1f);
                tw = measure.measureText(cell.displayText());
                double rad = Math.toRadians(cell.rotation() <= 90 ? cell.rotation() : cell.rotation() - 90);
                need = Math.max(need, (float) (tw * Math.sin(rad) / density + pt * 3.1f * Math.cos(rad)) + 8f);
            } else if (cell.rotation() == 255) {
                need = Math.max(need, cell.displayText().length() * pt * 3.1f);
            }
            Float cur = maxNeed.get(r);
            if (cur == null || need > cur) maxNeed.put(r, need);
        }
        Set<Integer> touch = new HashSet<>(maxNeed.keySet());
        for (Integer r : sheet.rowHeights.keySet()) {
            if (r >= r0 && r <= r1) touch.add(r);
        }
        if (r1 - r0 < 50000) {
            for (int r = r0; r <= r1; r++) touch.add(r);
        }
        for (int r : touch) {
            Float nd = maxNeed.get(r);
            float need = nd == null ? DEF_ROW_DP : Math.min(400f, Math.max(DEF_ROW_DP, nd));
            if (need <= DEF_ROW_DP + 0.01f) sheet.rowHeights.remove(r);
            else sheet.rowHeights.put(r, need);
        }
        relayout();
    }

    public void autoFitSelection() {
        autoFitColumns(selMinCol(), selMaxCol());
    }

    public void autoFitSelectedRows() {
        autoFitRows(selMinRow(), selMaxRow());
    }

    public void autoFitAll() {
        if (sheet == null) return;
        autoFitColumns(0, Math.max(0, sheet.usedMaxCol()));
        autoFitRows(0, Math.max(0, sheet.usedMaxRow()));
    }

    // ---------------- hide / unhide ----------------

    /** Hides the selected rows. Returns false if the selection is too large or covers everything. */
    public boolean hideSelectedRows() {
        if (sheet == null) return false;
        before();
        for (int[] rg : selectionRanges()) {
            int end = rg[2] - rg[0] + 1 > 50000 ? Math.max(sheet.usedMaxRow(), rg[0] + 199) : rg[2];
            sheet.setRowsHidden(rg[0], Math.min(end, rg[2]), true);
        }
        relayout();
        moveSelectionToVisible();
        return true;
    }

    public boolean hideSelectedCols() {
        if (sheet == null) return false;
        before();
        for (int[] rg : selectionRanges()) {
            int end = rg[3] - rg[1] + 1 > 5000 ? Math.max(sheet.usedMaxCol(), rg[1] + 25) : rg[3];
            sheet.setColsHidden(rg[1], Math.min(end, rg[3]), true);
        }
        relayout();
        moveSelectionToVisible();
        return true;
    }

    /** Unhides hidden rows inside the selection (select the rows around them first). */
    public int unhideSelectedRows() {
        if (sheet == null) return 0;
        int n = 0;
        before();
        for (int[] rg : selectionRanges()) {
            for (Integer r : new ArrayList<>(sheet.hiddenRows)) {
                if (r >= rg[0] && r <= rg[2]) {
                    sheet.hiddenRows.remove(r);
                    n++;
                }
            }
        }
        relayout();
        return n;
    }

    public int unhideSelectedCols() {
        if (sheet == null) return 0;
        int n = 0;
        before();
        for (int[] rg : selectionRanges()) {
            for (Integer c : new ArrayList<>(sheet.hiddenCols)) {
                if (c >= rg[1] && c <= rg[3]) {
                    sheet.hiddenCols.remove(c);
                    n++;
                }
            }
        }
        relayout();
        return n;
    }

    public void unhideAll() {
        if (sheet == null) return;
        before();
        sheet.hiddenRows.clear();
        sheet.hiddenCols.clear();
        relayout();
    }

    private void moveSelectionToVisible() {
        int r = rowsL.isHidden(anchorRow) ? rowsL.nextVisible(anchorRow, 1) : anchorRow;
        if (rowsL.isHidden(r)) r = rowsL.nextVisible(anchorRow, -1);
        int c = colsL.isHidden(anchorCol) ? colsL.nextVisible(anchorCol, 1) : anchorCol;
        if (colsL.isHidden(c)) c = colsL.nextVisible(anchorCol, -1);
        selectCell(r, c);
    }

    // ---------------- merge ----------------

    /** Merges the selected range (Excel "Merge & Center" without the centring). */
    public boolean mergeSelection() {
        if (sheet == null) return false;
        int r0 = selMinRow(), c0 = selMinCol(), r1 = selMaxRow(), c1 = selMaxCol();
        if (r0 == r1 && c0 == c1) return false;
        if ((long) (r1 - r0 + 1) * (c1 - c0 + 1) > Sheet.MAX_OP_CELLS) return false;
        before();
        boolean ok = sheet.merge(r0, c0, r1, c1);
        relayout();
        snapToMerges();
        invalidate();
        notifySelection();
        return ok;
    }

    public int unmergeSelection() {
        if (sheet == null) return 0;
        before();
        int n = sheet.unmerge(selMinRow(), selMinCol(), selMaxRow(), selMaxCol());
        invalidate();
        notifyLayout();
        return n;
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

    /** All selected ranges as {r0, c0, r1, c1}; the last one is the current range. */
    public List<int[]> selectionRanges() {
        List<int[]> out = new ArrayList<>(extra);
        out.add(new int[]{selMinRow(), selMinCol(), selMaxRow(), selMaxCol()});
        return out;
    }

    public boolean isMultiRange() {
        return !extra.isEmpty();
    }

    public void setMultiSelect(boolean on) {
        multiMode = on;
        invalidate();
    }

    public boolean isMultiSelect() {
        return multiMode;
    }

    public String activeCellRawContent() {
        if (sheet == null) return "";
        Cell c = sheet.get(anchorRow, anchorCol);
        if (sheet.protection != null && c.formulaHidden() && c.isFormula()) return "";
        return c.rawContent;
    }

    /** False when the sheet is protected and the action is not among the permitted ones. */
    /** View mode: nothing can be changed (selecting, scrolling and zooming still work). */
    public boolean readOnly;

    private boolean permits(int action) {
        if (readOnly) return false;
        return sheet == null || sheet.protection == null || sheet.protection.allows(action);
    }

    /** Whether a tap may select the cell (protected sheets can forbid selecting locked or unlocked cells). */
    private boolean selectable(int row, int col) {
        if (sheet == null || sheet.protection == null) return true;
        boolean unlocked = sheet.canEdit(row, col);
        return sheet.protection.allows(unlocked ? SheetProtection.SEL_UNLOCKED : SheetProtection.SEL_LOCKED);
    }

    /** Calculates everything still waiting, for actions that read other sheets (save, print, search ...). */
    public void flushPending() {
        if (workbook == null || !FormulaEngine.hasPending(workbook)) return;
        long t0 = System.currentTimeMillis();
        engine.calculatePending(workbook, null, null);
        com.officelite.app.util.AppLog.i("sheet", "waiting formulas calculated in " + (System.currentTimeMillis() - t0) + " ms");
        invalidate();
    }

    public void commitActiveCellContent(String raw) {
        sheet.setRawContent(anchorRow, anchorCol, raw);
        traceArrows.clear();
        // only the edited cell and the formulas that depend on it are recalculated
        if (workbook != null && engine.recalculateAfterEdit(workbook, sheet, anchorRow, anchorCol)) {
            if (!sheet.floats.isEmpty()) flushPending();
            invalidate();
            scheduleGraph();
        } else {
            recalculate();
        }
    }

    public void startRangeMode() {
        rangeMode = true;
    }

    public void selectCell(int row, int col) {
        if (sheet != null && sheet.protection != null && !selectable(clamp(row, 0, sheet.rowCount - 1), clamp(col, 0, sheet.colCount - 1))) return;
        extra.clear();
        anchorRow = curRow = clamp(row, 0, sheet.rowCount - 1);
        anchorCol = curCol = clamp(col, 0, sheet.colCount - 1);
        snapToMerges();
        ensureVisible(anchorRow, anchorCol);
        invalidate();
        notifySelection();
    }

    /** Moves the active cell, skipping hidden rows / columns. */
    public void moveSelection(int dRow, int dCol) {
        int r = anchorRow, c = anchorCol;
        if (dRow != 0) r = rowsL.nextVisible(anchorRow, dRow > 0 ? 1 : -1);
        if (dCol != 0) c = colsL.nextVisible(anchorCol, dCol > 0 ? 1 : -1);
        selectCell(r, c);
    }

    private boolean blank(int r, int c) {
        Cell cell = sheet.getIfPresent(r, c);
        return cell == null || cell.isEmpty();
    }

    /** Keyboard navigation: arrows (extend = Shift, jump = Ctrl to the edge of the data). */
    public void keyMove(int dRow, int dCol, boolean extend, boolean jump) {
        if (sheet == null) return;
        int r = extend ? curRow : anchorRow, c = extend ? curCol : anchorCol;
        if (jump) {
            int nr = r, nc = c;
            boolean startBlank = blank(r, c);
            boolean nextBlank = true;
            int tr = r + dRow, tc = c + dCol;
            if (tr >= 0 && tr < sheet.rowCount && tc >= 0 && tc < sheet.colCount) nextBlank = blank(tr, tc);
            boolean seek = startBlank || nextBlank; // look for the next filled cell, else run to the end of the block
            while (true) {
                int rr = nr + dRow, cc = nc + dCol;
                if (rr < 0 || rr >= sheet.rowCount || cc < 0 || cc >= sheet.colCount) break;
                boolean b = blank(rr, cc);
                if (seek) {
                    nr = rr;
                    nc = cc;
                    if (!b) break;
                } else {
                    if (b) break;
                    nr = rr;
                    nc = cc;
                }
            }
            r = nr;
            c = nc;
        } else {
            if (dRow != 0) r = rowsL.nextVisible(r, dRow > 0 ? 1 : -1);
            if (dCol != 0) c = colsL.nextVisible(c, dCol > 0 ? 1 : -1);
        }
        r = clamp(r, 0, sheet.rowCount - 1);
        c = clamp(c, 0, sheet.colCount - 1);
        if (extend) {
            curRow = r;
            curCol = c;
            snapToMerges();
            ensureVisible(curRow, curCol);
            invalidate();
            notifySelection();
        } else {
            selectCell(r, c);
        }
    }

    public void selectEnd() {
        if (sheet != null) selectCell(sheet.usedMaxRow(), sheet.usedMaxCol());
    }

    /** Selects the whole row / column of the active cell (Shift+Space / Ctrl+Space). */
    public void selectLine(boolean row) {
        if (sheet == null) return;
        if (row) selectRange(getActiveRow(), 0, getActiveRow(), sheet.colCount - 1, false);
        else selectRange(0, getActiveCol(), sheet.rowCount - 1, getActiveCol(), false);
    }

    /** Scrolls one screen up / down. */
    public void page(int dir) {
        if (sheet == null) return;
        int rows = Math.max(1, (int) ((getHeight() - headerH) / Math.max(1, rowsL.size(Math.max(0, getActiveRow())))) - 1);
        int r = clamp(getActiveRow() + dir * rows, 0, sheet.rowCount - 1);
        selectCell(r, getActiveCol());
    }

    /** Selects a range and scrolls so its top-left cell is visible (centred when far away). */
    public void selectRange(int r0, int c0, int r1, int c1, boolean center) {
        if (sheet == null) return;
        extra.clear();
        anchorRow = clamp(Math.min(r0, r1), 0, sheet.rowCount - 1);
        anchorCol = clamp(Math.min(c0, c1), 0, sheet.colCount - 1);
        curRow = clamp(Math.max(r0, r1), 0, sheet.rowCount - 1);
        curCol = clamp(Math.max(c0, c1), 0, sheet.colCount - 1);
        snapToMerges();
        if (center) scrollToCenter(anchorRow, anchorCol);
        else ensureVisible(anchorRow, anchorCol);
        invalidate();
        notifySelection();
    }

    public void selectAll() {
        extra.clear();
        anchorRow = 0;
        anchorCol = 0;
        curRow = sheet.rowCount - 1;
        curCol = sheet.colCount - 1;
        invalidate();
        notifySelection();
    }

    private void snapToMerges() {
        if (sheet == null || sheet.merges.isEmpty()) return;
        int r0 = selMinRow(), r1 = selMaxRow(), c0 = selMinCol(), c1 = selMaxCol();
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int[] m : sheet.merges) {
                if (m[0] <= r1 && m[2] >= r0 && m[1] <= c1 && m[3] >= c0) {
                    if (m[0] < r0) {
                        r0 = m[0];
                        changed = true;
                    }
                    if (m[2] > r1) {
                        r1 = m[2];
                        changed = true;
                    }
                    if (m[1] < c0) {
                        c0 = m[1];
                        changed = true;
                    }
                    if (m[3] > c1) {
                        c1 = m[3];
                        changed = true;
                    }
                }
            }
        }
        anchorRow = r0;
        anchorCol = c0;
        curRow = r1;
        curCol = c1;
    }

    private void notifySelection() {
        if (curRow != lastNotifyRow || curCol != lastNotifyCol) {
            lastNotifyRow = curRow;
            lastNotifyCol = curCol;
            if (!dragSelecting && dragHandle == 0) haptic(HapticFeedbackConstants.KEYBOARD_TAP);
        }
        if (selMinRow() == selMaxRow() && selMinCol() == selMaxCol() && !dragSelecting && dragHandle == 0) {
            toolbarOn = false;
            handlesOn = false;
        }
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
        return (int) Math.max(0, Math.min(Integer.MAX_VALUE - 1, colsL.total() - (getWidth() - headerW)));
    }

    private int maxOffY() {
        return (int) Math.max(0, Math.min(Integer.MAX_VALUE - 1, rowsL.total() - (getHeight() - headerH)));
    }

    private void clampScroll() {
        if (sheet == null) return;
        offX = Math.max(0, Math.min(offX, maxOffX()));
        offY = Math.max(0, Math.min(offY, maxOffY()));
        offXTop = Math.max(0, Math.min(offXTop, maxOffX()));
        offYLeft = Math.max(0, Math.min(offYLeft, maxOffY()));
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
        } else if (snapScroll && !touching && !snapDone && sheet != null) {
            snapDone = true;
            double pw = paneW(), ph = paneH();
            int c = Math.max(paneCols(), colsL.indexAt(offX + pw)), r = Math.max(paneRows(), rowsL.indexAt(offY + ph));
            double cs = colsL.start(c) - pw, rs = rowsL.start(r) - ph;
            if (offX + pw - colsL.start(c) > colsL.size(c) / 2) cs = colsL.start(c + 1) - pw;
            if (offY + ph - rowsL.start(r) > rowsL.size(r) / 2) rs = rowsL.start(r + 1) - ph;
            cs = Math.max(0, Math.min(cs, maxOffX()));
            rs = Math.max(0, Math.min(rs, maxOffY()));
            if (Math.abs(cs - offX) > 0.5 || Math.abs(rs - offY) > 0.5) {
                scroller.startScroll((int) offX, (int) offY, (int) Math.round(cs - offX), (int) Math.round(rs - offY), 140);
                postInvalidateOnAnimation();
            }
        }
    }

    private void ensureVisible(int row, int col) {
        double viewW = getWidth() - headerW, viewH = getHeight() - headerH;
        if (viewW <= 0 || viewH <= 0) return;
        double left = colsL.start(col), right = colsL.start(col + 1);
        double pw = paneW(), ph = paneH();
        boolean inTop = row < paneRows(), inLeft = col < paneCols();
        if (!inLeft) {
            double off = xOff(inTop);
            if (left < off + pw) off = left - pw;
            else if (right > off + viewW) off = Math.min(left - pw, right - viewW);
            if (inTop && isSplit() && sheet.splitRows > 0) offXTop = off;
            else offX = off;
        }
        double top = rowsL.start(row), bottom = rowsL.start(row + 1);
        if (!inTop) {
            double off = yOff(inLeft);
            if (top < off + ph) off = top - ph;
            else if (bottom > off + viewH) off = Math.min(top - ph, bottom - viewH);
            if (inLeft && isSplit() && sheet.splitCols > 0) offYLeft = off;
            else offY = off;
        }
        clampScroll();
    }

    private void scrollToCenter(int row, int col) {
        double viewW = getWidth() - headerW, viewH = getHeight() - headerH;
        if (viewW <= 0 || viewH <= 0) return;
        double pw = paneW(), ph = paneH();
        if (col >= paneCols()) offX = colsL.start(col) - pw - (viewW - pw - colsL.size(col)) / 2;
        if (row >= paneRows()) offY = rowsL.start(row) - ph - (viewH - ph - rowsL.size(row)) / 2;
        clampScroll();
    }

    // ---------------- touch ----------------

    private boolean inTopPane(float y) {
        return paneRows() > 0 && y >= headerH && y < headerH + paneH();
    }

    private boolean inLeftPane(float x) {
        return paneCols() > 0 && x >= headerW && x < headerW + paneW();
    }

    private int colAt(float x) {
        if (inLeftPane(x)) return clamp(colsL.indexAt(x - headerW), 0, paneCols() - 1);
        return clamp(colsL.indexAt(x - headerW + xOff(inTopPane(hitY))), Math.min(paneCols(), sheet.colCount - 1), sheet.colCount - 1);
    }

    private int rowAt(float y) {
        if (inTopPane(y)) return clamp(rowsL.indexAt(y - headerH), 0, paneRows() - 1);
        return clamp(rowsL.indexAt(y - headerH + yOff(inLeftPane(hitX))), Math.min(paneRows(), sheet.rowCount - 1), sheet.rowCount - 1);
    }

    /** Starts a new selection: keeps the old one as an extra range in multi-select mode. */
    private void beginNewSelection() {
        if (multiMode) extra.add(new int[]{selMinRow(), selMinCol(), selMaxRow(), selMaxCol()});
        else extra.clear();
    }

    /** True when (x, y) is on the drop-down arrow of the active cell (list validation). The arrow sits on the fill handle, so it wins there. */
    private boolean hitValidationArrow(float x, float y) {
        if (sheet == null || selMinRow() != selMaxRow() || selMinCol() != selMaxCol()) return false;
        DataValidation v = sheet.validationAt(anchorRow, anchorCol);
        if (v == null || v.type != DataValidation.T_LIST || !v.dropdown) return false;
        float right = X(anchorCol + 1), bottom = Y(anchorRow + 1);
        float size = arrowSize(right - X(anchorCol), bottom - Y(anchorRow));
        float slop = 10 * density;
        return x > headerW && y > headerH && x > right - size - slop && x < right + slop && y > bottom - size - slop && y < bottom + slop;
    }

    private float arrowBox() {
        return 18 * density;
    }

    /** Size of a drop-down button inside a cell: follows the zoom, never bigger than the cell. */
    private float arrowSize(float cellW, float cellH) {
        float s = arrowBox() * Math.max(0.45f, Math.min(1.3f, zoom));
        return Math.max(4 * density, Math.min(s, Math.min(cellW * 0.6f, cellH * 0.9f)));
    }

    /** The list cell whose drop-down button is under (x, y), as {row, col}, or null. */
    private int[] arrowCellAt(float x, float y) {
        if (x <= headerW || y <= headerH) return null;
        int r = rowAt(y), c = colAt(x);
        DataValidation v = sheet.validationAt(r, c);
        if (v == null || v.type != DataValidation.T_LIST || !v.dropdown) return null;
        float right = X(c + 1), bottom = Y(r + 1);
        float size = arrowSize(right - X(c), bottom - Y(r));
        float slop = 6 * density;
        if (x > right - size - slop && x < right + 1 && y > bottom - size - slop && y < bottom + 1) return new int[]{r, c};
        return null;
    }

    /** Taps on filter buttons, the validation arrow and outline +/- buttons. Returns true if one was hit. */
    private boolean handleOverlayTap(float x, float y) {
        if (rowOutW > 0 && x < rowOutW && y > headerH) {
            int r = rowAt(y);
            if (Outline.isSummary(sheet, true, r)) {
                before();
                Outline.toggle(sheet, true, r);
                relayout();
                return true;
            }
        }
        if (colOutH > 0 && y < colOutH && x > headerW) {
            int c = colAt(x);
            if (Outline.isSummary(sheet, false, c)) {
                before();
                Outline.toggle(sheet, false, c);
                relayout();
                return true;
            }
        }
        if (x <= headerW || y <= headerH) return false;
        if (hitValidationArrow(x, y)) {
            if (listener != null) listener.onValidationArrow(anchorRow, anchorCol);
            return true;
        }
        int[] ac = arrowCellAt(x, y);
        if (ac != null) {
            selectCell(ac[0], ac[1]);
            if (listener != null) listener.onValidationArrow(ac[0], ac[1]);
            return true;
        }
        int r = rowAt(y), c = colAt(x);
        DataFilter f = sheet.filter;
        if (f != null && r == f.range[0] && c >= f.range[1] && c <= f.range[3]) {
            float right = X(c + 1), bottom = Y(r + 1);
            float box = Math.min(arrowBox(), (right - X(c)) * 0.6f) + 6 * density;
            if (x > right - box && y > bottom - box - 4 * density) {
                if (listener != null) listener.onFilterButton(c);
                return true;
            }
        }
        return false;
    }

    public void setInvalidCircles(List<int[]> cells) {
        circles = cells == null ? new ArrayList<int[]>() : new ArrayList<>(cells);
        invalidate();
    }

    public boolean hasInvalidCircles() {
        return !circles.isEmpty();
    }

    private void drawArrowButton(Canvas canvas, float right, float bottom, float size, boolean active) {
        float l = right - size - 1.5f * density, t = bottom - size - 1.5f * density, r = right - 1.5f * density, b = bottom - 1.5f * density;
        ovl.setStyle(Paint.Style.FILL);
        ovl.setColor(active ? Color.rgb(210, 227, 252) : Color.WHITE);
        canvas.drawRect(l, t, r, b, ovl);
        ovl.setStyle(Paint.Style.STROKE);
        ovl.setStrokeWidth(Math.max(1f, density));
        ovl.setColor(active ? Color.rgb(26, 115, 232) : Color.rgb(154, 160, 166));
        canvas.drawRect(l, t, r, b, ovl);
        float cx = (l + r) / 2f, cy = (t + b) / 2f, a = size * 0.22f;
        ovlPath.reset();
        ovlPath.moveTo(cx - a, cy - a * 0.5f);
        ovlPath.lineTo(cx + a, cy - a * 0.5f);
        ovlPath.lineTo(cx, cy + a * 0.8f);
        ovlPath.close();
        ovl.setStyle(Paint.Style.FILL);
        ovl.setColor(active ? Color.rgb(26, 115, 232) : Color.rgb(95, 99, 104));
        canvas.drawPath(ovlPath, ovl);
    }

    /** Filter buttons, the list arrow of the active cell and the "circle invalid data" ovals. */
    private final Paint sparkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF sparkRect = new RectF();

    /** Sparklines drawn inside their cells. */
    private void drawSparklines(Canvas canvas, int firstCol, int lastCol, int firstRow, int lastRow) {
        for (Sparkline sp : sheet.sparklines) {
            int r0 = Math.max(firstRow, sp.loc[0]), r1 = Math.min(lastRow, sp.loc[2]);
            int c0 = Math.max(firstCol, sp.loc[1]), c1 = Math.min(lastCol, sp.loc[3]);
            if (r0 > r1 || c0 > c1) continue;
            double[] gr = sp.sameScale ? sp.groupRange(workbook, sheet) : null;
            for (int r = r0; r <= r1; r++) {
                if (rowsL.isHidden(r)) continue;
                for (int c = c0; c <= c1; c++) {
                    double[] v = sp.values(workbook, sheet, r, c);
                    if (v == null) continue;
                    sparkRect.set(X(c), Y(r), X(c + 1), Y(r + 1));
                    if (sparkRect.width() < 8 * density || sparkRect.height() < 8 * density) continue;
                    ChartPainter.drawSparkline(canvas, sparkRect, v, sp, gr == null ? Double.NaN : gr[0], gr == null ? Double.NaN : gr[1], density * zoom, sparkPaint);
                }
            }
        }
    }

    private void drawDataOverlays(Canvas canvas, int firstCol, int lastCol, int firstRow, int lastRow) {
        if (!sheet.sparklines.isEmpty()) drawSparklines(canvas, firstCol, lastCol, firstRow, lastRow);
        DataFilter f = sheet.filter;
        if (f != null && f.range[0] >= firstRow && f.range[0] <= lastRow && !rowsL.isHidden(f.range[0])) {
            float bottom = Y(f.range[0] + 1);
            for (int c = Math.max(firstCol, f.range[1]); c <= Math.min(lastCol, f.range[3]); c++) {
                float right = X(c + 1), left = X(c);
                if (right - left < 14 * density) continue;
                float size = Math.min(arrowBox(), (right - left) * 0.6f);
                drawArrowButton(canvas, right, bottom, size, f.cols.containsKey(c));
            }
        }
        // every drop-down cell shows its arrow (not only the selected one)
        int budget = 3000;
        for (DataValidation v : sheet.validations) {
            if (v.type != DataValidation.T_LIST || !v.dropdown) continue;
            for (int[] rg : v.ranges) {
                int r0 = Math.max(rg[0], firstRow), r1 = Math.min(rg[2], lastRow), c0 = Math.max(rg[1], firstCol), c1 = Math.min(rg[3], lastCol);
                for (int r = r0; r <= r1 && budget > 0; r++) {
                    if (rowsL.isHidden(r)) continue;
                    float top = Y(r), bottom = Y(r + 1);
                    if (bottom - top < 4 * density) continue;
                    for (int c = c0; c <= c1 && budget > 0; c++) {
                        if (colsL.isHidden(c) || sheet.validationAt(r, c) != v) continue;
                        float left = X(c), right = X(c + 1);
                        if (right - left < 4 * density) continue;
                        budget--;
                        drawArrowButton(canvas, right, bottom, arrowSize(right - left, bottom - top), false);
                    }
                }
            }
        }
        if (!circles.isEmpty()) {
            ovl.setStyle(Paint.Style.STROKE);
            ovl.setStrokeWidth(2f * density);
            ovl.setColor(Color.rgb(217, 48, 37));
            for (int[] p : circles) {
                if (p[0] < firstRow || p[0] > lastRow || p[1] < firstCol || p[1] > lastCol) continue;
                float l = X(p[1]), t = Y(p[0]), r = X(p[1] + 1), b = Y(p[0] + 1);
                if (r <= l || b <= t) continue;
                canvas.drawOval(new RectF(l - 2 * density, t - 2 * density, r + 2 * density, b + 2 * density), ovl);
            }
        }
    }

    /** The +/- group buttons and bracket lines in the margin of the row and column headers. */
    private void drawOutlineGutters(Canvas canvas, int w, int h) {
        float step = 5 * density, box = 9 * density;
        ovl.setStrokeWidth(Math.max(1f, density));
        if (rowOutW > 0) {
            canvas.save();
            canvas.clipRect(0, headerH, rowOutW, h);
            for (int[] run : Outline.runs(sheet, true)) {
                float x = (Math.min(run[0], 4) - 0.5f) * step + 3 * density;
                float t = clampPx(Y(run[1])), b = clampPx(Y(Math.min(run[2] + 1, sheet.rowCount)));
                ovl.setColor(Color.rgb(95, 99, 104));
                ovl.setStyle(Paint.Style.STROKE);
                if (b > t) {
                    canvas.drawLine(x, t, x, b, ovl);
                    boolean below = sheet.summaryBelow;
                    canvas.drawLine(x, below ? b : t, x + 3 * density, below ? b : t, ovl);
                }
                int sm = run[3];
                if (sm < 0 || sm >= sheet.rowCount || rowsL.isHidden(sm)) continue;
                float top = Y(sm), hh = Y(sm + 1) - top;
                if (top + hh < headerH || top > h || hh <= 0) continue;
                float cy = top + hh / 2f, bx = Math.min(box, hh - 2);
                drawToggle(canvas, x, cy, bx, Outline.isCollapsed(sheet, true, run));
            }
            canvas.restore();
        }
        if (colOutH > 0) {
            canvas.save();
            canvas.clipRect(headerW, 0, w, colOutH);
            for (int[] run : Outline.runs(sheet, false)) {
                float y = (Math.min(run[0], 4) - 0.5f) * step + 3 * density;
                float l = clampPx(X(run[1])), r = clampPx(X(Math.min(run[2] + 1, sheet.colCount)));
                ovl.setColor(Color.rgb(95, 99, 104));
                ovl.setStyle(Paint.Style.STROKE);
                if (r > l) {
                    canvas.drawLine(l, y, r, y, ovl);
                    boolean right = sheet.summaryRight;
                    canvas.drawLine(right ? r : l, y, right ? r : l, y + 3 * density, ovl);
                }
                int sm = run[3];
                if (sm < 0 || sm >= sheet.colCount || colsL.isHidden(sm)) continue;
                float left = X(sm), ww = X(sm + 1) - left;
                if (left + ww < headerW || left > w || ww <= 0) continue;
                drawToggle(canvas, left + ww / 2f, y, Math.min(box, ww - 2), Outline.isCollapsed(sheet, false, run));
            }
            canvas.restore();
        }
    }

    private void drawToggle(Canvas canvas, float cx, float cy, float size, boolean collapsed) {
        float a = size / 2f;
        ovl.setStyle(Paint.Style.FILL);
        ovl.setColor(Color.WHITE);
        canvas.drawRect(cx - a, cy - a, cx + a, cy + a, ovl);
        ovl.setStyle(Paint.Style.STROKE);
        ovl.setColor(Color.rgb(95, 99, 104));
        canvas.drawRect(cx - a, cy - a, cx + a, cy + a, ovl);
        canvas.drawLine(cx - a * 0.55f, cy, cx + a * 0.55f, cy, ovl);
        if (collapsed) canvas.drawLine(cx, cy - a * 0.55f, cx, cy + a * 0.55f, ovl);
    }

    private void handleTap(float x, float y) {
        if (sheet == null) return;
        if (floatLayer != null && floatLayer.any() && x > headerW && y > headerH && floatLayer.tap(x, y)) {
            invalidate();
            return;
        }
        if (handleOverlayTap(x, y)) return;
        boolean inColHeader = y < headerH, inRowHeader = x < headerW;
        if (inColHeader && inRowHeader) {
            selectAll();
        } else if (inColHeader) {
            int c = colAt(x);
            if (!headerDragStarted) beginNewSelection();
            anchorRow = 0;
            curRow = sheet.rowCount - 1;
            anchorCol = curCol = c;
            snapToMerges();
            invalidate();
            notifySelection();
        } else if (inRowHeader) {
            int r = rowAt(y);
            if (!headerDragStarted) beginNewSelection();
            anchorCol = 0;
            curCol = sheet.colCount - 1;
            anchorRow = curRow = r;
            snapToMerges();
            invalidate();
            notifySelection();
        } else {
            int r = rowAt(y), c = colAt(x);
            if (rangeMode) {
                curRow = r;
                curCol = c;
                rangeMode = false;
                snapToMerges();
                invalidate();
                notifySelection();
            } else if (multiMode) {
                beginNewSelection();
                anchorRow = curRow = r;
                anchorCol = curCol = c;
                snapToMerges();
                invalidate();
                notifySelection();
            } else {
                selectCell(r, c);
            }
        }
    }

    private boolean headerDragStarted;

    private void beginHeaderDrag() {
        if (!headerDragStarted) {
            headerDragStarted = true;
            beginNewSelection();
        }
    }

    private final Runnable quickPress = new Runnable() {
        @Override
        public void run() {
            if (sheet == null || dragSelecting || multiTouch || scaleDetector.isInProgress()) return;
            if (resizingCol >= 0 || resizingRow >= 0) return;
            if (floatLayer != null && floatLayer.any()) return;
            startDragSelect(downX, downY);
            pressRow = curRow;
            pressCol = curCol;
            pressX = downX;
            pressY = downY;
        }
    };

    private void startDragSelect(float x, float y) {
        if (sheet == null || x < headerW || y < headerH) return;
        beginNewSelection();
        anchorRow = curRow = rowAt(y);
        anchorCol = curCol = colAt(x);
        dragSelecting = true;
        haptic(HapticFeedbackConstants.LONG_PRESS);
        invalidate();
        notifySelection();
    }

    private void autoScrollNear(float x, float y) {
        float edge = 40 * density, step = 18 * density;
        if (x > getWidth() - edge) offX += step;
        else if (x < headerW + edge) offX -= step;
        if (y > getHeight() - edge) offY += step;
        else if (y < headerH + edge) offY -= step;
        clampScroll();
    }

    private void extendTo(float x, float y) {
        autoScrollNear(x, y);
        curRow = rowAt(Math.max(y, headerH));
        curCol = colAt(Math.max(x, headerW));
        snapToMerges();
        invalidate();
    }

    // ---- range handles and floating toolbar ----

    private boolean handlesOn() {
        return sheet != null && handlesOn && extra.isEmpty() && !rangeMode && !fillDragging;
    }

    private float[] handlePos(boolean br) {
        float off = 16 * density;
        float x = br ? X(selMaxCol() + 1) + off : X(selMinCol()) - off;
        float y = br ? Y(selMaxRow() + 1) + off : Y(selMinRow()) - off;
        return new float[]{x, y};
    }

    private boolean hitRangeHandle(float x, float y) {
        float rad = 20 * density;
        float[] b = handlePos(true), tl = handlePos(false);
        if (Math.hypot(x - b[0], y - b[1]) < rad) {
            dragHandle = 2;
            int r0 = selMinRow(), c0 = selMinCol(), r1 = selMaxRow(), c1 = selMaxCol();
            anchorRow = r0;
            anchorCol = c0;
            curRow = r1;
            curCol = c1;
            return true;
        }
        if (Math.hypot(x - tl[0], y - tl[1]) < rad) {
            dragHandle = 1;
            int r0 = selMinRow(), c0 = selMinCol(), r1 = selMaxRow(), c1 = selMaxCol();
            anchorRow = r1;
            anchorCol = c1;
            curRow = r0;
            curCol = c0;
            return true;
        }
        return false;
    }

    private int toolbarHit(float x, float y) {
        for (int i = 0; i < tbRects.length; i++) if (tbRects[i] != null && tbRects[i].contains(x, y)) return i;
        return -1;
    }

    private void drawHandles(Canvas canvas) {
        for (int k = 0; k < 2; k++) {
            float[] p = handlePos(k == 1);
            if (p[0] < headerW - 20 * density || p[1] < headerH - 20 * density || p[0] > getWidth() + 20 * density || p[1] > getHeight() + 20 * density) continue;
            fill.setColor(Color.WHITE);
            canvas.drawCircle(p[0], p[1], 11 * density, fill);
            fill.setColor(Color.rgb(26, 115, 232));
            canvas.drawCircle(p[0], p[1], 8.5f * density, fill);
        }
    }

    private void drawToolbar(Canvas canvas) {
        for (int i = 0; i < tbRects.length; i++) tbRects[i] = null;
        int nrows = (TB_LABELS.length + TB_COLS - 1) / TB_COLS;
        float bw = 62 * density, bh = 40 * density, total = bw * TB_COLS, totalH = bh * nrows;
        float selL = Math.max(headerW, X(selMinCol())), selR = Math.min(getWidth(), X(selMaxCol() + 1));
        float selT = Y(selMinRow()), selB = Y(selMaxRow() + 1);
        if (selB < headerH || selT > getHeight() || selR <= selL) return;
        float left = Math.max(4 * density, Math.min(getWidth() - total - 4 * density, (selL + selR) / 2f - total / 2f));
        float top = selT - totalH - 22 * density;
        if (top < headerH + 2 * density) top = Math.min(getHeight() - totalH - 4 * density, selB + 30 * density);
        fill.setColor(Color.argb(60, 0, 0, 0));
        canvas.drawRoundRect(new RectF(left + 2 * density, top + 3 * density, left + total + 2 * density, top + totalH + 3 * density), 10 * density, 10 * density, fill);
        fill.setColor(Color.rgb(32, 33, 36));
        canvas.drawRoundRect(new RectF(left, top, left + total, top + totalH), 10 * density, 10 * density, fill);
        text.setTextSize(13 * density);
        text.setFakeBoldText(false);
        text.setUnderlineText(false);
        text.setColor(Color.WHITE);
        for (int i = 0; i < TB_LABELS.length; i++) {
            float x = left + (i % TB_COLS) * bw, y = top + (i / TB_COLS) * bh;
            tbRects[i] = new RectF(x, y, x + bw, y + bh);
            boolean armed = i == TB_PAINTER && painterArmed;
            if (i == toolbarDown || armed) {
                fill.setColor(armed ? Color.argb(160, 26, 115, 232) : Color.argb(90, 255, 255, 255));
                canvas.drawRoundRect(tbRects[i], 10 * density, 10 * density, fill);
            }
            String lb = armed ? "Paint" : TB_LABELS[i];
            canvas.drawText(lb, x + bw / 2f - text.measureText(lb) / 2f, y + bh / 2f + 5 * density, text);
        }
    }

    /** Shows the floating toolbar for the current selection (used while the Format Painter waits for a target). */
    public void showSelectionToolbar() {
        if (sheet == null || readOnly) return;
        toolbarOn = true;
        invalidate();
    }

    /** Hides the floating toolbar and the range handles. */
    public void hideSelectionTools() {
        toolbarOn = false;
        handlesOn = false;
        invalidate();
    }

    // ---- fill handle ----

    private boolean handleVisible() {
        return sheet != null && !readOnly && extra.isEmpty() && !rangeMode
                && selMaxRow() < sheet.rowCount - 1 && selMaxCol() < sheet.colCount - 1;
    }

    private boolean hitFillHandle(float x, float y) {
        if (!handleVisible()) return false;
        float hx = X(selMaxCol() + 1), hy = Y(selMaxRow() + 1);
        float slop = 22 * density;
        return Math.abs(x - hx) < slop && Math.abs(y - hy) < slop && x > headerW && y > headerH;
    }

    private void updateFillTarget(float x, float y) {
        autoScrollNear(x, y);
        float bottom = Y(selMaxRow() + 1), top = Y(selMinRow());
        float right = X(selMaxCol() + 1), left = X(selMinCol());
        float dDown = y - bottom, dUp = top - y, dRight = x - right, dLeft = left - x;
        float best = Math.max(Math.max(dDown, dUp), Math.max(dRight, dLeft));
        fillDir = -1;
        fillCount = 0;
        if (best < 6 * density) return;
        int r = rowAt(Math.max(y, headerH)), c = colAt(Math.max(x, headerW));
        if (best == dDown) {
            fillDir = FillSeries.DOWN;
            fillCount = r - selMaxRow();
        } else if (best == dUp) {
            fillDir = FillSeries.UP;
            fillCount = selMinRow() - r;
        } else if (best == dRight) {
            fillDir = FillSeries.RIGHT;
            fillCount = c - selMaxCol();
        } else {
            fillDir = FillSeries.LEFT;
            fillCount = selMinCol() - c;
        }
        if (fillCount <= 0) {
            fillDir = -1;
            fillCount = 0;
        }
    }

    private void finishFill() {
        fillDragging = false;
        int dir = fillDir, count = fillCount;
        fillDir = -1;
        fillCount = 0;
        invalidate();
        if (fillMoved && dir >= 0 && count > 0 && listener != null) {
            listener.onFillRequested(selMinRow(), selMinCol(), selMaxRow(), selMaxCol(), dir, count);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        int a = ev.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            touching = true;
            headerDragStarted = false;
        } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            uiHandler.removeCallbacks(quickPress);
            touching = false;
            snapDone = false;
            postInvalidateOnAnimation();
        }
        if (ev.getPointerCount() > 0) {
            hitX = ev.getX();
            hitY = ev.getY();
        }
        if (sheet != null && a == MotionEvent.ACTION_DOWN && !hitValidationArrow(ev.getX(), ev.getY()) && hitFillHandle(ev.getX(), ev.getY())) {
            fillDragging = true;
            fillMoved = false;
            fillDir = -1;
            fillCount = 0;
            downX = ev.getX();
            downY = ev.getY();
            scroller.forceFinished(true);
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            return true;
        }
        if (fillDragging) {
            if (a == MotionEvent.ACTION_MOVE) {
                if (!fillMoved && Math.hypot(ev.getX() - downX, ev.getY() - downY) > 8 * density) fillMoved = true;
                if (fillMoved) {
                    updateFillTarget(ev.getX(), ev.getY());
                    invalidate();
                }
                return true;
            }
            if (a == MotionEvent.ACTION_UP) {
                finishFill();
                return true;
            }
            if (a == MotionEvent.ACTION_CANCEL) {
                fillMoved = false;
                finishFill();
                return true;
            }
            return true;
        }
        if (floatLayer != null && floatLayer.any() && permits(SheetProtection.OBJECTS) && ev.getPointerCount() == 1 && floatLayer.touch(ev)) {
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            return true;
        }
        if (a == MotionEvent.ACTION_DOWN) {
            touching = true;
            snapDone = false;
            lastPointers = 1;
            if (sheet != null && toolbarOn) {
                toolbarDown = toolbarHit(ev.getX(), ev.getY());
                if (toolbarDown >= 0) return true;
                toolbarOn = false;
                invalidate();
            }
            if (sheet != null && handlesOn() && hitRangeHandle(ev.getX(), ev.getY())) {
                haptic(HapticFeedbackConstants.VIRTUAL_KEY);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            }
        } else if (toolbarDown >= 0) {
            if (a == MotionEvent.ACTION_UP) {
                int hit = toolbarHit(ev.getX(), ev.getY());
                int act = toolbarDown;
                toolbarDown = -1;
                if (hit == act) {
                    haptic(HapticFeedbackConstants.KEYBOARD_TAP);
                    toolbarOn = act == TB_MORE;
                    if (listener != null) listener.onToolbarAction(act);
                    invalidate();
                }
            } else if (a == MotionEvent.ACTION_CANCEL) {
                toolbarDown = -1;
            }
            return true;
        } else if (dragHandle != 0) {
            if (a == MotionEvent.ACTION_MOVE) {
                float off = 16 * density;
                extendTo(dragHandle == 2 ? ev.getX() - off : ev.getX() + off, dragHandle == 2 ? ev.getY() - off : ev.getY() + off);
                return true;
            }
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                dragHandle = 0;
                toolbarOn = true;
                notifySelection();
                invalidate();
                return true;
            }
            return true;
        }
        // two fingers: fast scroll (pinch is handled by the scale detector), three fingers: swipe between sheets
        int pc = ev.getPointerCount();
        if (pc >= 2 && !scaleDetector.isInProgress() && sheet != null && (a == MotionEvent.ACTION_MOVE || a == MotionEvent.ACTION_POINTER_DOWN)) {
            float mx = 0, my = 0;
            for (int i = 0; i < pc; i++) {
                mx += ev.getX(i);
                my += ev.getY(i);
            }
            mx /= pc;
            my /= pc;
            if (pc != lastPointers || a == MotionEvent.ACTION_POINTER_DOWN) {
                midX = mx;
                midY = my;
                swipeX = 0;
                lastPointers = pc;
            } else if (pc == 2) {
                offX -= (mx - midX) * 4;
                offY -= (my - midY) * 4;
                clampScroll();
                toolbarOn = false;
                invalidate();
            } else if (pc == 3) {
                swipeX += mx - midX;
            }
            midX = mx;
            midY = my;
        }
        if (pc == 3 && a == MotionEvent.ACTION_POINTER_UP || (lastPointers == 3 && a == MotionEvent.ACTION_UP)) {
            if (Math.abs(swipeX) > 100 * density && listener != null) {
                haptic(HapticFeedbackConstants.VIRTUAL_KEY);
                listener.onSheetSwipe(swipeX < 0 ? 1 : -1);
            }
            swipeX = 0;
            lastPointers = 0;
        }
        scaleDetector.onTouchEvent(ev);
        // Once a second finger has touched, this gesture is never a tap or a selection: the tap detector is
        // cancelled so lifting a finger cannot open the editor, and the finger that stays down pans the sheet.
        if (a == MotionEvent.ACTION_POINTER_DOWN && !multiTouch) {
            multiTouch = true;
            MotionEvent c = MotionEvent.obtain(ev);
            c.setAction(MotionEvent.ACTION_CANCEL);
            detector.onTouchEvent(c);
            c.recycle();
            dragSelecting = false;
            resizingCol = resizingRow = -1;
        }
        if (multiTouch) {
            if (a == MotionEvent.ACTION_POINTER_UP && pc == 2) {
                int rem = ev.getActionIndex() == 0 ? 1 : 0;
                panLX = ev.getX(rem);
                panLY = ev.getY(rem);
            } else if (a == MotionEvent.ACTION_MOVE && pc == 1) {
                offX -= ev.getX() - panLX;
                offY -= ev.getY() - panLY;
                panLX = ev.getX();
                panLY = ev.getY();
                clampScroll();
                toolbarOn = false;
                invalidate();
            }
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                multiTouch = false;
                resizingCol = resizingRow = -1;
            }
            return true;
        }
        if (scaleDetector.isInProgress() || ev.getPointerCount() > 1) return true;
        if (dragSelecting) {
            if (a == MotionEvent.ACTION_MOVE) {
                extendTo(ev.getX(), ev.getY());
                return true;
            }
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                dragSelecting = false;
                notifySelection();
                boolean still = curRow == pressRow && curCol == pressCol && Math.hypot(ev.getX() - pressX, ev.getY() - pressY) < 12 * density;
                if (a == MotionEvent.ACTION_UP) {
                    if (still && listener != null) listener.onContextMenu(ev.getX(), ev.getY());
                    else toolbarOn = true;
                    handlesOn = true;
                }
                invalidate();
                return true;
            }
        }
        boolean handled = detector.onTouchEvent(ev) || super.onTouchEvent(ev);
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            resizingCol = -1;
            resizingRow = -1;
        }
        return handled;
    }

    // ---------------- drawing ----------------

    private void styleText(Paint p, Cell cell, float scale) {
        float ratio = cell.fontSize() == 0 ? 1f : cell.fontSize() / 11f;
        p.setTextSize(textPx * ratio * scale);
        p.setTypeface(FontMap.get(cell.fontName(), cell.bold(), cell.italic()));
        p.setFakeBoldText(false);
        p.setTextSkewX(0f);
        p.setUnderlineText(cell.underline());
        p.setStrikeThruText(cell.strike());
    }

    /** Border sides of a merged block: each outer edge comes from the cell sitting on that edge. */
    private Cell mergedEdges(int[] m) {
        Cell tl = sheet.getIfPresent(m[0], m[1]);
        Cell bl = sheet.getIfPresent(m[2], m[1]);
        Cell tr = sheet.getIfPresent(m[0], m[3]);
        Cell e = new Cell();
        if (tl != null) {
            e.setSide(0, tl.sideStyle(0), tl.sideColor(0));
            e.setSide(1, tl.sideStyle(1), tl.sideColor(1));
        }
        if (bl != null) e.setSide(2, bl.sideStyle(2), bl.sideColor(2));
        if (tr != null) e.setSide(3, tr.sideStyle(3), tr.sideColor(3));
        return anyBorder(e) ? e : null;
    }

    // ---- conditional formatting ----

    private static final class CfStore {
        final Map<Long, CondFormat.Result> map = new HashMap<>();
        int version = -1;
    }

    /** One conditional-format cache per sheet, so going back to a sheet does not start from zero. */
    private final Map<Sheet, CfStore> cfStores = new java.util.WeakHashMap<>();

    private CfStore cfStoreFor(Sheet sh) {
        CfStore st = cfStores.get(sh);
        if (st == null) {
            st = new CfStore();
            cfStores.put(sh, st);
        }
        if (st.version != sh.version()) {
            st.map.clear();
            st.version = sh.version();
        }
        return st;
    }
    private static final CondFormat.Result NO_CF = new CondFormat.Result();
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path iconPath = new Path();
    private final RectF iconRect = new RectF();

    // ---- error checking (green triangles) ----
    private int errorRules = ErrorCheck.DEFAULT_RULES;
    /**
     * Green triangles come only from "Error checking": the whole sheet is scanned once and the result is kept
     * while the file is open. Nothing is checked while drawing or scrolling a sheet that was not scanned.
     */
    private static final class EcStore {
        /** Cells with a problem. */
        final java.util.Set<Long> flagged = new java.util.HashSet<>();
        /** Flagged cells already re-verified for this sheet version (after an edit they are checked again). */
        final java.util.Set<Long> verified = new java.util.HashSet<>();
        int version;
    }

    private final Map<Sheet, EcStore> ecStores = new java.util.WeakHashMap<>();

    public int errorRules() {
        return errorRules;
    }

    /** Which error-checking rules are on (0 hides the green triangles). */
    public void setErrorRules(int mask) {
        if (mask != errorRules) ecStores.clear();
        errorRules = mask;
        invalidate();
    }

    /** Keeps the result of a scan of this sheet. */
    public void setScanResult(Sheet sh, java.util.List<ErrorCheck.Issue> issues) {
        EcStore st = new EcStore();
        st.version = sh.version();
        for (ErrorCheck.Issue is : issues) {
            long k = Sheet.key(is.row, is.col);
            st.flagged.add(k);
            st.verified.add(k);
        }
        ecStores.put(sh, st);
        invalidate();
    }

    /** True when the cell of the shown sheet has a green triangle. */
    public boolean isMarked(int r, int c) {
        if (sheet == null || errorRules == 0) return false;
        EcStore st = ecStores.get(sheet);
        if (st == null || st.flagged.isEmpty()) return false;
        long k = Sheet.key(r, c);
        if (!st.flagged.contains(k)) return false;
        if (st.version != sheet.version()) {
            st.verified.clear();
            st.version = sheet.version();
        }
        if (!st.verified.contains(k)) {
            if (errorRulesAt(r, c) == 0) {
                st.flagged.remove(k);
                return false;
            }
            st.verified.add(k);
        }
        return true;
    }

    /** Rules this one cell breaks right now (checks just this cell). */
    public int errorRulesAt(int r, int c) {
        if (sheet == null || errorRules == 0) return 0;
        try {
            return ErrorCheck.rulesAt(workbook, sheet, r, c, errorRules);
        } catch (RuntimeException ignore) {
            return 0;
        }
    }

    private final Paint ecPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path ecPath = new Path();

    private void drawErrorMark(Canvas canvas, float left, float top, float right) {
        float s = Math.min(7 * density, (right - left) / 3f);
        if (s < 3) return;
        ecPaint.setColor(Color.rgb(0, 138, 0));
        ecPaint.setStyle(Paint.Style.FILL);
        ecPath.reset();
        ecPath.moveTo(left + 1, top + 1);
        ecPath.lineTo(left + 1 + s, top + 1);
        ecPath.lineTo(left + 1, top + 1 + s);
        ecPath.close();
        canvas.drawPath(ecPath, ecPaint);
    }

    private CondFormat.Result cfAt(int r, int c) {
        if (sheet == null || sheet.condRules.isEmpty()) return null;
        Map<Long, CondFormat.Result> cfCache = cfStoreFor(sheet).map;
        long k = Sheet.key(r, c);
        CondFormat.Result res = cfCache.get(k);
        if (res == null) {
            res = CondFormat.evaluate(workbook, sheet, r, c);
            if (res == null) res = NO_CF;
            if (cfCache.size() > 40000) cfCache.clear();
            cfCache.put(k, res);
        }
        return res == NO_CF ? null : res;
    }

    private static boolean cfHasFill(CondFormat.Result res) {
        return res != null && ((res.style != null && res.style.bgColor() != 0) || res.scaleColor != 0);
    }

    private static Cell overlay(Cell cell, CondFormat.Result res) {
        if (res == null || res.style == null) return cell;
        Cell f = res.style;
        if (f.textColor() == 0 && !f.bold() && !f.italic() && !f.underline() && !f.strike()) return cell;
        Cell e = cell.copy();
        if (f.textColor() != 0) e.textColor(f.textColor());
        e.bold(e.bold() | (f.bold()));
        e.italic(e.italic() | (f.italic()));
        e.underline(e.underline() | (f.underline()));
        e.strike(e.strike() | (f.strike()));
        return e;
    }

    /** Draws fills (highlight / colour scale) and data bars of a cell. */
    private void drawCfBackground(Canvas canvas, CondFormat.Result res, float l, float t, float r, float b) {
        int col = res.style != null && res.style.bgColor() != 0 ? res.style.bgColor() : res.scaleColor;
        if (col != 0) {
            fill.setColor(col);
            canvas.drawRect(l, t, r, b, fill);
        }
        if (res.hasBar) {
            float u = Math.max(1f, density);
            float bl = l + 2 * u, bw = Math.max(1f, (r - l - 4 * u) * (float) res.barFrac);
            fill.setColor((res.barColor & 0x00FFFFFF) | 0xB0000000);
            float pv = (b - t) * 0.14f;
            canvas.drawRect(bl, t + pv, bl + bw, b - pv, fill);
        }
    }

    /** Text of a cell with its conditional format (colour/bold/...) and icon applied. */
    private void drawCellCf(Canvas canvas, Cell cell, CondFormat.Result res, float left, float top, float cw, float ch,
                            float rightLimit) {
        float il = 0;
        if (res != null && res.iconSet >= 0) {
            float sz = Math.min(ch * 0.55f, 22f * density * Math.max(0.6f, zoom));
            float padZ = pad * Math.min(1f, zoom + 0.3f);
            drawIcon(canvas, res.iconSet, res.iconIndex, left + padZ + sz / 2f, top + ch / 2f, sz);
            il = sz + padZ;
        }
        if (res != null && ((res.iconSet >= 0 && !res.iconShowValue) || (res.hasBar && !res.barShowValue))) return;
        if (cell == null || cell.isEmpty()) return;
        drawCellText(canvas, overlay(cell, res), left + il, top, cw - il, ch, rightLimit);
    }

    private static final int C_RED = 0xFFE53935, C_YEL = 0xFFFDD835, C_GRN = 0xFF43A047, C_ORG = 0xFFFB8C00,
            C_LGRN = 0xFF9CCC65, C_BLK = 0xFF424242;

    private void drawIcon(Canvas cv, int set, int idx, float cx, float cy, float sz) {
        float h = sz / 2f;
        iconPaint.setStyle(Paint.Style.FILL);
        iconPaint.setPathEffect(null);
        switch (set) {
            case 0:
            case 4:
            case 5: {
                float[] ang3 = {90, 0, -90};
                float[] ang4 = {90, 45, -45, -90};
                float[] ang5 = {90, 45, 0, -45, -90};
                int[] col3 = {C_RED, C_YEL, C_GRN};
                int[] col4 = {C_RED, C_ORG, C_LGRN, C_GRN};
                int[] col5 = {C_RED, C_ORG, C_YEL, C_LGRN, C_GRN};
                float[] ang = set == 0 ? ang3 : set == 4 ? ang4 : ang5;
                int[] col = set == 0 ? col3 : set == 4 ? col4 : col5;
                int i = Math.max(0, Math.min(ang.length - 1, idx));
                iconPaint.setColor(col[i]);
                cv.save();
                cv.translate(cx, cy);
                cv.rotate(ang[i]);
                iconPath.reset();
                iconPath.moveTo(-h, -h * 0.25f);
                iconPath.lineTo(h * 0.1f, -h * 0.25f);
                iconPath.lineTo(h * 0.1f, -h * 0.7f);
                iconPath.lineTo(h, 0);
                iconPath.lineTo(h * 0.1f, h * 0.7f);
                iconPath.lineTo(h * 0.1f, h * 0.25f);
                iconPath.lineTo(-h, h * 0.25f);
                iconPath.close();
                cv.drawPath(iconPath, iconPaint);
                cv.restore();
                break;
            }
            case 1:
            case 8: {
                int[] col3 = {C_RED, C_YEL, C_GRN};
                int[] col4 = {C_BLK, C_RED, C_YEL, C_GRN};
                int[] col = set == 1 ? col3 : col4;
                iconPaint.setColor(col[Math.max(0, Math.min(col.length - 1, idx))]);
                cv.drawCircle(cx, cy, h * 0.85f, iconPaint);
                break;
            }
            case 2: {
                int[] col = {C_RED, C_YEL, C_GRN};
                int i = Math.max(0, Math.min(2, idx));
                iconPaint.setColor(col[i]);
                cv.drawCircle(cx, cy, h * 0.9f, iconPaint);
                iconPaint.setColor(Color.WHITE);
                iconPaint.setStyle(Paint.Style.STROKE);
                iconPaint.setStrokeWidth(Math.max(1.5f, h * 0.28f));
                iconPaint.setStrokeCap(Paint.Cap.ROUND);
                if (i == 0) {
                    cv.drawLine(cx - h * 0.35f, cy - h * 0.35f, cx + h * 0.35f, cy + h * 0.35f, iconPaint);
                    cv.drawLine(cx + h * 0.35f, cy - h * 0.35f, cx - h * 0.35f, cy + h * 0.35f, iconPaint);
                } else if (i == 1) {
                    cv.drawLine(cx, cy - h * 0.5f, cx, cy + h * 0.1f, iconPaint);
                    cv.drawPoint(cx, cy + h * 0.5f, iconPaint);
                } else {
                    iconPath.reset();
                    iconPath.moveTo(cx - h * 0.45f, cy);
                    iconPath.lineTo(cx - h * 0.1f, cy + h * 0.35f);
                    iconPath.lineTo(cx + h * 0.45f, cy - h * 0.35f);
                    cv.drawPath(iconPath, iconPaint);
                }
                iconPaint.setStyle(Paint.Style.FILL);
                break;
            }
            case 3: {
                int[] col = {C_RED, C_YEL, C_GRN};
                iconPaint.setColor(col[Math.max(0, Math.min(2, idx))]);
                iconPath.reset();
                iconPath.moveTo(cx - h * 0.6f, cy - h * 0.8f);
                iconPath.lineTo(cx + h * 0.8f, cy - h * 0.35f);
                iconPath.lineTo(cx - h * 0.6f, cy + h * 0.1f);
                iconPath.close();
                cv.drawPath(iconPath, iconPaint);
                iconPaint.setColor(C_BLK);
                iconPaint.setStyle(Paint.Style.STROKE);
                iconPaint.setStrokeWidth(Math.max(1.5f, h * 0.18f));
                cv.drawLine(cx - h * 0.6f, cy - h * 0.8f, cx - h * 0.6f, cy + h * 0.85f, iconPaint);
                iconPaint.setStyle(Paint.Style.FILL);
                break;
            }
            case 6: {
                int i = Math.max(0, Math.min(2, idx));
                iconPath.reset();
                for (int k = 0; k < 10; k++) {
                    double a = -Math.PI / 2 + k * Math.PI / 5;
                    float rr = k % 2 == 0 ? h * 0.95f : h * 0.4f;
                    float px = cx + (float) Math.cos(a) * rr, py = cy + (float) Math.sin(a) * rr;
                    if (k == 0) iconPath.moveTo(px, py);
                    else iconPath.lineTo(px, py);
                }
                iconPath.close();
                iconPaint.setColor(0xFFBDBDBD);
                cv.drawPath(iconPath, iconPaint);
                if (i > 0) {
                    cv.save();
                    if (i == 1) cv.clipRect(cx - h, cy - h, cx, cy + h);
                    iconPaint.setColor(0xFFFFB300);
                    cv.drawPath(iconPath, iconPaint);
                    cv.restore();
                }
                break;
            }
            case 7: {
                int i = Math.max(0, Math.min(2, idx));
                iconPath.reset();
                if (i == 1) {
                    iconPaint.setColor(C_YEL);
                    cv.drawRect(cx - h * 0.85f, cy - h * 0.18f, cx + h * 0.85f, cy + h * 0.18f, iconPaint);
                } else {
                    iconPaint.setColor(i == 0 ? C_RED : C_GRN);
                    float dir = i == 0 ? 1 : -1;
                    iconPath.moveTo(cx - h * 0.85f, cy - dir * h * 0.6f);
                    iconPath.lineTo(cx + h * 0.85f, cy - dir * h * 0.6f);
                    iconPath.lineTo(cx, cy + dir * h * 0.7f);
                    iconPath.close();
                    cv.drawPath(iconPath, iconPaint);
                }
                break;
            }
            default: {
                int i = Math.max(0, Math.min(4, idx));
                iconRect.set(cx - h * 0.85f, cy - h * 0.85f, cx + h * 0.85f, cy + h * 0.85f);
                iconPaint.setColor(C_BLK);
                if (i > 0) cv.drawArc(iconRect, -90, i * 90f, true, iconPaint);
                iconPaint.setStyle(Paint.Style.STROKE);
                iconPaint.setStrokeWidth(Math.max(1f, h * 0.15f));
                cv.drawCircle(cx, cy, h * 0.85f, iconPaint);
                iconPaint.setStyle(Paint.Style.FILL);
            }
        }
    }

    private static boolean anyBorder(Cell c) {
        return c != null && (c.sideStyle(0) != 0 || c.sideStyle(1) != 0 || c.sideStyle(2) != 0 || c.sideStyle(3) != 0);
    }

    /** Draws every border side of the cell that has a style, inside the rectangle l,t,r,b. */
    private void drawBorders(Canvas canvas, Cell cell, float l, float t, float r, float b) {
        for (int side = 0; side < 4; side++) {
            int st = cell.sideStyle(side);
            if (st == 0) continue;
            int col = cell.sideColor(side);
            borderPaint.setColor(col == 0 ? Color.BLACK : col);
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setPathEffect(null);
            float u = Math.max(1f, density);
            float wd = st == 2 ? 2f * u : st == 3 ? 3.5f * u : u;
            if (st == 4) borderPaint.setPathEffect(new DashPathEffect(new float[]{4 * u, 3 * u}, 0));
            if (st == 5) borderPaint.setPathEffect(new DashPathEffect(new float[]{u, 2 * u}, 0));
            borderPaint.setStrokeWidth(st == 6 ? u * 0.8f : wd);
            if (side == 0 || side == 2) {
                float y = side == 0 ? t : b;
                if (st == 6) {
                    canvas.drawLine(l, y - 1.5f * u, r, y - 1.5f * u, borderPaint);
                    canvas.drawLine(l, y + 1.5f * u, r, y + 1.5f * u, borderPaint);
                } else {
                    canvas.drawLine(l, y, r, y, borderPaint);
                }
            } else {
                float x = side == 1 ? l : r;
                if (st == 6) {
                    canvas.drawLine(x - 1.5f * u, t, x - 1.5f * u, b, borderPaint);
                    canvas.drawLine(x + 1.5f * u, t, x + 1.5f * u, b, borderPaint);
                } else {
                    canvas.drawLine(x, t, x, b, borderPaint);
                }
            }
        }
        borderPaint.setPathEffect(null);
    }

    /** Height (px at zoom 1) needed by wrapped text in a cell of the given width in dp. */
    private float wrappedHeightPx(Cell cell, float widthDp) {
        styleText(layoutPaint, cell, 1f);
        int w = (int) Math.max(8f, widthDp * density - 2 * pad - cell.indent() * 10f * density);
        StaticLayout sl = StaticLayout.Builder.obtain(shown(cell), 0, shown(cell).length(), layoutPaint, w)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).build();
        return sl.getHeight();
    }

    private boolean isRightAligned(Cell cell) {
        if (cell.hAlign() == 3) return true;
        if (sheet != null && sheet.showFormulas && cell.isFormula()) return false;
        return cell.hAlign() == 0 && cell.isNumeric && cell.error == null;
    }

    /** Text shown in the cell: the value, or the formula when Show formulas is on. */
    private String shown(Cell cell) {
        if (sheet != null && sheet.showFormulas && cell.isFormula()) {
            return sheet.protection != null && cell.formulaHidden() ? cell.displayText() : cell.rawContent;
        }
        return cell.displayText();
    }

    /** Cells with a hyperlink are drawn blue and underlined (unless they have their own text colour). */
    private Cell linkStyle(int r, int c, Cell cell) {
        if (sheet.links.isEmpty() || cell == null || cell.isEmpty() || !sheet.links.containsKey(Sheet.key(r, c))) return cell;
        Cell e = cell.copy();
        if (e.textColor() == 0) e.textColor(0xFF1155CC);
        e.underline(true);
        return e;
    }

    /** Draws one cell's text inside [left, left+cw) x [top, top+ch); rightLimit allows text to overflow. */
    private void drawCellText(Canvas canvas, Cell cell, float left, float top, float cw, float ch, float rightLimit) {
        if (cell.isEmpty()) return;
        String s = shown(cell);
        if (s.isEmpty()) return;
        styleText(text, cell, zoom);
        int color = cell.error != null ? Color.rgb(200, 30, 30) : cell.textColor() != 0 ? cell.textColor() : Color.BLACK;
        text.setColor(color);
        float padZ = pad * Math.min(1f, zoom + 0.3f);
        float indentPx = cell.indent() * 10f * density * zoom;
        Paint.FontMetrics fm = text.getFontMetrics();
        if (cell.rotation() != 0) {
            drawRotated(canvas, cell, s, left, top, cw, ch, fm);
            resetText();
            return;
        }
        if (cell.wrap()) {
            layoutPaint.set(text);
            int w = (int) Math.max(4f, cw - 2 * padZ - indentPx);
            Layout.Alignment al = isRightAligned(cell) ? Layout.Alignment.ALIGN_OPPOSITE
                    : cell.hAlign() == 2 ? Layout.Alignment.ALIGN_CENTER : Layout.Alignment.ALIGN_NORMAL;
            StaticLayout sl = StaticLayout.Builder.obtain(s, 0, s.length(), layoutPaint, w).setAlignment(al).build();
            float y;
            if (sl.getHeight() >= ch) y = top;
            else if (cell.vAlign() == 1) y = top + padZ / 2f;
            else if (cell.vAlign() == 3) y = top + ch - sl.getHeight() - padZ / 2f;
            else y = top + (ch - sl.getHeight()) / 2f;
            float x = left + padZ + (isRightAligned(cell) ? 0f : indentPx);
            canvas.save();
            canvas.clipRect(left + 1, top + 1, left + cw - 1, top + ch - 1);
            canvas.translate(x, y);
            sl.draw(canvas);
            canvas.restore();
            resetText();
            return;
        }
        float tw = text.measureText(s);
        float x;
        float clipRight = left + cw;
        if (isRightAligned(cell)) {
            x = left + cw - padZ - tw - indentPx;
            if (x < left + padZ) x = left + padZ;
        } else if (cell.hAlign() == 2) {
            x = left + (cw - tw) / 2f;
            if (x < left + padZ) x = left + padZ;
        } else {
            x = left + padZ + indentPx;
            if (tw + 2 * padZ + indentPx > cw) clipRight = Math.max(clipRight, Math.min(rightLimit, x + tw + padZ));
        }
        float baseline;
        if (cell.vAlign() == 1) baseline = top + padZ / 2f - fm.ascent;
        else if (cell.vAlign() == 3) baseline = top + ch - padZ / 2f - fm.descent;
        else baseline = top + ch / 2f - (fm.ascent + fm.descent) / 2f;
        canvas.save();
        canvas.clipRect(left + 1, top + 1, clipRight - 1, top + ch - 1);
        canvas.drawText(s, x, baseline, text);
        canvas.restore();
        resetText();
    }

    private void resetText() {
        text.setUnderlineText(false);
        text.setStrikeThruText(false);
    }

    private void drawRotated(Canvas canvas, Cell cell, String s, float left, float top, float cw, float ch,
                             Paint.FontMetrics fm) {
        float cx = left + cw / 2f, cy = top + ch / 2f;
        canvas.save();
        canvas.clipRect(left + 1, top + 1, left + cw - 1, top + ch - 1);
        if (cell.rotation() == 255) {
            float lh = fm.descent - fm.ascent;
            int n = s.length();
            float y0 = cy - n * lh / 2f - fm.ascent;
            for (int i = 0; i < n; i++) {
                String chs = s.substring(i, i + 1);
                canvas.drawText(chs, cx - text.measureText(chs) / 2f, y0 + i * lh, text);
            }
        } else {
            float angle = cell.rotation() <= 90 ? -cell.rotation() : cell.rotation() - 90;
            canvas.translate(cx, cy);
            canvas.rotate(angle);
            canvas.drawText(s, -text.measureText(s) / 2f, -(fm.ascent + fm.descent) / 2f, text);
        }
        canvas.restore();
    }

    /** Right edge text may overflow to: through following empty cells. */
    private float overflowLimit(int r, int c, float viewRight) {
        float limit = X(c + 1);
        int c2 = c + 1;
        while (c2 < sheet.colCount && limit < viewRight && c2 < c + 40) {
            Cell n = sheet.getIfPresent(r, c2);
            if (n != null && !n.isEmpty()) break;
            limit += (float) colsL.size(c2);
            c2++;
        }
        return limit;
    }

    private boolean inRanges(int idx, boolean cols) {
        int lo = cols ? selMinCol() : selMinRow(), hi = cols ? selMaxCol() : selMaxRow();
        if (idx >= lo && idx <= hi) return true;
        for (int[] e : extra) {
            if (cols ? (idx >= e[1] && idx <= e[3]) : (idx >= e[0] && idx <= e[2])) return true;
        }
        return false;
    }

    /** Index range of the pane being drawn: selections of other panes must not paint into it. */
    private int pFirstRow, pLastRow, pFirstCol, pLastCol;

    private boolean inPane(int r0, int c0, int r1, int c1) {
        return r1 >= pFirstRow && r0 <= pLastRow && c1 >= pFirstCol && c0 <= pLastCol;
    }

    private void drawSelectionRect(Canvas canvas, int r0, int c0, int r1, int c1, boolean current) {
        if (!inPane(r0, c0, r1, c1)) return;
        boolean multi = r0 != r1 || c0 != c1;
        // only the part of the selection that lies in this pane is drawn
        int a0 = Math.max(r0, pFirstRow), a1 = Math.min(r1, pLastRow), b0 = Math.max(c0, pFirstCol), b1 = Math.min(c1, pLastCol);
        float sl = clampPx(X(b0)), st = clampPx(Y(a0)), sr = clampPx(X(b1 + 1)), sb = clampPx(Y(a1 + 1));
        if (multi) {
            fill.setColor(Color.argb(40, 26, 115, 232));
            canvas.drawRect(sl, st, sr, sb, fill);
        }
        border.setStrokeWidth(current ? (multi ? 2 * density : 2.5f * density) : 1.5f * density);
        if (a0 == r0 && a1 == r1 && b0 == c0 && b1 == c1) {
            canvas.drawRect(sl, st, sr, sb, border);
        } else {
            if (a0 == r0) canvas.drawLine(sl, st, sr, st, border);
            if (a1 == r1) canvas.drawLine(sl, sb, sr, sb, border);
            if (b0 == c0) canvas.drawLine(sl, st, sl, sb, border);
            if (b1 == c1) canvas.drawLine(sr, st, sr, sb, border);
        }
    }

    /** Draws the cells of one pane (clipped to pl, pt, pr, pb) for the given index ranges. */
    private void drawPane(Canvas canvas, int w, int h, int firstCol, int lastCol, int firstRow, int lastRow,
                          float pl, float pt, float pr, float pb) {
        pFirstRow = firstRow;
        pLastRow = lastRow;
        pFirstCol = firstCol;
        pLastCol = lastCol;
        final int nc = lastCol - firstCol + 2, nr = lastRow - firstRow + 2;
        final float[] cx = new float[Math.max(2, nc)], ry = new float[Math.max(2, nr)];
        for (int i = 0; i < nc; i++) cx[i] = X(firstCol + i);
        for (int i = 0; i < nr; i++) ry[i] = Y(firstRow + i);

        List<int[]> vm = new ArrayList<>();
        for (int[] m : sheet.merges) {
            if (m[0] <= lastRow && m[2] >= firstRow && m[1] <= lastCol && m[3] >= firstCol) vm.add(m);
        }

        canvas.save();
        canvas.clipRect(pl, pt, pr, pb);

        // 1. backgrounds (row / column styles first, then cells on top)
        final boolean templates = !sheet.colStyles.isEmpty() || !sheet.rowStyles.isEmpty();
        if (templates) {
            for (int r = firstRow; r <= lastRow; r++) {
                float top = ry[r - firstRow], ch = ry[r - firstRow + 1] - top;
                if (ch <= 0) continue;
                for (int c = firstCol; c <= lastCol; c++) {
                    Cell t = sheet.styleTemplate(r, c);
                    if (t == null || t.bgColor() == 0 || coveredBy(vm, r, c)) continue;
                    Cell own = sheet.getIfPresent(r, c);
                    if (own != null) continue; // stored cells paint themselves below
                    fill.setColor(t.bgColor());
                    canvas.drawRect(cx[c - firstCol], top, cx[c - firstCol + 1], top + ch, fill);
                }
            }
        }
        for (int r = firstRow; r <= lastRow; r++) {
            float top = ry[r - firstRow], ch = ry[r - firstRow + 1] - top;
            if (ch <= 0) continue;
            for (int c = firstCol; c <= lastCol; c++) {
                Cell cell = sheet.getIfPresent(r, c);
                if (cell == null || cell.bgColor() == 0 || coveredBy(vm, r, c)) continue;
                float left = cx[c - firstCol];
                fill.setColor(cell.bgColor());
                canvas.drawRect(left, top, cx[c - firstCol + 1], top + ch, fill);
            }
        }

        // 1b. conditional formats: fills, colour scales and data bars
        if (!sheet.condRules.isEmpty()) {
            for (int r = firstRow; r <= lastRow; r++) {
                float top = ry[r - firstRow], ch = ry[r - firstRow + 1] - top;
                if (ch <= 0) continue;
                for (int c = firstCol; c <= lastCol; c++) {
                    CondFormat.Result cf = cfAt(r, c);
                    if (cf == null || coveredBy(vm, r, c)) continue;
                    drawCfBackground(canvas, cf, cx[c - firstCol], top, cx[c - firstCol + 1], top + ch);
                }
            }
        }

        // 2. grid lines
        for (int r = firstRow; r <= lastRow + 1; r++) {
            float y = ry[r - firstRow];
            if (sheet.showGrid) canvas.drawLine(pl, y, pr, y, line);
        }
        for (int c = firstCol; c <= lastCol + 1; c++) {
            float x = cx[c - firstCol];
            if (sheet.showGrid) canvas.drawLine(x, pt, x, pb, line);
        }

        // 3. merged cells (cover the grid lines inside them)
        for (int[] m : vm) {
            float ml = clampPx(X(m[1])), mt = clampPx(Y(m[0])), mr = clampPx(X(m[3] + 1)), mb = clampPx(Y(m[2] + 1));
            Cell ac = sheet.getIfPresent(m[0], m[1]);
            fill.setColor(ac != null && ac.bgColor() != 0 ? ac.bgColor() : Color.WHITE);
            canvas.drawRect(ml, mt, mr, mb, fill);
            canvas.drawRect(ml, mt, mr, mb, outline());
            CondFormat.Result mcf = cfAt(m[0], m[1]);
            if (mcf != null) drawCfBackground(canvas, mcf, ml, mt, mr, mb);
            if (mcf != null) drawCellCf(canvas, ac, mcf, ml, mt, mr - ml, mb - mt, mr);
            else if (ac != null && !ac.isEmpty()) drawCellText(canvas, ac, ml, mt, mr - ml, mb - mt, mr);
            Cell edge = mergedEdges(m);
            if (edge != null) drawBorders(canvas, edge, ml, mt, mr, mb);
        }

        // 4. text and cell borders
        for (int r = firstRow; r <= lastRow; r++) {
            float top = ry[r - firstRow], ch = ry[r - firstRow + 1] - top;
            if (ch <= 0) continue;
            for (int c = firstCol; c <= lastCol; c++) {
                Cell cell = sheet.getIfPresent(r, c);
                CondFormat.Result cf = cfAt(r, c);
                if (cell == null) {
                    if (coveredBy(vm, r, c)) continue;
                    float l0 = cx[c - firstCol], r0 = cx[c - firstCol + 1];
                    if (templates) {
                        Cell t = sheet.styleTemplate(r, c);
                        if (anyBorder(t)) drawBorders(canvas, t, l0, top, r0, top + ch);
                    }
                    if (cf != null && cf.style != null && anyBorder(cf.style)) {
                        drawBorders(canvas, cf.style, l0, top, r0, top + ch);
                    }
                    continue;
                }
                if (coveredBy(vm, r, c)) continue;
                float left = cx[c - firstCol], cw = cx[c - firstCol + 1] - left;
                if (cw <= 0) continue;
                Cell lc = linkStyle(r, c, cell);
                if (cf != null) drawCellCf(canvas, lc, cf, left, top, cw, ch, overflowLimit(r, c, w));
                else if (!cell.isEmpty()) drawCellText(canvas, lc, left, top, cw, ch, overflowLimit(r, c, w));
                if (anyBorder(cell)) drawBorders(canvas, cell, left, top, left + cw, top + ch);
                if (cf != null && cf.style != null && anyBorder(cf.style)) {
                    drawBorders(canvas, cf.style, left, top, left + cw, top + ch);
                }
                if (!cell.isEmpty() && isMarked(r, c)) drawErrorMark(canvas, left, top, left + cw);
            }
        }

        // 5. selection
        for (int[] e : extra) drawSelectionRect(canvas, e[0], e[1], e[2], e[3], false);
        int sMinR = selMinRow(), sMaxR = selMaxRow(), sMinC = selMinCol(), sMaxC = selMaxCol();
        boolean multiCells = sMinR != sMaxR || sMinC != sMaxC;
        drawSelectionRect(canvas, sMinR, sMinC, sMaxR, sMaxC, true);
        if (multiCells && inPane(anchorRow, anchorCol, anchorRow, anchorCol)) {
            // keep the active cell un-tinted
            int[] am = sheet.mergeAt(anchorRow, anchorCol);
            int ar0 = am != null ? am[0] : anchorRow, ac0 = am != null ? am[1] : anchorCol;
            int ar1 = am != null ? am[2] : anchorRow, ac1 = am != null ? am[3] : anchorCol;
            float al = clampPx(X(ac0)), at = clampPx(Y(ar0)), ar = clampPx(X(ac1 + 1)), ab = clampPx(Y(ar1 + 1));
            Cell ac = sheet.getIfPresent(anchorRow, anchorCol);
            CondFormat.Result acf = cfAt(anchorRow, anchorCol);
            fill.setColor(ac != null && ac.bgColor() != 0 ? ac.bgColor() : Color.WHITE);
            canvas.drawRect(al + 2, at + 2, ar - 2, ab - 2, fill);
            if (acf != null) drawCfBackground(canvas, acf, al + 2, at + 2, ar - 2, ab - 2);
            if (acf != null) drawCellCf(canvas, ac, acf, al, at, ar - al, ab - at, ar);
            else if (ac != null) drawCellText(canvas, ac, al, at, ar - al, ab - at, ar);
        }

        // 6. fill handle and its drag preview
        if ((handleVisible() || fillDragging) && inPane(sMaxR, sMaxC, sMaxR, sMaxC)) {
            if (fillDragging && fillDir >= 0 && fillCount > 0) {
                int pr0 = sMinR, pc0 = sMinC, pr1 = sMaxR, pc1 = sMaxC;
                if (fillDir == FillSeries.DOWN) pr1 = Math.min(sheet.rowCount - 1, sMaxR + fillCount);
                else if (fillDir == FillSeries.UP) pr0 = Math.max(0, sMinR - fillCount);
                else if (fillDir == FillSeries.RIGHT) pc1 = Math.min(sheet.colCount - 1, sMaxC + fillCount);
                else pc0 = Math.max(0, sMinC - fillCount);
                canvas.drawRect(clampPx(X(pc0)), clampPx(Y(pr0)), clampPx(X(pc1 + 1)), clampPx(Y(pr1 + 1)), dashed);
            }
            float hx = X(sMaxC + 1), hy = Y(sMaxR + 1);
            float hs = 5 * density;
            fill.setColor(Color.WHITE);
            canvas.drawRect(hx - hs - 1.5f * density, hy - hs - 1.5f * density,
                    hx + hs + 1.5f * density, hy + hs + 1.5f * density, fill);
            fill.setColor(Color.rgb(26, 115, 232));
            canvas.drawRect(hx - hs, hy - hs, hx + hs, hy + hs, fill);
        }
        if (sheet.viewMode != 0) drawPageLines(canvas, pl, pt, pr, pb);
        drawDataOverlays(canvas, firstCol, lastCol, firstRow, lastRow);
        if (!ctxTop && !ctxLeft) {
            if (sheet.floats.size() > 0) floats().draw(canvas, w, h);
            drawTraceArrows(canvas, w, h);
        }
        canvas.restore();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (sheet == null) return;
        if (afterFirstDraw != null) { final Runnable r = afterFirstDraw; afterFirstDraw = null; post(r); }
        final int w = getWidth(), h = getHeight();
        canvas.drawColor(Color.WHITE);
        final int fc = Math.min(paneCols(), sheet.colCount), fr = Math.min(paneRows(), sheet.rowCount);
        final float pw = (float) paneW(), ph = (float) paneH();
        // pane list: left (index 0) / main (1) crossed with top (0) / main (1)
        for (int rp = 0; rp < (fr > 0 ? 2 : 1); rp++) {
            for (int cp = 0; cp < (fc > 0 ? 2 : 1); cp++) {
                boolean top = fr > 0 && rp == 0, left = fc > 0 && cp == 0;
                ctxTop = top;
                ctxLeft = left;
                int firstCol, lastCol, firstRow, lastRow;
                float pl, pr, pt, pb;
                if (left) {
                    firstCol = 0;
                    lastCol = fc - 1;
                    pl = headerW;
                    pr = Math.min(w, headerW + pw);
                } else {
                    double off = xOff(top);
                    firstCol = Math.max(fc, colsL.indexAt(off + pw));
                    lastCol = Math.max(firstCol, colsL.indexAt(off + w - headerW));
                    pl = fc > 0 ? headerW + pw : headerW;
                    pr = w;
                }
                if (top) {
                    firstRow = 0;
                    lastRow = fr - 1;
                    pt = headerH;
                    pb = Math.min(h, headerH + ph);
                } else {
                    double off = yOff(left);
                    firstRow = Math.max(fr, rowsL.indexAt(off + ph));
                    lastRow = Math.max(firstRow, rowsL.indexAt(off + h - headerH));
                    pt = fr > 0 ? headerH + ph : headerH;
                    pb = h;
                }
                if (pr <= pl || pb <= pt) continue;
                drawPane(canvas, w, h, firstCol, lastCol, firstRow, lastRow, pl, pt, pr, pb);
            }
        }
        ctxTop = ctxLeft = false;
        drawPaneDividers(canvas, w, h, pw, ph);
        if (pinchText != null) drawPinchBadge(canvas);
        if (handlesOn()) drawHandles(canvas);
        if (toolbarOn) drawToolbar(canvas);
        final int firstCol = Math.max(fc, colsL.indexAt(offX + pw));
        final int lastCol = Math.max(firstCol, colsL.indexAt(offX + w - headerW));
        final int firstRow = Math.max(fr, rowsL.indexAt(offY + ph));
        final int lastRow = Math.max(firstRow, rowsL.indexAt(offY + h - headerH));
        if (sheet.showHeadings) {
            // ---- column header (left panes first, then the scrolling columns) ----
            fill.setColor(Color.rgb(241, 243, 244));
            canvas.drawRect(headerW, 0, w, headerH, fill);
            for (int seg = 0; seg < (fc > 0 ? 2 : 1); seg++) {
                boolean leftSeg = fc > 0 && seg == 0;
                ctxLeft = leftSeg;
                int c0 = leftSeg ? 0 : firstCol, c1 = leftSeg ? fc - 1 : lastCol;
                float clipL = leftSeg ? headerW : (fc > 0 ? headerW + pw : headerW), clipR = leftSeg ? Math.min(w, headerW + pw) : w;
                if (clipR <= clipL) continue;
                canvas.save();
                canvas.clipRect(clipL, 0, clipR, headerH);
                for (int c = c0; c <= c1; c++) {
                    float left = X(c), cw = X(c + 1) - left;
                    if (cw <= 0) continue;
                    boolean selected = inRanges(c, true);
                    if (selected) {
                        fill.setColor(Color.rgb(211, 227, 253));
                        canvas.drawRect(left, 0, left + cw, headerH, fill);
                    }
                    headerText.setFakeBoldText(selected);
                    String letters = Sheet.colToLetters(c);
                    float need = headerText.measureText(letters) + 6 * density;
                    // zoomed far out: show only every n-th label so they never overlap
                    if (cw >= need || c % (int) Math.ceil(need / Math.max(1f, cw)) == 0) {
                        canvas.drawText(letters, left + cw / 2f,
                                (colOutH + headerH) / 2f - (headerText.ascent() + headerText.descent()) / 2f, headerText);
                    }
                    canvas.drawLine(left, 0, left, headerH, line);
                    if (c > 0 && colsL.isHidden(c - 1)) drawHiddenMark(canvas, left, headerH, true);
                }
                canvas.restore();
            }
            ctxLeft = false;
            canvas.drawLine(headerW, headerH, w, headerH, line);

            // ---- row header ----
            fill.setColor(Color.rgb(241, 243, 244));
            canvas.drawRect(0, headerH, headerW, h, fill);
            for (int seg = 0; seg < (fr > 0 ? 2 : 1); seg++) {
                boolean topSeg = fr > 0 && seg == 0;
                ctxTop = topSeg;
                int r0 = topSeg ? 0 : firstRow, r1 = topSeg ? fr - 1 : lastRow;
                float clipT = topSeg ? headerH : (fr > 0 ? headerH + ph : headerH), clipB = topSeg ? Math.min(h, headerH + ph) : h;
                if (clipB <= clipT) continue;
                canvas.save();
                canvas.clipRect(0, clipT, headerW, clipB);
                for (int r = r0; r <= r1; r++) {
                    float top = Y(r), ch = Y(r + 1) - top;
                    if (ch <= 0) continue;
                    boolean selected = inRanges(r, false);
                    if (selected) {
                        fill.setColor(Color.rgb(211, 227, 253));
                        canvas.drawRect(0, top, headerW, top + ch, fill);
                    }
                    headerText.setFakeBoldText(selected);
                    float rowNeed = headerText.getTextSize() * 1.2f;
                    if (ch >= rowNeed || r % (int) Math.ceil(rowNeed / Math.max(1f, ch)) == 0) {
                        canvas.drawText(String.valueOf(r + 1), (rowOutW + headerW) / 2f,
                                top + ch / 2f - (headerText.ascent() + headerText.descent()) / 2f, headerText);
                    }
                    canvas.drawLine(0, top, headerW, top, line);
                    if (r > 0 && rowsL.isHidden(r - 1)) drawHiddenMark(canvas, top, headerW, false);
                }
                canvas.restore();
            }
            ctxTop = ctxLeft = false;
            canvas.drawLine(headerW, headerH, headerW, h, line);
            headerText.setFakeBoldText(false);

            // corner
            fill.setColor(Color.rgb(232, 234, 237));
            canvas.drawRect(0, 0, headerW, headerH, fill);
            drawOutlineGutters(canvas, w, h);
        }
    }

    // ---------------- panes, page view, pinch badge ----------------

    private void drawPinchBadge(Canvas canvas) {
        text.setTextSize(15 * density);
        text.setFakeBoldText(true);
        text.setColor(Color.WHITE);
        float tw = text.measureText(pinchText), padB = 12 * density;
        float cx = getWidth() / 2f, top = headerH + 14 * density;
        fill.setColor(Color.argb(210, 32, 33, 36));
        RectF rf = new RectF(cx - tw / 2 - padB, top, cx + tw / 2 + padB, top + 34 * density);
        canvas.drawRoundRect(rf, 17 * density, 17 * density, fill);
        canvas.drawText(pinchText, cx - tw / 2, top + 23 * density, text);
        text.setFakeBoldText(false);
    }

    private void drawPaneDividers(Canvas canvas, int w, int h, float pw, float ph) {
        boolean frozen = isFrozen();
        float t = (frozen ? 1.5f : 5f) * density;
        int color = frozen ? Color.rgb(95, 99, 104) : Color.rgb(196, 199, 204);
        fill.setColor(color);
        if (paneCols() > 0 && headerW + pw < w) {
            float x = headerW + pw;
            canvas.drawRect(x - t / 2, headerH, x + t / 2, h, fill);
        }
        if (paneRows() > 0 && headerH + ph < h) {
            float y = headerH + ph;
            canvas.drawRect(headerW, y - t / 2, w, y + t / 2, fill);
        }
    }

    private PageSetup.Pages pages;
    private String pagesKey = "";
    private Sheet pagesSheet;

    private PageSetup.Pages pages() {
        String k = sheet.version() + "|" + sheet.page.sig() + "|" + sheet.colWidths.hashCode() + "|" + sheet.rowHeights.hashCode() + "|"
                + sheet.hiddenCols.hashCode() + "|" + sheet.hiddenRows.hashCode();
        if (pages == null || pagesSheet != sheet || !k.equals(pagesKey)) {
            pages = sheet.page.compute(sheet);
            pagesKey = k;
            pagesSheet = sheet;
        }
        return pages;
    }

    /** Page Layout / Page Break Preview: print area, page edges (dashed = automatic, solid = manual) and page numbers. */
    private void drawPageLines(Canvas canvas, float pl, float pt, float pr, float pb) {
        PageSetup.Pages pg = pages();
        boolean preview = sheet.viewMode == 2;
        float l = clampPx(X(pg.c0)), t = clampPx(Y(pg.r0)), r = clampPx(X(pg.c1 + 1)), b = clampPx(Y(pg.r1 + 1));
        if (preview) {
            fill.setColor(Color.argb(70, 60, 64, 67));
            canvas.drawRect(pl, pt, pr, Math.max(pt, Math.min(pb, t)), fill);
            canvas.drawRect(pl, Math.min(pb, Math.max(pt, b)), pr, pb, fill);
            canvas.drawRect(pl, Math.max(pt, t), Math.max(pl, Math.min(pr, l)), Math.min(pb, b), fill);
            canvas.drawRect(Math.min(pr, Math.max(pl, r)), Math.max(pt, t), pr, Math.min(pb, b), fill);
        }
        int color = preview ? Color.rgb(26, 115, 232) : Color.rgb(95, 99, 104);
        ovl.setColor(color);
        ovl.setStyle(Paint.Style.STROKE);
        ovl.setPathEffect(null);
        ovl.setStrokeWidth(2f * density);
        canvas.drawRect(l, t, r, b, ovl);
        for (int i = 1; i < pg.colStarts.length; i++) {
            float x = clampPx(X(pg.colStarts[i]));
            pageEdge(canvas, x, t, x, b, pg.manualCol[i]);
        }
        for (int i = 1; i < pg.rowStarts.length; i++) {
            float y = clampPx(Y(pg.rowStarts[i]));
            pageEdge(canvas, l, y, r, y, pg.manualRow[i]);
        }
        // page numbers
        int nRows = pg.rowStarts.length;
        for (int ci = 0; ci < pg.colStarts.length; ci++) {
            for (int ri = 0; ri < nRows; ri++) {
                int c1 = ci + 1 < pg.colStarts.length ? pg.colStarts[ci + 1] : pg.c1 + 1;
                int r1 = ri + 1 < nRows ? pg.rowStarts[ri + 1] : pg.r1 + 1;
                float x0 = clampPx(X(pg.colStarts[ci])), x1 = clampPx(X(c1)), y0 = clampPx(Y(pg.rowStarts[ri])), y1 = clampPx(Y(r1));
                if (x1 < pl || x0 > pr || y1 < pt || y0 > pb) continue;
                String label = "Page " + (ci * nRows + ri + 1);
                if (preview) {
                    float size = Math.max(14 * density, Math.min(Math.min(x1 - x0, y1 - y0) * 0.22f, 80 * density));
                    text.setTextSize(size);
                    text.setColor(Color.argb(70, 60, 64, 67));
                    text.setFakeBoldText(true);
                    canvas.drawText(label, (x0 + x1) / 2f - text.measureText(label) / 2f, (y0 + y1) / 2f + size / 3f, text);
                    text.setFakeBoldText(false);
                } else {
                    text.setTextSize(11 * density);
                    text.setColor(Color.rgb(95, 99, 104));
                    canvas.drawText(label + " of " + pg.count(), x0 + 6 * density, y0 + 14 * density, text);
                }
            }
        }
        ovl.setStrokeWidth(Math.max(1f, density));
    }

    private void pageEdge(Canvas canvas, float x0, float y0, float x1, float y1, boolean manual) {
        ovl.setStrokeWidth(manual ? 2f * density : 1.5f * density);
        ovl.setPathEffect(manual ? null : new DashPathEffect(new float[]{10 * density, 6 * density}, 0));
        canvas.drawLine(x0, y0, x1, y1, ovl);
        ovl.setPathEffect(null);
    }

    // ---- view API (used by the View tab) ----

    /** Freezes the rows above and the columns left of the given cell (0 = none). */
    public void freezePanes(int rows, int cols) {
        if (sheet == null) return;
        sheet.freezeRows = Math.max(0, Math.min(rows, sheet.rowCount - 1));
        sheet.freezeCols = Math.max(0, Math.min(cols, sheet.colCount - 1));
        sheet.splitRows = sheet.splitCols = 0;
        offXTop = offYLeft = 0;
        clampScroll();
        invalidate();
        notifyLayout();
    }

    /** Splits the window above / left of the given cell into panes that scroll on their own. */
    public void splitWindow(int rows, int cols) {
        if (sheet == null) return;
        sheet.freezeRows = sheet.freezeCols = 0;
        sheet.splitRows = Math.max(0, Math.min(rows, sheet.rowCount - 1));
        sheet.splitCols = Math.max(0, Math.min(cols, sheet.colCount - 1));
        offXTop = offX;
        offYLeft = offY;
        invalidate();
        notifyLayout();
    }

    public void clearPanes() {
        if (sheet == null) return;
        sheet.freezeRows = sheet.freezeCols = sheet.splitRows = sheet.splitCols = 0;
        offXTop = offYLeft = 0;
        invalidate();
        notifyLayout();
    }

    public boolean hasPanes() {
        return sheet != null && (sheet.freezeRows > 0 || sheet.freezeCols > 0 || sheet.splitRows > 0 || sheet.splitCols > 0);
    }

    /** Whether the frozen / split area still leaves room to scroll in. */
    public boolean panesFit(int rows, int cols) {
        double w = getWidth() - headerW, h = getHeight() - headerH;
        double pw = cols > 0 ? colsL.start(cols) : 0, ph = rows > 0 ? rowsL.start(rows) : 0;
        return pw < w * 0.75 && ph < h * 0.75;
    }

    /** Called after a view setting of the sheet changed (headings, grid lines, formulas, page view). */
    public void applyViewSettings() {
        if (sheet == null) return;
        rebuildLayout();
        clampScroll();
        invalidate();
        notifyLayout();
    }

    /** Scrolls to the top left corner. */
    public void scrollToTop() {
        offX = offY = offXTop = offYLeft = 0;
        invalidate();
    }

    /** Zooms so the selected range fills the width of the screen (at most 400%). */
    public void zoomToSelection() {
        if (sheet == null) return;
        double w0 = colsL.start(selMaxCol() + 1) - colsL.start(selMinCol());
        double h0 = rowsL.start(selMaxRow() + 1) - rowsL.start(selMinRow());
        if (w0 <= 0 || h0 <= 0) return;
        double viewW = getWidth() - headerW - paneW(), viewH = getHeight() - headerH - paneH();
        double z = Math.min(viewW / w0, viewH / h0) * zoom;
        setZoom((float) Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, z)));
        ensureVisible(selMinRow(), selMinCol());
        invalidate();
    }

    private Paint outlinePaint;

    private Paint outline() {
        if (outlinePaint == null) {
            outlinePaint = new Paint();
            outlinePaint.setStyle(Paint.Style.STROKE);
            outlinePaint.setColor(Color.rgb(218, 220, 224));
            outlinePaint.setStrokeWidth(1f);
        }
        return outlinePaint;
    }

    /** Small marker on the header border where rows / columns are hidden. */
    private void drawHiddenMark(Canvas canvas, float pos, float span, boolean vertical) {
        fill.setColor(Color.rgb(26, 115, 232));
        float t = 2.5f * density;
        if (vertical) canvas.drawRect(pos - t, 0, pos + t, span, fill);
        else canvas.drawRect(0, pos - t, span, pos + t, fill);
    }

    private static boolean coveredBy(List<int[]> merges, int r, int c) {
        for (int i = 0; i < merges.size(); i++) {
            int[] m = merges.get(i);
            if (r >= m[0] && r <= m[2] && c >= m[1] && c <= m[3]) return true;
        }
        return false;
    }
}
