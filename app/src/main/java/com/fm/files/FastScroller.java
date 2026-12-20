package com.fm.files;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import androidx.core.content.res.ResourcesCompat;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.color.MaterialColors;
import java.util.Locale;

/**
 * Draggable scrollbar laid over a RecyclerView (same bounds). Only exists when the content is longer than the screen.
 * Slides in while scrolling, fades out when idle, grows + shows a bubble (day / letter + position) while dragged.
 */
public class FastScroller extends View {
    private RecyclerView rv;
    private final float dp;
    private final Paint thumb = new Paint(Paint.ANTI_ALIAS_FLAG), bub = new Paint(Paint.ANTI_ALIAS_FLAG),
            t1 = new Paint(Paint.ANTI_ALIAS_FLAG), t2 = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private int idleColor, activeColor, bubbleColor, onBubble;

    private boolean enabled, dragging;
    private float vis, act, grow, bubbleA;          // 0..1 animated: visible, scrolling (bigger), dragged (biggest), bubble shown
    private ValueAnimator visAnim, actAnim, growAnim, bubAnim;
    private float trackTop, trackH, thumbTop, thumbH, frac;
    private String label = "", count = "";
    private int lastPos = -1, dragPos = -1;
    private final Runnable hide = () -> { if (!dragging) { animAct(0f); animVis(0f); } };

    public FastScroller(Context c) { this(c, null); }
    public FastScroller(Context c, AttributeSet a) {
        super(c, a);
        dp = c.getResources().getDisplayMetrics().density;
        idleColor = ColorUtils.setAlphaComponent(MaterialColors.getColor(c, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF666666), 150);
        activeColor = MaterialColors.getColor(c, androidx.appcompat.R.attr.colorPrimary, 0xFF006D3B);
        bubbleColor = MaterialColors.getColor(c, com.google.android.material.R.attr.colorPrimaryContainer, 0xFFCFE8D8);
        onBubble = MaterialColors.getColor(c, com.google.android.material.R.attr.colorOnPrimaryContainer, 0xFF002111);
        Typeface bold = ResourcesCompat.getFont(c, R.font.rubik_bold);
        t1.setTypeface(bold); t1.setTextSize(20 * dp); t1.setColor(onBubble);
        t2.setTypeface(ResourcesCompat.getFont(c, R.font.rubik_regular)); t2.setTextSize(12 * dp); t2.setColor(onBubble);
        setClickable(false);
        setWillNotDraw(false);
    }

    public void attach(RecyclerView v) {
        rv = v;
        v.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(RecyclerView x, int dx, int dy) {
                if (dragging || (dx == 0 && dy == 0)) return;
                showNow();
            }
            @Override public void onScrollStateChanged(RecyclerView x, int s) {
                if (dragging) return;
                if (s == RecyclerView.SCROLL_STATE_DRAGGING || s == RecyclerView.SCROLL_STATE_SETTLING) showNow();
                else if (s == RecyclerView.SCROLL_STATE_IDLE) { removeCallbacks(hide); postDelayed(hide, 3000); }
            }
        });
        v.addOnLayoutChangeListener((a, l, t, rr, b, ol, ot, or, ob) -> { measure(); invalidate(); });
    }

    /** visible at once (no fade-in), hides 3 s after the last movement */
    private void showNow() {
        measure();
        if (!enabled) return;
        if (visAnim != null) visAnim.cancel();
        vis = 1f;
        if (actAnim != null) actAnim.cancel();
        act = 1f; sizeNow();
        removeCallbacks(hide); postDelayed(hide, 3000);
        invalidate();
    }

    /** reads the list's size / position; the bar exists only if everything does not fit on one screen */
    private void measure() {
        if (rv == null) return;
        int range = rv.computeVerticalScrollRange(), extent = rv.computeVerticalScrollExtent(), off = rv.computeVerticalScrollOffset();
        // only when the page doesn't fit on one screen AND one swipe up wouldn't already reach the end: content must be 2+ screens tall
        enabled = extent > 0 && range >= extent * 2 && rv.getAdapter() != null && rv.getAdapter().getItemCount() > 0;
        if (!enabled) { vis = 0f; return; }
        trackTop = rv.getPaddingTop() + 6 * dp;
        trackH = Math.max(1f, getHeight() - rv.getPaddingBottom() - trackTop - 6 * dp);
        if (!dragging) frac = range == extent ? 0f : Math.max(0f, Math.min(1f, off / (float) (range - extent)));
        sizeNow();
    }

    /** small capsule at rest, a bit bigger while the list scrolls, biggest while dragged */
    private void sizeNow() {
        float h = (30 + 18 * act + 14 * grow) * dp;
        thumbH = Math.min(trackH, h);
        thumbTop = trackTop + (trackH - thumbH) * frac;
    }

    // ---------------- animation ----------------
    private void animVis(float to) {
        if (visAnim != null) visAnim.cancel();
        if (vis == to) return;
        visAnim = ValueAnimator.ofFloat(vis, to).setDuration(to > vis ? 140 : 320);
        visAnim.setInterpolator(new DecelerateInterpolator());
        visAnim.addUpdateListener(a -> { vis = (float) a.getAnimatedValue(); invalidate(); });
        visAnim.start();
    }
    private void animAct(float to) {
        if (actAnim != null) actAnim.cancel();
        if (act == to) return;
        actAnim = ValueAnimator.ofFloat(act, to).setDuration(to > act ? 220 : 260);
        actAnim.setInterpolator(new DecelerateInterpolator());
        actAnim.addUpdateListener(a -> { act = (float) a.getAnimatedValue(); sizeNow(); invalidate(); });
        actAnim.start();
    }
    private void animGrow(float to) {
        if (growAnim != null) growAnim.cancel();
        growAnim = ValueAnimator.ofFloat(grow, to).setDuration(160);
        growAnim.addUpdateListener(a -> { grow = (float) a.getAnimatedValue(); sizeNow(); invalidate(); });
        growAnim.start();
        if (bubAnim != null) bubAnim.cancel();
        bubAnim = ValueAnimator.ofFloat(bubbleA, to).setDuration(to > 0 ? 140 : 220);
        bubAnim.addUpdateListener(a -> { bubbleA = (float) a.getAnimatedValue(); invalidate(); });
        bubAnim.start();
    }

    // ---------------- touch: only the thumb is grabbable, everything else falls through to the list ----------------
    @Override public boolean onTouchEvent(MotionEvent e) {
        if (rv == null) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                measure();
                if (!enabled || vis < 0.3f) return false;
                // while files are selected the right edge belongs to the rows (their ticks / the right-hand column), never to the thumb
                if (rv.getAdapter() instanceof FileAdapter && ((FileAdapter) rv.getAdapter()).selMode) return false;
                // only the thumb itself is grabbable (a wide strip used to swallow taps / long presses on the first files of the right-hand column in horizontal view)
                if (e.getX() < getWidth() - (Utils.isLand(getContext()) ? 22 : 36) * dp || e.getY() < thumbTop - 14 * dp || e.getY() > thumbTop + thumbH + 14 * dp) return false;
                dragging = true; dragPos = -1;
                rv.stopScroll();
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                removeCallbacks(hide); animVis(1f); animAct(1f); animGrow(1f);
                Utils.haptic(this, HapticFeedbackConstants.LONG_PRESS);
                
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                if (!dragging) return false;
                drag(e.getY());
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!dragging) return false;
                dragging = false; animGrow(0f);
                postDelayed(hide, 3000);
                return true;
        }
        return false;
    }

    private void drag(float y) {
        float room = trackH - thumbH;
        frac = room <= 0 ? 0f : Math.max(0f, Math.min(1f, (y - trackTop - thumbH / 2) / room));
        RecyclerView.LayoutManager lm = rv.getLayoutManager();
        RecyclerView.Adapter<?> ad = rv.getAdapter();
        if (lm instanceof LinearLayoutManager && ad != null && ad.getItemCount() > 0) {
            // scrollBy(huge) would create + bind every row it passes over (that was the lag): jump to the row directly
            int pos = Math.round(frac * (ad.getItemCount() - 1));
            if (pos != dragPos) { dragPos = pos; ((LinearLayoutManager) lm).scrollToPositionWithOffset(pos, 0); }
        } else {
            int range = rv.computeVerticalScrollRange(), extent = rv.computeVerticalScrollExtent();
            int delta = (int) (frac * (range - extent)) - rv.computeVerticalScrollOffset();
            if (delta != 0) rv.scrollBy(0, delta);
        }
        sizeNow();
        invalidate();
    }

    /** {big label, "n / total"} for the item at pos: nearest day header, else the letter / date / size the list is sorted by */
    static String[] describe(RecyclerView.Adapter<?> a, int pos) {
        if (a instanceof FileAdapter) {
            FileAdapter fa = (FileAdapter) a;
            if (pos >= fa.items.size()) return new String[]{"", ""};
            String lab = null; int n = 0;
            for (int i = pos; i >= 0; i--) { FileItem it = fa.items.get(i); if (it.header != null) { if (lab == null) lab = it.header; } else if (i <= pos) n++; }
            int total = fa.count();
            FileItem cur = fa.items.get(pos);
            if (cur.header != null) { n++; }
            if (lab == null) {
                int kind = fa.labelKind >= 0 ? fa.labelKind : (fa.sortHint < 0 ? 0 : fa.sortHint);
                lab = labelFor(cur, kind);
            }
            if (lab.contains(" • ")) lab = lab.substring(0, lab.indexOf(" • "));
            return new String[]{lab, Math.min(n, total) + " / " + total};
        }
        if (a instanceof HomeAdapter) {
            HomeAdapter ha = (HomeAdapter) a;
            String lab = "";
            for (int i = Math.min(pos, ha.items.size() - 1); i >= 0; i--) if (ha.items.get(i).type == HomeItem.HEADER) { lab = ha.items.get(i).title; break; }
            return new String[]{lab == null ? "" : lab, ""};
        }
        return new String[]{"", (pos + 1) + " / " + (a == null ? 0 : a.getItemCount())};
    }

    private static String labelFor(FileItem it, int kind) {
        if (kind == 1) return new java.text.SimpleDateFormat("MMM yyyy", Locale.getDefault()).format(new java.util.Date(it.date));
        if (kind == 2) return Utils.fmt(it.size);
        String n = it.name == null ? "" : it.name.trim();
        if (n.isEmpty()) return "#";
        char c = Character.toUpperCase(n.charAt(0));
        return Character.isLetter(c) ? String.valueOf(c) : "#";
    }

    // ---------------- draw ----------------
    @Override protected void onDraw(Canvas cv) {
        if (rv == null || !enabled || vis <= 0.01f) return;
        if (rv.getTranslationX() != 0f || rv.getAlpha() < 0.99f) return;   // while the page is sliding / fading
        float w = (6 + 2 * act + 4 * grow) * dp, mr = 8 * dp;
        float slide = (1f - vis) * 12 * dp;
        float right = getWidth() - mr + slide, left = right - w;
        thumb.setColor(ColorUtils.blendARGB(idleColor, activeColor, grow));
        thumb.setAlpha((int) (thumb.getAlpha() * Math.min(1f, vis * 1.2f)));
        r.set(left, thumbTop, right, thumbTop + thumbH);
        cv.drawRoundRect(r, w / 2, w / 2, thumb);
    }
}
