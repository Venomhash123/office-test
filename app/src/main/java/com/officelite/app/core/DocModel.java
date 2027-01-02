package com.officelite.app.core;

import java.util.ArrayList;
import java.util.List;

/** Plain document model used by the Word module: paragraphs made of formatted runs. */
public class DocModel {

    public static final int LEFT = 0, CENTER = 1, RIGHT = 2, JUSTIFY = 3;

    /** A bibliography source (References > Manage Sources). */
    public static class Source {
        public String tag = "", type = "Book", author = "", title = "", year = "", publisher = "", url = "", pages = "";

        public Source copy() {
            Source s = new Source();
            s.tag = tag;
            s.type = type;
            s.author = author;
            s.title = title;
            s.year = year;
            s.publisher = publisher;
            s.url = url;
            s.pages = pages;
            return s;
        }
    }

    public final List<Source> sources = new ArrayList<>();
    /** Citation style: APA, MLA or Chicago. */
    public String citeStyle = "APA";

    /**
     * For formats without footnotes: replaces the note markers by plain numbers and adds a "Notes" list at the end.
     * Works on a copy; the document itself is not changed.
     */
    public DocModel withNotesAtEnd() {
        boolean any = false;
        for (Para p : paras) for (Run r : p.runs) if (r.foot != null) any = true;
        if (!any) return this;
        DocModel c = new DocModel();
        c.copyPageFrom(this);
        c.paras.clear();
        List<String> notes = new ArrayList<>();
        for (Para p : paras) {
            Para q = p;
            boolean has = false;
            for (Run r : p.runs) if (r.foot != null) has = true;
            if (has) {
                q = p.emptyCopy();
                for (Run r : p.runs) {
                    Run n = r.copyStyle();
                    n.text = r.text;
                    if (r.foot != null) {
                        notes.add(r.foot);
                        n.text = String.valueOf(notes.size());
                        n.foot = null;
                        n.script = 1;
                    }
                    q.runs.add(n);
                }
            }
            c.paras.add(q);
        }
        Para h = new Para();
        h.style = "Heading2";
        h.runs.add(new Run("Notes"));
        c.paras.add(h);
        for (int i = 0; i < notes.size(); i++) {
            Para n = new Para();
            n.runs.add(new Run((i + 1) + ". " + notes.get(i)));
            c.paras.add(n);
        }
        return c;
    }

    public static class Run {
        public String text = "";
        public boolean bold, italic, underline;
        /** Font size in points; 0 means the default size. */
        public int sizePt;
        /** RGB colour (alpha ignored); 0 means default colour. */
        public int color;
        /** Font family name as stored in the file (e.g. "Calibri"); null means the default font. */
        public String font;
        /** RGB highlight (background) colour; 0 means none. */
        public int highlight;
        public boolean strike;
        /** Hyperlink target (http, https, mailto, tel or #bookmark); null for none. */
        public String link;
        /** Bookmark name that covers this run (docx w:bookmarkStart); null for none. */
        public String bookmark;
        /** Review comment attached to this run; null for none. */
        public String comment;
        /** Underline kind when underline is set: 0 single, 1 double, 2 dotted, 3 dashed, 4 wavy, 5 thick. */
        public int ulStyle;
        /** 1 superscript, -1 subscript, 0 normal. */
        public int script;
        /** This run is a footnote / endnote marker and foot holds the note text (footKind 1 footnote, 2 endnote); null for none. */
        public String foot;
        public int footKind;
        /** Tracked change: 0 none, 1 inserted, 2 deleted; revBy is the author. */
        public int rev;
        public String revBy;

        public Run() {
        }

        public Run(String text) {
            this.text = text;
        }

        public boolean sameStyle(Run o) {
            return bold == o.bold && italic == o.italic && underline == o.underline
                    && java.util.Objects.equals(link, o.link) && java.util.Objects.equals(bookmark, o.bookmark) && java.util.Objects.equals(comment, o.comment) && ulStyle == o.ulStyle && strike == o.strike && script == o.script && foot == null && o.foot == null && rev == o.rev && java.util.Objects.equals(revBy, o.revBy)
                    && sizePt == o.sizePt && color == o.color && highlight == o.highlight
                    && (font == null ? o.font == null : font.equals(o.font));
        }

        public Run copyStyle() {
            Run r = new Run();
            r.bold = bold;
            r.italic = italic;
            r.underline = underline;
            r.sizePt = sizePt;
            r.color = color;
            r.font = font;
            r.highlight = highlight;
            r.strike = strike;
            r.ulStyle = ulStyle;
            r.link = link;
            r.bookmark = bookmark;
            r.comment = comment;
            r.foot = foot;
            r.footKind = footKind;
            r.script = script;
            r.rev = rev;
            r.revBy = revBy;
            return r;
        }
    }

    public static class Para {
        public int align = LEFT;
        /** Left indent in points. */
        public int indentPt;
        /** Right indent in points. */
        public int rightPt;
        /** First-line indent (positive) or hanging indent (negative), points. */
        public int firstPt;
        /** Space before/after in points; -1 means the document default. */
        public int beforePt = -1, afterPt = -1;
        /** Line spacing in percent (100 = single); 0 means default. */
        public int spacingPct;
        /** Paragraph shading RGB; 0 means none. */
        public int shade;
        public boolean border;
        /** Right-aligned tab stop with dotted leader at the right margin (table of contents lines: "Title<TAB>page"). */
        public boolean tocTab;
        /** Built-in style id such as Heading1, Title, Quote; null for Normal. */
        public String style;
        /** Rows of one table are consecutive paragraphs with the same id (> 0); cells are separated by tab characters. */
        public int tableId;
        /** Column widths in points of the table this row belongs to. */
        public int[] colWidths;
        /** A page break (the paragraph holds no text). */
        public boolean pageBreak;
        /** A picture paragraph (the paragraph holds no text). */
        public Image image;
        public final List<Run> runs = new ArrayList<>();
        /** Tracked change of the paragraph break that ends this paragraph: 0 none, 1 inserted, 2 deleted. */
        public int markRev;
        public String markBy;

        /** A copy with the same paragraph formatting and no text. */
        public Para emptyCopy() {
            Para q = new Para();
            q.align = align; q.indentPt = indentPt; q.rightPt = rightPt; q.firstPt = firstPt; q.beforePt = beforePt;
            q.afterPt = afterPt; q.spacingPct = spacingPct; q.shade = shade; q.border = border; q.tocTab = tocTab;
            q.style = style; q.tableId = tableId; q.colWidths = colWidths; q.pageBreak = pageBreak; q.image = image;
            q.markRev = markRev; q.markBy = markBy;
            return q;
        }

        public String text() {
            StringBuilder sb = new StringBuilder();
            for (Run r : runs) sb.append(r.text);
            return sb.toString();
        }
    }

    /** Picture data in its original file format (png, jpeg, gif). */
    public static class Image {
        public byte[] data;
        public String ext = "png";
        /** Size in points. */
        public int wPt, hPt;
        /** 0 in line with text, 1 floats left, 2 floats right (text wraps beside it). */
        public int floatSide;
    }

    public final List<Para> paras = new ArrayList<>();

    /** Page header and footer text (lines separated by \n); null for none. */
    public String header, footer;
    /** Page number: 0 none, 1 footer centre, 2 footer right, 3 header right, 4 footer left. */
    public int pageNumber;
    /** Page size in points (portrait A4 by default); landscape simply has width > height. */
    public int pageW = 595, pageH = 842;
    /** Page margins in points. */
    public int marginTop = 72, marginBottom = 72, marginLeft = 72, marginRight = 72;
    /** Text columns (1-4), line numbering and automatic hyphenation. */
    public int columns = 1;
    public boolean lineNumbers, hyphenate;
    /** Page colour as RGB (0 = none/white), diagonal text watermark (null = none). */
    public int pageColor;
    public String watermark;
    /** Page border: 0 none, 1 single, 2 double, 3 thick, 4 dashed, 5 dotted; colour as RGB. */
    public int pageBorder, borderColor;

    /** Which Word package type the document came from / is saved as: docx, docm, dotx or dotm. */
    public String variant = "docx";
    /** Macro project of a .docm/.dotm, kept byte for byte so saving does not destroy it (never run). */
    public byte[] vba;

    /** Proofing language: null (English US), en-US, en-GB, en-IN, hi-IN or "none" (do not check). */
    public String lang;
    /** Word keeps recording changes (settings.xml w:trackRevisions). */
    public boolean trackRevisions;
    /** Restrict editing: null (none), readOnly, comments or trackedChanges, with an optional password hash. */
    public String protectEdit, protectHash, protectSalt;
    public int protectSpin, protectSid;

    public DocModel() {
        paras.add(new Para());
    }

    /** Copies page setup, header/footer and sources (not the paragraphs). */
    public void copyPageFrom(DocModel o) {
        header = o.header; footer = o.footer; pageNumber = o.pageNumber;
        pageW = o.pageW; pageH = o.pageH; marginTop = o.marginTop; marginBottom = o.marginBottom;
        marginLeft = o.marginLeft; marginRight = o.marginRight; columns = o.columns;
        lineNumbers = o.lineNumbers; hyphenate = o.hyphenate; pageColor = o.pageColor; watermark = o.watermark;
        pageBorder = o.pageBorder; borderColor = o.borderColor; variant = o.variant; vba = o.vba;
        citeStyle = o.citeStyle;
        lang = o.lang; trackRevisions = o.trackRevisions; protectEdit = o.protectEdit; protectHash = o.protectHash;
        protectSalt = o.protectSalt; protectSpin = o.protectSpin; protectSid = o.protectSid;
        sources.clear();
        for (Source s : o.sources) sources.add(s.copy());
    }

    public String plainText() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < paras.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(paras.get(i).text());
        }
        return sb.toString();
    }
}
