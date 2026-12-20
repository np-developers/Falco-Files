package com.fm.files;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.content.res.ResourcesCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.widget.ImageViewCompat;
import com.google.android.material.color.MaterialColors;
import java.io.File;
import java.util.ArrayList;
import org.json.JSONArray;

/**
 * Home page overlay: ONE small capsule at the top centre; swipe it down and a control-center style panel (40 % of the screen,
 * edge to edge, no border) opens with up to 6 folder tiles. Edit (top right): long press + drag to re-order, a minus badge removes.
 * "Add folder" is always the last tile and shows only once (until 6 folders are there). Saved in the "fm" preferences (ctrl_tiles).
 */
final class ControlPanel extends FrameLayout {
    interface Host {
        void pickFolder();
        void openFolder(File dir);
        void onOpenChanged(boolean open);
        /** the very first time the panel was opened (tap or swipe): the host explains that the line hides now */
        void onFirstOpened();
    }

    private static final String KEY = "ctrl_tiles";
    private static final int MAX = 6;
    private static final float TILE_H = 62f;   // dp: a tile's height (was up to 76)
    private static boolean hinted;   // the little "I can be pulled" bounce plays once per app start

    private final Context ctx;
    private final Host host;
    private final float d;
    private int panelH;
    private boolean multi;   // split screen / pop-up: 4 tiles (2 rows) show, the rest scrolls
    private android.widget.ScrollView scroll;
    private final int slop;
    private final View scrim;
    private final Panel panel;
    private final CapsuleView cap;
    private TileBoard board;
    private TextView title;
    private final int cPrimary, cOnPrimary, cText, cBg, cOff, cBadgeOff;
    private final Typeface tfBold, tfMed;
    private float progress;
    private boolean open, lineHidden;
    private ValueAnimator anim;

    ControlPanel(Context c, Host h) {
        super(c);
        ctx = c; host = h;
        d = c.getResources().getDisplayMetrics().density;
        multi = multiWin(c);
        panelH = calcPanelH(c.getResources().getDisplayMetrics().widthPixels, c.getResources().getDisplayMetrics().heightPixels);   // first guess; the real size of the window comes in onSizeChanged (split screen)
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        boolean night = Utils.isNight(c);
        cPrimary = Utils.primary(c);
        cOnPrimary = MaterialColors.getColor(c, com.google.android.material.R.attr.colorOnPrimary, Color.WHITE);
        cText = MaterialColors.getColor(c, com.google.android.material.R.attr.colorOnSurface, 0xFF000000);
        cBg = Utils.bgColor(c);   // exactly the status bar colour: no seam between the status bar and the panel
        cOff = night ? MaterialColors.layer(cBg, Color.WHITE, 0.10f) : MaterialColors.layer(cBg, cPrimary, 0.12f);
        cBadgeOff = night ? ColorUtils.blendARGB(cOff, cText, 0.14f) : ColorUtils.blendARGB(cOff, Color.WHITE, 0.55f);
        Typeface b = ResourcesCompat.getFont(c, R.font.rubik_bold), m = ResourcesCompat.getFont(c, R.font.rubik_medium);
        tfBold = b != null ? b : Typeface.DEFAULT_BOLD; tfMed = m != null ? m : Typeface.DEFAULT;
        setClipChildren(false);

        scrim = new View(c);
        scrim.setBackgroundColor(Color.BLACK);
        scrim.setAlpha(0f); scrim.setVisibility(GONE);
        scrim.setOnClickListener(v -> close());
        scrim.setOnTouchListener((v, e) -> { if (e.getActionMasked() == MotionEvent.ACTION_DOWN && getParent() != null) getParent().requestDisallowInterceptTouchEvent(true); return false; });
        addView(scrim, new LayoutParams(-1, -1));

        panel = new Panel(c);
        panel.setTranslationY(-panelH); panel.setVisibility(INVISIBLE);
        addView(panel, new LayoutParams(-1, panelH, Gravity.TOP));

        cap = new CapsuleView(c);
        cap.setContentDescription("Quick folders - swipe down");
        cap.setOnClickListener(v -> animateTo(true));
        addView(cap, new LayoutParams(dp(150), dp(26), Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        load();
    }

    private static boolean multiWin(Context c) {
        while (c instanceof android.content.ContextWrapper) {
            if (c instanceof android.app.Activity) return android.os.Build.VERSION.SDK_INT >= 24 && ((android.app.Activity) c).isInMultiWindowMode();
            c = ((android.content.ContextWrapper) c).getBaseContext();
        }
        return false;
    }

    /** how many tile columns fit a window this wide (dp): normal phone 2, wide window 3, split screen always 2 */
    private int colsFor(float wDp) { return multi ? 2 : (wDp >= 520f ? 3 : 2); }

    /** panel height for a window of w x h pixels: header + the rows of tiles; in a short window (split screen) it may use most of the window */
    private int calcPanelH(int w, int h) {
        float wDp = w / d, hDp = h / d;
        int rowsN = (MAX + colsFor(wDp) - 1) / colsFor(wDp), tileGap = Math.round(10 * d);
        int vis = multi ? Math.min(2, rowsN) : rowsN;   // split screen: only 2 rows (4 tiles) are visible
        int fit = Math.round((8 + 44 + 6 + 16 + 13) * d) + vis * Math.round(TILE_H * d) + (vis - 1) * tileGap;
        float frac = hDp >= 640f ? 0.40f : 0.85f;
        return Math.max(Math.round(120 * d), Math.min(Math.round(frac * h), fit));
    }

    /** the window changed (split screen, resize): the panel is fitted to the real size of the window, not to the whole screen */
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (w <= 0 || h <= 0) return;
        int ph = calcPanelH(w, h);
        if (ph == panelH) return;
        panelH = ph;
        ViewGroup.LayoutParams lp = panel.getLayoutParams();
        if (lp != null) { lp.height = ph; panel.setLayoutParams(lp); }
        setProgress(progress);
    }

    // ---------------- public ----------------
    boolean isOpen() { return open || progress > 0f; }

    /** the little line is hidden (Settings): it takes no room and cannot be seen, the swipe-down still opens the panel */
    void setLineHidden(boolean hide) {
        lineHidden = hide;
        capShow(progress == 0f);
    }

    private void capShow(boolean show) { cap.setVisibility(show && !lineHidden ? VISIBLE : (lineHidden ? GONE : INVISIBLE)); }

    /** back button: closes the panel first */
    boolean handleBack() {
        if (!isOpen()) return false;
        close();
        return true;
    }

    void close() { if (isOpen()) animateTo(false); }

    /** closes at once, without animation (leaving the screen / opening a folder) */
    void forceClose() {
        if (anim != null) anim.cancel();
        setProgress(0f);
        capShow(true);
        if (open) { open = false; host.onOpenChanged(false); }
    }

    /** the folder picked with "Add folder" */
    void addFolder(File dir) {
        if (dir == null) return;
        board.addFolder(dir.getPath());
    }

    // ---------------- pull-down zone: the whole strip from the top down to the heading row ----------------
    private float zx0, zy0, zStartP;
    private boolean zArmed, zDragging;
    private VelocityTracker zvt;

    /**
     * Called by the home page for every touch (before its children): a downward swipe that starts anywhere in the strip
     * (top edge .. bottom of the heading row, search icon and profile picture included) pulls the panel down. Once it is
     * taken over, the children get ACTION_CANCEL, so a swipe that began on search / profile never shows a touch effect or clicks.
     */
    boolean pullIntercept(MotionEvent e, int zoneBottom) {
        if (getVisibility() != VISIBLE) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                zArmed = !isOpen() && e.getY() <= zoneBottom;
                zDragging = false;
                zx0 = e.getRawX(); zy0 = e.getRawY();
                return false;
            case MotionEvent.ACTION_MOVE:
                return zDragging || zMove(e);
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                zArmed = false;
                return false;
        }
        return false;
    }

    /** a downward, mostly vertical move from inside the strip starts the pull */
    private boolean zMove(MotionEvent e) {
        if (!zArmed) return false;
        float dy = e.getRawY() - zy0, dx = e.getRawX() - zx0;
        if (dy > slop && dy > Math.abs(dx)) {
            zDragging = true;
            cancelAnim();
            zStartP = progress; zy0 = e.getRawY();
            if (zvt != null) zvt.recycle();
            zvt = VelocityTracker.obtain(); zvt.addMovement(e);
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            return true;
        }
        if (Math.abs(dx) > slop || dy < -slop) zArmed = false;   // sideways (page swipe) or upwards: not ours
        return false;
    }

    /** the touches that pullIntercept took over (and the ones nobody in the strip wanted: an empty spot of the heading row) */
    boolean pullTouch(MotionEvent e) {
        int a = e.getActionMasked();
        if (!zDragging) {
            if (a == MotionEvent.ACTION_DOWN) return zArmed;   // empty spot of the strip: keep the touch so the move reaches us
            if (a == MotionEvent.ACTION_MOVE && zArmed && zMove(e)) return true;
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) zArmed = false;
            return false;
        }
        switch (a) {
            case MotionEvent.ACTION_MOVE:
                if (zvt != null) zvt.addMovement(e);
                setProgress(zStartP + (e.getRawY() - zy0) / panelH);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                float vy = 0f;
                if (zvt != null) { zvt.addMovement(e); zvt.computeCurrentVelocity(1000); vy = zvt.getYVelocity(); zvt.recycle(); zvt = null; }
                zDragging = false; zArmed = false;
                settle(vy);
                return true;
            }
        }
        return true;
    }

    // ---------------- open / close ----------------
    private void setProgress(float p) {
        progress = Math.max(0f, Math.min(1f, p));
        panel.setTranslationY(-panelH * (1f - progress));
        scrim.setAlpha(0.42f * progress);
        cap.setAlpha(1f - Math.min(1f, progress * 1.6f));
        boolean show = progress > 0f;
        if ((panel.getVisibility() == VISIBLE) != show) panel.setVisibility(show ? VISIBLE : INVISIBLE);
        if ((scrim.getVisibility() == VISIBLE) != show) scrim.setVisibility(show ? VISIBLE : GONE);
    }

    private void animateTo(final boolean toOpen) {
        if (anim != null) anim.cancel();
        if (!toOpen) stopGuide();
        if (open != toOpen) { open = toOpen; host.onOpenChanged(toOpen); }
        if (toOpen) Utils.haptic(cap, HapticFeedbackConstants.CLOCK_TICK);
        anim = ValueAnimator.ofFloat(progress, toOpen ? 1f : 0f);
        anim.setDuration(toOpen ? 380 : 280);
        anim.setInterpolator(toOpen ? Motion.EMPH_DEC : Motion.LEAVE);
        anim.addUpdateListener(a -> setProgress((float) a.getAnimatedValue()));
        anim.addListener(new AnimatorListenerAdapter() {
            boolean cancelled;
            @Override public void onAnimationCancel(Animator a) { cancelled = true; }
            @Override public void onAnimationEnd(Animator a) {
                if (cancelled) return;
                setProgress(toOpen ? 1f : 0f);
                capShow(!toOpen);   // the capsule does not sit on top of the open panel
                if (toOpen) host.onFirstOpened();
            }
        });
        if (!toOpen) capShow(true);
        anim.start();
    }

    private void cancelAnim() { if (anim != null) { anim.cancel(); anim = null; } }

    private void settle(float vy) {
        boolean toOpen = vy > 900f ? true : vy < -900f ? false : progress > 0.35f;
        animateTo(toOpen);
    }

    @Override protected void onDetachedFromWindow() {
        if (anim != null) anim.cancel();
        super.onDetachedFromWindow();
    }

    private void openTile(FolderTile t) {
        File f = new File(t.path);
        if (!f.isDirectory()) { Toast.makeText(ctx, "Folder not found", Toast.LENGTH_SHORT).show(); return; }
        lpCount = 0;
        forceClose();
        host.openFolder(f);
    }

    // ---------------- remove by swipe: "Removed - Undo" ----------------
    private void showUndo(final String path, final int idx) {
        com.google.android.material.snackbar.Snackbar.make(this, "Removed", com.google.android.material.snackbar.Snackbar.LENGTH_LONG)
                .setAction("Undo", v -> board.restore(path, idx)).show();
    }

    private boolean learnedSwipe() { return Utils.prefs(ctx).getBoolean("ctrl_swipe_learned", false); }
    private void learned() { if (!learnedSwipe()) Utils.prefs(ctx).edit().putBoolean("ctrl_swipe_learned", true).apply(); }

    // ---------------- guide: 3 long presses in a row, no drag -> a hand shows the swipe that removes ----------------
    private int lpCount;
    private View guideHand;
    private TextView guideLabel;
    private ValueAnimator guideAnim;
    private FolderTile guideTile;

    private void longPressOnly(FolderTile t) {
        if (learnedSwipe() || guideAnim != null) return;
        if (++lpCount >= 3) { lpCount = 0; startGuide(t); }
    }

    private void startGuide(final FolderTile t) {
        if (!ValueAnimator.areAnimatorsEnabled() || t.getParent() == null) return;
        stopGuide();
        guideTile = t;
        ImageView hand = new ImageView(ctx);
        hand.setImageResource(R.drawable.ic_hand);
        ImageViewCompat.setImageTintList(hand, ColorStateList.valueOf(cPrimary));
        hand.setBackground(oval(withA(cBg, 0.85f)));
        hand.setPadding(dp(6), dp(6), dp(6), dp(6));
        hand.setElevation(dp(6));
        hand.setAlpha(0f);
        TextView lab = text("Swipe left or right to remove", 13, tfMed, Color.WHITE);
        GradientDrawable lg = new GradientDrawable(); lg.setCornerRadius(dp(20)); lg.setColor(0xE6222222);
        lab.setBackground(lg); lab.setPadding(dp(14), dp(8), dp(14), dp(8)); lab.setElevation(dp(6)); lab.setAlpha(0f);
        guideHand = hand; guideLabel = lab;
        addView(hand, new LayoutParams(dp(52), dp(52), Gravity.TOP | Gravity.START));
        addView(lab, new LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        int[] pl = new int[2], tl = new int[2];
        getLocationOnScreen(pl); t.getLocationOnScreen(tl);
        final float tx0 = tl[0] - pl[0], ty0 = tl[1] - pl[1];
        final float tw = t.getWidth(), th = t.getHeight();
        lab.setTranslationY(ty0 + th + dp(6));
        final float[] dir = {-1f};
        guideAnim = ValueAnimator.ofFloat(0f, 1f);
        guideAnim.setDuration(2000);
        guideAnim.setRepeatCount(3);   // left, right, left, right
        guideAnim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationRepeat(Animator a) { dir[0] = -dir[0]; }
            @Override public void onAnimationEnd(Animator a) { stopGuide(); }
        });
        guideAnim.addUpdateListener(a -> {
            float f = (float) a.getAnimatedValue();
            float appear = Math.min(1f, f / 0.15f);
            float press = f < 0.15f ? 0f : Math.min(1f, (f - 0.15f) / 0.12f);
            float move = f < 0.3f ? 0f : Math.min(1f, (f - 0.3f) / 0.4f);
            float back = f < 0.78f ? 0f : Math.min(1f, (f - 0.78f) / 0.2f);
            float off = dir[0] * tw * 0.5f * move * (1f - back);
            float hx = tx0 + tw * 0.5f - dp(26) + off, hy = ty0 + th * 0.5f - dp(8);
            guideHand.setTranslationX(hx); guideHand.setTranslationY(hy);
            guideHand.setScaleX(1f - 0.15f * press * (1f - back)); guideHand.setScaleY(guideHand.getScaleX());
            guideHand.setAlpha(appear * (1f - back * 0.6f));
            guideLabel.setAlpha(appear);
            if (guideTile != null) { guideTile.setTranslationX(off); guideTile.setAlpha(1f - 0.6f * Math.abs(off) / (tw * 0.5f)); }
        });
        guideAnim.start();
    }

    private void stopGuide() {
        if (guideAnim != null) { ValueAnimator g = guideAnim; guideAnim = null; g.removeAllListeners(); g.cancel(); }
        if (guideTile != null) { guideTile.setTranslationX(0f); guideTile.setAlpha(1f); guideTile = null; }
        if (guideHand != null) { removeView(guideHand); guideHand = null; }
        if (guideLabel != null) { removeView(guideLabel); guideLabel = null; }
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (guideAnim != null && e.getActionMasked() == MotionEvent.ACTION_DOWN) stopGuide();   // any touch ends the demo
        return super.dispatchTouchEvent(e);
    }

    // ---------------- saved folders ----------------
    private void load() {
        ArrayList<String> p = new ArrayList<>();
        String raw = Utils.prefs(ctx).getString(KEY, null);
        if (raw == null) {   // first start: the usual folders, so the panel is not empty (all can be removed / replaced)
            String root = android.os.Environment.getExternalStorageDirectory().getPath();
            for (String s : new String[]{"Download", "DCIM", "Pictures", "Documents"}) {
                File f = new File(root, s);
                if (f.isDirectory()) p.add(f.getPath());
            }
        } else {
            try {
                JSONArray a = new JSONArray(raw);
                for (int i = 0; i < a.length() && p.size() < MAX; i++) { String s = a.optString(i, ""); if (!s.isEmpty() && !p.contains(s)) p.add(s); }
            } catch (Exception e) { Utils.log(e); }
        }
        for (String s : p) board.append(s);
        board.afterChange();
    }

    private void save() {
        try {
            JSONArray a = new JSONArray();
            for (FolderTile t : board.order) a.put(t.path);
            Utils.prefs(ctx).edit().putString(KEY, a.toString()).apply();
        } catch (Exception e) { Utils.log(e); }
    }

    // ---------------- small helpers ----------------
    private int dp(float v) { return Math.round(v * d); }
    private float sp(float v) { return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, ctx.getResources().getDisplayMetrics()); }
    private static int withA(int color, float a) { return ColorUtils.setAlphaComponent(color, Math.round(255 * a)); }

    private TextView text(String s, float size, Typeface tf, int color) {
        TextView t = new TextView(ctx);
        t.setText(s); t.setTextSize(size); t.setTypeface(tf); t.setTextColor(color);
        t.setSingleLine(true); t.setEllipsize(TextUtils.TruncateAt.END); t.setIncludeFontPadding(false);
        return t;
    }

    private GradientDrawable oval(int color) {
        GradientDrawable g = new GradientDrawable(); g.setShape(GradientDrawable.OVAL); g.setColor(color); return g;
    }

    /** a folder on the phone's own storage (not the SD card / USB) */
    private static boolean isInternal(String path) {
        String root = android.os.Environment.getExternalStorageDirectory().getPath();
        return path.startsWith(root) || path.startsWith("/storage/emulated/") || path.startsWith("/sdcard");
    }

    private Drawable icon(int res, int color) {
        Drawable dr = ResourcesCompat.getDrawable(ctx.getResources(), res, ctx.getTheme());
        if (dr == null) return null;
        dr = dr.mutate(); dr.setTint(color);
        return dr;
    }

    // ================= the capsule (one single pill) =================
    private final class CapsuleView extends View {
        private final Paint pill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private float y0, startP;
        private boolean dragging;
        private VelocityTracker vt;

        CapsuleView(Context c) { super(c); }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            setPivotX(w / 2f); setPivotY(9 * d);
            int light = MaterialColors.layer(cPrimary, Color.WHITE, 0.38f);
            pill.setShader(new LinearGradient(w / 2f - 23 * d, 0, w / 2f + 23 * d, 0, light, cPrimary, Shader.TileMode.CLAMP));
        }

        @Override protected void onDraw(Canvas cv) {
            float cx = getWidth() / 2f;
            r.set(cx - 23 * d, 5 * d, cx + 23 * d, 13 * d);
            cv.drawRoundRect(r, 4 * d, 4 * d, pill);
        }

        @Override public void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (!hinted && ValueAnimator.areAnimatorsEnabled()) {
                hinted = true;
                postDelayed(() -> { if (isAttachedToWindow() && progress == 0f)
                        ObjectAnimator.ofFloat(this, View.TRANSLATION_Y, 0f, 5 * d, 0f, 3 * d, 0f).setDuration(900).start(); }, 1400);
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    cancelAnim();
                    y0 = e.getRawY(); startP = progress; dragging = false;
                    if (vt != null) vt.recycle();
                    vt = VelocityTracker.obtain(); vt.addMovement(e);
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    animate().scaleX(1.25f).scaleY(1.35f).setDuration(120).start();
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (vt == null) return true;
                    vt.addMovement(e);
                    float dy = e.getRawY() - y0;
                    if (!dragging && Math.abs(dy) > slop) dragging = true;
                    if (dragging) setProgress(startP + dy / panelH);
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    animate().scaleX(1f).scaleY(1f).setDuration(200).setInterpolator(Motion.SOFT).start();
                    if (vt == null) return true;
                    vt.addMovement(e); vt.computeCurrentVelocity(1000);
                    float vy = vt.getYVelocity();
                    vt.recycle(); vt = null;
                    if (dragging) settle(vy);
                    else if (e.getActionMasked() == MotionEvent.ACTION_UP) performClick();
                    dragging = false;
                    return true;
                }
            }
            return true;
        }

        @Override public boolean performClick() { return super.performClick(); }
    }

    // ================= the panel (edge to edge, no border) =================
    private final class Panel extends LinearLayout {
        private float y0;
        private boolean closing, downInScroll;
        private VelocityTracker vt;

        Panel(Context c) {
            super(c);
            setOrientation(VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(cBg);                       // no stroke: no line under the status bar or on the sides
            float rr = dp(30);
            bg.setCornerRadii(new float[]{0, 0, 0, 0, rr, rr, rr, rr});
            setBackground(bg);
            setPadding(dp(16), dp(8), dp(16), dp(16));
            setClickable(true);

            LinearLayout head = new LinearLayout(c);
            head.setGravity(Gravity.CENTER_VERTICAL);
            title = text("Quick folders", 17, tfBold, cText);
            head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            addView(head, new LinearLayout.LayoutParams(-1, dp(44)));

            board = new TileBoard(c);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, 0, 1f);
            bp.topMargin = dp(6);
            if (multi) {
                scroll = new android.widget.ScrollView(c);
                scroll.setVerticalScrollBarEnabled(false);
                scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
                scroll.setClipChildren(false); scroll.setClipToPadding(false);
                scroll.addView(board, new android.widget.FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT));
                addView(scroll, bp);
            } else addView(board, bp);
            // grey capsule line at the bottom of the open panel (pull it up to close)
            View handle = new View(c);
            GradientDrawable hg = new GradientDrawable();
            hg.setCornerRadius(dp(3));
            hg.setColor(ColorUtils.blendARGB(cBg, cText, 0.28f));
            handle.setBackground(hg);
            LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(dp(40), dp(5));
            hp.gravity = Gravity.CENTER_HORIZONTAL; hp.topMargin = dp(8);
            addView(handle, hp);
        }

        // an upward swipe anywhere on the panel pulls it back up
        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    y0 = e.getRawY(); closing = false;
                    downInScroll = scroll != null && e.getY() >= scroll.getTop() && e.getY() <= scroll.getBottom();
                    if (vt != null) vt.recycle();
                    vt = VelocityTracker.obtain(); vt.addMovement(e);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (vt != null) vt.addMovement(e);
                    if (downInScroll && scroll != null && scroll.canScrollVertically(1)) break;   // the tiles scroll first; the panel closes from the header / bottom line or when the end is reached
                    if (!closing && y0 - e.getRawY() > slop * 1.5f) { closing = true; cancelAnim(); if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true); return true; }
                    break;
            }
            return false;
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    y0 = e.getRawY(); closing = false;
                    if (vt != null) vt.recycle();
                    vt = VelocityTracker.obtain(); vt.addMovement(e);
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);   // no page switch from the open panel
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (vt != null) vt.addMovement(e);
                    float up = y0 - e.getRawY();
                    if (!closing && up > slop) { closing = true; cancelAnim(); if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true); }
                    if (closing) setProgress(1f - up / panelH);
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    if (vt != null) { vt.addMovement(e); vt.computeCurrentVelocity(1000); }
                    float vy = vt != null ? vt.getYVelocity() : 0f;
                    if (vt != null) { vt.recycle(); vt = null; }
                    if (closing) settle(vy);
                    closing = false;
                    return true;
                }
            }
            return true;
        }
    }

    // ================= a folder tile: pill, round icon badge on the left, the name in 2 lines on its right =================
    private final class FolderTile extends View {
        final String path;
        final String label;
        final boolean internal;
        private final Paint bgP = new Paint(Paint.ANTI_ALIAS_FLAG), fgP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();
        private final Drawable ic;
        private StaticLayout nameLayout;
        private int nameW = -1;
        private int mode;   // 0 none, 1 body, 4 dragging (after a long press), 5 swiping sideways (remove)
        private boolean moved, longFired;
        private float downX, downY, rawX, rawY, swipeX0;

        FolderTile(Context c, String path) {
            super(c);
            this.path = path;
            File f = new File(path);
            label = f.getName().isEmpty() ? "Storage" : f.getName();
            internal = isInternal(path);
            ic = icon(internal ? R.drawable.ic_folder : R.drawable.ic_f_folder, cText);   // outline = phone storage, filled = SD card / USB
            setContentDescription(label);
            tp.setTypeface(tfMed); tp.setTextSize(sp(13)); tp.setColor(cText);
        }

        @Override protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            bgP.setColor(cOff);
            rf.set(0, 0, w, h);
            cv.drawRoundRect(rf, h / 2f, h / 2f, bgP);
            float bs = h - dp(14), bl = dp(7), bt = (h - bs) / 2f;
            bgP.setColor(cBadgeOff);
            cv.drawCircle(bl + bs / 2f, h / 2f, bs / 2f, bgP);
            if (ic != null) {
                int isz = dp(24), cx = Math.round(bl + bs / 2f), cy = Math.round(h / 2f);
                ic.setBounds(cx - isz / 2, cy - isz / 2, cx + isz / 2, cy + isz / 2);
                ic.draw(cv);
            }
            float tx = bl + bs + dp(10);
            int maxW = Math.max(1, Math.round(w - tx - dp(14)));
            if (nameLayout == null || nameW != maxW) {
                nameW = maxW;
                nameLayout = StaticLayout.Builder.obtain(label, 0, label.length(), tp, maxW)
                        .setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).setAlignment(Layout.Alignment.ALIGN_NORMAL).build();
            }
            cv.save();
            cv.translate(tx, (h - nameLayout.getHeight()) / 2f);
            nameLayout.draw(cv);
            cv.restore();
        }


        private void press(boolean down) {
            animate().scaleX(down ? 0.95f : 1f).scaleY(down ? 0.95f : 1f).setDuration(down ? 90 : 160).start();
        }

        private final Runnable longRun = new Runnable() {
            @Override public void run() {
                if (mode != 1) return;
                longFired = true;
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                press(false);
                mode = 4;   // a long press only picks the tile up: drag & drop to re-order
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                board.dragStart(FolderTile.this, rawX, rawY);
            }
        };

        private void snapBack() {
            animate().translationX(0f).alpha(1f).setDuration(180).setInterpolator(new DecelerateInterpolator()).start();
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getX(); downY = e.getY(); rawX = e.getRawX(); rawY = e.getRawY();
                    longFired = false; moved = false;
                    mode = 1;
                    animate().cancel();
                    press(true); postDelayed(longRun, 320);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    rawX = e.getRawX(); rawY = e.getRawY();
                    if (mode == 4) { board.dragMove(rawX, rawY); return true; }
                    if (mode == 5) {
                        float dx = rawX - swipeX0;   // screen coordinates: the tile itself moves, so its own x would feed back and make it jitter
                        setTranslationX(dx);
                        setAlpha(1f - 0.65f * Math.min(1f, Math.abs(dx) / Math.max(1f, getWidth())));
                        return true;
                    }
                    if (!moved && (Math.abs(e.getX() - downX) > slop || Math.abs(e.getY() - downY) > slop)) {
                        moved = true; removeCallbacks(longRun); press(false);
                        if (Math.abs(e.getX() - downX) > Math.abs(e.getY() - downY)) {   // sideways: swipe to remove
                            mode = 5;
                            swipeX0 = e.getRawX();
                            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                        }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    removeCallbacks(longRun); press(false);
                    if (mode == 4) board.dragEnd();
                    else if (mode == 5) {
                        float dx = getTranslationX();
                        if (Math.abs(dx) > getWidth() * 0.3f) board.swipeRemove(this, dx > 0 ? 1f : -1f);
                        else snapBack();
                    } else if (!moved && !longFired) openTile(this);
                    mode = 0;
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    removeCallbacks(longRun); press(false);
                    if (mode == 4) board.dragEnd();
                    else if (mode == 5) snapBack();
                    mode = 0;
                    return true;
            }
            return true;
        }
    }

    // ================= "Add folder": filled pill like a folder tile, always the last tile, only once =================
    private final class AddTile extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();
        private final Drawable plus;

        AddTile(Context c) {
            super(c);
            setClickable(true);
            setContentDescription("Add folder");
            plus = icon(R.drawable.ic_add, cPrimary);
            tp.setTypeface(tfMed); tp.setTextSize(sp(13)); tp.setColor(cPrimary);
            setOnClickListener(v -> host.pickFolder());
        }

        @Override protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            p.setStyle(Paint.Style.FILL);
            p.setColor(cOff);                                   // the same fill as a folder tile (no dotted outline any more)
            rf.set(0, 0, w, h);
            cv.drawRoundRect(rf, h / 2f, h / 2f, p);
            float bs = h - dp(14), bl = dp(7);
            p.setColor(ColorUtils.blendARGB(cBadgeOff, cPrimary, 0.22f));   // a little extra fill behind the +
            cv.drawCircle(bl + bs / 2f, h / 2f, bs / 2f, p);
            if (plus != null) {
                int isz = dp(24), cx = Math.round(bl + bs / 2f), cy = Math.round(h / 2f);
                plus.setBounds(cx - isz / 2, cy - isz / 2, cx + isz / 2, cy + isz / 2);
                plus.draw(cv);
            }
            float tx = bl + bs + dp(10);
            CharSequence l = TextUtils.ellipsize("Add folder", tp, Math.max(1, w - tx - dp(14)), TextUtils.TruncateAt.END);
            Paint.FontMetrics fm = tp.getFontMetrics();
            cv.drawText(l, 0, l.length(), tx, h / 2f - (fm.ascent + fm.descent) / 2f, tp);
        }
    }

    // ================= the board: 2 columns (3 when held horizontally), tiles glide when re-ordered =================
    private final class TileBoard extends ViewGroup {
        final ArrayList<FolderTile> order = new ArrayList<>();
        final AddTile addTile;
        int cols;
        final int gap;
        private int tw, th;
        private FolderTile dragging;
        private float offX, offY, dragL, dragT;
        private long lastSwap;

        TileBoard(Context c) {
            super(c);
            gap = dp(10);
            cols = colsFor(c.getResources().getDisplayMetrics().widthPixels / d);
            setClipChildren(false); setClipToPadding(false);
            addTile = new AddTile(c);
            addView(addTile);
        }

        /** every tile in its place: the folders, then "Add folder" (only while there is room) */
        ArrayList<View> items() {
            ArrayList<View> l = new ArrayList<>(order);
            if (order.size() < MAX) l.add(addTile);
            return l;
        }

        void append(String path) {
            FolderTile t = new FolderTile(ctx, path);
            order.add(t);
            addView(t);
        }

        void afterChange() { addTile.setVisibility(order.size() < MAX ? VISIBLE : GONE); }

        void addFolder(String path) {
            if (order.size() >= MAX) { Toast.makeText(ctx, "Quick folders is full (6)", Toast.LENGTH_SHORT).show(); return; }
            for (FolderTile t : order) if (t.path.equals(path)) { Toast.makeText(ctx, "Already added", Toast.LENGTH_SHORT).show(); return; }
            final ArrayList<View> before = items();
            snapshot(before);
            append(path);
            afterChange();
            FolderTile t = order.get(order.size() - 1);
            t.setScaleX(0.85f); t.setScaleY(0.85f); t.setAlpha(0f);
            t.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(260).setInterpolator(Motion.SOFT).start();
            glide(before);
            save();
        }

        /** swiped away sideways: slides out, then "Removed - Undo" */
        void swipeRemove(final FolderTile t, float dir) {
            final int idx = order.indexOf(t);
            final String path = t.path;
            lpCount = 0; learned();
            t.animate().cancel();
            t.animate().translationX(t.getTranslationX() + dir * (t.getWidth() * 0.7f)).alpha(0f).setDuration(170).withEndAction(() -> {
                ArrayList<View> before = items();
                snapshot(before);
                order.remove(t);
                removeView(t);
                afterChange();
                glide(before);
                save();
                showUndo(path, idx);
            }).start();
        }

        /** Undo: the folder comes back at its old place */
        void restore(String path, int idx) {
            if (order.size() >= MAX) { Toast.makeText(ctx, "Quick folders is full (6)", Toast.LENGTH_SHORT).show(); return; }
            for (FolderTile x : order) if (x.path.equals(path)) return;
            final ArrayList<View> before = items();
            snapshot(before);
            FolderTile t = new FolderTile(ctx, path);
            order.add(Math.max(0, Math.min(idx, order.size())), t);
            addView(t);
            afterChange();
            t.setScaleX(0.85f); t.setScaleY(0.85f); t.setAlpha(0f);
            t.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(260).setInterpolator(Motion.SOFT).start();
            glide(before);
            save();
        }

        void removeTile(final FolderTile t) {
            t.animate().cancel();
            t.animate().scaleX(0.8f).scaleY(0.8f).alpha(0f).setDuration(160).withEndAction(() -> {
                ArrayList<View> before = items();
                snapshot(before);
                order.remove(t);
                removeView(t);
                afterChange();
                glide(before);
                save();
            }).start();
        }

        // ---- layout
        @Override protected void onMeasure(int ws, int hs) {
            int W = MeasureSpec.getSize(ws), H = MeasureSpec.getSize(hs);
            cols = colsFor((W + dp(32)) / d);   // by the real width of the window
            tw = Math.max(1, (W - gap * (cols - 1)) / cols);
            if (multi) {   // split screen: full-size tiles, as many rows as needed; the panel scrolls them
                int n = items().size(), rn = Math.max(1, (n + cols - 1) / cols);
                th = dp(TILE_H);
                setMeasuredDimension(W, rn * th + (rn - 1) * gap);
            } else {
                setMeasuredDimension(W, H);
                int rows = (MAX + cols - 1) / cols;
                th = Math.max(dp(36), Math.min(dp(TILE_H), (H - gap * (rows - 1)) / rows));
            }
            for (View v : items()) v.measure(MeasureSpec.makeMeasureSpec(tw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(th, MeasureSpec.EXACTLY));
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            ArrayList<View> it = items();
            for (int i = 0; i < it.size(); i++) {
                int c = i % cols, row = i / cols, left = c * (tw + gap), top = row * (th + gap);
                it.get(i).layout(left, top, left + tw, top + th);
            }
        }

        private int slotAtPoint(float x, float y) {
            int c = Math.max(0, Math.min(cols - 1, (int) (x / (tw + gap))));
            int row = Math.max(0, (int) (y / (th + gap)));
            return row * cols + c;
        }

        // ---- the others glide to their new place (like the other project's grid)
        private float[] ox, oy;
        private ArrayList<View> snap;

        private void snapshot(ArrayList<View> l) {
            snap = l; ox = new float[l.size()]; oy = new float[l.size()];
            for (int i = 0; i < l.size(); i++) { View c = l.get(i); ox[i] = c.getLeft() + c.getTranslationX(); oy[i] = c.getTop() + c.getTranslationY(); }
        }

        private void glide(ArrayList<View> before) {
            final ArrayList<View> s = snap; final float[] fx = ox, fy = oy;
            requestLayout();
            getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override public boolean onPreDraw() {
                    getViewTreeObserver().removeOnPreDrawListener(this);
                    for (int i = 0; i < s.size(); i++) {
                        View c = s.get(i);
                        if (c == dragging) { applyDrag(); continue; }
                        float dx = fx[i] - c.getLeft(), dy = fy[i] - c.getTop();
                        if (dx != 0f || dy != 0f) {
                            c.animate().cancel();
                            c.setTranslationX(dx); c.setTranslationY(dy);
                            c.animate().translationX(0f).translationY(0f).setDuration(200).setInterpolator(new DecelerateInterpolator()).start();
                        }
                    }
                    return true;
                }
            });
        }

        // ---- drag & drop (long press)
        private void applyDrag() {
            FolderTile v = dragging;
            if (v == null) return;
            v.setTranslationX(dragL - v.getLeft());
            v.setTranslationY(dragT - v.getTop());
        }

        private boolean dragMoved;
        private float dragX0, dragY0;

        void dragStart(FolderTile v, float rawX, float rawY) {
            dragging = v;
            dragMoved = false; dragX0 = rawX; dragY0 = rawY;
            int[] loc = new int[2];
            getLocationOnScreen(loc);
            offX = rawX - loc[0] - (v.getLeft() + v.getTranslationX());
            offY = rawY - loc[1] - (v.getTop() + v.getTranslationY());
            v.animate().cancel();
            v.bringToFront();
            v.animate().scaleX(1.06f).scaleY(1.06f).setDuration(120).start();
            dragMove(rawX, rawY);
        }

        void dragMove(float rawX, float rawY) {
            FolderTile v = dragging;
            if (v == null) return;
            if (!dragMoved && Math.hypot(rawX - dragX0, rawY - dragY0) > slop) dragMoved = true;
            int[] loc = new int[2];
            getLocationOnScreen(loc);
            dragL = rawX - loc[0] - offX;
            dragT = rawY - loc[1] - offY;
            applyDrag();
            long now = SystemClock.uptimeMillis();
            if (now - lastSwap < 160) return;
            int from = order.indexOf(v);
            int to = Math.min(slotAtPoint(dragL + v.getWidth() / 2f, dragT + v.getHeight() / 2f), order.size() - 1);
            if (to < 0 || to == from) return;
            ArrayList<View> before = items();
            snapshot(before);
            order.remove(from);
            order.add(to, v);
            lastSwap = now;
            glide(before);
        }

        void dragEnd() {
            FolderTile v = dragging;
            dragging = null;
            if (v == null) return;
            v.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(200).setInterpolator(new DecelerateInterpolator()).start();
            save();
            if (dragMoved) lpCount = 0; else longPressOnly(v);   // held and let go without moving
        }
    }
}
