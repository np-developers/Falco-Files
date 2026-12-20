package com.fm.files;

import android.content.Context;
import android.content.Intent;
import android.graphics.Outline;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The list page of the Large apps card on Clean (opens from the heading's ">", the "+N" tile or any app tile). It lists the apps of 100 MB
 * and more, biggest first, in a rounded card like the other list pages. Tap an app to uninstall it (the normal system question follows);
 * back on this page the list is read again, so the app that is gone is gone from the list too.
 * Nothing is measured here: the sizes come from the cache the home screen's Apps section already filled (BrowserActivity.largeAppsCached).
 */
public class CleanAppsActivity extends FmActivity {
    @Override protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Utils.noSplitLand(base)); }   // split screen: never the horizontal layout
    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService ex = Executors.newSingleThreadExecutor();
    private boolean alive = true, uninstalling;
    private TextView sub, empty;
    private MaterialCardView card;
    private LinearLayout list, content;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Utils.bars(this);
        build();
        load();
    }

    @Override protected void onResume() {
        super.onResume();
        if (uninstalling) { uninstalling = false; load(); }   // back from the uninstall screen
    }

    @Override protected void onDestroy() {
        alive = false; h.removeCallbacksAndMessages(null); ex.shutdownNow(); super.onDestroy();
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

    private void build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        MaterialToolbar tb = new MaterialToolbar(this);
        tb.setTitle("Large apps");
        tb.setTitleTextAppearance(this, R.style.ToolbarTitleSmall);
        tb.setNavigationIcon(R.drawable.ic_back);
        tb.setNavigationOnClickListener(v -> finish());
        root.addView(tb, new LinearLayout.LayoutParams(-1, dp(Utils.isLand(this) ? 40 : 56)));

        FrameLayout body = new FrameLayout(this);
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1f));

        ScrollView scroll = new ScrollView(this);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setClipToPadding(false);
        scroll.setPadding(0, 0, 0, dp(24));
        body.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(Utils.isLand(this) ? 80 : 16), dp(4), dp(Utils.isLand(this) ? 80 : 16), dp(8));
        scroll.addView(content, new ViewGroup.LayoutParams(-1, -2));

        sub = text("", 13, false, onSurfaceVar());
        sub.setPadding(0, dp(10), 0, dp(18));   // air between the count line and the card
        content.addView(sub, new LinearLayout.LayoutParams(-1, -2));

        card = new MaterialCardView(this);
        card.setCardBackgroundColor(Utils.cardColor(this));
        card.setCardElevation(0f);
        card.setRadius(dp(18));
        card.setStrokeWidth(0);
        card.setVisibility(View.GONE);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(6), 0, dp(6));
        card.addView(list, new ViewGroup.LayoutParams(-1, -2));
        content.addView(card, new LinearLayout.LayoutParams(-1, -2));

        empty = text("No app is bigger than 100 MB", 14, false, onSurfaceVar());
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(0, dp(72), 0, 0);
        empty.setVisibility(View.GONE);
        content.addView(empty, new LinearLayout.LayoutParams(-1, -2));

        setContentView(root);
    }

    // ------------------------------------------------------------------ the list
    /** reads the cached sizes on the background thread (nothing is measured) and fills the list */
    private void load() {
        final Context app = getApplicationContext();
        try {
            ex.execute(() -> {
                final List<BrowserActivity.LargeApp> l = BrowserActivity.largeAppsCached(app);
                h.post(() -> { if (alive) show(l); });
            });
        } catch (Throwable ignored) { Utils.log(ignored); }   // the screen is closing
    }

    private void show(List<BrowserActivity.LargeApp> l) {
        list.removeAllViews();
        if (l.isEmpty()) {
            Motion.showSoft(sub, false);
            Motion.showSoft(card, false);
            Motion.showSoft(empty, true);
            return;
        }
        long total = 0;
        for (BrowserActivity.LargeApp a : l) total += a.size;
        sub.setText(l.size() + (l.size() == 1 ? " app · " : " apps · ") + Utils.fmt(total));
        Motion.showSoft(sub, true);
        Motion.showSoft(empty, false);
        Motion.showSoft(card, true);
        for (int i = 0; i < l.size(); i++) {
            list.addView(rowView(l.get(i)), new LinearLayout.LayoutParams(-1, -2));
            if (i < l.size() - 1) {   // thin line between two apps: starts where the name starts (icon width + gaps stay free on the left)
                View div = new View(this);
                div.setBackgroundColor((onSurface() & 0x00FFFFFF) | 0x1F000000);
                LinearLayout.LayoutParams ld = new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.5f)));
                ld.setMarginStart(dp(16 + 52 + 12));   // row padding + icon + gap = same left edge as the app name
                ld.setMarginEnd(dp(16));
                list.addView(div, ld);
            }
        }
    }

    private View rowView(final BrowserActivity.LargeApp a) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(6), dp(8), dp(6));
        TypedValue tv = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) row.setBackgroundResource(tv.resourceId);

        ImageView th = new ImageView(this);   // rounded tile, like the thumbnails on the other list pages
        th.setScaleType(ImageView.ScaleType.FIT_CENTER);
        th.setPadding(dp(8), dp(8), dp(8), dp(8));   // the app's own icon (a bit smaller: the row keeps its height), no tile colour behind it
        th.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(12)); }
        });
        th.setClipToOutline(true);
        th.setImageDrawable(a.icon.getConstantState() != null ? a.icon.getConstantState().newDrawable() : a.icon);
        row.addView(th, new LinearLayout.LayoutParams(dp(52), dp(52)));

        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lx = new LinearLayout.LayoutParams(0, -2, 1f);
        lx.setMarginStart(dp(12)); lx.setMarginEnd(dp(8));
        row.addView(tx, lx);
        TextView n = text(a.name, 14, false, onSurface());
        n.setSingleLine(true); n.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tx.addView(n);
        TextView s = text(Utils.fmt(a.size), 12, false, onSurfaceVar());
        s.setSingleLine(true);
        tx.addView(s);

        TextView un = text("Uninstall", 13, true, primary());
        un.setPadding(dp(10), dp(10), dp(10), dp(10));
        row.addView(un, new LinearLayout.LayoutParams(-2, -2));

        row.setOnClickListener(v -> uninstall(a));
        return row;
    }

    /** the normal system uninstall screen (it asks before anything is removed) */
    private void uninstall(BrowserActivity.LargeApp a) {
        uninstalling = true;
        try {
            startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + a.pkg)));
        } catch (Throwable t) {
            uninstalling = false;
            Utils.log(t);
            Toast.makeText(this, "Not available", Toast.LENGTH_SHORT).show();
        }
    }
}
