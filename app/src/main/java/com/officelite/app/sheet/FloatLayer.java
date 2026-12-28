package com.officelite.app.sheet;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;

import com.officelite.app.core.FloatObj;
import com.officelite.app.core.Pivot;
import com.officelite.app.core.Sheet;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Draws and handles the objects floating over the grid: charts, slicer panels and timeline panels. */
final class FloatLayer {
    static final int A_TOGGLE = 1, A_CLEAR = 2, A_RANGE = 3;

    interface Geo {
        float x(int col);

        float y(int row);

        int colAt(float x);

        int rowAt(float y);

        float unit();
    }

    interface Callback {
        /** Called once before a move / resize starts (undo checkpoint). */
        void before();

        /** A float moved, resized or scrolled. */
        void changed(boolean persistent);

        /** A slicer item / timeline segment / clear button was tapped. */
        void edit(FloatObj o, int action, int index, double a, double b);

        /** Long press on a float: show its menu. */
        void menu(FloatObj o);

        Pivot pivotOf(FloatObj o);

        /** Range charts re-read their cells when the sheet changed. */
        void refreshChart(FloatObj o);
    }

    private final Geo geo;
    private final Callback cb;
    private final float density;
    private final ChartPainter painter;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Sheet sheet;
    private FloatObj selected;
    private static final int NONE = 0, MOVE = 1, RESIZE = 2, SCROLL = 3;
    private int mode = NONE;
    private float lastX, lastY;
    private boolean pushed, moved;

    FloatLayer(Geo geo, Callback cb, float density) {
        this.geo = geo;
        this.cb = cb;
        this.density = density;
        this.painter = new ChartPainter(density);
    }

    void setSheet(Sheet s) {
        sheet = s;
        selected = null;
    }

    FloatObj selected() {
        return selected;
    }

    void clearSelection() {
        selected = null;
    }

    boolean any() {
        return sheet != null && !sheet.floats.isEmpty();
    }

    // ---------------- geometry ----------------

    private float u() {
        return geo.unit();
    }

    RectF rect(FloatObj o) {
        float l = geo.x(o.col) + o.offX * u(), t = geo.y(o.row) + o.offY * u();
        return new RectF(l, t, l + o.w * u(), t + o.h * u());
    }

    private float titleH() {
        return 28 * u();
    }

    private float rowH() {
        return 30 * u();
    }

    private FloatObj hit(float x, float y) {
        if (sheet == null) return null;
        for (int i = sheet.floats.size() - 1; i >= 0; i--) {
            FloatObj o = sheet.floats.get(i);
            if (rect(o).contains(x, y)) return o;
        }
        return null;
    }

    // ---------------- drawing ----------------

    void draw(Canvas c, int w, int h) {
        if (sheet == null) return;
        for (FloatObj o : sheet.floats) {
            RectF r = rect(o);
            if (r.right < 0 || r.left > w || r.bottom < 0 || r.top > h) continue;
            c.save();
            c.clipRect(r);
            c.translate(r.left, r.top);
            int pw = Math.round(r.width()), ph = Math.round(r.height());
            if (o.kind == FloatObj.CHART) {
                if (o.isRangeChart()) cb.refreshChart(o);
                painter.setScale(u());
                painter.setSpec(o);
                painter.draw(c, pw, ph);
            } else if (o.kind == FloatObj.SHAPE) {
                drawShape(c, o, pw, ph);
            } else if (o.kind == FloatObj.SLICER) {
                drawSlicer(c, o, pw, ph);
            } else {
                drawTimeline(c, o, pw, ph);
            }
            c.restore();
            if (o.kind != FloatObj.SHAPE || o == selected) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(o == selected ? 2 * density : density);
                p.setColor(o == selected ? 0xFF1A73E8 : 0xFF9AA0A6);
                if (o.kind == FloatObj.SHAPE) p.setPathEffect(new android.graphics.DashPathEffect(new float[]{6 * density, 4 * density}, 0));
                c.drawRect(r, p);
                p.setPathEffect(null);
            }
            if (o == selected) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(0xFF1A73E8);
                float hs = 8 * density;
                c.drawRect(r.right - hs, r.bottom - hs, r.right + hs, r.bottom + hs, p);
            }
        }
    }

    /** Rectangle, rounded rectangle, oval, triangle, line, arrow or text box with its text. */
    private void drawShape(Canvas c, FloatObj o, int pw, int ph) {
        float sw = Math.max(1, o.strokeW) * density;
        float pad = sw / 2f + 1;
        RectF b = new RectF(pad, pad, pw - pad, ph - pad);
        boolean line = o.shape == FloatObj.S_LINE || o.shape == FloatObj.S_ARROW;
        p.setPathEffect(null);
        if (line) {
            if (o.stroke == 0) return;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(sw);
            p.setColor(o.stroke);
            p.setStrokeCap(Paint.Cap.ROUND);
            float y = ph / 2f;
            c.drawLine(pad, y, pw - pad, y, p);
            if (o.shape == FloatObj.S_ARROW) {
                float a = Math.min(14 * density + sw, pw / 2f);
                android.graphics.Path h = new android.graphics.Path();
                h.moveTo(pw - pad, y);
                h.lineTo(pw - pad - a, y - a / 2f);
                h.lineTo(pw - pad - a, y + a / 2f);
                h.close();
                p.setStyle(Paint.Style.FILL);
                c.drawPath(h, p);
            }
            p.setStrokeCap(Paint.Cap.BUTT);
            return;
        }
        android.graphics.Path path = new android.graphics.Path();
        if (o.shape == FloatObj.S_ELLIPSE) path.addOval(b, android.graphics.Path.Direction.CW);
        else if (o.shape == FloatObj.S_ROUND) path.addRoundRect(b, 14 * density, 14 * density, android.graphics.Path.Direction.CW);
        else if (o.shape == FloatObj.S_TRIANGLE) {
            path.moveTo(b.centerX(), b.top);
            path.lineTo(b.right, b.bottom);
            path.lineTo(b.left, b.bottom);
            path.close();
        } else path.addRect(b, android.graphics.Path.Direction.CW);
        if (o.fill != 0) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(o.fill);
            c.drawPath(path, p);
        }
        if (o.stroke != 0) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(sw);
            p.setColor(o.stroke);
            c.drawPath(path, p);
        }
        if (o.text != null && !o.text.isEmpty()) {
            tp.setTextSize(o.textSize * u() * 0.9f);
            tp.setColor(o.textColor);
            tp.setFakeBoldText(o.textBold);
            android.text.TextPaint t = new android.text.TextPaint(tp);
            int tw = Math.max(1, Math.round(pw - 2 * (pad + 6 * density)));
            android.text.Layout.Alignment al = o.textAlign == 0 ? android.text.Layout.Alignment.ALIGN_NORMAL
                    : o.textAlign == 2 ? android.text.Layout.Alignment.ALIGN_OPPOSITE : android.text.Layout.Alignment.ALIGN_CENTER;
            android.text.StaticLayout sl = new android.text.StaticLayout(o.text, t, tw, al, 1f, 0f, false);
            c.save();
            c.translate(pad + 6 * density, Math.max(pad, (ph - sl.getHeight()) / 2f));
            sl.draw(c);
            c.restore();
        }
    }

    private void text(Canvas c, String s, float x, float baseline, float size, int color, boolean bold, float maxW) {
        tp.setTextSize(size);
        tp.setColor(color);
        tp.setFakeBoldText(bold);
        String t = s;
        if (maxW > 0 && tp.measureText(t) > maxW) {
            int n = t.length();
            while (n > 1 && tp.measureText(t, 0, n) + tp.measureText("\u2026") > maxW) n--;
            t = t.substring(0, n) + "\u2026";
        }
        c.drawText(t, x, baseline, tp);
    }

    private boolean hiddenItem(Pivot pv, FloatObj o, String label) {
        Pivot.Slicer s = pv == null ? null : pv.slicerFor(o.srcCol);
        return s != null && s.hidden.contains(label.toLowerCase(Locale.ROOT));
    }

    private void drawSlicer(Canvas c, FloatObj o, int w, int h) {
        Pivot pv = cb.pivotOf(o);
        Pivot.Slicer sl = pv == null ? null : pv.slicerFor(o.srcCol);
        boolean filtered = sl != null && !sl.hidden.isEmpty();
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFFFFFFF);
        c.drawRect(0, 0, w, h, p);
        p.setColor(0xFFF1F3F4);
        c.drawRect(0, 0, w, titleH(), p);
        text(c, o.name, 8 * u(), titleH() * 0.68f, 13 * u(), 0xFF202124, true, w - titleH() - 12 * u());
        text(c, "\u2715", w - titleH() * 0.7f, titleH() * 0.7f, 15 * u(), filtered ? 0xFFD93025 : 0xFFBDC1C6, true, 0);
        float top = titleH(), rh = rowH();
        c.save();
        c.clipRect(0, top, w, h);
        for (int i = 0; i < o.items.size(); i++) {
            float y = top + i * rh - o.scroll;
            if (y + rh < top || y > h) continue;
            String label = o.items.get(i);
            boolean off = hiddenItem(pv, o, label);
            p.setColor(off ? 0xFFF1F3F4 : 0xFFD2E3FC);
            c.drawRect(4 * u(), y + 2 * u(), w - 4 * u(), y + rh - 2 * u(), p);
            text(c, label, 12 * u(), y + rh * 0.65f, 13 * u(), off ? 0xFF9AA0A6 : 0xFF174EA6, false, w - 24 * u());
        }
        c.restore();
    }

    /** One selectable period of a timeline. */
    private static final class Seg {
        double from, to;
        String label, group;
    }

    private static final String[] MON = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};

    private List<Seg> segments(FloatObj o) {
        List<Seg> out = new ArrayList<>();
        if (Double.isNaN(o.tMin) || Double.isNaN(o.tMax)) return out;
        double span = o.tMax - o.tMin;
        int[] a = Pivot.ymd(o.tMin), b = Pivot.ymd(o.tMax);
        if (span <= 70) {
            for (double d = o.tMin; d <= o.tMax; d++) {
                Seg s = new Seg();
                s.from = s.to = d;
                int[] y = Pivot.ymd(d);
                s.label = String.valueOf(y[2]);
                s.group = MON[y[1] - 1] + " " + y[0];
                out.add(s);
            }
        } else if (span <= 365 * 6) {
            int y = a[0], m = a[1];
            while (y < b[0] || (y == b[0] && m <= b[1])) {
                Seg s = new Seg();
                s.from = Pivot.serial(y, m, 1);
                int ny = m == 12 ? y + 1 : y, nm = m == 12 ? 1 : m + 1;
                s.to = Pivot.serial(ny, nm, 1) - 1;
                s.label = MON[m - 1];
                s.group = String.valueOf(y);
                out.add(s);
                y = ny;
                m = nm;
            }
        } else {
            for (int y = a[0]; y <= b[0]; y++) {
                Seg s = new Seg();
                s.from = Pivot.serial(y, 1, 1);
                s.to = Pivot.serial(y, 12, 31);
                s.label = String.valueOf(y);
                s.group = "";
                out.add(s);
            }
        }
        return out;
    }

    private float segW() {
        return 54 * u();
    }

    private void drawTimeline(Canvas c, FloatObj o, int w, int h) {
        Pivot pv = cb.pivotOf(o);
        Pivot.Timeline tl = pv == null ? null : pv.timelineFor(o.srcCol);
        double from = tl == null ? Double.NaN : tl.from, to = tl == null ? Double.NaN : tl.to;
        boolean filtered = !Double.isNaN(from) || !Double.isNaN(to);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFFFFFFF);
        c.drawRect(0, 0, w, h, p);
        p.setColor(0xFFF1F3F4);
        c.drawRect(0, 0, w, titleH(), p);
        String cap = o.name + (filtered ? "   " + (Double.isNaN(from) ? "\u2026" : Pivot.dateText(from)) + " \u2192 " + (Double.isNaN(to) ? "\u2026" : Pivot.dateText(to)) : "   (all periods)");
        text(c, cap, 8 * u(), titleH() * 0.68f, 12 * u(), 0xFF202124, true, w - titleH() - 12 * u());
        text(c, "\u2715", w - titleH() * 0.7f, titleH() * 0.7f, 15 * u(), filtered ? 0xFFD93025 : 0xFFBDC1C6, true, 0);
        List<Seg> segs = segments(o);
        float top = titleH(), sw = segW();
        c.save();
        c.clipRect(0, top, w, h);
        String lastGroup = null;
        for (int i = 0; i < segs.size(); i++) {
            float x = i * sw - o.scroll;
            if (x + sw < 0 || x > w) continue;
            Seg s = segs.get(i);
            boolean on = !filtered || ((Double.isNaN(from) || s.to >= from) && (Double.isNaN(to) || s.from <= to));
            if (!s.group.isEmpty() && !s.group.equals(lastGroup)) {
                text(c, s.group, Math.max(x, 0) + 4 * u(), top + 14 * u(), 11 * u(), 0xFF5F6368, true, 0);
            }
            lastGroup = s.group;
            p.setColor(on && filtered ? 0xFF1A73E8 : 0xFFE8EAED);
            c.drawRect(x + 2 * u(), top + 22 * u(), x + sw - 2 * u(), h - 6 * u(), p);
            text(c, s.label, x + 8 * u(), top + 22 * u() + (h - 6 * u() - top - 22 * u()) * 0.62f, 13 * u(), on && filtered ? 0xFFFFFFFF : 0xFF202124, false, sw - 12 * u());
        }
        c.restore();
    }

    // ---------------- taps ----------------

    boolean tap(float x, float y) {
        FloatObj o = hit(x, y);
        if (o == null) {
            selected = null;
            return false;
        }
        RectF r = rect(o);
        float lx = x - r.left, ly = y - r.top;
        if (o.kind == FloatObj.SLICER || o.kind == FloatObj.TIMELINE) {
            if (ly < titleH()) {
                if (lx > r.width() - titleH()) cb.edit(o, A_CLEAR, 0, 0, 0);
                else selected = o;
                return true;
            }
            if (o != selected) {
                selected = o;
                return true;
            }
            if (o.kind == FloatObj.SLICER) {
                int idx = (int) Math.floor((ly - titleH() + o.scroll) / rowH());
                if (idx >= 0 && idx < o.items.size()) cb.edit(o, A_TOGGLE, idx, 0, 0);
            } else {
                List<Seg> segs = segments(o);
                int idx = (int) Math.floor((lx + o.scroll) / segW());
                if (idx >= 0 && idx < segs.size()) {
                    Seg s = segs.get(idx);
                    Pivot pv = cb.pivotOf(o);
                    Pivot.Timeline tl = pv == null ? null : pv.timelineFor(o.srcCol);
                    double from = tl == null ? Double.NaN : tl.from, to = tl == null ? Double.NaN : tl.to;
                    double nf = s.from, nt = s.to;
                    boolean filtered = !Double.isNaN(from) || !Double.isNaN(to);
                    if (filtered && !(s.from >= from && s.to <= to && (s.from > from || s.to < to))) {
                        boolean inside = (Double.isNaN(from) || s.to >= from) && (Double.isNaN(to) || s.from <= to);
                        if (!inside) {
                            nf = Double.isNaN(from) ? s.from : Math.min(from, s.from);
                            nt = Double.isNaN(to) ? s.to : Math.max(to, s.to);
                        } else if (from == s.from && to == s.to) {
                            nf = Double.NaN;
                            nt = Double.NaN;
                        }
                    }
                    cb.edit(o, A_RANGE, idx, nf, nt);
                }
            }
            return true;
        }
        selected = o;
        return true;
    }

    boolean longPress(float x, float y) {
        FloatObj o = hit(x, y);
        if (o == null) return false;
        selected = o;
        cb.menu(o);
        return true;
    }

    // ---------------- drags (move / resize / scroll the selected object) ----------------

    private float maxScroll(FloatObj o) {
        if (o.kind == FloatObj.SLICER) return Math.max(0, o.items.size() * rowH() - (o.h * u() - titleH()));
        if (o.kind == FloatObj.TIMELINE) return Math.max(0, segments(o).size() * segW() - o.w * u());
        return 0;
    }

    /** Returns true when the touch belongs to a float drag. */
    boolean touch(MotionEvent ev) {
        int a = ev.getActionMasked();
        float x = ev.getX(), y = ev.getY();
        if (a == MotionEvent.ACTION_DOWN) {
            mode = NONE;
            pushed = false;
            moved = false;
            if (selected == null || sheet == null || !sheet.floats.contains(selected)) return false;
            RectF r = rect(selected);
            float hs = 16 * density;
            if (x > r.right - hs && x < r.right + hs && y > r.bottom - hs && y < r.bottom + hs) mode = RESIZE;
            else if (r.contains(x, y)) {
                if (selected.kind == FloatObj.CHART || selected.kind == FloatObj.SHAPE || y - r.top < titleH()) mode = MOVE;
                else mode = SCROLL;
            }
            lastX = x;
            lastY = y;
            return mode != NONE;
        }
        if (mode == NONE) return false;
        if (a == MotionEvent.ACTION_MOVE) {
            float dx = x - lastX, dy = y - lastY;
            if (!moved && Math.hypot(dx, dy) < 6 * density) return true;
            moved = true;
            lastX = x;
            lastY = y;
            FloatObj o = selected;
            if (mode == SCROLL) {
                float d = o.kind == FloatObj.SLICER ? -dy : -dx;
                o.scroll = Math.max(0, Math.min(maxScroll(o), o.scroll + d));
                cb.changed(false);
                return true;
            }
            if (!pushed) {
                pushed = true;
                cb.before();
            }
            if (mode == MOVE) {
                RectF r = rect(o);
                moveTo(o, r.left + dx, r.top + dy);
            } else {
                boolean shp = o.kind == FloatObj.SHAPE;
                o.w = Math.max(shp ? 24 : o.kind == FloatObj.CHART ? 140 : 120, Math.round(o.w + dx / u()));
                o.h = Math.max(shp ? 12 : o.kind == FloatObj.CHART ? 100 : 60, Math.round(o.h + dy / u()));
            }
            cb.changed(true);
            return true;
        }
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            boolean was = moved;
            mode = NONE;
            if (!was && a == MotionEvent.ACTION_UP) {
                // no drag: a tap or a long press on the selected object (the gesture detector never saw this touch)
                if (ev.getEventTime() - ev.getDownTime() > 500) longPress(x, y);
                else tap(x, y);
                cb.changed(false);
            }
            return true;
        }
        return true;
    }

    private void moveTo(FloatObj o, float left, float top) {
        int c = geo.colAt(Math.max(left, 1));
        int r = geo.rowAt(Math.max(top, 1));
        if (c < 0) c = 0;
        if (r < 0) r = 0;
        o.col = c;
        o.row = r;
        o.offX = (left - geo.x(c)) / u();
        o.offY = (top - geo.y(r)) / u();
    }
}
