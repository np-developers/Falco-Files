package com.fm.files;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.widget.ImageViewCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Built-in music player page. The music itself is played by MusicService, so it keeps going when this page is closed
 * or the app is in the background; it stops only when the app is removed from the recent apps.
 */
public class MusicActivity extends FmActivity implements MusicService.Listener {
    @Override protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Utils.noSplitLand(base)); }   // split screen: never the horizontal layout
    static final String ACT_OPEN = "com.fm.files.MUSIC_OPEN";
    static final String X_PATH = "mpath", X_SORT = "msort";
    private static List<File> sharedList;   // the list the user was looking at (the queue is built from exactly these)

    /** sort: same meaning as MediaViewerActivity (0 name, 1 date, 2 size, 3 type, +16 reversed); list may be null (then the folder of the file is used) */
    static void open(Context c, File f, int sort, List<File> list) {
        sharedList = list;
        c.startActivity(new Intent(c, MusicActivity.class).putExtra(X_PATH, f.getPath()).putExtra(X_SORT, sort));
    }

    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService ex = Executors.newSingleThreadExecutor();
    private MusicService svc;
    private boolean bound, waiting, seeking;
    private int emptyTicks;
    private Bitmap shownArt;
    private boolean artShown;

    private ScallopArtView art;
    private android.animation.ObjectAnimator spin;   // the shape (only) turns slowly clockwise
    private View statusPaint;
    private TextView title, artist, tCur, tTot;
    private SeekBar seek;
    private ImageButton btnPlay, btnShuffle, btnRepeat;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Utils.bars(this, Utils.raisedColor(this), Utils.bodyColor(this));
        setContentView(R.layout.activity_music);

        MaterialToolbar tb = findViewById(R.id.toolbar);
        tb.setBackgroundColor(Utils.raisedColor(this));
        setSupportActionBar(tb);
        tb.setNavigationIcon(R.drawable.ic_back);
        tb.setNavigationOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());
        if (getSupportActionBar() != null) getSupportActionBar().setTitle("Now playing");

        art = findViewById(R.id.art);
        title = findViewById(R.id.title);
        artist = findViewById(R.id.artist);
        tCur = findViewById(R.id.t_cur);
        tTot = findViewById(R.id.t_tot);
        seek = findViewById(R.id.seek);
        btnPlay = findViewById(R.id.btn_play);
        btnShuffle = findViewById(R.id.btn_shuffle);
        btnRepeat = findViewById(R.id.btn_repeat);
        title.setSelected(true);   // long names scroll
        seek.setSplitTrack(false);   // the track is not cut around the dot (the start of the line was cut)
        for (android.view.ViewParent vp = seek.getParent(); vp instanceof ViewGroup; vp = vp.getParent()) { ((ViewGroup) vp).setClipChildren(false); ((ViewGroup) vp).setClipToPadding(false); if (vp == findViewById(android.R.id.content)) break; }

        // the cover is a square that fits the screen
        DisplayMetrics dm = getResources().getDisplayMetrics();
        boolean land = dm.widthPixels > dm.heightPixels;
        int side = land ? Math.min(dm.heightPixels - dp(56 + 24 + 48), dm.widthPixels * 2 / 5)
                : Math.min(dm.widthPixels - dp(56), dm.heightPixels * 2 / 5);
        side = Math.max(dp(160), side);   // the slot keeps its old size and place; only the shape inside is smaller (ScallopArtView.SHAPE_SCALE)
        ViewGroup.LayoutParams lp = art.getLayoutParams();
        lp.width = side; lp.height = side;
        art.setLayoutParams(lp);
        // narrow window (split screen, pop-up): the 5 control buttons need about 320 dp + side space, so they shrink with the window instead of being cut off
        int wDp = getResources().getConfiguration().screenWidthDp;
        if (wDp > 0 && wDp < 380 && btnPlay.getParent() instanceof ViewGroup) {
            ViewGroup row = (ViewGroup) btnPlay.getParent();
            int pad = wDp < 340 ? 12 : 16;
            if (row.getParent() instanceof ViewGroup) { ViewGroup col = (ViewGroup) row.getParent(); col.setPaddingRelative(dp(pad), col.getPaddingTop(), dp(pad), col.getPaddingBottom()); }
            float sc = Math.min(1f, (wDp - 2 * pad) / 322f);
            for (int i = 0; i < row.getChildCount(); i++) {
                View c = row.getChildAt(i);
                ViewGroup.MarginLayoutParams m = (ViewGroup.MarginLayoutParams) c.getLayoutParams();
                m.width = Math.round(m.width * sc); m.height = Math.round(m.height * sc);
                m.setMarginStart(Math.round(m.getMarginStart() * sc)); m.setMarginEnd(Math.round(m.getMarginEnd() * sc));
                c.setLayoutParams(m);
            }
        }
        final View artBox = findViewById(R.id.art_box);
        final View dvl = findViewById(R.id.land_divider), ttl = findViewById(R.id.title);
        if (artBox != null && dvl != null && ttl != null) {
            // the divider sits exactly half way between the cover's VISIBLE right edge and the left edge of the title / controls (measured on screen, redone after every layout)
            final Runnable place = () -> {
                if (art.getWidth() == 0 || ttl.getWidth() == 0) return;
                int[] a = new int[2], t = new int[2], d2 = new int[2];
                art.getLocationInWindow(a); ttl.getLocationInWindow(t);
                dvl.setTranslationX(0f); dvl.getLocationInWindow(d2);
                float artRight = a[0] + art.getWidth() / 2f + Math.min(art.getWidth(), art.getHeight()) * ScallopArtView.SHAPE_SCALE / 2f;
                dvl.setTranslationX((artRight + t[0]) / 2f - (d2[0] + dvl.getWidth() / 2f));
            };
            View.OnLayoutChangeListener ll = (v1, l1, t1, r1, b1, l0, t0, r0, b0) -> place.run();
            art.addOnLayoutChangeListener(ll); ttl.addOnLayoutChangeListener(ll); artBox.addOnLayoutChangeListener(ll);
        }
        if (artBox != null) {   // horizontal: the cover is as big as the free left half (full height, nothing on top of anything)
            artBox.addOnLayoutChangeListener((bv, bl, bt, br, bb, obl, obt, obr, obb) -> {
                int aw = br - bl - bv.getPaddingLeft() - bv.getPaddingRight(), ah = bb - bt - bv.getPaddingTop() - bv.getPaddingBottom();
                int sd = Math.max(dp(96), Math.min(aw, ah));
                ViewGroup.LayoutParams alp = art.getLayoutParams();
                if (alp != null && (alp.width != sd || alp.height != sd)) { alp.width = sd; alp.height = sd; art.setLayoutParams(alp); }
            });
            // the 5 buttons shrink with the right column instead of overlapping (short / narrow horizontal windows)
            int colDp = Math.round(getResources().getConfiguration().screenWidthDp * 1.2f / 2.2f) - 32;
            if (colDp > 0 && colDp < 322 && btnPlay.getParent() instanceof ViewGroup) {
                ViewGroup row = (ViewGroup) btnPlay.getParent();
                float sc = colDp / 322f;
                for (int i = 0; i < row.getChildCount(); i++) {
                    View c = row.getChildAt(i);
                    ViewGroup.MarginLayoutParams m = (ViewGroup.MarginLayoutParams) c.getLayoutParams();
                    m.width = Math.round(m.width * sc); m.height = Math.round(m.height * sc);
                    m.setMarginStart(Math.round(m.getMarginStart() * sc)); m.setMarginEnd(Math.round(m.getMarginEnd() * sc));
                    c.setLayoutParams(m);
                }
            }
        }
        showPlaceholder();
        spin = android.animation.ObjectAnimator.ofFloat(art, ScallopArtView.SHAPE_ROTATION, 0f, 360f);
        spin.setDuration(24000);   // one slow turn in 24 s, clockwise
        spin.setInterpolator(new android.view.animation.LinearInterpolator());
        spin.setRepeatCount(android.animation.ObjectAnimator.INFINITE);
        spin.start();
        statusStrip();

        btnPlay.setOnClickListener(v -> { if (svc != null) svc.toggle(); });
        findViewById(R.id.btn_next).setOnClickListener(v -> { if (svc != null) svc.next(); });
        findViewById(R.id.btn_prev).setOnClickListener(v -> { if (svc != null) svc.prev(); });
        btnShuffle.setOnClickListener(v -> {
            if (svc == null) return;
            svc.toggleShuffle();
            toast(svc.shuffle() ? "Shuffle on" : "Shuffle off");
        });
        btnRepeat.setOnClickListener(v -> {
            if (svc == null) return;
            svc.cycleRepeat();
            toast(new String[]{"Repeat off", "Repeat all", "Repeat one song"}[svc.repeat()]);
        });
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) { if (fromUser) tCur.setText(fmtT(p)); }
            @Override public void onStartTrackingTouch(SeekBar s) { seeking = true; }
            @Override public void onStopTrackingTouch(SeekBar s) {
                seeking = false;
                if (svc != null) svc.seekTo(s.getProgress());
            }
        });

        // the notification (Android 13+) is asked once
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && !Utils.prefs(this).getBoolean("music_notif_asked", false)) {
            Utils.prefs(this).edit().putBoolean("music_notif_asked", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 71);
        }

        // a song was tapped: build the queue (the list it was tapped in, else its folder) and hand it to the service
        String p = getIntent().getStringExtra(X_PATH);
        if (p != null && b == null) {
            final File start = new File(p);
            final int sort = getIntent().getIntExtra(X_SORT, 0);
            final List<File> given = sharedList; sharedList = null;
            waiting = true;
            ex.execute(() -> {
                final List<File> q = queueFor(start, sort, given);
                final int at = Math.max(0, q.indexOf(start));
                runOnUiThread(() -> MusicService.start(getApplicationContext(), q, at));
            });
        }
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);   // opened again from the notification: the page just shows what is playing
    }

    // ---------------- service connection ----------------
    private final ServiceConnection conn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName n, IBinder binder) {
            svc = ((MusicService.LocalBinder) binder).get();
            svc.setListener(MusicActivity.this);
            if (svc.current() == null && !waiting) emptyTicks = 10;   // nothing is playing: the page closes by itself in a moment
            render();
        }
        @Override public void onServiceDisconnected(ComponentName n) { svc = null; }
    };

    @Override protected void onStart() {
        super.onStart();
        bound = bindService(new Intent(this, MusicService.class), conn, Context.BIND_AUTO_CREATE);
        emptyTicks = 0;
        h.removeCallbacks(tick);
        h.post(tick);
        if (spin != null && spin.isPaused()) spin.resume();
    }

    @Override protected void onStop() {
        h.removeCallbacks(tick);
        if (spin != null && spin.isRunning()) spin.pause();   // not visible: no animation work
        if (svc != null) { svc.setListener(null); svc = null; }
        if (bound) { try { unbindService(conn); } catch (Exception ignored) { } bound = false; }
        super.onStop();   // unbinding does not stop the music
    }

    @Override protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        if (spin != null) spin.cancel();
        ex.shutdown();
        super.onDestroy();
    }

    @Override public void onChanged() {
        if (svc != null && svc.current() != null) waiting = false;
        render();
    }

    @Override public void onStopped() { finish(); }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (svc != null) {
                if (svc.current() == null) { if (++emptyTicks > 14 && !isFinishing()) { finish(); return; } }
                else { emptyTicks = 0; progress(); }
            }
            h.postDelayed(this, 400);
        }
    };

    // ---------------- drawing ----------------
    private void render() {
        if (svc == null || svc.current() == null) return;
        String tt = svc.title();
        if (!tt.contentEquals(title.getText())) {   // same song (play / pause / progress): leave the text alone, otherwise the scroll restarts every time
            title.setText(tt);
        }
        String ar = svc.artist(), al = svc.album();
        String sub = ar.isEmpty() ? (al.isEmpty() ? "Unknown artist" : al) : (al.isEmpty() ? ar : ar + " \u2022 " + al);
        artist.setText(sub);
        Bitmap bm = svc.art();
        if (bm == null) { if (!artShown || shownArt != null) showPlaceholder(); }
        else if (bm != shownArt) showArt(bm);
        btnPlay.setImageResource(svc.playing() ? R.drawable.ic_pause : R.drawable.ic_play_solid);
        int on = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, Color.BLACK);
        int off = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY);
        ImageViewCompat.setImageTintList(btnShuffle, ColorStateList.valueOf(svc.shuffle() ? on : off));
        btnRepeat.setImageResource(svc.repeat() == 2 ? R.drawable.ic_repeat_one : R.drawable.ic_repeat);
        ImageViewCompat.setImageTintList(btnRepeat, ColorStateList.valueOf(svc.repeat() != 0 ? on : off));
        progress();
    }

    private void progress() {
        if (svc == null || seeking) return;
        int d = svc.duration(), p = svc.position();
        seek.setMax(Math.max(1, d));
        seek.setProgress(Math.min(p, Math.max(1, d)));
        tCur.setText(fmtT(p));
        tTot.setText(d > 0 ? fmtT(d) : "--:--");
    }

    private void showArt(Bitmap bm) {
        shownArt = bm; artShown = true;
        art.setCover(bm);
    }

    /** no cover in the file: the same shape in a soft tonal colour with a music note */
    private void showPlaceholder() {
        shownArt = null; artShown = true;
        art.setPlaceholder(
                MaterialColors.getColor(this, com.google.android.material.R.attr.colorSecondaryContainer, Color.LTGRAY),
                androidx.appcompat.content.res.AppCompatResources.getDrawable(this, R.drawable.ic_audio),
                MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSecondaryContainer, Color.GRAY));
    }

    /**
     * Android 15+ draws the app under the status bar and ignores the status bar colour, so the heading bar (toolbar) must reach up behind the clock.
     * A thin view with exactly the heading's colour covers the status bar area (same colour as the toolbar, never the page colour).
     */
    private void statusStrip() {
        final ViewGroup decor = (ViewGroup) getWindow().getDecorView();
        decor.post(() -> {   // after the app's own bar helper (EdgeFix) added its view, so ours is the top one
            if (isFinishing() || isDestroyed()) return;
            final View barPaint = new View(this);   // behind the page: the heading colour reaches the screen edges (notch / navigation bar in horizontal)
            barPaint.setBackgroundColor(Utils.raisedColor(this));
            decor.addView(barPaint, 0, new android.widget.FrameLayout.LayoutParams(-1, 0, Gravity.TOP));
            statusPaint = new View(this);
            statusPaint.setBackgroundColor(Utils.raisedColor(this));
            decor.addView(statusPaint, new android.widget.FrameLayout.LayoutParams(-1, 0, Gravity.TOP));
            decor.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
                androidx.core.view.WindowInsetsCompat wi = androidx.core.view.ViewCompat.getRootWindowInsets(decor);
                if (wi == null || statusPaint == null) return;
                int top = Math.max(wi.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars() | androidx.core.view.WindowInsetsCompat.Type.displayCutout()).top, Utils.topGap(this));   // status bar hidden in horizontal: EdgeFix pads the page by the small gap, so the colour must cover that gap too (else the left strip stopped short of the heading's bottom)
                ViewGroup.LayoutParams lp = statusPaint.getLayoutParams();
                if (lp != null && lp.height != top) { lp.height = top; statusPaint.setLayoutParams(lp); }
                View tb = findViewById(R.id.toolbar);
                ViewGroup.LayoutParams bl = barPaint.getLayoutParams();
                int want = top + (tb == null ? 0 : tb.getHeight());
                if (bl != null && bl.height != want) { bl.height = want; barPaint.setLayoutParams(bl); }
            });
        });
    }

    // ---------------- menu ----------------
    @Override public boolean onCreateOptionsMenu(Menu m) {
        getMenuInflater().inflate(R.menu.menu_music, m);
        return true;
    }

    @Override public boolean onOptionsItemSelected(MenuItem it) {
        int id = it.getItemId();
        if (id == R.id.mu_queue) { showQueue(); return true; }
        if (id == R.id.mu_more) { showMore(); return true; }
        return super.onOptionsItemSelected(it);
    }

    /** Share, QuickChat, Open with, Details of the song that is playing */
    private void showMore() {
        if (svc == null || svc.current() == null) return;
        View anchor = findViewById(R.id.mu_more);
        if (anchor == null) anchor = findViewById(R.id.toolbar);
        List<String> n = new ArrayList<>(); List<Integer> ic = new ArrayList<>(), id = new ArrayList<>();
        n.add("Share"); ic.add(R.drawable.ic_share); id.add(1);
        if (Utils.qcInstalled(this)) { n.add("Send via QuickChat"); ic.add(R.drawable.ic_quickchat); id.add(2); }
        n.add("Open with\u2026"); ic.add(R.drawable.ic_open); id.add(3);
        n.add("Details"); ic.add(R.drawable.ic_info); id.add(4);
        int[] icons = new int[n.size()], ids = new int[n.size()];
        for (int k = 0; k < icons.length; k++) { icons[k] = ic.get(k); ids[k] = id.get(k); }
        Sheets.dropdown(this, anchor, n.toArray(new String[0]), icons, ids, which -> {
            File f = svc == null ? null : svc.current();
            if (f == null) return;
            if (which == 1) Utils.sendFiles(this, Collections.singletonList(f), null);
            else if (which == 2) Utils.sendFiles(this, Collections.singletonList(f), Utils.QC_PKG);
            else if (which == 3) Utils.openWith(this, f);
            else if (which == 4) details(f);
        });
    }

    private void details(File f) {
        List<String> extra = new ArrayList<>();
        if (svc != null) {
            if (svc.duration() > 0) extra.add("Length: " + fmtT(svc.duration()));
            if (!svc.artist().isEmpty()) extra.add("Artist: " + svc.artist());
            if (!svc.album().isEmpty()) extra.add("Album: " + svc.album());
        }
        InfoPanel.show(this, f, extra);   // same bottom card as everywhere
    }

    // ---------------- queue sheet ----------------
    private void showQueue() {
        if (svc == null || svc.queue().isEmpty()) return;
        final List<File> q = new ArrayList<>(svc.queue());
        final int curIdx = svc.index();
        final BottomSheetDialog d = new Sheets.SmoothSheet(this);   // glides up at normal speed
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView hd = new TextView(this);
        hd.setText("Queue \u2022 " + q.size() + (q.size() == 1 ? " song" : " songs"));
        hd.setTextSize(18);
        hd.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(this, R.font.rubik_bold));
        hd.setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, Color.BLACK));
        hd.setPadding(dp(24), dp(20), dp(24), dp(10));
        box.addView(hd);
        RecyclerView rv = new RecyclerView(this);
        rv.setLayoutManager(new LinearLayoutManager(this));
        rv.setAdapter(new QueueAdapter(q, curIdx, i -> { if (svc != null) svc.playAt(i); d.dismiss(); }));
        box.addView(rv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (getResources().getDisplayMetrics().heightPixels * (Utils.isLand(this) ? 0.45f : 0.55f))));
        d.setContentView(box);
        d.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
        if (Utils.isLand(this)) d.getBehavior().setMaxWidth(dp(460));   // horizontal: a narrow centred panel, shorter list
        d.show();
        rv.scrollToPosition(Math.max(0, curIdx - 2));
    }

    private interface Pick { void on(int index); }

    private class QueueAdapter extends RecyclerView.Adapter<QueueAdapter.VH> {
        private final List<File> q; private final int cur; private final Pick pick;
        QueueAdapter(List<File> q, int cur, Pick pick) { this.q = q; this.cur = cur; this.pick = pick; }

        class VH extends RecyclerView.ViewHolder {
            final TextView name, sub;
            VH(LinearLayout row, TextView name, TextView sub) { super(row); this.name = name; this.sub = sub; }
        }

        @Override public VH onCreateViewHolder(ViewGroup p, int type) {
            LinearLayout row = new LinearLayout(p.getContext());
            row.setOrientation(LinearLayout.VERTICAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(24), dp(10), dp(24), dp(10));
            row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            android.util.TypedValue tv = new android.util.TypedValue();
            if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) row.setBackgroundResource(tv.resourceId);
            TextView name = new TextView(p.getContext());
            name.setSingleLine(true); name.setEllipsize(android.text.TextUtils.TruncateAt.END); name.setTextSize(15);
            TextView sub = new TextView(p.getContext());
            sub.setSingleLine(true); sub.setTextSize(12);
            sub.setTextColor(MaterialColors.getColor(p.getContext(), com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY));
            row.addView(name); row.addView(sub);
            return new VH(row, name, sub);
        }

        @Override public void onBindViewHolder(VH vh, int pos) {
            File f = q.get(pos);
            String n = f.getName();
            int dot = n.lastIndexOf('.');
            vh.name.setText(dot > 0 ? n.substring(0, dot) : n);
            boolean now = pos == cur;
            vh.name.setTextColor(MaterialColors.getColor(vh.itemView.getContext(),
                    now ? androidx.appcompat.R.attr.colorPrimary : com.google.android.material.R.attr.colorOnSurface, Color.BLACK));
            vh.name.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(vh.itemView.getContext(), now ? R.font.rubik_bold : R.font.rubik_regular));
            vh.sub.setText(Utils.fmt(f.length()));
            vh.itemView.setOnClickListener(v -> { int a = vh.getBindingAdapterPosition(); if (a >= 0) pick.on(a); });
        }

        @Override public int getItemCount() { return q.size(); }
    }

    // ---------------- queue building ----------------
    private static class Ent { File f; long d, s; String n; }

    private static List<File> queueFor(File start, int sort, List<File> given) {
        if (given != null) {
            List<File> out = new ArrayList<>();
            for (File f : given) if (Utils.isAudio(f.getName())) out.add(f);
            if (out.contains(start)) return out;
        }
        List<Ent> es = new ArrayList<>();
        File dir = start.getParentFile();
        File[] fs = dir == null ? null : dir.listFiles();
        boolean has = false;
        if (fs != null) for (File f : fs) {
            String n = f.getName();
            if (n.startsWith(".") || !f.isFile() || !Utils.isAudio(n)) continue;
            Ent e = new Ent(); e.f = f; e.n = n; e.d = f.lastModified(); e.s = f.length();
            es.add(e);
            if (f.equals(start)) has = true;
        }
        if (!has) { Ent e = new Ent(); e.f = start; e.n = start.getName(); e.d = start.lastModified(); e.s = start.length(); es.add(e); }
        final int s = sort & 15;
        final boolean rev = (sort & 16) != 0;
        Collections.sort(es, (a, b) -> {
            int r;
            switch (s) {
                case 1: r = Long.compare(b.d, a.d); break;
                case 2: r = Long.compare(b.s, a.s); break;
                case 3: r = Utils.ext(a.n).compareToIgnoreCase(Utils.ext(b.n)); break;
                default: r = 0;
            }
            if (r == 0) r = a.n.compareToIgnoreCase(b.n);
            return rev ? -r : r;
        });
        List<File> out = new ArrayList<>();
        for (Ent e : es) out.add(e.f);
        return out;
    }

    // ---------------- small helpers ----------------
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private static String fmtT(int ms) {
        int s = Math.max(0, ms) / 1000, hr = s / 3600, m = (s % 3600) / 60, sec = s % 60;
        return hr > 0 ? String.format(Locale.US, "%d:%02d:%02d", hr, m, sec) : String.format(Locale.US, "%d:%02d", m, sec);
    }
}
