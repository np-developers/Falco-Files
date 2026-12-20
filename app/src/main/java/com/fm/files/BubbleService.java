package com.fm.files;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.animation.OvershootInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import com.google.android.material.color.MaterialColors;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Floating file bubble. "More > Add to bubble" on any selection puts the files into a round bubble that floats over every app.
 *  - drag the bubble anywhere (it snaps to the nearest side); drag it to the bottom and a "Close bubble" target appears, drop it there to close.
 *  - tap the bubble: a panel lists the files, with two options on top: Open (opens this app) and Share.
 *  - Share: a drag card appears; drag it onto the screen of any open app (system drag and drop, all files travel together as content URIs).
 */
public class BubbleService extends Service {
    private static final String CH = "fm_bubble", ACT_STOP = "com.fm.files.STOP_BUBBLE";
    private static final int ID = 7413;

    /** the files in the bubble (shared by the menu that adds and the service that shows them) */
    static final ArrayList<File> FILES = new ArrayList<>();
    private static final Object TOKEN = new Object();
    private static int cFill = 0xFF006D3B, cPrimary = 0xFF006D3B, cSurface = 0xFFE8EFED, cText = 0xFF1B1B1B;   // the app's theme colours, taken when files are added
    private static int posX = -1, posY = -1;
    private static BubbleService live;

    private WindowManager wm;
    private DisplayMetrics dm;
    private float dp;
    private int screenW, screenH;
    private BubbleView bubble;
    private WindowManager.LayoutParams bubbleLp;
    private CloseView closeV;
    private WindowManager.LayoutParams closeLp;
    private FrameLayout panel;
    private LinearLayout card;     // the share drag card
    private WindowManager.LayoutParams cardLp;
    private boolean closeShown, overClose;

    // ---------------------------------------------------------------- entry point (More menu)

    /** adds the files to the bubble (asks for "Display over other apps" the first time) */
    static void add(Activity a, List<File> fs) {
        if (fs == null || fs.isEmpty()) return;
        if (SafeCrypt.anySafe(fs)) { Toast.makeText(a, "Restore the files from the Safe folder first", Toast.LENGTH_SHORT).show(); return; }
        if (!Settings.canDrawOverlays(a)) {
            Toast.makeText(a, "Allow \"Display over other apps\" for this app, then add the files again", Toast.LENGTH_LONG).show();
            try { a.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + a.getPackageName()))); }
            catch (Exception e) { Utils.log(e); }
            return;
        }
        cPrimary = Utils.primary(a);
        cFill = readable(cPrimary);   // light + dark: a themed fill the white icon / white text stays readable on
        cSurface = Utils.raisedColor(a);
        cText = MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnSurface, 0xFF1B1B1B);
        int added = 0;
        for (File f : fs) if (f.exists() && !FILES.contains(f)) { FILES.add(f); added++; }
        Toast.makeText(a, added == 0 ? "Already in the bubble" : "Added to bubble (" + FILES.size() + ")", Toast.LENGTH_SHORT).show();
        try {
            Intent i = new Intent(a, BubbleService.class);
            a.startService(i);   // no foreground service = no notification (the overlay window keeps the process alive)
        } catch (RuntimeException e) { Utils.log(e); }
    }

    /** a screen came to the front (or the system theme changed): the bubble and its pop-up take the colours of the theme that is on now (dark / light, dynamic colour) */
    static void retheme(Context themed) {
        if (live == null) return;
        try {
            int p = Utils.primary(themed), f = readable(p), s = Utils.raisedColor(themed);
            int t = MaterialColors.getColor(themed, com.google.android.material.R.attr.colorOnSurface, 0xFF1B1B1B);
            if (p == cPrimary && f == cFill && s == cSurface && t == cText) return;
            cPrimary = p; cFill = f; cSurface = s; cText = t;
            live.applyTheme();
        } catch (Throwable e) { Utils.log(e); }
    }

    /** the screen turned (portrait <-> landscape): measure again, put the bubble back on the same side at the same relative height (it used to stay outside the new screen
     *  and vanish), and build an open pop-up again for the new size */
    private void rotated() {
        if (wm == null) return;
        final int oldW = screenW, oldH = screenH;
        dm = getResources().getDisplayMetrics();
        dp = dm.density;
        measureScreen();
        if (screenW == oldW && screenH == oldH) return;
        final int s = bubblePx(), off = Math.round(8 * dp);
        if (bubble != null && bubbleLp != null) {
            boolean right = bubbleLp.x + s / 2 >= oldW / 2;
            float fy = bubbleLp.y / (float) Math.max(1, oldH - s);
            bubbleLp.x = right ? screenW - s + off : -off;
            bubbleLp.y = clamp(Math.round(fy * (screenH - s)), 0, Math.max(0, screenH - s));
            posX = bubbleLp.x; posY = bubbleLp.y;
            bubble.animate().cancel(); bubble.setScaleX(1f); bubble.setScaleY(1f);
            try { wm.updateViewLayout(bubble, bubbleLp); } catch (Throwable t) { Utils.log(t); }
        }
        if (card != null && cardLp != null) {
            int w = Math.min(screenW - Math.round(40 * dp), Math.round(320 * dp)), h = Math.round(88 * dp);
            cardLp.width = w; cardLp.x = (screenW - w) / 2; cardLp.y = Math.max(0, screenH - h - Math.round(screenH > screenW ? 120 * dp : 24 * dp));
            try { wm.updateViewLayout(card, cardLp); } catch (Throwable t) { Utils.log(t); }
        }
        if (closeV != null && closeLp != null) {
            int w = capW() + Math.round(40 * dp), h = capH() + Math.round(40 * dp);
            closeLp.x = Math.round(closeCx() - w / 2f); closeLp.y = Math.round(closeCy() - h / 2f);
            try { wm.updateViewLayout(closeV, closeLp); } catch (Throwable t) { Utils.log(t); }
        }
        if (panel != null) buildPanel();
    }

    private void applyTheme() {
        if (bubble != null) bubble.invalidate();
        if (panel != null) buildPanel();   // the open pop-up is built again with the new colours
    }

    /** the phone's dark mode was switched while the bubble is up and the app follows the system theme */
    @Override public void onConfigurationChanged(android.content.res.Configuration nc) {
        super.onConfigurationChanged(nc);
        try { rotated(); } catch (Throwable e) { Utils.log(e); }
        try {
            if (Profile.theme(this) != 0) return;   // a fixed Dark / Light theme: the screens above tell the new colours (retheme)
            Context tc = new androidx.appcompat.view.ContextThemeWrapper(createConfigurationContext(nc), R.style.Theme_FM);
            if (Profile.dynamic(this)) tc = com.google.android.material.color.DynamicColors.wrapContextIfAvailable(tc);
            retheme(tc);
        } catch (Throwable e) { Utils.log(e); }
    }

    /** the theme colour, made a little deeper when it is too light for white on top (dark mode usually gives a light primary) */
    private static int readable(int c) {
        float lum = (float) androidx.core.graphics.ColorUtils.calculateLuminance(c);
        if (lum <= 0.28f) return c;
        float k = Math.min(0.62f, 0.28f / lum);   // darker the lighter the colour is
        return androidx.core.graphics.ColorUtils.blendARGB(0xFF000000, c, Math.max(0.38f, k + 0.1f));
    }

    // ---------------------------------------------------------------- service

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int startId) {
        if (i != null && ACT_STOP.equals(i.getAction())) { closeAll(); return START_NOT_STICKY; }
        if (!goForeground() || !Settings.canDrawOverlays(this) || FILES.isEmpty()) { stopSelf(); return START_NOT_STICKY; }
        live = this;
        if (wm == null) {
            wm = (WindowManager) getSystemService(WINDOW_SERVICE);
            dm = getResources().getDisplayMetrics();
            dp = dm.density;
        }
        measureScreen();
        try {
            if (bubble == null) showBubble();
            else bubble.invalidate();
            if (panel != null) buildPanel();
        } catch (Throwable t) { Utils.log(t); stopSelf(); }
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        removeAll();
        if (live == this) live = null;
        super.onDestroy();
    }

    /** the bubble is closed: no files, no windows, no service */
    private void closeAll() {
        FILES.clear();
        overClose = false;
        removeAll();
        posX = -1; posY = -1;   // next time the bubble starts at its default place
        stopForeground(true);
        stopSelf();
    }

    private void removeAll() {
        rm(panel); panel = null;
        rm(card); card = null;
        rm(closeV); closeV = null; closeShown = false;
        rm(bubble); bubble = null;
    }

    private void rm(View v) {
        if (v == null || wm == null) return;
        try { v.animate().cancel(); } catch (Throwable t) { Utils.log(t); }
        // no isAttachedToWindow() check: right after addView() the view is not attached yet (first frame not drawn), and skipping it left the window on screen for ever
        try { wm.removeViewImmediate(v); }
        catch (IllegalArgumentException e) { /* not added / already removed: nothing to do */ }
        catch (Throwable t) { Utils.log(t); }
    }

    /** the floating files have no notification at all (a plain service + the overlay window); an old one from an earlier version is removed */
    private boolean goForeground() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(ID);
        } catch (Throwable t) { Utils.log(t); }
        return true;
    }

    // ---------------------------------------------------------------- windows

    private void measureScreen() {
        if (Build.VERSION.SDK_INT >= 30) {
            Rect r = wm.getMaximumWindowMetrics().getBounds();
            screenW = r.width(); screenH = r.height();
        } else {
            DisplayMetrics m = new DisplayMetrics();
            wm.getDefaultDisplay().getRealMetrics(m);
            screenW = m.widthPixels; screenH = m.heightPixels;
        }
    }

    private WindowManager.LayoutParams lp(int w, int h, boolean touchable) {
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        if (!touchable) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        return p;
    }

    // ---------------------------------------------------------------- the bubble

    private int bubblePx() { return Math.round(72 * dp); }   // 56 dp circle + room for the shadow

    private void showBubble() {
        bubble = new BubbleView(this);
        int s = bubblePx();
        bubbleLp = lp(s, s, true);
        if (posX < 0) { posX = screenW - s; posY = Math.round(screenH * 0.4f); }
        bubbleLp.x = posX; bubbleLp.y = posY;
        bubble.setOnTouchListener(new View.OnTouchListener() {
            float dx, dy, sx, sy; boolean moved; final int slop = ViewConfiguration.get(BubbleService.this).getScaledTouchSlop();
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        sx = e.getRawX(); sy = e.getRawY(); dx = bubbleLp.x - sx; dy = bubbleLp.y - sy; moved = false;
                        hideClose();   // a capsule left over from an earlier touch never blocks the next one
                        v.animate().cancel(); v.animate().scaleX(0.88f).scaleY(0.88f).setDuration(110).setInterpolator(new DecelerateInterpolator()).start();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (!moved && Math.hypot(e.getRawX() - sx, e.getRawY() - sy) > slop) { moved = true; if (panel != null) hidePanel(); }
                        if (moved) {
                            bubbleLp.x = clamp(Math.round(e.getRawX() + dx), -Math.round(8 * dp), screenW - bubblePx() + Math.round(8 * dp));
                            bubbleLp.y = clamp(Math.round(e.getRawY() + dy), 0, screenH - bubblePx());
                            try { wm.updateViewLayout(bubble, bubbleLp); } catch (Throwable t) { Utils.log(t); }
                            updateClose();
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        bounceBack(v, moved ? 2.2f : 3.2f);
                        final boolean closeNow = moved && overClose && e.getActionMasked() == MotionEvent.ACTION_UP;
                        hideClose();
                        if (closeNow) { closeAll(); return true; }
                        if (moved) {
                            snap();
                        } else if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                            if (panel == null) showPanel(); else hidePanel();
                        }
                        return true;
                }
                return false;
            }
        });
        wm.addView(bubble, bubbleLp);
        bubble.setScaleX(0f); bubble.setScaleY(0f);   // pops in with a bounce
        bubble.animate().scaleX(1f).scaleY(1f).setDuration(520).setInterpolator(new OvershootInterpolator(2.6f)).start();
    }

    /** the soft spring after a press: back to full size with a small overshoot */
    private static void bounceBack(View v, float tension) {
        v.animate().cancel();
        v.animate().scaleX(1f).scaleY(1f).setDuration(420).setInterpolator(new OvershootInterpolator(tension)).start();
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    /** after a drag the bubble slides to the nearest side of the screen */
    private void snap() {
        final int s = bubblePx(), from = bubbleLp.x;
        final int to = (bubbleLp.x + s / 2 < screenW / 2) ? -Math.round(8 * dp) : screenW - s + Math.round(8 * dp);
        ValueAnimator a = ValueAnimator.ofInt(from, to);
        a.setDuration(380);
        a.setInterpolator(new OvershootInterpolator(1.8f));
        a.addUpdateListener(va -> {
            if (bubble == null) return;
            bubbleLp.x = (Integer) va.getAnimatedValue();
            try { wm.updateViewLayout(bubble, bubbleLp); } catch (Throwable t) { Utils.log(t); }
        });
        a.start();
        posX = to; posY = bubbleLp.y;
    }

    // ---------------------------------------------------------------- close target: a capsule "X  Close bubble" (shows when the bubble is brought to the bottom)

    private int capW() { return Math.round(176 * dp); }
    private int capH() { return Math.round(50 * dp); }
    private float closeCx() { return screenW / 2f; }
    private float closeCy() { return screenH - (screenW > screenH ? 60 : 96) * dp; }   // landscape: the screen is short, the capsule sits lower

    private void updateClose() {
        float bx = bubbleLp.x + bubblePx() / 2f, by = bubbleLp.y + bubblePx() / 2f;
        boolean nearBottom = by > Math.min(screenH * 0.72f, screenH - 150 * dp);   // landscape: the bottom part of a short screen is enough
        if (nearBottom && !closeShown) {
            rm(closeV); closeV = null;   // never two capsules
            closeV = new CloseView(this);
            int w = capW() + Math.round(40 * dp), h = capH() + Math.round(40 * dp);
            closeLp = lp(w, h, false);
            closeLp.x = Math.round(closeCx() - w / 2f); closeLp.y = Math.round(closeCy() - h / 2f);
            try {
                wm.addView(closeV, closeLp); closeShown = true;
                closeV.setAlpha(0f); closeV.setTranslationY(30 * dp);
                closeV.animate().alpha(1f).translationY(0f).setDuration(300).setInterpolator(new OvershootInterpolator(1.6f)).start();
            } catch (Throwable t) { Utils.log(t); rm(closeV); closeV = null; closeShown = false; }
        } else if (!nearBottom && closeShown) { hideClose(); return; }
        if (!closeShown) return;
        boolean over = Math.abs(bx - closeCx()) < capW() / 2f + 24 * dp && Math.abs(by - closeCy()) < capH() / 2f + 44 * dp;
        if (over != overClose) {
            overClose = over;
            closeV.setActive(over);
            if (over) Utils.haptic(bubble, android.view.HapticFeedbackConstants.LONG_PRESS);
        }
    }

    private void hideClose() {
        rm(closeV); closeV = null; closeShown = false; overClose = false;
    }

    // ---------------------------------------------------------------- the panel: "Select action", Open | Share + the files (half the screen, centred, no dim behind)

    private TextView countText;
    private LinearLayout listCol;

    private void showPanel() { buildPanel(); }

    private void hidePanel() { rm(panel); panel = null; countText = null; listCol = null; }

    private String countLabel() { return FILES.size() + (FILES.size() == 1 ? " file" : " files"); }

    private void buildPanel() {
        if (FILES.isEmpty()) { closeAll(); return; }
        final FrameLayout root = new FrameLayout(this);
        // no dim layer: nothing is drawn behind the status bar / navigation bar
        root.setOnClickListener(v -> hidePanel());   // tap outside the card

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * dp);
        col.setPadding(pad, pad, pad, Math.round(8 * dp));
        GradientDrawable bg = round(cSurface, 28 * dp);
        bg.setStroke(Math.round(1 * dp), (cText & 0x00FFFFFF) | 0x22000000);
        col.setBackground(bg);
        col.setElevation(14 * dp);
        col.setClickable(true);   // taps on the card do not reach the outside

        TextView sel = text("Select action", 13, true, 0.65f);
        sel.setPadding(Math.round(4 * dp), 0, 0, Math.round(8 * dp));
        col.addView(sel);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.addView(pill("Open", true, v -> { hidePanel(); openApp(); }), new LinearLayout.LayoutParams(0, Math.round(46 * dp), 1f));
        top.addView(new View(this), new LinearLayout.LayoutParams(Math.round(10 * dp), 1));
        top.addView(pill("Share", false, v -> startShare()), new LinearLayout.LayoutParams(0, Math.round(46 * dp), 1f));
        col.addView(top);

        countText = text(countLabel(), 13, true, 0.7f);
        countText.setPadding(Math.round(4 * dp), Math.round(16 * dp), 0, Math.round(6 * dp));
        col.addView(countText);

        ScrollView sv = new ScrollView(this);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        listCol = new LinearLayout(this);
        listCol.setOrientation(LinearLayout.VERTICAL);
        for (final File f : new ArrayList<>(FILES)) listCol.addView(row(f));
        sv.addView(listCol);
        col.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));

        boolean land = screenW > screenH;
        int w = Math.min(screenW - Math.round(40 * dp), Math.round((land ? 440 : 360) * dp));
        // portrait: half the screen. landscape: half the height is too small for the buttons + list, so it takes what it needs but always fits the screen
        int ph = Math.min(screenH - Math.round(24 * dp), Math.max(screenH / 2, Math.round(300 * dp)));
        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(w, ph, Gravity.CENTER);   // in the centre
        root.addView(col, cl);

        rm(panel);
        panel = root;
        WindowManager.LayoutParams p = lp(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, true);
        p.x = 0; p.y = 0;
        try {
            wm.addView(panel, p);
            col.setScaleX(0.86f); col.setScaleY(0.86f); col.setAlpha(0f);   // opens with a soft bounce
            col.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(380).setInterpolator(new OvershootInterpolator(1.7f)).start();
        } catch (Throwable t) { Utils.log(t); panel = null; }
        if (bubble != null) bubble.invalidate();
    }

    private View row(final File f) {
        final LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        int v = Math.round(6 * dp);
        r.setPadding(Math.round(4 * dp), v, 0, v);

        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        TextView n = text(f.getName(), 15, false, 1f);
        n.setSingleLine(true); n.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        TextView s = text(f.isDirectory() ? "Folder" : Utils.size(this, f.length()), 12, false, 0.6f);
        t.addView(n); t.addView(s);
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        t.setOnClickListener(x -> { hidePanel(); openInApp(f); });

        CrossView rmv = new CrossView(this, cText);
        rmv.setOnClickListener(x -> removeRow(r, f));
        r.addView(rmv, new LinearLayout.LayoutParams(Math.round(48 * dp), Math.round(48 * dp)));
        return r;
    }

    /** takes one file out of the bubble: only that row folds away, the popup itself is not rebuilt (no flicker) */
    private void removeRow(final View r, File f) {
        FILES.remove(f);
        if (FILES.isEmpty()) { closeAll(); return; }
        r.setClickable(false);
        final int h = r.getHeight();
        ValueAnimator a = ValueAnimator.ofFloat(1f, 0f);
        a.setDuration(220);
        a.setInterpolator(new DecelerateInterpolator());
        a.addUpdateListener(va -> {
            float k = (Float) va.getAnimatedValue();
            r.setAlpha(k);
            ViewGroup.LayoutParams lp = r.getLayoutParams();
            lp.height = Math.max(1, Math.round(h * k));
            r.setLayoutParams(lp);
        });
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator an) { if (listCol != null) listCol.removeView(r); }
        });
        a.start();
        if (countText != null) countText.setText(countLabel());
        if (bubble != null) bubble.invalidate();
        goForeground();   // the notification count
    }

    private TextView pill(String label, boolean filled, View.OnClickListener c) {
        TextView b = new TextView(this);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setTextSize(15);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(filled ? 0xFFFFFFFF : cText);   // the selected one: white on the theme colour
        GradientDrawable g = round(filled ? cFill : 0x00000000, 23 * dp);
        if (!filled) g.setStroke(Math.round(1.5f * dp), cFill);
        b.setBackground(g);
        b.setOnClickListener(c);
        return b;
    }

    private TextView text(String s, int sp, boolean bold, float alpha) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(cText);
        t.setAlpha(alpha);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private static GradientDrawable round(int color, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(r);
        return g;
    }

    /** a context that can start screens from a service (new task) - Utils.open() and the viewers expect a screen */
    private Context screenCtx() {
        return new android.content.ContextWrapper(this) {
            @Override public void startActivity(Intent i) { super.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
            @Override public void startActivity(Intent i, android.os.Bundle o) { super.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), o); }
            @Override public Context getApplicationContext() { return this; }
        };
    }

    /** a tapped row opens exactly like in the app: a folder in the app's own browser, a file in the built-in viewer / player (text, zip, images, videos, music, html); only the rest goes to another app */
    private void openInApp(File f) {
        try {
            if (f.isDirectory()) {
                startActivity(new Intent(this, BrowserActivity.class)
                        .putExtra(BrowserActivity.X_MODE, "path").putExtra(BrowserActivity.X_PATH, f.getPath()).putExtra(BrowserActivity.X_TITLE, f.getName())
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } else Utils.open(screenCtx(), f);
        } catch (Throwable t) { Utils.log(t); Toast.makeText(this, "Can't open", Toast.LENGTH_SHORT).show(); }
    }

    /** Open = the file manager app comes to the front */
    private void openApp() {
        try { startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)); }
        catch (Throwable t) { Utils.log(t); }
    }

    // ---------------------------------------------------------------- Share: drag card -> drop in any app

    private static String itemsLabel(int n) { return n + (n == 1 ? " item" : " items"); }

    private ClipData clip;          // made when Share is tapped (links of all files), so the drag starts the instant the finger moves
    private boolean clipDead;       // nothing to share / the files cannot be shared (already told)

    private void prepareClip() {
        clip = null; clipDead = false;
        List<File> send = Utils.shareList(new ArrayList<>(FILES));
        if (send.isEmpty()) { Toast.makeText(this, "Nothing to share", Toast.LENGTH_SHORT).show(); clipDead = true; return; }
        try {
            ArrayList<Uri> uris = new ArrayList<>();
            ArrayList<String> types = new ArrayList<>();
            for (File f : send) {
                Uri u = FileProvider.getUriForFile(this, getPackageName() + ".provider", f);
                uris.add(u);
                String m = getContentResolver().getType(u);
                if (m == null || m.isEmpty()) m = Utils.mime(f.getName());
                if (m == null || m.isEmpty()) m = "application/octet-stream";
                if (!types.contains(m)) types.add(m);
            }
            // the description lists the type of EVERY file: apps like WhatsApp decide from it whether they take the drop
            ClipData cd = new ClipData(new android.content.ClipDescription("files", types.toArray(new String[0])), new ClipData.Item(uris.get(0)));
            for (int k = 1; k < uris.size(); k++) cd.addItem(new ClipData.Item(uris.get(k)));
            clip = cd;
        } catch (Exception e) { Toast.makeText(this, "Can't share these files", Toast.LENGTH_SHORT).show(); clipDead = true; }
    }

    private void startShare() {
        hidePanel();
        prepareClip();
        if (clipDead) { if (bubble != null) bubble.setVisibility(View.VISIBLE); return; }
        if (bubble != null) bubble.setVisibility(View.INVISIBLE);

        card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        int pad = Math.round(8 * dp);
        card.setPadding(pad, pad, pad, pad);
        card.setBackground(round(cSurface, 40 * dp));
        card.setElevation(8 * dp);

        BubbleView icon = new BubbleView(this);
        card.addView(icon, new LinearLayout.LayoutParams(bubblePx(), bubblePx()));
        TextView t = text("Drag to any app", 15, true, 1f);
        t.setSingleLine(true);
        card.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        // (a single line: "Drag to any app"; the count is on the card that follows the finger)
        CrossView x = new CrossView(this, cText);
        x.setOnClickListener(v -> endShare());
        card.addView(x, new LinearLayout.LayoutParams(Math.round(48 * dp), Math.round(48 * dp)));

        card.setOnTouchListener(new View.OnTouchListener() {
            float sx, sy; boolean started, tried; final int slop = ViewConfiguration.get(BubbleService.this).getScaledTouchSlop();
            @Override public boolean onTouch(View v, MotionEvent e) {
                int act = e.getActionMasked();
                if (act == MotionEvent.ACTION_DOWN) { sx = e.getRawX(); sy = e.getRawY(); started = false; tried = false; return true; }
                if (act == MotionEvent.ACTION_MOVE && !started && Math.hypot(e.getRawX() - sx, e.getRawY() - sy) > slop) {
                    tried = true;
                    started = startDrag(v);   // the system may not accept it on the very first move (window not ready yet): the next move tries again, no error
                }
                if ((act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) && tried && !started)
                    Toast.makeText(BubbleService.this, "Can't drag right now", Toast.LENGTH_SHORT).show();   // only when it never worked for the whole gesture
                return true;
            }
        });

        int w = Math.min(screenW - Math.round(40 * dp), Math.round(320 * dp)), h = Math.round(88 * dp);
        cardLp = lp(w, h, true);
        cardLp.x = (screenW - w) / 2; cardLp.y = screenH - h - Math.round(120 * dp);
        try {
            wm.addView(card, cardLp);
            card.setScaleX(0.85f); card.setScaleY(0.85f); card.setAlpha(0f);
            card.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(360).setInterpolator(new OvershootInterpolator(1.7f)).start();
        } catch (Throwable t2) { Utils.log(t2); card = null; endShare(); }
    }

    private void endShare() {
        rm(card); card = null;
        if (bubble != null) bubble.setVisibility(View.VISIBLE);
    }

    /** true = the drag is running (or cannot work at all and the card is closed); false = the system did not take it yet, try again on the next move */
    private boolean startDrag(final View v) {
        if (card == null) return true;
        if (clipDead) { endShare(); return true; }
        if (clip == null) prepareClip();
        if (clip == null) { endShare(); return true; }
        if (!v.isAttachedToWindow()) return false;

        // the picture that follows the finger: a card with the file icon and "N items selected"
        View.DragShadowBuilder shadow = new ItemsShadow(this, FILES.size());

        v.setOnDragListener((view, ev) -> {
            if (ev.getAction() == DragEvent.ACTION_DRAG_ENDED) {
                boolean taken = ev.getResult();   // true = the app under the finger accepted the drop
                int n = FILES.size();
                endShare();
                Toast.makeText(BubbleService.this, taken ? "Attached " + itemsLabel(n) : "Can't attach here", Toast.LENGTH_SHORT).show();
            }
            return true;
        });
        boolean ok;
        try {
            ok = v.startDragAndDrop(clip, shadow, TOKEN, View.DRAG_FLAG_GLOBAL | View.DRAG_FLAG_GLOBAL_URI_READ | View.DRAG_FLAG_GLOBAL_PERSISTABLE_URI_PERMISSION);
        } catch (Exception e) { ok = false; }
        if (!ok) return false;
        v.setAlpha(0f);   // the card stays (it receives the end of the drag) but is invisible and no longer in the way
        cardLp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try { wm.updateViewLayout(card, cardLp); } catch (Throwable t) { Utils.log(t); }
        return true;
    }

    // ---------------------------------------------------------------- drawing helpers

    /** white outlined file icon (a page with a folded corner and two lines), centred on (cx, cy); h = the page height */
    private static void drawFileIcon(Canvas c, Paint p, Path page, Path fold, float cx, float cy, float h, float stroke, int color) {
        float w = h * 0.78f, l = cx - w / 2, t = cy - h / 2, rr = cx + w / 2, b = cy + h / 2, f = w * 0.38f;
        page.reset(); fold.reset();
        page.moveTo(l, t); page.lineTo(rr - f, t); page.lineTo(rr, t + f); page.lineTo(rr, b); page.lineTo(l, b); page.close();
        fold.moveTo(rr - f, t); fold.lineTo(rr - f, t + f); fold.lineTo(rr, t + f);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(stroke); p.setColor(color);
        p.setStrokeJoin(Paint.Join.ROUND); p.setStrokeCap(Paint.Cap.ROUND);
        c.drawPath(page, p); c.drawPath(fold, p);
        c.drawLine(l + w * 0.2f, cy + h * 0.12f, rr - w * 0.2f, cy + h * 0.12f, p);
        c.drawLine(l + w * 0.2f, cy + h * 0.30f, rr - w * 0.35f, cy + h * 0.30f, p);
    }

    // ---------------------------------------------------------------- the round bubble: theme colour circle, white outlined file icon

    private static final class BubbleView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path page = new Path(), fold = new Path();

        BubbleView(Context c) {
            super(c);
            setLayerType(LAYER_TYPE_SOFTWARE, null);   // the soft shadow
        }

        @Override protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density;
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = Math.min(getWidth(), getHeight()) / 2f - 8 * d;
            p.setStyle(Paint.Style.FILL); p.setColor(cFill); p.setShadowLayer(6 * d, 0, 2 * d, 0x55000000);
            c.drawCircle(cx, cy, r, p);
            p.clearShadowLayer();

            drawFileIcon(c, p, page, fold, cx, cy, r * 0.72f, 1.8f * d, 0xFFFFFFFF);   // a smaller icon, the bubble keeps its size

            int n = FILES.size();
            if (n > 1) {   // how many files are in the bubble
                float br = 10 * d, bx = cx + r * 0.72f, by = cy - r * 0.72f;
                p.setStyle(Paint.Style.FILL); p.setColor(0xFFFFFFFF); p.setShadowLayer(2 * d, 0, 1 * d, 0x44000000);
                c.drawCircle(bx, by, br, p);
                p.clearShadowLayer();
                p.setColor(cFill); p.setTextAlign(Paint.Align.CENTER); p.setTypeface(Typeface.DEFAULT_BOLD);
                p.setTextSize((n > 99 ? 8 : 11) * d);
                c.drawText(n > 99 ? "99+" : String.valueOf(n), bx, by + p.getTextSize() * 0.35f, p);
            }
        }
    }

    // ---------------------------------------------------------------- a nicer cross: soft round button with a thin rounded X

    private static final class CrossView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int color;

        CrossView(Context c, int color) {
            super(c);
            this.color = color;
            setClickable(true);
        }

        @Override protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density;
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = 15 * d;
            p.setStyle(Paint.Style.FILL); p.setColor((color & 0x00FFFFFF) | (isPressed() ? 0x30000000 : 0x14000000));
            c.drawCircle(cx, cy, r, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.8f * d); p.setStrokeCap(Paint.Cap.ROUND); p.setColor(color);
            float k = 4.6f * d;
            c.drawLine(cx - k, cy - k, cx + k, cy + k, p);
            c.drawLine(cx + k, cy - k, cx - k, cy + k, p);
        }

        @Override public void setPressed(boolean pr) { super.setPressed(pr); invalidate(); }
    }

    // ---------------------------------------------------------------- "X  Close bubble" capsule

    private static final class CloseView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean active;
        private float sc = 1f;          // the pop when the bubble is over it: drawn as vectors (scaling the whole view made it a blurry bitmap)
        private ValueAnimator sa;

        CloseView(Context c) { super(c); }

        void setActive(boolean a) {
            active = a; invalidate();
            if (sa != null) sa.cancel();
            sa = ValueAnimator.ofFloat(sc, a ? 1.1f : 1f);
            sa.setDuration(260);
            sa.setInterpolator(new OvershootInterpolator(2.2f));
            sa.addUpdateListener(va -> { sc = (Float) va.getAnimatedValue(); invalidate(); });
            sa.start();
        }

        @Override protected void onDetachedFromWindow() { if (sa != null) sa.cancel(); super.onDetachedFromWindow(); }

        @Override protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density;
            float cx = getWidth() / 2f, cy = getHeight() / 2f, w = getWidth() - 40 * d, h = getHeight() - 40 * d;
            c.save();
            c.scale(sc, sc, cx, cy);
            RectF cap = new RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2);
            // soft shadow made of a few faint rings (setShadowLayer needs a software layer, which blurred the capsule)
            p.setStyle(Paint.Style.FILL); p.setColor(0x14000000);
            for (int r = 3; r >= 1; r--) {
                RectF sh = new RectF(cap.left - r * 1.6f * d, cap.top - r * 1.2f * d + 2 * d, cap.right + r * 1.6f * d, cap.bottom + r * 1.2f * d + 2 * d);
                c.drawRoundRect(sh, sh.height() / 2, sh.height() / 2, p);
            }
            p.setColor(active ? 0xFFE53935 : 0xF2202020);
            c.drawRoundRect(cap, h / 2, h / 2, p);
            // X + label, both inside the capsule
            p.setTypeface(Typeface.DEFAULT_BOLD); p.setTextSize(14 * d); p.setTextAlign(Paint.Align.LEFT);
            String label = "Close bubble";
            float tw = p.measureText(label), k = 5 * d, gap = 10 * d, total = 2 * k + gap + tw, x0 = cx - total / 2;
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.2f * d); p.setStrokeCap(Paint.Cap.ROUND); p.setColor(0xFFFFFFFF);
            float ix = x0 + k;
            c.drawLine(ix - k, cy - k, ix + k, cy + k, p);
            c.drawLine(ix + k, cy - k, ix - k, cy + k, p);
            p.setStyle(Paint.Style.FILL);
            c.drawText(label, x0 + 2 * k + gap, cy + 5 * d, p);
            c.restore();
        }
    }

    // ---------------------------------------------------------------- the card that follows the finger: file icon + "N items selected"

    private static final class ItemsShadow extends View.DragShadowBuilder {
        private final int w, h, pad, ic;
        private final float d;
        private final String label;
        private final int fill, surface, text;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path page = new Path(), fold = new Path();

        ItemsShadow(Context c, int n) {
            super();
            d = c.getResources().getDisplayMetrics().density;
            label = itemsLabel(n) + " selected";
            fill = cFill; surface = cSurface; text = cText;
            p.setTypeface(Typeface.DEFAULT_BOLD); p.setTextSize(15 * d);
            pad = Math.round(16 * d); ic = Math.round(44 * d);
            w = Math.round(8 * d + ic + 12 * d + p.measureText(label) + 20 * d);
            h = Math.round(60 * d);
        }

        @Override public void onProvideShadowMetrics(Point size, Point touch) {
            int gap = Math.round(16 * d);
            size.set(w + 2 * pad, h + 2 * pad + gap);
            touch.set(pad + w / 2, pad + h + gap);   // the card sits directly above the finger
        }

        @Override public void onDrawShadow(Canvas c) {
            RectF card = new RectF(pad, pad, pad + w, pad + h);
            float r = h / 2f;
            p.setStyle(Paint.Style.FILL); p.setColor(surface); p.setShadowLayer(12 * d, 0, 4 * d, 0x66000000);
            c.drawRoundRect(card, r, r, p);
            p.clearShadowLayer();
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2 * d); p.setColor(fill);
            c.drawRoundRect(card, r, r, p);
            float cx = card.left + 8 * d + ic / 2f, cy = card.centerY();
            p.setStyle(Paint.Style.FILL); p.setColor(fill);
            c.drawCircle(cx, cy, ic / 2f, p);
            drawFileIcon(c, p, page, fold, cx, cy, ic * 0.46f, 1.7f * d, 0xFFFFFFFF);
            p.setStyle(Paint.Style.FILL); p.setColor(text); p.setTypeface(Typeface.DEFAULT_BOLD); p.setTextSize(15 * d); p.setTextAlign(Paint.Align.LEFT);
            c.drawText(label, cx + ic / 2f + 12 * d, cy + 5 * d, p);
        }
    }
}
