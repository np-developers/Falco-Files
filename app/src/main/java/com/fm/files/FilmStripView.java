package com.fm.files;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.media.MediaMetadataRetriever;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Rounded row of video frames (preview). The played part is lit, a white playhead shows the playback, drag / tap to seek. */
public class FilmStripView extends View {
    interface Listener { void onStart(); void onSeek(int ms); void onStop(int ms); }

    private static final ExecutorService EX = Executors.newSingleThreadExecutor();
    private static final int FRAMES = 10;

    private final Paint dim = new Paint(), head = new Paint(Paint.ANTI_ALIAS_FLAG), bmp = new Paint(Paint.FILTER_BITMAP_FLAG), back = new Paint();
    private final Path clip = new Path();
    private final RectF rr = new RectF();
    private Bitmap[] frames = new Bitmap[FRAMES];
    private int duration = 1, progress = 0;
    private boolean drag;
    private Listener l;
    private String loadedPath;
    private int token;
    private final float dp;

    public FilmStripView(Context c) { this(c, null); }
    public FilmStripView(Context c, AttributeSet a) {
        super(c, a);
        dp = c.getResources().getDisplayMetrics().density;
        dim.setColor(0x99000000);
        back.setColor(0x33FFFFFF);
        head.setColor(0xFFFFFFFF);
    }

    void setListener(Listener x) { l = x; }
    void setDuration(int ms) { duration = Math.max(1, ms); invalidate(); }
    void setProgress(int ms) { if (!drag) { progress = Math.max(0, Math.min(duration, ms)); invalidate(); } }

    /** extract the frames off the UI thread */
    void load(final File f) {
        if (f == null) return;
        String p = f.getPath();
        if (p.equals(loadedPath)) return;
        loadedPath = p;
        final int my = ++token;
        frames = new Bitmap[FRAMES];
        invalidate();
        EX.execute(() -> {
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            try {
                r.setDataSource(f.getPath());
                String du = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                long dur = du == null ? 0 : Long.parseLong(du);
                // size of the strip's frames: asked from the decoder already small (a full 4K / 8K frame is 33 - 130 MB: it filled the memory and took the video decoder from the player)
                int vw = num(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)), vh = num(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
                int rot = num(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
                if (rot == 90 || rot == 270) { int tmp = vw; vw = vh; vh = tmp; }
                final boolean scaled = android.os.Build.VERSION.SDK_INT >= 27 && vw > 0 && vh > 0;
                final int sw0 = 160, sh0 = scaled ? Math.max(1, Math.round(160f * vh / vw)) : 0;
                if (!scaled && (long) vw * vh > 8000000L) return;   // Android 8.0 cannot scale inside the decoder: a huge frame would not fit the memory - no strip for it
                for (int i = 0; i < FRAMES; i++) {
                    if (my != token) return;
                    long at = dur * 1000L * i / FRAMES + 1000;
                    Bitmap b = scaled ? r.getScaledFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, sw0, sh0)
                            : r.getFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                    if (b == null) continue;
                    int w = 160, h = Math.max(1, b.getHeight() * w / Math.max(1, b.getWidth()));
                    Bitmap s = Bitmap.createScaledBitmap(b, w, h, true);
                    if (s != b) b.recycle();
                    final int idx = i; final Bitmap fb = s;
                    post(() -> { if (my == token) { frames[idx] = fb; invalidate(); } });
                }
            } catch (Throwable ignored) { Utils.log(ignored);
            } finally { try { r.release(); } catch (Throwable ignored) { Utils.log(ignored); } }
        });
    }

    private static int num(String s) { try { return s == null ? 0 : Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return 0; } }

    void clear() { token++; loadedPath = null; frames = new Bitmap[FRAMES]; progress = 0; invalidate(); }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        rr.set(0, 0, w, h);
        clip.reset(); clip.addRoundRect(rr, 12 * dp, 12 * dp, Path.Direction.CW);
        c.save(); c.clipPath(clip);
        c.drawRect(rr, back);
        float fw = w / FRAMES;
        for (int i = 0; i < FRAMES; i++) {
            Bitmap b = frames[i];
            if (b == null || b.isRecycled()) continue;
            // centre-crop the frame into its cell
            float cell = fw / h, bw = b.getWidth(), bh = b.getHeight(), sw, sh;
            if (bw / bh > cell) { sh = bh; sw = bh * cell; } else { sw = bw; sh = bw / cell; }
            int sx = (int) ((bw - sw) / 2), sy = (int) ((bh - sh) / 2);
            c.drawBitmap(b, new android.graphics.Rect(sx, sy, (int) (sx + sw), (int) (sy + sh)),
                    new RectF(i * fw, 0, (i + 1) * fw + 1, h), bmp);
        }
        float x = w * progress / duration;
        c.drawRect(x, 0, w, h, dim);   // not played yet = darker
        c.restore();
        float hw = 3 * dp;
        float hx = Math.max(hw, Math.min(w - hw, x));
        rr.set(hx - hw / 2, -0, hx + hw / 2, h);
        c.drawRoundRect(rr, hw, hw, head);
    }

    private int msAt(float x) { return (int) (Math.max(0f, Math.min(1f, x / Math.max(1, getWidth()))) * duration); }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                drag = true;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                if (l != null) l.onStart();
                progress = msAt(e.getX()); invalidate();
                if (l != null) l.onSeek(progress);
                return true;
            case MotionEvent.ACTION_MOVE:
                progress = msAt(e.getX()); invalidate();
                if (l != null) l.onSeek(progress);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                progress = msAt(e.getX()); invalidate();
                drag = false;
                if (l != null) l.onStop(progress);
                return true;
        }
        return super.onTouchEvent(e);
    }
}
