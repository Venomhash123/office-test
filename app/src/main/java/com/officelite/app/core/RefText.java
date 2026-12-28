package com.officelite.app.core;

import java.util.Locale;

/** Parses text such as "Sheet 1'!A1:C10", "'My Sheet'!B2" or "D5" into a sheet and a range. */
public final class RefText {
    public Sheet sheet;
    /** r0, c0, r1, c1 */
    public int[] range;

    private RefText() {
    }

    public static int colFromLetters(String s) {
        int c = 0;
        for (int i = 0; i < s.length(); i++) c = c * 26 + (Character.toUpperCase(s.charAt(i)) - 'A' + 1);
        return c - 1;
    }

    /** One cell like "$B$7" as {row, col}, or null. */
    public static int[] cell(String t) {
        t = t.replace("$", "").trim().toUpperCase(Locale.ROOT);
        int i = 0;
        while (i < t.length() && Character.isLetter(t.charAt(i))) i++;
        if (i == 0 || i > 3 || i == t.length()) return null;
        for (int k = i; k < t.length(); k++) if (!Character.isDigit(t.charAt(k))) return null;
        try {
            return new int[]{Integer.parseInt(t.substring(i)) - 1, colFromLetters(t.substring(0, i))};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** null when the text is not a valid reference to an existing sheet. {@code def} is used when no sheet name is given. */
    public static RefText parse(Workbook wb, Sheet def, String text) {
        if (text == null) return null;
        String t = text.trim();
        if (t.isEmpty()) return null;
        RefText r = new RefText();
        r.sheet = def;
        int bang = t.lastIndexOf('!');
        if (bang >= 0) {
            String n = t.substring(0, bang).trim();
            if (n.length() >= 2 && n.startsWith("'") && n.endsWith("'")) n = n.substring(1, n.length() - 1).replace("''", "'");
            r.sheet = wb.find(n);
            if (r.sheet == null) return null;
            t = t.substring(bang + 1);
        }
        if (r.sheet == null) return null;
        String[] p = t.split(":");
        if (p.length > 2) return null;
        int[] a = cell(p[0]);
        int[] b = p.length == 2 ? cell(p[1]) : a;
        if (a == null || b == null) return null;
        r.range = new int[]{Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.max(a[0], b[0]), Math.max(a[1], b[1])};
        return r;
    }

    public static String name(String sheet) {
        return sheet.matches("[A-Za-z_][A-Za-z0-9_]*") ? sheet : "'" + sheet.replace("'", "''") + "'";
    }

    public static String of(Sheet s, int r, int c) {
        return name(s.name) + "!" + Sheet.cellRef(r, c);
    }
}
