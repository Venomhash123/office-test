package com.officelite.app.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** An ordered list of sheets. */
public class Workbook {

    /**
     * Grid size of a new sheet, sized for a phone: 10,000 rows x 100 columns (A..CV). Opened
     * files that use more are given as much room as they need. Change here to resize.
     */
    public static final int MAX_ROWS = 10_000;
    public static final int MAX_COLS = 100;
    public static final int DEFAULT_ROWS = MAX_ROWS;
    public static final int DEFAULT_COLS = MAX_COLS;

    public final List<Sheet> sheets = new ArrayList<>();

    /** Workbook protection: no adding, deleting, renaming, moving, hiding or unhiding of sheets while set. */
    public boolean lockStructure;
    /** The VBA project of an .xlsm file, kept so that saving as .xlsm does not lose the macros (they are never run here). */
    public byte[] vbaProject;
    /** The format this workbook was opened from (see SheetFormats). */
    public SheetFormats.Type sourceType = SheetFormats.Type.XLSX;
    /** Excel hash of the workbook password ("" = none). */
    public String structureHash = "";

    public boolean structureLocked() {
        return lockStructure;
    }

    public boolean checkStructurePassword(String pw) {
        return structureHash.isEmpty() || structureHash.equalsIgnoreCase(SheetProtection.hashOf(pw));
    }

    /** Moves a sheet to a new position in the tab order (index counts all sheets, hidden ones included). */
    public boolean moveSheet(Sheet sheet, int newIndex) {
        int old = sheets.indexOf(sheet);
        if (old < 0 || sheets.size() < 2) return false;
        newIndex = Math.max(0, Math.min(sheets.size() - 1, newIndex));
        if (newIndex == old) return false;
        sheets.remove(old);
        sheets.add(newIndex, sheet);
        return true;
    }

    /** A copy of the sheet named "<name> (2)" (or the next free number), placed right after the original. */
    public Sheet copySheet(Sheet s) {
        Sheet copy = new Sheet(s.name, s.rowCount, s.colCount);
        copy.restore(s.snapshot());
        copy.copySizesFrom(s);
        copy.hidden = false;
        copy.copyViewFrom(s);
        copy.tabColor = s.tabColor;
        copy.protection = s.protection == null ? null : s.protection.copy();
        String n = null;
        for (int i = 2; n == null || find(n) != null; i++) n = sanitizeName(s.name + " (" + i + ")");
        copy.name = n;
        sheets.add(sheets.indexOf(s) + 1, copy);
        return copy;
    }

    /** Named ranges / constants / lambdas: name -> definition (formula text without '='). Workbook scope. */
    public final java.util.Map<String, String> names = new java.util.LinkedHashMap<>();

    public String findNameKey(String name) {
        if (name == null) return null;
        for (String k : names.keySet()) {
            if (k.equalsIgnoreCase(name)) return k;
        }
        return null;
    }

    public String nameDefinition(String name) {
        String k = findNameKey(name);
        return k == null ? null : names.get(k);
    }

    /** Valid defined name: starts with a letter or _, only letters/digits/_/., not a cell reference. */
    public static boolean validName(String n) {
        if (n == null || n.isEmpty() || n.length() > 255) return false;
        if (!(Character.isLetter(n.charAt(0)) || n.charAt(0) == '_')) return false;
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (!(Character.isLetterOrDigit(c) || c == '_' || c == '.')) return false;
        }
        if (n.matches("(?i)[a-z]{1,3}[0-9]+") || n.matches("(?i)r[0-9]*c[0-9]*")) return false;
        return !(n.equalsIgnoreCase("TRUE") || n.equalsIgnoreCase("FALSE"));
    }

    /** False when every formula already carries a valid computed value (a file just opened with cached results). */
    public boolean needsRecalc = true;
    /** The formula results came with the file (.xlsx), so showing it needs no calculation unless needsRecalc says so. */
    public boolean savedResults;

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
        String old = sheet.name;
        sheet.name = clean;
        for (Sheet o : sheets) for (Pivot p : o.pivots) if (p.srcSheet.equalsIgnoreCase(old)) p.srcSheet = clean;
        return true;
    }

    public boolean remove(Sheet sheet) {
        if (sheets.size() <= 1) return false;
        if (!sheet.hidden && visibleCount() <= 1) return false; // keep one visible sheet
        return sheets.remove(sheet);
    }

    // Structure edits that also fix references written in other sheets (Sheet1!A1).

    private void fixOthers(Sheet edited) {
        for (Sheet o : sheets) {
            o.applyPrefixed(edited.name, edited.lastOp);
            o.applyPivotSources(edited);
        }
    }

    public void insertRows(Sheet s, int at, int n) {
        s.insertRows(at, n);
        fixOthers(s);
    }

    public void deleteRows(Sheet s, int at, int n) {
        s.deleteRows(at, n);
        fixOthers(s);
    }

    public void insertCols(Sheet s, int at, int n) {
        s.insertCols(at, n);
        fixOthers(s);
    }

    public void deleteCols(Sheet s, int at, int n) {
        s.deleteCols(at, n);
        fixOthers(s);
    }

    public boolean insertCells(Sheet s, int r0, int c0, int r1, int c1, boolean shiftDown) {
        boolean ok = s.insertCells(r0, c0, r1, c1, shiftDown);
        if (ok) fixOthers(s);
        return ok;
    }

    public boolean deleteCells(Sheet s, int r0, int c0, int r1, int c1, boolean shiftUp) {
        boolean ok = s.deleteCells(r0, c0, r1, c1, shiftUp);
        if (ok) fixOthers(s);
        return ok;
    }

    public int visibleCount() {
        int n = 0;
        for (Sheet s : sheets) {
            if (!s.hidden) n++;
        }
        return n;
    }

    /** Hides a sheet; refuses to hide the last visible one. */
    public boolean hideSheet(Sheet sheet) {
        if (sheet.hidden) return true;
        if (visibleCount() <= 1) return false;
        sheet.hidden = true;
        return true;
    }

    public void unhideSheet(Sheet sheet) {
        sheet.hidden = false;
    }

    /** First visible sheet (or the first sheet if all were somehow hidden). */
    public Sheet firstVisible() {
        for (Sheet s : sheets) {
            if (!s.hidden) return s;
        }
        sheets.get(0).hidden = false;
        return sheets.get(0);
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
