package com.officelite.app.sheet;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.pdf.PdfDocument;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintManager;
import android.print.pdf.PrintedPdfDocument;
import android.view.Gravity;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.officelite.app.core.PageSetup;
import com.officelite.app.core.Sheet;
import com.officelite.app.core.Workbook;
import com.officelite.app.util.AppLog;
import com.officelite.app.util.LoadDialog;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** Print preview, printing, PDF / CSV / image export dialogs. */
final class PrintDialogs {
    private PrintDialogs() {
    }

    static final int SCOPE_SHEET = 0, SCOPE_SELECTION = 1, SCOPE_BOOK = 2;

    interface Host {
        Activity activity();

        Workbook workbook();

        Sheet sheet();

        String fileName();

        /** {r0, c0, r1, c1} of the selection, or null when it is one cell. */
        int[] selectionRange();

        void editPageSetup(Runnable then);
    }

    /** One or more sheets laid out in pages. */
    static final class Job {
        final List<PrintRender> parts = new ArrayList<>();

        int pages() {
            int n = 0;
            for (PrintRender p : parts) n += p.pageCount();
            return n;
        }

        PrintRender partOf(int idx, int[] local) {
            for (PrintRender p : parts) {
                if (idx < p.pageCount()) {
                    local[0] = idx;
                    return p;
                }
                idx -= p.pageCount();
            }
            return null;
        }
    }

    interface JobReady {
        void run(Job job);
    }

    /** Builds the job after asking what to print (and reading sheets that are still in the file). */
    static void choose(final Host h, boolean askScope, final JobReady ready) {
        if (!askScope) {
            build(h, SCOPE_SHEET, ready);
            return;
        }
        List<String> items = new ArrayList<>();
        final List<Integer> codes = new ArrayList<>();
        items.add("Active sheet");
        codes.add(SCOPE_SHEET);
        if (h.selectionRange() != null) {
            items.add("Selection");
            codes.add(SCOPE_SELECTION);
        }
        items.add("Entire workbook");
        codes.add(SCOPE_BOOK);
        new AlertDialog.Builder(h.activity()).setTitle("What to print")
                .setItems(items.toArray(new String[0]), (d, w) -> build(h, codes.get(w), ready)).show();
    }

    static void build(final Host h, final int scope, final JobReady ready) {
        final Workbook wb = h.workbook();
        final Activity a = h.activity();
        boolean need = false;
        if (scope == SCOPE_BOOK) for (Sheet s : wb.sheets) if (!s.isLoaded() && !s.hidden) need = true;
        final Runnable make = () -> {
            Job job = new Job();
            try {
                if (scope == SCOPE_BOOK) {
                    for (Sheet s : wb.sheets) {
                        if (s.hidden) continue;
                        if (s.usedMaxRow() < 0 && s.page.printArea == null) continue;
                        job.parts.add(new PrintRender(wb, s, h.fileName(), null));
                    }
                } else {
                    job.parts.add(new PrintRender(wb, h.sheet(), h.fileName(), scope == SCOPE_SELECTION ? h.selectionRange() : null));
                }
            } catch (Throwable e) {
                AppLog.e("print", "layout failed", e);
                toast(a, "Could not lay out the pages: " + e.getMessage());
                return;
            }
            if (job.parts.isEmpty() || job.pages() == 0) {
                toast(a, "Nothing to print");
                return;
            }
            ready.run(job);
        };
        if (!need) {
            make.run();
            return;
        }
        final LoadDialog wait = new LoadDialog(a, "Preparing", "Reading sheets\u2026");
        wait.show();
        new Thread(() -> {
            int n = wb.sheets.size();
            Throwable err = null;
            try {
                for (int i = 0; i < n; i++) {
                    Sheet s = wb.sheets.get(i);
                    wait.update(i * 100 / n, "Loading " + s.name);
                    if (!s.isLoaded() && !s.hidden) s.ensureLoaded();
                }
            } catch (Throwable e) {
                err = e;
            }
            final Throwable fe = err;
            a.runOnUiThread(() -> {
                wait.dismiss();
                if (fe != null) {
                    AppLog.e("print", "load failed", fe);
                    toast(a, "Could not read all sheets: " + fe.getMessage());
                } else {
                    make.run();
                }
            });
        }, "print-load").start();
    }

    static void toast(Context c, String m) {
        android.widget.Toast.makeText(c, m, android.widget.Toast.LENGTH_LONG).show();
    }

    // ---------------- preview ----------------

    private static final class PageView extends View {
        final Job job;
        int page;
        final Paint bg = new Paint(), shadow = new Paint();
        TextView label;

        PageView(Context c, Job j) {
            super(c);
            job = j;
            bg.setColor(0xFF5F6368);
            shadow.setColor(0x55000000);
        }

        @Override
        protected void onDraw(Canvas cv) {
            cv.drawColor(0xFF5F6368);
            int[] loc = new int[1];
            PrintRender pr = job.partOf(page, loc);
            if (pr == null) return;
            float pw = pr.pageW(), ph = pr.pageH();
            float s = Math.min(getWidth() * 0.94f / pw, getHeight() * 0.96f / ph);
            float ox = (getWidth() - pw * s) / 2f, oy = (getHeight() - ph * s) / 2f;
            cv.drawRect(ox + 3, oy + 3, ox + pw * s + 3, oy + ph * s + 3, shadow);
            cv.save();
            cv.translate(ox, oy);
            cv.scale(s, s);
            cv.clipRect(0, 0, pw, ph);
            try {
                pr.drawPage(cv, loc[0]);
            } catch (RuntimeException e) {
                AppLog.e("print", "preview draw failed", e);
            }
            cv.restore();
            if (label != null) label.setText("Page " + (page + 1) + " of " + job.pages());
        }

        void go(int delta) {
            int n = Math.max(0, Math.min(job.pages() - 1, page + delta));
            if (n != page) {
                page = n;
                invalidate();
            }
        }
    }

    static void preview(final Host h) {
        choose(h, false, job -> showPreview(h, job));
    }

    static void showPreview(final Host h, final Job job) {
        final Activity a = h.activity();
        final Dialog d = new Dialog(a, android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF5F6368);
        LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0xFF1E6B3A);
        final PageView pv = new PageView(a, job);
        TextView label = new TextView(a);
        label.setTextColor(Color.WHITE);
        label.setTextSize(14);
        label.setPadding(24, 0, 24, 0);
        pv.label = label;
        bar.addView(barBtn(a, "\u25C0", () -> pv.go(-1)));
        bar.addView(label);
        bar.addView(barBtn(a, "\u25B6", () -> pv.go(1)));
        bar.addView(barBtn(a, "Page setup", () -> h.editPageSetup(() -> {
            d.dismiss();
            preview(h);
        })));
        bar.addView(barBtn(a, "Print", () -> print(h, job)));
        bar.addView(barBtn(a, "Close", d::dismiss));
        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.addView(bar);
        hs.setBackgroundColor(0xFF1E6B3A);
        root.addView(hs, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (48 * a.getResources().getDisplayMetrics().density)));
        root.addView(pv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        final GestureDetector gd = new GestureDetector(a, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 == null) return false;
                float dx = e2.getX() - e1.getX();
                if (Math.abs(dx) > 120 && Math.abs(dx) > Math.abs(e2.getY() - e1.getY())) pv.go(dx < 0 ? 1 : -1);
                return true;
            }
        });
        pv.setOnTouchListener((v, ev) -> {
            gd.onTouchEvent(ev);
            return true;
        });
        d.setContentView(root);
        d.show();
    }

    private static Button barBtn(Activity a, String t, Runnable r) {
        Button b = new Button(a, null, android.R.attr.borderlessButtonStyle);
        b.setText(t);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(13);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    // ---------------- print + pdf ----------------

    static void print(final Host h, final Job job) {
        final Activity a = h.activity();
        PrintManager pm = (PrintManager) a.getSystemService(Context.PRINT_SERVICE);
        if (pm == null) {
            toast(a, "Printing is not available on this device");
            return;
        }
        PageSetup first = job.parts.get(0).setup;
        PrintAttributes.MediaSize ms;
        switch (first.paper) {
            case 8: ms = PrintAttributes.MediaSize.ISO_A3; break;
            case 11: ms = PrintAttributes.MediaSize.ISO_A5; break;
            case 1: ms = PrintAttributes.MediaSize.NA_LETTER; break;
            case 5: ms = PrintAttributes.MediaSize.NA_LEGAL; break;
            default: ms = PrintAttributes.MediaSize.ISO_A4;
        }
        PrintAttributes attrs = new PrintAttributes.Builder().setMediaSize(first.landscape ? ms.asLandscape() : ms.asPortrait())
                .setMinMargins(PrintAttributes.Margins.NO_MARGINS).build();
        final String name = h.fileName().isEmpty() ? "Sheet" : h.fileName();
        AppLog.i("print", "print " + job.pages() + " pages");
        pm.print(name, new PrintDocumentAdapter() {
            private PrintedPdfDocument doc;
            private PrintAttributes cur;

            @Override
            public void onLayout(PrintAttributes oldA, PrintAttributes newA, CancellationSignal cs, LayoutResultCallback cb, Bundle extras) {
                cur = newA;
                doc = new PrintedPdfDocument(a, newA);
                if (cs.isCanceled()) {
                    cb.onLayoutCancelled();
                    return;
                }
                cb.onLayoutFinished(new PrintDocumentInfo.Builder(name + ".pdf").setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                        .setPageCount(job.pages()).build(), true);
            }

            @Override
            public void onWrite(PageRange[] ranges, ParcelFileDescriptor dest, CancellationSignal cs, WriteResultCallback cb) {
                try {
                    for (int i = 0; i < job.pages(); i++) {
                        if (!inRanges(ranges, i)) continue;
                        if (cs.isCanceled()) {
                            cb.onWriteCancelled();
                            return;
                        }
                        PdfDocument.Page pg = doc.startPage(i);
                        drawFitted(job, i, pg.getCanvas(), pg.getInfo().getPageWidth(), pg.getInfo().getPageHeight());
                        doc.finishPage(pg);
                    }
                    try (FileOutputStream out = new FileOutputStream(dest.getFileDescriptor())) {
                        doc.writeTo(out);
                    }
                    cb.onWriteFinished(new PageRange[]{PageRange.ALL_PAGES});
                } catch (Throwable e) {
                    AppLog.e("print", "write failed", e);
                    cb.onWriteFailed(e.getMessage());
                } finally {
                    doc.close();
                    doc = null;
                }
            }
        }, attrs);
    }

    private static boolean inRanges(PageRange[] r, int i) {
        for (PageRange p : r) if (i >= p.getStart() && i <= p.getEnd()) return true;
        return false;
    }

    /** Draws global page idx scaled into a canvas of w x h points (the printer may use another paper size). */
    static void drawFitted(Job job, int idx, Canvas cv, int w, int h) {
        int[] loc = new int[1];
        PrintRender pr = job.partOf(idx, loc);
        if (pr == null) return;
        float s = Math.min(w / pr.pageW(), h / pr.pageH());
        cv.save();
        cv.translate((w - pr.pageW() * s) / 2f, (h - pr.pageH() * s) / 2f);
        cv.scale(s, s);
        cv.clipRect(0, 0, pr.pageW(), pr.pageH());
        pr.drawPage(cv, loc[0]);
        cv.restore();
    }

    /** Writes the job as a PDF with each part's own paper size. */
    static void writePdf(Job job, OutputStream out) throws IOException {
        PdfDocument pdf = new PdfDocument();
        try {
            int n = job.pages();
            for (int i = 0; i < n; i++) {
                int[] loc = new int[1];
                PrintRender pr = job.partOf(i, loc);
                PdfDocument.Page pg = pdf.startPage(new PdfDocument.PageInfo.Builder(Math.round(pr.pageW()), Math.round(pr.pageH()), i + 1).create());
                pr.drawPage(pg.getCanvas(), loc[0]);
                pdf.finishPage(pg);
            }
            pdf.writeTo(out);
        } finally {
            pdf.close();
        }
    }

    // ---------------- CSV / image option dialogs ----------------

    static final class CsvOptions {
        char delim = ',';
        boolean displayed = true, selectionOnly, skipHidden, bom = true;
    }

    interface CsvReady {
        void run(CsvOptions o);
    }

    static void csvOptions(Host h, final CsvReady ready) {
        Activity a = h.activity();
        int pad = (int) (16 * a.getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);
        final Spinner delim = new Spinner(a);
        delim.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, new String[]{"Comma ( , )", "Semicolon ( ; )", "Tab"}));
        box.addView(delim);
        final Spinner content = new Spinner(a);
        content.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, new String[]{"Values as shown", "Formulas as typed"}));
        box.addView(content);
        final CheckBox sel = new CheckBox(a), skip = new CheckBox(a), bom = new CheckBox(a);
        sel.setText("Selection only");
        sel.setEnabled(h.selectionRange() != null);
        skip.setText("Leave out hidden rows and columns");
        bom.setText("UTF-8 byte-order mark (helps Excel show Hindi text)");
        bom.setChecked(true);
        box.addView(sel);
        box.addView(skip);
        box.addView(bom);
        new AlertDialog.Builder(a).setTitle("Export CSV (this sheet)").setView(box).setPositiveButton("Next", (d, w) -> {
            CsvOptions o = new CsvOptions();
            int di = delim.getSelectedItemPosition();
            o.delim = di == 0 ? ',' : di == 1 ? ';' : '\t';
            o.displayed = content.getSelectedItemPosition() == 0;
            o.selectionOnly = sel.isChecked();
            o.skipHidden = skip.isChecked();
            o.bom = bom.isChecked();
            ready.run(o);
        }).setNegativeButton("Cancel", null).show();
    }

    static final class ImageOptions {
        boolean selectionOnly, gridlines = true, headings;
    }

    interface ImageReady {
        void run(ImageOptions o);
    }

    static void imageOptions(Host h, final ImageReady ready) {
        Activity a = h.activity();
        int pad = (int) (16 * a.getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);
        final CheckBox sel = new CheckBox(a), grid = new CheckBox(a), head = new CheckBox(a);
        sel.setText("Selection only (otherwise print area / all data)");
        sel.setEnabled(h.selectionRange() != null);
        sel.setChecked(h.selectionRange() != null);
        grid.setText("Show gridlines");
        grid.setChecked(true);
        head.setText("Show row and column headings");
        box.addView(sel);
        box.addView(grid);
        box.addView(head);
        new AlertDialog.Builder(a).setTitle("Export picture (PNG)").setView(box).setPositiveButton("Next", (d, w) -> {
            ImageOptions o = new ImageOptions();
            o.selectionOnly = sel.isChecked();
            o.gridlines = grid.isChecked();
            o.headings = head.isChecked();
            ready.run(o);
        }).setNegativeButton("Cancel", null).show();
    }

    static Bitmap image(Host h, ImageOptions o) {
        return PrintRender.image(h.workbook(), h.sheet(), o.selectionOnly ? h.selectionRange() : null, o.gridlines, o.headings);
    }
}
