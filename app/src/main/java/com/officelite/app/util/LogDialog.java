package com.officelite.app.util;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Shows the on-device log with Copy / Share / Clear. */
public final class LogDialog {
    private LogDialog() {
    }

    public static void show(final Activity a) {
        String text = AppLog.read();
        if (text.isEmpty()) text = "(log is empty)";
        final String shown = text.length() > 60000 ? text.substring(text.length() - 60000) : text;
        TextView tv = new TextView(a);
        tv.setText(shown);
        tv.setTextSize(11);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextIsSelectable(true);
        int p = (int) (10 * a.getResources().getDisplayMetrics().density);
        tv.setPadding(p, p, p, p);
        final ScrollView sv = new ScrollView(a);
        sv.addView(tv);
        AlertDialog d = new AlertDialog.Builder(a).setTitle("App log").setView(sv)
                .setPositiveButton("Share", (x, w) -> {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType("text/plain");
                    i.putExtra(Intent.EXTRA_SUBJECT, "OfficeLite log");
                    i.putExtra(Intent.EXTRA_TEXT, shown);
                    a.startActivity(Intent.createChooser(i, "Share log"));
                })
                .setNeutralButton("Copy", (x, w) -> {
                    ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("OfficeLite log", shown));
                    Toast.makeText(a, "Log copied", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Clear", (x, w) -> {
                    AppLog.clear();
                    Toast.makeText(a, "Log cleared", Toast.LENGTH_SHORT).show();
                }).create();
        d.show();
        sv.post(() -> sv.fullScroll(ScrollView.FOCUS_DOWN));
    }

    /** At start-up: if the app crashed last time, offer to look at the report. */
    public static void offerCrashReport(final Activity a) {
        if (!AppLog.takeCrashFlag()) return;
        new AlertDialog.Builder(a).setTitle("App closed unexpectedly last time")
                .setMessage("The error was saved in the log. Open it to see or share what happened.")
                .setPositiveButton("Show log", (x, w) -> show(a)).setNegativeButton("Later", null).show();
    }
}
