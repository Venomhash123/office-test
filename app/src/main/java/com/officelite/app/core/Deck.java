package com.officelite.app.core;

import java.util.ArrayList;
import java.util.List;

/** Slide deck model: each slide has a title, bullet body text and colours. */
public class Deck {

    /** {background, title colour, body colour} as 0xRRGGBB. */
    public static final int[][] THEMES = {
            {0xFFFFFF, 0x1F2937, 0x374151},
            {0x111827, 0xF9FAFB, 0xD1D5DB},
            {0x1E3A8A, 0xFFFFFF, 0xDBEAFE},
            {0x14532D, 0xFFFFFF, 0xDCFCE7},
            {0x7C2D12, 0xFFF7ED, 0xFFEDD5},
            {0xFEF3C7, 0x78350F, 0x92400E},
    };
    public static final String[] THEME_NAMES = {"Light", "Dark", "Ocean", "Forest", "Terracotta", "Sand"};

    public static class Slide {
        public String title = "";
        public String body = "";
        public int bgColor = THEMES[0][0];
        public int titleColor = THEMES[0][1];
        public int bodyColor = THEMES[0][2];

        public void applyTheme(int index) {
            int[] t = THEMES[Math.max(0, Math.min(THEMES.length - 1, index))];
            bgColor = t[0];
            titleColor = t[1];
            bodyColor = t[2];
        }

        public Slide copy() {
            Slide s = new Slide();
            s.title = title;
            s.body = body;
            s.bgColor = bgColor;
            s.titleColor = titleColor;
            s.bodyColor = bodyColor;
            return s;
        }
    }

    public final List<Slide> slides = new ArrayList<>();

    public Deck() {
        Slide s = new Slide();
        s.title = "Title";
        s.body = "Tap to edit";
        slides.add(s);
    }

    public Deck(boolean empty) {
    }
}
