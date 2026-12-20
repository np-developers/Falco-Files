package com.fm.files;

import android.content.Context;
import android.util.AttributeSet;
import com.google.android.material.imageview.ShapeableImageView;

/**
 * ShapeableImageView clips its picture to a shape that is calculated only when the view's SIZE changes.
 * The lists recycle the same tile for a photo (no padding) and for an icon (big padding): the padding changed,
 * the size did not, so the old clip stayed and icons / photos were cut off or shown too small.
 * This view recalculates the clip every time the padding changes.
 */
public class SafeImageView extends ShapeableImageView {
    private int pl = -1, pt = -1, pr = -1, pb = -1;

    public SafeImageView(Context c) { super(c); }
    public SafeImageView(Context c, AttributeSet a) { super(c, a); }
    public SafeImageView(Context c, AttributeSet a, int s) { super(c, a, s); }

    @Override public void setPadding(int l, int t, int r, int b) {
        super.setPadding(l, t, r, b);
        refreshClip();
    }

    @Override public void setPaddingRelative(int s, int t, int e, int b) {
        super.setPaddingRelative(s, t, e, b);
        refreshClip();
    }

    private void refreshClip() {
        int l = getPaddingLeft(), t = getPaddingTop(), r = getPaddingRight(), b = getPaddingBottom();
        if (l == pl && t == pt && r == pr && b == pb) return;
        pl = l; pt = t; pr = r; pb = b;
        if (getWidth() > 0 && getHeight() > 0 && getShapeAppearanceModel() != null)
            setShapeAppearanceModel(getShapeAppearanceModel());   // re-runs the clip calculation with the new padding
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        pl = getPaddingLeft(); pt = getPaddingTop(); pr = getPaddingRight(); pb = getPaddingBottom();
    }
}
