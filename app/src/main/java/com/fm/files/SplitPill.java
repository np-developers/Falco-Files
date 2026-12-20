package com.fm.files;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.LinearLayout;

/**
 * Video viewer, top right corner.
 *
 * Landscape: [rotate] [3 dots] are ONE capsule cut in two buttons (outer corners fully round, inner corners small, 2.5 dp gap).
 * The capsule is drawn here, behind the two (transparent) buttons. Touch = the pressed half EXPANDS (the other half gives way, so the
 * whole capsule keeps its width) and its inner corners round up.
 *
 * Portrait: nothing is drawn and nothing moves; the buttons have no background (plain icons), 3 dots at the right edge.
 */
public class SplitPill extends LinearLayout {
    private static final float INNER_DP = 6f;    // inner corner of a half at rest
    private static final float EXPAND_DP = 6f;   // the pressed half grows by this, the other one shrinks by this

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rf = new RectF();
    private final float[] rad = new float[8];
    private final float d;

    private View left, right;               // landscape order: left = rotate, right = 3 dots
    private boolean capsule, rightHidden, pressEnabled = true;
    private int fillColor = 0x66808080, layerColor = Color.WHITE;
    private float pl, pr;                   // press 0..1 of the left / right half
    private int baseL, baseR;               // width of the halves at rest (captured when a touch starts)
    private ValueAnimator anL, anR;

    public SplitPill(Context c) { this(c, null); }

    public SplitPill(Context c, AttributeSet a) {
        super(c, a);
        d = c.getResources().getDisplayMetrics().density;
        setWillNotDraw(false);   // a ViewGroup only draws behind its children when this is off
    }

    /**
     * @param land   landscape: [rotate][gap][3 dots] drawn as a split capsule. portrait: the same order, plain buttons with no background
     * @param fill   colour of the capsule (same as the tonal button)
     * @param layer  colour of the touch layer on the pressed half
     */
    public void configure(boolean land, View rotate, View gap, View more, int fill, int layer) {
        View a = rotate, b = more;   // both orientations: [rotate] [3 dots], the 3 dots at the right edge
        if (getChildCount() != 3 || getChildAt(0) != a || getChildAt(1) != gap || getChildAt(2) != b) {
            removeAllViews();
            addView(a); addView(gap); addView(b);
        }
        ViewGroup.LayoutParams lp = gap.getLayoutParams();
        int w = Math.round((land ? 2.5f : 3f) * d);   // landscape gap 2.5 dp, portrait keeps its 3 dp
        if (lp.width != w) { lp.width = w; gap.setLayoutParams(lp); }
        left = rotate; right = more;
        fillColor = fill; layerColor = layer;
        setCapsuleMode(land);
    }

    private void setCapsuleMode(boolean on) {
        capsule = on;
        if (!on) {
            cancel(anL); cancel(anR);
            pl = 0f; pr = 0f;
            restoreWidths();
        }
        invalidate();
    }

    /** the overlay capsule (3 dots opened) draws the right half itself: stop drawing it here */
    public void hideRight(boolean hide) {
        if (rightHidden == hide) return;
        rightHidden = hide;
        invalidate();
    }

    /** no touch-expand while the options capsule is open */
    public void setPressEnabled(boolean on) {
        pressEnabled = on;
        if (!on) { animateTo(true, 0f); animateTo(false, 0f); }
    }

    /** press of one half, from the button's touch listener */
    public void press(View b, boolean down) {
        if (!capsule || left == null || right == null) return;
        boolean isLeft = b == left;
        if (!isLeft && b != right) return;
        if (down) {
            if (!pressEnabled) return;
            if (pl == 0f && pr == 0f && left.getWidth() > 0 && right.getWidth() > 0) { baseL = left.getWidth(); baseR = right.getWidth(); }
            if (baseL == 0 || baseR == 0) return;
            animateTo(isLeft, 1f);
        } else {
            animateTo(isLeft, 0f);
        }
    }

    /** the unpressed width of a half (a touch can have made it wider / narrower) */
    public int restWidth(View b) {
        if (pl == 0f && pr == 0f) return b.getWidth();
        return b == left ? baseL : baseR;
    }

    /** how round the inner corners of the right half are right now: 0 = at rest, 1 = fully round (circle) */
    public float rightRound() { return Math.max(0f, Math.min(1f, pr)); }

    public float innerCorner() { return INNER_DP * d; }

    private void animateTo(final boolean isLeft, float to) {
        ValueAnimator old = isLeft ? anL : anR;
        float from = isLeft ? pl : pr;
        if (old != null && old.isRunning()) old.cancel();
        if (from == to) return;
        ValueAnimator a = ValueAnimator.ofFloat(from, to);
        boolean grow = to > from;
        a.setDuration(grow ? 170 : 220);
        a.setInterpolator(grow ? new OvershootInterpolator(1.6f) : new DecelerateInterpolator(1.6f));   // springs out, settles back
        a.addUpdateListener(v -> {
            float f = (Float) v.getAnimatedValue();
            if (isLeft) pl = f; else pr = f;
            apply();
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator an) {
                if (pl == 0f && pr == 0f) restoreWidths();
            }
        });
        if (isLeft) anL = a; else anR = a;
        a.start();
    }

    private void apply() {
        if (left == null || right == null || baseL == 0 || baseR == 0) return;
        int e = Math.round(EXPAND_DP * d);
        setW(left, baseL + Math.round(e * (pl - pr)));
        setW(right, baseR + Math.round(e * (pr - pl)));
        invalidate();
    }

    private void setW(View v, int w) {
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp != null && lp.width != w) { lp.width = w; v.setLayoutParams(lp); }
    }

    private void restoreWidths() {
        if (left != null) setW(left, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (right != null) setW(right, ViewGroup.LayoutParams.WRAP_CONTENT);
        invalidate();
    }

    private static void cancel(ValueAnimator a) { if (a != null && a.isRunning()) a.cancel(); }

    @Override protected void onDetachedFromWindow() {
        cancel(anL); cancel(anR);
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (!capsule) return;
        if (left != null) half(c, left, true, pl);
        if (right != null && !rightHidden) half(c, right, false, pr);
    }

    private void half(Canvas c, View b, boolean isLeft, float p) {
        if (b.getVisibility() != VISIBLE || b.getWidth() <= 0 || b.getHeight() <= 0) return;
        float r = b.getHeight() / 2f;                                  // outer corners: fully round
        float inner = INNER_DP * d;
        float in = Math.min(r, inner + (r - inner) * Math.max(0f, Math.min(1f, p)));   // inner corners: small at rest, round while pressed
        float tl = isLeft ? r : in, tr = isLeft ? in : r;              // (bottom corners are the same as the top ones)
        rad[0] = tl; rad[1] = tl; rad[2] = tr; rad[3] = tr; rad[4] = tr; rad[5] = tr; rad[6] = tl; rad[7] = tl;
        rf.set(b.getLeft(), b.getTop(), b.getRight(), b.getBottom());
        path.reset();
        path.addRoundRect(rf, rad, Path.Direction.CW);
        paint.setColor(fillColor);
        c.drawPath(path, paint);
        if (p > 0f) {                                                  // touch layer
            paint.setColor(layerColor);
            paint.setAlpha(Math.round(Math.min(1f, p) * 30));
            c.drawPath(path, paint);
        }
    }
}
