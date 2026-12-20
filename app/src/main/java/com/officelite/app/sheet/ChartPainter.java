package com.officelite.app.sheet;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Draws a chart (column, stacked, bar, line or pie) of a pivot table onto any canvas; shared by the chart dialog and the charts floating on the sheet. */
public final class ChartPainter {
    public static final int COLUMN = 0, STACKED = 1, BAR = 2, LINE = 3, PIE = 4;
    public static final String[] TYPE_NAMES = {"Column", "Stacked column", "Bar", "Line", "Pie"};
    private static final int[] PALETTE = {0xFF4472C4, 0xFFED7D31, 0xFFA5A5A5, 0xFFFFC000, 0xFF5B9BD5, 0xFF70AD47,
            0xFF264478, 0xFF9E480E, 0xFF636363, 0xFF997300};

    private List<String> cats = new ArrayList<>();
    private List<String> series = new ArrayList<>();
    private List<double[]> data = new ArrayList<>();
    private int type = COLUMN;
    private int selected = -1;
    private String title = "";

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float dp;

    public void setScale(float density) {
        dp = density;
        text.setTextSize(11 * dp);
    }

    public ChartPainter(float density) {
        dp = density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(dp);
        text.setColor(0xFF202124);
        text.setTextSize(11 * dp);
    }

    public void setData(String title, List<String> categories, List<String> seriesNames, List<double[]> values) {
        this.title = title == null ? "" : title;
        cats = categories;
        series = seriesNames;
        data = values;
        selected = -1;
    }

    public void setType(int t) {
        type = t;
        selected = -1;
    }

    public int selected() {
        return selected;
    }

    public void setSelected(int i) {
        selected = i;
    }

    private static int color(int i) {
        return PALETTE[i % PALETTE.length];
    }

    private static String fmt(double v) {
        double a = Math.abs(v);
        if (a >= 1e9) return trim(v / 1e9) + "B";
        if (a >= 1e6) return trim(v / 1e6) + "M";
        if (a >= 1e4) return trim(v / 1e3) + "k";
        return trim(v);
    }

    private static String trim(double v) {
        if (v == Math.rint(v)) return String.valueOf((long) v);
        String s = String.format(Locale.US, "%.2f", v);
        if (s.contains(".")) s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
        return s;
    }

    private String clip(String s, float max) {
        if (s == null) return "";
        if (text.measureText(s) <= max) return s;
        int n = s.length();
        while (n > 1 && text.measureText(s, 0, n) + text.measureText("\u2026") > max) n--;
        return s.substring(0, n) + "\u2026";
    }

    private static double niceStep(double range, int ticks) {
        if (range <= 0) return 1;
        double raw = range / ticks;
        double mag = Math.pow(10, Math.floor(Math.log10(raw)));
        double f = raw / mag;
        double n = f <= 1 ? 1 : f <= 2 ? 2 : f <= 5 ? 5 : 10;
        return n * mag;
    }

    // plot geometry shared by drawing and tapping
    private float plotL, plotT, plotR, plotB;
    private double axMin, axMax;

    private void computeAxis() {
        double lo = 0, hi = 0;
        if (type == STACKED) {
            for (int i = 0; i < cats.size(); i++) {
                double pos = 0, neg = 0;
                for (double[] s : data) {
                    double v = i < s.length && !Double.isNaN(s[i]) ? s[i] : 0;
                    if (v >= 0) pos += v;
                    else neg += v;
                }
                hi = Math.max(hi, pos);
                lo = Math.min(lo, neg);
            }
        } else {
            for (double[] s : data) {
                for (double v : s) {
                    if (Double.isNaN(v) || Double.isInfinite(v)) continue;
                    hi = Math.max(hi, v);
                    lo = Math.min(lo, v);
                }
            }
        }
        if (hi == lo) hi = lo + 1;
        double step = niceStep(hi - lo, 5);
        axMin = Math.floor(lo / step) * step;
        axMax = Math.ceil(hi / step) * step;
        if (axMax == axMin) axMax = axMin + step;
    }

    private float legendHeight(Canvas c, int w) {
        // legend: series names (or categories for a pie)
        List<String> names = type == PIE ? cats : series;
        if (type == PIE && names.size() > 12) return 0;
        float x = 8 * dp, y = 0, rowH = 16 * dp;
        float h = rowH;
        for (int i = 0; i < names.size(); i++) {
            String n = clip(names.get(i), w * 0.45f);
            float need = 14 * dp + text.measureText(n) + 10 * dp;
            if (x + need > w - 8 * dp && x > 8 * dp) {
                x = 8 * dp;
                y += rowH;
                h += rowH;
            }
            if (c != null) {
                fill.setStyle(Paint.Style.FILL);
                fill.setColor(color(i));
                c.drawRect(x, y + 3 * dp, x + 9 * dp, y + 12 * dp, fill);
                text.setColor(0xFF202124);
                c.drawText(n, x + 13 * dp, y + 12 * dp, text);
            }
            x += need;
        }
        return h;
    }

    /** Draws the chart into a w x h pixel area whose top-left corner is the canvas origin. */
    public void draw(Canvas c, int w, int h) {
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(0xFFFFFFFF);
        c.drawRect(0, 0, w, h, fill);
        if (cats.isEmpty() || data.isEmpty()) {
            text.setColor(0xFF5F6368);
            c.drawText("No data to chart. Add a field to Values (and Rows) first.", 12 * dp, 30 * dp, text);
            return;
        }
        float top = 6 * dp;
        text.setColor(0xFF202124);
        text.setFakeBoldText(true);
        c.drawText(clip(title, w - 16 * dp), 8 * dp, top + 12 * dp, text);
        text.setFakeBoldText(false);
        top += 18 * dp;
        c.save();
        c.translate(0, top);
        float lh = legendHeight(c, w);
        c.restore();
        top += lh + 4 * dp;
        // caption of the tapped category
        String cap = null;
        if (selected >= 0 && selected < cats.size()) {
            StringBuilder sb = new StringBuilder(cats.get(selected)).append(": ");
            if (type == PIE) {
                double v = data.get(0).length > selected && !Double.isNaN(data.get(0)[selected]) ? data.get(0)[selected] : 0;
                double tot = 0;
                for (double x : data.get(0)) if (x > 0) tot += x;
                sb.append(trim(v));
                if (tot > 0 && v > 0) sb.append(" (").append(trim(Math.round(v / tot * 1000) / 10.0)).append("%)");
            } else {
                for (int s = 0; s < data.size(); s++) {
                    if (s > 0) sb.append("; ");
                    if (data.size() > 1) sb.append(series.get(s)).append(" = ");
                    sb.append(trim(selected < data.get(s).length ? data.get(s)[selected] : 0));
                }
            }
            cap = sb.toString();
        }
        text.setFakeBoldText(true);
        text.setColor(0xFF1A73E8);
        if (cap != null) c.drawText(clip(cap, w - 16 * dp), 8 * dp, top + 11 * dp, text);
        text.setFakeBoldText(false);
        top += 18 * dp;

        if (type == PIE) {
            drawPie(c, w, h, top);
            return;
        }
        boolean horiz = type == BAR;
        computeAxis();
        int n = cats.size();
        float labelW = 0;
        if (horiz) {
            for (String s : cats) labelW = Math.max(labelW, Math.min(text.measureText(s), w * 0.3f));
            labelW += 6 * dp;
        }
        plotL = horiz ? 8 * dp + labelW : 46 * dp;
        plotR = w - 12 * dp;
        plotT = top + 4 * dp;
        plotB = h - (horiz ? 22 * dp : 30 * dp);
        double step = niceStep(axMax - axMin, 5);
        line.setColor(0xFFE0E0E0);
        text.setColor(0xFF5F6368);
        text.setTextSize(10 * dp);
        for (double v = axMin; v <= axMax + step / 2; v += step) {
            if (horiz) {
                float x = (float) (plotL + (v - axMin) / (axMax - axMin) * (plotR - plotL));
                c.drawLine(x, plotT, x, plotB, line);
                String t = fmt(v);
                c.drawText(t, x - text.measureText(t) / 2, plotB + 14 * dp, text);
            } else {
                float y = (float) (plotB - (v - axMin) / (axMax - axMin) * (plotB - plotT));
                c.drawLine(plotL, y, plotR, y, line);
                String t = fmt(v);
                c.drawText(t, plotL - 4 * dp - text.measureText(t), y + 3.5f * dp, text);
            }
        }
        text.setTextSize(11 * dp);
        // zero line
        line.setColor(0xFF9AA0A6);
        if (horiz) {
            float x0 = (float) (plotL + (0 - axMin) / (axMax - axMin) * (plotR - plotL));
            c.drawLine(x0, plotT, x0, plotB, line);
        } else {
            float y0 = (float) (plotB - (0 - axMin) / (axMax - axMin) * (plotB - plotT));
            c.drawLine(plotL, y0, plotR, y0, line);
        }
        float slot = (horiz ? (plotB - plotT) : (plotR - plotL)) / n;
        int ns = data.size();
        // selected band
        if (selected >= 0 && selected < n) {
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(0x1F1A73E8);
            if (horiz) c.drawRect(plotL, plotT + selected * slot, plotR, plotT + (selected + 1) * slot, fill);
            else c.drawRect(plotL + selected * slot, plotT, plotL + (selected + 1) * slot, plotB, fill);
        }
        // category labels
        text.setColor(0xFF202124);
        text.setTextSize(10 * dp);
        int every = 1;
        if (!horiz) {
            float maxLabel = Math.max(24 * dp, slot);
            float widest = 0;
            for (int i = 0; i < Math.min(n, 60); i++) widest = Math.max(widest, text.measureText(cats.get(i)));
            float avail = Math.min(widest, 70 * dp);
            every = Math.max(1, (int) Math.ceil((avail + 4 * dp) / maxLabel));
        } else {
            every = Math.max(1, (int) Math.ceil(12 * dp / Math.max(slot, 1)));
        }
        for (int i = 0; i < n; i += every) {
            if (horiz) {
                String t = clip(cats.get(i), labelW);
                c.drawText(t, plotL - 4 * dp - text.measureText(t), plotT + i * slot + slot / 2 + 3.5f * dp, text);
            } else {
                String t = clip(cats.get(i), Math.max(slot * every, 24 * dp) - 2 * dp);
                c.drawText(t, plotL + i * slot + (slot - text.measureText(t)) / 2 + (every > 1 ? slot * (every - 1) / 2 - 0 : 0) * 0,
                        plotB + 14 * dp, text);
            }
        }
        text.setTextSize(11 * dp);
        fill.setStyle(Paint.Style.FILL);
        if (type == LINE) {
            line.setStrokeWidth(2 * dp);
            for (int s = 0; s < ns; s++) {
                line.setColor(color(s));
                fill.setColor(color(s));
                Path path = new Path();
                double[] d = data.get(s);
                boolean pen = false;
                for (int i = 0; i < n; i++) {
                    if (i >= d.length || Double.isNaN(d[i])) {
                        pen = false;
                        continue;
                    }
                    float x = plotL + i * slot + slot / 2;
                    float y = yOf(d[i]);
                    if (!pen) path.moveTo(x, y);
                    else path.lineTo(x, y);
                    pen = true;
                    if (n <= 200) c.drawCircle(x, y, 3 * dp, fill);
                }
                c.drawPath(path, line);
            }
            line.setStrokeWidth(dp);
            return;
        }
        for (int i = 0; i < n; i++) {
            if (type == STACKED) {
                double pos = 0, neg = 0;
                for (int s = 0; s < ns; s++) {
                    double v = i < data.get(s).length && !Double.isNaN(data.get(s)[i]) ? data.get(s)[i] : 0;
                    double a = v >= 0 ? pos : neg, b = a + v;
                    if (v >= 0) pos = b;
                    else neg = b;
                    fill.setColor(color(s));
                    float x0 = plotL + i * slot + slot * 0.12f, x1 = plotL + (i + 1) * slot - slot * 0.12f;
                    c.drawRect(x0, Math.min(yOf(a), yOf(b)), x1, Math.max(yOf(a), yOf(b)), fill);
                }
            } else {
                float gw = slot * 0.76f, bw = gw / ns;
                for (int s = 0; s < ns; s++) {
                    double v = i < data.get(s).length ? data.get(s)[i] : 0;
                    if (Double.isNaN(v)) continue;
                    fill.setColor(color(s));
                    if (horiz) {
                        float y0 = plotT + i * slot + slot * 0.12f + s * bw;
                        float xa = xOf(0), xb = xOf(v);
                        c.drawRect(Math.min(xa, xb), y0, Math.max(xa, xb), y0 + bw, fill);
                    } else {
                        float x0 = plotL + i * slot + slot * 0.12f + s * bw;
                        float ya = yOf(0), yb = yOf(v);
                        c.drawRect(x0, Math.min(ya, yb), x0 + bw, Math.max(ya, yb), fill);
                    }
                }
            }
        }
    }

    private float yOf(double v) {
        return (float) (plotB - (v - axMin) / (axMax - axMin) * (plotB - plotT));
    }

    private float xOf(double v) {
        return (float) (plotL + (v - axMin) / (axMax - axMin) * (plotR - plotL));
    }

    private float pcx, pcy, pr;

    private void drawPie(Canvas c, int w, int h, float top) {
        double[] d = data.get(0);
        double tot = 0;
        for (double v : d) if (v > 0) tot += v;
        pcx = w / 2f;
        pcy = top + (h - top) / 2f;
        pr = Math.min(w / 2f - 16 * dp, (h - top) / 2f - 8 * dp);
        if (tot <= 0 || pr < 10 * dp) {
            text.setColor(0xFF5F6368);
            c.drawText("A pie chart needs positive values.", 12 * dp, top + 20 * dp, text);
            return;
        }
        RectF oval = new RectF(pcx - pr, pcy - pr, pcx + pr, pcy + pr);
        fill.setStyle(Paint.Style.FILL);
        float a = -90;
        for (int i = 0; i < d.length && i < cats.size(); i++) {
            if (!(d[i] > 0)) continue;
            float sweep = (float) (d[i] / tot * 360);
            fill.setColor(color(i));
            RectF o = oval;
            if (i == selected) {
                double mid = Math.toRadians(a + sweep / 2);
                float dx = (float) Math.cos(mid) * 8 * dp, dy = (float) Math.sin(mid) * 8 * dp;
                o = new RectF(oval.left + dx, oval.top + dy, oval.right + dx, oval.bottom + dy);
            }
            c.drawArc(o, a, sweep, true, fill);
            line.setColor(0xFFFFFFFF);
            c.drawArc(o, a, sweep, true, line);
            if (sweep > 18) {
                double mid = Math.toRadians(a + sweep / 2);
                String t = trim(Math.round(d[i] / tot * 1000) / 10.0) + "%";
                text.setColor(0xFFFFFFFF);
                c.drawText(t, (float) (pcx + Math.cos(mid) * pr * 0.65) - text.measureText(t) / 2,
                        (float) (pcy + Math.sin(mid) * pr * 0.65) + 4 * dp, text);
            }
            a += sweep;
        }
    }

    /** Category (or pie slice) under the point, or -1. */
    public int hit(float x, float y) {
        if (cats.isEmpty() || data.isEmpty()) return -1;
        int pick = -1;
        if (type == PIE) {
            double dx = x - pcx, dy = y - pcy;
            if (Math.sqrt(dx * dx + dy * dy) <= pr + 10 * dp) {
                double ang = Math.toDegrees(Math.atan2(dy, dx)) + 90;
                if (ang < 0) ang += 360;
                double[] d = data.get(0);
                double tot = 0;
                for (double v : d) if (v > 0) tot += v;
                double acc = 0;
                for (int i = 0; i < d.length && i < cats.size() && tot > 0; i++) {
                    if (!(d[i] > 0)) continue;
                    acc += d[i] / tot * 360;
                    if (ang <= acc) {
                        pick = i;
                        break;
                    }
                }
            }
        } else {
            int n = cats.size();
            if (type == BAR) {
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
}
