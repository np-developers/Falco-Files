package com.fm.files;

import android.view.*;
import android.view.animation.AnimationUtils;
import android.view.animation.Interpolator;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import java.util.*;

public class HomeAdapter extends RecyclerView.Adapter<HomeAdapter.VH> {
    public interface Listener { void onClick(HomeItem i); void onOrderChanged(); default void onOthers(HomeItem i) { } }

    final List<HomeItem> items = new ArrayList<>();
    final Listener l;
    // Cards that already had their entrance animation. STATIC on purpose: when the Home screen is rebuilt (back from an inner page, theme change, the system
    // closed it while you were away) its adapters are new, and an instance-level list started empty = every card flew in again.
    private static final Set<String> animated = new HashSet<>();
    private static int gate = -1;   // -1 = not decided yet in this run of the app, 0 = no entrance, 1 = entrance wanted
    private static final long FRESH_MS = 30 * 60_000L;   // the app was used less than 30 minutes ago: it simply appears, no entrance (the same app, not a new start)

    /** the entrance animation is only for a real new start (the app was away for 30+ minutes); decided once per run of the app */
    private static boolean entranceWanted(android.content.Context c) {
        if (gate < 0) {
            long now = System.currentTimeMillis();
            android.content.SharedPreferences sp = Utils.prefs(c);
            long last = sp.getLong("home_seen_at", 0);
            gate = now - last > FRESH_MS ? 1 : 0;
            sp.edit().putLong("home_seen_at", now).apply();
        }
        return gate == 1;
    }
    private Interpolator decel, std;

    HomeAdapter(Listener l) { this.l = l; }

    // horizontal home: the master adapter holds every card, each "slice" shows one part of it in its own list (storage / the 6 cards / other storage / collections)
    private HomeAdapter master;
    private java.util.function.Predicate<HomeItem> filter;
    private final List<HomeAdapter> slices = new ArrayList<>();

    HomeAdapter slice(java.util.function.Predicate<HomeItem> f) {
        HomeAdapter s = new HomeAdapter(l); s.master = this; s.filter = f; slices.add(s); return s;
    }
    List<HomeAdapter> parts() { return slices; }

    private void sync() {
        items.clear();
        for (HomeItem i : master.items) if (filter.test(i)) items.add(i);
        notifyDataSetChanged();
    }

    void setItems(List<HomeItem> n) {
        items.clear(); items.addAll(n); notifyDataSetChanged();
        for (HomeAdapter s : slices) s.sync();
    }

    boolean move(int a, int b) {
        if (a < 0 || b < 0 || a >= items.size() || b >= items.size()) return false;
        HomeItem x = items.remove(a); items.add(b, x);
        notifyItemMoved(a, b);
        return true;
    }

    /** one card's numbers changed (index in the master list): redraw it everywhere it is shown */
    void changed(int i) {
        if (i < 0 || i >= items.size()) return;
        HomeItem it = items.get(i);
        notifyItemChanged(i);
        for (HomeAdapter s : slices) { int k = s.items.indexOf(it); if (k >= 0) s.notifyItemChanged(k); }
    }

    void setSub(String id, String sub) {
        for (int i = 0; i < items.size(); i++)
            if (items.get(i).id.equals(id)) {
                if (!sub.equals(items.get(i).subtitle)) {
                    items.get(i).subtitle = sub; notifyItemChanged(i, "sub");
                    for (HomeAdapter s : slices) for (int k = 0; k < s.items.size(); k++) if (s.items.get(k).id.equals(id)) s.notifyItemChanged(k, "sub");
                }
                return;
            }
    }

    @Override public int getItemViewType(int p) { return items.get(p).type; }

    @NonNull @Override public VH onCreateViewHolder(@NonNull ViewGroup parent, int t) {
        int res = t == HomeItem.HEADER ? R.layout.item_header : t == HomeItem.STORAGE ? R.layout.item_storage_pager : R.layout.item_card;
        if (decel == null) {
            decel = AnimationUtils.loadInterpolator(parent.getContext(), R.interpolator.m3_emphasized_decelerate);
            std = AnimationUtils.loadInterpolator(parent.getContext(), R.interpolator.m3_standard);
        }
        View v = LayoutInflater.from(parent.getContext()).inflate(res, parent, false);
        if (Utils.isLand(parent.getContext()) && t == HomeItem.STORAGE && !(v instanceof StoragePager) && v.getLayoutParams() != null)   // horizontal: the storage card is exactly as tall as the two rows of cards beside it (2 x 64 dp - margins)
            v.getLayoutParams().height = Utils.landHeroPx(parent.getContext(), true);
        if (v instanceof com.google.android.material.card.MaterialCardView) {
            v.setStateListAnimator(null);                  // no lift on press / drag
            v.setElevation(0f);
            if (android.os.Build.VERSION.SDK_INT >= 28) {  // whatever raises the card while it is dragged can never draw a shadow
                v.setOutlineAmbientShadowColor(android.graphics.Color.TRANSPARENT);
                v.setOutlineSpotShadowColor(android.graphics.Color.TRANSPARENT);
            }
        }
        if (v instanceof com.google.android.material.card.MaterialCardView)
            ((com.google.android.material.card.MaterialCardView) v).setRippleColor(android.content.res.ColorStateList.valueOf(android.graphics.Color.TRANSPARENT));   // no touch tint while pressing / moving
        if (v instanceof com.google.android.material.card.MaterialCardView)
            ((com.google.android.material.card.MaterialCardView) v).setCardBackgroundColor(
                    t == HomeItem.STORAGE ? Utils.storageCardColor(parent.getContext()) : Utils.cardColor(parent.getContext()));
        return new VH(v, t);
    }

    @Override public void onBindViewHolder(@NonNull VH h, int p, @NonNull List<Object> payloads) {
        if (h.pager != null) { bindStorage(h, items.get(p)); return; }   // the storage card (two pages) rebinds as a whole
        if (!payloads.isEmpty()) { if (h.sub != null) { h.sub.setText(items.get(p).subtitle); h.sub.setVisibility(items.get(p).subtitle.isEmpty() ? View.GONE : View.VISIBLE); } return; }
        super.onBindViewHolder(h, p, payloads);
    }

    private void bindStorage(VH h, HomeItem it) {
        h.pager.bind(it, new StoragePager.Host() {
            @Override public void onDevice(HomeItem i) { l.onClick(i); }
            @Override public void onOthers(HomeItem i) { l.onOthers(i); }
        });
        animated.add(it.id); h.itemView.animate().cancel(); h.itemView.setAlpha(1f); h.itemView.setTranslationY(0f);   // (the storage card is there from the first frame, as before)
    }

    /** Settings > "Hide storage dots" changed: the dots of the storage card follow at once */
    void dotsChanged() {
        for (int k = 0; k < items.size(); k++) if (items.get(k).type == HomeItem.STORAGE) notifyItemChanged(k);
        for (HomeAdapter s : slices) s.dotsChanged();
    }

    @Override public void onBindViewHolder(@NonNull VH h, int p) {
        HomeItem it = items.get(p);
        if (h.pager != null) { bindStorage(h, it); return; }
        h.title.setText(it.title);
        if (it.type == HomeItem.CARD) {   // Safe Folder: no item count, the name sits in the middle of the card
            boolean mid = "safe".equals(it.id);
            h.title.setGravity(mid ? Gravity.CENTER_HORIZONTAL : Gravity.START);
            // no side padding: the padding squeezed the text column, so the auto-size shrank "Safe Folder" below the other headings (14sp max).
            // The name is moved towards the card's middle with a translation instead, which never changes the text size.
            float dn = h.itemView.getResources().getDisplayMetrics().density;
            // Safe Folder only: a little air on both sides so the bold stroke of its first / last letter is never clipped ("S" was cut).
            // Every other card keeps 0 padding, so heading and size under it start at exactly the same x (one clean column).
            int hp = mid ? Math.round(3 * dn) : 0;
            h.title.setPadding(hp, 0, hp, 0);
            h.title.setTranslationX(mid ? -12 * dn : 0f);
            // Safe Folder keeps its full 14 sp in every layout (horizontal columns are narrow: the auto-size used to shrink it); the other cards auto-size as before
            if (mid) {
                androidx.core.widget.TextViewCompat.setAutoSizeTextTypeWithDefaults(h.title, androidx.core.widget.TextViewCompat.AUTO_SIZE_TEXT_TYPE_NONE);
                h.title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f);
                h.title.setEllipsize(null);
            } else {
                androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(h.title, 9, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
                h.title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            }
            // the shifted name may leave its column by a few dp: the parents must not clip it
            for (android.view.ViewParent vp = h.title.getParent(); vp instanceof ViewGroup && vp != h.itemView; vp = vp.getParent())
                ((ViewGroup) vp).setClipChildren(false);
        }
        if (it.type != HomeItem.HEADER) {
            h.sub.setText(it.subtitle);
            h.sub.setVisibility(it.subtitle == null || it.subtitle.isEmpty() ? View.GONE : View.VISIBLE);
            h.icon.setImageResource(it.icon);
            if (it.type == HomeItem.STORAGE) {
                if (h.big != null) h.big.setText(it.big);
                if (h.eagle != null) h.eagle.setVisibility(it.primary ? View.VISIBLE : View.GONE);
                h.bar.setProgressCompat(it.progress, false);
            }
        }
        final View v = h.itemView;
        boolean animOn = android.animation.ValueAnimator.areAnimatorsEnabled();
        final int token = ++h.anim;
        // the storage card (the hero of the screen, built from the numbers saved at the last run) is there from the very first frame: no fade / rise, no delay.
        // The entrance below used to start it at alpha 0, so after the app had opened it was still fading in = "the storage card comes late".
        if (it.type == HomeItem.STORAGE) { animated.add(it.id); v.animate().cancel(); v.setAlpha(1f); v.setTranslationY(0f); }
        else if (animOn && entranceWanted(v.getContext()) && animated.add(it.id)) { // staggered entrance, once per card (skipped if system animations are off)
            final long total = Math.min(p, 10) * 35L + 320L;
            v.setAlpha(0f); v.setTranslationY(36f);
            v.animate().alpha(1f).translationY(0f).setStartDelay(Math.min(p, 10) * 35L)
                    .setDuration(320).setInterpolator(decel)
                    .withEndAction(() -> { v.setAlpha(1f); v.setTranslationY(0f); }).start();
            // safety net: some phones' animation settings / power savers never run the animation - the card must still appear
            v.postDelayed(() -> { if (h.anim == token) { v.animate().cancel(); v.setAlpha(1f); v.setTranslationY(0f); } }, total + 500);
        } else {
            animated.add(it.id); v.animate().cancel(); v.setAlpha(1f); v.setTranslationY(0f); }
    }

    @Override public int getItemCount() { return items.size(); }

    // never leave a card invisible if its entrance animation got cut short
    @Override public void onViewDetachedFromWindow(@NonNull VH h) {
        h.itemView.animate().cancel(); h.itemView.setAlpha(1f); h.itemView.setTranslationY(0f);
    }
    @Override public void onViewRecycled(@NonNull VH h) {
        h.itemView.animate().cancel(); h.itemView.setAlpha(1f); h.itemView.setTranslationY(0f); h.itemView.setTranslationZ(0f);
    }

    class VH extends RecyclerView.ViewHolder {
        TextView title, sub, big; View eagle; ImageView icon; LinearProgressIndicator bar; int anim; StoragePager pager;
        VH(View v, int t) {
            super(v);
            title = v.findViewById(R.id.title); sub = v.findViewById(R.id.sub);
            big = v.findViewById(R.id.big); eagle = v.findViewById(R.id.eagle);
            icon = v.findViewById(R.id.icon); bar = v.findViewById(R.id.bar);
            if (t == HomeItem.HEADER) return;
            if (v instanceof StoragePager) { pager = (StoragePager) v; return; }   // the storage card: its own pages handle taps and styling
            // card headings (Images, Videos, ...) a touch heavier than the font's bold: a hairline stroke around the glyphs
            if (title != null) {
                android.text.TextPaint tp = title.getPaint();
                tp.setStyle(android.graphics.Paint.Style.FILL_AND_STROKE);
                tp.setStrokeWidth(0.5f * v.getResources().getDisplayMetrics().density);
            }
            v.setOnClickListener(x -> { int p = getBindingAdapterPosition(); if (p >= 0) l.onClick(items.get(p)); });
        }
    }
}
