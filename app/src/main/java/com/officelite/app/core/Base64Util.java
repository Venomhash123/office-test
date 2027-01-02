package com.officelite.app.core;

/** Base64 that also works on Android 7 (java.util.Base64 needs Android 8). */
public final class Base64Util {
    private Base64Util() {
    }

    private static final String ABC = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

    public static String encode(byte[] d) {
        StringBuilder sb = new StringBuilder((d.length + 2) / 3 * 4);
        for (int i = 0; i < d.length; i += 3) {
            int n = (d[i] & 0xFF) << 16 | (i + 1 < d.length ? (d[i + 1] & 0xFF) << 8 : 0) | (i + 2 < d.length ? d[i + 2] & 0xFF : 0);
            sb.append(ABC.charAt(n >> 18)).append(ABC.charAt((n >> 12) & 63));
            sb.append(i + 1 < d.length ? ABC.charAt((n >> 6) & 63) : '=');
            sb.append(i + 2 < d.length ? ABC.charAt(n & 63) : '=');
        }
        return sb.toString();
    }

    public static byte[] decode(String s) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        int buf = 0, bits = 0;
        for (int i = 0; i < s.length(); i++) {
            int v = ABC.indexOf(s.charAt(i));
            if (v < 0) continue;
            buf = (buf << 6) | v;
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out.write((buf >> bits) & 0xFF);
            }
        }
        return out.toByteArray();
    }
}
