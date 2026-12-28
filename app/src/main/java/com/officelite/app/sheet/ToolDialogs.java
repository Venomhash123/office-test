package com.officelite.app.sheet;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import com.officelite.app.core.Cell;
import com.officelite.app.core.CellLink;
import com.officelite.app.core.Consolidate;
import com.officelite.app.core.FlashFill;
import com.officelite.app.core.FloatObj;
import com.officelite.app.core.GoalSeek;
import com.officelite.app.core.RefText;
import com.officelite.app.core.Scenario;
import com.officelite.app.core.Sheet;
import com.officelite.app.core.SheetProtection;
import com.officelite.app.core.Workbook;

import java.util.ArrayList;
import java.util.List;

/** Flash Fill, Goal Seek, Consolidate, Scenario manager, hyperlinks and shapes / text boxes. */
final class ToolDialogs {
    private ToolDialogs() {
    }

    interface Host extends DataDialogs.Host {
        /** Selects a cell, switching to its sheet first. */
        void goTo(Sheet s, int r, int c);

        /** Adds a new sheet (already filled) to the workbook and shows it. */
        void addSheet(Sheet s);
    }

    // ---------------- small view helpers ----------------

    private static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    private static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(c, 20), dp(c, 8), dp(c, 20), dp(c, 4));
        return l;
    }

    private static EditText field(Context c, LinearLayout parent, String label, String text, boolean multiline) {
        TextView t = new TextView(c);
        t.setText(label);
        t.setTextColor(0xFF5F6368);
        t.setTextSize(13);
        t.setPadding(0, dp(c, 10), 0, 0);
        parent.addView(t);
        EditText e = new EditText(c);
        e.setText(text);
        e.setSingleLine(!multiline);
        if (multiline) {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            e.setMinLines(3);
            e.setGravity(android.view.Gravity.TOP);
        }
        parent.addView(e, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return e;
    }

    private static View scroll(Context c, View inner) {
        ScrollView sv = new ScrollView(c);
        sv.addView(inner);
        return sv;
    }

    static String ref(Sheet s, int[] r) {
        String a = Sheet.cellRef(r[0], r[1]);
        return r[0] == r[2] && r[1] == r[3] ? a : a + ":" + Sheet.cellRef(r[2], r[3]);
    }

    private static boolean blocked(Host h, int action, String what) {
        Sheet s = h.sheet();
        if (s.protection != null && !s.protection.allows(action)) {
            h.toast("The sheet is protected: " + what + " is not allowed. Use Review > Unprotect sheet.");
            return true;
        }
        return false;
    }

    private static boolean cellsLocked(Host h, int r0, int c0, int r1, int c1) {
        Sheet s = h.sheet();
        if (s.protection != null && !s.canEditRange(r0, c0, r1, c1)) {
            h.toast("The sheet is protected: locked cells cannot be changed.");
            return true;
        }
        return false;
    }

    // ================= Flash Fill =================

    static void flashFill(Host h) {
        Sheet s = h.sheet();
        int col = h.activeCol(), row = h.activeRow();
        List<int[]> sel = h.selection();
        int r0, r1;
        if (!sel.isEmpty() && sel.get(0)[0] != sel.get(0)[2]) {
            r0 = sel.get(0)[0];
            r1 = sel.get(0)[2];
            col = sel.get(0)[1];
        } else {
            int nin = Math.min(col, 4);
            if (nin == 0) {
                h.toast("Flash Fill needs data in the column(s) to the left.");
                return;
            }
            r0 = row;
            r1 = row;
            while (r0 > 0 && hasLeft(s, r0 - 1, col, nin) && row - r0 < 100000) r0--;
            while (r1 < s.rowCount - 1 && hasLeft(s, r1 + 1, col, nin) && r1 - row < 100000) r1++;
        }
        if (cellsLocked(h, r0, col, r1, col)) return;
        h.before(false);
        FlashFill.Result res = FlashFill.run(s, r0, r1, col);
        h.changed(false);
        if (res.filled > 0) h.toast("Flash Fill filled " + res.filled + " cell(s) from " + res.examples + " example(s).");
        else h.toast(res.message == null ? "Nothing was filled." : res.message);
    }

    private static boolean hasLeft(Sheet s, int r, int col, int nin) {
        for (int k = 1; k <= nin; k++) {
            Cell c = s.getIfPresent(r, col - k);
            if (c != null && !c.isEmpty()) return true;
        }
        return false;
    }

    // ================= Goal Seek =================

    static void goalSeek(final Host h) {
        final Context c = h.ctx();
        final Sheet s = h.sheet();
        LinearLayout col = column(c);
        final EditText setCell = field(c, col, "Set cell (a formula)", Sheet.cellRef(h.activeRow(), h.activeCol()), false);
        final EditText to = field(c, col, "To value", "0", false);
        to.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        final EditText by = field(c, col, "By changing cell (a number)", "", false);
        new AlertDialog.Builder(c).setTitle("Goal Seek").setView(scroll(c, col))
                .setPositiveButton("Solve", (d, w) -> {
                    int[] a = RefText.cell(setCell.getText().toString()), b = RefText.cell(by.getText().toString());
                    double goal;
                    try {
                        goal = Double.parseDouble(to.getText().toString().trim());
                    } catch (NumberFormatException e) {
                        h.toast("Enter a number for \"To value\".");
                        return;
                    }
                    if (a == null || b == null) {
                        h.toast("Enter two cell addresses, like B7 and B2.");
                        return;
                    }
                    if (cellsLocked(h, b[0], b[1], b[0], b[1])) return;
                    runGoalSeek(h, s, a, b, goal);
                })
                .setNegativeButton("Cancel", null).show();
    }

    private static void runGoalSeek(final Host h, final Sheet s, final int[] a, final int[] b, double goal) {
        Cell in = s.getIfPresent(b[0], b[1]);
        final String old = in == null ? "" : in.rawContent;
        h.before(false);
        final GoalSeek.Result res = GoalSeek.run(h.workbook(), s, a[0], a[1], goal, b[0], b[1]);
        if (res.aborted) {
            GoalSeek.restore(h.workbook(), s, b[0], b[1], old);
            h.changed(false);
            h.toast(res.message);
            return;
        }
        h.changed(false);
        String msg = res.found
                ? "Found a solution.\n" + Sheet.cellRef(b[0], b[1]) + " = " + GoalSeek.fmt(res.value) + "\n" + Sheet.cellRef(a[0], a[1]) + " = " + GoalSeek.fmt(res.reached)
                : res.message;
        new AlertDialog.Builder(h.ctx()).setTitle("Goal Seek").setMessage(msg)
                .setPositiveButton("Keep", null)
                .setNegativeButton("Undo", (d, w) -> {
                    GoalSeek.restore(h.workbook(), s, b[0], b[1], old);
                    h.changed(false);
                }).show();
    }

    // ================= Consolidate =================

    static void consolidate(final Host h) {
        final Context c = h.ctx();
        final Sheet s = h.sheet();
        LinearLayout col = column(c);
        TextView t = new TextView(c);
        t.setText("Function");
        t.setTextColor(0xFF5F6368);
        col.addView(t);
        final Spinner fn = new Spinner(c);
        fn.setAdapter(new ArrayAdapter<>(c, android.R.layout.simple_spinner_dropdown_item, Consolidate.FUNCTIONS));
        col.addView(fn);
        List<int[]> sel = h.selection();
        String first = sel.isEmpty() ? "" : RefText.name(s.name) + "!" + ref(s, sel.get(0));
        final EditText refs = field(c, col, "Ranges to combine (one per line, like Sheet1!A1:C10)", first, true);
        final CheckBox top = new CheckBox(c), left = new CheckBox(c);
        top.setText("Top row has labels");
        left.setText("Left column has labels");
        top.setChecked(true);
        left.setChecked(true);
        col.addView(top);
        col.addView(left);
        final EditText dest = field(c, col, "Put the result at (cell)", Sheet.cellRef(h.activeRow(), h.activeCol()), false);
        new AlertDialog.Builder(c).setTitle("Consolidate").setView(scroll(c, col))
                .setPositiveButton("Combine", (d, w) -> {
                    List<RefText> src = new ArrayList<>();
                    for (String line : refs.getText().toString().split("\n")) {
                        if (line.trim().isEmpty()) continue;
                        RefText r = RefText.parse(h.workbook(), s, line);
                        if (r == null) {
                            h.toast("Cannot read the range \"" + line.trim() + "\". Use a form like Sheet1!A1:C10.");
                            return;
                        }
                        src.add(r);
                    }
                    int[] dc = RefText.cell(dest.getText().toString());
                    if (src.isEmpty() || dc == null) {
                        h.toast("Enter at least one range and a result cell.");
                        return;
                    }
                    if (cellsLocked(h, dc[0], dc[1], dc[0], dc[1])) return;
                    h.before(false);
                    Consolidate.Result r = Consolidate.run(src, fn.getSelectedItemPosition(), top.isChecked(), left.isChecked(), s, dc[0], dc[1]);
                    h.changed(false);
                    if (r.message != null) h.toast(r.message);
                    else {
                        h.select(dc[0], dc[1], dc[0] + Math.max(0, r.rows - 1), dc[1] + Math.max(0, r.cols - 1));
                        h.toast("Combined into " + r.rows + " row(s) x " + r.cols + " column(s). The result holds values, not links.");
                    }
                })
                .setNegativeButton("Cancel", null).show();
    }

    // ================= Scenario manager =================

    private static List<int[]> parseCells(Workbook wb, Sheet s, String text) {
        List<int[]> out = new ArrayList<>();
        for (String part : text.split("[,;\\s]+")) {
            if (part.isEmpty()) continue;
            RefText r = RefText.parse(wb, s, part);
            if (r == null) return null;
            if ((long) (r.range[2] - r.range[0] + 1) * (r.range[3] - r.range[1] + 1) > 2000) return null;
            for (int i = r.range[0]; i <= r.range[2]; i++) for (int j = r.range[1]; j <= r.range[3]; j++) out.add(new int[]{i, j});
        }
        return out;
    }

    static void scenarios(final Host h) {
        final Context c = h.ctx();
        final Sheet s = h.sheet();
        final List<String> items = new ArrayList<>();
        for (Scenario sc : s.scenarios) items.add(sc.name + (sc.comment.isEmpty() ? "" : "  -  " + sc.comment));
        items.add("+ Add scenario from current values\u2026");
        if (!s.scenarios.isEmpty()) items.add("Summary report\u2026");
        new AlertDialog.Builder(c).setTitle("Scenario manager").setItems(items.toArray(new String[0]), (d, i) -> {
            if (i < s.scenarios.size()) scenarioMenu(h, s.scenarios.get(i));
            else if (i == s.scenarios.size()) addScenario(h);
            else summary(h);
        }).setNegativeButton("Close", null).show();
    }

    private static void addScenario(final Host h) {
        if (blocked(h, SheetProtection.SCENARIOS, "adding scenarios")) return;
        final Context c = h.ctx();
        final Sheet s = h.sheet();
        LinearLayout col = column(c);
        final EditText name = field(c, col, "Scenario name", "", false);
        List<int[]> sel = h.selection();
        final EditText cells = field(c, col, "Changing cells (like B2, B4:B6)", sel.isEmpty() ? "" : ref(s, sel.get(0)), false);
        final EditText note = field(c, col, "Comment (optional)", "", false);
        TextView hint = new TextView(c);
        hint.setText("The scenario remembers what these cells hold right now. Change the cells and add another scenario to compare.");
        hint.setTextSize(12);
        hint.setPadding(0, dp(c, 8), 0, 0);
        col.addView(hint);
        new AlertDialog.Builder(c).setTitle("Add scenario").setView(scroll(c, col))
                .setPositiveButton("Add", (d, w) -> {
                    String n = name.getText().toString().trim();
                    List<int[]> cs = parseCells(h.workbook(), s, cells.getText().toString());
                    if (n.isEmpty() || cs == null || cs.isEmpty()) {
                        h.toast("Enter a name and valid changing cells.");
                        return;
                    }
                    for (Scenario x : s.scenarios) if (x.name.equalsIgnoreCase(n)) {
                        h.toast("A scenario with that name exists.");
                        return;
                    }
                    h.before(false);
                    s.scenarios.add(Scenario.capture(s, n, note.getText().toString().trim(), cs));
                    h.changed(false);
                    h.toast("Scenario saved.");
                })
                .setNegativeButton("Cancel", null).show();
    }

    private static void scenarioMenu(final Host h, final Scenario sc) {
        final String[] it = {"Show (put its values in the cells)", "Update with the cells' current values", "Delete"};
        new AlertDialog.Builder(h.ctx()).setTitle(sc.name).setItems(it, (d, i) -> {
            Sheet s = h.sheet();
            if (blocked(h, SheetProtection.SCENARIOS, "changing scenarios")) return;
            if (i == 0) {
                int r0 = Integer.MAX_VALUE, c0 = Integer.MAX_VALUE, r1 = 0, c1 = 0;
                for (int[] x : sc.cells) {
                    r0 = Math.min(r0, x[0]);
                    c0 = Math.min(c0, x[1]);
                    r1 = Math.max(r1, x[0]);
                    c1 = Math.max(c1, x[1]);
                }
                if (cellsLocked(h, r0, c0, r1, c1)) return;
                h.before(false);
                sc.show(s);
                h.changed(false);
                h.toast("Showing scenario \"" + sc.name + "\". Undo puts the old values back.");
            } else if (i == 1) {
                h.before(false);
                Scenario n = Scenario.capture(s, sc.name, sc.comment, sc.cells);
                sc.values.clear();
                sc.values.addAll(n.values);
                h.changed(false);
            } else {
                h.before(false);
                s.scenarios.remove(sc);
                h.changed(false);
            }
        }).show();
    }

    private static void summary(final Host h) {
        final Context c = h.ctx();
        final Sheet s = h.sheet();
        LinearLayout col = column(c);
        List<int[]> sel = h.selection();
        final EditText res = field(c, col, "Result cells to compare (like B10, D10)", sel.isEmpty() ? "" : ref(s, sel.get(0)), false);
        new AlertDialog.Builder(c).setTitle("Scenario summary").setView(scroll(c, col))
                .setPositiveButton("Create", (d, w) -> {
                    List<int[]> rc = parseCells(h.workbook(), s, res.getText().toString());
                    if (rc == null || rc.isEmpty()) {
                        h.toast("Enter the result cells.");
                        return;
                    }
                    if (h.workbook().lockStructure) {
                        h.toast("The workbook structure is protected, so a new sheet cannot be added.");
                        return;
                    }
                    h.before(true);
                    Sheet out = Scenario.summary(h.workbook(), s, rc);
                    h.addSheet(out);
                    h.toast("Summary added as a new sheet.");
                })
                .setNegativeButton("Cancel", null).show();
    }

    // ================= hyperlinks =================

    static void hyperlink(final Host h) {
        if (blocked(h, SheetProtection.INS_LINKS, "inserting hyperlinks")) return;
        final Context c = h.ctx();
        final Sheet s = h.sheet();
        final int r = h.activeRow(), cc = h.activeCol();
        if (cellsLocked(h, r, cc, r, cc)) return;
        CellLink old = s.links.get(Sheet.key(r, cc));
        LinearLayout col = column(c);
        final EditText addr = field(c, col, "Address (web, email, phone, or Sheet2!B5)", old == null ? "" : old.target, false);
        Cell cur = s.getIfPresent(r, cc);
        final boolean empty = cur == null || cur.isEmpty();
        final EditText disp = empty ? field(c, col, "Text to show", "", false) : null;
        final EditText tip = field(c, col, "Tip (optional)", old == null ? "" : old.tip, false);
        AlertDialog.Builder b = new AlertDialog.Builder(c).setTitle("Hyperlink " + Sheet.cellRef(r, cc)).setView(scroll(c, col))
                .setPositiveButton("OK", (d, w) -> {
                    CellLink l = CellLink.fromInput(h.workbook(), s, addr.getText().toString(), tip.getText().toString().trim());
                    if (l == null) {
                        h.toast("Enter an address.");
                        return;
                    }
                    h.before(false);
                    s.links.put(Sheet.key(r, cc), l);
                    if (empty) {
                        String t = disp.getText().toString().trim();
                        s.setRawContent(r, cc, t.isEmpty() ? addr.getText().toString().trim() : t);
                    }
                    h.changed(false);
                    h.toast("Link added. Select the cell and use Open link to follow it.");
                })
                .setNegativeButton("Cancel", null);
        if (old != null) {
            b.setNeutralButton("Remove link", (d, w) -> {
                h.before(false);
                s.links.remove(Sheet.key(r, cc));
                h.changed(false);
            });
        }
        b.show();
    }

    static void removeLink(Host h) {
        Sheet s = h.sheet();
        if (blocked(h, SheetProtection.INS_LINKS, "changing hyperlinks")) return;
        boolean any = false;
        for (int[] rg : h.selection()) {
            for (Long k : new ArrayList<>(s.links.keySet())) {
                int r = Sheet.rowOf(k), c = Sheet.colOf(k);
                if (r >= rg[0] && r <= rg[2] && c >= rg[1] && c <= rg[3]) {
                    if (!any) h.before(false);
                    any = true;
                    s.links.remove(k);
                }
            }
        }
        if (any) h.changed(false);
        h.toast(any ? "Link removed." : "No link in the selection.");
    }

    /** Opens the link of the active cell: a place in the workbook, or a web / mail / phone address in the matching app. */
    static void openLink(Host h) {
        Sheet s = h.sheet();
        CellLink l = s.links.get(Sheet.key(h.activeRow(), h.activeCol()));
        if (l == null) {
            h.toast("This cell has no hyperlink.");
            return;
        }
        if (!l.safeToOpen()) {
            h.toast("This kind of link is not opened for safety.");
            return;
        }
        if (l.internal) {
            RefText r = RefText.parse(h.workbook(), s, l.target);
            if (r == null) {
                h.toast("The place \"" + l.target + "\" does not exist any more.");
                return;
            }
            h.goTo(r.sheet, r.range[0], r.range[1]);
            return;
        }
        try {
            h.ctx().startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(l.target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            h.toast("No app on this phone can open " + l.target);
        }
    }

    // ================= shapes and text boxes =================

    static void insertShape(Host h, int type) {
        if (blocked(h, SheetProtection.OBJECTS, "inserting objects")) return;
        Sheet s = h.sheet();
        h.before(false);
        FloatObj o = new FloatObj();
        o.kind = FloatObj.SHAPE;
        o.shape = type;
        int n = 1;
        for (FloatObj f : s.floats) if (f.kind == FloatObj.SHAPE) n++;
        o.name = FloatObj.SHAPE_NAMES[type] + " " + n;
        o.row = h.activeRow();
        o.col = h.activeCol();
        if (type == FloatObj.S_LINE || type == FloatObj.S_ARROW) {
            o.w = 160;
            o.h = 4 + 40;
            o.stroke = 0xFF202124;
            o.fill = 0;
        } else if (type == FloatObj.S_TEXTBOX) {
            o.w = 180;
            o.h = 70;
            o.fill = 0xFFFFFFCC;
            o.stroke = 0xFF9AA0A6;
            o.strokeW = 1;
            o.textColor = 0xFF202124;
            o.textAlign = 0;
            o.text = "Text";
        } else {
            o.w = 150;
            o.h = 90;
            o.text = "";
        }
        s.floats.add(o);
        h.changed(false);
        h.toast("Added. Drag to move, drag the corner to resize, long-press for text and colours.");
    }

    static void shapeTypeMenu(final Host h) {
        new AlertDialog.Builder(h.ctx()).setTitle("Insert shape").setItems(FloatObj.SHAPE_NAMES, (d, i) -> insertShape(h, i)).show();
    }

    static void shapeMenu(final Host h, final FloatObj o) {
        final boolean line = o.shape == FloatObj.S_LINE || o.shape == FloatObj.S_ARROW;
        final String[] items = line
                ? new String[]{"Line colour\u2026", "Line thickness\u2026", "Delete"}
                : new String[]{"Edit text\u2026", "Fill colour\u2026", "Line colour\u2026", "Text colour\u2026", "Text size\u2026", o.textBold ? "Bold off" : "Bold on", "Align text\u2026", "Delete"};
        new AlertDialog.Builder(h.ctx()).setTitle(o.name).setItems(items, (d, i) -> {
            String it = items[i];
            if (it.startsWith("Edit text")) editText(h, o);
            else if (it.startsWith("Fill colour")) FormatDialogs.pickColor(h.ctx(), "Fill colour", "No fill", col -> change(h, () -> o.fill = col));
            else if (it.startsWith("Line colour")) FormatDialogs.pickColor(h.ctx(), "Line colour", "No line", col -> change(h, () -> o.stroke = col));
            else if (it.startsWith("Text colour")) FormatDialogs.pickColor(h.ctx(), "Text colour", "Black", col -> change(h, () -> o.textColor = col == 0 ? 0xFF000000 : col));
            else if (it.startsWith("Text size")) pickNumber(h, "Text size", new String[]{"10", "12", "14", "18", "24", "32", "48"}, v -> change(h, () -> o.textSize = v));
            else if (it.startsWith("Line thickness")) pickNumber(h, "Thickness", new String[]{"1", "2", "3", "4", "6", "8"}, v -> change(h, () -> o.strokeW = v));
            else if (it.startsWith("Bold")) change(h, () -> o.textBold = !o.textBold);
            else if (it.startsWith("Align")) {
                new AlertDialog.Builder(h.ctx()).setItems(new String[]{"Left", "Centre", "Right"}, (d2, a) -> change(h, () -> o.textAlign = a)).show();
            } else {
                h.before(false);
                h.sheet().floats.remove(o);
                h.changed(false);
            }
        }).show();
    }

    private static void change(Host h, Runnable r) {
        h.before(false);
        r.run();
        h.changed(false);
    }

    private interface IntCb {
        void on(int v);
    }

    private static void pickNumber(Host h, String title, final String[] opts, final IntCb cb) {
        new AlertDialog.Builder(h.ctx()).setTitle(title).setItems(opts, (d, i) -> cb.on(Integer.parseInt(opts[i]))).show();
    }

    private static void editText(final Host h, final FloatObj o) {
        final EditText e = new EditText(h.ctx());
        e.setText(o.text);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        e.setMinLines(2);
        LinearLayout col = column(h.ctx());
        col.addView(e);
        new AlertDialog.Builder(h.ctx()).setTitle("Text").setView(col)
                .setPositiveButton("OK", (d, w) -> change(h, () -> o.text = e.getText().toString()))
                .setNegativeButton("Cancel", null).show();
    }
}
