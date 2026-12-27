package com.officelite.app.util;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * A WPS / MS Office style ribbon: a row of tabs (Home, Insert, ...) and, under it, a
 * horizontally scrolling strip of buttons for the selected tab. Built in code so every
 * editor screen can share it.
 */
public final class Ribbon {

    public final class Page {
        private final LinearLayout row;
        private final String title;

        private Page(LinearLayout row, String title) {
            this.row = row;
            this.title = title;
        }

        public Button button(String label, Runnable action) {
            Button b = new Button(ctx, null, android.R.attr.borderlessButtonStyle);
            b.setText(label);
            b.setAllCaps(false);
            b.setTextSize(13);
            b.setTextColor(Color.rgb(32, 33, 36));
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            b.setPadding(dp(10), 0, dp(10), 0);
            b.setOnClickListener(v -> {
                if (guard == null || guard.test(title, label)) {
                    if (before != null) before.accept(label);
                    action.run();
                }
            });
            row.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)));
            return b;
        }

        public Button styledButton(String label, int typefaceStyle, Runnable action) {
            Button b = button(label, action);
            b.setTypeface(b.getTypeface(), typefaceStyle);
            return b;
        }

        public TextView label(String text) {
            TextView t = new TextView(ctx);
            t.setText(text);
            t.setTextSize(13);
            t.setGravity(Gravity.CENTER);
            t.setTextColor(Color.rgb(32, 33, 36));
            t.setPadding(dp(6), 0, dp(6), 0);
            row.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
            return t;
        }

        public void separator() {
            View v = new View(ctx);
            v.setBackgroundColor(Color.rgb(218, 220, 224));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(1), dp(26));
            lp.gravity = Gravity.CENTER_VERTICAL;
            lp.setMargins(dp(4), 0, dp(4), 0);
            row.addView(v, lp);
        }
    }

    private java.util.function.BiPredicate<String, String> guard;
    private java.util.function.Consumer<String> before;

    /** Runs right before every allowed button action (used for automatic undo checkpoints). */
    public void setBefore(java.util.function.Consumer<String> r) {
        before = r;
    }

    /** Called with (page title, button label) before every button action; returning false cancels the action. */
    public void setGuard(java.util.function.BiPredicate<String, String> g) {
        guard = g;
    }

    private final Context ctx;
    private final LinearLayout tabsRow;
    private final FrameLayout host;
    private final int accent;
    private final List<TextView> tabs = new ArrayList<>();
    private final List<View> pages = new ArrayList<>();
    private int selected = -1;

    public Ribbon(Context ctx, LinearLayout tabsRow, FrameLayout host, int accentColor) {
        this.ctx = ctx;
        this.tabsRow = tabsRow;
        this.host = host;
        this.accent = accentColor;
    }

    private int dp(int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    public Page page(String title) {
        final int index = pages.size();
        TextView tab = new TextView(ctx);
        tab.setText(title);
        tab.setTextSize(13);
        tab.setSingleLine(true);
        tab.setGravity(Gravity.CENTER);
        tab.setPadding(dp(12), dp(7), dp(12), dp(7));
        tab.setOnClickListener(v -> show(index));
        boolean scrolling = tabsRow.getParent() instanceof HorizontalScrollView;
        tabsRow.addView(tab, scrolling ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                : new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tabs.add(tab);

        HorizontalScrollView scroll = new HorizontalScrollView(ctx);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        scroll.addView(row, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        scroll.setVisibility(View.GONE);
        host.addView(scroll, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        pages.add(scroll);

        if (selected < 0) show(0);
        else restyle();
        return new Page(row, title);
    }

    public void show(int index) {
        if (index < 0 || index >= pages.size()) return;
        selected = index;
        for (int i = 0; i < pages.size(); i++) {
            pages.get(i).setVisibility(i == index ? View.VISIBLE : View.GONE);
        }
        restyle();
    }

    private void restyle() {
        for (int i = 0; i < tabs.size(); i++) {
            TextView t = tabs.get(i);
            boolean on = i == selected;
            t.setTextColor(on ? accent : Color.rgb(95, 99, 104));
            t.setTypeface(null, on ? Typeface.BOLD : Typeface.NORMAL);
            t.setBackgroundColor(on ? Color.rgb(248, 249, 250) : Color.rgb(232, 234, 237));
        }
    }
}
