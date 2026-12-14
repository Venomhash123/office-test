package com.officelite.app.util;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Small list of recently opened or saved files, kept in SharedPreferences. */
public final class RecentFiles {

    public static final class Item {
        public final String uri;
        public final String name;
        public final long time;

        Item(String uri, String name, long time) {
            this.uri = uri;
            this.name = name;
            this.time = time;
        }
    }

    private static final String PREFS = "recent_files";
    private static final String KEY = "list";
    private static final int MAX = 12;

    private RecentFiles() {
    }

    public static List<Item> list(Context ctx) {
        List<Item> out = new ArrayList<>();
        try {
            String raw = prefs(ctx).getString(KEY, "[]");
            JSONArray a = new JSONArray(raw);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new Item(o.getString("u"), o.getString("n"), o.optLong("t")));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static void add(Context ctx, Uri uri, String displayName) {
        if (uri == null) return;
        try {
            ctx.getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Exception ignored) {
            // not every provider offers persistable permissions
        }
        try {
            List<Item> items = list(ctx);
            String key = uri.toString();
            JSONArray a = new JSONArray();
            JSONObject first = new JSONObject();
            first.put("u", key);
            first.put("n", displayName);
            first.put("t", System.currentTimeMillis());
            a.put(first);
            for (Item it : items) {
                if (a.length() >= MAX) break;
                if (it.uri.equals(key)) continue;
                JSONObject o = new JSONObject();
                o.put("u", it.uri);
                o.put("n", it.name);
                o.put("t", it.time);
                a.put(o);
            }
            prefs(ctx).edit().putString(KEY, a.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public static void remove(Context ctx, String uri) {
        try {
            JSONArray a = new JSONArray();
            for (Item it : list(ctx)) {
                if (it.uri.equals(uri)) continue;
                JSONObject o = new JSONObject();
                o.put("u", it.uri);
                o.put("n", it.name);
                o.put("t", it.time);
                a.put(o);
            }
            prefs(ctx).edit().putString(KEY, a.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public static void clear(Context ctx) {
        prefs(ctx).edit().remove(KEY).apply();
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
