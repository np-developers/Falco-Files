package com.fm.files;

import android.app.Activity;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

/**
 * Remembers where the last finger went down, so a picture / video can zoom open from the thumbnail that was tapped
 * (and shrink back into it on back). Works for every screen that opens the viewer: folders, Recent, search ...
 */
final class ZoomFrom {
    private ZoomFrom() { }

    private static float x, y;
    private static long at;

    static void down(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { x = e.getRawX(); y = e.getRawY(); at = System.currentTimeMillis(); }
    }

    /** screen rect {l, t, r, b} of the thumbnail under the last touch (or a small square around the touch); null when the open was not a tap */
    static int[] rectFor(Activity a) {
        if (a == null || System.currentTimeMillis() - at > 2500) return null;
        View decor = a.getWindow().getDecorView();
        float d = a.getResources().getDisplayMetrics().density;
        Rect best = hit(decor, (int) x, (int) y, 36 * d);
        if (best == null) { int h = (int) (40 * d); best = new Rect((int) x - h, (int) y - h, (int) x + h, (int) y + h); }
        return new int[]{best.left, best.top, best.right, best.bottom};
    }

    /** deepest picture view (at least minSize wide) that contains the point */
    private static Rect hit(View v, int px, int py, float minSize) {
        if (v.getVisibility() != View.VISIBLE) return null;
        int[] loc = new int[2];
        v.getLocationOnScreen(loc);
        if (px < loc[0] || py < loc[1] || px > loc[0] + v.getWidth() || py > loc[1] + v.getHeight()) return null;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = g.getChildCount() - 1; i >= 0; i--) {
                Rect r = hit(g.getChildAt(i), px, py, minSize);
                if (r != null) return r;
            }
        }
        if (v instanceof ImageView && v.getWidth() >= minSize && v.getHeight() >= minSize)
            return new Rect(loc[0], loc[1], loc[0] + v.getWidth(), loc[1] + v.getHeight());
        return null;
    }
}
