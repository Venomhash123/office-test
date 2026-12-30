package com.officelite.app.core;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/** Writes a Compound File (OLE2) that holds one stream called "Workbook" (the container of .xls files). */
final class OleWriter {
    private OleWriter() {
    }

    private static final int SS = 512, ENDOFCHAIN = -2, FATSECT = -3, DIFSECT = -4, FREE = -1;

    static void write(byte[] data, OutputStream out) throws IOException {
        writeStreams(new String[]{"Workbook"}, new byte[][]{data}, out);
    }

    /** Writes several streams into one container (each is padded to 4096 bytes, so no mini stream is needed). */
    static void writeStreams(String[] names, byte[][] datas, OutputStream out) throws IOException {
        int ns = names.length;
        int[] len = new int[ns], secs = new int[ns], start = new int[ns];
        int nData = 0;
        for (int i = 0; i < ns; i++) {
            len[i] = Math.max(datas[i].length, 4096);
            secs[i] = (len[i] + SS - 1) / SS;
            start[i] = nData;
            nData += secs[i];
        }
        int nDir = (ns + 1 + 3) / 4;
        int nFat = 1, nDif = 0;
        while (true) { // the FAT must also cover the FAT and DIFAT sectors themselves
            nDif = nFat > 109 ? (nFat - 109 + 126) / 127 : 0;
            int total = nData + nDir + nFat + nDif;
            int need = (total + 127) / 128;
            if (need == nFat) break;
            nFat = need;
        }
        int dirSec = nData, fatStart = nData + nDir, difStart = fatStart + nFat;
        int[] fat = new int[nFat * 128];
        java.util.Arrays.fill(fat, FREE);
        for (int s = 0; s < ns; s++)
            for (int k = 0; k < secs[s]; k++) fat[start[s] + k] = k == secs[s] - 1 ? ENDOFCHAIN : start[s] + k + 1;
        for (int i = 0; i < nDir; i++) fat[dirSec + i] = i == nDir - 1 ? ENDOFCHAIN : dirSec + i + 1;
        for (int i = 0; i < nFat; i++) fat[fatStart + i] = FATSECT;
        for (int i = 0; i < nDif; i++) fat[difStart + i] = DIFSECT;

        ByteBuffer hd = ByteBuffer.allocate(SS).order(ByteOrder.LITTLE_ENDIAN);
        hd.put(new byte[]{(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1});
        hd.position(0x18);
        hd.putShort((short) 0x003E).putShort((short) 3).putShort((short) 0xFFFE).putShort((short) 9).putShort((short) 6);
        hd.position(0x2C);
        hd.putInt(nFat).putInt(dirSec).putInt(0).putInt(4096).putInt(ENDOFCHAIN).putInt(0).putInt(nDif > 0 ? difStart : ENDOFCHAIN).putInt(nDif);
        for (int i = 0; i < 109; i++) hd.putInt(i < nFat ? fatStart + i : FREE);
        out.write(hd.array());

        for (int s = 0; s < ns; s++) {
            byte[] pad = new byte[secs[s] * SS];
            System.arraycopy(datas[s], 0, pad, 0, datas[s].length);
            out.write(pad);
        }

        // directory: entries sorted the way compound files compare names (length first), as a balanced tree
        Integer[] order = new Integer[ns];
        for (int i = 0; i < ns; i++) order[i] = i;
        java.util.Arrays.sort(order, (a, b) -> {
            int c = Integer.compare(names[a].length(), names[b].length());
            return c != 0 ? c : names[a].toUpperCase(java.util.Locale.ROOT).compareTo(names[b].toUpperCase(java.util.Locale.ROOT));
        });
        int[] left = new int[ns + 1], right = new int[ns + 1];
        java.util.Arrays.fill(left, -1);
        java.util.Arrays.fill(right, -1);
        int rootChild = tree(order, 0, ns - 1, left, right);
        ByteBuffer dir = ByteBuffer.allocate(nDir * SS).order(ByteOrder.LITTLE_ENDIAN);
        entry(dir, 0, "Root Entry", 5, rootChild, -1, -1, ENDOFCHAIN, 0);
        for (int s = 0; s < ns; s++) entry(dir, (s + 1) * 128, names[s], 2, -1, left[s + 1], right[s + 1], start[s], len[s]);
        for (int e = ns + 1; e < nDir * 4; e++) entry(dir, e * 128, null, 0, -1, -1, -1, 0, 0);
        out.write(dir.array());

        ByteBuffer fb = ByteBuffer.allocate(nFat * SS).order(ByteOrder.LITTLE_ENDIAN);
        for (int v : fat) fb.putInt(v);
        out.write(fb.array());

        if (nDif > 0) {
            ByteBuffer db = ByteBuffer.allocate(nDif * SS).order(ByteOrder.LITTLE_ENDIAN);
            int idx = 109;
            for (int d = 0; d < nDif; d++) {
                for (int k = 0; k < 127; k++) db.putInt(idx < nFat ? fatStart + idx++ : FREE);
                db.putInt(d + 1 < nDif ? difStart + d + 1 : ENDOFCHAIN);
            }
            out.write(db.array());
        }
    }

    /** Builds a balanced binary tree over order[lo..hi]; returns the directory index (1-based) of its root. */
    private static int tree(Integer[] order, int lo, int hi, int[] left, int[] right) {
        if (lo > hi) return -1;
        int mid = (lo + hi) >>> 1;
        int id = order[mid] + 1;
        left[id] = tree(order, lo, mid - 1, left, right);
        right[id] = tree(order, mid + 1, hi, left, right);
        return id;
    }

    private static void entry(ByteBuffer b, int off, String name, int type, int child, int left, int right, int start, int size) {
        b.position(off);
        if (name != null) {
            for (int i = 0; i < name.length(); i++) b.putShort((short) name.charAt(i));
            b.position(off + 64);
            b.putShort((short) ((name.length() + 1) * 2));
            b.put((byte) type).put((byte) 1);
            b.putInt(left).putInt(right).putInt(child);
        } else {
            b.position(off + 64 + 2 + 2);
            b.putInt(-1).putInt(-1).putInt(-1);
        }
        b.position(off + 0x74);
        b.putInt(name == null ? 0 : start).putInt(size).putInt(0);
    }
}
