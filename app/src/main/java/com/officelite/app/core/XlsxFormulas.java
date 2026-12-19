package com.officelite.app.core;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Converts formula text between OfficeLite and the xlsx file conventions (_xlfn. / _xlws. / _xlpm. prefixes). */
final class XlsxFormulas {
    private XlsxFormulas() {
    }

    private static final Set<String> XLFN = new HashSet<>(Arrays.asList(
            "XLOOKUP", "XMATCH", "IFS", "SWITCH", "CONCAT", "TEXTJOIN", "MAXIFS", "MINIFS", "UNIQUE", "SORTBY",
            "SEQUENCE", "RANDARRAY", "LET", "LAMBDA", "MAP", "REDUCE", "SCAN", "BYROW", "BYCOL", "MAKEARRAY",
            "HSTACK", "VSTACK", "TOCOL", "TOROW", "TAKE", "DROP", "CHOOSECOLS", "CHOOSEROWS", "TEXTBEFORE",
            "TEXTAFTER", "ISFORMULA", "FORMULATEXT", "DAYS", "ISOWEEKNUM", "XOR", "IFNA", "SHEET", "SHEETS",
            "NUMBERVALUE", "UNICHAR", "UNICODE", "STDEV.S", "STDEV.P", "VAR.S", "VAR.P", "RANK.EQ", "RANK.AVG",
            "MODE.SNGL", "PERCENTILE.INC", "QUARTILE.INC", "CEILING.MATH", "FLOOR.MATH"));
    private static final Set<String> XLWS = new HashSet<>(Arrays.asList("FILTER", "SORT"));

    private static final Pattern PREFIX = Pattern.compile("_xl(?:fn|ws|pm)\\.", Pattern.CASE_INSENSITIVE);
    private static final Pattern IDENT = Pattern.compile("[A-Za-z_\\\\][A-Za-z0-9_.]*");

    /** File text -> internal text. */
    static String fromFile(String f) {
        if (f == null) return null;
        String prev;
        do {
            prev = f;
            f = PREFIX.matcher(f).replaceAll("");
        } while (!f.equals(prev));
        return f.trim();
    }

    /** Internal text (no leading '=') -> file text. */
    static String toFile(String f) {
        if (f == null || f.isEmpty()) return f;
        Set<String> params = new HashSet<>();
        String up = f.toUpperCase(Locale.ROOT);
        if (up.contains("LET(") || up.contains("LAMBDA(")) {
            try {
                collectParams(FormulaParser.parseClean(f), params);
            } catch (RuntimeException ignored) {
                // leave parameters unprefixed
            }
        }
        StringBuilder out = new StringBuilder(f.length() + 16);
        int i = 0, n = f.length();
        while (i < n) {
            char ch = f.charAt(i);
            if (ch == '"' || ch == '\'') {
                int j = i + 1;
                while (j < n) {
                    if (f.charAt(j) == ch) {
                        if (j + 1 < n && f.charAt(j + 1) == ch) {
                            j += 2;
                            continue;
                        }
                        break;
                    }
                    j++;
                }
                j = Math.min(n, j + 1);
                out.append(f, i, j);
                i = j;
                continue;
            }
            if (Character.isLetter(ch) || ch == '_') {
                Matcher m = IDENT.matcher(f);
                m.region(i, n);
                if (m.lookingAt()) {
                    String id = m.group();
                    int end = m.end();
                    boolean call = end < n && f.charAt(end) == '(';
                    String u = id.toUpperCase(Locale.ROOT);
                    boolean afterBang = i > 0 && (f.charAt(i - 1) == '!' || f.charAt(i - 1) == '$');
                    if (!afterBang) {
                        if (call && XLWS.contains(u)) out.append("_xlfn._xlws.");
                        else if (call && XLFN.contains(u)) out.append("_xlfn.");
                        else if (params.contains(u) && (!call || !XLFN.contains(u))) out.append("_xlpm.");
                    }
                    out.append(id);
                    i = end;
                    continue;
                }
            }
            if (Character.isDigit(ch)) { // number such as 1E5 or a cell ref's row: copy the whole token
                int j = i;
                while (j < n && (Character.isLetterOrDigit(f.charAt(j)) || f.charAt(j) == '.')) j++;
                out.append(f, i, j);
                i = j;
                continue;
            }
            out.append(ch);
            i++;
        }
        return out.toString();
    }

    private static void collectParams(FormulaParser.Node n, Set<String> out) {
        if (n == null) return;
        if (n instanceof FormulaParser.Call) {
            FormulaParser.Call c = (FormulaParser.Call) n;
            if (c.callee == null && c.name.equals("LET")) {
                for (int i = 0; i + 1 < c.args.length; i += 2) addName(c.args[i], out);
            } else if (c.callee == null && c.name.equals("LAMBDA")) {
                for (int i = 0; i + 1 < c.args.length; i++) addName(c.args[i], out);
            }
            collectParams(c.callee, out);
            for (FormulaParser.Node a : c.args) collectParams(a, out);
        } else if (n instanceof FormulaParser.Unary) {
            collectParams(((FormulaParser.Unary) n).a, out);
        } else if (n instanceof FormulaParser.Binary) {
            collectParams(((FormulaParser.Binary) n).a, out);
            collectParams(((FormulaParser.Binary) n).b, out);
        } else if (n instanceof FormulaParser.RangeOp) {
            collectParams(((FormulaParser.RangeOp) n).a, out);
            collectParams(((FormulaParser.RangeOp) n).b, out);
        } else if (n instanceof FormulaParser.ArrLit) {
            for (FormulaParser.Node[] row : ((FormulaParser.ArrLit) n).rows) for (FormulaParser.Node x : row) collectParams(x, out);
        }
    }

    private static void addName(FormulaParser.Node n, Set<String> out) {
        if (n instanceof FormulaParser.Name) out.add(((FormulaParser.Name) n).name.toUpperCase(Locale.ROOT));
    }
}
