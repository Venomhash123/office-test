package com.officelite.app.word;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.LruCache;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.officelite.app.util.FileUtil;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * PDF viewer with simple annotations (pen, highlighter, text notes). Saving writes a new PDF in which every page is the
 * rendered page plus the annotations (the annotations become part of the page picture).
 */
public class PdfActivity extends AppCompatActivity {
    private static final int M_VIEW = 0, M_PEN = 1, M_HIGHLIGHT = 2, M_TEXT = 3;
    private static final int RENDER_W = 1240; // pixels used when rendering a page

    private PdfRenderer renderer;
    private ParcelFileDescriptor pfd;
    private File cache;
    private int mode = M_VIEW;
    private int penColor = Color.RED;
    private String docName = "document";
    private ListView list;
    private PageAdapter adapter;
    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<List<Ann>> anns = new ArrayList<>();
    private final List<int[]> undoLog = new ArrayList<>(); // page index per annotation added
    private final LruCache<Integer, Bitmap> bitmaps = new LruCache<>(6);

    /** One annotation, positions are fractions (0..1) of the page size. */
    private static final class Ann {
        int kind;          // M_PEN, M_HIGHLIGHT, M_TEXT
        int color;
        Path path;         // pen / highlight in pixel space of the unit square scaled at draw time
        List<float[]> pts = new ArrayList<>();
        String text;
        float x, y;
    }

    private final ActivityResultLauncher<String> createLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/pdf"), this::onCreatePicked);

    @Override
    protected void onCreate(@Nullable Bundle b) {
        super.onCreate(b);
        list = new ListView(this);
        list.setDivider(null);
        list.setBackgroundColor(0xFF9E9E9E);
        setContentView(list);
        Uri uri = getIntent().getData();
        if (uri == null) {
            finish();
            return;
        }
        try {
            cache = new File(getCacheDir(), "view.pdf");
            try (InputStream in = getContentResolver().openInputStream(uri); OutputStream out = new FileOutputStream(cache)) {
                if (in == null) throw new IOException("Cannot open file");
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            pfd = ParcelFileDescriptor.open(cache, ParcelFileDescriptor.MODE_READ_ONLY);
            renderer = new PdfRenderer(pfd);
            docName = FileUtil.baseName(FileUtil.displayName(this, uri));
            for (int i = 0; i < renderer.getPageCount(); i++) anns.add(new ArrayList<>());
            adapter = new PageAdapter();
            list.setAdapter(adapter);
            if (getSupportActionBar() != null) getSupportActionBar().setTitle(docName + ".pdf");
        } catch (Exception e) {
            Toast.makeText(this, "Could not open PDF: " + e.getMessage() + " (password-protected or damaged files cannot be opened)", Toast.LENGTH_LONG).show();
            finish();
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu m) {
        m.add(0, 1, 0, "View / scroll");
        m.add(0, 2, 1, "Pen");
        m.add(0, 3, 2, "Highlighter");
        m.add(0, 4, 3, "Text note");
        m.add(0, 5, 4, "Colour");
        m.add(0, 6, 5, "Undo");
        m.add(0, 7, 6, "Save annotated copy (.pdf)");
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem it) {
        switch (it.getItemId()) {
            case 1: mode = M_VIEW; break;
            case 2: mode = M_PEN; break;
            case 3: mode = M_HIGHLIGHT; break;
            case 4: mode = M_TEXT; break;
            case 5: pickColor(); return true;
            case 6: undo(); return true;
            case 7: createLauncher.launch(docName + "-annotated.pdf"); return true;
            default: return super.onOptionsItemSelected(it);
        }
        Toast.makeText(this, it.getTitle(), Toast.LENGTH_SHORT).show();
        return true;
    }

    private void pickColor() {
        final String[] names = {"Red", "Blue", "Green", "Black", "Orange"};
        final int[] cols = {Color.RED, Color.BLUE, Color.rgb(0, 150, 0), Color.BLACK, Color.rgb(255, 140, 0)};
        new AlertDialog.Builder(this).setTitle("Colour").setItems(names, (d, w) -> penColor = cols[w]).show();
    }

    private void undo() {
        if (undoLog.isEmpty()) return;
        int page = undoLog.remove(undoLog.size() - 1)[0];
        List<Ann> l = anns.get(page);
        if (!l.isEmpty()) l.remove(l.size() - 1);
        adapter.notifyDataSetChanged();
    }

    private void add(int page, Ann a) {
        anns.get(page).add(a);
        undoLog.add(new int[]{page});
    }

    // ------------------------------------------------------------ page view

    private final class PageView extends View {
        int page = -1;
        Bitmap bmp;
        Ann live;
        float aspect = 1.4f;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        PageView(Context c) {
            super(c);
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int w = MeasureSpec.getSize(wSpec);
            setMeasuredDimension(w, Math.round(w * aspect) + 8);
        }

        @Override
        protected void onDraw(Canvas c) {
            c.drawColor(0xFF9E9E9E);
            int w = getWidth(), h = getHeight() - 8;
            if (bmp != null) c.drawBitmap(bmp, null, new RectF(0, 0, w, h), null);
            else {
                paint.setColor(Color.WHITE);
                paint.setStyle(Paint.Style.FILL);
                c.drawRect(0, 0, w, h, paint);
            }
            if (page >= 0) {
                for (Ann a : anns.get(page)) drawAnn(c, a, w, h, w / 600f);
                if (live != null) drawAnn(c, live, w, h, w / 600f);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (mode == M_VIEW || page < 0) return false;
            int w = getWidth(), h = getHeight() - 8;
            float fx = e.getX() / w, fy = e.getY() / h;
            if (mode == M_TEXT) {
                if (e.getAction() == MotionEvent.ACTION_UP) askText(page, fx, fy);
                return true;
            }
            getParent().requestDisallowInterceptTouchEvent(true);
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    live = new Ann();
                    live.kind = mode;
                    live.color = penColor;
                    live.pts.add(new float[]{fx, fy});
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (live != null) live.pts.add(new float[]{fx, fy});
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (live != null) {
                        live.pts.add(new float[]{fx, fy});
                        add(page, live);
                        live = null;
                    }
                    break;
                default:
                    break;
            }
            invalidate();
            return true;
        }
    }

    private void askText(final int page, final float fx, final float fy) {
        final EditText et = new EditText(this);
        new AlertDialog.Builder(this).setTitle("Text note").setView(et)
                .setPositiveButton("Add", (d, w) -> {
                    String t = et.getText().toString().trim();
                    if (t.isEmpty()) return;
                    Ann a = new Ann();
                    a.kind = M_TEXT;
                    a.color = penColor;
                    a.text = t;
                    a.x = fx;
                    a.y = fy;
                    add(page, a);
                    adapter.notifyDataSetChanged();
                }).setNegativeButton("Cancel", null).show();
    }

    /** Draws an annotation on a canvas of size w x h; unit scales stroke widths (1 = a 600 px wide page). */
    private static void drawAnn(Canvas c, Ann a, int w, int h, float unit) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        if (a.kind == M_TEXT) {
            p.setColor(a.color);
            p.setTextSize(16 * unit);
            String[] lines = a.text.split("\n");
            for (int i = 0; i < lines.length; i++) c.drawText(lines[i], a.x * w, a.y * h + i * 18 * unit, p);
            return;
        }
        if (a.pts.size() < 2) return;
        Path path = new Path();
        float[] f = a.pts.get(0);
        path.moveTo(f[0] * w, f[1] * h);
        for (int i = 1; i < a.pts.size(); i++) path.lineTo(a.pts.get(i)[0] * w, a.pts.get(i)[1] * h);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeCap(a.kind == M_HIGHLIGHT ? Paint.Cap.SQUARE : Paint.Cap.ROUND);
        if (a.kind == M_HIGHLIGHT) {
            p.setColor(a.color);
            p.setAlpha(90);
            p.setStrokeWidth(16 * unit);
        } else {
            p.setColor(a.color);
            p.setStrokeWidth(2.2f * unit);
        }
        c.drawPath(path, p);
    }

    private final class PageAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return renderer == null ? 0 : renderer.getPageCount();
        }

        @Override
        public Object getItem(int i) {
            return i;
        }

        @Override
        public long getItemId(int i) {
            return i;
        }

        @Override
        public View getView(int pos, View v, ViewGroup parent) {
            final PageView pv = v instanceof PageView ? (PageView) v : new PageView(PdfActivity.this);
            pv.page = pos;
            pv.live = null;
            Bitmap cached = bitmaps.get(pos);
            pv.bmp = cached;
            if (cached != null) pv.aspect = cached.getHeight() / (float) cached.getWidth();
            else {
                final int p = pos;
                exec.execute(() -> {
                    Bitmap bm = renderPage(p);
                    ui.post(() -> {
                        if (bm != null) bitmaps.put(p, bm);
                        if (pv.page == p) {
                            pv.bmp = bm;
                            if (bm != null) pv.aspect = bm.getHeight() / (float) bm.getWidth();
                            pv.requestLayout();
                            pv.invalidate();
                        }
                    });
                });
            }
            pv.setLayoutParams(new ListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return pv;
        }
    }

    private Bitmap renderPage(int i) {
        synchronized (this) {
            try {
                PdfRenderer.Page pg = renderer.openPage(i);
                int w = RENDER_W, h = Math.max(1, Math.round(w * pg.getHeight() / (float) pg.getWidth()));
                Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                bm.eraseColor(Color.WHITE);
                pg.render(bm, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                pg.close();
                return bm;
            } catch (Throwable t) {
                return null;
            }
        }
    }

    // ------------------------------------------------------------ save

    private void onCreatePicked(@Nullable Uri uri) {
        if (uri == null) return;
        final PdfDocument pdf = new PdfDocument();
        Toast.makeText(this, "Saving...", Toast.LENGTH_SHORT).show();
        exec.execute(() -> {
            String msg;
            try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new IOException("Cannot write file");
                for (int i = 0; i < renderer.getPageCount(); i++) {
                    Bitmap bm = renderPage(i);
                    if (bm == null) throw new IOException("Page " + (i + 1) + " could not be drawn");
                    int pw = 595, ph = Math.max(1, Math.round(pw * bm.getHeight() / (float) bm.getWidth()));
                    PdfDocument.Page page = pdf.startPage(new PdfDocument.PageInfo.Builder(pw, ph, i + 1).create());
                    Canvas c = page.getCanvas();
                    c.drawBitmap(bm, null, new RectF(0, 0, pw, ph), null);
                    for (Ann a : anns.get(i)) drawAnn(c, a, pw, ph, pw / 600f);
                    pdf.finishPage(page);
                    bm.recycle();
                }
                pdf.writeTo(out);
                msg = "Saved (annotations are flattened into the pages; text in the copy is not selectable)";
            } catch (Exception e) {
                msg = "Could not save: " + e.getMessage();
            } finally {
                pdf.close();
            }
            final String m2 = msg;
            ui.post(() -> Toast.makeText(this, m2, Toast.LENGTH_LONG).show());
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        exec.shutdown();
        try {
            if (renderer != null) renderer.close();
            if (pfd != null) pfd.close();
        } catch (Exception ignored) {
            // closing only
        }
    }
}
