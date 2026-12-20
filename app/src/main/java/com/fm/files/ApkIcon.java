package com.fm.files;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;
import java.io.File;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The real icon of an .apk file lying in storage (read from the package itself), cached; no custom "apk" artwork. */
final class ApkIcon {
    private ApkIcon() {}

    private static final LruCache<String, Drawable.ConstantState> cache = new LruCache<>(150);
    private static final Set<String> none = Collections.synchronizedSet(new HashSet<String>());
    private static final ExecutorService ex = Executors.newFixedThreadPool(2);
    private static final Handler main = new Handler(Looper.getMainLooper());

    static boolean is(FileItem it) { return it != null && !it.dir && it.pkg == null && it.file != null && Utils.isApk(it.name); }

    /** path -> cache key, learned on the helper thread: the UI thread finds a known apk's icon without asking the disk for its date + size */
    private static final java.util.concurrent.ConcurrentHashMap<String, String> KEYS = new java.util.concurrent.ConcurrentHashMap<>();

    private static String key(File f) { return f.getAbsolutePath() + "|" + f.lastModified() + "|" + f.length(); }   // two disk calls: never on the UI thread

    /** cached icon, or null (not loaded yet / the file has none) */
    static Drawable cached(Context c, File f) {
        String k = KEYS.get(f.getAbsolutePath());
        Drawable.ConstantState s = k == null ? null : cache.get(k);
        return s == null ? null : s.newDrawable(c.getResources()).mutate();
    }

    interface Done { void run(Drawable d); }

    /** loads off the main thread; calls back on the main thread with the icon (null if the apk has none / is broken) */
    static void load(Context c, File f, Done done) {
        final Context app = c.getApplicationContext();
        final String path = f.getAbsolutePath();
        final String k0 = KEYS.get(path);
        if (k0 != null) {   // an apk seen before: answered at once
            Drawable.ConstantState s = cache.get(k0);
            if (s != null) { done.run(s.newDrawable(app.getResources()).mutate()); return; }
            if (none.contains(k0)) { done.run(null); return; }
        }
        ex.execute(() -> {
            final String k = key(f);   // date + size are read here, on the helper thread
            KEYS.put(path, k);
            Drawable d = null;
            Drawable.ConstantState have = cache.get(k);
            if (have != null) d = have.newDrawable(app.getResources()).mutate();
            else if (!none.contains(k)) {
                try {
                    PackageManager pm = app.getPackageManager();
                    PackageInfo pi = pm.getPackageArchiveInfo(f.getAbsolutePath(), 0);
                    if (pi != null && pi.applicationInfo != null) {
                        ApplicationInfo ai = pi.applicationInfo;
                        ai.sourceDir = f.getAbsolutePath(); ai.publicSourceDir = f.getAbsolutePath();
                        d = ai.loadIcon(pm);
                        if (d != null) d = Utils.appIcon(app, d, 192);   // same look as an installed app: white behind it when it has no background, rounded corners
                    }
                } catch (Throwable ignored) { Utils.log(ignored); }
                if (d != null && d.getConstantState() != null) cache.put(k, d.getConstantState()); else if (d == null) none.add(k);
            }
            final Drawable res = d;
            main.post(() -> done.run(res));
        });
    }

    /** puts the icon into iv (keeps whatever is there until it arrives); fallback = the apk is not readable */
    static void into(ImageView iv, FileItem it, Runnable onIcon, Runnable fallback) {
        final String tag = it.file.getAbsolutePath();
        iv.setTag(R.id.thumb, tag);
        load(iv.getContext(), it.file, d -> {
            if (!tag.equals(iv.getTag(R.id.thumb))) return;
            if (d != null) { iv.setImageTintList(null); iv.setImageDrawable(d); if (onIcon != null) onIcon.run(); }
            else if (fallback != null) fallback.run();
        });
    }
}
