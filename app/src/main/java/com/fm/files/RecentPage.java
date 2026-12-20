package com.fm.files;

import android.view.View;
import android.widget.Toast;
import java.io.File;
import java.util.*;

/**
 * Files that arrived lately (downloaded, received, copied, created): Today, Yesterday and Last week.
 * Opening a file does not make it recent - only a new file does. A section longer than 10 files
 * ends with an "N more" row that expands it.
 */
class RecentPage extends FilePage {
    int type = -1;   // -1 all, else Utils.catOf index
    private static final int LIMIT = 10;
    private static final String[] SECTIONS = {"Today", "Yesterday", "Last week"};
    // app leftovers nobody opens by hand: WhatsApp backups (.crypt14 ...), databases, temp / partial downloads, caches
    private static final Set<String> JUNK = new HashSet<>(Arrays.asList("crdownload", "tmp", "temp", "part", "partial", "download", "cache", "pending", "thumb",
            "db", "db-wal", "db-shm", "db-journal", "sqlite", "sqlite3", "wal", "shm", "journal", "bak", "backup", "lock", "nomedia", "dat", "idx", "map", "bin", "tmpx", "trashed", "log", "cfg", "conf", "prop", "ds_store"));
    static boolean junk(String name, String path) {
        String low = name.toLowerCase(Locale.ROOT);
        String ext = Utils.ext(low);
        if (JUNK.contains(ext) || ext.startsWith("crypt") || ext.matches("\\d+") || low.startsWith("thumbdata") || low.startsWith("msgstore") || low.startsWith("wa.db") || low.startsWith("~$")) return true;
        return path.contains("/Backups/") || path.contains("/Databases/") || path.contains("/.") || path.contains("/cache/") || path.contains("/Cache/") || path.contains("/thumbnails/") || path.contains("/.thumbnails/");
    }
    private final Set<String> opened = new HashSet<>();   // sections the person expanded
    private final Runnable onIndex = () -> { refresh(); endPull(); };   // (a pull-down refresh ends when the index answers)

    RecentPage(MainActivity a) { super(a, "Recent", R.drawable.ic_history, "Search recent files"); btnMore.setVisibility(GONE); groupCards(); syncViewBtn(false); ad.compact = true; ad.smallDot = true; enablePull(); }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); FileIndex.addListener(onIndex); }
    @Override protected void onDetachedFromWindow() { FileIndex.removeListener(onIndex); super.onDetachedFromWindow(); }

    /** 0 Today, 1 Yesterday, 2 Last week, -1 older (not shown) */
    private static int section(long ms, long today) {
        if (ms >= today) return 0;
        if (ms >= today - Utils.DAY) return 1;
        if (ms >= today - 7 * Utils.DAY) return 2;
        return -1;
    }

    private static final java.util.concurrent.ExecutorService EX = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "recent-scan"); t.setDaemon(true); return t;
    });
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private int gen;
    private String chipSig = "";

    /** the scan over every indexed file runs off the UI thread, so swiping between the tabs never stutters */
    @Override void refresh() {
        Calendar t = Calendar.getInstance();
        t.set(Calendar.HOUR_OF_DAY, 0); t.set(Calendar.MINUTE, 0); t.set(Calendar.SECOND, 0); t.set(Calendar.MILLISECOND, 0);
        final long today = t.getTimeInMillis();
        final Set<String> hidden = Utils.recentHidden(act);
        final int typeNow = type;
        final String q = query;
        // a section ends on a full row: 10 files + the empty cells left in the last row of the grid
        final int sp = gridFor(typeNow) ? gridSpanFor(typeNow) : Utils.listCols(act);
        final int lim = ((LIMIT + sp - 1) / sp) * sp;
        final Set<String> open = new HashSet<>(opened);
        final FileIndex.Entry[] snap = FileIndex.get();
        final int my = ++gen;
        EX.execute(() -> {
            if (my != gen) return;   // replaced by a newer scan while waiting: its result would be dropped anyway
            final List<FileItem> all = new ArrayList<>();
            final int[] cnt = new int[5];
            for (FileIndex.Entry e : snap) {
                if (e.dir || section(e.time, today) < 0) continue;
                if (junk(e.name, e.path) || hidden.contains(e.path)) continue;
                File f = new File(e.path);
                FileItem i = FileItem.file(f, e.size, e.time);
                File p = f.getParentFile();
                i.subOverride = Utils.fmt(i.size) + (p != null ? " • " + p.getName() : "");   // no "9 minutes ago": the day heading says it
                all.add(i);
                cnt[Utils.catOf(e.name, false)]++;
            }
            Collections.sort(all, (x, y) -> Long.compare(y.date, x.date));

            List<List<FileItem>> by = new ArrayList<>();
            for (int k = 0; k < SECTIONS.length; k++) by.add(new ArrayList<FileItem>());
            for (FileItem i : all) {
                if (typeNow >= 0 && Utils.catOf(i.name, false) != typeNow) continue;
                if (!q.isEmpty() && !i.name.toLowerCase(Locale.ROOT).contains(q)) continue;
                by.get(section(i.date, today)).add(i);
            }
            final boolean searching = !q.isEmpty();
            final List<FileItem> out = assemble(by, open, searching, lim, true);
            main.post(() -> {
                if (my != gen) return;   // a newer scan is on its way
                if (type >= 0 && cnt[type] == 0) type = -1;
                final boolean counts = Profile.chipCounts(act);   // Settings: "N" after each category name
                final StringBuilder sg = new StringBuilder().append(type).append('|').append(Reorder.stored(act, "recent"));
                sg.append('|').append("All").append(counts ? all.size() : -1);
                for (int c = 0; c < 5; c++) if (cnt[c] > 0) sg.append('|').append(c).append(counts ? cnt[c] : -1);
                final String csig = sg.toString();
                if (!csig.equals(chipSig) || chips.getChildCount() == 0) {   // a live update with the same numbers leaves the chips alone
                    chipSig = csig;
                    chips.removeAllViews();
                    chip("All" + (counts ? " \u2022 " + all.size() : ""), type < 0, 0, v -> { type = -1; refresh(); });
                    for (int c = 0; c < 5; c++) {
                        final int cc = c;
                        if (cnt[c] > 0) chip(Utils.CAT_NAMES[c] + (counts ? " \u2022 " + cnt[c] : ""), type == c, 0, v -> { type = cc; refresh(); });
                    }
                    Reorder.chips(act, chips, "recent", "Recent categories");   // saved order + long press to re-order
                }
                chips.setVisibility(all.isEmpty() ? GONE : VISIBLE);
                ad.labelKind = 1;
                sub.setVisibility(GONE);
                lastBy = by; lastSearching = searching;
                ad.setEdge(edgeNow(), gridSpanFor(type));   // Images / Videos grid: pictures run edge to edge inside the day cards
                applyMode();   // grid / list button on every filter, All included
                show(out, emptyMsg());
                if (!FileIndex.isReady() && ad.count() == 0 && query.isEmpty()) empty.setVisibility(GONE);   // index still starting: stay quiet, the files appear by themselves (no "Looking for new files…")
            });
        });
    }

    // the sections of the last scan: "N more" / "Show less" only re-cuts these lists (no rescan of every file, no chips rebuilt)
    private List<List<FileItem>> lastBy;
    private boolean lastSearching;

    /** the rows of the page: heading + files (+ "N more" row) per day; lim = files shown before a section is cut */
    private static List<FileItem> assemble(List<List<FileItem>> by, Set<String> open, boolean searching, int lim, boolean checkExists) {
        final List<FileItem> out = new ArrayList<>();
        for (int k = 0; k < SECTIONS.length; k++) {
            List<FileItem> l = by.get(k);
            if (l.isEmpty()) continue;
            String name = SECTIONS[k];
            boolean isOpen = searching || open.contains(name);
            List<FileItem> shown = new ArrayList<>();
            for (FileItem i : l) {
                if (!isOpen && shown.size() >= lim) break;
                if (!checkExists || i.file.exists()) shown.add(i);   // files deleted since the last scan are skipped
            }
            if (shown.isEmpty()) continue;
            out.add(FileItem.header(name));
            out.addAll(shown);
            int rest = l.size() - shown.size();
            if (!searching && !isOpen && rest > 0) out.add(FileItem.more(name, rest, false));
            else if (!searching && isOpen && l.size() > lim) out.add(FileItem.more(name, 0, true));
        }
        return out;
    }

    private String emptyMsg() { return !query.isEmpty() ? noMatch() : "New files will show up here"; }

    @Override void onMore(FileItem i) {
        if (!opened.remove(i.moreKey)) opened.add(i.moreKey);
        if (lastBy == null) { refresh(); return; }
        int sp = gridFor(type) ? gridSpanFor(type) : Utils.listCols(act);
        show(assemble(lastBy, opened, lastSearching, ((LIMIT + sp - 1) / sp) * sp, false), emptyMsg());
    }

    /** pull down: the whole index is checked again (not only the busy folders) and the list is rebuilt */
    @Override void onPull() { FileIndex.ensure(act, true); refresh(); }

    @Override void headerMenu() { }

    /** Images / Videos filter acts like a folder: the viewer swipes through exactly the files of this filter (all days, in the order shown), nothing else */
    @Override void openItem(FileItem i) {
        if (i.header == null && !i.dir && (type == 0 || type == 1) && lastBy != null) {
            List<File> l = new ArrayList<>();
            for (List<FileItem> sec : lastBy) for (FileItem f : sec) if (f.file.exists()) l.add(f.file);
            if (l.contains(i.file)) { Utils.open(act, i.file, 1, l); return; }
        }
        super.openItem(i);
    }

    // every filter (All too) may use the grid: 4 columns
    private boolean gridFor(int t) { return grid; }
    private int gridSpanFor(int t) { return Utils.gridCols(act); }
    @Override boolean gridNow() { return gridFor(type); }
    @Override int gridSpan() { return gridSpanFor(type); }
    @Override boolean gridAvailable() { return !noGrid; }
    /** list <-> grid: re-cut the last scan right away (no new scan, no empty moment) so the headings never jump */
    @Override void layoutToggled() {
        if (lastBy == null) { refresh(); return; }
        int sp = gridFor(type) ? gridSpanFor(type) : Utils.listCols(act);
        ad.setEdge(edgeNow(), gridSpanFor(type));
        applyMode();
        show(assemble(lastBy, opened, lastSearching, ((LIMIT + sp - 1) / sp) * sp, false), emptyMsg());
    }

    /** rows inside the day cards keep 10 dp of air to the card's edge, so a selected row never touches both sides */
    @Override int listPad() { return (int) (12 * getResources().getDisplayMetrics().density); }   // = gridPad: Today / Yesterday never move sideways when the view changes

    /** Images / Videos in the grid: the pictures fill the day card from edge to edge (apps, audio and documents keep their normal tiles) */
    private boolean edgeNow() { return gridFor(type) && (type == 0 || type == 1); }   // gallery: pictures fill the day card edge to edge, outer tiles follow the card corners, no names

    /** normal tiles sit well inside the card (12 dp of air); edge-to-edge pictures start right at the card (the card keeps the same 4 dp from the screen) */
    @Override int gridPad() { return (int) ((edgeNow() ? 4 : 12) * getResources().getDisplayMetrics().density); }

    // ---------------- long press: Share, Tag, Move, Delete, More (same as the folder screens) ----------------
    @Override void fileButtons() {
        selRow.removeAllViews();
        selButton(R.drawable.ic_share, "Share", () -> Utils.sendFiles(act, selFiles(), null));
        selButton(R.drawable.ic_tag, "Tag", () -> tagSheet(selFiles()));
        selButton(R.drawable.ic_move_to, "Move", () -> pickDest(true));
        selButton(R.drawable.ic_delete, "Delete", () -> confirmBin(selFiles()));
        final View[] more = new View[1];
        more[0] = selButton(Utils.moreIcon(act), "More", () -> moreMenu(more[0]));
    }

    private void moreMenu(View anchor) {
        // the same 3-dots options as every other file / folder selection
        SelMore.show(act, anchor, selFiles(), new SelMore.Host() {
            @Override public void copyTo(List<File> fs) { pickDest(false); }
            @Override public void showInFolder(File f) { RecentPage.this.showInFolder(f); }
            @Override public boolean canShowInFolder() { return true; }
            @Override public void endSel() { endSelect(); }
            @Override public void refresh() { RecentPage.this.refresh(); }
        });
    }

    private void pickDest(final boolean cut) {
        final List<File> fs = selFiles();
        if (fs.isEmpty()) return;
        act.pickFolder(cut ? "Move to…" : "Copy to…", cut, dir -> transfer(fs, dir, cut));
        endSelect();
    }

    /** copy or move into a chosen folder (tags follow a moved file) */
    private void transfer(final List<File> src, final File target, final boolean cut) {
        final String what = Snack.count(src);
        Utils.IO.execute(() -> {
            final List<String> paths = new ArrayList<>();
            boolean failed = false;
            try {
                Map<String, Integer> st = Utils.tags(act);
                for (File f : src) {
                    if (cut && target.equals(f.getParentFile())) continue;
                    if (cut) Utils.collect(f, paths);
                    File n = SafeCrypt.transfer(act, f, target, cut);
                    if (n == null) continue;
                    if (cut) Utils.retag(st, f.getAbsolutePath(), n.getAbsolutePath());
                    Utils.collect(n, paths);
                }
                if (cut) Utils.setTags(act, st);
            } catch (Exception e) { failed = true; }
            if (!paths.isEmpty()) android.media.MediaScannerConnection.scanFile(act, paths.toArray(new String[0]), null, null);
            Utils.touch(); FileIndex.ensure(act, true);
            final boolean bad = failed;
            main.post(() -> {
                refresh();
                if (bad) { Toast.makeText(act, "Operation failed", Toast.LENGTH_SHORT).show(); return; }
                Snack.show(act, (cut ? "Moved " : "Copied ") + what, "View", () -> act.startActivity(new android.content.Intent(act, BrowserActivity.class)
                        .putExtra(BrowserActivity.X_MODE, "path").putExtra(BrowserActivity.X_PATH, target.getPath()).putExtra(BrowserActivity.X_TITLE, target.getName())));
            });
        });
    }

    /** normal delete: goes to the bin for 30 days */
    private void confirmBin(final List<File> fs0) {
        if (fs0.isEmpty()) return;
        final List<File> fs = new ArrayList<>(fs0);
        final String what = Snack.count(fs);
        Sheets.confirm(act, "Move " + fs.size() + " item(s) to Bin?", "You can restore them from the Bin within " + Utils.BIN_DAYS + " days.", "Move to Bin", true, () -> { FileAdapter.hideNow(fs); endSelect(); }, () -> {
                    final Runnable[] prog = {null};
                    final Runnable showProg = () -> prog[0] = Snack.progress(act, "Moving " + what + " to Bin…");
                    main.postDelayed(showProg, 300);
                    Utils.IO.execute(() -> {
                        List<String> paths = new ArrayList<>();
                        final java.util.LinkedHashSet<String> moved = new java.util.LinkedHashSet<>();
                        try {
                            Map<String, Integer> st = Utils.tags(act);
                            for (File f : fs) {
                                try { Utils.collect(f, paths); Utils.moveToBin(act, f); Utils.untag(st, f.getAbsolutePath()); moved.add(f.getAbsolutePath()); }
                                catch (Throwable t) { Utils.log(t); }   // one bad item does not stop the others
                            }
                            Utils.setTags(act, st);
                        } catch (Exception ignored) { Utils.log(ignored); }
                        if (!paths.isEmpty()) android.media.MediaScannerConnection.scanFile(act, paths.toArray(new String[0]), null, null);
                        Utils.touch(); FileIndex.ensure(act, true);
                        main.post(this::refresh);
                        main.postDelayed(() -> Utils.goneRemove(fs), 1500);
                        final int okN = moved.size();
                        main.post(() -> {
                            main.removeCallbacks(showProg); if (prog[0] != null) prog[0].run();
                            if (okN > 0) Snack.show(act, (okN == fs.size() ? what : okN + (okN == 1 ? " item" : " items")) + " moved to Bin", "Undo", () -> Utils.IO.execute(() -> {
                                try { Utils.undoBin(act, moved); } catch (Throwable t) { Utils.log(t); }
                                Utils.touch(); FileIndex.ensure(act, true);
                                main.post(this::refresh);
                            }));
                        });
                    });
                });
    }

    @Override void onRemove(List<File> fs) {
        List<String> p = new ArrayList<>();
        for (File f : fs) p.add(f.getAbsolutePath());
        Utils.hideRecent(act, p);
    }
    @Override String removeLabel() { return "Remove from recent"; }
}
