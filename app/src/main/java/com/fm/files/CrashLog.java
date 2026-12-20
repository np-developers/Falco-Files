package com.fm.files;

import android.content.Context;
import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * When the app crashes (or a screen catches an error) the full error text is saved in
 * Downloads/FileManager_crash_log.txt (newest at the bottom) - send that file to find the bug.
 * Only sets a handler at start; nothing is written unless an error really happens.
 */
final class CrashLog {
    private CrashLog() { }
    static final String NAME = "FileManager_crash_log.txt";

    static void install(final Context app) {
        final Thread.UncaughtExceptionHandler old = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            write(app, "CRASH in thread " + t.getName(), e);
            if (old != null) old.uncaughtException(t, e);
        });
    }

    static synchronized void write(Context c, String where, Throwable e) {
        try {
            StringWriter sw = new StringWriter();
            PrintWriter pw = new PrintWriter(sw);
            pw.println("==== " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()) + "  " + where);
            pw.println("Android " + android.os.Build.VERSION.RELEASE + " (API " + android.os.Build.VERSION.SDK_INT + "), " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL);
            e.printStackTrace(pw);
            pw.println();
            pw.flush();
            String text = sw.toString();
            File[] targets = {new File(Utils.downloads(), NAME), new File(c.getExternalFilesDir(null), NAME)};
            for (File f : targets) {
                try {
                    if (f.getParentFile() != null) f.getParentFile().mkdirs();
                    try (FileWriter w = new FileWriter(f, true)) { w.write(text); }
                    break;   // saved in the first place that works
                } catch (Throwable ignored) { }
            }
        } catch (Throwable ignored) { }
    }
}
