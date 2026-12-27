package com.officelite.app.util;

import android.content.Context;

import java.io.File;

/** Location of the auto-saved draft for each app, used to recover work after a crash or a killed process. */
public final class Draft {

    private Draft() {
    }

    /** Crash-recovery drafts are off unless the person turns them on (no automatic saving by default). */
    public static boolean enabled(Context ctx) {
        return ctx.getSharedPreferences("officelite", Context.MODE_PRIVATE).getBoolean("draft_recovery", false);
    }

    public static void setEnabled(Context ctx, boolean on) {
        ctx.getSharedPreferences("officelite", Context.MODE_PRIVATE).edit().putBoolean("draft_recovery", on).apply();
        if (!on) {
            delete(ctx, "sheet");
            delete(ctx, "word");
            delete(ctx, "slides");
        }
    }

    public static File file(Context ctx, String kind) {
        File dir = new File(ctx.getFilesDir(), "drafts");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, kind + ".draft");
    }

    public static boolean exists(Context ctx, String kind) {
        File f = file(ctx, kind);
        return f.exists() && f.length() > 0;
    }

    public static void delete(Context ctx, String kind) {
        File f = file(ctx, kind);
        if (f.exists()) f.delete();
    }
}
