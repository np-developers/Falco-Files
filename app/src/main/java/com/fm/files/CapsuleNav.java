package com.fm.files;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.content.res.ResourcesCompat;
import androidx.core.graphics.ColorUtils;
import com.google.android.material.color.MaterialColors;
import java.util.ArrayList;
import java.util.List;

/** Floating pill navigation: only the active tab shows its name, which slides out from behind the icon. Driven by the pager's scroll. */
public class CapsuleNav extends LinearLayout implements NavBar {
    public interface Listener { void onTab(int i); }

    private static class Tab {
        LinearLayout root; ImageView icon, iconFill; FrameLayout ih; boolean twin; FrameLayout clip; TextView label; GradientDrawable bg; int full;
        int lastW = -1, lastA = -1, lastTint; boolean tinted;   // what was drawn last: a frame in which nothing visible changes does no work at all
    }

    private final List<Tab> tabs = new ArrayList<>();
    private Listener listener;
    private int offColor, onColor;
    private final float dp;

    public CapsuleNav(Context c) { this(c, null); }
    public CapsuleNav(Context c, AttributeSet a) {
        super(c, a);
        dp = c.getResources().getDisplayMetrics().density;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        int p = (int) (6 * dp);
        setPadding(p, p, p, p);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(100 * dp);
        g.setColor(barColor(c));
        setBackground(g);
        setElevation(3 * dp);
        if (android.os.Build.VERSION.SDK_INT >= 28) {   // soft, light shadow (not the heavy default one)
            setOutlineAmbientShadowColor(0x33000000);
            setOutlineSpotShadowColor(0x33000000);
        }
        offColor = MaterialColors.getColor(c, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF444444);
        onColor = NavPalette.onActive(c);
    }

    /** the capsule / search button colour: the theme's primary container (a real Material colour, clearly visible against the page) */
    static int barColor(Context c) { return NavPalette.bar(c); }
    static int iconOnBar(Context c) { return NavPalette.searchIcon(c); }   // the search icon is not themed

    @Override public void setup(String[] names, int[] icons, Listener l) {
        listener = l;
        removeAllViews(); tabs.clear();
        int pill = NavPalette.active(getContext());
        Typeface tf = ResourcesCompat.getFont(getContext(), R.font.rubik_bold);
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            Tab t = new Tab();
            t.root = new LinearLayout(getContext());
            t.root.setOrientation(HORIZONTAL);
            t.root.setGravity(Gravity.CENTER_VERTICAL);
            t.root.setPadding((int) (14 * dp), 0, (int) (14 * dp), 0);
            t.bg = new GradientDrawable();
            t.bg.setCornerRadius(100 * dp);
            t.bg.setColor(pill);
            t.bg.setAlpha(0);
            t.root.setBackground(t.bg);
            t.icon = new ImageView(getContext());
            t.icon.setImageResource(icons[i]);
            int fill = NavIcons.filled(icons[i]);
            t.twin = fill != icons[i];
            if (t.twin) {   // outline icon + filled icon on top: the filled one fades in while the page is open
                t.ih = new FrameLayout(getContext());
                t.ih.addView(t.icon, new FrameLayout.LayoutParams(-1, -1));
                t.iconFill = new ImageView(getContext());
                t.iconFill.setImageResource(fill);
                t.iconFill.setAlpha(0f);
                t.ih.addView(t.iconFill, new FrameLayout.LayoutParams(-1, -1));
                t.root.addView(t.ih, new LayoutParams((int) (24 * dp), (int) (24 * dp)));
            } else t.root.addView(t.icon, new LayoutParams((int) (24 * dp), (int) (24 * dp)));
            t.clip = new FrameLayout(getContext());
            t.clip.setClipChildren(true);
            t.label = new TextView(getContext());
            t.label.setText(names[i]);
            t.label.setTextSize(14);
            t.label.setTypeface(tf);
            t.label.setMaxLines(1);
            t.label.setTextColor(onColor);
            t.label.setPadding((int) (8 * dp), 0, 0, 0);
            t.full = (int) (t.label.getPaint().measureText(names[i]) + 8 * dp + 2);
            t.clip.addView(t.label, new FrameLayout.LayoutParams(t.full, -2, Gravity.CENTER_VERTICAL));
            t.root.addView(t.clip, new LayoutParams(0, -2));
            t.root.setOnClickListener(v -> { if (listener != null) listener.onTab(idx); });
            t.root.setContentDescription(names[i]);
            addView(t.root, new LayoutParams(-2, (int) (48 * dp)));
            tabs.add(t);
        }
        setProgress(0, 0f);
    }

    /** pager scroll: tab[position] fades out as tab[position+1] fades in */
    @Override public void setProgress(int position, float offset) {
        for (int i = 0; i < tabs.size(); i++) {
            float f = i == position ? 1f - offset : (i == position + 1 ? offset : 0f);
            apply(tabs.get(i), f);
        }
    }

    /** tab 'from' fades out while tab 'to' fades in (p 0..1): used when the pager jumps over a page */
    @Override public void setFractions(int from, int to, float p) {
        for (int i = 0; i < tabs.size(); i++) apply(tabs.get(i), i == from ? 1f - p : (i == to ? p : 0f));
    }

    private void apply(Tab t, float f) {
        f = Math.max(0f, Math.min(1f, f));
        int w = (int) (t.full * f);
        int a = (int) (255 * f);
        // called for every tab on every frame of a swipe: a tab that did not change (the ones far from the finger) costs nothing -
        // no layout, no repaint and no new colour object
        if (w == t.lastW && a == t.lastA) return;
        t.lastW = w; t.lastA = a;
        LayoutParams lp = (LayoutParams) t.clip.getLayoutParams();
        if (lp.width != w) { lp.width = w; t.clip.setLayoutParams(lp); }
        t.label.setTranslationX(-(1f - f) * t.full);   // comes out from behind the icon
        t.label.setAlpha(f);
        t.bg.setAlpha(a);
        int col = ColorUtils.blendARGB(offColor, onColor, f);
        if (!t.tinted || col != t.lastTint) {
            t.tinted = true; t.lastTint = col;
            android.content.res.ColorStateList tint = android.content.res.ColorStateList.valueOf(col);
            t.icon.setImageTintList(tint);
            if (t.twin) t.iconFill.setImageTintList(tint);
        }
        if (t.twin) { t.iconFill.setAlpha(f); t.icon.setAlpha(1f - f); }
    }
}
