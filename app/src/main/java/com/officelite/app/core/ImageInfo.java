package com.officelite.app.core;

/** Reads the type and pixel size of PNG, JPEG and GIF data without any image library. */
final class ImageInfo {
    final String ext;
    final int w, h;

    private ImageInfo(String ext, int w, int h) {
        this.ext = ext;
        this.w = w;
        this.h = h;
    }

    private static int u8(byte[] b, int i) {
        return i >= 0 && i < b.length ? b[i] & 255 : 0;
    }

    static ImageInfo sniff(byte[] b) {
        if (b == null || b.length < 10) return null;
        if (u8(b, 0) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G' && b.length >= 24) {
            int w = u8(b, 16) << 24 | u8(b, 17) << 16 | u8(b, 18) << 8 | u8(b, 19);
            int h = u8(b, 20) << 24 | u8(b, 21) << 16 | u8(b, 22) << 8 | u8(b, 23);
            return new ImageInfo("png", w, h);
        }
        if (b[0] == 'G' && b[1] == 'I' && b[2] == 'F') {
            return new ImageInfo("gif", u8(b, 6) | u8(b, 7) << 8, u8(b, 8) | u8(b, 9) << 8);
        }
        if (u8(b, 0) == 0xFF && u8(b, 1) == 0xD8) {
            int i = 2;
            while (i + 9 < b.length) {
                if (u8(b, i) != 0xFF) {
                    i++;
                    continue;
                }
                int marker = u8(b, i + 1);
                if (marker == 0xD8 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
                    i += 2;
                    continue;
                }
                int len = u8(b, i + 2) << 8 | u8(b, i + 3);
                if ((marker >= 0xC0 && marker <= 0xCF) && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                    return new ImageInfo("jpg", u8(b, i + 7) << 8 | u8(b, i + 8), u8(b, i + 5) << 8 | u8(b, i + 6));
                }
                if (len < 2) break;
                i += 2 + len;
            }
        }
        return null;
    }

    /** A picture paragraph for the data, sized from the file unless the page gives a size (points; 0 = unknown). */
    static DocModel.Image toImage(byte[] data, int wPt, int hPt) {
        ImageInfo in = sniff(data);
        if (in == null || in.w <= 0 || in.h <= 0 || data.length > 12 * 1024 * 1024) return null;
        DocModel.Image im = new DocModel.Image();
        im.data = data;
        im.ext = in.ext;
        if (wPt > 0 && hPt > 0) {
            im.wPt = wPt;
            im.hPt = hPt;
        } else if (wPt > 0) {
            im.wPt = wPt;
            im.hPt = Math.max(1, Math.round(wPt * in.h / (float) in.w));
        } else {
            im.wPt = Math.min(400, Math.max(10, Math.round(in.w * 0.75f)));
            im.hPt = Math.max(1, Math.round(im.wPt * in.h / (float) in.w));
        }
        return im;
    }

    private static final String ALPHA = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

    /** Base64 text (works on API 24; java.util.Base64 needs API 26). */
    static String b64(byte[] d) {
        StringBuilder sb = new StringBuilder(d.length * 4 / 3 + 4);
        for (int i = 0; i < d.length; i += 3) {
            int v = (d[i] & 255) << 16 | (i + 1 < d.length ? (d[i + 1] & 255) << 8 : 0) | (i + 2 < d.length ? d[i + 2] & 255 : 0);
            sb.append(ALPHA.charAt(v >> 18 & 63)).append(ALPHA.charAt(v >> 12 & 63));
            sb.append(i + 1 < d.length ? ALPHA.charAt(v >> 6 & 63) : '=').append(i + 2 < d.length ? ALPHA.charAt(v & 63) : '=');
        }
        return sb.toString();
    }
}
