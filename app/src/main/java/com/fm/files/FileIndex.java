package com.fm.files;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import java.io.*;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * In-memory index of every file on the phone. Built once in the background (and cached on disk),
 * so search just filters an array - no storage walk per keystroke, no loading spinner.
 */
final class FileIndex {
    static final class Entry {
        final String path, name, lname;
        final boolean dir;
        final long size, time;
        Entry(String path, String name, boolean dir, long size, long time) {
            this.path = path; this.name = name; this.dir = dir; this.size = size; this.time = time;
            String l = name.toLowerCase(Locale.ROOT);
            this.lname = l.equals(name) ? name : l;
        }
    }

    private static final int VERSION = 3;
    private static final long STALE_MS = 90_000;

    private static volatile Entry[] snap = new Entry[0];
    private static volatile boolean ready;
    private static volatile long builtAt;
    private static final AtomicBoolean building = new AtomicBoolean();
    private static volatile boolean dirty;
    private static final ExecutorService ex = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(() -> { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND + android.os.Process.THREAD_PRIORITY_MORE_FAVORABLE); r.run(); }, "file-index");   // loading / walking 100k files must never take the CPU of the screen being drawn
        t.setDaemon(true); return t;
    });
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    private FileIndex() { }

    static boolean isReady() { return ready; }
    /** true once the index was really built in this run (before that it is the saved copy of last time: counts could still change) */
    static boolean isFresh() { return builtAt > 0; }
    static Entry[] get() { return snap; }
    static void addListener(Runnable r) { listeners.add(r); }
    static void removeListener(Runnable r) { listeners.remove(r); }

    /** start (or refresh) the index. Cheap to call often: it only rebuilds when stale or forced. */
    static void ensure(Context ctx, boolean force) {
        final Context app = ctx.getApplicationContext();
        if (!force && ready && System.currentTimeMillis() - builtAt < STALE_MS) return;
        if (!building.compareAndSet(false, true)) { if (force) dirty = true; return; }
        ex.execute(() -> {
            try {
                if (!ready) {
                    Entry[] cached = loadCache(app);
                    if (cached != null) { snap = cached; ready = true; builtAt = 0; fire(); }
                }
                do {
                    dirty = false;
                    Entry[] fresh = build(app);
                    if (fresh != null) {
                        snap = fresh; ready = true; builtAt = System.currentTimeMillis();
                        saveCache(app, fresh);
                        fire();
                    }
                } while (dirty);
            } catch (Throwable ignored) {
            } finally { building.set(false); }
        });
    }

    // ---------------- instant patching: a changed file shows up in search / Recent at once, without a full re-walk ----------------
    private static final java.util.Set<String> patchQ = java.util.Collections.synchronizedSet(new java.util.LinkedHashSet<String>());
    private static final java.util.concurrent.atomic.AtomicBoolean patchPending = new java.util.concurrent.atomic.AtomicBoolean();

    /** a file / folder was created, changed or removed: the index is fixed for exactly that path (and its parent folder's date) */
    static void patch(String path) {
        if (path == null || !ready) return;
        VideoDur.invalidate(path);   // a changed video gets its length read again (thumbnails: Glide's signature is the file's last-modified time)
        patchQ.add(path);
        if (!patchPending.compareAndSet(false, true)) return;
        ex.execute(() -> {
            try { Thread.sleep(8); } catch (InterruptedException ignored) { }   // events of one burst (a copy, a download) are applied together
            patchPending.set(false);
            java.util.List<String> ps;
            synchronized (patchQ) { ps = new ArrayList<>(patchQ); patchQ.clear(); }
            if (ps.isEmpty()) return;
            try { applyPatch(ps); } catch (Throwable ignored) { Utils.log(ignored); }
        });
    }

    private static void applyPatch(java.util.List<String> ps) {
        java.util.Map<String, Entry> now = new HashMap<>();   // path -> fresh entry (null = gone)
        java.util.Set<String> gone = new HashSet<>();
        for (String p : ps) {
            File f = new File(p);
            java.util.List<File> targets = new ArrayList<>();
            targets.add(f);
            File par = f.getParentFile();
            if (par != null) targets.add(par);   // its date changed too
            for (File t : targets) {
                String tp = t.getPath();
                if (now.containsKey(tp) || gone.contains(tp)) continue;
                String n = t.getName();
                if (n.startsWith(".") || tp.contains("/.")) { continue; }
                if (t.exists()) now.put(tp, new Entry(tp, n, t.isDirectory(), t.isDirectory() ? 0 : t.length(), t.lastModified()));
                else gone.add(tp);
            }
        }
        Entry[] cur = snap;
        ArrayList<Entry> out = new ArrayList<>(cur.length + now.size());
        for (Entry e : cur) {
            if (now.containsKey(e.path)) continue;
            if (!gone.isEmpty() && isGone(gone, e.path)) continue;
            out.add(e);
        }
        out.addAll(now.values());
        snap = out.toArray(new Entry[0]);
        fire();
    }

    /** the path or any folder above it was removed (one hash lookup per folder level instead of a loop over every removed path) */
    private static boolean isGone(java.util.Set<String> gone, String p) {
        if (gone.contains(p)) return true;
        for (int i = p.lastIndexOf('/'); i > 0; i = p.lastIndexOf('/', i - 1)) if (gone.contains(p.substring(0, i))) return true;
        return false;
    }

    private static void fire() {
        main.post(() -> { for (Runnable r : listeners) r.run(); });
    }

    // ---------------- build ----------------
    private static Entry[] build(Context ctx) {
        final ArrayList<Entry> out = new ArrayList<>(snap.length > 0 ? snap.length + 1024 : 50_000);
        for (Utils.Vol v : Utils.volumes(ctx)) {
            final Path root = v.dir.toPath();
            try {
                Files.walkFileTree(root, EnumSet.noneOf(FileVisitOption.class), Integer.MAX_VALUE, new SimpleFileVisitor<Path>() {
                    @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a) {
                        if (dir.equals(root)) return FileVisitResult.CONTINUE;
                        String n = String.valueOf(dir.getFileName());
                        if (n.startsWith(".")) return FileVisitResult.SKIP_SUBTREE;
                        Path par = dir.getParent();
                        // app-private data (Android/data, Android/obb) is skipped; Android/media (WhatsApp, Telegram ...) is searchable
                        if (par != null && root.equals(par.getParent()) && "Android".equals(String.valueOf(par.getFileName()))
                                && !n.equals("media")) return FileVisitResult.SKIP_SUBTREE;
                        out.add(new Entry(dir.toString(), n, true, 0, a.lastModifiedTime().toMillis()));
                        return FileVisitResult.CONTINUE;
                    }
                    @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) {
                        String n = String.valueOf(f.getFileName());
                        if (n.startsWith(".")) return FileVisitResult.CONTINUE;
                        out.add(new Entry(f.toString(), n, false, a.size(), a.lastModifiedTime().toMillis()));
                        return FileVisitResult.CONTINUE;
                    }
                    @Override public FileVisitResult visitFileFailed(Path f, IOException e) { return FileVisitResult.CONTINUE; }
                });
            } catch (Throwable ignored) { Utils.log(ignored); }
        }
        return out.toArray(new Entry[0]);
    }

    // ---------------- disk cache ----------------
    private static File cacheFile(Context c) { return new File(c.getCacheDir(), "fm_index.bin"); }

    private static void saveCache(Context c, Entry[] a) {
        File tmp = new File(c.getCacheDir(), "fm_index.tmp");
        try (DataOutputStream o = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(tmp), 64 * 1024))) {
            int ok = 0;
            for (Entry e : a) if (e.path.length() <= 16000) ok++;   // writeUTF fails above 64 KB: one absurdly long path used to stop the whole cache from being saved (full re-scan on every start)
            o.writeInt(VERSION); o.writeInt(ok);
            for (Entry e : a) { if (e.path.length() > 16000) continue; o.writeUTF(e.path); o.writeBoolean(e.dir); o.writeLong(e.size); o.writeLong(e.time); }
        } catch (Throwable t) { tmp.delete(); return; }
        File f = cacheFile(c);
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f); }
    }

    private static Entry[] loadCache(Context c) {
        File f = cacheFile(c);
        if (!f.exists()) return null;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(f), 64 * 1024))) {
            if (in.readInt() != VERSION) return null;
            int n = in.readInt();
            if (n < 0 || n > 5_000_000) return null;
            Entry[] a = new Entry[n];
            for (int i = 0; i < n; i++) {
                String p = in.readUTF(); boolean d = in.readBoolean(); long s = in.readLong(), t = in.readLong();
                a[i] = new Entry(p, p.substring(p.lastIndexOf('/') + 1), d, s, t);
            }
            return a;
        } catch (Throwable t) { return null; }
    }
}
