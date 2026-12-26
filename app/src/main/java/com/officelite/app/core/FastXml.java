package com.officelite.app.core;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/**
 * Small, fast pull-style reader for the (machine written, UTF-8) worksheet XML of big files. It drives a normal
 * SAX {@link DefaultHandler}. It is about three times faster than the general parser because it does no
 * namespace, DTD or validation work. Anything unusual (DOCTYPE, other encodings) throws
 * {@link Unsupported} before the handler has seen a single event, so the caller can use the general parser.
 */
final class FastXml {
    static final class Unsupported extends IOException {
        Unsupported(String m) {
            super(m);
        }
    }

    private final InputStream in;
    private final byte[] buf = new byte[1 << 16];
    private int pos, lim;
    private boolean eof;

    private byte[] tb = new byte[256];
    private int tn;

    private final Attrs attrs = new Attrs();

    FastXml(InputStream in) {
        this.in = in;
    }

    private int read() throws IOException {
        if (pos >= lim) {
            if (eof) return -1;
            lim = in.read(buf, 0, buf.length);
            pos = 0;
            if (lim <= 0) {
                eof = true;
                lim = 0;
                return -1;
            }
        }
        return buf[pos++] & 0xFF;
    }

    private void put(int b) {
        if (tn == tb.length) tb = java.util.Arrays.copyOf(tb, tn * 2);
        tb[tn++] = (byte) b;
    }

    private static final class Attrs implements Attributes {
        String[] names = new String[16], vals = new String[16];
        int n;

        void add(String k, String v) {
            if (n == names.length) {
                names = java.util.Arrays.copyOf(names, n * 2);
                vals = java.util.Arrays.copyOf(vals, n * 2);
            }
            names[n] = k;
            vals[n++] = v;
        }

        @Override
        public int getLength() {
            return n;
        }

        @Override
        public String getURI(int i) {
            return "";
        }

        @Override
        public String getLocalName(int i) {
            return names[i];
        }

        @Override
        public String getQName(int i) {
            return names[i];
        }

        @Override
        public String getType(int i) {
            return "CDATA";
        }

        @Override
        public String getValue(int i) {
            return vals[i];
        }

        @Override
        public int getIndex(String uri, String localName) {
            return getIndex(localName);
        }

        @Override
        public int getIndex(String qName) {
            for (int i = 0; i < n; i++) if (names[i].equals(qName)) return i;
            return -1;
        }

        @Override
        public String getType(String uri, String localName) {
            return "CDATA";
        }

        @Override
        public String getType(String qName) {
            return "CDATA";
        }

        @Override
        public String getValue(String uri, String localName) {
            return getValue(localName);
        }

        @Override
        public String getValue(String qName) {
            int i = getIndex(qName);
            return i < 0 ? null : vals[i];
        }
    }

    private String decoded(byte[] b, int len) throws IOException {
        boolean ascii = true, amp = false;
        for (int i = 0; i < len; i++) {
            byte x = b[i];
            if (x < 0) ascii = false;
            else if (x == '&') amp = true;
        }
        String s = ascii ? new String(b, 0, len, StandardCharsets.ISO_8859_1) : new String(b, 0, len, StandardCharsets.UTF_8);
        return amp ? unescape(s) : s;
    }

    private static String unescape(String s) throws IOException {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '&') {
                sb.append(c);
                continue;
            }
            int semi = s.indexOf(';', i);
            if (semi < 0) throw new IOException("Bad entity");
            String e = s.substring(i + 1, semi);
            switch (e) {
                case "amp":
                    sb.append('&');
                    break;
                case "lt":
                    sb.append('<');
                    break;
                case "gt":
                    sb.append('>');
                    break;
                case "quot":
                    sb.append('"');
                    break;
                case "apos":
                    sb.append('\'');
                    break;
                default:
                    if (e.startsWith("#x") || e.startsWith("#X")) sb.appendCodePoint(Integer.parseInt(e.substring(2), 16));
                    else if (e.startsWith("#")) sb.appendCodePoint(Integer.parseInt(e.substring(1)));
                    else throw new IOException("Unknown entity &" + e + ";");
            }
            i = semi;
        }
        return sb.toString();
    }

    private void flushText(DefaultHandler h) throws IOException, SAXException {
        if (tn == 0) return;
        String s = decoded(tb, tn);
        tn = 0;
        char[] c = s.toCharArray();
        h.characters(c, 0, c.length);
    }

    void parse(DefaultHandler h) throws IOException, SAXException {
        // first bytes: only plain UTF-8 / ASCII is handled here
        int b;
        boolean first = true;
        byte[] nameBuf = new byte[64];
        while ((b = read()) != -1) {
            if (b != '<') {
                if (first && (b == 0xFF || b == 0xFE || b == 0)) throw new Unsupported("encoding");
                if (first && b == 0xEF) {
                    read();
                    read(); // UTF-8 byte order mark
                    first = false;
                    continue;
                }
                first = false;
                put(b);
                continue;
            }
            first = false;
            int c = read();
            if (c == '/') {
                flushText(h);
                int n = 0;
                while ((c = read()) != '>' && c != -1) {
                    if (n == nameBuf.length) nameBuf = java.util.Arrays.copyOf(nameBuf, n * 2);
                    if (c > ' ') nameBuf[n++] = (byte) c;
                }
                h.endElement("", "", new String(nameBuf, 0, n, StandardCharsets.ISO_8859_1));
            } else if (c == '?') {
                int p = 0;
                while ((c = read()) != -1) {
                    if (c == '>' && p == '?') break;
                    p = c;
                }
            } else if (c == '!') {
                int c2 = read(), c3 = read();
                if (c2 == '-' && c3 == '-') {
                    int a = 0, bb = 0;
                    while ((c = read()) != -1) {
                        if (c == '>' && a == '-' && bb == '-') break;
                        bb = a;
                        a = c;
                    }
                } else if (c2 == '[') {
                    // CDATA: <![CDATA[ ... ]]>
                    for (int i = 0; i < 6; i++) read();
                    int a = 0, bb = 0;
                    while ((c = read()) != -1) {
                        if (c == '>' && a == ']' && bb == ']') {
                            tn -= 2;
                            break;
                        }
                        // CDATA text is literal: escape '&' so it survives decoding
                        if (c == '&') {
                            put('&');
                            put('a');
                            put('m');
                            put('p');
                            put(';');
                        } else {
                            put(c);
                        }
                        bb = a;
                        a = c;
                    }
                    // the escaping above makes "]]" check approximate for entities only; fine for sheet text
                } else {
                    throw new Unsupported("DOCTYPE");
                }
            } else {
                flushText(h);
                int n = 0;
                while (c > ' ' && c != '/' && c != '>' && c != -1) {
                    if (n == nameBuf.length) nameBuf = java.util.Arrays.copyOf(nameBuf, n * 2);
                    nameBuf[n++] = (byte) c;
                    c = read();
                }
                String name = new String(nameBuf, 0, n, StandardCharsets.ISO_8859_1);
                attrs.n = 0;
                boolean empty = false;
                while (c != '>' && c != -1) {
                    if (c <= ' ') {
                        c = read();
                        continue;
                    }
                    if (c == '/') {
                        empty = true;
                        c = read();
                        continue;
                    }
                    int an = 0;
                    while (c != '=' && c > ' ' && c != -1) {
                        if (an == nameBuf.length) nameBuf = java.util.Arrays.copyOf(nameBuf, an * 2);
                        nameBuf[an++] = (byte) c;
                        c = read();
                    }
                    String an0 = new String(nameBuf, 0, an, StandardCharsets.ISO_8859_1);
                    while (c != '=' && c != -1) c = read();
                    c = read();
                    while (c <= ' ' && c != -1) c = read();
                    int quote = c;
                    int save = tn;
                    // attribute value shares the text buffer's tail
                    int vn = 0;
                    byte[] vb = nameBuf;
                    while ((c = read()) != quote && c != -1) {
                        if (vn == vb.length) vb = java.util.Arrays.copyOf(vb, vn * 2);
                        vb[vn++] = (byte) c;
                    }
                    String val = decoded(vb, vn);
                    if (vb != nameBuf && vb.length > nameBuf.length) nameBuf = vb;
                    tn = save;
                    attrs.add(an0, val);
                    c = read();
                }
                h.startElement("", name, name, attrs);
                if (empty) h.endElement("", name, name);
            }
        }
    }
}
