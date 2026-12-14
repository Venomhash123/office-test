package com.officelite.app.util;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.util.Locale;

public final class FileUtil {

    public static final String XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    public static final String DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    public static final String PPTX_MIME = "application/vnd.openxmlformats-officedocument.presentationml.presentation";

    public enum Kind { SHEET, DOC, SLIDES, UNKNOWN }

    private FileUtil() {
    }

    public static String displayName(Context ctx, Uri uri) {
        String name = null;
        if ("content".equals(uri.getScheme())) {
            Cursor c = null;
            try {
                c = ctx.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
                if (c != null && c.moveToFirst()) name = c.getString(0);
            } catch (Exception ignored) {
                // fall back to the path segment
            } finally {
                if (c != null) c.close();
            }
        }
        if (name == null) name = uri.getLastPathSegment();
        return name == null ? "" : name;
    }

    public static Kind kindOf(String name, String mime) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".xlsx") || n.endsWith(".xlsm") || XLSX_MIME.equals(mime)) return Kind.SHEET;
        if (n.endsWith(".docx") || DOCX_MIME.equals(mime)) return Kind.DOC;
        if (n.endsWith(".pptx") || PPTX_MIME.equals(mime)) return Kind.SLIDES;
        return Kind.UNKNOWN;
    }

    /** File name without its extension. */
    public static String baseName(String name) {
        if (name == null || name.isEmpty()) return "Untitled";
        int dot = name.lastIndexOf('.');
        String b = dot > 0 ? name.substring(0, dot) : name;
        return b.isEmpty() ? "Untitled" : b;
    }
}
