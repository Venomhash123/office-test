package com.officelite.app.sheet;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.officelite.app.core.Cell;
import com.officelite.app.core.CondRule;
import com.officelite.app.core.Sheet;

import java.util.ArrayList;
import java.util.List;

/** Dialogs for conditional formatting: highlight rules, top/bottom, bars, scales, icons, formulas, manager. */
public final class CondDialogs {
    private CondDialogs() {
    }

    public interface Host {
        Context ctx();

        Sheet sheet();

        /** Selected ranges {r0, c0, r1, c1}. */
        List<int[]> selection();

        /** Number of the active cell when numeric, else null (used to pre-fill values). */
        String activeValue();

        void pushUndo();

        /** Call after changing sheet.condRules: refreshes the grid. */
        void changed();

        void toast(String s);
    }

    private interface Done {
        void run();
    }

    // ---------------- small helpers ----------------

    private static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    private interface FormCb {
        void on(String[] values, boolean checked);
    }

    /** One or more text fields (and an optional check box). */
    private static void form(Context c, String title, String[] labels, String[] defaults, String checkLabel,
                             boolean checkDefault, int inputType, final FormCb cb) {
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        int p = dp(c, 16);
        col.setPadding(p, dp(c, 8), p, 0);
        final EditText[] fields = new EditText[labels.length];
        for (int i = 0; i < labels.length; i++) {
            TextView t = new TextView(c);
            t.setText(labels[i]);
            col.addView(t);
            fields[i] = new EditText(c);
            fields[i].setInputType(inputType);
            fields[i].setSingleLine(true);
            fields[i].setText(defaults[i]);
            fields[i].setSelection(defaults[i].length());
            col.addView(fields[i]);
        }
        final CheckBox cb1 = new CheckBox(c);
        if (checkLabel != null) {
            cb1.setText(checkLabel);
            cb1.setChecked(checkDefault);
            col.addView(cb1);
        }
        new AlertDialog.Builder(c).setTitle(title).setView(col).setPositiveButton("OK", (d, w) -> {
            String[] v = new String[fields.length];
            for (int i = 0; i < v.length; i++) v[i] = fields[i].getText().toString().trim();
            cb.on(v, cb1.isChecked());
        }).setNegativeButton("Cancel", null).show();
    }

    private static List<int[]> copyRanges(List<int[]> in) {
        List<int[]> out = new ArrayList<>();
        for (int[] a : in) out.add(a.clone());
        return out;
    }

    /** Parses "A1:B10, D1, C:C, 2:5" into ranges; null when invalid. */
    public static List<int[]> parseRanges(String text, int rows, int cols) {
        List<int[]> out = new ArrayList<>();
        for (String part : text.trim().toUpperCase().split("[,;\\s]+")) {
            if (part.isEmpty()) continue;
            part = part.replace("$", "");
            int colon = part.indexOf(':');
            String a = colon < 0 ? part : part.substring(0, colon), b = colon < 0 ? part : part.substring(colon + 1);
            int[] p1 = ref(a), p2 = ref(b);
            if (p1 == null || p2 == null) return null;
            int r0 = p1[0], c0 = p1[1], r1 = p2[0], c1 = p2[1];
            if (r0 == -1 && r1 == -1) {
                r0 = 0;
                r1 = rows - 1;
            } else if (r0 == -1 || r1 == -1) {
                return null;
            }
            if (c0 == -1 && c1 == -1) {
                c0 = 0;
                c1 = cols - 1;
            } else if (c0 == -1 || c1 == -1) {
                return null;
            }
            int rr0 = Math.min(r0, r1), rr1 = Math.max(r0, r1), cc0 = Math.min(c0, c1), cc1 = Math.max(c0, c1);
            if (rr1 >= rows || cc1 >= cols) return null;
            out.add(new int[]{rr0, cc0, rr1, cc1});
        }
        return out.isEmpty() ? null : out;
    }

    /** {row, col}; -1 means "not given" (whole column or whole row). */
    private static int[] ref(String s) {
        int i = 0;
        while (i < s.length() && Character.isLetter(s.charAt(i))) i++;
        String letters = s.substring(0, i), digits = s.substring(i);
        try {
            int col = letters.isEmpty() ? -1 : Sheet.lettersToCol(letters);
            int row = digits.isEmpty() ? -1 : Integer.parseInt(digits) - 1;
            if (col == -1 && row == -1) return null;
            if (row < -1) return null;
            return new int[]{row, col};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ---------------- formats ----------------

    private static final String[] FORMAT_NAMES = {"Light red fill with dark red text",
            "Yellow fill with dark yellow text", "Green fill with dark green text", "Light red fill", "Red text",
            "Red border", "Custom format\u2026"};

    private static Cell preset(int i) {
        Cell f = new Cell();
        switch (i) {
            case 0:
                f.bgColor = 0xFFFFC7CE;
                f.textColor = 0xFF9C0006;
                break;
            case 1:
                f.bgColor = 0xFFFFEB9C;
                f.textColor = 0xFF9C5700;
                break;
            case 2:
                f.bgColor = 0xFFC6EFCE;
                f.textColor = 0xFF006100;
                break;
            case 3:
                f.bgColor = 0xFFFFC7CE;
                break;
            case 4:
                f.textColor = 0xFF9C0006;
                break;
            default:
                for (int s = 0; s < 4; s++) f.setSide(s, 1, 0xFFFF0000);
        }
        return f;
    }

    private interface FmtCb {
        void on(Cell fmt);
    }

    private static void chooseFormat(final Context c, final FmtCb cb) {
        new AlertDialog.Builder(c).setTitle("Format with").setItems(FORMAT_NAMES, (d, which) -> {
            if (which < FORMAT_NAMES.length - 1) {
                cb.on(preset(which));
                return;
            }
            final Cell f = new Cell();
            FormatDialogs.pickColor(c, "Fill colour", "No fill", fill -> {
                f.bgColor = fill;
                FormatDialogs.pickColor(c, "Text colour", "Automatic", text -> {
                    f.textColor = text;
                    final boolean[] on = new boolean[4];
                    new AlertDialog.Builder(c).setTitle("Font style")
                            .setMultiChoiceItems(new String[]{"Bold", "Italic", "Underline", "Strikethrough"}, on,
                                    (dd, i, chk) -> on[i] = chk)
                            .setPositiveButton("OK", (dd, w) -> {
                                f.bold = on[0];
                                f.italic = on[1];
                                f.underline = on[2];
                                f.strike = on[3];
                                cb.on(f);
                            }).setNegativeButton("Cancel", null).show();
                });
            });
        }).show();
    }

    // ---------------- creating rules ----------------

    private static void add(Host h, CondRule r) {
        h.pushUndo();
        r.ranges.clear();
        r.ranges.addAll(copyRanges(h.selection()));
        h.sheet().condRules.add(0, r);
        h.changed();
        h.toast("Rule added: " + r.describe());
    }

    private static CondRule newRule(CondRule.Type t) {
        CondRule r = new CondRule();
        r.type = t;
        return r;
    }

    /** Highlight-style rule: ask values, then the format, then add. */
    private static void createStyled(final Host h, final CondRule r, boolean askOp) {
        configure(h, r, askOp, () -> chooseFormat(h.ctx(), fmt -> {
            r.fmt = fmt;
            add(h, r);
        }));
    }

    public static void highlightMenu(final Host h) {
        final String[] names = {"Greater than\u2026", "Less than\u2026", "Between\u2026", "Equal to\u2026",
                "Not equal to\u2026", "Text that contains\u2026", "Text that begins with\u2026",
                "Text that ends with\u2026", "Duplicate values", "Unique values", "Blank cells", "Cells with errors"};
        new AlertDialog.Builder(h.ctx()).setTitle("Highlight cells rules").setItems(names, (d, which) -> {
            CondRule r;
            switch (which) {
                case 0: r = newRule(CondRule.Type.CELL_IS); r.op = CondRule.Op.GT; break;
                case 1: r = newRule(CondRule.Type.CELL_IS); r.op = CondRule.Op.LT; break;
                case 2: r = newRule(CondRule.Type.CELL_IS); r.op = CondRule.Op.BETWEEN; break;
                case 3: r = newRule(CondRule.Type.CELL_IS); r.op = CondRule.Op.EQ; break;
                case 4: r = newRule(CondRule.Type.CELL_IS); r.op = CondRule.Op.NE; break;
                case 5: r = newRule(CondRule.Type.TEXT); r.textOp = CondRule.TextOp.CONTAINS; break;
                case 6: r = newRule(CondRule.Type.TEXT); r.textOp = CondRule.TextOp.BEGINS; break;
                case 7: r = newRule(CondRule.Type.TEXT); r.textOp = CondRule.TextOp.ENDS; break;
                case 8: r = newRule(CondRule.Type.DUPLICATE); break;
                case 9: r = newRule(CondRule.Type.UNIQUE); break;
                case 10: r = newRule(CondRule.Type.BLANKS); break;
                default: r = newRule(CondRule.Type.ERRORS);
            }
            createStyled(h, r, false);
        }).show();
    }

    public static void topBottomMenu(final Host h) {
        final String[] names = {"Top 10 items\u2026", "Top 10 %\u2026", "Bottom 10 items\u2026", "Bottom 10 %\u2026",
                "Above average", "Below average"};
        new AlertDialog.Builder(h.ctx()).setTitle("Top / bottom rules").setItems(names, (d, which) -> {
            CondRule r;
            switch (which) {
                case 0: r = newRule(CondRule.Type.TOP); break;
                case 1: r = newRule(CondRule.Type.TOP); r.percent = true; break;
                case 2: r = newRule(CondRule.Type.BOTTOM); break;
                case 3: r = newRule(CondRule.Type.BOTTOM); r.percent = true; break;
                case 4: r = newRule(CondRule.Type.ABOVE_AVG); break;
                default: r = newRule(CondRule.Type.BELOW_AVG);
            }
            createStyled(h, r, false);
        }).show();
    }

    private static final String[] BAR_NAMES = {"Blue", "Green", "Red", "Orange", "Light blue", "Purple"};
    private static final int[] BAR_COLORS = {0xFF638EC6, 0xFF63C384, 0xFFFF555A, 0xFFFFB628, 0xFF008AEF, 0xFFD6007B};

    public static void dataBarMenu(final Host h) {
        new AlertDialog.Builder(h.ctx()).setTitle("Data bars").setItems(BAR_NAMES, (d, which) -> {
            CondRule r = newRule(CondRule.Type.DATA_BAR);
            r.barColor = BAR_COLORS[which];
            add(h, r);
        }).show();
    }

    private static final String[] SCALE_NAMES = {"Green - Yellow - Red", "Red - Yellow - Green",
            "Blue - White - Red", "Red - White - Blue", "Green - White", "White - Green", "Red - White",
            "White - Red"};
    private static final int G = 0xFF63BE7B, Y = 0xFFFFEB84, R = 0xFFF8696B, B = 0xFF5A8AC6, W = 0xFFFFFFFF;
    private static final int[][] SCALES = {{G, Y, R}, {R, Y, G}, {B, W, R}, {R, W, B}, {G, W}, {W, G}, {R, W}, {W, R}};

    public static void colorScaleMenu(final Host h) {
        new AlertDialog.Builder(h.ctx()).setTitle("Colour scales (lowest to highest)")
                .setItems(SCALE_NAMES, (d, which) -> {
                    CondRule r = newRule(CondRule.Type.COLOR_SCALE);
                    r.scale = SCALES[which].clone();
                    add(h, r);
                }).show();
    }

    public static void iconSetMenu(final Host h) {
        new AlertDialog.Builder(h.ctx()).setTitle("Icon sets").setItems(CondRule.ICON_LABELS, (d, which) -> {
            final CondRule r = newRule(CondRule.Type.ICON_SET);
            r.iconSet = which;
            r.iconThr = CondRule.defaultThresholds(CondRule.ICON_COUNT[which]);
            iconOptions(h.ctx(), r, () -> add(h, r));
        }).show();
    }

    private static void iconOptions(Context c, final CondRule r, final Done done) {
        final boolean[] on = {r.iconReverse, !r.showValue};
        new AlertDialog.Builder(c).setTitle("Icon options")
                .setMultiChoiceItems(new String[]{"Reverse icon order", "Show icon only"}, on, (d, i, chk) -> on[i] = chk)
                .setPositiveButton("OK", (d, w) -> {
                    r.iconReverse = on[0];
                    r.showValue = !on[1];
                    done.run();
                }).setNegativeButton("Cancel", null).show();
    }

    /** Every rule type, including custom formulas. */
    public static void newRuleMenu(final Host h) {
        final String[] names = {"Format cells by value\u2026", "Format cells that contain text\u2026",
                "Format only top or bottom ranked values\u2026", "Format values above or below average",
                "Format only unique or duplicate values", "Format only blank / non-blank cells",
                "Use a formula to determine which cells to format\u2026", "Data bar", "Colour scale", "Icon set"};
        new AlertDialog.Builder(h.ctx()).setTitle("New rule").setItems(names, (d, which) -> {
            switch (which) {
                case 0: createStyled(h, newRule(CondRule.Type.CELL_IS), true); break;
                case 1: createStyled(h, newRule(CondRule.Type.TEXT), true); break;
                case 2: topBottomMenu(h); break;
                case 3:
                    new AlertDialog.Builder(h.ctx()).setItems(new String[]{"Above average", "Below average"},
                            (dd, w) -> createStyled(h, newRule(w == 0 ? CondRule.Type.ABOVE_AVG
                                    : CondRule.Type.BELOW_AVG), false)).show();
                    break;
                case 4:
                    new AlertDialog.Builder(h.ctx()).setItems(new String[]{"Duplicate values", "Unique values"},
                            (dd, w) -> createStyled(h, newRule(w == 0 ? CondRule.Type.DUPLICATE
                                    : CondRule.Type.UNIQUE), false)).show();
                    break;
                case 5:
                    new AlertDialog.Builder(h.ctx()).setItems(new String[]{"Blank cells", "Non-blank cells",
                            "Cells with errors"}, (dd, w) -> createStyled(h, newRule(w == 0 ? CondRule.Type.BLANKS
                            : w == 1 ? CondRule.Type.NON_BLANKS : CondRule.Type.ERRORS), false)).show();
                    break;
                case 6: createStyled(h, newRule(CondRule.Type.FORMULA), false); break;
                case 7: dataBarMenu(h); break;
                case 8: colorScaleMenu(h); break;
                default: iconSetMenu(h);
            }
        }).show();
    }

    // ---------------- editing values of a rule ----------------

    private static final String[] OP_NAMES = {"greater than", "less than", "greater than or equal to",
            "less than or equal to", "equal to", "not equal to", "between", "not between"};
    private static final String[] TEXT_OP_NAMES = {"containing", "not containing", "beginning with", "ending with"};

    /** Walks through the dialogs that set the rule's operands, then calls done. */
    private static void configure(final Host h, final CondRule r, boolean askOp, final Done done) {
        final Context c = h.ctx();
        switch (r.type) {
            case CELL_IS:
                if (askOp) {
                    new AlertDialog.Builder(c).setTitle("Format cells that are").setItems(OP_NAMES, (d, w) -> {
                        r.op = CondRule.Op.values()[w];
                        cellIsValues(h, r, done);
                    }).show();
                } else {
                    cellIsValues(h, r, done);
                }
                break;
            case TEXT:
                if (askOp) {
                    new AlertDialog.Builder(c).setTitle("Format cells").setItems(TEXT_OP_NAMES, (d, w) -> {
                        r.textOp = CondRule.TextOp.values()[w];
                        textValue(h, r, done);
                    }).show();
                } else {
                    textValue(h, r, done);
                }
                break;
            case TOP:
            case BOTTOM:
                form(c, r.type == CondRule.Type.TOP ? "Top values" : "Bottom values", new String[]{"How many"},
                        new String[]{String.valueOf(r.n)}, "Percent of the range instead of a count", r.percent,
                        InputType.TYPE_CLASS_NUMBER, (v, chk) -> {
                            int n;
                            try {
                                n = Integer.parseInt(v[0]);
                            } catch (NumberFormatException e) {
                                n = 0;
                            }
                            if (n < 1 || n > (chk ? 100 : 100000)) {
                                h.toast(chk ? "Enter 1 to 100" : "Enter a count of 1 or more");
                                return;
                            }
                            r.n = n;
                            r.percent = chk;
                            done.run();
                        });
                break;
            case FORMULA:
                form(c, "Formula (true = format)", new String[]{"e.g.  =$B2>100   or   =AND($A2>5,$C2=\"Yes\")"},
                        new String[]{r.v1.isEmpty() ? "=" : r.v1}, null, false,
                        InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, (v, chk) -> {
                            String f = v[0];
                            if (f.length() < 2 || !f.startsWith("=")) {
                                h.toast("Start the formula with =");
                                return;
                            }
                            r.v1 = f;
                            done.run();
                        });
                break;
            case DATA_BAR:
                new AlertDialog.Builder(c).setTitle("Data bar colour").setItems(BAR_NAMES, (d, w) -> {
                    r.barColor = BAR_COLORS[w];
                    done.run();
                }).show();
                break;
            case COLOR_SCALE:
                new AlertDialog.Builder(c).setTitle("Colour scale").setItems(SCALE_NAMES, (d, w) -> {
                    r.scale = SCALES[w].clone();
                    done.run();
                }).show();
                break;
            case ICON_SET:
                new AlertDialog.Builder(c).setTitle("Icon set").setItems(CondRule.ICON_LABELS, (d, w) -> {
                    r.iconSet = w;
                    r.iconThr = CondRule.defaultThresholds(CondRule.ICON_COUNT[w]);
                    r.iconNum = false;
                    iconOptions(c, r, done);
                }).show();
                break;
            default:
                done.run(); // rules without operands
        }
    }

    private static void cellIsValues(final Host h, final CondRule r, final Done done) {
        boolean two = r.op == CondRule.Op.BETWEEN || r.op == CondRule.Op.NOT_BETWEEN;
        String d1 = !r.v1.isEmpty() ? r.v1 : h.activeValue() != null ? h.activeValue() : "";
        String[] labels = two ? new String[]{"From (number, text or =cell)", "To"}
                : new String[]{"Value (number, text or =cell)"};
        String[] defaults = two ? new String[]{d1, r.v2} : new String[]{d1};
        form(h.ctx(), "Cell value " + OP_NAMES[r.op.ordinal()], labels, defaults, null, false,
                InputType.TYPE_CLASS_TEXT, (v, chk) -> {
                    if (v[0].isEmpty() || (v.length > 1 && v[1].isEmpty())) {
                        h.toast("Enter a value");
                        return;
                    }
                    r.v1 = v[0];
                    r.v2 = v.length > 1 ? v[1] : "";
                    done.run();
                });
    }

    private static void textValue(final Host h, final CondRule r, final Done done) {
        form(h.ctx(), "Text " + TEXT_OP_NAMES[r.textOp.ordinal()], new String[]{"Text (not case sensitive)"},
                new String[]{r.v1}, null, false, InputType.TYPE_CLASS_TEXT, (v, chk) -> {
                    if (v[0].isEmpty()) {
                        h.toast("Enter the text to look for");
                        return;
                    }
                    r.v1 = v[0];
                    done.run();
                });
    }

    // ---------------- manager ----------------

    public static void manage(final Host h) {
        final Context c = h.ctx();
        final Sheet s = h.sheet();
        final List<String> names = new ArrayList<>();
        final List<CondRule> rules = new ArrayList<>(s.condRules);
        for (int i = 0; i < rules.size(); i++) {
            CondRule r = rules.get(i);
            names.add((i + 1) + ". " + r.describe() + "\n    applies to " + r.rangeText()
                    + (r.stopIfTrue ? "   (stop if true)" : ""));
        }
        names.add("Clear rules from selected cells");
        names.add("Clear rules from entire sheet");
        ArrayAdapter<String> ad = new ArrayAdapter<String>(c, android.R.layout.simple_list_item_1, names) {
            @Override
            public View getView(int pos, View cv, ViewGroup parent) {
                TextView t = (TextView) super.getView(pos, cv, parent);
                t.setTextSize(14);
                if (pos < rules.size() && rules.get(pos).isStyleRule()) {
                    Cell f = rules.get(pos).fmt;
                    t.setBackgroundColor(f.bgColor != 0 ? f.bgColor : Color.TRANSPARENT);
                    t.setTextColor(f.textColor != 0 ? f.textColor : Color.BLACK);
                } else if (pos < rules.size() && rules.get(pos).type == CondRule.Type.DATA_BAR) {
                    t.setBackgroundColor((rules.get(pos).barColor & 0xFFFFFF) | 0x55000000);
                    t.setTextColor(Color.BLACK);
                } else {
                    t.setBackgroundColor(Color.TRANSPARENT);
                    t.setTextColor(Color.BLACK);
                }
                return t;
            }
        };
        String title = rules.isEmpty() ? "Manage rules (none yet)" : "Manage rules - top = highest priority";
        new AlertDialog.Builder(c).setTitle(title).setAdapter(ad, (d, which) -> {
            if (which == rules.size()) clearSelection(h);
            else if (which == rules.size() + 1) clearAll(h);
            else ruleMenu(h, rules.get(which));
        }).setNegativeButton("Close", null).show();
    }

    private static void clearAll(final Host h) {
        if (h.sheet().condRules.isEmpty()) return;
        h.pushUndo();
        h.sheet().condRules.clear();
        h.changed();
        h.toast("All rules removed from this sheet");
    }

    /** Removes the rules from the selected cells: rules that lie fully inside are deleted, others are trimmed. */
    public static void clearSelection(final Host h) {
        Sheet s = h.sheet();
        List<int[]> sel = h.selection();
        h.pushUndo();
        boolean any = false;
        List<CondRule> keep = new ArrayList<>();
        for (CondRule r : s.condRules) {
            List<int[]> left = new ArrayList<>();
            for (int[] a : r.ranges) CondRule.subtract(a, sel, left);
            if (left.size() != r.ranges.size() || !sameRanges(left, r.ranges)) any = true;
            if (left.isEmpty()) continue;
            r.ranges.clear();
            r.ranges.addAll(left);
            keep.add(r);
        }
        s.condRules.clear();
        s.condRules.addAll(keep);
        h.changed();
        h.toast(any ? "Rules cleared from the selection" : "No rules on the selected cells");
    }

    private static boolean sameRanges(List<int[]> a, List<int[]> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            if (!java.util.Arrays.equals(a.get(i), b.get(i))) return false;
        }
        return true;
    }

    private static void ruleMenu(final Host h, final CondRule r) {
        final Sheet s = h.sheet();
        final List<String> items = new ArrayList<>();
        items.add("Edit rule\u2026");
        if (r.isStyleRule()) items.add("Change format\u2026");
        items.add("Change applies-to range\u2026");
        items.add("Move up (higher priority)");
        items.add("Move down");
        items.add(r.stopIfTrue ? "Turn off 'stop if true'" : "Turn on 'stop if true'");
        items.add("Delete rule");
        new AlertDialog.Builder(h.ctx()).setTitle(r.describe()).setItems(items.toArray(new String[0]), (d, which) -> {
            String it = items.get(which);
            int idx = s.condRules.indexOf(r);
            if (idx < 0) return;
            if (it.startsWith("Edit")) {
                h.pushUndo();
                configure(h, r, r.type == CondRule.Type.CELL_IS || r.type == CondRule.Type.TEXT, () -> {
                    h.changed();
                    manage(h);
                });
            } else if (it.startsWith("Change format")) {
                chooseFormat(h.ctx(), fmt -> {
                    h.pushUndo();
                    r.fmt = fmt;
                    h.changed();
                    manage(h);
                });
            } else if (it.startsWith("Change applies")) {
                form(h.ctx(), "Applies to", new String[]{"e.g.  A1:C20, E1:E50"}, new String[]{r.rangeText()}, null,
                        false, InputType.TYPE_CLASS_TEXT, (v, chk) -> {
                            List<int[]> rg = parseRanges(v[0], s.rowCount, s.colCount);
                            if (rg == null) {
                                h.toast("Not a valid range");
                                return;
                            }
                            h.pushUndo();
                            r.ranges.clear();
                            r.ranges.addAll(rg);
                            h.changed();
                            manage(h);
                        });
            } else if (it.startsWith("Move up")) {
                if (idx > 0) {
                    h.pushUndo();
                    s.condRules.remove(idx);
                    s.condRules.add(idx - 1, r);
                    h.changed();
                }
                manage(h);
            } else if (it.startsWith("Move down")) {
                if (idx < s.condRules.size() - 1) {
                    h.pushUndo();
                    s.condRules.remove(idx);
                    s.condRules.add(idx + 1, r);
                    h.changed();
                }
                manage(h);
            } else if (it.contains("stop if true")) {
                h.pushUndo();
                r.stopIfTrue = !r.stopIfTrue;
                h.changed();
                manage(h);
            } else {
                h.pushUndo();
                s.condRules.remove(idx);
                h.changed();
                manage(h);
            }
        }).setNegativeButton("Back", (d, w) -> manage(h)).show();
    }
}
