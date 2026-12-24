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
    public boolean underline;
    /** ARGB text colour; 0 means default (black). */
    public int textColor;
    /** Font size in points; 0 means the default (11). */
    public int fontSize;
    /** Horizontal alignment: 0 general, 1 left, 2 centre, 3 right. */
    public int hAlign;
    /** Legacy: thin black border on all four sides (side styles below override it). */
    public boolean border;
    /** Font family name as saved in the file ("" = default). */
    public String fontName = "";
    public boolean strike;
    /** Vertical alignment: 0 default (middle), 1 top, 2 middle, 3 bottom. */
    public int vAlign;
    public boolean wrap;
    /** Indent level 0..15. */
    public int indent;
    /** Excel textRotation: 0..90 counter-clockwise, 91..180 clockwise (90 + degrees), 255 stacked. */
    public int rotation;
    /** Side border styles: 0 none, 1 thin, 2 medium, 3 thick, 4 dashed, 5 dotted, 6 double. */
    public int bTop, bLeft, bBottom, bRight;
    /** Side border colours (ARGB); 0 = automatic (black). */
    public int cTop, cLeft, cBottom, cRight;
    /** Number format code used when format == CUSTOM. */
    public String numFmt = "";
    /** Name of the named cell style this cell is linked to ("" = none). */
    public String styleName = "";
    /** Protection: the cell can be edited on a protected sheet; its formula is not shown there. */
    public boolean unlocked, formulaHidden;

    // Derived state
    public double computedNumber = 0;
    public boolean isNumeric = false;
    /** The value is a logical TRUE/FALSE (computedNumber is 1/0, isNumeric stays true). */
    public boolean isBool = false;
    /** Anchor key (Sheet.key) when this cell only displays part of a dynamic-array result; -1 otherwise. */
    public long spillAnchor = -1;
    /** On an anchor: size of the spilled array. */
    public int spillRows, spillCols;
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
        c.underline = underline;
        c.textColor = textColor;
        c.fontSize = fontSize;
        c.hAlign = hAlign;
        c.copyStyleFrom(this);
        c.computedNumber = computedNumber;
        c.isNumeric = isNumeric;
        c.isBool = isBool;
        c.spillAnchor = spillAnchor;
        c.spillRows = spillRows;
        c.spillCols = spillCols;
        c.computedText = computedText;
        c.error = error;
        c.importedCache = importedCache;
        return c;
    }

    /** Same stored content and style (derived fields are ignored). */
    public boolean sameStored(Cell o) {
        return o != null && rawContent.equals(o.rawContent) && sameStyle(o);
    }

    public boolean sameStyle(Cell o) {
        return format == o.format && bold == o.bold && italic == o.italic && bgColor == o.bgColor
                && underline == o.underline && textColor == o.textColor && fontSize == o.fontSize
                && hAlign == o.hAlign && border == o.border && fontName.equals(o.fontName) && strike == o.strike
                && vAlign == o.vAlign && wrap == o.wrap && indent == o.indent && rotation == o.rotation
                && bTop == o.bTop && bLeft == o.bLeft && bBottom == o.bBottom && bRight == o.bRight
                && cTop == o.cTop && cLeft == o.cLeft && cBottom == o.cBottom && cRight == o.cRight
                && numFmt.equals(o.numFmt) && styleName.equals(o.styleName);
    }

    public boolean isEmpty() {
        return (rawContent == null || rawContent.isEmpty()) && spillAnchor < 0;
    }

    public boolean isFormula() {
        return rawContent != null && rawContent.startsWith("=") && rawContent.length() > 1
                && format != CellFormat.TEXT;
    }

    public boolean hasStyle() {
        return format != CellFormat.GENERAL || bold || italic || bgColor != 0 || underline || textColor != 0
                || fontSize != 0 || hAlign != 0 || border || !fontName.isEmpty() || strike || vAlign != 0
                || wrap || indent != 0 || rotation != 0 || bTop != 0 || bLeft != 0 || bBottom != 0 || bRight != 0
                || !styleName.isEmpty() || unlocked || formulaHidden;
    }

    public void copyStyleFrom(Cell o) {
        format = o.format;
        bold = o.bold;
        italic = o.italic;
        bgColor = o.bgColor;
        underline = o.underline;
        textColor = o.textColor;
        fontSize = o.fontSize;
        hAlign = o.hAlign;
        border = o.border;
        fontName = o.fontName;
        strike = o.strike;
        vAlign = o.vAlign;
        wrap = o.wrap;
        indent = o.indent;
        rotation = o.rotation;
        bTop = o.bTop;
        bLeft = o.bLeft;
        bBottom = o.bBottom;
        bRight = o.bRight;
        cTop = o.cTop;
        cLeft = o.cLeft;
        cBottom = o.cBottom;
        cRight = o.cRight;
        numFmt = o.numFmt;
        styleName = o.styleName;
        unlocked = o.unlocked;
        formulaHidden = o.formulaHidden;
    }

    /** Effective border style of a side (0 top, 1 left, 2 bottom, 3 right) including the legacy flag. */
    public int sideStyle(int side) {
        int st = side == 0 ? bTop : side == 1 ? bLeft : side == 2 ? bBottom : bRight;
        return st != 0 ? st : (border ? 1 : 0);
    }

    public int sideColor(int side) {
        return side == 0 ? cTop : side == 1 ? cLeft : side == 2 ? cBottom : cRight;
    }

    public void setSide(int side, int style, int color) {
        if (side == 0) {
            bTop = style;
            cTop = color;
        } else if (side == 1) {
            bLeft = style;
            cLeft = color;
        } else if (side == 2) {
            bBottom = style;
            cBottom = color;
        } else {
            bRight = style;
            cRight = color;
        }
    }

    /** Folds the legacy all-sides flag into explicit side styles. */
    public void normalizeBorder() {
        if (!border) return;
        for (int i = 0; i < 4; i++) {
            if (sideStyle(i) == 1 && (i == 0 ? bTop : i == 1 ? bLeft : i == 2 ? bBottom : bRight) == 0) {
                setSide(i, 1, sideColor(i));
            }
        }
        border = false;
    }

    /** What the grid shows for this cell. */
    public String displayText() {
        if (error != null) return error;
        if (isEmpty()) return "";
        if (spillAnchor >= 0) return computedText;
        if (format == CellFormat.TEXT) return rawContent;
        if (isFormula() || isNumeric) return computedText;
        return rawContent;
    }
}
