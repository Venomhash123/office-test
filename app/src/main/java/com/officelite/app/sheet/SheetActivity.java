package com.officelite.app.sheet;

import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import com.officelite.app.R;
import com.officelite.app.core.Cell;
import com.officelite.app.core.CellFormat;
import com.officelite.app.core.CellStyles;
import com.officelite.app.core.ClipboardManager;
import com.officelite.app.core.DataFilter;
import com.officelite.app.core.DataOps;
import com.officelite.app.core.DataValidation;
import com.officelite.app.core.CsvIO;
import com.officelite.app.core.FillSeries;
import com.officelite.app.core.Outline;
import com.officelite.app.core.FormulaEngine;
import com.officelite.app.core.FormulaTrace;
import com.officelite.app.core.FunctionCatalog;
import com.officelite.app.core.RangeOps;
import com.officelite.app.core.FloatObj;
import com.officelite.app.core.Sheet;
import com.officelite.app.core.SheetProtection;
import com.officelite.app.core.UndoManager;
import com.officelite.app.core.Workbook;
import com.officelite.app.core.XlsxReader;
import com.officelite.app.core.XlsxWriter;
import com.officelite.app.util.AppLog;
import com.officelite.app.util.FileUtil;
import com.officelite.app.util.LoadDialog;
import com.officelite.app.util.LogDialog;
import com.officelite.app.util.RecentFiles;
import com.officelite.app.util.Draft;
import com.officelite.app.util.Ribbon;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class SheetActivity extends AppCompatActivity {

    private enum Pending { SAVE, EXPORT_SHEET_VALUES, EXPORT_BOOK_VALUES }

    private interface CellOp {
        void apply(Cell c);
    }

    private interface TextCallback {
        void onText(String text);
    }

    private static final String[] FORMAT_NAMES = {"General", "Number (0.00)", "Integer", "Currency (₹)",
            "Percentage", "Date", "Text"};
    private static final CellFormat[] FORMATS = {CellFormat.GENERAL, CellFormat.NUMBER, CellFormat.INTEGER,
            CellFormat.CURRENCY, CellFormat.PERCENTAGE, CellFormat.DATE, CellFormat.TEXT};
    private static final String[] COLOR_NAMES = {"No fill", "Yellow", "Light green", "Light blue", "Light red",
            "Orange", "Light gray"};
    private static final int[] COLORS = {0, 0xFFFFF59D, 0xFFC8E6C9, 0xFFBBDEFB, 0xFFFFCDD2, 0xFFFFE0B2, 0xFFE0E0E0};

    public static final String EXTRA_TEMPLATE = "template";

    private Workbook workbook = new Workbook();
    private SpreadsheetView grid;
    private TextView cellRefLabel;
    private TextView statusText;
    private EditText formulaBar;
    private final List<int[]> traceArrows = new ArrayList<>();
    private int traceKind = -1; // 0 = precedents, 1 = dependents
    private LinearLayout tabs;

    private final ClipboardManager clipboard = new ClipboardManager();
    private final UndoManager um = new UndoManager(200, 3_000_000L);

    private Uri currentUri;
    private boolean uriWritable;
    private String currentName = "Workbook";
    private boolean dirty;
    private Pending pending = Pending.SAVE;

    private final ActivityResultLauncher<String[]> openLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onOpenPicked);

    private final ActivityResultLauncher<String> csvLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("text/csv"), this::writeCsv);
    private final ActivityResultLauncher<String> pngLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("image/png"), this::writePng);
    private PrintDialogs.Job pendingJob;
    private PrintDialogs.CsvOptions pendingCsv;
    private PrintDialogs.ImageOptions pendingImage;

    /** File type chosen for "Save as"; starts as the type of the opened file. */
    private com.officelite.app.core.SheetFormats.Type saveType = com.officelite.app.core.SheetFormats.Type.XLSX;
    private String createMime = FileUtil.XLSX_MIME;

    /** CREATE_DOCUMENT whose MIME type is chosen per call, so the system keeps the extension we pick. */
    private final ActivityResultLauncher<String> createLauncher =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContract<String, Uri>() {
                @Override
                public android.content.Intent createIntent(android.content.Context c, String name) {
                    return new android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT)
                            .addCategory(android.content.Intent.CATEGORY_OPENABLE)
                            .setType(createMime).putExtra(android.content.Intent.EXTRA_TITLE, name);
                }

                @Override
                public Uri parseResult(int code, @Nullable android.content.Intent i) {
                    return code == RESULT_OK && i != null ? i.getData() : null;
                }
            }, this::onCreatePicked);

    private final ActivityResultLauncher<String> pdfLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/pdf"), this::exportPdf);

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        um.setMaxSteps(getSharedPreferences("officelite", MODE_PRIVATE).getInt(PREF_UNDO, 200));
        getWindow().getDecorView().post(() -> com.officelite.app.util.LogDialog.offerCrashReport(this));
        setContentView(R.layout.activity_sheet);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);

        grid = findViewById(R.id.grid);
        cellRefLabel = findViewById(R.id.cellRefLabel);
        statusText = findViewById(R.id.statusText);
        formulaBar = findViewById(R.id.formulaBar);
        tabs = findViewById(R.id.tabsContainer);

        grid.setListener(new SpreadsheetView.Listener() {
            @Override
            public void onSelectionChanged() {
                SheetActivity.this.onSelectionChanged();
            }

            @Override
            public void onContextMenu(float x, float y) {
                showContextMenu();
            }

            @Override
            public void onToolbarAction(int action) {
                switch (action) {
                    case SpreadsheetView.TB_CUT: autoUndo("Cut"); break;
                    case SpreadsheetView.TB_PASTE: autoUndo("Paste"); break;
                    case SpreadsheetView.TB_PASTE_VALUES: autoUndo("Paste values"); break;
                    case SpreadsheetView.TB_CLEAR: autoUndo("Clear contents"); break;
                    case SpreadsheetView.TB_COPY: case SpreadsheetView.TB_PASTE_SPECIAL: case SpreadsheetView.TB_PAINTER:
                    case SpreadsheetView.TB_FILL_DOWN: case SpreadsheetView.TB_SUM: break; // these push their own undo step
                    default: autoUndo("Toolbar action");
                }
                switch (action) {
                    case SpreadsheetView.TB_CUT:
                        copyOrCut(true);
                        break;
                    case SpreadsheetView.TB_COPY:
                        copyOrCut(false);
                        break;
                    case SpreadsheetView.TB_PASTE:
                        pasteNormal();
                        break;
                    case SpreadsheetView.TB_PASTE_VALUES:
                        pasteValues();
                        break;
                    case SpreadsheetView.TB_PASTE_SPECIAL:
                        showPasteSpecial();
                        break;
                    case SpreadsheetView.TB_CLEAR:
                        clearSelection();
                        break;
                    case SpreadsheetView.TB_PAINTER:
                        formatPainter();
                        break;
                    case SpreadsheetView.TB_FILL_DOWN:
                        if (!ribbonAllowed("Data", "Fill down")) break;
                        fill(true);
                        break;
                    case SpreadsheetView.TB_SUM:
                        autoSum();
                        break;
                    default:
                        showContextMenu();
                }
            }

            @Override
            public void onSheetSwipe(int dir) {
                int i = workbook.sheets.indexOf(grid.getSheet());
                do {
                    i += dir;
                } while (i >= 0 && i < workbook.sheets.size() && workbook.sheets.get(i).hidden);
                if (i >= 0 && i < workbook.sheets.size()) switchTo(i);
            }

            @Override
            public void onLayoutChanged() {
                markDirty();
            }

            @Override
            public void onFilterButton(int col) {
                DataDialogs.filterMenu(dataHost, col);
            }

            @Override
            public void onValidationArrow(int row, int col) {
                grid.flushPending(); // the list may come from another sheet
                DataDialogs.pickFromList(dataHost, row, col, item -> applyValue(item, false));
            }

            @Override
            public void onZoomChanged() {
                updateZoomLabel();
            }

            @Override
            public void onBeforeChange() {
                pushUndo();
            }

            @Override
            public void onFillRequested(int r0, int c0, int r1, int c1, int dir, int count) {
                doFill(r0, c0, r1, c1, dir, count);
            }

            @Override
            public void onFloatEdit(FloatObj o, int action, int index, double a, double b) {
                PivotDialogs.floatEdit(pivotHost, o, action, index, a, b);
            }

            @Override
            public void onFloatMenu(FloatObj o) {
                if (!allowedOnProtected(SheetProtection.OBJECTS, "Objects (charts, slicers) are protected on this sheet.")) return;
                if (o.kind == FloatObj.SHAPE) ToolDialogs.shapeMenu(toolHost, o);
                else if (o.kind == FloatObj.CHART && o.isRangeChart()) ChartDialogs.menu(pivotHost, o);
                else PivotDialogs.floatMenu(pivotHost, o);
            }

            @Override
            public void onFloatMoved() {
                markDirty();
            }
        });
        cellRefLabel.setOnClickListener(v -> showGoTo());
        grid.setData(workbook, workbook.firstVisible());
        rebuildTabs();
        updateTitle();

        bind(R.id.btnCommit, v -> commitFormulaBar());
        grid.setErrorRules(ErrorDialogs.loadRules(this));
        statusText.setOnClickListener(v -> {
            int r = grid.getActiveRow(), c = grid.getActiveCol();
            if (grid.isMarked(r, c)) ErrorDialogs.cellMenu(errorHost, r, c);
            else ErrorDialogs.cellInfo(errorHost, r, c);
        });
        buildRibbon();
        applyTouchPrefs();
        FormulaDialogs.setupAutoComplete(formulaBar, (HorizontalScrollView) findViewById(R.id.suggestScroll),
                (LinearLayout) findViewById(R.id.suggestStrip), (TextView) findViewById(R.id.argHint), formulaHost);

        formulaBar.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                commitFormulaBar();
                return true;
            }
            return false;
        });

        if (getIntent() != null && getIntent().getData() != null) {
            loadUri(getIntent().getData());
        } else if (getIntent() != null && getIntent().getIntExtra(EXTRA_TEMPLATE, 0) > 0) {
            workbook = com.officelite.app.core.Templates.sheet(getIntent().getIntExtra(EXTRA_TEMPLATE, 0));
            grid.setData(workbook, workbook.firstVisible());
            rebuildTabs();
            currentName = workbook.sheets.get(0).name;
            updateTitle();
        } else {
            offerDraftRestore();
        }
    }

    private void bind(int id, View.OnClickListener l) {
        findViewById(id).setOnClickListener(l);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private void updateTitle() {
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(currentName + (dirty ? " *" : ""));
        }
    }

    private void markDirty() {
        dirty = true;
        updateTitle();
    }

    // ---------------- selection / formula bar ----------------

    private String rangeLabel(int r0, int c0, int r1, int c1) {
        Sheet sh = grid.getSheet();
        boolean allRows = r0 == 0 && r1 >= sh.rowCount - 1, allCols = c0 == 0 && c1 >= sh.colCount - 1;
        if (allRows && allCols) return "All";
        if (allRows) return Sheet.colToLetters(c0) + ":" + Sheet.colToLetters(c1);
        if (allCols) return (r0 + 1) + ":" + (r1 + 1);
        String ref = Sheet.cellRef(r0, c0);
        if (r0 != r1 || c0 != c1) ref += ":" + Sheet.cellRef(r1, c1);
        return ref;
    }

    private void onSelectionChanged() {
        if (painterOn) grid.showSelectionToolbar();
        String ref = rangeLabel(grid.selMinRow(), grid.selMinCol(), grid.selMaxRow(), grid.selMaxCol());
        if (grid.isMultiRange()) ref += " +" + (grid.selectionRanges().size() - 1);
        cellRefLabel.setText(ref);
        updateSizeLabel();
        formulaBar.setText(grid.activeCellRawContent());
        updateStatus();
        if (grid.selMinRow() == grid.selMaxRow() && grid.selMinCol() == grid.selMaxCol()) {
            DataValidation dv = grid.getSheet().validationAt(grid.getActiveRow(), grid.getActiveCol());
            if (dv != null && dv.showInput && (!dv.inTitle.isEmpty() || !dv.inMsg.isEmpty())) {
                toast(dv.inTitle.isEmpty() ? dv.inMsg : dv.inMsg.isEmpty() ? dv.inTitle : dv.inTitle + ": " + dv.inMsg);
            }
        }
    }

    private void updateStatus() {
        Sheet s = grid.getSheet();
        List<int[]> ranges = grid.selectionRanges();
        int count = 0, nums = 0;
        double sum = 0;
        for (Map.Entry<Long, Cell> e : s.entries()) {
            int r = Sheet.rowOf(e.getKey()), c = Sheet.colOf(e.getKey());
            boolean in = false;
            for (int[] rg : ranges) {
                if (r >= rg[0] && r <= rg[2] && c >= rg[1] && c <= rg[3]) {
                    in = true;
                    break;
                }
            }
            if (!in) continue;
            Cell cell = e.getValue();
            if (cell.isEmpty()) continue;
            count++;
            if (cell.isNumeric && cell.error == null) {
                nums++;
                sum += cell.computedNumber;
            }
        }
        if (nums > 0) {
            statusText.setText("Sum " + FormulaEngine.general(sum) + "   Average " + FormulaEngine.general(sum / nums)
                    + "   Count " + count);
        } else {
            statusText.setText(count > 0 ? "Count " + count : "");
        }
        if (ranges.size() == 1 && grid.selMinRow() == grid.selMaxRow() && grid.selMinCol() == grid.selMaxCol()) {
            String w = ErrorDialogs.statusFor(errorHost, grid.getActiveRow(), grid.getActiveCol());
            if (w != null) statusText.setText(w);
        }
    }

    private void commitFormulaBar() {
        final String typed = formulaBar.getText().toString();
        ErrorDialogs.validateAndApply(errorHost, typed, this::commitChecked, () -> formulaBar.requestFocus());
    }

    private void commitChecked(final String text) {
        final DataValidation v = DataOps.validateInput(workbook, dataEngine, grid.getSheet(),
                grid.getActiveRow(), grid.getActiveCol(), text);
        if (v == null || !v.showError) {
            applyValue(text, true);
            return;
        }
        String title = v.errTitle.isEmpty() ? "Invalid entry" : v.errTitle;
        String msg = v.errMsg.isEmpty() ? v.defaultError() : v.errMsg;
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(this).setTitle(title);
        final DialogInterface.OnClickListener restore = (d, w) -> formulaBar.setText(grid.activeCellRawContent());
        if (v.errorStyle == DataValidation.E_STOP) {
            b.setMessage(msg).setPositiveButton("Retry", null).setNegativeButton("Cancel", restore);
        } else if (v.errorStyle == DataValidation.E_WARNING) {
            b.setMessage(msg + "\n\nDo you want to continue?").setPositiveButton("Yes", (d, w) -> applyValue(text, true))
                    .setNegativeButton("No", null).setNeutralButton("Cancel", restore);
        } else {
            b.setMessage(msg).setPositiveButton("OK", (d, w) -> applyValue(text, true)).setNegativeButton("Cancel", restore);
        }
        b.show();
    }

    private void applyValue(String text, boolean advance) {
        if (viewOnly) return;
        Sheet cur = grid.getSheet();
        if (cur.protection != null && !cur.canEdit(grid.getActiveRow(), grid.getActiveCol())) {
            toast("This cell is locked. Unprotect the sheet (Review tab) to change it.");
            formulaBar.setText(grid.activeCellRawContent());
            return;
        }
        pushUndo("Edit " + Sheet.cellRef(grid.getActiveRow(), grid.getActiveCol()));
        final int er = grid.getActiveRow(), ec = grid.getActiveCol();
        grid.commitActiveCellContent(text);
        grid.setInvalidCircles(null);
        if (advance) grid.moveSelection(1, 0);
        else onSelectionChanged();
        updateStatus();
        ErrorDialogs.warnCircular(errorHost, er, ec);
    }

    // ---------------- undo / redo ----------------

    /** Marks the start of an edit of the active sheet (undo stores only the cells that change). */
    private void pushUndo() {
        pushUndo(null);
    }

    private void pushUndo(String label) {
        um.bind(workbook);
        um.checkpoint(trackedSheets(), label);
        markDirty();
    }

    /** Sheets whose changes the next undo step covers: the active one, plus the other loaded sheets while the workbook is small. */
    private List<Sheet> trackedSheets() {
        List<Sheet> all = new ArrayList<>();
        Sheet cur = grid.getSheet();
        all.add(cur);
        long total = cur.cellCount();
        for (Sheet sh : workbook.sheets) {
            if (sh == cur || !sh.isLoaded()) continue;
            total += sh.cellCount();
            if (total > AUTO_UNDO_CELLS) break;
            all.add(sh);
        }
        if (total > AUTO_UNDO_CELLS) {
            all.clear();
            all.add(cur);
        }
        return all;
    }

    private static final long AUTO_UNDO_CELLS = 400_000L;

    /**
     * Universal undo: called before every user action (ribbon button, menu item, shortcut, toolbar, sheet tab action).
     * Whatever changes after this point, until the next call, becomes one undo step - even for actions that never asked for it.
     * Very large sheets are left to the explicit checkpoints, because comparing them on every tap would be slow.
     */
    private void autoUndo() {
        autoUndo(null);
    }

    private void autoUndo(String label) {
        if (viewOnly || workbook == null || grid.getSheet() == null) return;
        if (grid.getSheet().cellCount() > AUTO_UNDO_CELLS) return;
        um.bind(workbook);
        if (um.checkpoint(trackedSheets(), label)) markDirty();
    }

    /** Edit that may also rewrite formulas on other sheets (row/column/cell insert and delete). */
    private void pushUndoAllSheets() {
        pushUndoAllSheets(null);
    }

    private void pushUndoAllSheets(String label) {
        List<Sheet> all = new ArrayList<>();
        all.add(grid.getSheet());
        for (Sheet sh : workbook.sheets) {
            if (sh != grid.getSheet()) all.add(sh);
        }
        um.bind(workbook);
        um.checkpoint(all, label);
        markDirty();
    }

    private static final String PREF_UNDO = "undo_steps";

    /** Lists the steps (newest first, then the steps that can be redone); tapping one undoes / redoes up to and including it. */
    private void showHistory() {
        um.bind(workbook);
        um.preferred = grid.getSheet();
        final List<String> done = um.undoLabels(), later = um.redoLabels();
        final List<String> rows = new ArrayList<>();
        for (int i = later.size() - 1; i >= 0; i--) rows.add("\u21AA  " + later.get(i) + "   (undone)");
        for (int i = 0; i < done.size(); i++) rows.add((i == 0 ? "\u25B6  " : "\u21A9  ") + done.get(i) + (i == 0 ? "   (latest)" : ""));
        if (rows.isEmpty()) {
            toast("No history yet");
            return;
        }
        new AlertDialog.Builder(this).setTitle("History (" + done.size() + " steps)")
                .setItems(rows.toArray(new String[0]), (d, which) -> {
                    int nl = later.size();
                    if (which < nl) {
                        int steps = nl - which; // redo this many
                        for (int i = 0; i < steps; i++) if (um.redo() == null) break;
                    } else {
                        int steps = which - nl; // undo this many; the tapped step itself stays
                        for (int i = 0; i < steps; i++) if (um.undo() == null) break;
                    }
                    afterUndoRedo(workbook.sheets.contains(grid.getSheet()) ? grid.getSheet() : workbook.firstVisible());
                }).setNegativeButton("Close", null).show();
    }

    private void chooseUndoLimit() {
        final int[] vals = {10, 25, 50, 100, 200, 500, 1000};
        final String[] names = new String[vals.length + 1];
        for (int i = 0; i < vals.length; i++) names[i] = vals[i] + " steps" + (vals[i] == um.getMaxSteps() ? "  (current)" : "");
        names[vals.length] = "Custom\u2026";
        new AlertDialog.Builder(this).setTitle("Undo history (now " + um.getMaxSteps() + ")")
                .setItems(names, (d, which) -> {
                    if (which < vals.length) setUndoLimit(vals[which]);
                    else customUndoLimit();
                }).show();
    }

    private void customUndoLimit() {
        final android.widget.EditText et = new android.widget.EditText(this);
        et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        et.setHint("1 - 5000");
        et.setText(String.valueOf(um.getMaxSteps()));
        new AlertDialog.Builder(this).setTitle("Undo steps to keep").setView(et)
                .setPositiveButton("OK", (d, w) -> {
                    try {
                        setUndoLimit(Integer.parseInt(et.getText().toString().trim()));
                    } catch (NumberFormatException e) {
                        toast("Enter a number");
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    private void setUndoLimit(int n) {
        n = Math.max(1, Math.min(5000, n));
        um.setMaxSteps(n);
        getSharedPreferences("officelite", MODE_PRIVATE).edit().putInt(PREF_UNDO, n).apply();
        toast("Undo history: " + n + " steps");
    }

    private void undo() {
        um.bind(workbook);
        um.preferred = grid.getSheet();
        Sheet sh = um.undo();
        if (sh == null) {
            toast("Nothing to undo");
            return;
        }
        afterUndoRedo(sh);
    }

    private void redo() {
        um.bind(workbook);
        um.preferred = grid.getSheet();
        Sheet sh = um.redo();
        if (sh == null) {
            toast("Nothing to redo");
            return;
        }
        afterUndoRedo(sh);
    }

    private void afterUndoRedo(Sheet sh) {
        if (sh == null || !workbook.sheets.contains(sh)) sh = workbook.firstVisible();
        if (sh != grid.getSheet() || !workbook.sheets.contains(grid.getSheet())) {
            if (!sh.isLoaded()) sh.ensureLoaded();
            grid.setData(workbook, sh);
        }
        rebuildTabs();
        grid.refreshLayout();
        grid.recalculate();
        onSelectionChanged();
        markDirty();
    }

    // ---------------- ranges (multi-select aware, clamped to the used area) ----------------

    /** The selected ranges, exactly as selected (operations never spill outside the selection). */
    private List<int[]> effectiveRanges(boolean unused) {
        return grid.selectionRanges();
    }

    private static long area(List<int[]> ranges) {
        long t = 0;
        for (int[] rg : ranges) t += (long) (rg[2] - rg[0] + 1) * (rg[3] - rg[1] + 1);
        return t;
    }

    // ---------------- formatting ----------------

    private void withSelection(CellOp op) {
        Sheet s = grid.getSheet();
        List<int[]> ranges = grid.selectionRanges();
        if (area(ranges) > Sheet.MAX_OP_CELLS) {
            toast("Selection too large - select a smaller area");
            return;
        }
        pushUndo();
        boolean touchedTemplates = false;
        for (int[] rg : ranges) {
            boolean allRows = rg[0] == 0 && rg[2] >= s.rowCount - 1;
            boolean allCols = rg[1] == 0 && rg[3] >= s.colCount - 1;
            // whole columns / rows also get a column / row style so empty cells and later typing match
            if (allRows) {
                for (int c = rg[1]; c <= rg[3]; c++) {
                    Cell t = s.colStyles.get(c);
                    if (t == null) t = new Cell();
                    op.apply(t);
                    if (t.hasStyle()) s.colStyles.put(c, t);
                    else s.colStyles.remove(c);
                }
                touchedTemplates = true;
            } else if (allCols) {
                for (int r = rg[0]; r <= rg[2]; r++) {
                    Cell t = s.rowStyles.get(r);
                    if (t == null) t = new Cell();
                    op.apply(t);
                    if (t.hasStyle()) s.rowStyles.put(r, t);
                    else s.rowStyles.remove(r);
                }
                touchedTemplates = true;
            }
            long cells = (long) (rg[2] - rg[0] + 1) * (rg[3] - rg[1] + 1);
            if (cells > s.cellCount() * 2L + 1000 && (allRows || allCols)) {
                // style already covers the empty cells; only touch the cells that hold data
                for (Long k : s.snapshotKeys()) {
                    int r = Sheet.rowOf(k), c = Sheet.colOf(k);
                    if (r < rg[0] || r > rg[2] || c < rg[1] || c > rg[3]) continue;
                    Cell cell = s.getIfPresent(r, c);
                    if (cell == null) continue;
                    op.apply(cell);
                    s.set(r, c, cell);
                }
            } else {
                for (int r = rg[0]; r <= rg[2]; r++) {
                    for (int c = rg[1]; c <= rg[3]; c++) {
                        Cell cell = s.get(r, c);
                        op.apply(cell);
                        s.set(r, c, cell);
                    }
                }
            }
        }
        grid.refreshValues();
        if (touchedTemplates) grid.refreshLayout();
        updateStatus();
    }

    private void toggleBold() {
        final boolean v = !grid.getSheet().get(grid.getActiveRow(), grid.getActiveCol()).bold();
        withSelection(c -> c.bold(v));
    }

    private void toggleItalic() {
        final boolean v = !grid.getSheet().get(grid.getActiveRow(), grid.getActiveCol()).italic();
        withSelection(c -> c.italic(v));
    }

    private void chooseFill() {
        FormatDialogs.pickColor(this, "Fill colour", "No fill", color -> withSelection(c -> c.bgColor(color)));
    }

    private void chooseFormat() {
        new AlertDialog.Builder(this).setTitle("Number format")
                .setItems(FORMAT_NAMES, (d, which) -> {
                    final CellFormat f = FORMATS[which];
                    withSelection(c -> c.format = f);
                }).show();
    }

    // ---------------- ribbon ----------------

    private static final int[] FONT_SIZES = {8, 9, 10, 11, 12, 14, 16, 18, 20, 24, 28, 32, 36, 48, 72};
    private static final String[] TEXT_COLOR_NAMES = {"Automatic (black)", "Red", "Blue", "Green", "Orange",
            "Purple", "Gray", "White"};
    private static final int[] TEXT_COLORS = {0, 0xFFD32F2F, 0xFF1565C0, 0xFF2E7D32, 0xFFEF6C00, 0xFF6A1B9A,
            0xFF757575, 0xFFFFFFFF};

    private Button sizeButton, zoomButton;

    private void buildRibbon() {
        Ribbon ribbon = new Ribbon(this, (LinearLayout) findViewById(R.id.ribbonTabs),
                (FrameLayout) findViewById(R.id.ribbonHost), 0xFF1E6B3C);

        ribbon.setGuard(this::ribbonAllowed);
        ribbon.setBefore(this::autoUndo);
        Ribbon.Page home = ribbon.page("Home");
        home.button("Undo", this::undo);
        home.button("Redo", this::redo);
        home.separator();
        home.button("Cut", () -> copyOrCut(true));
        home.button("Copy", () -> copyOrCut(false));
        home.button("Paste", this::pasteNormal);
        home.button("Paste special", this::showPasteSpecial);
        home.button("Format painter", this::formatPainter);
        home.button("Spelling", () -> SpellDialogs.run(toolHost));
        home.separator();
        home.button("Find", () -> showFind(false));
        home.button("Replace", () -> showFind(true));
        multiButton = home.button("Multi-select", this::toggleMulti);
        home.separator();
        home.styledButton("B", Typeface.BOLD, this::toggleBold);
        home.styledButton("I", Typeface.ITALIC, this::toggleItalic);
        home.button("U", this::toggleUnderline);
        home.button("S\u0336", this::toggleStrike);
        home.button("Font\u2026", () -> FormatDialogs.pickFont(fmtHost));
        home.separator();
        home.button("A\u2212", () -> stepFontSize(-1));
        sizeButton = home.button("11", this::chooseFontSize);
        home.button("A+", () -> stepFontSize(1));
        home.separator();
        home.button("Text colour", this::chooseTextColor);
        home.button("Fill", this::chooseFill);
        home.button("Borders\u2026", () -> FormatDialogs.borderMenu(fmtHost));
        home.separator();
        home.button("Left", () -> setAlign(1));
        home.button("Centre", () -> setAlign(2));
        home.button("Right", () -> setAlign(3));
        home.button("Justify", () -> setAlign(4));
        home.button("Top", () -> setVAlign(1));
        home.button("Middle", () -> setVAlign(2));
        home.button("Bottom", () -> setVAlign(3));
        home.separator();
        home.button("Wrap text", this::toggleWrap);
        home.button("Indent \u2212", () -> stepIndent(-1));
        home.button("Indent +", () -> stepIndent(1));
        home.button("Orientation\u2026", () -> FormatDialogs.pickOrientation(fmtHost, () -> grid.autoFitSelectedRows()));
        home.separator();
        home.button("Number format\u2026", () -> FormatDialogs.numberFormat(fmtHost));
        home.button("Cell styles\u2026", () -> FormatDialogs.cellStyles(fmtHost, () -> grid.autoFitSelectedRows()));

        Ribbon.Page cells = ribbon.page("Cells");
        cells.button("Insert row", () -> structure(true, true));
        cells.button("Insert column", () -> structure(false, true));
        cells.button("Insert cells\u2026", () -> shiftCellsDialog(true));
        cells.separator();
        cells.button("Delete row", () -> structure(true, false));
        cells.button("Delete column", () -> structure(false, false));
        cells.button("Delete cells\u2026", () -> shiftCellsDialog(false));
        cells.separator();
        cells.button("Merge & Center", this::mergeCenter);
        cells.button("Unmerge", this::unmerge);
        cells.separator();
        cells.button("Hide rows", () -> hideRows(true));
        cells.button("Unhide rows", () -> hideRows(false));
        cells.button("Hide columns", () -> hideCols(true));
        cells.button("Unhide columns", () -> hideCols(false));
        cells.button("Unhide all", () -> {
            grid.unhideAll();
            onSelectionChanged();
        });
        cells.separator();
        cells.button("Row height\u2026", this::chooseRowHeight);
        cells.button("Column width\u2026", this::chooseColumnWidth);
        cells.button("Auto-fit column", () -> grid.autoFitSelection());
        cells.button("Auto-fit row", () -> grid.autoFitSelectedRows());
        cells.button("Auto-fit all", () -> grid.autoFitAll());

        Ribbon.Page format = ribbon.page("Format");
        for (int i = 0; i < FORMATS.length; i++) {
            final CellFormat f = FORMATS[i];
            format.button(FORMAT_NAMES[i], () -> withSelection(c -> c.format = f));
        }
        format.button("Time", () -> withSelection(c -> {
            c.format = CellFormat.TIME;
            c.numFmt("");
        }));
        format.button("Number format\u2026", () -> FormatDialogs.numberFormat(fmtHost));
        format.separator();
        format.button("Font\u2026", () -> FormatDialogs.pickFont(fmtHost));
        format.button("Text colour", this::chooseTextColor);
        format.button("Fill", this::chooseFill);
        format.button("Borders\u2026", () -> FormatDialogs.borderMenu(fmtHost));
        format.button("Orientation\u2026", () -> FormatDialogs.pickOrientation(fmtHost, () -> grid.autoFitSelectedRows()));
        format.button("Cell styles\u2026", () -> FormatDialogs.cellStyles(fmtHost, () -> grid.autoFitSelectedRows()));
        format.separator();
        format.button("Clear formatting", () -> withSelection(c -> CellStyles.apply(c, new Cell())));

        Ribbon.Page cond = ribbon.page("Conditional");
        cond.button("Highlight cells\u2026", () -> CondDialogs.highlightMenu(condHost));
        cond.button("Top / bottom\u2026", () -> CondDialogs.topBottomMenu(condHost));
        cond.button("Data bars\u2026", () -> CondDialogs.dataBarMenu(condHost));
        cond.button("Colour scales\u2026", () -> CondDialogs.colorScaleMenu(condHost));
        cond.button("Icon sets\u2026", () -> CondDialogs.iconSetMenu(condHost));
        cond.separator();
        cond.button("New rule\u2026", () -> CondDialogs.newRuleMenu(condHost));
        cond.button("Manage rules\u2026", () -> CondDialogs.manage(condHost));
        cond.separator();
        cond.button("Clear from selection", () -> CondDialogs.clearSelection(condHost));
        cond.button("Clear from sheet", () -> {
            if (grid.getSheet().condRules.isEmpty()) {
                toast("No rules on this sheet");
                return;
            }
            pushUndo();
            grid.getSheet().condRules.clear();
            condHost.changed();
        });

        Ribbon.Page formulas = ribbon.page("Formulas");
        formulas.button("Insert function\u2026", () -> FormulaDialogs.functionWizard(formulaHost));
        formulas.button("Name manager\u2026", () -> FormulaDialogs.nameManager(formulaHost));
        formulas.button("Name selection\u2026", () -> FormulaDialogs.nameSelection(formulaHost));
        formulas.separator();
        formulas.button("Trace precedents", () -> traceCells(true));
        formulas.button("Trace dependents", () -> traceCells(false));
        formulas.button("Remove arrows", this::clearTrace);
        formulas.separator();
        formulas.button("Check errors\u2026", () -> ErrorDialogs.check(errorHost));
        formulas.button("Explain error", () -> ErrorDialogs.cellInfo(errorHost, grid.getActiveRow(), grid.getActiveCol()));
        formulas.button("Circular references", () -> ErrorDialogs.circularList(errorHost));
        formulas.button("Error rules\u2026", () -> ErrorDialogs.options(errorHost));
        formulas.separator();
        formulas.button("Function list", this::showFunctions);

        Ribbon.Page data = ribbon.page("Data");
        data.button("Sort A\u2192Z", () -> sort(true));
        data.button("Sort Z\u2192A", () -> sort(false));
        data.button("Sort\u2026", () -> DataDialogs.sortDialog(dataHost));
        data.separator();
        data.button("Filter", () -> DataDialogs.toggleFilter(dataHost));
        data.button("Clear filter", () -> DataDialogs.clearFilter(dataHost));
        data.button("Reapply", () -> DataDialogs.reapplyFilter(dataHost));
        data.button("Advanced filter\u2026", () -> DataDialogs.advancedFilter(dataHost));
        data.separator();
        data.button("Remove duplicates\u2026", () -> DataDialogs.removeDuplicates(dataHost));
        data.button("Text to columns\u2026", () -> DataDialogs.textToColumns(dataHost));
        data.separator();
        data.button("Data validation\u2026", () -> DataDialogs.validationDialog(dataHost));
        data.button("Circle invalid data", () -> DataDialogs.circleInvalid(dataHost));
        data.button("Clear circles", () -> grid.setInvalidCircles(null));
        data.separator();
        data.button("Subtotal\u2026", () -> DataDialogs.subtotalDialog(dataHost));
        data.button("Group", () -> groupSelection(true));
        data.button("Ungroup", () -> groupSelection(false));
        data.button("Hide detail", () -> outlineDetail(true));
        data.button("Show detail", () -> outlineDetail(false));
        data.button("Level 1", () -> outlineLevel(1));
        data.button("Level 2", () -> outlineLevel(2));
        data.button("Level 3", () -> outlineLevel(3));
        data.button("Clear outline", this::clearOutline);
        data.button("Summary side", this::toggleSummarySide);
        data.separator();
        data.button("Fill down", () -> fill(true));
        data.button("Fill right", () -> fill(false));
        data.button("Flash fill", () -> ToolDialogs.flashFill(toolHost));
        data.button("Goal seek\u2026", () -> ToolDialogs.goalSeek(toolHost));
        data.button("Consolidate\u2026", () -> ToolDialogs.consolidate(toolHost));
        data.button("Scenarios\u2026", () -> ToolDialogs.scenarios(toolHost));
        data.separator();
        data.button("Clear", this::clearSelection);
        data.button("Functions", this::showFunctions);

        Ribbon.Page charts = ribbon.page("Charts");
        charts.button("Insert chart\u2026", () -> ChartDialogs.insertMenu(pivotHost));
        charts.button("Column", () -> ChartDialogs.insert(pivotHost, FloatObj.COLUMN));
        charts.button("Bar", () -> ChartDialogs.insert(pivotHost, FloatObj.BAR));
        charts.button("Line", () -> ChartDialogs.insert(pivotHost, FloatObj.LINE));
        charts.button("Pie", () -> ChartDialogs.insert(pivotHost, FloatObj.PIE));
        charts.button("Doughnut", () -> ChartDialogs.insert(pivotHost, FloatObj.DOUGHNUT));
        charts.button("Area", () -> ChartDialogs.insert(pivotHost, FloatObj.AREA));
        charts.button("Scatter", () -> ChartDialogs.insert(pivotHost, FloatObj.SCATTER));
        charts.button("Combo", () -> ChartDialogs.insert(pivotHost, FloatObj.COMBO));
        charts.separator();
        charts.button("Shape\u2026", () -> ToolDialogs.shapeTypeMenu(toolHost));
        charts.button("Text box", () -> ToolDialogs.insertShape(toolHost, FloatObj.S_TEXTBOX));
        charts.button("Hyperlink\u2026", () -> ToolDialogs.hyperlink(toolHost));
        charts.button("Open link", () -> ToolDialogs.openLink(toolHost));
        charts.button("Remove link", () -> ToolDialogs.removeLink(toolHost));
        charts.separator();
        charts.button("Chart settings\u2026", () -> ChartDialogs.settingsOfSelected(pivotHost, grid.selectedFloat()));
        charts.button("Series options\u2026", () -> {
            FloatObj f = grid.selectedFloat();
            if (f != null && f.isRangeChart()) ChartDialogs.seriesList(pivotHost, f);
            else pivotHost.toast("Tap a chart on the sheet first");
        });
        charts.separator();
        charts.button("Sparkline: Line", () -> ChartDialogs.quickSparkline(pivotHost, com.officelite.app.core.Sparkline.LINE));
        charts.button("Sparkline: Column", () -> ChartDialogs.quickSparkline(pivotHost, com.officelite.app.core.Sparkline.COLUMN));
        charts.button("Sparkline: Win/Loss", () -> ChartDialogs.quickSparkline(pivotHost, com.officelite.app.core.Sparkline.WINLOSS));
        charts.button("Sparklines\u2026", () -> ChartDialogs.sparklines(pivotHost));
        charts.button("Clear sparklines", () -> ChartDialogs.clearSparklines(pivotHost));

        Ribbon.Page pivot = ribbon.page("Pivot");
        pivot.button("New pivot table\u2026", () -> PivotDialogs.create(pivotHost));
        pivot.button("Fields\u2026", () -> PivotDialogs.fieldsPane(pivotHost));
        pivot.button("Value settings\u2026", () -> PivotDialogs.valueSettings(pivotHost));
        pivot.button("Group\u2026", () -> PivotDialogs.groupDialog(pivotHost));
        pivot.separator();
        pivot.button("Slicers & timeline\u2026", () -> PivotDialogs.slicers(pivotHost));
        pivot.button("PivotChart\u2026", () -> PivotDialogs.chart(pivotHost));
        pivot.button("Insert chart on sheet", () -> PivotDialogs.insertChart(pivotHost));
        pivot.separator();
        pivot.button("Refresh", () -> PivotDialogs.refresh(pivotHost));
        pivot.button("Refresh all", () -> PivotDialogs.refreshAll(pivotHost));
        pivot.button("Change data source\u2026", () -> PivotDialogs.changeSource(pivotHost));
        pivot.button("Options / delete\u2026", () -> PivotDialogs.options(pivotHost));

        Ribbon.Page review = ribbon.page("Review");
        review.button("Check errors\u2026", () -> ErrorDialogs.check(errorHost));
        review.button("Protect sheet\u2026", () -> protectSheetDialog(grid.getSheet()));
        review.button("Unprotect sheet", () -> unprotectSheetDialog(grid.getSheet()));
        review.separator();
        review.button("Lock cells", () -> setCellProtection(true, true));
        review.button("Unlock cells", () -> setCellProtection(true, false));
        review.button("Hide formulas", () -> setCellProtection(false, true));
        review.button("Show formulas", () -> setCellProtection(false, false));
        review.separator();
        review.button("Protect workbook\u2026", this::protectWorkbookDialog);
        review.button("Unprotect workbook", this::unprotectWorkbookDialog);
        review.separator();
        review.button("Add sheet", () -> {
            if (!structureOk()) return;
            autoUndo("Add sheet");
            Sheet ns = workbook.addSheet();
            markDirty();
            grid.setData(workbook, ns);
            rebuildTabs();
        });
        review.button("Copy sheet", () -> duplicateSheet(grid.getSheet()));
        review.button("Move sheet\u2026", () -> moveSheetDialog(grid.getSheet()));
        review.button("Rename sheet", () -> renameSheet(grid.getSheet()));
        review.button("Delete sheet", () -> deleteSheet(grid.getSheet()));
        review.button("Hide sheet", () -> hideSheet(grid.getSheet()));
        review.button("Unhide sheet\u2026", this::unhideSheetDialog);
        review.button("Tab colour\u2026", () -> tabColorDialog(grid.getSheet()));

        Ribbon.Page view = ribbon.page("View");
        view.button("Zoom \u2212", () -> grid.zoomBy(1f / 1.2f));
        zoomButton = view.button("100%", () -> grid.setZoom(1f));
        view.button("Zoom +", () -> grid.zoomBy(1.2f));
        view.button("Zoom\u2026", () -> ViewDialogs.zoom(this, grid));
        view.button("Zoom to selection", () -> grid.zoomToSelection());
        view.separator();
        view.button("Freeze top row", () -> freeze(1, 0));
        view.button("Freeze first column", () -> freeze(0, 1));
        view.button("Freeze at selection", () -> freezeAtSelection(false));
        view.button("Split at selection", () -> freezeAtSelection(true));
        view.button("Remove freeze/split", () -> {
            pushUndo();
            grid.clearPanes();
            markDirty();
        });
        view.separator();
        view.button("Normal", () -> setViewMode(0));
        view.button("Page Layout", () -> setViewMode(1));
        view.button("Page Break Preview", () -> setViewMode(2));
        view.button("Gridlines", () -> {
            Sheet s = grid.getSheet();
            s.showGrid = !s.showGrid;
            viewChanged("Gridlines " + (s.showGrid ? "on" : "off"));
        });
        view.button("Headings", () -> {
            Sheet s = grid.getSheet();
            s.showHeadings = !s.showHeadings;
            viewChanged("Headings " + (s.showHeadings ? "on" : "off"));
        });
        view.button("Show formulas", () -> {
            Sheet s = grid.getSheet();
            s.showFormulas = !s.showFormulas;
            viewChanged("Formulas " + (s.showFormulas ? "shown" : "hidden"));
        });
        view.separator();
        view.separator();
        view.button("Touch settings\u2026", this::touchSettings);
        view.button("One-handed mode", () -> {
            boolean now = !touchPrefs().getBoolean("onehand", false);
            touchPrefs().edit().putBoolean("onehand", now).apply();
            setOneHanded(now);
        });
        view.button("Select all", () -> grid.selectAll());
        view.button("Go to\u2026", this::showGoTo);
        view.button("Unhide all", () -> {
            grid.unhideAll();
            onSelectionChanged();
        });

        Ribbon.Page print = ribbon.page("Print");
        print.button("Print preview", () -> PrintDialogs.preview(printHost));
        print.button("Print\u2026", () -> PrintDialogs.choose(printHost, true, job -> PrintDialogs.print(printHost, job)));
        print.button("Export PDF\u2026", this::startPdfExport);
        print.button("Export CSV\u2026", this::startCsvExport);
        print.button("Export picture\u2026", this::startPngExport);
        print.separator();
        print.button("Page setup\u2026", () -> printHost.editPageSetup(null));
        print.button("Header & footer\u2026", () -> printHost.editPageSetup(null));
        print.button("Set print area", () -> {
            grid.getSheet().page.printArea = selectionRect();
            viewChanged("Print area set");
        });
        print.button("Clear print area", () -> {
            grid.getSheet().page.printArea = null;
            viewChanged("Print area cleared");
        });
        print.button("Repeat rows at top", () -> {
            grid.getSheet().page.titleRows = new int[]{grid.selMinRow(), grid.selMaxRow()};
            viewChanged("Rows " + (grid.selMinRow() + 1) + ":" + (grid.selMaxRow() + 1) + " repeat on every page");
        });
        print.button("Repeat columns at left", () -> {
            grid.getSheet().page.titleCols = new int[]{grid.selMinCol(), grid.selMaxCol()};
            viewChanged("Columns " + Sheet.colToLetters(grid.selMinCol()) + ":" + Sheet.colToLetters(grid.selMaxCol()) + " repeat on every page");
        });
        print.button("Clear print titles", () -> {
            grid.getSheet().page.titleRows = null;
            grid.getSheet().page.titleCols = null;
            viewChanged("Print titles cleared");
        });
        print.button("Insert page break", () -> {
            Sheet s = grid.getSheet();
            if (grid.selMinRow() > 0) s.page.rowBreaks.add(grid.selMinRow() - 1);
            if (grid.selMinCol() > 0) s.page.colBreaks.add(grid.selMinCol() - 1);
            viewChanged("Page break inserted");
        });
        print.button("Reset page breaks", () -> {
            grid.getSheet().page.rowBreaks.clear();
            grid.getSheet().page.colBreaks.clear();
            viewChanged("Page breaks reset");
        });
    }

    /**
     * Whole row(s) selected: freeze through the last selected row. Whole column(s): through the last selected column.
     * Otherwise freeze the rows above and the columns left of the selection's top-left cell.
     */
    private void freezeAtSelection(boolean split) {
        Sheet s = grid.getSheet();
        boolean wholeRows = grid.selMinCol() == 0 && grid.selMaxCol() >= s.colCount - 1;
        boolean wholeCols = grid.selMinRow() == 0 && grid.selMaxRow() >= s.rowCount - 1;
        int rows, cols;
        if (wholeRows && !wholeCols) { rows = grid.selMaxRow() + 1; cols = 0; }
        else if (wholeCols && !wholeRows) { cols = grid.selMaxCol() + 1; rows = 0; }
        else { rows = grid.selMinRow(); cols = grid.selMinCol(); }
        if (split) splitAt(rows, cols); else freeze(rows, cols);
    }

    private void freeze(int rows, int cols) {
        if (rows == 0 && cols == 0) {
            toast("Select a cell below / right of the area to freeze.");
            return;
        }
        if (!grid.panesFit(rows, cols)) {
            toast("That area is too large to freeze on this screen. Zoom out or choose a smaller area.");
            return;
        }
        pushUndo();
        grid.freezePanes(rows, cols);
        markDirty();
    }

    private void splitAt(int rows, int cols) {
        if (rows == 0 && cols == 0) {
            toast("Select a cell below / right of where the window should split.");
            return;
        }
        if (!grid.panesFit(rows, cols)) {
            toast("That split is too large for this screen.");
            return;
        }
        pushUndo();
        grid.splitWindow(rows, cols);
        markDirty();
    }

    private void setViewMode(int mode) {
        grid.getSheet().viewMode = mode;
        viewChanged(null);
    }

    private void viewChanged(String msg) {
        grid.applyViewSettings();
        markDirty();
        if (msg != null) toast(msg);
    }

    // ---------------- touch: context menu, one-handed mode, shortcuts ----------------

    private void showContextMenu() {
        final String[] items = {"Cut", "Copy", "Paste", "Paste special\u2026", "Clear contents", "Insert row", "Insert column",
                "Delete row", "Delete column", "Sort A \u2192 Z", "Filter on / off", "Freeze at this cell", "Go to\u2026", "Open link", "Hyperlink\u2026"};
        new AlertDialog.Builder(this).setItems(items, (d, i) -> {
            String pg = i <= 3 ? "Home" : i >= 5 && i <= 8 ? "Cells" : i == 9 || i == 10 ? "Data" : i == 14 ? "Review" : "View";
            String lb = i == 9 ? "Sort\u2026" : i == 10 ? "Filter" : items[i];
            if (i != 4 && !ribbonAllowed(pg, lb)) return;
            switch (i) {
                case 0:
                    copyOrCut(true);
                    break;
                case 1:
                    copyOrCut(false);
                    break;
                case 2:
                    pasteNormal();
                    break;
                case 3:
                    showPasteSpecial();
                    break;
                case 4:
                    clearSelection();
                    break;
                case 5:
                    structure(true, true);
                    break;
                case 6:
                    structure(false, true);
                    break;
                case 7:
                    structure(true, false);
                    break;
                case 8:
                    structure(false, false);
                    break;
                case 9:
                    DataDialogs.sortDialog(dataHost);
                    break;
                case 10:
                    DataDialogs.toggleFilter(dataHost);
                    break;
                case 11:
                    freeze(grid.selMinRow(), grid.selMinCol());
                    break;
                case 12:
                    showGoTo();
                    break;
                case 13:
                    ToolDialogs.openLink(toolHost);
                    break;
                default:
                    ToolDialogs.hyperlink(toolHost);
            }
        }).show();
    }

    private android.content.SharedPreferences touchPrefs() {
        return getSharedPreferences("officelite_touch", MODE_PRIVATE);
    }

    private void applyTouchPrefs() {
        grid.hapticsOn = touchPrefs().getBoolean("haptics", true);
        grid.snapScroll = touchPrefs().getBoolean("snap", false);
        setOneHanded(touchPrefs().getBoolean("onehand", false));
    }

    private LinearLayout navPad;

    private void setOneHanded(boolean on) {
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) grid.getLayoutParams();
        int top = on ? (int) (getResources().getDisplayMetrics().heightPixels * 0.22f) : 0;
        if (lp.topMargin != top) {
            lp.topMargin = top;
            grid.setLayoutParams(lp);
        }
        ViewGroup root = findViewById(android.R.id.content);
        if (navPad != null) {
            root.removeView(navPad);
            navPad = null;
        }
        if (!on) return;
        final boolean right = touchPrefs().getBoolean("padRight", true);
        navPad = new LinearLayout(this);
        navPad.setOrientation(LinearLayout.VERTICAL);
        navPad.setBackgroundColor(0xE6F1F3F4);
        navPad.setPadding(dp(4), dp(4), dp(4), dp(4));
        navPad.addView(padRow(null, "\u25B2", null, 0));
        navPad.addView(padRow("\u25C0", "\u2715", "\u25B6", 2));
        navPad.addView(padRow(null, "\u25BC", null, 1));
        LinearLayout last = new LinearLayout(this);
        last.setOrientation(LinearLayout.HORIZONTAL);
        last.addView(padButton("Edit", v -> {
            formulaBar.requestFocus();
            formulaBar.setSelection(formulaBar.getText().length());
        }), new LinearLayout.LayoutParams(dp(78), dp(44)));
        last.addView(padButton("\u21C4", v -> {
            touchPrefs().edit().putBoolean("padRight", !right).apply();
            setOneHanded(true);
        }), new LinearLayout.LayoutParams(dp(44), dp(44)));
        navPad.addView(last);
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                (right ? android.view.Gravity.END : android.view.Gravity.START) | android.view.Gravity.BOTTOM);
        flp.bottomMargin = dp(60);
        root.addView(navPad, flp);
    }

    private Button padButton(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(0, 0, 0, 0);
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout padRow(String l, String m, String r, final int mode) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        String[] labels = {l, m, r};
        for (int i = 0; i < 3; i++) {
            final int k = i;
            if (labels[i] == null) {
                row.addView(new View(this), new LinearLayout.LayoutParams(dp(44), dp(44)));
                continue;
            }
            Button b = padButton(labels[i], v -> {
                if (mode == 0) grid.keyMove(-1, 0, false, false);
                else if (mode == 1) grid.keyMove(1, 0, false, false);
                else if (k == 0) grid.keyMove(0, -1, false, false);
                else if (k == 2) grid.keyMove(0, 1, false, false);
                else {
                    touchPrefs().edit().putBoolean("onehand", false).apply();
                    setOneHanded(false);
                }
            });
            row.addView(b, new LinearLayout.LayoutParams(dp(44), dp(44)));
        }
        return row;
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        if (e.getAction() == android.view.KeyEvent.ACTION_DOWN && grid != null && grid.getSheet() != null
                && !(getCurrentFocus() instanceof EditText) && handleShortcut(e)) return true;
        return super.dispatchKeyEvent(e);
    }

    private boolean handleShortcut(android.view.KeyEvent e) {
        boolean ctrl = e.isCtrlPressed(), shift = e.isShiftPressed(), alt = e.isAltPressed();
        if (ctrl && e.getAction() == android.view.KeyEvent.ACTION_DOWN) {
            int kc = e.getKeyCode();
            if (kc == android.view.KeyEvent.KEYCODE_F || kc == android.view.KeyEvent.KEYCODE_H) {
                showFind(kc == android.view.KeyEvent.KEYCODE_H);
                return true;
            }
            if (kc == android.view.KeyEvent.KEYCODE_P) {
                PrintDialogs.preview(printHost);
                return true;
            }
        }
        if (e.getKeyCode() != android.view.KeyEvent.KEYCODE_Z && e.getKeyCode() != android.view.KeyEvent.KEYCODE_Y) autoUndo("Shortcut " + android.view.KeyEvent.keyCodeToString(e.getKeyCode()).replace("KEYCODE_", ""));
        int k = e.getKeyCode();
        Sheet s = grid.getSheet();
        if (viewOnly) {
            boolean nav = k >= android.view.KeyEvent.KEYCODE_DPAD_UP && k <= android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                    || k == android.view.KeyEvent.KEYCODE_PAGE_UP || k == android.view.KeyEvent.KEYCODE_PAGE_DOWN
                    || k == android.view.KeyEvent.KEYCODE_MOVE_HOME || k == android.view.KeyEvent.KEYCODE_MOVE_END
                    || ctrl && (k == android.view.KeyEvent.KEYCODE_C || k == android.view.KeyEvent.KEYCODE_A || k == android.view.KeyEvent.KEYCODE_G);
            if (!nav) return false;
        }
        switch (k) {
            case android.view.KeyEvent.KEYCODE_DPAD_UP:
                grid.keyMove(-1, 0, shift, ctrl);
                return true;
            case android.view.KeyEvent.KEYCODE_DPAD_DOWN:
                grid.keyMove(1, 0, shift, ctrl);
                return true;
            case android.view.KeyEvent.KEYCODE_DPAD_LEFT:
                grid.keyMove(0, -1, shift, ctrl);
                return true;
            case android.view.KeyEvent.KEYCODE_DPAD_RIGHT:
                grid.keyMove(0, 1, shift, ctrl);
                return true;
            case android.view.KeyEvent.KEYCODE_ENTER:
            case android.view.KeyEvent.KEYCODE_NUMPAD_ENTER:
                grid.keyMove(shift ? -1 : 1, 0, false, false);
                return true;
            case android.view.KeyEvent.KEYCODE_TAB:
                grid.keyMove(0, shift ? -1 : 1, false, false);
                return true;
            case android.view.KeyEvent.KEYCODE_PAGE_UP:
                grid.page(-1);
                return true;
            case android.view.KeyEvent.KEYCODE_PAGE_DOWN:
                grid.page(1);
                return true;
            case android.view.KeyEvent.KEYCODE_MOVE_HOME:
                grid.selectCell(ctrl ? 0 : grid.getActiveRow(), 0);
                return true;
            case android.view.KeyEvent.KEYCODE_MOVE_END:
                if (ctrl) grid.selectEnd();
                else grid.selectCell(grid.getActiveRow(), s.usedMaxCol());
                return true;
            case android.view.KeyEvent.KEYCODE_FORWARD_DEL:
            case android.view.KeyEvent.KEYCODE_DEL:
                clearSelection();
                return true;
            case android.view.KeyEvent.KEYCODE_F2:
                formulaBar.requestFocus();
                formulaBar.setSelection(formulaBar.getText().length());
                return true;
            case android.view.KeyEvent.KEYCODE_SPACE:
                if (ctrl) {
                    grid.selectLine(false);
                    return true;
                }
                if (shift) {
                    grid.selectLine(true);
                    return true;
                }
                break;
            case android.view.KeyEvent.KEYCODE_EQUALS:
                if (alt) {
                    formulaBar.setText("=SUM()");
                    formulaBar.requestFocus();
                    formulaBar.setSelection(5);
                    return true;
                }
                break;
            default:
                break;
        }
        if (ctrl) {
            switch (k) {
                case android.view.KeyEvent.KEYCODE_C:
                    copyOrCut(false);
                    return true;
                case android.view.KeyEvent.KEYCODE_X:
                    copyOrCut(true);
                    return true;
                case android.view.KeyEvent.KEYCODE_V:
                    if (shift) showPasteSpecial();
                    else pasteNormal();
                    return true;
                case android.view.KeyEvent.KEYCODE_Z:
                    undo();
                    return true;
                case android.view.KeyEvent.KEYCODE_Y:
                    redo();
                    return true;
                case android.view.KeyEvent.KEYCODE_A:
                    grid.selectAll();
                    return true;
                case android.view.KeyEvent.KEYCODE_B:
                    if (ribbonAllowed("Home", "Bold")) toggleBold();
                    return true;
                case android.view.KeyEvent.KEYCODE_I:
                    if (ribbonAllowed("Home", "Italic")) toggleItalic();
                    return true;
                case android.view.KeyEvent.KEYCODE_U:
                    if (ribbonAllowed("Home", "Underline")) toggleUnderline();
                    return true;
                case android.view.KeyEvent.KEYCODE_S:
                    save();
                    return true;
                case android.view.KeyEvent.KEYCODE_G:
                case android.view.KeyEvent.KEYCODE_F:
                    showGoTo();
                    return true;
                default:
                    return false;
            }
        }
        // typing a printable character starts editing the active cell
        int ch = e.getUnicodeChar();
        if (!alt && ch >= 32 && ch != 127 && !Character.isISOControl(ch)) {
            formulaBar.setText(String.valueOf((char) ch));
            formulaBar.requestFocus();
            formulaBar.setSelection(1);
            return true;
        }
        return false;
    }

    private void touchSettings() {
        final android.content.SharedPreferences sp = touchPrefs();
        final String[] items = {"Haptic feedback", "Snap scrolling to cells", "One-handed mode"};
        final boolean[] on = {sp.getBoolean("haptics", true), sp.getBoolean("snap", false), sp.getBoolean("onehand", false)};
        new AlertDialog.Builder(this).setTitle("Touch settings").setMultiChoiceItems(items, on, (d, i, v) -> on[i] = v)
                .setPositiveButton("OK", (d, w) -> {
                    sp.edit().putBoolean("haptics", on[0]).putBoolean("snap", on[1]).putBoolean("onehand", on[2]).apply();
                    applyTouchPrefs();
                }).setNegativeButton("Cancel", null).show();
    }

    private void updateZoomLabel() {
        if (zoomButton != null) zoomButton.setText(Math.round(grid.getZoom() * 100) + "%");
    }

    private void updateSizeLabel() {
        if (sizeButton == null) return;
        int fs = grid.getSheet().get(grid.getActiveRow(), grid.getActiveCol()).fontSize();
        sizeButton.setText(String.valueOf(fs == 0 ? 11 : fs));
    }

    private void applyFontSize(final int pt) {
        withSelection(c -> c.fontSize(pt == 11 ? 0 : pt));
        grid.fitRowsToFont(pt);
        updateSizeLabel();
    }

    private void stepFontSize(int dir) {
        int fs = grid.getSheet().get(grid.getActiveRow(), grid.getActiveCol()).fontSize();
        int cur = fs == 0 ? 11 : fs;
        int idx = 0;
        for (int i = 0; i < FONT_SIZES.length; i++) {
            if (FONT_SIZES[i] <= cur) idx = i;
        }
        if (dir > 0 && FONT_SIZES[idx] == cur) idx++;
        else if (dir < 0 && FONT_SIZES[idx] == cur) idx--;
        idx = Math.max(0, Math.min(FONT_SIZES.length - 1, idx));
        applyFontSize(FONT_SIZES[idx]);
    }

    private void chooseFontSize() {
        final String[] names = new String[FONT_SIZES.length];
        for (int i = 0; i < names.length; i++) names[i] = String.valueOf(FONT_SIZES[i]);
        new AlertDialog.Builder(this).setTitle("Font size")
                .setItems(names, (d, which) -> applyFontSize(FONT_SIZES[which])).show();
    }

    private void chooseTextColor() {
        FormatDialogs.pickColor(this, "Text colour", "Automatic (black)",
                color -> withSelection(c -> c.textColor(color)));
    }

    private void toggleStrike() {
        final boolean v = !grid.getSheet().get(grid.getActiveRow(), grid.getActiveCol()).strike();
        withSelection(c -> c.strike(v));
    }

    private void toggleWrap() {
        final boolean v = !grid.getSheet().get(grid.getActiveRow(), grid.getActiveCol()).wrap();
        withSelection(c -> c.wrap(v));
        grid.autoFitSelectedRows();
    }

    private void stepIndent(final int delta) {
        withSelection(c -> {
            c.indent(Math.max(0, Math.min(15, c.indent() + delta)));
            if (delta > 0 && c.hAlign() == 0) c.hAlign(1);
        });
    }

    private void setVAlign(final int a) {
        withSelection(c -> c.vAlign(a));
    }

    private final FormatDialogs.Host fmtHost = new FormatDialogs.Host() {
        @Override
        public Context ctx() {
            return SheetActivity.this;
        }

        @Override
        public Cell active() {
            return grid.getSheet().get(grid.getActiveRow(), grid.getActiveCol());
        }

        @Override
        public void apply(FormatDialogs.Op op) {
            withSelection(op::apply);
        }

        @Override
        public void borders(int where, int style, int color) {
            applyBorders(where, style, color);
        }

        @Override
        public void toast(String s) {
            SheetActivity.this.toast(s);
        }

        @Override
        public void restyle(String name, Cell template) {
            pushUndoAllSheets();
            int n = CellStyles.restyle(workbook, name, template);
            if (n > 0) {
                grid.refreshValues();
                grid.refreshLayout();
            }
        }
    };

    private final CondDialogs.Host condHost = new CondDialogs.Host() {
        @Override
        public Context ctx() {
            return SheetActivity.this;
        }

        @Override
        public Sheet sheet() {
            return grid.getSheet();
        }

        @Override
        public List<int[]> selection() {
            return grid.selectionRanges();
        }

        @Override
        public String activeValue() {
            Cell c = grid.getSheet().get(grid.getActiveRow(), grid.getActiveCol());
            return c.isNumeric && c.error == null ? FormulaEngine.general(c.computedNumber) : null;
        }

        @Override
        public void pushUndo() {
            SheetActivity.this.pushUndo();
        }

        @Override
        public void changed() {
            grid.getSheet().touch();
            grid.refreshValues();
            updateStatus();
        }

        @Override
        public void toast(String s) {
            SheetActivity.this.toast(s);
        }
    };

    private static final long MAX_BORDER_CELLS = 200_000L;

    /** Applies a border to the selection by position (outside / inside / one edge / all / none). */
    private void applyBorders(int where, int style, int color) {
        Sheet s = grid.getSheet();
        List<int[]> ranges = grid.selectionRanges();
        if (area(ranges) > MAX_BORDER_CELLS) {
            toast("Selection too large for borders - select a smaller area");
            return;
        }
        pushUndo();
        final boolean none = where == FormatDialogs.BORDER_NONE;
        final int st = none ? 0 : style;
        final int col = none ? 0 : color;
        for (int[] rg : ranges) {
            int r0 = rg[0], c0 = rg[1], r1 = rg[2], c1 = rg[3];
            for (int r = r0; r <= r1; r++) {
                for (int c = c0; c <= c1; c++) {
                    boolean top = r == r0, bottom = r == r1, left = c == c0, right = c == c1;
                    boolean[] side;
                    switch (where) {
                        case FormatDialogs.BORDER_OUTSIDE:
                            side = new boolean[]{top, left, bottom, right};
                            break;
                        case FormatDialogs.BORDER_INSIDE:
                            side = new boolean[]{!top, !left, !bottom, !right};
                            break;
                        case FormatDialogs.BORDER_TOP:
                            side = new boolean[]{top, false, false, false};
                            break;
                        case FormatDialogs.BORDER_LEFT:
                            side = new boolean[]{false, left, false, false};
                            break;
                        case FormatDialogs.BORDER_BOTTOM:
                            side = new boolean[]{false, false, bottom, false};
                            break;
                        case FormatDialogs.BORDER_RIGHT:
                            side = new boolean[]{false, false, false, right};
                            break;
                        default: // all, none
                            side = new boolean[]{true, true, true, true};
                    }
                    if (!side[0] && !side[1] && !side[2] && !side[3]) continue;
                    Cell cell = none ? s.getIfPresent(r, c) : s.get(r, c);
                    if (cell != null) {
                        cell.normalizeBorder();
                        for (int i = 0; i < 4; i++) {
                            if (side[i]) cell.setSide(i, st, col);
                        }
                        s.set(r, c, cell);
                    }
                    // the neighbouring cell shares the edge: keep its facing side in step (only outside the range)
                    if (side[0] && r == r0 && r > 0) setNeighbour(s, r - 1, c, 2, st, col, none);
                    if (side[2] && r == r1 && r < s.rowCount - 1) setNeighbour(s, r + 1, c, 0, st, col, none);
                    if (side[1] && c == c0 && c > 0) setNeighbour(s, r, c - 1, 3, st, col, none);
                    if (side[3] && c == c1 && c < s.colCount - 1) setNeighbour(s, r, c + 1, 1, st, col, none);
                }
            }
        }
        grid.refreshValues();
        updateStatus();
    }

    private static void setNeighbour(Sheet s, int r, int c, int side, int st, int col, boolean none) {
        Cell nb = none ? s.getIfPresent(r, c) : s.get(r, c);
        if (nb == null) return;
        nb.normalizeBorder();
        nb.setSide(side, st, col);
        s.set(r, c, nb);
    }

    private void toggleUnderline() {
        final boolean v = !grid.getSheet().get(grid.getActiveRow(), grid.getActiveCol()).underline();
        withSelection(c -> c.underline(v));
    }

    private void toggleBorder() {
        final boolean v = !grid.getSheet().get(grid.getActiveRow(), grid.getActiveCol()).border();
        withSelection(c -> c.border(v));
    }

    private void setAlign(final int a) {
        withSelection(c -> c.hAlign(a));
    }

    // ---------------- clipboard ----------------

    /** True (with a message) when a protected sheet has locked cells in any of the ranges. */
    private boolean blockedRanges(List<int[]> ranges) {
        Sheet s = grid.getSheet();
        if (s.protection == null) return false;
        for (int[] r : ranges) {
            if (!s.canEditRange(r[0], r[1], r[2], r[3])) {
                toast("The sheet is protected: locked cells cannot be changed.");
                return true;
            }
        }
        return false;
    }

    /** Same check for the block a paste would fill, starting at the selection's top-left cell. */
    private boolean blockedPaste(boolean transpose) {
        Sheet s = grid.getSheet();
        if (s.protection == null) return false;
        int r0 = grid.selMinRow(), c0 = grid.selMinCol();
        int rows = Math.max(1, clipboard.copiedRows()), cols = Math.max(1, clipboard.copiedCols());
        if (transpose) {
            int tmp = rows;
            rows = cols;
            cols = tmp;
        }
        List<int[]> l = new ArrayList<>();
        l.add(new int[]{r0, c0, Math.min(s.rowCount - 1, r0 + rows - 1), Math.min(s.colCount - 1, c0 + cols - 1)});
        return blockedRanges(l);
    }

    private void copyOrCut(boolean cut) {
        Sheet s = grid.getSheet();
        if (cut && blockedRanges(effectiveRanges(false))) return;
        if (grid.isMultiRange()) {
            toast("Copy and cut work on one range at a time");
            return;
        }
        int[] rg = effectiveRanges(false).get(0);
        long n = area(java.util.Collections.singletonList(rg));
        if (n > 300000) {
            toast("Range too large to copy - select a smaller area");
            return;
        }
        if (cut) clipboard.cutRange(s, rg[0], rg[1], rg[2], rg[3]);
        else clipboard.copyRange(s, rg[0], rg[1], rg[2], rg[3]);
        toast((cut ? "Cut " : "Copied ") + n + " cell(s)");
    }

    private void pasteNormal() {
        if (!clipboard.hasContent()) {
            toast("Nothing copied yet");
            return;
        }
        if (blockedPaste(false)) return;
        pushUndoForPaste();
        clipboard.paste(grid.getSheet(), grid.selMinRow(), grid.selMinCol(), ClipboardManager.PasteMode.ALL, false);
        grid.recalculate();
        updateStatus();
    }

    /** Quick toolbar "Values": pastes only the values of the copied cells (formulas become their results). */
    private void pasteValues() {
        if (!clipboard.hasContent()) {
            toast("Nothing copied yet");
            return;
        }
        if (blockedPaste(false)) return;
        pushUndo("Paste values");
        clipboard.paste(grid.getSheet(), grid.selMinRow(), grid.selMinCol(), ClipboardManager.PasteMode.VALUES_ONLY, false);
        grid.recalculate();
        updateStatus();
    }

    // ---- Format Painter: copy the format of the selection, then select the target and tap "Paint" ----
    private final ClipboardManager painterClip = new ClipboardManager();
    private boolean painterOn;

    private void formatPainter() {
        if (painterOn) {
            applyPainter();
            return;
        }
        if (grid.isMultiRange()) {
            toast("Select one range to copy the format from");
            return;
        }
        int[] rg = effectiveRanges(false).get(0);
        if (area(java.util.Collections.singletonList(rg)) > 100000) {
            toast("Range too large for the Format Painter");
            return;
        }
        painterClip.copyRange(grid.getSheet(), rg[0], rg[1], rg[2], rg[3]);
        painterOn = true;
        grid.painterArmed = true;
        toast("Format copied. Select the cells to format, then tap Paint.");
        grid.invalidate();
    }

    private void applyPainter() {
        painterOn = false;
        grid.painterArmed = false;
        int rows = Math.max(1, painterClip.copiedRows()), cols = Math.max(1, painterClip.copiedCols());
        List<int[]> targets = effectiveRanges(false);
        if (blockedRanges(targets)) {
            grid.invalidate();
            return;
        }
        pushUndo("Format painter");
        Sheet s = grid.getSheet();
        for (int[] t : targets) {
            // the copied block is repeated to cover a bigger target
            for (int r = t[0]; r <= t[2]; r += rows) {
                for (int c = t[1]; c <= t[3]; c += cols) painterClip.paste(s, r, c, ClipboardManager.PasteMode.FORMATS_ONLY, false);
            }
        }
        grid.recalculate();
        updateStatus();
        grid.invalidate();
    }

    /** AutoSum: a lone empty cell gets =SUM of the numbers above (or to the left); a range gets totals under each column. */
    private void autoSum() {
        Sheet s = grid.getSheet();
        int r0 = grid.selMinRow(), c0 = grid.selMinCol(), r1 = grid.selMaxRow(), c1 = grid.selMaxCol();
        boolean single = r0 == r1 && c0 == c1;
        if (single) {
            if (blockedRanges(java.util.Collections.singletonList(new int[]{r0, c0, r0, c0}))) return;
            int up = r0;
            while (up > 0 && isNum(s, up - 1, c0)) up--;
            if (up < r0) {
                pushUndo("AutoSum");
                s.setRawContent(r0, c0, "=SUM(" + Sheet.cellRef(up, c0) + ":" + Sheet.cellRef(r0 - 1, c0) + ")");
            } else {
                int lf = c0;
                while (lf > 0 && isNum(s, r0, lf - 1)) lf--;
                if (lf == c0) {
                    toast("No numbers above or to the left to add up");
                    return;
                }
                pushUndo("AutoSum");
                s.setRawContent(r0, c0, "=SUM(" + Sheet.cellRef(r0, lf) + ":" + Sheet.cellRef(r0, c0 - 1) + ")");
            }
        } else {
            if (r1 + 1 >= s.rowCount) {
                toast("No room under the selection for the totals");
                return;
            }
            if (blockedRanges(java.util.Collections.singletonList(new int[]{r1 + 1, c0, r1 + 1, c1}))) return;
            pushUndo("AutoSum");
            for (int c = c0; c <= c1; c++) {
                s.setRawContent(r1 + 1, c, "=SUM(" + Sheet.cellRef(r0, c) + ":" + Sheet.cellRef(r1, c) + ")");
            }
        }
        grid.recalculate();
        onSelectionChanged();
        grid.invalidate();
    }

    private static boolean isNum(Sheet s, int r, int c) {
        Cell x = s.getIfPresent(r, c);
        return x != null && !x.isEmpty() && x.isNumeric;
    }

    private void pushUndoForPaste() {
        pushUndo();
    }

    private void showPasteSpecial() {
        if (!clipboard.hasContent()) {
            toast("Nothing copied yet");
            return;
        }
        View v = getLayoutInflater().inflate(R.layout.dialog_paste_special, null);
        final RadioGroup modes = v.findViewById(R.id.pasteModeGroup);
        final RadioGroup ops = v.findViewById(R.id.opGroup);
        final CheckBox skip = v.findViewById(R.id.checkSkipBlanks);
        final CheckBox transpose = v.findViewById(R.id.checkTranspose);

        new AlertDialog.Builder(this).setTitle("Paste special").setView(v)
                .setPositiveButton("Paste", (d, w) -> {
                    int m = modes.getCheckedRadioButtonId();
                    ClipboardManager.PasteMode mode = ClipboardManager.PasteMode.ALL;
                    if (m == R.id.radioValues) mode = ClipboardManager.PasteMode.VALUES_ONLY;
                    else if (m == R.id.radioValuesFormats) mode = ClipboardManager.PasteMode.VALUES_AND_FORMATS;
                    else if (m == R.id.radioFormulas) mode = ClipboardManager.PasteMode.FORMULAS_ONLY;
                    else if (m == R.id.radioFormats) mode = ClipboardManager.PasteMode.FORMATS_ONLY;
                    else if (m == R.id.radioLink) mode = ClipboardManager.PasteMode.LINK;

                    int o = ops.getCheckedRadioButtonId();
                    ClipboardManager.Operation op = ClipboardManager.Operation.NONE;
                    if (o == R.id.opAdd) op = ClipboardManager.Operation.ADD;
                    else if (o == R.id.opSubtract) op = ClipboardManager.Operation.SUBTRACT;
                    else if (o == R.id.opMultiply) op = ClipboardManager.Operation.MULTIPLY;
                    else if (o == R.id.opDivide) op = ClipboardManager.Operation.DIVIDE;

                    if (blockedPaste(transpose.isChecked())) return;
                    pushUndo();
                    clipboard.paste(grid.getSheet(), grid.selMinRow(), grid.selMinCol(), mode,
                            transpose.isChecked(), op, skip.isChecked());
                    grid.recalculate();
                    updateStatus();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ---------------- range / structure operations ----------------

    private void clearSelection() {
        if (blockedRanges(effectiveRanges(false))) return;
        pushUndo();
        for (int[] rg : effectiveRanges(false)) {
            grid.getSheet().clearContents(rg[0], rg[1], rg[2], rg[3]);
        }
        grid.recalculate();
        onSelectionChanged();
    }

    private void fill(boolean down) {
        int[] rg = effectiveRanges(false).get(0);
        if (area(java.util.Collections.singletonList(rg)) > Sheet.MAX_OP_CELLS) {
            toast("Range too large");
            return;
        }
        if (blockedRanges(java.util.Collections.singletonList(rg))) return;
        pushUndo();
        Sheet s = grid.getSheet();
        if (down) RangeOps.fillDown(s, rg[0], rg[1], rg[2], rg[3]);
        else RangeOps.fillRight(s, rg[0], rg[1], rg[2], rg[3]);
        grid.recalculate();
        updateStatus();
    }

    /** Drag of the fill handle: auto-fill series (numbers, Item 1.., months, weekdays, formulas). */
    private void doFill(int r0, int c0, int r1, int c1, int dir, int count) {
        if (count > 200000) count = 200000;
        if (grid.getSheet().protection != null) {
            int fr0 = r0, fc0 = c0, fr1 = r1, fc1 = c1;
            if (dir == FillSeries.DOWN) fr1 = Math.min(grid.getSheet().rowCount - 1, r1 + count);
            else if (dir == FillSeries.UP) fr0 = Math.max(0, r0 - count);
            else if (dir == FillSeries.RIGHT) fc1 = Math.min(grid.getSheet().colCount - 1, c1 + count);
            else fc0 = Math.max(0, c0 - count);
            if (blockedRanges(java.util.Collections.singletonList(new int[]{fr0, fc0, fr1, fc1}))) return;
        }
        pushUndo();
        Sheet s = grid.getSheet();
        int[] t = FillSeries.fill(s, r0, c0, r1, c1, dir, count);
        grid.recalculate();
        if (t == null) {
            toast("Nothing to fill");
            return;
        }
        grid.selectRange(Math.min(r0, t[0]), Math.min(c0, t[1]), Math.max(r1, t[2]), Math.max(c1, t[3]), false);
    }

    private void sort(boolean asc) {
        Sheet s = grid.getSheet();
        int[] rg = effectiveRanges(false).get(0);
        int[] b;
        boolean header;
        int key = grid.getActiveCol();
        if (s.filter != null && s.filter.inRange(grid.getActiveRow(), grid.getActiveCol())) {
            b = s.filter.range.clone();
            header = true;
        } else if (rg[0] == rg[2] && rg[1] == rg[3]) {
            b = DataOps.currentRegion(s, rg[0], rg[1]);
            header = DataOps.detectHeader(s, b[0], b[1], b[2], b[3]);
        } else {
            b = s.effectiveRange(rg[0], rg[1], rg[2], rg[3]);
            header = false;
        }
        if (key < b[1] || key > b[3]) key = b[1];
        if (blockedRanges(java.util.Collections.singletonList(b))) return;
        pushUndo();
        grid.recalculate();
        List<DataOps.SortKey> keys = new ArrayList<>();
        keys.add(new DataOps.SortKey(key, asc));
        String err = DataOps.sort(s, b[0], b[1], b[2], b[3], keys, header, false);
        if (err != null) toast(err);
        grid.recalculate();
        updateStatus();
    }

    // ---------------- group / outline ----------------

    private void afterOutline() {
        grid.refreshLayout();
        onSelectionChanged();
        markDirty();
    }

    private void groupSelection(final boolean group) {
        final Sheet s = grid.getSheet();
        final int r0 = grid.selMinRow(), r1 = grid.selMaxRow(), c0 = grid.selMinCol(), c1 = grid.selMaxCol();
        boolean wholeRows = c0 == 0 && c1 >= s.colCount - 1, wholeCols = r0 == 0 && r1 >= s.rowCount - 1;
        if (wholeRows != wholeCols) {
            doGroup(wholeRows, group, wholeRows ? r0 : c0, wholeRows ? r1 : c1);
            return;
        }
        new android.app.AlertDialog.Builder(this).setTitle(group ? "Group" : "Ungroup")
                .setItems(new String[]{"Rows", "Columns"}, (d, which) -> doGroup(which == 0, group, which == 0 ? r0 : c0, which == 0 ? r1 : c1)).show();
    }

    private void doGroup(boolean rows, boolean group, int a, int b) {
        pushUndo();
        if (group) Outline.group(grid.getSheet(), rows, a, b);
        else Outline.ungroup(grid.getSheet(), rows, a, b);
        afterOutline();
    }

    private void outlineDetail(boolean hide) {
        Sheet s = grid.getSheet();
        boolean wholeCols = grid.selMinRow() == 0 && grid.selMaxRow() >= s.rowCount - 1;
        pushUndo();
        if (wholeCols) Outline.setDetail(s, false, grid.selMinCol(), grid.selMaxCol(), hide);
        else Outline.setDetail(s, true, grid.selMinRow(), grid.selMaxRow(), hide);
        afterOutline();
    }

    private void outlineLevel(int n) {
        Sheet s = grid.getSheet();
        if (Outline.maxLevel(s, true) == 0 && Outline.maxLevel(s, false) == 0) {
            toast("There is no outline - group some rows or columns first");
            return;
        }
        pushUndo();
        if (Outline.maxLevel(s, true) > 0) Outline.showLevel(s, true, n);
        if (Outline.maxLevel(s, false) > 0) Outline.showLevel(s, false, n);
        afterOutline();
    }

    private void clearOutline() {
        Sheet s = grid.getSheet();
        pushUndo();
        for (int r : new ArrayList<>(s.rowLevel.keySet())) s.hiddenRows.remove(r);
        for (int c : new ArrayList<>(s.colLevel.keySet())) s.hiddenCols.remove(c);
        Outline.clearAll(s, true);
        Outline.clearAll(s, false);
        afterOutline();
    }

    private void toggleSummarySide() {
        Sheet s = grid.getSheet();
        pushUndo();
        s.summaryBelow = !s.summaryBelow;
        s.summaryRight = s.summaryBelow;
        Outline.refresh(s, true);
        Outline.refresh(s, false);
        afterOutline();
        toast(s.summaryBelow ? "Summary rows below, columns right" : "Summary rows above, columns left");
    }

    private final FormulaEngine dataEngine = new FormulaEngine();

    private final DataDialogs.Host dataHost = new DataDialogs.Host() {
        @Override
        public Context ctx() {
            return SheetActivity.this;
        }

        @Override
        public Workbook workbook() {
            return workbook;
        }

        @Override
        public Sheet sheet() {
            return grid.getSheet();
        }

        @Override
        public FormulaEngine engine() {
            return dataEngine;
        }

        @Override
        public int activeRow() {
            return grid.getActiveRow();
        }

        @Override
        public int activeCol() {
            return grid.getActiveCol();
        }

        @Override
        public List<int[]> selection() {
            return grid.selectionRanges();
        }

        @Override
        public void before(boolean allSheets) {
            if (allSheets) pushUndoAllSheets();
            else pushUndo();
        }

        @Override
        public void changed(boolean layout) {
            markDirty();
            if (layout) grid.refreshLayout();
            grid.recalculate();
            onSelectionChanged();
        }

        @Override
        public void toast(String s) {
            SheetActivity.this.toast(s);
        }

        @Override
        public void select(int r0, int c0, int r1, int c1) {
            grid.selectRange(r0, c0, r1, c1, false);
        }

        @Override
        public void circles(List<int[]> cells) {
            grid.setInvalidCircles(cells);
        }
    };

    private final ToolDialogs.Host toolHost = new ToolDialogs.Host() {
        @Override
        public Context ctx() {
            return dataHost.ctx();
        }

        @Override
        public Workbook workbook() {
            return dataHost.workbook();
        }

        @Override
        public Sheet sheet() {
            return dataHost.sheet();
        }

        @Override
        public FormulaEngine engine() {
            return dataHost.engine();
        }

        @Override
        public int activeRow() {
            return dataHost.activeRow();
        }

        @Override
        public int activeCol() {
            return dataHost.activeCol();
        }

        @Override
        public List<int[]> selection() {
            return dataHost.selection();
        }

        @Override
        public void before(boolean allSheets) {
            dataHost.before(allSheets);
        }

        @Override
        public void changed(boolean layout) {
            dataHost.changed(layout);
        }

        @Override
        public void toast(String s) {
            dataHost.toast(s);
        }

        @Override
        public void select(int r0, int c0, int r1, int c1) {
            dataHost.select(r0, c0, r1, c1);
        }

        @Override
        public void circles(List<int[]> cells) {
            dataHost.circles(cells);
        }

        @Override
        public void goTo(Sheet s, int r, int c) {
            errorHost.goTo(s, r, c);
        }

        @Override
        public void addSheet(Sheet s) {
            workbook.sheets.add(s);
            markDirty();
            grid.setData(workbook, s);
            rebuildTabs();
        }
    };

    private final PivotDialogs.Host pivotHost = new PivotDialogs.Host() {
        @Override
        public Sheet newSheet() {
            if (workbook.lockStructure) return grid.getSheet();
            autoUndo("Add sheet");
            Sheet s = workbook.addSheet();
            markDirty();
            grid.setData(workbook, s);
            rebuildTabs();
            return s;
        }

        @Override
        public Context ctx() {
            return dataHost.ctx();
        }

        @Override
        public Workbook workbook() {
            return dataHost.workbook();
        }

        @Override
        public Sheet sheet() {
            return dataHost.sheet();
        }

        @Override
        public FormulaEngine engine() {
            return dataHost.engine();
        }

        @Override
        public int activeRow() {
            return dataHost.activeRow();
        }

        @Override
        public int activeCol() {
            return dataHost.activeCol();
        }

        @Override
        public List<int[]> selection() {
            return dataHost.selection();
        }

        @Override
        public void before(boolean allSheets) {
            dataHost.before(allSheets);
        }

        @Override
        public void changed(boolean layout) {
            dataHost.changed(layout);
        }

        @Override
        public void toast(String s) {
            dataHost.toast(s);
        }

        @Override
        public void select(int r0, int c0, int r1, int c1) {
            dataHost.select(r0, c0, r1, c1);
        }

        @Override
        public void circles(List<int[]> cells) {
            dataHost.circles(cells);
        }
    };

    private void structure(boolean rows, boolean insert) {
        pushUndoAllSheets();
        Sheet s = grid.getSheet();
        if (rows) {
            int n = grid.selMaxRow() - grid.selMinRow() + 1;
            if (insert) workbook.insertRows(s, grid.selMinRow(), n);
            else workbook.deleteRows(s, grid.selMinRow(), n);
        } else {
            int n = grid.selMaxCol() - grid.selMinCol() + 1;
            if (insert) workbook.insertCols(s, grid.selMinCol(), n);
            else workbook.deleteCols(s, grid.selMinCol(), n);
        }
        grid.refreshLayout();
        grid.recalculate();
        onSelectionChanged();
    }

    /** Insert / delete a block of cells and shift the neighbours. */
    private void shiftCellsDialog(final boolean insert) {
        if (grid.isMultiRange()) {
            toast("Select one range");
            return;
        }
        final String[] items = insert ? new String[]{"Shift cells down", "Shift cells right"}
                : new String[]{"Shift cells up", "Shift cells left"};
        new AlertDialog.Builder(this).setTitle(insert ? "Insert cells" : "Delete cells")
                .setItems(items, (d, which) -> {
                    runShift(insert, which == 0, false);
                }).show();
    }

    private void runShift(final boolean insert, final boolean vertical, boolean unmergeFirst) {
        Sheet s = grid.getSheet();
        int r0 = grid.selMinRow(), c0 = grid.selMinCol(), r1 = grid.selMaxRow(), c1 = grid.selMaxCol();
        pushUndoAllSheets();
        boolean ok = insert ? workbook.insertCells(s, r0, c0, r1, c1, vertical)
                : workbook.deleteCells(s, r0, c0, r1, c1, vertical);
        if (!ok && unmergeFirst) {
            // dissolve the merges the shift would cut, then try again
            for (int[] m : new ArrayList<>(s.merges)) {
                boolean hits = vertical ? (m[1] <= c1 && m[3] >= c0 && m[2] >= r0)
                        : (m[0] <= r1 && m[2] >= r0 && m[3] >= c0);
                if (hits) s.merges.remove(m);
            }
            ok = insert ? workbook.insertCells(s, r0, c0, r1, c1, vertical)
                    : workbook.deleteCells(s, r0, c0, r1, c1, vertical);
        }
        if (!ok) {
            new AlertDialog.Builder(this).setTitle("Merged cells in the way")
                    .setMessage("The shift would cut a merged cell. Unmerge the affected cells and continue?")
                    .setPositiveButton("Unmerge and shift", (d, w) -> runShift(insert, vertical, true))
                    .setNegativeButton("Cancel", null).show();
            return;
        }
        grid.refreshLayout();
        grid.recalculate();
        onSelectionChanged();
    }

    private void mergeCenter() {
        if (grid.isMultiRange()) {
            toast("Select one range to merge");
            return;
        }
        final int r0 = grid.selMinRow(), c0 = grid.selMinCol(), r1 = grid.selMaxRow(), c1 = grid.selMaxCol();
        if (r0 == r1 && c0 == c1) {
            toast("Select two or more cells to merge");
            return;
        }
        if ((long) (r1 - r0 + 1) * (c1 - c0 + 1) > 20000) {
            toast("Range too large to merge");
            return;
        }
        final Sheet s = grid.getSheet();
        final Runnable go = () -> {
            if (!grid.mergeSelection()) return;
            Cell a = s.get(r0, c0);
            a.hAlign(2);
            s.set(r0, c0, a);
            grid.recalculate();
            onSelectionChanged();
        };
        if (s.mergeWouldDiscard(r0, c0, r1, c1)) {
            new AlertDialog.Builder(this).setTitle("Merge cells")
                    .setMessage("Merging keeps only the top-left value and discards the rest.")
                    .setPositiveButton("Merge", (d, w) -> go.run())
                    .setNegativeButton("Cancel", null).show();
        } else {
            go.run();
        }
    }

    private void unmerge() {
        int n = grid.unmergeSelection();
        if (n == 0) {
            toast("No merged cells in the selection");
        } else {
            toast("Unmerged " + n);
        }
        onSelectionChanged();
    }

    private void hideRows(boolean hide) {
        if (hide) {
            if (!grid.hideSelectedRows()) toast("Select fewer rows");
        } else {
            int n = grid.unhideSelectedRows();
            if (n == 0) toast("No hidden rows inside the selection - select the rows around them");
        }
        onSelectionChanged();
    }

    private void hideCols(boolean hide) {
        if (hide) {
            if (!grid.hideSelectedCols()) toast("Select fewer columns");
        } else {
            int n = grid.unhideSelectedCols();
            if (n == 0) toast("No hidden columns inside the selection - select the columns around them");
        }
        onSelectionChanged();
    }

    private interface NumberCallback {
        void onNumber(double v);
    }

    private void numberDialog(String title, String hint, double initial, final double min, final double max,
                              final NumberCallback ok, final Runnable reset) {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        input.setText(String.format(java.util.Locale.US, "%.1f", initial));
        input.setSelectAllOnFocus(true);
        input.setTextColor(0xFF202124);
        input.setHint(hint);
        new AlertDialog.Builder(this).setTitle(title).setView(input)
                .setPositiveButton("OK", (d, w) -> {
                    try {
                        double v = Double.parseDouble(input.getText().toString().trim());
                        if (v < min || v > max) {
                            toast("Enter a value between " + min + " and " + max);
                            return;
                        }
                        ok.onNumber(v);
                    } catch (NumberFormatException e) {
                        toast("Enter a number");
                    }
                })
                .setNeutralButton("Default", (d, w) -> reset.run())
                .setNegativeButton("Cancel", null).show();
    }

    private void chooseColumnWidth() {
        float dp = grid.getColumnWidthDp(grid.getActiveCol());
        numberDialog("Column width (characters)", "e.g. 8.8", (dp - 12.0) / 10.0, 0.5, 100,
                v -> grid.setColumnWidthDp((float) (v * 10 + 12)), () -> grid.setColumnWidthDp(0));
    }

    private void chooseRowHeight() {
        float dp = grid.getRowHeightDp(grid.getActiveRow());
        numberDialog("Row height (points)", "e.g. 15", dp / 2.5, 2, 300,
                v -> grid.setRowHeightDp((float) (v * 2.5)), () -> grid.setRowHeightDp(0));
    }

    private static int[] parseCell(String t) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\$?([A-Za-z]{1,3})\\$?([0-9]{1,7})$").matcher(t);
        if (!m.matches()) return null;
        int col = Sheet.lettersToCol(m.group(1));
        int row = Integer.parseInt(m.group(2)) - 1;
        if (row < 0 || row >= Workbook.MAX_ROWS || col < 0 || col >= Workbook.MAX_COLS) return null;
        return new int[]{row, col};
    }

    /** Jump to a cell or range: B7, A1:C5, A:C (columns), 3:9 (rows). */
    private void showGoTo() {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("B7, A1:C5, A:C, 3:9 or a name");
        input.setTextColor(0xFF202124);
        new AlertDialog.Builder(this).setTitle("Go to").setView(input)
                .setPositiveButton("Go", (d, w) -> {
                    String typed = input.getText().toString().trim();
                    if (FormulaTrace.nameTarget(workbook, typed) != null) goTo(typed);
                    else goTo(typed.toUpperCase());
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void goTo(String t) {
        FormulaTrace.Link named = FormulaTrace.nameTarget(workbook, t);
        if (named != null) {
            if (named.sheet >= 0 && named.sheet < workbook.sheets.size()
                    && workbook.sheets.get(named.sheet) != grid.getSheet()) {
                switchTo(named.sheet);
            }
            grid.selectRange(named.r0, named.c0, named.r1, named.c1, true);
            return;
        }
        String[] parts = t.split(":");
        try {
            if (parts.length == 1) {
                int[] a = parseCell(parts[0]);
                if (a == null) throw new IllegalArgumentException();
                grid.selectRange(a[0], a[1], a[0], a[1], true);
            } else if (parts.length == 2) {
                int[] a = parseCell(parts[0]), b = parseCell(parts[1]);
                if (a != null && b != null) {
                    grid.selectRange(a[0], a[1], b[0], b[1], true);
                } else if (parts[0].matches("\\$?[A-Z]{1,3}") && parts[1].matches("\\$?[A-Z]{1,3}")) {
                    int c0 = Sheet.lettersToCol(parts[0].replace("$", "")), c1 = Sheet.lettersToCol(parts[1].replace("$", ""));
                    if (c0 >= Workbook.MAX_COLS || c1 >= Workbook.MAX_COLS) throw new IllegalArgumentException();
                    grid.selectRange(0, c0, Workbook.MAX_ROWS - 1, c1, true);
                } else if (parts[0].matches("[0-9]{1,7}") && parts[1].matches("[0-9]{1,7}")) {
                    int r0 = Integer.parseInt(parts[0]) - 1, r1 = Integer.parseInt(parts[1]) - 1;
                    if (r0 < 0 || r1 < 0 || r0 >= Workbook.MAX_ROWS || r1 >= Workbook.MAX_ROWS) {
                        throw new IllegalArgumentException();
                    }
                    grid.selectRange(r0, 0, r1, Workbook.MAX_COLS - 1, true);
                } else {
                    throw new IllegalArgumentException();
                }
            } else {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException e) {
            toast("Not a valid reference");
        }
    }

    private Button multiButton;

    private void toggleMulti() {
        boolean on = !grid.isMultiSelect();
        grid.setMultiSelect(on);
        if (multiButton != null) multiButton.setText(on ? "Multi-select: ON" : "Multi-select");
        toast(on ? "Tap cells, drag (long-press) or tap headers to add ranges" : "Multi-select off");
    }

    private void showFunctions() {
        StringBuilder sb = new StringBuilder("Operators: + - * / ^ % & = <> < > <= >=  and  A1# (spilled range)\n\n");
        for (String cat : FunctionCatalog.CATEGORIES) {
            sb.append(cat).append(": ");
            boolean first = true;
            for (FunctionCatalog.Info i : FunctionCatalog.inCategory(cat)) {
                if (!first) sb.append(' ');
                sb.append(i.name);
                first = false;
            }
            sb.append("\n\n");
        }
        sb.append("References: A1, $A$1, A1:B5, A:A, 1:1, Sheet2!A1, 'My Sheet'!A1:B3, defined names.\n")
                .append("Tip: Formulas \u2192 Insert function\u2026 explains every argument.");
        new AlertDialog.Builder(this).setTitle("Supported functions (" + FunctionCatalog.all().size() + ")")
                .setMessage(sb.toString()).setPositiveButton("OK", null).show();
    }

    // ---------------- formulas: names, wizard, tracing ----------------

    private final FormulaDialogs.Host formulaHost = new FormulaDialogs.Host() {
        @Override
        public Context ctx() {
            return SheetActivity.this;
        }

        @Override
        public Workbook workbook() {
            return workbook;
        }

        @Override
        public Sheet sheet() {
            return grid.getSheet();
        }

        @Override
        public int activeRow() {
            return grid.getActiveRow();
        }

        @Override
        public int activeCol() {
            return grid.getActiveCol();
        }

        @Override
        public List<int[]> selection() {
            return grid.selectionRanges();
        }

        @Override
        public void setFormula(String formula) {
            formulaBar.setText(formula);
            formulaBar.requestFocus();
            formulaBar.setSelection(formula.length());
        }

        @Override
        public void changed() {
            markDirty();
            grid.recalculate();
            updateStatus();
        }

        @Override
        public void toast(String s) {
            SheetActivity.this.toast(s);
        }
    };

    private void clearTrace() {
        traceArrows.clear();
        traceKind = -1;
        grid.setTraceArrows(null);
    }

    private static boolean sameArrow(int[] a, int[] b) {
        return java.util.Arrays.equals(a, b);
    }

    private void addArrow(List<int[]> out, int[] arrow) {
        for (int[] x : traceArrows) if (sameArrow(x, arrow)) return;
        for (int[] x : out) if (sameArrow(x, arrow)) return;
        out.add(arrow);
    }

    private String blockText(FormulaTrace.Link l) {
        Sheet sh = workbook.sheets.get(l.sheet);
        String a = Sheet.cellRef(l.r0, l.c0);
        return sh.name + "!" + (l.single() ? a : a + ":" + Sheet.cellRef(l.r1, l.c1));
    }

    /** Draws arrows to the cells a formula reads (precedents) or from a cell to the formulas that read it. */
    private void traceCells(boolean precedents) {
        final int kind = precedents ? 0 : 1;
        final List<int[]> seeds = new ArrayList<>(); // {sheetIndex, row, col}
        boolean expand = grid.hasTraceArrows() && traceKind == kind && !traceArrows.isEmpty();
        if (expand) {
            for (int[] a : traceArrows) {
                Sheet s = workbook.sheets.get(a[0]);
                if (precedents) {
                    for (Long k : s.snapshotKeys()) {
                        int rr = Sheet.rowOf(k), cc = Sheet.colOf(k);
                        if (rr < a[1] || rr > a[3] || cc < a[2] || cc > a[4]) continue;
                        Cell cell = s.getIfPresent(rr, cc);
                        if (cell != null && cell.isFormula()) seeds.add(new int[]{a[0], rr, cc});
                    }
                } else {
                    seeds.add(new int[]{a[0], a[5], a[6]});
                }
            }
        } else {
            Cell tc = grid.getSheet().getIfPresent(grid.getActiveRow(), grid.getActiveCol());
            if (precedents && com.officelite.app.core.FindReplace.hiddenFormula(grid.getSheet(), tc)) {
                toast("The formula of this cell is hidden by sheet protection.");
                return;
            }
            traceArrows.clear();
            seeds.add(new int[]{workbook.sheets.indexOf(grid.getSheet()), grid.getActiveRow(), grid.getActiveCol()});
        }
        traceKind = kind;
        List<int[]> add = new ArrayList<>();
        StringBuilder other = new StringBuilder();
        for (int[] sd : seeds) {
            Sheet s = workbook.sheets.get(sd[0]);
            if (precedents) {
                for (FormulaTrace.Link l : FormulaTrace.precedents(workbook, s, sd[1], sd[2])) {
                    if (l.sheet == sd[0]) addArrow(add, new int[]{l.sheet, l.r0, l.c0, l.r1, l.c1, sd[1], sd[2]});
                    else other.append("\u2022 ").append(blockText(l)).append("  \u2192  ").append(Sheet.cellRef(sd[1], sd[2])).append('\n');
                }
            } else {
                for (FormulaTrace.Link l : FormulaTrace.dependents(workbook, s, sd[1], sd[2])) {
                    if (l.sheet == sd[0]) addArrow(add, new int[]{sd[0], sd[1], sd[2], sd[1], sd[2], l.r0, l.c0});
                    else other.append("\u2022 ").append(blockText(l)).append('\n');
                }
            }
        }
        if (add.isEmpty() && other.length() == 0) {
            toast(expand ? "No more " + (precedents ? "precedents" : "dependents")
                    : precedents ? "This cell has no formula precedents" : "No formula uses this cell");
            return;
        }
        traceArrows.addAll(add);
        grid.setTraceArrows(traceArrows);
        if (other.length() > 0) {
            new AlertDialog.Builder(this)
                    .setTitle(precedents ? "Also reads from other sheets" : "Also used on other sheets")
                    .setMessage(other.toString()).setPositiveButton("OK", null).show();
        } else if (!add.isEmpty()) {
            toast("Tap again to trace one more level");
        }
    }

    // ---------------- sheet tabs ----------------

    private void rebuildTabs() {
        tabs.removeAllViews();
        for (int i = 0; i < workbook.sheets.size(); i++) {
            final int index = i;
            Sheet s = workbook.sheets.get(i);
            if (s.hidden) continue;
            Button b = new Button(this, null, android.R.attr.buttonBarButtonStyle);
            b.setText(s.protection != null ? "\uD83D\uDD12 " + s.name : s.name);
            b.setAllCaps(false);
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            boolean active = s == grid.getSheet();
            b.setTextColor(active ? 0xFF1E6B3C : 0xFF3C4043);
            b.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
            int base = active ? Color.WHITE : Color.TRANSPARENT;
            if (s.tabColor != 0) {
                // coloured stripe along the bottom of the tab (a full coloured tab when it is not the active one)
                android.graphics.drawable.ColorDrawable bg = new android.graphics.drawable.ColorDrawable(base);
                android.graphics.drawable.ColorDrawable stripe = new android.graphics.drawable.ColorDrawable(s.tabColor | 0xFF000000);
                android.graphics.drawable.LayerDrawable ld = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{bg, stripe});
                ld.setLayerInset(1, 0, dp(active ? 38 : 34), 0, 0);
                b.setBackground(ld);
            } else {
                b.setBackgroundColor(base);
            }
            b.setOnClickListener(v -> switchTo(index));
            b.setOnLongClickListener(v -> {
                sheetMenu(index);
                return true;
            });
            tabs.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        }
        Button add = new Button(this, null, android.R.attr.buttonBarButtonStyle);
        add.setText("+");
        add.setMinWidth(0);
        add.setMinimumWidth(0);
        add.setOnClickListener(v -> {
            if (!structureOk()) return;
            autoUndo("Add sheet");
            Sheet s = workbook.addSheet();
            markDirty();
            grid.setData(workbook, s);
            rebuildTabs();
        });
        tabs.addView(add, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
    }

    private void switchTo(int index) {
        final Sheet target = workbook.sheets.get(index);
        if (target.isLoaded() && !grid.needsWarm(workbook, target)) {
            grid.setData(workbook, target);
            rebuildTabs();
            return;
        }
        // reading the cells and calculating happen on a worker thread, with a progress dialog and a spinner that keeps turning
        final boolean lazy = !target.isLoaded();
        final LoadDialog wait = new LoadDialog(this, lazy ? "Loading sheet" : "Preparing sheet", target.name);
        wait.show();
        if (reader != null && lazy) reader.progress = (p, t) -> wait.update(Math.min(50, p / 2), t);
        AppLog.i("sheet", "switch " + target.name + " lazy=" + lazy + " " + AppLog.mem());
        new Thread(() -> {
            Throwable err = null;
            final long t0 = System.currentTimeMillis();
            try {
                if (lazy) target.ensureLoaded();
                wait.update(52, "Reading done");
                grid.warm(workbook, target, wait::update);
                wait.update(100, "Drawing " + target.name);
            } catch (Throwable e) {
                err = e;
            }
            final Throwable fe = err;
            runOnUiThread(() -> {
                if (reader != null) reader.progress = null;
                if (fe != null) {
                    wait.dismiss();
                    showError("Could not load sheet " + target.name, fe);
                    return;
                }
                try {
                    grid.setData(workbook, target);
                    grid.runAfterNextDraw(wait::dismiss);
                    rebuildTabs();
                    AppLog.i("sheet", "ready " + target.name + " in " + (System.currentTimeMillis() - t0) + " ms " + AppLog.mem());
                } catch (Throwable e) {
                    wait.dismiss();
                    showError("Could not show sheet " + target.name, e);
                }
            });
        }, "sheet-load").start();
    }

    /** Shows an error without closing the app; the details also go to the log. */
    private void showError(String what, Throwable e) {
        AppLog.e("error", what, e);
        if (isFinishing()) return;
        String msg = e instanceof OutOfMemoryError ? "Not enough memory for this file." : String.valueOf(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        new AlertDialog.Builder(this).setTitle(what).setMessage(msg + "\n\n(" + e.getClass().getSimpleName() + ")")
                .setPositiveButton("OK", null)
                .setNeutralButton("View log", (d, w) -> LogDialog.show(this)).show();
    }

    private void sheetMenu(final int index) {
        final Sheet s = workbook.sheets.get(index);
        final List<String> items = new ArrayList<>();
        items.add("Rename");
        items.add("Duplicate");
        items.add("Delete");
        items.add("Move left");
        items.add("Move right");
        items.add("Move to\u2026");
        items.add("Tab colour\u2026");
        items.add("Hide sheet");
        items.add("Unhide sheet\u2026");
        items.add(s.protection == null ? "Protect sheet\u2026" : "Unprotect sheet\u2026");
        items.add(workbook.lockStructure ? "Unprotect workbook\u2026" : "Protect workbook\u2026");
        items.add("Extract this sheet (values only)\u2026");
        new AlertDialog.Builder(this).setTitle(s.name).setItems(items.toArray(new String[0]), (d, which) -> {
            String it = items.get(which);
            if (it.equals("Rename")) renameSheet(s);
            else if (it.equals("Duplicate")) duplicateSheet(s);
            else if (it.equals("Delete")) deleteSheet(s);
            else if (it.equals("Move left")) shiftSheet(s, -1);
            else if (it.equals("Move right")) shiftSheet(s, 1);
            else if (it.startsWith("Move to")) moveSheetDialog(s);
            else if (it.startsWith("Tab colour")) tabColorDialog(s);
            else if (it.equals("Hide sheet")) hideSheet(s);
            else if (it.startsWith("Unhide")) unhideSheetDialog();
            else if (it.equals("Protect sheet\u2026")) protectSheetDialog(s);
            else if (it.equals("Unprotect sheet\u2026")) unprotectSheetDialog(s);
            else if (it.equals("Protect workbook\u2026")) protectWorkbookDialog();
            else if (it.equals("Unprotect workbook\u2026")) unprotectWorkbookDialog();
            else {
                switchTo(index);
                startSave(Pending.EXPORT_SHEET_VALUES);
            }
        }).show();
    }

    // ---------------- sheet management: protection, colour, order ----------------

    private boolean structureOk() {
        if (!workbook.lockStructure) return true;
        toast("The workbook structure is protected. Use Review > Unprotect workbook first.");
        return false;
    }

    /** True when the active sheet is unprotected or the action is permitted on it; otherwise shows msg. */
    private boolean allowedOnProtected(int action, String msg) {
        Sheet s = grid.getSheet();
        if (s == null || s.protection == null || s.protection.allows(action)) return true;
        toast(msg);
        return false;
    }

    private void protectionChanged() {
        markDirty();
        rebuildTabs();
        grid.invalidate();
        onSelectionChanged();
    }

    private void protectSheetDialog(Sheet s) {
        if (s.protection != null) {
            toast("The sheet is already protected");
            return;
        }
        SheetAdminDialogs.protectSheet(this, s, this::protectionChanged);
    }

    private void unprotectSheetDialog(Sheet s) {
        if (s.protection == null) {
            toast("The sheet is not protected");
            return;
        }
        SheetAdminDialogs.unprotectSheet(this, s, this::protectionChanged);
    }

    private void protectWorkbookDialog() {
        if (workbook.lockStructure) {
            toast("The workbook is already protected");
            return;
        }
        SheetAdminDialogs.protectWorkbook(this, workbook, this::protectionChanged);
    }

    private void unprotectWorkbookDialog() {
        if (!workbook.lockStructure) {
            toast("The workbook structure is not protected");
            return;
        }
        SheetAdminDialogs.unprotectWorkbook(this, workbook, this::protectionChanged);
    }

    private void tabColorDialog(Sheet s) {
        SheetAdminDialogs.tabColor(this, s, this::protectionChanged);
    }

    private void shiftSheet(Sheet s, int delta) {
        if (!structureOk()) return;
        autoUndo("Move sheet");
        if (!workbook.moveSheet(s, workbook.sheets.indexOf(s) + delta)) {
            toast(delta < 0 ? "Already the first sheet" : "Already the last sheet");
            return;
        }
        markDirty();
        rebuildTabs();
    }

    private void moveSheetDialog(Sheet s) {
        if (!structureOk()) return;
        SheetAdminDialogs.moveSheet(this, workbook, s, () -> {
            markDirty();
            rebuildTabs();
        });
    }

    /** Lock / unlock cells and hide / show formulas of the selection (the sheet must not be protected). */
    private void setCellProtection(final boolean lockFlag, final boolean value) {
        if (grid.getSheet().protection != null) {
            toast("Unprotect the sheet first (Review > Unprotect sheet)");
            return;
        }
        if (lockFlag) withSelection(c -> c.unlocked(!value));
        else withSelection(c -> c.formulaHidden(value));
        toast(lockFlag ? (value ? "Cells locked (applies once the sheet is protected)" : "Cells unlocked: they stay editable on a protected sheet")
                : (value ? "Formulas hidden once the sheet is protected" : "Formulas visible again"));
    }

    /** Ribbon guard: decides whether a button may run on a protected sheet. */
    private boolean ribbonAllowed(String page, String label) {
        // formatting and view buttons only touch this sheet; the other tabs may read any sheet
        if (!page.equals("Home") && !page.equals("Format") && !page.equals("View") && !page.equals("Cells")) grid.flushPending();
        Sheet s = grid.getSheet();
        String l = label.replace("\u2026", "");
        if (viewOnly && !page.equals("View") && !page.equals("Print") && !label.equals("Find")) {
            toast("View mode is on. Menu > View mode to edit again.");
            return false;
        }
        if (page.equals("Pivot") && l.equals("New pivot table") && workbook.lockStructure) {
            toast("The workbook structure is protected, so a new sheet cannot be added.");
            return false;
        }
        if (s == null || s.protection == null) return true;
        String msg = "The sheet is protected. Use Review > Unprotect sheet to change this.";
        int need = -2; // -2 = always allowed, -1 = never allowed, else an action
        switch (page) {
            case "Home":
                need = l.equals("Undo") || l.equals("Redo") || l.equals("Cut") || l.equals("Copy") || l.equals("Paste")
                        || l.equals("Paste special") || l.equals("Multi-select") || l.equals("Find") || l.equals("Replace") ? -2 : SheetProtection.FORMAT_CELLS;
                break;
            case "Format":
            case "Conditional":
                need = SheetProtection.FORMAT_CELLS;
                break;
            case "Cells":
                if (l.equals("Insert row")) need = SheetProtection.INS_ROWS;
                else if (l.equals("Insert column")) need = SheetProtection.INS_COLS;
                else if (l.equals("Delete row")) need = SheetProtection.DEL_ROWS;
                else if (l.equals("Delete column")) need = SheetProtection.DEL_COLS;
                else if (l.equals("Insert cells") || l.equals("Delete cells")) need = -1;
                else if (l.equals("Merge & Center") || l.equals("Unmerge")) need = SheetProtection.FORMAT_CELLS;
                else if (l.equals("Hide rows") || l.equals("Unhide rows") || l.equals("Row height") || l.equals("Auto-fit row")) need = SheetProtection.FORMAT_ROWS;
                else if (l.equals("Hide columns") || l.equals("Unhide columns") || l.equals("Column width") || l.equals("Auto-fit column")) need = SheetProtection.FORMAT_COLS;
                else if (l.equals("Unhide all") || l.equals("Auto-fit all")) {
                    if (!s.protection.allows(SheetProtection.FORMAT_ROWS) || !s.protection.allows(SheetProtection.FORMAT_COLS)) {
                        toast(msg);
                        return false;
                    }
                    need = -2;
                }
                break;
            case "Data":
                if (l.startsWith("Sort")) need = SheetProtection.SORT;
                else if (l.equals("Filter") || l.equals("Clear filter") || l.equals("Reapply") || l.equals("Advanced filter")) need = SheetProtection.FILTER;
                else if (l.equals("Scenarios") || l.equals("Fill down") || l.equals("Fill right") || l.equals("Clear") || l.startsWith("Circle") || l.equals("Clear circles") || l.equals("Functions")) need = -2;
                else need = -1;
                break;
            case "Charts":
                need = l.equals("Open link") || l.equals("Hyperlink") || l.equals("Remove link") ? -2 : SheetProtection.OBJECTS;
                break;
            case "Pivot":
                need = l.equals("New pivot table") ? -1 : SheetProtection.PIVOT;
                break;
            case "Review":
                need = l.equals("Lock cells") || l.equals("Unlock cells") || l.equals("Hide formulas") || l.equals("Show formulas") ? -1 : -2;
                break;
            default:
                break;
        }
        if (need == -2) return true;
        if (need >= 0 && s.protection.allows(need)) return true;
        toast(msg);
        return false;
    }

    private void hideSheet(Sheet s) {
        if (!structureOk()) return;
        autoUndo("Hide sheet");
        if (!workbook.hideSheet(s)) {
            toast("A workbook needs at least one visible sheet");
            return;
        }
        markDirty();
        if (grid.getSheet() == s) grid.setData(workbook, workbook.firstVisible());
        rebuildTabs();
    }

    private void unhideSheetDialog() {
        if (!structureOk()) return;
        final List<Sheet> hiddenList = new ArrayList<>();
        for (Sheet sh : workbook.sheets) {
            if (sh.hidden) hiddenList.add(sh);
        }
        if (hiddenList.isEmpty()) {
            toast("No hidden sheets");
            return;
        }
        String[] names = new String[hiddenList.size()];
        for (int i = 0; i < names.length; i++) names[i] = hiddenList.get(i).name;
        new AlertDialog.Builder(this).setTitle("Unhide sheet").setItems(names, (d, which) -> {
            Sheet sh = hiddenList.get(which);
            autoUndo("Unhide sheet");
            workbook.unhideSheet(sh);
            markDirty();
            grid.setData(workbook, sh);
            rebuildTabs();
        }).show();
    }

    private void renameSheet(final Sheet s) {
        if (!structureOk()) return;
        prompt("Rename sheet", s.name, text -> {
            String old = s.name;
            autoUndo("Rename sheet");
            if (!workbook.rename(s, text)) {
                toast("Invalid or duplicate sheet name");
                return;
            }
            String oldPrefix = Workbook.refPrefix(new Sheet(old, 1, 1));
            String newPrefix = Workbook.refPrefix(s);
            for (Sheet sh : workbook.sheets) {
                for (Map.Entry<Long, Cell> e : sh.entries()) {
                    Cell c = e.getValue();
                    if (c.isFormula() && c.rawContent.contains(oldPrefix)) {
                        c.rawContent = c.rawContent.replace(oldPrefix, newPrefix);
                    }
                }
            }
            for (Map.Entry<String, String> nm : workbook.names.entrySet()) {
                if (nm.getValue().contains(oldPrefix)) nm.setValue(nm.getValue().replace(oldPrefix, newPrefix));
            }
            markDirty();
            grid.recalculate();
            rebuildTabs();
        });
    }

    private void duplicateSheet(Sheet s) {
        if (!structureOk()) return;
        autoUndo("Duplicate sheet");
        Sheet copy = workbook.copySheet(s);
        markDirty();
        grid.setData(workbook, copy);
        rebuildTabs();
    }

    private void deleteSheet(final Sheet s) {
        if (!structureOk()) return;
        if (workbook.sheets.size() <= 1) {
            toast("A workbook needs at least one sheet");
            return;
        }
        new AlertDialog.Builder(this).setTitle("Delete \"" + s.name + "\"?")
                .setMessage("This cannot be undone.")
                .setPositiveButton("Delete", (d, w) -> {
                    int idx = workbook.sheets.indexOf(s);
                    autoUndo("Delete sheet");
                    if (!workbook.remove(s)) {
                        toast("A workbook needs at least one visible sheet");
                        return;
                    }
                    um.clear();
                                        markDirty();
                    Sheet next = workbook.sheets.get(Math.max(0, idx - 1));
                    if (next.hidden) next = workbook.firstVisible();
                    grid.setData(workbook, next);
                    rebuildTabs();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void prompt(String title, String initial, final TextCallback cb) {
        final EditText input = new EditText(this);
        input.setText(initial);
        input.setSingleLine(true);
        input.setTextColor(0xFF202124);
        new AlertDialog.Builder(this).setTitle(title).setView(input)
                .setPositiveButton("OK", (d, w) -> cb.onText(input.getText().toString()))
                .setNegativeButton("Cancel", null).show();
    }

    // ---------------- files ----------------

    private void onOpenPicked(@Nullable Uri uri) {
        if (uri != null) loadUri(uri);
    }

    private void loadUri(final Uri uri) {
        final String shownName = FileUtil.displayName(this, uri);
        final LoadDialog wait = new LoadDialog(this, "Opening file", shownName);
        wait.show();
        long len = -1;
        try (android.content.res.AssetFileDescriptor afd = getContentResolver().openAssetFileDescriptor(uri, "r")) {
            if (afd != null) len = afd.getLength();
        } catch (Exception ignored) {
        }
        final long total = len;
        AppLog.i("open", shownName + " size=" + total + " " + AppLog.mem());
        final XlsxReader rd = new XlsxReader();
        rd.progress = wait::update;
        new Thread(() -> {
            Workbook wb = null;
            Throwable err = null;
            final long t0 = System.currentTimeMillis();
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("Cannot open file");
                wb = com.officelite.app.core.SheetFormats.read(in, total, shownName, rd);
                // calculation and conditional formats happen here, so the screen does not freeze after opening
                com.officelite.app.core.Sheet first = wb.firstVisible();
                if (grid.needsWarm(wb, first)) grid.warm(wb, first, wait::update);
            } catch (Throwable e) {
                err = e;
            }
            final Workbook fw = wb;
            final Throwable fe = err;
            runOnUiThread(() -> {
                rd.progress = null;
                if (isFinishing()) { wait.dismiss(); return; }
                if (fe != null || fw == null) {
                    wait.dismiss();
                    showError("Could not open " + shownName, fe == null ? new IOException("Empty result") : fe);
                    return;
                }
                try {
                    AppLog.i("open", "parsed in " + (System.currentTimeMillis() - t0) + " ms, sheets=" + fw.sheets.size() + " " + AppLog.mem());
                    wait.setTitle("Preparing\u2026");
                    wait.indeterminate("Drawing the sheet");
                    reader = rd;
                    workbook = fw;
                    saveType = fw.sourceType;
                    um.clear();
                    grid.setData(workbook, workbook.firstVisible());
                    grid.runAfterNextDraw(wait::dismiss);
                    rebuildTabs();
                    currentUri = null;
                    uriWritable = false;
                    currentName = FileUtil.baseName(shownName);
                    RecentFiles.add(this, uri, shownName);
                    dirty = false;
                    updateTitle();
                } catch (Throwable e) {
                    wait.dismiss();
                    showError("Could not show " + shownName, e);
                }
            });
        }, "open-file").start();
    }

    private static String mimeOf(com.officelite.app.core.SheetFormats.Type t) {
        switch (t) {
            case XLSX: return FileUtil.XLSX_MIME;
            case XLTX: return "application/vnd.openxmlformats-officedocument.spreadsheetml.template";
            case XLSM: return "application/vnd.ms-excel.sheet.macroEnabled.12";
            case XLTM: return "application/vnd.ms-excel.template.macroEnabled.12";
            case XLS: return "application/vnd.ms-excel";
            case XLSB: return "application/vnd.ms-excel.sheet.binary.macroEnabled.12";
            case ODS: return "application/vnd.oasis.opendocument.spreadsheet";
            case CSV: return "text/csv";
            case TSV: return "text/tab-separated-values";
            default: return "application/octet-stream";
        }
    }

    /** What is lost when saving in each format (shown after the save, never blocks it). */
    private static String lossNote(com.officelite.app.core.SheetFormats.Type t, Workbook wb) {
        switch (t) {
            case XLS: return "Saved as .xls: limited to 65536 rows x 256 columns; charts, pivots, pictures and newer features are skipped.";
            case XLSB: return "Saved as .xlsb (experimental): charts, pivots and pictures are skipped.";
            case ODS: return "Saved as .ods: charts, pivots and some Excel-only features are skipped.";
            case CSV: case TSV: return "Saved as text: only the current sheet, values only, no formatting.";
            case XLSM: case XLTM:
                return wb.vbaProject == null ? "Saved as macro-enabled file without macros (macros are never run in this app)."
                        : "Macros are kept in the file but this app does not run them.";
            default: return null;
        }
    }

    private void startSave(Pending mode) {
        pending = mode;
        if (mode != Pending.SAVE) { launchCreate(mode, com.officelite.app.core.SheetFormats.Type.XLSX); return; }
        final com.officelite.app.core.SheetFormats.Type[] all = com.officelite.app.core.SheetFormats.Type.values();
        final java.util.List<com.officelite.app.core.SheetFormats.Type> opts = new java.util.ArrayList<>();
        for (com.officelite.app.core.SheetFormats.Type t : all) if (t != com.officelite.app.core.SheetFormats.Type.UNKNOWN) opts.add(t);
        String[] labels = new String[opts.size()];
        int sel = 0;
        for (int i = 0; i < labels.length; i++) {
            labels[i] = opts.get(i).label;
            if (opts.get(i) == saveType) sel = i;
        }
        final int[] pick = {sel};
        new AlertDialog.Builder(this).setTitle("Save as type")
                .setSingleChoiceItems(labels, sel, (d, w) -> pick[0] = w)
                .setPositiveButton("Next", (d, w) -> {
                    saveType = opts.get(pick[0]);
                    launchCreate(Pending.SAVE, saveType);
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void launchCreate(Pending mode, com.officelite.app.core.SheetFormats.Type t) {
        String base = FileUtil.baseName(currentName);
        String name;
        if (mode == Pending.EXPORT_SHEET_VALUES) name = base + "_" + grid.getSheet().name + "_values.xlsx";
        else if (mode == Pending.EXPORT_BOOK_VALUES) name = base + "_values.xlsx";
        else name = base + "." + t.ext;
        createMime = mode == Pending.SAVE ? mimeOf(t) : FileUtil.XLSX_MIME;
        createLauncher.launch(name);
    }

    private void onCreatePicked(@Nullable Uri uri) {
        if (uri == null) return;
        if (writeTo(uri, pending) && pending == Pending.SAVE) {
            currentUri = uri;
            uriWritable = true;
            currentName = FileUtil.baseName(FileUtil.displayName(this, uri));
            RecentFiles.add(this, uri, FileUtil.displayName(this, uri));
            dirty = false;
            updateTitle();
        }
    }

    private boolean writeTo(Uri uri, Pending mode) {
        if (workbook.needsRecalc) grid.recalculate();
        grid.flushPending();
        try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IOException("Cannot open file for writing");
            XlsxWriter w = new XlsxWriter();
            if (mode == Pending.SAVE) com.officelite.app.core.SheetFormats.write(workbook, saveType, grid.getSheet(), out);
            else if (mode == Pending.EXPORT_SHEET_VALUES) w.write(grid.getSheet(), out, true);
            else w.write(workbook, out, true);
            String note = mode == Pending.SAVE ? lossNote(saveType, workbook) : null;
            if (note != null) Toast.makeText(this, note, Toast.LENGTH_LONG).show();
            else toast("Saved");
            return true;
        } catch (Exception e) {
            Toast.makeText(this, "Could not save: " + e.getMessage(), Toast.LENGTH_LONG).show();
            return false;
        }
    }

    private void save() {
        if (currentUri != null && uriWritable) {
            if (writeTo(currentUri, Pending.SAVE)) {
                dirty = false;
                updateTitle();
            }
        } else {
            startSave(Pending.SAVE);
        }
    }

    // ---------------- menu ----------------

    private boolean viewOnly, ribbonHidden;
    private XlsxReader reader;

    /** Shows or hides the ribbon and the formula bar and switches between view mode and editing mode. */
    private void applyChrome() {
        final long t0 = System.currentTimeMillis();
        grid.post(() -> AppLog.i("mode", "E/R switch drawn " + (System.currentTimeMillis() - t0) + " ms"));
        grid.readOnly = viewOnly;
        View panel = findViewById(R.id.ribbonPanel);
        panel.setVisibility(ribbonHidden || viewOnly ? View.GONE : View.VISIBLE);
        findViewById(R.id.btnCommit).setVisibility(viewOnly ? View.GONE : View.VISIBLE);
        formulaBar.setEnabled(!viewOnly);
        if (viewOnly) grid.hideSelectionTools();
        invalidateOptionsMenu();
        grid.invalidate();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_sheet, menu);
        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        MenuItem r = menu.findItem(R.id.action_ribbon);
        if (r != null) {
            r.setTitle(ribbonHidden ? "Show toolbar" : "Hide toolbar");
            r.setIcon(ribbonHidden ? R.drawable.ic_ribbon_show : R.drawable.ic_ribbon_hide);
            r.setEnabled(!viewOnly);
        }
        MenuItem v = menu.findItem(R.id.action_viewmode);
        if (v != null) v.setTitle(viewOnly ? "Edit mode (allow editing)" : "View mode (no editing)");
        return super.onPrepareOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id != R.id.action_undo && id != R.id.action_redo && id != R.id.action_ribbon && id != R.id.action_viewmode
                && id != R.id.action_log && id != R.id.action_undo_limit && id != R.id.action_history
                && id != R.id.action_find && id != R.id.action_preview && id != R.id.action_print && id != R.id.action_export_pdf
                && id != R.id.action_export_csv && id != R.id.action_export_png) autoUndo(String.valueOf(item.getTitle()));
        // these may read any sheet, so everything has to be up to date first
        if (id != R.id.action_ribbon && id != R.id.action_viewmode && id != R.id.action_log && id != R.id.action_undo
                && id != R.id.action_redo && id != R.id.action_undo_limit && id != R.id.action_history) grid.flushPending();
        if (id == R.id.action_undo) {
            if (viewOnly) toast("View mode is on."); else undo();
        } else if (id == R.id.action_redo) {
            if (viewOnly) toast("View mode is on."); else redo();
        } else if (id == R.id.action_ribbon) {
            ribbonHidden = !ribbonHidden;
            applyChrome();
        } else if (id == R.id.action_history) {
            showHistory();
        } else if (id == R.id.action_undo_limit) {
            chooseUndoLimit();
        } else if (id == R.id.action_log) {
            LogDialog.show(this);
        } else if (id == R.id.action_viewmode) {
            viewOnly = !viewOnly;
            applyChrome();
        } else if (id == R.id.action_new) {
            confirmDiscard(() -> {
                workbook = new Workbook();
                um.clear();
                                currentUri = null;
                uriWritable = false;
                currentName = "Workbook";
                dirty = false;
                grid.setData(workbook, workbook.firstVisible());
                rebuildTabs();
                updateTitle();
            });
        } else if (id == R.id.action_open) {
            confirmDiscard(() -> openLauncher.launch(new String[]{"*/*"}));
        } else if (id == R.id.action_save) {
            save();
        } else if (id == R.id.action_save_as) {
            startSave(Pending.SAVE);
        } else if (id == R.id.action_export_sheet_values) {
            startSave(Pending.EXPORT_SHEET_VALUES);
        } else if (id == R.id.action_export_book_values) {
            startSave(Pending.EXPORT_BOOK_VALUES);
        } else if (id == R.id.action_select_range) {
            grid.startRangeMode();
            toast("Tap the opposite corner of the range (or long-press and drag)");
        } else if (id == R.id.action_clear) {
            clearSelection();
        } else if (id == R.id.action_fill_down) {
            fill(true);
        } else if (id == R.id.action_fill_right) {
            fill(false);
        } else if (id == R.id.action_sort_asc) {
            sort(true);
        } else if (id == R.id.action_sort_desc) {
            sort(false);
        } else if (id == R.id.action_insert_row) {
            structure(true, true);
        } else if (id == R.id.action_insert_col) {
            structure(false, true);
        } else if (id == R.id.action_delete_row) {
            structure(true, false);
        } else if (id == R.id.action_delete_col) {
            structure(false, false);
        } else if (id == R.id.action_export_pdf) {
            startPdfExport();
        } else if (id == R.id.action_find) {
            showFind(false);
        } else if (id == R.id.action_preview) {
            PrintDialogs.preview(printHost);
        } else if (id == R.id.action_print) {
            PrintDialogs.choose(printHost, true, job -> PrintDialogs.print(printHost, job));
        } else if (id == R.id.action_export_csv) {
            startCsvExport();
        } else if (id == R.id.action_export_png) {
            startPngExport();
        } else if (id == R.id.action_col_width) {
            chooseColumnWidth();
        } else if (id == R.id.action_functions) {
            showFunctions();
        } else {
            return super.onOptionsItemSelected(item);
        }
        return true;
    }

    private void confirmDiscard(final Runnable action) {
        if (!dirty) {
            action.run();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Unsaved changes")
                .setMessage("Discard the changes you made?")
                .setPositiveButton("Discard", (DialogInterface d, int w) -> action.run())
                .setNegativeButton("Cancel", null).show();
    }

    @Override
    public void onBackPressed() {
        if (!dirty) {
            super.onBackPressed();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Unsaved changes")
                .setMessage("Leave without saving?")
                .setPositiveButton("Leave", (d, w) -> {
                    dirty = false;
                    finish();
                })
                .setNegativeButton("Stay", null).show();
    }

    // ---------------- auto-saved draft ----------------

    @Override
    protected void onStop() {
        super.onStop();
        if (isFinishing() || !dirty || !Draft.enabled(this)) {
            Draft.delete(this, "sheet");
            return;
        }
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(Draft.file(this, "sheet"))) {
            grid.recalculate();
            new XlsxWriter().write(workbook, out, false);
        } catch (Exception ignored) {
            Draft.delete(this, "sheet");
        }
    }

    private void offerDraftRestore() {
        if (!Draft.enabled(this)) {
            return;
        }
        if (!Draft.exists(this, "sheet")) return;
        new AlertDialog.Builder(this).setTitle("Recover unsaved work?")
                .setMessage("OfficeLite found an auto-saved spreadsheet from last time.")
                .setPositiveButton("Recover", (DialogInterface d, int w) -> {
                    try (java.io.FileInputStream in = new java.io.FileInputStream(Draft.file(this, "sheet"))) {
                        Workbook wb = new XlsxReader().read(in);
                        workbook = wb;
                        grid.setData(workbook, workbook.firstVisible());
                        rebuildTabs();
                        currentName = "Recovered";
                        dirty = true;
                        updateTitle();
                    } catch (Exception e) {
                        toast("Could not recover: " + e.getMessage());
                    }
                })
                .setNegativeButton("Discard", (DialogInterface d, int w) -> Draft.delete(this, "sheet"))
                .setCancelable(false).show();
    }

    // ---------------- PDF export ----------------

    // ---------------- find & replace / print / export glue ----------------

    private int[] selectionRect() {
        return new int[]{grid.selMinRow(), grid.selMinCol(), grid.selMaxRow(), grid.selMaxCol()};
    }

    private final ErrorDialogs.Host errorHost = new ErrorDialogs.Host() {
        @Override
        public android.app.Activity activity() {
            return SheetActivity.this;
        }

        @Override
        public Workbook workbook() {
            return workbook;
        }

        @Override
        public Sheet sheet() {
            return grid.getSheet();
        }

        @Override
        public SpreadsheetView grid() {
            return grid;
        }

        @Override
        public void beforeEdit(String label) {
            pushUndo(label);
        }

        @Override
        public void afterEdit() {
            grid.recalculate();
            onSelectionChanged();
            grid.invalidate();
        }

        @Override
        public void goTo(Sheet s, int r, int c) {
            if (s != grid.getSheet()) {
                int i = workbook.sheets.indexOf(s);
                if (i >= 0) switchTo(i);
            }
            grid.selectCell(r, c);
        }
    };

    private final FindDialog.Host findHost = new FindDialog.Host() {
        @Override
        public android.app.Activity activity() {
            return SheetActivity.this;
        }

        @Override
        public Workbook workbook() {
            return workbook;
        }

        @Override
        public Sheet sheet() {
            return grid.getSheet();
        }

        @Override
        public int row() {
            return grid.getActiveRow();
        }

        @Override
        public int col() {
            return grid.getActiveCol();
        }

        @Override
        public int[] selection() {
            return selectionRect();
        }

        @Override
        public void goTo(Sheet s, int r, int c) {
            if (s != grid.getSheet()) {
                int i = workbook.sheets.indexOf(s);
                if (i >= 0) switchTo(i);
            }
            grid.selectCell(r, c);
            onSelectionChanged();
        }

        @Override
        public void beforeEdit(String label) {
            pushUndoAllSheets(label);
        }

        @Override
        public void afterEdit() {
            grid.recalculate();
            onSelectionChanged();
            updateStatus();
            grid.invalidate();
        }

        @Override
        public boolean editable() {
            return !viewOnly;
        }
    };

    private final PrintDialogs.Host printHost = new PrintDialogs.Host() {
        @Override
        public android.app.Activity activity() {
            return SheetActivity.this;
        }

        @Override
        public Workbook workbook() {
            return workbook;
        }

        @Override
        public Sheet sheet() {
            return grid.getSheet();
        }

        @Override
        public String fileName() {
            return FileUtil.baseName(currentName);
        }

        @Override
        public int[] selectionRange() {
            boolean multi = grid.selMinRow() != grid.selMaxRow() || grid.selMinCol() != grid.selMaxCol();
            return multi ? selectionRect() : null;
        }

        @Override
        public void editPageSetup(Runnable then) {
            autoUndo("Page setup");
            ViewDialogs.pageSetup(SheetActivity.this, grid.getSheet(), () -> {
                markDirty();
                viewChanged(null);
                if (then != null) then.run();
            });
        }
    };

    private void showFind(boolean replace) {
        FindDialog.show(findHost, replace);
    }

    private void startPdfExport() {
        PrintDialogs.choose(printHost, true, job -> {
            pendingJob = job;
            pdfLauncher.launch(FileUtil.baseName(currentName) + (job.parts.size() == 1 ? "_" + job.parts.get(0).sheet.name : "") + ".pdf");
        });
    }

    private void startCsvExport() {
        PrintDialogs.csvOptions(printHost, o -> {
            pendingCsv = o;
            csvLauncher.launch(FileUtil.baseName(currentName) + "_" + grid.getSheet().name + ".csv");
        });
    }

    private void startPngExport() {
        PrintDialogs.imageOptions(printHost, o -> {
            pendingImage = o;
            pngLauncher.launch(FileUtil.baseName(currentName) + "_" + grid.getSheet().name + ".png");
        });
    }

    private void writeCsv(@Nullable Uri uri) {
        final PrintDialogs.CsvOptions o = pendingCsv;
        pendingCsv = null;
        if (uri == null || o == null) return;
        grid.recalculate();
        final Sheet sh = grid.getSheet();
        final int[] range = o.selectionOnly ? printHost.selectionRange() : null;
        final LoadDialog wait = new LoadDialog(this, "Exporting CSV", sh.name);
        wait.show();
        wait.indeterminate("Writing\u2026");
        new Thread(() -> {
            Throwable err = null;
            int rows = 0;
            try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new IOException("Cannot write file");
                try (java.io.Writer w = new BufferedWriter(new OutputStreamWriter(out, java.nio.charset.StandardCharsets.UTF_8), 1 << 16)) {
                    if (o.bom) w.write('\uFEFF');
                    rows = CsvIO.write(sh, range, o.delim, o.displayed, o.skipHidden, w);
                }
            } catch (Throwable e) {
                err = e;
            }
            final Throwable fe = err;
            final int fr = rows;
            runOnUiThread(() -> {
                wait.dismiss();
                if (fe != null) showError("Could not export CSV", fe);
                else toast("CSV saved (" + fr + " rows)");
            });
        }, "csv-export").start();
    }

    private void writePng(@Nullable Uri uri) {
        final PrintDialogs.ImageOptions o = pendingImage;
        pendingImage = null;
        if (uri == null || o == null) return;
        grid.recalculate();
        final LoadDialog wait = new LoadDialog(this, "Exporting picture", grid.getSheet().name);
        wait.show();
        wait.indeterminate("Drawing\u2026");
        new Thread(() -> {
            Throwable err = null;
            try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new IOException("Cannot write file");
                android.graphics.Bitmap bmp = PrintDialogs.image(printHost, o);
                try {
                    bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
                } finally {
                    bmp.recycle();
                }
            } catch (Throwable e) {
                err = e;
            }
            final Throwable fe = err;
            runOnUiThread(() -> {
                wait.dismiss();
                if (fe != null) showError("Could not export the picture", fe);
                else toast("Picture saved");
            });
        }, "png-export").start();
    }

    private void exportPdf(@Nullable Uri uri) {
        final PrintDialogs.Job job = pendingJob;
        pendingJob = null;
        if (uri == null || job == null) return;
        grid.recalculate();
        final LoadDialog wait = new LoadDialog(this, "Exporting PDF", job.pages() + " pages");
        wait.show();
        wait.indeterminate("Drawing pages\u2026");
        new Thread(() -> {
            Throwable err = null;
            try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new IOException("Cannot write file");
                PrintDialogs.writePdf(job, out);
            } catch (Throwable e) {
                err = e;
            }
            final Throwable fe = err;
            runOnUiThread(() -> {
                wait.dismiss();
                if (fe != null) showError("Could not export the PDF", fe);
                else toast("PDF saved (" + job.pages() + " pages)");
            });
        }, "pdf-export").start();
    }
}
