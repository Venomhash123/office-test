package com.officelite.app.core;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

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
        NodeList bodies = d.getElementsByTagName("w:body");
        if (bodies.getLength() > 0) walk(bodies.item(0), out);
        return out.done();
    }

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
            if (nm.equals("w:p")) paragraph((Element) c, out);
            else if (nm.equals("w:tr")) {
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
            Element rpr = child(r, "w:rPr");
            if (rpr != null) {
                st.bold = on(child(rpr, "w:b"));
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
                else if (nm.equals("w:br") && !"page".equals(((Element) n).getAttribute("w:type"))) out.para(align);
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
        b.append("<w:wordDocument xmlns:w=\"http://schemas.microsoft.com/office/word/2003/wordml\" xmlns:wx=\"http://schemas.microsoft.com/office/word/2003/auxHint\" xml:space=\"preserve\">");
        b.append("<w:body><wx:sect>");
        for (DocModel.Para p : m.paras) {
            b.append("<w:p>");
            if (p.align != DocModel.LEFT) {
                b.append("<w:pPr><w:jc w:val=\"").append(p.align == DocModel.CENTER ? "center" : p.align == DocModel.RIGHT ? "right" : "both").append("\"/></w:pPr>");
            }
            for (DocModel.Run r : p.runs) {
                if (r.text.isEmpty()) continue;
                b.append("<w:r>");
                StringBuilder rp = new StringBuilder();
                if (r.font != null && !r.font.isEmpty()) rp.append("<w:rFonts w:ascii=\"").append(HtmlIO.escape(r.font)).append("\" w:h-ansi=\"").append(HtmlIO.escape(r.font)).append("\"/>");
                if (r.bold) rp.append("<w:b/>");
                if (r.italic) rp.append("<w:i/>");
                if (r.underline) rp.append("<w:u w:val=\"single\"/>");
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
            }
            b.append("</w:p>");
        }
        b.append("</wx:sect></w:body></w:wordDocument>");
        return b.toString().getBytes(StandardCharsets.UTF_8);
    }
}
