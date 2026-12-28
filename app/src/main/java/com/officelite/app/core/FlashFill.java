package com.officelite.app.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Flash Fill: learns a text transformation from the examples the user typed in one column and
 * applies it to the other rows. The program is a concatenation of constants and pieces of the
 * cells to the left (word n, first/last word, characters before/after a delimiter, first or last
 * n characters, digits only, letters only, with optional UPPER / lower / Proper / initial).
 */
public final class FlashFill {
    private FlashFill() {
    }

    // ---- atoms ----
    private static final int ALL = 0, WORD = 1, WORD_END = 2, LEFT = 3, RIGHT = 4, BEFORE = 5, AFTER = 6, BEFORE_LAST = 7, AFTER_LAST = 8,
            DIGITS = 9, LETTERS = 10, SKIP_LEFT = 11, SKIP_RIGHT = 12;
    private static final int T_NONE = 0, T_UP = 1, T_LOW = 2, T_PROPER = 3, T_INITIAL = 4, T_INITIAL_LOW = 5;
    private static final String DELIMS = " ,;-/@._:()|\t";

    private static final class Atom {
        final int src, kind, arg, tr;

        Atom(int src, int kind, int arg, int tr) {
            this.src = src;
            this.kind = kind;
            this.arg = arg;
            this.tr = tr;
        }

        /** Constant piece when src < 0. */
        String eval(String[] in) {
            String s = in[src];
            String r;
            switch (kind) {
                case ALL: r = s; break;
                case WORD: { List<String> w = words(s); r = arg < w.size() ? w.get(arg) : null; break; }
                case WORD_END: { List<String> w = words(s); r = arg < w.size() ? w.get(w.size() - 1 - arg) : null; break; }
                case LEFT: r = s.length() >= arg ? s.substring(0, arg) : null; break;
                case RIGHT: r = s.length() >= arg ? s.substring(s.length() - arg) : null; break;
                case SKIP_LEFT: r = s.length() > arg ? s.substring(arg) : null; break;
                case SKIP_RIGHT: r = s.length() > arg ? s.substring(0, s.length() - arg) : null; break;
                case BEFORE: { int i = s.indexOf((char) arg); r = i > 0 ? s.substring(0, i) : null; break; }
                case AFTER: { int i = s.indexOf((char) arg); r = i >= 0 && i < s.length() - 1 ? s.substring(i + 1) : null; break; }
                case BEFORE_LAST: { int i = s.lastIndexOf((char) arg); r = i > 0 ? s.substring(0, i) : null; break; }
                case AFTER_LAST: { int i = s.lastIndexOf((char) arg); r = i >= 0 && i < s.length() - 1 ? s.substring(i + 1) : null; break; }
                case DIGITS: { StringBuilder b = new StringBuilder(); for (char ch : s.toCharArray()) if (Character.isDigit(ch)) b.append(ch); r = b.length() > 0 ? b.toString() : null; break; }
                default: { StringBuilder b = new StringBuilder(); for (char ch : s.toCharArray()) if (Character.isLetter(ch)) b.append(ch); r = b.length() > 0 ? b.toString() : null; }
            }
            if (r == null || r.isEmpty()) return null;
            return transform(r, tr);
        }
    }

    private static String transform(String r, int tr) {
        switch (tr) {
            case T_UP: return r.toUpperCase(Locale.ROOT);
            case T_LOW: return r.toLowerCase(Locale.ROOT);
            case T_PROPER: return r.substring(0, 1).toUpperCase(Locale.ROOT) + r.substring(1).toLowerCase(Locale.ROOT);
            case T_INITIAL: return r.substring(0, 1).toUpperCase(Locale.ROOT);
            case T_INITIAL_LOW: return r.substring(0, 1).toLowerCase(Locale.ROOT);
            default: return r;
        }
    }

    static List<String> words(String s) {
        List<String> out = new ArrayList<>();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetterOrDigit(c)) b.append(c);
            else if (b.length() > 0) {
                out.add(b.toString());
                b.setLength(0);
            }
        }
        if (b.length() > 0) out.add(b.toString());
        return out;
    }

    /** A learned program: pieces are atoms, or constants (atom.src == -1 with the text in lit). */
    public static final class Program {
        final List<Atom> atoms = new ArrayList<>();
        final List<String> lits = new ArrayList<>();
        int cost;

        String apply(String[] in) {
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < atoms.size(); i++) {
                Atom a = atoms.get(i);
                if (a == null) b.append(lits.get(i));
                else {
                    String r = a.eval(in);
                    if (r == null) return null;
                    b.append(r);
                }
            }
            return b.toString();
        }
    }

    /** Word / delimiter based pieces are more trustworthy than positional ones when only one example exists. */
    private static int atomCost(Atom a) {
        boolean positional = a.kind == LEFT || a.kind == RIGHT || a.kind == SKIP_LEFT || a.kind == SKIP_RIGHT || a.kind == DIGITS || a.kind == LETTERS;
        return positional ? 3 : 2;
    }

    private static List<Atom> candidateAtoms(int nin) {
        List<Atom> l = new ArrayList<>();
        int[] trs = {T_NONE, T_UP, T_LOW, T_PROPER};
        for (int s = 0; s < nin; s++) {
            for (int tr : trs) {
                l.add(new Atom(s, ALL, 0, tr));
                for (int k = 0; k < 6; k++) {
                    l.add(new Atom(s, WORD, k, tr));
                    l.add(new Atom(s, WORD_END, k, tr));
                }
                for (int n = 1; n <= 8; n++) {
                    l.add(new Atom(s, LEFT, n, tr));
                    l.add(new Atom(s, RIGHT, n, tr));
                    l.add(new Atom(s, SKIP_LEFT, n, tr));
                    l.add(new Atom(s, SKIP_RIGHT, n, tr));
                }
                for (char d : DELIMS.toCharArray()) {
                    l.add(new Atom(s, BEFORE, d, tr));
                    l.add(new Atom(s, AFTER, d, tr));
                    l.add(new Atom(s, BEFORE_LAST, d, tr));
                    l.add(new Atom(s, AFTER_LAST, d, tr));
                }
                l.add(new Atom(s, DIGITS, 0, tr));
                l.add(new Atom(s, LETTERS, 0, tr));
            }
            for (int k = 0; k < 6; k++) {
                l.add(new Atom(s, WORD, k, T_INITIAL));
                l.add(new Atom(s, WORD_END, k, T_INITIAL));
                l.add(new Atom(s, WORD, k, T_INITIAL_LOW));
            }
        }
        return l;
    }

    /** Learns a program from examples (inputs[i] are the cells left of the target, outputs[i] the typed value); null if none fits. */
    public static Program learn(List<String[]> inputs, List<String> outputs) {
        if (inputs.isEmpty()) return null;
        int nin = inputs.get(0).length;
        final List<Atom> cand = candidateAtoms(nin);
        final String[] in0 = inputs.get(0);
        final String out0 = outputs.get(0);
        // evaluation of every atom on the first example, to find where it can match
        final String[] ev = new String[cand.size()];
        for (int i = 0; i < ev.length; i++) ev[i] = cand.get(i).eval(in0);
        final Program[] best = {null};
        final int[] budget = {200000};
        search(0, out0, cand, ev, new ArrayList<Atom>(), new ArrayList<String>(), inputs, outputs, best, budget, 0);
        return best[0];
    }

    private static void search(int pos, String out, List<Atom> cand, String[] ev, List<Atom> at, List<String> lits,
                               List<String[]> inputs, List<String> outputs, Program[] best, int[] budget, int cost) {
        if (budget[0]-- <= 0) return;
        if (at.size() > 8) return;
        if (pos == out.length()) {
            Program p = new Program();
            p.atoms.addAll(at);
            p.lits.addAll(lits);
            // cost: constants and many pieces make a program less trustworthy than a single clean atom
            int c = 0;
            for (int i = 0; i < at.size(); i++) c += at.get(i) == null ? 3 + lits.get(i).length() * 3 : atomCost(at.get(i));
            p.cost = c;
            if (best[0] != null && c >= best[0].cost) return;
            for (int k = 0; k < inputs.size(); k++) {
                String r = p.apply(inputs.get(k));
                if (r == null || !r.equals(outputs.get(k))) return;
            }
            best[0] = p;
            return;
        }
        // atoms that match at this position (longest first)
        List<Integer> hits = new ArrayList<>();
        for (int i = 0; i < ev.length; i++) if (ev[i] != null && out.startsWith(ev[i], pos)) hits.add(i);
        java.util.Collections.sort(hits, (a, b) -> ev[b].length() - ev[a].length());
        int tried = 0;
        for (int i : hits) {
            if (tried++ > 60) break;
            at.add(cand.get(i));
            lits.add(null);
            search(pos + ev[i].length(), out, cand, ev, at, lits, inputs, outputs, best, budget, cost + 2);
            at.remove(at.size() - 1);
            lits.remove(lits.size() - 1);
        }
        // a constant run (merged with a preceding constant)
        boolean prevConst = !at.isEmpty() && at.get(at.size() - 1) == null;
        int maxLen = Math.min(out.length() - pos, 12);
        for (int len = 1; len <= maxLen; len++) {
            String lit = out.substring(pos, pos + len);
            if (prevConst) {
                String old = lits.get(lits.size() - 1);
                lits.set(lits.size() - 1, old + lit);
                search(pos + len, out, cand, ev, at, lits, inputs, outputs, best, budget, cost + 1);
                lits.set(lits.size() - 1, old);
            } else {
                at.add(null);
                lits.add(lit);
                search(pos + len, out, cand, ev, at, lits, inputs, outputs, best, budget, cost + 3);
                at.remove(at.size() - 1);
                lits.remove(lits.size() - 1);
            }
            if (len >= 3 && !hits.isEmpty()) break; // prefer atoms over long constants
        }
    }

    /** Result of {@link #run}. */
    public static final class Result {
        public int filled;
        public int examples;
        public String message;
    }

    /**
     * Fills column col of rows r0..r1: cells already holding a typed value are the examples, the empty cells that have
     * data to their left get the learned value. Only plain typed text/number cells count as examples.
     */
    public static Result run(Sheet s, int r0, int r1, int col) {
        Result res = new Result();
        int nin = Math.min(col, 4);
        if (nin == 0) {
            res.message = "Flash Fill needs data in the column(s) to the left.";
            return res;
        }
        List<String[]> ins = new ArrayList<>();
        List<String> outs = new ArrayList<>();
        List<Integer> todo = new ArrayList<>();
        for (int r = r0; r <= r1; r++) {
            String[] in = new String[nin];
            boolean any = false;
            for (int k = 0; k < nin; k++) {
                Cell c = s.getIfPresent(r, col - nin + k);
                in[k] = c == null ? "" : c.displayText();
                if (!in[k].isEmpty()) any = true;
            }
            if (!any) continue;
            Cell t = s.getIfPresent(r, col);
            String v = t == null ? "" : t.rawContent;
            if (v.isEmpty()) todo.add(r);
            else if (!v.startsWith("=")) {
                ins.add(in);
                outs.add(v);
            }
        }
        res.examples = ins.size();
        if (ins.isEmpty()) {
            res.message = "Type the result for one or two rows first, then run Flash Fill.";
            return res;
        }
        if (todo.isEmpty()) {
            res.message = "No empty cells next to your data to fill.";
            return res;
        }
        // examples that use the nearest source column only get tried first: drop far columns that never help
        Program p = null;
        for (int use = nin; use >= 1 && p == null; use--) {
            List<String[]> sub = new ArrayList<>();
            for (String[] in : ins) {
                String[] x = new String[use];
                System.arraycopy(in, nin - use, x, 0, use);
                sub.add(x);
            }
            p = learn(sub, outs);
            if (p != null) {
                final int u = use;
                for (int r : todo) {
                    String[] x = new String[u];
                    boolean any = false;
                    for (int k = 0; k < u; k++) {
                        Cell c = s.getIfPresent(r, col - u + k);
                        x[k] = c == null ? "" : c.displayText();
                        if (!x[k].isEmpty()) any = true;
                    }
                    if (!any) continue;
                    String v = p.apply(x);
                    if (v == null || v.isEmpty()) continue;
                    s.setRawContent(r, col, v);
                    Cell t = s.get(r, col);
                    if (looksNumeric(v)) t.format = CellFormat.TEXT;
                    res.filled++;
                }
            }
        }
        if (p == null) res.message = "Could not find a pattern in your examples. Type one more example and try again.";
        return res;
    }

    private static boolean looksNumeric(String v) {
        return v.length() > 1 && (v.charAt(0) == '0' && Character.isDigit(v.charAt(1)));
    }
}
