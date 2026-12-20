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

/** Horizontal (landscape) navigation: a slim rail on the left, icons only (no text), like the Windows Explorer navigation pane. Driven by the pager like the other bars. */
public class RailNav extends LinearLayout implements NavBar {
    private static class Tab { FrameLayout root; View pill; ImageView icon; GradientDrawable bg; int lastA = -1; }   // lastA: last drawn step (0..255), an unchanged tab does no work

    private final List<Tab> tabs = new ArrayList<>();
    private CapsuleNav.Listener listener;
    private final int offColor, onColor, pillColor;
    private final float dp;

    public RailNav(Context c) { this(c, null); }
    public RailNav(Context c, AttributeSet a) {
        super(c, a);
        dp = c.getResources().getDisplayMetrics().density;
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_HORIZONTAL);
        setPadding(0, (int) (10 * dp), 0, (int) (10 * dp));
        setBackgroundColor(NavPalette.bar(c));
        offColor = MaterialColors.getColor(c, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF444444);
        onColor = NavPalette.onActive(c);
        pillColor = NavPalette.active(c);
    }

    @Override public void setup(String[] names, int[] icons, CapsuleNav.Listener l) {
        listener = l;
        removeAllViews(); tabs.clear();
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            Tab t = new Tab();
            t.root = new FrameLayout(getContext());
            t.root.setClickable(true); t.root.setFocusable(true);
            t.root.setContentDescription(names[i]);   // no visible text, but TalkBack still reads the name
            t.pill = new View(getContext());
            t.bg = new GradientDrawable();
            t.bg.setCornerRadius(100 * dp);
            t.bg.setColor(pillColor);
            t.bg.setAlpha(0);
            t.pill.setBackground(t.bg);
            t.root.addView(t.pill, new FrameLayout.LayoutParams((int) (44 * dp), (int) (36 * dp), Gravity.CENTER));
            t.icon = new ImageView(getContext());
            t.icon.setImageResource(icons[i]);
            t.root.addView(t.icon, new FrameLayout.LayoutParams((int) (22 * dp), (int) (22 * dp), Gravity.CENTER));
            t.root.setOnClickListener(v -> { if (listener != null) listener.onTab(idx); });
            LayoutParams lp = new LayoutParams((int) (56 * dp), (int) (48 * dp));
            lp.bottomMargin = (int) (4 * dp);
            addView(t.root, lp);
            tabs.add(t);
        }
        setProgress(0, 0f);
    }

    @Override public void setProgress(int position, float offset) {
        for (int i = 0; i < tabs.size(); i++) apply(tabs.get(i), i == position ? 1f - offset : (i == position + 1 ? offset : 0f));
    }

    @Override public void setFractions(int from, int to, float p) {
        for (int i = 0; i < tabs.size(); i++) apply(tabs.get(i), i == from ? 1f - p : (i == to ? p : 0f));
    }

    private void apply(Tab t, float f) {
        f = Math.max(0f, Math.min(1f, f));
        int a = (int) (255 * f);
        if (a == t.lastA) return;   // the tabs far from the finger do not change: no repaint, no new colour object
        t.lastA = a;
        t.bg.setAlpha(a);
        t.pill.setScaleX(0.5f + 0.5f * f);
        t.icon.setImageTintList(android.content.res.ColorStateList.valueOf(ColorUtils.blendARGB(offColor, onColor, f)));
    }
}
