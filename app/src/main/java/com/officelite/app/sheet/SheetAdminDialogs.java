package com.officelite.app.sheet;

import android.app.AlertDialog;
import android.content.Context;
import android.text.InputType;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.officelite.app.core.Sheet;
import com.officelite.app.core.SheetProtection;
import com.officelite.app.core.Workbook;

import java.util.ArrayList;
import java.util.List;

/** Dialogs for sheet protection, workbook protection, tab colour and moving sheets. */
public final class SheetAdminDialogs {
    private SheetAdminDialogs() {
    }

    private static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    private static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        int p = dp(c, 16);
        l.setPadding(p, dp(c, 8), p, dp(c, 8));
        return l;
    }

    private static EditText password(Context c, String hint) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return e;
    }

    private static TextView text(Context c, String t) {
        TextView v = new TextView(c);
        v.setText(t);
        v.setTextSize(14);
        v.setTextColor(0xFF202124);
        v.setPadding(0, dp(c, 8), 0, dp(c, 2));
        return v;
    }

    private static void toast(Context c, String s) {
        Toast.makeText(c, s, Toast.LENGTH_SHORT).show();
    }

    // ---------------- sheet protection ----------------

    public static void protectSheet(final Context c, final Sheet s, final Runnable done) {
        final LinearLayout box = column(c);
        box.addView(text(c, "Protect \"" + s.name + "\" so locked cells cannot be changed. Cells are locked by default; unlock the ones people may edit (Review > Unlock cells)."));
        final EditText pw = password(c, "Password (optional)");
        final EditText pw2 = password(c, "Repeat password");
        box.addView(pw);
        box.addView(pw2);
        box.addView(text(c, "Allow everyone to:"));
        final CheckBox[] cb = new CheckBox[SheetProtection.ACTION_NAMES.length];
        SheetProtection def = new SheetProtection();
        for (int i = 0; i < cb.length; i++) {
            cb[i] = new CheckBox(c);
            cb[i].setText(SheetProtection.ACTION_NAMES[i]);
            cb[i].setChecked(def.allowed[i]);
            box.addView(cb[i]);
        }
        ScrollView sv = new ScrollView(c);
        sv.addView(box);
        final AlertDialog d = new AlertDialog.Builder(c).setTitle("Protect sheet").setView(sv)
                .setNegativeButton("Cancel", null).setPositiveButton("Protect", null).create();
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String a = pw.getText().toString(), b = pw2.getText().toString();
            if (!a.equals(b)) {
                toast(c, "The two passwords are different");
                return;
            }
            SheetProtection p = new SheetProtection();
            p.hash = SheetProtection.hashOf(a);
            for (int i = 0; i < cb.length; i++) p.allowed[i] = cb[i].isChecked();
            s.protection = p;
            d.dismiss();
            if (done != null) done.run();
        });
    }

    public static void unprotectSheet(final Context c, final Sheet s, final Runnable done) {
        if (s.protection == null) return;
        if (!s.protection.hasPassword()) {
            s.protection = null;
            if (done != null) done.run();
            return;
        }
        final EditText pw = password(c, "Password");
        LinearLayout box = column(c);
        box.addView(pw);
        final AlertDialog d = new AlertDialog.Builder(c).setTitle("Unprotect sheet").setView(box)
                .setNegativeButton("Cancel", null).setPositiveButton("OK", null).create();
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (!s.protection.check(pw.getText().toString())) {
                toast(c, "Wrong password");
                return;
            }
            s.protection = null;
            d.dismiss();
            if (done != null) done.run();
        });
    }

    // ---------------- workbook protection ----------------

    public static void protectWorkbook(final Context c, final Workbook wb, final Runnable done) {
        LinearLayout box = column(c);
        box.addView(text(c, "Protect the structure: sheets cannot be added, deleted, renamed, moved, hidden or unhidden."));
        final EditText pw = password(c, "Password (optional)");
        final EditText pw2 = password(c, "Repeat password");
        box.addView(pw);
        box.addView(pw2);
        final AlertDialog d = new AlertDialog.Builder(c).setTitle("Protect workbook").setView(box)
                .setNegativeButton("Cancel", null).setPositiveButton("Protect", null).create();
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String a = pw.getText().toString();
            if (!a.equals(pw2.getText().toString())) {
                toast(c, "The two passwords are different");
                return;
            }
            wb.lockStructure = true;
            wb.structureHash = SheetProtection.hashOf(a);
            d.dismiss();
            if (done != null) done.run();
        });
    }

    public static void unprotectWorkbook(final Context c, final Workbook wb, final Runnable done) {
        if (!wb.lockStructure) return;
        if (wb.structureHash.isEmpty()) {
            wb.lockStructure = false;
            if (done != null) done.run();
            return;
        }
        final EditText pw = password(c, "Password");
        LinearLayout box = column(c);
        box.addView(pw);
        final AlertDialog d = new AlertDialog.Builder(c).setTitle("Unprotect workbook").setView(box)
                .setNegativeButton("Cancel", null).setPositiveButton("OK", null).create();
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (!wb.checkStructurePassword(pw.getText().toString())) {
                toast(c, "Wrong password");
                return;
            }
            wb.lockStructure = false;
            wb.structureHash = "";
            d.dismiss();
            if (done != null) done.run();
        });
    }

    // ---------------- tab colour / move ----------------

    public static void tabColor(final Context c, final Sheet s, final Runnable done) {
        FormatDialogs.pickColor(c, "Tab colour", "No colour", argb -> {
            s.tabColor = argb == 0 ? 0 : (argb | 0xFF000000);
            if (done != null) done.run();
        });
    }

    /** Asks where to put the sheet: before one of the other sheets, or at the end. */
    public static void moveSheet(final Context c, final Workbook wb, final Sheet s, final Runnable done) {
        final List<String> labels = new ArrayList<>();
        final List<Integer> targets = new ArrayList<>();
        for (int i = 0; i < wb.sheets.size(); i++) {
            Sheet o = wb.sheets.get(i);
            if (o == s) continue;
            labels.add("Before " + o.name + (o.hidden ? " (hidden)" : ""));
            targets.add(i);
        }
        labels.add("Move to end");
        targets.add(wb.sheets.size());
        new AlertDialog.Builder(c).setTitle("Move \"" + s.name + "\"").setItems(labels.toArray(new String[0]), (d, w) -> {
            int to = targets.get(w);
            int from = wb.sheets.indexOf(s);
            if (to > from) to--; // removing the sheet shifts the later positions
            if (wb.moveSheet(s, to) && done != null) done.run();
        }).setNegativeButton("Cancel", null).show();
    }
}
