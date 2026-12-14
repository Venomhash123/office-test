package com.officelite.app.word;

import android.text.style.TypefaceSpan;

/** A font span that remembers the document font name (e.g. "Calibri") and maps it to an Android family. */
public class DocFontSpan extends TypefaceSpan {

    public final String name;

    public DocFontSpan(String name) {
        super(familyFor(name));
        this.name = name;
    }

    public static String familyFor(String name) {
        if (name == null) return "sans-serif";
        String n = name.toLowerCase(java.util.Locale.ROOT);
        if (n.contains("courier") || n.contains("consolas") || n.contains("mono") || n.contains("lucida console")) {
            return "monospace";
        }
        if (n.contains("times") || n.contains("georgia") || n.contains("cambria") || n.contains("garamond")
                || n.contains("palatino") || n.contains("book antiqua") || n.contains("serif") && !n.contains("sans")) {
            return "serif";
        }
        if (n.contains("comic") || n.contains("segoe script") || n.contains("brush")) return "casual";
        if (n.contains("narrow") || n.contains("condensed")) return "sans-serif-condensed";
        return "sans-serif";
    }

    /** Fonts offered in the font picker. */
    public static final String[] CHOICES = {"Calibri", "Arial", "Times New Roman", "Cambria", "Georgia", "Verdana",
            "Tahoma", "Trebuchet MS", "Arial Narrow", "Courier New", "Consolas", "Comic Sans MS"};
}
