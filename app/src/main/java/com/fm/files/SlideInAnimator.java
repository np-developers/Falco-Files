package com.fm.files;

import android.animation.ObjectAnimator;
import android.os.SystemClock;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.RecyclerView;

/**
 * Live updates: a file / folder that appears while the screen is open (list AND grid) slides in smoothly from the LEFT (and fades in), after the other rows
 * made room. This is the ONLY left-to-right motion; everything else that changes the rows (opening a folder, a tab, sort, filter, search, list <-> grid)
 * rises from below instead (Motion.riseRows). A removed one fades out, the rows around glide to their new place. Opening / changing a folder (the whole list is replaced) has NO add / remove animation at all:
 * the rows are simply there, nothing moves, no text shifts.
 */
final class SlideInAnimator extends DefaultItemAnimator {
    private static final long ADD_MS = 300;
    private static volatile long armedUntil;
    private final DecelerateInterpolator slide = new DecelerateInterpolator(1.6f);

    /** the adapter calls this right before it dispatches a diff (a live change): the adds / removes of the next layout pass are animated */
    static void arm() { if (!muted()) armedUntil = SystemClock.uptimeMillis() + 250; }
    private static boolean armed() { return SystemClock.uptimeMillis() <= armedUntil && !muted(); }

    /** a search / filter changed the rows (not a new file): no slide-in from the left and no gliding rows - the caller lets the rows rise from below instead (Motion.riseRows) */
    private static volatile long mutedUntil;
    static void mute(long ms) { mutedUntil = SystemClock.uptimeMillis() + ms; armedUntil = 0; }
    private static boolean muted() { return SystemClock.uptimeMillis() <= mutedUntil; }
    static boolean isMuted() { return muted(); }

    SlideInAnimator() {
        setAddDuration(ADD_MS);
        setMoveDuration(220);
        setRemoveDuration(140);
        setSupportsChangeAnimations(false);
    }

    private RecyclerView host;
    /** day cards are an ItemDecoration: while rows glide / slide in the list is redrawn every frame, so the cards follow them */
    private void grab(RecyclerView.ViewHolder h) { if (h.itemView.getParent() instanceof RecyclerView) host = (RecyclerView) h.itemView.getParent(); }
    @Override public boolean animateMove(RecyclerView.ViewHolder h, int fx, int fy, int tx, int ty) {
        grab(h);
        if (muted()) { dispatchMoveFinished(h); return false; }   // search: rows jump to their place, the rise-from-below plays on top
        return super.animateMove(h, fx, fy, tx, ty);
    }
    @Override public void runPendingAnimations() {
        super.runPendingAnimations();
        final RecyclerView rv = host;
        if (rv == null || !isRunning()) return;
        android.animation.ValueAnimator t = android.animation.ValueAnimator.ofFloat(0f, 1f);
        t.setDuration(ADD_MS + 220 + 140 + 80);
        t.addUpdateListener(a -> { rv.invalidate(); if (!isRunning()) a.cancel(); });
        t.start();
    }

    /** day headings and the "N more" button never animate on their own: only files / folders slide in (the rest simply appears) */
    private boolean fileRow(RecyclerView.ViewHolder h) {
        return !(host != null && host.getAdapter() instanceof FileAdapter) || FileAdapter.kindOf(h.getItemViewType()) < 3;
    }

    @Override public boolean animateAdd(RecyclerView.ViewHolder h) {
        grab(h);
        if (!armed() || !fileRow(h)) { dispatchAddFinished(h); return false; }   // a screen / folder opened (or a heading): rows are just there
        boolean queued = super.animateAdd(h);   // alpha 0, waits for its turn (after the rows made room)
        View v = h.itemView;
        // a NEW file / folder that shows up while the screen is open always comes in from the LEFT, in the list and in the grid
        int w = host != null && host.getWidth() > 0 ? host.getWidth() : v.getResources().getDisplayMetrics().widthPixels;
        v.setTranslationX(-w * .45f);           // waits invisible, a little to the left
        return queued;
    }

    @Override public boolean animateRemove(RecyclerView.ViewHolder h) {
        grab(h);
        if (!armed() || !fileRow(h)) { dispatchRemoveFinished(h); return false; }
        return super.animateRemove(h);
    }

    /** the fade begins now: the slide to the right begins with it */
    @Override public void onAddStarting(RecyclerView.ViewHolder h) {
        View v = h.itemView;
        if (v.getScaleX() < 1f) {   // grid tile: zoom in
            android.animation.AnimatorSet z = new android.animation.AnimatorSet();
            z.playTogether(ObjectAnimator.ofFloat(v, View.SCALE_X, v.getScaleX(), 1f), ObjectAnimator.ofFloat(v, View.SCALE_Y, v.getScaleY(), 1f));
            z.setDuration(ADD_MS); z.setInterpolator(slide);
            v.setTag(R.id.slide_in, z);
            z.start();
            super.onAddStarting(h);
            return;
        }
        ObjectAnimator a = ObjectAnimator.ofFloat(v, View.TRANSLATION_X, v.getTranslationX(), 0f);
        a.setDuration(ADD_MS); a.setInterpolator(slide);
        v.setTag(R.id.slide_in, a);
        a.start();
        super.onAddStarting(h);
    }

    @Override public void onAddFinished(RecyclerView.ViewHolder h) {
        View v = h.itemView;
        Object a = v.getTag(R.id.slide_in);
        if (a instanceof android.animation.Animator) ((android.animation.Animator) a).cancel();
        v.setTag(R.id.slide_in, null);
        v.setTranslationX(0f); v.setScaleX(1f); v.setScaleY(1f);   // (also when the animation is cut short)
        super.onAddFinished(h);
    }
}
