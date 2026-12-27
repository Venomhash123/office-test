package com.officelite.app.sheet;

import android.app.Activity;
import android.app.Dialog;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.officelite.app.core.Cell;
import com.officelite.app.core.FindReplace;
import com.officelite.app.core.Sheet;
import com.officelite.app.core.Workbook;
import com.officelite.app.util.LoadDialog;

import java.util.List;

/** Find & Replace panel: stays at the bottom so the sheet above remains visible and scrollable. */
final class FindDialog {
    interface Host {
        Activity activity();

        Workbook workbook();

        Sheet sheet();

        int row();

        int col();

        /** Selected {r0, c0, r1, c1}. */
        int[] selection();

        void goTo(Sheet s, int r, int c);

        /** Called before cells are changed (undo checkpoint); label names the step. */
        void beforeEdit(String label);

        void afterEdit();

        /** False in view mode. */
        boolean editable();
    }

    // remembered during the session
    private static String lastFind = "", lastReplace = "";
    private static boolean mCase, mWhole, mWild, mValues, mCols;
    private static int mScope;

    private final Host host;
    private Dialog dlg;
    private final EditText findBox, replBox;
    private final CheckBox cCase, cWhole, cWild;
    private final Spinner within, lookIn, order;
    private final TextView status;
    private static FindDialog open;

    static void show(Host h, boolean withReplace) {
        if (open != null) open.dlg.dismiss();
        open = new FindDialog(h, withReplace);
    }

    private FindDialog(Host h, boolean withReplace) {
        host = h;
        Activity a = h.activity();
        float d = a.getResources().getDisplayMetrics().density;
        int pad = (int) (10 * d);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(0xFFF8F9FA);
        box.setPadding(pad, pad / 2, pad, pad / 2);

        LinearLayout r1 = new LinearLayout(a);
        r1.setOrientation(LinearLayout.HORIZONTAL);
        r1.setGravity(Gravity.CENTER_VERTICAL);
        findBox = edit(a, "Find", lastFind);
        r1.addView(findBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button close = btn(a, "\u2715", () -> dlg.dismiss());
        r1.addView(close, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (int) (40 * d)));
        box.addView(r1);
        replBox = edit(a, "Replace with", lastReplace);
        box.addView(replBox);

        LinearLayout r3 = new LinearLayout(a);
        r3.setOrientation(LinearLayout.HORIZONTAL);
        cCase = check(a, "Match case", mCase);
        cWhole = check(a, "Entire cell", mWhole);
        cWild = check(a, "Wildcards", mWild);
        r3.addView(cCase, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r3.addView(cWhole, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r3.addView(cWild, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(r3);

        LinearLayout r4 = new LinearLayout(a);
        r4.setOrientation(LinearLayout.HORIZONTAL);
        within = spinner(a, new String[]{"In sheet", "In workbook", "In selection"}, mScope);
        lookIn = spinner(a, new String[]{"Formulas", "Values"}, mValues ? 1 : 0);
        order = spinner(a, new String[]{"By rows", "By columns"}, mCols ? 1 : 0);
        r4.addView(within, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r4.addView(lookIn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r4.addView(order, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(r4);

        LinearLayout r5 = new LinearLayout(a);
        r5.setOrientation(LinearLayout.HORIZONTAL);
        add(r5, btn(a, "\u25C0", () -> go(false)), d);
        add(r5, btn(a, "Next", () -> go(true)), d);
        add(r5, btn(a, "Replace", this::replaceOne), d);
        add(r5, btn(a, "Replace all", this::replaceAll), d);
        add(r5, btn(a, "Find all", this::findAll), d);
        box.addView(r5);
        status = new TextView(a);
        status.setTextSize(12);
        status.setTextColor(0xFF5F6368);
        box.addView(status);

        if (!withReplace) replBox.requestFocus();
        ScrollView sv = new ScrollView(a);
        sv.addView(box);
        dlg = new Dialog(a);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setContentView(sv);
        dlg.setCanceledOnTouchOutside(false);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            w.setBackgroundDrawableResource(android.R.color.transparent);
        }
        dlg.setOnDismissListener(x -> {
            save();
            if (open == this) open = null;
        });
        dlg.show();
        if (withReplace) replBox.setVisibility(View.VISIBLE);
        else replBox.setVisibility(View.VISIBLE);
        findBox.requestFocus();
    }

    private static void add(LinearLayout row, Button b, float d) {
        b.setTextSize(12);
        row.addView(b, new LinearLayout.LayoutParams(0, (int) (42 * d), 1f));
    }

    private static EditText edit(Activity a, String hint, String v) {
        EditText e = new EditText(a);
        e.setHint(hint);
        e.setText(v);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        e.setTextColor(0xFF202124);
        e.setTextSize(15);
        return e;
    }

    private static CheckBox check(Activity a, String t, boolean v) {
        CheckBox c = new CheckBox(a);
        c.setText(t);
        c.setTextSize(12);
        c.setChecked(v);
        return c;
    }

    private static Spinner spinner(Activity a, String[] items, int sel) {
        Spinner s = new Spinner(a);
        s.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, items));
        s.setSelection(sel);
        return s;
    }

    private static Button btn(Activity a, String t, Runnable r) {
        Button b = new Button(a, null, android.R.attr.borderlessButtonStyle);
        b.setText(t);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(4, 0, 4, 0);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private void save() {
        lastFind = findBox.getText().toString();
        lastReplace = replBox.getText().toString();
        mCase = cCase.isChecked();
        mWhole = cWhole.isChecked();
        mWild = cWild.isChecked();
        mScope = within.getSelectedItemPosition();
        mValues = lookIn.getSelectedItemPosition() == 1;
        mCols = order.getSelectedItemPosition() == 1;
    }

    private FindReplace options() {
        FindReplace f = new FindReplace();
        f.find = findBox.getText().toString();
        f.replace = replBox.getText().toString();
        f.matchCase = cCase.isChecked();
        f.wholeCell = cWhole.isChecked();
        f.wildcards = cWild.isChecked();
        f.scope = within.getSelectedItemPosition();
        f.inFormulas = lookIn.getSelectedItemPosition() == 0;
        f.byRows = order.getSelectedItemPosition() == 0;
        f.selection = host.selection();
        return f;
    }

    /** Sheets still in the file must be read before a workbook search; shows progress while it happens. */
    private void prepare(FindReplace f, final Runnable then) {
        final Workbook wb = host.workbook();
        boolean need = false;
        if (f.scope == FindReplace.WORKBOOK) for (Sheet s : wb.sheets) if (!s.isLoaded()) need = true;
        if (!need) {
            then.run();
            return;
        }
        final Activity a = host.activity();
        final LoadDialog wait = new LoadDialog(a, "Searching", "Reading sheets\u2026");
        wait.show();
        new Thread(() -> {
            Throwable err = null;
            int n = wb.sheets.size();
            try {
                for (int i = 0; i < n; i++) {
                    Sheet s = wb.sheets.get(i);
                    wait.update(i * 100 / n, "Loading " + s.name);
                    if (!s.isLoaded()) s.ensureLoaded();
                }
            } catch (Throwable e) {
                err = e;
            }
            final Throwable fe = err;
            a.runOnUiThread(() -> {
                wait.dismiss();
                if (fe != null) status.setText("Could not read all sheets: " + fe.getMessage());
                else then.run();
            });
        }, "find-load").start();
    }

    private boolean valid(FindReplace f) {
        if (f.find.isEmpty()) {
            status.setText("Type what to find");
            return false;
        }
        if (f.pattern() == null) {
            status.setText("Cannot search for this text");
            return false;
        }
        return true;
    }

    private void go(final boolean forward) {
        final FindReplace f = options();
        if (!valid(f)) return;
        prepare(f, () -> {
            Workbook wb = host.workbook();
            FindReplace.Hit h = f.next(wb, host.sheet(), host.row(), host.col(), forward, null);
            if (h == null) {
                status.setText("No match");
                return;
            }
            host.goTo(h.sheet, h.row, h.col);
            int total = f.findAll(wb, host.sheet(), null).size();
            status.setText("Found at " + Sheet.cellRef(h.row, h.col) + (f.scope == FindReplace.WORKBOOK ? " on " + h.sheet.name : "") + "   (" + total + " matches)");
        });
    }

    private void replaceOne() {
        if (!host.editable()) {
            status.setText("View mode is on - switch to edit mode to replace");
            return;
        }
        final FindReplace f = options();
        if (!valid(f)) return;
        prepare(f, () -> {
            Sheet s = host.sheet();
            Cell cur = s.getIfPresent(host.row(), host.col());
            if (f.matches(f.pattern(), cur) && f.replaced(cur) != null && !FindReplace.hiddenFormula(s, cur)) {
                if (!s.canEdit(host.row(), host.col())) {
                    status.setText("This cell is locked");
                } else {
                    host.beforeEdit("Replace");
                    f.replaceAt(new FindReplace.Hit(s, host.row(), host.col()));
                    host.afterEdit();
                }
            }
            go(true);
        });
    }

    private void replaceAll() {
        if (!host.editable()) {
            status.setText("View mode is on - switch to edit mode to replace");
            return;
        }
        final FindReplace f = options();
        if (!valid(f)) return;
        prepare(f, () -> {
            host.beforeEdit("Replace all");
            int[] r = f.replaceAll(host.workbook(), host.sheet(), null);
            host.afterEdit();
            status.setText(r[0] + " replaced" + (r[1] > 0 ? ", " + r[1] + " skipped (locked or a calculated value)" : ""));
        });
    }

    private void findAll() {
        final FindReplace f = options();
        if (!valid(f)) return;
        prepare(f, () -> {
            final List<FindReplace.Hit> hits = f.findAll(host.workbook(), host.sheet(), null);
            if (hits.isEmpty()) {
                status.setText("No match");
                return;
            }
            status.setText(hits.size() + " matches");
            int shown = Math.min(hits.size(), 500);
            final String[] rows = new String[shown];
            for (int i = 0; i < shown; i++) {
                FindReplace.Hit h = hits.get(i);
                Cell c = h.sheet.getIfPresent(h.row, h.col);
                String t = c == null ? "" : (f.inFormulas && !FindReplace.hiddenFormula(h.sheet, c) ? c.rawContent : c.displayText());
                if (t.length() > 60) t = t.substring(0, 60) + "\u2026";
                rows[i] = (f.scope == FindReplace.WORKBOOK ? h.sheet.name + "!" : "") + Sheet.cellRef(h.row, h.col) + "   " + t.replace('\n', ' ');
            }
            new AlertDialog.Builder(host.activity()).setTitle(hits.size() + " matches" + (hits.size() > shown ? " (first " + shown + ")" : ""))
                    .setItems(rows, (d, which) -> host.goTo(hits.get(which).sheet, hits.get(which).row, hits.get(which).col))
                    .setNegativeButton("Close", null).show();
        });
    }
}
