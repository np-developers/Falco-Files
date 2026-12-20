package com.fm.files;

import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;

/** One place for the app's motion: fast, but always smooth (long soft tail, no bounce, no sudden stops). */
final class Motion {
    private Motion() { }

    /** normal-speed ease: gentle start, long soft landing */
    static final Interpolator SOFT = new PathInterpolator(.3f, 0f, .12f, 1f);
    /** a card arriving from the screen edge: leaves the edge fast, then a long, silky landing */
    static final Interpolator EMPH_DEC = new PathInterpolator(.05f, .7f, .1f, 1f);
    /** a card leaving towards the screen edge: starts softly, then picks up speed */
    static final Interpolator EMPH_ACC = new PathInterpolator(.3f, 0f, .8f, .15f);
    /** things leaving: gentle start AND gentle end, so nothing is cut off suddenly */
    static final Interpolator LEAVE = new PathInterpolator(.4f, 0f, .6f, 1f);
    /** a page sliding to the next tab: starts at once, then a long soft landing (the capsule follows the page, so both land together) */
    static final Interpolator PAGE = new PathInterpolator(.2f, .75f, .12f, 1f);

    static float dp(View v, float x) { return x * v.getResources().getDisplayMetrics().density; }

    /**
     * floating menu / card: it is uncovered from the pivot (the button it belongs to) while it fades in.
     * Nothing is scaled or moved, so the text stays perfectly still - the card simply grows open like a curtain.
     */
    static void popIn(final View v, final float pivotX, final float pivotY) {
        v.animate().cancel();
        v.setAlpha(0f);
        v.animate().alpha(1f).setDuration(200).setInterpolator(SOFT).start();
        final android.graphics.Rect r = new android.graphics.Rect();
        android.animation.ValueAnimator a = android.animation.ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(320); a.setInterpolator(SOFT);
        a.addUpdateListener(x -> {
            int w = v.getWidth(), h = v.getHeight();
            if (w <= 0 || h <= 0) return;
            float f = (Float) x.getAnimatedValue();
            r.set(Math.round(pivotX * (1f - f)), Math.round(pivotY * (1f - f)),
                    Math.round(pivotX + (w - pivotX) * f), Math.round(pivotY + (h - pivotY) * f));
            v.setClipBounds(r);
        });
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator an) { v.setClipBounds(null); }
        });
        v.setClipBounds(new android.graphics.Rect(Math.round(pivotX), Math.round(pivotY), Math.round(pivotX), Math.round(pivotY)));
        a.start();
    }

    /** the rows of a menu fade in one after the other (no movement, so the text never shakes) */
    static void stagger(ViewGroup col) {
        for (int i = 0; i < col.getChildCount(); i++) {
            View c = col.getChildAt(i);
            c.animate().cancel();
            c.setAlpha(0f);
            c.animate().alpha(1f).setStartDelay(25 + Math.min(i, 8) * 18L).setDuration(200).setInterpolator(SOFT).start();
        }
    }

    /** soft press feel: shrinks a little under the finger, eases back (never blocks the click) */
    static void press(final View v) {
        v.setOnTouchListener((x, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x.animate().cancel();
                    x.animate().scaleX(.93f).scaleY(.93f).setDuration(170).setInterpolator(SOFT).start();
                    break;
                case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL:
                    x.animate().cancel();
                    x.animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(SOFT).start();
                    break;
            }
            return false;
        });
    }

    /** a floating button: rises in from below (grows + fades) or sinks away; safe to call again and again with the same state */
    static void rise(final View v, boolean show) { rise(v, show, 0); }

    /** same, but a rising button waits `delay` ms first (so it never fights with something else moving at the same time) */
    static void rise(final View v, boolean show, long delay) {
        if (show) {
            if (v.getVisibility() == View.VISIBLE && v.getAlpha() == 1f && v.getScaleX() == 1f && v.getTranslationY() == 0f) return;
            v.animate().cancel();
            if (v.getVisibility() != View.VISIBLE) {
                v.setAlpha(0f); v.setScaleX(.6f); v.setScaleY(.6f); v.setTranslationY(dp(v, 28));
                v.setVisibility(View.VISIBLE);
            }
            v.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setStartDelay(delay).setDuration(480).setInterpolator(SOFT).start();
        } else {
            if (v.getVisibility() != View.VISIBLE) return;
            v.animate().cancel();
            v.animate().alpha(0f).scaleX(.7f).scaleY(.7f).translationY(dp(v, 20)).setStartDelay(0).setDuration(200).setInterpolator(LEAVE)
                    .withEndAction(() -> { v.setVisibility(View.GONE); v.setAlpha(1f); v.setScaleX(1f); v.setScaleY(1f); v.setTranslationY(0f); }).start();
        }
    }

    /** content that just changed (toolbar title / icons when selection starts or ends): slides in softly from slightly above */
    static void swap(View v) {
        v.animate().cancel();
        v.setAlpha(0f); v.setTranslationY(-dp(v, 6));
        v.animate().alpha(1f).translationY(0f).setDuration(340).setInterpolator(SOFT).start();
    }

    /**
     * list <-> grid: every row that is on screen rises from below, one after the other, quickly and softly.
     * The moment the person touches the list (to scroll / fling) or it scrolls by itself, the rise ends AT ONCE (every row snaps to its final place,
     * the rising layers are released): a scroll started right after switching to the grid runs at full speed and never fights with 30 animating rows.
     */
    /** a rise that was asked for and waits for the next frame (two callers asking in the same moment rise the rows only once) */
    private static final java.util.WeakHashMap<androidx.recyclerview.widget.RecyclerView, Long> RISE_ASKED = new java.util.WeakHashMap<>();

    /** only files / folders rise: the day headings ("Today") of a FileAdapter list stay where they are (the "N more" button rides with its card) */
    private static boolean isFileRow(androidx.recyclerview.widget.RecyclerView rv, View c) {
        try {
            androidx.recyclerview.widget.RecyclerView.ViewHolder vh = rv.getChildViewHolder(c);
            if (vh == null) return false;
            if (rv.getAdapter() instanceof FileAdapter) return FileAdapter.kindOf(vh.getItemViewType()) != 3;   // 3 = day heading
            return true;
        } catch (Throwable t) { return true; }
    }

    static void riseRows(final androidx.recyclerview.widget.RecyclerView rv) {
        if (rv == null) return;
        long now = android.os.SystemClock.uptimeMillis();
        Long asked = RISE_ASKED.get(rv);
        if (asked != null && now - asked < 400) return;   // already waiting for the next frame
        RISE_ASKED.put(rv, now);
        rv.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                rv.getViewTreeObserver().removeOnPreDrawListener(this);
                RISE_ASKED.remove(rv);
                float dy = dp(rv, 40);
                final int n = rv.getChildCount();
                final View[] rows = new View[n];
                int k = 0;   // counts the rows that really rise (headings are skipped)
                for (int i = 0; i < n; i++) {
                    View c = rv.getChildAt(i);
                    if (c == null || !isFileRow(rv, c)) continue;   // a row that is being removed / re-bound while the list changes (search typing) can be null here: that was the crash
                    rows[i] = c;
                    c.animate().cancel();
                    c.setAlpha(0f); c.setTranslationY(dy);
                    c.animate().alpha(1f).translationY(0f).setStartDelay(Math.min(k, 10) * 12L).setDuration(300).setInterpolator(SOFT).start();
                    k++;   // (no hardware layer per row: ~30 layers were allocated in the switching frame)
                }
                // the day cards are drawn by an ItemDecoration: redraw the list every frame while the rows rise,
                // otherwise the cards stay where the rows started and the tiles move out of them (until the next scroll)
                final android.animation.ValueAnimator tick = android.animation.ValueAnimator.ofFloat(0f, 1f);
                tick.setDuration(10 * 12L + 300L + 60L);
                tick.addUpdateListener(a -> rv.invalidate());
                tick.addListener(new android.animation.AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(android.animation.Animator a) { rv.invalidate(); }
                });
                tick.start();
                // touch or scroll = finish now
                final boolean[] over = {false};
                final androidx.recyclerview.widget.RecyclerView.OnItemTouchListener[] tl = {null};
                final androidx.recyclerview.widget.RecyclerView.OnScrollListener[] sl = {null};
                final Runnable finish = () -> {
                    if (over[0]) return;
                    over[0] = true;
                    if (tl[0] != null) rv.removeOnItemTouchListener(tl[0]);
                    if (sl[0] != null) rv.removeOnScrollListener(sl[0]);
                    tick.cancel();
                    for (View c : rows) {
                        if (c == null) continue;
                        c.animate().cancel();
                        c.setAlpha(1f); c.setTranslationY(0f);
                    }
                    rv.invalidate();
                };
                tl[0] = new androidx.recyclerview.widget.RecyclerView.OnItemTouchListener() {
                    @Override public boolean onInterceptTouchEvent(androidx.recyclerview.widget.RecyclerView r, MotionEvent e) {
                        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) finish.run();
                        return false;
                    }
                    @Override public void onTouchEvent(androidx.recyclerview.widget.RecyclerView r, MotionEvent e) { }
                    @Override public void onRequestDisallowInterceptTouchEvent(boolean disallow) { }
                };
                sl[0] = new androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
                    @Override public void onScrolled(androidx.recyclerview.widget.RecyclerView r, int dx, int dy2) { if (dx != 0 || dy2 != 0) finish.run(); }
                };
                rv.addOnItemTouchListener(tl[0]);
                rv.addOnScrollListener(sl[0]);
                rv.postDelayed(finish, 12 * 10L + 300L + 120L);   // all done by itself: the listeners are removed again
                return true;
            }
        });
        rv.requestLayout();
    }

    // ---------------- list <-> grid ----------------
    static void switchLayout(androidx.recyclerview.widget.RecyclerView rv, Runnable change) { switchLayout(rv, null, change); }

    /**
     * list <-> grid: the switch is made at once and every row that is on screen RISES FROM BELOW, one after the other (riseRows) - the animation of the
     * app as it always was. (v213 / v214 replaced it by a fade + a picture of the old list; that is gone again.)
     * early = what has to answer at once (the button's icon); change = the switch itself (new layout manager, rows bound ...).
     * Animations switched off in the phone's settings, or a list that is not on screen = the switch is made without any animation.
     * Touch or scroll while the rows rise = they land at once in their place (see riseRows).
     */
    static void switchLayout(final androidx.recyclerview.widget.RecyclerView rv, Runnable early, Runnable change) { switchLayout(rv, early, change, true); }

    /**
     * keep = true: the row that was at the top of the list stays at the top in the new layout (the list does not jump back to the start).
     * keep = false: the caller puts the place back itself (FilePage: the heading stays exactly where it was).
     */
    static void switchLayout(final androidx.recyclerview.widget.RecyclerView rv, Runnable early, Runnable change, boolean keep) {
        if (early != null) early.run();
        SlideInAnimator.mute(700);   // switching the layout only ever rises the rows from below: no slide-in / zoom-in of "new" rows meanwhile
        Runnable back = keep ? keepPlace(rv) : null;
        change.run();
        if (back != null) back.run();
        if (rv == null || !rv.isAttachedToWindow() || rv.getWidth() <= 0 || rv.getHeight() <= 0 || !android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        riseRows(rv);
    }

    /**
     * Remembers which row is at the top of the list and how far it is scrolled; the returned Runnable puts the (new) layout on that same row.
     * A new layout manager always starts at the top, so list <-> grid (and a changed number of columns) must call this around the switch.
     */
    static Runnable keepPlace(final androidx.recyclerview.widget.RecyclerView rv) {
        final Runnable none = () -> { };
        if (rv == null || !(rv.getLayoutManager() instanceof androidx.recyclerview.widget.LinearLayoutManager)) return none;
        final androidx.recyclerview.widget.LinearLayoutManager lm = (androidx.recyclerview.widget.LinearLayoutManager) rv.getLayoutManager();
        final int pos = lm.findFirstVisibleItemPosition();
        if (pos < 0) return none;
        android.view.View v = lm.findViewByPosition(pos);
        final int off = v == null ? 0 : v.getTop() - rv.getPaddingTop();
        return () -> {
            androidx.recyclerview.widget.RecyclerView.LayoutManager n = rv.getLayoutManager();
            androidx.recyclerview.widget.RecyclerView.Adapter<?> a = rv.getAdapter();
            if (!(n instanceof androidx.recyclerview.widget.LinearLayoutManager) || a == null || pos >= a.getItemCount()) return;
            ((androidx.recyclerview.widget.LinearLayoutManager) n).scrollToPositionWithOffset(pos, off);
        };
    }

    /**
     * Makes a swipe between pages (capsule tabs) start sooner and cost less per frame. Used by every pager that sits under capsule tabs.
     * - ViewPager2 asks its inner list for the PAGING touch slop (twice the normal one, about 16 dp): the page only began to follow the finger after
     *   that much sideways movement, which feels like a delay. The normal slop (about 8 dp, what every other list uses) starts the drag twice as early.
     *   A mostly vertical scroll of the list inside a page is still taken by that list first (it needs the same 8 dp, but upwards / downwards).
     * - The inner list never animates items (the pages are fixed views): no item animator is ever started in the middle of a swipe.
     */
    static void tuneSwipe(final androidx.viewpager2.widget.ViewPager2 pager) {
        try {
            if (pager == null || pager.getChildCount() == 0) return;
            android.view.View c = pager.getChildAt(0);
            if (!(c instanceof androidx.recyclerview.widget.RecyclerView)) return;
            androidx.recyclerview.widget.RecyclerView inner = (androidx.recyclerview.widget.RecyclerView) c;
            inner.setScrollingTouchSlop(androidx.recyclerview.widget.RecyclerView.TOUCH_SLOP_DEFAULT);
            inner.setItemAnimator(null);
        } catch (Throwable t) { Utils.log(t); }
    }

    private static final java.util.WeakHashMap<androidx.viewpager2.widget.ViewPager2, android.animation.ValueAnimator> GLIDES = new java.util.WeakHashMap<>();

    /**
     * A tap on a capsule / tab NEXT to the open one: the pager is dragged by code over 320 ms with one soft ease (fake drag), so the page and the
     * capsule (which follows the pager's position, exactly as with a finger swipe) move together and land together. The pager's own scroll for
     * setCurrentItem(.., true) is short and fixed (about 180 ms) and ran against the capsule's own 300 ms glide.
     * Returns false when it can't be used (animations off, RTL, not laid out, another glide was running): the caller then does the normal setCurrentItem(to, true).
     */
    static boolean glide(final androidx.viewpager2.widget.ViewPager2 pager, final int to) {
        try {
            final android.animation.ValueAnimator running = GLIDES.get(pager);
            if (running != null) { running.cancel(); return false; }   // second tap while gliding: the pager continues with its normal scroll from where it is
            final int from = pager.getCurrentItem();
            if (Math.abs(to - from) != 1 || pager.isFakeDragging()) return false;
            if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return false;
            if (pager.getOrientation() != androidx.viewpager2.widget.ViewPager2.ORIENTATION_HORIZONTAL) return false;
            if (androidx.core.view.ViewCompat.getLayoutDirection(pager) == View.LAYOUT_DIRECTION_RTL) return false;
            final int w = pager.getWidth() - pager.getPaddingLeft() - pager.getPaddingRight();
            if (w <= 0 || !pager.isAttachedToWindow()) return false;
            if (!pager.beginFakeDrag()) return false;
            final float dist = to > from ? -w : w;   // fakeDragBy: a negative offset goes towards the next page
            final float[] sent = {0f};
            final android.animation.ValueAnimator a = android.animation.ValueAnimator.ofFloat(0f, 1f);
            a.setDuration(320); a.setInterpolator(PAGE);
            a.addUpdateListener(x -> {
                if (!pager.isFakeDragging()) { x.cancel(); return; }
                float now = (Float) x.getAnimatedValue() * dist;
                pager.fakeDragBy(now - sent[0]);
                sent[0] = now;
            });
            a.addListener(new android.animation.AnimatorListenerAdapter() {
                private void finish(android.animation.Animator an) {
                    if (GLIDES.get(pager) == an) GLIDES.remove(pager);
                    try { if (pager.isFakeDragging()) pager.endFakeDrag(); } catch (Throwable t) { Utils.log(t); }
                }
                @Override public void onAnimationEnd(android.animation.Animator an) { finish(an); }
                @Override public void onAnimationCancel(android.animation.Animator an) { finish(an); }
            });
            GLIDES.put(pager, a);
            a.start();
            return true;
        } catch (Throwable t) {
            Utils.log(t);
            try { if (pager.isFakeDragging()) pager.endFakeDrag(); } catch (Throwable ignored) { }
            GLIDES.remove(pager);
            return false;
        }
    }

    /** setCurrentItem that never throws "Cannot change current item when ViewPager2 is fake dragging": a fake drag that is still open
     *  (a glide cut by a second tap, a finish that did not run) is ended first */
    static void setItem(androidx.viewpager2.widget.ViewPager2 pager, int item, boolean smooth) {
        try {
            GLIDES.remove(pager);
            if (pager.isFakeDragging()) pager.endFakeDrag();
        } catch (Throwable t) { Utils.log(t); }
        try { pager.setCurrentItem(item, smooth); } catch (Throwable t) { Utils.log(t); }
    }

    /** a running glide is stopped (the pager settles where it is) - before another kind of page change starts */
    static void stopGlide(androidx.viewpager2.widget.ViewPager2 pager) {
        android.animation.ValueAnimator a = GLIDES.get(pager);
        if (a != null) a.cancel();
    }

    /**
     * The new page's fade-in starts only AFTER the frame that created / laid out its rows has been drawn. That frame can be long (rows are inflated in it);
     * a fade that is timed from before it would lose its first part (the page would "jump" to a half-visible state). The view is invisible meanwhile.
     */
    private static void fadeInAfterLayout(final View v, final int[] gen, final int mine) {
        final boolean[] started = {false};
        final Runnable start = new Runnable() {
            @Override public void run() {
                if (started[0] || gen[0] != mine) return;
                started[0] = true;
                v.animate().cancel();
                v.animate().alpha(1f).setStartDelay(0).setDuration(260).setInterpolator(SOFT).withLayer().start();
            }
        };
        final android.view.ViewTreeObserver.OnPreDrawListener l = new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                android.view.ViewTreeObserver o = v.getViewTreeObserver();
                if (o.isAlive()) o.removeOnPreDrawListener(this);
                v.post(start);   // next frame: the heavy one is behind us
                return true;
            }
        };
        v.getViewTreeObserver().addOnPreDrawListener(l);
        v.postDelayed(new Runnable() {   // safety: the page is never left invisible
            @Override public void run() {
                android.view.ViewTreeObserver o = v.getViewTreeObserver();
                if (o.isAlive()) o.removeOnPreDrawListener(l);
                start.run();
            }
        }, 600);
    }

    /**
     * Capsule tabs + ViewPager2: a tap on a tab that is NOT next to the open one (first -> last ...) used to slide through every page in between
     * (each of them created and filled while sliding = stutter). Now such a tap goes straight to the page with a short fade-in; neighbours still slide.
     * Call it BEFORE TabLayoutMediator.attach(): this listener has to run first, then the mediator's own setCurrentItem finds the page already there.
     */
    static void jumpTabs(final com.google.android.material.tabs.TabLayout tabs, final androidx.viewpager2.widget.ViewPager2 pager) {
        tabs.addOnTabSelectedListener(new com.google.android.material.tabs.TabLayout.OnTabSelectedListener() {
            @Override public void onTabSelected(com.google.android.material.tabs.TabLayout.Tab t) {
                int to = t.getPosition();
                if (Math.abs(to - pager.getCurrentItem()) <= 1) return;   // selected by a swipe, or a neighbour: the normal slide
                pager.setCurrentItem(to, false);
                pager.animate().cancel();
                pager.setAlpha(0.2f);
                pager.animate().alpha(1f).setDuration(200).setInterpolator(SOFT).start();
            }
            @Override public void onTabUnselected(com.google.android.material.tabs.TabLayout.Tab t) { }
            @Override public void onTabReselected(com.google.android.material.tabs.TabLayout.Tab t) { }
        });
    }

    /**
     * Like jumpTabs, for pages that are heavy to show (Recycle bin: every page is full of rows). The capsule moves FIRST, on a quiet main thread,
     * while the old page fades out; the page changes (hidden behind the fade) when the capsule has almost arrived; then the new page fades in.
     * Call it AFTER TabLayoutMediator.attach(): it takes over the mediator's tab-tap handling (swipes still move the capsule through the
     * mediator's page callback). A tap on a neighbour capsule slides as usual.
     */
    static void jumpTabsSettled(final com.google.android.material.tabs.TabLayout tabs, final androidx.viewpager2.widget.ViewPager2 pager) { jumpTabsSettled(tabs, pager, null); }

    /** prepare = called with the target pager position the moment a far jump starts: the target page's list and first pictures are made while the capsule glides, so the page is full when it appears */
    static void jumpTabsSettled(final com.google.android.material.tabs.TabLayout tabs, final androidx.viewpager2.widget.ViewPager2 pager, final java.util.function.IntConsumer prepare) {
        final Runnable[] pending = {null};
        final int[] gen = {0};   // every new far jump invalidates the fade-in of the one before it
        tabs.clearOnTabSelectedListeners();
        tabs.addOnTabSelectedListener(new com.google.android.material.tabs.TabLayout.OnTabSelectedListener() {
            @Override public void onTabSelected(com.google.android.material.tabs.TabLayout.Tab t) {
                final int to = t.getPosition(), from = pager.getCurrentItem();
                if (pending[0] != null) {   // a jump was waiting: it is replaced by this selection
                    pager.removeCallbacks(pending[0]); pending[0] = null;
                    gen[0]++;
                    pager.animate().cancel(); pager.setAlpha(1f);
                }
                if (to == from) return;   // selected by a swipe (the pager is already there)
                if (Math.abs(to - from) <= 1) {
                    gen[0]++;
                    if (pager.getAlpha() != 1f) { pager.animate().cancel(); pager.setAlpha(1f); }   // (a far jump was fading in: the slide starts from a fully visible page)
                    if (prepare != null) { try { prepare.accept(to); } catch (Throwable ignored) { Utils.log(ignored); } }   // the target's first pictures + the pages beside it are got ready while the page slides
                    if (!glide(pager, to)) setItem(pager, to, true);
                    return;
                }
                stopGlide(pager);
                if (prepare != null) { try { prepare.accept(to); } catch (Throwable ignored) { Utils.log(ignored); } }   // the glide below is the time it gets
                final int mine = ++gen[0];
                pager.animate().cancel();
                pager.animate().alpha(0f).setStartDelay(0).setDuration(200).setInterpolator(LEAVE).withLayer().start();
                final Runnable go = new Runnable() {
                    @Override public void run() {
                        pending[0] = null;
                        if (gen[0] != mine) return;
                        pager.animate().cancel();
                        pager.setAlpha(0f);
                        pager.setCurrentItem(to, false);
                        fadeInAfterLayout(pager, gen, mine);   // the frame that creates the page's rows is not part of the fade
                    }
                };
                pending[0] = go;
                // The capsule glides for 300 ms (TabLayout's own animation). Changing the page earlier makes the mediator put the capsule at its end at once
                // (the glide was cut in the middle = the broken look). So the page changes only after the glide is over, hidden behind the fade.
                pager.postDelayed(go, 330);
            }
            @Override public void onTabUnselected(com.google.android.material.tabs.TabLayout.Tab t) { }
            @Override public void onTabReselected(com.google.android.material.tabs.TabLayout.Tab t) { }
        });
    }

    /**
     * A view that has to appear (empty message, loader, card) fades in softly instead of popping into place; hiding stays instant and leaves the
     * view exactly as before (alpha 1, no animation left running). Nothing else changes: same visibility states, same layout, safe to call again and again.
     */
    static void showSoft(final View v, boolean show) { showSoft(v, show, View.GONE); }

    static void showSoft(final View v, boolean show, int hiddenState) {
        if (v == null) return;
        if (show) {
            if (v.getVisibility() == View.VISIBLE) return;   // already there (maybe still fading in): left alone
            v.animate().cancel();
            if (!android.animation.ValueAnimator.areAnimatorsEnabled()) { v.setAlpha(1f); v.setVisibility(View.VISIBLE); return; }
            v.setAlpha(0f);
            v.setVisibility(View.VISIBLE);
            v.animate().alpha(1f).setStartDelay(0).setDuration(260).setInterpolator(SOFT).start();
        } else {
            if (v.getVisibility() == hiddenState) return;
            v.animate().cancel();
            v.setAlpha(1f);
            v.setVisibility(hiddenState);
        }
    }

    /** fade a view out (then INVISIBLE / GONE) or back in, softly */
    static void fade(final View v, boolean show, final int hiddenState) {
        v.animate().cancel();
        if (show) {
            if (v.getVisibility() != View.VISIBLE) { v.setAlpha(0f); v.setVisibility(View.VISIBLE); }
            v.animate().alpha(1f).setDuration(300).setInterpolator(SOFT).start();
        } else {
            if (v.getVisibility() != View.VISIBLE) return;
            v.animate().alpha(0f).setDuration(230).setInterpolator(LEAVE).withEndAction(() -> v.setVisibility(hiddenState)).start();
        }
    }
}
