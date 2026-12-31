package com.officelite.app.core;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/** Word XML: the 2003 "WordprocessingML" single file, and the 2007 "Flat OPC" single file (both are .xml). */
public final class Word2003Xml {
    private Word2003Xml() {
    }

    private static Document parse(byte[] b) throws IOException {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(false);
            try {
                f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            } catch (Exception ignored) {
                // not supported on every parser
            }
            DocumentBuilder db = f.newDocumentBuilder();
            return db.parse(new ByteArrayInputStream(b));
        } catch (Exception e) {
            throw new IOException("Not a readable Word XML file: " + e.getMessage());
        }
    }

    /** True when the bytes start like a Word 2003 or Flat OPC XML document. */
    public static boolean looksLike(byte[] b) {
        String h = new String(b, 0, Math.min(b.length, 2048), StandardCharsets.ISO_8859_1);
        return h.contains("<w:wordDocument") || h.contains("progid=\"Word.Document\"") || h.contains("<pkg:package");
    }

    public static DocModel read(byte[] bytes) throws IOException {
        Document d = parse(bytes);
        Element root = d.getDocumentElement();
        if (root.getNodeName().equals("pkg:package")) return readFlatOpc(root);
        DocBuilder out = new DocBuilder();
        BIN = new HashMap<>();
        NodeList bins = d.getElementsByTagName("w:binData");
        for (int i = 0; i < bins.getLength(); i++) {
            Element e = (Element) bins.item(i);
            byte[] raw = MhtIO.b64(e.getTextContent().replaceAll("\\s", ""));
            if (raw != null) BIN.put(e.getAttribute("w:name"), raw);
        }
        NodeList bodies = d.getElementsByTagName("w:body");
        if (bodies.getLength() > 0) walk(bodies.item(0), out);
        DocModel mm = out.done();
        HtmlIO.tidy(mm);
        BIN = null;
        return mm;
    }

    private static Map<String, byte[]> BIN;

    private static DocModel readFlatOpc(Element pkg) throws IOException {
        NodeList parts = pkg.getElementsByTagName("pkg:part");
        byte[] doc = null, styles = null;
        for (int i = 0; i < parts.getLength(); i++) {
            Element p = (Element) parts.item(i);
            String name = p.getAttribute("pkg:name");
            NodeList xd = p.getElementsByTagName("pkg:xmlData");
            if (xd.getLength() == 0) continue;
            Node first = null;
            for (Node n = xd.item(0).getFirstChild(); n != null; n = n.getNextSibling()) if (n.getNodeType() == Node.ELEMENT_NODE) first = n;
            if (first == null) continue;
            String xml = nodeToString(first);
            if (name.equals("/word/document.xml")) doc = xml.getBytes(StandardCharsets.UTF_8);
            else if (name.equals("/word/styles.xml")) styles = xml.getBytes(StandardCharsets.UTF_8);
        }
        if (doc == null) throw new IOException("No Word document found in this XML file");
        return new DocxReader().readParts(doc, styles);
    }

    private static String nodeToString(Node n) throws IOException {
        try {
            javax.xml.transform.Transformer t = javax.xml.transform.TransformerFactory.newInstance().newTransformer();
            t.setOutputProperty(javax.xml.transform.OutputKeys.OMIT_XML_DECLARATION, "no");
            java.io.StringWriter w = new java.io.StringWriter();
            t.transform(new javax.xml.transform.dom.DOMSource(n), new javax.xml.transform.stream.StreamResult(w));
            return w.toString();
        } catch (Exception e) {
            throw new IOException(e.getMessage());
        }
    }

    private static void walk(Node n, DocBuilder out) {
        for (Node c = n.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c.getNodeType() != Node.ELEMENT_NODE) continue;
            String nm = c.getNodeName();
            if (nm.equals("w:p")) {
                Element pe = (Element) c;
                NodeList im = pe.getElementsByTagName("v:imagedata");
                DocModel.Image img = null;
                if (im.getLength() > 0 && BIN != null) {
                    byte[] raw = BIN.get(((Element) im.item(0)).getAttribute("src"));
                    int wp = 0, hp = 0;
                    NodeList sh = pe.getElementsByTagName("v:shape");
                    if (sh.getLength() > 0) {
                        String st = ((Element) sh.item(0)).getAttribute("style");
                        wp = styleLen(st, "width");
                        hp = styleLen(st, "height");
                    }
                    if (raw != null) img = ImageInfo.toImage(raw, wp, wp > 0 ? hp : 0);
                }
                if (img != null) {
                    out.para(DocModel.LEFT).image = img;
                    out.closePara();
                } else paragraph(pe, out);
            } else if (nm.equals("w:tbl")) {
                int id = out.m.paras.size() + 1;
                for (Node tr = c.getFirstChild(); tr != null; tr = tr.getNextSibling()) {
                    if (tr.getNodeType() == Node.ELEMENT_NODE && tr.getNodeName().equals("w:tr")) row((Element) tr, out, id);
                }
            } else if (nm.equals("w:tr")) row((Element) c, out, 0);
            else if (false) {
                out.para(DocModel.LEFT);
                boolean first = true;
                for (Node tc = c.getFirstChild(); tc != null; tc = tc.getNextSibling()) {
                    if (tc.getNodeType() != Node.ELEMENT_NODE || !tc.getNodeName().equals("w:tc")) continue;
                    if (!first) out.text("\t", null);
                    first = false;
                    StringBuilder sb = new StringBuilder();
                    for (Node pp = tc.getFirstChild(); pp != null; pp = pp.getNextSibling()) {
                        if (pp.getNodeType() == Node.ELEMENT_NODE && pp.getNodeName().equals("w:p")) {
                            if (sb.length() > 0) sb.append(' ');
                            sb.append(pp.getTextContent());
                        }
                    }
                    out.text(sb.toString(), null);
                }
                out.closePara();
            } else walk(c, out); // sections, sub-sections, tables, content controls
        }
    }

    private static int styleLen(String st, String key) {
        int q = st.indexOf(key + ":");
        if (q < 0) return 0;
        int e = q + key.length() + 1, k = e;
        while (k < st.length() && (Character.isDigit(st.charAt(k)) || st.charAt(k) == '.')) k++;
        try {
            return Math.round(Float.parseFloat(st.substring(e, k)));
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private static void row(Element tr, DocBuilder out, int id) {
        DocModel.Para rp = out.para(DocModel.LEFT);
        rp.tableId = id;
        boolean first = true;
        for (Node tc = tr.getFirstChild(); tc != null; tc = tc.getNextSibling()) {
            if (tc.getNodeType() != Node.ELEMENT_NODE || !tc.getNodeName().equals("w:tc")) continue;
            if (!first) out.text("\t", null);
            first = false;
            StringBuilder sb = new StringBuilder();
            for (Node pp = tc.getFirstChild(); pp != null; pp = pp.getNextSibling()) {
                if (pp.getNodeType() == Node.ELEMENT_NODE && pp.getNodeName().equals("w:p")) {
                    if (sb.length() > 0) sb.append(' ');
                    sb.append(pp.getTextContent().replace('\t', ' '));
                }
            }
            out.text(sb.toString(), null);
        }
        out.closePara();
    }

    private static void paragraph(Element p, DocBuilder out) {
        int align = DocModel.LEFT;
        boolean bullet = false;
        Element ppr = child(p, "w:pPr");
        if (ppr != null) {
            Element jc = child(ppr, "w:jc");
            if (jc != null) {
                String v = jc.getAttribute("w:val");
                if (v.equals("center")) align = DocModel.CENTER;
                else if (v.equals("right")) align = DocModel.RIGHT;
                else if (v.equals("both")) align = DocModel.JUSTIFY;
            }
            if (child(ppr, "w:listPr") != null || child(ppr, "w:numPr") != null) bullet = true;
        }
        out.para(align);
        if (bullet) out.text("\u2022 ", null);
        NodeList runs = p.getElementsByTagName("w:r");
        for (int i = 0; i < runs.getLength(); i++) {
            Element r = (Element) runs.item(i);
            DocModel.Run st = new DocModel.Run();
            if (r.getParentNode() != null && r.getParentNode().getNodeName().equals("w:hlink")) {
                String dest = ((Element) r.getParentNode()).getAttribute("w:dest");
                if (!dest.isEmpty()) st.link = dest;
            }
            Element rpr = child(r, "w:rPr");
            if (rpr != null) {
                st.bold = on(child(rpr, "w:b"));
                st.strike = on(child(rpr, "w:strike"));
                Element va = child(rpr, "w:vertAlign");
                if (va != null) st.script = "superscript".equals(va.getAttribute("w:val")) ? 1 : "subscript".equals(va.getAttribute("w:val")) ? -1 : 0;
                st.italic = on(child(rpr, "w:i"));
                Element u = child(rpr, "w:u");
                st.underline = u != null && !u.getAttribute("w:val").equals("none");
                Element sz = child(rpr, "w:sz");
                if (sz != null) try {
                    st.sizePt = Integer.parseInt(sz.getAttribute("w:val")) / 2;
                } catch (NumberFormatException ignored) {
                    // default size
                }
                Element col = child(rpr, "w:color");
                if (col != null) {
                    int c = Css.color("#" + col.getAttribute("w:val"));
                    if (c > 0) st.color = c;
                }
                Element hl = child(rpr, "w:highlight");
                if (hl != null) {
                    int c = Css.color(hl.getAttribute("w:val"));
                    if (c >= 0) st.highlight = c;
                }
                Element f = child(rpr, "w:rFonts");
                if (f != null) {
                    String face = f.getAttribute("w:ascii");
                    if (face.isEmpty()) face = f.getAttribute("w:h-ansi");
                    if (!face.isEmpty()) st.font = face;
                }
            }
            for (Node n = r.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n.getNodeType() != Node.ELEMENT_NODE) continue;
                String nm = n.getNodeName();
                if (nm.equals("w:t")) out.text(n.getTextContent(), st);
                else if (nm.equals("w:tab")) out.text("\t", st);
                else if (nm.equals("w:br")) {
                    if ("page".equals(((Element) n).getAttribute("w:type"))) {
                        if (out.cur != null && out.cur.runs.isEmpty()) out.cur.pageBreak = true;
                        else {
                            out.para(align).pageBreak = true;
                        }
                        out.para(align);
                    } else out.para(align);
                }
            }
        }
    }

    private static boolean on(Element e) {
        if (e == null) return false;
        String v = e.getAttribute("w:val").toLowerCase(Locale.ROOT);
        return !(v.equals("off") || v.equals("false") || v.equals("0"));
    }

    private static Element child(Element p, String name) {
        for (Node n = p.getFirstChild(); n != null; n = n.getNextSibling()) if (n.getNodeType() == Node.ELEMENT_NODE && n.getNodeName().equals(name)) return (Element) n;
        return null;
    }

    private static final String[] HL = {"FFFF00", "yellow", "00FF00", "green", "00FFFF", "cyan", "FF00FF", "magenta", "0000FF", "blue", "FF0000", "red"};

    public static byte[] write(DocModel m) {
        StringBuilder b = new StringBuilder();
        b.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<?mso-application progid=\"Word.Document\"?>\n");
        b.append("<w:wordDocument xmlns:w=\"http://schemas.microsoft.com/office/word/2003/wordml\" xmlns:wx=\"http://schemas.microsoft.com/office/word/2003/auxHint\" xmlns:v=\"urn:schemas-microsoft-com:vml\" xml:space=\"preserve\">");
        b.append("<w:body><wx:sect>");
        int imgNo = 0;
        StringBuilder bins = new StringBuilder();
        for (int pi = 0; pi < m.paras.size(); pi++) {
            DocModel.Para p = m.paras.get(pi);
            if (p.tableId > 0) {
                int end = pi;
                while (end + 1 < m.paras.size() && m.paras.get(end + 1).tableId == p.tableId) end++;
                b.append("<w:tbl><w:tblPr><w:tblBorders><w:top w:val=\"single\" w:sz=\"4\"/><w:left w:val=\"single\" w:sz=\"4\"/><w:bottom w:val=\"single\" w:sz=\"4\"/><w:right w:val=\"single\" w:sz=\"4\"/><w:insideH w:val=\"single\" w:sz=\"4\"/><w:insideV w:val=\"single\" w:sz=\"4\"/></w:tblBorders></w:tblPr>");
                for (int q = pi; q <= end; q++) {
                    DocModel.Para rp = m.paras.get(q);
                    b.append("<w:tr><w:tc><w:tcPr><w:tcW w:w=\"2000\" w:type=\"dxa\"/></w:tcPr><w:p>");
                    for (DocModel.Run r : rp.runs) {
                        String[] parts = r.text.split("\t", -1);
                        for (int k = 0; k < parts.length; k++) {
                            if (k > 0) b.append("</w:p></w:tc><w:tc><w:tcPr><w:tcW w:w=\"2000\" w:type=\"dxa\"/></w:tcPr><w:p>");
                            if (!parts[k].isEmpty()) {
                                b.append("<w:r>");
                                if (r.bold || r.italic) b.append("<w:rPr>").append(r.bold ? "<w:b/>" : "").append(r.italic ? "<w:i/>" : "").append("</w:rPr>");
                                b.append("<w:t>").append(HtmlIO.escape(parts[k])).append("</w:t></w:r>");
                            }
                        }
                    }
                    b.append("</w:p></w:tc></w:tr>");
                }
                b.append("</w:tbl>");
                pi = end;
                continue;
            }
            if (p.pageBreak) b.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>");
            if (p.image != null && p.image.data != null) {
                String nm = "wordml://" + String.format(Locale.ROOT, "%08d", ++imgNo) + "." + p.image.ext;
                bins.append("<w:binData w:name=\"").append(nm).append("\">").append(ImageInfo.b64(p.image.data)).append("</w:binData>");
                b.append("<w:p><w:r><w:pict><v:shape style=\"width:").append(p.image.wPt).append("pt;height:").append(p.image.hPt).append("pt\"><v:imagedata src=\"").append(nm).append("\"/></v:shape></w:pict></w:r></w:p>");
                continue;
            }
            b.append("<w:p>");
            if (p.align != DocModel.LEFT) {
                b.append("<w:pPr><w:jc w:val=\"").append(p.align == DocModel.CENTER ? "center" : p.align == DocModel.RIGHT ? "right" : "both").append("\"/></w:pPr>");
            }
            for (DocModel.Run r : p.runs) {
                if (r.text.isEmpty()) continue;
                boolean hl = r.link != null && !r.link.isEmpty();
                if (hl) b.append("<w:hlink w:dest=\"").append(HtmlIO.escape(r.link)).append("\">");
                b.append("<w:r>");
                StringBuilder rp = new StringBuilder();
                if (r.font != null && !r.font.isEmpty()) rp.append("<w:rFonts w:ascii=\"").append(HtmlIO.escape(r.font)).append("\" w:h-ansi=\"").append(HtmlIO.escape(r.font)).append("\"/>");
                if (r.bold) rp.append("<w:b/>");
                if (r.italic) rp.append("<w:i/>");
                if (r.underline) rp.append("<w:u w:val=\"single\"/>");
                if (r.strike) rp.append("<w:strike/>");
                if (r.script != 0) rp.append("<w:vertAlign w:val=\"").append(r.script > 0 ? "superscript" : "subscript").append("\"/>");
                if (r.color != 0) rp.append("<w:color w:val=\"").append(Css.hex(r.color)).append("\"/>");
                if (r.sizePt > 0) rp.append("<w:sz w:val=\"").append(r.sizePt * 2).append("\"/>");
                if (r.highlight != 0) {
                    String name = "yellow";
                    for (int i = 0; i < HL.length; i += 2) if (HL[i].equals(Css.hex(r.highlight))) name = HL[i + 1];
                    rp.append("<w:highlight w:val=\"").append(name).append("\"/>");
                }
                if (rp.length() > 0) b.append("<w:rPr>").append(rp).append("</w:rPr>");
                String[] parts = r.text.split("\t", -1);
                for (int i = 0; i < parts.length; i++) {
                    if (i > 0) b.append("<w:tab/>");
                    if (!parts[i].isEmpty()) b.append("<w:t>").append(HtmlIO.escape(parts[i])).append("</w:t>");
                }
                b.append("</w:r>");
                if (hl) b.append("</w:hlink>");
            }
            b.append("</w:p>");
        }
        b.append("</wx:sect></w:body>").append(bins).append("</w:wordDocument>");
        return b.toString().getBytes(StandardCharsets.UTF_8);
    }
}
