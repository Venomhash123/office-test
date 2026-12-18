package com.officelite.app.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Predefined named cell styles, plus (de)serialisation of custom styles. All original definitions. */
public final class CellStyles {
    private CellStyles() {
    }

    public static final class Named {
        public final String name;
        public final String group;
        public final Cell template;

        Named(String name, String group, Cell template) {
            this.name = name;
            this.group = group;
            this.template = template;
        }
    }

    private static final String[] ACCENT_NAMES = {"Accent1", "Accent2", "Accent3", "Accent4", "Accent5", "Accent6"};
    private static final int[] ACCENTS = {0x4472C4, 0xED7D31, 0xA5A5A5, 0xFFC000, 0x5B9BD5, 0x70AD47};

    private static List<Named> builtin;

    private static int rgb(int c) {
        return 0xFF000000 | c;
    }

    private static int mix(int c, double towardsWhite) {
        int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        r = (int) Math.round(r + (255 - r) * towardsWhite);
        g = (int) Math.round(g + (255 - g) * towardsWhite);
        b = (int) Math.round(b + (255 - b) * towardsWhite);
        return rgb((r << 16) | (g << 8) | b);
    }

    private static void box(Cell c, int style, int color) {
        for (int i = 0; i < 4; i++) c.setSide(i, style, color);
    }

    public static synchronized List<Named> builtins() {
        if (builtin != null) return builtin;
        List<Named> l = new ArrayList<>();
        l.add(new Named("Normal", "Good, Bad and Neutral", new Cell()));
        Cell c = new Cell();
        c.bgColor = rgb(0xC6EFCE);
        c.textColor = rgb(0x006100);
        l.add(new Named("Good", "Good, Bad and Neutral", c));
        c = new Cell();
        c.bgColor = rgb(0xFFC7CE);
        c.textColor = rgb(0x9C0006);
        l.add(new Named("Bad", "Good, Bad and Neutral", c));
        c = new Cell();
        c.bgColor = rgb(0xFFEB9C);
        c.textColor = rgb(0x9C5700);
        l.add(new Named("Neutral", "Good, Bad and Neutral", c));

        c = new Cell();
        c.bold = true;
        c.bgColor = rgb(0xF2F2F2);
        c.textColor = rgb(0xFA7D00);
        box(c, 1, rgb(0x7F7F7F));
        l.add(new Named("Calculation", "Data and Model", c));
        c = new Cell();
        c.bold = true;
        c.bgColor = rgb(0xA5A5A5);
        c.textColor = rgb(0xFFFFFF);
        box(c, 6, rgb(0x3F3F3F));
        l.add(new Named("Check Cell", "Data and Model", c));
        c = new Cell();
        c.italic = true;
        c.textColor = rgb(0x7F7F7F);
        l.add(new Named("Explanatory Text", "Data and Model", c));
        c = new Cell();
        c.bgColor = rgb(0xFFCC99);
        c.textColor = rgb(0x3F3F76);
        box(c, 1, rgb(0x7F7F7F));
        l.add(new Named("Input", "Data and Model", c));
        c = new Cell();
        c.textColor = rgb(0xFA7D00);
        c.setSide(2, 6, rgb(0xFF8001));
        l.add(new Named("Linked Cell", "Data and Model", c));
        c = new Cell();
        c.bgColor = rgb(0xFFFFCC);
        box(c, 1, rgb(0xB2B2B2));
        l.add(new Named("Note", "Data and Model", c));
        c = new Cell();
        c.bold = true;
        c.bgColor = rgb(0xF2F2F2);
        c.textColor = rgb(0x3F3F3F);
        box(c, 1, rgb(0x3F3F3F));
        l.add(new Named("Output", "Data and Model", c));
        c = new Cell();
        c.textColor = rgb(0xFF0000);
        l.add(new Named("Warning Text", "Data and Model", c));

        c = new Cell();
        c.bold = true;
        c.fontSize = 18;
        c.textColor = rgb(0x44546A);
        l.add(new Named("Title", "Titles and Headings", c));
        c = new Cell();
        c.bold = true;
        c.fontSize = 15;
        c.textColor = rgb(0x44546A);
        c.setSide(2, 3, rgb(0x4472C4));
        l.add(new Named("Heading 1", "Titles and Headings", c));
        c = new Cell();
        c.bold = true;
        c.fontSize = 13;
        c.textColor = rgb(0x44546A);
        c.setSide(2, 3, rgb(0xB4C6E7));
        l.add(new Named("Heading 2", "Titles and Headings", c));
        c = new Cell();
        c.bold = true;
        c.textColor = rgb(0x44546A);
        c.setSide(2, 2, rgb(0x8EA9DB));
        l.add(new Named("Heading 3", "Titles and Headings", c));
        c = new Cell();
        c.bold = true;
        c.textColor = rgb(0x44546A);
        l.add(new Named("Heading 4", "Titles and Headings", c));
        c = new Cell();
        c.bold = true;
        c.setSide(0, 1, rgb(0x4472C4));
        c.setSide(2, 6, rgb(0x4472C4));
        l.add(new Named("Total", "Titles and Headings", c));

        double[] tints = {0.8, 0.6, 0.4};
        String[] pct = {"20%", "40%", "60%"};
        for (int t = 0; t < 3; t++) {
            for (int a = 0; a < 6; a++) {
                c = new Cell();
                c.bgColor = mix(ACCENTS[a], tints[t]);
                l.add(new Named(pct[t] + " - " + ACCENT_NAMES[a], "Themed Cell Styles", c));
            }
        }
        for (int a = 0; a < 6; a++) {
            c = new Cell();
            c.bgColor = rgb(ACCENTS[a]);
            c.textColor = rgb(0xFFFFFF);
            c.bold = a != 3;
            l.add(new Named(ACCENT_NAMES[a], "Themed Cell Styles", c));
        }

        c = new Cell();
        c.format = CellFormat.NUMBER;
        l.add(new Named("Comma", "Number Format", c));
        c = new Cell();
        c.format = CellFormat.CURRENCY;
        l.add(new Named("Currency", "Number Format", c));
        c = new Cell();
        c.format = CellFormat.PERCENTAGE;
        l.add(new Named("Percent", "Number Format", c));
        builtin = l;
        return l;
    }

    public static Named find(String name) {
        for (Named n : builtins()) {
            if (n.name.equals(name)) return n;
        }
        return null;
    }

    /** Applies a style template to a cell: every format property is replaced, the content is untouched. */
    public static void apply(Cell target, Cell template) {
        apply(target, template, "");
    }

    /** Same, and links the cell to the named style so a later redefinition can update it. */
    public static void apply(Cell target, Cell template, String styleName) {
        String raw = target.rawContent;
        target.copyStyleFrom(template);
        target.rawContent = raw;
        target.styleName = styleName == null || styleName.equals("Normal") ? "" : styleName;
    }

    /** Re-applies a redefined style to every cell of the workbook that is linked to it. Returns cells changed. */
    public static int restyle(Workbook wb, String styleName, Cell template) {
        int n = 0;
        for (Sheet sh : wb.sheets) {
            for (Long k : sh.snapshotKeys()) {
                int r = Sheet.rowOf(k), c = Sheet.colOf(k);
                Cell cell = sh.getIfPresent(r, c);
                if (cell == null || !styleName.equals(cell.styleName)) continue;
                apply(cell, template, styleName);
                sh.set(r, c, cell);
                n++;
            }
        }
        return n;
    }

    // ---- custom style persistence ----

    private static String esc(String s) {
        return (s == null ? "" : s).replace("%", "%25").replace("\t", "%09").replace("\n", "%0A").replace("|", "%7C");
    }

    private static String unesc(String s) {
        return s.replace("%7C", "|").replace("%0A", "\n").replace("%09", "\t").replace("%25", "%");
    }

    public static String serialize(Cell c) {
        return c.format.name() + "\t" + (c.bold ? 1 : 0) + "\t" + (c.italic ? 1 : 0) + "\t" + (c.underline ? 1 : 0)
                + "\t" + (c.strike ? 1 : 0) + "\t" + c.fontSize + "\t" + c.textColor + "\t" + c.bgColor + "\t" + c.hAlign
                + "\t" + c.vAlign + "\t" + (c.wrap ? 1 : 0) + "\t" + c.indent + "\t" + c.rotation + "\t"
                + c.sideStyle(0) + "\t" + c.sideStyle(1) + "\t" + c.sideStyle(2) + "\t" + c.sideStyle(3) + "\t"
                + c.sideColor(0) + "\t" + c.sideColor(1) + "\t" + c.sideColor(2) + "\t" + c.sideColor(3) + "\t"
                + esc(c.fontName) + "\t" + esc(c.numFmt);
    }

    /** Returns null when the text is not a valid serialised style. */
    public static Cell deserialize(String s) {
        if (s == null) return null;
        String[] p = s.split("\t", -1);
        if (p.length < 23) return null;
        try {
            Cell c = new Cell();
            c.format = CellFormat.valueOf(p[0]);
            c.bold = p[1].equals("1");
            c.italic = p[2].equals("1");
            c.underline = p[3].equals("1");
            c.strike = p[4].equals("1");
            c.fontSize = Integer.parseInt(p[5]);
            c.textColor = Integer.parseInt(p[6]);
            c.bgColor = Integer.parseInt(p[7]);
            c.hAlign = Integer.parseInt(p[8]);
            c.vAlign = Integer.parseInt(p[9]);
            c.wrap = p[10].equals("1");
            c.indent = Integer.parseInt(p[11]);
            c.rotation = Integer.parseInt(p[12]);
            for (int i = 0; i < 4; i++) c.setSide(i, Integer.parseInt(p[13 + i]), Integer.parseInt(p[17 + i]));
            c.fontName = unesc(p[21]);
            c.numFmt = unesc(p[22]);
            return c;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** name -> style, serialised as "name|data" lines. */
    public static String serializeAll(Map<String, Cell> styles) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Cell> e : styles.entrySet()) {
            sb.append(esc(e.getKey())).append('|').append(esc(serialize(e.getValue()))).append('\n');
        }
        return sb.toString();
    }

    public static Map<String, Cell> deserializeAll(String text) {
        Map<String, Cell> out = new LinkedHashMap<>();
        if (text == null) return out;
        for (String line : text.split("\n")) {
            int i = line.indexOf('|');
            if (i <= 0) continue;
            Cell c = deserialize(unesc(line.substring(i + 1)));
            if (c != null) out.put(unesc(line.substring(0, i)), c);
        }
        return out;
    }
}
