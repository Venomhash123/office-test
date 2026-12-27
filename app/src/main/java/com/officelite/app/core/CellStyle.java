package com.officelite.app.core;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * The formatting of a cell (everything except number format kind). Instances are interned: all cells with the same
 * look share one object, and a cell with default formatting holds just a null reference.
 */
final class CellStyle {
    boolean bold, italic, underline, strike, wrap, border, unlocked, formulaHidden;
    int bgColor, textColor, fontSize, hAlign, vAlign, indent, rotation;
    int bTop, bLeft, bBottom, bRight, cTop, cLeft, cBottom, cRight;
    String fontName = "", numFmt = "", styleName = "";

    private static final Map<CellStyle, CellStyle> POOL = new HashMap<>();

    CellStyle copy() {
        CellStyle c = new CellStyle();
        c.bold = bold;
        c.italic = italic;
        c.underline = underline;
        c.strike = strike;
        c.wrap = wrap;
        c.border = border;
        c.unlocked = unlocked;
        c.formulaHidden = formulaHidden;
        c.bgColor = bgColor;
        c.textColor = textColor;
        c.fontSize = fontSize;
        c.hAlign = hAlign;
        c.vAlign = vAlign;
        c.indent = indent;
        c.rotation = rotation;
        c.bTop = bTop;
        c.bLeft = bLeft;
        c.bBottom = bBottom;
        c.bRight = bRight;
        c.cTop = cTop;
        c.cLeft = cLeft;
        c.cBottom = cBottom;
        c.cRight = cRight;
        c.fontName = fontName;
        c.numFmt = numFmt;
        c.styleName = styleName;
        return c;
    }

    boolean isDefault() {
        return !bold && !italic && !underline && !strike && !wrap && !border && !unlocked && !formulaHidden
                && bgColor == 0 && textColor == 0 && fontSize == 0 && hAlign == 0 && vAlign == 0 && indent == 0
                && rotation == 0 && bTop == 0 && bLeft == 0 && bBottom == 0 && bRight == 0
                && cTop == 0 && cLeft == 0 && cBottom == 0 && cRight == 0
                && fontName.isEmpty() && numFmt.isEmpty() && styleName.isEmpty();
    }

    /** Canonical shared instance for this style; null for the default look. */
    static CellStyle intern(CellStyle s) {
        if (s.isDefault()) return null;
        synchronized (POOL) {
            CellStyle old = POOL.get(s);
            if (old != null) return old;
            POOL.put(s, s);
            return s;
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof CellStyle)) return false;
        CellStyle s = (CellStyle) o;
        return bold == s.bold && italic == s.italic && underline == s.underline && strike == s.strike && wrap == s.wrap
                && border == s.border && unlocked == s.unlocked && formulaHidden == s.formulaHidden
                && bgColor == s.bgColor && textColor == s.textColor && fontSize == s.fontSize && hAlign == s.hAlign
                && vAlign == s.vAlign && indent == s.indent && rotation == s.rotation
                && bTop == s.bTop && bLeft == s.bLeft && bBottom == s.bBottom && bRight == s.bRight
                && cTop == s.cTop && cLeft == s.cLeft && cBottom == s.cBottom && cRight == s.cRight
                && fontName.equals(s.fontName) && numFmt.equals(s.numFmt) && styleName.equals(s.styleName);
    }

    @Override
    public int hashCode() {
        int h = Objects.hash(bold, italic, underline, strike, wrap, border, unlocked, formulaHidden, bgColor, textColor,
                fontSize, hAlign, vAlign, indent, rotation);
        h = h * 31 + Objects.hash(bTop, bLeft, bBottom, bRight, cTop, cLeft, cBottom, cRight);
        return h * 31 + Objects.hash(fontName, numFmt, styleName);
    }
}
