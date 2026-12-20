package com.fm.files;

import android.content.Context;
import android.provider.Settings;

/**
 * The phone's own page animation (a screen opening / the screen on top sliding out) has no "finished" callback for us, so every screen used to wait a
 * fixed 400 ms before it did its own work (refresh of the cards / list, folder watchers, search again ...). On Android 14-16 the standard
 * page animation lasts longer than that once its start-up is counted (it begins a few frames AFTER onResume), so that work still landed in the tail
 * of the slide: cards / rows changed and layouts ran under the moving page = the "other page showing through / judder" in the middle of the animation.
 *
 * settleMs() is the time after onCreate / onResume at which the slide is surely over. It follows the phone's own "Transition animation scale"
 * (Developer options): scale 1 = 750 ms, 0.5 = 500 ms, animations off = almost at once.
 */
final class PageAnim {
    private PageAnim() { }

    private static final long SLIDE_MS = 500;    // the standard page animation (up to ~450 ms) + the few frames before it starts
    private static final long MARGIN_MS = 250;   // a little air so the last frames of the slide are completely clean

    static long settleMs(Context c) {
        float s = 1f;
        try { s = Settings.Global.getFloat(c.getContentResolver(), Settings.Global.TRANSITION_ANIMATION_SCALE, 1f); } catch (Throwable ignored) { }
        if (s <= 0f) return 120;                  // page animation switched off: nothing slides, nothing to wait for
        if (s > 5f) s = 5f;
        return Math.round(SLIDE_MS * s) + MARGIN_MS;
    }
}
