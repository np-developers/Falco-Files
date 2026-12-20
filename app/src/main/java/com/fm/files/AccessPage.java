package com.fm.files;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.content.res.ResourcesCompat;
import androidx.core.graphics.ColorUtils;
import android.view.ViewGroup;
import com.google.android.material.color.MaterialColors;

/**
 * The "Allow file access" page of the home screen (shown until All files access is granted).
 * Soft colour clouds + drifting shapes in the background (also under the status bar), an animated folder with files,
 * a big title, a short text and a pill button.
 *
 * Layout is done by hand (no LinearLayout, no weights, no nesting): every piece gets an exact position, the whole group is
 * centred in the free area between the top and the gesture bar, and the button can never be cut off.
 * The button has id R.id.grant (MainActivity attaches the click).
 */
public class AccessPage extends FrameLayout {
    private final boolean night;
    private final float d;
    private final int ink, inkVar, accent, accent2, accent3, onAccent;
    private final Typeface tfB, tfM;
    private final Backdrop backdrop;
    private final Art art;
    private final TextView title, desc, go;
    private final View[] pieces;
    private boolean shown, unclipped;
    private int botInset, lift, guardRuns;

    public AccessPage(Context c) { this(c, null); }

    public AccessPage(Context c, AttributeSet as) {
        super(c, as);
        d = c.getResources().getDisplayMetrics().density;
        night = Utils.isNight(c);
        ink = MaterialColors.getColor(c, com.google.android.material.R.attr.colorOnSurface, night ? Color.WHITE : 0xFF1B1B1B);
        inkVar = MaterialColors.getColor(c, com.google.android.material.R.attr.colorOnSurfaceVariant, ColorUtils.setAlphaComponent(ink, 170));
        accent = Utils.primary(c);
        accent2 = MaterialColors.getColor(c, com.google.android.material.R.attr.colorTertiary, 0xFFF2760F);
        accent3 = MaterialColors.getColor(c, com.google.android.material.R.attr.colorSecondary, 0xFF2E9E57);
        onAccent = ColorUtils.calculateLuminance(accent) > 0.40 ? 0xFF1B1B1B : Color.WHITE;
        Typeface fb = ResourcesCompat.getFont(c, R.font.rubik_bold), fm = ResourcesCompat.getFont(c, R.font.rubik_medium);
        tfB = fb != null ? fb : Typeface.DEFAULT_BOLD;
        tfM = fm != null ? fm : Typeface.DEFAULT;
        setClipChildren(false);
        setClipToPadding(false);

        backdrop = new Backdrop(c);
        addView(backdrop, new LayoutParams(-1, -1));

        art = new Art(c);
        art.setContentDescription("A folder with files");
        addView(art, new LayoutParams(-2, -2));

        // title: second line in the page colour
        title = new TextView(c);
        String ttl = "Allow\nfile access";
        android.text.SpannableString sp = new android.text.SpannableString(ttl);
        sp.setSpan(new android.text.style.ForegroundColorSpan(accent), ttl.indexOf('\n') + 1, ttl.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        title.setText(sp);
        title.setTextSize(30f);
        title.setTypeface(tfB);
        title.setTextColor(ink);
        title.setGravity(Gravity.CENTER);
        title.setLineSpacing(0f, 1.05f);
        title.setIncludeFontPadding(false);
        addView(title, new LayoutParams(-2, -2));

        desc = new TextView(c);
        desc.setText("Falco Files needs \u201CAll files access\u201D to show and manage the files on your phone.");
        desc.setTextSize(15.5f);
        desc.setTypeface(tfM);
        desc.setTextColor(inkVar);
        desc.setGravity(Gravity.CENTER);
        desc.setLineSpacing(0f, 1.18f);
        addView(desc, new LayoutParams(-2, -2));

        // button
        go = new TextView(c);
        go.setId(R.id.grant);
        go.setText("Allow access");
        go.setTextSize(16.5f);
        go.setTypeface(tfB);
        go.setGravity(Gravity.CENTER);
        go.setTextColor(onAccent);
        go.setPadding(dp(26), 0, dp(26), 0);
        GradientDrawable fill = new GradientDrawable();
        fill.setCornerRadius(dp(28));
        fill.setColor(accent);
        GradientDrawable mask = new GradientDrawable();
        mask.setCornerRadius(dp(28));
        mask.setColor(Color.WHITE);
        go.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), fill, mask));
        go.setClickable(true);
        go.setFocusable(true);
        go.setContentDescription("Allow access");
        addView(go, new LayoutParams(-2, -2));

        pieces = new View[]{art, title, desc, go};
    }

    private int dp(float v) { return Math.round(v * d); }

    // ---------------- layout by hand ----------------
    private int cw, th, dh, bh, artH, artW, gx, gy, tx, ty;   // measured sizes + positions (filled in onMeasure)
    private boolean land;

    @Override protected void onMeasure(int wSpec, int hSpec) {
        super.onMeasure(wSpec, hSpec);
        int w = getMeasuredWidth(), h = getMeasuredHeight();
        if (w <= 0 || h <= 0) return;
        land = w > h * 1.1f;
        int safeBot = dp(24) + botInset;
        int areaTop = dp(12), areaBot = h - safeBot;
        int free = Math.max(dp(200), areaBot - areaTop);
        int gap1 = dp(10), gap2 = dp(12), gap3 = dp(28);

        if (!land) {
            int side = Math.max(dp(26), (w - dp(440)) / 2);
            cw = w - 2 * side;
            measureTexts(cw);
            int textBlock = th + gap2 + dh + gap3 + bh;
            int want = Math.max(dp(110), Math.min(dp(240), Math.round(h * 0.28f)));
            artH = Math.max(dp(70), Math.min(want, free - textBlock - gap1));
            artW = cw;
            int group = artH + gap1 + textBlock;
            int y0 = areaTop + Math.max(0, (free - group) / 2) - lift;
            y0 = Math.max(dp(4), y0);
            gx = side; gy = y0;
            tx = side; ty = y0 + artH + gap1;
        } else {
            int half = (w - dp(52)) / 2;
            cw = Math.max(dp(200), half - dp(12));
            measureTexts(cw);
            int textBlock = th + gap2 + dh + gap3 + bh;
            artW = half;
            artH = Math.max(dp(70), free);
            gx = dp(26); gy = areaTop;
            tx = dp(26) + half + dp(12);
            ty = areaTop + Math.max(0, (free - textBlock) / 2) - lift;
            ty = Math.max(dp(4), ty);
        }
        art.measure(MeasureSpec.makeMeasureSpec(artW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(artH, MeasureSpec.EXACTLY));
    }

    private void measureTexts(int width) {
        int ex = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), un = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        title.measure(ex, un);
        desc.measure(ex, un);
        bh = dp(56);
        go.measure(ex, MeasureSpec.makeMeasureSpec(bh, MeasureSpec.EXACTLY));
        th = title.getMeasuredHeight();
        dh = desc.getMeasuredHeight();
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);   // places the backdrop
        if (getMeasuredWidth() <= 0 || cw <= 0) return;
        int gap2 = dp(12), gap3 = dp(28);
        art.layout(gx, gy, gx + artW, gy + artH);
        int y = ty;
        title.layout(tx, y, tx + cw, y + th);
        y += th + gap2;
        desc.layout(tx, y, tx + cw, y + dh);
        y += dh + gap3;
        go.layout(tx, y, tx + cw, y + bh);
        if (guardRuns < 4) post(this::guardClip);
    }

    /** safety: if some parent still cuts the bottom of the button, the group is lifted by exactly the cut part (a few tries) */
    private void guardClip() {
        try {
            if (!isShown() || go.getHeight() == 0) return;
            android.graphics.Rect vis = new android.graphics.Rect();
            if (!go.getGlobalVisibleRect(vis)) return;
            int cut = go.getHeight() - vis.height();
            if (cut > dp(1)) {
                guardRuns++;
                lift += cut + dp(10);
                requestLayout();
            }
        } catch (Throwable t) { Utils.log(t); }
    }

    /**
     * The status bar area gets no background of its own: the page (colour clouds + shapes) is drawn up under the status bar too.
     * Home pads its content by the status bar height, so the backdrop is moved up by that much and the parents stop clipping it.
     */
    private void bleed() {
        try {
            androidx.core.view.WindowInsetsCompat wi = androidx.core.view.ViewCompat.getRootWindowInsets(this);
            if (wi == null) return;
            androidx.core.graphics.Insets s = wi.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() | androidx.core.view.WindowInsetsCompat.Type.displayCutout());
            int top = s.top;
            if (s.bottom != botInset) { botInset = s.bottom; requestLayout(); }
            LayoutParams lp = (LayoutParams) backdrop.getLayoutParams();
            if (lp.topMargin != -top) { lp.topMargin = -top; backdrop.setLayoutParams(lp); }
            if (!unclipped && top > 0) {
                unclipped = true;
                androidx.viewpager2.widget.ViewPager2 tabPager = null;
                for (android.view.ViewParent p = getParent(); p instanceof ViewGroup; p = p.getParent()) {
                    ViewGroup g = (ViewGroup) p;
                    g.setClipChildren(false);
                    g.setClipToPadding(false);
                    if (g instanceof androidx.viewpager2.widget.ViewPager2) tabPager = (androidx.viewpager2.widget.ViewPager2) g;
                    if (g.getId() == android.R.id.content) break;
                }
                // The parents above no longer clip, so the tab pager drew its neighbour pages OVER the side rail (horizontal) and over each other.
                // The pager keeps the room above it for the backdrop (status bar bleed) but is cut at its left / right / bottom edge again.
                if (tabPager != null) {
                    final int bleedTop = top;
                    final androidx.viewpager2.widget.ViewPager2 vp = tabPager;
                    vp.setClipBounds(new android.graphics.Rect(0, -bleedTop, vp.getWidth(), vp.getHeight()));
                    vp.addOnLayoutChangeListener((x, l2, t2, r2, b2, ol, ot, or2, ob) -> x.setClipBounds(new android.graphics.Rect(0, -bleedTop, r2 - l2, b2 - t2)));
                }
            }
        } catch (Throwable t) { Utils.log(t); }
    }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); post(this::bleed); }

    /** each time the page comes up the pieces slide in one after the other */
    @Override protected void onVisibilityChanged(View changed, int vis) {
        super.onVisibilityChanged(changed, vis);
        if (changed != this) return;
        if (vis == VISIBLE) enter(); else shown = false;
    }

    private final Runnable startPieces = this::runPieces;

    private void enter() {
        if (shown) return;
        shown = true;
        final boolean anim = ValueAnimator.areAnimatorsEnabled();
        for (int i = 0; i < pieces.length; i++) {
            View v = pieces[i];
            v.animate().cancel();
            v.setAlpha(anim ? 0f : 1f);
            v.setTranslationY(anim ? dp(22) : 0f);
        }
        if (!anim) return;
        // the very first start is busy (window, tour, lists): begin only after two frames were really drawn, so the slide-in never skips or stutters
        removeCallbacks(startPieces);
        android.view.Choreographer ch = android.view.Choreographer.getInstance();
        ch.postFrameCallback(f1 -> ch.postFrameCallback(f2 -> post(startPieces)));
    }

    private void runPieces() {
        PathInterpolator ip = new PathInterpolator(0.2f, 0f, 0f, 1f);
        for (int i = 0; i < pieces.length; i++) {
            final View v = pieces[i];
            v.animate().alpha(1f).translationY(0f).setStartDelay(i * 70L).setDuration(520).setInterpolator(ip)
                    .withEndAction(() -> { v.setAlpha(1f); v.setTranslationY(0f); }).start();
        }
        // safety net: whatever happens (page hidden / shown again in the middle of the slide-in), every piece ends up fully visible
        removeCallbacks(showAll);
        postDelayed(showAll, 1400);
    }

    private final Runnable showAll = this::showAllNow;

    private void showAllNow() {
        for (int i = 0; i < pieces.length; i++) {
            View v = pieces[i];
            if (v.getAlpha() < 1f) { v.animate().cancel(); v.setAlpha(1f); v.setTranslationY(0f); }
        }
    }

    // ---------------- background: soft colour clouds and a few quiet shapes ----------------
    private final class Backdrop extends View {
        private final Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix m = new Matrix();
        private final RadialGradient cloud = new RadialGradient(0f, 0f, 1f, 0xFFFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP);
        private final Path sp = new Path();
        private final float[][] CFG = {{0.18f, 0.10f, 0.66f, 0}, {0.92f, 0.30f, 0.44f, 1}, {0.55f, 0.98f, 0.62f, 3}};
        private final float[] SPIN = {1f, 0f, 1f, 0f};
        private float drift;
        private ValueAnimator va;
        private final android.graphics.ColorFilter[] cf = new android.graphics.ColorFilter[3];
        private final Shader[] shp = new Shader[3];
        private float shW, shH;

        Backdrop(Context c) {
            super(c);
            float k = night ? 0.65f : 1f;
            int[] cc = {accent, accent2, accent3};
            float[] aa = {0.20f * k, 0.13f * k, 0.15f * k};
            for (int i = 0; i < 3; i++) cf[i] = new PorterDuffColorFilter(ColorUtils.setAlphaComponent(cc[i], Math.round(255f * aa[i])), PorterDuff.Mode.SRC_IN);
        }

        private int[] cols3() { return new int[]{accent, accent2, accent3}; }

        @Override public void onVisibilityAggregated(boolean visible) {
            super.onVisibilityAggregated(visible);
            if (visible && isAttachedToWindow()) run(); else stop();
        }
        @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); if (isShown()) run(); }
        @Override protected void onDetachedFromWindow() { stop(); super.onDetachedFromWindow(); }

        private void run() {
            if (va != null || !ValueAnimator.areAnimatorsEnabled()) return;
            va = ValueAnimator.ofFloat(0f, 1f);
            va.setDuration(18000);
            va.setRepeatCount(ValueAnimator.INFINITE);
            va.setInterpolator(new LinearInterpolator());
            va.addUpdateListener(a -> { drift = (Float) a.getAnimatedValue(); invalidate(); });
            va.start();
        }
        private void stop() { if (va != null) { va.cancel(); va = null; } }

        private void cloud(Canvas c, float x, float y, float rad, int idx) {
            m.reset();
            m.setScale(rad, rad);
            m.postTranslate(x, y);
            cloud.setLocalMatrix(m);
            bp.setShader(cloud);
            bp.setColorFilter(cf[idx]);
            c.drawCircle(x, y, rad, bp);
            bp.setShader(null);
            bp.setColorFilter(null);
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float dx = (float) Math.sin(2.0 * Math.PI * drift) * w * 0.03f, dy = (float) Math.cos(2.0 * Math.PI * drift) * h * 0.015f;
            bp.setStyle(Paint.Style.FILL);
            cloud(c, w * 0.95f + dx, h * 0.06f + dy, w * 0.85f, 0);
            cloud(c, w * 0.02f - dx, h * 0.60f - dy, w * 0.75f, 1);
            cloud(c, w * 0.98f - dx, h * 0.98f + dy, w * 0.65f, 2);
            if (shW != w || shH != h) {   // the three shape gradients are built once per size (around the origin), not on every frame
                shW = w; shH = h;
                for (int s = 0; s < 3; s++) {
                    float size = CFG[s][2] * Math.min(w, h * 0.75f) * 0.88f, al = night ? 0.11f : 0.12f;
                    shp[s] = new LinearGradient(-size / 2f, -size / 2f, size / 2f, size / 2f,
                            ColorUtils.setAlphaComponent(cols3()[s], Math.round(255f * al)), ColorUtils.setAlphaComponent(cols3()[s], Math.round(255f * al * 0.25f)), Shader.TileMode.CLAMP);
                }
            }
            for (int s = 0; s < 3; s++) {
                float[] A = CFG[s];
                float size = A[2] * Math.min(w, h * 0.75f) * 0.88f;
                float turn = 360f * drift * (s == 1 ? -1f : 1f) + s * 55f;
                float sway = 7f * (float) Math.sin(2.0 * Math.PI * (drift * 2f + s * 0.33f));
                float rot = SPIN[(int) A[3]] * turn + (1f - SPIN[(int) A[3]]) * sway;
                float bob = (float) Math.sin(2.0 * Math.PI * (drift * (s + 1) + s * 0.3f)) * w * 0.012f;
                float x0 = A[0] * w + bob, y0 = A[1] * h - bob;
                MShape.build(sp, 0f, 0f, size / 2f, rot, MShape.ALL[(int) A[3]]);
                bp.setShader(shp[s]);
                c.save();
                c.translate(x0, y0);
                c.drawPath(sp, bp);
                c.restore();
                bp.setShader(null);
            }
        }
    }

    // ---------------- the picture: a folder with files popping out of it ----------------
    private final class Art extends View {
        private static final float W0 = 320f, H0 = 220f;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Path path = new Path();
        private final int surf;
        private ValueAnimator va;
        private float t = 0f;       // 0..1, loops: the folder floats and the files sway (seamless)
        private float intro = 1f;   // 0..1 once, when the page comes up: the files pop out one after the other
        private long last;
        private float introMs;

        Art(Context c) {
            super(c);
            surf = Utils.surface(c);
            setWillNotDraw(false);
        }

        @Override public void onVisibilityAggregated(boolean visible) {
            super.onVisibilityAggregated(visible);
            if (visible && isAttachedToWindow()) run(); else stop();
        }
        @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); if (isShown()) run(); }
        @Override protected void onDetachedFromWindow() { stop(); super.onDetachedFromWindow(); }

        private void run() {
            if (va != null) return;
            if (!ValueAnimator.areAnimatorsEnabled()) { t = 0f; intro = 1f; invalidate(); return; }   // one finished frame
            intro = 0f;
            introMs = 0f;
            last = 0L;
            va = ValueAnimator.ofFloat(0f, 1f);
            va.setDuration(6400);
            va.setRepeatCount(ValueAnimator.INFINITE);
            va.setInterpolator(new LinearInterpolator());
            va.addUpdateListener(a -> {
                t = (Float) a.getAnimatedValue();
                long now = android.os.SystemClock.uptimeMillis();
                if (last != 0L) introMs += Math.min(24L, now - last);   // a stalled frame adds at most ~1.5 frames: the pop-out never jumps
                last = now;
                intro = Math.min(1f, introMs / 1500f);
                invalidate();
            });
            va.start();
        }
        private void stop() { if (va != null) { va.cancel(); va = null; } }

        private float seg(float v, float a, float b) { return Math.max(0f, Math.min(1f, (v - a) / (b - a))); }
        private float pop(float x) {   // overshoot, then settle
            if (x <= 0f) return 0f;
            if (x >= 1f) return 1f;
            float s = 1.70158f, q = x - 1f;
            return 1f + (s + 1f) * q * q * q + s * q * q;
        }
        private int al(int c, float a) { return ColorUtils.setAlphaComponent(c, Math.round(255f * Math.max(0f, Math.min(1f, a)))); }
        private void fill(Canvas c, float l, float tp, float rt, float bt, float rad, int col) {
            r.set(l, tp, rt, bt);
            p.setStyle(Paint.Style.FILL);
            p.setColor(col);
            c.drawRoundRect(r, rad, rad, p);
        }

        /** one file card: rounded sheet with a coloured header and two text lines, turned by rot degrees */
        private void card(Canvas c, float cx, float cy, float rot, float scale, int col) {
            if (scale <= 0.01f) return;
            c.save();
            c.translate(cx, cy);
            c.rotate(rot);
            c.scale(scale, scale);
            fill(c, -25f, -34f, 25f, 34f, 8f, night ? ColorUtils.blendARGB(surf, Color.WHITE, 0.14f) : Color.WHITE);
            fill(c, -25f, -34f, 25f, -16f, 8f, col);
            fill(c, -25f, -24f, 25f, -16f, 0f, col);
            fill(c, -16f, -6f, 16f, -2f, 2f, al(ink, 0.30f));
            fill(c, -16f, 6f, 8f, 10f, 2f, al(ink, 0.22f));
            fill(c, -16f, 18f, 12f, 22f, 2f, al(ink, 0.22f));
            c.restore();
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0f || h <= 0f) return;
            float sc = Math.min(w / W0, h / H0);   // one scale for both directions: the folder is never stretched
            c.save();
            c.translate((w - W0 * sc) / 2f, (h - H0 * sc) / 2f);
            c.scale(sc, sc);

            float bob = (float) Math.sin(2.0 * Math.PI * t) * 3f;

            // files popping out of the folder, one after the other, then swaying
            float f1 = pop(seg(intro, 0.00f, 0.45f)), f2 = pop(seg(intro, 0.15f, 0.60f)), f3 = pop(seg(intro, 0.30f, 0.75f));
            float sw = (float) Math.sin(2.0 * Math.PI * (t * 2f));
            card(c, 124f, 92f + bob - 24f * f1, -14f + 3f * sw, f1, accent3);
            card(c, 196f, 92f + bob - 24f * f3, 14f - 3f * sw, f3, accent2);
            card(c, 160f, 88f + bob - 34f * f2, 2f * sw, f2, accent);

            // the folder (140 x 108, about 4 : 3 like a real folder icon): back panel with its tab, a lighter front panel
            float L = 90f, R = 230f, fy = 94f + bob, B = fy + 108f;
            int back = ColorUtils.blendARGB(accent, Color.BLACK, night ? 0.18f : 0.12f);
            path.reset();
            path.moveTo(L, fy + 12f);
            path.quadTo(L, fy, L + 12f, fy);
            path.lineTo(L + 40f, fy);
            path.quadTo(L + 48f, fy, L + 53f, fy + 8f);
            path.lineTo(L + 59f, fy + 16f);
            path.lineTo(R - 12f, fy + 16f);
            path.quadTo(R, fy + 16f, R, fy + 28f);
            path.lineTo(R, B - 14f);
            path.quadTo(R, B, R - 14f, B);
            path.lineTo(L + 14f, B);
            path.quadTo(L, B, L, B - 14f);
            path.close();
            p.setStyle(Paint.Style.FILL);
            p.setColor(back);
            c.drawPath(path, p);
            p.setShader(new LinearGradient(0f, fy + 34f, 0f, B, ColorUtils.blendARGB(accent, Color.WHITE, 0.14f), accent, Shader.TileMode.CLAMP));
            r.set(L, fy + 34f, R, B);
            c.drawRoundRect(r, 14f, 14f, p);
            p.setShader(null);
            fill(c, L + 12f, fy + 40f, R - 12f, fy + 42.5f, 1.2f, al(Color.WHITE, 0.30f));   // light edge along the top
            c.restore();
        }
    }
}
