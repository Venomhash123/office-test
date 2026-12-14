package com.officelite.app.util;

import android.content.Context;

import java.io.File;

/** Location of the auto-saved draft for each app, used to recover work after a crash or a killed process. */
public final class Draft {

    private Draft() {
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
