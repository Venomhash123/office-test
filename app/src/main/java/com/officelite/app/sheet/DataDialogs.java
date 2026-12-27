package com.officelite.app.sheet;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CheckedTextView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import com.officelite.app.core.Cell;
import com.officelite.app.core.CellFormat;
import com.officelite.app.core.DataFilter;
import com.officelite.app.core.DataOps;
import com.officelite.app.core.DataValidation;
import com.officelite.app.core.FormulaEngine;
import com.officelite.app.core.NumFmt;
import com.officelite.app.core.Sheet;
import com.officelite.app.core.Workbook;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Dialogs of the Data tab: sort, filter, advanced filter, duplicates, text to columns, validation, subtotal. */
public final class DataDialogs {
    private DataDialogs() {
    }

    public interface Host {
        Context ctx();

        Workbook workbook();

        Sheet sheet();

        FormulaEngine engine();

        int activeRow();

        int activeCol();

        /** Selected ranges {r0, c0, r1, c1}. */
        List<int[]> selection();

        /** Call before changing cells (undo checkpoint); allSheets also tracks other sheets (row inserts / deletes). */
        void before(boolean allSheets);

        /** After a change: recalculate, redraw, mark dirty. layout = hidden rows / outline / structure changed. */
        void changed(boolean layout);

        void toast(String s);

        void select(int r0, int c0, int r1, int c1);

        void circles(List<int[]> cells);
    }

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

    private static String join(String sep, String[] parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) sb.append(sep);
            sb.append(parts[i]);
        }
        return sb.toString();
    }

    private static final Pattern REF = Pattern.compile("^\\$?([A-Za-z]{1,3})\\$?(\\d+)(?::\\$?([A-Za-z]{1,3})\\$?(\\d+))?$");

    /** "A1" or "A1:C9" (with optional $ and sheet prefix) to {r0,c0,r1,c1}, or null. */
    static int[] parseRange(String text) {
        String t = text == null ? "" : text.trim();
        int bang = t.lastIndexOf('!');
        if (bang >= 0) t = t.substring(bang + 1);
        Matcher m = REF.matcher(t.replace(" ", ""));
        if (!m.matches()) return null;
        int c0 = Sheet.lettersToCol(m.group(1)), r0 = Integer.parseInt(m.group(2)) - 1;
        int c1 = m.group(3) == null ? c0 : Sheet.lettersToCol(m.group(3)), r1 = m.group(4) == null ? r0 : Integer.parseInt(m.group(4)) - 1;
        if (r0 < 0 || r1 < 0) return null;
        return new int[]{Math.min(r0, r1), Math.min(c0, c1), Math.max(r0, r1), Math.max(c0, c1)};
    }

    static String rangeText(int[] r) {
        String a = Sheet.cellRef(r[0], r[1]);
        return r[0] == r[2] && r[1] == r[3] ? a : a + ":" + Sheet.cellRef(r[2], r[3]);
    }

    /** The selected block, or the data region around the active cell when only one cell is selected. */
    static int[] blockOf(Host h) {
        List<int[]> sel = h.selection();
        int[] r = sel.isEmpty() ? new int[]{h.activeRow(), h.activeCol(), h.activeRow(), h.activeCol()} : sel.get(0).clone();
        Sheet s = h.sheet();
        if (r[0] == r[2] && r[1] == r[3]) return DataOps.currentRegion(s, r[0], r[1]);
        int[] e = s.effectiveRange(r[0], r[1], r[2], r[3]);
        return e;
    }

    private static String headerOf(Sheet s, int headerRow, int col, boolean hasHeader) {
        String t = hasHeader ? s.get(headerRow, col).displayText().trim() : "";
        return t.isEmpty() ? "Column " + Sheet.colToLetters(col) : t;
    }

    // ================= sort =================

    private static final String[] SORT_ON = {"Values", "Cell colour", "Font colour", "Custom list"};

    private static final class Level {
        int index; // column offset in the block
        int on;
        int order; // value: 0 asc / 1 desc; colour: index into colours; list: index into lists
        boolean colorTop = true;
        String[] custom;
    }

    public static void sortDialog(final Host h) {
        final Context c = h.ctx();
        final Sheet sh = h.sheet();
        final int[] blk = blockOf(h);
        if (blk[0] == blk[2] && blk[1] == blk[3] && sh.get(blk[0], blk[1]).isEmpty()) {
            h.toast("Select the data you want to sort");
            return;
        }
        final boolean[] byCols = {false};
        final CheckBox header = check(c, "My data has headers", DataOps.detectHeader(sh, blk[0], blk[1], blk[2], blk[3]));
        final Spinner orient = spinner(c, new String[]{"Sort top to bottom", "Sort left to right"});
        final List<Level> levels = new ArrayList<>();
        Level first = new Level();
        first.index = Math.max(0, Math.min(h.activeCol(), blk[3]) - blk[1]);
        levels.add(first);
        final LinearLayout box = column(c);
        box.setPadding(0, 0, 0, 0);
        final LinearLayout levelBox = new LinearLayout(c);
        levelBox.setOrientation(LinearLayout.VERTICAL);
        final Runnable[] rebuild = new Runnable[1];
        rebuild[0] = new Runnable() {
            @Override
            public void run() {
                levelBox.removeAllViews();
                final boolean cols = orient.getSelectedItemPosition() == 1;
                final int n = cols ? blk[2] - blk[0] + 1 : blk[3] - blk[1] + 1;
                final int base = cols ? blk[0] : blk[1];
                final String[] names = new String[n];
                for (int i = 0; i < n; i++) {
                    names[i] = cols ? "Row " + (base + i + 1)
                            : headerOf(sh, blk[0], base + i, header.isChecked());
                }
                for (int li = 0; li < levels.size(); li++) {
                    final Level lv = levels.get(li);
                    levelBox.addView(label(c, (li == 0 ? "Sort by" : "Then by"), true));
                    final Spinner colSp = spinner(c, names);
                    colSp.setSelection(Math.min(lv.index, n - 1));
                    final Spinner onSp = spinner(c, SORT_ON);
                    onSp.setSelection(lv.on);
                    final Spinner ordSp = new Spinner(c);
                    levelBox.addView(colSp);
                    levelBox.addView(onSp);
                    levelBox.addView(ordSp);
                    final Runnable fillOrder = new Runnable() {
                        @Override
                        public void run() {
                            String[] items;
                            if (lv.on == 0) {
                                items = new String[]{"A to Z (smallest first)", "Z to A (largest first)"};
                            } else if (lv.on == 3) {
                                items = new String[DataOps.BUILTIN_LISTS.length + 1];
                                for (int i = 0; i < DataOps.BUILTIN_LISTS.length; i++) {
                                    String[] l = DataOps.BUILTIN_LISTS[i];
                                    items[i] = l[0] + ", " + l[1] + ", " + l[2] + "...";
                                }
                                items[items.length - 1] = lv.custom == null ? "My own list..." : "Mine: " + join(", ", lv.custom);
                            } else {
                                List<Integer> cl = colorsIn(sh, blk, base + lv.index, cols, lv.on == 1, header.isChecked());
                                items = new String[cl.size() * 2];
                                for (int i = 0; i < cl.size(); i++) {
                                    String nm = cl.get(i) == 0 ? "No colour" : String.format("#%06X", cl.get(i) & 0xFFFFFF);
                                    items[i * 2] = nm + " on top";
                                    items[i * 2 + 1] = nm + " at bottom";
                                }
                            }
                            ordSp.setAdapter(new ArrayAdapter<>(c, android.R.layout.simple_spinner_dropdown_item, items));
                            ordSp.setSelection(Math.min(lv.order, items.length - 1));
                        }
                    };
                    fillOrder.run();
                    colSp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                        public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                            if (lv.index != pos) {
                                lv.index = pos;
                                fillOrder.run();
                            }
                        }

                        public void onNothingSelected(AdapterView<?> p) {
                        }
                    });
                    onSp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                        public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                            if (lv.on != pos) {
                                lv.on = pos;
                                lv.order = 0;
                                fillOrder.run();
                            }
                        }

                        public void onNothingSelected(AdapterView<?> p) {
                        }
                    });
                    ordSp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                        public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                            lv.order = pos;
                            if (lv.on == 3 && pos == DataOps.BUILTIN_LISTS.length && lv.custom == null) {
                                promptList(c, new Runnable() {
                                    public void run() {
                                    }
                                }, lv, ordSp);
                            }
                        }

                        public void onNothingSelected(AdapterView<?> p) {
                        }
                    });
                    if (li > 0) {
                        Button del = new Button(c);
                        del.setText("Delete level");
                        final int at = li;
                        del.setOnClickListener(new View.OnClickListener() {
                            public void onClick(View v) {
                                levels.remove(at);
                                rebuild[0].run();
                            }
                        });
                        levelBox.addView(del);
                    }
                }
            }
        };
        header.setOnCheckedChangeListener((b, on) -> rebuild[0].run());
        orient.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                byCols[0] = pos == 1;
                for (Level lv : levels) lv.index = 0;
                rebuild[0].run();
            }

            public void onNothingSelected(AdapterView<?> p) {
            }
        });
        Button add = new Button(c);
        add.setText("Add level");
        add.setOnClickListener(v -> {
            if (levels.size() < 64) {
                levels.add(new Level());
                rebuild[0].run();
            }
        });
        box.addView(label(c, "Sorting " + rangeText(blk), true));
        box.addView(header);
        box.addView(orient);
        box.addView(levelBox);
        box.addView(add);
        rebuild[0].run();
        new AlertDialog.Builder(c).setTitle("Sort").setView(scroll(box))
                .setPositiveButton("OK", (d, w) -> {
                    boolean cols = orient.getSelectedItemPosition() == 1;
                    int base = cols ? blk[0] : blk[1];
                    List<DataOps.SortKey> keys = new ArrayList<>();
                    for (Level lv : levels) {
                        DataOps.SortKey k = new DataOps.SortKey();
                        k.index = base + lv.index;
                        if (lv.on == 0) {
                            k.asc = lv.order == 0;
                        } else if (lv.on == 3) {
                            k.by = DataOps.BY_LIST;
                            k.list = lv.order < DataOps.BUILTIN_LISTS.length ? DataOps.BUILTIN_LISTS[lv.order] : lv.custom;
                            if (k.list == null) continue;
                        } else {
                            List<Integer> cl = colorsIn(sh, blk, base + lv.index, cols, lv.on == 1, header.isChecked());
                            if (cl.isEmpty()) continue;
                            k.by = lv.on == 1 ? DataOps.BY_FILL : DataOps.BY_FONT;
                            k.color = cl.get(Math.min(lv.order / 2, cl.size() - 1));
                            k.colorOnTop = lv.order % 2 == 0;
                        }
                        keys.add(k);
                    }
                    runSort(h, blk, keys, header.isChecked(), cols);
                })
                .setNegativeButton("Cancel", null).show();
    }

    private static void promptList(final Context c, Runnable done, final Level lv, final Spinner ordSp) {
        final EditText e = edit(c, "Mon, Tue, Wed (comma separated, in order)", "");
        new AlertDialog.Builder(c).setTitle("Custom list").setView(e)
                .setPositiveButton("OK", (d, w) -> {
                    List<String> items = new ArrayList<>();
                    for (String p : e.getText().toString().split(",")) if (!p.trim().isEmpty()) items.add(p.trim());
                    if (!items.isEmpty()) lv.custom = items.toArray(new String[0]);
                })
                .setNegativeButton("Cancel", null).show();
    }

    private static List<Integer> colorsIn(Sheet sh, int[] blk, int index, boolean byCols, boolean fill, boolean header) {
        List<Integer> out = new ArrayList<>();
        if (byCols) {
            Set<Integer> s = new java.util.LinkedHashSet<>();
            for (int cc = header ? blk[1] + 1 : blk[1]; cc <= blk[3]; cc++) {
                Cell cell = sh.get(index, cc);
                s.add(fill ? cell.bgColor() : cell.textColor());
            }
            out.addAll(s);
            return out;
        }
        return DataFilter.colors(sh, index, header ? blk[0] + 1 : blk[0], blk[2], fill);
    }

    private static void runSort(Host h, int[] blk, List<DataOps.SortKey> keys, boolean header, boolean byCols) {
        h.before(false);
        h.changed(false); // current values first
        String err = DataOps.sort(h.sheet(), blk[0], blk[1], blk[2], blk[3], keys, header, byCols);
        if (err != null) h.toast(err);
        h.changed(false);
    }

    // ================= auto filter =================

    private static boolean isDateColumn(Sheet sh, int col, int r0, int r1) {
        for (int r = r0; r <= r1; r++) {
            Cell c = sh.getIfPresent(r, col);
            if (c == null || c.isEmpty()) continue;
            return c.isNumeric && !c.isBool && (c.format == CellFormat.DATE || c.format == CellFormat.TIME
                    || (c.format == CellFormat.CUSTOM && NumFmt.isDateCode(c.numFmt())));
        }
        return false;
    }

    private static boolean isNumberColumn(Sheet sh, int col, int r0, int r1) {
        int num = 0, tot = 0;
        for (int r = r0; r <= r1; r++) {
            Cell c = sh.getIfPresent(r, col);
            if (c == null || c.isEmpty()) continue;
            tot++;
            if (c.isNumeric && !c.isBool) num++;
        }
        return tot > 0 && num * 2 >= tot;
    }

    /** Turns the AutoFilter on / off for the selection. */
    public static void toggleFilter(Host h) {
        Sheet sh = h.sheet();
        h.before(false);
        if (sh.filter != null) {
            sh.filter.clear(sh);
            sh.filter = null;
            h.changed(true);
            return;
        }
        int[] b = blockOf(h);
        if (b[2] <= b[0] && sh.get(b[0], b[1]).isEmpty()) {
            h.toast("Select a cell in your data first");
            return;
        }
        if (b[2] == b[0]) b[2] = Math.min(sh.rowCount - 1, b[0] + 1);
        sh.filter = new DataFilter(b[0], b[1], b[2], b[3]);
        h.changed(true);
    }

    public static void reapplyFilter(Host h) {
        Sheet sh = h.sheet();
        if (sh.filter == null) {
            h.toast("There is no filter");
            return;
        }
        h.before(false);
        h.changed(false);
        sh.filter.apply(sh);
        h.changed(true);
    }

    public static void clearFilter(Host h) {
        Sheet sh = h.sheet();
        if (sh.filter == null) return;
        h.before(false);
        sh.filter.clear(sh);
        h.changed(true);
    }

    private static void applyFilter(Host h) {
        Sheet sh = h.sheet();
        h.changed(false);
        sh.filter.apply(sh);
        h.changed(true);
    }

    private static void setCriteria(Host h, int col, DataFilter.Criteria cr) {
        h.before(false);
        Sheet sh = h.sheet();
        if (cr == null) sh.filter.cols.remove(col);
        else sh.filter.cols.put(col, cr);
        applyFilter(h);
    }

    /** The drop-down of a filter header cell. */
    public static void filterMenu(final Host h, final int col) {
        final Context c = h.ctx();
        final Sheet sh = h.sheet();
        final DataFilter f = sh.filter;
        if (f == null) return;
        final int r0 = f.range[0] + 1, r1 = f.range[2];
        final LinearLayout box = column(c);
        final AlertDialog[] dlg = new AlertDialog[1];
        LinearLayout sortRow = new LinearLayout(c);
        Button az = new Button(c), za = new Button(c);
        az.setText("Sort A\u2192Z");
        za.setText("Sort Z\u2192A");
        View.OnClickListener sorter = v -> {
            List<DataOps.SortKey> keys = new ArrayList<>();
            keys.add(new DataOps.SortKey(col, v == az));
            dlg[0].dismiss();
            runSort(h, f.range, keys, true, false);
        };
        az.setOnClickListener(sorter);
        za.setOnClickListener(sorter);
        sortRow.addView(az, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        sortRow.addView(za, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        box.addView(sortRow);

        LinearLayout kindRow = new LinearLayout(c);
        Button byColor = new Button(c), cond = new Button(c);
        byColor.setText("By colour\u2026");
        cond.setText(isDateColumn(sh, col, r0, r1) ? "Date filters\u2026" : isNumberColumn(sh, col, r0, r1) ? "Number filters\u2026" : "Text filters\u2026");
        byColor.setOnClickListener(v -> {
            dlg[0].dismiss();
            colourFilter(h, col);
        });
        cond.setOnClickListener(v -> {
            dlg[0].dismiss();
            conditionFilter(h, col);
        });
        kindRow.addView(byColor, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        kindRow.addView(cond, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        box.addView(kindRow);

        // values list
        boolean[] hb = new boolean[1];
        final List<String> all = new ArrayList<>(DataFilter.distinct(sh, col, r0, r1, hb));
        final boolean hasBlank = hb[0];
        if (hasBlank) all.add(0, "(Blanks)");
        final Set<String> checked = new HashSet<>();
        DataFilter.Criteria cur = f.cols.get(col);
        for (String v : all) {
            String k = v.toLowerCase(Locale.ROOT);
            boolean on = cur == null || cur.kind != DataFilter.K_VALUES
                    || (v.equals("(Blanks)") ? cur.blanks : cur.values.contains(k));
            if (on) checked.add(k);
        }
        final EditText search = edit(c, "Search", "");
        box.addView(search);
        final CheckBox selAll = check(c, "(Select all)", checked.size() == all.size());
        box.addView(selAll);
        final List<String> shown = new ArrayList<>(all);
        final ListView lv = new ListView(c);
        final ArrayAdapter<String> ad = new ArrayAdapter<String>(c, android.R.layout.simple_list_item_multiple_choice, shown) {
            @Override
            public View getView(int pos, View cv, ViewGroup parent) {
                CheckedTextView t = (CheckedTextView) super.getView(pos, cv, parent);
                t.setChecked(checked.contains(getItem(pos).toLowerCase(Locale.ROOT)));
                return t;
            }
        };
        lv.setAdapter(ad);
        lv.setOnItemClickListener((p, v, pos, id) -> {
            String k = shown.get(pos).toLowerCase(Locale.ROOT);
            if (!checked.remove(k)) checked.add(k);
            ad.notifyDataSetChanged();
            selAll.setOnCheckedChangeListener(null);
            selAll.setChecked(checked.size() == all.size());
        });
        selAll.setOnClickListener(v -> {
            boolean on = selAll.isChecked();
            for (String s : shown) {
                String k = s.toLowerCase(Locale.ROOT);
                if (on) checked.add(k);
                else checked.remove(k);
            }
            ad.notifyDataSetChanged();
        });
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int d) {
            }

            public void onTextChanged(CharSequence s, int a, int b, int d) {
            }

            public void afterTextChanged(Editable e) {
                String q = e.toString().toLowerCase(Locale.ROOT).trim();
                shown.clear();
                for (String v : all) if (q.isEmpty() || v.toLowerCase(Locale.ROOT).contains(q)) shown.add(v);
                ad.notifyDataSetChanged();
            }
        });
        box.addView(lv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 240)));
        AlertDialog.Builder b = new AlertDialog.Builder(c).setTitle("Filter: " + headerOf(sh, f.range[0], col, true)).setView(box)
                .setPositiveButton("OK", (d, w) -> {
                    if (checked.size() == all.size()) {
                        setCriteria(h, col, null);
                        return;
                    }
                    DataFilter.Criteria cr = new DataFilter.Criteria();
                    cr.kind = DataFilter.K_VALUES;
                    cr.blanks = checked.contains("(blanks)");
                    for (String s : checked) if (!s.equals("(blanks)")) cr.values.add(s);
                    setCriteria(h, col, cr);
                })
                .setNegativeButton("Cancel", null);
        if (f.cols.containsKey(col)) b.setNeutralButton("Clear filter", (d, w) -> setCriteria(h, col, null));
        dlg[0] = b.show();
    }

    private static void colourFilter(final Host h, final int col) {
        final Sheet sh = h.sheet();
        final DataFilter f = sh.filter;
        final List<Integer> fills = DataFilter.colors(sh, col, f.range[0] + 1, f.range[2], true);
        final List<Integer> fonts = DataFilter.colors(sh, col, f.range[0] + 1, f.range[2], false);
        final List<String> names = new ArrayList<>();
        for (int v : fills) names.add("Fill: " + (v == 0 ? "No fill" : String.format("#%06X", v & 0xFFFFFF)));
        for (int v : fonts) names.add("Font: " + (v == 0 ? "Automatic" : String.format("#%06X", v & 0xFFFFFF)));
        new AlertDialog.Builder(h.ctx()).setTitle("Filter by colour")
                .setItems(names.toArray(new String[0]), (d, which) -> {
                    DataFilter.Criteria cr = new DataFilter.Criteria();
                    cr.kind = DataFilter.K_COLOR;
                    cr.fill = which < fills.size();
                    cr.color = cr.fill ? fills.get(which) : fonts.get(which - fills.size());
                    setCriteria(h, col, cr);
                }).setNegativeButton("Cancel", null).show();
    }

    private static final String[] OP_NAMES = {"equals", "does not equal", "is greater than", "is greater than or equal to",
            "is less than", "is less than or equal to", "contains", "does not contain", "begins with", "does not begin with",
            "ends with", "does not end with"};

    private static void conditionFilter(final Host h, final int col) {
        final Sheet sh = h.sheet();
        final DataFilter f = sh.filter;
        final boolean date = isDateColumn(sh, col, f.range[0] + 1, f.range[2]);
        final boolean num = !date && isNumberColumn(sh, col, f.range[0] + 1, f.range[2]);
        final List<String> names = new ArrayList<>();
        final List<Object> acts = new ArrayList<>();
        int[] textOps = {DataFilter.OP_EQ, DataFilter.OP_NE, DataFilter.OP_BEGINS, DataFilter.OP_NOT_BEGINS, DataFilter.OP_ENDS,
                DataFilter.OP_NOT_ENDS, DataFilter.OP_CONTAINS, DataFilter.OP_NOT_CONTAINS};
        int[] numOps = {DataFilter.OP_EQ, DataFilter.OP_NE, DataFilter.OP_GT, DataFilter.OP_GE, DataFilter.OP_LT, DataFilter.OP_LE};
        if (date) {
            String[][] dyn = {{"Tomorrow", "tomorrow"}, {"Today", "today"}, {"Yesterday", "yesterday"}, {"Next week", "nextWeek"},
                    {"This week", "thisWeek"}, {"Last week", "lastWeek"}, {"Next month", "nextMonth"}, {"This month", "thisMonth"},
                    {"Last month", "lastMonth"}, {"Next quarter", "nextQuarter"}, {"This quarter", "thisQuarter"},
                    {"Last quarter", "lastQuarter"}, {"Next year", "nextYear"}, {"This year", "thisYear"}, {"Last year", "lastYear"},
                    {"Year to date", "yearToDate"}, {"Quarter 1", "Q1"}, {"Quarter 2", "Q2"}, {"Quarter 3", "Q3"}, {"Quarter 4", "Q4"}};
            names.add("Equals\u2026");
            acts.add(DataFilter.OP_EQ);
            names.add("Before\u2026");
            acts.add(DataFilter.OP_LT);
            names.add("After\u2026");
            acts.add(DataFilter.OP_GT);
            names.add("Between\u2026");
            acts.add("between");
            for (String[] d : dyn) {
                names.add(d[0]);
                acts.add(d[1]);
            }
            String[] mon = {"January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"};
            for (int i = 0; i < 12; i++) {
                names.add("Month: " + mon[i]);
                acts.add("M" + (i + 1));
            }
        } else if (num) {
            String[] nm = {"Equals\u2026", "Does not equal\u2026", "Greater than\u2026", "Greater than or equal to\u2026", "Less than\u2026", "Less than or equal to\u2026"};
            for (int i = 0; i < numOps.length; i++) {
                names.add(nm[i]);
                acts.add(numOps[i]);
            }
            names.add("Between\u2026");
            acts.add("between");
            names.add("Top 10\u2026");
            acts.add("top");
            names.add("Above average");
            acts.add("aboveAverage");
            names.add("Below average");
            acts.add("belowAverage");
        } else {
            String[] nm = {"Equals\u2026", "Does not equal\u2026", "Begins with\u2026", "Does not begin with\u2026", "Ends with\u2026", "Does not end with\u2026", "Contains\u2026", "Does not contain\u2026"};
            for (int i = 0; i < textOps.length; i++) {
                names.add(nm[i]);
                acts.add(textOps[i]);
            }
        }
        names.add("Custom filter\u2026");
        acts.add("custom");
        new AlertDialog.Builder(h.ctx()).setTitle("Filter").setItems(names.toArray(new String[0]), (d, which) -> {
            Object a = acts.get(which);
            if (a instanceof Integer) {
                customFilter(h, col, (Integer) a, false);
            } else if ("between".equals(a)) {
                customFilter(h, col, DataFilter.OP_GE, true);
            } else if ("top".equals(a)) {
                top10(h, col);
            } else if ("custom".equals(a)) {
                customFilter(h, col, DataFilter.OP_EQ, false);
            } else {
                DataFilter.Criteria cr = new DataFilter.Criteria();
                cr.kind = DataFilter.K_DYNAMIC;
                cr.dynamic = (String) a;
                setCriteria(h, col, cr);
            }
        }).setNegativeButton("Cancel", null).show();
    }

    private static void customFilter(final Host h, final int col, int op1, boolean between) {
        final Context c = h.ctx();
        final LinearLayout box = column(c);
        final Spinner s1 = spinner(c, OP_NAMES), s2 = spinner(c, withNone(OP_NAMES));
        s1.setSelection(op1);
        final EditText v1 = edit(c, "Value", ""), v2 = edit(c, "Value", "");
        final RadioButton and = new RadioButton(c), or = new RadioButton(c);
        and.setText("And");
        or.setText("Or");
        and.setChecked(true);
        RadioGroup rg = new RadioGroup(c);
        rg.setOrientation(RadioGroup.HORIZONTAL);
        rg.addView(and);
        rg.addView(or);
        if (between) {
            s2.setSelection(DataFilter.OP_LE + 1);
            s1.setSelection(DataFilter.OP_GE);
        }
        box.addView(label(c, "Show rows where the value", true));
        box.addView(s1);
        box.addView(v1);
        box.addView(rg);
        box.addView(s2);
        box.addView(v2);
        box.addView(label(c, "Use ? for one character and * for any text. Dates: yyyy-mm-dd.", false));
        new AlertDialog.Builder(c).setTitle("Custom filter").setView(scroll(box))
                .setPositiveButton("OK", (d, w) -> {
                    DataFilter.Criteria cr = new DataFilter.Criteria();
                    cr.kind = DataFilter.K_CUSTOM;
                    cr.op1 = s1.getSelectedItemPosition();
                    cr.v1 = v1.getText().toString();
                    int p2 = s2.getSelectedItemPosition();
                    cr.op2 = p2 == 0 ? -1 : p2 - 1;
                    cr.v2 = v2.getText().toString();
                    cr.and = and.isChecked();
                    setCriteria(h, col, cr);
                }).setNegativeButton("Cancel", null).show();
    }

    private static String[] withNone(String[] a) {
        String[] r = new String[a.length + 1];
        r[0] = "(no second condition)";
        System.arraycopy(a, 0, r, 1, a.length);
        return r;
    }

    private static void top10(final Host h, final int col) {
        final Context c = h.ctx();
        final LinearLayout box = column(c);
        final Spinner tb = spinner(c, new String[]{"Top", "Bottom"}), unit = spinner(c, new String[]{"Items", "Percent"});
        final EditText n = edit(c, "10", "10");
        n.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.addView(tb);
        box.addView(n);
        box.addView(unit);
        new AlertDialog.Builder(c).setTitle("Top 10 filter").setView(box).setPositiveButton("OK", (d, w) -> {
            DataFilter.Criteria cr = new DataFilter.Criteria();
            cr.kind = DataFilter.K_TOP;
            cr.top = tb.getSelectedItemPosition() == 0;
            cr.percent = unit.getSelectedItemPosition() == 1;
            try {
                cr.n = Math.max(1, Integer.parseInt(n.getText().toString().trim()));
            } catch (NumberFormatException e) {
                cr.n = 10;
            }
            setCriteria(h, col, cr);
        }).setNegativeButton("Cancel", null).show();
    }

    // ================= advanced filter =================

    public static void advancedFilter(final Host h) {
        final Context c = h.ctx();
        final Sheet sh = h.sheet();
        int[] reg = blockOf(h);
        final LinearLayout box = column(c);
        final RadioButton inPlace = new RadioButton(c), copy = new RadioButton(c);
        inPlace.setText("Filter the list, in place");
        copy.setText("Copy to another location");
        inPlace.setChecked(true);
        RadioGroup rg = new RadioGroup(c);
        rg.addView(inPlace);
        rg.addView(copy);
        final EditText list = edit(c, "A1:D20", rangeText(reg)), crit = edit(c, "F1:G3", ""), dest = edit(c, "J1", "");
        final CheckBox uniq = check(c, "Unique records only", false);
        box.addView(rg);
        box.addView(label(c, "List range (with header row)", true));
        box.addView(list);
        box.addView(label(c, "Criteria range (header row + criteria rows)", true));
        box.addView(crit);
        box.addView(label(c, "Copy to (top-left cell)", true));
        box.addView(dest);
        box.addView(uniq);
        box.addView(label(c, "Criteria: type a value, or an operator such as >100, <=5, <>x, =abc, abc*. Rows under each other are OR, cells in one row are AND.", false));
        new AlertDialog.Builder(c).setTitle("Advanced filter").setView(scroll(box)).setPositiveButton("OK", (d, w) -> {
            int[] l = parseRange(list.getText().toString()), cr = parseRange(crit.getText().toString());
            if (l == null || cr == null || l[2] <= l[0] || cr[2] <= cr[0]) {
                h.toast("Enter the list range and the criteria range (a header row and at least one criteria row)");
                return;
            }
            h.before(false);
            h.changed(false);
            if (inPlace.isChecked()) {
                DataOps.advancedFilterInPlace(sh, l, cr, uniq.isChecked());
                h.changed(true);
            } else {
                int[] dd = parseRange(dest.getText().toString());
                if (dd == null) {
                    h.toast("Enter the cell to copy to");
                    return;
                }
                int n = DataOps.advancedFilterCopy(sh, l, cr, uniq.isChecked(), dd[0], dd[1]);
                h.changed(false);
                h.toast(n + " record" + (n == 1 ? "" : "s") + " copied");
            }
        }).setNegativeButton("Cancel", null).show();
    }

    // ================= remove duplicates =================

    public static void removeDuplicates(final Host h) {
        final Context c = h.ctx();
        final Sheet sh = h.sheet();
        final int[] b = blockOf(h);
        if (b[2] <= b[0]) {
            h.toast("Select a table with at least two rows");
            return;
        }
        final CheckBox header = check(c, "My data has headers", DataOps.detectHeader(sh, b[0], b[1], b[2], b[3]));
        final LinearLayout box = column(c);
        box.addView(label(c, "Remove duplicate rows in " + rangeText(b), true));
        box.addView(header);
        final List<CheckBox> boxes = new ArrayList<>();
        final LinearLayout colBox = new LinearLayout(c);
        colBox.setOrientation(LinearLayout.VERTICAL);
        final Runnable names = () -> {
            for (int i = 0; i < boxes.size(); i++) boxes.get(i).setText(headerOf(sh, b[0], b[1] + i, header.isChecked()));
        };
        for (int cc = b[1]; cc <= b[3]; cc++) {
            CheckBox cb = check(c, "", true);
            boxes.add(cb);
            colBox.addView(cb);
        }
        names.run();
        header.setOnCheckedChangeListener((v, on) -> names.run());
        LinearLayout row = new LinearLayout(c);
        Button all = new Button(c), none = new Button(c);
        all.setText("Select all");
        none.setText("Unselect all");
        all.setOnClickListener(v -> {
            for (CheckBox cb : boxes) cb.setChecked(true);
        });
        none.setOnClickListener(v -> {
            for (CheckBox cb : boxes) cb.setChecked(false);
        });
        row.addView(all, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(none, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        box.addView(row);
        box.addView(colBox);
        new AlertDialog.Builder(c).setTitle("Remove duplicates").setView(scroll(box)).setPositiveButton("OK", (d, w) -> {
            List<Integer> cols = new ArrayList<>();
            for (int i = 0; i < boxes.size(); i++) if (boxes.get(i).isChecked()) cols.add(b[1] + i);
            if (cols.isEmpty()) {
                h.toast("Pick at least one column");
                return;
            }
            int[] cs = new int[cols.size()];
            for (int i = 0; i < cs.length; i++) cs[i] = cols.get(i);
            h.before(false);
            h.changed(false);
            int[] res = DataOps.removeDuplicates(sh, b[0], b[1], b[2], b[3], cs, header.isChecked());
            h.changed(false);
            new AlertDialog.Builder(c).setMessage(res[0] == 0 ? "No duplicate values found."
                    : res[0] + " duplicate value" + (res[0] == 1 ? "" : "s") + " found and removed; " + res[1] + " unique value" + (res[1] == 1 ? "" : "s") + " remain.")
                    .setPositiveButton("OK", null).show();
        }).setNegativeButton("Cancel", null).show();
    }

    // ================= text to columns =================

    private static final String[] COL_FMT = {"General", "Text", "Date", "Do not import (skip)"};

    public static void textToColumns(final Host h) {
        final Context c = h.ctx();
        final Sheet sh = h.sheet();
        int[] sel = h.selection().isEmpty() ? new int[]{h.activeRow(), h.activeCol(), h.activeRow(), h.activeCol()} : h.selection().get(0);
        final int col = sel[1];
        if (sel[3] != sel[1]) {
            h.toast("Select cells in one column");
            return;
        }
        final int r0 = sel[0];
        int rr1 = sel[2];
        if (sel[0] == sel[2]) {
            rr1 = DataOps.currentRegion(sh, sel[0], col)[2];
        }
        final int r1 = Math.min(rr1, Math.max(sh.usedMaxRow(), r0));
        final RadioButton delim = new RadioButton(c), fixed = new RadioButton(c);
        delim.setText("Delimited");
        fixed.setText("Fixed width");
        delim.setChecked(true);
        RadioGroup rg = new RadioGroup(c);
        rg.addView(delim);
        rg.addView(fixed);
        final CheckBox tab = check(c, "Tab", false), semi = check(c, "Semicolon", false), comma = check(c, "Comma", true),
                space = check(c, "Space", false), cons = check(c, "Treat consecutive delimiters as one", false);
        final EditText other = edit(c, "Other delimiter", "");
        final Spinner qual = spinner(c, new String[]{"Text qualifier: \"", "Text qualifier: '", "Text qualifier: none"});
        final EditText breaks = edit(c, "Fixed width break positions, e.g. 5,12", "");
        final EditText dest = edit(c, "Destination", Sheet.cellRef(r0, col));
        final TextView preview = new TextView(c);
        preview.setTextSize(12);
        preview.setTypeface(Typeface.MONOSPACE);
        final LinearLayout fmtBox = new LinearLayout(c);
        fmtBox.setOrientation(LinearLayout.VERTICAL);
        final List<Spinner> fmts = new ArrayList<>();
        final DataOps.SplitSpec[] spec = {new DataOps.SplitSpec()};
        final Runnable[] refresh = new Runnable[1];
        final boolean[] busy = {false};
        refresh[0] = () -> {
            if (busy[0]) return;
            DataOps.SplitSpec s = new DataOps.SplitSpec();
            s.fixed = fixed.isChecked();
            s.tab = tab.isChecked();
            s.semicolon = semi.isChecked();
            s.comma = comma.isChecked();
            s.space = space.isChecked();
            s.other = other.getText().toString();
            s.consecutive = cons.isChecked();
            s.qualifier = qual.getSelectedItemPosition() == 0 ? '"' : qual.getSelectedItemPosition() == 1 ? '\'' : 0;
            List<Integer> br = new ArrayList<>();
            for (String p : breaks.getText().toString().split("[,\\s]+")) {
                try {
                    if (!p.isEmpty()) br.add(Integer.parseInt(p));
                } catch (NumberFormatException ignored) {
                    // ignore a half-typed number
                }
            }
            s.breaks = new int[br.size()];
            for (int i = 0; i < s.breaks.length; i++) s.breaks[i] = br.get(i);
            int width = DataOps.splitWidth(sh, col, r0, Math.min(r1, r0 + 400), s);
            int[] old = new int[fmts.size()];
            for (int i = 0; i < old.length; i++) old[i] = fmts.get(i).getSelectedItemPosition();
            fmtBox.removeAllViews();
            fmts.clear();
            s.colFormat = new int[Math.min(width, 60)];
            for (int i = 0; i < Math.min(width, 60); i++) {
                Spinner sp = spinner(c, COL_FMT);
                if (i < old.length) sp.setSelection(old[i]);
                fmts.add(sp);
                fmtBox.addView(label(c, "Column " + (i + 1) + " format", false));
                fmtBox.addView(sp);
            }
            StringBuilder sb = new StringBuilder();
            for (int r = r0; r <= Math.min(r1, r0 + 4); r++) {
                sb.append(join(" | ", DataOps.split(sh.get(r, col).displayText(), s).toArray(new String[0]))).append('\n');
            }
            preview.setText(sb.toString());
            spec[0] = s;
        };
        TextWatcher tw = new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int d) {
            }

            public void onTextChanged(CharSequence s, int a, int b, int d) {
            }

            public void afterTextChanged(Editable e) {
                refresh[0].run();
            }
        };
        other.addTextChangedListener(tw);
        breaks.addTextChangedListener(tw);
        CompoundListener cl = new CompoundListener(refresh);
        for (CheckBox cb : new CheckBox[]{tab, semi, comma, space, cons}) cb.setOnCheckedChangeListener(cl);
        delim.setOnCheckedChangeListener(cl);
        qual.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                refresh[0].run();
            }

            public void onNothingSelected(AdapterView<?> p) {
            }
        });
        LinearLayout box = column(c);
        box.addView(label(c, "Split " + rangeText(new int[]{r0, col, r1, col}), true));
        box.addView(rg);
        box.addView(tab);
        box.addView(semi);
        box.addView(comma);
        box.addView(space);
        box.addView(other);
        box.addView(cons);
        box.addView(qual);
        box.addView(breaks);
        box.addView(label(c, "Preview", true));
        box.addView(preview);
        box.addView(label(c, "Destination", true));
        box.addView(dest);
        box.addView(fmtBox);
        refresh[0].run();
        new AlertDialog.Builder(c).setTitle("Text to columns").setView(scroll(box)).setPositiveButton("Finish", (d, w) -> {
            refresh[0].run();
            DataOps.SplitSpec s = spec[0];
            for (int i = 0; i < fmts.size(); i++) s.colFormat[i] = fmts.get(i).getSelectedItemPosition();
            int[] dd = parseRange(dest.getText().toString());
            if (dd == null) {
                h.toast("Enter a destination cell");
                return;
            }
            final int dr = dd[0], dc = dd[1];
            Runnable run = () -> {
                h.before(false);
                h.changed(false);
                int n = DataOps.textToColumns(sh, col, r0, r1, dr, dc, s);
                h.changed(false);
                h.select(dr, dc, dr + (r1 - r0), dc + Math.max(0, n - 1));
            };
            if (DataOps.splitOverwrites(sh, col, r0, r1, dr, dc, s)) {
                new AlertDialog.Builder(c).setMessage("There is already data here. Do you want to replace it?")
                        .setPositiveButton("Replace", (dd2, ww) -> run.run()).setNegativeButton("Cancel", null).show();
            } else {
                run.run();
            }
        }).setNegativeButton("Cancel", null).show();
    }

    private static final class CompoundListener implements android.widget.CompoundButton.OnCheckedChangeListener {
        private final Runnable[] r;

        CompoundListener(Runnable[] r) {
            this.r = r;
        }

        @Override
        public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
            r[0].run();
        }
    }

    // ================= data validation =================

    private static final String[] V_TYPES = {"Any value", "Whole number", "Decimal", "List", "Date", "Time", "Text length", "Custom"};
    private static final String[] V_OPS = {"between", "not between", "equal to", "not equal to", "greater than", "less than",
            "greater than or equal to", "less than or equal to"};

    public static void validationDialog(final Host h) {
        final Context c = h.ctx();
        final Sheet sh = h.sheet();
        final List<int[]> target = new ArrayList<>(h.selection());
        if (target.isEmpty()) target.add(new int[]{h.activeRow(), h.activeCol(), h.activeRow(), h.activeCol()});
        DataValidation cur = sh.validationAt(target.get(0)[0], target.get(0)[1]);
        final DataValidation v = cur == null ? new DataValidation() : cur.copy();
        final Spinner type = spinner(c, V_TYPES), op = spinner(c, V_OPS), style = spinner(c, new String[]{"Stop", "Warning", "Information"});
        type.setSelection(v.type);
        op.setSelection(v.op);
        style.setSelection(v.errorStyle);
        final CheckBox blank = check(c, "Ignore blank", v.allowBlank), drop = check(c, "In-cell dropdown", v.dropdown);
        final TextView l1 = label(c, "Minimum", false), l2 = label(c, "Maximum", false);
        final EditText f1 = edit(c, "", v.f1), f2 = edit(c, "", v.f2);
        final CheckBox showIn = check(c, "Show input message when cell is selected", v.showInput);
        final EditText inT = edit(c, "Title", v.inTitle), inM = edit(c, "Input message", v.inMsg);
        final CheckBox showErr = check(c, "Show error alert after invalid data is entered", cur == null || v.showError);
        final EditText erT = edit(c, "Title", v.errTitle), erM = edit(c, "Error message", v.errMsg);
        final Runnable adapt = () -> {
            int t = type.getSelectedItemPosition(), o = op.getSelectedItemPosition();
            boolean none = t == DataValidation.T_ANY, list = t == DataValidation.T_LIST, custom = t == DataValidation.T_CUSTOM;
            op.setVisibility(none || list || custom ? View.GONE : View.VISIBLE);
            drop.setVisibility(list ? View.VISIBLE : View.GONE);
            blank.setVisibility(none ? View.GONE : View.VISIBLE);
            boolean two = !(none || list || custom) && o < 2;
            l1.setVisibility(none ? View.GONE : View.VISIBLE);
            f1.setVisibility(none ? View.GONE : View.VISIBLE);
            l2.setVisibility(two ? View.VISIBLE : View.GONE);
            f2.setVisibility(two ? View.VISIBLE : View.GONE);
            l1.setText(list ? "Source (a,b,c or =$A$1:$A$9)" : custom ? "Formula (e.g. =COUNTIF($A:$A,A1)=1)"
                    : two ? "Minimum" : "Value");
            if (t == DataValidation.T_DATE) f1.setHint("2025-01-31");
            else if (t == DataValidation.T_TIME) f1.setHint("09:00");
            else f1.setHint("number or =formula");
        };
        AdapterView.OnItemSelectedListener sel = new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View vw, int pos, long id) {
                adapt.run();
            }

            public void onNothingSelected(AdapterView<?> p) {
            }
        };
        type.setOnItemSelectedListener(sel);
        op.setOnItemSelectedListener(sel);
        LinearLayout box = column(c);
        box.addView(label(c, "Settings for " + rangeText(target.get(0)) + (target.size() > 1 ? " +" + (target.size() - 1) : ""), true));
        box.addView(label(c, "Allow", false));
        box.addView(type);
        box.addView(op);
        box.addView(blank);
        box.addView(drop);
        box.addView(l1);
        box.addView(f1);
        box.addView(l2);
        box.addView(f2);
        box.addView(label(c, "Input message", true));
        box.addView(showIn);
        box.addView(inT);
        box.addView(inM);
        box.addView(label(c, "Error alert", true));
        box.addView(showErr);
        box.addView(style);
        box.addView(erT);
        box.addView(erM);
        adapt.run();
        AlertDialog.Builder b = new AlertDialog.Builder(c).setTitle("Data validation").setView(scroll(box))
                .setPositiveButton("OK", (d, w) -> {
                    v.type = type.getSelectedItemPosition();
                    v.op = op.getSelectedItemPosition();
                    v.allowBlank = blank.isChecked();
                    v.dropdown = drop.isChecked();
                    v.f1 = f1.getText().toString().trim();
                    v.f2 = f2.getText().toString().trim();
                    if (v.type == DataValidation.T_CUSTOM && !v.f1.isEmpty() && !v.f1.startsWith("=")) v.f1 = "=" + v.f1;
                    v.showInput = showIn.isChecked();
                    v.inTitle = inT.getText().toString();
                    v.inMsg = inM.getText().toString();
                    v.showError = showErr.isChecked();
                    v.errorStyle = style.getSelectedItemPosition();
                    v.errTitle = erT.getText().toString();
                    v.errMsg = erM.getText().toString();
                    if (v.type != DataValidation.T_ANY && v.f1.isEmpty()) {
                        h.toast("Enter the value, list or formula to check against");
                        return;
                    }
                    h.before(false);
                    DataOps.setValidation(sh, v, target);
                    h.changed(false);
                })
                .setNegativeButton("Cancel", null);
        b.setNeutralButton("Clear all", (d, w) -> {
            h.before(false);
            DataOps.clearValidation(sh, target);
            h.changed(false);
        });
        b.show();
    }

    /** Marks every cell of the sheet that breaks its validation rule. */
    public static void circleInvalid(Host h) {
        h.changed(false);
        List<int[]> bad = DataOps.invalidCells(h.workbook(), h.engine(), h.sheet());
        h.circles(bad);
        h.toast(bad.isEmpty() ? "No invalid data found" : bad.size() + " invalid cell" + (bad.size() == 1 ? "" : "s") + " circled");
    }

    /** Shows the allowed values of a list cell and returns the pick through done. */
    public static void pickFromList(Host h, final int row, final int col, final java.util.function.Consumer<String> done) {
        Sheet sh = h.sheet();
        DataValidation v = sh.validationAt(row, col);
        if (v == null) return;
        List<String> items = v.listItems(h.workbook(), h.engine(), sh, row, col);
        if (items.isEmpty()) {
            h.toast("The list is empty");
            return;
        }
        final String[] arr = items.toArray(new String[0]);
        new AlertDialog.Builder(h.ctx()).setItems(arr, (d, which) -> done.accept(arr[which])).show();
    }

    // ================= subtotal =================

    private static final String[] SUB_NAMES = {"Sum", "Count", "Average", "Max", "Min", "Product", "Count Numbers", "StdDev", "StdDevp", "Var", "Varp"};
    private static final int[] SUB_CODES = {9, 3, 1, 4, 5, 6, 2, 7, 8, 10, 11};

    public static void subtotalDialog(final Host h) {
        final Context c = h.ctx();
        final Sheet sh = h.sheet();
        final int[] b = blockOf(h);
        if (b[2] <= b[0]) {
            h.toast("Select a table with a header row and some data");
            return;
        }
        String[] names = new String[b[3] - b[1] + 1];
        for (int i = 0; i < names.length; i++) names[i] = headerOf(sh, b[0], b[1] + i, true);
        final Spinner at = spinner(c, names), fn = spinner(c, SUB_NAMES);
        at.setSelection(Math.max(0, Math.min(h.activeCol(), b[3]) - b[1]));
        final List<CheckBox> cols = new ArrayList<>();
        LinearLayout box = column(c);
        box.addView(label(c, "Subtotal " + rangeText(b) + " (first row = headers)", true));
        box.addView(label(c, "At each change in", false));
        box.addView(at);
        box.addView(label(c, "Use function", false));
        box.addView(fn);
        box.addView(label(c, "Add subtotal to", false));
        for (int i = 0; i < names.length; i++) {
            Cell first = sh.get(Math.min(b[0] + 1, b[2]), b[1] + i);
            CheckBox cb = check(c, names[i], first.isNumeric && !first.isBool && !first.isEmpty());
            cols.add(cb);
            box.addView(cb);
        }
        final CheckBox replace = check(c, "Replace current subtotals", true), below = check(c, "Summary below data", true),
                grand = check(c, "Grand total", true), sortFirst = check(c, "Sort the data by the chosen column first", true);
        box.addView(replace);
        box.addView(below);
        box.addView(grand);
        box.addView(sortFirst);
        new AlertDialog.Builder(c).setTitle("Subtotal").setView(scroll(box))
                .setPositiveButton("OK", (d, w) -> {
                    List<Integer> cs = new ArrayList<>();
                    for (int i = 0; i < cols.size(); i++) if (cols.get(i).isChecked()) cs.add(b[1] + i);
                    if (cs.isEmpty()) {
                        h.toast("Pick at least one column to subtotal");
                        return;
                    }
                    int[] arr = new int[cs.size()];
                    for (int i = 0; i < arr.length; i++) arr[i] = cs.get(i);
                    int groupCol = b[1] + at.getSelectedItemPosition();
                    h.before(true);
                    h.changed(false);
                    int last = b[2];
                    if (replace.isChecked()) last = DataOps.removeSubtotals(h.workbook(), sh, b[0], b[1], b[2], b[3])[0];
                    if (sortFirst.isChecked()) {
                        List<DataOps.SortKey> ks = new ArrayList<>();
                        ks.add(new DataOps.SortKey(groupCol, true));
                        String err = DataOps.sort(sh, b[0], b[1], last, b[3], ks, true, false);
                        if (err != null) h.toast(err);
                    }
                    h.changed(false);
                    int g = DataOps.subtotal(h.workbook(), sh, b[0], b[1], last, b[3], groupCol, SUB_CODES[fn.getSelectedItemPosition()],
                            arr, false, below.isChecked(), grand.isChecked());
                    h.changed(true);
                    h.toast(g < 0 ? "Nothing to subtotal" : g + " group" + (g == 1 ? "" : "s") + " subtotalled");
                })
                .setNegativeButton("Cancel", null)
                .setNeutralButton("Remove all", (d, w) -> {
                    h.before(true);
                    DataOps.removeSubtotals(h.workbook(), sh, b[0], b[1], b[2], b[3]);
                    h.changed(true);
                }).show();
    }
}
