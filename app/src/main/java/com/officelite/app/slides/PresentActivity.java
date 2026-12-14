package com.officelite.app.slides;

import android.os.Bundle;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.officelite.app.R;
import com.officelite.app.core.Deck;

public class PresentActivity extends AppCompatActivity {

    private SlideView view;
    private Deck deck;
    private int index;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        deck = DeckHolder.deck;
        if (deck == null || deck.slides.isEmpty()) {
            finish();
            return;
        }
        index = Math.max(0, Math.min(deck.slides.size() - 1, DeckHolder.index));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_present);
        view = findViewById(R.id.slideView);
        show();

        final GestureDetector gd = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                if (e.getX() < view.getWidth() / 3f) go(-1);
                else go(1);
                return true;
            }
        });
        view.setOnTouchListener((v, ev) -> gd.onTouchEvent(ev));
    }

    private void go(int delta) {
        int n = index + delta;
        if (n >= deck.slides.size()) {
            Toast.makeText(this, "End of presentation. Tap back to exit.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (n < 0) return;
        index = n;
        DeckHolder.index = n;
        show();
    }

    private void show() {
        view.setSlide(deck.slides.get(index));
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }
}
