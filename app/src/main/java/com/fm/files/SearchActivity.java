package com.fm.files;

import android.content.Intent;
import android.media.MediaScannerConnection;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.MotionEvent;
import android.widget.HorizontalScrollView;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.view.WindowManager;
import android.view.animation.AnimationUtils;
import android.view.animation.Interpolator;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;
import android.util.SparseArray;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.shape.ShapeAppearanceModel;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import java.io.File;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Search: query + WhatsApp-style tabs (All / Photos / Videos / Audio / Documents / Other),
 * a Filter drop-down card (By time / By source / By format - only what exists in the results),
 * and long-press selection with the same bottom action bar as the folder screens.
 */
public class SearchActivity extends FmActivity {
    @Override protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Utils.noSplitLand(base)); }   // split screen: never the horizontal layout
    static final String[] SORT_NAMES = {"Newest date first", "Oldest date first", "Largest first", "Smallest first", "Name A \u2192 Z", "Name Z \u2192 A"};
    static final String[] TAB_NAMES = {"All", "Photos", "Videos", "Audio", "Documents", "APKs", "Archives", "Other"};
    static final int NT = TAB_NAMES.length;   // page 0 = All, page p = tab p-1
    static final String[] TIME_NAMES = {"Today", "Past 3 days", "Past 7 days", "Past 30 days"};
    static final String[] SRC_NAMES = {"WhatsApp", "Telegram", "Downloads", "Bluetooth", "Screenshots", "Camera", "Instagram"};
    static final String[][] SRC_KEYS = {{"/whatsapp"}, {"/telegram"}, {"/download"}, {"/bluetooth"}, {"/screenshot"}, {"/dcim/camera"}, {"/instagram"}};
    static final int MAX_RESULTS = 3000, ACT_SHOW = 9001;

    private EditText query;
    private View clear, hint, progress, toggle, more, scrim, filterBtn, searchRow, selTop;
    private TextView hintText, section, filterText, selTitle, selSub;
    private ImageView filterIcon, filterArrow;
    private MaterialCardView filterCard, selBar;
    private LinearLayout filterContent, selRow;
    private TabLayout tabs;
    private ViewPager2 pager;
    private int[] tabOrd = Reorder.identity(8), tabInv = Reorder.identity(8);   // pager position <-> page (tabs can be re-ordered with a long press)
    private FileAdapter adapter;                         // the adapter of the page on screen
    private final FileAdapter[] adapters = new FileAdapter[NT];
    private final SparseArray<RecyclerView> views = new SparseArray<>();
    private int curPage;
    // results: sorted entries per page, items are built only for the page on screen + its neighbours
    private List<List<FileIndex.Entry>> entryLists = new ArrayList<>();
    private List<FileItem> recentItems = new ArrayList<>();
    private final boolean[] loaded = new boolean[NT];
    private final long[] pageVer = new long[NT];   // Utils.fsVersion at which each page was last checked against the disk
    private int[] counts = new int[NT];
    private String lastLabels = "";
    private boolean lastDef, haveResults;
    private int gen;
    private final boolean[] loading = new boolean[NT];
    private String[] words = new String[0];
    private final ExecutorService matEx = Utils.screenExecutor();

    private int tab = -1;                 // -1 All, 0 Photos, 1 Videos, 2 Audio, 3 Documents, 4 APKs, 5 Archives, 6 Other (see tabOf)
    private int timeIdx = -1;             // -1 none, else index in TIME_NAMES
    private int srcIdx = -1;              // -1 none, else index in SRC_NAMES
    private String format;                // null or "PNG" ...
    private int sortIdx = 0;
    private boolean grid, home, cardOpen, selecting;
    private int appliedCols;
    private volatile int token;

    // what exists in the current results (drives the Filter card)
    private boolean[] optTime = new boolean[4];
    private List<Integer> optSrc = new ArrayList<>();
    private List<String> optFmt = new ArrayList<>();
    private boolean optsReady;

    private final ExecutorService ex = Utils.screenExecutor();
    private final ExecutorService opEx = Utils.screenExecutor();
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable go = () -> { try { run(); } catch (RuntimeException e) { Utils.log(e); } };   // a search step never takes the app down
    private final Runnable readyCb = this::onIndexReady;
    private Interpolator decel, std;
    private OnBackPressedCallback uiBack;
    private ActivityResultLauncher<Intent> pickLauncher;
    private List<File> pending = new ArrayList<>();
    private int navNormal;
    private boolean selBuilt;
    private boolean imeUp, swiping, riseAllowed = true;   // keyboard on screen / pager being swiped / results may rise in (never while or after swiping)
    private long settledAt;   // when the pager last came to rest: a page beside the one on screen gets its rows only a moment after that
    private final RecyclerView.RecycledViewPool pagePool = new RecyclerView.RecycledViewPool();   // rows are shared between the result pages: a new page takes ready rows instead of inflating its own
    private final java.util.WeakHashMap<RecyclerView, String> laySig = new java.util.WeakHashMap<>();   // how each page list was last laid out (layoutFor skips a page that is already right)
    { pagePool.setMaxRecycledViews(1, 64); pagePool.setMaxRecycledViews(2, 64); }
    private HorizontalScrollView tagStrip; private LinearLayout tagRow;
    private String tagSig = "";
    private List<TagHit> tagHits = new ArrayList<>();
    private static final int[] CHIP_COLORS = {0xFF1E88E5, 0xFF00897B, 0xFF43A047, 0xFFFB8C00, 0xFFD81B60, 0xFF8E24AA, 0xFFE53935, 0xFF3949AB};
    private String cardSig = "";
    private final List<List<Chip>> chipGroups = new ArrayList<>();
    private final List<int[]> chipCur = new ArrayList<>();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        grid = Utils.prefs(this).getBoolean("view_search", false);   // list / grid is remembered
        Utils.bars(this, Utils.barColor(this), Utils.bodyColor(this));
        setContentView(R.layout.activity_search);
        decel = AnimationUtils.loadInterpolator(this, R.interpolator.m3_emphasized_decelerate);
        std = AnimationUtils.loadInterpolator(this, R.interpolator.m3_standard);
        findViewById(R.id.top).setBackgroundColor(Utils.barColor(this));
        query = findViewById(R.id.query); clear = findViewById(R.id.clear);
        toggle = findViewById(R.id.layout_toggle); more = findViewById(R.id.more);
        searchRow = findViewById(R.id.search_row); selTop = findViewById(R.id.sel_top);
        selTitle = findViewById(R.id.sel_title); selSub = findViewById(R.id.sel_sub);
        home = getIntent().getBooleanExtra("home", false);
        String rootExtra = getIntent().getStringExtra("root");   // opened from inside a folder: only that folder (and what is under it) is searched
        if (rootExtra != null && !rootExtra.isEmpty()) {
            rootPrefix = rootExtra.endsWith("/") ? rootExtra : rootExtra + "/";
            String rn = new File(rootExtra).getName();
            query.setHint(rn.isEmpty() ? "Search" : "Search in " + rn);
        }
        // Home / folder search looks like the category search: the same search capsule (pill + search icon)
        hint = findViewById(R.id.hint); hintText = (TextView) hint; progress = findViewById(R.id.progress);
        section = findViewById(R.id.section); pager = findViewById(R.id.pager);
        tabs = findViewById(R.id.tabs);
        scrim = findViewById(R.id.scrim); filterCard = findViewById(R.id.filter_card); filterContent = findViewById(R.id.filter_content);
        filterBtn = findViewById(R.id.filter_btn); filterText = findViewById(R.id.filter_text);
        filterIcon = findViewById(R.id.filter_icon); filterArrow = findViewById(R.id.filter_arrow);
        selBar = findViewById(R.id.sel_bar); selRow = findViewById(R.id.sel_row);
        selBar.setCardBackgroundColor(Utils.raisedColor(this));
        Utils.liftPanel(this, selBar);   // horizontal: the right-side panel reaches the top and the bottom of the screen
        tagStrip = findViewById(R.id.tag_strip); tagRow = findViewById(R.id.tag_row);

        // filter card: touches both screen edges, big rounded bottom corners
        float d = getResources().getDisplayMetrics().density;
        filterCard.setShapeAppearanceModel(ShapeAppearanceModel.builder()
                .setTopLeftCornerSize(0f).setTopRightCornerSize(0f)
                .setBottomLeftCornerSize((Utils.isLand(this) ? 24 : 36) * d).setBottomRightCornerSize((Utils.isLand(this) ? 24 : 36) * d).build());
        filterCard.setCardBackgroundColor(Utils.raisedColor(this));
        // horizontal: the screen is short, so the card is compact - one line per group (title on the left, its chips in a row that scrolls sideways)
        if (Utils.isLand(this)) filterContent.setPadding(Math.round(20 * d), Math.round(2 * d), Math.round(12 * d), Math.round(14 * d));

        int preset = getIntent().getIntExtra("preset", -1); // opened from Images / Videos / Audio / Documents
        if (preset >= 0 && preset < 5) tab = preset == 4 ? 6 : preset;   // Other moved to the end (APKs + Archives come before it)
        curPage = tab + 1;

        findViewById(R.id.back).setOnClickListener(v -> {   // arrow: leave search directly (keyboard included)
            dropFocus(); finish();
        });
        clear.setOnClickListener(v -> { query.setText(""); keyboardOn(); });
        findViewById(R.id.sel_close).setOnClickListener(v -> endSel());
        findViewById(R.id.sel_all).setOnClickListener(v -> {
            if (adapter.count() > 0 && adapter.sel.size() >= adapter.count()) endSel();   // all ticked: un-tick everything
            else { adapter.selectAll(); updateSel(); }
        });
        filterBtn.setOnClickListener(v -> setCard(!cardOpen));
        scrim.setOnClickListener(v -> setCard(false));
        ((android.widget.ImageButton) toggle).setImageResource(grid ? R.drawable.ic_view_list : R.drawable.ic_grid_view);
        toggle.setOnClickListener(v -> Motion.switchLayout(views.get(curPage),
                () -> ((android.widget.ImageButton) toggle).setImageResource(grid ? R.drawable.ic_grid_view : R.drawable.ic_view_list),   // the button answers at once
                () -> { grid = !grid; Utils.prefs(this).edit().putBoolean("view_search", grid).apply(); applyLayout(); }));
        more.setOnClickListener(v -> {
            PopupMenu pm = new PopupMenu(this, v);
            pm.getMenu().add(0, 1, 0, "Sort by");
            pm.getMenu().add(0, 2, 1, "Reset filters");
            pm.setOnMenuItemClickListener(mi -> {
                if (mi.getItemId() == 1) Sheets.single(this, "Sort by", SORT_NAMES, sortIdx, i -> { sortIdx = i; schedule(0); });
                else resetFilters();
                return true;
            });
            pm.show();
        });

        uiBack = new OnBackPressedCallback(false) {
            @Override public void handleOnBackPressed() {
                if (cardOpen) setCard(false);
                else if (selecting) endSel();
                else if (imeUp) { imeUp = false; dropFocus(); }   // 1st back: only the keyboard goes, 2nd back: the search closes
                syncBack();
            }
        };
        final View decor = getWindow().getDecorView();
        decor.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            WindowInsetsCompat w = ViewCompat.getRootWindowInsets(decor);
            boolean up = w != null && w.isVisible(WindowInsetsCompat.Type.ime());
            if (up != imeUp) { imeUp = up; syncBack(); }
            // the window no longer resizes (the selection bar stays at the very bottom, under the keyboard);
            // only the results area is lifted above the keyboard so the last results can still be reached
            int lift = 0;
            if (up) {
                int ime = w.getInsets(WindowInsetsCompat.Type.ime()).bottom, bars = w.getInsets(WindowInsetsCompat.Type.systemBars()).bottom;
                lift = Math.max(0, ime - bars);
            }
            View area = (View) pager.getParent();
            ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) area.getLayoutParams();
            if (mlp.bottomMargin != lift) { mlp.bottomMargin = lift; area.setLayoutParams(mlp); }
        });
        getOnBackPressedDispatcher().addCallback(this, uiBack);

        pickLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), r -> {
            if (r.getResultCode() == RESULT_OK && r.getData() != null) {
                String dir = r.getData().getStringExtra(BrowserActivity.X_PATH);
                if (dir != null && !pending.isEmpty()) transfer(new ArrayList<>(pending), new File(dir), true);
            }
        });

        FileAdapter.L listener = new FileAdapter.L() {
            @Override public void click(FileItem i) {
                if (selecting) { adapter.toggle(i); updateSel(); return; }
                openResult(i);
            }
            @Override public boolean longClick(FileItem i) {
                if (i.header != null) return false;
                if (selecting) {   // 1st long press selected, the 2nd one lifts the files (drag mode)
                    if (!adapter.sel.contains(i)) { adapter.toggle(i); updateSel(); }
                    DragOut.start(SearchActivity.this, adapter, views.get(curPage), i, selFiles());
                    return true;
                }
                startSel(i);
                updateSel();
                return true;
            }
        };
        for (int i = 0; i < NT; i++) {
            adapters[i] = new FileAdapter(listener);
            adapters[i].search = true; adapters[i].showMore = false; adapters[i].smallDot = true; adapters[i].roundTiles = true;
        }
        adapter = adapters[curPage];
        for (int i = 0; i < NT; i++) entryLists.add(new ArrayList<FileIndex.Entry>());
        java.util.Arrays.fill(pageVer, Utils.fsVersion);   // the index is trusted as it is until a file operation changes something

        // swipe between All / Photos / Videos ... like WhatsApp: one page per tab, tabs follow the finger
        tabOrd = Reorder.perm(this, "search", TAB_NAMES); tabInv = Reorder.inverse(tabOrd);
        pager.setAdapter(new PageAdapter());
        pager.setOffscreenPageLimit(1);
        Motion.tuneSwipe(pager);   // the page follows the finger sooner
        pager.setCurrentItem(tabInv[curPage], false);
        setupTabs();
        pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override public void onPageSelected(int pos) { riseAllowed = false; onPage(tabOrd[pos]); }   // a page reached by swiping never plays the rise-in afterwards
            @Override public void onPageScrollStateChanged(int st) { swiping = st != ViewPager2.SCROLL_STATE_IDLE; if (!swiping) { settledAt = android.os.SystemClock.uptimeMillis(); if (swipeTail != null) h.post(() -> { if (!isFinishing() && !isDestroyed() && !swiping) runSwipeTail(); }); } }
        });

        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b2, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b2, int c) { }
            @Override public void afterTextChanged(Editable s) {
                clear.setVisibility(s.length() > 0 ? View.VISIBLE : View.GONE);
                riseAllowed = true;
                riseNext = true; SlideInAnimator.mute(900);   // search results always rise from below
                updateTopIcons();
                updateHistory();
                schedule(60);
            }
        });
        // tapping the search field while the Filter card is open closes the card (then the keyboard may open)
        query.setOnTouchListener((v, e) -> { if (e.getAction() == MotionEvent.ACTION_DOWN && cardOpen) setCard(false); return false; });
        query.setOnEditorActionListener((v, a, e) -> { if (a == EditorInfo.IME_ACTION_SEARCH) { saveSearch(query.getText().toString()); schedule(0); return true; } return false; });
        FileIndex.addListener(readyCb);
        FileIndex.ensure(this, false);
        updateFilterButton(); updateTopIcons();
        query.requestFocus();
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);   // (this call replaces the manifest value: keep "no resize" so the selection bar stays at the bottom)
        updateHistory();
        schedule(0);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (!inHistory(e)) Utils.dropFocusOnOutsideTap(this, e);   // a touch on the history (its bin / x icons) must not lower the keyboard
        DragOut.track(e); return super.dispatchTouchEvent(e);
    }

    private boolean inHistory(MotionEvent e) {
        if (histPanel == null || histPanel.getVisibility() != View.VISIBLE) return false;
        int[] l = new int[2]; histPanel.getLocationOnScreen(l);
        return e.getRawX() >= l[0] && e.getRawX() <= l[0] + histPanel.getWidth() && e.getRawY() >= l[1] && e.getRawY() <= l[1] + histPanel.getHeight();
    }

    private void syncBack() { if (uiBack != null) uiBack.setEnabled(cardOpen || selecting || imeUp); }

    // ---------------- last searches (Home / folder search, before anything is typed) ----------------
    private static final String HIST_KEY = "search_history";
    private static final int HIST_MAX = 5;
    private ScrollView histPanel;
    private LinearLayout histList;
    private View sectionRow;

    private List<String> loadHist() {
        List<String> l = new ArrayList<>();
        try {
            for (String q : Utils.prefs(this).getString(HIST_KEY, "").split("\n")) if (!q.trim().isEmpty() && l.size() < HIST_MAX) l.add(q.trim());
        } catch (Throwable t) { Utils.log(t); }
        return l;
    }

    private void storeHist(List<String> l) {
        Utils.prefs(this).edit().putString(HIST_KEY, android.text.TextUtils.join("\n", l)).apply();
    }

    /** a real search (keyboard search key, a result opened, a name from the list, leaving the screen) goes to the top of the list; the list keeps the last 5 */
    private void saveSearch(String q) {
        if (!home || q == null) return;
        q = q.trim();
        if (q.isEmpty() || q.indexOf('\n') >= 0) return;   // even one character is kept
        List<String> l = loadHist();
        for (int i = l.size() - 1; i >= 0; i--) if (l.get(i).equalsIgnoreCase(q)) l.remove(i);
        l.add(0, q);
        while (l.size() > HIST_MAX) l.remove(l.size() - 1);
        storeHist(l);
    }

    @Override protected void onPause() { super.onPause(); if (query != null) saveSearch(query.getText().toString()); }

    /** the field takes the focus back and the keyboard opens (after the x in the field / the bin icon of the history) */
    private void keyboardOn() {
        query.requestFocus();
        if (Utils.keyboardUp(this, query)) return;   // already up: nothing to do, so it never goes down and up again
        query.post(() -> {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(query, InputMethodManager.SHOW_IMPLICIT);
        });
    }

    private int attrColor(int attr) { return MaterialColors.getColor(query, attr); }

    /** nothing typed yet: the last searches are shown under the search bar (tap one to search it at once); once there is text the tabs (All / Photos / Videos ...) and the results take over */
    private void updateHistory() {
        if (!home) return;
        List<String> l = loadHist();
        boolean show = query.getText().length() == 0 && !selecting;   // nothing typed: no tabs; the history, or a blank page when there is none
        if (histPanel == null) {
            if (!show) return;
            float d = getResources().getDisplayMetrics().density;
            histPanel = new ScrollView(this);
            histPanel.setBackgroundColor(Utils.bodyColor(this));
            histPanel.setOverScrollMode(View.OVER_SCROLL_NEVER);
            histPanel.setVerticalScrollBarEnabled(false);
            histList = new LinearLayout(this);
            histList.setOrientation(LinearLayout.VERTICAL);
            histList.setPadding(0, Math.round(4 * d), 0, Math.round(24 * d));
            histPanel.addView(histList, new FrameLayout.LayoutParams(-1, -2));
            ((FrameLayout) pager.getParent()).addView(histPanel, new FrameLayout.LayoutParams(-1, -1));   // over the pages, under nothing
            sectionRow = (View) section.getParent();
        }
        if (show) buildHistory(l);
        histPanel.setVisibility(show ? View.VISIBLE : View.GONE);
        tabs.setVisibility(show ? View.GONE : View.VISIBLE);
        sectionRow.setVisibility(show ? View.GONE : View.VISIBLE);
    }

    private void buildHistory(List<String> l) {
        float d = getResources().getDisplayMetrics().density;
        int on = attrColor(com.google.android.material.R.attr.colorOnSurface), var = attrColor(com.google.android.material.R.attr.colorOnSurfaceVariant);
        histList.removeAllViews();
        if (l.isEmpty()) return;
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        head.setPadding(Math.round(20 * d), Math.round(4 * d), Math.round(4 * d), 0);
        TextView t = new TextView(this);
        t.setText("Search history");
        t.setTextSize(14);
        t.setTextColor(var);
        t.setTypeface(getResources().getFont(R.font.rubik_bold));
        head.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        ImageView clr = new ImageView(this);   // icon only: removes every recent search
        clr.setImageResource(R.drawable.ic_delete);
        clr.setImageTintList(android.content.res.ColorStateList.valueOf(var));
        clr.setContentDescription("Clear recent searches");
        clr.setPadding(Math.round(10 * d), Math.round(10 * d), Math.round(10 * d), Math.round(10 * d));
        clr.setOnClickListener(v -> { storeHist(new ArrayList<>()); updateHistory(); keyboardOn(); });
        head.addView(clr, new LinearLayout.LayoutParams(Math.round(44 * d), Math.round(44 * d)));
        histList.addView(head);
        for (final String q : l) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(Math.round(52 * d));
            row.setPadding(Math.round(20 * d), 0, Math.round(4 * d), 0);
            android.util.TypedValue tv = new android.util.TypedValue();
            if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) row.setBackgroundResource(tv.resourceId);
            ImageView ic = new ImageView(this);
            ic.setImageResource(R.drawable.ic_history);
            ic.setImageTintList(android.content.res.ColorStateList.valueOf(var));
            row.addView(ic, new LinearLayout.LayoutParams(Math.round(22 * d), Math.round(22 * d)));
            TextView tx = new TextView(this);
            tx.setText(q);
            tx.setTextSize(16);
            tx.setTextColor(on);
            tx.setSingleLine(true);
            tx.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tx.setPadding(Math.round(16 * d), 0, Math.round(8 * d), 0);
            row.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
            ImageView x = new ImageView(this);   // removes this one search from the list
            x.setImageResource(R.drawable.ic_close);
            x.setImageTintList(android.content.res.ColorStateList.valueOf(var));
            x.setPadding(Math.round(12 * d), Math.round(12 * d), Math.round(12 * d), Math.round(12 * d));
            x.setOnClickListener(v -> {
                List<String> cur = loadHist();
                cur.remove(q);
                storeHist(cur);
                updateHistory();
            });
            row.addView(x, new LinearLayout.LayoutParams(Math.round(44 * d), Math.round(44 * d)));
            row.setOnClickListener(v -> {   // search it at once
                saveSearch(q);
                query.setText(q);
                query.setSelection(q.length());
                dropFocus();
                schedule(0);
            });
            histList.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    private void updateTopIcons() {
        // grid / list + 3 dots are there from the start (before typing, in every tab incl. All, also when opened from Home / a folder)
        toggle.setVisibility(View.VISIBLE);
        more.setVisibility(View.VISIBLE);
    }

    // ---------------- tabs (WhatsApp style pills) ----------------
    private void setupTabs() {
        float d = getResources().getDisplayMetrics().density;
        int barNow = Utils.barColor(this);
        tabs.setBackgroundColor(barNow);
        tabs.setPadding((int) (10 * d), (int) (4 * d), (int) (10 * d), (int) (6 * d));
        tabs.setClipToPadding(false);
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
        new TabLayoutMediator(tabs, pager, (t, pos) -> t.setText(TAB_NAMES[tabOrd[pos]])).attach();
        Motion.jumpTabsSettled(tabs, pager, pos -> prepareJump(tabOrd[pos]));   // first -> last capsule: the capsule glides to the end first, the page changes behind a fade after it (no flying through the pages in between)
        Reorder.tabs(this, tabs, "search", "Category order", TAB_NAMES, tabOrd);
    }

    // ---------------- filter card ----------------
    private boolean filtersDefault() { return tab == -1 && !anyFilter(); }
    private boolean anyFilter() { return timeIdx >= 0 || srcIdx >= 0 || format != null; }

    private void resetFilters() {
        timeIdx = -1; srcIdx = -1; format = null; sortIdx = 0;
        optsReady = false;
        updateFilterButton(); updateTopIcons(); buildCard();
        optsAsync();
        schedule(0);   // stays on the capsule (tab) that is open: Documents stays Documents, it never jumps to All
    }

    private void updateFilterButton() {
        int c = anyFilter()
                ? MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, 0xFF006D3B)
                : MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, 0xFF1A1C1B);
        filterText.setTextColor(c);
        filterIcon.setImageTintList(android.content.res.ColorStateList.valueOf(c));
    }

    private boolean pendingOpen;   // Filter tapped before the options were ready: the card opens the moment they are (no half-empty card, no rebuild during the slide)

    private void setCard(boolean open) {
        if (!open && pendingOpen) { pendingOpen = false; return; }   // tapped again while waiting: cancel
        if (open == cardOpen) return;
        if (open && !optsReady && FileIndex.isReady()) {
            if (!pendingOpen) { pendingOpen = true; dropFocus(); optsAsync(); }
            return;
        }
        pendingOpen = false;
        cardOpen = open;
        syncBack();
        final float d = getResources().getDisplayMetrics().density;
        scrim.setClickable(open);   // a closed card never leaves a see-through layer that eats taps / long presses
        filterArrow.animate().rotation(open ? 180f : 0f).setDuration(200).setInterpolator(Motion.SOFT).start();
        filterCard.animate().cancel(); scrim.animate().cancel(); if (cardAnim != null) cardAnim.cancel();
        if (open) {
            dropFocus();   // the keyboard never stays open behind the card
            buildCard();   // (options are ready here, and the chips were usually built already: only the slide is left to do)
            scrim.setAlpha(0f); scrim.setVisibility(View.VISIBLE);
            scrim.animate().alpha(1f).setDuration(160).setInterpolator(Motion.SOFT).start();
            // the card drops down out of the top edge: it is laid out first (so its real height is known), then slides into place
            filterCard.setAlpha(1f); filterCard.setTranslationY(-2000 * d); filterCard.setVisibility(View.VISIBLE);
            filterCard.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                @Override public boolean onPreDraw() {
                    filterCard.getViewTreeObserver().removeOnPreDrawListener(this);
                    if (!cardOpen) return true;
                    float hh = filterCard.getHeight();
                    slideCard(-hh - 8 * d, 0f, 240, Motion.SOFT, null);
                    // the chips follow one after the other
                    for (int g = 0; g < filterContent.getChildCount(); g++) {
                        View c = filterContent.getChildAt(g);
                        c.setAlpha(0f); c.setTranslationY(-6 * d);
                        c.animate().alpha(1f).translationY(0f).setStartDelay(30 + g * 24L).setDuration(200).setInterpolator(Motion.SOFT).start();
                    }
                    return true;
                }
            });
            if (!optsReady) schedule(0);   // only when the index was not ready at all
        } else {
            float hh = Math.max(filterCard.getHeight(), 40 * d);
            scrim.animate().alpha(0f).setDuration(150).setInterpolator(Motion.LEAVE).withEndAction(() -> { if (!cardOpen) scrim.setVisibility(View.GONE); }).start();
            slideCard(filterCard.getTranslationY(), -hh - 8 * d, 180, Motion.LEAVE, () -> { if (!cardOpen) filterCard.setVisibility(View.GONE); });
            // an animation that was cancelled never runs its end action: this makes sure the layers are really gone
            scrim.postDelayed(() -> { if (!cardOpen) { scrim.setVisibility(View.GONE); filterCard.setVisibility(View.GONE); } }, 320);
        }
    }

    private android.animation.ValueAnimator cardAnim;

    private int optTok;
    private String optsFor;   // the typed text the Filter options were made for (so clearing the field refreshes them)
    /** Works out only what the Filter card offers (times / sources / formats) for the tab on screen: no sorting and no new result lists.
     *  It runs in the background as soon as the page is idle, so the first tap on Filter finds everything ready. */
    private void optsAsync() {
        if (!FileIndex.isReady() || isFinishing()) return;
        final int mt = ++optTok;
        final String raw = query.getText().toString().trim().toLowerCase(Locale.ROOT);
        final String[] ws = raw.isEmpty() ? new String[0] : new String[]{raw};
        final int tabNow = tab;
        final long today = startOfToday(), now = System.currentTimeMillis();
        final long[] bucket = new long[4];
        for (int i = 0; i < 4; i++) bucket[i] = timeFrom(i, today, now);
        safe(ex, () -> {
            final FileIndex.Entry[] all = scoped(FileIndex.get());
            final boolean[] hasTime = new boolean[4];
            final boolean[] hasSrc = new boolean[SRC_NAMES.length];
            final HashMap<String, Integer> fmtCount = new HashMap<>();
            for (int i = 0; i < all.length; i++) {
                if ((i & 8191) == 0 && mt != optTok) return;
                FileIndex.Entry e = all[i];
                if (ws.length > 0 && !e.lname.contains(ws[0])) continue;
                if (tabNow >= 0 && tabOf(e.name, e.dir) != tabNow) continue;
                for (int k = 0; k < 4; k++) if (e.time >= bucket[k]) hasTime[k] = true;
                int src = sourceOf(e.path);
                if (src >= 0) hasSrc[src] = true;
                String fm = fmtOf(e);
                if (fm != null) { Integer c = fmtCount.get(fm); fmtCount.put(fm, c == null ? 1 : c + 1); }
            }
            final List<Integer> srcOpts = new ArrayList<>();
            for (int i = 0; i < hasSrc.length; i++) if (hasSrc[i]) srcOpts.add(i);
            List<Map.Entry<String, Integer>> fl = new ArrayList<>(fmtCount.entrySet());
            Collections.sort(fl, (a, b2) -> b2.getValue().intValue() != a.getValue().intValue() ? b2.getValue() - a.getValue() : a.getKey().compareTo(b2.getKey()));
            final List<String> fmtOpts = new ArrayList<>();
            for (int i = 0; i < fl.size() && i < 10; i++) fmtOpts.add(fl.get(i).getKey());
            h.post(() -> {
                if (mt != optTok || isFinishing() || isDestroyed()) return;
                optTime = hasTime; optSrc = srcOpts; optFmt = fmtOpts; optsReady = true; optsFor = raw;
                buildCard();   // chips are made now (card hidden or open), never in the middle of the slide
                if (pendingOpen) { pendingOpen = false; setCard(true); }
            });
        });
    }

    /**
     * The card slides out of / into the lower edge of the Filter button row (the top of the results area). It is clipped to that area, so it is
     * never drawn over the status bar, the search field or the tabs while it moves.
     */
    private void slideCard(float from, float to, int ms, android.view.animation.Interpolator ip, Runnable end) {
        if (cardAnim != null) cardAnim.cancel();
        setCardY(from);
        final android.animation.ValueAnimator va = android.animation.ValueAnimator.ofFloat(from, to);
        cardAnim = va;
        va.setDuration(ms); va.setInterpolator(ip);
        va.addUpdateListener(a -> setCardY((Float) a.getAnimatedValue()));
        va.addListener(new android.animation.AnimatorListenerAdapter() {
            private boolean cancelled;
            @Override public void onAnimationCancel(android.animation.Animator a) { cancelled = true; }
            @Override public void onAnimationEnd(android.animation.Animator a) { if (!cancelled && end != null) end.run(); }
        });
        va.start();
    }

    private void setCardY(float ty) {
        filterCard.setTranslationY(ty);
        int w = filterCard.getWidth(), h = filterCard.getHeight();
        if (ty < 0f && w > 0 && h > 0) filterCard.setClipBounds(new android.graphics.Rect(0, Math.min(h, Math.round(-ty)), w, h));   // only the part below the top of the results area is drawn
        else filterCard.setClipBounds(null);
    }

    /** hide the keyboard and take the focus away from the search field so the keyboard can't come back by itself */
    private void dropFocus() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(query.getWindowToken(), 0);
        View top = findViewById(R.id.top);
        top.setFocusableInTouchMode(true);
        top.requestFocus();
    }

    private static final class Spec {
        final String title; final List<String> names; final int cur; final Pick pick; final int accent;
        Spec(String t, List<String> n, int c, Pick p, int a) { title = t; names = n; cur = c; pick = p; accent = a; }
    }

    /** the Filter card: the groups are rebuilt only when the options really changed, otherwise the chips just flip their colour (no flicker) */
    private void buildCard() {
        List<Spec> specs = new ArrayList<>();
        // by time
        final List<String> t = new ArrayList<>(); final List<Integer> ti = new ArrayList<>();
        for (int i = 0; i < TIME_NAMES.length; i++) if (optTime[i] || timeIdx == i) { t.add(TIME_NAMES[i]); ti.add(i); }
        if (!t.isEmpty()) specs.add(new Spec("By time", t, ti.indexOf(timeIdx), p -> { timeIdx = p < 0 ? -1 : ti.get(p); }, 0));
        // by source
        final List<String> s = new ArrayList<>();
        final List<Integer> sv = new ArrayList<>(optSrc);
        if (srcIdx >= 0 && !sv.contains(srcIdx)) sv.add(srcIdx);
        Collections.sort(sv);
        for (int i : sv) s.add(SRC_NAMES[i]);
        if (!s.isEmpty()) specs.add(new Spec("By source", s, sv.indexOf(srcIdx), p -> { srcIdx = p < 0 ? -1 : sv.get(p); }, 3));
        // by format
        final List<String> f = new ArrayList<>(optFmt);
        if (format != null && !f.contains(format)) f.add(format);
        if (!f.isEmpty()) specs.add(new Spec("By format", f, f.indexOf(format), p -> { format = p < 0 ? null : f.get(p); }, 5));

        StringBuilder sg = new StringBuilder();
        for (Spec sp : specs) sg.append(sp.title).append(':').append(sp.names).append('|');
        if (specs.isEmpty()) sg.append(optsReady ? "none" : "wait");
        String sig = sg.toString();
        if (sig.equals(cardSig) && chipGroups.size() == specs.size() && filterContent.getChildCount() > 0) {
            for (int g = 0; g < specs.size(); g++) {   // same chips: only the picked one changes
                chipCur.get(g)[0] = specs.get(g).cur;
                List<Chip> cs = chipGroups.get(g);
                for (int k = 0; k < cs.size(); k++) if (cs.get(k).isChecked() != (k == specs.get(g).cur)) cs.get(k).setChecked(k == specs.get(g).cur);
            }
            return;
        }
        cardSig = sig;
        filterContent.removeAllViews(); chipGroups.clear(); chipCur.clear();
        for (Spec sp : specs) addGroup(sp);
        if (specs.isEmpty()) {
            TextView e = new TextView(this);
            e.setText(optsReady ? "No filters for these results" : "Getting filters\u2026");
            e.setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF666666));
            e.setTextSize(14);
            e.setPadding(0, (int) (8 * getResources().getDisplayMetrics().density), 0, (int) (8 * getResources().getDisplayMetrics().density));
            filterContent.addView(e);
        }
    }

    private interface Pick { void on(int pos); }

    /** colourful chip: tinted + coloured text when off, solid colour + white text when picked (never black) */
    private void paintChip(Chip c, int base) { /* same outline / tonal look as every other chip: set by chip_filter.xml */ }

    private void addGroup(final Spec sp) {
        float d = getResources().getDisplayMetrics().density;
        final boolean land = Utils.isLand(this);
        TextView tv = new TextView(this);
        tv.setText(sp.title); tv.setTextSize(14);
        tv.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(this, R.font.rubik_bold));
        tv.setTextColor(com.google.android.material.color.MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, 0xFF006A60));
        if (!land) { tv.setPadding((int) (4 * d), (int) (10 * d), 0, (int) (8 * d)); filterContent.addView(tv); }
        ChipGroup g = new ChipGroup(this);
        g.setChipSpacingHorizontal((int) (land ? 8 * d : 10 * d)); g.setChipSpacingVertical((int) (10 * d));
        if (land) g.setSingleLine(true);
        final int[] cur = {sp.cur};
        final List<Chip> chips = new ArrayList<>();
        for (int i = 0; i < sp.names.size(); i++) {
            final int pos = i;
            Chip c = (Chip) getLayoutInflater().inflate(R.layout.chip_filter, g, false);
            if (land) c.setChipMinHeight(32 * d);
            c.setText(sp.names.get(i));
            c.setChecked(i == cur[0]);
            paintChip(c, CHIP_COLORS[(sp.accent + i) % CHIP_COLORS.length]);
            Motion.press(c);
            c.setOnClickListener(v -> {
                int now = pos == cur[0] ? -1 : pos;   // tap again = off
                sp.pick.on(now);
                cur[0] = now;
                for (int k = 0; k < chips.size(); k++) chips.get(k).setChecked(k == now);
                riseAllowed = true; riseNext = true; SlideInAnimator.mute(900);
                topNext = true; filterContent.postDelayed(() -> topNext = false, 3000);   // a filter changes the results: they start from the top (flag dies by itself if nothing changed)
                updateFilterButton(); updateTopIcons(); schedule(0);
            });
            chips.add(c);
            g.addView(c);
        }
        chipGroups.add(chips); chipCur.add(cur);
        if (land) {   // one line: [title | chips ...]
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.addView(tv, new LinearLayout.LayoutParams((int) (88 * d), ViewGroup.LayoutParams.WRAP_CONTENT));
            android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false); hs.setOverScrollMode(View.OVER_SCROLL_NEVER); hs.setClipToPadding(false);
            hs.setPadding(0, (int) (3 * d), (int) (8 * d), (int) (3 * d));
            hs.addView(g, new android.widget.HorizontalScrollView.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            row.addView(hs, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            filterContent.addView(row);
        } else filterContent.addView(g);
    }

    // ---------------- layout ----------------
    private void applyLayout() {
        for (int i = 0; i < NT; i++) adapters[i].grid = grid;
        ((android.widget.ImageButton) toggle).setImageResource(grid ? R.drawable.ic_view_list : R.drawable.ic_grid_view);
        // only the page on screen is rebuilt now; the pages beside it follow one by one a moment later (all of them in one frame = the stutter)
        h.removeCallbacksAndMessages(relayoutTok);
        final RecyclerView cur = views.get(curPage);
        if (cur != null) layoutFor(cur, adapters[curPage]);
        for (int i = 0; i < views.size(); i++) {
            final int pg = views.keyAt(i);
            if (pg == curPage) continue;
            long delay = 180L * Math.abs(tabInv[pg] - tabInv[curPage]) + (tabInv[pg] > tabInv[curPage] ? 90 : 0);
            h.postAtTime(() -> { RecyclerView r = views.get(pg); if (r != null && !isFinishing()) layoutFor(r, adapters[pg]); },
                    relayoutTok, android.os.SystemClock.uptimeMillis() + delay);
        }
    }
    private final Object relayoutTok = new Object();

    private void layoutFor(RecyclerView r, FileAdapter ad) {
        ad.grid = grid;
        int span = grid ? Utils.gridCols(this) : Utils.listCols(this); // wide screens: more columns
        appliedCols = Utils.gridCols(this);
        float d = getResources().getDisplayMetrics().density;
        // Photos / Videos grid: the pictures touch both screen edges (gallery look); every other page keeps a little air at the sides
        int idx = java.util.Arrays.asList(adapters).indexOf(ad);
        boolean gallery = grid && (idx == 1 || idx == 2);
        int pad = (int) ((grid && !gallery ? 6 : 0) * d);
        // a page that is bound again (the pager gave its view back) and is already laid out like this keeps its rows: throwing them away and inflating
        // ~30 new ones inside the frame of the page change was the stutter
        String sig = System.identityHashCode(ad) + "|" + grid + "|" + span + "|" + pad + "|" + gallery;
        if (r.getAdapter() == ad && r.getLayoutManager() != null && sig.equals(laySig.get(r))) return;
        laySig.put(r, sig);
        r.setLayoutManager(span == 1 ? new SafeLinearManager(this) : new SafeGridManager(this, span));
        r.setPadding(pad, 0, pad, (int) (16 * d));
        r.setAdapter(null); r.setAdapter(ad);   // rows are re-created for the new layout
    }

    /** one page per tab: a list with its own fast scroller */
    private class PageAdapter extends RecyclerView.Adapter<PageAdapter.VH> {
        class VH extends RecyclerView.ViewHolder {
            final RecyclerView r; int pos = -1;
            VH(FrameLayout f, RecyclerView r) { super(f); this.r = r; }
        }
        @Override public VH onCreateViewHolder(ViewGroup parent, int t) {
            FrameLayout f = new FrameLayout(parent.getContext());
            f.setLayoutParams(new ViewGroup.LayoutParams(-1, -1));
            RecyclerView r = new RecyclerView(parent.getContext());
            r.setClipToPadding(false); r.setHasFixedSize(true);
            r.setItemViewCacheSize(20);   // rows that just left the screen stay bound: scrolling back is instant
            r.setRecycledViewPool(pagePool);   // (sizes are set once, on the shared pool)
            DragSelect.attach(r, (a2, i2) -> { a2.toggle(i2); updateSel(); });
            FastScroller fs = new FastScroller(parent.getContext());
            f.addView(r, new FrameLayout.LayoutParams(-1, -1));
            f.addView(fs, new FrameLayout.LayoutParams(-1, -1));
            fs.attach(r);
            return new VH(f, r);
        }
        @Override public void onBindViewHolder(VH h2, int dpos) {
            final int pos = tabOrd[dpos];   // the page shown at this position
            if (h2.pos >= 0 && views.get(h2.pos) == h2.r) views.remove(h2.pos);
            h2.pos = pos; views.put(pos, h2.r);
            layoutFor(h2.r, adapters[pos]);
        }
        @Override public void onViewRecycled(VH h2) { if (h2.pos >= 0 && views.get(h2.pos) == h2.r) views.remove(h2.pos); h2.pos = -1; }
        @Override public int getItemCount() { return NT; }
    }

    private void onPage(int pos) {
        if (pos == curPage) return;
        curPage = pos; tab = pos - 1;
        adapter = adapters[pos];
        if (selecting) endSel();
        if (format != null) tailSearch = true;
        format = null; optsReady = false;     // formats belong to the tab
        // What follows changes views (header line, tag strip, filter card, the next lists): in the middle of the page slide each of them is a dropped
        // frame. The state above is right at once; the views follow the moment the pager is at rest.
        afterSwipe(() -> {
            updateFilterButton(); updateTopIcons();
            if (cardOpen) buildCard();
            applyTagStrip();
            loadNear();
            refreshHeader();
            // The result lists of ALL tabs come from one search, so changing the page needs no new search. Only the Filter card options belong to the tab:
            // they are made when the card is open, or when the card is opened (setCard). A format filter that was dropped does change the results.
            boolean search = tailSearch;
            tailSearch = false;
            optsAsync();   // options of the new tab (the card is built from them when it is open, or later when it opens)
            if (search) schedule(380);
        });
    }

    private Runnable swipeTail;          // the work that waits for the pager to come to rest (the last page change wins; nothing gets lost: see tailSearch)
    private boolean tailSearch;          // a format filter was dropped by a page change that is still waiting: the search runs once after the pager is at rest
    private final Runnable swipeTailTick = new Runnable() {
        @Override public void run() {
            if (isFinishing() || isDestroyed() || swipeTail == null) return;
            if (swiping) { h.postDelayed(this, 40); return; }
            runSwipeTail();
        }
    };
    private void afterSwipe(Runnable r) {
        if (!swiping) { swipeTail = null; h.removeCallbacks(swipeTailTick); r.run(); return; }   // no slide in progress (a jump behind a fade, a restore): nothing to disturb
        swipeTail = r;
        h.removeCallbacks(swipeTailTick);
        h.postDelayed(swipeTailTick, 60);    // (the pager's own "at rest" call below also starts it: whichever comes first)
    }
    private void runSwipeTail() {
        Runnable t = swipeTail; swipeTail = null;
        h.removeCallbacks(swipeTailTick);
        if (t != null) t.run();
    }

    // ---------------- selection ----------------
    private void startSel(FileItem i) {
        selecting = true; syncBack(); pager.setUserInputEnabled(false); applyTagStrip();
        dropFocus();
        searchRow.setVisibility(View.GONE); selTop.setVisibility(View.VISIBLE);
        adapter.setSelMode(true);
        adapter.toggle(i);
    }
    private void updateSel() {
        if (!selecting) return;
        selTitle.setText(adapter.sel.size() + " selected");
        long total = 0;
        for (FileItem i : adapter.sel) if (!i.dir) total += i.size;
        selSub.setText(total > 0 ? Utils.size(this, total) : "");
        selSub.setVisibility(total > 0 ? View.VISIBLE : View.GONE);
        ImageView sa = findViewById(R.id.sel_all);
        boolean all = adapter.count() > 0 && adapter.sel.size() >= adapter.count();
        sa.setImageResource(all ? R.drawable.ic_sel_all_on : R.drawable.ic_sel_all);
        sa.setImageTintList(android.content.res.ColorStateList.valueOf(MaterialColors.getColor(this, all ? androidx.appcompat.R.attr.colorPrimary : com.google.android.material.R.attr.colorOnSurface, 0xFF000000)));
        updateSelBar();
    }
    private void endSel() {
        selecting = false; syncBack(); pager.setUserInputEnabled(true); applyTagStrip();
        adapter.setSelMode(false); adapter.clearSel();
        selTop.setVisibility(View.GONE); searchRow.setVisibility(View.VISIBLE);
        updateSelBar();
    }
    private List<File> selFiles() {
        List<File> l = new ArrayList<>();
        for (FileItem i : adapter.sel) l.add(i.file);
        return l;
    }

    private void selButton(int icon, String label, final int id) {
        View v = getLayoutInflater().inflate(Utils.selItemRes(this), selRow, false);
        ((ImageView) v.findViewById(R.id.sa_icon)).setImageResource(icon);
        ((TextView) v.findViewById(R.id.sa_label)).setText(label);
        v.setOnClickListener(x -> { if (id == 0) showMoreMenu(v); else doAction(id, selFiles()); });
        selRow.addView(v);
    }

    private void updateSelBar() {
        if (!selecting || adapter.sel.isEmpty()) {
            if (navNormal != 0) { getWindow().setNavigationBarColor(navNormal); navNormal = 0; }
            if (Utils.isLand(this)) { Utils.sidePanel(selBar, findViewById(R.id.land_content), false); return; }   // horizontal: the card slides out to the right
            if (selBar.getVisibility() == View.VISIBLE) {
                selBar.animate().cancel();
                selBar.animate().translationY(90 * getResources().getDisplayMetrics().density).alpha(0f).setDuration(200).setInterpolator(Motion.LEAVE)
                        .withEndAction(() -> { if (!selecting) selBar.setVisibility(View.GONE); }).start();
            }
            return;
        }
        if (!selBuilt) {
            selBuilt = true;
            selButton(R.drawable.ic_share, "Share", R.id.action_share);
            selButton(R.drawable.ic_tag, "Tag", R.id.action_tag);
            selButton(R.drawable.ic_move_to, "Move", R.id.action_moveto);
            selButton(R.drawable.ic_delete, "Delete", R.id.action_delete);
            selButton(Utils.moreIcon(this), "More", 0);
        }
        if (Utils.isLand(this)) { Utils.sidePanel(selBar, findViewById(R.id.land_content), true); return; }   // horizontal: right-side card, right -> left
        if (navNormal == 0) { navNormal = getWindow().getNavigationBarColor(); getWindow().setNavigationBarColor(Utils.raisedColor(this)); }
        if (selBar.getVisibility() != View.VISIBLE) {
            selBar.setVisibility(View.VISIBLE); selBar.setTranslationY(90 * getResources().getDisplayMetrics().density); selBar.setAlpha(0f);
            selBar.animate().translationY(0f).alpha(1f).setDuration(320).setInterpolator(Motion.SOFT).start();
        } else if (selBar.getAlpha() < 1f || selBar.getTranslationY() != 0f) {
            selBar.animate().cancel(); selBar.setTranslationY(0f); selBar.setAlpha(1f);
        }
    }

    private void showMoreMenu(View anchor) {
        // the same 3-dots options as every other file / folder selection
        SelMore.show(this, anchor, selFiles(), new SelMore.Host() {
            @Override public void copyTo(List<File> fs) { doAction(R.id.action_copyto, fs); }
            @Override public void showInFolder(File f) { doAction(ACT_SHOW, new ArrayList<>(java.util.Collections.singletonList(f))); }
            @Override public boolean canShowInFolder() { return true; }
            @Override public void endSel() { if (selecting) SearchActivity.this.endSel(); }
            @Override public void refresh() { schedule(0); }
        });
    }

    // ---------------- actions ----------------
    private void doAction(int id, List<File> fs) {
        if (fs.isEmpty()) return;   // selection mode stays on with nothing ticked
        if (id == R.id.action_share) {
            Utils.sendFiles(this, fs, null);   // a folder shares the files inside it
        }
        else if (id == R.id.action_qc) {
            if (Utils.qcInstalled(this)) Utils.sendFiles(this, fs, Utils.QC_PKG);   // QuickChat takes folders as folders
            else toast("QuickChat is not installed");
        }
        else if (id == R.id.action_delete) confirmBin(fs);
        else if (id == R.id.action_tag) tagSheet(fs);
        else if (id == R.id.action_moveto || id == R.id.action_copyto) {
            final boolean cut = id == R.id.action_moveto;
            pending = fs; pendingCut = cut;
            pickLauncher.launch(new Intent(this, BrowserActivity.class)
                    .putExtra(BrowserActivity.X_MODE, "path")
                    .putExtra(BrowserActivity.X_PATH, Environment.getExternalStorageDirectory().getPath())
                    .putExtra(BrowserActivity.X_TITLE, cut ? "Move to\u2026" : "Copy to\u2026")
                    .putExtra("pick", true).putExtra("pick_cut", cut));
            endSel();
        }
        else if (id == R.id.action_rename) rename(fs.get(0));
        else if (id == R.id.action_details) { if (fs.size() == 1) InfoPanel.show(this, fs.get(0)); else InfoPanel.show(this, fs); }
        else if (id == R.id.action_zip) { zip(fs); endSel(); }
        else if (id == R.id.action_unzip) { unzipAll(fs); endSel(); }
        else if (id == ACT_SHOW) {
            File p = fs.get(0).getParentFile();
            if (p != null) startActivity(new Intent(this, BrowserActivity.class)
                    .putExtra(BrowserActivity.X_MODE, "path").putExtra(BrowserActivity.X_PATH, p.getPath())
                    .putExtra(BrowserActivity.X_TITLE, p.getName()));
        }
    }
    private boolean pendingCut;

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    interface Job { void run() throws Exception; }
    private void bg(Job r) { bg(r, null); }
    private void bg(Job r, List<File> gone) {
        safe(opEx, () -> {
            try { r.run(); } catch (Exception e) { h.post(() -> toast("Operation failed")); }
            Utils.touch(); FileIndex.ensure(this, true);
            h.post(() -> { if (selecting) endSel(); schedule(0); });
            if (gone != null) h.postDelayed(() -> Utils.goneRemove(gone), 1500);
        });
    }
    private void scan(List<String> paths) {
        if (!paths.isEmpty()) MediaScannerConnection.scanFile(this, paths.toArray(new String[0]), null, null);
    }

    private void transfer(List<File> src, File target, boolean cut) {
        bg(() -> {
            List<String> paths = new ArrayList<>();
            Map<String, Integer> st = Utils.tags(this);
            for (File f : src) {
                if (cut && target.equals(f.getParentFile())) continue;
                File n = SafeCrypt.transfer(this, f, target, false);
                if (n == null) continue;
                if (cut) {
                    Utils.collect(f, paths);
                    Utils.retag(st, f.getAbsolutePath(), n.getAbsolutePath());
                    Utils.deleteRec(f);
                }
                Utils.collect(n, paths);
            }
            if (cut) Utils.setTags(this, st);
            scan(paths);
        });
    }

    private void confirmBin(final List<File> fs0) {
        final List<File> fs = new ArrayList<>(fs0);
        final String what = Snack.count(fs);
        Sheets.confirm(this, "Move " + fs.size() + " item(s) to Bin?", "You can restore them from the Bin within " + Utils.BIN_DAYS + " days.", "Move to Bin", true,
                () -> { FileAdapter.hideNow(fs); if (selecting) endSel(); }, () -> {
                    final Runnable[] prog = {null};
                    final Runnable showProg = () -> prog[0] = Snack.progress(this, "Moving " + what + " to Bin…");
                    h.postDelayed(showProg, 300);
                    bg(() -> {
                    List<String> paths = new ArrayList<>();
                    Map<String, Integer> st = Utils.tags(this);
                    final java.util.LinkedHashSet<String> moved = new java.util.LinkedHashSet<>();
                    int failed = 0;
                    for (File f : fs) {
                        try { Utils.collect(f, paths); Utils.moveToBin(this, f); Utils.untag(st, f.getAbsolutePath()); moved.add(f.getAbsolutePath()); }
                        catch (Throwable t) { Utils.log(t); failed++; }   // one bad item does not stop the others
                    }
                    Utils.setTags(this, st); scan(paths);
                    final int fl = failed, okN = moved.size();
                    h.post(() -> {
                        h.removeCallbacks(showProg); if (prog[0] != null) prog[0].run();
                        if (okN > 0) Snack.show(this, (okN == fs.size() ? what : okN + (okN == 1 ? " item" : " items")) + " moved to Bin", "Undo", () -> opEx.execute(() -> {
                            try { Utils.undoBin(this, moved); } catch (Throwable t) { Utils.log(t); }
                            Utils.touch(); FileIndex.ensure(this, true);
                            h.post(() -> schedule(0));
                        }));
                        if (fl > 0) toast(fl + (fl == 1 ? " item" : " items") + " couldn't be moved to Bin");
                    });
                }, fs);
                });
    }

    private void confirmDelete(final List<File> fs) {
        Sheets.confirm(this, "Delete " + fs.size() + " item(s) forever?", "This can't be undone.", "Delete", true, () -> FileAdapter.hideNow(fs), () -> bg(() -> {
                    List<String> paths = new ArrayList<>();
                    Map<String, Integer> st = Utils.tags(this);
                    int failed = 0;
                    for (File f : fs) {
                        try {
                            Utils.collect(f, paths); Utils.deleteRec(f);
                            if (f.exists()) failed++; else Utils.untag(st, f.getAbsolutePath());
                        } catch (Throwable t) { Utils.log(t); failed++; }
                    }
                    Utils.setTags(this, st); scan(paths);
                    if (failed > 0) { final int fl = failed; h.post(() -> toast(fl + (fl == 1 ? " item" : " items") + " couldn't be deleted")); }
                }, fs));
    }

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
            applyTag(fs, c0 == curF ? -1 : c0);
        });
    }

    private void applyTag(List<File> fs, int c) {
        Map<String, Integer> m = Utils.tags(this);
        for (File f : fs) { if (c < 0) m.remove(f.getAbsolutePath()); else m.put(f.getAbsolutePath(), c); }
        Utils.setTags(this, m); Utils.touch();
        toast(c < 0 ? "Tag removed" : Utils.TAG_NAMES[c] + " tag added");
        if (selecting) endSel();
        adapter.refreshTags();
    }

    /** Extract: only ever for ONE archive (zip, 7z, rar, tar.gz, tar.zst); always asks "Extract to" first, then the password if it has one */
    private void unzipAll(final List<File> fs) {
        if (fs.size() != 1) return;
        final File zf = fs.get(0);
        ZipPrompt.chooseDest(this, zf, dest -> {
            toast("Extracting\u2026");
            bg(() -> {
                File d = null;
                try { d = ArchiveKit.extract(zf, dest, ArchiveKit.asker(this)); } catch (Exception ex) { Utils.log(ex); }
                if (d != null) { List<String> p = new ArrayList<>(); Utils.collect(d, p); scan(p); }
                final File fl = d;
                h.post(() -> { if (fl == null) toast(ArchiveKit.failText()); else ZipPrompt.extracted(this, fl); });
            });
        });
    }

    /** Compress: asks which type to make (zip, 7z, tar.gz, tar.zst) and, for zip / 7z, an optional password */
    private void zip(final List<File> fs) {
        ArchiveKit.chooseFormat(this, (fmt, opts) -> {
            final File dir = fs.get(0).getParentFile();
            String base = fs.size() == 1 ? fs.get(0).getName() : "Archive";
            if (fs.size() == 1 && fs.get(0).isFile()) { int dot = base.lastIndexOf('.'); if (dot > 0) base = base.substring(0, dot); }
            final File out = ArchiveKit.outFile(dir, base, fmt);
            toast("Compressing\u2026");
            bg(() -> {
                ArchiveKit.compress(fs, out, fmt, opts);
                List<String> p = new ArrayList<>(); p.add(out.getAbsolutePath()); scan(p);
                h.post(() -> toast(opts != null ? "Created " + out.getName() + " (protected)" : "Created " + out.getName()));
            });
        });
    }

    private static String nameError(File dir, String n, File self) {
        if (n.contains("/") || n.contains("\u0000")) return "Name can't contain /";
        if (n.equals(".") || n.equals("..")) return "Invalid name";
        if (n.length() > 255) return "Name is too long";
        File t = new File(dir, n);
        if (t.exists() && !t.equals(self) && !(self != null && n.equalsIgnoreCase(self.getName()))) return "\"" + n + "\" already exists here";
        return null;
    }

    private void rename(final File f) {
        View v = getLayoutInflater().inflate(R.layout.dialog_input, null);
        final TextInputLayout til = v.findViewById(R.id.til);
        final TextInputEditText et = v.findViewById(R.id.et);
        final String init = f.getName();
        til.setHint("Name");
        et.setText(init);
        int dot = init.lastIndexOf('.');
        et.setSelection(0, f.isFile() && dot > 0 ? dot : init.length());
        final androidx.appcompat.app.AlertDialog d = new MaterialAlertDialogBuilder(this)
                .setTitle(f.isDirectory() ? "Rename folder" : "Rename file").setView(v)
                .setPositiveButton("Rename", null).setNegativeButton("Cancel", null).create();
        d.setOnShowListener(x -> {
            final Button ok = d.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE);
            final Runnable validate = () -> {
                String s = et.getText() == null ? "" : et.getText().toString().trim();
                String err = s.isEmpty() ? null : nameError(f.getParentFile(), s, f);
                til.setError(err);
                ok.setEnabled(!s.isEmpty() && err == null && !s.equals(init));
            };
            et.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence a, int b, int c, int e) { }
                @Override public void onTextChanged(CharSequence a, int b, int c, int e) { }
                @Override public void afterTextChanged(Editable e) { validate.run(); }
            });
            ok.setOnClickListener(y -> {
                if (!ok.isEnabled()) return;
                final String n = et.getText().toString().trim();
                d.dismiss();
                endSel();   // renamed: leave selection mode
                bg(() -> {
                    File t = new File(f.getParentFile(), n);
                    if ((t.exists() && !n.equalsIgnoreCase(f.getName())) || !f.renameTo(t)) { h.post(() -> toast("Rename failed")); return; }
                    Map<String, Integer> st = Utils.tags(this);
                    Utils.retag(st, f.getAbsolutePath(), t.getAbsolutePath()); Utils.setTags(this, st);
                    List<String> p = new ArrayList<>(); Utils.collect(f, p); Utils.collect(t, p); scan(p);
                    h.post(() -> toast("Renamed"));
                });
            });
            validate.run();
            Utils.showKeyboard(d, et);
        });
        d.show();
    }

    /** back from the recent apps: the keyboard comes back if the search field is the one being typed in */
    @Override public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (has && query != null && query.hasFocus() && !cardOpen && !selecting) {
            query.postDelayed(() -> {
                InputMethodManager m = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (m != null && query.hasFocus()) m.showSoftInput(query, 0);
            }, 180);
        }
    }

    @Override protected void onResume() { super.onResume(); if (grid && appliedCols != 0 && appliedCols != Utils.gridCols(this)) applyLayout(); if (query != null) { if (cardOpen || selecting) dropFocus(); schedule(PageAnim.settleMs(this)); } } // recents may have changed (looked at again once the page animation is over)

    // ---------------- tags: a tag whose name matches the search comes up as a tag card (same look as the Tags tab) ----------------
    private static final class TagHit {
        int idx, total; List<FileItem> top = new ArrayList<>();
    }

    private List<TagHit> tagMatches(String[] ws) {
        try { return tagMatchesNow(ws); } catch (RuntimeException e) { Utils.log(e); return new ArrayList<>(); }   // tags changed while searching: no tag cards this time, the files are still found
    }
    private List<TagHit> tagMatchesNow(String[] ws) {
        List<TagHit> out = new ArrayList<>();
        if (ws.length == 0) return out;
        Map<String, Integer> tm = Utils.tags(this);
        String[] names = Utils.TAG_NAMES;
        for (int t = 0; t < names.length; t++) {
            String ln = names[t].toLowerCase(Locale.ROOT);
            boolean all = true;
            for (String w : ws) if (!ln.contains(w)) { all = false; break; }
            if (!all) continue;
            List<FileItem> l = new ArrayList<>();
            for (Map.Entry<String, Integer> e : tm.entrySet()) {
                if (e.getValue() != t) continue;
                if (rootPrefix != null && !e.getKey().startsWith(rootPrefix)) continue;
                File f = new File(e.getKey());
                if (!f.exists()) continue;
                FileItem it = FileItem.file(f, f.isDirectory() ? 0 : f.length(), f.lastModified());
                it.dir = f.isDirectory();
                l.add(it);
            }
            if (l.isEmpty() && !Utils.isCustomTag(t)) continue;
            Collections.sort(l, (a, b) -> Long.compare(b.date, a.date));
            TagHit th = new TagHit(); th.idx = t; th.total = l.size();
            for (int i = 0; i < l.size() && i < 4; i++) th.top.add(l.get(i));
            out.add(th);
        }
        return out;
    }

    private void showTags() {
        StringBuilder sg = new StringBuilder();
        for (TagHit t : tagHits) {
            sg.append(t.idx).append(Utils.TAG_NAMES[t.idx]).append(Utils.TAG_COLORS[t.idx]).append('#').append(t.total);
            for (FileItem i : t.top) sg.append(i.file.getPath()).append(i.date);
            sg.append('|');
        }
        if (!sg.toString().equals(tagSig)) {
            tagSig = sg.toString();
            tagRow.removeAllViews();
            int sw = getResources().getDisplayMetrics().widthPixels;
            float d = getResources().getDisplayMetrics().density;
            int w = tagHits.size() == 1 ? sw - (int) (24 * d) : (int) (sw * .84f);
            for (TagHit t : tagHits) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, -2);
                lp.setMarginEnd((int) (8 * d));
                tagRow.addView(tagCard(t), lp);
            }
            tagStrip.scrollTo(0, 0);
        }
        applyTagStrip();
    }

    private void applyTagStrip() {
        if (tagStrip == null) return;
        boolean show = !tagHits.isEmpty() && curPage == 0 && !selecting;
        boolean vis = tagStrip.getVisibility() == View.VISIBLE;
        if (show && !vis) {
            tagStrip.animate().cancel();
            tagStrip.setAlpha(0f); tagStrip.setVisibility(View.VISIBLE);
            tagStrip.animate().alpha(1f).setDuration(280).setInterpolator(Motion.SOFT).start();
        } else if (!show && vis) {
            tagStrip.animate().cancel();
            tagStrip.animate().alpha(0f).setDuration(160).setInterpolator(Motion.LEAVE).withEndAction(() -> { if (tagHits.isEmpty() || curPage != 0 || selecting) tagStrip.setVisibility(View.GONE); }).start();
        } else if (show) { tagStrip.animate().cancel(); tagStrip.setAlpha(1f); }
    }

    private void openTag(int t) {
        startActivity(new Intent(this, BrowserActivity.class)
                .putExtra(BrowserActivity.X_MODE, "cat").putExtra(BrowserActivity.X_CAT, "tagged")
                .putExtra(BrowserActivity.X_TITLE, Utils.TAG_NAMES[t]).putExtra(BrowserActivity.X_TAG, t));
    }

    private static final class Square extends FrameLayout {
        Square(android.content.Context c) { super(c); }
        @Override protected void onMeasure(int w, int h) { super.onMeasure(w, w); }
    }

    private TextView tvText(String s, float sp, boolean bold, int color) {
        TextView v = new TextView(this);
        v.setText(s); v.setTextSize(sp); v.setTextColor(color); v.setMaxLines(1); v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        if (bold) v.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(this, R.font.rubik_bold));
        return v;
    }

    private View tagCard(final TagHit t) {
        final float d = getResources().getDisplayMetrics().density;
        int onS = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, 0xFF000000);
        int onV = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF666666);
        MaterialCardView card = new MaterialCardView(this);
        card.setRadius(24 * d); card.setCardElevation(0);
        card.setStrokeWidth(0);
        card.setRippleColor(android.content.res.ColorStateList.valueOf(android.graphics.Color.TRANSPARENT));
        card.setCardBackgroundColor(Utils.raisedColor(this));
        card.setOnClickListener(v -> openTag(t.idx));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int) (10 * d), (int) (6 * d), (int) (10 * d), (int) (12 * d));
        card.addView(box, new ViewGroup.LayoutParams(-1, -2));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL); head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        head.setPadding((int) (8 * d), (int) (8 * d), (int) (4 * d), (int) (8 * d));
        View dot = new View(this);
        android.graphics.drawable.GradientDrawable dbg = new android.graphics.drawable.GradientDrawable();
        dbg.setShape(android.graphics.drawable.GradientDrawable.OVAL); dbg.setColor(Utils.TAG_COLORS[t.idx]);
        dot.setBackground(dbg);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams((int) (10 * d), (int) (10 * d));
        dlp.setMarginEnd((int) (8 * d));
        head.addView(dot, dlp);
        head.addView(tvText(Utils.TAG_NAMES[t.idx], 15, true, onS), new LinearLayout.LayoutParams(0, -2, 1f));
        if (t.total > 4) {
            LinearLayout pill = new LinearLayout(this);
            pill.setOrientation(LinearLayout.HORIZONTAL); pill.setGravity(android.view.Gravity.CENTER_VERTICAL);
            android.graphics.drawable.GradientDrawable pbg = new android.graphics.drawable.GradientDrawable();
            pbg.setColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorSecondaryContainer, 0xFFD0E8E0)); pbg.setCornerRadius(40 * d);
            pill.setBackground(pbg);
            pill.setPadding((int) (12 * d), (int) (5 * d), (int) (6 * d), (int) (5 * d));
            int onC = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSecondaryContainer, 0xFF000000);
            pill.addView(tvText("+" + (t.total - 4) + " more", 12.5f, true, onC));
            ImageView ar = new ImageView(this);
            ar.setImageResource(R.drawable.ic_chevron_right); ar.setImageTintList(android.content.res.ColorStateList.valueOf(onC));
            pill.addView(ar, new LinearLayout.LayoutParams((int) (18 * d), (int) (18 * d)));
            pill.setOnClickListener(x -> openTag(t.idx));
            head.addView(pill, new LinearLayout.LayoutParams(-2, -2));
        } else {
            TextView c = tvText(t.total + (t.total == 1 ? " item" : " items"), 13, false, onV);
            c.setPadding((int) (8 * d), (int) (6 * d), (int) (6 * d), (int) (6 * d));
            head.addView(c, new LinearLayout.LayoutParams(-2, -2));
        }
        head.setOnClickListener(x -> openTag(t.idx));
        box.addView(head);

        if (!t.top.isEmpty()) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL); row.setWeightSum(4);
            for (int k = 0; k < 4; k++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
                lp.setMargins((int) (4 * d), 0, (int) (4 * d), 0);
                if (k < t.top.size()) row.addView(tagCell(t.top.get(k), onS, onV), lp);
                else row.addView(new View(this), lp);
            }
            box.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        return card;
    }

    private View tagCell(final FileItem it, int onS, int onV) {
        final float d = getResources().getDisplayMetrics().density;
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        Square sq = new Square(this);
        final SafeImageView iv = new SafeImageView(this);
        boolean thumb = !it.dir && (Utils.isImage(it.name) || Utils.isVideo(it.name)) && !SvgLoader.is(it.name);
        iv.setShapeAppearanceModel(ShapeAppearanceModel.builder().setAllCornerSizes((thumb ? 16 : 0) * d).build());
        if (thumb) {
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            ThumbLoader.into(iv, it.file, Utils.isVideo(it.name), FileAdapter.GRID_PX, it.date, () -> {
                int ip = (int) (20 * d); iv.setShapeAppearanceModel(ShapeAppearanceModel.builder().setAllCornerSizes(0f).build());
                iv.setPadding(ip, ip, ip, ip); iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setImageResource(FileAdapter.typeStyle(it)[0]);
            });
        } else {
            int ip = (int) ((it.dir ? 6 : 20) * d);
            iv.setPadding(ip, ip, ip, ip); iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            if (ApkIcon.is(it)) { iv.setImageDrawable(null); ApkIcon.into(iv, it, null, () -> iv.setImageResource(FileAdapter.typeStyle(it)[0])); }
            else iv.setImageResource(FileAdapter.typeStyle(it)[0]);
        }
        sq.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        col.addView(sq, new LinearLayout.LayoutParams(-1, -2));
        TextView nm = tvText(it.name, 11.5f, false, onS);
        nm.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        nm.setPadding(0, (int) (4 * d), 0, 0);
        col.addView(nm, new LinearLayout.LayoutParams(-1, -2));
        col.setOnClickListener(x -> {
            openResult(it);
        });
        return col;
    }

    private long lastOpenAt;   // when a result was last opened (uptime ms)
    /** a tap on a result: a folder opens in the browser, a file in its viewer. A second tap within 700 ms is ignored: when the phone was busy a moment,
     *  the taps that piled up all fired together and opened the same screen several times. An error is logged and shown, never silent. */
    private void openResult(FileItem i) {
        if (i == null || i.file == null || isFinishing() || isDestroyed()) return;
        long now = android.os.SystemClock.uptimeMillis();
        if (now - lastOpenAt < 700) return;
        lastOpenAt = now;
        try {
            if (i.dir) startActivity(new Intent(this, BrowserActivity.class)
                    .putExtra(BrowserActivity.X_MODE, "path").putExtra(BrowserActivity.X_PATH, i.file.getPath())
                    .putExtra(BrowserActivity.X_TITLE, i.name));
            else Utils.open(this, i.file);
        } catch (Throwable t) {
            Utils.log(t);
            lastOpenAt = 0;
            try { android.widget.Toast.makeText(this, "Can't open file", android.widget.Toast.LENGTH_SHORT).show(); } catch (Throwable ignored) { }
        }
    }

    // ---------------- search ----------------
    private void schedule(long delay) { h.removeCallbacks(go); h.postDelayed(go, delay); }
    private void onIndexReady() { if (!isFinishing()) schedule(0); }

    /** tab of a file: 0 Photos, 1 Videos, 2 Audio, 3 Documents, 4 APKs, 5 Archives, 6 Other */
    static int tabOf(String name, boolean dir) {
        int c = Utils.catOf(name, dir);
        if (c < 4) return c;
        if (dir) return 6;
        switch (Utils.ext(name)) {
            case "apk": case "apks": case "xapk": case "apkm": return 4;
            case "zip": case "rar": case "7z": case "tar": case "gz": case "bz2": case "xz": case "tgz": return 5;
            default: return 6;
        }
    }

    static int sourceOf(String path) {
        String l = path.toLowerCase(Locale.ROOT);
        for (int i = 0; i < SRC_KEYS.length; i++) for (String k : SRC_KEYS[i]) if (l.contains(k)) return i;
        return -1;
    }
    static String fmtOf(FileIndex.Entry e) {
        if (e.dir) return null;
        String x = Utils.ext(e.name);
        if (x.isEmpty() || x.length() > 6) return null;
        x = x.toUpperCase(Locale.ROOT);
        return x.equals("JPEG") ? "JPG" : x;
    }

    private static long timeFrom(int idx, long today, long now) {
        switch (idx) {
            case 0: return today;
            case 1: return now - 3 * Utils.DAY;
            case 2: return now - 7 * Utils.DAY;
            case 3: return now - 30 * Utils.DAY;
            default: return 0;
        }
    }
    private static long startOfToday() {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    // ---- showing the results: items are built only for the page on screen and its neighbours ----
    private void loadNear() {
        if (!haveResults) return;
        int dp0 = tabInv[curPage];   // the neighbours as the tabs are shown
        int[] near = {curPage, dp0 > 0 ? tabOrd[dp0 - 1] : -1, dp0 < NT - 1 ? tabOrd[dp0 + 1] : -1};
        for (int p : near) {
            if (p < 0) continue;
            // a page marked loaded but still blank while it has results (interrupted load): load it again
            if (loaded[p] && adapters[p].items.isEmpty() && !entryLists.get(p).isEmpty() && !(lastDef && p == 0) && !loading[p]) loaded[p] = false;
        }
        for (int p : near) loadPage(p);
    }

    private int warmPage = -1;
    /** a far capsule was tapped: the list of that page is built (and its first pictures made ready) during the capsule's glide, so the page is full when it shows */
    private void prepareJump(int p) {
        if (!haveResults || p < 0 || p >= NT) return;
        if (!(loaded[p] && !loading[p])) { warmPage = p; loadPage(p); }
        // the pages beside the target are built now too (their rows are set only after the slide has landed): a quick second tap finds them ready
        int d = tabInv[p];
        if (d > 0) loadPage(tabOrd[d - 1]);
        if (d < NT - 1) loadPage(tabOrd[d + 1]);
    }

    private void loadPage(final int p) {
        if (p < 0 || p >= NT || loaded[p]) return;
        loaded[p] = true; loading[p] = true;
        final int g = gen;
        if (lastDef && p == 0) { setPageItems(0, recentItems); return; }
        final List<FileIndex.Entry> l = entryLists.get(p);
        // The index is kept up to date live, so its rows are trusted: no disk check per file (thousands of stat calls were the slow page).
        // Only after a file operation (fsVersion moved) every row is checked once; while the index is still last time's saved copy, the first screens are.
        final long ver = Utils.fsVersion;
        final int check = ver != pageVer[p] ? 150 : FileIndex.isFresh() ? 0 : 120;   // (only the first screens are checked on disk: thousands of stat calls before the first row was the slow open)
        safe(matEx, () -> { try {
            final List<FileItem> res = new ArrayList<>(Math.min(l.size(), MAX_RESULTS));
            for (int i = 0; i < l.size() && res.size() < MAX_RESULTS; i++) {
                if ((i & 255) == 0 && g != gen) { h.post(() -> loading[p] = false); return; }
                FileIndex.Entry e = l.get(i);
                File f = new File(e.path);
                if (i < check && !f.exists()) continue;
                FileItem it = FileItem.file(f, e.dir ? 0 : e.size, e.time);
                it.dir = e.dir;
                it.agoSub = true;   // "size • ago" is made only for the rows that are drawn
                res.add(it);
            }
            h.post(() -> { if (g == gen) pageVer[p] = ver; applyLoaded(p, res, g); });
        } catch (Throwable t) { Utils.log(t); h.post(() -> { loading[p] = false; loaded[p] = false; }); } });   // a failed page is not left blank for ever: it is built again next time
    }

    /** a page beside the one on screen gets its list only when the swipe has settled (inflating ~30 rows in the middle of the slide = the stutter) */
    private void applyLoaded(final int p, final List<FileItem> res, final int g) {
        if (g != gen || isFinishing()) { loading[p] = false; return; }
        if (p != curPage && p != warmPage) {   // (a far-jump target is filled during the capsule glide: its page is not created yet)
            long rest = settledAt + 100 - android.os.SystemClock.uptimeMillis();   // the swipe has just landed: the rows of the next page come a moment later, not in the last frame of the slide
            if (swiping || rest > 0) { h.postDelayed(() -> applyLoaded(p, res, g), swiping ? 60 : rest); return; }
        }
        loading[p] = false;
        setPageItems(p, res);
    }

    private void setPageItems(int p, List<FileItem> res) {
        try { setPageItemsNow(p, res); } catch (RuntimeException e) { Utils.log(e); }
    }
    private void setPageItemsNow(int p, List<FileItem> res) {
        FileAdapter ad = adapters[p];
        boolean wasEmpty = ad.items.isEmpty();
        boolean typed = p == curPage && riseNext && !wasEmpty && !FileAdapter.sameList(ad.items, res);   // the text changed and the rows on screen change with it
        if (p == curPage) riseNext = false;
        if (typed) SlideInAnimator.mute(700);
        if (wasEmpty) ad.setItems(res);
        else if (p != curPage) { if (!FileAdapter.sameList(ad.items, res)) ad.setItems(res); }   // a page beside the one on screen: an identical list is left alone (its rows are not rebound)
        else ad.update(res);
        if ((typed || (wasEmpty && riseAllowed)) && p == curPage && !res.isEmpty() && views.get(p) != null && !swiping) {   // results rise in softly - but never during / after a swipe
            riseAllowed = false;
            Motion.riseRows(views.get(p));
        }
        if (topNext && p == curPage && views.get(p) != null) { topNext = false; views.get(p).stopScroll(); views.get(p).scrollToPosition(0); }
        ad.setHighlight(words);
        if (p == warmPage) warmPage = -1;
        if (p == curPage) { refreshHeader(); if (selecting) updateSel(); }
    }


    /** "142 items in total(Today,PNG)" / "Recently opened" + the empty text of the page on screen */
    private void refreshHeader() {
        if (!haveResults) return;
        boolean recent = lastDef && curPage == 0;
        FileAdapter ad = adapters[curPage];
        boolean empty = loaded[curPage] && !loading[curPage] && ad.items.isEmpty();   // (not while that page is still being filled)
        // the first capsule is always "Recent"; the line under it is always "N items in total"
        int n = recent ? recentItems.size() : counts[curPage];
        section.setText(n + (n == 1 ? " item" : " items") + " in total" + (lastLabels.isEmpty() ? "" : " (" + lastLabels.replace(",", ", ") + ")"));
        // the line shows at once, also while only last time's saved list is known (the number may adjust a moment later when the fresh index lands)
        section.setVisibility(recent && empty ? View.GONE : View.VISIBLE);
        if (empty) { hintText.setText(recent ? "New files will show up here" : "No results"); Motion.showSoft(hint, true); }
        else Motion.showSoft(hint, false);
    }

    private FileIndex.Entry[] cacheAll, cacheHits;   // only touched on the search thread
    /** folder search: "/storage/emulated/0/Download/" - only files under it count (null = the whole phone) */
    private String rootPrefix;
    private static final class Scope { final FileIndex.Entry[] src, out; Scope(FileIndex.Entry[] s, FileIndex.Entry[] o) { src = s; out = o; } }
    private volatile Scope scope;   // the index filtered to rootPrefix, rebuilt only when the index itself changed (one object: two threads never see a mixed pair)
    private FileIndex.Entry[] scoped(FileIndex.Entry[] all) {
        if (rootPrefix == null) return all;
        Scope sc = scope;
        if (sc != null && sc.src == all) return sc.out;
        ArrayList<FileIndex.Entry> l = new ArrayList<>();
        for (FileIndex.Entry e : all) if (e.path.startsWith(rootPrefix)) l.add(e);
        FileIndex.Entry[] o = l.toArray(new FileIndex.Entry[0]);
        scope = new Scope(all, o);
        return o;
    }
    /** a search never takes the app down: an error inside a background step is logged and that step is dropped (the next keystroke searches again) */
    private void safe(ExecutorService e, Runnable r) {
        try {
            e.execute(() -> { try { r.run(); } catch (Throwable t) { Utils.log(t); } });
        } catch (java.util.concurrent.RejectedExecutionException ignored) { }   // the screen is closing
    }
    private boolean topNext;   // a filter chip was tapped: the results that come next are shown from the top
    private boolean riseNext;   // the typed text changed: the rows that come now rise from below (no slide from the left)
    private String[] cacheWs;
    /** every old word sits inside one of the new words, so everything that matches the new words also matched the old ones */
    private static boolean covers(String[] prev, String[] cur) {
        for (String p : prev) {
            boolean ok = false;
            for (String n : cur) if (n.contains(p)) { ok = true; break; }
            if (!ok) return false;
        }
        return true;
    }

    private void run() {
        final int tok = ++token;
        final String raw = query.getText().toString().trim().toLowerCase(Locale.ROOT);
        // exact search: the whole text as typed has to be inside the name (". png" does NOT find ".png" files)
        final String[] ws = raw.isEmpty() ? new String[0] : new String[]{raw};
        final int tabNow = tab, ti = timeIdx, si = srcIdx, sortNow = sortIdx;
        final String fmt = format;
        final boolean def = false;   // page 0 is "All": every file, folder and picture (newest first)

        if (!FileIndex.isReady()) { // only the very first time: still indexing
            Motion.showSoft(progress, true);
            hintText.setText("Getting your files ready\u2026\nThis happens only once");
            Motion.showSoft(hint, adapters[curPage].items.isEmpty());
            return;
        }
        progress.setVisibility(View.GONE);

        // Plain view (nothing typed, no filter) with the Filter card closed: the sorted lists of every tab are ready-made (see defFor), so there is
        // no pass over the whole phone and no sort. Opening Search, or coming back to it, costs nothing.
        if (ws.length == 0 && ti < 0 && si < 0 && fmt == null && rootPrefix == null) {
            safe(ex, () -> {
                final Def d = defFor(FileIndex.get(), sortNow);
                final List<TagHit> none = tagMatches(ws);
                if (tok != token) return;
                h.post(() -> { if (tok == token && !isFinishing()) deliver(d.lists, d.cnt, null, null, null, ws, ti, si, fmt, none); });
            });
            return;
        }

        final long today = startOfToday(), now = System.currentTimeMillis();
        final long[] bucket = new long[4];
        for (int i = 0; i < 4; i++) bucket[i] = timeFrom(i, today, now);
        final long fFrom = ti >= 0 ? bucket[ti] : 0;

        safe(ex, () -> {
            final FileIndex.Entry[] all = scoped(FileIndex.get());
            final ArrayList<FileIndex.Entry> hits = new ArrayList<>();
            final boolean[] hasTime = new boolean[4];
            final boolean[] hasSrc = new boolean[SRC_NAMES.length];
            final HashMap<String, Integer> fmtCount = new HashMap<>();
            // typing one more letter only narrows the last answer: the next search starts from the files that matched before
            final FileIndex.Entry[] base;
            if (ws.length == 0) base = all;
            else {
                FileIndex.Entry[] pool = all;
                if (cacheAll == all && cacheWs != null && covers(cacheWs, ws)) pool = cacheHits;
                ArrayList<FileIndex.Entry> wl = new ArrayList<>();
                wordLoop:
                for (int i = 0; i < pool.length; i++) {
                    if ((i & 8191) == 0 && tok != token) return;
                    FileIndex.Entry e = pool[i];
                    for (String w : ws) if (!e.lname.contains(w)) continue wordLoop;
                    wl.add(e);
                }
                base = wl.toArray(new FileIndex.Entry[0]);
                cacheAll = all; cacheWs = ws; cacheHits = base;
            }
            outer:
            for (int i = 0; i < base.length; i++) {
                if ((i & 8191) == 0 && tok != token) return;
                FileIndex.Entry e = base[i];
                int t = tabOf(e.name, e.dir);
                boolean inBase = tabNow < 0 || t == tabNow;   // the Filter card only offers what exists in the tab on screen
                int src = -2; String fm = null;
                if (inBase || si >= 0) src = sourceOf(e.path);
                if (inBase || fmt != null) fm = fmtOf(e);
                if (inBase) {
                    for (int k = 0; k < 4; k++) if (e.time >= bucket[k]) hasTime[k] = true;
                    if (src >= 0) hasSrc[src] = true;
                    if (fm != null) { Integer c = fmtCount.get(fm); fmtCount.put(fm, c == null ? 1 : c + 1); }
                }
                if (e.time < fFrom) continue;
                if (si >= 0 && src != si) continue;
                if (fmt != null && !fmt.equals(fm)) continue;
                hits.add(e);
            }
            if (tok != token) return;

            Collections.sort(hits, cmpFor(sortNow));
            {   // folders first, then the files (same order inside each group)
                List<FileIndex.Entry> fd = new ArrayList<>(), ff = new ArrayList<>();
                for (FileIndex.Entry e : hits) (e.dir ? fd : ff).add(e);
                if (!fd.isEmpty() && !ff.isEmpty() && !(ws.length == 0 && sortNow == 0)) { hits.clear(); hits.addAll(fd); hits.addAll(ff); }   // the plain "All" list is one newest-first mix
            }
            if (tok != token) return;
            final List<List<FileIndex.Entry>> lists = new ArrayList<>();
            for (int i = 0; i < NT; i++) lists.add(i == 0 ? hits : new ArrayList<FileIndex.Entry>());
            for (FileIndex.Entry e : hits) lists.get(tabOf(e.name, e.dir) + 1).add(e);
            final int[] cnt = new int[NT];
            for (int i = 0; i < NT; i++) cnt[i] = lists.get(i).size();

            final List<Integer> srcOpts = new ArrayList<>();
            for (int i = 0; i < hasSrc.length; i++) if (hasSrc[i]) srcOpts.add(i);
            List<Map.Entry<String, Integer>> fl = new ArrayList<>(fmtCount.entrySet());
            Collections.sort(fl, (a, b2) -> b2.getValue().intValue() != a.getValue().intValue() ? b2.getValue() - a.getValue() : a.getKey().compareTo(b2.getKey()));
            final List<String> fmtOpts = new ArrayList<>();
            for (int i = 0; i < fl.size() && i < 10; i++) fmtOpts.add(fl.get(i).getKey());

            final List<FileItem> recents = new ArrayList<>();
            final List<TagHit> th = tagMatches(ws);
            if (tok != token) return;

            h.post(() -> { if (tok == token && !isFinishing()) deliver(lists, cnt, hasTime, srcOpts, fmtOpts, ws, ti, si, fmt, th); });
        });
    }

    /** hands a finished answer to the pages (the plain fast path and the normal search both end here) */
    private void deliver(List<List<FileIndex.Entry>> lists, int[] cnt, boolean[] hasTime, List<Integer> srcOpts, List<String> fmtOpts,
                         String[] ws, int ti, int si, String fmt, List<TagHit> th) {
        try { deliverNow(lists, cnt, hasTime, srcOpts, fmtOpts, ws, ti, si, fmt, th); } catch (RuntimeException e) { Utils.log(e); }
    }
    private void deliverNow(List<List<FileIndex.Entry>> lists, int[] cnt, boolean[] hasTime, List<Integer> srcOpts, List<String> fmtOpts,
                         String[] ws, int ti, int si, String fmt, List<TagHit> th) {
        if (hasTime != null) {
            optTime = hasTime; optSrc = srcOpts; optFmt = fmtOpts; optsReady = true; optsFor = ws.length == 0 ? "" : ws[0];
            buildCard();
        } else if (!optsReady || !"".equals(optsFor)) {
            h.postDelayed(this::optsAsync, cardOpen ? 0 : 250);   // plain view: the Filter options are made quietly in the background, before anyone taps Filter
        }
        List<String> lab = new ArrayList<>();
        if (ti >= 0) lab.add(TIME_NAMES[ti]);
        if (si >= 0) lab.add(SRC_NAMES[si]);
        if (fmt != null) lab.add(fmt);
        lastLabels = android.text.TextUtils.join(",", lab);
        // the very same answer that is on screen (and no file operation since): nothing is rebuilt, nothing reloads
        final boolean unchanged = haveResults && lists == entryLists && java.util.Arrays.equals(words, ws) && Utils.fsVersion == pageVer[curPage];
        lastDef = false; words = ws; recentItems = new ArrayList<>();
        tagHits = th; showTags();
        counts = cnt;
        if (unchanged) { loadNear(); refreshHeader(); return; }
        entryLists = lists; haveResults = true;
        gen++;
        for (int i = 0; i < NT; i++) {
            loaded[i] = false;
            adapters[i].setHighlight(words);
            if (Math.abs(tabInv[i] - tabInv[curPage]) > 1 && !adapters[i].items.isEmpty()) adapters[i].setItems(new ArrayList<FileItem>());   // far pages: no stale rows
        }
        loadNear();
        refreshHeader();
    }

    // ---- ready-made answer for the plain view: every file sorted once per index state + sort, already split into the tabs ----
    private static Comparator<FileIndex.Entry> cmpFor(int sortNow) {
        switch (sortNow) {
            case 1: return (x, y) -> Long.compare(x.time, y.time);
            case 2: return (x, y) -> Long.compare(y.size, x.size);
            case 3: return (x, y) -> Long.compare(x.size, y.size);
            case 4: return (x, y) -> x.name.compareToIgnoreCase(y.name);
            case 5: return (x, y) -> y.name.compareToIgnoreCase(x.name);
            default: return (x, y) -> Long.compare(y.time, x.time);
        }
    }

    private static final class Def {
        final FileIndex.Entry[] src; final int sort; final List<List<FileIndex.Entry>> lists; final int[] cnt;
        Def(FileIndex.Entry[] s, int so, List<List<FileIndex.Entry>> l, int[] c) { src = s; sort = so; lists = l; cnt = c; }
    }
    private static volatile Def DEF;
    private static final Object DEF_LOCK = new Object();

    private static Def defFor(FileIndex.Entry[] all, int sortNow) {
        Def d = DEF;
        if (d != null && d.src == all && d.sort == sortNow) return d;
        synchronized (DEF_LOCK) {   // (the warm-up thread and a search never sort the same thing twice)
            d = DEF;
            if (d != null && d.src == all && d.sort == sortNow) return d;
            final ArrayList<FileIndex.Entry> hits = new ArrayList<>(java.util.Arrays.asList(all));
            Collections.sort(hits, cmpFor(sortNow));
            if (sortNow != 0) {   // folders first, then the files (the plain newest-first "All" list is one mix)
                List<FileIndex.Entry> fd = new ArrayList<>(), ff = new ArrayList<>();
                for (FileIndex.Entry e : hits) (e.dir ? fd : ff).add(e);
                if (!fd.isEmpty() && !ff.isEmpty()) { hits.clear(); hits.addAll(fd); hits.addAll(ff); }
            }
            final List<List<FileIndex.Entry>> lists = new ArrayList<>();
            for (int i = 0; i < NT; i++) lists.add(i == 0 ? hits : new ArrayList<FileIndex.Entry>());
            for (FileIndex.Entry e : hits) lists.get(tabOf(e.name, e.dir) + 1).add(e);
            final int[] cnt = new int[NT];
            for (int i = 0; i < NT; i++) cnt[i] = lists.get(i).size();
            d = new Def(all, sortNow, lists, cnt);
            DEF = d;
            return d;
        }
    }

    private static final Handler WARM_H = new Handler(Looper.getMainLooper());
    private static final Runnable WARM_RUN = () -> {
        Thread t = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND + android.os.Process.THREAD_PRIORITY_MORE_FAVORABLE);
            try { if (FileIndex.isReady()) defFor(FileIndex.get(), 0); } catch (Throwable e) { Utils.log(e); }
        }, "search-warm");
        t.setDaemon(true);
        t.start();
    };
    /** the index changed: a few seconds later (once it is quiet) the sorted lists are made in the background, so Search opens with them ready */
    static void warm() { WARM_H.removeCallbacks(WARM_RUN); WARM_H.postDelayed(WARM_RUN, 1500); }
    /** Search is about to open (the bar was tapped): the sorted lists are made right now, during the screen's own opening, if they are not ready yet */
    static void warmNow() {
        Def d = DEF;
        if (d != null && d.src == FileIndex.get() && d.sort == 0) return;   // already ready: nothing to do
        WARM_H.removeCallbacks(WARM_RUN); WARM_RUN.run();
    }

    /** sorting for the Recently opened list (keeps "most recently opened first" for the default sort) */
    private void sortItems(List<FileItem> l, int s, boolean keepRecent) {
        if (s == 0 && keepRecent) { Utils.foldersFirst(l); return; }
        Collections.sort(l, (a, b) -> {
            switch (s) {
                case 1: return Long.compare(a.date, b.date);
                case 2: return Long.compare(b.size, a.size);
                case 3: return Long.compare(a.size, b.size);
                case 4: return a.name.compareToIgnoreCase(b.name);
                case 5: return b.name.compareToIgnoreCase(a.name);
                default: return Long.compare(b.date, a.date);
            }
        });
        Utils.foldersFirst(l);
    }

    @Override protected void onDestroy() {
        super.onDestroy(); token++; gen++; FileIndex.removeListener(readyCb); h.removeCallbacksAndMessages(null);
        ex.shutdownNow(); matEx.shutdownNow(); opEx.shutdown();   // 3 worker threads per search screen were never stopped (opEx: let a running file operation finish)
    }
}
