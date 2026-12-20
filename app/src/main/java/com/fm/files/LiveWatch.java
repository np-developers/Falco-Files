package com.fm.files;

import android.content.Context;
import android.media.MediaScannerConnection;
import android.os.Environment;
import android.os.FileObserver;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Watches the busy folders of the phone (Download, DCIM, Pictures, Screenshots ...) while Home / Search are on screen.
 * The moment a file appears, changes or disappears the search index is patched for exactly that path (no re-walk),
 * the media database is told about it right away, and every listener of the index repaints.
 */
final class LiveWatch {
    private LiveWatch() { }

    private static final List<FileObserver> OBS = new ArrayList<>();
    private static final java.util.Set<String> WATCHED = new java.util.HashSet<>();
    private static final int MAX_DEPTH = 3, MAX_OBS = 250;   // sub-folders are watched too, capped so inotify is never flooded
    private static final Object LOCK = new Object();         // the lists of observers (never taken by the main thread)
    private static final Object CTRL = new Object();         // start / stop counting (main thread, takes no time)
    private static int users;
    private static boolean running;
    private static final android.os.Handler MAIN = new android.os.Handler(android.os.Looper.getMainLooper());
    private static final java.util.concurrent.ExecutorService WORK = java.util.concurrent.Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(() -> { try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND + android.os.Process.THREAD_PRIORITY_MORE_FAVORABLE); } catch (Throwable ignored) { } r.run(); }, "live-setup"); t.setDaemon(true); return t; });
    private static final Runnable TEARDOWN = () -> WORK.execute(LiveWatch::teardownNow);

    private static final String[] DIRS = {"", "Download", "Downloads", "DCIM", "DCIM/Camera", "DCIM/Screenshots", "Pictures", "Pictures/Screenshots",
            "Movies", "Music", "Documents", "Recordings", "Bluetooth", "Telegram", "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images",
            "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents", "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video"};

    /**
     * Called from onResume of a screen: costs nothing on the main thread. The watchers are created on a worker thread, and
     * when one screen is left for another (card tapped / back to home) they are NOT torn down and rebuilt: they stay a few seconds.
     */
    static void start(Context ctx) {
        final Context app = ctx.getApplicationContext();
        synchronized (CTRL) {
            users++;
            MAIN.removeCallbacks(TEARDOWN);
            if (running) { kick(app); return; }   // back on screen: check at once what changed meanwhile (no waiting for the next round)
            running = true;
        }
        WORK.execute(() -> {
            startPoll(app);
            File root = Environment.getExternalStorageDirectory();
            for (String d : DIRS) watch(app, d.isEmpty() ? root : new File(root, d), d.isEmpty() ? MAX_DEPTH : 0);
        });
    }

    static void stop() {
        synchronized (CTRL) {
            if (--users > 0) return;
            users = 0;
            MAIN.removeCallbacks(TEARDOWN);
            MAIN.postDelayed(TEARDOWN, 8000);   // nobody came back in 8 s: now they go (on the worker thread)
        }
    }

    private static void teardownNow() {
        synchronized (CTRL) { if (users > 0 || !running) return; running = false; }
        stopPoll();
        synchronized (LOCK) {
            for (FileObserver o : OBS) o.stopWatching();
            OBS.clear(); WATCHED.clear();
        }
    }

    /** depth = how many levels below this folder are still followed (the storage root itself is not followed down: it would be the whole phone) */
    @SuppressWarnings("deprecation")
    private static void watch(final Context app, final File dir, final int depth) {
        synchronized (LOCK) { if (!dir.isDirectory() || OBS.size() >= MAX_OBS || !WATCHED.add(dir.getPath())) return; }
        final boolean follow = depth < MAX_DEPTH && !dir.equals(Environment.getExternalStorageDirectory());
        FileObserver o = new FileObserver(dir.getPath(), FileObserver.CREATE | FileObserver.DELETE | FileObserver.MOVED_FROM
                | FileObserver.MOVED_TO | FileObserver.CLOSE_WRITE | FileObserver.DELETE_SELF) {
            @Override public void onEvent(int ev, String name) {
                if (name == null || name.startsWith(".")) return;
                File f = new File(dir, name);
                Utils.touch();
                FileIndex.patch(f.getPath());
                if (follow && (ev & (FileObserver.CREATE | FileObserver.MOVED_TO)) != 0 && f.isDirectory()) {
                    watch(app, f, depth + 1);   // a new folder: watched from now on, and what is already inside it (copied in a moment ago) is added now
                    File[] in = f.listFiles();
                    if (in != null) for (File c : in) FileIndex.patch(c.getPath());
                }
                if ((ev & (FileObserver.CLOSE_WRITE | FileObserver.MOVED_TO)) != 0 && f.isFile()) {
                    try { MediaScannerConnection.scanFile(app, new String[]{f.getPath()}, null, null); } catch (Throwable ignored) { Utils.log(ignored); }   // media lists notice it at once
                }
            }
        };
        o.startWatching();
        synchronized (LOCK) { OBS.add(o); }
        if (follow) {
            File[] kids = dir.listFiles();
            if (kids != null) for (File k : kids) if (k.isDirectory() && !k.getName().startsWith(".")) watch(app, k, depth + 1);
        }
    }

    // ---------------- fallback: FileObserver misses what other apps write on many phones (Android 11+ FUSE), so the folders are also checked
    // every few seconds (a folder's own date changes when a file is added / removed), and the media database tells us the moment it changes ----------------
    private static java.util.concurrent.ScheduledExecutorService poller;
    private static android.database.ContentObserver mediaObs;
    private static final java.util.Map<String, Long> MT = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicBoolean mediaPending = new java.util.concurrent.atomic.AtomicBoolean();

    private static void startPoll(final Context app) {
        synchronized (CTRL) { if (poller != null) return; }
        java.util.concurrent.ScheduledExecutorService pl = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(() -> { try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND + android.os.Process.THREAD_PRIORITY_MORE_FAVORABLE); } catch (Throwable ignored) { } r.run(); }, "live-poll"); t.setDaemon(true); return t; });
        poller = pl;
        pl.scheduleWithFixedDelay(() -> { try { poll(app); } catch (Throwable t) { Utils.log(t); } }, 300, 1000, java.util.concurrent.TimeUnit.MILLISECONDS);   // every second (was 2.5 s)
        final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        mediaObs = new android.database.ContentObserver(main) {
            @Override public void onChange(boolean self) {
                if (!mediaPending.compareAndSet(false, true)) return;
                kick(app);   // the first change of a burst is looked at immediately (was: after 0.7 s) ...
                main.postDelayed(() -> { mediaPending.set(false); kick(app); }, 300);   // ... and once more when the burst settles (the database row may be written a moment later)
            }
        };
        try { app.getContentResolver().registerContentObserver(android.provider.MediaStore.Files.getContentUri("external"), true, mediaObs); } catch (Throwable t) { Utils.log(t); }
        appRef = app;
    }
    private static Context appRef;

    /** looks at the media database and the watched folders right now (on the poll thread) */
    static void kick(final Context app) {
        java.util.concurrent.ScheduledExecutorService p = poller;
        if (p != null) try { p.execute(() -> { try { mediaPoll(app); poll(app); } catch (Throwable t) { Utils.log(t); } }); } catch (Throwable ignored) { }
    }

    private static void stopPoll() {
        if (poller != null) { poller.shutdownNow(); poller = null; }
        if (mediaObs != null && appRef != null) { try { appRef.getContentResolver().unregisterContentObserver(mediaObs); } catch (Throwable ignored) { } }
        mediaObs = null; mediaPending.set(false);   // (MT stays: what changed meanwhile is found by the first check after the return)
    }

    /** a watched folder whose own date changed: what was added / removed in it is patched into the index */
    private static void poll(Context app) {
        java.util.List<String> dirs;
        synchronized (LOCK) { dirs = new ArrayList<>(WATCHED); }
        boolean any = false;
        for (String dp : dirs) {
            File d = new File(dp);
            long m = d.lastModified();
            Long prev = MT.put(dp, m);
            if (prev == null || prev == m) continue;
            File[] kids = d.listFiles();
            if (kids == null) continue;
            final String pre = dp + "/";
            java.util.Map<String, Long> have = new java.util.HashMap<>();
            for (FileIndex.Entry e : FileIndex.get()) if (e.path.startsWith(pre) && e.path.indexOf('/', pre.length()) < 0) have.put(e.path, e.time);
            java.util.Set<String> names = new java.util.HashSet<>();
            for (File k : kids) {
                String n = k.getName(); names.add(n);
                if (n.startsWith(".")) continue;
                Long t = have.get(k.getPath());
                if (t == null || (k.isFile() && Math.abs(k.lastModified() - t) > 1500)) { FileIndex.patch(k.getPath()); any = true; }
                if (t == null && k.isDirectory()) watch(app, k, 1);
            }
            for (String hp : have.keySet()) if (!names.contains(hp.substring(pre.length()))) { FileIndex.patch(hp); any = true; }   // gone
        }
        if (any) Utils.touch();
    }

    /** the newest rows of the media database (any folder, also the unwatched ones) that the index does not know yet */
    private static void mediaPoll(Context app) {
        android.os.Bundle q = new android.os.Bundle();
        q.putInt(android.content.ContentResolver.QUERY_ARG_LIMIT, 40);
        q.putStringArray(android.content.ContentResolver.QUERY_ARG_SORT_COLUMNS, new String[]{android.provider.MediaStore.MediaColumns.DATE_MODIFIED});
        q.putInt(android.content.ContentResolver.QUERY_ARG_SORT_DIRECTION, android.content.ContentResolver.QUERY_SORT_DIRECTION_DESCENDING);
        java.util.List<String> rows = new ArrayList<>();
        try (android.database.Cursor c = app.getContentResolver().query(android.provider.MediaStore.Files.getContentUri("external"),
                new String[]{android.provider.MediaStore.MediaColumns.DATA}, q, null)) {
            while (c != null && c.moveToNext()) {
                String path = c.getString(0);
                if (path == null || path.contains("/.")) continue;
                if (!new File(path).isFile()) continue;
                rows.add(path);
            }
        }
        if (rows.isEmpty()) return;
        // the index time of just these (<= 40) paths: one pass over the index, nothing allocated per entry (before: a 100k-entry map on every media change)
        java.util.Map<String, Long> have = new java.util.HashMap<>();
        for (String p : rows) have.put(p, null);
        for (FileIndex.Entry e : FileIndex.get()) if (have.containsKey(e.path)) have.put(e.path, e.time);
        boolean any = false;
        for (String path : rows) {
            Long t = have.get(path);
            if (t == null || Math.abs(new File(path).lastModified() - t) > 1500) { FileIndex.patch(path); any = true; }
        }
        if (any) Utils.touch();
    }
}
