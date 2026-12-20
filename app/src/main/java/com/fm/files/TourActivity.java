package com.fm.files;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.transition.TransitionManager;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.res.ResourcesCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;
import com.google.android.material.color.MaterialColors;

/**
 * "What's in this app" tour, shown the first time the app is opened (and again from Settings > Navigation > App tour).
 * Every page is an animated picture (TourArt) + a short text. Swipe left / right (or Next / back button): the pictures move slower than the page
 * (parallax), the text moves faster and fades, the background colour flows from one page's colour to the next, and the dots stretch with your finger.
 */
public class TourActivity extends FmActivity {
    static final String DONE = "tour_done", SEEN = "tour_seen_ver", X_FULL = "tour_full";
    /** versionCode up to which the tour of an older install is already known (the pages that existed before "what's new" was added) */
    private static final int BASE = 17;
    /** the versionCode in which each page was added (BASE = it was there from the start). Every release that adds a page puts its versionCode here:
     *  an updated app then shows only the pages newer than the version the person has already seen, under a "What's new" heading. */
    private static final int[] SINCE = {BASE, BASE, BASE, 18, 18, BASE, BASE};

    /** the order the pages are shown in (original indices): Welcome, App as a bubble, Floating files, Quick folders, Safe Folder, Share over Wi-Fi, Home your way */
    private static final int[] ORDER = {0, 3, 4, 1, 5, 6, 2};

    private static int curVer(Context c) {
        try {
            android.content.pm.PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return (int) androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(pi);
        } catch (Throwable t) { return BASE; }
    }

    /** the pages to show: everything on the first start (or when asked for the full tour), otherwise only what is newer than the last version seen */
    private static int[] pagesFor(Context c, boolean full) {
        int seen = Utils.prefs(c).getInt(SEEN, BASE), cur = curVer(c);
        int[] tmp = new int[SINCE.length];
        int n = 0;
        for (int i : ORDER) if (full || (SINCE[i] > seen && SINCE[i] <= cur)) tmp[n++] = i;
        return java.util.Arrays.copyOf(tmp, n);
    }

    /** true on the very first start, and after an update that brought new tour pages */
    static boolean due(Context c) {
        boolean done = Utils.prefs(c).getBoolean(DONE, false);
        return !done || pagesFor(c, false).length > 0;
    }

    private static final String[] TITLES = {
            "Welcome to\nFalco Files",
            "Quick folders",
            "Home, your way",
            "App as a bubble",
            "Floating files",
            "Safe Folder",
            "Share over Wi-Fi"};
    private static final String[] DESCS = {
            "A fast, clean file manager. Take a quick look at what it can do.",
            "Swipe down from the top edge to open your favourite folders in one move. Pin up to 6 and drag to reorder them.",
            "Long press any card and drag it to a new place. Storage, categories and collections are yours to arrange.",
            "Long press the eagle at the top left of Home and the app opens as a floating bubble above any other app. Tap outside to collapse it into a round icon, and tap the icon to expand it again.",
            "Long press a file to select it, tap More, then choose Floating bubble. Tap the bubble to open the file or share it, and drag the files onto any open app to drop them there.",
            "Keep private files behind your PIN. They are encrypted and hidden from other apps.",
            "Turn on the built-in FTP server in Settings and open your phone's files from a desktop computer. No cable needed."};
    private static final int[] ACCENT = {0xFF3F6EF5, 0xFF7C4DFF, 0xFFF2760F, 0xFF0F9DB5, 0xFFE0457B, 0xFF2E9E57, 0xFFF5A300};

    private boolean night, animating, leaving;
    private int bgColor, ink, inkVar;
    private float d;
    private Typeface tfB, tfM;
    private ViewPager2 pager;
    private LinearLayout root, bottomBar;
    private Backdrop backdrop;
    private TextView skip, next;
    private ImageView back;
    private Dots dots;
    private GradientDrawable pill;
    private int lastPage = -1;
    private int[] pages;      // the original index of every page that is shown (all of them, or only the new ones after an update)
    private int N;
    private boolean whatsNew;
    private TourArt[] arts;
    private int wantPlay = 0;   // the page whose picture plays (the first one at start; then the one opened with Next / swipe)

    @Override protected void attachBaseContext(Context base) { super.attachBaseContext(Utils.noSplitLand(base)); }

    private int accent(int i) {
        int a = ACCENT[pages[Math.max(0, Math.min(N - 1, i))]];
        return night ? ColorUtils.blendARGB(a, Color.WHITE, 0.22f) : a;
    }
    private int tint(int i) { return ColorUtils.blendARGB(bgColor, accent(i), night ? 0.11f : 0.065f); }
    private int dp(float v) { return Math.round(v * d); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        boolean full = getIntent().getBooleanExtra(X_FULL, false) || !Utils.prefs(this).getBoolean(DONE, false);
        whatsNew = !full;
        pages = pagesFor(this, full);
        if (pages.length == 0) { pages = pagesFor(this, true); whatsNew = false; }
        N = pages.length;
        arts = new TourArt[N];
        // the tour stays in the direction it was opened in: no rotating while it is shown (the activity ends with the tour, so the app rotates freely again afterwards)
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED);
        d = getResources().getDisplayMetrics().density;
        night = Utils.isNight(this);
        bgColor = Utils.bgColor(this);
        ink = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, night ? Color.WHITE : 0xFF1B1B1B);
        inkVar = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant, ColorUtils.setAlphaComponent(ink, 170));
        Typeface fb = ResourcesCompat.getFont(this, R.font.rubik_bold), fm = ResourcesCompat.getFont(this, R.font.rubik_medium);
        tfB = fb != null ? fb : Typeface.DEFAULT_BOLD;
        tfM = fm != null ? fm : Typeface.DEFAULT;

        // edge to edge, bars see-through: the tinted background runs under them
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if (android.os.Build.VERSION.SDK_INT >= 29) { getWindow().setNavigationBarContrastEnforced(false); getWindow().setStatusBarContrastEnforced(false); }
        if (android.os.Build.VERSION.SDK_INT >= 28) {   // draw into the camera cut-out area too: no black / other-coloured strip behind the status bar
            android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = android.os.Build.VERSION.SDK_INT >= 30
                    ? android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    : android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        androidx.core.view.WindowInsetsControllerCompat wc = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        wc.setAppearanceLightStatusBars(!night);
        wc.setAppearanceLightNavigationBars(!night);
        getWindow().setBackgroundDrawable(new ColorDrawable(tint(0)));

        // one see-through column on top of a full-screen backdrop: the backdrop also runs under the status and navigation bars, so they show the page itself
        backdrop = new Backdrop(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, in) -> {
            androidx.core.graphics.Insets s = in.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(s.left, s.top, s.right, s.bottom);
            return in;
        });

        // top row: Skip
        FrameLayout top = new FrameLayout(this);
        skip = new TextView(this);
        skip.setText("Skip");
        skip.setTextSize(15f);
        skip.setTypeface(tfB);
        skip.setTextColor(inkVar);
        skip.setGravity(Gravity.CENTER);
        skip.setPadding(dp(18), 0, dp(18), 0);
        skip.setBackground(ripple(0x00000000, dp(20), ColorUtils.setAlphaComponent(ink, 30)));
        skip.setOnClickListener(v -> finishTour());
        top.addView(skip, new FrameLayout.LayoutParams(-2, dp(40), Gravity.END | Gravity.CENTER_VERTICAL));
        if (whatsNew) {
            LinearLayout hd = new LinearLayout(this);
            hd.setOrientation(LinearLayout.VERTICAL);
            hd.setGravity(Gravity.CENTER_VERTICAL);
            TextView h1 = new TextView(this);
            h1.setText("What's new");
            h1.setTextSize(19f);
            h1.setTypeface(tfB);
            h1.setTextColor(ink);
            TextView h2 = new TextView(this);
            h2.setText("New features added in this update");
            h2.setTextSize(12.5f);
            h2.setTypeface(tfM);
            h2.setTextColor(inkVar);
            hd.addView(h1, new LinearLayout.LayoutParams(-2, -2));
            hd.addView(h2, new LinearLayout.LayoutParams(-2, -2));
            FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(-2, -1, Gravity.START | Gravity.CENTER_VERTICAL);
            hl.setMarginStart(dp(26));
            top.addView(hd, hl);
        }
        root.addView(top, new LinearLayout.LayoutParams(-1, dp(56)));
        ((FrameLayout.LayoutParams) skip.getLayoutParams()).setMarginEnd(dp(10));

        // the pages
        pager = new ViewPager2(this);
        pager.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        pager.setOffscreenPageLimit(1);
        pager.setAdapter(new PageAdapter());
        pager.setPageTransformer((page, pos) -> {
            if (!(page instanceof PageView)) return;
            PageView pv = (PageView) page;
            float ap = Math.min(1f, Math.abs(pos));
            float w = page.getWidth();
            pv.art.setTranslationX(-pos * w * 0.38f);
            pv.art.setScaleX(1f - 0.14f * ap);
            pv.art.setScaleY(1f - 0.14f * ap);
            pv.art.setAlpha(1f - 1.1f * ap < 0f ? 0f : 1f - 1.1f * ap);
            pv.texts.setTranslationX(pos * w * 0.22f);
            float ta = 1f - 1.7f * ap;
            pv.texts.setAlpha(ta < 0f ? 0f : ta);
        });
        pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override public void onPageScrolled(int position, float offset, int px) { follow(position + offset); }
            @Override public void onPageSelected(int p) { selected(p); }
            @Override public void onPageScrollStateChanged(int state) {
                if (state != ViewPager2.SCROLL_STATE_IDLE) return;
                for (int i = 0; i < N; i++) if (i != wantPlay && arts[i] != null) arts[i].rest();   // pages that are left stand still
            }
        });
        root.addView(pager, new LinearLayout.LayoutParams(-1, 0, 1f));

        // bottom bar: dots on the left, back + next on the right
        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        bottomBar.setPadding(dp(26), dp(8), dp(22), dp(16));
        dots = new Dots(this);
        bottomBar.addView(dots, new LinearLayout.LayoutParams(-2, -2));
        View gap = new View(this);
        bottomBar.addView(gap, new LinearLayout.LayoutParams(0, 1, 1f));

        back = new ImageView(this);
        back.setImageResource(R.drawable.ic_back);
        back.setColorFilter(ink);
        back.setScaleType(ImageView.ScaleType.CENTER);
        back.setContentDescription("Previous");
        GradientDrawable bc = new GradientDrawable();
        bc.setShape(GradientDrawable.OVAL);
        bc.setColor(ColorUtils.setAlphaComponent(ink, 22));
        back.setBackground(new RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(ink, 40)), bc, null));
        back.setOnClickListener(v -> goTo(pager.getCurrentItem() - 1));
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(dp(48), dp(48));
        bl.setMarginEnd(dp(10));
        bottomBar.addView(back, bl);

        next = new TextView(this);
        next.setText("Next");
        next.setTextSize(16f);
        next.setTypeface(tfB);
        next.setGravity(Gravity.CENTER);
        next.setMinWidth(dp(104));
        next.setPadding(dp(26), 0, dp(26), 0);
        pill = new GradientDrawable();
        pill.setCornerRadius(dp(24));
        pill.setColor(accent(0));
        GradientDrawable mask = new GradientDrawable();
        mask.setCornerRadius(dp(24));
        mask.setColor(Color.WHITE);
        next.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), pill, mask));
        next.setOnClickListener(v -> { if (pager.getCurrentItem() >= N - 1) finishTour(); else goTo(pager.getCurrentItem() + 1); });
        bottomBar.addView(next, new LinearLayout.LayoutParams(-2, dp(48)));
        root.addView(bottomBar, new LinearLayout.LayoutParams(-1, -2));

        FrameLayout frame = new FrameLayout(this);
        frame.addView(backdrop, new FrameLayout.LayoutParams(-1, -1));
        frame.addView(root, new FrameLayout.LayoutParams(-1, -1));
        setContentView(frame);
        int start = b != null ? Math.max(0, Math.min(N - 1, b.getInt("pg", 0))) : 0;
        if (start > 0) pager.setCurrentItem(start, false);
        follow(start);
        selected(start);
    }

    @Override protected void onSaveInstanceState(Bundle o) { super.onSaveInstanceState(o); o.putInt("pg", pager.getCurrentItem()); }

    private android.graphics.drawable.Drawable ripple(int fill, int radius, int rippleColor) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(radius);
        g.setColor(fill);
        GradientDrawable m = new GradientDrawable();
        m.setCornerRadius(radius);
        m.setColor(Color.WHITE);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), g, m);
    }

    /** called all the time while a finger moves the pages: everything that depends on the position follows it */
    private void follow(float pos) {
        int i = (int) Math.floor(pos);
        float f = pos - i;
        int j = Math.min(i + 1, N - 1);
        i = Math.max(0, Math.min(N - 1, i));
        int a = ColorUtils.blendARGB(accent(i), accent(j), f);
        backdrop.setPos(pos);
        pill.setColor(a);
        next.setTextColor(ColorUtils.calculateLuminance(a) > 0.40 ? 0xFF1B1B1B : Color.WHITE);
        dots.setPos(pos, a);
        float sa = 1f - Math.max(0f, Math.min(1f, pos - (N - 2)));
        skip.setAlpha(sa);
        skip.setEnabled(sa > 0.5f);
        skip.setVisibility(sa < 0.01f ? View.INVISIBLE : View.VISIBLE);
        float ba = Math.max(0f, Math.min(1f, pos));
        back.setAlpha(ba);
        back.setEnabled(ba > 0.5f);
        back.setClickable(ba > 0.5f);
    }

    /** the picture of page p starts now (not before the person goes there) */
    private void playArt(int p) {
        if (p < 0 || p >= N || wantPlay == p) return;   // already playing (Next started it at the click)
        wantPlay = p;
        if (arts[p] != null) arts[p].play();
    }

    private void selected(int p) {
        if (lastPage == p) return;
        playArt(p);
        boolean first = lastPage < 0;
        lastPage = p;
        if (!first && Profile.haptics(this)) pager.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        boolean last = p == N - 1;
        String want = last ? (whatsNew ? "Got it" : "Get started") : "Next";
        if (!want.contentEquals(next.getText())) {
            if (!first) TransitionManager.beginDelayedTransition(bottomBar);   // the button glides to its new width
            next.setText(want);
        }
    }

    /** the Next / back buttons: a long, soft slide made with a fake drag (the built-in smooth scroll is short and abrupt) */
    private void goTo(int target) {
        final int cur = pager.getCurrentItem();
        if (animating || target < 0 || target >= N || target == cur || pager.getWidth() == 0) return;
        if (!pager.beginFakeDrag()) { pager.setCurrentItem(target, true); return; }
        animating = true;
        pager.setUserInputEnabled(false);
        wantPlay = target;
        if (arts[target] != null) arts[target].play();   // Next clicked: this is the moment the picture starts
        final int dist = (target - cur) * pager.getWidth();
        ValueAnimator va = ValueAnimator.ofInt(0, dist);
        va.setDuration(ValueAnimator.areAnimatorsEnabled() ? 520 : 0);
        va.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));   // emphasized decelerate: quick start, long soft landing
        final int[] prev = {0};
        va.addUpdateListener(a -> {
            int v = (Integer) a.getAnimatedValue();
            pager.fakeDragBy(-(v - prev[0]));
            prev[0] = v;
        });
        va.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator an) { endDrag(); }
            @Override public void onAnimationCancel(android.animation.Animator an) { endDrag(); }
        });
        va.start();
    }

    private void endDrag() {
        try { pager.endFakeDrag(); } catch (Throwable ignored) { }
        pager.setUserInputEnabled(true);
        animating = false;
    }

    private void finishTour() {
        if (leaving) return;
        leaving = true;
        Utils.prefs(this).edit().putBoolean(DONE, true).putInt(SEEN, curVer(this)).apply();
        finish();
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    @Override public void onBackPressed() {
        int cur = pager.getCurrentItem();
        if (animating) return;
        if (cur > 0) goTo(cur - 1); else finishTour();
    }

    // ---------------- one page ----------------
    private final class PageView extends LinearLayout {
        final TourArt art;
        final LinearLayout texts;
        PageView(Context c, int i) {
            super(c);
            boolean land = Utils.isLand(c);
            int hDp = c.getResources().getConfiguration().screenHeightDp;
            final boolean shortWin = !land && hDp > 0 && hDp < 560;   // split screen / pop-up: smaller text, and the text scrolls instead of being cut
            setOrientation(land ? HORIZONTAL : VERTICAL);
            setClipChildren(false);
            setClipToPadding(false);
            art = new TourArt(c, pages[i], accent(i));
            art.autoplay = i == wantPlay;
            arts[i] = art;
            art.setContentDescription(TITLES[pages[i]].replace("\n", " "));
            texts = new LinearLayout(c);
            texts.setOrientation(VERTICAL);
            texts.setGravity(land ? Gravity.CENTER_VERTICAL : Gravity.TOP);
            texts.setPadding(dp(30), dp(land ? 0 : 10), dp(30), dp(land ? 0 : 8));
            TextView t = new TextView(c);
            int nl = TITLES[pages[i]].indexOf('\n');
            if (nl > 0) {   // two lines: the second one (the app name) in the page's colour
                android.text.SpannableString sp = new android.text.SpannableString(TITLES[pages[i]]);
                sp.setSpan(new android.text.style.ForegroundColorSpan(accent(i)), nl + 1, sp.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                t.setText(sp);
            } else t.setText(TITLES[pages[i]]);
            t.setTextSize(land ? 24f : shortWin ? 22f : 29f);
            t.setTypeface(tfB);
            t.setTextColor(ink);
            t.setLineSpacing(0f, 1.05f);
            TextView ds = new TextView(c);
            ds.setText(DESCS[pages[i]]);
            ds.setTextSize(shortWin ? 14f : 16f);
            ds.setTypeface(tfM);
            ds.setTextColor(inkVar);
            ds.setLineSpacing(0f, 1.18f);
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, -2);
            dl.topMargin = dp(10);
            texts.addView(t, new LinearLayout.LayoutParams(-1, -2));
            texts.addView(ds, dl);
            if (land) {
                addView(art, new LinearLayout.LayoutParams(0, -1, 1f));
                addView(texts, new LinearLayout.LayoutParams(0, -1, 1f));
            } else if (shortWin) {
                addView(art, new LinearLayout.LayoutParams(-1, 0, 1f));
                android.widget.ScrollView sv = new android.widget.ScrollView(c);
                sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
                sv.addView(texts, new android.widget.FrameLayout.LayoutParams(-1, -2));
                addView(sv, new LinearLayout.LayoutParams(-1, 0, 1.4f));
            } else {
                addView(art, new LinearLayout.LayoutParams(-1, 0, 1f));
                addView(texts, new LinearLayout.LayoutParams(-1, -2));
            }
        }
    }

    private final class PageAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override public int getItemCount() { return N; }
        @Override public int getItemViewType(int position) { return position; }   // every page has its own picture: one holder type per page
        @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
            PageView pv = new PageView(parent.getContext(), type);
            pv.setLayoutParams(new RecyclerView.LayoutParams(-1, -1));
            return new RecyclerView.ViewHolder(pv) { };
        }
        @Override public void onBindViewHolder(RecyclerView.ViewHolder h, int position) { }
    }

    // ---------------- the page background: not one flat colour but soft colour clouds and a few quiet shapes that follow the finger ----------------
    private final class Backdrop extends View {
        private final Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix m = new Matrix();
        private final RadialGradient cloud = new RadialGradient(0f, 0f, 1f, 0xFFFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP);
        private final RectF r = new RectF();
        private float pos, drift;
        private ValueAnimator va;

        Backdrop(Context c) { super(c); }

        void setPos(float p) { pos = p; invalidate(); }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (!ValueAnimator.areAnimatorsEnabled()) return;
            va = ValueAnimator.ofFloat(0f, 1f);
            va.setDuration(18000);
            va.setRepeatCount(ValueAnimator.INFINITE);
            va.setInterpolator(new android.view.animation.LinearInterpolator());
            va.addUpdateListener(a -> { drift = (Float) a.getAnimatedValue(); invalidate(); });
            va.start();
        }

        @Override protected void onDetachedFromWindow() {
            if (va != null) { va.cancel(); va = null; }
            super.onDetachedFromWindow();
        }

        private void cloud(Canvas c, float x, float y, float rad, int color, float alpha) {
            m.reset();
            m.setScale(rad, rad);
            m.postTranslate(x, y);
            cloud.setLocalMatrix(m);
            bp.setShader(cloud);
            bp.setColorFilter(new PorterDuffColorFilter(ColorUtils.setAlphaComponent(color, Math.round(255f * alpha)), PorterDuff.Mode.SRC_IN));
            c.drawCircle(x, y, rad, bp);
            bp.setShader(null);
            bp.setColorFilter(null);
        }

        // big shapes, a different place on every page (mostly inside the screen, only their outer part runs off). shape index: 0 cookie, 1 triangle, 2 sunny, 3 drop
        private final float[][][] CFG = {
                {{0.22f, 0.14f, 0.70f, 0}, {0.88f, 0.34f, 0.46f, 1}, {0.40f, 0.97f, 0.60f, 3}},
                {{0.80f, 0.12f, 0.68f, 2}, {0.12f, 0.36f, 0.46f, 3}, {0.78f, 0.96f, 0.60f, 1}},
                {{0.50f, 0.10f, 0.68f, 1}, {0.90f, 0.38f, 0.50f, 0}, {0.18f, 0.96f, 0.62f, 2}},
                {{0.84f, 0.14f, 0.64f, 3}, {0.14f, 0.34f, 0.48f, 0}, {0.70f, 0.97f, 0.60f, 2}},
                {{0.20f, 0.10f, 0.66f, 2}, {0.90f, 0.36f, 0.50f, 3}, {0.30f, 0.96f, 0.62f, 1}},
                {{0.18f, 0.12f, 0.62f, 3}, {0.86f, 0.30f, 0.52f, 2}, {0.55f, 0.97f, 0.66f, 0}},
                {{0.78f, 0.12f, 0.68f, 0}, {0.10f, 0.32f, 0.52f, 1}, {0.62f, 0.97f, 0.62f, 2}}};
        private final Path sp = new Path();
        /** only a shape that looks the same from every side may turn all the way round (cookie, sunny); the triangle and the drop just sway a little */
        private final float[] SPIN = {1f, 0f, 1f, 0f};

        private void shapes(Canvas c, float w, float h, int i, int j, float f, int ca, int cb) {
            float k = f * f * (3f - 2f * f);   // soft ease between the two pages
            for (int s = 0; s < 3; s++) {
                float[] A = CFG[Math.min(pages[Math.min(i, N - 1)], CFG.length - 1)][s], B = CFG[Math.min(pages[Math.min(j, N - 1)], CFG.length - 1)][s];
                float x = (A[0] + (B[0] - A[0]) * k) * w, y = (A[1] + (B[1] - A[1]) * k) * h;
                float size = (A[2] + (B[2] - A[2]) * k) * w * 0.82f;
                float spin = SPIN[(int) A[3]] + (SPIN[(int) B[3]] - SPIN[(int) A[3]]) * k;   // 1 = may turn round, 0 = light sway only
                float turn = 360f * drift * (s == 1 ? -1f : 1f) + (i + k) * 55f;
                float sway = 7f * (float) Math.sin(2.0 * Math.PI * (drift * 2f + s * 0.33f));
                float rot = spin * turn + (1f - spin) * sway;
                float bob = (float) Math.sin(2.0 * Math.PI * (drift * (s + 1) + s * 0.3f)) * w * 0.012f;
                MShape.build(sp, x + bob, y - bob, size / 2f, rot, MShape.ALL[(int) A[3]], MShape.ALL[(int) B[3]], k);
                int col = ColorUtils.blendARGB(ca, cb, s == 1 ? 1f : 0f);
                bp.setStyle(Paint.Style.FILL);
                float al = (night ? 0.11f : 0.12f) * (s == 2 ? 0.85f : 1f);   // soft: strongest at the top-left, fading out to the far side
                bp.setShader(new LinearGradient(x - size / 2f, y - size / 2f, x + size / 2f, y + size / 2f,
                        ColorUtils.setAlphaComponent(col, Math.round(255f * al)), ColorUtils.setAlphaComponent(col, Math.round(255f * al * 0.25f)), Shader.TileMode.CLAMP));
                c.drawPath(sp, bp);
                bp.setShader(null);
            }
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            int i = Math.max(0, Math.min(N - 1, (int) Math.floor(pos)));
            int j = Math.min(i + 1, N - 1);
            float f = Math.max(0f, Math.min(1f, pos - i));
            int base = ColorUtils.blendARGB(tint(i), tint(j), f);
            int a = ColorUtils.blendARGB(accent(i), accent(j), f);
            int a2 = accent(Math.min(N - 1, j + 1)), a0 = accent(Math.max(0, i - 1));
            // base colour with a gentle top-to-bottom wash
            bp.setStyle(Paint.Style.FILL);
            bp.setShader(new LinearGradient(0f, 0f, 0f, h, ColorUtils.blendARGB(base, a, night ? 0.06f : 0.035f), base, Shader.TileMode.CLAMP));
            c.drawRect(0f, 0f, w, h, bp);
            bp.setShader(null);
            float dx = (float) Math.sin(2.0 * Math.PI * drift) * w * 0.03f, dy = (float) Math.cos(2.0 * Math.PI * drift) * h * 0.015f;
            float k = night ? 0.65f : 1f;
            // big soft colour clouds: they slide a little slower than the pages
            cloud(c, w * 0.95f - pos * w * 0.05f + dx, h * 0.08f + dy, w * 0.85f, a, 0.20f * k);
            cloud(c, w * 0.02f - pos * w * 0.03f - dx, h * 0.58f - dy, w * 0.75f, a2, 0.13f * k);
            cloud(c, w * 0.98f - pos * w * 0.07f - dx, h * 0.98f + dy, w * 0.65f, a0, 0.15f * k);
            shapes(c, w, h, i, j, f, a, a2);
        }
    }

    // ---------------- the dots: the current one is a pill that stretches and slides with the finger ----------------
    private final class Dots extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final float dot, gap, pillW;
        private final int off;
        private float pos;
        private int on;

        Dots(Context c) {
            super(c);
            float dn = c.getResources().getDisplayMetrics().density;
            dot = 8f * dn; gap = 7f * dn; pillW = 26f * dn;
            off = ColorUtils.setAlphaComponent(MaterialColors.getColor(c, com.google.android.material.R.attr.colorOnSurface, Color.BLACK), 55);
        }
        void setPos(float pos, int accentColor) { this.pos = pos; this.on = accentColor; invalidate(); }

        @Override protected void onMeasure(int wm, int hm) {
            setMeasuredDimension(Math.round(N * dot + (N - 1) * gap + (pillW - dot)), Math.round(dot));
        }

        @Override protected void onDraw(Canvas c) {
            float x = 0f;
            for (int i = 0; i < N; i++) {
                float w = Math.max(0f, 1f - Math.abs(pos - i));
                float wd = dot + (pillW - dot) * w;
                p.setColor(ColorUtils.blendARGB(off, on, w));
                r.set(x, 0f, x + wd, dot);
                c.drawRoundRect(r, dot / 2f, dot / 2f, p);
                x += wd + gap;
            }
        }
    }
}
