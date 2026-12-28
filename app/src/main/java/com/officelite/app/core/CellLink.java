package com.officelite.app.core;

/** A hyperlink on one cell: a web address, mail or phone link, or a place in this workbook. */
public final class CellLink {
    /** Web/mail/tel address, or "Sheet2!B5" for an internal link. */
    public String target = "";
    public boolean internal;
    public String tip = "";

    public CellLink() {
    }

    public CellLink(String target, boolean internal, String tip) {
        this.target = target;
        this.internal = internal;
        this.tip = tip == null ? "" : tip;
    }

    public CellLink copy() {
        return new CellLink(target, internal, tip);
    }

    String sig() {
        return target + "|" + internal + "|" + tip;
    }

    /** Turns what the user typed into a link: adds https:// to bare web addresses, keeps mailto:/tel:, detects Sheet!A1 places. */
    public static CellLink fromInput(Workbook wb, Sheet def, String text, String tip) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty()) return null;
        RefText r = RefText.parse(wb, def, t);
        if (r != null && (t.indexOf('!') >= 0 || RefText.cell(t) != null || t.contains(":"))) return new CellLink(t, true, tip);
        String low = t.toLowerCase(java.util.Locale.ROOT);
        if (low.startsWith("http://") || low.startsWith("https://") || low.startsWith("mailto:") || low.startsWith("tel:")
                || low.startsWith("ftp://") || low.startsWith("file:")) return new CellLink(t, false, tip);
        if (t.matches("[^@\\s]+@[^@\\s]+\\.[A-Za-z]{2,}")) return new CellLink("mailto:" + t, false, tip);
        if (t.matches("\\+?[0-9][0-9 \\-]{5,}")) return new CellLink("tel:" + t.replace(" ", ""), false, tip);
        return new CellLink("https://" + t, false, tip);
    }

    /** Only these kinds of address may be opened from a cell (no javascript:, intent: and so on). */
    public boolean safeToOpen() {
        if (internal) return true;
        String low = target.toLowerCase(java.util.Locale.ROOT);
        return low.startsWith("http://") || low.startsWith("https://") || low.startsWith("mailto:") || low.startsWith("tel:");
    }
}
