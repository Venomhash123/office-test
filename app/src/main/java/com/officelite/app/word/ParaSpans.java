package com.officelite.app.word;

import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.text.Layout;
import android.text.style.LeadingMarginSpan;
import android.text.style.LineBackgroundSpan;
import android.text.style.LineHeightSpan;

/** Paragraph-level formatting spans of the Word editor: indent, line spacing, shading and border. */
final class ParaSpans {
    private ParaSpans() {
    }

    static float dp() {
        return Resources.getSystem().getDisplayMetrics().density;
    }

    /** Pixels per document point: SCALE * density in the editor, 1 while a PDF is drawn. */
    static float unit = Float.NaN;
    /** Widest picture or table in pixels (or points while exporting). */
    static float maxWidth = Float.NaN;

    /** Editor zoom (pinch); pictures, indents and table columns follow it. */
    static float zoom = 1f;

    /** Tallest picture while pages are laid out or drawn; NaN in the editor. */
    static float maxHeight = Float.NaN;

    static float unit() {
        return Float.isNaN(unit) ? DocBridge.SCALE * dp() * zoom : unit;
    }

    /** Width of the editor's text area in pixels (set by the activity once the editor has been laid out). */
    static float editorWidth = 0;

    static float maxWidth() {
        if (!Float.isNaN(maxWidth)) return maxWidth;
        return editorWidth > 0 ? editorWidth : Resources.getSystem().getDisplayMetrics().widthPixels - 40 * dp();
    }

    /** Left indent in points (1 pt = SCALE dp, like font sizes). */
    static final class Indent implements LeadingMarginSpan {
        final int pt;
        /** First-line offset: positive indents the first line, negative hangs it. */
        final int firstPt;

        Indent(int pt) {
            this(pt, 0);
        }

        Indent(int pt, int firstPt) {
            this.pt = pt;
            this.firstPt = firstPt;
        }

        @Override
        public int getLeadingMargin(boolean first) {
            return Math.max(0, Math.round((pt + (first ? firstPt : 0)) * unit()));
        }

        @Override
        public void drawLeadingMargin(Canvas c, Paint p, int x, int dir, int top, int baseline, int bottom, CharSequence text, int start, int end, boolean first, Layout layout) {
            // margin only
        }
    }

    /** Line spacing as a percentage (100 = single). */
    static final class Spacing implements LineHeightSpan {
        final int pct;

        Spacing(int pct) {
            this.pct = pct;
        }

        @Override
        public void chooseHeight(CharSequence text, int start, int end, int spanstartv, int lineHeight, android.graphics.Paint.FontMetricsInt fm) {
            LineMetrics.begin(fm, start);
            int h = fm.descent - fm.ascent;
            int extra = Math.round(h * (pct / 100f - 1f));
            fm.descent += extra;
            fm.bottom += extra;
            LineMetrics.end(fm);
        }
    }

    /** Background shading and/or a box border drawn behind the paragraph's lines. */
    static final class Box implements LineBackgroundSpan {
        final int shade;
        final boolean border;

        Box(int shade, boolean border) {
            this.shade = shade;
            this.border = border;
        }

        @Override
        public void drawBackground(Canvas c, Paint p, int left, int right, int top, int baseline, int bottom, CharSequence text, int start, int end, int lnum) {
            int oldColor = p.getColor();
            Paint.Style oldStyle = p.getStyle();
            float oldW = p.getStrokeWidth();
            if (shade != 0) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(0xFF000000 | shade);
                c.drawRect(left, top, right, bottom, p);
            }
            if (border) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp());
                p.setColor(0xFF000000);
                c.drawRect(new Rect(left, top, right, bottom), p);
            }
            p.setColor(oldColor);
            p.setStyle(oldStyle);
            p.setStrokeWidth(oldW);
        }
    }

    /** Paragraph style name (Heading1, Title, ...), kept for the file. */
    static final class Named implements android.text.style.ParagraphStyle {
        final String id;

        Named(String id) {
            this.id = id;
        }
    }

    /** Underline kind other than single (double, dotted, dashed, wavy, thick); drawn by RichEditText. */
    static final class UlKind extends android.text.style.CharacterStyle {
        final int kind;

        UlKind(int kind) {
            this.kind = kind;
        }

        @Override
        public void updateDrawState(android.text.TextPaint tp) {
            // drawn in RichEditText.onDraw
        }
    }

    /** Marker for justified paragraphs (kept in the file; the editor draws them left-aligned). */
    static final class Justify implements android.text.style.ParagraphStyle {
    }

    /** One row of a table: cells are separated by tab characters and lined up by tab stops (the stops are added next to this span). */
    static final class Row implements LineBackgroundSpan {
        final int id;
        final int[] widths; // points

        Row(int id, int[] widths) {
            this.id = id;
            this.widths = widths;
        }

        static int[] defaults(int cols) {
            int w = Math.max(40, Math.min(100, 250 / Math.max(1, cols)));
            int[] r = new int[cols];
            java.util.Arrays.fill(r, w);
            return r;
        }

        /** Shrinks a table that is wider than the text area so that its right side is never cut off. */
        float fit() {
            float total = 0;
            for (int w : widths) total += w * unit();
            float avail = maxWidth() - 8 * dp();
            return total > avail && avail > 0 ? avail / total : 1f;
        }

        float stop(int col) {
            float x = 0;
            float f = fit();
            for (int i = 0; i < col && i < widths.length; i++) x += widths[i] * unit() * f;
            return x;
        }

        @Override
        public void drawBackground(Canvas c, Paint p, int left, int right, int top, int baseline, int bottom, CharSequence text, int start, int end, int lnum) {
            int oldColor = p.getColor();
            Paint.Style oldStyle = p.getStyle();
            float oldW = p.getStrokeWidth();
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, dp()));
            p.setColor(0xFF444444);
            float total = stop(widths.length);
            c.drawRect(left, top, left + total, bottom, p);
            for (int i = 1; i < widths.length; i++) c.drawLine(left + stop(i) - 3 * dp(), top, left + stop(i) - 3 * dp(), bottom, p);
            p.setColor(oldColor);
            p.setStyle(oldStyle);
            p.setStrokeWidth(oldW);
        }
    }

    /** A picture: the paragraph holds one object-replacement character. Size is kept in points and scaled when drawn. */
    static final class Img extends android.text.style.DynamicDrawableSpan {
        final byte[] data;
        final String ext;
        int wPt, hPt;
        /** 0 in line with text, 1 floats left, 2 floats right (shown in Print layout and PDF). */
        int floatSide;
        private android.graphics.Bitmap bmp;
        private android.graphics.drawable.Drawable drawable;

        /** Upper limit for the decoded size of each picture in the editor. */
        static volatile long maxPixels = 1_500_000L;

        Img(byte[] data, String ext, int wPt, int hPt) {
            this.data = data;
            this.ext = ext;
            this.wPt = wPt;
            this.hPt = hPt;
        }

        /** Decodes the picture now (call from a worker thread so the first draw does not stall). */
        void prepare() {
            getDrawable();
        }

        @Override
        public android.graphics.drawable.Drawable getDrawable() {
            if (drawable == null) {
                if (bmp == null) {
                    try {
                        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                        o.inJustDecodeBounds = true;
                        android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, o);
                        int sample = 1;
                        // large photos are shrunk while reading (about screen size is enough in the editor)
                        while (o.outWidth / sample > 1100 || (long) (o.outWidth / sample) * (o.outHeight / sample) > maxPixels) sample *= 2;
                        boolean opaque = ext != null && (ext.equalsIgnoreCase("jpg") || ext.equalsIgnoreCase("jpeg"));
                        o = new android.graphics.BitmapFactory.Options();
                        o.inSampleSize = sample;
                        if (opaque) o.inPreferredConfig = android.graphics.Bitmap.Config.RGB_565;
                        bmp = android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, o);
                    } catch (Throwable t) {
                        bmp = null;
                    }
                }
                if (bmp == null) {
                    bmp = android.graphics.Bitmap.createBitmap(40, 40, android.graphics.Bitmap.Config.ARGB_8888);
                    bmp.eraseColor(0xFFDDDDDD);
                }
                drawable = new android.graphics.drawable.BitmapDrawable(Resources.getSystem(), bmp);
            }
            return drawable;
        }

        float width() {
            float w = Math.min(wPt * unit(), maxWidth());
            // on a page, a tall picture is also kept inside the page height
            if (!Float.isNaN(maxHeight) && wPt > 0 && hPt > 0 && w * hPt / wPt > maxHeight) w = maxHeight * wPt / hPt;
            return w;
        }

        /** Keeps the picture's own proportions whatever the width ends up being. */
        float height() {
            return wPt > 0 ? width() * hPt / wPt : hPt * unit();
        }

        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            if (fm != null) {
                fm.ascent = -Math.round(height());
                fm.descent = 0;
                fm.top = fm.ascent;
                fm.bottom = 0;
            }
            return Math.round(width());
        }

        @Override
        public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint paint) {
            android.graphics.drawable.Drawable d = getDrawable();
            d.setBounds(0, 0, Math.round(width()), Math.round(height()));
            canvas.save();
            canvas.translate(x, y - height());
            d.draw(canvas);
            canvas.restore();
        }
    }

    /** A page break: paragraph text is a single form-feed character, drawn as a labelled line. */
    static final class PageBreak extends android.text.style.ReplacementSpan {
        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            return Math.round(Math.max(80 * dp(), maxWidth()));
        }

        @Override
        public void draw(Canvas c, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint paint) {
            Paint p = new Paint(paint);
            p.setColor(0xFF7A8CA5);
            p.setTextSize(paint.getTextSize() * 0.7f);
            String label = "Page break";
            float w = p.measureText(label);
            float total = Math.max(80 * dp(), maxWidth());
            float mid = (top + bottom) / 2f;
            p.setStrokeWidth(Math.max(1f, dp()));
            p.setPathEffect(new android.graphics.DashPathEffect(new float[]{8, 6}, 0));
            c.drawLine(x, mid, x + (total - w) / 2 - 8, mid, p);
            c.drawLine(x + (total + w) / 2 + 8, mid, x + total, mid, p);
            p.setPathEffect(null);
            c.drawText(label, x + (total - w) / 2, mid + p.getTextSize() * 0.35f, p);
        }
    }

    /** Hyperlink; shown in link colour with an underline. */
    static final class Link extends android.text.style.URLSpan {
        Link(String url) {
            super(url);
        }

        @Override
        public void onClick(android.view.View widget) {
            // opened from the "Open link" button
        }
    }

    /** Marks the extent of a bookmark; draws nothing. */
    static final class Mark extends android.text.style.CharacterStyle {
        final String name;

        Mark(String name) {
            this.name = name;
        }

        @Override
        public void updateDrawState(android.text.TextPaint tp) {
            // invisible marker
        }
    }

    /** Shading that shows where merge fields are (Mailings > Highlight fields); never saved. */
    static final class FieldHi extends android.text.style.CharacterStyle implements android.text.style.UpdateAppearance {
        @Override
        public void updateDrawState(android.text.TextPaint tp) {
            tp.bgColor = 0x559AA0A6;
        }
    }

    /** A footnote (kind 1) or endnote (kind 2) marker: the marker text is its number; text is the note. */
    static final class Foot extends android.text.style.CharacterStyle {
        final int kind;
        final String text;

        Foot(int kind, String text) {
            this.kind = kind;
            this.text = text == null ? "" : text;
        }

        @Override
        public void updateDrawState(android.text.TextPaint tp) {
            tp.setColor(0xFF1A56B0);
        }
    }

    /** Whether commented text is highlighted (Review > Show markup). */
    static boolean showComments = true;

    /** A tracked change: kind 1 inserted text (underlined), 2 deleted text (struck through). */
    static final class Rev extends android.text.style.CharacterStyle implements android.text.style.UpdateAppearance {
        final int kind;
        final String by;

        Rev(int kind, String by) {
            this.kind = kind;
            this.by = by == null ? "" : by;
        }

        @Override
        public void updateDrawState(android.text.TextPaint tp) {
            if (kind == 2) {
                tp.setColor(0xFFC62828);
                tp.setStrikeThruText(true);
            } else {
                tp.setColor(0xFF00695C);
                tp.setUnderlineText(true);
            }
        }
    }

    /** A review comment: the commented text gets a light amber background. */
    static final class Note extends android.text.style.CharacterStyle implements android.text.style.UpdateAppearance {
        final String text;

        Note(String text) {
            this.text = text;
        }

        @Override
        public void updateDrawState(android.text.TextPaint tp) {
            if (showComments) tp.bgColor = 0x66FFD54F;
        }
    }

    /** Right indent (kept in the file and used for PDF; the editor itself cannot draw a right margin). */
    static final class RightIndent implements android.text.style.ParagraphStyle {
        final int pt;

        RightIndent(int pt) {
            this.pt = pt;
        }
    }

    /** Space before the first line and after the last line of a paragraph (points; -1 = default). */
    static final class Gap implements LineHeightSpan {
        final int before, after;

        Gap(int before, int after) {
            this.before = before;
            this.after = after;
        }

        @Override
        public void chooseHeight(CharSequence text, int start, int end, int spanstartv, int lineHeight, android.graphics.Paint.FontMetricsInt fm) {
            LineMetrics.begin(fm, start);
            if (!(text instanceof android.text.Spanned)) return;
            android.text.Spanned sp = (android.text.Spanned) text;
            int ss = sp.getSpanStart(this), se = sp.getSpanEnd(this);
            if (before > 0 && start <= ss) {
                int b = Math.round(before * unit());
                fm.ascent -= b;
                fm.top -= b;
            }
            if (after > 0 && end >= se) {
                int a = Math.round(after * unit());
                fm.descent += a;
                fm.bottom += a;
            }
            LineMetrics.end(fm);
        }
    }
}
