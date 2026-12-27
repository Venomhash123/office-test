package com.officelite.app.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Checks a typed formula before it is stored and explains mistakes in plain language. */
public final class FormulaCheck {
    private FormulaCheck() {
    }

    /** Null when the formula looks fine, otherwise a short explanation of what is wrong. Text that is not a formula is always fine. */
    public static String validate(String text) {
        if (text == null) return null;
        String t = text.trim();
        if (!t.startsWith("=") || t.length() == 1 && false) return null;
        if (t.equals("=")) return "The formula is empty. Type something after the = sign.";
        // quotes
        int quotes = 0;
        for (int i = 0; i < t.length(); i++) if (t.charAt(i) == '"') quotes++;
        if (quotes % 2 != 0) return "A text value is missing its closing quote (\"). Text inside a formula must be wrapped in double quotes.";
        // brackets outside quotes
        int depth = 0;
        boolean q = false;
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if (ch == '"') q = !q;
            else if (!q) {
                if (ch == '(') depth++;
                else if (ch == ')') {
                    depth--;
                    if (depth < 0) return "There is an extra closing bracket ')' with no matching '('.";
                }
            }
        }
        if (depth > 0) return "A bracket is not closed: add " + depth + " closing ')' at the end.";
        String unknown = unknownNames(t);
        if (!unknown.isEmpty()) return unknown;
        FormulaParser.Node node;
        try {
            node = FormulaParser.parse(t.substring(1));
        } catch (FormulaParser.ParseError e) {
            return friendly(e.getMessage());
        } catch (RuntimeException e) {
            return "The formula could not be understood. Check commas, brackets and operators.";
        }
        return checkCalls(node);
    }

    private static String friendly(String m) {
        if (m == null) return "The formula could not be understood.";
        if (m.equals("empty")) return "The formula is empty. Type something after the = sign.";
        if (m.equals("unexpected end")) return "The formula ends too early - an operator or argument is missing at the end.";
        if (m.startsWith("unexpected ")) return "Unexpected '" + m.substring(11) + "'. Check for a missing operator (+ - * /) or a comma between arguments.";
        if (m.startsWith("expected ")) return "A '" + m.substring(9) + "' is missing here.";
        if (m.equals("unterminated string")) return "A text value is missing its closing quote (\").";
        if (m.equals("unterminated sheet name")) return "A sheet name in quotes is missing its closing '.";
        if (m.equals("bad error literal")) return "An error value such as #N/A is not spelled correctly.";
        if (m.equals("bad array constant") || m.equals("ragged array constant")) return "The {array} constant is not valid: every row needs the same number of items.";
        return "The formula could not be understood (" + m + ").";
    }

    private static String checkCalls(FormulaParser.Node n) {
        if (n instanceof FormulaParser.Call) {
            FormulaParser.Call c = (FormulaParser.Call) n;
            if (c.callee == null && c.name != null) {
                FunctionCatalog.Info info = FunctionCatalog.get(c.name);
                if (info != null) {
                    int given = c.args.length;
                    if (given == 1 && c.args[0] instanceof FormulaParser.Missing && info.minArgs == 0) given = 0;
                    boolean variadic = false;
                    for (String a : info.args) if (a.equals("...")) variadic = true;
                    int max = info.args.length;
                    if (given < info.minArgs) {
                        return info.name.toUpperCase(Locale.ROOT) + " needs at least " + info.minArgs + " argument" + (info.minArgs == 1 ? "" : "s")
                                + " but has " + given + ". Usage: " + info.signature;
                    }
                    if (!variadic && given > max) {
                        return info.name.toUpperCase(Locale.ROOT) + " takes at most " + max + " argument" + (max == 1 ? "" : "s") + " but has " + given + ". Usage: " + info.signature;
                    }
                }
            }
            for (FormulaParser.Node a : c.args) {
                String m = checkCalls(a);
                if (m != null) return m;
            }
        } else if (n instanceof FormulaParser.Binary) {
            String m = checkCalls(((FormulaParser.Binary) n).a);
            return m != null ? m : checkCalls(((FormulaParser.Binary) n).b);
        } else if (n instanceof FormulaParser.Unary) {
            return checkCalls(((FormulaParser.Unary) n).a);
        }
        return null;
    }

    /** Names followed by '(' that are not functions the app knows, with a spelling suggestion. Empty when all are known. */
    public static String unknownNames(String formula) {
        if (formula == null) return "";
        List<String> bad = new ArrayList<>();
        boolean q = false;
        int n = formula.length();
        for (int i = 0; i < n; i++) {
            char ch = formula.charAt(i);
            if (ch == '"') {
                q = !q;
                continue;
            }
            if (q || !(Character.isLetter(ch) || ch == '_')) continue;
            if (i > 0 && (Character.isLetterOrDigit(formula.charAt(i - 1)) || formula.charAt(i - 1) == '.' || formula.charAt(i - 1) == '_')) continue;
            int j = i;
            while (j < n && (Character.isLetterOrDigit(formula.charAt(j)) || formula.charAt(j) == '.' || formula.charAt(j) == '_')) j++;
            if (j < n && formula.charAt(j) == '(') {
                String name = formula.substring(i, j);
                if (FunctionCatalog.get(name) == null && !bad.contains(name)) bad.add(name);
            }
            i = j - 1;
        }
        if (bad.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String b : bad) {
            if (sb.length() > 0) sb.append(" ");
            sb.append("Unknown function '").append(b).append("'.");
            String s = suggest(b);
            if (s != null) sb.append(" Did you mean ").append(s).append("?");
        }
        return sb.toString();
    }

    static String suggest(String name) {
        String up = name.toUpperCase(Locale.ROOT);
        String best = null;
        int bestD = up.length() >= 5 ? 3 : (up.length() >= 4 ? 2 : 1);
        for (FunctionCatalog.Info i : FunctionCatalog.all()) {
            int d = dist(up, i.name.toUpperCase(Locale.ROOT));
            if (d < bestD) {
                bestD = d;
                best = i.name.toUpperCase(Locale.ROOT);
            }
        }
        return best;
    }

    private static int dist(String a, String b) {
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }
}
