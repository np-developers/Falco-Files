package com.fm.files;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import androidx.core.graphics.ColorUtils;
import com.google.android.material.color.MaterialColors;

/** Navigation colours that follow the colour family of the theme (light mode):
 *  green family  -> bar / search button #E7E8DE, active pill #CFEDA1
 *  red / orange / pink family -> bar / search button #F7E4E1, active pill #FFDAD4
 *  any other family (blue, purple, teal ...) -> the same recipe, built from that colour's own hue.
 *  The search icon is NOT themed (a neutral grey). Dark mode keeps the plain Material colours. */
final class NavPalette {
    private NavPalette() { }

    static final int GREEN_BAR = 0xFFE7E8DE, GREEN_ACTIVE = 0xFFCFEDA1;
    static final int WARM_BAR = 0xFFF7E4E1, WARM_ACTIVE = 0xFFFFDAD4;

    private static boolean dark(Context c) {
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    /** hue (0..360) of the theme's colour family */
    private static float hue(Context c) {
        int pc = MaterialColors.getColor(c, com.google.android.material.R.attr.colorPrimaryContainer, 0xFFB8E0D0);
        float[] hsl = new float[3];
        ColorUtils.colorToHSL(pc, hsl);
        return hsl[0];
    }

    private static boolean isGreen(float h) { return h >= 50f && h < 165f; }
    private static boolean isWarm(float h) { return h >= 330f || h < 45f; }

    /** true when Material You dynamic colour is on: the nav then uses the real theme roles (wallpaper colours) */
    static boolean dynamic(Context c) {
        return Profile.dynamic(c) && com.google.android.material.color.DynamicColors.isDynamicColorAvailable();
    }

    private static int role(Context c, int attr, int fallback) { return MaterialColors.getColor(c, attr, fallback); }

    /** icon / label colour that sits on the active pill */
    static int onActive(Context c) {
        return role(c, com.google.android.material.R.attr.colorOnPrimaryContainer, 0xFF00201A);
    }

    /** the bar (capsule / classic bar / rail) and the search button */
    static int bar(Context c) {
        if (dark(c)) return darkBar(c);
        if (dynamic(c)) {   // soft surface lightly washed with the wallpaper colour, so the active pill stands out clearly
            int surf = role(c, com.google.android.material.R.attr.colorSurfaceContainerHigh, 0xFFE7E8DE);
            int pc = role(c, com.google.android.material.R.attr.colorPrimaryContainer, 0xFFCFEDA1);
            return ColorUtils.blendARGB(surf, pc, 0.22f);
        }
        float h = hue(c);
        if (isGreen(h)) return GREEN_BAR;
        if (isWarm(h)) return WARM_BAR;
        return fromHue(h, 0.30f, 0.91f);
    }

    /** the active tab's pill */
    static int active(Context c) {
        if (dark(c) || dynamic(c)) return role(c, com.google.android.material.R.attr.colorPrimaryContainer, 0xFFB8E0D0);
        float h = hue(c);
        if (isGreen(h)) return GREEN_ACTIVE;
        if (isWarm(h)) return WARM_ACTIVE;
        return fromHue(h, 0.70f, 0.85f);
    }

    /** the search icon: neutral, not taken from the theme */
    static int searchIcon(Context c) { return dark(c) ? 0xFFCCCCCC : 0xFF444444; }

    private static int fromHue(float h, float s, float l) { return ColorUtils.HSLToColor(new float[]{h, s, l}); }

    private static int darkBar(Context c) {
        int surf = MaterialColors.getColor(c, com.google.android.material.R.attr.colorSurfaceContainerHighest, 0xFF2A2F2E);
        int pc = MaterialColors.getColor(c, com.google.android.material.R.attr.colorPrimaryContainer, 0xFF2F4F45);
        return ColorUtils.blendARGB(surf, pc, 0.45f);
    }
}
