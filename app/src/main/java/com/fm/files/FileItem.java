package com.fm.files;

import android.graphics.drawable.Drawable;
import android.net.Uri;
import java.io.File;

public class FileItem {
    public File file;
    public String name, pkg;
    public long size, date;
    public boolean dir;
    public int count;
    boolean counted;   // true once the number of items was really counted in this listing (a remembered number is shown until then)
    public Drawable icon;
    public String subOverride;   // custom subtitle (search results)
    public String header;        // date section title ("Today"...); this item is then a header row, not a file
    public boolean album;        // album / folder card (photos, videos...)
    public File cover;           // newest photo / video of the album
    public Uri uri;              // MediaStore row of a file in the phone's system bin (backup way to read it when the path can't be read)
    public long deleted;         // > 0 : item lives in the bin (time it was deleted)
    public String moreKey;       // not null: this row is the "N more" / "Show less" toggle at the end of a section (header = that section)
    public int moreCount;
    public boolean moreOpen;

    static FileItem of(File f) {
        FileItem i = new FileItem();
        i.file = f; i.name = f.getName(); i.dir = f.isDirectory(); i.date = f.lastModified();
        if (i.dir) { i.count = countIn(f); i.counted = true; COUNTS.put(f.getPath(), i.count); } else i.size = f.length();
        return i;
    }
    /** the number the folder row shows = exactly what the folder shows when it is opened: hidden (dot) items only when "Show hidden files" is on, the bin folders never */
    static int countIn(File dir) {
        String[] l = dir.list();
        if (l == null) return 0;
        boolean hid = appCtx != null && Profile.showHidden(appCtx);
        int n = 0;
        for (String s : l) {
            if (!hid && s.startsWith(".")) continue;
            if (s.equals(".FilesBin") || Utils.isForeignBinName(s)) continue;
            n++;
        }
        return n;
    }
    /** same as lite(File), but type / time / size are already known (one stat for the whole row) */
    static FileItem lite(File f, boolean dir, long date, long size) {
        FileItem i = new FileItem();
        i.file = f; i.name = f.getName(); i.dir = dir; i.date = date;
        if (dir) { Integer c = COUNTS.get(f.getPath()); i.count = c == null ? -1 : c; } else i.size = size;
        return i;
    }
    /** folder listing without counting what is inside each folder (that opens every folder = slow on big storages); count = -1 until fillCount() */
    static FileItem lite(File f) {
        FileItem i = new FileItem();
        i.file = f; i.name = f.getName(); i.dir = f.isDirectory(); i.date = f.lastModified();
        if (i.dir) { Integer c = COUNTS.get(f.getPath()); i.count = c == null ? -1 : c; } else i.size = f.length();   // a folder seen before shows its remembered number at once: the row text never changes while you look at it
        return i;
    }
    /** remembered item counts of folders (kept on disk too): rows show them at once on every start */
    static final java.util.Map<String, Integer> COUNTS = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile boolean countsLoaded;
    private static java.io.File countsFile(android.content.Context c) { return new java.io.File(c.getCacheDir(), "fm_counts2.tsv"); }
    static synchronized void loadCounts(android.content.Context c) {
        if (countsLoaded) return;
        countsLoaded = true;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(countsFile(c)))) {
            String line;
            while ((line = r.readLine()) != null) {
                int t = line.lastIndexOf('\t');
                if (t > 0) COUNTS.putIfAbsent(line.substring(0, t), Integer.parseInt(line.substring(t + 1)));
            }
        } catch (Exception ignored) { }
    }
    static synchronized void saveCounts(android.content.Context c) {
        try (java.io.BufferedWriter w = new java.io.BufferedWriter(new java.io.FileWriter(countsFile(c)))) {
            int n = 0;
            for (java.util.Map.Entry<String, Integer> e : COUNTS.entrySet()) { if (n++ > 8000) break; w.write(e.getKey() + "\t" + e.getValue() + "\n"); }
        } catch (Exception ignored) { }
    }
    /** counts the folder for real; true when the number on screen has to change (a remembered number that is still right changes nothing) */
    boolean fillCount() {
        if (!dir || counted) return false;
        int n = countIn(file);
        boolean changed = n != count;
        count = n; counted = true;
        COUNTS.put(file.getPath(), n);
        if (changed) subCache = null;
        return changed;
    }
    static FileItem file(File f, long size, long date) {
        FileItem i = new FileItem();
        i.file = f; i.name = f.getName(); i.size = size; i.date = date;
        return i;
    }
    static FileItem header(String t) {
        FileItem i = new FileItem();
        i.header = t; i.name = t; i.file = new File("/.hdr/" + t);
        return i;
    }
    static FileItem more(String section, int n, boolean open) {
        FileItem i = new FileItem();
        i.header = section; i.name = section; i.file = new File("/.more/" + section);
        i.moreKey = section; i.moreCount = n; i.moreOpen = open;
        return i;
    }
    private String subCache;
    /** Search rows: "size • ago" is worked out when the row is drawn (a screenful), not for each of thousands of results while the page loads */
    boolean agoSub;
    static android.content.Context appCtx;
    String sub() {
        if (header != null) return "";
        if (agoSub) {
            if (subCache == null) subCache = (dir ? "Folder" : appCtx != null ? Utils.size(appCtx, size) : Utils.fmt(size)) + " \u2022 " + Utils.ago(date);
            return subCache;
        }
        if (subOverride == null) { if (subCache == null) subCache = build(); return subCache; }   // bin folders: the size is counted once, not on every redraw
        return build();
    }
    private String build() {
        if (subOverride != null) return subOverride;
        if (deleted > 0) return Utils.fmt(dir ? Utils.dirSize(file) : size) + " • " + Utils.binLeft(deleted);
        if (pkg != null) return Utils.fmt(size);
        if (dir) return count < 0 ? Utils.date(date) : count + (count == 1 ? " item • " : " items • ") + Utils.date(date);
        return Utils.fmt(size) + " • " + Utils.date(date);
    }
}
