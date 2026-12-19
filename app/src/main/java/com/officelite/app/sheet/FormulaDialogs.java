package com.officelite.app.sheet;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputType;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import com.officelite.app.core.FormulaAssist;
import com.officelite.app.core.FormulaEngine;
import com.officelite.app.core.FormulaParser;
import com.officelite.app.core.FunctionCatalog;
import com.officelite.app.core.Sheet;
import com.officelite.app.core.Workbook;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Formula AutoComplete, Insert Function wizard and the Name Manager. */
public final class FormulaDialogs {
    private FormulaDialogs() {
    }

    public interface Host {
        Context ctx();

        Workbook workbook();

        Sheet sheet();

        int activeRow();

        int activeCol();

        /** Selected ranges {r0, c0, r1, c1}. */
        List<int[]> selection();

        /** Puts a formula into the formula bar for the user to confirm with OK. */
        void setFormula(String formula);

        /** Names or formulas changed: recalculate and redraw. */
        void changed();

        void toast(String s);
    }

    private static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    private static TextView label(Context c, String text, boolean bold) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextColor(0xFF202124);
        t.setTextSize(14);
        if (bold) t.setTypeface(null, Typeface.BOLD);
        return t;
    }

    /** Absolute reference of a block, quoted with its sheet name: 'Sheet1'!$A$1:$B$3. */
    static String absRef(Sheet sh, int r0, int c0, int r1, int c1) {
        String a = "$" + Sheet.colToLetters(c0) + "$" + (r0 + 1);
        String b = "$" + Sheet.colToLetters(c1) + "$" + (r1 + 1);
        String name = "'" + sh.name.replace("'", "''") + "'!";
        return name + (r0 == r1 && c0 == c1 ? a : a + ":" + b);
    }

    /** Plain reference of the first selected block: B2 or A1:C5. */
    static String selectionText(Host h) {
        List<int[]> sel = h.selection();
        if (sel.isEmpty()) return Sheet.cellRef(h.activeRow(), h.activeCol());
        int[] r = sel.get(0);
        String a = Sheet.cellRef(r[0], r[1]);
        return r[0] == r[2] && r[1] == r[3] ? a : a + ":" + Sheet.cellRef(r[2], r[3]);
    }

    // ---------------- AutoComplete ----------------

    private static final class Assist implements TextWatcher {
        final EditText bar;
        final HorizontalScrollView scroll;
        final LinearLayout strip;
        final TextView hint;
        final Host host;
        boolean busy;

        Assist(EditText bar, HorizontalScrollView scroll, LinearLayout strip, TextView hint, Host host) {
            this.bar = bar;
            this.scroll = scroll;
            this.strip = strip;
            this.hint = hint;
            this.host = host;
        }

        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {
        }

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {
        }

        @Override
        public void afterTextChanged(Editable e) {
            if (!busy) refresh();
        }

        void refresh() {
            String text = bar.getText().toString();
            int caret = Math.min(bar.getSelectionStart() < 0 ? text.length() : bar.getSelectionStart(), text.length());
            // while typing, the caret sits after the last typed character
            final FormulaAssist.State st = FormulaAssist.analyze(text, caret);
            final List<FormulaAssist.Suggestion> sug = FormulaAssist.suggest(st, host.workbook(), 10);
            strip.removeAllViews();
            Context c = bar.getContext();
            for (final FormulaAssist.Suggestion s : sug) {
                Button b = new Button(c, null, android.R.attr.buttonBarButtonStyle);
                b.setAllCaps(false);
                b.setText(s.label);
                b.setTextSize(13);
                b.setMinWidth(0);
                b.setMinimumWidth(0);
                b.setTextColor(s.function ? 0xFF1E6B3C : 0xFF1A73E8);
                final String fullText = text;
                final int fullCaret = caret;
                b.setOnClickListener(v -> {
                    String[] r = FormulaAssist.apply(fullText, fullCaret, st, s);
                    busy = true;
                    bar.setText(r[0]);
                    bar.setSelection(Integer.parseInt(r[1]));
                    busy = false;
                    refresh();
                });
                strip.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(c, 40)));
            }
            scroll.setVisibility(sug.isEmpty() ? View.GONE : View.VISIBLE);
            if (st.function != null) {
                FunctionCatalog.Info info = FunctionCatalog.get(st.function);
                int[] span = FormulaAssist.currentArgSpan(info, st.argIndex);
                SpannableString ss = new SpannableString(info.signature);
                if (span[1] > span[0] && span[1] <= ss.length()) {
                    ss.setSpan(new StyleSpan(Typeface.BOLD), span[0], span[1], Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ss.setSpan(new ForegroundColorSpan(0xFF1E6B3C), span[0], span[1], Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                hint.setText(ss);
                hint.setVisibility(View.VISIBLE);
            } else if (!sug.isEmpty()) {
                hint.setText(sug.get(0).detail);
                hint.setVisibility(View.VISIBLE);
            } else {
                hint.setVisibility(View.GONE);
            }
        }
    }

    /** Suggestion strip + argument hint under the formula bar. */
    public static void setupAutoComplete(final EditText bar, HorizontalScrollView scroll, LinearLayout strip,
                                         TextView hint, Host host) {
        final Assist a = new Assist(bar, scroll, strip, hint, host);
        bar.addTextChangedListener(a);
        bar.setOnClickListener(v -> a.refresh());
    }

    // ---------------- Insert Function wizard ----------------

    public static void functionWizard(final Host h) {
        final Context c = h.ctx();
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(c, 16), dp(c, 8), dp(c, 16), 0);

        final List<String> cats = new ArrayList<>();
        cats.add("All");
        for (String s : FunctionCatalog.CATEGORIES) cats.add(s);
        final Spinner spin = new Spinner(c);
        spin.setAdapter(new ArrayAdapter<>(c, android.R.layout.simple_spinner_dropdown_item, cats));
        root.addView(spin);

        final EditText search = new EditText(c);
        search.setSingleLine(true);
        search.setHint("Search functions");
        search.setTextColor(0xFF202124);
        root.addView(search);

        final ListView list = new ListView(c);
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 300)));

        final List<FunctionCatalog.Info> shown = new ArrayList<>();
        final ArrayAdapter<String> ad = new ArrayAdapter<>(c, android.R.layout.simple_list_item_1, new ArrayList<String>());
        list.setAdapter(ad);
        final Runnable refill = () -> {
            shown.clear();
            ad.clear();
            String cat = cats.get(spin.getSelectedItemPosition());
            for (FunctionCatalog.Info i : FunctionCatalog.search(search.getText().toString())) {
                if (cat.equals("All") || i.category.equals(cat)) {
                    shown.add(i);
                    ad.add(i.name + "  \u2014  " + i.description);
                }
            }
            ad.notifyDataSetChanged();
        };
        refill.run();
        spin.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                refill.run();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int d) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int d) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                refill.run();
            }
        });

        final AlertDialog dlg = new AlertDialog.Builder(c).setTitle("Insert function").setView(root)
                .setNegativeButton("Cancel", null).create();
        list.setOnItemClickListener((parent, view, position, id) -> {
            dlg.dismiss();
            argumentsDialog(h, shown.get(position));
        });
        dlg.show();
    }

    private static void argumentsDialog(final Host h, final FunctionCatalog.Info info) {
        final Context c = h.ctx();
        ScrollView sv = new ScrollView(c);
        final LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(c, 16), dp(c, 8), dp(c, 16), 0);
        sv.addView(box);

        box.addView(label(c, info.signature, true));
        box.addView(label(c, info.description, false));

        final List<EditText> fields = new ArrayList<>();
        final TextView preview = label(c, "", false);
        final TextWatcher watcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int d) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int d) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                preview.setText(previewText(h, info, fields));
            }
        };

        boolean variadic = info.signature.contains("...");
        List<String> argNames = new ArrayList<>();
        for (String a : info.args) if (!a.contains("...")) argNames.add(a);
        for (int i = 0; i < argNames.size(); i++) {
            addArgField(h, box, fields, argNames.get(i), i >= info.minArgs, watcher);
        }
        if (variadic) {
            Button more = new Button(c);
            more.setAllCaps(false);
            more.setText("Add another argument");
            more.setOnClickListener(v -> {
                int at = box.indexOfChild(more);
                LinearLayout row = argRow(h, fields, "more", true, watcher);
                box.addView(row, at);
            });
            box.addView(more);
        }
        box.addView(label(c, "Result", true));
        box.addView(preview);
        preview.setText(previewText(h, info, fields));

        new AlertDialog.Builder(c).setTitle(info.name).setView(sv)
                .setPositiveButton("Insert", (d, w) -> h.setFormula(buildFormula(info, fields)))
                .setNegativeButton("Cancel", null).show();
    }

    private static void addArgField(Host h, LinearLayout box, List<EditText> fields, String name, boolean optional,
                                    TextWatcher watcher) {
        box.addView(argRow(h, fields, name, optional, watcher));
    }

    private static LinearLayout argRow(final Host h, final List<EditText> fields, String name, boolean optional,
                                       TextWatcher watcher) {
        Context c = h.ctx();
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(label(c, optional ? name + " (optional)" : name, false));
        LinearLayout line = new LinearLayout(c);
        line.setOrientation(LinearLayout.HORIZONTAL);
        final EditText et = new EditText(c);
        et.setSingleLine(true);
        et.setTextColor(0xFF202124);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        et.addTextChangedListener(watcher);
        fields.add(et);
        line.addView(et, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button sel = new Button(c, null, android.R.attr.buttonBarButtonStyle);
        sel.setAllCaps(false);
        sel.setText("Selection");
        sel.setOnClickListener(v -> et.setText(selectionText(h)));
        line.addView(sel);
        col.addView(line);
        return col;
    }

    private static String buildFormula(FunctionCatalog.Info info, List<EditText> fields) {
        int last = -1;
        for (int i = 0; i < fields.size(); i++) {
            if (!fields.get(i).getText().toString().trim().isEmpty()) last = i;
        }
        StringBuilder sb = new StringBuilder("=").append(info.name).append("(");
        for (int i = 0; i <= last; i++) {
            if (i > 0) sb.append(",");
            sb.append(fields.get(i).getText().toString().trim());
        }
        return sb.append(")").toString();
    }

    private static String previewText(Host h, FunctionCatalog.Info info, List<EditText> fields) {
        String f = buildFormula(info, fields);
        int filled = 0;
        for (EditText e : fields) if (!e.getText().toString().trim().isEmpty()) filled++;
        if (filled < info.minArgs) return "\u2026";
        try {
            Object v = new FormulaEngine().evaluate(h.workbook(), h.sheet(), h.activeRow(), h.activeCol(), f.substring(1));
            if (v instanceof Double) return FormulaEngine.general((Double) v);
            if (v instanceof Boolean) return ((Boolean) v) ? "TRUE" : "FALSE";
            return v == null ? "" : String.valueOf(v);
        } catch (RuntimeException e) {
            return String.valueOf(e.getMessage());
        }
    }

    // ---------------- Names ----------------

    public static void nameManager(final Host h) {
        final Context c = h.ctx();
        final Workbook wb = h.workbook();
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(c, 16), dp(c, 8), dp(c, 16), 0);
        if (wb.names.isEmpty()) {
            root.addView(label(c, "No names yet. A name is a short label for a range or a formula, e.g. Tax = 0.18 "
                    + "or Sales = Sheet1!$B$2:$B$50. Use it in formulas: =SUM(Sales)*Tax", false));
        }
        final AlertDialog[] dlg = new AlertDialog[1];
        for (final Map.Entry<String, String> e : wb.names.entrySet()) {
            TextView row = label(c, e.getKey() + "   =   " + e.getValue(), false);
            row.setPadding(0, dp(c, 10), 0, dp(c, 10));
            row.setOnClickListener(v -> {
                dlg[0].dismiss();
                editName(h, e.getKey());
            });
            root.addView(row);
        }
        ScrollView sv = new ScrollView(c);
        sv.addView(root);
        dlg[0] = new AlertDialog.Builder(c).setTitle("Name manager").setView(sv)
                .setPositiveButton("New\u2026", (d, w) -> editName(h, null))
                .setNegativeButton("Close", null).create();
        dlg[0].show();
    }

    private static void editName(final Host h, final String existing) {
        final Context c = h.ctx();
        final Workbook wb = h.workbook();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(c, 16), dp(c, 8), dp(c, 16), 0);
        box.addView(label(c, "Name", false));
        final EditText name = new EditText(c);
        name.setSingleLine(true);
        name.setTextColor(0xFF202124);
        name.setText(existing == null ? "" : existing);
        box.addView(name);
        box.addView(label(c, "Refers to (range, value or formula)", false));
        final EditText def = new EditText(c);
        def.setSingleLine(true);
        def.setTextColor(0xFF202124);
        if (existing != null) {
            def.setText(wb.nameDefinition(existing));
        } else {
            List<int[]> sel = h.selection();
            int[] r = sel.isEmpty() ? new int[]{h.activeRow(), h.activeCol(), h.activeRow(), h.activeCol()} : sel.get(0);
            def.setText(absRef(h.sheet(), r[0], r[1], r[2], r[3]));
        }
        box.addView(def);
        AlertDialog.Builder b = new AlertDialog.Builder(c).setTitle(existing == null ? "New name" : "Edit name")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> saveName(h, existing, name.getText().toString().trim(),
                        def.getText().toString().trim()))
                .setNegativeButton("Cancel", null);
        if (existing != null) {
            b.setNeutralButton("Delete", (d, w) -> {
                wb.names.remove(existing);
                h.changed();
                h.toast("Deleted " + existing);
            });
        }
        b.show();
    }

    private static void saveName(Host h, String existing, String name, String def) {
        Workbook wb = h.workbook();
        if (def.startsWith("=")) def = def.substring(1).trim();
        if (!Workbook.validName(name)) {
            h.toast("Names start with a letter, use letters, digits, _ and . and must not look like a cell (A1)");
            return;
        }
        if (def.isEmpty()) {
            h.toast("Enter what the name refers to");
            return;
        }
        try {
            FormulaParser.parseClean(def);
        } catch (RuntimeException e) {
            h.toast("That is not a valid reference or formula");
            return;
        }
        for (String k : new ArrayList<>(wb.names.keySet())) {
            if (k.equalsIgnoreCase(name) && (existing == null || !k.equalsIgnoreCase(existing))) {
                h.toast("The name " + k + " already exists");
                return;
            }
        }
        if (existing != null && !existing.equals(name)) {
            int n = FormulaAssist.renameEverywhere(wb, existing, name);
            wb.names.put(name, def);
            h.toast("Renamed" + (n > 0 ? " (" + n + " formulas updated)" : ""));
        } else {
            wb.names.put(name, def);
            h.toast("Saved " + name);
        }
        h.changed();
    }

    /** Names the current selection in one step. */
    public static void nameSelection(final Host h) {
        final Context c = h.ctx();
        final EditText input = new EditText(c);
        input.setSingleLine(true);
        input.setHint("e.g. Sales");
        input.setTextColor(0xFF202124);
        List<int[]> sel = h.selection();
        final int[] r = sel.isEmpty() ? new int[]{h.activeRow(), h.activeCol(), h.activeRow(), h.activeCol()} : sel.get(0);
        new AlertDialog.Builder(c).setTitle("Name " + selectionText(h)).setView(input)
                .setPositiveButton("Save", (d, w) -> {
                    String n = input.getText().toString().trim();
                    if (!Workbook.validName(n)) {
                        h.toast("Names start with a letter, use letters, digits, _ and . and must not look like a cell (A1)");
                        return;
                    }
                    h.workbook().names.put(n, absRef(h.sheet(), r[0], r[1], r[2], r[3]));
                    h.changed();
                    h.toast(n + " = " + selectionText(h));
                })
                .setNegativeButton("Cancel", null).show();
    }
}
