package com.officelite.app.sheet;

import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

import com.officelite.app.core.ChartMath;
import com.officelite.app.core.FloatObj;
import com.officelite.app.core.Sparkline;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Draws a chart (column, stacked, bar, line, pie, doughnut, area, scatter, combo) with titles, data labels, legend,
 * axis options, trendlines and error bars onto any canvas. Shared by the chart dialog and the charts on the sheet.
 */
public final class ChartPainter {
    public static final int COLUMN = FloatObj.COLUMN, STACKED = FloatObj.STACKED, BAR = FloatObj.BAR, LINE = FloatObj.LINE, PIE = FloatObj.PIE,
            DOUGHNUT = FloatObj.DOUGHNUT, AREA = FloatObj.AREA, SCATTER = FloatObj.SCATTER, COMBO = FloatObj.COMBO;
    public static final String[] TYPE_NAMES = FloatObj.CHART_TYPES;
    private static final int[] PALETTE = {0xFF4472C4, 0xFFED7D31, 0xFFA5A5A5, 0xFFFFC000, 0xFF5B9BD5, 0xFF70AD47,
            0xFF264478, 0xFF9E480E, 0xFF636363, 0xFF997300};

    private FloatObj s = new FloatObj();
    private int selected = -1;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float dp;

    public ChartPainter(float density) {
        dp = density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(dp);
    }

    public void setScale(float density) {
        dp = density;
    }

    /** Simple use (chart dialog): data only, default options. */
    public void setData(String title, List<String> categories, List<String> seriesNames, List<double[]> values) {
        FloatObj o = new FloatObj();
        o.title = title == null ? "" : title;
        o.cats = categories;
        o.series = seriesNames;
        o.data = values;
        o.ctype = s.ctype;
        s = o;
        selected = -1;
    }

    public void setType(int t) {
        s.ctype = t;
        selected = -1;
    }

    /** Full use: everything (data and options) comes from the chart object. */
    public void setSpec(FloatObj o) {
        s = o;
    }

    private double[] xvCache;
    private FloatObj xvFor;

    /** X values of a scatter chart; 1..n when the chart has none. */
    private double[] xv() {
        if (s.xs != null && s.xs.length == s.cats.size()) return s.xs;
        if (xvFor != s || xvCache == null || xvCache.length != s.cats.size()) {
            xvCache = new double[s.cats.size()];
            for (int i = 0; i < xvCache.length; i++) xvCache[i] = i + 1;
            xvFor = s;
        }
        return xvCache;
    }

    public int selected() {
        return selected;
    }

    public void setSelected(int i) {
        selected = i;
    }

    private int color(int i) {
        if (i >= 0 && i < s.sopts.size() && s.sopts.get(i).color != 0) return s.sopts.get(i).color;
        return PALETTE[i % PALETTE.length];
    }

    private static int paletteColor(int i) {
        return PALETTE[i % PALETTE.length];
    }

    private static boolean isPie(int t) {
        return t == PIE || t == DOUGHNUT;
    }

    private static String fmt(double v) {
        if (Double.isNaN(v)) return "";
        double a = Math.abs(v);
        if (a >= 1e9) return trim(v / 1e9) + "B";
        if (a >= 1e6) return trim(v / 1e6) + "M";
        if (a >= 1e4) return trim(v / 1e3) + "k";
        return trim(v);
    }

    private static String trim(double v) {
        if (v == Math.rint(v)) return String.valueOf((long) v);
        String t = String.format(Locale.US, "%.2f", v);
        if (t.contains(".")) t = t.replaceAll("0+$", "").replaceAll("\\.$", "");
        return t;
    }

    private String clip(String t, float max) {
        if (t == null) return "";
        if (text.measureText(t) <= max) return t;
        int n = t.length();
        while (n > 1 && text.measureText(t, 0, n) + text.measureText("\u2026") > max) n--;
        return t.substring(0, n) + "\u2026";
    }

    private void txt(Canvas c, String t, float x, float y, float size, int color, boolean bold) {
        text.setTextSize(size);
        text.setColor(color);
        text.setFakeBoldText(bold);
        c.drawText(t, x, y, text);
        text.setFakeBoldText(false);
    }

    private static double niceStep(double range, int ticks) {
        if (range <= 0) return 1;
        double raw = range / ticks;
        double mag = Math.pow(10, Math.floor(Math.log10(raw)));
        double f = raw / mag;
        double n = f <= 1 ? 1 : f <= 2 ? 2 : f <= 5 ? 5 : 10;
        return n * mag;
    }

    // ---------------- axis model ----------------

    private static final class Axis {
        double min, max, step;

        float pos(double v, float lo, float hi) {
            return (float) (lo + (v - min) / (max - min) * (hi - lo));
        }
    }

    private boolean isBarLike(int t) {
        return t == COLUMN || t == STACKED || t == BAR;
    }

    private Axis valueAxis(boolean secondary, double fixMin, double fixMax, boolean forceZero) {
        double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
        int n = s.cats.size();
        if (s.ctype == STACKED) {
            for (int i = 0; i < n; i++) {
                double pos = 0, neg = 0;
                for (int k = 0; k < s.data.size(); k++) {
                    if (s.sopt(k).secondary != secondary) continue;
                    double v = i < s.data.get(k).length && !Double.isNaN(s.data.get(k)[i]) ? s.data.get(k)[i] : 0;
                    if (v >= 0) pos += v;
                    else neg += v;
                }
                hi = Math.max(hi, pos);
                lo = Math.min(lo, neg);
            }
        } else {
            for (int k = 0; k < s.data.size(); k++) {
                if (s.sopt(k).secondary != secondary) continue;
                double[] d = s.data.get(k);
                FloatObj.SeriesOpt so = s.sopt(k);
                for (int i = 0; i < d.length; i++) {
                    double v = d[i];
                    if (Double.isNaN(v) || Double.isInfinite(v)) continue;
                    double e = so.errType == 0 ? 0 : ChartMath.errorAmount(d, i, so.errType, so.errVal);
                    hi = Math.max(hi, v + e);
                    lo = Math.min(lo, v - e);
                }
            }
        }
        if (lo > hi) {
            lo = 0;
            hi = 1;
        }
        if (forceZero) {
            lo = Math.min(lo, 0);
            hi = Math.max(hi, 0);
        }
        Axis a = new Axis();
        if (hi == lo) hi = lo + 1;
        double step = niceStep(hi - lo, 5);
        a.min = Math.floor(lo / step) * step;
        a.max = Math.ceil(hi / step) * step;
        if (!Double.isNaN(fixMin)) a.min = fixMin;
        if (!Double.isNaN(fixMax)) a.max = fixMax;
        if (a.max <= a.min) a.max = a.min + 1;
        a.step = niceStep(a.max - a.min, 5);
        return a;
    }

    // ---------------- layout state shared by draw and hit ----------------

    private float plotL, plotT, plotR, plotB;
    private float pcx, pcy, pr;

    private boolean hasSecondary() {
        if (s.ctype == BAR || isPie(s.ctype)) return false;
        for (int k = 0; k < s.data.size(); k++) if (s.sopt(k).secondary) return true;
        return false;
    }

    private List<String> legendNames() {
        return isPie(s.ctype) ? s.cats : s.series;
    }

    private boolean legendShown() {
        if (s.legend == 0) return false;
        List<String> n = legendNames();
        if (n.isEmpty()) return false;
        return isPie(s.ctype) ? n.size() <= 40 : s.series.size() > 1;
    }

    /** Draws the legend inside the rectangle (x, y, w, h) and returns nothing; sizes are computed by legendBox. */
    private float[] legendBox(int w) {
        List<String> names = legendNames();
        boolean side = s.legend == 2 || s.legend == 4;
        text.setTextSize(11 * dp);
        if (side) {
            float mw = 0;
            for (String n : names) mw = Math.max(mw, Math.min(text.measureText(n), w * 0.3f));
            return new float[]{mw + 28 * dp, 0};
        }
        float x = 8 * dp, rows = 1, rowH = 16 * dp;
        for (String n : names) {
            float need = 14 * dp + Math.min(text.measureText(n), w * 0.45f) + 10 * dp;
            if (x + need > w - 8 * dp && x > 8 * dp) {
                x = 8 * dp;
                rows++;
            }
            x += need;
        }
        return new float[]{0, rows * rowH + 4 * dp};
    }

    private void drawLegend(Canvas c, float lx, float ly, float lw, float lh) {
        List<String> names = legendNames();
        text.setTextSize(11 * dp);
        fill.setStyle(Paint.Style.FILL);
        boolean side = s.legend == 2 || s.legend == 4;
        float rowH = 16 * dp;
        if (side) {
            float y = ly + Math.max(0, (lh - names.size() * rowH) / 2);
            for (int i = 0; i < names.size(); i++) {
                fill.setColor(isPie(s.ctype) ? paletteColor(i) : color(i));
                c.drawRect(lx + 4 * dp, y + 3 * dp, lx + 13 * dp, y + 12 * dp, fill);
                txt(c, clip(names.get(i), lw - 24 * dp), lx + 17 * dp, y + 12 * dp, 11 * dp, 0xFF202124, false);
                y += rowH;
                if (y > ly + lh) break;
            }
            return;
        }
        // wrap rows, then centre each row
        List<List<Integer>> rows = new ArrayList<>();
        List<Float> widths = new ArrayList<>();
        List<Integer> cur = new ArrayList<>();
        float x = 0;
        for (int i = 0; i < names.size(); i++) {
            float need = 14 * dp + Math.min(text.measureText(names.get(i)), lw * 0.45f) + 10 * dp;
            if (x + need > lw - 8 * dp && !cur.isEmpty()) {
                rows.add(cur);
                widths.add(x);
                cur = new ArrayList<>();
                x = 0;
            }
            cur.add(i);
            x += need;
        }
        if (!cur.isEmpty()) {
            rows.add(cur);
            widths.add(x);
        }
        float y = ly;
        for (int r = 0; r < rows.size(); r++) {
            float xx = lx + Math.max(4 * dp, (lw - widths.get(r)) / 2);
            for (int i : rows.get(r)) {
                String n = clip(names.get(i), lw * 0.45f);
                fill.setColor(isPie(s.ctype) ? paletteColor(i) : color(i));
                c.drawRect(xx, y + 3 * dp, xx + 9 * dp, y + 12 * dp, fill);
                txt(c, n, xx + 13 * dp, y + 12 * dp, 11 * dp, 0xFF202124, false);
                xx += 14 * dp + text.measureText(n) + 10 * dp;
            }
            y += rowH;
        }
    }

    // ---------------- main drawing ----------------

    /** Draws the chart into a w x h pixel area whose top-left corner is the canvas origin. */
    public void draw(Canvas c, int w, int h) {
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(0xFFFFFFFF);
        c.drawRect(0, 0, w, h, fill);
        if (s.cats.isEmpty() || s.data.isEmpty()) {
            txt(c, "No data to chart.", 12 * dp, 30 * dp, 11 * dp, 0xFF5F6368, false);
            return;
        }
        text.setTextSize(11 * dp);
        float top = 6 * dp, bottom = h - 6 * dp, left = 4 * dp, right = w - 4 * dp;
        if (s.title != null && !s.title.isEmpty()) {
            text.setTextSize(13 * dp);
            text.setFakeBoldText(true);
            String t = clip(s.title, w - 16 * dp);
            float tw = text.measureText(t);
            text.setFakeBoldText(false);
            txt(c, t, Math.max(8 * dp, (w - tw) / 2), top + 13 * dp, 13 * dp, 0xFF202124, true);
            top += 22 * dp;
        }
        // legend
        if (legendShown()) {
            float[] lb = legendBox(w);
            if (s.legend == 2) {
                drawLegend(c, right - lb[0], top, lb[0], bottom - top);
                right -= lb[0];
            } else if (s.legend == 4) {
                drawLegend(c, left, top, lb[0], bottom - top);
                left += lb[0];
            } else if (s.legend == 3) {
                drawLegend(c, left, top, right - left, lb[1]);
                top += lb[1];
            } else {
                drawLegend(c, left, bottom - lb[1], right - left, lb[1]);
                bottom -= lb[1];
            }
        }
        // caption of the tapped category
        if (selected >= 0 && selected < s.cats.size()) {
            StringBuilder sb = new StringBuilder(s.cats.get(selected)).append(": ");
            for (int k = 0; k < s.data.size(); k++) {
                if (k > 0) sb.append("; ");
                if (s.data.size() > 1) sb.append(s.series.get(k)).append(" = ");
                sb.append(trim(selected < s.data.get(k).length ? s.data.get(k)[selected] : 0));
                if (isPie(s.ctype)) break;
            }
            txt(c, clip(sb.toString(), w - 16 * dp), 8 * dp, top + 11 * dp, 11 * dp, 0xFF1A73E8, true);
            top += 16 * dp;
        }
        if (isPie(s.ctype)) {
            drawPie(c, left, top, right, bottom);
            return;
        }
        drawAxesCharts(c, left, top, right, bottom);
    }

    private void drawAxesCharts(Canvas c, float left, float top, float right, float bottom) {
        boolean horiz = s.ctype == BAR;
        boolean scatter = s.ctype == SCATTER;
        boolean sec = hasSecondary();
        int n = s.cats.size();
        boolean barsPresent = false, areaPresent = false;
        for (int k = 0; k < s.data.size(); k++) {
            int t = s.seriesType(k);
            if (isBarLike(t)) barsPresent = true;
            if (t == AREA) areaPresent = true;
        }
        Axis ay = valueAxis(false, s.yMin, s.yMax, !scatter);
        Axis ay2 = sec ? valueAxis(true, Double.NaN, Double.NaN, true) : null;
        Axis ax = null;
        if (scatter) {
            double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
            for (double v : xv()) if (!Double.isNaN(v)) {
                lo = Math.min(lo, v);
                hi = Math.max(hi, v);
            }
            if (lo > hi) {
                lo = 0;
                hi = 1;
            }
            if (hi == lo) hi = lo + 1;
            ax = new Axis();
            double st = niceStep(hi - lo, 5);
            ax.min = Math.floor(lo / st) * st;
            ax.max = Math.ceil(hi / st) * st;
            ax.step = niceStep(ax.max - ax.min, 5);
        }
        // reserved space: axis titles and tick labels
        text.setTextSize(10 * dp);
        float yLabelW = 0;
        for (double v = ay.min; v <= ay.max + ay.step / 2; v += ay.step) yLabelW = Math.max(yLabelW, text.measureText(fmt(v)));
        float catLabelW = 0;
        if (horiz) for (String t : s.cats) catLabelW = Math.max(catLabelW, Math.min(text.measureText(t), (right - left) * 0.3f));
        float y2LabelW = 0;
        if (sec) for (double v = ay2.min; v <= ay2.max + ay2.step / 2; v += ay2.step) y2LabelW = Math.max(y2LabelW, text.measureText(fmt(v)));
        boolean xT = s.xTitle != null && !s.xTitle.isEmpty(), yT = s.yTitle != null && !s.yTitle.isEmpty();
        float titleBottom = xT ? 16 * dp : 0, titleLeft = yT ? 16 * dp : 0;
        plotL = left + titleLeft + (horiz ? catLabelW + 8 * dp : yLabelW + 8 * dp);
        plotR = right - (sec ? y2LabelW + 10 * dp : 8 * dp);
        plotT = top + 6 * dp;
        plotB = bottom - titleBottom - 20 * dp;
        if (plotR - plotL < 30 * dp || plotB - plotT < 30 * dp) return;
        // grid and value axis labels
        for (double v = ay.min; v <= ay.max + ay.step / 2; v += ay.step) {
            if (horiz) {
                float x = ay.pos(v, plotL, plotR);
                if (s.gridlines) {
                    line.setColor(0xFFE0E0E0);
                    line.setPathEffect(null);
                    c.drawLine(x, plotT, x, plotB, line);
                }
                String t = fmt(v);
                txt(c, t, x - text.measureText(t) / 2, plotB + 13 * dp, 10 * dp, 0xFF5F6368, false);
            } else {
                float y = ay.pos(v, plotB, plotT);
                if (s.gridlines) {
                    line.setColor(0xFFE0E0E0);
                    line.setPathEffect(null);
                    c.drawLine(plotL, y, plotR, y, line);
                }
                String t = fmt(v);
                txt(c, t, plotL - 4 * dp - text.measureText(t), y + 3.5f * dp, 10 * dp, 0xFF5F6368, false);
            }
        }
        if (sec) {
            for (double v = ay2.min; v <= ay2.max + ay2.step / 2; v += ay2.step) {
                float y = ay2.pos(v, plotB, plotT);
                txt(c, fmt(v), plotR + 4 * dp, y + 3.5f * dp, 10 * dp, 0xFF5F6368, false);
            }
        }
        // zero line / axes
        line.setColor(0xFF9AA0A6);
        line.setPathEffect(null);
        if (horiz) {
            float x0 = ay.pos(0, plotL, plotR);
            c.drawLine(x0, plotT, x0, plotB, line);
        } else {
            float y0 = ay.pos(0, plotB, plotT);
            c.drawLine(plotL, Math.max(plotT, Math.min(plotB, y0)), plotR, Math.max(plotT, Math.min(plotB, y0)), line);
            c.drawLine(plotL, plotT, plotL, plotB, line);
        }
        // x axis labels
        float slot;
        if (scatter) {
            slot = 0;
            for (double v = ax.min; v <= ax.max + ax.step / 2; v += ax.step) {
                float x = ax.pos(v, plotL, plotR);
                if (s.gridlines) {
                    line.setColor(0xFFEEEEEE);
                    c.drawLine(x, plotT, x, plotB, line);
                }
                String t = fmt(v);
                txt(c, t, x - text.measureText(t) / 2, plotB + 13 * dp, 10 * dp, 0xFF5F6368, false);
            }
        } else {
            slot = (horiz ? (plotB - plotT) : (plotR - plotL)) / n;
            // selected band
            if (selected >= 0 && selected < n) {
                fill.setStyle(Paint.Style.FILL);
                fill.setColor(0x1F1A73E8);
                if (horiz) c.drawRect(plotL, plotT + selected * slot, plotR, plotT + (selected + 1) * slot, fill);
                else c.drawRect(plotL + selected * slot, plotT, plotL + (selected + 1) * slot, plotB, fill);
            }
            int every;
            if (!horiz) {
                float widest = 0;
                for (int i = 0; i < Math.min(n, 60); i++) widest = Math.max(widest, text.measureText(s.cats.get(i)));
                every = Math.max(1, (int) Math.ceil((Math.min(widest, 70 * dp) + 4 * dp) / Math.max(24 * dp, slot)));
            } else {
                every = Math.max(1, (int) Math.ceil(12 * dp / Math.max(slot, 1)));
            }
            for (int i = 0; i < n; i += every) {
                if (horiz) {
                    String t = clip(s.cats.get(i), catLabelW);
                    txt(c, t, plotL - 4 * dp - text.measureText(t), plotT + i * slot + slot / 2 + 3.5f * dp, 10 * dp, 0xFF202124, false);
                } else {
                    String t = clip(s.cats.get(i), Math.max(slot * every, 24 * dp) - 2 * dp);
                    txt(c, t, plotL + i * slot + (slot - text.measureText(t)) / 2, plotB + 13 * dp, 10 * dp, 0xFF202124, false);
                }
            }
        }
        // axis titles
        if (xT) {
            text.setTextSize(11 * dp);
            String t = clip(s.xTitle, plotR - plotL);
            txt(c, t, plotL + (plotR - plotL - text.measureText(t)) / 2, bottom - 3 * dp, 11 * dp, 0xFF202124, true);
        }
        if (yT) {
            c.save();
            c.rotate(-90, left + 11 * dp, (plotT + plotB) / 2);
            text.setTextSize(11 * dp);
            String t = clip(s.yTitle, plotB - plotT);
            txt(c, t, left + 11 * dp - text.measureText(t) / 2, (plotT + plotB) / 2 + 4 * dp, 11 * dp, 0xFF202124, true);
            c.restore();
        }
        // series
        c.save();
        c.clipRect(plotL - 1, plotT - 1, plotR + 1, plotB + 1);
        int ns = s.data.size();
        // count bar series to place them side by side
        int barCount = 0;
        for (int k = 0; k < ns; k++) if (isBarLike(s.seriesType(k))) barCount++;
        // areas first, then bars, then lines
        for (int pass = 0; pass < 3; pass++) {
            int barIdx = 0;
            for (int k = 0; k < ns; k++) {
                int t = s.seriesType(k);
                boolean isBar = isBarLike(t), isArea = t == AREA;
                int myPass = isArea ? 0 : isBar ? 1 : 2;
                if (isBar) barIdx++;
                if (myPass != pass) continue;
                Axis a = s.sopt(k).secondary && sec ? ay2 : ay;
                if (isArea) drawArea(c, k, a, slot);
                else if (isBar) drawBars(c, k, barIdx - 1, barCount, a, slot, horiz);
                else if (t == SCATTER) drawScatter(c, k, a, ax);
                else drawLine(c, k, a, slot);
            }
        }
        // trendlines and error bars on top
        for (int k = 0; k < ns; k++) {
            Axis a = s.sopt(k).secondary && sec ? ay2 : ay;
            if (s.sopt(k).errType != 0) drawErrorBars(c, k, a, slot, horiz, ax);
            if (s.sopt(k).trend != 0 && !horiz) drawTrend(c, k, a, slot, ax);
        }
        c.restore();
        text.setTextSize(11 * dp);
    }

    private float cx(int i, float slot, Axis ax, int k) {
        if (ax != null) {
            double v = i < xv().length ? xv()[i] : Double.NaN;
            return Double.isNaN(v) ? Float.NaN : ax.pos(v, plotL, plotR);
        }
        return plotL + i * slot + slot / 2;
    }

    private void label(Canvas c, double v, float x, float y, int color) {
        if (!s.dataLabels || Double.isNaN(v)) return;
        String t = fmt(v);
        txt(c, t, x - text.measureText(t) / 2, y, 10 * dp, color, false);
    }

    private void drawBars(Canvas c, int k, int barIdx, int barCount, Axis a, float slot, boolean horiz) {
        double[] d = s.data.get(k);
        int n = s.cats.size();
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(color(k));
        boolean stacked = s.ctype == STACKED;
        text.setTextSize(10 * dp);
        for (int i = 0; i < n; i++) {
            double v = i < d.length ? d[i] : Double.NaN;
            if (Double.isNaN(v)) continue;
            float gw = slot * 0.76f, bw = stacked ? gw : gw / Math.max(1, barCount);
            float off = slot * 0.12f + (stacked ? 0 : barIdx * bw);
            double base = 0, end = v;
            if (stacked) {
                double pos = 0, neg = 0;
                for (int q = 0; q < k; q++) {
                    if (!isBarLike(s.seriesType(q))) continue;
                    double u = i < s.data.get(q).length && !Double.isNaN(s.data.get(q)[i]) ? s.data.get(q)[i] : 0;
                    if (u >= 0) pos += u;
                    else neg += u;
                }
                base = v >= 0 ? pos : neg;
                end = base + v;
            }
            if (horiz) {
                float y0 = plotT + i * slot + off;
                float xa = a.pos(base, plotL, plotR), xb = a.pos(end, plotL, plotR);
                c.drawRect(Math.min(xa, xb), y0, Math.max(xa, xb), y0 + bw, fill);
                if (s.dataLabels) txt(c, fmt(v), Math.max(xa, xb) + 3 * dp, y0 + bw / 2 + 3.5f * dp, 10 * dp, 0xFF202124, false);
            } else {
                float x0 = plotL + i * slot + off;
                float ya = a.pos(base, plotB, plotT), yb = a.pos(end, plotB, plotT);
                c.drawRect(x0, Math.min(ya, yb), x0 + bw, Math.max(ya, yb), fill);
                if (s.dataLabels) {
                    if (stacked) label(c, v, x0 + bw / 2, (ya + yb) / 2 + 3.5f * dp, 0xFFFFFFFF);
                    else label(c, v, x0 + bw / 2, Math.min(ya, yb) - 3 * dp, 0xFF202124);
                }
            }
        }
    }

    private void drawLine(Canvas c, int k, Axis a, float slot) {
        double[] d = s.data.get(k);
        int n = s.cats.size();
        line.setStrokeWidth(2 * dp);
        line.setPathEffect(null);
        line.setColor(color(k));
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(color(k));
        Path path = new Path();
        boolean pen = false;
        for (int i = 0; i < n; i++) {
            if (i >= d.length || Double.isNaN(d[i])) {
                pen = false;
                continue;
            }
            float x = plotL + i * slot + slot / 2, y = a.pos(d[i], plotB, plotT);
            if (!pen) path.moveTo(x, y);
            else path.lineTo(x, y);
            pen = true;
        }
        c.drawPath(path, line);
        for (int i = 0; i < n && i < d.length; i++) {
            if (Double.isNaN(d[i])) continue;
            float x = plotL + i * slot + slot / 2, y = a.pos(d[i], plotB, plotT);
            if (n <= 200) c.drawCircle(x, y, 3 * dp, fill);
            label(c, d[i], x, y - 6 * dp, 0xFF202124);
        }
        line.setStrokeWidth(dp);
    }

    private void drawArea(Canvas c, int k, Axis a, float slot) {
        double[] d = s.data.get(k);
        int n = s.cats.size();
        fill.setStyle(Paint.Style.FILL);
        fill.setColor((color(k) & 0x00FFFFFF) | 0xB0000000);
        float y0 = a.pos(0, plotB, plotT);
        y0 = Math.max(plotT, Math.min(plotB, y0));
        Path path = new Path();
        boolean open = false;
        float lastX = 0;
        for (int i = 0; i <= n; i++) {
            boolean ok = i < n && i < d.length && !Double.isNaN(d[i]);
            if (ok) {
                float x = plotL + i * slot + slot / 2, y = a.pos(d[i], plotB, plotT);
                if (!open) {
                    path.moveTo(x, y0);
                    path.lineTo(x, y);
                    open = true;
                } else {
                    path.lineTo(x, y);
                }
                lastX = x;
            } else if (open) {
                path.lineTo(lastX, y0);
                path.close();
                c.drawPath(path, fill);
                path = new Path();
                open = false;
            }
        }
        line.setStrokeWidth(1.5f * dp);
        line.setColor(color(k));
        line.setPathEffect(null);
        Path edge = new Path();
        boolean pen = false;
        for (int i = 0; i < n && i < d.length; i++) {
            if (Double.isNaN(d[i])) {
                pen = false;
                continue;
            }
            float x = plotL + i * slot + slot / 2, y = a.pos(d[i], plotB, plotT);
            if (!pen) edge.moveTo(x, y);
            else edge.lineTo(x, y);
            pen = true;
            label(c, d[i], x, y - 4 * dp, 0xFF202124);
        }
        c.drawPath(edge, line);
        line.setStrokeWidth(dp);
    }

    private void drawScatter(Canvas c, int k, Axis a, Axis ax) {
        double[] d = s.data.get(k);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(color(k));
        for (int i = 0; i < d.length && i < xv().length; i++) {
            if (Double.isNaN(d[i]) || Double.isNaN(xv()[i])) continue;
            float x = ax.pos(xv()[i], plotL, plotR), y = a.pos(d[i], plotB, plotT);
            c.drawCircle(x, y, 3.5f * dp, fill);
            label(c, d[i], x, y - 6 * dp, 0xFF202124);
        }
    }

    private void drawErrorBars(Canvas c, int k, Axis a, float slot, boolean horiz, Axis ax) {
        double[] d = s.data.get(k);
        FloatObj.SeriesOpt so = s.sopt(k);
        int t = s.seriesType(k);
        int barCount = 0, barIdx = 0;
        for (int q = 0; q < s.data.size(); q++) if (isBarLike(s.seriesType(q))) {
            if (q < k) barIdx++;
            barCount++;
        }
        line.setStrokeWidth(1.2f * dp);
        line.setPathEffect(null);
        line.setColor(0xFF202124);
        float cap = 3.5f * dp;
        for (int i = 0; i < d.length && i < s.cats.size(); i++) {
            if (Double.isNaN(d[i])) continue;
            double e = ChartMath.errorAmount(d, i, so.errType, so.errVal);
            if (e <= 0) continue;
            double v = d[i];
            if (s.ctype == STACKED && isBarLike(t)) {
                double pos = 0, neg = 0;
                for (int q = 0; q <= k; q++) {
                    if (!isBarLike(s.seriesType(q))) continue;
                    double u = i < s.data.get(q).length && !Double.isNaN(s.data.get(q)[i]) ? s.data.get(q)[i] : 0;
                    if (q == k) v = (u >= 0 ? pos : neg) + u;
                    if (u >= 0) pos += u;
                    else neg += u;
                }
            }
            if (horiz) {
                float gw = slot * 0.76f, bw = gw / Math.max(1, barCount);
                float y = plotT + i * slot + slot * 0.12f + barIdx * bw + bw / 2;
                float x1 = a.pos(v - e, plotL, plotR), x2 = a.pos(v + e, plotL, plotR);
                c.drawLine(x1, y, x2, y, line);
                c.drawLine(x1, y - cap, x1, y + cap, line);
                c.drawLine(x2, y - cap, x2, y + cap, line);
            } else {
                float x;
                if (ax != null) x = cx(i, slot, ax, k);
                else if (isBarLike(t) && s.ctype != STACKED) {
                    float gw = slot * 0.76f, bw = gw / Math.max(1, barCount);
                    x = plotL + i * slot + slot * 0.12f + barIdx * bw + bw / 2;
                } else x = plotL + i * slot + slot / 2;
                if (Float.isNaN(x)) continue;
                float y1 = a.pos(v + e, plotB, plotT), y2 = a.pos(v - e, plotB, plotT);
                c.drawLine(x, y1, x, y2, line);
                c.drawLine(x - cap, y1, x + cap, y1, line);
                c.drawLine(x - cap, y2, x + cap, y2, line);
            }
        }
        line.setStrokeWidth(dp);
    }

    private void drawTrend(Canvas c, int k, Axis a, float slot, Axis ax) {
        double[] d = s.data.get(k);
        FloatObj.SeriesOpt so = s.sopt(k);
        int n = d.length;
        double[] xvv = new double[n];
        for (int i = 0; i < n; i++) xvv[i] = ax != null ? (i < xv().length ? xv()[i] : Double.NaN) : i + 1;
        ChartMath.Fit f = ChartMath.fit(xvv, d, so.trend, so.trendN);
        if (f == null) return;
        line.setStrokeWidth(1.6f * dp);
        line.setColor(color(k));
        line.setPathEffect(new DashPathEffect(new float[]{6 * dp, 4 * dp}, 0));
        Path path = new Path();
        boolean pen = false;
        float lastX = 0, lastY = 0;
        for (int i = 0; i < n; i++) {
            if (Double.isNaN(f.y[i])) {
                pen = false;
                continue;
            }
            float x = ax != null ? ax.pos(xvv[i], plotL, plotR) : plotL + i * slot + slot / 2, y = a.pos(f.y[i], plotB, plotT);
            if (!pen) path.moveTo(x, y);
            else path.lineTo(x, y);
            pen = true;
            lastX = x;
            lastY = y;
        }
        c.drawPath(path, line);
        line.setPathEffect(null);
        line.setStrokeWidth(dp);
        if (so.trendEq && !f.equation.isEmpty()) {
            String t = f.equation + (Double.isNaN(f.r2) ? "" : "   R\u00b2 = " + trim(Math.round(f.r2 * 10000) / 10000.0));
            text.setTextSize(10 * dp);
            float tw = text.measureText(t);
            txt(c, t, Math.max(plotL + 4 * dp, Math.min(plotR - tw - 4 * dp, lastX - tw)), Math.max(plotT + 12 * dp, lastY - 8 * dp), 10 * dp, color(k), true);
        }
    }

    private void drawPie(Canvas c, float left, float top, float right, float bottom) {
        double[] d = s.data.get(0);
        double tot = 0;
        for (double v : d) if (v > 0) tot += v;
        pcx = (left + right) / 2f;
        pcy = (top + bottom) / 2f;
        pr = Math.min((right - left) / 2f - 8 * dp, (bottom - top) / 2f - 8 * dp);
        if (tot <= 0 || pr < 10 * dp) {
            txt(c, "A pie chart needs positive values.", left + 8 * dp, top + 20 * dp, 11 * dp, 0xFF5F6368, false);
            return;
        }
        RectF oval = new RectF(pcx - pr, pcy - pr, pcx + pr, pcy + pr);
        fill.setStyle(Paint.Style.FILL);
        float a = -90;
        for (int i = 0; i < d.length && i < s.cats.size(); i++) {
            if (!(d[i] > 0)) continue;
            float sweep = (float) (d[i] / tot * 360);
            fill.setColor(paletteColor(i));
            RectF o = oval;
            if (i == selected) {
                double mid = Math.toRadians(a + sweep / 2);
                float dx = (float) Math.cos(mid) * 8 * dp, dy = (float) Math.sin(mid) * 8 * dp;
                o = new RectF(oval.left + dx, oval.top + dy, oval.right + dx, oval.bottom + dy);
            }
            c.drawArc(o, a, sweep, true, fill);
            line.setColor(0xFFFFFFFF);
            line.setPathEffect(null);
            c.drawArc(o, a, sweep, true, line);
            if (sweep > 18) {
                double mid = Math.toRadians(a + sweep / 2);
                float rad = s.ctype == DOUGHNUT ? pr * 0.78f : pr * 0.65f;
                String t = s.dataLabels ? fmt(d[i]) + " (" + trim(Math.round(d[i] / tot * 1000) / 10.0) + "%)" : trim(Math.round(d[i] / tot * 1000) / 10.0) + "%";
                text.setTextSize(10 * dp);
                txt(c, t, (float) (pcx + Math.cos(mid) * rad) - text.measureText(t) / 2, (float) (pcy + Math.sin(mid) * rad) + 4 * dp, 10 * dp, 0xFFFFFFFF, false);
            }
            a += sweep;
        }
        if (s.ctype == DOUGHNUT) {
            fill.setColor(0xFFFFFFFF);
            c.drawCircle(pcx, pcy, pr * 0.55f, fill);
        }
    }

    /** Category (or pie slice) under the point, or -1. */
    public int hit(float x, float y) {
        if (s.cats.isEmpty() || s.data.isEmpty()) return -1;
        int pick = -1;
        if (isPie(s.ctype)) {
            double dx = x - pcx, dy = y - pcy;
            double dist = Math.sqrt(dx * dx + dy * dy);
            if (dist <= pr + 10 * dp && !(s.ctype == DOUGHNUT && dist < pr * 0.55f)) {
                double ang = Math.toDegrees(Math.atan2(dy, dx)) + 90;
                if (ang < 0) ang += 360;
                double[] d = s.data.get(0);
                double tot = 0;
                for (double v : d) if (v > 0) tot += v;
                double acc = 0;
                for (int i = 0; i < d.length && i < s.cats.size() && tot > 0; i++) {
                    if (!(d[i] > 0)) continue;
                    acc += d[i] / tot * 360;
                    if (ang <= acc) {
                        pick = i;
                        break;
                    }
                }
            }
        } else if (s.ctype != SCATTER) {
            int n = s.cats.size();
            if (s.ctype == BAR) {
                float slot = (plotB - plotT) / n;
                if (y >= plotT && y <= plotB) pick = (int) ((y - plotT) / slot);
            } else {
                float slot = (plotR - plotL) / n;
                if (x >= plotL && x <= plotR) pick = (int) ((x - plotL) / slot);
            }
            if (pick >= n) pick = n - 1;
        }
        return pick;
    }

    // ---------------- sparklines ----------------

    /** Draws one sparkline into a cell rectangle. min / max are the scale to use (NaN = from the values). */
    public static void drawSparkline(Canvas c, RectF cell, double[] v, Sparkline sp, double gmin, double gmax, float density, Paint paint) {
        if (v == null || v.length == 0) return;
        float pad = 3 * density;
        float l = cell.left + pad, t = cell.top + pad, r = cell.right - pad, b = cell.bottom - pad;
        if (r - l < 6 || b - t < 6) return;
        double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
        int hiI = -1, loI = -1, first = -1, last = -1;
        for (int i = 0; i < v.length; i++) {
            if (Double.isNaN(v[i])) continue;
            if (first < 0) first = i;
            last = i;
            if (v[i] > hi) {
                hi = v[i];
                hiI = i;
            }
            if (v[i] < lo) {
                lo = v[i];
                loI = i;
            }
        }
        if (first < 0) return;
        double min = Double.isNaN(gmin) ? lo : gmin, max = Double.isNaN(gmax) ? hi : gmax;
        if (sp.type == Sparkline.COLUMN) {
            min = Math.min(min, 0);
            max = Math.max(max, 0);
        }
        if (max == min) {
            max = min + 1;
            min = min - 1;
        }
        int n = v.length;
        float slot = (r - l) / n;
        paint.setStyle(Paint.Style.FILL);
        if (sp.type == Sparkline.LINE) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.5f * density);
            paint.setColor(sp.color);
            Path path = new Path();
            boolean pen = false;
            for (int i = 0; i < n; i++) {
                if (Double.isNaN(v[i])) {
                    pen = false;
                    continue;
                }
                float x = l + i * slot + slot / 2, y = (float) (b - (v[i] - min) / (max - min) * (b - t));
                if (!pen) path.moveTo(x, y);
                else path.lineTo(x, y);
                pen = true;
            }
            c.drawPath(path, paint);
            paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < n; i++) {
                if (Double.isNaN(v[i])) continue;
                int col = 0;
                if (sp.markers) col = sp.color;
                if (sp.negative && v[i] < 0) col = sp.negColor;
                if (sp.high && i == hiI) col = sp.markColor;
                if (sp.low && i == loI) col = sp.markColor;
                if (sp.first && i == first) col = sp.markColor;
                if (sp.last && i == last) col = sp.markColor;
                if (col == 0) continue;
                paint.setColor(col);
                c.drawCircle(l + i * slot + slot / 2, (float) (b - (v[i] - min) / (max - min) * (b - t)), 2.2f * density, paint);
            }
            return;
        }
        float zero = (float) (b - (0 - min) / (max - min) * (b - t));
        zero = Math.max(t, Math.min(b, zero));
        for (int i = 0; i < n; i++) {
            if (Double.isNaN(v[i])) continue;
            int col = sp.color;
            if (sp.negative && v[i] < 0) col = sp.negColor;
            if ((sp.high && i == hiI) || (sp.low && i == loI) || (sp.first && i == first) || (sp.last && i == last)) col = sp.markColor;
            paint.setColor(col);
            float x0 = l + i * slot + slot * 0.15f, x1 = l + (i + 1) * slot - slot * 0.15f;
            if (sp.type == Sparkline.COLUMN) {
                float y = (float) (b - (v[i] - min) / (max - min) * (b - t));
                c.drawRect(x0, Math.min(y, zero), x1, Math.max(y, zero) + (Math.abs(y - zero) < 1 ? 1 : 0), paint);
            } else {
                float mid = (t + b) / 2, hh = (b - t) * 0.4f;
                if (v[i] > 0) c.drawRect(x0, mid - hh, x1, mid, paint);
                else if (v[i] < 0) c.drawRect(x0, mid, x1, mid + hh, paint);
                else c.drawRect(x0, mid - 0.5f * density, x1, mid + 0.5f * density, paint);
            }
        }
        if (sp.type == Sparkline.WINLOSS) {
            paint.setColor(0xFFBDC1C6);
            paint.setStrokeWidth(density);
            c.drawLine(l, (t + b) / 2, r, (t + b) / 2, paint);
        }
    }
}
