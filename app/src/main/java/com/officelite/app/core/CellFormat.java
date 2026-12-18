package com.officelite.app.core;

/** Number-format kinds supported by OfficeLite Sheet. */
public enum CellFormat {
    GENERAL,
    NUMBER,      // 2 decimals
    INTEGER,
    CURRENCY,    // ₹ 1234.00
    PERCENTAGE,  // value * 100 and %
    DATE,        // Excel serial day number shown as yyyy-mm-dd
    TEXT,        // never evaluated as number/formula
    TIME,        // hh:mm:ss
    CUSTOM;      // Excel format code kept in Cell.numFmt

    public static CellFormat fromName(String name) {
        if (name == null) return GENERAL;
        try {
            return CellFormat.valueOf(name);
        } catch (IllegalArgumentException e) {
            return GENERAL;
        }
    }
}
