package com.officelite.app.slides;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.LeadingMarginSpan;
import android.util.AttributeSet;
import android.view.View;

import com.officelite.app.core.Deck;

/** Draws one slide on a virtual 1280x720 canvas, scaled to fit the view. */
public class SlideView extends View {

    public static final float W = 1280f, H = 720f;

    private Deck.Slide slide;

    public SlideView(Context c) {
        super(c);
    }

    public SlideView(Context c, AttributeSet a) {
        super(c, a);
    }

    public SlideView(Context c, AttributeSet a, int s) {
        super(c, a, s);
    }

    public void setSlide(Deck.Slide s) {
        slide = s;
        invalidate();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec);
        if (MeasureSpec.getMode(hSpec) == MeasureSpec.EXACTLY) {
            setMeasuredDimension(w, MeasureSpec.getSize(hSpec));
        } else {
            setMeasuredDimension(w, Math.round(w * 9f / 16f));
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (slide == null) return;
        float vw = getWidth(), vh = getHeight();
        float w = vw, h = vw * 9f / 16f;
        if (h > vh) {
            h = vh;
            w = vh * 16f / 9f;
        }
        drawSlide(canvas, slide, (vw - w) / 2f, (vh - h) / 2f, w);
    }

    /** Draws the slide with its top-left corner at (left, top) and the given width (height = width * 9/16). */
    public static void drawSlide(Canvas canvas, Deck.Slide s, float left, float top, float width) {
        float scale = width / W;
        canvas.save();
        canvas.translate(left, top);
        canvas.scale(scale, scale);
        canvas.clipRect(0, 0, W, H);

        Paint bg = new Paint();
        bg.setColor(0xFF000000 | s.bgColor);
        canvas.drawRect(0, 0, W, H, bg);

        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        tp.setColor(0xFF000000 | s.titleColor);
        tp.setTypeface(Typeface.DEFAULT_BOLD);
        StaticLayout title = fit(s.title, tp, 1120, 56, 28, 170, null);
        canvas.save();
        canvas.translate(80, 60);
        title.draw(canvas);
        canvas.restore();

        TextPaint bp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        bp.setColor(0xFF000000 | s.bodyColor);
        StaticLayout body = fit(s.body, bp, 1120, 38, 16, 400, "bullets");
        canvas.save();
        canvas.translate(80, 250);
        body.draw(canvas);
        canvas.restore();

        canvas.restore();
    }

    private static StaticLayout fit(String text, TextPaint paint, int width, int startSize, int minSize,
                                    int maxHeight, String mode) {
        CharSequence cs = mode == null ? text : bulletize(text, startSize);
        StaticLayout l = null;
        for (int size = startSize; size >= minSize; size -= 2) {
            paint.setTextSize(size);
            if (mode != null) cs = bulletize(text, size);
            l = StaticLayout.Builder.obtain(cs, 0, cs.length(), paint, width)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .build();
            if (l.getHeight() <= maxHeight) break;
        }
        return l;
    }

    /** One bullet per line; leading tabs or pairs of spaces indent the bullet. */
    private static CharSequence bulletize(String text, int size) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            int level = 0, p = 0;
            while (p < line.length()) {
                if (line.charAt(p) == '\t') {
                    level++;
                    p++;
                } else if (line.startsWith("  ", p)) {
                    level++;
                    p += 2;
                } else {
                    break;
                }
            }
            String content = line.substring(p);
            if (content.isEmpty()) {
                if (i < lines.length - 1) sb.append('\n');
                continue;
            }
            int start = sb.length();
            sb.append(level == 0 ? "• " : "– ").append(content);
            int indent = Math.round(level * size * 1.1f);
            int hang = Math.round(size * 0.9f);
            sb.setSpan(new LeadingMarginSpan.Standard(indent, indent + hang), start, sb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (i < lines.length - 1) sb.append('\n');
        }
        return sb;
    }
}
