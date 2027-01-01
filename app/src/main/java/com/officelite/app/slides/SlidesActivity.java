package com.officelite.app.slides;

import android.content.Intent;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Menu;
import android.view.MenuItem;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import com.officelite.app.R;
import com.officelite.app.core.Deck;
import com.officelite.app.core.PptxReader;
import com.officelite.app.core.PptxWriter;
import com.officelite.app.util.FileUtil;
import com.officelite.app.util.RecentFiles;
import com.officelite.app.util.Draft;
import com.officelite.app.util.Ribbon;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public class SlidesActivity extends AppCompatActivity {
    public static final String EXTRA_TEMPLATE = "template";


    private Deck deck = new Deck();
    private int index;
    private SlideView slideView;
    private EditText editTitle, editBody;
    private TextView counter;

    private Uri currentUri;
    private String deckName = "Untitled";
    private boolean dirty;
    private boolean binding;

    private enum Pending { SAVE, PDF }

    private Pending pending = Pending.SAVE;

    private final ActivityResultLauncher<String[]> openLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onOpenPicked);
    private final ActivityResultLauncher<String> createPptxLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument(FileUtil.PPTX_MIME), this::onCreatePicked);
    private final ActivityResultLauncher<String> createPdfLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/pdf"), this::onCreatePicked);

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_slides);
        setSupportActionBar((Toolbar) findViewById(R.id.toolbar));

        slideView = findViewById(R.id.slideView);
        editTitle = findViewById(R.id.editTitle);
        editBody = findViewById(R.id.editBody);
        com.officelite.app.util.PinchZoom.attach(editBody, new com.officelite.app.util.PinchZoom.Listener() {
            float sp = 16f;

            @Override
            public void onZoom(float f) {
                sp = com.officelite.app.util.PinchZoom.clamp(sp * f, 10f, 40f);
                editBody.setTextSize(sp);
            }
        });
        counter = findViewById(R.id.slideCounter);

        editTitle.addTextChangedListener(new SimpleWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                if (binding) return;
                current().title = s.toString();
                dirty = true;
                slideView.invalidate();
            }
        });
        editBody.addTextChangedListener(new SimpleWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                if (binding) return;
                current().body = s.toString();
                dirty = true;
                slideView.invalidate();
            }
        });

        findViewById(R.id.btnPrev).setOnClickListener(v -> goTo(index - 1));
        findViewById(R.id.btnNext).setOnClickListener(v -> goTo(index + 1));
        buildRibbon();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                confirmDiscard(() -> finish());
            }
        });

        if (getIntent() != null && getIntent().getData() != null) {
            loadUri(getIntent().getData());
        } else if (getIntent() != null && getIntent().getIntExtra(EXTRA_TEMPLATE, 0) > 0) {
            deck = com.officelite.app.core.Templates.deck(getIntent().getIntExtra(EXTRA_TEMPLATE, 0));
            index = 0;
        } else {
            offerDraftRestore();
        }
        bind();
        updateTitle();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Presenting may have moved to another slide.
        if (DeckHolder.deck == deck && DeckHolder.index != index
                && DeckHolder.index >= 0 && DeckHolder.index < deck.slides.size()) {
            index = DeckHolder.index;
            bind();
        }
    }

    private Deck.Slide current() {
        return deck.slides.get(index);
    }

    private void bind() {
        binding = true;
        Deck.Slide s = current();
        editTitle.setText(s.title);
        editBody.setText(s.body);
        slideView.setSlide(s);
        counter.setText("Slide " + (index + 1) + " / " + deck.slides.size());
        binding = false;
    }

    private void goTo(int i) {
        if (i < 0 || i >= deck.slides.size()) return;
        index = i;
        bind();
    }

    private void addSlide() {
        Deck.Slide s = new Deck.Slide();
        Deck.Slide cur = current();
        s.bgColor = cur.bgColor;
        s.titleColor = cur.titleColor;
        s.bodyColor = cur.bodyColor;
        deck.slides.add(index + 1, s);
        index++;
        dirty = true;
        bind();
    }

    private void duplicateSlide() {
        deck.slides.add(index + 1, current().copy());
        index++;
        dirty = true;
        bind();
    }

    private void deleteSlide() {
        if (deck.slides.size() <= 1) {
            Toast.makeText(this, "A presentation needs at least one slide", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setMessage("Delete this slide?")
                .setPositiveButton("Delete", (d, w) -> {
                    deck.slides.remove(index);
                    if (index >= deck.slides.size()) index = deck.slides.size() - 1;
                    dirty = true;
                    bind();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void moveSlide(int delta) {
        int n = index + delta;
        if (n < 0 || n >= deck.slides.size()) return;
        Deck.Slide s = deck.slides.remove(index);
        deck.slides.add(n, s);
        index = n;
        dirty = true;
        bind();
    }

    private void pickTheme() {
        new AlertDialog.Builder(this)
                .setTitle("Theme (applies to all slides)")
                .setItems(Deck.THEME_NAMES, (d, which) -> {
                    for (Deck.Slide s : deck.slides) s.applyTheme(which);
                    dirty = true;
                    bind();
                })
                .show();
    }

    private static final String[] COLOR_NAMES = {"White", "Black", "Dark blue", "Red", "Green", "Orange", "Yellow",
            "Gray", "Light gray"};
    private static final int[] COLORS = {0xFFFFFF, 0x000000, 0x1F3A5F, 0xC62828, 0x2E7D32, 0xEF6C00, 0xFFD600,
            0x757575, 0xEEEEEE};

    private void buildRibbon() {
        Ribbon ribbon = new Ribbon(this, (LinearLayout) findViewById(R.id.ribbonTabs),
                (FrameLayout) findViewById(R.id.ribbonHost), 0xFFC2410C);

        Ribbon.Page home = ribbon.page("Home");
        home.button("New slide", this::addSlide);
        home.button("Duplicate", this::duplicateSlide);
        home.button("Delete", this::deleteSlide);
        home.separator();
        home.button("Move earlier", () -> moveSlide(-1));
        home.button("Move later", () -> moveSlide(1));
        home.separator();
        home.button("Previous", () -> goTo(index - 1));
        home.button("Next", () -> goTo(index + 1));

        Ribbon.Page design = ribbon.page("Design");
        design.button("Theme", this::pickTheme);
        design.button("Background", () -> pickColor("Background colour", 0));
        design.button("Title colour", () -> pickColor("Title colour", 1));
        design.button("Text colour", () -> pickColor("Text colour", 2));
        design.separator();
        design.button("Apply to all slides", this::applyColorsToAll);

        Ribbon.Page show = ribbon.page("Slide show");
        show.button("From this slide", this::present);
        show.button("From start", () -> {
            index = 0;
            bind();
            present();
        });
    }

    /** which: 0 background, 1 title colour, 2 body colour. */
    private void pickColor(String title, final int which) {
        new AlertDialog.Builder(this).setTitle(title).setItems(COLOR_NAMES, (d, w) -> {
            Deck.Slide s = current();
            if (which == 0) s.bgColor = COLORS[w];
            else if (which == 1) s.titleColor = COLORS[w];
            else s.bodyColor = COLORS[w];
            dirty = true;
            slideView.invalidate();
        }).show();
    }

    private void applyColorsToAll() {
        Deck.Slide cur = current();
        for (Deck.Slide s : deck.slides) {
            s.bgColor = cur.bgColor;
            s.titleColor = cur.titleColor;
            s.bodyColor = cur.bodyColor;
        }
        dirty = true;
        Toast.makeText(this, "Applied to all slides", Toast.LENGTH_SHORT).show();
    }

    private void present() {
        DeckHolder.deck = deck;
        DeckHolder.index = index;
        startActivity(new Intent(this, PresentActivity.class));
    }

    // ---------------------------------------------------------------- menu

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_slides, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_present) {
            present();
        } else if (id == R.id.action_new) {
            confirmDiscard(() -> {
                deck = new Deck();
                index = 0;
                currentUri = null;
                deckName = "Untitled";
                dirty = false;
                bind();
                updateTitle();
            });
        } else if (id == R.id.action_open) {
            confirmDiscard(() -> openLauncher.launch(new String[]{"*/*"}));
        } else if (id == R.id.action_save) {
            save();
        } else if (id == R.id.action_save_as) {
            pending = Pending.SAVE;
            createPptxLauncher.launch(deckName + ".pptx");
        } else if (id == R.id.action_pdf) {
            pending = Pending.PDF;
            createPdfLauncher.launch(deckName + ".pdf");
        } else {
            return super.onOptionsItemSelected(item);
        }
        return true;
    }

    // ------------------------------------------------------------ file I/O

    private void onOpenPicked(@Nullable Uri uri) {
        if (uri == null) return;
        loadUri(uri);
        bind();
    }

    private void loadUri(Uri uri) {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("Cannot open file");
            Deck d = new PptxReader().read(in);
            if (d.slides.isEmpty()) d = new Deck();
            deck = d;
            index = 0;
            currentUri = uri;
            deckName = FileUtil.baseName(FileUtil.displayName(this, uri));
            RecentFiles.add(this, uri, FileUtil.displayName(this, uri));
            dirty = false;
            updateTitle();
        } catch (Exception ex) {
            com.officelite.app.util.AppLog.e("slides", "open failed", ex);
            Toast.makeText(this, "Could not open file: " + ex.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void save() {
        if (currentUri == null || !writePptx(currentUri)) {
            pending = Pending.SAVE;
            createPptxLauncher.launch(deckName + ".pptx");
        }
    }

    private void onCreatePicked(@Nullable Uri uri) {
        if (uri == null) return;
        if (pending == Pending.PDF) {
            exportPdf(uri);
        } else if (writePptx(uri)) {
            currentUri = uri;
            deckName = FileUtil.baseName(FileUtil.displayName(this, uri));
            RecentFiles.add(this, uri, FileUtil.displayName(this, uri));
            updateTitle();
        }
    }

    private boolean writePptx(Uri uri) {
        try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IOException("Cannot write file");
            new PptxWriter().write(deck, out);
            dirty = false;
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show();
            return true;
        } catch (Exception ex) {
            com.officelite.app.util.AppLog.e("slides", "save failed", ex);
            Toast.makeText(this, "Could not save: " + ex.getMessage(), Toast.LENGTH_LONG).show();
            return false;
        }
    }

    private void exportPdf(Uri uri) {
        PdfDocument pdf = new PdfDocument();
        try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IOException("Cannot write file");
            final int w = 960, h = 540;
            for (int i = 0; i < deck.slides.size(); i++) {
                PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(w, h, i + 1).create();
                PdfDocument.Page page = pdf.startPage(info);
                SlideView.drawSlide(page.getCanvas(), deck.slides.get(i), 0, 0, w);
                pdf.finishPage(page);
            }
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

    private void updateTitle() {
        if (getSupportActionBar() != null) getSupportActionBar().setTitle(deckName + ".pptx");
    }

    private abstract static class SimpleWatcher implements TextWatcher {
        @Override
        public void beforeTextChanged(CharSequence s, int a, int b, int c) {
        }

        @Override
        public void onTextChanged(CharSequence s, int a, int b, int c) {
        }
    }

    // ----------------------------------------------------------- auto-saved draft

    @Override
    protected void onStop() {
        super.onStop();
        if (isFinishing() || !dirty || !Draft.enabled(this)) {
            Draft.delete(this, "slides");
            return;
        }
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(Draft.file(this, "slides"))) {
            new PptxWriter().write(deck, out);
        } catch (Exception ignored) {
            Draft.delete(this, "slides");
        }
    }

    private void offerDraftRestore() {
        if (!Draft.enabled(this)) {
            return;
        }
        if (!Draft.exists(this, "slides")) return;
        new androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Recover unsaved work?")
                .setMessage("OfficeLite found an auto-saved presentation from last time.")
                .setPositiveButton("Recover", (d, w) -> {
                    try (java.io.FileInputStream in = new java.io.FileInputStream(Draft.file(this, "slides"))) {
                        Deck dk = new PptxReader().read(in);
                        if (dk.slides.isEmpty()) dk = new Deck();
                        deck = dk;
                        index = 0;
                        dirty = true;
                        updateTitle();
                        bind();
                    } catch (Exception ex) {
                        Toast.makeText(this, "Could not recover: " + ex.getMessage(), Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Discard", (d, w) -> Draft.delete(this, "slides"))
                .setCancelable(false).show();
    }
}
