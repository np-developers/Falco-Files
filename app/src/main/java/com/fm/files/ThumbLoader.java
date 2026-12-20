package com.fm.files;

import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.widget.ImageView;
import androidx.annotation.Nullable;
import com.bumptech.glide.Glide;
import com.bumptech.glide.RequestBuilder;
import com.bumptech.glide.RequestManager;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;
import com.bumptech.glide.signature.ObjectKey;
import java.io.File;

/**
 * Thumbnails of pictures and videos: plain Glide, used the way the Glide / Android docs show it.
 *   Glide.with(view).load(file or content Uri).override(px, px).centerCrop().signature(lastModified).into(imageView)
 *   - Glide's own memory cache, bitmap pool and disk cache (default sizes: Glide sizes them from the device's memory class)
 *   - into(ImageView) cancels the request of a view that is reused; Glide.with(view).clear(view) releases it when a view stops showing a picture
 *   - the signature is the file's last-modified time: a file that changed gets a new thumbnail by itself
 *   - RecyclerViewPreloader (glide recyclerview-integration) loads the pictures just ahead of the scroll direction, with the SAME request ({@link #request}),
 *     so a tile finds its picture in the cache
 *   - a video shows the frame at 1 s (Glide's video frame option)
 */
final class ThumbLoader {
    private ThumbLoader() { }

    /** the one request every tile / preload / search cell uses (same model + size + transform + signature = the same cache entry) */
    static RequestBuilder<Drawable> request(RequestManager rm, File f, @Nullable Uri uri, boolean video, int px, long stamp) {
        RequestBuilder<Drawable> b = rm.load(f != null && SafeCrypt.isSafe(f) ? null : (uri != null ? (Object) uri : f))   // uri = MediaStore row (the phone's bin); otherwise the file
                .override(px, px)
                .centerCrop()
                .signature(new ObjectKey(stamp));
        if (video) b = b.frame(1_000_000L);
        return b;
    }

    /**
     * Loads the thumbnail into iv. placeholder / fadeMs are optional (null / 0 = none). onFail runs (main thread) when the file has no readable picture.
     * Glide cancels the request by itself when the same view starts another one.
     */
    static void into(final ImageView iv, final File f, @Nullable Uri uri, boolean video, int px, long stamp,
                     @Nullable Drawable placeholder, int fadeMs, @Nullable final Runnable onFail) {
        try {
            RequestBuilder<Drawable> b = request(Glide.with(iv), f, uri, video, px, stamp);
            if (placeholder != null) b = b.placeholder(placeholder);
            if (fadeMs > 0) b = b.transition(DrawableTransitionOptions.withCrossFade(fadeMs));   // (Glide skips the fade for a picture that comes from its memory cache)
            if (onFail != null) b = b.listener(new RequestListener<Drawable>() {
                @Override public boolean onLoadFailed(@Nullable GlideException e, Object model, Target<Drawable> target, boolean isFirstResource) {
                    onFail.run();
                    return true;   // handled here: Glide does not touch the view after the fallback icon was set
                }
                @Override public boolean onResourceReady(Drawable r, Object model, Target<Drawable> target, DataSource s, boolean isFirstResource) { return false; }
            });
            b.into(iv);
        } catch (Throwable e) {
            if (onFail != null) onFail.run();
        }
    }

    /** a plain ImageView (cells of Search / Tags) */
    static void into(ImageView iv, File f, boolean video, int px, long stamp, @Nullable Runnable onFail) {
        into(iv, f, null, video, px, stamp, null, 0, onFail);
    }

    /** the view stops showing a picture (reused for an icon / another kind of row): its pending request is cancelled and its picture released */
    static void clear(ImageView iv) {
        try { Glide.with(iv).clear(iv); } catch (Throwable ignored) { }
    }
}
