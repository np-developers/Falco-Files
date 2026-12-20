package com.fm.files;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.graphics.ColorUtils;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Folder icons that match what the folder is for (Download, Music, WhatsApp ...). Nothing new is drawn: the app's themed folder (ic_ft_folder_themed,
 * the theme colour a little darker) gets the app's own outline icon in the middle, always at the same size. The folder named exactly "QuickChat"
 * gets the QuickChat icon (the folder and its colours are the same as every other folder) ("quickchat" / "Quickchat" are normal folders).
 * Settings > Files and folders > Folder icons switches it all and every folder type on / off.
 * The values are kept in memory (loaded once in FilesApp) so binding a row never reads the preferences.
 */
final class FolderIcons {
    private FolderIcons() { }

    static final class Kind {
        final String key, label, sub; final int glyph;
        final float x0, y0, x1, y1;   // where the picture really is inside its own square (so every symbol can be given the same size)
        final String[] names, prefixes, exact;   // names / prefixes: any letter case; exact: this spelling only
        Kind(String key, String label, String sub, int glyph, float x0, float y0, float x1, float y1, String[] names, String[] prefixes, String[] exact) {
            this.key = key; this.label = label; this.sub = sub; this.glyph = glyph; this.x0 = x0; this.y0 = y0; this.x1 = x1; this.y1 = y1;
            this.names = names; this.prefixes = prefixes; this.exact = exact;
        }
        boolean special() { return exact.length > 0; }
    }

    /** the folder types, in the order of the Settings page */
    static final Kind[] KINDS = {
        new Kind("download", "Download", "Download, Downloads", R.drawable.ic_download, 0.167f, 0.167f, 0.833f, 0.833f, new String[]{"download", "downloads"}, new String[]{}, new String[]{}),
        new Kind("documents", "Documents", "Documents, Docs", R.drawable.ic_document, 0.167f, 0.083f, 0.833f, 0.917f, new String[]{"documents", "document", "docs"}, new String[]{}, new String[]{}),
        new Kind("pictures", "Pictures", "Pictures, Camera, DCIM, Photos", R.drawable.ic_image, 0.125f, 0.125f, 0.875f, 0.875f, new String[]{"pictures", "images", "photos", "dcim", "camera", "wallpapers"}, new String[]{}, new String[]{}),
        new Kind("screenshots", "Screenshots", "Screenshots", R.drawable.ic_screenshot, 0.125f, 0.125f, 0.875f, 0.875f, new String[]{"screenshots", "screenshot"}, new String[]{}, new String[]{}),
        new Kind("movies", "Movies", "Movies, Videos", R.drawable.ic_video, 0.083f, 0.167f, 0.917f, 0.833f, new String[]{"movies", "videos", "video"}, new String[]{}, new String[]{}),
        new Kind("music", "Music", "Music, Songs, Audio", R.drawable.ic_audio, 0.25f, 0.125f, 0.75f, 0.875f, new String[]{"music", "songs", "audio"}, new String[]{}, new String[]{}),
        new Kind("apps", "Apps", "Apps, APKs", R.drawable.ic_category, 0.125f, 0.125f, 0.875f, 0.875f, new String[]{"apps", "apks", "applications"}, new String[]{}, new String[]{}),
        new Kind("whatsapp", "WhatsApp", "WhatsApp, WhatsApp Business", R.drawable.ic_whatsapp, 0.002f, 0.0f, 0.998f, 1.0f, new String[]{}, new String[]{"whatsapp"}, new String[]{}),
        new Kind("quickchat", "QuickChat", "Only the exact name QuickChat", R.drawable.ic_quickchat, 0.04f, 0.05f, 0.96f, 0.95f, new String[]{}, new String[]{}, new String[]{"QuickChat"}),
    };

    /**
     * The symbol is "inlaid" in the folder: filled with the folder's own colour mixed with white (TOP_W at the top, BOTTOM_W at the bottom, 0 = folder colour,
     * 1 = white), so it is the same colour family and looks part of the folder. A very thin light edge under it and a very thin dark edge above it make it
     * look carved in. No shadow behind it, no extra shape.
     */
    private static final float TOP_W = 0.80f, BOTTOM_W = 0.52f;
    private static final float EDGE = 1f / 192f;   // thickness of the carved edge, as a part of the folder's width (about 1 unit of the 192 wide artwork)
    private static final int EDGE_LIGHT = 0x5CFFFFFF, EDGE_DARK = 0x3D000000;

    // ---------------- settings (kept in memory) ----------------
    static final String K_ON = "fi_on", K_KIND = "fi_k_";   // K_KIND + type key = that folder type is on (default on)
    private static final String K_TIP_DONE = "fi_tip_done", K_TIP_N = "fi_tip_n";
    private static final int TIP_SHOWS = 3;   // the Tip is shown on the first 3 visits to Device storage at most

    private static volatile boolean master = true;
    private static volatile Set<String> off = new HashSet<>();
    private static final Map<String, Kind> BY_NAME = new HashMap<>(), BY_EXACT = new HashMap<>();
    static {
        for (Kind k : KINDS) {
            for (String n : k.names) BY_NAME.put(n, k);
            for (String n : k.exact) BY_EXACT.put(n, k);
        }
    }

    private static SharedPreferences sp(Context c) { return Utils.prefs(c); }

    /** reads the saved choices into memory (FilesApp, once) */
    static void load(Context c) {
        SharedPreferences p = sp(c);
        master = p.getBoolean(K_ON, true);
        Set<String> o = new HashSet<>();
        for (Kind k : KINDS) if (!p.getBoolean(K_KIND + k.key, true)) o.add(k.key);
        off = o;
    }

    static boolean enabled() { return master; }
    static boolean kindOn(Kind k) { return !off.contains(k.key); }

    static void setEnabled(Context c, boolean v) { sp(c).edit().putBoolean(K_ON, v).apply(); master = v; Profile.uiVersion++; }
    static void setKind(Context c, Kind k, boolean v) {
        sp(c).edit().putBoolean(K_KIND + k.key, v).apply();
        Set<String> o = new HashSet<>(off);
        if (v) o.remove(k.key); else o.add(k.key);
        off = o;
        Profile.uiVersion++;
    }
    /** everything back to the defaults (all on) */
    static void reset(Context c) {
        SharedPreferences.Editor e = sp(c).edit().remove(K_ON);
        for (Kind k : KINDS) e.remove(K_KIND + k.key);
        e.apply();
        load(c);
        Profile.uiVersion++;
    }

    static String summary() { return master ? "On" : "Off"; }

    // ---------------- which picture a folder gets ----------------
    static Kind kindOf(String name) {
        if (name == null || name.isEmpty()) return null;
        Kind k = BY_EXACT.get(name);   // "QuickChat" only - not "quickchat", not "Quickchat"
        if (k != null) return k;
        String n = name.toLowerCase(Locale.ROOT).trim();
        k = BY_NAME.get(n);
        if (k != null) return k;
        for (Kind x : KINDS) for (String p : x.prefixes) if (n.startsWith(p)) return x;
        return null;
    }

    /** the type of this folder, null = no special icon (the normal folder icon is used) */
    static Kind kind(FileItem it) {
        if (!master) return null;
        if (it == null || !it.dir || it.pkg != null || it.header != null || it.moreKey != null) return null;
        Kind k = kindOf(it.name != null ? it.name : it.file != null ? it.file.getName() : null);
        if (k == null || off.contains(k.key)) return null;
        if (it.file != null && !isMainFolder(it.file)) return null;   // a folder the person made with the same name somewhere inside another folder is a normal folder
        return k;
    }

    private static final java.util.regex.Pattern ROOT = java.util.regex.Pattern.compile("^(/storage/emulated/\\d+|/storage/[^/]+|/sdcard|/mnt/sdcard)$");
    private static final java.util.regex.Pattern KNOWN_SUB = java.util.regex.Pattern.compile(
        "^(/storage/emulated/\\d+|/storage/[^/]+|/sdcard)/((Pictures|DCIM)/(Screenshots|Camera)|Android/media/com\\.whatsapp(\\.w4b)?/WhatsApp( Business)?)$", java.util.regex.Pattern.CASE_INSENSITIVE);

    /** only the real main folders get a symbol: those directly in the storage root (Download, Music, QuickChat ...), and the few system ones one level deeper (Pictures/Screenshots, DCIM/Camera, WhatsApp) */
    static boolean isMainFolder(java.io.File f) {
        java.io.File p = f.getParentFile();
        if (p == null) return false;
        String pp = p.getPath();
        return ROOT.matcher(pp).matches() || KNOWN_SUB.matcher(f.getPath()).matches();
    }

    // ---------------- the picture ----------------
    private static final float W = 192f, H = 180f;                 // the folder artwork's own size
    private static final float CX = 96f / W, CY = 116f / H, SIZE = 52f / W;   // middle of its front panel, and the one size every symbol gets (as a part of the width)

    /** the themed folder with the symbol of that type in the middle */
    static Drawable drawable(Context c, Kind k) {
        Drawable base = AppCompatResources.getDrawable(c, R.drawable.ic_ft_folder_themed);
        Drawable g = AppCompatResources.getDrawable(c, k.glyph);
        if (base == null || g == null) return base;
        TypedValue tv = new TypedValue();
        int primary = c.getTheme().resolveAttribute(androidx.appcompat.R.attr.colorPrimary, tv, true) ? tv.data : 0xFF6750A4;
        return new FolderDrawable(base.mutate(), g.mutate(), k, ColorUtils.blendARGB(primary, 0xFFFFFFFF, TOP_W), ColorUtils.blendARGB(primary, 0xFFFFFFFF, BOTTOM_W));
    }

    /** 0..1: how much of the symbol shows on a folder made by drawable() (0 = plain folder). Used to fade the symbols in / out. */
    static void setGlyph(Drawable d, float f) { if (d instanceof FolderDrawable) ((FolderDrawable) d).setGlyph(f); }

    /** the themed folder + the symbol inlaid in it (folder colour mixed with white, thin carved edge) */
    private static final class FolderDrawable extends Drawable {
        private final Drawable base, glyph; private final Kind k; private final int top, bottom;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint light = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG), dark = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private Bitmap mask; private int gl, gt, alpha = 255; private float edge, gf = 1f;   // gf: how much of the symbol shows
        FolderDrawable(Drawable base, Drawable glyph, Kind k, int top, int bottom) {
            this.base = base; this.glyph = glyph; this.k = k; this.top = top; this.bottom = bottom;
            glyph.setTint(0xFFFFFFFF);
            light.setColor(EDGE_LIGHT); dark.setColor(EDGE_DARK);
        }
        @Override public int getIntrinsicWidth() { return base.getIntrinsicWidth(); }
        @Override public int getIntrinsicHeight() { return base.getIntrinsicHeight(); }
        @Override protected void onBoundsChange(Rect b) {
            base.setBounds(b);
            float w = b.width(), h = b.height();
            float cw = k.x1 - k.x0, ch = k.y1 - k.y0;
            float side = SIZE * w / Math.max(cw, ch);   // the picture's longer side becomes SIZE of the folder's width
            float cx = b.left + w * CX, cy = b.top + h * CY;
            float l = cx - side * (k.x0 + k.x1) / 2f, t = cy - side * (k.y0 + k.y1) / 2f;
            gl = Math.round(l); gt = Math.round(t); edge = EDGE * w;
            int s = Math.max(1, Math.round(side));
            glyph.setBounds(0, 0, s, s);
            if (mask != null) mask.recycle();
            Bitmap bm = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
            glyph.draw(new Canvas(bm));
            mask = bm.extractAlpha();   // only the shape of the symbol; it is coloured when drawn
            bm.recycle();
            paint.setShader(new LinearGradient(0, s * k.y0, 0, s * k.y1, top, bottom, Shader.TileMode.CLAMP));
        }
        @Override public void draw(Canvas c) {
            base.draw(c);
            if (mask == null || gf <= 0f) return;
            int a = Math.round(alpha * gf);
            paint.setAlpha(a); light.setAlpha(a * 0x5C / 255); dark.setAlpha(a * 0x3D / 255);
            c.save(); c.translate(gl, gt);
            c.drawBitmap(mask, 0, edge * 1.1f, light);    // light edge a little lower ...
            c.drawBitmap(mask, 0, -edge * 0.9f, dark);    // ... dark edge a little higher = carved into the folder
            c.drawBitmap(mask, 0, 0, paint);              // the symbol itself covers the middle of both
            c.restore();
        }
        void setGlyph(float f) { gf = Math.max(0f, Math.min(1f, f)); invalidateSelf(); }
        @Override public void setAlpha(int a) { alpha = a; base.setAlpha(a); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter f) { base.setColorFilter(f); paint.setColorFilter(f); light.setColorFilter(f); dark.setColorFilter(f); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    // ---------------- the first-time Tip on Device storage ----------------
    /** counted = this screen already counted its own showing */
    static boolean tipWanted(Context c, boolean counted) {
        SharedPreferences p = sp(c);
        return !p.getBoolean(K_TIP_DONE, false) && (counted || p.getInt(K_TIP_N, 0) < TIP_SHOWS);
    }
    static void tipShown(Context c) { SharedPreferences p = sp(c); p.edit().putInt(K_TIP_N, p.getInt(K_TIP_N, 0) + 1).apply(); }
    static void tipDone(Context c) { sp(c).edit().putBoolean(K_TIP_DONE, true).apply(); }
}
