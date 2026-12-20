package com.fm.files;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import com.google.android.material.color.DynamicColors;

public class FilesApp extends Application {
    /** +1 every time the app comes back to the front from Recents / the home screen. A screen that sees a different number than at its last listing was "away": it does not reload only because time passed (no refresh, no jump) */
    static volatile int bgEpoch;
    private int startedCount;   // screens of this app that are started (main thread only): 0 -> 1 = the app came back to the front

    /** asks for the display mode with the highest refresh rate at the CURRENT resolution (many phones keep apps at 60 Hz otherwise) */
    static void maxRefresh(Activity a) {
        try {
            android.view.Window w = a.getWindow();
            android.view.Display d = android.os.Build.VERSION.SDK_INT >= 30 ? a.getDisplay() : a.getWindowManager().getDefaultDisplay();
            if (w == null || d == null) return;
            android.view.Display.Mode cur = d.getMode(), best = cur;
            for (android.view.Display.Mode m : d.getSupportedModes()) {
                if (m.getPhysicalWidth() == cur.getPhysicalWidth() && m.getPhysicalHeight() == cur.getPhysicalHeight()
                        && m.getRefreshRate() > best.getRefreshRate()) best = m;
            }
            android.view.WindowManager.LayoutParams lp = w.getAttributes();
            if (lp.preferredDisplayModeId == best.getModeId()) return;
            lp.preferredDisplayModeId = best.getModeId();
            w.setAttributes(lp);
        } catch (Throwable t) { Utils.log(t); }
    }

    /**
     * Pictures load fast and scroll smooth: a big picture cache is kept, so a thumbnail that was made once is never decoded again.
     *   disk cache   250 MB (default 250 MB too, but pinned here so it stays) - the app's cache may grow to ~200+ MB, that is the point
     *   memory cache 6 screens of thumbnails (Glide's default is 2) and 4 screens of reusable bitmaps (no allocation / GC hiccups while scrolling);
     *                Glide still limits both by the phone's memory class and trims them by itself when the phone needs RAM
     */
    static void initGlide(android.content.Context c) {
        try {
            com.bumptech.glide.load.engine.cache.MemorySizeCalculator calc = new com.bumptech.glide.load.engine.cache.MemorySizeCalculator.Builder(c)
                    .setMemoryCacheScreens(6f)
                    .setBitmapPoolScreens(4f)
                    .build();
            com.bumptech.glide.Glide.init(c, new com.bumptech.glide.GlideBuilder()
                    .setMemorySizeCalculator(calc)
                    .setDiskCache(new com.bumptech.glide.load.engine.cache.InternalCacheDiskCacheFactory(c,
                            com.bumptech.glide.load.engine.cache.DiskCache.Factory.DEFAULT_DISK_CACHE_DIR, 250L * 1024 * 1024)));
        } catch (Throwable t) { Utils.log(t); }
    }

    @Override public void onCreate() {
        super.onCreate();
        initGlide(this);   // first of all: nothing may touch Glide before its cache sizes are set
        SafeCrypt.init(this);   // where the Safe folder is (no disk access)
        Utils.ioLow(() -> SafeCrypt.wipeCache(this, 0));   // decrypted copies of an earlier run are removed
        FileItem.appCtx = this;   // (rows of Search work out their "size • ago" text lazily)
        CrashLog.install(this);   // an error is saved to Downloads/FileManager_crash_log.txt
        Utils.loadTagDefs(this);
        Utils.ioLow(() -> FileItem.loadCounts(this));   // remembered folder counts (low priority: the first screen is being built)
        Utils.ioLow(() -> { for (String n : new String[]{"tiny_v1.bin", "tiny_v1.bin.tmp", "thumb_done_v1.txt", "video_len_v1.txt"}) { try { new java.io.File(getCacheDir(), n).delete(); } catch (Throwable ignored) { } } });   // leftovers of the old thumbnail maker / blur / length files
        BrowserActivity.loadSnaps(this);   // saved Images / Videos lists back into memory (the first card tap after the app starts has no loading)
        VideoDur.init(this);   // (only remembers the context: video lengths come from MediaStore when a tile asks for them)
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> { try { if (Utils.hasAccess(this)) FileIndex.ensure(this, false); } catch (Throwable t) { Utils.log(t); } }, 1200);   // the saved file list loads once the first screen is up (it used to load at process start, beside the screen being built)
        FileIndex.addListener(() -> SearchActivity.warm());   // Search's sorted lists are made ahead (quietly, a few seconds later)
        Profile.folderThemed = Profile.themedFolder(this);
        FolderIcons.load(this);   // Settings > Folder icons (colourful folders by name)
        Profile.applyNight(this);   // theme chosen on the profile page (System / Dark / Light)
        Utils.ioLow(() -> Profile.watch(this));   // same profile as QuickChat, both ways - in the background, the app opens without waiting for it
        final java.util.Map<Activity, Integer> seen = new java.util.WeakHashMap<>();
        // "Extracted" bar queued by a screen that closed itself (zip viewer): show it on the screen underneath
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(Activity a) {
                BubbleService.retheme(a);   // floating files: dark / light changed in the app
                maxRefresh(a);
                Immersive.apply(a);   // horizontal: no status bar / navigation buttons (Settings)
                ZipPrompt.showPending(a);
                Integer v = seen.get(a);
                if (v != null && v != Profile.uiVersion) {
                    // Dynamic color was switched: every open screen takes the new colours. The Settings pages are not rebuilt (they follow their own switches and
                    // rebuild themselves when the colour changes), so coming back from Folder icons shows the same page, not a refreshed one.
                    if (a instanceof ProfileActivity || a instanceof ProfileEditActivity || a instanceof FolderIconsActivity) seen.put(a, Profile.uiVersion);
                    else a.recreate();
                }
            }
            // Material You / dynamic color (can be switched off on the profile page); must run before the screen is built
            @Override public void onActivityPreCreated(Activity a, Bundle b) {
                if (Profile.dynamic(a)) DynamicColors.applyToActivityIfAvailable(a);
                seen.put(a, Profile.uiVersion);
            }
            @Override public void onActivityCreated(Activity a, Bundle b) {
                maxRefresh(a);   // the screen runs at its highest refresh rate (90 / 120 Hz) from the first frame
                if (!(a instanceof MediaViewerActivity)) {   // remembers the tapped thumbnail: the viewer zooms open from it
                    final android.view.Window.Callback inner = a.getWindow().getCallback();
                    if (inner != null) a.getWindow().setCallback(new androidx.appcompat.view.WindowCallbackWrapper(inner) {
                        @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) {
                            Utils.userTouched();   // warm-ups pause while the screen is in use (Home included)
                            ZoomFrom.down(e); return super.dispatchTouchEvent(e);
                        }
                        // dialogs, sheets and the keyboard take the focus away and bring the bars back: hide them again when the screen has the focus
                        @Override public void onWindowFocusChanged(boolean hasFocus) {
                            super.onWindowFocusChanged(hasFocus);
                            if (hasFocus) Immersive.apply(a);
                        }
                    });
                }
                if (Profile.secure(a)) a.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);   // Settings > Privacy
            }
            @Override public void onActivityPostCreated(Activity a, Bundle b) {
                EdgeFix.install(a);
                a.getWindow().getDecorView().setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);   // no Google account / Gmail sign-in suggestion when pasting into a name box
            }   // Android 15+: windows are edge-to-edge for apps that target 35+
            @Override public void onActivityStarted(Activity a) { if (startedCount++ == 0) { bgEpoch++; BrowserActivity.staleLists(); } }   // the app came back from the background: files may have changed meanwhile (camera, other apps) - the next screen checks its list quietly instead of trusting the one from before
            @Override public void onActivityPaused(Activity a) { }
            @Override public void onActivityStopped(Activity a) { if (startedCount > 0) startedCount--; }
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
            @Override public void onActivityDestroyed(Activity a) { }
        });
    }
}
