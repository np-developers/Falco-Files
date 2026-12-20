package com.fm.files;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.View;

/**
 * Music page cover: an 8-lobed soft "burst" shape (not a rounded square). It shows the song's cover, or a tonal fill with a music note when the file has no cover.
 * The whole shape turns slowly clockwise (see MusicActivity: a linear rotation animator on this view).
 */
public class ScallopArtView extends View {
    private static final int LOBES = 8;
    static final float SHAPE_SCALE = 0.75f;   // the shape is this part of the view: the view keeps the old slot (size and position), the shape inside is smaller
    private static final float DEPTH = 0.075f;   // how deep the valleys between the lobes are (fraction of the radius)

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shape = new Path();
    private final Matrix m = new Matrix();
    private Bitmap bmp;
    private BitmapShader shader;
    private Drawable icon;
    private int iconTint, fillColor = 0xFFDDE5CC;
    private float iconScale = 0.5f * SHAPE_SCALE;
    private float rot;   // only the SHAPE turns; the picture / note inside stays upright

    public ScallopArtView(Context c) { super(c); }
    public ScallopArtView(Context c, AttributeSet a) { super(c, a); }
    public ScallopArtView(Context c, AttributeSet a, int s) { super(c, a, s); }

    /** the song's own cover */
    void setCover(Bitmap b) {
        bmp = b; icon = null;
        shader = b == null ? null : new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        updateShader();
        invalidate();
    }

    /** no cover: a tonal fill with a note (icon) in the middle */
    void setPlaceholder(int fillColor, Drawable icon, int iconTint) {
        bmp = null; shader = null;
        this.fillColor = fillColor; this.icon = icon == null ? null : icon.mutate(); this.iconTint = iconTint;
        invalidate();
    }

    /** animator target: turns the shape only */
    public static final android.util.Property<ScallopArtView, Float> SHAPE_ROTATION = new android.util.Property<ScallopArtView, Float>(Float.class, "shapeRotation") {
        @Override public Float get(ScallopArtView v) { return v.rot; }
        @Override public void set(ScallopArtView v, Float a) { v.rot = a; v.updateShader(); v.invalidate(); }
    };

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        buildShape(w, h);
        updateShader();
    }

    /** radius r(t) = R * (1 - DEPTH + DEPTH * cos(8 t)): 8 soft lobes, the tips reach the edge of the view (so turning never clips it) */
    private void buildShape(int w, int h) {
        shape.reset();
        float cx = w / 2f, cy = h / 2f, R = Math.min(w, h) / 2f * SHAPE_SCALE;
        int n = 720;
        for (int i = 0; i <= n; i++) {
            double t = Math.PI * 2 * i / n;
            float r = R * (1f - DEPTH + DEPTH * (float) Math.cos(LOBES * t));
            float x = cx + r * (float) Math.sin(t), y = cy - r * (float) Math.cos(t);
            if (i == 0) shape.moveTo(x, y); else shape.lineTo(x, y);
        }
        shape.close();
    }

    private void updateShader() {
        if (shader == null || bmp == null || getWidth() == 0) return;
        float box = Math.min(getWidth(), getHeight()) * SHAPE_SCALE;
        float s = Math.max(box / bmp.getWidth(), box / bmp.getHeight());   // centre crop to the shape
        m.reset();
        m.setScale(s, s);
        m.postTranslate((getWidth() - bmp.getWidth() * s) / 2f, (getHeight() - bmp.getHeight() * s) / 2f);
        m.postRotate(-rot, getWidth() / 2f, getHeight() / 2f);   // cancels the canvas turn: the picture stays still
        shader.setLocalMatrix(m);
    }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        c.save();
        c.rotate(rot, w / 2f, h / 2f);
        if (shader != null) { fill.setShader(shader); }
        else { fill.setShader(null); fill.setColor(fillColor); }
        c.drawPath(shape, fill);
        fill.setShader(null);
        c.restore();
        if (shader == null && icon != null) {
            int side = Math.round(Math.min(w, h) * iconScale);
            int l = (w - side) / 2, t = (h - side) / 2;
            icon.setBounds(l, t, l + side, t + side);
            icon.setTint(iconTint);
            icon.draw(c);
        }
    }
}
