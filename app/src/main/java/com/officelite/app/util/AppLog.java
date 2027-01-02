package com.officelite.app.util;

import android.content.Context;
import android.os.Build;
import android.os.Debug;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Small on-device log: breadcrumbs, caught errors and crash reports. Kept in a private file, shown from the menu. */
public final class AppLog {
    private static final long MAX = 160 * 1024;
    private static File file, crashFlag;
    private static String versionName = "?";
    private static final SimpleDateFormat FMT = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US);

    private AppLog() {
    }

    /** Call once from Application.onCreate: opens the log and installs the crash recorder. */
    public static synchronized void init(Context ctx) {
        if (file != null) return;
        Context app = ctx.getApplicationContext();
        file = new File(app.getFilesDir(), "officelite.log");
        crashFlag = new File(app.getFilesDir(), "crashed.flag");
        try {
            versionName = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                append("CRASH", "thread " + t.getName() + "\n" + trace(e));
                new FileOutputStream(crashFlag).close();
            } catch (Throwable ignored) {
            }
            if (prev != null) prev.uncaughtException(t, e);
        });
        i("app", "start v" + versionName + " android " + Build.VERSION.RELEASE + " (" + Build.VERSION.SDK_INT + ") "
                + Build.MANUFACTURER + " " + Build.MODEL + " heapLimit=" + Runtime.getRuntime().maxMemory() / 1048576 + "MB");
    }

    private static volatile int visibleScreens;

    public static void screenStarted(boolean started) {
        visibleScreens = Math.max(0, visibleScreens + (started ? 1 : -1));
    }

    /**
     * Writes a line whenever the screen is stuck for more than 1.5 s, with the code the main thread was in.
     * Works in every part of the app.
     */
    public static void watchForHangs() {
        final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        Thread t = new Thread(() -> {
            final java.util.concurrent.atomic.AtomicBoolean answered = new java.util.concurrent.atomic.AtomicBoolean();
            while (true) {
                try {
                    Thread.sleep(700);
                    if (visibleScreens == 0) continue;
                    answered.set(false);
                    long from = android.os.SystemClock.uptimeMillis();
                    main.post(() -> answered.set(true));
                    Thread.sleep(1500);
                    if (answered.get()) continue;
                    StringBuilder where = new StringBuilder();
                    StackTraceElement[] st = android.os.Looper.getMainLooper().getThread().getStackTrace();
                    for (int k = 0; k < Math.min(8, st.length); k++) where.append("\n    at ").append(st[k]);
                    // further down: only the app's own methods, which show who started the work
                    int more = 0;
                    String last = "";
                    for (int k = 8; k < st.length && more < 16; k++) {
                        String m = st[k].getClassName() + "." + st[k].getMethodName();
                        if (!m.startsWith("com.officelite") || m.equals(last) || m.endsWith("FormulaEngine.eval") || m.endsWith("FormulaEngine.call")) continue;
                        last = m;
                        where.append("\n    .. ").append(st[k]);
                        more++;
                    }
                    append("W", "hang: screen stuck for over 1.5 s " + mem() + where);
                    while (!answered.get()) Thread.sleep(200);
                    append("W", "hang: ended after " + (android.os.SystemClock.uptimeMillis() - from) + " ms");
                } catch (InterruptedException e) {
                    return;
                } catch (Throwable ignored) {
                }
            }
        }, "hang-watch");
        t.setDaemon(true);
        t.start();
    }

    public static void i(String tag, String msg) {
        append("I", tag + ": " + msg);
    }

    public static void e(String tag, String msg, Throwable t) {
        append("ERROR", tag + ": " + msg + (t == null ? "" : "\n" + trace(t)));
    }

    /** One-line memory snapshot, handy next to slow or failing steps. */
    public static String mem() {
        Runtime rt = Runtime.getRuntime();
        return "heap " + (rt.totalMemory() - rt.freeMemory()) / 1048576 + "/" + rt.maxMemory() / 1048576 + "MB native "
                + Debug.getNativeHeapAllocatedSize() / 1048576 + "MB";
    }

    public static String trace(Throwable t) {
        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        return sw.toString();
    }

    private static synchronized void append(String level, String msg) {
        if (file == null) return;
        try {
            if (file.length() > MAX) trim();
            try (FileOutputStream out = new FileOutputStream(file, true)) {
                String line;
                synchronized (FMT) {
                    line = FMT.format(new Date()) + " " + level + " " + msg + "\n";
                }
                out.write(line.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {
        }
    }

    private static void trim() throws Exception {
        String all = read();
        String keep = all.substring(all.length() / 2);
        int nl = keep.indexOf('\n');
        if (nl >= 0) keep = keep.substring(nl + 1);
        try (FileOutputStream out = new FileOutputStream(file, false)) {
            out.write(keep.getBytes(StandardCharsets.UTF_8));
        }
    }

    public static synchronized String read() {
        if (file == null || !file.exists()) return "";
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] b = new byte[(int) file.length()];
            int n = 0;
            while (n < b.length) {
                int k = in.read(b, n, b.length - n);
                if (k < 0) break;
                n += k;
            }
            return new String(b, 0, n, StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "(log unreadable: " + t + ")";
        }
    }

    public static synchronized void clear() {
        if (file != null) file.delete();
        if (crashFlag != null) crashFlag.delete();
    }

    /** True once after a crash; the flag is reset by the call. */
    public static synchronized boolean takeCrashFlag() {
        if (crashFlag == null || !crashFlag.exists()) return false;
        crashFlag.delete();
        return true;
    }
}
