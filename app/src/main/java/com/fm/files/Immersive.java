package com.fm.files;

import android.app.Activity;
import android.view.Window;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

/**
 * Settings > "Hide status bar in horizontal" (default ON): while the phone is horizontal the status bar AND the navigation buttons / gesture bar are hidden
 * (a swipe from the edge shows them for a moment, then they go away again). Vertical: the bars are always shown.
 */
final class Immersive {
    private Immersive() { }

    static void apply(Activity a) {
        try {
            if (a == null || a.isFinishing() || a.isDestroyed() || a instanceof MediaViewerActivity) return;   // the media viewer runs its own full screen
            Window w = a.getWindow();
            if (w == null || w.getDecorView() == null) return;
            WindowInsetsControllerCompat c = WindowCompat.getInsetsController(w, w.getDecorView());
            if (c == null) return;
            if (Utils.isLand(a) && Profile.hideStatusLand(a)) {
                c.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                c.hide(WindowInsetsCompat.Type.systemBars());
            } else {
                c.show(WindowInsetsCompat.Type.systemBars());
            }
        } catch (Throwable t) { Utils.log(t); }
    }
}
