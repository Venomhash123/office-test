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
    private Map<String, byte[]> files = new HashMap<>();
    private final Map<String, String[]> relMap = new HashMap<>(); // id -> {target, "External"|""}
    private final Map<String, String> commentText = new HashMap<>();
    private final Map<String, String> noteText = new HashMap<>();
    private int tableCounter;
    private int imageBytes;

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

    private void readNotes(String part, String tag, String prefix) {
        byte[] x = files.get(part);
        if (x == null) return;
        try {
            NodeList nl = parse(x).getElementsByTagName(tag);
            for (int i = 0; i < nl.getLength(); i++) {
                Element e = (Element) nl.item(i);
                String type = e.getAttribute("w:type");
                if (!type.isEmpty() && !type.equals("normal")) continue;
                StringBuilder sb = new StringBuilder();
                NodeList ps = e.getElementsByTagName("w:p");
                for (int k = 0; k < ps.getLength(); k++) {
                    if (k > 0) sb.append('\n');
                    sb.append(ps.item(k).getTextContent());
                }
                String t = sb.toString();
                if (t.startsWith(" ")) t = t.substring(1);
                noteText.put(prefix + e.getAttribute("w:id"), t);
            }
        } catch (IOException ignored) {
            // notes are skipped
        }
    }

    private void readSources(DocModel model) {
        model.sources.clear();
        byte[] x = files.get("customXml/item1.xml");
        if (x == null) return;
        try {
            Document d = parse(x);
            NodeList ss = d.getElementsByTagName("b:Source");
            for (int i = 0; i < ss.getLength(); i++) {
                Element e = (Element) ss.item(i);
                DocModel.Source s = new DocModel.Source();
                s.tag = textOf(e, "Tag");
                s.type = textOf(e, "SourceType");
                if (s.type.isEmpty()) s.type = "Book";
                s.title = textOf(e, "Title");
                s.year = textOf(e, "Year");
                s.publisher = textOf(e, "Publisher");
                s.url = textOf(e, "URL");
                s.pages = textOf(e, "Pages");
                NodeList last = e.getElementsByTagName("b:Last");
                StringBuilder au = new StringBuilder();
                for (int k = 0; k < last.getLength(); k++) {
                    if (k > 0) au.append("; ");
                    au.append(last.item(k).getTextContent());
                }
                s.author = au.toString();
                if (!s.tag.isEmpty()) model.sources.add(s);
            }
            String st = d.getDocumentElement().getAttribute("StyleName");
            if (st.equals("APA") || st.equals("MLA") || st.equals("Chicago")) model.citeStyle = st;
        } catch (IOException | RuntimeException ignored) {
            // sources are skipped
        }
    }

    private static String textOf(Element parent, String local) {
        NodeList l = parent.getElementsByTagName("b:" + local);
        for (int i = 0; i < l.getLength(); i++) {
            if (l.item(i).getParentNode() == parent) return l.item(i).getTextContent();
        }
        return "";
    }

    private DocModel readDocument(byte[] docXml, Map<String, byte[]> filesIn, DocModel model) throws IOException {
        this.files = filesIn;
        relMap.clear();
        tableCounter = 0;
        imageBytes = 0;
        commentText.clear();
        noteText.clear();
        readNotes("word/footnotes.xml", "w:footnote", "f");
        readNotes("word/endnotes.xml", "w:endnote", "e");
        readSources(model);
        byte[] cmXml = files.get("word/comments.xml");
        if (cmXml != null) {
            try {
                NodeList cl = parse(cmXml).getElementsByTagName("w:comment");
                for (int i = 0; i < cl.getLength(); i++) {
                    Element ce = (Element) cl.item(i);
                    StringBuilder ct = new StringBuilder();
                    NodeList cps = ce.getElementsByTagName("w:p");
                    for (int k = 0; k < cps.getLength(); k++) {
                        if (k > 0) ct.append('\n');
                        ct.append(cps.item(k).getTextContent());
                    }
                    if (ct.length() > 0) commentText.put(ce.getAttribute("w:id"), ct.toString());
                }
            } catch (IOException ignored) {
                // comments are skipped
            }
        }
        byte[] relXml = files.get("word/_rels/document.xml.rels");
        if (relXml != null) {
            try {
                NodeList rl = parse(relXml).getElementsByTagName("Relationship");
                for (int i = 0; i < rl.getLength(); i++) {
                    Element e = (Element) rl.item(i);
                    relMap.put(e.getAttribute("Id"), new String[]{e.getAttribute("Target"), e.getAttribute("TargetMode")});
                }
            } catch (IOException ignored) {
                // links and pictures are skipped
            }
        }
        Document d = parse(docXml);
        NodeList bodies = d.getElementsByTagName("w:body");
        model.paras.clear();
        if (bodies.getLength() > 0) {
            boolean afterTable = false;
            for (Node n = bodies.item(0).getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n.getNodeType() != Node.ELEMENT_NODE) continue;
                String nm = n.getNodeName();
                if (nm.equals("w:p")) {
                    Element pe = (Element) n;
                    boolean empty = pe.getElementsByTagName("w:r").getLength() == 0;
                    if (!(afterTable && empty)) readParagraph(pe, model, null);
                    afterTable = false;
                } else if (nm.equals("w:tbl")) {
                    readTable((Element) n, model);
                    afterTable = true;
                }
            }
        }
        if (model.paras.isEmpty()) model.paras.add(new DocModel.Para());
        readPageSetup(d, model);
        readHeaderFooter(d, model);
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
            boolean media = name.startsWith("word/media/");
            boolean cm = name.equals("word/comments.xml") || name.equals("word/settings.xml") || name.equals("word/footnotes.xml")
                    || name.equals("word/endnotes.xml") || name.equals("customXml/item1.xml");
            if (e.isDirectory() || !(name.equals("word/document.xml") || name.equals("word/styles.xml")
                    || name.equals("word/vbaProject.bin") || name.equals("[Content_Types].xml") || name.equals("word/_rels/document.xml.rels")
                    || media || cm || (name.startsWith("word/header") && name.endsWith(".xml")) || (name.startsWith("word/footer") && name.endsWith(".xml")))) continue;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            long total = 0;
            while ((n = zip.read(buf)) != -1) {
                total += n;
                if (total > MAX_BYTES) throw new IOException("File too large to open");
                bos.write(buf, 0, n);
            }
            if (media && bos.size() > 12 * 1024 * 1024) continue;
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
            "Heading4", "Heading5", "Heading6", "Heading7", "Heading8", "Heading9", "Quote", "IntenseQuote", "ListParagraph", "NoSpacing",
            "TOC1", "TOC2", "TOC3", "Caption", "Bibliography", "TableofFigures", "Index1"));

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
        final int tableId = ++tableCounter;
        int[] widths = null;
        Element grid = child(tbl, "w:tblGrid");
        if (grid != null) {
            NodeList gc = grid.getElementsByTagName("w:gridCol");
            widths = new int[gc.getLength()];
            for (int i = 0; i < widths.length; i++) {
                try {
                    widths[i] = Math.max(20, Math.min(600, Integer.parseInt(((Element) gc.item(i)).getAttribute("w:w").trim()) / 20));
                } catch (NumberFormatException e) {
                    widths[i] = 90;
                }
            }
        }
        for (Node n = tbl.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() != Node.ELEMENT_NODE || !n.getNodeName().equals("w:tr")) continue;
            DocModel.Para row = new DocModel.Para();
            row.tableId = tableId;
            row.colWidths = widths;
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
                    if (cp.pageBreak) continue;
                    for (DocModel.Run cr : cp.runs) {
                        if (cr.text.indexOf('\t') >= 0) cr.text = cr.text.replace('\t', ' ');
                        row.runs.add(cr);
                    }
                }
            }
            model.paras.add(row);
        }
    }

    /** state: {bookmark name, comment id, bookmark id, change kind, change author}; records the state in force at every w:r. */
    private void collectMarks(Node n, String[] st, java.util.IdentityHashMap<Element, String[]> out) {
        for (Node c = n.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c.getNodeType() != Node.ELEMENT_NODE) continue;
            Element e = (Element) c;
            String nm = e.getNodeName();
            if (nm.equals("w:bookmarkStart")) {
                String name = e.getAttribute("w:name");
                if (!name.isEmpty() && !name.startsWith("_")) {
                    st[0] = name;
                    st[2] = e.getAttribute("w:id");
                }
            } else if (nm.equals("w:bookmarkEnd")) {
                if (e.getAttribute("w:id").equals(st[2])) st[0] = null;
            } else if (nm.equals("w:commentRangeStart")) {
                st[1] = e.getAttribute("w:id");
            } else if (nm.equals("w:commentRangeEnd")) {
                if (e.getAttribute("w:id").equals(st[1])) st[1] = null;
            } else if (nm.equals("w:r")) {
                if (st[0] != null || st[1] != null || st[3] != null) out.put(e, new String[]{st[0], st[1], st[3], st[4]});
            } else if (nm.equals("w:ins") || nm.equals("w:del") || nm.equals("w:moveTo") || nm.equals("w:moveFrom")) {
                String kind = st[3], by = st[4];
                st[3] = nm.equals("w:del") || nm.equals("w:moveFrom") ? "2" : "1";
                st[4] = e.getAttribute("w:author");
                collectMarks(e, st, out);
                st[3] = kind;
                st[4] = by;
            } else {
                collectMarks(e, st, out);
            }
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
                para.rightPt = Math.max(0, Math.min(500, twips(ind, "w:right", twips(ind, "w:end", 0))));
                int fl = twips(ind, "w:firstLine", 0), hg = twips(ind, "w:hanging", 0);
                para.firstPt = Math.max(-300, Math.min(300, hg > 0 ? -hg : fl));
                String l = ind.getAttribute("w:left").isEmpty() ? ind.getAttribute("w:start") : ind.getAttribute("w:left");
                try {
                    if (!l.isEmpty()) para.indentPt = Math.max(0, Math.min(500, Integer.parseInt(l.trim()) / 20));
                } catch (NumberFormatException ignored) {
                    // keep 0
                }
            }
            Element spc = child(ppr, "w:spacing");
            if (spc != null) {
                para.beforePt = twips(spc, "w:before", -1);
                para.afterPt = twips(spc, "w:after", -1);
                if (para.beforePt < 0) para.beforePt = -1;
                if (para.afterPt < 0) para.afterPt = -1;
            }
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
            Element tabs = child(ppr, "w:tabs");
            if (tabs != null) {
                NodeList tl = tabs.getElementsByTagName("w:tab");
                for (int ti = 0; ti < tl.getLength(); ti++) {
                    Element te = (Element) tl.item(ti);
                    if (te.getAttribute("w:val").equals("right") && !te.getAttribute("w:leader").isEmpty() && !te.getAttribute("w:leader").equals("none")) para.tocTab = true;
                }
            }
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

        java.util.IdentityHashMap<Element, String[]> marks = new java.util.IdentityHashMap<>();
        collectMarks(p, new String[]{null, null, null, null, null}, marks);
        NodeList runs = p.getElementsByTagName("w:r");
        for (int i = 0; i < runs.getLength(); i++) {
            Element r = (Element) runs.item(i);
            DocModel.Run base = new DocModel.Run();
            String[] mk = marks.get(r);
            if (mk != null) {
                base.bookmark = mk[0];
                if (mk[1] != null) base.comment = commentText.get(mk[1]);
                if (mk[2] != null) {
                    base.rev = mk[2].equals("2") ? 2 : 1;
                    base.revBy = mk[3];
                }
            }
            Node par = r.getParentNode();
            if (par != null && par.getNodeName().equals("w:hyperlink")) {
                Element h = (Element) par;
                String rid = h.getAttribute("r:id");
                if (!rid.isEmpty() && relMap.containsKey(rid)) base.link = relMap.get(rid)[0];
                else if (!h.getAttribute("w:anchor").isEmpty()) base.link = "#" + h.getAttribute("w:anchor");
            }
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
                if (nm.equals("w:t") || nm.equals("w:delText")) {
                    text = n.getTextContent();
                } else if (nm.equals("w:tab")) {
                    text = "\t";
                } else if (nm.equals("w:footnoteReference") || nm.equals("w:endnoteReference")) {
                    boolean fn = nm.equals("w:footnoteReference");
                    String body = noteText.get((fn ? "f" : "e") + ((Element) n).getAttribute("w:id"));
                    DocModel.Run fr = base.copyStyle();
                    fr.text = "1";
                    fr.script = 1;
                    fr.foot = body == null ? "" : body;
                    fr.footKind = fn ? 1 : 2;
                    current.runs.add(fr);
                    continue;
                } else if (nm.equals("w:drawing")) {
                    DocModel.Image im = readImage((Element) n);
                    if (im != null) {
                        if (!current.runs.isEmpty() || current != para || true) {
                            DocModel.Para ip = new DocModel.Para();
                            ip.align = current.align;
                            ip.image = im;
                            if (current.runs.isEmpty() && current.image == null && current.tableId == 0 && !current.pageBreak) {
                                model.paras.remove(model.paras.size() - 1);
                                if (current == para) para = ip;
                            }
                            model.paras.add(ip);
                            DocModel.Para next = new DocModel.Para();
                            next.align = ip.align;
                            model.paras.add(next);
                            current = next;
                        }
                    }
                    continue;
                } else if (nm.equals("w:br") || nm.equals("w:cr")) {
                    if ("page".equals(((Element) n).getAttribute("w:type"))) {
                        DocModel.Para pb = new DocModel.Para();
                        pb.pageBreak = true;
                        if (current.runs.isEmpty() && current.image == null && current.tableId == 0 && !current.pageBreak
                                && model.paras.get(model.paras.size() - 1) == current) {
                            model.paras.remove(model.paras.size() - 1);
                            if (current == para) para = pb;
                        }
                        DocModel.Para next = new DocModel.Para();
                        next.align = current.align;
                        model.paras.add(pb);
                        model.paras.add(next);
                        current = next;
                        continue;
                    }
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
        if (current != para && current.runs.isEmpty() && current.image == null && !current.pageBreak
                && model.paras.get(model.paras.size() - 1) == current) {
            model.paras.remove(model.paras.size() - 1); // the empty paragraph left over after a picture or page break
            current = para;
        }
        Element markProps = ppr == null ? null : child(ppr, "w:rPr");
        if (markProps != null) {
            Element mark = child(markProps, "w:ins");
            int kind = 1;
            if (mark == null) {
                mark = child(markProps, "w:del");
                kind = 2;
            }
            if (mark != null) {
                current.markRev = kind;
                current.markBy = mark.getAttribute("w:author");
            }
        }
        mergeRuns(current);
        if (current != para) mergeRuns(para);
    }

    private DocModel.Image readImage(Element drawing) {
        NodeList blips = drawing.getElementsByTagName("a:blip");
        if (blips.getLength() == 0) return null;
        String rid = ((Element) blips.item(0)).getAttribute("r:embed");
        String[] rel = relMap.get(rid);
        if (rel == null || rel[0].isEmpty()) return null;
        String target = rel[0];
        String path = target.startsWith("/") ? target.substring(1) : "word/" + target;
        while (path.contains("/../")) {
            int k = path.indexOf("/../");
            int prev = path.lastIndexOf('/', k - 1);
            path = (prev < 0 ? "" : path.substring(0, prev)) + path.substring(k + 3);
        }
        byte[] data = files.get(path);
        if (data == null) return null;
        imageBytes += data.length;
        if (imageBytes > 60 * 1024 * 1024) return null;
        DocModel.Image im = new DocModel.Image();
        im.data = data;
        String low = path.toLowerCase(java.util.Locale.ROOT);
        im.ext = low.endsWith(".jpg") || low.endsWith(".jpeg") ? "jpg" : low.endsWith(".gif") ? "gif" : low.endsWith(".png") ? "png" : "";
        if (im.ext.isEmpty()) return null; // emf, wmf, svg ... cannot be shown
        NodeList ext = drawing.getElementsByTagName("wp:extent");
        try {
            if (ext.getLength() > 0) {
                im.wPt = (int) (Long.parseLong(((Element) ext.item(0)).getAttribute("cx").trim()) / 12700L);
                im.hPt = (int) (Long.parseLong(((Element) ext.item(0)).getAttribute("cy").trim()) / 12700L);
            }
        } catch (NumberFormatException ignored) {
            // size from the picture itself below
        }
        if (im.wPt <= 0 || im.hPt <= 0) {
            im.wPt = 200;
            im.hPt = 150;
        }
        if (drawing.getElementsByTagName("wp:anchor").getLength() > 0 && drawing.getElementsByTagName("wp:wrapSquare").getLength() > 0) {
            NodeList al = drawing.getElementsByTagName("wp:align");
            String side = al.getLength() > 0 ? al.item(0).getTextContent().trim() : "left";
            im.floatSide = side.equals("right") ? 2 : 1;
        }
        return im;
    }

    private static int twips(Element e, String attr, int defPt) {
        String v = e == null ? "" : e.getAttribute(attr);
        if (v.isEmpty()) return defPt;
        try {
            return Math.round(Integer.parseInt(v.trim()) / 20f);
        } catch (NumberFormatException ex) {
            return defPt;
        }
    }

    private static int parseRgb(String v, int def) {
        if (v == null || v.length() != 6) return def;
        try {
            int c = Integer.parseInt(v, 16);
            return c;
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private void readLanguage(DocModel model) {
        byte[] st = files.get("word/styles.xml");
        if (st == null) return;
        try {
            NodeList dl = parse(st).getElementsByTagName("w:rPrDefault");
            if (dl.getLength() == 0) return;
            Element rpr = child((Element) dl.item(0), "w:rPr");
            if (rpr == null) return;
            if (child(rpr, "w:noProof") != null) model.lang = "none";
            else if (child(rpr, "w:lang") != null && !child(rpr, "w:lang").getAttribute("w:val").isEmpty())
                model.lang = child(rpr, "w:lang").getAttribute("w:val");
        } catch (IOException ignored) {
            // default language
        }
    }

    private void readProtection(Document d, DocModel model) {
        NodeList nl = d.getElementsByTagName("w:documentProtection");
        if (nl.getLength() == 0) return;
        Element e = (Element) nl.item(0);
        String on = e.getAttribute("w:enforcement"), mode = e.getAttribute("w:edit");
        if (!(on.equals("1") || on.equals("true") || on.equals("on"))) return;
        if (!mode.equals("readOnly") && !mode.equals("comments") && !mode.equals("trackedChanges") && !mode.equals("forms")) return;
        model.protectEdit = mode;
        String hash = e.getAttribute("w:hash"), salt = e.getAttribute("w:salt"), spin = e.getAttribute("w:cryptSpinCount");
        int sid = 4;
        try {
            if (!e.getAttribute("w:cryptAlgorithmSid").isEmpty()) sid = Integer.parseInt(e.getAttribute("w:cryptAlgorithmSid"));
            if (hash.isEmpty()) {
                hash = e.getAttribute("w:hashValue");
                salt = e.getAttribute("w:saltValue");
                spin = e.getAttribute("w:spinCount");
                String a = e.getAttribute("w:algorithmName");
                sid = a.endsWith("512") ? 14 : a.endsWith("384") ? 13 : a.endsWith("256") ? 12 : 4;
            }
            if (!hash.isEmpty()) {
                model.protectHash = hash;
                model.protectSalt = salt;
                model.protectSid = sid;
                model.protectSpin = spin.isEmpty() ? 0 : Math.max(0, Math.min(1_000_000, Integer.parseInt(spin)));
            }
        } catch (NumberFormatException ignored) {
            model.protectHash = hash.isEmpty() ? null : hash;
        }
    }

    private void readPageSetup(Document d, DocModel model) {
        readLanguage(model);
        byte[] set = files.get("word/settings.xml");
        if (set != null) {
            try {
                Document sd = parse(set);
                model.hyphenate = sd.getElementsByTagName("w:autoHyphenation").getLength() > 0;
                model.trackRevisions = sd.getElementsByTagName("w:trackRevisions").getLength() > 0;
                readProtection(sd, model);
            } catch (IOException ignored) {
                // default
            }
        }
        NodeList bgs = d.getElementsByTagName("w:background");
        if (bgs.getLength() > 0) model.pageColor = parseRgb(((Element) bgs.item(0)).getAttribute("w:color"), 0);
        NodeList sects = d.getElementsByTagName("w:sectPr");
        if (sects.getLength() == 0) return;
        Element sect = (Element) sects.item(sects.getLength() - 1);
        Element sz = child(sect, "w:pgSz");
        if (sz != null) {
            int w = twips(sz, "w:w", 595), h = twips(sz, "w:h", 842);
            if (w >= 100 && h >= 100 && w <= 2000 && h <= 2000) {
                model.pageW = w;
                model.pageH = h;
            }
        }
        Element mar = child(sect, "w:pgMar");
        if (mar != null) {
            model.marginTop = Math.max(0, Math.min(300, twips(mar, "w:top", 72)));
            model.marginBottom = Math.max(0, Math.min(300, twips(mar, "w:bottom", 72)));
            model.marginLeft = Math.max(0, Math.min(300, twips(mar, "w:left", 72)));
            model.marginRight = Math.max(0, Math.min(300, twips(mar, "w:right", 72)));
        }
        Element cols = child(sect, "w:cols");
        if (cols != null && !cols.getAttribute("w:num").isEmpty()) {
            try {
                model.columns = Math.max(1, Math.min(4, Integer.parseInt(cols.getAttribute("w:num").trim())));
            } catch (NumberFormatException ignored) {
                // one column
            }
        }
        model.lineNumbers = child(sect, "w:lnNumType") != null;
        Element pb = child(sect, "w:pgBorders");
        if (pb != null) {
            Element top = child(pb, "w:top");
            if (top != null) {
                String v = top.getAttribute("w:val");
                model.pageBorder = v.equals("double") ? 2 : v.equals("thick") || top.getAttribute("w:sz").equals("18") ? 3 : v.equals("dashed") ? 4 : v.equals("dotted") ? 5 : v.equals("none") || v.equals("nil") ? 0 : 1;
                model.borderColor = parseRgb(top.getAttribute("w:color"), 0);
            }
        }
    }

    /** Header/footer text of the last section plus a page-number field, if there is one. */
    private void readHeaderFooter(Document d, DocModel model) {
        NodeList sects = d.getElementsByTagName("w:sectPr");
        if (sects.getLength() == 0) return;
        Element sect = (Element) sects.item(sects.getLength() - 1);
        for (String kind : new String[]{"header", "footer"}) {
            NodeList refs = sect.getElementsByTagName("w:" + kind + "Reference");
            String rid = null;
            for (int i = 0; i < refs.getLength(); i++) {
                Element e = (Element) refs.item(i);
                if (e.getAttribute("w:type").equals("default") || rid == null) rid = e.getAttribute("r:id");
            }
            String[] rel = rid == null ? null : relMap.get(rid);
            if (rel == null) continue;
            byte[] xml = files.get("word/" + rel[0]);
            if (xml == null) continue;
            try {
                Document hd = parse(xml);
                if (kind.equals("header")) {
                    NodeList tp = hd.getElementsByTagName("v:textpath");
                    for (int i = 0; i < tp.getLength() && model.watermark == null; i++) {
                        String str = ((Element) tp.item(i)).getAttribute("string");
                        if (!str.isEmpty()) model.watermark = str;
                    }
                }
                NodeList ps = hd.getElementsByTagName("w:p");
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < ps.getLength(); i++) {
                    Element p = (Element) ps.item(i);
                    boolean page = false;
                    String fld = p.getTextContent();
                    NodeList instr = p.getElementsByTagName("w:instrText");
                    for (int k = 0; k < instr.getLength(); k++) if (instr.item(k).getTextContent().contains("PAGE")) page = true;
                    NodeList simple = p.getElementsByTagName("w:fldSimple");
                    for (int k = 0; k < simple.getLength(); k++) if (((Element) simple.item(k)).getAttribute("w:instr").contains("PAGE")) page = true;
                    if (page) {
                        String jc = "";
                        Element ppr = child(p, "w:pPr");
                        if (ppr != null && child(ppr, "w:jc") != null) jc = child(ppr, "w:jc").getAttribute("w:val");
                        if (kind.equals("header")) model.pageNumber = 3;
                        else model.pageNumber = jc.equals("right") || jc.equals("end") ? 2 : jc.equals("center") ? 1 : 4;
                        continue;
                    }
                    String line = textOf(p);
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(line);
                }
                String t = sb.toString().trim();
                if (!t.isEmpty()) {
                    if (kind.equals("header")) model.header = t;
                    else model.footer = t;
                }
            } catch (IOException ignored) {
                // header/footer skipped
            }
        }
    }

    private static String textOf(Element p) {
        StringBuilder sb = new StringBuilder();
        NodeList ts = p.getElementsByTagName("*");
        for (int i = 0; i < ts.getLength(); i++) {
            Node n = ts.item(i);
            if (n.getNodeName().equals("w:t")) sb.append(n.getTextContent());
            else if (n.getNodeName().equals("w:tab")) sb.append('\t');
        }
        return sb.toString();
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
