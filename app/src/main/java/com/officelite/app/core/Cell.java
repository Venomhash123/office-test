package com.officelite.app.core;

/**
 * A single spreadsheet cell. rawContent is exactly what the user typed
 * (plain value or "=formula"). The computed* fields are derived by
 * FormulaEngine and must not be set by UI code.
 */
public class Cell {

    public String rawContent = "";
    public CellFormat format = CellFormat.GENERAL;
    public boolean bold;
    public boolean italic;
    /** ARGB background colour; 0 means none. */
    public int bgColor;

    // Derived state
    public double computedNumber = 0;
    public boolean isNumeric = false;
    public String computedText = "";
    public String error = null;

    /** Value stored in an imported file for a formula we cannot evaluate (e.g. VLOOKUP). */
    public String importedCache = null;

    public Cell() {
    }

    public Cell(String rawContent) {
        this.rawContent = rawContent == null ? "" : rawContent;
    }

    public Cell copy() {
        Cell c = new Cell(this.rawContent);
        c.format = format;
        c.bold = bold;
        c.italic = italic;
        c.bgColor = bgColor;
        c.computedNumber = computedNumber;
        c.isNumeric = isNumeric;
        c.computedText = computedText;
        c.error = error;
        c.importedCache = importedCache;
        return c;
    }

    public boolean isEmpty() {
        return rawContent == null || rawContent.isEmpty();
    }

    public boolean isFormula() {
        return rawContent != null && rawContent.startsWith("=") && rawContent.length() > 1
                && format != CellFormat.TEXT;
    }

    public boolean hasStyle() {
        return format != CellFormat.GENERAL || bold || italic || bgColor != 0;
    }

    public void copyStyleFrom(Cell o) {
        format = o.format;
        bold = o.bold;
        italic = o.italic;
        bgColor = o.bgColor;
    }

    /** What the grid shows for this cell. */
    public String displayText() {
        if (error != null) return error;
        if (isEmpty()) return "";
        if (format == CellFormat.TEXT) return rawContent;
        if (isFormula() || isNumeric) return computedText;
        return rawContent;
    }
}
