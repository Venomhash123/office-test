package com.officelite.app.word;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;

import java.io.ByteArrayOutputStream;
import java.util.List;

/** Draws charts, SmartArt-style diagrams and WordArt as PNG pictures (original code, Canvas only). */
final class GenArt {
    private GenArt() {
    }

    static final int[] PALETTE = {0xFF4472C4, 0xFFED7D31, 0xFFA5A5A5, 0xFFFFC000, 0xFF5B9BD5, 0xFF70AD47, 0xFF264478, 0xFF9E480E};

    static byte[] png(Bitmap b) {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.PNG, 100, bo);
        b.recycle();
        return bo.toByteArray();
    }

    private static Paint text(int size, int color, boolean bold) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(size);
        p.setColor(color);
        p.setFakeBoldText(bold);
        return p;
    }

    private static String shorten(String s, Paint p, float maxW) {
        if (p.measureText(s) <= maxW) return s;
        while (s.length() > 1 && p.measureText(s + "\u2026") > maxW) s = s.substring(0, s.length() - 1);
        return s + "\u2026";
    }

    private static String num(double v) {
        return v == Math.rint(v) && Math.abs(v) < 1e9 ? String.valueOf((long) v) : String.format(java.util.Locale.US, "%.2f", v);
    }

    /** type: 0 column, 1 bar, 2 line, 3 pie. */
    static byte[] chart(int type, String title, List<String> labels, double[] vals) {
        int W = 900, H = 560;
        Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(0xFFFFFFFF);
        Paint tp = text(30, 0xFF222222, true);
        if (title != null && !title.isEmpty()) c.drawText(shorten(title, tp, W - 40), 20, 42, tp);
        int n = vals.length;
        Paint lab = text(20, 0xFF444444, false);
        Paint grid = new Paint();
        grid.setColor(0xFFDDDDDD);
        grid.setStrokeWidth(2);
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        if (type == 3) {
            double sum = 0;
            for (double v : vals) sum += Math.max(0, v);
            if (sum <= 0) sum = 1;
            RectF oval = new RectF(40, 70, 40 + 440, 70 + 440);
            float a = -90;
            for (int i = 0; i < n; i++) {
                float sw = (float) (Math.max(0, vals[i]) / sum * 360);
                fill.setColor(PALETTE[i % PALETTE.length]);
                c.drawArc(oval, a, sw, true, fill);
                a += sw;
                float ly = 100 + i * 34;
                if (ly < H - 20) {
                    c.drawRect(520, ly - 18, 542, ly + 4, fill);
                    int pct = (int) Math.round(Math.max(0, vals[i]) / sum * 100);
                    c.drawText(shorten(labels.get(i), lab, 230) + "  " + pct + "%", 552, ly, lab);
                }
            }
            return png(bmp);
        }
        double max = 0, min = 0;
        for (double v : vals) {
            max = Math.max(max, v);
            min = Math.min(min, v);
        }
        if (max == min) max = min + 1;
        float left = type == 1 ? 170 : 80, top = 70, right = W - 30, bottom = type == 1 ? H - 50 : H - 90;
        // gridlines and value axis
        for (int g = 0; g <= 5; g++) {
            double v = min + (max - min) * g / 5;
            if (type == 1) {
                float x = left + (right - left) * g / 5f;
                c.drawLine(x, top, x, bottom, grid);
                c.drawText(num(v), x - 14, bottom + 30, lab);
            } else {
                float y = bottom - (bottom - top) * g / 5f;
                c.drawLine(left, y, right, y, grid);
                c.drawText(num(v), 6, y + 7, lab);
            }
        }
        float slot = ((type == 1 ? bottom - top : right - left)) / Math.max(1, n);
        Path line = new Path();
        Paint lp = new Paint(Paint.ANTI_ALIAS_FLAG);
        lp.setStyle(Paint.Style.STROKE);
        lp.setStrokeWidth(5);
        lp.setColor(PALETTE[0]);
        for (int i = 0; i < n; i++) {
            fill.setColor(PALETTE[type == 2 ? 0 : i % PALETTE.length]);
            double v = vals[i];
            if (type == 0) {
                float x0 = left + slot * i + slot * 0.15f, x1 = left + slot * (i + 1) - slot * 0.15f;
                float y = bottom - (float) ((v - min) / (max - min)) * (bottom - top);
                c.drawRect(x0, y, x1, bottom, fill);
                String s = num(v);
                c.drawText(s, (x0 + x1) / 2 - lab.measureText(s) / 2, y - 6, lab);
                String l = shorten(labels.get(i), lab, slot);
                c.drawText(l, left + slot * i + slot / 2 - lab.measureText(l) / 2, bottom + 28, lab);
            } else if (type == 1) {
                float y0 = top + slot * i + slot * 0.15f, y1 = top + slot * (i + 1) - slot * 0.15f;
                float x = left + (float) ((v - min) / (max - min)) * (right - left);
                c.drawRect(left, y0, x, y1, fill);
                c.drawText(num(v), x + 6, (y0 + y1) / 2 + 7, lab);
                c.drawText(shorten(labels.get(i), lab, left - 12), 6, (y0 + y1) / 2 + 7, lab);
            } else {
                float x = left + slot * i + slot / 2;
                float y = bottom - (float) ((v - min) / (max - min)) * (bottom - top);
                if (i == 0) line.moveTo(x, y); else line.lineTo(x, y);
                String l = shorten(labels.get(i), lab, slot);
                c.drawText(l, x - lab.measureText(l) / 2, bottom + 28, lab);
            }
        }
        if (type == 2) {
            c.drawPath(line, lp);
            for (int i = 0; i < n; i++) {
                float x = left + slot * i + slot / 2;
                float y = bottom - (float) ((vals[i] - min) / (max - min)) * (bottom - top);
                c.drawCircle(x, y, 8, fill);
                String s = num(vals[i]);
                c.drawText(s, x - lab.measureText(s) / 2, y - 14, lab);
            }
        }
        Paint axis = new Paint();
        axis.setColor(0xFF555555);
        axis.setStrokeWidth(3);
        c.drawLine(left, top, left, bottom, axis);
        c.drawLine(left, bottom, right, bottom, axis);
        return png(bmp);
    }

    private static void box(Canvas c, RectF r, String s, int color) {
        Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
        f.setColor(color);
        c.drawRoundRect(r, 18, 18, f);
        Paint t = text(26, 0xFFFFFFFF, true);
        // wrap into at most 3 lines
        String[] words = s.split(" ");
        java.util.ArrayList<String> lines = new java.util.ArrayList<>();
        String cur = "";
        for (String w : words) {
            String tr = cur.isEmpty() ? w : cur + " " + w;
            if (t.measureText(tr) > r.width() - 20 && !cur.isEmpty()) {
                lines.add(cur);
                cur = w;
            } else cur = tr;
        }
        lines.add(cur);
        while (lines.size() > 3) {
            String l2 = lines.remove(lines.size() - 1);
            lines.set(lines.size() - 1, lines.get(lines.size() - 1) + " " + l2);
        }
        float lh = 32, y = r.centerY() - (lines.size() - 1) * lh / 2 + 9;
        for (String l : lines) {
            String sh = shorten(l, t, r.width() - 16);
            c.drawText(sh, r.centerX() - t.measureText(sh) / 2, y, t);
            y += lh;
        }
    }

    private static void arrow(Canvas c, float x0, float y0, float x1, float y1) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFF7F7F7F);
        p.setStrokeWidth(6);
        c.drawLine(x0, y0, x1, y1, p);
        double a = Math.atan2(y1 - y0, x1 - x0);
        Path h = new Path();
        h.moveTo(x1, y1);
        h.lineTo((float) (x1 - 22 * Math.cos(a - 0.4)), (float) (y1 - 22 * Math.sin(a - 0.4)));
        h.lineTo((float) (x1 - 22 * Math.cos(a + 0.4)), (float) (y1 - 22 * Math.sin(a + 0.4)));
        h.close();
        p.setStyle(Paint.Style.FILL);
        c.drawPath(h, p);
    }

    /** kind: 0 process, 1 vertical list, 2 cycle, 3 hierarchy (first line is the top box). Returns {png} and sets size in out[0..1]. */
    static byte[] smartArt(int kind, List<String> items, int[] outSize) {
        int n = Math.max(1, Math.min(items.size(), 10));
        int W, H;
        Bitmap bmp;
        Canvas c;
        if (kind == 0) {
            int per = Math.min(n, 4), rows = (n + per - 1) / per;
            W = 1000;
            H = rows * 200 + 20;
            bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            c = new Canvas(bmp);
            float bw = (W - 20 - (per - 1) * 60) / (float) per;
            for (int i = 0; i < n; i++) {
                int r = i / per, col = i % per;
                float x = 10 + col * (bw + 60), y = 20 + r * 200;
                box(c, new RectF(x, y, x + bw, y + 140), items.get(i), PALETTE[i % PALETTE.length]);
                if (i < n - 1 && col < per - 1) arrow(c, x + bw + 6, y + 70, x + bw + 54, y + 70);
                else if (i < n - 1) arrow(c, x + bw / 2, y + 146, 10 + bw / 2, y + 194);
            }
        } else if (kind == 1) {
            W = 800;
            H = n * 110 + 10;
            bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            c = new Canvas(bmp);
            for (int i = 0; i < n; i++) box(c, new RectF(10, 10 + i * 110, W - 10, 100 + i * 110), items.get(i), PALETTE[i % PALETTE.length]);
        } else if (kind == 2) {
            W = 800;
            H = 800;
            bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            c = new Canvas(bmp);
            float cx = W / 2f, cy = H / 2f, R = 290;
            for (int i = 0; i < n; i++) {
                double a1 = -Math.PI / 2 + 2 * Math.PI * i / n, a2 = -Math.PI / 2 + 2 * Math.PI * ((i + 1) % n) / n;
                if (n > 1) arrow(c, (float) (cx + R * Math.cos(a1 + 0.35)), (float) (cy + R * Math.sin(a1 + 0.35)),
                        (float) (cx + R * Math.cos(a2 - 0.35 + (i == n - 1 ? 2 * Math.PI : 0) * 0)), (float) (cy + R * Math.sin(a2 - 0.35)));
            }
            for (int i = 0; i < n; i++) {
                double a = -Math.PI / 2 + 2 * Math.PI * i / n;
                float x = (float) (cx + R * Math.cos(a)), y = (float) (cy + R * Math.sin(a));
                box(c, new RectF(x - 100, y - 55, x + 100, y + 55), items.get(i), PALETTE[i % PALETTE.length]);
            }
        } else {
            int kids = Math.max(0, n - 1);
            int per = Math.max(1, Math.min(kids, 4));
            int rows = kids == 0 ? 0 : (kids + per - 1) / per;
            W = 1000;
            H = 160 + rows * 170 + 20;
            bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            c = new Canvas(bmp);
            Paint ln = new Paint(Paint.ANTI_ALIAS_FLAG);
            ln.setColor(0xFF7F7F7F);
            ln.setStrokeWidth(5);
            box(c, new RectF(W / 2f - 160, 10, W / 2f + 160, 110), items.get(0), PALETTE[0]);
            float bw = (W - 20 - (per - 1) * 30) / (float) per;
            for (int i = 0; i < kids; i++) {
                int r = i / per, col = i % per;
                float x = 10 + col * (bw + 30), y = 160 + r * 170;
                float px = x + bw / 2;
                c.drawLine(W / 2f, 110, W / 2f, y - 25 + (r == 0 ? 0 : -r * 0), ln);
                c.drawLine(Math.min(px, W / 2f), y - 25, Math.max(px, W / 2f), y - 25, ln);
                c.drawLine(px, y - 25, px, y, ln);
                box(c, new RectF(x, y, x + bw, y + 110), items.get(i + 1), PALETTE[(i + 1) % PALETTE.length]);
            }
        }
        c.drawColor(0, android.graphics.PorterDuff.Mode.DST_OVER);
        outSize[0] = W;
        outSize[1] = H;
        return png(bmp);
    }

    /** style: 0 gradient, 1 outline, 2 shadow, 3 plain bold. */
    static byte[] wordArt(String s, int style, int rgb, int[] outSize) {
        Paint p = text(120, 0xFF000000 | rgb, true);
        p.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD_ITALIC));
        float tw = p.measureText(s);
        float scale = tw > 1400 ? 1400f / tw : 1f;
        p.setTextSize(120 * scale);
        tw = p.measureText(s);
        int W = (int) tw + 60, H = (int) (200 * scale) + 20;
        Bitmap bmp = Bitmap.createBitmap(Math.max(W, 60), Math.max(H, 60), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        float y = H * 0.72f;
        if (style == 0) {
            int dark = 0xFF000000 | (((rgb >> 16 & 255) * 5 / 10) << 16 | ((rgb >> 8 & 255) * 5 / 10) << 8 | ((rgb & 255) * 5 / 10));
            p.setShader(new LinearGradient(0, y - 100 * scale, 0, y + 20 * scale, 0xFF000000 | rgb, dark, Shader.TileMode.CLAMP));
            c.drawText(s, 30, y, p);
        } else if (style == 1) {
            Paint st = new Paint(p);
            st.setStyle(Paint.Style.STROKE);
            st.setStrokeWidth(5);
            st.setColor(0xFF000000 | rgb);
            Paint fl = new Paint(p);
            fl.setColor(0xFFFFFFFF);
            c.drawText(s, 30, y, fl);
            c.drawText(s, 30, y, st);
        } else if (style == 2) {
            Paint sh = new Paint(p);
            sh.setColor(0x66000000);
            c.drawText(s, 38, y + 8, sh);
            c.drawText(s, 30, y, p);
        } else {
            c.drawText(s, 30, y, p);
        }
        outSize[0] = bmp.getWidth();
        outSize[1] = bmp.getHeight();
        return png(bmp);
    }
}
