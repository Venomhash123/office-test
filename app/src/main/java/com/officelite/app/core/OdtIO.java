package com.officelite.app.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/** OpenDocument Text (.odt) and its template (.ott): text, spans, headings, lists, simple tables. */
public final class OdtIO {
    private OdtIO() {
    }

    private static final String TEXT_MIME = "application/vnd.oasis.opendocument.text";
    private static final String TEMPLATE_MIME = "application/vnd.oasis.opendocument.text-template";

    // ------------------------------------------------------------ reading

    private static final class Props {
        Boolean bold, italic, underline;
        int size, color = -1, highlight = -1;
        String font;
        int align = -1;
        String parent;
    }

    private final Map<String, Props> styles = new HashMap<>();
    private final Map<String, String> fontFaces = new HashMap<>();

    /** True when the zip's "mimetype" entry names a text document or template; false for other ODF types. */
    public static boolean isTemplate(byte[] zipBytes) {
        return TEMPLATE_MIME.equals(mimetypeOf(zipBytes));
    }

    public static String mimetypeOf(byte[] zipBytes) {
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                if (e.getName().equals("mimetype")) return new String(readAll(z), StandardCharsets.US_ASCII).trim();
            }
        } catch (IOException ignored) {
            // not a zip
        }
        return "";
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        int n;
        long total = 0;
        while ((n = in.read(b)) != -1) {
            total += n;
            if (total > 80L * 1024 * 1024) throw new IOException("File too large to open");
            o.write(b, 0, n);
        }
        return o.toByteArray();
    }

    public static DocModel read(byte[] zipBytes) throws IOException {
        byte[] content = null, styleXml = null;
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                if (e.getName().equals("content.xml")) content = readAll(z);
                else if (e.getName().equals("styles.xml")) styleXml = readAll(z);
            }
        }
        if (content == null) throw new IOException("Not a valid OpenDocument text file (content.xml missing)");
        OdtIO r = new OdtIO();
        if (styleXml != null) r.loadStyles(parse(styleXml));
        Document d = parse(content);
        r.loadStyles(d);
        DocBuilder out = new DocBuilder();
        Element body = first(d.getDocumentElement(), "office:body");
        Element text = body == null ? null : first(body, "office:text");
        if (text != null) r.blocks(text, out, 0);
        return out.done();
    }

    private static Document parse(byte[] b) throws IOException {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(false);
            try {
                f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            } catch (Exception ignored) {
                // optional
            }
            return f.newDocumentBuilder().parse(new ByteArrayInputStream(b));
        } catch (Exception e) {
            throw new IOException("Cannot read XML: " + e.getMessage());
        }
    }

    private static Element first(Element p, String name) {
        for (Node n = p.getFirstChild(); n != null; n = n.getNextSibling()) if (n.getNodeType() == Node.ELEMENT_NODE && n.getNodeName().equals(name)) return (Element) n;
        return null;
    }

    private void loadStyles(Document d) {
        org.w3c.dom.NodeList fs = d.getElementsByTagName("style:font-face");
        for (int i = 0; i < fs.getLength(); i++) {
            Element e = (Element) fs.item(i);
            String fam = e.getAttribute("svg:font-family");
            if (fam.isEmpty()) fam = e.getAttribute("style:name");
            fontFaces.put(e.getAttribute("style:name"), Css.firstFont(fam.replace("'", "")) == null ? fam.replace("'", "") : Css.firstFont(fam));
        }
        org.w3c.dom.NodeList l = d.getElementsByTagName("style:style");
        for (int i = 0; i < l.getLength(); i++) {
            Element e = (Element) l.item(i);
            Props p = new Props();
            p.parent = e.getAttribute("style:parent-style-name");
            Element tp = first(e, "style:text-properties");
            if (tp != null) {
                String w = tp.getAttribute("fo:font-weight");
                if (!w.isEmpty()) p.bold = w.equals("bold") || (w.matches("\\d+") && Integer.parseInt(w) >= 600);
                String it = tp.getAttribute("fo:font-style");
                if (!it.isEmpty()) p.italic = it.equals("italic") || it.equals("oblique");
                String u = tp.getAttribute("style:text-underline-style");
                if (!u.isEmpty()) p.underline = !u.equals("none");
                int sz = Css.sizePt(tp.getAttribute("fo:font-size"), 12);
                if (sz > 0) p.size = sz;
                int col = Css.color(tp.getAttribute("fo:color"));
                if (col >= 0) p.color = col;
                int bg = Css.color(tp.getAttribute("fo:background-color"));
                if (bg >= 0) p.highlight = bg;
                String fn = tp.getAttribute("style:font-name");
                if (fn.isEmpty()) fn = tp.getAttribute("fo:font-family");
                if (!fn.isEmpty()) p.font = fontFaces.containsKey(fn) ? fontFaces.get(fn) : fn.replace("'", "");
            }
            Element pp = first(e, "style:paragraph-properties");
            if (pp != null) {
                String a = pp.getAttribute("fo:text-align");
                if (a.equals("center")) p.align = DocModel.CENTER;
                else if (a.equals("end") || a.equals("right")) p.align = DocModel.RIGHT;
                else if (a.equals("justify")) p.align = DocModel.JUSTIFY;
                else if (a.equals("start") || a.equals("left")) p.align = DocModel.LEFT;
            }
            styles.put(e.getAttribute("style:name"), p);
        }
    }

    private void apply(String name, DocModel.Run r, int[] align, int depth) {
        if (name == null || name.isEmpty() || depth > 10) return;
        Props p = styles.get(name);
        if (p == null) return;
        apply(p.parent, r, align, depth + 1);
        if (p.bold != null) r.bold = p.bold;
        if (p.italic != null) r.italic = p.italic;
        if (p.underline != null) r.underline = p.underline;
        if (p.size > 0) r.sizePt = p.size;
        if (p.color >= 0) r.color = p.color;
        if (p.highlight >= 0) r.highlight = p.highlight == 0xFFFFFF ? 0 : p.highlight;
        if (p.font != null) r.font = p.font;
        if (align != null && p.align >= 0) align[0] = p.align;
    }

    private void blocks(Element parent, DocBuilder out, int listDepth) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element e = (Element) n;
            String nm = e.getNodeName();
            if (nm.equals("text:p") || nm.equals("text:h")) {
                paragraph(e, out, listDepth, nm.equals("text:h"));
            } else if (nm.equals("text:list")) {
                for (Node li = e.getFirstChild(); li != null; li = li.getNextSibling()) {
                    if (li.getNodeType() == Node.ELEMENT_NODE && (li.getNodeName().equals("text:list-item") || li.getNodeName().equals("text:list-header"))) {
                        blocks((Element) li, out, listDepth + 1);
                    }
                }
            } else if (nm.equals("table:table")) {
                table(e, out);
            } else if (nm.equals("text:section") || nm.equals("text:index-body") || nm.equals("text:table-of-content") || nm.equals("text:index-title")) {
                blocks(e, out, listDepth);
            }
        }
    }

    private void table(Element t, DocBuilder out) {
        for (Node n = t.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            String nm = n.getNodeName();
            if (nm.equals("table:table-row")) {
                out.para(DocModel.LEFT);
                boolean first = true;
                for (Node c = n.getFirstChild(); c != null; c = c.getNextSibling()) {
                    if (c.getNodeType() != Node.ELEMENT_NODE || !c.getNodeName().equals("table:table-cell")) continue;
                    if (!first) out.text("\t", null);
                    first = false;
                    StringBuilder sb = new StringBuilder();
                    for (Node p = c.getFirstChild(); p != null; p = p.getNextSibling()) {
                        if (p.getNodeType() == Node.ELEMENT_NODE && (p.getNodeName().equals("text:p") || p.getNodeName().equals("text:h"))) {
                            if (sb.length() > 0) sb.append(' ');
                            sb.append(plain((Element) p));
                        }
                    }
                    out.text(sb.toString(), null);
                }
                out.closePara();
            } else if (nm.equals("table:table-header-rows") || nm.equals("table:table-rows") || nm.equals("table:table-row-group")) {
                table((Element) n, out);
            }
        }
    }

    private String plain(Element p) {
        StringBuilder sb = new StringBuilder();
        for (Node n = p.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() == Node.TEXT_NODE) sb.append(n.getNodeValue());
            else if (n.getNodeType() == Node.ELEMENT_NODE) {
                String nm = n.getNodeName();
                if (nm.equals("text:s")) {
                    int c = 1;
                    try {
                        c = Integer.parseInt(((Element) n).getAttribute("text:c"));
                    } catch (NumberFormatException ignored) {
                        c = 1;
                    }
                    for (int i = 0; i < Math.min(c, 200); i++) sb.append(' ');
                } else if (nm.equals("text:tab")) sb.append('\t');
                else sb.append(plain((Element) n));
            }
        }
        return sb.toString();
    }

    private void paragraph(Element p, DocBuilder out, int listDepth, boolean heading) {
        DocModel.Run base = new DocModel.Run();
        int[] align = {DocModel.LEFT};
        if (heading) {
            base.bold = true;
            int lvl = 1;
            try {
                lvl = Integer.parseInt(p.getAttribute("text:outline-level"));
            } catch (NumberFormatException ignored) {
                lvl = 1;
            }
            base.sizePt = lvl <= 1 ? 20 : lvl == 2 ? 16 : lvl == 3 ? 14 : 12;
        }
        apply(p.getAttribute("text:style-name"), base, align, 0);
        out.para(align[0]);
        if (listDepth > 0) {
            StringBuilder pfx = new StringBuilder();
            for (int i = 1; i < listDepth; i++) pfx.append("    ");
            out.text(pfx.append("\u2022 ").toString(), null);
        }
        inline(p, out, base);
        out.closePara();
    }

    private void inline(Element p, DocBuilder out, DocModel.Run base) {
        for (Node n = p.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() == Node.TEXT_NODE) {
                out.text(n.getNodeValue().replaceAll("[\\r\\n]+", " "), base);
            } else if (n.getNodeType() == Node.ELEMENT_NODE) {
                Element e = (Element) n;
                String nm = e.getNodeName();
                switch (nm) {
                    case "text:span": {
                        DocModel.Run r = base.copyStyle();
                        apply(e.getAttribute("text:style-name"), r, null, 0);
                        inline(e, out, r);
                        break;
                    }
                    case "text:s": {
                        int c = 1;
                        try {
                            c = Integer.parseInt(e.getAttribute("text:c"));
                        } catch (NumberFormatException ignored) {
                            c = 1;
                        }
                        StringBuilder sb = new StringBuilder();
                        for (int i = 0; i < Math.min(c, 200); i++) sb.append(' ');
                        out.text(sb.toString(), base);
                        break;
                    }
                    case "text:tab": out.text("\t", base); break;
                    case "text:line-break": out.para(out.cur == null ? DocModel.LEFT : out.cur.align); break;
                    case "text:a": inline(e, out, base); break;
                    case "text:note": case "text:bookmark": case "text:bookmark-start": case "text:bookmark-end": case "text:soft-page-break": break;
                    default: inline(e, out, base);
                }
            }
        }
    }

    // ------------------------------------------------------------ writing

    private static void stored(ZipOutputStream z, String name, byte[] data) throws IOException {
        ZipEntry e = new ZipEntry(name);
        e.setMethod(ZipEntry.STORED);
        e.setSize(data.length);
        e.setCompressedSize(data.length);
        CRC32 c = new CRC32();
        c.update(data);
        e.setCrc(c.getValue());
        z.putNextEntry(e);
        z.write(data);
        z.closeEntry();
    }

    private static void put(ZipOutputStream z, String name, String content) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(content.getBytes(StandardCharsets.UTF_8));
        z.closeEntry();
    }

    public static void write(DocModel m, OutputStream out, boolean template) throws IOException {
        ZipOutputStream z = new ZipOutputStream(out);
        stored(z, "mimetype", (template ? TEMPLATE_MIME : TEXT_MIME).getBytes(StandardCharsets.US_ASCII));
        put(z, "META-INF/manifest.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<manifest:manifest xmlns:manifest=\"urn:oasis:names:tc:opendocument:xmlns:manifest:1.0\" manifest:version=\"1.2\">"
                + "<manifest:file-entry manifest:full-path=\"/\" manifest:version=\"1.2\" manifest:media-type=\"" + (template ? TEMPLATE_MIME : TEXT_MIME) + "\"/>"
                + "<manifest:file-entry manifest:full-path=\"content.xml\" manifest:media-type=\"text/xml\"/>"
                + "<manifest:file-entry manifest:full-path=\"styles.xml\" manifest:media-type=\"text/xml\"/>"
                + "<manifest:file-entry manifest:full-path=\"meta.xml\" manifest:media-type=\"text/xml\"/></manifest:manifest>");
        put(z, "meta.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<office:document-meta xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\" "
                + "xmlns:meta=\"urn:oasis:names:tc:opendocument:xmlns:meta:1.0\" office:version=\"1.2\"><office:meta><meta:generator>OfficeLite</meta:generator></office:meta></office:document-meta>");
        put(z, "styles.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<office:document-styles xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\" "
                + "xmlns:style=\"urn:oasis:names:tc:opendocument:xmlns:style:1.0\" xmlns:fo=\"urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0\" office:version=\"1.2\">"
                + "<office:styles><style:default-style style:family=\"paragraph\"><style:text-properties style:font-name=\"Calibri\" fo:font-size=\"11pt\"/></style:default-style>"
                + "<style:style style:name=\"Standard\" style:family=\"paragraph\" style:class=\"text\"/></office:styles></office:document-styles>");
        put(z, "content.xml", content(m));
        z.finish();
    }

    private static String content(DocModel m) {
        Map<String, String> auto = new LinkedHashMap<>(); // style xml -> name
        StringBuilder body = new StringBuilder();
        for (DocModel.Para p : m.paras) {
            String pst = null;
            if (p.align != DocModel.LEFT) {
                String x = "<style:paragraph-properties fo:text-align=\"" + (p.align == DocModel.CENTER ? "center" : p.align == DocModel.RIGHT ? "end" : "justify") + "\"/>";
                pst = name(auto, "paragraph", x);
            }
            body.append("<text:p text:style-name=\"").append(pst == null ? "Standard" : pst).append("\">");
            for (DocModel.Run r : p.runs) {
                if (r.text.isEmpty()) continue;
                StringBuilder tp = new StringBuilder();
                if (r.bold) tp.append(" fo:font-weight=\"bold\"");
                if (r.italic) tp.append(" fo:font-style=\"italic\"");
                if (r.underline) tp.append(" style:text-underline-style=\"solid\" style:text-underline-width=\"auto\" style:text-underline-color=\"font-color\"");
                if (r.sizePt > 0) tp.append(" fo:font-size=\"").append(r.sizePt).append("pt\"");
                if (r.color != 0) tp.append(" fo:color=\"#").append(Css.hex(r.color)).append("\"");
                if (r.highlight != 0) tp.append(" fo:background-color=\"#").append(Css.hex(r.highlight)).append("\"");
                if (r.font != null && !r.font.isEmpty()) tp.append(" style:font-name=\"").append(HtmlIO.escape(r.font)).append("\" fo:font-family=\"").append(HtmlIO.escape(r.font)).append("\"");
                String esc = text(r.text);
                if (tp.length() == 0) body.append(esc);
                else {
                    String nm = name(auto, "text", "<style:text-properties" + tp + "/>");
                    body.append("<text:span text:style-name=\"").append(nm).append("\">").append(esc).append("</text:span>");
                }
            }
            body.append("</text:p>");
        }
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<office:document-content xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\" "
                + "xmlns:style=\"urn:oasis:names:tc:opendocument:xmlns:style:1.0\" xmlns:text=\"urn:oasis:names:tc:opendocument:xmlns:text:1.0\" "
                + "xmlns:fo=\"urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0\" office:version=\"1.2\"><office:automatic-styles>");
        for (Map.Entry<String, String> e : auto.entrySet()) {
            String key = e.getKey();
            int bar = key.indexOf('|');
            sb.append("<style:style style:name=\"").append(e.getValue()).append("\" style:family=\"").append(key, 0, bar).append("\">").append(key.substring(bar + 1)).append("</style:style>");
        }
        sb.append("</office:automatic-styles><office:body><office:text>").append(body).append("</office:text></office:body></office:document-content>");
        return sb.toString();
    }

    private static String name(Map<String, String> auto, String family, String xml) {
        String key = family + "|" + xml;
        String n = auto.get(key);
        if (n == null) {
            n = (family.equals("text") ? "T" : "P") + (auto.size() + 1);
            auto.put(key, n);
        }
        return n;
    }

    private static String text(String t) {
        StringBuilder b = new StringBuilder();
        int spaces = 0;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == ' ') {
                spaces++;
                if (spaces == 1) b.append(' ');
                else b.append("<text:s/>");
                continue;
            }
            spaces = 0;
            if (c == '\t') b.append("<text:tab/>");
            else if (c == '\n') b.append("<text:line-break/>");
            else if (c == '&') b.append("&amp;");
            else if (c == '<') b.append("&lt;");
            else if (c == '>') b.append("&gt;");
            else if (c < 32) continue;
            else b.append(c);
        }
        return b.toString();
    }
}
