package com.fm.files;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.widget.HorizontalScrollView;

/** chip row inside the swipe pager: dragging on it scrolls only the chips, the page never moves */
public class ChipScroll extends HorizontalScrollView {
    public ChipScroll(Context c) { super(c); }
    public ChipScroll(Context c, AttributeSet a) { super(c, a); }
    public ChipScroll(Context c, AttributeSet a, int s) { super(c, a, s); }

    @Override public boolean dispatchTouchEvent(MotionEvent ev) {
        if (getParent() != null) {
            int m = ev.getActionMasked();
            if (m == MotionEvent.ACTION_DOWN) getParent().requestDisallowInterceptTouchEvent(true);
            else if (m == MotionEvent.ACTION_UP || m == MotionEvent.ACTION_CANCEL) getParent().requestDisallowInterceptTouchEvent(false);
        }
        return super.dispatchTouchEvent(ev);
    }
}
