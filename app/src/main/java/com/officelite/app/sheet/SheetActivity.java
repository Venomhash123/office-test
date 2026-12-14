package com.officelite.app.sheet;

import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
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
import com.officelite.app.core.ClipboardManager;
import com.officelite.app.core.FormulaEngine;
import com.officelite.app.core.RangeOps;
import com.officelite.app.core.Sheet;
import com.officelite.app.core.Workbook;
import com.officelite.app.core.XlsxReader;
import com.officelite.app.core.XlsxWriter;
import com.officelite.app.util.FileUtil;
import com.officelite.app.util.RecentFiles;
import com.officelite.app.util.Draft;
import com.officelite.app.util.Ribbon;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.Map;

public class SheetActivity extends AppCompatActivity {

    private enum Pending { SAVE, EXPORT_SHEET_VALUES, EXPORT_BOOK_VALUES }

    private interface CellOp {
        void apply(Cell c);
    }

    private interface TextCallback {
        void onText(String text);
    }

    private static final class Snap {
        Sheet sheet;
        Map<Long, Cell> data;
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
    private LinearLayout tabs;

    private final ClipboardManager clipboard = new ClipboardManager();
    private final ArrayDeque<Snap> undoStack = new ArrayDeque<>();
    private final ArrayDeque<Snap> redoStack = new ArrayDeque<>();

    private Uri currentUri;
    private boolean uriWritable;
    private String currentName = "Workbook";
    private boolean dirty;
    private Pending pending = Pending.SAVE;

    private final ActivityResultLauncher<String[]> openLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onOpenPicked);

    private final ActivityResultLauncher<String> createLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument(FileUtil.XLSX_MIME), this::onCreatePicked);

    private final ActivityResultLauncher<String> pdfLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/pdf"), this::exportPdf);

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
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
            public void onLayoutChanged() {
                markDirty();
            }

            @Override
            public void onZoomChanged() {
                updateZoomLabel();
            }
        });
        grid.setData(workbook, workbook.sheets.get(0));
        rebuildTabs();
        updateTitle();

        bind(R.id.btnCommit, v -> commitFormulaBar());
        buildRibbon();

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
            grid.setData(workbook, workbook.sheets.get(0));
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

    private void onSelectionChanged() {
        String ref = Sheet.cellRef(grid.selMinRow(), grid.selMinCol());
        if (grid.selMinRow() != grid.selMaxRow() || grid.selMinCol() != grid.selMaxCol()) {
            ref += ":" + Sheet.cellRef(grid.selMaxRow(), grid.selMaxCol());
        }
        cellRefLabel.setText(ref);
        updateSizeLabel();
        formulaBar.setText(grid.activeCellRawContent());
        updateStatus();
    }

    private void updateStatus() {
        Sheet s = grid.getSheet();
        int r0 = grid.selMinRow(), r1 = grid.selMaxRow(), c0 = grid.selMinCol(), c1 = grid.selMaxCol();
        int count = 0, nums = 0;
        double sum = 0;
        for (Map.Entry<Long, Cell> e : s.entries()) {
            int r = Sheet.rowOf(e.getKey()), c = Sheet.colOf(e.getKey());
            if (r < r0 || r > r1 || c < c0 || c > c1) continue;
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
    }

    private void commitFormulaBar() {
        pushUndo();
        grid.commitActiveCellContent(formulaBar.getText().toString());
        grid.moveSelection(1, 0);
        updateStatus();
    }

    // ---------------- undo / redo ----------------

    private void pushUndo() {
        Snap s = new Snap();
        s.sheet = grid.getSheet();
        s.data = s.sheet.snapshot();
        undoStack.push(s);
        while (undoStack.size() > 30) undoStack.removeLast();
        redoStack.clear();
        markDirty();
    }

    private void undo() {
        if (undoStack.isEmpty()) {
            toast("Nothing to undo");
            return;
        }
        applySnap(undoStack.pop(), redoStack);
    }

    private void redo() {
        if (redoStack.isEmpty()) {
            toast("Nothing to redo");
            return;
        }
        applySnap(redoStack.pop(), undoStack);
    }

    private void applySnap(Snap s, ArrayDeque<Snap> other) {
        if (!workbook.sheets.contains(s.sheet)) return;
        Snap inverse = new Snap();
        inverse.sheet = s.sheet;
        inverse.data = s.sheet.snapshot();
        other.push(inverse);
        s.sheet.restore(s.data);
        if (s.sheet != grid.getSheet()) {
            grid.setData(workbook, s.sheet);
            rebuildTabs();
        }
        grid.recalculate();
        onSelectionChanged();
        markDirty();
    }

    // ---------------- formatting ----------------

    private void withSelection(CellOp op) {
        pushUndo();
        Sheet s = grid.getSheet();
        for (int r = grid.selMinRow(); r <= grid.selMaxRow(); r++) {
            for (int c = grid.selMinCol(); c <= grid.selMaxCol(); c++) {
                Cell cell = s.get(r, c);
                op.apply(cell);
                s.set(r, c, cell);
            }
        }
        grid.recalculate();
        updateStatus();
    }

    private void toggleBold() {
        final boolean v = !grid.getSheet().get(grid.getActiveRow(), grid.getActiveCol()).bold;
        withSelection(c -> c.bold = v);
    }

    private void toggleItalic() {
        final boolean v = !grid.getSheet().get(grid.getActiveRow(), grid.getActiveCol()).italic;
        withSelection(c -> c.italic = v);
    }

    private void chooseFill() {
        new AlertDialog.Builder(this).setTitle("Fill colour")
                .setItems(COLOR_NAMES, (d, which) -> {
                    final int color = COLORS[which];
                    withSelection(c -> c.bgColor = color);
                }).show();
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

        Ribbon.Page home = ribbon.page("Home");
        home.button("Undo", this::undo);
        home.button("Redo", this::redo);
        home.separator();
        home.button("Cut", () -> copyOrCut(true));
        home.button("Copy", () -> copyOrCut(false));
        home.button("Paste", this::pasteNormal);
        home.button("Paste special", this::showPasteSpecial);
        home.separator();
        home.styledButton("B", Typeface.BOLD, this::toggleBold);
        home.styledButton("I", Typeface.ITALIC, this::toggleItalic);
        home.button("U", this::toggleUnderline);
        home.separator();
        home.button("A\u2212", () -> stepFontSize(-1));
        sizeButton = home.button("11", this::chooseFontSize);
        home.button("A+", () -> stepFontSize(1));
        home.separator();
        home.button("Text colour", this::chooseTextColor);
        home.button("Fill", this::chooseFill);
        home.button("Border", this::toggleBorder);
        home.separator();
        home.button("Left", () -> setAlign(1));
        home.button("Centre", () -> setAlign(2));
        home.button("Right", () -> setAlign(3));

        Ribbon.Page format = ribbon.page("Format");
        for (int i = 0; i < FORMATS.length; i++) {
            final CellFormat f = FORMATS[i];
            format.button(FORMAT_NAMES[i], () -> withSelection(c -> c.format = f));
        }
        format.separator();
        format.button("Clear formatting", () -> withSelection(c -> {
            c.format = CellFormat.GENERAL;
            c.bold = false;
            c.italic = false;
            c.underline = false;
            c.bgColor = 0;
            c.textColor = 0;
            c.fontSize = 0;
            c.hAlign = 0;
            c.border = false;
        }));

        Ribbon.Page data = ribbon.page("Data");
        data.button("Sort A\u2192Z", () -> sort(true));
        data.button("Sort Z\u2192A", () -> sort(false));
        data.separator();
        data.button("Fill down", () -> fill(true));
        data.button("Fill right", () -> fill(false));
        data.separator();
        data.button("Insert row", () -> structure(true, true));
        data.button("Insert column", () -> structure(false, true));
        data.button("Delete row", () -> structure(true, false));
        data.button("Delete column", () -> structure(false, false));
        data.separator();
        data.button("Clear", this::clearSelection);
        data.button("Functions", this::showFunctions);

        Ribbon.Page view = ribbon.page("View");
        view.button("Zoom \u2212", () -> grid.zoomBy(1f / 1.2f));
        zoomButton = view.button("100%", () -> grid.setZoom(1f));
        view.button("Zoom +", () -> grid.zoomBy(1.2f));
        view.separator();
        view.button("Auto-fit column", () -> grid.autoFitSelection());
        view.button("Auto-fit all", () -> grid.autoFitAll());
        view.button("Column width", this::chooseColumnWidth);
        view.button("Row height", this::chooseRowHeight);
        view.separator();
        view.button("Select all", () -> grid.selectAll());
    }

    private void updateZoomLabel() {
        if (zoomButton != null) zoomButton.setText(Math.round(grid.getZoom() * 100) + "%");
    }

    private void updateSizeLabel() {
        if (sizeButton == null) return;
        int fs = grid.getSheet().get(grid.getActiveRow(), grid.getActiveCol()).fontSize;
        sizeButton.setText(String.valueOf(fs == 0 ? 11 : fs));
    }

    private void applyFontSize(final int pt) {
        withSelection(c -> c.fontSize = pt == 11 ? 0 : pt);
        grid.fitRowsToFont(pt);
        updateSizeLabel();
    }

    private void stepFontSize(int dir) {
        int fs = grid.getSheet().get(grid.getActiveRow(), grid.getActiveCol()).fontSize;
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
        new AlertDialog.Builder(this).setTitle("Text colour")
                .setItems(TEXT_COLOR_NAMES, (d, which) -> {
                    final int color = TEXT_COLORS[which];
                    withSelection(c -> c.textColor = color);
                }).show();
    }

    private void toggleUnderline() {
        final boolean v = !grid.getSheet().get(grid.getActiveRow(), grid.getActiveCol()).underline;
        withSelection(c -> c.underline = v);
    }

    private void toggleBorder() {
        final boolean v = !grid.getSheet().get(grid.getActiveRow(), grid.getActiveCol()).border;
        withSelection(c -> c.border = v);
    }

    private void setAlign(final int a) {
        withSelection(c -> c.hAlign = a);
    }

    private void chooseRowHeight() {
        final String[] names = {"Compact", "Normal", "Tall", "Extra tall"};
        final int[] heights = {28, 38, 56, 80};
        new AlertDialog.Builder(this).setTitle("Row height")
                .setItems(names, (d, which) -> grid.setRowHeightDp(heights[which])).show();
    }

    // ---------------- clipboard ----------------

    private void copyOrCut(boolean cut) {
        Sheet s = grid.getSheet();
        if (cut) {
            clipboard.cutRange(s, grid.selMinRow(), grid.selMinCol(), grid.selMaxRow(), grid.selMaxCol());
        } else {
            clipboard.copyRange(s, grid.selMinRow(), grid.selMinCol(), grid.selMaxRow(), grid.selMaxCol());
        }
        int n = (grid.selMaxRow() - grid.selMinRow() + 1) * (grid.selMaxCol() - grid.selMinCol() + 1);
        toast((cut ? "Cut " : "Copied ") + n + " cell(s)");
    }

    private void pasteNormal() {
        if (!clipboard.hasContent()) {
            toast("Nothing copied yet");
            return;
        }
        pushUndoForPaste();
        clipboard.paste(grid.getSheet(), grid.selMinRow(), grid.selMinCol(), ClipboardManager.PasteMode.ALL, false);
        grid.recalculate();
        updateStatus();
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
        pushUndo();
        grid.getSheet().clearContents(grid.selMinRow(), grid.selMinCol(), grid.selMaxRow(), grid.selMaxCol());
        grid.recalculate();
        onSelectionChanged();
    }

    private void fill(boolean down) {
        pushUndo();
        Sheet s = grid.getSheet();
        if (down) RangeOps.fillDown(s, grid.selMinRow(), grid.selMinCol(), grid.selMaxRow(), grid.selMaxCol());
        else RangeOps.fillRight(s, grid.selMinRow(), grid.selMinCol(), grid.selMaxRow(), grid.selMaxCol());
        grid.recalculate();
        updateStatus();
    }

    private void sort(boolean asc) {
        Sheet s = grid.getSheet();
        int r0 = grid.selMinRow(), r1 = grid.selMaxRow(), c0 = grid.selMinCol(), c1 = grid.selMaxCol();
        int key = c0;
        if (r0 == r1 && c0 == c1) {
            r0 = 0;
            r1 = Math.max(0, s.usedMaxRow());
            c0 = 0;
            c1 = Math.max(0, s.usedMaxCol());
            key = grid.getActiveCol();
        }
        pushUndo();
        grid.recalculate();
        RangeOps.sortRows(s, r0, c0, r1, c1, key, asc);
        grid.recalculate();
        updateStatus();
    }

    private void structure(boolean rows, boolean insert) {
        pushUndo();
        Sheet s = grid.getSheet();
        if (rows) {
            int n = grid.selMaxRow() - grid.selMinRow() + 1;
            if (insert) s.insertRows(grid.selMinRow(), n);
            else s.deleteRows(grid.selMinRow(), n);
        } else {
            int n = grid.selMaxCol() - grid.selMinCol() + 1;
            if (insert) s.insertCols(grid.selMinCol(), n);
            else s.deleteCols(grid.selMinCol(), n);
        }
        grid.recalculate();
        onSelectionChanged();
    }

    private void chooseColumnWidth() {
        final String[] names = {"Narrow", "Normal", "Wide", "Extra wide"};
        final int[] widths = {70, 100, 140, 200};
        new AlertDialog.Builder(this).setTitle("Column width")
                .setItems(names, (d, which) -> grid.setColumnWidthDp(widths[which])).show();
    }

    private void showFunctions() {
        new AlertDialog.Builder(this).setTitle("Supported formulas")
                .setMessage("Operators: + - * / ^ % = <> < > <= >=\n\n"
                        + "Maths: SUM AVERAGE COUNT COUNTA COUNTBLANK MIN MAX PRODUCT MEDIAN LARGE SMALL SUMPRODUCT ROUND ROUNDUP ROUNDDOWN CEILING FLOOR ABS SQRT INT SIGN POWER MOD LN LOG10 EXP PI\n\n"
                        + "Logic: IF IFERROR CHOOSE AND OR NOT ISBLANK ISNUMBER ISTEXT ISERROR ISNA\n\n"
                        + "Lookup: VLOOKUP HLOOKUP INDEX MATCH  e.g. =VLOOKUP(A2,F1:H20,3,FALSE)\n\n"
                        + "Text: LEFT RIGHT MID LEN UPPER LOWER PROPER TRIM CONCAT SUBSTITUTE FIND SEARCH REPT TEXT VALUE EXACT and the & operator\n\n"
                        + "Conditional: SUMIF COUNTIF AVERAGEIF SUMIFS COUNTIFS  e.g. =SUMIF(A1:A9,\">5\")\n\n"
                        + "Dates: TODAY NOW DATE YEAR MONTH DAY\n\n"
                        + "References: A1, $A$1, A1:B5, Sheet2!A1, 'My Sheet'!A1:B3\n\n"
                        + "Formulas from other apps that use functions not listed here keep the value saved in the file.")
                .setPositiveButton("OK", null).show();
    }

    // ---------------- sheet tabs ----------------

    private void rebuildTabs() {
        tabs.removeAllViews();
        for (int i = 0; i < workbook.sheets.size(); i++) {
            final int index = i;
            Sheet s = workbook.sheets.get(i);
            Button b = new Button(this, null, android.R.attr.buttonBarButtonStyle);
            b.setText(s.name);
            b.setAllCaps(false);
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            boolean active = s == grid.getSheet();
            b.setTextColor(active ? 0xFF1E6B3C : 0xFF3C4043);
            b.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
            b.setBackgroundColor(active ? Color.WHITE : Color.TRANSPARENT);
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
            Sheet s = workbook.addSheet();
            markDirty();
            grid.setData(workbook, s);
            rebuildTabs();
        });
        tabs.addView(add, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
    }

    private void switchTo(int index) {
        grid.setData(workbook, workbook.sheets.get(index));
        rebuildTabs();
    }

    private void sheetMenu(final int index) {
        final Sheet s = workbook.sheets.get(index);
        String[] items = {"Rename", "Duplicate", "Delete", "Extract this sheet (values only)…"};
        new AlertDialog.Builder(this).setTitle(s.name).setItems(items, (d, which) -> {
            if (which == 0) renameSheet(s);
            else if (which == 1) duplicateSheet(s);
            else if (which == 2) deleteSheet(s);
            else {
                switchTo(index);
                startSave(Pending.EXPORT_SHEET_VALUES);
            }
        }).show();
    }

    private void renameSheet(final Sheet s) {
        prompt("Rename sheet", s.name, text -> {
            String old = s.name;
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
            markDirty();
            grid.recalculate();
            rebuildTabs();
        });
    }

    private void duplicateSheet(Sheet s) {
        Sheet copy = new Sheet(s.name, s.rowCount, s.colCount);
        copy.restore(s.snapshot());
        copy.copySizesFrom(s);
        String base = s.name + " (2)";
        String n = base;
        int i = 3;
        while (workbook.find(n) != null) n = s.name + " (" + i++ + ")";
        workbook.rename(copy, n);
        workbook.sheets.add(workbook.sheets.indexOf(s) + 1, copy);
        markDirty();
        grid.setData(workbook, copy);
        rebuildTabs();
    }

    private void deleteSheet(final Sheet s) {
        if (workbook.sheets.size() <= 1) {
            toast("A workbook needs at least one sheet");
            return;
        }
        new AlertDialog.Builder(this).setTitle("Delete \"" + s.name + "\"?")
                .setMessage("This cannot be undone.")
                .setPositiveButton("Delete", (d, w) -> {
                    int idx = workbook.sheets.indexOf(s);
                    workbook.remove(s);
                    undoStack.clear();
                    redoStack.clear();
                    markDirty();
                    grid.setData(workbook, workbook.sheets.get(Math.max(0, idx - 1)));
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

    private void loadUri(Uri uri) {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("Cannot open file");
            Workbook wb = new XlsxReader().read(in);
            workbook = wb;
            undoStack.clear();
            redoStack.clear();
            grid.setData(workbook, workbook.sheets.get(0));
            rebuildTabs();
            currentUri = null;
            uriWritable = false;
            currentName = FileUtil.baseName(FileUtil.displayName(this, uri));
            RecentFiles.add(this, uri, FileUtil.displayName(this, uri));
            dirty = false;
            updateTitle();
        } catch (Exception e) {
            Toast.makeText(this, "Could not open file: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void startSave(Pending mode) {
        pending = mode;
        String base = FileUtil.baseName(currentName);
        String name;
        if (mode == Pending.EXPORT_SHEET_VALUES) name = base + "_" + grid.getSheet().name + "_values.xlsx";
        else if (mode == Pending.EXPORT_BOOK_VALUES) name = base + "_values.xlsx";
        else name = base + ".xlsx";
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
        grid.recalculate();
        try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IOException("Cannot open file for writing");
            XlsxWriter w = new XlsxWriter();
            if (mode == Pending.SAVE) w.write(workbook, out, false);
            else if (mode == Pending.EXPORT_SHEET_VALUES) w.write(grid.getSheet(), out, true);
            else w.write(workbook, out, true);
            toast("Saved");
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

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_sheet, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_new) {
            confirmDiscard(() -> {
                workbook = new Workbook();
                undoStack.clear();
                redoStack.clear();
                currentUri = null;
                uriWritable = false;
                currentName = "Workbook";
                dirty = false;
                grid.setData(workbook, workbook.sheets.get(0));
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
            pdfLauncher.launch(FileUtil.baseName(currentName) + "_" + grid.getSheet().name + ".pdf");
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
        if (isFinishing() || !dirty) {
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
        if (!Draft.exists(this, "sheet")) return;
        new AlertDialog.Builder(this).setTitle("Recover unsaved work?")
                .setMessage("OfficeLite found an auto-saved spreadsheet from last time.")
                .setPositiveButton("Recover", (DialogInterface d, int w) -> {
                    try (java.io.FileInputStream in = new java.io.FileInputStream(Draft.file(this, "sheet"))) {
                        Workbook wb = new XlsxReader().read(in);
                        workbook = wb;
                        grid.setData(workbook, workbook.sheets.get(0));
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

    private void exportPdf(@Nullable Uri uri) {
        if (uri == null) return;
        grid.recalculate();
        com.officelite.app.core.Sheet sh = grid.getSheet();
        int maxR = sh.usedMaxRow(), maxC = sh.usedMaxCol();
        if (maxR < 0 || maxC < 0) {
            toast("Sheet is empty");
            return;
        }
        final int pageW = 842, pageH = 595, margin = 28;
        final float rowH = 20f, defColW = 80f;
        float[] colW = new float[maxC + 1];
        for (int c = 0; c <= maxC; c++) {
            Float w = sh.colWidths.get(c);
            colW[c] = w == null ? defColW : Math.max(30f, w * 0.8f);
        }
        android.graphics.pdf.PdfDocument pdf = new android.graphics.pdf.PdfDocument();
        android.graphics.Paint text = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        android.graphics.Paint fill = new android.graphics.Paint();
        android.graphics.Paint line = new android.graphics.Paint();
        line.setColor(0xFFBDBDBD);
        line.setStrokeWidth(0.5f);
        line.setStyle(android.graphics.Paint.Style.STROKE);
        int pageNo = 1;
        int rowsPerPage = (int) ((pageH - 2 * margin) / rowH);
        try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IOException("Cannot write file");
            int c0 = 0;
            while (c0 <= maxC) {
                int c1 = c0;
                float w = colW[c0];
                while (c1 + 1 <= maxC && w + colW[c1 + 1] <= pageW - 2 * margin) {
                    c1++;
                    w += colW[c1];
                }
                for (int r0 = 0; r0 <= maxR; r0 += rowsPerPage) {
                    int r1 = Math.min(maxR, r0 + rowsPerPage - 1);
                    android.graphics.pdf.PdfDocument.Page page = pdf.startPage(
                            new android.graphics.pdf.PdfDocument.PageInfo.Builder(pageW, pageH, pageNo++).create());
                    android.graphics.Canvas cv = page.getCanvas();
                    float y = margin;
                    for (int r = r0; r <= r1; r++) {
                        float x = margin;
                        for (int c = c0; c <= c1; c++) {
                            com.officelite.app.core.Cell cell = sh.getIfPresent(r, c);
                            if (cell != null && cell.bgColor != 0) {
                                fill.setColor(cell.bgColor);
                                cv.drawRect(x, y, x + colW[c], y + rowH, fill);
                            }
                            cv.drawRect(x, y, x + colW[c], y + rowH, line);
                            if (cell != null) {
                                String t = cell.displayText();
                                if (t != null && !t.isEmpty()) {
                                    text.setColor(cell.textColor != 0 ? cell.textColor : 0xFF000000);
                                    text.setTextSize(cell.fontSize > 0 ? Math.min(cell.fontSize, 14) : 10f);
                                    text.setFakeBoldText(cell.bold);
                                    text.setTextSkewX(cell.italic ? -0.25f : 0f);
                                    float tw = text.measureText(t);
                                    float tx = x + 3;
                                    if (cell.hAlign == 2) tx = x + (colW[c] - tw) / 2;
                                    else if (cell.hAlign == 3) tx = x + colW[c] - tw - 3;
                                    cv.save();
                                    cv.clipRect(x, y, x + colW[c], y + rowH);
                                    cv.drawText(t, tx, y + rowH - 6, text);
                                    cv.restore();
                                }
                            }
                            x += colW[c];
                        }
                        y += rowH;
                    }
                    pdf.finishPage(page);
                }
                c0 = c1 + 1;
            }
            pdf.writeTo(out);
            toast("PDF saved");
        } catch (Exception e) {
            Toast.makeText(this, "Could not export PDF: " + e.getMessage(), Toast.LENGTH_LONG).show();
        } finally {
            pdf.close();
        }
    }
}
