package com.officelite.app.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Extra xlsx parts (pivot tables, drawings, charts) collected while a workbook is written. */
final class XlsxParts {
    static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";
    final Map<String, String> files = new LinkedHashMap<>();
    final List<String[]> overrides = new ArrayList<>();
    private final Map<Integer, List<String[]>> sheetRels = new HashMap<>();
    private final Map<Integer, StringBuilder> sheetTail = new HashMap<>();
    final List<String[]> workbookRels = new ArrayList<>();
    final StringBuilder workbookTail = new StringBuilder();
    private final int sheets;

    XlsxParts(int sheets) {
        this.sheets = sheets;
    }

    void file(String name, String content, String contentType) {
        files.put(name, content);
        if (contentType != null) overrides.add(new String[]{"/" + name, contentType});
    }

    /** Relationship from a sheet; returns its id. Target is relative to xl/worksheets. */
    String sheetRel(int sheet, String type, String target) {
        List<String[]> l = sheetRels.get(sheet);
        if (l == null) {
            l = new ArrayList<>();
            sheetRels.put(sheet, l);
        }
        String id = "rId" + (l.size() + 1);
        l.add(new String[]{id, type, target});
        return id;
    }

    /** External relationship from a sheet (hyperlink target, TargetMode=External); returns its id. */
    String sheetRelExternal(int sheet, String type, String target) {
        List<String[]> l = sheetRels.get(sheet);
        if (l == null) {
            l = new ArrayList<>();
            sheetRels.put(sheet, l);
        }
        String id = "rId" + (l.size() + 1);
        l.add(new String[]{id, type, target, "External"});
        return id;
    }

    /** Relationship from the workbook; returns its id. */
    String workbookRel(String type, String target) {
        String id = "rId" + (sheets + 2 + workbookRels.size());
        workbookRels.add(new String[]{id, type, target});
        return id;
    }

    void tail(int sheet, String xml) {
        StringBuilder sb = sheetTail.get(sheet);
        if (sb == null) {
            sb = new StringBuilder();
            sheetTail.put(sheet, sb);
        }
        sb.append(xml);
    }

    String tailOf(int sheet) {
        StringBuilder sb = sheetTail.get(sheet);
        return sb == null ? "" : sb.toString();
    }

    Map<Integer, List<String[]>> sheetRels() {
        return sheetRels;
    }

    static String relsXml(List<String[]> rels) {
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
        for (String[] r : rels) {
            sb.append("<Relationship Id=\"").append(r[0]).append("\" Type=\"").append(r[1]).append("\" Target=\"").append(r[2]).append("\"");
            if (r.length > 3) sb.append(" TargetMode=\"").append(r[3]).append("\"");
            sb.append("/>");
        }
        return sb.append("</Relationships>").toString();
    }
}
