package com.fm.files;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * Two small floating rows drawn over the screen (no extra window):
 *  - show(): black row at the bottom with a message and one button (View / Undo), gone after 3 seconds
 *  - progress(): the same look at the top, with a spinner, for a long operation (e.g. deleting hundreds of files) until it is dismissed
 * Only one of each kind is on screen at a time: a new one replaces the old one at once.
 */
final class Snack {
    private Snack() { }

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final int BG = 0xFF161616, FG = 0xFFFFFFFF, ACCENT = 0xFF9FC4FF;
    static final long DURATION_MS = 3000;

    private static View bottom, top;
    private static Runnable bottomGone;

    private static int dp(Activity a, float v) { return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, a.getResources().getDisplayMetrics())); }

    private static LinearLayout row(Activity a) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable g = new GradientDrawable();
        g.setColor(BG); g.setCornerRadius(dp(a, 14));
        r.setBackground(g);
        r.setElevation(dp(a, 8));
        r.setClickable(true);   // taps on the row never fall through to the list under it
        return r;
    }

    private static TextView text(Activity a, String s) {
        TextView t = new TextView(a);
        t.setText(s); t.setTextColor(FG); t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        t.setMaxLines(2); t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return t;
    }

    private static int insetBottom(Activity a) {
        View d = a.getWindow().getDecorView();
        WindowInsets wi = d.getRootWindowInsets();
        return wi == null ? 0 : wi.getSystemWindowInsetBottom();
    }
    private static int insetTop(Activity a) {
        View d = a.getWindow().getDecorView();
        WindowInsets wi = d.getRootWindowInsets();
        return wi == null ? 0 : wi.getSystemWindowInsetTop();
    }

    private static void remove(View v, boolean animate, int dir) {
        if (v == null) return;
        if (!animate || v.getParent() == null) { detach(v); return; }
        v.animate().cancel();
        v.animate().alpha(0f).translationY(dir * v.getHeight() * 0.6f).setDuration(180).withEndAction(() -> detach(v)).start();
    }
    private static void detach(View v) { if (v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v); }

    /** message + optional button (null action = no button) at the bottom for 3 seconds; onAction runs when the button is tapped (the row then goes away) */
    static void show(final Activity a, String msg, String action, final Runnable onAction) {
        if (a == null || a.isFinishing() || a.isDestroyed()) return;
        H.post(() -> {
            if (a.isFinishing() || a.isDestroyed()) return;
            if (bottomGone != null) H.removeCallbacks(bottomGone);
            remove(bottom, false, 1);
            final LinearLayout r = row(a);
            r.setPadding(dp(a, 16), dp(a, 4), dp(a, 6), dp(a, 4));
            TextView t = text(a, msg);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            tl.topMargin = tl.bottomMargin = dp(a, 10);
            r.addView(t, tl);
            if (action != null) {
                TextView b = new TextView(a);
                b.setText(action); b.setTextColor(ACCENT); b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
                b.setTypeface(b.getTypeface(), Typeface.BOLD);
                b.setAllCaps(false);
                b.setPadding(dp(a, 14), dp(a, 12), dp(a, 14), dp(a, 12));
                b.setBackground(null);
                b.setOnClickListener(v -> {
                    if (bottomGone != null) H.removeCallbacks(bottomGone);
                    remove(r, true, 1);
                    if (bottom == r) bottom = null;
                    if (onAction != null) onAction.run();
                });
                r.addView(b);
            } else r.setPadding(dp(a, 16), dp(a, 4), dp(a, 16), dp(a, 4));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
            lp.leftMargin = lp.rightMargin = dp(a, 12);
            lp.bottomMargin = dp(a, 16) + insetBottom(a);
            ViewGroup root = a.findViewById(android.R.id.content);
            root.addView(r, lp);
            r.setAlpha(0f); r.setTranslationY(dp(a, 24));
            r.animate().alpha(1f).translationY(0f).setDuration(200).start();
            bottom = r;
            bottomGone = () -> { remove(r, true, 1); if (bottom == r) bottom = null; };
            H.postDelayed(bottomGone, DURATION_MS);
        });
    }

    /** spinner + message in a floating row at the top; call the returned Runnable when the work is finished */
    static Runnable progress(final Activity a, final String msg) {
        final View[] mine = new View[1];
        final boolean[] dismissed = {false};
        H.post(() -> {
            if (dismissed[0] || a == null || a.isFinishing() || a.isDestroyed()) return;
            remove(top, false, -1);
            LinearLayout r = row(a);
            r.setPadding(dp(a, 16), dp(a, 12), dp(a, 18), dp(a, 12));
            ProgressBar pb = new ProgressBar(a);
            pb.setIndeterminate(true);
            pb.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ACCENT));
            r.addView(pb, new LinearLayout.LayoutParams(dp(a, 20), dp(a, 20)));
            TextView t = text(a, msg);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tl.leftMargin = dp(a, 12);
            r.addView(t, tl);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            lp.topMargin = dp(a, 10) + insetTop(a);
            ViewGroup root = a.findViewById(android.R.id.content);
            root.addView(r, lp);
            r.setAlpha(0f); r.setTranslationY(-dp(a, 24));
            r.animate().alpha(1f).translationY(0f).setDuration(200).start();
            top = r; mine[0] = r;
        });
        return () -> H.post(() -> {
            dismissed[0] = true;
            View v = mine[0];
            if (v != null) { remove(v, true, -1); if (top == v) top = null; }
        });
    }

    /** "1 file" / "3 files" / "1 item" / "3 items": files when every one is a file, otherwise items */
    static String count(java.util.Collection<java.io.File> fs) {
        boolean allFiles = true;
        for (java.io.File f : fs) if (f.isDirectory()) { allFiles = false; break; }
        int n = fs.size();
        return n + (allFiles ? (n == 1 ? " file" : " files") : (n == 1 ? " item" : " items"));
    }
}
