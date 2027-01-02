package com.officelite.app.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Tracked changes: accept / reject, and building them by comparing or combining two documents. */
public final class Revisions {
    private Revisions() {
    }

    public static final int INS = 1, DEL = 2;

    public static boolean any(DocModel d) {
        for (DocModel.Para p : d.paras) {
            if (p.markRev != 0) return true;
            for (DocModel.Run r : p.runs) if (r.rev != 0) return true;
        }
        return false;
    }

    /** Applies (accept) or throws away (reject) every tracked change. Returns a new document. */
    public static DocModel resolve(DocModel d, boolean accept) {
        int keep = accept ? INS : DEL, drop = accept ? DEL : INS;
        DocModel out = new DocModel();
        out.copyPageFrom(d);
        out.paras.clear();
        List<DocModel.Run> carry = null;
        for (DocModel.Para p : d.paras) {
            DocModel.Para q = p.emptyCopy();
            if (carry != null) {
                q.runs.addAll(carry);
                carry = null;
            }
            boolean removed = false;
            for (DocModel.Run r : p.runs) {
                if (r.rev == drop) {
                    removed = true;
                    continue;
                }
                DocModel.Run n = r.copyStyle();
                n.text = r.text;
                if (n.rev == keep) {
                    n.rev = 0;
                    n.revBy = null;
                }
                q.runs.add(n);
            }
            boolean markGone = p.markRev == drop;
            if (p.markRev != 0) {
                q.markRev = 0;
                q.markBy = null;
            }
            if (markGone) { // the break goes away: what is left joins the next paragraph
                if (!q.runs.isEmpty()) carry = new ArrayList<>(q.runs);
                continue;
            }
            if (removed && q.runs.isEmpty() && p.markRev == 0 && q.image == null && !q.pageBreak && q.tableId != 0) continue;
            out.paras.add(q);
        }
        if (carry != null) {
            DocModel.Para last = new DocModel.Para();
            last.runs.addAll(carry);
            out.paras.add(last);
        }
        if (out.paras.isEmpty()) out.paras.add(new DocModel.Para());
        return out;
    }

    // ---- compare ----

    /**
     * The revised document with its differences from the original marked as tracked changes by {@code author}.
     * With {@code combine} the comments of both documents are kept.
     */
    public static DocModel compare(DocModel original, DocModel revised, String author, boolean combine) {
        DocModel a = resolve(original, true), b = resolve(revised, true);
        DocModel out = new DocModel();
        out.copyPageFrom(b);
        out.paras.clear();
        String[] ka = new String[a.paras.size()], kb = new String[b.paras.size()];
        for (int i = 0; i < ka.length; i++) ka[i] = key(a.paras.get(i));
        for (int i = 0; i < kb.length; i++) kb[i] = key(b.paras.get(i));
        int[] match = diff(ka, kb); // match[i] = index in b of paragraph i of a, or -1
        int i = 0, j = 0;
        while (i < ka.length || j < kb.length) {
            if (i < ka.length && match[i] == j && j < kb.length) {
                out.paras.add(merged(a.paras.get(i), b.paras.get(j), author, combine));
                i++;
                j++;
                continue;
            }
            int i2 = i;
            while (i2 < ka.length && match[i2] < 0) i2++;
            int j2 = i2 < ka.length ? match[i2] : kb.length;
            // unmatched block a[i..i2) / b[j..j2): pair up similar paragraphs, the rest is removed or added
            while (i < i2 || j < j2) {
                if (i < i2 && j < j2) {
                    DocModel.Para pa = a.paras.get(i), pb = b.paras.get(j);
                    if (similar(pa, pb)) {
                        out.paras.add(merged(pa, pb, author, combine));
                        i++;
                        j++;
                        continue;
                    }
                    boolean later = false;
                    for (int k = j + 1; k < j2 && k < j + 40; k++) if (similar(pa, b.paras.get(k))) later = true;
                    if (later) {
                        out.paras.add(whole(b.paras.get(j++), INS, author));
                        continue;
                    }
                }
                if (i < i2) out.paras.add(whole(a.paras.get(i++), DEL, author));
                else out.paras.add(whole(b.paras.get(j++), INS, author));
            }
        }
        if (out.paras.isEmpty()) out.paras.add(new DocModel.Para());
        return out;
    }

    private static String key(DocModel.Para p) {
        if (p.pageBreak) return "\u0001break";
        if (p.image != null) return "\u0001image" + (p.image.data == null ? 0 : Arrays.hashCode(p.image.data));
        return (p.tableId != 0 ? "\u0001row" : "") + p.text();
    }

    private static boolean similar(DocModel.Para a, DocModel.Para b) {
        if (a.pageBreak || b.pageBreak || a.image != null || b.image != null || a.tableId != 0 || b.tableId != 0) return false;
        List<String> x = tokens(a.text()), y = tokens(b.text());
        Map<String, Integer> count = new HashMap<>();
        int nx = 0, ny = 0, same = 0;
        for (String t : x) {
            if (t.trim().isEmpty()) continue;
            nx++;
            Integer c = count.get(t);
            count.put(t, c == null ? 1 : c + 1);
        }
        for (String t : y) {
            if (t.trim().isEmpty()) continue;
            ny++;
            Integer c = count.get(t);
            if (c != null && c > 0) {
                same++;
                count.put(t, c - 1);
            }
        }
        return nx + ny > 0 && 2 * same * 100 / (nx + ny) >= 45;
    }

    private static DocModel.Para whole(DocModel.Para p, int rev, String author) {
        DocModel.Para q = p.emptyCopy();
        for (DocModel.Run r : p.runs) {
            DocModel.Run n = r.copyStyle();
            n.text = r.text;
            n.rev = rev;
            n.revBy = author;
            q.runs.add(n);
        }
        q.markRev = rev;
        q.markBy = author;
        return q;
    }

    /** One paragraph from a matched pair, with word-level differences marked. */
    private static DocModel.Para merged(DocModel.Para a, DocModel.Para b, String author, boolean combine) {
        DocModel.Para q = b.emptyCopy();
        List<DocModel.Run> ta = split(a), tb = split(b);
        String[] ka = new String[ta.size()], kb = new String[tb.size()];
        for (int i = 0; i < ka.length; i++) ka[i] = ta.get(i).text;
        for (int i = 0; i < kb.length; i++) kb[i] = tb.get(i).text;
        int[] match = diff(ka, kb);
        int i = 0, j = 0;
        while (i < ka.length || j < kb.length) {
            if (i < ka.length && match[i] == j) {
                DocModel.Run n = tb.get(j);
                if (combine && n.comment == null) n.comment = ta.get(i).comment;
                q.runs.add(n);
                i++;
                j++;
            } else if (i < ka.length && match[i] < 0) {
                DocModel.Run n = ta.get(i++);
                n.rev = DEL;
                n.revBy = author;
                if (!combine) n.comment = null;
                q.runs.add(n);
            } else {
                DocModel.Run n = tb.get(j++);
                n.rev = INS;
                n.revBy = author;
                q.runs.add(n);
            }
        }
        for (int k = q.runs.size() - 1; k > 0; k--) {
            DocModel.Run x = q.runs.get(k - 1), y = q.runs.get(k);
            if (x.sameStyle(y)) {
                x.text += y.text;
                q.runs.remove(k);
            }
        }
        return q;
    }

    private static List<DocModel.Run> split(DocModel.Para p) {
        List<DocModel.Run> out = new ArrayList<>();
        for (DocModel.Run r : p.runs) {
            if (r.foot != null) {
                DocModel.Run n = r.copyStyle();
                n.text = r.text;
                out.add(n);
                continue;
            }
            for (String t : tokens(r.text)) {
                DocModel.Run n = r.copyStyle();
                n.text = t;
                out.add(n);
            }
        }
        return out;
    }

    /** Words, runs of spaces and single other characters. Combining marks stay with their word (Hindi). */
    static List<String> tokens(String s) {
        List<String> out = new ArrayList<>();
        int i = 0, n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            int j = i + 1;
            if (Proofing.isWordChar(c)) while (j < n && Proofing.isWordChar(s.charAt(j))) j++;
            else if (c == ' ') while (j < n && s.charAt(j) == ' ') j++;
            out.add(s.substring(i, j));
            i = j;
        }
        return out;
    }

    // ---- longest common subsequence ----

    /** match[i] = position in b that a[i] corresponds to, or -1. The matched positions increase. */
    static int[] diff(String[] a, String[] b) {
        int[] match = new int[a.length];
        Arrays.fill(match, -1);
        diff(a, 0, a.length, b, 0, b.length, match, 0);
        return match;
    }

    private static void diff(String[] a, int a0, int a1, String[] b, int b0, int b1, int[] match, int depth) {
        while (a0 < a1 && b0 < b1 && a[a0].equals(b[b0])) match[a0++] = b0++;
        while (a0 < a1 && b0 < b1 && a[a1 - 1].equals(b[b1 - 1])) match[--a1] = --b1;
        int n = a1 - a0, m = b1 - b0;
        if (n == 0 || m == 0) return;
        if ((long) n * m <= 4_000_000L) {
            int[][] len = new int[n + 1][m + 1];
            for (int i = n - 1; i >= 0; i--)
                for (int j = m - 1; j >= 0; j--)
                    len[i][j] = a[a0 + i].equals(b[b0 + j]) ? len[i + 1][j + 1] + 1 : Math.max(len[i + 1][j], len[i][j + 1]);
            int i = 0, j = 0;
            while (i < n && j < m) {
                if (a[a0 + i].equals(b[b0 + j])) match[a0 + i++] = b0 + j++;
                else if (len[i + 1][j] >= len[i][j + 1]) i++;
                else j++;
            }
            return;
        }
        // very long block: anchor on entries that occur exactly once on both sides, then work between the anchors
        Map<String, int[]> seen = new HashMap<>();
        for (int i = a0; i < a1; i++) {
            int[] s = seen.get(a[i]);
            if (s == null) seen.put(a[i], s = new int[]{0, 0, 0});
            s[0]++;
        }
        for (int j = b0; j < b1; j++) {
            int[] s = seen.get(b[j]);
            if (s != null) {
                s[1]++;
                s[2] = j;
            }
        }
        int pa = a0, pb = b0;
        boolean anchored = false;
        for (int i = a0; i < a1 && depth < 20; i++) {
            int[] s = seen.get(a[i]);
            if (s == null || s[0] != 1 || s[1] != 1 || s[2] < pb) continue;
            diff(a, pa, i, b, pb, s[2], match, depth + 1);
            match[i] = s[2];
            pa = i + 1;
            pb = s[2] + 1;
            anchored = true;
        }
        if (anchored) diff(a, pa, a1, b, pb, b1, match, depth + 1);
    }
}
