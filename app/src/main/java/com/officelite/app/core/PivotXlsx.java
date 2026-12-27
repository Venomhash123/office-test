package com.officelite.app.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Writes pivot tables as native xlsx parts (pivotCacheDefinition, pivotCacheRecords, pivotTable) so Excel, WPS and
 * LibreOffice open them as real PivotTables. The cache is marked refreshOnLoad, so the application rebuilds the table.
 */
final class PivotXlsx {
    private PivotXlsx() {
    }

    private static final String NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";
    private static final String[] MON = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};
    private static final String[] SUBTOTAL = {"sum", "count", "average", "max", "min", "product", "countNums", "stdDev", "stdDevp", "var", "varp"};
    private static final int[] MDAYS = {31, 29, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};

    private static String x(String s) {
        return XlsxWriter.xml(s);
    }

    /** One typed source value. */
    private static final class V {
        char kind; // s n d b e m
        String s = "";
        double d;
        Cell cell;

        String key() {
            return kind + (kind == 'm' ? "" : kind == 's' || kind == 'e' ? s : String.valueOf(d));
        }

        String xml() {
            switch (kind) {
                case 's':
                    return "<s v=\"" + x(s) + "\"/>";
                case 'n':
                    return "<n v=\"" + num(d) + "\"/>";
                case 'd':
                    return "<d v=\"" + Pivot.dateText(d) + "T00:00:00\"/>";
                case 'b':
                    return "<b v=\"" + (d != 0 ? 1 : 0) + "\"/>";
                case 'e':
                    return "<e v=\"" + x(s) + "\"/>";
                default:
                    return "<m/>";
            }
        }
    }

    private static String num(double d) {
        if (d == Math.rint(d) && Math.abs(d) < 1e15) return String.valueOf((long) d);
        return String.valueOf(d);
    }

    private static boolean isDateCell(Cell c) {
        return c.format == CellFormat.DATE || c.format == CellFormat.TIME
                || (c.format == CellFormat.CUSTOM && NumFmt.isDateCode(c.numFmt()));
    }

    private static V typed(Cell c) {
        V v = new V();
        v.cell = c;
        if (c == null || c.isEmpty()) {
            v.kind = 'm';
        } else if (c.error != null) {
            v.kind = 'e';
            v.s = String.valueOf(c.error);
        } else if (c.isBool) {
            v.kind = 'b';
            v.d = c.computedNumber != 0 ? 1 : 0;
        } else if (c.isNumeric) {
            v.d = c.computedNumber;
            v.kind = isDateCell(c) ? 'd' : 'n';
            if (v.kind == 'd') v.d = Math.floor(v.d);
        } else {
            v.kind = 's';
            v.s = c.displayText();
        }
        return v;
    }

    /** Per source column cache information. */
    private static final class CF {
        String name;
        V[] vals;
        boolean listed;
        boolean hasS, hasN, hasD, hasB, hasE, hasM;
        boolean allInt = true;
        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
        List<V> items = new ArrayList<>();
        Map<String, Integer> index = new HashMap<>();
        // pivot usage
        int axis = -1; // 0 row 1 col 2 page
        Pivot.Field field;
        boolean data;
        Set<String> hidden = new LinkedHashSet<>();
        double tFrom = Double.NaN, tTo = Double.NaN;
        List<String> groupLabels; // group items when grouped
        List<String> pivotItemLabels = new ArrayList<>();
    }

    static void add(Workbook wb, List<String> names, XlsxParts parts) {
        int k = 0;
        for (int si = 0; si < wb.sheets.size(); si++) {
            Sheet host = wb.sheets.get(si);
            for (Pivot p : host.pivots) {
                Sheet src = p.sourceSheet(wb);
                if (p.lastRect == null || src == null || p.src[3] < p.src[1] || p.src[2] <= p.src[0]) continue;
                k++;
                one(wb, names, parts, p, host, si, wb.sheets.indexOf(src), k);
            }
        }
        if (k > 0 && parts.workbookTail.indexOf("<pivotCaches>") < 0) {
            // caches were appended without the wrapper; close it
        }
    }

    private static void one(Workbook wb, List<String> names, XlsxParts parts, Pivot p, Sheet host, int hostIdx, int srcIdx, int k) {
        p.prepare(wb);
        Sheet src = wb.sheets.get(srcIdx);
        int c0 = p.src[1], nc = p.src[3] - p.src[1] + 1, r0 = p.src[0] + 1, r1 = p.src[2], nrec = r1 - r0 + 1;
        List<String> hdr = p.fieldNames(wb);
        CF[] cf = new CF[nc];
        Set<String> used = new LinkedHashSet<>();
        for (int j = 0; j < nc; j++) {
            cf[j] = new CF();
            String n = hdr.get(j);
            String base = n;
            int t = 2;
            while (used.contains(n.toLowerCase(Locale.ROOT))) n = base + t++;
            used.add(n.toLowerCase(Locale.ROOT));
            cf[j].name = n;
            cf[j].vals = new V[nrec];
            for (int r = r0; r <= r1; r++) {
                V v = typed(src.getIfPresent(r, c0 + j));
                cf[j].vals[r - r0] = v;
                switch (v.kind) {
                    case 's': cf[j].hasS = true; break;
                    case 'n': cf[j].hasN = true; break;
                    case 'd': cf[j].hasD = true; break;
                    case 'b': cf[j].hasB = true; break;
                    case 'e': cf[j].hasE = true; break;
                    default: cf[j].hasM = true;
                }
                if (v.kind == 'n' || v.kind == 'd') {
                    cf[j].min = Math.min(cf[j].min, v.d);
                    cf[j].max = Math.max(cf[j].max, v.d);
                    if (v.kind == 'n' && v.d != Math.rint(v.d)) cf[j].allInt = false;
                }
            }
        }
        // ---- usage ----
        Set<Integer> pageCols = new LinkedHashSet<>();
        for (Pivot.Field f : p.rows) use(cf, f, 0, c0, p);
        for (Pivot.Field f : p.cols) use(cf, f, 1, c0, p);
        for (Pivot.Field f : p.filters) {
            if (use(cf, f, 2, c0, p)) pageCols.add(f.col - c0);
        }
        for (Pivot.Slicer s : p.slicers) {
            int j = s.col - c0;
            if (j < 0 || j >= nc) continue;
            if (cf[j].axis < 0) cf[j].axis = 2;
            if (cf[j].axis == 2) pageCols.add(j);
            cf[j].hidden.addAll(s.hidden);
        }
        for (Pivot.Timeline t : p.timelines) {
            int j = t.col - c0;
            if (j < 0 || j >= nc || (Double.isNaN(t.from) && Double.isNaN(t.to))) continue;
            if (cf[j].field != null && cf[j].field.group != Pivot.G_NONE) continue; // cannot be expressed on grouped items
            if (cf[j].axis < 0) cf[j].axis = 2;
            if (cf[j].axis == 2) pageCols.add(j);
            if (!Double.isNaN(t.from)) cf[j].tFrom = Double.isNaN(cf[j].tFrom) ? t.from : Math.max(cf[j].tFrom, t.from);
            if (!Double.isNaN(t.to)) cf[j].tTo = Double.isNaN(cf[j].tTo) ? t.to : Math.min(cf[j].tTo, t.to);
        }
        for (Pivot.Value v : p.values) {
            int j = v.col - c0;
            if (j >= 0 && j < nc) cf[j].data = true;
        }
        for (CF f : cf) f.listed = f.axis >= 0;
        // shared items for fields on an axis
        for (CF f : cf) {
            if (!f.listed) continue;
            for (V v : f.vals) {
                String key = v.key();
                if (!f.index.containsKey(key)) {
                    f.index.put(key, f.items.size());
                    f.items.add(v);
                }
            }
        }
        // ---- cache definition ----
        StringBuilder cd = new StringBuilder(HEAD);
        cd.append("<pivotCacheDefinition xmlns=\"").append(NS).append("\" xmlns:r=\"").append(XlsxParts.REL.substring(0, XlsxParts.REL.length() - 1))
                .append("\" r:id=\"rId1\" refreshOnLoad=\"1\" refreshedBy=\"OfficeLite\" refreshedDate=\"45000\" createdVersion=\"6\" refreshedVersion=\"6\" minRefreshableVersion=\"3\" recordCount=\"")
                .append(nrec).append("\"><cacheSource type=\"worksheet\"><worksheetSource ref=\"")
                .append(Sheet.cellRef(p.src[0], p.src[1])).append(":").append(Sheet.cellRef(p.src[2], p.src[3])).append("\" sheet=\"")
                .append(x(names.get(srcIdx))).append("\"/></cacheSource><cacheFields count=\"").append(nc).append("\">");
        for (int j = 0; j < nc; j++) cacheField(cd, cf[j], j);
        cd.append("</cacheFields></pivotCacheDefinition>");
        // ---- records ----
        StringBuilder rec = new StringBuilder(HEAD);
        rec.append("<pivotCacheRecords xmlns=\"").append(NS).append("\" count=\"").append(nrec).append("\">");
        for (int r = 0; r < nrec; r++) {
            rec.append("<r>");
            for (int j = 0; j < nc; j++) {
                V v = cf[j].vals[r];
                if (cf[j].listed) rec.append("<x v=\"").append(cf[j].index.get(v.key())).append("\"/>");
                else rec.append(v.xml());
            }
            rec.append("</r>");
        }
        rec.append("</pivotCacheRecords>");
        String defName = "xl/pivotCache/pivotCacheDefinition" + k + ".xml";
        String recName = "xl/pivotCache/pivotCacheRecords" + k + ".xml";
        parts.file(defName, cd.toString(), "application/vnd.openxmlformats-officedocument.spreadsheetml.pivotCacheDefinition+xml");
        parts.file(recName, rec.toString(), "application/vnd.openxmlformats-officedocument.spreadsheetml.pivotCacheRecords+xml");
        List<String[]> cr = new ArrayList<>();
        cr.add(new String[]{"rId1", XlsxParts.REL + "pivotCacheRecords", "pivotCacheRecords" + k + ".xml"});
        parts.files.put("xl/pivotCache/_rels/pivotCacheDefinition" + k + ".xml.rels", XlsxParts.relsXml(cr));
        String wbRel = parts.workbookRel(XlsxParts.REL + "pivotCacheDefinition", "pivotCache/pivotCacheDefinition" + k + ".xml");
        if (parts.workbookTail.indexOf("<pivotCaches>") < 0) parts.workbookTail.append("<pivotCaches></pivotCaches>");
        int at = parts.workbookTail.indexOf("</pivotCaches>");
        parts.workbookTail.insert(at, "<pivotCache cacheId=\"" + k + "\" r:id=\"" + wbRel + "\"/>");
        // ---- pivot table ----
        String ptName = "xl/pivotTables/pivotTable" + k + ".xml";
        parts.file(ptName, tableXml(wb, p, cf, k, pageCols, c0), "application/vnd.openxmlformats-officedocument.spreadsheetml.pivotTable+xml");
        List<String[]> tr = new ArrayList<>();
        tr.add(new String[]{"rId1", XlsxParts.REL + "pivotCacheDefinition", "../pivotCache/pivotCacheDefinition" + k + ".xml"});
        parts.files.put("xl/pivotTables/_rels/pivotTable" + k + ".xml.rels", XlsxParts.relsXml(tr));
        parts.sheetRel(hostIdx, XlsxParts.REL + "pivotTable", "../pivotTables/pivotTable" + k + ".xml");
    }

    private static boolean use(CF[] cf, Pivot.Field f, int axis, int c0, Pivot p) {
        int j = f.col - c0;
        if (j < 0 || j >= cf.length) return false;
        if (cf[j].axis >= 0) return false;
        cf[j].axis = axis;
        cf[j].field = f;
        cf[j].hidden.addAll(f.hidden);
        return true;
    }

    // ---------------- cache field ----------------

    private static void cacheField(StringBuilder sb, CF f, int j) {
        sb.append("<cacheField name=\"").append(x(f.name)).append("\" numFmtId=\"0\">");
        boolean dateOnly = f.hasD && !f.hasN && !f.hasS && !f.hasB && !f.hasE;
        boolean numOnly = (f.hasN || f.hasD) && !f.hasS && !f.hasB && !f.hasE;
        boolean mixed = (f.hasS ? 1 : 0) + (f.hasN ? 1 : 0) + (f.hasD ? 1 : 0) + (f.hasB ? 1 : 0) > 1;
        StringBuilder a = new StringBuilder();
        if (numOnly || (f.hasB && !f.hasS && !f.hasN && !f.hasD && !f.hasE)) {
            if (!f.hasM) a.append(" containsSemiMixedTypes=\"0\"");
            else a.append("");
        }
        if (dateOnly) a.append(" containsNonDate=\"0\" containsDate=\"1\"");
        else if (f.hasD) a.append(" containsDate=\"1\"");
        if (!f.hasS) a.append(" containsString=\"0\"");
        if (f.hasM) a.append(" containsBlank=\"1\"");
        if (mixed) a.append(" containsMixedTypes=\"1\"");
        if (f.hasN) {
            a.append(" containsNumber=\"1\"");
            if (f.allInt && !f.hasD) a.append(" containsInteger=\"1\"");
        }
        if ((f.hasN || f.hasD) && f.min <= f.max) {
            if (dateOnly) {
                a.append(" minDate=\"").append(Pivot.dateText(f.min)).append("T00:00:00\" maxDate=\"").append(Pivot.dateText(f.max)).append("T00:00:00\"");
            } else if (!f.hasD) {
                a.append(" minValue=\"").append(num(f.min)).append("\" maxValue=\"").append(num(f.max)).append("\"");
            }
        }
        if (f.listed) {
            sb.append("<sharedItems").append(a).append(" count=\"").append(f.items.size()).append("\">");
            for (V v : f.items) sb.append(v.xml());
            sb.append("</sharedItems>");
        } else {
            sb.append("<sharedItems").append(a).append("/>");
        }
        if (f.field != null && f.field.group != Pivot.G_NONE) groupXml(sb, f, j);
        sb.append("</cacheField>");
    }

    private static void groupXml(StringBuilder sb, CF f, int j) {
        Pivot.Field g = f.field;
        List<String> items = new ArrayList<>();
        if (g.group == Pivot.G_NUMBER) {
            double step = g.gStep > 0 ? g.gStep : 1, start = g.gStart, end = Math.max(g.gEnd, g.gStart);
            sb.append("<fieldGroup base=\"").append(j).append("\"><rangePr autoStart=\"0\" autoEnd=\"0\" startNum=\"").append(num(start))
                    .append("\" endNum=\"").append(num(end)).append("\" groupInterval=\"").append(num(step)).append("\"/>");
            items.add("<" + num(start));
            int bins = (int) Math.floor((end - start) / step + 1e-9) + 1;
            for (int b = 0; b < bins && b < 100000; b++) items.add(Pivot.labelForNumber(g, start + b * step));
            items.add(">" + num(end));
        } else {
            String by = g.group == Pivot.G_YEAR ? "years" : g.group == Pivot.G_QUARTER ? "quarters" : g.group == Pivot.G_MONTH ? "months" : "days";
            double lo = f.min <= f.max ? f.min : 0, hi = f.min <= f.max ? f.max : 0;
            sb.append("<fieldGroup base=\"").append(j).append("\"><rangePr groupBy=\"").append(by).append("\" startDate=\"").append(Pivot.dateText(lo))
                    .append("T00:00:00\" endDate=\"").append(Pivot.dateText(hi)).append("T00:00:00\"/>");
            items.add("<" + Pivot.dateText(lo));
            if (g.group == Pivot.G_YEAR) {
                int y0 = Integer.parseInt(Pivot.dateText(lo).substring(0, 4)), y1 = Integer.parseInt(Pivot.dateText(hi).substring(0, 4));
                for (int y = y0; y <= y1; y++) items.add(String.valueOf(y));
            } else if (g.group == Pivot.G_QUARTER) {
                for (int q = 1; q <= 4; q++) items.add("Qtr" + q);
            } else if (g.group == Pivot.G_MONTH) {
                for (String m : MON) items.add(m);
            } else {
                for (int m = 0; m < 12; m++) for (int d = 1; d <= MDAYS[m]; d++) items.add(d + "-" + MON[m]);
            }
            items.add(">" + Pivot.dateText(hi));
        }
        sb.append("<groupItems count=\"").append(items.size()).append("\">");
        for (String s : items) sb.append("<s v=\"").append(x(s)).append("\"/>");
        sb.append("</groupItems></fieldGroup>");
        f.groupLabels = items;
    }

    // ---------------- pivot table ----------------

    private static String tableXml(Workbook wb, Pivot p, CF[] cf, int k, Set<Integer> pageCols, int c0) {
        int R = p.rows.size(), C = p.cols.size(), V = p.values.size();
        StringBuilder sb = new StringBuilder(HEAD);
        sb.append("<pivotTableDefinition xmlns=\"").append(NS).append("\" name=\"").append(x(p.name)).append("\" cacheId=\"").append(k)
                .append("\" applyNumberFormats=\"0\" applyBorderFormats=\"0\" applyFontFormats=\"0\" applyPatternFormats=\"0\" applyAlignmentFormats=\"0\" applyWidthHeightFormats=\"1\"")
                .append(" dataCaption=\"Values\" updatedVersion=\"6\" minRefreshableVersion=\"3\" useAutoFormatting=\"1\" itemPrintTitles=\"1\" createdVersion=\"6\" indent=\"0\"")
                .append(" compact=\"0\" compactData=\"0\" outline=\"0\" outlineData=\"0\" multipleFieldFilters=\"0\"")
                .append(" rowGrandTotals=\"").append(p.grandCols ? 1 : 0).append("\" colGrandTotals=\"").append(p.grandRows ? 1 : 0).append("\">");
        // location: table body (below the filter area)
        int top = p.filterAreaRows();
        int body0 = p.lastRect[0] + top, body1 = p.lastRect[2];
        if (body1 < body0) body1 = body0;
        int hr = C > 0 ? 1 + C + (V > 1 ? 1 : 0) : 1;
        sb.append("<location ref=\"").append(Sheet.cellRef(body0, p.lastRect[1])).append(":").append(Sheet.cellRef(body1, p.lastRect[3]))
                .append("\" firstHeaderRow=\"1\" firstDataRow=\"").append(hr).append("\" firstDataCol=\"").append(Math.max(R, 1));
        if (!pageCols.isEmpty()) sb.append("\" rowPageCount=\"").append(pageCols.size()).append("\" colPageCount=\"1");
        sb.append("\"/>");
        // pivot fields
        sb.append("<pivotFields count=\"").append(cf.length).append("\">");
        for (int j = 0; j < cf.length; j++) pivotField(sb, p, cf[j], j);
        sb.append("</pivotFields>");
        if (R > 0) {
            sb.append("<rowFields count=\"").append(countValid(p.rows, c0, cf.length)).append("\">");
            for (Pivot.Field f : p.rows) if (f.col - c0 >= 0 && f.col - c0 < cf.length) sb.append("<field x=\"").append(f.col - c0).append("\"/>");
            sb.append("</rowFields>");
        }
        int colN = countValid(p.cols, c0, cf.length) + (V > 1 ? 1 : 0);
        if (colN > 0) {
            sb.append("<colFields count=\"").append(colN).append("\">");
            for (Pivot.Field f : p.cols) if (f.col - c0 >= 0 && f.col - c0 < cf.length) sb.append("<field x=\"").append(f.col - c0).append("\"/>");
            if (V > 1) sb.append("<field x=\"-2\"/>");
            sb.append("</colFields>");
        }
        if (!pageCols.isEmpty()) {
            sb.append("<pageFields count=\"").append(pageCols.size()).append("\">");
            for (int j : pageCols) sb.append("<pageField fld=\"").append(j).append("\" hier=\"-1\"/>");
            sb.append("</pageFields>");
        }
        if (V > 0) {
            Set<String> names = new LinkedHashSet<>();
            for (CF f : cf) names.add(f.name.toLowerCase(Locale.ROOT));
            sb.append("<dataFields count=\"").append(V).append("\">");
            for (int i = 0; i < V; i++) {
                Pivot.Value v = p.values.get(i);
                String nm = v.name.isEmpty() ? Pivot.FUNC_NAMES[v.func] + " of " + cf[v.col - c0].name : v.name;
                while (names.contains(nm.toLowerCase(Locale.ROOT))) nm = nm + " ";
                names.add(nm.toLowerCase(Locale.ROOT));
                sb.append("<dataField name=\"").append(x(nm)).append("\" fld=\"").append(v.col - c0).append("\"");
                if (v.func != Pivot.SUM) sb.append(" subtotal=\"").append(SUBTOTAL[v.func]).append("\"");
                int base = R > 0 ? p.rows.get(0).col - c0 : (C > 0 ? p.cols.get(0).col - c0 : 0);
                switch (v.showAs) {
                    case Pivot.SA_PCT_GRAND:
                        sb.append(" showDataAs=\"percentOfTotal\" baseField=\"0\" baseItem=\"0\" numFmtId=\"10\"");
                        break;
                    case Pivot.SA_PCT_ROW:
                        sb.append(" showDataAs=\"percentOfRow\" baseField=\"0\" baseItem=\"0\" numFmtId=\"10\"");
                        break;
                    case Pivot.SA_PCT_COL:
                        sb.append(" showDataAs=\"percentOfCol\" baseField=\"0\" baseItem=\"0\" numFmtId=\"10\"");
                        break;
                    case Pivot.SA_RUNNING:
                        sb.append(" showDataAs=\"runTotal\" baseField=\"").append(base).append("\" baseItem=\"1048828\"");
                        break;
                    case Pivot.SA_DIFF:
                        sb.append(" showDataAs=\"difference\" baseField=\"").append(base).append("\" baseItem=\"1048828\"");
                        break;
                    case Pivot.SA_RANK:
                        sb.append(" showDataAs=\"rankDescending\" baseField=\"").append(base).append("\" baseItem=\"0\"");
                        break;
                    default:
                        int id = "NUMBER".equals(v.fmt) ? 2 : "INTEGER".equals(v.fmt) ? 1 : "PERCENTAGE".equals(v.fmt) ? 10 : "CURRENCY".equals(v.fmt) ? 4 : 0;
                        if (id != 0) sb.append(" baseField=\"0\" baseItem=\"0\" numFmtId=\"").append(id).append("\"");
                        else sb.append(" baseField=\"0\" baseItem=\"0\"");
                }
                sb.append("/>");
            }
            sb.append("</dataFields>");
        }
        sb.append("<pivotTableStyleInfo name=\"PivotStyleLight16\" showRowHeaders=\"1\" showColHeaders=\"1\" showRowStripes=\"0\" showColStripes=\"0\" showLastColumn=\"1\"/>");
        sb.append("</pivotTableDefinition>");
        return sb.toString();
    }

    private static int countValid(List<Pivot.Field> l, int c0, int n) {
        int c = 0;
        for (Pivot.Field f : l) if (f.col - c0 >= 0 && f.col - c0 < n) c++;
        return c;
    }

    private static void pivotField(StringBuilder sb, Pivot p, CF f, int j) {
        sb.append("<pivotField");
        if (f.axis >= 0 && f.field != null && !f.field.name.equals(f.name) && f.axis < 2) sb.append(" name=\"").append(x(f.field.name)).append("\"");
        if (f.axis == 0) sb.append(" axis=\"axisRow\"");
        else if (f.axis == 1) sb.append(" axis=\"axisCol\"");
        else if (f.axis == 2) sb.append(" axis=\"axisPage\"");
        if (f.data) sb.append(" dataField=\"1\"");
        sb.append(" compact=\"0\" outline=\"0\" showAll=\"0\"");
        if (f.axis >= 0 && f.field != null && f.axis < 2) {
            if (f.field.order == Pivot.ORD_ASC) sb.append(" sortType=\"ascending\"");
            else if (f.field.order == Pivot.ORD_DESC) sb.append(" sortType=\"descending\"");
            else sb.append(f.field.order == Pivot.ORD_VAL_DESC ? " sortType=\"descending\"" : " sortType=\"ascending\"");
            if (!f.field.subtotal || !p.subtotals) sb.append(" defaultSubtotal=\"0\"");
        }
        if (f.axis == 2 && !f.hidden.isEmpty() || f.axis == 2 && (!Double.isNaN(f.tFrom) || !Double.isNaN(f.tTo))) {
            sb.append(" multipleItemSelectionAllowed=\"1\"");
        }
        if (f.axis < 0) {
            sb.append("/>");
            return;
        }
        sb.append(">");
        List<String> labels = new ArrayList<>();
        int n;
        if (f.groupLabels != null) {
            n = f.groupLabels.size();
            labels = f.groupLabels;
        } else {
            n = f.items.size();
        }
        sb.append("<items count=\"").append(n + 1).append("\">");
        for (int i = 0; i < n; i++) {
            boolean hide;
            if (f.groupLabels != null) {
                hide = f.hidden.contains(labels.get(i).toLowerCase(Locale.ROOT));
            } else {
                V v = f.items.get(i);
                String id = f.field != null ? Pivot.itemLabel(f.field, v.cell).toLowerCase(Locale.ROOT) : plainId(v);
                hide = f.hidden.contains(id);
                if (!hide && (v.kind == 'd' || v.kind == 'n')) {
                    if (!Double.isNaN(f.tFrom) && v.d < f.tFrom) hide = true;
                    if (!Double.isNaN(f.tTo) && v.d > f.tTo) hide = true;
                } else if (!hide && v.kind != 'd' && (!Double.isNaN(f.tFrom) || !Double.isNaN(f.tTo))) {
                    hide = true;
                }
            }
            sb.append("<item").append(hide ? " h=\"1\"" : "").append(" x=\"").append(i).append("\"/>");
        }
        sb.append("<item t=\"default\"/></items>");
        sb.append("</pivotField>");
    }

    /** Item id of a value when the field has no Field definition (slicer / timeline only): same rule as the table. */
    private static String plainId(V v) {
        if (v.kind == 'm') return "(blank)";
        if (v.kind == 's' || v.kind == 'e') return v.s.toLowerCase(Locale.ROOT);
        return v.cell == null ? String.valueOf(v.d) : v.cell.displayText().toLowerCase(Locale.ROOT);
    }
}
