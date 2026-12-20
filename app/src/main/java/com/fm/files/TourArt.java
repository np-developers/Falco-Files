package com.fm.files;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;
import android.view.animation.LinearInterpolator;
import androidx.core.content.ContextCompat;
import androidx.core.content.res.ResourcesCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.PathParser;
import com.google.android.material.color.MaterialColors;
import java.util.HashMap;

/**
 * One animated picture of the first-start tour (TourActivity). Everything is drawn with the Canvas in a fixed 360 x 340 "dp" space that is scaled to fit,
 * so the pictures look the same on every screen. The little phone shows the REAL Falco Files screens (same header, storage card with the home-screen eagle,
 * category cards, collections, capsule bar and the Quick folders panel) in the app's own colours, icons and font (light / dark).
 * Each picture is a looping story: t = 0..1 is the loop, age = seconds since the picture appeared (for things that must play only once, like pop-ins).
 * The animation starts when the page is attached, pauses while the window is hidden, and stands still on a finished frame when animations are off.
 */
final class TourArt extends View {
    static final int WELCOME = 0, QUICK = 1, HOME = 2, BUBBLE = 3, DROP = 4, SAFE = 5, WIFI = 6;
    private static final long[] PERIOD = {8000, 6400, 6400, 7600, 7600, 7200, 6000};
    private static final float W0 = 360f, H0 = 340f;
    // the mock phone's screen (logic units)
    private static final float SL = 105f, SR = 255f, ST = 11f, SB = 329f;

    private final int kind, accent, bg, ink, bezel, onAccent;
    private final int surf, storageC, primary, primCont, onPrimCont, pillOff, badgeOff;
    private final int cP, cS, cT;                       // the home-screen eagle's colours (same recipe as EagleView)
    private final boolean night;
    private final float d;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint maskP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix mm = new Matrix();
    private final LinearGradient fadeShader = new LinearGradient(0f, 0f, 1f, 0f, 0x00FFFFFF, 0xFFFFFFFF, Shader.TileMode.CLAMP);
    private final RectF rect = new RectF();
    private final Path path = new Path();
    private final Path eyeHalf = new Path();
    private final Path[] eagle = new Path[7];
    private final Typeface tfB, tfM;
    private final HashMap<Long, Drawable> icons = new HashMap<>();
    private ValueAnimator va;
    private float t, age;
    private long born;

    TourArt(Context c, int kind, int accent) {
        super(c);
        this.kind = kind;
        this.accent = accent;
        d = c.getResources().getDisplayMetrics().density;
        night = Utils.isNight(c);
        bg = Utils.bgColor(c);
        surf = Utils.surface(c);
        primary = Utils.primary(c);
        ink = MaterialColors.getColor(c, com.google.android.material.R.attr.colorOnSurface, night ? Color.WHITE : 0xFF1B1B1B);
        primCont = MaterialColors.getColor(c, com.google.android.material.R.attr.colorPrimaryContainer, MaterialColors.layer(surf, primary, 0.2f));
        onPrimCont = MaterialColors.getColor(c, com.google.android.material.R.attr.colorOnPrimaryContainer, ink);
        storageC = Utils.storageCardColor(c);
        bezel = night ? 0xFF3B4048 : 0xFF1F2328;
        onAccent = ColorUtils.calculateLuminance(accent) > 0.40 ? 0xFF1B1B1B : Color.WHITE;
        // the Quick folders tiles, exactly like ControlPanel
        pillOff = night ? MaterialColors.layer(bg, Color.WHITE, 0.10f) : MaterialColors.layer(bg, primary, 0.12f);
        badgeOff = night ? ColorUtils.blendARGB(pillOff, ink, 0.14f) : ColorUtils.blendARGB(pillOff, Color.WHITE, 0.55f);
        // the eagle: same colours as the one on the home screen's storage card
        cP = EagleView.vivid(MaterialColors.getColor(c, androidx.appcompat.R.attr.colorPrimary, 0xFF3070D0), 1.30f, night ? 1.12f : 1.04f);
        cS = EagleView.vivid(MaterialColors.getColor(c, com.google.android.material.R.attr.colorSecondary, 0xFF2A4A8A), 1.35f, night ? 1.30f : 1.18f);
        cT = EagleView.vivid(MaterialColors.getColor(c, com.google.android.material.R.attr.colorTertiary, 0xFFE0A030), 1.35f, night ? 1.12f : 1.06f);
        String[] pd = {EagleView.P_SPIKE, EagleView.P_CREST, EagleView.P_BROW, EagleView.P_NECK_SHADOW, EagleView.P_COLLAR, EagleView.P_BEAK, EagleView.P_NOSTRIL};
        for (int i = 0; i < pd.length; i++) eagle[i] = PathParser.createPathFromPathData(pd[i]);
        eyeHalf.addArc(new RectF(-52f, -44f, 52f, 44f), 0f, 180f);
        eyeHalf.close();
        maskP.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        Typeface b = ResourcesCompat.getFont(c, R.font.rubik_bold), m = ResourcesCompat.getFont(c, R.font.rubik_medium);
        tfB = b != null ? b : Typeface.DEFAULT_BOLD;
        tfM = m != null ? m : Typeface.DEFAULT;
        setWillNotDraw(false);
    }

    // ---------------- life cycle ----------------
    /** true = this picture starts by itself when it is attached (the first page); the others wait until the page is opened (Next / swipe) */
    boolean autoplay;

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (autoplay || !ValueAnimator.areAnimatorsEnabled()) play(); else rest();
    }

    /** (re)start the story from its first frame */
    void play() {
        if (!isAttachedToWindow()) return;
        born = SystemClock.uptimeMillis();
        if (va != null) { va.cancel(); va = null; }
        if (ValueAnimator.areAnimatorsEnabled()) {
            t = 0f; age = 0f;
            va = ValueAnimator.ofFloat(0f, 1f);
            va.setDuration(PERIOD[kind]);
            va.setRepeatCount(ValueAnimator.INFINITE);
            va.setInterpolator(new LinearInterpolator());
            va.addUpdateListener(a -> {
                t = (Float) a.getAnimatedValue();
                age = (SystemClock.uptimeMillis() - born) / 1000f;
                invalidate();
            });
            va.start();
        } else {   // animations are off on this phone: one nice finished frame
            t = 0.60f; age = 10f;
            invalidate();
        }
    }

    /** stand still on the first frame until play() is called */
    void rest() {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        if (va != null) { va.cancel(); va = null; }
        t = 0f; age = 0f;
        invalidate();
    }

    @Override protected void onDetachedFromWindow() {
        if (va != null) { va.cancel(); va = null; }
        super.onDetachedFromWindow();
    }

    @Override protected void onWindowVisibilityChanged(int v) {
        super.onWindowVisibilityChanged(v);
        if (va == null) return;
        if (v == VISIBLE) { if (va.isPaused()) va.resume(); }
        else if (va.isRunning()) va.pause();
    }

    // ---------------- small helpers ----------------
    private static float cl(float v) { return v < 0f ? 0f : (v > 1f ? 1f : v); }
    private static float seg(float x, float a, float b) { return cl((x - a) / (b - a)); }
    private static float eo(float x) { float f = 1f - x; return 1f - f * f * f; }
    private static float eio(float x) { return x < 0.5f ? 4f * x * x * x : 1f - (float) Math.pow(-2f * x + 2f, 3) / 2f; }
    private static float eob(float x) { float c1 = 1.70158f, c3 = c1 + 1f, f = x - 1f; return 1f + c3 * f * f * f + c1 * f * f; }
    private static float lerp(float a, float b, float x) { return a + (b - a) * x; }
    private static int al(int c, float a) { return ColorUtils.setAlphaComponent(c, Math.round(255f * cl(a))); }

    private void fill(Canvas c, float l, float t0, float r, float b, float rad, int col) {
        p.setStyle(Paint.Style.FILL); p.setColor(col);
        rect.set(l, t0, r, b);
        c.drawRoundRect(rect, rad, rad, p);
    }
    private void fillCircle(Canvas c, float x, float y, float r, int col) {
        if (r <= 0f) return;
        p.setStyle(Paint.Style.FILL); p.setColor(col);
        c.drawCircle(x, y, r, p);
    }
    private void strokeCircle(Canvas c, float x, float y, float r, int col, float w) {
        if (r <= 0f) return;
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(w); p.setColor(col);
        c.drawCircle(x, y, r, p);
        p.setStyle(Paint.Style.FILL);
    }
    private void strokeRR(Canvas c, float l, float t0, float r, float b, float rad, int col, float w) {
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(w); p.setColor(col);
        rect.set(l, t0, r, b);
        c.drawRoundRect(rect, rad, rad, p);
        p.setStyle(Paint.Style.FILL);
    }
    private void text(Canvas c, String s, float x, float y, float size, int col, boolean bold, Paint.Align al) {
        tp.setTextSize(size); tp.setColor(col); tp.setTypeface(bold ? tfB : tfM); tp.setTextAlign(al);
        c.drawText(s, x, y, tp);
    }
    private float tw(String s, float size, boolean bold) {
        tp.setTextSize(size); tp.setTypeface(bold ? tfB : tfM);
        return tp.measureText(s);
    }

    /** a vector icon, centred, fitted into a size x size box; tint 0 = its own colours */
    private void icon(Canvas c, int res, float cx, float cy, float size, int tint, float a) {
        if (a <= 0.01f || size <= 0f) return;
        long key = ((long) res << 32) | (tint & 0xffffffffL);
        Drawable dr = icons.get(key);
        if (dr == null) {
            Drawable base = ContextCompat.getDrawable(getContext(), res);
            if (base == null) return;
            dr = base.mutate();
            if (tint != 0) dr.setTint(tint);
            icons.put(key, dr);
        }
        int iw = dr.getIntrinsicWidth(), ih = dr.getIntrinsicHeight();
        if (iw <= 0 || ih <= 0) { iw = 24; ih = 24; }
        float sc = size / Math.max(iw, ih);
        dr.setBounds(0, 0, iw, ih);
        dr.setAlpha(Math.round(255f * cl(a)));
        c.save();
        c.translate(cx - iw * sc / 2f, cy - ih * sc / 2f);
        c.scale(sc, sc);
        dr.draw(c);
        c.restore();
    }

    private void finger(Canvas c, float x, float y, float a, float press) {
        if (a <= 0.01f) return;
        float r = 15f * (1f - 0.12f * press);
        fillCircle(c, x, y, r, al(ink, 0.20f * a));
        fillCircle(c, x, y, 5f, al(ink, 0.55f * a));
    }

    // ---------------- the home-screen eagle (same parts and colours as EagleView) ----------------
    private static final float EG_W = 726f, EG_H = 604f, EG_CX = 503f, EG_CY = 520f;

    /** the eagle of the storage card, centred at (cx, cy), h units tall. a = opacity, fade = the far left edge fades softly (like on the card),
     *  gaze -1..1 = where the pupil looks, open 0..1 = eye lid (blink) */
    private void eagle(Canvas c, float cx, float cy, float h, float a, boolean fade, float gaze, float open) {
        if (a <= 0.01f || h <= 0f) return;
        float sc = h / EG_H, w = EG_W * sc;
        rect.set(cx - w / 2f - 2f, cy - h / 2f - 2f, cx + w / 2f + 2f, cy + h / 2f + 2f);
        float l = rect.left, tp0 = rect.top, r = rect.right, b = rect.bottom;
        int layer = c.saveLayerAlpha(l, tp0, r, b, Math.round(255f * cl(a)));
        c.save();
        c.translate(cx - EG_CX * sc, cy - EG_CY * sc);
        c.scale(sc, sc);
        p.setStyle(Paint.Style.FILL);
        int[] col = {cS, cP, cS, cS, cP, cT, cS};
        for (int i = 0; i < eagle.length; i++) { p.setColor(col[i]); c.drawPath(eagle[i], p); }
        c.save();
        c.translate(624f, 365f);
        c.rotate(20f);
        c.scale(1f, open, 0f, 0f);
        c.clipPath(eyeHalf);
        p.setColor(0xFFFFC83D);
        c.drawRect(-60f, -4f, 60f, 52f, p);
        p.setColor(0x33FF8F00);
        c.drawRect(-60f, 30f, 60f, 52f, p);
        float px = gaze * 17f, py = 22f + Math.abs(gaze) * 2f;
        p.setColor(0xFF1B1B22);
        c.drawCircle(px, py, 13f, p);
        p.setColor(0xCCFFFFFF);
        c.drawCircle(px - 4f, py - 4.6f, 3.4f, p);
        c.restore();
        c.restore();
        if (fade) {   // the far left edge of the eagle fades out softly
            float x0 = cx - w / 2f, fw = w * 0.32f;
            mm.reset();
            mm.setScale(fw, 1f);
            mm.postTranslate(x0, 0f);
            fadeShader.setLocalMatrix(mm);
            maskP.setShader(fadeShader);
            c.drawRect(l, tp0, r, b, maskP);
        }
        c.restoreToCount(layer);
    }

    // ---------------- the mock phone showing the real home screen ----------------
    private void phoneBody(Canvas c) { fill(c, 100f, 6f, 260f, 334f, 27f, bezel); }

    private void screenOn(Canvas c) {
        rect.set(SL, ST, SR, SB);
        path.reset();
        path.addRoundRect(rect, 22f, 22f, Path.Direction.CW);
        c.save();
        c.clipPath(path);
        fill(c, SL, ST, SR, SB, 0f, bg);
    }

    private void screenOff(Canvas c) {
        c.restore();
        statusBar(c);
        // the front camera: a real-looking pill with a lens
        fill(c, 167f, 14f, 193f, 24f, 5f, 0xFF000000);
        fillCircle(c, 180f, 19f, 2.6f, 0xFF161E2B);   // lens exactly in the middle of the pill
        fillCircle(c, 179.3f, 18.2f, 0.8f, 0x66FFFFFF);
    }

    /** the phone's status bar: no background of its own, it sits right on the page (or the open panel) */
    private void statusBar(Canvas c) {
        text(c, "9:41", SL + 14f, 21.4f, 6.4f, al(ink, 0.9f), true, Paint.Align.LEFT);
        for (int i = 0; i < 3; i++) fill(c, 219f + i * 3.2f, 21f - 1.6f * (i + 1), 221.4f + i * 3.2f, 21f, 0.8f, al(ink, 0.85f));
        fill(c, 232f, 16.6f, 244f, 21.6f, 1.6f, al(ink, 0.85f));
        fill(c, 244.6f, 18f, 245.8f, 20.2f, 0.6f, al(ink, 0.85f));
    }

    /** eagle + "Falco Files", search, profile */
    private void header(Canvas c) {
        icon(c, R.drawable.ic_storage_art, 126f, 32f, 21f, 0, 1f);
        text(c, "Falco Files", 138f, 35f, 9.5f, ink, true, Paint.Align.LEFT);
        icon(c, R.drawable.ic_search, 222f, 31f, 10.5f, al(ink, 0.9f), 1f);
        fillCircle(c, 238f, 31f, 6.5f, primCont);
        text(c, "R", 238f, 33.4f, 6.5f, onPrimCont, false, Paint.Align.CENTER);
    }

    private void storageCard(Canvas c) {
        float x0 = 113f, y0 = 48f, x1 = 247f, y1 = 113f;
        fill(c, x0, y0, x1, y1, 16f, storageC);
        eagle(c, 217f, 80f, 50f, night ? 0.70f : 0.82f, true, 0.25f, 1f);
        fillCircle(c, 126f, 60f, 7.5f, primCont);
        icon(c, R.drawable.ic_phone, 126f, 60f, 8.5f, onPrimCont, 1f);
        text(c, "Device storage", 137f, 62.4f, 7f, ink, true, Paint.Align.LEFT);
        text(c, "47 GB", 122f, 84f, 15.5f, ink, true, Paint.Align.LEFT);
        text(c, "free of 128 GB • 81 GB used", 122f, 92.5f, 5.2f, al(ink, 0.65f), false, Paint.Align.LEFT);
        fill(c, 122f, 100f, 238f, 104f, 2f, al(primary, 0.16f));
        fill(c, 122f, 100f, 122f + 116f * 0.63f, 104f, 2f, primary);
    }

    private static final int[] CAT_ICON = {R.drawable.ic_download, R.drawable.ic_image, R.drawable.ic_video, R.drawable.ic_audio, R.drawable.ic_document, R.drawable.ic_apps};
    private static final String[] CAT_NAME = {"Downloads", "Images", "Videos", "Audio", "Documents", "Apps"};
    private static final String[] CAT_SUB = {"6.5 GB", "903 MB", "979 MB", "232 MB", "9.2 GB", "93 apps"};

    private float slotX(float s) { return 113f + ((int) s % 2) * 70f; }
    private float slotY(float s) { return 137f + ((int) s / 2) * 31f; }

    private void card(Canvas c, float x, float y, int res, String title, String sub) {
        fill(c, x, y, x + 64f, y + 27f, 8f, surf);
        icon(c, res, x + 11f, y + 13.5f, 10f, primary, 1f);
        text(c, title, x + 21f, y + 12f, 6.3f, ink, true, Paint.Align.LEFT);
        text(c, sub, x + 21f, y + 20f, 5.3f, al(ink, 0.62f), false, Paint.Align.LEFT);
    }

    private void catCard(Canvas c, float x, float y, int i) { card(c, x, y, CAT_ICON[i], CAT_NAME[i], CAT_SUB[i]); }

    /** the whole home screen: header, storage card, Categories, Collections, capsule bar. skip = a category card that is drawn separately (the dragged one), -1 = none */
    private float capBounce;   // the app's own capsule line under the camera: bounces when the Quick folders swipe starts

    private void homeScreen(Canvas c, int skip, float[] ox, float[] oy, boolean quickLine) {
        c.save();
        c.translate(0f, 11f);
        header(c);
        c.restore();
        // the Quick folders capsule line of the app, right under the camera pill
        if (quickLine) fill(c, 163f, 28f + capBounce, 197f, 32.2f + capBounce, 2.1f, al(ink, 0.38f));   // only on the Quick folders page
        c.save();
        c.translate(0f, 6f);
        storageCard(c);
        text(c, "Categories", 115f, 128f, 9f, ink, false, Paint.Align.LEFT);
        for (int i = 0; i < 6; i++) {
            if (i == skip) continue;
            float x = ox != null ? ox[i] : slotX(i), y = oy != null ? oy[i] : slotY(i);
            catCard(c, x, y, i);
        }
        text(c, "Collections", 115f, 244f, 9f, ink, false, Paint.Align.LEFT);
        fill(c, 113f, 251f, 177f, 278f, 8f, surf);
        icon(c, R.drawable.ic_lock, 124f, 264.5f, 10f, primary, 1f);
        text(c, "Safe Folder", 134f, 267f, 6.3f, ink, true, Paint.Align.LEFT);
        fill(c, 183f, 251f, 247f, 278f, 8f, surf);
        icon(c, R.drawable.ic_whatsapp, 194f, 264.5f, 10f, primary, 1f);
        text(c, "WhatsApp", 204f, 267f, 6.3f, ink, true, Paint.Align.LEFT);
        c.restore();
        capsule(c);
    }

    /** the floating capsule bar: Files (selected) / Recent / Tags */
    private void capsule(Canvas c) {
        fill(c, 135f, SB - 36f, 225f, SB - 10f, 13f, MaterialColors.layer(bg, ink, night ? 0.12f : 0.07f));
        fill(c, 139f, SB - 33f, 173f, SB - 13f, 10f, primCont);
        icon(c, R.drawable.ic_folder, 150f, SB - 23f, 10f, onPrimCont, 1f);
        text(c, "Files", 158f, SB - 20.4f, 6.3f, onPrimCont, true, Paint.Align.LEFT);
        icon(c, R.drawable.ic_history, 196f, SB - 23f, 10f, al(ink, 0.7f), 1f);
        icon(c, R.drawable.ic_tag, 214f, SB - 23f, 10f, al(ink, 0.7f), 1f);
    }

    // ---------------- drawing ----------------
    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float s = Math.min(w / (W0 * d), h / (H0 * d));
        c.save();
        c.translate((w - W0 * d * s) / 2f, (h - H0 * d * s) / 2f);
        c.scale(d * s, d * s);
        switch (kind) {
            case WELCOME: drawWelcome(c); break;
            case QUICK: drawQuick(c); break;
            case HOME: drawHome(c); break;
            case BUBBLE: drawBubble(c); break;
            case DROP: drawDrop(c); break;
            case SAFE: drawSafe(c); break;
            default: drawWifi(c); break;
        }
        c.restore();
    }

    // 0 ---- welcome: the home-screen eagle pops in (it blinks, feather bits drift off its back), file tiles float around it. No rings.
    private static final int[] FLOAT = {R.drawable.ic_ft_pdf, R.drawable.ic_ft_image, R.drawable.ic_ft_zip, R.drawable.ic_ft_video, R.drawable.ic_ft_audio};
    private static final int[] SHAPE_OF = {0, 1, 2, 3, 1};   // cookie, triangle, sunny, drop, triangle
    private static final float[][] FANCH = {{58f, 76f, -7f}, {304f, 62f, 6f}, {40f, 218f, 5f}, {318f, 214f, -6f}, {182f, 300f, 4f}};
    // where feather bits start (eagle art units) and where they drift {x, y, dx, dy}
    private static final float[][] BITS = {{236f, 305f, -1f, -0.9f}, {330f, 248f, -0.6f, -1f}, {140f, 463f, -1f, -0.1f}, {194f, 582f, -0.9f, 0.7f},
            {212f, 508f, -1f, 0.2f}, {211f, 670f, -0.8f, 0.9f}, {440f, 222f, -0.3f, -1f}};

    private void drawWelcome(Canvas c) {
        float cx = 180f, cy = 158f;
        float pop = eob(seg(age, 0.05f, 0.85f));
        float bob = (float) Math.sin(2.0 * Math.PI * t * 2f) * 3f;
        // a soft ground shadow under the bird
        float sh = 1f - 0.08f * (bob / 3f);
        fill(c, cx - 62f * sh * pop, 250f, cx + 62f * sh * pop, 258f, 4f, al(ink, 0.07f));
        // floating file tiles (they just drift, nothing circles around the eagle)
        for (int i = 0; i < FLOAT.length; i++) {
            float in = eob(seg(age, 0.45f + i * 0.10f, 0.95f + i * 0.10f));
            if (in <= 0f) continue;
            float fy = (float) Math.sin(2.0 * Math.PI * (t * 2f + i * 0.21f)) * 5f;
            float fx = (float) Math.cos(2.0 * Math.PI * (t * 2f + i * 0.37f)) * 2.5f;
            float x = FANCH[i][0] + fx, y = FANCH[i][1] + fy;
            c.save();
            c.scale(in, in, x, y);
            c.rotate(FANCH[i][2] + 3f * (float) Math.sin(2.0 * Math.PI * (t * 2f + i * 0.2f)), x, y);
            MShape.Fn shpA = MShape.ALL[SHAPE_OF[i]];
            float turn = 5f * (float) Math.sin(2.0 * Math.PI * (t * 2f + i * 0.2f)) * (i % 2 == 0 ? 1f : -1f);   // only a light sway: nothing spins behind the file icons
            MShape.build(path, x, y + 2f, 27f, turn, shpA);   // (soft shadow)
            p.setStyle(Paint.Style.FILL); p.setColor(al(0xFF000000, 0.06f));
            c.drawPath(path, p);
            MShape.build(path, x, y, 27f, turn, shpA);
            p.setColor(surf);
            c.drawPath(path, p);
            icon(c, FLOAT[i], x, y, 26f, 0, 1f);
            c.restore();
        }
        // the eagle, as big and as colourful as on the storage card
        float blink = seg(t, 0.46f, 0.49f) * (1f - seg(t, 0.49f, 0.53f));
        float gaze = (float) Math.sin(2.0 * Math.PI * t * 1f) * 0.9f;
        float h = 190f * pop;
        eagle(c, cx, cy + bob, h, cl(pop), false, gaze, 1f - 0.92f * blink);
        // little feather bits lift off the back of the head and drift away
        float sc = 190f / EG_H;
        for (int i = 0; i < BITS.length; i++) {
            float ph = (t * 2f + i / (float) BITS.length) % 1f;
            float a = (float) Math.sin(Math.PI * ph) * 0.8f * cl(pop);
            if (a <= 0.02f) continue;
            float x = cx + (BITS[i][0] - EG_CX) * sc + BITS[i][2] * ph * 30f;
            float y = cy + bob + (BITS[i][1] - EG_CY) * sc + BITS[i][3] * ph * 26f;
            c.save();
            c.rotate(ph * 160f + i * 40f, x, y);
            fill(c, x - 3.2f, y - 2f, x + 3.2f, y + 2f, 2f, al(i % 2 == 0 ? cP : cS, a));
            c.restore();
        }
    }

    // 1 ---- quick folders: swipe down from the top, the real panel (2 columns of pill tiles) opens
    private static final String[] Q_NAME = {"Download", "DCIM", "Pictures", "Documents"};
    private static final float PANEL_H = 114f;

    private void pill(Canvas c, float x, float y, float w, String label, boolean add, float sc) {
        if (sc <= 0f) return;
        float h = 22f, cy = y + h / 2f;
        c.save();
        c.scale(sc, sc, x + w / 2f, cy);
        fill(c, x, y, x + w, y + h, h / 2f, pillOff);
        float bs = h - 6f, bx = x + 3f;
        fillCircle(c, bx + bs / 2f, cy, bs / 2f, add ? ColorUtils.blendARGB(badgeOff, primary, 0.22f) : badgeOff);
        icon(c, add ? R.drawable.ic_add : R.drawable.ic_folder, bx + bs / 2f, cy, 10.5f, add ? primary : ink, 1f);
        text(c, label, bx + bs + 5f, cy + 2.3f, 6.5f, add ? primary : ink, false, Paint.Align.LEFT);
        c.restore();
    }

    private void drawQuick(Canvas c) {
        phoneBody(c);
        screenOn(c);
        float open = eo(seg(t, 0.10f, 0.42f));
        float close = eio(seg(t, 0.80f, 0.96f));
        float prog = open * (1f - close);
        float bounce = (float) Math.sin(Math.PI * seg(t, 0f, 0.10f)) * 3f;
        capBounce = bounce;
        homeScreen(c, -1, null, null, true);
        capBounce = 0f;
        if (prog > 0f) {
            fill(c, SL, ST, SR, SB, 0f, al(0xFF000000, 0.38f * prog));
            c.save();
            c.translate(0f, -(1f - prog) * PANEL_H);
            float rr = 13f;
            // the panel has the page colour (no seam under the status bar), rounded at the bottom only
            fill(c, SL - 1f, ST - 40f, SR + 1f, ST + PANEL_H + 2f, rr, al(0xFF000000, 0.06f));
            fill(c, SL - 1f, ST - 40f, SR + 1f, ST + PANEL_H, rr, bg);
            text(c, "Quick folders", SL + 8f, ST + 17f, 8f, ink, true, Paint.Align.LEFT);
            float cw = (SR - SL - 14f - 5f) / 2f;
            for (int i = 0; i < 5; i++) {
                float tx = SL + 7f + (i % 2) * (cw + 5f), ty = ST + 24f + (i / 2) * 27f;
                float sc = eob(seg(t, 0.30f + i * 0.035f, 0.46f + i * 0.035f));
                if (i == 0) sc *= 1f - 0.06f * (float) Math.sin(Math.PI * seg(t, 0.60f, 0.70f));
                pill(c, tx, ty, cw, i < 4 ? Q_NAME[i] : "Add folder", i == 4, sc);
            }
            float hl = (float) Math.sin(Math.PI * seg(t, 0.60f, 0.72f));
            if (hl > 0f) fill(c, SL + 7f, ST + 24f, SL + 7f + cw, ST + 46f, 11f, al(primary, 0.18f * hl));
            fill(c, 180f - 8.5f, ST + PANEL_H - 7f, 180f + 8.5f, ST + PANEL_H - 4.6f, 1.2f, ColorUtils.blendARGB(bg, ink, 0.28f));
            c.restore();
        }
        screenOff(c);
        float fa = seg(t, 0.02f, 0.09f) * (1f - seg(t, 0.42f, 0.50f));
        float fy = ST + 9f + 112f * open;
        if (fa > 0f) {
            fill(c, 179f, ST + 9f, 181f, fy, 1f, al(accent, 0.55f * fa));
            finger(c, 180f, fy, fa, 1f);
        }
        float na = 1f - seg(t, 0.42f, 0.52f) + seg(t, 0.95f, 1f);
        float ay = 82f + (float) Math.sin(2.0 * Math.PI * t * 5f) * 7f;
        text(c, "Swipe down", 312f, 62f, 9.5f, al(accent, na), true, Paint.Align.CENTER);
        icon(c, R.drawable.ic_arrow_down, 312f, ay, 20f, accent, na);
    }

    // 2 ---- home, your way: long press a card and drag it to a new place; the others glide aside
    private void drawHome(Canvas c) {
        phoneBody(c);
        screenOn(c);
        float lift = eo(seg(t, 0.08f, 0.18f)) * (1f - eo(seg(t, 0.56f, 0.68f)));
        float m = eio(seg(t, 0.22f, 0.50f)) * (1f - eio(seg(t, 0.80f, 0.94f)));
        // cards 0..5: 1 (Images) goes from slot 1 to slot 3, 2 -> slot 1, 3 -> slot 2; the rest stay
        float[] fromS = {0f, 1f, 2f, 3f, 4f, 5f}, toS = {0f, 3f, 1f, 2f, 4f, 5f};
        float[] ox = new float[6], oy = new float[6];
        for (int i = 0; i < 6; i++) { ox[i] = lerp(slotX(fromS[i]), slotX(toS[i]), m); oy[i] = lerp(slotY(fromS[i]), slotY(toS[i]), m); }
        homeScreen(c, 1, ox, oy, false);   // drag & drop page: no Quick folders capsule on the phone
        float x = ox[1], y = oy[1] + 6f;   // (the cards sit 6 units lower than their slot numbers: see homeScreen)
        float sc = 1f + 0.08f * lift;
        fill(c, x + 1f, y + 4f * lift + 2f, x + 63f, y + 29f + 4f * lift, 8f, al(0xFF000000, 0.16f * lift));
        c.save();
        c.scale(sc, sc, x + 32f, y + 13.5f);
        catCard(c, x, y, 1);
        strokeRR(c, x, y, x + 64f, y + 27f, 8f, al(accent, lift), 1.6f);
        c.restore();
        screenOff(c);
        float fa = seg(t, 0.04f, 0.08f) * (1f - seg(t, 0.62f, 0.68f));
        float rp = seg(t, 0.08f, 0.22f);
        if (rp > 0f && rp < 1f) fillCircle(c, x + 32f, y + 13.5f, 10f + 24f * rp, al(accent, (1f - rp) * 0.18f));
        finger(c, x + 40f, y + 20f, fa, lift);
        text(c, "Long press", 312f, 150f, 9.5f, accent, true, Paint.Align.CENTER);
        text(c, "& drag", 312f, 164f, 9.5f, accent, true, Paint.Align.CENTER);
        icon(c, R.drawable.ic_drag_handle, 312f, 188f, 22f, accent, 1f);
    }


    // 3 ---- app as a bubble: long press the eagle, the app shrinks into a floating window above another app, then folds into a round icon
    /** a neutral "some other app" screen: only grey skeleton bars, no logo, no name */
    private void otherApp(Canvas c, float dim) {
        fill(c, SL, ST, SR, SB, 0f, MaterialColors.layer(bg, ink, night ? 0.05f : 0.03f));
        fill(c, SL, ST, SR, ST + 40f, 0f, al(ink, 0.09f));   // the grey heading runs up behind the status bar
        fill(c, SL + 12f, ST + 24f, SL + 62f, ST + 30f, 3f, al(ink, 0.18f));
        for (int i = 0; i < 4; i++) {
            float y = ST + 52f + i * 38f;
            boolean right = i % 2 == 1;
            float x0 = right ? SR - 12f - 84f : SL + 12f, x1 = right ? SR - 12f : SL + 12f + 84f;
            fill(c, x0, y, x1, y + 28f, 9f, al(ink, right ? 0.12f : 0.08f));
            fill(c, x0 + 9f, y + 8f, x1 - 20f, y + 12f, 2f, al(ink, 0.18f));
            fill(c, x0 + 9f, y + 16f, x1 - 34f, y + 20f, 2f, al(ink, 0.12f));
        }
        fill(c, SL + 10f, SB - 30f, SR - 10f, SB - 10f, 10f, al(ink, 0.09f));
        if (dim > 0f) fill(c, SL, ST, SR, SB, 0f, al(0xFF000000, 0.10f * dim));
    }

    private void drawBubble(Canvas c) {
        phoneBody(c);
        screenOn(c);
        float press = seg(t, 0.10f, 0.32f);                       // finger holds on the eagle, the ring fills
        float k = eio(seg(t, 0.34f, 0.50f));                      // full screen -> floating window
        float fold = eio(seg(t, 0.70f, 0.82f));                   // window -> round icon at the edge
        float out = eio(seg(t, 0.93f, 1f));                       // everything leaves, loop restarts
        // the other app only shows once the window starts to shrink: at full screen it must not peek out (grey strip above the camera)
        float oa = Math.min(1f, k * 6f) * (1f - out);
        if (oa > 0.01f) {
            rect.set(SL, ST, SR, SB);
            int lyr = c.saveLayerAlpha(rect, Math.round(255f * oa));
            otherApp(c, k);
            c.restoreToCount(lyr);
        }
        float ws = lerp(1f, 0.70f, k);
        float wcx = 180f, wcy = lerp(170f, 176f, k);   // the window sits in the middle of the screen
        float bx = SR - 17.5f, by = 118f;   // far enough from the screen edge that the ring (and its pop overshoot) is never clipped                           // where the round icon rests
        float sc = ws * (1f - fold);
        if (sc > 0.02f && out < 1f) {
            c.save();
            // the window: the real home screen, scaled around its centre, moved low on the screen, shrinking into the icon
            float cx = lerp(wcx, bx, fold), cy = lerp(wcy, by, fold);
            c.translate(cx, cy);
            c.scale(sc, sc);
            c.translate(-180f, -170f);
            fill(c, SL - 1f, ST + 3f, SR + 1f, SB + 5f, 22f, al(0xFF000000, 0.14f * k));   // soft shadow
            rect.set(SL, ST, SR, SB);   // (fill() reuses rect: set it again, or the clip becomes the shadow's rectangle and pokes out of the outline)
            path.reset();
            path.addRoundRect(rect, 22f, 22f, Path.Direction.CW);
            c.save();
            c.clipPath(path);
            c.saveLayerAlpha(rect, Math.round(255f * (1f - out)));
            fill(c, SL, ST, SR, SB, 0f, bg);
            homeScreen(c, -1, null, null, false);
            if (press > 0f && press < 1f) {                        // the ring on the eagle while pressing
                float ex = 126f, ey = 43f;                         // the eagle in the heading, top left
                strokeCircle(c, ex, ey, 8f + 14f * press, al(accent, 0.7f * (1f - press)), 1.6f);
                fillCircle(c, ex, ey, 16f * press, al(accent, 0.16f));
            }
            c.restore();
            c.restore();
            c.restore();
            // outline drawn in screen coordinates: constant width, inset by half a stroke, so the whole line sits on the window edge and is never cut by the screen clip
            strokeRR(c, cx + (SL - 180f) * sc, cy + (ST - 170f) * sc, cx + (SR - 180f) * sc, cy + (SB - 170f) * sc,
                    22f * sc, al(accent, 0.9f * k * (1f - fold)), 1.6f);   // centred exactly on the window edge
        }
        // the app icon on top of the window: the plain eagle in a circle
        float ti = k * (1f - fold) * (1f - out);
        if (ti > 0.02f) {
            float ty = wcy - 159f * ws - 14f;
            fillCircle(c, 180f, ty + 1.5f, 12.5f * ti, al(0xFF000000, 0.14f));
            fillCircle(c, 180f, ty, 12.5f * ti, surf);
            strokeCircle(c, 180f, ty, 12.5f * ti, al(accent, 0.9f * ti), 1.5f);
            icon(c, R.drawable.ic_storage_art, 180f, ty, 17f * ti, 0, ti);
        }
        // the round icon (the eagle) the window folds into
        float ib = Math.min(eob(seg(t, 0.74f, 0.88f)), 1.05f) * (1f - out);   // small pop, never wider than the free space at the edge
        if (ib > 0f) {
            fillCircle(c, bx, by + 1.5f, 15f * ib, al(0xFF000000, 0.14f));
            fillCircle(c, bx, by, 15f * ib, surf);
            strokeCircle(c, bx, by, 15f * ib, al(accent, 0.9f), 1.8f);
            icon(c, R.drawable.ic_storage_art, bx, by, 20f * ib, 0, 1f);
        }
        screenOff(c);
        // the finger holds the eagle, then lifts
        float fa = seg(t, 0.05f, 0.10f) * (1f - seg(t, 0.36f, 0.42f));
        finger(c, 129f, 47f, fa, 1f);
        float na = 1f - seg(t, 0.40f, 0.50f) + seg(t, 0.95f, 1f);
        text(c, "Long press", 312f, 150f, 9.5f, al(accent, na), true, Paint.Align.CENTER);
        text(c, "the eagle", 312f, 164f, 9.5f, al(accent, na), true, Paint.Align.CENTER);
        icon(c, R.drawable.ic_bubble, 312f, 188f, 22f, accent, na);
        float nb = seg(t, 0.52f, 0.60f) * (1f - seg(t, 0.68f, 0.72f));
        text(c, "App floats", 312f, 150f, 9.5f, al(accent, nb), true, Paint.Align.CENTER);
        text(c, "above any app", 312f, 164f, 9.5f, al(accent, nb), true, Paint.Align.CENTER);
        float nc = seg(t, 0.84f, 0.90f) * (1f - out);
        text(c, "Tap the icon", 312f, 150f, 9.5f, al(accent, nc), true, Paint.Align.CENTER);
        text(c, "to open again", 312f, 164f, 9.5f, al(accent, nc), true, Paint.Align.CENTER);
    }

    // 4 ---- floating files: the bubble holds files, a card is dragged onto another app (no app logo, only a neutral screen)
    private void fileCard(Canvas c, float cx, float cy, float s, float a) {
        if (a <= 0.01f || s <= 0f) return;
        c.save();
        c.scale(s, s, cx, cy);
        fill(c, cx - 22f + 5f, cy - 15f - 5f, cx + 22f + 5f, cy + 15f - 5f, 8f, al(surf, 0.85f * a));
        fill(c, cx - 22f, cy - 15f + 2f, cx + 22f, cy + 15f + 2f, 8f, al(0xFF000000, 0.12f * a));
        fill(c, cx - 22f, cy - 15f, cx + 22f, cy + 15f, 8f, al(surf, a));
        strokeRR(c, cx - 22f, cy - 15f, cx + 22f, cy + 15f, 8f, al(accent, 0.8f * a), 1.2f);
        icon(c, R.drawable.ic_ft_pdf, cx - 8f, cy, 17f, 0, a);
        icon(c, R.drawable.ic_ft_image, cx + 10f, cy, 15f, 0, a);
        fillCircle(c, cx + 19f, cy - 13f, 6.5f * a, accent);
        text(c, "3", cx + 19f, cy - 10.6f, 7.4f, al(onAccent, a), true, Paint.Align.CENTER);
        c.restore();
    }

    private void drawDrop(Canvas c) {
        phoneBody(c);
        screenOn(c);
        float out = eio(seg(t, 0.93f, 1f));
        otherApp(c, 0f);
        float bx = SR - 16f, by = 112f;
        float pop = eob(seg(t, 0.04f, 0.16f));
        float tap = (float) Math.sin(Math.PI * seg(t, 0.18f, 0.26f));
        float drag = eio(seg(t, 0.34f, 0.64f));
        float drop = seg(t, 0.64f, 0.72f);
        // the drop zone lights up while the card is above the app
        float over = seg(t, 0.52f, 0.58f) * (1f - seg(t, 0.64f, 0.68f));
        if (over > 0f) {
            fill(c, SL + 6f, ST + 44f, SR - 6f, SB - 38f, 12f, al(accent, 0.10f * over));
            strokeRR(c, SL + 6f, ST + 44f, SR - 6f, SB - 38f, 12f, al(accent, 0.8f * over), 1.6f);
        }
        // the dropped files land in the app as a tile
        float land = eob(seg(t, 0.68f, 0.80f)) * (1f - out);
        if (land > 0f) {
            float cx = 205f, cy = 237f;   // lands on the right, like a message the person sent
            c.save();
            c.scale(land, land, cx, cy);
            fill(c, cx - 38f, cy - 24f, cx + 38f, cy + 24f, 11f, al(accent, 0.14f));
            icon(c, R.drawable.ic_ft_pdf, cx - 14f, cy - 3f, 22f, 0, 1f);
            icon(c, R.drawable.ic_ft_image, cx + 14f, cy - 3f, 20f, 0, 1f);
            fill(c, cx - 26f, cy + 13f, cx + 26f, cy + 17f, 2f, al(ink, 0.25f));
            c.restore();
        }
        // the bubble on the right edge
        float bs = (1f - 0.35f * eo(seg(t, 0.30f, 0.36f)) * (1f - seg(t, 0.74f, 0.82f))) * pop * (1f - out) * (1f + 0.08f * tap);
        float gone = 1f - seg(t, 0.74f, 0.82f);
        fillCircle(c, bx, by + 1.5f, 15f * bs, al(0xFF000000, 0.14f));
        fillCircle(c, bx, by, 15f * bs, ColorUtils.blendARGB(surf, accent, 0.18f));
        strokeCircle(c, bx, by, 15f * bs, al(accent, 0.9f), 1.8f);
        icon(c, R.drawable.ic_ft_pdf, bx, by, 15f * bs, 0, 1f);
        fillCircle(c, bx + 10f * bs, by - 10f * bs, 6f * bs, accent);
        text(c, "3", bx + 10f * bs, by - 7.6f * bs, 7f * bs, onAccent, true, Paint.Align.CENTER);
        // the card that is dragged away (rest position next to the bubble), the finger carries it
        float cx = lerp(bx - 34f, 205f, drag), cy = lerp(by + 18f, 237f, drag);
        float ca = seg(t, 0.28f, 0.36f) * (1f - drop);
        float cs = lerp(1f, 0.92f, drag);
        fileCard(c, cx, cy, cs, ca * (1f - out));
        screenOff(c);
        // finger: taps the bubble, then holds the card and drags it
        float f1 = seg(t, 0.14f, 0.18f) * (1f - seg(t, 0.26f, 0.30f));
        finger(c, bx + 3f, by + 6f, f1 * (1f - out), 1f - 0.5f * tap);
        float f2 = seg(t, 0.32f, 0.36f) * (1f - seg(t, 0.66f, 0.72f));
        finger(c, cx + 8f, cy + 8f, f2 * (1f - out), 1f);
        float na = (1f - seg(t, 0.30f, 0.36f) + seg(t, 0.95f, 1f));
        text(c, "Tap the", 312f, 150f, 9.5f, al(accent, na), true, Paint.Align.CENTER);
        text(c, "bubble", 312f, 164f, 9.5f, al(accent, na), true, Paint.Align.CENTER);
        icon(c, R.drawable.ic_bubble, 312f, 188f, 22f, accent, na);
        float nb = seg(t, 0.36f, 0.44f) * (1f - seg(t, 0.84f, 0.92f));
        text(c, "Drag & drop", 312f, 150f, 9.5f, al(accent, nb), true, Paint.Align.CENTER);
        text(c, "into any app", 312f, 164f, 9.5f, al(accent, nb), true, Paint.Align.CENTER);
        icon(c, R.drawable.ic_drag_handle, 312f, 188f, 22f, accent, nb);
    }

    // 3 ---- safe folder: PIN keys light up, the dots fill, the padlock opens and the hidden files appear
    private static final int[] PIN = {4, 2, 7, 9};

    /** a proper padlock: rounded body with a keyhole and a U shackle that sits in the body; u = 0 locked, u = 1 open (shackle lifted, one leg free).
     *  (cx, cy) = the top of the body's middle area, the shackle rises above it. */
    private void lock(Canvas c, float cx, float cy, float u, int col) {
        float bt = cy - 4f, bb = cy + 26f;                 // body: 40 wide, 30 tall
        float lift = 6f * u;
        float yc = bt - 4f - lift;                        // centre of the shackle's arc
        path.reset();
        path.moveTo(cx - 11f, bt + 4f);
        path.lineTo(cx - 11f, yc);
        rect.set(cx - 11f, yc - 9f, cx + 11f, yc + 9f);
        path.arcTo(rect, 180f, 180f, false);
        path.lineTo(cx + 11f, bt + 4f - 11f * u);          // the right leg comes out of the body when open
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(5.5f); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND); p.setColor(col);
        c.drawPath(path, p);
        p.setStrokeCap(Paint.Cap.BUTT); p.setStyle(Paint.Style.FILL);
        fill(c, cx - 20f, bt, cx + 20f, bb, 8f, col);
        fill(c, cx - 16f, bt + 4f, cx - 13.6f, bb - 5f, 1.2f, al(Color.WHITE, 0.28f));   // soft light along the left edge
        float ky = bt + 13f;                               // keyhole: round top + slim stem
        fillCircle(c, cx, ky, 4.2f, onAccent);
        path.reset();
        path.moveTo(cx - 1.9f, ky + 2f);
        path.lineTo(cx + 1.9f, ky + 2f);
        path.lineTo(cx + 3.1f, ky + 11f);
        path.lineTo(cx - 3.1f, ky + 11f);
        path.close();
        p.setColor(onAccent);
        c.drawPath(path, p);
    }

    private void drawSafe(Canvas c) {
        phoneBody(c);
        screenOn(c);
        float g = Math.min(seg(t, 0f, 0.05f), 1f - eo(seg(t, 0.92f, 0.99f)));
        rect.set(SL, ST, SR, SB);
        int layer = c.saveLayerAlpha(rect, Math.round(255f * g));
        float u = eo(seg(t, 0.52f, 0.62f));
        float rp = seg(t, 0.52f, 0.72f);
        if (rp > 0f && rp < 1f) fillCircle(c, 180f, 92f, 20f + 36f * rp, al(accent, (1f - rp) * 0.20f));
        lock(c, 180f, 78f, u, accent);
        text(c, "Safe Folder", 180f, 128f, 12f, ink, true, Paint.Align.CENTER);
        text(c, "Enter your PIN", 180f, 142f, 8f, al(ink, 0.6f * (1f - seg(t, 0.52f, 0.58f))), false, Paint.Align.CENTER);
        text(c, "Unlocked", 180f, 142f, 8f, al(accent, seg(t, 0.56f, 0.62f)), true, Paint.Align.CENTER);
        float pinA = 1f - seg(t, 0.60f, 0.66f);
        for (int i = 0; i < 4; i++) {
            float x = 180f + (i - 1.5f) * 18f;
            strokeCircle(c, x, 160f, 5f, al(ink, 0.4f * pinA), 1.5f);
            float f = eob(seg(t, 0.12f + i * 0.09f, 0.17f + i * 0.09f));
            fillCircle(c, x, 160f, 5.5f * f, al(accent, pinA));
        }
        float keyA = 1f - seg(t, 0.60f, 0.68f);
        if (keyA > 0f) {
            for (int dgt = 0; dgt <= 9; dgt++) {
                int col = dgt == 0 ? 1 : (dgt - 1) % 3, row = dgt == 0 ? 3 : (dgt - 1) / 3;
                float x = 152f + col * 28f, y = 188f + row * 27f;
                float hl = 0f;
                for (int k = 0; k < 4; k++) if (PIN[k] == dgt) hl = Math.max(hl, (float) Math.sin(Math.PI * seg(t, 0.10f + k * 0.09f, 0.18f + k * 0.09f)));
                fillCircle(c, x, y, 11f, al(ink, 0.07f * keyA));
                if (hl > 0f) fillCircle(c, x, y, 11f * (1f + 0.08f * hl), al(accent, 0.45f * hl * keyA));
                text(c, String.valueOf(dgt), x, y + 3.6f, 10f, al(ink, keyA), true, Paint.Align.CENTER);
            }
        }
        int[] fres = {R.drawable.ic_ft_image, R.drawable.ic_ft_pdf, R.drawable.ic_ft_video};
        for (int i = 0; i < 3; i++) {
            float sc = eob(seg(t, 0.68f + i * 0.05f, 0.80f + i * 0.05f));
            if (sc <= 0f) continue;
            float cx = 133f + i * 47f, cy = 205f;
            c.save();
            c.scale(sc, sc, cx, cy);
            fill(c, cx - 20f, cy - 24f, cx + 20f, cy + 24f, 12f, al(accent, 0.14f));
            icon(c, fres[i], cx, cy - 2f, 24f, 0, 1f);
            fillCircle(c, cx + 14f, cy + 17f, 7f, accent);
            icon(c, R.drawable.ic_lock, cx + 14f, cy + 17f, 9f, onAccent, 1f);
            c.restore();
        }
        text(c, "Encrypted and hidden", 180f, 252f, 8f, al(ink, 0.65f * seg(t, 0.80f, 0.88f)), false, Paint.Align.CENTER);
        c.restoreToCount(layer);
        screenOff(c);
    }

    // 4 ---- Wi-Fi: files fly from the phone to the desktop computer over the FTP link
    private static final int[] WF = {R.drawable.ic_ft_pdf, R.drawable.ic_ft_image, R.drawable.ic_ft_zip, R.drawable.ic_ft_video};

    private void drawWifi(Canvas c) {
        // phone
        fill(c, 24f, 104f, 98f, 256f, 13f, bezel);
        fill(c, 28f, 109f, 94f, 251f, 10f, bg);
        for (int i = 0; i < 4; i++) {
            float y = 120f + i * 31f;
            icon(c, WF[i], 42f, y + 11f, 17f, 0, 1f);
            fill(c, 54f, y + 5f, 54f + 28f - (i % 2) * 6f, y + 10f, 2.5f, al(ink, 0.5f));
            fill(c, 54f, y + 14f, 54f + 16f, y + 17.5f, 1.7f, al(ink, 0.2f));
        }
        // desktop computer (just the monitor on its stand): wide and low, thin dark frame, short neck, flat base
        fill(c, 238f, 99f, 352f, 176f, 6f, bezel);
        fill(c, 241.5f, 102.5f, 348.5f, 172.5f, 3f, bg);
        fill(c, 241.5f, 102.5f, 348.5f, 115f, 3f, accent);
        text(c, "FTP", 248f, 112f, 6.8f, onAccent, true, Paint.Align.LEFT);
        for (int i = 0; i < 4; i++) {
            float y = 118f + i * 13f;
            float u = ((t * 2f) + i * 0.25f) % 1f;
            float lit = u > 0.86f ? (u - 0.86f) / 0.14f : (u < 0.12f ? 1f - u / 0.12f : 0f);
            fill(c, 245f, y - 1f, 345f, y + 10f, 3f, al(accent, 0.22f * lit));
            icon(c, WF[i], 254f, y + 4.5f, 9f, 0, 1f);
            fill(c, 262f, y + 2.5f, 262f + 44f - i * 5f, y + 6f, 1.7f, al(ink, 0.28f));
        }
        fill(c, 288f, 176f, 302f, 183f, 0f, bezel);                // short neck
        path.reset();                                              // base: a flat trapezoid
        path.moveTo(279f, 183f); path.lineTo(311f, 183f); path.lineTo(319f, 190f); path.lineTo(271f, 190f); path.close();
        p.setStyle(Paint.Style.FILL); p.setColor(bezel);
        c.drawPath(path, p);
        // wi-fi waves above the link
        float kk = ((t * 2.5f) % 1f) * 4f;
        fillCircle(c, 180f, 126f, 4f, accent);
        for (int i = 0; i < 3; i++) {
            float a = (kk > i + 0.5f && kk < i + 2.5f) ? 1f : 0.18f;
            float rr = 14f + i * 13f;
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3.5f); p.setStrokeCap(Paint.Cap.ROUND); p.setColor(al(accent, a));
            rect.set(180f - rr, 126f - rr, 180f + rr, 126f + rr);
            c.drawArc(rect, 225f, 90f, false, p);
        }
        p.setStrokeCap(Paint.Cap.BUTT); p.setStyle(Paint.Style.FILL);
        // the link: little dots with a pulse running along them
        for (int i = 0; i < 13; i++) {
            float x = 108f + i * 10.5f;
            float a = 0.15f + 0.55f * Math.max(0f, (float) Math.sin(2.0 * Math.PI * (t * 3f - i / 13f)));
            fillCircle(c, x, 180f, 1.8f, al(accent, a));
        }
        // the files on their way
        for (int i = 0; i < 4; i++) {
            float u = ((t * 2f) + i * 0.25f) % 1f;
            float x = lerp(110f, 238f, eio(u)), y = 180f - 34f * (float) Math.sin(Math.PI * u);
            float a = (float) Math.sin(Math.PI * u);
            float sz = 12f + 12f * a;
            fillCircle(c, x, y, sz * 0.78f, al(surf, a));
            icon(c, WF[i], x, y, sz, 0, a);
        }
        // address
        fill(c, 80f, 268f, 280f, 294f, 13f, ColorUtils.blendARGB(surf, accent, 0.18f));   // solid: nothing shows through it
        text(c, "ftp://192.168.1.5", 180f, 285f, 10f, accent, true, Paint.Align.CENTER);
    }
}
