package com.officelite.app.core;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Writes a Deck as a valid 16:9 .pptx (PresentationML) using only java.util.zip. */
public class PptxWriter {

    private static final String A = "http://schemas.openxmlformats.org/drawingml/2006/main";
    private static final String R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String P = "http://schemas.openxmlformats.org/presentationml/2006/main";
    private static final String HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";
    private static final String NSALL = " xmlns:a=\"" + A + "\" xmlns:r=\"" + R + "\" xmlns:p=\"" + P + "\"";
    private static final String GROUP = "<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>"
            + "<p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/><a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>";
    private static final String REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships";
    private static final String REL_T = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";

    public void write(Deck deck, OutputStream out) throws IOException {
        int n = deck.slides.size();
        ZipOutputStream zip = new ZipOutputStream(out);

        StringBuilder ct = new StringBuilder(HEAD);
        ct.append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
                .append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
                .append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
                .append("<Override PartName=\"/ppt/presentation.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml\"/>")
                .append("<Override PartName=\"/ppt/slideMasters/slideMaster1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml\"/>")
                .append("<Override PartName=\"/ppt/slideLayouts/slideLayout1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml\"/>")
                .append("<Override PartName=\"/ppt/theme/theme1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.theme+xml\"/>");
        for (int i = 1; i <= n; i++) {
            ct.append("<Override PartName=\"/ppt/slides/slide").append(i)
                    .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>");
        }
        ct.append("</Types>");
        put(zip, "[Content_Types].xml", ct.toString());

        put(zip, "_rels/.rels", rels(new String[][]{{"rId1", "officeDocument", "ppt/presentation.xml"}}));

        StringBuilder pres = new StringBuilder(HEAD);
        pres.append("<p:presentation").append(NSALL).append(">")
                .append("<p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rId1\"/></p:sldMasterIdLst><p:sldIdLst>");
        for (int i = 1; i <= n; i++) {
            pres.append("<p:sldId id=\"").append(255 + i).append("\" r:id=\"rId").append(i + 1).append("\"/>");
        }
        pres.append("</p:sldIdLst><p:sldSz cx=\"12192000\" cy=\"6858000\"/><p:notesSz cx=\"6858000\" cy=\"9144000\"/></p:presentation>");
        put(zip, "ppt/presentation.xml", pres.toString());

        String[][] prels = new String[n + 2][];
        prels[0] = new String[]{"rId1", "slideMaster", "slideMasters/slideMaster1.xml"};
        for (int i = 1; i <= n; i++) {
            prels[i] = new String[]{"rId" + (i + 1), "slide", "slides/slide" + i + ".xml"};
        }
        prels[n + 1] = new String[]{"rId" + (n + 2), "theme", "theme/theme1.xml"};
        put(zip, "ppt/_rels/presentation.xml.rels", rels(prels));

        put(zip, "ppt/slideMasters/slideMaster1.xml", master());
        put(zip, "ppt/slideMasters/_rels/slideMaster1.xml.rels", rels(new String[][]{
                {"rId1", "slideLayout", "../slideLayouts/slideLayout1.xml"},
                {"rId2", "theme", "../theme/theme1.xml"}}));
        put(zip, "ppt/slideLayouts/slideLayout1.xml", layout());
        put(zip, "ppt/slideLayouts/_rels/slideLayout1.xml.rels", rels(new String[][]{
                {"rId1", "slideMaster", "../slideMasters/slideMaster1.xml"}}));
        put(zip, "ppt/theme/theme1.xml", theme());

        for (int i = 1; i <= n; i++) {
            put(zip, "ppt/slides/slide" + i + ".xml", slide(deck.slides.get(i - 1)));
            put(zip, "ppt/slides/_rels/slide" + i + ".xml.rels", rels(new String[][]{
                    {"rId1", "slideLayout", "../slideLayouts/slideLayout1.xml"}}));
        }
        zip.finish();
    }

    private void put(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private String rels(String[][] items) {
        StringBuilder sb = new StringBuilder(HEAD);
        sb.append("<Relationships xmlns=\"").append(REL_NS).append("\">");
        for (String[] it : items) {
            sb.append("<Relationship Id=\"").append(it[0]).append("\" Type=\"").append(REL_T).append(it[1])
                    .append("\" Target=\"").append(it[2]).append("\"/>");
        }
        return sb.append("</Relationships>").toString();
    }

    private String hex(int rgb) {
        return String.format("%06X", rgb & 0xFFFFFF);
    }

    private String slide(Deck.Slide s) {
        StringBuilder sb = new StringBuilder(HEAD);
        sb.append("<p:sld").append(NSALL).append("><p:cSld>")
                .append("<p:bg><p:bgPr><a:solidFill><a:srgbClr val=\"").append(hex(s.bgColor))
                .append("\"/></a:solidFill><a:effectLst/></p:bgPr></p:bg>")
                .append("<p:spTree>").append(GROUP);

        // title
        sb.append("<p:sp><p:nvSpPr><p:cNvPr id=\"2\" name=\"Title 1\"/><p:cNvSpPr><a:spLocks noGrp=\"1\"/></p:cNvSpPr>")
                .append("<p:nvPr><p:ph type=\"title\"/></p:nvPr></p:nvSpPr>")
                .append("<p:spPr><a:xfrm><a:off x=\"838200\" y=\"365125\"/><a:ext cx=\"10515600\" cy=\"1325563\"/></a:xfrm></p:spPr>")
                .append("<p:txBody><a:bodyPr anchor=\"ctr\"><a:normAutofit/></a:bodyPr><a:lstStyle/>")
                .append("<a:p><a:r><a:rPr lang=\"en-US\" sz=\"4000\" b=\"1\"><a:solidFill><a:srgbClr val=\"")
                .append(hex(s.titleColor)).append("\"/></a:solidFill></a:rPr><a:t>")
                .append(XlsxWriter.xml(s.title)).append("</a:t></a:r></a:p></p:txBody></p:sp>");

        // body
        sb.append("<p:sp><p:nvSpPr><p:cNvPr id=\"3\" name=\"Content Placeholder 2\"/><p:cNvSpPr><a:spLocks noGrp=\"1\"/></p:cNvSpPr>")
                .append("<p:nvPr><p:ph idx=\"1\"/></p:nvPr></p:nvSpPr>")
                .append("<p:spPr><a:xfrm><a:off x=\"838200\" y=\"1825625\"/><a:ext cx=\"10515600\" cy=\"4351338\"/></a:xfrm></p:spPr>")
                .append("<p:txBody><a:bodyPr><a:normAutofit/></a:bodyPr><a:lstStyle/>");
        String[] lines = s.body.split("\n", -1);
        for (String raw : lines) {
            int lvl = 0;
            String line = raw;
            while (line.startsWith("\t") || line.startsWith("  ")) {
                line = line.startsWith("\t") ? line.substring(1) : line.substring(2);
                lvl++;
            }
            lvl = Math.min(lvl, 4);
            if (line.startsWith("• ") || line.startsWith("- ") || line.startsWith("* ")) line = line.substring(2);
            sb.append("<a:p><a:pPr marL=\"").append(342900 + 342900 * lvl).append("\" indent=\"-342900\"");
            if (lvl > 0) sb.append(" lvl=\"").append(lvl).append("\"");
            sb.append("><a:buFont typeface=\"Arial\"/><a:buChar char=\"&#8226;\"/></a:pPr>");
            if (line.isEmpty()) {
                sb.append("<a:endParaRPr lang=\"en-US\" sz=\"2400\"/>");
            } else {
                sb.append("<a:r><a:rPr lang=\"en-US\" sz=\"2400\"><a:solidFill><a:srgbClr val=\"")
                        .append(hex(s.bodyColor)).append("\"/></a:solidFill></a:rPr><a:t>")
                        .append(XlsxWriter.xml(line)).append("</a:t></a:r>");
            }
            sb.append("</a:p>");
        }
        sb.append("</p:txBody></p:sp>");

        sb.append("</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>");
        return sb.toString();
    }

    private String master() {
        return HEAD + "<p:sldMaster" + NSALL + "><p:cSld><p:bg><p:bgRef idx=\"1001\"><a:schemeClr val=\"bg1\"/></p:bgRef></p:bg>"
                + "<p:spTree>" + GROUP + "</p:spTree></p:cSld>"
                + "<p:clrMap bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\" accent2=\"accent2\" accent3=\"accent3\""
                + " accent4=\"accent4\" accent5=\"accent5\" accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\"/>"
                + "<p:sldLayoutIdLst><p:sldLayoutId id=\"2147483649\" r:id=\"rId1\"/></p:sldLayoutIdLst></p:sldMaster>";
    }

    private String layout() {
        return HEAD + "<p:sldLayout" + NSALL + " type=\"obj\" preserve=\"1\"><p:cSld name=\"Title and Content\"><p:spTree>" + GROUP
                + "<p:sp><p:nvSpPr><p:cNvPr id=\"2\" name=\"Title 1\"/><p:cNvSpPr><a:spLocks noGrp=\"1\"/></p:cNvSpPr><p:nvPr><p:ph type=\"title\"/></p:nvPr></p:nvSpPr>"
                + "<p:spPr><a:xfrm><a:off x=\"838200\" y=\"365125\"/><a:ext cx=\"10515600\" cy=\"1325563\"/></a:xfrm></p:spPr>"
                + "<p:txBody><a:bodyPr/><a:lstStyle/><a:p><a:r><a:rPr lang=\"en-US\"/><a:t>Click to edit title</a:t></a:r></a:p></p:txBody></p:sp>"
                + "<p:sp><p:nvSpPr><p:cNvPr id=\"3\" name=\"Content Placeholder 2\"/><p:cNvSpPr><a:spLocks noGrp=\"1\"/></p:cNvSpPr><p:nvPr><p:ph idx=\"1\"/></p:nvPr></p:nvSpPr>"
                + "<p:spPr><a:xfrm><a:off x=\"838200\" y=\"1825625\"/><a:ext cx=\"10515600\" cy=\"4351338\"/></a:xfrm></p:spPr>"
                + "<p:txBody><a:bodyPr/><a:lstStyle/><a:p><a:pPr lvl=\"0\"/><a:r><a:rPr lang=\"en-US\"/><a:t>Click to edit text</a:t></a:r></a:p></p:txBody></p:sp>"
                + "</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>";
    }

    private String theme() {
        String fill3 = "<a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill>";
        String ln = "<a:ln w=\"6350\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:ln>";
        String eff = "<a:effectStyle><a:effectLst/></a:effectStyle>";
        return HEAD + "<a:theme xmlns:a=\"" + A + "\" name=\"Office Theme\"><a:themeElements>"
                + "<a:clrScheme name=\"Office\"><a:dk1><a:sysClr val=\"windowText\" lastClr=\"000000\"/></a:dk1>"
                + "<a:lt1><a:sysClr val=\"window\" lastClr=\"FFFFFF\"/></a:lt1><a:dk2><a:srgbClr val=\"44546A\"/></a:dk2>"
                + "<a:lt2><a:srgbClr val=\"E7E6E6\"/></a:lt2><a:accent1><a:srgbClr val=\"4472C4\"/></a:accent1>"
                + "<a:accent2><a:srgbClr val=\"ED7D31\"/></a:accent2><a:accent3><a:srgbClr val=\"A5A5A5\"/></a:accent3>"
                + "<a:accent4><a:srgbClr val=\"FFC000\"/></a:accent4><a:accent5><a:srgbClr val=\"5B9BD5\"/></a:accent5>"
                + "<a:accent6><a:srgbClr val=\"70AD47\"/></a:accent6><a:hlink><a:srgbClr val=\"0563C1\"/></a:hlink>"
                + "<a:folHlink><a:srgbClr val=\"954F72\"/></a:folHlink></a:clrScheme>"
                + "<a:fontScheme name=\"Office\"><a:majorFont><a:latin typeface=\"Calibri Light\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/></a:majorFont>"
                + "<a:minorFont><a:latin typeface=\"Calibri\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/></a:minorFont></a:fontScheme>"
                + "<a:fmtScheme name=\"Office\"><a:fillStyleLst>" + fill3 + fill3 + fill3 + "</a:fillStyleLst>"
                + "<a:lnStyleLst>" + ln + ln + ln + "</a:lnStyleLst>"
                + "<a:effectStyleLst>" + eff + eff + eff + "</a:effectStyleLst>"
                + "<a:bgFillStyleLst>" + fill3 + fill3 + fill3 + "</a:bgFillStyleLst></a:fmtScheme>"
                + "</a:themeElements></a:theme>";
    }
}
