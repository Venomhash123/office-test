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
            done.run();
        }).setNegativeButton("Cancel", null).show();
    }
}
