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

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public class SlidesActivity extends AppCompatActivity {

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

    private final ActivityResultLauncher<String> openLauncher =
            registerForActivityResult(new ActivityResultContracts.GetContent(), this::onOpenPicked);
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
        findViewById(R.id.btnAdd).setOnClickListener(v -> addSlide());
        findViewById(R.id.btnDup).setOnClickListener(v -> duplicateSlide());
        findViewById(R.id.btnDelete).setOnClickListener(v -> deleteSlide());
        findViewById(R.id.btnMoveEarlier).setOnClickListener(v -> moveSlide(-1));
        findViewById(R.id.btnMoveLater).setOnClickListener(v -> moveSlide(1));
        findViewById(R.id.btnTheme).setOnClickListener(v -> pickTheme());
        findViewById(R.id.btnPresent).setOnClickListener(v -> present());

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                confirmDiscard(() -> finish());
            }
        });

        if (getIntent() != null && getIntent().getData() != null) {
            loadUri(getIntent().getData());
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
            confirmDiscard(() -> openLauncher.launch("*/*"));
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
            dirty = false;
            updateTitle();
        } catch (Exception ex) {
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
}
