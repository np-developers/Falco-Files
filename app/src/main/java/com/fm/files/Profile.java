package com.fm.files;

import android.content.ContentProviderClient;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import androidx.appcompat.app.AppCompatDelegate;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * My profile (name + photo). The same profile as QuickChat: when QuickChat is installed, every change made here is
 * sent to it and every change made there comes back here (QuickChat's ProfileProvider + a ContentObserver).
 * Without QuickChat the profile simply lives here, and is handed over the moment QuickChat appears.
 */
final class Profile {
    private Profile() { }

    static final String QC_AUTH = "com.quickchat.app.profile";
    static final Uri QC_URI = Uri.parse("content://" + QC_AUTH + "/profile");

    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    /** true while QuickChat (with its profile provider) answers: the profile is shared */
    static volatile boolean linked = false;
    /** bumped when the colour setup changes: open screens recreate themselves (see FilesApp) */
    static volatile int uiVersion = 0;

    private static SharedPreferences sp(Context c) { return Utils.prefs(c); }

    // ---------- the profile ----------
    static boolean hasCustomName(Context c) {
        String n = sp(c).getString("my_name", null);
        return n != null && !n.trim().isEmpty();
    }
    static String name(Context c) { return hasCustomName(c) ? sp(c).getString("my_name", "").trim() : Build.MODEL; }
    static File photoFile(Context c) { return new File(c.getApplicationContext().getFilesDir(), "profile.jpg"); }
    static boolean hasPhoto(Context c) { return photoFile(c).exists(); }
    /** changes whenever the photo changes (the avatar reloads its bitmap only then) */
    static long photoVersion(Context c) { return sp(c).getLong("photo_ver", 0); }
    private static void bumpPhoto(Context c) { sp(c).edit().putLong("photo_ver", System.nanoTime()).apply(); }

    // ---------- screens listen here ----------
    static void addListener(Runnable r) { if (!LISTENERS.contains(r)) LISTENERS.add(r); }
    static void removeListener(Runnable r) { LISTENERS.remove(r); }
    private static void fire() {
        MAIN.post(() -> { for (Runnable r : LISTENERS) r.run(); });
    }

    // ---------- QuickChat link ----------
    /** call once (Application): QuickChat changed the profile -> take it over */
    static void watch(final Context c) {
        final Context app = c.getApplicationContext();
        try {
            app.getContentResolver().registerContentObserver(QC_URI, true, new ContentObserver(MAIN) {
                @Override public void onChange(boolean selfChange) { sync(app); }
            });
        } catch (Exception ignored) { }
        sync(app);
    }

    private static boolean reachable(Context c) {
        try (ContentProviderClient cl = c.getContentResolver().acquireContentProviderClient(QC_AUTH)) {
            return cl != null;
        } catch (Exception e) { return false; }
    }

    private static Bundle call(Context c, String method, String arg, Bundle extras) {
        try { return c.getContentResolver().call(QC_URI, method, arg, extras); }
        catch (Exception e) { return null; }
    }

    /** QuickChat's current photo version, -1 when it has none (or does not answer) */
    private static long qcPhotoVersion(Context c) {
        try (Cursor q = c.getContentResolver().query(QC_URI, null, null, null, null)) {
            if (q != null && q.moveToFirst() && q.getInt(1) == 1) return q.getLong(2);
        } catch (Exception ignored) { }
        return -1;
    }

    /** Brings both sides to the same profile. QuickChat wins; what only exists here is handed over to it. */
    static void sync(Context c) {
        final Context app = c.getApplicationContext();
        IO.execute(() -> syncNow(app));
    }

    private static void syncNow(Context app) {
        boolean changed = false;
        try (Cursor q = app.getContentResolver().query(QC_URI, null, null, null, null)) {
            if (q == null || !q.moveToFirst()) { linked = false; return; }   // not installed / older QuickChat: stay local
            linked = true;
            String qName = q.getString(0);
            boolean qHas = q.getInt(1) == 1, qCustom = q.getInt(3) == 1;
            long qVer = q.getLong(2);
            SharedPreferences p = sp(app);

            // name: QuickChat's if it has one, else hand mine over
            if (qCustom) {
                if (!qName.equals(p.getString("my_name", null))) { p.edit().putString("my_name", qName).apply(); changed = true; }
            } else if (hasCustomName(app)) {
                call(app, "set_name", name(app), null);
            }

            // photo: QuickChat's if it has one; first contact with only a local photo -> hand it over; QuickChat removed it -> remove here
            long seen = p.getLong("qc_photo_ver", -1);
            if (qHas) {
                if (qVer != seen || !hasPhoto(app)) {
                    Bundle b = call(app, "get_photo", null, null);
                    byte[] jpg = b == null ? null : b.getByteArray("photo");
                    if (jpg != null && jpg.length > 0) {
                        try (FileOutputStream fo = new FileOutputStream(photoFile(app))) { fo.write(jpg); }
                        bumpPhoto(app);
                        p.edit().putLong("qc_photo_ver", qVer).apply();
                        changed = true;
                    }
                }
            } else if (hasPhoto(app) && seen == -1) {
                pushPhoto(app);
            } else if (hasPhoto(app)) {
                photoFile(app).delete();
                bumpPhoto(app);
                p.edit().putLong("qc_photo_ver", -1).apply();
                changed = true;
            }
        } catch (Exception ignored) { }
        if (changed) fire();
    }

    private static void pushPhoto(Context app) {
        try {
            byte[] jpg = java.nio.file.Files.readAllBytes(photoFile(app).toPath());
            Bundle ex = new Bundle();
            ex.putByteArray("photo", jpg);
            Bundle r = call(app, "set_photo", null, ex);
            if (r != null && r.getBoolean("ok")) sp(app).edit().putLong("qc_photo_ver", qcPhotoVersion(app)).apply();
        } catch (Exception ignored) { }
    }

    // ---------- changes made here ----------
    static final int NAME_MAX = 15;

    static void setName(Context c, String raw) {
        String t = raw == null ? "" : raw.trim();
        if (t.length() > NAME_MAX) t = t.substring(0, NAME_MAX).trim();   // a name is never longer than 15 characters
        final String n = t;
        final Context app = c.getApplicationContext();
        sp(app).edit().putString("my_name", n).apply();
        fire();
        IO.execute(() -> { if (reachable(app)) call(app, "set_name", n, null); });
    }

    static void removePhoto(Context c) {
        final Context app = c.getApplicationContext();
        photoFile(app).delete();
        bumpPhoto(app);
        fire();
        IO.execute(() -> {
            if (!reachable(app)) return;
            call(app, "remove_photo", null, null);
            sp(app).edit().putLong("qc_photo_ver", -1).apply();
        });
    }

    /** picked picture -> square 512 px JPEG (same as QuickChat), kept here and handed to QuickChat */
    static void setPhoto(Context c, final Uri src, final java.util.function.Consumer<Boolean> done) {
        final Context app = c.getApplicationContext();
        IO.execute(() -> {
            boolean ok = false;
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                try (InputStream in = app.getContentResolver().openInputStream(src)) { BitmapFactory.decodeStream(in, null, o); }
                int min = Math.min(o.outWidth, o.outHeight), sample = 1;
                while (min / (sample * 2) >= 512) sample *= 2;
                o = new BitmapFactory.Options();
                o.inSampleSize = sample;
                Bitmap bmp;
                try (InputStream in = app.getContentResolver().openInputStream(src)) { bmp = BitmapFactory.decodeStream(in, null, o); }
                int rot = 0;
                try (InputStream in = app.getContentResolver().openInputStream(src)) {
                    int ori = new android.media.ExifInterface(in).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1);
                    rot = ori == 6 ? 90 : ori == 3 ? 180 : ori == 8 ? 270 : 0;
                } catch (Exception ignored) { }
                if (bmp != null) {
                    int side = Math.min(bmp.getWidth(), bmp.getHeight());
                    android.graphics.Matrix m = new android.graphics.Matrix();
                    if (rot != 0) m.postRotate(rot);
                    Bitmap sq = Bitmap.createBitmap(bmp, (bmp.getWidth() - side) / 2, (bmp.getHeight() - side) / 2, side, side, m, true);
                    Bitmap out = Bitmap.createScaledBitmap(sq, 512, 512, true);
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    out.compress(Bitmap.CompressFormat.JPEG, 90, bo);
                    try (FileOutputStream fo = new FileOutputStream(photoFile(app))) { fo.write(bo.toByteArray()); }
                    bumpPhoto(app);
                    ok = true;
                    fire();
                    if (reachable(app)) pushPhoto(app);
                }
            } catch (Exception ignored) { }
            final boolean r = ok;
            if (done != null) MAIN.post(() -> done.accept(r));
        });
    }

    // ---------- look: theme + dynamic colour (same two settings as QuickChat) ----------
    static boolean dynamic(Context c) { return true; }   // dynamic colour is always on (there is no switch any more)
    static void setDynamic(Context c, boolean v) { sp(c).edit().putBoolean("dynamic", v).apply(); uiVersion++; }
    // ---------- light / dark switch without a visible rebuild: the old screen's picture fades out over the rebuilt one ----------
    private static android.graphics.Bitmap themeShot; private static long themeShotAt;
    static void grabShot(final android.app.Activity a, final Runnable then) {
        themeShot = null;
        try {
            android.view.View d = a.getWindow().getDecorView();
            final int w = d.getWidth(), h = d.getHeight();
            if (w <= 0 || h <= 0) { then.run(); return; }
            final android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
            // PixelCopy takes the picture the screen really shows (rounded avatar, cards, buttons, shadows); View.draw() into a canvas loses the round clipping
            android.view.PixelCopy.request(a.getWindow(), b, r -> {
                if (r == android.view.PixelCopy.SUCCESS) { themeShot = b; themeShotAt = android.os.SystemClock.uptimeMillis(); }
                then.run();
            }, new android.os.Handler(android.os.Looper.getMainLooper()));
        } catch (Throwable t) { themeShot = null; then.run(); }
    }
    static void dropShot() { themeShot = null; }
    static void playShot(final android.app.Activity a) {
        final android.graphics.Bitmap b = themeShot;
        if (b == null) return;
        themeShot = null;
        if (android.os.SystemClock.uptimeMillis() - themeShotAt > 2500 || !(a.getWindow().getDecorView() instanceof android.view.ViewGroup)) return;
        final android.view.ViewGroup decor = (android.view.ViewGroup) a.getWindow().getDecorView();
        final android.widget.ImageView iv = new android.widget.ImageView(a);
        iv.setImageBitmap(b); iv.setScaleType(android.widget.ImageView.ScaleType.FIT_XY); iv.setClickable(true);
        decor.addView(iv, new android.widget.FrameLayout.LayoutParams(-1, -1));
        iv.animate().alpha(0f).setStartDelay(40).setDuration(320).withEndAction(() -> decor.removeView(iv)).start();
    }

    /** 0 = system, 1 = dark, 2 = light */
    static int theme(Context c) { return sp(c).getInt("theme", DEF_THEME); }
    static void setTheme(Context c, int t) { sp(c).edit().putInt("theme", t).apply(); applyNight(c); }
    static void applyNight(Context c) {
        int t = theme(c);
        AppCompatDelegate.setDefaultNightMode(t == 1 ? AppCompatDelegate.MODE_NIGHT_YES
                : t == 2 ? AppCompatDelegate.MODE_NIGHT_NO : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }

    // ---------- default settings: these are the values a fresh install (and every update) uses until the user changes them.
    // A value is only ever stored when the user flips it; a stored value is never touched by updates, theme / dynamic-colour changes or screen rebuilds. ----------
    static final boolean DEF_DYNAMIC = true, DEF_SWIPE = true, DEF_COUNTS = true, DEF_THEMED_FOLDER = true,
            DEF_HAPTIC = false, DEF_HIDDEN = false, DEF_SECURE = false;   // everything else is OFF
    static final int DEF_NAV_STYLE = 0 /* capsule */, DEF_THEME = 0 /* system */;

    /** folder icon painted with the theme colours (Settings > Files and folders); kept in memory for the icon code */
    static volatile boolean folderThemed = DEF_THEMED_FOLDER;
    static boolean themedFolder(Context c) { return flag(c, "opt_folder_theme", DEF_THEMED_FOLDER); }
    static void setThemedFolder(Context c, boolean v) { setFlag(c, "opt_folder_theme", v); folderThemed = v; uiVersion++; }

    // ---------- customisation (Settings page) ----------
    static boolean flag(Context c, String k, boolean def) { return sp(c).getBoolean(k, def); }
    static void setFlag(Context c, String k, boolean v) { sp(c).edit().putBoolean(k, v).apply(); }
    /** bottom navigation: 0 = floating capsule, 1 = classic full-width bar */
    static int navStyle(Context c) { return sp(c).getInt("nav_style", DEF_NAV_STYLE); }
    static void setNavStyle(Context c, int s) { sp(c).edit().putInt("nav_style", s).apply(); }
    /** page shown at launch: 0 Files, 1 Recent, 2 Tags, 3 the page used last */
    static int startPage(Context c) { return sp(c).getInt("start_page", 0); }
    static void setStartPage(Context c, int p) { sp(c).edit().putInt("start_page", p).apply(); }
    static boolean swipe(Context c) { return flag(c, "opt_swipe", DEF_SWIPE); }
    static boolean haptics(Context c) { return flag(c, "opt_haptic", DEF_HAPTIC); }
    static boolean showHidden(Context c) { return flag(c, "opt_hidden", DEF_HIDDEN); }
    static boolean defaultGrid(Context c) { return false; }   // setting removed: folders always open as a list
    static boolean secure(Context c) { return flag(c, "opt_secure", DEF_SECURE); }
    /** Settings > Hide status bar in horizontal (default ON): status bar + navigation buttons are hidden while the phone is horizontal */
    static boolean hideStatusLand(Context c) { return flag(c, "opt_hide_status_land", true); }
    // ---------- media settings (Settings > Media settings) ----------
    /** videos start playing as soon as they open (default ON) */
    static boolean videoAutoplay(Context c) { return flag(c, "opt_video_autoplay", true); }
    /** videos play with sound (default OFF: they start muted; the sound button of the player still switches it) */
    static boolean videoSound(Context c) { return flag(c, "opt_video_sound", false); }
    /** a video continues from where it was stopped last time (default ON) */
    static boolean videoResume(Context c) { return flag(c, "opt_video_resume", true); }
    static boolean chipCounts(Context c) { return flag(c, "opt_counts", DEF_COUNTS); }
}
