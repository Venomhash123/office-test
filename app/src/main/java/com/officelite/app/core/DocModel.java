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

        public Run() {
        }

        public Run(String text) {
            this.text = text;
        }

        public boolean sameStyle(Run o) {
            return bold == o.bold && italic == o.italic && underline == o.underline
                    && sizePt == o.sizePt && color == o.color;
        }

        public Run copyStyle() {
            Run r = new Run();
            r.bold = bold;
            r.italic = italic;
            r.underline = underline;
            r.sizePt = sizePt;
            r.color = color;
            return r;
        }
    }

    public static class Para {
        public int align = LEFT;
        public final List<Run> runs = new ArrayList<>();

        public String text() {
            StringBuilder sb = new StringBuilder();
            for (Run r : runs) sb.append(r.text);
            return sb.toString();
        }
    }

    public final List<Para> paras = new ArrayList<>();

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
