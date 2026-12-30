package com.officelite.app.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Reads text, bold/italic/underline, size, colour and alignment from a .docx.
 * Tables become tab-separated lines, list items get a bullet, headings come out
 * bold and larger. Images, headers/footers and complex layout are not imported.
 */
public class DocxReader {

    private static final long MAX_BYTES = 80L * 1024 * 1024;

    private static final class Style {
        Boolean bold, italic, underline, strike;
        int ul;
        int script;
        int size, color, highlight;
        String font;
        boolean bullet;
        String basedOn;
    }

    private final Map<String, Style> styles = new HashMap<>();
    private int defaultSize = 0;

    public DocModel read(InputStream in) throws IOException {
        Map<String, byte[]> files = unzip(in);
        byte[] docXml = files.get("word/document.xml");
        if (docXml == null) throw new IOException("Not a valid Word file (word/document.xml missing)");
        if (files.containsKey("word/styles.xml")) parseStyles(parse(files.get("word/styles.xml")));

        return readDocument(docXml, files, model0(files));
    }

    /** Package type (docx, docm, dotx, dotm) of the zip bytes. */
    public String readVariant(byte[] zipBytes) throws IOException {
        return variantOf(unzip(new java.io.ByteArrayInputStream(zipBytes)).get("[Content_Types].xml"));
    }

    private DocModel model0(Map<String, byte[]> files) {
        DocModel m = new DocModel();
        m.variant = variantOf(files.get("[Content_Types].xml"));
        m.vba = files.get("word/vbaProject.bin");
        return m;
    }

    /** Reads a document.xml (and optionally styles.xml) that does not come from a zip package. */
    public DocModel readParts(byte[] docXml, byte[] stylesXml) throws IOException {
        if (stylesXml != null) parseStyles(parse(stylesXml));
        return readDocument(docXml, new HashMap<String, byte[]>(), new DocModel());
    }

    private DocModel readDocument(byte[] docXml, Map<String, byte[]> files, DocModel model) throws IOException {
        Document d = parse(docXml);
        NodeList bodies = d.getElementsByTagName("w:body");
        model.paras.clear();
        if (bodies.getLength() > 0) {
            for (Node n = bodies.item(0).getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n.getNodeType() != Node.ELEMENT_NODE) continue;
                String nm = n.getNodeName();
                if (nm.equals("w:p")) {
                    readParagraph((Element) n, model, null);
                } else if (nm.equals("w:tbl")) {
                    readTable((Element) n, model);
                }
            }
        }
        if (model.paras.isEmpty()) model.paras.add(new DocModel.Para());
        return model;
    }

    /** docx / docm / dotx / dotm from the content type of the main document part. */
    static String variantOf(byte[] contentTypes) {
        if (contentTypes == null) return "docx";
        String t = new String(contentTypes, java.nio.charset.StandardCharsets.UTF_8);
        if (t.contains("document.macroEnabled.main")) return "docm";
        if (t.contains("template.macroEnabledTemplate") || t.contains("macroEnabledTemplate.main")) return "dotm";
        if (t.contains("wordprocessingml.template.main")) return "dotx";
        return "docx";
    }

    // ---- package / xml ----

    private Map<String, byte[]> unzip(InputStream in) throws IOException {
        Map<String, byte[]> out = new HashMap<>();
        ZipInputStream zip = new ZipInputStream(in);
        ZipEntry e;
        while ((e = zip.getNextEntry()) != null) {
            String name = e.getName();
            if (e.isDirectory() || !(name.equals("word/document.xml") || name.equals("word/styles.xml")
                    || name.equals("word/vbaProject.bin") || name.equals("[Content_Types].xml"))) continue;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            long total = 0;
            while ((n = zip.read(buf)) != -1) {
                total += n;
                if (total > MAX_BYTES) throw new IOException("File too large to open");
                bos.write(buf, 0, n);
            }
            out.put(name, bos.toByteArray());
        }
        return out;
    }

    private Document parse(byte[] xml) throws IOException {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(false);
            try {
                f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            } catch (Exception ignored) {
                // unsupported on some parsers
            }
            DocumentBuilder b = f.newDocumentBuilder();
            return b.parse(new ByteArrayInputStream(xml));
        } catch (Exception e) {
            throw new IOException("Malformed XML in .docx: " + e.getMessage(), e);
        }
    }

    // ---- styles ----

    private void parseStyles(Document d) {
        NodeList dd = d.getElementsByTagName("w:docDefaults");
        if (dd.getLength() > 0) {
            Element rpr = firstDescendant((Element) dd.item(0), "w:rPr");
            if (rpr != null) {
                Element sz = child(rpr, "w:sz");
                if (sz != null) defaultSize = halfPoints(sz.getAttribute("w:val"));
            }
        }
        NodeList list = d.getElementsByTagName("w:style");
        for (int i = 0; i < list.getLength(); i++) {
            Element s = (Element) list.item(i);
            String id = s.getAttribute("w:styleId");
            if (id.isEmpty()) continue;
            Style st = new Style();
            Element based = child(s, "w:basedOn");
            if (based != null) st.basedOn = based.getAttribute("w:val");
            Element rpr = child(s, "w:rPr");
            if (rpr != null) applyRunProps(rpr, st);
            Element spp = child(s, "w:pPr");
            if (spp != null && child(spp, "w:numPr") != null) st.bullet = true;
            styles.put(id, st);
        }
    }

    private void applyRunProps(Element rpr, Style st) {
        Element b = child(rpr, "w:b");
        if (b != null) st.bold = on(b);
        Element i = child(rpr, "w:i");
        if (i != null) st.italic = on(i);
        Element u = child(rpr, "w:u");
        if (u != null) {
            st.underline = !u.getAttribute("w:val").equals("none");
            st.ul = ulKind(u.getAttribute("w:val"));
        }
        Element stk = child(rpr, "w:strike");
        if (stk != null) st.strike = on(stk);
        Element va = child(rpr, "w:vertAlign");
        if (va != null) st.script = va.getAttribute("w:val").equals("superscript") ? 1 : va.getAttribute("w:val").equals("subscript") ? -1 : 0;
        Element sz = child(rpr, "w:sz");
        if (sz != null) st.size = halfPoints(sz.getAttribute("w:val"));
        Element col = child(rpr, "w:color");
        if (col != null) st.color = parseColor(col.getAttribute("w:val"));
        Element fonts = child(rpr, "w:rFonts");
        if (fonts != null && !fonts.getAttribute("w:ascii").isEmpty()) st.font = fonts.getAttribute("w:ascii");
        Element shd = child(rpr, "w:shd");
        if (shd != null && !shd.getAttribute("w:fill").isEmpty() && !shd.getAttribute("w:fill").equals("auto")) {
            st.highlight = parseColor(shd.getAttribute("w:fill"));
        }
        Element hl = child(rpr, "w:highlight");
        if (hl != null) {
            int hc = namedHighlight(hl.getAttribute("w:val"));
            if (hc != 0) st.highlight = hc;
        }
    }

    static final java.util.Set<String> KNOWN_STYLES = new java.util.HashSet<>(java.util.Arrays.asList("Title", "Subtitle", "Heading1", "Heading2", "Heading3",
            "Heading4", "Heading5", "Heading6", "Heading7", "Heading8", "Heading9", "Quote", "IntenseQuote", "ListParagraph", "NoSpacing"));

    private static int ulKind(String v) {
        switch (v) {
            case "double": return 1;
            case "dotted": case "dottedHeavy": return 2;
            case "dash": case "dashed": case "dashLong": case "dotDash": case "dotDotDash": return 3;
            case "wave": case "wavyHeavy": case "wavyDouble": return 4;
            case "thick": return 5;
            default: return 0;
        }
    }

    private static int namedHighlight(String name) {
        switch (name) {
            case "yellow": return 0xFFFF00;
            case "green": return 0x00FF00;
            case "cyan": return 0x00FFFF;
            case "magenta": return 0xFF00FF;
            case "blue": return 0x0000FF;
            case "red": return 0xFF0000;
            case "lightGray": return 0xD3D3D3;
            default: return 0;
        }
    }

    private Style resolved(String id, int depth) {
        Style out = new Style();
        if (id == null || id.isEmpty() || depth > 6) return out;
        Style st = styles.get(id);
        if (st == null) return out;
        Style base = resolved(st.basedOn, depth + 1);
        out.bold = st.bold != null ? st.bold : base.bold;
        out.italic = st.italic != null ? st.italic : base.italic;
        out.underline = st.underline != null ? st.underline : base.underline;
        out.ul = st.ul != 0 ? st.ul : base.ul;
        out.strike = st.strike != null ? st.strike : base.strike;
        out.script = st.script != 0 ? st.script : base.script;
        out.size = st.size != 0 ? st.size : base.size;
        out.color = st.color != 0 ? st.color : base.color;
        out.font = st.font != null ? st.font : base.font;
        out.highlight = st.highlight != 0 ? st.highlight : base.highlight;
        out.bullet = st.bullet || base.bullet;
        return out;
    }

    // ---- content ----

    private void readTable(Element tbl, DocModel model) {
        for (Node n = tbl.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() != Node.ELEMENT_NODE || !n.getNodeName().equals("w:tr")) continue;
            DocModel.Para row = new DocModel.Para();
            boolean first = true;
            for (Node c = n.getFirstChild(); c != null; c = c.getNextSibling()) {
                if (c.getNodeType() != Node.ELEMENT_NODE || !c.getNodeName().equals("w:tc")) continue;
                if (!first) row.runs.add(new DocModel.Run("\t"));
                first = false;
                DocModel cellModel = new DocModel();
                cellModel.paras.clear();
                for (Node p = c.getFirstChild(); p != null; p = p.getNextSibling()) {
                    if (p.getNodeType() == Node.ELEMENT_NODE && p.getNodeName().equals("w:p")) {
                        readParagraph((Element) p, cellModel, null);
                    }
                }
                boolean firstPara = true;
                for (DocModel.Para cp : cellModel.paras) {
                    if (!firstPara) row.runs.add(new DocModel.Run(" "));
                    firstPara = false;
                    row.runs.addAll(cp.runs);
                }
            }
            model.paras.add(row);
        }
    }

    private void readParagraph(Element p, DocModel model, Object unused) {
        DocModel.Para para = new DocModel.Para();
        Style pstyle = new Style();
        boolean bullet = false;
        Element ppr = child(p, "w:pPr");
        if (ppr != null) {
            Element jc = child(ppr, "w:jc");
            if (jc != null) {
                String v = jc.getAttribute("w:val");
                if (v.equals("center")) para.align = DocModel.CENTER;
                else if (v.equals("right") || v.equals("end")) para.align = DocModel.RIGHT;
                else if (v.equals("both") || v.equals("distribute")) para.align = DocModel.JUSTIFY;
            }
            Element ind = child(ppr, "w:ind");
            if (ind != null) {
                String l = ind.getAttribute("w:left").isEmpty() ? ind.getAttribute("w:start") : ind.getAttribute("w:left");
                try {
                    if (!l.isEmpty()) para.indentPt = Math.max(0, Math.min(500, Integer.parseInt(l.trim()) / 20));
                } catch (NumberFormatException ignored) {
                    // keep 0
                }
            }
            Element spc = child(ppr, "w:spacing");
            if (spc != null && !spc.getAttribute("w:line").isEmpty() && (spc.getAttribute("w:lineRule").isEmpty() || spc.getAttribute("w:lineRule").equals("auto"))) {
                try {
                    para.spacingPct = Math.max(50, Math.min(400, Integer.parseInt(spc.getAttribute("w:line").trim()) * 100 / 240));
                } catch (NumberFormatException ignored) {
                    // keep default
                }
            }
            Element pshd = child(ppr, "w:shd");
            if (pshd != null && !pshd.getAttribute("w:fill").isEmpty() && !pshd.getAttribute("w:fill").equals("auto")) para.shade = parseColor(pshd.getAttribute("w:fill"));
            if (child(ppr, "w:pBdr") != null) para.border = true;
            Element ps = child(ppr, "w:pStyle");
            if (ps != null) {
                String id = ps.getAttribute("w:val");
                if (KNOWN_STYLES.contains(id)) para.style = id;
                pstyle = resolved(id, 0);
                applyHeadingFallback(id, pstyle);
                if (pstyle.bullet) bullet = true;
            }
            if (child(ppr, "w:numPr") != null) bullet = true;
        }
        if (bullet) {
            DocModel.Run b = new DocModel.Run("• ");
            para.runs.add(b);
        }
        model.paras.add(para);
        DocModel.Para current = para;

        NodeList runs = p.getElementsByTagName("w:r");
        for (int i = 0; i < runs.getLength(); i++) {
            Element r = (Element) runs.item(i);
            DocModel.Run base = new DocModel.Run();
            base.bold = Boolean.TRUE.equals(pstyle.bold);
            base.italic = Boolean.TRUE.equals(pstyle.italic);
            base.underline = Boolean.TRUE.equals(pstyle.underline);
            base.strike = Boolean.TRUE.equals(pstyle.strike);
            base.ulStyle = pstyle.ul;
            base.script = pstyle.script;
            base.sizePt = pstyle.size;
            base.color = pstyle.color;
            base.font = pstyle.font;
            base.highlight = pstyle.highlight;
            Element rpr = child(r, "w:rPr");
            if (rpr != null) {
                Style rs = new Style();
                Element rstyle = child(rpr, "w:rStyle");
                if (rstyle != null) rs = resolved(rstyle.getAttribute("w:val"), 0);
                applyRunProps(rpr, rs);
                if (rs.bold != null) base.bold = rs.bold;
                if (rs.italic != null) base.italic = rs.italic;
                if (rs.underline != null) base.underline = rs.underline;
                if (rs.strike != null) base.strike = rs.strike;
                if (rs.underline != null && rs.underline) base.ulStyle = rs.ul;
                if (rs.script != 0) base.script = rs.script;
                if (rs.size != 0) base.sizePt = rs.size;
                if (rs.color != 0) base.color = rs.color;
                if (rs.font != null) base.font = rs.font;
                if (rs.highlight != 0) base.highlight = rs.highlight;
            }
            for (Node n = r.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n.getNodeType() != Node.ELEMENT_NODE) continue;
                String nm = n.getNodeName();
                String text = null;
                if (nm.equals("w:t")) {
                    text = n.getTextContent();
                } else if (nm.equals("w:tab")) {
                    text = "\t";
                } else if (nm.equals("w:br") || nm.equals("w:cr")) {
                    if (!"page".equals(((Element) n).getAttribute("w:type"))) {
                        DocModel.Para next = new DocModel.Para();
                        next.align = current.align;
                        model.paras.add(next);
                        current = next;
                    }
                    continue;
                }
                if (text == null || text.isEmpty()) continue;
                DocModel.Run run = base.copyStyle();
                run.text = text;
                current.runs.add(run);
            }
        }
        mergeRuns(current);
        if (current != para) mergeRuns(para);
    }

    private void applyHeadingFallback(String id, Style st) {
        String lower = id.toLowerCase();
        int size = 0;
        if (lower.equals("title")) size = 26;
        else if (lower.startsWith("heading")) {
            switch (lower.substring(7)) {
                case "1": size = 18; break;
                case "2": size = 15; break;
                case "3": size = 13; break;
                default: size = 12;
            }
        } else {
            return;
        }
        if (st.bold == null) st.bold = true;
        if (st.size == 0) st.size = size;
    }

    private void mergeRuns(DocModel.Para p) {
        for (int i = p.runs.size() - 1; i > 0; i--) {
            DocModel.Run a = p.runs.get(i - 1), b = p.runs.get(i);
            if (a.sameStyle(b)) {
                a.text += b.text;
                p.runs.remove(i);
            }
        }
    }

    // ---- small helpers ----

    private boolean on(Element e) {
        String v = e.getAttribute("w:val");
        return !(v.equals("0") || v.equals("false") || v.equals("off"));
    }

    private int halfPoints(String v) {
        try {
            return Math.round(Integer.parseInt(v.trim()) / 2f);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private int parseColor(String v) {
        if (v == null || v.length() != 6) return 0;
        try {
            return Integer.parseInt(v, 16) & 0xFFFFFF;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private Element child(Element parent, String tag) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() == Node.ELEMENT_NODE && n.getNodeName().equals(tag)) return (Element) n;
        }
        return null;
    }

    private Element firstDescendant(Element parent, String tag) {
        NodeList l = parent.getElementsByTagName(tag);
        return l.getLength() == 0 ? null : (Element) l.item(0);
    }
}
