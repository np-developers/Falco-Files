package com.fm.files;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import androidx.core.graphics.ColorUtils;
import com.google.android.material.color.MaterialColors;
import java.util.ArrayList;
import java.util.List;

/** Classic bottom bar (Gmail style): full width, the icon sits in a soft pill that fills when the page is open, the name is written underneath. Bar height = 6 + 32 + 4 + 16 + 6 = 64 dp (Play Store's).
 *  Animates like the Play Store bar (Material 3): on a tap the new pill widens out of the icon while the old one shrinks away, the icon turns filled and the name changes colour at once, 
 *  No bounce. The selection follows the tap immediately, not the page slide; while swiping it switches when the page passes half way.
 *  Everything animated is a plain alpha / scale of a view (ViewPropertyAnimator = runs on the render thread), so it keeps running smoothly even while the page slide is busy on the main thread. */
public class ClassicNav extends LinearLayout implements NavBar {
    private static final int OPEN_MS = 250, CLOSE_MS = 150;
    private static final float PILL_FROM = 0.4f;   // the pill starts at 40% of its width

    private static class Tab {
        LinearLayout root; View pill; ImageView iconOff, iconOn; android.widget.TextView labelOff, labelOn;
    }

    private final List<Tab> tabs = new ArrayList<>();
    private CapsuleNav.Listener listener;
    private final int offColor, onColor, pillColor;
    private final float dp;
    private final android.view.animation.Interpolator ease = new android.view.animation.PathInterpolator(0.4f, 0f, 0.2f, 1f);
    private int sel = -1;      // the open tab
    private int forced = -1;   // a tap has chosen this tab: the page is still sliding there, the slide must not move the selection back
    private final Runnable unforce = () -> forced = -1;

    public ClassicNav(Context c) { this(c, null); }
    public ClassicNav(Context c, AttributeSet a) {
        super(c, a);
        dp = c.getResources().getDisplayMetrics().density;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setBackgroundColor(NavPalette.bar(c));
        setElevation(0f);
        offColor = MaterialColors.getColor(c, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF444444);
        onColor = NavPalette.onActive(c);
        pillColor = NavPalette.active(c);
    }

    private ImageView icon(int res, int color) {
        ImageView v = new ImageView(getContext());
        v.setImageResource(res);
        v.setImageTintList(android.content.res.ColorStateList.valueOf(color));
        return v;
    }

    private android.widget.TextView label(String name, int color) {
        android.widget.TextView l = new android.widget.TextView(getContext());
        l.setText(name);
        l.setTextSize(12);
        l.setTextColor(color);
        l.setSingleLine(true);
        l.setEllipsize(android.text.TextUtils.TruncateAt.END);
        l.setGravity(Gravity.CENTER);
        l.setTypeface(getResources().getFont(R.font.rubik_medium));
        return l;
    }

    @Override public void setup(String[] names, int[] icons, CapsuleNav.Listener l) {
        listener = l;
        removeAllViews(); tabs.clear(); sel = -1; forced = -1; removeCallbacks(unforce);
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            Tab t = new Tab();
            t.root = new LinearLayout(getContext());
            t.root.setOrientation(VERTICAL);
            t.root.setGravity(Gravity.CENTER_HORIZONTAL);
            t.root.setPadding(0, (int) (6 * dp), 0, (int) (6 * dp));   // 6 + 32 + 4 + 16 + 6 = 64 dp, the height of the Play Store bar
            t.root.setClickable(true);
            t.root.setFocusable(true);
            t.root.setContentDescription(names[i]);
            FrameLayout holder = new FrameLayout(getContext());
            t.pill = new View(getContext());
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(100 * dp);
            bg.setColor(pillColor);
            t.pill.setBackground(bg);
            holder.addView(t.pill, new FrameLayout.LayoutParams((int) (64 * dp), (int) (32 * dp), Gravity.CENTER));
            // two icons on top of each other: the closed one (outline, grey) and the open one (filled where there is a filled twin, accent colour)
            t.iconOff = icon(icons[i], offColor);
            t.iconOn = icon(NavIcons.filled(icons[i]), onColor);
            holder.addView(t.iconOff, new FrameLayout.LayoutParams((int) (24 * dp), (int) (24 * dp), Gravity.CENTER));
            holder.addView(t.iconOn, new FrameLayout.LayoutParams((int) (24 * dp), (int) (24 * dp), Gravity.CENTER));
            t.root.addView(holder, new LayoutParams((int) (64 * dp), (int) (32 * dp)));
            // the name: grey one and accent one on top of each other, cross-fading
            FrameLayout names2 = new FrameLayout(getContext());
            t.labelOff = label(names[i], offColor);
            t.labelOn = label(names[i], onColor);
            names2.addView(t.labelOff, new FrameLayout.LayoutParams(-1, -1));
            names2.addView(t.labelOn, new FrameLayout.LayoutParams(-1, -1));
            LayoutParams ll = new LayoutParams(-1, (int) (16 * dp));
            ll.topMargin = (int) (4 * dp);
            t.root.addView(names2, ll);
            t.root.setOnClickListener(v -> { if (listener != null) listener.onTab(idx); });
            addView(t.root, new LayoutParams(0, -2, 1f));
            tabs.add(t);
            show(t, false, false);
        }
        setProgress(0, 0f);
    }

    /** a tap: the tab opens at once while the page is still sliding to it */
    @Override public void select(int idx) {
        if (idx < 0 || idx >= tabs.size()) return;
        forced = idx;
        removeCallbacks(unforce);
        postDelayed(unforce, 800);   // safety: the selection is never held longer than the slide can take
        choose(idx, sel >= 0);
    }

    /** pager scroll (swipe / settling): the tab opens when the page has passed half way */
    @Override public void setProgress(int position, float offset) {
        if (forced >= 0) {   // a tap already chose the tab; free the selection when the slide has arrived
            if (position == forced && offset < 0.001f) { forced = -1; removeCallbacks(unforce); }
            return;
        }
        choose(offset >= 0.5f ? Math.min(position + 1, tabs.size() - 1) : position, sel >= 0);
    }

    @Override public void setFractions(int from, int to, float p) {
        if (forced >= 0) return;
        choose(p >= 0.5f ? to : from, sel >= 0);
    }

    private void choose(int idx, boolean animate) {
        if (idx == sel) return;
        int old = sel;
        sel = idx;
        for (int i = 0; i < tabs.size(); i++) {
            if (i == idx) show(tabs.get(i), true, animate);
            else if (i == old || !animate) show(tabs.get(i), false, animate);
        }
    }

    /** opens (on) or closes one tab. Only the new pill is animated (it widens out of the icon); the old pill, the icons and the names switch at once */
    private void show(Tab t, boolean on, boolean animate) {
        fade(t.pill, on ? 1f : 0f, on ? 1f : PILL_FROM, animate && on, on);
        fade(t.iconOn, on ? 1f : 0f, 1f, false, on);
        fade(t.iconOff, on ? 0f : 1f, 1f, false, on);
        fade(t.labelOn, on ? 1f : 0f, 1f, false, on);
        fade(t.labelOff, on ? 0f : 1f, 1f, false, on);
    }

    private void fade(View v, float alpha, float scaleX, boolean animate, boolean opening) {
        v.animate().cancel();
        if (!animate) { v.setAlpha(alpha); v.setScaleX(scaleX); return; }
        v.animate().alpha(alpha).scaleX(scaleX).setDuration(opening ? OPEN_MS : CLOSE_MS).setInterpolator(ease).start();
    }
}
