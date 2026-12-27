package com.officelite.app.sheet;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.officelite.app.core.Cell;
import com.officelite.app.core.CellFormat;
import com.officelite.app.core.CellStyles;
import com.officelite.app.core.NumFmt;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Dialogs for the formatting tools: colours, fonts, orientation, borders, number formats, cell styles. */
public final class FormatDialogs {
    private FormatDialogs() {
    }

    public interface Op {
        void apply(Cell c);
    }

    public interface Host {
        Context ctx();

        /** The active cell (never null). */
        Cell active();

        /** Applies op to every selected cell (and column/row styles for whole columns/rows). */
        void apply(Op op);

        /** Applies a border to the selection. where: see BORDER_* constants. */
        void borders(int where, int style, int color);

        void toast(String s);

        /** Re-applies a redefined named style to every cell linked to it (all sheets). */
        void restyle(String name, Cell template);
    }

    public interface ColorCb {
        void onColor(int argb);
    }

    // ---------------- helpers ----------------

    private static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    private static int mixWhite(int rgb, double t) {
        int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
        r = (int) Math.round(r + (255 - r) * t);
        g = (int) Math.round(g + (255 - g) * t);
        b = (int) Math.round(b + (255 - b) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static int mixBlack(int rgb, double t) {
        int r = (int) Math.round(((rgb >> 16) & 255) * (1 - t));
        int g = (int) Math.round(((rgb >> 8) & 255) * (1 - t));
        int b = (int) Math.round((rgb & 255) * (1 - t));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static EditText input(Context c, String initial, int type) {
        EditText e = new EditText(c);
        e.setInputType(type);
        e.setText(initial);
        e.setSingleLine(true);
        e.setSelection(initial.length());
        return e;
    }

    private static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        int p = dp(c, 16);
        l.setPadding(p, dp(c, 8), p, 0);
        return l;
    }

    // ---------------- colour palette ----------------

    private static final int[] THEME = {0xFFFFFF, 0x000000, 0xE7E6E6, 0x44546A, 0x4472C4, 0xED7D31, 0xA5A5A5,
            0xFFC000, 0x5B9BD5, 0x70AD47};
    private static final int[] STANDARD = {0xC00000, 0xFF0000, 0xFFC000, 0xFFFF00, 0x92D050, 0x00B050, 0x00B0F0,
            0x0070C0, 0x002060, 0x7030A0};

    private static View swatch(final Context c, int argb, final AlertDialog[] dlg, final ColorCb cb) {
        View v = new View(c);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(c, 30), dp(c, 26));
        lp.setMargins(dp(c, 1), dp(c, 1), dp(c, 1), dp(c, 1));
        v.setLayoutParams(lp);
        GradientDrawable g = new GradientDrawable();
        g.setColor(argb);
        g.setStroke(dp(c, 1), 0xFF9E9E9E);
        v.setBackground(g);
        final int col = argb;
        v.setOnClickListener(x -> {
            if (dlg[0] != null) dlg[0].dismiss();
            cb.onColor(col);
        });
        return v;
    }

    private static LinearLayout swatchRow(Context c) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        return r;
    }

    /**
     * Full colour picker: Office-style theme palette (10 columns x 6 shades), standard colours, a hex field.
     * noneLabel (e.g. "No fill" / "Automatic") delivers 0.
     */
    public static void pickColor(final Context c, String title, String noneLabel, final ColorCb cb) {
        final AlertDialog[] dlg = new AlertDialog[1];
        LinearLayout col = column(c);
        Button none = new Button(c);
        none.setText(noneLabel);
        none.setAllCaps(false);
        none.setOnClickListener(v -> {
            dlg[0].dismiss();
            cb.onColor(0);
        });
        col.addView(none);

        TextView t1 = new TextView(c);
        t1.setText("Theme colours");
        t1.setPadding(0, dp(c, 8), 0, dp(c, 4));
        col.addView(t1);
        LinearLayout base = swatchRow(c);
        for (int rgb : THEME) base.addView(swatch(c, 0xFF000000 | rgb, dlg, cb));
        col.addView(base);
        double[] lighter = {0.8, 0.6, 0.4};
        for (double t : lighter) {
            LinearLayout r = swatchRow(c);
            for (int rgb : THEME) {
                // white lightens to grey-ish shades like a real theme row; black gets a grey ramp
                int shade = rgb == 0xFFFFFF ? mixBlack(rgb, (1 - t) * 0.5) : rgb == 0x000000 ? mixWhite(rgb, t * 0.75)
                        : mixWhite(rgb, t);
                r.addView(swatch(c, shade, dlg, cb));
            }
            col.addView(r);
        }
        double[] darker = {0.25, 0.5};
        for (double t : darker) {
            LinearLayout r = swatchRow(c);
            for (int rgb : THEME) {
                int shade = rgb == 0xFFFFFF ? mixBlack(rgb, 0.35 + t * 0.5) : rgb == 0x000000 ? mixWhite(rgb, 0.05 + t * 0.1)
                        : mixBlack(rgb, t);
                r.addView(swatch(c, shade, dlg, cb));
            }
            col.addView(r);
        }
        TextView t2 = new TextView(c);
        t2.setText("Standard colours");
        t2.setPadding(0, dp(c, 8), 0, dp(c, 4));
        col.addView(t2);
        LinearLayout std = swatchRow(c);
        for (int rgb : STANDARD) std.addView(swatch(c, 0xFF000000 | rgb, dlg, cb));
        col.addView(std);

        Button hex = new Button(c);
        hex.setText("More colours (hex)\u2026");
        hex.setAllCaps(false);
        hex.setOnClickListener(v -> {
            dlg[0].dismiss();
            final EditText e = input(c, "#", InputType.TYPE_CLASS_TEXT);
            new AlertDialog.Builder(c).setTitle("Hex colour (#RRGGBB)").setView(wrap(c, e))
                    .setPositiveButton("OK", (d, w) -> {
                        String s = e.getText().toString().trim();
                        if (s.startsWith("#")) s = s.substring(1);
                        try {
                            if (s.length() != 6) throw new NumberFormatException();
                            cb.onColor(0xFF000000 | Integer.parseInt(s, 16));
                        } catch (NumberFormatException ex) {
                            Toasts.show(c, "Enter 6 hex digits, e.g. #FF8800");
                        }
                    }).setNegativeButton("Cancel", null).show();
        });
        col.addView(hex);
        ScrollView sv = new ScrollView(c);
        sv.addView(col);
        dlg[0] = new AlertDialog.Builder(c).setTitle(title).setView(sv).setNegativeButton("Cancel", null).show();
    }

    private static View wrap(Context c, View v) {
        LinearLayout l = column(c);
        l.addView(v);
        return l;
    }

    /** Tiny toast shim so this class does not depend on the activity. */
    static final class Toasts {
        static void show(Context c, String s) {
            android.widget.Toast.makeText(c, s, android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    // ---------------- font family ----------------

    public static void pickFont(final Host h) {
        final Context c = h.ctx();
        final String[] fams = FontMap.FAMILIES;
        ArrayAdapter<String> ad = new ArrayAdapter<String>(c, android.R.layout.simple_list_item_1, fams) {
            @Override
            public View getView(int pos, View cv, ViewGroup parent) {
                TextView t = (TextView) super.getView(pos, cv, parent);
                t.setTypeface(FontMap.get(fams[pos], false, false));
                t.setTextSize(18);
                return t;
            }
        };
        new AlertDialog.Builder(c).setTitle("Font").setAdapter(ad, (d, which) -> {
            final String n = which == 0 ? "" : fams[which];
            h.apply(cell -> cell.fontName(n));
        }).show();
    }

    // ---------------- orientation ----------------

    private static final String[] ORIENT_NAMES = {"Horizontal (0\u00B0)", "Angle counterclockwise (45\u00B0)",
            "Vertical text, reads upward (90\u00B0)", "Angle clockwise (\u221245\u00B0)",
            "Vertical text, reads downward (\u221290\u00B0)", "Stacked letters", "Custom angle\u2026"};
    private static final int[] ORIENT_VALUES = {0, 45, 90, 135, 180, 255, -1};

    public static void pickOrientation(final Host h, final Runnable afterChange) {
        final Context c = h.ctx();
        new AlertDialog.Builder(c).setTitle("Orientation").setItems(ORIENT_NAMES, (d, which) -> {
            if (ORIENT_VALUES[which] >= 0) {
                final int rot = ORIENT_VALUES[which];
                h.apply(cell -> cell.rotation(rot));
                afterChange.run();
                return;
            }
            final EditText e = input(c, "0", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED);
            new AlertDialog.Builder(c).setTitle("Angle in degrees (\u221290 to 90)").setView(wrap(c, e))
                    .setPositiveButton("OK", (d2, w) -> {
                        try {
                            int a = Integer.parseInt(e.getText().toString().trim());
                            if (a < -90 || a > 90) throw new NumberFormatException();
                            final int rot = a >= 0 ? a : 90 - a; // negative = clockwise: 90 + |a|
                            h.apply(cell -> cell.rotation(rot));
                            afterChange.run();
                        } catch (NumberFormatException ex) {
                            h.toast("Angle must be between \u221290 and 90");
                        }
                    }).setNegativeButton("Cancel", null).show();
        }).show();
    }

    // ---------------- borders ----------------

    public static final int BORDER_ALL = 0, BORDER_OUTSIDE = 1, BORDER_INSIDE = 2, BORDER_TOP = 3, BORDER_BOTTOM = 4,
            BORDER_LEFT = 5, BORDER_RIGHT = 6, BORDER_NONE = 7;
    private static final String[] BORDER_NAMES = {"All borders", "Outside borders", "Inside borders", "Top border",
            "Bottom border", "Left border", "Right border", "No border"};
    private static final String[] LINE_NAMES = {"Thin", "Medium", "Thick", "Dashed", "Dotted", "Double"};
    private static final int[] LINE_STYLES = {1, 2, 3, 4, 5, 6};

    private static int lineStyle = 1;
    private static int lineColor = 0;

    private static String lineLabel() {
        return "Line: " + LINE_NAMES[lineStyle - 1] + (lineColor == 0 ? ", automatic colour" : ", custom colour");
    }

    public static void borderMenu(final Host h) {
        final Context c = h.ctx();
        LinearLayout col = column(c);
        final TextView label = new TextView(c);
        label.setText(lineLabel());
        label.setTextSize(15);
        col.addView(label);
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button st = new Button(c);
        st.setText("Line style");
        st.setAllCaps(false);
        Button cl = new Button(c);
        cl.setText("Line colour");
        cl.setAllCaps(false);
        row.addView(st, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(cl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        col.addView(row);
        st.setOnClickListener(v -> new AlertDialog.Builder(c).setTitle("Line style")
                .setItems(LINE_NAMES, (d, which) -> {
                    lineStyle = LINE_STYLES[which];
                    label.setText(lineLabel());
                }).show());
        cl.setOnClickListener(v -> pickColor(c, "Line colour", "Automatic", argb -> {
            lineColor = argb;
            label.setText(lineLabel());
        }));
        final AlertDialog[] dlg = new AlertDialog[1];
        for (int i = 0; i < BORDER_NAMES.length; i += 2) {
            LinearLayout r = new LinearLayout(c);
            r.setOrientation(LinearLayout.HORIZONTAL);
            for (int j = i; j < i + 2; j++) {
                final int where = j;
                Button b = new Button(c);
                b.setText(BORDER_NAMES[j]);
                b.setAllCaps(false);
                b.setOnClickListener(v -> {
                    dlg[0].dismiss();
                    h.borders(where, lineStyle, lineColor);
                });
                r.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            }
            col.addView(r);
        }
        ScrollView sv = new ScrollView(c);
        sv.addView(col);
        dlg[0] = new AlertDialog.Builder(c).setTitle("Borders").setView(sv).setNegativeButton("Close", null).show();
    }

    // ---------------- number formats ----------------

    private static final String[] CATEGORIES = {"General", "Number", "Currency", "Date", "Time", "Percentage",
            "Scientific", "Text", "Custom"};
    private static final String[] DATE_CODES = {"dd-mm-yyyy", "dd/mm/yyyy", "mm/dd/yyyy", "yyyy-mm-dd", "d mmm yyyy",
            "dd-mmm-yy", "d mmmm yyyy", "mmmm d, yyyy", "ddd, d mmm yyyy", "dddd", "mmm-yy", "dd-mm-yyyy hh:mm"};
    private static final String[] TIME_CODES = {"h:mm AM/PM", "hh:mm", "hh:mm:ss", "h:mm:ss AM/PM", "[h]:mm:ss",
            "mm:ss", "dd-mm-yyyy hh:mm"};
    private static final String[] SYMBOLS = {"\u20B9", "$", "\u20AC", "\u00A3", "\u00A5", "None"};

    private static double sampleValue(Cell cell) {
        return cell.isNumeric ? cell.computedNumber : 1234.5678;
    }

    private static String preview(double v, String code) {
        try {
            return NumFmt.format(v, code);
        } catch (RuntimeException e) {
            return "(invalid)";
        }
    }

    private static String decimalsCode(int decimals) {
        if (decimals <= 0) return "";
        StringBuilder sb = new StringBuilder(".");
        for (int i = 0; i < decimals; i++) sb.append('0');
        return sb.toString();
    }

    /** Builds the code for the Number / Currency category. symbol null or "" = none. */
    public static String numberCode(String symbol, int decimals, boolean thousands) {
        String body = (thousands ? "#,##0" : "0") + decimalsCode(decimals);
        if (symbol == null || symbol.isEmpty()) return body;
        return "\"" + symbol + "\"" + body;
    }

    public static String percentCode(int decimals) {
        return "0" + decimalsCode(decimals) + "%";
    }

    public static String scientificCode(int decimals) {
        return "0" + decimalsCode(decimals) + "E+00";
    }

    private static void setCode(Host h, final String code) {
        h.apply(cell -> {
            cell.format = CellFormat.CUSTOM;
            cell.numFmt(code);
        });
    }

    private interface DecCb {
        void on(int decimals, boolean thousands);
    }

    private static void askDecimals(Context c, String title, boolean withThousands, final DecCb cb) {
        LinearLayout col = column(c);
        TextView tv = new TextView(c);
        tv.setText("Decimal places (0-10)");
        col.addView(tv);
        final EditText e = input(c, "2", InputType.TYPE_CLASS_NUMBER);
        col.addView(e);
        final CheckBox cbx = new CheckBox(c);
        cbx.setText("Use 1000 separator (,)");
        cbx.setChecked(true);
        if (withThousands) col.addView(cbx);
        new AlertDialog.Builder(c).setTitle(title).setView(col).setPositiveButton("OK", (d, w) -> {
            int n;
            try {
                n = Math.max(0, Math.min(10, Integer.parseInt(e.getText().toString().trim())));
            } catch (NumberFormatException ex) {
                n = 2;
            }
            cb.on(n, cbx.isChecked());
        }).setNegativeButton("Cancel", null).show();
    }

    private static void pickCode(final Host h, String title, final String[] codes) {
        final double v = sampleValue(h.active());
        final String[] labels = new String[codes.length];
        for (int i = 0; i < codes.length; i++) labels[i] = preview(v, codes[i]) + "    [" + codes[i] + "]";
        new AlertDialog.Builder(h.ctx()).setTitle(title).setItems(labels, (d, which) -> setCode(h, codes[which]))
                .show();
    }

    public static void numberFormat(final Host h) {
        final Context c = h.ctx();
        new AlertDialog.Builder(c).setTitle("Number format").setItems(CATEGORIES, (d, which) -> {
            switch (which) {
                case 0:
                    h.apply(cell -> {
                        cell.format = CellFormat.GENERAL;
                        cell.numFmt("");
                    });
                    break;
                case 1:
                    askDecimals(c, "Number", true, (n, th) -> setCode(h, numberCode("", n, th)));
                    break;
                case 2:
                    new AlertDialog.Builder(c).setTitle("Currency symbol").setItems(SYMBOLS, (d2, w2) -> {
                        final String sym = w2 == SYMBOLS.length - 1 ? "" : SYMBOLS[w2];
                        askDecimals(c, "Currency", true, (n, th) -> setCode(h, numberCode(sym, n, th)));
                    }).show();
                    break;
                case 3:
                    pickCode(h, "Date", DATE_CODES);
                    break;
                case 4:
                    pickCode(h, "Time", TIME_CODES);
                    break;
                case 5:
                    askDecimals(c, "Percentage", false, (n, th) -> setCode(h, percentCode(n)));
                    break;
                case 6:
                    askDecimals(c, "Scientific", false, (n, th) -> setCode(h, scientificCode(n)));
                    break;
                case 7:
                    h.apply(cell -> {
                        cell.format = CellFormat.TEXT;
                        cell.numFmt("");
                    });
                    break;
                default:
                    customFormat(h);
            }
        }).show();
    }

    private static void customFormat(final Host h) {
        final Context c = h.ctx();
        Cell a = h.active();
        String start = a.format == CellFormat.CUSTOM && a.numFmt() != null && !a.numFmt().isEmpty() ? a.numFmt() : "#,##0.00";
        LinearLayout col = column(c);
        final EditText e = input(c, start, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        col.addView(e);
        final TextView pv = new TextView(c);
        pv.setTextSize(18);
        pv.setPadding(0, dp(c, 8), 0, dp(c, 8));
        col.addView(pv);
        TextView hint = new TextView(c);
        hint.setText("0 # ? digits  , thousands  . decimal  % percent  E+00 scientific\n"
                + "d m y h s date/time  AM/PM  [Red] colour  \"text\" literal\n"
                + "Sections: positive;negative;zero;text");
        hint.setTextSize(12);
        col.addView(hint);
        final double v = sampleValue(a);
        final Runnable upd = () -> pv.setText("Preview: " + preview(v, e.getText().toString()));
        e.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int st, int c1, int a1) {
            }

            @Override
            public void onTextChanged(CharSequence s, int st, int b, int c1) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                upd.run();
            }
        });
        upd.run();
        new AlertDialog.Builder(c).setTitle("Custom format").setView(col).setPositiveButton("Apply", (d, w) -> {
            String code = e.getText().toString();
            if (code.trim().isEmpty() || code.trim().equalsIgnoreCase("general")) {
                h.apply(cell -> {
                    cell.format = CellFormat.GENERAL;
                    cell.numFmt("");
                });
            } else {
                setCode(h, code);
            }
        }).setNegativeButton("Cancel", null).show();
    }

    // ---------------- cell styles ----------------

    private static final String PREFS = "officelite_cell_styles";

    private static Map<String, Cell> loadCustom(Context c) {
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return CellStyles.deserializeAll(sp.getString("custom", ""));
    }

    private static void saveCustom(Context c, Map<String, Cell> m) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("custom", CellStyles.serializeAll(m))
                .apply();
    }

    public static void cellStyles(final Host h, final Runnable afterChange) {
        final Context c = h.ctx();
        final Map<String, Cell> custom = loadCustom(c);
        final List<String> names = new ArrayList<>();
        final List<Cell> templates = new ArrayList<>();
        final List<String> keys = new ArrayList<>(); // style name per list row (null for actions)
        keys.add(null);
        names.add("\uFF0B New style from selection\u2026");
        templates.add(null);
        for (Map.Entry<String, Cell> e : custom.entrySet()) {
            names.add(e.getKey() + (CellStyles.find(e.getKey()) != null ? "  (redefined)" : "  (custom)"));
            templates.add(e.getValue());
            keys.add(e.getKey());
        }
        for (CellStyles.Named n : CellStyles.builtins()) {
            if (custom.containsKey(n.name)) continue; // redefined by the user
            names.add(n.name);
            templates.add(n.template);
            keys.add(n.name);
        }
        names.add("Delete / reset a custom style\u2026");
        templates.add(null);
        keys.add(null);
        ArrayAdapter<String> ad = new ArrayAdapter<String>(c, android.R.layout.simple_list_item_1, names) {
            @Override
            public View getView(int pos, View cv, ViewGroup parent) {
                TextView t = (TextView) super.getView(pos, cv, parent);
                Cell tpl = templates.get(pos);
                if (tpl == null) {
                    t.setBackgroundColor(Color.TRANSPARENT);
                    t.setTextColor(Color.BLACK);
                    t.setTypeface(Typeface.DEFAULT, Typeface.ITALIC);
                } else {
                    t.setBackgroundColor(tpl.bgColor() != 0 ? tpl.bgColor() : Color.WHITE);
                    t.setTextColor(tpl.textColor() != 0 ? tpl.textColor() : Color.BLACK);
                    t.setTypeface(FontMap.get(tpl.fontName(), tpl.bold(), tpl.italic()));
                }
                return t;
            }
        };
        new AlertDialog.Builder(c).setTitle("Cell styles").setAdapter(ad, (d, which) -> {
            if (which == 0) {
                newStyle(h, custom);
            } else if (which == names.size() - 1) {
                deleteStyle(c, custom);
            } else {
                final Cell tpl = templates.get(which);
                final String nm = keys.get(which);
                h.apply(cell -> CellStyles.apply(cell, tpl, nm));
                afterChange.run();
            }
        }).show();
    }

    private static void newStyle(final Host h, final Map<String, Cell> custom) {
        final Context c = h.ctx();
        final EditText e = input(c, "My style", InputType.TYPE_CLASS_TEXT);
        new AlertDialog.Builder(c).setTitle("Save style from the active cell (existing name = redefine it)").setView(wrap(c, e))
                .setPositiveButton("Save", (d, w) -> {
                    String n = e.getText().toString().trim().replace("|", "").replace("\n", " ");
                    if (n.isEmpty()) {
                        h.toast("Give the style a name");
                        return;
                    }
                    Cell snap = h.active().copy();
                    snap.rawContent = "";
                    snap.styleName("");
                    custom.put(n, snap);
                    saveCustom(c, custom);
                    h.restyle(n, snap);
                    h.toast("Style \"" + n + "\" saved - linked cells updated");
                }).setNegativeButton("Cancel", null).show();
    }

    private static void deleteStyle(final Context c, final Map<String, Cell> custom) {
        if (custom.isEmpty()) {
            Toasts.show(c, "No custom styles yet");
            return;
        }
        final String[] keys = custom.keySet().toArray(new String[0]);
        new AlertDialog.Builder(c).setTitle("Delete custom style").setItems(keys, (d, which) -> {
            custom.remove(keys[which]);
            saveCustom(c, custom);
            Toasts.show(c, "Deleted");
        }).show();
    }

    /** Used by tests / future code: stable list of border location labels. */
    static Map<String, Integer> borderLocations() {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < BORDER_NAMES.length; i++) m.put(BORDER_NAMES[i], i);
        return m;
    }

}
