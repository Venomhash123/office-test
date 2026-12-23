package com.officelite.app.sheet;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import com.officelite.app.core.ChartMath;
import com.officelite.app.core.FloatObj;
import com.officelite.app.core.Sheet;
import com.officelite.app.core.Sparkline;
import com.officelite.app.core.Workbook;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Dialogs of the Charts tab: insert a chart from the selection, chart settings, series options, sparklines. */
public final class ChartDialogs {
    private ChartDialogs() {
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

    private static EditText number(Context c, String hint, String text) {
        EditText e = edit(c, hint, text);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        return e;
    }

    private static Spinner spinner(Context c, String[] items, int sel) {
        Spinner s = new Spinner(c);
        s.setAdapter(new ArrayAdapter<>(c, android.R.layout.simple_spinner_dropdown_item, items));
        s.setSelection(Math.max(0, Math.min(items.length - 1, sel)));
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

    private static double parse(String s, double def) {
        try {
            String t = s.trim();
            if (t.isEmpty()) return def;
            return Double.parseDouble(t);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static String num(double d) {
        if (Double.isNaN(d)) return "";
        if (d == Math.rint(d) && Math.abs(d) < 1e15) return String.valueOf((long) d);
        return String.format(Locale.US, "%s", d);
    }

    private static void colorButton(final Context c, final Button b, final int[] holder, final String title) {
        b.setAllCaps(false);
        b.setText(holder[0] == 0 ? "Automatic" : String.format(Locale.US, "#%06X", holder[0] & 0xFFFFFF));
        if (holder[0] != 0) b.setBackgroundColor(holder[0]);
        b.setOnClickListener(v -> FormatDialogs.pickColor(c, title, "Automatic", argb -> {
            holder[0] = argb;
            b.setText(argb == 0 ? "Automatic" : String.format(Locale.US, "#%06X", argb & 0xFFFFFF));
            if (argb != 0) b.setBackgroundColor(argb);
        }));
    }

    // ================= insert chart =================

    private static int nextNo(Sheet s, String prefix) {
        int n = 1;
        while (true) {
            String name = prefix + " " + n;
            boolean used = false;
            for (FloatObj o : s.floats) if (o.name.equals(name)) used = true;
            if (!used) return n;
            n++;
        }
    }

    /** Makes a chart of the selection (or the data region around the active cell) and puts it on the sheet. */
    public static void insert(final DataDialogs.Host h, final int type) {
        Sheet s = h.sheet();
        int[] blk = DataDialogs.blockOf(h);
        if (blk == null || (blk[0] == blk[2] && blk[1] == blk[3] && s.get(blk[0], blk[1]).displayText().isEmpty())) {
            h.toast("Select the cells to chart first");
            return;
        }
        h.before(false);
        FloatObj o = new FloatObj();
        o.kind = FloatObj.CHART;
        o.ctype = type;
        o.name = "Chart " + nextNo(s, "Chart");
        o.setRange(h.workbook(), s, blk);
        if (o.cats.isEmpty() || o.data.isEmpty()) {
            h.toast("Nothing to chart in that range. Select labels and numbers.");
            return;
        }
        if (type == FloatObj.PIE || type == FloatObj.DOUGHNUT) o.legend = 2;
        // place it to the right of the data, or below it when that would leave the sheet
        o.row = Math.max(0, blk[0]);
        o.col = Math.min(s.colCount - 1, blk[3] + 2);
        o.offX = 0;
        o.offY = 0;
        s.floats.add(o);
        h.changed(false);
        h.toast("Chart added. Tap it to select, drag to move, drag the corner to resize, long-press for settings.");
    }

    public static void insertMenu(final DataDialogs.Host h) {
        new AlertDialog.Builder(h.ctx()).setTitle("Insert chart").setItems(FloatObj.CHART_TYPES, (d, w) -> insert(h, w)).show();
    }

    // ================= chart settings =================

    private static final String[] LEGEND_NAMES = FloatObj.LEGEND_NAMES;

    /** Menu shown on a long press of a chart made from cells. */
    public static void menu(final DataDialogs.Host h, final FloatObj o) {
        final String[] items = {"Chart settings\u2026", "Series options\u2026", "Change chart type\u2026", "Delete chart"};
        new AlertDialog.Builder(h.ctx()).setTitle(o.name).setItems(items, (d, w) -> {
            if (w == 0) settings(h, o);
            else if (w == 1) seriesList(h, o);
            else if (w == 2) {
                new AlertDialog.Builder(h.ctx()).setTitle("Chart type").setItems(FloatObj.CHART_TYPES, (d2, t) -> {
                    h.before(false);
                    o.ctype = t;
                    o.refreshRange(h.workbook(), h.sheet());
                    h.changed(false);
                }).show();
            } else {
                h.before(false);
                h.sheet().floats.remove(o);
                h.changed(false);
            }
        }).show();
    }

    /** The chart selected on the sheet, or the first chart made from cells. */
    public static void settingsOfSelected(DataDialogs.Host h, FloatObj selected) {
        FloatObj o = selected;
        if (o == null || o.kind != FloatObj.CHART || !o.isRangeChart()) {
            o = null;
            for (FloatObj f : h.sheet().floats) if (f.isRangeChart()) {
                o = f;
                break;
            }
        }
        if (o == null) {
            h.toast("Tap a chart on the sheet first (or insert one from the selection)");
            return;
        }
        settings(h, o);
    }

    public static void settings(final DataDialogs.Host h, final FloatObj o) {
        final Context c = h.ctx();
        final Workbook wb = h.workbook();
        final LinearLayout box = column(c);
        box.addView(label(c, "Chart type", true));
        final Spinner type = spinner(c, FloatObj.CHART_TYPES, o.ctype);
        box.addView(type);
        box.addView(label(c, "Chart title", true));
        final EditText title = edit(c, "No title", o.title);
        box.addView(title);
        box.addView(label(c, "Data range" + (o.srcSheet.isEmpty() ? "" : " (sheet " + o.srcSheet + ")"), true));
        final EditText range = edit(c, "e.g. A1:D6", o.range == null ? "" : DataDialogs.rangeText(o.range));
        box.addView(range);
        final CheckBox byRows = check(c, "Series in rows (otherwise in columns)", o.byRows);
        final CheckBox hdrRow = check(c, "First row holds names / labels", o.hdrRow);
        final CheckBox hdrCol = check(c, "First column holds names / labels", o.hdrCol);
        box.addView(byRows);
        box.addView(hdrRow);
        box.addView(hdrCol);
        box.addView(label(c, "Legend", true));
        final Spinner legend = spinner(c, LEGEND_NAMES, o.legend);
        box.addView(legend);
        final CheckBox labels = check(c, "Data labels", o.dataLabels);
        final CheckBox grid = check(c, "Gridlines", o.gridlines);
        box.addView(labels);
        box.addView(grid);
        box.addView(label(c, "Axes", true));
        final EditText xt = edit(c, "Horizontal axis title", o.xTitle);
        final EditText yt = edit(c, "Vertical axis title", o.yTitle);
        box.addView(xt);
        box.addView(yt);
        LinearLayout mm = new LinearLayout(c);
        mm.setOrientation(LinearLayout.HORIZONTAL);
        final EditText ymin = number(c, "Axis min (auto)", num(o.yMin));
        final EditText ymax = number(c, "Axis max (auto)", num(o.yMax));
        mm.addView(ymin, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        mm.addView(ymax, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        box.addView(mm);
        Button series = new Button(c);
        series.setAllCaps(false);
        series.setText("Series options (colour, trendline, error bars, combo)\u2026");
        series.setOnClickListener(v -> seriesList(h, o));
        box.addView(series);
        final AlertDialog d = new AlertDialog.Builder(c).setTitle(o.name.isEmpty() ? "Chart settings" : o.name).setView(scroll(box))
                .setNegativeButton("Cancel", null).setPositiveButton("OK", null).create();
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int[] r = DataDialogs.parseRange(range.getText().toString());
            if (r == null) {
                h.toast("Enter a valid range such as A1:D6");
                return;
            }
            h.before(false);
            o.ctype = type.getSelectedItemPosition();
            o.title = title.getText().toString().trim();
            o.range = r;
            o.byRows = byRows.isChecked();
            o.hdrRow = hdrRow.isChecked();
            o.hdrCol = hdrCol.isChecked();
            o.legend = legend.getSelectedItemPosition();
            o.dataLabels = labels.isChecked();
            o.gridlines = grid.isChecked();
            o.xTitle = xt.getText().toString().trim();
            o.yTitle = yt.getText().toString().trim();
            o.yMin = parse(ymin.getText().toString(), Double.NaN);
            o.yMax = parse(ymax.getText().toString(), Double.NaN);
            o.refreshRange(wb, h.sheet());
            o.seenVersion = -1;
            h.changed(false);
            d.dismiss();
        });
    }

    // ================= series options =================

    public static void seriesList(final DataDialogs.Host h, final FloatObj o) {
        if (o.series.isEmpty()) {
            h.toast("This chart has no series");
            return;
        }
        String[] names = o.series.toArray(new String[0]);
        new AlertDialog.Builder(h.ctx()).setTitle("Series").setItems(names, (d, i) -> series(h, o, i)).setNegativeButton("Close", null).show();
    }

    private static final String[] COMBO_TYPES = {"Automatic", "Column", "Line", "Area"};
    private static final int[] COMBO_IDS = {-1, FloatObj.COLUMN, FloatObj.LINE, FloatObj.AREA};

    private static void series(final DataDialogs.Host h, final FloatObj o, final int idx) {
        final Context c = h.ctx();
        final FloatObj.SeriesOpt so = o.sopt(idx);
        final LinearLayout box = column(c);
        final boolean pie = o.ctype == FloatObj.PIE || o.ctype == FloatObj.DOUGHNUT;
        Spinner comboType = null;
        CheckBox sec = null;
        if (o.ctype == FloatObj.COMBO) {
            box.addView(label(c, "Chart type of this series", true));
            int sel = 0;
            for (int i = 0; i < COMBO_IDS.length; i++) if (COMBO_IDS[i] == so.type) sel = i;
            comboType = spinner(c, COMBO_TYPES, sel);
            box.addView(comboType);
        }
        if (o.ctype != FloatObj.BAR && !pie && o.ctype != FloatObj.SCATTER) {
            sec = check(c, "Secondary axis (right side)", so.secondary);
            box.addView(sec);
        }
        final int[] color = {so.color};
        box.addView(label(c, "Colour", true));
        Button cb = new Button(c);
        colorButton(c, cb, color, "Series colour");
        box.addView(cb);
        Spinner trend = null, err = null;
        EditText order = null, eval = null;
        CheckBox eq = null;
        if (!pie) {
            box.addView(label(c, "Trendline", true));
            trend = spinner(c, ChartMath.TREND_NAMES, so.trend);
            box.addView(trend);
            order = number(c, "Order (polynomial) / period (moving average)", String.valueOf(so.trendN));
            box.addView(order);
            eq = check(c, "Show equation and R\u00b2 on chart", so.trendEq);
            box.addView(eq);
            box.addView(label(c, "Error bars", true));
            err = spinner(c, ChartMath.ERR_NAMES, so.errType);
            box.addView(err);
            eval = number(c, "Value (fixed amount, percent or multiple)", num(so.errVal));
            box.addView(eval);
        }
        final Spinner fComboType = comboType, fTrend = trend, fErr = err;
        final CheckBox fSec = sec, fEq = eq;
        final EditText fOrder = order, fEval = eval;
        final AlertDialog d = new AlertDialog.Builder(c).setTitle(o.series.get(idx)).setView(scroll(box))
                .setNegativeButton("Cancel", null).setPositiveButton("OK", null).create();
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            h.before(false);
            if (fComboType != null) so.type = COMBO_IDS[fComboType.getSelectedItemPosition()];
            if (fSec != null) so.secondary = fSec.isChecked();
            so.color = color[0];
            if (fTrend != null) {
                so.trend = fTrend.getSelectedItemPosition();
                so.trendN = (int) Math.max(2, Math.min(6 + (so.trend == ChartMath.T_MOVING ? 50 : 0), parse(fOrder.getText().toString(), 2)));
                so.trendEq = fEq.isChecked();
                so.errType = fErr.getSelectedItemPosition();
                so.errVal = parse(fEval.getText().toString(), 1);
            }
            h.changed(false);
            d.dismiss();
        });
    }

    // ================= sparklines =================

    public static void sparklines(final DataDialogs.Host h) {
        final Sheet s = h.sheet();
        final List<String> items = new ArrayList<>();
        items.add("New sparklines from the selection\u2026");
        for (Sparkline sp : s.sparklines) {
            items.add(Sparkline.TYPE_NAMES[sp.type] + "  " + DataDialogs.rangeText(sp.loc) + "  \u2190  " + DataDialogs.rangeText(sp.data));
        }
        new AlertDialog.Builder(h.ctx()).setTitle("Sparklines").setItems(items.toArray(new String[0]), (d, w) -> {
            if (w == 0) editSparkline(h, null);
            else editSparkline(h, s.sparklines.get(w - 1));
        }).setNegativeButton("Close", null).show();
    }

    /** Quick insert: type from a menu, data = selection, location = the column to its right (or row below for a single row). */
    public static void quickSparkline(final DataDialogs.Host h, final int type) {
        Sparkline sp = new Sparkline();
        sp.type = type;
        int[] blk = selectionOnly(h);
        sp.data = blk;
        sp.loc = defaultLocation(h.sheet(), blk);
        h.before(false);
        h.sheet().sparklines.add(sp);
        h.changed(false);
        h.toast("Sparklines added in " + DataDialogs.rangeText(sp.loc) + ". Tap Charts > Sparklines to edit.");
    }

    private static int[] selectionOnly(DataDialogs.Host h) {
        List<int[]> sel = h.selection();
        int[] r = sel.isEmpty() ? new int[]{h.activeRow(), h.activeCol(), h.activeRow(), h.activeCol()} : sel.get(0).clone();
        return r;
    }

    private static int[] defaultLocation(Sheet s, int[] data) {
        int rows = data[2] - data[0] + 1, cols = data[3] - data[1] + 1;
        int c = Math.min(s.colCount - 1, data[3] + 1);
        if (rows == 1 && cols > 1) return new int[]{data[0], c, data[0], c};
        return new int[]{data[0], c, data[2], c};
    }

    private static void editSparkline(final DataDialogs.Host h, final Sparkline existing) {
        final Context c = h.ctx();
        final Sparkline sp = existing != null ? existing : new Sparkline();
        if (existing == null) {
            sp.data = selectionOnly(h);
            sp.loc = defaultLocation(h.sheet(), sp.data);
        }
        final LinearLayout box = column(c);
        box.addView(label(c, "Type", true));
        final Spinner type = spinner(c, Sparkline.TYPE_NAMES, sp.type);
        box.addView(type);
        box.addView(label(c, "Data range", true));
        final EditText data = edit(c, "e.g. B2:G5", DataDialogs.rangeText(sp.data));
        box.addView(data);
        box.addView(label(c, "Location range (cells that show the sparklines)", true));
        final EditText loc = edit(c, "e.g. H2:H5", DataDialogs.rangeText(sp.loc));
        box.addView(loc);
        box.addView(label(c, "Show", true));
        final CheckBox markers = check(c, "Markers (line)", sp.markers);
        final CheckBox high = check(c, "High point", sp.high);
        final CheckBox low = check(c, "Low point", sp.low);
        final CheckBox first = check(c, "First point", sp.first);
        final CheckBox last = check(c, "Last point", sp.last);
        final CheckBox neg = check(c, "Negative points", sp.negative);
        final CheckBox same = check(c, "Same scale for all sparklines of this group", sp.sameScale);
        box.addView(markers);
        box.addView(high);
        box.addView(low);
        box.addView(first);
        box.addView(last);
        box.addView(neg);
        box.addView(same);
        final int[] col = {sp.color}, ncol = {sp.negColor}, mcol = {sp.markColor};
        box.addView(label(c, "Colour", true));
        Button b1 = new Button(c);
        colorButton(c, b1, col, "Sparkline colour");
        box.addView(b1);
        box.addView(label(c, "Negative colour", true));
        Button b2 = new Button(c);
        colorButton(c, b2, ncol, "Negative colour");
        box.addView(b2);
        box.addView(label(c, "Colour of high / low / first / last points", true));
        Button b3 = new Button(c);
        colorButton(c, b3, mcol, "Marker colour");
        box.addView(b3);
        AlertDialog.Builder b = new AlertDialog.Builder(c).setTitle(existing == null ? "New sparklines" : "Edit sparklines").setView(scroll(box))
                .setNegativeButton("Cancel", null).setPositiveButton("OK", null);
        if (existing != null) {
            b.setNeutralButton("Delete", (d, w) -> {
                h.before(false);
                h.sheet().sparklines.remove(existing);
                h.changed(false);
            });
        }
        final AlertDialog d = b.create();
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int[] dr = DataDialogs.parseRange(data.getText().toString()), lr = DataDialogs.parseRange(loc.getText().toString());
            if (dr == null || lr == null) {
                h.toast("Enter valid ranges such as B2:G5 and H2:H5");
                return;
            }
            h.before(false);
            sp.type = type.getSelectedItemPosition();
            sp.data = dr;
            sp.loc = lr;
            sp.markers = markers.isChecked();
            sp.high = high.isChecked();
            sp.low = low.isChecked();
            sp.first = first.isChecked();
            sp.last = last.isChecked();
            sp.negative = neg.isChecked();
            sp.sameScale = same.isChecked();
            sp.color = col[0] == 0 ? 0xFF376092 : col[0];
            sp.negColor = ncol[0] == 0 ? 0xFFD00000 : ncol[0];
            sp.markColor = mcol[0] == 0 ? 0xFFD00000 : mcol[0];
            if (existing == null) h.sheet().sparklines.add(sp);
            h.changed(false);
            d.dismiss();
        });
    }

    public static void clearSparklines(final DataDialogs.Host h) {
        final int[] sel = selectionOnly(h);
        final List<Sparkline> hit = new ArrayList<>();
        for (Sparkline sp : h.sheet().sparklines) {
            if (sp.loc[0] <= sel[2] && sp.loc[2] >= sel[0] && sp.loc[1] <= sel[3] && sp.loc[3] >= sel[1]) hit.add(sp);
        }
        if (hit.isEmpty()) {
            h.toast("No sparklines in the selected cells");
            return;
        }
        h.before(false);
        h.sheet().sparklines.removeAll(hit);
        h.changed(false);
    }
}
