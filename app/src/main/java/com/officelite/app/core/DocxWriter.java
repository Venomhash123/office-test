package com.officelite.app.core;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Writes a DocModel as a .docx (WordprocessingML) file using only java.util.zip. */
public class DocxWriter {

    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final String HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";

    /** docx, docm, dotx or dotm. */
    public String variant = "docx";

    static String mainType(String variant) {
        String o = "application/vnd.openxmlformats-officedocument.wordprocessingml.";
        switch (variant) {
            case "docm": return "application/vnd.ms-word.document.macroEnabled.main+xml";
            case "dotx": return o + "template.main+xml";
            case "dotm": return "application/vnd.ms-word.template.macroEnabledTemplate.main+xml";
            default: return o + "document.main+xml";
        }
    }

    public void write(DocModel doc, OutputStream out) throws IOException {
        boolean macro = (variant.equals("docm") || variant.equals("dotm")) && doc.vba != null;
        String vbaRel = macro ? "<Relationship Id=\"rIdVba\" Type=\"http://schemas.microsoft.com/office/2006/relationships/vbaProject\" Target=\"vbaProject.bin\"/>" : "";
        ZipOutputStream zip = new ZipOutputStream(out);
        put(zip, "[Content_Types].xml", HEAD
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + (macro ? "<Default Extension=\"bin\" ContentType=\"application/vnd.ms-office.vbaProject\"/>" : "")
                + "<Override PartName=\"/word/document.xml\" ContentType=\"" + mainType(variant) + "\"/>"
                + "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>"
                + "</Types>");
        put(zip, "_rels/.rels", HEAD
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>"
                + "</Relationships>");
        put(zip, "word/_rels/document.xml.rels", HEAD
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>"
                + vbaRel
                + "</Relationships>");
        if (macro) {
            zip.putNextEntry(new ZipEntry("word/vbaProject.bin"));
            zip.write(doc.vba);
            zip.closeEntry();
        }
        put(zip, "word/styles.xml", HEAD
                + "<w:styles xmlns:w=\"" + W + "\"><w:docDefaults><w:rPrDefault><w:rPr>"
                + "<w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:cs=\"Calibri\"/><w:sz w:val=\"22\"/></w:rPr></w:rPrDefault>"
                + "<w:pPrDefault><w:pPr><w:spacing w:after=\"120\" w:line=\"264\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>"
                + "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/><w:qFormat/></w:style>"
                + "</w:styles>");
        put(zip, "word/document.xml", documentXml(doc));
        zip.finish();
    }

    private void put(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private String documentXml(DocModel doc) {
        StringBuilder sb = new StringBuilder(HEAD);
        sb.append("<w:document xmlns:w=\"").append(W).append("\"><w:body>");
        for (DocModel.Para p : doc.paras) {
            sb.append("<w:p>");
            String jc = null;
            switch (p.align) {
                case DocModel.CENTER: jc = "center"; break;
                case DocModel.RIGHT: jc = "right"; break;
                case DocModel.JUSTIFY: jc = "both"; break;
                default:
            }
            if (jc != null) sb.append("<w:pPr><w:jc w:val=\"").append(jc).append("\"/></w:pPr>");
            for (DocModel.Run r : p.runs) {
                if (r.text.isEmpty()) continue;
                sb.append("<w:r>");
                StringBuilder rp = new StringBuilder();
                if (r.font != null && !r.font.isEmpty()) {
                    String fn = XlsxWriter.xml(r.font);
                    rp.append("<w:rFonts w:ascii=\"").append(fn).append("\" w:hAnsi=\"").append(fn)
                            .append("\" w:cs=\"").append(fn).append("\"/>");
                }
                if (r.bold) rp.append("<w:b/>");
                if (r.italic) rp.append("<w:i/>");
                if (r.color != 0) rp.append("<w:color w:val=\"").append(String.format("%06X", r.color & 0xFFFFFF)).append("\"/>");
                if (r.sizePt > 0) rp.append("<w:sz w:val=\"").append(r.sizePt * 2).append("\"/>");
                if (r.underline) rp.append("<w:u w:val=\"single\"/>");
                if (r.highlight != 0) {
                    rp.append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"")
                            .append(String.format("%06X", r.highlight & 0xFFFFFF)).append("\"/>");
                }
                if (rp.length() > 0) sb.append("<w:rPr>").append(rp).append("</w:rPr>");
                appendText(sb, r.text);
                sb.append("</w:r>");
            }
            sb.append("</w:p>");
        }
        sb.append("<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>")
                .append("<w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\" w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/>")
                .append("</w:sectPr></w:body></w:document>");
        return sb.toString();
    }

    /** Splits on tabs so they become real <w:tab/> elements. */
    private void appendText(StringBuilder sb, String text) {
        int start = 0;
        for (int i = 0; i <= text.length(); i++) {
            if (i == text.length() || text.charAt(i) == '\t') {
                if (i > start) {
                    sb.append("<w:t xml:space=\"preserve\">").append(XlsxWriter.xml(text.substring(start, i))).append("</w:t>");
                }
                if (i < text.length()) sb.append("<w:tab/>");
                start = i + 1;
            }
        }
    }
}
