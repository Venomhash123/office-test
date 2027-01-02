package com.officelite.app.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.zip.GZIPInputStream;

/** Offline synonyms (WordNet). The file is read through once per lookup; nothing stays in memory. */
public final class Thesaurus {
    private Thesaurus() {
    }

    /** One meaning: its part of speech and the other words for it. */
    public static class Sense {
        public final String part;
        public final List<String> words;

        Sense(String part, List<String> words) {
            this.part = part;
            this.words = words;
        }
    }

    public static List<Sense> lookup(InputStream gzipped, String word) throws IOException {
        LinkedHashSet<String> forms = new LinkedHashSet<>();
        String w = word.trim().toLowerCase(Locale.ROOT);
        forms.add(w);
        if (w.endsWith("ies")) forms.add(w.substring(0, w.length() - 3) + "y");
        if (w.endsWith("es")) forms.add(w.substring(0, w.length() - 2));
        if (w.endsWith("s")) forms.add(w.substring(0, w.length() - 1));
        for (String suf : new String[]{"ing", "ed", "er", "est", "ly"}) {
            if (w.length() > suf.length() + 2 && w.endsWith(suf)) {
                String stem = w.substring(0, w.length() - suf.length());
                forms.add(stem);
                forms.add(stem + "e");
                if (stem.length() > 2 && stem.charAt(stem.length() - 1) == stem.charAt(stem.length() - 2)) forms.add(stem.substring(0, stem.length() - 1));
                if (stem.endsWith("i")) forms.add(stem.substring(0, stem.length() - 1) + "y");
            }
        }
        List<List<Sense>> found = new ArrayList<>();
        for (int i = 0; i < forms.size(); i++) found.add(new ArrayList<Sense>());
        BufferedReader r = new BufferedReader(new InputStreamReader(new GZIPInputStream(gzipped), "UTF-8"), 1 << 16);
        for (String line; (line = r.readLine()) != null; ) {
            String low = line.toLowerCase(Locale.ROOT) + "|";
            int f = 0;
            for (String form : forms) {
                if (low.contains("|" + form + "|")) {
                    String[] p = line.split("\\|");
                    List<String> words = new ArrayList<>();
                    for (int k = 1; k < p.length; k++) if (!p[k].equalsIgnoreCase(form)) words.add(p[k]);
                    String part = p[0].equals("n") ? "noun" : p[0].equals("v") ? "verb" : p[0].equals("a") ? "adjective" : "adverb";
                    if (!words.isEmpty()) found.get(f).add(new Sense(part, words));
                    break;
                }
                f++;
            }
        }
        r.close();
        for (List<Sense> s : found) if (!s.isEmpty()) return s; // the word as typed wins over its stem
        return new ArrayList<>();
    }
}
