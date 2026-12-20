package com.fm.files;

import android.app.KeyguardManager;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.HapticFeedbackConstants;
import android.view.View;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.*;
import androidx.viewpager2.widget.ViewPager2;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.card.MaterialCardView;
import java.io.File;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends FmActivity {
    @Override protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Utils.noSplitLand(base)); }   // split screen: never the horizontal layout
    private RecyclerView rv;
    private View perm, searchBar, home, searchFab;
    private ViewPager2 pager;
    private View capsule;      // the bottom navigation on screen (capsule or classic bar)
    private NavBar nav;
    private int navApplied = -1;
    private static final String[] NAV_NAMES = {"Files", "Recent", "Tags"};
    private static final int[] NAV_ICONS = {R.drawable.ic_folder, R.drawable.ic_history, R.drawable.ic_tag};
    private int[] ord = {0, 1, 2}, inv = {0, 1, 2};   // pager position <-> page (0 Files, 1 Recent, 2 Tags), fixed order
    private RecentPage recentPage;
    private TagsPage tagsPage;
    private View[] pages;
    private boolean jumping, navHidden;
    private boolean selLock;   // horizontal: files are selected on Recent / Tags - the rail stays, but changing the page asks first
    private android.animation.ValueAnimator jumpAnim;
    private HomeAdapter ad, rvAd;
    private String volKey = "";
    // background work (storage numbers, folder sizes) runs on its own thread at normal priority (it starts only after the first frame)
    private final ExecutorService ex = new java.util.concurrent.ThreadPoolExecutor(1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
            new java.util.concurrent.LinkedBlockingQueue<Runnable>(), r -> new Thread(r, "home-bg"), new java.util.concurrent.ThreadPoolExecutor.DiscardPolicy());
    private static List<Utils.Vol> lastVols;   // survives while the process lives: coming back from recents draws from it, the fresh numbers follow
    private final Handler h = new Handler(Looper.getMainLooper());
    private ActivityResultLauncher<Intent> authLauncher, folderLauncher;
    interface FolderCb { void on(File dir); }
    private FolderCb folderCb;

    /** opens the folder picker (Move to / Copy to) and hands back the chosen folder */
    void pickFolder(String title, boolean cut, FolderCb cb) { pickFolder(title, cut, null, cb); }

    void pickFolder(String title, boolean cut, String okLabel, FolderCb cb) {
        folderCb = cb;
        Intent in = new Intent(this, BrowserActivity.class)
                .putExtra(BrowserActivity.X_MODE, "path")
                .putExtra(BrowserActivity.X_PATH, android.os.Environment.getExternalStorageDirectory().getPath())
                .putExtra(BrowserActivity.X_TITLE, title)
                .putExtra("pick", true).putExtra("pick_cut", cut);
        if (okLabel != null) in.putExtra("pick_ok", okLabel);
        folderLauncher.launch(in);
    }
    // folder sizes are remembered between visits: shown instantly, recomputed only when files changed (or after 2 min)
    private static final Map<String, String> SUBS = new HashMap<>();
    private static long sizesAt, sizesVer = -1;

    private AvatarView avatar;
    private ControlPanel ctrl;   // top capsule + swipe-down quick folders panel
    private View homeContent;    // the home page itself (its top padding is the room for the quick-folders line)
    private View statusFill;   // portrait: a view at the very top of the screen (under the status bar) that takes the colour of the "N selected" heading
    private View landBand;       // horizontal: a view behind the pages, from the very top of the screen to the bottom of the "N selected" heading, edge to edge; it takes the heading's colour
    private int landTop, landHead;
    private int navInset;        // gesture navigation: height of the bar the content now runs behind (0 with 3-button navigation)
    /** the QuickChat icon next to the profile picture: opens QuickChat, or a popup when it is not installed */
    private void openQuickChat() {
        Intent i = getPackageManager().getLaunchIntentForPackage(Utils.QC_PKG);
        if (i == null) {
            Sheets.confirm(this, "QuickChat is not installed", "QuickChat is not installed on your phone.", "OK", false, null);
            return;
        }
        try { startActivity(i); }
        catch (Exception e) { Sheets.confirm(this, "QuickChat can't open", "Something went wrong while opening QuickChat.", "OK", false, null); }
    }

    private final Runnable onProfile = () -> { if (avatar != null) avatar.refresh(); };   // changed here or in QuickChat

    @Override protected void onStart() {
        super.onStart();
        Profile.addListener(onProfile);
        if (!booted) afterFirstFrame(() -> Profile.sync(this));   // opening: after the first frame
        else { h.removeCallbacks(syncProfile); h.postDelayed(syncProfile, PageAnim.settleMs(this)); }   // coming back from a page that is sliding out: not at the start of the slide (it wakes a thread + may repaint the profile picture)
        if (avatar != null) avatar.refresh();
    }

    private final Runnable syncProfile = () -> { if (!isFinishing() && !isDestroyed()) Profile.sync(this); };

    @Override protected void onStop() {
        super.onStop();
        h.removeCallbacks(syncProfile);
        Profile.removeListener(onProfile);
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Utils.bars(this);
        setContentView(R.layout.activity_main);
        if (Utils.isLand(this)) railEdgeToEdge(); else portraitEdgeToEdge();
        homeContent = getLayoutInflater().inflate(R.layout.page_home, null);
        // vertical: long press on the eagle (top left of the heading) opens the app in the system's floating bubble
        final View homeEagle = homeContent.findViewById(R.id.home_eagle);
        if (homeEagle != null && !(this instanceof BubbleMainActivity)) {
            homeEagle.setOnLongClickListener(v -> {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                FloatKit.open(MainActivity.this);
                return true;
            });
        }
        // a little room above the heading for the capsule
        homeContent.setPadding(homeContent.getPaddingLeft(), Math.round(10 * getResources().getDisplayMetrics().density), homeContent.getPaddingRight(), homeContent.getPaddingBottom());
        // the quick-folders pull-down works from the top edge down to the bottom of the heading row (search icon + profile picture included)
        final android.widget.FrameLayout homeWrap = new android.widget.FrameLayout(this) {
            private int zoneBottom() {
                View row = findViewById(R.id.search_row);
                if (row == null || row.getHeight() == 0) return Math.round(80 * getResources().getDisplayMetrics().density);
                int[] a = new int[2], b = new int[2];
                row.getLocationInWindow(a); getLocationInWindow(b);
                int bottom = a[1] - b[1] + row.getHeight();
                // v328: vertical phone - while the list is at its very top, a swipe down on the device storage card (everything above the
                // "Categories" heading) pulls the quick folders down too. Scrolled list = the swipe scrolls the list as before.
                try {
                    if (!Utils.isLand(MainActivity.this) && rv != null && rvAd != null && !rv.canScrollVertically(-1)) {
                        for (int k = 0; k < rvAd.items.size(); k++) {
                            if (rvAd.items.get(k).type != HomeItem.HEADER) continue;
                            RecyclerView.ViewHolder vh = rv.findViewHolderForAdapterPosition(k);
                            if (vh != null) {
                                int[] c = new int[2];
                                vh.itemView.getLocationInWindow(c);
                                bottom = Math.max(bottom, c[1] - b[1]);
                            }
                            break;
                        }
                    }
                } catch (Throwable ignored) { Utils.log(ignored); }
                return bottom;
            }
            @Override public boolean onInterceptTouchEvent(android.view.MotionEvent e) {
                return (ctrl != null && ctrl.pullIntercept(e, zoneBottom())) || super.onInterceptTouchEvent(e);
            }
            @Override public boolean onTouchEvent(android.view.MotionEvent e) {
                return (ctrl != null && ctrl.pullTouch(e)) || super.onTouchEvent(e);
            }
        };
        homeWrap.addView(homeContent, new android.widget.FrameLayout.LayoutParams(-1, -1));
        ctrl = new ControlPanel(this, new ControlPanel.Host() {
            @Override public void pickFolder() {
                MainActivity.this.pickFolder("Select folder", false, "Select this folder", dir -> ctrl.addFolder(dir));
            }
            @Override public void openFolder(File dir) {
                startActivity(new Intent(MainActivity.this, BrowserActivity.class)
                        .putExtra(BrowserActivity.X_TITLE, dir.getName())
                        .putExtra(BrowserActivity.X_MODE, "path")
                        .putExtra(BrowserActivity.X_PATH, dir.getPath()));
            }
            @Override public void onOpenChanged(boolean open) {   // no page swipe while the panel is open
                if (pager != null) pager.setUserInputEnabled(!open && swipeOk() && !navHidden && !selLock && !jumping && Utils.hasAccess(MainActivity.this));
            }
            @Override public void onFirstOpened() { firstQuickLineHint(); }
        });
        homeWrap.addView(ctrl, new android.widget.FrameLayout.LayoutParams(-1, -1));
        applyQuickLine();
        home = homeWrap;
        searchBar = home.findViewById(R.id.search_bar);
        avatar = home.findViewById(R.id.btnProfile);
        avatar.setOnClickListener(v -> startActivity(new Intent(this, ProfileActivity.class)));
        home.findViewById(R.id.btn_quickchat).setOnClickListener(v -> openQuickChat());
        rv = home.findViewById(R.id.rv);
        if (b != null) { homePos = b.getInt("hp", -1); homeOff = b.getInt("ho", 0); }   // light / dark switch: Home stays where it was scrolled
        perm = home.findViewById(R.id.perm);
        recentPage = new RecentPage(this);
        tagsPage = new TagsPage(this);
        if (b != null) { recentPage.type = b.getInt("rt", -1); tagsPage.filter = b.getInt("tf", -1); tagsPage.sort = b.getInt("ts", 0); recentPage.restoreState(b, "rp"); tagsPage.restoreState(b, "tp"); }
        setupPager();
        if (b != null) {   // light/dark switch recreates the activity: stay on the same tab, no animation
            int pg = inv[Math.max(0, Math.min(2, b.getInt("pg", 0)))];
            pager.setCurrentItem(pg, false);
            nav.setProgress(pg, 0f);
        } else {   // fresh start: the page chosen in Settings
            int sp = Profile.startPage(this);
            if (sp == 3) sp = Utils.prefs(this).getInt("last_page", 0);
            if (sp > 0 && sp < 3) {
                pager.setCurrentItem(inv[sp], false);
                nav.setProgress(inv[sp], 0f);
            }
        }
        if (!Utils.isLand(this)) ((MaterialCardView) searchBar).setCardBackgroundColor(android.graphics.Color.TRANSPARENT);   // no background behind the search icon (horizontal: a real search box)
        final View.OnClickListener openSearch = v -> { SearchActivity.warmNow(); startActivity(new Intent(this, SearchActivity.class).putExtra("home", true)); };
        searchBar.setOnClickListener(openSearch);
        searchFab = findViewById(R.id.search_fab);   // portrait: round search button at the bottom left, next to the capsule
        if (searchFab != null) { styleSearchFab(); searchFab.setOnClickListener(openSearch); syncSearchFab(); }
        home.findViewById(R.id.grant).setOnClickListener(v -> requestAccess());

        ad = new HomeAdapter(new HomeAdapter.Listener() {
            @Override public void onClick(HomeItem i) { openItem(i); }
            @Override public void onOrderChanged() { saveOrder(); }
            @Override public void onOthers(HomeItem i) { showOtherStorages(); }
        });
        rvAd = ad;
        final boolean land = Utils.isLand(this);
        if (!land) {
        GridLayoutManager gm = new SafeGridManager(this, 2);
        gm.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override public int getSpanSize(int p) { return p >= 0 && p < ad.items.size() && ad.items.get(p).type == HomeItem.CARD ? 1 : 2; }
        });
        rv.setLayoutManager(gm);
        }
        if (!land) {
        rv.setAdapter(ad);
        rv.setItemViewCacheSize(10);
        RecyclerView.ItemAnimator ia = rv.getItemAnimator();
        if (ia instanceof SimpleItemAnimator) { ((SimpleItemAnimator) ia).setSupportsChangeAnimations(false); }
        if (ia != null) ia.setMoveDuration(200);   // the other cards glide to their new place
        }
        // other screens switch clipping off on the parents (edge-to-edge / status bar bleed), so the cards drew OVER the "Falco Files" heading while scrolling.
        // The list is clipped at its own top edge (sides and bottom stay free, as before), whatever the parents do.
        rv.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, orr, ob) -> {
            int w = r - l, h = bt - t;
            android.graphics.Rect cb = v.getClipBounds();
            if (cb == null || cb.right != 2 * w || cb.bottom != h + 4000) v.setClipBounds(new android.graphics.Rect(-w, 0, 2 * w, h + 4000));
        });
        rv.setClipChildren(true);

        if (Utils.isLand(this)) setupLandHome(); else attachDrag(rv, ad);

        folderLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), r -> {
            if (r.getResultCode() == RESULT_OK && r.getData() != null && folderCb != null) {
                String d = r.getData().getStringExtra(BrowserActivity.X_PATH);
                if (d != null) folderCb.on(new File(d));
            }
        });
        authLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), r -> {
            if (r.getResultCode() == RESULT_OK) launchSafe();
        });
        // very first start: the feature tour (swipe through the main features, animated). Settings > Navigation > App tour shows it again.
        if (b == null && TourActivity.due(this)) {   // first start: the full tour; after an update: only the pages that are new
            startActivity(new Intent(this, TourActivity.class));
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        }
    }

    /** long press -> drag & reorder (only inside the same section); the list never scrolls while a card is dragged */
    private void attachDrag(final RecyclerView host, final HomeAdapter a0) {
        new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(
                ItemTouchHelper.UP | ItemTouchHelper.DOWN | ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT, 0) {
            @Override public int getDragDirs(@NonNull RecyclerView r, @NonNull RecyclerView.ViewHolder vh) {
                int p = vh.getBindingAdapterPosition();
                if (p < 0 || a0.items.get(p).type == HomeItem.HEADER || a0.items.get(p).type == HomeItem.STORAGE) return 0;   // header + storage card stay put
                return super.getDragDirs(r, vh);
            }
            private long lastSwap;
            @Override public boolean onMove(@NonNull RecyclerView r, @NonNull RecyclerView.ViewHolder vh, @NonNull RecyclerView.ViewHolder t) {
                int a = vh.getBindingAdapterPosition(), c = t.getBindingAdapterPosition();
                if (a < 0 || c < 0) return false;
                HomeItem x = a0.items.get(a), y = a0.items.get(c);
                if (x.type == HomeItem.HEADER || y.type == HomeItem.HEADER || x.group != y.group) return false;
                long now = SystemClock.uptimeMillis();
                if (now - lastSwap < 160) return false;   // one swap at a time, the cards get time to glide (control center feel)
                lastSwap = now;
                return a0.move(a, c);
            }
            @Override public void onSwiped(@NonNull RecyclerView.ViewHolder vh, int d) { }
            // dragging a card never scrolls the home screen (no edge auto-scroll, no scroll-to-keep-visible after a swap)
            @Override public int interpolateOutOfBoundsScroll(@NonNull RecyclerView r, int viewSize, int viewSizeOutOfBounds, int totalSize, long msSinceStartScroll) { return 0; }
            @Override public void onMoved(@NonNull RecyclerView r, @NonNull RecyclerView.ViewHolder vh, int fromPos, @NonNull RecyclerView.ViewHolder t, int toPos, int x, int y) { }
            @Override public float getMoveThreshold(@NonNull RecyclerView.ViewHolder vh) { return 0.4f; }
            @Override public void onSelectedChanged(RecyclerView.ViewHolder vh, int state) {
                super.onSelectedChanged(vh, state);
                if (state == ItemTouchHelper.ACTION_STATE_DRAG && vh != null) {
                    Utils.haptic(vh.itemView, HapticFeedbackConstants.LONG_PRESS);
                    if (host.getParent() != null) host.getParent().requestDisallowInterceptTouchEvent(true);   // parents / pager may not take the touch while a card is held (NOT the list itself: it must keep feeding the drag)
                    pager.setUserInputEnabled(false);
                    // like the control center tiles: the card lifts (a little bigger) and follows the finger
                    vh.itemView.animate().cancel();
                    vh.itemView.animate().scaleX(1.06f).scaleY(1.06f).setDuration(240).setInterpolator(Motion.SOFT).start();
                }
            }
            // the default drawing raises the dragged card (elevation) and that draws a shadow behind it: just move the card, no shadow
            @Override public void onChildDraw(@NonNull android.graphics.Canvas c, @NonNull RecyclerView r, @NonNull RecyclerView.ViewHolder vh,
                                              float dX, float dY, int state, boolean active) {
                vh.itemView.setElevation(0f);
                // the dragged card must be on top of the others the whole time (not only after the swap). Without elevation the list draws it
                // in its adapter order, i.e. BEHIND the cards that come after it until they swap places. A 1 px z-lift sorts it above them;
                // the card's shadow colours are transparent (see HomeAdapter), so nothing visible is added.
                vh.itemView.setTranslationZ(1f);
                vh.itemView.setTranslationX(dX);
                vh.itemView.setTranslationY(dY);
            }
            @Override public void onChildDrawOver(@NonNull android.graphics.Canvas c, @NonNull RecyclerView r, @NonNull RecyclerView.ViewHolder vh,
                                                  float dX, float dY, int state, boolean active) { }
            @Override public void clearView(@NonNull RecyclerView r, @NonNull RecyclerView.ViewHolder vh) {
                super.clearView(r, vh);
                vh.itemView.setElevation(0f);
                vh.itemView.setAlpha(1f);
                vh.itemView.animate().cancel();
                final View settled = vh.itemView;
                settled.setTranslationZ(0f);
                settled.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(Motion.SOFT).start();   // settles into its place
                a0.l.onOrderChanged();
                pager.setUserInputEnabled(swipeOk() && !navHidden && !selLock && !jumping && Utils.hasAccess(MainActivity.this));
            }
        }).attachToRecyclerView(host);
    }

    /** horizontal home: four lists on one board (see page_home) */
    private void setupLandHome() {
        // the parents of Home are not clipping any more (see AccessPage.bleed): the board is cut at its own edges, so the cards never run over the heading row
        final View board = home.findViewById(R.id.board);
        if (board != null) {
            board.setClipBounds(new android.graphics.Rect(0, 0, board.getWidth(), board.getHeight()));
            board.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or2, ob) -> v.setClipBounds(new android.graphics.Rect(0, 0, r - l, b - t)));
        }
        rvAd = ad.slice(i -> i.type == HomeItem.CARD && i.group == 1);
        final HomeAdapter aStore = ad.slice(i -> i.type == HomeItem.STORAGE);
        final HomeAdapter aStore2 = ad.slice(i -> false);   // (other storages now live on the second page of the storage card: this list stays empty and hidden)
        final HomeAdapter aCols = ad.slice(i -> i.type == HomeItem.CARD && i.group == 2);
        final HomeAdapter aDel = ad.slice(i -> i.type == HomeItem.CARD && i.group == 3);
        final RecyclerView rs = home.findViewById(R.id.rv_store), rs2 = home.findViewById(R.id.rv_store2), rc = home.findViewById(R.id.rv_cols), rd = home.findViewById(R.id.rv_del);
        setupList(rs, new SafeLinearManager(this), aStore);
        setupList(rs2, new SafeLinearManager(this), aStore2);
        final int tc = Utils.landTileCols(this);   // all tiles on the right share one column count: every tile has the same size and they line up
        setupList(rv, new SafeGridManager(this, tc), rvAd);
        setupList(rc, new SafeGridManager(this, tc), aCols);
        setupList(rd, new SafeGridManager(this, tc), aDel);
        attachDrag(rv, rvAd);
        attachDrag(rc, aCols);
        attachDrag(rd, aDel);
        // another storage (SD card ...) sits under the device storage and Collections move to its right
        aStore2.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            @Override public void onChanged() { rs2.setVisibility(aStore2.getItemCount() > 0 ? View.VISIBLE : View.GONE); }
        });
    }

    private void setupList(RecyclerView r, RecyclerView.LayoutManager lm, HomeAdapter a) {
        r.setLayoutManager(lm);
        r.setAdapter(a);
        r.setItemViewCacheSize(10);
        r.setNestedScrollingEnabled(false);
        r.setSaveEnabled(false);
        RecyclerView.ItemAnimator ia = r.getItemAnimator();
        if (ia instanceof SimpleItemAnimator) ((SimpleItemAnimator) ia).setSupportsChangeAnimations(false);
        if (ia != null) ia.setMoveDuration(200);
    }

    private View homeBody() { View bd = home.findViewById(R.id.board); return bd != null ? bd : rv; }

    @Override protected void onResume() {
        super.onResume();
        repairTouch();   // coming back from the recent apps: nothing may be left half-finished and swallow touches
        boolean accessNow = Utils.hasAccess(this);   // v358: the picker shows Falco Files only while access is granted - tell it when that changes
        if (docsAccessSeen == null || docsAccessSeen != accessNow) { docsAccessSeen = accessNow; FmDocumentsProvider.notifyRootsChanged(this); }
        applyQuickLine();   // Settings > "Hide quick folders line" may have changed
        boolean dh = Profile.flag(this, "opt_sdots_hide", false);   // Settings > "Hide storage dots" may have changed
        if (dotsHideSeen != null && dotsHideSeen != dh) ad.dotsChanged();
        dotsHideSeen = dh;
        if (navApplied != Profile.navStyle(this)) { int cur = pager.getCurrentItem(); applyNav(); nav.setProgress(cur, 0f); }
        if (Utils.hasAccess(this)) {
            if (!Utils.isLand(this)) getWindow().setStatusBarColor(Utils.bgColor(this));   // back to the normal status bar colour (the access page made it see-through)
            perm.setVisibility(View.GONE); homeBody().setVisibility(View.VISIBLE); home.findViewById(R.id.search_row).setVisibility(View.VISIBLE);
            ctrl.setVisibility(View.VISIBLE);
            if (!navHidden) capsule.setVisibility(View.VISIBLE);
            syncSearchFab();
            pager.setUserInputEnabled(swipeOk() && !navHidden && !selLock && !jumping && !ctrl.isOpen());
            if (!booted) {
                // opening: nothing runs here except drawing the cards from the saved numbers; all the work starts right after the first frame
                try { if (ad.items.isEmpty()) { if (lastVols == null) lastVols = cachedVols(); applyVols(lastVols); } }
                catch (Throwable t) { Utils.log(t); }
                afterFirstFrame(() -> { booted = true; if (!isFinishing() && !isDestroyed() && Utils.hasAccess(this)) startWork(); });
            } else {
                // coming back from a page that is sliding out: the refresh waits until that animation is over (work during the slide = judder, cards changing under it)
                h.removeCallbacks(resumeWork);
                h.postDelayed(resumeWork, PageAnim.settleMs(this));   // the phone's real page-animation length (a fixed 400 ms still hit the tail of the slide)
            }
        } else {
            getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);   // the access page is drawn under the status bar: no separate background there
            perm.setVisibility(View.VISIBLE); homeBody().setVisibility(View.GONE); home.findViewById(R.id.search_row).setVisibility(View.GONE);
            ctrl.forceClose(); ctrl.setVisibility(View.GONE);
            capsule.setVisibility(View.GONE); if (searchFab != null) searchFab.setVisibility(View.GONE); pager.setUserInputEnabled(false); pager.setCurrentItem(inv[0], false);
        }
        // a few seconds after the screen is up (nothing runs while opening): home-screen folder shortcuts take a changed theme colour
        h.postDelayed(() -> { if (!isFinishing() && !isDestroyed()) ShortcutStore.syncAsync(this); }, 4000);
        // the Clean screen's finder runs quietly in the background (low priority) so that Clean opens with its result already there
        h.postDelayed(() -> { if (!isFinishing() && !isDestroyed()) CleanScan.warm(getApplicationContext()); }, 8000);
    }

    private final Runnable resumeWork = () -> {
        if (isFinishing() || isDestroyed() || !Utils.hasAccess(this)) return;
        if (!getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return;
        startWork();
    };

    private boolean booted, frameQueued;
    private final List<Runnable> afterFrame = new ArrayList<>();

    /** runs the task once the first frame of this screen is on the display (at once when it already is) */
    private void afterFirstFrame(Runnable r) {
        if (booted) { r.run(); return; }
        afterFrame.add(r);
        if (frameQueued) return;
        frameQueued = true;
        final View dv = getWindow().getDecorView();
        dv.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                dv.getViewTreeObserver().removeOnPreDrawListener(this);
                dv.post(() -> {   // after that frame was drawn
                    booted = true;
                    List<Runnable> l = new ArrayList<>(afterFrame); afterFrame.clear();
                    for (Runnable x : l) { try { x.run(); } catch (Throwable t) { Utils.log(t); } }
                });
                return true;
            }
        });
    }

    /** the work of an open home screen: cards + numbers, search index, live watching, the other pages */
    private void startWork() {
        safeRefresh(); guardHome();
        h.postDelayed(() -> { if (!isFinishing() && !isDestroyed()) FileIndex.ensure(this, false); }, 700);   // (no forced full re-scan on every return: the live checks catch what changed while away) - a moment after the first frame, not beside it
        if (Utils.lastBin == null) { final android.content.Context app = getApplicationContext(); ex.execute(() -> { try { Utils.binItems(app); } catch (Throwable t) { Utils.log(t); } }); }   // the Bin list is ready before the Bin is opened
        if (!watching) { watching = true; h.removeCallbacks(startWatch); h.postDelayed(startWatch, 800); }   // folder watchers are set up after the opening is over
        // pages are built once and only refreshed when something changed; the page on screen right now first, the others a moment later
        pageStale(ord[pager.getCurrentItem()]);
        h.postDelayed(() -> { if (!isFinishing()) { pageStale(1); pageStale(2); } }, 450);
    }

    @Override public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (has) repairTouch();
    }

    /**
     * Opened from the recent apps, touches sometimes did nothing: an interrupted animation can leave a see-through
     * overlay (selection heading / action bar, alpha 0 but still VISIBLE + clickable), the "page jump" flag or the
     * swipe lock switched on. Everything is put back to its resting state here.
     */
    private void repairTouch() {
        if (pager == null || pages == null) return;
        try {
            if (jumpAnim != null && jumpAnim.isRunning()) jumpAnim.end();   // finishes the jump cleanly (listener resets the flags)
            jumpAnim = null;
            if (jumping) { jumping = false; for (View v : pages) v.setTranslationX(0f); }
            pager.setUserInputEnabled(swipeOk() && !navHidden && !selLock && !jumping && Utils.hasAccess(this) && !(ctrl != null && ctrl.isOpen()));
            if (!navHidden && capsule.getVisibility() == View.VISIBLE) {
                capsule.animate().cancel(); capsule.setAlpha(1f); capsule.setTranslationY(0f); capsule.setTranslationX(0f);
                if (searchFab != null) { searchFab.animate().cancel(); searchFab.setAlpha(1f); searchFab.setTranslationY(0f); }
            }
            recentPage.repairOverlays(); tagsPage.repairOverlays();
            if ((getWindow().getAttributes().flags & android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)   // clearFlags always makes the window lay out again (relayout call) - only when there is something to clear, never during a page slide
                getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        } catch (Throwable t) { Utils.log(t); }
    }

    private boolean watching, watchOn;
    private final Runnable startWatch = () -> { if (watching && !watchOn && !isFinishing() && !isDestroyed()) { watchOn = true; LiveWatch.start(this); } };
    @Override protected void onPause() { h.removeCallbacks(startWatch); h.removeCallbacks(resumeWork); if (watching) { watching = false; if (watchOn) { watchOn = false; LiveWatch.stop(); } } super.onPause(); }
    /** the background thread of this screen and its pending posts must not outlive the screen (one leaked thread per recreate otherwise) */
    @Override protected void onDestroy() { h.removeCallbacksAndMessages(null); ex.shutdownNow(); super.onDestroy(); }

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) { Utils.dropFocusOnOutsideTap(this, e); DragOut.track(e); return super.dispatchTouchEvent(e); }

    private void pageStale(int pos) {
        if (pos == 1) recentPage.refreshIfStale(); else if (pos == 2) tagsPage.refreshIfStale();
    }

    private boolean swipeOk() { return Profile.swipe(this); }

    // ---------------- quick folders line (the little capsule at the top of Home) ----------------
    /** Settings: "Hide quick folders line". Hidden = no line and its room is gone too; the swipe-down (top edge .. heading row) still opens the panel. */
    private void applyQuickLine() {
        if (ctrl == null || homeContent == null) return;
        boolean hide = Profile.flag(this, "opt_qline_hide", false);
        ctrl.setLineHidden(hide);
        int top = hide ? 0 : Math.round(10 * getResources().getDisplayMetrics().density);   // the room above the heading that the line needs
        if (homeContent.getPaddingTop() != top) homeContent.setPadding(homeContent.getPaddingLeft(), top, homeContent.getPaddingRight(), homeContent.getPaddingBottom());
    }

    /** the first time the line is tapped / swiped: tell the user it hides from now on (and how to get it back) */
    private void firstQuickLineHint() {
        if (Profile.flag(this, "opt_qline_hint", false) || isFinishing() || isDestroyed()) return;
        Profile.setFlag(this, "opt_qline_hint", true);
        Profile.setFlag(this, "opt_qline_hide", true);
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("Quick folders line will be hidden")
                .setMessage("From now on, this line will stay hidden.\nYou can still open Quick folders by swiping down from the top to the heading.\nYou can show this line again anytime in Settings.")
                .setPositiveButton("Go to settings", (d, w) -> startActivity(new Intent(this, ProfileActivity.class)))
                .setNegativeButton("OK", null)
                .setOnDismissListener(d -> applyQuickLine())
                .show();
    }

    /** horizontal: the window runs behind the system bars; the rail's colour fills the whole left edge (top to bottom, under the status / navigation bar and the camera cut-out) */
    private void railEdgeToEdge() {
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
        getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) { getWindow().setNavigationBarContrastEnforced(false); getWindow().setStatusBarContrastEnforced(false); }
        final View root = findViewById(R.id.main_root), rail = findViewById(R.id.rail), right = findViewById(R.id.main_right);
        if (root == null || rail == null || right == null) return;
        if (landBand == null && root.getParent() instanceof ViewGroup) {   // behind everything (index 0): the pages are see-through, the heading's own colour is the same
            landBand = new View(this);
            ((ViewGroup) root.getParent()).addView(landBand, 0, new android.widget.FrameLayout.LayoutParams(-1, 0, android.view.Gravity.TOP));
        }
        final float d = getResources().getDisplayMetrics().density;
        // the rail is always drawn ABOVE the pages (no shadow): whatever a page or a slide does, it never covers the navigation
        rail.setZ(4 * d);
        rail.setOutlineProvider(null);
        if (right instanceof ViewGroup) ((ViewGroup) right).setClipChildren(true);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (v, in) -> {
            androidx.core.graphics.Insets s = in.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() | androidx.core.view.WindowInsetsCompat.Type.displayCutout());
            ViewGroup.LayoutParams lp = rail.getLayoutParams();
            int w = (int) (64 * d) + s.left;
            if (lp.width != w) { lp.width = w; rail.setLayoutParams(lp); }
            int gt = Math.max(s.top, Utils.topGap(MainActivity.this));   // status bar hidden: a small gap at the top instead
            rail.setPadding(s.left, gt + (int) (10 * d), 0, s.bottom + (int) (10 * d));   // the colour reaches the edges, the icons stay clear of the bars
            right.setPadding(0, gt, s.right, s.bottom);
            landTop = gt; syncBand();
            return androidx.core.view.WindowInsetsCompat.CONSUMED;
        });
    }

    /**
     * portrait: with gesture navigation the page runs behind the (transparent) gesture bar - no solid background strip under it
     * and the cards are no longer cut off above it. The capsule / bar and the lists keep clear of it. 3-button navigation stays as before.
     */
    private void portraitEdgeToEdge() {
        final View root = findViewById(R.id.main_root);
        if (root == null) return;
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setStatusBarColor(Utils.bgColor(this));
        if (Build.VERSION.SDK_INT >= 29) getWindow().setNavigationBarContrastEnforced(false);
        // the status bar area is not padding of the root any more: the page content below it is padded by the status bar's height, and a see-through view sits over the
        // status bar area itself, inside the same root (Android 15+ ignores setStatusBarColor, so the selection heading's colour is painted by this view)
        final android.view.ViewGroup rg = (android.view.ViewGroup) root;
        if (statusFill == null) {
            statusFill = new View(this);
            rg.addView(statusFill, new android.widget.FrameLayout.LayoutParams(-1, 0, android.view.Gravity.TOP));
        }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (v, in) -> {
            androidx.core.graphics.Insets s = in.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() | androidx.core.view.WindowInsetsCompat.Type.displayCutout());
            EdgeFix.setH(statusFill, s.top);
            View body = null;
            for (int k = 0; k < rg.getChildCount() && body == null; k++) if (rg.getChildAt(k) instanceof android.widget.LinearLayout) body = rg.getChildAt(k);
            if (body != null) body.setPadding(body.getPaddingLeft(), s.top, body.getPaddingRight(), body.getPaddingBottom());
            androidx.core.graphics.Insets tap = in.getInsets(androidx.core.view.WindowInsetsCompat.Type.tappableElement());
            boolean gesture = s.bottom > 0 && tap.bottom == 0;   // gesture bar: nothing to tap down there
            getWindow().setNavigationBarColor(gesture ? android.graphics.Color.TRANSPARENT : Utils.bgColor(this));
            v.setPadding(s.left, 0, s.right, gesture ? 0 : s.bottom);
            applyNavInset(gesture ? s.bottom : 0);
            return androidx.core.view.WindowInsetsCompat.CONSUMED;
        });
    }

    /** the status bar colour: the window's own (older Android) and the strip over the status bar area (Android 15+ ignores the window's colour) - set directly, so the heading's colour always reaches the top */
    void paintStatus(int c) {
        getWindow().setStatusBarColor(c);
        if (statusFill != null) statusFill.setBackgroundColor(c);
        if (landBand != null) landBand.setBackgroundColor(c);
    }
    /** horizontal: the heading ("N selected") is this high - the band behind it reaches from the top of the screen to its bottom, and from the left edge to the right edge */
    /** horizontal: height of the status bar (0 when it is hidden) - the selection heading reaches up under it */
    int landStatusTop() { return landTop; }
    void bandHead(int px) { landHead = px; syncBand(); }
    private void syncBand() { if (landBand != null) EdgeFix.setH(landBand, landTop + landHead); }
    /** the heading is gone: the status bar area shows the page itself again */
    void clearStatusFill() {
        if (statusFill != null) statusFill.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        if (landBand != null) landBand.setBackgroundColor(android.graphics.Color.TRANSPARENT);
    }

    private void applyNavInset(int px) {
        navInset = px;
        float d = getResources().getDisplayMetrics().density;
        int base = Math.round(100 * d);
        View cap = findViewById(R.id.nav_group), cls = findViewById(R.id.classic);
        if (cap == null) cap = findViewById(R.id.capsule);
        if (cap != null && cap.getLayoutParams() instanceof android.widget.FrameLayout.LayoutParams) {
            android.widget.FrameLayout.LayoutParams lp = (android.widget.FrameLayout.LayoutParams) cap.getLayoutParams();
            int m = Math.round(16 * d) + px;
            if (lp.bottomMargin != m) { lp.bottomMargin = m; cap.setLayoutParams(lp); }
        }
        if (cls != null) cls.setPadding(cls.getPaddingLeft(), cls.getPaddingTop(), cls.getPaddingRight(), px);   // the bar's colour runs under the gesture bar
        for (FilePage fp : new FilePage[]{recentPage, tagsPage}) {   // the bottom action bar keeps clear of the gesture bar (its colour runs under it)
            if (fp != null && fp.selRow != null) fp.selRow.setPadding(fp.selRow.getPaddingLeft(), fp.selRow.getPaddingTop(), fp.selRow.getPaddingRight(), Math.round(8 * d) + px);
        }
        for (RecyclerView r : new RecyclerView[]{rv, recentPage != null ? recentPage.rv : null, tagsPage != null ? tagsPage.rv : null}) {
            if (r != null) r.setPadding(r.getPaddingLeft(), r.getPaddingTop(), r.getPaddingRight(), base + px);
        }
    }

    /** shows the navigation chosen in Settings (capsule / classic bar) with the pages in the saved order */
    private void applyNav() {
        navApplied = Profile.navStyle(this);
        View cap = findViewById(R.id.capsule), cls = findViewById(R.id.classic), rail = findViewById(R.id.rail);
        capsule = rail != null ? rail : navApplied == 1 ? cls : cap;   // horizontal: the icon rail on the left
        for (View o : new View[]{cap, cls}) if (o != capsule) { o.animate().cancel(); o.setVisibility(View.GONE); }
        capsule.animate().cancel();
        capsule.setAlpha(1f); capsule.setTranslationY(0f); capsule.setTranslationX(0f);
        capsule.setVisibility(navHidden ? View.INVISIBLE : View.VISIBLE);
        nav = (NavBar) capsule;
        syncSearchFab();
        String[] names = new String[ord.length];
        int[] icons = new int[ord.length];
        for (int d = 0; d < ord.length; d++) { names[d] = NAV_NAMES[ord[d]]; icons[d] = NAV_ICONS[ord[d]]; }
        nav.setup(names, icons, this::goTo);
    }

    /** same look as the capsule: round, same height, same surface colour and soft shadow */
    private void styleSearchFab() {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        int on = CapsuleNav.iconOnBar(this);
        g.setColor(CapsuleNav.barColor(this));
        searchFab.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf((on & 0x00FFFFFF) | 0x22000000), g, null));
        ((android.widget.ImageView) searchFab).setImageTintList(android.content.res.ColorStateList.valueOf(on));
        searchFab.setElevation(3 * getResources().getDisplayMetrics().density);
        if (Build.VERSION.SDK_INT >= 28) { searchFab.setOutlineAmbientShadowColor(0x33000000); searchFab.setOutlineSpotShadowColor(0x33000000); }
    }

    /** capsule style: the search button sits at the bottom (and the heading has none); classic bar: the old search icon stays in the heading */
    private void syncSearchFab() {
        if (searchFab == null) return;
        boolean fab = capsule != null && capsule == findViewById(R.id.capsule) && Utils.hasAccess(this);
        searchFab.setVisibility(fab && !navHidden ? View.VISIBLE : (fab ? View.INVISIBLE : View.GONE));
        searchBar.setVisibility(capsule != null && capsule == findViewById(R.id.capsule) ? View.GONE : View.VISIBLE);
    }

    private void setupPager() {
        pager = findViewById(R.id.pager);
        initBack();
        ord = Reorder.identity(NAV_NAMES.length);   // fixed order: Files, Recent, Tags (the navigation can no longer be re-ordered)
        inv = Reorder.inverse(ord);
        pages = new View[]{home, recentPage, tagsPage};
        for (View v : pages) { v.setLayoutParams(new RecyclerView.LayoutParams(-1, -1)); v.setSaveFromParentEnabled(false); }
        pager.setSaveEnabled(false);
        pager.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @NonNull @Override public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup p, int t) {
                return new RecyclerView.ViewHolder(pages[t]) { };
            }
            @Override public void onBindViewHolder(@NonNull RecyclerView.ViewHolder h, int i) { }
            @Override public int getItemCount() { return pages.length; }
            @Override public int getItemViewType(int i) { return ord[i]; }   // the page shown at position i
        });
        pager.setOffscreenPageLimit(2);
        Motion.tuneSwipe(pager);   // the page follows the finger sooner (normal touch slop, not the doubled paging one)
        applyNav();
        pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override public void onPageScrolled(int pos, float off, int px) { if (!jumping) nav.setProgress(pos, off); }
            @Override public void onPageSelected(int pos) {
                // the check of the page and the "last page" note are not made in the middle of the slide (a settings write copies the whole
                // preference map; a stale page starts its refresh): they follow the moment the pager is at rest
                pendingPage = ord[pos];
                h.removeCallbacks(pageSettled);
                h.postDelayed(pageSettled, 90);
            }
        });
    }

    private int pendingPage = -1;   // the page the pager is going to / has just reached (last change wins)
    private final Runnable pageSettled = new Runnable() {
        @Override public void run() {
            if (isFinishing() || isDestroyed() || pager == null) return;
            if (pager.getScrollState() != ViewPager2.SCROLL_STATE_IDLE) { h.postDelayed(this, 60); return; }
            int p = pendingPage; pendingPage = -1;
            if (p < 0) return;
            pageStale(p);   // nothing is reloaded just because the page was switched to
            Utils.prefs(MainActivity.this).edit().putInt("last_page", p).apply();
        }
    };

    private int homePos = -1, homeOff;
    /** puts Home back to the place it was scrolled to before a light / dark rebuild (called when the cards are in) */
    private void restoreHome() {
        if (homePos < 0 || rv == null || ad == null || ad.items.size() <= homePos) return;
        final int p = homePos, off = homeOff; homePos = -1;
        if (rv.getLayoutManager() instanceof GridLayoutManager) ((GridLayoutManager) rv.getLayoutManager()).scrollToPositionWithOffset(p, off);
    }

    @Override protected void onSaveInstanceState(@NonNull Bundle o) {
        super.onSaveInstanceState(o);
        try {
            if (rv != null && rv.getLayoutManager() instanceof GridLayoutManager) {
                GridLayoutManager gm = (GridLayoutManager) rv.getLayoutManager();
                int pos = gm.findFirstVisibleItemPosition();
                if (pos >= 0) { View v = gm.findViewByPosition(pos); o.putInt("hp", pos); o.putInt("ho", v == null ? 0 : v.getTop() - rv.getPaddingTop()); }
            }
        } catch (RuntimeException e) { Utils.log(e); }
        o.putInt("pg", ord[pager.getCurrentItem()]);
        o.putInt("rt", recentPage.type); o.putInt("tf", tagsPage.filter); o.putInt("ts", tagsPage.sort);
        recentPage.saveState(o, "rp"); tagsPage.saveState(o, "tp");   // ticked rows + place in the list survive a light / dark switch
    }

    /** predictive back: this callback is ON only while back has something to do inside the app (panel / selection / search / not on the first page);
     *  otherwise it is OFF and the phone plays its own predictive back animation (back to home screen / previous app) */
    private androidx.activity.OnBackPressedCallback mainBack;

    private boolean wantsBack() {
        if (ctrl != null && ctrl.isOpen()) return true;
        if (recentPage != null && recentPage.canBack()) return true;
        if (tagsPage != null && tagsPage.canBack()) return true;
        return pager != null && inv != null && pager.getCurrentItem() != inv[0];
    }

    private void initBack() {
        if (mainBack != null) return;
        mainBack = new androidx.activity.OnBackPressedCallback(false) {
            @Override public void handleOnBackPressed() {
                if (ctrl != null && ctrl.handleBack()) return;
                if (recentPage.back() || tagsPage.back()) return;
                if (pager != null && pager.getCurrentItem() != inv[0]) goTo(inv[0]);
            }
        };
        getOnBackPressedDispatcher().addCallback(this, mainBack);
        getWindow().getDecorView().getViewTreeObserver().addOnPreDrawListener(() -> {
            boolean w = wantsBack();
            if (mainBack.isEnabled() != w) mainBack.setEnabled(w);
            return true;
        });
    }

    /** capsule tap: next door tab = normal page slide; two tabs away = ONE page slide (no flying past the middle page) */
    private void goTo(int target) {
        int cur = pager.getCurrentItem();
        if (target == cur || jumping) return;
        if (selLock) {   // files are selected: leaving the page ends the selection - ask first
            final FilePage fp = recentPage != null && pages[ord[cur]] == recentPage ? recentPage : tagsPage != null && pages[ord[cur]] == tagsPage ? tagsPage : null;
            Sheets.confirm(this, "Leave this page?", "The selected items will be deselected if you switch to another page. Do you want to continue?", "Continue", false, () -> {
                if (fp != null) fp.endSelect();
                selLock = false;
                goTo(target);
            });
            return;
        }
        nav.select(target);   // the bar answers the tap at once, the page slides after it
        if (Math.abs(target - cur) <= 1) { if (!Motion.glide(pager, target)) Motion.setItem(pager, target, true); return; }   // next door: the page and the capsule glide together (same 320 ms ease as the two-tab jump below)
        Motion.stopGlide(pager);
        try { if (pager.isFakeDragging()) pager.endFakeDrag(); } catch (Throwable t) { Utils.log(t); }
        jumping = true;
        final int from = cur, d = target > cur ? 1 : -1, k = target - cur, w = pager.getWidth();
        final View oldV = pages[ord[from]], newV = pages[ord[target]];
        pager.setUserInputEnabled(false);
        pager.setCurrentItem(target, false);
        oldV.setTranslationX(k * w); newV.setTranslationX(d * w);
        android.animation.ValueAnimator va = android.animation.ValueAnimator.ofFloat(0f, 1f).setDuration(320);
        va.setInterpolator(android.view.animation.AnimationUtils.loadInterpolator(this, R.interpolator.m3_emphasized_decelerate));
        va.addUpdateListener(a -> {
            float p = (float) a.getAnimatedValue();
            oldV.setTranslationX(k * w - d * w * p);
            newV.setTranslationX(d * w * (1f - p));
            nav.setFractions(from, target, p);
        });
        va.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) {
                oldV.setTranslationX(0f); newV.setTranslationX(0f);
                jumping = false;
                nav.setProgress(target, 0f);
                pager.setUserInputEnabled(swipeOk() && !navHidden && !selLock && Utils.hasAccess(MainActivity.this));
            }
        });
        jumpAnim = va;
        va.start();
    }

    /** long press selection on Recent / Tags: the capsule slides away (and swiping is off) while the action bar is up */
    void setNavHidden(boolean hide) {
        if (Utils.isLand(this) && capsule instanceof RailNav) {   // horizontal: the rail never leaves; swiping is off and a tap on another page asks first (see goTo)
            selLock = hide;
            pager.setUserInputEnabled(swipeOk() && !navHidden && !hide);
            return;
        }
        navHidden = hide;
        pager.setUserInputEnabled(swipeOk() && !hide);
        capsule.animate().cancel();
        final boolean side = capsule instanceof RailNav;   // the rail slides out to the left, the bars sink down
        if (searchFab != null && searchFab.getVisibility() != View.GONE) {   // the round search button leaves and returns together with the capsule
            searchFab.animate().cancel();
            if (hide) searchFab.animate().alpha(0f).translationY(searchFab.getHeight() + 40 * getResources().getDisplayMetrics().density)
                    .setDuration(220).setInterpolator(Motion.LEAVE).withEndAction(() -> { if (navHidden) searchFab.setVisibility(View.INVISIBLE); }).start();
            else { searchFab.setVisibility(View.VISIBLE); searchFab.animate().alpha(1f).translationY(0f).setDuration(320).setInterpolator(Motion.SOFT).start(); }
        }
        if (hide) {
            (side ? capsule.animate().alpha(0f).translationX(-capsule.getWidth()) : capsule.animate().alpha(0f).translationY(capsule.getHeight() + 40 * getResources().getDisplayMetrics().density))
                    .setDuration(220).setInterpolator(Motion.LEAVE).withEndAction(() -> { if (navHidden) capsule.setVisibility(View.INVISIBLE); }).start();
        } else {
            capsule.setVisibility(View.VISIBLE);
            capsule.animate().alpha(1f).translationY(0f).translationX(0f).setDuration(320)
                    .setInterpolator(Motion.SOFT).start();
        }
    }

    private void requestAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            // some phones lack one of these settings screens: try them one after the other, never crash
            Intent[] tries = {
                    new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName())),
                    new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                    new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))};
            for (Intent t : tries) {
                try { startActivity(t); return; } catch (Exception ignored) { Utils.log(ignored); }
            }
            android.widget.Toast.makeText(this, "Open Settings > Apps > Files > Permissions and allow \"All files access\"", android.widget.Toast.LENGTH_LONG).show();
        } else {
            requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE,
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
        }
    }
    @Override public void onRequestPermissionsResult(int c, @NonNull String[] p, @NonNull int[] r) {
        super.onRequestPermissionsResult(c, p, r);
        onResume();
    }

    // ---------------- build home ----------------
    /** the home cards must come up whatever a particular phone does: if anything in the normal build fails, build them without the storage numbers */
    private void safeRefresh() {
        try { refresh(); }
        catch (Throwable t) {
            try { volKey = ""; ad.setItems(build(new ArrayList<Utils.Vol>())); } catch (Throwable ignored) { Utils.log(ignored); }
        }
    }

    /** a moment later: cards built but nothing drawn (the page was measured at 0 height, a layout pass got lost ...) -> lay it out again */
    private void guardHome() {
        rv.postDelayed(() -> {
            if (isFinishing() || !Utils.hasAccess(this)) return;
            if (ad.getItemCount() == 0) { volKey = ""; safeRefresh(); }
            if (homeBody().getVisibility() != View.VISIBLE) homeBody().setVisibility(View.VISIBLE);
            if (rvAd.getItemCount() > 0 && (rv.getChildCount() == 0 || rv.getHeight() == 0)) {
                home.requestLayout(); pager.requestLayout();
                rv.setAdapter(rvAd); rv.requestLayout();
            }
            for (int k = 0; k < rv.getChildCount(); k++) {   // a card left half-faded by an interrupted entrance animation
                View c = rv.getChildAt(k);
                if (c != null && c.getAlpha() < 1f && rv.getScrollState() == RecyclerView.SCROLL_STATE_IDLE) { c.animate().cancel(); c.setAlpha(1f); c.setTranslationY(0f); }   // the entrance lasts < 1 s
            }
        }, 1200);
    }

    /** the card sizes of the last run are kept on disk: shown at once on every start, the fresh numbers only replace them quietly */
    private void loadSubs() {
        if (!SUBS.isEmpty()) return;
        try {
            String raw = Utils.prefs(this).getString("home_subs", "");
            for (String line : raw.split("\n")) {
                int t = line.indexOf('\t');
                if (t > 0 && t < line.length() - 1) SUBS.put(line.substring(0, t), line.substring(t + 1));
            }
        } catch (Exception ignored) { Utils.log(ignored); }
    }

    private void saveSubs() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : SUBS.entrySet()) sb.append(e.getKey()).append('\t').append(e.getValue()).append('\n');
        Utils.prefs(this).edit().putString("home_subs", sb.toString()).putLong("home_subs_at", System.currentTimeMillis()).apply();
    }

    private long volsAt;
    private final Runnable sizesRun = () -> { if (!isFinishing() && !isDestroyed()) computeSizes(); };

    private void refresh() {
        loadSubs();
        // storage numbers are binder calls (slow on some phones): never on the main thread when the cards are already there
        if (ad.items.isEmpty()) { if (lastVols == null) lastVols = cachedVols(); applyVols(lastVols); }   // the cards come up at once from the last run's numbers (no system call on the main thread)
        long now = System.currentTimeMillis();
        if (now - volsAt > 20_000 || lastVols == null) {   // storage numbers barely move: not asked again at every return to home
            volsAt = now;
            ex.execute(() -> {
                final List<Utils.Vol> v = Utils.volumes(this);
                saveVols(v);
                h.post(() -> { if (isFinishing() || isDestroyed()) return; lastVols = v; applyVols(v); });
            });
        }
        // the saved numbers stay on screen untouched: recount only when files really changed, the cache is empty, or it is over 30 min old (also across app starts)
        if (sizesAt == 0) sizesAt = Utils.prefs(this).getLong("home_subs_at", 0);
        boolean changed = sizesVer != -1 && sizesVer != Utils.fsVersion;
        if (SUBS.isEmpty() || now - sizesAt > 30 * 60_000L) computeSizes();
        else if (changed) { h.removeCallbacks(sizesRun); h.postDelayed(sizesRun, 1500); }   // recount a moment after the screen is back and still, never during the transition
        else if (sizesVer == -1) sizesVer = Utils.fsVersion;
        h.postDelayed(() -> { if (!isFinishing() && !isDestroyed()) { BrowserActivity.warmCats(getApplicationContext()); } }, 600);   // Images / Videos / Downloads / Documents / Audio open already filled (a background thread: it does not slow the first screen, and a card tapped early finds its list ready)
        h.postDelayed(() -> { if (!isFinishing() && !isDestroyed()) BrowserActivity.warmApps(getApplicationContext()); }, 3000);   // the Apps card opens instantly: its apps are already worked out
    }

    /** the storage cards of the last run: name, path, primary, total, free */
    private List<Utils.Vol> cachedVols() {
        List<Utils.Vol> out = new ArrayList<>();
        try {
            for (String line : Utils.prefs(this).getString("home_vols", "").split("\n")) {
                String[] f = line.split("\t");
                if (f.length < 5) continue;
                Utils.Vol v = new Utils.Vol();
                v.name = f[0]; v.dir = new File(f[1]); v.primary = "1".equals(f[2]);
                v.total = Long.parseLong(f[3]); v.free = Long.parseLong(f[4]); v.used = Math.max(0, v.total - v.free);
                out.add(v);
            }
        } catch (Exception ignored) { out.clear(); }
        if (out.isEmpty()) {   // very first start: the main storage from a plain StatFs (fast, no binder call)
            Utils.Vol v = new Utils.Vol();
            v.name = "Device storage"; v.dir = android.os.Environment.getExternalStorageDirectory(); v.primary = true;
            try { android.os.StatFs sf = new android.os.StatFs(v.dir.getPath()); v.total = sf.getTotalBytes(); v.free = sf.getAvailableBytes(); } catch (Exception ignored) { Utils.log(ignored); }
            v.used = Math.max(0, v.total - v.free);
            out.add(v);
        }
        return out;
    }

    private void saveVols(List<Utils.Vol> vols) {
        StringBuilder sb = new StringBuilder();
        for (Utils.Vol v : vols) sb.append(v.name).append('\t').append(v.dir.getPath()).append('\t').append(v.primary ? "1" : "0")
                .append('\t').append(v.total).append('\t').append(v.free).append('\n');
        Utils.prefs(this).edit().putString("home_vols", sb.toString()).apply();
    }

    private void applyVols(List<Utils.Vol> vols) {
        StringBuilder k = new StringBuilder();
        for (Utils.Vol v : vols) k.append(v.dir.getPath()).append('|');
        if (!k.toString().equals(volKey) || ad.items.isEmpty()) {
            volKey = k.toString();
            ad.setItems(build(vols));
            restoreHome();
        } else {
            for (Utils.Vol v : vols) {
                for (int i = 0; i < ad.items.size(); i++) {
                    HomeItem it = ad.items.get(i);
                    if (it.type == HomeItem.STORAGE && it.path.equals(v.dir)) {
                        String before = it.big + "|" + it.subtitle + "|" + it.progress;
                        fillVol(it, v);
                        if (!before.equals(it.big + "|" + it.subtitle + "|" + it.progress)) ad.changed(i);   // unchanged numbers: the card is not touched at all
                    }
                }
            }
        }
    }

    private void fillVol(HomeItem i, Utils.Vol v) {
        i.title = v.name;
        i.big = Utils.fmt(v.free);
        i.subtitle = "free of " + Utils.fmt(v.total) + " \u2022 " + Utils.fmt(v.used) + " used";   // free + used = total
        i.primary = v.primary;
        i.progress = v.total == 0 ? 0 : (int) Math.min(100, 100 * v.used / v.total);
    }

    private List<HomeItem> build(List<Utils.Vol> vols) {
        loadSubs();   // the saved card numbers must be known BEFORE the cards are built: otherwise every start shows "…" and the numbers pop in
        List<HomeItem> st = new ArrayList<>();
        // only the device storage is a card; every other storage (memory card, USB, cloud drives) is on the card's second page (swipe it), see StoragePager
        List<String> others = new ArrayList<>();
        for (Utils.Vol v : vols) if (!v.primary) others.add(v.name == null || v.name.trim().isEmpty() ? "SD card" : v.name.trim());
        for (Utils.Vol v : vols) {
            if (!v.primary) continue;
            HomeItem i = new HomeItem();
            i.type = HomeItem.STORAGE; i.group = 0; i.id = "vol:" + v.dir.getPath(); i.path = v.dir;
            i.icon = R.drawable.ic_phone;
            fillVol(i, v);
            i.othersCount = others.size(); i.othersNames = android.text.TextUtils.join(", ", others);
            st.add(i);
        }
        List<HomeItem> cat = new ArrayList<>(Arrays.asList(
                HomeItem.card("downloads", "Downloads", R.drawable.ic_download, 1),
                HomeItem.card("images", "Images", R.drawable.ic_image, 1),
                HomeItem.card("videos", "Videos", R.drawable.ic_video, 1),
                HomeItem.card("audio", "Audio", R.drawable.ic_audio, 1),
                HomeItem.card("docs", "Documents", R.drawable.ic_document, 1),
                HomeItem.card("apps", "Apps", R.drawable.ic_apps, 1)));
        List<HomeItem> col = new ArrayList<>(Arrays.asList(
                HomeItem.card("safe", "Safe Folder", R.drawable.ic_lock, 2),
                HomeItem.card("whatsapp", "WhatsApp", R.drawable.ic_whatsapp, 2)));
        List<HomeItem> del = new ArrayList<>(Arrays.asList(
                HomeItem.card("bin", "Bin", R.drawable.ic_delete, 3),
                HomeItem.card("clean", "Clean", R.drawable.ic_clean, 3),
                HomeItem.card("tree", "Analysis", R.drawable.ic_analyze, 3)));
        for (HomeItem c : cat) c.subtitle = SUBS.containsKey(c.id) ? SUBS.get(c.id) : "…";
        for (HomeItem c : col) if (SUBS.containsKey(c.id)) c.subtitle = SUBS.get(c.id);
        for (HomeItem c : del) if (SUBS.containsKey(c.id)) c.subtitle = SUBS.get(c.id);
        for (HomeItem c : del) if ("clean".equals(c.id)) c.subtitle = "Free up space";
        for (HomeItem c : del) if ("tree".equals(c.id)) c.subtitle = null;   // just the name, nothing under it

        List<HomeItem> out = new ArrayList<>();
        out.addAll(sorted(st));
        final boolean heads = !Utils.isLand(this);   // horizontal: no headings, the columns are enough
        if (heads) out.add(HomeItem.header("h1", "Categories"));
        out.addAll(sorted(cat));
        if (heads) out.add(HomeItem.header("h2", "Collections"));
        out.addAll(sorted(col));
        if (heads) out.add(HomeItem.header("h3", "Delete"));
        out.addAll(sorted(del));
        return out;
    }

    private List<HomeItem> sorted(List<HomeItem> l) {
        final List<String> ord = Arrays.asList(Utils.prefs(this).getString("order", "").split(","));
        Collections.sort(l, (a, b) -> {
            int x = ord.indexOf(a.id), y = ord.indexOf(b.id);
            return Integer.compare(x < 0 ? 999 : x, y < 0 ? 999 : y);
        });
        return l;
    }

    private void saveOrder() {
        StringBuilder sb = new StringBuilder();
        List<HomeAdapter> src = new ArrayList<>();
        if (ad.parts().isEmpty()) src.add(ad); else src.addAll(ad.parts());   // horizontal: the order of every list
        for (HomeAdapter sa : src) for (HomeItem i : sa.items) if (i.type != HomeItem.HEADER) sb.append(i.id).append(',');
        Utils.prefs(this).edit().putString("order", sb.toString()).apply();
    }

    // ---------------- sizes (background) ----------------
    private long mediaSize(Uri uri, String sel) {
        long s = 0;
        try (Cursor c = getContentResolver().query(uri, new String[]{MediaStore.MediaColumns.SIZE}, (sel == null || sel.isEmpty() ? "" : "(" + sel + ") AND ") + "_data NOT LIKE '%/.FilesBin/%'", null, null)) {
            while (c != null && c.moveToNext()) s += c.getLong(0);
        } catch (Exception ignored) { Utils.log(ignored); }
        return s;
    }

    private void computeSizes() {
        sizesAt = System.currentTimeMillis(); sizesVer = Utils.fsVersion;
        ex.execute(() -> { try {
            final long img = mediaSize(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, null);
            final long vid = mediaSize(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, null);
            final long aud = mediaSize(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, null);
            final long doc = mediaSize(MediaStore.Files.getContentUri("external"), Utils.docSelection());
            final long dl = Utils.dirSize(Utils.downloads());
            int apps = 0;
            try {
                for (android.content.pm.ApplicationInfo a : getPackageManager().getInstalledApplications(0))
                    if ((a.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0) apps++;
            } catch (Exception ignored) { Utils.log(ignored); }
            final int appCount = apps;
            Utils.purgeBin(this);
            final int binCount = Utils.binCount(this);
            String[] sf = Utils.safeDir(this).list();
            final int safeCount = sf == null ? 0 : sf.length;
            h.post(() -> {
                SUBS.put("images", Utils.fmt(img)); SUBS.put("videos", Utils.fmt(vid));
                SUBS.put("audio", Utils.fmt(aud)); SUBS.put("docs", Utils.fmt(doc));
                SUBS.put("downloads", Utils.fmt(dl)); SUBS.put("apps", appCount + " apps");
                SUBS.put("bin", binCount + " items");
                saveSubs();
                // numbers already on screen never change under your eyes: the fresh ones are saved and shown from the next start (only an empty "…" card is filled now)
                String[][] fresh = {{"images", Utils.fmt(img)}, {"videos", Utils.fmt(vid)}, {"audio", Utils.fmt(aud)}, {"docs", Utils.fmt(doc)},
                        {"downloads", Utils.fmt(dl)}, {"apps", appCount + " apps"}, {"bin", binCount + " items"}};
                for (String[] f : fresh) {
                    String shown = null;
                    for (HomeItem it : ad.items) if (f[0].equals(it.id)) shown = it.subtitle;
                    if (shown == null || shown.isEmpty() || "\u2026".equals(shown)) ad.setSub(f[0], f[1]);
                }
            });
        } catch (Throwable ignored) { Utils.log(ignored); } });
    }

    // ---------------- navigation ----------------
    // ---------------- other storages (second page of the storage card) ----------------
    private Boolean dotsHideSeen;
    private Boolean docsAccessSeen;   // v358: last "All files access" state the system file picker was told about

    private static final class CloudDrive {
        String name, pkg; android.graphics.drawable.Drawable icon;
    }

    /** cloud / other drives that offer their files to the system file picker (Google Drive, Dropbox, OneDrive ...). Phone's own providers are left out
     *  (device storage, downloads, media: they are already here). Needs the DOCUMENTS_PROVIDER entry in the manifest's queries. Background thread. */
    private List<CloudDrive> cloudDrives() {
        List<CloudDrive> out = new ArrayList<>();
        try {
            android.content.pm.PackageManager pm = getPackageManager();
            Set<String> seen = new HashSet<>();
            for (android.content.pm.ResolveInfo ri : pm.queryIntentContentProviders(new Intent("android.content.action.DOCUMENTS_PROVIDER"), 0)) {
                android.content.pm.ProviderInfo pi = ri.providerInfo;
                if (pi == null || pi.packageName == null || pi.applicationInfo == null) continue;
                String pk = pi.packageName;
                if (pk.equals(getPackageName()) || pk.startsWith("com.android.") || pk.equals("com.google.android.documentsui")
                        || pk.equals("com.google.android.providers.media.module")) continue;
                if (!seen.add(pk)) continue;
                CloudDrive c = new CloudDrive();
                c.pkg = pk;
                CharSequence lab = pi.applicationInfo.loadLabel(pm);
                c.name = lab == null || lab.toString().trim().isEmpty() ? pk : lab.toString().trim();
                try { c.icon = pi.applicationInfo.loadIcon(pm); } catch (Throwable t) { Utils.log(t); }
                out.add(c);
            }
            Collections.sort(out, (a, b) -> a.name.compareToIgnoreCase(b.name));
        } catch (Throwable t) { Utils.log(t); }
        return out;
    }

    /** tap on the "Other storages" card: a sheet with every other storage - memory card / USB open here, cloud drives open in their own app */
    private void showOtherStorages() {
        if (isFinishing() || isDestroyed()) return;
        final List<Utils.Vol> local = new ArrayList<>();
        if (lastVols != null) for (Utils.Vol v : lastVols) if (!v.primary) local.add(v);
        Utils.IO.execute(() -> {
            final List<CloudDrive> cloud = cloudDrives();
            h.post(() -> { if (!isFinishing() && !isDestroyed()) buildStoragesSheet(local, cloud); });
        });
    }

    private void buildStoragesSheet(List<Utils.Vol> local, List<CloudDrive> cloud) {
        final LinearLayout[] rows = new LinearLayout[1];
        final com.google.android.material.bottomsheet.BottomSheetDialog d = Sheets.panel(this, "Other storages", "Memory card, USB and cloud drives", rows, false);
        final float dn = getResources().getDisplayMetrics().density;
        for (final Utils.Vol v : local) {
            final String name = v.name == null || v.name.trim().isEmpty() ? "SD card" : v.name.trim();
            storageRow(rows[0], d, name, R.drawable.ic_sd_card, null, () -> startActivity(new Intent(this, BrowserActivity.class)
                    .putExtra(BrowserActivity.X_TITLE, name).putExtra(BrowserActivity.X_MODE, "path").putExtra(BrowserActivity.X_PATH, v.dir.getPath())));
        }
        for (final CloudDrive c : cloud) {
            storageRow(rows[0], d, c.name, R.drawable.ic_sd_card, c.icon, () -> {
                try {
                    Intent li = getPackageManager().getLaunchIntentForPackage(c.pkg);
                    startActivity(li != null ? li : new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE));
                } catch (Exception e) {
                    Utils.log(e);
                    android.widget.Toast.makeText(this, "Can't open " + c.name, android.widget.Toast.LENGTH_SHORT).show();
                }
            });
        }
        if (local.isEmpty() && cloud.isEmpty()) {
            TextView none = new TextView(this);
            none.setText("No other storage found");
            none.setTextColor(com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF666666));
            none.setTextSize(15f);
            none.setPadding(Math.round(22 * dn), Math.round(14 * dn), Math.round(22 * dn), Math.round(20 * dn));
            rows[0].addView(none);
        }
        Sheets.present(this, d);
    }

    /** one row of the sheet: icon on the left, name on the right of it (a drawable icon = an app's own picture, not tinted) */
    private void storageRow(LinearLayout parent, final com.google.android.material.bottomsheet.BottomSheetDialog d, String name, int iconRes,
                            android.graphics.drawable.Drawable icon, final Runnable open) {
        View r = android.view.LayoutInflater.from(this).inflate(R.layout.sheet_row, parent, false);
        r.findViewById(R.id.row_radio).setVisibility(View.GONE);
        r.findViewById(R.id.row_check).setVisibility(View.GONE);
        android.widget.ImageView ic = r.findViewById(R.id.row_icon);
        if (icon != null) {
            int pd = Math.round(6 * getResources().getDisplayMetrics().density);
            ic.setPadding(pd, pd, pd, pd);
            ic.setImageTintList(null);
            ic.setImageDrawable(icon);
        } else ic.setImageResource(iconRes);
        ((TextView) r.findViewById(R.id.row_text)).setText(name);
        final boolean[] hit = {false};
        r.setOnClickListener(x -> { if (hit[0]) return; hit[0] = true; d.dismiss(); open.run(); });
        parent.addView(r);
    }

    private void openItem(HomeItem it) {
        Intent i = new Intent(this, BrowserActivity.class);
        i.putExtra(BrowserActivity.X_TITLE, it.title);
        switch (it.id) {
            case "images": case "videos": case "audio": case "docs": case "downloads": case "apps": case "tagged": case "bin": case "whatsapp":
                i.putExtra(BrowserActivity.X_MODE, "cat").putExtra(BrowserActivity.X_CAT, it.id); break;
            case "safe": openSafe(); return;
            case "clean": startActivity(new Intent(this, CleanActivity.class)); return;
            case "tree": startActivity(new Intent(this, StorageTreeActivity.class)); return;
            default:
                i.putExtra(BrowserActivity.X_MODE, "path").putExtra(BrowserActivity.X_PATH, it.path.getPath());
        }
        startActivity(i);
    }

    /** the Safe folder opens behind its own PIN (the first time the PIN is created) */
    private void openSafe() { authLauncher.launch(new Intent(this, SafePinActivity.class)); }

    private void launchSafe() {
        Utils.ioLow(() -> SafeCrypt.migrate(this));   // files that were put in the Safe by an older version get encrypted now
        startActivity(new Intent(this, BrowserActivity.class)
                .putExtra(BrowserActivity.X_TITLE, "Safe folder")
                .putExtra(BrowserActivity.X_MODE, "path")
                .putExtra(BrowserActivity.X_PATH, Utils.safeDir(this).getPath())
                .putExtra("safe", true));
    }
}
