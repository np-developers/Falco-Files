package com.fm.files;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import com.google.android.material.color.MaterialColors;

/**
 * The wave when the phone is turned (portrait <-> landscape): a soft ring runs out from the centre of the screen
 * and the new layout blooms in behind it - like the ripple of the Android 16 play / pause button.
 * Only canvas drawing + alpha / scale of the content: no layout work while it plays.
 */
final class WaveView extends View {
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int color;
    private float t;   // 0..1
    private float maxR;

    private WaveView(Context c) {
        super(c);
        color = MaterialColors.getColor(c, androidx.appcompat.R.attr.colorPrimary, 0xFF3070D0);
        setClickable(false); setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        maxR = (float) Math.hypot(w, h) / 2f * 1.08f;
    }

    @Override protected void onDraw(Canvas c) {
        if (t <= 0f || t >= 1f || maxR <= 0f) return;
        try {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float r = Math.max(2f, maxR * t), band = Math.min(getWidth(), getHeight()) * 0.22f;
            float a = (1f - t) * (1f - t);   // the wave thins out as it runs away
            int c0 = androidx.core.graphics.ColorUtils.setAlphaComponent(color, 0);
            int c1 = androidx.core.graphics.ColorUtils.setAlphaComponent(color, Math.round(70 * a));
            float inner = Math.min(0.9f, Math.max(0.01f, (r - band) / r));
            float mid = inner + (0.98f - inner) * 0.6f;   // always inner < mid < 1: the gradient stops are strictly increasing
            ring.setShader(new RadialGradient(cx, cy, r, new int[]{c0, c0, c1, c0}, new float[]{0f, inner, mid, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, r, ring);
        } catch (Throwable ignored) { /* the wave is decoration: it must never take the app down */ }
    }

    /** plays the wave over the activity's content; the content itself blooms in (a little smaller + transparent -> normal) */
    static void play(final android.app.Activity a) {
        final ViewGroup content = a.findViewById(android.R.id.content);
        if (content == null || content.getChildCount() == 0) return;
        final View body = content.getChildAt(0);
        final WaveView w = new WaveView(a);
        content.addView(w, new FrameLayout.LayoutParams(-1, -1));
        body.setAlpha(0f); body.setScaleX(.94f); body.setScaleY(.94f);
        ValueAnimator va = ValueAnimator.ofFloat(0f, 1f);
        va.setDuration(620);
        va.setInterpolator(Motion.SOFT);
        va.addUpdateListener(x -> {
            float f = (Float) x.getAnimatedValue();
            w.t = f; w.invalidate();
            float k = Math.min(1f, Math.max(0f, (f - .08f) / .6f));
            body.setAlpha(k); body.setScaleX(.94f + .06f * k); body.setScaleY(.94f + .06f * k);
        });
        va.addListener(new android.animation.AnimatorListenerAdapter() {
            private void end() { body.setAlpha(1f); body.setScaleX(1f); body.setScaleY(1f); content.removeView(w); }
            @Override public void onAnimationEnd(android.animation.Animator an) { end(); }
            @Override public void onAnimationCancel(android.animation.Animator an) { end(); }
        });
        va.start();
    }
}
