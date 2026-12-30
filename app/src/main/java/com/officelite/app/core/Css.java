package com.officelite.app.core;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Colour and style-attribute parsing shared by the HTML, MHT, EPUB and ODT readers. */
final class Css {
    private Css() {
    }

    private static final Map<String, Integer> NAMES = new HashMap<>();

    static {
        String[] n = {"black", "000000", "white", "FFFFFF", "red", "FF0000", "green", "008000", "blue", "0000FF", "yellow", "FFFF00",
                "orange", "FFA500", "purple", "800080", "gray", "808080", "grey", "808080", "silver", "C0C0C0", "navy", "000080",
                "maroon", "800000", "teal", "008080", "lime", "00FF00", "aqua", "00FFFF", "cyan", "00FFFF", "fuchsia", "FF00FF",
                "magenta", "FF00FF", "olive", "808000", "brown", "A52A2A", "pink", "FFC0CB", "gold", "FFD700", "darkred", "8B0000",
                "darkgreen", "006400", "darkblue", "00008B", "lightgray", "D3D3D3", "lightgrey", "D3D3D3", "lightblue", "ADD8E6"};
        for (int i = 0; i < n.length; i += 2) NAMES.put(n[i], Integer.parseInt(n[i + 1], 16));
    }

    /** RGB or -1 when the text is not a colour ("transparent", "inherit", "auto" are -1 too). */
    static int color(String v) {
        if (v == null) return -1;
        v = v.trim().toLowerCase(Locale.ROOT);
        if (v.isEmpty()) return -1;
        try {
            if (v.startsWith("#")) {
                String h = v.substring(1);
                if (h.length() == 3) h = "" + h.charAt(0) + h.charAt(0) + h.charAt(1) + h.charAt(1) + h.charAt(2) + h.charAt(2);
                if (h.length() == 6) return Integer.parseInt(h, 16);
                return -1;
            }
            if (v.startsWith("rgb")) {
                int a = v.indexOf('('), b = v.indexOf(')');
                if (a < 0 || b < a) return -1;
                String[] p = v.substring(a + 1, b).split("[,\\s/]+");
                if (p.length < 3) return -1;
                int r = comp(p[0]), g = comp(p[1]), bl = comp(p[2]);
                return (r << 16) | (g << 8) | bl;
            }
        } catch (NumberFormatException e) {
            return -1;
        }
        Integer c = NAMES.get(v);
        return c == null ? -1 : c;
    }

    private static int comp(String s) {
        s = s.trim();
        double d = s.endsWith("%") ? Double.parseDouble(s.substring(0, s.length() - 1)) * 2.55 : Double.parseDouble(s);
        return Math.max(0, Math.min(255, (int) Math.round(d)));
    }

    /** Font size in points from "12pt", "16px", "1.2em", "120%", "large"; 0 when unknown. */
    static int sizePt(String v, int basePt) {
        if (v == null) return 0;
        v = v.trim().toLowerCase(Locale.ROOT);
        try {
            if (v.endsWith("pt")) return Math.round(Float.parseFloat(v.substring(0, v.length() - 2)));
            if (v.endsWith("px")) return Math.round(Float.parseFloat(v.substring(0, v.length() - 2)) * 0.75f);
            if (v.endsWith("em")) return Math.round(Float.parseFloat(v.substring(0, v.length() - 2)) * basePt);
            if (v.endsWith("%")) return Math.round(Float.parseFloat(v.substring(0, v.length() - 1)) * basePt / 100f);
        } catch (NumberFormatException e) {
            return 0;
        }
        switch (v) {
            case "xx-small": return 7;
            case "x-small": return 8;
            case "small": return 10;
            case "medium": return 12;
            case "large": return 14;
            case "x-large": return 18;
            case "xx-large": return 24;
            default: return 0;
        }
    }

    /** Parses "a: b; c: d" into a map with lower-case keys. */
    static Map<String, String> declarations(String style) {
        Map<String, String> m = new HashMap<>();
        if (style == null) return m;
        for (String d : style.split(";")) {
            int i = d.indexOf(':');
            if (i > 0) m.put(d.substring(0, i).trim().toLowerCase(Locale.ROOT), d.substring(i + 1).trim());
        }
        return m;
    }

    static String firstFont(String family) {
        if (family == null) return null;
        String f = family.split(",")[0].trim();
        if (f.length() > 1 && (f.startsWith("'") || f.startsWith("\"")) && f.endsWith(f.substring(0, 1))) f = f.substring(1, f.length() - 1);
        String l = f.toLowerCase(Locale.ROOT);
        if (f.isEmpty() || l.equals("serif") || l.equals("sans-serif") || l.equals("monospace") || l.equals("inherit")) return null;
        return f;
    }

    static String hex(int rgb) {
        return String.format(Locale.ROOT, "%06X", rgb & 0xFFFFFF);
    }
}
