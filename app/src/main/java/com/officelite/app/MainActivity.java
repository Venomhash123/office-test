package com.officelite.app;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Button;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.officelite.app.sheet.SheetActivity;
import com.officelite.app.slides.SlidesActivity;
import com.officelite.app.util.FileUtil;
import com.officelite.app.word.WordActivity;

public class MainActivity extends AppCompatActivity {

    private final ActivityResultLauncher<String> openLauncher =
            registerForActivityResult(new ActivityResultContracts.GetContent(), this::onPicked);

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Intent in = getIntent();
        if (in != null && Intent.ACTION_VIEW.equals(in.getAction()) && in.getData() != null) {
            route(in.getData());
            finish();
            return;
        }

        setContentView(R.layout.activity_main);
        Button newSheet = findViewById(R.id.btnNewSheet);
        Button newDoc = findViewById(R.id.btnNewDoc);
        Button newSlides = findViewById(R.id.btnNewSlides);
        Button open = findViewById(R.id.btnOpen);

        newSheet.setOnClickListener(v -> startActivity(new Intent(this, SheetActivity.class)));
        newDoc.setOnClickListener(v -> startActivity(new Intent(this, WordActivity.class)));
        newSlides.setOnClickListener(v -> startActivity(new Intent(this, SlidesActivity.class)));
        open.setOnClickListener(v -> openLauncher.launch("*/*"));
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
                        "Unsupported file. Open .xlsx, .docx or .pptx files (older .xls/.doc/.ppt: re-save in the new format first).",
                        Toast.LENGTH_LONG).show();
                return;
        }
        Intent i = new Intent(this, target);
        i.setData(uri);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(i);
    }
}
