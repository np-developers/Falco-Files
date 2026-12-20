package com.fm.files;

import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.AttributeSet;
import android.view.View;
import androidx.core.graphics.PathParser;
import com.google.android.material.color.MaterialColors;

import java.util.Random;

/**
 * The eagle on the internal-storage card (same artwork as the app icon), drawn part by part so it can live:
 *  - richer colours (the theme colours, a little more saturated and stronger than before)
 *  - the pointed feather tips at the back of the head ("hair") sway very lightly, like in a breeze; the neck stays still
 *  - small bits of odd, unknown shapes lift off from several spots along the back edge of the head and drift away, each spot in its own direction
 *  - the eye is a golden half circle fitted to the dark socket (flat edge parallel to the socket's upper line); its pupil looks left / right now and then, and it blinks
 * Only the far left edge of the eagle fades softly. When the phone's animations are off, the eagle simply stands still.
 */
public class EagleView extends View {
    // the eagle inside the 1000 x 1000 art: x 140..866, y 218..822
    private static final float VX0 = 140f, VX1 = 866f, VY0 = 218f, VY1 = 822f;

    static final String P_SPIKE = "M322,394 C252,442 212,508 194,582 C226,558 256,538 284,520 C312,462 342,418 412,355 C378,368 350,380 322,394 Z";
    static final String P_CREST = "M236,305 C330,235 432,216 512,218 C632,220 726,280 778,348 C786,358 776,370 758,378 C705,335 615,305 515,312 C460,325 412,355 368,385 C290,398 215,425 140,463 C205,390 285,335 374,297 C325,297 280,300 236,305 Z";
    static final String P_BROW = "M412,355 C455,330 488,315 515,312 C605,322 678,358 734,378 C700,418 648,438 602,435 C565,432 548,398 548,352 C495,342 452,346 412,355 Z";
    static final String P_NECK_SHADOW = "M520,472 C595,485 672,500 748,508 C630,535 535,630 535,740 C535,775 545,802 560,822 C500,785 444,720 444,680 C444,642 490,595 542,556 C485,578 430,620 384,666 C410,580 462,512 520,472 Z";
    static final String P_COLLAR = "M211,670 C245,565 385,472 520,472 C435,535 376,645 368,715 C366,738 378,756 395,770 C340,715 275,685 211,670 Z";
    static final String P_BEAK = "M627,476 C665,445 705,425 730,395 C745,378 762,377 778,378 C830,382 866,435 866,495 C866,528 852,555 831,575 C840,545 832,515 795,492 C745,463 678,465 627,476 Z";
    static final String P_NOSTRIL = "M762,412 C762,404 778,405 792,415 C803,423 809,434 810,440 C795,428 778,425 765,422 C761,420 761,416 762,412 Z";

    private final Path spike = PathParser.createPathFromPathData(P_SPIKE), crest = PathParser.createPathFromPathData(P_CREST),
            brow = PathParser.createPathFromPathData(P_BROW),
            neckShadow = PathParser.createPathFromPathData(P_NECK_SHADOW), collar = PathParser.createPathFromPathData(P_COLLAR),
            beak = PathParser.createPathFromPathData(P_BEAK), nostril = PathParser.createPathFromPathData(P_NOSTRIL);

    private final Path crestLive = new Path(), spikeLive = new Path(), eyeHalf = new Path();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), mask = new Paint(Paint.ANTI_ALIAS_FLAG), dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;
    private final boolean night;
    private boolean still;                 // the phone's animations are switched off
    private int cPrimary, cSecondary, cTertiary;

    // layout of the eagle inside the view (art units -> pixels)
    private float sc, ox, oy, vw, cx;

    // ---------------- life: eye, neck ----------------
    private final Random rnd = new Random();
    private long last;                      // last frame (ms), 0 = just started
    private float t;                        // seconds since the animation started
    private float gaze, gazeTo;             // -1 (looks back / left) .. 1 (looks ahead / right)
    private float nextGaze = 1.2f, nextBlink = 2.6f, blinkAt = -1f;

    // hair tips: how far each pointed tip is moved right now (art units)
    private float ax, ay, bx, by, sx, sy;

    // ---------------- bits that lift off the hair tips ----------------
    private static final int MAX_P = 22;
    private static final class Bit { float x, y, vx, vy, rot, vr, size, age, life; int color; boolean on; final Path shape = new Path(); }
    private final Bit[] bits = new Bit[MAX_P];
    private float spawnDebt;

    public EagleView(Context c) { this(c, null); }
    public EagleView(Context c, AttributeSet a) {
        super(c, a);
        dp = c.getResources().getDisplayMetrics().density;
        night = Utils.isNight(c);
        for (int i = 0; i < MAX_P; i++) bits[i] = new Bit();
        mask.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        dot.setPathEffect(new CornerPathEffect(.22f));   // the bits get soft, uneven edges
        eyeHalf.addArc(new RectF(-52f, -44f, 52f, 44f), 0f, 180f);   // golden half circle around (0,0): flat edge on top, round below (fitted to the dark eye socket, tilted when drawn)
        eyeHalf.close();
        float scale = 1f;
        try { scale = Settings.Global.getFloat(c.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f); } catch (Throwable ignored) { }
        still = scale == 0f;
        colors();
    }

    /** the theme colours, a little more saturated and a touch brighter: the eagle is colourful, not a grey shade */
    private void colors() {
        cPrimary = vivid(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, 0xFF3070D0), 1.30f, night ? 1.12f : 1.04f);
        cSecondary = vivid(MaterialColors.getColor(this, com.google.android.material.R.attr.colorSecondary, 0xFF2A4A8A), 1.35f, night ? 1.30f : 1.18f);
        cTertiary = vivid(MaterialColors.getColor(this, com.google.android.material.R.attr.colorTertiary, 0xFFE0A030), 1.35f, night ? 1.12f : 1.06f);
    }
    static int vivid(int c, float sat, float val) {
        float[] hsv = new float[3];
        Color.colorToHSV(c, hsv);
        hsv[1] = Math.min(1f, hsv[1] * sat + 0.08f);
        hsv[2] = Math.min(1f, hsv[2] * val);
        return Color.HSVToColor(hsv);
    }

    // ---------------- lifecycle: it only moves while it is really on screen ----------------
    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); colors(); rebuild(); last = 0; invalidate(); }
    @Override protected void onDetachedFromWindow() { last = 0; super.onDetachedFromWindow(); }
    @Override protected void onVisibilityChanged(View v, int vis) { super.onVisibilityChanged(v, vis); last = 0; if (vis == VISIBLE) invalidate(); }
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { super.onSizeChanged(w, h, ow, oh); rebuild(); }

    private void layoutEagle(int w, int h) {
        // the eagle itself (not its empty square) is fitted to ~78 % of the card's height and sits at the right edge
        sc = h * 0.78f / (VY1 - VY0);
        vw = (VX1 - VX0) * sc;
        cx = w - vw / 2f - 10 * dp;
        float cy = h / 2f;
        ox = cx - ((VX0 + VX1) / 2f) * sc;
        oy = cy - ((VY0 + VY1) / 2f) * sc;
    }

    private void rebuild() {
        for (Bit b : bits) b.on = false;
        if (getWidth() > 0 && getHeight() > 0) layoutEagle(getWidth(), getHeight());
    }

    // ---------------- drawing ----------------
    private void part(Canvas c, Path p, int color) { fill.setColor(color); c.drawPath(p, fill); }

    /** where the three pointed hair tips are right now: slow waves, each a little behind the other (quiet pose: no movement) */
    private void hair(boolean live) {
        if (!live) { ax = ay = bx = by = sx = sy = 0f; return; }
        float wa = (float) (Math.sin(t * 1.15f) + .25f * Math.sin(t * 2.7f + 1f));
        float wb = (float) (Math.sin(t * 1.15f + 1.4f) + .25f * Math.sin(t * 2.4f + 2f));
        float ws = (float) (Math.sin(t * 0.95f + 2.7f) + .25f * Math.sin(t * 2.2f));
        ax = -3.5f * wa; ay = 8f * wa;      // lower back tip
        bx = -3.5f * wb; by = -7f * wb;     // upper back tip
        sx = -5f * ws;   sy = 9f * ws;      // long dark tip
    }

    private void hairPaths() {
        crestLive.reset();
        crestLive.moveTo(236 + bx, 305 + by);
        crestLive.cubicTo(330 + .3f * bx, 235 + .3f * by, 432, 216, 512, 218);
        crestLive.cubicTo(632, 220, 726, 280, 778, 348);
        crestLive.cubicTo(786, 358, 776, 370, 758, 378);
        crestLive.cubicTo(705, 335, 615, 305, 515, 312);
        crestLive.cubicTo(460, 325, 412, 355, 368, 385);
        crestLive.cubicTo(290, 398, 215 + .55f * ax, 425 + .55f * ay, 140 + ax, 463 + ay);
        crestLive.cubicTo(205 + .55f * ax, 390 + .55f * ay, 285, 335, 374, 297);
        crestLive.cubicTo(325 + .5f * bx, 297 + .5f * by, 280 + .5f * bx, 300 + .5f * by, 236 + bx, 305 + by);
        crestLive.close();
        spikeLive.reset();
        spikeLive.moveTo(322, 394);
        spikeLive.cubicTo(252 + .15f * sx, 442 + .15f * sy, 212 + .5f * sx, 508 + .5f * sy, 194 + sx, 582 + sy);
        spikeLive.cubicTo(226 + .6f * sx, 558 + .6f * sy, 256 + .25f * sx, 538 + .25f * sy, 284, 520);
        spikeLive.cubicTo(312, 462, 342, 418, 412, 355);
        spikeLive.cubicTo(378, 368, 350, 380, 322, 394);
        spikeLive.close();
    }

    /** the eagle in full colour; live = the hair tips sway and the eye looks around, otherwise it is the quiet pose */
    private void drawEagle(Canvas c, boolean live) {
        hair(live);
        hairPaths();
        c.save();
        c.translate(ox, oy);
        c.scale(sc, sc);
        fill.setStyle(Paint.Style.FILL);
        part(c, spikeLive, cSecondary);
        part(c, crestLive, cPrimary);
        part(c, brow, cSecondary);
        part(c, neckShadow, cSecondary);   // the neck stays still
        part(c, collar, cPrimary);
        part(c, beak, cTertiary);
        part(c, nostril, cSecondary);
        drawEye(c, live);
        c.restore();
    }

    /** golden half circle eye, tilted like the old crescent (its flat edge runs from the upper left down to the right); the pupil slides along it,
     *  a blink closes it toward that flat edge */
    private void drawEye(Canvas c, boolean live) {
        float open = 1f;
        if (live && blinkAt >= 0f) {
            float k = (t - blinkAt) / 0.18f;   // 0..1: closes and opens again
            open = k >= 1f ? 1f : 1f - (float) Math.sin(Math.PI * k) * 0.92f;
        }
        c.save();
        c.translate(624f, 365f);        // centre of the flat edge: the yellow area sits in the middle of the dark socket (equal gap all around)
        c.rotate(20f);                  // the flat edge now runs parallel to the socket's upper line (was 34 deg, too steep)
        c.scale(1f, open, 0f, 0f);
        c.clipPath(eyeHalf);
        fill.setColor(0xFFFFC83D);   // warm gold
        c.drawRect(-60f, -4f, 60f, 52f, fill);
        fill.setColor(0x33FF8F00);   // a deeper gold toward the round side
        c.drawRect(-60f, 30f, 60f, 52f, fill);
        float g = live ? gaze : 0.25f;
        float px = g * 17f, py = 22f + Math.abs(g) * 2f;
        fill.setColor(0xFF1B1B22);
        c.drawCircle(px, py, 13f, fill);
        fill.setColor(0xCCFFFFFF);
        c.drawCircle(px - 4f, py - 4.6f, 3.4f, fill);   // tiny light in the eye
        c.restore();
    }

    @Override protected void onDraw(Canvas cv) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        if (sc == 0f) rebuild();
        step();

        // the eagle: drawn in full colour on a layer, then a little see-through (stronger than before) and its left edge softly faded
        int layer = cv.saveLayerAlpha(0, 0, w, h, night ? 178 : 210);
        drawEagle(cv, !still);
        float fadeFrom = cx - vw / 2f, fadeTo = fadeFrom + vw * 0.32f;
        mask.setShader(new LinearGradient(fadeFrom, 0, fadeTo, 0, 0x00FFFFFF, 0xFFFFFFFF, Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, w, h, mask);
        cv.restoreToCount(layer);

        if (still) return;
        // the odd little bits that lift off the hair tips and drift away
        for (Bit b : bits) {
            if (!b.on) continue;
            float k = b.age / b.life;
            float a = (k < .22f ? k / .22f : 1f - (k - .22f) / .78f);
            a = a * a * (3f - 2f * Math.max(0f, Math.min(1f, a)));   // soft in, soft out
            a *= night ? .7f : .8f;
            if (a <= 0.01f) continue;
            dot.setColor((b.color & 0x00FFFFFF) | (Math.round(a * 255) << 24));
            cv.save();
            cv.translate(b.x, b.y);
            cv.rotate(b.rot);
            float s = b.size * (1f - .35f * k);
            cv.scale(s, s);
            cv.drawPath(b.shape, dot);
            cv.restore();
        }
        if (isShown() && getWindowVisibility() == VISIBLE) postInvalidateDelayed(32);   // slow movements: ~30 frames a second is plenty, and the card stays light while screens change
    }

    /** moves time on: eye, blink, and the pieces */
    private void step() {
        long now = SystemClock.uptimeMillis();
        float dt = last == 0 ? 0f : Math.min(0.05f, (now - last) / 1000f);
        last = now;
        t += dt;
        if (still) return;

        // eye: now and then it picks a new direction and glides to it; every few seconds it blinks
        if (t >= nextGaze) { gazeTo = rnd.nextFloat() * 2f - 1f; if (rnd.nextInt(3) == 0) gazeTo = rnd.nextBoolean() ? 1f : -1f; nextGaze = t + 1.1f + rnd.nextFloat() * 1.8f; }
        gaze += (gazeTo - gaze) * (1f - (float) Math.exp(-dt * 7f));
        if (t >= nextBlink) { blinkAt = t; nextBlink = t + 3f + rnd.nextFloat() * 3.5f; }
        if (blinkAt >= 0f && t - blinkAt > 0.2f) blinkAt = -1f;

        // bits: a few every second, from several spots along the back of the head
        spawnDebt += dt * 3.2f;
        while (spawnDebt >= 1f) { spawnDebt -= 1f; spawn(); }
        for (Bit b : bits) {
            if (!b.on) continue;
            b.age += dt;
            if (b.age >= b.life) { b.on = false; continue; }
            b.x += b.vx * dt; b.y += b.vy * dt;
            b.vy += (rnd.nextFloat() - .5f) * 2f * dp * dt;   // the faintest wander
            b.rot += b.vr * dt;
        }
    }

    /** where the bits can start: stretches along the back edge of the head (art units). Each one follows the hair tip it sits on
     *  (fx = how much of that tip's sway it takes with it) and has its own drift direction, so the bits leave from different places
     *  and spread out instead of all coming from three points. {x0,y0, x1,y1, tip (0 lower back tip, 1 upper back tip, 2 long dark tip, -1 none), fx, driftX, driftY, weight} */
    private static final float[][] ZONES = {
            {236, 305, 330, 248, 1, 1.0f, -1.0f, -0.9f, 3f},    // top of the back crest: drifts up and back
            {330, 248, 440, 222, 1, 0.3f, -0.6f, -1.0f, 2f},    // along the top of the head: lifts up
            {140, 463, 214, 425, 0, 1.0f, -1.0f, -0.1f, 3f},    // lower tip of the crest: straight back
            {194, 582, 262, 528, 2, 1.0f, -0.9f, 0.7f, 3f},     // long dark tip: back and down
            {212, 508, 252, 442, 2, 0.5f, -1.0f, 0.2f, 2f},     // outer edge of the dark feather
            {211, 670, 292, 636, -1, 0f, -0.8f, 0.9f, 1.5f},    // collar tip: low and slow
    };
    private static final float ZONE_TOTAL;
    static { float sum = 0f; for (float[] z : ZONES) sum += z[8]; ZONE_TOTAL = sum; }

    private void spawn() {
        Bit free = null;
        for (Bit b : bits) if (!b.on) { free = b; break; }
        if (free == null || sc == 0f) return;
        // pick a zone by weight, then a spot anywhere along its stretch
        float pick = rnd.nextFloat() * ZONE_TOTAL;
        float[] z = ZONES[ZONES.length - 1];
        for (float[] zz : ZONES) { pick -= zz[8]; if (pick <= 0f) { z = zz; break; } }
        float u = rnd.nextFloat();
        float tx = z[0] + (z[2] - z[0]) * u, ty = z[1] + (z[3] - z[1]) * u;
        int tip = (int) z[4];
        if (tip == 0) { tx += ax * z[5]; ty += ay * z[5]; }
        else if (tip == 1) { tx += bx * z[5]; ty += by * z[5]; }
        else if (tip == 2) { tx += sx * z[5]; ty += sy * z[5]; }
        tx += (rnd.nextFloat() - .5f) * 16f; ty += (rnd.nextFloat() - .5f) * 16f;   // a little around the spot
        int col = (tip == 2 || (tip == 1 && u > .55f) ) ? cSecondary : cPrimary;
        free.on = true; free.age = 0f;
        free.x = ox + tx * sc; free.y = oy + ty * sc;
        free.color = col;
        free.life = 4.5f + rnd.nextFloat() * 3f;                    // long and unhurried
        float speed = 4f + rnd.nextFloat() * 7f;
        free.vx = z[6] * speed * dp * (.7f + rnd.nextFloat() * .6f);   // each zone drifts its own way
        free.vy = (z[7] * speed * .8f + (rnd.nextFloat() - .5f) * 4f) * dp;
        free.rot = rnd.nextFloat() * 360f; free.vr = (rnd.nextFloat() - .5f) * 30f;
        free.size = (2.2f + rnd.nextFloat() * 2.8f) * dp;
        // an uneven blob: 5-8 corners at random angles and distances, so no two bits look alike (and none a known shape)
        int n = 5 + rnd.nextInt(4);
        float[] ang = new float[n];
        for (int i = 0; i < n; i++) ang[i] = (i + rnd.nextFloat() * .8f) / n * (float) (2 * Math.PI);
        free.shape.reset();
        for (int i = 0; i < n; i++) {
            float r = .45f + rnd.nextFloat() * .55f;
            float px = (float) Math.cos(ang[i]) * r, py = (float) Math.sin(ang[i]) * r * (.6f + rnd.nextFloat() * .4f);
            if (i == 0) free.shape.moveTo(px, py); else free.shape.lineTo(px, py);
        }
        free.shape.close();
    }
}
