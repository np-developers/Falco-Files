package com.fm.files;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.color.MaterialColors;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Storage analysis (Home > Delete > Storage) - VIEW ONLY: nothing can be selected, moved to the Bin or deleted here.
 * Folder sizes are added up in memory from FileIndex (no scanning screen / loader).
 * The page is just the chart:
 *   - Internal storage / SD card chips (only when an external storage is mounted)
 *   - breadcrumbs of the open folder
 *   - compact bar chart: one thin bar per folder / file, bar height = its real share of the biggest one (no names inside the bars)
 *   - under the chart, one row per bar: coloured dot (the bar's colour) + folder name + size. Tap a row = that folder opens in Files.
 *   Tap a bar = go into that folder (chart), long-press a bar = open it in Files.
 */
public class StorageTreeActivity extends FmActivity {
    @Override protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Utils.noSplitLand(base)); }   // split screen: never the horizontal layout

    private static final int CHART_CAP = 30;

    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService ex = Executors.newSingleThreadExecutor();
    private volatile boolean alive = true;

    // ------------------------------------------------------------------ data
    private static final class Scan {
        final HashMap<String, Long> dirs = new HashMap<>();   // folder path -> size of everything inside
        long scanned;
    }
    // sums per storage root, all made from this exact FileIndex snapshot (a new snapshot = new sums)
    private static final HashMap<String, Scan> cache = new HashMap<>();
    private static FileIndex.Entry[] cacheSnap;
    private Scan scan;
    private Runnable indexListener;
    private File rootDir;
    private List<Utils.Vol> vols = new ArrayList<>();
    private int volIdx;

    static final class Node {
        File f; boolean dir, more; long size; int depth, color, moreCount; Node parent;
    }
    private Node root, focus;
    private final List<Node> cards = new ArrayList<>();

    // ------------------------------------------------------------------ views
    private LinearLayout content, crumbs, chips, legendBox;
    private HorizontalScrollView crumbScroll, chipScroll, barScroll;
    private ScrollView pageScroll;
    private BarChartView bars;

    // ------------------------------------------------------------------ helpers
    private int dp(float v) { return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics())); }
    private float sp(float v) { return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, getResources().getDisplayMetrics()); }
    private int onSurface() { return MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, 0xFF000000); }
    private int onSurfaceVar() { return MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF666666); }
    private int primary() { return Utils.primary(this); }
    private int attr(int a, int fb) { return MaterialColors.getColor(this, a, fb); }

    // ---- colours: the Material 3 (dynamic) colours of the theme; every bar gets its own one ----
    private int[] pal;
    private int mix(int a, int b) { return androidx.core.graphics.ColorUtils.blendARGB(a, b, 0.5f); }
    private int tone(int c, float steps) {
        float[] hsl = new float[3];
        androidx.core.graphics.ColorUtils.colorToHSL(c, hsl);
        float dir = hsl[2] > 0.6f ? -1f : 1f;
        hsl[2] = Math.max(0.30f, Math.min(0.82f, hsl[2] + dir * 0.13f * steps));
        return androidx.core.graphics.ColorUtils.HSLToColor(hsl);
    }
    private int[] palette() {
        if (pal != null) return pal;
        int pr = attr(androidx.appcompat.R.attr.colorPrimary, 0xFF006D3B);
        int se = attr(com.google.android.material.R.attr.colorSecondary, 0xFF4C6358);
        int te = attr(com.google.android.material.R.attr.colorTertiary, 0xFF3B6470);
        pal = new int[]{pr, te, se, mix(pr, te), mix(te, se), mix(se, pr),
                tone(pr, 1), tone(te, 1), tone(se, 1), tone(pr, 2), tone(te, 2), tone(se, 2)};
        return pal;
    }
    private int grey() { return androidx.core.graphics.ColorUtils.blendARGB(onSurfaceVar(), attr(com.google.android.material.R.attr.colorSurface, 0xFFFFFFFF), 0.45f); }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private TextView text(String s, float size, boolean bold, int col) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(size); t.setTextColor(col);
        if (bold) t.setTypeface(getResources().getFont(R.font.rubik_bold));
        return t;
    }

    private long size(File dir) { Long v = scan.dirs.get(dir.getPath()); return v == null ? 0 : v; }

    private String volLabel(int i) {
        Utils.Vol v = vols.get(i);
        if (v.primary) return "Internal storage";
        return v.name == null || v.name.trim().isEmpty() ? "SD card" : v.name;
    }

    // ------------------------------------------------------------------ lifecycle
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Utils.bars(this);
        if (!Utils.hasAccess(this)) { finish(); return; }
        vols = Utils.volumes(this);
        volIdx = 0;   // volumes() lists the internal storage first
        rootDir = vols.get(0).dir;
        build();
        final OnBackPressedCallback treeBack = new OnBackPressedCallback(false) {   // ON only while there is something to close here
            @Override public void handleOnBackPressed() { back(); }
        };
        getOnBackPressedDispatcher().addCallback(this, treeBack);
        getWindow().getDecorView().getViewTreeObserver().addOnPreDrawListener(() -> {
            boolean w = focus != null && focus.parent != null;
            if (treeBack.isEnabled() != w) treeBack.setEnabled(w);
            return true;
        });
        start();
    }

    @Override protected void onDestroy() {
        alive = false;
        if (indexListener != null) FileIndex.removeListener(indexListener);
        h.removeCallbacksAndMessages(null);
        ex.shutdownNow();
        super.onDestroy();
    }

    private void back() {
        if (focus != null && focus.parent != null) { setFocus(focus.parent); return; }
        finish();
    }

    // ------------------------------------------------------------------ sizes (from FileIndex - no walk, no loader)
    private final Runnable refreshRun = new Runnable() {
        @Override public void run() {
            if (!alive) return;
            if (Utils.userBusy(1000)) { h.postDelayed(this, 800); return; }   // never redraw under the finger while the page is being scrolled
            if (FileIndex.isReady() && FileIndex.get() != cacheSnap) { refreshVols(); fromIndex(); }
        }
    };

    private void start() {
        indexListener = () -> {
            if (!alive || !FileIndex.isReady() || FileIndex.get() == cacheSnap) return;
            h.removeCallbacks(refreshRun);
            if (scan == null) refreshRun.run();   // first fill: at once
            else h.postDelayed(refreshRun, 1200);   // later changes (live file patches): collected, then the bars glide once
        };
        FileIndex.addListener(indexListener);
        FileIndex.ensure(this, false);   // the index at app start can be last run's saved copy: this re-walks it when stale, the chart updates by itself
        if (FileIndex.isReady()) fromIndex();
    }

    /** an SD card was inserted / removed while this page is open: the chips follow */
    private void refreshVols() {
        try {
            List<Utils.Vol> nv = Utils.volumes(this);
            if (nv.size() == vols.size()) return;
            String cur = rootDir.getPath();
            vols = nv; volIdx = 0;
            for (int i = 0; i < vols.size(); i++) if (vols.get(i).dir.getPath().equals(cur)) volIdx = i;
            rootDir = vols.get(volIdx).dir;
            buildChips();
        } catch (Throwable t) { Utils.log(t); }
    }

    private void fromIndex() {
        final FileIndex.Entry[] snap = FileIndex.get();
        final String rp = rootDir.getPath();
        if (cacheSnap != snap) { cache.clear(); cacheSnap = snap; }
        Scan c = cache.get(rp);
        if (c != null) { scan = c; ready(); return; }
        try {
            ex.execute(() -> {
                final Scan s = sums(snap, rp);
                h.post(() -> {
                    if (!alive) return;
                    if (cacheSnap != snap) { cache.clear(); cacheSnap = snap; }
                    cache.put(rp, s);
                    if (!rp.equals(rootDir.getPath())) return;   // the storage was switched while this was being added up
                    scan = s; ready();
                });
            });
        } catch (Throwable t) { Utils.log(t); }
    }

    /** every file adds its size to each folder above it (pure memory work, a fraction of a second even for 100k files) */
    private Scan sums(FileIndex.Entry[] snap, String rp) {
        Scan s = new Scan();
        String pre = rp + "/";
        int rl = rp.length();
        long total = 0;
        for (FileIndex.Entry e : snap) {
            String p = e.path;
            if (!p.startsWith(pre)) continue;
            if (e.dir) { if (!s.dirs.containsKey(p)) s.dirs.put(p, 0L); continue; }
            total += e.size;
            for (int i = p.lastIndexOf('/'); i > rl; i = p.lastIndexOf('/', i - 1)) {
                String d = p.substring(0, i);
                Long v = s.dirs.get(d);
                s.dirs.put(d, (v == null ? 0L : v) + e.size);
            }
        }
        s.dirs.put(rp, total);
        s.scanned = total;
        return s;
    }

    private void ready() {
        String keep = focus != null && focus.parent != null ? focus.f.getPath() : null;
        content.setVisibility(View.VISIBLE);
        root = makeRoot();
        focus = keep != null ? nodeFor(keep) : root;
        if (chips.getChildCount() == 0) buildChips();
        refreshChart();
    }

    /** the chain of nodes from the root down to path (root itself if path is not inside the open storage) */
    private Node nodeFor(String path) {
        String rp = rootDir.getPath();
        if (!path.startsWith(rp + "/")) return root;
        Node cur = root;
        for (String part : path.substring(rp.length() + 1).split("/")) {
            File f = new File(cur.f, part);
            if (!f.isDirectory()) return cur;
            Node n = new Node();
            n.f = f; n.dir = true; n.parent = cur; n.depth = cur.depth + 1; n.size = size(f);
            cur = n;
        }
        return cur;
    }

    private Node makeRoot() {
        Node r = new Node();
        r.f = rootDir; r.dir = true; r.depth = -1; r.size = size(rootDir); r.color = primary();
        return r;
    }

    /** the entries of a folder, biggest first (cap = how many; the rest is counted in more[0] and summed in more[1]) */
    private List<Node> children(Node p, int cap, long[] more) {
        more[0] = 0; more[1] = 0;
        List<Node> out = new ArrayList<>();
        List<Utils.Ent> l = Utils.scanDir(p.f, false);
        if (l == null) return out;
        List<Node> all = new ArrayList<>(l.size());
        for (Utils.Ent e : l) {
            Node n = new Node();
            n.f = e.f; n.dir = e.dir; n.parent = p; n.depth = p.depth + 1;
            n.size = e.dir ? size(e.f) : e.size;
            all.add(n);
        }
        Collections.sort(all, (a, c) -> Long.compare(c.size, a.size));
        for (int i = 0; i < all.size(); i++) {
            if (i < cap) out.add(all.get(i)); else { more[0]++; more[1] += all.get(i).size; }
        }
        return out;
    }

    private Node moreNode(Node parent, long[] more) {
        Node m = new Node();
        m.more = true; m.moreCount = (int) more[0]; m.size = more[1]; m.parent = parent; m.depth = parent.depth + 1;
        return m;
    }

    private void openInFiles(Node k) {
        try {
            if (k.dir) startActivity(new Intent(this, BrowserActivity.class)
                    .putExtra(BrowserActivity.X_TITLE, k.f.getName()).putExtra(BrowserActivity.X_MODE, "path").putExtra(BrowserActivity.X_PATH, k.f.getPath()));
            else Utils.open(this, k.f);
        } catch (Throwable t) { Utils.log(t); }
    }

    // ------------------------------------------------------------------ storage chips (only when an external storage exists)
    private void selectVolume(int i) {
        if (i == volIdx || i < 0 || i >= vols.size()) return;
        volIdx = i;
        rootDir = vols.get(i).dir;
        buildChips();
        if (FileIndex.isReady()) fromIndex();
    }

    private void buildChips() {
        chips.removeAllViews();
        chipScroll.setVisibility(vols.size() > 1 ? View.VISIBLE : View.GONE);
        if (vols.size() <= 1) return;
        for (int i = 0; i < vols.size(); i++) {
            final int k = i;
            boolean sel = i == volIdx;
            TextView t = text(volLabel(i), 13.5f, sel, sel ? attr(com.google.android.material.R.attr.colorOnSecondaryContainer, primary()) : onSurfaceVar());
            t.setSingleLine(true); t.setGravity(Gravity.CENTER);
            t.setMinHeight(dp(36));
            t.setPadding(dp(16), 0, dp(16), 0);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(18));
            if (sel) bg.setColor(attr(com.google.android.material.R.attr.colorSecondaryContainer, (primary() & 0x00FFFFFF) | 0x1F000000));
            else bg.setStroke(dp(1), (onSurfaceVar() & 0x00FFFFFF) | 0x44000000);
            t.setBackground(bg);
            t.setOnClickListener(v -> selectVolume(k));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(8);
            chips.addView(t, lp);
        }
    }

    // ------------------------------------------------------------------ chart + legend
    private void setFocus(Node n) { focus = n; refreshChart(); }

    private String lastSig = "", lastFocusPath;

    private void refreshChart() {
        if (focus == null) return;
        long[] more = new long[2];
        List<Node> ch = children(focus, CHART_CAP, more);
        List<Node> nc = new ArrayList<>();
        for (Node n : ch) if (n.size > 0) nc.add(n);
        if (more[0] > 0 && more[1] > 0) nc.add(moreNode(focus, more));
        String fp = focus.f.getPath();
        boolean same = fp.equals(lastFocusPath);   // same folder as already on screen: only the data changed -> no reset, bars glide to the new heights
        StringBuilder sg = new StringBuilder(fp);
        for (Node n : nc) sg.append('|').append(n.more ? "+" + n.moreCount : n.f.getPath()).append(':').append(n.size);
        String sig = sg.toString();
        if (same && sig.equals(lastSig)) return;   // nothing changed: nothing is touched (no flicker, no jump while scrolling)
        lastFocusPath = fp; lastSig = sig;
        cards.clear(); cards.addAll(nc);
        int[] p = palette();
        for (int i = 0; i < cards.size(); i++) cards.get(i).color = cards.get(i).more ? grey() : p[i % p.length];   // the bar and its dot share this colour
        bars.setItems(cards, same);
        buildLegend();
        animateLegend();
        if (!same) { barScroll.scrollTo(0, 0); pageScroll.scrollTo(0, 0); }
        buildCrumbs();
    }

    private boolean syncing;
    private View driver;   // the scroller the finger (or its fling) is moving: only this one moves the other, so the two never pull against each other's fling
    private final Runnable freeDriver = () -> driver = null;

    /** a finger went down on one of the two scrollers: it leads, and the other one's own fling is stopped (it would fight the sync at the ends and make the page shake) */
    private void touched(View v) {
        driver = v;
        h.removeCallbacks(freeDriver); h.postDelayed(freeDriver, 600);
        if (v == barScroll) pageScroll.smoothScrollBy(0, 0); else barScroll.smoothScrollBy(0, 0);
    }

    private void scrolled(View v, boolean fromBars) {
        if (syncing) return;
        if (driver != null && driver != v) {   // this one only moves because of its own old fling: ignore it and stop it
            if (fromBars) barScroll.smoothScrollBy(0, 0); else pageScroll.smoothScrollBy(0, 0);
            return;
        }
        driver = v;
        h.removeCallbacks(freeDriver); h.postDelayed(freeDriver, 250);
        syncScroll(fromBars);
    }

    /** the chart's sideways position and the list's up / down position are the same fraction of their own ranges: moving one moves the other (both reach their ends together) */
    private void syncScroll(boolean fromBars) {
        View lc = pageScroll.getChildAt(0);
        if (lc == null) return;
        int maxY = lc.getHeight() - pageScroll.getHeight(), maxX = bars.getWidth() - barScroll.getWidth();
        if (maxY <= 0 || maxX <= 0) return;
        syncing = true;
        try {
            if (fromBars) pageScroll.scrollTo(0, Math.round(barScroll.getScrollX() / (float) maxX * maxY));
            else barScroll.scrollTo(Math.round(pageScroll.getScrollY() / (float) maxY * maxX), 0);
        } finally { syncing = false; }
    }

    /** the name rows move like their bars: a bar that rises lifts its row from below, a bar that sinks lowers its row from above (same time and ease); a new bar's row fades in */
    private void animateLegend() {
        float[] sh = bars.legendShift();
        long dur = bars.lastFirst ? 380 : 450;
        for (int i = 0; i < legendBox.getChildCount() && i < sh.length; i++) {
            View row = legendBox.getChildAt(i);
            boolean fresh = bars.isNewBar(i);
            if (Math.abs(sh[i]) < 0.02f && !fresh) continue;
            row.setTranslationY(sh[i] * dp(36));
            if (fresh) row.setAlpha(0f);
            row.animate().translationY(0f).alpha(1f).setDuration(dur).setInterpolator(Motion.EMPH_DEC).start();
        }
    }

    /** what the row shows left of the name: folders their folder icon, photos / videos their picture, other files the icon of their type */
    private View legendIcon(Node n) {
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if (n.more) {
            iv.setImageResource(R.drawable.ic_apps);
            iv.setImageTintList(android.content.res.ColorStateList.valueOf(onSurfaceVar()));
            iv.setPadding(dp(6), dp(6), dp(6), dp(6));
            return iv;
        }
        FileItem fi = new FileItem();
        fi.dir = n.dir; fi.name = n.f.getName(); fi.file = n.f;
        final int res = FileAdapter.typeStyle(fi)[0];
        iv.setImageResource(res);
        iv.setPadding(dp(n.dir ? 2 : 5), dp(n.dir ? 2 : 5), dp(n.dir ? 2 : 5), dp(n.dir ? 2 : 5));
        if (!n.dir && (Utils.isImage(n.f.getName()) || Utils.isVideo(n.f.getName())) && !n.f.getName().toLowerCase().endsWith(".svg")) {
            iv.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v, android.graphics.Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(8)); }
            });
            iv.setClipToOutline(true);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setPadding(0, 0, 0, 0);
            ThumbLoader.into(iv, n.f, Utils.isVideo(n.f.getName()), dp(72), n.f.lastModified(), () -> {   // no readable picture: the type icon stays
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER); iv.setPadding(dp(5), dp(5), dp(5), dp(5)); iv.setImageResource(res);
            });
        }
        return iv;
    }

    private void buildLegend() {
        legendBox.removeAllViews();
        android.util.TypedValue tv = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        int num = 0;
        for (final Node n : cards) {
            num++;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(48));
            row.setPadding(dp(20), 0, dp(20), 0);
            if (!n.more) { row.setBackgroundResource(tv.resourceId); row.setOnClickListener(v -> openInFiles(n)); }
            TextView no = text(String.valueOf(num), 13, false, onSurfaceVar());
            no.setSingleLine(true); no.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            row.addView(no, new LinearLayout.LayoutParams(dp(28), -2));
            row.addView(legendIcon(n), new LinearLayout.LayoutParams(dp(36), dp(36)));   // folder icon / file-type icon / picture of the file
            TextView nm = text(n.more ? n.moreCount + " smaller items" : n.f.getName(), 15, false, onSurface());
            nm.setSingleLine(true); nm.setEllipsize(TextUtils.TruncateAt.END);
            nm.setPadding(dp(12), 0, dp(10), 0);
            row.addView(nm, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView sz = text(Utils.fmt(n.size), 13, false, onSurfaceVar());
            sz.setSingleLine(true);
            row.addView(sz, new LinearLayout.LayoutParams(-2, -2));
            legendBox.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    private void buildCrumbs() {
        crumbs.removeAllViews();
        crumbScroll.setVisibility(focus.parent == null ? View.GONE : View.VISIBLE);   // at the top level the page is only chips + chart
        List<Node> chain = new ArrayList<>();
        for (Node n = focus; n != null; n = n.parent) chain.add(0, n);
        for (int i = 0; i < chain.size(); i++) {
            final Node n = chain.get(i);
            boolean last = i == chain.size() - 1;
            if (i > 0) {
                TextView sep = text("\u203a", 15, false, onSurfaceVar());
                sep.setPadding(dp(2), 0, dp(2), 0);
                crumbs.addView(sep);
            }
            TextView t = text(n.depth < 0 ? volLabel(volIdx) : n.f.getName(), 13.5f, last,
                    last ? attr(com.google.android.material.R.attr.colorOnSecondaryContainer, primary()) : onSurfaceVar());
            t.setSingleLine(true); t.setGravity(Gravity.CENTER_VERTICAL);
            t.setMinHeight(dp(36));
            t.setPadding(dp(12), 0, dp(12), 0);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(18));
            bg.setColor(last ? attr(com.google.android.material.R.attr.colorSecondaryContainer, (primary() & 0x00FFFFFF) | 0x1F000000) : 0);
            t.setBackground(bg);
            if (!last) t.setOnClickListener(v -> setFocus(n));
            crumbs.addView(t);
        }
        crumbScroll.post(() -> crumbScroll.fullScroll(View.FOCUS_RIGHT));
    }

    private void barTap(Node n) {
        if (n.more) { toast(n.moreCount + " smaller items"); return; }
        openInFiles(n);
    }

    private void tileTap(Node n) {
        if (n.more) { toast(n.moreCount + " smaller items"); return; }
        if (n.dir) setFocus(n); else openInFiles(n);
    }

    /**
     * Bar chart: one thin vertical bar per folder / file of the open folder, side by side, biggest first.
     * The bar's height is exactly its share of the biggest bar (a tiny one stays a thin sliver, 4 dp at least).
     * Size on top of the bar, written upright (reads bottom to top); the bar's number (1, 2, 3 ...) is under the base line.
     * Names are in the list under the chart (same number + colour dot).
     * When the data changes the bars glide from their old height / place to the new one (no redraw from zero).
     */
    private final class BarChartView extends View {
        private final List<Node> items = new ArrayList<>();
        private final List<RectF> rects = new ArrayList<>();   // target place of each bar
        private float[] fromL = new float[0], fromH = new float[0];   // where each bar was drawn before (NaN = new bar)
        private int[] fromC = new int[0];                              // the colour each bar had before (it blends into the new one)
        private boolean shown;                                         // the grow-from-zero entrance plays only the very first time the chart is filled
        private final class Ghost { Node n; float left, h; int idx; Ghost(Node n, float left, float h, int idx) { this.n = n; this.left = left; this.h = h; this.idx = idx; } }
        private final List<Ghost> ghosts = new ArrayList<>();          // bars of the folder just left that the new folder has no bar for: they fade out where they stand
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint axis = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint txt = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Path shape = new Path();
        private final RectF tmp = new RectF();
        private final GestureDetector gd;
        private final int barW = dp(26), gap = dp(12), side = dp(16), topPad = dp(62), botPad = dp(28);
        private float t = 1f;
        private ValueAnimator anim;

        BarChartView(Context c) {
            super(c);
            gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onSingleTapUp(MotionEvent e) { int i = hit(e.getX()); if (i >= 0) barTap(items.get(i)); return true; }   // a bar opens its folder / file exactly like its name in the list
                @Override public void onLongPress(MotionEvent e) {
                    int i = hit(e.getX());
                    if (i >= 0 && !items.get(i).more && items.get(i).dir) { performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); setFocus(items.get(i)); }   // long press: look inside the folder in this chart
                }
            });
        }

        @Override public boolean onTouchEvent(MotionEvent e) { return gd.onTouchEvent(e); }

        private String key(Node n) { return n.more ? "+more" : n.f.getPath(); }

        /** {left, height, alpha} the bar is drawn with right now */
        private float[] disp(int i) {
            RectF r = rects.get(i);
            float fl = i < fromL.length ? fromL[i] : Float.NaN, fh = i < fromH.length ? fromH[i] : 0f;
            if (Float.isNaN(fl)) return new float[]{r.left, fh + (r.height() - fh) * t, t};   // a new bar grows up in place
            return new float[]{fl + (r.left - fl) * t, fh + (r.height() - fh) * t, 1f};
        }

        /**
         * sameFolder: the same folder with new numbers: every bar glides (matched by name) from its old height to the new one.
         * Another folder: bar number i goes from the height of the old bar i to its new height - a bigger one rises from where the old one stood,
         * a smaller one sinks to its place - and the old bars the new folder has no room for fade out where they are.
         * Only the very first time the chart is filled the bars grow up from the base line.
         */
        void setItems(List<Node> l, boolean sameFolder) {
            final int on = items.size();
            final List<Node> oldNodes = new ArrayList<>(items);
            final float[][] oldD = new float[on][];
            for (int i = 0; i < on && i < rects.size(); i++) oldD[i] = disp(i);
            HashMap<String, Integer> oldAt = new HashMap<>();
            if (sameFolder) for (int i = 0; i < on; i++) oldAt.put(key(oldNodes.get(i)), i);
            if (anim != null) anim.cancel();
            ghosts.clear();
            items.clear(); items.addAll(l);
            int n = items.size();
            fromL = new float[n]; fromH = new float[n]; fromC = new int[n];
            for (int i = 0; i < n; i++) {
                int from = -1;
                if (sameFolder) { Integer k = oldAt.get(key(items.get(i))); if (k != null) from = k; }
                else if (i < on) from = i;
                float[] o = from >= 0 && from < on ? oldD[from] : null;
                if (o != null) { fromL[i] = o[0]; fromH[i] = o[1]; fromC[i] = oldNodes.get(from).color; } else { fromL[i] = Float.NaN; fromH[i] = 0f; }
            }
            if (!sameFolder) for (int i = n; i < on; i++) if (oldD[i] != null) ghosts.add(new Ghost(oldNodes.get(i), oldD[i][0], oldD[i][1], i));
            requestLayout();
            layoutBars();
            boolean first = !shown;
            lastFirst = first;
            shown = true;
            t = 0f;
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(first ? 380 : 450); anim.setInterpolator(Motion.EMPH_DEC);
            anim.addUpdateListener(v -> { t = (Float) v.getAnimatedValue(); invalidate(); });
            anim.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator a) {
                    if (anim == a && !ghosts.isEmpty()) { ghosts.clear(); requestLayout(); invalidate(); }
                }
            });
            anim.start();
        }

        boolean lastFirst;   // the last setItems was the very first fill (entrance)
        boolean isNewBar(int i) { return i < fromL.length && Float.isNaN(fromL[i]); }

        /** per bar -1..1: how far (share of the chart height) it rises (+) or sinks (-) from its old height to the new one */
        float[] legendShift() {
            int n = items.size();
            float[] sh = new float[n];
            float maxH = Math.max(1f, getHeight() - topPad - botPad);
            for (int i = 0; i < n; i++) {
                float to = i < rects.size() ? rects.get(i).height() : maxH, from = i < fromH.length ? fromH[i] : 0f;
                sh[i] = Math.max(-1f, Math.min(1f, (to - from) / maxH));
            }
            return sh;
        }

        @Override protected void onDetachedFromWindow() { if (anim != null) anim.cancel(); super.onDetachedFromWindow(); }

        @Override protected void onMeasure(int wSpec, int hSpec) {
            int n = items.size() + ghosts.size();   // the fading bars of the old folder still need their room
            int need = side * 2 + n * barW + Math.max(0, n - 1) * gap;
            setMeasuredDimension(Math.max(MeasureSpec.getSize(wSpec), need), MeasureSpec.getSize(hSpec));
        }

        @Override protected void onSizeChanged(int w, int hh, int ow, int oh) { super.onSizeChanged(w, hh, ow, oh); layoutBars(); }

        private void layoutBars() {
            rects.clear();
            int H = getHeight();
            if (H <= 0 || items.isEmpty()) { invalidate(); return; }
            long big = 1;
            for (Node n : items) big = Math.max(big, n.size);
            float maxH = H - topPad - botPad, bottom = H - botPad;
            for (int i = 0; i < items.size(); i++) {
                float hh = Math.max(dp(4), (float) ((double) items.get(i).size / big * maxH));   // true proportion
                float l = side + i * (barW + gap);
                rects.add(new RectF(l, bottom - hh, l + barW, bottom));
            }
            invalidate();
        }

        private int hit(float x) {
            for (int i = 0; i < rects.size(); i++) if (x >= rects.get(i).left - gap / 2f && x <= rects.get(i).right + gap / 2f) return i;
            return -1;
        }

        @Override protected void onDraw(Canvas c) {
            if ((items.isEmpty() && ghosts.isEmpty()) || (rects.isEmpty() && ghosts.isEmpty())) {   // (the bars of the folder just left may still be fading out)
                txt.setColor(onSurfaceVar()); txt.setTextSize(sp(14)); txt.setFakeBoldText(false); txt.setTextAlign(Paint.Align.CENTER);
                if (items.isEmpty()) c.drawText("Nothing in this folder", getWidth() / 2f, getHeight() / 2f, txt);
                txt.setTextAlign(Paint.Align.LEFT);
                return;
            }
            // thin base line under the bars
            axis.setColor((onSurfaceVar() & 0x00FFFFFF) | 0x33000000); axis.setStrokeWidth(dp(1));
            float base = getHeight() - botPad;
            c.drawLine(0, base, getWidth(), base, axis);
            float rad = dp(8);
            for (int i = 0; i < items.size() && i < rects.size(); i++) {
                float[] d = disp(i);
                int col = i < fromC.length && !Float.isNaN(fromL[i]) && fromC[i] != 0 ? androidx.core.graphics.ColorUtils.blendARGB(fromC[i], items.get(i).color, t) : items.get(i).color;
                drawBar(c, items.get(i), i, d[0], d[1], d[2], col, base, rad);
            }
            for (Ghost g : ghosts) drawBar(c, g.n, g.idx, g.left, g.h, 1f - t, g.n.color, base, rad);   // fading out in place
        }

        private void drawBar(Canvas c, Node n, int i, float left, float h, float alpha, int color, float base, float rad) {
            tmp.set(left, base - h, left + barW, base);
            fill.setColor(color);
            fill.setAlpha((int) (255 * Math.max(0f, Math.min(1f, alpha))));
            float rr = Math.min(rad, Math.min(tmp.width() / 2f, tmp.height()));
            shape.reset();
            shape.addRoundRect(tmp, new float[]{rr, rr, rr, rr, 0, 0, 0, 0}, Path.Direction.CW);   // round on top, flat on the base line
            c.drawPath(shape, fill);

            // size on top of the bar, upright (turned 90 degrees, reads bottom to top)
            txt.setFakeBoldText(false); txt.setTextAlign(Paint.Align.LEFT);
            txt.setTextSize(sp(10.5f));
            String s = Utils.fmt(n.size);
            float avail = tmp.top - dp(10);
            float w = txt.measureText(s);
            if (avail > dp(14) && w > avail) txt.setTextSize(Math.max(sp(8f), sp(10.5f) * avail / w));
            txt.setColor(onSurface()); txt.setAlpha((int) (255 * Math.max(0f, Math.min(1f, alpha))));
            c.save();
            c.translate(tmp.centerX() + txt.getTextSize() * 0.35f, tmp.top - dp(6));
            c.rotate(-90f);
            c.drawText(s, 0, 0, txt);
            c.restore();

            // the bar's number under the base line
            txt.setTextAlign(Paint.Align.CENTER); txt.setTextSize(sp(12f));
            txt.setColor(onSurfaceVar()); txt.setAlpha((int) (255 * Math.max(0f, Math.min(1f, alpha))));
            c.drawText(String.valueOf(i + 1), tmp.centerX(), base + dp(19), txt);
            txt.setTextAlign(Paint.Align.LEFT);
        }
    }

    // ------------------------------------------------------------------ build the screen
    private void build() {
        LinearLayout rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);

        MaterialToolbar tb = new MaterialToolbar(this);
        tb.setTitle("Storage analysis");
        tb.setTitleTextAppearance(this, R.style.ToolbarTitleSmall);
        tb.setNavigationIcon(R.drawable.ic_back);
        tb.setNavigationOnClickListener(v -> back());
        rootView.addView(tb, new LinearLayout.LayoutParams(-1, dp(Utils.isLand(this) ? 40 : 56)));

        FrameLayout body = new FrameLayout(this);
        rootView.addView(body, new LinearLayout.LayoutParams(-1, 0, 1f));

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setVisibility(View.GONE);   // no loader: it simply appears as soon as the sums are ready
        body.addView(content, new FrameLayout.LayoutParams(-1, -1));

        // Internal storage / SD card
        chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.setVisibility(View.GONE);
        chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setGravity(Gravity.CENTER_VERTICAL);
        chips.setPadding(dp(16), dp(2), dp(8), dp(2));
        chipScroll.addView(chips, new FrameLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams lch = new LinearLayout.LayoutParams(-1, -2);
        lch.topMargin = dp(6);
        content.addView(chipScroll, lch);

        // breadcrumbs
        crumbScroll = new HorizontalScrollView(this);
        crumbScroll.setHorizontalScrollBarEnabled(false);
        crumbs = new LinearLayout(this);
        crumbs.setOrientation(LinearLayout.HORIZONTAL);
        crumbs.setGravity(Gravity.CENTER_VERTICAL);
        crumbs.setPadding(dp(16), dp(2), dp(16), dp(2));
        crumbScroll.addView(crumbs, new FrameLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams lcr = new LinearLayout.LayoutParams(-1, -2);
        lcr.topMargin = dp(6);
        content.addView(crumbScroll, lcr);

        // chart (pinned, scrolls sideways) + the list of names under it (scrolls up / down on its own). The two are tied: moving one moves the other.
        barScroll = new HorizontalScrollView(this) {
            @Override public boolean dispatchTouchEvent(MotionEvent e) { if (e.getActionMasked() == MotionEvent.ACTION_DOWN) touched(this); return super.dispatchTouchEvent(e); }
        };
        barScroll.setFillViewport(true);
        barScroll.setHorizontalScrollBarEnabled(false);
        barScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        bars = new BarChartView(this);
        barScroll.addView(bars, new FrameLayout.LayoutParams(-2, -1));
        LinearLayout.LayoutParams lm = new LinearLayout.LayoutParams(-1, dp(Utils.isLand(this) ? 200 : 290));
        lm.topMargin = dp(10);
        content.addView(barScroll, lm);

        pageScroll = new ScrollView(this) {   // the list of names
            @Override public boolean dispatchTouchEvent(MotionEvent e) { if (e.getActionMasked() == MotionEvent.ACTION_DOWN) touched(this); return super.dispatchTouchEvent(e); }
        };
        pageScroll.setVerticalScrollBarEnabled(false);
        pageScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        legendBox = new LinearLayout(this);
        legendBox.setOrientation(LinearLayout.VERTICAL);
        legendBox.setPadding(0, dp(10), 0, dp(24));
        pageScroll.addView(legendBox, new FrameLayout.LayoutParams(-1, -2));
        content.addView(pageScroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        barScroll.setOnScrollChangeListener((v, x, y, ox, oy) -> scrolled(v, true));
        pageScroll.setOnScrollChangeListener((v, x, y, ox, oy) -> scrolled(v, false));

        setContentView(rootView);
    }
}
