package com.officelite.app.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Reads every worksheet of a .xlsx (Excel, Google Sheets, LibreOffice, ...):
 * values, shared/inline strings, formulas (including shared formulas), number
 * formats, bold/italic and fill colours. Formulas the engine cannot evaluate keep
 * the value stored in the file.
 */
public class XlsxReader {

    private static final long MAX_ENTRY_BYTES = 80L * 1024 * 1024;

    private static final class Xf {
        int numFmtId, fontId, fillId, borderId, hAlign, vAlign, indent, rotation, xfId;
        boolean wrap, unlocked, hiddenFormula;
    }

    private static final class FontInfo {
        boolean bold, italic, underline, strike;
        int size, color;
        String name = "";
    }

    /** Office theme colours (index order of the theme attribute). */
    private static final int[] THEME = {0xFFFFFF, 0x000000, 0xE7E6E6, 0x44546A, 0x4472C4, 0xED7D31, 0xA5A5A5,
            0xFFC000, 0x5B9BD5, 0x70AD47};
    private static final String[][] BUILTIN_CODES = {
            {"3", "#,##0"}, {"4", "#,##0.00"}, {"9", "0%"}, {"11", "0.00E+00"}, {"12", "# ?/?"}, {"13", "# ??/??"},
            {"15", "d-mmm-yy"}, {"16", "d-mmm"}, {"17", "mmm-yy"}, {"18", "h:mm AM/PM"}, {"19", "h:mm:ss AM/PM"},
            {"20", "h:mm"}, {"21", "h:mm:ss"}, {"22", "m/d/yyyy h:mm"}, {"37", "#,##0 ;(#,##0)"},
            {"38", "#,##0 ;[Red](#,##0)"}, {"39", "#,##0.00;(#,##0.00)"}, {"40", "#,##0.00;[Red](#,##0.00)"},
            {"45", "mm:ss"}, {"46", "[h]:mm:ss"}, {"47", "mm:ss.0"}, {"48", "##0.0E+0"}};

    private Map<Integer, String> numFmts = new HashMap<>();
    private List<FontInfo> fonts = new ArrayList<>();
    /** Per border: {topStyle, topColour, leftStyle, leftColour, bottomStyle, bottomColour, rightStyle, rightColour}. */
    private List<int[]> borders = new ArrayList<>();
    private List<Integer> fills = new ArrayList<>();
    private List<Xf> xfs = new ArrayList<>();
    private Map<Integer, String> styleNames = new HashMap<>();
    private List<Cell> dxfs = new ArrayList<>();

    /** Sheets whose XML is bigger than this are read in streaming mode (and the inactive ones lazily). */
    static final long BIG_SHEET_BYTES = Long.getLong("officelite.bigSheet", 512L * 1024);

    /** Reads a workbook from a stream: it is spooled to a temporary file so the zip can be read in pieces. */
    public Workbook read(InputStream in) throws IOException {
        return read(in, -1);
    }

    /** Same, with the stream length (when known) so the copy step can report progress. */
    public Workbook read(InputStream in, long totalBytes) throws IOException {
        return readOwned(spool(in, totalBytes));
    }

    /** Reads a spooled temp file (made by spool) and deletes it unless sheets are still loaded from it lazily. */
    public Workbook readOwned(File tmp) throws IOException {
        boolean ok = false;
        try {
            ownedFile = tmp;
            Workbook wb = read(tmp);
            ok = true;
            return wb;
        } finally {
            if (!ok || lazyPending == 0) tmp.delete();
        }
    }

    /** Copies the stream into a temp file (old temp files are cleaned up), reporting progress. */
    public File spool(InputStream in, long totalBytes) throws IOException {
        File dir = new File(System.getProperty("java.io.tmpdir", "."));
        long now = System.currentTimeMillis();
        File[] old = dir.listFiles();
        if (old != null) {
            for (File f : old) {
                if (f.getName().startsWith("officelite-") && f.getName().endsWith(".xlsx") && now - f.lastModified() > 24L * 3600 * 1000) f.delete();
            }
        }
        File tmp = File.createTempFile("officelite-", ".xlsx", dir);
        boolean ok = false;
        try {
            try (FileOutputStream o = new FileOutputStream(tmp)) {
                byte[] buf = new byte[65536];
                int n;
                long done = 0;
                while ((n = in.read(buf)) != -1) {
                    o.write(buf, 0, n);
                    done += n;
                    if (totalBytes > 0) report(20.0 * done / totalBytes, "Copying file");
                }
            }
            ok = true;
            return tmp;
        } finally {
            if (!ok) tmp.delete();
        }
    }

    private int lazyPending;

    /** Progress callback: percent 0..100 and a short stage text. Called from the reading thread. */
    public interface Progress {
        void update(int percent, String stage);
    }

    public volatile Progress progress;

    /** Reports progress from outside (format dispatcher). */
    public void progress(int pct, String stage) {
        report(pct, stage);
    }
    private double progBase, progSpan = 100;
    private String progStage = "";
    private int lastPct = -1;

    private void report(double pct, String stage) {
        Progress p = progress;
        if (p == null) return;
        if (stage != null) progStage = stage;
        int v = (int) Math.max(0, Math.min(100, pct));
        if (v == lastPct && stage == null) return;
        lastPct = v;
        p.update(v, progStage);
    }

    private final class Counting extends java.io.FilterInputStream {
        private final long total;
        private long n, next;

        Counting(InputStream in, long total) {
            super(in);
            this.total = total;
        }

        private void tick(int k) {
            if (k <= 0 || total <= 0) return;
            n += k;
            if (n >= next) {
                next = n + 200 * 1024;
                report(progBase + progSpan * Math.min(1.0, (double) n / total), null);
            }
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) tick(1);
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int k = super.read(b, off, len);
            tick(k);
            return k;
        }
    }

    /** Reads a workbook from a file: only the sheet in view is parsed at once, large sheets are streamed. */
    public Workbook read(File file) throws IOException {
        ZipFile zf;
        try {
            zf = new ZipFile(file);
        } catch (IOException e) {
            throw new IOException("Not a valid .xlsx file", e);
        }
        try {
            report(20, "Reading styles");
            return readZip(zf, file);
        } finally {
            zf.close();
        }
    }

    private byte[] entryBytes(ZipFile zf, String name) throws IOException {
        ZipEntry e = zf.getEntry(name);
        if (e == null) return null;
        try (InputStream in = zf.getInputStream(e)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            long total = 0;
            int n;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > MAX_ENTRY_BYTES) throw new IOException("File too large to open");
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        }
    }

    private Workbook readZip(ZipFile zf, File file) throws IOException {
        Map<String, byte[]> files = new HashMap<>();
        for (String n : new String[]{"xl/workbook.xml", "xl/styles.xml", "xl/_rels/workbook.xml.rels", "xl/officelite-pivots.xml", "xl/officelite-floats.xml"}) {
            byte[] b = entryBytes(zf, n);
            if (b != null) files.put(n, b);
        }
        ZipEntry vba = zf.getEntry("xl/vbaProject.bin");
        byte[] vbaBytes = vba != null && vba.getSize() < 32L * 1024 * 1024 ? entryBytes(zf, "xl/vbaProject.bin") : null;
        if (!files.containsKey("xl/workbook.xml")) {
            throw new IOException("Not a valid .xlsx file (xl/workbook.xml missing)");
        }
        parseStyles(files.get("xl/styles.xml"));
        report(24, "Reading text");
        List<String> shared = parseSharedStringsStream(zf);
        report(30, "Reading sheets");

        Map<String, String> rels = parseRels(files.get("xl/_rels/workbook.xml.rels"));
        Document wbDoc = parseXml(files.get("xl/workbook.xml"));
        NodeList sheetNodes = byTag(wbDoc, "sheet");

        needRecalc = false;
        boolean firstShown = false;
        Workbook wb = new Workbook(true);
        wb.needsRecalc = false;
        wb.savedResults = true;
        wb.vbaProject = vbaBytes;
        for (int i = 0; i < sheetNodes.getLength(); i++) {
            Element se = (Element) sheetNodes.item(i);
            String name = se.getAttribute("name");
            String rid = se.getAttribute("r:id");
            String target = rels.get(rid);
            if (target == null) target = "worksheets/sheet" + (i + 1) + ".xml";
            String path = target.startsWith("/") ? target.substring(1) : "xl/" + target;
            path = path.replace("xl/../", "");
            ZipEntry ze = zf.getEntry(path);
            if (ze == null) continue; // chartsheets etc.
            progBase = 30 + 62.0 * i / Math.max(1, sheetNodes.getLength());
            progSpan = 62.0 / Math.max(1, sheetNodes.getLength());
            report(progBase, "Sheet " + (i + 1) + " of " + sheetNodes.getLength() + ": " + name);
            String state0 = se.getAttribute("state");
            boolean hiddenSheet = "hidden".equals(state0) || "veryHidden".equals(state0);
            Sheet parsed;
            if (ze.getSize() >= BIG_SHEET_BYTES || ze.getSize() < 0 && ze.getCompressedSize() >= BIG_SHEET_BYTES / 4) {
                parsed = parseBigSheet(zf, file, path, name, shared, wb, !hiddenSheet && !firstShown);
                if (!hiddenSheet) firstShown = true;
            } else {
                byte[] sheetXml = entryBytes(zf, path);
                parsed = parseSheet(name, sheetXml, shared);
                readLinksAndScenarios(zf, path, parsed, sheetXml);
                if (!hiddenSheet) firstShown = true;
            }
            String state = se.getAttribute("state");
            parsed.hidden = "hidden".equals(state) || "veryHidden".equals(state);
            wb.sheets.add(parsed);
        }
        NodeList wbp = byTag(wbDoc, "workbookProtection");
        if (wbp.getLength() > 0) {
            Element pe = (Element) wbp.item(0);
            wb.lockStructure = isTrue(pe.getAttribute("lockStructure"));
            wb.structureHash = pe.getAttribute("workbookPassword").trim();
            if (!wb.lockStructure) wb.structureHash = "";
        }
        NodeList dn = byTag(wbDoc, "definedName");
        for (int i = 0; i < dn.getLength(); i++) {
            Element d = (Element) dn.item(i);
            String nm = d.getAttribute("name");
            if (nm.equals("_xlnm.Print_Titles") && d.hasAttribute("localSheetId")) {
                try {
                    int li = Integer.parseInt(d.getAttribute("localSheetId"));
                    if (li >= 0 && li < wb.sheets.size()) readTitles(wb.sheets.get(li).page, d.getTextContent());
                } catch (NumberFormatException ignore) {
                    // not usable
                }
                continue;
            }
            if (nm.equals("_xlnm.Print_Area") && d.hasAttribute("localSheetId")) {
                try {
                    int li = Integer.parseInt(d.getAttribute("localSheetId"));
                    String ref = d.getTextContent().trim();
                    int bang = ref.lastIndexOf('!');
                    String addr = (bang >= 0 ? ref.substring(bang + 1) : ref).replace("$", "");
                    int colon = addr.indexOf(':');
                    String first = colon < 0 ? addr : addr.substring(0, colon);
                    if (li >= 0 && li < wb.sheets.size() && !addr.contains(",")) {
                        int[] a = parseRef(first), b = parseRef(colon < 0 ? addr : addr.substring(colon + 1));
                        if (a != null && b != null) {
                            wb.sheets.get(li).page.printArea = new int[]{Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.max(a[0], b[0]), Math.max(a[1], b[1])};
                        }
                    }
                } catch (NumberFormatException ignore) {
                    // not a print area we can use
                }
                continue;
            }
            if (nm.isEmpty() || nm.startsWith("_xlnm.") || d.hasAttribute("localSheetId")) continue;
            String def = XlsxFormulas.fromFile(d.getTextContent());
            if (def != null && !def.isEmpty() && Workbook.validName(nm)) wb.names.put(nm, def.startsWith("=") ? def.substring(1) : def);
        }
        if (wb.sheets.isEmpty()) wb.sheets.add(new Sheet("Sheet1", Workbook.MAX_ROWS, Workbook.MAX_COLS));
        wb.firstVisible(); // a workbook must show at least one sheet
        Pivot.readAll(files.get("xl/officelite-pivots.xml"), wb);
        FloatObj.readAll(files.get("xl/officelite-floats.xml"), wb);
        wb.needsRecalc = needRecalc || wb.needsRecalc;
        report(95, "Finishing");
        return wb;
    }

    // ---------------- zip / xml helpers ----------------

    private Map<String, byte[]> unzip(InputStream in) throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        ZipInputStream zip = new ZipInputStream(in);
        ZipEntry entry;
        while ((entry = zip.getNextEntry()) != null) {
            if (entry.isDirectory()) continue;
            String name = entry.getName();
            if (!(name.startsWith("xl/") || name.equals("[Content_Types].xml"))) continue;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            long total = 0;
            while ((n = zip.read(buf)) != -1) {
                total += n;
                if (total > MAX_ENTRY_BYTES) throw new IOException("File too large to open");
                bos.write(buf, 0, n);
            }
            out.put(name, bos.toByteArray());
        }
        return out;
    }

    private static final class Found implements NodeList {
        final ArrayList<Node> items = new ArrayList<>();

        @Override
        public int getLength() {
            return items.size();
        }

        @Override
        public Node item(int i) {
            return items.get(i);
        }
    }

    /** Like getElementsByTagName but a plain list (the DOM's live node list is very slow to index on big files). */
    private static NodeList byTag(Node root, String tag) {
        Found out = new Found();
        java.util.ArrayDeque<Node> stack = new java.util.ArrayDeque<>();
        stack.push(root);
        while (!stack.isEmpty()) {
            Node n = stack.pop();
            // push children in reverse so document order is kept
            Node last = n.getLastChild();
            for (Node ch = last; ch != null; ch = ch.getPreviousSibling()) {
                if (ch.getNodeType() == Node.ELEMENT_NODE) stack.push(ch);
            }
            if (n != root && n.getNodeType() == Node.ELEMENT_NODE && tag.equals(n.getNodeName())) out.items.add(n);
        }
        return out;
    }

    private Document parseXml(byte[] xml) throws IOException {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(false);
            try {
                f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            } catch (Exception ignored) {
                // not supported by every parser (Android's); fine
            }
            DocumentBuilder b = f.newDocumentBuilder();
            return b.parse(new ByteArrayInputStream(xml));
        } catch (Exception e) {
            throw new IOException("Malformed XML in .xlsx: " + e.getMessage(), e);
        }
    }

    /** Hyperlinks and scenarios of a (not huge) sheet; anything unreadable is skipped. */
    private void readLinksAndScenarios(ZipFile zf, String path, Sheet sheet, byte[] xml) {
        try {
            String text = new String(xml, java.nio.charset.StandardCharsets.UTF_8);
            int h0 = text.indexOf("<hyperlinks"), s0 = text.indexOf("<scenarios");
            if (h0 < 0 && s0 < 0) return;
            if (h0 >= 0) {
                int h1 = text.indexOf("</hyperlinks>", h0);
                if (h1 > 0) {
                    Map<String, String> rels = new HashMap<>();
                    int slash = path.lastIndexOf('/');
                    String relPath = path.substring(0, slash + 1) + "_rels/" + path.substring(slash + 1) + ".rels";
                    if (zf.getEntry(relPath) != null) rels = parseRels(entryBytes(zf, relPath));
                    Document d = parseXml(("<x>" + text.substring(h0, h1 + 13) + "</x>").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    NodeList hl = byTag(d, "hyperlink");
                    for (int i = 0; i < hl.getLength() && i < 20000; i++) {
                        Element e = (Element) hl.item(i);
                        int[] a = parseRef(e.getAttribute("ref").split(":")[0]);
                        if (a == null) continue;
                        String tip = e.getAttribute("tooltip");
                        String loc = e.getAttribute("location");
                        String rid = e.getAttribute("r:id");
                        if (rid.isEmpty()) {
                            org.w3c.dom.NamedNodeMap at = e.getAttributes();
                            for (int k = 0; k < at.getLength(); k++) if (at.item(k).getNodeName().endsWith(":id")) rid = at.item(k).getNodeValue();
                        }
                        CellLink link = null;
                        if (!rid.isEmpty() && rels.get(rid) != null) {
                            link = new CellLink(rels.get(rid), false, tip);
                            if (!loc.isEmpty() && !link.target.contains("#")) link.target += "#" + loc;
                        } else if (!loc.isEmpty()) {
                            link = new CellLink(loc.replace("$", ""), true, tip);
                        }
                        if (link != null) sheet.links.put(Sheet.key(a[0], a[1]), link);
                    }
                }
            }
            if (s0 >= 0) {
                int s1 = text.indexOf("</scenarios>", s0);
                if (s1 > 0) {
                    Document d = parseXml(("<x>" + text.substring(s0, s1 + 12) + "</x>").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    NodeList sl = byTag(d, "scenario");
                    for (int i = 0; i < sl.getLength(); i++) {
                        Element e = (Element) sl.item(i);
                        Scenario sc = new Scenario();
                        sc.name = e.getAttribute("name");
                        sc.comment = e.getAttribute("comment");
                        NodeList ic = e.getElementsByTagName("inputCells");
                        for (int k = 0; k < ic.getLength(); k++) {
                            Element c = (Element) ic.item(k);
                            int[] a = parseRef(c.getAttribute("r"));
                            if (a == null) continue;
                            sc.cells.add(a);
                            sc.values.add(c.getAttribute("val"));
                        }
                        if (!sc.cells.isEmpty()) sheet.scenarios.add(sc);
                    }
                }
            }
        } catch (Exception ignored) {
            // links and scenarios are optional
        }
    }

    private Map<String, String> parseRels(byte[] xml) throws IOException {
        Map<String, String> m = new HashMap<>();
        if (xml == null) return m;
        NodeList l = byTag(parseXml(xml), "Relationship");
        for (int i = 0; i < l.getLength(); i++) {
            Element e = (Element) l.item(i);
            m.put(e.getAttribute("Id"), e.getAttribute("Target"));
        }
        return m;
    }

    /** Text of an <si> or <is>: direct <t> and rich-text <r><t>, skipping phonetic runs. */
    private String richText(Element el) {
        StringBuilder sb = new StringBuilder();
        for (Node n = el.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            String nm = n.getNodeName();
            if (nm.equals("t")) {
                sb.append(n.getTextContent());
            } else if (nm.equals("r")) {
                for (Node k = n.getFirstChild(); k != null; k = k.getNextSibling()) {
                    if (k.getNodeType() == Node.ELEMENT_NODE && k.getNodeName().equals("t")) {
                        sb.append(k.getTextContent());
                    }
                }
            }
        }
        return sb.toString();
    }

    private List<String> parseSharedStrings(byte[] xml) throws IOException {
        List<String> out = new ArrayList<>();
        if (xml == null) return out;
        NodeList si = byTag(parseXml(xml), "si");
        for (int i = 0; i < si.getLength(); i++) out.add(richText((Element) si.item(i)));
        return out;
    }

    // ---------------- streaming (large files) ----------------

    private File ownedFile;
    private final String[] strCache = new String[1 << 15];

    /** Returns an equal String seen before (numbers like "0", "100" repeat thousands of times in big sheets). */
    private String share(String s) {
        if (s == null || s.length() > 14) return s;
        int h = (s.hashCode() * 0x9E3779B1) >>> 17;
        String c = strCache[h];
        if (c != null && c.equals(s)) return c;
        strCache[h] = s;
        return s;
    }

    private static javax.xml.parsers.SAXParser newSax() throws IOException {
        try {
            javax.xml.parsers.SAXParserFactory f = javax.xml.parsers.SAXParserFactory.newInstance();
            f.setNamespaceAware(false);
            try {
                f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            } catch (Exception ignored) {
                // not supported by every parser
            }
            return f.newSAXParser();
        } catch (Exception e) {
            throw new IOException("XML parser unavailable: " + e.getMessage(), e);
        }
    }

    private static String local(String qName) {
        int i = qName.indexOf(':');
        return i < 0 ? qName : qName.substring(i + 1);
    }

    /** Shared strings, read without building a DOM (files can hold hundreds of thousands). */
    private List<String> parseSharedStringsStream(ZipFile zf) throws IOException {
        final List<String> out = new ArrayList<>();
        ZipEntry e = zf.getEntry("xl/sharedStrings.xml");
        if (e == null) return out;
        try (InputStream in = new java.io.BufferedInputStream(zf.getInputStream(e), 65536)) {
            newSax().parse(in, new org.xml.sax.helpers.DefaultHandler() {
                final StringBuilder sb = new StringBuilder();
                boolean inSi, inT;
                int phonetic;

                @Override
                public void startElement(String u, String l, String q, org.xml.sax.Attributes a) {
                    String n = local(q);
                    if (n.equals("si")) {
                        inSi = true;
                        sb.setLength(0);
                        phonetic = 0;
                    } else if (n.equals("rPh")) {
                        phonetic++;
                    } else if (n.equals("t") && inSi && phonetic == 0) {
                        inT = true;
                    }
                }

                @Override
                public void characters(char[] ch, int s, int len) {
                    if (inT) sb.append(ch, s, len);
                }

                @Override
                public void endElement(String u, String l, String q) {
                    String n = local(q);
                    if (n.equals("t")) inT = false;
                    else if (n.equals("rPh")) phonetic--;
                    else if (n.equals("si")) {
                        out.add(sb.toString());
                        inSi = false;
                    }
                }
            });
        } catch (org.xml.sax.SAXException ex) {
            throw new IOException("Malformed XML in .xlsx: " + ex.getMessage(), ex);
        }
        return out;
    }

    /** A worksheet cut into its small part (everything but the cells) and the highest row number seen. */
    static final class Split {
        byte[] meta;
        int lastRow;
        long dataBytes;
        boolean found;
    }

    /**
     * Streams a worksheet, copying everything outside &lt;sheetData&gt; and skipping the cells (which can be
     * hundreds of megabytes), so the rest can be parsed as a small DOM.
     */
    static Split split(InputStream in) throws IOException {
        final byte[] open = "<sheetData".getBytes("UTF-8"), close = "</sheetData>".getBytes("UTF-8"), row = "<row ".getBytes("UTF-8");
        byte[] meta = new byte[8192];
        int len = 0;
        Split sp = new Split();
        int state = 0; // 0 before sheetData, 1 searching the end of its start tag, 2 inside, 3 after
        int mo = 0, mc = 0, mr = 0; // match positions
        int rowNum = -1, rowDigits = 0; // reading r="N" of a <row
        int rowPhase = 0; // 0 none, 1 after "<row ", seeking r=" ; 2 reading digits
        int rowSeek = 0;
        boolean trackRows = true;
        byte prev = 0;
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) != -1) {
            for (int i = 0; i < n; i++) {
                byte b = buf[i];
                if (state == 0 || state == 3) {
                    if (len == meta.length) meta = java.util.Arrays.copyOf(meta, len * 2);
                    meta[len++] = b;
                    if (state == 0) {
                        if (b == open[mo]) {
                            mo++;
                        } else {
                            mo = b == open[0] ? 1 : 0;
                        }
                        if (mo == open.length) {
                            len -= open.length;
                            state = 1;
                            mo = 0;
                            sp.found = true;
                            // a <dimension> before the data gives the size, so the row numbers need not be tracked
                            trackRows = !containsDimension(meta, len);
                        }
                    }
                } else if (state == 1) {
                    if (b == '>') {
                        if (prev == '/') {
                            state = 3; // <sheetData/>
                        } else {
                            state = 2;
                        }
                        // keep the (now empty) element so the DOM still has one
                        byte[] e = "<sheetData/>".getBytes("UTF-8");
                        while (len + e.length > meta.length) meta = java.util.Arrays.copyOf(meta, meta.length * 2);
                        System.arraycopy(e, 0, meta, len, e.length);
                        len += e.length;
                    }
                } else { // inside sheetData
                    if (b == close[mc]) {
                        mc++;
                    } else {
                        mc = b == close[0] ? 1 : 0;
                    }
                    if (mc == close.length) {
                        state = 3;
                        mc = 0;
                        rowPhase = 0;
                        prev = b;
                        continue;
                    }
                    sp.dataBytes++;
                    // remember the last row number: <row ... r="N"
                    if (!trackRows) {
                        // nothing to do
                    } else if (rowPhase == 0) {
                        if (b == row[mr]) {
                            mr++;
                        } else {
                            mr = b == row[0] ? 1 : 0;
                        }
                        if (mr == row.length) {
                            mr = 0;
                            rowPhase = 1;
                            rowSeek = 0;
                            rowNum = 0;
                        }
                    } else if (rowPhase == 1) {
                        // looking for  r="  (after a space)
                        if (b == '>') {
                            rowPhase = 0;
                        } else if (rowSeek == 0) {
                            if (prev == ' ' && b == 'r') rowSeek = 1;
                        } else if (rowSeek == 1) {
                            rowSeek = b == '=' ? 2 : 0;
                        } else if (rowSeek == 2) {
                            if (b == '"') {
                                rowPhase = 2;
                                rowNum = 0;
                            } else {
                                rowSeek = 0;
                            }
                        }
                    } else if (rowPhase == 2) {
                        if (b >= '0' && b <= '9') {
                            rowNum = rowNum * 10 + (b - '0');
                        } else {
                            if (rowNum > sp.lastRow) sp.lastRow = rowNum;
                            rowPhase = 0;
                        }
                    }
                }
                prev = b;
            }
        }
        sp.meta = java.util.Arrays.copyOf(meta, len);
        return sp;
    }

    private static boolean containsDimension(byte[] b, int len) {
        byte[] p = "<dimension".getBytes();
        outer:
        for (int i = 0; i + p.length <= len; i++) {
            for (int j = 0; j < p.length; j++) if (b[i + j] != p[j]) continue outer;
            return true;
        }
        return false;
    }

    private Sheet parseBigSheet(ZipFile zf, final File file, final String path, String name, List<String> shared,
                                final Workbook wb, boolean loadNow) throws IOException {
        Split sp;
        try (InputStream in = zf.getInputStream(zf.getEntry(path))) {
            sp = split(in);
        }
        if (!sp.found) return parseSheet(name, entryBytes(zf, path), shared); // unusual prefix: plain DOM path
        Document doc = parseXml(sp.meta);
        int dimRow = 0, dimCol = 0;
        NodeList dim = byTag(doc, "dimension");
        if (dim.getLength() > 0) {
            String ref = ((Element) dim.item(0)).getAttribute("ref");
            int colon = ref.indexOf(':');
            int[] b = parseRef(colon < 0 ? ref : ref.substring(colon + 1));
            if (b != null) {
                dimRow = b[0];
                dimCol = b[1];
            }
        }
        final int rows = Math.max(Workbook.MAX_ROWS, Math.max(sp.lastRow, dimRow + 1));
        final int cols = Math.max(Workbook.MAX_COLS, dimCol + 1);
        final Sheet sheet = new Sheet(name == null || name.isEmpty() ? "Sheet" : name, rows, cols);
        finishMeta(doc, sheet, rows, cols);
        readLinksAndScenarios(zf, path, sheet, sp.meta);
        sheet.reserveCells((int) Math.min(8_000_000L, sp.dataBytes / 40));
        final List<String> sst = shared;
        final Runnable loader = () -> {
            progBase = 0;
            progSpan = 100;
            report(0, "Loading sheet " + sheet.name);
            try (ZipFile z = new ZipFile(file)) {
                lazyRead = true;
                try {
                    streamCells(z, path, sheet, sst, wb);
                } finally {
                    lazyRead = false;
                }
            } catch (IOException e) {
                throw new IllegalStateException("Could not read sheet " + sheet.name + ": " + e.getMessage(), e);
            }
            if (--lazyPending == 0 && ownedFile != null) ownedFile.delete();
        };
        if (loadNow) {
            streamCells(zf, path, sheet, sst, wb);
        } else {
            lazyPending++;
            sheet.setLazyCells(loader);
        }
        return sheet;
    }

    /** Reads <row> attributes and <c> cells of one worksheet into the sheet, one element at a time. */
    private void streamCells(ZipFile zf, String path, final Sheet sheet, final List<String> shared, final Workbook wb) throws IOException {
        final boolean savedNeed = needRecalc;
        needRecalc = false;
        final Set<Integer> collapsedRows = new HashSet<>();
        // for a sheet read after the file was opened: the formula cells that have to be calculated
        final List<Long> waiting = lazyRead ? new ArrayList<Long>() : null;
        final List<int[][]> arrays = new ArrayList<>();
        final Map<String, Shared> masters = new HashMap<>();
        final int rows = sheet.rowCount, cols = sheet.colCount;
        ZipEntry e = zf.getEntry(path);
        if (e == null) throw new IOException("Sheet part missing: " + path);
        final org.xml.sax.helpers.DefaultHandler handler = new org.xml.sax.helpers.DefaultHandler() {
                boolean inData, inC, inF, inV, inIs, inT;
                int phonetic;
                String ref, type, fType, fSi, fRef;
                int styleIdx;
                StringBuilder fText = new StringBuilder(), vText = new StringBuilder(), isText = new StringBuilder();
                boolean hasF, hasV;

                @Override
                public void startElement(String u, String l, String q, org.xml.sax.Attributes a) {
                    String n = local(q);
                    if (!inData) {
                        if (n.equals("sheetData")) inData = true;
                        return;
                    }
                    switch (n) {
                        case "row":
                            rowAttrs(a);
                            break;
                        case "c":
                            inC = true;
                            ref = a.getValue("r");
                            type = a.getValue("t");
                            if (type == null) type = "";
                            String s = a.getValue("s");
                            styleIdx = 0;
                            if (s != null) {
                                try {
                                    styleIdx = Integer.parseInt(s.trim());
                                } catch (NumberFormatException ignored) {
                                    styleIdx = 0;
                                }
                            }
                            fText.setLength(0);
                            vText.setLength(0);
                            isText.setLength(0);
                            hasF = hasV = false;
                            fType = fSi = fRef = "";
                            phonetic = 0;
                            break;
                        case "f":
                            if (inC) {
                                inF = true;
                                hasF = true;
                                fType = nz(a.getValue("t"));
                                fSi = nz(a.getValue("si"));
                                fRef = nz(a.getValue("ref"));
                            }
                            break;
                        case "v":
                            if (inC) {
                                inV = true;
                                hasV = true;
                            }
                            break;
                        case "is":
                            inIs = true;
                            break;
                        case "rPh":
                            phonetic++;
                            break;
                        case "t":
                            if (inIs && phonetic == 0) inT = true;
                            break;
                        default:
                            break;
                    }
                }

                @Override
                public void characters(char[] ch, int s, int len) {
                    if (inV) vText.append(ch, s, len);
                    else if (inF) fText.append(ch, s, len);
                    else if (inT) isText.append(ch, s, len);
                }

                @Override
                public void endElement(String u, String l, String q) {
                    String n = local(q);
                    switch (n) {
                        case "f":
                            inF = false;
                            break;
                        case "v":
                            inV = false;
                            break;
                        case "t":
                            inT = false;
                            break;
                        case "is":
                            inIs = false;
                            break;
                        case "rPh":
                            phonetic--;
                            break;
                        case "c":
                            inC = false;
                            cell();
                            break;
                        case "sheetData":
                            inData = false;
                            break;
                        default:
                            break;
                    }
                }

                private String nz(String s) {
                    return s == null ? "" : s;
                }

                private void rowAttrs(org.xml.sax.Attributes a) {
                    String rs = a.getValue("r");
                    if (rs == null) return;
                    int r;
                    try {
                        r = Integer.parseInt(rs.trim()) - 1;
                    } catch (NumberFormatException ex) {
                        return;
                    }
                    if (r < 0 || r >= rows) return;
                    if (isTrue(nz(a.getValue("customFormat"))) && a.getValue("s") != null) {
                        Cell tpl = new Cell();
                        try {
                            applyStyle(tpl, Integer.parseInt(a.getValue("s").trim()));
                        } catch (NumberFormatException ignored) {
                            // no style
                        }
                        if (tpl.hasStyle()) sheet.rowStyles.put(r, tpl);
                    }
                    String ol = a.getValue("outlineLevel");
                    boolean coll = isTrue(nz(a.getValue("collapsed")));
                    if (ol != null || coll) {
                        int lvl = 0;
                        try {
                            lvl = ol == null ? 0 : (int) Math.round(Double.parseDouble(ol));
                        } catch (NumberFormatException ignored) {
                            lvl = 0;
                        }
                        if (lvl > 0) sheet.rowLevel.put(r, Math.min(Outline.MAX_LEVEL, lvl));
                        if (coll) collapsedRows.add(r);
                    }
                    if (isTrue(nz(a.getValue("hidden")))) sheet.hiddenRows.add(r);
                    String ht = a.getValue("ht");
                    if ("1".equals(a.getValue("customHeight")) && ht != null && !ht.isEmpty()) {
                        try {
                            sheet.rowHeights.put(r, (float) Math.max(12, Math.min(400, Double.parseDouble(ht) * 2.5)));
                        } catch (NumberFormatException ignored) {
                            // skip
                        }
                    }
                }

                private void cell() {
                    int[] rc = parseRef(ref == null ? "" : ref);
                    if (rc == null || rc[0] >= rows || rc[1] >= cols) return;
                    Cell cell = new Cell();
                    applyStyle(cell, styleIdx);
                    String v = hasV ? vText.toString() : null;
                    if (hasF) {
                        String text = fText.toString();
                        text = XlsxFormulas.fromFile(text);
                        if ("shared".equals(fType) && !fSi.isEmpty()) {
                            if (text != null && !text.isEmpty()) {
                                Shared m = new Shared();
                                m.formula = text;
                                m.row = rc[0];
                                m.col = rc[1];
                                masters.put(fSi, m);
                            } else if (masters.containsKey(fSi)) {
                                Shared m = masters.get(fSi);
                                text = FormulaShifter.shift(m.formula, rc[0] - m.row, rc[1] - m.col);
                            }
                        }
                        if ("array".equals(fType) && !fRef.isEmpty() && text != null && !text.isEmpty()) {
                            int[][] ar = parseRange(fRef);
                            if (ar != null && (ar[0][0] != ar[1][0] || ar[0][1] != ar[1][1])) arrays.add(ar);
                        }
                        if (text != null && !text.isEmpty()) {
                            cell.rawContent = "=" + text;
                            if (cell.format == CellFormat.TEXT) cell.format = CellFormat.GENERAL;
                            if (v != null) cell.importedCache = "b".equals(type) ? (v.trim().equals("1") ? "TRUE" : "FALSE") : share(v);
                            if (!applyCache(cell, type, v) || volatileFormula(text)) {
                                needRecalc = true;
                                if (waiting != null) waiting.add(Sheet.key(rc[0], rc[1]));
                            }
                            if (cell.importedCache != null && cell.importedCache.equals(cell.computedText)) cell.computedText = cell.importedCache;
                            sheet.set(rc[0], rc[1], cell);
                            return;
                        }
                    }
                    if (!arrays.isEmpty() && insideArray(rc[0], rc[1])) return;
                    switch (type) {
                        case "s": {
                            int idx;
                            try {
                                idx = Integer.parseInt(v == null ? "-1" : v.trim());
                            } catch (NumberFormatException ex) {
                                idx = -1;
                            }
                            cell.rawContent = idx >= 0 && idx < shared.size() ? shared.get(idx) : "";
                            textGuard(cell);
                            break;
                        }
                        case "inlineStr":
                            cell.rawContent = isText.toString();
                            textGuard(cell);
                            break;
                        case "str":
                            cell.rawContent = v == null ? "" : v;
                            textGuard(cell);
                            break;
                        case "b":
                            cell.rawContent = v != null && v.trim().equals("1") ? "TRUE" : "FALSE";
                            break;
                        case "e":
                            cell.rawContent = v == null ? "" : v;
                            if (!cell.rawContent.isEmpty()) cell.format = CellFormat.TEXT;
                            break;
                        default:
                            cell.rawContent = v == null ? "" : share(v.trim());
                    }
                    if (!cell.isFormula()) FormulaEngine.setConstant(cell);
                    sheet.set(rc[0], rc[1], cell);
                }

                private boolean insideArray(int r, int c) {
                    for (int[][] ar : arrays) {
                        if (r >= ar[0][0] && r <= ar[1][0] && c >= ar[0][1] && c <= ar[1][1] && !(r == ar[0][0] && c == ar[0][1])) return true;
                    }
                    return false;
                }
        };
        try {
            try (InputStream in = new Counting(zf.getInputStream(e), e.getSize())) {
                new FastXml(in).parse(handler);
            }
        } catch (FastXml.Unsupported u) {
            try (InputStream in = new java.io.BufferedInputStream(new Counting(zf.getInputStream(e), e.getSize()), 65536)) {
                newSax().parse(in, handler);
            } catch (org.xml.sax.SAXException ex) {
                throw new IOException("Malformed XML in .xlsx: " + ex.getMessage(), ex);
            }
        } catch (org.xml.sax.SAXException ex) {
            throw new IOException("Malformed XML in .xlsx: " + ex.getMessage(), ex);
        }
        Outline.markCollapsed(sheet, true, collapsedRows);
        if (!arrays.isEmpty() || needRecalc && waiting == null) wb.needsRecalc = true;
        else if (waiting != null) sheet.pending.addAll(waiting);
        needRecalc = savedNeed || needRecalc;
    }

    // ---------------- styles ----------------

    private void parseStyles(byte[] xml) throws IOException {
        numFmts.clear();
        styleNames.clear();
        dxfs.clear();
        fonts.clear();
        borders.clear();
        fills.clear();
        xfs.clear();
        if (xml == null) return;
        Document d = parseXml(xml);

        NodeList nf = byTag(d, "numFmt");
        for (int i = 0; i < nf.getLength(); i++) {
            Element e = (Element) nf.item(i);
            try {
                numFmts.put(Integer.parseInt(e.getAttribute("numFmtId")), e.getAttribute("formatCode"));
            } catch (NumberFormatException ignored) {
                // skip malformed entry
            }
        }
        Element fontsEl = firstElement(d, "fonts");
        if (fontsEl != null) {
            for (Element f : childElements(fontsEl, "font")) {
                FontInfo fi = new FontInfo();
                fi.bold = flag(f, "b");
                fi.italic = flag(f, "i");
                fi.underline = flag(f, "u");
                fi.strike = flag(f, "strike");
                Element sz = firstChild(f, "sz");
                if (sz != null) {
                    try {
                        fi.size = (int) Math.round(Double.parseDouble(sz.getAttribute("val")));
                    } catch (NumberFormatException ignored) {
                        fi.size = 0;
                    }
                    if (fi.size == 11) fi.size = 0;
                }
                fi.color = colorOf(firstChild(f, "color"), false);
                Element nm = firstChild(f, "name");
                if (nm != null) {
                    String n = nm.getAttribute("val");
                    fi.name = "Calibri".equals(n) ? "" : n;
                }
                fonts.add(fi);
            }
        }
        Element fillsEl = firstElement(d, "fills");
        if (fillsEl != null) {
            for (Element f : childElements(fillsEl, "fill")) {
                int color = 0;
                Element pf = firstChild(f, "patternFill");
                if (pf != null && "solid".equals(pf.getAttribute("patternType"))) {
                    color = colorOf(firstChild(pf, "fgColor"), true);
                }
                fills.add(color);
            }
        }
        Element bordersEl = firstElement(d, "borders");
        if (bordersEl != null) {
            for (Element b : childElements(bordersEl, "border")) {
                int[] bd = new int[8];
                String[] sides = {"top", "left", "bottom", "right"};
                for (int i = 0; i < 4; i++) {
                    Element se = firstChild(b, sides[i]);
                    if (se == null) continue;
                    bd[i * 2] = borderStyleCode(se.getAttribute("style"));
                    bd[i * 2 + 1] = colorOf(firstChild(se, "color"), false);
                }
                borders.add(bd);
            }
        }
        Element dxfsEl = firstElement(d, "dxfs");
        if (dxfsEl != null) {
            for (Element dx : childElements(dxfsEl, "dxf")) dxfs.add(parseDxf(dx));
        }
        Element stylesEl = firstElement(d, "cellStyles");
        if (stylesEl != null) {
            for (Element cs : childElements(stylesEl, "cellStyle")) {
                String nm = cs.getAttribute("name");
                if (!nm.isEmpty() && !nm.equals("Normal")) styleNames.put(intAttr(cs, "xfId"), nm);
            }
        }
        Element xfsEl = firstElement(d, "cellXfs");
        if (xfsEl != null) {
            for (Element x : childElements(xfsEl, "xf")) {
                Xf xf = new Xf();
                xf.numFmtId = intAttr(x, "numFmtId");
                xf.fontId = intAttr(x, "fontId");
                xf.fillId = intAttr(x, "fillId");
                xf.borderId = intAttr(x, "borderId");
                xf.xfId = intAttr(x, "xfId");
                Element al = firstChild(x, "alignment");
                if (al != null) {
                    String h = al.getAttribute("horizontal");
                    xf.hAlign = h.equals("left") ? 1 : h.equals("center") || h.equals("centerContinuous") ? 2
                            : h.equals("right") ? 3 : h.equals("justify") || h.equals("distributed") ? 4 : 0;
                    String v = al.getAttribute("vertical");
                    xf.vAlign = v.equals("top") ? 1 : v.equals("center") ? 2 : v.equals("bottom") ? 3 : 0;
                    xf.wrap = flagAttr(al, "wrapText");
                    xf.indent = Math.max(0, Math.min(15, intAttr(al, "indent")));
                    xf.rotation = intAttr(al, "textRotation");
                }
                Element pr = firstChild(x, "protection");
                if (pr != null) {
                    String lk = pr.getAttribute("locked");
                    xf.unlocked = lk.equals("0") || lk.equalsIgnoreCase("false");
                    xf.hiddenFormula = flagAttr(pr, "hidden");
                }
                xfs.add(xf);
            }
        }
    }

    private boolean flag(Element font, String tag) {
        Element e = firstChild(font, tag);
        if (e == null) return false;
        String v = e.getAttribute("val");
        return !(v.equals("0") || v.equals("false"));
    }

    private boolean flagAttr(Element e, String a) {
        String v = e.getAttribute(a);
        return v.equals("1") || v.equals("true");
    }

    private static int borderStyleCode(String s) {
        switch (s) {
            case "thin": return 1;
            case "medium": return 2;
            case "thick": return 3;
            case "dashed": case "mediumDashed": case "dashDot": case "mediumDashDot": case "dashDotDot":
            case "mediumDashDotDot": case "slantDashDot":
                return 4;
            case "dotted": case "hair": return 5;
            case "double": return 6;
            default: return 0;
        }
    }

    /** ARGB of a <color>/<fgColor> element (rgb, theme + tint); 0 = automatic. opaque keeps black. */
    private int colorOf(Element col, boolean opaque) {
        if (col == null) return 0;
        int rgb = -1;
        if (col.hasAttribute("rgb")) {
            try {
                rgb = (int) Long.parseLong(col.getAttribute("rgb"), 16) & 0xFFFFFF;
            } catch (NumberFormatException ignored) {
                return 0;
            }
        } else if (col.hasAttribute("theme")) {
            int t = intAttr(col, "theme");
            if (t < 0 || t >= THEME.length) return 0;
            rgb = THEME[t];
            if (col.hasAttribute("tint")) {
                try {
                    double tint = Double.parseDouble(col.getAttribute("tint"));
                    int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
                    r = tintChannel(r, tint);
                    g = tintChannel(g, tint);
                    b = tintChannel(b, tint);
                    rgb = (r << 16) | (g << 8) | b;
                } catch (NumberFormatException ignored) {
                    // keep untinted colour
                }
            }
        }
        if (rgb < 0) return 0;
        if (!opaque && rgb == 0) return 0;
        return rgb | 0xFF000000;
    }

    private static int tintChannel(int c, double tint) {
        double v = tint < 0 ? c * (1 + tint) : c * (1 - tint) + 255 * tint;
        return (int) Math.max(0, Math.min(255, Math.round(v)));
    }

    private int intAttr(Element e, String a) {
        try {
            return Integer.parseInt(e.getAttribute(a));
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private Element firstElement(Document d, String tag) {
        NodeList l = byTag(d, tag);
        return l.getLength() == 0 ? null : (Element) l.item(0);
    }

    private Element firstChild(Element parent, String tag) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() == Node.ELEMENT_NODE && n.getNodeName().equals(tag)) return (Element) n;
        }
        return null;
    }

    private List<Element> childElements(Element parent, String tag) {
        List<Element> out = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() == Node.ELEMENT_NODE && n.getNodeName().equals(tag)) out.add((Element) n);
        }
        return out;
    }

    private static final Pattern STRIP = Pattern.compile("\"[^\"]*\"|\\[[^\\]]*\\]|\\\\.");

    /** Sets format (and custom code) of the cell from an Excel numFmtId. */
    private void applyNumFmt(Cell cell, int id) {
        cell.numFmt("");
        switch (id) {
            case 0: cell.format = CellFormat.GENERAL; return;
            case 1: cell.format = CellFormat.INTEGER; return;
            case 2: cell.format = CellFormat.NUMBER; return;
            case 10: cell.format = CellFormat.PERCENTAGE; return;
            case 5: case 6: case 7: case 8: case 41: case 42: case 43: case 44:
                cell.format = CellFormat.CURRENCY;
                return;
            case 14: cell.format = CellFormat.DATE; return;
            case 49: cell.format = CellFormat.TEXT; return;
            default:
        }
        String code = numFmts.get(id);
        if (code == null) {
            for (String[] b : BUILTIN_CODES) {
                if (Integer.parseInt(b[0]) == id) code = b[1];
            }
        }
        if (code == null) {
            cell.format = CellFormat.GENERAL;
            return;
        }
        String trimmed = code.trim();
        if (trimmed.equalsIgnoreCase("general")) {
            cell.format = CellFormat.GENERAL;
        } else if (trimmed.equals("@")) {
            cell.format = CellFormat.TEXT;
        } else if (id == 164 && trimmed.equals("\"\u20B9\" #,##0.00")) {
            cell.format = CellFormat.CURRENCY;
        } else if (id == 165 && trimmed.equals("yyyy\\-mm\\-dd")) {
            cell.format = CellFormat.DATE;
        } else if (id == 21 || trimmed.equals("hh:mm:ss")) {
            cell.format = CellFormat.TIME;
        } else {
            cell.format = CellFormat.CUSTOM;
            cell.numFmt(code);
        }
    }

    private void applyStyle(Cell cell, int styleIdx) {
        if (styleIdx < 0 || styleIdx >= xfs.size()) return;
        Xf xf = xfs.get(styleIdx);
        applyNumFmt(cell, xf.numFmtId);
        if (xf.fontId >= 0 && xf.fontId < fonts.size()) {
            FontInfo fi = fonts.get(xf.fontId);
            cell.bold(fi.bold);
            cell.italic(fi.italic);
            cell.underline(fi.underline);
            cell.strike(fi.strike);
            cell.fontSize(fi.size);
            cell.textColor(fi.color);
            cell.fontName(fi.name);
        }
        String sn = styleNames.get(xf.xfId);
        cell.styleName(sn == null ? "" : sn);
        cell.hAlign(xf.hAlign);
        cell.vAlign(xf.vAlign);
        cell.wrap(xf.wrap);
        cell.indent(xf.indent);
        cell.rotation(xf.rotation);
        cell.unlocked(xf.unlocked);
        cell.formulaHidden(xf.hiddenFormula);
        if (xf.borderId > 0 && xf.borderId < borders.size()) {
            int[] b = borders.get(xf.borderId);
            cell.setSide(0, b[0], b[1]);
            cell.setSide(1, b[2], b[3]);
            cell.setSide(2, b[4], b[5]);
            cell.setSide(3, b[6], b[7]);
        }
        if (xf.fillId >= 0 && xf.fillId < fills.size()) cell.bgColor(fills.get(xf.fillId));
    }

    // ---------------- sheet ----------------

    private static final class Shared {
        String formula;
        int row, col;
    }

    /** Set when some formula has no usable saved result (or is volatile): the workbook must be calculated once. */
    private boolean needRecalc;
    /** True while a sheet is being read after the workbook was opened. */
    private boolean lazyRead;

    private static boolean volatileFormula(String f) {
        if (f == null || f.indexOf('(') < 0) return false;
        // called for every formula while loading: no upper-cased copy, only the names before each "(" are compared
        for (int p = f.indexOf('('); p >= 0; p = f.indexOf('(', p + 1)) {
            if (endsAt(f, p, "TODAY") || endsAt(f, p, "NOW") || endsAt(f, p, "RAND") || endsAt(f, p, "RANDBETWEEN")
                    || endsAt(f, p, "RANDARRAY")) return true;
        }
        return false;
    }

    private static boolean endsAt(String f, int end, String name) {
        return end >= name.length() && f.regionMatches(true, end - name.length(), name, 0, name.length());
    }

    /** Uses the result the file saved for a formula, so opening needs no calculation. */
    private static boolean applyCache(Cell cell, String type, String v) {
        if (v == null) return false;
        switch (type) {
            case "b":
                cell.isBool = true;
                cell.isNumeric = true;
                cell.computedNumber = v.trim().equals("1") ? 1 : 0;
                cell.computedText = cell.computedNumber != 0 ? "TRUE" : "FALSE";
                return true;
            case "e":
                cell.error = v.trim();
                cell.computedText = cell.error;
                cell.isNumeric = false;
                return true;
            case "str":
            case "inlineStr":
                cell.isNumeric = false;
                cell.computedNumber = 0;
                cell.computedText = v;
                return true;
            default: {
                String t = v.trim();
                if (!FormulaEngine.NUMERIC_TEXT.matcher(t).matches()) return false;
                cell.computedNumber = Double.parseDouble(t);
                cell.isNumeric = true;
                cell.computedText = FormulaEngine.formatCell(cell.computedNumber, cell);
                return true;
            }
        }
    }

    private Sheet parseSheet(String name, byte[] xml, List<String> shared) throws IOException {
        Document doc = parseXml(xml);
        final List<Element> cellNodes = new ArrayList<>();
        {
            // walk <sheetData><row><c> directly: getElementsByTagName is very slow on big sheets
            Element root = doc.getDocumentElement();
            for (org.w3c.dom.Node n = root == null ? null : root.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (!(n instanceof Element) || !"sheetData".equals(((Element) n).getLocalName() != null
                        ? ((Element) n).getLocalName() : n.getNodeName())) continue;
                for (org.w3c.dom.Node rw = n.getFirstChild(); rw != null; rw = rw.getNextSibling()) {
                    if (!(rw instanceof Element)) continue;
                    for (org.w3c.dom.Node cn = rw.getFirstChild(); cn != null; cn = cn.getNextSibling()) {
                        if (cn instanceof Element && "c".equals(cn.getNodeName())) cellNodes.add((Element) cn);
                    }
                }
            }
        }

        List<Object[]> loaded = new ArrayList<>(); // {row, col, Cell}
        List<int[][]> arrays = new ArrayList<>(); // array-formula ranges: cached values inside are re-created by spilling
        Map<String, Shared> masters = new HashMap<>();
        int maxRow = 0, maxCol = 0;

        for (int i = 0; i < cellNodes.size(); i++) {
            Element c = cellNodes.get(i);
            String ref = c.getAttribute("r");
            int[] rc = parseRef(ref);
            if (rc == null) continue;
            maxRow = Math.max(maxRow, rc[0]);
            maxCol = Math.max(maxCol, rc[1]);

            Cell cell = new Cell();
            applyStyle(cell, c.hasAttribute("s") ? intAttr(c, "s") : 0);

            String type = c.getAttribute("t");
            Element fEl = firstChild(c, "f");
            Element vEl = firstChild(c, "v");
            String v = vEl == null ? null : vEl.getTextContent();

            if (fEl != null) {
                String text = fEl.getTextContent();
                if (text != null) text = XlsxFormulas.fromFile(text);
                String ftype = fEl.getAttribute("t");
                String si = fEl.getAttribute("si");
                if ("shared".equals(ftype) && !si.isEmpty()) {
                    if (text != null && !text.isEmpty()) {
                        Shared m = new Shared();
                        m.formula = text;
                        m.row = rc[0];
                        m.col = rc[1];
                        masters.put(si, m);
                    } else if (masters.containsKey(si)) {
                        Shared m = masters.get(si);
                        text = FormulaShifter.shift(m.formula, rc[0] - m.row, rc[1] - m.col);
                    }
                }
                if ("array".equals(ftype) && fEl.hasAttribute("ref") && text != null && !text.isEmpty()) {
                    int[][] ar = parseRange(fEl.getAttribute("ref"));
                    if (ar != null && (ar[0][0] != ar[1][0] || ar[0][1] != ar[1][1])) arrays.add(ar);
                }
                if (text != null && !text.isEmpty()) {
                    cell.rawContent = "=" + text;
                    // A formula stored in a Text-formatted cell is still a formula in the file.
                    if (cell.format == CellFormat.TEXT) cell.format = CellFormat.GENERAL;
                    if (v != null) {
                        cell.importedCache = "b".equals(type) ? (v.trim().equals("1") ? "TRUE" : "FALSE") : v;
                    }
                    if (!applyCache(cell, type, v) || volatileFormula(text)) needRecalc = true;
                    loaded.add(new Object[]{rc[0], rc[1], cell});
                    continue;
                }
            }

            switch (type) {
                case "s": {
                    int idx;
                    try {
                        idx = Integer.parseInt(v == null ? "-1" : v.trim());
                    } catch (NumberFormatException e) {
                        idx = -1;
                    }
                    cell.rawContent = idx >= 0 && idx < shared.size() ? shared.get(idx) : "";
                    textGuard(cell);
                    break;
                }
                case "inlineStr": {
                    Element is = firstChild(c, "is");
                    cell.rawContent = is == null ? "" : richText(is);
                    textGuard(cell);
                    break;
                }
                case "str":
                    cell.rawContent = v == null ? "" : v;
                    textGuard(cell);
                    break;
                case "b":
                    cell.rawContent = v != null && v.trim().equals("1") ? "TRUE" : "FALSE";
                    break;
                case "e":
                    cell.rawContent = v == null ? "" : v;
                    if (!cell.rawContent.isEmpty()) cell.format = CellFormat.TEXT;
                    break;
                default:
                    cell.rawContent = v == null ? "" : v.trim();
            }
            loaded.add(new Object[]{rc[0], rc[1], cell});
        }

        if (!arrays.isEmpty()) {
            needRecalc = true; // spilled results are re-created by calculating
            List<Object[]> kept = new ArrayList<>();
            for (Object[] o : loaded) {
                int r = (Integer) o[0], c = (Integer) o[1];
                boolean inside = false;
                for (int[][] ar : arrays) {
                    if (r >= ar[0][0] && r <= ar[1][0] && c >= ar[0][1] && c <= ar[1][1]
                            && !(r == ar[0][0] && c == ar[0][1]) && !((Cell) o[2]).isFormula()) inside = true;
                }
                if (!inside) kept.add(o);
            }
            loaded = kept;
        }

        int rows = Math.max(Workbook.MAX_ROWS, maxRow + 1);
        int cols = Math.max(Workbook.MAX_COLS, maxCol + 1);
        Sheet sheet = new Sheet(name == null || name.isEmpty() ? "Sheet" : name, rows, cols);
        for (Object[] o : loaded) {
            Cell cc = (Cell) o[2];
            if (!cc.isFormula()) FormulaEngine.setConstant(cc);
            sheet.set((Integer) o[0], (Integer) o[1], cc);
        }

        return finishMeta(doc, sheet, rows, cols);
    }

    /** Everything of a worksheet except its cells: sizes, merges, formats, protection, views. */
    private Sheet finishMeta(Document doc, Sheet sheet, int rows, int cols) {
        Set<Integer> collapsedCols = new HashSet<>(), collapsedRows = new HashSet<>();
        NodeList outPr = byTag(doc, "outlinePr");
        if (outPr.getLength() > 0) {
            Element op = (Element) outPr.item(0);
            if (op.hasAttribute("summaryBelow")) sheet.summaryBelow = isTrue(op.getAttribute("summaryBelow"));
            if (op.hasAttribute("summaryRight")) sheet.summaryRight = isTrue(op.getAttribute("summaryRight"));
        }
        NodeList tabNodes = byTag(doc, "tabColor");
        if (tabNodes.getLength() > 0) sheet.tabColor = colorOf((Element) tabNodes.item(0), true);
        NodeList protNodes = byTag(doc, "sheetProtection");
        if (protNodes.getLength() > 0) sheet.protection = SheetProtection.fromXml((Element) protNodes.item(0));
        NodeList colNodes = byTag(doc, "col");
        for (int i = 0; i < colNodes.getLength(); i++) {
            Element ce = (Element) colNodes.item(i);
            try {
                int min = Integer.parseInt(ce.getAttribute("min")) - 1;
                int maxAll = Integer.parseInt(ce.getAttribute("max")) - 1;
                if (isTrue(ce.getAttribute("hidden"))) {
                    for (int c = Math.max(0, min); c <= maxAll && c < cols; c++) sheet.hiddenCols.add(c);
                }
                int cLevel = intAttr(ce, "outlineLevel");
                if (cLevel > 0) {
                    for (int c = Math.max(0, min); c <= maxAll && c < cols && c <= min + 2000; c++) sheet.colLevel.put(c, Math.min(Outline.MAX_LEVEL, cLevel));
                }
                if (isTrue(ce.getAttribute("collapsed"))) {
                    for (int c = Math.max(0, min); c <= maxAll && c < cols && c <= min + 2000; c++) collapsedCols.add(c);
                }
                if (ce.hasAttribute("style")) {
                    int st = intAttr(ce, "style");
                    if (st > 0) {
                        Cell tpl = new Cell();
                        applyStyle(tpl, st);
                        if (tpl.hasStyle()) {
                            for (int c = Math.max(0, min); c <= maxAll && c < cols; c++) sheet.colStyles.put(c, tpl.copy());
                        }
                    }
                }
                if (ce.getAttribute("width").isEmpty()) continue;
                int max = Math.min(maxAll, min + 200);
                double chars = Double.parseDouble(ce.getAttribute("width"));
                float dp = (float) Math.max(20, Math.min(600, chars * 10 + 12));
                for (int c = Math.max(0, min); c <= max && c < cols; c++) sheet.colWidths.put(c, dp);
            } catch (NumberFormatException ignored) {
                // skip malformed column definition
            }
        }
        NodeList rowNodes = byTag(doc, "row");
        for (int i = 0; i < rowNodes.getLength(); i++) {
            Element re = (Element) rowNodes.item(i);
            if (isTrue(re.getAttribute("customFormat")) && re.hasAttribute("s")) {
                try {
                    int sr = Integer.parseInt(re.getAttribute("r")) - 1;
                    Cell tpl = new Cell();
                    applyStyle(tpl, intAttr(re, "s"));
                    if (sr >= 0 && sr < rows && tpl.hasStyle()) sheet.rowStyles.put(sr, tpl);
                } catch (NumberFormatException ignored) {
                    // skip malformed row
                }
            }
            if (re.hasAttribute("outlineLevel") || isTrue(re.getAttribute("collapsed"))) {
                try {
                    int or = Integer.parseInt(re.getAttribute("r")) - 1;
                    int lvl = intAttr(re, "outlineLevel");
                    if (or >= 0 && or < rows && lvl > 0) sheet.rowLevel.put(or, Math.min(Outline.MAX_LEVEL, lvl));
                    if (or >= 0 && isTrue(re.getAttribute("collapsed"))) collapsedRows.add(or);
                } catch (NumberFormatException ignored) {
                    // skip malformed row
                }
            }
            if (isTrue(re.getAttribute("hidden"))) {
                try {
                    int hr = Integer.parseInt(re.getAttribute("r")) - 1;
                    if (hr >= 0 && hr < rows) sheet.hiddenRows.add(hr);
                } catch (NumberFormatException ignored) {
                    // skip malformed row
                }
            }
            if (!"1".equals(re.getAttribute("customHeight")) || re.getAttribute("ht").isEmpty()) continue;
            try {
                int r = Integer.parseInt(re.getAttribute("r")) - 1;
                float dp = (float) Math.max(12, Math.min(400, Double.parseDouble(re.getAttribute("ht")) * 2.5));
                if (r >= 0 && r < rows) sheet.rowHeights.put(r, dp);
            } catch (NumberFormatException ignored) {
                // skip malformed row definition
            }
        }
        NodeList mergeNodes = byTag(doc, "mergeCell");
        for (int i = 0; i < mergeNodes.getLength(); i++) {
            String ref = ((Element) mergeNodes.item(i)).getAttribute("ref");
            int colon = ref.indexOf(':');
            if (colon < 0) continue;
            int[] a = parseRef(ref.substring(0, colon)), b = parseRef(ref.substring(colon + 1));
            if (a == null || b == null) continue;
            int r0 = Math.min(a[0], b[0]), r1 = Math.max(a[0], b[0]);
            int c0 = Math.min(a[1], b[1]), c1 = Math.max(a[1], b[1]);
            if (r1 >= rows || c1 >= cols) continue;
            if (r0 != r1 || c0 != c1) sheet.merges.add(new int[]{r0, c0, r1, c1});
        }
        parseConditional(doc, sheet, rows, cols);
        Outline.markCollapsed(sheet, true, collapsedRows);
        Outline.markCollapsed(sheet, false, collapsedCols);
        parseAutoFilter(doc, sheet, rows, cols);
        parseValidations(doc, sheet, rows, cols);
        parseViews(doc, sheet);
        return sheet;
    }

    private static int intAttr(Element e, String name, int def) {
        try {
            String v = e.getAttribute(name);
            return v.isEmpty() ? def : (int) Math.round(Double.parseDouble(v));
        } catch (NumberFormatException ex) {
            return def;
        }
    }

    private static double dblAttr(Element e, String name, double def) {
        try {
            String v = e.getAttribute(name);
            return v.isEmpty() ? def : Double.parseDouble(v);
        } catch (NumberFormatException ex) {
            return def;
        }
    }

    /** Number of rows / columns that fit in the given distance (twentieths of a point). */
    private static int linesFor(Sheet sh, double twips, boolean cols) {
        double dp = twips / 20.0 / 72.0 * PageSetup.DP_PER_INCH, acc = 0;
        int n = 0;
        int limit = cols ? sh.colCount : sh.rowCount;
        while (n < limit && acc + 0.5 < dp) {
            Float w = cols ? sh.colWidths.get(n) : sh.rowHeights.get(n);
            acc += w != null ? w : (cols ? 100 : 38);
            n++;
        }
        return n;
    }

    /** Sheet view (zoom, grid lines, panes), page setup and page breaks. */
    private void parseViews(Document doc, Sheet sheet) {
        NodeList sv = byTag(doc, "sheetView");
        if (sv.getLength() > 0) {
            Element v = (Element) sv.item(0);
            if (v.getAttribute("showGridLines").equals("0") || v.getAttribute("showGridLines").equalsIgnoreCase("false")) sheet.showGrid = false;
            if (v.getAttribute("showRowColHeaders").equals("0") || v.getAttribute("showRowColHeaders").equalsIgnoreCase("false")) sheet.showHeadings = false;
            sheet.showFormulas = isTrue(v.getAttribute("showFormulas"));
            String mode = v.getAttribute("view");
            sheet.viewMode = mode.equals("pageLayout") ? 1 : mode.equals("pageBreakPreview") ? 2 : 0;
            int z = intAttr(v, "zoomScale", intAttr(v, "zoomScaleNormal", 100));
            sheet.zoomPct = Math.max(10, Math.min(400, z));
            NodeList pn = v.getElementsByTagName("pane");
            if (pn.getLength() > 0) {
                Element pe = (Element) pn.item(0);
                double xs = dblAttr(pe, "xSplit", 0), ys = dblAttr(pe, "ySplit", 0);
                boolean frozen = pe.getAttribute("state").startsWith("frozen");
                int fc = frozen ? (int) xs : linesFor(sheet, xs, true), fr = frozen ? (int) ys : linesFor(sheet, ys, false);
                if (xs <= 0) fc = 0;
                if (ys <= 0) fr = 0;
                fc = Math.min(fc, Math.max(0, sheet.colCount - 1));
                fr = Math.min(fr, Math.max(0, sheet.rowCount - 1));
                if (frozen) {
                    sheet.freezeCols = fc;
                    sheet.freezeRows = fr;
                } else {
                    sheet.splitCols = fc;
                    sheet.splitRows = fr;
                }
            }
        }
        PageSetup p = sheet.page;
        NodeList pm = byTag(doc, "pageMargins");
        if (pm.getLength() > 0) {
            Element e = (Element) pm.item(0);
            p.left = dblAttr(e, "left", p.left);
            p.right = dblAttr(e, "right", p.right);
            p.top = dblAttr(e, "top", p.top);
            p.bottom = dblAttr(e, "bottom", p.bottom);
        }
        NodeList ps = byTag(doc, "pageSetup");
        if (ps.getLength() > 0) {
            Element e = (Element) ps.item(0);
            int code = intAttr(e, "paperSize", 9);
            p.paper = 9;
            for (int c : PageSetup.PAPER_CODES) if (c == code) p.paper = code;
            p.landscape = e.getAttribute("orientation").equals("landscape");
            p.scale = Math.max(10, Math.min(400, intAttr(e, "scale", 100)));
            NodeList fp = byTag(doc, "pageSetUpPr");
            boolean fit = fp.getLength() > 0 && isTrue(((Element) fp.item(0)).getAttribute("fitToPage"));
            p.fitWidth = fit && intAttr(e, "fitToWidth", 1) == 1;
        }
        NodeList po = byTag(doc, "printOptions");
        if (po.getLength() > 0) {
            Element e = (Element) po.item(0);
            p.centerH = isTrue(e.getAttribute("horizontalCentered"));
            p.centerV = isTrue(e.getAttribute("verticalCentered"));
            p.printHeadings = isTrue(e.getAttribute("headings"));
            p.printGridlines = isTrue(e.getAttribute("gridLines"));
        }
        NodeList oh = byTag(doc, "oddHeader");
        if (oh.getLength() > 0) p.header = oh.item(0).getTextContent();
        NodeList of = byTag(doc, "oddFooter");
        if (of.getLength() > 0) p.footer = of.item(0).getTextContent();
        readBreaks(doc, "rowBreaks", p.rowBreaks);
        readBreaks(doc, "colBreaks", p.colBreaks);
        NodeList ie = byTag(doc, "ignoredError");
        for (int i = 0; i < ie.getLength(); i++) {
            Element e = (Element) ie.item(i);
            int m = 0;
            if (isTrue(e.getAttribute("evalError"))) m |= ErrorCheck.EVAL_ERROR;
            if (isTrue(e.getAttribute("formula"))) m |= ErrorCheck.INCONSISTENT;
            if (isTrue(e.getAttribute("formulaRange"))) m |= ErrorCheck.OMITTED;
            if (isTrue(e.getAttribute("unlockedFormula"))) m |= ErrorCheck.UNLOCKED;
            if (isTrue(e.getAttribute("numberStoredAsText"))) m |= ErrorCheck.TEXT_NUMBER;
            if (isTrue(e.getAttribute("emptyCellReference"))) m |= ErrorCheck.EMPTY_REF;
            if (m == 0) continue;
            for (String part : e.getAttribute("sqref").split("\\s+")) {
                if (part.isEmpty()) continue;
                int[][] rg = parseRange(part);
                if (rg == null) continue;
                long cells = (long) (rg[1][0] - rg[0][0] + 1) * (rg[1][1] - rg[0][1] + 1);
                if (cells > 100000) continue;
                for (int rr = rg[0][0]; rr <= rg[1][0]; rr++)
                    for (int cc = rg[0][1]; cc <= rg[1][1]; cc++) {
                        Integer old = sheet.ignoredChecks.get(Sheet.key(rr, cc));
                        sheet.ignoredChecks.put(Sheet.key(rr, cc), (old == null ? 0 : old) | m);
                    }
            }
        }
    }

    /** Reads 'Sheet'!$A:$B,'Sheet'!$1:$3 into print title columns / rows. */
    void readTitles(PageSetup p, String ref) {
        boolean quoted = false;
        StringBuilder cur = new StringBuilder();
        java.util.List<String> parts = new java.util.ArrayList<>();
        for (int i = 0; i < ref.length(); i++) {
            char ch = ref.charAt(i);
            if (ch == '\'') quoted = !quoted;
            if (ch == ',' && !quoted) {
                parts.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(ch);
            }
        }
        parts.add(cur.toString());
        for (String part : parts) {
            int bang = part.lastIndexOf('!');
            String a = (bang >= 0 ? part.substring(bang + 1) : part).replace("$", "").trim();
            int colon = a.indexOf(':');
            if (colon < 0) continue;
            String x = a.substring(0, colon), y = a.substring(colon + 1);
            try {
                if (x.matches("\\d+") && y.matches("\\d+")) {
                    p.titleRows = new int[]{Integer.parseInt(x) - 1, Integer.parseInt(y) - 1};
                } else if (x.matches("[A-Za-z]+") && y.matches("[A-Za-z]+")) {
                    int[] c0 = parseRef(x + "1"), c1 = parseRef(y + "1");
                    if (c0 != null && c1 != null) p.titleCols = new int[]{c0[1], c1[1]};
                }
            } catch (NumberFormatException ignore) {
                // skip
            }
        }
    }

    private void readBreaks(Document doc, String tag, java.util.TreeSet<Integer> out) {
        NodeList bl = byTag(doc, tag);
        if (bl.getLength() == 0) return;
        NodeList br = ((Element) bl.item(0)).getElementsByTagName("brk");
        for (int i = 0; i < br.getLength(); i++) {
            int id = intAttr((Element) br.item(i), "id", 0);
            if (id >= 1) out.add(id - 1);
        }
    }

    private void parseAutoFilter(Document doc, Sheet sheet, int rows, int cols) {
        NodeList afl = byTag(doc, "autoFilter");
        if (afl.getLength() == 0) return;
        Element af = (Element) afl.item(0);
        int[][] rg = parseRange(af.getAttribute("ref"));
        if (rg == null || rg[1][0] >= rows || rg[1][1] >= cols) return;
        DataFilter f = new DataFilter(rg[0][0], rg[0][1], rg[1][0], rg[1][1]);
        for (Element fc : childElements(af, "filterColumn")) {
            int col = f.range[1] + intAttr(fc, "colId");
            DataFilter.Criteria cr = null;
            Element e;
            if ((e = firstChild(fc, "filters")) != null) {
                cr = new DataFilter.Criteria();
                cr.kind = DataFilter.K_VALUES;
                cr.blanks = isTrue(e.getAttribute("blank"));
                for (Element v : childElements(e, "filter")) cr.values.add(v.getAttribute("val").toLowerCase(java.util.Locale.ROOT));
                if (firstChild(e, "dateGroupItem") != null && cr.values.isEmpty()) cr = null;
            } else if ((e = firstChild(fc, "customFilters")) != null) {
                cr = new DataFilter.Criteria();
                cr.kind = DataFilter.K_CUSTOM;
                cr.and = isTrue(e.getAttribute("and"));
                int n = 0;
                for (Element cf : childElements(e, "customFilter")) {
                    String val = cf.getAttribute("val"), opn = cf.getAttribute("operator");
                    int op = opn.equals("notEqual") ? DataFilter.OP_NE : opn.equals("greaterThan") ? DataFilter.OP_GT
                            : opn.equals("greaterThanOrEqual") ? DataFilter.OP_GE : opn.equals("lessThan") ? DataFilter.OP_LT
                            : opn.equals("lessThanOrEqual") ? DataFilter.OP_LE : DataFilter.OP_EQ;
                    boolean neg = op == DataFilter.OP_NE;
                    boolean ws = val.startsWith("*"), we = val.endsWith("*") && val.length() > 1;
                    String core = val;
                    if ((op == DataFilter.OP_EQ || neg) && (ws || we) && val.indexOf('?') < 0) {
                        String inner = val.substring(ws ? 1 : 0, val.length() - (we ? 1 : 0));
                        if (inner.indexOf('*') < 0) {
                            core = inner;
                            if (ws && we) op = neg ? DataFilter.OP_NOT_CONTAINS : DataFilter.OP_CONTAINS;
                            else if (we) op = neg ? DataFilter.OP_NOT_BEGINS : DataFilter.OP_BEGINS;
                            else op = neg ? DataFilter.OP_NOT_ENDS : DataFilter.OP_ENDS;
                        }
                    }
                    if (n == 0) {
                        cr.op1 = op;
                        cr.v1 = core;
                    } else if (n == 1) {
                        cr.op2 = op;
                        cr.v2 = core;
                    }
                    n++;
                }
                if (cr.op1 < 0) cr = null;
            } else if ((e = firstChild(fc, "top10")) != null) {
                cr = new DataFilter.Criteria();
                cr.kind = DataFilter.K_TOP;
                cr.top = !"0".equals(e.getAttribute("top"));
                cr.percent = isTrue(e.getAttribute("percent"));
                try {
                    cr.n = (int) Math.round(Double.parseDouble(e.getAttribute("val")));
                } catch (NumberFormatException ex) {
                    cr.n = 10;
                }
            } else if ((e = firstChild(fc, "dynamicFilter")) != null) {
                cr = new DataFilter.Criteria();
                cr.kind = DataFilter.K_DYNAMIC;
                cr.dynamic = e.getAttribute("type");
                if (cr.dynamic.matches("[Mm]([1-9]|1[0-2])")) cr.dynamic = "M" + cr.dynamic.substring(1);
                if (cr.dynamic.matches("[Qq][1-4]")) cr.dynamic = "Q" + cr.dynamic.substring(1);
                if (cr.dynamic.isEmpty()) cr = null;
            } else if ((e = firstChild(fc, "colorFilter")) != null) {
                int di = intAttr(e, "dxfId");
                if (di >= 0 && di < dxfs.size()) {
                    cr = new DataFilter.Criteria();
                    cr.kind = DataFilter.K_COLOR;
                    cr.fill = !"0".equals(e.getAttribute("cellColor"));
                    cr.color = cr.fill ? dxfs.get(di).bgColor() : dxfs.get(di).textColor();
                }
            }
            if (cr != null && col >= f.range[1] && col <= f.range[3]) f.cols.put(col, cr);
        }
        if (f.active()) {
            for (int r = f.range[0] + 1; r <= f.range[2]; r++) if (sheet.hiddenRows.contains(r)) f.hidden.add(r);
        }
        sheet.filter = f;
    }

    private static String valOperandIn(int type, String f) {
        if (f == null) return "";
        String t = f.trim();
        if (type == DataValidation.T_LIST) {
            if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) return t.substring(1, t.length() - 1).replace("\"\"", "\"");
            return "=" + t;
        }
        if (type == DataValidation.T_CUSTOM) return "=" + t;
        if (FormulaEngine.NUMERIC_TEXT.matcher(t).matches()) {
            if (type == DataValidation.T_DATE) {
                try {
                    return NumFmt.format(Double.parseDouble(t), "yyyy-mm-dd");
                } catch (RuntimeException ex) {
                    return t;
                }
            }
            if (type == DataValidation.T_TIME) {
                try {
                    return NumFmt.format(Double.parseDouble(t), "hh:mm:ss");
                } catch (RuntimeException ex) {
                    return t;
                }
            }
            return t;
        }
        return t.isEmpty() ? "" : "=" + t;
    }

    private void parseValidations(Document doc, Sheet sheet, int rows, int cols) {
        NodeList nl = byTag(doc, "dataValidation");
        String[] types = {"none", "whole", "decimal", "list", "date", "time", "textLength", "custom"};
        String[] ops = {"between", "notBetween", "equal", "notEqual", "greaterThan", "lessThan", "greaterThanOrEqual", "lessThanOrEqual"};
        for (int i = 0; i < nl.getLength(); i++) {
            Element e = (Element) nl.item(i);
            DataValidation v = new DataValidation();
            String t = e.getAttribute("type");
            for (int k = 0; k < types.length; k++) if (types[k].equals(t)) v.type = k;
            String o = e.getAttribute("operator");
            for (int k = 0; k < ops.length; k++) if (ops[k].equals(o)) v.op = k;
            String es = e.getAttribute("errorStyle");
            v.errorStyle = es.equals("warning") ? DataValidation.E_WARNING : es.equals("information") ? DataValidation.E_INFO : DataValidation.E_STOP;
            v.allowBlank = isTrue(e.getAttribute("allowBlank"));
            v.dropdown = !isTrue(e.getAttribute("showDropDown"));
            v.showInput = isTrue(e.getAttribute("showInputMessage"));
            v.showError = isTrue(e.getAttribute("showErrorMessage"));
            v.errTitle = e.getAttribute("errorTitle");
            v.errMsg = e.getAttribute("error");
            v.inTitle = e.getAttribute("promptTitle");
            v.inMsg = e.getAttribute("prompt");
            Element f1 = firstChild(e, "formula1"), f2 = firstChild(e, "formula2");
            if (f1 != null) v.f1 = valOperandIn(v.type, f1.getTextContent());
            if (f2 != null) v.f2 = valOperandIn(v.type, f2.getTextContent());
            for (String part : e.getAttribute("sqref").trim().split("\\s+")) {
                if (part.isEmpty()) continue;
                int[][] rg = parseRange(part);
                if (rg == null) {
                    int[] one = parseRef(part);
                    if (one == null) continue;
                    rg = new int[][]{one, one};
                }
                if (rg[1][0] >= rows || rg[1][1] >= cols) continue;
                v.ranges.add(new int[]{rg[0][0], rg[0][1], rg[1][0], rg[1][1]});
            }
            if (!v.ranges.isEmpty()) sheet.validations.add(v);
        }
    }

    private Cell parseDxf(Element dx) {
        Cell f = new Cell();
        Element font = firstChild(dx, "font");
        if (font != null) {
            f.bold(flag(font, "b"));
            f.italic(flag(font, "i"));
            f.strike(flag(font, "strike"));
            f.underline(flag(font, "u"));
            f.textColor(colorOf(firstChild(font, "color"), false));
        }
        Element fill = firstChild(dx, "fill");
        if (fill != null) {
            Element pf = firstChild(fill, "patternFill");
            if (pf != null && !"none".equals(pf.getAttribute("patternType"))) {
                Element col = firstChild(pf, "bgColor");
                int c = colorOf(col, true);
                if (c == 0 || col == null) c = colorOf(firstChild(pf, "fgColor"), true);
                f.bgColor(c);
            }
        }
        Element bd = firstChild(dx, "border");
        if (bd != null) {
            String[] sides = {"top", "left", "bottom", "right"};
            for (int i = 0; i < 4; i++) {
                Element se = firstChild(bd, sides[i]);
                if (se == null) continue;
                f.setSide(i, borderStyleCode(se.getAttribute("style")), colorOf(firstChild(se, "color"), false));
            }
        }
        return f;
    }

    private static final String[] CF_OPS = {"greaterThan", "lessThan", "greaterThanOrEqual", "lessThanOrEqual",
            "equal", "notEqual", "between", "notBetween"};

    private static String cfOperand(String f) {
        String t = f == null ? "" : f.trim();
        if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) {
            return t.substring(1, t.length() - 1).replace("\"\"", "\"");
        }
        if (FormulaEngine.NUMERIC_TEXT.matcher(t).matches()) return t;
        return "=" + t;
    }

    private void parseConditional(Document doc, Sheet sheet, int rows, int cols) {
        NodeList groups = byTag(doc, "conditionalFormatting");
        List<CondRule> found = new ArrayList<>();
        List<Integer> prios = new ArrayList<>();
        for (int g = 0; g < groups.getLength(); g++) {
            Element ge = (Element) groups.item(g);
            List<int[]> ranges = new ArrayList<>();
            for (String part : ge.getAttribute("sqref").trim().split("\\s+")) {
                if (part.isEmpty()) continue;
                int colon = part.indexOf(':');
                int[] a = parseRef(colon < 0 ? part : part.substring(0, colon));
                int[] b = parseRef(colon < 0 ? part : part.substring(colon + 1));
                if (a == null || b == null) continue;
                int r0 = Math.min(a[0], b[0]), r1 = Math.min(rows - 1, Math.max(a[0], b[0]));
                int c0 = Math.min(a[1], b[1]), c1 = Math.min(cols - 1, Math.max(a[1], b[1]));
                if (r0 > r1 || c0 > c1) continue;
                ranges.add(new int[]{r0, c0, r1, c1});
            }
            if (ranges.isEmpty()) continue;
            for (Element ce : childElements(ge, "cfRule")) {
                CondRule r = parseRule(ce);
                if (r == null) continue;
                for (int[] a : ranges) r.ranges.add(a.clone());
                found.add(r);
                int p = 0;
                try {
                    p = Integer.parseInt(ce.getAttribute("priority"));
                } catch (NumberFormatException ignored) {
                    p = found.size();
                }
                prios.add(p);
            }
        }
        Integer[] order = new Integer[found.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        java.util.Arrays.sort(order, (x, y) -> Integer.compare(prios.get(x), prios.get(y)));
        for (int i : order) sheet.condRules.add(found.get(i));
    }

    private CondRule parseRule(Element ce) {
        CondRule r = new CondRule();
        String type = ce.getAttribute("type");
        List<Element> formulas = childElements(ce, "formula");
        String f1 = formulas.size() > 0 ? formulas.get(0).getTextContent() : "";
        String f2 = formulas.size() > 1 ? formulas.get(1).getTextContent() : "";
        r.stopIfTrue = flagAttr(ce, "stopIfTrue");
        String dxfAttr = ce.getAttribute("dxfId");
        if (!dxfAttr.isEmpty()) {
            try {
                int di = Integer.parseInt(dxfAttr);
                if (di >= 0 && di < dxfs.size()) r.fmt = dxfs.get(di).copy();
            } catch (NumberFormatException ignored) {
                // no format
            }
        }
        switch (type) {
            case "cellIs": {
                r.type = CondRule.Type.CELL_IS;
                String op = ce.getAttribute("operator");
                r.op = null;
                for (int i = 0; i < CF_OPS.length; i++) {
                    if (CF_OPS[i].equals(op)) r.op = CondRule.Op.values()[i];
                }
                if (r.op == null) return null;
                r.v1 = formulas.size() > 0 ? cfOperand(f1) : "";
                r.v2 = formulas.size() > 1 ? cfOperand(f2) : "";
                return r;
            }
            case "containsText":
            case "notContainsText":
            case "beginsWith":
            case "endsWith":
                r.type = CondRule.Type.TEXT;
                r.textOp = type.equals("containsText") ? CondRule.TextOp.CONTAINS
                        : type.equals("notContainsText") ? CondRule.TextOp.NOT_CONTAINS
                        : type.equals("beginsWith") ? CondRule.TextOp.BEGINS : CondRule.TextOp.ENDS;
                r.v1 = ce.getAttribute("text");
                return r;
            case "duplicateValues":
                r.type = CondRule.Type.DUPLICATE;
                return r;
            case "uniqueValues":
                r.type = CondRule.Type.UNIQUE;
                return r;
            case "top10":
                r.type = flagAttr(ce, "bottom") ? CondRule.Type.BOTTOM : CondRule.Type.TOP;
                r.percent = flagAttr(ce, "percent");
                r.n = Math.max(1, intAttr(ce, "rank"));
                return r;
            case "aboveAverage":
                r.type = "0".equals(ce.getAttribute("aboveAverage")) ? CondRule.Type.BELOW_AVG
                        : CondRule.Type.ABOVE_AVG;
                return r;
            case "containsBlanks":
                r.type = CondRule.Type.BLANKS;
                return r;
            case "notContainsBlanks":
                r.type = CondRule.Type.NON_BLANKS;
                return r;
            case "containsErrors":
                r.type = CondRule.Type.ERRORS;
                return r;
            case "expression":
                r.type = CondRule.Type.FORMULA;
                r.v1 = "=" + f1.trim();
                return r;
            case "dataBar": {
                r.type = CondRule.Type.DATA_BAR;
                Element db = firstChild(ce, "dataBar");
                if (db == null) return null;
                Element col = firstChild(db, "color");
                int c = colorOf(col, true);
                if (c != 0) r.barColor = c;
                r.showValue = !"0".equals(db.getAttribute("showValue"));
                return r;
            }
            case "colorScale": {
                r.type = CondRule.Type.COLOR_SCALE;
                Element cs = firstChild(ce, "colorScale");
                if (cs == null) return null;
                List<Element> cols = childElements(cs, "color");
                if (cols.size() != 2 && cols.size() != 3) return null;
                r.scale = new int[cols.size()];
                for (int i = 0; i < cols.size(); i++) {
                    int c = colorOf(cols.get(i), true);
                    r.scale[i] = c == 0 ? 0xFFFFFFFF : c;
                }
                return r;
            }
            case "iconSet": {
                r.type = CondRule.Type.ICON_SET;
                Element is = firstChild(ce, "iconSet");
                if (is == null) return null;
                String nm = is.getAttribute("iconSet");
                if (nm.isEmpty()) nm = "3TrafficLights1";
                r.iconSet = -1;
                for (int i = 0; i < CondRule.ICON_NAMES.length; i++) {
                    if (CondRule.ICON_NAMES[i].equals(nm)) r.iconSet = i;
                }
                if (r.iconSet < 0) return null;
                r.showValue = !"0".equals(is.getAttribute("showValue"));
                r.iconReverse = flagAttr(is, "reverse");
                List<Element> vo = childElements(is, "cfvo");
                int count = CondRule.ICON_COUNT[r.iconSet];
                r.iconThr = CondRule.defaultThresholds(count);
                if (vo.size() == count) {
                    boolean num = false, ok = true;
                    double[] t = new double[count - 1];
                    for (int i = 1; i < count; i++) {
                        String ty = vo.get(i).getAttribute("type");
                        try {
                            t[i - 1] = Double.parseDouble(vo.get(i).getAttribute("val"));
                        } catch (NumberFormatException e) {
                            ok = false;
                        }
                        if (ty.equals("num")) num = true;
                        else if (!ty.equals("percent") && !ty.equals("percentile")) ok = false;
                    }
                    if (ok) {
                        r.iconThr = t;
                        r.iconNum = num;
                    }
                }
                return r;
            }
            default:
                return null;
        }
    }

    private static boolean isTrue(String v) {
        return "1".equals(v) || "true".equalsIgnoreCase(v);
    }

    /** Text that merely looks like a number stays text (IDs like 007). */
    private void textGuard(Cell cell) {
        if (cell.format == CellFormat.GENERAL
                && (FormulaEngine.NUMERIC_TEXT.matcher(cell.rawContent.trim()).matches()
                || cell.rawContent.startsWith("="))) {
            cell.format = CellFormat.TEXT;
        }
    }

    /** "A1:C3" -> {{r0,c0},{r1,c1}} or null. */
    private int[][] parseRange(String ref) {
        String[] p = ref.split(":");
        int[] a = parseRef(p[0]);
        int[] b = p.length > 1 ? parseRef(p[1]) : a;
        if (a == null || b == null) return null;
        return new int[][]{{Math.min(a[0], b[0]), Math.min(a[1], b[1])}, {Math.max(a[0], b[0]), Math.max(a[1], b[1])}};
    }

    private int[] parseRef(String ref) {
        if (ref == null || ref.isEmpty()) return null;
        int i = 0;
        while (i < ref.length() && Character.isLetter(ref.charAt(i))) i++;
        if (i == 0 || i == ref.length()) return null;
        try {
            return new int[]{Integer.parseInt(ref.substring(i)) - 1, Sheet.lettersToCol(ref.substring(0, i))};
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
