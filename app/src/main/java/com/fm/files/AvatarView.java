package com.fm.files;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import com.google.android.material.color.MaterialColors;

/** My avatar: the profile photo, else a circle with the first letter of my name. Call refresh() after a change. */
public class AvatarView extends FrameLayout {
    private static Bitmap cached;
    private static long cachedVersion = -1;

    private boolean shown;
    private String shownLetter;
    private Bitmap shownBmp;
    private final ImageView photo;
    private final TextView letter;

    public AvatarView(Context c) { this(c, null); }

    public AvatarView(Context c, AttributeSet a) {
        super(c, a);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(MaterialColors.getColor(c, com.google.android.material.R.attr.colorPrimaryContainer, 0));
        setBackground(g);
        letter = new TextView(c);
        letter.setGravity(Gravity.CENTER);
        letter.setIncludeFontPadding(false);
        letter.setTextColor(MaterialColors.getColor(c, com.google.android.material.R.attr.colorOnPrimaryContainer, 0));
        addView(letter, new LayoutParams(-1, -1));
        photo = new ImageView(c);
        photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        addView(photo, new LayoutParams(-1, -1));
        setClipToOutline(true);
        setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(android.view.View v, android.graphics.Outline o) { o.setOval(0, 0, v.getWidth(), v.getHeight()); }
        });
        if (!isInEditMode()) refresh(); else letter.setText("A");
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        letter.setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.min(w, h) * 0.42f);
    }

    public void refresh() {
        Context c = getContext();
        String n = Profile.name(c).trim();
        String L = n.isEmpty() ? "?" : n.substring(0, n.offsetByCodePoints(0, 1)).toUpperCase();
        Bitmap b = load(c);
        if (shown && L.equals(shownLetter) && b == shownBmp) return;   // same name + same photo: no view is touched (this runs at every return to Home, while a page slides out)
        shown = true; shownLetter = L; shownBmp = b;
        letter.setText(L);
        photo.setImageBitmap(b);
        photo.setVisibility(b == null ? GONE : VISIBLE);
        invalidate();
    }

    private static Bitmap load(Context c) {
        if (!Profile.hasPhoto(c)) { cached = null; cachedVersion = -1; return null; }
        long v = Profile.photoVersion(c);
        if (cached != null && cachedVersion == v) return cached;
        Bitmap b = BitmapFactory.decodeFile(Profile.photoFile(c).getAbsolutePath());
        cached = b;
        cachedVersion = v;
        return b;
    }
}
