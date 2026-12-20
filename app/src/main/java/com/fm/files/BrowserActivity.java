package com.fm.files;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.graphics.drawable.Drawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.LruCache;
import android.util.SparseArray;
import androidx.viewpager2.widget.ViewPager2;
import com.google.android.material.tabs.TabLayoutMediator;
import android.view.animation.AnimationUtils;
import android.view.animation.Interpolator;
import android.widget.Button;
import android.widget.PopupMenu;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.view.inputmethod.EditorInfo;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.graphics.drawable.DrawableCompat;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.view.*;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.*;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.io.File;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public class BrowserActivity extends FmActivity {
    @Override protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Utils.noSplitLand(base)); }   // split screen: never the horizontal layout
    static final String X_MODE = "mode", X_PATH = "path", X_CAT = "cat", X_TITLE = "title";

    private String mode, cat, title;
    private boolean safe, grid, pick, pickCut;
    private boolean binView;   // a folder opened from the Bin (look inside, open files; nothing new is created here)
    private String pickOk;               // custom label for the picker's confirm button (e.g. "Extract")
    private boolean chatPick;               // picker opened by another app (QuickChat): "Add to send" collects, "Send" returns everything
    private String chatMode;                // "files" / "folders" / null: what the calling app lets the person select
    private String[] onePickMimes;          // v358: types the calling app accepts (GET_CONTENT) - other files are faded and cannot be chosen; null = any
    private boolean uploadPick;             // v358: picker opened by another app's upload / attach button (GET_CONTENT): wording "selected" instead of "send"
    private String onePick;                 // "file" / "image": the shortcut screens ask for exactly one file - a tap on it returns it at once (folders open as usual)
    /** paths collected with "Add to send" - shared by every screen of one picker session (folders open as new screens) */
    static final java.util.LinkedHashSet<String> CHAT_BASKET = new java.util.LinkedHashSet<>();
    private int tagPick = -1;                 // >= 0: this screen picks files / folders for that tag (the tag screen's "Add")
    private boolean tagAddMode, tagLoaded;    // the screen of one tag: "Add files / folders" (empty) or "+ Add more"
    private View tagAddRow, tagAddCenter;
    private androidx.activity.result.ActivityResultLauncher<Intent> tagPickLauncher;
    private File root, cur;
    private RecyclerView rv;
    private View empty, progress;
    private MaterialCardView bar;
    private TextView barText;
    private MaterialButton barOk, barCancel;
    private FileAdapter adapter;
    private boolean selecting;
    private boolean quietFirst;               // a folder opened from a folder: its first list just appears, the rows do not rise from below
    private boolean fabQuiet;                 // a folder opened from a folder / a screen rebuilt by a light-dark switch: the New folder button is simply there, it does not rise again
    private Bundle restoreSt; private int restorePage = -1; private boolean restorePosted;   // light / dark switch: ticks, scroll place and tab come back (see onSaveInstanceState)
    private OnBackPressedCallback selBack;
    private ActivityResultLauncher<Intent> navLauncher;
    private boolean firstLoad = true;
    private ExtendedFloatingActionButton fab;
    private MaterialCardView selBar;
    private LinearLayout selRow;
    private String selKey = "";
    private Interpolator decel, std;
    private int barNow, barSel;
    private ValueAnimator barAnim;
    private boolean titleSel, barWanted;
    private boolean albumMode, isChild;
    private String pathQuery = "";
    private String album;
    /** last listing per folder / category: opens instantly, then refreshes silently in the background */
    private static final LruCache<String, List<FileItem>> CACHE = new LruCache<String, List<FileItem>>((int) Math.max(60_000L, Math.min(160_000L, Runtime.getRuntime().maxMemory() / 4096L))) {   // limited by the number of ROWS kept (20 lists of 50 000 files each filled the memory); with the large heap there is room for a big gallery's Images + Videos + the rest at once, so the warm lists of Home are not pushed out again
        @Override protected int sizeOf(String k, List<FileItem> v) { return Math.max(1, v.size()); }
    };
    /** when (SystemClock.elapsedRealtime) each list of CACHE was last made from the disk: a list made a moment ago is not walked again when a screen opens */
    private static final java.util.concurrent.ConcurrentHashMap<String, Long> CACHE_TIME = new java.util.concurrent.ConcurrentHashMap<>();
    private static final long FRESH_MS = 30_000L;
    /** the app came back from the background: no list is "made a moment ago" any more, every screen checks its own list quietly (see onCreate / load) */
    static void staleLists() { CACHE_TIME.clear(); }
    private List<FileItem> raw = new ArrayList<>();     // what the query returned (display adds date headers / tab filter)
    private TabLayout tabs;
    private View tabsLine, appChips;
    private String tabFolder;                          // images/videos/...: folder tab ("" / null = All)
    private int tabType = -1;                         // whatsapp: -1 all, else Utils.catOf index
    private boolean wa() { return "whatsapp".equals(cat); }
    private int appTab;                                // apps: 0 installed, 1 system, 2 apk files
    private long loadedVer = -1, loadedAt, dirStamp; private int loadedEpoch = FilesApp.bgEpoch;   // what the last listing was based on (see onResume)
    private boolean appLarge, appGames, appUnused, usageAsked;
    private android.widget.HorizontalScrollView crumbs;
    private View crumbBar, crumbFilter, infoBar;
    private TextView crumbCount;   // path row + the filter button on its right
    private LinearLayout crumbRow;
    private String base;      // first folder of this chain of screens (crumbs above it re-open in place)
    static final int RESULT_GOTO = RESULT_FIRST_USER + 1;
    static final String X_GOTO = "goto", X_BASE = "base", X_TAG = "tag";
    private ActivityResultLauncher<Intent> pickLauncher;
    private List<File> pending = new ArrayList<>();
    private boolean pendingCut;
    private final ExecutorService ex = Utils.screenExecutor();
    private final Handler h = new Handler(Looper.getMainLooper());

    // ---------------- live updates: a new / removed / changed file shows up without leaving the screen ----------------
    private FileObserver folderWatch;
    private ContentObserver mediaWatch;
    private BroadcastReceiver pkgWatch;
    private long lastLive;
    private boolean liveWaiting;   // pictures / videos: a reload is already waiting for its turn
    private final Runnable liveReload = () -> {
        liveWaiting = false;
        if (isFinishing() || isDestroyed()) return;
        lastLive = android.os.SystemClock.uptimeMillis();
        Utils.touch();
        load();
    };
    /** the first change reloads at once; a burst of changes (copy, download) is merged into one more reload 70 ms later */
    private void scheduleLive() {
        long since = android.os.SystemClock.uptimeMillis() - lastLive;
        if (mediaCat() && !paged()) {
            // pictures / videos: every MediaStore tick or file-list rebuild would walk every file of the phone again, over and over while the pictures are loading.
            // One reload waits for its turn (and sees the newest state); ticks that arrive meanwhile are merged into it. A new photo still shows up within a second.
            if (liveWaiting) return;
            liveWaiting = true;
            h.removeCallbacks(liveReload);
            h.postDelayed(liveReload, since > 1500 ? 150 : 1200);
            return;
        }
        h.removeCallbacks(liveReload);
        h.postDelayed(liveReload, since > 220 ? 0 : 70);
    }
    private final Runnable indexCb = this::scheduleLive;
    private boolean indexWatch;

    @SuppressWarnings("deprecation")
    private void watchDir(File dir) {
        if (dir == null || !dir.isDirectory()) return;
        FileObserver o = new FileObserver(dir.getPath(), FileObserver.CREATE | FileObserver.DELETE | FileObserver.MOVED_FROM
                | FileObserver.MOVED_TO | FileObserver.CLOSE_WRITE | FileObserver.DELETE_SELF | FileObserver.MOVE_SELF) {
            @Override public void onEvent(int ev, String path) {
                if (path != null && !path.startsWith(".")) {
                    File f = new File(dir, path);
                    FileIndex.patch(f.getPath());   // search / Recent know about it at once
                    if ((ev & (FileObserver.CLOSE_WRITE | FileObserver.MOVED_TO)) != 0 && f.isFile())
                        try { MediaScannerConnection.scanFile(getApplicationContext(), new String[]{f.getPath()}, null, null); } catch (Throwable ignored) { Utils.log(ignored); }
                }
                scheduleLiveFromThread();
            }
        };
        o.startWatching();
        folderWatch = o;
    }
    private void scheduleLiveFromThread() { h.post(this::scheduleLive); }

    private void startWatch() {
        stopWatch();
        if (pathMode()) { watchDir(cur); watchPathExtra(); return; }
        if (mediaCat()) {
            LiveWatch.start(this); indexWatch = true; FileIndex.addListener(indexCb);   // busy folders are watched: a new photo / download shows up the moment it is written
            mediaWatch = new ContentObserver(h) {
                @Override public void onChange(boolean self) { scheduleLive(); }
            };
            getContentResolver().registerContentObserver(MediaStore.Files.getContentUri("external"), true, mediaWatch);
            if ("downloads".equals(cat)) watchDir(Utils.downloads());
        } else if ("apps".equals(cat)) {
            pkgWatch = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent in) { scheduleLive(); }
            };
            IntentFilter f = new IntentFilter();
            f.addAction(Intent.ACTION_PACKAGE_ADDED); f.addAction(Intent.ACTION_PACKAGE_REMOVED); f.addAction(Intent.ACTION_PACKAGE_REPLACED);
            f.addDataScheme("package");
            registerReceiver(pkgWatch, f);
        }
    }
    // a folder opened as a path: FileObserver misses what other apps write on many phones, so the media database and a 1 s date check also trigger a reload
    private long pathSig = Long.MIN_VALUE;
    private final Runnable pathPoll = new Runnable() {
        @Override public void run() {
            if (isFinishing() || isDestroyed() || !pathMode() || cur == null) return;
            final File dir = cur;
            try {
                ex.execute(() -> {
                    String[] names = dir.list();
                    long sig = dir.lastModified() * 31 + (names == null ? -1 : names.length);
                    if (pathSig != Long.MIN_VALUE && sig != pathSig) h.post(BrowserActivity.this::scheduleLive);
                    pathSig = sig;
                });
            } catch (Throwable ignored) { }
            h.postDelayed(this, 1000);
        }
    };
    private void watchPathExtra() {
        if (cur == null || !cur.isDirectory()) return;
        if (mediaWatch == null) {
            mediaWatch = new ContentObserver(h) { @Override public void onChange(boolean self) { scheduleLive(); } };
            try { getContentResolver().registerContentObserver(MediaStore.Files.getContentUri("external"), true, mediaWatch); } catch (Throwable t) { Utils.log(t); }
        }
        pathSig = Long.MIN_VALUE;
        h.removeCallbacks(pathPoll);
        h.postDelayed(pathPoll, 1000);
    }
    private void stopWatch() {
        h.removeCallbacks(pathPoll);
        h.removeCallbacks(liveReload); liveWaiting = false;
        if (indexWatch) { indexWatch = false; FileIndex.removeListener(indexCb); LiveWatch.stop(); }
        if (folderWatch != null) { folderWatch.stopWatching(); folderWatch = null; }
        if (mediaWatch != null) { try { getContentResolver().unregisterContentObserver(mediaWatch); } catch (Exception ignored) { Utils.log(ignored); } mediaWatch = null; }
        if (pkgWatch != null) { try { unregisterReceiver(pkgWatch); } catch (Exception ignored) { Utils.log(ignored); } pkgWatch = null; }
    }
    /** the folder watchers are released a moment after the page left (unregister / stopWatching are binder calls: not at the start of the slide) */
    private final Runnable pauseStop = () -> { if (!getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) stopWatch(); };
    @Override protected void onPause() { h.removeCallbacks(pauseStop); h.postDelayed(pauseStop, PageAnim.settleMs(this)); super.onPause(); }
    /** stops the listing thread / counting thread and every pending post of this screen */
    @Override protected void onDestroy() {
        if (safe) { final android.content.Context ac = getApplicationContext(); Utils.ioLow(() -> SafeCrypt.wipeCache(ac, SafeCrypt.KEEP_MS)); }   // decrypted copies are not kept
        stopWatch();
        countGen++;
        h.removeCallbacksAndMessages(null);
        ex.shutdownNow();
        super.onDestroy();
    }

    interface Job { void run() throws Exception; }

    private boolean bin() { return "bin".equals(cat); }
    private boolean apps() { return "apps".equals(cat); }
    /** the Installed / System app pages (the 3rd page lists apk FILES and behaves like normal files) */
    private boolean appSel() { return apps() && appTab < 2; }
    private boolean tagged() { return "tagged".equals(cat); }
    private boolean pathMode() { return "path".equals(mode); }
    private int appliedCols;   // grid columns this screen was laid out with (the 3 / 4 choice is one for the whole app)

    /** where the list / grid choice of this screen is kept: all of Device storage (every folder inside it) = one key, the Safe folder = one, each Home card = its own */
    private String viewKey() {
        if (pick || tagPick >= 0 || chatPick || onePick != null) return "view_pick";
        if (safe) return "view_safe";
        if (pathMode()) return "view_dev";
        return "view_cat_" + (cat == null ? "" : cat);
    }
    // ---- every folder of Device storage remembers its own list / grid and its own sort (a folder never touched follows the general choice) ----
    private android.content.SharedPreferences fv() { return getSharedPreferences("folder_view", MODE_PRIVATE); }
    private boolean perFolder() { return pathMode() && cur != null && !safe && !pick && tagPick < 0 && !chatPick && onePick == null; }
    private String fk() { return cur.getAbsolutePath(); }
    private int curSort() {
        if (perFolder() && fv().contains(fk() + "|s")) return fv().getInt(fk() + "|s", 0);
        return Utils.prefs(this).getInt("sort", 0);
    }
    private boolean curRev() {
        if (perFolder() && fv().contains(fk() + "|r")) return fv().getBoolean(fk() + "|r", false);
        return Utils.prefs(this).getBoolean("sort_rev", false);
    }
    private void saveSort(int sortId, boolean rev) {
        if (perFolder()) fv().edit().putInt(fk() + "|s", sortId).putBoolean(fk() + "|r", rev).apply();
        else Utils.prefs(this).edit().putInt("sort", sortId).putBoolean("sort_rev", rev).apply();
    }
    private boolean savedGrid() {
        if (perFolder() && fv().contains(fk() + "|g")) return fv().getBoolean(fk() + "|g", false);
        return Utils.prefs(this).getBoolean(viewKey(), false);
    }
    private void saveGrid() {
        if (perFolder()) fv().edit().putBoolean(fk() + "|g", grid).apply();
        else Utils.prefs(this).edit().putBoolean(viewKey(), grid).apply();
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Utils.bars(this, Utils.barColor(this), Utils.bodyColor(this));
        setContentView(R.layout.activity_browser);
        decel = AnimationUtils.loadInterpolator(this, R.interpolator.m3_emphasized_decelerate);
        std = AnimationUtils.loadInterpolator(this, R.interpolator.m3_standard);
        barNow = Utils.barColor(this);
        barSel = Utils.selHeadColor(this, barNow);
        Intent in = getIntent();
        mode = in.getStringExtra(X_MODE); cat = in.getStringExtra(X_CAT);
        title = in.getStringExtra(X_TITLE); safe = in.getBooleanExtra("safe", false); binView = in.getBooleanExtra("binview", false);
        pick = in.getBooleanExtra("pick", false); pickCut = in.getBooleanExtra("pick_cut", false); pickOk = in.getStringExtra("pick_ok");
        tagPick = in.getIntExtra("tagpick", -1); chatPick = in.getBooleanExtra("chatpick", false);
        chatMode = chatPick ? in.getStringExtra("chatmode") : null;
        onePick = in.getStringExtra("onepick");
        onePickMimes = in.getStringArrayExtra("onepick_mimes");
        uploadPick = in.getBooleanExtra("uploadpick", false);
        String p = in.getStringExtra(X_PATH);
        if (p != null) { root = new File(p); cur = root; }
        base = in.getStringExtra(X_BASE);
        if (base == null && p != null) base = p;
        tagFilter = in.getIntExtra(X_TAG, -1);
        tagAddMode = tagged() && in.hasExtra(X_TAG) && tagFilter >= 0 && tagFilter < Utils.TAG_NAMES.length;
        album = in.getStringExtra("album");
        albumMode = mediaCat() && !pick && album == null;
        if (album != null && !album.isEmpty()) tabFolder = album;
        isChild = pathMode() && in.hasExtra(X_BASE);
        fabQuiet = true;    // every screen (opened from Home or from a folder): the New folder button is simply there, it does not rise
        quietFirst = true;  // ... and the first list just appears, the rows do not rise from below
        if (b != null && b.getBoolean("b_has", false)) {
            restoreSt = b; restorePage = b.getInt("b_page", -1);
            h.postDelayed(this::endRestore, 20000);   // nothing to put back after that (long: after the phone closed the app in Recents the list can take a while to come back - the place must still be put back) (the list never came / nothing was ticked)
        }
        grid = savedGrid();   // list / grid is remembered: every folder of Device storage shares one choice, every Home card keeps its own

        androidx.appcompat.widget.Toolbar tb = findViewById(R.id.toolbar);
        tb.setBackgroundColor(barNow);
        setSupportActionBar(tb);
        if (getSupportActionBar() != null) getSupportActionBar().setTitle(title != null ? title : "");   // the heading is the screen's own name from the very first frame (the app name was shown until the list had loaded)
        tb.setNavigationIcon(R.drawable.ic_back);
        tb.setNavigationOnClickListener(v -> {
            if (selecting) endSel(); else getOnBackPressedDispatcher().onBackPressed();   // (an open WhatsApp search closes first, see waBack)
        });
        rv = findViewById(R.id.rv); ((FastScroller) findViewById(R.id.fast)).attach(rv); DragSelect.attach(rv, (a2, i2) -> { a2.toggle(i2); updateSel(); }); empty = findViewById(R.id.empty); progress = findViewById(R.id.progress);
        bar = findViewById(R.id.bar); barText = findViewById(R.id.bar_text);
        barOk = findViewById(R.id.bar_ok); barCancel = findViewById(R.id.bar_cancel);
        bar.setCardBackgroundColor(Utils.raisedColor(this)); // destination bar: one tonal step above the flat page
        selBar = findViewById(R.id.sel_bar); selRow = findViewById(R.id.sel_row);
        selBar.setCardBackgroundColor(Utils.raisedColor(this));
        Utils.liftPanel(this, selBar);   // horizontal: the right-side panel reaches the top and the bottom of the screen
        fab = findViewById(R.id.fab);
        fab.setOnClickListener(v -> newFolder());
        Motion.press(fab);   // soft press feel on the New folder button
        tagAddRow = findViewById(R.id.tag_add_row); tagAddCenter = findViewById(R.id.tag_add_center);
        if (tagAddMode) {
            ((TextView) empty).setText(""); ((TextView) empty).setCompoundDrawables(null, null, null, null);   // the centre button replaces "Nothing here"
            View.OnClickListener add = v -> startTagPick();
            tagAddCenter.setOnClickListener(add); findViewById(R.id.tag_add_more).setOnClickListener(add);
            tagPickLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), r -> {
                if (r.getResultCode() != RESULT_OK || r.getData() == null) return;
                ArrayList<String> ps = r.getData().getStringArrayListExtra("tagpick_paths");
                if (ps == null || ps.isEmpty()) return;
                List<File> fs = new ArrayList<>();
                for (String s : ps) fs.add(new File(s));
                applyTag(fs, tagFilter);
            });
        }
        rv.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(@NonNull RecyclerView r, int dx, int dy) {
                if (dy > 6) fab.shrink(); else if (dy < -6) fab.extend();
            }
        });

        adapter = makeAdapter();
        if (onePick != null && !isChild) toast("image".equals(onePick) ? "Tap a picture to choose it" : "Tap a file to select it");
        if (chatPick && chatMode != null && !isChild)
            toast("files".equals(chatMode) ? "Tap files to select them" : "Long press a folder to select it");
        crumbs = findViewById(R.id.crumbs); crumbRow = findViewById(R.id.crumb_row);
        crumbBar = findViewById(R.id.crumb_bar); infoBar = findViewById(R.id.info_bar); crumbCount = findViewById(R.id.crumb_count); crumbFilter = findViewById(R.id.crumb_filter);
        if (crumbBar.getParent() instanceof androidx.appcompat.widget.Toolbar) {   // horizontal layout: the bar lives inside the toolbar row
            final androidx.appcompat.widget.Toolbar ctb = (androidx.appcompat.widget.Toolbar) crumbBar.getParent();
            ctb.addOnLayoutChangeListener((cv0, cv1, cv2, cv3, cv4, cv5, cv6, cv7, cv8) -> fitCrumbBar(ctb));
        }
        View crumbSearch = findViewById(R.id.crumb_search);   // horizontal layout: Explorer-style search box next to the address bar
        if (crumbSearch != null) crumbSearch.setOnClickListener(v -> { if (pathMode()) openFolderSearch(); });
        crumbFilter.setOnClickListener(v -> { if (bin()) showBinSort(v); else showSortPopup(v); });
        updateSortLabel();
        tabs = findViewById(R.id.tabs); tabsLine = findViewById(R.id.tabs_line); appChips = findViewById(R.id.app_chips);
        setupTabs();
        if (restoreSt != null && paged() && restorePage >= 0 && restorePage < pAd.length && tabInv != null) {   // the same tab as before the switch
            final int pg = restorePage;
            vp.post(() -> { if (isFinishing() || isDestroyed()) return; vp.setCurrentItem(tabInv[pg], false); onPage(pg); restoreLater(adapter); });
        } else if (restoreSt != null && paged()) restorePage = 0;
        applyLayout();
        buildCrumbs();
        if (bin()) { infoBar.setVisibility(View.VISIBLE); updateSortLabel(); }   // Recycle bin: "N items" + the sort capsule sit under the tabs

        // a folder opened from here is a new screen (system default transition);
        // if a destination was picked down there, pass it straight back up
        navLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), r -> {
            if (r.getResultCode() == RESULT_GOTO && r.getData() != null) {
                String t = r.getData().getStringExtra(X_GOTO);
                if (t != null) goTo(new File(t), true);
            }
            else if (r.getResultCode() == RESULT_OK && r.getData() != null) { setResult(RESULT_OK, r.getData()); finish(); }
            else if (r.getResultCode() == RESULT_FIRST_USER) { setResult(RESULT_FIRST_USER); finish(); } // picker cancelled
        });

        pickLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), r -> {
            if (r.getResultCode() == RESULT_OK && r.getData() != null) {
                String d = r.getData().getStringExtra(X_PATH);
                if (d != null && !pending.isEmpty()) transfer(new ArrayList<>(pending), new File(d), pendingCut);
            }
        });

        barOk.setOnClickListener(v -> {
            if (pick) { if (cur == null) return; setResult(RESULT_OK, new Intent().putExtra(X_PATH, cur.getPath())); finish(); }
            else if (chatPick) finishChatPick();
        });
        barCancel.setOnClickListener(v -> {
            if (pick) { setResult(RESULT_FIRST_USER); finish(); }
            else if (chatPick) { CHAT_BASKET.clear(); updateBar(); toast("Send list cleared"); }
        });

        // only intercepts back while selecting; otherwise the phone's default back / page animation runs
        selBack = new OnBackPressedCallback(false) {
            @Override public void handleOnBackPressed() { endSel(); }
        };
        getOnBackPressedDispatcher().addCallback(this, selBack);
        // show the last known listing straight away (no spinner), then refresh quietly
        boolean fresh = false, shownCached = false;
        if (paged()) restorePaged();
        else {
            final String ck0 = cacheKey();
            List<FileItem> cached = CACHE.get(ck0);
            if (cached == null && snapCat(cat) && !pick && ck0.equals(snapKey(this, cat))) cached = loadSnap(getApplicationContext(), cat);   // first open after the app started: the list saved last time is on screen at once (no spinner), the real list follows quietly
            if (cached != null) {
                shownCached = true;
                raw = new ArrayList<>(cached);
                tagLoaded = true;
                adapter.setItems(display());
                fitGridPad(rv, adapter);
                Motion.showSoft(empty, adapter.count() == 0);
                progress.setVisibility(View.GONE);
                updateTitle(); updateBar();
                Long madeAt = CACHE_TIME.get(ck0);
                fresh = mediaCat() && !pick && madeAt != null && SystemClock.elapsedRealtime() - madeAt < FRESH_MS;
            }
        }
        if (fresh) { loadedVer = Utils.fsVersion; loadedAt = System.currentTimeMillis(); }   // the list was made a moment ago (Home warm-up / the screen before): no second walk of every file while this screen opens; a change still shows up by itself (MediaStore / file watchers)
        else if (shownCached) h.postDelayed(this::load, PageAnim.settleMs(this));   // the list is already on screen: the check of the disk waits until the page animation is over (a diff / row glide under the sliding page was the "other page" flicker) and the first pictures are in
        else load();
        slideIn();
        if (Utils.USAGE_ACCESS && apps() && !Utils.hasUsageAccess(this) && !Utils.prefs(this).getBoolean("usage_skip", false)) h.postDelayed(() -> askUsage(false), 500);
    }

    @Override protected void onResume() {
        super.onResume();
        h.removeCallbacks(pauseStop);
        if (chatPick) updateBar();   // the send list may have grown in a folder opened from here
        // coming back from a child folder / other app: refresh only if something may have changed (not on every return)
        if (apps() && usageAsked) { usageAsked = false; Utils.resetUsage(); if (Utils.hasUsageAccess(this)) { load(); firstLoad = false; startWatch(); return; } }
        final boolean back = !firstLoad;
        firstLoad = false;
        final View dv = getWindow().getDecorView();
        if (!back) {   // first open: the watchers (binder calls) are set up after the opening slide, not at its first frame
            dv.removeCallbacks(firstWatch);
            dv.postDelayed(firstWatch, PageAnim.settleMs(this));
            return;
        }
        // coming back (a child folder / other screen is sliding out): reload + re-check wait until that animation is over - work during the slide = judder, the list changing under it
        dv.removeCallbacks(backWork);
        dv.postDelayed(backWork, PageAnim.settleMs(this));
    }

    private final Runnable firstWatch = () -> {
        if (isFinishing() || isDestroyed() || !getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return;
        startWatch();
    };

    private final Runnable backWork = () -> {
        if (isFinishing() || isDestroyed() || !getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return;
        if (needsReload()) load();
        startWatch();
        if (!selecting && (grid != savedGrid() || (grid && appliedCols != Utils.gridCols(this)))) { grid = savedGrid(); applyLayout(); invalidateOptionsMenu(); }   // changed in a folder opened from here
    };

    private boolean needsReload() {
        // the app was in Recents / background since this list was made: it stays exactly as it is (no reload, no jump) unless the folder itself really changed
        final boolean away = FilesApp.bgEpoch != loadedEpoch;
        if (away) loadedEpoch = FilesApp.bgEpoch;
        if (apps()) return true;   // v328: an app may have been uninstalled while away (system uninstall screen: the package watcher is already stopped by then) - the card must go; the list comes from the app cache, so it is quick
        if (Utils.fsVersion != loadedVer || bin()) return true;   // the bin also fills from Gallery / other apps: look again every time we come back
        long age = System.currentTimeMillis() - loadedAt;
        if (pathMode()) return cur == null || cur.lastModified() != dirStamp || (!away && age > 60_000);   // entries added / removed while away
        return !away && age > 30_000;
    }

    /** one list adapter with this screen's settings (the Apps / WhatsApp pages each get their own) */
    private FileAdapter makeAdapter() {
        FileAdapter a = new FileAdapter(new FileAdapter.L() {
            @Override public void click(FileItem i) { onClickItem(i); }
            @Override public void headerClick(FileItem i) { sectionClick(i); }
            @Override public boolean longClick(FileItem i) {
                if (i.header != null || i.album || pick || onePick != null || binView) return false;   // a folder opened from the Bin is look-only
                if (chatPick && chatMode != null && !chatCanSel(i)) { toast("files".equals(chatMode) ? "Only files can be selected here" : "Only folders can be selected here"); return true; }
                if (i.pkg != null) { if (selecting) adapter.toggle(i); else { startSel(i); return true; } updateSel(); return true; }   // apps: long press = selection mode (options are behind the 3 dots)
                if (selecting && tagPick < 0 && !bin()) { dragOut(i); return true; }   // 1st long press selected, the 2nd one lifts the files (drag mode)
                startSel(i); return true;
            }
            @Override public void more(FileItem i, View anchor) { showRowMenu(i, anchor); }
        });
        a.showMore = false;   // no 3 dots on rows: long press does everything
        a.noRise = true;   // the first list of every opened screen just appears (childShown lets later changes rise again);   // rebuilt by a light / dark switch: the same rows are there again, they do not rise a second time
        final FileAdapter fa0 = a;
        a.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            @Override public void onChanged() { restoreLater(fa0); childShown(fa0); }
            @Override public void onItemRangeInserted(int s0, int c0) { restoreLater(fa0); childShown(fa0); }
        });
        a.search = !pathMode(); // category screens use the compact 52dp rows
        a.smallDot = !pathMode();   // tag dot: normal size in Device storage (folders), a bit smaller on the category screens
        a.hideNames = "images".equals(cat) || "videos".equals(cat);
        a.roundTiles = !("images".equals(cat) || "videos".equals(cat));   // only the pure Images / Videos screens keep the touching square tiles
        if (pick) {   // Move to / Copy to: files are listed too, faded and not tappable - only folders can be entered
            a.selectable = i -> i.dir;
            a.dim = i -> i.header == null && !i.dir;
        }
        if (onePick != null) {   // shortcut picker: only files (or only pictures) can be chosen
            a.selectable = this::onePickable;
            a.dim = i -> i.header == null && !i.dir && !onePickable(i);
        }
        if (chatPick && chatMode != null) {   // QuickChat asked for files only, or folders only
            a.selectable = this::chatCanSel;
            a.dim = i -> i.header == null && !i.dir && ("folders".equals(chatMode) || (i.pkg == null && !Utils.mimeMatches(i.name, onePickMimes)));
        }
        return a;
    }

    /** side space of the grid: a little air normally; none when the grid holds only pictures / videos - they run edge to edge and touch each other */
    private int gridPad(FileAdapter a) { return !grid || (a != null && a.gallery()) ? 0 : 6; }
    private int gridPadTop(FileAdapter a) { return !grid || (a != null && a.gallery()) ? 0 : 4; }

    /** after the items changed: pictures-only grid <-> mixed grid switches the side space (headings are told to re-read it) */
    private void fitGridPad(final RecyclerView r, final FileAdapter a) {
        if (r == null || a == null) return;
        float d = getResources().getDisplayMetrics().density;
        int side = Math.round(gridPad(a) * d), top = Math.round(gridPadTop(a) * d);
        if (r.getPaddingLeft() == side && r.getPaddingTop() == top && r.getPaddingRight() == side) return;
        r.setPadding(side, top, side, r.getPaddingBottom());
        r.post(() -> a.notifyItemRangeChanged(0, a.getItemCount(), "pad"));
    }

    private void applyLayout() {
        if (paged()) { applyPaged(); return; }
        final Runnable keep = Motion.keepPlace(rv);   // list <-> grid: the same row stays at the top (a new layout manager starts at the top)
        adapter.grid = grid; adapter.sortHint = curSort() == 3 ? 0 : curSort();
        rv.setLayoutManager(newLayoutManager(adapter));
        rv.swapAdapter(adapter, true);   // (same adapter: the row pool - with the other layout's rows already warmed - is kept; setAdapter threw it away)
        float d = getResources().getDisplayMetrics().density;
        rv.setPadding(Math.round(gridPad(adapter) * d), Math.round(gridPadTop(adapter) * d), Math.round(gridPad(adapter) * d), rv.getPaddingBottom());
        rv.setHasFixedSize(true);
        rv.setItemViewCacheSize(24);
        rv.getRecycledViewPool().setMaxRecycledViews(0, 48);
        rv.getRecycledViewPool().setMaxRecycledViews(1, 64);
        rv.setItemAnimator(new SlideInAnimator());   // new files / folders slide in from the left
        rv.setItemViewCacheSize(grid ? 32 : 24);
        keep.run();
    }

    private RecyclerView.LayoutManager newLayoutManager(final FileAdapter a) {
        // wide screens / tablets / landscape: more grid columns, and the list flows into two columns
        final boolean m3 = "images".equals(cat) || "videos".equals(cat) || "audio".equals(cat);
        final int span = grid ? Utils.gridCols(this) : Utils.listCols(this);   // every grid: 4 columns
        appliedCols = Utils.gridCols(this);
        if (span == 1) return new SafeLinearManager(this);
        GridLayoutManager gm = new SafeGridManager(this, span);
        gm.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override public int getSpanSize(int pos) { return pos < a.items.size() && a.items.get(pos).header != null ? span : 1; }
        });
        return gm;
    }

    // ---------------- loading ----------------
    private String cacheKey() { return cacheKey(appTab); }
    private String cacheKey(int at) { return key(this, mode, cat, cur == null ? "" : cur.getPath(), pick, at, appLarge, appGames, appUnused) + (perFolder() ? "|f" + curSort() + curRev() : ""); }
    /** one place builds the key: the screen and the background warm-up (warmCats) must agree on it exactly */
    private static String key(Context c, String mode, String cat, String curPath, boolean pick, int at, boolean large, boolean games, boolean unused) {
        return mode + "|" + cat + "|" + curPath + "|" + Utils.prefs(c).getInt("sort", 0) + Utils.prefs(c).getBoolean("sort_rev", false) + "|" + pick + "|" + at + large + games + unused;
    }

    /** a folder opened from a folder: no system page transition, the bars stay still, only the content (and the heading text) comes in from the right. Going back uses the phone's own back animation. */
    /** a folder opened from a folder: the list only fades in very quickly - nothing moves or scales, so no text shifts */
    private void slideIn() {
        if (rv == null) return;
        rv.animate().cancel();
        rv.setAlpha(1f);   // no fade of the whole list any more: the file / folder rows rise from below by themselves (FileAdapter.setItems -> Motion.riseRows)
    }

    /** background refresh: spinner only when there is nothing on screen yet; otherwise a smooth diff */
    private final java.util.concurrent.atomic.AtomicBoolean loadQueued = new java.util.concurrent.atomic.AtomicBoolean();
    private volatile String loadKey;
    private void load() {
        loadedVer = Utils.fsVersion; loadedAt = System.currentTimeMillis(); loadedEpoch = FilesApp.bgEpoch;
        if (pathMode() && cur != null) dirStamp = cur.lastModified();
        if (paged()) { loadPaged(); return; }
        loadKey = cacheKey();
        final boolean quiet = !adapter.items.isEmpty();   // a list is on screen already: this walk is only a check, it must not fight with the pictures that are being loaded
        final List<FileItem> shown = raw;                 // what that list was made from (never changed in place: only replaced) - compared on the helper thread
        if (adapter.items.isEmpty()) { Motion.showSoft(empty, false); Motion.showSoft(progress, true); quickFirstPage(); }
        if (!loadQueued.compareAndSet(false, true)) return;   // a listing is already waiting for its turn and will read the newest state: a burst of file events no longer queues one folder scan each
        ex.execute(() -> {
            loadQueued.set(false);
            final String key = loadKey;
            final List<FileItem> l = query(quiet);
            boolean s0 = false;
            if (quiet && mediaCat() && !pick) { try { s0 = FileAdapter.sameList(shown, l); } catch (Throwable ignored) { } }   // nothing changed = the usual case: found out here, not on the UI thread
            final boolean same = s0;
            final int[] tries = {0};
            final Runnable[] apply = new Runnable[1];
            apply[0] = () -> {
                if (isFinishing() || isDestroyed()) return;
                // the list is moving (finger / fling): a changed listing waits until it stops - a diff of thousands of rows in the middle of a scroll is a dropped frame (at most ~6 s)
                if (quiet && !adapter.items.isEmpty() && tries[0]++ < 24 && (rv.getScrollState() != RecyclerView.SCROLL_STATE_IDLE || Utils.userBusy(300))) { h.postDelayed(apply[0], 250); return; }
                if (same && raw == shown) {   // nothing changed: no rows are made, compared or redrawn
                    CACHE_TIME.put(key, SystemClock.elapsedRealtime());
                    tagLoaded = true;
                    progress.setVisibility(View.GONE);
                    adapter.refreshTags();
                    return;
                }
                fullShown = true;
                CACHE.put(key, new ArrayList<>(l));
                CACHE_TIME.put(key, SystemClock.elapsedRealtime());
                if (snapCat(cat) && !pick && key.equals(snapKey(BrowserActivity.this, cat))) saveSnap(getApplicationContext(), cat, l);
                tagLoaded = true;
                progress.setVisibility(View.GONE);
                raw = l;
                buildTagChips();
                List<FileItem> d = display();
                if (adapter.items.isEmpty()) adapter.setItems(d); else adapter.update(d);
                fitGridPad(rv, adapter);
                adapter.refreshTags();   // tags changed elsewhere (another screen / viewer): repaint the dots
                Motion.showSoft(empty, adapter.count() == 0);
                updateTitle();
                updateBar();
                invalidateOptionsMenu();
                if (pathMode()) fillCounts(l);
            };
            h.post(apply[0]);
        });
    }

    private volatile boolean fullShown;   // the complete list is on screen: a late first page must not replace it
    /** nothing saved to show yet (first start): the newest 120 files are read first and shown at once, the complete list replaces them when it is ready */
    private void quickFirstPage() {
        if (!"docs".equals(cat) || pick) return;
        fullShown = false;
        ex.execute(() -> {
            final List<FileItem> q = new ArrayList<>();
            try {
                Bundle b = new Bundle();
                b.putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, Utils.docSelection());
                b.putString(android.content.ContentResolver.QUERY_ARG_SQL_SORT_ORDER, MediaStore.MediaColumns.DATE_MODIFIED + " DESC");
                b.putInt(android.content.ContentResolver.QUERY_ARG_LIMIT, 120);
                try (Cursor c = getContentResolver().query(MediaStore.Files.getContentUri("external"),
                        new String[]{MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED}, b, null)) {
                    while (c != null && c.moveToNext()) {
                        String p = c.getString(0);
                        if (p == null || Utils.inBinFolder(p)) continue;
                        File f = new File(p);
                        if (f.exists()) q.add(FileItem.file(f, c.getLong(1), c.getLong(2) * 1000));
                    }
                }
            } catch (Throwable t) { Utils.log(t); return; }
            if (q.isEmpty()) return;
            h.post(() -> {
                if (isFinishing() || isDestroyed() || fullShown || !adapter.items.isEmpty()) return;
                raw = q; tagLoaded = true;
                progress.setVisibility(View.GONE);
                adapter.setItems(display());
                fitGridPad(rv, adapter);
                Motion.showSoft(empty, false);
                updateTitle(); updateBar();
            });
        });
    }

    /** "N items" of the folders: counted one by one in the background, then the rows repaint once (the screen never waits for it) */
    private volatile int countGen;   // a newer listing (or leaving the screen) stops the counting of the older one
    private void fillCounts(final List<FileItem> l) {
        final int myGen = ++countGen;
        Thread t = new Thread(() -> {   // own thread: a new listing never waits behind the counting
            boolean any = false, counted = false;
            for (FileItem i : l) { if (isDestroyed() || myGen != countGen) return; if (i.dir && !i.counted) { if (i.fillCount()) any = true; counted = true; } }
            if (counted) FileItem.saveCounts(getApplicationContext());
            if (!any) return;   // every remembered number was still right: nothing is repainted
            h.post(() -> { if (!isFinishing() && !isDestroyed() && raw == l) adapter.notifyItemRangeChanged(0, adapter.getItemCount()); });
        }, "fm-counts");
        t.start();
    }

    // ---------------- category screens: folder tabs, date headers, app tabs ----------------
    private boolean mediaCat() { return "images".equals(cat) || "videos".equals(cat) || "audio".equals(cat) || "docs".equals(cat) || "downloads".equals(cat); }

    private boolean paged() { return "apps".equals(cat) || wa() || bin(); }

    private static final String[] APP_TABS = {"Installed apps", "System apps", "App install files (APK)"};
    private static final String[] WA_TABS = {"All", "Photos", "Videos", "Audio", "Documents", "Other"};
    private static final String[] BIN_TABS = {"All", "Photos", "Videos", "Audio", "Documents", "APKs", "Archives", "Other"};   // Recycle bin: first capsule is "All" (the search screen calls it "Recent")
    private ViewPager2 vp;
    private int[] tabOrd, tabInv;   // pager position <-> page (the tabs can be re-ordered with a long press)
    private String tabKey = "apps";
    private FileAdapter[] pAd;                                           // Apps / WhatsApp: one page (and one adapter) per tab
    private final SparseArray<RecyclerView> pViews = new SparseArray<>();   // the pages that currently have a view
    private final SparseArray<View[]> pChrome = new SparseArray<>();        // per page: {empty message, spinner}
    private final RecyclerView.RecycledViewPool pool = new RecyclerView.RecycledViewPool();   // rows are shared between the pages
    private final List<List<FileItem>> pRaw = new ArrayList<>();         // apps: what each tab listed last (null = never loaded)
    private boolean[] pDirty;
    private int[] pGen;
    private int page;
    private boolean waLoaded;

    private void setupTabs() {
        if (!paged()) return;
        final String[] names = wa() ? WA_TABS : bin() ? BIN_TABS : APP_TABS;
        tabKey = wa() ? "wa" : bin() ? "bin" : "apps";
        tabOrd = Reorder.perm(this, tabKey, names); tabInv = Reorder.inverse(tabOrd);
        progress.setVisibility(View.GONE);   // every page has its own spinner / empty message
        tabs.setBackgroundColor(barNow);
        tabs.setVisibility(View.VISIBLE);
        if ("apps".equals(cat)) {
            tabsLine.setVisibility(View.VISIBLE); appChips.setVisibility(View.VISIBLE);
            ChipGroup g = findViewById(R.id.app_chip_group);
            g.addView(filterChip("Large apps", on -> { appLarge = on; reloadClean(); }));
            // apps (not system apps) that were not opened for 3 months: needs Usage access
            final Chip uc = (Chip) getLayoutInflater().inflate(R.layout.chip_filter, g, false);
            uc.setText("Unused");
            final boolean[] mute = {false};
            uc.setOnCheckedChangeListener((b, on) -> {
                if (mute[0]) return;
                if (on && !freshUsage()) { mute[0] = true; b.setChecked(false); mute[0] = false; askUsage(true); return; }
                appUnused = on; reloadClean();
            });
            if (Utils.USAGE_ACCESS) g.addView(uc);   // (Play build: no Usage-access permission, so no "Unused" filter)
            g.addView(filterChip("Games", on -> { appGames = on; reloadClean(); }));
            Reorder.chips(this, g, "appchips", "Filter order");
        } else setupWaTabs();
        int n = names.length;
        pAd = new FileAdapter[n]; pDirty = new boolean[n]; pGen = new int[n];
        for (int i = 0; i < n; i++) { pAd[i] = makeAdapter(); if (apps()) pAd[i].showMore = i < 2; pRaw.add(null); pDirty[i] = true; }   // apps: 3 dots on every row
        adapter = pAd[0];
        // swipe between the tabs: a real pager (like the search categories), one page per tab, the tabs follow the finger
        vp = findViewById(R.id.vp);
        vp.setVisibility(View.VISIBLE);
        rv.setVisibility(View.GONE); findViewById(R.id.fast).setVisibility(View.GONE);
        vp.setAdapter(new PageAdapter());
        vp.setOffscreenPageLimit(1);
        Motion.tuneSwipe(vp);   // the page follows the finger sooner
        vp.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override public void onPageSelected(int pos) { onPage(tabOrd[pos]); }
            @Override public void onPageScrollStateChanged(int st) { vpState = st; if (st == ViewPager2.SCROLL_STATE_IDLE) vpSettledAt = android.os.SystemClock.uptimeMillis(); }
        });
        new TabLayoutMediator(tabs, vp, (t, pos) -> t.setText(names[tabOrd[pos]])).attach();
        Motion.jumpTabsSettled(tabs, vp, pos -> prepareJump(tabOrd[pos]));   // first -> last capsule: the capsule glides first, the page changes behind a fade (no flying through the pages in between)
        Reorder.tabs(this, tabs, tabKey, "Tab order", names, tabOrd);
        if (tabOrd[0] != 0 && !(restoreSt != null && restorePage >= 0)) vp.post(() -> { if (!isFinishing()) onPage(tabOrd[0]); });   // the first tab is not the first page any more
    }

    /** one page per tab: a list with its own fast scroller, empty message and spinner */
    private class PageAdapter extends RecyclerView.Adapter<PageAdapter.VH> {
        class VH extends RecyclerView.ViewHolder {
            final RecyclerView r; final TextView empty; final View prog; int pos = -1;
            VH(FrameLayout f, RecyclerView r, TextView e, View p) { super(f); this.r = r; empty = e; prog = p; }
        }
        @NonNull @Override public VH onCreateViewHolder(@NonNull ViewGroup parent, int t) {
            Context c = parent.getContext();
            float d = c.getResources().getDisplayMetrics().density;
            FrameLayout f = new FrameLayout(c);
            f.setLayoutParams(new ViewGroup.LayoutParams(-1, -1));
            RecyclerView r = new RecyclerView(c);
            r.setClipToPadding(false); r.setHasFixedSize(true);
            DragSelect.attach(r, (a2, i2) -> { a2.toggle(i2); updateSel(); });
            r.setRecycledViewPool(pool);
            r.setItemViewCacheSize(24);
            r.setItemAnimator(new SlideInAnimator());
            FastScroller fs = new FastScroller(c);
            f.addView(r, new FrameLayout.LayoutParams(-1, -1));
            f.addView(fs, new FrameLayout.LayoutParams(-1, -1));
            fs.attach(r);
            TextView e = new TextView(c);
            e.setText("Nothing here"); e.setTextSize(16); e.setGravity(Gravity.CENTER);
            e.setCompoundDrawablePadding((int) (12 * d));
            e.setCompoundDrawablesWithIntrinsicBounds(0, R.drawable.ic_empty, 0, 0);
            e.setTextColor(MaterialColors.getColor(c, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF666666));
            e.setVisibility(View.GONE);
            FrameLayout.LayoutParams elp = new FrameLayout.LayoutParams(-2, -2); elp.gravity = Gravity.CENTER;
            f.addView(e, elp);
            com.google.android.material.progressindicator.CircularProgressIndicator pr = new com.google.android.material.progressindicator.CircularProgressIndicator(c);
            pr.setIndeterminate(true);
            FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(-2, -2); plp.gravity = Gravity.CENTER;
            f.addView(pr, plp);
            return new VH(f, r, e, pr);
        }
        @Override public void onBindViewHolder(@NonNull VH h2, int dpos) {
            final int pos = tabOrd == null ? dpos : tabOrd[dpos];   // the page shown at this position
            if (h2.pos >= 0 && pViews.get(h2.pos) == h2.r) { pViews.remove(h2.pos); pChrome.remove(h2.pos); }
            h2.pos = pos; pViews.put(pos, h2.r); pChrome.put(pos, new View[]{h2.empty, h2.prog});
            layoutPage(h2.r, pAd[pos]);
            updatePageState(pos);
        }
        @Override public void onViewRecycled(@NonNull VH h2) {
            if (h2.pos >= 0 && pViews.get(h2.pos) == h2.r) { pViews.remove(h2.pos); pChrome.remove(h2.pos); }
            h2.pos = -1;
        }
        @Override public int getItemCount() { return pAd.length; }
    }

    private int vpState = ViewPager2.SCROLL_STATE_IDLE;   // the pager of the tabs: being dragged / settling / at rest
    private long vpSettledAt;
    private Runnable settleTask;
    private final java.util.WeakHashMap<RecyclerView, String> laySig = new java.util.WeakHashMap<>();   // how each page list was last laid out (layoutPage skips a page that is already right)
    private final Runnable settleTick = new Runnable() {
        @Override public void run() {
            if (isFinishing() || isDestroyed() || settleTask == null) return;
            if (vpState != ViewPager2.SCROLL_STATE_IDLE) { h.postDelayed(this, 80); return; }
            Runnable t = settleTask; settleTask = null;
            t.run();
        }
    };
    /** runs r when the pager is at rest: a menu rebuild / title change in the middle of a page slide is a dropped frame (the same calls, a moment later) */
    private void afterSettle(Runnable r) {
        settleTask = r;
        h.removeCallbacks(settleTick);
        h.postDelayed(settleTick, 140);
    }


    private void layoutPage(RecyclerView r, FileAdapter a) {
        a.grid = grid;
        float d = getResources().getDisplayMetrics().density;
        int side = Math.round(gridPad(a) * d), top = Math.round(gridPadTop(a) * d);
        int span = grid ? Utils.gridCols(this) : Utils.listCols(this);
        // a page that is bound again and is already laid out like this keeps its rows (before: they were thrown away and ~30 inflated inside the frame of the page change)
        String sig = System.identityHashCode(a) + "|" + grid + "|" + span + "|" + side + "|" + top;
        if (r.getAdapter() == a && r.getLayoutManager() != null && sig.equals(laySig.get(r))) return;
        laySig.put(r, sig);
        final Runnable keep = r.getAdapter() == a ? Motion.keepPlace(r) : null;   // the same page laid out again (list <-> grid): it stays on the same row
        r.setLayoutManager(newLayoutManager(a));
        r.setPadding(side, top, side, (int) (104 * d));
        r.setAdapter(null); r.setAdapter(a);   // rows are re-created for the new layout
        if (keep != null) keep.run();
    }

    private void applyPaged() {
        int sortHint = curSort() == 3 ? 0 : curSort();
        for (FileAdapter a : pAd) { a.grid = grid; a.sortHint = sortHint; }
        // only the page on screen is rebuilt now; the pages beside it follow one by one a moment later (all of them in one frame = the stutter)
        h.removeCallbacksAndMessages(relayoutTok);
        final androidx.recyclerview.widget.RecyclerView cur = pViews.get(page);
        if (cur != null) layoutPage(cur, pAd[page]);
        for (int k = 0; k < pViews.size(); k++) {
            final int pg = pViews.keyAt(k);
            if (pg == page) continue;
            long delay = 180L * Math.abs(tabInv[pg] - tabInv[page]) + (tabInv[pg] > tabInv[page] ? 90 : 0);
            h.postAtTime(() -> { androidx.recyclerview.widget.RecyclerView r = pViews.get(pg); if (r != null && !isFinishing()) layoutPage(r, pAd[pg]); },
                    relayoutTok, android.os.SystemClock.uptimeMillis() + delay);
        }
    }
    private final Object relayoutTok = new Object();

    /** empty message / spinner of one page: spinner until that page was listed once, message when it is empty */
    private void updatePageState(int p) {
        View[] c = pChrome.get(p);
        if (c == null) return;
        boolean loaded = wa() || bin() ? waLoaded : pRaw.get(p) != null;
        boolean none = pAd[p].count() == 0;
        c[0].setVisibility(loaded && none ? View.VISIBLE : View.GONE);
        c[1].setVisibility(loaded ? View.GONE : View.VISIBLE);
    }
    private void updateAllPageStates() { for (int k = 0; k < pChrome.size(); k++) updatePageState(pChrome.keyAt(k)); }
    private RecyclerView curRv() { return paged() ? pViews.get(page) : rv; }

    /** a far capsule was tapped: the target page's first pictures (bin / WhatsApp) or its app list is made ready during the capsule's glide */
    private void prepareJump(int p) {
        if (p < 0 || p >= pAd.length) return;
        if (wa() || bin()) return;
        // apps: the target tab and the tabs beside it are listed now (their rows are set only after the slide has landed)
        int d = tabInv == null ? p : tabInv[p];
        int[] order = tabOrd == null ? new int[]{p, p + 1, p - 1} : new int[]{p, d + 1 < tabOrd.length ? tabOrd[d + 1] : -1, d > 0 ? tabOrd[d - 1] : -1};
        for (int q : order) {
            if (q < 0 || q >= pAd.length) continue;
            if (pRaw.get(q) == null || pDirty[q]) loadAppsPage(q);
        }
    }

    private void onPage(int pos) {
        if (pos == page) return;
        if (selecting) endSel();   // clears the ticks of the page we leave
        page = pos; adapter = pAd[pos];
        if (wa()) tabType = pos - 1;
        else if (bin()) { /* the page index is the filter */ }
        else {
            appTab = pos;
            appChips.setVisibility(pos == 2 ? View.GONE : View.VISIBLE);
            ensureApps();   // the neighbours of the new page are listed ahead, so the next swipe already shows them
        }
        afterSettle(() -> { updateTitle(); invalidateOptionsMenu(); });   // (not in the middle of the slide)
    }

    /** last known lists first (instant), the fresh listing follows quietly */
    private void restorePaged() {
        if (wa() || bin()) {
            List<FileItem> c = CACHE.get(cacheKey());
            if (c == null && bin()) c = Utils.lastBin;   // listed at app start: the Bin opens filled, never with a spinner
            if (c != null) { raw = new ArrayList<>(c); waLoaded = true; if (bin()) applyBin(); else applyWa(); }
        } else {
            for (int p = 0; p < pAd.length; p++) {
                List<FileItem> c = CACHE.get(cacheKey(p));
                if (c != null) { pRaw.set(p, new ArrayList<>(c)); pAd[p].setItems(appShown(new ArrayList<>(c))); }
            }
        }
    }

    private List<FileItem> pendingBin;   // a fresh Bin listing that arrived while files were ticked: shown when the selection ends

    private void loadPaged() {
        if (!wa() && !bin()) { for (int p = 0; p < pDirty.length; p++) pDirty[p] = true; ensureApps(); return; }
        final String key = cacheKey();
        ex.execute(() -> {
            final List<FileItem> l = new ArrayList<>();
            try { if (bin()) l.addAll(Utils.binItems(this)); else whatsapp(l); } catch (Exception ignored) { Utils.log(ignored); }
            h.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                CACHE.put(key, new ArrayList<>(l));
                raw = l; waLoaded = true;
                if (bin()) applyBin(); else applyWa();
                updateTitle(); invalidateOptionsMenu();
            });
        });
    }

    /** Recycle bin: one page per capsule tab (All, Photos, Videos ...), always the newest deleted file on top */
    private List<FileItem> binDisplay(int tabIdx, List<FileItem> src) {
        List<FileItem> o = new ArrayList<>();
        for (FileItem i : src) {
            if (tabIdx >= 0 && SearchActivity.tabOf(i.name, i.dir) != tabIdx) continue;
            if (!binQuery.isEmpty() && !i.name.toLowerCase(Locale.ROOT).contains(binQuery)) continue;
            o.add(i);
        }
        final int by = binSortIdx();
        final boolean rev = binSortRev();
        Collections.sort(o, (x, y) -> {
            int r;
            if (by == 0) r = x.name.compareToIgnoreCase(y.name);               // File name: A to Z
            else if (by == 2) r = Utils.ext(x.name).compareToIgnoreCase(Utils.ext(y.name));   // Type: by extension, A to Z
            else if (by == 3) r = Long.compare(y.size, x.size);                // Size: biggest first
            else r = Long.compare(y.deleted, x.deleted);                       // Time to deletion: most time left (newest deleted) first
            if (r == 0) r = by == 0 ? Long.compare(y.deleted, x.deleted) : x.name.compareToIgnoreCase(y.name);
            return rev ? -r : r;
        });
        return o;
    }

    private static final String[] BIN_SORT = {"File name", "Time to deletion", "Type", "Size"};
    private int binSortIdx() { int i = Utils.prefs(this).getInt("bin_sort2", 1); return i >= 0 && i < BIN_SORT.length ? i : 1; }   // default: Time to deletion
    private boolean binSortRev() { return Utils.prefs(this).getBoolean("bin_sort2_rev", false); }
    /** the filter capsule under the tabs ("down-arrow  Time to deletion  v"): File name / Time to deletion / Type / Size, the chosen row shows an arrow (down = normal, up = reversed) */
    private void showBinSort(View anchor) {
        Sheets.sortPopup(this, anchor, BIN_SORT, binSortIdx(), binSortRev(), (idx, rev) -> {
            Utils.prefs(this).edit().putInt("bin_sort2", idx).putBoolean("bin_sort2_rev", rev).apply();
            updateSortLabel();
            h.postDelayed(() -> {   // the arrow finishes flipping first, then the list re-sorts
                if (isFinishing() || isDestroyed() || raw == null) return;
                applyBin();
                RecyclerView cr = curRv();
                if (cr != null) cr.scrollToPosition(0);
            }, 190);
        });
    }
    private void applyBin() {
        for (int i = 0; i < pAd.length; i++) {
            List<FileItem> d = binDisplay(i - 1, raw);
            if (pAd[i].items.isEmpty()) pAd[i].setItems(d); else pAd[i].update(d);
        }
        updateAllPageStates();
        updateCount();
    }

    /** WhatsApp: one pass built all tab lists; every page gets its own */
    private void applyWa() {
        for (int i = 0; i < pAd.length; i++) {
            List<FileItem> d = waDisplay(i - 1, raw);
            if (pAd[i].items.isEmpty()) pAd[i].setItems(d); else pAd[i].update(d);
            pAd[i].refreshTags();
        }
        for (int k = 0; k < pViews.size(); k++) fitGridPad(pViews.valueAt(k), pAd[pViews.keyAt(k)]);
        updateAllPageStates();
    }

    /** Apps: lists the current tab first, then the tabs next to it (only those never listed or changed since) */
    private void ensureApps() {
        int dp0 = tabInv == null ? page : tabInv[page];   // neighbours as the tabs are shown
        int[] order = tabOrd == null ? new int[]{page, page + 1, page - 1}
                : new int[]{page, dp0 + 1 < tabOrd.length ? tabOrd[dp0 + 1] : -1, dp0 > 0 ? tabOrd[dp0 - 1] : -1};
        for (int p : order) {
            if (p < 0 || p >= pAd.length) continue;
            if (pRaw.get(p) == null || pDirty[p]) loadAppsPage(p);
        }
    }

    private void loadAppsPage(final int p) {
        final boolean large = appLarge, games = appGames, unused = appUnused;
        final int g = ++pGen[p];
        pDirty[p] = false;
        ex.execute(() -> {
            // names + icons first (on screen at once); the real sizes follow as a second step and only repaint what changed
            final boolean quick = !large && !unused && p < 2;
            final boolean[] est = {false};
            final List<FileItem> l = new ArrayList<>();
            try { apps(l, p, large, games, unused, quick, est); } catch (Exception ignored) { Utils.log(ignored); }
            h.post(() -> showApps(p, g, large, games, unused, l));
            if (est[0]) ex.execute(() -> {
                if (isFinishing() || isDestroyed() || g != pGen[p]) return;   // a newer listing is on its way
                final List<FileItem> e = new ArrayList<>();
                try { apps(e, p, large, games, unused, false, null); } catch (Exception ignored) { Utils.log(ignored); }
                h.post(() -> showApps(p, g, large, games, unused, e));
            });
        });
    }

    private void showApps(int p, int g, boolean large, boolean games, boolean unused, List<FileItem> l) {
        if (isFinishing() || isDestroyed() || g != pGen[p] || large != appLarge || games != appGames || unused != appUnused) return;   // a newer listing is on its way
        if (p != page && vp != null) {   // a page beside the one on screen gets its rows only when the slide has landed (inflating them in the middle of it = the stutter)
            long rest = vpSettledAt + 100 - android.os.SystemClock.uptimeMillis();
            if (vpState != ViewPager2.SCROLL_STATE_IDLE || rest > 0) {
                final int fp = p, fg = g; final boolean fl = large, fgm = games, fu = unused; final List<FileItem> fl2 = l;
                h.postDelayed(() -> showApps(fp, fg, fl, fgm, fu, fl2), 80);   // (one fixed step: the quick and the exact listing of a tab keep their order)
                return;
            }
        }
        CACHE.put(cacheKey(p), new ArrayList<>(l));
        pRaw.set(p, l);
        FileAdapter a = pAd[p];
        List<FileItem> shown = appShown(l);
        if (a.items.isEmpty()) a.setItems(shown); else a.update(shown);
        if (topPages.remove(p)) toTop(p);   // the list of a just-applied filter starts from the top
        a.refreshTags();
        updatePageState(p);
        if (p == page) { updateTitle(); invalidateOptionsMenu(); }
    }

    // ---------------- WhatsApp: All / Photos / Videos / Audio / Documents / Other, pill style, swipe between ----------------
    private void setupWaTabs() {
        float d = getResources().getDisplayMetrics().density;
        tabsLine.setVisibility(View.GONE);
        tabs.setVisibility(View.VISIBLE);
        tabs.setBackgroundColor(barNow);
        tabs.setPadding((int) (10 * d), (int) (4 * d), (int) (10 * d), (int) (6 * d));
        tabs.setClipToPadding(false);
        tabs.getLayoutParams().height = (int) (58 * d);
        tabs.setTabRippleColor(android.content.res.ColorStateList.valueOf(android.graphics.Color.TRANSPARENT));
        int on = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnPrimary, 0xFFFFFFFF);
        int off = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF666666);
        tabs.setTabTextColors(off, on);
        android.graphics.drawable.GradientDrawable pill = new android.graphics.drawable.GradientDrawable();
        pill.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        pill.setCornerRadius(100 * d);
        pill.setColor(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, 0xFF222222));
        tabs.setSelectedTabIndicator(new android.graphics.drawable.InsetDrawable(pill, (int) (2 * d), (int) (4 * d), (int) (2 * d), (int) (4 * d)));
        tabs.setSelectedTabIndicatorGravity(TabLayout.INDICATOR_GRAVITY_STRETCH);
        tabs.setTabIndicatorFullWidth(true);
        tabs.setTabIndicatorAnimationMode(TabLayout.INDICATOR_ANIMATION_MODE_ELASTIC);
    }

    private List<List<FileItem>> waLists;
    private List<FileItem> waSrc;
    private String waQuery = "", waKeyQ = "";
    private List<FileItem> waDisplay(int type, List<FileItem> src) {
        if (waLists == null || waSrc != src || !waQuery.equals(waKeyQ)) {
            List<FileItem> base = src;
            if (!waQuery.isEmpty()) {
                base = new ArrayList<>();
                for (FileItem i : src) if (i.name.toLowerCase(Locale.ROOT).contains(waQuery)) base.add(i);
            }
            waLists = waBuild(base); waSrc = src; waKeyQ = waQuery;
        }
        return new ArrayList<>(waLists.get(type + 1));
    }
    /** one pass over the files builds all 6 tab lists (with day headers), so swiping never has to compute anything */
    private List<List<FileItem>> waBuild(List<FileItem> src) {
        List<List<FileItem>> r = new ArrayList<>();
        for (int i = 0; i < 6; i++) r.add(new ArrayList<FileItem>());
        long[] lastDay = new long[6]; Arrays.fill(lastDay, Long.MIN_VALUE);
        HashMap<Long, String> names = new HashMap<>();
        TimeZone tz = TimeZone.getDefault();
        for (FileItem i : src) {
            long day = (i.date + tz.getOffset(i.date)) / Utils.DAY;
            String sec = names.get(day);
            if (sec == null) { sec = section(i.date); names.put(day, sec); }
            int c = Utils.catOf(i.name, false);
            for (int k : new int[]{0, c + 1}) {
                if (lastDay[k] != day) { r.get(k).add(FileItem.header(sec)); lastDay[k] = day; }
                r.get(k).add(i);
            }
        }
        return r;
    }

    private void whatsapp(List<FileItem> out) {
        File ext = Environment.getExternalStorageDirectory();
        String[] roots = {
                "Android/media/com.whatsapp/WhatsApp/Media", "WhatsApp/Media",
                "Android/media/com.whatsapp.w4b/WhatsApp Business/Media", "WhatsApp Business/Media"};
        for (String r : roots) {
            File d = new File(ext, r);
            if (d.isDirectory()) downloads(d, out, 1);
        }
        Collections.sort(out, (a, b) -> Long.compare(b.date, a.date));
    }

    private interface OnCb { void on(boolean b); }
    private Chip filterChip(String text, final OnCb cb) {
        Chip c = (Chip) getLayoutInflater().inflate(R.layout.chip_filter, (ViewGroup) findViewById(R.id.app_chip_group), false);
        c.setText(text);
        c.setOnCheckedChangeListener((b, on) -> cb.on(on));
        return c;
    }
    /** a different filter on the apps screen: every tab starts from its last known list for that filter, then lists again */
    private void reloadClean() {
        if (selecting) endSel();
        for (int p = 0; p < pAd.length; p++) {
            pGen[p]++; pDirty[p] = true;
            List<FileItem> c = CACHE.get(cacheKey(p));
            pRaw.set(p, c == null ? null : new ArrayList<>(c));
            pAd[p].setItems(c == null ? new ArrayList<FileItem>() : appShown(new ArrayList<>(c)));
        }
        updateAllPageStates();
        ensureApps();
        updateTitle();
        // a filter was applied: every tab starts from the top (now, and again when the exact list of that tab arrives)
        for (int p = 0; p < pAd.length; p++) { topPages.add(p); toTop(p); }
    }
    private final java.util.Set<Integer> topPages = new java.util.HashSet<>();
    private void toTop(int p) {
        try { RecyclerView r = pViews.get(p); if (r != null) { r.stopScroll(); r.scrollToPosition(0); } } catch (Throwable t) { Utils.log(t); }
    }

    private void openAlbum(FileItem a) {
        boolean all = a.file.getPath().equals("/.all");
        startActivity(new Intent(this, BrowserActivity.class).putExtra(X_MODE, mode).putExtra(X_CAT, cat)
                .putExtra(X_TITLE, a.name).putExtra("album", all ? "" : a.file.getPath()));
    }

    /** albums / folders with the newest photo or video as preview */
    private List<FileItem> albums(List<FileItem> src) {
        LinkedHashMap<String, FileItem> m = new LinkedHashMap<>();
        for (FileItem i : src) {
            String par = i.file.getParent();
            if (par == null) continue;
            FileItem a = m.get(par);
            boolean vis = Utils.isImage(i.name) || Utils.isVideo(i.name);
            if (a == null) {
                a = new FileItem();
                a.album = true; a.dir = true; a.file = new File(par); a.name = a.file.getName(); a.date = i.date;
                m.put(par, a);
            }
            if (a.cover == null && vis) a.cover = i.file;
            a.count++;
        }
        List<FileItem> out = new ArrayList<>(m.values());
        for (FileItem a : out) a.subOverride = a.count + (a.count == 1 ? " item" : " items");
        if (!out.isEmpty()) {
            FileItem all = new FileItem();
            all.album = true; all.dir = true; all.file = new File("/.all");
            all.name = "All " + (title == null ? "files" : title.toLowerCase(Locale.ROOT));
            all.count = src.size(); all.date = src.get(0).date;
            all.subOverride = all.count + (all.count == 1 ? " item" : " items");
            for (FileItem i : src) if (Utils.isImage(i.name) || Utils.isVideo(i.name)) { all.cover = i.file; break; }
            out.add(0, all);
        }
        return out;
    }

    private static String section(long ms) {
        Calendar t = Calendar.getInstance();
        t.set(Calendar.HOUR_OF_DAY, 0); t.set(Calendar.MINUTE, 0); t.set(Calendar.SECOND, 0); t.set(Calendar.MILLISECOND, 0);
        long today = t.getTimeInMillis();
        if (ms >= today) return "Today";
        if (ms >= today - Utils.DAY) return "Yesterday";
        Calendar a = Calendar.getInstance(), b = Calendar.getInstance(); b.setTimeInMillis(ms);
        String pat = a.get(Calendar.YEAR) == b.get(Calendar.YEAR) ? "EEE, d MMM" : "EEE, d MMM yyyy";
        return new java.text.SimpleDateFormat(pat, Locale.getDefault()).format(new Date(ms));
    }

    /** Photos / Videos opened from one of the folder cards (All images, WhatsApp Images, Screenshots ...) */
    private boolean inMediaAlbum() { return album != null && ("images".equals(cat) || "videos".equals(cat)); }

    /** what the list shows: the folder tab applied, with "Today / Yesterday / ..." header rows (media screens only) */
    private List<FileItem> display() { return displayFor(tabFolder, raw); }
    private List<FileItem> displayFor(String folder, List<FileItem> src) {
        if (bin()) return binDisplay(page - 1, src);
        if (wa()) return waDisplay(tabType, src);
        if ("tagged".equals(cat)) {
            if (tagFilter < 0 && pathQuery.isEmpty()) return src;
            Map<String, Integer> tm = Utils.tags(this);
            List<FileItem> o = new ArrayList<>();
            for (FileItem i : src) {
                Integer c = tm.get(i.file.getAbsolutePath());
                if (tagFilter >= 0 && (c == null || c != tagFilter)) continue;
                if (!pathQuery.isEmpty() && !i.name.toLowerCase(Locale.ROOT).contains(pathQuery)) continue;
                o.add(i);
            }
            return o;
        }
        if (pathMode() && !pathQuery.isEmpty()) {
            List<FileItem> o = new ArrayList<>();
            for (FileItem i : src) if (i.name.toLowerCase(Locale.ROOT).contains(pathQuery)) o.add(i);
            return o;
        }
        if (!mediaCat() || pick) return src;
        if (albumMode) return albums(src);
        List<FileItem> all = new ArrayList<>();
        for (FileItem i : src) {
            if (i.dir && i.header != null) continue;
            if (folder != null && !folder.equals(i.file.getParent())) continue;
            all.add(i);
        }
        Collections.sort(all, (x, y) -> Long.compare(y.date, x.date));   // newest first (stable), then every day: folders first, files after
        // Photos / Videos: inside one folder everything is one plain list / grid (no Today / Yesterday headers)
        if (inMediaAlbum()) return all;
        List<FileItem> out = new ArrayList<>();
        int k = 0;
        while (k < all.size()) {
            String sec = section(all.get(k).date);
            int e = k;
            while (e < all.size() && section(all.get(e).date).equals(sec)) e++;
            out.add(FileItem.header(sec));
            for (int x = k; x < e; x++) if (all.get(x).dir) out.add(all.get(x));
            for (int x = k; x < e; x++) if (!all.get(x).dir) out.add(all.get(x));
            k = e;
        }
        return out;
    }

    /** tap on a header's circle: select (or un-select) everything of that day */
    private void sectionClick(FileItem hd) {
        List<FileItem> sec = adapter.sectionItems(hd);
        if (sec.isEmpty()) return;
        if (!selecting) { selecting = true; selBack.setEnabled(true); if (vp != null) vp.setUserInputEnabled(false); adapter.setSelMode(true); }
        adapter.setSection(hd, !adapter.sel.containsAll(sec));
        updateSel();
    }

    /** one single heading: normal title, or "N selected" while selecting */
    private boolean lastSelUi;
    private void updateTitle() {
        updateTip();   // (hidden while selecting, back when the selection ends)
        androidx.appcompat.app.ActionBar ab = getSupportActionBar();
        if (ab == null) return;
        androidx.appcompat.widget.Toolbar tb = findViewById(R.id.toolbar);
        tb.setNavigationIcon(selecting ? R.drawable.ic_close : R.drawable.ic_back);
        tb.setPaddingRelative(tb.getPaddingStart(), tb.getPaddingTop(), selecting ? (int) (8 * getResources().getDisplayMetrics().density) : 0, tb.getPaddingBottom());   // select-all lines up with the row circles
        if (selecting) {
            long total = 0;
            for (FileItem i : adapter.sel) if (!i.dir) total += i.size;
            if (Utils.isLand(this)) {   // horizontal: the heading is only 40 dp high, so "N selected" and the size share ONE line (the size used to be cut off below)
                android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder(adapter.sel.size() + " selected");
                if (total > 0) {
                    int st = sb.length();
                    sb.append("   ").append(Utils.size(this, total));
                    sb.setSpan(new android.text.style.RelativeSizeSpan(.78f), st, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sb.setSpan(new android.text.style.ForegroundColorSpan(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF666666)), st, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                ab.setTitle(sb);
                ab.setSubtitle(null);
            } else {
                ab.setTitle(adapter.sel.size() + " selected");
                ab.setSubtitle(total > 0 ? Utils.size(this, total) : null);
            }
        } else if (pathMode()) {
            if (crumbBar != null && crumbBar.getParent() == tb) ab.setTitle("");   // horizontal: the path is the heading
            else ab.setTitle(!pick && !safe && cur != null ? (cur.equals(Environment.getExternalStorageDirectory()) ? "Device storage" : cur.getName()) : title);
            ab.setSubtitle(null);
        } else if (bin()) {
            ab.setTitle(title);
            ab.setSubtitle(null);
        } else if (tagged() && getIntent().hasExtra(X_TAG) && tagFilter >= 0 && tagFilter < Utils.TAG_NAMES.length) {
            // heading = coloured dot (left) + tag name, nothing repeated below
            android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder("\u25CF  " + Utils.TAG_NAMES[tagFilter]);
            sb.setSpan(new android.text.style.ForegroundColorSpan(Utils.TAG_COLORS[tagFilter]), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new android.text.style.RelativeSizeSpan(.8f), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            ab.setTitle(sb);
            ab.setSubtitle(null);
        } else {
            ab.setTitle(title);
            ab.setSubtitle(null);
        }
        if (crumbBar != null && crumbBar.getParent() == tb) crumbBar.setVisibility(pathMode() && !selecting && cur != null ? View.VISIBLE : View.GONE);   // horizontal: shown instead of "N selected" / the heading
        if (crumbFilter != null) { if (lastSelUi != selecting) Motion.fade(crumbFilter, !selecting, View.INVISIBLE); else crumbFilter.setVisibility(selecting ? View.INVISIBLE : View.VISIBLE); }
        if (lastSelUi != selecting) { lastSelUi = selecting; if (capSearch()) binSelUi(selecting); Motion.swap(tb); }   // selection starts / ends: title + icons settle in softly
        updateCount();
        final boolean fabShow = pathMode() && !selecting && !bin() && !binView && tagPick < 0 && onePick == null;
        if (fabShow && fabQuiet && fab.getVisibility() != View.VISIBLE) {   // folder inside a folder / rebuilt screen: no rise, the button is just there
            fab.animate().cancel(); fab.setAlpha(1f); fab.setScaleX(1f); fab.setScaleY(1f); fab.setTranslationY(0f); fab.setVisibility(View.VISIBLE);
        } else Motion.rise(fab, fabShow, 220);   // comes back only after the selection bar has left
        if (fabShow) fabQuiet = false;
        syncTagAdd();
        updateSelBar();
    }

    // ---------------- bottom action bar while selecting (thumb reach, same actions as the overflow menu) ----------------
    private void selButton(LinearLayout row, int icon, String label, final int actionId) {
        View v = getLayoutInflater().inflate(Utils.selItemRes(this), row, false);
        ((ImageView) v.findViewById(R.id.sa_icon)).setImageResource(icon);
        ((TextView) v.findViewById(R.id.sa_label)).setText(label);
        Motion.press(v);
        v.setOnClickListener(x -> {
            if (actionId == 0) { showMoreMenu(v); return; }
            doAction(actionId, selFiles());
        });
        row.addView(v);
    }

    /** the bar's 3 dots: the remaining actions open in a rounded floating menu right above the button */
    private void showMoreMenu(View anchor) {
        Menu m = new PopupMenu(this, anchor).getMenu(); // only used to read the menu definition, never shown
        getMenuInflater().inflate(R.menu.menu_select, m);
        prepSel(m);
        int[] hide = {R.id.action_delete, R.id.action_moveto, R.id.action_tag, R.id.action_share, R.id.action_all, R.id.action_appmore};
        List<String> names = new ArrayList<>(); List<Integer> icons = new ArrayList<>(), ids = new ArrayList<>();
        outer:
        for (int k = 0; k < m.size(); k++) {
            MenuItem mi = m.getItem(k);
            if (!mi.isVisible()) continue;
            for (int h2 : hide) if (mi.getItemId() == h2) continue outer;
            names.add(String.valueOf(mi.getTitle())); icons.add(iconFor(mi.getItemId())); ids.add(mi.getItemId());
        }
        int[] ic = new int[names.size()], idv = new int[names.size()];
        for (int k = 0; k < ic.length; k++) { ic[k] = icons.get(k); idv[k] = ids.get(k); }
        Sheets.popup(this, anchor, names.toArray(new String[0]), ic, idv, id -> doAction(id, selFiles()));
    }

    private int navNormal;   // nav bar colour to restore once the selection bar is gone
    private void updateSelBar() {
        try { updateSelBar0(); } catch (RuntimeException e) { Utils.log(e); }
    }
    private void updateSelBar0() {
        if (selBar == null) return;
        if (!selecting || adapter.sel.isEmpty() || appSel()) {   // apps: everything is in the heading
            selKey = "";
            if (navNormal != 0) { getWindow().setNavigationBarColor(navNormal); navNormal = 0; }
            if (Utils.isLand(this)) { Utils.sidePanel(selBar, findViewById(R.id.land_content), false); return; }   // horizontal: the card slides out to the right
            if (selBar.getVisibility() == View.VISIBLE) {
                selBar.animate().cancel();
                selBar.animate().translationY(90 * getResources().getDisplayMetrics().density).alpha(0f).setStartDelay(0).setDuration(200).setInterpolator(Motion.LEAVE)
                        .withEndAction(() -> { if (!selecting) selBar.setVisibility(View.GONE); }).start();
            }
            return;
        }
        String key = (tagPick >= 0 ? "tp" : bin() ? "bin" : "n") + safe;
        if (!key.equals(selKey)) {
            selKey = key;
            selRow.removeAllViews();
            if (tagPick >= 0) {
                View v = getLayoutInflater().inflate(Utils.selItemRes(this), selRow, false);
                ((ImageView) v.findViewById(R.id.sa_icon)).setImageResource(chatPick ? R.drawable.ic_add : R.drawable.ic_tag_add);
                ((TextView) v.findViewById(R.id.sa_label)).setText(chatPick ? (uploadPick ? "Add" : "Add to send") : "Add to tag");
                v.setOnClickListener(x -> { if (chatPick) addToBasket(); else finishTagPick(); });
                selRow.addView(v);
            } else if (bin()) {
                selButton(selRow, R.drawable.ic_restore, "Restore", R.id.action_binrestore);
                selButton(selRow, R.drawable.ic_delete, "Delete permanently", R.id.action_bindelete);
            } else {
                // always the same 5 (files or folders): Share, Tag, Move, Delete, More (Copy / Details / QuickChat / rest live in More)
                selButton(selRow, R.drawable.ic_share, "Share", R.id.action_share);
                selButton(selRow, R.drawable.ic_tag, "Tag", R.id.action_tag);
                selButton(selRow, R.drawable.ic_move_to, "Move", R.id.action_moveto);
                selButton(selRow, R.drawable.ic_delete, "Delete", R.id.action_delete);
                selButton(selRow, Utils.moreIcon(this), "More", 0);
            }
        }
        if (Utils.isLand(this)) { Utils.sidePanel(selBar, findViewById(R.id.land_content), true); return; }   // horizontal: right-side card, right -> left
        if (navNormal == 0) { navNormal = getWindow().getNavigationBarColor(); getWindow().setNavigationBarColor(Utils.raisedColor(this)); }
        if (selBar.getVisibility() != View.VISIBLE) {
            selBar.setVisibility(View.VISIBLE); selBar.setTranslationY(90 * getResources().getDisplayMetrics().density); selBar.setAlpha(0f);
            selBar.animate().translationY(0f).alpha(1f).setStartDelay(fab != null && fab.getVisibility() == View.VISIBLE ? 140 : 0).setDuration(320).setInterpolator(Motion.SOFT).start();   // slides up and settles softly, once the New folder button has stepped aside
        } else if (selBar.getAlpha() < 1f || selBar.getTranslationY() != 0f) {
            selBar.animate().cancel(); selBar.setTranslationY(0f); selBar.setAlpha(1f);
        }
    }

    private void animateBar(int to) {
        if (barAnim != null) barAnim.cancel();
        final androidx.appcompat.widget.Toolbar tb = findViewById(R.id.toolbar);
        barAnim = ValueAnimator.ofObject(new ArgbEvaluator(), barNow, to);
        barAnim.setDuration(240); barAnim.setInterpolator(std);
        barAnim.addUpdateListener(a -> {
            barNow = (Integer) a.getAnimatedValue();
            tb.setBackgroundColor(barNow);
            getWindow().setStatusBarColor(barNow);
        });
        barAnim.start();
    }

    // ---------------- breadcrumb path (Google Files style: Device storage > Android > assets > css) ----------------
    /** the folder the crumbs start from: Device storage, the safe folder, or "/" for other volumes */
    private File crumbBase() {
        if (safe) return Utils.safeDir(this);
        File ext = Environment.getExternalStorageDirectory();
        if (cur != null && cur.getPath().startsWith(ext.getPath())) return ext;
        return new File("/");
    }

    /** horizontal layout: the path + search box fill the toolbar between the back arrow and the menu icons */
    private void fitCrumbBar(androidx.appcompat.widget.Toolbar tb) {
        if (crumbBar == null || crumbBar.getParent() != tb || tb.getWidth() == 0) return;
        float d = getResources().getDisplayMetrics().density;
        int left = 0, right = tb.getWidth();
        for (int i = 0; i < tb.getChildCount(); i++) {
            View c = tb.getChildAt(i);
            if (c == crumbBar || c.getVisibility() == View.GONE) continue;
            if (c instanceof androidx.appcompat.widget.ActionMenuView) right = Math.min(right, c.getLeft());
            else if (c instanceof ImageButton && c.getLeft() < tb.getWidth() / 2) left = Math.max(left, c.getRight());
        }
        int w = Math.max((int) (200 * d), right - left - (int) (8 * d));
        ViewGroup.LayoutParams lp = crumbBar.getLayoutParams();
        if (lp.width != w) { lp.width = w; crumbBar.setLayoutParams(lp); }
    }

    // ---------------- first-time Tip at the top of Device storage: the folder icons can be customised ----------------
    private boolean tipInit, tipCounted;

    /**
     * Shown on the Device storage screen (portrait layout) until it is dismissed, "Settings" is tapped, or it was seen 3 times.
     * Never in a picker / Safe folder / tag screen, never while selecting.
     */
    private void updateTip() {
        final View t = findViewById(R.id.tip_card);
        if (t == null) return;   // horizontal layout has no Tip
        boolean want = pathMode() && cur != null && !pick && !safe && tagPick < 0 && !chatPick && onePick == null && !selecting
                && cur.equals(Environment.getExternalStorageDirectory()) && FolderIcons.tipWanted(this, tipCounted);
        if (!want) { if (t.getVisibility() != View.GONE) { t.animate().cancel(); t.setVisibility(View.GONE); } return; }
        if (t.getVisibility() == View.VISIBLE) return;
        if (!tipInit) {
            tipInit = true;
            android.text.SpannableString sp = new android.text.SpannableString("You can customise the icons on your folders. Open Settings to choose which folders show an icon.");
            ((TextView) t.findViewById(R.id.tip_text)).setText(sp);
            t.findViewById(R.id.tip_settings).setOnClickListener(v -> {
                FolderIcons.tipDone(this);
                updateTip();
                startActivity(new Intent(this, FolderIconsActivity.class));
            });
            t.findViewById(R.id.tip_close).setOnClickListener(v -> {
                FolderIcons.tipDone(this);
                t.animate().cancel();
                t.animate().alpha(0f).setDuration(160).withEndAction(() -> { t.setVisibility(View.GONE); t.setAlpha(1f); }).start();
            });
        }
        if (!tipCounted) { tipCounted = true; FolderIcons.tipShown(this); }
        t.animate().cancel();
        t.setAlpha(0f);
        t.setTranslationY(-8 * getResources().getDisplayMetrics().density);
        t.setVisibility(View.VISIBLE);
        t.animate().alpha(1f).translationY(0f).setDuration(260).setInterpolator(decel).start();
    }

    private void buildCrumbs() {
        updateTip();
        if (!pathMode() || cur == null) { crumbBar.setVisibility(View.GONE); infoBar.setVisibility(View.GONE); return; }
        crumbBar.setVisibility(selecting && crumbBar.getParent() instanceof androidx.appcompat.widget.Toolbar ? View.GONE : View.VISIBLE); infoBar.setVisibility(View.VISIBLE); updateCount();
        crumbRow.removeAllViews();
        File b = crumbBase();
        List<File> chain = new ArrayList<>();
        for (File f = cur; f != null; f = f.getParentFile()) {
            chain.add(0, f);
            if (f.equals(b)) break;
        }
        if (chain.isEmpty() || !chain.get(0).equals(b)) chain.add(0, b);
        float d = getResources().getDisplayMetrics().density;
        int onPill = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, 0xFF006D3B);
        int muted = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF444444);
        for (int i = 0; i < chain.size(); i++) {
            final File f = chain.get(i);
            boolean last = i == chain.size() - 1;
            if (i > 0) {
                ImageView ch = new ImageView(this);
                ch.setImageResource(R.drawable.ic_chevron_right);
                ch.setImageTintList(android.content.res.ColorStateList.valueOf(muted));
                ch.setAlpha(.7f);
                crumbRow.addView(ch, new LinearLayout.LayoutParams((int) (18 * d), (int) (18 * d)));
            }
            TextView t = new TextView(this);
            String label = f.equals(b) ? (safe ? "Safe folder" : (b.getPath().equals("/") ? "Root" : "Device storage")) : f.getName();
            t.setText(label); t.setTextSize(14); t.setSingleLine(true);
            t.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(this, last ? R.font.rubik_bold : R.font.rubik_regular));
            t.setTextColor(last ? onPill : muted);
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setPadding((int) (12 * d), 0, (int) (12 * d), 0);
            if (!last) { TypedValueRipple.apply(t); t.setOnClickListener(v -> goTo(f, false)); }
            crumbRow.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (int) (36 * d)));
        }
        crumbs.post(() -> crumbs.fullScroll(View.FOCUS_RIGHT)); // always show where you are
    }

    /** tiny helper: ripple background for the crumb labels */
    private static final class TypedValueRipple {
        static void apply(View v) {
            android.util.TypedValue tv = new android.util.TypedValue();
            if (v.getContext().getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true))
                v.setBackgroundResource(tv.resourceId);
        }
    }

    /**
     * jump to one of the folders in the path: screens above it close one by one (system back animation each time),
     * until the screen showing that folder is reached. The first screen of the chain re-opens in place if needed.
     */
    private void goTo(File target, boolean fromChild) {
        if (target.equals(cur)) { if (fromChild) { buildCrumbs(); load(); } return; }
        if (!getIntent().hasExtra(X_BASE)) { // first screen of the chain: show the folder right here
            root = target; cur = target; base = target.getPath();
            title = target.equals(Environment.getExternalStorageDirectory()) ? "Device storage" : target.getName();
            if (selecting) endSel();
            List<FileItem> known = CACHE.get(cacheKey());   // a folder seen before is on screen at once, nothing blank in between
            if (known != null) { raw = new ArrayList<>(known); tagLoaded = true; adapter.setItems(display()); fitGridPad(rv, adapter); }
            else adapter.setItems(new ArrayList<>());
            boolean g = savedGrid();   // this folder's own list / grid + sort
            if (g != grid) { grid = g; applyLayout(); invalidateOptionsMenu(); }
            else adapter.sortHint = curSort() == 3 ? 0 : curSort();
            updateSortLabel();
            buildCrumbs(); updateTitle(); load(); startWatch();
            return;
        }
        setResult(RESULT_GOTO, new Intent().putExtra(X_GOTO, target.getPath())); // close this screen, parent decides
        finish();
    }

    /** destination bar layout: centred = just the one button; else text on the left + buttons */
    private void barBar(boolean onlyButton) {
        android.widget.LinearLayout row = (android.widget.LinearLayout) barOk.getParent();
        float d = getResources().getDisplayMetrics().density;
        bar.setCardBackgroundColor(onlyButton ? android.graphics.Color.TRANSPARENT : Utils.raisedColor(this));   // just the button: no grey card behind it
        barText.setVisibility(onlyButton ? View.GONE : View.VISIBLE);
        barCancel.setVisibility(onlyButton ? View.GONE : View.VISIBLE);
        row.setGravity(onlyButton ? android.view.Gravity.CENTER : android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(Math.round((onlyButton ? 10 : 22) * d), row.getPaddingTop(), Math.round(10 * d), row.getPaddingBottom());
    }

    /** bottom bar: destination picker bar (slides in / out) */
    private void updateBar() {
        if (pick) {
            barBar(true);   // only the button, in the centre (no "Destination: ..." text)
            barOk.setText(pickOk != null ? pickOk : pickCut ? "Move here" : "Copy here");
            barCancel.setText("Cancel");
            setBar(true);
        } else if (chatPick && !CHAT_BASKET.isEmpty() && !selecting) {   // QuickChat picker: everything collected so far, one tap to send it
            int[] n = basketCounts();
            barBar(false);
            barText.setText(countText(n[0], n[1]) + (uploadPick ? " selected" : " ready to send"));
            barOk.setText(uploadPick ? "Done" : "Send");
            barCancel.setText("Clear");
            setBar(true);
        } else setBar(false);
    }

    /** shortcut picker: can this row be chosen? (a file; a picture only when pictures were asked for) */
    private boolean onePickable(FileItem i) {
        if (i == null || i.header != null || i.dir || i.pkg != null) return false;
        if (!Utils.mimeMatches(i.name, onePickMimes)) return false;
        return !"image".equals(onePick) || Utils.isImage(i.name);
    }

    // ---------------- QuickChat picker: choose, "Add to send", then "Send" ----------------
    /** can this row be ticked? (files only / folders only, as asked by the calling app) */
    private boolean chatCanSel(FileItem i) {
        if (i == null || i.header != null) return false;
        if (!chatPick || chatMode == null) return true;
        if ("folders".equals(chatMode)) return i.dir;
        return !i.dir && (i.pkg != null || Utils.mimeMatches(i.name, onePickMimes));
    }
    /** true = the tap was handled here; false = let the normal code open the folder */
    private boolean chatClick(FileItem i) {
        if (chatCanSel(i)) {
            if (i.dir && !selecting) return false;   // folders wanted: a tap opens the folder, a long press selects it
            if (selecting) { adapter.toggle(i); updateSel(); } else startSel(i);
            return true;
        }
        if (i.dir) return false;                     // files wanted: a folder only opens
        toast("folders".equals(chatMode) ? "Only folders can be selected here" : "This type of file can't be chosen here");  // folders wanted / wrong file type: the file stays untouched
        return true;
    }
    /** "1 file", "3 files", "2 folders", "1 file and 2 folders" */
    private static String countText(int files, int folders) {
        String f = files + (files == 1 ? " file" : " files"), d = folders + (folders == 1 ? " folder" : " folders");
        return files > 0 && folders > 0 ? f + " and " + d : files > 0 ? f : d;
    }
    private static int[] basketCounts() {
        int files = 0, folders = 0;
        for (String p : CHAT_BASKET) { if (new File(p).isDirectory()) folders++; else files++; }
        return new int[]{files, folders};
    }
    /** "Add to send": the ticked items join the send list, the selection ends, the screen is free to browse on */
    private void addToBasket() {
        int files = 0, folders = 0, ticked = 0;
        for (FileItem i : adapter.sel) {
            if (i.header != null || i.file == null || !chatCanSel(i)) continue;
            ticked++;
            if (CHAT_BASKET.add(i.file.getAbsolutePath())) { if (i.dir) folders++; else files++; }
        }
        endSel();
        if (ticked == 0) return;
        if (files + folders == 0) toast(uploadPick ? "Already selected" : "Already in the send list");
        else toast(countText(files, folders) + (uploadPick ? " selected" : " added to the send list"));
    }
    /** "Send": every collected path goes back to the app that asked (each screen on the way up passes it on) */
    private void finishChatPick() {
        if (CHAT_BASKET.isEmpty()) return;
        setResult(RESULT_OK, new Intent().putStringArrayListExtra("tagpick_paths", new ArrayList<>(CHAT_BASKET)));
        finish();
    }

    private void setBar(boolean show) {
        barWanted = show;
        float off = 90 * getResources().getDisplayMetrics().density;
        if (show) {
            if (bar.getVisibility() != View.VISIBLE) {
                bar.setVisibility(View.VISIBLE); bar.setTranslationY(off); bar.setAlpha(0f);
                bar.animate().translationY(0f).alpha(1f).setDuration(300).setInterpolator(decel).start();
            } else { bar.animate().cancel(); bar.setTranslationY(0f); bar.setAlpha(1f); }
        } else if (bar.getVisibility() == View.VISIBLE) {
            bar.animate().translationY(off).alpha(0f).setDuration(200).setInterpolator(std)
                    .withEndAction(() -> { if (!barWanted) bar.setVisibility(View.GONE); }).start();
        }
    }

    /** polite = a quiet check of a list that is already on screen: the walk of the files waits while a finger is on the screen (see media) */
    private List<FileItem> query(final boolean polite) {
        List<FileItem> l = new ArrayList<>();
        final boolean showHidden = Profile.showHidden(this) || binView;   // inside a Bin folder everything is shown (phone makers hide the names)
        try {
            if (pathMode()) {
                List<Utils.Ent> ents = Utils.scanDir(cur, !showHidden);   // one storage call per entry instead of three
                if (ents != null) {
                    for (Utils.Ent e : ents) {
                        if (Utils.isBinRoot(e.f)) continue;   // the bin folders belong to the Bin screen, not to the folders
                        l.add(FileItem.lite(e.f, e.dir, e.mod, e.size));   // item counts of the folders follow in the background
                    }
                } else {
                    File[] fs = cur.listFiles();
                    if (fs != null) for (File f : fs) {
                        if (!showHidden && f.getName().startsWith(".")) continue;
                        if (Utils.isBinRoot(f)) continue;
                        l.add(FileItem.lite(f));
                    }
                }
                sort(l);
            } else switch (cat) {
                case "images": media(getContentResolver(), MediaStore.Images.Media.EXTERNAL_CONTENT_URI, null, l, polite); mediaExtra(getContentResolver(), Utils.IMG, l, polite); break;
                case "videos": media(getContentResolver(), MediaStore.Video.Media.EXTERNAL_CONTENT_URI, null, l, polite); mediaExtra(getContentResolver(), Utils.VID, l, polite); break;
                case "audio": media(getContentResolver(), MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, null, l, polite); break;
                case "docs": media(getContentResolver(), MediaStore.Files.getContentUri("external"), Utils.docSelection(), l, polite); subFolders(l); break;
                case "downloads": downloads(Utils.downloads(), l, 0); subFolders(l); break;
                case "tagged":
                    for (String s : Utils.tags(this).keySet()) { File f = new File(s); if (f.exists() && !Utils.inBinFolder(s)) l.add(FileItem.of(f)); }
                    sort(l); break;
                case "apps": apps(l, appTab, appLarge, appGames, appUnused); break;
                case "whatsapp": whatsapp(l); break;
                case "bin": l.addAll(Utils.binItems(this)); break;
            }
        } catch (Exception ignored) { Utils.log(ignored); }
        return l;
    }

    /** the real folders inside the opened Download / Documents folder, so they can be listed before the files */
    private void subFolders(List<FileItem> out) {
        if (album == null || album.isEmpty() || pick) return;
        File[] fs = new File(album).listFiles();
        if (fs == null) return;
        List<FileItem> d = new ArrayList<>();
        for (File f : fs) if (f.isDirectory() && !f.getName().startsWith(".")) d.add(FileItem.of(f));
        Collections.sort(d, (a, b) -> a.name.compareToIgnoreCase(b.name));
        out.addAll(0, d);
    }

    private void media(Uri uri, String sel, List<FileItem> out) { media(getContentResolver(), uri, sel, out); }
    private static void media(android.content.ContentResolver cr, Uri uri, String sel, List<FileItem> out) { media(cr, uri, sel, out, false); }
    /** polite = background warm-up: every 150 rows it waits while the screen is being touched (the stat calls hit the same storage daemon the thumbnails use) */
    private static void media(android.content.ContentResolver cr, Uri uri, String sel, List<FileItem> out, boolean polite) {
        // 1) the rows (fast: one database query)  2) "does the file still exist" for all of them AT ONCE on 4 threads (it was one storage call after the other:
        // 20 000 pictures = many seconds the first time a card was opened)  3) the list, in the same order as before
        final ArrayList<MRow> rows = new ArrayList<>();
        try (Cursor c = cr.query(uri,
                new String[]{MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED},
                sel, null, MediaStore.MediaColumns.DATE_MODIFIED + " DESC")) {
            while (c != null && c.moveToNext()) {
                String p = c.getString(0);
                if (p == null || Utils.inBinFolder(p)) continue;   // a file inside a Bin folder shows only in the Bin
                rows.add(new MRow(p, c.getLong(1), c.getLong(2)));
            }
        }
        final int n = rows.size();
        final boolean[] ok = new boolean[n];
        for (int from = 0; from < n; from += 1200) {
            if (polite && from > 0) Utils.politeWait();   // (background warm-up: waits while a finger is on the screen, between slices)
            existsAll(rows, ok, from, Math.min(n, from + 1200));
        }
        for (int i = 0; i < n; i++) {
            if (!ok[i]) continue;
            MRow r = rows.get(i);
            out.add(FileItem.file(new File(r.p), r.s, r.d * 1000));
        }
    }

    private static final class MRow {
        final String p; final long s, d;
        MRow(String p, long s, long d) { this.p = p; this.s = s; this.d = d; }
    }
    private static final java.util.concurrent.ExecutorService STAT_POOL = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(() -> { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND + android.os.Process.THREAD_PRIORITY_MORE_FAVORABLE); r.run(); }, "fm-stat");
        t.setDaemon(true); return t;
    });
    /** ok[i] = the file of rows[i] exists, for i in [a, b): split over the stat threads (storage calls wait on the disk, so they run side by side) */
    private static void existsAll(final List<MRow> rows, final boolean[] ok, final int a, final int b) {
        if (b - a < 200) { for (int i = a; i < b; i++) ok[i] = new File(rows.get(i).p).exists(); return; }
        try {
            final int parts = 4, step = (b - a + parts - 1) / parts;
            List<java.util.concurrent.Future<?>> fs = new ArrayList<>();
            for (int s0 = a; s0 < b; s0 += step) {
                final int x = s0, y = Math.min(b, s0 + step);
                fs.add(STAT_POOL.submit(() -> { for (int i = x; i < y; i++) ok[i] = new File(rows.get(i).p).exists(); }));
            }
            for (java.util.concurrent.Future<?> f : fs) f.get();
        } catch (Throwable t) {
            for (int i = a; i < b; i++) ok[i] = new File(rows.get(i).p).exists();   // never a half-checked list
        }
    }

    /** files of these extensions that MediaStore's own Images / Videos tables do not list (svg, tiff, vob, ...): added from the Files table */
    private void mediaExtra(List<String> exts, List<FileItem> out) { mediaExtra(getContentResolver(), exts, out, false); }
    private static void mediaExtra(android.content.ContentResolver cr, List<String> exts, List<FileItem> out) { mediaExtra(cr, exts, out, false); }
    private static void mediaExtra(android.content.ContentResolver cr, List<String> exts, List<FileItem> out, boolean polite) {
        HashSet<String> have = new HashSet<>();
        for (FileItem i : out) have.add(i.file.getPath());
        StringBuilder sb = new StringBuilder();
        for (String e : exts) { if (sb.length() > 0) sb.append(" OR "); sb.append("_data LIKE '%.").append(e).append("'"); }
        List<FileItem> more = new ArrayList<>();
        media(cr, MediaStore.Files.getContentUri("external"), sb.toString(), more, polite);
        boolean added = false;
        for (FileItem i : more) if (have.add(i.file.getPath())) { out.add(i); added = true; }
        if (added) Collections.sort(out, (a, b) -> Long.compare(b.date, a.date));
    }

    /** every file inside Download (sub-folders included) as one flat, date-sorted list - the folders become tabs */
    private static void downloads(File dir, List<FileItem> out, int depth) {
        File[] fs = dir.listFiles();
        if (fs == null || depth > 8) return;
        for (File f : fs) {
            if (f.getName().startsWith(".")) continue;
            if (f.isDirectory()) downloads(f, out, depth + 1);
            else out.add(FileItem.file(f, f.length(), f.lastModified()));
        }
        if (depth == 0) Collections.sort(out, (a, b) -> Long.compare(b.date, a.date));
    }

    /** everything slow about one app (label, icon, install times, size on disk): worked out once, then reused by every tab and every filter */
    private static final class AppMeta {
        String name; android.graphics.drawable.Drawable icon; long upd, first, size, sizeAt; boolean usage;
    }
    private static final java.util.concurrent.ConcurrentHashMap<String, AppMeta> APP_META = new java.util.concurrent.ConcurrentHashMap<>();
    private static final long SIZE_TTL = 5 * 60_000L;   // sizes older than this are measured again
    private static final java.util.concurrent.ExecutorService APP_POOL = Executors.newFixedThreadPool(4, r -> { Thread t = new Thread(() -> { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND + android.os.Process.THREAD_PRIORITY_MORE_FAVORABLE); r.run(); }, "apps"); t.setDaemon(true); return t; });

    /** apk + split apks only (no folder walk, no storage-stats call): a first guess that is on screen at once */
    private static long apkSize(ApplicationInfo a) {
        long sz = new File(a.sourceDir).length();
        if (a.splitSourceDirs != null) for (String sp : a.splitSourceDirs) sz += new File(sp).length();
        return sz;
    }

    private static boolean sizeStale(AppMeta m, boolean usage, long now) { return m.sizeAt == 0 || now - m.sizeAt > SIZE_TTL || m.usage != usage; }

    // ---- Large apps for the Clean screen: it only READS the sizes that the Home warm-up / this Apps page already worked out ----
    static final long LARGE_APP = 100_000_000L;   // the "Large apps" filter here and the Large apps card on Clean use the same limit

    /** one big app as the Clean card shows it (name, icon and size come from the cache; nothing is measured for it) */
    static final class LargeApp {
        final String pkg, name; final android.graphics.drawable.Drawable icon; final long size;
        LargeApp(String pkg, String name, android.graphics.drawable.Drawable icon, long size) { this.pkg = pkg; this.name = name; this.icon = icon; this.size = size; }
    }

    private static final java.util.List<Runnable> APPS_LISTENERS = new java.util.concurrent.CopyOnWriteArrayList<>();
    /** called (on the warm-up thread) every time a warm-up run has ended */
    static void addAppsListener(Runnable r) { APPS_LISTENERS.add(r); }
    static void removeAppsListener(Runnable r) { APPS_LISTENERS.remove(r); }
    /** true once the warm-up has measured the apps at least once (the sizes in the cache are then real ones) */
    static boolean appSizesKnown() { return warmAt != 0; }

    /**
     * The apps the "Large apps" filter of this page would list (installed apps: yours + updated ones, {@link #LARGE_APP} and more, biggest
     * first) - read ONLY from the cache that the Home warm-up and this page fill. Nothing is measured here: an app that has not been
     * measured yet is simply not in the answer.
     */
    static List<LargeApp> largeAppsCached(Context c) {
        List<LargeApp> out = new ArrayList<>();
        try {
            for (android.content.pm.PackageInfo pi : c.getPackageManager().getInstalledPackages(0)) {   // one package-manager call (no sizes)
                ApplicationInfo a = pi.applicationInfo;
                if (a == null) continue;
                boolean sys = (a.flags & ApplicationInfo.FLAG_SYSTEM) != 0, updated = (a.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
                if (sys && !updated) continue;   // same as the "installed" tab
                AppMeta m = APP_META.get(a.packageName);
                if (m == null || m.sizeAt == 0 || m.upd != pi.lastUpdateTime || m.size < LARGE_APP) continue;   // sizeAt 0 = only an apk guess
                out.add(new LargeApp(a.packageName, m.name, m.icon, m.size));
            }
        } catch (Throwable t) { Utils.log(t); }
        Collections.sort(out, (x, y) -> Long.compare(y.size, x.size));
        return out;
    }

    /** quick = label + icon only (size is the apk guess or the last measured one); not quick = the real size too */
    private static AppMeta appMeta(Context c, PackageManager pm, android.content.pm.PackageInfo pi, int iconPx, boolean usage, long now, boolean quick) {
        ApplicationInfo a = pi.applicationInfo;
        AppMeta m = APP_META.get(a.packageName);
        long upd = pi.lastUpdateTime, first = pi.firstInstallTime;
        if (m == null || m.upd != upd) {   // new app / updated: label + icon again
            AppMeta n = new AppMeta();
            n.upd = upd; n.first = first;
            n.name = String.valueOf(pm.getApplicationLabel(a));
            n.icon = Utils.appIcon(c, pm.getApplicationIcon(a), iconPx);
            n.size = apkSize(a);   // sizeAt stays 0 = "guess"
            m = n;
            APP_META.put(a.packageName, m);
        }
        if (!quick && sizeStale(m, usage, now)) { m.size = Utils.appSize(c, a); m.usage = usage; m.sizeAt = now; }
        return m;
    }

    /** the first ~48 tiles of a list are put in Glide's cache (same request as the tiles use): opening Photos shows pictures at once instead of decoding them then */
    private static void preloadFirst(final Context app, final List<FileItem> l) {
        try {
            final List<FileItem> first = new ArrayList<>(l.subList(0, Math.min(l.size(), 48)));
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                try {
                    com.bumptech.glide.RequestManager rm = com.bumptech.glide.Glide.with(app);
                    for (FileItem it : first) {
                        if (it.file == null || SvgLoader.is(it.file.getName())) continue;
                        ThumbLoader.request(rm, it.file, null, Utils.isVideo(it.file.getName()), FileAdapter.GRID_PX, it.date)
                                .priority(com.bumptech.glide.Priority.LOW).preload(FileAdapter.GRID_PX, FileAdapter.GRID_PX);
                    }
                } catch (Throwable t) { Utils.log(t); }
            });
        } catch (Throwable t) { Utils.log(t); }
    }

    private static volatile long catsAt, catsVer = -2;
    private static volatile boolean catsWarming;
    /**
     * Home calls this in the background: the lists behind the Images / Videos / Downloads / Documents / Audio cards are made BEFORE a
     * card is tapped and put in the same cache the screens read first - the screen opens already filled, with no spinner.
     * (The screen still refreshes quietly after opening, so a slightly old list is corrected at once.)
     */
    // ---------------- saved lists (Images / Videos / Audio / Documents) ----------------
    // The lists above live in memory only: after the app was started again the first tap on a card had no list yet and showed the loading spinner
    // until the whole phone was read. Now the last list is also saved on disk and read back at the start of the app (and, if a screen asks first, by the screen itself).
    private static boolean snapCat(String c) { return "images".equals(c) || "videos".equals(c) || "audio".equals(c) || "docs".equals(c); }
    private static String snapKey(Context c, String cat) { return key(c, "cat", cat, "", false, 0, false, false, false); }
    private static java.io.File snapFile(Context c, String cat) { return new java.io.File(c.getCacheDir(), "fm_snap_" + cat + ".tsv"); }

    /** the saved list of a category into CACHE (only when nothing newer is there); returns the list now in CACHE, or null */
    static synchronized List<FileItem> loadSnap(Context app, String cat) {
        final String k = snapKey(app, cat);
        List<FileItem> have = CACHE.get(k);
        if (have != null) return have;
        java.io.File f = snapFile(app, cat);
        if (!f.exists()) return null;
        List<FileItem> l = new ArrayList<>();
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f), 1 << 16)) {
            String line;
            while ((line = r.readLine()) != null) {
                int b = line.lastIndexOf('\t');
                if (b <= 0) continue;
                int a = line.lastIndexOf('\t', b - 1);
                if (a <= 0) continue;
                l.add(FileItem.file(new File(line.substring(0, a)), Long.parseLong(line.substring(a + 1, b)), Long.parseLong(line.substring(b + 1))));
            }
        } catch (Throwable t) { Utils.log(t); return null; }
        if (l.isEmpty()) return null;
        if (CACHE.get(k) == null) CACHE.put(k, l);   // (no CACHE_TIME: the screen still checks the disk quietly afterwards)
        return l;
    }

    /** writes the list on a background thread (temp file, then rename: a half-written file is never read) */
    static void saveSnap(final Context app, final String cat, final List<FileItem> l) {
        if (l == null || l.size() > 80_000) return;
        final List<FileItem> copy = new ArrayList<>(l);
        Utils.IO.execute(() -> {
            synchronized (BrowserActivity.class) {
                java.io.File f = snapFile(app, cat), tmp = new java.io.File(f.getPath() + ".tmp");
                try (java.io.BufferedWriter w = new java.io.BufferedWriter(new java.io.FileWriter(tmp), 1 << 16)) {
                    for (FileItem i : copy) {
                        if (i == null || i.file == null || i.header != null || i.dir) continue;
                        w.write(i.file.getPath()); w.write('\t'); w.write(Long.toString(i.size)); w.write('\t'); w.write(Long.toString(i.date)); w.write('\n');
                    }
                } catch (Throwable t) { Utils.log(t); tmp.delete(); return; }
                if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f); }
            }
        });
    }

    /** app start: puts the saved lists into CACHE (background) so the first tap on Images / Videos finds its list ready */
    static void loadSnaps(final Context app) {
        Utils.ioLow(() -> {
            try {
                if (!Utils.hasAccess(app)) return;
                for (String c : new String[]{"images", "videos", "docs", "audio"}) loadSnap(app, c);
            } catch (Throwable t) { Utils.log(t); }
        });
    }

    static void warmCats(final Context app) {
        long now = System.currentTimeMillis();
        // (a change of the file version alone - a photo taken, a MediaStore tick - only asks for a new walk after 90 s: it used to walk every file of the phone again at every return to Home)
        if (catsWarming || now - catsAt < (catsVer == Utils.fsVersion ? 10 * 60_000L : 90_000L)) return;
        catsWarming = true;
        final long ver = Utils.fsVersion;
        Thread t = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            try {
                if (!Utils.hasAccess(app)) return;
                final android.content.ContentResolver cr = app.getContentResolver();
                for (String c : new String[]{"images", "videos", "docs", "downloads", "audio"}) {
                    final String ck = key(app, "cat", c, "", false, 0, false, false, false);
                    Long madeAt = CACHE_TIME.get(ck);
                    if (madeAt != null && SystemClock.elapsedRealtime() - madeAt < 60_000L && CACHE.get(ck) != null) continue;   // a screen made this list a moment ago
                    if (!"images".equals(c)) Utils.politeWait();   // (Images is the first card people tap: it is not held back by a finger on Home)
                    List<FileItem> l = new ArrayList<>();
                    try {
                        switch (c) {
                            case "images": media(cr, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, null, l, true); mediaExtra(cr, Utils.IMG, l, true); break;
                            case "videos": media(cr, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, null, l, true); mediaExtra(cr, Utils.VID, l, true); break;
                            case "audio": media(cr, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, null, l, true); break;
                            case "docs": media(cr, MediaStore.Files.getContentUri("external"), Utils.docSelection(), l, true); break;
                            case "downloads": downloads(Utils.downloads(), l, 0); break;
                        }
                    } catch (Exception e) { Utils.log(e); continue; }
                    CACHE.put(ck, l);
                    CACHE_TIME.put(ck, SystemClock.elapsedRealtime());
                    if (snapCat(c)) saveSnap(app, c, l);
                    if (c.equals("images") || c.equals("videos")) preloadFirst(app, l);   // the first screen of pictures is already decoded when the card is opened
                }
                catsAt = System.currentTimeMillis(); catsVer = ver;
            } catch (Throwable e) { Utils.log(e); }
            finally { catsWarming = false; }
        }, "fm-warm-cats");
        t.setDaemon(true);
        t.start();
    }

    private static volatile long warmAt;
    private static volatile boolean warming;
    /**
     * Home calls this in the background a moment after it appears: label, icon and size of every app are worked out BEFORE the
     * Apps card is ever tapped, so that screen only has to read them back (user apps first, then system apps, then exact sizes).
     */
    /** Usage access was just granted: forget the old (install-size) measurement and measure again with the real sizes */
    static void rewarmApps(final Context app, final Runnable done) {
        warmAt = 0;
        if (warming) {   // a run that started before the access was granted is still going: wait for it to end, then measure once more (never lose the request)
            final Runnable[] w = new Runnable[1];
            w[0] = () -> { APPS_LISTENERS.remove(w[0]); rewarmApps(app, done); };
            APPS_LISTENERS.add(w[0]);
            return;
        }
        final Runnable[] d = new Runnable[1];
        d[0] = () -> { APPS_LISTENERS.remove(d[0]); if (done != null) done.run(); };
        APPS_LISTENERS.add(d[0]);
        warmApps(app);
    }
    static void warmApps(final Context app) {
        if (warming || System.currentTimeMillis() - warmAt < SIZE_TTL) return;
        warming = true;
        Thread t = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND + android.os.Process.THREAD_PRIORITY_MORE_FAVORABLE);   // quiet: never competes with the screen
            try {
                final PackageManager pm = app.getPackageManager();
                final int iconPx = (int) (48 * app.getResources().getDisplayMetrics().density);
                Utils.resetUsage();
                final boolean usage = Utils.hasUsageAccess(app);
                final long now = System.currentTimeMillis();
                final List<android.content.pm.PackageInfo> mine = new ArrayList<>(), sys = new ArrayList<>();
                for (android.content.pm.PackageInfo pi : pm.getInstalledPackages(0)) {
                    if (pi.applicationInfo == null) continue;
                    boolean s = (pi.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0 && (pi.applicationInfo.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
                    (s ? sys : mine).add(pi);
                }
                for (boolean quick : new boolean[]{true, false}) {   // everything quick first, then the real sizes
                    for (List<android.content.pm.PackageInfo> grp : java.util.Arrays.asList(mine, sys)) {
                        List<java.util.concurrent.Callable<Void>> jobs = new ArrayList<>();
                        for (final android.content.pm.PackageInfo pi : grp) {
                            final boolean q = quick;
                            jobs.add(() -> { try { Utils.politeWait(); appMeta(app, pm, pi, iconPx, usage, now, q); } catch (Throwable ignored) { Utils.log(ignored); } return null; });
                        }
                        APP_POOL.invokeAll(jobs);
                    }
                }
                warmAt = System.currentTimeMillis();
            } catch (Throwable ignored) { Utils.log(ignored); }
            finally {
                warming = false;
                for (Runnable r : APPS_LISTENERS) { try { r.run(); } catch (Throwable ignored) { Utils.log(ignored); } }   // e.g. the Clean screen picks the sizes up
            }
        }, "apps-warm");
        t.setDaemon(true);
        t.start();
    }

    private void apps(List<FileItem> out, int tab, boolean large, boolean games, boolean unused) { apps(out, tab, large, games, unused, false, null); }

    /** quick: names + icons now (sizes are guesses where not measured yet; estimated[0] tells the caller to list again for the real ones) */
    private void apps(List<FileItem> out, int tab, boolean large, boolean games, boolean unused, boolean quick, boolean[] estimated) {
        if (tab == 2) { media(MediaStore.Files.getContentUri("external"), "_data LIKE '%.apk'", out); return; }
        final long now = System.currentTimeMillis();
        final long cutoff = now - 90L * Utils.DAY;   // "unused" = not opened for 3 months
        Map<String, Long> used = null;
        Utils.resetUsage();   // the access may have been granted since the last listing
        final boolean usage = Utils.hasUsageAccess(this);
        if (unused) {
            if (!usage) return;   // unknown without Usage access: never guess
            used = Utils.lastUsed(this, now - 100L * Utils.DAY);
        }
        final PackageManager pm = getPackageManager();
        final Context app = getApplicationContext();
        final int iconPx = (int) (48 * getResources().getDisplayMetrics().density);
        // cheap filters first: only the apps that can end up in the list are measured (one package-manager call lists them all, with their install times)
        final List<android.content.pm.PackageInfo> cand = new ArrayList<>();
        for (android.content.pm.PackageInfo pi : pm.getInstalledPackages(0)) {
            ApplicationInfo a = pi.applicationInfo;
            if (a == null) continue;
            boolean sys = (a.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            boolean updated = (a.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
            if (tab == 0 && sys && !updated) continue; // installed apps: yours + updated ones
            if (tab == 1 && !sys) continue;            // system apps
            boolean game = a.category == ApplicationInfo.CATEGORY_GAME || (a.flags & ApplicationInfo.FLAG_IS_GAME) != 0;
            if (games && !game) continue;
            if (unused) {
                if (sys || a.packageName.equals(getPackageName())) continue;            // never a system app (updated ones included)
                if (pm.getLaunchIntentForPackage(a.packageName) == null) continue;      // only apps that can be opened
            }
            cand.add(pi);
        }
        // the slow part (label, icon, size) runs on 4 threads and is remembered (and warmed up from Home), so tabs / filters after the first one are instant
        final AppMeta[] meta = new AppMeta[cand.size()];
        List<java.util.concurrent.Callable<Void>> jobs = new ArrayList<>();
        for (int k = 0; k < meta.length; k++) {
            final int idx = k;
            jobs.add(() -> { try { meta[idx] = appMeta(app, pm, cand.get(idx), iconPx, usage, now, quick); } catch (Throwable ignored) { Utils.log(ignored); } return null; });
        }
        try { APP_POOL.invokeAll(jobs); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        for (int k = 0; k < meta.length; k++) {
            AppMeta m = meta[k];
            if (m == null) continue;
            ApplicationInfo a = cand.get(k).applicationInfo;
            if (quick && estimated != null && sizeStale(m, usage, now)) estimated[0] = true;
            long last = 0;
            if (unused) {
                Long u = used.get(a.packageName);
                last = u == null ? 0 : u;
                if (Math.max(last, m.first) > cutoff) continue;                         // used / installed in the last 3 months
            }
            if (large && m.size < LARGE_APP) continue;
            FileItem i = new FileItem();
            i.pkg = a.packageName; i.name = m.name;
            i.icon = m.icon.getConstantState() != null ? m.icon.getConstantState().newDrawable() : m.icon;
            i.file = new File(a.sourceDir); i.size = m.size;
            i.date = unused ? Math.max(last, m.first) : m.upd;
            if (unused) {
                long months = Math.max(3, (now - Math.max(last, m.first)) / (30L * Utils.DAY));
                i.subOverride = Utils.size(this, m.size) + " \u2022 " + (last > 0 ? "Not used for " + months + " months" : "Never used");
            } else i.subOverride = Utils.size(this, m.size) + (m.upd > 0 ? " \u2022 " + Utils.ago(m.upd) : "");
            out.add(i);
        }
        if (large || unused) Collections.sort(out, (x, y) -> Long.compare(y.size, x.size));   // biggest first: the most space to win
        else Collections.sort(out, (x, y) -> x.name.compareToIgnoreCase(y.name));
    }

    /** asks for "Usage access": app data in the sizes + the unused apps filter need it */
    private boolean freshUsage() { Utils.resetUsage(); return Utils.hasUsageAccess(this); }

    private void askUsage(final boolean fromChip) {
        if (isFinishing() || isDestroyed()) return;
        new MaterialAlertDialogBuilder(this)
                .setTitle("Allow usage access")
                .setMessage("To count each app's data in its size and to find apps you have not opened for 3 months, allow Usage access for this app in Settings.")
                .setPositiveButton("Open settings", (d, w) -> {
                    usageAsked = true;
                    try { startActivity(new Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:" + getPackageName()))); }
                    catch (Exception e) {
                        try { startActivity(new Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS)); } catch (Exception e2) { toast("Not available"); }
                    }
                })
                .setNegativeButton("Not now", (d, w) -> { if (!fromChip) Utils.prefs(this).edit().putBoolean("usage_skip", true).apply(); })
                .show();
    }

    private void sort(List<FileItem> l) {
        final int s = curSort();
        final boolean rev = curRev();
        Collections.sort(l, (a, b) -> {
            if (a.dir != b.dir) return a.dir ? -1 : 1;
            int r;
            switch (s) {
                case 1: r = Long.compare(b.date, a.date); break;
                case 2: r = Long.compare(b.size, a.size); break;
                case 3: r = Utils.ext(a.name).compareToIgnoreCase(Utils.ext(b.name)); break;
                default: r = 0;
            }
            if (r == 0) r = a.name.compareToIgnoreCase(b.name);
            return rev ? -r : r;
        });
    }

    // ---------------- clicks ----------------
    private void onClickItem(FileItem i) {
        if (i.header != null) return;
        if (i.album) { openAlbum(i); return; }
        if (onePick != null && i.pkg == null && !i.dir && i.file != null) {   // shortcut picker: the tapped file is the answer
            if (onePickable(i)) {
                setResult(RESULT_OK, new Intent().putStringArrayListExtra("tagpick_paths", new ArrayList<>(java.util.Collections.singletonList(i.file.getAbsolutePath()))));
                finish();
            } else toast(onePickMimes != null ? "This type of file can't be chosen here" : "Only pictures can be chosen here");
            return;
        }
        if (chatPick && chatMode != null) { if (chatClick(i)) return; }   // QuickChat picker: only files OR only folders can be selected
        else {
        if (tagPick >= 0 && !i.dir) { if (selecting) { adapter.toggle(i); updateSel(); } else startSel(i); return; }   // tap a file = select it; a folder opens (long press selects it)
        if (selecting && !(tagPick >= 0 && i.dir)) { adapter.toggle(i); updateSel(); return; }
        }
        if (i.pkg != null) {
            Intent l = getPackageManager().getLaunchIntentForPackage(i.pkg);
            if (l != null) { try { startActivity(l); } catch (Exception e) { Utils.log(e); Toast.makeText(this, "Can't open this app", Toast.LENGTH_SHORT).show(); } }
            return;
        }
        if (bin()) {   // a folder in the Bin opens like any folder (look inside, open its files); restoring is still done from the Bin list
            if (i.dir && i.file != null && i.file.isDirectory()) navLauncher.launch(new Intent(this, BrowserActivity.class)
                    .putExtra(X_MODE, "path").putExtra(X_PATH, i.file.getPath()).putExtra(X_TITLE, i.name != null ? i.name : i.file.getName())
                    .putExtra("binview", true).putExtra(X_BASE, i.file.getPath()));
            else if (i.dir) toast("This folder can't be opened");
            else openFile(i.file);
            return;
        }
        if (i.dir) {
            navLauncher.launch(new Intent(this, BrowserActivity.class)
                    .putExtra(X_MODE, "path").putExtra(X_PATH, i.file.getPath()).putExtra(X_TITLE, i.file.getName())
                    .putExtra("safe", safe).putExtra("binview", binView).putExtra("pick", pick).putExtra("pick_cut", pickCut).putExtra("pick_ok", pickOk).putExtra("tagpick", tagPick).putExtra("chatpick", chatPick).putExtra("chatmode", chatMode).putExtra("onepick", onePick).putExtra("onepick_mimes", onePickMimes).putExtra("uploadpick", uploadPick)
                    .putExtra(X_BASE, base));
        } else if (!pick) openFile(i.file);
    }

    /** images / videos open in the built-in viewer (swipe through this folder); other files with their own app */
    private void openFile(File f) {
        if (!pathMode() && !"apps".equals(cat) && Utils.isAudio(f.getName())) {   // music: the player queues the songs of this list
            List<File> l = new ArrayList<>();
            for (FileItem i : adapter.items) if (i.header == null && !i.dir && !i.album && i.file != null && Utils.isAudio(i.name)) l.add(i.file);
            Utils.open(this, f, 1, l);
        } else if (!pathMode() && !"apps".equals(cat) && (Utils.isImage(f.getName()) || Utils.isVideo(f.getName()))) {
            List<File> l = new ArrayList<>();
            for (FileItem i : adapter.items) if (i.header == null && !i.dir && !i.album && i.file != null && (Utils.isImage(i.name) || Utils.isVideo(i.name))) l.add(i.file);
            Utils.open(this, f, 1, l);
        } else Utils.open(this, f, pathMode() ? curSort() | (curRev() ? 16 : 0) : 1);
    }

    /** drag mode: the selected files lift off the list and can be dropped into another app (split screen / floating window) */
    private void dragOut(FileItem lead) {
        if (!adapter.sel.contains(lead)) { adapter.toggle(lead); updateSel(); }
        List<File> fs = selFiles();
        if (fs.isEmpty()) return;
        DragOut.start(this, adapter, curRv(), lead, fs);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) { if (binOpen && e.getActionMasked() == MotionEvent.ACTION_DOWN) binKbToken++; Utils.dropFocusOnOutsideTap(this, e); DragOut.track(e); return super.dispatchTouchEvent(e); }

    // ---------------- light / dark switch: the screen is built again - ticked rows, scroll place and tab are put back ----------------
    private static String restoreKey(FileItem i) {
        if (i == null || i.header != null || i.moreKey != null) return null;
        if (i.pkg != null) return "pkg:" + i.pkg;
        return i.file == null ? null : "f:" + i.file.getAbsolutePath();
    }
    @Override protected void onSaveInstanceState(@NonNull Bundle o) {
        super.onSaveInstanceState(o);
        try {
            o.putBoolean("b_has", true);
            if (paged()) o.putInt("b_page", page);
            if (selecting && adapter != null) {
                ArrayList<String> ks = new ArrayList<>();
                for (FileItem i : adapter.sel) { String k = restoreKey(i); if (k != null) ks.add(k); }
                o.putStringArrayList("b_sel", ks);
            }
            RecyclerView r = curRv();
            if (r != null && r.getLayoutManager() instanceof LinearLayoutManager) {
                LinearLayoutManager lm = (LinearLayoutManager) r.getLayoutManager();
                int pos = lm.findFirstVisibleItemPosition();
                if (pos >= 0) {
                    View v = lm.findViewByPosition(pos);
                    o.putInt("b_pos", pos); o.putInt("b_off", v == null ? 0 : v.getTop() - r.getPaddingTop());
                }
            }
        } catch (RuntimeException e) { Utils.log(e); }
    }
    /** the first list of a folder opened from a folder is on screen (shown without the rise): from now on a changed list rises again as usual */
    private void childShown(final FileAdapter a) {
        if (!a.noRise || restoreSt != null || a.items.isEmpty()) return;   // (per adapter: every tab of Apps / WhatsApp / Bin has its own first list)
        quietFirst = false;
        h.postDelayed(() -> { if (restoreSt == null) a.noRise = false; }, 600);
    }
    /** the rows of the page on screen are there: ticks and scroll place come back (once) */
    private void restoreLater(final FileAdapter a) {
        if (restoreSt == null || restorePosted || a == null || a.items.isEmpty()) return;
        if (paged() ? (pAd == null || restorePage < 0 || page != restorePage || a != pAd[page]) : a != adapter) return;
        restorePosted = true;
        h.post(() -> { restorePosted = false; applyRestore(a); });
    }
    private void applyRestore(FileAdapter a) {
        final Bundle s = restoreSt;
        if (s == null || isFinishing() || isDestroyed() || a != adapter || a.items.isEmpty()) return;
        { int want = s.getInt("b_pos", -1); if (want > 0 && want >= a.getItemCount()) return; }   // only the first rows (quick first page) are here: wait for the complete list, then put the place back
        endRestore();
        ArrayList<String> ks = s.getStringArrayList("b_sel");
        if (ks != null && !ks.isEmpty() && !selecting) {
            HashSet<String> want = new HashSet<>(ks);
            boolean any = false;
            for (FileItem i : a.items) { String k = restoreKey(i); if (k != null && want.contains(k)) { a.sel.add(i); any = true; } }
            if (any) {
                selecting = true; selBack.setEnabled(true);
                if (vp != null) vp.setUserInputEnabled(false);
                a.setSelMode(true);
                updateSel();
                if (chatPick) updateBar();
            }
        }
        int pos = s.getInt("b_pos", -1);
        RecyclerView r = curRv();
        if (pos > 0 && r != null && pos < a.getItemCount() && r.getLayoutManager() instanceof LinearLayoutManager)
            ((LinearLayoutManager) r.getLayoutManager()).scrollToPositionWithOffset(pos, s.getInt("b_off", 0));
    }
    /** the restoring is over: the lists rise from below again when they change */
    private void endRestore() {
        restoreSt = null;
        if (pAd != null) for (FileAdapter p : pAd) if (p != null) p.noRise = false;
        if (adapter != null) adapter.noRise = false;
    }

    // ---------------- selection (uses the same toolbar, no separate action bar) ----------------
    private void startSel(FileItem i) {
        selecting = true; selBack.setEnabled(true);
        if (vp != null) vp.setUserInputEnabled(false);
        adapter.setSelMode(true);
        adapter.toggle(i);
        updateSel();
        if (chatPick) updateBar();
    }
    /** select all; when everything is already ticked it un-ticks everything instead */
    private void toggleAll() {
        if (adapter.selectableCount() > 0 && adapter.sel.size() >= adapter.selectableCount()) endSel();
        else { adapter.selectAll(); updateSel(); }
    }
    private void updateSel() {
        if (!selecting) return;
        try { updateTitle(); } catch (RuntimeException e) { Utils.log(e); }
        invalidateOptionsMenu();
    }
    private void endSel() {
        selecting = false; selBack.setEnabled(false);
        if (vp != null) vp.setUserInputEnabled(true);
        adapter.setSelMode(false);
        adapter.clearSel();
        updateTitle();
        invalidateOptionsMenu();
        if (chatPick) updateBar();
        if (pendingBin != null) { raw = pendingBin; pendingBin = null; waLoaded = true; if (bin()) applyBin(); }
    }
    /** the files / folders ticked in the picker go back to the tag screen (every screen on the way up passes them on) */
    private void finishTagPick() {
        ArrayList<String> ps = new ArrayList<>();
        for (FileItem i : adapter.sel) if (i.header == null && i.file != null) ps.add(i.file.getAbsolutePath());
        if (ps.isEmpty()) return;
        setResult(RESULT_OK, new Intent().putStringArrayListExtra("tagpick_paths", ps));
        finish();
    }

    /** "Add files / folders" / "+ Add more": the device's folders open, tap files (long press folders) and confirm */
    private void startTagPick() {
        File root = Environment.getExternalStorageDirectory();
        toast("Tap files to select. Long press a folder to select it");
        tagPickLauncher.launch(new Intent(this, BrowserActivity.class)
                .putExtra(X_MODE, "path").putExtra(X_PATH, root.getPath()).putExtra(X_TITLE, "Device storage")
                .putExtra("tagpick", tagFilter));
    }

    /** empty tag: centred add button, tag with files: "+ Add more" on the left (hidden while selecting) */
    private void syncTagAdd() {
        if (!tagAddMode || tagAddRow == null) return;
        boolean none = adapter.count() == 0;
        tagAddCenter.setVisibility(tagLoaded && none && !selecting ? View.VISIBLE : View.GONE);
        tagAddRow.setVisibility(tagLoaded && !none && !selecting ? View.VISIBLE : View.GONE);
    }

    private List<File> selFiles() {
        List<File> l = new ArrayList<>();
        for (FileItem i : adapter.sel) l.add(i.file);
        return l;
    }

    private boolean selAction(MenuItem it) {
        if (appSel()) {
            int id = it.getItemId();
            if (id == R.id.action_share) { shareApps(selApps()); return true; }
            if (id == R.id.action_appmore) { appsMore(); return true; }
            if (id == R.id.action_all) { toggleAll(); return true; }
        }
        return doAction(it.getItemId(), selFiles());
    }

    private void appMenu(final FileItem i, View anchor) {
        String[] names = {"Open", "Share", "Compress", "App info", "Uninstall"};
        int[] icons = {R.drawable.ic_open, R.drawable.ic_share, R.drawable.ic_compress, R.drawable.ic_info, R.drawable.ic_delete};
        int[] ids = {1, 2, 3, 4, 5};
        Sheets.IntCb cb = id -> {
            try {
                if (id == 1) { Intent l = getPackageManager().getLaunchIntentForPackage(i.pkg); if (l != null) startActivity(l); else toast("Can't open this app"); }
                else if (id == 2) shareApp(i);
                else if (id == 3) compressApps(new ArrayList<>(Collections.singletonList(i)));
                else if (id == 4) startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + i.pkg)));
                else startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + i.pkg)));
            } catch (Exception e) { toast("Not available"); }
        };
        if (anchor != null) Sheets.dropdown(this, anchor, names, icons, ids, cb);   // rounded popup right at the 3 dots
        else Sheets.actions(this, i.name, names, icons, ids, cb);
    }

    // ---------------- apps: selection (share / compress) ----------------
    private List<FileItem> selApps() {
        List<FileItem> l = new ArrayList<>();
        for (FileItem i : adapter.sel) if (i.pkg != null) l.add(i);
        Collections.sort(l, (x, y) -> x.name.compareToIgnoreCase(y.name));
        return l;
    }

    /** the 3 dots in the heading while apps are selected: Select all, Compress */
    private void appsMore() {
        View anchor = findViewById(R.id.action_appmore);
        if (anchor == null) anchor = findViewById(R.id.toolbar);
        Sheets.dropdown(this, anchor, new String[]{"Select all", "Compress"}, new int[]{R.drawable.ic_sel_all, R.drawable.ic_compress}, new int[]{1, 2}, id -> {
            if (id == 1) toggleAll();
            else compressApps(selApps());
        });
    }

    /** one or many apps: every APK goes to the cache (split apps become one zip each), then one share sheet */
    private void shareApps(final List<FileItem> l) {
        if (l.isEmpty()) return;
        if (l.size() == 1) { shareApp(l.get(0)); return; }
        toast("Preparing…");
        ex.execute(() -> {
            try {
                File dir = appsDir(true);
                List<File> send = new ArrayList<>();
                for (FileItem i : l) {
                    List<File> fs = copyApk(i, dir);
                    if (fs.size() > 1) {
                        File z = Utils.unique(dir, i.name.replaceAll("[\\/:*?\"<>|]", "_") + ".zip");
                        Utils.zip(fs, z); send.add(z);
                    } else send.addAll(fs);
                }
                h.post(() -> { Utils.sendFiles(this, send, null); if (selecting) endSel(); });
            } catch (Exception e) { h.post(() -> toast("Can't share these apps")); }
        });
    }

    /** "Compress": asks which archive type (and password) first, then for the name, then packs the APK(s) into it in Downloads */
    private void compressApps(final List<FileItem> l) {
        if (l.isEmpty()) return;
        ArchiveKit.chooseFormat(this, (fmt, opts) -> compressApps(l, fmt, opts));
    }

    private void compressApps(final List<FileItem> l, final ArchiveKit.Fmt fmt, final ArchiveKit.Opts opts) {
        String init = l.size() == 1 ? l.get(0).name.replaceAll("[\\/:*?\"<>|]", "_").trim() : "Apps";
        if (init.isEmpty()) init = "Apps";
        prompt("Compress", R.drawable.ic_compress, fmt.label + " name", init, false, "Compress", true,
                "Saved as " + fmt.ext + " in Downloads",
                n -> n.contains("/") || n.contains("\u0000") ? "Name can't contain /" : n.length() > 200 ? "Name is too long" : null,
                n -> {
                    String nm = n.trim();
                    if (nm.isEmpty()) nm = "Apps";
                    final String base = nm;
                    toast("Compressing…");
                    ex.execute(() -> {
                        try {
                            File dir = appsDir(true);
                            List<File> all = new ArrayList<>();
                            for (FileItem i : l) all.addAll(copyApk(i, dir));
                            Utils.downloads().mkdirs();
                            File out = ArchiveKit.outFile(Utils.downloads(), base, fmt);
                            ArchiveKit.compress(all, out, fmt, opts);
                            Utils.touch(); FileIndex.ensure(this, true);
                            scan(Collections.singletonList(out.getAbsolutePath()));
                            h.post(() -> { toast("Saved " + out.getName() + " in Downloads"); if (selecting) endSel(); });
                        } catch (Exception e) { h.post(() -> toast("Compress failed")); }
                    });
                });
    }

    private File appsDir(boolean clean) {
        File dir = new File(getCacheDir(), "apps");
        if (clean) Utils.deleteRec(dir);
        dir.mkdirs();
        return dir;
    }

    /** copies the app's APK (and split APKs) into the cache under a readable name: "<App name>.apk" */
    private List<File> copyApk(FileItem i) throws Exception { return copyApk(i, appsDir(true)); }

    private List<File> copyApk(FileItem i, File dir) throws Exception {
        ApplicationInfo a = getPackageManager().getApplicationInfo(i.pkg, 0);
        String base = i.name.replaceAll("[\\/:*?\"<>|]", "_").trim();
        if (base.isEmpty()) base = i.pkg;
        List<File> src = new ArrayList<>(); src.add(new File(a.sourceDir));
        if (a.splitSourceDirs != null) for (String sp : a.splitSourceDirs) src.add(new File(sp));
        List<File> out = new ArrayList<>();
        for (int k = 0; k < src.size(); k++) {
            File dst = Utils.unique(dir, src.size() == 1 ? base + ".apk" : (k == 0 ? base + ".apk" : base + "_" + src.get(k).getName()));
            try (java.io.InputStream in = new java.io.FileInputStream(src.get(k)); java.io.OutputStream o = new java.io.FileOutputStream(dst)) {
                byte[] buf = new byte[64 * 1024]; int n;
                while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            }
            out.add(dst);
        }
        return out;
    }

    private void shareApp(final FileItem i) {
        toast("Preparing…");
        ex.execute(() -> {
            try {
                List<File> fs = copyApk(i);
                if (fs.size() > 1) { // split app: one zip with all the parts
                    File z = new File(fs.get(0).getParentFile(), i.name.replaceAll("[\\/:*?\"<>|]", "_") + ".zip");
                    Utils.zip(fs, z); fs = new ArrayList<>(Collections.singletonList(z));
                }
                final List<File> send = fs;
                h.post(() -> Utils.sendFiles(this, send, null));
            } catch (Exception e) { h.post(() -> toast("Can't share this app")); }
        });
    }

    private static int iconFor(int id) {
        if (id == R.id.action_select) return R.drawable.ic_select;
        if (id == R.id.action_binrestore || id == R.id.action_restore) return R.drawable.ic_restore;
        if (id == R.id.action_bindelete) return R.drawable.ic_delete;
        if (id == R.id.action_qc) return R.drawable.ic_quickchat;
        if (id == R.id.action_openwith) return R.drawable.ic_open;
        if (id == R.id.action_shortcut) return R.drawable.ic_shortcut;
        if (id == R.id.action_bubble) return R.drawable.ic_bubble;
        if (id == R.id.action_share) return R.drawable.ic_share;
        if (id == R.id.action_copyto) return R.drawable.ic_copy;
        if (id == R.id.action_moveto) return R.drawable.ic_move_to;
        if (id == R.id.action_rename) return R.drawable.ic_edit;
        if (id == R.id.action_zip) return R.drawable.ic_compress;
        if (id == R.id.action_unzip) return R.drawable.ic_extract;
        if (id == R.id.action_details) return R.drawable.ic_info;
        if (id == R.id.action_tag) return R.drawable.ic_tag;
        if (id == R.id.action_safe) return R.drawable.ic_lock;
        if (id == R.id.action_delete) return R.drawable.ic_delete;
        return 0;
    }

    private void showRowMenu(final FileItem i, View anchor) {
        if (i.pkg != null) { appMenu(i, anchor); return; }
        Menu m = new PopupMenu(this, anchor).getMenu(); // only used to read the menu definition, never shown
        getMenuInflater().inflate(R.menu.menu_row, m);
        boolean b = bin();
        boolean tagged = Utils.tags(this).containsKey(i.file.getAbsolutePath());
        List<String> names = new ArrayList<>(); List<Integer> icons = new ArrayList<>(), ids = new ArrayList<>();
        for (int k = 0; k < m.size(); k++) {
            MenuItem mi = m.getItem(k);
            int id = mi.getItemId();
            boolean binOnly = id == R.id.action_binrestore || id == R.id.action_bindelete;
            boolean vis = b ? binOnly : !binOnly;
            if (id == R.id.action_select) vis = true;
            if (id == R.id.action_share) vis = vis && true;
            if (id == R.id.action_qc) vis = vis && !b && Utils.qcInstalled(this);
            if (id == R.id.action_safe) vis = vis && !safe;
            if (id == R.id.action_restore) vis = vis && safe;
            if (id == R.id.action_unzip) vis = vis && !i.dir && ArchiveKit.type(i.name) != ArchiveKit.NONE;
            if (!vis) continue;
            String t = String.valueOf(mi.getTitle());
            if (id == R.id.action_tag) t = tagged ? "Change tag" : "Tag";
            names.add(t); icons.add(iconFor(id)); ids.add(id);
        }
        int[] ic = new int[names.size()], idv = new int[names.size()];
        for (int k = 0; k < ic.length; k++) { ic[k] = icons.get(k); idv[k] = ids.get(k); }
        Sheets.actions(this, i.name, i.sub(), 0, names.toArray(new String[0]), ic, idv, id -> {
            if (id == R.id.action_select) startSel(i);
            else doAction(id, new ArrayList<>(Collections.singletonList(i.file)));
        });
    }

    private boolean doAction(int id, List<File> fs) {
        if (fs.isEmpty() && adapter.sel.isEmpty() && id != R.id.action_all) return true;   // selection mode stays on with nothing ticked: actions wait
        if (id == R.id.action_all) toggleAll();
        else if (id == R.id.action_qc) {
            if (Utils.qcInstalled(this)) Utils.sendFiles(this, fs, Utils.QC_PKG);
            else toast("QuickChat is not installed");
        }
        else if (id == R.id.action_share) {
            Utils.sendFiles(this, fs, null);   // a folder shares the files inside it
        }
        else if (id == R.id.action_openwith) {
            if (fs.size() == 1 && fs.get(0).isFile()) { Utils.openWith(this, fs.get(0)); endSel(); }
        }
        else if (id == R.id.action_bubble) {   // put the selection into the floating bubble
            BubbleService.add(this, fs); endSel();
        }
        else if (id == R.id.action_shortcut) {   // exactly one file / folder
            if (fs.size() == 1) { ShortcutEditActivity.start(this, fs.get(0)); endSel(); }
        }
        else if (id == R.id.action_delete) confirmBin(fs);
        else if (id == R.id.action_bindelete) confirmDelete(fs);
        else if (id == R.id.action_binrestore) restore(fs);
        else if (id == R.id.action_tag) tagSheet(fs);
        else if (id == R.id.action_copyto || id == R.id.action_moveto) {
            pending = fs; pendingCut = id == R.id.action_moveto;
            pickLauncher.launch(new Intent(BrowserActivity.this, BrowserActivity.class)
                    .putExtra(X_MODE, "path")
                    .putExtra(X_PATH, Environment.getExternalStorageDirectory().getPath())
                    .putExtra(X_TITLE, pendingCut ? "Move to…" : "Copy to…")
                    .putExtra("pick", true).putExtra("pick_cut", pendingCut));
            endSel();
        }
        else if (id == R.id.action_rename) rename(fs.get(0));
        else if (id == R.id.action_details) details(fs);
        else if (id == R.id.action_zip) { zip(fs); endSel(); }
        else if (id == R.id.action_unzip) { unzipAll(fs); endSel(); }
        else if (id == R.id.action_safe) { transfer(fs, Utils.safeDir(BrowserActivity.this), true, false); toast("Moving to Safe folder"); }
        else if (id == R.id.action_restore) { transfer(fs, Utils.downloads(), true, false); toast("Restoring to Downloads"); }
        else return false;
        return true;
    }

    // ---------------- operations ----------------
    private void bg(Job r) { bg(r, null); }
    /** gone = rows already hidden by a delete: they stay hidden until the real delete + the fresh listing are done */
    private void bg(Job r, List<File> gone) {
        ex.execute(() -> {
            try { r.run(); } catch (Exception e) { h.post(() -> toast("Operation failed")); }
            Utils.touch(); FileIndex.ensure(this, true);
            h.post(() -> { if (selecting) endSel(); load(); });
            if (gone != null) h.postDelayed(() -> Utils.goneRemove(gone), 1500);
        });
    }
    private void scan(List<String> paths) {
        if (!paths.isEmpty()) MediaScannerConnection.scanFile(this, paths.toArray(new String[0]), null, null);
    }

    /** copy or move files into target (used by copy-to, move-to, safe folder) */
    private void transfer(List<File> src, File target, boolean cut) { transfer(src, target, cut, true); }
    private void transfer(List<File> src, File target, boolean cut, final boolean snack) {
        final String what = Snack.count(src);
        final Runnable[] prog = {null};
        final Runnable showProg = () -> prog[0] = Snack.progress(this, (cut ? "Moving " : "Copying ") + what + "…");
        if (snack && src.size() >= 10) h.postDelayed(showProg, 350);
        bg(() -> {
            List<String> paths = new ArrayList<>();
            Map<String, Integer> st = Utils.tags(this);
            int failed = 0, okN = 0;
            for (File f : src) {
                if (cut && target.equals(f.getParentFile())) continue;
                try {
                    if (cut) Utils.collect(f, paths);   // old location: the media scanner must forget it
                    File n = SafeCrypt.transfer(this, f, target, cut);   // out of the Safe = decrypt, into the Safe = encrypt
                    if (n == null) continue;
                    okN++;
                    if (cut) Utils.retag(st, f.getAbsolutePath(), n.getAbsolutePath());
                    Utils.collect(n, paths);
                } catch (Exception e) { Utils.log(e); failed++; }   // one bad item does not stop the others
            }
            if (cut) Utils.setTags(this, st);
            scan(paths);
            final int ok = okN;
            h.post(() -> {
                h.removeCallbacks(showProg); if (prog[0] != null) prog[0].run();
                if (snack && ok > 0) {
                    String done = (cut ? "Moved " : "Copied ") + (ok == src.size() ? what : ok + (ok == 1 ? " item" : " items"));
                    Snack.show(this, done, "View", () -> openFolder(target));
                }
            });
            if (failed > 0) { final int fl = failed; h.post(() -> toast(fl + (fl == 1 ? " item" : " items") + " failed (storage full or not allowed)")); }
        });
    }

    /** the "View" button of the Moved / Copied row: opens the folder the files went to */
    private void openFolder(File dir) {
        if (dir == null || !dir.isDirectory()) return;
        navLauncher.launch(new Intent(this, BrowserActivity.class)
                .putExtra(X_MODE, "path").putExtra(X_PATH, dir.getPath()).putExtra(X_TITLE, dir.getName())
                .putExtra("safe", safe).putExtra(X_BASE, base));
    }

    /** normal delete: goes to the bin for 30 days */
    private void confirmBin(List<File> fs) {
        final String what = Snack.count(fs);
        final List<File> list = new ArrayList<>(fs);
        Sheets.confirm(this, "Move " + fs.size() + " item(s) to Bin?", "You can restore them from the Bin within " + Utils.BIN_DAYS + " days.", "Move to Bin", true,
                () -> { FileAdapter.hideNow(list); if (selecting) endSel(); },   // the rows leave and the selection ends the moment the button is tapped, however many there are
                () -> {
                    final Runnable[] prog = {null};
                    final Runnable showProg = () -> prog[0] = Snack.progress(this, "Moving " + what + " to Bin…");
                    h.postDelayed(showProg, 300);   // a long delete shows its line at the top; a quick one never flashes it
                    bg(() -> {
                        List<String> paths = new ArrayList<>();
                        Map<String, Integer> st = Utils.tags(this);
                        final java.util.LinkedHashSet<String> moved = new java.util.LinkedHashSet<>();
                        int failed = 0;
                        for (File f : list) {
                            try { Utils.collect(f, paths); Utils.moveToBin(this, f); Utils.untag(st, f.getAbsolutePath()); moved.add(f.getAbsolutePath()); }
                            catch (Throwable t) { Utils.log(t); failed++; }   // one bad item does not stop the others
                        }
                        Utils.setTags(this, st); scan(paths);
                        final int fl = failed, okN = moved.size();
                        h.post(() -> {
                            h.removeCallbacks(showProg); if (prog[0] != null) prog[0].run();
                            if (okN > 0) Snack.show(this, (okN == list.size() ? what : okN + (okN == 1 ? " item" : " items")) + " moved to Bin", "Undo", () -> undoBin(moved));
                            if (fl > 0) toast(fl + (fl == 1 ? " item" : " items") + " couldn't be moved to Bin");
                        });
                    }, list);
                });
    }

    /** "Undo" of the row above: the items come back to where they were */
    private void undoBin(final java.util.Set<String> origs) {
        ex.execute(() -> {
            int n = 0;
            try { n = Utils.undoBin(this, origs); } catch (Throwable t) { Utils.log(t); }
            Utils.touch(); FileIndex.ensure(this, true);
            final int back = n;
            h.post(() -> { load(); if (back > 0) Snack.show(this, back + (back == 1 ? " item restored" : " items restored"), null, null); });
        });
    }

    /** permanent delete (also used for "delete forever" inside the bin) */
    private void confirmDelete(List<File> fs) {
        final boolean inBin = bin();
        final List<File> list = new ArrayList<>(fs);
        final String what = Snack.count(fs);
        Sheets.confirm(this, inBin ? "Delete permanently?" : "Delete " + fs.size() + " item(s) forever?",
                inBin ? (fs.size() == 1 ? "This item will be deleted permanently. This can't be undone." : "These " + fs.size() + " items will be deleted permanently. This can't be undone.") : "This can't be undone.",
                "Delete", true,
                () -> { FileAdapter.hideNow(list); if (selecting) endSel(); },
                () -> {
                    final Runnable[] prog = {null};
                    final Runnable showProg = () -> prog[0] = Snack.progress(this, "Deleting " + what + "…");
                    h.postDelayed(showProg, 300);
                    bg(() -> {
                        List<String> paths = new ArrayList<>();
                        Map<String, Integer> st = Utils.tags(this);
                        int failed = 0, okN = 0;
                        for (File f : list) {
                            try {
                                if (inBin) { Utils.deleteFromBin(this, f); okN++; continue; }
                                Utils.collect(f, paths); Utils.deleteRec(f);
                                if (f.exists()) failed++; else { Utils.untag(st, f.getAbsolutePath()); okN++; }   // still there = not allowed (read-only / protected folder)
                            } catch (Throwable t) { Utils.log(t); failed++; }
                        }
                        Utils.setTags(this, st); scan(paths);
                        final int fl = failed, ok = okN;
                        h.post(() -> {
                            h.removeCallbacks(showProg); if (prog[0] != null) prog[0].run();
                            if (ok > 0) Snack.show(this, (ok == list.size() ? what : ok + (ok == 1 ? " item" : " items")) + " deleted permanently", null, null);
                            if (fl > 0) toast(fl + (fl == 1 ? " item" : " items") + " couldn't be deleted");
                        });
                    }, list);
                });
    }

    private void restore(List<File> fs) {
        bg(() -> {
            List<String> paths = new ArrayList<>();
            for (File f : fs) { File n = Utils.restoreFromBin(this, f); if (n != null) Utils.collect(n, paths); }
            scan(paths);
            final int n = fs.size();
            h.post(() -> Snack.show(this, n + (n == 1 ? " item restored" : " items restored"), null, null));
        });
    }

    private void confirmEmptyBin() {
        Sheets.confirm(this, "Empty Bin?", "All items will be deleted permanently.", "Empty", true, () -> bg(() -> Utils.emptyBin(this)));
    }

    /** colour picker for the selected files / folders: one colour per item, pick another to change it, "Remove tag" to clear */
    private void tagSheet(final List<File> fs) {
        Map<String, Integer> st = Utils.tags(this);
        int cur = -1; boolean any = false, first = true, mixed = false;
        for (File f : fs) {
            Integer c = st.get(f.getAbsolutePath());
            if (c != null) any = true;
            int v = c == null ? -1 : c;
            if (first) { cur = v; first = false; } else if (cur != v) mixed = true;
        }
        if (mixed) cur = -2;
        String title = fs.size() == 1 ? fs.get(0).getName() : fs.size() + " items";
        final int curF = cur;
        Sheets.tag(this, "Tag", title, cur, any, c0 -> {
            if (c0 == -3) { Sheets.newTag(this, idx -> applyTag(fs, idx)); return; }
            applyTag(fs, c0 == curF ? -1 : c0);   // tapping the colour that is already on = un-tag
        });
    }

    private void applyTag(final List<File> fs, final int c) {
        {
            Map<String, Integer> m = Utils.tags(this);
            for (File f : fs) { if (c < 0) m.remove(f.getAbsolutePath()); else m.put(f.getAbsolutePath(), c); }
            Utils.setTags(this, m); Utils.touch();
            toast(c < 0 ? "Tag removed" : Utils.TAG_NAMES[c] + " tag added");
            if (selecting) endSel();
            adapter.refreshTags();
            if ("tagged".equals(cat)) { buildTagChips(); load(); }
        }
    }

    // ---- "Tagged" screen: one filter chip per colour in use ----
    private int tagFilter = -1;
    private void buildTagChips() {
        if (!"tagged".equals(cat)) return;
        if (getIntent().hasExtra(X_TAG)) { appChips.setVisibility(View.GONE); return; }   // opened from a tag card: the heading already names it
        ChipGroup g = findViewById(R.id.app_chip_group);
        g.removeAllViews();
        Set<Integer> used = new TreeSet<>(Utils.tags(this).values());
        if (tagFilter >= 0 && !used.contains(tagFilter)) tagFilter = -1;
        if (used.size() < 2 && tagFilter < 0) { appChips.setVisibility(View.GONE); return; }   // nothing to filter yet
        appChips.setVisibility(View.VISIBLE);
        float dp = getResources().getDisplayMetrics().density;
        for (final int c : used) {
            Chip ch = (Chip) getLayoutInflater().inflate(R.layout.chip_filter, g, false);
            ch.setText(Utils.TAG_NAMES[c]);
            android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
            gd.setShape(android.graphics.drawable.GradientDrawable.OVAL); gd.setColor(Utils.TAG_COLORS[c]); gd.setSize((int) (14 * dp), (int) (14 * dp));
            ch.setChipIcon(gd); ch.setChipIconVisible(true); ch.setCheckedIconVisible(false);
            ch.setChecked(tagFilter == c);
            ch.setOnClickListener(v -> {
                tagFilter = tagFilter == c ? -1 : c;
                if (selecting) endSel();
                for (int k = 0; k < g.getChildCount(); k++) {   // same chips: only the picked one changes (no rebuild, no flicker)
                    View o = g.getChildAt(k);
                    if (o instanceof Chip) ((Chip) o).setChecked(o == v && tagFilter == c);
                }
                adapter.setItems(display());
                rv.stopScroll(); rv.scrollToPosition(0);   // a tag filter: start from the top
                Motion.showSoft(empty, adapter.count() == 0);
            });
            g.addView(ch);
        }
        Reorder.chips(this, g, "tagchips", "Tag order");
    }

    // ---------------- dialogs ----------------
    interface Check { String err(String s); }

    private Drawable tinted(int res) {
        Drawable d = AppCompatResources.getDrawable(this, res);
        if (d == null) return null;
        d = DrawableCompat.wrap(d.mutate());
        DrawableCompat.setTint(d, MaterialColors.getColor(this, com.google.android.material.R.attr.colorSecondary, 0xFF4A6360));
        return d;
    }

    /** Material 3 text dialog: outlined field, live validation, OK enabled only for a valid + changed name */
    private void prompt(String title, int icon, String label, final String init, boolean selectBase, String okText,
                        String helper, final Check chk, final Consumer<String> done) {
        prompt(title, icon, label, init, selectBase, okText, false, helper, chk, done);
    }

    private void prompt(String title, int icon, String label, final String init, boolean selectBase, String okText, final boolean allowSame,
                        String helper, final Check chk, final Consumer<String> done) {
        View v = getLayoutInflater().inflate(R.layout.dialog_input, null);
        final TextInputLayout til = v.findViewById(R.id.til);
        final TextInputEditText et = v.findViewById(R.id.et);
        til.setHint(label);
        if (helper != null) til.setHelperText(helper);
        et.setText(init);
        int dot = init.lastIndexOf('.');
        et.setSelection(0, selectBase && dot > 0 ? dot : init.length());
        final androidx.appcompat.app.AlertDialog d = new MaterialAlertDialogBuilder(this)
                .setTitle(title).setView(v)
                .setPositiveButton(okText, null).setNegativeButton("Cancel", null).create();
        d.setOnShowListener(x -> {
            final Button ok = d.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE);
            final Runnable validate = () -> {
                String s = et.getText() == null ? "" : et.getText().toString().trim();
                String err = s.isEmpty() ? null : chk.err(s);
                til.setError(err);
                ok.setEnabled(!s.isEmpty() && err == null && (allowSame || !s.equals(init)));
            };
            et.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence a, int b, int c, int e) { }
                @Override public void onTextChanged(CharSequence a, int b, int c, int e) { }
                @Override public void afterTextChanged(Editable e) { validate.run(); }
            });
            ok.setOnClickListener(y -> {
                if (!ok.isEnabled()) return;
                done.accept(et.getText().toString().trim());
                d.dismiss();
            });
            et.setOnEditorActionListener((tv, a, e) -> { if (ok.isEnabled()) ok.performClick(); return true; });
            validate.run();
            Utils.showKeyboard(d, et);
        });
        d.show();
    }

    private static String nameError(File dir, String n, File self) {
        if (n.contains("/") || n.contains("\u0000")) return "Name can't contain /";
        if (n.equals(".") || n.equals("..")) return "Invalid name";
        if (n.length() > 255) return "Name is too long";
        File t = new File(dir, n);
        if (t.exists() && !t.equals(self) && !(self != null && n.equalsIgnoreCase(self.getName()))) return "\"" + n + "\" already exists here";   // Photo.jpg -> photo.jpg is the same file on Android storage: allowed
        return null;
    }

    private void rename(final File f) {
        String ext = f.isFile() ? Utils.ext(f.getName()) : "";
        prompt(f.isDirectory() ? "Rename folder" : "Rename file", f.isDirectory() ? R.drawable.ic_f_folder : R.drawable.ic_f_draft,
                "Name", f.getName(), true, "Rename",
                ext.isEmpty() ? null : "Keep ." + ext + " at the end so the file still opens",
                n -> nameError(f.getParentFile(), n, f),
                n -> { if (selecting) endSel(); bg(() -> {   // renamed: leave selection mode
                    File t = new File(f.getParentFile(), n);
                    if ((t.exists() && !n.equalsIgnoreCase(f.getName())) || !f.renameTo(t)) { h.post(() -> toast("Rename failed")); return; }
                    Map<String, Integer> st = Utils.tags(this);
                    Utils.retag(st, f.getAbsolutePath(), t.getAbsolutePath()); Utils.setTags(this, st);
                    List<String> p = new ArrayList<>(); Utils.collect(f, p); Utils.collect(t, p); scan(p);
                    h.post(() -> toast("Renamed"));
                }); });
    }

    private void newFolder() {
        prompt("New folder", R.drawable.ic_f_create_new_folder, "Folder name", "", false, "Create", null,
                n -> nameError(cur, n, null),
                n -> bg(() -> {
                    File f = new File(cur, n);
                    if (!f.mkdirs()) h.post(() -> toast("Couldn't create folder"));
                }));
    }

    // ---------------- details / zip ----------------
    private String pretty(String path) {
        String base = Environment.getExternalStorageDirectory().getPath();
        return path.startsWith(base) ? "Device storage" + path.substring(base.length()) : path;
    }

    private void details(final List<File> fs) { if (fs.size() == 1) InfoPanel.show(this, fs.get(0)); else InfoPanel.show(this, fs); }

    /** Compress: asks which type to make (zip, 7z, tar.gz, tar.zst) and, for zip / 7z, an optional password, then packs next to the first item */
    private void zip(final List<File> fs) {
        ArchiveKit.chooseFormat(this, (fmt, opts) -> {
            final File dir = fs.get(0).getParentFile();
            String base = fs.size() == 1 ? fs.get(0).getName() : "Archive";
            if (fs.size() == 1 && fs.get(0).isFile()) { int dot = base.lastIndexOf('.'); if (dot > 0) base = base.substring(0, dot); }
            final File out = ArchiveKit.outFile(dir, base, fmt);
            toast("Compressing…");
            bg(() -> {
                ArchiveKit.compress(fs, out, fmt, opts);
                List<String> p = new ArrayList<>(); p.add(out.getAbsolutePath()); scan(p);
                h.post(() -> toast(opts != null ? "Created " + out.getName() + " (protected)" : "Created " + out.getName()));
            });
        });
    }

    /** Extract: only ever for ONE archive (zip, 7z, rar, tar.gz, tar.zst; several selected show no Extract); always asks "Extract to" first, then the password if it has one */
    private void unzipAll(final List<File> fs) {
        if (fs.size() != 1) return;
        final File zf = fs.get(0);
        ZipPrompt.chooseDest(this, zf, dest -> {
            toast("Extracting…");
            bg(() -> {
                File d = null;
                try { d = ArchiveKit.extract(zf, dest, ArchiveKit.asker(this)); } catch (Exception ex) { Utils.log(ex); }
                if (d != null) { List<String> p = new ArrayList<>(); Utils.collect(d, p); scan(p); }
                final File fl = d;
                h.post(() -> { if (fl == null) toast(ArchiveKit.failText()); else ZipPrompt.extracted(this, fl); });
            });
        });
    }

    // ---------------- toolbar menu ----------------
    @Override public boolean onCreateOptionsMenu(Menu m) {
        getMenuInflater().inflate(R.menu.menu_browse, m);
        getMenuInflater().inflate(R.menu.menu_select, m);
        return true;
    }
    /** the animated capsule search (grows out of the search icon) is used by the Recycle bin, WhatsApp, tag folders and Apps */
    private boolean capSearch() { return bin() || wa() || tagged() || apps(); }
    private boolean imeShown() {
        androidx.core.view.WindowInsetsCompat w = androidx.core.view.ViewCompat.getRootWindowInsets(getWindow().getDecorView());
        return w != null && w.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime());
    }

    // ---------------- Recycle bin search: the bar grows out of the search icon (same motion as the Recent / Tags pages) ----------------
    private String binQuery = "";
    private boolean binOpen; private int binKbToken;
    private MaterialCardView binCard;
    private EditText binEt;
    private View binClose;
    private android.animation.ValueAnimator binAnim;
    private OnBackPressedCallback binBack;
    private int binStartW, binStartEnd, binEndW;

    private void buildBinCard(androidx.appcompat.widget.Toolbar tb) {
        final float d = getResources().getDisplayMetrics().density;
        int onSurf = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, 0xFF1A1C1B);
        int onVar = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF666666);
        binCard = new MaterialCardView(this);
        binCard.setCardBackgroundColor(Utils.raisedColor(this));   // one tonal step above the toolbar, so the bar is visible like on Tags / Recent
        binCard.setRadius(24 * d); binCard.setCardElevation(0f); binCard.setStrokeWidth(0);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding((int) (10 * d), 0, (int) (6 * d), 0);
        ImageView ic = new ImageView(this);
        ic.setImageResource(R.drawable.ic_search);
        ic.setImageTintList(android.content.res.ColorStateList.valueOf(onSurf));
        ic.setPadding((int) (7 * d), (int) (7 * d), (int) (7 * d), (int) (7 * d));
        row.addView(ic, new LinearLayout.LayoutParams((int) (36 * d), (int) (36 * d)));
        binEt = new EditText(this); binEt.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        binEt.setBackground(null); binEt.setSingleLine(true); binEt.setHint("Search in Bin");
        binEt.setTextColor(onSurf); binEt.setHintTextColor(onVar); binEt.setTextSize(16);
        binEt.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        binEt.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        binEt.setPadding((int) (6 * d), 0, (int) (6 * d), 0);
        binEt.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence a, int b, int c, int e) { }
            @Override public void onTextChanged(CharSequence a, int b, int c, int e) { }
            @Override public void afterTextChanged(android.text.Editable e) { binSearch(e.toString()); }
        });
        binEt.setOnEditorActionListener((v, id, ev) -> { binKbToken++; Utils.dropFocus(this, binEt); return true; });
        row.addView(binEt, new LinearLayout.LayoutParams(0, -1, 1f));
        ImageButton x = new ImageButton(this);
        x.setImageResource(R.drawable.ic_close);
        x.setImageTintList(android.content.res.ColorStateList.valueOf(onVar));
        x.setBackgroundResource(R.drawable.bg_more_ripple);
        x.setContentDescription("Close search");
        x.setOnClickListener(v -> binSearchToggle(false));
        binClose = x;
        row.addView(x, new LinearLayout.LayoutParams((int) (36 * d), (int) (36 * d)));
        binCard.addView(row, new FrameLayout.LayoutParams(-1, -1));
        binCard.setVisibility(View.GONE);
        tb.addView(binCard, new androidx.appcompat.widget.Toolbar.LayoutParams((int) (48 * d), (int) (48 * d), android.view.Gravity.END | android.view.Gravity.CENTER_VERTICAL));
        binBack = new OnBackPressedCallback(false) {
            @Override public void handleOnBackPressed() {
                if (Utils.keyboardUp(BrowserActivity.this, binEt)) { binKbToken++; Utils.dropFocus(BrowserActivity.this, binEt); }   // 1st back: keyboard + cursor go at once
                else binSearchToggle(false);                                                         // 2nd back: search closes
            }
        };
        getOnBackPressedDispatcher().addCallback(this, binBack);
    }

    private void binTitleAlpha(androidx.appcompat.widget.Toolbar tb, float a) {
        for (int k = 0; k < tb.getChildCount(); k++) { View c = tb.getChildAt(k); if (c instanceof TextView) c.setAlpha(a); }
    }

    /** the toolbar's back arrow is the only ImageButton that sits directly in the toolbar; while the search bar is open it is gone */
    private void binNavAlpha(androidx.appcompat.widget.Toolbar tb, float a) {
        for (int k = 0; k < tb.getChildCount(); k++) {
            View c = tb.getChildAt(k);
            if (c instanceof ImageButton && c != binCard) {
                c.setAlpha(a);
                c.setVisibility(a <= 0f ? View.INVISIBLE : View.VISIBLE);   // invisible = can't be tapped through the search bar
            }
        }
    }

    /** keyboard: asked again a few times, because on some phones the first request comes before the field is ready */
    private void binShowKb() {
        final android.view.inputmethod.InputMethodManager m = (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (m == null || binEt == null) return;
        final int tok = ++binKbToken;
        for (long dl : new long[]{0, 120, 320, 650}) binEt.postDelayed(() -> {
            if (!binOpen || selecting || tok != binKbToken) return;   // closed / dropped meanwhile: never bring the keyboard back
            if (!binEt.hasFocus()) binEt.requestFocus();
            m.showSoftInput(binEt, 0);
        }, dl);
    }

    private void binSearchToggle(final boolean open) {
        if (open == binOpen || (binAnim != null && binAnim.isRunning())) return;
        final androidx.appcompat.widget.Toolbar tb = findViewById(R.id.toolbar);
        final float d = getResources().getDisplayMetrics().density;
        if (binCard == null) buildBinCard(tb);
        final androidx.appcompat.widget.Toolbar.LayoutParams lp = (androidx.appcompat.widget.Toolbar.LayoutParams) binCard.getLayoutParams();
        final int endMargin = (int) (8 * d);
        if (open) {
            final int tbW = tb.getWidth();
            int iw = (int) (48 * d), iend = (int) (56 * d);
            View icon = tb.findViewById(R.id.action_search);
            if (icon != null && icon.getWidth() > 0) {   // the bar starts exactly where the search icon is
                int[] a = new int[2], t = new int[2];
                icon.getLocationInWindow(a); tb.getLocationInWindow(t);
                iw = icon.getWidth(); iend = tbW - (a[0] - t[0] + iw);
            }
            binStartW = iw; binStartEnd = Math.max(0, iend); binEndW = tbW - (int) (16 * d);   // no back arrow: the bar takes the whole width
            binEt.setText("");
            binEt.setHint(apps() ? "Search apps" : wa() ? "Search WhatsApp" : tagged() ? "Search in " + (tagFilter >= 0 && tagFilter < Utils.TAG_NAMES.length ? Utils.TAG_NAMES[tagFilter] : "tagged files") : "Search in Bin");
            lp.width = binStartW; lp.setMarginEnd(binStartEnd);
            binCard.setLayoutParams(lp);
            binCard.setAlpha(0f); binClose.setAlpha(0f);
            binCard.setVisibility(View.VISIBLE);
            menuStrip(false);
            binEt.requestFocus();
            binShowKb();
        } else {
            binEt.setText("");
            binKbToken++; Utils.dropFocus(this, binEt);
        }
        binOpen = open;
        binBack.setEnabled(open && !selecting);
        binAnim = android.animation.ValueAnimator.ofFloat(open ? 0f : 1f, open ? 1f : 0f);
        binAnim.setDuration(open ? 340 : 280); binAnim.setInterpolator(Motion.SOFT);
        binAnim.addUpdateListener(x -> {
            float f = (Float) x.getAnimatedValue();
            lp.width = Math.round(binStartW + (binEndW - binStartW) * f);
            lp.setMarginEnd(Math.round(binStartEnd + (endMargin - binStartEnd) * f));
            binCard.setAlpha(Math.min(1f, f * 4f));
            binClose.setAlpha(Math.max(0f, (f - .5f) * 2f));
            binTitleAlpha(tb, 1f - Math.min(1f, f * 2.4f));
            float na = 1f - Math.min(1f, f * 2.4f);
            for (int k = 0; k < tb.getChildCount(); k++) { View c = tb.getChildAt(k); if (c instanceof ImageButton && c != binCard) { c.setAlpha(na); c.setVisibility(na <= 0f ? View.INVISIBLE : View.VISIBLE); } }
            binCard.setLayoutParams(lp);
        });
        binAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator an) {
                binAnim = null;
                if (open) { binEt.requestFocus(); binEt.setSelection(binEt.length()); binShowKb(); }
                else {
                    binCard.setVisibility(View.GONE);
                    binTitleAlpha(tb, 1f);
                    binNavAlpha(tb, 1f);
                    menuStrip(true);
                    invalidateOptionsMenu();
                }
            }
        });
        binAnim.start();
    }

    /** a file was long-pressed while the bin search was open: the bar steps aside for the selection toolbar, and comes back after */
    private void binSelUi(boolean sel) {
        if (!binOpen || binCard == null) return;
        androidx.appcompat.widget.Toolbar tb = findViewById(R.id.toolbar);
        if (sel) Utils.hideKeyboard(this);
        binCard.setVisibility(sel ? View.GONE : View.VISIBLE);
        binTitleAlpha(tb, sel ? 1f : 0f);
        binNavAlpha(tb, sel ? 1f : 0f);   // selecting: the close (x) icon is needed; back to searching: no arrow again
        menuStrip(sel);
        if (binBack != null) binBack.setEnabled(!sel);
    }

    private void binSearch(String q) {
        if (wa()) { waSearch(q); return; }
        if (apps()) { appSearch(q); return; }
        if (tagged()) { pathSearch(q); return; }
        String n = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        if (n.equals(binQuery)) return;
        binQuery = n;
        if (selecting) endSel();
        SlideInAnimator.mute(700);
        if (pAd != null) for (FileAdapter a : pAd) a.setHighlight(n.isEmpty() ? null : new String[]{n});
        if (raw != null) applyBin();
        RecyclerView cr = curRv();
        if (cr != null) { cr.scrollToPosition(0); Motion.riseRows(cr); }   // search results always rise from below
    }
    /** shows / hides the row of toolbar icons as one view (used while the search bar is open) */
    private void menuStrip(boolean show) {
        androidx.appcompat.widget.Toolbar tb = findViewById(R.id.toolbar);
        for (int k = 0; k < tb.getChildCount(); k++) {
            View c = tb.getChildAt(k);
            if (c instanceof androidx.appcompat.widget.ActionMenuView) c.setVisibility(show ? View.VISIBLE : View.GONE);
        }
    }
    /** the search of a folder looks only inside THIS folder (and the folders under it) */
    private void openFolderSearch() {
        Intent in = new Intent(this, SearchActivity.class).putExtra("home", true);
        if (cur != null) in.putExtra("root", cur.getAbsolutePath());
        startActivity(in);
    }
    private void pathSearch(String q) {
        String n = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        if (n.equals(pathQuery)) return;
        pathQuery = n;
        if (selecting) endSel();
        SlideInAnimator.mute(700);
        adapter.setHighlight(n.isEmpty() ? null : new String[]{n});
        adapter.setItems(display());
        Motion.showSoft(empty, adapter.count() == 0);
        updateCount();
        rv.scrollToPosition(0);
        if (adapter.count() > 0) Motion.riseRows(rv);   // search results always rise from below
    }
    // ---- apps: search by app name inside this screen only (installed / system / APK files) ----
    private String appQuery = "";
    private List<FileItem> appShown(List<FileItem> src) {
        if (appQuery.isEmpty() || src == null) return src;
        List<FileItem> o = new ArrayList<>();
        for (FileItem i : src) if (i.name != null && i.name.toLowerCase(Locale.ROOT).contains(appQuery)) o.add(i);
        return o;
    }
    private void appSearch(String q) {
        String n = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        if (n.equals(appQuery)) return;
        appQuery = n;
        if (selecting) endSel();
        SlideInAnimator.mute(700);
        for (int p = 0; p < pAd.length; p++) {
            pAd[p].setHighlight(n.isEmpty() ? null : new String[]{n});
            List<FileItem> src = pRaw.get(p);
            if (src == null) continue;
            List<FileItem> d = appShown(src);
            if (pAd[p].items.isEmpty()) pAd[p].setItems(d); else pAd[p].update(d);
            pAd[p].refreshTags();
        }
        updateAllPageStates();
        RecyclerView cr = curRv();
        if (cr != null) { cr.scrollToPosition(0); Motion.riseRows(cr); }   // search results always rise from below
    }
    private void waSearch(String q) {
        String n = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        if (n.equals(waQuery)) return;
        waQuery = n;
        if (selecting) endSel();
        SlideInAnimator.mute(700);
        if (pAd != null) for (FileAdapter a : pAd) a.setHighlight(n.isEmpty() ? null : new String[]{n});
        applyWa();
        RecyclerView cr = curRv();
        if (cr != null) { cr.scrollToPosition(0); Motion.riseRows(cr); }   // search results always rise from below
    }
    private void prepSel(Menu m) {
            boolean b = bin();
            for (int k = 0; k < m.size(); k++) {
                MenuItem mi = m.getItem(k);
                if (mi.getGroupId() != R.id.grp_select) continue;
                int mid = mi.getItemId();
                boolean binOnly = mid == R.id.action_binrestore || mid == R.id.action_bindelete;
                mi.setVisible(b ? (binOnly || mid == R.id.action_all) : !binOnly);
            }
            if (!b) {
                m.findItem(R.id.action_rename).setVisible(adapter.sel.size() == 1);
                boolean anyFile = false;
                for (FileItem s : adapter.sel) if (!s.dir && s.pkg == null) { anyFile = true; break; }
                boolean onlyFiles = true;
                for (FileItem s2 : adapter.sel) if (s2.pkg != null) { onlyFiles = false; break; }
                // like Google Files: files -> share + delete (+ QuickChat); folders (or folders + files) -> one "move to" icon
                m.findItem(R.id.action_qc).setVisible(onlyFiles && Utils.qcInstalled(this));
                m.findItem(R.id.action_share).setVisible(onlyFiles);
                boolean one = adapter.sel.size() == 1;
                FileItem first = one ? adapter.sel.iterator().next() : null;
                m.findItem(R.id.action_details).setVisible(true);
                m.findItem(R.id.action_bubble).setVisible(onlyFiles && !safe);   // real files / folders only (not apps), never from the Safe folder
                m.findItem(R.id.action_openwith).setVisible(one && first != null && !first.dir && first.pkg == null);   // any single file: open it with another app
                m.findItem(R.id.action_shortcut).setVisible(one && first != null && first.pkg == null && first.file != null && first.file.exists());   // one file / folder: home-screen shortcut (never for 2 or more)
                boolean allZip = !adapter.sel.isEmpty();   // only archives (zip, 7z, rar, tar.gz, tar.zst) selected: "Extract"; archive + anything else: "Compress"
                for (FileItem s3 : adapter.sel) if (s3.dir || s3.pkg != null || ArchiveKit.type(s3.name) == ArchiveKit.NONE) { allZip = false; break; }
                // several archives selected: neither Compress nor Extract; exactly one archive: Extract; anything else: Compress
                m.findItem(R.id.action_zip).setVisible(!allZip);
                m.findItem(R.id.action_unzip).setVisible(allZip && adapter.sel.size() == 1);
                m.findItem(R.id.action_safe).setVisible(!safe);
                m.findItem(R.id.action_restore).setVisible(safe);
            }
    }
    @Override public boolean onPrepareOptionsMenu(Menu m) {
        if (capSearch() && binOpen && !selecting) return true;   // the bin search bar is open: the icon strip stays hidden   // searching: leave everything as it is (the icon strip is hidden)
        m.setGroupVisible(R.id.grp_browse, !selecting);
        m.setGroupVisible(R.id.grp_select, selecting);
        if (selecting) {
            prepSel(m);
            boolean as = appSel();   // apps: share + 3 dots (select all, compress) in the heading; everything else: select all
            for (int k = 0; k < m.size(); k++) {
                MenuItem mi = m.getItem(k);
                if (mi.getGroupId() != R.id.grp_select) continue;
                int mid = mi.getItemId();
                mi.setVisible(as ? (mid == R.id.action_share || mid == R.id.action_appmore) : mid == R.id.action_all);
            }
            MenuItem allItem = m.findItem(R.id.action_all);   // everything ticked: the empty circle becomes a filled tick
            if (allItem != null) allItem.setIcon(adapter.count() > 0 && adapter.sel.size() >= adapter.count() ? R.drawable.ic_sel_all_on : R.drawable.ic_sel_all);
        } else {
            m.findItem(R.id.action_emptybin).setVisible(bin() && raw != null && !raw.isEmpty());
            m.findItem(R.id.action_sort).setVisible(!pathMode() && "tagged".equals(cat) && !getIntent().hasExtra(X_TAG));   // folders: the filter sits under the path
            boolean boxSearch = pathMode() && crumbBar != null && crumbBar.getParent() instanceof androidx.appcompat.widget.Toolbar;   // horizontal folders: the search box replaces the search button
            m.findItem(R.id.action_search).setVisible((mediaCat() || wa() || tagged() || pathMode() || bin() || apps()) && !pick && !boxSearch);
            MenuItem vi = m.findItem(R.id.action_view);
            vi.setVisible(true);   // grid / list icon in the heading of every file page (folders, albums, apps, bin, pick)
            vi.setIcon(grid ? R.drawable.ic_view_list : R.drawable.ic_grid_view);
        }
        return true;
    }
    @Override public boolean onOptionsItemSelected(MenuItem it) {
        int id = it.getItemId();
        if (selecting && selAction(it)) return true;
        if (id == R.id.action_emptybin) confirmEmptyBin();
        else if (id == R.id.action_search && capSearch()) binSearchToggle(true);
        else if (id == R.id.action_search && pathMode()) openFolderSearch();   // folders: the same search screen as on Home; back returns to this folder as it was
        else if (id == R.id.action_search) {
            int pre = "images".equals(cat) ? 0 : "videos".equals(cat) ? 1 : "audio".equals(cat) ? 2 : "docs".equals(cat) ? 3 : wa() ? tabType : -1;
            SearchActivity.warmNow();
            startActivity(new Intent(this, SearchActivity.class).putExtra("preset", pre));
        }
        else if (id == R.id.action_view) Motion.switchLayout(curRv(), () -> { grid = !grid; saveGrid(); applyLayout(); invalidateOptionsMenu(); });   // the list fades out, the heavy switch runs while it is invisible, the new layout fades in (one layer)
        else if (id == R.id.action_sort) {
            View anchor = findViewById(R.id.action_sort);
            showSortPopup(anchor != null ? anchor : findViewById(R.id.toolbar));
        }
        else return super.onOptionsItemSelected(it);
        return true;
    }

    private void updateCount() {
        if (crumbCount == null || adapter == null) return;
        int n = adapter.count();
        crumbCount.setText(n + (n == 1 ? " item in total" : " items in total"));
    }

    /** the filter button under the path: name of the applied sort + its direction (arrow) + "v" */
    private void updateSortLabel() {
        if (crumbFilter == null) return;
        TextView t = crumbFilter.findViewById(R.id.crumb_filter_label);
        ImageView d = crumbFilter.findViewById(R.id.crumb_filter_dir);
        if (t == null || d == null) return;
        final boolean rev;
        if (bin()) {   // Recycle bin: its own list of sorts, "Time to deletion" by default
            rev = binSortRev();
            t.setText(BIN_SORT[binSortIdx()]);
        } else {
            String[] names = {"File name", "Date modified", "Size", "Type"};   // by stored sort id: 0 name, 1 date, 2 size, 3 type
            int s = curSort();
            rev = curRev();
            t.setText(names[s >= 0 && s < names.length ? s : 0]);
        }
        d.setImageResource(R.drawable.ic_arrow_down);
        float rot = rev ? 180f : 0f;   // the arrow flips smoothly when the direction changes
        if (d.getTag() == null) { d.setRotation(rot); d.setTag(Boolean.TRUE); }
        else d.animate().cancel();
        if (d.getRotation() != rot) d.animate().rotation(rot).setDuration(180).setInterpolator(Motion.SOFT).start();
    }

        private Sheets.SortGlide showSortPopup(View anchor) {
        final int[] map = {0, 1, 3, 2};   // list order: name, date, type, size  ->  stored sort id
        int stored = curSort(), ui = 0;
        for (int k = 0; k < map.length; k++) if (map[k] == stored) ui = k;
        return Sheets.sortPopup(this, anchor, new String[]{"File name", "Date modified", "Type", "Size"}, ui,
                curRev(), (idx, rev) -> {
            saveSort(map[idx], rev);
            adapter.sortHint = map[idx] == 3 ? 0 : map[idx];
            updateSortLabel();
            h.postDelayed(this::load, 190);   // the arrow finishes flipping first, then the list reloads (no stutter)
        });
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
