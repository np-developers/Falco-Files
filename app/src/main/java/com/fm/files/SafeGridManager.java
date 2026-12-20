package com.fm.files;

import android.content.Context;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/** GridLayoutManager with the same protection as {@link SafeLinearManager} */
final class SafeGridManager extends GridLayoutManager {
    SafeGridManager(Context c, int span) { super(c, span); }
    @Override public void onLayoutChildren(RecyclerView.Recycler r, RecyclerView.State st) {
        try { super.onLayoutChildren(r, st); } catch (IndexOutOfBoundsException e) { Utils.log(e); }
    }
    @Override public int scrollVerticallyBy(int dy, RecyclerView.Recycler r, RecyclerView.State st) {
        try { return super.scrollVerticallyBy(dy, r, st); } catch (IndexOutOfBoundsException e) { Utils.log(e); return 0; }
    }
}
