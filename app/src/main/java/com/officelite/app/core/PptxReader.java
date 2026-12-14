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
 * Reads the text of every slide in a .pptx: the title placeholder becomes the
 * slide title; all other text (placeholders, text boxes, tables) becomes the body.
 * Pictures, shapes and animations are not imported.
 */
public class PptxReader {

    private static final long MAX_BYTES = 80L * 1024 * 1024;

    public Deck read(InputStream in) throws IOException {
        Map<String, byte[]> files = unzip(in);
        byte[] pres = files.get("ppt/presentation.xml");
        if (pres == null) throw new IOException("Not a valid .pptx file (ppt/presentation.xml missing)");

        Map<String, String> rels = new HashMap<>();
        byte[] relXml = files.get("ppt/_rels/presentation.xml.rels");
        if (relXml != null) {
            NodeList rl = parse(relXml).getElementsByTagName("Relationship");
            for (int i = 0; i < rl.getLength(); i++) {
                Element e = (Element) rl.item(i);
                rels.put(e.getAttribute("Id"), e.getAttribute("Target"));
            }
        }

        Deck deck = new Deck(true);
        NodeList ids = parse(pres).getElementsByTagName("p:sldId");
        for (int i = 0; i < ids.getLength(); i++) {
            String target = rels.get(((Element) ids.item(i)).getAttribute("r:id"));
            if (target == null) continue;
            String path = target.startsWith("/") ? target.substring(1) : "ppt/" + target;
            byte[] data = files.get(path);
            if (data == null) continue;
            deck.slides.add(readSlide(parse(data)));
        }
        if (deck.slides.isEmpty()) deck.slides.add(new Deck.Slide());
        return deck;
    }

    private Deck.Slide readSlide(Document d) {
        Deck.Slide slide = new Deck.Slide();
        StringBuilder body = new StringBuilder();
        boolean haveTitle = false;

        NodeList bg = d.getElementsByTagName("p:bg");
        if (bg.getLength() > 0) {
            NodeList clr = ((Element) bg.item(0)).getElementsByTagName("a:srgbClr");
            if (clr.getLength() > 0) {
                try {
                    slide.bgColor = Integer.parseInt(((Element) clr.item(0)).getAttribute("val"), 16);
                    boolean dark = luminance(slide.bgColor) < 0.5;
                    slide.titleColor = dark ? 0xFFFFFF : 0x1F2937;
                    slide.bodyColor = dark ? 0xE5E7EB : 0x374151;
                } catch (NumberFormatException ignored) {
                    // keep defaults
                }
            }
        }

        NodeList shapes = d.getElementsByTagName("p:sp");
        for (int i = 0; i < shapes.getLength(); i++) {
            Element sp = (Element) shapes.item(i);
            String text = shapeText(sp);
            if (text.isEmpty()) continue;
            NodeList ph = sp.getElementsByTagName("p:ph");
            String type = ph.getLength() > 0 ? ((Element) ph.item(0)).getAttribute("type") : null;
            if (!haveTitle && ("title".equals(type) || "ctrTitle".equals(type))) {
                slide.title = text.replace("\n", " ");
                haveTitle = true;
            } else {
                if (body.length() > 0) body.append('\n');
                body.append(text);
            }
        }
        NodeList tables = d.getElementsByTagName("a:tbl");
        for (int t = 0; t < tables.getLength(); t++) {
            NodeList rows = ((Element) tables.item(t)).getElementsByTagName("a:tr");
            for (int r = 0; r < rows.getLength(); r++) {
                NodeList cells = ((Element) rows.item(r)).getElementsByTagName("a:tc");
                StringBuilder line = new StringBuilder();
                for (int c = 0; c < cells.getLength(); c++) {
                    if (c > 0) line.append('\t');
                    line.append(paragraphsText((Element) cells.item(c)).replace("\n", " "));
                }
                if (body.length() > 0) body.append('\n');
                body.append(line);
            }
        }
        slide.body = body.toString();
        return slide;
    }

    private String shapeText(Element sp) {
        NodeList tx = sp.getElementsByTagName("p:txBody");
        if (tx.getLength() == 0) return "";
        return paragraphsText((Element) tx.item(0));
    }

    private String paragraphsText(Element container) {
        StringBuilder out = new StringBuilder();
        NodeList paras = container.getElementsByTagName("a:p");
        for (int i = 0; i < paras.getLength(); i++) {
            Element p = (Element) paras.item(i);
            StringBuilder line = new StringBuilder();
            for (Node n = p.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n.getNodeType() != Node.ELEMENT_NODE) continue;
                String nm = n.getNodeName();
                if (nm.equals("a:r") || nm.equals("a:fld")) {
                    NodeList t = ((Element) n).getElementsByTagName("a:t");
                    for (int k = 0; k < t.getLength(); k++) line.append(t.item(k).getTextContent());
                } else if (nm.equals("a:br")) {
                    line.append(' ');
                }
            }
            if (line.length() == 0) continue;
            if (out.length() > 0) out.append('\n');
            out.append(line);
        }
        return out.toString();
    }

    private double luminance(int rgb) {
        double r = ((rgb >> 16) & 0xFF) / 255.0, g = ((rgb >> 8) & 0xFF) / 255.0, b = (rgb & 0xFF) / 255.0;
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    private Map<String, byte[]> unzip(InputStream in) throws IOException {
        Map<String, byte[]> out = new HashMap<>();
        ZipInputStream zip = new ZipInputStream(in);
        ZipEntry e;
        while ((e = zip.getNextEntry()) != null) {
            String name = e.getName();
            if (e.isDirectory() || !(name.startsWith("ppt/slides/") || name.equals("ppt/presentation.xml")
                    || name.equals("ppt/_rels/presentation.xml.rels"))) continue;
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
            throw new IOException("Malformed XML in .pptx: " + e.getMessage(), e);
        }
    }
}
