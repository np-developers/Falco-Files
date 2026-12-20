package com.fm.files;

import android.app.Activity;
import android.os.Build;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AbsListView;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import androidx.core.view.WindowCompat;
import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/**
 * Google Play needs targetSdk 35 / 36. From Android 15 such an app is always edge-to-edge: the window runs UNDER the status bar and the navigation bar,
 * the system ignores setStatusBarColor / setNavigationBarColor, and nobody pads the content any more (the toolbar would sit under the clock).
 * This keeps every screen exactly as it looked before: the content is padded by the bars, and two thin views paint the bar areas with the colour the
 * screen asked for with setStatusBarColor / setNavigationBarColor (also while that colour animates: it is read again on every frame).
 * Gesture navigation: nothing is painted under the gesture bar (same as Home) - the lists run behind it and the bottom selection bar's colour reaches the very
 * bottom edge. Buttons and other bottom controls keep their place above the gesture bar. 3-button navigation stays as before.
 * Screens that handle their insets themselves (Home, the media viewer, the PIN screen with fitsSystemWindows, the see-through helper screens) are left alone.
 */
final class EdgeFix {
    private EdgeFix() { }

    static void install(final Activity a) {
        if (Build.VERSION.SDK_INT < 29) return;   // no gesture navigation before Android 10: the system lays the content out between the bars by itself
        if (a instanceof MainActivity || a instanceof MediaViewerActivity || a instanceof SafePinActivity || a instanceof TourActivity
                || a instanceof ShortcutPickActivity || a instanceof ShortcutOpenActivity || a instanceof PickActivity) return;
        try {
            final Window w = a.getWindow();
            final ViewGroup content = a.findViewById(android.R.id.content);
            if (content == null || !(w.getDecorView() instanceof ViewGroup)) return;
            final ViewGroup decor = (ViewGroup) w.getDecorView();
            if (Build.VERSION.SDK_INT < 35) WindowCompat.setDecorFitsSystemWindows(w, false);   // Android 10-14: same edge-to-edge window that Android 15+ gives by itself (Home does this too)
            final State st = new State();
            final Runnable sync = () -> { try { syncExtend(a, content, st); } catch (Throwable t) { Utils.log(t); } };
            final View top = new View(a), bottom = new View(a);
            decor.addView(top, new FrameLayout.LayoutParams(-1, 0, Gravity.TOP));
            decor.addView(bottom, new FrameLayout.LayoutParams(-1, 0, Gravity.BOTTOM));
            // horizontal: the heading's colour (the status bar colour, also while "N selected" animates it) reaches the left screen edge too - the cut-out / bar strip on the left was left empty
            final View head = Utils.isLand(a) && (a instanceof BrowserActivity || a instanceof SearchActivity || a instanceof FileViewerActivity) ? (a.findViewById(R.id.toolbar) != null ? a.findViewById(R.id.toolbar) : a.findViewById(R.id.top)) : null;
            final View left = head != null ? new View(a) : null;
            if (left != null) decor.addView(left, new FrameLayout.LayoutParams(0, 0, Gravity.TOP | Gravity.START));
            ViewCompat.setOnApplyWindowInsetsListener(content, (v, insets) -> {
                Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
                Insets tap = insets.getInsets(WindowInsetsCompat.Type.tappableElement());
                boolean gesture = bars.bottom > 0 && tap.bottom == 0;   // gesture bar: nothing to tap down there
                int b = bars.bottom;
                // a screen that resizes for the keyboard (adjustResize) keeps its content above the keyboard; the others let the keyboard cover them, as before
                boolean resize = (w.getAttributes().softInputMode & WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST) == WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
                int ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
                if (resize) b = Math.max(b, ime);
                int tp = Math.max(bars.top, Utils.topGap(a));   // status bar hidden in horizontal: a small gap instead
                v.setPadding(bars.left, tp, bars.right, b);
                setH(top, tp);
                st.left = bars.left; st.top = tp;
                setH(bottom, gesture ? 0 : bars.bottom);   // gesture bar: no solid strip under it
                if (st.gesture != gesture) { st.gesture = gesture; w.setNavigationBarContrastEnforced(!gesture); }
                int ni = gesture && !(resize && ime > bars.bottom) ? bars.bottom : 0;
                if (st.inset != ni) { st.inset = ni; decor.post(sync); }
                return WindowInsetsCompat.CONSUMED;
            });
            // the bar colours: whatever the screen last set (and animates) with setStatusBarColor / setNavigationBarColor
            decor.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                int ts = 1, bs = 1;
                @Override public boolean onPreDraw() {
                    if (Build.VERSION.SDK_INT < 35 && st.gesture && w.getNavigationBarColor() != Color.TRANSPARENT) w.setNavigationBarColor(Color.TRANSPARENT);   // Android 10-14: see-through gesture bar
                    int t = w.getStatusBarColor(), n = w.getNavigationBarColor();
                    if (t != ts) { ts = t; top.setBackgroundColor(t); if (left != null) left.setBackgroundColor(t); }
                    if (left != null) {
                        ViewGroup.LayoutParams lp = left.getLayoutParams();
                        int hw = st.left, hh = st.top + head.getHeight();
                        if (lp != null && (lp.width != hw || lp.height != hh)) { lp.width = hw; lp.height = hh; left.setLayoutParams(lp); }
                    }
                    if (n != bs) { bs = n; bottom.setBackgroundColor(n); }
                    return true;
                }
            });
            decor.getViewTreeObserver().addOnGlobalLayoutListener(sync::run);   // lists / the selection bar that reach the bottom run behind the gesture bar
            content.requestApplyInsets();
        } catch (Throwable t) { Utils.log(t); }
    }

    private static final class State { int inset, left, top; boolean gesture, everApplied; }

    private static int tag(View v, int id) { Object o = v.getTag(id); return o instanceof Integer ? (Integer) o : 0; }

    /**
     * Gesture navigation: the content stays padded (buttons keep clear of the gesture bar), but a vertical list or the bottom selection bar that ends exactly at the
     * padded bottom edge is stretched down into the padding (negative bottom margin) and gets the same amount of bottom padding. So the list scrolls behind the
     * gesture bar, and the selection bar's colour reaches the screen's bottom edge while its buttons stay where they were.
     */
    private static void syncExtend(Activity a, ViewGroup content, State st) {
        if (st.inset == 0 && !st.everApplied) return;
        int[] cl = new int[2];
        content.getLocationInWindow(cl);
        int physical = cl[1] + content.getHeight();
        int padded = physical - content.getPaddingBottom();
        int tol = Math.max(2, Math.round(2 * a.getResources().getDisplayMetrics().density));
        for (int i = 0; i < content.getChildCount(); i++) walk(content.getChildAt(i), content, st, physical, padded, tol);
    }

    private static boolean verticalScroller(View v) {
        if (v instanceof ScrollView || v instanceof NestedScrollView || v instanceof AbsListView) return true;
        if (v instanceof RecyclerView) {
            RecyclerView.LayoutManager lm = ((RecyclerView) v).getLayoutManager();
            return lm != null && lm.canScrollVertically();
        }
        return false;
    }

    private static void walk(View v, ViewGroup content, State st, int physical, int padded, int tol) {
        if (v.getVisibility() == View.GONE) return;
        boolean bar = v.getId() == R.id.sel_bar, pager = v instanceof ViewPager2;
        if (bar || pager || verticalScroller(v)) {
            if (v.getHeight() <= 0) return;   // not laid out yet
            int[] l = new int[2];
            v.getLocationInWindow(l);
            int m = tag(v, R.id.fm_ext_margin), p = tag(v, R.id.fm_ext_pad);
            int intrinsic = l[1] + v.getHeight() - Math.round(v.getTranslationY()) - m;   // where the view ends without our stretch (and without a slide animation)
            int tm = 0, tp = 0;
            if (st.inset > 0) {
                if (intrinsic >= physical - tol) { if (!bar && !pager) tp = st.inset; }      // a parent already reaches the very bottom: only keep the last row clear
                else if (intrinsic >= padded - tol) { tm = st.inset; tp = pager ? 0 : st.inset; }   // ends at the padded edge: stretch it under the gesture bar
            }
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            boolean canStretch = lp instanceof ViewGroup.MarginLayoutParams && !(v.getParent() instanceof RecyclerView);
            if (!canStretch) { tm = 0; if (intrinsic < physical - tol) tp = 0; }
            if (tm != m && canStretch) {
                ((ViewGroup.MarginLayoutParams) lp).bottomMargin += m - tm;
                v.setLayoutParams(lp);
                tag(v, R.id.fm_ext_margin, tm);
                if (tm > 0) { noClip(v, content); st.everApplied = true; }
            }
            // the parents no longer clip (noClip), so EVERY list / pager of the screen clips itself to its own bounds for as long as the screen lives:
            // its rows must never draw over the heading, the path or the "N items in total" row above it. (Before, the clip was dropped again when the
            // list stopped reaching the gesture bar - e.g. when the selection bar came up - while the parents stayed unclipped: a scrolled first row then
            // covered "N items in total".)
            if (!bar && st.everApplied) {
                v.setClipBounds(new android.graphics.Rect(0, 0, v.getWidth(), v.getHeight()));
                if (v.getTag(R.id.fm_ext_clip) == null) {
                    v.setTag(R.id.fm_ext_clip, Boolean.TRUE);
                    v.addOnLayoutChangeListener((x, l2, t2, r2, b2, ol, ot, or, ob) -> x.setClipBounds(new android.graphics.Rect(0, 0, r2 - l2, b2 - t2)));
                }
            }
            View padView = bar ? v.findViewById(R.id.sel_row) : v;
            if (padView != null && tp != p) {
                padView.setPadding(padView.getPaddingLeft(), padView.getPaddingTop(), padView.getPaddingRight(), padView.getPaddingBottom() + tp - p);
                if (!bar && tp > 0 && v instanceof ViewGroup && ((ViewGroup) v).getClipToPadding() && v.getPaddingTop() == 0) ((ViewGroup) v).setClipToPadding(false);
                tag(v, R.id.fm_ext_pad, tp);
                if (tp > 0) st.everApplied = true;
            }
            if (!pager) return;   // a list / the bar: nothing of ours inside
        }
        if (v instanceof ViewGroup) {
            if (v instanceof RecyclerView && !(v.getParent() instanceof ViewPager2)) return;   // some other horizontal strip
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) walk(g.getChildAt(i), content, st, physical, padded, tol);
        }
    }

    private static void tag(View v, int id, int val) { v.setTag(id, val); }

    /** the stretched view is drawn outside its parents' normal bounds */
    private static void noClip(View v, ViewGroup content) {
        for (android.view.ViewParent p = v.getParent(); p instanceof ViewGroup; p = p.getParent()) {
            ((ViewGroup) p).setClipChildren(false);
            if (p == content) { ((ViewGroup) p).setClipToPadding(false); break; }
        }
    }

    /**
     * Home: Android 15+ ignores setStatusBarColor, so the selection heading ("N selected") stopped under the clock. This puts a thin view over the status bar area
     * that always shows the window's status bar colour (it follows the colour while the selection animates it). The caller sets its height (setH) from its insets.
     */
    static View statusStrip(final Activity a) {
        final Window w = a.getWindow();
        if (!(w.getDecorView() instanceof ViewGroup)) return null;
        final ViewGroup decor = (ViewGroup) w.getDecorView();
        final View top = new View(a);
        decor.addView(top, new FrameLayout.LayoutParams(-1, 0, Gravity.TOP));
        decor.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            int ts = 1;
            @Override public boolean onPreDraw() {
                int t = w.getStatusBarColor();
                if (t != ts) { ts = t; top.setBackgroundColor(t); }
                return true;
            }
        });
        return top;
    }

    static void setH(View v, int h) {
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp != null && lp.height != h) { lp.height = h; v.setLayoutParams(lp); }
    }
}
