package com.officelite.app.sheet;

import android.app.AlertDialog;
import android.content.Context;
import android.view.textservice.SentenceSuggestionsInfo;
import android.view.textservice.SpellCheckerSession;
import android.view.textservice.SuggestionsInfo;
import android.view.textservice.TextInfo;
import android.view.textservice.TextServicesManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.officelite.app.core.Cell;
import com.officelite.app.core.Sheet;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Spelling check of the text cells (selection, or the whole sheet). The phone's own spell checker does the work,
 * so it works offline in the languages the phone has dictionaries for.
 */
final class SpellDialogs {
    private SpellDialogs() {
    }

    private static final int MAX_CELLS = 3000, CHUNK = 40;

    private static final class Issue {
        int row, col, off, len;
        String word;
        List<String> sugg = new ArrayList<>();
    }

    static void run(final ToolDialogs.Host h) {
        final Context c = h.ctx();
        TextServicesManager tsm = (TextServicesManager) c.getSystemService(Context.TEXT_SERVICES_MANAGER_SERVICE);
        final List<int[]> cells = new ArrayList<>();
        final List<String> texts = new ArrayList<>();
        collect(h, cells, texts);
        if (texts.isEmpty()) {
            h.toast("No text cells to check.");
            return;
        }
        final List<Issue> issues = new ArrayList<>();
        final int[] next = {0};
        final SpellCheckerSession[] session = new SpellCheckerSession[1];
        final android.app.ProgressDialog[] wait = new android.app.ProgressDialog[1];
        final boolean[] cancelled = {false};
        SpellCheckerSession.SpellCheckerSessionListener l = new SpellCheckerSession.SpellCheckerSessionListener() {
            @Override
            public void onGetSuggestions(SuggestionsInfo[] results) {
                // not used: sentence suggestions are requested
            }

            @Override
            public void onGetSentenceSuggestions(SentenceSuggestionsInfo[] results) {
                for (int i = 0; results != null && i < results.length; i++) {
                    SentenceSuggestionsInfo ssi = results[i];
                    int idx = lastStart[0] + i;
                    if (ssi == null || idx >= texts.size()) continue;
                    String t = texts.get(idx);
                    for (int j = 0; j < ssi.getSuggestionsCount(); j++) {
                        SuggestionsInfo si = ssi.getSuggestionsInfoAt(j);
                        if ((si.getSuggestionsAttributes() & SuggestionsInfo.RESULT_ATTR_LOOKS_LIKE_TYPO) == 0) continue;
                        int off = ssi.getOffsetAt(j), len = ssi.getLengthAt(j);
                        if (off < 0 || len <= 0 || off + len > t.length()) continue;
                        Issue is = new Issue();
                        is.row = cells.get(idx)[0];
                        is.col = cells.get(idx)[1];
                        is.off = off;
                        is.len = len;
                        is.word = t.substring(off, off + len);
                        for (int k = 0; k < si.getSuggestionsCount() && k < 6; k++) is.sugg.add(si.getSuggestionAt(k));
                        issues.add(is);
                    }
                }
                if (cancelled[0]) return;
                if (next[0] < texts.size()) {
                    request(session[0], texts, next);
                } else {
                    if (wait[0] != null) wait[0].dismiss();
                    session[0].close();
                    if (issues.isEmpty()) h.toast("No spelling mistakes found.");
                    else step(h, issues, 0, new HashSet<String>(), new boolean[]{false});
                }
            }
        };
        session[0] = tsm == null ? null : tsm.newSpellCheckerSession(null, null, l, true);
        if (session[0] == null) {
            h.toast("This phone has no spell checker turned on. Turn one on in Settings > System > Languages & input > Spell checker.");
            return;
        }
        wait[0] = new android.app.ProgressDialog(c);
        wait[0].setMessage("Checking spelling\u2026");
        wait[0].setCancelable(true);
        wait[0].setOnCancelListener(d -> {
            cancelled[0] = true;
            session[0].close();
        });
        wait[0].show();
        request(session[0], texts, next);
    }

    private static final int[] lastStart = {0};

    private static void request(SpellCheckerSession s, List<String> texts, int[] next) {
        int from = next[0], to = Math.min(texts.size(), from + CHUNK);
        TextInfo[] infos = new TextInfo[to - from];
        for (int i = from; i < to; i++) infos[i - from] = new TextInfo(texts.get(i));
        lastStart[0] = from;
        next[0] = to;
        s.getSentenceSuggestions(infos, 5);
    }

    private static void collect(ToolDialogs.Host h, List<int[]> cells, List<String> texts) {
        Sheet s = h.sheet();
        List<int[]> sel = h.selection();
        boolean multi = !sel.isEmpty() && (sel.size() > 1 || sel.get(0)[0] != sel.get(0)[2] || sel.get(0)[1] != sel.get(0)[3]);
        List<Long> keys = new ArrayList<>(s.snapshotKeys());
        java.util.Collections.sort(keys);
        for (Long k : keys) {
            int r = Sheet.rowOf(k), c = Sheet.colOf(k);
            if (multi) {
                boolean in = false;
                for (int[] g : sel) if (r >= g[0] && r <= g[2] && c >= g[1] && c <= g[3]) in = true;
                if (!in) continue;
            }
            Cell x = s.getIfPresent(r, c);
            if (x == null || x.isEmpty() || x.isFormula() || x.isNumeric || x.isBool) continue;
            String t = x.rawContent;
            if (t.length() < 2 || t.length() > 2000 || !hasLetters(t)) continue;
            cells.add(new int[]{r, c});
            texts.add(t);
            if (cells.size() >= MAX_CELLS) break;
        }
    }

    private static boolean hasLetters(String t) {
        for (int i = 0; i < t.length(); i++) if (Character.isLetter(t.charAt(i))) return true;
        return false;
    }

    private static void step(final ToolDialogs.Host h, final List<Issue> issues, final int i, final Set<String> ignored, final boolean[] undone) {
        int at = i;
        while (at < issues.size() && ignored.contains(issues.get(at).word.toLowerCase(Locale.ROOT))) at++;
        if (at >= issues.size()) {
            h.toast("Spelling check finished.");
            return;
        }
        final int idx = at;
        final Issue is = issues.get(idx);
        final Context c = h.ctx();
        h.select(is.row, is.col, is.row, is.col);
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(48, 16, 48, 8);
        TextView t = new TextView(c);
        Cell x = h.sheet().getIfPresent(is.row, is.col);
        t.setText(Sheet.cellRef(is.row, is.col) + ":  " + (x == null ? "" : x.rawContent) + "\n\nNot in dictionary:  " + is.word + "   (" + (idx + 1) + " of " + issues.size() + ")");
        col.addView(t);
        final EditText e = new EditText(c);
        e.setSingleLine(true);
        e.setText(is.sugg.isEmpty() ? is.word : is.sugg.get(0));
        col.addView(e);
        AlertDialog.Builder b = new AlertDialog.Builder(c).setTitle("Spelling").setView(col)
                .setPositiveButton("Change", (d, w) -> {
                    apply(h, is, e.getText().toString(), undone);
                    step(h, issues, idx + 1, ignored, undone);
                })
                .setNeutralButton("Skip", (d, w) -> step(h, issues, idx + 1, ignored, undone))
                .setNegativeButton("Stop", null);
        final AlertDialog dlg = b.create();
        dlg.show();
        if (!is.sugg.isEmpty()) {
            dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setText("Ideas\u2026");
            dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
                final String[] sg = is.sugg.toArray(new String[0]);
                new AlertDialog.Builder(c).setTitle("Suggestions").setItems(sg, (d2, k) -> e.setText(sg[k]))
                        .setNegativeButton("Ignore all", (d2, k) -> {
                            ignored.add(is.word.toLowerCase(Locale.ROOT));
                            dlg.dismiss();
                            step(h, issues, idx + 1, ignored, undone);
                        }).show();
            });
        }
    }

    private static void apply(ToolDialogs.Host h, Issue is, String repl, boolean[] undone) {
        Sheet s = h.sheet();
        Cell x = s.getIfPresent(is.row, is.col);
        if (x == null || repl.equals(is.word)) return;
        if (s.protection != null && !s.canEditRange(is.row, is.col, is.row, is.col)) {
            h.toast("That cell is locked.");
            return;
        }
        String raw = x.rawContent;
        int pos = raw.regionMatches(is.off, is.word, 0, is.word.length()) ? is.off : raw.indexOf(is.word);
        if (pos < 0) return;
        if (!undone[0]) {
            h.before(false);
            undone[0] = true;
        }
        s.setRawContent(is.row, is.col, raw.substring(0, pos) + repl + raw.substring(pos + is.word.length()));
        h.changed(false);
    }
}
