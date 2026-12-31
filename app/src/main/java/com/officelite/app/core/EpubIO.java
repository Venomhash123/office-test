package com.officelite.app.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** EPUB e-books: the chapters (spine order) are read as text; saving writes a one-chapter EPUB 3 (with an EPUB 2 table of contents). */
public final class EpubIO {
    private EpubIO() {
    }

    public static boolean looksLike(String mimetype) {
        return "application/epub+zip".equals(mimetype);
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

    private static String resolve(String base, String href) {
        int q = href.indexOf('#');
        if (q >= 0) href = href.substring(0, q);
        try {
            href = java.net.URLDecoder.decode(href.replace("+", "%2B"), "UTF-8");
        } catch (Exception ignored) {
            // keep as is
        }
        String dir = base.contains("/") ? base.substring(0, base.lastIndexOf('/') + 1) : "";
        List<String> parts = new ArrayList<>();
        for (String p : (dir + href).split("/")) {
            if (p.equals("..")) {
                if (!parts.isEmpty()) parts.remove(parts.size() - 1);
            } else if (!p.equals(".") && !p.isEmpty()) parts.add(p);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) sb.append(i > 0 ? "/" : "").append(parts.get(i));
        return sb.toString();
    }

    public static DocModel read(byte[] zipBytes) throws IOException {
        Map<String, byte[]> files = new HashMap<>();
        long total = 0;
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                String n = e.getName().toLowerCase();
                if (e.isDirectory() || !(n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".gif") || n.endsWith(".xml") || n.endsWith(".opf") || n.endsWith(".xhtml") || n.endsWith(".html") || n.endsWith(".htm") || n.endsWith(".ncx"))) continue;
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int k;
                while ((k = z.read(buf)) != -1) {
                    total += k;
                    if (total > 120L * 1024 * 1024) throw new IOException("File too large to open");
                    o.write(buf, 0, k);
                }
                files.put(e.getName(), o.toByteArray());
            }
        }
        byte[] container = files.get("META-INF/container.xml");
        if (container == null) throw new IOException("Not a valid EPUB (container.xml missing)");
        Element rf = null;
        NodeList rfs = parse(container).getElementsByTagName("rootfile");
        if (rfs.getLength() > 0) rf = (Element) rfs.item(0);
        if (rf == null) throw new IOException("Not a valid EPUB (no package file)");
        String opfPath = rf.getAttribute("full-path");
        byte[] opf = files.get(opfPath);
        if (opf == null) throw new IOException("Not a valid EPUB (package file missing)");
        Document od = parse(opf);
        Map<String, String> manifest = new HashMap<>();
        NodeList items = od.getElementsByTagName("item");
        for (int i = 0; i < items.getLength(); i++) {
            Element it = (Element) items.item(i);
            manifest.put(it.getAttribute("id"), resolve(opfPath, it.getAttribute("href")));
        }
        DocModel result = new DocModel();
        result.paras.clear();
        NodeList title = od.getElementsByTagName("dc:title");
        if (title.getLength() > 0 && !title.item(0).getTextContent().trim().isEmpty()) {
            DocModel.Para tp = new DocModel.Para();
            tp.align = DocModel.CENTER;
            DocModel.Run r = new DocModel.Run(title.item(0).getTextContent().trim());
            r.bold = true;
            r.sizePt = 22;
            tp.runs.add(r);
            result.paras.add(tp);
            result.paras.add(new DocModel.Para());
        }
        NodeList spine = od.getElementsByTagName("itemref");
        for (int i = 0; i < spine.getLength(); i++) {
            String path = manifest.get(((Element) spine.item(i)).getAttribute("idref"));
            byte[] ch = path == null ? null : files.get(path);
            if (ch == null) continue;
            DocModel c = HtmlIO.read(ch, images(files));
            result.paras.addAll(c.paras);
            result.paras.add(new DocModel.Para());
        }
        if (result.paras.isEmpty()) result.paras.add(new DocModel.Para());
        return result;
    }

    private static java.util.Map<String, byte[]> images(java.util.Map<String, byte[]> files) {
        java.util.Map<String, byte[]> res = new java.util.HashMap<>();
        for (java.util.Map.Entry<String, byte[]> e : files.entrySet()) {
            String k = e.getKey().toLowerCase(java.util.Locale.ROOT);
            if (k.endsWith(".png") || k.endsWith(".jpg") || k.endsWith(".jpeg") || k.endsWith(".gif")) res.put(e.getKey(), e.getValue());
        }
        return res;
    }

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

    public static void write(DocModel m, String title, OutputStream out) throws IOException {
        String id = "urn:uuid:" + java.util.UUID.nameUUIDFromBytes((title + m.plainText().length()).getBytes(StandardCharsets.UTF_8));
        String t = HtmlIO.escape(title);
        java.util.List<Object[]> imgs = new java.util.ArrayList<>();
        String chapter = HtmlIO.write(m, title, true, imgs);
        StringBuilder imgItems = new StringBuilder();
        for (int i = 0; i < imgs.size(); i++) {
            String fn = (String) imgs.get(i)[0];
            String mt = fn.endsWith(".png") ? "image/png" : fn.endsWith(".gif") ? "image/gif" : "image/jpeg";
            imgItems.append("<item id=\"i").append(i + 1).append("\" href=\"images/").append(fn).append("\" media-type=\"").append(mt).append("\"/>");
        }
        ZipOutputStream z = new ZipOutputStream(out);
        stored(z, "mimetype", "application/epub+zip".getBytes(StandardCharsets.US_ASCII));
        put(z, "META-INF/container.xml", "<?xml version=\"1.0\"?>\n<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">"
                + "<rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>");
        put(z, "OEBPS/content.opf", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"bookid\">"
                + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"bookid\">" + id + "</dc:identifier><dc:title>" + t + "</dc:title><dc:language>en</dc:language>"
                + "<meta property=\"dcterms:modified\">2000-01-01T00:00:00Z</meta></metadata><manifest>"
                + "<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>"
                + "<item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>"
                + "<item id=\"c1\" href=\"chapter1.xhtml\" media-type=\"application/xhtml+xml\"/>" + imgItems + "</manifest><spine toc=\"ncx\"><itemref idref=\"c1\"/></spine></package>");
        put(z, "OEBPS/nav.xhtml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE html>\n<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\"><head><title>" + t
                + "</title></head><body><nav epub:type=\"toc\"><ol><li><a href=\"chapter1.xhtml\">" + t + "</a></li></ol></nav></body></html>");
        put(z, "OEBPS/toc.ncx", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\"><head><meta name=\"dtb:uid\" content=\"" + id
                + "\"/></head><docTitle><text>" + t + "</text></docTitle><navMap><navPoint id=\"n1\" playOrder=\"1\"><navLabel><text>" + t
                + "</text></navLabel><content src=\"chapter1.xhtml\"/></navPoint></navMap></ncx>");
        put(z, "OEBPS/chapter1.xhtml", chapter);
        for (Object[] im : imgs) {
            z.putNextEntry(new ZipEntry("OEBPS/images/" + im[0]));
            z.write((byte[]) im[1]);
            z.closeEntry();
        }
        z.finish();
    }
}
