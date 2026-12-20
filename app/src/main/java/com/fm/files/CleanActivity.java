package com.fm.files;

import android.animation.Animator;
import android.graphics.Matrix;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.ColorUtils;
import androidx.core.widget.TextViewCompat;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.fm.files.CleanScan.Row;

/**
 * Clean. Opens directly on the cards: Large files (100 MB+), Duplicate photos, Duplicate videos, Large apps. Each card shows a preview
 * of up to 5 files (the last tile says "+N" when there are more) with the size written UNDER each tile, and a ">" arrow at the right of its heading.
 * A tap on the heading or on a preview opens the list page of that card (CleanListActivity): there the files are ticked and moved to the Bin.
 * Large apps: the sizes are the ones the home screen's Apps section already worked out (BrowserActivity.warmApps, one shared cache);
 * a tap opens their list page (CleanAppsActivity) here in Clean: tap an app there to uninstall it.
 * The result is prepared in the background (CleanScan, also quietly after the app starts), so this screen opens with it already there.
 */
public class CleanActivity extends FmActivity {
    @Override protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Utils.noSplitLand(base)); }   // split screen: never the horizontal layout
    private static class Cat {
        int idx; String title, empty; int icon;
        boolean dup;
        MaterialCardView card; TextView sub; ImageView chev; LinearLayout preview;
        List<Row> rows;
    }

    private static final int PREVIEW = 5;   // files shown in a card

    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService ex = Executors.newSingleThreadExecutor();
    private final Cat[] cats = new Cat[2];

    private CleanScan.Result res;
    private boolean alive = true, listOpened, appsOpened;
    private Cat appCat;                                   // the Large apps card (it has no CleanScan rows)
    private final Runnable appsListener = () -> h.post(this::loadApps);   // the home warm-up has (re)measured the apps

    private static final String K_SCROLL = "scroll";
    private static List<BrowserActivity.LargeApp> bigApps;   // null = the cached sizes are not read yet
    private LinearLayout content, cardsHost;
    private ScrollView scroll;

    private final CleanScan.Listener listener = r -> {
        if (!alive) return;
        if (res == null) { res = r; showData(); return; }   // first scan finished
        CleanScan.prune(r);
        res = r;
        quietRefresh();                                      // quiet refresh with newer numbers (never in the middle of the entrance)
    };

    // The entrance animation (cards rising in) must always be seen to its end.
    // After the app was started the stored result is "old" (CleanScan.load gives it ver -1), so the FIRST visit also runs a full scan; when that
    // scan finished in the middle of the entrance, its refresh rebuilt the cards and the animation
    // seemed not to play (later visits have a fresh result, no scan, no refresh: they looked fine). Now the refresh waits until the entrance is over,
    // and when nothing visible changed it does not rebuild the cards at all.
    private long enterUntil;                                // uptime (ms) until which an entrance animation is still playing
    private long shownSig = Long.MIN_VALUE;                 // what the cards on screen were built from
    private final Runnable refreshTask = () -> {
        if (!alive || res == null) return;
        long sig = cardsSig(res);
        if (sig == shownSig && cats[0] != null && cats[0].card != null) {
            if (cats[0] != null) cats[0].rows = res.rows.get(0);   // same files, same numbers: the cards stay as they are (no rebuild, no flicker)
            if (cats[1] != null) cats[1].rows = CleanScan.dupRows(res);
        } else showCards(false);
    };

    private void markEntering(long ms) { enterUntil = Math.max(enterUntil, android.os.SystemClock.uptimeMillis() + ms); }

    private void quietRefresh() {
        h.removeCallbacks(refreshTask);
        long wait = enterUntil - android.os.SystemClock.uptimeMillis();
        if (wait > 0) h.postDelayed(refreshTask, wait + 40);   // the entrance finishes first, the newer numbers follow
        else refreshTask.run();
    }

    /** a number that changes when anything the three cards show changes (counts, sizes, the files) */
    private static long cardsSig(CleanScan.Result r) {
        long s = 17;
        for (int k = 0; k < 3; k++) {
            List<Row> l = r.rows.get(k);
            s = s * 31 + r.count[k]; s = s * 31 + r.total[k]; s = s * 31 + l.size();
            for (Row x : l) s = s * 31 + x.f.getPath().hashCode();
        }
        return s;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Utils.bars(this);
        build();
        if (!Utils.hasAccess(this)) {
            Toast.makeText(this, "Allow All files access first", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        CleanScan.listen(listener);
        BrowserActivity.addAppsListener(appsListener);
        if (BrowserActivity.appSizesKnown()) loadApps();                   // the home screen has measured the apps already: just read them
        else BrowserActivity.warmApps(getApplicationContext());            // not yet: the SAME shared run starts (never a second one); the listener fires when it is done
        CleanScan.Result r = CleanScan.get(this);
        if (r != null) {
            res = r;
            CleanScan.prune(r);                                 // (a list page may have moved files to the Bin meanwhile)
            showCards(b == null);                               // the stored cards are there at once
            if (b != null) {
                final int sy = b.getInt(K_SCROLL);
                scroll.post(() -> scroll.scrollTo(0, sy));
            }
            if (CleanScan.stale(r)) CleanScan.start(this);      // large files / duplicates are refreshed quietly when they are old
        } else {
            showSkeleton();                                     // nothing stored yet: placeholders while the first scan runs
            CleanScan.start(this);
        }
    }

    // Usage access: the Large apps card needs it for the real app sizes (data + cache, like Settings)
    private boolean usageAsked, usagePrompted;
    private void askUsage() {
        if (isFinishing() || isDestroyed()) return;
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("Allow usage access")
                .setMessage("To show the real size of each app (with its data and cache) in Large apps, allow Usage access for this app in Settings.")
                .setPositiveButton("Open settings", (d, w) -> {
                    usageAsked = true;
                    try { startActivity(new Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS, android.net.Uri.parse("package:" + getPackageName()))); }
                    catch (Exception e) {
                        try { startActivity(new Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS)); } catch (Exception e2) { Toast.makeText(this, "Not available", Toast.LENGTH_SHORT).show(); }
                    }
                })
                .setNegativeButton("Not now", (d, w) -> Utils.prefs(this).edit().putBoolean("usage_skip", true).apply())
                .show();
    }
    private void refreshAppSizes() {
        BrowserActivity.rewarmApps(getApplicationContext(), () -> h.post(this::loadApps));   // runs after the measurement that already has the real sizes
    }

    @Override protected void onResume() {
        super.onResume();
        if (Utils.USAGE_ACCESS) {
            if (usageAsked) { usageAsked = false; Utils.resetUsage(); if (Utils.hasUsageAccess(this)) refreshAppSizes(); }
            else if (!usagePrompted) {
                Utils.resetUsage();
                if (!Utils.hasUsageAccess(this) && !Utils.prefs(this).getBoolean("usage_skip", false)) { usagePrompted = true; h.postDelayed(this::askUsage, 700); }
            }
        }
        // back from another page: the refresh waits until that page's slide-out animation is over
        if (appsOpened || listOpened) h.postDelayed(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (appsOpened) { appsOpened = false; loadApps(); }   // back from the Large apps list: an app may have been uninstalled
            if (listOpened) {   // back from a list page: files may have gone to the Bin, the previews and numbers follow
                listOpened = false;
                CleanScan.Result r = CleanScan.get(this);
                if (r != null) { CleanScan.prune(r); res = r; showCards(false); }
            }
        }, PageAnim.settleMs(this));   // the phone's real page-animation length
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt(K_SCROLL, scroll == null ? 0 : scroll.getScrollY());
    }

    @Override protected void onDestroy() {
        alive = false; CleanScan.unlisten(listener); BrowserActivity.removeAppsListener(appsListener); h.removeCallbacksAndMessages(null); ex.shutdownNow(); super.onDestroy();
    }

    // ------------------------------------------------------------------ UI helpers
    private int dp(float v) { return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics())); }
    private int onSurface() { return MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, 0xFF000000); }
    private int onSurfaceVar() { return MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF666666); }
    private int primary() { return Utils.primary(this); }

    private TextView text(String s, float sp, boolean bold, int col) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(col);
        if (bold) t.setTypeface(getResources().getFont(R.font.rubik_bold));
        return t;
    }

    /** width the file tiles may use: the whole screen */
    private int cardsAreaW() { return getResources().getDisplayMetrics().widthPixels; }

    private void build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        MaterialToolbar tb = new MaterialToolbar(this);
        tb.setTitle("Clean");
        tb.setTitleTextAppearance(this, R.style.ToolbarTitleSmall);
        tb.setNavigationIcon(R.drawable.ic_back);
        tb.setNavigationOnClickListener(v -> finish());
        root.addView(tb, new LinearLayout.LayoutParams(-1, dp(Utils.isLand(this) ? 40 : 56)));

        FrameLayout body = new FrameLayout(this);
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1f));

        scroll = new ScrollView(this);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setClipToPadding(false);
        scroll.setPadding(0, 0, 0, dp(24));
        body.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(4), dp(16), dp(8));
        scroll.addView(content, new ViewGroup.LayoutParams(-1, -2));

        cardsHost = new LinearLayout(this);
        cardsHost.setOrientation(LinearLayout.VERTICAL);
        content.addView(cardsHost, new LinearLayout.LayoutParams(-1, -2));

        setContentView(root);
    }

    // ------------------------------------------------------------------ first scan: shimmering placeholders instead of an empty screen
    private void showSkeleton() {
        cardsHost.removeAllViews();
        for (int i = 0; i < 3; i++) {
            Skeleton k = new Skeleton(this);
            cardsHost.addView(k, cardLp());
        }
    }

    /** a card-shaped placeholder: round badge, two text bars and five tiles, with a soft light sweeping across (still when animations are off) */
    static class Skeleton extends View {
        private final Paint bgP = new Paint(Paint.ANTI_ALIAS_FLAG), barP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final float dp;
        private final int base, light;
        private final Matrix mx = new Matrix();
        private LinearGradient grad;
        private ValueAnimator va;
        private float ph = -1f;

        Skeleton(Context c) {
            super(c);
            dp = c.getResources().getDisplayMetrics().density;
            int surf = Utils.surface(c), on = MaterialColors.getColor(c, com.google.android.material.R.attr.colorOnSurface, 0xFF000000);
            bgP.setColor(MaterialColors.layer(surf, on, 0.05f));
            base = MaterialColors.layer(surf, on, 0.09f);
            light = MaterialColors.layer(surf, on, 0.17f);
            barP.setColor(base);
            setMinimumHeight(Math.round(176 * dp));
        }

        @Override protected void onMeasure(int w, int h) {
            setMeasuredDimension(MeasureSpec.getSize(w), Math.round(176 * dp));
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            grad = new LinearGradient(0, 0, w * 0.55f, 0, new int[]{base, light, base}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
            barP.setShader(ValueAnimator.areAnimatorsEnabled() ? grad : null);
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (!ValueAnimator.areAnimatorsEnabled()) return;
            va = ValueAnimator.ofFloat(0f, 1f);
            va.setDuration(1400); va.setRepeatCount(ValueAnimator.INFINITE); va.setInterpolator(new LinearInterpolator());
            va.addUpdateListener(a -> { ph = (float) a.getAnimatedValue(); invalidate(); });
            va.start();
        }

        @Override protected void onDetachedFromWindow() {
            if (va != null) { va.cancel(); va = null; }
            super.onDetachedFromWindow();
        }

        private void bar(Canvas c, float l, float t, float w, float hh, float rad) {
            r.set(l * dp, t * dp, (l + w) * dp, (t + hh) * dp);
            c.drawRoundRect(r, rad * dp, rad * dp, barP);
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth();
            r.set(0, 0, w, getHeight());
            c.drawRoundRect(r, 18 * dp, 18 * dp, bgP);
            if (grad != null && ph >= 0f) {   // the light travels from before the left edge to beyond the right edge
                mx.setTranslate(-w * 0.55f + ph * (w * 1.55f), 0f);
                grad.setLocalMatrix(mx);
            }
            c.drawCircle(16 * dp + 22 * dp, 14 * dp + 36 * dp, 22 * dp, barP);          // badge
            bar(c, 16 + 44 + 14, 26, 130, 14, 7);                                        // title
            bar(c, 16 + 44 + 14, 48, 90, 11, 5.5f);                                      // sub line
            float size = Math.min(76 * dp, (w - 64 * dp - 8 * dp * 4) / 5f);
            for (int i = 0; i < 5; i++) {                                                // tiles
                float l = 16 * dp + i * (size + 8 * dp), t = 86 * dp;
                r.set(l, t, l + size, t + size);
                c.drawRoundRect(r, 12 * dp, 12 * dp, barP);
            }
        }
    }

    // ------------------------------------------------------------------ the result
    /** the first scan is done: the cards come in */
    private void showData() { showCards(true); }

    /** the three cards (large files, duplicate photos, duplicate videos) */
    private void showCards(boolean animate) {
        buildCards(false);   // the cards simply appear: no entrance animation
        shownSig = cardsSig(res);
    }

    // ------------------------------------------------------------------ the cards: heading with ">" and a preview of up to 5 files
    private void buildCards(boolean animate) {
        String[] titles = {"Large files", "Duplicate photos & videos"};
        String[] empties = {"No file is bigger than 100 MB", "No duplicate photos or videos"};
        int[] icons = {R.drawable.ic_large_file, R.drawable.ic_image};
        cardsHost.removeAllViews();
        for (int i = 0; i < 2; i++) {
            final Cat c = new Cat();
            cats[i] = c;
            c.idx = i; c.rows = i == 0 ? res.rows.get(0) : CleanScan.dupRows(res);
            c.title = titles[i]; c.icon = icons[i]; c.empty = empties[i]; c.dup = i != CleanScan.LARGE;
            View head = makeCard(c, c.title, c.icon);
            cardsHost.addView(c.card, cardLp());
            head.setOnClickListener(v -> openList(c));
            fillCard(c);
        }
        buildAppsCard(false);
    }

    // ------------------------------------------------------------------ Large apps card (reads the sizes the home screen already measured)
    private void buildAppsCard(boolean animate) {
        final Cat c = new Cat();
        appCat = c;
        c.idx = 3; c.title = "Large apps"; c.icon = R.drawable.ic_apps; c.empty = "No app is bigger than 100 MB";
        View head = makeCard(c, c.title, c.icon);
        cardsHost.addView(c.card, cardLp());
        head.setOnClickListener(v -> openApps());
        fillAppsCard();
    }

    /** reads the cached app sizes on the background thread (no measuring: BrowserActivity.largeAppsCached only looks them up) and fills the card */
    private void loadApps() {
        if (!alive) return;
        final Context app = getApplicationContext();
        try {
            ex.execute(() -> {
                final List<BrowserActivity.LargeApp> l = BrowserActivity.largeAppsCached(app);
                h.post(() -> { if (!alive) return; bigApps = l; fillAppsCard(); });
            });
        } catch (Throwable ignored) { Utils.log(ignored); }   // the screen is closing
    }

    /** sub line, ">" and the preview tiles (app icon, size under it; up to 5, the last says "+N") */
    private void fillAppsCard() {
        final Cat c = appCat;
        if (c == null || c.card == null) return;
        c.preview.removeAllViews();
        final List<BrowserActivity.LargeApp> l = bigApps;
        if (l == null || l.isEmpty()) {
            c.sub.setText(l == null ? "Checking apps…" : c.empty);
            c.chev.setVisibility(View.INVISIBLE);
            c.preview.setVisibility(View.GONE);
            return;
        }
        long total = 0;
        for (BrowserActivity.LargeApp a : l) total += a.size;
        c.sub.setText(l.size() + (l.size() == 1 ? " app · " : " apps · ") + Utils.fmt(total));
        c.chev.setVisibility(View.VISIBLE);
        c.preview.setVisibility(View.VISIBLE);
        int gap = dp(8);
        int sw = cardsAreaW();
        int size = Math.min(dp(76), (sw - dp(64) - gap * (PREVIEW - 1)) / PREVIEW);
        int n = Math.min(PREVIEW, l.size());
        for (int i = 0; i < n; i++) {
            BrowserActivity.LargeApp a = l.get(i);
            int more = i == PREVIEW - 1 ? l.size() - n : 0;   // the last tile says how many more there are
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, -2);
            if (i > 0) lp.setMarginStart(gap);
            c.preview.addView(item(appTile(a, size, more), size, more > 0 ? null : Utils.fmt(a.size)), lp);
        }
    }

    /** a tap on the heading, the ">" or a tile of the Large apps card: its list page (CleanAppsActivity), here in Clean */
    private void openApps() {
        if (bigApps == null || bigApps.isEmpty()) return;   // an empty card (no arrow) does not open anything
        appsOpened = true;
        startActivity(new Intent(this, CleanAppsActivity.class));
    }

    /** one preview tile for an app: rounded tile with its icon; "+N" (last tile) on it. The size is written under the tile (see item) */
    private View appTile(BrowserActivity.LargeApp a, int size, int more) {
        FrameLayout t = roundTile();
        t.setBackground(null);   // the app's own icon, no tile colour behind it
        ImageView im = new ImageView(this);
        im.setScaleType(ImageView.ScaleType.FIT_CENTER);
        im.setPadding(size / 8, size / 8, size / 8, size / 8);
        android.graphics.drawable.Drawable d = a.icon.getConstantState() != null ? a.icon.getConstantState().newDrawable() : a.icon;
        im.setImageDrawable(d);
        t.addView(im, new FrameLayout.LayoutParams(-1, -1));
        if (more > 0) addMore(t, more);
        t.setOnClickListener(v -> openApps());
        return t;
    }

    /** a preview tile with its size OUTSIDE it: the tile (square) and, under it, the size in small text. caption null = no text (the "+N" tile) */
    private View item(View tile, int size, String caption) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(tile, new LinearLayout.LayoutParams(size, size));
        if (caption != null) {
            TextView t = text(caption, 11, false, onSurfaceVar());
            t.setSingleLine(true);
            t.setGravity(Gravity.CENTER);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(t, 8, 11, 1, TypedValue.COMPLEX_UNIT_SP);   // long sizes ("999 MB") shrink instead of being cut
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, -2);
            lp.topMargin = dp(4);
            col.addView(t, lp);
        }
        return col;
    }

    /** the rounded square every preview tile starts from (12 dp corners, tonal background, ripple) */
    private FrameLayout roundTile() {
        FrameLayout t = new FrameLayout(this);
        t.setBackgroundColor(Utils.storageCardColor(this));
        t.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(12)); }
        });
        t.setClipToOutline(true);
        TypedValue tv = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) t.setForeground(getDrawable(tv.resourceId));
        return t;
    }

    /** dark scrim with "+N" over a tile: N more files / apps are behind it */
    private void addMore(FrameLayout t, int more) {
        View scrim = new View(this);
        scrim.setBackgroundColor(0x99000000);
        t.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
        TextView m = text(more > 999 ? "999+" : "+" + more, 15, true, Color.WHITE);
        m.setGravity(Gravity.CENTER);
        t.addView(m, new FrameLayout.LayoutParams(-1, -1));
    }

    /** the shell of a card: rounded card, header row (icon badge, title, sub line, ">") and a row for the preview tiles; returns the header row */
    private View makeCard(Cat c, String title, int iconRes) {
        c.card = new MaterialCardView(this);
        c.card.setCardBackgroundColor(Utils.cardColor(this));
        c.card.setCardElevation(0f);
        c.card.setRadius(dp(18));
        c.card.setStrokeWidth(0);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        c.card.addView(col, new ViewGroup.LayoutParams(-1, -2));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(16), dp(14), dp(12), dp(14));
        head.setMinimumHeight(dp(72));
        TypedValue tv = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) head.setBackgroundResource(tv.resourceId);
        col.addView(head, new LinearLayout.LayoutParams(-1, -2));

        FrameLayout badge = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor((primary() & 0x00FFFFFF) | 0x24000000);
        badge.setBackground(bg);
        ImageView ic = new ImageView(this);
        ic.setImageResource(iconRes);
        ic.setColorFilter(primary());
        badge.addView(ic, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        head.addView(badge, new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lx = new LinearLayout.LayoutParams(0, -2, 1f);
        lx.setMarginStart(dp(14));
        head.addView(tx, lx);
        TextView ttl = text(title, 15, false, onSurface());   // card heading: medium weight (the bold one was too heavy)
        ttl.setTypeface(getResources().getFont(R.font.rubik_medium));
        tx.addView(ttl);
        c.sub = text("", 13, false, onSurfaceVar());
        tx.addView(c.sub);

        c.chev = new ImageView(this);   // ">" at the right of the heading
        c.chev.setImageResource(R.drawable.ic_chevron_right);
        c.chev.setColorFilter(onSurfaceVar());
        head.addView(c.chev, new LinearLayout.LayoutParams(dp(24), dp(24)));

        c.preview = new LinearLayout(this);
        c.preview.setOrientation(LinearLayout.HORIZONTAL);
        c.preview.setPadding(dp(16), 0, dp(16), dp(14));
        c.preview.setVisibility(View.GONE);
        col.addView(c.preview, new LinearLayout.LayoutParams(-1, -2));
        return head;
    }

    private LinearLayout.LayoutParams cardLp() {
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
        cp.bottomMargin = dp(10);
        return cp;
    }

    private void setCardSub(Cat c) {
        int n = c.dup ? CleanScan.dupCount(res) : res.count[c.idx];
        long tot = c.dup ? CleanScan.dupTotal(res) : res.total[c.idx];
        c.sub.setText(n <= 0 ? c.empty
                : n + (n == 1 ? (c.dup ? " duplicate · " : " file · ") : (c.dup ? " duplicates · " : " files · ")) + Utils.fmt(tot));
    }

    /** sub line, ">" and the preview tiles (up to 5; with fewer files there are fewer tiles; nothing at all when the card is empty) */
    private void fillCard(final Cat c) {
        setCardSub(c);
        boolean has = !c.rows.isEmpty();
        c.chev.setVisibility(has ? View.VISIBLE : View.INVISIBLE);
        c.preview.removeAllViews();
        c.preview.setVisibility(has ? View.VISIBLE : View.GONE);
        if (!has) return;

        // large files: one tile per file; duplicates: one tile per group (its first file), with the number of files of the group on it
        List<Row> shown = new ArrayList<>();
        Map<Integer, Integer> groupSize = new LinkedHashMap<>();
        int items;
        if (c.dup) {
            for (Row r : c.rows) {
                Integer k = groupSize.get(r.group);
                if (k == null) { groupSize.put(r.group, 1); if (shown.size() < PREVIEW) shown.add(r); }
                else groupSize.put(r.group, k + 1);
            }
            items = groupSize.size();
        } else {
            for (int i = 0; i < c.rows.size() && i < PREVIEW; i++) shown.add(c.rows.get(i));
            items = Math.max(c.rows.size(), res.count[c.idx]);
        }
        int gap = dp(8);
        int sw = cardsAreaW();
        int size = Math.min(dp(76), (sw - dp(64) - gap * (PREVIEW - 1)) / PREVIEW);
        for (int i = 0; i < shown.size(); i++) {
            Row r = shown.get(i);
            int more = i == PREVIEW - 1 ? items - shown.size() : 0;   // the last tile says how many more there are
            int n = c.dup ? groupSize.get(r.group) : 1;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, -2);
            if (i > 0) lp.setMarginStart(gap);
            String cap = !c.dup && more == 0 ? Utils.fmt(r.size) : null;   // large files: the size is written under the tile, not on it
            c.preview.addView(item(tile(c, r, size, n, more), size, cap), lp);
        }
    }

    /** one preview tile: rounded thumbnail (photo / video frame, otherwise a file icon); "xN" (duplicates) or "+N" (last tile) on it. The size of a large file is NOT on the tile: see item() */
    private View tile(final Cat c, Row r, int size, int n, int more) {
        FrameLayout t = roundTile();

        ImageView im = new ImageView(this);
        String ext = CleanScan.ext(r.f.getName());
        if (CleanScan.has(CleanScan.IMG, ext) || CleanScan.has(CleanScan.VID, ext)) {
            im.setScaleType(ImageView.ScaleType.CENTER_CROP);
            com.bumptech.glide.Glide.with(this).load(r.f).centerCrop().transition(com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions.withCrossFade(180)).into(im);   // the picture fades in
        } else {
            im.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            im.setPadding(size / 5, size / 5, size / 5, size / 5);
            im.setImageResource(CleanScan.iconOf(r.f.getName()));
        }
        t.addView(im, new FrameLayout.LayoutParams(-1, -1));

        if (more > 0) {
            addMore(t, more);
        } else {
            String lab = c.dup && n > 1 ? "\u00d7" + n : null;   // duplicates: how many identical files the group has
            if (lab != null) {
                TextView l = text(lab, 10, true, Color.WHITE);
                l.setSingleLine(true);
                l.setPadding(dp(5), dp(1), dp(5), dp(1));
                GradientDrawable pill = new GradientDrawable();
                pill.setCornerRadius(dp(6));
                pill.setColor(0x99000000);
                l.setBackground(pill);
                FrameLayout.LayoutParams ll = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
                ll.setMargins(dp(4), 0, 0, dp(4));
                t.addView(l, ll);
            }
        }
        t.setOnClickListener(v -> openList(c));
        return t;
    }

    /** a tap on the heading, the ">" or a preview tile opens the list page of this card (there the files are ticked and moved to the Bin) */
    private void openList(Cat c) {
        if (c.rows.isEmpty()) return;
        listOpened = true;
        startActivity(new Intent(this, CleanListActivity.class).putExtra(CleanListActivity.EXTRA_CAT, c.idx));
    }
}
