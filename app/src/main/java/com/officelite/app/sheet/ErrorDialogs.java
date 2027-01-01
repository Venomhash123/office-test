package com.officelite.app.sheet;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.officelite.app.core.Cell;
import com.officelite.app.core.ErrorCheck;
import com.officelite.app.core.FormulaCheck;
import com.officelite.app.core.Sheet;
import com.officelite.app.core.Workbook;

import java.util.ArrayList;
import java.util.List;

/** Dialogs of the error-handling feature: error checking stepper, rule options, circular-reference warning, formula check. */
final class ErrorDialogs {
    private ErrorDialogs() {
    }

    interface Host {
        Activity activity();

        Workbook workbook();

        Sheet sheet();

        SpreadsheetView grid();

        /** Starts an undoable change. */
        void beforeEdit(String label);

        /** Recalculates and redraws after a change. */
        void afterEdit();

        void goTo(Sheet s, int r, int c);
    }

    private static final String PREF = "officelite_errors";

    static int loadRules(Context ctx) {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getInt("rules", ErrorCheck.DEFAULT_RULES);
    }

    static void saveRules(Context ctx, int mask) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putInt("rules", mask).apply();
    }

    private static int dp(Context c, int v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    // ---------------- rule options ----------------

    static void options(final Host h) {
        final Activity a = h.activity();
        final int[] rules = ErrorCheck.RULE_LIST;
        final String[] names = new String[rules.length];
        final boolean[] on = new boolean[rules.length];
        int cur = h.grid().errorRules();
        for (int i = 0; i < rules.length; i++) {
            names[i] = ErrorCheck.ruleName(rules[i]);
            on[i] = (cur & rules[i]) != 0;
        }
        new AlertDialog.Builder(a).setTitle("Error checking rules")
                .setMultiChoiceItems(names, on, (d, i, checked) -> on[i] = checked)
                .setPositiveButton("OK", (d, w) -> {
                    int m = 0;
                    for (int i = 0; i < rules.length; i++) if (on[i]) m |= rules[i];
                    saveRules(a, m);
                    h.grid().setErrorRules(m);
                })
                .setNeutralButton("Reset ignored errors", (d, w) -> {
                    ErrorCheck.clearIgnored(h.sheet());
                    h.sheet().touch();
                    h.grid().invalidate();
                })
                .setNegativeButton("Cancel", null).show();
    }

    // ---------------- stepper ----------------

    private static final class State {
        List<ErrorCheck.Issue> issues = new ArrayList<>();
        int pos = -1;
        AlertDialog dlg;
        TextView title, msg, count;
        Button fix, ignore;
    }

    static void check(final Host h) {
        final Activity a = h.activity();
        int mask = h.grid().errorRules();
        if (mask == 0) {
            options(h);
            return;
        }
        // the whole sheet is scanned on a worker thread; the result stays while the file is open
        final Sheet target = h.sheet();
        final com.officelite.app.util.LoadDialog wait = new com.officelite.app.util.LoadDialog(a, "Checking for errors", target.name);
        wait.show();
        new Thread(() -> {
            List<ErrorCheck.Issue> found = null;
            Throwable err = null;
            long t0 = System.currentTimeMillis();
            try {
                found = ErrorCheck.scan(h.workbook(), target, mask, p -> wait.update(p, "Checking cells"));
                com.officelite.app.util.AppLog.i("sheet", "error check " + target.name + ": " + found.size() + " issues in " + (System.currentTimeMillis() - t0) + " ms");
            } catch (Throwable e) {
                err = e;
                com.officelite.app.util.AppLog.e("sheet", "error check failed", e);
            }
            final List<ErrorCheck.Issue> result = found;
            a.runOnUiThread(() -> {
                wait.dismiss();
                if (a.isFinishing()) return;
                if (result == null) {
                    android.widget.Toast.makeText(a, "Could not check this sheet (see the log)", android.widget.Toast.LENGTH_LONG).show();
                    return;
                }
                h.grid().setScanResult(target, result);
                showResults(h, result);
            });
        }, "error-check").start();
    }

    private static void showResults(final Host h, List<ErrorCheck.Issue> result) {
        final Activity a = h.activity();
        final State st = new State();
        st.issues = result;
        if (st.issues.isEmpty()) {
            new AlertDialog.Builder(a).setTitle("Error checking").setMessage("No errors found on this sheet.")
                    .setPositiveButton("OK", null).setNeutralButton("Rules\u2026", (d, w) -> options(h)).show();
            return;
        }
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(a, 16);
        box.setPadding(p, p / 2, p, 0);
        st.count = new TextView(a);
        st.count.setTextColor(Color.GRAY);
        st.title = new TextView(a);
        st.title.setTextSize(17);
        st.title.setTextColor(Color.BLACK);
        st.title.setPadding(0, dp(a, 4), 0, dp(a, 6));
        st.msg = new TextView(a);
        st.msg.setTextSize(14);
        st.msg.setTextColor(Color.DKGRAY);
        box.addView(st.count);
        box.addView(st.title);
        box.addView(st.msg);
        LinearLayout row1 = new LinearLayout(a), row2 = new LinearLayout(a);
        st.fix = button(a, row1, "Fix");
        st.ignore = button(a, row1, "Ignore");
        Button prev = button(a, row2, "\u25C0 Previous"), next = button(a, row2, "Next \u25B6");
        box.addView(row1);
        box.addView(row2);
        st.fix.setOnClickListener(v -> {
            ErrorCheck.Issue is = st.issues.get(st.pos);
            if (ErrorCheck.fixLabel(is.rule) == null) {
                trace(h, is);
                return;
            }
            h.beforeEdit("Fix " + Sheet.cellRef(is.row, is.col));
            ErrorCheck.fix(is.sheet, is.row, is.col, is.rule);
            h.afterEdit();
            reload(h, st);
        });
        st.ignore.setOnClickListener(v -> {
            ErrorCheck.Issue is = st.issues.get(st.pos);
            h.beforeEdit("Ignore error " + Sheet.cellRef(is.row, is.col));
            ErrorCheck.ignore(is.sheet, is.row, is.col, is.rule);
            is.sheet.touch();
            h.afterEdit();
            reload(h, st);
        });
        prev.setOnClickListener(v -> {
            st.pos = (st.pos - 1 + st.issues.size()) % st.issues.size();
            show(h, st);
        });
        next.setOnClickListener(v -> {
            st.pos = (st.pos + 1) % st.issues.size();
            show(h, st);
        });
        st.dlg = new AlertDialog.Builder(a).setTitle("Error checking").setView(box)
                .setPositiveButton("Close", null).setNeutralButton("Rules\u2026", null).create();
        st.dlg.show();
        // keep the dialog open for "Rules" and let the sheet stay visible behind it
        st.dlg.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener(v -> options(h));
        st.dlg.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        st.dlg.getWindow().setGravity(Gravity.BOTTOM);
        st.pos = 0;
        show(h, st);
    }

    private static Button button(Context c, LinearLayout row, String label) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        row.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return b;
    }

    /** After a fix: only the listed cells are checked again, not the whole sheet. */
    private static void rescan(Host h, State st, int mask) {
        List<ErrorCheck.Issue> left = new ArrayList<>();
        for (ErrorCheck.Issue is : st.issues) {
            if ((ErrorCheck.rulesAt(h.workbook(), is.sheet, is.row, is.col, mask) & is.rule) != 0) left.add(is);
        }
        st.issues = left;
        h.grid().setScanResult(h.sheet(), left);
    }

    private static void reload(Host h, State st) {
        ErrorCheck.Issue old = st.pos >= 0 && st.pos < st.issues.size() ? st.issues.get(st.pos) : null;
        rescan(h, st, h.grid().errorRules());
        if (st.issues.isEmpty()) {
            st.dlg.dismiss();
            new AlertDialog.Builder(h.activity()).setTitle("Error checking").setMessage("Done. No more errors on this sheet.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        int at = 0;
        if (old != null) {
            for (int i = 0; i < st.issues.size(); i++) {
                ErrorCheck.Issue x = st.issues.get(i);
                if (x.row > old.row || x.row == old.row && x.col >= old.col) {
                    at = i;
                    break;
                }
                at = i;
            }
        }
        st.pos = Math.min(at, st.issues.size() - 1);
        show(h, st);
    }

    private static void show(Host h, State st) {
        ErrorCheck.Issue is = st.issues.get(st.pos);
        h.goTo(is.sheet, is.row, is.col);
        st.count.setText("Cell " + Sheet.cellRef(is.row, is.col) + "  \u2022  " + (st.pos + 1) + " of " + st.issues.size());
        st.title.setText(ErrorCheck.title(is.rule));
        st.msg.setText(ErrorCheck.message(h.workbook(), is));
        String fl = ErrorCheck.fixLabel(is.rule);
        st.fix.setText(fl != null ? fl : "Show source");
        st.fix.setEnabled(true);
        if (fl == null) st.fix.setEnabled(is.rule == ErrorCheck.EVAL_ERROR || is.rule == ErrorCheck.CIRCULAR);
    }

    /** Jumps to the cell the error really comes from (or says that the cell itself is the source). */
    private static void trace(Host h, ErrorCheck.Issue is) {
        int[] src = ErrorCheck.traceErrorSource(h.workbook(), is.sheet, is.row, is.col);
        if (src[0] == is.row && src[1] == is.col) {
            android.widget.Toast.makeText(h.activity(), "The error starts in this cell itself.", android.widget.Toast.LENGTH_SHORT).show();
        } else {
            android.widget.Toast.makeText(h.activity(), "Error comes from " + Sheet.cellRef(src[0], src[1]), android.widget.Toast.LENGTH_LONG).show();
            h.goTo(is.sheet, src[0], src[1]);
        }
    }

    // ---------------- single cell (status bar tap) ----------------

    /** Short text for the status bar when the active cell has a problem, else null. */
    static String statusFor(Host h, int r, int c) {
        if (!h.grid().isMarked(r, c)) return null;
        int m = h.grid().errorRulesAt(r, c);
        Cell cell = h.sheet().getIfPresent(r, c);
        if (m == 0 || cell == null) return null;
        for (int rule : ErrorCheck.RULE_LIST) {
            if ((m & rule) != 0) return "\u26A0 " + ErrorCheck.title(rule) + " \u2013 tap for details";
        }
        return null;
    }

    /** Details and fixes for the problems of one cell. */
    static void cellMenu(final Host h, final int r, final int c) {
        final Activity a = h.activity();
        final int m = h.grid().errorRulesAt(r, c);
        if (m == 0) return;
        final List<Integer> rules = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        for (int rule : ErrorCheck.RULE_LIST) {
            if ((m & rule) == 0) continue;
            rules.add(rule);
            if (sb.length() > 0) sb.append("\n\n");
            sb.append(ErrorCheck.title(rule)).append("\n").append(ErrorCheck.message(h.workbook(), new ErrorCheck.Issue(h.sheet(), r, c, rule)));
        }
        final int first = rules.get(0);
        AlertDialog.Builder b = new AlertDialog.Builder(a).setTitle("Cell " + Sheet.cellRef(r, c)).setMessage(sb.toString())
                .setNegativeButton("Close", null)
                .setNeutralButton("Ignore", (d, w) -> {
                    h.beforeEdit("Ignore error " + Sheet.cellRef(r, c));
                    for (int rule : rules) ErrorCheck.ignore(h.sheet(), r, c, rule);
                    h.sheet().touch();
                    h.afterEdit();
                });
        String fl = ErrorCheck.fixLabel(first);
        if (fl != null) {
            b.setPositiveButton(fl, (d, w) -> {
                h.beforeEdit("Fix " + Sheet.cellRef(r, c));
                ErrorCheck.fix(h.sheet(), r, c, first);
                h.afterEdit();
            });
        } else {
            b.setPositiveButton("Show source", (d, w) -> trace(h, new ErrorCheck.Issue(h.sheet(), r, c, first)));
        }
        b.show();
    }

    // ---------------- circular references ----------------

    /** Warns after an edit when the edited cell is in a loop. Returns true when a warning was shown. */
    static boolean warnCircular(final Host h, int r, int c) {
        Cell cell = h.sheet().getIfPresent(r, c);
        if (cell == null || !"#CIRCULAR!".equals(cell.error)) return false;
        String loop = ErrorCheck.cycleText(h.workbook(), h.sheet(), r, c);
        final int n = ErrorCheck.circularCells(h.sheet()).size();
        new AlertDialog.Builder(h.activity()).setTitle("Circular reference")
                .setMessage("The formula in " + Sheet.cellRef(r, c) + " refers to itself, directly or through other cells, so it cannot be calculated. It shows #CIRCULAR! until the loop is removed."
                        + (loop.isEmpty() ? "" : "\n\n" + loop) + (n > 1 ? "\n\n" + n + " cells on this sheet are in circular loops." : ""))
                .setPositiveButton("OK", null)
                .setNeutralButton("Edit formula", (d, w) -> {
                    h.goTo(h.sheet(), r, c);
                    h.grid().requestFocus();
                }).show();
        return true;
    }

    /** Lists all cells that are in a circular reference (jump on tap). */
    static void circularList(final Host h) {
        final List<int[]> cells = ErrorCheck.circularCells(h.sheet());
        if (cells.isEmpty()) {
            new AlertDialog.Builder(h.activity()).setTitle("Circular references").setMessage("No circular references on this sheet.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        String[] items = new String[cells.size()];
        for (int i = 0; i < items.length; i++) items[i] = Sheet.cellRef(cells.get(i)[0], cells.get(i)[1]);
        new AlertDialog.Builder(h.activity()).setTitle("Circular references (" + items.length + ")")
                .setItems(items, (d, i) -> {
                    h.goTo(h.sheet(), cells.get(i)[0], cells.get(i)[1]);
                    cellInfo(h, cells.get(i)[0], cells.get(i)[1]);
                }).setNegativeButton("Close", null).show();
    }

    /** Explanation of whatever error the cell shows. */
    static void cellInfo(Host h, int r, int c) {
        Cell cell = h.sheet().getIfPresent(r, c);
        if (cell == null || cell.error == null) {
            android.widget.Toast.makeText(h.activity(), "This cell has no error value.", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        final int fr = r, fc = c;
        new AlertDialog.Builder(h.activity()).setTitle(cell.error + "  \u2022  " + Sheet.cellRef(r, c))
                .setMessage(ErrorCheck.explain(h.workbook(), h.sheet(), r, c))
                .setPositiveButton("OK", null)
                .setNeutralButton("Trace error", (d, w) -> trace(h, new ErrorCheck.Issue(h.sheet(), fr, fc, ErrorCheck.EVAL_ERROR))).show();
    }

    // ---------------- typed formula check ----------------

    interface Decision {
        void accept(String text);
    }

    /**
     * Checks a typed formula. When it has a mistake, tells what is wrong in plain words; "Edit" returns to the formula bar and
     * "Enter anyway" stores it (it then shows #ERROR! or #NAME?). Returns true when the text was fine and is passed on at once.
     */
    static void validateAndApply(final Host h, final String text, final Decision ok, final Runnable edit) {
        String problem = FormulaCheck.validate(text);
        if (problem == null) {
            ok.accept(text);
            return;
        }
        new AlertDialog.Builder(h.activity()).setTitle("There is a problem with this formula")
                .setMessage(problem + "\n\n" + text.trim())
                .setPositiveButton("Edit", (d, w) -> edit.run())
                .setNegativeButton("Enter anyway", (d, w) -> ok.accept(text))
                .setOnCancelListener(d -> edit.run()).show();
    }
}
