package com.officelite.app.word;

import android.graphics.Typeface;
import android.text.Editable;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.AlignmentSpan;
import android.text.style.BackgroundColorSpan;
import android.text.style.CharacterStyle;
import android.text.style.ForegroundColorSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.SubscriptSpan;
import android.text.style.SuperscriptSpan;
import android.text.style.UnderlineSpan;

import com.officelite.app.core.DocModel;

/** Converts between the editor's styled text and the DocModel used for .docx files. */
public final class DocBridge {

    /** Editor dp per document point (so 11 pt body text is 15 dp). */
    public static final float SCALE = 1.4f;
    public static final int DEFAULT_PT = 11;

    /** Character spans grow when typing at their end, like in a normal word processor. */
    public static final int FLAGS = Spanned.SPAN_EXCLUSIVE_INCLUSIVE;

    private DocBridge() {
    }

    /** Told how many paragraphs are done while a document is converted. */
    public interface Progress {
        void at(int done, int total);
    }

    public static SpannableStringBuilder toSpannable(DocModel m) {
        return toSpannable(m, null);
    }

    public static SpannableStringBuilder toSpannable(DocModel m, Progress progress) {
        SpanList sb = new SpanList();
        int n = m.paras.size();
        int[] paraStart = new int[n];
        for (int i = 0; i < n; i++) {
            if (progress != null && i % 100 == 0) progress.at(i, n);
            paraStart[i] = sb.length();
            DocModel.Para src = m.paras.get(i);
            java.util.List<DocModel.Run> runList = src.runs;
            if (src.image != null && src.image.data != null) {
                int is = sb.length();
                sb.append('\uFFFC');
                ParaSpans.Img ispan = new ParaSpans.Img(src.image.data, src.image.ext, src.image.wPt, src.image.hPt);
                ispan.floatSide = src.image.floatSide;
                sb.setSpan(ispan, is, is + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                runList = java.util.Collections.emptyList();
            } else if (src.pageBreak) {
                int is = sb.length();
                sb.append('\f');
                sb.setSpan(new ParaSpans.PageBreak(), is, is + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                runList = java.util.Collections.emptyList();
            }
            int tocLen = src.tocTab ? src.text().length() : 0;
            for (DocModel.Run r : runList) {
                int s = sb.length();
                String rt = r.text.replace('\n', ' ');
                if (src.tocTab && rt.indexOf('\t') >= 0) {
                    // a right tab with dotted leader is shown as dots in the editor
                    StringBuilder dots = new StringBuilder(" ");
                    for (int k = 0, n2 = Math.max(3, 62 - tocLen - src.indentPt / 5); k < n2; k++) dots.append('.');
                    rt = rt.replace("\t", dots.append(' ').toString());
                }
                sb.append(rt);
                int e = sb.length();
                if (e <= s) continue;
                if (r.bold) sb.setSpan(new StyleSpan(Typeface.BOLD), s, e, FLAGS);
                if (r.italic) sb.setSpan(new StyleSpan(Typeface.ITALIC), s, e, FLAGS);
                if (r.underline && r.ulStyle == 0) sb.setSpan(new UnderlineSpan(), s, e, FLAGS);
                if (r.underline && r.ulStyle != 0) sb.setSpan(new ParaSpans.UlKind(r.ulStyle), s, e, FLAGS);
                if (r.strike) sb.setSpan(new StrikethroughSpan(), s, e, FLAGS);
                if (r.link != null && !r.link.isEmpty()) sb.setSpan(new ParaSpans.Link(r.link), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (r.bookmark != null) sb.setSpan(new ParaSpans.Mark(r.bookmark), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (r.comment != null) sb.setSpan(new ParaSpans.Note(r.comment), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (r.foot != null) sb.setSpan(new ParaSpans.Foot(r.footKind, r.foot), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (r.rev != 0) sb.setSpan(new ParaSpans.Rev(r.rev, r.revBy), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (r.script > 0) sb.setSpan(new SuperscriptSpan(), s, e, FLAGS);
                if (r.script < 0) sb.setSpan(new SubscriptSpan(), s, e, FLAGS);
                if (r.sizePt > 0 && r.sizePt != DEFAULT_PT) {
                    sb.setSpan(new AbsoluteSizeSpan(Math.round(r.sizePt * SCALE), true), s, e, FLAGS);
                }
                if (r.color != 0) {
                    sb.setSpan(new ForegroundColorSpan(0xFF000000 | r.color), s, e, FLAGS);
                }
                if (r.font != null && !r.font.isEmpty()) sb.setSpan(new DocFontSpan(r.font), s, e, FLAGS);
                if (r.highlight != 0) sb.setSpan(new BackgroundColorSpan(0xFF000000 | r.highlight), s, e, FLAGS);
            }
            if (i < n - 1) {
                sb.append('\n');
                if (src.markRev != 0) sb.setSpan(new ParaSpans.Rev(src.markRev, src.markBy), sb.length() - 1, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        // a table at the very end needs a plain paragraph below it; the newline goes in first so the last row's
        // paragraph spans end on a paragraph boundary
        boolean tableAtEnd = n > 0 && m.paras.get(n - 1).tableId > 0;
        if (tableAtEnd) sb.append('\n');
        int textEnd = sb.length();
        if (tableAtEnd) sb.append('\u200B');
        for (int i = 0; i < n; i++) {
            int align = m.paras.get(i).align;
            int ps = paraStart[i];
            int pe = i < n - 1 ? paraStart[i + 1] : textEnd;
            DocModel.Para dp = m.paras.get(i);
            if (pe > ps) {
                if (dp.style != null) sb.setSpan(new ParaSpans.Named(dp.style), ps, pe, Spanned.SPAN_PARAGRAPH);
                if (dp.indentPt > 0 || dp.firstPt != 0) sb.setSpan(new ParaSpans.Indent(Math.max(0, dp.indentPt), dp.firstPt), ps, pe, Spanned.SPAN_PARAGRAPH);
                if (dp.rightPt > 0) sb.setSpan(new ParaSpans.RightIndent(dp.rightPt), ps, pe, Spanned.SPAN_PARAGRAPH);
                if (dp.beforePt > 0 || dp.afterPt > 0) sb.setSpan(new ParaSpans.Gap(dp.beforePt, dp.afterPt), ps, pe, Spanned.SPAN_PARAGRAPH);
                if (dp.spacingPct > 0 && dp.spacingPct != 100) sb.setSpan(new ParaSpans.Spacing(dp.spacingPct), ps, pe, Spanned.SPAN_PARAGRAPH);
                if (dp.tableId > 0) {
                    int cols = 1;
                    for (int q = ps; q < pe; q++) if (sb.charAt(q) == '\t') cols++;
                    int[] w = new int[cols];
                    int[] def = ParaSpans.Row.defaults(cols);
                    for (int q = 0; q < cols; q++) w[q] = dp.colWidths != null && q < dp.colWidths.length && dp.colWidths[q] > 0 ? dp.colWidths[q] : def[q];
                    applyRow(sb, ps, pe, dp.tableId, w);
                }
                if (dp.shade != 0 || dp.border) sb.setSpan(new ParaSpans.Box(dp.shade, dp.border), ps, pe, Spanned.SPAN_PARAGRAPH);
            }
            if (align == DocModel.JUSTIFY && pe > ps) sb.setSpan(new ParaSpans.Justify(), ps, pe, Spanned.SPAN_PARAGRAPH);
            if (pe <= ps || align == DocModel.LEFT || align == DocModel.JUSTIFY) continue;
            Layout.Alignment a = align == DocModel.CENTER ? Layout.Alignment.ALIGN_CENTER : Layout.Alignment.ALIGN_OPPOSITE;
            sb.setSpan(new AlignmentSpan.Standard(a), ps, pe, Spanned.SPAN_PARAGRAPH);
        }
        return new SpannableStringBuilder(sb); // all spans are handed over in one go
    }

    /** Marks the paragraph [ps, pe) as a table row: border span plus one tab stop per column. */
    public static void applyRow(android.text.Spannable sb, int ps, int pe, int id, int[] widths) {
        ParaSpans.Row row = new ParaSpans.Row(id, widths);
        sb.setSpan(row, ps, pe, Spanned.SPAN_PARAGRAPH);
        for (int c = 1; c < widths.length; c++) {
            sb.setSpan(new android.text.style.TabStopSpan.Standard(Math.round(row.stop(c))), ps, pe, Spanned.SPAN_PARAGRAPH);
        }
    }

    /** Removes the table row marks (border and tab stops) from the paragraph at ps. */
    public static void clearRow(Editable e, int ps, int pe) {
        for (ParaSpans.Row r : e.getSpans(ps, Math.min(e.length(), ps + 1), ParaSpans.Row.class)) e.removeSpan(r);
        for (android.text.style.TabStopSpan t : e.getSpans(ps, Math.min(e.length(), ps + 1), android.text.style.TabStopSpan.class)) e.removeSpan(t);
    }

    public static DocModel fromEditable(Editable e) {
        String text = e.toString();
        int len = text.length();
        DocModel m = new DocModel();
        m.paras.clear();
        int ps = 0;
        while (true) {
            int nl = text.indexOf('\n', ps);
            int pe = nl < 0 ? len : nl;
            DocModel.Para p = new DocModel.Para();

            int spanLimit = Math.min(len, pe + (nl >= 0 ? 1 : 0));
            for (AlignmentSpan a : e.getSpans(ps, spanLimit, AlignmentSpan.class)) {
                int st = e.getSpanStart(a), en = e.getSpanEnd(a);
                if (st <= ps && en > ps) {
                    Layout.Alignment la = a.getAlignment();
                    if (la == Layout.Alignment.ALIGN_CENTER) p.align = DocModel.CENTER;
                    else if (la == Layout.Alignment.ALIGN_OPPOSITE) p.align = DocModel.RIGHT;
                    break;
                }
            }

            for (ParaSpans.Named a : e.getSpans(ps, spanLimit, ParaSpans.Named.class)) {
                if (e.getSpanStart(a) <= ps && e.getSpanEnd(a) > ps) {
                    p.style = a.id;
                    break;
                }
            }
            for (ParaSpans.Justify a : e.getSpans(ps, spanLimit, ParaSpans.Justify.class)) {
                if (e.getSpanStart(a) <= ps && e.getSpanEnd(a) > ps) {
                    p.align = DocModel.JUSTIFY;
                    break;
                }
            }
            for (ParaSpans.Indent a : e.getSpans(ps, spanLimit, ParaSpans.Indent.class)) {
                if (e.getSpanStart(a) <= ps && e.getSpanEnd(a) > ps) {
                    p.indentPt = a.pt;
                    p.firstPt = a.firstPt;
                    break;
                }
            }
            for (ParaSpans.RightIndent a : e.getSpans(ps, spanLimit, ParaSpans.RightIndent.class)) {
                if (e.getSpanStart(a) <= ps && e.getSpanEnd(a) > ps) {
                    p.rightPt = a.pt;
                    break;
                }
            }
            for (ParaSpans.Gap a : e.getSpans(ps, spanLimit, ParaSpans.Gap.class)) {
                if (e.getSpanStart(a) <= ps && e.getSpanEnd(a) > ps) {
                    p.beforePt = a.before;
                    p.afterPt = a.after;
                    break;
                }
            }
            for (ParaSpans.Spacing a : e.getSpans(ps, spanLimit, ParaSpans.Spacing.class)) {
                if (e.getSpanStart(a) <= ps && e.getSpanEnd(a) > ps) {
                    p.spacingPct = a.pct;
                    break;
                }
            }
            for (ParaSpans.Box a : e.getSpans(ps, spanLimit, ParaSpans.Box.class)) {
                if (e.getSpanStart(a) <= ps && e.getSpanEnd(a) > ps) {
                    p.shade = a.shade;
                    p.border = a.border;
                    break;
                }
            }

            String ptext = text.substring(ps, pe);
            boolean special = false;
            if (ptext.equals("\uFFFC")) {
                for (ParaSpans.Img im : e.getSpans(ps, pe, ParaSpans.Img.class)) {
                    p.image = new DocModel.Image();
                    p.image.data = im.data;
                    p.image.ext = im.ext;
                    p.image.wPt = im.wPt;
                    p.image.hPt = im.hPt;
                    p.image.floatSide = im.floatSide;
                    special = true;
                    break;
                }
            } else if (ptext.equals("\f")) {
                p.pageBreak = true;
                special = true;
            }
            for (ParaSpans.Row row : e.getSpans(ps, spanLimit, ParaSpans.Row.class)) {
                if (e.getSpanStart(row) <= ps && e.getSpanEnd(row) > ps) {
                    p.tableId = row.id;
                    p.colWidths = row.widths;
                    break;
                }
            }
            int i = special ? pe : ps;
            while (i < pe) {
                int next = e.nextSpanTransition(i, pe, CharacterStyle.class);
                if (next <= i) next = pe;
                String seg = text.substring(i, next).replace("\u200B", "");
                if (seg.isEmpty()) {
                    i = next;
                    continue;
                }
                DocModel.Run r = new DocModel.Run(seg);
                for (CharacterStyle cs : e.getSpans(i, next, CharacterStyle.class)) {
                    if ((e.getSpanFlags(cs) & Spanned.SPAN_COMPOSING) != 0) continue;
                    if (cs instanceof StyleSpan) {
                        int st = ((StyleSpan) cs).getStyle();
                        if ((st & Typeface.BOLD) != 0) r.bold = true;
                        if ((st & Typeface.ITALIC) != 0) r.italic = true;
                    } else if (cs instanceof UnderlineSpan) {
                        r.underline = true;
                    } else if (cs instanceof ParaSpans.Link) {
                        r.link = ((ParaSpans.Link) cs).getURL();
                    } else if (cs instanceof ParaSpans.Mark) {
                        r.bookmark = ((ParaSpans.Mark) cs).name;
                    } else if (cs instanceof ParaSpans.Note) {
                        r.comment = ((ParaSpans.Note) cs).text;
                    } else if (cs instanceof ParaSpans.Rev) {
                        r.rev = ((ParaSpans.Rev) cs).kind;
                        r.revBy = ((ParaSpans.Rev) cs).by;
                    } else if (cs instanceof ParaSpans.Foot) {
                        r.foot = ((ParaSpans.Foot) cs).text;
                        r.footKind = ((ParaSpans.Foot) cs).kind;
                    } else if (cs instanceof ParaSpans.UlKind) {
                        r.underline = true;
                        r.ulStyle = ((ParaSpans.UlKind) cs).kind;
                    } else if (cs instanceof StrikethroughSpan) {
                        r.strike = true;
                    } else if (cs instanceof SuperscriptSpan) {
                        r.script = 1;
                    } else if (cs instanceof SubscriptSpan) {
                        r.script = -1;
                    } else if (cs instanceof AbsoluteSizeSpan) {
                        r.sizePt = Math.round(((AbsoluteSizeSpan) cs).getSize() / SCALE);
                    } else if (cs instanceof ForegroundColorSpan) {
                        r.color = ((ForegroundColorSpan) cs).getForegroundColor() & 0xFFFFFF;
                    } else if (cs instanceof DocFontSpan) {
                        r.font = ((DocFontSpan) cs).name;
                    } else if (cs instanceof BackgroundColorSpan) {
                        r.highlight = ((BackgroundColorSpan) cs).getBackgroundColor() & 0xFFFFFF;
                    }
                }
                int last = p.runs.size() - 1;
                if (last >= 0 && p.runs.get(last).sameStyle(r)) {
                    p.runs.get(last).text += r.text;
                } else {
                    p.runs.add(r);
                }
                i = next;
            }
            if (p.style != null && (p.style.startsWith("TOC") || p.style.equals("TableofFigures")) && !p.runs.isEmpty()) {
                // "Title ..... 3" becomes "Title<TAB>3" with a right tab and dotted leader (as Word does)
                DocModel.Run lr = p.runs.get(p.runs.size() - 1);
                java.util.regex.Matcher mt = java.util.regex.Pattern.compile("\\s*\\.{3,}\\s*(\\d+)\\s*$").matcher(lr.text);
                if (mt.find()) {
                    lr.text = lr.text.substring(0, mt.start()) + "\t" + mt.group(1);
                    p.tocTab = true;
                }
            }
            if (nl >= 0) {
                for (ParaSpans.Rev a : e.getSpans(nl, nl + 1, ParaSpans.Rev.class)) {
                    if (e.getSpanStart(a) <= nl && e.getSpanEnd(a) > nl) {
                        p.markRev = a.kind;
                        p.markBy = a.by;
                    }
                }
            } else if (!p.runs.isEmpty()) {
                // a whole last paragraph that was added or removed takes its break with it
                int kind = p.runs.get(0).rev;
                for (DocModel.Run r : p.runs) if (r.rev != kind) kind = 0;
                if (kind != 0) {
                    p.markRev = kind;
                    p.markBy = p.runs.get(0).revBy;
                }
            }
            m.paras.add(p);
            if (nl < 0) break;
            ps = nl + 1;
        }
        return m;
    }
}
