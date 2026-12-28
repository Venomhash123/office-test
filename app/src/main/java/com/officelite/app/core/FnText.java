package com.officelite.app.core;

import static com.officelite.app.core.FormulaFunctions.*;
import static com.officelite.app.core.FormulaEngine.bool;
import static com.officelite.app.core.FormulaEngine.num;
import static com.officelite.app.core.FormulaEngine.str;

import com.officelite.app.core.FormulaEngine.Err;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Text functions. */
final class FnText {
    private FnText() {
    }

    private static String rep(String s, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.append(s);
        return b.toString();
    }

    private static int findPos(String needle, String hay, int start, boolean ci, boolean wild) {
        if (start < 1 || start > hay.length() + 1) throw fe("#VALUE!");
        if (wild && hasWildcard(needle)) {
            Matcher m = wildcard(needle, false).matcher(hay);
            if (m.find(start - 1)) return m.start() + 1;
            throw fe("#VALUE!");
        }
        int i = ci ? hay.toLowerCase(Locale.ROOT).indexOf(needle.toLowerCase(Locale.ROOT), start - 1)
                : hay.indexOf(needle, start - 1);
        if (i < 0) throw fe("#VALUE!");
        return i + 1;
    }

    private static String joinCells(Object[] a, FormulaEngine e, int from, String delim, boolean skipEmpty) {
        final StringBuilder b = new StringBuilder();
        final boolean[] first = {true};
        for (int i = from; i < a.length; i++) {
            each(e, a[i], (v, d) -> {
                if (v instanceof Err) throw fe(((Err) v).code);
                String t = str(v);
                if (skipEmpty && t.isEmpty()) return;
                if (!first[0]) b.append(delim);
                first[0] = false;
                b.append(t);
            });
            if (!skipEmpty && a[i] == null) {
                if (!first[0]) b.append(delim);
                first[0] = false;
            }
        }
        return b.toString();
    }

    static void register() {
        r("CONCAT", 1, MANY, (a, c, e) -> joinCells(a, e, 0, "", false));
        s("CONCATENATE", 1, MANY, (a, c, e) -> {
            StringBuilder b = new StringBuilder();
            for (Object o : a) b.append(str(o));
            return b.toString();
        });
        r("TEXTJOIN", 3, MANY, (a, c, e) -> joinCells(a, e, 2, str(e.firstValue(a[0])), bool(e.firstValue(a[1]))));
        s("LEFT", 1, 2, (a, c, e) -> {
            int n = ni(a, 1, 1);
            if (n < 0) throw fe("#VALUE!");
            String t = str(a[0]);
            return t.substring(0, Math.min(n, t.length()));
        });
        s("RIGHT", 1, 2, (a, c, e) -> {
            int n = ni(a, 1, 1);
            if (n < 0) throw fe("#VALUE!");
            String t = str(a[0]);
            return t.substring(Math.max(0, t.length() - n));
        });
        s("MID", 3, 3, (a, c, e) -> {
            String t = str(a[0]);
            int st = (int) Math.floor(num(a[1])), n = (int) Math.floor(num(a[2]));
            if (st < 1 || n < 0) throw fe("#VALUE!");
            if (st > t.length()) return "";
            return t.substring(st - 1, Math.min(t.length(), st - 1 + n));
        });
        s("LEN", 1, 1, (a, c, e) -> (double) str(a[0]).length());
        s("FIND", 2, 3, (a, c, e) -> (double) findPos(str(a[0]), str(a[1]), ni(a, 2, 1), false, false));
        s("SEARCH", 2, 3, (a, c, e) -> (double) findPos(str(a[0]), str(a[1]), ni(a, 2, 1), true, true));
        s("SUBSTITUTE", 3, 4, (a, c, e) -> {
            String t = str(a[0]), from = str(a[1]), to = str(a[2]);
            if (from.isEmpty()) return t;
            if (!has(a, 3)) return t.replace(from, to);
            int which = (int) num(a[3]);
            if (which < 1) throw fe("#VALUE!");
            int idx = -1;
            for (int k = 0; k < which; k++) {
                idx = t.indexOf(from, idx + 1);
                if (idx < 0) return t;
            }
            return t.substring(0, idx) + to + t.substring(idx + from.length());
        });
        s("REPLACE", 4, 4, (a, c, e) -> {
            String t = str(a[0]);
            int st = (int) num(a[1]), n = (int) num(a[2]);
            if (st < 1 || n < 0) throw fe("#VALUE!");
            st = Math.min(st - 1, t.length());
            return t.substring(0, st) + str(a[3]) + t.substring(Math.min(t.length(), st + n));
        });
        s("TRIM", 1, 1, (a, c, e) -> str(a[0]).trim().replaceAll(" {2,}", " "));
        s("HYPERLINK", 1, 2, (a, c, e) -> a.length > 1 ? str(a[1]) : str(a[0]));
        s("CLEAN", 1, 1, (a, c, e) -> str(a[0]).replaceAll("[\\x00-\\x1f]", ""));
        s("UPPER", 1, 1, (a, c, e) -> str(a[0]).toUpperCase(Locale.ROOT));
        s("LOWER", 1, 1, (a, c, e) -> str(a[0]).toLowerCase(Locale.ROOT));
        s("PROPER", 1, 1, (a, c, e) -> {
            String t = str(a[0]);
            StringBuilder b = new StringBuilder();
            boolean up = true;
            for (char ch : t.toCharArray()) {
                if (Character.isLetter(ch)) {
                    b.append(up ? Character.toUpperCase(ch) : Character.toLowerCase(ch));
                    up = false;
                } else {
                    b.append(ch);
                    up = true;
                }
            }
            return b.toString();
        });
        s("TEXT", 2, 2, (a, c, e) -> {
            if (!(a[0] instanceof Double) && !(a[0] instanceof Boolean)) {
                String t = str(a[0]);
                if (!FormulaEngine.NUMERIC_TEXT.matcher(t.trim()).matches()) return t;
                return NumFmt.format(Double.parseDouble(t.trim()), str(a[1]));
            }
            return NumFmt.format(num(a[0]), str(a[1]));
        });
        s("VALUE", 1, 1, (a, c, e) -> {
            if (a[0] instanceof Double) return a[0];
            String t = str(a[0]).trim();
            String u = t.replace(",", "");
            boolean pct = u.endsWith("%");
            if (pct) u = u.substring(0, u.length() - 1);
            if (FormulaEngine.NUMERIC_TEXT.matcher(u).matches()) return Double.parseDouble(u) / (pct ? 100 : 1);
            Double d = NumFmt.parseDateTime(t);
            if (d == null) throw fe("#VALUE!");
            return d;
        });
        s("NUMBERVALUE", 1, 3, (a, c, e) -> {
            String t = str(a[0]).replace(" ", "");
            String dec = sd(a, 1, "."), grp = sd(a, 2, ",");
            if (!grp.isEmpty()) t = t.replace(grp, "");
            if (!dec.equals(".") && !dec.isEmpty()) t = t.replace(dec, ".");
            boolean pct = t.endsWith("%");
            if (pct) t = t.substring(0, t.length() - 1);
            if (t.isEmpty()) return 0.0;
            if (!FormulaEngine.NUMERIC_TEXT.matcher(t).matches()) throw fe("#VALUE!");
            return Double.parseDouble(t) / (pct ? 100 : 1);
        });
        s("EXACT", 2, 2, (a, c, e) -> str(a[0]).equals(str(a[1])));
        s("REPT", 2, 2, (a, c, e) -> {
            int n = (int) num(a[1]);
            if (n < 0) throw fe("#VALUE!");
            String t = str(a[0]);
            if ((long) t.length() * n > 32767) throw fe("#VALUE!");
            return rep(t, n);
        });
        s("CHAR", 1, 1, (a, c, e) -> {
            int n = (int) num(a[0]);
            if (n < 1 || n > 65535) throw fe("#VALUE!");
            return String.valueOf((char) n);
        });
        s("UNICHAR", 1, 1, (a, c, e) -> new String(Character.toChars((int) num(a[0]))));
        s("CODE", 1, 1, (a, c, e) -> {
            String t = str(a[0]);
            if (t.isEmpty()) throw fe("#VALUE!");
            return (double) t.charAt(0);
        });
        alias("UNICODE", "CODE");
        s("TEXTBEFORE", 2, 4, (a, c, e) -> splitAt(a, true));
        s("TEXTAFTER", 2, 4, (a, c, e) -> splitAt(a, false));
        s("DOLLAR", 1, 2, (a, c, e) -> {
            int d = ni(a, 1, 2);
            return NumFmt.format(num(a[0]), "$#,##0" + (d > 0 ? "." + rep("0", d) : ""));
        });
        s("FIXED", 1, 3, (a, c, e) -> {
            int d = ni(a, 1, 2);
            boolean noComma = bd(a, 2, false);
            return NumFmt.format(num(a[0]), (noComma ? "0" : "#,##0") + (d > 0 ? "." + rep("0", d) : ""));
        });
    }

    private static Object splitAt(Object[] a, boolean before) {
        String t = str(a[0]), d = str(a[1]);
        int inst = ni(a, 2, 1);
        if (d.isEmpty() || inst == 0) throw fe("#VALUE!");
        int idx = -1;
        if (inst > 0) {
            for (int k = 0; k < inst; k++) {
                idx = t.indexOf(d, idx + 1);
                if (idx < 0) throw fe("#N/A");
            }
        } else {
            idx = t.length();
            for (int k = 0; k < -inst; k++) {
                idx = t.lastIndexOf(d, idx - 1);
                if (idx < 0) throw fe("#N/A");
            }
        }
        return before ? t.substring(0, idx) : t.substring(idx + d.length());
    }
}
