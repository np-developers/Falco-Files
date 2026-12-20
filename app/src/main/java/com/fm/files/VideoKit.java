package com.fm.files;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.Locale;

/** Small helpers of the video player: screenshots, subtitle files next to a video, "continue where you stopped". */
final class VideoKit {
    private VideoKit() { }

    static final String SHOT_DIR = "Video Screenshots";   // Pictures/Video Screenshots

    // ---------------- screenshots ----------------

    /** Saves the frame as a JPEG in Pictures/Video Screenshots. Android 10+: through MediaStore (no storage permission needed, the gallery shows it at once).
     *  Older Android: a plain file + media scan. Returns a Uri that other apps can open, or null when it did not work. */
    static Uri saveShot(Context c, Bitmap bm, String baseName) {
        String safe = baseName.replaceAll("[\\\\/:*?\"<>|]", "_");
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Images.Media.DISPLAY_NAME, safe + ".jpg");
                cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                cv.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + SHOT_DIR);
                cv.put(MediaStore.Images.Media.IS_PENDING, 1);
                Uri u = c.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                if (u == null) return null;
                boolean ok = false;
                try (OutputStream os = c.getContentResolver().openOutputStream(u)) {
                    ok = os != null && bm.compress(Bitmap.CompressFormat.JPEG, 96, os);
                } catch (Throwable t) { Utils.log(t); }
                if (!ok) { try { c.getContentResolver().delete(u, null, null); } catch (Throwable ignored) { Utils.log(ignored); } return null; }
                ContentValues done = new ContentValues();
                done.put(MediaStore.Images.Media.IS_PENDING, 0);
                c.getContentResolver().update(u, done, null, null);
                return u;
            }
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), SHOT_DIR);
            if (!dir.exists() && !dir.mkdirs()) return null;
            File f = new File(dir, safe + ".jpg");
            for (int i = 1; f.exists() && i < 1000; i++) f = new File(dir, safe + " (" + i + ").jpg");
            try (FileOutputStream os = new FileOutputStream(f)) {
                if (!bm.compress(Bitmap.CompressFormat.JPEG, 96, os)) return null;
            }
            MediaScannerConnection.scanFile(c.getApplicationContext(), new String[]{f.getPath()}, new String[]{"image/jpeg"}, null);
            return androidx.core.content.FileProvider.getUriForFile(c, c.getPackageName() + ".provider", f);
        } catch (Throwable t) {
            Utils.log(t);
            return null;
        }
    }

    /** "Holiday_00-12-34" : the video's name + the position of the frame */
    static String shotName(File video, long posMs) {
        String n = video.getName();
        int dot = n.lastIndexOf('.');
        if (dot > 0) n = n.substring(0, dot);
        long s = Math.max(0, posMs) / 1000;
        return String.format(Locale.US, "%s_%02d-%02d-%02d-%03d", n, s / 3600, (s / 60) % 60, s % 60, Math.max(0, posMs) % 1000);
    }

    // ---------------- subtitles ----------------

    private static final String[] SUB_EXT = {"srt", "vtt", "ass", "ssa", "ttml"};

    /** a subtitle file with the same name next to the video (movie.mp4 + movie.srt), or null */
    static File findSubtitle(File video) {
        try {
            String n = video.getName();
            int dot = n.lastIndexOf('.');
            String base = dot > 0 ? n.substring(0, dot) : n;
            File dir = video.getParentFile();
            if (dir == null) return null;
            for (String e : SUB_EXT) {
                File f = new File(dir, base + "." + e);
                if (f.isFile() && f.length() > 0) return f;
            }
            File[] all = dir.listFiles();   // "movie.en.srt", "movie.Hindi.srt" ...
            if (all != null) {
                String low = base.toLowerCase(Locale.ROOT) + ".";
                for (File f : all) {
                    String fn = f.getName().toLowerCase(Locale.ROOT);
                    if (!fn.startsWith(low) || !f.isFile() || f.length() == 0) continue;
                    for (String e : SUB_EXT) if (fn.endsWith("." + e)) return f;
                }
            }
        } catch (Throwable t) { Utils.log(t); }
        return null;
    }

    static String subMime(String fileName) {
        String n = fileName.toLowerCase(Locale.ROOT);
        if (n.endsWith(".vtt")) return androidx.media3.common.MimeTypes.TEXT_VTT;
        if (n.endsWith(".ass") || n.endsWith(".ssa")) return androidx.media3.common.MimeTypes.TEXT_SSA;
        if (n.endsWith(".ttml")) return androidx.media3.common.MimeTypes.APPLICATION_TTML;
        return androidx.media3.common.MimeTypes.APPLICATION_SUBRIP;
    }

    // ---------------- continue where you stopped ----------------

    private static SharedPreferences sp(Context c) { return c.getSharedPreferences("video_resume", Context.MODE_PRIVATE); }
    private static String key(File f) { return f.getPath().hashCode() + "_" + f.length(); }

    static long loadPos(Context c, File f) {
        try { return sp(c).getLong(key(f), 0L); } catch (Throwable t) { return 0L; }
    }

    /** remembers the position; nothing is kept for the first 5 s or the last 5 s of a video (= "watched") */
    static void savePos(Context c, File f, long pos, long dur) {
        if (dur <= 0 || pos < 0) return;
        try {
            SharedPreferences p = sp(c);
            SharedPreferences.Editor e = p.edit();
            if (pos < 5000 || pos > dur - 5000) e.remove(key(f));
            else {
                if (p.getAll().size() > 400) e.clear();   // never grows without end
                e.putLong(key(f), pos);
            }
            e.apply();
        } catch (Throwable t) { Utils.log(t); }
    }
}
