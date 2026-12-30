package com.officelite.app.core;

import java.util.ArrayList;
import java.util.List;

/** Plain document model used by the Word module: paragraphs made of formatted runs. */
public class DocModel {

    public static final int LEFT = 0, CENTER = 1, RIGHT = 2, JUSTIFY = 3;

    public static class Run {
        public String text = "";
        public boolean bold, italic, underline;
        /** Font size in points; 0 means the default size. */
        public int sizePt;
        /** RGB colour (alpha ignored); 0 means default colour. */
        public int color;
        /** Font family name as stored in the file (e.g. "Calibri"); null means the default font. */
        public String font;
        /** RGB highlight (background) colour; 0 means none. */
        public int highlight;
        public boolean strike;
        /** Underline kind when underline is set: 0 single, 1 double, 2 dotted, 3 dashed, 4 wavy, 5 thick. */
        public int ulStyle;
        /** 1 superscript, -1 subscript, 0 normal. */
        public int script;

        public Run() {
        }

        public Run(String text) {
            this.text = text;
        }

        public boolean sameStyle(Run o) {
            return bold == o.bold && italic == o.italic && underline == o.underline
                    && ulStyle == o.ulStyle && strike == o.strike && script == o.script
                    && sizePt == o.sizePt && color == o.color && highlight == o.highlight
                    && (font == null ? o.font == null : font.equals(o.font));
        }

        public Run copyStyle() {
            Run r = new Run();
            r.bold = bold;
            r.italic = italic;
            r.underline = underline;
            r.sizePt = sizePt;
            r.color = color;
            r.font = font;
            r.highlight = highlight;
            r.strike = strike;
            r.ulStyle = ulStyle;
            r.script = script;
            return r;
        }
    }

    public static class Para {
        public int align = LEFT;
        /** Left indent in points. */
        public int indentPt;
        /** Line spacing in percent (100 = single); 0 means default. */
        public int spacingPct;
        /** Paragraph shading RGB; 0 means none. */
        public int shade;
        public boolean border;
        /** Built-in style id such as Heading1, Title, Quote; null for Normal. */
        public String style;
        public final List<Run> runs = new ArrayList<>();

        public String text() {
            StringBuilder sb = new StringBuilder();
            for (Run r : runs) sb.append(r.text);
            return sb.toString();
        }
    }

    public final List<Para> paras = new ArrayList<>();

    /** Which Word package type the document came from / is saved as: docx, docm, dotx or dotm. */
    public String variant = "docx";
    /** Macro project of a .docm/.dotm, kept byte for byte so saving does not destroy it (never run). */
    public byte[] vba;

    public DocModel() {
        paras.add(new Para());
    }

    public String plainText() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < paras.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(paras.get(i).text());
        }
        return sb.toString();
    }
}
