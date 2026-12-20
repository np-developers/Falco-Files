package com.fm.files;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.transition.AutoTransition;
import android.transition.TransitionManager;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.fm.files.CleanScan.Row;

/**
 * The list page of one Clean card (Large files, Duplicate photos or Duplicate videos). It opens from the heading's ">" or from a preview
 * tile on the Clean screen. All the files of the card are listed here; tap a row to tick it, long-press to open the file, "Select all" picks
 * everything (for duplicates the copies only: the original, the oldest copy, stays unless it is ticked by hand). The button at the bottom moves
 * the ticked files to the Bin (restorable for 30 days) after one question. The Clean screen picks the new numbers up when it comes back.
 */
public class CleanListActivity extends FmActivity {
    @Override protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Utils.noSplitLand(base)); }   // split screen: never the horizontal layout
    static final String EXTRA_CAT = "cat";
    private static final String[] TITLES = {"Large files", "Duplicate photos & videos"};
    private static final String[] EMPTIES = {"No file is bigger than 100 MB", "No duplicate photos or videos"};

    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService ex = Executors.newSingleThreadExecutor();
    private int idx;
    private boolean dup, alive = true, deleting;
    private boolean grid;                 // duplicates page: normal grid by default, the button in the heading switches to the list
    private CleanScan.Result res;
    private List<Row> rows;
    private TextView sub, selAll, empty;
    private MaterialCardView card;
    private LinearLayout list, content, top;
    private ScrollView scroll;
    private MaterialButton action;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Utils.bars(this);
        idx = Math.max(0, Math.min(1, getIntent().getIntExtra(EXTRA_CAT, 0)));   // 0 large files, 1 duplicates (photos and videos together)
        dup = idx != CleanScan.LARGE;
        grid = dup;   // duplicates: always the grid (no list switch)
        res = CleanScan.get(this);
        if (res == null || !Utils.hasAccess(this)) { finish(); return; }
        CleanScan.prune(res);
        rows = dup ? CleanScan.dupRows(res) : res.rows.get(0);
        for (Row r : rows) r.sel = false;
        build();
        fill();
    }

    @Override protected void onDestroy() {
        alive = false; h.removeCallbacksAndMessages(null); ex.shutdownNow();
        if (rows != null) for (Row r : rows) { r.sel = false; r.view = null; r.box = null; }   // the list is shared with the Clean screen: let go of these views
        super.onDestroy();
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
        tb.setTitle(TITLES[idx]);
        tb.setTitleTextAppearance(this, R.style.ToolbarTitleSmall);
        tb.setNavigationIcon(R.drawable.ic_back);
        tb.setNavigationOnClickListener(v -> finish());
        root.addView(tb, new LinearLayout.LayoutParams(-1, dp(Utils.isLand(this) ? 40 : 56)));

        FrameLayout body = new FrameLayout(this);
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1f));

        scroll = new ScrollView(this);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setClipToPadding(false);
        scroll.setPadding(0, 0, 0, dp(96));
        body.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(Utils.isLand(this) ? 80 : 16), dp(4), dp(Utils.isLand(this) ? 80 : 16), dp(8));
        scroll.addView(content, new ViewGroup.LayoutParams(-1, -2));

        // summary on the left, "Select all" on the right
        top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        sub = text("", 13, false, onSurfaceVar());
        top.addView(sub, new LinearLayout.LayoutParams(0, -2, 1f));
        selAll = text("", 13, true, MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnPrimary, Color.WHITE));
        selAll.setPadding(dp(16), dp(8), dp(16), dp(8));
        GradientDrawable capsule = new GradientDrawable();   // bold capsule behind the label
        capsule.setCornerRadius(dp(100));
        capsule.setColor(primary());
        selAll.setBackground(capsule);
        selAll.setOnClickListener(v -> {
            boolean all = allFreeableSelected();
            for (Row r : rows) if (!r.orig) { r.sel = !all; if (r.box != null) r.box.setChecked(r.sel); }
            refreshAction();
        });
        top.addView(selAll, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams ltop = new LinearLayout.LayoutParams(-1, -2);
        ltop.bottomMargin = dp(10);   // air between the count line and the card
        content.addView(top, ltop);

        card = new MaterialCardView(this);
        card.setCardBackgroundColor(Utils.cardColor(this));
        card.setCardElevation(0f);
        card.setRadius(dp(18));
        card.setStrokeWidth(0);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(6), 0, dp(6));
        card.addView(list, new ViewGroup.LayoutParams(-1, -2));
        LinearLayout.LayoutParams lc = new LinearLayout.LayoutParams(-1, -2);
        lc.topMargin = dp(4);
        content.addView(card, lc);

        empty = text("", 14, false, onSurfaceVar());
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(0, dp(72), 0, 0);
        empty.setVisibility(View.GONE);
        content.addView(empty, new LinearLayout.LayoutParams(-1, -2));

        action = new MaterialButton(this);
        action.setAllCaps(false);
        action.setIconResource(R.drawable.ic_delete);
        action.setCornerRadius(dp(26));
        action.setTextSize(15);
        action.setElevation(dp(6));
        action.setOnClickListener(v -> confirmDelete());
        FrameLayout.LayoutParams la = new FrameLayout.LayoutParams(-1, dp(52), Gravity.BOTTOM);
        la.setMargins(dp(16), 0, dp(16), dp(16));
        action.setVisibility(View.GONE);
        body.addView(action, la);

        setContentView(root);
    }

    private void setSummary() {
        int n = dup ? CleanScan.dupCount(res) : res.count[0];
        long tot = dup ? CleanScan.dupTotal(res) : res.total[0];
        sub.setText(n <= 0 ? EMPTIES[idx]
                : n + (n == 1 ? (dup ? " duplicate · " : " file · ") : (dup ? " duplicates · " : " files · ")) + Utils.fmt(tot));
    }

    private void fill() {
        setSummary();
        list.removeAllViews();
        if (rows.isEmpty()) { showEmpty(0); return; }
        gridLook(grid);
        if (grid) { fillGrid(); updateSelLabel(); return; }
        list.setPadding(0, dp(6), 0, dp(6));
        int lastGroup = -1;
        for (Row r : rows) {
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
            if (dup && r.orig && lastGroup != -1) rp.topMargin = dp(8);   // air between two groups
            lastGroup = r.group;
            list.addView(rowView(r), rp);
        }
        updateSelLabel();
    }

    /** normal grid: square tiles side by side, a tick circle on every tile (selection is always on) */
    private void fillGrid() {
        list.setPadding(0, 0, 0, 0);
        final int cols = Utils.isLand(this) ? 8 : 4;   // 4 in a row
        final int gap = Math.max(1, Math.round(0.5f * getResources().getDisplayMetrics().density));   // the Images page gap
        LinearLayout hr = null;
        for (int i = 0; i < rows.size(); i++) {
            if (i % cols == 0) { hr = new LinearLayout(this); hr.setOrientation(LinearLayout.HORIZONTAL); list.addView(hr, new LinearLayout.LayoutParams(-1, -2)); }
            int col = i % cols;
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -2, 1f);
            tp.setMargins(col == 0 ? 0 : gap, gap, col == cols - 1 ? 0 : gap, gap);   // hairline between tiles (same as the Images page), none at the screen edges
            hr.addView(tileView(rows.get(i)), tp);
        }
        int rest = rows.size() % cols;
        if (rest != 0 && hr != null) for (int k = rest; k < cols; k++) {   // the last row keeps the same tile width
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, 1, 1f);
            sp.setMargins(gap, 0, k == cols - 1 ? 0 : gap, 0);
            hr.addView(new View(this), sp);
        }
    }

    private View tileView(final Row r) {
        FrameLayout t = new FrameLayout(this) {
            @Override protected void onMeasure(int w, int h) { super.onMeasure(w, MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(w), MeasureSpec.EXACTLY)); }
        };
        r.view = t;
        final ImageView th = new ImageView(this);
        th.setScaleType(ImageView.ScaleType.CENTER_CROP);
        th.setBackgroundColor(Utils.storageCardColor(this));
        String ext = CleanScan.ext(r.f.getName());
        if (CleanScan.has(CleanScan.IMG, ext) || CleanScan.has(CleanScan.VID, ext)) {
            com.bumptech.glide.Glide.with(this).load(r.f).centerCrop().transition(com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions.withCrossFade(180)).into(th);
        } else {
            th.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            th.setPadding(dp(18), dp(18), dp(18), dp(18));
            th.setImageResource(CleanScan.iconOf(r.f.getName()));
        }
        t.addView(th, new FrameLayout.LayoutParams(-1, -1));

        // tick badge, top left, exactly where the Images page puts it: hollow while not ticked, filled primary square with a white tick when ticked
        final ImageView badge = new ImageView(this);
        badge.setPadding(dp(4), dp(4), dp(4), dp(4));
        FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP | Gravity.START);
        bl.setMargins(dp(8), dp(8), dp(8), dp(8));
        t.addView(badge, bl);
        r.box = new CheckBox(this);   // not shown: it only carries the ticked state (the "Select all" button and the rows use it too)
        r.box.setChecked(r.sel);
        tickLook(badge, th, r.sel, false);
        r.box.setOnCheckedChangeListener((bv, on) -> { r.sel = on; tickLook(badge, th, on, true); refreshAction(); });

        t.setOnClickListener(v -> r.box.toggle());
        t.setOnLongClickListener(v -> { try { Utils.open(this, r.f); } catch (Throwable e) { Utils.log(e); } return true; });
        return t;
    }

    private void tickLook(ImageView badge, ImageView th, boolean on, boolean anim) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(7));
        if (on) { g.setColor(primary()); badge.setImageResource(R.drawable.ic_check_sel); badge.setColorFilter(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnPrimary, Color.WHITE)); }
        else { g.setColor(0x33000000); g.setStroke(dp(1.5f), 0xE6FFFFFF); badge.setImageDrawable(null); badge.clearColorFilter(); }
        badge.setBackground(g);
        float sc = on ? 0.88f : 1f;
        if (anim) th.animate().scaleX(sc).scaleY(sc).setDuration(160).start(); else { th.setScaleX(sc); th.setScaleY(sc); }
    }

    /** grid: no card behind the tiles (like the Images page); list: the rounded card */
    private void gridLook(boolean g) {
        card.setCardBackgroundColor(g ? Color.TRANSPARENT : Utils.cardColor(this));
        card.setRadius(g ? 0 : dp(18));
        int side = g ? 0 : (Utils.isLand(this) ? 80 : 16);
        content.setPadding(dp(side), dp(4), dp(side), dp(8));
        int tp = g ? (Utils.isLand(this) ? 80 : 16) : 0;   // only the pictures run edge to edge: the count line and the "Select all" button keep their normal side space
        top.setPadding(dp(tp), 0, dp(tp), 0);
    }

    private boolean allFreeableSelected() {
        boolean any = false;
        for (Row r : rows) if (!r.orig) { any = true; if (!r.sel) return false; }
        return any;
    }

    private void updateSelLabel() {
        selAll.setText(allFreeableSelected() ? "Clear selection" : (dup ? "Select all duplicates" : "Select all"));
    }

    private View rowView(final Row r) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(6), dp(8), dp(6));   // every row starts at the same left edge (copies are not pushed inside any more)
        TypedValue tv = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) row.setBackgroundResource(tv.resourceId);
        r.view = row;

        ImageView th = new ImageView(this);
        th.setScaleType(ImageView.ScaleType.CENTER_CROP);
        th.setBackgroundColor(Utils.storageCardColor(this));
        th.setOutlineProvider(new ViewOutlineProvider() {   // rounded thumbnails, like the preview tiles on the Clean screen
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(12)); }
        });
        th.setClipToOutline(true);
        String ext = CleanScan.ext(r.f.getName());
        if (CleanScan.has(CleanScan.IMG, ext) || CleanScan.has(CleanScan.VID, ext)) {
            com.bumptech.glide.Glide.with(this).load(r.f).centerCrop().transition(com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions.withCrossFade(180)).into(th);   // the picture fades in
        } else {
            th.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            th.setPadding(dp(10), dp(10), dp(10), dp(10));
            th.setImageResource(CleanScan.iconOf(r.f.getName()));
        }
        row.addView(th, new LinearLayout.LayoutParams(dp(52), dp(52)));

        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lx = new LinearLayout.LayoutParams(0, -2, 1f);
        lx.setMarginStart(dp(12)); lx.setMarginEnd(dp(8));
        row.addView(tx, lx);
        TextView n = text(r.f.getName(), 14, false, onSurface());
        n.setSingleLine(true); n.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        tx.addView(n);
        TextView s = text(Utils.fmt(r.size) + (r.sub == null ? "" : " · " + r.sub), 12, false, onSurfaceVar());
        s.setSingleLine(true); s.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tx.addView(s);

        r.box = new CheckBox(this);
        r.box.setChecked(r.sel);
        r.box.setOnCheckedChangeListener((bv, on) -> { r.sel = on; refreshAction(); });
        row.addView(r.box, new LinearLayout.LayoutParams(-2, -2));

        row.setOnClickListener(v -> r.box.toggle());
        row.setOnLongClickListener(v -> { try { Utils.open(this, r.f); } catch (Throwable t) { Utils.log(t); } return true; });
        return row;
    }

    private void refreshAction() {
        long sz = 0; int n = 0;
        for (Row r : rows) if (r.sel) { sz += r.size; n++; }
        updateSelLabel();
        if (n > 0) {
            action.setText("Move " + n + (n == 1 ? " file" : " files") + " to Bin · " + Utils.fmt(sz));
            if (action.getVisibility() != View.VISIBLE) {
                action.animate().cancel();
                action.setVisibility(View.VISIBLE);
                action.setAlpha(0f); action.setTranslationY(dp(90));
                action.animate().alpha(1f).translationY(0f).setDuration(340).setInterpolator(Motion.EMPH_DEC).start();
            }
        } else if (action.getVisibility() == View.VISIBLE) {
            action.animate().alpha(0f).translationY(dp(90)).setDuration(240).setInterpolator(Motion.LEAVE)
                    .withEndAction(() -> action.setVisibility(View.GONE)).start();
        }
    }

    // ------------------------------------------------------------------ move to the Bin
    private void confirmDelete() {
        if (deleting) return;
        final List<Row> pick = new ArrayList<>();
        long sz = 0;
        Map<Integer, int[]> g = new HashMap<>();   // group -> {rows, selected}
        for (Row r : rows) {
            if (r.group != 0) { int[] a = g.get(r.group); if (a == null) { a = new int[2]; g.put(r.group, a); } a[0]++; if (r.sel) a[1]++; }
            if (r.sel) { pick.add(r); sz += r.size; }
        }
        if (pick.isEmpty()) return;
        int wiped = 0;
        for (int[] a : g.values()) if (a[1] > 0 && a[0] == a[1]) wiped++;
        String msg = Utils.fmt(sz) + " goes to the Bin. You can restore it from there.";
        if (wiped > 0) msg += "\n\nIn " + wiped + (wiped == 1 ? " group" : " groups") + " every copy, including the original, is selected: no copy will be left.";
        Sheets.confirm(this,
                "Move " + pick.size() + (pick.size() == 1 ? " file" : " files") + " to Bin?",
                msg, "Move to Bin", true, () -> doDelete(pick));
    }

    private void doDelete(final List<Row> pick) {
        deleting = true;
        action.setEnabled(false);
        final Context app = getApplicationContext();
        final int total = pick.size();
        ex.execute(() -> {
            int okN = 0, step = 0;
            List<String> batch = new ArrayList<>();
            long lastPost = 0;
            for (Row r : pick) {
                try { Utils.moveToBin(this, r.f); okN++; batch.add(r.f.getPath()); } catch (Throwable t) { Utils.log(t); }
                step++;
                long now = System.currentTimeMillis();
                if (step == total || now - lastPost > 70) {   // a big batch is shown in steps, not one frame per file
                    lastPost = now;
                    final List<String> out = new ArrayList<>(batch); batch.clear();
                    h.post(() -> {
                        if (!alive) return;
                        for (String p : out) removePath(p);
                    });
                }
                if (total <= 40) { try { Thread.sleep(45); } catch (InterruptedException e) { break; } }   // few files: the rows leave one by one
            }
            Utils.touch();
            final int okF = okN;
            h.postDelayed(() -> {
                if (!alive) return;
                deleting = false;
                action.setEnabled(true);
                refreshAction();
                CleanScan.save(app, res);
                Toast.makeText(this, okF == total ? "Moved to Bin" : (total - okF) + " file(s) could not be moved", Toast.LENGTH_SHORT).show();
            }, 300);
        });
    }

    /** a file left: its row slides out and folds away; a group that has no copy left loses its original row too */
    private void removePath(String path) {
        Row hit = null;
        for (Row r : rows) if (r.f.getPath().equals(path)) { hit = r; break; }
        if (hit == null) return;
        dropRow(hit);
        if (!grid) slideOut(hit.view, 0);
        if (hit.group != 0) {
            boolean copies = false;
            for (Row r : rows) if (r.group == hit.group && !r.orig) copies = true;
            if (!copies) for (Iterator<Row> it = rows.iterator(); it.hasNext();) {
                Row r = it.next();
                if (r.group == hit.group) { it.remove(); dropFromResult(r, false); if (!grid) slideOut(r.view, 120); }
            }
        }
        if (rows.isEmpty() && !dup) { res.count[0] = 0; res.total[0] = 0; }
        setSummary();
        if (grid && !rows.isEmpty()) fill();   // the grid is laid out again without the gone tiles
        if (rows.isEmpty()) showEmpty(700);
    }

    /** a row left the page: out of this list AND out of the shared result (photos / videos / large), counts fixed */
    private void dropRow(Row r) {
        rows.remove(r);
        dropFromResult(r, true);
    }

    private void dropFromResult(Row r, boolean count) {
        for (int k = 0; k < 3; k++) {
            if (res.rows.get(k).remove(r)) {
                if (count && !r.orig && res.count[k] > 0) { res.count[k]--; res.total[k] = Math.max(0, res.total[k] - r.size); }
                if (res.rows.get(k).isEmpty()) { res.count[k] = 0; res.total[k] = 0; }
                return;
            }
        }
    }

    private void slideOut(final View v, long delay) {
        if (v == null) return;
        v.animate().alpha(0f).translationX(dp(56)).setStartDelay(delay).setDuration(220).setInterpolator(Motion.EMPH_ACC)
                .withEndAction(() -> {
                    int hh = Math.max(1, v.getHeight());
                    ValueAnimator a = ValueAnimator.ofInt(hh, 0);
                    a.setDuration(200); a.setInterpolator(Motion.SOFT);
                    a.addUpdateListener(x -> { v.getLayoutParams().height = (int) x.getAnimatedValue(); v.requestLayout(); });
                    a.addListener(new AnimatorListenerAdapter() {
                        @Override public void onAnimationEnd(Animator an) { list.removeView(v); }
                    });
                    a.start();
                }).start();
    }

    /** nothing is left on this page: the list gives way to a short message */
    private void showEmpty(long delay) {
        h.postDelayed(() -> {
            if (!alive) return;
            if (delay > 0) TransitionManager.beginDelayedTransition(content, new AutoTransition().setDuration(260));
            card.setVisibility(View.GONE);
            selAll.setVisibility(View.GONE);
            empty.setText(EMPTIES[idx]);
            empty.setVisibility(View.VISIBLE);
        }, delay);
    }
}
