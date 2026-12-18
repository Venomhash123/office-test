package com.officelite.app.sheet;

import android.graphics.Typeface;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Maps spreadsheet font names to the closest typeface Android ships with. The saved name is never changed. */
public final class FontMap {
    private FontMap() {
    }

    /** Font families offered in the picker (name shown, name saved). */
    public static final String[] FAMILIES = {
            "Calibri", "Arial", "Arial Narrow", "Verdana", "Tahoma", "Trebuchet MS", "Segoe UI",
            "Times New Roman", "Georgia", "Cambria", "Garamond", "Book Antiqua",
            "Courier New", "Consolas", "Lucida Console", "Comic Sans MS", "Brush Script MT", "Impact"
    };

    private static final Map<String, Typeface> CACHE = new HashMap<>();

    private static String family(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (n.isEmpty()) return "sans-serif";
        if (n.contains("narrow") || n.contains("condensed")) return "sans-serif-condensed";
        if (n.contains("courier") || n.contains("consolas") || n.contains("lucida console") || n.contains("mono")
                || n.contains("menlo")) return "monospace";
        if (n.contains("times") || n.contains("georgia") || n.contains("cambria") || n.contains("garamond")
                || n.contains("book antiqua") || n.contains("palatino") || n.contains("serif") && !n.contains("sans"))
            return "serif";
        if (n.contains("comic") || n.contains("casual")) return "casual";
        if (n.contains("script") || n.contains("cursive") || n.contains("brush")) return "cursive";
        if (n.contains("impact") || n.contains("black")) return "sans-serif-black";
        if (n.contains("trebuchet") || n.contains("medium")) return "sans-serif-medium";
        return "sans-serif";
    }

    public static Typeface get(String name, boolean bold, boolean italic) {
        String fam = family(name);
        String key = fam + (bold ? "|b" : "") + (italic ? "|i" : "");
        Typeface t = CACHE.get(key);
        if (t == null) {
            int style = bold && italic ? Typeface.BOLD_ITALIC : bold ? Typeface.BOLD : italic ? Typeface.ITALIC
                    : Typeface.NORMAL;
            t = Typeface.create(fam, style);
            if (t == null) t = Typeface.defaultFromStyle(style);
            CACHE.put(key, t);
        }
        return t;
    }
}
