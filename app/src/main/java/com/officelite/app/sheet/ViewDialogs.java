package com.officelite.app.sheet;

import android.content.Context;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.officelite.app.core.PageSetup;
import com.officelite.app.core.Sheet;

/** Dialogs of the View tab: zoom and page setup. */
final class ViewDialogs {
    private ViewDialogs() {
    }

    interface Done {
        void run();
    }

    static void zoom(final Context c, final SpreadsheetView grid) {
        final String[] names = {"10%", "25%", "50%", "75%", "100%", "125%", "150%", "200%", "300%", "400%", "Custom\u2026", "Fit selection"};
        final int[] pct = {10, 25, 50, 75, 100, 125, 150, 200, 300, 400};
        new AlertDialog.Builder(c).setTitle("Zoom").setItems(names, (d, i) -> {
            if (i < pct.length) grid.setZoom(pct[i] / 100f);
            else if (i == 10) custom(c, grid);
            else grid.zoomToSelection();
        }).show();
    }

    private static void custom(Context c, final SpreadsheetView grid) {
        final EditText in = new EditText(c);
        in.setInputType(InputType.TYPE_CLASS_NUMBER);
        in.setText(String.valueOf(Math.round(grid.getZoom() * 100)));
        in.setTextColor(0xFF202124);
        new AlertDialog.Builder(c).setTitle("Zoom % (10 - 400)").setView(in).setPositiveButton("OK", (d, w) -> {
            try {
                int v = Integer.parseInt(in.getText().toString().trim());
                grid.setZoom(Math.max(10, Math.min(400, v)) / 100f);
            } catch (NumberFormatException ignored) {
            }
        }).setNegativeButton("Cancel", null).show();
    }

    private static EditText num(Context c, LinearLayout box, String label, String v, boolean decimal) {
        TextView t = new TextView(c);
        t.setText(label);
        t.setTextColor(0xFF5F6368);
        box.addView(t);
        EditText e = new EditText(c);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | (decimal ? InputType.TYPE_NUMBER_FLAG_DECIMAL : 0));
        e.setText(v);
        e.setTextColor(0xFF202124);
        e.setSingleLine(true);
        box.addView(e);
        return e;
    }

    private static EditText text(Context c, LinearLayout box, String label, String v) {
        TextView t = new TextView(c);
        t.setText(label);
        t.setTextColor(0xFF5F6368);
        box.addView(t);
        EditText e = new EditText(c);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        e.setText(v);
        e.setTextColor(0xFF202124);
        e.setSingleLine(true);
        box.addView(e);
        return e;
    }

    static String areaText(int[] a) {
        return Sheet.colToLetters(a[1]) + (a[0] + 1) + ":" + Sheet.colToLetters(a[3]) + (a[2] + 1);
    }

    /** "A1:H40" -> {r0, c0, r1, c1}; empty -> null; unreadable text keeps the old value. */
    static int[] parseArea(String s, int[] old) {
        s = s.trim().replace("$", "").toUpperCase(java.util.Locale.ROOT);
        if (s.isEmpty()) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("([A-Z]+)(\\d+)(?::([A-Z]+)(\\d+))?").matcher(s);
        if (!m.matches()) return old;
        int c0 = colIndex(m.group(1)), r0 = Integer.parseInt(m.group(2)) - 1;
        int c1 = m.group(3) == null ? c0 : colIndex(m.group(3)), r1 = m.group(4) == null ? r0 : Integer.parseInt(m.group(4)) - 1;
        return new int[]{Math.min(r0, r1), Math.min(c0, c1), Math.max(r0, r1), Math.max(c0, c1)};
    }

    static int colIndex(String letters) {
        int n = 0;
        for (int i = 0; i < letters.length(); i++) n = n * 26 + (letters.charAt(i) - 'A' + 1);
        return n - 1;
    }

    /** "1:3" (rows) or "A:B" (columns) -> {first, last}; empty -> null. */
    static int[] parseLines(String s, boolean rows, int[] old) {
        s = s.trim().replace("$", "").toUpperCase(java.util.Locale.ROOT);
        if (s.isEmpty()) return null;
        String[] p = s.split(":");
        if (p.length > 2) return old;
        try {
            int a, b;
            if (rows) {
                a = Integer.parseInt(p[0]) - 1;
                b = Integer.parseInt(p.length > 1 ? p[1] : p[0]) - 1;
            } else {
                if (!p[0].matches("[A-Z]+") || (p.length > 1 && !p[1].matches("[A-Z]+"))) return old;
                a = colIndex(p[0]);
                b = colIndex(p.length > 1 ? p[1] : p[0]);
            }
            if (a < 0 || b < 0) return old;
            return new int[]{Math.min(a, b), Math.max(a, b)};
        } catch (NumberFormatException e) {
            return old;
        }
    }

    private static double dbl(EditText e, double def) {
        try {
            return Double.parseDouble(e.getText().toString().trim());
        } catch (NumberFormatException x) {
            return def;
        }
    }

    static void pageSetup(final Context c, final Sheet s, final Done done) {
        final PageSetup p = s.page;
        int pad = (int) (16 * c.getResources().getDisplayMetrics().density);
        final LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);
        final Spinner paper = new Spinner(c);
        paper.setAdapter(new ArrayAdapter<>(c, android.R.layout.simple_spinner_dropdown_item, PageSetup.PAPER_NAMES));
        paper.setSelection(p.paperIndex());
        box.addView(paper);
        final Spinner orient = new Spinner(c);
        orient.setAdapter(new ArrayAdapter<>(c, android.R.layout.simple_spinner_dropdown_item, new String[]{"Portrait", "Landscape"}));
        orient.setSelection(p.landscape ? 1 : 0);
        box.addView(orient);
        final EditText top = num(c, box, "Top margin (inch)", String.valueOf(p.top), true);
        final EditText bottom = num(c, box, "Bottom margin (inch)", String.valueOf(p.bottom), true);
        final EditText left = num(c, box, "Left margin (inch)", String.valueOf(p.left), true);
        final EditText right = num(c, box, "Right margin (inch)", String.valueOf(p.right), true);
        final EditText scale = num(c, box, "Scale % (10 - 400)", String.valueOf(p.scale), false);
        final CheckBox fit = new CheckBox(c);
        fit.setText("Fit all columns to one page wide");
        fit.setChecked(p.fitWidth);
        box.addView(fit);
        final CheckBox grid = new CheckBox(c), heads = new CheckBox(c), ch = new CheckBox(c), cv = new CheckBox(c);
        grid.setText("Print gridlines");
        grid.setChecked(p.printGridlines);
        heads.setText("Print row and column headings");
        heads.setChecked(p.printHeadings);
        ch.setText("Centre on page horizontally");
        ch.setChecked(p.centerH);
        cv.setText("Centre on page vertically");
        cv.setChecked(p.centerV);
        box.addView(grid);
        box.addView(heads);
        box.addView(ch);
        box.addView(cv);
        final EditText area = text(c, box, "Print area (e.g. A1:H40, empty = all data)", p.printArea == null ? "" : areaText(p.printArea));
        final EditText tRows = text(c, box, "Rows to repeat at top (e.g. 1:3)", p.titleRows == null ? "" : (p.titleRows[0] + 1) + ":" + (p.titleRows[1] + 1));
        final EditText tCols = text(c, box, "Columns to repeat at left (e.g. A:B)", p.titleCols == null ? "" : Sheet.colToLetters(p.titleCols[0]) + ":" + Sheet.colToLetters(p.titleCols[1]));
        TextView hint = new TextView(c);
        hint.setText("Header and footer codes: &P page, &N pages, &D date, &T time, &F file name, &A sheet name");
        hint.setTextColor(0xFF5F6368);
        hint.setTextSize(12);
        box.addView(hint);
        String[] hs = PageSetup.splitHF(p.header), fs = PageSetup.splitHF(p.footer);
        final EditText hl = text(c, box, "Header - left", hs[0]), hc = text(c, box, "Header - centre", hs[1]), hr = text(c, box, "Header - right", hs[2]);
        final EditText fl = text(c, box, "Footer - left", fs[0]), fc = text(c, box, "Footer - centre", fs[1]), fr = text(c, box, "Footer - right", fs[2]);
        android.widget.ScrollView sv = new android.widget.ScrollView(c);
        sv.addView(box, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(c).setTitle("Page setup").setView(sv).setPositiveButton("OK", (d, w) -> {
            p.paper = PageSetup.PAPER_CODES[paper.getSelectedItemPosition()];
            p.landscape = orient.getSelectedItemPosition() == 1;
            p.top = Math.max(0, dbl(top, p.top));
            p.bottom = Math.max(0, dbl(bottom, p.bottom));
            p.left = Math.max(0, dbl(left, p.left));
            p.right = Math.max(0, dbl(right, p.right));
            p.scale = (int) Math.max(10, Math.min(400, dbl(scale, p.scale)));
            p.fitWidth = fit.isChecked();
            p.printGridlines = grid.isChecked();
            p.printHeadings = heads.isChecked();
            p.centerH = ch.isChecked();
            p.centerV = cv.isChecked();
            p.header = PageSetup.joinHF(hl.getText().toString(), hc.getText().toString(), hr.getText().toString());
            p.footer = PageSetup.joinHF(fl.getText().toString(), fc.getText().toString(), fr.getText().toString());
            p.printArea = parseArea(area.getText().toString(), p.printArea);
            p.titleRows = parseLines(tRows.getText().toString(), true, p.titleRows);
            p.titleCols = parseLines(tCols.getText().toString(), false, p.titleCols);
            done.run();
        }).setNegativeButton("Cancel", null).show();
    }
}
