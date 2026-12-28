package com.officelite.app.core;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Turns an A1-style formula text into Excel's binary token form (BIFF8 for .xls, BIFF12 for .xlsb). Returns null when the formula
 * uses something that cannot be written (whole-column references, defined names, array constants, functions that old Excel
 * does not have): the caller then stores the calculated value instead.
 */
final class PtgCompiler {
    interface Ctx {
        /** Index into the file's list of sheet references for a sheet name, or -1 when unknown. */
        int ixti(String sheetName);
    }

    private final Ctx ctx;
    private final boolean b12;
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final String s;
    private int pos;

    private static final class Op {
        String op;       // symbol, "u-", "u+", "(" or a function marker
        int prec;
        String fn;
        int args;
        boolean hadArg;
    }

    private final List<Op> ops = new ArrayList<>();
    private boolean fail, callOpened;

    private PtgCompiler(String f, Ctx ctx, boolean b12) {
        this.s = f;
        this.ctx = ctx;
        this.b12 = b12;
    }

    static byte[] compile(String formula, Ctx ctx, boolean b12) {
        try {
            PtgCompiler c = new PtgCompiler(formula.startsWith("=") ? formula.substring(1) : formula, ctx, b12);
            c.run();
            return c.fail ? null : c.out.toByteArray();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static final java.util.Set<String> RANGE_FNS = new java.util.HashSet<>(java.util.Arrays.asList(
            "SUM", "AVERAGE", "MIN", "MAX", "COUNT", "COUNTA", "COUNTIF", "SUMIF", "VLOOKUP", "HLOOKUP", "LOOKUP", "MATCH", "INDEX", "RANK",
            "ROWS", "COLUMNS", "SUMPRODUCT", "MEDIAN", "STDEV", "VAR", "LARGE", "SMALL", "PRODUCT", "COUNTBLANK", "SUMSQ", "MODE", "STDEVP", "VARP",
            "AND", "OR", "AREAS", "OFFSET", "ROW", "COLUMN", "SUBTOTAL", "TRANSPOSE", "FREQUENCY", "ISREF", "INDIRECT"));

    private void emit(int b) {
        out.write(b);
    }

    private void emit16(int v) {
        out.write(v & 0xFF);
        out.write((v >> 8) & 0xFF);
    }

    private void emit32(long v) {
        for (int i = 0; i < 4; i++) out.write((int) (v >> (8 * i)) & 0xFF);
    }

    private void run() {
        // state: expecting an operand (true) or an operator (false)
        boolean operand = true;
        while (true) {
            skipWs();
            if (pos >= s.length()) break;
            char ch = s.charAt(pos);
            if (operand) {
                if (ch == '-' || ch == '+') {
                    pos++;
                    push(ch == '-' ? "u-" : "u+", 8);
                    continue;
                }
                if (ch == '(') {
                    pos++;
                    Op o = new Op();
                    o.op = "(";
                    ops.add(o);
                    continue;
                }
                if (ch == ')') { // empty argument list "F()" or a missing last argument
                    Op top = ops.isEmpty() ? null : ops.get(ops.size() - 1);
                    if (top != null && top.fn != null && !top.hadArg && top.args == 0) {
                        pos++;
                        finishCall(true);
                        operand = false;
                        continue;
                    }
                    if (top != null && top.fn != null) { // F(a,) : missing argument
                        emit(0x16);
                        pos++;
                        top.args++;
                        finishCall(false);
                        operand = false;
                        continue;
                    }
                    fail = true;
                    return;
                }
                if (ch == ',') { // missing argument: F(,x)
                    Op top = ops.isEmpty() ? null : ops.get(ops.size() - 1);
                    if (top == null || top.fn == null) {
                        fail = true;
                        return;
                    }
                    emit(0x16);
                    top.args++;
                    top.hadArg = true;
                    pos++;
                    continue;
                }
                callOpened = false;
                if (!readOperand()) {
                    fail = true;
                    return;
                }
                operand = callOpened; // after "F(" the first argument follows
            } else {
                if (ch == ')') {
                    pos++;
                    popToParen();
                    if (fail) return;
                    Op o = ops.remove(ops.size() - 1);
                    if (o.fn != null) {
                        o.args++;
                        ops.add(o);
                        finishCall(false);
                    } else {
                        emit(0x15); // PtgParen
                    }
                    continue;
                }
                if (ch == ',') {
                    popToParen();
                    if (fail) return;
                    Op top = ops.get(ops.size() - 1);
                    if (top.fn == null) { // union operator: not supported
                        fail = true;
                        return;
                    }
                    top.args++;
                    pos++;
                    operand = true;
                    continue;
                }
                if (ch == '%') {
                    pos++;
                    popWhile(7);
                    emit(0x14);
                    continue;
                }
                String op = readOperator();
                if (op == null) {
                    fail = true;
                    return;
                }
                push(op, prec(op));
                operand = true;
            }
        }
        if (operand && !(out.size() == 0 && false)) {
            fail = true;
            return;
        }
        while (!ops.isEmpty()) {
            Op o = ops.remove(ops.size() - 1);
            if (o.op != null && (o.op.equals("(") || o.fn != null)) {
                fail = true;
                return;
            }
            emitOp(o);
        }
    }

    private void skipWs() {
        while (pos < s.length() && (s.charAt(pos) == ' ' || s.charAt(pos) == '\t')) pos++;
    }

    private static int prec(String op) {
        switch (op) {
            case ":": return 9;
            case "^": return 6;
            case "*": case "/": return 5;
            case "+": case "-": return 4;
            case "&": return 3;
            default: return 2; // comparisons
        }
    }

    private void push(String op, int prec) {
        // unary operators are right-associative and do not pop anything while waiting for their operand
        if (!op.startsWith("u")) popWhile(prec);
        Op o = new Op();
        o.op = op;
        o.prec = prec;
        ops.add(o);
    }

    private void popWhile(int prec) {
        while (!ops.isEmpty()) {
            Op top = ops.get(ops.size() - 1);
            if (top.op.equals("(") || top.fn != null || top.prec < prec) break;
            ops.remove(ops.size() - 1);
            emitOp(top);
        }
    }

    private void popToParen() {
        while (!ops.isEmpty()) {
            Op top = ops.get(ops.size() - 1);
            if (top.op.equals("(") || top.fn != null) return;
            ops.remove(ops.size() - 1);
            emitOp(top);
        }
        fail = true;
    }

    private void emitOp(Op o) {
        switch (o.op) {
            case "u-": emit(0x13); break;
            case "u+": emit(0x12); break;
            case "+": emit(0x03); break;
            case "-": emit(0x04); break;
            case "*": emit(0x05); break;
            case "/": emit(0x06); break;
            case "^": emit(0x07); break;
            case "&": emit(0x08); break;
            case "<": emit(0x09); break;
            case "<=": emit(0x0A); break;
            case "=": emit(0x0B); break;
            case ">=": emit(0x0C); break;
            case ">": emit(0x0D); break;
            case "<>": emit(0x0E); break;
            case ":": emit(0x11); break;
            default: fail = true;
        }
    }

    private String readOperator() {
        char ch = s.charAt(pos);
        if (ch == '<' || ch == '>') {
            if (pos + 1 < s.length()) {
                char n = s.charAt(pos + 1);
                if (ch == '<' && (n == '=' || n == '>') || ch == '>' && n == '=') {
                    pos += 2;
                    return "" + ch + n;
                }
            }
            pos++;
            return "" + ch;
        }
        if ("+-*/^&=:".indexOf(ch) >= 0) {
            pos++;
            return "" + ch;
        }
        return null;
    }

    private void finishCall(boolean emptyCall) {
        Op o = ops.remove(ops.size() - 1);
        int n = emptyCall ? 0 : o.args;
        int id = XlsReader.fnId(o.fn);
        if (id < 0) {
            fail = true;
            return;
        }
        if (XlsReader.FIXED[id] >= 0 && XlsReader.FIXED[id] == n) {
            emit(0x41);
            emit16(id);
        } else {
            emit(0x42);
            emit(n);
            emit16(id);
        }
    }

    private boolean readOperand() {
        char ch = s.charAt(pos);
        if (ch == '"') {
            StringBuilder sb = new StringBuilder();
            int i = pos + 1;
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == '"') {
                    if (i + 1 < s.length() && s.charAt(i + 1) == '"') {
                        sb.append('"');
                        i += 2;
                        continue;
                    }
                    break;
                }
                sb.append(c);
                i++;
            }
            if (i >= s.length() || sb.length() > 255) return false;
            pos = i + 1;
            boolean wide = false;
            for (int k = 0; k < sb.length(); k++) if (sb.charAt(k) > 0xFF) wide = true;
            emit(0x17);
            if (b12) {
                emit16(sb.length());
                for (int k = 0; k < sb.length(); k++) emit16(sb.charAt(k));
            } else {
                emit(sb.length());
                emit(wide ? 1 : 0);
                for (int k = 0; k < sb.length(); k++) {
                    if (wide) emit16(sb.charAt(k));
                    else emit(sb.charAt(k));
                }
            }
            return true;
        }
        if (ch == '#') {
            String[] names = {"#NULL!", "#DIV/0!", "#VALUE!", "#REF!", "#NAME?", "#NUM!", "#N/A"};
            int[] codes = {0x00, 0x07, 0x0F, 0x17, 0x1D, 0x24, 0x2A};
            for (int k = 0; k < names.length; k++) {
                if (s.regionMatches(true, pos, names[k], 0, names[k].length())) {
                    pos += names[k].length();
                    emit(0x1C);
                    emit(codes[k]);
                    return true;
                }
            }
            return false;
        }
        if (Character.isDigit(ch) || ch == '.') {
            int i = pos;
            while (i < s.length() && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.')) i++;
            if (i < s.length() && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
                int j = i + 1;
                if (j < s.length() && (s.charAt(j) == '+' || s.charAt(j) == '-')) j++;
                if (j < s.length() && Character.isDigit(s.charAt(j))) {
                    while (j < s.length() && Character.isDigit(s.charAt(j))) j++;
                    i = j;
                }
            }
            String num = s.substring(pos, i);
            // a row-only range like 1:3 is not supported
            if (i < s.length() && s.charAt(i) == ':' ) return false;
            double v;
            try {
                v = Double.parseDouble(num);
            } catch (NumberFormatException e) {
                return false;
            }
            pos = i;
            if (v == Math.rint(v) && v >= 0 && v <= 65535 && !num.contains(".") && !num.toLowerCase(Locale.ROOT).contains("e")) {
                emit(0x1E);
                emit16((int) v);
            } else {
                emit(0x1F);
                long bits = Double.doubleToLongBits(v);
                for (int k = 0; k < 8; k++) emit((int) (bits >> (8 * k)) & 0xFF);
            }
            return true;
        }
        // reference, function or name
        int start = pos;
        String sheet = null;
        if (ch == '\'') {
            int i = pos + 1;
            StringBuilder sb = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == '\'') {
                    if (i + 1 < s.length() && s.charAt(i + 1) == '\'') {
                        sb.append('\'');
                        i += 2;
                        continue;
                    }
                    break;
                }
                sb.append(c);
                i++;
            }
            if (i + 1 >= s.length() || s.charAt(i + 1) != '!') return false;
            sheet = sb.toString();
            pos = i + 2;
        } else if (Character.isLetter(ch) || ch == '_' || ch == '$') {
            int i = pos;
            while (i < s.length() && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '_' || s.charAt(i) == '.' || s.charAt(i) == '$')) i++;
            if (i < s.length() && s.charAt(i) == '!') {
                sheet = s.substring(pos, i);
                pos = i + 1;
            } else if (i < s.length() && s.charAt(i) == '(') {
                String name = s.substring(pos, i);
                if (XlsReader.fnId(name) < 0) return false;
                pos = i + 1;
                Op o = new Op();
                o.op = "(";
                o.fn = name.toUpperCase(Locale.ROOT);
                ops.add(o);
                // a call with no arguments: the ')' is handled by the caller as an empty operand
                skipWs();
                if (pos < s.length() && s.charAt(pos) == ')') {
                    pos++;
                    finishCall(true);
                } else {
                    o.hadArg = true;
                    callOpened = true;
                }
                return true;
            } else {
                String word = s.substring(pos, i);
                if (word.equalsIgnoreCase("TRUE") || word.equalsIgnoreCase("FALSE")) {
                    pos = i;
                    emit(0x1D);
                    emit(word.equalsIgnoreCase("TRUE") ? 1 : 0);
                    return true;
                }
            }
        }
        // cell or area
        int[] a = cellRef();
        if (a == null) {
            pos = start;
            return false;
        }
        int[] b = null;
        skipWs();
        if (pos < s.length() && s.charAt(pos) == ':') {
            int save = pos;
            pos++;
            b = cellRef();
            if (b == null) {
                pos = save;
            }
        }
        boolean inRangeFn = !ops.isEmpty() && ops.get(ops.size() - 1).fn != null && RANGE_FNS.contains(ops.get(ops.size() - 1).fn);
        return writeRef(sheet, a, b, inRangeFn);
    }

    /** {row, col, rowAbs, colAbs} or null. */
    private int[] cellRef() {
        int i = pos;
        boolean colAbs = false, rowAbs = false;
        if (i < s.length() && s.charAt(i) == '$') {
            colAbs = true;
            i++;
        }
        int cs = i;
        while (i < s.length() && Character.isLetter(s.charAt(i)) && i - cs < 3) i++;
        if (i == cs) return null;
        String letters = s.substring(cs, i);
        if (i < s.length() && s.charAt(i) == '$') {
            rowAbs = true;
            i++;
        }
        int ds = i;
        while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
        if (i == ds) return null;
        if (i < s.length() && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '_' || s.charAt(i) == '(')) return null;
        int col = 0;
        for (int k = 0; k < letters.length(); k++) col = col * 26 + (Character.toUpperCase(letters.charAt(k)) - 'A' + 1);
        int row;
        try {
            row = Integer.parseInt(s.substring(ds, i));
        } catch (NumberFormatException e) {
            return null;
        }
        if (row < 1) return null;
        pos = i;
        return new int[]{row - 1, col - 1, rowAbs ? 1 : 0, colAbs ? 1 : 0};
    }

    private boolean writeRef(String sheet, int[] a, int[] b, boolean refClass) {
        int maxRow = b12 ? 1048575 : 65535, maxCol = b12 ? 16383 : 255;
        int[][] pts = b == null ? new int[][]{a} : new int[][]{a, b};
        for (int[] p : pts) if (p[0] > maxRow || p[1] > maxCol) return false;
        int ix = -1;
        if (sheet != null) {
            ix = ctx.ixti(sheet);
            if (ix < 0) return false;
        }
        // token classes: reference 0x20, value 0x40 (single cells outside range-taking functions), ranges are reference class
        if (b == null) {
            emit((sheet == null ? 0x04 : 0x1A) | (refClass ? 0x20 : 0x40));
            if (sheet != null) emit16(ix);
            ref(a);
        } else {
            emit((sheet == null ? 0x05 : 0x1B) | 0x20);
            if (sheet != null) emit16(ix);
            int r0 = Math.min(a[0], b[0]), r1 = Math.max(a[0], b[0]), c0 = Math.min(a[1], b[1]), c1 = Math.max(a[1], b[1]);
            int ra0 = a[0] <= b[0] ? a[2] : b[2], ra1 = a[0] <= b[0] ? b[2] : a[2];
            int ca0 = a[1] <= b[1] ? a[3] : b[3], ca1 = a[1] <= b[1] ? b[3] : a[3];
            if (b12) {
                emit32(r0);
                emit32(r1);
                emit16(c0 | (ca0 == 0 ? 0x4000 : 0) | (ra0 == 0 ? 0x8000 : 0));
                emit16(c1 | (ca1 == 0 ? 0x4000 : 0) | (ra1 == 0 ? 0x8000 : 0));
            } else {
                emit16(r0);
                emit16(r1);
                emit16(c0 | (ca0 == 0 ? 0x4000 : 0) | (ra0 == 0 ? 0x8000 : 0));
                emit16(c1 | (ca1 == 0 ? 0x4000 : 0) | (ra1 == 0 ? 0x8000 : 0));
            }
        }
        return true;
    }

    private void ref(int[] a) {
        int cw = a[1] | (a[3] == 0 ? 0x4000 : 0) | (a[2] == 0 ? 0x8000 : 0);
        if (b12) emit32(a[0]);
        else emit16(a[0]);
        emit16(cw);
    }
}
