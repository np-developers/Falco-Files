package com.fm.files;

import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Swipe to select: after the first long press (which starts selection) keep the finger down and slide over other files -
 * they are selected as you pass them (and the way back un-selects them). In selection mode the round tick of a row can
 * be dragged the same way (down = select, or un-select when you started on a ticked row). Near the top / bottom edge the
 * list scrolls by itself.
 */
final class DragSelect implements RecyclerView.OnItemTouchListener {
    interface Host { void toggle(FileAdapter ad, FileItem it); }

    private static final WeakHashMap<RecyclerView, DragSelect> ATTACHED = new WeakHashMap<>();

    static void attach(RecyclerView rv, Host h) {
        if (rv == null || ATTACHED.containsKey(rv)) return;
        DragSelect d = new DragSelect(rv, h);
        ATTACHED.put(rv, d);
        rv.addOnItemTouchListener(d);
    }

    /** called by the adapter when a long press has just been handled; first = it started the selection */
    static void longPressed(RecyclerView rv, FileItem it, boolean started) {
        DragSelect d = rv == null ? null : ATTACHED.get(rv);
        if (d == null || !started) return;
        d.arm(it, true, true);
    }

    private final RecyclerView rv;
    private final Host host;
    private final int slop;
    private final float edge;
    private boolean armed, active, mode, startDone;
    private int startPos = -1, lastPos = -1;
    private float downX, downY, curX, curY;
    private final Set<FileItem> base = new HashSet<>();        // selection when the drag began (grid: the box is added to / taken from it)
    private Set<FileItem> boxed = new LinkedHashSet<>();       // files inside the box right now
    private FileItem startItem;
    private final Runnable scroll = new Runnable() {
        @Override public void run() {
            if (!active) return;
            int h = rv.getHeight();
            int dy = 0;
            // the edge zone is at most a fifth of the list (horizontal view: the list is short, 72 dp used to be most of it), and the list only runs by itself
            // when the finger has really been dragged toward that edge - a plain tap / long press on the first or last rows must never make it jump
            float e = Math.min(edge, h * 0.2f);
            float far = slop * 3f;
            if (curY < e && curY < downY - far) dy = -Math.round((e - Math.max(0f, curY)) / e * 28f) - 4;
            else if (curY > h - e && curY > downY + far) dy = Math.round((Math.min((float) h, curY) - (h - e)) / e * 28f) + 4;
            if (dy != 0) { rv.scrollBy(0, dy); hit(curX, curY); }
            rv.postOnAnimation(this);
        }
    };

    private DragSelect(RecyclerView rv, Host h) {
        this.rv = rv; this.host = h;
        slop = ViewConfiguration.get(rv.getContext()).getScaledTouchSlop();
        edge = 72 * rv.getResources().getDisplayMetrics().density;
    }

    private FileAdapter ad() { return rv.getAdapter() instanceof FileAdapter ? (FileAdapter) rv.getAdapter() : null; }

    private void arm(FileItem it, boolean m, boolean done) {
        FileAdapter a = ad();
        if (a == null || it == null) return;
        armed = true; active = false; mode = m; startDone = done; startItem = it;
        startPos = lastPos = a.items.indexOf(it);
        base.clear(); base.addAll(a.sel); boxed.clear();
        if (done) base.remove(it);   // the long press already ticked it: it belongs to the drag (so dragging back over it can un-tick it)
    }

    private void reset() {
        armed = false; active = false; startItem = null; startPos = lastPos = -1;
        rv.removeCallbacks(scroll);
    }

    @Override public boolean onInterceptTouchEvent(@NonNull RecyclerView r, @NonNull MotionEvent e) {
        FileAdapter a = ad();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                reset();
                downX = curX = e.getX(); downY = curY = e.getY();
                if (a != null && a.selMode && !a.grid) {   // list: a touch on a row's round tick can be dragged
                    View c = rv.findChildViewUnder(downX, downY);
                    RecyclerView.ViewHolder vh = c == null ? null : rv.getChildViewHolder(c);
                    View wrap = vh instanceof FileAdapter.VH ? ((FileAdapter.VH) vh).selwrap : null;
                    int p = vh == null ? -1 : vh.getBindingAdapterPosition();
                    if (wrap != null && wrap.getVisibility() == View.VISIBLE && p >= 0 && a.items.get(p).header == null
                            && downX >= c.getLeft() + wrap.getLeft() - 16 && downX <= c.getLeft() + wrap.getRight() + 16) {
                        FileItem it = a.items.get(p);
                        arm(it, !a.sel.contains(it), false);
                    }
                }
                return false;
            case MotionEvent.ACTION_MOVE:
                if (!armed) return false;
                curX = e.getX(); curY = e.getY();
                if (!active && (startDone || Math.abs(e.getY() - downY) > slop) && (Math.abs(e.getY() - downY) > slop || Math.abs(e.getX() - downX) > slop)) {
                    // tick drags need a mostly vertical move; after a long press any move counts
                    if (!startDone && Math.abs(e.getX() - downX) > Math.abs(e.getY() - downY)) { reset(); return false; }
                    active = true;
                    if (r.getParent() != null) r.getParent().requestDisallowInterceptTouchEvent(true);
                    if (!startDone) { startDone = true; apply(startItem); }
                    rv.postOnAnimation(scroll);
                    return true;
                }
                return false;
            default:
                reset();
                return false;
        }
    }

    @Override public void onTouchEvent(@NonNull RecyclerView r, @NonNull MotionEvent e) {
        if (!active) return;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_MOVE: curX = e.getX(); curY = e.getY(); hit(e.getX(), e.getY()); break;
            case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL: reset(); break;
        }
    }

    @Override public void onRequestDisallowInterceptTouchEvent(boolean b) { }

    /** selects (mode) every file between the last position and the one under the finger */
    private void hit(float x, float y) {
        FileAdapter a = ad();
        if (a == null) return;
        View c = rv.findChildViewUnder(Math.max(0f, Math.min(x, rv.getWidth() - 1f)), Math.max(0f, Math.min(y, rv.getHeight() - 1f)));
        if (c == null && a.grid) c = nearestChild(x, y);   // grid: the gap between two tiles counts as the closest tile
        if (c == null) return;
        int p = rv.getChildAdapterPosition(c);
        if (p < 0 || p == lastPos) return;
        if (a.grid && rv.getLayoutManager() instanceof GridLayoutManager) { box(a, (GridLayoutManager) rv.getLayoutManager(), p); lastPos = p; return; }
        int from = lastPos < 0 ? p : lastPos;
        int step = p > from ? 1 : -1;
        for (int k = from + step; k != p + step; k += step) {
            if (k < 0 || k >= a.items.size()) break;
            // going back over files toward the start un-does them
            boolean back = (step > 0 && k <= startPos) || (step < 0 && k >= startPos);
            apply(a.items.get(k), back ? !mode : mode);
        }
        lastPos = p;
    }

    /** grid: the closest tile to the finger (finger in the gap between tiles / in the side padding) */
    private View nearestChild(float x, float y) {
        View best = null; float bd = Float.MAX_VALUE;
        for (int i = 0; i < rv.getChildCount(); i++) {
            View v = rv.getChildAt(i);
            if (v == null) continue;
            float dx = x < v.getLeft() ? v.getLeft() - x : x > v.getRight() ? x - v.getRight() : 0f;
            float dy = y < v.getTop() ? v.getTop() - y : y > v.getBottom() ? y - v.getBottom() : 0f;
            float d = dx * dx + dy * dy;
            if (d < bd) { bd = d; best = v; }
        }
        return best;
    }

    /**
     * grid: drag like a rubber-band box. Everything inside the rectangle between the tile where the drag began and the tile under
     * the finger (by row and column, not by list order) is selected; tiles that leave the box go back to how they were before.
     */
    private void box(FileAdapter a, GridLayoutManager lm, int p) {
        int sc = lm.getSpanCount();
        GridLayoutManager.SpanSizeLookup sl = lm.getSpanSizeLookup();
        int sp = startPos < 0 ? p : startPos;
        int r1 = sl.getSpanGroupIndex(sp, sc), r2 = sl.getSpanGroupIndex(p, sc);
        int c1 = sl.getSpanIndex(sp, sc), c2 = sl.getSpanIndex(p, sc);
        int c1e = c1 + Math.max(1, sl.getSpanSize(sp)) - 1, c2e = c2 + Math.max(1, sl.getSpanSize(p)) - 1;
        int rLo = Math.min(r1, r2), rHi = Math.max(r1, r2), cLo = Math.min(c1, c2), cHi = Math.max(c1e, c2e);
        int lo = Math.max(0, Math.min(sp, p) - sc), hi = Math.min(a.items.size() - 1, Math.max(sp, p) + sc);
        Set<FileItem> now = new LinkedHashSet<>();
        for (int k = lo; k <= hi; k++) {
            FileItem it = a.items.get(k);
            if (it.header != null || it.moreKey != null) continue;
            int r = sl.getSpanGroupIndex(k, sc);
            if (r < rLo || r > rHi) continue;
            int c = sl.getSpanIndex(k, sc), ce = c + Math.max(1, sl.getSpanSize(k)) - 1;
            if (ce < cLo || c > cHi) continue;
            now.add(it);
        }
        for (FileItem it : boxed) if (!now.contains(it)) setSel(a, it, base.contains(it));   // left the box: back to before
        for (FileItem it : now) setSel(a, it, mode ? true : false);
        boxed = now;
    }

    private void setSel(FileAdapter a, FileItem it, boolean on) {
        if (a.sel.contains(it) != on) host.toggle(a, it);
    }

    private void apply(FileItem it) { apply(it, mode); }

    private void apply(FileItem it, boolean on) {
        FileAdapter a = ad();
        if (a == null || it == null || it.header != null || it.moreKey != null) return;
        if (a.sel.contains(it) != on && it != startItem) host.toggle(a, it);
        else if (it == startItem && a.sel.contains(it) != mode) host.toggle(a, it);
    }
}
