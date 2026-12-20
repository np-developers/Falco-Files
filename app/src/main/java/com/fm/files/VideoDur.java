package com.fm.files;

import android.content.Context;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.View;
import android.widget.TextView;
import java.io.File;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The length of a video (4:07, 1:02:15) shown as a small white-on-black-glass label in the tile's bottom-left corner.
 * The length comes from the MediaStore.Video DURATION column (one query for all videos, as the Android docs show);
 * only a video that MediaStore does not know yet is read with MediaMetadataRetriever. Nothing is saved to disk.
 */
final class VideoDur {
    private VideoDur() { }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService EX = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(() -> { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run(); }, "video-len");
        t.setDaemon(true);
        return t;
    });
    private static volatile Context app;
    /** path -> length in ms (-1 = could not be read) */
    private static final ConcurrentHashMap<String, Long> BY_PATH = new ConcurrentHashMap<>();
    private static volatile boolean loaded;

    /** only remembers the context: nothing is read while the app opens */
    static void init(Context c) { app = c.getApplicationContext(); }

    /** the file changed / was removed: its length is read again when needed */
    static void invalidate(String path) { if (path != null) BY_PATH.remove(path); }

    static String fmt(long ms) {
        long s = (ms + 500) / 1000;
        long h = s / 3600, m = (s % 3600) / 60, x = s % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, x) : String.format(Locale.US, "%d:%02d", m, x);
    }

    /** hides the label (not a video / tile reused) */
    static void hide(TextView tv) {
        if (tv == null) return;
        tv.setTag(null);
        if (tv.getVisibility() != View.GONE) tv.setVisibility(View.GONE);
    }

    /** shows the length of this video in tv; hidden until it is known */
    static void into(final TextView tv, final File f) {
        if (tv == null) return;
        final String path = f.getAbsolutePath();
        tv.setTag(path);
        Long d = BY_PATH.get(path);
        if (d != null) { show(tv, d, false); return; }
        if (tv.getVisibility() != View.GONE) tv.setVisibility(View.GONE);
        EX.execute(() -> {
            if (!path.equals(tv.getTag())) return;   // recycled while waiting: nothing to read
            loadAll();
            Long ms = BY_PATH.get(path);
            if (ms == null) { ms = read(f); BY_PATH.put(path, ms); }   // not in MediaStore (yet): the file itself
            final long v = ms;
            MAIN.post(() -> { if (path.equals(tv.getTag())) show(tv, v, true); });
        });
    }

    /** one MediaStore query for the length of every video */
    private static synchronized void loadAll() {
        if (loaded) return;
        Context c = app;
        if (c == null) return;
        loaded = true;
        try (Cursor cur = c.getContentResolver().query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                new String[]{MediaStore.Video.Media.DATA, MediaStore.Video.Media.DURATION}, null, null, null)) {
            if (cur == null) return;
            int pi = cur.getColumnIndexOrThrow(MediaStore.Video.Media.DATA), di = cur.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION);
            while (cur.moveToNext()) {
                String p = cur.getString(pi);
                if (p == null || cur.isNull(di)) continue;
                long ms = cur.getLong(di);
                if (ms > 0) BY_PATH.putIfAbsent(p, ms);
            }
        } catch (Throwable e) { Utils.log(e); }
    }

    private static void show(TextView tv, long ms, boolean fade) {
        if (ms <= 0) { if (tv.getVisibility() != View.GONE) tv.setVisibility(View.GONE); return; }
        tv.setText(fmt(ms));
        tv.animate().cancel();
        if (fade) { tv.setAlpha(0f); tv.setVisibility(View.VISIBLE); tv.animate().alpha(1f).setDuration(160).setInterpolator(Motion.SOFT).start(); }
        else { tv.setAlpha(1f); tv.setVisibility(View.VISIBLE); }
    }

    private static long read(File f) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(f.getAbsolutePath());
            String s = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            return s == null ? -1 : Long.parseLong(s);
        } catch (Exception e) {
            return -1;
        } finally {
            try { r.release(); } catch (Exception ignored) { Utils.log(ignored); }
        }
    }
}
