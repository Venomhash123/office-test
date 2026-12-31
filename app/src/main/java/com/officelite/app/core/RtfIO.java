package com.officelite.app.core;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Rich Text Format reader and writer: text, bold/italic/underline, size, colour, highlight, font, alignment, simple tables. */
public final class RtfIO {
    private RtfIO() {
    }

    // ------------------------------------------------------------ reading

    private static final class State {
        DocModel.Run style = new DocModel.Run();
        int align = DocModel.LEFT;
        boolean skip;          // ignorable / unsupported destination
        int dest;              // 0 body, 1 fonttbl, 2 colortbl
        int uc = 1;            // characters to skip after a unicode escape
        int fontNo = -1;
        boolean isField;

        State copy() {
            State s = new State();
            s.style = style.copyStyle();
            s.align = align;
            s.skip = skip;
            s.dest = dest;
            s.uc = uc;
            s.fontNo = fontNo;
            s.isField = isField;
            return s;
        }
    }

    public static boolean looksLike(byte[] b) {
        return b.length > 5 && b[0] == '{' && b[1] == '\\' && b[2] == 'r' && b[3] == 't' && b[4] == 'f';
    }

    public static DocModel read(byte[] data) {
        String s = new String(data, StandardCharsets.ISO_8859_1);
        DocBuilder out = new DocBuilder();
        Deque<State> stack = new ArrayDeque<>();
        State cur = new State();
        Map<Integer, String> fonts = new HashMap<>();
        List<Integer> colors = new ArrayList<>();
        Charset cp = Charset.forName("windows-1252");
        int defFont = -1;
        int curColorR = -1, curColorG = -1, curColorB = -1;
        StringBuilder fontName = new StringBuilder();
        int fontIdx = -1;
        int pendingSkip = 0;
        int i = 0, n = s.length();
        ByteArrayOutputStream pendingBytes = new ByteArrayOutputStream();
        boolean first = true;
        StringBuilder pictHex = new StringBuilder(), fldBuf = new StringBuilder();
        int[] pict = new int[2];          // picwgoal, pichgoal (twips)
        String[] link = new String[1];
        int tableSeq = 0;
        List<Integer> cellx = new ArrayList<>();
        boolean inRowDef = false;
        while (i < n) {
            char c = s.charAt(i);
            if (pendingSkip > 0 && c != '\\' && c != '{' && c != '}') {
                if (c != '\r' && c != '\n') pendingSkip--;
                i++;
                continue;
            }
            switch (c) {
                case '{':
                    flushBytes(pendingBytes, cp, out, cur);
                    stack.push(cur.copy());
                    cur.isField = false;
                    i++;
                    // {\* ... } or a destination we do not use
                    if (i + 1 < n && s.charAt(i) == '\\' && s.charAt(i + 1) == '*') cur.skip = true;
                    break;
                case '}':
                    flushBytes(pendingBytes, cp, out, cur);
                    if (cur.dest == 1 && fontIdx >= 0) {
                        String nm = fontName.toString().replace(";", "").trim();
                        if (!nm.isEmpty()) fonts.put(fontIdx, nm);
                        fontName.setLength(0);
                    }
                    if (cur.dest == 3) {
                        byte[] raw = hexBytes(pictHex);
                        pictHex.setLength(0);
                        DocModel.Image im = raw == null ? null : ImageInfo.toImage(raw, pict[0] > 0 ? Math.round(pict[0] / 20f) : 0, pict[0] > 0 && pict[1] > 0 ? Math.round(pict[1] / 20f) : 0);
                        pict[0] = pict[1] = 0;
                        if (im != null) {
                            DocModel.Para ip = out.hasOpenPara() && out.cur.runs.isEmpty() ? out.cur : out.para(DocModel.LEFT);
                            ip.image = im;
                            out.closePara();
                        }
                    } else if (cur.dest == 4) {
                        String f = fldBuf.toString();
                        fldBuf.setLength(0);
                        int q = f.indexOf("HYPERLINK");
                        if (q >= 0) {
                            String u = f.substring(q + 9).trim();
                            if (u.startsWith("\\l")) u = "#" + u.substring(2).trim().replace("\"", "");
                            else if (u.startsWith("\"")) {
                                int e2 = u.indexOf('"', 1);
                                u = e2 > 0 ? u.substring(1, e2) : u.substring(1);
                            }
                            link[0] = u.isEmpty() ? null : u;
                        }
                    }
                    boolean wasField = cur.isField;
                    if (!stack.isEmpty()) cur = stack.pop();
                    if (wasField) link[0] = null;
                    i++;
                    break;
                case '\\': {
                    i++;
                    if (i >= n) break;
                    char d = s.charAt(i);
                    if (d == '\\' || d == '{' || d == '}') {
                        if (!cur.skip && cur.dest == 0) emit(out, String.valueOf(d), cur);
                        i++;
                    } else if (d == '\'') {
                        if (i + 2 < n) {
                            int v = parseHex(s, i + 1);
                            if (v >= 0 && !cur.skip && cur.dest == 0) pendingBytes.write(v);
                            i += 3;
                        } else i = n;
                    } else if (d == '~') {
                        if (!cur.skip && cur.dest == 0) emit(out, "\u00A0", cur);
                        i++;
                    } else if (d == '-' || d == '_' || d == '|' || d == ':') {
                        if (d == '_' && !cur.skip && cur.dest == 0) emit(out, "\u2011", cur);
                        i++;
                    } else if (d == '\r' || d == '\n') {
                        if (!cur.skip && cur.dest == 0) startPara(out, cur);
                        i++;
                    } else if (Character.isLetter(d)) {
                        int k = i;
                        while (k < n && Character.isLetter(s.charAt(k))) k++;
                        String word = s.substring(i, k);
                        boolean hasNum = false;
                        int num = 0;
                        boolean neg = false;
                        if (k < n && s.charAt(k) == '-') {
                            neg = true;
                            k++;
                        }
                        int ds = k;
                        while (k < n && Character.isDigit(s.charAt(k))) k++;
                        if (k > ds) {
                            hasNum = true;
                            try {
                                num = Integer.parseInt(s.substring(ds, Math.min(k, ds + 9)));
                            } catch (NumberFormatException e) {
                                num = 0;
                            }
                            if (neg) num = -num;
                        } else if (neg) {
                            k--; // the '-' was text
                        }
                        if (k < n && s.charAt(k) == ' ') k++;
                        i = k;
                        flushBytesIf(word, pendingBytes, cp, out, cur);
                        // ---- control words ----
                        switch (word) {
                            case "ansicpg": try { cp = Charset.forName("windows-" + num); } catch (RuntimeException e) { cp = Charset.forName("windows-1252"); } break;
                            case "deff": defFont = num; break;
                            case "fonttbl": cur.dest = 1; fontIdx = -1; break;
                            case "colortbl": cur.dest = 2; curColorR = curColorG = curColorB = -1; break;
                            case "pict": cur.dest = 3; cur.skip = false; pictHex.setLength(0); pict[0] = pict[1] = 0; break;
                            case "picwgoal": pict[0] = num; break;
                            case "pichgoal": pict[1] = num; break;
                            case "fldinst": cur.dest = 4; cur.skip = false; fldBuf.setLength(0); break;
                            case "field": cur.isField = true; link[0] = null; break;
                            case "trowd": out.closePara(); cellx.clear(); inRowDef = true; break;
                            case "cellx": cellx.add(num); break;
                            case "stylesheet": case "info": case "header": case "footer": case "headerl": case "headerr": case "footerl": case "footerr":
                            case "footnote": case "object": case "bkmkstart": case "bkmkend": case "themedata": case "colorschememapping":
                            case "latentstyles": case "datastore": case "listtable": case "listoverridetable": case "rsidtbl": case "generator": case "xmlnstbl":
                            case "private": case "nonshppict": case "shpinst":
                                cur.skip = true;
                                break;
                            case "f":
                                if (cur.dest == 1) {
                                    fontIdx = num;
                                    fontName.setLength(0);
                                } else cur.fontNo = num;
                                break;
                            case "red": curColorR = num; break;
                            case "green": curColorG = num; break;
                            case "blue": curColorB = num; break;
                            case "cf": cur.style.color = num > 0 && num < colors.size() && colors.get(num) >= 0 ? colors.get(num) : 0; break;
                            case "highlight": case "chcbpat": cur.style.highlight = num > 0 && num < colors.size() && colors.get(num) >= 0 ? colors.get(num) : 0; break;
                            case "b": cur.style.bold = !hasNum || num != 0; break;
                            case "i": cur.style.italic = !hasNum || num != 0; break;
                            case "ul": case "uld": case "uldb": case "ulw": cur.style.underline = !hasNum || num != 0; break;
                            case "ulnone": cur.style.underline = false; break;
                            case "fs": cur.style.sizePt = hasNum ? Math.round(num / 2f) : 0; break;
                            case "plain": cur.style = new DocModel.Run(); cur.fontNo = -1; break;
                            case "pard": cur.align = DocModel.LEFT; break;
                            case "ql": cur.align = DocModel.LEFT; break;
                            case "qc": cur.align = DocModel.CENTER; break;
                            case "qr": cur.align = DocModel.RIGHT; break;
                            case "qj": cur.align = DocModel.JUSTIFY; break;
                            case "uc": cur.uc = Math.max(0, num); break;
                            case "u": {
                                if (cur.skip || cur.dest != 0) break;
                                int cp16 = num < 0 ? num + 65536 : num;
                                emit(out, String.valueOf((char) cp16), cur);
                                pendingSkip = cur.uc;
                                break;
                            }
                            case "page":
                                if (!cur.skip && cur.dest == 0) {
                                    DocModel.Para bp = out.hasOpenPara() && out.cur.runs.isEmpty() ? out.cur : out.para(DocModel.LEFT);
                                    bp.pageBreak = true;
                                    out.closePara();
                                }
                                break;
                            case "strike": cur.style.strike = !hasNum || num != 0; break;
                            case "super": cur.style.script = 1; break;
                            case "sub": cur.style.script = -1; break;
                            case "nosupersub": cur.style.script = 0; break;
                            case "par": case "sect": case "line":
                                if (!cur.skip && cur.dest == 0) startPara(out, cur);
                                break;
                            case "row":
                                if (!cur.skip && cur.dest == 0) {
                                    DocModel.Para rp = out.cur;
                                    if (rp != null) {
                                        if (!rp.runs.isEmpty()) {
                                            DocModel.Run lr = rp.runs.get(rp.runs.size() - 1);
                                            if (lr.text.endsWith("\t")) {
                                                lr.text = lr.text.substring(0, lr.text.length() - 1);
                                                if (lr.text.isEmpty()) rp.runs.remove(rp.runs.size() - 1);
                                            }
                                        }
                                        int prev = out.m.paras.size() >= 2 ? out.m.paras.get(out.m.paras.size() - 2).tableId : 0;
                                        rp.tableId = prev > 0 ? prev : ++tableSeq;
                                        if (!cellx.isEmpty()) {
                                            int[] cw = new int[cellx.size()];
                                            int last = 0;
                                            for (int q = 0; q < cw.length; q++) {
                                                cw[q] = Math.max(10, Math.round((cellx.get(q) - last) / 20f));
                                                last = cellx.get(q);
                                            }
                                            rp.colWidths = cw;
                                        }
                                    }
                                    out.closePara();
                                    inRowDef = false;
                                }
                                break;
                            case "tab": case "cell": case "nestcell":
                                if (!cur.skip && cur.dest == 0) emit(out, "\t", cur);
                                break;
                            case "bullet": if (!cur.skip && cur.dest == 0) emit(out, "\u2022", cur); break;
                            case "endash": if (!cur.skip && cur.dest == 0) emit(out, "\u2013", cur); break;
                            case "emdash": if (!cur.skip && cur.dest == 0) emit(out, "\u2014", cur); break;
                            case "lquote": if (!cur.skip && cur.dest == 0) emit(out, "\u2018", cur); break;
                            case "rquote": if (!cur.skip && cur.dest == 0) emit(out, "\u2019", cur); break;
                            case "ldblquote": if (!cur.skip && cur.dest == 0) emit(out, "\u201C", cur); break;
                            case "rdblquote": if (!cur.skip && cur.dest == 0) emit(out, "\u201D", cur); break;
                            case "emspace": case "enspace": if (!cur.skip && cur.dest == 0) emit(out, " ", cur); break;
                            default: break;
                        }
                    } else {
                        i++;
                    }
                    break;
                }
                case '\r':
                case '\n':
                    i++;
                    break;
                default: {
                    int k = i;
                    while (k < n && "{}\\\r\n".indexOf(s.charAt(k)) < 0) k++;
                    String text = s.substring(i, k);
                    i = k;
                    if (cur.dest == 2) {
                        for (int q = 0; q < text.length(); q++) {
                            if (text.charAt(q) == ';') {
                                colors.add(curColorR < 0 ? -1 : (curColorR << 16) | (curColorG << 8) | curColorB);
                                curColorR = curColorG = curColorB = -1;
                            }
                        }
                    } else if (cur.dest == 1) {
                        fontName.append(text);
                    } else if (cur.dest == 3) {
                        for (int q = 0; q < text.length(); q++) {
                            char hc = text.charAt(q);
                            if (Character.digit(hc, 16) >= 0) pictHex.append(hc);
                        }
                    } else if (cur.dest == 4) {
                        fldBuf.append(text);
                    } else if (!cur.skip) {
                        // plain text between control words (ASCII, or raw bytes in the document code page)
                        if (pendingBytes.size() > 0) {
                            pendingBytes.write(text.getBytes(StandardCharsets.ISO_8859_1), 0, text.length());
                        } else {
                            emit(out, new String(text.getBytes(StandardCharsets.ISO_8859_1), cp), cur);
                        }
                    }
                }
            }
            if (first && !(c == '{')) first = false;
            if (cur.dest == 0 && !cur.skip) {
                applyFont(cur, fonts, defFont);
                cur.style.link = link[0];
            }
        }
        flushBytes(pendingBytes, cp, out, cur);
        DocModel m = out.done();
        // a trailing empty paragraph is usually just the closing \par
        HtmlIO.tidy(m);
        while (m.paras.size() > 1 && m.paras.get(m.paras.size() - 1).runs.isEmpty() && m.paras.get(m.paras.size() - 1).image == null && !m.paras.get(m.paras.size() - 1).pageBreak) m.paras.remove(m.paras.size() - 1);
        return m;
    }

    private static void applyFont(State st, Map<Integer, String> fonts, int defFont) {
        int f = st.fontNo >= 0 ? st.fontNo : defFont;
        st.style.font = f >= 0 ? fonts.get(f) : null;
    }

    private static void flushBytesIf(String word, ByteArrayOutputStream pend, Charset cp, DocBuilder out, State cur) {
        flushBytes(pend, cp, out, cur);
    }

    private static void flushBytes(ByteArrayOutputStream pend, Charset cp, DocBuilder out, State cur) {
        if (pend.size() == 0) return;
        String t = new String(pend.toByteArray(), cp);
        pend.reset();
        if (!cur.skip && cur.dest == 0) emit(out, t, cur);
    }

    private static void emit(DocBuilder out, String t, State cur) {
        if (!out.hasOpenPara()) out.para(cur.align);
        else if (out.cur.runs.isEmpty()) out.cur.align = cur.align;
        out.text(t, cur.style);
    }

    private static byte[] hexBytes(StringBuilder h) {
        int n = h.length() / 2;
        if (n < 8) return null;
        byte[] r = new byte[n];
        for (int i = 0; i < n; i++) r[i] = (byte) (Character.digit(h.charAt(2 * i), 16) * 16 + Character.digit(h.charAt(2 * i + 1), 16));
        return r;
    }

    private static void startPara(DocBuilder out, State cur) {
        out.para(cur.align);
    }

    private static int parseHex(String s, int at) {
        int h = Character.digit(s.charAt(at), 16), l = Character.digit(s.charAt(at + 1), 16);
        return h < 0 || l < 0 ? -1 : h * 16 + l;
    }

    // ------------------------------------------------------------ writing

    public static byte[] write(DocModel m) {
        List<String> fonts = new ArrayList<>();
        fonts.add("Calibri");
        List<Integer> colors = new ArrayList<>();
        for (DocModel.Para p : m.paras) {
            for (DocModel.Run r : p.runs) {
                if (r.font != null && !r.font.isEmpty() && !fonts.contains(r.font)) fonts.add(r.font);
                if (r.color != 0 && !colors.contains(r.color)) colors.add(r.color);
                if (r.highlight != 0 && !colors.contains(r.highlight)) colors.add(r.highlight);
            }
        }
        StringBuilder b = new StringBuilder();
        b.append("{\\rtf1\\ansi\\ansicpg1252\\deff0\\uc1{\\fonttbl");
        for (int i = 0; i < fonts.size(); i++) b.append("{\\f").append(i).append("\\fnil ").append(fonts.get(i).replace("\\", "").replace("{", "").replace("}", "").replace(";", "")).append(";}");
        b.append("}{\\colortbl ;");
        for (int c : colors) b.append("\\red").append((c >> 16) & 255).append("\\green").append((c >> 8) & 255).append("\\blue").append(c & 255).append(';');
        b.append("}\\viewkind4\\f0\\fs22\n");
        List<DocModel.Para> ps = m.paras;
        for (int pi = 0; pi < ps.size(); pi++) {
            DocModel.Para p = ps.get(pi);
            if (p.tableId > 0) {
                // one \trowd per row; cells are the tab-separated parts of the paragraph
                List<List<DocModel.Run>> cells = new ArrayList<>();
                cells.add(new ArrayList<DocModel.Run>());
                for (DocModel.Run r : p.runs) {
                    String[] parts = r.text.split("\t", -1);
                    for (int q = 0; q < parts.length; q++) {
                        if (q > 0) cells.add(new ArrayList<DocModel.Run>());
                        if (parts[q].isEmpty()) continue;
                        DocModel.Run c = r.copyStyle();
                        c.text = parts[q];
                        cells.get(cells.size() - 1).add(c);
                    }
                }
                b.append("\\trowd\\trgaph80");
                int x = 0;
                for (int q = 0; q < cells.size(); q++) {
                    x += (p.colWidths != null && q < p.colWidths.length ? p.colWidths[q] : 100) * 20;
                    b.append("\\clbrdrt\\brdrs\\brdrw10\\clbrdrl\\brdrs\\brdrw10\\clbrdrb\\brdrs\\brdrw10\\clbrdrr\\brdrs\\brdrw10\\cellx").append(x);
                }
                b.append('\n');
                for (List<DocModel.Run> cell : cells) {
                    b.append("\\pard\\intbl ");
                    runs(b, cell, fonts, colors);
                    b.append("\\cell");
                }
                b.append("\\row\n");
                continue;
            }
            if (p.pageBreak) b.append("\\pard\\page\n");
            if (p.image != null && p.image.data != null && ("png".equals(p.image.ext) || "jpg".equals(p.image.ext) || "jpeg".equals(p.image.ext))) {
                b.append("\\pard{\\pict").append("png".equals(p.image.ext) ? "\\pngblip" : "\\jpegblip");
                b.append("\\picwgoal").append(p.image.wPt * 20).append("\\pichgoal").append(p.image.hPt * 20).append('\n');
                final char[] HX = "0123456789abcdef".toCharArray();
                for (int q = 0; q < p.image.data.length; q++) {
                    b.append(HX[(p.image.data[q] >> 4) & 15]).append(HX[p.image.data[q] & 15]);
                    if (q % 40 == 39) b.append('\n');
                }
                b.append("}\\par\n");
                continue;
            }
            b.append("\\pard").append(p.align == DocModel.CENTER ? "\\qc" : p.align == DocModel.RIGHT ? "\\qr" : p.align == DocModel.JUSTIFY ? "\\qj" : "\\ql");
            if (p.indentPt > 0) b.append("\\li").append(Math.round(p.indentPt * 20));
            b.append(' ');
            runs(b, p.runs, fonts, colors);
            b.append("\\par\n");
        }
        b.append('}');
        return b.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    private static void runs(StringBuilder b, List<DocModel.Run> runs, List<String> fonts, List<Integer> colors) {
        for (DocModel.Run r : runs) {
            if (r.text.isEmpty()) continue;
            boolean ext = r.link != null && (r.link.startsWith("http") || r.link.startsWith("mailto:") || r.link.startsWith("tel:"));
            if (ext) b.append("{\\field{\\*\\fldinst{HYPERLINK \"").append(r.link.replace("\"", "").replace("\\", "").replace("{", "").replace("}", "")).append("\"}}{\\fldrslt");
            b.append('{');
            int mark = b.length();
            if (r.font != null && !r.font.isEmpty()) b.append("\\f").append(fonts.indexOf(r.font));
            if (r.sizePt > 0) b.append("\\fs").append(r.sizePt * 2);
            if (r.bold) b.append("\\b");
            if (r.italic) b.append("\\i");
            if (r.underline || ext) b.append("\\ul");
            if (r.strike) b.append("\\strike");
            if (r.script > 0) b.append("\\super");
            else if (r.script < 0) b.append("\\sub");
            if (r.color != 0) b.append("\\cf").append(colors.indexOf(r.color) + 1);
            if (r.highlight != 0) b.append("\\highlight").append(colors.indexOf(r.highlight) + 1);
            if (b.length() > mark) b.append(' ');
            escape(b, r.text);
            b.append('}');
            if (ext) b.append("}}");
        }
    }

    private static void escape(StringBuilder b, String t) {
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '\\' || c == '{' || c == '}') b.append('\\').append(c);
            else if (c == '\t') b.append("\\tab ");
            else if (c == '\n') b.append("\\line ");
            else if (c < 128 && c >= 32) b.append(c);
            else if (c >= 128 || c < 32) {
                if (c < 32) continue;
                b.append("\\u").append((int) (short) c).append('?');
            }
        }
    }
}
