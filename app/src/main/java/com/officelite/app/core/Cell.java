package com.officelite.app.core;

/**
 * A single spreadsheet cell. rawContent is exactly what the user typed
 * (plain value or "=formula"). The computed* fields are derived by
 * FormulaEngine and must not be set by UI code.
 */
public class Cell {

    public String rawContent = "";
    public CellFormat format = CellFormat.GENERAL;

    /** Shared, interned formatting; null = default look (a plain data cell pays 4 bytes for its style). */
    private CellStyle st;

    public boolean bold() {
        return st != null && st.bold;
    }

    public void bold(boolean v) {
        if (bold() == v) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.bold = v;
        st = CellStyle.intern(n);
    }

    public boolean italic() {
        return st != null && st.italic;
    }

    public void italic(boolean v) {
        if (italic() == v) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.italic = v;
        st = CellStyle.intern(n);
    }

    public boolean underline() {
        return st != null && st.underline;
    }

    public void underline(boolean v) {
        if (underline() == v) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.underline = v;
        st = CellStyle.intern(n);
    }

    public boolean strike() {
        return st != null && st.strike;
    }

    public void strike(boolean v) {
        if (strike() == v) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.strike = v;
        st = CellStyle.intern(n);
    }

    public boolean wrap() {
        return st != null && st.wrap;
    }

    public void wrap(boolean v) {
        if (wrap() == v) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.wrap = v;
        st = CellStyle.intern(n);
    }

    public boolean border() {
        return st != null && st.border;
    }

    public void border(boolean v) {
        if (border() == v) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.border = v;
        st = CellStyle.intern(n);
    }

    public boolean unlocked() {
        return st != null && st.unlocked;
    }

    public void unlocked(boolean v) {
        if (unlocked() == v) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.unlocked = v;
        st = CellStyle.intern(n);
    }

    public boolean formulaHidden() {
        return st != null && st.formulaHidden;
    }

    public void formulaHidden(boolean v) {
        if (formulaHidden() == v) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.formulaHidden = v;
        st = CellStyle.intern(n);
    }

    public int bgColor() {
        return st == null ? 0 : st.bgColor;
    }

    public void bgColor(int v) {
        if (bgColor() == v) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.bgColor = v;
        st = CellStyle.intern(n);
    }

    public int textColor() {
        return st == null ? 0 : st.textColor;
    }

    public void textColor(int v) {
        if (textColor() == v) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.textColor = v;
        st = CellStyle.intern(n);
    }

    public int fontSize() {
        return st == null ? 0 : st.fontSize;
    }

    public void fontSize(int v) {
        if (fontSize() == v) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.fontSize = v;
        st = CellStyle.intern(n);
    }

    public int hAlign() {
        return st == null ? 0 : st.hAlign;
    }

    public void hAlign(int v) {
        if (hAlign() == v) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.hAlign = v;
        st = CellStyle.intern(n);
    }

    public int vAlign() {
        return st == null ? 0 : st.vAlign;
    }

    public void vAlign(int v) {
        if (vAlign() == v) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.vAlign = v;
        st = CellStyle.intern(n);
    }

    public int indent() {
        return st == null ? 0 : st.indent;
    }

    public void indent(int v) {
        if (indent() == v) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.indent = v;
        st = CellStyle.intern(n);
    }

    public int rotation() {
        return st == null ? 0 : st.rotation;
    }

    public void rotation(int v) {
        if (rotation() == v) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.rotation = v;
        st = CellStyle.intern(n);
    }

    public int bTop() {
        return st == null ? 0 : st.bTop;
    }

    public void bTop(int v) {
        if (bTop() == v) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.bTop = v;
        st = CellStyle.intern(n);
    }

    public int bLeft() {
        return st == null ? 0 : st.bLeft;
    }

    public void bLeft(int v) {
        if (bLeft() == v) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.bLeft = v;
        st = CellStyle.intern(n);
    }

    public int bBottom() {
        return st == null ? 0 : st.bBottom;
    }

    public void bBottom(int v) {
        if (bBottom() == v) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.bBottom = v;
        st = CellStyle.intern(n);
    }

    public int bRight() {
        return st == null ? 0 : st.bRight;
    }

    public void bRight(int v) {
        if (bRight() == v) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.bRight = v;
        st = CellStyle.intern(n);
    }

    public int cTop() {
        return st == null ? 0 : st.cTop;
    }

    public void cTop(int v) {
        if (cTop() == v) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.cTop = v;
        st = CellStyle.intern(n);
    }

    public int cLeft() {
        return st == null ? 0 : st.cLeft;
    }

    public void cLeft(int v) {
        if (cLeft() == v) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.cLeft = v;
        st = CellStyle.intern(n);
    }

    public int cBottom() {
        return st == null ? 0 : st.cBottom;
    }

    public void cBottom(int v) {
        if (cBottom() == v) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.cBottom = v;
        st = CellStyle.intern(n);
    }

    public int cRight() {
        return st == null ? 0 : st.cRight;
    }

    public void cRight(int v) {
        if (cRight() == v) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.cRight = v;
        st = CellStyle.intern(n);
    }

    public String fontName() {
        return st == null ? "" : st.fontName;
    }

    public void fontName(String v) {
        if (v == null) v = "";
        if (fontName().equals(v)) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.fontName = v;
        st = CellStyle.intern(n);
    }

    public String numFmt() {
        return st == null ? "" : st.numFmt;
    }

    public void numFmt(String v) {
        if (v == null) v = "";
        if (numFmt().equals(v)) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.numFmt = v;
        st = CellStyle.intern(n);
    }

    public String styleName() {
        return st == null ? "" : st.styleName;
    }

    public void styleName(String v) {
        if (v == null) v = "";
        if (styleName().equals(v)) return;
        CellStyle n = st == null ? new CellStyle() : st.copy();
        n.styleName = v;
        st = CellStyle.intern(n);
    }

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
        return format == o.format && st == o.st;
    }

    public boolean isEmpty() {
        return (rawContent == null || rawContent.isEmpty()) && spillAnchor < 0;
    }

    public boolean isFormula() {
        return rawContent != null && rawContent.startsWith("=") && rawContent.length() > 1
                && format != CellFormat.TEXT;
    }

    public boolean hasStyle() {
        return format != CellFormat.GENERAL || st != null;
    }

    public void copyStyleFrom(Cell o) {
        format = o.format;
        st = o.st;
    }

    /** Effective border style of a side (0 top, 1 left, 2 bottom, 3 right) including the legacy flag. */
    public int sideStyle(int side) {
        int s = side == 0 ? bTop() : side == 1 ? bLeft() : side == 2 ? bBottom() : bRight();
        return s != 0 ? s : (border() ? 1 : 0);
    }

    public int sideColor(int side) {
        return side == 0 ? cTop() : side == 1 ? cLeft() : side == 2 ? cBottom() : cRight();
    }

    public void setSide(int side, int style, int color) {
        if (side == 0) {
            bTop(style);
            cTop(color);
        } else if (side == 1) {
            bLeft(style);
            cLeft(color);
        } else if (side == 2) {
            bBottom(style);
            cBottom(color);
        } else {
            bRight(style);
            cRight(color);
        }
    }

    /** Folds the legacy all-sides flag into explicit side styles. */
    public void normalizeBorder() {
        if (!border()) return;
        for (int i = 0; i < 4; i++) {
            if (sideStyle(i) == 1 && (i == 0 ? bTop() : i == 1 ? bLeft() : i == 2 ? bBottom() : bRight()) == 0) {
                setSide(i, 1, sideColor(i));
            }
        }
        border(false);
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
