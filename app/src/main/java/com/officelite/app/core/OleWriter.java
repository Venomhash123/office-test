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
        // streams under 4096 bytes would need the mini stream: pad instead
        int len = Math.max(data.length, 4096);
        int nData = (len + SS - 1) / SS;
        int nDir = 1;
        int nFat = 1, nDif = 0;
        while (true) { // the FAT must also cover the FAT and DIFAT sectors themselves
            nDif = nFat > 109 ? (nFat - 109 + 126) / 127 : 0;
            int total = nData + nDir + nFat + nDif;
            int need = (total + 127) / 128;
            if (need == nFat) break;
            nFat = need;
        }
        int total = nData + nDir + nFat + nDif;
        int dirSec = nData, fatStart = nData + nDir, difStart = fatStart + nFat;
        int[] fat = new int[nFat * 128];
        java.util.Arrays.fill(fat, FREE);
        for (int i = 0; i < nData; i++) fat[i] = i == nData - 1 ? ENDOFCHAIN : i + 1;
        fat[dirSec] = ENDOFCHAIN;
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

        byte[] pad = new byte[nData * SS];
        System.arraycopy(data, 0, pad, 0, data.length);
        out.write(pad);

        ByteBuffer dir = ByteBuffer.allocate(SS).order(ByteOrder.LITTLE_ENDIAN);
        entry(dir, 0, "Root Entry", 5, 1, ENDOFCHAIN, 0);
        entry(dir, 128, "Workbook", 2, -1, 0, len);
        for (int e = 2; e < 4; e++) entry(dir, e * 128, null, 0, -1, 0, 0);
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

    private static void entry(ByteBuffer b, int off, String name, int type, int child, int start, int size) {
        b.position(off);
        if (name != null) {
            for (int i = 0; i < name.length(); i++) b.putShort((short) name.charAt(i));
            b.position(off + 64);
            b.putShort((short) ((name.length() + 1) * 2));
            b.put((byte) type).put((byte) 1);
            b.putInt(-1).putInt(-1).putInt(child);
        } else {
            b.position(off + 64 + 2 + 2);
            b.putInt(-1).putInt(-1).putInt(-1);
        }
        b.position(off + 0x74);
        b.putInt(name == null ? 0 : start).putInt(size).putInt(0);
    }
}
