package com.fm.files;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.Interpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.content.res.ResourcesCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;

/**
 * The "Move to Bin?" / "Delete forever?" / "Empty Bin?" card that comes up from the bottom edge. Same look as before
 * (rounded top, handle, title, message, Cancel + action), rebuilt on its own window with ONE animator that moves the card and the dim together:
 *  - the card is placed below the screen before the very first frame (never flashes at its final place)
 *  - the height of the card may change while it slides (phone's bottom bar measured) - nothing jumps, the position is recomputed every frame
 *  - drag the card down / tap outside / back closes it; Cancel the same
 *  - one card at a time and the action runs exactly once (a double tap used to stack two cards / run the action twice)
 *  - it closes by itself if its screen goes away
 */
final class ConfirmSheet extends Dialog {
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final long IN_MS = 480, OUT_MS = 260;
    private static final float DIM = 0.32f;
    private static ConfirmSheet active;

    private final float dp;
    private final FrameLayout root;
    private final View scrim;
    private final Card card;
    private final LinearLayout line;
    private final Runnable onTap, onOk;
    private int gapGesture, gapButtons;
    private ValueAnimator anim;
    private float prog;      // 0 = below the screen, 1 = in place
    private float dragY;     // extra pixels while the finger pulls the card down
    private boolean laidOut, closing, done, acted;
    private Runnable afterClose;

    /** the one entry: shows the card (waits while another card is still sliding away) */
    static void present(final Activity a, String title, String message, String ok, boolean danger, Runnable onTap, Runnable onOk) {
        if (a == null || a.isFinishing() || a.isDestroyed()) return;
        if (active != null && !active.done) return;   // one card at a time
        final ConfirmSheet d = new ConfirmSheet(a, title, message, ok, danger, onTap, onOk);
        active = d;
        Utils.hideKeyboard(a);
        if (a instanceof LifecycleOwner)
            ((LifecycleOwner) a).getLifecycle().addObserver((androidx.lifecycle.LifecycleEventObserver) (src, ev) -> {
                if (ev == Lifecycle.Event.ON_DESTROY) d.finish();
            });
        long wait = Sheets.waitMs();
        Runnable go = () -> {
            if (d.done) return;
            if (a.isFinishing() || a.isDestroyed()) { d.finish(); return; }
            try { d.show(); } catch (Exception e) { Utils.log(e); d.finish(); }
        };
        if (wait > 30) H.postDelayed(go, wait); else go.run();
    }

    private ConfirmSheet(Activity a, String title, String message, String ok, boolean danger, Runnable onTap, Runnable onOk) {
        super(a, R.style.FM_ConfirmSheet);
        this.onTap = onTap; this.onOk = onOk;
        dp = a.getResources().getDisplayMetrics().density;
        gapGesture = Math.round(30 * dp); gapButtons = Math.round(20 * dp);   // gap under the buttons: gesture bar / 3-button bar

        root = new FrameLayout(a);
        scrim = new View(a);
        scrim.setBackgroundColor(Color.BLACK);
        scrim.setAlpha(0f);
        scrim.setOnClickListener(x -> dismiss());
        root.addView(scrim, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        card = new Card(a);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(MaterialColors.getColor(a, com.google.android.material.R.attr.colorSurfaceContainerLow, 0xFFF0F0F0));
        float r = 28 * dp;
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        card.setBackground(bg);
        card.setClickable(true);   // a tap on the card never reaches the dim behind it
        card.setAlpha(0f);         // shown by the first frame's code, below the screen

        View handle = new View(a);
        handle.setBackgroundResource(R.drawable.bg_handle);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(Math.round(36 * dp), Math.round(4 * dp));
        hp.gravity = Gravity.CENTER_HORIZONTAL; hp.topMargin = Math.round(12 * dp);
        card.addView(handle, hp);

        TextView t = new TextView(a);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        try { t.setTypeface(ResourcesCompat.getFont(a, R.font.rubik_bold)); } catch (Exception e) { Utils.log(e); }
        t.setMaxLines(1); t.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        t.setTextColor(MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnSurface, 0xFF000000));
        t.setPadding(Math.round(22 * dp), 0, Math.round(22 * dp), 0);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = Math.round(14 * dp); tp.bottomMargin = Math.round(8 * dp);
        card.addView(t, tp);

        TextView m = new TextView(a);
        m.setText(message);
        m.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        m.setTextColor(MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF444444));
        m.setPadding(Math.round(22 * dp), Math.round(2 * dp), Math.round(22 * dp), Math.round(6 * dp));
        card.addView(m, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        line = new LinearLayout(a);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setPadding(Math.round(18 * dp), Math.round(14 * dp), Math.round(18 * dp), gapGesture);
        MaterialButton no = new MaterialButton(a, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        no.setText("Cancel"); no.setAllCaps(false); no.setTextSize(15.5f); no.setCornerRadius(Math.round(28 * dp));
        no.setOnClickListener(x -> dismiss());
        MaterialButton yes = new MaterialButton(a);
        yes.setText(ok); yes.setAllCaps(false); yes.setTextSize(15.5f); yes.setCornerRadius(Math.round(28 * dp));
        if (danger) {
            yes.setBackgroundTintList(android.content.res.ColorStateList.valueOf(MaterialColors.getColor(a, androidx.appcompat.R.attr.colorError, 0xFFB3261E)));
            yes.setTextColor(MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnError, 0xFFFFFFFF));
        }
        yes.setOnClickListener(x -> {
            if (acted || closing || done) return;   // exactly once, even on a double tap
            acted = true;
            if (this.onTap != null) this.onTap.run();
            closeThen(this.onOk);                    // the work starts after the card has slid away: nothing heavy competes with the animation
        });
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, Math.round(54 * dp), 1f), l2 = new LinearLayout.LayoutParams(0, Math.round(54 * dp), 1f);
        l1.setMarginEnd(Math.round(5 * dp)); l2.setMarginStart(Math.round(5 * dp));
        line.addView(no, l1); line.addView(yes, l2);
        card.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        int cw = ViewGroup.LayoutParams.MATCH_PARENT;
        if (Utils.isLand(a)) cw = Math.min(Math.round(440 * dp), a.getResources().getDisplayMetrics().widthPixels);   // wide screens: a card, not a bar
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(cw, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        root.addView(card, cp);

        // the phone's bottom bar: the card reaches the very bottom, so the buttons get (bar + gap) under them
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, wi) -> {
            int nav = wi.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom;
            boolean threeButton = wi.getInsets(WindowInsetsCompat.Type.tappableElement()).bottom > 0;
            int pad = nav + (threeButton ? gapButtons : gapGesture);
            if (line.getPaddingBottom() != pad) line.setPadding(line.getPaddingLeft(), line.getPaddingTop(), line.getPaddingRight(), pad);
            return wi;
        });

        setContentView(root);
        Window w = getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setWindowAnimations(R.style.Anim_None);
            WindowCompat.setDecorFitsSystemWindows(w, false);
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= 29) w.setNavigationBarContrastEnforced(false);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        }
        setCanceledOnTouchOutside(false);   // the dim view handles taps outside (so they animate too)

        // before the very first frame: the card goes below the screen, then it glides up
        card.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                card.getViewTreeObserver().removeOnPreDrawListener(this);
                laidOut = true;
                if (closing || done) return true;
                render(0f);
                card.setAlpha(1f);
                animateTo(1f, IN_MS, Motion.EMPH_DEC, null);
                return true;
            }
        });
    }

    /** card position + dim from the current progress; the height is read every frame, so a card that changes height while sliding never jumps */
    private void render(float p) {
        prog = p;
        float h = card.getHeight() + 24 * dp;
        card.setTranslationY((1f - p) * h + dragY);
        float pull = card.getHeight() > 0 ? Math.min(1f, dragY / card.getHeight()) : 0f;
        scrim.setAlpha(Math.max(0f, Math.min(1f, p)) * DIM * (1f - pull));
    }

    private void animateTo(float to, long ms, Interpolator ip, final Runnable end) {
        if (anim != null) anim.cancel();
        final ValueAnimator va = ValueAnimator.ofFloat(prog, to);
        anim = va;
        va.setDuration(ms); va.setInterpolator(ip);
        va.addUpdateListener(x -> render((Float) x.getAnimatedValue()));
        va.addListener(new AnimatorListenerAdapter() {
            boolean cancelled;
            @Override public void onAnimationCancel(Animator an) { cancelled = true; }
            @Override public void onAnimationEnd(Animator an) { if (!cancelled && end != null) end.run(); }
        });
        va.start();
    }

    /** back / tap outside / Cancel / drag away */
    @Override public void dismiss() { closeThen(null); }

    private void closeThen(Runnable after) {
        if (closing || done) return;
        closing = true;
        afterClose = after;
        Sheets.busy(OUT_MS + 80);
        if (!laidOut) { finish(); return; }   // never drawn yet: nothing to animate
        animateTo(0f, OUT_MS, Motion.EMPH_ACC, this::finish);
        H.postDelayed(this::finish, OUT_MS + 150);   // safety: the card always goes away
    }

    /** the card has left the screen (or its screen is gone): remove the window; the action (if any) starts a moment later */
    private void finish() {
        if (done) return;
        done = true;
        if (anim != null) anim.cancel();
        try { super.dismiss(); } catch (Exception e) { Utils.log(e); }
        if (active == this) active = null;
        final Runnable r = afterClose; afterClose = null;
        if (r != null) H.postDelayed(r, 70);
    }

    /** the card: pull it down with a finger and it follows; let go far / fast enough and it leaves, else it settles back */
    private final class Card extends LinearLayout {
        private final int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        private float downY;
        private boolean dragging;
        private VelocityTracker vt;

        Card(android.content.Context c) { super(c); }

        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: downY = e.getRawY(); dragging = false; break;
                case MotionEvent.ACTION_MOVE:
                    if (!dragging && !closing && e.getRawY() - downY > slop) { dragging = true; begin(e); return true; }
                    break;
                default: break;
            }
            return dragging;
        }

        private void begin(MotionEvent e) {
            if (anim != null) anim.cancel();
            if (vt != null) vt.recycle();
            vt = VelocityTracker.obtain();
            vt.addMovement(e);
            getParent().requestDisallowInterceptTouchEvent(true);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: downY = e.getRawY(); return true;
                case MotionEvent.ACTION_MOVE:
                    if (!dragging && !closing && e.getRawY() - downY > slop) { dragging = true; begin(e); }
                    if (dragging) {
                        if (vt != null) vt.addMovement(e);
                        dragY = Math.max(0f, e.getRawY() - downY);
                        render(prog);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (dragging) {
                        float vy = 0f;
                        if (vt != null) { vt.addMovement(e); vt.computeCurrentVelocity(1000); vy = vt.getYVelocity(); }
                        endDrag(e.getActionMasked() == MotionEvent.ACTION_UP && (dragY > getHeight() * 0.33f || vy > 1400f));
                    }
                    dragging = false;
                    if (vt != null) { vt.recycle(); vt = null; }
                    return true;
                default: return true;
            }
        }
    }

    private void endDrag(boolean leave) {
        if (closing || done) return;
        final float from = dragY;
        if (anim != null) anim.cancel();
        if (leave) {
            closing = true;
            Sheets.busy(OUT_MS + 80);
            final float to = card.getHeight() + 24 * dp;
            ValueAnimator va = ValueAnimator.ofFloat(from, to);
            anim = va;
            va.setDuration(200); va.setInterpolator(Motion.LEAVE);
            va.addUpdateListener(x -> { dragY = (Float) x.getAnimatedValue(); render(prog); });
            va.addListener(new AnimatorListenerAdapter() { @Override public void onAnimationEnd(Animator an) { finish(); } });
            va.start();
            H.postDelayed(this::finish, 400);
        } else {
            ValueAnimator va = ValueAnimator.ofFloat(from, 0f);
            anim = va;
            va.setDuration(240); va.setInterpolator(Motion.SOFT);
            va.addUpdateListener(x -> { dragY = (Float) x.getAnimatedValue(); render(prog); });
            va.start();
        }
    }
}
