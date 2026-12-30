package com.officelite.app.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes Word 97-2003 binary files (.doc, .dot): one UTF-16 text piece, character formatting (bold, italic, underline, size,
 * colour, highlight, font) and paragraph alignment. Checked against LibreOffice and this app's own reader.
 */
public final class DocBinaryWriter {
    private DocBinaryWriter() {
    }

    private static final int TEXT_AT = 1024;

    private static final class Ent {
        final int a, b;
        final byte[] data;

        Ent(int a, int b, byte[] data) {
            this.a = a;
            this.b = b;
            this.data = data;
        }
    }

    private static final int[] ICO = {0, 0x000000, 0x0000FF, 0x00FFFF, 0x00FF00, 0xFF00FF, 0xFF0000, 0xFFFF00, 0xFFFFFF, 0x000080,
            0x008080, 0x008000, 0x800080, 0x800000, 0x808000, 0x808080, 0xC0C0C0};

    private static int ico(int rgb) {
        int best = 7, bd = Integer.MAX_VALUE;
        for (int i = 1; i < ICO.length; i++) {
            int dr = (rgb >> 16 & 255) - (ICO[i] >> 16 & 255), dg = (rgb >> 8 & 255) - (ICO[i] >> 8 & 255), db = (rgb & 255) - (ICO[i] & 255);
            int d = dr * dr + dg * dg + db * db;
            if (d < bd) {
                bd = d;
                best = i;
            }
        }
        return best;
    }

    private static void u16(ByteArrayOutputStream o, int v) {
        o.write(v & 255);
        o.write(v >> 8 & 255);
    }

    public static void write(DocModel m, OutputStream out, boolean template) throws IOException {
        Map<String, Integer> fonts = new LinkedHashMap<>();
        fonts.put("Times New Roman", 0);
        StringBuilder text = new StringBuilder();
        List<Ent> chp = new ArrayList<>(), pap = new ArrayList<>();
        for (DocModel.Para p : m.paras) {
            int pStart = text.length();
            int runCount = 0;
            for (int ri = 0; ri < p.runs.size(); ri++) {
                DocModel.Run r = p.runs.get(ri);
                String s = clean(r.text);
                if (s.isEmpty()) continue;
                int a = text.length();
                text.append(s);
                runCount++;
                chp.add(new Ent(a, text.length(), chpx(r, fonts)));
            }
            int a = text.length();
            text.append('\r');
            // the paragraph mark joins the last run (or stands alone in an empty paragraph)
            if (runCount > 0) {
                Ent last = chp.remove(chp.size() - 1);
                chp.add(new Ent(last.a, a + 1, last.data));
            } else chp.add(new Ent(a, a + 1, null));
            pap.add(new Ent(pStart, a + 1, papx(p.align)));
        }
        if (m.paras.isEmpty()) {
            text.append('\r');
            chp.add(new Ent(0, 1, null));
            pap.add(new Ent(0, 1, null));
        }
        int ccp = text.length();
        byte[] textBytes = new byte[ccp * 2];
        for (int i = 0; i < ccp; i++) {
            textBytes[2 * i] = (byte) text.charAt(i);
            textBytes[2 * i + 1] = (byte) (text.charAt(i) >> 8);
        }
        int textEnd = TEXT_AT + textBytes.length;
        int pagesAt = (textEnd + 511) / 512 * 512;

        ByteArrayOutputStream pages = new ByteArrayOutputStream();
        int[] chpPn = new int[1];
        byte[] chpPlc = fkps(chp, false, pagesAt, pages);
        byte[] papPlc = fkps(pap, true, pagesAt + pages.size(), pages);

        // WordDocument stream
        byte[] wd = new byte[pagesAt + pages.size()];
        System.arraycopy(textBytes, 0, wd, TEXT_AT, textBytes.length);
        System.arraycopy(pages.toByteArray(), 0, wd, pagesAt, pages.size());

        // table stream
        ByteArrayOutputStream tb = new ByteArrayOutputStream();
        int fcStsh = tb.size();
        byte[] stsh = stsh();
        tb.write(stsh);
        int fcFfn = tb.size();
        byte[] ffn = ffn(fonts);
        tb.write(ffn);
        int fcSed = tb.size();
        ByteBuffer sed = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN);
        sed.putInt(0).putInt(ccp).putShort((short) 0).putInt(-1).putShort((short) 0).putInt(0);
        tb.write(sed.array());
        int fcChp = tb.size();
        tb.write(chpPlc);
        int fcPap = tb.size();
        tb.write(papPlc);
        int fcClx = tb.size();
        ByteBuffer clx = ByteBuffer.allocate(21).order(ByteOrder.LITTLE_ENDIAN);
        clx.put((byte) 2).putInt(16).putInt(0).putInt(ccp).putShort((short) 0).putInt(TEXT_AT).putShort((short) 0);
        tb.write(clx.array());
        byte[] table = tb.toByteArray();

        // FIB
        ByteBuffer f = ByteBuffer.allocate(TEXT_AT).order(ByteOrder.LITTLE_ENDIAN);
        f.putShort((short) 0xA5EC).putShort((short) 0x00C1).putShort((short) 0).putShort((short) 0x0409).putShort((short) 0);
        int flags = 0x0200 | (template ? 0x0001 : 0) | 0x0004; // 1Table, template flag, fHasPic=0 / fComplex off
        flags = 0x0200 | (template ? 0x0001 : 0);
        f.putShort((short) flags).putShort((short) 0x00BF).putInt(0);
        f.position(0x18);
        f.putInt(TEXT_AT).putInt(textEnd);
        f.position(32);
        f.putShort((short) 14);            // csw
        f.position(34 + 28);
        f.putShort((short) 22);            // cslw
        int lw = 64;
        f.putInt(lw, textEnd);            // cbMac
        f.putInt(lw + 12, ccp);           // ccpText
        int pos = lw + 22 * 4;
        f.putShort(pos, (short) 93);
        int rg = pos + 2;
        fcLcb(f, rg, 1, fcStsh, stsh.length);
        fcLcb(f, rg, 6, fcSed, 20);
        fcLcb(f, rg, 12, fcChp, chpPlc.length);
        fcLcb(f, rg, 13, fcPap, papPlc.length);
        fcLcb(f, rg, 15, fcFfn, ffn.length);
        fcLcb(f, rg, 33, fcClx, 21);
        OleWriter.writeStreams(new String[]{"WordDocument", "1Table"}, new byte[][]{concat(f.array(), wd), table}, out);
    }

    private static byte[] concat(byte[] fib, byte[] wd) {
        System.arraycopy(fib, 0, wd, 0, fib.length);
        return wd;
    }

    private static void fcLcb(ByteBuffer f, int rg, int idx, int fc, int lcb) {
        f.putInt(rg + idx * 8, fc);
        f.putInt(rg + idx * 8 + 4, lcb);
    }

    private static String clean(String s) {
        StringBuilder b = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 && c != '\t') {
                if (b == null) b = new StringBuilder(s.substring(0, i));
                if (c == '\n') b.append((char) 0x0B);
            } else if (b != null) b.append(c);
        }
        return b == null ? s : b.toString();
    }

    private static byte[] chpx(DocModel.Run r, Map<String, Integer> fonts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        if (r.font != null && !r.font.isEmpty()) {
            Integer idx = fonts.get(r.font);
            if (idx == null) {
                idx = fonts.size();
                fonts.put(r.font, idx);
            }
            u16(o, 0x4A4F);
            u16(o, idx);
            u16(o, 0x4A51);
            u16(o, idx);
        }
        if (r.bold) {
            u16(o, 0x0835);
            o.write(1);
        }
        if (r.italic) {
            u16(o, 0x0836);
            o.write(1);
        }
        if (r.underline) {
            u16(o, 0x2A3E);
            o.write(1);
        }
        if (r.sizePt > 0) {
            u16(o, 0x4A43);
            u16(o, Math.min(r.sizePt, 1638) * 2);
        }
        if (r.color != 0) {
            u16(o, 0x6870);
            o.write(r.color >> 16 & 255);
            o.write(r.color >> 8 & 255);
            o.write(r.color & 255);
            o.write(0);
        }
        if (r.highlight != 0) {
            u16(o, 0x2A0C);
            o.write(ico(r.highlight));
        }
        return o.size() == 0 ? null : o.toByteArray();
    }

    private static byte[] papx(int align) {
        if (align == DocModel.LEFT) return null;
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        u16(o, 0x2461);
        o.write(align == DocModel.CENTER ? 1 : align == DocModel.RIGHT ? 2 : 3);
        return o.toByteArray();
    }

    /** Packs the entries into 512-byte FKP pages (appended to pages) and returns the matching PlcfBte. */
    private static byte[] fkps(List<Ent> ents, boolean pap, int firstPageOffset, ByteArrayOutputStream pages) {
        List<int[]> pageRanges = new ArrayList<>(); // [firstEntry, lastEntryExclusive]
        int i = 0;
        while (i < ents.size()) {
            int used = 4 + 1; // first fc + crun byte
            int j = i;
            while (j < ents.size()) {
                Ent e = ents.get(j);
                int need = 4 + (pap ? 13 : 1) + (e.data == null ? 0 : pap ? 2 + ((2 + e.data.length) % 2 == 0 ? e.data.length + 1 : e.data.length) + 2 : e.data.length + 2);
                if (used + need > 511 || j - i >= 100) break;
                used += need;
                j++;
            }
            if (j == i) j = i + 1;
            pageRanges.add(new int[]{i, j});
            i = j;
        }
        int n = pageRanges.size();
        ByteBuffer plc = ByteBuffer.allocate((n + 1) * 4 + n * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int p = 0; p < n; p++) {
            int[] rg = pageRanges.get(p);
            byte[] page = new byte[512];
            ByteBuffer pb = ByteBuffer.wrap(page).order(ByteOrder.LITTLE_ENDIAN);
            int crun = rg[1] - rg[0];
            page[511] = (byte) crun;
            int top = 511;
            for (int k = 0; k < crun; k++) {
                Ent e = ents.get(rg[0] + k);
                pb.putInt(k * 4, TEXT_AT + 2 * e.a);
                if (k == crun - 1) pb.putInt((k + 1) * 4, TEXT_AT + 2 * e.b);
                if (e.data == null) continue;
                int off;
                if (pap) {
                    int size = 2 + e.data.length;
                    if (size % 2 == 0) size++; // grpprl + istd must be odd, the length byte makes it even
                    int total = 1 + size;
                    top -= total;
                    top &= ~1;
                    off = top;
                    page[off] = (byte) ((size + 1) / 2);
                    System.arraycopy(e.data, 0, page, off + 3, e.data.length);
                } else {
                    int total = 1 + e.data.length;
                    top -= total;
                    top &= ~1;
                    off = top;
                    page[off] = (byte) e.data.length;
                    System.arraycopy(e.data, 0, page, off + 1, e.data.length);
                }
                page[(crun + 1) * 4 + k * (pap ? 13 : 1)] = (byte) (off / 2);
            }
            if (p == 0) plc.putInt(TEXT_AT + 2 * ents.get(rg[0]).a);
            plc.putInt(TEXT_AT + 2 * ents.get(rg[1] - 1).b);
            pages.write(page, 0, 512);
        }
        // PlcfBte: n+1 FCs then n page numbers
        for (int p = 0; p < n; p++) plc.putInt((firstPageOffset + p * 512) / 512);
        return plc.array();
    }

    private static byte[] ffn(Map<String, Integer> fonts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        u16(o, fonts.size());
        u16(o, 0);
        for (String name : fonts.keySet()) {
            String nm = name.length() > 30 ? name.substring(0, 30) : name;
            int cb = 39 + 2 * (nm.length() + 1);
            o.write(cb);
            o.write(0x12); // prq default pitch, true type
            u16(o, 400);
            o.write(0);    // charset ANSI
            o.write(0);
            for (int i = 0; i < 10; i++) o.write(0); // panose
            for (int i = 0; i < 24; i++) o.write(0); // font signature
            for (int i = 0; i < nm.length(); i++) u16(o, nm.charAt(i));
            u16(o, 0);
        }
        return o.toByteArray();
    }

    /** A style sheet with the Normal style only. */
    private static byte[] stsh() {
        ByteArrayOutputStream std = new ByteArrayOutputStream();
        u16(std, 0);          // sti = 0 (Normal)
        u16(std, 1 | 0x0FFF << 4); // stk paragraph, no base style
        u16(std, 2 | 0 << 4); // two upx, next style Normal
        u16(std, 0);          // bchUpe (set below)
        u16(std, 0);
        String name = "Normal";
        u16(std, name.length());
        for (int i = 0; i < name.length(); i++) u16(std, name.charAt(i));
        u16(std, 0);
        // paragraph upx: istd only; character upx: empty
        u16(std, 2);
        u16(std, 0);
        u16(std, 0);
        byte[] sd = std.toByteArray();
        ByteBuffer.wrap(sd).order(ByteOrder.LITTLE_ENDIAN).putShort(6, (short) (sd.length - 10 - 2 - 2 * ("Normal".length() + 1)));
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        u16(o, 18);           // cbStshi
        u16(o, 1);            // cstd
        u16(o, 10);           // cbSTDBaseInFile
        u16(o, 0);            // flags
        u16(o, 15);           // stiMaxWhenSaved
        u16(o, 0);            // istdMaxFixedWhenSaved
        u16(o, 0);            // nVerBuiltInNamesWhenSaved
        u16(o, 0);
        u16(o, 0);
        u16(o, 0);
        u16(o, sd.length);
        o.write(sd, 0, sd.length);
        return o.toByteArray();
    }
}
