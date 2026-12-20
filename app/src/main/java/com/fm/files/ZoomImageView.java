package com.fm.files;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import androidx.appcompat.widget.AppCompatImageView;
import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Image with pinch zoom, double-tap zoom and pan. Hands the swipe back to the pager when the image is not zoomed or is at its edge. */
public class ZoomImageView extends AppCompatImageView {
    private static final float MAX_REL = 6f, DOUBLE_REL = 2.5f;

    private final Matrix m = new Matrix();
    private final float[] v = new float[9];
    private float base = 1f;
    private float lastX, lastY;
    private int lastPtrCount;
    private ValueAnimator anim;
    private Runnable onTap;
    private final ScaleGestureDetector sd;
    private final GestureDetector gd;

    // ---- sharp zoom: the whole picture is kept at 1800 - 2600 px (smooth swiping), so a big photo (8K, 100 MP) would turn soft when zoomed.
    //      Once the zoom has settled, the part that is on screen is decoded from the ORIGINAL file at full detail and drawn over it. ----
    private static final ExecutorService DEC = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "fm-region"); t.setDaemon(true); return t; });
    private static final class Src { final File f; boolean opened; BitmapRegionDecoder dec; int w, h, ori = 1; Src(File f) { this.f = f; } }
    private volatile Src src;
    private volatile int token;
    private Bitmap ov;                          // the sharp part (display orientation)
    private final android.graphics.RectF ovRect = new android.graphics.RectF();   // where it belongs, in picture coordinates of the drawable
    private final Paint ovPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Runnable sharpen = this::sharpenNow;

    public ZoomImageView(Context c) { this(c, null); }
    public ZoomImageView(Context c, AttributeSet a) {
        super(c, a);
        setScaleType(ScaleType.MATRIX);
        sd = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScaleBegin(ScaleGestureDetector d) {
                if (anim != null) anim.cancel();
                disallow(true);
                return true;
            }
            @Override public boolean onScale(ScaleGestureDetector d) {
                float cur = scale(), f = d.getScaleFactor();
                float target = cur * f, min = base * .7f, max = base * MAX_REL * 1.3f;
                if (target < min) f = min / cur;
                if (target > max) f = max / cur;
                m.postScale(f, f, d.getFocusX(), d.getFocusY());
                clamp(); setImageMatrix(m);
                return true;
            }
            @Override public void onScaleEnd(ScaleGestureDetector d) {
                float s = scale();
                if (s < base) zoomTo(base, getWidth() / 2f, getHeight() / 2f);
                else if (s > base * MAX_REL) zoomTo(base * MAX_REL, d.getFocusX(), d.getFocusY());
            }
        });
        gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) { if (onTap != null) onTap.run(); return true; }
            @Override public boolean onDoubleTap(MotionEvent e) {
                zoomTo(isZoomed() ? base : base * DOUBLE_REL, e.getX(), e.getY());   // zoomed (pinch or double tap): back to fit, else zoom in
                return true;
            }
        });
        gd.setIsLongpressEnabled(false);
    }

    void setOnTap(Runnable r) { onTap = r; }

    /** the original file of the picture on screen (null = none: svg, gif, ...): turns the sharp zoom on */
    void setSource(File f) {
        Src old = src;
        token++;
        removeCallbacks(sharpen);
        ov = null;
        src = f == null ? null : new Src(f);
        if (old != null) release(old);
    }

    private void release(final Src s) {   // on the decoder thread: never while it is decoding
        DEC.execute(() -> {
            try { if (s.dec != null) s.dec.recycle(); } catch (Throwable ignored) { Utils.log(ignored); }
            s.dec = null; s.opened = false;
        });
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(sharpen);
        token++;
        ov = null;
        Src s = src;
        if (s != null) release(s);   // memory back; it is opened again by the next zoom
    }

    @Override public void setImageMatrix(Matrix matrix) {
        super.setImageMatrix(matrix);
        if (src != null) { removeCallbacks(sharpen); postDelayed(sharpen, 160); }   // when the zoom / pan has settled
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        Bitmap b = ov;
        if (b != null && !b.isRecycled()) {
            android.graphics.RectF d = new android.graphics.RectF(ovRect);
            m.mapRect(d);
            c.drawBitmap(b, null, d, ovPaint);
        }
    }

    private void sharpenNow() {
        Src s = src;
        Drawable d = getDrawable();
        int vw = getWidth(), vh = getHeight();
        if (s == null || d == null || vw == 0 || vh == 0 || d.getIntrinsicWidth() <= 0 || d.getIntrinsicHeight() <= 0) return;
        if (scale() < base * 1.25f) { if (ov != null) { ov = null; invalidate(); } return; }   // fit / almost fit: the picture in memory is enough
        final float dw = d.getIntrinsicWidth(), dh = d.getIntrinsicHeight();
        Matrix inv = new Matrix();
        if (!m.invert(inv)) return;
        android.graphics.RectF vis = new android.graphics.RectF(0, 0, vw, vh);
        inv.mapRect(vis);                                  // what is on screen, in picture coordinates
        if (!vis.intersect(0f, 0f, dw, dh)) return;
        final int my = ++token, fvw = vw, fvh = vh;
        final android.graphics.RectF want = vis;
        DEC.execute(() -> decodeRegion(s, want, dw, dh, fvw, fvh, my));
    }

    /** decoder thread */
    private void decodeRegion(final Src s, android.graphics.RectF want, float dw, float dh, int vw, int vh, final int my) {
        try {
            if (my != token || s != src) return;
            if (!s.opened) {
                s.opened = true;
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(s.f.getPath(), o);
                s.w = o.outWidth; s.h = o.outHeight;
                try { s.ori = new android.media.ExifInterface(s.f.getPath()).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1); } catch (Exception ignored) { s.ori = 1; }
                if (s.w > 0 && s.h > 0) s.dec = BitmapRegionDecoder.newInstance(s.f.getPath(), false);
            }
            if (s.dec == null || s.w <= 0 || s.h <= 0) return;
            final int ori = s.ori;
            if (ori != 1 && ori != 3 && ori != 6 && ori != 8) return;           // mirrored files: the picture in memory stays
            final boolean swap = ori == 6 || ori == 8;
            final int dispW = swap ? s.h : s.w, dispH = swap ? s.w : s.h;
            if (dispW <= dw * 1.2f) return;                                     // the picture in memory is already as sharp as the file
            final float k = dispW / dw;
            int l = Math.max(0, (int) Math.floor(want.left * k)), t = Math.max(0, (int) Math.floor(want.top * k));
            int r = Math.min(dispW, (int) Math.ceil(want.right * k)), b = Math.min(dispH, (int) Math.ceil(want.bottom * k));
            if (r - l < 8 || b - t < 8) return;
            Rect st;                                                            // the same part in the file's own (stored) orientation
            switch (ori) {
                case 6: st = new Rect(t, s.h - r, b, s.h - l); break;
                case 8: st = new Rect(s.w - b, l, s.w - t, r); break;
                case 3: st = new Rect(s.w - r, s.h - b, s.w - l, s.h - t); break;
                default: st = new Rect(l, t, r, b);
            }
            int sample = 1;                                                     // as sharp as the screen needs, not more (memory)
            while ((r - l) / (sample * 2) >= vw && (b - t) / (sample * 2) >= vh) sample *= 2;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sample; o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap bmp = s.dec.decodeRegion(st, o);
            if (bmp == null) return;
            if (ori != 1) {
                Matrix rm = new Matrix();
                rm.postRotate(ori == 6 ? 90f : ori == 8 ? 270f : 180f);
                Bitmap rb = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), rm, true);
                if (rb != bmp) bmp.recycle();
                bmp = rb;
            }
            final Bitmap out = bmp;
            final android.graphics.RectF cover = new android.graphics.RectF(l / k, t / k, r / k, b / k);
            post(() -> {
                if (my != token || s != src) return;   // (a newer one is on its way, or the picture changed)
                ov = out; ovRect.set(cover); invalidate();   // the old one is not recycled: the GPU may still draw it
            });
        } catch (Throwable e) { Utils.log(e); }   // (also OutOfMemory: the picture in memory simply stays)
    }
    boolean isZoomed() { return scale() > base * 1.02f; }

    @Override public void setImageDrawable(Drawable d) {
        super.setImageDrawable(d);
        fit();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        fit();
    }

    private float scale() { m.getValues(v); return v[Matrix.MSCALE_X]; }

    private RectF rect() {
        Drawable d = getDrawable();
        RectF r = new RectF(0, 0, d == null ? 0 : d.getIntrinsicWidth(), d == null ? 0 : d.getIntrinsicHeight());
        m.mapRect(r);
        return r;
    }

    private void fit() {
        Drawable d = getDrawable();
        int vw = getWidth(), vh = getHeight();
        if (anim != null) anim.cancel();
        ov = null;
        if (d == null || vw == 0 || vh == 0 || d.getIntrinsicWidth() <= 0 || d.getIntrinsicHeight() <= 0) return;
        float dw = d.getIntrinsicWidth(), dh = d.getIntrinsicHeight();
        base = Math.min(vw / dw, vh / dh);
        m.reset();
        m.postScale(base, base);
        m.postTranslate((vw - dw * base) / 2f, (vh - dh * base) / 2f);
        setImageMatrix(m);
    }

    private void clamp() {
        if (getDrawable() == null) return;
        RectF r = rect();
        float w = getWidth(), h = getHeight(), dx = 0, dy = 0;
        if (r.width() <= w) dx = (w - r.width()) / 2f - r.left; else if (r.left > 0) dx = -r.left; else if (r.right < w) dx = w - r.right;
        if (r.height() <= h) dy = (h - r.height()) / 2f - r.top; else if (r.top > 0) dy = -r.top; else if (r.bottom < h) dy = h - r.bottom;
        m.postTranslate(dx, dy);
    }

    private void zoomTo(final float target, final float fx, final float fy) {
        if (anim != null) anim.cancel();
        final float start = scale();
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(260);
        anim.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            float s = start + (target - start) * t;
            float f = s / scale();
            m.postScale(f, f, fx, fy);
            clamp(); setImageMatrix(m);
        });
        anim.start();
    }

    private void disallow(boolean b) { if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(b); }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (getDrawable() == null) return super.onTouchEvent(e);
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN && anim != null) anim.cancel();   // BEFORE the detectors: the 2nd tap of a double tap starts a new zoom animation
        sd.onTouchEvent(e);
        if (!sd.isInProgress()) gd.onTouchEvent(e);
        int n = e.getPointerCount();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastX = e.getX(); lastY = e.getY(); lastPtrCount = 1;
                disallow(isZoomed());
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                disallow(true);
                break;
            case MotionEvent.ACTION_MOVE:
                if (sd.isInProgress() || n != 1) { lastPtrCount = n; break; }
                float x = e.getX(), y = e.getY();
                if (lastPtrCount != 1) { lastX = x; lastY = y; lastPtrCount = 1; break; }
                float dx = x - lastX, dy = y - lastY;
                lastX = x; lastY = y;
                if (!isZoomed()) { disallow(false); break; }
                RectF r = rect();
                float w = getWidth(), h = getHeight(), tx = dx, ty = dy;
                boolean fitsW = r.width() <= w + .5f;
                if (fitsW) tx = 0; else { if (r.left + tx > 0) tx = -r.left; if (r.right + tx < w) tx = w - r.right; }
                if (r.height() <= h + .5f) ty = 0; else { if (r.top + ty > 0) ty = -r.top; if (r.bottom + ty < h) ty = h - r.bottom; }
                m.postTranslate(tx, ty);
                setImageMatrix(m);
                // at the left / right edge and pulling outward: let the pager swipe to the next file
                boolean atEdge = fitsW || (dx > 0 && r.left >= -.5f) || (dx < 0 && r.right <= w + .5f);
                disallow(!atEdge);
                break;
            case MotionEvent.ACTION_POINTER_UP:
                lastPtrCount = 0;
                break;
        }
        return true;
    }
}
