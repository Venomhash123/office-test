package com.officelite.app.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/** Offline English spelling and simple grammar checks. Text in other scripts (Hindi etc.) is left alone. */
public final class Proofing {

    /** One finding: text[start,end) with suggested replacements (first is best; may be empty). */
    public static class Issue {
        public final int start, end;
        public final boolean spelling;
        public final String message;
        public final List<String> suggestions;

        Issue(int start, int end, boolean spelling, String message, List<String> suggestions) {
            this.start = start;
            this.end = end;
            this.spelling = spelling;
            this.message = message;
            this.suggestions = suggestions;
        }
    }

    private final Set<String> common = new HashSet<>(), us = new HashSet<>(), gb = new HashSet<>();
    private final Set<String> custom = new HashSet<>();

    private static final String EXTRA = "i a ok okay mr mrs ms dr sh smt kg km email emails online offline website app apps smartphone wifi bluetooth "
            + "aren't can't couldn't didn't doesn't don't hadn't hasn't haven't he'd he'll he's here's how's i'd i'll i'm i've "
            + "isn't it'd it'll it's let's mightn't mustn't needn't shan't she'd she'll she's shouldn't that'll that's there'd "
            + "there's they'd they'll they're they've wasn't we'd we'll we're we've weren't what'll what're what's what've "
            + "when's where's who'd who'll who're who's who've why's won't wouldn't y'all you'd you'll you're you've o'clock "
            + "feeder feeders substation substations busbar breaker breakers kv mw mva kwh mwh scada discom";

    /** Loads the word list (gzip: one word per line, optional tab + u or b for US-only / British-only). */
    public Proofing(InputStream gzipped) throws IOException {
        BufferedReader r = new BufferedReader(new InputStreamReader(new GZIPInputStream(gzipped), "UTF-8"), 1 << 16);
        for (String line; (line = r.readLine()) != null; ) {
            int t = line.indexOf('\t');
            String w = (t < 0 ? line : line.substring(0, t)).toLowerCase(java.util.Locale.ROOT);
            if (t < 0) common.add(w);
            else if (line.charAt(t + 1) == 'u') us.add(w);
            else gb.add(w);
        }
        r.close();
        Collections.addAll(common, EXTRA.split(" "));
    }

    public void addWord(String w) {
        custom.add(w.toLowerCase(java.util.Locale.ROOT));
    }

    public static boolean isWordChar(char c) {
        if (Character.isLetterOrDigit(c)) return true;
        int t = Character.getType(c);
        return t == Character.NON_SPACING_MARK || t == Character.COMBINING_SPACING_MARK || c == '\u200c' || c == '\u200d';
    }

    private boolean in(String w, String lang) {
        if (common.contains(w) || custom.contains(w)) return true;
        if (lang == null || lang.equals("en-US")) return us.contains(w);
        if (lang.equals("en-GB") || lang.equals("en-IN")) return gb.contains(w);
        return us.contains(w) || gb.contains(w);
    }

    /** True when the word is acceptable in this language ("en-US", "en-GB", "en-IN"; null = US). */
    public boolean known(String word, String lang) {
        if (word.length() < 2) return true;
        for (int i = 0; i < word.length(); i++) {
            char c = word.charAt(i);
            if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c == '\'' || c == '\u2019')) return true; // numbers, other scripts
        }
        boolean allCaps = word.equals(word.toUpperCase(java.util.Locale.ROOT));
        if (allCaps && word.length() <= 5) return true; // abbreviations
        String w = word.replace('\u2019', '\'').toLowerCase(java.util.Locale.ROOT);
        if (in(w, lang)) return true;
        if (w.endsWith("'s") && in(w.substring(0, w.length() - 2), lang)) return true;
        return w.endsWith("s'") && in(w.substring(0, w.length() - 1), lang);
    }

    /** Likely corrections, closest first. */
    public List<String> suggest(String word, String lang) {
        String w = word.replace('\u2019', '\'').toLowerCase(java.util.Locale.ROOT);
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (w.length() > 30) return new ArrayList<>();
        List<String> one = edits(w);
        // swaps and doubled letters are the most common typing mistakes
        for (int i = 0; i + 1 < w.length(); i++) {
            String s = w.substring(0, i) + w.charAt(i + 1) + w.charAt(i) + w.substring(i + 2);
            if (in(s, lang)) out.add(s);
        }
        for (int i = 0; i < w.length(); i++) {
            String s = w.substring(0, i) + w.charAt(i) + w.substring(i);
            if (in(s, lang)) out.add(s);
        }
        for (String s : one) if (s.length() > 1 && s.charAt(0) == w.charAt(0) && in(s, lang)) out.add(s);
        for (String s : one) if (s.length() > 1 && in(s, lang)) out.add(s);
        for (int i = 2; i + 2 <= w.length(); i++)
            if (in(w.substring(0, i), lang) && in(w.substring(i), lang)) out.add(w.substring(0, i) + " " + w.substring(i));
        if (out.size() < 3 && w.length() <= 14) {
            for (String s : one) {
                for (String t : edits(s)) {
                    if (t.length() > 2 && t.charAt(0) == w.charAt(0) && in(t, lang)) out.add(t);
                }
                if (out.size() >= 8) break;
            }
        }
        boolean cap = Character.isUpperCase(word.charAt(0));
        boolean all = word.length() > 1 && word.equals(word.toUpperCase(java.util.Locale.ROOT));
        List<String> res = new ArrayList<>();
        for (String s : out) {
            res.add(all ? s.toUpperCase(java.util.Locale.ROOT) : cap ? Character.toUpperCase(s.charAt(0)) + s.substring(1) : s);
            if (res.size() == 8) break;
        }
        return res;
    }

    private static List<String> edits(String w) {
        List<String> r = new ArrayList<>(54 * w.length() + 27);
        for (int i = 0; i <= w.length(); i++) {
            String a = w.substring(0, i), b = w.substring(i);
            if (!b.isEmpty()) r.add(a + b.substring(1));
            if (b.length() > 1) r.add(a + b.charAt(1) + b.charAt(0) + b.substring(2));
            for (char c = 'a'; c <= 'z'; c++) {
                if (!b.isEmpty()) r.add(a + c + b.substring(1));
                r.add(a + c + b);
            }
        }
        return r;
    }

    /** Checks one paragraph. Suggestions for spelling are filled in later by {@link #suggest} (they are slow). */
    public List<Issue> check(String text, String lang) {
        List<Issue> out = new ArrayList<>();
        if ("none".equals(lang) || "hi-IN".equals(lang)) return out;
        int n = text.length();
        String prev = null;
        int prevEnd = -1;
        boolean sentenceStart = true;
        boolean sentenceLike = n > 0 && ".!?".indexOf(text.trim().isEmpty() ? ' ' : text.trim().charAt(text.trim().length() - 1)) >= 0;
        int i = 0;
        while (i < n) {
            char c = text.charAt(i);
            if (isWordChar(c)) {
                int j = i + 1;
                while (j < n && (isWordChar(text.charAt(j))
                        || (text.charAt(j) == '\'' || text.charAt(j) == '\u2019') && j + 1 < n && Character.isLetter(text.charAt(j + 1)))) j++;
                String w = text.substring(i, j);
                boolean address = inAddress(text, i, j);
                if (!address && !known(w, lang)) {
                    out.add(new Issue(i, j, true, "Not in dictionary", new ArrayList<String>()));
                } else if (prev != null && w.equalsIgnoreCase(prev) && text.substring(prevEnd, i).trim().isEmpty()
                        && Character.isLetter(w.charAt(0)) && !w.equalsIgnoreCase("that") && !w.equalsIgnoreCase("had")) {
                    out.add(new Issue(prevEnd, j, false, "Repeated word: " + w, Collections.singletonList("")));
                } else if (w.equals("i")) {
                    if (!address) out.add(new Issue(i, j, false, "\"I\" is written as a capital", Collections.singletonList("I")));
                } else if (sentenceStart && sentenceLike && !address && Character.isLowerCase(w.charAt(0))
                        && w.equals(w.toLowerCase(java.util.Locale.ROOT))) {
                    out.add(new Issue(i, j, false, "Start the sentence with a capital letter",
                            Collections.singletonList(Character.toUpperCase(w.charAt(0)) + w.substring(1))));
                }
                if (prev != null && (prev.equalsIgnoreCase("a") || prev.equalsIgnoreCase("an")) && text.substring(prevEnd, i).equals(" ")) {
                    article(out, text, prevEnd - prev.length(), prev, w);
                }
                prev = w;
                prevEnd = j;
                sentenceStart = false;
                i = j;
                continue;
            }
            if (c == ' ') {
                int j = i;
                while (j < n && text.charAt(j) == ' ') j++;
                if (j - i > 1 && i > 0 && j < n && text.charAt(i - 1) != '.' && text.charAt(i - 1) != '\t')
                    out.add(new Issue(i, j, false, "More than one space", Collections.singletonList(" ")));
                else if (j - i == 1 && i > 0 && j < n && ",;:!?".indexOf(text.charAt(j)) >= 0 && (j + 1 >= n || text.charAt(j + 1) == ' '))
                    out.add(new Issue(i, j + 1, false, "Space before punctuation", Collections.singletonList(String.valueOf(text.charAt(j)))));
                i = j;
                continue;
            }
            if ((c == ',' || c == ';' || c == '?' || c == '!') && i + 1 < n && Character.isLetter(text.charAt(i + 1)) && i > 0
                    && isWordChar(text.charAt(i - 1)) && !inAddress(text, i, i + 1)) {
                out.add(new Issue(i, i + 1, false, "Add a space after \"" + c + "\"", Collections.singletonList(c + " ")));
            }
            if (c == '.' || c == '!' || c == '?') {
                boolean abbreviation = c == '.' && prev != null && (prev.length() == 1 || ABBREV.contains(" " + prev.toLowerCase(java.util.Locale.ROOT) + " "));
                if (!abbreviation && (i + 1 >= n || text.charAt(i + 1) == ' ')) sentenceStart = true;
            }
            prev = null;
            i++;
        }
        return out;
    }

    private static final String ABBREV = " mr mrs ms dr no st vs etc prof sr jr fig rs viz approx dept govt ltd ";

    private static boolean inAddress(String text, int start, int end) {
        int a = start, b = end;
        while (a > 0 && text.charAt(a - 1) != ' ' && text.charAt(a - 1) != '\t') a--;
        while (b < text.length() && text.charAt(b) != ' ' && text.charAt(b) != '\t') b++;
        String t = text.substring(a, b);
        return t.contains("://") || t.startsWith("www.") || t.indexOf('@') >= 0 || t.indexOf('\\') >= 0 || t.matches(".*[A-Za-z]\\.[a-z]{2,4}(/.*)?");
    }

    private static void article(List<Issue> out, String text, int at, String art, String next) {
        if (next.length() < 2 || !next.equals(next.toLowerCase(java.util.Locale.ROOT)) || at < 0) return;
        char f = next.charAt(0);
        if (f < 'a' || f > 'z') return;
        boolean vowel = "aeiou".indexOf(f) >= 0;
        // words whose first sound differs from their first letter
        if (next.startsWith("uni") || next.startsWith("use") || next.startsWith("usu") || next.startsWith("eu") || next.startsWith("one") || next.startsWith("once")) vowel = false;
        if (next.startsWith("hour") || next.startsWith("honest") || next.startsWith("honour") || next.startsWith("honor")) vowel = true;
        boolean isAn = art.equalsIgnoreCase("an");
        if (vowel == isAn) return;
        String fix = vowel ? "an" : "a";
        if (Character.isUpperCase(art.charAt(0))) fix = Character.toUpperCase(fix.charAt(0)) + fix.substring(1);
        out.add(new Issue(at, at + art.length(), false, "Use \"" + fix.toLowerCase(java.util.Locale.ROOT) + "\" before \"" + next + "\"",
                Collections.singletonList(fix)));
    }
}
