package com.officelite.app.word;

import android.content.DialogInterface;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.Layout;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextWatcher;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.AlignmentSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.text.style.UnderlineSpan;
import android.view.Menu;
import android.view.MenuItem;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import android.graphics.Typeface;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import com.officelite.app.R;
import com.officelite.app.core.DocModel;
import com.officelite.app.core.DocxReader;
import com.officelite.app.core.DocxWriter;
import com.officelite.app.util.FileUtil;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

public class WordActivity extends AppCompatActivity {

    private static final String BULLET = "• ";

    private EditText editor;
    private TextView statusText;

    private Uri currentUri;
    private String docName = "Untitled";
    private boolean dirty;
    private boolean loading;

    private enum Pending { SAVE, PDF }

    private Pending pending = Pending.SAVE;

    private final ActivityResultLauncher<String> openLauncher =
            registerForActivityResult(new ActivityResultContracts.GetContent(), this::onOpenPicked);
    private final ActivityResultLauncher<String> createDocxLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument(FileUtil.DOCX_MIME), this::onCreatePicked);
    private final ActivityResultLauncher<String> createPdfLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/pdf"), this::onCreatePicked);

    private interface SpanTest {
        boolean matches(Object span);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_word);

        Toolbar tb = findViewById(R.id.toolbar);
        setSupportActionBar(tb);

        editor = findViewById(R.id.editor);
        statusText = findViewById(R.id.statusText);

        editor.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (!loading) dirty = true;
                updateStatus();
            }
        });

        findViewById(R.id.btnBold).setOnClickListener(v -> toggleStyle(Typeface.BOLD));
        findViewById(R.id.btnItalic).setOnClickListener(v -> toggleStyle(Typeface.ITALIC));
        findViewById(R.id.btnUnderline).setOnClickListener(v -> toggleUnderline());
        findViewById(R.id.btnSizeUp).setOnClickListener(v -> changeSize(2));
        findViewById(R.id.btnSizeDown).setOnClickListener(v -> changeSize(-2));
        findViewById(R.id.btnColor).setOnClickListener(v -> pickColor());
        findViewById(R.id.btnLeft).setOnClickListener(v -> setAlign(Layout.Alignment.ALIGN_NORMAL));
        findViewById(R.id.btnCenter).setOnClickListener(v -> setAlign(Layout.Alignment.ALIGN_CENTER));
        findViewById(R.id.btnRight).setOnClickListener(v -> setAlign(Layout.Alignment.ALIGN_OPPOSITE));
        findViewById(R.id.btnBullet).setOnClickListener(v -> toggleBullets());
        findViewById(R.id.btnH1).setOnClickListener(v -> applyHeading(20, true));
        findViewById(R.id.btnH2).setOnClickListener(v -> applyHeading(16, true));
        findViewById(R.id.btnNormal).setOnClickListener(v -> applyHeading(DocBridge.DEFAULT_PT, false));
        findViewById(R.id.btnFind).setOnClickListener(v -> showFind());

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                confirmDiscard(() -> finish());
            }
        });

        if (getIntent() != null && getIntent().getData() != null) {
            loadUri(getIntent().getData());
        } else {
            updateTitle();
            updateStatus();
        }
    }

    // ---------------------------------------------------------------- menu

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_word, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_new) {
            confirmDiscard(this::newDocument);
        } else if (id == R.id.action_open) {
            confirmDiscard(() -> openLauncher.launch("*/*"));
        } else if (id == R.id.action_save) {
            save();
        } else if (id == R.id.action_save_as) {
            pending = Pending.SAVE;
            createDocxLauncher.launch(docName + ".docx");
        } else if (id == R.id.action_pdf) {
            pending = Pending.PDF;
            createPdfLauncher.launch(docName + ".pdf");
        } else if (id == R.id.action_find) {
            showFind();
        } else {
            return super.onOptionsItemSelected(item);
        }
        return true;
    }

    // ------------------------------------------------------------ file I/O

    private void newDocument() {
        loading = true;
        editor.setText("");
        loading = false;
        currentUri = null;
        docName = "Untitled";
        dirty = false;
        updateTitle();
    }

    private void onOpenPicked(@Nullable Uri uri) {
        if (uri != null) loadUri(uri);
    }

    private void loadUri(Uri uri) {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("Cannot open file");
            DocModel m = new DocxReader().read(in);
            loading = true;
            editor.setText(DocBridge.toSpannable(m));
            loading = false;
            currentUri = uri;
            docName = FileUtil.baseName(FileUtil.displayName(this, uri));
            dirty = false;
            updateTitle();
            updateStatus();
        } catch (Exception ex) {
            loading = false;
            Toast.makeText(this, "Could not open file: " + ex.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void save() {
        if (currentUri == null) {
            pending = Pending.SAVE;
            createDocxLauncher.launch(docName + ".docx");
            return;
        }
        if (!writeDocx(currentUri)) {
            // The opened file may be read-only: offer Save As instead.
            pending = Pending.SAVE;
            createDocxLauncher.launch(docName + ".docx");
        }
    }

    private void onCreatePicked(@Nullable Uri uri) {
        if (uri == null) return;
        if (pending == Pending.PDF) {
            exportPdf(uri);
        } else if (writeDocx(uri)) {
            currentUri = uri;
            docName = FileUtil.baseName(FileUtil.displayName(this, uri));
            updateTitle();
        }
    }

    private boolean writeDocx(Uri uri) {
        try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IOException("Cannot write file");
            new DocxWriter().write(DocBridge.fromEditable(editor.getText()), out);
            dirty = false;
            updateTitle();
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show();
            return true;
        } catch (Exception ex) {
            Toast.makeText(this, "Could not save: " + ex.getMessage(), Toast.LENGTH_LONG).show();
            return false;
        }
    }

    private void exportPdf(Uri uri) {
        PdfDocument pdf = new PdfDocument();
        try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IOException("Cannot write file");
            final int pageW = 595, pageH = 842, margin = 48;
            final int contentW = pageW - 2 * margin, contentH = pageH - 2 * margin;

            SpannableStringBuilder text = new SpannableStringBuilder(editor.getText());
            // Editor sizes are in dp (pt * SCALE); the PDF canvas is in points.
            for (AbsoluteSizeSpan s : text.getSpans(0, text.length(), AbsoluteSizeSpan.class)) {
                int st = text.getSpanStart(s), en = text.getSpanEnd(s), fl = text.getSpanFlags(s);
                int pt = Math.round(s.getSize() / DocBridge.SCALE);
                text.removeSpan(s);
                text.setSpan(new AbsoluteSizeSpan(pt, false), st, en, fl);
            }
            TextPaint paint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
            paint.setColor(Color.BLACK);
            paint.setTextSize(DocBridge.DEFAULT_PT);
            StaticLayout layout = StaticLayout.Builder.obtain(text, 0, text.length(), paint, contentW).build();

            int lines = layout.getLineCount();
            int line = 0, pageNo = 1;
            do {
                int top = layout.getLineTop(line);
                int end = line;
                while (end < lines && layout.getLineBottom(end) - top <= contentH) end++;
                if (end == line) end++;
                int height = layout.getLineBottom(end - 1) - top;

                PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(pageW, pageH, pageNo++).create();
                PdfDocument.Page page = pdf.startPage(info);
                Canvas c = page.getCanvas();
                c.save();
                c.translate(margin, margin);
                c.clipRect(0, 0, contentW, height);
                c.translate(0, -top);
                layout.draw(c);
                c.restore();
                pdf.finishPage(page);
                line = end;
            } while (line < lines);

            pdf.writeTo(out);
            Toast.makeText(this, "PDF saved", Toast.LENGTH_SHORT).show();
        } catch (Exception ex) {
            Toast.makeText(this, "PDF export failed: " + ex.getMessage(), Toast.LENGTH_LONG).show();
        } finally {
            pdf.close();
        }
    }

    private void confirmDiscard(Runnable proceed) {
        if (!dirty) {
            proceed.run();
            return;
        }
        new AlertDialog.Builder(this)
                .setMessage("Discard unsaved changes?")
                .setPositiveButton("Discard", (d, w) -> proceed.run())
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ----------------------------------------------------------- formatting

    private boolean hasSelection() {
        if (editor.getSelectionStart() == editor.getSelectionEnd()) {
            Toast.makeText(this, "Select some text first", Toast.LENGTH_SHORT).show();
            return false;
        }
        return true;
    }

    private int selStart() {
        return Math.min(editor.getSelectionStart(), editor.getSelectionEnd());
    }

    private int selEnd() {
        return Math.max(editor.getSelectionStart(), editor.getSelectionEnd());
    }

    private static Object copyOf(Object span) {
        if (span instanceof StyleSpan) return new StyleSpan(((StyleSpan) span).getStyle());
        if (span instanceof UnderlineSpan) return new UnderlineSpan();
        if (span instanceof AbsoluteSizeSpan) {
            AbsoluteSizeSpan a = (AbsoluteSizeSpan) span;
            return new AbsoluteSizeSpan(a.getSize(), a.getDip());
        }
        if (span instanceof ForegroundColorSpan) return new ForegroundColorSpan(((ForegroundColorSpan) span).getForegroundColor());
        if (span instanceof AlignmentSpan.Standard) return new AlignmentSpan.Standard(((AlignmentSpan.Standard) span).getAlignment());
        return null;
    }

    /** Removes matching spans from [s,e), keeping the parts that stick out on either side. */
    private void clearSpans(Class<?> cls, int s, int e, SpanTest test) {
        Editable ed = editor.getText();
        for (Object sp : ed.getSpans(s, e, cls)) {
            if (test != null && !test.matches(sp)) continue;
            int st = ed.getSpanStart(sp), en = ed.getSpanEnd(sp), fl = ed.getSpanFlags(sp);
            ed.removeSpan(sp);
            if (st < s) {
                Object c = copyOf(sp);
                if (c != null) ed.setSpan(c, st, s, fl);
            }
            if (en > e) {
                Object c = copyOf(sp);
                if (c != null) ed.setSpan(c, e, en, fl);
            }
        }
    }

    private boolean covered(Class<?> cls, int s, int e, SpanTest test) {
        Editable ed = editor.getText();
        boolean[] on = new boolean[e - s];
        for (Object sp : ed.getSpans(s, e, cls)) {
            if (test != null && !test.matches(sp)) continue;
            int from = Math.max(s, ed.getSpanStart(sp)), to = Math.min(e, ed.getSpanEnd(sp));
            for (int i = from; i < to; i++) on[i - s] = true;
        }
        for (boolean b : on) if (!b) return false;
        return true;
    }

    private void toggleStyle(final int style) {
        if (!hasSelection()) return;
        int s = selStart(), e = selEnd();
        SpanTest t = sp -> (((StyleSpan) sp).getStyle() & style) != 0;
        if (covered(StyleSpan.class, s, e, t)) {
            clearSpans(StyleSpan.class, s, e, t);
        } else {
            editor.getText().setSpan(new StyleSpan(style), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        markChanged(s, e);
    }

    private void toggleUnderline() {
        if (!hasSelection()) return;
        int s = selStart(), e = selEnd();
        if (covered(UnderlineSpan.class, s, e, null)) {
            clearSpans(UnderlineSpan.class, s, e, null);
        } else {
            editor.getText().setSpan(new UnderlineSpan(), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        markChanged(s, e);
    }

    private int sizeAt(int pos) {
        Editable ed = editor.getText();
        for (AbsoluteSizeSpan a : ed.getSpans(pos, pos + 1, AbsoluteSizeSpan.class)) {
            if (ed.getSpanStart(a) <= pos && ed.getSpanEnd(a) > pos) {
                return Math.round(a.getSize() / DocBridge.SCALE);
            }
        }
        return DocBridge.DEFAULT_PT;
    }

    private void changeSize(int delta) {
        if (!hasSelection()) return;
        int s = selStart(), e = selEnd();
        applySize(s, e, Math.max(6, Math.min(72, sizeAt(s) + delta)));
        markChanged(s, e);
    }

    private void applySize(int s, int e, int pt) {
        clearSpans(AbsoluteSizeSpan.class, s, e, null);
        if (pt != DocBridge.DEFAULT_PT && e > s) {
            editor.getText().setSpan(new AbsoluteSizeSpan(Math.round(pt * DocBridge.SCALE), true), s, e,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private void pickColor() {
        if (!hasSelection()) return;
        final String[] names = {"Black", "Red", "Blue", "Green", "Orange", "Purple", "Gray"};
        final int[] colors = {0x000000, 0xD32F2F, 0x1565C0, 0x2E7D32, 0xEF6C00, 0x6A1B9A, 0x757575};
        new AlertDialog.Builder(this)
                .setTitle("Text colour")
                .setItems(names, (d, which) -> {
                    int s = selStart(), e = selEnd();
                    clearSpans(ForegroundColorSpan.class, s, e, null);
                    if (colors[which] != 0) {
                        editor.getText().setSpan(new ForegroundColorSpan(0xFF000000 | colors[which]), s, e,
                                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                    markChanged(s, e);
                })
                .show();
    }

    /** Start of the paragraph holding offset p. */
    private int paraStart(int p) {
        CharSequence t = editor.getText();
        int i = Math.min(p, t.length());
        while (i > 0 && t.charAt(i - 1) != '\n') i--;
        return i;
    }

    /** End of the paragraph holding offset p (index of its newline, or text length). */
    private int paraEnd(int p) {
        CharSequence t = editor.getText();
        int i = Math.min(p, t.length());
        while (i < t.length() && t.charAt(i) != '\n') i++;
        return i;
    }

    private void setAlign(Layout.Alignment a) {
        int s = paraStart(selStart());
        int e = paraEnd(selEnd());
        Editable ed = editor.getText();
        int eInc = Math.min(ed.length(), e + 1);
        clearSpans(AlignmentSpan.Standard.class, s, eInc, null);
        if (a != Layout.Alignment.ALIGN_NORMAL && eInc > s) {
            ed.setSpan(new AlignmentSpan.Standard(a), s, eInc, Spanned.SPAN_PARAGRAPH);
        }
        markChanged(s, e);
    }

    private void applyHeading(int pt, boolean bold) {
        int s = paraStart(selStart());
        int e = paraEnd(selEnd());
        if (e <= s) {
            Toast.makeText(this, "Type some text on the line first", Toast.LENGTH_SHORT).show();
            return;
        }
        applySize(s, e, pt);
        SpanTest boldTest = sp -> (((StyleSpan) sp).getStyle() & Typeface.BOLD) != 0;
        clearSpans(StyleSpan.class, s, e, boldTest);
        if (bold) editor.getText().setSpan(new StyleSpan(Typeface.BOLD), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        markChanged(s, e);
    }

    private void toggleBullets() {
        Editable ed = editor.getText();
        int s = paraStart(selStart());
        int e = paraEnd(selEnd());
        List<Integer> starts = new ArrayList<>();
        int p = s;
        while (true) {
            starts.add(p);
            int end = paraEnd(p);
            if (end >= e || end >= ed.length()) break;
            p = end + 1;
        }
        boolean allBulleted = true;
        for (int st : starts) {
            if (!startsWithBullet(ed, st)) {
                allBulleted = false;
                break;
            }
        }
        for (int i = starts.size() - 1; i >= 0; i--) {
            int st = starts.get(i);
            if (allBulleted) ed.delete(st, st + BULLET.length());
            else if (!startsWithBullet(ed, st)) ed.insert(st, BULLET);
        }
        dirty = true;
    }

    private static boolean startsWithBullet(CharSequence t, int at) {
        return t.length() >= at + BULLET.length() && t.subSequence(at, at + BULLET.length()).toString().equals(BULLET);
    }

    private void markChanged(int s, int e) {
        dirty = true;
        // Re-select so the editor redraws with the new spans.
        editor.setSelection(Math.min(s, editor.length()), Math.min(e, editor.length()));
        editor.invalidate();
    }

    // ------------------------------------------------------- find / replace

    private void showFind() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        final EditText find = new EditText(this);
        find.setHint("Find");
        find.setSingleLine(true);
        final EditText repl = new EditText(this);
        repl.setHint("Replace with");
        repl.setSingleLine(true);
        box.addView(find);
        box.addView(repl);

        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("Find and replace")
                .setView(box)
                .setPositiveButton("Find next", null)
                .setNeutralButton("Replace all", null)
                .setNegativeButton("Close", null)
                .create();
        dlg.show();
        dlg.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            String q = find.getText().toString();
            if (q.isEmpty()) return;
            if (!findNext(q)) Toast.makeText(this, "Not found", Toast.LENGTH_SHORT).show();
        });
        dlg.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener(v -> {
            String q = find.getText().toString();
            if (q.isEmpty()) return;
            int n = replaceAll(q, repl.getText().toString());
            Toast.makeText(this, n + " replaced", Toast.LENGTH_SHORT).show();
        });
    }

    private static int indexOfIgnoreCase(CharSequence text, String q, int from) {
        int n = q.length();
        for (int i = Math.max(0, from); i + n <= text.length(); i++) {
            if (regionMatches(text, i, q)) return i;
        }
        return -1;
    }

    private static boolean regionMatches(CharSequence text, int at, String q) {
        for (int k = 0; k < q.length(); k++) {
            char a = text.charAt(at + k), b = q.charAt(k);
            if (a != b && Character.toLowerCase(a) != Character.toLowerCase(b)) return false;
        }
        return true;
    }

    private boolean findNext(String q) {
        Editable ed = editor.getText();
        int from = selEnd();
        int i = indexOfIgnoreCase(ed, q, from);
        if (i < 0) i = indexOfIgnoreCase(ed, q, 0);
        if (i < 0) return false;
        editor.requestFocus();
        editor.setSelection(i, i + q.length());
        return true;
    }

    private int replaceAll(String q, String with) {
        Editable ed = editor.getText();
        List<Integer> hits = new ArrayList<>();
        int i = 0;
        while ((i = indexOfIgnoreCase(ed, q, i)) >= 0) {
            hits.add(i);
            i += q.length();
        }
        for (int k = hits.size() - 1; k >= 0; k--) {
            int at = hits.get(k);
            ed.replace(at, at + q.length(), with);
        }
        return hits.size();
    }

    // ---------------------------------------------------------------- misc

    private void updateTitle() {
        if (getSupportActionBar() != null) getSupportActionBar().setTitle(docName + ".docx");
    }

    private void updateStatus() {
        String t = editor.getText().toString().trim();
        int words = t.isEmpty() ? 0 : t.split("\\s+").length;
        statusText.setText(words + " words, " + editor.length() + " characters");
    }
}
