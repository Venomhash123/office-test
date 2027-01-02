package com.officelite.app.core;

/** Review > Word Count. */
public final class DocStats {
    public int words, chars, charsNoSpace, paragraphs, hindiWords;

    public static DocStats of(CharSequence text) {
        DocStats s = new DocStats();
        int n = text.length();
        boolean inWord = false, hindi = false, lineHasText = false;
        for (int i = 0; i < n; i++) {
            char c = text.charAt(i);
            if (c == '\n') {
                if (lineHasText) s.paragraphs++;
                lineHasText = false;
            } else if (c != '\uFFFC') {
                if (!Character.isLowSurrogate(c)) {
                    s.chars++;
                    if (!Character.isWhitespace(c) && c != '\u00a0') s.charsNoSpace++;
                }
            }
            boolean sep = Character.isWhitespace(c) || c == '\u00a0' || c == '\uFFFC';
            if (sep) {
                if (inWord && hindi) s.hindiWords++;
                inWord = false;
            } else {
                // a token made only of punctuation or bullets is not a word
                if (!inWord && Character.isLetterOrDigit(c)) {
                    inWord = true;
                    hindi = false;
                    s.words++;
                    lineHasText = true;
                }
                if (c >= '\u0900' && c <= '\u097F') hindi = true;
            }
        }
        if (inWord && hindi) s.hindiWords++;
        if (lineHasText) s.paragraphs++;
        return s;
    }
}
