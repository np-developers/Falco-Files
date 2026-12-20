package com.fm.files;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.CornerPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.media.MediaMetadataRetriever;
import androidx.appcompat.content.res.AppCompatResources;
import com.google.android.material.color.MaterialColors;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import org.json.JSONObject;

/**
 * Home-screen shortcuts of a file / folder: the settings of every shortcut (name, shape, background, size, icon),
 * the icon drawing and the pin / update calls. Settings live in the "fm" preferences (key sc_cfgs).
 */
final class ShortcutStore {
    private ShortcutStore() { }

    static final String ACT_OPEN = "com.fm.files.action.OPEN_SHORTCUT";
    static final String[] SHAPE_NAMES = {"None", "Circle", "Squircle", "Rounded", "Square", "Teardrop", "Hexagon", "Flower"};
    static final int SHAPE_NONE = 0;
    static final int MODE_DEFAULT = 0, MODE_THUMB = 1, MODE_IMAGE = 2;
    static final int SIZE_MIN = 40, SIZE_MAX = 130, SIZE_DEF = 100;
    /** the drawing is an adaptive-icon bitmap: 108 dp canvas (x4), the launcher shows the middle 72 dp; 66 dp is the normal icon size */
    private static final int CANVAS = 432;
    /** icon box at "100 %": fills the whole part the launcher shows (72 dp = 288 px), like a normal app icon */
    private static final float BOX = 288f;

    static final class Cfg {
        String id, path, name = "", img;
        boolean dir, showName = true, bgTheme;
        int shape = SHAPE_NONE, bg = 0, size = SIZE_DEF, mode = MODE_DEFAULT;   // bg 0 = no background
        long created;

        JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("id", id).put("path", path).put("name", name).put("dir", dir).put("show", showName)
                    .put("shape", shape).put("bg", bg).put("bgt", bgTheme).put("size", size).put("mode", mode).put("t", created);
            if (img != null) o.put("img", img);
            return o;
        }
        static Cfg fromJson(JSONObject o) {
            Cfg c = new Cfg();
            c.id = o.optString("id"); c.path = o.optString("path"); c.name = o.optString("name"); c.dir = o.optBoolean("dir");
            c.showName = o.optBoolean("show", true); c.shape = o.optInt("shape"); c.bg = o.optInt("bg"); c.bgTheme = o.optBoolean("bgt");
            c.size = o.optInt("size", SIZE_DEF); c.mode = o.optInt("mode"); c.created = o.optLong("t");
            c.img = o.has("img") ? o.optString("img") : null;
            return c;
        }
        String label() {
            String n = name == null ? "" : name.trim();
            return n.isEmpty() ? new File(path).getName() : n;
        }
    }

    // ---------------- saved settings ----------------
    private static SharedPreferences sp(Context c) { return Utils.prefs(c); }

    static synchronized List<Cfg> loadAll(Context c) {
        List<Cfg> l = new ArrayList<>();
        try {
            JSONObject all = new JSONObject(sp(c).getString("sc_cfgs", "{}"));
            for (Iterator<String> it = all.keys(); it.hasNext(); ) l.add(Cfg.fromJson(all.getJSONObject(it.next())));
        } catch (Exception e) { Utils.log(e); }
        return l;
    }

    static synchronized void save(Context c, Cfg cfg) {
        try {
            JSONObject all = new JSONObject(sp(c).getString("sc_cfgs", "{}"));
            all.put(cfg.id, cfg.toJson());
            sp(c).edit().putString("sc_cfgs", all.toString()).apply();
        } catch (Exception e) { Utils.log(e); }
    }

    private static synchronized void remove(Context c, String id) {
        try {
            JSONObject all = new JSONObject(sp(c).getString("sc_cfgs", "{}"));
            all.remove(id);
            sp(c).edit().putString("sc_cfgs", all.toString()).apply();
            new File(iconDir(c), id + ".png").delete();
        } catch (Exception e) { Utils.log(e); }
    }

    static Cfg create(File target) {
        Cfg c = new Cfg();
        c.id = "sc_" + System.currentTimeMillis();
        c.path = target.getAbsolutePath(); c.dir = target.isDirectory(); c.name = target.getName(); c.created = System.currentTimeMillis();
        return c;
    }

    // ---------------- custom icon image (a private copy: the original may move or be deleted) ----------------
    private static File iconDir(Context c) { File d = new File(c.getFilesDir(), "sc_icons"); d.mkdirs(); return d; }

    static File imageFile(Context c, Cfg cfg) { return cfg.img == null ? null : new File(iconDir(c), cfg.img); }

    /** copies the picked picture (max 768 px) into the app's own folder; returns the saved file name or null */
    static String copyImage(Context c, File src, String id) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(src.getPath(), o);
            int s = 1;
            while (o.outWidth / (s * 2) >= 768 || o.outHeight / (s * 2) >= 768) s *= 2;
            o = new BitmapFactory.Options(); o.inSampleSize = s;
            Bitmap b = BitmapFactory.decodeFile(src.getPath(), o);
            if (b == null && src.getName().toLowerCase().endsWith(".svg")) b = SvgLoader.render(src, 768);
            if (b == null) return null;
            String name = id + ".png";
            try (FileOutputStream out = new FileOutputStream(new File(iconDir(c), name))) { b.compress(Bitmap.CompressFormat.PNG, 100, out); }
            return name;
        } catch (Throwable t) { Utils.log(t); return null; }
    }

    /** same, for a picture chosen in the system gallery (content Uri) */
    static String copyImage(Context c, android.net.Uri src, String id) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (java.io.InputStream in = c.getContentResolver().openInputStream(src)) { BitmapFactory.decodeStream(in, null, o); }
            int s = 1;
            while (o.outWidth / (s * 2) >= 768 || o.outHeight / (s * 2) >= 768) s *= 2;
            o = new BitmapFactory.Options(); o.inSampleSize = s;
            Bitmap b;
            try (java.io.InputStream in = c.getContentResolver().openInputStream(src)) { b = BitmapFactory.decodeStream(in, null, o); }
            if (b == null) return null;
            String name = id + ".png";
            try (FileOutputStream out = new FileOutputStream(new File(iconDir(c), name))) { b.compress(Bitmap.CompressFormat.PNG, 100, out); }
            return name;
        } catch (Throwable t) { Utils.log(t); return null; }
    }

    // ---------------- the picture inside the icon ----------------
    /** thumbnail / custom picture of this shortcut, null for the default file / folder icon (or when it can't be read) */
    static Bitmap loadContent(Context c, Cfg cfg) {
        try {
            if (cfg.mode == MODE_IMAGE) {
                File f = imageFile(c, cfg);
                return f != null && f.exists() ? BitmapFactory.decodeFile(f.getPath()) : null;
            }
            if (cfg.mode == MODE_THUMB && !cfg.dir) {
                File f = new File(cfg.path);
                if (Utils.isImage(f.getName())) {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    BitmapFactory.decodeFile(f.getPath(), o);
                    int s = 1;
                    while (o.outWidth / (s * 2) >= 768 || o.outHeight / (s * 2) >= 768) s *= 2;
                    o = new BitmapFactory.Options(); o.inSampleSize = s;
                    Bitmap b = BitmapFactory.decodeFile(f.getPath(), o);
                    if (b == null && f.getName().toLowerCase().endsWith(".svg")) b = SvgLoader.render(f, 768);
                    return b;
                }
                if (Utils.isVideo(f.getName())) {
                    MediaMetadataRetriever r = new MediaMetadataRetriever();
                    try { r.setDataSource(f.getPath()); return r.getFrameAtTime(0); }
                    finally { try { r.release(); } catch (Throwable ignored) { } }
                }
            }
        } catch (Throwable t) { Utils.log(t); }
        return null;
    }

    /** the standard icon of this file type / folder (the folder one follows Settings > Themed folder icon) */
    private static Drawable glyph(Context c, Cfg cfg) {
        FileItem it = new FileItem();
        it.name = new File(cfg.path).getName(); it.dir = cfg.dir;
        Drawable d = AppCompatResources.getDrawable(c, FileAdapter.typeStyle(it)[0]);
        return d == null ? null : d.mutate();
    }

    // ---------------- shapes ----------------
    static Path shapePath(int shape, RectF r) {
        Path p = new Path();
        float cx = r.centerX(), cy = r.centerY(), a = r.width() / 2f, b = r.height() / 2f;
        switch (shape) {
            case 1: p.addOval(r, Path.Direction.CW); break;
            case 2: {   // squircle (super-ellipse)
                int n = 96;
                for (int i = 0; i <= n; i++) {
                    double t = 2 * Math.PI * i / n, co = Math.cos(t), si = Math.sin(t);
                    float x = (float) (cx + a * Math.signum(co) * Math.pow(Math.abs(co), 0.5));
                    float y = (float) (cy + b * Math.signum(si) * Math.pow(Math.abs(si), 0.5));
                    if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
                }
                p.close(); break;
            }
            case 3: p.addRoundRect(r, r.width() * 0.22f, r.height() * 0.22f, Path.Direction.CW); break;
            case 4: p.addRoundRect(r, r.width() * 0.05f, r.height() * 0.05f, Path.Direction.CW); break;
            case 5: {   // teardrop: three round corners, one nearly sharp
                float big = r.width() / 2f, sm = r.width() * 0.08f;
                p.addRoundRect(r, new float[]{big, big, big, big, big, big, sm, sm}, Path.Direction.CW); break;
            }
            case 6: {   // hexagon with soft corners
                Path h = new Path();
                for (int i = 0; i < 6; i++) {
                    double t = Math.toRadians(-90 + 60 * i);
                    float x = (float) (cx + a * Math.cos(t)), y = (float) (cy + b * Math.sin(t));
                    if (i == 0) h.moveTo(x, y); else h.lineTo(x, y);
                }
                h.close();
                Paint pt = new Paint(); pt.setStyle(Paint.Style.FILL); pt.setPathEffect(new CornerPathEffect(a * 0.18f));
                pt.getFillPath(h, p);
                break;
            }
            case 7: {   // flower / cookie: 8 soft lobes
                int n = 180;
                for (int i = 0; i <= n; i++) {
                    double t = 2 * Math.PI * i / n, k = 0.92 + 0.08 * Math.cos(8 * t);
                    float x = (float) (cx + a * k * Math.cos(t)), y = (float) (cy + b * k * Math.sin(t));
                    if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
                }
                p.close(); break;
            }
            default: p.addRect(r, Path.Direction.CW);
        }
        return p;
    }

    static int bgColor(Context c, Cfg cfg) {
        if (cfg.bgTheme) return MaterialColors.getColor(c, com.google.android.material.R.attr.colorPrimaryContainer, 0xFFB6F2C8);
        return cfg.bg;
    }

    // ---------------- drawing ----------------
    /** the icon bitmap (adaptive-icon canvas). content = thumbnail / picture from loadContent, null = the standard file / folder icon */
    static Bitmap render(Context c, Cfg cfg, Bitmap content) {
        Bitmap out = Bitmap.createBitmap(CANVAS, CANVAS, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        float box = BOX * Math.max(SIZE_MIN, Math.min(SIZE_MAX, cfg.size)) / 100f;
        float mid = CANVAS / 2f;
        RectF r = new RectF(mid - box / 2f, mid - box / 2f, mid + box / 2f, mid + box / 2f);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        boolean picture = content != null && cfg.mode != MODE_DEFAULT;
        if (cfg.shape == SHAPE_NONE) {   // no shape, no background: only the icon itself
            if (picture) drawFit(cv, content, r, paint); else drawGlyph(c, cv, cfg, r);
            return out;
        }
        Path path = shapePath(cfg.shape, r);
        int bg = bgColor(c, cfg);
        if (bg != 0) { paint.setColor(bg); paint.setStyle(Paint.Style.FILL); cv.drawPath(path, paint); paint.reset(); paint.setAntiAlias(true); paint.setFilterBitmap(true); }
        if (picture) {
            cv.save(); cv.clipPath(path);
            drawFill(cv, content, r, paint);
            cv.restore();
        } else {   // standard icon sits inside the shape with some air around it
            float in = box * 0.18f;
            drawGlyph(c, cv, cfg, new RectF(r.left + in, r.top + in, r.right - in, r.bottom - in));
        }
        return out;
    }

    private static void drawGlyph(Context c, Canvas cv, Cfg cfg, RectF box) {
        Drawable d;
        try { d = glyph(c, cfg); } catch (Throwable t) { Utils.log(t); CrashLog.write(c, "ShortcutStore.glyph", t); return; }
        if (d == null) return;
        float iw = Math.max(1, d.getIntrinsicWidth()), ih = Math.max(1, d.getIntrinsicHeight());
        float s = Math.min(box.width() / iw, box.height() / ih);
        cv.save();
        cv.translate(box.centerX() - iw * s / 2f, box.centerY() - ih * s / 2f);
        cv.scale(s, s);
        d.setBounds(0, 0, (int) iw, (int) ih);
        d.draw(cv);
        cv.restore();
    }

    private static void drawFit(Canvas cv, Bitmap b, RectF box, Paint p) {
        float s = Math.min(box.width() / b.getWidth(), box.height() / b.getHeight());
        float w = b.getWidth() * s, h = b.getHeight() * s;
        cv.drawBitmap(b, null, new RectF(box.centerX() - w / 2f, box.centerY() - h / 2f, box.centerX() + w / 2f, box.centerY() + h / 2f), p);
    }

    private static void drawFill(Canvas cv, Bitmap b, RectF box, Paint p) {
        float s = Math.max(box.width() / b.getWidth(), box.height() / b.getHeight());
        float w = b.getWidth() * s, h = b.getHeight() * s;
        cv.drawBitmap(b, null, new RectF(box.centerX() - w / 2f, box.centerY() - h / 2f, box.centerX() + w / 2f, box.centerY() + h / 2f), p);
    }

    // ---------------- pin / update ----------------
    static ShortcutInfo info(Context c, Cfg cfg, Bitmap content) {
        Intent i = new Intent(ACT_OPEN).setClass(c.getApplicationContext(), ShortcutOpenActivity.class)
                .putExtra("path", cfg.path).putExtra("dir", cfg.dir);
        String label = cfg.showName ? cfg.label() : "\u00A0";   // the launcher always writes a label: "name off" = an invisible one
        return new ShortcutInfo.Builder(c.getApplicationContext(), cfg.id)
                .setShortLabel(label).setLongLabel(label)
                .setIcon(icon(c, cfg, content))
                .setIntent(i).build();
    }

    /** plain bitmap icon: the launcher gets exactly the pixels that render() draws (the middle 72 of 108 dp, the part an adaptive icon shows) */
    private static Icon icon(Context c, Cfg cfg, Bitmap content) {
        Bitmap full = render(c, cfg, content);
        int inset = Math.round(full.getWidth() * 18f / 108f);
        Bitmap shown = Bitmap.createBitmap(full, inset, inset, full.getWidth() - 2 * inset, full.getHeight() - 2 * inset);
        return Icon.createWithBitmap(shown);
    }

    static boolean supported(Context c) {
        ShortcutManager sm = c.getSystemService(ShortcutManager.class);
        return sm != null && sm.isRequestPinShortcutSupported();
    }

    /** asks the launcher to put the shortcut on the home screen (the phone shows its own "Add" box) */
    static boolean pin(Context c, Cfg cfg, Bitmap content) {
        try {
            ShortcutManager sm = c.getSystemService(ShortcutManager.class);
            if (sm == null || !sm.isRequestPinShortcutSupported()) return false;
            save(c, cfg);
            return sm.requestPinShortcut(info(c, cfg, content), null);
        } catch (Throwable t) { Utils.log(t); return false; }
    }

    // ---------------- widget (1x1, no launcher shadow or box) ----------------
    static synchronized Cfg find(Context c, String id) {
        for (Cfg cfg : loadAll(c)) if (id.equals(cfg.id)) return cfg;
        return null;
    }

    private static synchronized Set<String> widgetCfgIds(Context c) {
        Set<String> s = new HashSet<>();
        try {
            JSONObject m = new JSONObject(sp(c).getString("wg_map", "{}"));
            for (Iterator<String> it = m.keys(); it.hasNext(); ) s.add(m.optString(it.next()));
        } catch (Exception e) { Utils.log(e); }
        return s;
    }

    /** settings id of this widget: the one saved when it was added (the first update after "Add as widget" claims the pending one) */
    static synchronized String bindWidget(Context c, int widgetId) {
        try {
            JSONObject m = new JSONObject(sp(c).getString("wg_map", "{}"));
            String have = m.optString(String.valueOf(widgetId), "");
            if (!have.isEmpty()) return have;
            String pend = sp(c).getString("wg_pending", null);
            long t = sp(c).getLong("wg_pending_t", 0);
            if (pend == null || System.currentTimeMillis() - t > 10 * 60_000L) return null;
            m.put(String.valueOf(widgetId), pend);
            sp(c).edit().putString("wg_map", m.toString()).remove("wg_pending").apply();
            return pend;
        } catch (Exception e) { Utils.log(e); return null; }
    }

    static synchronized void unbindWidget(Context c, int widgetId) {
        try {
            JSONObject m = new JSONObject(sp(c).getString("wg_map", "{}"));
            String id = m.optString(String.valueOf(widgetId), "");
            m.remove(String.valueOf(widgetId));
            sp(c).edit().putString("wg_map", m.toString()).apply();
            if (!id.isEmpty()) remove(c, id);
        } catch (Exception e) { Utils.log(e); }
    }

    static boolean widgetSupported(Context c) {
        try {
            AppWidgetManager am = AppWidgetManager.getInstance(c);
            return am != null && am.isRequestPinAppWidgetSupported();
        } catch (Throwable t) { return false; }
    }

    /** asks the launcher to put a 1x1 widget with this icon on the home screen (own copy of the settings, so the shortcut can change or go) */
    static boolean pinWidget(Context c, Cfg cfg) {
        try {
            AppWidgetManager am = AppWidgetManager.getInstance(c);
            if (am == null || !am.isRequestPinAppWidgetSupported()) return false;
            Cfg w = Cfg.fromJson(cfg.toJson());
            w.id = "wg_" + System.currentTimeMillis(); w.created = System.currentTimeMillis();
            File src = imageFile(c, cfg);
            w.img = null;
            if (src != null && src.exists()) {
                File dst = new File(iconDir(c), w.id + ".png");
                try (java.io.InputStream in = new java.io.FileInputStream(src); FileOutputStream out = new FileOutputStream(dst)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                w.img = dst.getName();
            }
            save(c, w);
            sp(c).edit().putString("wg_pending", w.id).putLong("wg_pending_t", System.currentTimeMillis()).apply();
            return am.requestPinAppWidget(new ComponentName(c, FmWidget.class), null, null);
        } catch (Throwable t) { Utils.log(t); return false; }
    }

    // ---------------- keep default folder icons in step with the app theme ----------------
    private static String signature(Context c) { return Profile.folderThemed + ":" + Utils.primary(c) + ":" + Utils.isNight(c); }

    /** Settings > Themed folder icon was switched: every folder shortcut that uses the standard icon is redrawn at once */
    static void refreshAsync(final Activity a) {
        Utils.IO.execute(() -> {
            try { refresh(a); sp(a).edit().putString("sc_sig", signature(a)).apply(); }
            catch (Throwable t) { Utils.log(t); }
        });
    }

    /** a moment after the app is up: if the theme colour changed since the shortcuts were drawn, redraw them (does nothing without shortcuts) */
    static void syncAsync(final Activity a) {
        Utils.IO.execute(() -> {
            try {
                if (!sp(a).getString("sc_cfgs", "{}").contains("\"id\"")) return;
                String sig = signature(a);
                if (sig.equals(sp(a).getString("sc_sig", null))) return;
                refresh(a);
                sp(a).edit().putString("sc_sig", sig).apply();
            } catch (Throwable t) { Utils.log(t); }
        });
    }

    private static void refresh(Context c) {
        List<Cfg> all = loadAll(c);
        if (all.isEmpty()) return;
        try { FmWidget.updateAll(c); } catch (Throwable t) { Utils.log(t); }   // widgets follow the theme too
        ShortcutManager sm = c.getSystemService(ShortcutManager.class);
        if (sm == null) return;
        Set<String> pinned = new HashSet<>();
        for (ShortcutInfo s : sm.getPinnedShortcuts()) pinned.add(s.getId());
        List<ShortcutInfo> up = new ArrayList<>();
        long now = System.currentTimeMillis();
        Set<String> widgets = widgetCfgIds(c);
        for (Cfg cfg : all) {
            if (cfg.id.startsWith("wg_")) {   // a widget's settings: kept while the widget is on the home screen
                if (!widgets.contains(cfg.id) && now - cfg.created > 10 * 60_000L) remove(c, cfg.id);
                continue;
            }
            if (!pinned.contains(cfg.id)) { if (now - cfg.created > 10 * 60_000L) remove(c, cfg.id); continue; }   // removed from the home screen
            if (cfg.dir && cfg.mode == MODE_DEFAULT) up.add(info(c, cfg, null));   // only the standard folder icon follows the theme
        }
        if (!up.isEmpty()) sm.updateShortcuts(up);
    }
}
