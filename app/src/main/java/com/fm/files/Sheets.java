package com.fm.files;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.radiobutton.MaterialRadioButton;

/** Google Files style bottom sheets: a small grey title, then one tall row per option (radio or checkbox on the right). */
final class Sheets {
    interface IntCb { void on(int i); }
    interface SortCb { void on(int idx, boolean reversed); }
    /** long press on the filter button: keep the finger down, slide over the rows (the row under it is highlighted), lift to choose */
    interface SortGlide { void move(float rawX, float rawY); void release(float rawX, float rawY); }
    interface BoolCb { void on(boolean[] checked); }

    private Sheets() { }

    // ---- shared sheet plumbing ----
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final long EXIT_MS = 300;       // = sheet_out duration
    private static long lastClose = 0;
    private static long busyUntil = 0;             // a smooth sheet is still sliding away until then
    /** how long a new card has to wait so that two cards never move at the same time (0 = now) */
    static long waitMs() { long now = SystemClock.uptimeMillis(); return Math.max(0L, Math.max(EXIT_MS - (now - lastClose), busyUntil - now)); }
    /** a card of another class is sliding away for the next ms */
    static void busy(long ms) { busyUntil = Math.max(busyUntil, SystemClock.uptimeMillis() + ms); }

    /**
     * Bottom sheet whose CARD moves by itself. (The normal sheet slides the whole screen-sized window, so the card only
     * shows up in the last part of the move and looks like it jumps in.) Here the card leaves the bottom edge at once,
     * glides, and lands softly while the dim fades in with it; closing is the same in reverse.
     * hold(true): the card waits below the screen until play() - used when the keyboard has to come up first.
     */
    static final class SmoothSheet extends BottomSheetDialog {
        private static final long IN_MS = 480, OUT_MS = 260;
        private boolean hold, ready, entered, closing, done;
        private float dim, dimNow;
        private android.animation.ValueAnimator dimAnim;

        SmoothSheet(Activity a) { super(a); }

        void hold(boolean h) { hold = h; }

        @Override protected void onStart() {
            super.onStart();
            if (getWindow() != null) getWindow().setWindowAnimations(R.style.Anim_None);   // the card does the moving, not the window
        }

        @Override public void show() {
            super.show();
            final View sheet = findViewById(com.google.android.material.R.id.design_bottom_sheet);
            final android.view.Window w = getWindow();
            if (sheet == null || w == null) { ready = true; return; }
            dim = w.getAttributes().dimAmount;
            try { w.setDimAmount(0f); } catch (Exception ignored) { Utils.log(ignored); }
            dimNow = 0f;
            // before the very first frame: put the card below the screen, so it never flashes at its final place
            sheet.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                @Override public boolean onPreDraw() {
                    sheet.getViewTreeObserver().removeOnPreDrawListener(this);
                    sheet.setTranslationY(below(sheet));
                    ready = true;
                    fadeDim(dim, IN_MS - 120, Motion.SOFT);
                    if (!hold) slideIn(sheet);
                    return true;
                }
            });
        }

        private float below(View sheet) {
            int h = sheet.getHeight() > 0 ? sheet.getHeight() : sheet.getResources().getDisplayMetrics().heightPixels / 2;
            return h + 24 * sheet.getResources().getDisplayMetrics().density;
        }

        private void slideIn(View sheet) {
            if (entered) return;
            entered = true;
            sheet.animate().cancel();
            sheet.animate().translationY(0f).setDuration(IN_MS).setInterpolator(Motion.EMPH_DEC).start();
        }

        /** lets a held card come up now */
        void play() {
            hold = false;
            final View sheet = findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (ready && sheet != null && isShowing()) slideIn(sheet);
        }

        private void fadeDim(float to, long ms, android.view.animation.Interpolator ip) {
            if (dimAnim != null) dimAnim.cancel();
            dimAnim = android.animation.ValueAnimator.ofFloat(dimNow, to);
            dimAnim.setDuration(ms); dimAnim.setInterpolator(ip);
            dimAnim.addUpdateListener(x -> {
                dimNow = (Float) x.getAnimatedValue();
                try { if (!done && getWindow() != null) getWindow().setDimAmount(dimNow); } catch (Exception ignored) { }
            });
            dimAnim.start();
        }

        @Override public void dismiss() {
            if (closing || done) return;
            final View sheet = findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (!ready || sheet == null || !isShowing()) { finishNow(); return; }
            closing = true;
            busyUntil = SystemClock.uptimeMillis() + OUT_MS + 50;
            try {   // keyboard goes down together with the card
                android.view.inputmethod.InputMethodManager m = (android.view.inputmethod.InputMethodManager) getContext().getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
                View dv = getWindow() != null ? getWindow().getDecorView() : null;
                if (m != null && dv != null) m.hideSoftInputFromWindow(dv.getWindowToken(), 0);
            } catch (Exception ignored) { Utils.log(ignored); }
            sheet.animate().cancel();
            sheet.animate().translationY(below(sheet)).setDuration(OUT_MS).setInterpolator(Motion.EMPH_ACC)
                    .withEndAction(this::finishNow).start();
            fadeDim(0f, OUT_MS, Motion.LEAVE);
            H.postDelayed(this::finishNow, OUT_MS + 150);   // safety: the dialog always goes away
        }

        private void finishNow() {
            if (done) return;
            done = true;
            if (dimAnim != null) dimAnim.cancel();
            try { super.dismiss(); } catch (Exception ignored) { Utils.log(ignored); }
        }
    }

    /** opens the sheet at its final height straight away (no collapsed -> expanded settle that fights the slide-up) */
    static void expand(BottomSheetDialog d) {
        com.google.android.material.bottomsheet.BottomSheetBehavior<?> b = d.getBehavior();
        b.setSkipCollapsed(true);
        b.setState(com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED);
        if (Utils.isLand(d.getContext())) b.setMaxWidth((int) (460 * d.getContext().getResources().getDisplayMetrics().density));   // horizontal: every sheet is a narrow centred panel
    }

    /** shows a sheet; if another sheet is still sliding away, waits for it to finish so two sheets never move at once */
    static void present(final Activity a, final BottomSheetDialog d) {
        d.setOnDismissListener(x -> { if (!(d instanceof SmoothSheet)) lastClose = SystemClock.uptimeMillis(); });
        final long now = SystemClock.uptimeMillis();
        long wait = Math.max(EXIT_MS - (now - lastClose), busyUntil - now);
        if (wait > 30) H.postDelayed(() -> { if (!a.isFinishing() && !a.isDestroyed()) d.show(); }, wait);
        else d.show();
    }

    private static BottomSheetDialog base(Activity a, String title, LinearLayout[] rows) { return base(a, title, null, 0, rows, false); }

    /** header: optional file-type icon + name + one grey info line, then the rows */
    private static BottomSheetDialog base(Activity a, String title, String sub, int iconRes, LinearLayout[] rows) { return base(a, title, sub, iconRes, rows, false); }

    private static BottomSheetDialog base(Activity a, String title, String sub, int iconRes, LinearLayout[] rows, boolean smooth) {
        smooth = true;   // every bottom sheet: the card glides up at normal speed (no quick window slide any more)
        BottomSheetDialog d = new SmoothSheet(a);
        if (d.getWindow() != null) d.getWindow().setWindowAnimations(R.style.Anim_None);
        View v = LayoutInflater.from(a).inflate(R.layout.sheet_options, null);
        ((TextView) v.findViewById(R.id.sheet_title)).setText(title);
        if (sub != null && !sub.isEmpty()) { TextView st = v.findViewById(R.id.sheet_sub); st.setText(sub); st.setVisibility(View.VISIBLE); }
        if (iconRes != 0) { ImageView hi = v.findViewById(R.id.sheet_icon); hi.setImageResource(iconRes); hi.setVisibility(View.VISIBLE); }
        rows[0] = v.findViewById(R.id.sheet_rows);
        d.setContentView(v);
        Utils.hideKeyboard(a);   // keyboard goes away first, then the card slides up from the bottom
        if (d.getWindow() != null) d.getWindow().setSoftInputMode(
                android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        // always open fully (the whole list is visible at once, no half-open sheet that needs a scroll first)
        expand(d);
        if (Utils.isLand(a)) {   // horizontal / desktop: a compact centred panel, not a full-width sheet
            d.getBehavior().setMaxWidth((int) (440 * a.getResources().getDisplayMetrics().density));
            d.getBehavior().setFitToContents(true);
        }
        View sheet = d.findViewById(com.google.android.material.R.id.design_bottom_sheet);
        if (sheet != null) sheet.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                MaterialColors.getColor(a, com.google.android.material.R.attr.colorSurfaceContainerLow, 0xFFEEF5F3)));
        return d;
    }

    /** an empty sheet card (title + one grey line) that another class fills; keyboard: it comes up for a text field. Show it with present(). */
    static BottomSheetDialog panel(Activity a, String title, String sub, LinearLayout[] rows, boolean keyboard) {
        BottomSheetDialog d = base(a, title, sub, 0, rows, true);
        if (keyboard && d.getWindow() != null) d.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        return d;
    }

    /** Delete / Bin confirmation: a bottom sheet (rounded, slides up from the bottom edge) with Cancel + the action */
    static void confirm(Activity a, String title, String message, String ok, boolean danger, final Runnable onOk) { confirm(a, title, message, ok, danger, null, onOk); }

    /** onTap (optional) runs the moment the action button is tapped (e.g. rows leave the list at once); onOk runs after the card has slid away.
     *  The card itself is ConfirmSheet (its own window and animation). */
    static void confirm(Activity a, String title, String message, String ok, boolean danger, final Runnable onTap, final Runnable onOk) {
        ConfirmSheet.present(a, title, message, ok, danger, onTap, onOk);
    }

    /** one choice (radio buttons); picks and closes straight away */
    static void single(Activity a, String title, String[] names, int cur, IntCb cb) {
        LinearLayout[] rows = new LinearLayout[1];
        final BottomSheetDialog d = base(a, title, rows);
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            View r = LayoutInflater.from(a).inflate(R.layout.sheet_row, rows[0], false);
            r.findViewById(R.id.row_icon).setVisibility(View.GONE);
            r.findViewById(R.id.row_check).setVisibility(View.GONE);
            ((TextView) r.findViewById(R.id.row_text)).setText(names[i]);
            ((MaterialRadioButton) r.findViewById(R.id.row_radio)).setChecked(i == cur);
            final boolean[] hit = {false};
            r.setOnClickListener(x -> { if (hit[0]) return; hit[0] = true; d.dismiss(); cb.on(idx); });
            rows[0].addView(r);
        }
        present(a, d);
    }

    /** several choices (checkboxes with icons); applied live, at least one stays ticked */
    static void multi(Activity a, String title, String[] names, int[] icons, final boolean[] on, BoolCb cb) {
        LinearLayout[] rows = new LinearLayout[1];
        final BottomSheetDialog d = base(a, title, rows);
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            View r = LayoutInflater.from(a).inflate(R.layout.sheet_row, rows[0], false);
            r.findViewById(R.id.row_radio).setVisibility(View.GONE);
            ((ImageView) r.findViewById(R.id.row_icon)).setImageResource(icons[i]);
            ((TextView) r.findViewById(R.id.row_text)).setText(names[i]);
            final MaterialCheckBox cbx = r.findViewById(R.id.row_check);
            cbx.setChecked(on[i]);
            r.setOnClickListener(x -> {
                int n = 0; for (boolean b : on) if (b) n++;
                if (on[idx] && n == 1) return; // never leave nothing ticked
                on[idx] = !on[idx]; cbx.setChecked(on[idx]);
                cb.on(on);
            });
            rows[0].addView(r);
        }
        present(a, d);
    }

    /** a menu of actions (row 3-dots): one tall row per action with an icon; the full list opens at once */
    static void actions(Activity a, String title, String[] names, int[] icons, final int[] ids, IntCb cb) {
        actions(a, title, null, 0, names, icons, ids, cb);
    }

    private static boolean danger(String n) {
        return n.startsWith("Delete") || n.startsWith("Move to Bin") || n.equals("Uninstall");
    }

    static void actions(Activity a, String title, String sub, int headIcon, String[] names, int[] icons, final int[] ids, IntCb cb) {
        actions(a, title, sub, headIcon, names, icons, ids, false, cb);
    }

    /** smooth = the zip cards: the card itself glides up from the bottom edge (see SmoothSheet) */
    static void actions(Activity a, String title, String sub, int headIcon, String[] names, int[] icons, final int[] ids, boolean smooth, IntCb cb) {
        LinearLayout[] rows = new LinearLayout[1];
        final BottomSheetDialog d = base(a, title, sub, headIcon, rows, smooth);
        for (int i = 0; i < names.length; i++) {
            final int id = ids[i];
            View r = LayoutInflater.from(a).inflate(R.layout.sheet_row, rows[0], false);
            r.findViewById(R.id.row_radio).setVisibility(View.GONE);
            r.findViewById(R.id.row_check).setVisibility(View.GONE);
            ImageView ic = r.findViewById(R.id.row_icon);
            if (icons != null && icons[i] != 0) ic.setImageResource(icons[i]); else ic.setVisibility(View.GONE);
            TextView tx = r.findViewById(R.id.row_text);
            tx.setText(names[i]);
            if (danger(names[i])) { // destructive actions read red
                int err = MaterialColors.getColor(a, androidx.appcompat.R.attr.colorError, 0xFFB3261E);
                ic.setBackgroundResource(R.drawable.bg_icon_circle_danger);
                ic.setImageTintList(android.content.res.ColorStateList.valueOf(MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnErrorContainer, err)));
                tx.setTextColor(err);
            }
            final boolean[] hit = {false};
            r.setOnClickListener(x -> { if (hit[0]) return; hit[0] = true; d.dismiss(); cb.on(id); });
            rows[0].addView(r);
        }
        present(a, d);
    }

    /**
     * tag picker. Page 1: the 8 built-in colours (round, tick on the current one). Further pages: your own named tags as
     * compact capsules (colour circle on the left, name on the right). Left / right arrows under the pages switch between them.
     * cur = tag shared by all selected items, -1 = none tagged, -2 = mixed. cb gets a tag index, -3 = "New tag".
     */
    static void tag(Activity a, String title, String sub, int cur, boolean anyTagged, IntCb cb) {
        LinearLayout[] rows = new LinearLayout[1];
        final BottomSheetDialog d = base(a, title, sub, 0, rows);
        final float dp = a.getResources().getDisplayMetrics().density;
        final int BUILT = 8, PER = Utils.isLand(a) ? 9 : 8;
        final int n = Utils.TAG_COLORS.length;
        final int custom = Math.max(0, n - BUILT);
        final int pages = 1 + (custom + PER - 1) / PER;
        final boolean land = Utils.isLand(a);   // horizontal: the sheet is a 440 dp panel - the grid is sized for the panel, not the screen
        final int w = (land ? Math.min(a.getResources().getDisplayMetrics().widthPixels, (int) (440 * dp)) : a.getResources().getDisplayMetrics().widthPixels) - (int) (24 * dp);
        final int COLS = land ? 8 : 4;   // horizontal: all 8 colours in ONE row (the screen is short)
        final int onSurf = MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnSurface, 0xFF1A1C1B);
        final int onVar = MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF444444);
        final int hi = MaterialColors.getColor(a, com.google.android.material.R.attr.colorSurfaceContainerHigh, 0xFFE8EFED);
        final int pri = MaterialColors.getColor(a, androidx.appcompat.R.attr.colorPrimary, 0xFF006D3B);
        final View[] pv = new View[pages];

        // page 0: the built-in colours
        {
            android.widget.GridLayout g = new android.widget.GridLayout(a);
            g.setColumnCount(COLS);
            g.setPadding((int) (12 * dp), (int) (4 * dp), (int) (12 * dp), (int) (8 * dp));
            for (int i = 0; i < Math.min(n, BUILT); i++) {
                final int idx = i;
                LinearLayout cell = new LinearLayout(a);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
                cell.setPadding(0, (int) ((land ? 4 : 8) * dp), 0, (int) ((land ? 4 : 8) * dp));
                ImageView c = new ImageView(a);
                android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
                gd.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                gd.setColor(Utils.TAG_COLORS[i]);
                c.setBackground(gd);
                int pad = (int) ((land ? 9 : 11) * dp);
                c.setPadding(pad, pad, pad, pad);
                if (i == cur) { c.setImageResource(R.drawable.ic_check); c.setImageTintList(android.content.res.ColorStateList.valueOf(0xFFFFFFFF)); }
                c.setContentDescription(Utils.TAG_NAMES[i]);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams((int) ((land ? 38 : 50) * dp), (int) ((land ? 38 : 50) * dp));
                clp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
                cell.addView(c, clp);
                TextView t = new TextView(a);
                t.setText(Utils.TAG_NAMES[i]); t.setTextSize(land ? 10 : 12);
                t.setMaxLines(1); t.setEllipsize(android.text.TextUtils.TruncateAt.END);
                t.setGravity(android.view.Gravity.CENTER);
                t.setTextColor(onVar);
                t.setPadding(0, (int) (4 * dp), 0, 0);
                t.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
                cell.addView(t, new LinearLayout.LayoutParams(-1, -2));
                android.util.TypedValue tv = new android.util.TypedValue();
                if (a.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)) cell.setBackgroundResource(tv.resourceId);
                cell.setOnClickListener(x -> { d.dismiss(); cb.on(idx); });
                android.widget.GridLayout.LayoutParams lp = new android.widget.GridLayout.LayoutParams();
                lp.width = w / COLS; lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                g.addView(cell, lp);
            }
            pv[0] = g;
        }
        // other pages: your own tags as capsules (colour circle left, name right), 2 per row
        for (int p = 1; p < pages; p++) {
            android.widget.GridLayout g = new android.widget.GridLayout(a);
            final int CC = land ? 3 : 2;
            g.setColumnCount(CC);
            g.setPadding((int) (16 * dp), (int) (8 * dp), (int) (16 * dp), (int) (8 * dp));
            int from = BUILT + (p - 1) * PER, to = Math.min(n, from + PER);
            int cw = (w - (int) (8 * dp)) / CC - (int) (8 * dp);
            for (int i = from; i < to; i++) {
                final int idx = i;
                boolean on = i == cur;
                LinearLayout cap = new LinearLayout(a);
                cap.setOrientation(LinearLayout.HORIZONTAL);
                cap.setGravity(android.view.Gravity.CENTER_VERTICAL);
                cap.setPadding((int) (8 * dp), 0, (int) (14 * dp), 0);
                android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
                bg.setCornerRadius(100 * dp); bg.setColor(hi);
                if (on) bg.setStroke((int) (2 * dp), pri);
                cap.setBackground(bg);
                ImageView dot = new ImageView(a);
                android.graphics.drawable.GradientDrawable dg = new android.graphics.drawable.GradientDrawable();
                dg.setShape(android.graphics.drawable.GradientDrawable.OVAL); dg.setColor(Utils.TAG_COLORS[i]);
                dot.setBackground(dg);
                int dpad = (int) (5 * dp);
                dot.setPadding(dpad, dpad, dpad, dpad);
                if (on) { dot.setImageResource(R.drawable.ic_check); dot.setImageTintList(android.content.res.ColorStateList.valueOf(0xFFFFFFFF)); }
                cap.addView(dot, new LinearLayout.LayoutParams((int) (26 * dp), (int) (26 * dp)));
                TextView nm = new TextView(a);
                nm.setText(Utils.TAG_NAMES[i]); nm.setTextSize(land ? 13 : 14);
                nm.setMaxLines(1); nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
                nm.setTextColor(onSurf);
                LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, -2, 1f);
                nlp.setMarginStart((int) (10 * dp));
                cap.addView(nm, nlp);
                android.util.TypedValue tv = new android.util.TypedValue();
                cap.setClickable(true);
                cap.setOnClickListener(x -> { d.dismiss(); cb.on(idx); });
                android.widget.GridLayout.LayoutParams lp = new android.widget.GridLayout.LayoutParams();
                lp.width = cw; lp.height = (int) ((land ? 40 : 44) * dp);
                lp.setMargins((int) (4 * dp), (int) (4 * dp), (int) (4 * dp), (int) (4 * dp));
                g.addView(cap, lp);
            }
            pv[p] = g;
        }
        // all pages get the same height, so the arrows below never jump
        int hmax = 0;
        for (View v : pv) {
            v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            hmax = Math.max(hmax, v.getMeasuredHeight());
        }
        final android.widget.FrameLayout host = new android.widget.FrameLayout(a);
        host.setClipChildren(true);
        host.addView(pv[0], new android.widget.FrameLayout.LayoutParams(-1, -2));
        rows[0].addView(host, new LinearLayout.LayoutParams(-1, pages > 1 ? hmax : -2));

        if (pages > 1) {
            final int[] pg = {0};
            LinearLayout nav = new LinearLayout(a);
            nav.setOrientation(LinearLayout.HORIZONTAL);
            nav.setGravity(android.view.Gravity.CENTER_VERTICAL);
            nav.setPadding((int) (12 * dp), 0, (int) (12 * dp), (int) (4 * dp));
            final ImageButton left = new ImageButton(a), right = new ImageButton(a);
            final TextView ind = new TextView(a);
            for (ImageButton b : new ImageButton[]{left, right}) {
                b.setImageResource(R.drawable.ic_back);
                b.setImageTintList(android.content.res.ColorStateList.valueOf(onSurf));
                android.util.TypedValue tv = new android.util.TypedValue();
                if (a.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)) b.setBackgroundResource(tv.resourceId);
                else b.setBackground(null);
            }
            right.setRotation(180f);
            left.setContentDescription("Previous"); right.setContentDescription("Next");
            ind.setTextSize(12); ind.setTextColor(onVar); ind.setGravity(android.view.Gravity.CENTER);
            nav.addView(left, new LinearLayout.LayoutParams((int) (44 * dp), (int) (44 * dp)));
            nav.addView(ind, new LinearLayout.LayoutParams(0, -2, 1f));
            nav.addView(right, new LinearLayout.LayoutParams((int) (44 * dp), (int) (44 * dp)));
            final Runnable upd = () -> {
                ind.setText((pg[0] + 1) + " / " + pages);
                left.setAlpha(pg[0] > 0 ? 1f : .3f); right.setAlpha(pg[0] < pages - 1 ? 1f : .3f);
            };
            upd.run();
            final java.util.function.IntConsumer go = to -> {
                if (to < 0 || to >= pages || to == pg[0]) return;
                final View out = pv[pg[0]], in = pv[to];
                final float dx = (to > pg[0] ? 1 : -1) * 36 * dp;
                pg[0] = to; upd.run();
                out.animate().cancel(); in.animate().cancel();
                for (int k = host.getChildCount() - 1; k >= 0; k--) { View c = host.getChildAt(k); if (c != out) host.removeView(c); }
                in.setAlpha(0f); in.setTranslationX(dx);
                host.addView(in, new android.widget.FrameLayout.LayoutParams(-1, -2));
                in.animate().alpha(1f).translationX(0f).setDuration(220).start();
                out.animate().alpha(0f).translationX(-dx).setDuration(160)
                        .withEndAction(() -> { host.removeView(out); out.setAlpha(1f); out.setTranslationX(0f); }).start();
            };
            left.setOnClickListener(x -> go.accept(pg[0] - 1));
            right.setOnClickListener(x -> go.accept(pg[0] + 1));
            rows[0].addView(nav);
        }
        // "New tag": name + colour, created and applied in one go
        {
            View r = LayoutInflater.from(a).inflate(R.layout.sheet_row, rows[0], false);
            r.findViewById(R.id.row_radio).setVisibility(View.GONE);
            r.findViewById(R.id.row_check).setVisibility(View.GONE);
            ImageView ic = r.findViewById(R.id.row_icon);
            ic.setImageResource(R.drawable.ic_add);
            ((TextView) r.findViewById(R.id.row_text)).setText("New tag");
            r.setOnClickListener(x -> { d.dismiss(); cb.on(-3); });
            rows[0].addView(r);
        }
        present(a, d);
    }

    interface TagCb { void on(int index); }

    /** bottom sheet to create a tag: live preview chip, name field, colour grid, Create button. Calls back with the new tag's index. */
    static void newTag(final Activity a, final TagCb cb) {
        final float dp = a.getResources().getDisplayMetrics().density;
        final boolean land = Utils.isLand(a);   // horizontal: a short screen with the keyboard up - everything is compact (one row of colours, slimmer button)
        LinearLayout[] rows = new LinearLayout[1];
        final BottomSheetDialog d = base(a, "New tag", null, 0, rows, true);
        final SmoothSheet ss = (SmoothSheet) d;
        ss.hold(true);   // the card waits below the screen: the keyboard opens first, then the card rises out of its top edge
        if (d.getWindow() != null) d.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        final int onVar = MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF444444);
        final int onSurf = MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnSurface, 0xFF1A1C1B);
        final int hi = MaterialColors.getColor(a, com.google.android.material.R.attr.colorSurfaceContainerHigh, 0xFFE8EFED);
        LinearLayout root = rows[0];

        // preview chip: dot + name, updates while typing
        LinearLayout chip = new LinearLayout(a);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(android.view.Gravity.CENTER_VERTICAL);
        android.graphics.drawable.GradientDrawable cbg = new android.graphics.drawable.GradientDrawable();
        cbg.setColor(hi); cbg.setCornerRadius(40 * dp);
        chip.setBackground(cbg);
        chip.setPadding((int) (14 * dp), (int) ((land ? 5 : 9) * dp), (int) (18 * dp), (int) ((land ? 5 : 9) * dp));
        final View dot = new View(a);
        final android.graphics.drawable.GradientDrawable dotBg = new android.graphics.drawable.GradientDrawable();
        dotBg.setShape(android.graphics.drawable.GradientDrawable.OVAL); dotBg.setColor(Utils.PALETTE[0]);
        dot.setBackground(dotBg);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams((int) (16 * dp), (int) (16 * dp));
        dlp.setMarginEnd((int) (10 * dp));
        chip.addView(dot, dlp);
        final TextView prev = new TextView(a);
        prev.setText("Tag name"); prev.setTextSize(15); prev.setTextColor(onVar); prev.setMaxLines(1);
        chip.addView(prev);
        LinearLayout.LayoutParams chlp = new LinearLayout.LayoutParams(-2, -2);
        chlp.gravity = android.view.Gravity.CENTER_HORIZONTAL; chlp.topMargin = (int) (4 * dp); chlp.bottomMargin = (int) ((land ? 2 : 6) * dp);
        root.addView(chip, chlp);

        // name field
        View in = LayoutInflater.from(a).inflate(R.layout.dialog_input, root, false);
        in.setPadding((int) (22 * dp), (int) (6 * dp), (int) (22 * dp), 0);
        root.addView(in);
        final com.google.android.material.textfield.TextInputLayout til = in.findViewById(R.id.til);
        final com.google.android.material.textfield.TextInputEditText et = in.findViewById(R.id.et);
        til.setHint("Tag name");
        til.setEndIconMode(com.google.android.material.textfield.TextInputLayout.END_ICON_NONE);
        til.setBoxCornerRadii(16 * dp, 16 * dp, 16 * dp, 16 * dp);
        et.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);   // no full-screen keyboard editor in horizontal
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        et.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(Utils.TAG_NAME_MAX)});

        // colour grid: 6 per row, evenly spread
        TextView lab = new TextView(a);
        lab.setText("Colour"); lab.setTextSize(13); lab.setTextColor(onVar);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins((int) (24 * dp), (int) ((land ? 4 : 10) * dp), 0, (int) ((land ? 0 : 6) * dp));
        root.addView(lab, lp);
        final int[] pick = {0};
        final ImageView[] dots = new ImageView[Utils.PALETTE.length];
        final int perRow = land ? Utils.PALETTE.length : 6;
        LinearLayout line = null;
        for (int i = 0; i < Utils.PALETTE.length; i++) {
            if (i % perRow == 0) {
                line = new LinearLayout(a);
                line.setOrientation(LinearLayout.HORIZONTAL);
                line.setPadding((int) (16 * dp), 0, (int) (16 * dp), 0);
                root.addView(line, new LinearLayout.LayoutParams(-1, -2));
            }
            final int idx = i;
            FrameLayout cell = new FrameLayout(a);
            ImageView c = new ImageView(a);
            android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
            gd.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            gd.setColor(Utils.PALETTE[i]);
            c.setBackground(gd);
            int pad = (int) ((land ? 7 : 9) * dp);
            c.setPadding(pad, pad, pad, pad);
            c.setImageTintList(android.content.res.ColorStateList.valueOf(0xFFFFFFFF));
            c.setContentDescription("Colour " + (i + 1));
            c.setOnClickListener(x -> {
                pick[0] = idx;
                dotBg.setColor(Utils.PALETTE[idx]);
                for (int k = 0; k < dots.length; k++) dots[k].setImageResource(k == idx ? R.drawable.ic_check : 0);
            });
            dots[i] = c;
            cell.addView(c, new FrameLayout.LayoutParams((int) ((land ? 30 : 42) * dp), (int) ((land ? 30 : 42) * dp), android.view.Gravity.CENTER));
            line.addView(cell, new LinearLayout.LayoutParams(0, (int) ((land ? 38 : 52) * dp), 1f));
        }
        dots[0].setImageResource(R.drawable.ic_check);

        final com.google.android.material.button.MaterialButton ok = new com.google.android.material.button.MaterialButton(a);
        ok.setText("Create tag"); ok.setAllCaps(false); ok.setTextSize(16);
        ok.setCornerRadius((int) (28 * dp));
        ok.setEnabled(false);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, (int) ((land ? 44 : 56) * dp));
        blp.setMargins((int) (22 * dp), (int) ((land ? 8 : 14) * dp), (int) (22 * dp), (int) (6 * dp));
        root.addView(ok, blp);

        final Runnable validate = () -> {
            String t = et.getText() == null ? "" : et.getText().toString().trim();
            String err = !t.isEmpty() && Utils.tagNameTaken(t) ? "A tag named \"" + t + "\" already exists" : null;
            til.setError(err);
            ok.setEnabled(!t.isEmpty() && err == null);
            prev.setText(t.isEmpty() ? "Tag name" : t);
            prev.setTextColor(t.isEmpty() ? onVar : onSurf);
        };
        et.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence q, int b, int c, int e) { }
            @Override public void onTextChanged(CharSequence q, int b, int c, int e) { }
            @Override public void afterTextChanged(android.text.Editable e) { validate.run(); }
        });
        final Runnable create = () -> {
            if (!ok.isEnabled()) return;
            int idx = Utils.addTagDef(a, et.getText().toString().trim(), Utils.PALETTE[pick[0]]);
            d.dismiss();
            cb.on(idx);
        };
        ok.setOnClickListener(x -> create.run());
        et.setOnEditorActionListener((tv, ac, e) -> { create.run(); return true; });
        // keyboard first: it is asked for the moment the window is up, and the card starts rising only once the keyboard has settled
        d.setOnShowListener(x -> {
            et.requestFocus();
            final android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager) a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
            final long t0 = SystemClock.uptimeMillis();
            final int[] last = {-1};
            final Runnable[] poll = new Runnable[1];
            poll[0] = () -> {
                if (!d.isShowing()) return;
                long el = SystemClock.uptimeMillis() - t0;
                if (imm != null && (el < 60 || (el > 140 && el < 200) || (el > 320 && el < 380))) imm.showSoftInput(et, 0);   // asked again: some phones ignore the first request
                int h = 0;
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    androidx.core.view.WindowInsetsCompat wi = androidx.core.view.ViewCompat.getRootWindowInsets(d.getWindow().getDecorView());
                    if (wi != null && wi.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime())) h = wi.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom;
                    boolean settled = h > 0 && h == last[0] && el >= 160;   // same height twice in a row = the keyboard stopped moving
                    last[0] = h;
                    if (settled || el >= 650) { ss.play(); return; }
                } else if (el >= 340) { ss.play(); return; }               // older phones don't report the keyboard: fixed wait
                H.postDelayed(poll[0], 40);
            };
            H.post(poll[0]);
        });
        present(a, d);
    }

    /** rounded floating menu that opens just above the anchor (used by the bottom bar's 3 dots) */
    static void popup(final Activity a, View anchor, String[] names, int[] icons, final int[] ids, final IntCb cb) { popup(a, anchor, names, icons, ids, true, cb); }

    /** same rounded floating menu, but opening DOWN from the button (row / toolbar 3 dots); flips up when there is no room below */
    static void dropdown(final Activity a, View anchor, String[] names, int[] icons, final int[] ids, final IntCb cb) {
        final float dp = a.getResources().getDisplayMetrics().density;
        // window coordinates, not screen ones: in split screen the window does not start at the top-left of the display
        int[] loc = new int[2]; anchor.getLocationInWindow(loc);
        int screenH = winH(a, anchor);
        int need = (int) ((names.length * (Utils.isLand(a) ? 38 : 50) + 16 + 32) * dp);
        int below = screenH - (loc[1] + anchor.getHeight()), above = loc[1];
        popup(a, anchor, names, icons, ids, need > below && above > below, cb);
    }

    /** height / width of the window the view sits in (in split screen: the part of the display that belongs to the app) */
    private static int winH(Activity a, View v) {
        View r = v.getRootView();
        int h = r != null ? r.getHeight() : 0;
        return h > 0 ? h : a.getResources().getDisplayMetrics().heightPixels;
    }
    private static int winW(Activity a, View v) {
        View r = v.getRootView();
        int w = r != null ? r.getWidth() : 0;
        return w > 0 ? w : a.getResources().getDisplayMetrics().widthPixels;
    }

    private static void popup(final Activity a, View anchor, String[] names, int[] icons, final int[] ids, final boolean up, final IntCb cb) {
        final float dp = a.getResources().getDisplayMetrics().density;
        com.google.android.material.card.MaterialCardView card = new com.google.android.material.card.MaterialCardView(a);
        card.setRadius(24 * dp);
        card.setCardElevation(6 * dp);
        card.setStrokeWidth(0);
        if (android.os.Build.VERSION.SDK_INT >= 28) {   // light, soft shadow instead of the default hard dark one
            card.setOutlineAmbientShadowColor(0x1F000000);
            card.setOutlineSpotShadowColor(0x26000000);
        }
        card.setCardBackgroundColor(MaterialColors.getColor(a, com.google.android.material.R.attr.colorSurfaceContainerHigh, 0xFFE8EFED));
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, (int) (8 * dp), 0, (int) (8 * dp));
        card.addView(col);
        FrameLayout wrap = new FrameLayout(a);   // room around the card so its shadow isn't clipped
        int m = (int) (16 * dp);
        wrap.setPadding(m, m, m, m);
        wrap.setClipChildren(false); wrap.setClipToPadding(false);
        wrap.addView(card, new FrameLayout.LayoutParams(-2, -2, android.view.Gravity.END));

        final boolean land = Utils.isLand(a);
        final float rowH = land ? 38 : 50;   // horizontal: a compact desktop-style menu
        // never wider than the window (a narrow split-screen / pop-up window)
        final float pwDp = Math.max(150f, Math.min(land ? 210f : 250f, (winW(a, anchor) - 2 * m) / dp - 8f));
        final android.widget.PopupWindow pw = new android.widget.PopupWindow(wrap, (int) (pwDp * dp) + 2 * m, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        pw.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
        pw.setOutsideTouchable(true);
        int err = MaterialColors.getColor(a, androidx.appcompat.R.attr.colorError, 0xFFB3261E);
        int onSurf = MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnSurface, 0xFF1A1C1B);
        int onVar = MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF444444);
        android.util.TypedValue tv = new android.util.TypedValue();
        a.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        for (int i = 0; i < names.length; i++) {
            final int id = ids[i];
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding((int) (18 * dp), 0, (int) (20 * dp), 0);
            row.setBackgroundResource(tv.resourceId);
            boolean bad = danger(names[i]);
            ImageView ic = new ImageView(a);
            if (icons != null && icons[i] != 0) ic.setImageResource(icons[i]);
            ic.setImageTintList(android.content.res.ColorStateList.valueOf(bad ? err : onVar));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams((int) (22 * dp), (int) (22 * dp));
            ilp.setMarginEnd((int) (16 * dp));
            row.addView(ic, ilp);
            TextView t = new TextView(a);
            t.setText(names[i]); t.setTextSize(land ? 14 : 15); t.setMaxLines(1);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setTextColor(bad ? err : onSurf);
            row.addView(t);
            row.setOnClickListener(x -> { pw.dismiss(); cb.on(id); });
            col.addView(row, new LinearLayout.LayoutParams(-1, (int) (rowH * dp)));
        }
        wrap.measure(View.MeasureSpec.makeMeasureSpec((int) (pwDp * dp) + 2 * m, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int h = wrap.getMeasuredHeight();
        // a window shorter than the menu (split screen): the rows scroll inside the card instead of running out of the window
        int[] al = new int[2]; anchor.getLocationInWindow(al);
        int room = up ? al[1] + (int) (6 * dp) : winH(a, anchor) - (al[1] + anchor.getHeight()) + m;
        int maxH = Math.max((int) (140 * dp), room - (int) (4 * dp));
        if (h > maxH) {
            card.removeView(col);
            android.widget.ScrollView sv = new android.widget.ScrollView(a);
            sv.setVerticalScrollBarEnabled(false);
            sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
            sv.addView(col);
            card.addView(sv, new FrameLayout.LayoutParams(-1, maxH - 2 * m));
            h = maxH;
            pw.setHeight(h);
        }
        pw.setAnimationStyle(R.style.Anim_PopupExit);   // soft fade-out when it closes
        // right edge of the popup lines up with the right edge of the button, opening upwards (bottom bar) or downwards (3 dots)
        if (up) pw.showAsDropDown(anchor, anchor.getWidth() - ((int) (pwDp * dp) + 2 * m) + m, -(anchor.getHeight() + h) + (int) (6 * dp));
        else pw.showAsDropDown(anchor, anchor.getWidth() - ((int) (pwDp * dp) + 2 * m) + m, -m);
        Motion.popIn(wrap, pwDp * dp + m, up ? h : m);   // unfolds from the button, rows glide in one by one
        Motion.stagger(col);
    }

    /** filter drop-down that opens right under the toolbar icon: the chosen row is highlighted with an arrow on its left
     *  (down = normal order); tapping the chosen row again flips the arrow (up = reversed order) */
    static SortGlide sortPopup(final Activity a, View anchor, final String[] names, int cur, boolean rev, final SortCb cb) {
        final float dp = a.getResources().getDisplayMetrics().density;
        com.google.android.material.card.MaterialCardView card = new com.google.android.material.card.MaterialCardView(a);
        card.setRadius(24 * dp); card.setCardElevation(6 * dp); card.setStrokeWidth(0);
        if (android.os.Build.VERSION.SDK_INT >= 28) { card.setOutlineAmbientShadowColor(0x1F000000); card.setOutlineSpotShadowColor(0x26000000); }
        card.setCardBackgroundColor(MaterialColors.getColor(a, com.google.android.material.R.attr.colorSurfaceContainerHigh, 0xFFE8EFED));
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding((int) (6 * dp), (int) (6 * dp), (int) (6 * dp), (int) (6 * dp));
        card.addView(col);
        FrameLayout wrap = new FrameLayout(a);
        int m = (int) (16 * dp);
        wrap.setPadding(m, m, m, m); wrap.setClipChildren(false); wrap.setClipToPadding(false);
        // compact: only as wide as the longest label needs (arrow + text + a little air), no empty space on the right
        android.graphics.Paint tp = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        tp.setTextSize(15 * a.getResources().getDisplayMetrics().scaledDensity);
        tp.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(a, R.font.rubik_bold));
        float longest = 0;
        for (String nm : names) longest = Math.max(longest, tp.measureText(nm));
        final int w = (int) Math.ceil(longest + (12 + 20 + 10 + 14 + 12) * dp);   // row padding + arrow + gap + text + card padding
        wrap.addView(card, new FrameLayout.LayoutParams(w, -2));

        final android.widget.PopupWindow pw = new android.widget.PopupWindow(wrap, w + 2 * m, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        pw.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
        pw.setOutsideTouchable(true);
        final int onSurf = MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnSurface, 0xFF1A1C1B);
        final int onSel = MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnSecondaryContainer, 0xFF000000);
        final int selBg = MaterialColors.getColor(a, com.google.android.material.R.attr.colorSecondaryContainer, 0xFFD0E8E0);
        final android.graphics.Typeface bold = androidx.core.content.res.ResourcesCompat.getFont(a, R.font.rubik_bold);
        final android.graphics.Typeface reg = androidx.core.content.res.ResourcesCompat.getFont(a, R.font.rubik_regular);
        final int n = names.length;
        final int[] st = {cur, rev ? 1 : 0};
        final int[] hov = {-1};
        final int hovBg = MaterialColors.getColor(a, com.google.android.material.R.attr.colorSurfaceContainerHighest, 0xFFDDE4E2);
        final LinearLayout[] rows = new LinearLayout[n];
        final ImageView[] arr = new ImageView[n];
        final TextView[] tx = new TextView[n];
        final android.graphics.drawable.GradientDrawable[] bgd = new android.graphics.drawable.GradientDrawable[n];
        final int[] bgNow = new int[n];                       // colour each row's background shows right now
        final android.animation.ValueAnimator[] bgAnim = new android.animation.ValueAnimator[n];
        // like a hover on the web: the highlight only fades in / out under the finger. The rows and the card never move or resize.
        final Runnable paint = () -> {
            for (int i = 0; i < n; i++) {
                final int k = i;
                boolean on = i == st[0];
                arr[i].setVisibility(on ? View.VISIBLE : View.INVISIBLE);
                arr[i].setImageResource(st[1] == 1 ? R.drawable.ic_arrow_up : R.drawable.ic_arrow_down);
                arr[i].setImageTintList(android.content.res.ColorStateList.valueOf(onSel));
                tx[i].setTextColor(on ? onSel : onSurf);
                tx[i].setTypeface(on ? bold : reg);
                int to = on ? selBg : i == hov[0] ? hovBg : androidx.core.graphics.ColorUtils.setAlphaComponent(bgNow[i], 0);
                if (to == bgNow[i]) continue;
                if (bgAnim[i] != null) bgAnim[i].cancel();
                android.animation.ValueAnimator va = android.animation.ValueAnimator.ofObject(new android.animation.ArgbEvaluator(), bgNow[i], to);
                va.setDuration(to >>> 24 == 0 ? 160 : 110); va.setInterpolator(Motion.SOFT);
                va.addUpdateListener(x -> { bgNow[k] = (Integer) x.getAnimatedValue(); bgd[k].setColor(bgNow[k]); });
                bgAnim[i] = va; va.start();
            }
        };
        for (int i = 0; i < n; i++) {
            final int idx = i;
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding((int) (12 * dp), 0, (int) (14 * dp), 0);
            bgd[i] = new android.graphics.drawable.GradientDrawable();
            bgd[i].setCornerRadius(16 * dp);
            bgNow[i] = i == st[0] ? selBg : androidx.core.graphics.ColorUtils.setAlphaComponent(hovBg, 0);
            bgd[i].setColor(bgNow[i]);
            row.setBackground(bgd[i]);
            ImageView ic = new ImageView(a);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams((int) (20 * dp), (int) (20 * dp));
            ilp.setMarginEnd((int) (10 * dp));
            row.addView(ic, ilp);
            TextView t = new TextView(a);
            t.setText(names[i]); t.setTextSize(Utils.isLand(a) ? 14 : 15); t.setMaxLines(1);
            row.addView(t);
            row.setOnClickListener(x -> {
                if (idx == st[0]) st[1] ^= 1; else { st[0] = idx; st[1] = 0; }
                paint.run();
                cb.on(st[0], st[1] == 1);
            });
            rows[i] = row; arr[i] = ic; tx[i] = t;
            col.addView(row, new LinearLayout.LayoutParams(-1, (int) ((Utils.isLand(a) ? 36 : 44) * dp)));
        }
        paint.run();
        wrap.measure(View.MeasureSpec.makeMeasureSpec(w + 2 * m, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        pw.setAnimationStyle(R.style.Anim_PopupExit);
        // opens right under the icon, right edges lined up
        // fixed spot on the screen (not tied to the button): when the label / button width changes after a choice, the card stays exactly where it is
        // window coordinates (a popup is placed inside its window; in split screen the window is not at the top-left of the display), kept inside the window
        int[] loc = new int[2]; anchor.getLocationInWindow(loc);
        int px = loc[0] + anchor.getWidth() - (w + 2 * m) + m, py = loc[1] + anchor.getHeight() - m + (int) (2 * dp);
        px = Math.max(0, Math.min(px, winW(a, anchor) - (w + 2 * m)));
        py = Math.max(0, Math.min(py, winH(a, anchor) - wrap.getMeasuredHeight()));
        pw.showAtLocation(anchor, android.view.Gravity.NO_GRAVITY, px, py);
        Motion.popIn(wrap, w + m, m);
        Motion.stagger(col);

        // glide: keep the finger down and slide over the rows - the row under it gets the hover highlight, lifting the finger chooses it
        return new SortGlide() {
            private int rowAt(float x, float y) {
                int[] l = new int[2];
                for (int i = 0; i < n; i++) {
                    rows[i].getLocationOnScreen(l);
                    if (x >= l[0] && x < l[0] + rows[i].getWidth() && y >= l[1] && y < l[1] + rows[i].getHeight()) return i;
                }
                return -1;
            }
            private void hover(int i) {
                if (i == hov[0]) return;
                hov[0] = i;
                paint.run();   // only the highlight fades; nothing scales or moves
                if (i >= 0) Utils.haptic(rows[i], android.view.HapticFeedbackConstants.CLOCK_TICK);
            }
            @Override public void move(float x, float y) { hover(rowAt(x, y)); }
            @Override public void release(float x, float y) {
                int i = rowAt(x, y);
                hover(-1);
                if (i >= 0) rows[i].performClick();
            }
        };
    }
}
