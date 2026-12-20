package com.fm.files;

import android.graphics.Path;

/**
 * The Material shapes used by the tour: 4-sided cookie, rounded triangle, sunny (8 rounded points) and the drop (circle with one pointed corner).
 * Each is an outline r(theta) (largest radius = 1), so two shapes can be morphed into each other by blending their radii.
 */
final class MShape {
    interface Fn { float r(double th); }

    private static Fn lobes(int n, float a, double phase) {
        final float norm = 1f + a;
        return th -> (1f + a * (float) Math.cos(n * (th - phase))) / norm;
    }

    /** polygon with n corners (one pointing up) whose corners are rounded off: soft minimum of the polygon and a circle of radius rho */
    private static Fn poly(int n, float rho) {
        final double sector = 2.0 * Math.PI / n, apo = Math.cos(Math.PI / n);
        final float q = 10f;
        return th -> {
            double u = (((th + Math.PI / 2) % sector) + sector) % sector - sector / 2;
            double rp = apo / Math.cos(u);
            double r = Math.pow(Math.pow(rp, -q) + Math.pow(rho, -q), -1.0 / q);
            return (float) (r / rho);
        };
    }

    /** circle with one pointed corner at angle `at` (radians, 0 = right, clockwise on screen) */
    private static Fn drop(double at) {
        return th -> {
            double d = Math.atan2(Math.sin(th - at), Math.cos(th - at));
            return (float) ((1.0 + 0.42 * Math.exp(-(d * d) / (2 * 0.30 * 0.30))) / 1.42);
        };
    }

    static final Fn COOKIE4 = lobes(4, 0.13f, Math.PI / 4);
    static final Fn TRIANGLE = poly(3, 0.72f);
    static final Fn SUNNY = lobes(8, 0.085f, Math.PI / 8 * 0 + Math.PI / 2 / 8);
    static final Fn DROP = drop(Math.PI / 4);
    /** cookie, triangle, sunny, drop */
    static final Fn[] ALL = {COOKIE4, TRIANGLE, SUNNY, DROP};

    private static final int STEPS = 120;

    /** the outline of shape a morphed k (0..1) toward shape b, centred at (cx, cy), radius r, turned by rot degrees */
    static void build(Path out, float cx, float cy, float r, float rot, Fn a, Fn b, float k) {
        out.rewind();
        double rr = Math.toRadians(rot);
        for (int i = 0; i < STEPS; i++) {
            double th = 2.0 * Math.PI * i / STEPS;
            float rad = r * (k <= 0f ? a.r(th) : (k >= 1f ? b.r(th) : a.r(th) * (1f - k) + b.r(th) * k));
            float x = cx + rad * (float) Math.cos(th + rr), y = cy + rad * (float) Math.sin(th + rr);
            if (i == 0) out.moveTo(x, y); else out.lineTo(x, y);
        }
        out.close();
    }

    static void build(Path out, float cx, float cy, float r, float rot, Fn a) { build(out, cx, cy, r, rot, a, a, 0f); }
}
