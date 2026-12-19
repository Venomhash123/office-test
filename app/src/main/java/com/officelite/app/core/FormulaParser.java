package com.officelite.app.core;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses formula text (without the leading '=') into an expression tree. */
public final class FormulaParser {
    private FormulaParser() {
    }

    public abstract static class Node {
    }

    public static final class Num extends Node {
        public final double v;

        Num(double v) {
            this.v = v;
        }
    }

    public static final class Str extends Node {
        public final String v;

        Str(String v) {
            this.v = v;
        }
    }

    public static final class Bool extends Node {
        public final boolean v;

        Bool(boolean v) {
            this.v = v;
        }
    }

    public static final class ErrLit extends Node {
        public final String code;

        ErrLit(String code) {
            this.code = code;
        }
    }

    /** An omitted argument, as in IF(A1,,2). */
    public static final class Missing extends Node {
    }

    public static final class ArrLit extends Node {
        public final Node[][] rows;

        ArrLit(Node[][] rows) {
            this.rows = rows;
        }
    }

    public static final int END = Integer.MAX_VALUE;

    /** A cell (r0 == r1, c0 == c1, single = true) or a block; END marks "to the last row / column". */
    public static final class Ref extends Node {
        public final String sheet;
        public final int r0, c0, r1, c1;
        public final boolean single;

        Ref(String sheet, int r0, int c0, int r1, int c1, boolean single) {
            this.sheet = sheet;
            this.r0 = r0;
            this.c0 = c0;
            this.r1 = r1;
            this.c1 = c1;
            this.single = single;
        }
    }

    public static final class Name extends Node {
        public final String name;

        Name(String name) {
            this.name = name;
        }
    }

    public static final class Unary extends Node {
        public final char op; // '-', '+', '%', '@', '#'
        public final Node a;

        Unary(char op, Node a) {
            this.op = op;
            this.a = a;
        }
    }

    public static final class Binary extends Node {
        public final String op;
        public final Node a, b;

        Binary(String op, Node a, Node b) {
            this.op = op;
            this.a = a;
            this.b = b;
        }
    }

    /** a:b where a and b are references produced by expressions. */
    public static final class RangeOp extends Node {
        public final Node a, b;

        RangeOp(Node a, Node b) {
            this.a = a;
            this.b = b;
        }
    }

    /** name(args) or expr(args) (callee != null). */
    public static final class Call extends Node {
        public final String name;
        public final Node callee;
        public final Node[] args;

        Call(String name, Node callee, Node[] args) {
            this.name = name;
            this.callee = callee;
            this.args = args;
        }
    }

    public static final class ParseError extends RuntimeException {
        ParseError(String m) {
            super(m);
        }
    }

    /** "$AB$12" / "ab12" -> {column, row (1-based)} or null. */
    static int[] cellOf(String w) {
        int n = w.length(), i = 0;
        if (i < n && w.charAt(i) == '$') i++;
        int ls = i;
        while (i < n && i - ls < 4 && isAsciiLetter(w.charAt(i))) i++;
        int letters = i - ls;
        if (letters < 1 || letters > 3) return null;
        int le = i;
        if (i < n && w.charAt(i) == '$') i++;
        int ds = i;
        while (i < n && w.charAt(i) >= '0' && w.charAt(i) <= '9') i++;
        if (i != n || i == ds) return null;
        int col = Sheet.lettersToCol(w.substring(ls, le).toUpperCase());
        return new int[]{col, Integer.parseInt(w.substring(ds))};
    }

    /** "$AB" / "ab" -> column index, or -1. */
    static int colOnly(String w) {
        int n = w.length(), i = 0;
        if (i < n && w.charAt(i) == '$') i++;
        int ls = i;
        while (i < n && isAsciiLetter(w.charAt(i))) i++;
        if (i != n || i - ls < 1 || i - ls > 3) return -1;
        return Sheet.lettersToCol(w.substring(ls).toUpperCase());
    }

    private static boolean isAsciiLetter(char ch) {
        return (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z');
    }

    /** "$3:$7" at pos (not followed by a word character or '(') -> {a, b, endPos}, else null. */
    static int[] rowsAt(String s, int pos) {
        int n = s.length(), i = pos;
        if (i < n && s.charAt(i) == '$') i++;
        int d1 = i;
        while (i < n && s.charAt(i) >= '0' && s.charAt(i) <= '9') i++;
        if (i == d1 || i >= n || s.charAt(i) != ':') return null;
        int a = parseSmall(s, d1, i);
        i++;
        if (i < n && s.charAt(i) == '$') i++;
        int d2 = i;
        while (i < n && s.charAt(i) >= '0' && s.charAt(i) <= '9') i++;
        if (i == d2) return null;
        if (i < n) {
            char nx = s.charAt(i);
            if (isAsciiLetter(nx) || (nx >= '0' && nx <= '9') || nx == '_' || nx == '.' || nx == '(') return null;
        }
        return new int[]{a, parseSmall(s, d2, i), i};
    }

    private static int parseSmall(String s, int from, int to) {
        if (to - from > 9) throw new ParseError("bad row");
        return Integer.parseInt(s.substring(from, to));
    }

    /** End index of a number literal starting at pos (digits, optional fraction and exponent), or pos if none. */
    static int numberEnd(String s, int pos) {
        int n = s.length(), i = pos;
        boolean digits = false;
        while (i < n && s.charAt(i) >= '0' && s.charAt(i) <= '9') {
            i++;
            digits = true;
        }
        if (i < n && s.charAt(i) == '.') {
            int j = i + 1;
            boolean frac = false;
            while (j < n && s.charAt(j) >= '0' && s.charAt(j) <= '9') {
                j++;
                frac = true;
            }
            if (digits || frac) {
                i = j;
                digits = true;
            }
        }
        if (!digits) return pos;
        if (i < n && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
            int j = i + 1;
            if (j < n && (s.charAt(j) == '+' || s.charAt(j) == '-')) j++;
            int ds = j;
            while (j < n && s.charAt(j) >= '0' && s.charAt(j) <= '9') j++;
            if (j > ds) i = j;
        }
        return i;
    }

    private static final Pattern CELL = Pattern.compile("^(\\$?)([A-Za-z]{1,3})(\\$?)([0-9]+)$");
    private static final Pattern COLW = Pattern.compile("^(\\$?)([A-Za-z]{1,3})$");
    private static final Pattern NUMBER = Pattern.compile("^(?:[0-9]+\\.?[0-9]*|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?");
    private static final Pattern ROWS = Pattern.compile("^\\$?([0-9]+):\\$?([0-9]+)(?![A-Za-z0-9_.(])");
    private static final String[] ERRORS = {"#NULL!", "#DIV/0!", "#VALUE!", "#REF!", "#NAME?", "#NUM!", "#N/A",
            "#SPILL!", "#CALC!", "#CIRCULAR!", "#ERROR!"};

    public static Node parse(String body) {
        P p = new P(body);
        p.ws();
        if (p.atEnd()) throw new ParseError("empty");
        Node n = p.comparison();
        p.ws();
        if (!p.atEnd()) throw new ParseError("unexpected " + p.peek());
        return n;
    }

    private static boolean wordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '.' || c == '$' || c == '\\' || c > 127;
    }

    private static final class P {
        final String s;
        int pos;

        P(String s) {
            this.s = s;
        }

        boolean atEnd() {
            return pos >= s.length();
        }

        char peek() {
            return pos < s.length() ? s.charAt(pos) : '\0';
        }

        void ws() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) pos++;
        }

        boolean eat(char c) {
            ws();
            if (peek() == c) {
                pos++;
                return true;
            }
            return false;
        }

        void expect(char c) {
            if (!eat(c)) throw new ParseError("expected " + c);
        }

        Node comparison() {
            Node a = concat();
            while (true) {
                ws();
                String op = null;
                if (s.startsWith("<>", pos)) op = "<>";
                else if (s.startsWith("<=", pos)) op = "<=";
                else if (s.startsWith(">=", pos)) op = ">=";
                else if (peek() == '<') op = "<";
                else if (peek() == '>') op = ">";
                else if (peek() == '=') op = "=";
                if (op == null) return a;
                pos += op.length();
                a = new Binary(op, a, concat());
            }
        }

        Node concat() {
            Node a = additive();
            while (true) {
                ws();
                if (peek() != '&') return a;
                pos++;
                a = new Binary("&", a, additive());
            }
        }

        Node additive() {
            Node a = term();
            while (true) {
                ws();
                char c = peek();
                if (c != '+' && c != '-') return a;
                pos++;
                a = new Binary(String.valueOf(c), a, term());
            }
        }

        Node term() {
            Node a = power();
            while (true) {
                ws();
                char c = peek();
                if (c != '*' && c != '/') return a;
                pos++;
                a = new Binary(String.valueOf(c), a, power());
            }
        }

        Node power() {
            Node a = unary();
            while (true) {
                ws();
                if (peek() != '^') return a;
                pos++;
                a = new Binary("^", a, unary());
            }
        }

        Node unary() {
            ws();
            char c = peek();
            if (c == '-' || c == '+') {
                pos++;
                return new Unary(c, unary());
            }
            if (c == '@') {
                pos++;
                return new Unary('@', unary());
            }
            return postfix();
        }

        Node postfix() {
            Node a = primary();
            while (true) {
                ws();
                char c = peek();
                if (c == '%') {
                    pos++;
                    a = new Unary('%', a);
                } else if (c == '#' && a instanceof Ref
                        && !(pos + 1 < s.length() && Character.isLetter(s.charAt(pos + 1)))) {
                    pos++;
                    a = new Unary('#', a);
                } else if (c == '(' && (a instanceof ParenMark || a instanceof Call)) {
                    // immediate invocation: (LAMBDA(x,x+1))(2) or LAMBDA(x,x+1)(2)
                    pos++;
                    a = new Call(null, a instanceof ParenMark ? ((ParenMark) a).inner : a, args());
                } else {
                    return a;
                }
            }
        }

        Node[] args() {
            List<Node> out = new ArrayList<>();
            ws();
            if (peek() == ')') {
                pos++;
                return new Node[0];
            }
            while (true) {
                ws();
                if (peek() == ',' || peek() == ')') out.add(new Missing());
                else out.add(comparison());
                ws();
                if (peek() == ',') {
                    pos++;
                    continue;
                }
                expect(')');
                return out.toArray(new Node[0]);
            }
        }

        Node primary() {
            ws();
            if (atEnd()) throw new ParseError("unexpected end");
            char c = peek();
            if (c == '(') {
                pos++;
                Node inner = comparison();
                expect(')');
                return new ParenMark(inner);
            }
            if (c == '"') return new Str(string());
            if (c == '{') return arrayLiteral();
            if (c == '#') {
                for (String e : ERRORS) {
                    if (s.regionMatches(true, pos, e, 0, e.length())) {
                        pos += e.length();
                        return new ErrLit(e);
                    }
                }
                throw new ParseError("bad error literal");
            }
            if (c == '\'') {
                String sheet = quotedSheet();
                return refAfterSheet(sheet);
            }
            if ((c >= '0' && c <= '9') || c == '$') {
                int[] rr = rowsAt(s, pos);
                if (rr != null) {
                    pos = rr[2];
                    int a = rr[0] - 1, b = rr[1] - 1;
                    if (a < 0 || b < 0) throw new ParseError("bad row");
                    return new Ref(null, Math.min(a, b), 0, Math.max(a, b), END, false);
                }
            }
            if ((c >= '0' && c <= '9') || c == '.') {
                int e = numberEnd(s, pos);
                if (e > pos) {
                    double v = Double.parseDouble(s.substring(pos, e));
                    pos = e;
                    return new Num(v);
                }
            }
            if (Character.isLetter(c) || c == '_' || c == '$' || c == '\\' || c > 127) return word();
            throw new ParseError("unexpected " + c);
        }

        String string() {
            pos++;
            StringBuilder sb = new StringBuilder();
            while (true) {
                if (atEnd()) throw new ParseError("unterminated string");
                char c = s.charAt(pos++);
                if (c == '"') {
                    if (peek() == '"') {
                        sb.append('"');
                        pos++;
                        continue;
                    }
                    return sb.toString();
                }
                sb.append(c);
            }
        }

        String quotedSheet() {
            pos++;
            StringBuilder sb = new StringBuilder();
            while (true) {
                if (atEnd()) throw new ParseError("unterminated sheet name");
                char c = s.charAt(pos++);
                if (c == '\'') {
                    if (peek() == '\'') {
                        sb.append('\'');
                        pos++;
                        continue;
                    }
                    break;
                }
                sb.append(c);
            }
            if (peek() != '!') throw new ParseError("expected !");
            pos++;
            return sb.toString();
        }

        Node arrayLiteral() {
            pos++;
            List<List<Node>> rows = new ArrayList<>();
            List<Node> row = new ArrayList<>();
            while (true) {
                row.add(comparison());
                ws();
                char c = peek();
                if (c == ',') {
                    pos++;
                } else if (c == ';') {
                    pos++;
                    rows.add(row);
                    row = new ArrayList<>();
                } else if (c == '}') {
                    pos++;
                    rows.add(row);
                    break;
                } else {
                    throw new ParseError("bad array constant");
                }
            }
            int w = rows.get(0).size();
            Node[][] out = new Node[rows.size()][];
            for (int i = 0; i < out.length; i++) {
                if (rows.get(i).size() != w) throw new ParseError("ragged array constant");
                out[i] = rows.get(i).toArray(new Node[0]);
            }
            return new ArrLit(out);
        }

        String readWord() {
            int st = pos;
            while (pos < s.length() && wordChar(s.charAt(pos))) pos++;
            return s.substring(st, pos);
        }

        Node word() {
            int start = pos;
            String w = readWord();
            if (peek() == '!') {
                pos++;
                return refAfterSheet(w);
            }
            // function call?
            int save = pos;
            ws();
            if (peek() == '(' && cellOf(w) == null) {
                pos++;
                String name = normalizeFunctionName(w);
                return new Call(name, null, args());
            }
            pos = save;
            return refOrName(null, w, start);
        }

        Node refAfterSheet(String sheet) {
            ws();
            int start = pos;
            char c0 = pos < s.length() ? s.charAt(pos) : ' ';
            if ((c0 >= '0' && c0 <= '9') || c0 == '$') {
                int[] rr = rowsAt(s, pos);
                if (rr != null) {
                    pos = rr[2];
                    int a = rr[0] - 1, b = rr[1] - 1;
                    return new Ref(sheet, Math.min(a, b), 0, Math.max(a, b), END, false);
                }
            }
            String w = readWord();
            if (w.isEmpty()) throw new ParseError("bad reference");
            return refOrName(sheet, w, start);
        }

        Node refOrName(String sheet, String w, int start) {
            int[] cm = cellOf(w);
            if (cm != null) {
                int col = cm[0];
                int row = cm[1] - 1;
                if (row < 0) throw new ParseError("bad row");
                if (peek() == ':') {
                    int save = pos;
                    pos++;
                    int st2 = pos;
                    String w2 = readWord();
                    int[] cm2 = cellOf(w2);
                    if (cm2 != null) {
                        int c2 = cm2[0];
                        int r2 = cm2[1] - 1;
                        return new Ref(sheet, Math.min(row, r2), Math.min(col, c2), Math.max(row, r2),
                                Math.max(col, c2), false);
                    }
                    // A1:INDEX(...) and friends: reference-producing expression
                    pos = st2;
                    Node b = rangeEnd();
                    if (b != null) return new RangeOp(new Ref(sheet, row, col, row, col, true), b);
                    pos = save;
                }
                return new Ref(sheet, row, col, row, col, true);
            }
            int colA = colOnly(w);
            if (colA >= 0 && peek() == ':') {
                int save = pos;
                pos++;
                String w2 = readWord();
                int colB = colOnly(w2);
                if (colB >= 0) {
                    int ca = colA;
                    int cb = colB;
                    return new Ref(sheet, 0, Math.min(ca, cb), END, Math.max(ca, cb), false);
                }
                pos = save;
            }
            if (sheet != null) throw new ParseError("bad reference after sheet name");
            if (w.equalsIgnoreCase("TRUE")) return new Bool(true);
            if (w.equalsIgnoreCase("FALSE")) return new Bool(false);
            return new Name(w);
        }

        Node rangeEnd() {
            ws();
            char c = peek();
            if (!Character.isLetter(c)) return null;
            String w = readWord();
            ws();
            if (peek() != '(') return null;
            pos++;
            return new Call(normalizeFunctionName(w), null, args());
        }
    }

    /** Wrapper that remembers a parenthesised sub-expression (so "(f)(x)" is an invocation). */
    static final class ParenMark extends Node {
        final Node inner;

        ParenMark(Node inner) {
            this.inner = inner;
        }
    }

    /** Removes the prefixes Excel files put on newer functions. */
    public static String normalizeFunctionName(String w) {
        String u = w.toUpperCase();
        if (u.startsWith("_XLFN._XLWS.")) u = u.substring(12);
        else if (u.startsWith("_XLFN.")) u = u.substring(6);
        return u;
    }

    /** Removes ParenMark wrappers so the evaluator sees a plain tree. */
    public static Node strip(Node n) {
        if (n instanceof ParenMark) return strip(((ParenMark) n).inner);
        if (n instanceof Unary) return new Unary(((Unary) n).op, strip(((Unary) n).a));
        if (n instanceof Binary) return new Binary(((Binary) n).op, strip(((Binary) n).a), strip(((Binary) n).b));
        if (n instanceof RangeOp) return new RangeOp(strip(((RangeOp) n).a), strip(((RangeOp) n).b));
        if (n instanceof Call) {
            Call c = (Call) n;
            Node[] a = new Node[c.args.length];
            for (int i = 0; i < a.length; i++) a[i] = strip(c.args[i]);
            return new Call(c.name, c.callee == null ? null : strip(c.callee), a);
        }
        if (n instanceof ArrLit) {
            Node[][] r = ((ArrLit) n).rows;
            Node[][] o = new Node[r.length][];
            for (int i = 0; i < r.length; i++) {
                o[i] = new Node[r[i].length];
                for (int j = 0; j < r[i].length; j++) o[i][j] = strip(r[i][j]);
            }
            return new ArrLit(o);
        }
        return n;
    }

    /** Parses and returns a tree free of ParenMark nodes. */
    public static Node parseClean(String body) {
        return strip(parse(body));
    }
}
