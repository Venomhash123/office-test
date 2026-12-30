package com.officelite.app.core;

import java.io.IOException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads Word 97-2003 binary files (.doc, .dot): the text of the main document with bold / italic / underline, size, colour,
 * highlight, font name and paragraph alignment, plus built-in heading styles. Word 6/95 files give their plain text.
 * Pictures, tables' borders, headers, footnotes, styles other than the built-in headings and macros are skipped.
 */
public final class DocBinaryReader {
    private byte[] w;      // WordDocument stream
    private byte[] t;      // table stream
    private final List<String> fontNames = new ArrayList<>();

    private int u8(byte[] b, int o) {
        return o >= 0 && o < b.length ? b[o] & 0xFF : 0;
    }

    private int u16(byte[] b, int o) {
        return u8(b, o) | u8(b, o + 1) << 8;
    }

    private long u32(byte[] b, int o) {
        return (u8(b, o) | u8(b, o + 1) << 8 | u8(b, o + 2) << 16 | (long) u8(b, o + 3) << 24) & 0xFFFFFFFFL;
    }

    public static boolean isDoc(byte[] head) {
        return OleReader.isOle(head);
    }

    /** True when the OLE container holds a Word document. */
    public static boolean hasWordStream(byte[] data) {
        try {
            return new OleReader(data).stream("WordDocument") != null;
        } catch (IOException e) {
            return false;
        }
    }

    private static final class Piece {
        int cpStart, cpEnd;
        long fc;       // byte offset in the WordDocument stream of the first character
        boolean compressed;
    }

    /** Character / paragraph property runs as char ranges. */
    private static final class Run {
        int start, end;
        byte[] grpprl;
        int istd;
    }

    public DocModel read(byte[] data) throws IOException {
        OleReader ole = new OleReader(data);
        w = ole.stream("WordDocument");
        if (w == null) throw new IOException("This is not a Word document");
        if (u16(w, 0) != 0xA5EC) throw new IOException("Not a Word 97-2003 document (bad header)");
        int nFib = u16(w, 2);
        int flags = u16(w, 0x0A);
        if ((flags & 0x0100) != 0) throw new IOException("This document is password protected. Remove the password in Word first.");
        if (nFib < 0x00C1) return readOld();
        boolean table1 = (flags & 0x0200) != 0;
        t = ole.stream(table1 ? "1Table" : "0Table");
        if (t == null) t = ole.stream(table1 ? "0Table" : "1Table");
        if (t == null) throw new IOException("The document's table stream is missing");

        int csw = u16(w, 32);
        int pos = 34 + csw * 2;
        int cslw = u16(w, pos);
        int lw = pos + 2;
        int ccpText = (int) Math.min(u32(w, lw + 12), 50_000_000L);
        pos = lw + cslw * 4;
        int cb = u16(w, pos);
        int rg = pos + 2; // FibRgFcLcb97
        long fcClx = u32(w, rg + 33 * 8), lcbClx = u32(w, rg + 33 * 8 + 4);
        List<Piece> pieces = readClx((int) fcClx, (int) lcbClx);
        if (pieces.isEmpty()) throw new IOException("The document text could not be located");

        // text of the main document
        StringBuilder text = new StringBuilder(Math.max(16, ccpText));
        for (Piece p : pieces) {
            if (p.cpStart >= ccpText) break;
            int end = Math.min(p.cpEnd, ccpText);
            for (int cp = p.cpStart; cp < end; cp++) {
                int k = cp - p.cpStart;
                char c;
                if (p.compressed) c = cp1252((int) (w[(int) (p.fc + k)] & 0xFF));
                else c = (char) u16(w, (int) (p.fc + 2L * k));
                text.append(c);
            }
        }
        int n = text.length();
        // fonts
        int fcFfn = (int) u32(w, rg + 15 * 8), lcbFfn = (int) u32(w, rg + 15 * 8 + 4);
        readFonts(fcFfn, lcbFfn);
        // formatting
        int[] cfIdx = new int[n];
        int[] pfIdx = new int[n];
        List<byte[]> chpx = new ArrayList<>();
        List<byte[]> papx = new ArrayList<>();
        List<Integer> papIstd = new ArrayList<>();
        chpx.add(null);
        papx.add(null);
        papIstd.add(0);
        int fcBteChpx = (int) u32(w, rg + 12 * 8), lcbBteChpx = (int) u32(w, rg + 12 * 8 + 4);
        int fcBtePapx = (int) u32(w, rg + 13 * 8), lcbBtePapx = (int) u32(w, rg + 13 * 8 + 4);
        try {
            for (Run r : fkpRuns(fcBteChpx, lcbBteChpx, false)) {
                chpx.add(r.grpprl);
                mark(cfIdx, pieces, r, chpx.size() - 1, ccpText, n);
            }
            for (Run r : fkpRuns(fcBtePapx, lcbBtePapx, true)) {
                papx.add(r.grpprl);
                papIstd.add(r.istd);
                mark(pfIdx, pieces, r, papx.size() - 1, ccpText, n);
            }
        } catch (RuntimeException e) {
            // damaged formatting: the plain text is still returned
        }

        DocBuilder out = new DocBuilder();
        int inField = 0;           // inside a field instruction (between 0x13 and 0x14)
        List<Boolean> fieldInstr = new ArrayList<>();
        int paraStart = 0;
        out.para(DocModel.LEFT);
        int[] curPara = {0};
        boolean paraSet = false;
        for (int i = 0; i < n; i++) {
            char c = text.charAt(i);
            if (!paraSet) {
                setPara(out, pfIdx[i], papx, papIstd);
                paraSet = true;
            }
            if (c == 0x13) {
                fieldInstr.add(true);
                continue;
            }
            if (c == 0x14) {
                if (!fieldInstr.isEmpty()) fieldInstr.set(fieldInstr.size() - 1, false);
                continue;
            }
            if (c == 0x15) {
                if (!fieldInstr.isEmpty()) fieldInstr.remove(fieldInstr.size() - 1);
                continue;
            }
            boolean hidden = false;
            for (boolean b : fieldInstr) if (b) hidden = true;
            if (hidden) continue;
            if (c == '\r') {
                out.para(DocModel.LEFT);
                paraSet = false;
                continue;
            }
            if (c == 0x07) {
                // table cell / row end: the cell mark is a tab, the end-of-row mark (a second mark) closes the line
                if (i + 1 < n && text.charAt(i + 1) == 0x07) {
                    out.para(DocModel.LEFT);
                    paraSet = false;
                    i++;
                } else {
                    DocModel.Run st = style(cfIdx[i], chpx, pfIdx[i], papIstd);
                    out.text("\t", st);
                }
                continue;
            }
            String s;
            if (c == 0x0B) {
                out.para(out.cur == null ? DocModel.LEFT : out.cur.align);
                continue;
            } else if (c == 0x1E) s = "-";
            else if (c == 0x0C || c == 0x01 || c == 0x02 || c == 0x08 || c == 0x1F || c == 0x05 || c == 0x03 || c == 0x04 || c == 0x00) continue;
            else if (c < 0x20 && c != '\t') continue;
            else s = String.valueOf(c);
            DocModel.Run st = style(cfIdx[i], chpx, pfIdx[i], papIstd);
            out.text(s, st);
        }
        DocModel m = out.done();
        while (m.paras.size() > 1 && m.paras.get(m.paras.size() - 1).runs.isEmpty()) m.paras.remove(m.paras.size() - 1);
        return m;
    }

    // ---- paragraph properties ----

    private void setPara(DocBuilder out, int idx, List<byte[]> papx, List<Integer> istds) {
        if (out.cur == null || !out.cur.runs.isEmpty()) return;
        if (idx <= 0 || idx >= papx.size()) return;
        byte[] g = papx.get(idx);
        if (g == null) return;
        int align = -1;
        int p = 0;
        while (p + 2 <= g.length) {
            int sprm = u16(g, p);
            int len = sprmLen(g, p);
            if (len <= 0 || p + len > g.length) break;
            if (sprm == 0x2461 || sprm == 0x2403) {
                int v = u8(g, p + 2);
                align = v == 1 ? DocModel.CENTER : v == 2 ? DocModel.RIGHT : v == 3 ? DocModel.JUSTIFY : DocModel.LEFT;
            }
            p += len;
        }
        if (align >= 0) out.cur.align = align;
    }

    private DocModel.Run style(int cIdx, List<byte[]> chpx, int pIdx, List<Integer> istds) {
        DocModel.Run r = new DocModel.Run();
        int istd = pIdx > 0 && pIdx < istds.size() ? istds.get(pIdx) : 0;
        if (istd >= 1 && istd <= 9) {
            r.bold = true;
            r.sizePt = istd == 1 ? 16 : istd == 2 ? 13 : 12;
        }
        if (cIdx > 0 && cIdx < chpx.size()) {
            byte[] g = chpx.get(cIdx);
            int p = 0;
            while (g != null && p + 2 <= g.length) {
                int sprm = u16(g, p);
                int len = sprmLen(g, p);
                if (len <= 0 || p + len > g.length) break;
                switch (sprm) {
                    case 0x0835: r.bold = u8(g, p + 2) == 1 || u8(g, p + 2) == 0x81; break;
                    case 0x0836: r.italic = u8(g, p + 2) == 1 || u8(g, p + 2) == 0x81; break;
                    case 0x2A3E: r.underline = u8(g, p + 2) != 0; break;
                    case 0x4A43: r.sizePt = u16(g, p + 2) / 2; break;
                    case 0x2A42: r.color = ico(u8(g, p + 2)); break;
                    case 0x2A0C: r.highlight = ico(u8(g, p + 2)); break;
                    case 0x6870: if (u8(g, p + 5) == 0) r.color = u8(g, p + 2) << 16 | u8(g, p + 3) << 8 | u8(g, p + 4); break;
                    case 0x4A4F: {
                        int f = u16(g, p + 2);
                        if (f >= 0 && f < fontNames.size()) r.font = fontNames.get(f);
                        break;
                    }
                    default: break;
                }
                p += len;
            }
        }
        return r;
    }

    private static final int[] ICO = {0, 0x000000, 0x0000FF, 0x00FFFF, 0x00FF00, 0xFF00FF, 0xFF0000, 0xFFFF00, 0xFFFFFF, 0x000080,
            0x008080, 0x008000, 0x800080, 0x800000, 0x808000, 0x808080, 0xC0C0C0};

    private static int ico(int i) {
        if (i <= 0 || i >= ICO.length) return 0;
        return ICO[i];
    }

    /** Size in bytes of the sprm (opcode + operand) at p. */
    private int sprmLen(byte[] g, int p) {
        int spra = (u16(g, p) >> 13) & 7;
        switch (spra) {
            case 0: case 1: return 3;
            case 2: case 4: case 5: return 4;
            case 3: return 6;
            case 7: return 5;
            default: {
                int sprm = u16(g, p);
                if (sprm == 0xC615) return 3 + u16(g, p + 2) * 0 + (u8(g, p + 2) & 0xFF);
                return 3 + u8(g, p + 2);
            }
        }
    }

    // ---- piece table ----

    private List<Piece> readClx(int fc, int lcb) {
        List<Piece> out = new ArrayList<>();
        int p = fc, end = Math.min(t.length, fc + lcb);
        while (p < end) {
            int clxt = u8(t, p);
            if (clxt == 1) {
                p += 3 + u16(t, p + 1);
            } else if (clxt == 2) {
                int len = (int) u32(t, p + 1);
                int base = p + 5;
                int n = (len - 4) / 12;
                for (int i = 0; i < n; i++) {
                    Piece pc = new Piece();
                    pc.cpStart = (int) u32(t, base + i * 4);
                    pc.cpEnd = (int) u32(t, base + (i + 1) * 4);
                    long raw = u32(t, base + (n + 1) * 4 + i * 8 + 2);
                    pc.compressed = (raw & 0x40000000L) != 0;
                    pc.fc = pc.compressed ? (raw & 0x3FFFFFFFL) / 2 : raw & 0x3FFFFFFFL;
                    if (pc.cpEnd > pc.cpStart && pc.fc >= 0 && pc.fc < w.length) out.add(pc);
                }
                break;
            } else break;
        }
        return out;
    }

    // ---- formatting runs (FKPs) ----

    private List<Run> fkpRuns(int fc, int lcb, boolean papx) {
        List<Run> out = new ArrayList<>();
        if (lcb < 12) return out;
        int n = (lcb - 4) / 8;
        for (int i = 0; i < n; i++) {
            long pn = u32(t, fc + (n + 1) * 4 + i * 4) & 0x3FFFFF;
            int page = (int) (pn * 512);
            if (page + 512 > w.length) continue;
            int crun = u8(w, page + 511);
            for (int k = 0; k < crun; k++) {
                long f0 = u32(w, page + k * 4), f1 = u32(w, page + (k + 1) * 4);
                Run r = new Run();
                r.start = (int) f0;
                r.end = (int) f1;
                if (papx) {
                    int bx = u8(w, page + (crun + 1) * 4 + k * 13);
                    if (bx == 0) continue;
                    int o = page + bx * 2;
                    int cbp = u8(w, o);
                    int size;
                    int start;
                    if (cbp == 0) {
                        size = u8(w, o + 1) * 2;
                        start = o + 2;
                    } else {
                        size = cbp * 2 - 1;
                        start = o + 1;
                    }
                    if (size < 2 || start + size > w.length) continue;
                    r.istd = u16(w, start);
                    r.grpprl = java.util.Arrays.copyOfRange(w, start + 2, start + size);
                } else {
                    int b = u8(w, page + (crun + 1) * 4 + k);
                    if (b == 0) continue;
                    int o = page + b * 2;
                    int cbc = u8(w, o);
                    if (cbc <= 0 || o + 1 + cbc > w.length) continue;
                    r.grpprl = java.util.Arrays.copyOfRange(w, o + 1, o + 1 + cbc);
                }
                out.add(r);
            }
        }
        return out;
    }

    /** Records idx for every character of the main text covered by the run (run limits are file offsets). */
    private void mark(int[] target, List<Piece> pieces, Run r, int idx, int ccpText, int n) {
        for (Piece p : pieces) {
            if (p.cpStart >= n) break;
            int bpc = p.compressed ? 1 : 2;
            long a = Math.max(r.start, p.fc), b = Math.min(r.end, p.fc + (long) (p.cpEnd - p.cpStart) * bpc);
            if (b <= a) continue;
            int c0 = p.cpStart + (int) ((a - p.fc) / bpc), c1 = p.cpStart + (int) ((b - p.fc + bpc - 1) / bpc);
            for (int c = c0; c < c1 && c < n; c++) target[c] = idx;
        }
    }

    private void readFonts(int fc, int lcb) {
        if (lcb < 4 || fc + lcb > t.length) return;
        int cData = u16(t, fc);
        int p = fc + 4;
        int end = fc + lcb;
        for (int i = 0; i < cData && p < end; i++) {
            int cb = u8(t, p);
            int nameAt = p + 1 + 39;
            StringBuilder sb = new StringBuilder();
            for (int q = nameAt; q + 1 < p + 1 + cb && q + 1 < t.length; q += 2) {
                int ch = u16(t, q);
                if (ch == 0) break;
                sb.append((char) ch);
            }
            fontNames.add(sb.toString());
            p += cb + 1;
        }
    }

    // ---- Word 6 / 95: plain text ----

    private DocModel readOld() {
        long fcMin = u32(w, 0x18), fcMac = u32(w, 0x1C);
        if (fcMac > w.length) fcMac = w.length;
        if (fcMin >= fcMac) fcMin = 0x100;
        String s = new String(w, (int) fcMin, (int) Math.max(0, fcMac - fcMin), Charset.forName("windows-1252"));
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c == '\r') b.append('\n');
            else if (c == 0x07) b.append('\t');
            else if (c >= 0x20 || c == '\t' || c == '\n') b.append(c);
        }
        return TxtIO.fromText(b.toString());
    }

    private static char cp1252(int b) {
        if (b >= 0x80 && b <= 0x9F) {
            byte[] one = {(byte) b};
            String s = new String(one, Charset.forName("windows-1252"));
            return s.isEmpty() ? '?' : s.charAt(0);
        }
        return (char) b;
    }
}
