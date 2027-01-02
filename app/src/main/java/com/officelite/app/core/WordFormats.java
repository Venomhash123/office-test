package com.officelite.app.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Every Word-related file type the Word module can open and save, and the functions that do it. */
public final class WordFormats {
    private WordFormats() {
    }

    public enum Type {
        DOCX("docx", "Word document (.docx)"), DOCM("docm", "Word macro-enabled document (.docm)"), DOTX("dotx", "Word template (.dotx)"),
        DOTM("dotm", "Word macro-enabled template (.dotm)"), DOC("doc", "Word 97-2003 document (.doc)"), DOT("dot", "Word 97-2003 template (.dot)"),
        ODT("odt", "OpenDocument text (.odt)"), OTT("ott", "OpenDocument template (.ott)"), RTF("rtf", "Rich Text Format (.rtf)"),
        TXT("txt", "Plain text (.txt)"), HTML("html", "Web page (.html)"), MHT("mht", "Web archive (.mht)"), XML("xml", "Word 2003 XML (.xml)"),
        EPUB("epub", "E-book (.epub)"), PDF("pdf", "PDF (.pdf)"), UNKNOWN("docx", "Unknown");

        public final String ext, label;

        Type(String ext, String label) {
            this.ext = ext;
            this.label = label;
        }

        /** Types the app can write (PDF is exported by the activity itself). */
        public boolean writable() {
            return this != PDF && this != UNKNOWN;
        }

        public String mime() {
            switch (this) {
                case DOCX: return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
                case DOCM: return "application/vnd.ms-word.document.macroEnabled.12";
                case DOTX: return "application/vnd.openxmlformats-officedocument.wordprocessingml.template";
                case DOTM: return "application/vnd.ms-word.template.macroEnabled.12";
                case DOC: case DOT: return "application/msword";
                case ODT: return "application/vnd.oasis.opendocument.text";
                case OTT: return "application/vnd.oasis.opendocument.text-template";
                case RTF: return "application/rtf";
                case TXT: return "text/plain";
                case HTML: return "text/html";
                case MHT: return "multipart/related";
                case XML: return "text/xml";
                case EPUB: return "application/epub+zip";
                case PDF: return "application/pdf";
                default: return "application/octet-stream";
            }
        }
    }

    /** Extensions of every file the Word module opens. */
    public static final String[] EXTENSIONS = {"docx", "docm", "dotx", "dotm", "doc", "dot", "odt", "ott", "rtf", "txt", "text", "html", "htm", "mht", "mhtml", "xml", "xhtml", "epub", "pdf", "wps"};

    public static Type byName(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        int dot = n.lastIndexOf('.');
        String e = dot >= 0 ? n.substring(dot + 1) : n;
        switch (e) {
            case "docx": return Type.DOCX;
            case "docm": return Type.DOCM;
            case "dotx": return Type.DOTX;
            case "dotm": return Type.DOTM;
            case "doc": return Type.DOC;
            case "dot": return Type.DOT;
            case "odt": return Type.ODT;
            case "ott": return Type.OTT;
            case "rtf": return Type.RTF;
            case "txt": case "text": return Type.TXT;
            case "html": case "htm": case "xhtml": return Type.HTML;
            case "mht": case "mhtml": return Type.MHT;
            case "xml": return Type.XML;
            case "epub": return Type.EPUB;
            case "pdf": return Type.PDF;
            default: return Type.UNKNOWN;
        }
    }

    public static boolean isWordName(String name) {
        Type t = byName(name);
        return t != Type.UNKNOWN && !(t == Type.XML && false);
    }

    private static byte[] readAll(InputStream in, long limit) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[32768];
        int n;
        long total = 0;
        while ((n = in.read(b)) != -1) {
            total += n;
            if (total > limit) throw new IOException("File too large to open");
            o.write(b, 0, n);
        }
        return o.toByteArray();
    }

    private static boolean startsWith(byte[] b, String s) {
        if (b.length < s.length()) return false;
        for (int i = 0; i < s.length(); i++) if (b[i] != s.charAt(i)) return false;
        return true;
    }

    /** Detects the type from the content; the name only decides between look-alikes (txt/html, dot/doc). */
    public static Type sniff(byte[] b, String name) {
        Type byExt = byName(name);
        if (OleReader.isOle(b)) return byExt == Type.DOT ? Type.DOT : Type.DOC;
        if (b.length >= 4 && b[0] == 'P' && b[1] == 'K') {
            String mt = OdtIO.mimetypeOf(b);
            if (mt.equals("application/vnd.oasis.opendocument.text-template")) return Type.OTT;
            if (mt.startsWith("application/vnd.oasis.opendocument.text")) return Type.ODT;
            if (mt.equals("application/epub+zip")) return Type.EPUB;
            if (zipHas(b, "word/document.xml")) {
                try {
                    String v = new DocxReader().readVariant(b);
                    return v.equals("docm") ? Type.DOCM : v.equals("dotx") ? Type.DOTX : v.equals("dotm") ? Type.DOTM : Type.DOCX;
                } catch (IOException e) {
                    return Type.DOCX;
                }
            }
            return byExt == Type.UNKNOWN ? Type.DOCX : byExt;
        }
        if (RtfIO.looksLike(b)) return Type.RTF;
        if (startsWith(b, "%PDF")) return Type.PDF;
        String head = new String(b, 0, Math.min(b.length, 4096), StandardCharsets.ISO_8859_1);
        String lower = head.toLowerCase(Locale.ROOT);
        if (lower.contains("mime-version:") && lower.contains("content-type:") && (lower.contains("multipart/") || byExt == Type.MHT)) return Type.MHT;
        if (Word2003Xml.looksLike(b)) return Type.XML;
        if (lower.contains("<!doctype html") || lower.contains("<html") || (byExt == Type.HTML && lower.contains("<"))) return Type.HTML;
        return Type.TXT;
    }

    private static boolean zipHas(byte[] b, String entry) {
        try (java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(b))) {
            java.util.zip.ZipEntry e;
            while ((e = z.getNextEntry()) != null) if (e.getName().equals(entry)) return true;
        } catch (IOException ignored) {
            // not a zip
        }
        return false;
    }

    /** Result of {@link #read}: the document and the type it was read as. */
    public static final class Loaded {
        public DocModel doc;
        public Type type;
    }

    private static final long LIMIT = 120L * 1024 * 1024;

    public static Loaded read(InputStream in, String name) throws IOException {
        byte[] b = readAll(in, LIMIT);
        Loaded l = new Loaded();
        if (OleReader.isOle(b)) {
            try {
                if (new OleReader(b).stream("EncryptedPackage") != null) throw new IOException("This document is password protected. Remove the password first.");
            } catch (IOException e) {
                if (e.getMessage() != null && e.getMessage().contains("password")) throw e;
            }
        }
        l.type = sniff(b, name);
        if (l.type == Type.TXT && name != null && name.toLowerCase(Locale.ROOT).endsWith(".wps"))
            throw new IOException("This .wps file is not in a format OfficeLite can read (Microsoft Works). Open it in WPS/Word and save as .docx.");
        switch (l.type) {
            case DOCX: case DOCM: case DOTX: case DOTM: {
                DocModel m = new DocxReader().read(new java.io.ByteArrayInputStream(b));
                l.doc = m;
                break;
            }
            case DOC: case DOT: l.doc = new DocBinaryReader().read(b); break;
            case ODT: case OTT: l.doc = OdtIO.read(b); break;
            case RTF: l.doc = RtfIO.read(b); break;
            case HTML: l.doc = HtmlIO.read(b); break;
            case MHT: l.doc = MhtIO.read(b); break;
            case XML: l.doc = Word2003Xml.read(b); break;
            case EPUB: l.doc = EpubIO.read(b); break;
            case PDF: l.doc = null; break; // shown by the PDF viewer
            default: l.doc = TxtIO.read(b);
        }
        return l;
    }

    /** Writes the document in the given type. {@code title} is used by web, e-book and XML formats. */
    public static void write(DocModel m, Type type, String title, OutputStream out) throws IOException {
        if (!(type == Type.DOCX || type == Type.DOCM || type == Type.DOTX || type == Type.DOTM)) {
            // these types cannot record tracked changes: they get the document with the changes accepted
            if (Revisions.any(m)) m = Revisions.resolve(m, true);
            m = m.withNotesAtEnd();
        }
        switch (type) {
            case DOCX: case DOCM: case DOTX: case DOTM: {
                DocxWriter w = new DocxWriter();
                w.variant = type.ext;
                w.write(m, out);
                break;
            }
            case DOC: case DOT: DocBinaryWriter.write(m, out, type == Type.DOT); break;
            case ODT: OdtIO.write(m, out, false); break;
            case OTT: OdtIO.write(m, out, true); break;
            case RTF: out.write(RtfIO.write(m)); break;
            case HTML: out.write(HtmlIO.write(m, title, false).getBytes(StandardCharsets.UTF_8)); break;
            case MHT: out.write(MhtIO.write(m, title)); break;
            case XML: out.write(Word2003Xml.write(m)); break;
            case EPUB: EpubIO.write(m, title, out); break;
            case PDF: throw new IOException("PDF is exported from the menu");
            default: out.write(TxtIO.write(m));
        }
    }
}
