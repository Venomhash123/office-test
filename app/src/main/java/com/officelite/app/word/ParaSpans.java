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

    /** Left indent in points (1 pt = SCALE dp, like font sizes). */
    static final class Indent implements LeadingMarginSpan {
        final int pt;

        Indent(int pt) {
            this.pt = pt;
        }

        @Override
        public int getLeadingMargin(boolean first) {
            return Math.round(pt * DocBridge.SCALE * dp());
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
            int h = fm.descent - fm.ascent;
            int extra = Math.round(h * (pct / 100f - 1f));
            fm.descent += extra;
            fm.bottom += extra;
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
}
