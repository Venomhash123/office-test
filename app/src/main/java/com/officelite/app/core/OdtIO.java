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
import java.util.List;
import java.util.ArrayList;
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
        Boolean strike;
        int script;
        boolean breakBefore, border;
        int indent, spacing, shade = -1;
    }

    private int tableCounter;
    private Map<String, byte[]> pictures = new HashMap<>();
    private final int[] ppIndent = {0}, ppSpacing = {0}, ppShade = {-1};
    private boolean ppBreak, ppBorder;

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
        Map<String, byte[]> pics = new HashMap<>();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                if (e.getName().equals("content.xml")) content = readAll(z);
                else if (e.getName().equals("styles.xml")) styleXml = readAll(z);
                else if (e.getName().startsWith("Pictures/") && !e.isDirectory()) pics.put(e.getName(), readAll(z));
            }
        }
        if (content == null) throw new IOException("Not a valid OpenDocument text file (content.xml missing)");
        OdtIO r = new OdtIO();
        r.pictures = pics;
        if (styleXml != null) r.loadStyles(parse(styleXml));
        Document d = parse(content);
        r.loadStyles(d);
        DocBuilder out = new DocBuilder();
        Element body = first(d.getDocumentElement(), "office:body");
        Element text = body == null ? null : first(body, "office:text");
        if (text != null) r.blocks(text, out, 0);
        DocModel done = out.done();
        HtmlIO.tidy(done);
        return done;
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
                String lt = tp.getAttribute("style:text-line-through-style");
                if (!lt.isEmpty()) p.strike = !lt.equals("none");
                String tpos = tp.getAttribute("style:text-position");
                if (tpos.startsWith("super")) p.script = 1;
                else if (tpos.startsWith("sub")) p.script = -1;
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
                if (pp.getAttribute("fo:break-before").equals("page")) p.breakBefore = true;
                p.indent = Css.sizePt(pp.getAttribute("fo:margin-left"), 0) > 0 ? Css.sizePt(pp.getAttribute("fo:margin-left"), 0) : 0;
                String lh = pp.getAttribute("fo:line-height");
                if (lh.endsWith("%")) {
                    try {
                        p.spacing = Integer.parseInt(lh.substring(0, lh.length() - 1).trim());
                    } catch (NumberFormatException ignored) {
                        p.spacing = 0;
                    }
                }
                int pbg = Css.color(pp.getAttribute("fo:background-color"));
                if (pbg >= 0) p.shade = pbg;
                String bd = pp.getAttribute("fo:border");
                if (!bd.isEmpty() && !bd.equals("none")) p.border = true;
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
        if (p.strike != null) r.strike = p.strike;
        if (p.script != 0) r.script = p.script;
        if (align != null && p.align >= 0) align[0] = p.align;
        if (align != null) {
            if (p.breakBefore) ppBreak = true;
            if (p.indent > 0) ppIndent[0] = p.indent;
            if (p.spacing > 0) ppSpacing[0] = p.spacing;
            if (p.shade >= 0 && p.shade != 0xFFFFFF) ppShade[0] = p.shade;
            if (p.border) ppBorder = true;
        }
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

    private static int lenPt(String v) {
        if (v == null || v.isEmpty()) return 0;
        try {
            String t = v.trim().toLowerCase(java.util.Locale.ROOT);
            float f = Float.parseFloat(t.replaceAll("[a-z%]+$", ""));
            if (t.endsWith("in")) return Math.round(f * 72);
            if (t.endsWith("cm")) return Math.round(f * 28.3465f);
            if (t.endsWith("mm")) return Math.round(f * 2.83465f);
            if (t.endsWith("px")) return Math.round(f * 0.75f);
            return Math.round(f);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private void table(Element t, DocBuilder out) {
        tableCounter++;
        tableRows(t, out, tableCounter);
    }

    private void tableRows(Element t, DocBuilder out, int id) {
        for (Node n = t.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            String nm = n.getNodeName();
            if (nm.equals("table:table-row")) {
                out.para(DocModel.LEFT).tableId = id;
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
                tableRows((Element) n, out, id);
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
        ppBreak = false;
        ppBorder = false;
        ppIndent[0] = 0;
        ppSpacing[0] = 0;
        ppShade[0] = -1;
        apply(p.getAttribute("text:style-name"), base, align, 0);
        if (ppBreak) {
            out.closePara();
            out.para(DocModel.LEFT).pageBreak = true;
            out.closePara();
        }
        out.para(align[0]);
        out.cur.indentPt = ppIndent[0];
        out.cur.spacingPct = ppSpacing[0];
        out.cur.shade = ppShade[0] > 0 ? ppShade[0] : 0;
        out.cur.border = ppBorder;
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
                    case "text:a": {
                        DocModel.Run r = base.copyStyle();
                        String href = e.getAttribute("xlink:href");
                        String lh = href.toLowerCase(java.util.Locale.ROOT);
                        if (lh.startsWith("http://") || lh.startsWith("https://") || lh.startsWith("mailto:") || lh.startsWith("tel:") || lh.startsWith("#")) r.link = href;
                        inline(e, out, r);
                        break;
                    }
                    case "draw:frame": {
                        Element img = first(e, "draw:image");
                        byte[] data = img == null ? null : pictures.get(img.getAttribute("xlink:href"));
                        if (data != null) {
                            DocModel.Image im = ImageInfo.toImage(data, lenPt(e.getAttribute("svg:width")), lenPt(e.getAttribute("svg:height")));
                            if (im != null) {
                                out.closePara();
                                out.para(DocModel.LEFT).image = im;
                                out.closePara();
                            }
                        }
                        break;
                    }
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
        List<Object[]> pics = new ArrayList<>();
        String content = content(m, pics);
        ZipOutputStream z = new ZipOutputStream(out);
        stored(z, "mimetype", (template ? TEMPLATE_MIME : TEXT_MIME).getBytes(StandardCharsets.US_ASCII));
        StringBuilder mf = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<manifest:manifest xmlns:manifest=\"urn:oasis:names:tc:opendocument:xmlns:manifest:1.0\" manifest:version=\"1.2\">"
                + "<manifest:file-entry manifest:full-path=\"/\" manifest:version=\"1.2\" manifest:media-type=\"" + (template ? TEMPLATE_MIME : TEXT_MIME) + "\"/>"
                + "<manifest:file-entry manifest:full-path=\"content.xml\" manifest:media-type=\"text/xml\"/>"
                + "<manifest:file-entry manifest:full-path=\"styles.xml\" manifest:media-type=\"text/xml\"/>"
                + "<manifest:file-entry manifest:full-path=\"meta.xml\" manifest:media-type=\"text/xml\"/>");
        for (Object[] pc : pics) {
            String fn = (String) pc[0];
            mf.append("<manifest:file-entry manifest:full-path=\"Pictures/").append(fn).append("\" manifest:media-type=\"image/")
                    .append(fn.endsWith(".png") ? "png" : fn.endsWith(".gif") ? "gif" : "jpeg").append("\"/>");
        }
        mf.append("</manifest:manifest>");
        put(z, "META-INF/manifest.xml", mf.toString());
        put(z, "meta.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<office:document-meta xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\" "
                + "xmlns:meta=\"urn:oasis:names:tc:opendocument:xmlns:meta:1.0\" office:version=\"1.2\"><office:meta><meta:generator>OfficeLite</meta:generator></office:meta></office:document-meta>");
        put(z, "styles.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<office:document-styles xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\" "
                + "xmlns:style=\"urn:oasis:names:tc:opendocument:xmlns:style:1.0\" xmlns:fo=\"urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0\" office:version=\"1.2\">"
                + "<office:styles><style:default-style style:family=\"paragraph\"><style:text-properties style:font-name=\"Calibri\" fo:font-size=\"11pt\"/></style:default-style>"
                + "<style:style style:name=\"Standard\" style:family=\"paragraph\" style:class=\"text\"/></office:styles></office:document-styles>");
        put(z, "content.xml", content);
        for (Object[] pc : pics) {
            z.putNextEntry(new ZipEntry("Pictures/" + pc[0]));
            z.write((byte[]) pc[1]);
            z.closeEntry();
        }
        z.finish();
    }

    private static String runsXml(Map<String, String> auto, List<DocModel.Run> runs) {
        StringBuilder body = new StringBuilder();
        for (DocModel.Run r : runs) {
            if (r.text.isEmpty()) continue;
            StringBuilder tp = new StringBuilder();
            if (r.bold) tp.append(" fo:font-weight=\"bold\"");
            if (r.italic) tp.append(" fo:font-style=\"italic\"");
            if (r.underline) tp.append(" style:text-underline-style=\"solid\" style:text-underline-width=\"auto\" style:text-underline-color=\"font-color\"");
            if (r.strike) tp.append(" style:text-line-through-style=\"solid\"");
            if (r.script > 0) tp.append(" style:text-position=\"super 58%\"");
            if (r.script < 0) tp.append(" style:text-position=\"sub 58%\"");
            if (r.sizePt > 0) tp.append(" fo:font-size=\"").append(r.sizePt).append("pt\"");
            if (r.color != 0) tp.append(" fo:color=\"#").append(Css.hex(r.color)).append("\"");
            if (r.highlight != 0) tp.append(" fo:background-color=\"#").append(Css.hex(r.highlight)).append("\"");
            if (r.font != null && !r.font.isEmpty()) tp.append(" style:font-name=\"").append(HtmlIO.escape(r.font)).append("\" fo:font-family=\"").append(HtmlIO.escape(r.font)).append("\"");
            String esc = text(r.text);
            String inner;
            if (tp.length() == 0) inner = esc;
            else {
                String nm = name(auto, "text", "<style:text-properties" + tp + "/>");
                inner = "<text:span text:style-name=\"" + nm + "\">" + esc + "</text:span>";
            }
            if (r.link != null && !r.link.isEmpty()) inner = "<text:a xlink:type=\"simple\" xlink:href=\"" + HtmlIO.escape(r.link) + "\">" + inner + "</text:a>";
            body.append(inner);
        }
        return body.toString();
    }

    private static String paraStyle(Map<String, String> auto, DocModel.Para p, boolean pageBreak) {
        StringBuilder x = new StringBuilder();
        if (p.align != DocModel.LEFT) x.append(" fo:text-align=\"").append(p.align == DocModel.CENTER ? "center" : p.align == DocModel.RIGHT ? "end" : "justify").append("\"");
        if (p.indentPt > 0) x.append(" fo:margin-left=\"").append(p.indentPt).append("pt\"");
        if (p.spacingPct > 0 && p.spacingPct != 100) x.append(" fo:line-height=\"").append(p.spacingPct).append("%\"");
        if (p.shade != 0) x.append(" fo:background-color=\"#").append(Css.hex(p.shade)).append("\"");
        if (p.border) x.append(" fo:border=\"0.5pt solid #000000\" fo:padding=\"0.04in\"");
        if (pageBreak) x.append(" fo:break-before=\"page\"");
        return x.length() == 0 ? null : name(auto, "paragraph", "<style:paragraph-properties" + x + "/>");
    }

    private static String content(DocModel m, List<Object[]> pics) {
        Map<String, String> auto = new LinkedHashMap<>(); // style xml -> name
        StringBuilder body = new StringBuilder();
        List<DocModel.Para> ps = m.paras;
        int tableNo = 0;
        for (int i = 0; i < ps.size(); i++) {
            DocModel.Para p = ps.get(i);
            if (p.tableId > 0) {
                int j = i;
                while (j < ps.size() && ps.get(j).tableId == p.tableId) j++;
                int cols = 1;
                for (int k = i; k < j; k++) cols = Math.max(cols, DocxWriter.cells(ps.get(k)).size());
                String cell = name(auto, "table-cell", "<style:table-cell-properties fo:border=\"0.5pt solid #000000\" fo:padding=\"0.04in\"/>");
                body.append("<table:table table:name=\"Table").append(++tableNo).append("\"><table:table-column table:number-columns-repeated=\"").append(cols).append("\"/>");
                for (int k = i; k < j; k++) {
                    body.append("<table:table-row>");
                    List<List<DocModel.Run>> cells = DocxWriter.cells(ps.get(k));
                    for (int c = 0; c < cols; c++) {
                        body.append("<table:table-cell table:style-name=\"").append(cell).append("\" office:value-type=\"string\"><text:p text:style-name=\"Standard\">");
                        if (c < cells.size()) body.append(runsXml(auto, cells.get(c)));
                        body.append("</text:p></table:table-cell>");
                    }
                    body.append("</table:table-row>");
                }
                body.append("</table:table>");
                i = j - 1;
                continue;
            }
            if (p.pageBreak) {
                String st = name(auto, "paragraph", "<style:paragraph-properties fo:break-before=\"page\"/>");
                body.append("<text:p text:style-name=\"").append(st).append("\"/>");
                continue;
            }
            String pst = paraStyle(auto, p, false);
            if (p.image != null && p.image.data != null) {
                String ext = p.image.ext == null ? "png" : p.image.ext;
                String fn = "img" + (pics.size() + 1) + "." + (ext.equals("jpeg") ? "jpg" : ext);
                pics.add(new Object[]{fn, p.image.data});
                body.append("<text:p text:style-name=\"").append(pst == null ? "Standard" : pst).append("\"><draw:frame draw:name=\"Image").append(pics.size())
                        .append("\" text:anchor-type=\"as-char\" svg:width=\"").append(p.image.wPt).append("pt\" svg:height=\"").append(p.image.hPt)
                        .append("pt\"><draw:image xlink:href=\"Pictures/").append(fn).append("\" xlink:type=\"simple\" xlink:show=\"embed\" xlink:actuate=\"onLoad\"/></draw:frame></text:p>");
                continue;
            }
            body.append("<text:p text:style-name=\"").append(pst == null ? "Standard" : pst).append("\">").append(runsXml(auto, p.runs)).append("</text:p>");
        }
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<office:document-content xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\" "
                + "xmlns:style=\"urn:oasis:names:tc:opendocument:xmlns:style:1.0\" xmlns:text=\"urn:oasis:names:tc:opendocument:xmlns:text:1.0\" "
                + "xmlns:table=\"urn:oasis:names:tc:opendocument:xmlns:table:1.0\" xmlns:draw=\"urn:oasis:names:tc:opendocument:xmlns:drawing:1.0\" "
                + "xmlns:svg=\"urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0\" xmlns:xlink=\"http://www.w3.org/1999/xlink\" "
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
