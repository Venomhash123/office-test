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
        if (com.officelite.app.core.SheetFormats.isSpreadsheetName(n) || XLSX_MIME.equals(mime) || isSheetMime(mime)) return Kind.SHEET;
        if (isWordName(n) || DOCX_MIME.equals(mime) || isDocMime(mime)) return Kind.DOC;
        if (n.endsWith(".pptx") || PPTX_MIME.equals(mime)) return Kind.SLIDES;
        return Kind.UNKNOWN;
    }

    private static boolean isWordName(String n) {
        int dot = n.lastIndexOf('.');
        if (dot < 0) return false;
        String e = n.substring(dot + 1);
        for (String x : com.officelite.app.core.WordFormats.EXTENSIONS) if (x.equals(e)) return true;
        return false;
    }

    /** MIME types of the other Word package formats (docm, dotx, dotm). */
    private static boolean isDocMime(String m) {
        return m != null && (m.equals("application/vnd.ms-word.document.macroEnabled.12") || m.equals("application/vnd.ms-word.template.macroEnabled.12")
                || m.equals("application/vnd.openxmlformats-officedocument.wordprocessingml.template")
                || m.equals("application/msword") || m.equals("application/rtf") || m.equals("text/rtf") || m.equals("application/vnd.oasis.opendocument.text")
                || m.equals("application/vnd.oasis.opendocument.text-template") || m.equals("application/epub+zip") || m.equals("application/pdf")
                || m.equals("message/rfc822") || m.equals("multipart/related") || m.equals("text/plain") || m.equals("text/html") || m.equals("application/xhtml+xml"));
    }

    /** MIME types of the other spreadsheet formats (xls, xlsb, xlsm, templates, ods, csv, tsv). */
    private static boolean isSheetMime(String m) {
        if (m == null) return false;
        return m.equals("application/vnd.ms-excel") || m.startsWith("application/vnd.ms-excel.")
                || m.equals("application/vnd.oasis.opendocument.spreadsheet")
                || m.equals("application/vnd.openxmlformats-officedocument.spreadsheetml.template")
                || m.equals("text/csv") || m.equals("text/comma-separated-values") || m.equals("text/tab-separated-values");
    }

    /** File name without its extension. */
    public static String baseName(String name) {
        if (name == null || name.isEmpty()) return "Untitled";
        int dot = name.lastIndexOf('.');
        String b = dot > 0 ? name.substring(0, dot) : name;
        return b.isEmpty() ? "Untitled" : b;
    }
}
