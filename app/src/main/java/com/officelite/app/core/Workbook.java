package com.officelite.app.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** An ordered list of sheets. */
public class Workbook {

    public static final int DEFAULT_ROWS = 1000;
    public static final int DEFAULT_COLS = 52;

    public final List<Sheet> sheets = new ArrayList<>();

    public Workbook() {
        sheets.add(new Sheet("Sheet1", DEFAULT_ROWS, DEFAULT_COLS));
    }

    public Workbook(boolean empty) {
        // empty workbook for readers to fill
    }

    public Sheet addSheet() {
        int n = sheets.size() + 1;
        String name;
        do {
            name = "Sheet" + n++;
        } while (find(name) != null);
        Sheet s = new Sheet(name, DEFAULT_ROWS, DEFAULT_COLS);
        sheets.add(s);
        return s;
    }

    public Sheet find(String name) {
        if (name == null) return null;
        String n = name.toLowerCase(Locale.ROOT);
        for (Sheet s : sheets) {
            if (s.name.toLowerCase(Locale.ROOT).equals(n)) return s;
        }
        return null;
    }

    public boolean rename(Sheet sheet, String newName) {
        String clean = sanitizeName(newName);
        if (clean.isEmpty()) return false;
        Sheet other = find(clean);
        if (other != null && other != sheet) return false;
        sheet.name = clean;
        return true;
    }

    public boolean remove(Sheet sheet) {
        if (sheets.size() <= 1) return false;
        return sheets.remove(sheet);
    }

    /** Excel sheet-name rules: max 31 chars, none of [ ] : * ? / \ */
    public static String sanitizeName(String name) {
        if (name == null) return "";
        String s = name.replaceAll("[\\[\\]:*?/\\\\]", "_").trim();
        if (s.length() > 31) s = s.substring(0, 31);
        return s;
    }

    /** Reference prefix for formulas, e.g. 'My Sheet'! */
    public static String refPrefix(Sheet s) {
        if (s.name.matches("[A-Za-z_][A-Za-z0-9_]*")) return s.name + "!";
        return "'" + s.name.replace("'", "''") + "'!";
    }
}
