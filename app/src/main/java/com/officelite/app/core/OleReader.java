package com.officelite.app.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Minimal reader for OLE2 / Compound File containers (the wrapper of old .xls files): finds a stream by name. */
final class OleReader {
    private static final int FREE = -1, END = -2;
    private final byte[] d;
    private final int sectorSize, miniSize, miniCutoff;
    private int[] fat;
    private int[] miniFat;
    private byte[] miniStream;
    private final List<Entry> entries = new ArrayList<>();

    private static final class Entry {
        String name;
        int type, start;
        long size;
    }

    static boolean isOle(byte[] head) {
        return head.length >= 8 && (head[0] & 0xFF) == 0xD0 && (head[1] & 0xFF) == 0xCF && (head[2] & 0xFF) == 0x11 && (head[3] & 0xFF) == 0xE0
                && (head[4] & 0xFF) == 0xA1 && (head[5] & 0xFF) == 0xB1 && (head[6] & 0xFF) == 0x1A && (head[7] & 0xFF) == 0xE1;
    }

    OleReader(byte[] data) throws IOException {
        d = data;
        if (!isOle(d) || d.length < 512) throw new IOException("Not an OLE2 file");
        sectorSize = 1 << u16(0x1E);
        miniSize = 1 << u16(0x20);
        miniCutoff = i32(0x38);
        int numFat = i32(0x2C), dirStart = i32(0x30), miniFatStart = i32(0x3C), numMiniFat = i32(0x40), difStart = i32(0x44), numDif = i32(0x48);
        // sector numbers of the FAT sectors: 109 in the header, the rest in DIFAT sectors
        List<Integer> fatSecs = new ArrayList<>();
        for (int i = 0; i < 109 && fatSecs.size() < numFat; i++) {
            int s = i32(0x4C + i * 4);
            if (s >= 0) fatSecs.add(s);
        }
        int dif = difStart;
        for (int k = 0; k < numDif && dif >= 0 && fatSecs.size() < numFat; k++) {
            int off = secOff(dif);
            int per = sectorSize / 4 - 1;
            for (int i = 0; i < per && fatSecs.size() < numFat; i++) {
                int s = i32(off + i * 4);
                if (s >= 0) fatSecs.add(s);
            }
            dif = i32(off + per * 4);
        }
        fat = new int[fatSecs.size() * (sectorSize / 4)];
        int n = 0;
        for (int s : fatSecs) {
            int off = secOff(s);
            for (int i = 0; i < sectorSize / 4; i++) fat[n++] = i32(off + i * 4);
        }
        // directory
        byte[] dir = chain(dirStart, -1, false);
        for (int p = 0; p + 128 <= dir.length; p += 128) {
            int nl = (dir[p + 0x40] & 0xFF) | (dir[p + 0x41] & 0xFF) << 8;
            Entry e = new Entry();
            e.type = dir[p + 0x42];
            if (e.type == 0) continue;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i + 2 <= nl - 2 && i < 64; i += 2) sb.append((char) ((dir[p + i] & 0xFF) | (dir[p + i + 1] & 0xFF) << 8));
            e.name = sb.toString();
            e.start = rd32(dir, p + 0x74);
            e.size = (rd32(dir, p + 0x78) & 0xFFFFFFFFL);
            entries.add(e);
        }
        if (numMiniFat > 0 && miniFatStart >= 0) {
            byte[] mf = chain(miniFatStart, -1, false);
            miniFat = new int[mf.length / 4];
            for (int i = 0; i < miniFat.length; i++) miniFat[i] = rd32(mf, i * 4);
        } else {
            miniFat = new int[0];
        }
        for (Entry e : entries) {
            if (e.type == 5) {
                miniStream = chain(e.start, e.size, false);
                break;
            }
        }
    }

    private int u16(int o) {
        return (d[o] & 0xFF) | (d[o + 1] & 0xFF) << 8;
    }

    private int i32(int o) {
        return rd32(d, o);
    }

    private static int rd32(byte[] b, int o) {
        return (b[o] & 0xFF) | (b[o + 1] & 0xFF) << 8 | (b[o + 2] & 0xFF) << 16 | (b[o + 3] & 0xFF) << 24;
    }

    private int secOff(int s) {
        return (s + 1) * sectorSize;
    }

    /** Follows a sector chain; size < 0 = until the end of the chain. */
    private byte[] chain(int start, long size, boolean mini) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int s = start, guard = 0;
        int[] table = mini ? miniFat : fat;
        int ss = mini ? miniSize : sectorSize;
        while (s >= 0 && s < table.length + 1 && guard++ < 50_000_000) {
            int off = mini ? s * ss : secOff(s);
            byte[] src = mini ? miniStream : d;
            if (src == null || off < 0 || off >= src.length) break;
            int len = Math.min(ss, src.length - off);
            out.write(src, off, len);
            if (size >= 0 && out.size() >= size) break;
            if (s >= table.length) break;
            s = table[s];
            if (s == END || s == FREE) break;
        }
        byte[] b = out.toByteArray();
        if (size >= 0 && b.length > size) {
            byte[] c = new byte[(int) size];
            System.arraycopy(b, 0, c, 0, (int) size);
            return c;
        }
        return b;
    }

    /** Contents of the first stream with one of the names (case-insensitive), or null. */
    byte[] stream(String... names) throws IOException {
        for (String nm : names) {
            for (Entry e : entries) {
                if (e.type == 2 && e.name.equalsIgnoreCase(nm)) {
                    boolean mini = e.size < miniCutoff;
                    return chain(e.start, e.size, mini);
                }
            }
        }
        return null;
    }

    boolean has(String name) {
        for (Entry e : entries) if (e.name.equalsIgnoreCase(name)) return true;
        return false;
    }
}
