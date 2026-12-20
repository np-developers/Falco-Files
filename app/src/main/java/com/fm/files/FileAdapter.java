package com.fm.files;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Drawable;
import android.media.MediaMetadataRetriever;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.util.SparseArray;
import android.view.*;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import android.view.animation.AnimationUtils;
import android.view.animation.Interpolator;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.shape.ShapeAppearanceModel;
import java.io.File;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class FileAdapter extends RecyclerView.Adapter<FileAdapter.VH> {
    public interface L {
        void click(FileItem i);
        boolean longClick(FileItem i);
        default void more(FileItem i, View anchor) { }
        default void headerClick(FileItem i) { }
    }

    static final int GRID_PX = 300, LIST_PX = 144; // thumbnails are decoded at this size only (smooth scrolling)

    final List<FileItem> items = new ArrayList<>();
    final Set<FileItem> sel = new HashSet<>();
    /** picker opened by another app (QuickChat): only these rows can be ticked (null = everything); rows that cannot be ticked show no circle */
    java.util.function.Predicate<FileItem> selectable;
    /** picker: rows drawn faded because they can never be selected here (e.g. files while only folders are wanted) */
    java.util.function.Predicate<FileItem> dim;
    boolean canSel(FileItem i) { return i != null && i.header == null && (selectable == null || selectable.test(i)); }
    boolean grid, hideNames, showMore, selMode, search, noSelect;
    boolean compact;   // Recent page: a little smaller text
    boolean edge;      // Recent Images / Videos grid: the tiles run edge to edge inside the day card (outer corners follow the card)
    int gridSpan = 3;  // columns of the grid (needed to know which tile sits in which corner)
    boolean smallDot;  // tag dot a bit smaller (everywhere except Device storage and the Tags page)
    private String[] hl;   // search words to highlight inside the file names (lower case), null = none

    /** highlight these words in the names; repaints only the names */
    void setHighlight(String[] words) {
        String[] n = words == null || words.length == 0 ? null : words;
        if (Arrays.equals(n, hl)) return;
        hl = n;
        notifyItemRangeChanged(0, items.size(), "hl");
    }

    boolean hlHeaders;   // Tags page: the tag names (headers) are searched too, so they get the highlight as well

    /** the text with the search words painted (plain text when nothing matches) */
    private CharSequence marked(String text) {
        if (hl == null || ctx == null || text == null) return text;
        android.text.SpannableString sp = new android.text.SpannableString(text);
        int bg = ColorUtils.setAlphaComponent(primary, 70);
        boolean any = false;
        final int n = text.length();
        for (String w : hl) {
            final int wl = w == null ? 0 : w.length();
            if (wl == 0) continue;
            // matched on the REAL text (ignoring case): a lower-cased copy can be longer than the name ("\u0130" -> 2 chars) and its positions would fall outside the name
            for (int i = 0; i + wl <= n; ) {
                if (text.regionMatches(true, i, w, 0, wl)) {
                    sp.setSpan(new android.text.style.BackgroundColorSpan(bg), i, i + wl, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sp.setSpan(new android.text.style.ForegroundColorSpan(primary), i, i + wl, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    any = true; i += wl;
                } else i++;
            }
        }
        return any ? sp : text;
    }

    private void bindName(VH h, FileItem it) {
        if (h.name == null) return;
        if (it.header != null) { if (hlHeaders && it.moreKey == null) h.name.setText(marked(it.header)); return; }
        h.name.setText(marked(it.name));
    }

    @Override public void onViewRecycled(@androidx.annotation.NonNull VH h) {
        super.onViewRecycled(h);
        cancelThumb(h);
        h.itemView.animate().cancel();   // a row that was still rising (list <-> grid) is put back before it is reused
        h.itemView.setAlpha(1f); h.itemView.setTranslationY(0f);
    }
    /** a row that leaves the screen while it is still rising in (alpha 0 / shifted) is put back, so it can never come back blank */
    @Override public void onViewDetachedFromWindow(@androidx.annotation.NonNull VH h) {
        super.onViewDetachedFromWindow(h);
        h.itemView.animate().cancel();
        h.itemView.setAlpha(dragDim && h.getBindingAdapterPosition() >= 0 && h.getBindingAdapterPosition() < items.size()
                && sel.contains(items.get(h.getBindingAdapterPosition())) ? 0.4f : 1f);
        h.itemView.setTranslationY(0f);
    }
    int labelKind = -1, sortHint = -1;   // what the fast scroller bubble shows when there are no day headers: 0 letter, 1 month, 2 size
    final L l;
    private Map<String, Integer> tagMap = new HashMap<>();   // path -> colour index (see Utils.TAG_COLORS)

    private Context ctx;
    private RecyclerView rvRef;
    private ColorDrawable placeholder;
    private int high, primary, secondary, selBg, selBgClear;
    private Interpolator decel;
    private ShapeAppearanceModel shapeRound, shapeNone;   // thumbnails / tiles are rounded, plain icons are never clipped

    // song cover art (embedded picture), decoded off the UI thread
    private final LruCache<String, Bitmap> art = new LruCache<String, Bitmap>(6 * 1024 * 1024) {   // 6 MB, counted in bytes (was: 120 pictures of any size)
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private final Set<String> noArt = Collections.synchronizedSet(new HashSet<String>());
    private final ExecutorService artEx = artPool();
    /** 2 daemon threads that end by themselves after 4 s of rest (an adapter can be re-attached, so it is never shut down; before: 2 immortal threads per adapter) */
    private static ExecutorService artPool() {
        java.util.concurrent.ThreadPoolExecutor p = new java.util.concurrent.ThreadPoolExecutor(2, 2, 4L, java.util.concurrent.TimeUnit.SECONDS,
                new java.util.concurrent.LinkedBlockingQueue<Runnable>(), r -> { Thread t = new Thread(r, "fm-art"); t.setDaemon(true); return t; });
        p.allowCoreThreadTimeOut(true);
        return p;
    }
    private final Handler main = new Handler(Looper.getMainLooper());

    FileAdapter(L l) { this.l = l; setHasStableIds(true); LIVE.add(this); }

    /** every adapter that exists (weak): a delete hides the files in all of them at the same moment */
    private static final java.util.Set<FileAdapter> LIVE = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<FileAdapter, Boolean>());
    private boolean quickRemove;

    /** the user confirmed a delete: the rows leave every list on screen right now (UI thread); the real delete runs behind it */
    static void hideNow(java.util.Collection<File> fs) {
        Utils.goneAdd(fs);
        for (FileAdapter a : new ArrayList<>(LIVE)) a.dropGone();
    }
    private void dropGone() {
        if (items.isEmpty()) return;
        quickRemove = true;
        try { update(new ArrayList<>(items)); } finally { quickRemove = false; }
    }

    /** reload the colour tags and repaint the dots (no flicker: only the dot changes) */
    void refreshTags() {
        if (ctx == null) return;
        Map<String, Integer> n = Utils.tags(ctx);
        if (n.equals(tagMap)) return;
        tagMap = n;
        notifyItemRangeChanged(0, items.size(), "sel");
    }

    private final SparseArray<GradientDrawable> dotCache = new SparseArray<>();
    private void bindTag(VH h, FileItem it) {
        if (h.tagdot == null) return;
        Integer c = it.pkg == null && !it.album ? tagMap.get(it.file.getAbsolutePath()) : null;
        if (c == null) { if (h.tagdot.getVisibility() != View.GONE) h.tagdot.setVisibility(View.GONE); return; }
        GradientDrawable g = dotCache.get(c);
        if (g == null) {
            g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(Utils.TAG_COLORS[c]);
            g.setStroke((int) (2 * ctx.getResources().getDisplayMetrics().density), MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorSurface, Color.WHITE));
            dotCache.put(c, g);
        }
        android.view.ViewGroup.LayoutParams dlp = h.tagdot.getLayoutParams();
        if (h.dotBase == 0) h.dotBase = dlp.width;
        int want = smallDot ? Math.round(h.dotBase * .78f) : h.dotBase;
        if (dlp.width != want) { dlp.width = want; dlp.height = want; h.tagdot.setLayoutParams(dlp); }
        if (!c.equals(h.tagdot.getTag())) { h.tagdot.setBackground(g.getConstantState() != null ? g.getConstantState().newDrawable() : g); h.tagdot.setTag(c); }
        h.tagdot.setVisibility(View.VISIBLE);
    }

    int thumbPx() { return GRID_PX; }   // one size for grid, list and search: one size = one cache entry per file (ThumbLoader)

    boolean dragDim;
    /** drag mode on / off: the selected rows fade while their files are being dragged away */
    void setDragDim(boolean on) {
        if (dragDim == on) return;
        dragDim = on;
        notifyItemRangeChanged(0, items.size(), "sel");
    }

    /** every path only once (a duplicate row makes RecyclerView with stable ids throw as soon as a row is touched) */
    private static List<FileItem> uniq(List<FileItem> n) {
        Set<String> seen = new HashSet<>();
        List<FileItem> o = new ArrayList<>(n.size());
        final boolean gone = Utils.anyGone();
        boolean dropped = false;
        for (FileItem i : n) {
            if (i == null || i.file == null) continue;
            if (gone && i.header == null && i.moreKey == null && Utils.isGone(i.file.getAbsolutePath())) { dropped = true; continue; }   // just deleted: never shown again
            if (seen.add(i.file.getAbsolutePath())) o.add(i);
        }
        if (dropped) {   // a day heading / "N more" row whose files are all gone leaves with them
            List<FileItem> c = new ArrayList<>(o.size());
            for (int k = 0; k < o.size(); k++) {
                FileItem i = o.get(k);
                boolean head = i.header != null && i.moreKey == null, more = i.moreKey != null;
                if (head) { FileItem nx = k + 1 < o.size() ? o.get(k + 1) : null; if (nx == null || (nx.header != null && nx.moreKey == null)) continue; }
                if (more) { FileItem pv = c.isEmpty() ? null : c.get(c.size() - 1); if (pv == null || (pv.header != null && pv.moreKey == null) || pv.moreKey != null) continue; }
                c.add(i);
            }
            return c;
        }
        return o;
    }
    /** changes every time the list of rows is replaced (lets a screen remember work it did for one version of the list, e.g. where each day's card starts / ends) */
    int rev;
    /** false until the first list arrived: that list (a folder / a tab / a page that just opened) rises from below, it is never a "new file" */
    private boolean loaded;

    /** a fresh list (screen opened, folder / tab / filter changed): the file and folder rows rise from below, one after the other */
    /** a screen rebuilt by a light / dark switch shows the same list again: its rows do not rise a second time */
    boolean noRise;
    private void riseFresh() {
        if (noRise) return;
        if (rvRef == null || items.isEmpty() || !android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        SlideInAnimator.mute(700);   // nothing slides in from the left meanwhile: that motion is only for a new file that appears live
        Motion.riseRows(rvRef);
    }

    void setItems(List<FileItem> n0) {
        final List<FileItem> n = uniq(n0);
        final boolean fresh = !loaded;
        loaded = true;
        // a screen that was empty and gets a few rows by itself later (a new file in an empty folder) is a live add, not a fresh list
        if (!fresh && items.isEmpty() && !n.isEmpty() && n.size() <= 12 && !SlideInAnimator.isMuted()) { update(n); return; }
        items.clear(); items.addAll(n); rev++; tDirty = true; galDirty = true; sel.clear(); notifyDataSetChanged();
        riseFresh();
    }

    static boolean same(FileItem a, FileItem b) {
        return a.dir == b.dir && a.size == b.size && a.date == b.date && a.count == b.count && a.deleted == b.deleted
                && a.moreCount == b.moreCount && a.moreOpen == b.moreOpen && a.name.equals(b.name) && Objects.equals(a.subOverride, b.subOverride) && Objects.equals(a.pkg, b.pkg) && Objects.equals(a.cover, b.cover);
    }
    static boolean sameList(List<FileItem> a, List<FileItem> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++)
            if (!a.get(i).file.getAbsolutePath().equals(b.get(i).file.getAbsolutePath()) || !same(a.get(i), b.get(i))) return false;
        return true;
    }

    /** replaces the list with a smooth diff (no flicker, no scroll jump); keeps the selection by path */
    void update(final List<FileItem> n0) {
        if (!loaded) { setItems(n0); return; }   // the very first list of a screen: it rises from below (it never slides in from the left)
        final List<FileItem> n = uniq(n0);
        if (sameList(items, n)) return;
        final boolean galBefore = gallery();
        final List<FileItem> old = new ArrayList<>(items);
        final Map<String, Boolean> wasLast = new HashMap<>();
        if (old.size() != n.size())   // (only used when the number of rows changed: no map of every path on the UI thread for a refresh that changes none)
            for (int k = 0; k < old.size(); k++) wasLast.put(old.get(k).file.getAbsolutePath(), isLast(old, k));
        Set<String> keep = new HashSet<>();
        for (FileItem i : sel) keep.add(i.file.getAbsolutePath());
        Map<String, Integer> oldTile = null;   // edge mode: tiles that end up in another corner / row must repaint their clip
        if (edge && grid) {
            ensureTiles();
            oldTile = new HashMap<>();
            for (int k = 0; k < old.size(); k++) if (old.get(k).header == null && k < tMask.length) oldTile.put(old.get(k).file.getAbsolutePath(), tMask[k]);
        }
        // How different are the two lists? Typing in Search swaps up to 3000 rows for 3000 other ones on EVERY letter, and the diff of two lists that share
        // nothing is ~(N+M)^2 steps on the UI thread = the screen froze while typing. Many rows differ -> no diff, the rows are simply bound again
        // (Search lets them rise from below anyway). A refresh that changes a few rows keeps the smooth diff.
        int common = 0;
        boolean sameOrder = true;   // do the rows that stay come in the same order? (no = sorted / grouped differently)
        {
            HashSet<String> oldPaths = new HashSet<>(old.size() * 2), newPaths = new HashSet<>(n.size() * 2);
            for (int k = 0; k < old.size(); k++) oldPaths.add(old.get(k).file.getAbsolutePath());
            for (int k = 0; k < n.size(); k++) newPaths.add(n.get(k).file.getAbsolutePath());
            List<String> seqOld = new ArrayList<>(), seqNew = new ArrayList<>();
            for (int k = 0; k < old.size(); k++) { String q = old.get(k).file.getAbsolutePath(); if (newPaths.contains(q)) seqOld.add(q); }
            for (int k = 0; k < n.size(); k++) { String q = n.get(k).file.getAbsolutePath(); if (oldPaths.contains(q)) { common++; seqNew.add(q); } }
            // how many of the rows that stay changed their relative place? One file that moves (its date changed) is a live change; many = sorted differently
            sameOrder = seqOld.equals(seqNew) || movedRows(seqOld, seqNew) <= Math.max(3, seqNew.size() / 5);
        }
        final boolean bigChange = old.size() + n.size() - 2 * common > 600;
        // Not a live change: another list replaced this one (filter / tab / search), or the same rows came in another order (sort). Those rise from below.
        final boolean replaced = !quickRemove && (old.isEmpty() ? n.size() > 12 : (common == 0 || bigChange || common * 2 < Math.max(old.size(), n.size()) || !sameOrder));
        if (replaced) SlideInAnimator.mute(700);
        DiffUtil.DiffResult r = bigChange ? null : DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return old.size(); }
            @Override public int getNewListSize() { return n.size(); }
            @Override public boolean areItemsTheSame(int o, int w) {
                return old.get(o).file.getAbsolutePath().equals(n.get(w).file.getAbsolutePath());
            }
            @Override public boolean areContentsTheSame(int o, int w) { return same(old.get(o), n.get(w)); }
        }, false);
        items.clear(); items.addAll(n); rev++; tDirty = true; galDirty = true;
        sel.clear();
        if (!keep.isEmpty()) for (FileItem i : items) if (keep.contains(i.file.getAbsolutePath())) sel.add(i);
        if (n.size() > old.size()) {   // the slide-in from the left is only for NEW files / folders: the old rows all stay and rows were only added
            Set<String> now = new HashSet<>();
            for (FileItem i : n) now.add(i.file.getAbsolutePath());
            boolean onlyAdded = true;
            for (FileItem i : old) if (!now.contains(i.file.getAbsolutePath())) { onlyAdded = false; break; }
            if (onlyAdded && !replaced) SlideInAnimator.arm();   // a NEW file / folder while the screen is open: the only thing that slides in from the left
        }
        if (r == null) { notifyDataSetChanged(); if (replaced) riseFresh(); return; }
        try { r.dispatchUpdatesTo(this); } catch (RuntimeException e) { Utils.log(e); notifyDataSetChanged(); if (replaced) riseFresh(); return; }
        if (gallery() != galBefore) { notifyDataSetChanged(); if (replaced) riseFresh(); return; }   // gallery <-> normal grid: every tile is drawn again
        if (replaced) riseFresh();
        if (edge && grid && !items.isEmpty() && items.get(0).header != null) notifyItemChanged(0, "sel");   // the first heading never steps up (its margin is re-read)
        if (oldTile != null) {
            ensureTiles();
            for (int k = 0; k < items.size() && k < tMask.length; k++) {
                if (items.get(k).header != null) continue;
                Integer w = oldTile.get(items.get(k).file.getAbsolutePath());
                if (w != null && w != tMask[k]) notifyItemChanged(k, "shape");
            }
        }
        if (old.size() != n.size()) {   // only the rows that became / stopped being the last of a day repaint their divider
            for (int k = 0; k < items.size(); k++) {
                Boolean w = wasLast.get(items.get(k).file.getAbsolutePath());
                if (w != null && w != isLast(items, k)) notifyItemChanged(k, "div");
            }
        }
    }
    /** rows of seqNew that are not part of the longest run that keeps the order of seqOld (= how many rows really changed their place) */
    private static int movedRows(List<String> seqOld, List<String> seqNew) {
        Map<String, Integer> at = new HashMap<>();
        for (int k = 0; k < seqOld.size(); k++) at.put(seqOld.get(k), k);
        int[] tail = new int[seqNew.size()]; int len = 0;
        for (String q : seqNew) {
            Integer v = at.get(q);
            if (v == null) continue;
            int lo = 0, hi = len;
            while (lo < hi) { int mid = (lo + hi) >>> 1; if (tail[mid] < v) lo = mid + 1; else hi = mid; }
            tail[lo] = v;
            if (lo == len) len++;
        }
        return seqNew.size() - len;
    }
    private static boolean isLast(List<FileItem> l, int p) { return p + 1 >= l.size() || l.get(p + 1).header != null; }   // the last row of a day: no line under it (also when the "N more" button follows)

    /** the line under row p is hidden when it is the last row, when p is ticked, or when the row below is ticked (so a ticked row has no line above or below) */
    private boolean divHidden(int p, boolean selfTicked) {
        if (isLast(items, p) || selfTicked) return true;
        int dn = vNeighbour(p, 1);
        return selMode && dn >= 0 && items.get(dn).header == null && sel.contains(items.get(dn));
    }

    /** thin line under each list row, except the last row of a section / of the whole list */
    private void bindDivider(VH h, int p) {
        if (h.divider == null) return;
        boolean self = selMode && items.get(p).header == null && sel.contains(items.get(p));
        int v = grid || divHidden(p, self) ? View.INVISIBLE : View.VISIBLE;   // ticked rows: no line above or below
        if (h.divider.getVisibility() != v) h.divider.setVisibility(v);
    }

    /** grid caption: folders "N items", files their size */
    private static String gridSub(FileItem it) {
        if (it.album && it.subOverride != null) return it.subOverride;
        if (it.dir) return it.count < 0 ? "" : it.count + (it.count == 1 ? " item" : " items");
        return Utils.fmt(it.size);
    }

    /** selection mode on/off: hides the row menus and animates the check marks */
    void setSelMode(boolean on) {
        if (selMode == on) return;
        selMode = on;
        notifyItemRangeChanged(0, items.size(), "sel");
    }
    void toggle(FileItem i) {
        if (i == null || !canSel(i)) return;
        if (!sel.remove(i)) sel.add(i);
        int p = items.indexOf(i);
        if (p >= 0) notifyItemChanged(p, "sel");
        int up = p >= 0 ? vNeighbour(p, -1) : -1, down = p >= 0 ? vNeighbour(p, 1) : -1;   // the row above / below in the SAME column (horizontal view flows the list into columns)
        if (up >= 0) notifyItemChanged(up, "div");   // the line above a ticked row goes too
        if (down >= 0) notifyItemChanged(down, "div");   // (and its corners merge with the row below)
        refreshHeaders();
    }
    void selectAll() { for (FileItem i : items) if (canSel(i)) sel.add(i); notifyItemRangeChanged(0, items.size(), "sel"); }
    void clearSel() { if (sel.isEmpty()) return; sel.clear(); notifyItemRangeChanged(0, items.size(), "sel"); }
    FileItem find(String path) { for (FileItem i : items) if (i.file.getAbsolutePath().equals(path)) return i; return null; }

    // ---------------- edge-to-edge tiles (Recent: Images / Videos inside the day cards) ----------------
    private static final int C_TL = 1, C_TR = 2, C_BL = 4, C_BR = 8, GAP_R = 16, GAP_B = 32, SOLO = 64;
    private int[] tMask = new int[0];   // per item: corner bits + "has a neighbour to the right / below" + width in columns (bits 8..11)
    private boolean tDirty = true;
    private final SparseArray<ShapeAppearanceModel> edgeShapes = new SparseArray<>();

    /** switch edge-to-edge tiles on / off (and tell the adapter how many columns the grid has) */
    void setEdge(boolean on, int span) {
        if (edge == on && gridSpan == span) return;
        edge = on; gridSpan = span; tDirty = true; galDirty = true;
        notifyDataSetChanged();
    }

    /** which corner / gap bits and how many columns wide the tile at p is (the last, short row of a day is stretched to fill the card) */
    private void ensureTiles() {
        int n = items.size();
        if (!tDirty && tMask.length == n) return;
        tDirty = false;
        tMask = new int[n];
        int sp = Math.max(1, gridSpan), p = 0;
        while (p < n) {
            if (items.get(p).header != null) { p++; continue; }
            int q = p;
            while (q < n && items.get(q).header == null) q++;
            boolean hasMore = q < n && items.get(q).moreKey != null;   // an "N more" row closes the card: the last tiles are not in its corners
            int cnt = q - p, rows = (cnt + sp - 1) / sp;
            for (int k = 0; k < cnt; k++) {
                int row = k / sp, col = k % sp;
                int inRow = row == rows - 1 ? cnt - row * sp : sp;
                int span = 1, m = 0;
                if (inRow < sp) { span = sp / inRow + (col < sp % inRow ? 1 : 0); if (inRow == 1) m |= SOLO; }
                if (row == 0) { if (col == 0) m |= C_TL; if (col == inRow - 1) m |= C_TR; }
                if (row == rows - 1 && !hasMore) { if (col == 0) m |= C_BL; if (col == inRow - 1) m |= C_BR; }
                if (col < inRow - 1) m |= GAP_R;
                if (row < rows - 1) m |= GAP_B;
                tMask[p + k] = m | (span << 8);
            }
            p = q;
        }
    }
    /** columns this item takes in the grid (1, except the short last row in edge mode) */
    int tileSpan(int p) {
        if (!edge || !grid || p < 0 || p >= items.size() || items.get(p).header != null) return 1;
        ensureTiles();
        return Math.max(1, (tMask[p] >> 8) & 15);
    }
    /** corner / gap bits of the tile at p (0 when not in edge mode) */
    int tileBits(int p) {
        if (!edge || !grid || p < 0 || p >= items.size() || items.get(p).header != null) return 0;
        ensureTiles();
        return tMask[p] & 0xFF;
    }
    private ShapeAppearanceModel edgeShape(int bits) {
        int k = bits & 15;
        ShapeAppearanceModel m = edgeShapes.get(k);
        if (m == null) {
            float r = 24 * ctx.getResources().getDisplayMetrics().density;   // = the day card's corner radius
            m = ShapeAppearanceModel.builder()
                    .setTopLeftCornerSize((k & C_TL) != 0 ? r : 0f).setTopRightCornerSize((k & C_TR) != 0 ? r : 0f)
                    .setBottomLeftCornerSize((k & C_BL) != 0 ? r : 0f).setBottomRightCornerSize((k & C_BR) != 0 ? r : 0f).build();
            edgeShapes.put(k, m);
        }
        return m;
    }

    /** ShapeableImageView.setShapeAppearanceModel rebuilds the clip path and redraws: only done when the tile really gets another shape */
    private static void setShapeOnce(ShapeableImageView iv, ShapeAppearanceModel m) {
        if (iv.getShapeAppearanceModel() != m) iv.setShapeAppearanceModel(m);
    }

    /** thumbnail clip + background: rounded tile (list / folders), square tile (normal grid) or a tile whose outer corners follow the card */
    private void shape(VH h, FileItem it, int p) {
        boolean tg = tight(it), ed = tg && edge && p >= 0;
        int key = ed ? 100 + (tileBits(p) & 15) : tg ? 1 : 2;
        if (h.round && h.tileBg && h.shapeKey == key) return;
        h.shapeKey = key; h.round = true; h.tileBg = true;
        setShapeOnce(h.thumb, ed ? edgeShape(key - 100) : tg ? shapeNone : shapeRound);
        if (ed) h.thumb.setBackground(null);   // nothing square may peek out behind a rounded corner
        else h.thumb.setBackgroundResource(tg ? R.drawable.bg_tile_sq : R.drawable.bg_tile);
    }

    /** grid tile box: margins, aspect ratio and the video length label's distance from the corner */
    private void bindTileBox(VH h, FileItem it, int p) {
        if (!grid) return;
        boolean tg = tight(it), ed = tg && edge;
        float d = ctx.getResources().getDisplayMetrics().density;
        float cr = tg ? 0f : h.cardR;
        if (ed && p >= 0) {   // a ticked tile in a corner of the day card: its tonal background follows the card's rounded corner (never a square sticking out)
            int eb = tileBits(p) & 15;
            if (!h.edgeCard || h.edgeBits != eb) { h.edgeCard = true; h.edgeBits = eb; h.card.setShapeAppearanceModel(edgeShape(eb)); }
        } else if (h.edgeCard || h.card.getRadius() != cr) { h.edgeCard = false; h.card.setRadius(cr); }
        ViewGroup.LayoutParams lp0 = h.card.getLayoutParams();
        if (lp0 instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) lp0;
            // normal grid: hairline between pictures. Edge mode: no margin at all (the hairlines are drawn by the page, so every tile is exactly the same size)
            int mm = ed ? 0 : tg ? Math.max(1, Math.round(d * .5f)) : h.m0;
            if (lp.leftMargin != mm || lp.topMargin != mm || lp.rightMargin != mm || lp.bottomMargin != mm) { lp.setMargins(mm, mm, mm, mm); h.card.setLayoutParams(lp); }
        }
        if (h.thumb.getLayoutParams() instanceof androidx.constraintlayout.widget.ConstraintLayout.LayoutParams) {
            androidx.constraintlayout.widget.ConstraintLayout.LayoutParams tl = (androidx.constraintlayout.widget.ConstraintLayout.LayoutParams) h.thumb.getLayoutParams();
            // pictures / videos are a little smaller than the folder tiles (10 dp of air all round; the row keeps the same height, so the names line up)
            int im = it.cover == null && !it.album && isThumb(it) && !tg ? Math.round(10 * d) : 0;
            if (tl.leftMargin != im || tl.topMargin != im || tl.rightMargin != im || tl.bottomMargin != im) { tl.setMargins(im, im, im, im); h.thumb.setLayoutParams(tl); }
            String ratio = "1:1";
            if (ed) {   // a stretched tile keeps the height of a normal tile
                int sp = tileSpan(p);
                ratio = sp <= 1 ? "1:1" : (tileBits(p) & SOLO) != 0 ? "2:1" : sp + ":1";
            }
            if (!ratio.equals(tl.dimensionRatio)) { tl.dimensionRatio = ratio; h.thumb.setLayoutParams(tl); }
        }
        if (h.dur != null && h.dur.getLayoutParams() instanceof androidx.constraintlayout.widget.ConstraintLayout.LayoutParams) {
            // a tile in one of the card's rounded corners keeps the label further in, so it never pokes out of the curve
            int want = Math.round((ed && (tileBits(p) & C_BL) != 0 ? 9 : 6) * d);
            androidx.constraintlayout.widget.ConstraintLayout.LayoutParams dl = (androidx.constraintlayout.widget.ConstraintLayout.LayoutParams) h.dur.getLayoutParams();
            if (dl.getMarginStart() != want || dl.bottomMargin != want) { dl.setMarginStart(want); dl.bottomMargin = want; h.dur.setLayoutParams(dl); }
        }
    }

    /**
     * day headings / the "N more" button.
     * Heading: its text always sits at the same x and (relative to its card) the same y, in list AND in grid - in the edge-to-edge
     * picture grid the tiles start at the card edge, so the heading steps in / overlaps by exactly the difference.
     * "N more" button: as wide as the day card (negative margins = the card's overhang), no gap above or below.
     */
    /** top margin of the heading at p (edge-to-edge grid: it overlaps the card above by the card's 4 dp of air) */
    int headingTopMargin(int p) {
        return edge && grid && p > 0 && ctx != null ? -Math.round(4 * ctx.getResources().getDisplayMetrics().density) : 0;
    }

    private void bindRowEdge(VH h, boolean heading, int p) {
        ViewGroup.LayoutParams lp0 = h.itemView.getLayoutParams();
        if (!(lp0 instanceof ViewGroup.MarginLayoutParams) || ctx == null) return;
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) lp0;
        float d = ctx.getResources().getDisplayMetrics().density;
        boolean on = edge && grid;
        int pl = rvRef != null ? rvRef.getPaddingLeft() : 0, side, top, bot;
        if (heading) {
            side = on ? Math.round(8 * d) : grid ? Math.round(Math.max(0f, 6 * d - pl)) : 0;   // grid heading keeps its x when the pictures run edge to edge (list padding 0)
            top = headingTopMargin(p);   // the card above ends flush with its tiles; the list's card ends 4 dp lower
            bot = on ? -Math.round(4 * d) : 0;            // the tiles start flush with the card; the list's card starts 4 dp higher
        } else {
            float inset = on ? pl : grid ? Math.max(0f, pl - 8 * d) : 8 * d;   // = where FilePage.groupCards draws the card's edge
            side = Math.round(inset - pl); top = 0; bot = 0;
        }
        if (lp.getMarginStart() != side || lp.getMarginEnd() != side || lp.topMargin != top || lp.bottomMargin != bot) {
            lp.setMarginStart(side); lp.setMarginEnd(side); lp.topMargin = top; lp.bottomMargin = bot; h.itemView.setLayoutParams(lp);   // relative margins
        }
    }

    /** every adapter has its own row types (low 3 bits = the kind of row, the rest = this adapter): result pages share one recycled-view pool, and a row made by
     *  another page's adapter must never be handed to this one - its taps would read the OTHER page's list (a tap in Photos opened a file of All) */
    private static int nextUid = 1;
    private final int uid = (nextUid++ & 0xFFFFF) << 3;
    static int kindOf(int viewType) { return viewType & 7; }
    @Override public int getItemViewType(int p) { FileItem it = items.get(p); return uid | (it.moreKey != null ? 4 : it.header != null ? 3 : (grid ? 1 : (search ? 2 : 0))); }
    private final Map<String, Long> idMap = new HashMap<>();
    private long idNext = 1;
    /** one unique number per path (the old path.hashCode() could give two different rows the same id = crash) */
    @Override public long getItemId(int p) {
        if (p < 0 || p >= items.size()) return RecyclerView.NO_ID;
        FileItem it = items.get(p);
        String k = it.file == null ? "#" + System.identityHashCode(it) : it.file.getAbsolutePath();
        Long v = idMap.get(k);
        if (v == null) { v = idNext++; idMap.put(k, v); }
        return v;
    }

    @Override public void onAttachedToRecyclerView(@NonNull RecyclerView rv) {
        ctx = rv.getContext(); rvRef = rv;
        rv.removeItemDecoration(mergeDeco); rv.addItemDecoration(mergeDeco);
        high = MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorSurfaceContainerHigh, 0xFFE0E0E0);
        primary = MaterialColors.getColor(ctx, androidx.appcompat.R.attr.colorPrimary, 0xFF006D3B);
        secondary = MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorSecondary, 0xFF4A6360);
        selBg = MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorSecondaryContainer, 0xFFD0E8E0);
        selBg = ColorUtils.setAlphaComponent(selBg, 215);   // clearly visible highlight
        selBgClear = ColorUtils.setAlphaComponent(selBg, 0);
        decel = AnimationUtils.loadInterpolator(ctx, R.interpolator.m3_emphasized_decelerate);
        float d = ctx.getResources().getDisplayMetrics().density;
        shapeRound = ShapeAppearanceModel.builder().setAllCornerSizes(12 * d).build();
        shapeNone = ShapeAppearanceModel.builder().setAllCornerSizes(0f).build();
        placeholder = new ColorDrawable(high);
        tagMap = Utils.tags(ctx);
        // official Glide list preloading (recyclerview-integration): the pictures just ahead of the scroll direction are loaded into Glide's cache
        if (preloader != null) rv.removeOnScrollListener(preloader);   // (the adapter can be attached again: never two listeners)
        preloader = new com.bumptech.glide.integration.recyclerview.RecyclerViewPreloader<FileItem>(
                com.bumptech.glide.Glide.with(rv), preloadModels, new com.bumptech.glide.util.FixedPreloadSizeProvider<FileItem>(GRID_PX, GRID_PX), PRELOAD_AHEAD);
        rv.addOnScrollListener(preloader);
    }

    // ---------------- picture preloading: Glide's RecyclerViewPreloader (official recyclerview-integration) ----------------
    /** how many tiles ahead of the scroll direction are loaded into Glide's cache */
    private static final int PRELOAD_AHEAD = 30;   // pictures made this many tiles ahead of the scroll (the bigger memory cache holds them)
    private RecyclerView.OnScrollListener preloader;
    private final com.bumptech.glide.ListPreloader.PreloadModelProvider<FileItem> preloadModels = new com.bumptech.glide.ListPreloader.PreloadModelProvider<FileItem>() {
        @NonNull @Override public List<FileItem> getPreloadItems(int position) {
            if (position < 0 || position >= items.size()) return Collections.emptyList();
            FileItem it = items.get(position);
            if (it.header != null || it.moreKey != null || it.icon != null || !isThumb(it)) return Collections.emptyList();
            if (SvgLoader.is((it.cover != null ? it.cover : it.file).getName())) return Collections.emptyList();
            return Collections.singletonList(it);
        }
        @Nullable @Override public com.bumptech.glide.RequestBuilder<?> getPreloadRequestBuilder(@NonNull FileItem it) {
            File tf = it.cover != null ? it.cover : it.file;
            return ThumbLoader.request(com.bumptech.glide.Glide.with(ctx), tf, it.uri, Utils.isVideo(tf.getName()), thumbPx(), it.cover != null ? 0L : it.date);
        }
    };

    @Override public void onDetachedFromRecyclerView(@NonNull RecyclerView rv) {
        super.onDetachedFromRecyclerView(rv);
        if (preloader != null) rv.removeOnScrollListener(preloader);
        preloader = null;
    }

    @NonNull @Override public VH onCreateViewHolder(@NonNull ViewGroup parent, int vt) {
        final int t = kindOf(vt);
        RecyclerView.RecycledViewPool pl = parent instanceof RecyclerView ? ((RecyclerView) parent).getRecycledViewPool() : null;
        if (pl != null && t < 3) pl.setMaxRecycledViews(vt, t == 1 ? 64 : 48);
        View v = LayoutInflater.from(parent.getContext())
                .inflate(t == 4 ? R.layout.item_more : t == 3 ? R.layout.item_section : (t == 1 ? R.layout.item_file_grid : (t == 2 ? R.layout.item_file_search : R.layout.item_file_list)), parent, false);
        if (t == 1) ((MaterialCardView) v).setCardBackgroundColor(Color.TRANSPARENT); // grid: no card behind the tile either
        return new VH(v);
    }

    /** selected look (Google Files style): tonal row + round check replacing the icon (list), inset tile + check badge (grid) */
    private void applySel(VH h, FileItem it, boolean animate) {
        if (it.header != null) { bindHeader(h, it, h.getBindingAdapterPosition(), animate); return; }
        boolean c = sel.contains(it);
        if (h.defRipple != null) h.card.setRippleColor(selMode ? ColorStateList.valueOf(Color.TRANSPARENT) : h.defRipple);   // no dark touch effect while selecting
        h.itemView.setAlpha(dragDim && c ? 0.4f : (dim != null && dim.test(it) ? 0.4f : 1f));   // drag mode: the lifted files stay behind faded; picker: rows that cannot be chosen are faded
        if (h.more != null) pop(h.more, showMore && !selMode, animate);
        if (h.selwrap != null) pop(h.selwrap, selMode && !grid && canSel(it), animate);
        boolean was = h.checked;
        h.checked = c;
        if (!animate || was == c) { if (!animate) selNow(h, c); return; }
        selAnim(h, c);
    }

    /** shows / hides a small control with a quick fade + scale (instant when animate is false) */
    private void pop(final View v, boolean show, boolean animate) {
        boolean vis = v.getVisibility() == View.VISIBLE;
        if (!animate) {
            v.animate().cancel();
            v.setAlpha(1f); v.setScaleX(1f); v.setScaleY(1f);
            v.setVisibility(show ? View.VISIBLE : View.GONE);
            return;
        }
        if (show) {
            if (vis && v.getAlpha() == 1f) return;
            v.animate().cancel();
            if (!vis) { v.setAlpha(0f); v.setScaleX(.4f); v.setScaleY(.4f); v.setVisibility(View.VISIBLE); }
            v.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(Motion.SOFT).start();
        } else {
            if (!vis) return;
            v.animate().cancel();
            v.animate().alpha(0f).scaleX(.4f).scaleY(.4f).setDuration(190).setInterpolator(Motion.LEAVE)
                    .withEndAction(() -> { v.setVisibility(View.GONE); v.setAlpha(1f); v.setScaleX(1f); v.setScaleY(1f); }).start();
        }
    }

    // ---------------- ticked neighbours merge into one card (list rows) ----------------
    /**
     * The row directly above (dir = -1) / below (dir = 1) row p, or -1. One column (vertical view): simply p-1 / p+1.
     * Several columns (horizontal view): the next item in the SAME column, so ticked rows merge top / bottom exactly like in the vertical list
     * (they used to look at the item beside them, which is not touching them).
     */
    private int vNeighbour(int p, int dir) {
        if (p < 0 || p >= items.size()) return -1;
        RecyclerView.LayoutManager lm = rvRef != null ? rvRef.getLayoutManager() : null;
        if (grid || !(lm instanceof GridLayoutManager) || ((GridLayoutManager) lm).getSpanCount() <= 1) {
            int q = p + dir;
            return q >= 0 && q < items.size() && items.get(q).header == null ? q : -1;
        }
        GridLayoutManager gm = (GridLayoutManager) lm;
        int span = gm.getSpanCount();
        GridLayoutManager.SpanSizeLookup lk = gm.getSpanSizeLookup();
        int col = lk.getSpanIndex(p, span);
        for (int q = p + dir, n = 0; q >= 0 && q < items.size() && n < span; q += dir, n++) {
            if (items.get(q).header != null) return -1;
            if (lk.getSpanIndex(q, span) == col) return q;
        }
        return -1;
    }

    private boolean tickedAt(int p) { return p >= 0 && p < items.size() && items.get(p).header == null && items.get(p).moreKey == null && sel.contains(items.get(p)); }

    /** rows that are ticked and touch a ticked row above / below get small 5 dp corners there (animated); a thin gap stays between them */
    private void mergeFit(VH h, int p, boolean animate) {
        if (h.card == null || grid || p < 0 || p >= items.size() || ctx == null) return;   // (grid tiles keep their own shapes)
        boolean on = !grid && selMode && tickedAt(p);
        float tt = on && tickedAt(vNeighbour(p, -1)) ? 1f : 0f, bt = on && tickedAt(vNeighbour(p, 1)) ? 1f : 0f;   // above / below = the same column (horizontal: 2+ columns), exactly like the one-column vertical list
        if (h.mergeAnim != null) h.mergeAnim.cancel();
        if (!animate || !h.itemView.isAttachedToWindow()) { h.topT = tt; h.botT = bt; mergeShape(h); return; }
        if (h.topT == tt && h.botT == bt) return;
        final float t0 = h.topT, b0 = h.botT, t1 = tt, b1 = bt;
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(260); a.setInterpolator(Motion.SOFT);
        a.addUpdateListener(x -> {
            float f = (float) x.getAnimatedValue();
            h.topT = t0 + (t1 - t0) * f; h.botT = b0 + (b1 - b0) * f;
            mergeShape(h);
            if (rvRef != null) rvRef.invalidate();   // (not invalidateItemDecorations: it throws while the list is laying out, and the first frame runs inside onBind)
        });
        h.mergeAnim = a; a.start();
    }

    private void mergeShape(VH h) {
        float r = h.cardR;
        float m = Math.min(r, 5 * (ctx != null ? ctx.getResources().getDisplayMetrics().density : 3f));   // touching sides of neighbouring ticked rows: 5 dp
        float tc = r + (m - r) * h.topT, bc = r + (m - r) * h.botT;
        if (h.mTc == tc && h.mBc == bc) return;   // the card already has exactly these corners: nothing to rebuild (this ran for EVERY row that was drawn, ticked or not)
        h.mTc = tc; h.mBc = bc;
        h.card.setShapeAppearanceModel(ShapeAppearanceModel.builder()
                .setTopLeftCornerSize(tc).setTopRightCornerSize(tc)
                .setBottomLeftCornerSize(bc).setBottomRightCornerSize(bc).build());
    }

    /** fills the thin gap between two merged rows with the same tint, so the two cards become one */
    private final RecyclerView.ItemDecoration mergeDeco = new RecyclerView.ItemDecoration() {
        private final android.graphics.Paint paint = new android.graphics.Paint();
        @Override public void onDraw(@NonNull android.graphics.Canvas c, @NonNull RecyclerView parent, @NonNull RecyclerView.State st) {
            if (true) return;   // ticked neighbours stay separate cards with a thin gap between them (no fill)
            for (int k = 0; k < parent.getChildCount(); k++) {
                View ch = parent.getChildAt(k);
                if (ch == null) continue;
                RecyclerView.ViewHolder vh = parent.getChildViewHolder(ch);
                if (!(vh instanceof VH) || ((VH) vh).botT <= 0f) continue;
                int p = vh.getBindingAdapterPosition();
                RecyclerView.ViewHolder nx = p < 0 ? null : parent.findViewHolderForAdapterPosition(p + 1);
                if (!(nx instanceof VH)) continue;
                VH a = (VH) vh, b = (VH) nx;
                float t = Math.min(a.botT, b.topT);
                if (t <= 0f) continue;
                float top = ch.getBottom() + ch.getTranslationY() - 1f, bot = nx.itemView.getTop() + nx.itemView.getTranslationY() + 1f;
                if (bot <= top) continue;
                int al = Math.min(Color.alpha(a.bg), Color.alpha(b.bg));
                paint.setColor(ColorUtils.setAlphaComponent(selBg, Math.round(al * t)));
                c.drawRect(ch.getLeft() + ch.getTranslationX(), top, ch.getRight() + ch.getTranslationX(), bot, paint);
            }
        }
    };

    /** the line under a row is hidden while that row is ticked */
    private void selDivider(VH h, boolean c) {
        if (h.divider == null || grid) return;
        int p = h.getBindingAdapterPosition();
        if (p < 0 || p >= items.size()) return;
        int v = divHidden(p, c) ? View.INVISIBLE : View.VISIBLE;
        if (h.divider.getVisibility() != v) h.divider.setVisibility(v);
    }

    private void cancelSel(VH h) {
        if (h.bgAnim != null) h.bgAnim.cancel();
        h.check.animate().cancel(); h.thumb.animate().cancel();
    }

    private void selNow(VH h, boolean c) {
        if (h.bgAnim != null && h.bgAnim.isRunning()) h.bgAnim.cancel();
        if (h.animating) { h.check.animate().cancel(); h.thumb.animate().cancel(); h.animating = false; }
        int bg = c ? selBg : selBgClear;
        selDivider(h, c);
        if (h.bg != bg) { h.bg = bg; h.card.setCardBackgroundColor(bg); }
        int vis = c ? View.VISIBLE : View.GONE;
        if (h.check.getVisibility() != vis) h.check.setVisibility(vis);
        float cs = c ? 1f : 0f;
        if (h.check.getScaleX() != cs) { h.check.setScaleX(cs); h.check.setScaleY(cs); }
        if (grid) {
            float t = c ? .86f : 1f;
            if (h.thumb.getScaleX() != t) { h.thumb.setScaleX(t); h.thumb.setScaleY(t); }
            if (h.dur != null && h.dur.getScaleX() != t) { h.dur.setScaleX(t); h.dur.setScaleY(t); }   // the length label stays glued to the shrunk picture
        }
    }

    private void selAnim(final VH h, final boolean c) {
        cancelSel(h); h.animating = true;
        selDivider(h, c);
        int from = c ? selBgClear : selBg;
        int to = c ? selBg : selBgClear;
        ValueAnimator a = ValueAnimator.ofObject(new ArgbEvaluator(), from, to);
        a.setDuration(260); a.setInterpolator(Motion.SOFT);
        a.addUpdateListener(x -> { h.bg = (Integer) x.getAnimatedValue(); h.card.setCardBackgroundColor(h.bg); });
        h.bgAnim = a; a.start();

        h.check.setVisibility(View.VISIBLE);
        h.check.animate().scaleX(c ? 1f : 0f).scaleY(c ? 1f : 0f).setDuration(c ? 260 : 180).setInterpolator(c ? Motion.SOFT : Motion.LEAVE)
                .withEndAction(() -> { if (!h.checked) h.check.setVisibility(View.GONE); }).start();
        if (grid) {
            float t = c ? .86f : 1f;
            h.thumb.animate().scaleX(t).scaleY(t).setDuration(260).setInterpolator(Motion.SOFT).start();
            if (h.dur != null) h.dur.animate().scaleX(t).scaleY(t).setDuration(260).setInterpolator(Motion.SOFT).start();
        }
    }

    // ---------------- date section headers (Today / Yesterday ...) with a select-all circle ----------------
    private void bindHeader(VH h, FileItem it, int p, boolean animate) {
        bindRowEdge(h, true, p);
        h.name.setText(hlHeaders ? marked(it.header) : it.header);
        if (h.size != (compact ? 1 : 0)) { h.size = compact ? 1 : 0; h.name.setTextSize(compact ? 14f : 15f); }
        boolean all = false;
        if (selMode && p >= 0) {
            all = true; int n = 0;
            for (int k = p + 1; k < items.size() && items.get(k).header == null; k++) {
                n++;
                if (!sel.contains(items.get(k))) { all = false; break; }
            }
            if (n == 0) all = false;
        }
        if (h.hline != null) { int lv = grid && gallery() ? View.VISIBLE : View.GONE; if (h.hline.getVisibility() != lv) h.hline.setVisibility(lv); }   // grid: thin line under Today / Yesterday ...
        h.selall.setVisibility(selMode || noSelect ? View.GONE : View.VISIBLE);
        pop(h.selwrap, selMode, animate);
        boolean was = h.checked;
        h.checked = all;
        if (animate && was != all && h.itemView.isAttachedToWindow()) {   // the day's tick circle pops in / out like the row ticks (was: snapped)
            h.check.animate().cancel();
            if (all) { h.check.setVisibility(View.VISIBLE); h.check.setScaleX(0f); h.check.setScaleY(0f); }
            h.check.animate().scaleX(all ? 1f : 0f).scaleY(all ? 1f : 0f).setDuration(all ? 260 : 180)
                    .setInterpolator(all ? Motion.SOFT : Motion.LEAVE)
                    .withEndAction(() -> { if (!h.checked) h.check.setVisibility(View.GONE); }).start();
        } else {
            h.check.animate().cancel();
            h.check.setVisibility(all ? View.VISIBLE : View.GONE);
            h.check.setScaleX(all ? 1f : 0f); h.check.setScaleY(all ? 1f : 0f);
        }
    }
    /** "12 more" / "Show less" pill at the end of a long section */
    private void bindMore(VH h, FileItem it) {
        bindRowEdge(h, false, -1);
        h.card.setRippleColor(ColorStateList.valueOf(ColorUtils.setAlphaComponent(secondary, 40)));
        // a full-width button: tinted, square on top (it touches the last file's line), rounded at the bottom like the day card
        if (h.shapeKey != 777) {
            h.shapeKey = 777;
            float r = 24 * ctx.getResources().getDisplayMetrics().density;
            h.card.setShapeAppearanceModel(ShapeAppearanceModel.builder().setBottomLeftCornerSize(r).setBottomRightCornerSize(r).build());
            h.card.setCardBackgroundColor(MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorSecondaryContainer, 0xFFD0E8E0));   // the colour the capsule had
        }
        if (h.size != (compact ? 1 : 0)) { h.size = compact ? 1 : 0; h.name.setTextSize(compact ? 12.5f : 13.5f); }
        h.name.setText(it.moreOpen ? "Show less" : it.moreCount + " more");
        ImageView ic = h.itemView.findViewById(R.id.more_icon);
        if (ic != null) ic.setImageResource(it.moreOpen ? R.drawable.ic_arrow_up : R.drawable.ic_arrow_down);
    }
    /** the files under one header */
    List<FileItem> sectionItems(FileItem hd) {
        List<FileItem> r = new ArrayList<>();
        int p = items.indexOf(hd);
        if (p < 0) return r;
        for (int k = p + 1; k < items.size() && items.get(k).header == null; k++) r.add(items.get(k));
        return r;
    }
    void setSection(FileItem hd, boolean on) {
        int p = items.indexOf(hd);
        if (p < 0) return;
        for (int k = p + 1; k < items.size() && items.get(k).header == null; k++) {
            if (on) { if (canSel(items.get(k))) sel.add(items.get(k)); } else sel.remove(items.get(k));
            notifyItemChanged(k, "sel");
        }
        refreshHeaders();
    }
    private void refreshHeaders() {
        for (int k = 0; k < items.size(); k++) if (items.get(k).header != null) notifyItemChanged(k, "sel");
    }
    int count() { int n = 0; for (FileItem i : items) if (i.header == null) n++; return n; }
    /** rows that "select all" can tick (same as count() unless a picker limits the choice) */
    int selectableCount() { int n = 0; for (FileItem i : items) if (canSel(i)) n++; return n; }

    @Override public void onBindViewHolder(@NonNull VH h, int p, @NonNull List<Object> payloads) {
        h.item = items.get(p);   // what this row shows right now (a tap during a list update still knows its file)
        if (items.get(p).moreKey != null) { bindMore(h, items.get(p)); return; }
        if (payloads.size() == 1 && "div".equals(payloads.get(0))) { bindDivider(h, p); mergeFit(h, p, true); return; }
        if (payloads.size() == 1 && "pad".equals(payloads.get(0))) { if (items.get(p).header != null) bindRowEdge(h, true, p); return; }   // the list's side padding changed: headings re-read it
        if (payloads.size() == 1 && "shape".equals(payloads.get(0))) {
            FileItem si = items.get(p);
            if (si.header == null && isThumb(si)) { shape(h, si, p); bindTileBox(h, si, p); }
            return;
        }
        if (!payloads.isEmpty()) { bindName(h, items.get(p)); applySel(h, items.get(p), true); bindTag(h, items.get(p)); bindBadge(h, items.get(p)); bindDivider(h, p); mergeFit(h, p, true); return; }
        super.onBindViewHolder(h, p, payloads);
    }

    /** {custom multicolour icon, 0 (no tint), 2 (icon keeps its own colours)} per file type - see res/drawable/ic_ft_*.xml */
    /** folders and archives (zip, 7z ...) use the same folder-shaped artwork, so they get the same size */
    static boolean bigIcon(FileItem it) { return it.dir || typeStyle(it)[0] == R.drawable.ic_ft_zip; }

    static int[] typeStyle(FileItem it) {
        if (it.dir) return new int[]{Profile.folderThemed ? R.drawable.ic_ft_folder_themed : R.drawable.ic_ft_folder, 0, 2};
        String e = Utils.ext(it.name);
        int r;
        switch (e) {
            case "pdf": r = R.drawable.ic_ft_pdf; break;
            case "rtf": r = R.drawable.ic_ft_rtf; break;
            case "docx": r = R.drawable.ic_ft_docx; break;
            case "doc": case "odt": case "docm": case "dotx": case "dot": case "dotm": case "pages": case "wps": case "odg": r = R.drawable.ic_ft_doc; break;
            case "csv": r = R.drawable.ic_ft_csv; break;
            case "xlsx": r = R.drawable.ic_ft_xlsx; break;
            case "xls": case "ods": case "xlsm": case "xltx": case "xlt": case "xlsb": case "numbers": case "tsv": r = R.drawable.ic_ft_xls; break;
            case "pptx": r = R.drawable.ic_ft_pptx; break;
            case "ppt": case "odp": case "pptm": case "pot": case "potx": case "pps": case "ppsx": case "key": r = R.drawable.ic_ft_ppt; break;
            case "rar": r = R.drawable.ic_ft_rar; break;
            case "zip": case "7z": case "tar": case "gz": case "tgz": case "bz2": case "xz": case "iso": case "cab": case "zst": case "lz": case "lzma": case "z": case "livp": r = R.drawable.ic_ft_zip; break;
            case "md": r = R.drawable.ic_ft_md; break;
            case "txt": case "log": case "ini": case "cfg": case "conf": case "tex": case "vcf": case "ics": r = R.drawable.ic_ft_text; break;
            case "json": r = R.drawable.ic_ft_json; break;
            case "html": case "htm": r = R.drawable.ic_ft_html; break;
            case "css": r = R.drawable.ic_ft_css; break;
            case "js": r = R.drawable.ic_ft_js; break;
            case "java": r = R.drawable.ic_ft_java; break;
            case "xml": r = R.drawable.ic_ft_xml; break;
            case "kt": case "py": case "c": case "cpp": case "h": case "sql": case "rb": case "go": case "rs": case "swift": case "cs": case "lua": case "bat":
            case "sh": case "php": case "ts": case "yml": case "yaml": r = R.drawable.ic_ft_code; break;
            case "epub": case "mobi": case "azw3": case "fb2": case "djvu": case "xps": case "oxps": r = R.drawable.ic_ft_ebook; break;
            case "apk": case "apks": case "xapk": r = R.drawable.ic_ft_apk; break;   // green document with the Android robot
            case "ttf": case "otf": case "woff": case "woff2": r = R.drawable.ic_ft_font; break;
            case "svg": r = R.drawable.ic_ft_image; break;
            default:
                if (Utils.isAudio(it.name)) r = R.drawable.ic_ft_audio;
                else if (Utils.isVideo(it.name)) r = R.drawable.ic_ft_video;
                else if (Utils.isImage(it.name)) r = R.drawable.ic_ft_image;
                else r = R.drawable.ic_ft_file;
        }
        return new int[]{r, 0, 2};
    }

    private static boolean isThumb(FileItem it) {
        return it.cover != null || (it.pkg == null && !it.dir && (Utils.isVideo(it.name) || Utils.isImage(it.name)));
    }

    @Override public void onBindViewHolder(@NonNull VH h, int p) {
        FileItem it = items.get(p);
        if (it.moreKey != null) { bindMore(h, it); return; }
        if (it.header != null) { bindHeader(h, it, p, false); return; }
        if (!tight(it)) bindName(h, it);   // gallery tiles show no name: no text work for them
        bindDivider(h, p);
        mergeFit(h, p, false);
        if (h.size != (compact ? 1 : 0)) {
            h.size = compact ? 1 : 0;
            h.name.setTextSize(grid ? (compact ? 11.5f : 12.5f) : (compact ? 15f : 16f));
            if (h.sub != null) h.sub.setTextSize(grid ? (compact ? 10.5f : 11.5f) : (compact ? 12f : 13f));
        }
        ShapeableImageView iv = h.thumb;
        int pad = (int) ((grid ? 22 : 6) * ctx.getResources().getDisplayMetrics().density);
        boolean video = it.cover != null ? Utils.isVideo(it.cover.getName()) : it.pkg == null && !it.dir && Utils.isVideo(it.name);
        boolean thumb = isThumb(it);
        boolean audio = it.pkg == null && !it.dir && Utils.isAudio(it.name);

        // Images / Videos grid: never show a name, whatever the file type is
        h.name.setVisibility(tight(it) ? View.GONE : View.VISIBLE);   // gallery tiles (only pictures / videos) have no name under them
        if (h.sub != null) {
            h.sub.setVisibility(h.name.getVisibility());
            if (h.sub.getVisibility() == View.VISIBLE) h.sub.setText(grid ? gridSub(it) : it.sub());   // hidden in the image / video grid: no text work
        }
        iv.setTag(null); iv.setTag(R.id.thumb, null);
        if (it.icon != null) { // installed app icon
            cancelThumb(h); h.tileBg = false; h.round = false;
            setShapeOnce(iv, shapeNone);
            iv.setImageTintList(null); iv.setBackgroundColor(Color.TRANSPARENT);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER); iv.setPadding(pad / 2, pad / 2, pad / 2, pad / 2);
            nameGap(iv, pad / 2);
            iv.setImageDrawable(it.icon);
        } else if (thumb) { // real image / video thumbnail, decoded small + cached
            if (iv.getImageTintList() != null) iv.setImageTintList(null);
            iv.setPadding(0, 0, 0, 0);
            nameGap(iv, 0);
            iv.setAdjustViewBounds(false);
            shape(h, it, p);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            File tf = it.cover != null ? it.cover : it.file;
            final String key = it.file.getAbsolutePath();
            iv.setTag(R.id.thumb, key);   // answers that arrive for a tile that now shows another file are ignored
            if (SvgLoader.is(tf.getName())) {   // vector: drawn by AndroidSVG, whole picture visible
                cancelThumb(h);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setImageDrawable(placeholder);
                SvgLoader.into(iv, tf, thumbPx(), null);
            } else loadThumb(h, it, tf, key, pad);
        } else {
            cancelThumb(h); h.tileBg = false; h.round = false;
            if (ApkIcon.is(it)) bindApk(iv, it, pad);   // an .apk file shows the app's own icon, not a file icon
            else showIcon(iv, it, pad);
            if (audio) bindArt(iv, it);
        }
        if (h.dur != null) { if (video && it.cover == null) VideoDur.into(h.dur, it.file); else VideoDur.hide(h.dur); }   // length, bottom-left (no play icon)
        h.checked = sel.contains(it);
        applySel(h, it, false);
        bindTag(h, it);
        bindBadge(h, it);
        bindTileBox(h, it, p);   // grid pictures / videos touch each other (hairline, or edge to edge in Recent); the list keeps its rounded rows
    }

    /** the tile stops showing a picture: Glide cancels its pending request and releases the picture (also done by Glide itself when the tile starts a new request) */
    private void cancelThumb(VH h) {
        if (h.thumb != null) ThumbLoader.clear(h.thumb);
    }

    /**
     * Loads the picture of one tile with plain Glide (see ThumbLoader): Glide.with(view).load(...).override().centerCrop().placeholder().transition(crossFade).into(view).
     * Memory cache / disk cache / request cancelling on reuse are Glide's own; RecyclerViewPreloader (above) loads ahead of the scroll.
     */
    private void loadThumb(final VH h, final FileItem it, final File tf, final String key, final int pad) {
        final ShapeableImageView iv = h.thumb;
        ThumbLoader.into(iv, tf, it.uri, Utils.isVideo(tf.getName()), thumbPx(), it.cover != null ? 0L : it.date, placeholder, 140, () -> {
            if (!key.equals(iv.getTag(R.id.thumb))) return;
            h.tileBg = false; h.round = false;   // no readable picture: the file's own icon (whole icon, no rounded clip, no centre-crop)
            showIcon(iv, it, pad);
        });
    }

    /** grid: a real picture / video tile (not a folder card) */
    private boolean tight(FileItem it) { return grid && it.header == null && it.moreKey == null && isThumb(it) && (edge || gallery()); }

    // gallery mode: a grid that holds only pictures / videos shows them like a gallery - square tiles touching each other, no names
    private boolean gal, galDirty = true, galGrid;
    /** "everything here is a picture / video": looked at once per version of the list, whatever the layout is (it used to be walked again at every list -> grid switch: up to 50 000 name checks inside the switching frame) */
    private boolean galAll() {
        if (!galDirty) return gal;
        galDirty = false;
        boolean g = !items.isEmpty(), any = false;
        if (g) for (FileItem i : items) {
            if (i.header != null) continue;
            if (i.cover != null || i.album || i.dir || !isThumb(i)) { g = false; break; }
            any = true;
        }
        gal = g && any;
        return gal;
    }
    boolean gallery() { return grid && galAll(); }
    boolean roundTiles;   // pictures / videos mixed with files and folders: rounded tiles in the grid (like the list), not square touching tiles

    /** grid: the Download folder gets a download arrow, the Documents folder a document symbol (only the real ones in the storage root) */
    private void bindBadge(VH h, FileItem it) {
        if (h.badge == null) return;
        if (FolderIcons.kind(it) != null) { if (h.badge.getVisibility() != View.GONE) h.badge.setVisibility(View.GONE); return; }   // the folder already carries its own symbol
        int res = 0;
        if (grid && it.dir && it.header == null && it.cover == null && it.pkg == null && it.file != null) {
            String n = it.file.getName().toLowerCase(java.util.Locale.ROOT);
            boolean dl = n.equals("download") || n.equals("downloads"), doc = n.equals("documents") || n.equals("document");
            if ((dl || doc) && it.file.getParentFile() != null && it.file.getParentFile().equals(android.os.Environment.getExternalStorageDirectory()))
                res = dl ? R.drawable.ic_download : R.drawable.ic_document;
        }
        if (res == 0) { if (h.badge.getVisibility() != View.GONE) h.badge.setVisibility(View.GONE); return; }
        h.badge.setImageResource(res);
        h.badge.setVisibility(View.VISIBLE);
    }

    /** grid: pulls the name / detail up under the icon (40% of the empty space the icon padding leaves); ip = icon padding in px, 0 = real thumbnail */
    private void nameGap(ImageView iv, int ip) {
        if (!grid || !(iv.getParent() instanceof ViewGroup)) return;
        View n = ((ViewGroup) iv.getParent()).findViewById(R.id.name);
        if (n == null || !(n.getLayoutParams() instanceof androidx.constraintlayout.widget.ConstraintLayout.LayoutParams)) return;
        androidx.constraintlayout.widget.ConstraintLayout.LayoutParams lp = (androidx.constraintlayout.widget.ConstraintLayout.LayoutParams) n.getLayoutParams();
        int m = ip <= 0 ? 0 : -Math.round(.4f * (ip + 4 * iv.getResources().getDisplayMetrics().density));
        if (lp.topMargin != m) { lp.topMargin = m; n.setLayoutParams(lp); }
    }

    /** custom multicolour icon, never tinted, never clipped; sits straight on the row / tile */
    /** .apk file: the icon of the app inside it (same look as an installed app's icon) */
    private void bindApk(ImageView iv, FileItem it, int pad) {
        if (iv instanceof ShapeableImageView) setShapeOnce((ShapeableImageView) iv, shapeNone);
        iv.setImageTintList(null); iv.setBackgroundColor(Color.TRANSPARENT);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setPadding(pad / 2, pad / 2, pad / 2, pad / 2);
        nameGap(iv, pad / 2);
        Drawable c = ApkIcon.cached(ctx, it.file);
        if (c != null) { iv.setTag(R.id.thumb, it.file.getAbsolutePath()); iv.setImageDrawable(c); return; }
        iv.setImageDrawable(null);   // blank for a moment, never the generic file icon
        ApkIcon.into(iv, it, null, () -> showIcon(iv, it, pad));   // only if the apk can't be read: normal file icon
    }

    private void showIcon(ImageView iv, FileItem it, int pad) {
        int[] st = typeStyle(it);
        float d = iv.getResources().getDisplayMetrics().density;
        if (iv instanceof ShapeableImageView) setShapeOnce((ShapeableImageView) iv, shapeNone);
        iv.setBackgroundColor(Color.TRANSPARENT);
        boolean big = bigIcon(it);
        int ip = (int) ((grid ? (big ? 10 : 26) : (big ? 1 : 7)) * d);   // folders (and the zip folder) are the biggest, files sit smaller
        iv.setPadding(ip, ip, ip, ip);
        nameGap(iv, ip);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        FolderIcons.Kind fk = it.dir ? FolderIcons.kind(it) : null;   // Download / Music / WhatsApp ... : the themed folder with its symbol (Settings > Folder icons)
        if (fk != null) iv.setImageDrawable(FolderIcons.drawable(iv.getContext(), fk));
        else iv.setImageResource(st[0]);
        iv.setImageTintList(null);
    }

    // ---------------- song thumbnails ----------------
    private void bindArt(ImageView iv, FileItem it) {
        final String key = it.file.getAbsolutePath();
        iv.setTag(key);
        Bitmap b = art.get(key);
        if (b != null) { showArt(iv, b); return; }
        if (noArt.contains(key)) return;
        final int px = thumbPx();
        artEx.execute(() -> {
            if (!key.equals(iv.getTag())) return;   // the row was recycled for another file while waiting: nothing to decode (fast scroll queue)
            final Bitmap bm = loadArt(key, px);
            main.post(() -> {
                if (bm == null) { noArt.add(key); return; }
                art.put(key, bm);
                if (key.equals(iv.getTag())) showArt(iv, bm);
            });
        });
    }
    private void showArt(ImageView iv, Bitmap b) {
        setShapeOnce((ShapeableImageView) iv, shapeRound);
        iv.setImageTintList(null); iv.setPadding(0, 0, 0, 0);
        nameGap(iv, 0);
        iv.setBackgroundResource(R.drawable.bg_tile);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setImageBitmap(b);
    }
    private static Bitmap loadArt(String path, int px) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(path);
            byte[] d = r.getEmbeddedPicture();
            if (d == null) return null;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(d, 0, d.length, o);
            int s = 1;
            while (o.outWidth / (s * 2) >= px && o.outHeight / (s * 2) >= px) s *= 2;
            o = new BitmapFactory.Options(); o.inSampleSize = s;
            return BitmapFactory.decodeByteArray(d, 0, d.length, o);
        } catch (Exception e) {
            return null;
        } finally {
            try { r.release(); } catch (Exception ignored) { Utils.log(ignored); }
        }
    }

    @Override public int getItemCount() { return items.size(); }

    static android.app.Activity activityOf(android.content.Context c) {
        while (c instanceof android.content.ContextWrapper) {
            if (c instanceof android.app.Activity) return (android.app.Activity) c;
            c = ((android.content.ContextWrapper) c).getBaseContext();
        }
        return null;
    }

    class VH extends RecyclerView.ViewHolder {
        MaterialCardView card; ShapeableImageView thumb; TextView name, sub, dur; ImageView check, badge; View more, selwrap, selall, tagdot, divider, hline;
        ColorStateList defRipple; float topT, botT, topTo = -1, botTo = -1; ValueAnimator mergeAnim; float cardR; int m0; boolean checked, animating, tileBg, round, edgeCard; int edgeBits; int bg = 0, size = -1, dotBase, shapeKey; ValueAnimator bgAnim;
        float mTc = -1f, mBc = -1f;   // corner sizes last given to the card by mergeShape (-1 = never)
        FileItem item;   // the item this row was bound to last
        /** the item of this row: by its position, and while the list is updating (position unknown for a moment) the item it was bound to - a tap is never lost */
        FileItem itemNow() {
            int p = getBindingAdapterPosition();
            if (p >= 0 && p < items.size()) return items.get(p);
            if (item == null) return null;
            if (items.contains(item)) return item;
            // the list was replaced by NEW FileItem objects (Search / refresh builds new ones every time): find the same file by its path,
            // otherwise a tap that lands while the list is updating would be thrown away
            try {
                String path = item.file == null ? null : item.file.getAbsolutePath();
                if (path != null) for (int k = 0; k < items.size(); k++) {
                    FileItem x = items.get(k);
                    if (x.file != null && x.header == null && path.equals(x.file.getAbsolutePath())) return x;
                }
            } catch (RuntimeException ignored) { }
            return selMode ? null : item;   // not selecting: the file the row showed when it was tapped still opens (a stale row is never added to a selection)
        }
        VH(View v) {
            super(v);
            card = (MaterialCardView) v; defRipple = card.getRippleColor(); cardR = card.getRadius(); m0 = card.getLayoutParams() instanceof ViewGroup.MarginLayoutParams ? ((ViewGroup.MarginLayoutParams) card.getLayoutParams()).leftMargin : 0; thumb = v.findViewById(R.id.thumb); name = v.findViewById(R.id.name);
            sub = v.findViewById(R.id.sub); dur = v.findViewById(R.id.dur); badge = v.findViewById(R.id.badge); check = v.findViewById(R.id.check); more = v.findViewById(R.id.more);
            selwrap = v.findViewById(R.id.selwrap); selall = v.findViewById(R.id.selall); tagdot = v.findViewById(R.id.tagdot); divider = v.findViewById(R.id.divider); hline = v.findViewById(R.id.hline);
            if (dur != null && thumb != null) {   // the label scales with the picture when a tile is selected: pivot = the picture's centre
                View.OnLayoutChangeListener fit = (x, l1, t1, r1, b1, l0, t0, r0, b0) -> { dur.setPivotX(thumb.getWidth() / 2f - dur.getLeft()); dur.setPivotY(thumb.getHeight() / 2f - dur.getTop()); };
                thumb.addOnLayoutChangeListener(fit); dur.addOnLayoutChangeListener(fit);
            }
            if (selall != null) {
                View.OnClickListener hc = x -> { FileItem t = itemNow(); if (t != null) l.headerClick(t); };
                selall.setOnClickListener(hc); selwrap.setOnClickListener(hc);
            }
            if (more != null) more.setOnClickListener(x -> { FileItem t = itemNow(); if (t != null) l.more(t, x); });
            v.setOnClickListener(x -> { FileItem t = itemNow(); if (t != null) l.click(t); });
            v.setOnLongClickListener(x -> {
                FileItem fi = itemNow();
                if (fi == null) return false;
                boolean was = selMode;
                boolean r = l.longClick(fi);
                if (r && !was && selMode && fi.header == null) DragSelect.longPressed(rvRef, fi, true);   // finger still down: slide to select more
                return r;
            });
            if (selall != null && hline != null) {   // date heading (Today / Yesterday ...): only its round select-all tick reacts to touch
                v.setOnClickListener(null); v.setOnLongClickListener(null);
                v.setClickable(false); v.setLongClickable(false); v.setFocusable(false);
                card.setRippleColor(ColorStateList.valueOf(Color.TRANSPARENT));
            }
        }
    }
}
