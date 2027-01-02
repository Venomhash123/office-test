package com.officelite.app.word;

import android.content.DialogInterface;
import android.view.View;
import android.view.ViewGroup;
import android.graphics.RectF;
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
import com.officelite.app.core.OfficeCrypto;
import com.officelite.app.core.Revisions;
import com.officelite.app.core.MailMerge;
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
    private Review review;
    /** Password the open document is encrypted with; null for none. */
    private String docPassword;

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
        // Android would copy the whole text (removing spelling marks one by one) every time the screen is left:
        // over 20 seconds for a long document. The app keeps its own drafts.
        editor.setSaveEnabled(false);
        applySpellCheck();
        review = new Review(this, reviewHost());
        editor.setFilters(new android.text.InputFilter[]{review.filter()});
        ParaSpans.zoom = 1f;
        ParaSpans.showComments = true;
        // normal text is 11 pt, drawn like every other size (pt x SCALE); Android's own default was larger
        editor.setTextSize(baseSp);
        // the whole document is laid out again for a new zoom, so that happens when the fingers are lifted
        com.officelite.app.util.PinchZoom.attachOnRelease(editor, f -> {
            float s = clampScale(userScale * f) / userScale;
            editor.setScaleX(s);
            editor.setScaleY(s);
        }, f -> {
            editor.setScaleX(1f);
            editor.setScaleY(1f);
            zoomTo(userScale * f);
        });
        editor.setPageDecor((c, h, no) -> drawHeaderFooter(c, pg.pageW, h, pg.marginLeft, no));
        editor.setPageListener((page, total) -> {
            editorPage = page;
            pageText = "Page " + page + " / " + total;
            showStatus();
        });
        editor.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) -> {
            float w = editor.getWidth() - editor.getPaddingLeft() - editor.getPaddingRight();
            View parent = (View) editor.getParent();
            if (fitWidth > 0 && parent != null && parent.getWidth() != fitWidth) editor.post(this::fitPage); // screen turned
            if (w > 0 && Math.abs(w - ParaSpans.editorWidth) > 2) {
                ParaSpans.editorWidth = w;
                editor.post(this::refreshTables);
            }
        });
        chrome = findViewById(R.id.ribbonHost);
        statusText = findViewById(R.id.statusText);

        editor.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
                if (review.busy()) return;
                if (!loading) pushUndo(false);
                review.beforeChange(s, a, b, c);
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                if (review.busy()) return;
                lastChangeStart = a;
                lastChangeBefore = b;
                lastChangeCount = c;
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (review.busy()) return;
                leaveTableOnEnter(s);
                review.afterChange(s);
                if (!loading) dirty = true;
                tuneForSize(s.length());
                // counting the words of a long document on every key press made typing slow
                if (s.length() < BIG_DOC) {
                    updateStatus();
                } else {
                    statusText.removeCallbacks(statusLater);
                    statusText.postDelayed(statusLater, 1200);
                }
            }
        });

        editor.setSelectionListener((st, en) -> updateRibbonState());
        editor.post(this::fitPage);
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
            String merged = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_MERGED);
            if (merged != null) {
                loadMerged(merged);
                tpl = 1; // no draft recovery over a freshly merged document
            } else if (tpl > 0) {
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
        if (id == R.id.action_page_view) {
            hideKeyboard();
            showPrintLayout();
        } else if (id == R.id.action_new) {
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
        docPassword = null;
        docHeader = null;
        docFooter = null;
        docPageNum = 0;
        resetPage();
        updateHfBars();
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
        loadNow(uri, null);
    }

    private void loadNow(final Uri uri, final String password) {
        final String shownName = FileUtil.displayName(this, uri);
        final com.officelite.app.util.LoadDialog wait = new com.officelite.app.util.LoadDialog(this, "Opening", shownName);
        wait.show();
        new Thread(() -> {
            WordFormats.Loaded ld = null;
            String err = null;
            int ask = 0; // 1 password needed, 2 wrong password
            SpannableStringBuilder built = null;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("Cannot open file");
                wait.update(5, "Reading the file");
                byte[] raw = readAll(in);
                if (OfficeCrypto.isEncrypted(raw)) {
                    if (password == null) throw new NeedPassword();
                    wait.update(10, "Checking the password");
                    raw = OfficeCrypto.decrypt(raw, password);
                }
                ld = WordFormats.read(new java.io.ByteArrayInputStream(raw), shownName);
                if (ld.type != WordFormats.Type.PDF) {
                    // text, formatting and pictures are prepared here, off the UI thread, so the screen never freezes
                    wait.update(40, "Building the page");
                    long t0 = System.currentTimeMillis();
                    com.officelite.app.util.AppLog.i("word", "read " + shownName + ": " + ld.doc.paras.size() + " paragraphs " + com.officelite.app.util.AppLog.mem());
                    built = DocBridge.toSpannable(ld.doc, (done, total) -> wait.update(40 + 19 * done / Math.max(1, total), "Building the page " + done + " of " + total));
                    ParaSpans.Img[] imgs = built.getSpans(0, built.length(), ParaSpans.Img.class);
                    com.officelite.app.util.AppLog.i("word", "built in " + (System.currentTimeMillis() - t0) + " ms, " + imgs.length + " pictures, "
                            + built.getSpans(0, built.length(), Object.class).length + " spans " + com.officelite.app.util.AppLog.mem());
                    // many pictures: keep each one smaller in memory
                    ParaSpans.Img.maxPixels = imgs.length > 15 ? 600_000L : 1_500_000L;
                    for (int i = 0; i < imgs.length; i++) {
                        imgs[i].prepare();
                        wait.update(60 + 38 * (i + 1) / imgs.length, "Pictures " + (i + 1) + " of " + imgs.length);
                    }
                }
                com.officelite.app.util.AppLog.i("word", "ready to show " + com.officelite.app.util.AppLog.mem());
                wait.update(99, "Showing");
            } catch (OutOfMemoryError oom) {
                com.officelite.app.util.AppLog.e("word", "out of memory opening " + shownName + " " + com.officelite.app.util.AppLog.mem(), oom);
                err = "The file is too big for this phone's memory.";
            } catch (NeedPassword ex) {
                ask = 1;
            } catch (OfficeCrypto.WrongPassword ex) {
                ask = 2;
            } catch (Exception ex) {
                err = friendly(ex);
            }
            final WordFormats.Loaded fl = ld;
            final SpannableStringBuilder fb = built;
            final String fe = err;
            final int fask = ask;
            runOnUiThread(() -> {
                if (fask != 0) {
                    wait.dismiss();
                    askPassword(shownName, fask == 2, pw -> loadNow(uri, pw), () -> {
                        if (editor.length() == 0) finish();
                    });
                    return;
                }
                if (fe != null) {
                    wait.dismiss();
                    Toast.makeText(this, fe, Toast.LENGTH_LONG).show();
                    return;
                }
                if (fl.type == WordFormats.Type.PDF) {
                    wait.dismiss();
                    openPdf(uri);
                    return;
                }
                long t1 = System.currentTimeMillis();
                docPassword = password;
                showLoaded(fl, uri, shownName, fb);
                // closed only after the page has been laid out, so the screen never looks ready while it is not
                editor.post(() -> {
                    if (fl.type != WordFormats.Type.TXT && !isFinishing() && editor.length() > 0) showPrintLayout(true, 1);
                    wait.dismiss();
                    com.officelite.app.util.AppLog.i("word", "shown in " + (System.currentTimeMillis() - t1) + " ms");
                });
            });
        }).start();
    }

    private static String friendly(Exception ex) {
        com.officelite.app.util.AppLog.e("word", "open/show failed", ex);
        String m = ex.getMessage() == null ? "" : ex.getMessage();
        if (m.toLowerCase(java.util.Locale.ROOT).contains("password")) return "This file is password protected. Remove the password first.";
        return "Could not open file: " + (m.isEmpty() ? ex.getClass().getSimpleName() : m);
    }

    private void showLoaded(WordFormats.Loaded ld, Uri uri, String shownName, SpannableStringBuilder prebuilt) {
        try {
            DocModel m = ld.doc;
            docType = ld.type;
            docVariant = ld.type.ext;
            docVba = m.vba;
            docHeader = m.header;
            docFooter = m.footer;
            docPageNum = m.pageNumber;
            copyPage(m);
            updateHfBars();
            loading = true;
            editor.setText(prebuilt != null ? prebuilt : DocBridge.toSpannable(m));
            refreshTables(); // column positions for this page width
            loading = false;
            renumberNotes();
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
        Typeface want = mono ? Typeface.MONOSPACE : Typeface.DEFAULT;
        // setting a typeface lays the whole document out again, so only when it changes
        if (editor.getTypeface() != want && (mono || editor.getTypeface() == Typeface.MONOSPACE)) editor.setTypeface(want);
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

    /** The document as it is in the editor, with page setup, header, footer and sources. */
    private DocModel currentDoc() {
        DocModel dm = DocBridge.fromEditable(editor.getText());
        dm.vba = docVba;
        dm.header = docHeader;
        dm.footer = docFooter;
        dm.pageNumber = docPageNum;
        dm.pageW = pg.pageW;
        dm.pageH = pg.pageH;
        dm.marginTop = pg.marginTop;
        dm.marginBottom = pg.marginBottom;
        dm.marginLeft = pg.marginLeft;
        dm.marginRight = pg.marginRight;
        dm.columns = pg.columns;
        dm.lineNumbers = pg.lineNumbers;
        dm.hyphenate = pg.hyphenate;
        dm.pageColor = pg.pageColor;
        dm.watermark = pg.watermark;
        dm.pageBorder = pg.pageBorder;
        dm.borderColor = pg.borderColor;
        dm.citeStyle = pg.citeStyle;
        copyReview(pg, dm);
        dm.sources.clear();
        for (DocModel.Source so : pg.sources) dm.sources.add(so.copy());
        return dm;
    }

    private boolean ooxmlType() {
        return docType == WordFormats.Type.DOCX || docType == WordFormats.Type.DOCM || docType == WordFormats.Type.DOTX || docType == WordFormats.Type.DOTM;
    }

    private boolean writeDocx(Uri uri) {
        try {
            // built completely first: a problem must not leave the file half written
            java.io.ByteArrayOutputStream built = new java.io.ByteArrayOutputStream();
            WordFormats.write(currentDoc(), docType, docName, built);
            byte[] bytes = built.toByteArray();
            boolean noPassword = docPassword != null && !ooxmlType();
            boolean flattened = !ooxmlType() && Revisions.any(currentDoc());
            if (docPassword != null && ooxmlType()) bytes = OfficeCrypto.encrypt(bytes, docPassword);
            try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new IOException("Cannot write file");
                out.write(bytes);
            }
            dirty = false;
            updateTitle();
            boolean lost = docVba != null && !(docType == WordFormats.Type.DOCM || docType == WordFormats.Type.DOTM);
            String note = noPassword ? "Saved WITHOUT a password: only Word (.docx) types can be encrypted"
                    : lost ? "Saved (macros removed: this type cannot hold macros)"
                    : flattened ? "Saved with all tracked changes accepted (only .docx types keep them)" : lossNote(docType);
            Toast.makeText(this, note == null ? "Saved" : note, note == null ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show();
            return true;
        } catch (Exception ex) {
            com.officelite.app.util.AppLog.e("word", "save failed", ex);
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
            final int pageW = pg.pageW, pageH = pg.pageH, margin = pg.marginLeft;
            PageRenderer renderer = new PageRenderer(withNotesList(), pg);
            for (int i = 0; i < renderer.pageCount(); i++) {
                PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(pageW, pageH, i + 1).create();
                PdfDocument.Page page = pdf.startPage(info);
                Canvas c = page.getCanvas();
                renderer.drawPage(c, i);
                drawHeaderFooter(c, pageW, pageH, margin, i + 1);
                pdf.finishPage(page);
            }

            pdf.writeTo(out);
            Toast.makeText(this, "PDF saved", Toast.LENGTH_SHORT).show();
        } catch (Exception ex) {
            com.officelite.app.util.AppLog.e("word", "pdf export failed", ex);
            Toast.makeText(this, "PDF export failed: " + ex.getMessage(), Toast.LENGTH_LONG).show();
        } finally {
            ParaSpans.unit = Float.NaN;
            ParaSpans.maxWidth = Float.NaN;
            pdf.close();
        }
    }

    private void drawHeaderFooter(Canvas c, int pageW, int pageH, int margin, int pageNo) {
        TextPaint p = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
        p.setColor(0xFF555555);
        p.setTextSize(9);
        String num = String.valueOf(pageNo);
        float hy = margin / 2f + 4, fy = pageH - margin / 2f + 4;
        if (docHeader != null) c.drawText(docHeader.replace('\n', ' '), margin, hy, p);
        if (docFooter != null) c.drawText(docFooter.replace('\n', ' '), margin, fy, p);
        float nw = p.measureText(num);
        switch (docPageNum) {
            case 1: c.drawText(num, (pageW - nw) / 2f, fy + (docFooter != null ? 12 : 0), p); break;
            case 2: c.drawText(num, pageW - margin - nw, fy + (docFooter != null ? 12 : 0), p); break;
            case 4: c.drawText(num, margin, fy + (docFooter != null ? 12 : 0), p); break;
            case 3: c.drawText(num, pageW - margin - nw, hy, p); break;
            default:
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

    private String pageText = "Page 1 / 1", countText = "";
    private int editorPage = 1;

    private void showStatus() {
        String mode = review == null ? "" : review.locked() ? "   \u2022   Restricted" : review.tracking() ? "   \u2022   Tracking" : "";
        statusText.setText(pageText + "   \u2022   " + countText + mode);
    }

    private static final int BIG_DOC = 8000;
    private final Runnable statusLater = this::updateStatus;

    /**
     * Before Android 9 a hardware-drawn EditText records the text of the whole document in one frame, which
     * froze the screen for seconds on long documents. Drawn in software it only draws the visible lines.
     */
    private void tuneForSize(int length) {
        if (android.os.Build.VERSION.SDK_INT >= 28) return;
        int type = length >= BIG_DOC ? View.LAYER_TYPE_SOFTWARE : View.LAYER_TYPE_NONE;
        if (editor.getLayerType() == type) return;
        editor.setLayerType(type, null);
        com.officelite.app.util.AppLog.i("word", (type == View.LAYER_TYPE_SOFTWARE ? "long" : "short") + " document drawing, " + length + " characters");
    }

    private void pushUndo(boolean force) {
        long now = SystemClock.uptimeMillis();
        if (!force && now - lastUndoPush < 800 && !undoStack.isEmpty()) return;
        lastUndoPush = now;
        undoStack.push(new Snapshot(new SpannableStringBuilder(editor.getText()),
                editor.getSelectionStart(), editor.getSelectionEnd()));
        // each step is a copy of the whole document, so a long one keeps fewer steps
        int keep = editor.length() < BIG_DOC ? 60 : 20;
        while (undoStack.size() > keep) undoStack.removeLast();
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
        int keepFirst = 0;
        for (ParaSpans.Indent a : ed.getSpans(ps, Math.min(ed.length(), ps + 1), ParaSpans.Indent.class)) {
            keepFirst = a.firstPt;
            ed.removeSpan(a);
        }
        if ((pt > 0 || keepFirst != 0) && pe > ps) ed.setSpan(new ParaSpans.Indent(pt, keepFirst), ps, pe, Spanned.SPAN_PARAGRAPH);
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

    // ------------------------------------------------------- Insert tab

    private String docHeader, docFooter;
    private int docPageNum;

    private final ActivityResultLauncher<String> pickImageLauncher =
            registerForActivityResult(new ActivityResultContracts.GetContent(), this::onImagePicked);

    /** Inserts paragraphs (separated by newlines, no trailing newline) after the cursor paragraph, or into it when it is empty. */
    private int insertParagraphs(CharSequence blocks) {
        pushUndo(true);
        Editable ed = editor.getText();
        int ps = paraStart(selStart()), pe = paraEnd(selStart());
        int at;
        if (pe > ps) {
            ed.insert(pe, "\n");
            at = pe + 1;
        } else {
            at = ps;
        }
        int newTable = -1;
        if (blocks instanceof Spanned) {
            for (ParaSpans.Row r : ((Spanned) blocks).getSpans(0, blocks.length(), ParaSpans.Row.class)) newTable = r.id;
        }
        ed.insert(at, blocks);
        int endPos = at + blocks.length();
        if (endPos >= ed.length()) ed.insert(ed.length(), newTable > 0 ? "\n\u200B" : "\n");
        // text typed above or below must never turn into table rows
        if (newTable < 0) detachFromTable(at);
        else trimTableEnd(newTable, Math.min(ed.length(), endPos + 1));
        dirty = true;
        editor.setSelection(Math.min(ed.length(), endPos + (newTable > 0 && endPos + 1 < ed.length() && ed.charAt(endPos + 1) == '\u200B' ? 2 : 1)));
        editor.invalidate();
        return at;
    }

    /** Makes the paragraph at ps a normal paragraph again if it sits inside a table (the rows around it stay tables). */
    private void detachFromTable(int ps) {
        Editable ed = editor.getText();
        if (ps > ed.length()) return;
        int pe = Math.min(ed.length(), paraEnd(ps) + 1);
        for (ParaSpans.Row r : ed.getSpans(0, ed.length(), ParaSpans.Row.class)) {
            int s0 = ed.getSpanStart(r), e0 = ed.getSpanEnd(r);
            if (s0 > ps || e0 <= ps) continue;
            int id = r.id;
            int[] w = r.widths;
            ed.removeSpan(r);
            for (android.text.style.TabStopSpan t : ed.getSpans(s0, e0, android.text.style.TabStopSpan.class)) ed.removeSpan(t);
            if (s0 < ps) DocBridge.applyRow(ed, s0, ps, id, w);
            if (e0 > pe) DocBridge.applyRow(ed, pe, e0, id, w);
        }
    }

    /** Ends the table spans of table `id` at `tableEnd` so that nothing after the last row is part of the table. */
    private void trimTableEnd(int id, int tableEnd) {
        Editable ed = editor.getText();
        for (ParaSpans.Row r : ed.getSpans(0, ed.length(), ParaSpans.Row.class)) {
            if (r.id != id) continue;
            int s0 = ed.getSpanStart(r), e0 = ed.getSpanEnd(r);
            if (e0 <= tableEnd || s0 >= tableEnd) continue;
            int[] w = r.widths;
            ed.removeSpan(r);
            for (android.text.style.TabStopSpan t : ed.getSpans(s0, e0, android.text.style.TabStopSpan.class)) ed.removeSpan(t);
            DocBridge.applyRow(ed, s0, tableEnd, id, w);
        }
    }

    private int lastChangeStart = -1, lastChangeBefore, lastChangeCount;
    private boolean fixingTables;

    /** Enter pressed in an empty last row leaves the table (the empty row is removed). */
    private void leaveTableOnEnter(Editable s) {
        if (loading || fixingTables || lastChangeCount != 1 || lastChangeBefore != 0) return;
        int nlPos = lastChangeStart;
        if (nlPos < 0 || nlPos >= s.length() || s.charAt(nlPos) != '\n') return;
        int prevStart = paraStart(nlPos);
        int id = rowIdAt(prevStart);
        if (id <= 0) return;
        for (int q = prevStart; q < nlPos; q++) if (s.charAt(q) != '\t') return;
        int newPs = nlPos + 1;
        if (rowIdAt(newPs) != id) return;
        int nextStart = paraEnd(newPs) + 1;
        if (nextStart <= s.length() && rowIdAt(nextStart) == id) return; // not the last row
        int rows = tableRows(tableStart(prevStart, id), id);
        if (rows < 3) return;
        fixingTables = true;
        try {
            detachFromTable(newPs);
            s.delete(prevStart, nlPos + 1);
            editor.setSelection(Math.min(prevStart, s.length()));
        } finally {
            fixingTables = false;
        }
    }

    /** Re-applies column stops of every table (after the editor width became known or changed). */
    private void refreshTables() {
        Editable ed = editor.getText();
        if (ed.getSpans(0, ed.length(), ParaSpans.Row.class).length == 0) return;
        boolean was = dirty;
        int p = 0;
        int guard = 0;
        while (p <= ed.length() && guard++ < 5000) {
            int id = rowIdAt(p);
            if (id > 0) {
                int rows = tableRows(p, id);
                int[] w = null;
                for (ParaSpans.Row r : ed.getSpans(p, Math.min(ed.length(), p + 1), ParaSpans.Row.class)) {
                    w = r.widths;
                    break;
                }
                if (w != null) retable(p, rows, id, w);
                for (int i = 0; i < rows && p <= ed.length(); i++) p = paraEnd(p) + 1;
            } else {
                if (paraEnd(p) >= ed.length()) break;
                p = paraEnd(p) + 1;
            }
        }
        dirty = was;
        editor.invalidate();
    }

    /** Puts the cursor after the table it is in (so that pictures and charts go below it, not inside it). */
    private void cursorBelowTable() {
        ParaSpans.Row row = rowAtCursor();
        if (row == null) return;
        int start = tableStart(paraStart(selStart()), row.id);
        int n = tableRows(start, row.id);
        int ps = start;
        for (int i = 1; i < n; i++) ps = paraEnd(ps) + 1;
        editor.setSelection(Math.min(editor.length(), paraEnd(ps)));
    }

    /** Adds an ordinary paragraph below the table that holds the cursor. */
    private void textBelowTable() {
        ParaSpans.Row row = rowAtCursor();
        if (row == null) {
            Toast.makeText(this, "Place the cursor inside a table first", Toast.LENGTH_SHORT).show();
            return;
        }
        pushUndo(true);
        cursorBelowTable();
        Editable ed = editor.getText();
        int at = paraEnd(selStart());
        ed.insert(at, "\n");
        detachFromTable(at + 1);
        editor.setSelection(Math.min(ed.length(), at + 1));
        dirty = true;
        editor.invalidate();
    }

    /** Turns the row at the cursor into a normal paragraph (cells stay separated by tabs). */
    private void rowToText() {
        if (rowAtCursor() == null) {
            Toast.makeText(this, "Place the cursor inside a table first", Toast.LENGTH_SHORT).show();
            return;
        }
        pushUndo(true);
        detachFromTable(paraStart(selStart()));
        dirty = true;
        editor.invalidate();
    }

    private int nextTableId() {
        Editable ed = editor.getText();
        int max = 0;
        for (ParaSpans.Row r : ed.getSpans(0, ed.length(), ParaSpans.Row.class)) max = Math.max(max, r.id);
        return max + 1;
    }

    private SpannableStringBuilder rowsText(String[][] cells, int id, int[] widths) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        for (int r = 0; r < cells.length; r++) {
            int s = sb.length();
            for (int c = 0; c < cells[r].length; c++) {
                if (c > 0) sb.append('\t');
                sb.append(cells[r][c].replace('\t', ' ').replace('\n', ' '));
            }
            if (r < cells.length - 1) sb.append('\n');
            DocBridge.applyRow(sb, s, sb.length(), id, widths);
            if (r == 0 && cells.length > 0) sb.setSpan(new StyleSpan(Typeface.BOLD), s, Math.max(s, sb.length() - (cells.length > 1 ? 1 : 0)), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return sb;
    }

    private void insertTableDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 20, 40, 0);
        final EditText rows = new EditText(this), cols = new EditText(this);
        rows.setHint("Rows (1-60)");
        cols.setHint("Columns (1-8)");
        rows.setText("3");
        cols.setText("3");
        rows.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        cols.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        box.addView(rows);
        box.addView(cols);
        new AlertDialog.Builder(this).setTitle("Insert table").setView(box)
                .setPositiveButton("Insert", (d, w) -> {
                    int r = parseInt(rows.getText().toString(), 3), c = parseInt(cols.getText().toString(), 3);
                    r = Math.max(1, Math.min(60, r));
                    c = Math.max(1, Math.min(8, c));
                    String[][] cells = new String[r][c];
                    for (String[] row : cells) java.util.Arrays.fill(row, "");
                    insertTable(cells);
                }).setNegativeButton("Cancel", null).show();
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private void insertTable(String[][] cells) {
        int cols = cells[0].length;
        insertParagraphs(rowsText(cells, nextTableId(), ParaSpans.Row.defaults(cols)));
        Toast.makeText(this, "Table inserted. Use Table tools to add or delete rows and columns", Toast.LENGTH_SHORT).show();
    }

    private void quickTables() {
        final String[] names = {"Feeder report (15 feeders)", "Two-column list", "Schedule (Time, Task, Done)", "Shift log (Time, Event, Remarks)"};
        new AlertDialog.Builder(this).setTitle("Quick tables").setItems(names, (d, w) -> {
            String[][] cells;
            if (w == 0) {
                cells = new String[16][6];
                for (String[] r : cells) java.util.Arrays.fill(r, "");
                cells[0] = new String[]{"Feeder", "Tripping", "Breakdown", "Shutdown", "Supply hrs", "Remarks"};
                for (int i = 1; i <= 15; i++) cells[i][0] = "F" + i;
            } else if (w == 1) {
                cells = new String[][]{{"Item", "Details"}, {"", ""}, {"", ""}, {"", ""}};
            } else if (w == 2) {
                cells = new String[][]{{"Time", "Task", "Done"}, {"", "", ""}, {"", "", ""}, {"", "", ""}, {"", "", ""}};
            } else {
                cells = new String[][]{{"Time", "Event", "Remarks"}, {"", "", ""}, {"", "", ""}, {"", "", ""}, {"", "", ""}};
            }
            insertTable(cells);
        }).show();
    }

    /** Selected paragraphs become table rows; cells are split at tabs, otherwise at commas or semicolons. */
    private void convertToTable() {
        final List<Integer> starts = paragraphStarts();
        Editable ed = editor.getText();
        if (ed.length() == 0) return;
        for (int st : starts) {
            if (ed.getSpans(st, Math.min(ed.length(), st + 1), ParaSpans.Row.class).length > 0) {
                Toast.makeText(this, "Part of the selection is already in a table", Toast.LENGTH_SHORT).show();
                return;
            }
        }
        pushUndo(true);
        List<String[]> rows = new ArrayList<>();
        int cols = 1;
        for (int st : starts) {
            String line = ed.subSequence(st, paraEnd(st)).toString();
            String[] parts = line.indexOf('\t') >= 0 ? line.split("\t", -1) : line.indexOf(',') >= 0 ? line.split(",", -1) : line.indexOf(';') >= 0 ? line.split(";", -1) : new String[]{line};
            for (int i = 0; i < parts.length; i++) parts[i] = parts[i].trim();
            rows.add(parts);
            cols = Math.max(cols, parts.length);
        }
        cols = Math.min(cols, 8);
        String[][] cells = new String[rows.size()][cols];
        for (int r = 0; r < cells.length; r++) {
            java.util.Arrays.fill(cells[r], "");
            for (int c = 0; c < cols && c < rows.get(r).length; c++) cells[r][c] = rows.get(r)[c];
        }
        int s = starts.get(0), e = paraEnd(starts.get(starts.size() - 1));
        SpannableStringBuilder t = rowsText(cells, nextTableId(), ParaSpans.Row.defaults(cols));
        ed.replace(s, e, t);
        dirty = true;
        editor.invalidate();
    }

    /** Finds the table row paragraph holding the cursor: {start, tableId} or null. */
    private ParaSpans.Row rowAtCursor() {
        Editable ed = editor.getText();
        int ps = paraStart(selStart());
        for (ParaSpans.Row r : ed.getSpans(ps, Math.min(ed.length(), ps + 1), ParaSpans.Row.class)) {
            if (ed.getSpanStart(r) <= ps) return r;
        }
        return null;
    }

    private int rowIdAt(int ps) {
        Editable ed = editor.getText();
        if (ps < 0 || ps > ed.length()) return -1;
        for (ParaSpans.Row r : ed.getSpans(ps, Math.min(ed.length(), ps + 1), ParaSpans.Row.class)) {
            if (ed.getSpanStart(r) <= ps) return r.id;
        }
        return -1;
    }

    /** Start offset of the first row of the table that the paragraph at ps belongs to. */
    private int tableStart(int ps, int id) {
        while (ps > 0) {
            int prev = paraStart(ps - 1);
            if (rowIdAt(prev) != id) break;
            ps = prev;
        }
        return ps;
    }

    private int tableRows(int start, int id) {
        int n = 0, ps = start;
        Editable ed = editor.getText();
        while (ps <= ed.length() && rowIdAt(ps) == id) {
            n++;
            int pe = paraEnd(ps);
            if (pe >= ed.length()) break;
            ps = pe + 1;
        }
        return n;
    }

    private void retable(int start, int nRows, int id, int[] widths) {
        Editable ed = editor.getText();
        int ps = start;
        int endAll = start;
        for (int i = 0; i < nRows && ps <= ed.length(); i++) {
            int pe = paraEnd(ps);
            endAll = Math.min(ed.length(), pe + 1);
            ps = pe + 1;
        }
        for (ParaSpans.Row r : ed.getSpans(start, endAll, ParaSpans.Row.class)) ed.removeSpan(r);
        for (android.text.style.TabStopSpan t : ed.getSpans(start, endAll, android.text.style.TabStopSpan.class)) ed.removeSpan(t);
        ps = start;
        for (int i = 0; i < nRows && ps <= ed.length(); i++) {
            int pe = paraEnd(ps);
            int cols = 1;
            for (int q = ps; q < pe; q++) if (ed.charAt(q) == '\t') cols++;
            int[] w = new int[cols];
            int[] def = ParaSpans.Row.defaults(cols);
            for (int q = 0; q < cols; q++) w[q] = q < widths.length && widths[q] > 0 ? widths[q] : def[q];
            int spanEnd = Math.min(ed.length(), pe + 1);
            if (spanEnd > ps) DocBridge.applyRow(ed, ps, spanEnd, id, w);
            ps = pe + 1;
        }
        dirty = true;
        editor.invalidate();
    }

    private interface TableOp {
        void run(int start, int rows, int id, int[] widths, int cursorRow, int cursorCol);
    }

    private void tableOp(TableOp op) {
        ParaSpans.Row row = rowAtCursor();
        if (row == null) {
            Toast.makeText(this, "Place the cursor inside a table first", Toast.LENGTH_SHORT).show();
            return;
        }
        pushUndo(true);
        Editable ed = editor.getText();
        int cur = paraStart(selStart());
        int start = tableStart(cur, row.id);
        int rows = tableRows(start, row.id);
        int cr = 0;
        for (int ps = start; ps < cur; ps = paraEnd(ps) + 1) cr++;
        int cc = 0;
        for (int q = cur; q < selStart() && q < ed.length(); q++) if (ed.charAt(q) == '\t') cc++;
        op.run(start, rows, row.id, row.widths.clone(), cr, cc);
    }

    private void addRow(final boolean below) {
        tableOp((start, rows, id, widths, cr, cc) -> {
            Editable ed = editor.getText();
            int ps = start;
            for (int i = 0; i < cr; i++) ps = paraEnd(ps) + 1;
            int pe = paraEnd(ps);
            StringBuilder tabs = new StringBuilder();
            for (int i = 1; i < widths.length; i++) tabs.append('\t');
            if (below) ed.insert(pe, "\n" + tabs);
            else ed.insert(ps, tabs + "\n");
            retable(start, rows + 1, id, widths);
        });
    }

    private void addColumn(final boolean right) {
        tableOp((start, rows, id, widths, cr, cc) -> {
            Editable ed = editor.getText();
            int[] nw = new int[widths.length + 1];
            int def = ParaSpans.Row.defaults(nw.length)[0];
            if (right) {
                System.arraycopy(widths, 0, nw, 0, widths.length);
                nw[widths.length] = def;
            } else {
                System.arraycopy(widths, 0, nw, 1, widths.length);
                nw[0] = def;
            }
            List<Integer> ps = new ArrayList<>();
            int p = start;
            for (int i = 0; i < rows; i++) {
                ps.add(p);
                p = paraEnd(p) + 1;
            }
            for (int i = rows - 1; i >= 0; i--) {
                int st = ps.get(i);
                ed.insert(right ? paraEnd(st) : st, "\t");
            }
            retable(start, rows, id, nw);
        });
    }

    private void deleteColumn() {
        tableOp((start, rows, id, widths, cr, cc) -> {
            if (widths.length <= 1) {
                deleteTable();
                return;
            }
            Editable ed = editor.getText();
            List<Integer> ps = new ArrayList<>();
            int p = start;
            for (int i = 0; i < rows; i++) {
                ps.add(p);
                p = paraEnd(p) + 1;
            }
            for (int i = rows - 1; i >= 0; i--) {
                int st = ps.get(i), pe = paraEnd(st);
                int cell = 0, cs = st;
                int a = st, b = pe;
                for (int q = st; q <= pe; q++) {
                    if (q == pe || ed.charAt(q) == '\t') {
                        if (cell == cc) {
                            a = cs;
                            b = q;
                            break;
                        }
                        cell++;
                        cs = q + 1;
                    }
                }
                if (b < pe) b++;             // take the tab after the cell
                else if (a > st) a--;        // last cell: take the tab before it
                ed.delete(a, b);
            }
            int[] nw = new int[widths.length - 1];
            for (int i = 0, k = 0; i < widths.length; i++) if (i != cc) nw[k++] = widths[i];
            retable(start, rows, id, nw);
        });
    }

    private void deleteRow() {
        tableOp((start, rows, id, widths, cr, cc) -> {
            Editable ed = editor.getText();
            int ps = start;
            for (int i = 0; i < cr; i++) ps = paraEnd(ps) + 1;
            int pe = paraEnd(ps);
            if (rows == 1) {
                deleteTable();
                return;
            }
            if (pe < ed.length()) ed.delete(ps, pe + 1);
            else ed.delete(Math.max(0, ps - 1), pe);
            retable(start, rows - 1, id, widths);
        });
    }

    private void deleteTable() {
        ParaSpans.Row row = rowAtCursor();
        if (row == null) return;
        pushUndo(true);
        Editable ed = editor.getText();
        int start = tableStart(paraStart(selStart()), row.id);
        int rows = tableRows(start, row.id);
        int ps = start;
        for (int i = 0; i < rows; i++) ps = paraEnd(ps) + 1;
        int end = Math.min(ps, ed.length());
        for (ParaSpans.Row r : ed.getSpans(start, end, ParaSpans.Row.class)) ed.removeSpan(r);
        for (android.text.style.TabStopSpan t : ed.getSpans(start, end, android.text.style.TabStopSpan.class)) ed.removeSpan(t);
        if (end >= ed.length()) ed.delete(Math.max(0, start - (start > 0 ? 1 : 0)), ed.length());
        else ed.delete(start, end);
        dirty = true;
        editor.invalidate();
    }

    private void columnWidth() {
        tableOp((start, rows, id, widths, cr, cc) -> {
            final EditText et = new EditText(this);
            et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            et.setText(String.valueOf(widths[Math.min(cc, widths.length - 1)]));
            final int col = Math.min(cc, widths.length - 1);
            new AlertDialog.Builder(this).setTitle("Column " + (col + 1) + " width (points)").setView(et)
                    .setPositiveButton("OK", (d, w) -> {
                        widths[col] = Math.max(20, Math.min(400, parseInt(et.getText().toString(), widths[col])));
                        retable(start, rows, id, widths);
                    }).setNegativeButton("Cancel", null).show();
        });
    }

    private void tableTools() {
        final String[] names = {"Insert row above", "Insert row below", "Insert column left", "Insert column right", "Delete row", "Delete column", "Delete table", "Column width…", "Auto-fit columns", "Type below the table", "Turn this row into text"};
        new AlertDialog.Builder(this).setTitle("Table tools").setItems(names, (d, w) -> {
            switch (w) {
                case 0: addRow(false); break;
                case 1: addRow(true); break;
                case 2: addColumn(false); break;
                case 3: addColumn(true); break;
                case 4: deleteRow(); break;
                case 5: deleteColumn(); break;
                case 6: deleteTable(); break;
                case 7: columnWidth(); break;
                case 8: autoFit(); break;
                case 9: textBelowTable(); break;
                default: rowToText();
            }
        }).show();
    }

    // pages
    private SpannableStringBuilder pageBreakText() {
        SpannableStringBuilder sb = new SpannableStringBuilder("\f");
        sb.setSpan(new ParaSpans.PageBreak(), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sb;
    }

    private void insertPageBreak() {
        insertParagraphs(pageBreakText());
    }

    private void blankPage() {
        SpannableStringBuilder sb = pageBreakText();
        sb.append('\n').append(pageBreakText());
        insertParagraphs(sb);
    }

    private void coverPage() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 20, 40, 0);
        final EditText title = new EditText(this), sub = new EditText(this), author = new EditText(this);
        title.setHint("Title");
        sub.setHint("Subtitle");
        author.setHint("Author / department");
        title.setText(docName.equals("Untitled") ? "" : docName);
        box.addView(title);
        box.addView(sub);
        box.addView(author);
        new AlertDialog.Builder(this).setTitle("Cover page").setView(box)
                .setPositiveButton("Insert", (d, w) -> {
                    pushUndo(true);
                    SpannableStringBuilder sb = new SpannableStringBuilder();
                    for (int i = 0; i < 5; i++) sb.append('\n');
                    addCoverLine(sb, title.getText().toString(), 32, true, false, 0x1F3864);
                    addCoverLine(sb, sub.getText().toString(), 18, false, true, 0x595959);
                    sb.append('\n');
                    addCoverLine(sb, author.getText().toString(), 13, false, false, 0);
                    addCoverLine(sb, DateFormat.getDateInstance(DateFormat.LONG).format(new Date()), 12, false, false, 0x595959);
                    sb.append(pageBreakText());
                    sb.append('\n');
                    editor.getText().insert(0, sb);
                    dirty = true;
                    editor.setSelection(0);
                }).setNegativeButton("Cancel", null).show();
    }

    private void addCoverLine(SpannableStringBuilder sb, String text, int pt, boolean bold, boolean italic, int color) {
        if (text.trim().isEmpty()) return;
        int s = sb.length();
        sb.append(text.trim());
        int e = sb.length();
        sb.setSpan(new AbsoluteSizeSpan(Math.round(pt * DocBridge.SCALE), true), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (bold) sb.setSpan(new StyleSpan(Typeface.BOLD), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (italic) sb.setSpan(new StyleSpan(Typeface.ITALIC), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (color != 0) sb.setSpan(new ForegroundColorSpan(0xFF000000 | color), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.append('\n');
        sb.setSpan(new AlignmentSpan.Standard(Layout.Alignment.ALIGN_CENTER), s, sb.length(), Spanned.SPAN_PARAGRAPH);
    }

    // pictures
    private void onImagePicked(@Nullable final Uri uri) {
        if (uri == null) return;
        Toast.makeText(this, "Adding picture…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                byte[] raw;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new IOException("Cannot open picture");
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        bo.write(buf, 0, n);
                        if (bo.size() > 30 * 1024 * 1024) throw new IOException("Picture is larger than 30 MB");
                    }
                    raw = bo.toByteArray();
                }
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.length, o);
                if (o.outWidth <= 0 || o.outHeight <= 0) throw new IOException("This is not a picture Android can read");
                String mime = o.outMimeType == null ? "" : o.outMimeType;
                String ext = mime.contains("png") ? "png" : mime.contains("gif") ? "gif" : "jpg";
                int w = o.outWidth, h = o.outHeight;
                byte[] data = raw;
                if (w > 1600 || raw.length > 1500000 || (!ext.equals("png") && !ext.equals("jpg") && !ext.equals("gif"))) {
                    int sample = 1;
                    while (w / sample > 1600) sample *= 2;
                    android.graphics.BitmapFactory.Options o2 = new android.graphics.BitmapFactory.Options();
                    o2.inSampleSize = sample;
                    android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.length, o2);
                    if (b == null) throw new IOException("Could not read the picture");
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    if (ext.equals("png") && b.hasAlpha()) {
                        b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bo);
                    } else {
                        b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, bo);
                        ext = "jpg";
                    }
                    data = bo.toByteArray();
                    w = b.getWidth();
                    h = b.getHeight();
                    b.recycle();
                }
                final int wPt = Math.max(20, Math.min(400, Math.round(w * 0.75f)));
                final int hPt = Math.max(10, Math.round(wPt * h / (float) w));
                final byte[] fd = data;
                final String fe = ext;
                runOnUiThread(() -> insertImage(fd, fe, wPt, hPt));
            } catch (final Exception | OutOfMemoryError ex) {
                runOnUiThread(() -> Toast.makeText(this, "Could not add picture: " + ex.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private void insertImage(byte[] data, String ext, int wPt, int hPt) {
        SpannableStringBuilder sb = new SpannableStringBuilder("\uFFFC");
        sb.setSpan(new ParaSpans.Img(data, ext, wPt, hPt), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        insertParagraphs(sb);
    }

    private void pictureSize() {
        Editable ed = editor.getText();
        int ps = paraStart(selStart());
        final ParaSpans.Img[] im = ed.getSpans(ps, Math.min(ed.length(), ps + 1), ParaSpans.Img.class);
        if (im.length == 0) {
            Toast.makeText(this, "Place the cursor on a picture first", Toast.LENGTH_SHORT).show();
            return;
        }
        final String[] names = {"Small (120 pt)", "Medium (240 pt)", "Large (360 pt)", "Full width (450 pt)"};
        final int[] w = {120, 240, 360, 450};
        new AlertDialog.Builder(this).setTitle("Picture size").setItems(names, (d, k) -> {
            pushUndo(true);
            ParaSpans.Img i = im[0];
            int s = ed.getSpanStart(i), e = ed.getSpanEnd(i);
            i.hPt = Math.max(5, Math.round(i.hPt * w[k] / (float) i.wPt));
            i.wPt = w[k];
            ed.removeSpan(i);
            ed.setSpan(i, s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            dirty = true;
            editor.requestLayout();
            editor.invalidate();
        }).show();
    }

    // shapes drawn as pictures
    private void chooseShape() {
        final String[] names = {"Rectangle", "Rounded rectangle", "Oval", "Triangle", "Diamond", "Right arrow", "Star", "Line"};
        new AlertDialog.Builder(this).setTitle("Shapes").setItems(names, (d, w) ->
                new AlertDialog.Builder(this).setTitle("Colour").setItems(COLOR_NAMES, (d2, c) -> {
                    int col = COLORS[c] == 0 ? 0x4472C4 : COLORS[c];
                    insertShape(w, col);
                }).show()).show();
    }

    private void insertShape(int kind, int rgb) {
        int W = 600, H = kind == 7 ? 60 : 400, m = 12;
        android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(W, H, android.graphics.Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        android.graphics.Paint fill = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        fill.setColor(0xFF000000 | rgb);
        android.graphics.Paint line = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        line.setStyle(android.graphics.Paint.Style.STROKE);
        line.setStrokeWidth(6);
        line.setColor(0xFF000000 | (((rgb >> 16 & 255) * 6 / 10) << 16 | ((rgb >> 8 & 255) * 6 / 10) << 8 | ((rgb & 255) * 6 / 10)));
        android.graphics.Path p = new android.graphics.Path();
        android.graphics.RectF r = new android.graphics.RectF(m, m, W - m, H - m);
        switch (kind) {
            case 0: p.addRect(r, android.graphics.Path.Direction.CW); break;
            case 1: p.addRoundRect(r, 60, 60, android.graphics.Path.Direction.CW); break;
            case 2: p.addOval(r, android.graphics.Path.Direction.CW); break;
            case 3: p.moveTo(W / 2f, m); p.lineTo(W - m, H - m); p.lineTo(m, H - m); p.close(); break;
            case 4: p.moveTo(W / 2f, m); p.lineTo(W - m, H / 2f); p.lineTo(W / 2f, H - m); p.lineTo(m, H / 2f); p.close(); break;
            case 5:
                p.moveTo(m, H * 0.3f); p.lineTo(W * 0.6f, H * 0.3f); p.lineTo(W * 0.6f, m); p.lineTo(W - m, H / 2f);
                p.lineTo(W * 0.6f, H - m); p.lineTo(W * 0.6f, H * 0.7f); p.lineTo(m, H * 0.7f); p.close();
                break;
            case 6:
                for (int i = 0; i < 10; i++) {
                    double a = -Math.PI / 2 + i * Math.PI / 5, rad = i % 2 == 0 ? Math.min(W, H) / 2f - m : Math.min(W, H) / 5f;
                    float x = (float) (W / 2f + Math.cos(a) * rad), y = (float) (H / 2f + Math.sin(a) * rad);
                    if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
                }
                p.close();
                break;
            default:
                line.setStrokeWidth(10);
                c.drawLine(m, H / 2f, W - m, H / 2f, line);
        }
        if (kind != 7) {
            c.drawPath(p, fill);
            c.drawPath(p, line);
        }
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bo);
        b.recycle();
        insertImage(bo.toByteArray(), "png", 150, kind == 7 ? 15 : 100);
    }

    // links
    private void hyperlinkDialog() {
        final int[] r = formatRange();
        final EditText et = new EditText(this);
        et.setHint("https://example.com  or  mailto:name@example.com");
        Editable ed0 = editor.getText();
        for (ParaSpans.Link l : ed0.getSpans(r[0], Math.max(r[0] + 1, r[1]), ParaSpans.Link.class)) et.setText(l.getURL());
        new AlertDialog.Builder(this).setTitle("Hyperlink").setView(et)
                .setPositiveButton("OK", (d, w) -> {
                    String url = et.getText().toString().trim();
                    if (url.isEmpty()) return;
                    String low = url.toLowerCase(java.util.Locale.ROOT);
                    if (!(low.startsWith("http://") || low.startsWith("https://") || low.startsWith("mailto:") || low.startsWith("tel:") || low.startsWith("#"))) {
                        url = low.contains("@") && !low.contains("/") ? "mailto:" + url : "https://" + url;
                    }
                    pushUndo(true);
                    Editable ed = editor.getText();
                    int s = r[0], e = r[1];
                    if (s == e) {
                        ed.insert(s, url);
                        e = s + url.length();
                    }
                    for (ParaSpans.Link l : ed.getSpans(s, e, ParaSpans.Link.class)) ed.removeSpan(l);
                    ed.setSpan(new ParaSpans.Link(url), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    dirty = true;
                    editor.invalidate();
                }).setNegativeButton("Cancel", null).show();
    }

    private ParaSpans.Link linkAtCursor() {
        Editable ed = editor.getText();
        int p = selStart();
        for (ParaSpans.Link l : ed.getSpans(Math.max(0, p - 1), Math.min(ed.length(), p + 1), ParaSpans.Link.class)) return l;
        return null;
    }

    private void openLink() {
        ParaSpans.Link l = linkAtCursor();
        if (l == null) {
            Toast.makeText(this, "Place the cursor on a link", Toast.LENGTH_SHORT).show();
            return;
        }
        String url = l.getURL();
        if (url.startsWith("#")) {
            for (ParaSpans.Mark m : allMarks()) {
                if (m.name.equals(url.substring(1))) {
                    editor.requestFocus();
                    editor.setSelection(Math.min(editor.length(), editor.getText().getSpanStart(m)));
                    return;
                }
            }
            Toast.makeText(this, "Bookmark \"" + url.substring(1) + "\" not found", Toast.LENGTH_SHORT).show();
            return;
        }
        String low = url.toLowerCase(java.util.Locale.ROOT);
        if (!(low.startsWith("http://") || low.startsWith("https://") || low.startsWith("mailto:") || low.startsWith("tel:"))) {
            Toast.makeText(this, "Only web, mail and phone links are opened", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception ex) {
            Toast.makeText(this, "No app can open this link", Toast.LENGTH_SHORT).show();
        }
    }

    private void removeLink() {
        ParaSpans.Link l = linkAtCursor();
        if (l == null) return;
        pushUndo(true);
        editor.getText().removeSpan(l);
        dirty = true;
        editor.invalidate();
    }

    // ------------------------------------------------------------ layout tab

    /** Holds the page setup (size, margins, columns, line numbers, hyphenation) of the open document. */
    private final DocModel pg = new DocModel();

    private void resetPage() {
        DocModel d = new DocModel();
        pg.pageW = d.pageW;
        pg.pageH = d.pageH;
        pg.marginTop = d.marginTop;
        pg.marginBottom = d.marginBottom;
        pg.marginLeft = d.marginLeft;
        pg.marginRight = d.marginRight;
        pg.columns = 1;
        pg.lineNumbers = false;
        pg.hyphenate = false;
        pg.pageColor = 0;
        pg.watermark = null;
        pg.pageBorder = 0;
        pg.borderColor = 0;
        pg.citeStyle = "APA";
        copyReview(d, pg);
        pg.sources.clear();
        applyPageToEditor();
        review.apply();
    }

    private void copyPage(DocModel from) {
        pg.pageW = from.pageW;
        pg.pageH = from.pageH;
        pg.marginTop = from.marginTop;
        pg.marginBottom = from.marginBottom;
        pg.marginLeft = from.marginLeft;
        pg.marginRight = from.marginRight;
        pg.columns = from.columns;
        pg.lineNumbers = from.lineNumbers;
        pg.hyphenate = from.hyphenate;
        pg.pageColor = from.pageColor;
        pg.watermark = from.watermark;
        pg.pageBorder = from.pageBorder;
        pg.borderColor = from.borderColor;
        pg.citeStyle = from.citeStyle;
        copyReview(from, pg);
        pg.sources.clear();
        for (DocModel.Source so : from.sources) pg.sources.add(so.copy());
        applyPageToEditor();
        review.apply();
    }

    private void applyPageToEditor() {
        editor.showLineNumbers = pg.lineNumbers;
        editor.setBackgroundColor(pg.pageColor != 0 ? 0xFF000000 | pg.pageColor : 0xFFFFFFFF);
        editor.setTextColor(pg.pageColor == 0x404040 ? 0xFFFFFFFF : 0xFF000000);
        editor.watermark = pg.watermark;
        editor.borderStyle = pg.pageBorder;
        editor.borderColor = 0xFF000000 | pg.borderColor;
        editor.setHyphenationFrequency(pg.hyphenate ? Layout.HYPHENATION_FREQUENCY_NORMAL : Layout.HYPHENATION_FREQUENCY_NONE);
        editor.invalidate();
        // the editor is laid out like the page; at once when possible, so a newly set text is laid out only once
        if (!fitPage()) editor.post(this::fitPage);
    }

    // ---- page editing: the editor is as wide as the page, so lines break as on paper ----

    /** Zoom relative to "page fills the screen" (1 = 100%). */
    private float userScale = 1f;
    private int fitWidth;

    private float pxPerPointAtZoom1() {
        return DocBridge.SCALE * getResources().getDisplayMetrics().density;
    }

    /** Sizes margins and text so that one page is exactly as wide as the editor. False before the first layout. */
    private boolean fitPage() {
        View parent = (View) editor.getParent();
        int w = parent == null ? 0 : parent.getWidth();
        if (w <= 0 || pg.pageW <= 0) return false;
        fitWidth = w;
        float density = getResources().getDisplayMetrics().density;
        float viewW = w - 16 * density; // the editor's own margin
        float ppt = viewW / pg.pageW;
        int min = Math.round(4 * density);
        int l = Math.max(min, Math.round(pg.marginLeft * ppt)), r = Math.max(min, Math.round(pg.marginRight * ppt));
        editor.setPadding(l, 0, r, 0); // page margins above and below are drawn as part of the text, so nothing is clipped
        ParaSpans.editorWidth = viewW - l - r;
        setZoom(ppt / pxPerPointAtZoom1() * userScale);
        updatePageHeight();
        return true;
    }

    private void updatePageHeight() {
        float textHeight = Math.max(60, pg.pageH - pg.marginTop - pg.marginBottom);
        // the width stays when zooming, so a page's worth of text grows in both directions
        float ppt = zoom * pxPerPointAtZoom1() / userScale; // pixels per point of the page itself
        editor.setPages(textHeight * ppt * userScale * userScale, Math.round(pg.marginTop * ppt), Math.round(pg.marginBottom * ppt), ppt);
    }

    private void scrollEditorTo(int offset) {
        android.text.Layout l = editor.getLayout();
        if (l == null) return;
        editor.scrollTo(0, l.getLineTop(l.getLineForOffset(Math.max(0, Math.min(offset, editor.length())))));
    }

    private static float clampScale(float s) {
        return Math.max(0.8f, Math.min(4f, s));
    }

    /** Zoom change asked for by the person. A long document takes a moment to set up again, so say so. */
    private void zoomTo(float scale) {
        final float wanted = clampScale(scale);
        if (Math.abs(wanted - userScale) < 0.03f) return;
        final Runnable apply = () -> {
            android.text.Layout before = editor.getLayout();
            final int top = before == null ? 0 : before.getLineStart(before.getLineForVertical(editor.getScrollY()));
            userScale = wanted;
            fitPage();
            editor.postDelayed(() -> scrollEditorTo(top), 80);
        };
        if (editor.length() < BIG_DOC) {
            apply.run();
            return;
        }
        final com.officelite.app.util.LoadDialog wait = new com.officelite.app.util.LoadDialog(this,
                "Zoom " + Math.round(wanted * 100) + "%", "Setting up the whole document\u2026");
        wait.show();
        // the dialog gets a moment to appear before the screen thread is busy
        editor.postDelayed(() -> {
            long t0 = System.currentTimeMillis();
            apply.run();
            editor.post(() -> {
                wait.dismiss();
                com.officelite.app.util.AppLog.i("word", "zoom " + Math.round(wanted * 100) + "% applied in " + (System.currentTimeMillis() - t0) + " ms");
            });
        }, 150);
    }

    private void pageChanged(String msg) {
        dirty = true;
        applyPageToEditor();
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private void marginsDialog() {
        final String[] names = {"Normal (1\")", "Narrow (0.5\")", "Moderate", "Wide", "Custom\u2026"};
        new AlertDialog.Builder(this).setTitle("Margins").setItems(names, (d, w) -> {
            switch (w) {
                case 0: setMargins(72, 72, 72, 72); break;
                case 1: setMargins(36, 36, 36, 36); break;
                case 2: setMargins(72, 72, 54, 54); break;
                case 3: setMargins(72, 72, 144, 144); break;
                default: customMargins();
            }
        }).show();
    }

    private void setMargins(int t, int b, int l, int r) {
        pg.marginTop = t;
        pg.marginBottom = b;
        pg.marginLeft = l;
        pg.marginRight = r;
        pageChanged("Margins set");
    }

    private EditText numField(LinearLayout box, String hint, int val) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setText(String.valueOf(val));
        et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_SIGNED);
        TextView lb = new TextView(this);
        lb.setText(hint);
        box.addView(lb);
        box.addView(et);
        return et;
    }

    private void customMargins() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 20, 40, 0);
        final EditText t = numField(box, "Top (points, 72 = 1 inch)", pg.marginTop), b = numField(box, "Bottom", pg.marginBottom),
                l = numField(box, "Left", pg.marginLeft), r = numField(box, "Right", pg.marginRight);
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(box);
        new AlertDialog.Builder(this).setTitle("Custom margins").setView(sv).setPositiveButton("OK", (d, w) -> {
            int max = 200;
            setMargins(Math.max(0, Math.min(max, parseInt(t.getText().toString(), 72))), Math.max(0, Math.min(max, parseInt(b.getText().toString(), 72))),
                    Math.max(0, Math.min(max, parseInt(l.getText().toString(), 72))), Math.max(0, Math.min(max, parseInt(r.getText().toString(), 72))));
        }).setNegativeButton("Cancel", null).show();
    }

    private void orientationDialog() {
        final String[] names = {"Portrait", "Landscape"};
        new AlertDialog.Builder(this).setTitle("Orientation").setItems(names, (d, w) -> {
            int lo = Math.min(pg.pageW, pg.pageH), hi = Math.max(pg.pageW, pg.pageH);
            pg.pageW = w == 0 ? lo : hi;
            pg.pageH = w == 0 ? hi : lo;
            pageChanged(names[w] + " page");
        }).show();
    }

    private void sizeDialog() {
        final String[] names = {"A4 (210 \u00D7 297 mm)", "A3", "A5", "Letter (8.5 \u00D7 11 in)", "Legal (8.5 \u00D7 14 in)"};
        final int[][] sz = {{595, 842}, {842, 1191}, {420, 595}, {612, 792}, {612, 1008}};
        new AlertDialog.Builder(this).setTitle("Page size").setItems(names, (d, w) -> {
            boolean land = pg.pageW > pg.pageH;
            pg.pageW = land ? sz[w][1] : sz[w][0];
            pg.pageH = land ? sz[w][0] : sz[w][1];
            pageChanged("Page size set");
        }).show();
    }

    private void columnsDialog() {
        final String[] names = {"One", "Two", "Three"};
        new AlertDialog.Builder(this).setTitle("Columns (shown in PDF and saved in docx)").setItems(names, (d, w) -> {
            pg.columns = w + 1;
            pageChanged(pg.columns + " column(s)");
        }).show();
    }

    private void breaksDialog() {
        final String[] names = {"Page break", "Section break (next page)"};
        new AlertDialog.Builder(this).setTitle("Breaks").setItems(names, (d, w) -> {
            insertPageBreak();
            if (w == 1) Toast.makeText(this, "New page started. Page setup applies to the whole document", Toast.LENGTH_LONG).show();
        }).show();
    }

    // ---------- Mailings tab ----------
    public static final String EXTRA_MERGED = "merged_docx";
    private MailMerge.Data mail;
    private int mailKind = MailMerge.LETTERS;
    private int labelCols = 3, labelRows = 8;
    private boolean fieldsHighlighted;

    private final ActivityResultLauncher<String[]> openListLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onListPicked);

    private java.io.File mailFile() {
        return new java.io.File(getFilesDir(), "mail_list.csv");
    }

    /** The recipient list; the last one used is remembered on this phone. */
    private MailMerge.Data mailData() {
        if (mail != null) return mail;
        mail = new MailMerge.Data();
        java.io.File f = mailFile();
        if (f.exists()) {
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                mail = MailMerge.parseCsv(new String(readAll(in), java.nio.charset.StandardCharsets.UTF_8));
            } catch (java.io.IOException e) {
                com.officelite.app.util.AppLog.e("mail", "list unreadable", e);
            }
        }
        return mail;
    }

    private void saveMailData() {
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(mailFile())) {
            out.write(mail.toCsv().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (java.io.IOException e) {
            com.officelite.app.util.AppLog.e("mail", "list not saved", e);
        }
    }

    private static byte[] readAll(InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) {
            bo.write(buf, 0, n);
            if (bo.size() > 60 * 1024 * 1024) throw new java.io.IOException("The file is too large");
        }
        return bo.toByteArray();
    }

    private boolean hasRecipients() {
        if (mailData().size() > 0) return true;
        Toast.makeText(this, "First add recipients (Mailings > Recipients)", Toast.LENGTH_LONG).show();
        return false;
    }

    private void mailStartMenu() {
        final String[] names = {"Letters", "E-mail messages", "Envelopes\u2026", "Labels\u2026", "Step-by-step wizard\u2026"};
        new AlertDialog.Builder(this).setTitle("Start mail merge").setItems(names, (d, w) -> {
            if (w == 4) {
                mailWizard();
                return;
            }
            mailKind = w;
            if (w == MailMerge.ENVELOPES) envelopeDialog();
            else if (w == MailMerge.LABELS) labelsDialog();
            else Toast.makeText(this, names[w] + ": choose recipients, then insert merge fields", Toast.LENGTH_LONG).show();
        }).show();
    }

    private void mailWizard() {
        final String[] kinds = {"Letters", "E-mail", "Envelopes", "Labels"};
        int n = mailData().size();
        final String[] steps = {"1. Document type: " + kinds[mailKind], "2. Recipients: " + (n == 0 ? "none yet" : n + " in list"),
                "3. Insert merge fields", "4. Preview results", "5. Finish and merge"};
        new AlertDialog.Builder(this).setTitle("Mail merge wizard").setItems(steps, (d, w) -> {
            if (w == 0) {
                new AlertDialog.Builder(this).setTitle("Document type").setItems(kinds, (d2, k) -> {
                    mailKind = k;
                    mailWizard();
                }).show();
            } else if (w == 1) recipientsMenu();
            else if (w == 2) insertFieldMenu();
            else if (w == 3) previewMerge();
            else finishMenu();
        }).setNegativeButton("Close", null).show();
    }

    // ---- recipients ----

    private void recipientsMenu() {
        final String[] names = {"Type a new list", "Use an existing list (CSV / Excel file)", "Edit the list"};
        new AlertDialog.Builder(this).setTitle("Select recipients (" + mailData().size() + ")").setItems(names, (d, w) -> {
            if (w == 0) newList();
            else if (w == 1) openListLauncher.launch(new String[]{"*/*"});
            else if (mailData().headers.isEmpty()) newList();
            else editList();
        }).show();
    }

    private void newList() {
        final EditText cols = new EditText(this);
        cols.setText(android.text.TextUtils.join(", ", MailMerge.DEFAULT_COLUMNS));
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Columns (separated by commas)").setView(cols)
                .setPositiveButton("Create", (d, w) -> {
                    MailMerge.Data nd = new MailMerge.Data();
                    for (String c : cols.getText().toString().split(",")) {
                        String h = c.trim().replaceAll("[\u00AB\u00BB|]", "");
                        if (!h.isEmpty() && nd.column(h) < 0) nd.headers.add(h);
                    }
                    if (nd.headers.isEmpty()) return;
                    mail = nd;
                    saveMailData();
                    recipientForm(-1);
                }).setNegativeButton("Cancel", null);
        if (mailData().size() > 0) b.setMessage("The current list of " + mail.size() + " recipient(s) will be replaced.");
        b.show();
    }

    private void editList() {
        final int n = mail.size();
        final String[] items = new String[n + 2];
        items[0] = "+ Add recipient";
        items[1] = "+ Add column";
        for (int i = 0; i < n; i++) {
            StringBuilder sb = new StringBuilder((i + 1) + ". ");
            for (int c = 0; c < mail.headers.size() && sb.length() < 60; c++) {
                String v = mail.get(i, c);
                if (!v.isEmpty()) sb.append(v).append(' ');
            }
            items[i + 2] = sb.toString();
        }
        new AlertDialog.Builder(this).setTitle("Recipient list").setItems(items, (d, w) -> {
            if (w == 0) recipientForm(-1);
            else if (w == 1) addColumn();
            else recipientForm(w - 2);
        }).setNegativeButton("Close", null).show();
    }

    private void addColumn() {
        final EditText et = new EditText(this);
        et.setHint("Column name");
        new AlertDialog.Builder(this).setTitle("Add column").setView(et).setPositiveButton("Add", (d, w) -> {
            String h = et.getText().toString().trim().replaceAll("[\u00AB\u00BB|]", "");
            if (!h.isEmpty() && mail.column(h) < 0) {
                mail.headers.add(h);
                for (int i = 0; i < mail.size(); i++) {
                    String[] old = mail.rows.get(i);
                    String[] nr = new String[mail.headers.size()];
                    for (int c = 0; c < nr.length; c++) nr[c] = c < old.length ? old[c] : "";
                    mail.rows.set(i, nr);
                }
                saveMailData();
            }
            editList();
        }).setNegativeButton("Cancel", null).show();
    }

    /** index -1 adds a new recipient. */
    private void recipientForm(final int index) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (18 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        final EditText[] f = new EditText[mail.headers.size()];
        for (int i = 0; i < f.length; i++) {
            f[i] = new EditText(this);
            f[i].setHint(mail.headers.get(i));
            f[i].setSingleLine(true);
            if (index >= 0) f[i].setText(mail.get(index, i));
            box.addView(f[i]);
        }
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(box);
        final Runnable keep = () -> {
            String[] r = new String[f.length];
            boolean any = false;
            for (int i = 0; i < f.length; i++) {
                r[i] = f[i].getText().toString().trim();
                any |= !r[i].isEmpty();
            }
            if (!any) return;
            if (index >= 0) mail.rows.set(index, r);
            else mail.rows.add(r);
            saveMailData();
        };
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(index < 0 ? "New recipient " + (mail.size() + 1) : "Recipient " + (index + 1)).setView(sv)
                .setPositiveButton("Save", (d, w) -> {
                    keep.run();
                    editList();
                }).setNegativeButton("Cancel", null);
        if (index < 0) {
            b.setNeutralButton("Save & add next", (d, w) -> {
                keep.run();
                recipientForm(-1);
            });
        } else {
            b.setNeutralButton("Delete", (d, w) -> {
                mail.rows.remove(index);
                saveMailData();
                editList();
            });
        }
        b.show();
    }

    private void onListPicked(@Nullable Uri uri) {
        if (uri == null) return;
        final String name = FileUtil.displayName(this, uri);
        final com.officelite.app.util.LoadDialog wait = new com.officelite.app.util.LoadDialog(this, "Reading the list", name);
        wait.show();
        new Thread(() -> {
            MailMerge.Data nd = null;
            String err = null;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("Cannot open file");
                String low = name.toLowerCase(java.util.Locale.ROOT);
                if (low.endsWith(".csv") || low.endsWith(".tsv") || low.endsWith(".txt")) {
                    nd = MailMerge.parseCsv(new String(readAll(in), java.nio.charset.StandardCharsets.UTF_8));
                } else if (com.officelite.app.core.SheetFormats.isSpreadsheetName(name)) {
                    nd = MailMerge.fromWorkbook(com.officelite.app.core.SheetFormats.read(in, -1, name, new com.officelite.app.core.XlsxReader()));
                } else {
                    err = "Choose a CSV or spreadsheet file";
                }
            } catch (Exception | OutOfMemoryError ex) {
                com.officelite.app.util.AppLog.e("mail", "list open failed", ex);
                err = "Could not read the list: " + ex.getMessage();
            }
            final MailMerge.Data got = nd;
            final String fe = err;
            runOnUiThread(() -> {
                wait.dismiss();
                if (got == null || got.size() == 0) {
                    Toast.makeText(this, fe != null ? fe : "No rows found (first row must hold the column names)", Toast.LENGTH_LONG).show();
                    return;
                }
                mail = got;
                saveMailData();
                Toast.makeText(this, got.size() + " recipient(s), columns: " + android.text.TextUtils.join(", ", got.headers), Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    // ---- fields ----

    private void insertField(String token) {
        insertText(MailMerge.OPEN + token + MailMerge.CLOSE);
        if (fieldsHighlighted) highlightFields();
    }

    private void insertFieldMenu() {
        if (mailData().headers.isEmpty()) {
            hasRecipients();
            return;
        }
        final String[] names = mail.headers.toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle("Insert merge field").setItems(names, (d, w) -> insertField(names[w])).show();
    }

    private void greetingMenu() {
        final String[] words = {"Dear", "Hello", "Respected", "To"};
        new AlertDialog.Builder(this).setTitle("Greeting line (word + name)").setItems(words, (d, w) -> insertField("GreetingLine|" + words[w])).show();
    }

    private void rulesMenu() {
        final String[] names = {"If \u2026 Then \u2026 Else", "Skip record if \u2026", "Next record"};
        new AlertDialog.Builder(this).setTitle("Rules").setItems(names, (d, w) -> {
            if (w == 2) {
                insertField("NEXT");
                return;
            }
            if (mailData().headers.isEmpty()) {
                hasRecipients();
                return;
            }
            ruleForm(w == 0);
        }).show();
    }

    private void ruleForm(final boolean ifRule) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (18 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        final android.widget.Spinner field = new android.widget.Spinner(this);
        field.setAdapter(new android.widget.ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, mail.headers));
        final android.widget.Spinner op = new android.widget.Spinner(this);
        op.setAdapter(new android.widget.ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, MailMerge.OPERATORS));
        final EditText value = new EditText(this), then = new EditText(this), other = new EditText(this);
        value.setHint("Compare with");
        then.setHint("Then insert this text");
        other.setHint("Otherwise insert this text");
        box.addView(field);
        box.addView(op);
        box.addView(value);
        if (ifRule) {
            box.addView(then);
            box.addView(other);
        }
        new AlertDialog.Builder(this).setTitle(ifRule ? "If \u2026 Then \u2026 Else" : "Skip record if").setView(box)
                .setPositiveButton("Insert", (d, w) -> {
                    String head = mail.headers.get(field.getSelectedItemPosition()) + "|" + MailMerge.OPERATORS[op.getSelectedItemPosition()] + "|" + clean(value);
                    insertField(ifRule ? "IF|" + head + "|" + clean(then) + "|" + clean(other) : "SKIPIF|" + head);
                }).setNegativeButton("Cancel", null).show();
    }

    private static String clean(EditText et) {
        return et.getText().toString().replaceAll("[\u00AB\u00BB|\\n]", " ");
    }

    private void toggleHighlightFields() {
        fieldsHighlighted = !fieldsHighlighted;
        highlightFields();
        Toast.makeText(this, fieldsHighlighted ? "Merge fields highlighted" : "Highlight off", Toast.LENGTH_SHORT).show();
    }

    private void highlightFields() {
        Editable ed = editor.getText();
        for (ParaSpans.FieldHi h : ed.getSpans(0, ed.length(), ParaSpans.FieldHi.class)) ed.removeSpan(h);
        if (!fieldsHighlighted) return;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\u00AB[^\u00AB\u00BB\\n]*\u00BB").matcher(ed.toString());
        while (m.find()) ed.setSpan(new ParaSpans.FieldHi(), m.start(), m.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    // ---- envelopes and labels ----

    private static final String[] ENV_NAMES = {"DL (220 x 110 mm)", "C5 (229 x 162 mm)", "No. 10 (9.5 x 4.125 in)"};
    private static final int[][] ENV_SIZES = {{624, 312}, {649, 459}, {684, 297}};

    private static DocModel.Para textPara(String text, int sizePt) {
        DocModel.Para p = new DocModel.Para();
        DocModel.Run r = new DocModel.Run(text);
        r.sizePt = sizePt;
        p.runs.add(r);
        return p;
    }

    private void envelopeDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (18 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        final android.widget.Spinner size = new android.widget.Spinner(this);
        size.setAdapter(new android.widget.ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, ENV_NAMES));
        final EditText to = new EditText(this), from = new EditText(this);
        to.setHint("Delivery address");
        to.setMinLines(3);
        if (mailData().size() > 0) to.setText(MailMerge.OPEN + "AddressBlock" + MailMerge.CLOSE);
        from.setHint("Return address (optional)");
        from.setMinLines(2);
        box.addView(size);
        box.addView(to);
        box.addView(from);
        new AlertDialog.Builder(this).setTitle("Envelope (opens as a new document)").setView(box).setPositiveButton("Create", (d, w) -> {
            int[] sz = ENV_SIZES[size.getSelectedItemPosition()];
            DocModel m = new DocModel();
            m.paras.clear();
            m.pageW = sz[0];
            m.pageH = sz[1];
            m.marginTop = m.marginBottom = m.marginLeft = m.marginRight = 24;
            for (String line : from.getText().toString().split("\n")) if (!line.trim().isEmpty()) m.paras.add(textPara(line.trim(), 9));
            boolean first = true;
            for (String line : to.getText().toString().split("\n")) {
                DocModel.Para p = textPara(line.trim(), 13);
                p.indentPt = sz[0] * 2 / 5;
                if (first) p.beforePt = sz[1] / 4;
                first = false;
                m.paras.add(p);
            }
            openAsNewDocument(m, MailMerge.ENVELOPES);
        }).setNegativeButton("Cancel", null).show();
    }

    private static final String[] LABEL_NAMES = {"8 per page (2 x 4)", "14 per page (2 x 7)", "24 per page (3 x 8)", "30 per page (3 x 10)"};
    private static final int[][] LABEL_GRID = {{2, 4}, {2, 7}, {3, 8}, {3, 10}};

    private int labelHeight(DocModel m) {
        return (m.pageH - m.marginTop - m.marginBottom) / Math.max(1, labelRows);
    }

    private void labelsDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (18 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        final android.widget.Spinner grid = new android.widget.Spinner(this);
        grid.setAdapter(new android.widget.ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, LABEL_NAMES));
        grid.setSelection(2);
        final EditText text = new EditText(this);
        text.setHint("Text of one label");
        text.setMinLines(3);
        if (mailData().size() > 0) text.setText(MailMerge.OPEN + "AddressBlock" + MailMerge.CLOSE);
        box.addView(grid);
        box.addView(text);
        new AlertDialog.Builder(this).setTitle("Labels (open as a new document)").setView(box).setPositiveButton("Create", (d, w) -> {
            int[] g = LABEL_GRID[grid.getSelectedItemPosition()];
            labelCols = g[0];
            labelRows = g[1];
            DocModel m = new DocModel();
            m.paras.clear();
            m.columns = labelCols;
            m.marginTop = m.marginBottom = 28;
            m.marginLeft = m.marginRight = 20;
            String t = text.getText().toString();
            for (String line : t.split("\n")) m.paras.add(textPara(line.trim(), 10));
            if (MailMerge.hasFields(t) && mailData().size() > 0) {
                openAsNewDocument(MailMerge.merge(m, mail, 0, mail.size(), MailMerge.LABELS, labelHeight(m)), MailMerge.LABELS);
            } else {
                // same text on every label of one page
                MailMerge.Data one = new MailMerge.Data();
                one.headers.add("n");
                for (int i = 0; i < labelCols * labelRows; i++) one.rows.add(new String[]{""});
                openAsNewDocument(MailMerge.merge(m, one, 0, one.size(), MailMerge.LABELS, labelHeight(m)), MailMerge.LABELS);
            }
        }).setNegativeButton("Cancel", null).show();
    }

    /** Opens a generated document in a second editor window, so the current document is left as it is. */
    private void openAsNewDocument(DocModel m, int kind) {
        java.io.File[] old = getCacheDir().listFiles();
        if (old != null) {
            for (java.io.File o : old) {
                if (o.getName().startsWith("merged_") && System.currentTimeMillis() - o.lastModified() > 86400000L) o.delete();
            }
        }
        java.io.File f = new java.io.File(getCacheDir(), "merged_" + System.currentTimeMillis() + ".docx");
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(f)) {
            WordFormats.write(m, WordFormats.Type.DOCX, "Merged", out);
        } catch (IOException ex) {
            com.officelite.app.util.AppLog.e("mail", "could not create the document", ex);
            Toast.makeText(this, "Could not create the document: " + ex.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        android.content.Intent i = new android.content.Intent(this, WordActivity.class);
        i.putExtra(EXTRA_MERGED, f.getAbsolutePath());
        if (newDocName != null) i.putExtra(EXTRA_NAME, newDocName);
        newDocName = null;
        startActivity(i);
    }

    private void loadMerged(String path) {
        java.io.File f = new java.io.File(path);
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            DocModel m = new DocxReader().read(in);
            copyPage(m);
            docHeader = m.header;
            docFooter = m.footer;
            docPageNum = m.pageNumber;
            updateHfBars();
            loading = true;
            editor.setText(DocBridge.toSpannable(m));
            loading = false;
            String name = getIntent().getStringExtra(EXTRA_NAME);
            docName = name == null ? "Merged" : name;
            dirty = true;
        } catch (IOException ex) {
            loading = false;
            com.officelite.app.util.AppLog.e("mail", "could not open the merged document", ex);
            Toast.makeText(this, "Could not open the merged document", Toast.LENGTH_LONG).show();
        }
    }

    // ---- preview and finish ----

    private DocModel mergedDoc(int from, int to) {
        DocModel t = currentDoc();
        return MailMerge.merge(t, mail, from, to, mailKind, mailKind == MailMerge.LABELS ? labelHeight(t) : 0);
    }

    private PageRenderer renderOf(DocModel m) {
        return new PageRenderer(DocBridge.toSpannable(m), m);
    }

    private void previewMerge() {
        if (!hasRecipients()) return;
        final android.app.Dialog dlg = new android.app.Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar);
        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(0xFFE8EAED);
        final Button prev = new Button(this), next = new Button(this), find = new Button(this), close = new Button(this);
        prev.setText("\u25C0");
        next.setText("\u25B6");
        find.setText("Find");
        close.setText("Close");
        final TextView where = new TextView(this);
        where.setGravity(android.view.Gravity.CENTER);
        bar.addView(prev);
        bar.addView(where, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        bar.addView(next);
        bar.addView(find);
        bar.addView(close);
        final com.officelite.app.util.ZoomFrame page = new com.officelite.app.util.ZoomFrame(this);
        root.addView(bar);
        root.addView(page, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        final int[] at = {0};
        final Runnable show = () -> {
            try {
                DocModel m = mergedDoc(at[0], at[0] + 1);
                final PageRenderer r = renderOf(m);
                PagesView pv = new PagesView(this, r, m.pageW, m.pageH, (c, no) -> drawHeaderFooter(c, m.pageW, m.pageH, m.marginLeft, no));
                page.setPinch(new com.officelite.app.util.ZoomFrame.Pinch() {
                    @Override
                    public void moving(float f, float x, float y) {
                        pv.preview(f, x, y);
                    }

                    @Override
                    public void done(float f, float x, float y) {
                        pv.zoomAt(f, x, y);
                    }
                });
                android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
                hs.addView(pv);
                android.widget.ScrollView vs = new android.widget.ScrollView(this);
                vs.addView(hs);
                page.removeAllViews();
                page.addView(vs);
                where.setText("Record " + (at[0] + 1) + " of " + mail.size());
            } catch (RuntimeException | OutOfMemoryError ex) {
                com.officelite.app.util.AppLog.e("mail", "preview failed", ex);
                Toast.makeText(this, "Could not show the preview: " + ex.getMessage(), Toast.LENGTH_LONG).show();
            }
        };
        prev.setOnClickListener(v -> {
            at[0] = (at[0] + mail.size() - 1) % mail.size();
            show.run();
        });
        next.setOnClickListener(v -> {
            at[0] = (at[0] + 1) % mail.size();
            show.run();
        });
        find.setOnClickListener(v -> findRecipient(i -> {
            at[0] = i;
            show.run();
        }));
        close.setOnClickListener(v -> dlg.dismiss());
        dlg.setOnDismissListener(x -> {
            ParaSpans.unit = Float.NaN;
            ParaSpans.maxWidth = Float.NaN;
            editor.requestLayout();
        });
        show.run();
        dlg.setContentView(root);
        dlg.show();
    }

    private interface RowPick {
        void picked(int row);
    }

    private void findRecipient(final RowPick pick) {
        if (!hasRecipients()) return;
        final EditText et = new EditText(this);
        et.setHint("Name, city, e-mail\u2026");
        new AlertDialog.Builder(this).setTitle("Find recipient").setView(et).setPositiveButton("Find", (d, w) -> {
            final java.util.List<Integer> hits = MailMerge.find(mail, et.getText().toString());
            if (hits.isEmpty()) {
                Toast.makeText(this, "Not found", Toast.LENGTH_SHORT).show();
                return;
            }
            String[] items = new String[hits.size()];
            for (int i = 0; i < items.length; i++) items[i] = (hits.get(i) + 1) + ". " + MailMerge.addressBlock(mail, hits.get(i)).replace('\n', ' ');
            new AlertDialog.Builder(this).setTitle(hits.size() + " found").setItems(items, (d2, k) -> pick.picked(hits.get(k))).show();
        }).setNegativeButton("Cancel", null).show();
    }

    private void finishMenu() {
        if (!hasRecipients()) return;
        final String[] names = {"Edit individual documents", "Print / save as PDF", "Send e-mail messages"};
        new AlertDialog.Builder(this).setTitle("Finish and merge").setItems(names, (d, w) -> {
            if (w == 2) sendEmails();
            else recordRange((from, to) -> {
                if (w == 0) openAsNewDocument(mergedDoc(from, to), mailKind);
                else printMerged(mergedDoc(from, to));
            });
        }).show();
    }

    private interface Range {
        void picked(int from, int to);
    }

    private void recordRange(final Range r) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        int pad = (int) (18 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        final EditText a = new EditText(this), b = new EditText(this);
        a.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        b.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        a.setText("1");
        b.setText(String.valueOf(mail.size()));
        TextView to = new TextView(this);
        to.setText("  to  ");
        box.addView(a);
        box.addView(to);
        box.addView(b);
        new AlertDialog.Builder(this).setTitle("Records").setView(box).setPositiveButton("OK", (d, w) -> {
            try {
                int from = Math.max(1, Integer.parseInt(a.getText().toString().trim()));
                int end = Math.min(mail.size(), Integer.parseInt(b.getText().toString().trim()));
                if (end < from) return;
                r.picked(from - 1, end);
            } catch (NumberFormatException e) {
                Toast.makeText(this, "Enter record numbers", Toast.LENGTH_SHORT).show();
            }
        }).setNegativeButton("Cancel", null).show();
    }

    private void printMerged(DocModel m) {
        final java.io.File f = new java.io.File(getCacheDir(), "print.pdf");
        PdfDocument pdf = new PdfDocument();
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(f)) {
            PageRenderer renderer = renderOf(m);
            for (int i = 0; i < renderer.pageCount(); i++) {
                PdfDocument.Page page = pdf.startPage(new PdfDocument.PageInfo.Builder(m.pageW, m.pageH, i + 1).create());
                renderer.drawPage(page.getCanvas(), i);
                drawHeaderFooter(page.getCanvas(), m.pageW, m.pageH, m.marginLeft, i + 1);
                pdf.finishPage(page);
            }
            pdf.writeTo(out);
        } catch (IOException | RuntimeException | OutOfMemoryError ex) {
            com.officelite.app.util.AppLog.e("mail", "print failed", ex);
            Toast.makeText(this, "Could not prepare the pages: " + ex.getMessage(), Toast.LENGTH_LONG).show();
            return;
        } finally {
            ParaSpans.unit = Float.NaN;
            ParaSpans.maxWidth = Float.NaN;
            pdf.close();
        }
        android.print.PrintManager pm = (android.print.PrintManager) getSystemService(PRINT_SERVICE);
        if (pm == null) {
            Toast.makeText(this, "Printing is not available on this phone", Toast.LENGTH_LONG).show();
            return;
        }
        pm.print("Merged document", new android.print.PrintDocumentAdapter() {
            @Override
            public void onLayout(android.print.PrintAttributes o, android.print.PrintAttributes n, android.os.CancellationSignal cancel,
                                 LayoutResultCallback cb, Bundle extras) {
                cb.onLayoutFinished(new android.print.PrintDocumentInfo.Builder("merged.pdf")
                        .setContentType(android.print.PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), !n.equals(o));
            }

            @Override
            public void onWrite(android.print.PageRange[] pages, android.os.ParcelFileDescriptor dest, android.os.CancellationSignal cancel,
                                WriteResultCallback cb) {
                try (InputStream in = new java.io.FileInputStream(f);
                     OutputStream out = new java.io.FileOutputStream(dest.getFileDescriptor())) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    cb.onWriteFinished(new android.print.PageRange[]{android.print.PageRange.ALL_PAGES});
                } catch (IOException ex) {
                    cb.onWriteFailed(ex.getMessage());
                }
            }
        }, null);
    }

    private void sendEmails() {
        if (mailData().any(0, "Email", "E-mail", "Email Address", "Mail").isEmpty()) {
            boolean some = false;
            for (int i = 0; i < mail.size(); i++) some |= !mail.any(i, "Email", "E-mail", "Email Address", "Mail").isEmpty();
            if (!some) {
                Toast.makeText(this, "The list needs an Email column", Toast.LENGTH_LONG).show();
                return;
            }
        }
        final EditText subject = new EditText(this);
        subject.setHint("Subject (merge fields allowed)");
        new AlertDialog.Builder(this).setTitle("Send e-mail").setMessage("Your mail app opens once for each recipient; send it there, then come back for the next one.")
                .setView(subject).setPositiveButton("Start", (d, w) -> {
                    mailKind = MailMerge.EMAIL;
                    nextEmail(0, subject.getText().toString());
                }).setNegativeButton("Cancel", null).show();
    }

    private void nextEmail(int from, final String subject) {
        int i = from;
        while (i < mail.size() && mail.any(i, "Email", "E-mail", "Email Address", "Mail").isEmpty()) i++;
        if (i >= mail.size()) {
            Toast.makeText(this, "All messages done", Toast.LENGTH_SHORT).show();
            return;
        }
        final int row = i;
        final String to = mail.any(row, "Email", "E-mail", "Email Address", "Mail");
        new AlertDialog.Builder(this).setTitle("E-mail " + (row + 1) + " of " + mail.size()).setMessage(to)
                .setCancelable(false)
                .setPositiveButton("Open mail app", (d, w) -> {
                    DocModel sm = new DocModel();
                    sm.paras.clear();
                    sm.paras.add(textPara(subject, 0));
                    String subj = MailMerge.merge(sm, mail, row, row + 1, MailMerge.EMAIL, 0).plainText();
                    android.content.Intent in = new android.content.Intent(android.content.Intent.ACTION_SENDTO,
                            Uri.parse("mailto:" + Uri.encode(to, "@,;")));
                    in.putExtra(android.content.Intent.EXTRA_EMAIL, new String[]{to});
                    in.putExtra(android.content.Intent.EXTRA_SUBJECT, subj);
                    in.putExtra(android.content.Intent.EXTRA_TEXT, mergedDoc(row, row + 1).plainText());
                    try {
                        startActivity(in);
                        nextEmail(row + 1, subject);
                    } catch (Exception ex) {
                        Toast.makeText(this, "No mail app found on this phone", Toast.LENGTH_LONG).show();
                    }
                })
                .setNeutralButton("Skip", (d, w) -> nextEmail(row + 1, subject))
                .setNegativeButton("Stop", null).show();
    }

    // ---------- References tab ----------
    private int tocLevels = 3;
    private boolean tocPages = true, tocDots = true;
    private static final String[] TOC_IDS = {"TOC1", "TOC2", "TOC3"};

    private void tip(String m) {
        Toast.makeText(this, m, Toast.LENGTH_SHORT).show();
    }

    private String paraStyle(int ps) {
        Editable ed = editor.getText();
        ParaSpans.Named[] n = ed.getSpans(ps, Math.min(ed.length(), ps + 1), ParaSpans.Named.class);
        return n.length > 0 ? n[0].id : null;
    }

    private static boolean idIn(String id, String... ids) {
        if (id == null) return false;
        for (String x : ids) if (x.equals(id)) return true;
        return false;
    }

    /** First and last+1 offsets of the run of consecutive paragraphs that have one of these styles, or null. */
    private int[] regionOf(String... ids) {
        Editable ed = editor.getText();
        int s = -1, e = -1;
        for (int st : paragraphStarts()) {
            if (idIn(paraStyle(st), ids)) {
                if (s < 0) s = st;
                e = Math.min(ed.length(), paraEnd(st) + 1);
            } else if (s >= 0) {
                break;
            }
        }
        return s < 0 ? null : new int[]{s, e};
    }

    /** One paragraph (with its trailing newline) for the References features. */
    private SpannableStringBuilder refPara(String text, String style, int indent, int first, String link, int italicFrom, int italicTo) {
        SpannableStringBuilder sb = new SpannableStringBuilder(text + "\n");
        int n = sb.length();
        if (style != null) sb.setSpan(new ParaSpans.Named(style), 0, n, Spanned.SPAN_PARAGRAPH);
        if (indent > 0 || first != 0) sb.setSpan(new ParaSpans.Indent(indent, first), 0, n, Spanned.SPAN_PARAGRAPH);
        int tl = n - 1;
        if (tl > 0) {
            if ("Caption".equals(style)) {
                sb.setSpan(new StyleSpan(Typeface.ITALIC), 0, tl, DocBridge.FLAGS);
                sb.setSpan(new AbsoluteSizeSpan(Math.round(9 * DocBridge.SCALE), true), 0, tl, DocBridge.FLAGS);
                sb.setSpan(new ForegroundColorSpan(0xFF44546A), 0, tl, DocBridge.FLAGS);
            }
            if (italicTo > italicFrom && italicFrom >= 0 && italicTo <= tl) sb.setSpan(new StyleSpan(Typeface.ITALIC), italicFrom, italicTo, DocBridge.FLAGS);
            if (link != null) sb.setSpan(new ParaSpans.Link(link), 0, tl, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return sb;
    }

    private SpannableStringBuilder plainHeading(String text, String style) {
        SpannableStringBuilder sb = refPara(text, style, 0, 0, null, -1, -1);
        int tl = sb.length() - 1;
        if (style == null && tl > 0) {
            sb.setSpan(new StyleSpan(Typeface.BOLD), 0, tl, DocBridge.FLAGS);
            sb.setSpan(new AbsoluteSizeSpan(Math.round(16 * DocBridge.SCALE), true), 0, tl, DocBridge.FLAGS);
            sb.setSpan(new ForegroundColorSpan(0xFF2F5496), 0, tl, DocBridge.FLAGS);
        }
        return sb;
    }

    private PageRenderer pagesNow() {
        try {
            return new PageRenderer(editor.getText(), pg);
        } catch (RuntimeException | OutOfMemoryError e) {
            return null;
        }
    }

    /** Inserts a block of finished paragraphs (each ends with a newline) at the cursor, or replaces the region when given. */
    private void putBlock(SpannableStringBuilder block, int[] region) {
        Editable ed = editor.getText();
        if (region != null) {
            ed.replace(region[0], region[1], block);
        } else {
            SpannableStringBuilder b = new SpannableStringBuilder(block);
            if (b.length() > 0) b.delete(b.length() - 1, b.length());
            insertParagraphs(b);
        }
        dirty = true;
        editor.invalidate();
    }

    /** Replaces the text [st,en) but keeps the spans that covered exactly that text (marks, links, superscript ...). */
    private void swapText(int st, int en, String t) {
        Editable ed = editor.getText();
        List<Object> keep = new ArrayList<>();
        List<Integer> flags = new ArrayList<>();
        for (Object o : ed.getSpans(st, en, Object.class)) {
            if (ed.getSpanStart(o) == st && ed.getSpanEnd(o) == en && !(o instanceof android.text.style.ParagraphStyle)
                    && (ed.getSpanFlags(o) & Spanned.SPAN_COMPOSING) == 0 && o instanceof android.text.style.CharacterStyle) {
                keep.add(o);
                flags.add(ed.getSpanFlags(o));
            }
        }
        for (Object o : keep) ed.removeSpan(o);
        ed.replace(st, en, t);
        for (int i = 0; i < keep.size(); i++) ed.setSpan(keep.get(i), st, st + t.length(), flags.get(i));
    }

    // ---- table of contents ----

    private void tocMenu() {
        final String[] names = {"Automatic Table 1 (with page numbers)", "Automatic Table 2 (links only)", "Custom table\u2026", "Remove table"};
        new AlertDialog.Builder(this).setTitle("Table of contents").setItems(names, (d, w) -> {
            if (w == 0) {
                tocLevels = 3;
                tocPages = true;
                tocDots = true;
                makeToc();
            } else if (w == 1) {
                tocLevels = 3;
                tocPages = false;
                tocDots = false;
                makeToc();
            } else if (w == 2) {
                customTocDialog();
            } else {
                int[] r = regionOf(TOC_IDS);
                if (r == null) {
                    tip("There is no table of contents");
                    return;
                }
                pushUndo(true);
                editor.getText().delete(r[0], r[1]);
                dirty = true;
            }
        }).show();
    }

    private void customTocDialog() {
        final android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        final android.widget.CheckBox pages = new android.widget.CheckBox(this);
        pages.setText("Show page numbers");
        pages.setChecked(tocPages);
        final android.widget.CheckBox dots = new android.widget.CheckBox(this);
        dots.setText("Dotted leader before the page number");
        dots.setChecked(tocDots);
        final android.widget.RadioGroup lv = new android.widget.RadioGroup(this);
        String[] labels = {"Heading 1 only", "Heading 1 - 2", "Heading 1 - 3"};
        for (int i = 0; i < 3; i++) {
            android.widget.RadioButton rb = new android.widget.RadioButton(this);
            rb.setText(labels[i]);
            rb.setId(100 + i + 1);
            lv.addView(rb);
        }
        lv.check(100 + tocLevels);
        box.addView(pages);
        box.addView(dots);
        box.addView(lv);
        new AlertDialog.Builder(this).setTitle("Custom table of contents").setView(box)
                .setPositiveButton("Insert", (d, w) -> {
                    tocPages = pages.isChecked();
                    tocDots = dots.isChecked() && tocPages;
                    tocLevels = Math.max(1, Math.min(3, lv.getCheckedRadioButtonId() - 100));
                    makeToc();
                }).setNegativeButton("Cancel", null).show();
    }

    private SpannableStringBuilder tocBlock(PageRenderer pr) {
        Editable ed = editor.getText();
        SpannableStringBuilder out = new SpannableStringBuilder();
        for (ParaSpans.Mark m : allMarks()) {
            if (!m.name.startsWith("toc_")) continue;
            String[] parts = m.name.split("_");
            int lv = parts.length > 2 ? Math.max(1, Math.min(3, Integer.parseInt(parts[2]))) : 1;
            int s = ed.getSpanStart(m), e = ed.getSpanEnd(m);
            if (s < 0 || e <= s) continue;
            String title = ed.subSequence(s, e).toString().replace('\n', ' ').trim();
            String line = title;
            if (tocPages) {
                String pageNo = String.valueOf(pr == null ? 1 : pr.pageOf(paraStart(s)));
                int dotsN = tocDots ? Math.max(3, 60 - (lv - 1) * 3 - title.length() - pageNo.length()) : 2;
                StringBuilder sb = new StringBuilder(title).append(' ');
                for (int i = 0; i < dotsN; i++) sb.append(tocDots ? '.' : ' ');
                line = sb.append(' ').append(pageNo).toString();
            }
            out.append(refPara(line, TOC_IDS[lv - 1], (lv - 1) * 14, 0, "#" + m.name, -1, -1));
        }
        return out;
    }

    private void makeToc() {
        Editable ed = editor.getText();
        pushUndo(true);
        int[] old = regionOf(TOC_IDS);
        int at = -1;
        if (old != null) {
            at = old[0];
            ed.delete(old[0], old[1]);
        }
        for (ParaSpans.Mark m : allMarks()) if (m.name.startsWith("toc_")) ed.removeSpan(m);
        int n = 0;
        for (int st : paragraphStarts()) {
            String id = paraStyle(st);
            if (id == null || !id.startsWith("Heading") || id.length() != 8) continue;
            int lv = id.charAt(7) - '0';
            if (lv < 1 || lv > tocLevels) continue;
            int pe = paraEnd(st);
            if (pe <= st || ed.subSequence(st, pe).toString().trim().isEmpty()) continue;
            ed.setSpan(new ParaSpans.Mark("toc_" + (++n) + "_" + lv), st, pe, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (n == 0) {
            tip("No headings found. Give lines the Heading 1-3 style first (Home > Styles)");
            return;
        }
        if (at >= 0) {
            ed.insert(at, tocBlock(pagesNow()));
        } else {
            SpannableStringBuilder all = new SpannableStringBuilder();
            all.append(plainHeading("Contents", null));
            all.append(tocBlock(pagesNow()));
            putBlock(all, null);
        }
        // the table itself moved the text: numbers are worked out again once it is in place
        int[] r = regionOf(TOC_IDS);
        if (r != null) ed.replace(r[0], r[1], tocBlock(pagesNow()));
        dirty = true;
        editor.invalidate();
        tip("Table of contents ready. Tap Update table after changing headings or pages");
    }

    private void updateFields() {
        pushUndo(true);
        renumberCaptions();
        renumberNotes();
        int[] r = regionOf(TOC_IDS);
        if (r != null) {
            int max = 1;
            boolean numbers = false;
            for (int st : paragraphStarts()) {
                String id = paraStyle(st);
                if (idIn(id, TOC_IDS)) {
                    max = Math.max(max, id.charAt(3) - '0');
                    int pe = paraEnd(st);
                    numbers = pe > st && Character.isDigit(editor.getText().charAt(pe - 1));
                }
            }
            tocLevels = max;
            tocPages = numbers;
            tocDots = numbers && editor.getText().subSequence(r[0], r[1]).toString().contains("...");
            makeToc();
        }
        if (regionOf("TableofFigures") != null) makeFigureTable(figureLabelInTable());
        if (regionOf("Bibliography") != null) writeBibliography(true);
        if (regionOf("Index1") != null) makeIndex();
        tip("Fields updated");
    }

    // ---- footnotes and endnotes ----

    private static String roman(int n) {
        String[] r = {"m", "cm", "d", "cd", "c", "xc", "l", "xl", "x", "ix", "v", "iv", "i"};
        int[] v = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < v.length; i++) while (n >= v[i]) {
            sb.append(r[i]);
            n -= v[i];
        }
        return sb.toString();
    }

    private List<ParaSpans.Foot> allNotes() {
        Editable ed = editor.getText();
        ParaSpans.Foot[] fs = ed.getSpans(0, ed.length(), ParaSpans.Foot.class);
        List<ParaSpans.Foot> l = new ArrayList<>(java.util.Arrays.asList(fs));
        java.util.Collections.sort(l, (a, b) -> ed.getSpanStart(a) - ed.getSpanStart(b));
        return l;
    }

    private void renumberNotes() {
        Editable ed = editor.getText();
        int fn = 0, en = 0;
        for (ParaSpans.Foot f : allNotes()) {
            String label = f.kind == 2 ? roman(++en) : String.valueOf(++fn);
            int st = ed.getSpanStart(f), e = ed.getSpanEnd(f);
            if (st < 0 || e <= st) continue;
            if (!ed.subSequence(st, e).toString().equals(label)) swapText(st, e, label);
        }
    }

    private void addNote(final int kind) {
        final EditText et = new EditText(this);
        et.setHint(kind == 2 ? "Endnote text" : "Footnote text");
        et.setMinLines(2);
        new AlertDialog.Builder(this).setTitle(kind == 2 ? "Insert endnote" : "Insert footnote").setView(et)
                .setPositiveButton("Insert", (d, w) -> {
                    String t = et.getText().toString().trim();
                    if (t.isEmpty()) return;
                    insertNoteMarker(kind, t);
                }).setNegativeButton("Cancel", null).show();
    }

    private void insertNoteMarker(int kind, String text) {
        pushUndo(true);
        Editable ed = editor.getText();
        int at = selEnd();
        ed.insert(at, "1");
        ed.setSpan(new ParaSpans.Foot(kind, text), at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        ed.setSpan(new SuperscriptSpan(), at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        renumberNotes();
        editor.setSelection(Math.min(ed.length(), ed.getSpanEnd(ed.getSpans(at, at + 1, ParaSpans.Foot.class)[0])));
        dirty = true;
        tip(kind == 2 ? "Endnote added (listed at the end in Print layout and PDF)" : "Footnote added (at the page bottom in Print layout and PDF)");
    }

    private void nextNote() {
        List<ParaSpans.Foot> l = allNotes();
        if (l.isEmpty()) {
            tip("No footnotes or endnotes yet");
            return;
        }
        Editable ed = editor.getText();
        ParaSpans.Foot pick = l.get(0);
        for (ParaSpans.Foot f : l) {
            if (ed.getSpanStart(f) >= selEnd()) {
                pick = f;
                break;
            }
        }
        editor.requestFocus();
        editor.setSelection(ed.getSpanEnd(pick));
        editNote(pick);
    }

    private void showNotes() {
        final List<ParaSpans.Foot> l = allNotes();
        if (l.isEmpty()) {
            tip("No footnotes or endnotes yet");
            return;
        }
        Editable ed = editor.getText();
        String[] items = new String[l.size()];
        for (int i = 0; i < items.length; i++) {
            ParaSpans.Foot f = l.get(i);
            items[i] = ed.subSequence(ed.getSpanStart(f), ed.getSpanEnd(f)) + (f.kind == 2 ? " (endnote)  " : "  ") + f.text.replace('\n', ' ');
        }
        new AlertDialog.Builder(this).setTitle("Notes").setItems(items, (d, w) -> {
            editor.requestFocus();
            editor.setSelection(Math.min(editor.length(), ed.getSpanEnd(l.get(w))));
            editNote(l.get(w));
        }).setNegativeButton("Close", null).show();
    }

    private void editNote(final ParaSpans.Foot f) {
        final EditText et = new EditText(this);
        et.setText(f.text);
        et.setMinLines(2);
        new AlertDialog.Builder(this).setTitle(f.kind == 2 ? "Endnote" : "Footnote").setView(et)
                .setPositiveButton("Save", (d, w) -> {
                    Editable ed = editor.getText();
                    int s = ed.getSpanStart(f), e = ed.getSpanEnd(f);
                    if (s < 0) return;
                    pushUndo(true);
                    ed.removeSpan(f);
                    ed.setSpan(new ParaSpans.Foot(f.kind, et.getText().toString().trim()), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    dirty = true;
                }).setNeutralButton("Delete", (d, w) -> {
                    Editable ed = editor.getText();
                    int s = ed.getSpanStart(f), e = ed.getSpanEnd(f);
                    if (s < 0) return;
                    pushUndo(true);
                    ed.delete(s, e);
                    renumberNotes();
                    dirty = true;
                }).setNegativeButton("Close", null).show();
    }

    /** The text for Print layout and PDF: footnotes and endnotes are listed at the end of the document. */
    private Spanned withNotesList() {
        List<ParaSpans.Foot> all = allNotes();
        List<ParaSpans.Foot> l = new ArrayList<>();
        for (ParaSpans.Foot f : all) if (f.kind == 2) l.add(f); // footnotes are drawn at the bottom of their page by PageRenderer
        if (l.isEmpty()) return editor.getText();
        SpannableStringBuilder sb = new SpannableStringBuilder(editor.getText());
        sb.append("\nEndnotes\n");
        sb.setSpan(new StyleSpan(Typeface.BOLD), sb.length() - 9, sb.length() - 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        for (int i = 0; i < l.size(); i++) {
            sb.append(roman(i + 1)).append(". ").append(l.get(i).text.replace('\n', ' '));
            if (i < l.size() - 1) sb.append('\n');
        }
        return sb;
    }

    // ---- citations, sources, bibliography ----

    private String authorCite(String author) {
        String[] a = author.split(";");
        for (int i = 0; i < a.length; i++) {
            a[i] = a[i].trim();
            int c = a[i].indexOf(',');
            if (c > 0) a[i] = a[i].substring(0, c).trim();
        }
        if (author.trim().isEmpty()) return "";
        if (a.length == 1) return a[0];
        if (a.length == 2) return a[0] + (pg.citeStyle.equals("APA") ? " & " : " and ") + a[1];
        return a[0] + " et al.";
    }

    private static String endDot(String s) {
        s = s.trim();
        if (s.isEmpty()) return s;
        char c = s.charAt(s.length() - 1);
        return c == '.' || c == '?' || c == '!' ? s : s + ".";
    }

    private String citeText(DocModel.Source s, String page) {
        String au = authorCite(s.author);
        if (au.isEmpty()) au = s.title;
        String yr = s.year.isEmpty() ? "n.d." : s.year;
        if (pg.citeStyle.equals("MLA")) return "(" + au + (page.isEmpty() ? "" : " " + page) + ")";
        return "(" + au + ", " + yr + (page.isEmpty() ? "" : ", p. " + page) + ")";
    }

    /** {entry text, italic from, italic to}. */
    private Object[] bibEntry(DocModel.Source s) {
        StringBuilder sb = new StringBuilder();
        int it0 = -1, it1 = -1;
        String style = pg.citeStyle;
        String au = s.author.replace(";", ",").trim();
        if (!au.isEmpty()) sb.append(endDot(au)).append(' ');
        if (style.equals("APA")) {
            sb.append('(').append(s.year.isEmpty() ? "n.d." : s.year).append("). ");
            it0 = sb.length();
            sb.append(endDot(s.title));
            it1 = sb.length();
            if (!s.publisher.isEmpty()) sb.append(' ').append(endDot(s.publisher));
        } else {
            it0 = sb.length();
            sb.append(endDot(s.title));
            it1 = sb.length();
            String pub = s.publisher.isEmpty() ? "" : s.publisher;
            String yr = s.year;
            String tail = pub + (!pub.isEmpty() && !yr.isEmpty() ? ", " : "") + yr;
            if (!tail.isEmpty()) sb.append(' ').append(endDot(tail));
        }
        if (!s.pages.isEmpty()) sb.append(" pp. ").append(endDot(s.pages));
        if (!s.url.isEmpty()) sb.append(' ').append(s.url);
        return new Object[]{sb.toString().trim(), it0, it1};
    }

    private void writeBibliography(boolean update) {
        if (pg.sources.isEmpty()) {
            tip("Add a source first (Manage sources)");
            return;
        }
        Editable ed = editor.getText();
        pushUndo(true);
        List<DocModel.Source> sorted = new ArrayList<>(pg.sources);
        java.util.Collections.sort(sorted, (a, b) -> {
            int c = a.author.compareToIgnoreCase(b.author);
            return c != 0 ? c : a.year.compareTo(b.year);
        });
        SpannableStringBuilder body = new SpannableStringBuilder();
        for (DocModel.Source s : sorted) {
            Object[] e = bibEntry(s);
            body.append(refPara((String) e[0], "Bibliography", 36, -36, null, (Integer) e[1], (Integer) e[2]));
        }
        String head = pg.citeStyle.equals("APA") ? "References" : pg.citeStyle.equals("MLA") ? "Works Cited" : "Bibliography";
        int[] r = regionOf("Bibliography");
        if (r != null) {
            ed.replace(r[0], r[1], body);
            // the heading above the entries follows the style
            int hs = paraStart(Math.max(0, r[0] - 1));
            String cur = ed.subSequence(hs, Math.max(hs, paraEnd(hs))).toString();
            if (cur.equals("References") || cur.equals("Works Cited") || cur.equals("Bibliography")) {
                if (!cur.equals(head)) swapText(hs, hs + cur.length(), head);
            }
        } else if (!update) {
            SpannableStringBuilder all = new SpannableStringBuilder();
            all.append(plainHeading(head, "Heading1"));
            all.append(body);
            putBlock(all, null);
        }
        dirty = true;
        editor.invalidate();
    }

    private void bibliographyMenu() {
        final String[] names = {"Insert bibliography", "Update bibliography"};
        new AlertDialog.Builder(this).setTitle("Bibliography").setItems(names, (d, w) -> {
            if (w == 1 && regionOf("Bibliography") == null) {
                tip("There is no bibliography yet");
                return;
            }
            writeBibliography(w == 1);
        }).show();
    }

    private void citeStyleMenu() {
        final String[] names = {"APA", "MLA", "Chicago"};
        int cur = java.util.Arrays.asList(names).indexOf(pg.citeStyle);
        new AlertDialog.Builder(this).setTitle("Citation style").setSingleChoiceItems(names, Math.max(0, cur), (d, w) -> {
            pg.citeStyle = names[w];
            dirty = true;
            d.dismiss();
            if (regionOf("Bibliography") != null) writeBibliography(true);
            tip(names[w] + " style selected" + (w == 2 ? ": citations are inserted as footnotes" : ""));
        }).show();
    }

    private void insertCitation() {
        if (pg.sources.isEmpty()) {
            sourceForm(null, () -> insertCitation());
            return;
        }
        final String[] items = new String[pg.sources.size() + 1];
        for (int i = 0; i < pg.sources.size(); i++) {
            DocModel.Source s = pg.sources.get(i);
            items[i] = (s.author.isEmpty() ? s.title : s.author) + " (" + (s.year.isEmpty() ? "n.d." : s.year) + ")  " + s.title;
        }
        items[items.length - 1] = "Add new source\u2026";
        new AlertDialog.Builder(this).setTitle("Insert citation").setItems(items, (d, w) -> {
            if (w == items.length - 1) {
                sourceForm(null, () -> insertCitation());
                return;
            }
            final DocModel.Source s = pg.sources.get(w);
            final EditText pgEt = new EditText(this);
            pgEt.setHint("Page (optional)");
            new AlertDialog.Builder(this).setTitle("Citation").setView(pgEt).setPositiveButton("Insert", (d2, w2) -> {
                String page = pgEt.getText().toString().trim();
                if (pg.citeStyle.equals("Chicago")) {
                    String au = s.author.replace(";", ",").trim();
                    String note = (au.isEmpty() ? "" : au + ", ") + s.title + " (" + (s.publisher.isEmpty() ? "" : s.publisher + ", ") + s.year + ")"
                            + (page.isEmpty() ? "" : ", " + page) + ".";
                    insertNoteMarker(1, note);
                } else {
                    insertText(citeText(s, page));
                }
            }).setNegativeButton("Cancel", null).show();
        }).show();
    }

    private void manageSources() {
        final List<DocModel.Source> l = pg.sources;
        final String[] items = new String[l.size() + 1];
        for (int i = 0; i < l.size(); i++) items[i] = l.get(i).tag + "  \u2013  " + l.get(i).author + " " + l.get(i).year + "  " + l.get(i).title;
        items[l.size()] = "+ Add new source\u2026";
        new AlertDialog.Builder(this).setTitle("Sources in this document").setItems(items, (d, w) -> {
            sourceForm(w == l.size() ? null : l.get(w), () -> manageSources());
        }).setNegativeButton("Close", null).show();
    }

    private void sourceForm(final DocModel.Source existing, final Runnable after) {
        final android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad = (int) (18 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        final android.widget.Spinner type = new android.widget.Spinner(this);
        final String[] types = {"Book", "Journal article", "Website", "Report", "Other"};
        type.setAdapter(new android.widget.ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, types));
        box.addView(type);
        final String[] hints = {"Author (last name, or several separated by ;)", "Title", "Year", "Publisher / journal", "Web address (optional)", "Pages (optional)"};
        final EditText[] f = new EditText[hints.length];
        for (int i = 0; i < hints.length; i++) {
            f[i] = new EditText(this);
            f[i].setHint(hints[i]);
            f[i].setSingleLine(true);
            box.addView(f[i]);
        }
        if (existing != null) {
            type.setSelection(Math.max(0, java.util.Arrays.asList(types).indexOf(existing.type)));
            f[0].setText(existing.author);
            f[1].setText(existing.title);
            f[2].setText(existing.year);
            f[3].setText(existing.publisher);
            f[4].setText(existing.url);
            f[5].setText(existing.pages);
        }
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(box);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(existing == null ? "New source" : "Edit source").setView(sv)
                .setPositiveButton("Save", (d, w) -> {
                    String title = f[1].getText().toString().trim();
                    if (title.isEmpty()) {
                        tip("A title is needed");
                        return;
                    }
                    DocModel.Source s = existing != null ? existing : new DocModel.Source();
                    s.type = types[type.getSelectedItemPosition()];
                    s.author = f[0].getText().toString().trim();
                    s.title = title;
                    s.year = f[2].getText().toString().trim();
                    s.publisher = f[3].getText().toString().trim();
                    s.url = f[4].getText().toString().trim();
                    s.pages = f[5].getText().toString().trim();
                    if (existing == null) {
                        String base = s.author.replaceAll("[^\\p{L}]", "");
                        base = (base.length() > 3 ? base.substring(0, 3) : base.isEmpty() ? "Src" : base)
                                + (s.year.length() >= 2 ? s.year.substring(s.year.length() - 2) : "");
                        String tag = base;
                        int n = 1;
                        boolean clash = true;
                        while (clash) {
                            clash = false;
                            for (DocModel.Source o : pg.sources) if (o.tag.equals(tag)) clash = true;
                            if (clash) tag = base + (++n);
                        }
                        s.tag = tag;
                        pg.sources.add(s);
                    }
                    dirty = true;
                    if (regionOf("Bibliography") != null) writeBibliography(true);
                    if (after != null) after.run();
                }).setNegativeButton("Cancel", null);
        if (existing != null) {
            b.setNeutralButton("Delete", (d, w) -> {
                pg.sources.remove(existing);
                dirty = true;
                if (after != null) after.run();
            });
        }
        b.show();
    }

    // ---- captions, table of figures, cross-references ----

    private static final String[] CAP_LABELS = {"Figure", "Table", "Equation"};

    private void captionDialog() {
        final android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        final android.widget.Spinner label = new android.widget.Spinner(this);
        label.setAdapter(new android.widget.ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, CAP_LABELS));
        final android.widget.Spinner pos = new android.widget.Spinner(this);
        pos.setAdapter(new android.widget.ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, new String[]{"Below the selected line", "Above the selected line"}));
        final EditText txt = new EditText(this);
        txt.setHint("Caption text (optional)");
        box.addView(label);
        box.addView(txt);
        box.addView(pos);
        new AlertDialog.Builder(this).setTitle("Insert caption").setView(box).setPositiveButton("Insert", (d, w) -> {
            insertCaption(CAP_LABELS[label.getSelectedItemPosition()], txt.getText().toString().trim(), pos.getSelectedItemPosition() == 1);
        }).setNegativeButton("Cancel", null).show();
    }

    private void insertCaption(String label, String text, boolean above) {
        Editable ed = editor.getText();
        pushUndo(true);
        int ps = paraStart(selStart());
        int at = above ? ps : Math.min(ed.length(), paraEnd(selStart()) + 1);
        String lab = label + " 0";
        String line = text.isEmpty() ? lab : lab + ": " + text;
        SpannableStringBuilder p = refPara(line, "Caption", 0, 0, null, -1, -1);
        if (at >= ed.length()) {
            ed.insert(ed.length(), "\n");
            at = ed.length();
        }
        ed.insert(at, p);
        ed.setSpan(new ParaSpans.Mark("cap_" + System.currentTimeMillis() % 100000000L), at, at + lab.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        renumberCaptions();
        editor.setSelection(Math.min(ed.length(), at + line.length()));
        dirty = true;
        editor.invalidate();
    }

    private List<ParaSpans.Mark> captionMarks() {
        List<ParaSpans.Mark> l = new ArrayList<>();
        for (ParaSpans.Mark m : allMarks()) if (m.name.startsWith("cap_")) l.add(m);
        return l;
    }

    /** "Figure 3" text of the caption mark, its label word, and updates numbers in order; links to the captions follow. */
    private void renumberCaptions() {
        Editable ed = editor.getText();
        java.util.Map<String, Integer> count = new java.util.HashMap<>();
        for (ParaSpans.Mark m : captionMarks()) {
            int s = ed.getSpanStart(m), e = ed.getSpanEnd(m);
            if (s < 0 || e <= s) continue;
            String cur = ed.subSequence(s, e).toString();
            int sp = cur.lastIndexOf(' ');
            String word = sp > 0 ? cur.substring(0, sp) : cur;
            int n = count.containsKey(word) ? count.get(word) + 1 : 1;
            count.put(word, n);
            String nl = word + " " + n;
            if (!nl.equals(cur)) {
                for (android.text.style.URLSpan u : ed.getSpans(0, ed.length(), android.text.style.URLSpan.class)) {
                    if (u instanceof ParaSpans.Link && u.getURL().equals("#" + m.name)) {
                        int ls = ed.getSpanStart(u), le = ed.getSpanEnd(u);
                        if (ls >= 0 && le > ls && ed.subSequence(ls, le).toString().equals(cur)) swapText(ls, le, nl);
                    }
                }
                s = ed.getSpanStart(m);
                e = ed.getSpanEnd(m);
                swapText(s, e, nl);
            }
        }
    }

    private String figureLabelInTable() {
        int[] r = regionOf("TableofFigures");
        if (r != null) {
            String t = editor.getText().subSequence(r[0], Math.min(r[1], r[0] + 12)).toString();
            for (String l : CAP_LABELS) if (t.startsWith(l)) return l;
        }
        return "Figure";
    }

    private void figureTableDialog() {
        new AlertDialog.Builder(this).setTitle("Table of figures").setItems(CAP_LABELS, (d, w) -> makeFigureTable(CAP_LABELS[w])).show();
    }

    private SpannableStringBuilder figureBlock(String label, PageRenderer pr) {
        Editable ed = editor.getText();
        SpannableStringBuilder out = new SpannableStringBuilder();
        for (ParaSpans.Mark m : captionMarks()) {
            int s = ed.getSpanStart(m);
            if (s < 0) continue;
            int ps = paraStart(s), pe = paraEnd(s);
            String line = ed.subSequence(ps, pe).toString().trim();
            if (!line.startsWith(label + " ")) continue;
            String pageNo = String.valueOf(pr == null ? 1 : pr.pageOf(ps));
            int dotsN = Math.max(3, 60 - line.length() - pageNo.length());
            StringBuilder sb = new StringBuilder(line).append(' ');
            for (int i = 0; i < dotsN; i++) sb.append('.');
            out.append(refPara(sb.append(' ').append(pageNo).toString(), "TableofFigures", 0, 0, "#" + m.name, -1, -1));
        }
        return out;
    }

    private void makeFigureTable(String label) {
        Editable ed = editor.getText();
        pushUndo(true);
        renumberCaptions();
        int[] old = regionOf("TableofFigures");
        SpannableStringBuilder b = figureBlock(label, pagesNow());
        if (b.length() == 0) {
            tip("No " + label.toLowerCase(java.util.Locale.ROOT) + " captions yet (Insert caption first)");
            return;
        }
        if (old != null) {
            ed.replace(old[0], old[1], b);
        } else {
            SpannableStringBuilder all = new SpannableStringBuilder();
            all.append(plainHeading("Table of " + label + "s", null));
            all.append(b);
            putBlock(all, null);
        }
        int[] r = regionOf("TableofFigures");
        if (r != null) ed.replace(r[0], r[1], figureBlock(label, pagesNow()));
        dirty = true;
        editor.invalidate();
    }

    private void captionCrossRef() {
        final List<ParaSpans.Mark> caps = captionMarks();
        final Editable ed = editor.getText();
        final String[] items = new String[caps.size() + 1];
        for (int i = 0; i < caps.size(); i++) {
            int s = ed.getSpanStart(caps.get(i));
            items[i] = ed.subSequence(paraStart(s), Math.min(ed.length(), paraEnd(s))).toString();
        }
        items[caps.size()] = "Bookmark\u2026";
        new AlertDialog.Builder(this).setTitle("Cross-reference to").setItems(items, (d, w) -> {
            if (w == caps.size()) {
                crossReference();
                return;
            }
            ParaSpans.Mark m = caps.get(w);
            String label = ed.subSequence(ed.getSpanStart(m), ed.getSpanEnd(m)).toString();
            pushUndo(true);
            int at = selStart();
            ed.replace(at, selEnd(), label);
            ed.setSpan(new ParaSpans.Link("#" + m.name), at, at + label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            dirty = true;
            editor.invalidate();
            tip("Cross-reference added. Update table renews it after renumbering");
        }).setNegativeButton("Cancel", null).show();
    }

    // ---- index ----

    private String indexName(String entry) {
        StringBuilder sb = new StringBuilder("idx_");
        String e = entry.trim();
        if (e.length() > 28) e = e.substring(0, 28);
        for (int i = 0; i < e.length(); i++) sb.append(Character.isLetterOrDigit(e.charAt(i)) ? e.charAt(i) : '_');
        sb.append('_').append(System.currentTimeMillis() % 1000000L);
        return sb.toString();
    }

    private static String indexEntryOf(String name) {
        int last = name.lastIndexOf('_');
        return name.substring(4, Math.max(4, last)).replace('_', ' ').trim();
    }

    private void markIndexEntry() {
        Editable ed = editor.getText();
        int s = selStart(), e = selEnd();
        if (e <= s) {
            int ps = paraStart(s), pe = paraEnd(s);
            while (s > ps && Character.isLetterOrDigit(ed.charAt(s - 1))) s--;
            e = Math.max(e, s);
            while (e < pe && Character.isLetterOrDigit(ed.charAt(e))) e++;
        }
        if (e <= s) {
            tip("Select the word or phrase to index");
            return;
        }
        final int fs = s, fe = e;
        final EditText et = new EditText(this);
        et.setText(ed.subSequence(s, e).toString().replace('\n', ' ').trim());
        new AlertDialog.Builder(this).setTitle("Mark index entry").setView(et).setPositiveButton("Mark", (d, w) -> {
            String entry = et.getText().toString().trim();
            if (entry.isEmpty()) return;
            pushUndo(true);
            editor.getText().setSpan(new ParaSpans.Mark(indexName(entry)), fs, fe, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            dirty = true;
            tip("Entry marked: " + entry);
        }).setNegativeButton("Cancel", null).show();
    }

    private void makeIndex() {
        Editable ed = editor.getText();
        java.util.TreeMap<String, java.util.TreeSet<Integer>> map = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        int[] old = regionOf("Index1");
        if (old != null) ed.delete(old[0], old[1]);
        boolean any = false;
        for (ParaSpans.Mark m : allMarks()) if (m.name.startsWith("idx_")) any = true;
        if (!any) {
            tip("No entries yet. Select a word and tap Mark entry");
            return;
        }
        pushUndo(true);
        int at = old == null ? -1 : old[0];
        PageRenderer pr = pagesNow();
        SpannableStringBuilder out = new SpannableStringBuilder();
        if (old == null) out.append(plainHeading("Index", null));
        // page numbers are worked out after the index is in place, so two passes
        for (int pass = 0; pass < 2; pass++) {
            map.clear();
            for (ParaSpans.Mark m : allMarks()) {
                if (!m.name.startsWith("idx_")) continue;
                int s = ed.getSpanStart(m);
                if (s < 0) continue;
                String key = indexEntryOf(m.name);
                if (key.isEmpty()) continue;
                if (!map.containsKey(key)) map.put(key, new java.util.TreeSet<Integer>());
                map.get(key).add(pr == null ? 1 : pr.pageOf(paraStart(s)));
            }
            SpannableStringBuilder body = new SpannableStringBuilder();
            char letter = 0;
            for (java.util.Map.Entry<String, java.util.TreeSet<Integer>> en : map.entrySet()) {
                char c = Character.toUpperCase(en.getKey().charAt(0));
                if (c != letter) {
                    letter = c;
                    SpannableStringBuilder lh = refPara(String.valueOf(c), "Index1", 0, 0, null, -1, -1);
                    lh.setSpan(new StyleSpan(Typeface.BOLD), 0, lh.length() - 1, DocBridge.FLAGS);
                    body.append(lh);
                }
                StringBuilder sb = new StringBuilder(en.getKey()).append(", ");
                boolean first = true;
                for (int p : en.getValue()) {
                    if (!first) sb.append(", ");
                    sb.append(p);
                    first = false;
                }
                body.append(refPara(sb.toString(), "Index1", 12, 0, null, -1, -1));
            }
            if (pass == 0) {
                SpannableStringBuilder all = new SpannableStringBuilder(out);
                all.append(body);
                if (at >= 0) ed.insert(at, all);
                else putBlock(all, null);
                pr = pagesNow();
            } else {
                int[] r = regionOf("Index1");
                if (r != null) ed.replace(r[0], r[1], body);
            }
        }
        dirty = true;
        editor.invalidate();
        tip("Index inserted. Update index after editing");
    }

    // ---------- Design tab ----------
    private static final String[] THEME_NAMES = {"Office", "Facet", "Ion", "Retrospect", "Slate", "Savon", "Wisp", "Integral",
            "Basis", "Berlin", "Circuit", "Damask", "Droplet", "Frame", "Gallery", "Mesh", "Organic", "Parallax", "Quotable",
            "Vapor", "Dividend", "Crop", "Banded", "Celestial", "Mono"};
    // body font, heading font, dark colour, accent colour
    private static final String[][] THEME_FONTS = {
            {"Calibri", "Calibri"}, {"Trebuchet MS", "Trebuchet MS"}, {"Century Gothic", "Century Gothic"}, {"Calibri", "Calibri"},
            {"Calibri", "Calibri"}, {"Garamond", "Garamond"}, {"Garamond", "Century Gothic"}, {"Tw Cen MT", "Tw Cen MT"},
            {"Tw Cen MT", "Tw Cen MT"}, {"Trebuchet MS", "Trebuchet MS"}, {"Tw Cen MT", "Tw Cen MT"}, {"Cambria", "Cambria"},
            {"Georgia", "Trebuchet MS"}, {"Corbel", "Corbel"}, {"Garamond", "Garamond"}, {"Georgia", "Georgia"},
            {"Garamond", "Garamond"}, {"Calibri", "Calibri"}, {"Verdana", "Verdana"}, {"Century Gothic", "Century Gothic"},
            {"Arial", "Arial"}, {"Franklin Gothic Book", "Franklin Gothic Book"}, {"Times New Roman", "Arial"},
            {"Calibri", "Calibri"}, {"Courier New", "Courier New"}};
    private static final int[][] THEME_COLORS = {
            {0x1F3864, 0x2F5496}, {0x2C5F2D, 0x4F8A3B}, {0x1E3A5F, 0x2E74B5}, {0x7F2F1A, 0xC0504D}, {0x3B3B3B, 0x70777D},
            {0x3A3A52, 0x6D4C9F}, {0x5A3E1B, 0xA5601A}, {0x1F4E5F, 0x2E8BA6}, {0x2B4D2B, 0x6AA84F}, {0x4A1D1D, 0xB03A2E},
            {0x14375E, 0x1E88E5}, {0x4B2E6F, 0x9B59B6}, {0x0B4F6C, 0x20A4C9}, {0x333333, 0xE07B00}, {0x5C3A21, 0xB5835A},
            {0x2D4739, 0x509E78}, {0x4A5D23, 0x8DA84F}, {0x1B2A49, 0x3F51B5}, {0x4E342E, 0xBF6B3B}, {0x1A237E, 0x5C6BC0},
            {0x263238, 0x00897B}, {0x37474F, 0xD84315}, {0x212121, 0x6D6D6D}, {0x0D1B3E, 0x4A90E2}, {0x000000, 0x555555}};
    private static final String[] PALETTE_NAMES = {"Office", "Blue", "Blue Green", "Green", "Orange", "Red", "Violet",
            "Brown", "Grayscale", "Teal", "Marquee", "Slipstream"};
    private static final int[][] PALETTES = {
            {0x1F3864, 0x2F5496}, {0x17375E, 0x1F77B4}, {0x0B4F6C, 0x20A4C9}, {0x2C5F2D, 0x4F8A3B}, {0x8A3B00, 0xE07B00},
            {0x7F1D1D, 0xD32F2F}, {0x4B2E6F, 0x8E44AD}, {0x4E342E, 0xA1704A}, {0x212121, 0x6D6D6D}, {0x00544C, 0x00897B},
            {0x1B2A49, 0xF39C12}, {0x1A237E, 0x2196F3}};
    private static final String[] PAIR_NAMES = {"Calibri / Calibri", "Cambria / Calibri", "Arial / Times New Roman", "Georgia / Verdana",
            "Trebuchet MS / Georgia", "Times New Roman / Arial", "Verdana / Verdana", "Courier New / Courier New", "Tahoma / Tahoma",
            "Arial Narrow / Arial", "Comic Sans MS / Calibri"};
    private static final String[][] PAIRS = {{"Calibri", "Calibri"}, {"Calibri", "Cambria"}, {"Times New Roman", "Arial"}, {"Verdana", "Georgia"},
            {"Georgia", "Trebuchet MS"}, {"Arial", "Times New Roman"}, {"Verdana", "Verdana"}, {"Courier New", "Courier New"},
            {"Tahoma", "Tahoma"}, {"Arial", "Arial Narrow"}, {"Calibri", "Comic Sans MS"}};

    /** Heading fonts/colours and body fonts as direct formatting (null = leave that part alone). */
    private void restyle(String body, String head, int[] cols) {
        pushUndo(true);
        Editable ed = editor.getText();
        for (int st : paragraphStarts()) {
            int pe = paraEnd(st);
            if (pe <= st) continue;
            String id = null;
            for (ParaSpans.Named nm : ed.getSpans(st, Math.min(ed.length(), st + 1), ParaSpans.Named.class)) id = nm.id;
            boolean heading = id != null && (id.startsWith("Heading") || id.equals("Title") || id.equals("Subtitle"));
            if (id != null && !heading) {
                if (body != null) {
                    clearSpans(DocFontSpan.class, st, pe, null);
                    applySpan(new DocFontSpan(body), st, pe);
                }
                continue;
            }
            if (!heading) {
                if (body != null) {
                    clearSpans(DocFontSpan.class, st, pe, null);
                    applySpan(new DocFontSpan(body), st, pe);
                }
                continue;
            }
            if (head != null) {
                clearSpans(DocFontSpan.class, st, pe, null);
                applySpan(new DocFontSpan(head), st, pe);
            }
            if (cols != null && !id.equals("Subtitle")) {
                boolean dark = id.equals("Title") || id.equals("Heading3") || id.equals("Heading6") || id.equals("Heading7");
                clearSpans(ForegroundColorSpan.class, st, pe, null);
                applySpan(new ForegroundColorSpan(0xFF000000 | cols[dark ? 0 : 1]), st, pe);
            }
        }
        dirty = true;
        editor.invalidate();
    }

    private void themesDialog() {
        final String[] items = new String[THEME_NAMES.length];
        for (int i = 0; i < items.length; i++) {
            items[i] = THEME_NAMES[i] + "  \u2013  " + THEME_FONTS[i][1] + " / " + THEME_FONTS[i][0];
        }
        new AlertDialog.Builder(this).setTitle("Themes").setItems(items, (d, w) -> {
            restyle(THEME_FONTS[w][0], THEME_FONTS[w][1], THEME_COLORS[w]);
            Toast.makeText(this, THEME_NAMES[w] + " theme applied to headings and body text", Toast.LENGTH_SHORT).show();
        }).show();
    }

    private void themeColorsDialog() {
        new AlertDialog.Builder(this).setTitle("Theme colors").setItems(PALETTE_NAMES, (d, w) -> {
            restyle(null, null, PALETTES[w]);
            Toast.makeText(this, PALETTE_NAMES[w] + " colors applied to headings", Toast.LENGTH_SHORT).show();
        }).show();
    }

    private void themeFontsDialog() {
        new AlertDialog.Builder(this).setTitle("Theme fonts (heading / body)").setItems(PAIR_NAMES, (d, w) -> {
            restyle(PAIRS[w][0], PAIRS[w][1], null);
            Toast.makeText(this, "Fonts applied", Toast.LENGTH_SHORT).show();
        }).show();
    }

    private void effectsDialog() {
        final String[] names = {"Basic (single, 8 pt after)", "Compact (no spacing)", "Relaxed (1.15, 10 pt after)",
                "Double spaced", "Book (justified, first-line indent)", "Reset paragraph spacing"};
        new AlertDialog.Builder(this).setTitle("Document effects (paragraph spacing)").setItems(names, (d, w) -> {
            pushUndo(true);
            Editable ed = editor.getText();
            int[][] pr = {{0, 8, 100}, {0, 0, 100}, {0, 10, 115}, {0, 0, 200}, {0, 0, 100}, {0, 0, 100}};
            for (int st : paragraphStarts()) {
                int pe = Math.min(ed.length(), paraEnd(st) + 1);
                if (pe <= st) continue;
                int lim = Math.min(ed.length(), st + 1);
                if (ed.getSpans(st, lim, ParaSpans.Row.class).length > 0 || ed.getSpans(st, lim, ParaSpans.Img.class).length > 0) continue;
                boolean head = ed.getSpans(st, lim, ParaSpans.Named.class).length > 0;
                for (ParaSpans.Gap a : ed.getSpans(st, lim, ParaSpans.Gap.class)) ed.removeSpan(a);
                for (ParaSpans.Spacing a : ed.getSpans(st, lim, ParaSpans.Spacing.class)) ed.removeSpan(a);
                if (w != 5 && !head) {
                    if (pr[w][1] > 0) ed.setSpan(new ParaSpans.Gap(pr[w][0], pr[w][1]), st, pe, Spanned.SPAN_PARAGRAPH);
                    if (pr[w][2] != 100) ed.setSpan(new ParaSpans.Spacing(pr[w][2]), st, pe, Spanned.SPAN_PARAGRAPH);
                }
                if (!head && w >= 4 || w == 5) {
                    for (ParaSpans.Justify j : ed.getSpans(st, lim, ParaSpans.Justify.class)) ed.removeSpan(j);
                    for (ParaSpans.Indent a : ed.getSpans(st, lim, ParaSpans.Indent.class)) {
                        if (w == 5 || a.firstPt > 0) ed.removeSpan(a);
                    }
                    if (w == 4) {
                        ed.setSpan(new ParaSpans.Justify(), st, pe, Spanned.SPAN_PARAGRAPH);
                        ed.setSpan(new ParaSpans.Indent(0, 18), st, pe, Spanned.SPAN_PARAGRAPH);
                    }
                }
            }
            dirty = true;
            editor.requestLayout();
            Toast.makeText(this, "Applied: " + names[w], Toast.LENGTH_SHORT).show();
        }).show();
    }

    private void watermarkDialog() {
        final String[] names = {"DRAFT", "CONFIDENTIAL", "SAMPLE", "DO NOT COPY", "URGENT", "Custom text\u2026", "Remove watermark"};
        new AlertDialog.Builder(this).setTitle("Watermark").setItems(names, (d, w) -> {
            if (w == 6) {
                pg.watermark = null;
                pageChanged("Watermark removed");
            } else if (w == 5) {
                final EditText in = new EditText(this);
                in.setText(pg.watermark == null ? "" : pg.watermark);
                new AlertDialog.Builder(this).setTitle("Watermark text").setView(in)
                        .setPositiveButton("OK", (d2, w2) -> {
                            String t = in.getText().toString().trim();
                            pg.watermark = t.isEmpty() ? null : t;
                            pageChanged(pg.watermark == null ? "Watermark removed" : "Watermark added");
                        }).setNegativeButton("Cancel", null).show();
            } else {
                pg.watermark = names[w];
                pageChanged("Watermark added (saved in the Word file; visible in Print layout and PDF)");
            }
        }).show();
    }

    private static final String[] BG_NAMES = {"No color", "Light yellow", "Light blue", "Light green", "Light pink", "Light gray",
            "Cream", "Lavender", "Light orange", "Dark gray"};
    private static final int[] BG_COLORS = {0, 0xFFF2CC, 0xDDEBF7, 0xE2EFDA, 0xFCE4EC, 0xEDEDED, 0xFFF8E7, 0xE8E0F5, 0xFBE5D6, 0x404040};

    private void pageColorDialog() {
        new AlertDialog.Builder(this).setTitle("Page color").setItems(BG_NAMES, (d, w) -> {
            pg.pageColor = BG_COLORS[w];
            pageChanged(w == 0 ? "Page color removed" : "Page color set");
        }).show();
    }

    private static final String[] BORDER_NAMES = {"None", "Single line", "Double line", "Thick line", "Dashed", "Dotted"};
    private static final String[] BC_NAMES = {"Black", "Blue", "Red", "Green", "Orange", "Purple", "Gray"};
    private static final int[] BC_COLORS = {0x000000, 0x1F3864, 0xC00000, 0x2E7D32, 0xE07B00, 0x6A1B9A, 0x7F7F7F};

    private void pageBordersDialog() {
        new AlertDialog.Builder(this).setTitle("Page borders").setItems(BORDER_NAMES, (d, w) -> {
            if (w == 0) {
                pg.pageBorder = 0;
                pageChanged("Page border removed");
                return;
            }
            new AlertDialog.Builder(this).setTitle("Border color").setItems(BC_NAMES, (d2, c) -> {
                pg.pageBorder = w;
                pg.borderColor = BC_COLORS[c];
                pageChanged("Page border added");
            }).show();
        }).show();
    }

    private void toggleLineNumbers() {
        pg.lineNumbers = !pg.lineNumbers;
        pageChanged(pg.lineNumbers ? "Line numbers on" : "Line numbers off");
    }

    private void toggleHyphenation() {
        pg.hyphenate = !pg.hyphenate;
        pageChanged(pg.hyphenate ? "Hyphenation on" : "Hyphenation off");
    }

    private void paragraphDialog() {
        Editable ed = editor.getText();
        int ps0 = paraStart(selStart());
        int left = 0, first = 0, right = 0, before = 0, after = 0, pct = 100;
        int lim = Math.min(ed.length(), ps0 + 1);
        for (ParaSpans.Indent a : ed.getSpans(ps0, lim, ParaSpans.Indent.class)) {
            left = a.pt;
            first = a.firstPt;
        }
        for (ParaSpans.RightIndent a : ed.getSpans(ps0, lim, ParaSpans.RightIndent.class)) right = a.pt;
        for (ParaSpans.Gap a : ed.getSpans(ps0, lim, ParaSpans.Gap.class)) {
            before = Math.max(0, a.before);
            after = Math.max(0, a.after);
        }
        for (ParaSpans.Spacing a : ed.getSpans(ps0, lim, ParaSpans.Spacing.class)) pct = a.pct;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 20, 40, 0);
        final EditText eL = numField(box, "Left indent (pt)", left), eR = numField(box, "Right indent (pt, saved and in PDF)", right);
        final android.widget.Spinner sp = new android.widget.Spinner(this);
        final String[] spec = {"Special: none", "Special: first line", "Special: hanging"};
        sp.setAdapter(new android.widget.ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, spec));
        sp.setSelection(first > 0 ? 1 : first < 0 ? 2 : 0);
        box.addView(sp);
        final EditText eBy = numField(box, "Special by (pt)", Math.abs(first)), eB = numField(box, "Space before (pt)", before),
                eA = numField(box, "Space after (pt)", after), eP = numField(box, "Line spacing (%, 100 = single)", pct);
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(box);
        new AlertDialog.Builder(this).setTitle("Paragraph").setView(sv).setPositiveButton("OK", (d, w) -> {
            int l = Math.max(0, Math.min(400, parseInt(eL.getText().toString(), 0)));
            int r = Math.max(0, Math.min(400, parseInt(eR.getText().toString(), 0)));
            int by = Math.max(0, Math.min(300, parseInt(eBy.getText().toString(), 0)));
            int f = sp.getSelectedItemPosition() == 1 ? by : sp.getSelectedItemPosition() == 2 ? -Math.min(by, l) : 0;
            int bf = Math.max(0, Math.min(200, parseInt(eB.getText().toString(), 0)));
            int af = Math.max(0, Math.min(200, parseInt(eA.getText().toString(), 0)));
            int pc = Math.max(50, Math.min(400, parseInt(eP.getText().toString(), 100)));
            pushUndo(true);
            Editable e2 = editor.getText();
            for (int st : paragraphStarts()) {
                int pe = Math.min(e2.length(), paraEnd(st) + 1);
                if (pe <= st) continue;
                int lim2 = Math.min(e2.length(), st + 1);
                for (ParaSpans.Indent a : e2.getSpans(st, lim2, ParaSpans.Indent.class)) e2.removeSpan(a);
                for (ParaSpans.RightIndent a : e2.getSpans(st, lim2, ParaSpans.RightIndent.class)) e2.removeSpan(a);
                for (ParaSpans.Gap a : e2.getSpans(st, lim2, ParaSpans.Gap.class)) e2.removeSpan(a);
                for (ParaSpans.Spacing a : e2.getSpans(st, lim2, ParaSpans.Spacing.class)) e2.removeSpan(a);
                if (l > 0 || f != 0) e2.setSpan(new ParaSpans.Indent(l, f), st, pe, Spanned.SPAN_PARAGRAPH);
                if (r > 0) e2.setSpan(new ParaSpans.RightIndent(r), st, pe, Spanned.SPAN_PARAGRAPH);
                if (bf > 0 || af > 0) e2.setSpan(new ParaSpans.Gap(bf, af), st, pe, Spanned.SPAN_PARAGRAPH);
                if (pc != 100) e2.setSpan(new ParaSpans.Spacing(pc), st, pe, Spanned.SPAN_PARAGRAPH);
            }
            dirty = true;
            editor.requestLayout();
            editor.invalidate();
        }).setNegativeButton("Cancel", null).show();
    }

    // ---- arrange: pictures and paragraphs

    private ParaSpans.Img imageHere() {
        Editable ed = editor.getText();
        int ps = paraStart(selStart());
        for (ParaSpans.Img i : ed.getSpans(ps, Math.min(ed.length(), ps + 1), ParaSpans.Img.class)) return i;
        Toast.makeText(this, "Place the cursor on a picture first", Toast.LENGTH_SHORT).show();
        return null;
    }

    private void replaceImage(ParaSpans.Img old, android.graphics.Bitmap nb, int wPt, int hPt) {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        boolean jpg = old.ext.equals("jpg") || old.ext.equals("jpeg");
        nb.compress(jpg ? android.graphics.Bitmap.CompressFormat.JPEG : android.graphics.Bitmap.CompressFormat.PNG, jpg ? 90 : 100, bo);
        nb.recycle();
        pushUndo(true);
        Editable ed = editor.getText();
        int s = ed.getSpanStart(old), e = ed.getSpanEnd(old);
        ed.removeSpan(old);
        ParaSpans.Img ni = new ParaSpans.Img(bo.toByteArray(), jpg ? "jpg" : "png", Math.max(5, wPt), Math.max(5, hPt));
        ni.floatSide = old.floatSide;
        ed.setSpan(ni, s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        dirty = true;
        editor.requestLayout();
        editor.invalidate();
    }

    private android.graphics.Bitmap bitmapOf(ParaSpans.Img im) {
        android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeByteArray(im.data, 0, im.data.length);
        if (b == null) Toast.makeText(this, "Could not read this picture", Toast.LENGTH_SHORT).show();
        return b;
    }

    private void rotateMenu() {
        final ParaSpans.Img im = imageHere();
        if (im == null) return;
        final String[] names = {"Rotate right 90\u00B0", "Rotate left 90\u00B0", "Rotate 180\u00B0", "Flip horizontal", "Flip vertical"};
        new AlertDialog.Builder(this).setTitle("Rotate").setItems(names, (d, w) -> {
            android.graphics.Bitmap b = bitmapOf(im);
            if (b == null) return;
            android.graphics.Matrix m = new android.graphics.Matrix();
            boolean swap = false;
            switch (w) {
                case 0: m.postRotate(90); swap = true; break;
                case 1: m.postRotate(-90); swap = true; break;
                case 2: m.postRotate(180); break;
                case 3: m.postScale(-1, 1); break;
                default: m.postScale(1, -1);
            }
            android.graphics.Bitmap nb = android.graphics.Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
            b.recycle();
            replaceImage(im, nb, swap ? im.hPt : im.wPt, swap ? im.wPt : im.hPt);
        }).show();
    }

    private void cropDialog() {
        final ParaSpans.Img im = imageHere();
        if (im == null) return;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 20, 40, 0);
        final EditText l = numField(box, "Crop left (%)", 0), t = numField(box, "Crop top (%)", 0), r = numField(box, "Crop right (%)", 0), b2 = numField(box, "Crop bottom (%)", 0);
        new AlertDialog.Builder(this).setTitle("Crop picture").setView(box).setPositiveButton("Crop", (d, w) -> {
            int pl = Math.max(0, Math.min(90, parseInt(l.getText().toString(), 0))), pt = Math.max(0, Math.min(90, parseInt(t.getText().toString(), 0)));
            int pr = Math.max(0, Math.min(90, parseInt(r.getText().toString(), 0))), pb = Math.max(0, Math.min(90, parseInt(b2.getText().toString(), 0)));
            if (pl + pr >= 95 || pt + pb >= 95) {
                Toast.makeText(this, "Too much cropped", Toast.LENGTH_SHORT).show();
                return;
            }
            android.graphics.Bitmap b = bitmapOf(im);
            if (b == null) return;
            int x = b.getWidth() * pl / 100, y = b.getHeight() * pt / 100;
            int cw = b.getWidth() - x - b.getWidth() * pr / 100, ch = b.getHeight() - y - b.getHeight() * pb / 100;
            android.graphics.Bitmap nb = android.graphics.Bitmap.createBitmap(b, x, y, Math.max(1, cw), Math.max(1, ch));
            replaceImage(im, nb, Math.round(im.wPt * (100 - pl - pr) / 100f), Math.round(im.hPt * (100 - pt - pb) / 100f));
        }).setNegativeButton("Cancel", null).show();
    }

    /** Joins this picture and the next one into one picture (side by side or stacked). */
    private void groupPictures() {
        final ParaSpans.Img a = imageHere();
        if (a == null) return;
        final Editable ed = editor.getText();
        int ps = paraStart(selStart()), pe = paraEnd(ps);
        if (pe >= ed.length()) {
            Toast.makeText(this, "Put another picture in the next paragraph", Toast.LENGTH_SHORT).show();
            return;
        }
        final ParaSpans.Img[] nx = ed.getSpans(pe + 1, Math.min(ed.length(), pe + 2), ParaSpans.Img.class);
        if (nx.length == 0) {
            Toast.makeText(this, "The next paragraph must also be a picture", Toast.LENGTH_SHORT).show();
            return;
        }
        final String[] names = {"Side by side", "Stacked"};
        new AlertDialog.Builder(this).setTitle("Group pictures").setItems(names, (d, w) -> {
            android.graphics.Bitmap b1 = bitmapOf(a), b2 = bitmapOf(nx[0]);
            if (b1 == null || b2 == null) return;
            boolean side = w == 0;
            float s2 = side ? b1.getHeight() / (float) b2.getHeight() : b1.getWidth() / (float) b2.getWidth();
            int w2 = Math.max(1, Math.round(b2.getWidth() * s2)), h2 = Math.max(1, Math.round(b2.getHeight() * s2));
            int W = side ? b1.getWidth() + w2 : b1.getWidth(), H = side ? b1.getHeight() : b1.getHeight() + h2;
            android.graphics.Bitmap out = android.graphics.Bitmap.createBitmap(W, H, android.graphics.Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            c.drawColor(0xFFFFFFFF);
            c.drawBitmap(b1, 0, 0, null);
            c.drawBitmap(android.graphics.Bitmap.createScaledBitmap(b2, w2, h2, true), side ? b1.getWidth() : 0, side ? 0 : b1.getHeight(), null);
            b1.recycle();
            b2.recycle();
            int wPt = side ? a.wPt + Math.round(nx[0].wPt * (a.hPt / (float) nx[0].hPt)) : a.wPt;
            int hPt = side ? a.hPt : a.hPt + Math.round(nx[0].hPt * (a.wPt / (float) nx[0].wPt));
            if (wPt > 450) {
                hPt = Math.round(hPt * 450f / wPt);
                wPt = 450;
            }
            int npe = paraEnd(pe + 1);
            ed.delete(pe, Math.min(ed.length(), npe));
            replaceImage(a, out, wPt, hPt);
        }).show();
    }

    private void wrapMenu() {
        final ParaSpans.Img im = imageHere();
        if (im == null) return;
        final String[] names = {"In line with text", "Square, picture on the left", "Square, picture on the right"};
        new AlertDialog.Builder(this).setTitle("Wrap text (floating shows in Print layout, PDF and docx)").setItems(names, (d, w) -> {
            pushUndo(true);
            im.floatSide = w;
            dirty = true;
            Toast.makeText(this, w == 0 ? "Picture is in line again" : "Open Print layout to see the text wrap around it", Toast.LENGTH_LONG).show();
        }).show();
    }

    /** Print layout: the document laid out in pages (columns, margins, right indents, floating pictures, line numbers). */
    private void hideKeyboard() {
        android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (im != null) im.hideSoftInputFromWindow(editor.getWindowToken(), 0);
    }

    /** Red lines under words come from Android's spell checker, which marks most Hindi text; off unless asked for. */
    private void applySpellCheck() {
        boolean on = getSharedPreferences("officelite", MODE_PRIVATE).getBoolean("spell_check", false);
        int type = android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
        if (!on) type |= android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        if (editor.getInputType() != type) editor.setInputType(type);
    }

    private void toggleSpellCheck() {
        android.content.SharedPreferences p = getSharedPreferences("officelite", MODE_PRIVATE);
        boolean on = !p.getBoolean("spell_check", false);
        p.edit().putBoolean("spell_check", on).apply();
        applySpellCheck();
        Toast.makeText(this, on ? "Spell check on (marks appear as you type)" : "Spell check off", Toast.LENGTH_SHORT).show();
    }

    /** Exact page by page view (columns, floating pictures, headers and footers as in the PDF). */
    private void showPrintLayout() {
        showPrintLayout(false, editorPage);
    }

    /** asViewer: a file was just opened, so Back leaves it; otherwise Back returns to the editor. */
    private void showPrintLayout(boolean asViewer, int startPage) {
        final long t0 = System.currentTimeMillis();
        final PageRenderer r;
        final DocModel shown = previewDoc;
        previewDoc = null;
        try {
            r = shown == null ? new PageRenderer(withNotesList(), pg) : new PageRenderer(DocBridge.toSpannable(shown), pg);
        } catch (RuntimeException | OutOfMemoryError ex) {
            com.officelite.app.util.AppLog.e("word", "page layout failed", ex);
            Toast.makeText(this, "Could not lay out the pages: " + ex.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        com.officelite.app.util.AppLog.i("word", r.pageCount() + " pages laid out in " + (System.currentTimeMillis() - t0) + " ms " + com.officelite.app.util.AppLog.mem());
        final PagesView pv = new PagesView(this, r, pg.pageW, pg.pageH, (c, no) -> drawHeaderFooter(c, pg.pageW, pg.pageH, pg.marginLeft, no));
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.addView(pv);
        android.widget.ScrollView vs = new android.widget.ScrollView(this);
        vs.addView(hs);
        final android.app.Dialog dlg = new android.app.Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar);

        float dp = getResources().getDisplayMetrics().density;
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0xFF1A56B0);
        TextView title = new TextView(this);
        title.setText(shown == null ? docName : previewName + " (preview)");
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setTextSize(17);
        title.setTextColor(0xFFFFFFFF);
        title.setPadding((int) (14 * dp), (int) (12 * dp), (int) (8 * dp), (int) (12 * dp));
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button edit = new Button(this);
        edit.setText(shown == null ? "Edit" : "Close");
        final int[] seen = {startPage};
        edit.setOnClickListener(v -> {
            int offset = r.offsetOfPage(seen[0]);
            dlg.dismiss();
            if (shown == null && (seen[0] != startPage || asViewer && seen[0] > 1)) {
                editor.setSelection(Math.min(offset, editor.length()));
                editor.post(() -> scrollEditorTo(offset));
            }
        });
        bar.addView(edit);

        final TextView where = new TextView(this);
        where.setText("1 / " + r.pageCount());
        where.setTextColor(0xFFFFFFFF);
        where.setBackgroundColor(0xB31A56B0);
        where.setPadding((int) (12 * dp), (int) (6 * dp), (int) (12 * dp), (int) (6 * dp));
        pv.pageListener = (current, total) -> {
            seen[0] = current;
            where.setText(current + " / " + total);
        };
        com.officelite.app.util.ZoomFrame body = new com.officelite.app.util.ZoomFrame(this);
        body.setPinch(new com.officelite.app.util.ZoomFrame.Pinch() {
            @Override
            public void moving(float f, float x, float y) {
                pv.preview(f, x, y);
            }

            @Override
            public void done(float f, float x, float y) {
                pv.zoomAt(f, x, y);
            }
        });
        body.addView(vs);
        android.widget.FrameLayout.LayoutParams at = new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.BOTTOM | android.view.Gravity.START);
        at.setMargins((int) (8 * dp), 0, 0, (int) (8 * dp));
        body.addView(where, at);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(bar);
        root.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        dlg.setContentView(root);
        if (asViewer) dlg.setOnCancelListener(x -> finish()); // Back leaves the document
        dlg.show();
        if (startPage > 1) vs.post(() -> vs.scrollTo(0, pv.topOfPage(startPage)));
    }

    private void positionMenu() {
        final String[] names = {"Left", "Centre", "Right"};
        new AlertDialog.Builder(this).setTitle("Position / align (pictures are in line with text)").setItems(names, (d, w) ->
                setAlign(w == 0 ? Layout.Alignment.ALIGN_NORMAL : w == 1 ? Layout.Alignment.ALIGN_CENTER : Layout.Alignment.ALIGN_OPPOSITE)).show();
    }

    /** Moves the paragraph at the cursor (a picture, table row or text) up or down one paragraph. */
    private void moveParagraph(int dir) {
        Editable ed = editor.getText();
        int ps = paraStart(selStart()), pe = paraEnd(ps);
        if (dir < 0 && ps == 0 || dir > 0 && pe >= ed.length()) return;
        pushUndo(true);
        if (dir < 0) {
            int ps2 = paraStart(ps - 1);
            CharSequence moving = new SpannableStringBuilder(ed.subSequence(ps, pe));
            CharSequence other = new SpannableStringBuilder(ed.subSequence(ps2, ps - 1));
            SpannableStringBuilder swap = new SpannableStringBuilder(moving).append('\n').append(other);
            ed.replace(ps2, pe, swap);
            editor.setSelection(ps2);
        } else {
            int pe2 = paraEnd(pe + 1);
            CharSequence moving = new SpannableStringBuilder(ed.subSequence(ps, pe));
            CharSequence other = new SpannableStringBuilder(ed.subSequence(pe + 1, pe2));
            SpannableStringBuilder swap = new SpannableStringBuilder(other).append('\n').append(moving);
            ed.replace(ps, pe2, swap);
            editor.setSelection(ps + other.length() + 1);
        }
        dirty = true;
        editor.invalidate();
    }

    private void selectionPane() {
        final Editable ed = editor.getText();
        final List<int[]> pos = new ArrayList<>();
        List<String> names = new ArrayList<>();
        int pic = 0, tbl = 0, box = 0, cm = 0;
        int seenTable = -1;
        int p = 0;
        while (p <= ed.length()) {
            int pe = paraEnd(p);
            ParaSpans.Img[] imgs = ed.getSpans(p, Math.min(ed.length(), p + 1), ParaSpans.Img.class);
            if (imgs.length > 0) {
                names.add("Picture " + (++pic) + "  (" + imgs[0].wPt + " \u00D7 " + imgs[0].hPt + " pt)");
                pos.add(new int[]{p, pe});
            }
            int id = rowIdAt(p);
            if (id > 0 && id != seenTable) {
                seenTable = id;
                names.add("Table " + (++tbl) + "  (" + tableRows(p, id) + " rows)");
                pos.add(new int[]{p, paraEnd(p)});
            } else if (id <= 0) {
                seenTable = -1;
            }
            if (pe > p && ed.getSpans(p, Math.min(ed.length(), p + 1), ParaSpans.Box.class).length > 0 && id <= 0 && imgs.length == 0) {
                names.add("Box / shaded text " + (++box));
                pos.add(new int[]{p, pe});
            }
            if (pe >= ed.length()) break;
            p = pe + 1;
        }
        for (ParaSpans.Note n : ed.getSpans(0, ed.length(), ParaSpans.Note.class)) {
            names.add("Comment " + (++cm) + ": " + n.text);
            pos.add(new int[]{ed.getSpanStart(n), ed.getSpanEnd(n)});
        }
        if (names.isEmpty()) {
            Toast.makeText(this, "No pictures, tables, boxes or comments in this document", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Selection pane").setItems(names.toArray(new String[0]), (d, w) -> {
            editor.requestFocus();
            editor.setSelection(Math.min(ed.length(), pos.get(w)[0]), Math.min(ed.length(), Math.max(pos.get(w)[0], pos.get(w)[1])));
        }).show();
    }

    // ------------------------------------------------------------- review tab

    public static final String EXTRA_NAME = "new_name";
    private String newDocName;
    private DocModel previewDoc;
    private String previewName = "";
    private boolean combineNext;

    private static final class NeedPassword extends IOException {
    }

    private interface PasswordUse {
        void use(String password);
    }

    private final ActivityResultLauncher<String[]> otherVersionLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onOtherVersion);

    private Review.Host reviewHost() {
        return new Review.Host() {
            @Override
            public RichEditText editor() {
                return editor;
            }

            @Override
            public DocModel page() {
                return pg;
            }

            @Override
            public boolean isLoading() {
                return loading;
            }

            @Override
            public void checkpoint() {
                pushUndo(true);
            }

            @Override
            public void changed() {
                dirty = true;
                editor.invalidate();
                refreshTables();
                updateStatus();
            }

            @Override
            public void newComment() {
                WordActivity.this.newComment();
            }

            @Override
            public void showComments() {
                WordActivity.this.showComments();
            }

            @Override
            public int pageCount() {
                try {
                    return pagesNow().pageCount();
                } catch (RuntimeException | OutOfMemoryError ex) {
                    return 1;
                }
            }
        };
    }

    private static void copyReview(DocModel from, DocModel to) {
        to.lang = from.lang;
        to.trackRevisions = from.trackRevisions;
        to.protectEdit = from.protectEdit;
        to.protectHash = from.protectHash;
        to.protectSalt = from.protectSalt;
        to.protectSpin = from.protectSpin;
        to.protectSid = from.protectSid;
    }

    private void askPassword(String name, boolean wrong, final PasswordUse ok, final Runnable cancel) {
        final EditText et = review.password("Password");
        new AlertDialog.Builder(this).setTitle(wrong ? "Wrong password, try again" : "This file is protected")
                .setMessage(name).setView(review.column(et))
                .setPositiveButton("Open", (d, w) -> ok.use(et.getText().toString()))
                .setNegativeButton("Cancel", (d, w) -> cancel.run())
                .setCancelable(false).show();
    }

    private void protectDocument() {
        final EditText a = review.password("New password"), b = review.password("Repeat password");
        AlertDialog.Builder dlg = new AlertDialog.Builder(this)
                .setTitle(docPassword == null ? "Encrypt with password" : "Change password")
                .setMessage("Anyone opening the file will need this password. It cannot be recovered if forgotten.")
                .setView(review.column(a, b))
                .setPositiveButton("Set", (d, w) -> {
                    String p = a.getText().toString();
                    if (p.isEmpty() || !p.equals(b.getText().toString())) {
                        Toast.makeText(this, p.isEmpty() ? "The password is empty; nothing was changed"
                                : "The two passwords are different; nothing was changed", Toast.LENGTH_LONG).show();
                        return;
                    }
                    docPassword = p;
                    dirty = true;
                    new AlertDialog.Builder(this).setMessage("The password takes effect when the document is saved.")
                            .setPositiveButton("Save now", (x, y) -> save()).setNegativeButton("Later", null).show();
                }).setNegativeButton("Cancel", null);
        if (docPassword != null) {
            dlg.setNeutralButton("Remove password", (d, w) -> {
                docPassword = null;
                dirty = true;
                Toast.makeText(this, "Password removed (save the document to keep this)", Toast.LENGTH_LONG).show();
            });
        }
        dlg.show();
    }

    private void showMarkup() {
        final String[] names = {"All markup (in the editor)", "Without markup: how it looks if all changes are accepted",
                "Original: how it looks if all changes are rejected", ParaSpans.showComments ? "Hide comment highlight" : "Show comment highlight"};
        new AlertDialog.Builder(this).setTitle("Show markup").setItems(names, (d, w) -> {
            if (w == 1 || w == 2) {
                previewDoc = Revisions.resolve(currentDoc(), w == 1);
                previewName = w == 1 ? "Final" : "Original";
                hideKeyboard();
                showPrintLayout(false, 1);
            } else if (w == 3) {
                ParaSpans.showComments = !ParaSpans.showComments;
                redrawText();
            }
        }).show();
    }

    /** Makes the editor draw its character marks again. */
    private void redrawText() {
        Editable ed = editor.getText();
        for (ParaSpans.Note n : ed.getSpans(0, ed.length(), ParaSpans.Note.class)) {
            int s = ed.getSpanStart(n), e = ed.getSpanEnd(n), f = ed.getSpanFlags(n);
            ed.setSpan(n, s, e, f);
        }
        editor.invalidate();
    }

    private void pickOtherVersion(boolean combine) {
        combineNext = combine;
        Toast.makeText(this, combine ? "Choose the other reviewer's copy" : "Choose the revised version of this document",
                Toast.LENGTH_LONG).show();
        otherVersionLauncher.launch(new String[]{"*/*"});
    }

    private void onOtherVersion(@Nullable Uri uri) {
        if (uri != null) compareWith(uri, null);
    }

    private void compareWith(final Uri uri, final String password) {
        final String name = FileUtil.displayName(this, uri);
        final boolean combine = combineNext;
        final DocModel mine = currentDoc();
        final com.officelite.app.util.LoadDialog wait = new com.officelite.app.util.LoadDialog(this, combine ? "Combining" : "Comparing", name);
        wait.show();
        new Thread(() -> {
            DocModel result = null;
            String err = null;
            int ask = 0;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("Cannot open file");
                wait.update(10, "Reading the file");
                byte[] raw = readAll(in);
                if (OfficeCrypto.isEncrypted(raw)) {
                    if (password == null) throw new NeedPassword();
                    raw = OfficeCrypto.decrypt(raw, password);
                }
                WordFormats.Loaded ld = WordFormats.read(new java.io.ByteArrayInputStream(raw), name);
                if (ld.type == WordFormats.Type.PDF) throw new IOException("A PDF cannot be compared");
                wait.update(50, "Finding the differences");
                result = Revisions.compare(mine, ld.doc, FileUtil.baseName(name), combine);
                // the text comes from both, the page setup stays as it is here
                result.copyPageFrom(mine);
            } catch (NeedPassword ex) {
                ask = 1;
            } catch (OfficeCrypto.WrongPassword ex) {
                ask = 2;
            } catch (OutOfMemoryError ex) {
                err = "The documents are too big for this phone's memory.";
            } catch (Exception ex) {
                err = friendly(ex);
            }
            final DocModel fr = result;
            final String fe = err;
            final int fa = ask;
            runOnUiThread(() -> {
                wait.dismiss();
                if (fa != 0) {
                    askPassword(name, fa == 2, pw -> compareWith(uri, pw), () -> {
                    });
                } else if (fe != null) {
                    Toast.makeText(this, fe, Toast.LENGTH_LONG).show();
                } else if (!Revisions.any(fr)) {
                    Toast.makeText(this, "The two documents have the same text", Toast.LENGTH_LONG).show();
                } else {
                    newDocName = combine ? "Combined" : "Compared";
                    openAsNewDocument(fr, 0);
                }
            });
        }).start();
    }

    // ------------------------------------------------- bookmarks / comments

    private String cleanBookmarkName(String s) {
        StringBuilder b = new StringBuilder();
        for (char ch : s.trim().toCharArray()) b.append(Character.isLetterOrDigit(ch) ? ch : '_');
        String r = b.toString();
        if (r.isEmpty()) return null;
        if (!Character.isLetter(r.charAt(0))) r = "b" + r;
        return r.length() > 40 ? r.substring(0, 40) : r;
    }

    private ParaSpans.Mark[] allMarks() {
        Editable ed = editor.getText();
        ParaSpans.Mark[] ms = ed.getSpans(0, ed.length(), ParaSpans.Mark.class);
        java.util.Arrays.sort(ms, (a, b) -> ed.getSpanStart(a) - ed.getSpanStart(b));
        return ms;
    }

    private void bookmarkMenu() {
        final String[] names = {"Add bookmark here", "Go to bookmark", "Delete bookmark"};
        new AlertDialog.Builder(this).setTitle("Bookmark").setItems(names, (d, w) -> {
            if (w == 0) addBookmark();
            else pickBookmark(w == 1 ? "Go to bookmark" : "Delete bookmark", m -> {
                if (w == 1) {
                    editor.requestFocus();
                    editor.setSelection(Math.min(editor.length(), editor.getText().getSpanStart(m)));
                } else {
                    pushUndo(true);
                    editor.getText().removeSpan(m);
                    dirty = true;
                }
            });
        }).show();
    }

    private interface MarkPick {
        void picked(ParaSpans.Mark m);
    }

    private void pickBookmark(String title, final MarkPick cb) {
        final ParaSpans.Mark[] ms = allMarks();
        if (ms.length == 0) {
            Toast.makeText(this, "No bookmarks yet", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] n = new String[ms.length];
        for (int i = 0; i < ms.length; i++) n[i] = ms[i].name;
        new AlertDialog.Builder(this).setTitle(title).setItems(n, (d, w) -> cb.picked(ms[w])).show();
    }

    private void addBookmark() {
        final int[] r = selStart() != selEnd() ? new int[]{selStart(), selEnd()} : new int[]{paraStart(selStart()), paraEnd(selStart())};
        if (r[1] <= r[0]) {
            Toast.makeText(this, "Select some text or put the cursor in a line with text", Toast.LENGTH_SHORT).show();
            return;
        }
        final EditText et = new EditText(this);
        et.setHint("Bookmark name (letters, digits, _)");
        new AlertDialog.Builder(this).setTitle("Add bookmark").setView(et)
                .setPositiveButton("OK", (d, w) -> {
                    String nm = cleanBookmarkName(et.getText().toString());
                    if (nm == null) return;
                    pushUndo(true);
                    Editable ed = editor.getText();
                    for (ParaSpans.Mark m : allMarks()) if (m.name.equals(nm)) ed.removeSpan(m);
                    ed.setSpan(new ParaSpans.Mark(nm), r[0], Math.min(r[1], ed.length()), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    dirty = true;
                    Toast.makeText(this, "Bookmark \"" + nm + "\" added", Toast.LENGTH_SHORT).show();
                }).setNegativeButton("Cancel", null).show();
    }

    private void crossReference() {
        pickBookmark("Cross-reference to", m -> {
            Editable ed = editor.getText();
            int s = ed.getSpanStart(m), e = ed.getSpanEnd(m);
            String label = ed.subSequence(s, Math.min(e, s + 40)).toString().replace('\n', ' ').trim();
            if (label.isEmpty()) label = m.name;
            pushUndo(true);
            int at = selStart();
            ed.replace(at, selEnd(), label);
            ed.setSpan(new ParaSpans.Link("#" + m.name), at, at + label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            dirty = true;
            editor.invalidate();
            Toast.makeText(this, "Cross-reference inserted (Open link jumps to it)", Toast.LENGTH_SHORT).show();
        });
    }

    private void newComment() {
        final int[] r = selStart() != selEnd() ? new int[]{selStart(), selEnd()} : formatRange();
        if (r[1] <= r[0]) {
            Toast.makeText(this, "Select the text to comment on", Toast.LENGTH_SHORT).show();
            return;
        }
        final EditText et = new EditText(this);
        et.setHint("Comment");
        et.setMinLines(2);
        new AlertDialog.Builder(this).setTitle("New comment").setView(et)
                .setPositiveButton("Add", (d, w) -> {
                    String t = et.getText().toString().trim();
                    if (t.isEmpty()) return;
                    pushUndo(true);
                    Editable ed = editor.getText();
                    for (ParaSpans.Note n : ed.getSpans(r[0], r[1], ParaSpans.Note.class)) ed.removeSpan(n);
                    ed.setSpan(new ParaSpans.Note(t), r[0], Math.min(r[1], ed.length()), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    dirty = true;
                    editor.invalidate();
                }).setNegativeButton("Cancel", null).show();
    }

    private void showComments() {
        final Editable ed = editor.getText();
        final ParaSpans.Note[] ns = ed.getSpans(0, ed.length(), ParaSpans.Note.class);
        if (ns.length == 0) {
            Toast.makeText(this, "No comments in this document", Toast.LENGTH_SHORT).show();
            return;
        }
        java.util.Arrays.sort(ns, (a, b) -> ed.getSpanStart(a) - ed.getSpanStart(b));
        String[] items = new String[ns.length];
        for (int i = 0; i < ns.length; i++) {
            int s = ed.getSpanStart(ns[i]), e = Math.min(ed.getSpanEnd(ns[i]), s + 30);
            items[i] = "\u201C" + ed.subSequence(s, e).toString().replace('\n', ' ') + "\u201D  " + ns[i].text;
        }
        new AlertDialog.Builder(this).setTitle("Comments").setItems(items, (d, w) -> {
            final ParaSpans.Note n = ns[w];
            editor.requestFocus();
            editor.setSelection(Math.min(ed.length(), ed.getSpanStart(n)), Math.min(ed.length(), ed.getSpanEnd(n)));
            new AlertDialog.Builder(this).setTitle("Comment").setMessage(n.text)
                    .setPositiveButton("Delete", (d2, w2) -> {
                        pushUndo(true);
                        ed.removeSpan(n);
                        dirty = true;
                        editor.invalidate();
                    }).setNegativeButton("Close", null).show();
        }).show();
    }

    // ------------------------------------------- charts, SmartArt, WordArt

    private void insertGenerated(byte[] png, int wPx, int hPx, int maxPt) {
        int wPt = Math.min(maxPt, Math.max(40, Math.round(wPx * 0.45f)));
        int hPt = Math.max(10, Math.round(wPt * hPx / (float) wPx));
        insertImage(png, "png", wPt, hPt);
    }

    /** The table at the cursor (one String[] per row, cells split at tabs) or the selected lines (label, value). */
    private List<String[]> dataGrid() {
        List<String[]> rows = new ArrayList<>();
        Editable ed = editor.getText();
        ParaSpans.Row row = rowAtCursor();
        String all;
        if (row != null) {
            int start = tableStart(paraStart(selStart()), row.id);
            int n = tableRows(start, row.id);
            StringBuilder sb = new StringBuilder();
            int ps = start;
            for (int i = 0; i < n; i++) {
                int pe = paraEnd(ps);
                sb.append(ed.subSequence(ps, pe)).append('\n');
                ps = pe + 1;
            }
            all = sb.toString();
        } else if (selStart() != selEnd()) {
            all = ed.subSequence(selStart(), selEnd()).toString();
        } else {
            return rows;
        }
        java.util.regex.Pattern tail = java.util.regex.Pattern.compile("^(.*\\S)\\s+(-?[\\d.,]+)\\s*%?$");
        for (String line : all.split("\n")) {
            if (line.replace("\t", "").trim().isEmpty()) continue;
            String[] c = line.split("\t", -1);
            if (c.length < 2) {
                java.util.regex.Matcher m = tail.matcher(line.trim());
                c = m.matches() ? new String[]{m.group(1), m.group(2)} : new String[]{line.trim(), ""};
            }
            for (int i = 0; i < c.length; i++) c[i] = c[i].trim();
            rows.add(c);
        }
        return rows;
    }

    private static double parseNum(String s) {
        try {
            return Double.parseDouble(s.replace(",", "").replace("%", "").trim());
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    private void chartDialog() {
        final List<String[]> grid = dataGrid();
        if (grid.isEmpty()) {
            Toast.makeText(this, "Put the cursor inside a table (first column = names, other columns = numbers), or select lines like \"Feeder 1 120\"", Toast.LENGTH_LONG).show();
            return;
        }
        int maxCols = 0;
        for (String[] r : grid) maxCols = Math.max(maxCols, r.length);
        if (maxCols < 2) {
            Toast.makeText(this, "The chart needs at least two columns (name and number)", Toast.LENGTH_LONG).show();
            return;
        }
        // which numeric column to plot
        final List<Integer> numeric = new ArrayList<>();
        for (int c = 1; c < maxCols; c++) {
            int count = 0;
            for (int r = 0; r < grid.size(); r++) if (c < grid.get(r).length && !Double.isNaN(parseNum(grid.get(r)[c]))) count++;
            if (count > 0) numeric.add(c);
        }
        if (numeric.isEmpty()) {
            Toast.makeText(this, "No numbers found in the columns after the first one", Toast.LENGTH_LONG).show();
            return;
        }
        if (numeric.size() == 1) {
            chartKindDialog(grid, numeric.get(0));
            return;
        }
        String[] names = new String[numeric.size()];
        for (int i = 0; i < names.length; i++) {
            int c = numeric.get(i);
            String head = c < grid.get(0).length ? grid.get(0)[c] : "";
            names[i] = "Column " + (c + 1) + (head.isEmpty() || !Double.isNaN(parseNum(head)) ? "" : ": " + head);
        }
        new AlertDialog.Builder(this).setTitle("Which column to plot?").setItems(names, (d, w) -> chartKindDialog(grid, numeric.get(w))).show();
    }

    private void chartKindDialog(final List<String[]> grid, final int col) {
        final String[] kinds = {"Column chart", "Bar chart", "Line chart", "Pie chart"};
        new AlertDialog.Builder(this).setTitle("Chart type").setItems(kinds, (d, w) -> {
            List<String> labels = new ArrayList<>();
            List<Double> vals = new ArrayList<>();
            String title = null;
            for (int i = 0; i < grid.size(); i++) {
                String[] r = grid.get(i);
                double v = col < r.length ? parseNum(r[col]) : Double.NaN;
                if (Double.isNaN(v)) {
                    if (i == 0 && col < r.length && !r[col].isEmpty()) title = r[col];
                    continue;
                }
                labels.add(r[0].isEmpty() ? String.valueOf(labels.size() + 1) : r[0]);
                vals.add(v);
            }
            if (vals.size() > 40) {
                labels = labels.subList(0, 40);
                vals = vals.subList(0, 40);
            }
            double[] arr = new double[vals.size()];
            for (int i = 0; i < arr.length; i++) arr[i] = vals.get(i);
            try {
                byte[] png = GenArt.chart(w, title, labels, arr);
                cursorBelowTable();
                insertGenerated(png, 900, 560, 450);
            } catch (RuntimeException | OutOfMemoryError ex) {
                Toast.makeText(this, "Could not draw the chart: " + ex.getMessage(), Toast.LENGTH_LONG).show();
            }
        }).show();
    }

    private void smartArtDialog() {
        final String[] kinds = {"Process (boxes with arrows)", "Vertical list", "Cycle", "Hierarchy (first line on top)"};
        new AlertDialog.Builder(this).setTitle("SmartArt").setItems(kinds, (d, w) -> {
            final EditText et = new EditText(this);
            et.setMinLines(4);
            et.setGravity(android.view.Gravity.TOP);
            et.setHint("One item per line (max 10)");
            if (selStart() != selEnd()) et.setText(editor.getText().subSequence(selStart(), selEnd()).toString());
            new AlertDialog.Builder(this).setTitle(kinds[w]).setView(et).setPositiveButton("Insert", (d2, w2) -> {
                List<String> items = new ArrayList<>();
                for (String l : et.getText().toString().split("\n")) if (!l.trim().isEmpty()) items.add(l.trim());
                if (items.isEmpty()) return;
                int[] sz = new int[2];
                byte[] png = GenArt.smartArt(w, items, sz);
                cursorBelowTable();
                insertGenerated(png, sz[0], sz[1], 420);
            }).setNegativeButton("Cancel", null).show();
        }).show();
    }

    private void wordArtDialog() {
        final EditText et = new EditText(this);
        et.setHint("WordArt text");
        if (selStart() != selEnd()) et.setText(editor.getText().subSequence(selStart(), selEnd()).toString().replace('\n', ' '));
        final String[] styles = {"Gradient", "Outline", "Shadow", "Plain bold"};
        final android.widget.Spinner sp = new android.widget.Spinner(this);
        sp.setAdapter(new android.widget.ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, styles));
        final android.widget.Spinner cs = new android.widget.Spinner(this);
        cs.setAdapter(new android.widget.ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, COLOR_NAMES));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 20, 40, 0);
        box.addView(et);
        box.addView(sp);
        box.addView(cs);
        new AlertDialog.Builder(this).setTitle("WordArt (inserted as a picture)").setView(box).setPositiveButton("Insert", (d, w) -> {
            String t = et.getText().toString().trim();
            if (t.isEmpty()) return;
            int col = COLORS[cs.getSelectedItemPosition()] == 0 ? 0x4472C4 : COLORS[cs.getSelectedItemPosition()];
            int[] sz = new int[2];
            byte[] png = GenArt.wordArt(t, sp.getSelectedItemPosition(), col, sz);
            cursorBelowTable();
            insertGenerated(png, sz[0], sz[1], 450);
        }).setNegativeButton("Cancel", null).show();
    }

    // ------------------------------------------------ draw table / auto-fit

    private final class DrawTableView extends View {
        RectF box;
        final List<Float> hl = new ArrayList<>(), vl = new ArrayList<>();
        /** 0 = draw the outer rectangle, 1 = add row lines, 2 = add column lines. */
        int mode;
        float dx, dy;
        Runnable onChange;
        final android.graphics.Paint pa = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

        DrawTableView(android.content.Context c) {
            super(c);
            pa.setStrokeWidth(4);
        }

        int rows() {
            return hl.size() + 1;
        }

        int cols() {
            return vl.size() + 1;
        }

        @Override
        protected void onDraw(Canvas c) {
            c.drawColor(0xFFF8F9FA);
            pa.setStyle(android.graphics.Paint.Style.STROKE);
            pa.setColor(0xFF1A56B0);
            if (box == null) {
                pa.setStyle(android.graphics.Paint.Style.FILL);
                pa.setTextSize(30);
                pa.setColor(0xFF9AA0A6);
                c.drawText("Drag your finger here to draw the table", 20, getHeight() / 2f, pa);
                return;
            }
            c.drawRect(box, pa);
            pa.setColor(0xFFC62828);
            for (float y : hl) c.drawLine(box.left, y, box.right, y, pa);
            pa.setColor(0xFF2E7D32);
            for (float x : vl) c.drawLine(x, box.top, x, box.bottom, pa);
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent e) {
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            float x = e.getX(), y = e.getY();
            switch (e.getAction()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    dx = x;
                    dy = y;
                    return true;
                case android.view.MotionEvent.ACTION_MOVE:
                    if (mode == 0) {
                        box = new RectF(Math.min(dx, x), Math.min(dy, y), Math.max(dx, x), Math.max(dy, y));
                        invalidate();
                    }
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                    if (mode == 0) {
                        if (box != null && (box.width() < 60 || box.height() < 60)) box = null;
                        if (box != null) {
                            hl.clear();
                            vl.clear();
                            mode = 1;
                        }
                    } else if (box != null && box.contains(x, y)) {
                        if (mode == 1) addLine(hl, y, box.top, box.bottom);
                        else addLine(vl, x, box.left, box.right);
                    }
                    invalidate();
                    if (onChange != null) onChange.run();
                    return true;
                default:
                    return true;
            }
        }

        void addLine(List<Float> l, float v, float lo, float hi) {
            if (v - lo < 20 || hi - v < 20) return;
            for (float o : l) if (Math.abs(o - v) < 24) return;
            if (l.size() < (l == hl ? 59 : 7)) l.add(v);
        }
    }

    private void drawTable() {
        final DrawTableView v = new DrawTableView(this);
        float d = getResources().getDisplayMetrics().density;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Math.round(12 * d), Math.round(8 * d), Math.round(12 * d), 0);
        final TextView help = new TextView(this);
        help.setTextSize(13);
        root.addView(help);
        root.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.round(300 * d)));
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        final Button b0 = new Button(this), b1 = new Button(this), b2 = new Button(this), b3 = new Button(this);
        b0.setText("1 Box");
        b1.setText("2 Rows");
        b2.setText("3 Columns");
        b3.setText("Undo");
        for (Button bt : new Button[]{b0, b1, b2, b3}) {
            bt.setAllCaps(false);
            bt.setTextSize(12);
            bar.addView(bt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        root.addView(bar);
        final Runnable refresh = () -> {
            String[] hint = {"Step 1: drag a rectangle for the whole table.",
                    "Step 2: tap inside the box where each ROW line should go (red lines).",
                    "Step 3: tap inside the box where each COLUMN line should go (green lines)."};
            help.setText(hint[v.mode] + "\nTable: " + v.rows() + " rows \u00D7 " + v.cols() + " columns. Press Create when it looks right.");
            b0.setAlpha(v.mode == 0 ? 1f : 0.55f);
            b1.setAlpha(v.mode == 1 ? 1f : 0.55f);
            b2.setAlpha(v.mode == 2 ? 1f : 0.55f);
        };
        v.onChange = refresh;
        b0.setOnClickListener(x -> {
            v.mode = 0;
            v.box = null;
            v.hl.clear();
            v.vl.clear();
            v.invalidate();
            refresh.run();
        });
        b1.setOnClickListener(x -> {
            v.mode = 1;
            refresh.run();
        });
        b2.setOnClickListener(x -> {
            v.mode = 2;
            refresh.run();
        });
        b3.setOnClickListener(x -> {
            List<Float> l = v.mode == 2 ? v.vl : v.hl;
            if (!l.isEmpty()) l.remove(l.size() - 1);
            v.invalidate();
            refresh.run();
        });
        refresh.run();
        new AlertDialog.Builder(this).setTitle("Draw table").setView(root)
                .setPositiveButton("Create", (dd, w) -> {
                    if (v.box == null) {
                        Toast.makeText(this, "Draw the table rectangle first", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    int r = v.rows(), c = v.cols();
                    String[][] cells = new String[r][c];
                    for (String[] row : cells) java.util.Arrays.fill(row, "");
                    cursorBelowTable();
                    insertTable(cells);
                }).setNegativeButton("Cancel", null).show();
    }

    private void autoFit() {
        tableOp((start, rows, id, widths, cr, cc) -> {
            Editable ed = editor.getText();
            int[] w = new int[widths.length];
            int ps = start;
            for (int i = 0; i < rows; i++) {
                int pe = paraEnd(ps);
                String[] cells = ed.subSequence(ps, pe).toString().split("\t", -1);
                for (int c = 0; c < w.length && c < cells.length; c++) w[c] = Math.max(w[c], cells[c].length());
                ps = pe + 1;
            }
            int total = 0;
            for (int c = 0; c < w.length; c++) {
                w[c] = Math.max(40, Math.min(220, Math.round(w[c] * 6.2f) + 18));
                total += w[c];
            }
            if (total > 450) for (int c = 0; c < w.length; c++) w[c] = Math.max(30, w[c] * 450 / total);
            retable(start, rows, id, w);
        });
    }

    // ------------------------------------------------------- all icons grid

    private void iconGrid() {
        final String[] names = {"Arrows", "Math", "Technical", "Shapes", "Symbols", "Dingbats", "Currency", "Letter-like", "Pictographs", "Faces", "Transport", "More emoji"};
        final int[][] ranges = {{0x2190, 0x21FF}, {0x2200, 0x22FF}, {0x2300, 0x23FF}, {0x25A0, 0x25FF}, {0x2600, 0x26FF}, {0x2700, 0x27BF},
                {0x20A0, 0x20CF}, {0x2100, 0x214F}, {0x1F300, 0x1F5FF}, {0x1F600, 0x1F64F}, {0x1F680, 0x1F6FF}, {0x1F900, 0x1F9FF}};
        new AlertDialog.Builder(this).setTitle("Icons").setItems(names, (d, w) -> {
            final List<String> found = new ArrayList<>();
            android.graphics.Paint pt = new android.graphics.Paint();
            for (int cp = ranges[w][0]; cp <= ranges[w][1]; cp++) {
                String s = new String(Character.toChars(cp));
                if (Character.isDefined(cp) && pt.hasGlyph(s)) found.add(s);
            }
            if (found.isEmpty()) {
                Toast.makeText(this, "This phone has no font for that group", Toast.LENGTH_SHORT).show();
                return;
            }
            final android.widget.GridView gv = new android.widget.GridView(this);
            gv.setNumColumns(6);
            gv.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.round(getResources().getDisplayMetrics().heightPixels * 0.6f)));
            final AlertDialog[] dlg = new AlertDialog[1];
            gv.setAdapter(new android.widget.BaseAdapter() {
                public int getCount() {
                    return found.size();
                }

                public Object getItem(int i) {
                    return found.get(i);
                }

                public long getItemId(int i) {
                    return i;
                }

                public View getView(int i, View cv, ViewGroup parent) {
                    TextView t = cv instanceof TextView ? (TextView) cv : new TextView(WordActivity.this);
                    t.setText(found.get(i));
                    t.setTextSize(26);
                    t.setGravity(android.view.Gravity.CENTER);
                    t.setPadding(0, 14, 0, 14);
                    return t;
                }
            });
            gv.setOnItemClickListener((p, v2, i, id) -> {
                insertText(found.get(i));
                if (dlg[0] != null) dlg[0].dismiss();
            });
            dlg[0] = new AlertDialog.Builder(this).setTitle(names[w] + " (" + found.size() + ")").setView(gv).setNegativeButton("Close", null).show();
        }).show();
    }

    // ------------------------------------------- header / footer in editor

    private void updateHfBars() {
        TextView h = findViewById(R.id.hdrBar), f = findViewById(R.id.ftrBar);
        if (h == null || f == null) return;
        String ht = docHeader == null ? "" : docHeader.replace('\n', ' ');
        String ft = docFooter == null ? "" : docFooter.replace('\n', ' ');
        String num = "  \u2022 page number";
        if (docPageNum == 3) ht = ht + num;
        else if (docPageNum >= 1) ft = ft + num;
        h.setText("Header: " + ht);
        f.setText("Footer: " + ft);
        h.setVisibility(ht.trim().isEmpty() ? View.GONE : View.VISIBLE);
        f.setVisibility(ft.trim().isEmpty() ? View.GONE : View.VISIBLE);
        h.setOnClickListener(v -> headerFooterDialog());
        f.setOnClickListener(v -> headerFooterDialog());
    }

    // header / footer / page number
    private void headerFooterDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 20, 40, 0);
        final EditText hd = new EditText(this), ft = new EditText(this);
        hd.setHint("Header text");
        ft.setHint("Footer text");
        hd.setText(docHeader == null ? "" : docHeader);
        ft.setText(docFooter == null ? "" : docFooter);
        final android.widget.Spinner sp = new android.widget.Spinner(this);
        final String[] pos = {"No page number", "Footer, centre", "Footer, right", "Footer, left", "Header, right"};
        final int[] codes = {0, 1, 2, 4, 3};
        sp.setAdapter(new android.widget.ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, pos));
        for (int i = 0; i < codes.length; i++) if (codes[i] == docPageNum) sp.setSelection(i);
        box.addView(hd);
        box.addView(ft);
        box.addView(sp);
        new AlertDialog.Builder(this).setTitle("Header, footer and page number").setView(box)
                .setPositiveButton("OK", (d, w) -> {
                    docHeader = hd.getText().toString().trim().isEmpty() ? null : hd.getText().toString().trim();
                    docFooter = ft.getText().toString().trim().isEmpty() ? null : ft.getText().toString().trim();
                    docPageNum = codes[sp.getSelectedItemPosition()];
                    dirty = true;
                    updateHfBars();
                    Toast.makeText(this, "Header and footer saved (shown above and below the page)", Toast.LENGTH_SHORT).show();
                }).setNegativeButton("Cancel", null).show();
    }

    private void quickPageNumber() {
        docPageNum = docPageNum == 1 ? 0 : 1;
        dirty = true;
        Toast.makeText(this, docPageNum == 1 ? "Page numbers on (footer, centre)" : "Page numbers off", Toast.LENGTH_SHORT).show();
    }

    // text box, drop cap, equation, symbols
    private void insertTextBox() {
        SpannableStringBuilder sb = new SpannableStringBuilder("Text box");
        sb.setSpan(new ParaSpans.Box(0xF2F2F2, true), 0, sb.length(), Spanned.SPAN_PARAGRAPH);
        sb.setSpan(new ParaSpans.Indent(8), 0, sb.length(), Spanned.SPAN_PARAGRAPH);
        int at = insertParagraphs(sb);
        editor.setSelection(at, at + 8);
    }

    private void dropCap() {
        int ps = paraStart(selStart());
        Editable ed = editor.getText();
        if (ps >= ed.length() || ed.charAt(ps) == '\n') {
            Toast.makeText(this, "Type some text on the line first", Toast.LENGTH_SHORT).show();
            return;
        }
        pushUndo(true);
        clearSpans(AbsoluteSizeSpan.class, ps, ps + 1, null);
        applySpan(new AbsoluteSizeSpan(Math.round(40 * DocBridge.SCALE), true), ps, ps + 1);
        applySpan(new StyleSpan(Typeface.BOLD), ps, ps + 1);
        dirty = true;
        editor.invalidate();
    }

    private void equationMenu() {
        final String[] names = {"Fraction  a/b", "Power  x\u00B2", "Square root  \u221Ax", "Sum  \u03A3", "Integral  \u222B", "Area of circle  A = \u03C0r\u00B2",
                "Quadratic formula", "Pythagoras  a\u00B2 + b\u00B2 = c\u00B2", "Ohm's law  V = I \u00D7 R", "Three-phase power  P = \u221A3 \u00D7 V \u00D7 I \u00D7 cos\u03C6",
                "Power  P = V \u00D7 I", "Energy  E = P \u00D7 t"};
        final String[] text = {"a/b", "x\u00B2", "\u221Ax", "\u03A3", "\u222B", "A = \u03C0r\u00B2", "x = (\u2212b \u00B1 \u221A(b\u00B2 \u2212 4ac)) / 2a", "a\u00B2 + b\u00B2 = c\u00B2",
                "V = I \u00D7 R", "P = \u221A3 \u00D7 V \u00D7 I \u00D7 cos\u03C6", "P = V \u00D7 I", "E = P \u00D7 t"};
        new AlertDialog.Builder(this).setTitle("Equation (inserted as text)").setItems(names, (d, w) -> insertText(text[w])).show();
    }

    private void iconsMenu() {
        final String[] cats = {"Electrical and units", "Arrows", "Math", "Currency", "Shapes", "Icons", "All icons (grid, 500+)"};
        final String[][] sets = {
                {"\u26A1", "\u03A9", "\u00B5", "\u00B0C", "\u2248", "\u223F", "\u23DA", "kV", "kW", "MW", "kVA", "MVA", "Hz", "A", "\u2300", "\u2264", "\u2265", "\u00B1"},
                {"\u2190", "\u2191", "\u2192", "\u2193", "\u2194", "\u2195", "\u21D2", "\u21D0", "\u21D4", "\u21BB", "\u21BA", "\u27A4", "\u2B06", "\u2B07"},
                {"\u00B1", "\u00D7", "\u00F7", "\u2260", "\u2264", "\u2265", "\u221E", "\u221A", "\u03C0", "\u03A3", "\u222B", "\u2202", "\u0394", "\u2211", "\u00BC", "\u00BD", "\u00BE", "\u2030", "\u2248", "\u2261"},
                {"\u20B9", "$", "\u20AC", "\u00A3", "\u00A5", "\u00A2", "\u20A9", "\u20BD"},
                {"\u25A0", "\u25A1", "\u25CF", "\u25CB", "\u25B2", "\u25B3", "\u25BC", "\u25C6", "\u25C7", "\u2605", "\u2606", "\u2665", "\u2660", "\u2663", "\u2666"},
                {"\u2714", "\u2718", "\u2713", "\u2717", "\u26A0", "\u2699", "\u2709", "\u260E", "\u2602", "\u2600", "\u2601", "\u2702", "\u2708", "\u270F", "\u2753", "\u2757", "\uD83D\uDD0C", "\uD83D\uDCA1", "\uD83D\uDD27", "\uD83D\uDCDE", "\uD83D\uDCC5", "\uD83D\uDD52", "\uD83C\uDFED", "\uD83D\uDD25", "\uD83D\uDCA7", "\uD83D\uDEA7"}
        };
        new AlertDialog.Builder(this).setTitle("Symbols and icons").setItems(cats, (d, w) -> {
            if (w == 6) {
                iconGrid();
                return;
            }
            new AlertDialog.Builder(this).setTitle(cats[w]).setItems(sets[w], (d2, k) -> insertText(sets[w][k])).show();
        }).show();
    }

    // ----------------------------------------------------------------- ribbon

    private void buildRibbon() {
        Ribbon ribbon = new Ribbon(this, (LinearLayout) findViewById(R.id.ribbonTabs),
                (FrameLayout) findViewById(R.id.ribbonHost), 0xFF1A56B0);
        ribbon.setGuard((tab, label) -> review.allowed(tab, label));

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
        insert.button("Cover page", this::coverPage);
        insert.button("Blank page", this::blankPage);
        insert.button("Page break", this::insertPageBreak);
        insert.separator();
        insert.button("Table…", this::insertTableDialog);
        insert.button("Quick tables", this::quickTables);
        insert.button("Text to table", this::convertToTable);
        insert.button("Draw table", this::drawTable);
        insert.button("Table tools", this::tableTools);
        insert.separator();
        insert.button("Picture", () -> pickImageLauncher.launch("image/*"));
        insert.button("Picture size", this::pictureSize);
        insert.button("Shapes", this::chooseShape);
        insert.button("Icons", this::iconsMenu);
        insert.button("Chart", this::chartDialog);
        insert.button("SmartArt", this::smartArtDialog);
        insert.button("WordArt", this::wordArtDialog);
        insert.separator();
        insert.button("Hyperlink", this::hyperlinkDialog);
        insert.button("Open link", this::openLink);
        insert.button("Remove link", this::removeLink);
        insert.button("Bookmark", this::bookmarkMenu);
        insert.button("Cross-reference", this::crossReference);
        insert.separator();
        insert.button("New comment", this::newComment);
        insert.button("Comments", this::showComments);
        insert.separator();
        insert.button("Header & footer", this::headerFooterDialog);
        insert.button("Page number", this::quickPageNumber);
        insert.separator();
        insert.button("Text box", this::insertTextBox);
        insert.button("Drop cap", this::dropCap);
        insert.button("Equation", this::equationMenu);
        insert.separator();
        insert.button("Date", () -> insertText(DateFormat.getDateInstance(DateFormat.LONG).format(new Date())));
        insert.button("Time", () -> insertText(DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date())));
        insert.button("Symbol", this::chooseSymbol);
        insert.button("Line", () -> insertText("\n──────────────────\n"));
        insert.button("Tab", () -> insertText("\t"));

        Ribbon.Page layoutTab = ribbon.page("Layout");
        layoutTab.button("Margins", this::marginsDialog);
        layoutTab.button("Orientation", this::orientationDialog);
        layoutTab.button("Size", this::sizeDialog);
        layoutTab.button("Columns", this::columnsDialog);
        layoutTab.button("Breaks", this::breaksDialog);
        layoutTab.button("Line numbers", this::toggleLineNumbers);
        layoutTab.button("Hyphenation", this::toggleHyphenation);
        layoutTab.separator();
        layoutTab.button("Paragraph\u2026", this::paragraphDialog);
        layoutTab.button("Spacing", this::lineSpacing);
        layoutTab.button("\u2190 Indent", () -> changeIndent(-1));
        layoutTab.button("Indent \u2192", () -> changeIndent(1));
        layoutTab.separator();
        layoutTab.button("Wrap text", this::wrapMenu);
        layoutTab.button("Position", this::positionMenu);
        layoutTab.button("Move up", () -> moveParagraph(-1));
        layoutTab.button("Move down", () -> moveParagraph(1));
        layoutTab.button("Selection pane", this::selectionPane);
        layoutTab.button("Rotate / flip", this::rotateMenu);
        layoutTab.button("Crop", this::cropDialog);
        layoutTab.button("Group pictures", this::groupPictures);
        layoutTab.button("Picture size", this::pictureSize);

        Ribbon.Page design = ribbon.page("Design");
        design.button("Themes", this::themesDialog);
        design.button("Colors", this::themeColorsDialog);
        design.button("Fonts", this::themeFontsDialog);
        design.button("Effects", this::effectsDialog);
        design.separator();
        design.button("Watermark", this::watermarkDialog);
        design.button("Page color", this::pageColorDialog);
        design.button("Page borders", this::pageBordersDialog);

        Ribbon.Page refs = ribbon.page("References");
        refs.button("Table of contents", this::tocMenu);
        refs.button("Update table", this::updateFields);
        refs.separator();
        refs.button("Footnote", () -> addNote(1));
        refs.button("Endnote", () -> addNote(2));
        refs.button("Next footnote", this::nextNote);
        refs.button("Show notes", this::showNotes);
        refs.separator();
        refs.button("Citation", this::insertCitation);
        refs.button("Sources", this::manageSources);
        refs.button("Style", this::citeStyleMenu);
        refs.button("Bibliography", this::bibliographyMenu);
        refs.separator();
        refs.button("Caption", this::captionDialog);
        refs.button("Table of figures", this::figureTableDialog);
        refs.button("Cross-reference", this::captionCrossRef);
        refs.separator();
        refs.button("Mark entry", this::markIndexEntry);
        refs.button("Insert index", this::makeIndex);
        refs.button("Update index", this::makeIndex);

        Ribbon.Page mails = ribbon.page("Mailings");
        mails.button("Envelopes", this::envelopeDialog);
        mails.button("Labels", this::labelsDialog);
        mails.button("Start mail merge", this::mailStartMenu);
        mails.button("Recipients", this::recipientsMenu);
        mails.separator();
        mails.button("Highlight fields", this::toggleHighlightFields);
        mails.button("Address block", () -> insertField("AddressBlock"));
        mails.button("Greeting line", this::greetingMenu);
        mails.button("Merge field", this::insertFieldMenu);
        mails.button("Rules", this::rulesMenu);
        mails.separator();
        mails.button("Preview results", this::previewMerge);
        mails.button("Find recipient", () -> findRecipient(i -> recipientForm(i)));
        mails.button("Finish & merge", this::finishMenu);

        Ribbon.Page rev = ribbon.page("Review");
        rev.button("Spelling & Grammar", () -> review.spelling());
        rev.button("Thesaurus", () -> review.thesaurus());
        rev.button("Word Count", () -> review.wordCount());
        rev.button("Language", () -> review.chooseLanguage());
        rev.separator();
        rev.button("New comment", this::newComment);
        rev.button("Delete comment", () -> review.deleteComment());
        rev.button("Previous comment", () -> review.nextComment(false));
        rev.button("Next comment", () -> review.nextComment(true));
        rev.button("Show comments", this::showComments);
        rev.separator();
        rev.button("Track Changes", () -> {
            review.toggleTracking();
            showStatus();
        });
        rev.button("Show Markup", this::showMarkup);
        rev.button("Reviewing pane", () -> review.reviewingPane());
        rev.button("Accept", () -> review.acceptOrReject(true));
        rev.button("Reject", () -> review.acceptOrReject(false));
        rev.button("Previous change", () -> review.nextChange(false));
        rev.button("Next change", () -> review.nextChange(true));
        rev.separator();
        rev.button("Compare", () -> pickOtherVersion(false));
        rev.button("Combine", () -> pickOtherVersion(true));
        rev.separator();
        rev.button("Restrict editing", () -> review.restrictEditing());
        rev.button("Protect document", this::protectDocument);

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
        view.button("Page view", this::showPrintLayout);
        view.button("Spell check", this::toggleSpellCheck);
        view.button("Word count", () -> review.wordCount());
        view.button("Full screen", this::toggleFullScreen);
        view.button("Zoom +", () -> zoomTo(userScale * 1.25f));
        view.button("Zoom −", () -> zoomTo(userScale / 1.25f));
        view.button("Fit page", () -> zoomTo(1f));
    }

    private final float baseSp = DocBridge.DEFAULT_PT * DocBridge.SCALE;
    private float zoom = 1f;

    /** Draws everything at this size: all text sizes, pictures, indents and tables. The document is not changed. */
    private void setZoom(float z) {
        if (z <= 0 || Math.abs(z - zoom) < 0.005f * zoom) return;
        zoom = z;
        ParaSpans.zoom = z;
        // sizes set on the text are in dp; they follow the paint's density
        editor.getPaint().density = getResources().getDisplayMetrics().density * z;
        editor.setTextSize(baseSp * z);
        refreshTables();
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
        countText = words + " words, " + editor.length() + " characters";
        showStatus();
    }

    // ----------------------------------------------------------- auto-saved draft

    @Override
    protected void onResume() {
        super.onResume();
        ParaSpans.zoom = zoom; // shared with another open document window
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (isFinishing() || !dirty || !Draft.enabled(this) || docPassword != null) {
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
