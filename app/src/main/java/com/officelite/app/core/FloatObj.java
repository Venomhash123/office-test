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

/** An object floating over the grid: a chart (of a pivot table or of a cell range), a slicer panel or a timeline panel. */
public final class FloatObj {
    public static final int CHART = 0, SLICER = 1, TIMELINE = 2, SHAPE = 3;
    public static final int S_RECT = 0, S_ROUND = 1, S_ELLIPSE = 2, S_TRIANGLE = 3, S_LINE = 4, S_ARROW = 5, S_TEXTBOX = 6;
    public static final String[] SHAPE_NAMES = {"Rectangle", "Rounded rectangle", "Oval", "Triangle", "Line", "Arrow", "Text box"};
    public static final int COLUMN = 0, STACKED = 1, BAR = 2, LINE = 3, PIE = 4, DOUGHNUT = 5, AREA = 6, SCATTER = 7, COMBO = 8;
    public static final String[] CHART_TYPES = {"Column", "Stacked column", "Bar", "Line", "Pie", "Doughnut", "Area", "Scatter", "Combo"};
    public static final String[] LEGEND_NAMES = {"None", "Bottom", "Right", "Top", "Left"};

    /** Per-series options. */
    public static final class SeriesOpt {
        /** Chart type of this series in a combo chart (COLUMN, LINE, AREA), -1 = automatic. */
        public int type = -1;
        public boolean secondary;
        /** ARGB colour, 0 = automatic. */
        public int color;
        public int trend, trendN = 2;
        public boolean trendEq;
        public int errType;
        public double errVal = 1;

        public SeriesOpt copy() {
            SeriesOpt s = new SeriesOpt();
            s.type = type;
            s.secondary = secondary;
            s.color = color;
            s.trend = trend;
            s.trendN = trendN;
            s.trendEq = trendEq;
            s.errType = errType;
            s.errVal = errVal;
            return s;
        }

        String sig() {
            return type + "," + secondary + "," + color + "," + trend + "," + trendN + "," + trendEq + "," + errType + "," + errVal;
        }
    }

    public int kind;
    // ---- shapes and text boxes (kind == SHAPE) ----
    public int shape;
    public String text = "";
    /** ARGB, 0 = none. */
    public int fill = 0xFF4285F4, stroke = 0xFF1A56B8;
    public int strokeW = 2, textSize = 14, textColor = 0xFFFFFFFF;
    public boolean textBold;
    /** 0 left, 1 centre, 2 right. */
    public int textAlign = 1;
    public String name = "";
    /** Name of the pivot table this object belongs to (pivot charts, slicers, timelines). */
    public String pivot = "";
    /** Source column (slicer / timeline). */
    public int srcCol;
    /** Chart type (COLUMN ... COMBO). */
    public int ctype;
    /** Anchor cell and offset inside it (dp). */
    public int row, col;
    public float offX, offY;
    /** Size in dp at 100 % zoom. */
    public int w = 320, h = 220;

    // ---- chart of a cell range (range == null for pivot charts) ----
    public String srcSheet = "";
    public int[] range;
    public boolean byRows, hdrRow = true, hdrCol = true;
    // ---- chart options ----
    public int legend = 1;
    public boolean dataLabels;
    public boolean gridlines = true;
    public String xTitle = "", yTitle = "";
    public double yMin = Double.NaN, yMax = Double.NaN;
    public List<SeriesOpt> sopts = new ArrayList<>();

    // ---- cached content (refreshed whenever the pivot / range changes) ----
    public String title = "";
    public List<String> cats = new ArrayList<>(), series = new ArrayList<>(), items = new ArrayList<>();
    public List<double[]> data = new ArrayList<>();
    /** X values of a scatter chart (one per category). */
    public double[] xs = new double[0];
    /** Grid cells behind the chart: category labels and one value range per series {r0,c0,r1,c1}, or null. */
    public int[] catRange;
    public List<int[]> valRanges = new ArrayList<>();
    public double tMin = Double.NaN, tMax = Double.NaN;

    /** Runtime only. */
    public transient float scroll;
    public transient int seenVersion = -1;

    public boolean isRangeChart() {
        return kind == CHART && range != null;
    }

    public SeriesOpt sopt(int i) {
        while (sopts.size() <= i) sopts.add(new SeriesOpt());
        return sopts.get(i);
    }

    /** Effective chart type of series i (combo charts mix column, line and area). */
    public int seriesType(int i) {
        if (ctype != COMBO) return ctype;
        int t = i < sopts.size() ? sopts.get(i).type : -1;
        if (t >= 0) return t;
        return i == 0 ? COLUMN : LINE;
    }

    public FloatObj copy() {
        FloatObj o = new FloatObj();
        o.kind = kind;
        o.shape = shape;
        o.text = text;
        o.fill = fill;
        o.stroke = stroke;
        o.strokeW = strokeW;
        o.textSize = textSize;
        o.textColor = textColor;
        o.textBold = textBold;
        o.textAlign = textAlign;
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
        o.srcSheet = srcSheet;
        o.range = range == null ? null : range.clone();
        o.byRows = byRows;
        o.hdrRow = hdrRow;
        o.hdrCol = hdrCol;
        o.legend = legend;
        o.dataLabels = dataLabels;
        o.gridlines = gridlines;
        o.xTitle = xTitle;
        o.yTitle = yTitle;
        o.yMin = yMin;
        o.yMax = yMax;
        o.sopts = new ArrayList<>();
        for (SeriesOpt s : sopts) o.sopts.add(s.copy());
        o.title = title;
        o.cats = new ArrayList<>(cats);
        o.series = new ArrayList<>(series);
        o.items = new ArrayList<>(items);
        o.data = new ArrayList<>();
        for (double[] d : data) o.data.add(d.clone());
        o.xs = xs.clone();
        o.catRange = catRange == null ? null : catRange.clone();
        o.valRanges = new ArrayList<>();
        for (int[] r : valRanges) o.valRanges.add(r == null ? null : r.clone());
        o.tMin = tMin;
        o.tMax = tMax;
        return o;
    }

    /** Everything an undo step has to restore (cached data is rebuilt from the cells / the pivot). */
    public String sig() {
        StringBuilder sb = new StringBuilder();
        sb.append(shape).append(text).append(fill).append(stroke).append(strokeW).append(textSize).append(textColor).append(textBold).append(textAlign);
        sb.append(kind).append(',').append(name).append(',').append(pivot).append(',').append(srcCol).append(',').append(ctype).append(',')
                .append(row).append(',').append(col).append(',').append(offX).append(',').append(offY).append(',').append(w).append(',').append(h)
                .append(',').append(srcSheet).append(range == null ? "" : java.util.Arrays.toString(range)).append(byRows).append(hdrRow).append(hdrCol)
                .append(legend).append(dataLabels).append(gridlines).append(xTitle).append('|').append(yTitle).append(yMin).append(yMax).append(title);
        for (SeriesOpt s : sopts) sb.append(';').append(s.sig());
        return sb.toString();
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
        if (range != null) {
            int a = rows ? 0 : 1, b = rows ? 2 : 3;
            if (insert) {
                if (range[a] >= at) range[a] += n;
                if (range[b] >= at) range[b] += n;
            } else {
                int end = at + n - 1;
                if (range[a] > end) range[a] -= n;
                else if (range[a] >= at) range[a] = at;
                if (range[b] > end) range[b] -= n;
                else if (range[b] >= at) range[b] = Math.max(range[a], at - 1);
            }
        }
    }

    // ---------------- chart data from a cell range ----------------

    private static boolean isText(Cell c) {
        return c != null && !c.isEmpty() && !c.isNumeric && !c.isBool;
    }

    /** Guesses {firstRowIsHeader, firstColumnIsLabels} of a range like a spreadsheet would. */
    public static boolean[] detectLabels(Sheet s, int[] r, boolean scatter) {
        boolean row = false, colL = false;
        int textTop = 0, cells = 0;
        for (int c = r[1] + 1; c <= r[3]; c++) {
            Cell x = s.getIfPresent(r[0], c);
            if (x == null || x.isEmpty()) continue;
            cells++;
            if (isText(x)) textTop++;
        }
        row = cells > 0 && textTop == cells && r[2] > r[0];
        int textLeft = 0, left = 0;
        for (int i = r[0] + (row ? 1 : 0); i <= r[2]; i++) {
            Cell x = s.getIfPresent(i, r[1]);
            if (x == null || x.isEmpty()) continue;
            left++;
            if (isText(x)) textLeft++;
        }
        colL = left > 0 && (textLeft * 2 > left || scatter) && r[3] > r[1];
        if (!colL && left > 0 && r[3] > r[1] && scatter) colL = true;
        return new boolean[]{row, colL};
    }

    private static double numOf(Cell c) {
        return c != null && !c.isEmpty() && c.isNumeric && !c.isBool ? c.computedNumber : Double.NaN;
    }

    private static String textOf(Cell c, int fallback) {
        if (c == null || c.isEmpty()) return String.valueOf(fallback);
        return c.displayText();
    }

    /** Re-reads the cells behind a range chart. Returns false when the source sheet is gone. */
    public boolean refreshRange(Workbook wb, Sheet host) {
        if (range == null) return false;
        Sheet s = srcSheet.isEmpty() ? host : wb.find(srcSheet);
        if (s == null) return false;
        int r0 = range[0], c0 = range[1], r1 = range[2], c1 = range[3];
        boolean scatter = ctype == SCATTER;
        List<String> nc = new ArrayList<>(), ns = new ArrayList<>();
        List<double[]> nd = new ArrayList<>();
        List<int[]> vr = new ArrayList<>();
        int[] cr = null;
        int dr0 = r0 + (hdrRow ? 1 : 0), dc0 = c0 + (hdrCol ? 1 : 0);
        if (dr0 > r1 || dc0 > c1) {
            cats = nc;
            series = ns;
            data = nd;
            valRanges = vr;
            catRange = null;
            xs = new double[0];
            return true;
        }
        if (!byRows) {
            for (int r = dr0; r <= r1; r++) nc.add(hdrCol ? textOf(s.getIfPresent(r, c0), r - dr0 + 1) : String.valueOf(r - dr0 + 1));
            for (int c = dc0; c <= c1; c++) {
                ns.add(hdrRow ? textOf(s.getIfPresent(r0, c), c - dc0 + 1) : "Series " + (c - dc0 + 1));
                double[] d = new double[r1 - dr0 + 1];
                for (int r = dr0; r <= r1; r++) d[r - dr0] = numOf(s.getIfPresent(r, c));
                nd.add(d);
                vr.add(new int[]{dr0, c, r1, c});
            }
            if (hdrCol) cr = new int[]{dr0, c0, r1, c0};
            if (scatter) {
                xs = new double[r1 - dr0 + 1];
                for (int r = dr0; r <= r1; r++) xs[r - dr0] = hdrCol ? numOf(s.getIfPresent(r, c0)) : r - dr0 + 1;
            }
        } else {
            for (int c = dc0; c <= c1; c++) nc.add(hdrRow ? textOf(s.getIfPresent(r0, c), c - dc0 + 1) : String.valueOf(c - dc0 + 1));
            for (int r = dr0; r <= r1; r++) {
                ns.add(hdrCol ? textOf(s.getIfPresent(r, c0), r - dr0 + 1) : "Series " + (r - dr0 + 1));
                double[] d = new double[c1 - dc0 + 1];
                for (int c = dc0; c <= c1; c++) d[c - dc0] = numOf(s.getIfPresent(r, c));
                nd.add(d);
                vr.add(new int[]{r, dc0, r, c1});
            }
            if (hdrRow) cr = new int[]{r0, dc0, r0, c1};
            if (scatter) {
                xs = new double[c1 - dc0 + 1];
                for (int c = dc0; c <= c1; c++) xs[c - dc0] = hdrRow ? numOf(s.getIfPresent(r0, c)) : c - dc0 + 1;
            }
        }
        if (!scatter) xs = new double[0];
        cats = nc;
        series = ns;
        data = nd;
        valRanges = vr;
        catRange = cr;
        return true;
    }

    /** Sets the source range, detects headers and the series direction, and loads the data. */
    public boolean setRange(Workbook wb, Sheet host, int[] r) {
        range = r.clone();
        srcSheet = host.name;
        boolean[] d = detectLabels(host, range, ctype == SCATTER);
        hdrRow = d[0];
        hdrCol = d[1];
        byRows = (range[2] - range[0] + 1) < (range[3] - range[1] + 1);
        return refreshRange(wb, host);
    }

    // ---------------- save / load ----------------

    static String esc(String s) {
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

    private static String nums(double[] d) {
        StringBuilder sb = new StringBuilder();
        for (int j = 0; j < d.length; j++) {
            if (j > 0) sb.append(' ');
            sb.append(d[j]);
        }
        return sb.toString();
    }

    private static double[] parseNums(String t) {
        t = t.trim();
        String[] parts = t.isEmpty() ? new String[0] : t.split(" ");
        double[] v = new double[parts.length];
        for (int k = 0; k < parts.length; k++) {
            try {
                v[k] = Double.parseDouble(parts[k]);
            } catch (NumberFormatException ex) {
                v[k] = Double.NaN;
            }
        }
        return v;
    }

    /** XML of every floating object and sparkline group of the workbook, or null if there are none. */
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
                        .append("\" catr=\"").append(rangeText(o.catRange)).append("\" ssheet=\"").append(esc(o.srcSheet))
                        .append("\" range=\"").append(rangeText(o.range)).append("\" byrows=\"").append(o.byRows ? 1 : 0).append("\" hrow=\"").append(o.hdrRow ? 1 : 0)
                        .append("\" hcol=\"").append(o.hdrCol ? 1 : 0).append("\" legend=\"").append(o.legend).append("\" labels=\"").append(o.dataLabels ? 1 : 0)
                        .append("\" grid=\"").append(o.gridlines ? 1 : 0).append("\" xt=\"").append(esc(o.xTitle)).append("\" yt=\"").append(esc(o.yTitle))
                        .append("\" shape=\"").append(o.shape).append("\" text=\"").append(esc(o.text)).append("\" fill=\"").append(o.fill)
                        .append("\" stroke=\"").append(o.stroke).append("\" sw=\"").append(o.strokeW).append("\" tsize=\"").append(o.textSize)
                        .append("\" tcolor=\"").append(o.textColor).append("\" tbold=\"").append(o.textBold ? 1 : 0).append("\" talign=\"").append(o.textAlign)
                        .append("\" ymin=\"").append(o.yMin).append("\" ymax=\"").append(o.yMax).append("\" xs=\"").append(nums(o.xs)).append("\">");
                for (int i = 0; i < o.data.size(); i++) {
                    int[] vr = i < o.valRanges.size() ? o.valRanges.get(i) : null;
                    sb.append("<d r=\"").append(rangeText(vr)).append("\">").append(nums(o.data.get(i))).append("</d>");
                }
                for (SeriesOpt so : o.sopts) {
                    sb.append("<so type=\"").append(so.type).append("\" sec=\"").append(so.secondary ? 1 : 0).append("\" color=\"").append(so.color)
                            .append("\" trend=\"").append(so.trend).append("\" tn=\"").append(so.trendN).append("\" teq=\"").append(so.trendEq ? 1 : 0)
                            .append("\" et=\"").append(so.errType).append("\" ev=\"").append(so.errVal).append("\"/>");
                }
                sb.append("</float>");
            }
            for (Sparkline sp : s.sparklines) sb.append(sp.toXml(s.name));
        }
        if (sb.length() == 0) return null;
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<floats>" + sb + "</floats>";
    }

    static int iv(Element e, String a, int d) {
        try {
            return e.hasAttribute(a) ? Integer.parseInt(e.getAttribute(a)) : d;
        } catch (NumberFormatException ex) {
            return d;
        }
    }

    static double dv(Element e, String a, double d) {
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
                if (e.getTagName().equals("spark")) {
                    host.sparklines.add(Sparkline.fromXml(e));
                    continue;
                }
                FloatObj o = new FloatObj();
                o.kind = iv(e, "kind", CHART);
                o.shape = iv(e, "shape", 0);
                o.text = e.getAttribute("text");
                o.fill = iv(e, "fill", 0xFF4285F4);
                o.stroke = iv(e, "stroke", 0xFF1A56B8);
                o.strokeW = iv(e, "sw", 2);
                o.textSize = iv(e, "tsize", 14);
                o.textColor = iv(e, "tcolor", 0xFFFFFFFF);
                o.textBold = iv(e, "tbold", 0) == 1;
                o.textAlign = iv(e, "talign", 1);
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
                o.srcSheet = e.getAttribute("ssheet");
                o.range = parseRange(e.getAttribute("range"));
                o.byRows = iv(e, "byrows", 0) == 1;
                o.hdrRow = iv(e, "hrow", 1) == 1;
                o.hdrCol = iv(e, "hcol", 1) == 1;
                o.legend = iv(e, "legend", 1);
                o.dataLabels = iv(e, "labels", 0) == 1;
                o.gridlines = iv(e, "grid", 1) == 1;
                o.xTitle = e.getAttribute("xt");
                o.yTitle = e.getAttribute("yt");
                o.yMin = dv(e, "ymin", Double.NaN);
                o.yMax = dv(e, "ymax", Double.NaN);
                o.xs = parseNums(e.getAttribute("xs"));
                for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
                    if (!(n instanceof Element)) continue;
                    Element d = (Element) n;
                    if (d.getTagName().equals("d")) {
                        o.data.add(parseNums(d.getTextContent()));
                        o.valRanges.add(parseRange(d.getAttribute("r")));
                    } else if (d.getTagName().equals("so")) {
                        SeriesOpt so = new SeriesOpt();
                        so.type = iv(d, "type", -1);
                        so.secondary = iv(d, "sec", 0) == 1;
                        so.color = iv(d, "color", 0);
                        so.trend = iv(d, "trend", 0);
                        so.trendN = iv(d, "tn", 2);
                        so.trendEq = iv(d, "teq", 0) == 1;
                        so.errType = iv(d, "et", 0);
                        so.errVal = dv(d, "ev", 1);
                        o.sopts.add(so);
                    }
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
