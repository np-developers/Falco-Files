package com.fm.files;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.PagerSnapHelper;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.progressindicator.LinearProgressIndicator;

/**
 * The storage card of Home with two pages (swipe it, control-center style):
 *   page 1  Device storage card (as it always was)
 *   page 2  "Other storages" card - a tap opens the list of every other storage (memory card, USB, cloud drives)
 * Two dots under the card show which page is open (Settings > "Hide storage dots" hides them; swiping still works).
 */
public final class StoragePager extends LinearLayout {   // public + public constructors: the layout inflater only finds a public (Context, AttributeSet) constructor
    interface Host { void onDevice(HomeItem i); void onOthers(HomeItem i); }

    private final RecyclerView rv;
    private final LinearLayout dots;
    private final View d0, d1;
    private final float dn;
    private final int dotH, dotSmall, dotWide;
    private final int dotColor;
    private HomeItem item;
    private Host host;
    private boolean dotsHidden;
    private float prog;   // 0 = Device storage page, 1 = Other storages page

    public StoragePager(Context c) { this(c, null); }

    public StoragePager(Context c, AttributeSet a) {
        super(c, a);
        setOrientation(VERTICAL);
        setClipChildren(false);
        dn = c.getResources().getDisplayMetrics().density;
        dotH = Math.round(6 * dn); dotSmall = dotH; dotWide = Math.round(16 * dn);
        dotColor = MaterialColors.getColor(c, com.google.android.material.R.attr.colorOnSurface, 0xFF000000);

        stack = Utils.isLand(c);
        rv = new PageRv(c);
        rv.setLayoutManager(new LinearLayoutManager(c, LinearLayoutManager.HORIZONTAL, false) {
            @Override public void onLayoutChildren(RecyclerView.Recycler r, RecyclerView.State st) {
                try { super.onLayoutChildren(r, st); } catch (IndexOutOfBoundsException e) { Utils.log(e); }
            }
        });
        rv.setOverScrollMode(OVER_SCROLL_NEVER);
        rv.setItemAnimator(null);              // a page that is rebound (numbers changed) never blinks
        rv.setItemViewCacheSize(2);
        rv.setSaveEnabled(false);
        rv.setAdapter(new Pages());
        new PagerSnapHelper().attachToRecyclerView(rv);
        rv.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(@NonNull RecyclerView r, int dx, int dy) {
                int w = r.getWidth();
                if (w > 0) setProgress(r.computeHorizontalScrollOffset() / (float) w);
            }
        });
        if (!stack) addView(rv, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        dots = new LinearLayout(c);
        dots.setOrientation(HORIZONTAL);
        dots.setGravity(Gravity.CENTER);
        d0 = dot(c); d1 = dot(c);
        LinearLayout.LayoutParams p0 = new LinearLayout.LayoutParams(dotWide, dotH), p1 = new LinearLayout.LayoutParams(dotSmall, dotH);
        p1.setMarginStart(Math.round(5 * dn));
        dots.addView(d0, p0); dots.addView(d1, p1);
        if (!stack) addView(dots, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.round(14 * dn)));
        setProgress(0f);
        if (stack) {   // horizontal: no swiping - both cards are on the screen, one above the other, with the look of the vertical Home
            int h = Math.round((Utils.landStackPx(c) - 16 * dn) / 2f);
            for (int p = 0; p < 2; p++) {
                View v = makeCard(c, this, p);
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) v.getLayoutParams();
                lp.height = h;
                addView(v, lp);
                cards[p] = v;
            }
        }
    }
    private final View[] cards = new View[2];
    private final boolean stack;

    private View dot(Context c) {
        View v = new View(c);
        GradientDrawable g = new GradientDrawable();
        g.setColor(dotColor);
        g.setCornerRadius(dotH / 2f);
        v.setBackground(g);
        return v;
    }

    /** dots follow the finger: the open page is a small pill, the other one a small round dot, both fade between */
    private void setProgress(float p) {
        prog = Math.max(0f, Math.min(1f, p));
        setW(d0, Math.round(dotWide + (dotSmall - dotWide) * prog));
        setW(d1, Math.round(dotSmall + (dotWide - dotSmall) * prog));
        d0.setAlpha(0.30f + 0.60f * (1f - prog));
        d1.setAlpha(0.30f + 0.60f * prog);
    }
    private static void setW(View v, int w) {
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp != null && lp.width != w) { lp.width = w; v.setLayoutParams(lp); }
    }

    /** a row of Home was (re)bound to the storage card: fill both pages */
    void bind(HomeItem it, Host h) {
        item = it; host = h;
        setClickable(false); setOnClickListener(null);   // taps only count on the cards themselves (not on the dots / gaps)
        setDotsHidden(Profile.flag(getContext(), "opt_sdots_hide", false));
        if (stack) { for (int p = 0; p < 2; p++) if (cards[p] != null) bindCard(cards[p], p); return; }
        if (rv.getAdapter() != null) rv.getAdapter().notifyItemRangeChanged(0, 2);
    }

    void setDotsHidden(boolean hide) {
        dotsHidden = hide;
        dots.setVisibility(hide ? GONE : VISIBLE);
        applyHeights();
    }

    /** horizontal Home: the storage card is the tall hero of the left side (Utils.landHeroPx); the dots take 14 dp of it */
    private void applyHeights() {
        if (stack || !Utils.isLand(getContext())) return;   // (horizontal: the two cards have fixed heights, no dots)
        int h = Utils.landHeroPx(getContext(), dotsHidden);
        for (int i = 0; i < rv.getChildCount(); i++) {
            ViewGroup.LayoutParams lp = rv.getChildAt(i).getLayoutParams();
            if (lp != null && lp.height != h) { lp.height = h; rv.getChildAt(i).setLayoutParams(lp); }
        }
    }

    /**
     * The two pages scroll sideways INSIDE Home, which itself sits in the tab pager (ViewPager2) that also wants every sideways swipe: it took the touch first,
     * so the card never moved. Fix: this list keeps the touch (outer pager may not take it) while it can still scroll in the swiped direction;
     * a mostly-vertical move hands the touch back to the Home list, and a swipe past the last / first page goes to the tab pager (next / previous tab).
     */
    private static final class PageRv extends RecyclerView {
        private float sx, sy;
        PageRv(Context c) { super(c); }

        @Override public boolean dispatchTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    sx = e.getX(); sy = e.getY();
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    break;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getX() - sx, dy = e.getY() - sy;
                    int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
                    if ((Math.abs(dx) > slop || Math.abs(dy) > slop) && getParent() != null) {
                        boolean sideways = Math.abs(dx) > Math.abs(dy);
                        getParent().requestDisallowInterceptTouchEvent(sideways && canScrollHorizontally(dx < 0 ? 1 : -1));
                    }
                    break;
                }
                default: break;
            }
            return super.dispatchTouchEvent(e);
        }
    }

    private final class Pages extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override public int getItemCount() { return 2; }
        @Override public int getItemViewType(int p) { return p; }

        @NonNull @Override public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int t) {
            Context c = parent.getContext();
            View v = makeCard(c, parent, t);
            if (Utils.isLand(c) && v.getLayoutParams() != null)
                v.getLayoutParams().height = Utils.landHeroPx(c, dotsHidden);
            return new RecyclerView.ViewHolder(v) { };
        }

        @Override public void onBindViewHolder(@NonNull RecyclerView.ViewHolder h, int p) { bindCard(h.itemView, p); }
    }

    /** one card of the storage pager: t = 0 Device storage, 1 Other storages */
    private View makeCard(Context c, ViewGroup parent, int t) {
        View v = LayoutInflater.from(c).inflate(t == 0 ? R.layout.item_storage : R.layout.item_storage_more, parent, false);
        if (v instanceof MaterialCardView) {   // the same card look the storage card always had
            v.setStateListAnimator(null);
            v.setElevation(0f);
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                v.setOutlineAmbientShadowColor(android.graphics.Color.TRANSPARENT);
                v.setOutlineSpotShadowColor(android.graphics.Color.TRANSPARENT);
            }
            ((MaterialCardView) v).setRippleColor(android.content.res.ColorStateList.valueOf(android.graphics.Color.TRANSPARENT));
            ((MaterialCardView) v).setCardBackgroundColor(Utils.storageCardColor(c));
        }
        TextView title = v.findViewById(R.id.title);
        if (title != null) {   // card headings a touch heavier than the font's bold (same hairline stroke as the other Home cards)
            android.text.TextPaint tp = title.getPaint();
            tp.setStyle(android.graphics.Paint.Style.FILL_AND_STROKE);
            tp.setStrokeWidth(0.5f * c.getResources().getDisplayMetrics().density);
        }
        return v;
    }

    private void bindCard(View v, int p) {
        final HomeItem it = item;
        if (it == null) return;
        TextView title = v.findViewById(R.id.title), big = v.findViewById(R.id.big), sub = v.findViewById(R.id.sub);
        ImageView icon = v.findViewById(R.id.icon);
        if (p == 0) {
            title.setText(it.title);
            big.setText(it.big);
            sub.setText(it.subtitle);
            sub.setVisibility(it.subtitle == null || it.subtitle.isEmpty() ? View.GONE : View.VISIBLE);
            icon.setImageResource(it.icon);
            View eagle = v.findViewById(R.id.eagle);
            if (eagle != null) eagle.setVisibility(View.VISIBLE);
            LinearProgressIndicator bar = v.findViewById(R.id.bar);
            if (bar != null) bar.setProgressCompat(it.progress, false);
            v.setOnClickListener(x -> { if (host != null) host.onDevice(it); });
        } else {
            title.setText("Other storages");
            big.setText("All drives");
            sub.setText(it.othersCount > 0 ? it.othersNames : "Memory card, USB, cloud drives");
            sub.setVisibility(View.VISIBLE);
            icon.setImageResource(R.drawable.ic_sd_card);
            v.setOnClickListener(x -> { if (host != null) host.onOthers(it); });
        }
    }
}
