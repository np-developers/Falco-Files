package com.fm.files;

import android.content.Context;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/** LinearLayoutManager that never takes the app down when the list changes under it ("Inconsistency detected" while results / files change during a layout or scroll): that one layout is skipped and the next one is made normally */
final class SafeLinearManager extends LinearLayoutManager {
    SafeLinearManager(Context c) { super(c); }
    @Override public void onLayoutChildren(RecyclerView.Recycler r, RecyclerView.State st) {
        try { super.onLayoutChildren(r, st); } catch (IndexOutOfBoundsException e) { Utils.log(e); }
    }
    @Override public int scrollVerticallyBy(int dy, RecyclerView.Recycler r, RecyclerView.State st) {
        try { return super.scrollVerticallyBy(dy, r, st); } catch (IndexOutOfBoundsException e) { Utils.log(e); return 0; }
    }
}
