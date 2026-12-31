package com.officelite.app.core;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** HTML / XHTML reading (tolerant, no external libraries) and writing for the Word module. */
public final class HtmlIO {
    private HtmlIO() {
    }

    // ------------------------------------------------------------ entities

    private static final Map<String, String> ENT = new HashMap<>();

    static {
        String[] e = {"amp", "&", "lt", "<", "gt", ">", "quot", "\"", "apos", "'", "nbsp", "\u00A0", "copy", "\u00A9", "reg", "\u00AE",
                "trade", "\u2122", "hellip", "\u2026", "ndash", "\u2013", "mdash", "\u2014", "lsquo", "\u2018", "rsquo", "\u2019",
                "ldquo", "\u201C", "rdquo", "\u201D", "bull", "\u2022", "middot", "\u00B7", "euro", "\u20AC", "pound", "\u00A3",
                "yen", "\u00A5", "cent", "\u00A2", "sect", "\u00A7", "deg", "\u00B0", "plusmn", "\u00B1", "times", "\u00D7",
                "divide", "\u00F7", "laquo", "\u00AB", "raquo", "\u00BB", "para", "\u00B6", "frac12", "\u00BD", "frac14", "\u00BC",
                "frac34", "\u00BE", "larr", "\u2190", "rarr", "\u2192", "uarr", "\u2191", "darr", "\u2193", "infin", "\u221E",
                "ne", "\u2260", "le", "\u2264", "ge", "\u2265", "micro", "\u00B5", "eacute", "\u00E9", "egrave", "\u00E8",
                "agrave", "\u00E0", "aacute", "\u00E1", "uuml", "\u00FC", "ouml", "\u00F6", "auml", "\u00E4", "szlig", "\u00DF",
                "ntilde", "\u00F1", "ccedil", "\u00E7", "iexcl", "\u00A1", "iquest", "\u00BF", "ensp", "\u2002", "emsp", "\u2003", "thinsp", "\u2009"};
        for (int i = 0; i < e.length; i += 2) ENT.put(e[i], e[i + 1]);
    }

    public static String unescape(String s) {
        if (s.indexOf('&') < 0) return s;
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '&') {
                b.append(c);
                continue;
            }
            int semi = s.indexOf(';', i);
            if (semi < 0 || semi - i > 10) {
                b.append(c);
                continue;
            }
            String name = s.substring(i + 1, semi);
            String rep = null;
            try {
                if (name.startsWith("#x") || name.startsWith("#X")) rep = new String(Character.toChars(Integer.parseInt(name.substring(2), 16)));
                else if (name.startsWith("#")) rep = new String(Character.toChars(Integer.parseInt(name.substring(1))));
                else rep = ENT.get(name);
            } catch (RuntimeException ex) {
                rep = null;
            }
            if (rep == null) b.append(c);
            else {
                b.append(rep);
                i = semi;
            }
        }
        return b.toString();
    }

    static String escape(String s) {
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': b.append("&amp;"); break;
                case '<': b.append("&lt;"); break;
                case '>': b.append("&gt;"); break;
                case '"': b.append("&quot;"); break;
                default:
                    if (c < 32 && c != '\t' && c != '\n') break; // not allowed in XML
                    b.append(c);
            }
        }
        return b.toString();
    }

    // ------------------------------------------------------------ reading

    private static final class Frame {
        String tag;
        DocModel.Run style;
        int align = -1;
        boolean list, ordered;
        int counter;
        int tableId;
    }

    private static boolean inCell(List<Frame> st) {
        for (Frame f : st) if (f.tag.equals("td") || f.tag.equals("th")) return true;
        return false;
    }

    private static int tableOf(List<Frame> st) {
        for (int k = st.size() - 1; k >= 0; k--) if (st.get(k).tableId > 0) return st.get(k).tableId;
        return 0;
    }

    /** Charset named in a meta tag, or null. */
    static String declaredCharset(byte[] b) {
        String head = new String(b, 0, Math.min(b.length, 4096), StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
        int i = head.indexOf("charset");
        if (i < 0) return null;
        i += 7;
        while (i < head.length() && (head.charAt(i) == '=' || head.charAt(i) == ' ' || head.charAt(i) == '"' || head.charAt(i) == '\'')) i++;
        int j = i;
        while (j < head.length() && (Character.isLetterOrDigit(head.charAt(j)) || head.charAt(j) == '-' || head.charAt(j) == '_')) j++;
        return j > i ? head.substring(i, j) : null;
    }

    public static DocModel read(byte[] bytes) {
        return read(bytes, null);
    }

    public static DocModel read(byte[] bytes, Map<String, byte[]> resources) {
        String cs = declaredCharset(bytes);
        String text;
        if (cs != null && !cs.equals("utf-8")) {
            try {
                text = new String(bytes, java.nio.charset.Charset.forName(cs));
            } catch (RuntimeException e) {
                text = TxtIO.decode(bytes);
            }
        } else {
            text = TxtIO.decode(bytes);
        }
        return fromHtml(text, resources);
    }

    private static boolean isBlock(String t) {
        switch (t) {
            case "p": case "div": case "h1": case "h2": case "h3": case "h4": case "h5": case "h6": case "li": case "tr": case "ul": case "ol":
            case "table": case "blockquote": case "pre": case "section": case "article": case "header": case "footer": case "hr": case "dd": case "dt":
            case "dl": case "body": case "title": case "figure": case "figcaption": case "address": case "nav": case "aside": case "center":
                return true;
            default:
                return false;
        }
    }

    public static DocModel fromHtml(String html) {
        return fromHtml(html, null);
    }

    public static DocModel fromHtml(String html, Map<String, byte[]> resources) {
        int tableCounter = 0;
        DocBuilder d = new DocBuilder();
        List<Frame> st = new ArrayList<>();
        Frame root = new Frame();
        root.tag = "#root";
        root.style = new DocModel.Run();
        st.add(root);
        int skip = 0; // inside <script>, <style>, <head>, <title>
        boolean pre = false;
        boolean needSpace = false;
        int i = 0, n = html.length();
        int bodyAt = indexOfIgnoreCase(html, "<body", 0);
        if (bodyAt > 0) i = bodyAt; // everything before <body> is metadata
        while (i < n) {
            char c = html.charAt(i);
            if (c == '<') {
                if (html.startsWith("<!--", i)) {
                    int e = html.indexOf("-->", i + 4);
                    i = e < 0 ? n : e + 3;
                    continue;
                }
                int e = tagEnd(html, i);
                if (e < 0) {
                    i = n;
                    continue;
                }
                String raw = html.substring(i + 1, e);
                i = e + 1;
                if (raw.startsWith("!") || raw.startsWith("?")) continue;
                boolean close = raw.startsWith("/");
                if (close) raw = raw.substring(1);
                boolean selfClose = raw.endsWith("/");
                if (selfClose) raw = raw.substring(0, raw.length() - 1);
                int sp = 0;
                while (sp < raw.length() && !Character.isWhitespace(raw.charAt(sp))) sp++;
                String tag = raw.substring(0, sp).toLowerCase(Locale.ROOT);
                int colon = tag.indexOf(':');
                if (colon >= 0) tag = tag.substring(colon + 1);
                Map<String, String> at = close ? null : attrs(raw.substring(sp));
                if (tag.equals("script") || tag.equals("style") || tag.equals("head") || tag.equals("title") || tag.equals("svg") || tag.equals("noscript")) {
                    if (close) skip = Math.max(0, skip - 1);
                    else if (!selfClose) {
                        // script/style content may contain '<': jump to the closing tag
                        if (tag.equals("script") || tag.equals("style")) {
                            int ce = indexOfIgnoreCase(html, "</" + tag, i);
                            if (ce < 0) i = n;
                            else {
                                int g = html.indexOf('>', ce);
                                i = g < 0 ? n : g + 1;
                            }
                        } else skip++;
                    }
                    continue;
                }
                if (skip > 0) continue;
                if (close) {
                    // pop to the matching open frame
                    for (int k = st.size() - 1; k > 0; k--) {
                        if (st.get(k).tag.equals(tag)) {
                            while (st.size() > k) st.remove(st.size() - 1);
                            break;
                        }
                    }
                    if (isBlock(tag) || tag.equals("td") || tag.equals("th")) {
                        if (tag.equals("pre")) pre = false;
                        if (!tag.equals("td") && !tag.equals("th")) {
                            if (!inCell(st) || tag.equals("tr") || tag.equals("table")) d.closePara();
                            else if (d.cur != null && !d.cur.runs.isEmpty() && !endsWithSpace(d.cur)) d.text(" ", null);
                        }
                    }
                    needSpace = false;
                    continue;
                }
                if (tag.equals("br")) {
                    DocModel.Para cur = d.cur;
                    d.para(cur == null ? DocModel.LEFT : cur.align);
                    continue;
                }
                if (tag.equals("hr")) {
                    d.closePara();
                    d.para(DocModel.LEFT);
                    d.text("________________________________", null);
                    d.closePara();
                    continue;
                }
                if (tag.equals("img")) {
                    String src = at.get("src");
                    byte[] data = null;
                    if (src != null) {
                        String s2 = unescape(src).trim();
                        if (s2.regionMatches(true, 0, "data:image", 0, 10)) {
                            int comma = s2.indexOf(',');
                            if (comma > 0 && s2.substring(0, comma).toLowerCase(Locale.ROOT).contains("base64")) data = MhtIO.b64(s2.substring(comma + 1));
                        } else if (resources != null) {
                            data = lookup(resources, s2);
                        }
                    }
                    DocModel.Image im = null;
                    if (data != null && !inCell(st)) {
                        int wp = pxToPt(at.get("width")), hp = pxToPt(at.get("height"));
                        im = ImageInfo.toImage(data, wp, hp);
                    }
                    if (im != null) {
                        d.closePara();
                        DocModel.Para ip = d.para(DocModel.LEFT);
                        ip.image = im;
                        d.closePara();
                        continue;
                    }
                    String alt = at.get("alt");
                    if (alt != null && !alt.isEmpty()) d.text("[" + unescape(alt) + "]", st.get(st.size() - 1).style);
                    continue;
                }
                Frame f = new Frame();
                f.tag = tag;
                Frame parent = st.get(st.size() - 1);
                f.style = parent.style.copyStyle();
                f.align = parent.align;
                f.list = false;
                int blockSize = 0;
                switch (tag) {
                    case "b": case "strong": f.style.bold = true; break;
                    case "i": case "em": case "cite": case "dfn": case "var": f.style.italic = true; break;
                    case "u": case "ins": f.style.underline = true; break;
                    case "s": case "strike": case "del": f.style.strike = true; break;
                    case "sub": f.style.script = -1; break;
                    case "sup": f.style.script = 1; break;
                    case "a": {
                        String href = at.get("href");
                        if (href != null) {
                            String h = unescape(href).trim();
                            String lh = h.toLowerCase(Locale.ROOT);
                            if (lh.startsWith("http://") || lh.startsWith("https://") || lh.startsWith("mailto:") || lh.startsWith("tel:") || lh.startsWith("#")) f.style.link = h;
                        }
                        break;
                    }
                    case "table": f.tableId = ++tableCounter; break;
                    case "mark": f.style.highlight = 0xFFFF00; break;
                    case "code": case "tt": case "kbd": case "samp": f.style.font = "Courier New"; break;
                    case "h1": f.style.bold = true; f.style.sizePt = 24; blockSize = 1; break;
                    case "h2": f.style.bold = true; f.style.sizePt = 18; blockSize = 1; break;
                    case "h3": f.style.bold = true; f.style.sizePt = 14; blockSize = 1; break;
                    case "h4": f.style.bold = true; f.style.sizePt = 12; blockSize = 1; break;
                    case "h5": case "h6": case "th": f.style.bold = true; break;
                    case "ul": f.list = true; break;
                    case "ol": f.list = true; f.ordered = true; break;
                    case "pre": pre = true; f.style.font = "Courier New"; break;
                    case "center": f.align = DocModel.CENTER; break;
                    case "font": {
                        int col = Css.color(at.get("color"));
                        if (col >= 0) f.style.color = col;
                        String face = Css.firstFont(at.get("face"));
                        if (face != null) f.style.font = face;
                        String size = at.get("size");
                        if (size != null) {
                            try {
                                int s = Integer.parseInt(size.trim());
                                int[] pt = {0, 8, 10, 12, 14, 18, 24, 36};
                                if (s >= 1 && s <= 7) f.style.sizePt = pt[s];
                            } catch (NumberFormatException ignored) {
                                // keep the parent's size
                            }
                        }
                        break;
                    }
                    default:
                        break;
                }
                String al = at.get("align");
                if (al != null) f.align = alignOf(al, f.align);
                String style = at.get("style");
                if (style != null) applyStyle(f, Css.declarations(style));
                st.add(f);
                if (selfClose || tag.equals("meta") || tag.equals("link") || tag.equals("input")) {
                    st.remove(st.size() - 1);
                    continue;
                }
                String stl0 = at.get("style");
                if (stl0 != null && stl0.toLowerCase(Locale.ROOT).replace(" ", "").contains("page-break-before:always") && !inCell(st)) {
                    d.closePara();
                    d.para(DocModel.LEFT).pageBreak = true;
                    d.closePara();
                }
                boolean cellInner = inCell(st.subList(0, st.size() - 1)) && !tag.equals("td") && !tag.equals("th") && !tag.equals("tr") && !tag.equals("table");
                if (cellInner && isBlock(tag)) {
                    if (d.cur != null && !d.cur.runs.isEmpty() && !endsWithSpace(d.cur)) d.text(" ", null);
                } else if (isBlock(tag)) {
                    if (tag.equals("li")) {
                        Frame list = null;
                        for (int k = st.size() - 2; k > 0; k--) if (st.get(k).list) { list = st.get(k); break; }
                        d.closePara();
                        d.para(f.align < 0 ? DocModel.LEFT : f.align);
                        int depth = 0;
                        for (Frame x : st) if (x.list) depth++;
                        StringBuilder pfx = new StringBuilder();
                        for (int k = 1; k < depth; k++) pfx.append("    ");
                        if (list != null && list.ordered) pfx.append(++list.counter).append(". ");
                        else pfx.append("\u2022 ");
                        d.text(pfx.toString(), null);
                    } else if (tag.equals("ul") || tag.equals("ol") || tag.equals("table") || tag.equals("tbody") || tag.equals("thead")) {
                        d.closePara();
                    } else if (tag.equals("tr")) {
                        d.closePara();
                        d.para(DocModel.LEFT);
                        d.cur.tableId = tableOf(st);
                    } else {
                        d.closePara();
                        d.para(f.align < 0 ? DocModel.LEFT : f.align);
                    }
                }
                if (tag.equals("td") || tag.equals("th")) {
                    for (int k = st.size() - 2; k >= 0; k--) {
                        if (st.get(k).tag.equals("tr")) {
                            if (st.get(k).counter++ > 0 && d.cur != null) d.text("\t", null);
                            break;
                        }
                    }
                }
                needSpace = false;
                continue;
            }
            // text up to the next tag
            int e = html.indexOf('<', i);
            if (e < 0) e = n;
            String raw = html.substring(i, e);
            i = e;
            if (skip > 0) continue;
            String t = unescape(raw);
            Frame top = st.get(st.size() - 1);
            if (!pre) {
                t = t.replace('\u00A0', '\u0001'); // keep non-breaking spaces through the whitespace squeeze
                t = t.replaceAll("[ \\t\\r\\n\\f]+", " ").replace('\u0001', ' ');
                if (t.equals(" ")) {
                    if (d.cur == null || d.cur.runs.isEmpty()) continue;
                }
                if (d.cur == null || d.cur.runs.isEmpty() || endsWithSpace(d.cur)) t = stripLeading(t);
                if (t.isEmpty()) continue;
            } else {
                t = t.replace("\r\n", "\n");
                String[] lines = t.split("\n", -1);
                for (int k = 0; k < lines.length; k++) {
                    if (k > 0) d.para(top.align < 0 ? DocModel.LEFT : top.align);
                    d.text(lines[k], top.style);
                }
                continue;
            }
            if (d.cur == null) d.para(top.align < 0 ? DocModel.LEFT : top.align);
            d.text(t, top.style);
        }
        // drop trailing empty paragraphs created by closing tags
        DocModel m = d.done();
        tidy(m);
        return m;
    }

    private static boolean special(DocModel.Para p) {
        return p.tableId > 0 || p.pageBreak || p.image != null;
    }

    /** Drops empty paragraphs that only come from block tags around tables, pictures and page breaks (and leading/trailing ones). */
    static void tidy(DocModel m) {
        java.util.List<DocModel.Para> ps = m.paras;
        for (int i = ps.size() - 1; i >= 0; i--) {
            DocModel.Para p = ps.get(i);
            if (special(p) || !p.runs.isEmpty() || ps.size() == 1) continue;
            boolean prevSpecial = i > 0 && special(ps.get(i - 1)), nextSpecial = i + 1 < ps.size() && special(ps.get(i + 1));
            if (i == 0 || i == ps.size() - 1 || prevSpecial || nextSpecial) ps.remove(i);
        }
        if (ps.isEmpty()) ps.add(new DocModel.Para());
    }

    /** Finds an embedded picture by exact name, cid: id or file name. */
    static byte[] lookup(Map<String, byte[]> res, String src) {
        byte[] d = res.get(src);
        if (d == null) d = res.get(src.replace("cid:", ""));
        if (d == null) d = res.get("cid:" + src);
        if (d == null) {
            String base = baseName(src);
            for (Map.Entry<String, byte[]> e : res.entrySet()) {
                if (!base.isEmpty() && baseName(e.getKey()).equals(base)) return e.getValue();
            }
        }
        return d;
    }

    private static String baseName(String s) {
        int q = s.indexOf('?');
        if (q >= 0) s = s.substring(0, q);
        int k = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'));
        return k >= 0 ? s.substring(k + 1) : s;
    }

    private static int pxToPt(String v) {
        if (v == null) return 0;
        try {
            String t = v.trim().toLowerCase(Locale.ROOT).replace("px", "");
            if (t.endsWith("%")) return 0;
            return Math.round(Float.parseFloat(t) * 0.75f);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static boolean endsWithSpace(DocModel.Para p) {
        String t = p.runs.get(p.runs.size() - 1).text;
        return !t.isEmpty() && (t.charAt(t.length() - 1) == ' ' || t.charAt(t.length() - 1) == '\t');
    }

    private static String stripLeading(String t) {
        int k = 0;
        while (k < t.length() && t.charAt(k) == ' ') k++;
        return t.substring(k);
    }

    private static int indexOfIgnoreCase(String s, String what, int from) {
        int n = s.length(), m = what.length();
        for (int i = from; i + m <= n; i++) if (s.regionMatches(true, i, what, 0, m)) return i;
        return -1;
    }

    /** End index of the tag starting at i, respecting quotes. */
    private static int tagEnd(String s, int i) {
        char q = 0;
        for (int k = i + 1; k < s.length(); k++) {
            char c = s.charAt(k);
            if (q != 0) {
                if (c == q) q = 0;
            } else if (c == '"' || c == '\'') q = c;
            else if (c == '>') return k;
        }
        return -1;
    }

    private static Map<String, String> attrs(String s) {
        Map<String, String> m = new HashMap<>();
        int i = 0, n = s.length();
        while (i < n) {
            while (i < n && (Character.isWhitespace(s.charAt(i)) || s.charAt(i) == '/')) i++;
            int k = i;
            while (i < n && s.charAt(i) != '=' && !Character.isWhitespace(s.charAt(i)) && s.charAt(i) != '/') i++;
            if (i == k) break;
            String name = s.substring(k, i).toLowerCase(Locale.ROOT);
            while (i < n && Character.isWhitespace(s.charAt(i))) i++;
            String val = "";
            if (i < n && s.charAt(i) == '=') {
                i++;
                while (i < n && Character.isWhitespace(s.charAt(i))) i++;
                if (i < n && (s.charAt(i) == '"' || s.charAt(i) == '\'')) {
                    char q = s.charAt(i++);
                    int e = s.indexOf(q, i);
                    if (e < 0) e = n;
                    val = s.substring(i, e);
                    i = Math.min(n, e + 1);
                } else {
                    int e = i;
                    while (e < n && !Character.isWhitespace(s.charAt(e))) e++;
                    val = s.substring(i, e);
                    i = e;
                }
            }
            m.put(name, unescape(val));
        }
        return m;
    }

    private static int alignOf(String v, int def) {
        switch (v.trim().toLowerCase(Locale.ROOT)) {
            case "center": return DocModel.CENTER;
            case "right": case "end": return DocModel.RIGHT;
            case "justify": return DocModel.JUSTIFY;
            case "left": case "start": return DocModel.LEFT;
            default: return def;
        }
    }

    private static void applyStyle(Frame f, Map<String, String> d) {
        String w = d.get("font-weight");
        if (w != null) {
            String l = w.toLowerCase(Locale.ROOT);
            f.style.bold = l.equals("bold") || l.equals("bolder") || (l.matches("\\d+") && Integer.parseInt(l) >= 600);
        }
        String fs = d.get("font-style");
        if (fs != null) f.style.italic = fs.toLowerCase(Locale.ROOT).startsWith("italic") || fs.toLowerCase(Locale.ROOT).startsWith("oblique");
        String td = d.get("text-decoration");
        if (td == null) td = d.get("text-decoration-line");
        if (td != null) {
            f.style.underline = td.toLowerCase(Locale.ROOT).contains("underline");
            if (td.toLowerCase(Locale.ROOT).contains("line-through")) f.style.strike = true;
        }
        String va = d.get("vertical-align");
        if (va != null) {
            String lv = va.toLowerCase(Locale.ROOT);
            if (lv.equals("super")) f.style.script = 1;
            else if (lv.equals("sub")) f.style.script = -1;
        }
        int col = Css.color(d.get("color"));
        if (col >= 0) f.style.color = col;
        int bg = Css.color(d.get("background-color"));
        if (bg < 0) bg = Css.color(d.get("background"));
        if (bg >= 0 && bg != 0xFFFFFF) f.style.highlight = bg;
        int pt = Css.sizePt(d.get("font-size"), f.style.sizePt > 0 ? f.style.sizePt : 11);
        if (pt > 0) f.style.sizePt = pt;
        String fam = Css.firstFont(d.get("font-family"));
        if (fam != null) f.style.font = fam;
        String ta = d.get("text-align");
        if (ta != null) f.align = alignOf(ta, f.align);
    }

    // ------------------------------------------------------------ writing

    /** A complete HTML page (xhtml = true gives well-formed XHTML for EPUB). */
    public static String write(DocModel m, String title, boolean xhtml) {
        return write(m, title, xhtml, null);
    }

    /** images != null collects the pictures as {file name, bytes} and links them as images/NAME instead of data URIs. */
    public static String write(DocModel m, String title, boolean xhtml, java.util.List<Object[]> images) {
        StringBuilder b = new StringBuilder();
        if (xhtml) {
            b.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE html>\n<html xmlns=\"http://www.w3.org/1999/xhtml\">\n");
        } else {
            b.append("<!DOCTYPE html>\n<html>\n");
        }
        b.append("<head><meta charset=\"utf-8\"/><title>").append(escape(title)).append("</title>")
                .append("<style>body{font-family:Calibri,Arial,sans-serif;font-size:11pt;line-height:1.35}p{margin:0 0 6pt 0}</style></head>\n<body>\n");
        body(b, m, images);
        b.append("</body>\n</html>\n");
        return b.toString();
    }

    /** The paragraphs as HTML (no page wrapper): tables, pictures (data URIs), links and page breaks included. */
    public static void body(StringBuilder b, DocModel m) {
        body(b, m, null);
    }

    public static void body(StringBuilder b, DocModel m, java.util.List<Object[]> images) {
        java.util.List<DocModel.Para> ps = m.paras;
        for (int i = 0; i < ps.size(); i++) {
            DocModel.Para p = ps.get(i);
            if (p.tableId > 0) {
                int j = i;
                while (j < ps.size() && ps.get(j).tableId == p.tableId) j++;
                b.append("<table border=\"1\" cellspacing=\"0\" cellpadding=\"4\" style=\"border-collapse:collapse\">\n");
                for (int k = i; k < j; k++) {
                    b.append("<tr>");
                    for (java.util.List<DocModel.Run> cell : DocxWriter.cells(ps.get(k))) {
                        b.append("<td>");
                        DocModel.Para cp = new DocModel.Para();
                        cp.runs.addAll(cell);
                        runs(b, cp);
                        b.append("</td>");
                    }
                    b.append("</tr>\n");
                }
                b.append("</table>\n");
                i = j - 1;
                continue;
            }
            if (p.pageBreak) {
                b.append("<div style=\"page-break-before:always\"></div>\n");
                continue;
            }
            if (p.image != null && p.image.data != null) {
                String ext = p.image.ext == null ? "png" : p.image.ext.equals("jpg") ? "jpeg" : p.image.ext;
                b.append("<p");
                if (p.align != DocModel.LEFT) b.append(" style=\"text-align:").append(p.align == DocModel.CENTER ? "center" : "right").append("\"");
                b.append("><img alt=\"\" width=\"").append(Math.round(p.image.wPt / 0.75f)).append("\" height=\"").append(Math.round(p.image.hPt / 0.75f))
                        .append("\" src=\"");
                if (images != null) {
                    String fn = "img" + (images.size() + 1) + "." + (ext.equals("jpeg") ? "jpg" : ext);
                    images.add(new Object[]{fn, p.image.data});
                    b.append("images/").append(fn);
                } else {
                    b.append("data:image/").append(ext).append(";base64,").append(ImageInfo.b64(p.image.data));
                }
                b.append("\"/></p>\n");
                continue;
            }
            StringBuilder ps0 = new StringBuilder();
            if (p.align != DocModel.LEFT) ps0.append("text-align:").append(p.align == DocModel.CENTER ? "center" : p.align == DocModel.RIGHT ? "right" : "justify").append(';');
            if (p.indentPt > 0) ps0.append("margin-left:").append(p.indentPt).append("pt;");
            if (p.spacingPct > 0 && p.spacingPct != 100) ps0.append("line-height:").append(p.spacingPct / 100f).append(';');
            if (p.shade != 0) ps0.append("background-color:#").append(Css.hex(p.shade)).append(';');
            if (p.border) ps0.append("border:1px solid #000;");
            b.append("<p");
            if (ps0.length() > 0) b.append(" style=\"").append(ps0).append("\"");
            b.append(">");
            runs(b, p);
            b.append("</p>\n");
        }
    }

    private static void runs(StringBuilder b, DocModel.Para p) {
        boolean any = false;
        for (DocModel.Run r : p.runs) {
            if (r.text.isEmpty()) continue;
            any = true;
            StringBuilder css = new StringBuilder();
            if (r.sizePt > 0) css.append("font-size:").append(r.sizePt).append("pt;");
            if (r.color != 0) css.append("color:#").append(Css.hex(r.color)).append(';');
            if (r.highlight != 0) css.append("background-color:#").append(Css.hex(r.highlight)).append(';');
            if (r.font != null && !r.font.isEmpty()) css.append("font-family:'").append(escape(r.font).replace("'", "")).append("';");
            boolean span = css.length() > 0;
            boolean link = r.link != null && !r.link.isEmpty();
            if (link) b.append("<a href=\"").append(escape(r.link)).append("\">");
            if (span) b.append("<span style=\"").append(css).append("\">");
            if (r.bold) b.append("<b>");
            if (r.italic) b.append("<i>");
            if (r.underline) b.append("<u>");
            if (r.strike) b.append("<s>");
            if (r.script > 0) b.append("<sup>");
            if (r.script < 0) b.append("<sub>");
            String t = escape(r.text).replace("\t", "&#9;");
            b.append(t.replace("  ", " &#160;"));
            if (r.script < 0) b.append("</sub>");
            if (r.script > 0) b.append("</sup>");
            if (r.strike) b.append("</s>");
            if (r.underline) b.append("</u>");
            if (r.italic) b.append("</i>");
            if (r.bold) b.append("</b>");
            if (span) b.append("</span>");
            if (link) b.append("</a>");
        }
        if (!any) b.append("&#160;");
    }
}
