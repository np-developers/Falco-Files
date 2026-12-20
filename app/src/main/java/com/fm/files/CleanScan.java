package com.fm.files;

import android.content.Context;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.widget.CheckBox;
import android.view.View;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.FileWriter;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The finder behind the Clean screen. It runs in the background (also quietly after the app starts, see MainActivity) and keeps its last
 * result in memory and on disk, so the Clean screen opens with everything already there: no counting, no waiting.
 */
final class CleanScan {
    static final int LARGE = 0, PHOTO = 1, VIDEO = 2;
    static final long LARGE_MIN = 100_000_000L;   // large = 100 MB and more
    static final long DUP_MIN = 10_000L;          // tiny files are not worth listing as duplicates
    static final int MAX_ROWS = 120;              // rows kept per card (biggest first); counts / sizes still cover everything
    private static final long STALE_MS = 10 * 60_000L;

    static final String[] IMG = {"jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif"};
    static final String[] VID = {"mp4", "mkv", "3gp", "webm", "mov", "avi", "m4v"};
    private static final String[] AUD = {"mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "amr", "3ga", "mid", "wma"};

    static class Row {
        File f; long size, date; String sub;
        boolean orig;   // original of a duplicate group (never counted as freeable)
        int group;      // duplicate group id (0 = none)
        boolean sel; CheckBox box; View view;   // used by the screen
    }

    static class Result {
        final List<List<Row>> rows = new ArrayList<>();      // 0 large, 1 duplicate photos, 2 duplicate videos
        final int[] count = new int[3];                       // freeable files per card (copies only for duplicates)
        final long[] total = new long[3];
        long time, ver;
        Result() { for (int i = 0; i < 3; i++) rows.add(new ArrayList<>()); }
    }

    interface Listener { void onDone(Result r); }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final List<Listener> LISTENERS = new ArrayList<>();
    private static volatile Result last;
    private static volatile boolean running;
    static final AtomicInteger scanned = new AtomicInteger();
    static volatile String phase = "Scanning storage";

    static boolean isRunning() { return running; }

    /** how many files the last walk visited (0 = unknown): the next look shows its progress as a percent of this */
    static int lastFiles(Context c) { return c.getApplicationContext().getSharedPreferences("fm_clean", Context.MODE_PRIVATE).getInt("files", 0); }
    private static void rememberFiles(Context c, int n) {
        if (n > 0) c.getApplicationContext().getSharedPreferences("fm_clean", Context.MODE_PRIVATE).edit().putInt("files", n).apply();
    }
    static void listen(Listener l) { synchronized (LISTENERS) { if (!LISTENERS.contains(l)) LISTENERS.add(l); } }
    static void unlisten(Listener l) { synchronized (LISTENERS) { LISTENERS.remove(l); } }

    /** the last result: from memory, otherwise from the disk copy (files that vanished are dropped); null if there is none */
    static synchronized Result get(Context c) {
        if (last == null) last = load(c.getApplicationContext());
        return last;
    }

    /**
     * Drops the rows whose file is gone (moved to the Bin from the list page, deleted elsewhere) and fixes the counts the same way a
     * stored copy is fixed when it is loaded. A duplicate group whose copies are all gone leaves no lonely original behind.
     */
    static void prune(Result r) {
        if (r == null) return;
        for (int k = 0; k < 3; k++) {
            List<Row> l = r.rows.get(k);
            for (int i = l.size() - 1; i >= 0; i--) {
                Row w = l.get(i);
                if (w.f.exists()) continue;
                l.remove(i);
                if (!w.orig && r.count[k] > 0) { r.count[k]--; r.total[k] = Math.max(0, r.total[k] - w.size); }
            }
            if (k > 0) {
                Set<Integer> hasCopy = new HashSet<>();
                for (Row w : l) if (!w.orig) hasCopy.add(w.group);
                for (int i = l.size() - 1; i >= 0; i--) if (!hasCopy.contains(l.get(i).group)) l.remove(i);
            }
            if (l.isEmpty()) { r.count[k] = 0; r.total[k] = 0; }
        }
    }

    /** the single "Duplicates" card / list: photos first, then videos (group ids are unique over both) */
    static List<Row> dupRows(Result r) {
        List<Row> l = new ArrayList<>(r.rows.get(PHOTO));
        l.addAll(r.rows.get(VIDEO));
        return l;
    }
    static int dupCount(Result r) { return r.count[PHOTO] + r.count[VIDEO]; }
    static long dupTotal(Result r) { return r.total[PHOTO] + r.total[VIDEO]; }

    /** icon for a file that is not a photo or a video (preview tiles and the list page) */
    static int iconOf(String name) {
        String e = ext(name);
        if (e.equals("apk") || e.equals("apks") || e.equals("xapk")) return R.drawable.ic_ft_apk;
        if (e.equals("zip") || e.equals("7z") || e.equals("tar") || e.equals("gz") || e.equals("iso")) return R.drawable.ic_ft_zip;
        if (e.equals("rar")) return R.drawable.ic_ft_rar;
        if (e.equals("pdf")) return R.drawable.ic_ft_pdf;
        if (has(AUD, e)) return R.drawable.ic_ft_audio;
        return R.drawable.ic_ft_file;
    }

    static boolean stale(Result r) { return r == null || r.ver != Utils.fsVersion || System.currentTimeMillis() - r.time > STALE_MS; }

    /** quiet background refresh (nothing happens while a scan runs or when the result is still fresh) */
    static void warm(Context c) {
        if (!Utils.hasAccess(c)) return;
        if (stale(get(c))) start(c);
    }

    static synchronized void start(Context c) {
        if (running || !Utils.hasAccess(c)) return;
        running = true;
        scanned.set(0); phase = "Scanning storage";
        final Context app = c.getApplicationContext();
        Thread t = new Thread(() -> {
            Result r = null;
            try { r = scan(); } catch (Throwable e) { Utils.log(e); }
            final Result done = r;
            if (done != null) { last = done; save(app, done); rememberFiles(app, scanned.get()); }
            running = false;
            MAIN.post(() -> {
                List<Listener> ls;
                synchronized (LISTENERS) { ls = new ArrayList<>(LISTENERS); }
                if (done != null) for (Listener l : ls) l.onDone(done);
            });
        }, "fm-clean-scan");
        t.setPriority(Thread.MIN_PRIORITY);
        t.setDaemon(true);
        t.start();
    }

    // ------------------------------------------------------------------ scan
    private static final class Acc {
        final List<File> big = new ArrayList<>();
        final Map<Long, List<File>> media = new HashMap<>();   // same size -> candidates (photos / videos only)
    }

    private static Result scan() {
        long ver = Utils.fsVersion;
        Acc a = new Acc();
        phase = "Scanning storage";
        walk(Environment.getExternalStorageDirectory(), 0, a);

        Result res = new Result();
        res.ver = ver; res.time = System.currentTimeMillis();
        phase = "Comparing photos and videos";
        Set<String> copies = new HashSet<>();
        List<List<Row>> photoGroups = new ArrayList<>(), videoGroups = new ArrayList<>();
        int gid = 0;
        for (List<File> same : a.media.values()) {
            if (same.size() < 2) continue;
            Map<String, List<File>> byHash = new HashMap<>();
            for (File f : same) {
                String hs = hash(f);
                if (hs == null) continue;
                hs += has(VID, ext(f.getName())) ? "v" : "p";
                List<File> l = byHash.get(hs);
                if (l == null) { l = new ArrayList<>(); byHash.put(hs, l); }
                l.add(f);
            }
            for (Map.Entry<String, List<File>> en : byHash.entrySet()) {
                List<File> g = en.getValue();
                if (g.size() < 2) continue;
                Collections.sort(g, (x, y) -> Long.compare(x.lastModified(), y.lastModified()));   // the oldest is the original
                gid++;
                List<Row> grp = new ArrayList<>();
                for (int i = 0; i < g.size(); i++) {
                    Row r = row(g.get(i), null);
                    r.orig = i == 0; r.group = gid;
                    grp.add(r);
                    if (i > 0) copies.add(r.f.getPath());
                }
                (en.getKey().endsWith("v") ? videoGroups : photoGroups).add(grp);
            }
        }
        fillDup(res, PHOTO, photoGroups);
        fillDup(res, VIDEO, videoGroups);

        phase = "Measuring large files";
        List<Row> big = new ArrayList<>();
        for (File f : a.big) if (!copies.contains(f.getPath())) big.add(row(f, null));
        Collections.sort(big, (x, y) -> Long.compare(y.size, x.size));
        long tot = 0;
        for (Row r : big) tot += r.size;
        res.count[LARGE] = big.size(); res.total[LARGE] = tot;
        res.rows.get(LARGE).addAll(big.subList(0, Math.min(MAX_ROWS, big.size())));
        return res;
    }

    private static void walk(File dir, int depth, Acc a) {
        if (depth > 12) return;
        File[] ls = dir.listFiles();
        if (ls == null) return;
        for (File f : ls) {
            String n = f.getName();
            if (Utils.isLink(f)) continue;
            if (f.isDirectory()) {
                if (depth == 0 && n.equals("Android")) continue;   // other apps' private data
                if (Utils.isBinRoot(f) || n.startsWith(".trashed")) continue;
                walk(f, depth + 1, a);
                continue;
            }
            if (n.startsWith(".trashed")) continue;
            scanned.incrementAndGet();
            long len = f.length();
            String low = n.toLowerCase(Locale.ROOT), e = ext(low), p = f.getPath().toLowerCase(Locale.ROOT);
            if (p.contains("/.")) continue;   // hidden folders / files are not offered as large or duplicate
            if (len >= LARGE_MIN) a.big.add(f);
            if (len >= DUP_MIN && (has(IMG, e) || has(VID, e))) {
                List<File> l = a.media.get(len);
                if (l == null) { l = new ArrayList<>(1); a.media.put(len, l); }
                l.add(f);
            }
        }
    }

    private static Row row(File f, String sub) {
        Row r = new Row(); r.f = f; r.size = f.length(); r.date = f.lastModified();
        if (sub == null) { File p = f.getParentFile(); r.sub = p == null ? null : p.getName(); } else r.sub = sub;
        return r;
    }

    /** biggest groups first; the rows of a group stay together (original first) */
    private static void fillDup(Result res, int cat, List<List<Row>> groups) {
        Collections.sort(groups, (x, y) -> Long.compare(freeable(y), freeable(x)));
        long tot = 0; int n = 0;
        for (List<Row> g : groups) for (Row r : g) if (!r.orig) { tot += r.size; n++; }
        res.count[cat] = n; res.total[cat] = tot;
        List<Row> out = res.rows.get(cat);
        for (List<Row> g : groups) {
            if (out.size() + g.size() > MAX_ROWS) break;
            out.addAll(g);
        }
    }

    private static long freeable(List<Row> g) { long s = 0; for (Row r : g) if (!r.orig) s += r.size; return s; }

    static String ext(String n) { int i = n.lastIndexOf('.'); return i < 0 ? "" : n.substring(i + 1).toLowerCase(Locale.ROOT); }
    static boolean has(String[] a, String e) { for (String s : a) if (s.equals(e)) return true; return false; }

    /** full MD5 for normal files; very big files: three 1 MB samples (start / middle / end) */
    private static String hash(File f) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] buf = new byte[64 * 1024];
            long len = f.length();
            if (len > 64L * 1024 * 1024) {
                try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
                    long[] at = {0, len / 2, Math.max(0, len - 1024 * 1024)};
                    for (long a : at) {
                        raf.seek(a);
                        int left = 1024 * 1024;
                        while (left > 0) {
                            int n = raf.read(buf, 0, Math.min(buf.length, left));
                            if (n < 0) break;
                            md.update(buf, 0, n); left -= n;
                        }
                    }
                }
            } else {
                try (InputStream in = new FileInputStream(f)) {
                    int n;
                    while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
                }
            }
            byte[] d = md.digest();
            StringBuilder sb = new StringBuilder();
            for (byte x : d) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Throwable t) { return null; }
    }

    // ------------------------------------------------------------------ disk copy
    private static File store(Context c) { return new File(c.getCacheDir(), "fm_clean.tsv"); }

    private static boolean tabFree(String s) { return s.indexOf('\t') < 0 && s.indexOf('\n') < 0; }

    /** writes the result (used after a scan and after files were moved to the Bin) */
    static void save(Context c, Result r) {
        try (PrintWriter w = new PrintWriter(new FileWriter(store(c)))) {
            w.println("v1\t" + r.time);
            for (int k = 0; k < 3; k++) {
                w.println("C\t" + k + "\t" + r.count[k] + "\t" + r.total[k]);
                for (Row x : r.rows.get(k)) {
                    String p = x.f.getPath();
                    if (tabFree(p)) w.println("R\t" + k + "\t" + x.group + "\t" + (x.orig ? 1 : 0) + "\t" + x.size + "\t" + x.date + "\t" + p);
                }
            }
        } catch (Throwable t) { Utils.log(t); }
    }

    private static Result load(Context c) {
        File f = store(c);
        if (!f.exists()) return null;
        Result r = new Result();
        r.ver = -1;   // a copy from an earlier start: shown at once, refreshed quietly
        try (BufferedReader in = new BufferedReader(new FileReader(f))) {
            String line = in.readLine();
            if (line == null || !line.startsWith("v1\t")) return null;
            r.time = Long.parseLong(line.substring(3));
            while ((line = in.readLine()) != null) {
                String[] t = line.split("\t", 7);
                if (t[0].equals("C") && t.length >= 4) {
                    int k = Integer.parseInt(t[1]);
                    r.count[k] = Integer.parseInt(t[2]); r.total[k] = Long.parseLong(t[3]);
                } else if (t[0].equals("R") && t.length >= 7) {
                    File x = new File(t[6]);
                    int k = Integer.parseInt(t[1]);
                    boolean orig = t[3].equals("1");
                    if (!x.exists()) { if (!orig && r.count[k] > 0) { r.count[k]--; r.total[k] -= Long.parseLong(t[4]); } continue; }
                    Row w = row(x, null); w.group = Integer.parseInt(t[2]); w.orig = orig;
                    r.rows.get(k).add(w);
                }
            }
        } catch (Throwable t) { Utils.log(t); return null; }
        // a duplicate group whose copies are gone leaves no lonely original behind
        for (int k = 1; k <= 2; k++) {
            Set<Integer> hasCopy = new HashSet<>();
            for (Row w : r.rows.get(k)) if (!w.orig) hasCopy.add(w.group);
            for (int i = r.rows.get(k).size() - 1; i >= 0; i--) if (!hasCopy.contains(r.rows.get(k).get(i).group)) r.rows.get(k).remove(i);
        }
        return r;
    }
}
