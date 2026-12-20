package com.fm.files;

import android.content.Context;
import android.content.Intent;
import android.graphics.BitmapFactory;
import android.graphics.Bitmap;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaMetadataRetriever;
import android.media.MediaScannerConnection;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.VelocityTracker;
import android.view.ScaleGestureDetector;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.MarginPageTransformer;
import androidx.viewpager2.widget.ViewPager2;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Built-in image + video viewer.
 * Swipe left / right to move through every image and video of the same folder, pinch / double-tap to zoom images.
 * Video: seek bar with played / total time (h:mm:ss), previous / play-pause / next, sound on/off, repeat, double-tap left / right to skip 10s, capture, rotate, 3 dots (lock, speed). Bottom bar: share, edit, bin, 3 dots (wallpaper, rename, QuickChat, details, open with).
 * details, open with and move to Bin.
 */
public class MediaViewerActivity extends FmActivity {
    @Override protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Utils.noSplitLand(base)); }   // split screen: never the horizontal layout
    static final String X_PATH = "vpath", X_SORT = "vsort";

    /** opens the viewer on this file; the pager holds all images + videos of the file's folder */
    static List<File> sharedList;   // the list the user was looking at (swipe through exactly these)
    static void open(Context c, File f, int sort, List<File> list) { sharedList = list; open(c, f, sort); }
    static void open(Context c, File f, int sort) {
        Intent in = new Intent(c, MediaViewerActivity.class).putExtra(X_PATH, f.getPath()).putExtra(X_SORT, sort);
        c.startActivity(in);   // the normal page transition (same as every other screen)
    }

    private String startPath;

    /** back: the normal page transition */
    private void closeViewer() {
        if (isFinishing()) return;
        finish();   // the normal page transition back
    }

    private final List<File> files = new ArrayList<>();
    private ViewPager2 pager;
    private PageAdapter adapter;
    private View root, top, bottom, vrow, titleBox;
    private com.google.android.material.button.MaterialButton btnVMore, btnRotate;
    private SplitPill pill;                 // top right: rotate + 3 dots (landscape = one split capsule)
    private View trGap;
    private android.content.res.ColorStateList rippleOrig;   // the buttons' own ripple (portrait); landscape draws its own touch layer
    private int capFill = 0x66808080;       // colour of the 3 dots capsule (= the tonal button colour)
    private com.google.android.material.button.MaterialButton btnBack, btnRepeat, btnLock, btnFull, sShot, sSpeed;
    private View speedBar; private android.widget.TextView speedV; private android.widget.SeekBar speedSeek; private boolean speedOpen;
    private TextView title, sub;
    private com.google.android.material.button.MaterialButton btnPlay, btnMute, btnShot, btnUnlock;   // Material 3 Expressive icon buttons
    private View side, opts;           // landscape: Share / Edit / Bin / 3 dots column on the right (side); portrait: the same buttons in the bottom bar (opts)
    private TextView tCur, tTot;
    private ImageView shotPrev;
    private View flash;
    private com.google.android.material.slider.Slider seek;   // standard Material 3 slider
    private WindowInsetsControllerCompat wc;
    private boolean uiShown = true, muted, landscape, seeking, wasPlaying;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService ex = Executors.newSingleThreadExecutor();

    // player (one Media3 ExoPlayer, bound to the page that is on screen)
    private androidx.media3.exoplayer.ExoPlayer mp;
    private boolean swOnly;            // hardware decoder failed / missing for this video: only software decoders are used (set once, per video)
    private VideoVH playingVh;
    private int playingPos = -1, videoW, videoH;
    private boolean prepared;
    private boolean firstFrame;        // the player has really drawn a picture on the surface (only then the poster may leave)
    private File playingFile;          // the file that the player has now (the position in the list can move: delete / undo / rename / list reload)
    private boolean noAudio, noSubs;   // retry flags: the sound / the subtitle file of this video made the player fail, so it runs again without them
    private boolean badVideo;          // this video cannot be shown on this phone (decoder missing / not supported): the poster stays instead of a black picture
    private boolean seekBusy;          // a seek is still running (drag on the strip): only the LAST wanted position is sent after it, seeks never pile up
    private int pendingSeek = -1;

    // player features (v327)
    private static final float[] SPEEDS = {.25f, .5f, .75f, 1f, 1.25f, 1.5f, 2f, 3f, 4f};
    private static final String[] ASPECTS = {"Fit", "Fill (crop)", "Stretch", "16:9", "4:3"};
    private float speed = 1f;          // playback speed (kept for the next videos too)
    private int aspect;                // index in ASPECTS
    private boolean loop;              // repeat the video
    private boolean locked;            // touch lock
    private boolean showStats;         // playback info (resolution, decoder, dropped frames)
    private boolean shotPause;         // the video is paused for a moment only to take a screenshot
    private boolean inPip, pipAsked;
    private File subFile;              // subtitle file next to the video
    private boolean subsAuto, subsOff;
    private String decoderName = "";
    private int dropped;
    private long resumeFrom;
    private float briAcc = -1f, volAcc = -1f;
    private boolean unlockDown;
    private android.net.Uri lastShot;

    private long lastPosMove; private int lastPosSeen = -1, freezeTries;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (mp == null || !prepared) return;
            try {
                int pos = (int) mp.getCurrentPosition();
                long nowMs = System.currentTimeMillis();
                if (!safePlaying() || seeking || pos != lastPosSeen) {
                    lastPosSeen = pos; lastPosMove = nowMs;
                    if (!safePlaying()) freezeTries = 0;
                } else if (nowMs - lastPosMove > 2500 && mp.getPlaybackState() == androidx.media3.common.Player.STATE_READY) {
                    // the clock stopped while playing (picture froze): re-attach the surface; if still stuck, jump to the same spot
                    freezeTries++; lastPosMove = nowMs;
                    rebindSurface(0);
                    if (freezeTries >= 2) { freezeTries = 0; mp.seekTo(pos); }
                }
                if (seek.getValueTo() <= 1f) {   // some files (ts, mkv, broken mp4) do not tell their length at the start: it is picked up as soon as it is known
                    long dd = mp.getDuration();
                    if (dd > 0) { setSeekMax((int) dd); tTot.setText(hms((int) dd)); }
                }
                if (!seeking && uiShown) { setSeek(pos); tCur.setText(hms(pos)); }   // nothing is redrawn while the controls are hidden: the phone keeps all its power for the video
                if (showStats && playingVh != null) playingVh.stats.setText(statsText());
            } catch (Exception ignored) { Utils.log(ignored); }
            h.postDelayed(this, uiShown ? 250 : 500);
        }
    };
    private final Runnable hideRun = () -> {
        if (uiShown && !seeking && !locked && safePlaying() && isVideo(pager.getCurrentItem())) setUi(false);
    };
    private final Runnable hideUnlock = () -> {
        if (btnUnlock == null) return;
        btnUnlock.animate().cancel();
        if (!locked) { btnUnlock.setVisibility(View.GONE); return; }
        btnUnlock.animate().alpha(.25f).setDuration(700).start();   // locked: the icon stays, only very faint
    };
    private final Runnable hideShot = () -> {
        if (shotPrev == null) return;
        shotPrev.animate().cancel();
        shotPrev.animate().alpha(0f).setDuration(220).withEndAction(() -> { if (shotPrev.getAlpha() == 0f) shotPrev.setVisibility(View.GONE); }).start();
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        lockOrientationForViewer();   // auto-rotate on: no turning by itself; only the rotate button turns the viewer
        // draw under the notch / cut-out always, so hiding the system bars never moves or resizes the picture
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams wlp = getWindow().getAttributes();
            wlp.layoutInDisplayCutoutMode = android.os.Build.VERSION.SDK_INT >= 30
                    ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(wlp);
        }
        setContentView(R.layout.activity_viewer);
        wc = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        // light mode: the header / bottom bar are light, so the status / navigation bar icons are dark
        boolean night = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        wc.setAppearanceLightStatusBars(!night);
        wc.setAppearanceLightNavigationBars(!night);
        wc.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);

        root = findViewById(R.id.root); top = findViewById(R.id.top); bottom = findViewById(R.id.bottom);
        // the black "#000000" of the root is a ColorDrawable whose state the whole app shares (same colour = same cached state: window background, video pages ...).
        // Drag-to-close changes its alpha: without mutate() that alpha leaked into every black background, so the next viewer / the Recents picture came out see-through.
        if (root.getBackground() != null) root.getBackground().mutate();
        top.addOnLayoutChangeListener((tv, tl, tt0, tr0, tb0, otl, ott, otr, otb) -> {
            if (side != null && (tb0 - tt0) != (otb - ott) && isLand()) side.post(this::applyBars);
        });
        title = findViewById(R.id.v_title); sub = findViewById(R.id.v_sub);
        vrow = findViewById(R.id.vrow); seek = findViewById(R.id.seek); btnRotate = findViewById(R.id.btn_rotate); btnVMore = findViewById(R.id.btn_vmore);
        pill = findViewById(R.id.tr_pill); trGap = findViewById(R.id.tr_gap);
        rippleOrig = btnVMore.getRippleColor();
        btnPlay = findViewById(R.id.btn_play);
        btnMute = findViewById(R.id.btn_mute);
        side = findViewById(R.id.side); opts = findViewById(R.id.opts);
        btnShot = findViewById(R.id.btn_shot);
        btnBack = findViewById(R.id.btn_back); titleBox = findViewById(R.id.title_box);
        btnRepeat = findViewById(R.id.btn_repeat); btnLock = findViewById(R.id.btn_lock);
        btnFull = findViewById(R.id.btn_full); sSpeed = findViewById(R.id.s_speed);
        sShot = findViewById(R.id.s_shot); speedBar = findViewById(R.id.speed_bar);
        speedV = findViewById(R.id.speed_v); speedSeek = findViewById(R.id.speed_seek);
        btnUnlock = findViewById(R.id.btn_unlock);
        tCur = findViewById(R.id.t_cur); tTot = findViewById(R.id.t_tot);
        shotPrev = findViewById(R.id.shot_prev); flash = findViewById(R.id.flash);
        pager = findViewById(R.id.pager);
        startPath = getIntent().getStringExtra(X_PATH);
        pager.setAlpha(1f);
        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (locked) { showUnlock(); toast("Controls are locked"); return; }
                closeViewer();
            }
        });

        final float d = getResources().getDisplayMetrics().density;
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            // ignoring visibility: hiding the system bars must not change the bars' padding (that made them jump while fading)
            Insets s = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            bars = s;
            cutTop = insets.getInsets(WindowInsetsCompat.Type.displayCutout()).top;
            applyBars();
            return insets;
        });

        String path = getIntent().getStringExtra(X_PATH);
        if (path == null) { finish(); return; }
        final File start = new File(path);
        final int sort = getIntent().getIntExtra(X_SORT, 0);

        adapter = new PageAdapter();
        pager.setAdapter(adapter);
        pager.setOffscreenPageLimit(ViewPager2.OFFSCREEN_PAGE_LIMIT_DEFAULT);   // at first ONLY the tapped picture is built: the neighbours (and the other images of the folder) are not drawn behind it
        pager.setPageTransformer(new MarginPageTransformer((int) (16 * d)));
        pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override public void onPageSelected(int p) { onPage(p); }
        });

        findViewById(R.id.btn_back).setOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());
        // the same four buttons exist twice: in the bottom bar (portrait) and in the right column (landscape)
        for (int id : new int[]{R.id.btn_share}) findViewById(id).setOnClickListener(v -> { if (cur() != null) Utils.sendFiles(this, Collections.singletonList(cur()), null); });
        for (int id : new int[]{R.id.btn_edit}) findViewById(id).setOnClickListener(v -> editWith());
        for (int id : new int[]{R.id.btn_bin}) findViewById(id).setOnClickListener(v -> confirmDelete());
        for (int id : new int[]{R.id.btn_more}) findViewById(id).setOnClickListener(this::showMore);
        muted = !Profile.videoSound(this);   // Settings > Media settings > Play videos with sound
        btnMute.setIconResource(muted ? R.drawable.ic_volume_off : R.drawable.ic_volume_on);
        // Material 3 Expressive toggle: checked (playing, pause icon) = square shape, unchecked (paused, play icon) = round. The colours are fixed, so nothing changes colour.
        btnPlay.setCheckable(true);
        btnPlay.setBackgroundTintList(getColorStateList(R.color.fm_btn_tonal_solid));
        btnPlay.setIconTint(getColorStateList(R.color.fm_btn_on_tonal));
        btnPlay.setChecked(false);
        btnPlay.setOnClickListener(v -> { togglePlay(); updatePlayIcon(); });   // (the toggle button flips itself on a tap: updatePlayIcon puts it back in line with the real state)
        btnMute.setOnClickListener(v -> {
            muted = !muted;
            btnMute.setIconResource(muted ? R.drawable.ic_volume_off : R.drawable.ic_volume_on);
            if (mp != null) { try { mp.setVolume(muted ? 0f : 1f); } catch (Exception ignored) { Utils.log(ignored); } }
        });
        btnRotate.setOnClickListener(v -> rotateScreen());
        sSpeed.setOnClickListener(v -> toggleSpeedBar());
        sShot.setOnClickListener(v -> takeShot());
        speedSeek.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar sb, int p, boolean fromUser) {
                if (!fromUser) return;
                float s = .5f + .25f * p;
                setSpeed(s);
                speedV.setText(speedText(s));
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar sb) { h.removeCallbacks(hideRun); }
            @Override public void onStopTrackingTouch(android.widget.SeekBar sb) { autoHide(); }
        });
        btnRepeat.setOnClickListener(v -> { autoHide(); toggleLoop(); });
        btnLock.setOnClickListener(v -> setLocked(true));
        btnFull.setOnClickListener(v -> { autoHide(); toggleFill(); });
        applyOrientation();
        // ---- player features
        btnShot.setOnClickListener(v -> takeShot());
        btnVMore.setOnClickListener(v -> {
            if (isLand()) { setCapsule(!capOpen); autoHide(); }   // landscape: open / close the right capsule
            else { autoHide(); videoMenu(v); }
        });
        // landscape: touching rotate / 3 dots expands the pressed half of the capsule (SplitPill does the drawing); never eats the click
        View.OnTouchListener pillTouch = (pillV, pillE) -> {
            int pillAct = pillE.getActionMasked();
            if (pillAct == MotionEvent.ACTION_DOWN) pill.press(pillV, true);
            else if (pillAct == MotionEvent.ACTION_UP || pillAct == MotionEvent.ACTION_CANCEL) pill.press(pillV, false);
            return false;
        };
        btnRotate.setOnTouchListener(pillTouch);
        btnVMore.setOnTouchListener(pillTouch);
        side.setBackground(capBg);
        btnUnlock.setOnClickListener(v -> setLocked(false));
        shotPrev.setOnClickListener(v -> openLastShot());
        seek.setLabelFormatter(v -> hms((int) v));   // small time bubble right above the line while it is touched
        seek.addOnSliderTouchListener(new com.google.android.material.slider.Slider.OnSliderTouchListener() {
            @Override public void onStartTrackingTouch(@NonNull com.google.android.material.slider.Slider sl) {
                seeking = true;
                h.removeCallbacks(hideRun);
                wasPlaying = safePlaying();
                if (wasPlaying) { try { mp.pause(); } catch (Exception ignored) { Utils.log(ignored); } }
            }
            @Override public void onStopTrackingTouch(@NonNull com.google.android.material.slider.Slider sl) {
                int ms = (int) sl.getValue();
                seeking = false; pendingSeek = -1;
                if (mp != null && prepared) {
                    try { mp.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT); mp.seekTo(ms); if (wasPlaying) mp.play(); } catch (Exception ignored) { Utils.log(ignored); }
                }
                if (playingVh != null) playingVh.fadeHint();
                updatePlayIcon(); updateKeepOn();
                autoHide();
            }
        });
        seek.addOnChangeListener((sl, value, fromUser) -> {
            if (!fromUser) return;
            int ms = (int) value;
            // dragging: jump to the nearest key frame (instant, even on a long 4K / 8K video)
            if (mp != null && prepared) {
                try { mp.setSeekParameters(androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC); mp.seekTo(ms); } catch (Exception ignored) { Utils.log(ignored); }
                tCur.setText(hms(ms));
            }
        });

        final List<File> given = sharedList; sharedList = null;
        if (given != null && given.contains(start)) {
            // the list is already known: it is set in the same frame as the start position, so the first layout is the tapped picture (no page 0 flash, no wait for a thread)
            files.addAll(given);
            adapter.notifyDataSetChanged();
            int i0 = Math.max(0, files.indexOf(start));
            pager.setCurrentItem(i0, false);
            onPage(i0);
            settleNeighbours();
            return;
        }
        // the folder's images + videos have to be listed: the tapped file shows at once on its own, the swipe list follows
        files.add(start);
        adapter.notifyDataSetChanged();
        onPage(0);
        ex.execute(() -> {
            final List<File> l = listMedia(start, sort);
            h.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                int i = Math.max(0, l.indexOf(start));
                if (playingPos == 0 && mp != null) playingPos = i;   // the video that already started keeps playing, it only moves to its place in the list
                files.clear(); files.addAll(l);
                adapter.notifyDataSetChanged();
                pager.setCurrentItem(i, false);
                onPage(i);
                settleNeighbours();
            });
        });
    }

    /** once the tapped picture is on screen the pages next to it are prepared too (swiping is then instant) */
    private void settleNeighbours() {
        h.postDelayed(() -> { if (!isFinishing() && !isDestroyed()) pager.setOffscreenPageLimit(1); }, 450);
    }

    // ---------------- list ----------------
    private static class Ent { File f; long d, s; String n; }

    private static List<File> listMedia(File start, int sort) {
        List<Ent> es = new ArrayList<>();
        File dir = start.getParentFile();
        File[] fs = dir == null ? null : dir.listFiles();
        boolean has = false;
        if (fs != null) for (File f : fs) {
            String n = f.getName();
            if (n.startsWith(".") || !f.isFile() || !(Utils.isImage(n) || Utils.isVideo(n))) continue;
            Ent e = new Ent(); e.f = f; e.n = n; e.d = f.lastModified(); e.s = f.length();
            es.add(e);
            if (f.equals(start)) has = true;
        }
        if (!has) { Ent e = new Ent(); e.f = start; e.n = start.getName(); e.d = start.lastModified(); e.s = start.length(); es.add(e); }
        final int s = sort & 15;
        final boolean rev = (sort & 16) != 0;
        Collections.sort(es, new Comparator<Ent>() {
            @Override public int compare(Ent a, Ent b) {
                int r;
                switch (s) {
                    case 1: r = Long.compare(b.d, a.d); break;
                    case 2: r = Long.compare(b.s, a.s); break;
                    case 3: r = Utils.ext(a.n).compareToIgnoreCase(Utils.ext(b.n)); break;
                    default: r = 0;
                }
                if (r == 0) r = a.n.compareToIgnoreCase(b.n);
                return rev ? -r : r;
            }
        });
        List<File> out = new ArrayList<>();
        for (Ent e : es) out.add(e.f);
        return out;
    }

    private File cur() {
        int p = pager == null ? -1 : pager.getCurrentItem();
        return p >= 0 && p < files.size() ? files.get(p) : null;
    }
    private boolean isVideo(int p) { return p >= 0 && p < files.size() && Utils.isVideo(files.get(p).getName()); }

    private String dayLabel(long ms) {
        java.util.Calendar c = java.util.Calendar.getInstance(), n = java.util.Calendar.getInstance();
        c.setTimeInMillis(ms);
        if (c.get(java.util.Calendar.YEAR) == n.get(java.util.Calendar.YEAR) && c.get(java.util.Calendar.DAY_OF_YEAR) == n.get(java.util.Calendar.DAY_OF_YEAR)) return "Today";
        n.add(java.util.Calendar.DAY_OF_YEAR, -1);
        if (c.get(java.util.Calendar.YEAR) == n.get(java.util.Calendar.YEAR) && c.get(java.util.Calendar.DAY_OF_YEAR) == n.get(java.util.Calendar.DAY_OF_YEAR)) return "Yesterday";
        boolean thisYear = c.get(java.util.Calendar.YEAR) == java.util.Calendar.getInstance().get(java.util.Calendar.YEAR);
        return new java.text.SimpleDateFormat(thisYear ? "d MMMM" : "d MMMM yyyy", Locale.getDefault()).format(new Date(ms));
    }

    /** the Details card's picture is decoded in the background while the picture / video is on screen, so the card shows it at once */
    private void preloadInfoThumb(final File f) {
        if (SvgLoader.is(f.getName()) || !(Utils.isImage(f.getName()) || Utils.isVideo(f.getName()))) return;
        h.postDelayed(() -> {
            if (isFinishing() || isDestroyed() || !f.equals(cur())) return;
            try { Glide.with(getApplicationContext()).load(f).override(900, 600).centerCrop().preload(); } catch (Exception ignored) { Utils.log(ignored); }
        }, 500);
    }

    // ---------------- page changes ----------------
    private void onPage(int p) {
        if (p < 0 || p >= files.size()) return;
        File f = files.get(p);
        findViewById(R.id.btn_bin).setContentDescription(inBin(f) ? "Delete permanently" : "Move to Bin");
        long when = f.lastModified();
        title.setText(dayLabel(when));   // Today / Yesterday / 25 December (the file name is not shown)
        sub.setText(new java.text.SimpleDateFormat("hh:mm a", Locale.getDefault()).format(new Date(when)));
        preloadInfoThumb(f);
        syncPlayer();
        updateBottom();
        syncBars();
        warmNeighbours(p);
    }

    // ---------------- chrome (top bar / controls / system bars) ----------------

    // ---------------- swipe down to close ----------------
    private float dragX0, dragY0, dragDy;
    private boolean dragTrack, dragging, dragUiWas;
    private VelocityTracker dragVt;

    /** one finger, moving mostly DOWN on an image / video that is not zoomed: the picture follows the finger and fades; let go far enough (or flick) and the viewer closes */
    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (pager == null || files.isEmpty()) return super.dispatchTouchEvent(e);
        if (locked) {   // touch lock: only the unlock button works, a tap anywhere shows it
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                android.graphics.Rect r = new android.graphics.Rect();
                unlockDown = btnUnlock.getVisibility() == View.VISIBLE && btnUnlock.getGlobalVisibleRect(r) && r.contains((int) e.getRawX(), (int) e.getRawY());
            }
            if (unlockDown) {
                boolean res = super.dispatchTouchEvent(e);
                if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) unlockDown = false;
                return res;
            }
            if (a == MotionEvent.ACTION_UP) showUnlock();
            return true;
        }
        final int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragging = false;
                // video: the left / right third of the picture is brightness / volume (vertical swipe), only the middle still closes the viewer by a swipe down
                dragTrack = pager.getScrollState() == ViewPager2.SCROLL_STATE_IDLE && !onFilmStrip(e) && !videoSideZone(e);
                if (dragTrack) {
                    dragX0 = e.getRawX(); dragY0 = e.getRawY();
                    if (dragVt != null) dragVt.recycle();
                    dragVt = VelocityTracker.obtain(); dragVt.addMovement(e);
                }
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (dragging) return true;
                dragTrack = false;
                break;
            case MotionEvent.ACTION_MOVE:
                if (dragVt != null && (dragTrack || dragging)) dragVt.addMovement(e);
                if (dragging) { dragDy = Math.max(0f, e.getRawY() - dragY0); applyDrag(dragDy); return true; }
                if (dragTrack && e.getPointerCount() == 1) {
                    float dx = e.getRawX() - dragX0, dy = e.getRawY() - dragY0;
                    if (dy > slop && dy > Math.abs(dx) * 1.5f) {
                        if (pageZoomed()) { dragTrack = false; break; }
                        dragging = true; dragTrack = false;
                        dragUiWas = uiShown; if (uiShown) setUi(false);
                        MotionEvent c = MotionEvent.obtain(e); c.setAction(MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(c); c.recycle();   // the page / pager must let go of this touch
                        return true;
                    }
                    if (Math.abs(dx) > slop || dy < -slop) dragTrack = false;   // sideways = pager swipe, upwards = not ours
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragTrack = false;
                if (dragging) {
                    dragging = false;
                    float vy = 0f;
                    if (dragVt != null) { dragVt.addMovement(e); dragVt.computeCurrentVelocity(1000); vy = dragVt.getYVelocity(); }
                    if (dragVt != null) { dragVt.recycle(); dragVt = null; }
                    endDrag(vy, e.getActionMasked() == MotionEvent.ACTION_CANCEL);
                    return true;
                }
                break;
        }
        return super.dispatchTouchEvent(e);
    }

    private boolean videoSideZone(MotionEvent e) {
        if (root == null || root.getWidth() <= 0 || !isVideo(pager.getCurrentItem())) return false;
        float x = e.getX() / root.getWidth();
        return x < .33f || x > .67f;
    }

    private boolean onFilmStrip(MotionEvent e) {
        if (vrow == null || vrow.getVisibility() != View.VISIBLE || bottom.getAlpha() < .5f) return false;
        android.graphics.Rect r = new android.graphics.Rect();
        return vrow.getGlobalVisibleRect(r) && r.contains((int) e.getRawX(), (int) e.getRawY());
    }

    private boolean pageZoomed() {
        try {
            RecyclerView rv = (RecyclerView) pager.getChildAt(0);
            RecyclerView.ViewHolder vh = rv.findViewHolderForAdapterPosition(pager.getCurrentItem());
            if (vh instanceof ImageVH) return ((ImageVH) vh).zoom.isZoomed();
            if (vh instanceof VideoVH) return ((VideoVH) vh).zoom > 1.02f;
        } catch (Exception ignored) { Utils.log(ignored); }
        return false;
    }

    private void applyDrag(float dy) {
        float p = Math.min(1f, dy / (root.getHeight() * .5f));
        pager.setTranslationY(dy);
        float s = 1f - .12f * p;
        pager.setScaleX(s); pager.setScaleY(s);
        if (root.getBackground() != null) root.getBackground().setAlpha((int) (255 * (1f - .75f * p)));
    }

    private void endDrag(float vy, boolean cancelled) {
        float need = 110 * getResources().getDisplayMetrics().density;
        if (!cancelled && (dragDy > need || (vy > 1400f && dragDy > 24f))) {
            pager.animate().translationY(root.getHeight()).alpha(0f).setDuration(180).withEndAction(() -> {
                finish();
                overridePendingTransition(0, 0);
            }).start();
            if (root.getBackground() != null) {
                android.animation.ValueAnimator a = android.animation.ValueAnimator.ofInt(root.getBackground().getAlpha(), 0);
                a.setDuration(180); a.addUpdateListener(x -> { if (root.getBackground() != null) root.getBackground().setAlpha((int) x.getAnimatedValue()); });
                a.start();
            }
        } else {
            pager.animate().translationY(0f).scaleX(1f).scaleY(1f).setDuration(180).start();
            if (root.getBackground() != null) {
                android.animation.ValueAnimator a = android.animation.ValueAnimator.ofInt(root.getBackground().getAlpha(), 255);
                a.setDuration(180); a.addUpdateListener(x -> { if (root.getBackground() != null) root.getBackground().setAlpha((int) x.getAnimatedValue()); });
                a.start();
            }
            if (dragUiWas) setUi(true);
        }
        dragDy = 0f;
    }

    private void toggleUi() { setUi(!uiShown); }

    private void setUi(boolean show) {
        uiShown = show;
        if (!show) speedOpen = false;
        fade(top, show);
        updateBottom();
        syncBars();
        if (show) syncProgress();
        autoHide();
        moveSubs();
    }

    private void updateBottom() {
        boolean vid = isVideo(pager.getCurrentItem());
        vrow.setVisibility(vid ? View.VISIBLE : View.GONE);
        int vis = vid ? View.VISIBLE : View.GONE;
        boolean land = isLand();
        // capture: portrait = header, landscape = top right. rotate / 3 dots: portrait header only (landscape has them in the control row)
        btnShot.setVisibility(vid && !land ? View.VISIBLE : View.GONE);
        sShot.setVisibility(vid && land ? View.VISIBLE : View.GONE);
        sSpeed.setVisibility(vid && land ? View.VISIBLE : View.GONE);
        speedBar.setVisibility(speedOpen && uiShown && vid ? View.VISIBLE : View.GONE);
        btnRotate.setVisibility(vid ? View.VISIBLE : View.GONE);   // top right pill, both orientations
        btnVMore.setVisibility(vid ? View.VISIBLE : View.GONE);
        fade(bottom, uiShown && (vid || !land));   // landscape + picture: the bottom bar would be empty (its buttons are in the right column)
        if (!(uiShown && land)) closeCapsuleNow();   // the capsule lives only while the landscape controls are shown
        fade(btnPlay, uiShown && vid);              // play / pause: middle of the picture
    }

    /** the video surface is re-created while the screen turns: the player is bound to the new one (otherwise only the sound plays) */
    private void rebindSurface(final int tries) {
        h.postDelayed(() -> {
            if (isFinishing() || isDestroyed() || mp == null || playingVh == null) return;
            SurfaceView sv = playingVh.surface;
            if (!sv.getHolder().getSurface().isValid() && tries < 10) { rebindSurface(tries + 1); return; }
            try { mp.clearVideoSurfaceView(sv); mp.setVideoSurfaceView(sv); } catch (Exception ignored) { Utils.log(ignored); }
            fitVideo(playingVh);
        }, tries == 0 ? 250 : 100);
    }

    /** waits (max ~1 s) until the video view has a valid surface again, then runs `go` */
    private void waitSurface(final int tries, final Runnable go) {
        h.postDelayed(() -> {
            if (isFinishing() || isDestroyed() || mp == null || playingVh == null) return;
            if (!playingVh.surface.getHolder().getSurface().isValid() && tries < 10) { waitSurface(tries + 1, go); return; }
            go.run();
        }, tries == 0 ? 350 : 100);   // 350 ms: after rebindSurface() (250 ms) has re-attached the player, so the repainted frame is not lost again
    }

    /**
     * BLACK SCREEN after the app was in the background (home, screen off, another app) or the screen was turned:
     * the SurfaceView's surface is destroyed and made new, and a PAUSED player never draws a frame by itself again, so the picture stays black
     * until play is pressed. Here the same position is asked once more: the decoder draws that frame on the new surface.
     */
    private void repaintVideo() {
        if (mp == null || !prepared || playingVh == null || badVideo) return;
        waitSurface(0, () -> {
            try {
                if (mp == null || !prepared || safePlaying() || mp.getPlaybackState() == androidx.media3.common.Player.STATE_ENDED) return;
                mp.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT);
                mp.seekTo(mp.getCurrentPosition());
            } catch (Exception ignored) { Utils.log(ignored); }
        });
    }

    private Insets bars = Insets.NONE;
    private int cutTop;

    /** portrait (pictures and videos): status + navigation bar follow the controls. landscape video = full screen: the navigation bar never comes back on a tap
     *  (a swipe from the edge still shows it for a moment), no status bar at all. landscape picture: as before */
    private void syncBars() {
        if (wc == null) return;
        final int nav = WindowInsetsCompat.Type.navigationBars(), status = WindowInsetsCompat.Type.statusBars();
        boolean vid = pager != null && isVideo(pager.getCurrentItem());
        if (isLand()) {
            wc.hide(status);
            if (vid || aspect == 1 || !uiShown) wc.hide(nav); else wc.show(nav);
        } else if (uiShown) {
            wc.show(status);
            wc.show(nav);   // portrait: the phone's navigation bar shows with the controls for videos too (landscape video stays full screen)
        } else wc.hide(WindowInsetsCompat.Type.systemBars());
    }

    /** paddings that depend on the system bars / cut-out: header, the full-width options bar, the time line, the right column */
    private void applyBars() {
        final float d = getResources().getDisplayMetrics().density;
        boolean land = isLand();
        Insets s = bars;
        int edge = (int) ((land ? 20 : 4) * d);   // landscape: the buttons do not sit on the screen edge
        int tp = edge + s.left, tr = edge + s.right, tt = land ? cutTop + (int) (12 * d) : s.top;   // landscape: no status bar, but a little air above the header
        if (top.getPaddingTop() != tt || top.getPaddingLeft() != tp || top.getPaddingRight() != tr) top.setPadding(tp, tt, tr, (int) (8 * d));
        // the options bar is full width (the glass reaches the screen edges and the bottom edge), its buttons stay clear of the bars
        opts.setPadding(s.left, (int) (8 * d), s.right, (int) (8 * d) + s.bottom);
        // the time line floats on the picture; landscape: no options bar under it, so it keeps clear of the bottom edge and of the right column
        vrow.setPadding((int) (12 * d) + s.left, 0, (int) (12 * d) + s.right + (land ? (int) (76 * d) : 0), land ? (int) (8 * d) + s.bottom : 0);
        // locked: the unlock button sits in the top right corner (portrait and landscape)
        if (btnUnlock != null) {
            FrameLayout.LayoutParams ul = (FrameLayout.LayoutParams) btnUnlock.getLayoutParams();
            int um = (int) ((land ? 20 : 8) * d) + s.right, ut = land ? cutTop + (int) (12 * d) : s.top + (int) (4 * d);
            if (ul.gravity != (Gravity.TOP | Gravity.END) || ul.topMargin != ut || ul.getMarginEnd() != um) {
                ul.gravity = Gravity.TOP | Gravity.END; ul.topMargin = ut; ul.setMarginEnd(um); ul.rightMargin = um;
                btnUnlock.setLayoutParams(ul);
            }
        }
        if (capOpen) { computeCapPos(); applyCap(capF); }   // the open capsule stays exactly on the 3 dots
    }

    private boolean isLand() { return getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE; }

    /** portrait: options in the bottom bar. landscape: options in the right column. (the activity is not re-created on rotation, so this swaps them) */
    private void applyOrientation() {
        if (side == null) return;
        final float d = getResources().getDisplayMetrics().density;
        boolean land = isLand();
        landscape = land;
        closeCapsuleNow();
        // top right: landscape = [rotate][3 dots] as one capsule (gap 2.5 dp, drawn by SplitPill, transparent buttons); portrait = same order, plain buttons with no background
        android.content.res.ColorStateList glass = getColorStateList(R.color.fm_btn_tonal_glass);
        capFill = glass.getDefaultColor();
        if (land) {
            android.content.res.ColorStateList clear = android.content.res.ColorStateList.valueOf(android.graphics.Color.TRANSPARENT);
            btnRotate.setBackgroundTintList(clear); btnVMore.setBackgroundTintList(clear);
            btnRotate.setRippleColor(clear); btnVMore.setRippleColor(clear);
            int onTonal = com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSecondaryContainer, 0xFFFFFFFF);
            android.content.res.ColorStateList tonalIcon = android.content.res.ColorStateList.valueOf(onTonal);
            btnRotate.setIconTint(tonalIcon); btnVMore.setIconTint(tonalIcon);
        } else {
            // portrait: capture / rotate / 3 dots in the header have NO background (plain icons, like the back arrow)
            android.content.res.ColorStateList none = android.content.res.ColorStateList.valueOf(android.graphics.Color.TRANSPARENT);
            android.content.res.ColorStateList plainIcon = android.content.res.ColorStateList.valueOf(
                    com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, 0xFFFFFFFF));
            btnRotate.setBackgroundTintList(none); btnVMore.setBackgroundTintList(none); btnShot.setBackgroundTintList(none);
            btnRotate.setIconTint(plainIcon); btnVMore.setIconTint(plainIcon); btnShot.setIconTint(plainIcon);
            if (rippleOrig != null) { btnRotate.setRippleColor(rippleOrig); btnVMore.setRippleColor(rippleOrig); btnShot.setRippleColor(rippleOrig); }
        }
        pill.configure(land, btnRotate, trGap, btnVMore, capFill,
                com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSecondaryContainer, 0xFFFFFFFF));
        if (!land && aspect == 1) aspect = 0;   // full screen belongs to landscape only
        opts.setVisibility(land ? View.GONE : View.VISIBLE);
        syncBars();
        applyBars();
        FrameLayout.LayoutParams sp = (FrameLayout.LayoutParams) shotPrev.getLayoutParams();
        sp.gravity = Gravity.BOTTOM | Gravity.START; sp.leftMargin = (int) (16 * d); sp.rightMargin = 0;
        sp.bottomMargin = (int) ((land ? 110 : 190) * d);   // above the control row (portrait: row + options bar)
        shotPrev.setLayoutParams(sp);
        FrameLayout.LayoutParams spd = (FrameLayout.LayoutParams) speedBar.getLayoutParams();
        spd.bottomMargin = (int) ((land ? 100 : 200) * d);
        speedBar.setLayoutParams(spd);
        // landscape: header is only back (glass) + capture on the right; no header background; extra buttons in the control row
        titleBox.setAlpha(land ? 0f : 1f);   // kept as space, so the capture button stays at the right
        top.setBackground(land ? null : getDrawable(R.drawable.bg_glass_top));
        btnBack.setBackgroundTintList(land ? getColorStateList(R.color.fm_btn_tonal_glass)
                : android.content.res.ColorStateList.valueOf(android.graphics.Color.TRANSPARENT));
        updateVideoIcons();
        updateBottom();
        root.post(this::moveSubs);
    }

    @Override public void onConfigurationChanged(@NonNull android.content.res.Configuration cfg) {
        super.onConfigurationChanged(cfg);   // (the manifest handles the rotation itself: the video keeps playing)
        applyOrientation();
        rebindSurface(0);
        repaintVideo();
        h.postDelayed(this::refitPlaying, 120);   // after the new layout: the picture is sized for the new screen
    }

    private void refitPlaying() {
        if (isFinishing() || isDestroyed() || playingVh == null) return;
        playingVh.resetZoom();
        fitVideo(playingVh);
    }

    /**
     * Auto-rotate ON  -> the viewer is held in the orientation it was opened in; the phone turning by hand does nothing.
     *                    Only the app's rotate button changes it.
     * Auto-rotate OFF -> UNSPECIFIED: the phone never turns by itself, and the system's own rotate button (corner) can turn it.
     */
    private void lockOrientationForViewer() {
        boolean autoOn = false;
        try { autoOn = android.provider.Settings.System.getInt(getContentResolver(),
                android.provider.Settings.System.ACCELEROMETER_ROTATION, 0) == 1; } catch (Exception ignored) { Utils.log(ignored); }
        setRequestedOrientation(autoOn
                ? (isLand() ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
                : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
    }

    /** rotate button: only the phone turns (the picture is fitted again after the turn, never turned itself) */
    private void rotateScreen() {
        // goes by what the screen really is now (it may already be sideways because the phone was turned by hand)
        landscape = !isLand();
        // fixed orientation: turns the phone even when the system auto-rotate lock is ON (SENSOR_* would stay locked then)
        setRequestedOrientation(landscape ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
    }

    /** full screen button (landscape): picture covers the whole screen edge to edge (cropped), press again = back to fit */
    private void toggleFill() {
        aspect = aspect == 1 ? 0 : 1;
        syncBars();   // full screen hides the navigation bar too
        if (playingVh != null) {
            playingVh.resetZoom();
            fitVideo(playingVh);
            playingVh.showHint(aspect == 1 ? "Full screen" : "Fit screen", Gravity.CENTER_HORIZONTAL);
        }
        updateVideoIcons();
    }

    /** icons of repeat / full screen show the state they are in */
    private void updateVideoIcons() {
        if (btnRepeat != null) {
            btnRepeat.setIconResource(loop ? R.drawable.ic_repeat_one : R.drawable.ic_repeat);
            btnRepeat.setContentDescription(loop ? "Repeat: on" : "Repeat: off");
        }
        if (btnFull != null) {
            btnFull.setIconResource(aspect == 1 ? R.drawable.ic_fullscreen_exit : R.drawable.ic_fullscreen);
            btnFull.setContentDescription(aspect == 1 ? "Exit full screen" : "Full screen");
        }
    }

    /** while a video plays the controls fade away by themselves after 3.5 s (a tap brings them back) */
    private void autoHide() {
        h.removeCallbacks(hideRun);
        if (speedOpen || capOpen) return;   // keep the controls while a row / the capsule is open
        if (uiShown && !locked && safePlaying() && isVideo(pager.getCurrentItem())) h.postDelayed(hideRun, 3500);
    }

    /** subtitles sit above the controls while the controls are shown */
    private void moveSubs() {
        if (playingVh == null) return;
        float up = uiShown && !inPip ? Math.max(0f, bottom.getHeight() - 24 * getResources().getDisplayMetrics().density) : 0f;
        playingVh.subs.animate().cancel();
        playingVh.subs.animate().translationY(-up).setDuration(180).start();
    }

    /** time + seek bar catch up after the controls were hidden (they are not redrawn while hidden) */
    private void syncProgress() {
        if (mp == null || !prepared) return;
        try { int pos = (int) mp.getCurrentPosition(); setSeek(pos); tCur.setText(hms(pos)); } catch (Exception ignored) { Utils.log(ignored); }
    }

    /** fades a bar in / out on the GPU (hardware layer), never GONE, so nothing is re-laid out while it moves */
    private void fade(final View v, final boolean show) {
        Object t = v.getTag();
        if (t instanceof Boolean && (Boolean) t == show) return;   // already going there
        if (t == null && show && v.getVisibility() == View.VISIBLE && v.getAlpha() == 1f) { v.setTag(true); return; }
        v.setTag(show);
        v.animate().cancel();
        if (show) {
            v.setVisibility(View.VISIBLE);
            v.animate().alpha(1f).setDuration(200).withLayer().start();
        } else {
            v.animate().alpha(0f).setDuration(160).withLayer()
                    .withEndAction(() -> { if (Boolean.FALSE.equals(v.getTag())) v.setVisibility(View.INVISIBLE); }).start();
        }
    }

    // ---------------- video ----------------
    private void syncPlayer() {
        int pos = pager.getCurrentItem();
        if (pos < 0 || pos >= files.size()) return;
        if (!isVideo(pos)) { stopVideo(); return; }
        VideoVH holder = holderAt(pos);
        if (mp != null && files.get(pos).equals(playingFile)) {
            playingPos = pos;   // the list moved under the player (delete / undo / reload): same video, new place
            if (holder == null || holder == playingVh) return;
            // the page of this video got ANOTHER view (the old one was recycled): the player still draws on the old surface = black picture -> start again on the new view
        } else if (holder == null) return;   // starts when the page is attached
        stopVideo();
        startVideo(holder, pos);
    }

    private VideoVH holderAt(int pos) {
        View c = pager.getChildAt(0);
        if (!(c instanceof RecyclerView)) return null;
        RecyclerView.ViewHolder x = ((RecyclerView) c).findViewHolderForAdapterPosition(pos);
        return x instanceof VideoVH ? (VideoVH) x : null;
    }

    private void startVideo(final VideoVH holder, int pos) {
        playingPos = pos; playingVh = holder; prepared = false; videoW = 0; videoH = 0;
        firstFrame = false; noAudio = false; noSubs = false;
        badVideo = false; seekBusy = false; pendingSeek = -1; swOnly = false;
        subsAuto = false; subsOff = false; decoderName = ""; dropped = 0; shotPause = false;
        final File f = files.get(pos);
        playingFile = f;
        holder.resetZoom();
        holder.thumb.setVisibility(View.VISIBLE);
        holder.subs.setText(""); holder.subs.setVisibility(View.GONE);
        holder.stats.setVisibility(showStats ? View.VISIBLE : View.GONE);
        setSeek(0); setSeekMax(1);
        tCur.setText(hms(0)); tTot.setText(hms(0));
        resumeFrom = Profile.videoResume(this) ? VideoKit.loadPos(this, f) : 0;   // Settings > Continue from last position
        // no waiting for the surface: ExoPlayer binds the SurfaceView itself, as soon as the view has its surface
        prepare(f, holder, resumeFrom);
    }

    /**
     * Standard Media3 ExoPlayer set-up for local 4K / 8K files:
     *  - hardware decoder first, and if it is missing / too small for the video (or dies) the phone's own SOFTWARE decoder takes over
     *    (setEnableDecoderFallback + the selector below), instead of a black picture
     *  - the track selector may exceed what the hardware reports (a software decoder can still show it)
     *  - byte-limited buffer (48 MB): a local 8K file has a very high bitrate, the default 50 s buffer would fill the heap
     *  - MediaCodec queueing: the player's default (asynchronous on Android 12+); late frames are dropped so audio never stalls
     */
    private androidx.media3.exoplayer.ExoPlayer buildPlayer() {
        androidx.media3.exoplayer.mediacodec.MediaCodecSelector sel = (mime, secure, tunnel) -> {
            java.util.List<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> all =
                    androidx.media3.exoplayer.mediacodec.MediaCodecUtil.getDecoderInfos(mime, secure, tunnel);   // hardware first, software after
            if (!swOnly) return all;
            java.util.List<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> soft = new ArrayList<>();
            for (androidx.media3.exoplayer.mediacodec.MediaCodecInfo ci : all) if (!ci.hardwareAccelerated) soft.add(ci);
            return soft.isEmpty() ? all : soft;
        };
        androidx.media3.exoplayer.DefaultRenderersFactory rf = new androidx.media3.exoplayer.DefaultRenderersFactory(this)
                .setExtensionRendererMode(androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
                .setEnableDecoderFallback(true)
                .setMediaCodecSelector(sel);
        androidx.media3.exoplayer.trackselection.DefaultTrackSelector ts = new androidx.media3.exoplayer.trackselection.DefaultTrackSelector(this);
        ts.setParameters(ts.buildUponParameters()
                .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_AUDIO, noAudio)   // retry after the sound itself failed (AC-3 / DTS / TrueHD without a decoder)
                .setExceedRendererCapabilitiesIfNecessary(true)
                .setExceedVideoConstraintsIfNecessary(true));
        androidx.media3.exoplayer.DefaultLoadControl lc = new androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(2500, 6000, 250, 500)
                .setTargetBufferBytes(48 * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build();
        androidx.media3.exoplayer.ExoPlayer p = new androidx.media3.exoplayer.ExoPlayer.Builder(this, rf)
                .setTrackSelector(ts)
                .setLoadControl(lc)
                .setHandleAudioBecomingNoisy(true)
                .build();
        p.setAudioAttributes(new androidx.media3.common.AudioAttributes.Builder()
                .setUsage(androidx.media3.common.C.USAGE_MEDIA)
                .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MOVIE).build(), true);
        return p;
    }

    private void prepare(final File f, final VideoVH holder, long startMs) {
        try {
            final androidx.media3.exoplayer.ExoPlayer p = buildPlayer();
            mp = p;
            prepared = false;
            firstFrame = false;
            holder.thumb.setVisibility(View.VISIBLE);   // a new player = the poster covers the surface until the new player has really drawn a frame
            // the video view is tiny until THIS video's size is known (onVideoSizeChanged -> fitVideo): the size of an earlier video would leave a see-through hole around the poster
            FrameLayout.LayoutParams slp = (FrameLayout.LayoutParams) holder.surface.getLayoutParams();
            if (slp.width != 1 || slp.height != 1) { slp.width = 1; slp.height = 1; holder.surface.setLayoutParams(slp); }
            p.setVideoSurfaceView(holder.surface);
            p.setRepeatMode(loop ? androidx.media3.common.Player.REPEAT_MODE_ONE : androidx.media3.common.Player.REPEAT_MODE_OFF);
            p.setPlaybackSpeed(speed);
            p.addAnalyticsListener(new androidx.media3.exoplayer.analytics.AnalyticsListener() {
                @Override public void onVideoDecoderInitialized(@NonNull androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime t, @NonNull String name, long at, long took) {
                    if (mp == p) decoderName = name;
                }
                @Override public void onDroppedVideoFrames(@NonNull androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime t, int n, long ms) {
                    if (mp == p) dropped += n;
                }
            });
            p.addListener(new androidx.media3.common.Player.Listener() {
                @Override public void onVideoSizeChanged(@NonNull androidx.media3.common.VideoSize vs) {
                    if (mp != p || vs.width <= 0 || vs.height <= 0) return;
                    videoW = Math.round(vs.width * (vs.pixelWidthHeightRatio > 0 ? vs.pixelWidthHeightRatio : 1f)); videoH = vs.height;
                    fitVideo(playingVh != null ? playingVh : holder);
                }
                @Override public void onRenderedFirstFrame() {
                    if (mp != p) return;
                    firstFrame = true;
                    // one frame later: the picture needs a moment to reach the screen layer, the poster must not leave before it (no black flash)
                    h.postDelayed(() -> { if (mp == p && playingVh != null && !badVideo) playingVh.thumb.setVisibility(View.GONE); }, 40);
                    moveSubs();
                }
                @Override public void onPlaybackStateChanged(int state) {
                    if (mp != p) return;
                    if (state == androidx.media3.common.Player.STATE_READY && !prepared) {
                        prepared = true;
                        long d = p.getDuration();
                        setSeekMax(d > 0 ? (int) d : 1);
                        tTot.setText(hms(d > 0 ? (int) d : 0));
                        p.setVolume(muted ? 0f : 1f);
                        h.removeCallbacks(tick); h.post(tick);
                        if (resumeFrom > 0) { toast("Continuing from " + time((int) resumeFrom)); resumeFrom = 0; }
                        // safety net for a phone that never reports the first frame. The poster is lifted ONLY when the picture really runs
                        // (a video track plays, the time moves). It was lifted blindly after 0.7 s before: when no frame was drawn that left a black picture (sound only)
                        h.postDelayed(new Runnable() {
                            int n;
                            @Override public void run() {
                                if (mp != p || playingVh == null || badVideo || firstFrame) return;
                                try {
                                    if (p.isPlaying() && p.getCurrentPosition() > 600 && videoTrackPlays(p)) { firstFrame = true; playingVh.thumb.setVisibility(View.GONE); return; }
                                } catch (Exception ignored) { Utils.log(ignored); }
                                if (++n < 6) h.postDelayed(this, 700);
                            }
                        }, 1500);
                        checkDecoder(f, holder, p);
                        autoHide();
                    } else if (state == androidx.media3.common.Player.STATE_ENDED) {
                        onVideoDone(holder);
                    }
                    updatePlayIcon(); updateKeepOn();
                }
                @Override public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
                    if (mp != p || shotPause) return;
                    // the system paused it (another app took the audio, headphones pulled out): the buttons follow
                    updatePlayIcon(); updateKeepOn();
                    if (playWhenReady) autoHide(); else { h.removeCallbacks(hideRun); if (!uiShown && !locked && !inPip) setUi(true); }
                }
                @Override public void onCues(@NonNull androidx.media3.common.text.CueGroup g) {
                    if (mp != p || playingVh == null) return;
                    final VideoVH sv = playingVh;
                    StringBuilder sb = new StringBuilder();
                    for (androidx.media3.common.text.Cue c : g.cues) {
                        if (c.text == null) continue;
                        if (sb.length() > 0) sb.append('\n');
                        sb.append(c.text);
                    }
                    String t = subsOff ? "" : sb.toString().trim();
                    sv.subs.setText(t);
                    sv.subs.setVisibility(t.isEmpty() ? View.GONE : View.VISIBLE);
                }
                @Override public void onTracksChanged(@NonNull androidx.media3.common.Tracks tracks) {
                    if (mp != p) return;
                    // BLACK PICTURE + SOUND: the file has a video track but this phone has NO decoder for it (HEVC 10-bit, AV1, VC-1, MPEG-2, Dolby Vision ...).
                    // The player does not fail then, it plays the sound only. Now it is said clearly and the poster stays.
                    String missing = null; boolean anyVideo = false, videoOk = false;
                    for (androidx.media3.common.Tracks.Group g : tracks.getGroups()) {
                        if (g.getType() != androidx.media3.common.C.TRACK_TYPE_VIDEO || g.length == 0) continue;
                        anyVideo = true;
                        for (int i = 0; i < g.length; i++) {
                            if (g.isTrackSupported(i, true)) videoOk = true;
                            else if (missing == null) missing = codecName(g.getTrackFormat(i).sampleMimeType);
                        }
                    }
                    if (anyVideo && !videoOk && !badVideo && playingVh == holder) {
                        cantShow(holder, "This phone has no decoder for the picture of this video (" + missing + "). Use \u22EE > Open with");
                        return;
                    }
                    if (subFile == null || subsAuto || subsOff) return;
                    // the subtitle file next to the video is switched on by itself (the person can change it in the CC menu)
                    for (androidx.media3.common.Tracks.Group g : tracks.getGroups()) {
                        if (g.getType() != androidx.media3.common.C.TRACK_TYPE_TEXT || !g.isSupported()) continue;
                        subsAuto = true;
                        if (!g.isSelected()) {
                            try {
                                p.setTrackSelectionParameters(p.getTrackSelectionParameters().buildUpon()
                                        .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, false)
                                        .setOverrideForType(new androidx.media3.common.TrackSelectionOverride(g.getMediaTrackGroup(), 0)).build());
                            } catch (Exception ignored) { Utils.log(ignored); }
                        }
                        break;
                    }
                }
                @Override public void onPlayerError(@NonNull androidx.media3.common.PlaybackException e) {
                    if (mp != p) return;
                    Utils.log(e);
                    int c = e.errorCode;
                    boolean decoder = c == androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                            || c == androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED
                            || c == androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FAILED
                            || c == androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES
                            || c == androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED;
                    if (playingVh == holder) {
                        // 1) the SOUND is the problem (AC-3 / DTS / TrueHD ... without a decoder, audio output refused): the same video again WITHOUT sound, from where it stopped
                        //    (before: the software-decoder retry below ran for nothing and the whole video was lost because of its sound)
                        if (!noAudio && isAudioError(e)) {
                            noAudio = true;
                            retryPlayer(f, holder, p, "This phone can't play the sound of this video. Playing without sound");
                            return;
                        }
                        // 2) the subtitle file next to the video can't be loaded / read: the video itself is fine, so it plays without the subtitles
                        if (!noSubs && subFile != null && e instanceof androidx.media3.exoplayer.ExoPlaybackException
                                && ((androidx.media3.exoplayer.ExoPlaybackException) e).type == androidx.media3.exoplayer.ExoPlaybackException.TYPE_SOURCE) {
                            noSubs = true;
                            retryPlayer(f, holder, p, "The subtitle file can't be loaded. Playing without subtitles");
                            return;
                        }
                        // 3) the hardware decoder cannot do this video: the same video again, with software decoders only, from where it stopped
                        if (decoder && !swOnly) {
                            swOnly = true;
                            retryPlayer(f, holder, p, "Using the software decoder for this video");
                            return;
                        }
                    }
                    String msg;
                    if (c == androidx.media3.common.PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND) msg = "This video was not found (moved, renamed or deleted)";
                    else if (c == androidx.media3.common.PlaybackException.ERROR_CODE_IO_NO_PERMISSION) msg = "No permission to read this video";
                    else if (c == androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
                            || c == androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED) msg = "The built-in player can't read this file (format not supported or file damaged). Use \u22EE > Open with";
                    else if (decoder) msg = "This phone can't decode this video. Use \u22EE > Open with";
                    else msg = "Can't play this video";
                    toast(msg);
                    badVideo = true; seekBusy = false; pendingSeek = -1;
                    prepared = false;
                    h.removeCallbacks(tick);
                    if (playingVh != null) playingVh.thumb.setVisibility(View.VISIBLE);
                    updatePlayIcon(); updateKeepOn();
                }
            });
            p.setMediaItem(buildItem(f), startMs);
            p.setPlayWhenReady(Profile.videoAutoplay(this));   // Settings > Auto-play videos
            p.setVolume(muted ? 0f : 1f);
            p.prepare();
        } catch (Exception e) {
            Utils.log(e);
            toast("Can't play this video");
            stopVideo();
        }
    }

    /** the video + (when there is one next to it) its subtitle file: movie.mp4 + movie.srt / .vtt / .ass */
    private androidx.media3.common.MediaItem buildItem(File f) {
        androidx.media3.common.MediaItem.Builder b = new androidx.media3.common.MediaItem.Builder().setUri(android.net.Uri.fromFile(f));
        subFile = noSubs ? null : VideoKit.findSubtitle(f);
        if (subFile != null) {
            androidx.media3.common.MediaItem.SubtitleConfiguration sc = new androidx.media3.common.MediaItem.SubtitleConfiguration.Builder(android.net.Uri.fromFile(subFile))
                    .setMimeType(VideoKit.subMime(subFile.getName()))
                    .setSelectionFlags(androidx.media3.common.C.SELECTION_FLAG_DEFAULT)
                    .build();
            b.setSubtitleConfigurations(Collections.singletonList(sc));
        }
        return b.build();
    }

    /** the player of this video is replaced by a new one (same video, other settings) and goes on from where it stopped */
    private void retryPlayer(File f, VideoVH holder, androidx.media3.exoplayer.ExoPlayer p, String msg) {
        final long at = Math.max(0, p.getCurrentPosition());
        h.removeCallbacks(tick);
        try { p.release(); } catch (Exception ignored) { Utils.log(ignored); }
        mp = null; prepared = false;
        if (msg != null) toast(msg);
        prepare(f, holder, at);
    }

    /** the error comes from the SOUND side of the file (audio decoder / audio output), not from the picture */
    private static boolean isAudioError(androidx.media3.common.PlaybackException e) {
        int c = e.errorCode;
        if (c == androidx.media3.common.PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED
                || c == androidx.media3.common.PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED) return true;
        if (e instanceof androidx.media3.exoplayer.ExoPlaybackException) {
            androidx.media3.exoplayer.ExoPlaybackException x = (androidx.media3.exoplayer.ExoPlaybackException) e;
            return x.type == androidx.media3.exoplayer.ExoPlaybackException.TYPE_RENDERER && x.rendererFormat != null
                    && androidx.media3.common.MimeTypes.isAudio(x.rendererFormat.sampleMimeType);
        }
        return false;
    }

    /** a video track is selected and this phone can (try to) decode it */
    private static boolean videoTrackPlays(androidx.media3.exoplayer.ExoPlayer p) {
        for (androidx.media3.common.Tracks.Group g : p.getCurrentTracks().getGroups()) {
            if (g.getType() != androidx.media3.common.C.TRACK_TYPE_VIDEO) continue;
            for (int i = 0; i < g.length; i++) if (g.isTrackSelected(i) && g.isTrackSupported(i, true)) return true;
        }
        return false;
    }

    private void cantShow(VideoVH holder) {
        cantShow(holder, "This phone can't show this video in the built-in player. Use \u22EE > Open with");
    }

    /** this phone cannot show this video (no decoder / not supported): keep the poster, stop the player, say it once - never a black picture with sound only */
    private void cantShow(VideoVH holder, String why) {
        if (badVideo) return;
        badVideo = true;
        toast(why);
        if (playingVh == holder) {
            holder.thumb.setVisibility(View.VISIBLE);
            stopVideo();
        }
    }

    /** background check of the decoder of a very big video (over 4096 px, e.g. 8K): is there any decoder for it on this phone, a hardware one? */
    private void checkDecoder(final File f, final VideoVH holder, final androidx.media3.exoplayer.ExoPlayer p) {
        Utils.IO.execute(() -> {
            int verdict = 0;   // 0 = fine / unknown, 1 = no decoder at all, 2 = software decoder only (may stutter)
            android.media.MediaExtractor mx = new android.media.MediaExtractor();
            try {
                mx.setDataSource(f.getPath());
                for (int i = 0; i < mx.getTrackCount(); i++) {
                    android.media.MediaFormat fm = mx.getTrackFormat(i);
                    String mime = fm.getString(android.media.MediaFormat.KEY_MIME);
                    if (mime == null || !mime.startsWith("video/")) continue;
                    if (!fm.containsKey(android.media.MediaFormat.KEY_WIDTH) || !fm.containsKey(android.media.MediaFormat.KEY_HEIGHT)) break;
                    int w = fm.getInteger(android.media.MediaFormat.KEY_WIDTH), hh = fm.getInteger(android.media.MediaFormat.KEY_HEIGHT);
                    boolean common = "video/avc".equals(mime) || "video/hevc".equals(mime) || "video/av01".equals(mime) || "video/x-vnd.on2.vp9".equals(mime);
                    if (!common || Math.max(w, hh) <= 4096) break;   // only the very big ones: for everything else the player decides by itself
                    android.media.MediaCodecList list = new android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS);
                    String name = list.findDecoderForFormat(android.media.MediaFormat.createVideoFormat(mime, w, hh));
                    if (name == null) verdict = 1;
                    else if (android.os.Build.VERSION.SDK_INT >= 29) {
                        for (android.media.MediaCodecInfo ci : list.getCodecInfos())
                            if (ci.getName().equals(name) && !ci.isHardwareAccelerated()) verdict = 2;
                    }
                    break;
                }
            } catch (Throwable t) { Utils.log(t); } finally { try { mx.release(); } catch (Throwable ignored) { Utils.log(ignored); } }
            final int v = verdict;
            if (v == 0) return;
            h.post(() -> {
                if (isDestroyed() || playingVh != holder || mp != p) return;
                if (v == 1) cantShow(holder);
                else toast(swOnly ? "Software decoding: a video this big may stutter" : "This video is very big for this phone, it may stutter");
            });
        });
    }

    /** sizes the video view inside the page: Fit / Fill (crop) / Stretch / 16:9 / 4:3 (see ASPECTS) */
    private void fitVideo(final VideoVH holder) {
        if (holder == null || videoW <= 0 || videoH <= 0) return;
        int pw = holder.root.getWidth(), ph = holder.root.getHeight();
        if (pw == 0 || ph == 0) { holder.root.post(() -> fitVideo(holder)); return; }
        float ar = aspect == 3 ? 16f / 9f : aspect == 4 ? 4f / 3f : (float) videoW / videoH;   // the picture shape that is shown
        int nw, nh;
        if (aspect == 2) { nw = pw; nh = ph; }
        else if (aspect == 1) {   // fill: the picture covers the whole page, the overflow is cut
            if ((float) pw / ph > ar) { nw = pw; nh = Math.round(pw / ar); } else { nh = ph; nw = Math.round(ph * ar); }
        } else {                  // fit: the whole picture is seen
            if ((float) pw / ph > ar) { nh = ph; nw = Math.round(ph * ar); } else { nw = pw; nh = Math.round(pw / ar); }
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) holder.surface.getLayoutParams();
        if (lp.width == nw && lp.height == nh) return;
        lp.width = nw; lp.height = nh; lp.gravity = Gravity.CENTER;
        holder.surface.setLayoutParams(lp);
    }

    private void stopVideo() {
        h.removeCallbacks(tick); h.removeCallbacks(hideRun);
        saveResume();
        if (mp != null) {
            try { mp.release(); } catch (Exception ignored) { Utils.log(ignored); }
            mp = null;
        }
        if (playingVh != null) {
            playingVh.resetZoom();
            playingVh.endBoostUi();
            playingVh.subs.setVisibility(View.GONE);
            playingVh.thumb.setVisibility(View.VISIBLE);
            playingVh = null;
        }
        prepared = false; playingPos = -1; playingFile = null; firstFrame = false; shotPause = false;
        updatePlayIcon(); updateKeepOn();
    }

    /** the position is remembered, so the video continues there the next time */
    private void saveResume() {
        if (mp == null || !prepared || playingFile == null) return;
        try { VideoKit.savePos(this, playingFile, mp.getCurrentPosition(), mp.getDuration()); } catch (Exception ignored) { Utils.log(ignored); }
    }

    private boolean safePlaying() {
        try { return mp != null && prepared && mp.getPlayWhenReady() && mp.getPlaybackState() != androidx.media3.common.Player.STATE_ENDED; } catch (Exception e) { return false; }
    }

    private void togglePlay() {
        if (mp == null) { syncPlayer(); return; }
        if (badVideo) {   // the video failed before: the play button tries it again from the start (before: it did nothing at all)
            VideoVH vh = playingVh; int at = pager.getCurrentItem();
            stopVideo();
            if (vh != null && isVideo(at)) startVideo(vh, at);
            return;
        }
        if (!prepared) { try { mp.setPlayWhenReady(true); } catch (Exception ignored) { Utils.log(ignored); } return; }
        try {
            if (safePlaying()) {
                mp.pause();
            } else {
                if (mp.getPlaybackState() == androidx.media3.common.Player.STATE_ENDED) { mp.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT); mp.seekTo(0); }
                mp.play();
            }
        } catch (Exception ignored) { Utils.log(ignored); }
        updatePlayIcon(); updateKeepOn();
        autoHide();
    }

    private void seekBy(int ms) {
        if (mp == null || !prepared) return;
        try {
            long dur = mp.getDuration();
            int to = (int) Math.max(0, Math.min(dur > 0 ? dur : Long.MAX_VALUE, mp.getCurrentPosition() + ms));
            mp.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT);
            mp.seekTo(to);
            setSeek(to); tCur.setText(hms(to));
            if (playingVh != null) playingVh.showHint((ms < 0 ? "-" : "+") + Math.abs(ms / 1000) + "s", ms < 0 ? Gravity.START : Gravity.END);
        } catch (Exception ignored) { Utils.log(ignored); }
    }

    // ---------------- player features (v327) ----------------

    /** previous / next VIDEO of the folder (pictures in between are skipped) */
    private void stepVideo(int dir) {
        int p = pager.getCurrentItem();
        for (int q = p + dir; q >= 0 && q < files.size(); q += dir) {
            if (isVideo(q)) { pager.setCurrentItem(q, Math.abs(q - p) == 1); return; }
        }
        toast(dir < 0 ? "No earlier video" : "No more videos");
    }

    // ---- speed
    private static String num(float v) {
        String t = String.format(Locale.US, "%.2f", v);
        if (t.indexOf('.') >= 0) {
            while (t.endsWith("0")) t = t.substring(0, t.length() - 1);
            if (t.endsWith(".")) t = t.substring(0, t.length() - 1);
        }
        return t;
    }
    private static String speedText(float s) { return num(s) + "x"; }

    private void speedSheet() {
        String[] n = new String[SPEEDS.length];
        int cur = 3;
        for (int i = 0; i < SPEEDS.length; i++) {
            n[i] = speedText(SPEEDS[i]) + (SPEEDS[i] == 1f ? "  (Normal)" : "");
            if (Math.abs(SPEEDS[i] - speed) < .01f) cur = i;
        }
        Sheets.single(this, "Playback speed", n, cur, i -> setSpeed(SPEEDS[i]));
    }

    private boolean capOpen;
    private android.animation.ValueAnimator capAnim;
    private int capGen, capTop, capRight, capW0, capWs, capH0, capHFull;
    private float capF, capCm0;     // capF: 0 = still the 3 dots' own half, 1 = fully open. capCm0: how round its left corners were at f = 0
    private final android.graphics.drawable.GradientDrawable capBg = new android.graphics.drawable.GradientDrawable();

    /**
     * landscape: the 3 dots' OWN background turns into a circle and grows downward; the options sit inside that same background
     * (no separate popup). The 3 dots become X. X = the background shrinks back into the 3 dots.
     */
    private void setCapsule(final boolean open) {
        if (side == null || pill == null || btnVMore == null || open == capOpen) return;
        final float d = getResources().getDisplayMetrics().density;
        final int gen = ++capGen;
        if (capAnim != null) capAnim.cancel();   // (its end listener sees the new generation and does nothing)
        capOpen = open;
        if (open) {
            capH0 = btnVMore.getHeight();
            capWs = Math.max(1, btnVMore.getWidth());          // a touch made it a little wider: the capsule starts with that width
            capCm0 = pill.rightRound();                        // ...and with the corners as round as the touch made them
            side.setPadding(0, capH0, 0, (int) (8 * d));       // the options start under the 3 dots
            side.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            capW0 = Math.max(pill.restWidth(btnVMore), side.getMeasuredWidth());
            capHFull = Math.max(capH0, side.getMeasuredHeight());
            capF = 0f;
            computeCapPos();
            capBg.setColor(capFill);
            pill.setPressEnabled(false);
            applyCap(0f);
            side.setVisibility(View.VISIBLE);
            pill.hideRight(true);                              // same frame: the capsule takes over the 3 dots' background
        } else {
            capCm0 = 0f;                                       // back to the small inner corner of the 3 dots
            capWs = Math.max(1, Math.min(capW0, btnVMore.getWidth()));
        }
        capAnim = android.animation.ValueAnimator.ofFloat(capF, open ? 1f : 0f);
        capAnim.setDuration(open ? 300 : 240);
        capAnim.setInterpolator(open ? new android.view.animation.PathInterpolator(.2f, 0f, 0f, 1f)
                : new android.view.animation.PathInterpolator(.3f, 0f, .8f, .15f));
        capAnim.addUpdateListener(va -> { if (gen == capGen) { capF = (Float) va.getAnimatedValue(); applyCap(capF); } });
        capAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator an) {
                if (gen != capGen) return;
                capAnim = null;
                if (!open) endCapsule();
            }
        });
        capAnim.start();
        morphVmore(open);
    }

    /** where the capsule hangs: same top and same right edge as the 3 dots (the last button of the top right pill) */
    private void computeCapPos() {
        int x = 0, y = 0;
        View v = pill;
        while (v != null && v != root) {
            x += v.getLeft(); y += v.getTop();
            if (!(v.getParent() instanceof View)) break;
            v = (View) v.getParent();
        }
        capTop = y + btnVMore.getTop();
        capRight = Math.max(0, root.getWidth() - (x + pill.getWidth()));
    }

    /** one frame of the opening / closing: f 0..1. The circle (and the width) is done in the first third, then it grows down; the options appear when it is big enough */
    private void applyCap(float f) {
        float k = Math.min(1f, f / .35f);
        int w = Math.round(capWs + (capW0 - capWs) * k);
        int hh = Math.round(capH0 + (capHFull - capH0) * f);
        float r = Math.min(w, hh) / 2f;
        float inner = pill.innerCorner();
        float cm = capCm0 + (1f - capCm0) * k;
        float l = Math.min(r, inner + (r - inner) * cm);
        capBg.setCornerRadii(new float[]{l, l, r, r, r, r, l, l});
        FrameLayout.LayoutParams fp = (FrameLayout.LayoutParams) side.getLayoutParams();
        if (fp.width != w || fp.height != hh || fp.topMargin != capTop || fp.rightMargin != capRight || fp.gravity != (Gravity.TOP | Gravity.END)) {
            fp.gravity = Gravity.TOP | Gravity.END;
            fp.width = w; fp.height = hh;
            fp.topMargin = capTop; fp.rightMargin = capRight; fp.leftMargin = 0; fp.bottomMargin = 0;
            side.setLayoutParams(fp);
        }
        kidsAlpha(Math.max(0f, Math.min(1f, (f - .45f) / .55f)));
    }

    private void kidsAlpha(float a) {
        if (side instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) side;
            for (int i = 0; i < g.getChildCount(); i++) g.getChildAt(i).setAlpha(a);
        }
    }

    /** the capsule is back in the 3 dots: it disappears and the pill draws the 3 dots' background again (same colour, same shape) */
    private void endCapsule() {
        side.setVisibility(View.INVISIBLE);
        kidsAlpha(1f);
        if (pill != null) { pill.hideRight(false); pill.setPressEnabled(true); }
    }

    /** the 3 dots shrink, swap to X (or back to dots) and grow again */
    private void morphVmore(final boolean x) {
        btnVMore.animate().cancel();
        btnVMore.animate().scaleX(.55f).scaleY(.55f).setDuration(110).withEndAction(() -> {
            btnVMore.setIconResource(x ? R.drawable.ic_close : R.drawable.ic_more);
            btnVMore.setContentDescription(x ? "Close" : "More");
            btnVMore.animate().scaleX(1f).scaleY(1f).setDuration(170).start();
        }).start();
    }

    /** closes the capsule at once (controls hidden, portrait, rotation) */
    private void closeCapsuleNow() {
        boolean was = capOpen;
        capGen++;
        if (capAnim != null) { capAnim.cancel(); capAnim = null; }
        capOpen = false; capF = 0f;
        if (side != null) endCapsule();
        if (was && btnVMore != null) { btnVMore.animate().cancel(); btnVMore.setScaleX(1f); btnVMore.setScaleY(1f); btnVMore.setIconResource(R.drawable.ic_more); btnVMore.setContentDescription("More"); }
    }

    /** speed button: opens / closes the one compact row (0.5x .. 4x) above the controls */
    private void toggleSpeedBar() {
        speedOpen = !speedOpen;
        if (speedOpen) {
            speedSeek.setProgress(Math.max(0, Math.min(14, Math.round((speed - .5f) / .25f))));
            speedV.setText(speedText(speed));
        }
        updateBottom();
        autoHide();
    }

    private void setSpeed(float s) {
        speed = s;
        if (mp != null) { try { mp.setPlaybackSpeed(s); } catch (Exception ignored) { Utils.log(ignored); } }
    }


    // ---- hold = 2x, side swipes = brightness / volume
    private void startBoost(VideoVH vh) {
        if (mp == null || !prepared) return;
        try { mp.setPlaybackSpeed(2f); } catch (Exception ignored) { Utils.log(ignored); }
        vh.boostShow();
    }

    private void endBoost(VideoVH vh) {
        if (mp != null) { try { mp.setPlaybackSpeed(speed); } catch (Exception ignored) { Utils.log(ignored); } }
        vh.endBoostUi();
    }

    private float curBrightness() {
        float b = getWindow().getAttributes().screenBrightness;
        if (b >= 0f) return b;
        try { return android.provider.Settings.System.getInt(getContentResolver(), android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f; } catch (Exception e) { return .5f; }
    }

    private void beginAdjust() {
        briAcc = curBrightness();
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            volAcc = am == null ? 0f : am.getStreamVolume(AudioManager.STREAM_MUSIC);
        } catch (Exception e) { volAcc = 0f; }
    }

    /** zone 1 = brightness (left), 2 = volume (right); delta = part of the full range (swipe up = positive) */
    private void adjust(VideoVH vh, int zone, float delta) {
        if (zone == 1) {
            briAcc = Math.max(.02f, Math.min(1f, briAcc + delta));
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.screenBrightness = briAcc;
            getWindow().setAttributes(lp);
            int pct = Math.round(briAcc * 100f);
            vh.hud(R.drawable.ic_brightness, pct, pct + "%", false);
        } else {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            int max = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
            volAcc = Math.max(0f, Math.min(max, volAcc + delta * max));
            try { am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(volAcc), 0); } catch (Exception ignored) { Utils.log(ignored); }
            int pct = Math.round(volAcc * 100f / max);
            vh.hud(pct == 0 ? R.drawable.ic_volume_off : R.drawable.ic_volume_on, pct, pct + "%", false);
        }
    }

    // ---- touch lock
    private void setLocked(boolean on) {
        locked = on;
        pager.setUserInputEnabled(!on);
        rebindSurface(0);   // the picture is re-attached after the controls change (no black picture)
        h.removeCallbacks(hideRun);
        if (on) {
            setUi(false);
            showUnlock();
            toast("Controls locked");
        } else {
            h.removeCallbacks(hideUnlock);
            btnUnlock.animate().cancel();
            btnUnlock.setAlpha(0f); btnUnlock.setVisibility(View.GONE);
            setUi(true);
        }
    }

    private void showUnlock() {
        btnUnlock.setVisibility(View.VISIBLE);
        btnUnlock.animate().cancel();
        btnUnlock.animate().alpha(1f).setDuration(150).start();
        h.removeCallbacks(hideUnlock);
        h.postDelayed(hideUnlock, 3000);
    }

    // ---- screenshot of the frame on screen
    private void flashNow() {
        flash.animate().cancel();
        flash.setAlpha(.7f);
        flash.animate().alpha(0f).setDuration(260).start();
    }

    /** The exact frame at this moment, at the video's own resolution. The video is held for a moment (so the picture does not move and the
     *  phone's decoder is free for the grab), then it goes on by itself. Big 8K frames are taken at 4096 px (a full 8K bitmap is 130 MB). */
    private void takeShot() {
        if (mp == null || !prepared || playingVh == null || badVideo || playingFile == null) { toast("Play the video first"); return; }
        if (shotPause) return;   // one at a time
        final VideoVH vh = playingVh;
        final File f = playingFile;
        final androidx.media3.exoplayer.ExoPlayer p = mp;
        final long pos = Math.max(0, p.getCurrentPosition());
        final int vw = videoW, vhh = videoH;
        final boolean resume = safePlaying();
        shotPause = true;
        if (resume) { try { p.pause(); } catch (Exception ignored) { Utils.log(ignored); } }
        flashNow();
        ex.execute(() -> {
            final Bitmap frame = grabFrame(f, pos, vw, vhh);
            h.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (frame != null) saveShot(f, pos, frame, resume, p);
                else screenShot(vh, f, pos, resume, p);
            });
        });
    }

    private Bitmap grabFrame(File f, long posMs, int vw, int vh) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(f.getPath());
            int mx = Math.max(vw, vh);
            long us = posMs * 1000L;
            if (mx > 4096) {
                if (android.os.Build.VERSION.SDK_INT < 27) return null;   // cannot be made smaller by the decoder here: the screen copy is used
                float k = 4096f / mx;
                return r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST, Math.max(1, Math.round(vw * k)), Math.max(1, Math.round(vh * k)));
            }
            return r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST);
        } catch (Throwable t) {
            Utils.log(t);
            return null;
        } finally { try { r.release(); } catch (Throwable ignored) { Utils.log(ignored); } }
    }

    /** fallback: a copy of what the video view shows right now (screen size) */
    private void screenShot(VideoVH vh, final File f, final long pos, final boolean resume, final androidx.media3.exoplayer.ExoPlayer p) {
        final SurfaceView sv = vh.surface;
        if (sv.getWidth() <= 0 || sv.getHeight() <= 0 || !sv.getHolder().getSurface().isValid()) { shotDone(null, null, resume, p); return; }
        try {
            final Bitmap bm = Bitmap.createBitmap(sv.getWidth(), sv.getHeight(), Bitmap.Config.ARGB_8888);
            android.view.PixelCopy.request(sv, bm, res -> {
                if (res == android.view.PixelCopy.SUCCESS) saveShot(f, pos, bm, resume, p);
                else shotDone(null, null, resume, p);
            }, h);
        } catch (Throwable t) {
            Utils.log(t);
            shotDone(null, null, resume, p);
        }
    }

    private void saveShot(final File f, final long pos, final Bitmap bm, final boolean resume, final androidx.media3.exoplayer.ExoPlayer p) {
        ex.execute(() -> {
            final android.net.Uri u = VideoKit.saveShot(getApplicationContext(), bm, VideoKit.shotName(f, pos));
            Bitmap th = null;
            if (u != null) {
                try {
                    float k = 240f / Math.max(1, Math.max(bm.getWidth(), bm.getHeight()));
                    th = Bitmap.createScaledBitmap(bm, Math.max(1, Math.round(bm.getWidth() * k)), Math.max(1, Math.round(bm.getHeight() * k)), true);
                } catch (Throwable t) { Utils.log(t); }
            }
            try { bm.recycle(); } catch (Throwable ignored) { Utils.log(ignored); }
            final Bitmap fth = th;
            h.post(() -> shotDone(u, fth, resume, p));
        });
    }

    private void shotDone(android.net.Uri u, Bitmap thumb, boolean resume, androidx.media3.exoplayer.ExoPlayer p) {
        shotPause = false;
        if (resume && p != null && mp == p) {
            try { p.play(); } catch (Exception ignored) { Utils.log(ignored); }
            updatePlayIcon(); updateKeepOn(); autoHide();
        }
        if (isFinishing() || isDestroyed()) return;
        if (u == null) { toast("Couldn't save the screenshot"); return; }
        lastShot = u;
        toast("Screenshot saved \u2022 Pictures/" + VideoKit.SHOT_DIR);
        if (thumb != null) {
            shotPrev.setImageBitmap(thumb);
            shotPrev.setVisibility(View.VISIBLE);
            shotPrev.animate().cancel();
            shotPrev.animate().alpha(1f).setDuration(180).start();
            h.removeCallbacks(hideShot);
            h.postDelayed(hideShot, 3500);
        }
        Utils.touch();
    }

    private void openLastShot() {
        if (lastShot == null) return;
        h.removeCallbacks(hideShot); h.post(hideShot);
        try {
            startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(lastShot, "image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (Exception e) { toast("No app found to open the picture"); }
    }

    // ---- audio track + subtitles
    private static final class Opt { androidx.media3.common.Tracks.Group g; int idx; String name; boolean on; }

    private List<Opt> trackOpts(int type) {
        List<Opt> out = new ArrayList<>();
        if (mp == null) return out;
        int n = 0;
        for (androidx.media3.common.Tracks.Group g : mp.getCurrentTracks().getGroups()) {
            if (g.getType() != type) continue;
            for (int i = 0; i < g.length; i++) {
                if (!g.isTrackSupported(i)) continue;
                n++;
                Opt o = new Opt();
                o.g = g; o.idx = i; o.on = g.isTrackSelected(i);
                o.name = trackName(g.getTrackFormat(i), n, type);
                out.add(o);
            }
        }
        return out;
    }

    private static String trackName(androidx.media3.common.Format f, int n, int type) {
        String s;
        if (f.label != null && !f.label.isEmpty()) s = f.label;
        else if (f.language != null && !f.language.isEmpty() && !"und".equals(f.language)) {
            s = new Locale(f.language).getDisplayLanguage();
            if (s == null || s.isEmpty()) s = f.language;
            else s = s.substring(0, 1).toUpperCase(Locale.getDefault()) + s.substring(1);
        } else s = (type == androidx.media3.common.C.TRACK_TYPE_AUDIO ? "Audio " : "Subtitle ") + n;
        if (type == androidx.media3.common.C.TRACK_TYPE_AUDIO && f.channelCount > 0)
            s += " \u00B7 " + (f.channelCount == 1 ? "Mono" : f.channelCount == 2 ? "Stereo" : f.channelCount == 6 ? "5.1" : f.channelCount == 8 ? "7.1" : f.channelCount + " ch");
        return s;
    }

    private void tracksMenu() {
        if (mp == null || !prepared) { toast("Play the video first"); return; }
        final List<Opt> au = trackOpts(androidx.media3.common.C.TRACK_TYPE_AUDIO), tx = trackOpts(androidx.media3.common.C.TRACK_TYPE_TEXT);
        String ca = au.isEmpty() ? "-" : au.get(0).name, ct = "Off";
        for (Opt o : au) if (o.on) ca = o.name;
        for (Opt o : tx) if (o.on) ct = o.name;
        if (tx.isEmpty()) ct = "none found";
        String[] names = {"Audio: " + ca, "Subtitles: " + ct};
        int[] icons = {R.drawable.ic_audio, R.drawable.ic_cc};
        int[] ids = {1, 2};
        Sheets.actions(this, "Audio & subtitles", names, icons, ids, which -> {
            if (which == 1) pickTrack(au, "Audio track", androidx.media3.common.C.TRACK_TYPE_AUDIO);
            else pickSubs(tx);
        });
    }

    private void pickTrack(final List<Opt> list, String title, final int type) {
        if (list.isEmpty()) { toast("This video has no selectable audio track"); return; }
        String[] n = new String[list.size()];
        int cur = 0;
        for (int i = 0; i < n.length; i++) { n[i] = list.get(i).name; if (list.get(i).on) cur = i; }
        Sheets.single(this, title, n, cur, i -> selectTrack(list.get(i), type));
    }

    private void pickSubs(final List<Opt> list) {
        if (list.isEmpty()) { toast("No subtitles found. Put a .srt file with the same name next to the video."); return; }
        String[] n = new String[list.size() + 1];
        n[0] = "Off";
        int cur = 0;
        for (int i = 0; i < list.size(); i++) { n[i + 1] = list.get(i).name; if (list.get(i).on) cur = i + 1; }
        Sheets.single(this, "Subtitles", n, cur, i -> {
            if (i == 0) {
                subsOff = true;
                try {
                    mp.setTrackSelectionParameters(mp.getTrackSelectionParameters().buildUpon().setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, true).build());
                } catch (Exception ignored) { Utils.log(ignored); }
                if (playingVh != null) { playingVh.subs.setText(""); playingVh.subs.setVisibility(View.GONE); }
            } else selectTrack(list.get(i - 1), androidx.media3.common.C.TRACK_TYPE_TEXT);
        });
    }

    private void selectTrack(Opt o, int type) {
        if (mp == null) return;
        try {
            mp.setTrackSelectionParameters(mp.getTrackSelectionParameters().buildUpon()
                    .setTrackTypeDisabled(type, false)
                    .setOverrideForType(new androidx.media3.common.TrackSelectionOverride(o.g.getMediaTrackGroup(), o.idx)).build());
            if (type == androidx.media3.common.C.TRACK_TYPE_TEXT) { subsOff = false; subsAuto = true; }
        } catch (Exception ignored) { Utils.log(ignored); }
    }

    // ---- picture-in-picture
    private void enterPip() {
        if (!getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) { toast("Picture-in-picture is not available on this phone"); return; }
        if (mp == null || !prepared) { toast("Play the video first"); return; }
        try {
            android.app.PictureInPictureParams.Builder b = new android.app.PictureInPictureParams.Builder();
            if (videoW > 0 && videoH > 0) {
                float r = Math.max(.45f, Math.min(2.35f, (float) videoW / videoH));   // the system only accepts shapes between about 1:2.39 and 2.39:1
                b.setAspectRatio(new android.util.Rational(Math.round(r * 1000f), 1000));
            }
            pipAsked = true;
            enterPictureInPictureMode(b.build());
        } catch (Throwable t) {
            pipAsked = false;
            Utils.log(t);
            toast("Can't open picture-in-picture");
        }
    }

    @Override public void onPictureInPictureModeChanged(boolean isInPip, android.content.res.Configuration cfg) {
        super.onPictureInPictureModeChanged(isInPip, cfg);
        inPip = isInPip;
        pipAsked = false;
        if (isInPip) {
            fade(top, false); fade(bottom, false);
            pager.setUserInputEnabled(false);
            moveSubs();
        } else {
            pager.setUserInputEnabled(!locked);
            if (!locked) setUi(true);
        }
    }

    // ---- playback info
    private static String codecName(String mime) {
        if (mime == null) return "?";
        switch (mime) {
            case "video/avc": return "H.264";
            case "video/hevc": return "HEVC";
            case "video/av01": return "AV1";
            case "video/x-vnd.on2.vp9": return "VP9";
            case "video/x-vnd.on2.vp8": return "VP8";
            case "video/mp4v-es": return "MPEG-4";
            default: return mime.startsWith("video/") ? mime.substring(6) : mime;
        }
    }

    private String statsText() {
        StringBuilder sb = new StringBuilder();
        androidx.media3.common.Format vf = null;
        try { if (mp != null) vf = mp.getVideoFormat(); } catch (Exception ignored) { Utils.log(ignored); }
        if (vf != null) {
            sb.append(vf.width).append('\u00D7').append(vf.height).append("  ").append(codecName(vf.sampleMimeType));
            if (vf.frameRate > 0) sb.append("  ").append(num(vf.frameRate)).append(" fps");
            if (vf.bitrate > 0) sb.append("  ").append(num(vf.bitrate / 1000000f)).append(" Mbps");
        }
        String dn = decoderName == null ? "" : decoderName;
        String low = dn.toLowerCase(Locale.ROOT);
        boolean soft = low.startsWith("c2.android.") || low.startsWith("omx.google.") || low.startsWith("c2.google.");
        sb.append("\n").append(dn.isEmpty() ? "decoder: -" : dn).append(dn.isEmpty() ? "" : soft ? "  (software)" : "  (hardware)");
        sb.append("\ndropped frames: ").append(dropped).append("   speed ").append(speedText(speed));
        return sb.toString();
    }

    private void onVideoDone(VideoVH holder) {
        updatePlayIcon(); updateKeepOn();
    }

    /** paused = play icon, round button. playing = pause icon, the button is in the square shape (Material toggle: checked = playing) */
    private void updatePlayIcon() {
        boolean playing = safePlaying();
        btnPlay.setIconResource(playing ? R.drawable.ic_pause : R.drawable.ic_play_big);
        if (btnPlay.isChecked() != playing) btnPlay.setChecked(playing);
    }

    private void updateKeepOn() {
        if (safePlaying()) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    /** played / total time above the seek bar: always hours:minutes:seconds */
    private static String hms(int ms) {
        int s = Math.max(0, ms) / 1000;
        if (s >= 3600) return String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);   // hours only when there are any
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    /** the slider follows the playing position (never outside its range: Slider throws when the value is outside valueFrom..valueTo) */
    private void setSeek(int ms) {
        try { seek.setValue(Math.max(seek.getValueFrom(), Math.min((float) ms, seek.getValueTo()))); } catch (Exception ignored) { Utils.log(ignored); }
    }

    private void setSeekMax(int ms) {
        try {
            float to = Math.max(1f, ms);
            if (seek.getValue() > to) seek.setValue(seek.getValueFrom());
            seek.setValueTo(to);
        } catch (Exception ignored) { Utils.log(ignored); }
    }

    /** top-right 3 dots of the video (portrait): lock, speed (compact speed line), repeat */
    private void videoMenu(View anchor) {
        String[] n = {"Lock controls", "Playback speed (" + speedText(speed) + ")", loop ? "Repeat: on" : "Repeat: off"};
        int[] icons = {R.drawable.ic_lock, R.drawable.ic_speed, loop ? R.drawable.ic_repeat_one : R.drawable.ic_repeat}, ids = {1, 2, 3};
        Sheets.dropdown(this, anchor, n, icons, ids, which -> {
            if (which == 1) setLocked(true);
            else if (which == 2) toggleSpeedBar();   // the same compact speed line as landscape
            else toggleLoop();
        });
    }

    private void toggleLoop() {
        loop = !loop;
        updateVideoIcons();
        if (mp != null) { try { mp.setRepeatMode(loop ? androidx.media3.common.Player.REPEAT_MODE_ONE : androidx.media3.common.Player.REPEAT_MODE_OFF); } catch (Exception ignored) { Utils.log(ignored); } }
        if (playingVh != null) playingVh.showHint(loop ? "Repeat: on" : "Repeat: off", Gravity.CENTER_HORIZONTAL);
    }

    private static String time(int ms) {
        int s = Math.max(0, ms) / 1000, m = s / 60, hr = m / 60;
        return hr > 0 ? String.format(Locale.US, "%d:%02d:%02d", hr, m % 60, s % 60) : String.format(Locale.US, "%d:%02d", m, s % 60);
    }

    // ---------------- menu: details / open with / bin ----------------
    private static final int M_QC = 1, M_INFO = 3, M_OPEN = 4, M_WALL = 5, M_RENAME = 6, M_PIP = 7, M_STATS = 8;

    private void showMore(View anchor) {
        final File f = cur();
        if (f == null) return;
        List<String> n = new ArrayList<>(); List<Integer> ic = new ArrayList<>(), id = new ArrayList<>();
        if (!Utils.isVideo(f.getName())) { n.add("Set as wallpaper"); ic.add(R.drawable.ic_image); id.add(M_WALL); }
        if (Utils.isVideo(f.getName())) {
            n.add("Picture-in-picture"); ic.add(R.drawable.ic_pip); id.add(M_PIP);
            n.add(showStats ? "Hide playback info" : "Playback info"); ic.add(R.drawable.ic_info); id.add(M_STATS);
        }
        n.add("Rename"); ic.add(R.drawable.ic_edit); id.add(M_RENAME);
        if (Utils.qcInstalled(this)) { n.add("Send via QuickChat"); ic.add(R.drawable.ic_quickchat); id.add(M_QC); }
        n.add("Details"); ic.add(R.drawable.ic_info); id.add(M_INFO);
        n.add("Open with…"); ic.add(R.drawable.ic_open); id.add(M_OPEN);
        int[] icons = new int[n.size()], ids = new int[n.size()];
        for (int i = 0; i < n.size(); i++) { icons[i] = ic.get(i); ids[i] = id.get(i); }
        Sheets.popup(this, anchor, n.toArray(new String[0]), icons, ids, which -> {
            switch (which) {
                case M_WALL: setAsWallpaper(); break;
                case M_RENAME: rename(); break;
                case M_PIP: enterPip(); break;
                case M_STATS:
                    showStats = !showStats;
                    if (playingVh != null) { playingVh.stats.setVisibility(showStats ? View.VISIBLE : View.GONE); if (showStats) playingVh.stats.setText(statsText()); }
                    break;
                case M_QC: if (cur() != null) Utils.sendFiles(this, Collections.singletonList(cur()), Utils.QC_PKG); break;
                case M_INFO: details(); break;
                case M_OPEN: if (cur() != null) Utils.openExternal(this, cur()); break;
            }
        });
    }

    /** known video editor apps (their package names): shown in the Edit list even when they only offer "open with" / "share" and no "edit" */
    private static final String[] VIDEO_EDITORS = {
            "com.camerasideas.instashot", "com.camerasideas.trimmer", "com.lemon.lvoverseas", "com.lemon.lv", "com.nexstreaming.app.kinemasterfree",
            "com.nexstreaming.app.kinemaster", "com.vn.video.editor", "com.xvideostudio.videoeditor", "com.mobile.videoeditor", "com.cyberlink.powerdirector.DRA140225_01",
            "com.wondershare.filmorago", "com.wondershare.filmora", "com.lightricks.videoleap", "com.adobe.premiererush.videoeditor", "com.gopro.smarty",
            "com.google.android.apps.photos", "com.google.android.apps.youtube.creator", "com.vivavideo.mobile", "com.quvideo.xiaoying", "com.videoeditorpro.android",
            "com.picsart.studio", "com.canva.editor", "com.splice.video.editor", "com.magisto", "com.samsung.app.newtrim", "com.sec.android.mimage.avme",
            "com.miui.videoeditor", "com.miui.gallery", "com.android.gallery3d", "com.oplus.gallery", "com.coloros.gallery3d", "com.vivo.gallery",
            "com.mxtech.videoplayer.ad", "com.zhiliaoapp.musically.go", "com.zhiliaoapp.musically", "com.mi.android.globalFileexplorer.videoeditor",
            "com.videoshow.video", "com.energysh.videoeditor", "com.alightcreative.motion", "com.movavi.mobile.movaviclips", "com.vimeo.android.videoapp",
            "com.facebook.katana", "com.instagram.android", "com.snapchat.android", "in.mohalla.video", "com.mojo.videoeditor"};

    /** Edit: the normal Android "Edit with" chooser (ACTION_EDIT). For a video, video editors that only offer "open" / "share" are added to the same list. */
    private void editWith() {
        File f = cur();
        if (f == null) return;
        try {
            android.net.Uri u = androidx.core.content.FileProvider.getUriForFile(this, getPackageName() + ".provider", f);
            String mime = Utils.mime(f.getName());
            final int rf = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
            android.content.ClipData clip = android.content.ClipData.newRawUri(f.getName(), u);
            Intent edit = new Intent(Intent.ACTION_EDIT).setDataAndType(u, mime).addFlags(rf);
            edit.setClipData(clip);
            android.content.pm.PackageManager pm = getPackageManager();
            boolean hasEdit = !pm.queryIntentActivities(edit, 0).isEmpty();
            Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(u, mime).addFlags(rf);
            view.setClipData(clip);   // (setClipData returns void: it can't be chained into an Intent expression)
            Intent main = hasEdit ? edit : view;   // no app says "edit": the normal "Open with" list
            Intent chooser = Intent.createChooser(main, "Edit with");
            if (Utils.isVideo(f.getName())) {
                // video editors that do not register for EDIT: added to the same list through their share entry
                java.util.Set<String> known = new java.util.HashSet<>(java.util.Arrays.asList(VIDEO_EDITORS));
                java.util.Set<String> inMain = new java.util.HashSet<>();
                for (android.content.pm.ResolveInfo ri : pm.queryIntentActivities(main, 0)) if (ri.activityInfo != null) inMain.add(ri.activityInfo.packageName);
                Intent send = new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, u).addFlags(rf);
                send.setClipData(clip);
                java.util.LinkedHashMap<String, Intent> extra = new java.util.LinkedHashMap<>();
                for (android.content.pm.ResolveInfo ri : pm.queryIntentActivities(send, 0)) {
                    if (ri.activityInfo == null) continue;
                    String pkg = ri.activityInfo.packageName;
                    if (pkg.equals(getPackageName()) || inMain.contains(pkg) || !isEditorApp(pm, ri, known)) continue;
                    addTarget(extra, ri, send);
                }
                if (!extra.isEmpty()) chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, extra.values().toArray(new Intent[0]));
            }
            startActivity(chooser);
        } catch (android.content.ActivityNotFoundException e) { toast("No editor app found");
        } catch (Exception e) { Utils.log(e); toast("Can't open editor"); }
    }

    private void addTarget(java.util.Map<String, Intent> out, android.content.pm.ResolveInfo ri, Intent base) {
        if (ri.activityInfo == null || !ri.activityInfo.exported || out.containsKey(ri.activityInfo.packageName)) return;
        out.put(ri.activityInfo.packageName, new Intent(base).setComponent(new android.content.ComponentName(ri.activityInfo.packageName, ri.activityInfo.name)));
    }

    private boolean isEditorApp(android.content.pm.PackageManager pm, android.content.pm.ResolveInfo ri, java.util.Set<String> known) {
        if (ri.activityInfo == null) return false;
        String pkg = ri.activityInfo.packageName;
        if (known.contains(pkg)) return true;
        String label = String.valueOf(ri.loadLabel(pm)).toLowerCase(java.util.Locale.ROOT);
        return label.contains("editor") || label.contains("video cut") || label.contains("movie") || label.contains("video studio");
    }

    /** asks Home screen / Lock screen / Both and sets the picture itself (no "open with" app list) */
    private void setAsWallpaper() {
        final File f = cur();
        if (f == null) return;
        final String[] opts = {"Set as home screen", "Set as lock screen", "Set as both"};
        new MaterialAlertDialogBuilder(this)
                .setTitle("Set as wallpaper")
                .setItems(opts, (dlg, which) -> {
                    final int flags = which == 0 ? android.app.WallpaperManager.FLAG_SYSTEM
                            : which == 1 ? android.app.WallpaperManager.FLAG_LOCK
                            : android.app.WallpaperManager.FLAG_SYSTEM | android.app.WallpaperManager.FLAG_LOCK;
                    toast("Setting wallpaper\u2026");
                    ex.execute(() -> {
                        boolean ok = false;
                        android.graphics.Bitmap bm = null;
                        try {
                            android.app.WallpaperManager wm = android.app.WallpaperManager.getInstance(getApplicationContext());
                            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
                            int tw = dm.widthPixels, th = dm.heightPixels;   // only a size limit: the picture itself is not cropped or enlarged
                            // a small, screen-sized picture (not the full camera photo): the phone stays smooth
                            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                            o.inJustDecodeBounds = true;
                            android.graphics.BitmapFactory.decodeFile(f.getPath(), o);
                            int sample = 1;
                            while (o.outWidth / (sample * 2) >= tw && o.outHeight / (sample * 2) >= th) sample *= 2;
                            o = new android.graphics.BitmapFactory.Options();
                            o.inSampleSize = sample;
                            android.graphics.Bitmap src = android.graphics.BitmapFactory.decodeFile(f.getPath(), o);
                            if (src != null) {
                                int rot = 0;
                                try {
                                    int ori = new android.media.ExifInterface(f.getPath()).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1);
                                    rot = ori == 6 ? 90 : ori == 3 ? 180 : ori == 8 ? 270 : 0;
                                } catch (Exception ignored) { }
                                if (rot != 0) {
                                    android.graphics.Matrix m = new android.graphics.Matrix(); m.postRotate(rot);
                                    android.graphics.Bitmap r = android.graphics.Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
                                    if (r != src) { src.recycle(); src = r; }
                                }
                                // whole picture, only made smaller when it is bigger than the screen (no crop, no zoom)
                                float k = Math.min(1f, Math.min(tw / (float) src.getWidth(), th / (float) src.getHeight()));
                                bm = k < 1f ? android.graphics.Bitmap.createScaledBitmap(src, Math.max(1, Math.round(src.getWidth() * k)), Math.max(1, Math.round(src.getHeight() * k)), true) : src;
                                wm.setBitmap(bm, null, false, flags);
                                ok = true;
                            }
                        } catch (Throwable e) { Utils.log(e); }
                        final boolean done = ok;
                        h.post(() -> { if (!isDestroyed()) toast(done ? "Wallpaper set" : "Can't set wallpaper"); });
                    });
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void rename() {
        final File f = cur();
        if (f == null) return;
        View v = getLayoutInflater().inflate(R.layout.dialog_input, null);
        final com.google.android.material.textfield.TextInputLayout til = v.findViewById(R.id.til);
        final com.google.android.material.textfield.TextInputEditText et = v.findViewById(R.id.et);
        til.setHint("Name");
        final String ext = Utils.ext(f.getName());
        if (!ext.isEmpty()) til.setHelperText("Keep ." + ext + " at the end so the file still opens");
        final String init = f.getName();
        et.setText(init);
        int dot = init.lastIndexOf('.');
        et.setSelection(0, dot > 0 ? dot : init.length());
        final androidx.appcompat.app.AlertDialog d = new MaterialAlertDialogBuilder(this)
                .setTitle("Rename file").setView(v)
                .setPositiveButton("Rename", null).setNegativeButton("Cancel", null).create();
        d.setOnShowListener(x -> {
            final android.widget.Button ok = d.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE);
            final Runnable validate = () -> {
                String t = et.getText() == null ? "" : et.getText().toString().trim();
                String err = null;
                if (t.contains("/") || t.contains("\u0000")) err = "Name can't contain /";
                else if (t.equals(".") || t.equals("..")) err = "Invalid name";
                else if (!t.isEmpty() && !t.equalsIgnoreCase(init) && new File(f.getParentFile(), t).exists()) err = "\"" + t + "\" already exists here";
                til.setError(err);
                ok.setEnabled(!t.isEmpty() && err == null && !t.equals(init));
            };
            et.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence a, int b, int c, int e) { }
                @Override public void onTextChanged(CharSequence a, int b, int c, int e) { }
                @Override public void afterTextChanged(android.text.Editable e) { validate.run(); }
            });
            ok.setOnClickListener(y -> {
                if (!ok.isEnabled()) return;
                doRename(f, et.getText().toString().trim());
                d.dismiss();
            });
            et.setOnEditorActionListener((tv, a, e) -> { if (ok.isEnabled()) ok.performClick(); return true; });
            validate.run();
            Utils.showKeyboard(d, et);
        });
        d.show();
    }

    private void doRename(final File f, final String name) {
        stopVideo();
        ex.execute(() -> {
            final File t = new File(f.getParentFile(), name);
            if ((t.exists() && !name.equalsIgnoreCase(f.getName())) || !f.renameTo(t)) { h.post(() -> toast("Rename failed")); return; }
            Map<String, Integer> st = Utils.tags(this);
            Utils.retag(st, f.getAbsolutePath(), t.getAbsolutePath()); Utils.setTags(this, st);
            List<String> paths = new ArrayList<>(); Utils.collect(f, paths); Utils.collect(t, paths);
            MediaScannerConnection.scanFile(this, paths.toArray(new String[0]), null, null);
            Utils.touch();
            h.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                int i = files.indexOf(f);
                if (i >= 0) {
                    files.set(i, t);
                    adapter.notifyDataSetChanged();
                    pager.setCurrentItem(i, false);
                    pager.post(() -> onPage(pager.getCurrentItem()));
                }
                toast("Renamed");
            });
        });
    }

    private void details() {
        final File f = cur();
        if (f == null) return;
        final com.google.android.material.bottomsheet.BottomSheetDialog card = InfoPanel.show(this, f, null);   // the card (and its picture) opens at once
        if (!Utils.isVideo(f.getName())) return;   // pictures: the card reads their resolution itself
        ex.execute(() -> {   // the video's resolution / length are read behind the open card and added when ready
            final List<String> extra = new ArrayList<>();
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            try {
                r.setDataSource(f.getPath());
                String w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
                String hh = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
                String du = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                if (w != null && hh != null) extra.add("Resolution: " + w + " × " + hh);
                if (du != null) extra.add("Duration: " + time((int) Long.parseLong(du)));
            } catch (Exception ignored) {
            } finally { try { r.release(); } catch (Exception ignored) { Utils.log(ignored); } }
            h.post(() -> { if (!isFinishing() && !isDestroyed() && card != null && card.isShowing()) InfoPanel.addExtra(this, card, extra); });
        });
    }

    /** a file of the Bin (our own .FilesBin, or trashed in place by the Gallery / system): there "delete" means delete permanently */
    private boolean inBin(File f) { return f != null && (Utils.inBinFolder(f.getPath()) || Utils.isSysTrashed(this, f)); }

    private void confirmDelete() {
        final File f = cur();
        if (f == null) return;
        if (inBin(f)) {
            Sheets.confirm(this, "Delete permanently?", "This item will be deleted permanently. This can't be undone.", "Delete", true, () -> deleteFile(f, true));
            return;
        }
        Sheets.confirm(this, "Move to Bin?", "You can restore it from the Bin within " + Utils.BIN_DAYS + " days.", "Move to Bin", true, () -> deleteFile(f, false));
    }

    private void deleteFile(final File f, final boolean forever) {
        stopVideo();
        // gone from the screen right now: the picture leaves the pager and the list behind it at once, the real move to the Bin runs behind
        final int at = files.indexOf(f);
        final java.util.List<File> one = java.util.Collections.singletonList(f);
        FileAdapter.hideNow(one);
        if (at >= 0) { files.remove(at); adapter.notifyItemRemoved(at); }
        final boolean last = files.isEmpty();
        if (last) finish(); else pager.post(() -> onPage(pager.getCurrentItem()));
        final android.content.Context app = getApplicationContext();
        final android.app.Activity self = this;
        Utils.IO.execute(() -> {
            boolean ok = true;
            try {
                List<String> paths = new ArrayList<>();
                if (forever) Utils.deleteFromBin(app, f);
                else {
                    Utils.collect(f, paths);
                    Utils.moveToBin(app, f);
                    Map<String, Integer> st = Utils.tags(app);
                    Utils.untag(st, f.getAbsolutePath()); Utils.setTags(app, st);
                    MediaScannerConnection.scanFile(app, paths.toArray(new String[0]), null, null);
                }
                Utils.touch();
                FileIndex.ensure(app, true);
            } catch (Exception e) { ok = false; }
            final boolean fin = ok;
            h.post(() -> {
                if (!fin) {   // did not work: the picture comes back
                    Utils.goneRemove(one);
                    if (!isFinishing() && !isDestroyed()) {
                        int back = Math.min(Math.max(at, 0), files.size());
                        files.add(back, f); adapter.notifyItemInserted(back);
                        toast(forever ? "Couldn't delete" : "Couldn't move to Bin");
                    }
                    return;
                }
                h.postDelayed(() -> Utils.goneRemove(one), 1500);
                if (last) { Toast.makeText(app, forever ? "1 file deleted permanently" : "1 file moved to Bin", Toast.LENGTH_SHORT).show(); return; }
                if (forever) Snack.show(self, "1 file deleted permanently", null, null);
                else Snack.show(self, "1 file moved to Bin", "Undo", () -> Utils.IO.execute(() -> {
                    int n = 0;
                    try { n = Utils.undoBin(app, new java.util.HashSet<>(java.util.Collections.singletonList(f.getAbsolutePath()))); } catch (Throwable t) { Utils.log(t); }
                    Utils.touch(); FileIndex.ensure(app, true);
                    final int back = n;
                    h.post(() -> {
                        if (back == 0 || isFinishing() || isDestroyed()) return;
                        int b = Math.min(Math.max(at, 0), files.size());
                        files.add(b, f); adapter.notifyItemInserted(b);
                    });
                }));
            });
        });
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    // ---------------- lifecycle ----------------
    /** the black page behind the picture is always solid while the viewer is on screen / goes to Recents (only a drag or the closing slide makes it fade) */
    private void keepBgSolid() {
        if (root == null || dragging || isFinishing() || root.getBackground() == null) return;
        if (root.getBackground().getAlpha() != 255) root.getBackground().setAlpha(255);
    }

    @Override protected void onPause() {
        keepBgSolid();
        super.onPause();
        h.removeCallbacks(hideRun);
        saveResume();
        if (inPip || pipAsked || isInPictureInPictureMode()) return;   // picture-in-picture goes on playing
        if (safePlaying()) {
            try { mp.pause(); } catch (Exception ignored) { Utils.log(ignored); }
            updatePlayIcon(); updateKeepOn();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        keepBgSolid();
        repaintVideo();   // back from the background / screen off: no black picture
    }

    @Override protected void onStop() {
        super.onStop();
        // the small picture-in-picture window was closed (or the screen went off): stop the sound
        if (safePlaying()) {
            try { mp.pause(); } catch (Exception ignored) { Utils.log(ignored); }
            updatePlayIcon(); updateKeepOn();
        }
    }

    @Override protected void onDestroy() {
        stopVideo();
        h.removeCallbacksAndMessages(null);
        ex.shutdownNow();
        super.onDestroy();
    }

    // ---------------- pages ----------------
    private static final int LOW_PX = 480;   // the quick first picture

    /** the small copies of the pictures next to the one on screen are made in the background: a swipe shows them at once */
    private void warmNeighbours(int p) {
        for (int d = -2; d <= 5; d++) {
            int q = p + d;
            if (d == 0 || q < 0 || q >= files.size()) continue;
            File f = files.get(q);
            String n = f.getName();
            if (SvgLoader.is(n) || "gif".equals(Utils.ext(n)) || "webp".equals(Utils.ext(n))) continue;
            if (Utils.isVideo(n) && (Math.abs(d) > 1 || isVideo(p))) continue;   // a video poster costs more: only the two videos right next to a picture page (never while a video page is open: the decoder belongs to the player)
            try {
                Glide.with(this).load(f).override(LOW_PX, LOW_PX).fitCenter().downsample(DownsampleStrategy.AT_MOST)
                        .diskCacheStrategy(DiskCacheStrategy.RESOURCE).dontAnimate().preload(LOW_PX, LOW_PX);
            } catch (RuntimeException ignored) { Utils.log(ignored); }
        }
    }

    private int picPx;
    /** biggest side of a picture kept in memory while swiping: 2600 px (27 MB each) on strong phones, smaller on phones with a small app memory (crash 'OutOfMemoryError' on big photos) */
    private int maxPicPx() {
        if (picPx == 0) {
            android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            int mb = am == null ? 256 : am.getMemoryClass();
            picPx = am != null && am.isLowRamDevice() ? 1600 : mb >= 256 ? 2600 : mb >= 192 ? 2200 : 1800;
        }
        return picPx;
    }

    private static final java.util.concurrent.ExecutorService WEBP_EX = java.util.concurrent.Executors.newSingleThreadExecutor();

    private class ImageVH extends RecyclerView.ViewHolder {
        final ZoomImageView zoom; String path;
        ImageVH(View v) {
            super(v);
            zoom = v.findViewById(R.id.zoom);
            zoom.setOnTap(MediaViewerActivity.this::toggleUi);
        }
    }

    private class VideoVH extends RecyclerView.ViewHolder {
        private static final float MAX_ZOOM = 6f;
        final FrameLayout root; final SurfaceView surface; final ImageView thumb, hudIcon; final TextView hint, subs, stats, hudText;
        final View hudBox, boostBox; final ProgressBar hudBar;
        String posterKey;   // which video (and position) the poster shows
        private float zoom = 1f, tx, ty, lastX, lastY, downX, downY, adjY;
        private int lastPtrCount, zone, adj;   // zone: 1 = left third (brightness), 2 = right third (volume); adj = the zone that is being adjusted now
        private boolean boostOn, touchDown;
        private final ScaleGestureDetector sd;
        /** long press = 2x speed for as long as the finger stays down (timer, not GestureDetector, so it always fires) */
        private final Runnable boostRun = () -> {
            if (!touchDown || boostOn || adj != 0 || zoom > 1.02f || playingVh != VideoVH.this || mp == null || !prepared || !safePlaying()) return;   // paused video: no 2x
            boostOn = true;
            startBoost(VideoVH.this);
        };
        VideoVH(View v) {
            super(v);
            root = v.findViewById(R.id.vroot); surface = v.findViewById(R.id.surface);
            thumb = v.findViewById(R.id.vthumb); hint = v.findViewById(R.id.vhint);
            subs = v.findViewById(R.id.vsub); stats = v.findViewById(R.id.vstats);
            boostBox = v.findViewById(R.id.vboost); hudBox = v.findViewById(R.id.vhud); hudIcon = v.findViewById(R.id.vhud_icon); hudBar = v.findViewById(R.id.vhud_bar); hudText = v.findViewById(R.id.vhud_text);
            final int slop = ViewConfiguration.get(v.getContext()).getScaledTouchSlop();
            final GestureDetector gd = new GestureDetector(v.getContext(), new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onSingleTapConfirmed(MotionEvent e) { toggleUi(); return true; }
                @Override public boolean onDoubleTap(MotionEvent e) {
                    // double tap never zooms: left / right = back / forward 10 s, centre = play / pause
                    float x = e.getX() / Math.max(1, root.getWidth());
                    if (x < .35f) seekBy(-10000);
                    else if (x > .65f) seekBy(10000);
                    else togglePlay();
                    return true;
                }
            });
            sd = new ScaleGestureDetector(v.getContext(), new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScaleBegin(ScaleGestureDetector d) { disallow(true); return true; }
                @Override public boolean onScale(ScaleGestureDetector d) {
                    float ns = Math.max(1f, Math.min(MAX_ZOOM, zoom * d.getScaleFactor()));
                    float f = ns / zoom;
                    // keep the point between the two fingers fixed on screen
                    float fx = d.getFocusX() - root.getWidth() / 2f, fy = d.getFocusY() - root.getHeight() / 2f;
                    tx = fx - (fx - tx) * f; ty = fy - (fy - ty) * f;
                    zoom = ns;
                    applyZoom();
                    return true;
                }
            });
            root.setOnTouchListener((x, e) -> {
                sd.onTouchEvent(e);
                if (!sd.isInProgress()) gd.onTouchEvent(e);
                int n = e.getPointerCount();
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        lastX = e.getX(); lastY = e.getY(); lastPtrCount = 1;
                        downX = lastX; downY = lastY; adj = 0;
                        touchDown = true;
                        root.removeCallbacks(boostRun);
                        root.postDelayed(boostRun, ViewConfiguration.getLongPressTimeout());
                        zone = root.getWidth() <= 0 ? 0 : downX < root.getWidth() * .33f ? 1 : downX > root.getWidth() * .67f ? 2 : 0;
                        disallow(zoom > 1.02f);
                        break;
                    case MotionEvent.ACTION_POINTER_DOWN:
                        disallow(true);
                        root.removeCallbacks(boostRun);   // two fingers = zoom, not the long press
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (!boostOn && n == 1 && Math.hypot(e.getX() - downX, e.getY() - downY) > slop) root.removeCallbacks(boostRun);
                        if (sd.isInProgress() || n != 1) { lastPtrCount = n; break; }
                        float cx = e.getX(), cy = e.getY();
                        if (lastPtrCount != 1) { lastX = cx; lastY = cy; lastPtrCount = 1; break; }
                        float dx = cx - lastX, dy = cy - lastY;
                        lastX = cx; lastY = cy;
                        // left / right side, finger moving up or down: brightness / volume
                        if (zoom <= 1.02f && zone != 0 && !boostOn) {
                            if (adj == 0 && Math.abs(cy - downY) > slop && Math.abs(cy - downY) > Math.abs(cx - downX) * 1.5f) {
                                adj = zone; adjY = cy;
                                disallow(true);
                                beginAdjust();
                            }
                            if (adj != 0) {
                                adjust(VideoVH.this, adj, (adjY - cy) / Math.max(1f, root.getHeight() * .75f));
                                adjY = cy;
                                break;
                            }
                        }
                        if (zoom <= 1.02f) { disallow(false); break; }
                        float mx = maxTx(), my = maxTy();
                        float ntx = Math.max(-mx, Math.min(mx, tx + dx)), nty = Math.max(-my, Math.min(my, ty + dy));
                        tx = ntx; ty = nty;
                        applyZoom();
                        // at the left / right edge and pulling outward: let the pager swipe to the next file
                        boolean atEdge = mx <= .5f || (dx > 0 && tx >= mx - .5f) || (dx < 0 && tx <= -mx + .5f);
                        disallow(!atEdge);
                        break;
                    case MotionEvent.ACTION_POINTER_UP:
                        lastPtrCount = 0;
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        touchDown = false;
                        root.removeCallbacks(boostRun);
                        if (boostOn) endBoost(VideoVH.this);
                        if (adj != 0) { adj = 0; hudOff(); }
                        if (zoom < 1.02f) resetZoom();
                        break;
                }
                return true;
            });
            root.addOnLayoutChangeListener((x, l, t, r, b, ol, ot, or, ob) -> {
                if ((r - l) != (or - ol) || (b - t) != (ob - ot)) { resetZoom(); if (playingVh == this) fitVideo(this); }
            });
        }
        private void disallow(boolean b) { if (root.getParent() != null) root.getParent().requestDisallowInterceptTouchEvent(b); }
        private float maxTx() { return Math.max(0f, (surface.getWidth() * zoom - root.getWidth()) / 2f); }
        private float maxTy() { return Math.max(0f, (surface.getHeight() * zoom - root.getHeight()) / 2f); }
        private void applyZoom() {
            float mx = maxTx(), my = maxTy();
            tx = Math.max(-mx, Math.min(mx, tx)); ty = Math.max(-my, Math.min(my, ty));
            surface.setPivotX(surface.getWidth() / 2f); surface.setPivotY(surface.getHeight() / 2f);
            surface.setScaleX(zoom); surface.setScaleY(zoom);
            surface.setTranslationX(tx); surface.setTranslationY(ty);
        }
        void resetZoom() {
            zoom = 1f; tx = 0f; ty = 0f;
            surface.setScaleX(1f); surface.setScaleY(1f);
            surface.setTranslationX(0f); surface.setTranslationY(0f);
        }
        void showHint(String s, int g) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) hint.getLayoutParams();
            lp.gravity = Gravity.CENTER_VERTICAL | g;
            hint.setLayoutParams(lp);
            hint.setTranslationY(0f);
            hint.setText(s);
            hint.animate().cancel();
            hint.setAlpha(1f);
            hint.animate().alpha(0f).setStartDelay(500).setDuration(300).start();
        }
        /** a hint that stays (the time while the finger is on the strip) until fadeHint() */
        void holdHint(String s) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) hint.getLayoutParams();
            lp.gravity = Gravity.CENTER;
            hint.setLayoutParams(lp);
            hint.setTranslationY(-100 * root.getResources().getDisplayMetrics().density);
            hint.setText(s);
            hint.animate().cancel();
            hint.setAlpha(1f);
        }
        void fadeHint() { hint.animate().cancel(); hint.animate().alpha(0f).setStartDelay(400).setDuration(300).start(); }
        /** pct < 0: no bar (text only). hold: stays until hudOff() */
        void hud(int icon, int pct, String text, boolean hold) {
            hudIcon.setImageResource(icon);
            hudBar.setVisibility(pct < 0 ? View.GONE : View.VISIBLE);
            if (pct >= 0) hudBar.setProgress(pct);
            hudText.setText(text);
            hudBox.animate().cancel();
            hudBox.setAlpha(1f);
            if (!hold) hudBox.animate().setStartDelay(700).alpha(0f).setDuration(250).start();
        }
        void hudOff() { hudBox.animate().cancel(); hudBox.animate().setStartDelay(500).alpha(0f).setDuration(250).start(); }
        void boostShow() {
            hudBox.animate().cancel(); hudBox.setAlpha(0f);
            boostBox.animate().cancel(); boostBox.setVisibility(View.VISIBLE);
            boostBox.setAlpha(0f); boostBox.setScaleX(.9f); boostBox.setScaleY(.9f);
            boostBox.animate().setStartDelay(0).alpha(1f).scaleX(1f).scaleY(1f).setDuration(160).start();
        }
        void endBoostUi() {
            boostOn = false;
            hudBox.animate().cancel(); hudBox.animate().setStartDelay(0).alpha(0f).setDuration(180).start();
            boostBox.animate().cancel();
            boostBox.animate().setStartDelay(0).alpha(0f).setDuration(180).withEndAction(() -> boostBox.setVisibility(View.INVISIBLE)).start();
        }
    }

    private class PageAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        PageAdapter() { setHasStableIds(true); }
        @Override public int getItemCount() { return files.size(); }
        @Override public long getItemId(int p) { return files.get(p).getPath().hashCode(); }
        @Override public int getItemViewType(int p) { return isVideo(p) ? 1 : 0; }

        @NonNull @Override public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int t) {
            LayoutInflater li = LayoutInflater.from(parent.getContext());
            return t == 1 ? new VideoVH(li.inflate(R.layout.page_video, parent, false))
                    : new ImageVH(li.inflate(R.layout.page_image, parent, false));
        }

        @Override public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int p) {
            File f = files.get(p);
            if (holder instanceof ImageVH) {
                ImageVH vh = (ImageVH) holder;
                if (f.getPath().equals(vh.path)) return; // same picture: keep zoom + decoded bitmap
                vh.path = f.getPath();
                if (SvgLoader.is(f.getName())) {
                    Glide.with(vh.zoom).clear(vh.zoom);
                    vh.zoom.setSource(null);
                    SvgLoader.into(vh.zoom, f, 2048, null);
                } else {
                    vh.zoom.setTag(null);
                    String fx = Utils.ext(f.getName());
                    vh.zoom.setSource("gif".equals(fx) || "webp".equals(fx) ? null : f);   // still pictures zoom with the original's full detail
                    if (android.os.Build.VERSION.SDK_INT >= 28 && ("webp".equals(fx) || "gif".equals(fx))) loadWebp(vh, f);   // animated WebP / GIF play as they are (no conversion)
                    else glideInto(vh, f);
                }
            } else {
                VideoVH vh = (VideoVH) holder;
                // this page is playing right now (the list was reloaded / refreshed under it): the picture stays, the poster must NOT come back over it
                // (before: a frozen poster with the sound still running)
                if (vh == playingVh && mp != null && firstFrame && !badVideo && f.equals(playingFile)) return;
                vh.resetZoom();
                vh.thumb.setVisibility(View.VISIBLE);
                // the poster is the very picture the player shows first: the frame of the position it continues from (the start when there is none).
                // Before it was always the first frame, so a video that continues later changed its picture the moment the player drew its first frame.
                final long at = Profile.videoResume(MediaViewerActivity.this) ? VideoKit.loadPos(MediaViewerActivity.this, f) : 0L;
                final String pk = f.getPath() + "@" + at;
                if (!pk.equals(vh.posterKey)) {   // a recycled page never shows the poster of the video that was on it before
                    Glide.with(vh.thumb).clear(vh.thumb);
                    vh.thumb.setImageDrawable(null);
                    vh.posterKey = pk;
                }
                posterReq(vh.thumb, f, 1080, at).thumbnail(posterReq(vh.thumb, f, LOW_PX, at))   // small poster first
                        .into(vh.thumb);
            }
        }

        private void glideInto(ImageVH vh, File f) {
            if ("gif".equals(Utils.ext(f.getName()))) {   // older phones: Glide's own GIF player
                Glide.with(vh.zoom).asGif().load(f).diskCacheStrategy(DiskCacheStrategy.NONE).error(R.drawable.ic_ft_image).into(vh.zoom);
                return;
            }
            // 1) a small copy (decoded in a few ms, remembered on disk for next time) is on screen almost at once, 2) the sharp one replaces it as soon as it is decoded
            Glide.with(vh.zoom).load(f).override(maxPicPx(), maxPicPx()).downsample(DownsampleStrategy.AT_MOST)
                    .diskCacheStrategy(DiskCacheStrategy.NONE).dontAnimate().thumbnail(lowReq(vh.zoom, f)).error(R.drawable.ic_ft_image).into(vh.zoom);
        }

        /** the poster of a video page: the frame at atMs (exact when it is not the start), same size on screen for the small and the sharp request */
        private com.bumptech.glide.RequestBuilder<android.graphics.drawable.Drawable> posterReq(View v, File f, int px, long atMs) {
            com.bumptech.glide.RequestBuilder<android.graphics.drawable.Drawable> b = Glide.with(v).load(f).override(px, px).fitCenter()
                    .diskCacheStrategy(DiskCacheStrategy.RESOURCE).dontAnimate();
            if (atMs > 0) b = b.frame(atMs * 1000L).set(com.bumptech.glide.load.resource.bitmap.VideoDecoder.FRAME_OPTION, android.media.MediaMetadataRetriever.OPTION_CLOSEST);
            return b;
        }

        private com.bumptech.glide.RequestBuilder<android.graphics.drawable.Drawable> lowReq(View v, File f) {
            return Glide.with(v).load(f).override(LOW_PX, LOW_PX).fitCenter().downsample(DownsampleStrategy.AT_MOST)
                    .diskCacheStrategy(DiskCacheStrategy.RESOURCE).dontAnimate();
        }

        /** .webp / .gif (still or animated): the system decoder gives a drawable that animates by itself; Glide stays the fallback */
        @android.annotation.SuppressLint("NewApi")
        private void loadWebp(final ImageVH vh, final File f) {
            final String path = f.getPath();
            Glide.with(vh.zoom).clear(vh.zoom);
            WEBP_EX.execute(() -> {
                android.graphics.drawable.Drawable d = null;
                try {
                    d = android.graphics.ImageDecoder.decodeDrawable(android.graphics.ImageDecoder.createSource(f), (dec, info, src) -> {
                        int m = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                        if (m > 2600) dec.setTargetSampleSize(Math.max(1, m / 2600));
                    });
                } catch (Throwable ignored) { Utils.log(ignored); }
                final android.graphics.drawable.Drawable fd = d;
                h.post(() -> {
                    if (isFinishing() || isDestroyed() || !path.equals(vh.path)) return;
                    if (fd == null) { glideInto(vh, f); return; }
                    vh.zoom.setImageDrawable(fd);
                    if (fd instanceof android.graphics.drawable.AnimatedImageDrawable) {
                        android.graphics.drawable.AnimatedImageDrawable ad = (android.graphics.drawable.AnimatedImageDrawable) fd;
                        ad.setRepeatCount(android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE);
                        ad.start();
                    }
                });
            });
        }

        @Override public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
            if (holder instanceof ImageVH) {
                ImageVH vh = (ImageVH) holder;
                if (android.os.Build.VERSION.SDK_INT >= 28 && vh.zoom.getDrawable() instanceof android.graphics.drawable.AnimatedImageDrawable)
                    ((android.graphics.drawable.AnimatedImageDrawable) vh.zoom.getDrawable()).stop();
                Glide.with(vh.zoom).clear(vh.zoom);
                vh.zoom.setTag(null);
                vh.path = null;
            }
        }

        @Override public void onViewAttachedToWindow(@NonNull RecyclerView.ViewHolder holder) {
            if (holder instanceof VideoVH && holder.getBindingAdapterPosition() == pager.getCurrentItem()) h.post(MediaViewerActivity.this::syncPlayer);
        }
    }
}
