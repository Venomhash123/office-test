package com.officelite.app.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Excel-style AutoFill: extends a source range by dragging its fill handle.
 * Numbers continue as a linear series, "Item 1" style text counts up, month and weekday
 * names continue cyclically, a single plain number or text is copied, and formulas are
 * copied with relative references shifted.
 */
public final class FillSeries {

    public static final int DOWN = 0, UP = 1, RIGHT = 2, LEFT = 3;

    private static final String[] MONTHS = {"january", "february", "march", "april", "may", "june", "july",
            "august", "september", "october", "november", "december"};
    private static final String[] MONTHS_S = {"jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep",
            "oct", "nov", "dec"};
    private static final String[] DAYS = {"monday", "tuesday", "wednesday", "thursday", "friday", "saturday",
            "sunday"};
    private static final String[] DAYS_S = {"mon", "tue", "wed", "thu", "fri", "sat", "sun"};
    private static final Pattern TEXT_NUM = Pattern.compile("^(.*?)(\\d+)(\\D*)$", Pattern.DOTALL);

    private FillSeries() {
    }

    /**
     * Fills `count` extra rows/columns beyond the source range in direction dir.
     * Returns the target rectangle {r0, c0, r1, c1} actually written (clipped to the sheet),
     * or null if nothing was written.
     */
    public static int[] fill(Sheet sheet, int sr0, int sc0, int sr1, int sc1, int dir, int count) {
        if (count <= 0) return null;
        boolean vertical = dir == DOWN || dir == UP;
        boolean forward = dir == DOWN || dir == RIGHT;
        int lines = vertical ? sc1 - sc0 + 1 : sr1 - sr0 + 1;
        int srcLen = vertical ? sr1 - sr0 + 1 : sc1 - sc0 + 1;
        int[] out = null;
        for (int line = 0; line < lines; line++) {
            // collect source cells in fill order (reversed when filling backwards)
            List<Cell> src = new ArrayList<>();
            List<int[]> pos = new ArrayList<>();
            for (int i = 0; i < srcLen; i++) {
                int k = forward ? i : srcLen - 1 - i;
                int r = vertical ? sr0 + k : sr0 + line;
                int c = vertical ? sc0 + line : sc0 + k;
                src.add(sheet.get(r, c));
                pos.add(new int[]{r, c});
            }
            Generator gen = new Generator(src);
            for (int step = 1; step <= count; step++) {
                int k = forward ? srcLen - 1 + step : -step;
                int r = vertical ? (sr0 + k) : sr0 + line;
                int c = vertical ? sc0 + line : (sc0 + k);
                if (r < 0 || c < 0 || r >= sheet.rowCount || c >= sheet.colCount) break;
                int srcIdx = (step - 1) % srcLen;
                int[] sp = pos.get(srcIdx);
                Cell template = src.get(srcIdx);
                Cell n = template.copy();
                n.importedCache = null;
                if (template.isFormula()) {
                    n.rawContent = FormulaShifter.shift(template.rawContent, r - sp[0], c - sp[1]);
                } else {
                    String v = gen.value(step);
                    if (v != null) n.rawContent = v;
                }
                sheet.set(r, c, n);
                if (out == null) {
                    out = new int[]{r, c, r, c};
                } else {
                    out[0] = Math.min(out[0], r);
                    out[1] = Math.min(out[1], c);
                    out[2] = Math.max(out[2], r);
                    out[3] = Math.max(out[3], c);
                }
            }
        }
        if (out != null && !sheet.condRules.isEmpty()) {
            CondRule.extendRules(sheet, sr0, sc0, sr1, sc1, out[0], out[1], out[2], out[3]);
        }
        return out;
    }

    /** Produces the content of the step-th new cell of one line, or null to repeat the template. */
    private static final class Generator {
        final List<Cell> src;
        int mode; // 0 repeat, 1 numeric, 2 text+number, 3 name list
        double a, b; // numeric: value(step) = a + b * (n - 1 + step) with n = source length
        String prefix, suffix;
        int digits;
        String[] names;
        int nameStart, nameStep;
        boolean nameUpper, nameCapital;
        boolean pad;

        Generator(List<Cell> src) {
            this.src = src;
            detect();
        }

        private static boolean plainNumber(Cell c) {
            if (c.isEmpty() || c.isFormula() || c.format == CellFormat.TEXT) return false;
            String t = c.rawContent.trim();
            if (!FormulaEngine.NUMERIC_TEXT.matcher(t).matches()) return false;
            try {
                Double.parseDouble(t);
                return true;
            } catch (NumberFormatException e) {
                return false;
            }
        }

        private void detect() {
            int n = src.size();
            // 1. all numbers
            boolean allNum = true;
            for (Cell c : src) allNum &= plainNumber(c);
            if (allNum) {
                if (n == 1) {
                    if (src.get(0).format == CellFormat.DATE) {
                        mode = 1;
                        a = Double.parseDouble(src.get(0).rawContent.trim());
                        b = 1;
                    }
                    return; // a single plain number is copied
                }
                double[] y = new double[n];
                for (int i = 0; i < n; i++) y[i] = Double.parseDouble(src.get(i).rawContent.trim());
                // least-squares line through (i, y[i]); exact for arithmetic progressions
                double mx = (n - 1) / 2.0, my = 0;
                for (double v : y) my += v;
                my /= n;
                double sxy = 0, sxx = 0;
                for (int i = 0; i < n; i++) {
                    sxy += (i - mx) * (y[i] - my);
                    sxx += (i - mx) * (i - mx);
                }
                b = sxy / sxx;
                a = my - b * mx;
                mode = 1;
                return;
            }
            // 2. month / weekday names
            for (String[] list : new String[][]{MONTHS, MONTHS_S, DAYS, DAYS_S}) {
                int[] ix = new int[n];
                boolean ok = true;
                for (int i = 0; i < n && ok; i++) {
                    Cell c = src.get(i);
                    ix[i] = c.isEmpty() || c.isFormula() ? -1 : indexOf(list, c.rawContent.trim());
                    ok = ix[i] >= 0;
                }
                if (!ok) continue;
                names = list;
                nameStart = ix[n - 1];
                nameStep = 1;
                if (n >= 2) {
                    nameStep = ((ix[1] - ix[0]) % list.length + list.length) % list.length;
                    if (nameStep == 0) nameStep = 1;
                }
                String first = src.get(n - 1).rawContent.trim();
                nameUpper = first.equals(first.toUpperCase(Locale.ROOT)) && first.length() > 1;
                nameCapital = Character.isUpperCase(first.charAt(0));
                mode = 3;
                return;
            }
            // 3. text with a number inside ("Item 1", "Q3 plan", "A-007")
            Matcher[] ms = new Matcher[n];
            boolean ok = true;
            for (int i = 0; i < n && ok; i++) {
                Cell c = src.get(i);
                if (c.isEmpty() || c.isFormula() || plainNumber(c)) {
                    ok = false;
                    break;
                }
                ms[i] = TEXT_NUM.matcher(c.rawContent);
                ok = ms[i].matches();
            }
            if (ok) {
                String p = ms[0].group(1), s = ms[0].group(3);
                for (int i = 1; i < n; i++) ok &= ms[i].group(1).equals(p) && ms[i].group(3).equals(s);
                if (ok) {
                    prefix = p;
                    suffix = s;
                    String d0 = ms[0].group(2);
                    pad = d0.startsWith("0") && d0.length() > 1 || d0.startsWith("-0") && d0.length() > 2;
                    digits = d0.replace("-", "").length();
                    long first = Long.parseLong(ms[0].group(2));
                    long step = 1;
                    if (n >= 2) step = Long.parseLong(ms[1].group(2)) - first;
                    a = first;
                    b = step;
                    mode = 2;
                }
            }
        }

        private static int indexOf(String[] list, String s) {
            String l = s.toLowerCase(Locale.ROOT);
            for (int i = 0; i < list.length; i++) {
                if (list[i].equals(l)) return i;
            }
            return -1;
        }

        String value(int step) {
            int n = src.size();
            switch (mode) {
                case 1: {
                    double v = a + b * (n - 1 + step);
                    if (src.size() == 1) v = a + b * step;
                    return ClipboardManager.plain(Math.rint(v * 1e9) / 1e9);
                }
                case 2: {
                    long v = (long) a + (long) b * (n == 1 ? step : (n - 1 + step));
                    String num = String.valueOf(Math.abs(v));
                    if (pad) {
                        StringBuilder sb = new StringBuilder(num);
                        while (sb.length() < digits) sb.insert(0, '0');
                        num = sb.toString();
                    }
                    return prefix + (v < 0 ? "-" : "") + num + suffix;
                }
                case 3: {
                    int i = ((nameStart + nameStep * step) % names.length + names.length) % names.length;
                    String s = names[i];
                    if (nameUpper) return s.toUpperCase(Locale.ROOT);
                    if (nameCapital) return Character.toUpperCase(s.charAt(0)) + s.substring(1);
                    return s;
                }
                default:
                    return null;
            }
        }
    }
}
