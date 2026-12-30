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

        State copy() {
            State s = new State();
            s.style = style.copyStyle();
            s.align = align;
            s.skip = skip;
            s.dest = dest;
            s.uc = uc;
            s.fontNo = fontNo;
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
                    if (!stack.isEmpty()) cur = stack.pop();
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
                            case "stylesheet": case "info": case "pict": case "header": case "footer": case "headerl": case "headerr": case "footerl": case "footerr":
                            case "footnote": case "object": case "fldinst": case "bkmkstart": case "bkmkend": case "themedata": case "colorschememapping":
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
                            case "par": case "sect": case "line":
                                if (!cur.skip && cur.dest == 0) startPara(out, cur);
                                break;
                            case "row":
                                if (!cur.skip && cur.dest == 0) out.closePara();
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
            if (cur.dest == 0 && !cur.skip) applyFont(cur, fonts, defFont);
        }
        flushBytes(pendingBytes, cp, out, cur);
        DocModel m = out.done();
        // a trailing empty paragraph is usually just the closing \par
        while (m.paras.size() > 1 && m.paras.get(m.paras.size() - 1).runs.isEmpty()) m.paras.remove(m.paras.size() - 1);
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
        for (DocModel.Para p : m.paras) {
            b.append("\\pard").append(p.align == DocModel.CENTER ? "\\qc" : p.align == DocModel.RIGHT ? "\\qr" : p.align == DocModel.JUSTIFY ? "\\qj" : "\\ql");
            b.append(' ');
            for (DocModel.Run r : p.runs) {
                if (r.text.isEmpty()) continue;
                b.append('{');
                int mark = b.length();
                if (r.font != null && !r.font.isEmpty()) b.append("\\f").append(fonts.indexOf(r.font));
                if (r.sizePt > 0) b.append("\\fs").append(r.sizePt * 2);
                if (r.bold) b.append("\\b");
                if (r.italic) b.append("\\i");
                if (r.underline) b.append("\\ul");
                if (r.color != 0) b.append("\\cf").append(colors.indexOf(r.color) + 1);
                if (r.highlight != 0) b.append("\\highlight").append(colors.indexOf(r.highlight) + 1);
                if (b.length() > mark) b.append(' ');
                escape(b, r.text);
                b.append('}');
            }
            b.append("\\par\n");
        }
        b.append('}');
        return b.toString().getBytes(StandardCharsets.ISO_8859_1);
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
