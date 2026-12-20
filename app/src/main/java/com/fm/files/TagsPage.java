package com.fm.files;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.content.res.ResourcesCompat;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.shape.ShapeAppearanceModel;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import java.io.File;
import java.util.*;

/** all colour-tagged files: one material card per tag (3 items in a grid + arrow), long press selects tags */
class TagsPage extends FilePage {
    int filter = -1;    // kept for state saving (always "all": the cards replace the chips)
    int sort = 0;       // 0 by tag (cards), 1 name, 2 newest, 3 biggest
    private final ScrollView cardsScroll;
    private final Col cardsCol;
    private List<Integer> orderNow = new ArrayList<>();
    private String cardsSig = "";
    private final float d;

    // tag selection (cards)
    private boolean tagSel;
    private final Set<Integer> selT = new LinkedHashSet<>();
    private final SparseArray<Holder> holders = new SparseArray<>();
    private TextView pinLabel;
    private View renameBtn;

    private static final class Holder { MaterialCardView card; View ring, check; }

    /** square cell: height follows the width */
    private static final class Square extends FrameLayout {
        Square(Context c) { super(c); }
        @Override protected void onMeasure(int w, int h) { super.onMeasure(w, w); }
    }

    /** the card column: with exactly one card selected it can be dragged up / down (pinned and unpinned never mix) */
    private final class Col extends LinearLayout {
        private View dv; private int dIdx, lo, hi, target; private float downY, lastY; private boolean dragging;
        private int[] tops, hs, st; private int shift;
        private final int slop;
        Col(Context c) { super(c); setOrientation(VERTICAL); slop = ViewConfiguration.get(c).getScaledTouchSlop(); }

        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            if (Utils.isLand(act)) return false;   // horizontal: the cards sit on two sides, the up / down drag-to-reorder belongs to the single column
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                dragging = false; dv = null;
                if (tagSel && selT.size() == 1) {
                    Holder h = holders.get(selT.iterator().next());
                    if (h != null && e.getY() >= h.card.getTop() && e.getY() <= h.card.getBottom()) {
                        dv = h.card; downY = e.getY();
                        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);   // the list must not scroll away under the finger
                    }
                }
            } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE && dv != null && !dragging && Math.abs(e.getY() - downY) > slop) {
                startDrag(e.getY());
                return dragging;
            }
            return false;
        }

        private void startDrag(float y) {
            int n = getChildCount();
            dIdx = indexOfChild(dv);
            if (dIdx < 0 || n != orderNow.size()) { dv = null; return; }
            tops = new int[n]; hs = new int[n]; st = new int[n];
            for (int i = 0; i < n; i++) { tops[i] = getChildAt(i).getTop(); hs[i] = getChildAt(i).getHeight(); }
            Set<Integer> pins = Utils.pinnedTags(act);
            boolean pinned = pins.contains(orderNow.get(dIdx));
            lo = dIdx; hi = dIdx;
            while (lo > 0 && pins.contains(orderNow.get(lo - 1)) == pinned) lo--;
            while (hi < n - 1 && pins.contains(orderNow.get(hi + 1)) == pinned) hi++;
            int gap = dIdx + 1 < n ? tops[dIdx + 1] - tops[dIdx] - hs[dIdx] : (int) (10 * d);
            shift = hs[dIdx] + gap;
            target = dIdx; lastY = y; dragging = true;
            dv.setTranslationZ(12 * d);
            dv.animate().cancel(); dv.animate().scaleX(1.06f).scaleY(1.06f).setDuration(240).setInterpolator(Motion.SOFT).start();   // lifts like a control center tile
            Utils.haptic(dv, android.view.HapticFeedbackConstants.LONG_PRESS);
            postOnAnimation(auto);
            applyDrag();
        }

        private void applyDrag() {
            float dy = lastY - downY;
            float min = tops[lo] - tops[dIdx], max = tops[hi] + hs[hi] - (tops[dIdx] + hs[dIdx]);
            dy = Math.max(min, Math.min(max, dy));
            dv.setTranslationY(dy);
            float center = tops[dIdx] + hs[dIdx] / 2f + dy;
            target = dIdx;
            for (int j = dIdx + 1; j <= hi; j++) if (center > tops[j] + hs[j] / 2f) target = j;
            for (int j = dIdx - 1; j >= lo; j--) if (center < tops[j] + hs[j] / 2f) target = j;
            for (int j = 0; j < getChildCount(); j++) {
                if (j == dIdx) continue;
                int want = (j > dIdx && j <= target) ? -shift : (j < dIdx && j >= target) ? shift : 0;
                if (st[j] != want) { st[j] = want; getChildAt(j).animate().translationY(want).setDuration(280).setInterpolator(Motion.SOFT).start(); }
            }
        }

        private final Runnable auto = new Runnable() {
            @Override public void run() {
                if (!dragging) return;
                float py = lastY - cardsScroll.getScrollY();
                int vh = cardsScroll.getHeight(), edge = (int) (80 * d), v = 0;
                if (py < edge) v = -(int) Math.max(4 * d, (edge - py) / edge * 18 * d);
                else if (py > vh - edge) v = (int) Math.max(4 * d, (py - (vh - edge)) / edge * 18 * d);
                if (v != 0) {
                    int before = cardsScroll.getScrollY();
                    cardsScroll.scrollBy(0, v);
                    int moved = cardsScroll.getScrollY() - before;
                    if (moved != 0) { lastY += moved; applyDrag(); }
                }
                postOnAnimation(this);
            }
        };

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (!dragging) return super.onTouchEvent(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_MOVE: lastY = e.getY(); applyDrag(); break;
                case MotionEvent.ACTION_UP: finish(true); break;
                case MotionEvent.ACTION_CANCEL: finish(false); break;
            }
            return true;
        }

        private void finish(boolean commit) {
            dragging = false; removeCallbacks(auto);
            for (int j = 0; j < getChildCount(); j++) { View c = getChildAt(j); c.animate().cancel(); c.setTranslationY(0); }
            dv.setTranslationZ(0);
            dv.animate().cancel(); dv.setScaleX(1f); dv.setScaleY(1f);
            int from = dIdx, to = target;
            dv = null;
            if (commit && from != to) moveTag(from, to);
        }
    }

    /** a card was dropped on a new place (inside its own pinned / unpinned group) */
    private void moveTag(int from, int to) {
        List<Integer> o = new ArrayList<>(orderNow);
        Integer t = o.remove(from);
        o.add(to, t);
        Set<Integer> pins = Utils.pinnedTags(act);
        Set<Integer> np = new LinkedHashSet<>();
        List<Integer> rest = new ArrayList<>();
        for (int x : o) { if (pins.contains(x)) np.add(x); else rest.add(x); }
        for (int x : pins) if (!np.contains(x)) np.add(x);   // pinned tags that are not on screen keep their place
        Utils.setPinnedTags(act, np);
        Utils.setTagOrder(act, rest);
        cardsSig = "";
        refresh();
    }

    TagsPage(MainActivity a) {
        super(a, "Tags", R.drawable.ic_tag, "Search tagged files");
        d = a.getResources().getDisplayMetrics().density;
        ((View) chips.getParent()).setVisibility(GONE);   // no capsules under the heading
        cardsScroll = new ScrollView(a);
        cardsScroll.setVerticalScrollBarEnabled(false); cardsScroll.setClipToPadding(false); cardsScroll.setOverScrollMode(OVER_SCROLL_NEVER);
        cardsCol = new Col(a);
        cardsCol.setOrientation(LinearLayout.VERTICAL);
        cardsCol.setPadding((int) (12 * d), (int) (4 * d), (int) (12 * d), (int) ((Utils.isLand(a) ? 16 : 110) * d));
        cardsScroll.addView(cardsCol, new ViewGroup.LayoutParams(-1, -2));
        cardsScroll.setVisibility(GONE);
        ((ViewGroup) rv.getParent()).addView(cardsScroll, new FrameLayout.LayoutParams(-1, -1));

        btnMore.setVisibility(GONE);   // no sort / filter button on the Tags page
        noGrid = true; grid = false; btnView.setVisibility(GONE); setLayout();   // tags: list only
        btnNew.setTag(Boolean.TRUE); btnNew.setVisibility(VISIBLE);              // New tag: left of the search icon
        btnNew.setOnClickListener(v -> Sheets.newTag(act, idx -> { refresh(); Toast.makeText(act, "Tag created", Toast.LENGTH_SHORT).show(); }));
    }

    private Set<Integer> cardFilter;   // while searching: only the tags whose name matches (null = all cards)

    @Override void refresh() {
        filter = -1;
        Map<String, Integer> tm = Utils.tags(act);
        Map<Integer, List<FileItem>> by = new TreeMap<>();
        int total = 0;
        for (Map.Entry<String, Integer> e : tm.entrySet()) {
            File f = new File(e.getKey());
            if (!f.exists()) continue;
            FileItem i = FileItem.of(f);
            i.subOverride = Utils.TAG_NAMES[e.getValue()] + " • " + (i.dir ? i.count + (i.count == 1 ? " item" : " items") : Utils.fmt(i.size)) + " • " + Utils.ago(i.date);
            List<FileItem> l = by.get(e.getValue());
            if (l == null) { l = new ArrayList<>(); by.put(e.getValue(), l); }
            l.add(i); total++;
        }
        boolean anyCustom = false;
        for (int t = 0; t < Utils.TAG_NAMES.length; t++) if (Utils.isCustomTag(t)) anyCustom = true;
        chips.removeAllViews();
        sort = 0;

        // flat grouped list: used for sorting, searching and for selecting files
        List<FileItem> out = new ArrayList<>();
        ad.hlHeaders = true;
        // a search also matches the tag names: every file of a tag whose name matches is shown, and those tags come first
        List<Map.Entry<Integer, List<FileItem>>> groups = new ArrayList<>(by.entrySet());
        if (!query.isEmpty()) {
            List<Map.Entry<Integer, List<FileItem>>> hit = new ArrayList<>(), rest = new ArrayList<>();
            for (Map.Entry<Integer, List<FileItem>> e : groups) (Utils.TAG_NAMES[e.getKey()].toLowerCase(Locale.ROOT).contains(query) ? hit : rest).add(e);
            groups = hit; groups.addAll(rest);
        }
        for (Map.Entry<Integer, List<FileItem>> e : groups) {
            boolean tagHit = !query.isEmpty() && Utils.TAG_NAMES[e.getKey()].toLowerCase(Locale.ROOT).contains(query);
            List<FileItem> l = new ArrayList<>();
            for (FileItem i : e.getValue()) if (tagHit || matches(i)) l.add(i);
            if (l.isEmpty()) continue;
            sortList(l);
            if (sort == 0) out.add(FileItem.header(Utils.TAG_NAMES[e.getKey()] + " • " + l.size()));
            out.addAll(l);
        }
        if (sort != 0) { List<FileItem> flat = new ArrayList<>(); for (FileItem i : out) if (i.header == null) flat.add(i); sortList2(flat); out = flat; }
        ad.labelKind = sort == 2 ? 1 : sort == 3 ? 2 : 0;
        sub.setVisibility(total == 0 ? GONE : VISIBLE);
        if (total > 0) sub.setText(total + (total == 1 ? " item" : " items") + " • " + by.size() + (by.size() == 1 ? " tag" : " tags"));
        String msg = !query.isEmpty() ? noMatch() : "Long-press any file and choose Tag to find it here quickly";
        show(out, msg);

        cardFilter = null;
        if (!query.isEmpty()) {   // the search matches tag names: those tags come up as their normal full cards
            Set<Integer> hit = new LinkedHashSet<>();
            for (int t = 0; t < Utils.TAG_NAMES.length; t++)
                if ((by.containsKey(t) || Utils.isCustomTag(t)) && Utils.TAG_NAMES[t].toLowerCase(Locale.ROOT).contains(query)) hit.add(t);
            if (!hit.isEmpty()) cardFilter = hit;
        }
        boolean cards = sort == 0 && !selecting && (cardFilter != null || ((total > 0 || anyCustom) && query.isEmpty()));
        if (cards) {
            rv.setVisibility(GONE); empty.setVisibility(GONE); Motion.showSoft(cardsScroll, true);
            buildCards(by);
        } else {
            cardsScroll.setVisibility(GONE);
            if (tagSel) endTagSel();
        }
    }

    @Override void selChanged(boolean on) {
        if (on) { cardsScroll.setVisibility(GONE); rv.setVisibility(VISIBLE); }
        else refresh();
    }

    private void sortList(List<FileItem> l) { Collections.sort(l, (a, b) -> a.name.compareToIgnoreCase(b.name)); Utils.foldersFirst(l); }
    private void sortList2(List<FileItem> l) {
        if (sort == 1) Collections.sort(l, (a, b) -> a.name.compareToIgnoreCase(b.name));
        else if (sort == 2) Collections.sort(l, (a, b) -> Long.compare(b.date, a.date));
        else if (sort == 3) Collections.sort(l, (a, b) -> Long.compare(b.size, a.size));
        Utils.foldersFirst(l);   // folders first, then the files
    }

    // ---------------- cards ----------------
    private List<Integer> order(Map<Integer, List<FileItem>> by) {
        List<Integer> r = new ArrayList<>();
        for (int p : Utils.pinnedTags(act)) if (p < Utils.TAG_NAMES.length && (by.containsKey(p) || Utils.isCustomTag(p))) r.add(p);
        List<Integer> rest = new ArrayList<>();
        for (int t = 0; t < Utils.TAG_NAMES.length; t++) if (!r.contains(t) && (by.containsKey(t) || Utils.isCustomTag(t))) rest.add(t);
        final List<Integer> mine = Utils.tagOrder(act);
        Collections.sort(rest, (x, y) -> {
            int ix = mine.indexOf(x), iy = mine.indexOf(y);
            return Integer.compare(ix < 0 ? 1000 + x : ix, iy < 0 ? 1000 + y : iy);
        });
        r.addAll(rest);
        return r;
    }

    private void buildCards(Map<Integer, List<FileItem>> by) {
        List<Integer> ord = order(by);
        if (cardFilter != null) ord.retainAll(cardFilter);
        orderNow = ord;
        StringBuilder sig = new StringBuilder();
        Set<Integer> pins = Utils.pinnedTags(act);
        for (int t : ord) {
            sig.append(t).append(Utils.TAG_NAMES[t]).append(Utils.TAG_COLORS[t]).append(pins.contains(t) ? "P" : "").append(':');
            List<FileItem> l = by.get(t);
            if (l != null) for (FileItem i : l) sig.append(i.file.getPath()).append(i.date).append(i.size).append(i.count).append(',');
            sig.append('|');
        }
        if (sig.toString().equals(cardsSig) && cardsCol.getChildCount() > 0) { applyAllSel(); return; }   // nothing changed: no rebuild
        cardsSig = sig.toString();
        final int keep = cardsScroll.getScrollY();
        cardsCol.removeAllViews(); holders.clear();
        if (Utils.isLand(act)) {
            // horizontal: two (wide screens: three) sides side by side like Keep notes - every card goes under the shortest side
            float wdp = act.getResources().getConfiguration().screenWidthDp - 64 - 24;
            int cols = Math.max(2, Math.min(3, (int) (wdp / 330f)));
            LinearLayout board = new LinearLayout(act);
            board.setOrientation(LinearLayout.HORIZONTAL); board.setBaselineAligned(false);
            LinearLayout[] side = new LinearLayout[cols];
            float[] hh = new float[cols];
            for (int c = 0; c < cols; c++) {
                side[c] = new LinearLayout(act); side[c].setOrientation(LinearLayout.VERTICAL);
                board.addView(side[c], new LinearLayout.LayoutParams(0, -2, 1f));
            }
            float tile = wdp / cols / 4f;
            for (int t : ord) {
                List<FileItem> l = by.get(t);
                if (l == null) l = new ArrayList<FileItem>();
                int low = 0;
                for (int c = 1; c < cols; c++) if (hh[c] < hh[low]) low = c;
                side[low].addView(tagCard(t, l, pins.contains(t)));
                hh[low] += 46 + (l.isEmpty() ? 0 : ((Math.min(8, l.size()) + 3) / 4) * (tile + 32));   // estimated height (dp)
            }
            cardsCol.addView(board, new LinearLayout.LayoutParams(-1, -2));
        } else
        for (int t : ord) {
            List<FileItem> l = by.get(t);
            cardsCol.addView(tagCard(t, l == null ? new ArrayList<FileItem>() : l, pins.contains(t)));
        }
        selT.retainAll(new HashSet<>(ord));
        applyAllSel();
        cardsScroll.post(() -> cardsScroll.scrollTo(0, keep));
    }

    private void openTag(int t) {
        act.startActivity(new Intent(act, BrowserActivity.class)
                .putExtra(BrowserActivity.X_MODE, "cat").putExtra(BrowserActivity.X_CAT, "tagged")
                .putExtra(BrowserActivity.X_TITLE, Utils.TAG_NAMES[t]).putExtra(BrowserActivity.X_TAG, t));
    }

    /** "medium" weight: Rubik is bundled here as regular + bold only, so regular gets a hairline outline (1% of the text size): a whisper heavier than normal */
    private void medium(TextView v) {
        v.setTypeface(ResourcesCompat.getFont(act, R.font.rubik_regular));
        v.getPaint().setStyle(android.graphics.Paint.Style.FILL_AND_STROKE);
        v.getPaint().setStrokeJoin(android.graphics.Paint.Join.ROUND);
        v.getPaint().setStrokeWidth(v.getTextSize() * 0.01f);
    }

    private TextView text(String s, float sp, boolean bold, int color) {
        TextView v = new TextView(act);
        v.setText(s); v.setTextSize(sp); v.setTextColor(color); v.setMaxLines(1); v.setEllipsize(TextUtils.TruncateAt.END);
        if (bold) v.setTypeface(ResourcesCompat.getFont(act, R.font.rubik_bold));
        return v;
    }

    private void ripple(View v) {
        android.util.TypedValue tv = new android.util.TypedValue();
        if (act.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) v.setBackgroundResource(tv.resourceId);
        v.setClickable(true); v.setFocusable(true);
    }

    /** tap: open (or toggle while selecting), long press: select this tag card */
    private void wire(View v, final int t, final Runnable tap) {
        v.setOnClickListener(x -> { if (tagSel) toggleTag(t); else tap.run(); });
        v.setOnLongClickListener(x -> { if (tagSel) toggleTag(t); else startTagSel(t); return true; });
    }

    private View tagCard(final int t, List<FileItem> all, boolean pinned) {
        int onS = MaterialColors.getColor(act, com.google.android.material.R.attr.colorOnSurface, 0xFF000000);
        int onV = MaterialColors.getColor(act, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF666666);
        final int PER = 4, MAXN = Utils.isLand(act) ? 8 : 4;   // tiles per row / shown per card (horizontal: up to two rows, so the cards differ in height like Keep notes)
        List<FileItem> l = new ArrayList<>(all);
        Collections.sort(l, (a, b) -> Long.compare(b.date, a.date));

        MaterialCardView card = new MaterialCardView(act);
        card.setRadius((Utils.isLand(act) ? 16 : 24) * d); card.setCardElevation(0);
        card.setStrokeColor(Utils.primary(act)); card.setStrokeWidth(0);
        card.setRippleColor(ColorStateList.valueOf(Color.TRANSPARENT));   // no grey press effect
        card.setCardBackgroundColor(Utils.cardColor(act));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.setMargins((int) ((Utils.isLand(act) ? 4 : 0) * d), (int) ((Utils.isLand(act) ? 4 : 5) * d), (int) ((Utils.isLand(act) ? 4 : 0) * d), (int) ((Utils.isLand(act) ? 4 : 5) * d));
        card.setLayoutParams(clp);
        wire(card, t, () -> { });

        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int) (8 * d), (int) (2 * d), (int) (8 * d), (int) ((Utils.isLand(act) ? 6 : 12) * d));
        card.addView(box, new ViewGroup.LayoutParams(-1, -2));

        // ---- label row: colour dot, tag name, count, pin mark, selection ring ----
        LinearLayout head = new LinearLayout(act);
        head.setOrientation(LinearLayout.HORIZONTAL); head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding((int) (8 * d), (int) ((Utils.isLand(act) ? 3 : 8) * d), (int) (4 * d), (int) ((Utils.isLand(act) ? 3 : 8) * d));
        View dot = new View(act);
        GradientDrawable dbg = new GradientDrawable();
        dbg.setShape(GradientDrawable.OVAL); dbg.setColor(Utils.TAG_COLORS[t]);
        dot.setBackground(dbg);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams((int) (10 * d), (int) (10 * d));
        dlp.setMarginEnd((int) (8 * d));
        head.addView(dot, dlp);
        TextView tagName = text(Utils.TAG_NAMES[t], Utils.isLand(act) ? 13 : 15, false, onS);
        medium(tagName);   // between regular and bold
        head.addView(tagName, new LinearLayout.LayoutParams(0, -2, 1f));
        if (pinned) {
            ImageView pin = new ImageView(act);
            pin.setImageResource(R.drawable.ic_pin); pin.setImageTintList(ColorStateList.valueOf(onV));
            pin.setAlpha(.5f);   // quiet: the pin is a hint, not a highlight
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams((int) (16 * d), (int) (16 * d));
            plp.setMarginEnd((int) (6 * d));
            head.addView(pin, plp);
        }
        if (!all.isEmpty()) {   // top right: total items, or a "+N more >" pill (opens the full page) when there are more than 4
            boolean more = all.size() > MAXN;
            View rt;
            if (more) {
                LinearLayout pill = new LinearLayout(act);
                pill.setOrientation(LinearLayout.HORIZONTAL); pill.setGravity(Gravity.CENTER_VERTICAL);
                GradientDrawable pbg = new GradientDrawable();
                pbg.setColor(MaterialColors.getColor(act, com.google.android.material.R.attr.colorSecondaryContainer, 0xFFD0E8E0)); pbg.setCornerRadius(40 * d);
                pill.setBackground(pbg);
                pill.setPadding((int) (12 * d), (int) (5 * d), (int) (6 * d), (int) (5 * d));
                int onC = MaterialColors.getColor(act, com.google.android.material.R.attr.colorOnSecondaryContainer, 0xFF000000);
                pill.addView(text("+" + (all.size() - MAXN) + " more", 12.5f, true, onC));
                ImageView ar = new ImageView(act);
                ar.setImageResource(R.drawable.ic_chevron_right); ar.setImageTintList(ColorStateList.valueOf(onC));
                pill.addView(ar, new LinearLayout.LayoutParams((int) (18 * d), (int) (18 * d)));
                rt = pill;
            } else {
                TextView tv = text(all.size() + (all.size() == 1 ? " item" : " items"), 13, false, onV);
                tv.setPadding((int) (8 * d), (int) (6 * d), (int) (6 * d), (int) (6 * d));
                rt = tv;
            }
            rt.setOnClickListener(x -> { if (tagSel) toggleTag(t); else openTag(t); });
            rt.setOnLongClickListener(x -> { if (tagSel) toggleTag(t); else startTagSel(t); return true; });
            head.addView(rt, new LinearLayout.LayoutParams(-2, -2));
        }
        final Holder h = new Holder(); h.card = card;
        FrameLayout selwrap = new FrameLayout(act);
        h.ring = new ImageView(act); ((ImageView) h.ring).setImageResource(R.drawable.bg_ring);
        ImageView ck = new ImageView(act);
        ck.setBackgroundResource(R.drawable.bg_check_round); ck.setImageResource(R.drawable.ic_check_sel);
        ck.setImageTintList(ColorStateList.valueOf(ResourcesCompat.getColor(act.getResources(), R.color.check_tick, act.getTheme())));
        int cp = (int) (4 * d); ck.setPadding(cp, cp, cp, cp);
        h.check = ck;
        selwrap.addView(h.ring, new FrameLayout.LayoutParams(-1, -1));
        selwrap.addView(ck, new FrameLayout.LayoutParams(-1, -1));
        selwrap.setVisibility(GONE); selwrap.setTag("selwrap");
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams((int) (22 * d), (int) (22 * d));
        slp.setMarginStart((int) (4 * d)); slp.setMarginEnd((int) (6 * d));
        head.addView(selwrap, slp);
        wire(head, t, () -> openTag(t));
        box.addView(head);
        holders.put(t, h);

        // ---- grid: up to 3 files / folders + a plain arrow tile ----
        if (!l.isEmpty()) {
            int n = Math.min(MAXN, l.size());
            for (int r0 = 0; r0 < n; r0 += PER) {
                LinearLayout row = new LinearLayout(act);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setWeightSum(PER);
                for (int k = 0; k < PER; k++) {
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
                    lp.setMargins((int) (3 * d), 0, (int) (3 * d), 0);
                    if (r0 + k < n) row.addView(cell(l.get(r0 + k), t, onS, onV), lp);
                    else row.addView(new View(act), lp);
                }
                box.addView(row, new LinearLayout.LayoutParams(-1, -2));
            }
        }
        return card;
    }

    private View cell(final FileItem it, final int t, int onS, int onV) {
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        Square sq = new Square(act);
        boolean thumb = !it.dir && (Utils.isImage(it.name) || Utils.isVideo(it.name)) && !SvgLoader.is(it.name);
        if (thumb) {
            ShapeableImageView iv = new SafeImageView(act);
            iv.setShapeAppearanceModel(ShapeAppearanceModel.builder().setAllCornerSizes(16 * d).build());
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            ThumbLoader.into(iv, it.file, Utils.isVideo(it.name), FileAdapter.GRID_PX, it.date, () -> {
                int ip = (int) (20 * d); iv.setShapeAppearanceModel(ShapeAppearanceModel.builder().setAllCornerSizes(0f).build());
                iv.setPadding(ip, ip, ip, ip); iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setImageResource(FileAdapter.typeStyle(it)[0]);
            });
            sq.addView(iv, new FrameLayout.LayoutParams(-1, -1));
            if (Utils.isVideo(it.name)) {   // length of the video, bottom-left, white on see-through black
                TextView dr = new TextView(act);
                dr.setBackgroundResource(R.drawable.bg_duration);
                dr.setTextColor(0xFFFFFFFF); dr.setTextSize(9f); dr.setMaxLines(1); dr.setIncludeFontPadding(false);
                dr.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(act, R.font.rubik_bold));
                int ph = (int) (4 * d), pv = (int) (2 * d); dr.setPadding(ph, pv, ph, pv);
                dr.setVisibility(GONE);
                FrameLayout.LayoutParams dl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
                dl.setMargins((int) (5 * d), 0, 0, (int) (5 * d));
                sq.addView(dr, dl);
                VideoDur.into(dr, it.file);
            }
        } else {
            ImageView iv = new ImageView(act);
            int ip = (int) ((FileAdapter.bigIcon(it) ? 13 : 20) * d); iv.setPadding(ip, ip, ip, ip);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            if (ApkIcon.is(it)) { iv.setImageDrawable(null); ApkIcon.into(iv, it, null, () -> iv.setImageResource(FileAdapter.typeStyle(it)[0])); }
            else iv.setImageResource(FileAdapter.typeStyle(it)[0]);
            sq.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        }
        col.addView(sq, new LinearLayout.LayoutParams(-1, -2));
        TextView nm = text(it.name, Utils.isLand(act) ? 11 : 12, false, onS);   // file / folder names: normal weight
        nm.setEllipsize(TextUtils.TruncateAt.MIDDLE); nm.setGravity(Gravity.CENTER_HORIZONTAL);
        nm.setPadding(0, (int) ((Utils.isLand(act) ? 3 : 6) * d), 0, 0);
        col.addView(nm, new LinearLayout.LayoutParams(-1, -2));
        TextView sb = text(it.dir ? it.count + (it.count == 1 ? " item" : " items") : Utils.fmt(it.size), 10.5f, false, onV);
        sb.setGravity(Gravity.CENTER_HORIZONTAL);
        col.addView(sb, new LinearLayout.LayoutParams(-1, -2));
        wire(sq, t, () -> openItem(it));      // straight into the file / folder
        wire(col, t, () -> openItem(it));
        return col;
    }

    // ---------------- selecting tag cards ----------------
    private void applyAllSel() {
        for (int k = 0; k < holders.size(); k++) applySel(holders.keyAt(k));
    }

    private void applySel(int t) {
        Holder h = holders.get(t);
        if (h == null) return;
        boolean on = selT.contains(t);
        ((View) h.ring.getParent()).setVisibility(tagSel ? VISIBLE : GONE);
        h.check.setVisibility(on ? VISIBLE : GONE);
        h.card.setStrokeColor(Utils.primary(act));
        h.card.setStrokeWidth(on ? (int) (2 * d) : 0);
        h.card.setCardBackgroundColor(on ? MaterialColors.layer(Utils.cardColor(act), Utils.primary(act), 0.12f) : Utils.cardColor(act));
    }

    private void startTagSel(int t) {
        Utils.dropFocus(act, search);
        tagSel = true; selT.clear(); selT.add(t);
        selRow.removeAllViews();
        selButton(R.drawable.ic_share, "Share", () -> shareTags(null));
        if (Utils.qcInstalled(act)) selButton(R.drawable.ic_quickchat, "QuickChat", () -> shareTags(Utils.QC_PKG));
        View pin = selButton(R.drawable.ic_pin, "Pin to top", this::pinSel);
        pinLabel = pin.findViewById(R.id.sa_label);
        renameBtn = selButton(R.drawable.ic_edit, "Rename", this::renameSel);
        selButton(R.drawable.ic_remove_circle, "Remove tag", this::removeSel);
        selUiShow();
        applyAllSel(); updateTagSel();
    }

    private void toggleTag(int t) {
        if (!selT.remove(t)) selT.add(t);
        applySel(t); updateTagSel();
    }

    private void endTagSel() {
        if (!tagSel) return;
        tagSel = false; selT.clear();
        selUiHide();
        applyAllSel();
    }

    private void updateTagSel() {
        selTitle.setText(selT.size() + " selected");
        int files = 0;
        Map<String, Integer> tm = Utils.tags(act);
        for (Integer v : tm.values()) if (selT.contains(v)) files++;
        selSub.setText(files + (files == 1 ? " item" : " items")); selSub.setVisibility(VISIBLE);
        Set<Integer> pins = Utils.pinnedTags(act);
        boolean allPinned = pins.containsAll(selT);
        pinLabel.setText(allPinned ? "Unpin" : "Pin to top");
        renameBtn.setEnabled(selT.size() == 1); renameBtn.setAlpha(selT.size() == 1 ? 1f : .38f);
    }

    @Override void onSelectAll() {
        if (!tagSel) { super.onSelectAll(); return; }
        for (int k = 0; k < holders.size(); k++) selT.add(holders.keyAt(k));
        applyAllSel(); updateTagSel();
    }
    /** tag cards are selected (no files): the bottom buttons need at least one tag ticked */
    @Override boolean selReady() { return tagSel ? !selT.isEmpty() : super.selReady(); }
    @Override void onSelClose() { if (tagSel) endTagSel(); else super.onSelClose(); }
    @Override boolean canBack() { return tagSel || super.canBack(); }
    @Override boolean back() { if (tagSel) { endTagSel(); return true; } return super.back(); }

    private List<File> selTagFiles() {
        List<File> r = new ArrayList<>();
        for (Map.Entry<String, Integer> e : Utils.tags(act).entrySet()) {
            File f = new File(e.getKey());
            if (selT.contains(e.getValue()) && f.exists()) r.add(f);
        }
        return r;
    }

    private void shareTags(String pkg) {
        List<File> fs = selTagFiles();
        if (fs.isEmpty()) { Toast.makeText(act, "No files in the selected tags", Toast.LENGTH_SHORT).show(); return; }
        Utils.sendFiles(act, fs, pkg);
    }

    private void pinSel() {
        Set<Integer> pins = Utils.pinnedTags(act);
        boolean all = pins.containsAll(selT);
        if (all) pins.removeAll(selT);
        else { Set<Integer> n = new LinkedHashSet<>(selT); n.addAll(pins); pins = n; }   // newly pinned go first
        Utils.setPinnedTags(act, pins);
        Toast.makeText(act, all ? "Unpinned" : "Pinned to top", Toast.LENGTH_SHORT).show();
        endTagSel(); refresh();
    }

    private void renameSel() {
        if (selT.size() != 1) return;
        final int t = selT.iterator().next();
        final String cur = Utils.TAG_NAMES[t];
        View in = android.view.LayoutInflater.from(act).inflate(R.layout.dialog_input, null);
        final TextInputLayout til = in.findViewById(R.id.til);
        final TextInputEditText et = in.findViewById(R.id.et);
        til.setHint("Tag name");
        et.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(Utils.TAG_NAME_MAX)});
        et.setText(cur); et.setSelection(et.length());
        final androidx.appcompat.app.AlertDialog dlg = new MaterialAlertDialogBuilder(act).setTitle("Rename tag").setView(in)
                .setNegativeButton("Cancel", null).setPositiveButton("Rename", null).create();
        dlg.setOnShowListener(x -> { Utils.showKeyboard(dlg, et); dlg.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(b -> {
            String n = String.valueOf(et.getText()).trim();
            if (n.isEmpty()) { til.setError("Enter a name"); return; }
            if (!n.equalsIgnoreCase(cur) && Utils.tagNameTaken(n)) { til.setError("This tag already exists"); return; }
            Utils.renameTag(act, t, n); Utils.touch();
            dlg.dismiss(); endTagSel(); refresh();
        }); });
        dlg.show();
    }

    private void removeSel() {
        if (selT.isEmpty()) return;
        final List<Integer> ts = new ArrayList<>(selT);
        String what = ts.size() == 1 ? "the tag “" + Utils.TAG_NAMES[ts.get(0)] + "”" : ts.size() + " tags";
        new MaterialAlertDialogBuilder(act).setTitle("Remove tag")
                .setMessage("Remove " + what + "? Your files stay where they are, they just lose the tag.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Remove", (dd, w) -> {
                    Collections.sort(ts, Collections.reverseOrder());   // highest first: indexes below stay valid
                    for (int t : ts) Utils.removeTag(act, t);
                    Utils.touch();
                    endTagSel(); refresh();
                    Toast.makeText(act, "Tag removed", Toast.LENGTH_SHORT).show();
                }).show();
    }

    @Override void headerMenu() { }

    @Override void onRemove(List<File> fs) {
        Map<String, Integer> m = Utils.tags(act);
        for (File f : fs) m.remove(f.getAbsolutePath());
        Utils.setTags(act, m); Utils.touch();
    }
    @Override String removeLabel() { return "Remove tag"; }
}
