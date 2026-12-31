package com.officelite.app.util;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/** Wait dialog with a live progress bar, percent and stage text. update() may be called from any thread. */
public final class LoadDialog {
    private final Activity act;
    private final AlertDialog dialog;
    private final ProgressBar bar;
    private final TextView percent, stage;
    private volatile int lastShown = -1;

    public LoadDialog(Activity a, String title, String detail) {
        act = a;
        float d = a.getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * d);
        box.setPadding(pad, (int) (8 * d), pad, (int) (8 * d));
        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        // a spinning circle: it keeps turning because the work happens on another thread
        ProgressBar spin = new ProgressBar(a);
        spin.setIndeterminate(true);
        head.addView(spin, new LinearLayout.LayoutParams((int) (32 * d), (int) (32 * d)));
        TextView name = new TextView(a);
        name.setText(detail);
        name.setTextSize(14);
        name.setPadding((int) (12 * d), 0, 0, 0);
        head.addView(name);
        box.addView(head);
        bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setIndeterminate(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (14 * d);
        box.addView(bar, lp);
        percent = new TextView(a);
        percent.setText("Starting\u2026");
        percent.setTextSize(13);
        percent.setGravity(Gravity.END);
        box.addView(percent);
        stage = new TextView(a);
        stage.setTextSize(12);
        stage.setTextColor(0xFF666666);
        box.addView(stage);
        dialog = new AlertDialog.Builder(a).setTitle(title).setView(box).setCancelable(false).create();
    }

    public void show() {
        if (!act.isFinishing()) dialog.show();
    }

    public void update(final int pct, final String text) {
        if (pct == lastShown && text == null) return;
        lastShown = pct;
        act.runOnUiThread(() -> {
            if (bar.isIndeterminate()) bar.setIndeterminate(false);
            bar.setProgress(pct);
            percent.setText(pct + "%");
            if (text != null) stage.setText(text);
        });
    }

    public void setTitle(String t) {
        dialog.setTitle(t);
    }

    public void indeterminate(String text) {
        bar.setIndeterminate(true);
        percent.setText("");
        stage.setText(text);
    }

    public boolean isShowing() {
        return dialog.isShowing();
    }

    public void dismiss() {
        try {
            if (dialog.isShowing()) dialog.dismiss();
        } catch (RuntimeException ignored) {
        }
    }
}
