package com.officelite.app.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Writes the embedded charts of a workbook as native xlsx drawing + chart parts. */
final class FloatXlsx {
    private FloatXlsx() {
    }

    private static final String HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";
    private static final String[] PALETTE = {"4472C4", "ED7D31", "A5A5A5", "FFC000", "5B9BD5", "70AD47", "264478", "9E480E", "636363", "997300"};
    private static final long PX = 9525;

    private static String x(String s) {
        return XlsxWriter.xml(s);
    }

    private static String num(double d) {
        if (d == Math.rint(d) && Math.abs(d) < 1e15) return String.valueOf((long) d);
        return String.valueOf(d);
    }

    static int chartCounter;

    static void add(Workbook wb, List<String> names, XlsxParts parts) {
        int drawing = 0, chartNo = 0;
        for (int si = 0; si < wb.sheets.size(); si++) {
            Sheet sh = wb.sheets.get(si);
            List<FloatObj> charts = new ArrayList<>();
            for (FloatObj o : sh.floats) if (o.kind == FloatObj.CHART && !o.cats.isEmpty() && !o.data.isEmpty()) charts.add(o);
            if (charts.isEmpty()) continue;
            drawing++;
            StringBuilder dr = new StringBuilder(HEAD);
            dr.append("<xdr:wsDr xmlns:xdr=\"http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing\" ")
                    .append("xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" ")
                    .append("xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" ")
                    .append("xmlns:c=\"http://schemas.openxmlformats.org/drawingml/2006/chart\">");
            List<String[]> rels = new ArrayList<>();
            int id = 1;
            for (FloatObj o : charts) {
                chartNo++;
                id++;
                String rid = "rId" + (rels.size() + 1);
                rels.add(new String[]{rid, XlsxParts.REL + "chart", "../charts/chart" + chartNo + ".xml"});
                parts.file("xl/charts/chart" + chartNo + ".xml", chartXml(o, names.get(si)),
                        "application/vnd.openxmlformats-officedocument.drawingml.chart+xml");
                long cx = Math.round(o.w * PX), cy = Math.round(o.h * PX);
                dr.append("<xdr:oneCellAnchor><xdr:from><xdr:col>").append(o.col).append("</xdr:col><xdr:colOff>").append(Math.round(o.offX * PX))
                        .append("</xdr:colOff><xdr:row>").append(o.row).append("</xdr:row><xdr:rowOff>").append(Math.round(o.offY * PX))
                        .append("</xdr:rowOff></xdr:from><xdr:ext cx=\"").append(cx).append("\" cy=\"").append(cy).append("\"/>")
                        .append("<xdr:graphicFrame macro=\"\"><xdr:nvGraphicFramePr><xdr:cNvPr id=\"").append(id).append("\" name=\"").append(x(o.name.isEmpty() ? "Chart " + id : o.name))
                        .append("\"/><xdr:cNvGraphicFramePr/></xdr:nvGraphicFramePr><xdr:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"").append(cx).append("\" cy=\"").append(cy)
                        .append("\"/></xdr:xfrm><a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/chart\"><c:chart r:id=\"")
                        .append(rid).append("\"/></a:graphicData></a:graphic></xdr:graphicFrame><xdr:clientData/></xdr:oneCellAnchor>");
            }
            dr.append("</xdr:wsDr>");
            parts.file("xl/drawings/drawing" + drawing + ".xml", dr.toString(), "application/vnd.openxmlformats-officedocument.drawing+xml");
            parts.files.put("xl/drawings/_rels/drawing" + drawing + ".xml.rels", XlsxParts.relsXml(rels));
            String sid = parts.sheetRel(si, XlsxParts.REL + "drawing", "../drawings/drawing" + drawing + ".xml");
            parts.tail(si, "<drawing r:id=\"" + sid + "\"/>");
        }
    }

    private static String ref(String sheet, int[] r) {
        String a = Sheet.cellRef(r[0], r[1]), b = Sheet.cellRef(r[2], r[3]);
        return "'" + sheet.replace("'", "''") + "'!" + abs(a) + (a.equals(b) ? "" : ":" + abs(b));
    }

    private static String abs(String cell) {
        int i = 0;
        while (i < cell.length() && Character.isLetter(cell.charAt(i))) i++;
        return "$" + cell.substring(0, i) + "$" + cell.substring(i);
    }

    private static void strPts(StringBuilder sb, List<String> l) {
        sb.append("<c:ptCount val=\"").append(l.size()).append("\"/>");
        for (int i = 0; i < l.size(); i++) sb.append("<c:pt idx=\"").append(i).append("\"><c:v>").append(x(l.get(i))).append("</c:v></c:pt>");
    }

    private static void numPts(StringBuilder sb, double[] d, int n) {
        sb.append("<c:ptCount val=\"").append(n).append("\"/>");
        for (int i = 0; i < n; i++) {
            if (i < d.length && !Double.isNaN(d[i]) && !Double.isInfinite(d[i])) sb.append("<c:pt idx=\"").append(i).append("\"><c:v>").append(num(d[i])).append("</c:v></c:pt>");
        }
    }

    private static String chartXml(FloatObj o, String sheetName) {
        int type = o.ctype;
        StringBuilder sb = new StringBuilder(HEAD);
        sb.append("<c:chartSpace xmlns:c=\"http://schemas.openxmlformats.org/drawingml/2006/chart\" xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" ")
                .append("xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><c:roundedCorners val=\"0\"/><c:chart>");
        if (!o.title.isEmpty()) {
            sb.append("<c:title><c:tx><c:rich><a:bodyPr/><a:p><a:r><a:t>").append(x(o.title)).append("</a:t></a:r></a:p></c:rich></c:tx><c:overlay val=\"0\"/></c:title>");
        }
        sb.append("<c:autoTitleDeleted val=\"").append(o.title.isEmpty() ? 1 : 0).append("\"/><c:plotArea><c:layout/>");
        int n = o.cats.size();
        int nSer = type == 4 ? 1 : o.data.size();
        StringBuilder ser = new StringBuilder();
        for (int s = 0; s < nSer; s++) {
            ser.append("<c:ser><c:idx val=\"").append(s).append("\"/><c:order val=\"").append(s).append("\"/><c:tx><c:v>")
                    .append(x(s < o.series.size() ? o.series.get(s) : "Series " + (s + 1))).append("</c:v></c:tx>");
            String fill = "<a:solidFill><a:srgbClr val=\"" + PALETTE[s % PALETTE.length] + "\"/></a:solidFill>";
            if (type == 3) {
                ser.append("<c:spPr><a:ln w=\"28575\" cap=\"rnd\">").append(fill).append("<a:round/></a:ln></c:spPr><c:marker><c:symbol val=\"circle\"/><c:size val=\"5\"/><c:spPr>")
                        .append(fill).append("</c:spPr></c:marker>");
            } else if (type == 4) {
                // one color per slice
            } else {
                ser.append("<c:spPr>").append(fill).append("</c:spPr><c:invertIfNegative val=\"0\"/>");
            }
            if (type == 4) {
                for (int i = 0; i < n; i++) {
                    ser.append("<c:dPt><c:idx val=\"").append(i).append("\"/><c:bubble3D val=\"0\"/><c:spPr><a:solidFill><a:srgbClr val=\"")
                            .append(PALETTE[i % PALETTE.length]).append("\"/></a:solidFill></c:spPr></c:dPt>");
                }
            }
            // categories
            if (o.catRange != null) {
                ser.append("<c:cat><c:strRef><c:f>").append(x(ref(sheetName, o.catRange))).append("</c:f><c:strCache>");
                strPts(ser, o.cats);
                ser.append("</c:strCache></c:strRef></c:cat>");
            } else {
                ser.append("<c:cat><c:strLit>");
                strPts(ser, o.cats);
                ser.append("</c:strLit></c:cat>");
            }
            int[] vr = s < o.valRanges.size() ? o.valRanges.get(s) : null;
            if (vr != null) {
                ser.append("<c:val><c:numRef><c:f>").append(x(ref(sheetName, vr))).append("</c:f><c:numCache><c:formatCode>General</c:formatCode>");
                numPts(ser, o.data.get(s), n);
                ser.append("</c:numCache></c:numRef></c:val>");
            } else {
                ser.append("<c:val><c:numLit><c:formatCode>General</c:formatCode>");
                numPts(ser, o.data.get(s), n);
                ser.append("</c:numLit></c:val>");
            }
            if (type == 3) ser.append("<c:smooth val=\"0\"/>");
            ser.append("</c:ser>");
        }
        String axes = "<c:axId val=\"111111\"/><c:axId val=\"222222\"/>";
        if (type == 0 || type == 1 || type == 2) {
            boolean horiz = type == 2, stacked = type == 1;
            sb.append("<c:barChart><c:barDir val=\"").append(horiz ? "bar" : "col").append("\"/><c:grouping val=\"").append(stacked ? "stacked" : "clustered")
                    .append("\"/><c:varyColors val=\"0\"/>").append(ser).append("<c:gapWidth val=\"150\"/>");
            if (stacked) sb.append("<c:overlap val=\"100\"/>");
            sb.append(axes).append("</c:barChart>");
            axes(sb, horiz);
        } else if (type == 3) {
            sb.append("<c:lineChart><c:grouping val=\"standard\"/><c:varyColors val=\"0\"/>").append(ser).append("<c:marker val=\"1\"/>").append(axes).append("</c:lineChart>");
            axes(sb, false);
        } else {
            sb.append("<c:pieChart><c:varyColors val=\"1\"/>").append(ser).append("<c:firstSliceAng val=\"0\"/></c:pieChart>");
        }
        sb.append("</c:plotArea>");
        if (nSer > 1 || type == 4) sb.append("<c:legend><c:legendPos val=\"b\"/><c:overlay val=\"0\"/></c:legend>");
        sb.append("<c:plotVisOnly val=\"1\"/><c:dispBlanksAs val=\"gap\"/></c:chart></c:chartSpace>");
        return sb.toString();
    }

    private static void axes(StringBuilder sb, boolean horiz) {
        sb.append("<c:catAx><c:axId val=\"111111\"/><c:scaling><c:orientation val=\"").append(horiz ? "maxMin" : "minMax").append("\"/></c:scaling><c:delete val=\"0\"/><c:axPos val=\"")
                .append(horiz ? "l" : "b").append("\"/><c:numFmt formatCode=\"General\" sourceLinked=\"0\"/><c:majorTickMark val=\"out\"/><c:minorTickMark val=\"none\"/>")
                .append("<c:tickLblPos val=\"nextTo\"/><c:crossAx val=\"222222\"/><c:crosses val=\"autoZero\"/><c:auto val=\"1\"/><c:lblAlgn val=\"ctr\"/><c:lblOffset val=\"100\"/><c:noMultiLvlLbl val=\"0\"/></c:catAx>");
        sb.append("<c:valAx><c:axId val=\"222222\"/><c:scaling><c:orientation val=\"minMax\"/></c:scaling><c:delete val=\"0\"/><c:axPos val=\"").append(horiz ? "b" : "l")
                .append("\"/><c:majorGridlines/><c:numFmt formatCode=\"General\" sourceLinked=\"0\"/><c:majorTickMark val=\"out\"/><c:minorTickMark val=\"none\"/>")
                .append("<c:tickLblPos val=\"nextTo\"/><c:crossAx val=\"111111\"/><c:crosses val=\"").append(horiz ? "max" : "autoZero").append("\"/><c:crossBetween val=\"between\"/></c:valAx>");
    }
}
