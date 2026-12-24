package com.officelite.app.core;

/**
 * Protection of one sheet: which actions stay allowed once the sheet is protected, and an optional password
 * (stored as the same 16-bit hash Excel uses in xlsx files, so a password set in either app is checked by the other).
 * This is a deterrent against accidental edits, not encryption: that hash is weak by design.
 */
public final class SheetProtection {
    public static final String[] ACTION_NAMES = {
            "Select locked cells", "Select unlocked cells", "Format cells", "Format columns", "Format rows",
            "Insert columns", "Insert rows", "Insert hyperlinks", "Delete columns", "Delete rows",
            "Sort", "Use AutoFilter", "Use PivotTable", "Edit objects (charts, slicers)", "Edit scenarios"};
    public static final int SEL_LOCKED = 0, SEL_UNLOCKED = 1, FORMAT_CELLS = 2, FORMAT_COLS = 3, FORMAT_ROWS = 4,
            INS_COLS = 5, INS_ROWS = 6, INS_LINKS = 7, DEL_COLS = 8, DEL_ROWS = 9, SORT = 10, FILTER = 11, PIVOT = 12,
            OBJECTS = 13, SCENARIOS = 14;

    /** Excel hash of the password ("" = no password). */
    public String hash = "";
    /** allowed[i] = the action ACTION_NAMES[i] is permitted on the protected sheet. */
    public final boolean[] allowed = new boolean[ACTION_NAMES.length];

    public SheetProtection() {
        allowed[SEL_LOCKED] = true;
        allowed[SEL_UNLOCKED] = true;
    }

    public SheetProtection copy() {
        SheetProtection p = new SheetProtection();
        p.hash = hash;
        System.arraycopy(allowed, 0, p.allowed, 0, allowed.length);
        return p;
    }

    public boolean allows(int action) {
        return action >= 0 && action < allowed.length && allowed[action];
    }

    public boolean hasPassword() {
        return !hash.isEmpty();
    }

    public boolean check(String password) {
        return hash.isEmpty() || hash.equalsIgnoreCase(hashOf(password));
    }

    /** The legacy Excel password hash as 4 hex digits; "" for an empty password. */
    public static String hashOf(String password) {
        if (password == null || password.isEmpty()) return "";
        int h = 0;
        for (int i = password.length() - 1; i >= 0; i--) {
            h = ((h >> 14) & 1) | ((h << 1) & 0x7FFF);
            h ^= password.charAt(i);
        }
        h = ((h >> 14) & 1) | ((h << 1) & 0x7FFF);
        h ^= password.length();
        h ^= 0xCE4B;
        return String.format(java.util.Locale.US, "%04X", h & 0xFFFF);
    }

    // xlsx attribute names; the file stores "locked" (true = NOT allowed) for everything except selection flags
    static final String[] ATTR = {"selectLockedCells", "selectUnlockedCells", "formatCells", "formatColumns", "formatRows",
            "insertColumns", "insertRows", "insertHyperlinks", "deleteColumns", "deleteRows", "sort", "autoFilter", "pivotTables",
            "objects", "scenarios"};
    /** Attributes whose file default is "locked" (true). */
    static boolean lockedByDefault(int i) {
        return i >= FORMAT_CELLS && i != OBJECTS && i != SCENARIOS;
    }

    String toXml() {
        StringBuilder sb = new StringBuilder("<sheetProtection sheet=\"1\"");
        if (!hash.isEmpty()) sb.append(" password=\"").append(hash).append("\"");
        for (int i = 0; i < ATTR.length; i++) {
            boolean attr; // value written to the file
            if (i == SEL_LOCKED || i == SEL_UNLOCKED) attr = !allowed[i]; // 1 = selection NOT allowed
            else if (i == OBJECTS || i == SCENARIOS) attr = !allowed[i]; // 1 = locked
            else attr = !allowed[i];
            boolean def = i == SEL_LOCKED || i == SEL_UNLOCKED ? false : lockedByDefault(i);
            if (attr != def) sb.append(' ').append(ATTR[i]).append("=\"").append(attr ? 1 : 0).append("\"");
        }
        return sb.append("/>").toString();
    }

    static SheetProtection fromXml(org.w3c.dom.Element e) {
        if (!truth(e.getAttribute("sheet"), false)) return null;
        SheetProtection p = new SheetProtection();
        String pw = e.getAttribute("password");
        p.hash = pw == null ? "" : pw.trim();
        for (int i = 0; i < ATTR.length; i++) {
            boolean def = i == SEL_LOCKED || i == SEL_UNLOCKED ? false : lockedByDefault(i);
            boolean attr = truth(e.getAttribute(ATTR[i]), def);
            p.allowed[i] = !attr;
        }
        return p;
    }

    private static boolean truth(String v, boolean def) {
        if (v == null || v.isEmpty()) return def;
        return v.equals("1") || v.equalsIgnoreCase("true");
    }
}
