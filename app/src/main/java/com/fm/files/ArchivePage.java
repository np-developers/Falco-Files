package com.fm.files;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import android.view.Gravity;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.util.TypedValue;
import com.google.android.material.color.MaterialColors;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** zip / jar viewer: browse the folders inside, tap a file to open it, extract everything next to the archive */
final class ArchivePage extends FileViewerActivity.Page {
    private static class Ent { String path, name; boolean dir; long size, csize, time; }

    private final FileViewerActivity act;
    private final File zip;
    private final List<Ent> all = new ArrayList<>();
    private final List<Ent> shown = new ArrayList<>();
    private String cwd = "";
    private long totalSize, totalCSize;
    private int files, folders;
    private boolean loaded;

    private RecyclerView rv;
    private View prog;
    private TextView empty;
    private HorizontalScrollView crumbs;
    private LinearLayout crumbRow;
    private boolean extracting;
    private Adapter ad;

    ArchivePage(FileViewerActivity act, File f) { this.act = act; this.zip = f; }

    @Override View create(LayoutInflater li, ViewGroup parent) {
        View v = li.inflate(R.layout.page_archive, parent, false);
        rv = v.findViewById(R.id.z_rv); prog = v.findViewById(R.id.z_prog);
        crumbs = v.findViewById(R.id.z_crumbs); crumbRow = v.findViewById(R.id.z_crumb_row);
        empty = v.findViewById(R.id.z_empty);
        rv.setLayoutManager(new SafeLinearManager(act));
        rv.setItemAnimator(null);
        ad = new Adapter();
        rv.setAdapter(ad);
        buildCrumbs();
        load();
        return v;
    }

    // ---------------- read ----------------
    private ZipFile open() throws Exception {
        try { return new ZipFile(zip); }
        catch (IllegalArgumentException e) { return new ZipFile(zip, Charset.forName("ISO-8859-1")); }
    }

    private void load() {
        act.ex.execute(() -> {
            // old temp files from earlier archive views
            try { Utils.deleteRec(new File(act.getCacheDir(), "zipview")); } catch (Exception ignored) { Utils.log(ignored); }
            List<Ent> out = new ArrayList<>();
            long ts = 0, tc = 0; String error = null;
            try (ZipFile zf = open()) {
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    String n = e.getName().replace('\\', '/');
                    while (n.startsWith("/")) n = n.substring(1);
                    if (n.isEmpty()) continue;
                    Ent x = new Ent();
                    x.path = n; x.dir = e.isDirectory() || n.endsWith("/"); x.size = Math.max(0, e.getSize()); x.csize = Math.max(0, e.getCompressedSize()); x.time = e.getTime();
                    int cut = x.dir ? n.length() - 1 : n.length();
                    int sl = n.lastIndexOf('/', cut - 1);
                    x.name = n.substring(sl + 1, cut);
                    out.add(x);
                    if (!x.dir) { ts += x.size; tc += x.csize; }
                }
            } catch (Exception e) { error = "Can't read this archive (it may be damaged or password protected)"; }
            // folders that only exist as a path prefix
            Map<String, Boolean> dirs = new LinkedHashMap<>();
            int nf = 0;
            for (Ent x : out) {
                if (!x.dir) nf++;
                String p = x.dir ? x.path.substring(0, x.path.length() - 1) : x.path;
                int sl = p.lastIndexOf('/');
                while (sl > 0) { p = p.substring(0, sl); dirs.put(p, true); sl = p.lastIndexOf('/'); }
                if (x.dir) dirs.put(x.path.substring(0, x.path.length() - 1), true);
            }
            final int fFolders = dirs.size(), fFiles = nf; final long fts = ts, ftc = tc; final String fErr = error;
            act.h.post(() -> {
                if (act.isFinishing() || act.isDestroyed()) return;
                prog.setVisibility(View.GONE);
                all.clear(); all.addAll(out);
                files = fFiles; folders = fFolders; totalSize = fts; totalCSize = ftc; loaded = fErr == null;
                if (fErr != null) {
                    empty.setText(fErr); Motion.showSoft(empty, true);
                    return;
                }
                act.setSubtitleText(files + (files == 1 ? " file" : " files") + (folders > 0 ? " \u2022 " + folders + (folders == 1 ? " folder" : " folders") : ""));
                unpackTemp();
                showDir("");
            });
        });
    }

    // ---------------- browse ----------------
    private void showDir(String dir) {
        cwd = dir;
        Map<String, Ent> kids = new LinkedHashMap<>();
        for (Ent e : all) {
            if (!e.path.startsWith(dir) || e.path.length() == dir.length()) continue;
            String rest = e.path.substring(dir.length());
            int sl = rest.indexOf('/');
            if (sl >= 0) {
                String nm = rest.substring(0, sl);
                if (!kids.containsKey(nm + "/")) {
                    Ent d = new Ent(); d.dir = true; d.name = nm; d.path = dir + nm + "/"; d.time = e.time;
                    kids.put(nm + "/", d);
                }
            } else if (!e.dir) kids.put(rest, e);
        }
        shown.clear(); shown.addAll(kids.values());
        Collections.sort(shown, (a, b) -> a.dir != b.dir ? (a.dir ? -1 : 1) : a.name.compareToIgnoreCase(b.name));
        buildCrumbs();
        empty.setText("Empty folder");
        Motion.showSoft(empty, shown.isEmpty());
        ad.notifyDataSetChanged();
        rv.scrollToPosition(0);
        rv.animate().cancel(); rv.setAlpha(1f);
        if (!shown.isEmpty() && android.animation.ValueAnimator.areAnimatorsEnabled()) Motion.riseRows(rv);   // the files / folders of the archive rise from below, like everywhere
    }

    /** zip name > folder > folder, like the path row inside a folder; every part but the last jumps back to that folder */
    private void buildCrumbs() {
        crumbRow.removeAllViews();
        float d = act.getResources().getDisplayMetrics().density;
        int onPill = MaterialColors.getColor(act, androidx.appcompat.R.attr.colorPrimary, 0xFF006D3B);
        int muted = MaterialColors.getColor(act, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF444444);
        List<String> names = new ArrayList<>(), paths = new ArrayList<>();
        names.add(zip.getName()); paths.add("");
        if (!cwd.isEmpty()) {
            String acc = "";
            for (String part : cwd.split("/")) { if (part.isEmpty()) continue; acc += part + "/"; names.add(part); paths.add(acc); }
        }
        for (int i = 0; i < names.size(); i++) {
            final String target = paths.get(i);
            boolean last = i == names.size() - 1;
            if (i > 0) {
                ImageView ch = new ImageView(act);
                ch.setImageResource(R.drawable.ic_chevron_right);
                ch.setImageTintList(android.content.res.ColorStateList.valueOf(muted));
                ch.setAlpha(.7f);
                crumbRow.addView(ch, new LinearLayout.LayoutParams((int) (18 * d), (int) (18 * d)));
            }
            TextView t = new TextView(act);
            t.setText(names.get(i)); t.setTextSize(14); t.setSingleLine(true);
            t.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(act, last ? R.font.rubik_bold : R.font.rubik_regular));
            t.setTextColor(last ? onPill : muted);
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setPadding((int) (12 * d), 0, (int) (12 * d), 0);
            if (!last) {
                TypedValue tv = new TypedValue();
                if (act.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) t.setBackgroundResource(tv.resourceId);
                t.setOnClickListener(x -> { if (loaded) showDir(target); });
            }
            crumbRow.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (int) (36 * d)));
        }
        crumbs.post(() -> crumbs.fullScroll(View.FOCUS_RIGHT));
    }

    private void goUp() {
        if (cwd.isEmpty()) return;
        String p = cwd.substring(0, cwd.length() - 1);
        int sl = p.lastIndexOf('/');
        showDir(sl < 0 ? "" : p.substring(0, sl + 1));
    }

    @Override boolean wantsBack() { return loaded && !cwd.isEmpty(); }

    @Override boolean onBack() {
        if (loaded && !cwd.isEmpty()) { goUp(); return true; }
        return false;
    }

    // ---------------- actions ----------------
    private File tempRoot() { return new File(act.getCacheDir(), "zipview/" + Math.abs(zip.getPath().hashCode())); }
    private volatile boolean unpacked;

    /** view mode: the whole zip is unpacked into the cache in the background; it is deleted again as soon as this screen closes */
    private void unpackTemp() {
        act.ex.execute(() -> {
            try {
                Utils.deleteRec(tempRoot());
                File root = tempRoot(); root.mkdirs();
                // too big for the cache (or storage nearly full): skip the full unpack, single files are still unpacked when tapped
                if (totalSize > (1536L << 20) || totalSize + (64L << 20) > act.getCacheDir().getUsableSpace()) return;
                String rp = root.getCanonicalPath() + File.separator;
                try (ZipFile zf = open()) {
                    Enumeration<? extends ZipEntry> en = zf.entries();
                    while (en.hasMoreElements() && !closed) {
                        ZipEntry ze = en.nextElement();
                        File t = new File(root, ze.getName().replace('\\', '/'));
                        if (!t.getCanonicalPath().startsWith(rp)) continue;
                        if (ze.isDirectory()) { t.mkdirs(); continue; }
                        t.getParentFile().mkdirs();
                        try (InputStream in = new BufferedInputStream(zf.getInputStream(ze)); OutputStream o = new FileOutputStream(t)) {
                            byte[] buf = new byte[64 * 1024]; int n;
                            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                        }
                        if (ze.getTime() > 0) t.setLastModified(ze.getTime());
                    }
                    unpacked = !closed;
                }
            } catch (Exception ignored) { Utils.log(ignored); }
        });
    }
    private volatile boolean closed;

    @Override void destroy() {
        closed = true;
        final File root = tempRoot();
        Utils.IO.execute(() -> { try { Utils.deleteRec(root); } catch (Exception ignored) { Utils.log(ignored); } });   // zip is a zip again
    }

    private void openEntry(final Ent e) {
        act.toast("Opening…");
        act.ex.execute(() -> {
            File out = null;
            try {
                File root = tempRoot();
                File t = new File(root, e.path);
                if (!t.getCanonicalPath().startsWith(root.getCanonicalPath() + File.separator)) t = null;
                if (t != null && unpacked && t.isFile()) out = t;
                else if (t != null) try (ZipFile zf = open()) {
                    ZipEntry ze = zf.getEntry(e.path);
                    if (ze != null) {
                        File tmp = new File(t.getPath() + ".part");
                        tmp.getParentFile().mkdirs();
                        try (InputStream in = new BufferedInputStream(zf.getInputStream(ze)); OutputStream o = new FileOutputStream(tmp)) {
                            byte[] buf = new byte[64 * 1024]; int n;
                            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                        }
                        if (e.time > 0) tmp.setLastModified(e.time);
                        if (t.exists()) t.delete();
                        if (tmp.renameTo(t)) out = t;
                    }
                }
            } catch (Exception ex) { out = null; }
            final File fo = out;
            act.h.post(() -> {
                if (act.isFinishing() || act.isDestroyed()) return;
                if (fo == null) act.toast("Can't open this file (damaged or password protected)");
                else { Utils.open(act, fo, 0); Utils.removeRecent(act, fo.getAbsolutePath()); }
            });
        });
    }

    /** toolbar Extract: choose a folder, unpack there, then this screen closes and "Extracted" shows on the screen below */
    void extractAll() {
        if (!loaded || extracting) return;
        ZipPrompt.chooseDest(act, zip, dest -> {
            extracting = true;
            Motion.showSoft(prog, true);
            act.toast("Extracting…");
            act.ex.execute(() -> {
                File out = null;
                try { out = ArchiveKit.extract(zip, dest, ArchiveKit.asker(act)); } catch (Exception ignored) { Utils.log(ignored); }
                final File fd = out;
                if (fd != null) {
                    List<String> p = new ArrayList<>(); Utils.collect(fd, p);
                    try { android.media.MediaScannerConnection.scanFile(act.getApplicationContext(), p.toArray(new String[0]), null, null); } catch (Exception ignored) { Utils.log(ignored); }
                    Utils.touch(); try { FileIndex.ensure(act, true); } catch (Exception ignored) { Utils.log(ignored); }
                }
                act.h.post(() -> {
                    extracting = false;
                    if (act.isFinishing() || act.isDestroyed()) { if (fd != null) ZipPrompt.extractedLater(fd); return; }
                    prog.setVisibility(View.GONE);
                    if (fd == null) { act.toast(ArchiveKit.failText()); return; }
                    ZipPrompt.extractedLater(fd);
                    act.finish();
                });
            });
        });
    }

    @Override String extra() {
        return loaded ? "Files: " + files + "\nFolders: " + folders + "\nUnpacked size: " + Utils.fmt(totalSize) : null;
    }

    // ---------------- list ----------------
    private class Adapter extends RecyclerView.Adapter<Adapter.VH> {
        class VH extends RecyclerView.ViewHolder {
            final ImageView icon; final TextView name, sub;
            VH(View v) { super(v); icon = v.findViewById(R.id.zi_icon); name = v.findViewById(R.id.zi_name); sub = v.findViewById(R.id.zi_sub); }
        }
        @NonNull @Override public VH onCreateViewHolder(@NonNull ViewGroup parent, int t) {
            return new VH(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_zip, parent, false));
        }
        @Override public void onBindViewHolder(@NonNull VH h, int p) {
            final Ent e = shown.get(p);
            h.name.setText(e.name);
            FileItem fi = new FileItem(); fi.name = e.name; fi.dir = e.dir; fi.file = new File(e.name);
            h.icon.setImageResource(FileAdapter.typeStyle(fi)[0]);
            h.sub.setText(e.dir ? "Folder" : Utils.fmt(e.size) + (e.time > 0 ? " • " + Utils.date(e.time) : ""));
            h.itemView.setOnClickListener(x -> { if (e.dir) showDir(e.path); else openEntry(e); });
        }
        @Override public int getItemCount() { return shown.size(); }
    }
}
