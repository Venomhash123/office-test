package com.officelite.app.word;

import android.app.Activity;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.Editable;
import android.text.InputFilter;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.officelite.app.core.DocModel;
import com.officelite.app.core.DocProtect;
import com.officelite.app.core.DocStats;
import com.officelite.app.core.Proofing;
import com.officelite.app.core.Thesaurus;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The Review tab: proofing, comments, tracked changes and editing restrictions. */
final class Review {

    interface Host {
        RichEditText editor();

        /** Page setup, language and protection of the open document. */
        DocModel page();

        boolean isLoading();

        void checkpoint();

        void changed();

        void newComment();

        void showComments();

        int pageCount();
    }

    private static final String ME = "OfficeLite";

    private final Activity act;
    private final Host host;
    private Proofing proofing;
    private final Set<String> ignored = new HashSet<>();

    /** True while this class itself changes the text. */
    private boolean busy;
    private SpannableStringBuilder removed;
    private int changeStart, changeCount, changeAfter;

    Review(Activity act, Host host) {
        this.act = act;
        this.host = host;
    }

    // ------------------------------------------------------------ protection

    /** True when the text must not be changed (read only, or only comments allowed). */
    boolean locked() {
        String p = host.page().protectEdit;
        return p != null && !p.equals("trackedChanges");
    }

    boolean tracking() {
        return host.page().trackRevisions || "trackedChanges".equals(host.page().protectEdit);
    }

    InputFilter filter() {
        return (source, start, end, dest, dstart, dend) ->
                !busy && !host.isLoading() && locked() ? dest.subSequence(dstart, dend) : null;
    }

    /** Called after a document is shown or the restriction changes. */
    void apply() {
        host.editor().setShowSoftInputOnFocus(!locked());
    }

    /** Ribbon guard: false (with a message) for actions the restriction does not allow. */
    boolean allowed(String tab, String label) {
        DocModel d = host.page();
        if (d.protectEdit == null) return true;
        if ("trackedChanges".equals(d.protectEdit)) {
            if (label.startsWith("Accept") || label.startsWith("Reject") || label.equals("Track Changes")
                    || label.equals("Reviewing pane")) return blocked("Only tracked changes are allowed in this document.");
            return true;
        }
        if (tab.equals("View")) return true;
        if (tab.equals("Edit") && (label.equals("Select all") || label.equals("Copy") || label.startsWith("Find"))) return true;
        if (tab.equals("Review")) {
            if (label.startsWith("Accept") || label.startsWith("Reject") || label.equals("Track Changes")
                    || label.equals("Reviewing pane") || label.equals("Spelling & Grammar") || label.equals("Language")) {
                return blocked("Editing is restricted (Review > Restrict editing).");
            }
            if ((label.equals("New comment") || label.equals("Delete comment")) && !"comments".equals(d.protectEdit)) {
                return blocked("This document is read only (Review > Restrict editing).");
            }
            return true;
        }
        if (tab.equals("Insert") && label.equals("New comment") && "comments".equals(d.protectEdit)) return true;
        return blocked("Editing is restricted (Review > Restrict editing).");
    }

    private boolean blocked(String why) {
        toast(why);
        return false;
    }

    void restrictEditing() {
        final DocModel d = host.page();
        if (d.protectEdit != null) {
            String what = d.protectEdit.equals("readOnly") ? "Read only" : d.protectEdit.equals("comments") ? "Comments only"
                    : d.protectEdit.equals("forms") ? "Forms only" : "Tracked changes only";
            final EditText pw = password("Password");
            AlertDialog.Builder b = new AlertDialog.Builder(act).setTitle("Editing is restricted: " + what)
                    .setNegativeButton("Keep", null)
                    .setPositiveButton("Stop protection", (x, w) -> {
                        if (d.protectHash != null && !DocProtect.check(d, pw.getText().toString())) {
                            toast("Wrong password");
                            return;
                        }
                        d.protectEdit = null;
                        d.protectHash = null;
                        d.protectSalt = null;
                        apply();
                        host.changed();
                        toast("Restriction removed (save the document to keep this)");
                    });
            if (d.protectHash != null) b.setView(pw);
            b.show();
            return;
        }
        final String[] names = {"No changes (read only)", "Comments only", "Tracked changes only"};
        final String[] modes = {"readOnly", "comments", "trackedChanges"};
        new AlertDialog.Builder(act).setTitle("Allow only this kind of editing").setItems(names, (x, w) -> {
            final EditText a = password("Password (optional)"), b = password("Repeat password");
            new AlertDialog.Builder(act).setTitle(names[w]).setView(column(a, b))
                    .setPositiveButton("Start", (x2, w2) -> {
                        String p = a.getText().toString();
                        if (!p.equals(b.getText().toString())) {
                            toast("The two passwords are different; nothing was changed");
                            return;
                        }
                        DocProtect.protect(d, modes[w], p);
                        apply();
                        host.changed();
                        toast("Restriction is on (save the document to keep this)");
                    }).setNegativeButton("Cancel", null).show();
        }).show();
    }

    EditText password(String hint) {
        EditText e = new EditText(act);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return e;
    }

    LinearLayout column(android.view.View... views) {
        LinearLayout l = new LinearLayout(act);
        l.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * act.getResources().getDisplayMetrics().density);
        l.setPadding(pad, pad / 2, pad, 0);
        for (android.view.View v : views) l.addView(v);
        return l;
    }

    // --------------------------------------------------------- track changes

    boolean busy() {
        return busy;
    }

    void beforeChange(CharSequence s, int start, int count, int after) {
        removed = null;
        if (busy || host.isLoading() || !tracking()) return;
        removed = new SpannableStringBuilder(s.subSequence(start, start + count));
        changeStart = start;
        changeCount = count;
        changeAfter = after;
    }

    /** Turns the edit that just happened into a tracked one. */
    void afterChange(Editable ed) {
        SpannableStringBuilder old = removed;
        removed = null;
        if (old == null || busy || changeStart + changeAfter > ed.length()) return;
        int start = changeStart, count = changeCount, after = changeAfter;
        // keyboards often replace a whole word to add one letter: only the part that really differs is a change
        int pre = 0;
        while (pre < count && pre < after && old.charAt(pre) == ed.charAt(start + pre)) pre++;
        int post = 0;
        while (post < count - pre && post < after - pre && old.charAt(count - 1 - post) == ed.charAt(start + after - 1 - post)) post++;
        busy = true;
        try {
            for (ParaSpans.Rev r : old.getSpans(0, old.length(), ParaSpans.Rev.class)) {
                int s = old.getSpanStart(r), e = old.getSpanEnd(r);
                if (s < pre) mark(ed, start + s, start + Math.min(e, pre), r.kind, r.by);
                if (e > count - post) mark(ed, start + after - (count - Math.max(s, count - post)), start + after - (count - e), r.kind, r.by);
            }
            if (after - pre - post > 0) mark(ed, start + pre, start + after - post, 1, ME);
            SpannableStringBuilder back = new SpannableStringBuilder();
            for (int i = pre; i < count - post; ) {
                int next = old.nextSpanTransition(i, count - post, ParaSpans.Rev.class);
                boolean ownInsert = false;
                for (ParaSpans.Rev r : old.getSpans(i, next, ParaSpans.Rev.class)) {
                    if (r.kind == 1 && old.getSpanStart(r) <= i && old.getSpanEnd(r) >= next) ownInsert = true;
                }
                if (!ownInsert) back.append(old.subSequence(i, next));
                i = next;
            }
            // the keyboard's own marks must not come back with the text
            for (Object o : back.getSpans(0, back.length(), Object.class)) {
                if ((back.getSpanFlags(o) & Spanned.SPAN_COMPOSING) != 0) back.removeSpan(o);
            }
            if (back.length() > 0) {
                int at = start + pre;
                ed.insert(at, back);
                mark(ed, at, at + back.length(), 2, ME);
                if (after - pre - post == 0) host.editor().setSelection(at);
            }
        } finally {
            busy = false;
        }
    }

    /** Gives [s, e) the change kind (0 = none), splitting and joining the marks around it. */
    private static void mark(Spannable sp, int s, int e, int kind, String by) {
        if (e <= s) return;
        for (ParaSpans.Rev r : sp.getSpans(s, e, ParaSpans.Rev.class)) {
            int a = sp.getSpanStart(r), b = sp.getSpanEnd(r);
            if (b <= s || a >= e) continue;
            sp.removeSpan(r);
            if (a < s) sp.setSpan(new ParaSpans.Rev(r.kind, r.by), a, s, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (b > e) sp.setSpan(new ParaSpans.Rev(r.kind, r.by), e, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (kind == 0) return;
        int from = s, to = e;
        for (ParaSpans.Rev r : sp.getSpans(Math.max(0, s - 1), Math.min(sp.length(), e + 1), ParaSpans.Rev.class)) {
            if (r.kind != kind || !r.by.equals(by)) continue;
            int a = sp.getSpanStart(r), b = sp.getSpanEnd(r);
            if (b < s || a > e) continue;
            from = Math.min(from, a);
            to = Math.max(to, b);
            sp.removeSpan(r);
        }
        sp.setSpan(new ParaSpans.Rev(kind, by), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    void toggleTracking() {
        host.page().trackRevisions = !host.page().trackRevisions;
        host.changed();
        toast(host.page().trackRevisions ? "Track Changes on: new text is underlined, deleted text is struck through"
                : "Track Changes off");
    }

    private List<ParaSpans.Rev> changes() {
        final Editable ed = host.editor().getText();
        List<ParaSpans.Rev> l = new ArrayList<>(Arrays.asList(ed.getSpans(0, ed.length(), ParaSpans.Rev.class)));
        l.sort((a, b) -> ed.getSpanStart(a) - ed.getSpanStart(b));
        return l;
    }

    private String describe(ParaSpans.Rev r) {
        Editable ed = host.editor().getText();
        String t = clip(ed.subSequence(ed.getSpanStart(r), ed.getSpanEnd(r)).toString());
        return (r.kind == 1 ? "Inserted" : "Deleted") + " (" + r.by + "): " + t;
    }

    private static String clip(String t) {
        t = t.replace("\n", "\u00B6").replace("\uFFFC", "[picture]").replace("\f", "[page break]");
        return t.length() > 60 ? t.substring(0, 60) + "\u2026" : t;
    }

    private void select(int s, int e) {
        RichEditText ed = host.editor();
        ed.requestFocus();
        ed.setSelection(Math.max(0, Math.min(s, ed.length())), Math.max(0, Math.min(e, ed.length())));
    }

    private void resolve(ParaSpans.Rev r, boolean accept) {
        Editable ed = host.editor().getText();
        int s = ed.getSpanStart(r), e = ed.getSpanEnd(r);
        if (s < 0) return;
        busy = true;
        try {
            ed.removeSpan(r);
            if (accept == (r.kind == 2)) ed.delete(s, e); // accepted deletion, or rejected insertion
        } finally {
            busy = false;
        }
    }

    private void resolveAll(boolean accept) {
        List<ParaSpans.Rev> l = changes();
        if (l.isEmpty()) {
            toast("There are no tracked changes");
            return;
        }
        host.checkpoint();
        for (int i = l.size() - 1; i >= 0; i--) resolve(l.get(i), accept);
        host.changed();
        toast(l.size() + (accept ? " change(s) accepted" : " change(s) rejected"));
    }

    /** The change at the cursor or the first one after it. */
    private ParaSpans.Rev current() {
        Editable ed = host.editor().getText();
        int pos = Math.min(host.editor().getSelectionStart(), host.editor().getSelectionEnd());
        List<ParaSpans.Rev> l = changes();
        for (ParaSpans.Rev r : l) if (ed.getSpanEnd(r) > pos) return r;
        return l.isEmpty() ? null : l.get(0);
    }

    void acceptOrReject(final boolean accept) {
        final ParaSpans.Rev r = current();
        if (r == null) {
            toast("There are no tracked changes");
            return;
        }
        final Editable ed = host.editor().getText();
        select(ed.getSpanStart(r), ed.getSpanEnd(r));
        String verb = accept ? "Accept" : "Reject";
        new AlertDialog.Builder(act).setTitle(verb + " change").setMessage(describe(r))
                .setPositiveButton(verb + " this", (d, w) -> {
                    host.checkpoint();
                    int at = ed.getSpanStart(r);
                    resolve(r, accept);
                    host.changed();
                    select(at, at);
                })
                .setNeutralButton(verb + " all", (d, w) -> resolveAll(accept))
                .setNegativeButton("Cancel", null).show();
    }

    void nextChange(boolean forward) {
        Editable ed = host.editor().getText();
        List<ParaSpans.Rev> l = changes();
        if (l.isEmpty()) {
            toast("There are no tracked changes");
            return;
        }
        int pos = Math.min(host.editor().getSelectionStart(), host.editor().getSelectionEnd());
        ParaSpans.Rev found = null;
        if (forward) {
            for (ParaSpans.Rev r : l) if (ed.getSpanStart(r) > pos) {
                found = r;
                break;
            }
            if (found == null) found = l.get(0);
        } else {
            for (ParaSpans.Rev r : l) if (ed.getSpanStart(r) < pos) found = r;
            if (found == null) found = l.get(l.size() - 1);
        }
        select(ed.getSpanStart(found), ed.getSpanEnd(found));
        toast(describe(found));
    }

    void reviewingPane() {
        final Editable ed = host.editor().getText();
        final List<Object> items = new ArrayList<>();
        items.addAll(changes());
        items.addAll(Arrays.asList(ed.getSpans(0, ed.length(), ParaSpans.Note.class)));
        if (items.isEmpty()) {
            toast("No tracked changes or comments in this document");
            return;
        }
        items.sort((a, b) -> ed.getSpanStart(a) - ed.getSpanStart(b));
        String[] names = new String[items.size()];
        int nc = 0;
        for (int i = 0; i < names.length; i++) {
            Object o = items.get(i);
            if (o instanceof ParaSpans.Rev) {
                names[i] = describe((ParaSpans.Rev) o);
                nc++;
            } else {
                names[i] = "Comment: " + clip(((ParaSpans.Note) o).text);
            }
        }
        new AlertDialog.Builder(act).setTitle(nc + " change(s), " + (names.length - nc) + " comment(s)")
                .setItems(names, (d, w) -> {
                    Object o = items.get(w);
                    select(ed.getSpanStart(o), ed.getSpanEnd(o));
                    if (o instanceof ParaSpans.Rev) {
                        ParaSpans.Rev r = (ParaSpans.Rev) o;
                        new AlertDialog.Builder(act).setMessage(describe(r))
                                .setPositiveButton("Accept", (x, y) -> {
                                    host.checkpoint();
                                    resolve(r, true);
                                    host.changed();
                                }).setNeutralButton("Reject", (x, y) -> {
                                    host.checkpoint();
                                    resolve(r, false);
                                    host.changed();
                                }).setNegativeButton("Close", null).show();
                    } else {
                        new AlertDialog.Builder(act).setTitle("Comment").setMessage(((ParaSpans.Note) o).text)
                                .setNegativeButton("Close", null).show();
                    }
                })
                .setPositiveButton("Accept all", (d, w) -> resolveAll(true))
                .setNeutralButton("Reject all", (d, w) -> resolveAll(false))
                .setNegativeButton("Close", null).show();
    }

    // -------------------------------------------------------------- comments

    private List<ParaSpans.Note> notes() {
        final Editable ed = host.editor().getText();
        List<ParaSpans.Note> l = new ArrayList<>(Arrays.asList(ed.getSpans(0, ed.length(), ParaSpans.Note.class)));
        l.sort((a, b) -> ed.getSpanStart(a) - ed.getSpanStart(b));
        return l;
    }

    void nextComment(boolean forward) {
        Editable ed = host.editor().getText();
        List<ParaSpans.Note> l = notes();
        if (l.isEmpty()) {
            toast("No comments in this document");
            return;
        }
        int pos = Math.min(host.editor().getSelectionStart(), host.editor().getSelectionEnd());
        ParaSpans.Note found = null;
        if (forward) {
            for (ParaSpans.Note n : l) if (ed.getSpanStart(n) > pos) {
                found = n;
                break;
            }
            if (found == null) found = l.get(0);
        } else {
            for (ParaSpans.Note n : l) if (ed.getSpanStart(n) < pos) found = n;
            if (found == null) found = l.get(l.size() - 1);
        }
        select(ed.getSpanStart(found), ed.getSpanEnd(found));
        toast("Comment: " + found.text);
    }

    void deleteComment() {
        final Editable ed = host.editor().getText();
        final List<ParaSpans.Note> l = notes();
        if (l.isEmpty()) {
            toast("No comments in this document");
            return;
        }
        int a = Math.min(host.editor().getSelectionStart(), host.editor().getSelectionEnd());
        int b = Math.max(host.editor().getSelectionStart(), host.editor().getSelectionEnd());
        ParaSpans.Note at = null;
        for (ParaSpans.Note n : l) if (ed.getSpanStart(n) <= b && ed.getSpanEnd(n) >= a) {
            at = n;
            break;
        }
        final ParaSpans.Note here = at;
        AlertDialog.Builder dlg = new AlertDialog.Builder(act).setTitle("Delete comment")
                .setMessage(here == null ? "The cursor is not on a comment." : here.text)
                .setNeutralButton("Delete all (" + l.size() + ")", (d, w) -> {
                    host.checkpoint();
                    for (ParaSpans.Note n : l) ed.removeSpan(n);
                    host.changed();
                })
                .setNegativeButton("Cancel", null);
        if (here != null) dlg.setPositiveButton("Delete this", (d, w) -> {
            host.checkpoint();
            ed.removeSpan(here);
            host.changed();
        });
        dlg.show();
    }

    // -------------------------------------------------------------- proofing

    private SharedPreferences prefs() {
        return act.getSharedPreferences("officelite", Context.MODE_PRIVATE);
    }

    private String language() {
        return host.page().lang;
    }

    void chooseLanguage() {
        final String[] names = {"English (United States)", "English (United Kingdom)", "English (India)",
                "Hindi (no spelling check)", "Do not check spelling"};
        final String[] codes = {"en-US", "en-GB", "en-IN", "hi-IN", "none"};
        String now = language() == null ? "en-US" : language();
        int sel = Math.max(0, Arrays.asList(codes).indexOf(now));
        new AlertDialog.Builder(act).setTitle("Proofing language").setSingleChoiceItems(names, sel, (d, w) -> {
            host.page().lang = codes[w];
            host.changed();
            d.dismiss();
        }).show();
    }

    private void withDictionary(final Runnable then) {
        if (proofing != null) {
            then.run();
            return;
        }
        final ProgressDialog wait = ProgressDialog.show(act, null, "Loading the dictionary\u2026", true, false);
        new Thread(() -> {
            Proofing p = null;
            try (InputStream in = act.getAssets().open("dict_en.bin")) {
                p = new Proofing(in);
                for (String w : prefs().getStringSet("custom_words", new HashSet<String>())) p.addWord(w);
            } catch (Exception ex) {
                com.officelite.app.util.AppLog.e("word", "dictionary failed", ex);
            }
            final Proofing fp = p;
            act.runOnUiThread(() -> {
                wait.dismiss();
                if (fp == null) {
                    toast("Could not load the dictionary");
                    return;
                }
                proofing = fp;
                then.run();
            });
        }).start();
    }

    void spelling() {
        String l = language();
        if ("none".equals(l) || "hi-IN".equals(l)) {
            toast("Spelling check is off for this language (Review > Language)");
            return;
        }
        ignored.clear();
        int pos = Math.min(host.editor().getSelectionStart(), host.editor().getSelectionEnd());
        String text = host.editor().getText().toString();
        final int from = text.lastIndexOf('\n', Math.max(0, pos - 1)) + 1;
        withDictionary(() -> nextIssue(from, from, false));
    }

    /** Looks for the next problem from offset {@code from}; wraps once and stops at {@code begin}. */
    private void nextIssue(int from, final int begin, boolean wrapped) {
        Editable ed = host.editor().getText();
        String text = ed.toString();
        int ps = text.lastIndexOf('\n', Math.max(0, Math.min(from, text.length()) - 1)) + 1;
        while (ps <= text.length()) {
            int nl = text.indexOf('\n', ps);
            int pe = nl < 0 ? text.length() : nl;
            if (wrapped && ps >= begin) break;
            for (Proofing.Issue is : proofing.check(text.substring(ps, pe), language())) {
                int s = ps + is.start, e = ps + is.end;
                if (s < from || ignored.contains(key(is, text.substring(s, e))) || deleted(ed, s, e)) continue;
                showIssue(is, s, e, begin, wrapped);
                return;
            }
            if (nl < 0) break;
            ps = nl + 1;
        }
        if (!wrapped && begin > 0) {
            nextIssue(0, begin, true);
            return;
        }
        new AlertDialog.Builder(act).setMessage("Spelling and grammar check is complete.").setPositiveButton("OK", null).show();
    }

    private static boolean deleted(Editable ed, int s, int e) {
        for (ParaSpans.Rev r : ed.getSpans(s, e, ParaSpans.Rev.class)) {
            if (r.kind == 2 && ed.getSpanStart(r) < e && ed.getSpanEnd(r) > s) return true;
        }
        return false;
    }

    private static String key(Proofing.Issue is, String word) {
        return is.message + "|" + word;
    }

    private void showIssue(final Proofing.Issue is, final int s, final int e, final int begin, final boolean wrapped) {
        final Editable ed = host.editor().getText();
        final String bad = ed.subSequence(s, e).toString();
        select(s, e);
        final List<String> sugg = is.spelling ? proofing.suggest(bad, language()) : is.suggestions;
        int a = Math.max(0, s - 40), b = Math.min(ed.length(), e + 40);
        SpannableString context = new SpannableString(ed.subSequence(a, b).toString().replace('\n', ' '));
        context.setSpan(new BackgroundColorSpan(0x66FF5252), s - a, e - a, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

        TextView tv = new TextView(act);
        tv.setText(context);
        tv.setTextSize(16);
        final EditText fix = new EditText(act);
        fix.setSingleLine(true);
        fix.setText(sugg.isEmpty() ? bad : sugg.get(0));
        fix.setHint("Change to (empty removes it)");
        LinearLayout col = column(tv, fix);
        float dp = act.getResources().getDisplayMetrics().density;
        for (final String sg : sugg) {
            if (sg.trim().isEmpty()) continue;
            TextView t = new TextView(act);
            t.setText(sg);
            t.setTextSize(16);
            t.setTextColor(0xFF1A56B0);
            t.setPadding(0, (int) (7 * dp), 0, (int) (7 * dp));
            t.setOnClickListener(v -> fix.setText(sg));
            col.addView(t);
        }
        final AlertDialog[] dlg = new AlertDialog[1];
        java.util.function.BiConsumer<String, Runnable> link = (label, action) -> {
            TextView t = new TextView(act);
            t.setText(label);
            t.setTextSize(15);
            t.setTextColor(0xFF555555);
            t.setPadding(0, (int) (10 * dp), 0, (int) (10 * dp));
            t.setOnClickListener(v -> {
                dlg[0].dismiss();
                action.run();
            });
            col.addView(t);
        };
        link.accept("Ignore all like this", () -> {
            ignored.add(key(is, bad));
            nextIssue(e, begin, wrapped);
        });
        if (is.spelling) link.accept("Add \"" + bad + "\" to dictionary", () -> {
            proofing.addWord(bad);
            Set<String> words = new HashSet<>(prefs().getStringSet("custom_words", new HashSet<String>()));
            words.add(bad);
            prefs().edit().putStringSet("custom_words", words).apply();
            nextIssue(s, begin, wrapped);
        });
        ScrollView sv = new ScrollView(act);
        sv.addView(col);
        dlg[0] = new AlertDialog.Builder(act).setTitle(is.spelling ? "Spelling" : is.message).setView(sv)
                .setPositiveButton("Change", (d, w) -> {
                    if (e > ed.length() || !ed.subSequence(s, e).toString().equals(bad)) return;
                    host.checkpoint();
                    String to = fix.getText().toString();
                    int before = ed.length();
                    // removing a repeated word: the sentence keeps one copy
                    if (to.isEmpty() && is.message.startsWith("Repeated")) ed.delete(s + bad.trim().split("\\s+")[0].length(), e);
                    else ed.replace(s, e, to);
                    host.changed();
                    int after = e + ed.length() - before;
                    // while changes are tracked the old text stays, struck through
                    nextIssue(Math.max(s, after), begin, wrapped);
                })
                .setNeutralButton("Ignore", (d, w) -> nextIssue(e, begin, wrapped))
                .setNegativeButton("Close", null).show();
    }

    void thesaurus() {
        Editable ed = host.editor().getText();
        int a = Math.min(host.editor().getSelectionStart(), host.editor().getSelectionEnd());
        int b = Math.max(host.editor().getSelectionStart(), host.editor().getSelectionEnd());
        if (a == b) {
            while (a > 0 && Proofing.isWordChar(ed.charAt(a - 1))) a--;
            while (b < ed.length() && Proofing.isWordChar(ed.charAt(b))) b++;
        }
        while (a < b && ed.charAt(a) == ' ') a++;
        while (b > a && ed.charAt(b - 1) == ' ') b--;
        if (a >= b) {
            final EditText et = new EditText(act);
            et.setHint("English word");
            new AlertDialog.Builder(act).setTitle("Thesaurus").setView(column(et))
                    .setPositiveButton("Look up", (d, w) -> lookUp(et.getText().toString().trim(), -1, -1))
                    .setNegativeButton("Cancel", null).show();
            return;
        }
        lookUp(ed.subSequence(a, b).toString(), a, b);
    }

    private void lookUp(final String word, final int a, final int b) {
        if (word.isEmpty()) return;
        final ProgressDialog wait = ProgressDialog.show(act, null, "Looking up\u2026", true, false);
        new Thread(() -> {
            List<Thesaurus.Sense> found = new ArrayList<>();
            try (InputStream in = act.getAssets().open("thesaurus_en.bin")) {
                found = Thesaurus.lookup(in, word);
            } catch (Exception ex) {
                com.officelite.app.util.AppLog.e("word", "thesaurus failed", ex);
            }
            final List<Thesaurus.Sense> senses = found;
            act.runOnUiThread(() -> {
                wait.dismiss();
                final List<String> words = new ArrayList<>(), labels = new ArrayList<>();
                for (Thesaurus.Sense s : senses) {
                    for (String w : s.words) {
                        if (words.contains(w)) continue;
                        words.add(w);
                        labels.add(w + "   (" + s.part + ")");
                    }
                }
                if (words.isEmpty()) {
                    toast("No synonyms found for \"" + word + "\"");
                    return;
                }
                new AlertDialog.Builder(act).setTitle(word).setItems(labels.toArray(new String[0]), (d, i) -> {
                    String w = words.get(i);
                    RichEditText et = host.editor();
                    if (a >= 0 && !locked() && b <= et.length() && et.getText().subSequence(a, b).toString().equals(word)) {
                        if (Character.isUpperCase(word.charAt(0))) w = Character.toUpperCase(w.charAt(0)) + w.substring(1);
                        host.checkpoint();
                        et.getText().replace(a, b, w);
                        host.changed();
                    } else {
                        android.content.ClipboardManager cm = (android.content.ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("word", w));
                        toast("Copied: " + w);
                    }
                }).setNegativeButton("Close", null).show();
            });
        }).start();
    }

    void wordCount() {
        Editable ed = host.editor().getText();
        // tracked deletions are not part of the text any more
        SpannableStringBuilder all = new SpannableStringBuilder(ed);
        ParaSpans.Rev[] rs = all.getSpans(0, all.length(), ParaSpans.Rev.class);
        int a = Math.min(host.editor().getSelectionStart(), host.editor().getSelectionEnd());
        int b = Math.max(host.editor().getSelectionStart(), host.editor().getSelectionEnd());
        String selected = a < b ? ed.subSequence(a, b).toString() : null;
        for (ParaSpans.Rev r : rs) {
            if (r.kind != 2) continue;
            int s = all.getSpanStart(r), e = all.getSpanEnd(r);
            if (s >= 0 && e > s) all.delete(s, e);
        }
        String text = all.toString().replace("\u200B", "").replace('\f', '\n');
        DocStats s = DocStats.of(text);
        StringBuilder m = new StringBuilder();
        m.append("Pages: ").append(host.pageCount())
                .append("\nWords: ").append(s.words);
        if (s.hindiWords > 0) m.append("  (Hindi ").append(s.hindiWords).append(')');
        m.append("\nCharacters (no spaces): ").append(s.charsNoSpace)
                .append("\nCharacters (with spaces): ").append(s.chars)
                .append("\nParagraphs: ").append(s.paragraphs)
                .append("\nLines on screen: ").append(host.editor().getLineCount());
        if (selected != null) {
            DocStats x = DocStats.of(selected);
            m.append("\n\nSelection: ").append(x.words).append(" words, ").append(x.chars).append(" characters");
        }
        new AlertDialog.Builder(act).setTitle("Word count").setMessage(m.toString()).setPositiveButton("OK", null).show();
    }

    private void toast(String s) {
        Toast.makeText(act, s, Toast.LENGTH_SHORT).show();
    }
}
