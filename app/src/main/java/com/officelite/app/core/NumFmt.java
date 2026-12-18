package com.officelite.app.core;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Excel number-format codes: 0 # ? , . % E+00, "literals", \x, _x, sections (pos;neg;zero;text),
 * [Red] / [$-409] tags, and date / time codes (yyyy mm dd hh mm ss AM/PM mmm mmmm ddd dddd [h]).
 */
public final class NumFmt {

    private NumFmt() {
    }

    private static final String[] MONTHS = {"January", "February", "March", "April", "May", "June", "July",
            "August", "September", "October", "November", "December"};
    private static final String[] DAYS = {"Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday",
            "Saturday"};

    // ---------------- code analysis ----------------

    /** Splits on ';' outside quotes / brackets. */
    static List<String> sections(String code) {
        List<String> out = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        boolean q = false, br = false;
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '\\' && i + 1 < code.length() && !q) {
                sb.append(c).append(code.charAt(++i));
                continue;
            }
            if (c == '"') q = !q;
            else if (!q && c == '[') br = true;
            else if (!q && c == ']') br = false;
            if (c == ';' && !q && !br) {
                out.add(sb.toString());
                sb.setLength(0);
            } else {
                sb.append(c);
            }
        }
        out.add(sb.toString());
        return out;
    }

    /** Removes [Red], [Color1], [>100], [$-409] (keeping a currency symbol) from a section. */
    static String stripTags(String sec) {
        StringBuilder sb = new StringBuilder();
        boolean q = false;
        for (int i = 0; i < sec.length(); i++) {
            char c = sec.charAt(i);
            if (c == '"') q = !q;
            if (!q && c == '[') {
                int j = sec.indexOf(']', i);
                if (j < 0) break;
                String tag = sec.substring(i + 1, j);
                if (tag.startsWith("$")) {
                    int dash = tag.indexOf('-');
                    String sym = dash > 0 ? tag.substring(1, dash) : tag.substring(1);
                    if (!sym.isEmpty()) sb.append('"').append(sym).append('"');
                } else if (tag.equalsIgnoreCase("h") || tag.equalsIgnoreCase("hh") || tag.equalsIgnoreCase("m")
                        || tag.equalsIgnoreCase("mm") || tag.equalsIgnoreCase("s") || tag.equalsIgnoreCase("ss")) {
                    sb.append('[').append(tag).append(']');
                }
                i = j;
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    /** True if the code formats dates / times. */
    public static boolean isDateCode(String code) {
        if (code == null || code.isEmpty()) return false;
        String sec = stripTags(sections(code).get(0));
        boolean q = false;
        for (int i = 0; i < sec.length(); i++) {
            char c = sec.charAt(i);
            if (c == '"') {
                q = !q;
                continue;
            }
            if (q) continue;
            if (c == '\\' || c == '_' || c == '*') {
                i++;
                continue;
            }
            char l = Character.toLowerCase(c);
            if (l == 'y' || l == 'd' || l == 'h' || l == 's' || l == 'm' || l == '[') return true;
            if ((c == 'A' || c == 'a') && sec.regionMatches(true, i, "AM/PM", 0, 5)) return true;
        }
        return false;
    }

    // ---------------- entry point ----------------

    public static String format(double v, String code) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return "#NUM!";
        if (code == null || code.trim().isEmpty() || code.trim().equalsIgnoreCase("general")) {
            return FormulaEngine.general(v);
        }
        try {
            List<String> secs = sections(code);
            String sec;
            boolean autoMinus = false;
            double x = v;
            if (secs.size() == 1) {
                sec = secs.get(0);
                if (v < 0) autoMinus = true;
            } else if (v > 0 || (v == 0 && secs.size() < 3)) {
                sec = secs.get(0);
            } else if (v < 0) {
                sec = secs.get(1);
            } else {
                sec = secs.get(2);
            }
            x = Math.abs(v);
            sec = stripTags(sec);
            if (sec.trim().equalsIgnoreCase("general")) {
                return (autoMinus ? "-" : "") + FormulaEngine.general(x);
            }
            if (isDateCode(sec)) {
                if (v < 0) return "########";
                return formatDate(v, sec);
            }
            String body = formatNumber(x, sec);
            if (body == null) return FormulaEngine.general(v);
            return (autoMinus && !isZeroText(body) ? "-" : "") + body;
        } catch (RuntimeException e) {
            return FormulaEngine.general(v);
        }
    }

    private static boolean isZeroText(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '1' && c <= '9') return false;
        }
        return true;
    }

    // ---------------- numbers ----------------

    private static String formatNumber(double x, String sec) {
        // tokenise literals vs. numeric pattern
        StringBuilder prefix = new StringBuilder(), suffix = new StringBuilder();
        StringBuilder pat = new StringBuilder(); // placeholders, '.', ',', 'E+', literal chars inside the number
        int percents = 0;
        boolean seenPlaceholder = false, patDone = false;
        boolean q = false;
        List<Object[]> toks = new ArrayList<>(); // {char, literalFlag}
        for (int i = 0; i < sec.length(); i++) {
            char c = sec.charAt(i);
            if (q) {
                if (c == '"') q = false;
                else toks.add(new Object[]{c, true});
                continue;
            }
            if (c == '"') {
                q = true;
            } else if (c == '\\' && i + 1 < sec.length()) {
                toks.add(new Object[]{sec.charAt(++i), true});
            } else if (c == '_' && i + 1 < sec.length()) {
                i++;
                toks.add(new Object[]{' ', true});
            } else if (c == '*' && i + 1 < sec.length()) {
                i++;
            } else if (c == '@') {
                return null;
            } else {
                toks.add(new Object[]{c, false});
            }
        }
        int ePos = -1;
        int firstPh = -1;
        for (int i = 0; i < toks.size(); i++) {
            Object[] t = toks.get(i);
            char c = (Character) t[0];
            if (!(Boolean) t[1] && (c == '0' || c == '#' || c == '?') && firstPh < 0) firstPh = i;
            if (firstPh >= 0 && i + 1 < toks.size() && !(Boolean) t[1] && (c == 'E' || c == 'e')) {
                Character n = (Character) toks.get(i + 1)[0];
                if ((n == '+' || n == '-') && ePos < 0) ePos = i;
            }
        }
        int first = -1, last = -1;
        for (int i = 0; i < toks.size(); i++) {
            Object[] t = toks.get(i);
            char c = (Character) t[0];
            boolean lit = (Boolean) t[1];
            if (ePos >= 0 && i >= ePos) break;
            if (!lit && (c == '0' || c == '#' || c == '?')) {
                if (first < 0) first = i;
                last = i;
            }
        }
        for (Object[] t : toks) {
            if (!(Boolean) t[1] && (Character) t[0] == '%') percents++;
        }
        if (first < 0) {
            // no placeholders: plain literal text (e.g. "N/A" or "Zero")
            StringBuilder sb = new StringBuilder();
            for (Object[] t : toks) {
                if ((Boolean) t[1] || (Character) t[0] != '%') sb.append((Character) t[0]);
            }
            return sb.toString();
        }
        int numEnd = last;
        int expDigits = 0;
        boolean expPlus = false;
        if (ePos > 0) {
            expPlus = (Character) toks.get(ePos + 1)[0] == '+';
            int j = ePos + 2;
            while (j < toks.size() && (Character) toks.get(j)[0] == '0') {
                expDigits++;
                j++;
            }
        }
        // trailing commas right after the last placeholder scale by 1000
        int scale = 0;
        int after = last + 1;
        while (ePos < 0 && after < toks.size() && (Character) toks.get(after)[0] == ',' && !(Boolean) toks.get(after)[1]) {
            scale++;
            after++;
        }
        StringBuilder pre = new StringBuilder(), post = new StringBuilder();
        for (int i = 0; i < first; i++) {
            if ((Boolean) toks.get(i)[1] || (Character) toks.get(i)[0] != '%') pre.append((Character) toks.get(i)[0]);
            else pre.append('%');
        }
        int postStart = ePos > 0 ? ePos + 2 + expDigits : after;
        for (int i = postStart; i < toks.size(); i++) post.append((Character) toks.get(i)[0]);
        // numeric portion
        List<Object[]> num = toks.subList(first, last + 1);
        int dot = -1;
        for (int i = 0; i < num.size(); i++) {
            if (!(Boolean) num.get(i)[1] && (Character) num.get(i)[0] == '.') {
                dot = i;
                break;
            }
        }
        List<Object[]> ip = dot >= 0 ? num.subList(0, dot) : num;
        List<Object[]> fp = dot >= 0 ? num.subList(dot + 1, num.size()) : new ArrayList<Object[]>();
        boolean thousands = false;
        int minInt = 0;
        boolean intLiterals = false;
        for (Object[] t : ip) {
            char c = (Character) t[0];
            if ((Boolean) t[1]) intLiterals = true;
            else if (c == ',') thousands = true;
            else if (c == '0') minInt++;
            else if (c != '#' && c != '?') intLiterals = true;
        }
        int decimals = 0, minDec = 0;
        for (Object[] t : fp) {
            char c = (Character) t[0];
            if ((Boolean) t[1]) continue;
            if (c == '0' || c == '#' || c == '?') {
                decimals++;
                if (c == '0') minDec = decimals;
            }
        }
        double val = x;
        for (int i = 0; i < percents; i++) val *= 100;
        for (int i = 0; i < scale; i++) val /= 1000;

        String body;
        if (ePos > 0) {
            if (val == 0) {
                body = digitsMantissa(0, decimals, minDec) + "E+" + pad("0", expDigits);
            } else {
                int exp = (int) Math.floor(Math.log10(val));
                double mant = val / Math.pow(10, exp);
                BigDecimal bd = new BigDecimal(mant).setScale(decimals, RoundingMode.HALF_UP);
                if (bd.compareTo(BigDecimal.TEN) >= 0) {
                    exp++;
                    bd = new BigDecimal(val / Math.pow(10, exp)).setScale(decimals, RoundingMode.HALF_UP);
                }
                String m = trimDecimals(bd.toPlainString(), minDec);
                String es = String.valueOf(Math.abs(exp));
                body = m + "E" + (exp < 0 ? "-" : (expPlus ? "+" : "")) + pad(es, expDigits);
            }
        } else {
            BigDecimal bd = new BigDecimal(val).setScale(decimals, RoundingMode.HALF_UP);
            String plain = bd.toPlainString();
            String ints = plain, fracs = "";
            int d = plain.indexOf('.');
            if (d >= 0) {
                ints = plain.substring(0, d);
                fracs = plain.substring(d + 1);
            }
            // trim optional decimals
            int keep = fracs.length();
            while (keep > minDec && fracs.charAt(keep - 1) == '0') keep--;
            fracs = fracs.substring(0, keep);
            if (ints.equals("0") && minInt == 0) ints = "";
            if (intLiterals && !thousands) {
                ints = fillPattern(ints, ip);
            } else {
                while (ints.length() < minInt) ints = "0" + ints;
                if (thousands) ints = group(ints);
            }
            // '?' placeholders pad with spaces (approximate: treated as '#')
            body = ints + (fracs.isEmpty() && dot < 0 ? "" : (fracs.isEmpty() ? (decimals > 0 && minDec == 0 ? "" : "") : "." + fracs));
            if (dot >= 0 && fracs.isEmpty() && decimals == 0) body = ints;
            if (body.isEmpty()) body = ints.isEmpty() && fracs.isEmpty() && minInt == 0 ? "" : body;
        }
        return pre + body + post;
    }

    private static String rep(char c, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) sb.append(c);
        return sb.toString();
    }

    private static String digitsMantissa(double m, int decimals, int minDec) {
        return trimDecimals(new BigDecimal(m).setScale(decimals, RoundingMode.HALF_UP).toPlainString(), minDec);
    }

    private static String trimDecimals(String plain, int minDec) {
        int d = plain.indexOf('.');
        if (d < 0) return plain;
        String frac = plain.substring(d + 1);
        int keep = frac.length();
        while (keep > minDec && frac.charAt(keep - 1) == '0') keep--;
        return keep == 0 ? plain.substring(0, d) : plain.substring(0, d) + "." + frac.substring(0, keep);
    }

    private static String pad(String s, int n) {
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() < n) sb.insert(0, '0');
        return sb.toString();
    }

    private static String group(String ints) {
        StringBuilder sb = new StringBuilder();
        int n = ints.length();
        for (int i = 0; i < n; i++) {
            sb.append(ints.charAt(i));
            int rem = n - 1 - i;
            if (rem > 0 && rem % 3 == 0) sb.append(',');
        }
        return sb.toString();
    }

    /** Digits poured into a pattern such as 000-0000 from the right. */
    private static String fillPattern(String digits, List<Object[]> ip) {
        StringBuilder out = new StringBuilder();
        int di = digits.length() - 1;
        for (int i = ip.size() - 1; i >= 0; i--) {
            char c = (Character) ip.get(i)[0];
            boolean lit = (Boolean) ip.get(i)[1];
            if (lit || (c != '0' && c != '#' && c != '?')) {
                out.append(c);
            } else if (di >= 0) {
                out.append(digits.charAt(di--));
            } else if (c == '0') {
                out.append('0');
            } else if (c == '?') {
                out.append(' ');
            }
        }
        while (di >= 0) out.append(digits.charAt(di--));
        return out.reverse().toString();
    }

    // ---------------- dates and times ----------------

    private static String formatDate(double serial, String sec) {
        long days = (long) Math.floor(serial);
        double frac = serial - days;
        boolean wantMs = sec.matches("(?s).*s+\\.0+.*");
        long msTotal = wantMs ? Math.round(frac * 86400000.0) : Math.round(frac * 86400.0) * 1000L;
        if (msTotal >= 86400000L) {
            msTotal -= 86400000L;
            days++;
        }
        long secs = msTotal / 1000;
        long[] ymd = FormulaEngine.civilFromDays(days - 25569L);
        int dow = (int) (((days - 25569L) % 7 + 11) % 7); // 1970-01-01 = Thursday(4); 0 = Sunday
        // tokenise
        List<String> toks = new ArrayList<>();
        boolean q = false;
        for (int i = 0; i < sec.length(); i++) {
            char c = sec.charAt(i);
            if (q) {
                if (c == '"') q = false;
                else toks.add("'" + c);
                continue;
            }
            if (c == '"') {
                q = true;
            } else if (c == '\\' && i + 1 < sec.length()) {
                toks.add("'" + sec.charAt(++i));
            } else if (c == '_' && i + 1 < sec.length()) {
                i++;
                toks.add("' ");
            } else if (c == '*' && i + 1 < sec.length()) {
                i++;
            } else if (c == '[') {
                int j = sec.indexOf(']', i);
                if (j < 0) break;
                toks.add("[" + sec.substring(i + 1, j).toLowerCase(Locale.ROOT));
                i = j;
            } else if (sec.regionMatches(true, i, "AM/PM", 0, 5)) {
                toks.add("AMPM");
                i += 4;
            } else if (sec.regionMatches(true, i, "A/P", 0, 3)) {
                toks.add("AP");
                i += 2;
            } else if ("ymdhsYMDHS".indexOf(c) >= 0) {
                char l = Character.toLowerCase(c);
                int j = i;
                while (j < sec.length() && Character.toLowerCase(sec.charAt(j)) == l) j++;
                toks.add(rep(l, j - i));
                i = j - 1;
            } else if (c == '.' && i + 1 < sec.length() && sec.charAt(i + 1) == '0') {
                int j = i + 1;
                while (j < sec.length() && sec.charAt(j) == '0') j++;
                toks.add("." + (j - i - 1));
                i = j - 1;
            } else {
                toks.add("'" + c);
            }
        }
        boolean ampm = toks.contains("AMPM") || toks.contains("AP");
        long h = secs / 3600, mi = (secs % 3600) / 60, s = secs % 60;
        long ms = msTotal % 1000;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < toks.size(); i++) {
            String t = toks.get(i);
            char k = t.charAt(0);
            if (k == '\'') {
                sb.append(t.substring(1));
            } else if (t.equals("AMPM")) {
                sb.append(h >= 12 ? "PM" : "AM");
            } else if (t.equals("AP")) {
                sb.append(h >= 12 ? "P" : "A");
            } else if (k == '[') {
                String u = t.substring(1);
                long total = (long) Math.floor(serial * 86400.0 + 0.5);
                if (u.startsWith("h")) sb.append(u.length() > 1 ? pad(String.valueOf(total / 3600), 2) : String.valueOf(total / 3600));
                else if (u.startsWith("m")) sb.append(u.length() > 1 ? pad(String.valueOf(total / 60), 2) : String.valueOf(total / 60));
                else sb.append(u.length() > 1 ? pad(String.valueOf(total), 2) : String.valueOf(total));
            } else if (k == 'y') {
                sb.append(t.length() >= 3 ? pad(String.valueOf(ymd[0]), 4) : pad(String.valueOf(ymd[0] % 100), 2));
            } else if (k == 'd') {
                if (t.length() == 1) sb.append(ymd[2]);
                else if (t.length() == 2) sb.append(pad(String.valueOf(ymd[2]), 2));
                else if (t.length() == 3) sb.append(DAYS[dow], 0, 3);
                else sb.append(DAYS[dow]);
            } else if (k == 'h') {
                long hh = ampm ? (h % 12 == 0 ? 12 : h % 12) : h;
                sb.append(t.length() == 1 ? String.valueOf(hh) : pad(String.valueOf(hh), 2));
            } else if (k == 's') {
                sb.append(t.length() == 1 ? String.valueOf(s) : pad(String.valueOf(s), 2));
            } else if (k == '.') {
                int n = Integer.parseInt(t.substring(1));
                String f = pad(String.valueOf(ms), 3);
                sb.append('.').append(n <= 3 ? f.substring(0, n) : f);
            } else if (k == 'm') {
                boolean minute = t.length() <= 2 && isMinute(toks, i);
                if (minute) {
                    sb.append(t.length() == 1 ? String.valueOf(mi) : pad(String.valueOf(mi), 2));
                } else if (t.length() == 1) {
                    sb.append(ymd[1]);
                } else if (t.length() == 2) {
                    sb.append(pad(String.valueOf(ymd[1]), 2));
                } else if (t.length() == 3) {
                    sb.append(MONTHS[(int) ymd[1] - 1], 0, 3);
                } else if (t.length() == 4) {
                    sb.append(MONTHS[(int) ymd[1] - 1]);
                } else {
                    sb.append(MONTHS[(int) ymd[1] - 1], 0, 1);
                }
            }
        }
        return sb.toString();
    }

    /** 'm' means minutes right after an hour token or right before a seconds token. */
    private static boolean isMinute(List<String> toks, int i) {
        for (int j = i - 1; j >= 0; j--) {
            String t = toks.get(j);
            if (t.charAt(0) == '\'') continue;
            if (t.charAt(0) == 'h' || t.startsWith("[h")) return true;
            break;
        }
        for (int j = i + 1; j < toks.size(); j++) {
            String t = toks.get(j);
            if (t.charAt(0) == '\'') continue;
            if (t.charAt(0) == 's' || t.startsWith("[s")) return true;
            break;
        }
        return false;
    }

    // ---------------- parsing typed dates / times ----------------

    private static final Pattern TIME = Pattern.compile(
            "^(\\d{1,2}):(\\d{2})(?::(\\d{2}))?\\s*([AaPp][Mm])?$");
    private static final Pattern ISO = Pattern.compile("^(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})$");
    private static final Pattern DMY = Pattern.compile("^(\\d{1,2})[-/.](\\d{1,2})[-/.](\\d{2,4})$");
    private static final Pattern DMON = Pattern.compile("^(\\d{1,2})[- ]([A-Za-z]{3,9})[- ,]+(\\d{2,4})$");

    /** Parses "2024-01-05", "5/1/2024", "5-Jan-24", "14:30", "2:30 PM", or date + time into an Excel serial. */
    public static Double parseDateTime(String text) {
        String t = text.trim();
        if (t.isEmpty()) return null;
        String datePart = t, timePart = null;
        int sp = t.lastIndexOf(' ');
        if (t.matches(".*\\s\\d{1,2}:\\d{2}.*")) {
            int idx = t.indexOf(' ', 0);
            Matcher mm = Pattern.compile("^(.*?)\\s+(\\d{1,2}:\\d{2}.*)$").matcher(t);
            if (mm.matches()) {
                datePart = mm.group(1);
                timePart = mm.group(2);
            }
        } else if (TIME.matcher(t).matches()) {
            datePart = null;
            timePart = t;
        }
        Double date = 0.0;
        if (datePart != null) {
            date = parseDate(datePart.trim());
            if (date == null) return null;
        }
        double time = 0;
        if (timePart != null) {
            Matcher m = TIME.matcher(timePart.trim());
            if (!m.matches()) return null;
            int h = Integer.parseInt(m.group(1)), mi = Integer.parseInt(m.group(2));
            int s = m.group(3) == null ? 0 : Integer.parseInt(m.group(3));
            String ap = m.group(4);
            if (ap != null) {
                if (h < 1 || h > 12) return null;
                if (ap.equalsIgnoreCase("pm") && h < 12) h += 12;
                if (ap.equalsIgnoreCase("am") && h == 12) h = 0;
            }
            if (h > 23 || mi > 59 || s > 59) return null;
            time = (h * 3600 + mi * 60 + s) / 86400.0;
        }
        return date + time;
    }

    private static Double parseDate(String d) {
        Matcher m = ISO.matcher(d);
        int y, mo, day;
        if (m.matches()) {
            y = Integer.parseInt(m.group(1));
            mo = Integer.parseInt(m.group(2));
            day = Integer.parseInt(m.group(3));
        } else if ((m = DMY.matcher(d)).matches()) {
            day = Integer.parseInt(m.group(1));
            mo = Integer.parseInt(m.group(2));
            y = fullYear(Integer.parseInt(m.group(3)), m.group(3).length());
        } else if ((m = DMON.matcher(d)).matches()) {
            day = Integer.parseInt(m.group(1));
            mo = monthNumber(m.group(2));
            y = fullYear(Integer.parseInt(m.group(3)), m.group(3).length());
        } else {
            return null;
        }
        if (mo < 1 || mo > 12 || day < 1 || day > 31 || y < 1900) return null;
        long days = FormulaEngine.daysFromCivil(y, mo, day);
        long[] back = FormulaEngine.civilFromDays(days);
        if (back[1] != mo || back[2] != day) return null; // e.g. 31 Feb
        return (double) (days + 25569L);
    }

    private static int fullYear(int y, int digits) {
        if (digits > 2) return y;
        return y < 30 ? 2000 + y : 1900 + y;
    }

    private static int monthNumber(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        for (int i = 0; i < 12; i++) {
            if (MONTHS[i].toLowerCase(Locale.ROOT).startsWith(n) && n.length() >= 3) return i + 1;
        }
        return -1;
    }
}
