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

    private static String hex6(int argb) {
        return String.format(java.util.Locale.ROOT, "%06X", argb & 0xFFFFFF);
    }

    static void add(Workbook wb, List<String> names, XlsxParts parts) {
        int drawing = 0, chartNo = 0;
        for (int si = 0; si < wb.sheets.size(); si++) {
            Sheet sh = wb.sheets.get(si);
            List<FloatObj> charts = new ArrayList<>();
            for (FloatObj o : sh.floats) if (o.kind == FloatObj.CHART && !o.cats.isEmpty() && !o.data.isEmpty()) charts.add(o);
            List<FloatObj> shapes = new ArrayList<>();
            for (FloatObj o : sh.floats) if (o.kind == FloatObj.SHAPE) shapes.add(o);
            if (charts.isEmpty() && shapes.isEmpty()) {
                sparks(sh, names.get(si), si, parts);
                continue;
            }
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
            for (FloatObj o : shapes) {
                id++;
                long cx = Math.round(o.w * PX), cy = Math.round(o.h * PX);
                String geom = o.shape == FloatObj.S_ROUND ? "roundRect" : o.shape == FloatObj.S_ELLIPSE ? "ellipse"
                        : o.shape == FloatObj.S_TRIANGLE ? "triangle" : o.shape == FloatObj.S_LINE || o.shape == FloatObj.S_ARROW ? "line" : "rect";
                boolean line = o.shape == FloatObj.S_LINE || o.shape == FloatObj.S_ARROW;
                dr.append("<xdr:oneCellAnchor><xdr:from><xdr:col>").append(o.col).append("</xdr:col><xdr:colOff>").append(Math.round(o.offX * PX))
                        .append("</xdr:colOff><xdr:row>").append(o.row).append("</xdr:row><xdr:rowOff>").append(Math.round(o.offY * PX))
                        .append("</xdr:rowOff></xdr:from><xdr:ext cx=\"").append(cx).append("\" cy=\"").append(cy).append("\"/>")
                        .append("<xdr:sp macro=\"\" textlink=\"\"><xdr:nvSpPr><xdr:cNvPr id=\"").append(id).append("\" name=\"")
                        .append(x(o.name.isEmpty() ? "Shape " + id : o.name)).append("\"/><xdr:cNvSpPr").append(o.shape == FloatObj.S_TEXTBOX ? " txBox=\"1\"" : "")
                        .append("/></xdr:nvSpPr><xdr:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"").append(cx).append("\" cy=\"").append(cy)
                        .append("\"/></a:xfrm><a:prstGeom prst=\"").append(geom).append("\"><a:avLst/></a:prstGeom>");
                if (o.fill == 0 || line) dr.append("<a:noFill/>");
                else dr.append("<a:solidFill><a:srgbClr val=\"").append(hex6(o.fill)).append("\"/></a:solidFill>");
                if (o.stroke == 0) dr.append("<a:ln><a:noFill/></a:ln>");
                else {
                    dr.append("<a:ln w=\"").append(o.strokeW * 12700L).append("\"><a:solidFill><a:srgbClr val=\"").append(hex6(o.stroke)).append("\"/></a:solidFill>");
                    if (o.shape == FloatObj.S_ARROW) dr.append("<a:tailEnd type=\"triangle\"/>");
                    dr.append("</a:ln>");
                }
                dr.append("</xdr:spPr>");
                if (!line) {
                    dr.append("<xdr:txBody><a:bodyPr vertOverflow=\"clip\" wrap=\"square\" anchor=\"ctr\"/><a:lstStyle/><a:p><a:pPr algn=\"")
                            .append(o.textAlign == 0 ? "l" : o.textAlign == 2 ? "r" : "ctr").append("\"/><a:r><a:rPr lang=\"en-US\" sz=\"").append(o.textSize * 100)
                            .append("\"").append(o.textBold ? " b=\"1\"" : "").append("><a:solidFill><a:srgbClr val=\"").append(hex6(o.textColor))
                            .append("\"/></a:solidFill></a:rPr><a:t>").append(x(o.text)).append("</a:t></a:r></a:p></xdr:txBody>");
                }
                dr.append("</xdr:sp><xdr:clientData/></xdr:oneCellAnchor>");
            }
            dr.append("</xdr:wsDr>");
            parts.file("xl/drawings/drawing" + drawing + ".xml", dr.toString(), "application/vnd.openxmlformats-officedocument.drawing+xml");
            parts.files.put("xl/drawings/_rels/drawing" + drawing + ".xml.rels", XlsxParts.relsXml(rels));
            String sid = parts.sheetRel(si, XlsxParts.REL + "drawing", "../drawings/drawing" + drawing + ".xml");
            parts.tail(si, "<drawing r:id=\"" + sid + "\"/>");
            sparks(sh, names.get(si), si, parts);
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

    private static String hex(int argb) {
        return String.format(Locale.US, "%08X", argb);
    }

    private static String plain(int argb) {
        return String.format(Locale.US, "%06X", argb & 0xFFFFFF);
    }

    private static String sheetRef(String sheet, int[] r) {
        String a = Sheet.cellRef(r[0], r[1]), b = Sheet.cellRef(r[2], r[3]);
        return "'" + sheet.replace("'", "''") + "'!" + a + (a.equals(b) ? "" : ":" + b);
    }

    /** Native sparklines (x14 extension of the worksheet). */
    private static void sparks(Sheet sh, String sheetName, int si, XlsxParts parts) {
        if (sh.sparklines.isEmpty()) return;
        StringBuilder sb = new StringBuilder("<extLst><ext uri=\"{05C60535-1F16-4fd2-B633-F4F36F0B64E0}\" xmlns:x14=\"http://schemas.microsoft.com/office/spreadsheetml/2009/9/main\">")
                .append("<x14:sparklineGroups xmlns:xm=\"http://schemas.microsoft.com/office/excel/2006/main\">");
        int groups = 0;
        for (Sparkline sp : sh.sparklines) {
            StringBuilder items = new StringBuilder();
            String dsn = sp.dataSheet.isEmpty() ? sheetName : sp.dataSheet;
            for (int r = sp.loc[0]; r <= sp.loc[2]; r++) {
                for (int c = sp.loc[1]; c <= sp.loc[3]; c++) {
                    int[] rg = sp.rangeFor(r, c);
                    if (rg == null) continue;
                    items.append("<x14:sparkline><xm:f>").append(x(sheetRef(dsn, rg))).append("</xm:f><xm:sqref>").append(Sheet.cellRef(r, c)).append("</xm:sqref></x14:sparkline>");
                }
            }
            if (items.length() == 0) continue;
            groups++;
            sb.append("<x14:sparklineGroup");
            if (sp.type == Sparkline.COLUMN) sb.append(" type=\"column\"");
            else if (sp.type == Sparkline.WINLOSS) sb.append(" type=\"stacked\"");
            sb.append(" displayEmptyCellsAs=\"gap\"");
            if (sp.type == Sparkline.LINE) sb.append(" lineWeight=\"1.5\"");
            if (sp.markers) sb.append(" markers=\"1\"");
            if (sp.high) sb.append(" high=\"1\"");
            if (sp.low) sb.append(" low=\"1\"");
            if (sp.first) sb.append(" first=\"1\"");
            if (sp.last) sb.append(" last=\"1\"");
            if (sp.negative) sb.append(" negative=\"1\"");
            if (sp.sameScale) sb.append(" minAxisType=\"group\" maxAxisType=\"group\"");
            sb.append("><x14:colorSeries rgb=\"").append(hex(sp.color)).append("\"/><x14:colorNegative rgb=\"").append(hex(sp.negColor))
                    .append("\"/><x14:colorAxis rgb=\"FF000000\"/><x14:colorMarkers rgb=\"").append(hex(sp.color)).append("\"/><x14:colorFirst rgb=\"").append(hex(sp.markColor))
                    .append("\"/><x14:colorLast rgb=\"").append(hex(sp.markColor)).append("\"/><x14:colorHigh rgb=\"").append(hex(sp.markColor))
                    .append("\"/><x14:colorLow rgb=\"").append(hex(sp.markColor)).append("\"/><x14:sparklines>").append(items).append("</x14:sparklines></x14:sparklineGroup>");
        }
        if (groups == 0) return;
        sb.append("</x14:sparklineGroups></ext></extLst>");
        parts.tail(si, sb.toString());
    }

    // ---------------- chart part ----------------

    private static String fillOf(int s, FloatObj.SeriesOpt so) {
        return "<a:solidFill><a:srgbClr val=\"" + (so.color != 0 ? plain(so.color) : PALETTE[s % PALETTE.length]) + "\"/></a:solidFill>";
    }

    private static String richTitle(String t, boolean rotate) {
        return "<c:title><c:tx><c:rich><a:bodyPr" + (rotate ? " rot=\"-5400000\" vert=\"horz\"" : "") + "/><a:p><a:r><a:t>" + x(t) + "</a:t></a:r></a:p></c:rich></c:tx><c:overlay val=\"0\"/></c:title>";
    }

    private static String dLbls(boolean pie) {
        return "<c:dLbls><c:showLegendKey val=\"0\"/><c:showVal val=\"1\"/><c:showCatName val=\"0\"/><c:showSerName val=\"0\"/><c:showPercent val=\""
                + (pie ? 1 : 0) + "\"/><c:showBubbleSize val=\"0\"/></c:dLbls>";
    }

    private static String trendline(FloatObj.SeriesOpt so, int n) {
        String kind;
        switch (so.trend) {
            case ChartMath.T_LINEAR: kind = "linear"; break;
            case ChartMath.T_EXP: kind = "exp"; break;
            case ChartMath.T_POLY: kind = "poly"; break;
            case ChartMath.T_MOVING: kind = "movingAvg"; break;
            case ChartMath.T_LOG: kind = "log"; break;
            case ChartMath.T_POWER: kind = "power"; break;
            default: return "";
        }
        StringBuilder sb = new StringBuilder("<c:trendline><c:spPr><a:ln w=\"19050\"><a:solidFill><a:srgbClr val=\"595959\"/></a:solidFill><a:prstDash val=\"dash\"/></a:ln></c:spPr><c:trendlineType val=\"")
                .append(kind).append("\"/>");
        if (so.trend == ChartMath.T_POLY) sb.append("<c:order val=\"").append(Math.max(2, Math.min(6, so.trendN))).append("\"/>");
        if (so.trend == ChartMath.T_MOVING) sb.append("<c:period val=\"").append(Math.max(2, Math.min(Math.max(2, n - 1), so.trendN))).append("\"/>");
        sb.append("<c:dispRSqr val=\"").append(so.trendEq ? 1 : 0).append("\"/><c:dispEq val=\"").append(so.trendEq ? 1 : 0).append("\"/></c:trendline>");
        return sb.toString();
    }

    private static String errBars(FloatObj.SeriesOpt so, boolean scatter) {
        String kind;
        switch (so.errType) {
            case ChartMath.E_FIXED: kind = "fixedVal"; break;
            case ChartMath.E_PERCENT: kind = "percentage"; break;
            case ChartMath.E_STDDEV: kind = "stdDev"; break;
            case ChartMath.E_STDERR: kind = "stdErr"; break;
            default: return "";
        }
        StringBuilder sb = new StringBuilder("<c:errBars>");
        if (scatter) sb.append("<c:errDir val=\"y\"/>");
        sb.append("<c:errBarType val=\"both\"/><c:errValType val=\"").append(kind).append("\"/><c:noEndCap val=\"0\"/>");
        if (so.errType != ChartMath.E_STDERR) sb.append("<c:val val=\"").append(num(so.errType == ChartMath.E_STDDEV && so.errVal <= 0 ? 1 : so.errVal)).append("\"/>");
        sb.append("<c:spPr><a:ln w=\"12700\"><a:solidFill><a:srgbClr val=\"202124\"/></a:solidFill></a:ln></c:spPr></c:errBars>");
        return sb.toString();
    }

    private static String serXml(FloatObj o, int s, int kind, String sheetName) {
        // kind: 0 bar, 1 line, 2 area, 3 scatter, 4 pie
        FloatObj.SeriesOpt so = s < o.sopts.size() ? o.sopts.get(s) : new FloatObj.SeriesOpt();
        int n = o.cats.size();
        StringBuilder sb = new StringBuilder();
        sb.append("<c:ser><c:idx val=\"").append(s).append("\"/><c:order val=\"").append(s).append("\"/><c:tx><c:v>")
                .append(x(s < o.series.size() ? o.series.get(s) : "Series " + (s + 1))).append("</c:v></c:tx>");
        String fill = fillOf(s, so);
        if (kind == 1) {
            sb.append("<c:spPr><a:ln w=\"28575\" cap=\"rnd\">").append(fill).append("<a:round/></a:ln></c:spPr><c:marker><c:symbol val=\"circle\"/><c:size val=\"5\"/><c:spPr>")
                    .append(fill).append("</c:spPr></c:marker>");
        } else if (kind == 3) {
            sb.append("<c:spPr><a:ln w=\"19050\"><a:noFill/></a:ln></c:spPr><c:marker><c:symbol val=\"circle\"/><c:size val=\"6\"/><c:spPr>").append(fill).append("</c:spPr></c:marker>");
        } else if (kind == 0) {
            sb.append("<c:spPr>").append(fill).append("</c:spPr><c:invertIfNegative val=\"0\"/>");
        } else if (kind == 2) {
            sb.append("<c:spPr>").append(fill).append("</c:spPr>");
        } else {
            for (int i = 0; i < n; i++) {
                sb.append(i == 0 ? "" : "");
            }
        }
        if (kind == 4) {
            for (int i = 0; i < n; i++) {
                sb.append("<c:dPt><c:idx val=\"").append(i).append("\"/><c:bubble3D val=\"0\"/><c:spPr><a:solidFill><a:srgbClr val=\"")
                        .append(PALETTE[i % PALETTE.length]).append("\"/></a:solidFill></c:spPr></c:dPt>");
            }
        }
        if (o.dataLabels) sb.append(dLbls(kind == 4));
        if (kind != 4) {
            sb.append(trendline(so, n));
            sb.append(errBars(so, kind == 3));
        }
        String dsn = o.srcSheet.isEmpty() ? sheetName : o.srcSheet;
        double[] d = s < o.data.size() ? o.data.get(s) : new double[0];
        int[] vr = s < o.valRanges.size() ? o.valRanges.get(s) : null;
        if (kind == 3) {
            if (o.catRange != null && o.range != null) {
                sb.append("<c:xVal><c:numRef><c:f>").append(x(ref(dsn, o.catRange))).append("</c:f><c:numCache><c:formatCode>General</c:formatCode>");
                numPts(sb, o.xs, n);
                sb.append("</c:numCache></c:numRef></c:xVal>");
            } else {
                sb.append("<c:xVal><c:numLit><c:formatCode>General</c:formatCode>");
                numPts(sb, o.xs.length == n ? o.xs : seq(n), n);
                sb.append("</c:numLit></c:xVal>");
            }
            if (vr != null && o.range != null) {
                sb.append("<c:yVal><c:numRef><c:f>").append(x(ref(dsn, vr))).append("</c:f><c:numCache><c:formatCode>General</c:formatCode>");
                numPts(sb, d, n);
                sb.append("</c:numCache></c:numRef></c:yVal>");
            } else {
                sb.append("<c:yVal><c:numLit><c:formatCode>General</c:formatCode>");
                numPts(sb, d, n);
                sb.append("</c:numLit></c:yVal>");
            }
            sb.append("<c:smooth val=\"0\"/></c:ser>");
            return sb.toString();
        }
        String cdsn = o.range != null ? dsn : sheetName;
        if (o.catRange != null) {
            sb.append("<c:cat><c:strRef><c:f>").append(x(ref(cdsn, o.catRange))).append("</c:f><c:strCache>");
            strPts(sb, o.cats);
            sb.append("</c:strCache></c:strRef></c:cat>");
        } else {
            sb.append("<c:cat><c:strLit>");
            strPts(sb, o.cats);
            sb.append("</c:strLit></c:cat>");
        }
        if (vr != null) {
            sb.append("<c:val><c:numRef><c:f>").append(x(ref(cdsn, vr))).append("</c:f><c:numCache><c:formatCode>General</c:formatCode>");
            numPts(sb, d, n);
            sb.append("</c:numCache></c:numRef></c:val>");
        } else {
            sb.append("<c:val><c:numLit><c:formatCode>General</c:formatCode>");
            numPts(sb, d, n);
            sb.append("</c:numLit></c:val>");
        }
        if (kind == 1) sb.append("<c:smooth val=\"0\"/>");
        sb.append("</c:ser>");
        return sb.toString();
    }

    private static double[] seq(int n) {
        double[] d = new double[n];
        for (int i = 0; i < n; i++) d[i] = i + 1;
        return d;
    }

    private static String chartXml(FloatObj o, String sheetName) {
        int type = o.ctype;
        StringBuilder sb = new StringBuilder(HEAD);
        sb.append("<c:chartSpace xmlns:c=\"http://schemas.openxmlformats.org/drawingml/2006/chart\" xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" ")
                .append("xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><c:roundedCorners val=\"0\"/><c:chart>");
        if (!o.title.isEmpty()) sb.append(richTitle(o.title, false));
        sb.append("<c:autoTitleDeleted val=\"").append(o.title.isEmpty() ? 1 : 0).append("\"/><c:plotArea><c:layout/>");
        boolean pie = type == FloatObj.PIE || type == FloatObj.DOUGHNUT;
        boolean scatter = type == FloatObj.SCATTER;
        int nSer = pie ? Math.min(1, o.data.size()) : o.data.size();
        boolean sec = false;
        if (!pie && type != FloatObj.BAR) for (int s = 0; s < nSer; s++) if (s < o.sopts.size() && o.sopts.get(s).secondary) sec = true;
        boolean horiz = type == FloatObj.BAR;
        if (pie) {
            sb.append(type == FloatObj.PIE ? "<c:pieChart>" : "<c:doughnutChart>").append("<c:varyColors val=\"1\"/>");
            for (int s = 0; s < nSer; s++) sb.append(serXml(o, s, 4, sheetName));
            sb.append("<c:firstSliceAng val=\"0\"/>");
            if (type == FloatObj.DOUGHNUT) sb.append("<c:holeSize val=\"55\"/>");
            sb.append(type == FloatObj.PIE ? "</c:pieChart>" : "</c:doughnutChart>");
        } else if (scatter) {
            sb.append("<c:scatterChart><c:scatterStyle val=\"lineMarker\"/><c:varyColors val=\"0\"/>");
            for (int s = 0; s < nSer; s++) sb.append(serXml(o, s, 3, sheetName));
            sb.append("<c:axId val=\"111111\"/><c:axId val=\"222222\"/></c:scatterChart>");
            valAxis(sb, "111111", "222222", "b", true, "", o.xTitle, Double.NaN, Double.NaN, false, "autoZero");
            valAxis(sb, "222222", "111111", "l", true, "", o.yTitle, o.yMin, o.yMax, o.gridlines, "autoZero");
        } else {
            // group the series by drawing element and axis group
            for (int g = 0; g < (sec ? 2 : 1); g++) {
                String ax = g == 0 ? "<c:axId val=\"111111\"/><c:axId val=\"222222\"/>" : "<c:axId val=\"333333\"/><c:axId val=\"444444\"/>";
                StringBuilder bars = new StringBuilder(), lines = new StringBuilder(), areas = new StringBuilder();
                for (int s = 0; s < nSer; s++) {
                    boolean isSec = s < o.sopts.size() && o.sopts.get(s).secondary;
                    if (isSec != (g == 1)) continue;
                    int t = o.seriesType(s);
                    if (t == FloatObj.LINE) lines.append(serXml(o, s, 1, sheetName));
                    else if (t == FloatObj.AREA) areas.append(serXml(o, s, 2, sheetName));
                    else bars.append(serXml(o, s, 0, sheetName));
                }
                if (areas.length() > 0) sb.append("<c:areaChart><c:grouping val=\"standard\"/><c:varyColors val=\"0\"/>").append(areas).append(ax).append("</c:areaChart>");
                if (bars.length() > 0) {
                    boolean stacked = type == FloatObj.STACKED;
                    sb.append("<c:barChart><c:barDir val=\"").append(horiz ? "bar" : "col").append("\"/><c:grouping val=\"").append(stacked ? "stacked" : "clustered")
                            .append("\"/><c:varyColors val=\"0\"/>").append(bars).append("<c:gapWidth val=\"150\"/>");
                    if (stacked) sb.append("<c:overlap val=\"100\"/>");
                    sb.append(ax).append("</c:barChart>");
                }
                if (lines.length() > 0) sb.append("<c:lineChart><c:grouping val=\"standard\"/><c:varyColors val=\"0\"/>").append(lines).append("<c:marker val=\"1\"/>").append(ax).append("</c:lineChart>");
            }
            catAxis(sb, "111111", "222222", horiz, o.xTitle, false);
            valAxis(sb, "222222", "111111", horiz ? "b" : "l", false, "", o.yTitle, o.yMin, o.yMax, o.gridlines, horiz ? "max" : "autoZero");
            if (sec) {
                catAxis(sb, "333333", "444444", false, "", true);
                valAxis(sb, "444444", "333333", "r", false, "", "", Double.NaN, Double.NaN, false, "max");
            }
        }
        sb.append("</c:plotArea>");
        boolean legend = o.legend != 0 && (pie ? !o.cats.isEmpty() : o.data.size() > 1);
        if (legend) sb.append("<c:legend><c:legendPos val=\"").append(new String[]{"b", "b", "r", "t", "l"}[Math.max(0, Math.min(4, o.legend))]).append("\"/><c:overlay val=\"0\"/></c:legend>");
        sb.append("<c:plotVisOnly val=\"1\"/><c:dispBlanksAs val=\"gap\"/></c:chart></c:chartSpace>");
        return sb.toString();
    }

    private static void scaling(StringBuilder sb, String orient, double min, double max) {
        sb.append("<c:scaling><c:orientation val=\"").append(orient).append("\"/>");
        if (!Double.isNaN(max)) sb.append("<c:max val=\"").append(num(max)).append("\"/>");
        if (!Double.isNaN(min)) sb.append("<c:min val=\"").append(num(min)).append("\"/>");
        sb.append("</c:scaling>");
    }

    private static void catAxis(StringBuilder sb, String id, String cross, boolean horiz, String title, boolean hidden) {
        sb.append("<c:catAx><c:axId val=\"").append(id).append("\"/>");
        scaling(sb, horiz ? "maxMin" : "minMax", Double.NaN, Double.NaN);
        sb.append("<c:delete val=\"").append(hidden ? 1 : 0).append("\"/><c:axPos val=\"").append(horiz ? "l" : "b").append("\"/>");
        if (!title.isEmpty()) sb.append(richTitle(title, horiz));
        sb.append("<c:numFmt formatCode=\"General\" sourceLinked=\"0\"/><c:majorTickMark val=\"out\"/><c:minorTickMark val=\"none\"/><c:tickLblPos val=\"nextTo\"/><c:crossAx val=\"")
                .append(cross).append("\"/><c:crosses val=\"autoZero\"/><c:auto val=\"1\"/><c:lblAlgn val=\"ctr\"/><c:lblOffset val=\"100\"/><c:noMultiLvlLbl val=\"0\"/></c:catAx>");
    }

    private static void valAxis(StringBuilder sb, String id, String cross, String pos, boolean numericX, String unused, String title, double min, double max, boolean grid, String crosses) {
        sb.append("<c:valAx><c:axId val=\"").append(id).append("\"/>");
        scaling(sb, "minMax", min, max);
        sb.append("<c:delete val=\"0\"/><c:axPos val=\"").append(pos).append("\"/>");
        if (grid) sb.append("<c:majorGridlines/>");
        if (!title.isEmpty()) sb.append(richTitle(title, pos.equals("l") || pos.equals("r")));
        sb.append("<c:numFmt formatCode=\"General\" sourceLinked=\"0\"/><c:majorTickMark val=\"out\"/><c:minorTickMark val=\"none\"/><c:tickLblPos val=\"nextTo\"/><c:crossAx val=\"")
                .append(cross).append("\"/><c:crosses val=\"").append(crosses).append("\"/><c:crossBetween val=\"").append(numericX ? "midCat" : "between").append("\"/></c:valAx>");
    }
}
