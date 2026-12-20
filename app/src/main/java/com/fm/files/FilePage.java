package com.fm.files;

import android.content.Intent;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.widget.TooltipCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.color.MaterialColors;
import java.io.File;
import java.util.*;

/** shared shell of the Recent and Tags pages: heading, search bar, chip filters, list/grid, selection bar (long press), empty state */
abstract class FilePage extends FrameLayout {
    final MainActivity act;
    final RecyclerView rv;
    final FileAdapter ad;
    final TextView title, sub, emptyText;
    final ImageButton btnView, btnMore, btnNew;
    final ChipGroup chips;
    final FrameLayout slot;
    final View empty;
    final ImageView emptyIcon;
    final EditText search;
    final ImageView searchIcon;
    boolean grid, selecting, noGrid;
    String query = "";
    MaterialCardView selBar;
    private View bFolder;
    private final float dp;

    FilePage(MainActivity a, String t, int emptyRes, String hint) {
        super(a);
        act = a;
        dp = a.getResources().getDisplayMetrics().density;
        LayoutInflater.from(a).inflate(R.layout.page_list, this, true);
        title = findViewById(R.id.pg_title); sub = findViewById(R.id.pg_sub);
        btnView = findViewById(R.id.pg_view); btnMore = findViewById(R.id.pg_more); btnNew = findViewById(R.id.pg_new);
        chips = findViewById(R.id.pg_chips); slot = findViewById(R.id.pg_slot);
        rv = findViewById(R.id.pg_rv); empty = findViewById(R.id.pg_empty);
        pullView = findViewById(R.id.pg_refresh); pullView.setEnabled(false);   // a page switches it on with enablePull()
        emptyText = findViewById(R.id.pg_empty_text); emptyIcon = findViewById(R.id.pg_empty_icon);
        search = findViewById(R.id.pg_search); searchIcon = findViewById(R.id.pg_search_icon);
        emptyIcon.setImageResource(emptyRes);
        title.setText(t);
        ((MaterialCardView) findViewById(R.id.pg_search_card)).setCardBackgroundColor(Utils.searchBg(a));
        search.setHint(hint);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int x, int y, int z) { }
            @Override public void onTextChanged(CharSequence s, int x, int y, int z) { }
            @Override public void afterTextChanged(Editable e) {
                String qn = e.toString().trim().toLowerCase(Locale.ROOT);
                if (!qn.equals(query)) { searchRise = true; SlideInAnimator.mute(900); }   // search results always rise from below (never slide in from the left)
                query = qn;
                ad.setHighlight(query.isEmpty() ? null : new String[]{query});
                refresh();
            }
        });
        search.setOnEditorActionListener((v, id, ev) -> { kbToken++; Utils.dropFocus(act, search); return true; });
        searchIcon.setOnClickListener(v -> { search.requestFocus(); showKb(); });   // stays a search icon whatever is typed (the button in the heading closes the bar)

        grid = Utils.prefs(a).getBoolean("pg_grid_" + t, Profile.defaultGrid(a));
        final String key = "pg_grid_" + t;
        ad = new FileAdapter(new FileAdapter.L() {
            @Override public void click(FileItem i) { if (i.moreKey != null) onMore(i); else if (selecting) toggleSel(i); else openItem(i); }
            @Override public boolean longClick(FileItem i) {
                if (i.header != null) return true;
                if (!selecting) startSelect(i);
                else {   // 1st long press selected, the 2nd one lifts the files (drag mode)
                    if (!FilePage.this.ad.sel.contains(i)) toggleSel(i);
                    DragOut.start(act, FilePage.this.ad, rv, i, selFiles());
                }
                return true;
            }
            @Override public void headerClick(FileItem hd) {
                if (!selecting) return;
                List<FileItem> sec = FilePage.this.ad.sectionItems(hd);
                if (sec.isEmpty()) return;
                FilePage.this.ad.setSection(hd, !FilePage.this.ad.sel.containsAll(sec));
                updateSel();
            }
        });
        ad.showMore = false; ad.noSelect = true;   // no 3 dots: long press does everything
        ((FastScroller) findViewById(R.id.pg_fast)).attach(rv);
        DragSelect.attach(rv, (a2, i2) -> toggleSel(i2));
        rv.setHasFixedSize(true);
        rv.setItemViewCacheSize(20);
        rv.setItemAnimator(new SlideInAnimator());   // new files / folders slide in from the left
        setLayout();
        btnView.setOnClickListener(v -> Motion.switchLayout(rv,
                () -> btnView.setImageResource(grid ? R.drawable.ic_grid_view : R.drawable.ic_view_list),   // the button answers at once (grid is flipped below, while the list is invisible)
                () -> {
                    captureAnchor();
                    grid = !grid;
                    Utils.prefs(act).edit().putBoolean(key, grid).apply();
                    setLayout();
                    layoutToggled();
                    restoreAnchor();
                }, false));
        btnMore.setOnClickListener(v -> headerMenu());
        final View card = findViewById(R.id.pg_search_card), titleCol = findViewById(R.id.pg_titlecol), header = findViewById(R.id.pg_header);
        final ImageButton sb = findViewById(R.id.pg_search_btn);
        final int pad0 = header.getPaddingLeft();
        if (Utils.isLand(act)) {   // horizontal: a real search box is always there at the right of the heading (same look as Home and folders); typing filters this page
            LinearLayout.LayoutParams cl = (LinearLayout.LayoutParams) card.getLayoutParams();
            cl.width = (int) (240 * dp); cl.weight = 0; cl.setMarginEnd((int) (6 * dp));
            card.setLayoutParams(cl); card.setVisibility(VISIBLE); sb.setVisibility(GONE);
            search.setTextSize(14);
        }
        // portrait: the original width-expanding search (unchanged); horizontal: the bar rises from the bottom
        final Runnable portraitToggle = () -> {
            if (searchAnim != null && searchAnim.isRunning()) return;
            final boolean open = card.getVisibility() != VISIBLE;
            searchOpen = open;
            // the heading keeps its height while the title column is away, so nothing below it moves
            if (open) { headerMin0 = header.getMinimumHeight(); header.setMinimumHeight(Math.max(headerMin0, header.getHeight())); }
            sb.setImageResource(open ? R.drawable.ic_close : R.drawable.ic_search);
            final LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) card.getLayoutParams();
            final float d = dp;
            // controls that make room while searching (grid icon, new-tag button): they shrink away / grow back inside the same motion
            final List<View> gone = new ArrayList<>();
            if (btnView.getVisibility() == VISIBLE || (!open && gridAvailable())) gone.add(btnView);
            if (btnNew.getTag() != null) gone.add(btnNew);
            final int btnW = (int) (44 * d), start = btnW;
            final int padOpen = (int) (12 * d);
            if (open) {
                lp.width = 0; lp.weight = 1; card.setVisibility(VISIBLE); titleCol.setVisibility(GONE);
                header.setPadding(padOpen, header.getPaddingTop(), header.getPaddingRight(), header.getPaddingBottom());
                search.requestFocus();
                showKb();
            } else {
                search.setText(""); kbToken++; Utils.dropFocus(act, search);
                lp.width = card.getWidth(); lp.weight = 0;
                titleCol.setVisibility(VISIBLE); titleCol.setAlpha(0f);
                header.setPadding(pad0, header.getPaddingTop(), header.getPaddingRight(), header.getPaddingBottom());
                for (View g : gone) if (g.getVisibility() != VISIBLE) { g.setVisibility(VISIBLE); g.setAlpha(0f); ViewGroup.LayoutParams gl = g.getLayoutParams(); gl.width = 0; g.setLayoutParams(gl); }
            }
            final Runnable go = () -> {
                final int full = open ? card.getWidth() + gone.size() * btnW : lp.width + gone.size() * btnW;   // open: what is left once the controls are gone
                final int fullCard = open ? full : lp.width;
                lp.weight = 0; lp.width = open ? start : fullCard;
                titleCol.setVisibility(VISIBLE);
                if (open) titleCol.setAlpha(1f);
                card.setLayoutParams(lp);
                searchAnim = android.animation.ValueAnimator.ofFloat(open ? 0f : 1f, open ? 1f : 0f);
                searchAnim.setDuration(open ? 340 : 280); searchAnim.setInterpolator(Motion.SOFT);
                searchAnim.addUpdateListener(x -> {
                    float f = (Float) x.getAnimatedValue();
                    lp.width = Math.round(start + (fullCard - start) * f);
                    card.setAlpha(Math.min(1f, f * 4f));
                    titleCol.setAlpha(1f - Math.min(1f, f * 2.4f));
                    int p = Math.round(pad0 + (padOpen - pad0) * f);
                    header.setPadding(p, header.getPaddingTop(), header.getPaddingRight(), header.getPaddingBottom());
                    card.setLayoutParams(lp);
                    for (View g : gone) {
                        ViewGroup.LayoutParams gl = g.getLayoutParams();
                        gl.width = Math.round(btnW * (1f - f)); g.setAlpha(1f - f); g.setLayoutParams(gl);
                    }
                });
                searchAnim.addListener(new android.animation.AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(android.animation.Animator an) {
                        searchAnim = null;
                        lp.width = 0; lp.weight = 1; card.setAlpha(1f);
                        titleCol.setAlpha(1f);
                        for (View g : gone) { ViewGroup.LayoutParams gl = g.getLayoutParams(); gl.width = btnW; g.setLayoutParams(gl); g.setAlpha(1f); }
                        if (open) {
                            titleCol.setVisibility(GONE); card.setLayoutParams(lp);
                            search.requestFocus(); search.setCursorVisible(true); search.setSelection(search.length());   // the cursor blinks inside the bar
                            showKb();
                            for (View g : gone) g.setVisibility(GONE);
                        } else {
                            card.setVisibility(GONE); card.setLayoutParams(lp);
                            header.setMinimumHeight(headerMin0);
                            if (btnNew.getTag() != null) btnNew.setVisibility(VISIBLE);
                            syncViewBtn(false);
                        }
                    }
                });
                searchAnim.start();
            };
            if (open) {   // measure the open search bar first (its final width), then animate from the icon
                header.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                    @Override public boolean onPreDraw() { header.getViewTreeObserver().removeOnPreDrawListener(this); go.run(); return false; }
                });
                header.requestLayout();
            } else go.run();
        };
        sb.setOnClickListener(v -> {
            if (searchAnim != null && searchAnim.isRunning()) return;
            if (!Utils.isLand(act)) { portraitToggle.run(); return; }
            final boolean open = card.getVisibility() != VISIBLE;
            searchOpen = open;
            sb.setImageResource(open ? R.drawable.ic_close : R.drawable.ic_search);
            final LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) card.getLayoutParams();
            final float d = dp;
            final float rise = 18 * d;   // the search bar comes up from below (bottom -> top), like the Home search
            // controls that make room while searching (grid icon, new-tag button)
            final List<View> gone = new ArrayList<>();
            if (btnView.getVisibility() == VISIBLE || (!open && gridAvailable())) gone.add(btnView);
            if (btnNew.getTag() != null) gone.add(btnNew);
            final int padOpen = (int) (12 * d);
            if (open) {
                // the heading keeps its height while the title column is away, so nothing below it moves
                headerMin0 = header.getMinimumHeight(); header.setMinimumHeight(Math.max(headerMin0, header.getHeight()));
                // the old heading content is frozen as pictures that fade up and away (no relayout per frame: only translation / alpha move)
                final List<android.graphics.drawable.BitmapDrawable> snaps = new ArrayList<>();
                final List<View> was = new ArrayList<>(); was.add(titleCol);
                for (View g : gone) if (g.getVisibility() == VISIBLE) was.add(g);
                for (View w : was) {
                    if (w.getWidth() <= 0 || w.getHeight() <= 0) continue;
                    android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(w.getWidth(), w.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
                    w.draw(new android.graphics.Canvas(bm));
                    android.graphics.drawable.BitmapDrawable bd = new android.graphics.drawable.BitmapDrawable(act.getResources(), bm);
                    bd.setBounds(w.getLeft(), w.getTop(), w.getRight(), w.getBottom());
                    header.getOverlay().add(bd); snaps.add(bd);
                }
                // the final layout is set in one go
                lp.width = 0; lp.weight = 1; card.setVisibility(VISIBLE); titleCol.setVisibility(GONE);
                for (View g : gone) g.setVisibility(GONE);
                header.setPadding(padOpen, header.getPaddingTop(), header.getPaddingRight(), header.getPaddingBottom());
                card.setLayoutParams(lp);
                card.setAlpha(0f); card.setTranslationY(rise);
                search.requestFocus();
                showKb();
                final int[] from = new int[snaps.size() * 2];
                for (int i = 0; i < snaps.size(); i++) { android.graphics.Rect r = snaps.get(i).getBounds(); from[i * 2] = r.top; from[i * 2 + 1] = r.bottom; }
                searchAnim = android.animation.ValueAnimator.ofFloat(0f, 1f);
                searchAnim.setDuration(380); searchAnim.setInterpolator(Motion.SOFT);
                searchAnim.addUpdateListener(x -> {
                    float f = (Float) x.getAnimatedValue();
                    card.setTranslationY(rise * (1f - f));
                    card.setAlpha(Math.min(1f, f * 2.2f));
                    float o = Math.min(1f, f * 3.2f);
                    for (int i = 0; i < snaps.size(); i++) {
                        android.graphics.drawable.BitmapDrawable bd = snaps.get(i);
                        bd.setAlpha(Math.round(255 * (1f - o)));
                        android.graphics.Rect r = bd.getBounds();
                        int dy = Math.round(-10 * d * o);
                        bd.setBounds(r.left, from[i * 2] + dy, r.right, from[i * 2 + 1] + dy);
                    }
                });
                searchAnim.addListener(new android.animation.AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(android.animation.Animator an) {
                        searchAnim = null;
                        for (android.graphics.drawable.BitmapDrawable bd : snaps) header.getOverlay().remove(bd);
                        card.setTranslationY(0f); card.setAlpha(1f);
                        search.requestFocus(); search.setCursorVisible(true); search.setSelection(search.length());   // the cursor blinks inside the bar
                        showKb();
                    }
                });
                searchAnim.start();
            } else {
                search.setText(""); kbToken++; Utils.dropFocus(act, search);
                // 1) the bar sinks down and fades
                final android.animation.ValueAnimator out = android.animation.ValueAnimator.ofFloat(0f, 1f);
                out.setDuration(170); out.setInterpolator(Motion.LEAVE);
                out.addUpdateListener(x -> {
                    float f = (Float) x.getAnimatedValue();
                    card.setTranslationY(rise * f); card.setAlpha(1f - f);
                });
                out.addListener(new android.animation.AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(android.animation.Animator an) {
                        // 2) the heading is back in one layout pass and rises from below
                        card.setVisibility(GONE); card.setTranslationY(0f); card.setAlpha(1f);
                        lp.width = 0; lp.weight = 1; card.setLayoutParams(lp);
                        header.setPadding(pad0, header.getPaddingTop(), header.getPaddingRight(), header.getPaddingBottom());
                        final List<View> back = new ArrayList<>(); back.add(titleCol);
                        titleCol.setVisibility(VISIBLE);
                        for (View g : gone) { g.setVisibility(VISIBLE); back.add(g); }   // their own size (44 dp portrait / 36 dp horizontal) was never touched
                        for (View b : back) { b.setAlpha(0f); b.setTranslationY(rise); }
                        final android.animation.ValueAnimator in = android.animation.ValueAnimator.ofFloat(0f, 1f);
                        in.setDuration(320); in.setInterpolator(Motion.SOFT);
                        in.addUpdateListener(x -> {
                            float f = (Float) x.getAnimatedValue();
                            for (View b : back) { b.setAlpha(Math.min(1f, f * 2f)); b.setTranslationY(rise * (1f - f)); }
                        });
                        in.addListener(new android.animation.AnimatorListenerAdapter() {
                            @Override public void onAnimationEnd(android.animation.Animator an2) {
                                searchAnim = null;
                                for (View b : back) { b.setAlpha(1f); b.setTranslationY(0f); }
                                header.setMinimumHeight(headerMin0);
                                if (btnNew.getTag() != null) btnNew.setVisibility(VISIBLE);
                                syncViewBtn(false);
                            }
                        });
                        searchAnim = in;
                        in.start();
                    }
                });
                searchAnim = out;
                out.start();
            }
        });
        buildSelBar();
    }

    // list <-> grid: the heading that is on screen stays exactly where it is (the page is re-laid out around it)
    private String anchorHeader; private int anchorTop; private int anchorPos = -1, anchorOff;
    void captureAnchor() {
        anchorHeader = null; anchorPos = -1;
        RecyclerView.LayoutManager lm = rv.getLayoutManager();
        if (!(lm instanceof LinearLayoutManager)) return;
        int first = ((LinearLayoutManager) lm).findFirstVisibleItemPosition();
        if (first < 0 || first >= ad.items.size()) return;
        View fv = lm.findViewByPosition(first);
        FileItem fi = ad.items.get(first);
        if (fi.header != null && fi.moreKey == null) {   // a heading is at the top: it stays exactly where it is
            anchorHeader = fi.header;
            anchorTop = fv != null ? fv.getTop() - rv.getPaddingTop() : 0;
        } else {   // a file / folder is at the top: that same row stays at the top (before, the list went back to the start)
            anchorPos = first;
            anchorOff = fv != null ? fv.getTop() - rv.getPaddingTop() : 0;
        }
    }
    void restoreAnchor() {
        if (!(rv.getLayoutManager() instanceof LinearLayoutManager)) return;
        if (anchorHeader == null) {
            if (anchorPos >= 0 && anchorPos < ad.items.size()) ((LinearLayoutManager) rv.getLayoutManager()).scrollToPositionWithOffset(anchorPos, anchorOff);
            return;
        }
        for (int k = 0; k < ad.items.size(); k++) {
            FileItem it = ad.items.get(k);
            if (it.header != null && it.moreKey == null && it.header.equals(anchorHeader)) {
                ((LinearLayoutManager) rv.getLayoutManager()).scrollToPositionWithOffset(k, anchorTop - ad.headingTopMargin(k));
                return;
            }
        }
    }

    // ---------------- light / dark switch: the screen is built again, the ticked rows and the place in the list come back ----------------
    private ArrayList<String> restoreSel; private int restorePos = -1, restoreOff; private boolean restoreOn;
    void saveState(android.os.Bundle o, String p) {
        try {
            if (selecting) {
                ArrayList<String> ks = new ArrayList<>();
                for (FileItem i : ad.sel) if (i.header == null && i.file != null) ks.add(i.file.getAbsolutePath());
                o.putStringArrayList(p + "_sel", ks);
            }
            if (rv != null && rv.getLayoutManager() instanceof LinearLayoutManager) {
                LinearLayoutManager lm = (LinearLayoutManager) rv.getLayoutManager();
                int pos = lm.findFirstVisibleItemPosition();
                if (pos >= 0) {
                    View v = lm.findViewByPosition(pos);
                    o.putInt(p + "_pos", pos); o.putInt(p + "_off", v == null ? 0 : v.getTop() - rv.getPaddingTop());
                }
            }
        } catch (RuntimeException e) { Utils.log(e); }
    }
    void restoreState(android.os.Bundle b, String p) {
        if (b == null) return;
        restoreSel = b.getStringArrayList(p + "_sel");
        restorePos = b.getInt(p + "_pos", -1); restoreOff = b.getInt(p + "_off", 0);
        restoreOn = restorePos > 0 || (restoreSel != null && !restoreSel.isEmpty());
        if (restoreOn) ad.noRise = true;   // the same list again: no rise from below
    }
    /** called after every list shown: puts the ticks and the scroll place back once the rows are there */
    private void applyRestore() {
        if (!restoreOn || ad.count() == 0) return;
        restoreOn = false;
        ArrayList<String> ks = restoreSel; restoreSel = null;
        int pos = restorePos; restorePos = -1;
        ad.noRise = false;
        if (ks != null && !ks.isEmpty() && !selecting) {
            HashSet<String> want = new HashSet<>(ks);
            FileItem first = null; List<FileItem> more = new ArrayList<>();
            for (FileItem i : ad.items) {
                if (i.header != null || i.file == null || !want.contains(i.file.getAbsolutePath())) continue;
                if (first == null) first = i; else more.add(i);
            }
            if (first != null) {
                startSelect(first);
                for (FileItem i : more) ad.toggle(i);
                updateSel();
            }
        }
        if (pos > 0 && pos < ad.items.size() && rv.getLayoutManager() instanceof LinearLayoutManager)
            ((LinearLayoutManager) rv.getLayoutManager()).scrollToPositionWithOffset(pos, restoreOff);
    }

    private android.animation.ValueAnimator searchAnim;
    private boolean searchOpen; private int headerMin0; private int kbToken;

    /** keyboard: asked again a few times, because on some phones the first request comes before the field is ready */
    private void showKb() {
        final android.view.inputmethod.InputMethodManager m = (android.view.inputmethod.InputMethodManager) act.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
        if (m == null) return;
        final int tok = ++kbToken;
        for (long dl : new long[]{0, 120, 320, 650}) search.postDelayed(() -> {
            if (!searchOpen || selecting || tok != kbToken) return;   // closed / dropped meanwhile: never bring the keyboard back
            if (!search.hasFocus()) search.requestFocus();
            m.showSoftInput(search, 0);
        }, dl);
    }
    private boolean appliedGrid; private int appliedSpan = -1;

    // ---------------- pull down at the top of the list = refresh ----------------
    androidx.swiperefreshlayout.widget.SwipeRefreshLayout pullView;
    private boolean pullOn;
    private long pullAt;
    void enablePull() {
        pullOn = true;
        pullView.setEnabled(true);
        pullView.setColorSchemeColors(MaterialColors.getColor(act, androidx.appcompat.R.attr.colorPrimary, 0xFF3070D0));
        pullView.setProgressBackgroundColorSchemeColor(Utils.raisedColor(act));
        // Only when the list is at its very top - and never while a finger is still deciding between "pull" and "long press": the first rows sit at the top, a tiny
        // downward wobble of a long press used to hand the touch to the pull-to-refresh (the long press was cancelled = "sometimes the first files cannot be selected").
        final int pSlop = android.view.ViewConfiguration.get(act).getScaledTouchSlop() * 4;
        final long pHold = android.view.ViewConfiguration.getLongPressTimeout() + 150;
        final float[] pd = new float[2]; final long[] pt = new long[1]; final boolean[] pdown = new boolean[1];
        rv.addOnItemTouchListener(new RecyclerView.SimpleOnItemTouchListener() {
            @Override public boolean onInterceptTouchEvent(RecyclerView r, android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN: pdown[0] = true; pd[0] = e.getY(); pd[1] = e.getY(); pt[0] = e.getEventTime(); break;
                    case android.view.MotionEvent.ACTION_MOVE: pd[1] = e.getY(); break;
                    case android.view.MotionEvent.ACTION_UP: case android.view.MotionEvent.ACTION_CANCEL: pdown[0] = false; break;
                }
                return false;
            }
        });
        pullView.setOnChildScrollUpCallback((parent, child) -> {
            if (rv.canScrollVertically(-1)) return true;
            return pdown[0] && !selecting && android.os.SystemClock.uptimeMillis() - pt[0] < pHold && Math.abs(pd[1] - pd[0]) < pSlop;   // a short wobble is not a pull
        });
        pullView.setOnRefreshListener(() -> { pullAt = System.currentTimeMillis(); onPull(); pullView.postDelayed(this::endPull, 8000); });
    }
    /** the page reloads here (default: just rebuilds the list) */
    void onPull() { refresh(); endPull(); }
    /** the spinner stays at least a moment so the refresh is seen, then goes */
    void endPull() {
        if (!pullView.isRefreshing()) return;
        long left = 700 - (System.currentTimeMillis() - pullAt);
        if (left > 0) pullView.postDelayed(() -> pullView.setRefreshing(false), left); else pullView.setRefreshing(false);
    }

    /** grid really shown right now (a page can force the list whatever the saved choice is) */
    boolean gridNow() { return grid; }
    /** columns of the grid */
    int gridSpan() { return Utils.gridCols(act); }
    /** whether the grid / list button should exist at all right now */
    boolean gridAvailable() { return !noGrid; }
    /** the person tapped the grid / list button (layout already switched) */
    void layoutToggled() { }
    int span() { return gridNow() ? gridSpan() : Utils.listCols(act); }

    void setLayout() {
        final boolean g = gridNow();
        ad.grid = g;
        { int ph = g ? gridPad() : listPad(); rv.setPadding(ph, rv.getPaddingTop(), ph, rv.getPaddingBottom()); }
        btnView.setImageResource(grid ? R.drawable.ic_view_list : R.drawable.ic_grid_view);
        final int span = span();
        appliedGrid = g; appliedSpan = span;
        if (span == 1) rv.setLayoutManager(new SafeLinearManager(act));
        else {
            GridLayoutManager gm = new SafeGridManager(act, span);
            gm.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
                @Override public int getSpanSize(int p) {
                    if (p >= ad.items.size()) return 1;
                    return ad.items.get(p).header != null ? span : Math.min(span, ad.tileSpan(p));   // 1, except the short last row of an edge-to-edge day
                }
            });
            rv.setLayoutManager(gm);
        }
        rv.swapAdapter(ad, true);   // (same adapter: the row pool - with the other layout's rows already warmed - is kept; setAdapter threw it away)
        rv.getRecycledViewPool().setMaxRecycledViews(0, 48);   // (default is 5 per row type: a fling threw rows away and inflated them again)
        rv.getRecycledViewPool().setMaxRecycledViews(1, 64);
    }

    /** layout follows the page's current rules (grid / list, columns) and the grid / list button fades in or out */
    void applyMode() {
        if (gridNow() != appliedGrid || span() != appliedSpan) setLayout();
        else { int ph = gridNow() ? gridPad() : listPad(); if (rv.getPaddingLeft() != ph) rv.setPadding(ph, rv.getPaddingTop(), ph, rv.getPaddingBottom()); }
        syncViewBtn(true);
    }

    /** shows / hides the grid / list button with a quick fade + scale */
    void syncViewBtn(boolean animate) {
        if (searchAnim != null && searchAnim.isRunning()) return;   // the search bar's own motion is handling it
        boolean show = gridAvailable() && (Utils.isLand(act) || findViewById(R.id.pg_search_card).getVisibility() != VISIBLE);   // horizontal: the search box is always there, the grid button stays
        boolean vis = btnView.getVisibility() == VISIBLE;
        btnView.animate().cancel();
        if (!animate) {
            btnView.setAlpha(1f); btnView.setScaleX(1f); btnView.setScaleY(1f);
            btnView.setVisibility(show ? VISIBLE : GONE);
            return;
        }
        if (show) {
            if (vis && btnView.getAlpha() == 1f) return;
            if (!vis) { btnView.setAlpha(0f); btnView.setScaleX(.4f); btnView.setScaleY(.4f); btnView.setVisibility(VISIBLE); }
            btnView.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(260)
                    .setInterpolator(android.view.animation.AnimationUtils.loadInterpolator(act, R.interpolator.m3_emphasized_decelerate)).start();
        } else {
            if (!vis) return;
            btnView.animate().alpha(0f).scaleX(.4f).scaleY(.4f).setDuration(200).setInterpolator(Motion.LEAVE)
                    .withEndAction(() -> { btnView.setVisibility(GONE); btnView.setAlpha(1f); btnView.setScaleX(1f); btnView.setScaleY(1f); }).start();
        }
    }

    /** shows a list (smooth diff) or the empty state */
    private boolean searchRise;   // the text of the search changed: the next list rises from below
    private boolean topNext;   // set by a filter chip: the next list shown scrolls to the top
    void show(List<FileItem> l, String emptyMsg) {
        boolean rise = searchRise && !FileAdapter.sameList(ad.items, l);
        searchRise = false;
        if (rise) SlideInAnimator.mute(700);
        ad.update(l);
        applyRestore();
        if (topNext) { topNext = false; rv.stopScroll(); rv.scrollToPosition(0); }   // a filter was applied: start from the top
        if (selecting) updateSel();
        boolean none = ad.count() == 0;
        Motion.showSoft(empty, none);   // the empty message fades in (hiding is instant, as before)
        emptyText.setText(emptyMsg);
        rv.setVisibility(none ? INVISIBLE : VISIBLE);
        ad.refreshTags();
        if (rise && !none) Motion.riseRows(rv);
    }

    /** side padding of the list in grid mode */
    int gridPad() { return (int) (6 * dp); }
    /** side padding of the list when it is not a grid */
    int listPad() { return 0; }

    private static boolean inCard(FileItem i) { return i.header == null || i.moreKey != null; }

    /** every day section (the rows between two headings) sits on one rounded card */
    void groupCards() {
        final float r = 24 * dp;
        final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        final android.graphics.Path path = new android.graphics.Path();
        final android.graphics.RectF box = new android.graphics.RectF();
        rv.addItemDecoration(new RecyclerView.ItemDecoration() {
            // first / last row of the card every row belongs to: worked out ONCE per version of the list (it was walked row by row on every drawn frame,
            // which for a day with thousands of files meant thousands of steps per frame)
            private int[] secS, secE; private int secRev = -1, secN = -1;
            private void sections(List<FileItem> items) {
                int n = items.size();
                if (secS != null && secRev == ad.rev && secN == n) return;
                secS = new int[n]; secE = new int[n];
                int i = 0;
                while (i < n) {
                    if (!inCard(items.get(i))) { secS[i] = i; secE[i] = i; i++; continue; }
                    int j = i;
                    while (j + 1 < n && inCard(items.get(j + 1))) j++;
                    for (int q = i; q <= j; q++) { secS[q] = i; secE[q] = j; }
                    i = j + 1;
                }
                secRev = ad.rev; secN = n;
            }
            @Override public void onDraw(android.graphics.Canvas c, RecyclerView parent, RecyclerView.State st) {
                paint.setColor(Utils.cardColor(act));
                List<FileItem> items = ad.items;
                sections(items);
                int s0 = -1, e0 = -1;
                float l = 0, t = 0, rt = 0, b = 0; boolean first = false, last = false, open = false, lastTile = false;
                for (int k = 0; k <= parent.getChildCount(); k++) {
                    View ch = k < parent.getChildCount() ? parent.getChildAt(k) : null;
                    int pos = ch == null ? -1 : parent.getChildAdapterPosition(ch);
                    boolean file = ch != null && pos >= 0 && pos < items.size() && inCard(items.get(pos));
                    boolean plain = file && items.get(pos).moreKey == null;   // the "N more" row sits in the card but does not set its width
                    if (file && !(open && pos >= s0 && pos <= e0)) {   // first row of another section: close the previous card
                        if (open) { draw(c, parent, l, t, rt, b, first, last, lastTile); open = false; }
                        s0 = secS[pos]; e0 = secE[pos];
                        l = Float.MAX_VALUE; t = Float.MAX_VALUE; rt = 0; b = 0; first = false; last = false; lastTile = false; open = true;
                    }
                    if (file) {
                        if (plain) { l = Math.min(l, ch.getLeft()); rt = Math.max(rt, ch.getRight()); }
                        t = Math.min(t, ch.getTop() + ch.getTranslationY()); b = Math.max(b, ch.getBottom() + ch.getTranslationY());
                        if (pos == s0) first = true;
                        if (pos == e0) { last = true; lastTile = plain; }
                    } else if (open) { draw(c, parent, l, t, rt, b, first, last, lastTile); open = false; }
                }
            }
            private final android.graphics.Paint gapPaint = new android.graphics.Paint();
            private final android.graphics.drawable.GradientDrawable shade = new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0, 0});
            /** edge-to-edge pictures touch the card's edges,
             *  so the thin lines between them are drawn here (all tiles stay exactly the same size) */
            @Override public void onDrawOver(android.graphics.Canvas c, RecyclerView parent, RecyclerView.State st) {
                boolean ed = ad.grid && ad.edge;
                float inset = ed ? parent.getPaddingLeft() : ad.grid ? Math.max(0f, parent.getPaddingLeft() - 8 * dp) : 8 * dp;
                if (!ed) return;
                float g = Math.max(1f, dp);
                gapPaint.setColor(Utils.cardColor(act));
                for (int k = 0; k < parent.getChildCount(); k++) {
                    View ch = parent.getChildAt(k);
                    if (ch == null) continue;
                    int bits = ad.tileBits(parent.getChildAdapterPosition(ch));
                    if (bits == 0) continue;
                    float ty = ch.getTranslationY();
                    if ((bits & 16) != 0) c.drawRect(ch.getRight() - g / 2f, ch.getTop() + ty, ch.getRight() + g / 2f, ch.getBottom() + ty, gapPaint);
                    if ((bits & 32) != 0) c.drawRect(ch.getLeft(), ch.getBottom() + ty - g / 2f, ch.getRight(), ch.getBottom() + ty + g / 2f, gapPaint);
                }
            }
            private void draw(android.graphics.Canvas c, RecyclerView parent, float l, float t, float rt, float b, boolean first, boolean last, boolean lastTile) {
                // the card is always exactly as wide as the screen allows (never follows the few tiles that are on screen)
                boolean ed = ad.grid && ad.edge;   // edge-to-edge pictures: the card is exactly the area of the tiles, no air above / below them
                float inset = ed ? parent.getPaddingLeft() : ad.grid ? Math.max(0f, parent.getPaddingLeft() - 8 * dp) : 8 * dp, pad = 4 * dp;   // same air in list and grid: headings never move
                float padT = ed ? 0f : pad, padB = lastTile ? (ed ? 0f : pad) : 0f;   // a card that ends with the "N more" button ends exactly at the button
                l = inset; rt = parent.getWidth() - inset;
                float top = first ? t - padT : -r * 2, bot = last ? b + padB : parent.getHeight() + r * 2;   // a card that runs off screen has no rounded end there
                box.set(l, top, rt, bot);
                float a = first ? r : 0, z = last ? r : 0;
                path.reset();
                path.addRoundRect(box, new float[]{a, a, a, a, z, z, z, z}, android.graphics.Path.Direction.CW);
                c.drawPath(path, paint);
            }
        });
    }

    /** the "N more" / "Show less" row of a long section was tapped */
    void onMore(FileItem i) { }

    boolean matches(FileItem i) { return query.isEmpty() || i.name.toLowerCase(Locale.ROOT).contains(query); }
    String noMatch() { return "No results for “" + search.getText().toString().trim() + "”"; }

    void openItem(FileItem i) {
        if (i.header != null) return;
        if (i.dir) act.startActivity(new Intent(act, BrowserActivity.class)
                .putExtra(BrowserActivity.X_MODE, "path").putExtra(BrowserActivity.X_PATH, i.file.getPath())
                .putExtra(BrowserActivity.X_TITLE, i.file.getName()));
        else Utils.open(act, i.file);
    }

    void showInFolder(File f) {
        File p = f.getParentFile();
        if (p == null) return;
        act.startActivity(new Intent(act, BrowserActivity.class)
                .putExtra(BrowserActivity.X_MODE, "path").putExtra(BrowserActivity.X_PATH, p.getPath())
                .putExtra(BrowserActivity.X_TITLE, p.getName()));
    }

    /** one chip; dot = optional colour dot */
    Chip chip(String text, boolean checked, int dotColor, View.OnClickListener l) {
        Chip c = (Chip) LayoutInflater.from(act).inflate(R.layout.chip_filter, chips, false);
        c.setText(text);
        if (dotColor != 0) {
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setShape(android.graphics.drawable.GradientDrawable.OVAL); g.setColor(dotColor); g.setSize((int) (14 * dp), (int) (14 * dp));
            c.setChipIcon(g); c.setChipIconVisible(true); c.setCheckedIconVisible(false);
        }
        c.setChecked(checked);
        // a filter chip: the list that comes next starts from the top (list <-> grid keeps the place, a filter does not)
        c.setOnClickListener(v -> { topNext = true; rv.postDelayed(() -> topNext = false, 3000); l.onClick(v); });
        chips.addView(c);
        return c;
    }

    // ---------------- selection (long press): same look as Device storage ----------------
    // top: the heading turns into "N selected" (close + select all); bottom: flat action bar (Share / Tag / Folder / Remove)
    LinearLayout selHead, selRow;
    private ImageButton selAllBtn;
    private boolean selAllOn;
    TextView selTitle, selSub;
    private int navNormal, statusNormal;
    private android.animation.ValueAnimator statusAnim;

    private ImageButton iconBtn(int res, String desc, View.OnClickListener l) {
        ImageButton b = new ImageButton(act);
        b.setImageResource(res);
        b.setBackgroundResource(R.drawable.bg_more_ripple);
        b.setImageTintList(android.content.res.ColorStateList.valueOf(MaterialColors.getColor(act, com.google.android.material.R.attr.colorOnSurface, 0xFF000000)));
        b.setContentDescription(desc);
        TooltipCompat.setTooltipText(b, desc);
        b.setOnClickListener(l);
        return b;
    }

    View selButton(int icon, String label, final Runnable r) {
        View v = LayoutInflater.from(act).inflate(Utils.selItemRes(act), selRow, false);
        ((ImageView) v.findViewById(R.id.sa_icon)).setImageResource(icon);
        ((TextView) v.findViewById(R.id.sa_label)).setText(label);
        v.setOnClickListener(x -> { if (selReady()) r.run(); });
        selRow.addView(v);
        return v;
    }

    /** the bottom buttons work only while something is selected (pages that select something else than files override this) */
    boolean selReady() { return !selFiles().isEmpty(); }

    private void buildSelBar() {
        // ---- heading while selecting (covers the normal heading) ----
        selHead = new LinearLayout(act);
        selHead.setOrientation(LinearLayout.HORIZONTAL); selHead.setGravity(Gravity.CENTER_VERTICAL);
        selHead.setPadding((int) (4 * dp), 0, (int) (8 * dp), 0);   // select-all centred exactly over the row circles
        selHead.setClickable(true);   // swallows touches meant for the hidden heading
        int s = (int) (48 * dp);
        selHead.addView(iconBtn(R.drawable.ic_close, "Cancel", v -> onSelClose()), new LinearLayout.LayoutParams(s, s));
        LinearLayout col = new LinearLayout(act);
        final boolean land = Utils.isLand(act);   // horizontal: the heading is short, so "N selected" and the size / count share ONE line (the second line was cut off)
        col.setOrientation(land ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL); col.setPadding((int) (8 * dp), 0, 0, 0);
        if (land) col.setGravity(Gravity.CENTER_VERTICAL);
        selTitle = new TextView(act);
        selTitle.setTextSize(18); selTitle.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(act, R.font.rubik_regular));
        selTitle.setTextColor(MaterialColors.getColor(act, com.google.android.material.R.attr.colorOnSurface, 0xFF000000)); selTitle.setMaxLines(1);
        selSub = new TextView(act);
        selSub.setTextSize(12);
        selSub.setTextColor(MaterialColors.getColor(act, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF666666)); selSub.setMaxLines(1);
        if (land) {
            selTitle.setTextSize(16); selSub.setTextSize(13);
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-2, -2);
            sp.setMarginStart((int) (10 * dp));
            col.addView(selTitle); col.addView(selSub, sp);
        } else { col.addView(selTitle); col.addView(selSub); }
        selHead.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        selAllBtn = iconBtn(R.drawable.ic_sel_all, "Select all", v -> onSelectAll());
        selHead.addView(selAllBtn, new LinearLayout.LayoutParams(s, s));
        selHead.setBackgroundColor(Utils.selHeadColor(act, 0xFFD0E8E0));
        selHead.setVisibility(GONE);
        addView(selHead, new LayoutParams(-1, (int) (56 * dp), Gravity.TOP));

        // ---- flat bottom bar, identical to the one in Device storage ----
        if (land) {   // horizontal: the actions are a flat panel on the RIGHT edge, full height (see Utils.newPanel) - not a bar from the bottom
            selBar = Utils.newPanel(act, this);
            selRow = selBar.findViewById(R.id.sel_row);
            return;
        }
        selBar = new MaterialCardView(act);
        selBar.setRadius(0); selBar.setCardElevation(0); selBar.setStrokeWidth(0);
        selBar.setCardBackgroundColor(Utils.raisedColor(act));
        selRow = new LinearLayout(act);
        selRow.setOrientation(LinearLayout.HORIZONTAL); selRow.setGravity(Gravity.CENTER);
        selRow.setPadding((int) (8 * dp), (int) (6 * dp), (int) (8 * dp), (int) (8 * dp));
        selBar.addView(selRow, new LayoutParams(-1, -2));
        selBar.setVisibility(GONE);
        addView(selBar, new LayoutParams(-1, -2, Gravity.BOTTOM));
    }

    /** bottom bar while files are selected */
    void fileButtons() {
        selRow.removeAllViews();
        selButton(R.drawable.ic_share, "Share", () -> Utils.sendFiles(act, selFiles(), null));   // a folder shares the files inside it
        if (Utils.qcInstalled(act)) selButton(R.drawable.ic_quickchat, "QuickChat", () -> Utils.sendFiles(act, selFiles(), Utils.QC_PKG));   // QuickChat too
        selButton(R.drawable.ic_tag, "Tag", () -> tagSheet(selFiles()));
        bFolder = selButton(R.drawable.ic_folder_open, "Folder", () -> { List<File> f = selFiles(); if (f.size() == 1) { showInFolder(f.get(0)); endSelect(); } });
        selButton(R.drawable.ic_remove_circle, "Remove", () -> { onRemove(selFiles()); endSelect(); refresh(); });
    }

    void onSelectAll() {
        if (selAllOn) { endSelect(); return; }   // everything is ticked: tapping again un-ticks all
        ad.selectAll(); updateSel();
    }
    void onSelClose() { endSelect(); }

    List<File> selFiles() {
        List<File> l = new ArrayList<>();
        for (FileItem i : ad.sel) if (i.header == null) l.add(i.file);
        return l;
    }

    private void statusTo(int to) {
        if (statusAnim != null) statusAnim.cancel();
        if (!Utils.isLand(act)) {   // portrait: the heading replaces the normal one at once, so the strip behind the status bar takes its colour at once too (no grey fade-in)
            act.paintStatus(to);
            if (!uiOn) act.clearStatusFill();
            return;
        }
        statusAnim = android.animation.ValueAnimator.ofObject(new android.animation.ArgbEvaluator(), act.getWindow().getStatusBarColor(), to);
        statusAnim.setDuration(240);
        statusAnim.addUpdateListener(a -> act.paintStatus((Integer) a.getAnimatedValue()));
        statusAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) { if (!uiOn) act.clearStatusFill(); }
        });
        statusAnim.start();
    }

    void startSelect(FileItem first) {
        kbToken++; Utils.dropFocus(act, search);
        selecting = true; selFirst = true;
        if (pullOn) { pullView.setRefreshing(false); pullView.setEnabled(false); }   // no pull-to-refresh while files are selected
        selChanged(true);
        ad.setSelMode(true);
        ad.toggle(first);
        fileButtons();
        selUiShow();
        updateSel();
    }

    /** heading turns into "N selected", flat action bar slides up, the capsule hides */
    void selUiShow() {
        View header = findViewById(R.id.pg_header);
        int hh = header.getHeight() > 0 ? header.getHeight() : (int) (56 * dp);
        final boolean land = Utils.isLand(act);
        // horizontal: the heading's own background reaches up behind the status bar (it is part of the heading: same colour, same slide) - nothing else is painted
        final int inset = land ? act.landStatusTop() : 0;
        selInset = inset;
        selHead.setPadding((int) (4 * dp), inset, (int) (8 * dp), 0);
        FrameLayout.LayoutParams hlp = (FrameLayout.LayoutParams) selHead.getLayoutParams();
        hlp.height = hh + inset; hlp.topMargin = -inset;
        selHead.setLayoutParams(hlp);
        unclipForHeading(inset > 0);
        // top: portrait - the "N selected" heading simply replaces the normal one (no slide), like in Device storage.
        // horizontal - the heading slides down from above the top edge of the screen
        selHead.animate().cancel();
        boolean was = uiOn;
        selHead.setVisibility(VISIBLE); selHead.setAlpha(1f);
        if (land && !was) {
            selHead.setTranslationY(-(hh + inset));
            selHead.animate().translationY(0f).setStartDelay(0).setDuration(300).setInterpolator(Motion.SOFT).start();
        } else selHead.setTranslationY(0f);
        if (!uiOn) {
            statusNormal = act.getWindow().getStatusBarColor();
            navNormal = act.getWindow().getNavigationBarColor();
        }
        uiOn = true;
        statusTo(Utils.selHeadColor(act, statusNormal));   // horizontal too: the strip above the heading (status bar / top gap) takes the heading's colour, so it reaches the very top
        navTo(Utils.raisedColor(act));
        if (Utils.isLand(act)) {   // horizontal: the panel slides in from the right and the list makes room for it
            for (int k = 0; k < selRow.getChildCount(); k++) { View b = selRow.getChildAt(k); b.animate().cancel(); b.setScaleX(1f); b.setScaleY(1f); b.setTranslationY(0f); }
            Utils.sidePanel(selBar, this, true);
            act.setNavHidden(true);
            return;
        }
        // bottom: the bar slides up and settles softly, exactly like in Device storage (buttons come with it, no stagger)
        selBar.animate().cancel();
        selBar.setVisibility(VISIBLE); selBar.setAlpha(0f); selBar.setTranslationY(90 * dp);
        selBar.animate().alpha(1f).translationY(0f).setStartDelay(0).setDuration(320).setInterpolator(Motion.SOFT).start();
        for (int k = 0; k < selRow.getChildCount(); k++) {
            View b = selRow.getChildAt(k);
            b.animate().cancel(); b.setScaleX(1f); b.setScaleY(1f); b.setTranslationY(0f);
        }
        act.setNavHidden(true);
    }

    private android.animation.ValueAnimator navAnim;
    private void navTo(int to) {
        if (navAnim != null) navAnim.cancel();
        navAnim = android.animation.ValueAnimator.ofObject(new android.animation.ArgbEvaluator(), act.getWindow().getNavigationBarColor(), to);
        navAnim.setDuration(240);
        navAnim.addUpdateListener(a -> act.getWindow().setNavigationBarColor((Integer) a.getAnimatedValue()));
        navAnim.start();
    }

    /** back from the recent apps: a selection heading / bar that is meant to be gone must not stay on top (clickable but see-through) */
    void repairOverlays() {
        if (selHead == null || selBar == null) return;
        if (Utils.isLand(act)) {   // horizontal: heading + right-side panel
            selHead.animate().cancel(); selHead.setAlpha(1f); selHead.setTranslationY(0f);
            if (!uiOn) selHead.setVisibility(GONE);
            Utils.sidePanel(selBar, this, uiOn);
            return;
        }
        selHead.animate().cancel(); selBar.animate().cancel();
        if (uiOn) {
            selHead.setAlpha(1f); selHead.setTranslationY(0f); selBar.setAlpha(1f); selBar.setTranslationY(0f);
            for (int k = 0; k < selRow.getChildCount(); k++) { View b = selRow.getChildAt(k); b.animate().cancel(); b.setScaleX(1f); b.setScaleY(1f); b.setTranslationY(0f); }
        } else {
            selHead.setAlpha(1f); selHead.setTranslationY(0f); selHead.setVisibility(GONE);
            selBar.setAlpha(1f); selBar.setTranslationY(0f); selBar.setVisibility(GONE);
        }
    }

    void selUiHide() {
        uiOn = false;
        selHead.animate().cancel();
        if (Utils.isLand(act)) {   // the heading slides back up under the status bar edge
            selHead.animate().translationY(-Math.max(selHead.getHeight(), (int) (40 * dp))).setStartDelay(0).setDuration(220).setInterpolator(Motion.LEAVE)
                    .withEndAction(() -> { if (!uiOn) { selHead.setVisibility(GONE); selHead.setTranslationY(0f); unclipForHeading(false); } }).start();
        } else { selHead.setVisibility(GONE); selHead.setAlpha(1f); selHead.setTranslationY(0f); }
        statusTo(statusNormal);
        navTo(navNormal);
        if (Utils.isLand(act)) { Utils.sidePanel(selBar, this, false); act.setNavHidden(false); return; }   // horizontal: the panel slides back out to the right
        selBar.animate().cancel();
        selBar.animate().alpha(0f).translationY(90 * dp).setStartDelay(0).setDuration(200).setInterpolator(Motion.LEAVE)
                .withEndAction(() -> { if (!uiOn) { selBar.setVisibility(GONE); selBar.setAlpha(1f); selBar.setTranslationY(0f); } }).start();
        act.setNavHidden(false);
    }
    private boolean uiOn;
    private int selInset;
    private final ArrayList<ViewGroup> unclipViews = new ArrayList<>();
    private final ArrayList<boolean[]> unclipFlags = new ArrayList<>();
    /** the heading draws up over the status bar area, outside the page's own bounds: the page and its parents (up to the right-hand part of the screen) stop clipping while it is there */
    private void unclipForHeading(boolean on) {
        if (!on) {
            for (int k = 0; k < unclipViews.size(); k++) { ViewGroup g = unclipViews.get(k); boolean[] f = unclipFlags.get(k); g.setClipChildren(f[0]); g.setClipToPadding(f[1]); }
            unclipViews.clear(); unclipFlags.clear();
            return;
        }
        if (!unclipViews.isEmpty()) return;
        View p = this;
        while (p instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) p;
            unclipViews.add(g); unclipFlags.add(new boolean[]{g.getClipChildren(), g.getClipToPadding()});
            g.setClipChildren(false);
            if (g.getId() == R.id.main_right) { g.setClipToPadding(false); break; }
            if (!(g.getParent() instanceof View)) break;
            p = (View) g.getParent();
        }
    }

    void toggleSel(FileItem i) {
        ad.toggle(i);
        updateSel();
    }

    void endSelect() {
        if (!selecting) return;
        selecting = false;
        if (pullOn) pullView.setEnabled(true);
        ad.clearSel(); ad.setSelMode(false);
        selUiHide();
        selChanged(false);
    }

    /** hook for pages that show something else than the list while nothing is selected */
    void selChanged(boolean on) { }

    /** back: selection first; then an open search - the 1st back hides the keyboard, the 2nd one closes the search */
    /** true while back has something to close (selection / open search): then the app handles back, otherwise the phone shows its own predictive back animation */
    boolean canBack() { return selecting || searchOpen; }

    boolean back() {
        if (selecting) { endSelect(); return true; }
        if (searchOpen) {
            if (Utils.keyboardUp(act, search)) { kbToken++; Utils.dropFocus(act, search); return true; }   // 1st back: keyboard + cursor go at once
            View sb = findViewById(R.id.pg_search_btn);
            if (sb != null) sb.performClick();
            return true;
        }
        return false;
    }

    private boolean selFirst;   // the next updateSel is the first one of this selection
    private void updateSel() {
        int n = 0; long total = 0;
        for (FileItem i : ad.sel) if (i.header == null) { n++; if (!i.dir) total += i.size; }
        String nt = n + " selected";
        boolean first = selFirst; selFirst = false;
        selTitle.setText(nt);   // the number just changes: no pop / animation on every tick
        if (first && selTitle.isAttachedToWindow() && selHead.getVisibility() == VISIBLE) {   // only the first selected item fades the heading in
            selTitle.animate().cancel(); selSub.animate().cancel();
            selTitle.setScaleX(1f); selTitle.setScaleY(1f); selTitle.setAlpha(0f); selSub.setAlpha(0f);
            selTitle.animate().alpha(1f).setDuration(220).setInterpolator(Motion.SOFT).start();
            selSub.animate().alpha(1f).setDuration(220).setInterpolator(Motion.SOFT).start();
        }
        selSub.setText(total > 0 ? Utils.size(act, total) : "");
        selSub.setVisibility(total > 0 ? VISIBLE : GONE);
        if (bFolder != null) {
            bFolder.setEnabled(n == 1);
            final float want = n == 1 ? 1f : .38f;
            if (bFolder.getAlpha() != want) {   // dims / lights up softly instead of snapping
                android.animation.ObjectAnimator oa = android.animation.ObjectAnimator.ofFloat(bFolder, View.ALPHA, bFolder.getAlpha(), want);
                oa.setDuration(160); oa.start();
            }
        }
        boolean all = n > 0 && n >= ad.count();   // everything ticked: the empty circle turns into a filled tick
        if (selAllBtn != null && all != selAllOn) {
            selAllOn = all;
            selAllBtn.setImageResource(all ? R.drawable.ic_sel_all_on : R.drawable.ic_sel_all);
            selAllBtn.setImageTintList(android.content.res.ColorStateList.valueOf(MaterialColors.getColor(act, all ? androidx.appcompat.R.attr.colorPrimary : com.google.android.material.R.attr.colorOnSurface, 0xFF000000)));
            selAllBtn.animate().cancel(); selAllBtn.setScaleX(.6f); selAllBtn.setScaleY(.6f);
            selAllBtn.animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(Motion.SOFT).start();
        }
    }

    // ---------------- tags (shared) ----------------
    void tagSheet(final List<File> fs) {
        if (fs.isEmpty()) return;
        Map<String, Integer> st = Utils.tags(act);
        int cur = -1; boolean any = false, first = true, mixed = false;
        for (File f : fs) {
            Integer c = st.get(f.getAbsolutePath());
            if (c != null) any = true;
            int v = c == null ? -1 : c;
            if (first) { cur = v; first = false; } else if (cur != v) mixed = true;
        }
        if (mixed) cur = -2;
        final int curF = cur;
        Sheets.tag(act, "Tag", fs.size() == 1 ? fs.get(0).getName() : fs.size() + " items", cur, any, c0 -> {
            if (c0 == -3) { Sheets.newTag(act, idx -> applyTag(fs, idx)); return; }
            applyTag(fs, c0 == curF ? -1 : c0);
        });
    }

    void applyTag(List<File> fs, int c) {
        Map<String, Integer> m = Utils.tags(act);
        for (File f : fs) { if (c < 0) m.remove(f.getAbsolutePath()); else m.put(f.getAbsolutePath(), c); }
        Utils.setTags(act, m); Utils.touch();
        Toast.makeText(act, c < 0 ? "Tag removed" : Utils.TAG_NAMES[c] + " tag added", Toast.LENGTH_SHORT).show();
        endSelect();
        refresh();
    }

    private long seenVer = Long.MIN_VALUE;
    private long seenDay = -1;
    /**
     * Standard "load once, refresh when changed": the page keeps what it shows and is rebuilt only if something changed
     * since the last build (a file / tag touched in the app) or the day turned. Switching pages never reloads by itself.
     */
    void refreshIfStale() {
        if (gridNow() && span() != appliedSpan) { captureAnchor(); setLayout(); layoutToggled(); restoreAnchor(); }   // 3 / 4 columns was changed on another screen
        long now = System.currentTimeMillis();
        long day = (now + TimeZone.getDefault().getOffset(now)) / Utils.DAY;
        if (seenVer == Utils.fsVersion && seenDay == day) return;
        seenVer = Utils.fsVersion; seenDay = day;
        refresh();
    }

    /** back from the recent apps: the keyboard comes back when the search bar was the one being typed in */
    @Override public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (has && search.hasFocus() && findViewById(R.id.pg_search_card).getVisibility() == VISIBLE) {
            search.postDelayed(() -> {
                android.view.inputmethod.InputMethodManager m = (android.view.inputmethod.InputMethodManager) act.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
                if (m != null && search.hasFocus()) m.showSoftInput(search, 0);
            }, 180);
        }
    }

    abstract void refresh();
    abstract void headerMenu();
    abstract void onRemove(List<File> fs);
    abstract String removeLabel();
}
