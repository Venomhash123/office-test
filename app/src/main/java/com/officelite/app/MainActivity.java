package com.officelite.app;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.officelite.app.core.Templates;
import com.officelite.app.sheet.SheetActivity;
import com.officelite.app.slides.SlidesActivity;
import com.officelite.app.util.FileUtil;
import com.officelite.app.util.RecentFiles;
import com.officelite.app.word.WordActivity;

import java.util.List;

public class MainActivity extends AppCompatActivity {

    private final ActivityResultLauncher<String[]> openLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onPicked);

    private LinearLayout recentList;
    private TextView recentEmpty;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().getDecorView().post(() -> com.officelite.app.util.LogDialog.offerCrashReport(this));

        Intent in = getIntent();
        if (in != null && Intent.ACTION_VIEW.equals(in.getAction()) && in.getData() != null) {
            route(in.getData());
            finish();
            return;
        }

        setContentView(R.layout.activity_main);
        recentList = findViewById(R.id.recentList);
        recentEmpty = findViewById(R.id.recentEmpty);

        findViewById(R.id.btnNewSheet).setOnClickListener(v -> startActivity(new Intent(this, SheetActivity.class)));
        findViewById(R.id.btnNewDoc).setOnClickListener(v -> startActivity(new Intent(this, WordActivity.class)));
        findViewById(R.id.btnNewSlides).setOnClickListener(v -> startActivity(new Intent(this, SlidesActivity.class)));
        findViewById(R.id.btnLog).setOnClickListener(v -> com.officelite.app.util.LogDialog.show(this));
        findViewById(R.id.btnOpen).setOnClickListener(v -> openLauncher.launch(new String[]{"*/*"}));
        findViewById(R.id.btnClearRecent).setOnClickListener(v -> {
            RecentFiles.clear(this);
            refreshRecent();
        });

        LinearLayout tpl = findViewById(R.id.templateList);
        addTemplates(tpl, "Spreadsheets", Templates.SHEET_NAMES, SheetActivity.class, SheetActivity.EXTRA_TEMPLATE, 0xFF1E6B3C);
        addTemplates(tpl, "Documents", Templates.DOC_NAMES, WordActivity.class, WordActivity.EXTRA_TEMPLATE, 0xFF1A56B0);
        addTemplates(tpl, "Presentations", Templates.SLIDE_NAMES, SlidesActivity.class, SlidesActivity.EXTRA_TEMPLATE, 0xFFC2410C);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (recentList != null) refreshRecent();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private void addTemplates(LinearLayout parent, String heading, String[] names, Class<?> target,
                              String extra, int color) {
        TextView h = new TextView(this);
        h.setText(heading);
        h.setTextColor(color);
        h.setTextSize(13);
        h.setPadding(0, dp(10), 0, dp(4));
        parent.addView(h);

        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(row);
        for (int i = 1; i < names.length; i++) {
            final int idx = i;
            Button b = new Button(this);
            b.setAllCaps(false);
            b.setText(names[i]);
            b.setTextColor(0xFFFFFFFF);
            b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(color));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(44));
            lp.setMarginEnd(dp(8));
            b.setLayoutParams(lp);
            b.setOnClickListener(v -> {
                Intent it = new Intent(this, target);
                it.putExtra(extra, idx);
                startActivity(it);
            });
            row.addView(b);
        }
        parent.addView(hs);
    }

    private void refreshRecent() {
        recentList.removeAllViews();
        List<RecentFiles.Item> items = RecentFiles.list(this);
        recentEmpty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        for (RecentFiles.Item it : items) {
            TextView t = new TextView(this);
            CharSequence when = DateUtils.getRelativeTimeSpanString(it.time,
                    System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS);
            t.setText(typeIcon(it.name) + " " + it.name + "\n" + when);
            t.setTextColor(0xFF202124);
            t.setTextSize(15);
            t.setPadding(dp(12), dp(10), dp(12), dp(10));
            t.setBackgroundColor(0xFFFFFFFF);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(6);
            t.setLayoutParams(lp);
            t.setOnClickListener(v -> openRecent(it));
            recentList.addView(t);
        }
    }

    /** Small icon per file family, so recent files can be told apart at a glance. */
    private static String typeIcon(String name) {
        switch (FileUtil.kindOf(name, null)) {
            case SHEET: return "\uD83D\uDCCA";
            case DOC: return name != null && name.toLowerCase(java.util.Locale.ROOT).endsWith(".pdf") ? "\uD83D\uDCD5"
                    : name != null && name.toLowerCase(java.util.Locale.ROOT).endsWith(".epub") ? "\uD83D\uDCD6" : "\uD83D\uDCC4";
            case SLIDES: return "\uD83D\uDCFD";
            default: return "\uD83D\uDCC1";
        }
    }

    private void openRecent(RecentFiles.Item it) {
        try {
            Uri u = Uri.parse(it.uri);
            getContentResolver().openInputStream(u).close();
            route(u);
        } catch (Exception e) {
            Toast.makeText(this, "File not found or access lost. Removed from list.", Toast.LENGTH_LONG).show();
            RecentFiles.remove(this, it.uri);
            refreshRecent();
        }
    }

    private void onPicked(@Nullable Uri uri) {
        if (uri != null) route(uri);
    }

    private void route(Uri uri) {
        String name = FileUtil.displayName(this, uri);
        String mime = getContentResolver().getType(uri);
        FileUtil.Kind kind = FileUtil.kindOf(name, mime);
        Class<?> target;
        switch (kind) {
            case SHEET:
                target = SheetActivity.class;
                break;
            case DOC:
                target = WordActivity.class;
                break;
            case SLIDES:
                target = SlidesActivity.class;
                break;
            default:
                Toast.makeText(this,
                        "Unsupported file. Open spreadsheets (.xlsx .xlsm .xls .xlsb .ods .csv .tsv ...), Word files (.docx .doc .odt .rtf .txt .html .mht .xml .epub .pdf ...) or .pptx files (older .ppt: re-save as .pptx first).",
                        Toast.LENGTH_LONG).show();
                return;
        }
        Intent i = new Intent(this, target);
        i.setData(uri);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        startActivity(i);
    }
}
