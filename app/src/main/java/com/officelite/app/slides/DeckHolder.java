package com.officelite.app.slides;

import com.officelite.app.core.Deck;

/** Hands the deck being edited to the full-screen presenter without serialising it. */
public final class DeckHolder {
    public static Deck deck;
    public static int index;

    private DeckHolder() {
    }
}
