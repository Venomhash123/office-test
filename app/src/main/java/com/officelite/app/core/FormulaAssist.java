package com.officelite.app.core;

import java.util.ArrayList;
import java.util.Locale;
import java.util.List;

/** Formula AutoComplete logic: what the user is typing, which functions/names fit, which argument is current. */
public final class FormulaAssist {
    private FormulaAssist() {
    }

    public static final class State {
        /** Identifier typed so far at the caret ("" if none). */
        public String prefix = "";
        public int tokenStart;
        /** Innermost known function the caret is inside, or null. */
        public String function;
        public int argIndex;
    }

    public static final class Suggestion {
        public final String label, insert, detail;
        public final boolean function;

        Suggestion(String label, String insert, String detail, boolean function) {
            this.label = label;
            this.insert = insert;
            this.detail = detail;
            this.function = function;
        }
    }

    private static boolean idChar(char ch) {
        return Character.isLetterOrDigit(ch) || ch == '_' || ch == '.';
    }

    public static State analyze(String text, int caret) {
        State st = new State();
        st.tokenStart = caret;
        if (text == null || !text.startsWith("=")) return st;
        caret = Math.max(0, Math.min(caret, text.length()));
        List<String> names = new ArrayList<>();
        List<Integer> args = new ArrayList<>();
        int braces = 0;
        boolean inStr = false;
        char quote = 0;
        for (int i = 1; i < caret; i++) {
            char ch = text.charAt(i);
            if (inStr) {
                if (ch == quote) inStr = false;
                continue;
            }
            if (ch == '"' || ch == '\'') {
                inStr = true;
                quote = ch;
            } else if (ch == '{') {
                braces++;
            } else if (ch == '}') {
                braces = Math.max(0, braces - 1);
            } else if (ch == '(') {
                int e = i, s = i;
                while (s > 1 && idChar(text.charAt(s - 1))) s--;
                names.add(text.substring(s, e).toUpperCase(Locale.ROOT));
                args.add(0);
            } else if (ch == ')') {
                if (!names.isEmpty()) {
                    names.remove(names.size() - 1);
                    args.remove(args.size() - 1);
                }
            } else if (ch == ',' && braces == 0 && !names.isEmpty()) {
                args.set(args.size() - 1, args.get(args.size() - 1) + 1);
            }
        }
        for (int k = names.size() - 1; k >= 0; k--) {
            if (FunctionCatalog.get(names.get(k)) != null) {
                st.function = names.get(k);
                st.argIndex = args.get(k);
                break;
            }
        }
        if (inStr) return st; // typing inside a text literal: no suggestions
        int s = caret;
        while (s > 1 && idChar(text.charAt(s - 1))) s--;
        if (s < caret && (Character.isLetter(text.charAt(s)) || text.charAt(s) == '_')) {
            char before = s > 0 ? text.charAt(s - 1) : ' ';
            if (before != '$' && before != '!' && before != '\'') {
                st.prefix = text.substring(s, caret);
                st.tokenStart = s;
            }
        }
        return st;
    }

    public static List<Suggestion> suggest(State st, Workbook wb, int limit) {
        List<Suggestion> out = new ArrayList<>();
        if (st.prefix.isEmpty()) return out;
        for (FunctionCatalog.Info i : FunctionCatalog.startingWith(st.prefix, limit)) {
            out.add(new Suggestion(i.name, i.name + "(", i.signature + "\n" + i.description, true));
        }
        if (wb != null && out.size() < limit) {
            String p = st.prefix.toUpperCase(Locale.ROOT);
            for (String n : wb.names.keySet()) {
                if (out.size() >= limit) break;
                if (n.toUpperCase(Locale.ROOT).startsWith(p) && !n.equalsIgnoreCase(st.prefix)) {
                    out.add(new Suggestion(n, n, "Named range / formula: " + wb.names.get(n), false));
                }
            }
        }
        return out;
    }

    /** Text after accepting a suggestion; result[0] = new text, result[1] = new caret as a string. */
    public static String[] apply(String text, int caret, State st, Suggestion s) {
        String t = text.substring(0, st.tokenStart) + s.insert + text.substring(caret);
        return new String[]{t, String.valueOf(st.tokenStart + s.insert.length())};
    }

    /** Argument index range of the signature that is current, as {start, end} offsets into the signature text. */
    public static int[] currentArgSpan(FunctionCatalog.Info info, int argIndex) {
        String sig = info.signature;
        int open = sig.indexOf('(');
        int depthStart = open + 1;
        int idx = 0, start = depthStart;
        String[] parts = sig.substring(depthStart, sig.lastIndexOf(')')).split(",", -1);
        int pos = depthStart;
        int lastStart = depthStart, lastEnd = depthStart;
        for (int k = 0; k < parts.length; k++) {
            int s = pos, e = pos + parts[k].length();
            String raw = parts[k].trim();
            boolean variadic = raw.equals("...") || raw.contains("...");
            if (k == argIndex || (k == parts.length - 1 && argIndex > k) || (variadic && argIndex >= k)) {
                lastStart = s;
                lastEnd = e;
                if (k == argIndex || variadic) break;
            }
            lastStart = s;
            lastEnd = e;
            pos = e + 1;
        }
        // trim spaces
        while (lastStart < lastEnd && sig.charAt(lastStart) == ' ') lastStart++;
        return new int[]{lastStart, lastEnd};
    }

    /** Formula text with a defined name renamed (identifiers outside text literals, not function calls). */
    public static String renameName(String formula, String oldName, String newName) {
        if (formula == null || formula.isEmpty()) return formula;
        StringBuilder out = new StringBuilder();
        int n = formula.length(), i = 0;
        while (i < n) {
            char ch = formula.charAt(i);
            if (ch == '"' || ch == '\'') {
                int j = i + 1;
                while (j < n) {
                    if (formula.charAt(j) == ch) {
                        if (j + 1 < n && formula.charAt(j + 1) == ch) {
                            j += 2;
                            continue;
                        }
                        break;
                    }
                    j++;
                }
                j = Math.min(n, j + 1);
                out.append(formula, i, j);
                i = j;
            } else if (Character.isLetter(ch) || ch == '_' || Character.isDigit(ch)) {
                int j = i;
                while (j < n && idChar(formula.charAt(j))) j++;
                String id = formula.substring(i, j);
                char before = i > 0 ? formula.charAt(i - 1) : ' ';
                boolean call = j < n && formula.charAt(j) == '(';
                if (id.equalsIgnoreCase(oldName) && !call && before != '!' && before != '$' && before != '.') {
                    out.append(newName);
                } else {
                    out.append(id);
                }
                i = j;
            } else {
                out.append(ch);
                i++;
            }
        }
        return out.toString();
    }

    /** Renames a defined name everywhere (other definitions and every formula). Returns the formulas changed. */
    public static int renameEverywhere(Workbook wb, String oldName, String newName) {
        int changed = 0;
        String key = null;
        for (String k : wb.names.keySet()) if (k.equalsIgnoreCase(oldName)) key = k;
        if (key == null) return 0;
        java.util.LinkedHashMap<String, String> copy = new java.util.LinkedHashMap<>();
        for (java.util.Map.Entry<String, String> e : wb.names.entrySet()) {
            String nm = e.getKey().equals(key) ? newName : e.getKey();
            copy.put(nm, renameName(e.getValue(), oldName, newName));
        }
        wb.names.clear();
        wb.names.putAll(copy);
        for (Sheet sh : wb.sheets) {
            for (Long k : sh.snapshotKeys()) {
                Cell c = sh.getIfPresent(Sheet.rowOf(k), Sheet.colOf(k));
                if (c == null || !c.isFormula()) continue;
                String t = "=" + renameName(c.rawContent.substring(1), oldName, newName);
                if (!t.equals(c.rawContent)) {
                    c.rawContent = t;
                    changed++;
                }
            }
        }
        return changed;
    }
}
