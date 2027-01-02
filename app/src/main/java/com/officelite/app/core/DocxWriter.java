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

    // parts collected while the document body is generated
    private final java.util.List<String[]> rels = new java.util.ArrayList<>();      // id, type, target, external("1")
    private final java.util.List<byte[]> media = new java.util.ArrayList<>();
    private final java.util.List<String> mediaNames = new java.util.ArrayList<>();
    private final java.util.Set<String> mediaExts = new java.util.LinkedHashSet<>();
    private int linkCount, imageCount, bmCount;
    private int tabPos = 9000;
    private final java.util.List<String> comments = new java.util.ArrayList<>();
    private final java.util.List<String> footNotes = new java.util.ArrayList<>(), endNotes = new java.util.ArrayList<>();

    private static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";

    public void write(DocModel doc, OutputStream out) throws IOException {
        rels.clear();
        media.clear();
        mediaNames.clear();
        mediaExts.clear();
        linkCount = 0;
        imageCount = 0;
        bmCount = 0;
        comments.clear();
        revCount = 0;
        tabPos = (doc.pageW - doc.marginLeft - doc.marginRight) * 20;
        footNotes.clear();
        endNotes.clear();
        boolean macro = (variant.equals("docm") || variant.equals("dotm")) && doc.vba != null;
        String body = documentXml(doc);
        boolean hasHeader = doc.header != null && !doc.header.isEmpty() || doc.pageNumber == 3 || (doc.watermark != null && !doc.watermark.isEmpty());
        boolean hasFooter = doc.footer != null && !doc.footer.isEmpty() || (doc.pageNumber >= 1 && doc.pageNumber != 3);
        StringBuilder rl = new StringBuilder();
        rl.append("<Relationship Id=\"rId1\" Type=\"").append(REL).append("styles\" Target=\"styles.xml\"/>");
        if (macro) rl.append("<Relationship Id=\"rIdVba\" Type=\"http://schemas.microsoft.com/office/2006/relationships/vbaProject\" Target=\"vbaProject.bin\"/>");
        boolean settings = doc.hyphenate || doc.pageColor != 0 || doc.trackRevisions || doc.protectEdit != null;
        if (settings) rl.append("<Relationship Id=\"rIdSet\" Type=\"").append(REL).append("settings\" Target=\"settings.xml\"/>");
        if (!comments.isEmpty()) rl.append("<Relationship Id=\"rIdCmt\" Type=\"").append(REL).append("comments\" Target=\"comments.xml\"/>");
        if (!footNotes.isEmpty()) rl.append("<Relationship Id=\"rIdFn\" Type=\"").append(REL).append("footnotes\" Target=\"footnotes.xml\"/>");
        if (!doc.sources.isEmpty()) rl.append("<Relationship Id=\"rIdBib\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/customXml\" Target=\"../customXml/item1.xml\"/>");
        if (!endNotes.isEmpty()) rl.append("<Relationship Id=\"rIdEn\" Type=\"").append(REL).append("endnotes\" Target=\"endnotes.xml\"/>");
        if (hasHeader) rl.append("<Relationship Id=\"rIdHdr\" Type=\"").append(REL).append("header\" Target=\"header1.xml\"/>");
        if (hasFooter) rl.append("<Relationship Id=\"rIdFtr\" Type=\"").append(REL).append("footer\" Target=\"footer1.xml\"/>");
        for (String[] r : rels) {
            rl.append("<Relationship Id=\"").append(r[0]).append("\" Type=\"").append(r[1]).append("\" Target=\"").append(XlsxWriter.xml(r[2])).append("\"");
            if (r[3].equals("1")) rl.append(" TargetMode=\"External\"");
            rl.append("/>");
        }
        if (hasHeader || hasFooter) {
            body = body.replace("<w:sectPr>", "<w:sectPr>" + (hasHeader ? "<w:headerReference w:type=\"default\" r:id=\"rIdHdr\"/>" : "")
                    + (hasFooter ? "<w:footerReference w:type=\"default\" r:id=\"rIdFtr\"/>" : ""));
        }
        StringBuilder ct = new StringBuilder();
        ct.append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
                .append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
                .append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>");
        if (macro) ct.append("<Default Extension=\"bin\" ContentType=\"application/vnd.ms-office.vbaProject\"/>");
        for (String e : mediaExts) ct.append("<Default Extension=\"").append(e).append("\" ContentType=\"image/").append(e.equals("jpg") ? "jpeg" : e).append("\"/>");
        ct.append("<Override PartName=\"/word/document.xml\" ContentType=\"").append(mainType(variant)).append("\"/>")
                .append("<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>");
        if (settings) ct.append("<Override PartName=\"/word/settings.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.settings+xml\"/>");
        if (!footNotes.isEmpty()) ct.append("<Override PartName=\"/word/footnotes.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.footnotes+xml\"/>");
        if (!endNotes.isEmpty()) ct.append("<Override PartName=\"/word/endnotes.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.endnotes+xml\"/>");
        if (!doc.sources.isEmpty()) ct.append("<Override PartName=\"/customXml/itemProps1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.customXmlProperties+xml\"/>");
        if (!comments.isEmpty()) ct.append("<Override PartName=\"/word/comments.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.comments+xml\"/>");
        if (hasHeader) ct.append("<Override PartName=\"/word/header1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.header+xml\"/>");
        if (hasFooter) ct.append("<Override PartName=\"/word/footer1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.footer+xml\"/>");
        ct.append("</Types>");

        ZipOutputStream zip = new ZipOutputStream(out);
        put(zip, "[Content_Types].xml", HEAD + ct);
        put(zip, "_rels/.rels", HEAD
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>"
                + "</Relationships>");
        put(zip, "word/_rels/document.xml.rels", HEAD
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" + rl + "</Relationships>");
        if (macro) {
            zip.putNextEntry(new ZipEntry("word/vbaProject.bin"));
            zip.write(doc.vba);
            zip.closeEntry();
        }
        for (int i = 0; i < media.size(); i++) {
            zip.putNextEntry(new ZipEntry("word/media/" + mediaNames.get(i)));
            zip.write(media.get(i));
            zip.closeEntry();
        }
        if (hasHeader) put(zip, "word/header1.xml", HEAD + "<w:hdr xmlns:w=\"" + W + "\" xmlns:v=\"urn:schemas-microsoft-com:vml\" xmlns:o=\"urn:schemas-microsoft-com:office:office\" xmlns:w10=\"urn:schemas-microsoft-com:office:word\">"
                + watermarkPara(doc.watermark) + hfParas(doc.header, doc.pageNumber == 3 ? 2 : -1) + "</w:hdr>");
        if (hasFooter) {
            int pos = doc.pageNumber == 1 ? 1 : doc.pageNumber == 2 ? 2 : doc.pageNumber == 4 ? 0 : -1;
            put(zip, "word/footer1.xml", HEAD + "<w:ftr xmlns:w=\"" + W + "\">" + hfParas(doc.footer, pos) + "</w:ftr>");
        }
        put(zip, "word/styles.xml", HEAD
                + "<w:styles xmlns:w=\"" + W + "\"><w:docDefaults><w:rPrDefault><w:rPr>"
                + "<w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:cs=\"Calibri\"/><w:sz w:val=\"22\"/>" + language(doc) + "</w:rPr></w:rPrDefault>"
                + "<w:pPrDefault><w:pPr><w:spacing w:after=\"120\" w:line=\"264\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>"
                + "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/><w:qFormat/></w:style>"
                + styleDefs() + "</w:styles>");
        if (settings) {
            put(zip, "word/settings.xml", HEAD + "<w:settings xmlns:w=\"" + W + "\">" + (doc.pageColor != 0 ? "<w:displayBackgroundShape/>" : "")
                    + (doc.trackRevisions ? "<w:trackRevisions/>" : "") + protection(doc)
                    + (doc.hyphenate ? "<w:autoHyphenation/>" : "") + "</w:settings>");
        }
        putNotes(zip, "footnotes", "footnote", footNotes);
        putNotes(zip, "endnotes", "endnote", endNotes);
        if (!doc.sources.isEmpty()) putSources(zip, doc);
        if (!comments.isEmpty()) {
            StringBuilder cx = new StringBuilder(HEAD + "<w:comments xmlns:w=\"" + W + "\">");
            for (int i = 0; i < comments.size(); i++) {
                cx.append("<w:comment w:id=\"").append(i).append("\" w:author=\"OfficeLite\" w:initials=\"OL\">");
                for (String line : comments.get(i).split("\n", -1)) {
                    cx.append("<w:p><w:r>");
                    appendText(cx, line);
                    cx.append("</w:r></w:p>");
                }
                cx.append("</w:comment>");
            }
            put(zip, "word/comments.xml", cx.append("</w:comments>").toString());
        }
        put(zip, "word/document.xml", body);
        zip.finish();
    }

    /** The VML text-path shape Word uses for a "Watermark" (diagonal, light grey). */
    private String watermarkPara(String text) {
        if (text == null || text.isEmpty()) return "";
        String t = XlsxWriter.xml(text);
        int len = Math.max(4, text.length());
        int wPt = Math.min(520, 60 + len * 48), hPt = Math.round(wPt * 0.22f);
        return "<w:p><w:r><w:rPr><w:noProof/></w:rPr><w:pict>"
                + "<v:shapetype id=\"_x0000_t136\" coordsize=\"21600,21600\" o:spt=\"136\" adj=\"10800\" path=\"m@7,l@8,m@5,21600l@6,21600e\">"
                + "<v:formulas><v:f eqn=\"sum #0 0 10800\"/><v:f eqn=\"prod #0 2 1\"/><v:f eqn=\"sum 21600 0 @1\"/><v:f eqn=\"sum 0 0 @2\"/><v:f eqn=\"sum 21600 0 @3\"/>"
                + "<v:f eqn=\"if @0 @3 0\"/><v:f eqn=\"if @0 21600 @1\"/><v:f eqn=\"if @0 0 @2\"/><v:f eqn=\"if @0 @4 21600\"/><v:f eqn=\"mid @5 @6\"/><v:f eqn=\"mid @8 @5\"/>"
                + "<v:f eqn=\"mid @7 @8\"/><v:f eqn=\"mid @6 @7\"/><v:f eqn=\"sum @6 0 @5\"/></v:formulas>"
                + "<v:path textpathok=\"t\" o:connecttype=\"custom\" o:connectlocs=\"@9,0;@10,10800;@11,21600;@12,10800\" o:connectangles=\"270,180,90,0\"/>"
                + "<v:textpath on=\"t\" fitshape=\"t\"/><v:handles><v:h position=\"#0,bottomRight\" xrange=\"6629,14971\"/></v:handles><o:lock v:ext=\"edit\" text=\"t\" shapetype=\"t\"/></v:shapetype>"
                + "<v:shape id=\"PowerPlusWaterMarkObject1\" o:spid=\"_x0000_s2049\" type=\"#_x0000_t136\" style=\"position:absolute;margin-left:0;margin-top:0;width:" + wPt + "pt;height:" + hPt
                + "pt;rotation:315;z-index:-251658752;mso-position-horizontal:center;mso-position-horizontal-relative:margin;mso-position-vertical:center;mso-position-vertical-relative:margin\" o:allowincell=\"f\" fillcolor=\"silver\" stroked=\"f\">"
                + "<v:fill opacity=\".5\"/><v:textpath style=\"font-family:&quot;Calibri&quot;;font-size:1pt\" string=\"" + t + "\"/><w10:wrap anchorx=\"margin\" anchory=\"margin\"/></v:shape></w:pict></w:r></w:p>";
    }

    /** Header/footer paragraphs; numberPos >= 0 adds a PAGE field paragraph (0 left, 1 centre, 2 right). */
    private String hfParas(String text, int numberPos) {
        StringBuilder sb = new StringBuilder();
        if (text != null && !text.isEmpty()) {
            for (String line : text.split("\n", -1)) {
                sb.append("<w:p><w:r>");
                appendText(sb, line);
                sb.append("</w:r></w:p>");
            }
        }
        if (numberPos >= 0) {
            sb.append("<w:p><w:pPr><w:jc w:val=\"").append(numberPos == 0 ? "left" : numberPos == 1 ? "center" : "right")
                    .append("\"/></w:pPr><w:fldSimple w:instr=\" PAGE \"><w:r><w:t>1</w:t></w:r></w:fldSimple></w:p>");
        }
        return sb.toString();
    }

    /** id -> {name, outline level or -1, size half-points, colour, bold, italic, centred}. */
    private static final java.util.Map<String, String[]> STYLE_DEFS = new java.util.LinkedHashMap<>();

    static {
        STYLE_DEFS.put("Title", new String[]{"Title", "-1", "52", "1F3864", "1", "0", "0"});
        STYLE_DEFS.put("Subtitle", new String[]{"Subtitle", "-1", "30", "595959", "0", "1", "0"});
        String[][] h = {{"32", "2F5496", "0"}, {"26", "2F5496", "0"}, {"24", "1F3763", "0"}, {"22", "2F5496", "1"}, {"22", "2F5496", "0"},
                {"22", "1F3763", "0"}, {"22", "1F3763", "1"}, {"20", "272727", "1"}, {"20", "272727", "1"}};
        for (int i = 0; i < 9; i++)
            STYLE_DEFS.put("Heading" + (i + 1), new String[]{"heading " + (i + 1), String.valueOf(i), h[i][0], h[i][1], "1", h[i][2], "0"});
        STYLE_DEFS.put("Quote", new String[]{"Quote", "-1", "22", "404040", "0", "1", "1"});
        STYLE_DEFS.put("IntenseQuote", new String[]{"Intense Quote", "-1", "22", "2F5496", "1", "1", "1"});
        STYLE_DEFS.put("ListParagraph", new String[]{"List Paragraph", "-1", "22", "000000", "0", "0", "0"});
        STYLE_DEFS.put("NoSpacing", new String[]{"No Spacing", "-1", "22", "000000", "0", "0", "0"});
        STYLE_DEFS.put("TOC1", new String[]{"toc 1", "-1", "22", "000000", "0", "0", "0"});
        STYLE_DEFS.put("TOC2", new String[]{"toc 2", "-1", "22", "000000", "0", "0", "0"});
        STYLE_DEFS.put("TOC3", new String[]{"toc 3", "-1", "22", "000000", "0", "0", "0"});
        STYLE_DEFS.put("Caption", new String[]{"caption", "-1", "18", "44546A", "1", "1", "0"});
        STYLE_DEFS.put("Bibliography", new String[]{"Bibliography", "-1", "22", "000000", "0", "0", "0"});
        STYLE_DEFS.put("TableofFigures", new String[]{"table of figures", "-1", "22", "000000", "0", "0", "0"});
        STYLE_DEFS.put("Index1", new String[]{"index 1", "-1", "22", "000000", "0", "0", "0"});
    }

    private static String styleDefs() {
        StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<String, String[]> e : STYLE_DEFS.entrySet()) {
            String[] d = e.getValue();
            sb.append("<w:style w:type=\"paragraph\" w:styleId=\"").append(e.getKey()).append("\"><w:name w:val=\"").append(d[0])
                    .append("\"/><w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/><w:qFormat/><w:pPr>");
            if (d[6].equals("1")) sb.append("<w:jc w:val=\"center\"/>");
            if (!d[1].equals("-1")) sb.append("<w:keepNext/><w:outlineLvl w:val=\"").append(d[1]).append("\"/>");
            sb.append("</w:pPr><w:rPr>");
            if (d[4].equals("1")) sb.append("<w:b/>");
            if (d[5].equals("1")) sb.append("<w:i/>");
            if (!d[3].equals("000000")) sb.append("<w:color w:val=\"").append(d[3]).append("\"/>");
            sb.append("<w:sz w:val=\"").append(d[2]).append("\"/></w:rPr></w:style>");
        }
        return sb.toString();
    }

    private static final java.util.regex.Pattern MERGE_TOKEN = java.util.regex.Pattern.compile("\u00AB(?:GreetingLine\\|[^\u00AB\u00BB|]*|[^\u00AB\u00BB|]+)\u00BB");

    /** Gives every «merge field» a run of its own, so it can be written as a Word field. */
    private static java.util.List<DocModel.Run> splitFields(java.util.List<DocModel.Run> runs) {
        boolean any = false;
        for (DocModel.Run r : runs) if (r.text.indexOf('\u00AB') >= 0) any = true;
        if (!any) return runs;
        java.util.List<DocModel.Run> out = new java.util.ArrayList<>();
        for (DocModel.Run r : runs) {
            java.util.regex.Matcher m = MERGE_TOKEN.matcher(r.text);
            int at = 0;
            while (m.find()) {
                if (m.start() > at) out.add(piece(r, r.text.substring(at, m.start())));
                out.add(piece(r, m.group()));
                at = m.end();
            }
            if (at == 0) out.add(r);
            else if (at < r.text.length()) out.add(piece(r, r.text.substring(at)));
        }
        return out;
    }

    private static DocModel.Run piece(DocModel.Run r, String text) {
        DocModel.Run n = r.copyStyle();
        n.text = text;
        return n;
    }

    private static String fieldInstruction(String text) {
        if (!MERGE_TOKEN.matcher(text).matches()) return null;
        String name = text.substring(1, text.length() - 1);
        if (name.equals("AddressBlock")) return " ADDRESSBLOCK ";
        if (name.equals("GreetingLine") || name.startsWith("GreetingLine|")) return " GREETINGLINE ";
        if (name.equals("NEXT")) return " NEXT ";
        return " MERGEFIELD \"" + name.replace("\"", "") + "\" ";
    }

    private void putNotes(ZipOutputStream zip, String part, String tag, java.util.List<String> notes) throws IOException {
        if (notes.isEmpty()) return;
        StringBuilder x = new StringBuilder(HEAD + "<w:" + part + " xmlns:w=\"" + W + "\">");
        x.append("<w:").append(tag).append(" w:type=\"separator\" w:id=\"-1\"><w:p><w:r><w:separator/></w:r></w:p></w:").append(tag).append(">");
        x.append("<w:").append(tag).append(" w:type=\"continuationSeparator\" w:id=\"0\"><w:p><w:r><w:continuationSeparator/></w:r></w:p></w:").append(tag).append(">");
        for (int i = 0; i < notes.size(); i++) {
            x.append("<w:").append(tag).append(" w:id=\"").append(i + 1).append("\">");
            String[] lines = notes.get(i).split("\n", -1);
            for (int k = 0; k < lines.length; k++) {
                x.append("<w:p>");
                if (k == 0) x.append("<w:r><w:rPr><w:vertAlign w:val=\"superscript\"/></w:rPr><w:").append(tag).append("Ref/></w:r>");
                x.append("<w:r><w:t xml:space=\"preserve\">").append(k == 0 ? " " : "").append(XlsxWriter.xml(lines[k])).append("</w:t></w:r></w:p>");
            }
            x.append("</w:").append(tag).append(">");
        }
        put(zip, "word/" + part + ".xml", x.append("</w:").append(part).append(">").toString());
    }

    /** Sources in Word's own bibliography format (customXml), so they show up under Manage Sources in Word too. */
    private void putSources(ZipOutputStream zip, DocModel doc) throws IOException {
        String B = "http://schemas.openxmlformats.org/officeDocument/2006/bibliography";
        StringBuilder x = new StringBuilder(HEAD + "<b:Sources SelectedStyle=\"\\" + doc.citeStyle + ".XSL\" StyleName=\"" + doc.citeStyle + "\" xmlns:b=\"" + B + "\" xmlns=\"" + B + "\">");
        for (DocModel.Source s : doc.sources) {
            x.append("<b:Source><b:Tag>").append(XlsxWriter.xml(s.tag)).append("</b:Tag><b:SourceType>").append(XlsxWriter.xml(s.type)).append("</b:SourceType>");
            if (!s.author.isEmpty()) x.append("<b:Author><b:Author><b:NameList><b:Person><b:Last>").append(XlsxWriter.xml(s.author)).append("</b:Last></b:Person></b:NameList></b:Author></b:Author>");
            if (!s.title.isEmpty()) x.append("<b:Title>").append(XlsxWriter.xml(s.title)).append("</b:Title>");
            if (!s.year.isEmpty()) x.append("<b:Year>").append(XlsxWriter.xml(s.year)).append("</b:Year>");
            if (!s.publisher.isEmpty()) x.append("<b:Publisher>").append(XlsxWriter.xml(s.publisher)).append("</b:Publisher>");
            if (!s.url.isEmpty()) x.append("<b:URL>").append(XlsxWriter.xml(s.url)).append("</b:URL>");
            if (!s.pages.isEmpty()) x.append("<b:Pages>").append(XlsxWriter.xml(s.pages)).append("</b:Pages>");
            x.append("</b:Source>");
        }
        put(zip, "customXml/item1.xml", x.append("</b:Sources>").toString());
        put(zip, "customXml/itemProps1.xml", HEAD + "<ds:datastoreItem ds:itemID=\"{5D3E9C1A-1B7F-4B6E-9C11-0F8E2A6B7D10}\" xmlns:ds=\"http://schemas.openxmlformats.org/officeDocument/2006/customXml\"><ds:schemaRefs><ds:schemaRef ds:uri=\"" + B + "\"/></ds:schemaRefs></ds:datastoreItem>");
        put(zip, "customXml/_rels/item1.xml.rels", HEAD + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/customXmlProps\" Target=\"itemProps1.xml\"/></Relationships>");
    }

    private void put(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private String documentXml(DocModel doc) {
        StringBuilder sb = new StringBuilder(HEAD);
        sb.append("<w:document xmlns:w=\"").append(W).append("\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"")
                .append(" xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\">");
        if (doc.pageColor != 0) sb.append("<w:background w:color=\"").append(String.format(java.util.Locale.ROOT, "%06X", doc.pageColor & 0xFFFFFF)).append("\"/>");
        sb.append("<w:body>");
        java.util.List<DocModel.Para> ps = doc.paras;
        for (int i = 0; i < ps.size(); i++) {
            DocModel.Para p = ps.get(i);
            if (p.tableId > 0) {
                int j = i;
                while (j < ps.size() && ps.get(j).tableId == p.tableId) j++;
                appendTable(sb, ps.subList(i, j));
                i = j - 1;
                continue;
            }
            appendPara(sb, p, false);
        }
        sb.append("<w:sectPr><w:pgSz w:w=\"").append(doc.pageW * 20).append("\" w:h=\"").append(doc.pageH * 20).append("\"")
                .append(doc.pageW > doc.pageH ? " w:orient=\"landscape\"" : "").append("/>")
                .append("<w:pgMar w:top=\"").append(doc.marginTop * 20).append("\" w:right=\"").append(doc.marginRight * 20)
                .append("\" w:bottom=\"").append(doc.marginBottom * 20).append("\" w:left=\"").append(doc.marginLeft * 20)
                .append("\" w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/>");
        if (doc.pageBorder > 0) {
            String val = new String[]{"single", "single", "double", "thick", "dashed", "dotted"}[Math.min(5, doc.pageBorder)];
            String col = String.format(java.util.Locale.ROOT, "%06X", doc.borderColor & 0xFFFFFF);
            sb.append("<w:pgBorders w:offsetFrom=\"page\">");
            for (String side : new String[]{"top", "left", "bottom", "right"}) {
                sb.append("<w:").append(side).append(" w:val=\"").append(val).append("\" w:sz=\"").append(doc.pageBorder == 3 ? 18 : 8)
                        .append("\" w:space=\"24\" w:color=\"").append(col).append("\"/>");
            }
            sb.append("</w:pgBorders>");
        }
        if (doc.lineNumbers) sb.append("<w:lnNumType w:countBy=\"1\" w:restart=\"continuous\"/>");
        if (doc.columns > 1) sb.append("<w:cols w:num=\"").append(doc.columns).append("\" w:space=\"720\"/>");
        sb.append("</w:sectPr></w:body></w:document>");
        return sb.toString();
    }

    private void appendTable(StringBuilder sb, java.util.List<DocModel.Para> rows) {
        int cols = 1;
        for (DocModel.Para r : rows) cols = Math.max(cols, cells(r).size());
        int[] widths = rows.get(0).colWidths;
        sb.append("<w:tbl><w:tblPr><w:tblW w:w=\"0\" w:type=\"auto\"/><w:tblBorders>");
        for (String side : new String[]{"top", "left", "bottom", "right", "insideH", "insideV"})
            sb.append("<w:").append(side).append(" w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"auto\"/>");
        sb.append("</w:tblBorders></w:tblPr><w:tblGrid>");
        int[] w = new int[cols];
        for (int c = 0; c < cols; c++) {
            w[c] = widths != null && c < widths.length && widths[c] > 0 ? widths[c] : 90;
            sb.append("<w:gridCol w:w=\"").append(w[c] * 20).append("\"/>");
        }
        sb.append("</w:tblGrid>");
        for (DocModel.Para r : rows) {
            sb.append("<w:tr>");
            java.util.List<java.util.List<DocModel.Run>> cs = cells(r);
            for (int c = 0; c < cols; c++) {
                sb.append("<w:tc><w:tcPr><w:tcW w:w=\"").append(w[c] * 20).append("\" w:type=\"dxa\"/></w:tcPr>");
                DocModel.Para cp = new DocModel.Para();
                cp.align = r.align;
                if (c < cs.size()) cp.runs.addAll(cs.get(c));
                appendPara(sb, cp, true);
                sb.append("</w:tc>");
            }
            sb.append("</w:tr>");
        }
        sb.append("</w:tbl><w:p/>");
    }

    /** Splits a table row paragraph into the runs of each cell (cells are separated by tab characters). */
    static java.util.List<java.util.List<DocModel.Run>> cells(DocModel.Para row) {
        java.util.List<java.util.List<DocModel.Run>> out = new java.util.ArrayList<>();
        java.util.List<DocModel.Run> cur = new java.util.ArrayList<>();
        for (DocModel.Run r : row.runs) {
            String t = r.text;
            int start = 0;
            for (int i = 0; i <= t.length(); i++) {
                if (i == t.length() || t.charAt(i) == '\t') {
                    if (i > start) {
                        DocModel.Run n = r.copyStyle();
                        n.text = t.substring(start, i);
                        cur.add(n);
                    }
                    if (i < t.length()) {
                        out.add(cur);
                        cur = new java.util.ArrayList<>();
                    }
                    start = i + 1;
                }
            }
        }
        out.add(cur);
        return out;
    }

    private void appendPara(StringBuilder sb, DocModel.Para p, boolean inCell) {
        if (p.pageBreak) {
            sb.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>");
            return;
        }
        sb.append("<w:p>");
        String jc = null;
        switch (p.align) {
            case DocModel.CENTER: jc = "center"; break;
            case DocModel.RIGHT: jc = "right"; break;
            case DocModel.JUSTIFY: jc = "both"; break;
            default:
        }
        StringBuilder pp = new StringBuilder();
        if (p.style != null && STYLE_DEFS.containsKey(p.style)) pp.append("<w:pStyle w:val=\"").append(p.style).append("\"/>");
        if (p.tocTab) pp.append("<w:tabs><w:tab w:val=\"right\" w:leader=\"dot\" w:pos=\"").append(Math.max(2000, tabPos)).append("\"/></w:tabs>");
        if (p.border) {
            pp.append("<w:pBdr>");
            for (String side : new String[]{"top", "left", "bottom", "right"})
                pp.append("<w:").append(side).append(" w:val=\"single\" w:sz=\"4\" w:space=\"1\" w:color=\"auto\"/>");
            pp.append("</w:pBdr>");
        }
        if (p.shade != 0) pp.append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"").append(String.format("%06X", p.shade & 0xFFFFFF)).append("\"/>");
        boolean lineSp = p.spacingPct > 0 && p.spacingPct != 100;
        if (lineSp || p.beforePt >= 0 || p.afterPt >= 0) {
            pp.append("<w:spacing");
            if (p.beforePt >= 0) pp.append(" w:before=\"").append(p.beforePt * 20).append("\"");
            if (p.afterPt >= 0) pp.append(" w:after=\"").append(p.afterPt * 20).append("\"");
            if (lineSp) pp.append(" w:line=\"").append(p.spacingPct * 240 / 100).append("\" w:lineRule=\"auto\"");
            pp.append("/>");
        }
        if (p.indentPt > 0 || p.rightPt > 0 || p.firstPt != 0) {
            pp.append("<w:ind w:left=\"").append(Math.max(0, p.indentPt) * 20).append("\"");
            if (p.rightPt > 0) pp.append(" w:right=\"").append(p.rightPt * 20).append("\"");
            if (p.firstPt > 0) pp.append(" w:firstLine=\"").append(p.firstPt * 20).append("\"");
            else if (p.firstPt < 0) pp.append(" w:hanging=\"").append(-p.firstPt * 20).append("\"");
            pp.append("/>");
        }
        if (jc != null) pp.append("<w:jc w:val=\"").append(jc).append("\"/>");
        if (p.markRev != 0) pp.append("<w:rPr><w:").append(p.markRev == 2 ? "del" : "ins").append(revAttributes(p.markBy)).append("/></w:rPr>");
        if (pp.length() > 0) sb.append("<w:pPr>").append(pp).append("</w:pPr>");
        if (p.image != null && p.image.data != null) appendImage(sb, p.image);
        String openBm = null;
        int openBmId = 0, openCm = -1;
        String openCmText = null;
        for (DocModel.Run r : splitFields(p.runs)) {
            if (r.text.isEmpty()) continue;
            if (!java.util.Objects.equals(openBm, r.bookmark)) {
                if (openBm != null) sb.append("<w:bookmarkEnd w:id=\"").append(openBmId).append("\"/>");
                openBm = r.bookmark;
                if (openBm != null) {
                    openBmId = ++bmCount;
                    sb.append("<w:bookmarkStart w:id=\"").append(openBmId).append("\" w:name=\"").append(XlsxWriter.xml(openBm)).append("\"/>");
                }
            }
            if (!java.util.Objects.equals(openCmText, r.comment)) {
                if (openCmText != null) sb.append("<w:commentRangeEnd w:id=\"").append(openCm).append("\"/><w:r><w:commentReference w:id=\"").append(openCm).append("\"/></w:r>");
                openCmText = r.comment;
                if (openCmText != null) {
                    openCm = comments.size();
                    comments.add(openCmText);
                    sb.append("<w:commentRangeStart w:id=\"").append(openCm).append("\"/>");
                }
            }
            if (r.foot != null) {
                boolean fn = r.footKind != 2;
                java.util.List<String> lst = fn ? footNotes : endNotes;
                lst.add(r.foot);
                openRev(sb, r);
                sb.append("<w:r><w:rPr><w:vertAlign w:val=\"superscript\"/></w:rPr><w:").append(fn ? "footnote" : "endnote")
                        .append("Reference w:id=\"").append(lst.size()).append("\"/></w:r>");
                closeRev(sb, r);
                continue;
            }
            String linkId = null;
            if (r.link != null && !r.link.isEmpty()) {
                if (r.link.startsWith("#")) {
                    sb.append("<w:hyperlink w:anchor=\"").append(XlsxWriter.xml(r.link.substring(1))).append("\">");
                } else {
                    linkId = "rIdLnk" + (++linkCount);
                    rels.add(new String[]{linkId, REL + "hyperlink", r.link, "1"});
                    sb.append("<w:hyperlink r:id=\"").append(linkId).append("\">");
                }
            }
            String instr = fieldInstruction(r.text);
            if (instr != null) sb.append("<w:fldSimple w:instr=\"").append(XlsxWriter.xml(instr)).append("\">");
            openRev(sb, r);
            sb.append("<w:r>");
            StringBuilder rp = new StringBuilder();
            if (r.font != null && !r.font.isEmpty()) {
                String fn = XlsxWriter.xml(r.font);
                rp.append("<w:rFonts w:ascii=\"").append(fn).append("\" w:hAnsi=\"").append(fn)
                        .append("\" w:cs=\"").append(fn).append("\"/>");
            }
            if (r.bold) rp.append("<w:b/>");
            if (r.italic) rp.append("<w:i/>");
            if (r.strike) rp.append("<w:strike/>");
            if (r.color != 0) rp.append("<w:color w:val=\"").append(String.format("%06X", r.color & 0xFFFFFF)).append("\"/>");
            if (r.sizePt > 0) rp.append("<w:sz w:val=\"").append(r.sizePt * 2).append("\"/>");
            if (r.underline) rp.append("<w:u w:val=\"").append(new String[]{"single", "double", "dotted", "dash", "wave", "thick"}[Math.max(0, Math.min(5, r.ulStyle))]).append("\"/>");
            if (r.highlight != 0) {
                rp.append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"")
                        .append(String.format("%06X", r.highlight & 0xFFFFFF)).append("\"/>");
            }
            if (r.script != 0) rp.append("<w:vertAlign w:val=\"").append(r.script > 0 ? "superscript" : "subscript").append("\"/>");
            if (rp.length() > 0) sb.append("<w:rPr>").append(rp).append("</w:rPr>");
            if (r.rev == 2) {
                int from = sb.length();
                appendText(sb, r.text);
                String t = sb.substring(from).replace("<w:t xml", "<w:delText xml").replace("</w:t>", "</w:delText>");
                sb.setLength(from);
                sb.append(t);
            } else {
                appendText(sb, r.text);
            }
            sb.append("</w:r>");
            closeRev(sb, r);
            if (instr != null) sb.append("</w:fldSimple>");
            if (r.link != null && !r.link.isEmpty()) sb.append("</w:hyperlink>");
        }
        if (openBm != null) sb.append("<w:bookmarkEnd w:id=\"").append(openBmId).append("\"/>");
        if (openCmText != null) sb.append("<w:commentRangeEnd w:id=\"").append(openCm).append("\"/><w:r><w:commentReference w:id=\"").append(openCm).append("\"/></w:r>");
        sb.append("</w:p>");
    }

    private void appendImage(StringBuilder sb, DocModel.Image im) {
        String ext = im.ext == null ? "png" : im.ext.toLowerCase(java.util.Locale.ROOT);
        if (ext.equals("jpeg")) ext = "jpg";
        if (!(ext.equals("png") || ext.equals("jpg") || ext.equals("gif"))) ext = "png";
        int n = ++imageCount;
        String name = "image" + n + "." + ext;
        media.add(im.data);
        mediaNames.add(name);
        mediaExts.add(ext);
        String id = "rIdImg" + n;
        rels.add(new String[]{id, REL + "image", "media/" + name, "0"});
        long cx = Math.max(1, im.wPt) * 12700L, cy = Math.max(1, im.hPt) * 12700L;
        String tag = im.floatSide != 0 ? "anchor" : "inline";
        sb.append("<w:r><w:drawing>");
        if (im.floatSide != 0) {
            sb.append("<wp:anchor distT=\"0\" distB=\"0\" distL=\"114300\" distR=\"114300\" simplePos=\"0\" relativeHeight=\"").append(n)
                    .append("\" behindDoc=\"0\" locked=\"0\" layoutInCell=\"1\" allowOverlap=\"1\"><wp:simplePos x=\"0\" y=\"0\"/>")
                    .append("<wp:positionH relativeFrom=\"margin\"><wp:align>").append(im.floatSide == 2 ? "right" : "left").append("</wp:align></wp:positionH>")
                    .append("<wp:positionV relativeFrom=\"paragraph\"><wp:posOffset>0</wp:posOffset></wp:positionV><wp:extent cx=\"").append(cx).append("\" cy=\"").append(cy).append("\"/>")
                    .append("<wp:effectExtent l=\"0\" t=\"0\" r=\"0\" b=\"0\"/><wp:wrapSquare wrapText=\"bothSides\"/>");
        } else {
            sb.append("<wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent cx=\"").append(cx).append("\" cy=\"").append(cy).append("\"/>");
        }
        sb.append("<wp:docPr id=\"").append(n).append("\" name=\"Picture ").append(n).append("\"/>")
                .append("<wp:cNvGraphicFramePr/>")
                .append("<a:graphic xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\"><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">")
                .append("<pic:pic xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:nvPicPr><pic:cNvPr id=\"").append(n).append("\" name=\"").append(name)
                .append("\"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip r:embed=\"").append(id).append("\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>")
                .append("<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"").append(cx).append("\" cy=\"").append(cy).append("\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr>")
                .append("</pic:pic></a:graphicData></a:graphic></wp:").append(tag).append("></w:drawing></w:r>");
    }

    /** Splits on tabs so they become real <w:tab/> elements. */
    private int revCount;

    private String revAttributes(String author) {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return " w:id=\"" + (1000 + revCount++) + "\" w:author=\"" + XlsxWriter.xml(author == null ? "OfficeLite" : author)
                + "\" w:date=\"" + f.format(new java.util.Date()) + "\"";
    }

    private void openRev(StringBuilder sb, DocModel.Run r) {
        if (r.rev != 0) sb.append("<w:").append(r.rev == 2 ? "del" : "ins").append(revAttributes(r.revBy)).append('>');
    }

    private void closeRev(StringBuilder sb, DocModel.Run r) {
        if (r.rev != 0) sb.append("</w:").append(r.rev == 2 ? "del" : "ins").append('>');
    }

    private static String language(DocModel doc) {
        if (doc.lang == null) return "";
        if (doc.lang.equals("none")) return "<w:noProof/>";
        return "<w:lang w:val=\"" + XlsxWriter.xml(doc.lang) + "\"/>";
    }

    private static String protection(DocModel doc) {
        if (doc.protectEdit == null) return "";
        StringBuilder sb = new StringBuilder("<w:documentProtection w:edit=\"").append(XlsxWriter.xml(doc.protectEdit)).append("\" w:enforcement=\"1\"");
        if (doc.protectHash != null) {
            sb.append(" w:cryptProviderType=\"").append(doc.protectSid >= 12 ? "rsaAES" : "rsaFull")
                    .append("\" w:cryptAlgorithmClass=\"hash\" w:cryptAlgorithmType=\"typeAny\" w:cryptAlgorithmSid=\"").append(doc.protectSid)
                    .append("\" w:cryptSpinCount=\"").append(doc.protectSpin)
                    .append("\" w:hash=\"").append(doc.protectHash).append("\" w:salt=\"").append(doc.protectSalt).append("\"");
        }
        return sb.append("/>").toString();
    }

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
