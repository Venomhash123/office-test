package com.officelite.app.sheet;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import com.officelite.app.core.FloatObj;
import com.officelite.app.core.Pivot;
import com.officelite.app.core.Sheet;
import com.officelite.app.core.Workbook;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Dialogs of the Pivot tab: create, fields pane, value / field settings, grouping, slicers, timeline, chart, source, options. */
public final class PivotDialogs {
    private PivotDialogs() {
    }

    public interface Host extends DataDialogs.Host {
        /** Adds a sheet, makes it the active one and returns it. */
        Sheet newSheet();
    }

    /** The pivot being edited; a change replaces the pivot object, so dialogs always go through this holder. */
    static final class Ref {
        final Sheet host;
        Pivot p;

        Ref(Sheet host, Pivot p) {
            this.host = host;
            this.p = p;
        }
    }

    interface Edit {
        void apply(Pivot p);
    }

    static final int A_FILTERS = 0, A_COLS = 1, A_ROWS = 2, A_VALUES = 3;
    static final String[] AREA_NAMES = {"Filters", "Columns", "Rows", "Values"};

    // ---------------- small view helpers ----------------

    private static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    private static TextView label(Context c, String t, boolean bold) {
        TextView v = new TextView(c);
        v.setText(t);
        v.setTextColor(0xFF202124);
        v.setTextSize(14);
        v.setPadding(0, dp(c, 8), 0, dp(c, 2));
        if (bold) v.setTypeface(null, Typeface.BOLD);
        return v;
    }

    private static EditText edit(Context c, String hint, String text) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setText(text);
        e.setSingleLine(true);
        e.setTextSize(14);
        return e;
    }

    private static Spinner spinner(Context c, String[] items) {
        Spinner s = new Spinner(c);
        s.setAdapter(new ArrayAdapter<>(c, android.R.layout.simple_spinner_dropdown_item, items));
        return s;
    }

    private static CheckBox check(Context c, String t, boolean on) {
        CheckBox cb = new CheckBox(c);
        cb.setText(t);
        cb.setChecked(on);
        return cb;
    }

    private static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        int p = dp(c, 16);
        l.setPadding(p, dp(c, 8), p, dp(c, 8));
        return l;
    }

    private static ScrollView scroll(View v) {
        ScrollView sv = new ScrollView(v.getContext());
        sv.addView(v);
        return sv;
    }

    private static TextView tool(Context c, String t) {
        TextView v = new TextView(c);
        v.setText(t);
        v.setTextSize(16);
        v.setGravity(Gravity.CENTER);
        v.setTextColor(0xFF1A73E8);
        v.setMinWidth(dp(c, 40));
        v.setMinHeight(dp(c, 40));
        v.setClickable(true);
        return v;
    }

    private static String[] namesOf(List<String> l) {
        return l.toArray(new String[0]);
    }

    private static double parseNum(String s) {
        try {
            return Double.parseDouble(s.trim().replace(",", "."));
        } catch (Exception e) {
            return Double.NaN;
        }
    }

    // ---------------- finding and editing ----------------

    private static boolean contains(Pivot p, int r, int c) {
        return p.lastRect != null && r >= p.lastRect[0] && r <= p.lastRect[2] && c >= p.lastRect[1] && c <= p.lastRect[3];
    }

    /** Pivot at the active cell (or the only pivot of the sheet); asks when several match. */
    static void withPivot(final Host h, final java.util.function.Consumer<Ref> then) {
        final Sheet sh = h.sheet();
        for (Pivot p : sh.pivots) {
            if (contains(p, h.activeRow(), h.activeCol())) {
                then.accept(new Ref(sh, p));
                return;
            }
        }
        if (sh.pivots.isEmpty()) {
            h.toast("This sheet has no pivot table. Use Pivot \u203a New pivot table.");
            return;
        }
        if (sh.pivots.size() == 1) {
            then.accept(new Ref(sh, sh.pivots.get(0)));
            return;
        }
        String[] n = new String[sh.pivots.size()];
        for (int i = 0; i < n.length; i++) n[i] = sh.pivots.get(i).name;
        new AlertDialog.Builder(h.ctx()).setTitle("Which pivot table?").setItems(n, (d, i) -> then.accept(new Ref(sh, sh.pivots.get(i)))).show();
    }

    /** Applies a change to a copy of the pivot, renders it and keeps it only when the table fits. */
    static boolean edit(Host h, Ref ref, Edit e) {
        Pivot trial = ref.p.copy();
        e.apply(trial);
        h.before(false);
        String err = trial.render(h.workbook(), ref.host);
        if (err != null) {
            h.toast(err);
            return false;
        }
        int i = ref.host.pivots.indexOf(ref.p);
        if (i >= 0) ref.host.pivots.set(i, trial);
        else ref.host.pivots.add(trial);
        ref.p = trial;
        h.changed(true);
        return true;
    }

    private static List<Pivot.Field> fieldList(Pivot p, int area) {
        return area == A_FILTERS ? p.filters : area == A_COLS ? p.cols : p.rows;
    }

    /** Puts a source column into an area (a field sits in one of Filters / Columns / Rows only). */
    static void addTo(Workbook wb, Pivot p, int area, int col) {
        if (area == A_VALUES) {
            p.values.add(p.newValue(wb, col, p.numericColumn(wb, col) ? Pivot.SUM : Pivot.COUNT));
            return;
        }
        removeFromFieldAreas(p, col);
        fieldList(p, area).add(p.newField(wb, col));
    }

    private static void removeFromFieldAreas(Pivot p, int col) {
        for (int a = 0; a < 3; a++) {
            List<Pivot.Field> l = fieldList(p, a);
            for (int i = l.size() - 1; i >= 0; i--) if (l.get(i).col == col) l.remove(i);
        }
    }

    private static boolean used(Pivot p, int col) {
        for (int a = 0; a < 3; a++) for (Pivot.Field f : fieldList(p, a)) if (f.col == col) return true;
        for (Pivot.Value v : p.values) if (v.col == col) return true;
        return false;
    }

    private static String uniqueName(Workbook wb) {
        int n = 1;
        while (true) {
            String name = "PivotTable" + n++;
            boolean clash = false;
            for (Sheet s : wb.sheets) for (Pivot p : s.pivots) if (p.name.equalsIgnoreCase(name)) clash = true;
            if (!clash) return name;
        }
    }

    // ================= create from range =================

    public static void create(final Host h) {
        final Context c = h.ctx();
        final Workbook wb = h.workbook();
        final int[] blk = DataDialogs.blockOf(h);
        final LinearLayout box = column(c);
        box.addView(label(c, "Table / range (first row = field names)", true));
        final String[] names = new String[wb.sheets.size()];
        int cur = 0;
        for (int i = 0; i < names.length; i++) {
            names[i] = wb.sheets.get(i).name;
            if (wb.sheets.get(i) == h.sheet()) cur = i;
        }
        final Spinner sheetSp = spinner(c, names);
        sheetSp.setSelection(cur);
        box.addView(sheetSp);
        final EditText range = edit(c, "e.g. A1:E100", DataDialogs.rangeText(blk));
        box.addView(range);
        box.addView(label(c, "Where to put the pivot table", true));
        final RadioGroup where = new RadioGroup(c);
        final RadioButton rbNew = new RadioButton(c), rbHere = new RadioButton(c);
        rbNew.setText("New sheet");
        rbHere.setText("This sheet, at cell:");
        rbNew.setId(View.generateViewId());
        rbHere.setId(View.generateViewId());
        where.addView(rbNew);
        where.addView(rbHere);
        rbNew.setChecked(true);
        box.addView(where);
        final EditText dest = edit(c, "e.g. H1", Sheet.cellRef(blk[0], Math.min(blk[3] + 2, 98)));
        box.addView(dest);
        final AlertDialog d = new AlertDialog.Builder(c).setTitle("Create PivotTable").setView(scroll(box))
                .setNegativeButton("Cancel", null).setPositiveButton("OK", null).create();
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            Sheet srcSheet = wb.sheets.get(sheetSp.getSelectedItemPosition());
            int[] r = DataDialogs.parseRange(range.getText().toString());
            if (r == null || r[2] <= r[0] || r[3] < r[1]) {
                h.toast("Enter a range with a header row and at least one record, e.g. A1:E100");
                return;
            }
            // trim empty rows at the end of the range
            int[] e = srcSheet.effectiveRange(r[0], r[1], r[2], r[3]);
            if (e != null && e[2] >= r[0] && e[2] < r[2]) r[2] = e[2];
            if (r[2] <= r[0]) {
                h.toast("The range has no records below the header row");
                return;
            }
            int destRow = 2, destCol = 0;
            boolean newSheet = rbNew.isChecked();
            if (!newSheet) {
                int[] dd = DataDialogs.parseRange(dest.getText().toString());
                if (dd == null) {
                    h.toast("Enter a cell for the pivot table, e.g. H1");
                    return;
                }
                destRow = dd[0];
                destCol = dd[1];
            }
            Pivot p = new Pivot();
            p.name = uniqueName(wb);
            p.srcSheet = srcSheet.name;
            p.src = r;
            p.destRow = destRow;
            p.destCol = destCol;
            Sheet host = newSheet ? h.newSheet() : h.sheet();
            h.before(false);
            host.pivots.add(p);
            String err = p.render(wb, host);
            if (err != null) {
                host.pivots.remove(p);
                h.toast(err);
                return;
            }
            d.dismiss();
            h.changed(true);
            h.select(p.destRow, p.destCol, p.destRow, p.destCol);
            fieldsPane(h, new Ref(host, p));
        });
    }

    // ================= fields pane =================

    public static void fieldsPane(final Host h) {
        withPivot(h, ref -> fieldsPane(h, ref));
    }

    private static final class Pane {
        final Host h;
        final Ref ref;
        final Context c;
        final LinearLayout root;

        Pane(Host h, Ref ref) {
            this.h = h;
            this.ref = ref;
            this.c = h.ctx();
            this.root = column(c);
        }

        void rebuild() {
            root.removeAllViews();
            final Pivot p = ref.p;
            final Workbook wb = h.workbook();
            Sheet srcSh = p.sourceSheet(wb);
            TextView info = new TextView(c);
            info.setTextSize(12);
            info.setTextColor(0xFF5F6368);
            info.setText(p.name + " \u00b7 source " + p.srcSheet + "!" + DataDialogs.rangeText(p.src) + (srcSh == null ? " (missing)" : "")
                    + " \u00b7 table at " + Sheet.cellRef(p.destRow, p.destCol));
            root.addView(info);
            root.addView(label(c, "Fields \u2013 tick to add", true));
            List<String> names = p.fieldNames(wb);
            for (int i = 0; i < names.size(); i++) {
                final int col = p.src[1] + i;
                CheckBox cb = check(c, names.get(i), used(p, col));
                cb.setOnCheckedChangeListener((b, on) -> {
                    if (!b.isPressed()) return;
                    boolean ok = edit(h, ref, t -> {
                        if (on) addTo(wb, t, t.numericColumn(wb, col) ? A_VALUES : A_ROWS, col);
                        else {
                            removeFromFieldAreas(t, col);
                            for (int k = t.values.size() - 1; k >= 0; k--) if (t.values.get(k).col == col) t.values.remove(k);
                        }
                    });
                    rebuild();
                    if (!ok) return;
                });
                root.addView(cb);
            }
            for (int a = 0; a < 4; a++) areaSection(a);
        }

        private void areaSection(final int area) {
            final Pivot p = ref.p;
            LinearLayout head = new LinearLayout(c);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            TextView t = label(c, AREA_NAMES[area], true);
            head.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            Button add = new Button(c);
            add.setText("+ Add");
            add.setOnClickListener(v -> addMenu(area));
            head.addView(add);
            root.addView(head);
            int n = area == A_VALUES ? p.values.size() : fieldList(p, area).size();
            if (n == 0) {
                TextView none = new TextView(c);
                none.setText("(empty)");
                none.setTextColor(0xFF9AA0A6);
                root.addView(none);
            }
            for (int i = 0; i < n; i++) {
                final int idx = i;
                LinearLayout row = new LinearLayout(c);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                TextView name = new TextView(c);
                name.setText(area == A_VALUES ? p.values.get(i).name : fieldList(p, area).get(i).name);
                name.setTextSize(15);
                name.setTextColor(0xFF202124);
                name.setPadding(dp(c, 8), dp(c, 8), dp(c, 8), dp(c, 8));
                name.setBackgroundColor(0xFFF1F3F4);
                name.setOnClickListener(v -> entryMenu(area, idx));
                row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                TextView up = tool(c, "\u25b2"), down = tool(c, "\u25bc"), del = tool(c, "\u2715");
                up.setOnClickListener(v -> {
                    if (idx > 0) swap(area, idx, idx - 1);
                });
                down.setOnClickListener(v -> swap(area, idx, idx + 1));
                del.setOnClickListener(v -> remove(area, idx));
                row.addView(up);
                row.addView(down);
                row.addView(del);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(c, 2);
                root.addView(row, lp);
            }
        }

        private void swap(final int area, final int i, final int j) {
            edit(h, ref, t -> {
                if (area == A_VALUES) {
                    if (j >= 0 && j < t.values.size()) Collections.swap(t.values, i, j);
                } else {
                    List<Pivot.Field> l = fieldList(t, area);
                    if (j >= 0 && j < l.size()) Collections.swap(l, i, j);
                }
            });
            rebuild();
        }

        private void remove(final int area, final int i) {
            edit(h, ref, t -> {
                if (area == A_VALUES) t.values.remove(i);
                else fieldList(t, area).remove(i);
            });
            rebuild();
        }

        private void addMenu(final int area) {
            final Workbook wb = h.workbook();
            final List<String> names = ref.p.fieldNames(wb);
            new AlertDialog.Builder(c).setTitle("Add to " + AREA_NAMES[area]).setItems(namesOf(names), (d, which) -> {
                final int col = ref.p.src[1] + which;
                edit(h, ref, t -> addTo(wb, t, area, col));
                rebuild();
            }).show();
        }

        private void entryMenu(final int area, final int idx) {
            final List<String> items = new ArrayList<>();
            final List<Integer> moves = new ArrayList<>();
            items.add(area == A_VALUES ? "Value field settings\u2026" : "Field settings\u2026");
            for (int a = 0; a < 4; a++) {
                if (a == area) continue;
                items.add("Move to " + AREA_NAMES[a]);
                moves.add(a);
            }
            items.add("Remove field");
            new AlertDialog.Builder(c).setTitle(area == A_VALUES ? ref.p.values.get(idx).name : fieldList(ref.p, area).get(idx).name)
                    .setItems(namesOf(items), (d, which) -> {
                        if (which == 0) {
                            if (area == A_VALUES) valueSettings(h, ref, idx, this::rebuild);
                            else fieldSettings(h, ref, area, idx, this::rebuild);
                        } else if (which == items.size() - 1) {
                            remove(area, idx);
                        } else {
                            final int to = moves.get(which - 1);
                            final Workbook wb = h.workbook();
                            edit(h, ref, t -> {
                                int col;
                                if (area == A_VALUES) col = t.values.remove(idx).col;
                                else col = fieldList(t, area).remove(idx).col;
                                addTo(wb, t, to, col);
                            });
                            rebuild();
                        }
                    }).show();
        }
    }

    static void fieldsPane(final Host h, final Ref ref) {
        final Pane pane = new Pane(h, ref);
        pane.rebuild();
        new AlertDialog.Builder(h.ctx()).setTitle("PivotTable fields").setView(scroll(pane.root))
                .setNegativeButton("Close", null)
                .setNeutralButton("Options\u2026", (d, w) -> options(h, ref)).show();
    }

    // ================= value field settings =================

    private static final String[] FMT_NAMES = {"Automatic", "Number (2 decimals)", "Whole number", "Currency", "Percentage"};
    private static final String[] FMT_CODES = {"", "NUMBER", "INTEGER", "CURRENCY", "PERCENTAGE"};

    public static void valueSettings(final Host h) {
        withPivot(h, ref -> {
            if (ref.p.values.isEmpty()) {
                h.toast("Add a field to Values first");
                return;
            }
            if (ref.p.values.size() == 1) {
                valueSettings(h, ref, 0, null);
                return;
            }
            String[] n = new String[ref.p.values.size()];
            for (int i = 0; i < n.length; i++) n[i] = ref.p.values.get(i).name;
            new AlertDialog.Builder(h.ctx()).setTitle("Value field").setItems(n, (d, i) -> valueSettings(h, ref, i, null)).show();
        });
    }

    static void valueSettings(final Host h, final Ref ref, final int idx, final Runnable after) {
        final Context c = h.ctx();
        final Workbook wb = h.workbook();
        final Pivot.Value v = ref.p.values.get(idx);
        final String srcName = ref.p.fieldName(wb, v.col);
        final String autoOld = Pivot.FUNC_NAMES[v.func] + " of " + srcName;
        final LinearLayout box = column(c);
        box.addView(label(c, "Source field: " + srcName, false));
        box.addView(label(c, "Custom name", true));
        final EditText name = edit(c, "Name", v.name);
        box.addView(name);
        box.addView(label(c, "Summarize values by", true));
        final Spinner func = spinner(c, Pivot.FUNC_NAMES);
        func.setSelection(v.func);
        box.addView(func);
        box.addView(label(c, "Show values as", true));
        final Spinner show = spinner(c, Pivot.SHOW_AS);
        show.setSelection(v.showAs);
        box.addView(show);
        box.addView(label(c, "Number format", true));
        final Spinner fmt = spinner(c, FMT_NAMES);
        int fi = 0;
        for (int i = 0; i < FMT_CODES.length; i++) if (FMT_CODES[i].equals(v.fmt)) fi = i;
        fmt.setSelection(fi);
        box.addView(fmt);
        new AlertDialog.Builder(c).setTitle("Value field settings").setView(scroll(box)).setNegativeButton("Cancel", null)
                .setPositiveButton("OK", (d, w) -> {
                    final int f = func.getSelectedItemPosition(), sa = show.getSelectedItemPosition(), fm = fmt.getSelectedItemPosition();
                    String nm = name.getText().toString().trim();
                    if (nm.isEmpty() || nm.equals(autoOld) || nm.equals(v.name) && v.name.equals(autoOld)) nm = Pivot.FUNC_NAMES[f] + " of " + srcName;
                    final String fn = nm;
                    edit(h, ref, t -> {
                        Pivot.Value x = t.values.get(idx);
                        x.func = f;
                        x.showAs = sa;
                        x.fmt = FMT_CODES[fm];
                        x.name = fn;
                    });
                    if (after != null) after.run();
                }).show();
    }

    // ================= field settings (sort, grouping, subtotals, items) =================

    public static void groupDialog(final Host h) {
        withPivot(h, ref -> {
            final List<int[]> choices = new ArrayList<>();
            List<String> names = new ArrayList<>();
            for (int a = A_FILTERS; a <= A_ROWS; a++) {
                List<Pivot.Field> l = fieldList(ref.p, a);
                for (int i = 0; i < l.size(); i++) {
                    choices.add(new int[]{a, i});
                    names.add(l.get(i).name + "  (" + AREA_NAMES[a] + ")");
                }
            }
            if (choices.isEmpty()) {
                h.toast("Add a field to Rows, Columns or Filters first");
                return;
            }
            new AlertDialog.Builder(h.ctx()).setTitle("Group which field?").setItems(namesOf(names),
                    (d, i) -> fieldSettings(h, ref, choices.get(i)[0], choices.get(i)[1], null)).show();
        });
    }

    static void fieldSettings(final Host h, final Ref ref, final int area, final int idx, final Runnable after) {
        final Context c = h.ctx();
        final Workbook wb = h.workbook();
        final Pivot p = ref.p;
        final Pivot.Field f = fieldList(p, area).get(idx);
        final boolean isDate = p.dateColumn(wb, f.col);
        final boolean isNum = !isDate && p.numericColumn(wb, f.col);
        final LinearLayout box = column(c);
        box.addView(label(c, "Source field: " + p.fieldName(wb, f.col), false));
        box.addView(label(c, "Custom name", true));
        final EditText name = edit(c, "Name", f.name);
        box.addView(name);
        final Spinner order;
        final CheckBox sub;
        if (area != A_FILTERS) {
            box.addView(label(c, "Sort", true));
            order = spinner(c, new String[]{"A to Z (smallest first)", "Z to A (largest first)", "By values: largest first", "By values: smallest first"});
            order.setSelection(f.order);
            box.addView(order);
            sub = check(c, "Show subtotals for this field", f.subtotal);
            box.addView(sub);
        } else {
            order = null;
            sub = null;
        }
        // grouping
        final int[] gvals;
        final Spinner group;
        final EditText gs, ge, gb;
        final CheckBox gauto;
        if (isDate || isNum) {
            box.addView(label(c, "Grouping", true));
            String[] gnames = isDate ? new String[]{"No grouping", "Years", "Quarters", "Months", "Days"} : new String[]{"No grouping", "Number ranges"};
            gvals = isDate ? new int[]{Pivot.G_NONE, Pivot.G_YEAR, Pivot.G_QUARTER, Pivot.G_MONTH, Pivot.G_DAY}
                    : new int[]{Pivot.G_NONE, Pivot.G_NUMBER};
            group = spinner(c, gnames);
            int sel = 0;
            for (int i = 0; i < gvals.length; i++) if (gvals[i] == f.group) sel = i;
            group.setSelection(sel);
            box.addView(group);
            double[] nr = p.numberRange(wb, f.col);
            gauto = check(c, "Start and end automatically from the data", f.autoRange);
            gs = edit(c, "Starting at", nr == null ? "0" : Pivot.fmtPlain(f.autoRange ? nr[0] : f.gStart));
            ge = edit(c, "Ending at", nr == null ? "100" : Pivot.fmtPlain(f.autoRange ? nr[1] : f.gEnd));
            gb = edit(c, "By", Pivot.fmtPlain(f.gStep));
            gs.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
            ge.setInputType(gs.getInputType());
            gb.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            final LinearLayout numBox = new LinearLayout(c);
            numBox.setOrientation(LinearLayout.VERTICAL);
            numBox.addView(gauto);
            numBox.addView(gs);
            numBox.addView(ge);
            numBox.addView(gb);
            box.addView(numBox);
            gauto.setOnCheckedChangeListener((b, on) -> {
                gs.setEnabled(!on);
                ge.setEnabled(!on);
            });
            gs.setEnabled(!f.autoRange);
            ge.setEnabled(!f.autoRange);
            numBox.setVisibility(f.group == Pivot.G_NUMBER ? View.VISIBLE : View.GONE);
            group.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                    numBox.setVisibility(gvals[position] == Pivot.G_NUMBER ? View.VISIBLE : View.GONE);
                }

                @Override
                public void onNothingSelected(AdapterView<?> parent) {
                }
            });
        } else {
            gvals = null;
            group = null;
            gs = ge = gb = null;
            gauto = null;
        }
        // items
        final Set<String> hid = new LinkedHashSet<>(f.hidden);
        final Button items = new Button(c);
        items.setText(itemsLabel(hid));
        items.setOnClickListener(v -> {
            Pivot.Field tmp = f.copy();
            if (group != null) tmp.group = gvals[group.getSelectedItemPosition()];
            if (tmp.group != f.group) hid.clear();
            if (tmp.group == Pivot.G_NUMBER && gauto != null) {
                // preview with the ranges currently typed
                tmp.autoRange = gauto.isChecked();
                tmp.gStep = Math.max(parseNum(gb.getText().toString()), 0.0000001);
                if (!tmp.autoRange) {
                    tmp.gStart = parseNum(gs.getText().toString());
                    tmp.gEnd = parseNum(ge.getText().toString());
                    if (Double.isNaN(tmp.gStart)) tmp.gStart = 0;
                    if (Double.isNaN(tmp.gEnd)) tmp.gEnd = tmp.gStart;
                }
            }
            itemPicker(c, "Items of " + name.getText(), p.itemLabels(wb, tmp), hid, () -> items.setText(itemsLabel(hid)));
        });
        box.addView(label(c, "Items shown", true));
        box.addView(items);
        new AlertDialog.Builder(c).setTitle(area == A_FILTERS ? "Filter field settings" : "Field settings").setView(scroll(box))
                .setNegativeButton("Cancel", null).setPositiveButton("OK", (d, w) -> {
                    final String nm = name.getText().toString().trim().isEmpty() ? f.name : name.getText().toString().trim();
                    final int gnew = group == null ? Pivot.G_NONE : gvals[group.getSelectedItemPosition()];
                    final boolean regroup = gnew != f.group;
                    final double step = gb == null ? f.gStep : parseNum(gb.getText().toString());
                    if (gnew == Pivot.G_NUMBER && !(step > 0)) {
                        h.toast("\"By\" must be a number greater than 0");
                        return;
                    }
                    final boolean auto = gauto == null || gauto.isChecked();
                    final double st = gs == null ? 0 : parseNum(gs.getText().toString());
                    final double en = ge == null ? 0 : parseNum(ge.getText().toString());
                    if (gnew == Pivot.G_NUMBER && !auto && (Double.isNaN(st) || Double.isNaN(en) || en < st)) {
                        h.toast("Enter a valid Starting at / Ending at");
                        return;
                    }
                    edit(h, ref, t -> {
                        Pivot.Field x = fieldList(t, area).get(idx);
                        x.name = nm;
                        x.group = gnew;
                        if (gnew == Pivot.G_NUMBER) {
                            x.gStep = step;
                            x.autoRange = auto;
                            if (!auto) {
                                x.gStart = st;
                                x.gEnd = en;
                            }
                        }
                        x.hidden = regroup ? new LinkedHashSet<String>() : new LinkedHashSet<>(hid);
                        if (order != null) x.order = order.getSelectedItemPosition();
                        if (sub != null) x.subtotal = sub.isChecked();
                    });
                    if (after != null) after.run();
                }).show();
    }

    private static String itemsLabel(Set<String> hidden) {
        return hidden.isEmpty() ? "All items\u2026" : hidden.size() + " item(s) hidden\u2026";
    }

    /** Checklist of items (a big list stays fast); unticked items go into hidden (lower-case ids). */
    static void itemPicker(final Context c, String title, final List<String> all, final Set<String> hidden, final Runnable done) {
        final Set<String> hid = new LinkedHashSet<>(hidden);
        final LinearLayout box = column(c);
        final EditText search = edit(c, "Search", "");
        box.addView(search);
        LinearLayout bar = new LinearLayout(c);
        Button selAll = new Button(c), clear = new Button(c);
        selAll.setText("Select all");
        clear.setText("Clear all");
        bar.addView(selAll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        bar.addView(clear, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        box.addView(bar);
        final List<String> shown = new ArrayList<>(all);
        final ListView lv = new ListView(c);
        lv.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);
        final ArrayAdapter<String> ad = new ArrayAdapter<>(c, android.R.layout.simple_list_item_multiple_choice, shown);
        lv.setAdapter(ad);
        box.addView(lv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 320)));
        final Runnable sync = () -> {
            for (int i = 0; i < shown.size(); i++) lv.setItemChecked(i, !hid.contains(shown.get(i).toLowerCase(Locale.ROOT)));
        };
        sync.run();
        lv.setOnItemClickListener((parent, view, pos, id) -> {
            String k = shown.get(pos).toLowerCase(Locale.ROOT);
            if (lv.isItemChecked(pos)) hid.remove(k);
            else hid.add(k);
        });
        selAll.setOnClickListener(v -> {
            hid.clear();
            sync.run();
        });
        clear.setOnClickListener(v -> {
            for (String s : all) hid.add(s.toLowerCase(Locale.ROOT));
            sync.run();
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int n) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int n) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                String q = e.toString().trim().toLowerCase(Locale.ROOT);
                shown.clear();
                for (String s : all) if (q.isEmpty() || s.toLowerCase(Locale.ROOT).contains(q)) shown.add(s);
                ad.notifyDataSetChanged();
                sync.run();
            }
        });
        new AlertDialog.Builder(c).setTitle(title).setView(box).setNegativeButton("Cancel", null).setPositiveButton("OK", (d, w) -> {
            hidden.clear();
            hidden.addAll(hid);
            if (done != null) done.run();
        }).show();
    }

    // ================= slicers and timeline =================

    public static void slicers(final Host h) {
        withPivot(h, ref -> slicersDialog(h, ref));
    }

    private static void slicersDialog(final Host h, final Ref ref) {
        final Context c = h.ctx();
        final Workbook wb = h.workbook();
        final LinearLayout box = column(c);
        final AlertDialog[] dlg = new AlertDialog[1];
        final Runnable[] rebuild = new Runnable[1];
        rebuild[0] = () -> {
            box.removeAllViews();
            final Pivot p = ref.p;
            box.addView(label(c, "Slicers", true));
            if (p.slicers.isEmpty()) box.addView(label(c, "(none) \u2013 a slicer picks which items of a field feed the table", false));
            for (int i = 0; i < p.slicers.size(); i++) {
                final int idx = i;
                final Pivot.Slicer s = p.slicers.get(i);
                LinearLayout row = new LinearLayout(c);
                row.setGravity(Gravity.CENTER_VERTICAL);
                TextView t = new TextView(c);
                t.setText(s.name + (s.hidden.isEmpty() ? "  \u2013 all items" : "  \u2013 " + s.hidden.size() + " hidden"));
                t.setTextSize(15);
                t.setPadding(dp(c, 8), dp(c, 8), dp(c, 8), dp(c, 8));
                t.setBackgroundColor(0xFFF1F3F4);
                t.setOnClickListener(v -> {
                    Pivot.Field tmp = new Pivot.Field();
                    tmp.col = s.col;
                    final Set<String> hid = new LinkedHashSet<>(s.hidden);
                    itemPicker(c, s.name, p.itemLabels(wb, tmp), hid, () -> {
                        edit(h, ref, q -> q.slicers.get(idx).hidden = new LinkedHashSet<>(hid));
                        rebuild[0].run();
                    });
                });
                row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                TextView del = tool(c, "\u2715");
                del.setOnClickListener(v -> {
                    edit(h, ref, q -> q.slicers.remove(idx));
                    rebuild[0].run();
                });
                row.addView(del);
                box.addView(row);
            }
            Button add = new Button(c);
            add.setText("+ Insert slicer\u2026");
            add.setOnClickListener(v -> {
                final List<String> names = ref.p.fieldNames(wb);
                new AlertDialog.Builder(c).setTitle("Slicer for which field?").setItems(namesOf(names), (d, which) -> {
                    final int col = ref.p.src[1] + which;
                    edit(h, ref, q -> {
                        Pivot.Slicer s = new Pivot.Slicer();
                        s.col = col;
                        s.name = q.fieldName(wb, col);
                        q.slicers.add(s);
                    });
                    rebuild[0].run();
                }).show();
            });
            box.addView(add);
            box.addView(label(c, "Timelines", true));
            if (p.timelines.isEmpty()) box.addView(label(c, "(none) \u2013 a timeline limits a date field to a period", false));
            for (int i = 0; i < p.timelines.size(); i++) {
                final int idx = i;
                final Pivot.Timeline tl = p.timelines.get(i);
                LinearLayout row = new LinearLayout(c);
                row.setGravity(Gravity.CENTER_VERTICAL);
                String per = Double.isNaN(tl.from) && Double.isNaN(tl.to) ? "all dates"
                        : (Double.isNaN(tl.from) ? "start" : Pivot.dateText(tl.from)) + " \u2192 " + (Double.isNaN(tl.to) ? "end" : Pivot.dateText(tl.to));
                TextView t = new TextView(c);
                t.setText(tl.name + "  \u2013 " + per);
                t.setTextSize(15);
                t.setPadding(dp(c, 8), dp(c, 8), dp(c, 8), dp(c, 8));
                t.setBackgroundColor(0xFFF1F3F4);
                t.setOnClickListener(v -> timelineEditor(h, ref, idx, rebuild[0]));
                row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                TextView del = tool(c, "\u2715");
                del.setOnClickListener(v -> {
                    edit(h, ref, q -> q.timelines.remove(idx));
                    rebuild[0].run();
                });
                row.addView(del);
                box.addView(row);
            }
            Button addT = new Button(c);
            addT.setText("+ Insert timeline\u2026");
            addT.setOnClickListener(v -> {
                final List<Integer> cols = new ArrayList<>();
                final List<String> names = new ArrayList<>();
                List<String> all = ref.p.fieldNames(wb);
                for (int k = 0; k < all.size(); k++) {
                    if (ref.p.dateColumn(wb, ref.p.src[1] + k)) {
                        cols.add(ref.p.src[1] + k);
                        names.add(all.get(k));
                    }
                }
                if (cols.isEmpty()) {
                    h.toast("The source has no date column (format the dates as Date)");
                    return;
                }
                new AlertDialog.Builder(c).setTitle("Timeline for which date field?").setItems(namesOf(names), (d, which) -> {
                    final int col = cols.get(which);
                    edit(h, ref, q -> {
                        Pivot.Timeline tl = new Pivot.Timeline();
                        tl.col = col;
                        tl.name = q.fieldName(wb, col);
                        q.timelines.add(tl);
                    });
                    rebuild[0].run();
                    timelineEditor(h, ref, ref.p.timelines.size() - 1, rebuild[0]);
                }).show();
            });
            box.addView(addT);
        };
        rebuild[0].run();
        dlg[0] = new AlertDialog.Builder(c).setTitle("Slicers & timeline").setView(scroll(box)).setPositiveButton("Close", null).show();
    }

    private static void timelineEditor(final Host h, final Ref ref, final int idx, final Runnable after) {
        final Context c = h.ctx();
        final Pivot.Timeline tl = ref.p.timelines.get(idx);
        final LinearLayout box = column(c);
        box.addView(label(c, "Show records dated from (yyyy-mm-dd, empty = no start)", false));
        final EditText from = edit(c, "2025-01-01", Pivot.dateText(tl.from));
        box.addView(from);
        box.addView(label(c, "up to and including", false));
        final EditText to = edit(c, "2025-12-31", Pivot.dateText(tl.to));
        box.addView(to);
        new AlertDialog.Builder(c).setTitle("Timeline \u2013 " + tl.name).setView(scroll(box)).setNegativeButton("Cancel", null)
                .setNeutralButton("Clear", (d, w) -> {
                    edit(h, ref, q -> {
                        q.timelines.get(idx).from = Double.NaN;
                        q.timelines.get(idx).to = Double.NaN;
                    });
                    if (after != null) after.run();
                }).setPositiveButton("OK", (d, w) -> {
                    Double a = Pivot.parseDateInput(from.getText().toString()), b = Pivot.parseDateInput(to.getText().toString());
                    if (a == null || b == null) {
                        h.toast("Enter dates like 2025-03-31");
                        return;
                    }
                    if (!a.isNaN() && !b.isNaN() && b < a) {
                        h.toast("The end date is before the start date");
                        return;
                    }
                    final double fa = a, fb = b;
                    edit(h, ref, q -> {
                        q.timelines.get(idx).from = fa;
                        q.timelines.get(idx).to = fb;
                    });
                    if (after != null) after.run();
                }).show();
    }

    // ================= PivotChart =================

    public static void chart(final Host h) {
        withPivot(h, ref -> {
            final Context c = h.ctx();
            final Pivot.Grid g = ref.p.build(h.workbook());
            if (g.error != null) {
                h.toast(g.error);
                return;
            }
            if (g.chartData.isEmpty() || g.chartCategories.isEmpty()) {
                h.toast("Add a field to Values and a field to Rows to chart");
                return;
            }
            final LinearLayout box = new LinearLayout(c);
            box.setOrientation(LinearLayout.VERTICAL);
            final Spinner type = spinner(c, PivotChartView.TYPE_NAMES);
            box.addView(type, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            final PivotChartView view = new PivotChartView(c);
            view.setData("PivotChart \u2013 " + ref.p.name, g.chartCategories, g.chartSeries, g.chartData);
            box.addView(view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 360)));
            type.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(AdapterView<?> parent, View v, int position, long id) {
                    view.setType(position);
                }

                @Override
                public void onNothingSelected(AdapterView<?> parent) {
                }
            });
            new AlertDialog.Builder(c).setTitle("PivotChart").setView(box).setPositiveButton("Close", null)
                    .setNeutralButton("Insert on sheet", (d, w) -> insertChartOnSheet(h, ref, type.getSelectedItemPosition())).show();
        });
    }

    /** Puts a chart object next to the pivot table; it is saved with the workbook and follows the table. */
    static void insertChartOnSheet(final Host h, final Ref ref, final int type) {
        h.before(false);
        FloatObj o = ref.p.ensureChart(h.workbook(), ref.host);
        o.ctype = type;
        h.changed(true);
        h.toast("Chart added next to the table. Tap it to select, then drag to move or drag the corner to resize. Long-press for options.");
    }

    public static void insertChart(final Host h) {
        withPivot(h, ref -> {
            if (ref.p.values.isEmpty() || (ref.p.rows.isEmpty() && ref.p.cols.isEmpty())) {
                h.toast("Add a field to Values and a field to Rows first");
                return;
            }
            insertChartOnSheet(h, ref, PivotChartView.COLUMN);
        });
    }

    private static Pivot pivotNamed(Sheet host, String name) {
        for (Pivot p : host.pivots) if (p.name.equals(name)) return p;
        return null;
    }

    /** A slicer item, timeline period or clear button on the sheet was tapped. */
    public static void floatEdit(final Host h, final FloatObj o, final int action, final int index, final double a, final double b) {
        Pivot p = pivotNamed(h.sheet(), o.pivot);
        if (p == null) return;
        final Ref ref = new Ref(h.sheet(), p);
        final int col = o.srcCol;
        final String label = index >= 0 && index < o.items.size() ? o.items.get(index).toLowerCase(Locale.ROOT) : "";
        edit(h, ref, t -> {
            if (o.kind == FloatObj.SLICER) {
                Pivot.Slicer s = t.slicerFor(col);
                if (s == null) return;
                if (action == FloatLayer.A_CLEAR) s.hidden.clear();
                else if (action == FloatLayer.A_TOGGLE && !s.hidden.remove(label)) s.hidden.add(label);
            } else if (o.kind == FloatObj.TIMELINE) {
                Pivot.Timeline tl = t.timelineFor(col);
                if (tl == null) return;
                if (action == FloatLayer.A_CLEAR) {
                    tl.from = Double.NaN;
                    tl.to = Double.NaN;
                } else if (action == FloatLayer.A_RANGE) {
                    tl.from = a;
                    tl.to = b;
                }
            }
        });
    }

    /** Long-press menu of a chart / slicer / timeline on the sheet. */
    public static void floatMenu(final Host h, final FloatObj o) {
        final Context c = h.ctx();
        final List<String> items = new ArrayList<>();
        if (o.kind == FloatObj.CHART) items.add("Chart type\u2026");
        else items.add("Clear filter");
        items.add(o.kind == FloatObj.CHART ? "Delete chart" : o.kind == FloatObj.SLICER ? "Delete slicer" : "Delete timeline");
        new AlertDialog.Builder(c).setTitle(o.name).setItems(namesOf(items), (d, which) -> {
            if (which == 0) {
                if (o.kind == FloatObj.CHART) {
                    new AlertDialog.Builder(c).setTitle("Chart type").setItems(PivotChartView.TYPE_NAMES, (d2, t) -> {
                        h.before(false);
                        o.ctype = t;
                        h.changed(false);
                    }).show();
                } else {
                    floatEdit(h, o, FloatLayer.A_CLEAR, 0, 0, 0);
                }
            } else if (o.kind == FloatObj.CHART) {
                h.before(false);
                h.sheet().floats.remove(o);
                h.changed(false);
            } else {
                Pivot p = pivotNamed(h.sheet(), o.pivot);
                if (p == null) {
                    h.before(false);
                    h.sheet().floats.remove(o);
                    h.changed(false);
                    return;
                }
                final int col = o.srcCol;
                final boolean slicer = o.kind == FloatObj.SLICER;
                edit(h, new Ref(h.sheet(), p), t -> {
                    List<?> l = slicer ? t.slicers : t.timelines;
                    for (int i = l.size() - 1; i >= 0; i--) {
                        int cc = slicer ? t.slicers.get(i).col : t.timelines.get(i).col;
                        if (cc == col) {
                            if (slicer) t.slicers.remove(i);
                            else t.timelines.remove(i);
                        }
                    }
                });
            }
        }).show();
    }

    // ================= refresh / change data source / options =================

    /** Re-reads the source data of one pivot. */
    public static void refresh(final Host h) {
        withPivot(h, ref -> {
            if (edit(h, ref, t -> {
            })) h.toast(ref.p.name + " refreshed");
        });
    }

    /** Re-reads the source data of every pivot table of the workbook. */
    public static void refreshAll(final Host h) {
        Workbook wb = h.workbook();
        int n = 0;
        for (Sheet s : wb.sheets) n += s.pivots.size();
        if (n == 0) {
            h.toast("No pivot tables in this workbook");
            return;
        }
        h.before(true);
        String firstErr = null;
        int done = 0;
        for (Sheet s : wb.sheets) {
            for (int i = 0; i < s.pivots.size(); i++) {
                String err = s.pivots.get(i).render(wb, s);
                if (err != null) {
                    if (firstErr == null) firstErr = s.pivots.get(i).name + ": " + err;
                } else {
                    done++;
                }
            }
        }
        h.changed(true);
        h.toast(firstErr == null ? done + " pivot table(s) refreshed" : firstErr);
    }

    public static void changeSource(final Host h) {
        withPivot(h, ref -> changeSource(h, ref));
    }

    private static void changeSource(final Host h, final Ref ref) {
        final Context c = h.ctx();
        final Workbook wb = h.workbook();
        final LinearLayout box = column(c);
        box.addView(label(c, "Table / range (first row = field names)", true));
        final String[] names = new String[wb.sheets.size()];
        int cur = 0;
        for (int i = 0; i < names.length; i++) {
            names[i] = wb.sheets.get(i).name;
            if (names[i].equalsIgnoreCase(ref.p.srcSheet)) cur = i;
        }
        final Spinner sheetSp = spinner(c, names);
        sheetSp.setSelection(cur);
        box.addView(sheetSp);
        final EditText range = edit(c, "e.g. A1:E100", DataDialogs.rangeText(ref.p.src));
        box.addView(range);
        box.addView(label(c, "Fields are matched by their header name; fields that no longer exist are removed.", false));
        final AlertDialog d = new AlertDialog.Builder(c).setTitle("Change data source").setView(scroll(box))
                .setNegativeButton("Cancel", null).setPositiveButton("OK", null).create();
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int[] r = DataDialogs.parseRange(range.getText().toString());
            if (r == null || r[2] <= r[0]) {
                h.toast("Enter a range with a header row and at least one record");
                return;
            }
            final Sheet ns = wb.sheets.get(sheetSp.getSelectedItemPosition());
            final int[] nr = r;
            final Pivot old = ref.p;
            boolean ok = edit(h, ref, t -> {
                // map every field to the new range by its source header name
                List<String> oldNames = new ArrayList<>();
                for (int col = old.src[1]; col <= old.src[3]; col++) oldNames.add(old.fieldName(wb, col));
                t.srcSheet = ns.name;
                t.src = nr;
                List<String> newNames = t.fieldNames(wb);
                for (int a = 0; a < 3; a++) {
                    List<Pivot.Field> l = fieldList(t, a);
                    for (int i = l.size() - 1; i >= 0; i--) {
                        int nc = remap(oldNames, newNames, old.src[1], nr[1], l.get(i).col);
                        if (nc < 0) l.remove(i);
                        else l.get(i).col = nc;
                    }
                }
                for (int i = t.values.size() - 1; i >= 0; i--) {
                    int nc = remap(oldNames, newNames, old.src[1], nr[1], t.values.get(i).col);
                    if (nc < 0) t.values.remove(i);
                    else t.values.get(i).col = nc;
                }
                for (int i = t.slicers.size() - 1; i >= 0; i--) {
                    int nc = remap(oldNames, newNames, old.src[1], nr[1], t.slicers.get(i).col);
                    if (nc < 0) t.slicers.remove(i);
                    else t.slicers.get(i).col = nc;
                }
                for (int i = t.timelines.size() - 1; i >= 0; i--) {
                    int nc = remap(oldNames, newNames, old.src[1], nr[1], t.timelines.get(i).col);
                    if (nc < 0) t.timelines.remove(i);
                    else t.timelines.get(i).col = nc;
                }
            });
            if (ok) {
                d.dismiss();
                h.toast("Data source changed to " + ns.name + "!" + DataDialogs.rangeText(nr));
            }
        });
    }

    private static int remap(List<String> oldNames, List<String> newNames, int oldFirst, int newFirst, int oldCol) {
        int i = oldCol - oldFirst;
        if (i < 0 || i >= oldNames.size()) return -1;
        String n = oldNames.get(i);
        for (int k = 0; k < newNames.size(); k++) if (newNames.get(k).equalsIgnoreCase(n)) return newFirst + k;
        return -1;
    }

    public static void options(final Host h) {
        withPivot(h, ref -> options(h, ref));
    }

    static void options(final Host h, final Ref ref) {
        final Context c = h.ctx();
        final Pivot p = ref.p;
        final LinearLayout box = column(c);
        box.addView(label(c, "PivotTable name", true));
        final EditText name = edit(c, "Name", p.name);
        box.addView(name);
        box.addView(label(c, "Top-left cell of the table (this sheet)", true));
        final EditText loc = edit(c, "e.g. H3", Sheet.cellRef(p.destRow, p.destCol));
        box.addView(loc);
        final CheckBox gr = check(c, "Grand total row (at the bottom)", p.grandRows);
        final CheckBox gc = check(c, "Grand total column (at the right)", p.grandCols);
        final CheckBox st = check(c, "Show subtotals", p.subtotals);
        box.addView(gr);
        box.addView(gc);
        box.addView(st);
        final AlertDialog d = new AlertDialog.Builder(c).setTitle("PivotTable options").setView(scroll(box))
                .setNegativeButton("Cancel", null).setPositiveButton("OK", null)
                .setNeutralButton("Delete table", (dd, w) -> new AlertDialog.Builder(c).setTitle("Delete " + p.name + "?")
                        .setMessage("The table's cells are removed from the sheet. Your source data is not changed.")
                        .setNegativeButton("Cancel", null).setPositiveButton("Delete", (x, y) -> {
                            h.before(false);
                            ref.p.clear(ref.host);
                            ref.host.pivots.remove(ref.p);
                            for (int k = ref.host.floats.size() - 1; k >= 0; k--) if (ref.host.floats.get(k).pivot.equals(ref.p.name)) ref.host.floats.remove(k);
                            h.changed(true);
                            h.toast("Pivot table deleted");
                        }).show()).create();
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String nm = name.getText().toString().trim();
            if (nm.isEmpty()) {
                h.toast("Enter a name");
                return;
            }
            for (Sheet s : h.workbook().sheets) {
                for (Pivot o : s.pivots) {
                    if (o != ref.p && o.name.equalsIgnoreCase(nm)) {
                        h.toast("Another pivot table already uses that name");
                        return;
                    }
                }
            }
            int[] dd = DataDialogs.parseRange(loc.getText().toString());
            if (dd == null) {
                h.toast("Enter a cell like H3");
                return;
            }
            final String fnm = nm;
            final String oldName = ref.p.name;
            for (FloatObj f : ref.host.floats) if (f.pivot.equals(oldName)) f.pivot = fnm;
            boolean okEdit = edit(h, ref, t -> {
                t.name = fnm;
                t.destRow = dd[0];
                t.destCol = dd[1];
                t.grandRows = gr.isChecked();
                t.grandCols = gc.isChecked();
                t.subtotals = st.isChecked();
            });
            if (!okEdit) for (FloatObj f : ref.host.floats) if (f.pivot.equals(fnm)) f.pivot = oldName;
            if (okEdit) {
                d.dismiss();
                h.select(ref.p.destRow, ref.p.destCol, ref.p.destRow, ref.p.destCol);
            }
        });
    }
}
