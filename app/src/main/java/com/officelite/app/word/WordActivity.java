package com.officelite.app.word;

import android.content.DialogInterface;
import android.view.View;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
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
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.SubscriptSpan;
import android.text.style.SuperscriptSpan;
import android.text.style.UnderlineSpan;
import android.view.Menu;
import android.view.MenuItem;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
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
import com.officelite.app.core.WordFormats;
import com.officelite.app.core.DocxWriter;
import com.officelite.app.util.FileUtil;
import com.officelite.app.util.RecentFiles;
import com.officelite.app.util.Draft;
import com.officelite.app.util.Ribbon;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.DateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

public class WordActivity extends AppCompatActivity {
    public static final String EXTRA_TEMPLATE = "template";


    private static final String BULLET = "• ";

    private RichEditText editor;
    private TextView statusText;

    private Uri currentUri;
    private String docName = "Untitled";
    private boolean dirty;
    private boolean loading;

    private static final int[] FONT_SIZES = {8, 9, 10, 11, 12, 14, 16, 18, 20, 24, 28, 32, 36, 48, 72};
    private static final String[] COLOR_NAMES = {"Automatic (black)", "Red", "Blue", "Green", "Orange", "Purple",
            "Gray", "White"};
    private static final int[] COLORS = {0x000000, 0xD32F2F, 0x1565C0, 0x2E7D32, 0xEF6C00, 0x6A1B9A, 0x757575,
            0xFFFFFF};
    private static final String[] HL_NAMES = {"No highlight", "Yellow", "Green", "Cyan", "Pink", "Orange"};
    private static final int[] HL_COLORS = {0, 0xFFFF00, 0x7CFC00, 0x00FFFF, 0xFFB6C1, 0xFFA500};

    private static final class Snapshot {
        final SpannableStringBuilder text;
        final int selStart, selEnd;

        Snapshot(SpannableStringBuilder text, int selStart, int selEnd) {
            this.text = text;
            this.selStart = selStart;
            this.selEnd = selEnd;
        }
    }

    private final ArrayDeque<Snapshot> undoStack = new ArrayDeque<>();
    private final ArrayDeque<Snapshot> redoStack = new ArrayDeque<>();
    private long lastUndoPush;
    private Button fontButton, sizeButton;
    private View chrome;
    private boolean fullScreen;

    private enum Pending { SAVE, PDF }

    private Pending pending = Pending.SAVE;

    /** Type of the opened file (docx, docm, dotx, dotm); "Save as" offers all four. */
    private String docVariant = "docx";
    private byte[] docVba;
    private String createMime = FileUtil.DOCX_MIME;

    private WordFormats.Type docType = WordFormats.Type.DOCX;

    /** Asks for the file type, then opens the system "save as" screen. */
    private void askSaveAs() {
        final java.util.List<WordFormats.Type> types = new java.util.ArrayList<>();
        for (WordFormats.Type t : WordFormats.Type.values()) if (t.writable()) types.add(t);
        final String[] labels = new String[types.size()];
        int sel = 0;
        for (int i = 0; i < labels.length; i++) {
            labels[i] = types.get(i).label;
            if (types.get(i) == docType) sel = i;
        }
        final int[] pick = {sel};
        new AlertDialog.Builder(this).setTitle("Save as type")
                .setSingleChoiceItems(labels, sel, (d, w) -> pick[0] = w)
                .setPositiveButton("Next", (d, w) -> {
                    docType = types.get(pick[0]);
                    docVariant = docType.ext;
                    pending = Pending.SAVE;
                    createMime = docType.mime();
                    createDocxLauncher.launch(docName + "." + docType.ext);
                })
                .setNegativeButton("Cancel", null).show();
    }

    private final ActivityResultLauncher<String[]> openLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onOpenPicked);
    private final ActivityResultLauncher<String> createDocxLauncher =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContract<String, Uri>() {
                @Override
                public android.content.Intent createIntent(android.content.Context c, String name) {
                    return new android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT)
                            .addCategory(android.content.Intent.CATEGORY_OPENABLE)
                            .setType(createMime).putExtra(android.content.Intent.EXTRA_TITLE, name);
                }

                @Override
                public Uri parseResult(int code, @Nullable android.content.Intent i) {
                    return code == RESULT_OK && i != null ? i.getData() : null;
                }
            }, this::onCreatePicked);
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
        chrome = findViewById(R.id.ribbonHost);
        statusText = findViewById(R.id.statusText);

        editor.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
                if (!loading) pushUndo(false);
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

        editor.setSelectionListener((st, en) -> updateRibbonState());
        buildRibbon();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (fullScreen) {
                    toggleFullScreen();
                    return;
                }
                confirmDiscard(() -> finish());
            }
        });

        if (getIntent() != null && getIntent().getData() != null) {
            loadUri(getIntent().getData());
        } else {
            int tpl = getIntent() == null ? 0 : getIntent().getIntExtra(EXTRA_TEMPLATE, 0);
            if (tpl > 0) {
                loading = true;
                editor.setText(DocBridge.toSpannable(com.officelite.app.core.Templates.doc(tpl)));
                loading = false;
            }
            updateTitle();
            updateStatus();
            if (tpl <= 0) offerDraftRestore();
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
            confirmDiscard(() -> openLauncher.launch(new String[]{"*/*"}));
        } else if (id == R.id.action_save) {
            save();
        } else if (id == R.id.action_save_as) {
            askSaveAs();
        } else if (id == R.id.action_pdf) {
            pending = Pending.PDF;
            createPdfLauncher.launch(docName + ".pdf");
        } else if (id == R.id.action_headings) {
            showHeadings();
        } else if (id == R.id.action_mono) {
            mono = !mono;
            applyMono();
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
        undoStack.clear();
        redoStack.clear();
        currentUri = null;
        docVariant = "docx";
        docType = WordFormats.Type.DOCX;
        docVba = null;
        docName = "Untitled";
        dirty = false;
        updateTitle();
    }

    private void onOpenPicked(@Nullable Uri uri) {
        if (uri != null) loadUri(uri);
    }

    private java.util.List<Integer> headingParas = new java.util.ArrayList<>();
    private java.util.List<String> headingTitles = new java.util.ArrayList<>();
    private boolean mono;

    /** Opens the file on a background thread behind a small "Opening" dialog, so big files do not freeze the screen. */
    private void loadUri(final Uri uri) {
        long size = -1;
        try (android.database.Cursor c = getContentResolver().query(uri, new String[]{android.provider.OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) size = c.getLong(0);
        } catch (Exception ignored) {
            // size unknown
        }
        if (size > 50L * 1024 * 1024) {
            new AlertDialog.Builder(this).setTitle("Large file")
                    .setMessage("This file is " + (size / (1024 * 1024)) + " MB. Opening it may be slow or run out of memory on this phone. Open anyway?")
                    .setPositiveButton("Open", (d, w) -> loadNow(uri)).setNegativeButton("Cancel", null).show();
            return;
        }
        loadNow(uri);
    }

    private void loadNow(final Uri uri) {
        final String shownName = FileUtil.displayName(this, uri);
        final AlertDialog wait = new AlertDialog.Builder(this).setMessage("Opening " + shownName + " …").setCancelable(false).create();
        wait.show();
        new Thread(() -> {
            WordFormats.Loaded ld = null;
            String err = null;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("Cannot open file");
                ld = WordFormats.read(in, shownName);
            } catch (OutOfMemoryError oom) {
                err = "The file is too big for this phone's memory.";
            } catch (Exception ex) {
                err = friendly(ex);
            }
            final WordFormats.Loaded fl = ld;
            final String fe = err;
            runOnUiThread(() -> {
                try {
                    wait.dismiss();
                } catch (Exception ignored) {
                    // activity may be gone
                }
                if (fe != null) {
                    Toast.makeText(this, fe, Toast.LENGTH_LONG).show();
                    return;
                }
                if (fl.type == WordFormats.Type.PDF) {
                    openPdf(uri);
                    return;
                }
                showLoaded(fl, uri, shownName);
            });
        }).start();
    }

    private static String friendly(Exception ex) {
        String m = ex.getMessage() == null ? "" : ex.getMessage();
        if (m.toLowerCase(java.util.Locale.ROOT).contains("password")) return "This file is password protected. Remove the password first.";
        return "Could not open file: " + (m.isEmpty() ? ex.getClass().getSimpleName() : m);
    }

    private void showLoaded(WordFormats.Loaded ld, Uri uri, String shownName) {
        try {
            DocModel m = ld.doc;
            docType = ld.type;
            docVariant = ld.type.ext;
            docVba = m.vba;
            loading = true;
            editor.setText(DocBridge.toSpannable(m));
            loading = false;
            mono = ld.type == WordFormats.Type.TXT;
            applyMono();
            headingParas.clear();
            headingTitles.clear();
            for (int i = 0; i < m.paras.size(); i++) {
                DocModel.Para p = m.paras.get(i);
                String t = p.text().trim();
                if (t.isEmpty() || t.length() > 90 || p.runs.isEmpty()) continue;
                boolean head = true;
                for (DocModel.Run r : p.runs) if (!((r.bold && r.sizePt >= 13) || r.sizePt >= 14)) head = false;
                if (head) {
                    headingParas.add(i);
                    headingTitles.add(t);
                }
            }
            undoStack.clear();
            redoStack.clear();
            currentUri = uri;
            docName = FileUtil.baseName(shownName);
            RecentFiles.add(this, uri, shownName);
            dirty = false;
            updateTitle();
            updateStatus();
        } catch (Exception ex) {
            loading = false;
            Toast.makeText(this, friendly(ex), Toast.LENGTH_LONG).show();
        }
    }

    private void applyMono() {
        editor.setTypeface(mono ? Typeface.MONOSPACE : Typeface.DEFAULT);
    }

    private void showHeadings() {
        if (headingTitles.isEmpty()) {
            Toast.makeText(this, "No headings found in this document", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Go to heading")
                .setItems(headingTitles.toArray(new String[0]), (d, w) -> {
                    String all = editor.getText().toString();
                    int line = headingParas.get(w), pos = 0;
                    for (int i = 0; i < line; i++) {
                        int nl = all.indexOf('\n', pos);
                        if (nl < 0) break;
                        pos = nl + 1;
                    }
                    editor.requestFocus();
                    editor.setSelection(Math.min(pos, editor.length()));
                }).show();
    }

    private void save() {
        if (currentUri == null) {
            askSaveAs();
            return;
        }
        // The opened file may be read-only: offer Save As instead.
        if (!writeDocx(currentUri)) askSaveAs();
    }

    private void onCreatePicked(@Nullable Uri uri) {
        if (uri == null) return;
        if (pending == Pending.PDF) {
            exportPdf(uri);
        } else if (writeDocx(uri)) {
            currentUri = uri;
            docName = FileUtil.baseName(FileUtil.displayName(this, uri));
            RecentFiles.add(this, uri, FileUtil.displayName(this, uri));
            updateTitle();
        }
    }

    private boolean writeDocx(Uri uri) {
        try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IOException("Cannot write file");
            DocModel dm = DocBridge.fromEditable(editor.getText());
            dm.vba = docVba;
            WordFormats.write(dm, docType, docName, out);
            dirty = false;
            updateTitle();
            boolean lost = docVba != null && !(docType == WordFormats.Type.DOCM || docType == WordFormats.Type.DOTM);
            String note = lost ? "Saved (macros removed: this type cannot hold macros)" : lossNote(docType);
            Toast.makeText(this, note == null ? "Saved" : note, note == null ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show();
            return true;
        } catch (Exception ex) {
            Toast.makeText(this, "Could not save: " + ex.getMessage(), Toast.LENGTH_LONG).show();
            return false;
        }
    }

    private static String lossNote(WordFormats.Type t) {
        switch (t) {
            case TXT: return "Saved as plain text (formatting is not kept in this type)";
            case EPUB: return "Saved as e-book (alignment, colours and fonts are simplified)";
            default: return null;
        }
    }

    private void openPdf(Uri uri) {
        android.content.Intent i = new android.content.Intent(this, com.officelite.app.word.PdfActivity.class);
        i.setData(uri);
        i.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(i);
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

    // ----------------------------------------------------------- undo / redo

    private void pushUndo(boolean force) {
        long now = SystemClock.uptimeMillis();
        if (!force && now - lastUndoPush < 800 && !undoStack.isEmpty()) return;
        lastUndoPush = now;
        undoStack.push(new Snapshot(new SpannableStringBuilder(editor.getText()),
                editor.getSelectionStart(), editor.getSelectionEnd()));
        while (undoStack.size() > 60) undoStack.removeLast();
        redoStack.clear();
    }

    private void restore(Snapshot s) {
        loading = true;
        editor.setText(s.text);
        loading = false;
        int len = editor.length();
        editor.setSelection(Math.max(0, Math.min(s.selStart, len)), Math.max(0, Math.min(s.selEnd, len)));
        dirty = true;
        updateStatus();
        updateRibbonState();
    }

    private void undo() {
        if (undoStack.isEmpty()) {
            Toast.makeText(this, "Nothing to undo", Toast.LENGTH_SHORT).show();
            return;
        }
        redoStack.push(new Snapshot(new SpannableStringBuilder(editor.getText()),
                editor.getSelectionStart(), editor.getSelectionEnd()));
        restore(undoStack.pop());
        lastUndoPush = 0;
    }

    private void redo() {
        if (redoStack.isEmpty()) {
            Toast.makeText(this, "Nothing to redo", Toast.LENGTH_SHORT).show();
            return;
        }
        undoStack.push(new Snapshot(new SpannableStringBuilder(editor.getText()),
                editor.getSelectionStart(), editor.getSelectionEnd()));
        restore(redoStack.pop());
        lastUndoPush = 0;
    }

    // ------------------------------------------------------- Home tab extras

    private interface SpanMaker {
        Object make();
    }

    private void toggleChar(Class<?> cls, SpanMaker maker) {
        pushUndo(true);
        int[] r = formatRange();
        if (covered(cls, r[0], r[1], null)) clearSpans(cls, r[0], r[1], null);
        else applySpan(maker.make(), r[0], r[1]);
        afterFormat(r);
    }

    private void toggleScript(boolean sup) {
        pushUndo(true);
        int[] r = formatRange();
        Class<?> want = sup ? SuperscriptSpan.class : SubscriptSpan.class;
        boolean had = covered(want, r[0], r[1], null);
        clearSpans(SuperscriptSpan.class, r[0], r[1], null);
        clearSpans(SubscriptSpan.class, r[0], r[1], null);
        if (!had) applySpan(sup ? new SuperscriptSpan() : new SubscriptSpan(), r[0], r[1]);
        afterFormat(r);
    }

    // Format painter
    private List<Object> painter;

    private static final Class<?>[] CHAR_CLASSES = {StyleSpan.class, UnderlineSpan.class, StrikethroughSpan.class, SuperscriptSpan.class,
            SubscriptSpan.class, AbsoluteSizeSpan.class, ForegroundColorSpan.class, BackgroundColorSpan.class, DocFontSpan.class,
            ParaSpans.UlKind.class};

    /** Marks paragraphs as justified; the file keeps it, the editor itself still draws them left-aligned. */
    private void justify() {
        pushUndo(true);
        Editable ed = editor.getText();
        boolean all = true;
        List<Integer> starts = paragraphStarts();
        for (int st : starts) {
            boolean has = ed.getSpans(st, Math.min(ed.length(), st + 1), ParaSpans.Justify.class).length > 0;
            if (!has) all = false;
        }
        for (int st : starts) {
            int pe = Math.min(ed.length(), paraEnd(st) + 1);
            for (ParaSpans.Justify j : ed.getSpans(st, Math.min(ed.length(), st + 1), ParaSpans.Justify.class)) ed.removeSpan(j);
            for (AlignmentSpan.Standard a : ed.getSpans(st, pe, AlignmentSpan.Standard.class)) ed.removeSpan(a);
            if (!all && pe > st) ed.setSpan(new ParaSpans.Justify(), st, pe, Spanned.SPAN_PARAGRAPH);
        }
        dirty = true;
        Toast.makeText(this, all ? "Justify off" : "Justify on (shown left-aligned here, saved in the file)", Toast.LENGTH_SHORT).show();
    }

    private void formatPainter() {
        int[] r = formatRange();
        if (painter == null) {
            Editable ed = editor.getText();
            int pos = r[0] == r[1] ? Math.max(0, r[0] - 1) : r[0];
            painter = new ArrayList<>();
            for (Class<?> c : CHAR_CLASSES) {
                for (Object sp : ed.getSpans(pos, Math.min(ed.length(), pos + 1), c)) {
                    if (ed.getSpanStart(sp) <= pos && ed.getSpanEnd(sp) > pos) {
                        Object cp = copyOf(sp);
                        if (cp != null) painter.add(cp);
                    }
                }
            }
            Toast.makeText(this, "Format copied. Select the text to format and tap Painter again", Toast.LENGTH_LONG).show();
            return;
        }
        if (r[0] == r[1]) {
            Toast.makeText(this, "Select the text first (tap Painter again to cancel)", Toast.LENGTH_SHORT).show();
            if (painterTaps++ > 0) {
                painter = null;
                painterTaps = 0;
            }
            return;
        }
        pushUndo(true);
        for (Class<?> c : CHAR_CLASSES) clearSpans(c, r[0], r[1], null);
        for (Object sp : painter) {
            Object cp = copyOf(sp);
            if (cp != null) applySpan(cp, r[0], r[1]);
        }
        painter = null;
        painterTaps = 0;
        afterFormat(r);
    }

    private int painterTaps;

    private void pasteSpecial() {
        final String[] items = {"Keep source formatting", "Unformatted text"};
        new AlertDialog.Builder(this).setTitle("Paste special")
                .setItems(items, (d, w) -> {
                    pushUndo(true);
                    editor.onTextContextMenuItem(w == 0 ? android.R.id.paste : android.R.id.pasteAsPlainText);
                    dirty = true;
                }).show();
    }

    // Indent, lists
    private static final String[] BULLETS = {"• ", "◦ ", "▪ "};

    private int indentOf(int ps) {
        Editable ed = editor.getText();
        for (ParaSpans.Indent a : ed.getSpans(ps, Math.min(ed.length(), ps + 1), ParaSpans.Indent.class)) {
            if (ed.getSpanStart(a) <= ps) return a.pt;
        }
        return 0;
    }

    private void setIndent(int ps, int pt) {
        Editable ed = editor.getText();
        int pe = Math.min(ed.length(), paraEnd(ps) + 1);
        for (ParaSpans.Indent a : ed.getSpans(ps, Math.min(ed.length(), ps + 1), ParaSpans.Indent.class)) ed.removeSpan(a);
        if (pt > 0 && pe > ps) ed.setSpan(new ParaSpans.Indent(pt), ps, pe, Spanned.SPAN_PARAGRAPH);
    }

    private void changeIndent(int delta) {
        pushUndo(true);
        Editable ed = editor.getText();
        List<Integer> starts = paragraphStarts();
        for (int i = starts.size() - 1; i >= 0; i--) {
            int st = starts.get(i);
            int level = Math.max(0, Math.min(8, indentOf(st) / 36 + (delta > 0 ? 1 : -1)));
            setIndent(st, level * 36);
            for (String b : BULLETS) {
                if (startsWith(ed, st, b)) {
                    String want = BULLETS[level % BULLETS.length];
                    if (!want.equals(b)) ed.replace(st, st + b.length(), want);
                    break;
                }
            }
        }
        dirty = true;
        editor.invalidate();
    }

    /** Leading tabs become indent levels with a bullet per level. */
    private void multilevelList() {
        pushUndo(true);
        Editable ed = editor.getText();
        List<Integer> starts = paragraphStarts();
        for (int i = starts.size() - 1; i >= 0; i--) {
            int st = starts.get(i);
            int tabs = 0;
            while (st + tabs < ed.length() && ed.charAt(st + tabs) == '\t') tabs++;
            if (tabs > 0) ed.delete(st, st + tabs);
            int level = Math.max(0, Math.min(8, tabs > 0 ? tabs : indentOf(st) / 36));
            int num = numberPrefixLength(ed, st);
            boolean has = false;
            for (String b : BULLETS) if (startsWith(ed, st, b)) {
                ed.delete(st, st + b.length());
                break;
            }
            if (num > 0) ed.delete(st, st + num);
            ed.insert(st, BULLETS[level % BULLETS.length]);
            setIndent(st, level * 36);
        }
        dirty = true;
        editor.invalidate();
        Toast.makeText(this, "Tip: type Tab at the start of a line, then tap Multilevel to nest it", Toast.LENGTH_LONG).show();
    }

    private void showMarksToggle() {
        editor.showMarks = !editor.showMarks;
        editor.invalidate();
    }

    private void lineSpacing() {
        final String[] names = {"1.0", "1.15", "1.5", "2.0", "2.5", "3.0"};
        final int[] pct = {100, 115, 150, 200, 250, 300};
        new AlertDialog.Builder(this).setTitle("Line spacing").setItems(names, (d, w) -> {
            pushUndo(true);
            Editable ed = editor.getText();
            for (int st : paragraphStarts()) {
                int pe = Math.min(ed.length(), paraEnd(st) + 1);
                for (ParaSpans.Spacing a : ed.getSpans(st, Math.min(ed.length(), st + 1), ParaSpans.Spacing.class)) ed.removeSpan(a);
                if (pct[w] != 100 && pe > st) ed.setSpan(new ParaSpans.Spacing(pct[w]), st, pe, Spanned.SPAN_PARAGRAPH);
            }
            dirty = true;
            editor.invalidate();
        }).show();
    }

    private void setBox(Integer shade, Boolean border) {
        pushUndo(true);
        Editable ed = editor.getText();
        for (int st : paragraphStarts()) {
            int pe = Math.min(ed.length(), paraEnd(st) + 1);
            int curShade = 0;
            boolean curBorder = false;
            for (ParaSpans.Box a : ed.getSpans(st, Math.min(ed.length(), st + 1), ParaSpans.Box.class)) {
                curShade = a.shade;
                curBorder = a.border;
                ed.removeSpan(a);
            }
            int ns = shade != null ? shade : curShade;
            boolean nb = border != null ? border : curBorder;
            if ((ns != 0 || nb) && pe > st) ed.setSpan(new ParaSpans.Box(ns, nb), st, pe, Spanned.SPAN_PARAGRAPH);
        }
        dirty = true;
        editor.invalidate();
    }

    private void chooseShading() {
        new AlertDialog.Builder(this).setTitle("Paragraph shading")
                .setItems(HL_NAMES, (d, w) -> setBox(HL_COLORS[w] == 0 ? 0 : HL_COLORS[w], null)).show();
    }

    private void toggleBorder() {
        Editable ed = editor.getText();
        int st = paraStart(selStart());
        boolean has = false;
        for (ParaSpans.Box a : ed.getSpans(st, Math.min(ed.length(), st + 1), ParaSpans.Box.class)) has = a.border;
        setBox(null, !has);
    }

    private void sortParagraphs() {
        final int s = paraStart(selStart()), e = paraEnd(selEnd());
        if (paragraphStarts().size() < 2) {
            Toast.makeText(this, "Select two or more paragraphs to sort", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Sort paragraphs")
                .setItems(new String[]{"A to Z", "Z to A"}, (d, w) -> {
                    pushUndo(true);
                    Editable ed = editor.getText();
                    List<SpannableStringBuilder> parts = new ArrayList<>();
                    for (int st : paragraphStarts()) parts.add(new SpannableStringBuilder(ed.subSequence(st, paraEnd(st))));
                    java.util.Collections.sort(parts, (a, b) -> a.toString().compareToIgnoreCase(b.toString()));
                    if (w == 1) java.util.Collections.reverse(parts);
                    SpannableStringBuilder joined = new SpannableStringBuilder();
                    for (int i = 0; i < parts.size(); i++) {
                        joined.append(parts.get(i));
                        if (i < parts.size() - 1) joined.append('\n');
                    }
                    ed.replace(s, e, joined);
                    dirty = true;
                }).show();
    }

    // Styles
    private static final class StyleDef {
        final String name;
        final int pt;
        final boolean bold, italic;
        final int color, align, indent;
        final boolean box;

        StyleDef(String name, int pt, boolean bold, boolean italic, int color, int align, int indent, boolean box) {
            this.name = name;
            this.pt = pt;
            this.bold = bold;
            this.italic = italic;
            this.color = color;
            this.align = align;
            this.indent = indent;
            this.box = box;
        }
    }

    private static final StyleDef[] STYLES = {
            new StyleDef("Normal", 11, false, false, 0, 0, 0, false),
            new StyleDef("No Spacing", 11, false, false, 0, 0, 0, false),
            new StyleDef("Title", 26, true, false, 0x1F3864, 0, 0, false),
            new StyleDef("Subtitle", 15, false, true, 0x595959, 0, 0, false),
            new StyleDef("Heading 1", 16, true, false, 0x2F5496, 0, 0, false),
            new StyleDef("Heading 2", 13, true, false, 0x2F5496, 0, 0, false),
            new StyleDef("Heading 3", 12, true, false, 0x1F3763, 0, 0, false),
            new StyleDef("Heading 4", 11, true, true, 0x2F5496, 0, 0, false),
            new StyleDef("Heading 5", 11, true, false, 0x2F5496, 0, 0, false),
            new StyleDef("Heading 6", 11, true, false, 0x1F3763, 0, 0, false),
            new StyleDef("Heading 7", 11, true, true, 0x1F3763, 0, 0, false),
            new StyleDef("Heading 8", 10, true, true, 0x272727, 0, 0, false),
            new StyleDef("Heading 9", 10, true, true, 0x272727, 0, 0, false),
            new StyleDef("Quote", 11, false, true, 0x404040, 1, 36, false),
            new StyleDef("Intense Quote", 11, true, true, 0x2F5496, 1, 36, true),
            new StyleDef("List Paragraph", 11, false, false, 0, 0, 36, false),
    };

    private void stylesGallery() {
        final String[] names = new String[STYLES.length];
        final CharSequence[] shown = new CharSequence[STYLES.length];
        for (int i = 0; i < STYLES.length; i++) {
            StyleDef d = STYLES[i];
            names[i] = d.name;
            SpannableStringBuilder sb = new SpannableStringBuilder(d.name);
            sb.setSpan(new AbsoluteSizeSpan(Math.min(24, Math.max(13, d.pt)), true), 0, sb.length(), 0);
            if (d.bold) sb.setSpan(new StyleSpan(Typeface.BOLD), 0, sb.length(), 0);
            if (d.italic) sb.setSpan(new StyleSpan(Typeface.ITALIC), 0, sb.length(), 0);
            if (d.color != 0) sb.setSpan(new ForegroundColorSpan(0xFF000000 | d.color), 0, sb.length(), 0);
            shown[i] = sb;
        }
        android.widget.ArrayAdapter<CharSequence> ad = new android.widget.ArrayAdapter<>(this, android.R.layout.simple_list_item_1, shown);
        new AlertDialog.Builder(this).setTitle("Styles").setAdapter(ad, (d, w) -> applyStyle(STYLES[w])).show();
    }

    private void underlineStyle() {
        final String[] names = {"None", "Single", "Double", "Dotted", "Dashed", "Wavy", "Thick"};
        new AlertDialog.Builder(this).setTitle("Underline style").setItems(names, (d, w) -> {
            pushUndo(true);
            int[] r = formatRange();
            clearSpans(UnderlineSpan.class, r[0], r[1], null);
            clearSpans(ParaSpans.UlKind.class, r[0], r[1], null);
            if (w == 1) applySpan(new UnderlineSpan(), r[0], r[1]);
            else if (w > 1) applySpan(new ParaSpans.UlKind(w - 1), r[0], r[1]);
            afterFormat(r);
        }).show();
    }

    private void applyStyle(StyleDef d) {
        pushUndo(true);
        Editable ed = editor.getText();
        int s = paraStart(selStart()), e = paraEnd(selEnd());
        for (Class<?> c : CHAR_CLASSES) clearSpans(c, s, e, null);
        if (e > s) {
            applySize(s, e, d.pt);
            if (d.bold) applySpan(new StyleSpan(Typeface.BOLD), s, e);
            if (d.italic) applySpan(new StyleSpan(Typeface.ITALIC), s, e);
            if (d.color != 0) applySpan(new ForegroundColorSpan(0xFF000000 | d.color), s, e);
        }
        int eInc = Math.min(ed.length(), e + 1);
        for (AlignmentSpan.Standard a : ed.getSpans(s, eInc, AlignmentSpan.Standard.class)) ed.removeSpan(a);
        if (d.align == 1 && eInc > s) ed.setSpan(new AlignmentSpan.Standard(Layout.Alignment.ALIGN_CENTER), s, eInc, Spanned.SPAN_PARAGRAPH);
        for (int st : paragraphStarts()) {
            for (ParaSpans.Named nm : ed.getSpans(st, Math.min(ed.length(), st + 1), ParaSpans.Named.class)) ed.removeSpan(nm);
            int npe = Math.min(ed.length(), paraEnd(st) + 1);
            if (!d.name.equals("Normal") && npe > st) ed.setSpan(new ParaSpans.Named(d.name.replace(" ", "")), st, npe, Spanned.SPAN_PARAGRAPH);
            setIndent(st, d.indent);
            int pe = Math.min(ed.length(), paraEnd(st) + 1);
            for (ParaSpans.Box a : ed.getSpans(st, Math.min(ed.length(), st + 1), ParaSpans.Box.class)) ed.removeSpan(a);
            if (d.box && pe > st) ed.setSpan(new ParaSpans.Box(0, true), st, pe, Spanned.SPAN_PARAGRAPH);
        }
        afterFormat(new int[]{s, e});
    }

    // Select similar formatting
    private String sigAt(Editable ed, int i) {
        StringBuilder sb = new StringBuilder();
        for (Object sp : ed.getSpans(i, i + 1, Object.class)) {
            if (ed.getSpanStart(sp) > i || ed.getSpanEnd(sp) <= i) continue;
            if (sp instanceof StyleSpan) sb.append("S").append(((StyleSpan) sp).getStyle());
            else if (sp instanceof UnderlineSpan) sb.append("U");
            else if (sp instanceof ParaSpans.UlKind) sb.append("U").append(((ParaSpans.UlKind) sp).kind);
            else if (sp instanceof StrikethroughSpan) sb.append("X");
            else if (sp instanceof SuperscriptSpan) sb.append("^");
            else if (sp instanceof SubscriptSpan) sb.append("_");
            else if (sp instanceof AbsoluteSizeSpan) sb.append("Z").append(((AbsoluteSizeSpan) sp).getSize());
            else if (sp instanceof ForegroundColorSpan) sb.append("C").append(((ForegroundColorSpan) sp).getForegroundColor());
            else if (sp instanceof BackgroundColorSpan) sb.append("H").append(((BackgroundColorSpan) sp).getBackgroundColor());
            else if (sp instanceof DocFontSpan) sb.append("F").append(((DocFontSpan) sp).name);
            sb.append(';');
        }
        char[] cs = sb.toString().toCharArray();
        // order of getSpans is not stable: sort the pieces
        String[] parts = sb.toString().split(";");
        java.util.Arrays.sort(parts);
        return java.util.Arrays.toString(parts);
    }

    /** Android allows a single selection, so each tap jumps to the next piece of text that looks the same. */
    private void selectSimilar() {
        Editable ed = editor.getText();
        int len = ed.length();
        if (len == 0) return;
        int base = selStart() == selEnd() ? Math.max(0, Math.min(len - 1, selStart() - 1)) : selStart();
        String sig = sigAt(ed, base);
        int from = selStart() == selEnd() ? selEnd() : selEnd();
        for (int pass = 0; pass < 2; pass++) {
            int i = pass == 0 ? from : 0;
            int limit = pass == 0 ? len : Math.min(len, from);
            while (i < limit) {
                if (ed.charAt(i) != '\n' && sigAt(ed, i).equals(sig) && !(i >= selStart() && i < selEnd())) {
                    int j = i;
                    while (j < len && ed.charAt(j) != '\n' && sigAt(ed, j).equals(sig)) j++;
                    editor.requestFocus();
                    editor.setSelection(i, j);
                    return;
                }
                i++;
            }
        }
        Toast.makeText(this, "No other text with the same formatting", Toast.LENGTH_SHORT).show();
    }

    // ----------------------------------------------------------------- ribbon

    private void buildRibbon() {
        Ribbon ribbon = new Ribbon(this, (LinearLayout) findViewById(R.id.ribbonTabs),
                (FrameLayout) findViewById(R.id.ribbonHost), 0xFF1A56B0);

        Ribbon.Page home = ribbon.page("Home");
        home.button("Undo", this::undo);
        home.button("Redo", this::redo);
        home.separator();
        fontButton = home.button("Calibri", this::chooseFont);
        sizeButton = home.button("11", this::chooseSize);
        home.button("A−", () -> stepSize(-1));
        home.button("A+", () -> stepSize(1));
        home.separator();
        home.styledButton("B", Typeface.BOLD, () -> toggleStyle(Typeface.BOLD));
        home.styledButton("I", Typeface.ITALIC, () -> toggleStyle(Typeface.ITALIC));
        home.button("U", this::toggleUnderline);
        home.button("U style", this::underlineStyle);
        home.button("S\u0336", () -> toggleChar(StrikethroughSpan.class, StrikethroughSpan::new));
        home.button("x\u2082", () -> toggleScript(false));
        home.button("x\u00B2", () -> toggleScript(true));
        home.button("Colour", this::chooseColor);
        home.button("Highlight", this::chooseHighlight);
        home.separator();
        home.button("Left", () -> setAlign(Layout.Alignment.ALIGN_NORMAL));
        home.button("Centre", () -> setAlign(Layout.Alignment.ALIGN_CENTER));
        home.button("Right", () -> setAlign(Layout.Alignment.ALIGN_OPPOSITE));
        home.button("Justify", this::justify);
        home.separator();
        home.button("Bullets", this::toggleBullets);
        home.button("Numbering", this::toggleNumbering);
        home.button("Multilevel", this::multilevelList);
        home.button("\u2190 Indent", () -> changeIndent(-1));
        home.button("Indent \u2192", () -> changeIndent(1));
        home.button("Sort", this::sortParagraphs);
        home.button("\u00B6", this::showMarksToggle);
        home.button("Line spacing", this::lineSpacing);
        home.button("Shading", this::chooseShading);
        home.button("Border", this::toggleBorder);
        home.separator();
        home.button("Painter", this::formatPainter);
        home.button("Paste special", this::pasteSpecial);
        home.button("Styles", this::stylesGallery);
        home.separator();
        home.button("Title", () -> applyHeading(20, true));
        home.button("Heading", () -> applyHeading(16, true));
        home.button("Normal", () -> applyHeading(DocBridge.DEFAULT_PT, false));
        home.button("Clear format", this::clearFormatting);

        Ribbon.Page insert = ribbon.page("Insert");
        insert.button("Date", () -> insertText(DateFormat.getDateInstance(DateFormat.LONG).format(new Date())));
        insert.button("Time", () -> insertText(DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date())));
        insert.button("Symbol", this::chooseSymbol);
        insert.button("Line", () -> insertText("\n──────────────────\n"));
        insert.button("Tab", () -> insertText("\t"));
        insert.button("Table (3x3)", () -> insertText("\n\t\t\n\t\t\n\t\t\n"));

        Ribbon.Page edit = ribbon.page("Edit");
        edit.button("Select all", () -> editor.selectAll());
        edit.button("Cut", () -> editor.onTextContextMenuItem(android.R.id.cut));
        edit.button("Copy", () -> editor.onTextContextMenuItem(android.R.id.copy));
        edit.button("Paste", () -> editor.onTextContextMenuItem(android.R.id.paste));
        edit.separator();
        edit.button("Find & replace", this::showFind);
        edit.button("UPPERCASE", () -> changeCase(0));
        edit.button("lowercase", () -> changeCase(1));
        edit.button("Capitalise", () -> changeCase(2));
        edit.button("Sentence case", () -> changeCase(3));
        edit.button("tOGGLE cASE", () -> changeCase(4));
        edit.button("Select similar", this::selectSimilar);

        Ribbon.Page view = ribbon.page("View");
        view.button("Word count", this::showWordCount);
        view.button("Full screen", this::toggleFullScreen);
        view.button("Text size +", () -> baseTextSize(2));
        view.button("Text size −", () -> baseTextSize(-2));
    }

    private float baseSp = 15f;

    private void baseTextSize(float delta) {
        baseSp = Math.max(10f, Math.min(32f, baseSp + delta));
        editor.setTextSize(baseSp);
    }

    private void toggleFullScreen() {
        fullScreen = !fullScreen;
        View tabs = findViewById(R.id.ribbonTabs);
        View bar = findViewById(R.id.toolbar);
        int vis = fullScreen ? View.GONE : View.VISIBLE;
        tabs.setVisibility(vis);
        chrome.setVisibility(vis);
        bar.setVisibility(vis);
        statusText.setVisibility(vis);
        if (fullScreen) Toast.makeText(this, "Press back to leave full screen", Toast.LENGTH_SHORT).show();
    }

    private void showWordCount() {
        String t = editor.getText().toString().trim();
        int words = t.isEmpty() ? 0 : t.split("\\s+").length;
        int paras = editor.getText().toString().split("\n", -1).length;
        new AlertDialog.Builder(this).setTitle("Word count")
                .setMessage(words + " words\n" + editor.length() + " characters\n" + paras + " paragraphs")
                .setPositiveButton("OK", null).show();
    }

    private void updateRibbonState() {
        if (fontButton == null || sizeButton == null) return;
        int pos = Math.max(0, Math.min(selStart(), editor.length()));
        String font = "Calibri";
        Editable ed = editor.getText();
        int from = Math.max(0, pos - 1), to = Math.min(ed.length(), pos + 1);
        if (to > from) {
            for (DocFontSpan f : ed.getSpans(from, to, DocFontSpan.class)) {
                if (ed.getSpanStart(f) <= pos && ed.getSpanEnd(f) >= pos) font = f.name;
            }
        }
        fontButton.setText(font);
        sizeButton.setText(String.valueOf(sizeAt(pos)));
    }

    // ----------------------------------------------------------- formatting

    private int selStart() {
        return Math.min(editor.getSelectionStart(), editor.getSelectionEnd());
    }

    private int selEnd() {
        return Math.max(editor.getSelectionStart(), editor.getSelectionEnd());
    }

    /**
     * The range a character format applies to: the selection, or the word under the cursor.
     * If neither exists the range is empty (a "typing" format at the cursor).
     */
    private int[] formatRange() {
        int s = selStart(), e = selEnd();
        if (s != e) return new int[]{s, e};
        CharSequence t = editor.getText();
        int a = s, b = s;
        while (a > 0 && Character.isLetterOrDigit(t.charAt(a - 1))) a--;
        while (b < t.length() && Character.isLetterOrDigit(t.charAt(b))) b++;
        return new int[]{a, b};
    }

    private void applySpan(Object span, int s, int e) {
        int flags = s == e ? Spanned.SPAN_INCLUSIVE_INCLUSIVE : DocBridge.FLAGS;
        editor.getText().setSpan(span, s, e, flags);
    }

    private static Object copyOf(Object span) {
        if (span instanceof StyleSpan) return new StyleSpan(((StyleSpan) span).getStyle());
        if (span instanceof UnderlineSpan) return new UnderlineSpan();
        if (span instanceof StrikethroughSpan) return new StrikethroughSpan();
        if (span instanceof ParaSpans.UlKind) return new ParaSpans.UlKind(((ParaSpans.UlKind) span).kind);
        if (span instanceof SuperscriptSpan) return new SuperscriptSpan();
        if (span instanceof SubscriptSpan) return new SubscriptSpan();
        if (span instanceof AbsoluteSizeSpan) {
            AbsoluteSizeSpan a = (AbsoluteSizeSpan) span;
            return new AbsoluteSizeSpan(a.getSize(), a.getDip());
        }
        if (span instanceof ForegroundColorSpan) return new ForegroundColorSpan(((ForegroundColorSpan) span).getForegroundColor());
        if (span instanceof BackgroundColorSpan) return new BackgroundColorSpan(((BackgroundColorSpan) span).getBackgroundColor());
        if (span instanceof DocFontSpan) return new DocFontSpan(((DocFontSpan) span).name);
        if (span instanceof AlignmentSpan.Standard) return new AlignmentSpan.Standard(((AlignmentSpan.Standard) span).getAlignment());
        return null;
    }

    /** Removes matching spans from [s,e), keeping the parts that stick out on either side. */
    private void clearSpans(Class<?> cls, int s, int e, SpanTest test) {
        if (e <= s) return;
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
        if (e <= s) return false;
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
        pushUndo(true);
        int[] r = formatRange();
        SpanTest t = sp -> (((StyleSpan) sp).getStyle() & style) != 0;
        if (covered(StyleSpan.class, r[0], r[1], t)) {
            clearSpans(StyleSpan.class, r[0], r[1], t);
        } else {
            applySpan(new StyleSpan(style), r[0], r[1]);
        }
        afterFormat(r);
    }

    private void toggleUnderline() {
        pushUndo(true);
        int[] r = formatRange();
        if (covered(UnderlineSpan.class, r[0], r[1], null) || covered(ParaSpans.UlKind.class, r[0], r[1], null)) {
            clearSpans(UnderlineSpan.class, r[0], r[1], null);
            clearSpans(ParaSpans.UlKind.class, r[0], r[1], null);
        } else {
            applySpan(new UnderlineSpan(), r[0], r[1]);
        }
        afterFormat(r);
    }

    private int sizeAt(int pos) {
        Editable ed = editor.getText();
        for (AbsoluteSizeSpan a : ed.getSpans(Math.max(0, pos - 1), Math.min(ed.length(), pos + 1), AbsoluteSizeSpan.class)) {
            int st = ed.getSpanStart(a), en = ed.getSpanEnd(a);
            if ((st <= pos && en > pos) || (en == pos && st < pos)) {
                return Math.round(a.getSize() / DocBridge.SCALE);
            }
        }
        return DocBridge.DEFAULT_PT;
    }

    private void applySize(int s, int e, int pt) {
        clearSpans(AbsoluteSizeSpan.class, s, e, null);
        if (pt != DocBridge.DEFAULT_PT || e == s) {
            applySpan(new AbsoluteSizeSpan(Math.round(pt * DocBridge.SCALE), true), s, e);
        }
    }

    private void setSize(int pt) {
        pushUndo(true);
        int[] r = formatRange();
        applySize(r[0], r[1], pt);
        afterFormat(r);
    }

    private void stepSize(int dir) {
        int[] r = formatRange();
        int cur = sizeAt(r[0] == r[1] ? r[0] : r[0] + 1);
        int idx = 0;
        for (int i = 0; i < FONT_SIZES.length; i++) {
            if (FONT_SIZES[i] <= cur) idx = i;
        }
        if (dir > 0 && FONT_SIZES[idx] == cur) idx++;
        else if (dir < 0 && FONT_SIZES[idx] == cur) idx--;
        idx = Math.max(0, Math.min(FONT_SIZES.length - 1, idx));
        setSize(FONT_SIZES[idx]);
    }

    private void chooseSize() {
        final String[] names = new String[FONT_SIZES.length];
        for (int i = 0; i < names.length; i++) names[i] = String.valueOf(FONT_SIZES[i]);
        new AlertDialog.Builder(this).setTitle("Font size")
                .setItems(names, (d, which) -> setSize(FONT_SIZES[which])).show();
    }

    private void chooseFont() {
        new AlertDialog.Builder(this).setTitle("Font")
                .setItems(DocFontSpan.CHOICES, (d, which) -> {
                    pushUndo(true);
                    int[] r = formatRange();
                    clearSpans(DocFontSpan.class, r[0], r[1], null);
                    applySpan(new DocFontSpan(DocFontSpan.CHOICES[which]), r[0], r[1]);
                    afterFormat(r);
                }).show();
    }

    private void chooseColor() {
        new AlertDialog.Builder(this).setTitle("Text colour")
                .setItems(COLOR_NAMES, (d, which) -> {
                    pushUndo(true);
                    int[] r = formatRange();
                    clearSpans(ForegroundColorSpan.class, r[0], r[1], null);
                    if (COLORS[which] != 0 || r[0] == r[1]) {
                        applySpan(new ForegroundColorSpan(0xFF000000 | COLORS[which]), r[0], r[1]);
                    }
                    afterFormat(r);
                }).show();
    }

    private void chooseHighlight() {
        new AlertDialog.Builder(this).setTitle("Highlight")
                .setItems(HL_NAMES, (d, which) -> {
                    pushUndo(true);
                    int[] r = formatRange();
                    clearSpans(BackgroundColorSpan.class, r[0], r[1], null);
                    if (HL_COLORS[which] != 0) {
                        applySpan(new BackgroundColorSpan(0xFF000000 | HL_COLORS[which]), r[0], r[1]);
                    }
                    afterFormat(r);
                }).show();
    }

    private void clearFormatting() {
        pushUndo(true);
        int[] r = formatRange();
        if (r[0] == r[1]) return;
        for (Class<?> c : new Class<?>[]{StyleSpan.class, UnderlineSpan.class, AbsoluteSizeSpan.class,
                ForegroundColorSpan.class, BackgroundColorSpan.class, DocFontSpan.class,
                StrikethroughSpan.class, SuperscriptSpan.class, SubscriptSpan.class, ParaSpans.UlKind.class}) {
            clearSpans(c, r[0], r[1], null);
        }
        afterFormat(r);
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
        pushUndo(true);
        int s = paraStart(selStart());
        int e = paraEnd(selEnd());
        Editable ed = editor.getText();
        int eInc = Math.min(ed.length(), e + 1);
        clearSpans(AlignmentSpan.Standard.class, s, eInc, null);
        for (ParaSpans.Justify j : ed.getSpans(s, eInc, ParaSpans.Justify.class)) ed.removeSpan(j);
        if (a != Layout.Alignment.ALIGN_NORMAL && eInc > s) {
            ed.setSpan(new AlignmentSpan.Standard(a), s, eInc, Spanned.SPAN_PARAGRAPH);
        }
        afterFormat(new int[]{s, e});
    }

    private void applyHeading(int pt, boolean bold) {
        int s = paraStart(selStart());
        int e = paraEnd(selEnd());
        if (e <= s) {
            Toast.makeText(this, "Type some text on the line first", Toast.LENGTH_SHORT).show();
            return;
        }
        pushUndo(true);
        applySize(s, e, pt);
        SpanTest boldTest = sp -> (((StyleSpan) sp).getStyle() & Typeface.BOLD) != 0;
        clearSpans(StyleSpan.class, s, e, boldTest);
        if (bold) applySpan(new StyleSpan(Typeface.BOLD), s, e);
        afterFormat(new int[]{s, e});
    }

    private List<Integer> paragraphStarts() {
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
        return starts;
    }

    private static boolean startsWith(CharSequence t, int at, String prefix) {
        return t.length() >= at + prefix.length() && t.subSequence(at, at + prefix.length()).toString().equals(prefix);
    }

    /** Length of a "1. " style prefix at the paragraph start, or 0. */
    private static int numberPrefixLength(CharSequence t, int at) {
        int i = at;
        while (i < t.length() && Character.isDigit(t.charAt(i))) i++;
        if (i == at) return 0;
        if (i + 1 < t.length() && t.charAt(i) == '.' && t.charAt(i + 1) == ' ') return i + 2 - at;
        return 0;
    }

    private void toggleBullets() {
        pushUndo(true);
        Editable ed = editor.getText();
        List<Integer> starts = paragraphStarts();
        boolean all = true;
        for (int st : starts) {
            if (!startsWith(ed, st, BULLET)) {
                all = false;
                break;
            }
        }
        for (int i = starts.size() - 1; i >= 0; i--) {
            int st = starts.get(i);
            int num = numberPrefixLength(ed, st);
            if (all) {
                ed.delete(st, st + BULLET.length());
            } else if (!startsWith(ed, st, BULLET)) {
                if (num > 0) ed.delete(st, st + num);
                ed.insert(st, BULLET);
            }
        }
        dirty = true;
    }

    private void toggleNumbering() {
        pushUndo(true);
        Editable ed = editor.getText();
        List<Integer> starts = paragraphStarts();
        boolean all = true;
        for (int st : starts) {
            if (numberPrefixLength(ed, st) == 0) {
                all = false;
                break;
            }
        }
        for (int i = starts.size() - 1; i >= 0; i--) {
            int st = starts.get(i);
            int num = numberPrefixLength(ed, st);
            if (all) {
                ed.delete(st, st + num);
            } else {
                if (num > 0) ed.delete(st, st + num);
                else if (startsWith(ed, st, BULLET)) ed.delete(st, st + BULLET.length());
                ed.insert(st, (i + 1) + ". ");
            }
        }
        dirty = true;
    }

    private void changeCase(int mode) {
        int s = selStart(), e = selEnd();
        if (s == e) {
            Toast.makeText(this, "Select some text first", Toast.LENGTH_SHORT).show();
            return;
        }
        pushUndo(true);
        Editable ed = editor.getText();
        String src = ed.subSequence(s, e).toString();
        String out;
        if (mode == 0) out = src.toUpperCase();
        else if (mode == 1) out = src.toLowerCase();
        else if (mode == 3) {
            StringBuilder sb = new StringBuilder();
            boolean start = true;
            for (int i = 0; i < src.length(); i++) {
                char ch = src.charAt(i);
                sb.append(start && Character.isLetter(ch) ? Character.toUpperCase(ch) : Character.toLowerCase(ch));
                if (Character.isLetter(ch)) start = false;
                if (ch == '.' || ch == '!' || ch == '?' || ch == '\n') start = true;
            }
            out = sb.toString();
        } else if (mode == 4) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < src.length(); i++) {
                char ch = src.charAt(i);
                sb.append(Character.isUpperCase(ch) ? Character.toLowerCase(ch) : Character.toUpperCase(ch));
            }
            out = sb.toString();
        } else {
            StringBuilder sb = new StringBuilder();
            boolean start = true;
            for (int i = 0; i < src.length(); i++) {
                char ch = src.charAt(i);
                sb.append(start ? Character.toUpperCase(ch) : Character.toLowerCase(ch));
                start = !Character.isLetter(ch) && ch != '\'';
            }
            out = sb.toString();
        }
        // Same length, so spans stay put: overwrite character by character.
        for (int i = 0; i < out.length() && i < e - s; i++) {
            if (ed.charAt(s + i) != out.charAt(i)) ed.replace(s + i, s + i + 1, String.valueOf(out.charAt(i)));
        }
        editor.setSelection(s, e);
    }

    private void chooseSymbol() {
        final String[] symbols = {"•", "→", "✓", "★", "©", "®", "™", "₹",
                "°", "±", "×", "÷", "≤", "≥", "≠", "∞", "π", "½"};
        new AlertDialog.Builder(this).setTitle("Symbol")
                .setItems(symbols, (d, which) -> insertText(symbols[which])).show();
    }

    private void insertText(String t) {
        pushUndo(true);
        int s = selStart(), e = selEnd();
        editor.getText().replace(s, e, t);
        dirty = true;
    }

    private void afterFormat(int[] r) {
        dirty = true;
        int len = editor.length();
        editor.setSelection(Math.min(r[0], len), Math.min(r[1], len));
        editor.invalidate();
        updateRibbonState();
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
        if (getSupportActionBar() != null) getSupportActionBar().setTitle(docName + "." + docType.ext);
    }

    private void updateStatus() {
        String t = editor.getText().toString().trim();
        int words = t.isEmpty() ? 0 : t.split("\\s+").length;
        statusText.setText(words + " words, " + editor.length() + " characters");
    }

    // ----------------------------------------------------------- auto-saved draft

    @Override
    protected void onStop() {
        super.onStop();
        if (isFinishing() || !dirty || !Draft.enabled(this)) {
            Draft.delete(this, "word");
            return;
        }
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(Draft.file(this, "word"))) {
            new DocxWriter().write(DocBridge.fromEditable(editor.getText()), out);
        } catch (Exception ignored) {
            Draft.delete(this, "word");
        }
    }

    private void offerDraftRestore() {
        if (!Draft.enabled(this)) {
            return;
        }
        if (!Draft.exists(this, "word")) return;
        new AlertDialog.Builder(this).setTitle("Recover unsaved work?")
                .setMessage("OfficeLite found an auto-saved document from last time.")
                .setPositiveButton("Recover", (d, w) -> {
                    try (java.io.FileInputStream in = new java.io.FileInputStream(Draft.file(this, "word"))) {
                        DocModel m = new DocxReader().read(in);
                        loading = true;
                        editor.setText(DocBridge.toSpannable(m));
                        loading = false;
                        dirty = true;
                        updateTitle();
                        updateStatus();
                    } catch (Exception ex) {
                        loading = false;
                        Toast.makeText(this, "Could not recover: " + ex.getMessage(), Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Discard", (d, w) -> Draft.delete(this, "word"))
                .setCancelable(false).show();
    }
}
