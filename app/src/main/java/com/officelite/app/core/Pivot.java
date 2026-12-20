package com.officelite.app.core;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * A pivot table: a summary of a source range (header row + records) laid out into the cells of a sheet. The
 * definition lives on the sheet; {@link #render} writes the result into the cells and can be repeated to refresh.
 */
public final class Pivot {
    public static final int SUM = 0, COUNT = 1, AVERAGE = 2, MAX = 3, MIN = 4, PRODUCT = 5, COUNT_NUMS = 6,
            STDEV = 7, STDEVP = 8, VAR = 9, VARP = 10;
    public static final String[] FUNC_NAMES = {"Sum", "Count", "Average", "Max", "Min", "Product", "Count Numbers",
            "StdDev", "StdDevp", "Var", "Varp"};
    public static final int SA_NORMAL = 0, SA_PCT_GRAND = 1, SA_PCT_ROW = 2, SA_PCT_COL = 3, SA_RUNNING = 4, SA_DIFF = 5, SA_RANK = 6;
    public static final String[] SHOW_AS = {"No calculation", "% of grand total", "% of row total", "% of column total",
            "Running total (down)", "Difference from previous", "Rank largest to smallest"};
    public static final int G_NONE = 0, G_YEAR = 1, G_QUARTER = 2, G_MONTH = 3, G_DAY = 4, G_NUMBER = 5;
    public static final String[] GROUP_NAMES = {"No grouping", "Years", "Quarters", "Months", "Days", "Number ranges"};
    public static final int ORD_ASC = 0, ORD_DESC = 1, ORD_VAL_DESC = 2, ORD_VAL_ASC = 3;
    private static final String[] MON = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};
    private static final char SEP = '\u0001';

    // ---------------- definition ----------------

    /** A source column placed in the rows, columns or filters area. */
    public static final class Field {
        public int col;
        public String name = "";
        public int group = G_NONE;
        public double gStart, gEnd, gStep = 10;
        public boolean autoRange = true;
        public int order = ORD_ASC;
        /** Items left out (lower-case item text). */
        public Set<String> hidden = new LinkedHashSet<>();
        public boolean subtotal = true;

        public Field copy() {
            Field f = new Field();
            f.col = col;
            f.name = name;
            f.group = group;
            f.gStart = gStart;
            f.gEnd = gEnd;
            f.gStep = gStep;
            f.autoRange = autoRange;
            f.order = order;
            f.hidden = new LinkedHashSet<>(hidden);
            f.subtotal = subtotal;
            return f;
        }

        String sig() {
            return col + "," + name + "," + group + "," + gStart + "," + gEnd + "," + gStep + "," + autoRange + "," + order + "," + hidden + "," + subtotal;
        }
    }

    /** A source column summarised in the cells of the table. */
    public static final class Value {
        public int col;
        public String name = "";
        public int func = SUM;
        public int showAs = SA_NORMAL;
        /** CellFormat name used for the numbers ("" = General). */
        public String fmt = "";

        public Value copy() {
            Value v = new Value();
            v.col = col;
            v.name = name;
            v.func = func;
            v.showAs = showAs;
            v.fmt = fmt;
            return v;
        }

        String sig() {
            return col + "," + name + "," + func + "," + showAs + "," + fmt;
        }
    }

    /** A slicer: an item picker on one source column that filters the source records. */
    public static final class Slicer {
        public int col;
        public String name = "";
        public Set<String> hidden = new LinkedHashSet<>();

        public Slicer copy() {
            Slicer s = new Slicer();
            s.col = col;
            s.name = name;
            s.hidden = new LinkedHashSet<>(hidden);
            return s;
        }

        String sig() {
            return col + "," + name + "," + hidden;
        }
    }

    /** A timeline: a date range on one source column. NaN = open end. */
    public static final class Timeline {
        public int col;
        public String name = "";
        public double from = Double.NaN, to = Double.NaN;

        public Timeline copy() {
            Timeline t = new Timeline();
            t.col = col;
            t.name = name;
            t.from = from;
            t.to = to;
            return t;
        }

        String sig() {
            return col + "," + name + "," + from + "," + to;
        }
    }

    public String name = "PivotTable1";
    public String srcSheet = "";
    /** Source {r0, c0, r1, c1}; the first row holds the field names. */
    public int[] src = new int[4];
    public int destRow, destCol;
    /** Cells the last render wrote {r0,c0,r1,c1}, or null. */
    public int[] lastRect;
    public final List<Field> rows = new ArrayList<>(), cols = new ArrayList<>(), filters = new ArrayList<>();
    public final List<Value> values = new ArrayList<>();
    public final List<Slicer> slicers = new ArrayList<>();
    public final List<Timeline> timelines = new ArrayList<>();
    public boolean grandRows = true, grandCols = true, subtotals = true;

    public Pivot copy() {
        Pivot p = new Pivot();
        p.name = name;
        p.srcSheet = srcSheet;
        p.src = src.clone();
        p.destRow = destRow;
        p.destCol = destCol;
        p.lastRect = lastRect == null ? null : lastRect.clone();
        for (Field f : rows) p.rows.add(f.copy());
        for (Field f : cols) p.cols.add(f.copy());
        for (Field f : filters) p.filters.add(f.copy());
        for (Value v : values) p.values.add(v.copy());
        for (Slicer s : slicers) p.slicers.add(s.copy());
        for (Timeline t : timelines) p.timelines.add(t.copy());
        p.grandRows = grandRows;
        p.grandCols = grandCols;
        p.subtotals = subtotals;
        return p;
    }

    public String sig() {
        StringBuilder sb = new StringBuilder(name).append('|').append(srcSheet).append(java.util.Arrays.toString(src))
                .append(destRow).append(',').append(destCol).append(java.util.Arrays.toString(lastRect))
                .append(grandRows).append(grandCols).append(subtotals);
        for (Field f : rows) sb.append("|R").append(f.sig());
        for (Field f : cols) sb.append("|C").append(f.sig());
        for (Field f : filters) sb.append("|F").append(f.sig());
        for (Value v : values) sb.append("|V").append(v.sig());
        for (Slicer s : slicers) sb.append("|S").append(s.sig());
        for (Timeline t : timelines) sb.append("|T").append(t.sig());
        return sb.toString();
    }

    // ---------------- source access ----------------

    public Sheet sourceSheet(Workbook wb) {
        return wb.find(srcSheet);
    }

    /** Field names (the header row of the source range). */
    public List<String> fieldNames(Workbook wb) {
        List<String> out = new ArrayList<>();
        Sheet s = sourceSheet(wb);
        for (int c = src[1]; c <= src[3]; c++) {
            String t = s == null ? "" : s.get(src[0], c).displayText().trim();
            out.add(t.isEmpty() ? "Column " + Sheet.colToLetters(c) : t);
        }
        return out;
    }

    public String fieldName(Workbook wb, int col) {
        List<String> n = fieldNames(wb);
        int i = col - src[1];
        return i >= 0 && i < n.size() ? n.get(i) : "Column " + Sheet.colToLetters(col);
    }

    public Field newField(Workbook wb, int col) {
        Field f = new Field();
        f.col = col;
        f.name = fieldName(wb, col);
        return f;
    }

    public Value newValue(Workbook wb, int col, int func) {
        Value v = new Value();
        v.col = col;
        v.func = func;
        v.name = FUNC_NAMES[func] + " of " + fieldName(wb, col);
        return v;
    }

    /** True when most of the column's data is numbers (a good default for the Values area). */
    public boolean numericColumn(Workbook wb, int col) {
        Sheet s = sourceSheet(wb);
        if (s == null) return false;
        int n = 0, t = 0;
        for (int r = src[0] + 1; r <= src[2]; r++) {
            Cell c = s.getIfPresent(r, col);
            if (c == null || c.isEmpty()) continue;
            t++;
            if (c.isNumeric && !c.isBool) n++;
        }
        return t > 0 && n * 2 >= t;
    }

    public boolean dateColumn(Workbook wb, int col) {
        Sheet s = sourceSheet(wb);
        if (s == null) return false;
        for (int r = src[0] + 1; r <= src[2]; r++) {
            Cell c = s.getIfPresent(r, col);
            if (c == null || c.isEmpty()) continue;
            return c.isNumeric && !c.isBool && (c.format == CellFormat.DATE || c.format == CellFormat.TIME
                    || (c.format == CellFormat.CUSTOM && NumFmt.isDateCode(c.numFmt)));
        }
        return false;
    }

    // ---------------- items ----------------

    private static final class Item {
        String label;
        String id;
        double sort;
        boolean num;
        boolean blank;
    }

    private static Item blankItem() {
        Item i = new Item();
        i.label = "(blank)";
        i.id = "(blank)";
        i.blank = true;
        return i;
    }

    private static String fmtNum(double v) {
        return v == Math.rint(v) && Math.abs(v) < 1e15 ? String.valueOf((long) v) : FormulaEngine.general(v);
    }

    private static Item itemOf(Field f, Cell c) {
        if (c == null || c.isEmpty() || c.error != null) return blankItem();
        Item it = new Item();
        if (f.group != G_NONE) {
            if (!c.isNumeric || c.isBool) return blankItem();
            double v = c.computedNumber;
            it.num = true;
            if (f.group == G_NUMBER) {
                double step = f.gStep > 0 ? f.gStep : 1;
                if (v < f.gStart && !f.autoRange) {
                    it.label = "<" + fmtNum(f.gStart);
                    it.sort = Double.NEGATIVE_INFINITY;
                } else if (v > f.gEnd && !f.autoRange) {
                    it.label = ">" + fmtNum(f.gEnd);
                    it.sort = Double.POSITIVE_INFINITY;
                } else {
                    double idx = Math.floor((v - f.gStart) / step + 1e-9);
                    double lo = f.gStart + idx * step, hi = lo + step;
                    boolean whole = lo == Math.rint(lo) && step == Math.rint(step);
                    it.label = fmtNum(lo) + "-" + fmtNum(whole ? hi - 1 : hi);
                    it.sort = lo;
                }
            } else {
                long[] ymd = FormulaEngine.civilFromDays((long) Math.floor(v) - FnMath.EPOCH);
                int m = (int) ymd[1];
                switch (f.group) {
                    case G_YEAR:
                        it.label = String.valueOf(ymd[0]);
                        it.sort = ymd[0];
                        break;
                    case G_QUARTER:
                        it.label = "Qtr" + ((m - 1) / 3 + 1);
                        it.sort = (m - 1) / 3;
                        break;
                    case G_MONTH:
                        it.label = MON[m - 1];
                        it.sort = m;
                        break;
                    default:
                        it.label = ymd[2] + "-" + MON[m - 1];
                        it.sort = m * 100 + ymd[2];
                }
            }
        } else if (c.isNumeric && !c.isBool) {
            it.num = true;
            it.sort = c.computedNumber;
            it.label = c.displayText();
        } else {
            it.label = c.displayText();
            if (it.label.isEmpty()) return blankItem();
        }
        it.id = it.label.toLowerCase(Locale.ROOT);
        return it;
    }

    private static int compareItems(Item a, Item b, boolean desc) {
        if (a.blank != b.blank) return a.blank ? 1 : -1; // (blank) always last
        int c;
        if (a.num != b.num) c = a.num ? -1 : 1;
        else if (a.num) c = Double.compare(a.sort, b.sort);
        else c = a.label.compareToIgnoreCase(b.label);
        return desc && !(a.blank && b.blank) ? -c : c;
    }

    /** Fixes automatic number ranges (start at the smallest value of the data); called before every build. */
    public void prepare(Workbook wb) {
        for (List<Field> fl : java.util.Arrays.asList(rows, cols, filters)) {
            for (Field f : fl) {
                if (f.group == G_NUMBER && f.autoRange) {
                    double[] nr = numberRange(wb, f.col);
                    if (nr != null) {
                        double step = f.gStep > 0 ? f.gStep : 1;
                        f.gStart = Math.floor(nr[0] / step) * step;
                        f.gEnd = nr[1];
                    }
                }
            }
        }
    }

    /** Item text of a source cell for a field (grouping applied), as shown in the table. */
    public static String itemLabel(Field f, Cell c) {
        return itemOf(f, c).label;
    }

    /** Item text of a number for a number-grouped field. */
    public static String labelForNumber(Field f, double v) {
        Cell c = new Cell(fmtNum(v));
        c.isNumeric = true;
        c.computedNumber = v;
        return itemOf(f, c).label;
    }

    /** Rows above the table body taken by filters, slicers and timelines (including the blank row). */
    public int filterAreaRows() {
        int n = filters.size() + slicers.size() + timelines.size();
        return n > 0 ? n + 1 : 0;
    }

    private Slicer slicerOf(int col) {
        for (Slicer s : slicers) if (s.col == col) return s;
        return null;
    }

    private Timeline timelineOf(int col) {
        for (Timeline t : timelines) if (t.col == col) return t;
        return null;
    }

    private FloatObj floatOf(Sheet host, int kind, int col) {
        for (FloatObj o : host.floats) if (o.pivot.equals(name) && o.kind == kind && (kind == FloatObj.CHART || o.srcCol == col)) return o;
        return null;
    }

    /** Next free spot to the right of the table for a new object of the given height (dp). */
    private void place(Sheet host, FloatObj o) {
        int row = lastRect == null ? destRow : lastRect[0];
        int col = lastRect == null ? destCol + 4 : lastRect[3] + 2;
        for (FloatObj f : host.floats) {
            if (f == o || !f.pivot.equals(name)) continue;
            row = Math.max(row, f.row + (int) Math.ceil((f.offY + f.h) / 20.0) + 1);
        }
        o.row = row;
        o.col = col;
    }

    /** Keeps the slicer / timeline panels and charts of this pivot in step with its definition and data. */
    void refreshFloats(Workbook wb, Sheet host, Grid g) {
        for (java.util.Iterator<FloatObj> it = host.floats.iterator(); it.hasNext(); ) {
            FloatObj o = it.next();
            if (!o.pivot.equals(name)) continue;
            if ((o.kind == FloatObj.SLICER && slicerOf(o.srcCol) == null) || (o.kind == FloatObj.TIMELINE && timelineOf(o.srcCol) == null)) it.remove();
        }
        for (Slicer s : slicers) {
            if (floatOf(host, FloatObj.SLICER, s.col) != null) continue;
            FloatObj o = new FloatObj();
            o.kind = FloatObj.SLICER;
            o.pivot = name;
            o.srcCol = s.col;
            o.name = s.name;
            o.w = 200;
            o.h = 190;
            place(host, o);
            host.floats.add(o);
        }
        for (Timeline t : timelines) {
            if (floatOf(host, FloatObj.TIMELINE, t.col) != null) continue;
            FloatObj o = new FloatObj();
            o.kind = FloatObj.TIMELINE;
            o.pivot = name;
            o.srcCol = t.col;
            o.name = t.name;
            o.w = 360;
            o.h = 120;
            place(host, o);
            host.floats.add(o);
        }
        for (FloatObj o : host.floats) {
            if (!o.pivot.equals(name)) continue;
            if (o.kind == FloatObj.CHART) {
                o.title = name;
                o.cats = new ArrayList<>(g.chartCategories);
                o.series = new ArrayList<>(g.chartSeries);
                o.data = new ArrayList<>();
                for (double[] d : g.chartData) o.data.add(d.clone());
                o.catRange = null;
                o.valRanges = new ArrayList<>();
                int n = g.chartRows.size();
                boolean contiguous = n > 0;
                for (int i = 1; i < n && contiguous; i++) contiguous = g.chartRows.get(i) == g.chartRows.get(i - 1) + 1;
                if (contiguous) {
                    if (rows.size() == 1) {
                        o.catRange = new int[]{destRow + g.chartRows.get(0), destCol, destRow + g.chartRows.get(n - 1), destCol};
                    }
                    for (int sIdx = 0; sIdx < g.chartCols.size(); sIdx++) {
                        int c = destCol + g.chartCols.get(sIdx);
                        o.valRanges.add(new int[]{destRow + g.chartRows.get(0), c, destRow + g.chartRows.get(n - 1), c});
                    }
                } else {
                    for (int sIdx = 0; sIdx < g.chartCols.size(); sIdx++) o.valRanges.add(null);
                }
            } else if (o.kind == FloatObj.SLICER) {
                Field tmp = new Field();
                tmp.col = o.srcCol;
                o.items = itemLabels(wb, tmp);
                Slicer s = slicerOf(o.srcCol);
                if (s != null) o.name = s.name;
            } else {
                double[] nr = dateRange(wb, o.srcCol);
                o.tMin = nr == null ? Double.NaN : nr[0];
                o.tMax = nr == null ? Double.NaN : nr[1];
                Timeline t = timelineOf(o.srcCol);
                if (t != null) o.name = t.name;
            }
        }
    }

    /** Earliest and latest date of a source column {min, max} (whole days), or null. */
    public double[] dateRange(Workbook wb, int col) {
        double[] r = numberRange(wb, col);
        return r == null ? null : new double[]{Math.floor(r[0]), Math.floor(r[1])};
    }

    /** Creates the chart object of this pivot on the host sheet (or returns the existing one). */
    public FloatObj ensureChart(Workbook wb, Sheet host) {
        FloatObj o = floatOf(host, FloatObj.CHART, 0);
        if (o == null) {
            o = new FloatObj();
            o.kind = FloatObj.CHART;
            o.pivot = name;
            o.name = name + " chart";
            o.w = 400;
            o.h = 260;
            place(host, o);
            host.floats.add(o);
        }
        Grid g = build(wb);
        if (g.error == null) refreshFloats(wb, host, g);
        return o;
    }

    /** Serial number of a calendar date. */
    public static double serial(int y, int m, int d) {
        return (double) (FormulaEngine.daysFromCivil(y, m, d) + FnMath.EPOCH);
    }

    /** {year, month, day} of a serial number. */
    public static int[] ymd(double serial) {
        long[] r = FormulaEngine.civilFromDays((long) Math.floor(serial) - FnMath.EPOCH);
        return new int[]{(int) r[0], (int) r[1], (int) r[2]};
    }

    /** Pivot slicer of a source column, or null. */
    public Slicer slicerFor(int col) {
        return slicerOf(col);
    }

    /** Pivot timeline of a source column, or null. */
    public Timeline timelineFor(int col) {
        return timelineOf(col);
    }

    /** A number without a trailing .0 (for edit boxes). */
    public static String fmtPlain(double v) {
        return fmtNum(v);
    }

    /** Distinct item texts of a field in display order (grouping applied), for item pick lists. */
    public List<String> itemLabels(Workbook wb, Field f) {
        Sheet s = sourceSheet(wb);
        List<String> out = new ArrayList<>();
        if (s == null) return out;
        Map<String, Item> seen = new LinkedHashMap<>();
        for (int r = src[0] + 1; r <= src[2]; r++) {
            Item it = itemOf(f, s.getIfPresent(r, f.col));
            if (!seen.containsKey(it.id)) seen.put(it.id, it);
        }
        List<Item> l = new ArrayList<>(seen.values());
        final boolean desc = f.order == ORD_DESC;
        java.util.Collections.sort(l, new java.util.Comparator<Item>() {
            @Override
            public int compare(Item a, Item b) {
                return compareItems(a, b, desc);
            }
        });
        for (Item it : l) out.add(it.label);
        return out;
    }

    /** Smallest and largest number in a source column {min, max}, or null when it has none. */
    public double[] numberRange(Workbook wb, int col) {
        Sheet s = sourceSheet(wb);
        if (s == null) return null;
        double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
        for (int r = src[0] + 1; r <= src[2]; r++) {
            Cell c = s.getIfPresent(r, col);
            if (c == null || c.isEmpty() || !c.isNumeric || c.isBool) continue;
            lo = Math.min(lo, c.computedNumber);
            hi = Math.max(hi, c.computedNumber);
        }
        return lo > hi ? null : new double[]{lo, hi};
    }

    /** A date serial as yyyy-mm-dd; NaN gives an empty text. */
    public static String dateText(double serial) {
        if (Double.isNaN(serial)) return "";
        long[] ymd = FormulaEngine.civilFromDays((long) Math.floor(serial) - FnMath.EPOCH);
        return String.format(Locale.ROOT, "%04d-%02d-%02d", ymd[0], ymd[1], ymd[2]);
    }

    /** Parses yyyy-mm-dd, d/m/yyyy or any date NumFmt understands; empty text gives NaN, bad text gives null. */
    public static Double parseDateInput(String text) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty()) return Double.NaN;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(\\d{4})-(\\d{1,2})-(\\d{1,2})$").matcher(t);
        if (m.matches()) {
            long y = Long.parseLong(m.group(1)), mo = Long.parseLong(m.group(2)), d = Long.parseLong(m.group(3));
            if (mo < 1 || mo > 12 || d < 1 || d > 31) return null;
            return (double) (FormulaEngine.daysFromCivil(y, mo, d) + FnMath.EPOCH);
        }
        Double v = NumFmt.parseDateTime(t);
        return v == null ? null : Math.floor(v);
    }

    // ---------------- accumulation ----------------

    private static final class Acc {
        long n, nums;
        double sum, prod = 1, min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY, mean, m2;

        void add(Cell c) {
            if (c == null || c.isEmpty()) return;
            n++;
            if (!c.isNumeric || c.isBool || c.error != null) return;
            double v = c.computedNumber;
            nums++;
            sum += v;
            prod *= v;
            min = Math.min(min, v);
            max = Math.max(max, v);
            double d = v - mean;
            mean += d / nums;
            m2 += d * (v - mean);
        }

        /** NaN when the function has no result. */
        double result(int func) {
            switch (func) {
                case COUNT: return n;
                case COUNT_NUMS: return nums;
                case SUM: return nums == 0 ? 0 : sum;
                case AVERAGE: return nums == 0 ? Double.NaN : sum / nums;
                case MAX: return nums == 0 ? 0 : max;
                case MIN: return nums == 0 ? 0 : min;
                case PRODUCT: return nums == 0 ? 0 : prod;
                case STDEV: return nums < 2 ? Double.NaN : Math.sqrt(m2 / (nums - 1));
                case STDEVP: return nums < 1 ? Double.NaN : Math.sqrt(m2 / nums);
                case VAR: return nums < 2 ? Double.NaN : m2 / (nums - 1);
                case VARP: return nums < 1 ? Double.NaN : m2 / nums;
                default: return Double.NaN;
            }
        }
    }

    // ---------------- the computed table ----------------

    /** The result of a calculation: text / numbers / styles ready to be written or charted. */
    public static final class Grid {
        public int rows, cols;
        public String[][] text;
        public double[][] num;
        public boolean[][] isNum;
        /** 0 plain, 1 header, 2 subtotal, 3 grand total, 4 data, 5 filter area. */
        public byte[][] style;
        /** Value field index for data cells, else -1. */
        public int[][] valueIdx;
        public List<String> chartCategories = new ArrayList<>();
        public List<String> chartSeries = new ArrayList<>();
        public List<double[]> chartData = new ArrayList<>();
        /** Grid rows of the chart categories and grid columns of the chart series (relative to the table's top-left cell). */
        public List<Integer> chartRows = new ArrayList<>(), chartCols = new ArrayList<>();
        public String error;

        Grid(int r, int c) {
            rows = r;
            cols = c;
            text = new String[r][c];
            num = new double[r][c];
            isNum = new boolean[r][c];
            style = new byte[r][c];
            valueIdx = new int[r][c];
            for (int[] row : valueIdx) java.util.Arrays.fill(row, -1);
        }
    }

    private static final class Spec {
        Item[] tuple;
        int level; // number of items in the prefix
        boolean subtotal, grand;
        String key() {
            return keyOf(tuple, level);
        }
    }

    private static String keyOf(Item[] t, int len) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < len; i++) sb.append(t[i].id).append(SEP);
        return sb.toString();
    }

    private boolean passes(Set<String> hidden, Item it) {
        return !hidden.contains(it.id);
    }

    /** Builds the table from the current source data. */
    public Grid build(Workbook wb) {
        Sheet s = sourceSheet(wb);
        if (s == null) return error("The source sheet \"" + srcSheet + "\" no longer exists.");
        if (src[2] <= src[0]) return error("The source range needs a header row and at least one record.");
        final int R = rows.size(), C = cols.size(), V = values.size();
        prepare(wb);
        // ---- select the records ----
        List<Integer> recs = new ArrayList<>();
        Item[][] rowItems = new Item[src[2] - src[0]][];
        Item[][] colItems = new Item[src[2] - src[0]][];
        for (int r = src[0] + 1; r <= src[2]; r++) {
            boolean ok = true;
            for (Field f : filters) if (!passes(f.hidden, itemOf(f, s.getIfPresent(r, f.col)))) ok = false;
            for (Slicer sl : slicers) {
                if (sl.hidden.isEmpty()) continue;
                Field tmp = new Field();
                tmp.col = sl.col;
                if (!passes(sl.hidden, itemOf(tmp, s.getIfPresent(r, sl.col)))) ok = false;
            }
            for (Timeline t : timelines) {
                if (Double.isNaN(t.from) && Double.isNaN(t.to)) continue;
                Cell c = s.getIfPresent(r, t.col);
                if (c == null || !c.isNumeric || c.isBool || c.isEmpty()) {
                    ok = false;
                    continue;
                }
                double d = Math.floor(c.computedNumber);
                if ((!Double.isNaN(t.from) && d < t.from) || (!Double.isNaN(t.to) && d > t.to)) ok = false;
            }
            if (!ok) continue;
            Item[] ri = new Item[R], ci = new Item[C];
            for (int i = 0; i < R && ok; i++) {
                ri[i] = itemOf(rows.get(i), s.getIfPresent(r, rows.get(i).col));
                if (!passes(rows.get(i).hidden, ri[i])) ok = false;
            }
            for (int i = 0; i < C && ok; i++) {
                ci[i] = itemOf(cols.get(i), s.getIfPresent(r, cols.get(i).col));
                if (!passes(cols.get(i).hidden, ci[i])) ok = false;
            }
            if (!ok) continue;
            recs.add(r);
            rowItems[r - src[0] - 1] = ri;
            colItems[r - src[0] - 1] = ci;
        }
        // ---- accumulate at every prefix pair ----
        Map<String, Acc[]> acc = new HashMap<>();
        Map<String, Item[]> rowTuples = new LinkedHashMap<>(), colTuples = new LinkedHashMap<>();
        final int VV = Math.max(V, 1);
        for (int r : recs) {
            Item[] ri = rowItems[r - src[0] - 1], ci = colItems[r - src[0] - 1];
            rowTuples.put(keyOf(ri, R), ri);
            colTuples.put(keyOf(ci, C), ci);
            for (int a = 0; a <= R; a++) {
                String rk = keyOf(ri, a);
                for (int b = 0; b <= C; b++) {
                    String k = rk + "\u0002" + keyOf(ci, b);
                    Acc[] arr = acc.get(k);
                    if (arr == null) {
                        arr = new Acc[VV];
                        for (int i = 0; i < VV; i++) arr[i] = new Acc();
                        acc.put(k, arr);
                    }
                    for (int i = 0; i < V; i++) arr[i].add(s.getIfPresent(r, values.get(i).col));
                    if (V == 0) arr[0].n++;
                }
            }
        }
        // ---- order the tuples ----
        final Map<String, Acc[]> accF = acc;
        List<Item[]> rowList = new ArrayList<>(rowTuples.values()), colList = new ArrayList<>(colTuples.values());
        sortTuples(rowList, rows, accF, true);
        sortTuples(colList, cols, accF, false);
        // ---- specs (leaf + subtotal) ----
        List<Spec> rs = specs(rowList, rows, R);
        List<Spec> cs = specs(colList, cols, C);
        if (grandCols && C > 0) {
            Spec g = new Spec();
            g.tuple = new Item[0];
            g.level = 0;
            g.grand = true;
            cs.add(g);
        }
        if (grandRows && R > 0) {
            Spec g = new Spec();
            g.tuple = new Item[0];
            g.level = 0;
            g.grand = true;
            rs.add(g);
        }
        // ---- geometry ----
        int filterRows = filters.size() + slicers.size() + timelines.size();
        int top = filterRows > 0 ? filterRows + 1 : 0;
        int rowLabelCols = Math.max(R, 1);
        int hr = C > 0 ? 1 + C + (V > 1 ? 1 : 0) : 1;
        int perCol = Math.max(V, 1);
        int totalCols = rowLabelCols + cs.size() * perCol;
        int totalRows = top + hr + rs.size();
        Grid g = new Grid(totalRows, Math.max(totalCols, 2));
        // filter area
        int fr = 0;
        for (Field f : filters) {
            g.text[fr][0] = f.name;
            g.style[fr][0] = 5;
            g.text[fr][1] = hiddenSummary(f.hidden, s, f);
            fr++;
        }
        for (Slicer sl : slicers) {
            g.text[fr][0] = "Slicer: " + (sl.name.isEmpty() ? fieldName(wb, sl.col) : sl.name);
            g.style[fr][0] = 5;
            g.text[fr][1] = sl.hidden.isEmpty() ? "(All)" : "(" + sl.hidden.size() + " hidden)";
            fr++;
        }
        for (Timeline t : timelines) {
            g.text[fr][0] = "Timeline: " + (t.name.isEmpty() ? fieldName(wb, t.col) : t.name);
            g.style[fr][0] = 5;
            g.text[fr][1] = (Double.isNaN(t.from) ? "..." : NumFmt.format(t.from, "yyyy-mm-dd")) + " to "
                    + (Double.isNaN(t.to) ? "..." : NumFmt.format(t.to, "yyyy-mm-dd"));
            fr++;
        }
        // headers
        int h0 = top;
        if (C > 0) {
            StringBuilder cn = new StringBuilder();
            for (int i = 0; i < C; i++) cn.append(i > 0 ? " / " : "").append(cols.get(i).name);
            if (V == 1) {
                g.text[h0][0] = values.get(0).name;
                g.style[h0][0] = 1;
            }
            g.text[h0][rowLabelCols] = cn.toString();
            g.style[h0][rowLabelCols] = 1;
            String[] prevKey = new String[C];
            for (int k = 0; k < cs.size(); k++) {
                Spec sp = cs.get(k);
                int cc = rowLabelCols + k * perCol;
                for (int j = 0; j < C; j++) {
                    String lab = null;
                    if (sp.grand) {
                        lab = j == 0 ? "Grand Total" : null;
                    } else if (sp.subtotal) {
                        lab = j == sp.level - 1 ? sp.tuple[j].label + " Total" : null;
                    } else {
                        String own = keyOf(sp.tuple, j + 1);
                        if (!own.equals(prevKey[j])) lab = sp.tuple[j].label;
                        prevKey[j] = own;
                    }
                    g.text[h0 + 1 + j][cc] = lab;
                    g.style[h0 + 1 + j][cc] = (sp.subtotal || sp.grand) ? (byte) 3 : (byte) 1;
                }
            }
            if (V > 1) {
                for (int k = 0; k < cs.size(); k++) {
                    for (int v = 0; v < V; v++) {
                        g.text[h0 + 1 + C][rowLabelCols + k * perCol + v] = values.get(v).name;
                        g.style[h0 + 1 + C][rowLabelCols + k * perCol + v] = 1;
                    }
                }
            }
        }
        int lastHeader = h0 + hr - 1;
        for (int i = 0; i < R; i++) {
            g.text[lastHeader][i] = rows.get(i).name;
            g.style[lastHeader][i] = 1;
        }
        if (R == 0 && C == 0) {
            for (int v = 0; v < V; v++) {
                g.text[lastHeader][rowLabelCols + v] = values.get(v).name;
                g.style[lastHeader][rowLabelCols + v] = 1;
            }
        } else if (C == 0) {
            for (int v = 0; v < V; v++) {
                g.text[lastHeader][rowLabelCols + v] = values.get(v).name;
                g.style[lastHeader][rowLabelCols + v] = 1;
            }
        }
        // ---- raw values ----
        int dr0 = top + hr;
        double[][] raw = new double[rs.size()][cs.size() * perCol];
        boolean[][] has = new boolean[rs.size()][cs.size() * perCol];
        for (int i = 0; i < rs.size(); i++) {
            Spec rsp = rs.get(i);
            for (int k = 0; k < cs.size(); k++) {
                Spec csp = cs.get(k);
                Acc[] a = acc.get(keyOf(rsp.tuple, rsp.level) + "\u0002" + keyOf(csp.tuple, csp.level));
                if (a == null) continue;
                for (int v = 0; v < perCol; v++) {
                    if (V == 0) continue;
                    double x = a[v].result(values.get(v).func);
                    int cc = k * perCol + v;
                    if (!Double.isNaN(x)) {
                        raw[i][cc] = x;
                        has[i][cc] = true;
                    }
                }
            }
        }
        // ---- show values as ----
        double[][] val = new double[rs.size()][cs.size() * perCol];
        for (int i = 0; i < rs.size(); i++) System.arraycopy(raw[i], 0, val[i], 0, val[i].length);
        for (int v = 0; v < V; v++) {
            Value vf = values.get(v);
            if (vf.showAs == SA_NORMAL) continue;
            int[] leafPrev = new int[cs.size()];
            java.util.Arrays.fill(leafPrev, -1);
            double[] running = new double[cs.size()];
            for (int k = 0; k < cs.size(); k++) running[k] = 0;
            String prevParent = null;
            for (int i = 0; i < rs.size(); i++) {
                Spec rsp = rs.get(i);
                for (int k = 0; k < cs.size(); k++) {
                    int cc = k * perCol + v;
                    if (!has[i][cc]) continue;
                    Spec csp = cs.get(k);
                    double x = raw[i][cc], out = x;
                    if (vf.showAs == SA_PCT_GRAND || vf.showAs == SA_PCT_ROW || vf.showAs == SA_PCT_COL) {
                        int rl = vf.showAs == SA_PCT_ROW ? rsp.level : 0, cl = vf.showAs == SA_PCT_COL ? csp.level : 0;
                        Acc[] den = acc.get(keyOf(rsp.tuple, rl) + "\u0002" + keyOf(csp.tuple, cl));
                        double d = den == null ? Double.NaN : den[v].result(vf.func);
                        out = d == 0 || Double.isNaN(d) ? Double.NaN : x / d;
                    }
                    val[i][cc] = out;
                    if (Double.isNaN(out)) has[i][cc] = false;
                }
            }
            if (vf.showAs >= SA_RUNNING) {
                for (int k = 0; k < cs.size(); k++) {
                    if (cs.get(k).subtotal || cs.get(k).grand) continue;
                    int cc = k * perCol + v;
                    prevParent = null;
                    double run = 0, prev = Double.NaN;
                    // rank needs the whole sibling set
                    int groupStart = -1;
                    for (int i = 0; i <= rs.size(); i++) {
                        boolean leaf = i < rs.size() && !rs.get(i).subtotal && !rs.get(i).grand;
                        String parent = leaf ? keyOf(rs.get(i).tuple, Math.max(0, R - 1)) : null;
                        if (!leaf || !parent.equals(prevParent)) {
                            if (vf.showAs == SA_RANK && groupStart >= 0) rankGroup(raw, has, val, groupStart, i, cc, rs);
                            run = 0;
                            prev = Double.NaN;
                            groupStart = leaf ? i : -1;
                            prevParent = parent;
                        }
                        if (!leaf || !has[i][cc]) continue;
                        double x = raw[i][cc];
                        if (vf.showAs == SA_RUNNING) {
                            run += x;
                            val[i][cc] = run;
                        } else if (vf.showAs == SA_DIFF) {
                            if (Double.isNaN(prev)) has[i][cc] = false;
                            else val[i][cc] = x - prev;
                            prev = x;
                        }
                    }
                }
            }
        }
        // ---- write the body ----
        for (int i = 0; i < rs.size(); i++) {
            Spec rsp = rs.get(i);
            int row = dr0 + i;
            byte rstyle = rsp.grand ? 3 : rsp.subtotal ? (byte) 2 : (byte) 4;
            for (int cc = 0; cc < rowLabelCols; cc++) g.style[row][cc] = rstyle == 4 ? 0 : rstyle;
            if (rsp.grand) {
                g.text[row][0] = "Grand Total";
            } else if (R > 0) {
                if (rsp.subtotal) {
                    g.text[row][rsp.level - 1] = rsp.tuple[rsp.level - 1].label + " Total";
                } else {
                    Spec prevLeaf = null;
                    for (int j = i - 1; j >= 0; j--) if (!rs.get(j).subtotal && !rs.get(j).grand) {
                        prevLeaf = rs.get(j);
                        break;
                    }
                    boolean sameSoFar = prevLeaf != null && i > 0 && !rs.get(i - 1).subtotal;
                    for (int lv = 0; lv < R; lv++) {
                        if (sameSoFar && prevLeaf.tuple[lv].id.equals(rsp.tuple[lv].id)) continue;
                        sameSoFar = false;
                        g.text[row][lv] = rsp.tuple[lv].label;
                    }
                }
            }
            for (int k = 0; k < cs.size(); k++) {
                Spec csp = cs.get(k);
                for (int v = 0; v < perCol; v++) {
                    int cc = k * perCol + v, col = rowLabelCols + cc;
                    byte st = (rsp.grand || csp.grand) ? (byte) 3 : (rsp.subtotal || csp.subtotal) ? (byte) 2 : (byte) 4;
                    g.style[row][col] = st;
                    if (has[i][cc]) {
                        g.isNum[row][col] = true;
                        g.num[row][col] = val[i][cc];
                        g.valueIdx[row][col] = V == 0 ? -1 : v;
                    }
                }
            }
        }
        // ---- chart data (leaf rows x leaf columns) ----
        for (int i = 0; i < rs.size(); i++) {
            Spec rsp = rs.get(i);
            if (rsp.subtotal || rsp.grand) continue;
            StringBuilder cat = new StringBuilder();
            for (int j = 0; j < R; j++) cat.append(j > 0 ? " / " : "").append(rsp.tuple[j].label);
            g.chartCategories.add(R == 0 ? "Total" : cat.toString());
            g.chartRows.add(dr0 + i);
        }
        for (int k = 0; k < cs.size(); k++) {
            Spec csp = cs.get(k);
            if (csp.subtotal || csp.grand) continue;
            for (int v = 0; v < perCol; v++) {
                StringBuilder nm = new StringBuilder();
                for (int j = 0; j < C; j++) nm.append(j > 0 ? " / " : "").append(csp.tuple[j].label);
                if (V > 1 || C == 0) nm.append(nm.length() > 0 ? " - " : "").append(V == 0 ? "Count" : values.get(v).name);
                g.chartSeries.add(nm.toString());
                g.chartCols.add(rowLabelCols + k * perCol + v);
                double[] ser = new double[g.chartCategories.size()];
                int ci = 0;
                for (int i = 0; i < rs.size(); i++) {
                    if (rs.get(i).subtotal || rs.get(i).grand) continue;
                    int cc = k * perCol + v;
                    ser[ci++] = has[i][cc] ? val[i][cc] : Double.NaN;
                }
                g.chartData.add(ser);
            }
        }
        return g;
    }

    private static void rankGroup(double[][] raw, boolean[][] has, double[][] val, int from, int to, int cc, List<Spec> rs) {
        for (int i = from; i < to; i++) {
            if (!has[i][cc]) continue;
            int rank = 1;
            for (int j = from; j < to; j++) if (has[j][cc] && raw[j][cc] > raw[i][cc]) rank++;
            val[i][cc] = rank;
        }
    }

    private String hiddenSummary(Set<String> hidden, Sheet s, Field f) {
        if (hidden.isEmpty()) return "(All)";
        Set<String> all = new LinkedHashSet<>();
        for (int r = src[0] + 1; r <= src[2]; r++) all.add(itemOf(f, s.getIfPresent(r, f.col)).id);
        List<String> shown = new ArrayList<>();
        for (String id : all) if (!hidden.contains(id)) shown.add(id);
        if (shown.size() == 1) {
            for (int r = src[0] + 1; r <= src[2]; r++) {
                Item it = itemOf(f, s.getIfPresent(r, f.col));
                if (it.id.equals(shown.get(0))) return it.label;
            }
        }
        return shown.isEmpty() ? "(None)" : "(Multiple Items)";
    }

    private Grid error(String msg) {
        Grid g = new Grid(1, 1);
        g.error = msg;
        return g;
    }

    private void sortTuples(List<Item[]> list, final List<Field> fields, final Map<String, Acc[]> acc, final boolean isRow) {
        if (fields.isEmpty()) return;
        Collections.sort(list, new Comparator<Item[]>() {
            public int compare(Item[] a, Item[] b) {
                for (int i = 0; i < fields.size(); i++) {
                    if (a[i].id.equals(b[i].id)) continue;
                    Field f = fields.get(i);
                    if (f.order == ORD_ASC || f.order == ORD_DESC || values.isEmpty()) return compareItems(a[i], b[i], f.order == ORD_DESC);
                    double va = prefixValue(acc, a, i + 1, isRow), vb = prefixValue(acc, b, i + 1, isRow);
                    int c = Double.compare(Double.isNaN(va) ? 0 : va, Double.isNaN(vb) ? 0 : vb);
                    if (c == 0) return compareItems(a[i], b[i], false);
                    return f.order == ORD_VAL_DESC ? -c : c;
                }
                return 0;
            }
        });
    }

    private double prefixValue(Map<String, Acc[]> acc, Item[] t, int len, boolean isRow) {
        String k = isRow ? keyOf(t, len) + "\u0002" : "\u0002" + keyOf(t, len);
        Acc[] a = acc.get(k);
        return a == null ? Double.NaN : a[0].result(values.get(0).func);
    }

    private List<Spec> specs(List<Item[]> sorted, List<Field> fields, int n) {
        List<Spec> out = new ArrayList<>();
        if (n == 0) {
            Spec s = new Spec();
            s.tuple = new Item[0];
            out.add(s);
            return out;
        }
        Item[] prev = null;
        for (int idx = 0; idx <= sorted.size(); idx++) {
            Item[] cur = idx < sorted.size() ? sorted.get(idx) : null;
            if (prev != null && n > 1 && subtotals) {
                int first = 0;
                if (cur != null) {
                    while (first < n && prev[first].id.equals(cur[first].id)) first++;
                }
                for (int len = n - 1; len >= first + 1 && len >= 1; len--) {
                    if (!fields.get(len - 1).subtotal) continue;
                    Spec s = new Spec();
                    s.tuple = prev;
                    s.level = len;
                    s.subtotal = true;
                    out.add(s);
                }
            }
            if (cur != null) {
                Spec s = new Spec();
                s.tuple = cur;
                s.level = n;
                out.add(s);
            }
            prev = cur;
        }
        return out;
    }

    // ---------------- writing into the sheet ----------------

    private static void clearRect(Sheet host, int[] r) {
        if (r == null) return;
        for (int row = r[0]; row <= r[2]; row++) for (int c = r[1]; c <= r[3]; c++) host.set(row, c, null);
    }

    /** Recalculates and writes the table into the host sheet. Returns an error message or null. */
    public String render(Workbook wb, Sheet host) {
        Grid g = build(wb);
        if (g.error != null) return g.error;
        int r1 = destRow + g.rows - 1, c1 = destCol + g.cols - 1;
        if (destRow < 0 || destCol < 0 || r1 >= host.rowCount || c1 >= host.colCount) return "The pivot table does not fit on the sheet at that position.";
        Sheet s = sourceSheet(wb);
        if (s == host && !(destRow > src[2] || r1 < src[0] || destCol > src[3] || c1 < src[1])) {
            return "A pivot table cannot overlap its own source data. Choose another destination.";
        }
        clearRect(host, lastRect);
        for (int r = 0; r < g.rows; r++) {
            for (int c = 0; c < g.cols; c++) {
                String t = g.text[r][c];
                byte st = g.style[r][c];
                Cell cell = null;
                if (g.isNum[r][c]) {
                    cell = new Cell(ClipboardManager.plain(g.num[r][c]));
                    int vi = g.valueIdx[r][c];
                    Value vf = vi >= 0 && vi < values.size() ? values.get(vi) : null;
                    if (vf != null && (vf.showAs >= SA_PCT_GRAND && vf.showAs <= SA_PCT_COL)) cell.format = CellFormat.PERCENTAGE;
                    else if (vf != null && !vf.fmt.isEmpty()) cell.format = CellFormat.fromName(vf.fmt);
                } else if (t != null && !t.isEmpty()) {
                    cell = new Cell(t);
                    if (t.startsWith("=") || t.startsWith("@") || t.startsWith("+") || t.startsWith("-")) cell.format = CellFormat.TEXT;
                } else if (st == 1 || st == 2 || st == 3) {
                    cell = new Cell("");
                }
                if (cell == null) continue;
                if (st == 1 || st == 3 || st == 2 || st == 5) cell.bold = true;
                if (st == 1) cell.bgColor = 0xFFDCE6F1;
                else if (st == 2) cell.bgColor = 0xFFF2F2F2;
                else if (st == 3) cell.bgColor = 0xFFDCE6F1;
                FormulaEngine.setConstant(cell);
                host.set(destRow + r, destCol + c, cell);
            }
        }
        lastRect = new int[]{destRow, destCol, r1, c1};
        refreshFloats(wb, host, g);
        host.touch();
        return null;
    }

    /** Removes the table's cells from the sheet. */
    public void clear(Sheet host) {
        clearRect(host, lastRect);
        lastRect = null;
        host.touch();
    }

    // ---------------- save / load (OfficeLite part inside the xlsx) ----------------

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static void fieldXml(StringBuilder sb, String tag, Field f) {
        sb.append("<").append(tag).append(" col=\"").append(f.col).append("\" name=\"").append(esc(f.name)).append("\" group=\"").append(f.group)
                .append("\" gs=\"").append(f.gStart).append("\" ge=\"").append(f.gEnd).append("\" gstep=\"").append(f.gStep)
                .append("\" auto=\"").append(f.autoRange ? 1 : 0).append("\" order=\"").append(f.order)
                .append("\" sub=\"").append(f.subtotal ? 1 : 0).append("\">");
        for (String h : f.hidden) sb.append("<h>").append(esc(h)).append("</h>");
        sb.append("</").append(tag).append(">");
    }

    /** XML of every pivot of the workbook, or null if there are none. */
    public static String writeAll(Workbook wb) {
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><officelitePivots>");
        int n = 0;
        for (Sheet sh : wb.sheets) {
            for (Pivot p : sh.pivots) {
                n++;
                sb.append("<pivot sheet=\"").append(esc(sh.name)).append("\" name=\"").append(esc(p.name)).append("\" src=\"")
                        .append(esc(p.srcSheet)).append("\" r0=\"").append(p.src[0]).append("\" c0=\"").append(p.src[1])
                        .append("\" r1=\"").append(p.src[2]).append("\" c1=\"").append(p.src[3]).append("\" dr=\"").append(p.destRow)
                        .append("\" dc=\"").append(p.destCol).append("\" gr=\"").append(p.grandRows ? 1 : 0)
                        .append("\" gc=\"").append(p.grandCols ? 1 : 0).append("\" st=\"").append(p.subtotals ? 1 : 0).append("\"");
                if (p.lastRect != null) {
                    sb.append(" lr0=\"").append(p.lastRect[0]).append("\" lc0=\"").append(p.lastRect[1]).append("\" lr1=\"")
                            .append(p.lastRect[2]).append("\" lc1=\"").append(p.lastRect[3]).append("\"");
                }
                sb.append(">");
                for (Field f : p.rows) fieldXml(sb, "row", f);
                for (Field f : p.cols) fieldXml(sb, "col", f);
                for (Field f : p.filters) fieldXml(sb, "filter", f);
                for (Value v : p.values) {
                    sb.append("<value col=\"").append(v.col).append("\" name=\"").append(esc(v.name)).append("\" func=\"").append(v.func)
                            .append("\" showAs=\"").append(v.showAs).append("\" fmt=\"").append(esc(v.fmt)).append("\"/>");
                }
                for (Slicer s : p.slicers) {
                    sb.append("<slicer col=\"").append(s.col).append("\" name=\"").append(esc(s.name)).append("\">");
                    for (String h : s.hidden) sb.append("<h>").append(esc(h)).append("</h>");
                    sb.append("</slicer>");
                }
                for (Timeline t : p.timelines) {
                    sb.append("<timeline col=\"").append(t.col).append("\" name=\"").append(esc(t.name)).append("\" from=\"")
                            .append(t.from).append("\" to=\"").append(t.to).append("\"/>");
                }
                sb.append("</pivot>");
            }
        }
        if (n == 0) return null;
        return sb.append("</officelitePivots>").toString();
    }

    private static int iv(Element e, String a, int d) {
        try {
            return e.hasAttribute(a) ? Integer.parseInt(e.getAttribute(a)) : d;
        } catch (NumberFormatException x) {
            return d;
        }
    }

    private static double dv(Element e, String a, double d) {
        try {
            return e.hasAttribute(a) ? Double.parseDouble(e.getAttribute(a)) : d;
        } catch (NumberFormatException x) {
            return d;
        }
    }

    private static List<Element> kids(Element e, String tag) {
        List<Element> out = new ArrayList<>();
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element && ((Element) n).getTagName().equals(tag)) out.add((Element) n);
        }
        return out;
    }

    private static Set<String> hiddenOf(Element e) {
        Set<String> out = new LinkedHashSet<>();
        for (Element h : kids(e, "h")) out.add(h.getTextContent());
        return out;
    }

    private static Field fieldOf(Element e) {
        Field f = new Field();
        f.col = iv(e, "col", 0);
        f.name = e.getAttribute("name");
        f.group = iv(e, "group", 0);
        f.gStart = dv(e, "gs", 0);
        f.gEnd = dv(e, "ge", 0);
        f.gStep = dv(e, "gstep", 10);
        f.autoRange = iv(e, "auto", 1) == 1;
        f.order = iv(e, "order", 0);
        f.subtotal = iv(e, "sub", 1) == 1;
        f.hidden = hiddenOf(e);
        return f;
    }

    /** Re-attaches the saved pivots to their sheets. Unknown or damaged input is ignored. */
    public static void readAll(byte[] xml, Workbook wb) {
        if (xml == null) return;
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            Document doc = f.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
            NodeList nl = doc.getDocumentElement().getChildNodes();
            for (int i = 0; i < nl.getLength(); i++) {
                if (!(nl.item(i) instanceof Element)) continue;
                Element e = (Element) nl.item(i);
                Sheet host = wb.find(e.getAttribute("sheet"));
                if (host == null) continue;
                Pivot p = new Pivot();
                p.name = e.getAttribute("name");
                p.srcSheet = e.getAttribute("src");
                p.src = new int[]{iv(e, "r0", 0), iv(e, "c0", 0), iv(e, "r1", 0), iv(e, "c1", 0)};
                p.destRow = iv(e, "dr", 0);
                p.destCol = iv(e, "dc", 0);
                p.grandRows = iv(e, "gr", 1) == 1;
                p.grandCols = iv(e, "gc", 1) == 1;
                p.subtotals = iv(e, "st", 1) == 1;
                if (e.hasAttribute("lr0")) p.lastRect = new int[]{iv(e, "lr0", 0), iv(e, "lc0", 0), iv(e, "lr1", 0), iv(e, "lc1", 0)};
                for (Element x : kids(e, "row")) p.rows.add(fieldOf(x));
                for (Element x : kids(e, "col")) p.cols.add(fieldOf(x));
                for (Element x : kids(e, "filter")) p.filters.add(fieldOf(x));
                for (Element x : kids(e, "value")) {
                    Value v = new Value();
                    v.col = iv(x, "col", 0);
                    v.name = x.getAttribute("name");
                    v.func = iv(x, "func", 0);
                    v.showAs = iv(x, "showAs", 0);
                    v.fmt = x.getAttribute("fmt");
                    p.values.add(v);
                }
                for (Element x : kids(e, "slicer")) {
                    Slicer s = new Slicer();
                    s.col = iv(x, "col", 0);
                    s.name = x.getAttribute("name");
                    s.hidden = hiddenOf(x);
                    p.slicers.add(s);
                }
                for (Element x : kids(e, "timeline")) {
                    Timeline t = new Timeline();
                    t.col = iv(x, "col", 0);
                    t.name = x.getAttribute("name");
                    t.from = dv(x, "from", Double.NaN);
                    t.to = dv(x, "to", Double.NaN);
                    p.timelines.add(t);
                }
                host.pivots.add(p);
            }
        } catch (Exception ex) {
            // a damaged pivot part only loses the live pivots; the cells are still there
        }
    }
}
