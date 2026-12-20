package com.officelite.app.core;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/** An object floating over the grid: an embedded chart, a slicer panel or a timeline panel of a pivot table. */
public final class FloatObj {
    public static final int CHART = 0, SLICER = 1, TIMELINE = 2;
    public static final String[] CHART_TYPES = {"Column", "Stacked column", "Bar", "Line", "Pie"};

    public int kind;
    public String name = "";
    /** Name of the pivot table this object belongs to. */
    public String pivot = "";
    /** Source column (slicer / timeline). */
    public int srcCol;
    /** Chart type (index into CHART_TYPES). */
    public int ctype;
    /** Anchor cell and offset inside it (dp). */
    public int row, col;
    public float offX, offY;
    /** Size in dp at 100 % zoom. */
    public int w = 320, h = 220;

    // ---- cached content (refreshed whenever the pivot table is rendered) ----
    public String title = "";
    public List<String> cats = new ArrayList<>(), series = new ArrayList<>(), items = new ArrayList<>();
    public List<double[]> data = new ArrayList<>();
    /** Grid cells behind the chart: category labels and one value range per series {r0,c0,r1,c1}, or null. */
    public int[] catRange;
    public List<int[]> valRanges = new ArrayList<>();
    public double tMin = Double.NaN, tMax = Double.NaN;

    /** Runtime only. */
    public transient float scroll;

    public FloatObj copy() {
        FloatObj o = new FloatObj();
        o.kind = kind;
        o.name = name;
        o.pivot = pivot;
        o.srcCol = srcCol;
        o.ctype = ctype;
        o.row = row;
        o.col = col;
        o.offX = offX;
        o.offY = offY;
        o.w = w;
        o.h = h;
        o.title = title;
        o.cats = new ArrayList<>(cats);
        o.series = new ArrayList<>(series);
        o.items = new ArrayList<>(items);
        o.data = new ArrayList<>();
        for (double[] d : data) o.data.add(d.clone());
        o.catRange = catRange == null ? null : catRange.clone();
        o.valRanges = new ArrayList<>();
        for (int[] r : valRanges) o.valRanges.add(r == null ? null : r.clone());
        o.tMin = tMin;
        o.tMax = tMax;
        return o;
    }

    /** Position and kind only: what an undo step has to restore (content is rebuilt by the pivot). */
    public String sig() {
        return kind + "," + name + "," + pivot + "," + srcCol + "," + ctype + "," + row + "," + col + "," + offX + "," + offY + "," + w + "," + h;
    }

    // ---------------- structure changes ----------------

    /** Moves the anchor when rows (or columns) are inserted or deleted. */
    public void adjust(boolean rows, int at, int n, boolean insert) {
        int v = rows ? row : col;
        if (insert) {
            if (v >= at) v += n;
        } else if (v >= at + n) {
            v -= n;
        } else if (v >= at) {
            v = at;
        }
        if (rows) row = v;
        else col = v;
    }

    // ---------------- save / load ----------------

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String join(List<String> l) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < l.size(); i++) {
            if (i > 0) sb.append('\u2063');
            sb.append(l.get(i));
        }
        return sb.toString();
    }

    private static List<String> split(String s) {
        List<String> out = new ArrayList<>();
        if (s == null || s.isEmpty()) return out;
        int from = 0;
        while (true) {
            int i = s.indexOf('\u2063', from);
            if (i < 0) {
                out.add(s.substring(from));
                break;
            }
            out.add(s.substring(from, i));
            from = i + 1;
        }
        return out;
    }

    private static String rangeText(int[] r) {
        return r == null ? "" : r[0] + "," + r[1] + "," + r[2] + "," + r[3];
    }

    private static int[] parseRange(String s) {
        if (s == null || s.isEmpty()) return null;
        String[] p = s.split(",");
        if (p.length != 4) return null;
        try {
            return new int[]{Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3])};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** XML of every floating object of the workbook, or null if there are none. */
    public static String writeAll(Workbook wb) {
        StringBuilder sb = new StringBuilder();
        for (Sheet s : wb.sheets) {
            for (FloatObj o : s.floats) {
                sb.append("<float sheet=\"").append(esc(s.name)).append("\" kind=\"").append(o.kind).append("\" name=\"").append(esc(o.name))
                        .append("\" pivot=\"").append(esc(o.pivot)).append("\" src=\"").append(o.srcCol).append("\" ctype=\"").append(o.ctype)
                        .append("\" row=\"").append(o.row).append("\" col=\"").append(o.col).append("\" ox=\"").append(o.offX).append("\" oy=\"").append(o.offY)
                        .append("\" w=\"").append(o.w).append("\" h=\"").append(o.h).append("\" title=\"").append(esc(o.title))
                        .append("\" cats=\"").append(esc(join(o.cats))).append("\" series=\"").append(esc(join(o.series)))
                        .append("\" items=\"").append(esc(join(o.items))).append("\" tmin=\"").append(o.tMin).append("\" tmax=\"").append(o.tMax)
                        .append("\" catr=\"").append(rangeText(o.catRange)).append("\">");
                for (int i = 0; i < o.data.size(); i++) {
                    StringBuilder d = new StringBuilder();
                    for (int j = 0; j < o.data.get(i).length; j++) {
                        if (j > 0) d.append(' ');
                        d.append(o.data.get(i)[j]);
                    }
                    int[] vr = i < o.valRanges.size() ? o.valRanges.get(i) : null;
                    sb.append("<d r=\"").append(rangeText(vr)).append("\">").append(d).append("</d>");
                }
                sb.append("</float>");
            }
        }
        if (sb.length() == 0) return null;
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<floats>" + sb + "</floats>";
    }

    private static int iv(Element e, String a, int d) {
        try {
            return e.hasAttribute(a) ? Integer.parseInt(e.getAttribute(a)) : d;
        } catch (NumberFormatException ex) {
            return d;
        }
    }

    private static double dv(Element e, String a, double d) {
        try {
            return e.hasAttribute(a) ? Double.parseDouble(e.getAttribute(a)) : d;
        } catch (NumberFormatException ex) {
            return d;
        }
    }

    public static void readAll(byte[] xml, Workbook wb) {
        if (xml == null) return;
        try {
            Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new ByteArrayInputStream(xml));
            NodeList nl = doc.getDocumentElement().getChildNodes();
            for (int i = 0; i < nl.getLength(); i++) {
                if (!(nl.item(i) instanceof Element)) continue;
                Element e = (Element) nl.item(i);
                Sheet host = wb.find(e.getAttribute("sheet"));
                if (host == null) continue;
                FloatObj o = new FloatObj();
                o.kind = iv(e, "kind", CHART);
                o.name = e.getAttribute("name");
                o.pivot = e.getAttribute("pivot");
                o.srcCol = iv(e, "src", 0);
                o.ctype = iv(e, "ctype", 0);
                o.row = iv(e, "row", 0);
                o.col = iv(e, "col", 0);
                o.offX = (float) dv(e, "ox", 0);
                o.offY = (float) dv(e, "oy", 0);
                o.w = iv(e, "w", 320);
                o.h = iv(e, "h", 220);
                o.title = e.getAttribute("title");
                o.cats = split(e.getAttribute("cats"));
                o.series = split(e.getAttribute("series"));
                o.items = split(e.getAttribute("items"));
                o.tMin = dv(e, "tmin", Double.NaN);
                o.tMax = dv(e, "tmax", Double.NaN);
                o.catRange = parseRange(e.getAttribute("catr"));
                for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
                    if (!(n instanceof Element) || !((Element) n).getTagName().equals("d")) continue;
                    Element d = (Element) n;
                    String t = d.getTextContent().trim();
                    String[] parts = t.isEmpty() ? new String[0] : t.split(" ");
                    double[] v = new double[parts.length];
                    for (int k = 0; k < parts.length; k++) {
                        try {
                            v[k] = Double.parseDouble(parts[k]);
                        } catch (NumberFormatException ex) {
                            v[k] = Double.NaN;
                        }
                    }
                    o.data.add(v);
                    o.valRanges.add(parseRange(d.getAttribute("r")));
                }
                host.floats.add(o);
            }
        } catch (Exception ex) {
            // a damaged part only loses the floating objects
        }
    }

    /** Date serial as text for panel captions. */
    public static String dateLabel(double serial) {
        return Pivot.dateText(serial);
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT, "%s@%d,%d", name, row, col);
    }
}
