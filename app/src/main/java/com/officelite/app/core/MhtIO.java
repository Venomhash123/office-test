package com.officelite.app.core;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** .mht / .mhtml web archives: the main HTML part is read (images and other parts are skipped); saving writes one HTML part. */
public final class MhtIO {
    private MhtIO() {
    }

    private static final class Part {
        String headers = "";
        byte[] body = new byte[0];

        String header(String name) {
            String h = "\n" + headers.replace("\r\n", "\n");
            // unfold continuation lines
            h = h.replaceAll("\n[ \\t]+", " ");
            String key = "\n" + name.toLowerCase(Locale.ROOT) + ":";
            int i = h.toLowerCase(Locale.ROOT).indexOf(key);
            if (i < 0) return "";
            int e = h.indexOf('\n', i + 1);
            return h.substring(i + key.length(), e < 0 ? h.length() : e).trim();
        }
    }

    public static DocModel read(byte[] data) {
        Part top = split(data, 0, data.length);
        Part html = find(top);
        if (html == null) return HtmlIO.read(top.body);
        java.util.Map<String, byte[]> res = new java.util.HashMap<>();
        collectImages(top, res);
        return HtmlIO.fromHtml(decodeText(html), res);
    }

    private static void collectImages(Part p, java.util.Map<String, byte[]> res) {
        String ct = p.header("content-type").toLowerCase(Locale.ROOT);
        if (ct.startsWith("multipart/")) {
            String b = param(p.header("content-type"), "boundary");
            if (b == null) return;
            for (Part c : parts(p.body, b)) collectImages(c, res);
            return;
        }
        if (!ct.startsWith("image/")) return;
        String enc = p.header("content-transfer-encoding").toLowerCase(Locale.ROOT);
        byte[] raw = p.body;
        if (enc.equals("base64")) raw = b64(new String(raw, StandardCharsets.ISO_8859_1));
        else if (enc.equals("quoted-printable")) raw = qpDecode(raw);
        String id = p.header("content-id").trim();
        if (id.startsWith("<") && id.endsWith(">")) id = id.substring(1, id.length() - 1);
        if (!id.isEmpty()) {
            res.put("cid:" + id, raw);
            res.put(id, raw);
        }
        String loc = p.header("content-location").trim();
        if (!loc.isEmpty()) res.put(loc, raw);
    }

    private static Part find(Part p) {
        String ct = p.header("content-type").toLowerCase(Locale.ROOT);
        if (ct.startsWith("multipart/")) {
            String b = param(p.header("content-type"), "boundary");
            if (b == null) return null;
            for (Part c : parts(p.body, b)) {
                Part f = find(c);
                if (f != null) return f;
            }
            return null;
        }
        if (ct.startsWith("text/html") || ct.startsWith("application/xhtml")) return p;
        if (ct.isEmpty() && new String(p.body, 0, Math.min(200, p.body.length), StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT).contains("<html")) return p;
        return null;
    }

    private static String param(String header, String name) {
        String l = header.toLowerCase(Locale.ROOT);
        int i = l.indexOf(name + "=");
        if (i < 0) return null;
        i += name.length() + 1;
        String v = header.substring(i);
        if (v.startsWith("\"")) {
            int e = v.indexOf('"', 1);
            return e < 0 ? v.substring(1) : v.substring(1, e);
        }
        int e = 0;
        while (e < v.length() && v.charAt(e) != ';' && !Character.isWhitespace(v.charAt(e))) e++;
        return v.substring(0, e);
    }

    private static Part split(byte[] d, int from, int to) {
        Part p = new Part();
        int i = from;
        int hdrEnd = -1, bodyStart = -1;
        for (int k = from; k + 1 < to; k++) {
            if (d[k] == '\n' && d[k + 1] == '\n') {
                hdrEnd = k;
                bodyStart = k + 2;
                break;
            }
            if (d[k] == '\r' && k + 3 < to && d[k + 1] == '\n' && d[k + 2] == '\r' && d[k + 3] == '\n') {
                hdrEnd = k;
                bodyStart = k + 4;
                break;
            }
        }
        if (hdrEnd < 0) {
            p.body = java.util.Arrays.copyOfRange(d, from, to);
            return p;
        }
        p.headers = new String(d, i, hdrEnd - i, StandardCharsets.ISO_8859_1);
        p.body = java.util.Arrays.copyOfRange(d, bodyStart, to);
        return p;
    }

    private static java.util.List<Part> parts(byte[] body, String boundary) {
        java.util.List<Part> out = new java.util.ArrayList<>();
        byte[] marker = ("--" + boundary).getBytes(StandardCharsets.ISO_8859_1);
        int pos = indexOf(body, marker, 0);
        while (pos >= 0) {
            int lineEnd = pos + marker.length;
            if (lineEnd + 1 < body.length && body[lineEnd] == '-' && body[lineEnd + 1] == '-') break;
            while (lineEnd < body.length && body[lineEnd] != '\n') lineEnd++;
            lineEnd++;
            int next = indexOf(body, marker, lineEnd);
            int end = next < 0 ? body.length : next;
            // the line break before the boundary belongs to the boundary
            if (end > lineEnd && body[end - 1] == '\n') end--;
            if (end > lineEnd && body[end - 1] == '\r') end--;
            if (end > lineEnd) out.add(split(body, lineEnd, end));
            pos = next;
        }
        return out;
    }

    private static int indexOf(byte[] d, byte[] m, int from) {
        outer:
        for (int i = from; i + m.length <= d.length; i++) {
            // boundaries start at the beginning of a line
            if (i > 0 && d[i - 1] != '\n') continue;
            for (int k = 0; k < m.length; k++) if (d[i + k] != m[k]) continue outer;
            return i;
        }
        return -1;
    }

    private static String decodeText(Part p) {
        String enc = p.header("content-transfer-encoding").toLowerCase(Locale.ROOT);
        byte[] raw = p.body;
        if (enc.equals("quoted-printable")) raw = qpDecode(raw);
        else if (enc.equals("base64")) {
            String s = new String(raw, StandardCharsets.ISO_8859_1).replaceAll("\\s+", "");
            raw = b64(s);
        }
        String cs = param(p.header("content-type"), "charset");
        if (cs != null) {
            try {
                return new String(raw, Charset.forName(cs));
            } catch (RuntimeException e) {
                // fall through to detection
            }
        }
        return TxtIO.decode(raw);
    }

    static byte[] qpDecode(byte[] in) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(in.length);
        for (int i = 0; i < in.length; i++) {
            byte c = in[i];
            if (c == '=' && i + 1 < in.length) {
                if (in[i + 1] == '\n') {
                    i++;
                    continue;
                }
                if (in[i + 1] == '\r' && i + 2 < in.length && in[i + 2] == '\n') {
                    i += 2;
                    continue;
                }
                if (i + 2 < in.length) {
                    int h = Character.digit(in[i + 1], 16), l = Character.digit(in[i + 2], 16);
                    if (h >= 0 && l >= 0) {
                        o.write(h * 16 + l);
                        i += 2;
                        continue;
                    }
                }
            }
            o.write(c);
        }
        return o.toByteArray();
    }

    static String qpEncode(byte[] in) {
        StringBuilder sb = new StringBuilder();
        int col = 0;
        for (int i = 0; i < in.length; i++) {
            int c = in[i] & 0xFF;
            String t;
            if (c == '\n') {
                sb.append("\r\n");
                col = 0;
                continue;
            }
            if (c == '\r') continue;
            if ((c >= 33 && c <= 126 && c != '=') || ((c == ' ' || c == '\t') && i + 1 < in.length && in[i + 1] != '\n' && in[i + 1] != '\r')) t = String.valueOf((char) c);
            else t = String.format("=%02X", c);
            if (col + t.length() > 75) {
                sb.append("=\r\n");
                col = 0;
            }
            sb.append(t);
            col += t.length();
        }
        return sb.toString();
    }

    public static byte[] write(DocModel m, String title) {
        String html = HtmlIO.write(m, title, false);
        String b = "----=_NextPart_OfficeLite_" + Long.toHexString(html.hashCode() & 0xFFFFFFFFL);
        StringBuilder sb = new StringBuilder();
        sb.append("MIME-Version: 1.0\r\n");
        sb.append("Content-Type: multipart/related; boundary=\"").append(b).append("\"; type=\"text/html\"\r\n\r\n");
        sb.append("This is a multi-part message in MIME format.\r\n\r\n");
        sb.append("--").append(b).append("\r\n");
        sb.append("Content-Type: text/html; charset=\"utf-8\"\r\n");
        sb.append("Content-Transfer-Encoding: quoted-printable\r\n");
        sb.append("Content-Location: file:///C:/document.htm\r\n\r\n");
        sb.append(qpEncode(html.getBytes(StandardCharsets.UTF_8))).append("\r\n");
        sb.append("--").append(b).append("--\r\n");
        return sb.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    /** Base64 decoder that works on API 24 (java.util.Base64 needs API 26); invalid characters are skipped. */
    static byte[] b64(String s) {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        int acc = 0, bits = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int v = c >= 'A' && c <= 'Z' ? c - 'A' : c >= 'a' && c <= 'z' ? c - 'a' + 26 : c >= '0' && c <= '9' ? c - '0' + 52 : c == '+' || c == '-' ? 62 : c == '/' || c == '_' ? 63 : -1;
            if (v < 0) continue;
            acc = acc << 6 | v;
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                o.write(acc >> bits & 255);
            }
        }
        return o.toByteArray();
    }
}
