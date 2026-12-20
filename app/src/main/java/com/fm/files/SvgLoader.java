package com.fm.files;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;
import com.caverock.androidsvg.SVG;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPInputStream;

/** .svg / .svgz: Glide can't decode vectors, so they are drawn here (AndroidSVG) on a background thread, cached in memory */
final class SvgLoader {
    private static final ExecutorService EX = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };

    interface Done { void on(boolean ok); }

    static boolean is(String name) { String e = Utils.ext(name); return e.equals("svg") || e.equals("svgz"); }

    /** draws the file into iv (max side px, white paper behind it); the view's tag guards against recycled views */
    static void into(final ImageView iv, final File f, final int px, final Done done) {
        final String key = f.getAbsolutePath() + "|" + f.lastModified() + "|" + px;
        iv.setTag(key);
        Bitmap c = CACHE.get(key);
        if (c != null) { iv.setImageBitmap(c); if (done != null) done.on(true); return; }
        EX.execute(() -> {
            if (!key.equals(iv.getTag())) return;   // recycled while waiting (fast scroll): skip the heavy render
            final Bitmap b = render(f, px);
            MAIN.post(() -> {
                if (b != null) CACHE.put(key, b);
                if (!key.equals(iv.getTag())) return;
                if (b != null) iv.setImageBitmap(b);
                if (done != null) done.on(b != null);
            });
        });
    }

    static Bitmap render(File f, int px) {
        try {
            if (f.length() > 12L * 1024 * 1024) return null;
            InputStream is = new BufferedInputStream(new FileInputStream(f));
            if (Utils.ext(f.getName()).equals("svgz")) is = new GZIPInputStream(is);
            SVG svg;
            try { svg = SVG.getFromInputStream(is); } finally { is.close(); }
            float w = svg.getDocumentWidth(), h = svg.getDocumentHeight();
            if (w <= 0 || h <= 0) {
                RectF vb = svg.getDocumentViewBox();
                if (vb != null && vb.width() > 0 && vb.height() > 0) { w = vb.width(); h = vb.height(); } else { w = 512; h = 512; }
            }
            float s = px / Math.max(w, h);
            int bw = Math.max(1, Math.round(w * s)), bh = Math.max(1, Math.round(h * s));
            Bitmap b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(b);
            cv.drawColor(Color.WHITE);
            svg.setDocumentWidth(bw); svg.setDocumentHeight(bh);
            svg.renderToCanvas(cv);
            return b;
        } catch (Throwable e) {
            return null;
        }
    }
}
