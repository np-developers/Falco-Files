package com.fm.files;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.webkit.MimeTypeMap;
import com.google.android.material.color.MaterialColors;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import java.io.*;
import java.lang.reflect.Method;
import java.text.DateFormat;
import java.util.*;

public class Utils {
    public static final String[] DOC_EXT = {"pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv",
            "rtf", "odt", "ods", "odp", "odg", "epub", "zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "iso", "json", "xml", "html", "htm", "apk",
            "md", "log", "docm", "xlsm", "pptm", "dot", "dotx", "dotm", "xlt", "xltx", "xlsb", "pot", "potx", "pps", "ppsx",
            "pages", "numbers", "key", "tex", "tsv", "wps", "djvu", "mobi", "azw3", "fb2", "xps", "oxps", "sql", "vcf", "ics", "yaml", "yml", "ini"};
    static final List<String> IMG = Arrays.asList("jpg", "jpeg", "jpe", "jfif", "png", "apng", "gif", "webp", "bmp", "dib", "wbmp",
            "heic", "heif", "heics", "heifs", "hif", "avif", "avifs", "jxl", "jp2", "j2k", "tif", "tiff", "ico", "cur", "svg", "svgz",
            "dng", "raw", "arw", "cr2", "cr3", "nef", "nrw", "orf", "rw2", "raf", "pef", "srw");
    static final List<String> VID = Arrays.asList("mp4", "m4v", "mkv", "webm", "3gp", "3gpp", "3g2", "3gp2", "avi", "mov", "qt", "wmv", "asf",
            "flv", "f4v", "mpeg", "mpg", "mpe", "m2v", "mp4v", "mts", "m2ts", "ts", "vob", "ogv", "divx", "xvid", "rm", "rmvb", "mxf",
            "hevc", "h264", "h265", "lrv", "insv");
    static final List<String> AUD = Arrays.asList("mp3", "wav", "ogg", "m4a", "aac", "flac", "opus", "amr", "awb", "wma", "mid", "midi", "3ga",
            "aiff", "aif", "aifc", "m4b", "m4r", "mka", "oga", "weba", "caf", "ac3", "ape", "wv", "mpga", "mp2", "mp1", "mpc", "spx", "dsf", "dff", "ra", "tta");
    /** types the system gives no (or a generic) mime for */
    static final Map<String, String> EXTRA_MIME = new HashMap<>();
    static {
        String[][] m = {{"heic", "image/heic"}, {"heif", "image/heif"}, {"heics", "image/heic-sequence"}, {"heifs", "image/heif-sequence"}, {"hif", "image/heif"},
                {"avif", "image/avif"}, {"jxl", "image/jxl"}, {"svg", "image/svg+xml"}, {"svgz", "image/svg+xml"}, {"tif", "image/tiff"}, {"tiff", "image/tiff"},
                {"ico", "image/x-icon"}, {"jfif", "image/jpeg"}, {"jpe", "image/jpeg"}, {"dng", "image/x-adobe-dng"}, {"jp2", "image/jp2"},
                {"mkv", "video/x-matroska"}, {"mov", "video/quicktime"}, {"qt", "video/quicktime"}, {"m4v", "video/x-m4v"}, {"ts", "video/mp2t"}, {"mts", "video/mp2t"},
                {"m2ts", "video/mp2t"}, {"3g2", "video/3gpp2"}, {"hevc", "video/hevc"}, {"ogv", "video/ogg"}, {"flv", "video/x-flv"}, {"wmv", "video/x-ms-wmv"},
                {"flac", "audio/flac"}, {"opus", "audio/ogg"}, {"m4b", "audio/mp4"}, {"m4r", "audio/mp4"}, {"mka", "audio/x-matroska"}, {"amr", "audio/amr"},
                {"apk", "application/vnd.android.package-archive"}, {"7z", "application/x-7z-compressed"}, {"rar", "application/vnd.rar"},
                {"md", "text/markdown"}, {"epub", "application/epub+zip"}, {"djvu", "image/vnd.djvu"}, {"mobi", "application/x-mobipocket-ebook"},
                {"pages", "application/vnd.apple.pages"}, {"numbers", "application/vnd.apple.numbers"}, {"key", "application/vnd.apple.keynote"}};
        for (String[] k : m) EXTRA_MIME.put(k[0], k[1]);
    }

    public static class Vol {
        public String name; public File dir; public long total, free, used; public boolean primary;   // total + free + used always add up (used = total - free)
    }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("fm", 0); }

    /** vibration feedback, unless switched off in Settings */
    static void haptic(android.view.View v, int type) { if (v != null && Profile.haptics(v.getContext())) v.performHapticFeedback(type); }

    static String fmt(long b) {
        if (b < 1000) return b + " B";
        String[] u = {"KB", "MB", "GB", "TB"};   // decimal (1000) units: same as Android Settings and Google Files
        double v = b; int i = -1;
        do { v /= 1000; i++; } while (v >= 999.5 && i < 3);   // 999 600 B reads "1.0 MB", not "1000 KB"
        return String.format(Locale.US, v < 9.95 ? "%.1f %s" : "%.0f %s", v, u[i]);   // 9.97 reads "10 MB", not "10.0 MB"
    }
    /** advertised capacity of a drive: the OS reports e.g. 108 GB / 54 GB, but the phone is sold as 128 / 64 GB */
    static String nominal(long total) { return fmt(nominalBytes(total)); }
    /** the marketed size (decimal GB) a drive of this real size is sold as: 115 GB -> 128 GB */
    static long nominalBytes(long total) {
        double gb = total / 1e9;
        if (gb <= 0 || gb >= 2000) return total;
        int[] sizes = {1, 2, 4, 8, 16, 32, 64, 128, 256, 512, 1000, 2000};
        for (int sz : sizes) if (gb <= sz) return sz * 1_000_000_000L;
        return total;
    }
    private static DateFormat dateFmt; private static Locale dateLoc;
    static synchronized String date(long ms) {
        Locale l = Locale.getDefault();
        if (dateFmt == null || !l.equals(dateLoc)) { dateFmt = DateFormat.getDateInstance(DateFormat.MEDIUM); dateLoc = l; }
        return dateFmt.format(new Date(ms));
    }
    static String ext(String n) { int i = n.lastIndexOf('.'); return i < 0 ? "" : n.substring(i + 1).toLowerCase(Locale.ROOT); }
    static boolean isImage(String n) { return IMG.contains(ext(n)); }
    static boolean isVideo(String n) { return VID.contains(ext(n)); }
    static boolean isAudio(String n) { return AUD.contains(ext(n)); }
    /** v358: does this file name fit the types another app asked for (EXTRA_MIME_TYPES / intent type, e.g. "image/*", "application/pdf", "star/star")? null / empty = anything */
    static boolean mimeMatches(String fileName, String[] pats) {
        if (pats == null || pats.length == 0) return true;
        if (fileName == null) return false;
        String t = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext(fileName));
        if (t == null) t = "application/octet-stream";
        for (String p : pats) {
            if (p == null) continue;
            p = p.trim().toLowerCase(Locale.ROOT);
            if (p.isEmpty() || p.equals("*") || p.equals("*/*")) return true;
            if (p.endsWith("/*")) {
                if (t.startsWith(p.substring(0, p.length() - 1))) return true;
                if (p.equals("image/*") && isImage(fileName)) return true;   // our own lists know a few more extensions than Android
                if (p.equals("video/*") && isVideo(fileName)) return true;
                if (p.equals("audio/*") && isAudio(fileName)) return true;
            } else if (p.equals(t)) return true;
        }
        return false;
    }
    static boolean isApk(String n) { return ext(n).equals("apk"); }
    static String mime(String n) {
        String e = ext(n);
        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(e);
        if (m == null || m.equals("application/octet-stream")) { String x = EXTRA_MIME.get(e); if (x != null) return x; }
        if (m != null) return m;
        if (isImage(n)) return "image/*";
        if (isVideo(n)) return "video/*";
        if (isAudio(n)) return "audio/*";
        return "*/*";
    }
    static String docSelection() {
        StringBuilder sb = new StringBuilder();
        for (String e : DOC_EXT) { if (sb.length() > 0) sb.append(" OR "); sb.append("_data LIKE '%.").append(e).append("'"); }
        // the type test comes first: the thousands of pictures / videos / songs are skipped at once instead of being compared with every extension (much faster query)
        return "(media_type IS NULL OR media_type NOT IN (1,2,3)) AND (" + sb + ")";
    }

    // ---------- permission ----------
    static boolean hasAccess(Context c) {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return c.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    // ---------- storage volumes ----------
    static List<Vol> volumes(Context c) {
        List<Vol> out = new ArrayList<>();
        try {
            StorageManager sm = (StorageManager) c.getSystemService(Context.STORAGE_SERVICE);
            for (StorageVolume v : sm.getStorageVolumes()) {
                if (!Environment.MEDIA_MOUNTED.equals(v.getState())) continue;
                File d = v.isPrimary() ? Environment.getExternalStorageDirectory() : volDir(v);
                if (d == null || (!v.isPrimary() && !v.isRemovable())) continue;
                out.add(vol(c, v.isPrimary() ? "Device storage" : v.getDescription(c), d, v.isPrimary()));
            }
        } catch (Exception ignored) { Utils.log(ignored); }
        boolean hasPrimary = false;
        for (Vol v : out) if (v.primary) hasPrimary = true;
        if (!hasPrimary) out.add(0, vol(c, "Device storage", Environment.getExternalStorageDirectory(), true));
        Collections.sort(out, (a, b) -> Boolean.compare(b.primary, a.primary));
        return out;
    }
    private static Vol vol(Context c, String n, File d, boolean p) {
        Vol v = new Vol(); v.name = n; v.dir = d; v.primary = p;
        try { StatFs s = new StatFs(d.getPath()); v.total = s.getTotalBytes(); v.free = s.getAvailableBytes(); } catch (Exception ignored) { Utils.log(ignored); }
        v.used = Math.max(0, v.total - v.free);
        if (p && Build.VERSION.SDK_INT >= 26) {
            // the numbers Settings / Google Files show: marketed total + free space (incl. cache the system can clear)
            try {
                android.app.usage.StorageStatsManager ssm = (android.app.usage.StorageStatsManager) c.getSystemService(Context.STORAGE_STATS_SERVICE);
                long t = ssm.getTotalBytes(StorageManager.UUID_DEFAULT), f = ssm.getFreeBytes(StorageManager.UUID_DEFAULT);
                if (t > 0 && f >= 0 && f <= t) { v.total = t; v.free = f; v.used = t - f; }
            } catch (Throwable ignored) { Utils.log(ignored); }
        }
        return v;
    }
    private static File volDir(StorageVolume v) {
        try {
            if (Build.VERSION.SDK_INT >= 30) return v.getDirectory();
            Method m = v.getClass().getMethod("getPath");
            return new File((String) m.invoke(v));
        } catch (Exception e) { return null; }
    }

    // ---------- tags / safe ----------
    // ---------- colour tags: path -> colour index (see TAG_COLORS); old "starred" items become yellow tags ----------
    private static final String[] DEF_NAMES = {"Red", "Orange", "Yellow", "Green", "Teal", "Blue", "Purple", "Pink"};
    private static final int[] DEF_COLORS = {0xFFE53935, 0xFFFB8C00, 0xFFF9A825, 0xFF43A047, 0xFF00897B, 0xFF1E88E5, 0xFF8E24AA, 0xFFD81B60};
    /** palette offered when creating a new tag */
    static final int[] PALETTE = {0xFFE53935, 0xFFFB8C00, 0xFFF9A825, 0xFF43A047, 0xFF00897B, 0xFF1E88E5, 0xFF8E24AA, 0xFFD81B60,
            0xFF6D4C41, 0xFF546E7A, 0xFF3949AB, 0xFF00ACC1};
    // tag definitions (name + colour). The first 8 are built in, anything created by the user is appended and saved.
    static String[] TAG_NAMES = DEF_NAMES.clone();
    static int[] TAG_COLORS = DEF_COLORS.clone();

    static void loadTagDefs(Context c) {
        java.util.List<String> n = new ArrayList<>(Arrays.asList(DEF_NAMES));
        java.util.List<Integer> col = new ArrayList<>();
        for (int x : DEF_COLORS) col.add(x);
        try {
            String js = prefs(c).getString("tagdefs", null);
            if (js != null) {
                org.json.JSONArray a = new org.json.JSONArray(js);
                for (int i = 0; i < a.length(); i++) {
                    org.json.JSONObject o = a.getJSONObject(i);
                    n.add(o.getString("n")); col.add(o.getInt("c"));
                }
            }
        } catch (Exception ignored) { Utils.log(ignored); }
        try {   // renamed built-in tags
            org.json.JSONObject rn = new org.json.JSONObject(prefs(c).getString("tagnames", "{}"));
            for (int i = 0; i < DEF_NAMES.length; i++) if (rn.has(String.valueOf(i))) n.set(i, rn.getString(String.valueOf(i)));
        } catch (Exception ignored) { Utils.log(ignored); }
        int[] nc = new int[col.size()];
        for (int i = 0; i < nc.length; i++) nc[i] = col.get(i);
        TAG_COLORS = nc;   // colours first, then names: a search thread never sees a name without its colour
        TAG_NAMES = n.toArray(new String[0]);
    }
    /** creates a custom tag and returns its index */
    static int addTagDef(Context c, String name, int color) {
        loadTagDefs(c);
        try {
            String js = prefs(c).getString("tagdefs", null);
            org.json.JSONArray a = js == null ? new org.json.JSONArray() : new org.json.JSONArray(js);
            a.put(new org.json.JSONObject().put("n", name).put("c", color));
            prefs(c).edit().putString("tagdefs", a.toString()).apply();
        } catch (Exception ignored) { Utils.log(ignored); }
        loadTagDefs(c);
        return TAG_NAMES.length - 1;
    }
    /** renames a tag (built-in colours keep their colour, only the label changes) */
    static void renameTag(Context c, int idx, String name) {
        try {
            if (isCustomTag(idx)) {
                org.json.JSONArray a = new org.json.JSONArray(prefs(c).getString("tagdefs", "[]"));
                a.getJSONObject(idx - DEF_NAMES.length).put("n", name);
                prefs(c).edit().putString("tagdefs", a.toString()).apply();
            } else {
                org.json.JSONObject rn = new org.json.JSONObject(prefs(c).getString("tagnames", "{}"));
                rn.put(String.valueOf(idx), name);
                prefs(c).edit().putString("tagnames", rn.toString()).apply();
            }
        } catch (Exception ignored) { Utils.log(ignored); }
        loadTagDefs(c);
    }
    // pinned tags (shown first on the Tags page)
    static Set<Integer> pinnedTags(Context c) {
        Set<Integer> r = new LinkedHashSet<>();
        for (String x : prefs(c).getString("tagpins", "").split(",")) { try { if (!x.isEmpty()) r.add(Integer.parseInt(x)); } catch (Exception ignored) { Utils.log(ignored); } }
        return r;
    }
    static void setPinnedTags(Context c, Set<Integer> s) {
        StringBuilder b = new StringBuilder();
        for (int x : s) { if (b.length() > 0) b.append(','); b.append(x); }
        prefs(c).edit().putString("tagpins", b.toString()).apply();
    }
    // manual order of the (unpinned) tag cards
    static List<Integer> tagOrder(Context c) {
        List<Integer> r = new ArrayList<>();
        for (String x : prefs(c).getString("tagorder", "").split(",")) { try { if (!x.isEmpty()) r.add(Integer.parseInt(x)); } catch (Exception ignored) { Utils.log(ignored); } }
        return r;
    }
    static void setTagOrder(Context c, List<Integer> l) {
        StringBuilder b = new StringBuilder();
        for (int x : l) { if (b.length() > 0) b.append(','); b.append(x); }
        prefs(c).edit().putString("tagorder", b.toString()).apply();
    }
    /** removes a tag from every file; your own tags are deleted completely, built-in colours stay available */
    static void removeTag(Context c, int idx) {
        Map<String, Integer> m = tags(c);
        for (java.util.Iterator<Map.Entry<String, Integer>> it = m.entrySet().iterator(); it.hasNext(); ) if (it.next().getValue() == idx) it.remove();
        Set<Integer> pins = pinnedTags(c); pins.remove(idx);
        if (isCustomTag(idx)) {
            try {
                org.json.JSONArray a = new org.json.JSONArray(prefs(c).getString("tagdefs", "[]"));
                org.json.JSONArray n = new org.json.JSONArray();
                for (int i = 0; i < a.length(); i++) if (i != idx - DEF_NAMES.length) n.put(a.get(i));
                prefs(c).edit().putString("tagdefs", n.toString()).apply();
            } catch (Exception ignored) { Utils.log(ignored); }
            for (java.util.Map.Entry<String, Integer> e : m.entrySet()) if (e.getValue() > idx) e.setValue(e.getValue() - 1);
            Set<Integer> np = new LinkedHashSet<>();
            for (int x : pins) np.add(x > idx ? x - 1 : x);
            pins = np;
            List<Integer> ord = new ArrayList<>();
            for (int x : tagOrder(c)) if (x != idx) ord.add(x > idx ? x - 1 : x);
            setTagOrder(c, ord);
        }
        setPinnedTags(c, pins);
        setTags(c, m);
        loadTagDefs(c);
    }
    /** tags created by the user (the first 8 are built in) */
    static boolean isCustomTag(int i) { return i >= DEF_NAMES.length; }
    static final int TAG_NAME_MAX = 15;   // longest tag name
    static boolean tagNameTaken(String name) {
        for (String t : TAG_NAMES) if (t.equalsIgnoreCase(name)) return true;
        return false;
    }

    static Map<String, Integer> tags(Context c) {
        if (TAG_NAMES.length == DEF_NAMES.length) loadTagDefs(c);
        Map<String, Integer> m = new LinkedHashMap<>();
        SharedPreferences p = prefs(c);
        String js = p.getString("tags", null);
        try {
            if (js != null) {
                org.json.JSONObject o = new org.json.JSONObject(js);
                java.util.Iterator<String> it = o.keys();
                while (it.hasNext()) { String k = it.next(); int v = o.optInt(k, -1); if (v >= 0 && v < TAG_COLORS.length) m.put(k, v); }
            } else {
                for (String s : p.getStringSet("starred", new HashSet<>())) m.put(s, 2); // migration: star -> yellow tag
                if (!m.isEmpty()) setTags(c, m);
            }
        } catch (Exception ignored) { Utils.log(ignored); }
        return m;
    }
    static void setTags(Context c, Map<String, Integer> m) {
        org.json.JSONObject o = new org.json.JSONObject();
        try { for (Map.Entry<String, Integer> e : m.entrySet()) o.put(e.getKey(), e.getValue()); } catch (Exception ignored) { Utils.log(ignored); }
        prefs(c).edit().putString("tags", o.toString()).apply();
        touch();   // pages that show tags notice the change and refresh themselves
    }

    // ---------- installed apps: icon + size ----------
    /**
     * An app icon as a ready bitmap in the phone's own icon shape: adaptive icons keep their shape and get a white
     * background when they have none; old square icons are put on a white adaptive background, so they are rounded like the rest.
     */
    static android.graphics.drawable.Drawable appIcon(Context c, android.graphics.drawable.Drawable src, int px) {
        try {
            android.graphics.drawable.AdaptiveIconDrawable ai;
            if (src instanceof android.graphics.drawable.AdaptiveIconDrawable) ai = (android.graphics.drawable.AdaptiveIconDrawable) src;
            else ai = new android.graphics.drawable.AdaptiveIconDrawable(new ColorDrawable(android.graphics.Color.WHITE),
                    new android.graphics.drawable.InsetDrawable(src, 0.25f));
            android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas cv = new android.graphics.Canvas(b);
            ai.setBounds(0, 0, px, px);
            android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            p.setColor(android.graphics.Color.WHITE);
            cv.drawPath(ai.getIconMask(), p);   // white under the icon: an app without a background gets a white one
            ai.draw(cv);
            return new android.graphics.drawable.BitmapDrawable(c.getResources(), b);
        } catch (Throwable t) { return src; }
    }

    /**
     * Usage access (PACKAGE_USAGE_STATS): ON. It gives the real size of every app (install + data + cache, like Settings) for the Large apps
     * list / filter and the "Unused" apps filter. It is a special access the person grants in Settings (never an automatic permission);
     * the Play Console needs a short declaration for it (see PLAY_STORE_UPLOAD.txt, part C-6).
     */
    static final boolean USAGE_ACCESS = true;
    private static volatile Boolean usageOk;   // cached answer of hasUsageAccess for one listing
    /** "Usage access" granted? Needed for the data / cache size of other apps and for the last time an app was used */
    static boolean hasUsageAccess(Context c) {
        if (!USAGE_ACCESS) return false;
        Boolean k = usageOk;
        if (k != null) return k;
        boolean ok;
        try {
            android.app.AppOpsManager ao = (android.app.AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            int mode = ao.checkOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), c.getPackageName());
            ok = mode == android.app.AppOpsManager.MODE_ALLOWED;
        } catch (Throwable t) { ok = false; }
        usageOk = ok;
        return ok;
    }
    /** forget the cached answer (the person may just have granted the access in Settings) */
    static void resetUsage() { usageOk = null; }

    /** what the app really takes: the whole install folder (apk, splits, native libs, compiled code) PLUS its data (+ cache) when "Usage access" is allowed, like Settings shows */
    static long appSize(Context c, android.content.pm.ApplicationInfo a) {
        long size = new File(a.sourceDir).length();
        if (a.splitSourceDirs != null) for (String sp : a.splitSourceDirs) size += new File(sp).length();
        try {
            File par = new File(a.sourceDir).getParentFile();
            if (par != null && par.getPath().startsWith("/data/app/")) { long t = dirSize(par); if (t > size) size = t; }
        } catch (Throwable ignored) { Utils.log(ignored); }
        if (hasUsageAccess(c)) {
            try {
                android.app.usage.StorageStatsManager sm = (android.app.usage.StorageStatsManager) c.getSystemService(Context.STORAGE_STATS_SERVICE);
                android.app.usage.StorageStats st = sm.queryStatsForPackage(a.storageUuid, a.packageName, android.os.UserHandle.getUserHandleForUid(a.uid));
                long t = st.getAppBytes() + st.getDataBytes();   // data already includes the cache
                if (t > size) size = t;
            } catch (Throwable ignored) { Utils.log(ignored); }
        }
        return size;
    }

    /** package -> last time the app was used (0 / missing = not at all) since the given time; empty without Usage access */
    static Map<String, Long> lastUsed(Context c, long since) {
        Map<String, Long> m = new HashMap<>();
        if (!hasUsageAccess(c)) return m;
        try {
            android.app.usage.UsageStatsManager um = (android.app.usage.UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
            List<android.app.usage.UsageStats> l = um.queryUsageStats(android.app.usage.UsageStatsManager.INTERVAL_MONTHLY, since, System.currentTimeMillis());
            if (l != null) for (android.app.usage.UsageStats u : l) {
                long t = u.getLastTimeUsed();
                if (android.os.Build.VERSION.SDK_INT >= 29) t = Math.max(t, Math.max(u.getLastTimeVisible(), u.getLastTimeForegroundServiceUsed()));
                Long o = m.get(u.getPackageName());
                if (o == null || t > o) m.put(u.getPackageName(), t);
            }
        } catch (Throwable ignored) { Utils.log(ignored); }
        return m;
    }
    /** moves a tag when a file is renamed / moved (the colour stays, children of a folder follow too) */
    static void retag(Map<String, Integer> m, String from, String to) {
        String pre = from + File.separator;
        Map<String, Integer> add = new LinkedHashMap<>();
        for (java.util.Iterator<Map.Entry<String, Integer>> it = m.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Integer> e = it.next();
            if (e.getKey().equals(from)) { add.put(to, e.getValue()); it.remove(); }
            else if (e.getKey().startsWith(pre)) { add.put(to + File.separator + e.getKey().substring(pre.length()), e.getValue()); it.remove(); }
        }
        m.putAll(add);
    }
    /** a deleted file / folder (and anything inside it) loses its tag */
    static void untag(Map<String, Integer> m, String path) {
        String pre = path + File.separator;
        for (java.util.Iterator<String> it = m.keySet().iterator(); it.hasNext(); ) { String k = it.next(); if (k.equals(path) || k.startsWith(pre)) it.remove(); }
    }
    /** folders first, then the files; the order inside each group stays as it was */
    static void foldersFirst(List<FileItem> l) {
        List<FileItem> d = new ArrayList<>(), f = new ArrayList<>();
        for (FileItem i : l) { if (i.header == null && i.dir) d.add(i); else f.add(i); }
        if (d.isEmpty() || f.isEmpty()) return;
        l.clear(); l.addAll(d); l.addAll(f);
    }
    // ---------- Safe folder PIN (4-6 digits, stored only as a salted PBKDF2 hash) ----------
    static boolean hasSafePin(Context c) { return prefs(c).getString("safe_pin_hash", null) != null; }
    static int safePinLength(Context c) { return prefs(c).getInt("safe_pin_len", 0); }
    private static final int PIN_ITER = 120000;
    /** iter == 0: the old format (SHA-1, 20 000 rounds) so PINs set by earlier versions still work */
    private static byte[] pinHash(String pin, byte[] salt, int iter) throws Exception {
        javax.crypto.SecretKeyFactory f = javax.crypto.SecretKeyFactory.getInstance(iter == 0 ? "PBKDF2WithHmacSHA1" : "PBKDF2WithHmacSHA256");
        return f.generateSecret(new javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt, iter == 0 ? 20000 : iter, 256)).getEncoded();
    }
    static void setSafePin(Context c, String pin) {
        try {
            byte[] salt = new byte[16];
            new java.security.SecureRandom().nextBytes(salt);
            prefs(c).edit().putString("safe_pin_salt", android.util.Base64.encodeToString(salt, android.util.Base64.NO_WRAP))
                    .putString("safe_pin_hash", android.util.Base64.encodeToString(pinHash(pin, salt, PIN_ITER), android.util.Base64.NO_WRAP))
                    .putInt("safe_pin_iter", PIN_ITER)
                    .putInt("safe_pin_len", pin.length()).putInt("safe_pin_fails", 0).putLong("safe_pin_lock", 0).apply();
        } catch (Exception e) { log(e); }
    }
    static boolean checkSafePin(Context c, String pin) {
        try {
            String h = prefs(c).getString("safe_pin_hash", null), s = prefs(c).getString("safe_pin_salt", null);
            if (h == null || s == null) return false;
            int iter = prefs(c).getInt("safe_pin_iter", 0);
            boolean ok = java.security.MessageDigest.isEqual(android.util.Base64.decode(h, android.util.Base64.NO_WRAP),
                    pinHash(pin, android.util.Base64.decode(s, android.util.Base64.NO_WRAP), iter));
            if (ok && iter == 0) setSafePin(c, pin);   // old weak hash: upgrade it silently on a correct entry
            return ok;
        } catch (Exception e) { return false; }
    }
    // security question for "Forgot PIN": chosen while the PIN is created; the answer is stored only as a salted hash
    static boolean hasSafeQA(Context c) { return prefs(c).getString("safe_qa_hash", null) != null && prefs(c).getString("safe_qa_q", null) != null; }
    static String safeQuestion(Context c) { return prefs(c).getString("safe_qa_q", ""); }
    private static String qaNorm(String a) { return a == null ? "" : a.trim().toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", " "); }
    static void setSafeQA(Context c, String question, String answer) {
        try {
            byte[] salt = new byte[16];
            new java.security.SecureRandom().nextBytes(salt);
            prefs(c).edit().putString("safe_qa_q", question)
                    .putString("safe_qa_salt", android.util.Base64.encodeToString(salt, android.util.Base64.NO_WRAP))
                    .putString("safe_qa_hash", android.util.Base64.encodeToString(pinHash(qaNorm(answer), salt, PIN_ITER), android.util.Base64.NO_WRAP)).apply();
        } catch (Exception e) { log(e); }
    }
    static boolean checkSafeAnswer(Context c, String answer) {
        try {
            String h = prefs(c).getString("safe_qa_hash", null), s = prefs(c).getString("safe_qa_salt", null);
            if (h == null || s == null) return false;
            return java.security.MessageDigest.isEqual(android.util.Base64.decode(h, android.util.Base64.NO_WRAP),
                    pinHash(qaNorm(answer), android.util.Base64.decode(s, android.util.Base64.NO_WRAP), PIN_ITER));
        } catch (Exception e) { return false; }
    }
    static void clearSafePin(Context c) {
        prefs(c).edit().remove("safe_pin_hash").remove("safe_pin_salt").remove("safe_pin_len").remove("safe_pin_iter").putInt("safe_pin_fails", 0).putLong("safe_pin_lock", 0).apply();
    }
    static File safeDir(Context c) { File f = new File(c.getFilesDir(), "safe"); f.mkdirs(); return f; }
    static File downloads() { return Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS); }

    // ---------- file ops ----------
    static void collect(File f, List<String> out) {
        out.add(f.getAbsolutePath());
        File[] k = f.listFiles();
        if (k != null) for (File c : k) { if (isLink(c) && c.isDirectory()) out.add(c.getAbsolutePath()); else collect(c, out); }   // a link to a folder could point back up: endless loop
    }
    /** shared background pool for one-off file jobs (daemon threads, no thread per click) */
    static final java.util.concurrent.ExecutorService IO = java.util.concurrent.Executors.newCachedThreadPool(r -> { Thread t = new Thread(r, "fm-io"); t.setDaemon(true); return t; });
    /** start-up / warm-up work: runs on the IO pool but at a low CPU priority (the screen that is opening keeps the CPU); the thread gets its normal priority back afterwards */
    static void ioLow(final Runnable r) {
        IO.execute(() -> {
            try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND + android.os.Process.THREAD_PRIORITY_MORE_FAVORABLE); } catch (Throwable ignored) { }
            try { r.run(); }
            finally { try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT); } catch (Throwable ignored) { } }
        });
    }
    /** one worker thread; once shut down (screen closed) late submits are dropped instead of throwing RejectedExecutionException */
    static java.util.concurrent.ExecutorService screenExecutor() {
        return new java.util.concurrent.ThreadPoolExecutor(1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
                new java.util.concurrent.LinkedBlockingQueue<Runnable>(), new java.util.concurrent.ThreadPoolExecutor.DiscardPolicy());
    }
    /** runs straight away (used where a confirmation card used to sit in between) */
    static void now(Runnable r) { r.run(); }

    static void log(Throwable t) { android.util.Log.w("FM", t); }

    static boolean isLink(File f) {
        try { return java.nio.file.Files.isSymbolicLink(f.toPath()); } catch (Exception e) { return false; }
    }

    /** deletes a file / folder tree; a symbolic link is removed as a link only, never followed into the folder it points to */
    static void deleteRec(File f) {
        if (isLink(f)) { f.delete(); return; }
        File[] k = f.listFiles();
        if (k != null) for (File c : k) deleteRec(c);
        f.delete();
    }
    /** one entry of {@link #scanDir}: type, time and size come from ONE stat call (File.isDirectory + lastModified + length = three) */
    static final class Ent {
        File f; boolean dir; long mod, size;
    }
    /** the entries of a folder with their attributes read once each (fast: a big folder needs a third of the storage calls). null = could not be listed in this way -> use listFiles */
    static List<Ent> scanDir(File dir, boolean skipHidden) {
        try (java.nio.file.DirectoryStream<java.nio.file.Path> ds = java.nio.file.Files.newDirectoryStream(dir.toPath())) {
            List<Ent> out = new ArrayList<>();
            for (java.nio.file.Path p : ds) {
                java.nio.file.Path fn = p.getFileName();
                if (fn == null) continue;
                if (skipHidden && fn.toString().startsWith(".")) continue;
                Ent e = new Ent();
                e.f = new File(dir, fn.toString());
                try {
                    java.nio.file.attribute.BasicFileAttributes a = java.nio.file.Files.readAttributes(p, java.nio.file.attribute.BasicFileAttributes.class);
                    e.dir = a.isDirectory(); e.mod = a.lastModifiedTime().toMillis(); e.size = a.size();
                } catch (Exception x) { e.dir = e.f.isDirectory(); e.mod = e.f.lastModified(); e.size = e.f.length(); }
                out.add(e);
            }
            return out;
        } catch (Throwable t) { return null; }
    }
    static long dirSize(File f) {
        if (f.isFile()) return f.length();
        final long[] total = {0};
        try {
            final java.nio.file.Path root = f.toPath();
            java.nio.file.Files.walkFileTree(root, java.util.EnumSet.noneOf(java.nio.file.FileVisitOption.class), Integer.MAX_VALUE, new java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                @Override public java.nio.file.FileVisitResult visitFile(java.nio.file.Path p, java.nio.file.attribute.BasicFileAttributes a) {
                    total[0] += a.isSymbolicLink() ? p.toFile().length() : a.size();   // a link to a folder is never followed (loops, double counting)
                    return java.nio.file.FileVisitResult.CONTINUE;
                }
                @Override public java.nio.file.FileVisitResult visitFileFailed(java.nio.file.Path p, java.io.IOException e) { return java.nio.file.FileVisitResult.CONTINUE; }
            });
            return total[0];
        } catch (Throwable t) {
            long s = 0; File[] k = f.listFiles();
            if (k != null) for (File c : k) s += isLink(c) && c.isDirectory() ? 0 : dirSize(c);
            return s;
        }
    }
    static File unique(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        int dot = name.lastIndexOf('.');
        String low = name.toLowerCase(java.util.Locale.US);
        for (String c : new String[]{".tar.gz", ".tar.zst", ".tar.bz2", ".tar.xz"})   // "a.tar.gz" -> "a (1).tar.gz", not "a.tar (1).gz"
            if (low.endsWith(c) && name.length() > c.length()) { dot = name.length() - c.length(); break; }
        String base = (dot > 0 && !new File(dir, name).isDirectory()) ? name.substring(0, dot) : name;
        String ex = (dot > 0 && !new File(dir, name).isDirectory()) ? name.substring(dot) : "";
        int i = 1;
        while (f.exists()) f = new File(dir, base + " (" + (i++) + ")" + ex);
        return f;
    }
    /** copies src into dstDir (unique name); returns the new file or null */
    static File copyRec(File src, File dstDir) throws IOException {
        long need = dirSize(src);
        if (dstDir.getUsableSpace() < need + (8L << 20)) throw new IOException("Not enough storage space");
        File dst = unique(dstDir, src.getName());
        try {
            if (copyInner(src, dst, true)) return dst;
            return null;
        } catch (IOException | RuntimeException e) {
            deleteRec(dst);   // never leave a half-copied file / folder behind
            throw e;
        }
    }
    private static boolean copyInner(File src, File dst, boolean top) throws IOException {
        if (src.isDirectory()) {
            if (isLink(src) && !top) return true;   // links to folders are not followed (no loops, no surprise copies)
            if (dst.getCanonicalPath().startsWith(src.getCanonicalPath() + File.separator)) return false;
            dst.mkdirs();
            File[] k = src.listFiles();
            if (k == null) throw new IOException("Can't read the folder " + src.getName());   // never report "copied" when part of it was skipped (a move would then delete the original)
            for (File c : k) copyInner(c, unique(dst, c.getName()), false);
        } else {
            try (InputStream in = new FileInputStream(src); OutputStream out = new FileOutputStream(dst)) {
                byte[] buf = new byte[64 * 1024]; int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            dst.setLastModified(src.lastModified());
        }
        return true;
    }

    /** moves src into dstDir: a plain rename when both are on the same volume (instant, nothing can be lost halfway);
     *  otherwise copy, and the original is deleted only after the copy is complete. Returns the new file or null */
    static File moveRec(File src, File dstDir) throws IOException {
        File dst = unique(dstDir, src.getName());
        if (src.renameTo(dst)) return dst;
        File n = copyRec(src, dstDir);
        if (n != null) {
            // the original is deleted only when the copy is really complete (a single file: same size)
            if (src.isFile() && n.length() != src.length()) { deleteRec(n); throw new IOException("The copy of " + src.getName() + " is incomplete, the original was kept"); }
            deleteRec(src);
        }
        return n;
    }

    // ---------- open: images / videos -> media viewer; audio -> built-in music player; .txt -> built-in text viewer; .html / .htm -> Chrome through the local server;
    // everything else (PDF, Office, zip, code ...) -> the phone's default app ----------
    static void open(Context c, File f) { open(c, f, prefs(c).getInt("sort", 0)); }

    /** sort: 0 name, 1 date (newest first), 2 size (biggest first) - the order used for swiping inside the viewer */
    static void open(Context c, File f, int sort) {
        if (SafeCrypt.needs(f)) { SafeCrypt.plainAsync(c, f, p -> openSafePlain(c, p, sort)); return; }   // Safe folder: decrypt first (not added to Recent)
        f = viewable(c, f);
        addRecent(c, f);
        if (isImage(f.getName()) || isVideo(f.getName())) MediaViewerActivity.open(c, f, sort);
        else if (isAudio(f.getName())) MusicActivity.open(c, f, sort, null);   // built-in music player (keeps playing in the background)
        else openOther(c, f, null);
    }

    /** media opened from a list: the viewer swipes through the whole list (images, videos, gifs together) */
    static void open(Context c, File f, int sort, List<File> list) {
        if (SafeCrypt.needs(f)) { SafeCrypt.plainAsync(c, f, p -> openSafePlain(c, p, sort)); return; }   // Safe folder: only this file (no swiping through encrypted neighbours)
        if (list != null) { List<File> m = new ArrayList<>(list.size()); for (File x : list) m.add(x.equals(f) ? null : viewable(c, x)); f = viewable(c, f); for (int k = 0; k < list.size(); k++) if (m.get(k) == null) m.set(k, f); list = m; }
        else f = viewable(c, f);
        addRecent(c, f);
        if (isImage(f.getName()) || isVideo(f.getName())) MediaViewerActivity.open(c, f, sort, list);
        else if (isAudio(f.getName())) MusicActivity.open(c, f, sort, list);
        else openOther(c, f, list);
    }

    /** a decrypted copy of a Safe file: same viewers as any file, but never written to Recent */
    private static void openSafePlain(Context c, File p, int sort) {
        if (isImage(p.getName()) || isVideo(p.getName())) MediaViewerActivity.open(c, p, sort);
        else if (isAudio(p.getName())) MusicActivity.open(c, p, sort, null);
        else openOther(c, p, null);
    }

    private static void openOther(Context c, File f, List<File> list) {
        if (ZipPrompt.is(f) && ZipPrompt.show(c, f, list)) return;   // zip / 7z / rar / tar.gz / tar.zst: bottom sheet with Open / Extract
        if (LocalWeb.isHtml(f)) LocalWeb.open(c, f);
        else if (FileViewerActivity.canView(f)) FileViewerActivity.open(c, f);
        else openExternal(c, f);
    }

    /** is there an installed app that can open this file? */
    static boolean hasHandler(Context c, File f) {
        try {
            Uri u = FileProvider.getUriForFile(c, c.getPackageName() + ".provider", f);
            Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(u, mime(f.getName())).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            return i.resolveActivity(c.getPackageManager()) != null;
        } catch (Exception e) { return true; }   // can't tell: let the system try
    }

    static void openExternal(Context c, File f) {
        if (SafeCrypt.needs(f)) { SafeCrypt.plainAsync(c, f, p -> openExternal(c, p)); return; }
        try {
            Uri u = FileProvider.getUriForFile(c, c.getPackageName() + ".provider", f);
            Intent v = new Intent(Intent.ACTION_VIEW).setDataAndType(u, mime(f.getName()))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            freshTask(v, f);
            c.startActivity(v);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(c, "No app found to open this file", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(c, "Can't open file", Toast.LENGTH_SHORT).show();
        }
    }

    /** PDF / documents: every open is a NEW window of the viewer app. An older window of the same file that is still in Recents is never brought back
     *  (it would show the old page / old state) - the file opens fresh each time. Pictures, videos, songs, zips and everything else are not touched. */
    static boolean isFreshDoc(File f) {
        String e = ext(f.getName());
        return DOCS.contains(e) && !e.equals("html") && !e.equals("htm");
    }
    static void freshTask(Intent i, File f) {
        if (f == null || !isFreshDoc(f)) return;
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK | Intent.FLAG_ACTIVITY_NEW_DOCUMENT);
    }

    /** "Open with": always the system app chooser, for any single file (even types that have a built-in viewer) */
    static void openWith(Context c, File f) {
        if (SafeCrypt.needs(f)) { SafeCrypt.plainAsync(c, f, p -> openWith(c, p)); return; }
        try {
            Uri u = FileProvider.getUriForFile(c, c.getPackageName() + ".provider", f);
            Intent v = new Intent(Intent.ACTION_VIEW).setDataAndType(u, mime(f.getName()))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            freshTask(v, f);
            Intent ch = Intent.createChooser(v, "Open with");
            if (!(c instanceof android.app.Activity)) ch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(ch);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(c, "No app found to open this file", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(c, "Can't open file", Toast.LENGTH_SHORT).show();
        }
    }

    // ---------- share (QuickChat opens directly, or the normal share sheet) ----------
    static final String QC_PKG = "com.quickchat.app";
    static boolean qcInstalled(Context c) { return c.getPackageManager().getLaunchIntentForPackage(QC_PKG) != null; }

    private static final int MAX_SHARE = 400;
    private static void shareCollect(File f, List<File> out) {
        if (out.size() >= MAX_SHARE) return;
        if (f.isFile()) { out.add(f); return; }
        File[] k = f.listFiles();
        if (k == null) return;
        Arrays.sort(k, (x, y) -> x.getName().compareToIgnoreCase(y.getName()));
        for (File c : k) { if (isLink(c) && c.isDirectory()) continue; shareCollect(c, out); }
    }

    /** system share sheet or straight into an app (QuickChat): a folder is always sent as all the files inside it */
    /** the files a share / drag carries: a folder gives the files inside it */
    static List<File> shareList(List<File> fs) {
        List<File> send = new ArrayList<>();
        for (File f : fs) shareCollect(f, send);
        return send;
    }

    /**
     * Straight into QuickChat: the real paths of everything selected (files AND folders) go over in one small intent.
     * QuickChat reads them itself (both apps have All files access), so a folder travels as a folder, a big selection
     * is not cut to a few hundred files, and nothing is copied first. Older QuickChat versions that do not know this
     * hand-over get the normal file list instead.
     */
    static final String QC_SEND_PATHS = "com.quickchat.app.action.SEND_PATHS";
    private static boolean sendToQuickChat(Context c, List<File> fs) {
        ArrayList<String> paths = new ArrayList<>();
        for (File f : fs) if (f.exists()) paths.add(f.getAbsolutePath());
        if (paths.isEmpty()) return false;
        Intent i = new Intent(QC_SEND_PATHS).setPackage(QC_PKG).putExtra("paths", paths.toArray(new String[0]));
        if (i.resolveActivity(c.getPackageManager()) == null) return false;   // older QuickChat
        try {
            if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            return true;
        } catch (Exception e) { return false; }
    }

    static void sendFiles(Context c, List<File> fs, String pkg) {
        if (SafeCrypt.anySafe(fs)) { SafeCrypt.plainAllAsync(c, fs, np -> sendFiles(c, np, pkg)); return; }   // Safe folder: other apps get the decrypted copy, never the ciphertext
        if (QC_PKG.equals(pkg) && sendToQuickChat(c, fs)) return;
        List<File> send = new ArrayList<>();
        for (File f : fs) shareCollect(f, send);
        if (send.isEmpty()) { Toast.makeText(c, "Nothing to share (empty folder)", Toast.LENGTH_SHORT).show(); return; }
        if (send.size() >= MAX_SHARE) Toast.makeText(c, "Sharing the first " + MAX_SHARE + " files", Toast.LENGTH_SHORT).show();
        ArrayList<Uri> uris = new ArrayList<>();
        try {
            for (File f : send) uris.add(FileProvider.getUriForFile(c, c.getPackageName() + ".provider", f));
        } catch (Exception e) { Toast.makeText(c, "Can't share", Toast.LENGTH_SHORT).show(); return; }
        Intent i = new Intent(uris.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE).setType("*/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (uris.size() == 1) i.putExtra(Intent.EXTRA_STREAM, uris.get(0));
        else i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        android.content.ClipData cd = android.content.ClipData.newRawUri("files", uris.get(0));
        for (int k = 1; k < uris.size(); k++) cd.addItem(new android.content.ClipData.Item(uris.get(k)));
        i.setClipData(cd);
        try {
            if (pkg != null) c.startActivity(i.setPackage(pkg));
            else c.startActivity(Intent.createChooser(i, "Share"));
        } catch (Exception e) { Toast.makeText(c, pkg != null ? "QuickChat can't open" : "Can't share", Toast.LENGTH_SHORT).show(); }
    }

    // ---------- search type filters ----------
    static final String[] TYPE_NAMES = {"All", "Folders", "Images", "Videos", "Audio", "Documents", "PDF", "Archives", "APK"};
    static boolean matchType(String name, boolean dir, int type) {
        if (type == 0) return true;
        if (type == 1) return dir;
        if (dir) return false;
        String e = ext(name);
        switch (type) {
            case 2: return isImage(name);
            case 3: return isVideo(name);
            case 4: return isAudio(name);
            case 5: return DOCS.contains(e) && !Arrays.asList("json", "xml", "html", "htm", "log", "yaml", "yml", "ini", "sql").contains(e);
            case 6: return e.equals("pdf");
            case 7: return Arrays.asList("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "iso", "cab", "zst", "lz", "lzma", "z", "livp").contains(e);
            case 8: return e.equals("apk");
        }
        return true;
    }

    // ---------- Bin: files stay 30 days in <storage>/.FilesBin/<id>/<name> + <id>.meta (original path + time) ----------
    static final long BIN_DAYS = 30, DAY = 24L * 60 * 60 * 1000;
    static File binDir(Context c) {
        File d = new File(Environment.getExternalStorageDirectory(), ".FilesBin");
        if (!d.exists() && !d.mkdirs()) { d = new File(c.getFilesDir(), "bin"); d.mkdirs(); }
        try { new File(d, ".nomedia").createNewFile(); } catch (IOException ignored) { Utils.log(ignored); }
        return d;
    }
    /** the recycle folder of an older version of this app: its contents belong in the Bin, the folder itself never shows in the folders */
    static File legacyBin() { return new File(Environment.getExternalStorageDirectory(), ".FileManagerRecycler"); }
    /** hidden recycle folders of phone makers' own file managers (.FileManagerRecycler, .Recycle, .RecycleBin, .Trash, .trash ...) */
    private static final java.util.regex.Pattern FOREIGN_BIN = java.util.regex.Pattern.compile("^\\.(?:[^.]*recycl[^.]*|[^.]*trash[^.]*)$", java.util.regex.Pattern.CASE_INSENSITIVE);
    static boolean isForeignBinName(String n) { return n != null && !n.startsWith(".trashed-") && !n.startsWith(".pending-") && FOREIGN_BIN.matcher(n).matches(); }
    static boolean isBinRoot(File f) { String n = f.getName(); return n.equals(".FilesBin") || isForeignBinName(n); }
    static boolean inBinFolder(String path) {
        if (path == null) return false;
        if (path.contains("/.FilesBin/")) return true;
        for (String seg : path.split("/")) if (isForeignBinName(seg)) return true;
        return false;
    }
    /** the recycle folders of other file managers that exist on this phone (storage root only) */
    static List<File> foreignBins() {
        List<File> out = new ArrayList<>();
        File root = Environment.getExternalStorageDirectory();
        File[] k = root.listFiles();
        if (k != null) for (File d : k) if (d.isDirectory() && isForeignBinName(d.getName())) out.add(d);
        return out;
    }
    private static boolean binNote(File f) {
        String n = f.getName().toLowerCase(Locale.ROOT);
        return n.equals(".nomedia") || n.endsWith(".meta") || n.endsWith(".db") || n.endsWith(".db-wal") || n.endsWith(".db-shm") || n.endsWith(".db-journal") || n.endsWith(".trashinfo");
    }
    private static long metaTime(File meta) {
        try (BufferedReader r = new BufferedReader(new FileReader(meta))) { r.readLine(); return Long.parseLong(r.readLine().trim()); }
        catch (Exception e) { return 0; }
    }
    private static String metaPath(File meta) {
        try (BufferedReader r = new BufferedReader(new FileReader(meta))) { return r.readLine(); }
        catch (Exception e) { return null; }
    }
    static String binLeft(long deleted) {
        long left = BIN_DAYS - (System.currentTimeMillis() - deleted) / DAY;
        return Math.max(left, 0) + " days left";
    }
    // ---------- system trash (Android 11+): the trash Gallery / the phone's file manager read from MediaStore ----------
    // A deleted file is trashed in place (MediaStore renames it to .trashed-<expiry>-<name>), so it shows up in the phone's own
    // recycle bin AND in this app's Bin. Folders, unindexed files and Android 10 and older keep using <storage>/.FilesBin.
    // trashed / pending names: ".trashed-<expiry>-<name>" (the expiry can even be negative on some phones); some phones drop the
    // dot and the word and leave just "-<expiry>-<name>" / "<expiry>-<name>" - those are cut back to the real name as well
    private static final java.util.regex.Pattern TRASHED = java.util.regex.Pattern.compile("^\\.(?:trashed|pending)-+-?\\d+-(.+)$", java.util.regex.Pattern.DOTALL);
    private static final java.util.regex.Pattern TRASHED_LOOSE = java.util.regex.Pattern.compile("^-*\\d{6,}-(.+)$", java.util.regex.Pattern.DOTALL);
    static boolean isSysTrashed(Context c, File f) {
        if (f.getAbsolutePath().startsWith(binDir(c).getAbsolutePath()) || inBinFolder(f.getAbsolutePath())) return false;
        String n = f.getName();
        if (TRASHED.matcher(n).matches()) return true;
        return TRASHED_LOOSE.matcher(n).matches() && mediaId(c, f, true) >= 0;   // odd name: only when MediaStore really has it in the trash
    }
    /** only the ".trashed-<expiry>-" / "<expiry>-" prefix is cut off */
    static String stripTrash(String n) {
        java.util.regex.Matcher m = TRASHED.matcher(n);
        if (m.matches()) return m.group(1);
        m = TRASHED_LOOSE.matcher(n);
        return m.matches() ? m.group(1) : n;
    }
    // the phone's own file manager keeps a deleted file as "<digits>_<real name>_temp" (or "<digits>_<name>_temp.<ext>", several digit groups, "-" instead of "_" ...)
    private static final java.util.regex.Pattern TEMPNAME = java.util.regex.Pattern.compile("^-*\\d+[_-](?:\\d{6,}[_-])*(.+?)[_.\\- ](?:temp|tmp)(\\.[A-Za-z0-9]{1,5})?$", java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL);
    /** "1699999999_holiday.jpg_temp" -> "holiday.jpg"; any other name stays as it is */
    static String cleanTemp(String n) {
        if (n == null) return null;
        String cur = n;
        for (int k = 0; k < 3; k++) {
            java.util.regex.Matcher m = TEMPNAME.matcher(cur);
            if (!m.matches()) break;
            String r = m.group(1) + (m.group(2) == null ? "" : m.group(2));
            if (r.isEmpty() || r.equals(cur)) break;
            cur = r;
        }
        return cur;
    }
    /** the real name a person knows: trash prefix and the phone's digits_..._temp wrapping removed */
    static String trashedName(String n) { return cleanTemp(stripTrash(n)); }
    /** a name that is only leftover junk of another app: "-gshjsjs_temp", "x_temp", "abc.tmp" ... (never a file the person deleted on purpose) */
    static boolean isJunkName(String n) {
        if (n == null || n.isEmpty()) return true;
        String l = n.toLowerCase(Locale.ROOT);
        return n.startsWith("-") || l.matches(".*[_.\\- ](temp|tmp)(\\.[a-z0-9]{1,5})?$");
    }
    /** extension from the first bytes of a file (for trashed files whose name has none): jpg png gif webp mp4 pdf zip ... or "" */
    private static String sniffExt(File f) {
        try (InputStream in = new FileInputStream(f)) {
            byte[] h = new byte[16];
            int n = in.read(h);
            if (n < 4) return "";
            int b0 = h[0] & 0xFF, b1 = h[1] & 0xFF, b2 = h[2] & 0xFF, b3 = h[3] & 0xFF;
            if (b0 == 0xFF && b1 == 0xD8) return "jpg";
            if (b0 == 0x89 && b1 == 'P' && b2 == 'N' && b3 == 'G') return "png";
            if (b0 == 'G' && b1 == 'I' && b2 == 'F') return "gif";
            if (b0 == 'R' && b1 == 'I' && b2 == 'F' && b3 == 'F' && n >= 12 && h[8] == 'W' && h[9] == 'E') return "webp";
            if (n >= 12 && h[4] == 'f' && h[5] == 't' && h[6] == 'y' && h[7] == 'p') return (h[8] == 'h' && h[9] == 'e') || (h[8] == 'm' && h[9] == 'i') ? "heic" : "mp4";
            if (b0 == '%' && b1 == 'P' && b2 == 'D' && b3 == 'F') return "pdf";
            if (b0 == 'P' && b1 == 'K') return "zip";
            if (b0 == 'I' && b1 == 'D' && b2 == '3') return "mp3";
            if (b0 == 'O' && b1 == 'g' && b2 == 'g' && b3 == 'S') return "ogg";
        } catch (Exception ignored) { }
        return "";
    }
    private static String extOfMime(String mime) {
        if (mime == null || mime.isEmpty()) return "";
        String e = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
        return e == null ? "" : e;
    }
    /** best readable name of a trashed file: the real name out of ".trashed-<n>-<name>", else MediaStore's title; a name without extension gets one from the type */
    private static String readableName(File f, String displayName, String title, String mime) {
        String n = trashedName(f.getName());
        if (n.equals(f.getName()) && displayName != null) n = trashedName(displayName);
        if (isJunkName(n) && title != null && !title.isEmpty() && !isJunkName(title)) n = title;
        if (ext(n).isEmpty()) {   // no extension in the name: take it from the type (MediaStore), else from the first bytes
            String x = extOfMime(mime);
            if (x.isEmpty()) x = sniffExt(f);
            if (!x.isEmpty()) n = n + "." + x;
        }
        return n;
    }
    /** the trashed file for a MediaStore path that no longer exists as such: look next to it for ".trashed-<n>-<name>" */
    private static File findTrashed(File f, String displayName) {
        File dir = f.getParentFile();
        File[] k = dir == null ? null : dir.listFiles();
        if (k == null) return null;
        String want = trashedName(f.getName()), alt = displayName == null ? "" : trashedName(displayName);
        for (File c : k) {
            if (!c.isFile()) continue;
            String cn = c.getName();
            if (!TRASHED.matcher(cn).matches() && !TRASHED_LOOSE.matcher(cn).matches()) continue;
            String t = trashedName(cn);
            if (t.equals(want) || t.equals(alt)) return c;
        }
        return null;
    }

    private static Uri filesUri() { return android.provider.MediaStore.Files.getContentUri("external"); }

    /** MediaStore row of a file (trashed = look among the trashed rows); -1 when the file is not indexed */
    @android.annotation.SuppressLint("NewApi")
    static final StringBuilder DBG = new StringBuilder();
    static void dbg(String m) { synchronized (DBG) { DBG.append(new java.util.Date()).append("  ").append(m).append('\n'); if (DBG.length() > 6000) DBG.delete(0, DBG.length() - 5000); } }

    private static long mediaId(Context c, File f, boolean trashed) {
        java.util.LinkedHashSet<String> paths = new java.util.LinkedHashSet<>();
        paths.add(f.getAbsolutePath());
        try { paths.add(f.getCanonicalPath()); } catch (Exception ignored) { }   // /sdcard/.. vs /storage/emulated/0/..
        for (String p : paths) {
            try {
                android.os.Bundle b = new android.os.Bundle();
                b.putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, "_data=?");
                b.putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, new String[]{p});
                b.putInt(android.provider.MediaStore.QUERY_ARG_MATCH_TRASHED, trashed ? android.provider.MediaStore.MATCH_ONLY : android.provider.MediaStore.MATCH_EXCLUDE);
                try (android.database.Cursor q = c.getContentResolver().query(filesUri(), new String[]{"_id"}, b, null)) {
                    if (q != null && q.moveToFirst()) return q.getLong(0);
                }
            } catch (Exception ignored) { Utils.log(ignored); }
        }
        return -1;
    }

    /** the file is not in MediaStore yet (new download, copied file ...): index it now and wait (max 4 s) so it can be trashed properly */
    private static void scanNow(Context c, File f) {
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        try {
            android.media.MediaScannerConnection.scanFile(c, new String[]{f.getAbsolutePath()}, null, (p, u) -> done.countDown());
            done.await(4, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception ignored) { Utils.log(ignored); }
    }

    /** is this MediaStore row really in the trash now? (the answer comes from the database, not from guessing with file names) */
    @android.annotation.SuppressLint("NewApi")
    private static boolean rowTrashed(Context c, long id) {
        try {
            android.os.Bundle b = new android.os.Bundle();
            b.putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, "_id=?");
            b.putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, new String[]{String.valueOf(id)});
            b.putInt(android.provider.MediaStore.QUERY_ARG_MATCH_TRASHED, android.provider.MediaStore.MATCH_ONLY);
            try (android.database.Cursor q = c.getContentResolver().query(filesUri(), new String[]{"_id"}, b, null)) {
                return q != null && q.moveToFirst();
            }
        } catch (Exception ignored) { Utils.log(ignored); }
        return false;
    }

    /** true when the file went to the system trash (the one Gallery and the phone's own file manager show) */
    @android.annotation.SuppressLint("NewApi")
    static boolean sysTrash(Context c, File f) {
        if (Build.VERSION.SDK_INT < 30 || !f.isFile()) return false;
        try {
            long id = mediaId(c, f, false);
            dbg("sysTrash " + f + " id=" + id);
            if (id < 0) { scanNow(c, f); id = mediaId(c, f, false); dbg("  after scan id=" + id); }   // not indexed yet: index it first, then trash it
            if (id < 0) return false;
            Uri row = android.content.ContentUris.withAppendedId(filesUri(), id);
            android.content.ContentValues v = new android.content.ContentValues();
            v.put("is_trashed", 1);
            int n = c.getContentResolver().update(row, v, null, null);
            dbg("  update rows=" + n + " trashedNow=" + rowTrashed(c, id) + " existsAtOldPath=" + f.exists());
            if (n > 0 && rowTrashed(c, id)) return true;   // MediaStore itself says: it is in the trash
            if (n > 0) { v.put("is_trashed", 0); c.getContentResolver().update(row, v, null, null); }   // did not take: undo, use our own bin
        } catch (Exception ignored) { Utils.log(ignored); }
        return false;
    }

    // real name + MediaStore address of every trashed file the Bin listed: viewers / Glide use them instead of the ".trashed-123-" path
    static final java.util.Map<String, String> REAL = new java.util.concurrent.ConcurrentHashMap<>();
    static final java.util.Map<String, Uri> URIS = new java.util.concurrent.ConcurrentHashMap<>();

    /** the name a person knows the file by (a trashed file is stored as ".trashed-<n>-<name>" or even without an extension) */
    static String realNameOf(File f) {
        String n = f.getName();
        String r = REAL.get(f.getAbsolutePath());
        if (r != null && !r.isEmpty()) return r;
        if (TRASHED.matcher(n).matches()) return readableName(f, null, null, null);
        String c = cleanTemp(n);
        if (!c.equals(n) && inBinFolder(f.getPath())) return c;
        return n;
    }

    /** a trashed file gets a stand-in with its REAL name (a link, no copy) so the image / video / PDF / text viewers recognise the type and
     *  show the real content. Not a trashed file: returned as is. If the path can't be read, the MediaStore address is copied instead. */
    static File viewable(Context c, File f) {
        if (f == null) return null;
        String real = realNameOf(f);
        if (real.equals(f.getName())) return f;
        try {
            File dir = new File(c.getCacheDir(), "binview/" + Integer.toHexString(f.getAbsolutePath().hashCode()));
            dir.mkdirs();
            File l = new File(dir, real.replace('/', '_'));
            try { java.nio.file.Files.deleteIfExists(l.toPath()); } catch (Exception ignored) { }
            try { android.system.Os.symlink(f.getAbsolutePath(), l.getAbsolutePath()); } catch (Throwable ignored) { Utils.log(ignored); }
            if (l.exists() && l.canRead()) return l;
            try { java.nio.file.Files.deleteIfExists(l.toPath()); } catch (Exception ignored) { }
            Uri u = URIS.get(f.getAbsolutePath());
            if (u != null) {   // the path is closed to us: ask MediaStore for the bytes
                try (InputStream in = c.getContentResolver().openInputStream(u); OutputStream out = new FileOutputStream(l)) {
                    byte[] buf = new byte[64 * 1024]; int r;
                    while (in != null && (r = in.read(buf)) > 0) out.write(buf, 0, r);
                }
                if (l.length() > 0) return l;
            }
        } catch (Throwable t) { Utils.log(t); }
        return f;
    }

    private static long lastOwnBinToast;
    /** the phone's own bin could not take it: say so once, so nobody wonders why it is missing there */
    private static void tellOwnBin(final Context c, boolean folder) {
        // no message: the Bin row at the bottom of the screen is enough
    }

    /** everything in the system trash (this app's deletes + Gallery / other apps'), newest first once sorted by the caller */
    @android.annotation.SuppressLint("NewApi")
    static List<FileItem> sysTrashItems(Context c) {
        List<FileItem> out = new ArrayList<>();
        if (Build.VERSION.SDK_INT < 30) return out;
        // standard way: ask MediaStore for the rows with is_trashed = 1 (MATCH_ONLY). Its DISPLAY_NAME is the ORIGINAL name (the ".trashed-<expiry>-"
        // prefix only exists in the path), TITLE the original title. The Files table and the typed tables are all asked, rows are merged by path.
        Uri[] uris = {filesUri(), android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI};
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        long now = System.currentTimeMillis();
        for (Uri u : uris) {
            try {
                android.os.Bundle b = new android.os.Bundle();
                b.putInt(android.provider.MediaStore.QUERY_ARG_MATCH_TRASHED, android.provider.MediaStore.MATCH_ONLY);
                try (android.database.Cursor q = c.getContentResolver().query(u,
                        new String[]{"_data", "_display_name", "date_expires", "title", "mime_type", "_id"}, b, null)) {
                    while (q != null && q.moveToNext()) {
                        String p = q.getString(0);
                        if (p == null) continue;
                        File f = new File(p);
                        String dn = q.getString(1);
                        if (!f.isFile()) { f = findTrashed(f, dn); if (f == null) continue; }   // the row points at the old name: the trashed copy sits next to it
                        if (!seen.add(f.getAbsolutePath())) continue;
                        FileItem i = FileItem.of(f);
                        // MediaStore's own DISPLAY_NAME first (it is the original name); only a name that still carries the prefix is cleaned
                        String n = dn != null && !dn.isEmpty() ? trashedName(dn) : trashedName(f.getName());
                        if (isJunkName(n)) n = readableName(f, dn, q.getString(3), q.getString(4));
                        else if (ext(n).isEmpty()) n = readableName(f, n, null, q.getString(4));
                        i.name = n;
                        try { if (!q.isNull(5)) i.uri = android.content.ContentUris.withAppendedId(u, q.getLong(5)); } catch (Exception ignored) { }
                        REAL.put(f.getAbsolutePath(), n);
                        if (i.uri != null) URIS.put(f.getAbsolutePath(), i.uri);
                        long exp = q.getLong(2) * 1000;
                        i.deleted = exp > 0 ? Math.min(now, exp - BIN_DAYS * DAY) : f.lastModified();
                        out.add(i);
                    }
                }
            } catch (Exception ignored) { Utils.log(ignored); }
        }
        return out;
    }

    @android.annotation.SuppressLint("NewApi")
    private static File sysRestore(Context c, File binned) {
        File dir = binned.getParentFile();
        String raw = stripTrash(binned.getName());   // MediaStore puts the file back under this name
        String real = trashedName(binned.getName());   // the name it should have
        String shown = REAL.get(binned.getAbsolutePath());
        if (shown != null && !shown.isEmpty()) real = shown;
        File back = null;
        try {
            long id = mediaId(c, binned, true);
            if (id >= 0) {
                android.content.ContentValues v = new android.content.ContentValues();
                v.put("is_trashed", 0);
                android.os.Bundle b = new android.os.Bundle();
                b.putInt(android.provider.MediaStore.QUERY_ARG_MATCH_TRASHED, android.provider.MediaStore.MATCH_INCLUDE);
                if (c.getContentResolver().update(android.content.ContentUris.withAppendedId(filesUri(), id), v, b) > 0) {
                    File f = new File(dir, raw);
                    if (f.exists()) back = f;
                }
            }
        } catch (Exception ignored) { Utils.log(ignored); }
        if (back == null && binned.exists() && dir != null) {   // MediaStore did not bring it back: rename it ourselves
            File dst = unique(dir, real);
            if (binned.renameTo(dst)) { scanPaths(c, binned.getAbsolutePath(), dst.getAbsolutePath()); return dst; }
            return null;
        }
        if (back == null) return null;
        if (!back.getName().equals(real) && dir != null) {   // "<digits>_name_temp" -> "name"
            File dst = unique(dir, real);
            if (back.renameTo(dst)) { scanPaths(c, back.getAbsolutePath(), dst.getAbsolutePath()); back = dst; }
        } else scanPaths(c, back.getAbsolutePath());
        return back;
    }

    /** tell MediaStore (Gallery, the phone's file manager) about moved / restored files: old paths disappear, new ones appear */
    private static void scanPaths(Context c, String... paths) {
        try { android.media.MediaScannerConnection.scanFile(c, paths, null, null); } catch (Exception ignored) { Utils.log(ignored); }
    }

    @android.annotation.SuppressLint("NewApi")
    private static void sysDelete(Context c, File binned) {
        try {
            long id = mediaId(c, binned, true);
            if (id >= 0) {
                android.os.Bundle b = new android.os.Bundle();
                b.putInt(android.provider.MediaStore.QUERY_ARG_MATCH_TRASHED, android.provider.MediaStore.MATCH_INCLUDE);
                c.getContentResolver().delete(android.content.ContentUris.withAppendedId(filesUri(), id), b);
            }
        } catch (Exception ignored) { Utils.log(ignored); }
        if (binned.exists()) binned.delete();
    }

    /** moves f to the bin: files into the system trash (visible in the phone's recycle bin too), the rest into .FilesBin */
    static boolean moveToBin(Context c, File f) throws IOException {
        if (sysTrash(c, f)) return true;
        final boolean folder = f.isDirectory();
        File bin = binDir(c);
        String id = String.valueOf(System.currentTimeMillis()) + "_" + (int) (Math.random() * 9999);
        File slot = new File(bin, id); slot.mkdirs();
        File t = new File(slot, f.getName());
        File meta = new File(bin, id + ".meta");
        // the note about where it came from is written FIRST: a crash halfway can never leave a file in the bin that can't be restored
        try (PrintWriter w = new PrintWriter(new FileWriter(meta))) {
            w.println(f.getAbsolutePath()); w.println(System.currentTimeMillis());
        }
        try {
            if (!f.renameTo(t)) { copyRec(f, slot); deleteRec(f); }
        } catch (IOException | RuntimeException e) {
            deleteRec(slot); meta.delete();
            throw e;
        }
        if (Build.VERSION.SDK_INT >= 30) tellOwnBin(c, folder);
        return false;
    }

    /** Gallery / other apps trash files in place as ".trashed-<expiry>-<name>". MediaStore does not always list them to us, so the usual
     *  media folders are also walked for such files (those already found through MediaStore are skipped). */
    private static void addFsTrashed(Context c, List<FileItem> out) {
        try {
            java.util.HashSet<String> have = new java.util.HashSet<>();
            for (FileItem i : out) if (i.file != null) have.add(i.file.getAbsolutePath());
            File root = Environment.getExternalStorageDirectory();
            String[] tops = {"DCIM", "Pictures", "Movies", "Music", "Download", "Documents", "Recordings", "Podcasts", "Audiobooks", "Ringtones", "Alarms", "Notifications"};
            List<File> dirs = new ArrayList<>();
            dirs.add(root);
            for (String t : tops) dirs.add(new File(root, t));
            File[] all = root.listFiles();
            if (all != null) for (File d : all) if (d.isDirectory() && !d.getName().equals("Android") && !isBinRoot(d) && !dirs.contains(d)) dirs.add(d);
            long now = System.currentTimeMillis();
            for (File d : dirs) walkTrashed(d, d == root ? 0 : 3, now, have, out);
        } catch (Exception ignored) { Utils.log(ignored); }
    }
    private static void walkTrashed(File dir, int depth, long now, java.util.HashSet<String> have, List<FileItem> out) {
        File[] k = dir.listFiles();
        if (k == null) return;
        for (File f : k) {
            String n = f.getName();
            if (f.isFile()) {
                java.util.regex.Matcher m = TRASHED.matcher(n);
                if (!m.matches() || !have.add(f.getAbsolutePath())) continue;
                FileItem i = FileItem.of(f);
                i.name = readableName(f, null, null, null);
                REAL.put(f.getAbsolutePath(), i.name);
                long exp = 0;
                try {
                    java.util.regex.Matcher em = java.util.regex.Pattern.compile("^\\.(?:trashed|pending)-+(-?\\d+)-").matcher(n);
                    if (em.find()) exp = Long.parseLong(em.group(1)) * 1000;
                } catch (Exception ignored) { Utils.log(ignored); }
                i.deleted = exp > 0 ? Math.min(now, exp - BIN_DAYS * DAY) : f.lastModified();
                out.add(i);
            } else if (depth > 0 && f.isDirectory() && !n.equals("Android") && !isBinRoot(f)) {
                walkTrashed(f, depth - 1, now, have, out);
            }
        }
    }

    /** bin contents as items (expired ones are purged first) */
    private static final Object BIN_LOCK = new Object();
    /** one Bin listing / purge at a time (the screen, the Home card and a restore could otherwise run into each other) */
    /** the Bin list of the last listing (also made at app start): the Bin screen shows it at once, the fresh listing follows quietly - no spinner after every app start */
    static volatile List<FileItem> lastBin;
    static List<FileItem> binItems(Context c) { synchronized (BIN_LOCK) { List<FileItem> l = binItemsImpl(c); lastBin = new ArrayList<>(l); return l; } }
    private static List<FileItem> binItemsImpl(Context c) {
        purgeBin(c);
        List<FileItem> out = new ArrayList<>();
        File bin = binDir(c);
        File[] slots = bin.listFiles();
        if (slots != null) for (File s : slots) {
            if (!s.isDirectory()) continue;
            File[] k = s.listFiles();
            if (k == null || k.length == 0) { deleteRec(s); new File(bin, s.getName() + ".meta").delete(); continue; }
            File meta = new File(bin, s.getName() + ".meta");
            FileItem i = FileItem.of(k[0]);
            long t = metaTime(meta);
            i.deleted = t > 0 ? t : s.lastModified();
            out.add(i);
        }
        for (File lb : foreignBins()) {
        File[] ls = lb.listFiles();
        if (ls != null) for (File s : ls) {   // other recycle folder: <name>.meta (original path + time) when there is one, otherwise the entry itself
            if (binNote(s)) continue;
            File meta = new File(lb, s.getName() + ".meta");
            FileItem i;
            if (s.isDirectory() && meta.exists()) {
                File[] k = s.listFiles();
                if (k == null || k.length == 0) continue;
                i = FileItem.of(k[0]);
            } else i = FileItem.of(s);
            long t = meta.exists() ? metaTime(meta) : 0;
            String orig = meta.exists() ? metaPath(meta) : null;
            if (orig != null && !orig.isEmpty() && isJunkName(i.name)) i.name = new File(orig).getName();   // the older recycler stored a made-up name: the note has the real one
            else i.name = cleanTemp(i.name);   // "<digits>_<name>_temp" of the phone's own file manager
            if (i.file != null) REAL.put(i.file.getAbsolutePath(), i.name);
            i.deleted = t > 0 ? t : s.lastModified();
            out.add(i);
        }
        }
        out.addAll(sysTrashItems(c));
        addFsTrashed(c, out);
        // the same file can come twice (two MediaStore rows / MediaStore + folder walk). The list uses the path as stable id, so a
        // duplicate makes RecyclerView throw as soon as a row is selected (notifyItemChanged) - every path is kept only once
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (java.util.Iterator<FileItem> it = out.iterator(); it.hasNext(); ) {
            FileItem i = it.next();
            if (i.file == null || !seen.add(i.file.getAbsolutePath())) { it.remove(); continue; }
            String cn = cleanTemp(i.name);
            if (cn != null && !cn.equals(i.name)) { i.name = cn; REAL.put(i.file.getAbsolutePath(), cn); }
        }
        Collections.sort(out, (a, b) -> Long.compare(b.deleted, a.deleted));
        return out;
    }
    /** same list as the Bin screen, so the number on the Home card always matches what the Bin shows */
    static int binCount(Context c) { return binItems(c).size(); }
    static void purgeBin(Context c) {
        File bin = binDir(c);
        File[] slots = bin.listFiles();
        if (slots == null) return;
        long now = System.currentTimeMillis();
        for (File s : slots) {
            if (!s.isDirectory()) continue;
            File meta = new File(bin, s.getName() + ".meta");
            long t = metaTime(meta);
            if (t == 0) t = s.lastModified();
            if (now - t > BIN_DAYS * DAY) { deleteRec(s); meta.delete(); }
        }
    }
    /** where a binned file came from (its path before it was deleted); null when that is not known */
    static String binOrigPath(Context c, File binned) {
        try {
            File parent = binned.getParentFile();
            if (parent == null) return null;
            if (isSysTrashed(c, binned)) return new File(parent, stripTrash(binned.getName())).getAbsolutePath();   // trashed in place: same folder, prefix cut off
            boolean loose = isBinRoot(parent);
            File meta = loose ? new File(parent, binned.getName() + ".meta") : new File(parent.getParentFile(), parent.getName() + ".meta");
            return meta.exists() ? metaPath(meta) : null;
        } catch (Throwable t) { Utils.log(t); return null; }
    }
    /** binned = the file/folder inside its slot; returns the restored file (or null) */
    static File restoreFromBin(Context c, File binned) throws IOException {
        return restoreFromBin0(c, binned);
    }
    private static File restoreFromBin0(Context c, File binned) throws IOException {
        if (isSysTrashed(c, binned)) return sysRestore(c, binned);
        File parent = binned.getParentFile();
        boolean loose = isBinRoot(parent);   // an entry that sits straight in the older recycle folder (no slot folder around it)
        File slot = loose ? null : parent;
        File meta = loose ? new File(parent, binned.getName() + ".meta") : new File(slot.getParentFile(), slot.getName() + ".meta");
        String orig = meta.exists() ? metaPath(meta) : null;
        File dir = orig == null ? downloads() : new File(orig).getParentFile();
        if (dir == null) dir = downloads();
        dir.mkdirs();
        String realName = orig != null && isJunkName(binned.getName()) ? new File(orig).getName() : cleanTemp(binned.getName());
        File dst = unique(dir, realName);
        String from = binned.getAbsolutePath();
        if (!binned.renameTo(dst)) { File n = copyRec(binned, dir); if (n == null) return null; deleteRec(binned); dst = n; }
        if (slot != null) deleteRec(slot);
        meta.delete();
        scanPaths(c, from, dst.getAbsolutePath());
        return dst;
    }
    /** "Undo" after a move to the Bin: puts back the binned items whose original path is in origs (each path once, the newest binned one); returns how many came back */
    static int undoBin(Context c, java.util.Set<String> origs) {
        int n = 0;
        java.util.Set<String> left = new java.util.HashSet<>(origs);
        List<FileItem> all = new ArrayList<>(binItems(c));
        Collections.sort(all, (a, b) -> Long.compare(b.deleted, a.deleted));
        for (FileItem i : all) {
            if (left.isEmpty()) break;
            if (i.file == null) continue;
            String o = binOrigPath(c, i.file);
            if (o == null || !left.contains(o)) continue;
            try { if (restoreFromBin(c, i.file) != null) { n++; left.remove(o); } } catch (Throwable t) { Utils.log(t); }
        }
        return n;
    }
    static void deleteFromBin(Context c, File binned) {
        if (isSysTrashed(c, binned)) { sysDelete(c, binned); return; }
        File parent = binned.getParentFile();
        if (isBinRoot(parent)) { new File(parent, binned.getName() + ".meta").delete(); deleteRec(binned); return; }
        new File(parent.getParentFile(), parent.getName() + ".meta").delete();
        deleteRec(parent);
    }
    static void emptyBin(Context c) {
        File[] s = binDir(c).listFiles();
        if (s != null) for (File f : s) if (!f.getName().equals(".nomedia")) deleteRec(f);
        for (File lb : foreignBins()) {
            File[] ls = lb.listFiles();
            if (ls != null) for (File f : ls) if (!binNote(f)) deleteRec(f);
        }
        for (FileItem i : sysTrashItems(c)) sysDelete(c, i.file);
    }

    // ---------- Google Files style palette ----------
    // card = colorSurface, background = surface tinted with 8% primary, in light AND dark (verified against Google Files: #131318 / #21212B, #0E1514 / #172423)
    static boolean isNight(Context c) {
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }
    static int surface(Context c) { return MaterialColors.getColor(c, com.google.android.material.R.attr.colorSurface, 0xFFFFFFFF); }
    static int primary(Context c) { return MaterialColors.getColor(c, androidx.appcompat.R.attr.colorPrimary, 0xFF006D3B); }
    static int bgColor(Context c) {
        return MaterialColors.layer(surface(c), primary(c), 0.08f); // same in light + dark (matches Google Files)
    }
    /** closes the soft keyboard (if open) so a bottom card / sheet can come up in its place */
    /** input dialogs: focus the field and bring the keyboard up as soon as the dialog is on screen */
    static void showKeyboard(final android.app.Dialog d, final android.widget.EditText et) {
        if (d.getWindow() != null) d.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        et.requestFocus();
        et.postDelayed(() -> {
            try {
                android.view.inputmethod.InputMethodManager m = (android.view.inputmethod.InputMethodManager) et.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
                if (m != null && d.isShowing()) m.showSoftInput(et, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
            } catch (Exception ignored) { Utils.log(ignored); }
        }, 200);
    }

    static void hideKeyboard(Activity a) {
        try {
            View f = a.getCurrentFocus();
            if (f == null) f = a.getWindow().getDecorView();
            android.view.inputmethod.InputMethodManager m = (android.view.inputmethod.InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (m != null) m.hideSoftInputFromWindow(f.getWindowToken(), 0);
            WindowCompat.getInsetsController(a.getWindow(), a.getWindow().getDecorView())
                    .hide(androidx.core.view.WindowInsetsCompat.Type.ime());
        } catch (Exception ignored) { Utils.log(ignored); }
    }

    /**
     * Closes the keyboard for good with ONE call: hides it, and moves the focus off the text field onto the screen itself,
     * so the cursor is gone, nothing can re-open the keyboard, and the next Back press goes to the screen (not to the field).
     */
    static void dropFocus(Activity a, View field) {
        try {
            android.view.inputmethod.InputMethodManager m = (android.view.inputmethod.InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE);
            View tokenView = field != null && field.getWindowToken() != null ? field : a.getWindow().getDecorView();
            if (m != null) m.hideSoftInputFromWindow(tokenView.getWindowToken(), 0);
            WindowCompat.getInsetsController(a.getWindow(), a.getWindow().getDecorView()).hide(androidx.core.view.WindowInsetsCompat.Type.ime());
            if (field != null) field.clearFocus();
            android.view.ViewGroup content = a.findViewById(android.R.id.content);
            if (content != null) {   // the screen itself takes the focus (a text field can't grab it back)
                int old = content.getDescendantFocusability();
                content.setDescendantFocusability(android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS);
                content.setFocusableInTouchMode(true);
                content.requestFocus();
                content.setDescendantFocusability(old);
            }
        } catch (Exception ignored) { Utils.log(ignored); }
    }

    /**
     * Call from an activity's dispatchTouchEvent: a finger going down OUTSIDE the text field being edited (the whole search bar
     * counts as inside, so its icon / clear button still work) takes the cursor and the keyboard away. The tap itself still goes through.
     */
    static void dropFocusOnOutsideTap(Activity a, android.view.MotionEvent e) {
        try {
            if (e.getActionMasked() != android.view.MotionEvent.ACTION_DOWN) return;
            View f = a.getCurrentFocus();
            if (!(f instanceof android.widget.EditText)) return;
            View box = f.getParent() instanceof View ? (View) f.getParent() : f;
            int[] l = new int[2]; box.getLocationOnScreen(l);
            float x = e.getRawX(), y = e.getRawY();
            if (x >= l[0] && x <= l[0] + box.getWidth() && y >= l[1] && y <= l[1] + box.getHeight()) return;
            dropFocus(a, f);
        } catch (Exception ignored) { Utils.log(ignored); }
    }

    /** is the keyboard really on screen? (API 30+: asked from the window; older phones can't tell, so a focused field counts) */
    static boolean keyboardUp(Activity a, View field) {
        if (Build.VERSION.SDK_INT >= 30) {
            androidx.core.view.WindowInsetsCompat w = androidx.core.view.ViewCompat.getRootWindowInsets(a.getWindow().getDecorView());
            return w != null && w.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime());
        }
        return field != null && field.hasFocus();
    }

    static int cardColor(Context c) { return surface(c); }
    /** internal-storage card: surface tinted with the theme colour, so it reads as the hero card of the home screen */
    static int storageCardColor(Context c) { return MaterialColors.layer(surface(c), primary(c), isNight(c) ? 0.14f : 0.10f); }

    /** inner pages (folders, search): one flat, clean surface from the status bar down to the list */
    static int barColor(Context c) { return surface(c); }
    static int bodyColor(Context c) { return surface(c); }
    /** the "N selected" heading: horizontal view uses the clearer primary container tone (the secondary container looked grey) */
    static int selHeadColor(Context c, int fallback) {
        return MaterialColors.getColor(c, isLand(c) ? com.google.android.material.R.attr.colorPrimaryContainer : com.google.android.material.R.attr.colorSecondaryContainer, fallback);
    }
    /** background of every search capsule: the theme's own surface (the same tone as the cards - light in light mode, dark in dark mode) */
    static int searchBg(Context c) { return surface(c); }
    /** raised bits on those pages (paste bar, action bar, sheets): a soft tonal step above the surface */
    static int raisedColor(Context c) {
        return MaterialColors.getColor(c, com.google.android.material.R.attr.colorSurfaceContainerHigh, surface(c));
    }
    /** horizontal Home: height (px) of the storage hero card - as tall as the screen allows (the short side of a phone is small), never taller than 250 dp */
    static int landHeroPx(Context c, boolean dotsHidden) {
        float hdp = c.getResources().getConfiguration().screenHeightDp;
        float dp = Math.max(150f, Math.min(250f, hdp - 108f - (dotsHidden ? 0f : 14f)));
        return Math.round(dp * c.getResources().getDisplayMetrics().density);
    }
    /** horizontal Home: height (px) of the two storage cards together (Device storage above, Other storages below) - as much as the short screen allows */
    static int landStackPx(Context c) {
        float hdp = c.getResources().getConfiguration().screenHeightDp;
        float dp = Math.max(200f, Math.min(300f, hdp - 96f));
        return Math.round(dp * c.getResources().getDisplayMetrics().density);
    }
    /** horizontal Home: columns of the tile grid on the right (about 165 dp per tile, 2 to 4 columns) */
    static int landTileCols(Context c) {
        float w = c.getResources().getConfiguration().screenWidthDp;
        float right = (w - 64f) * 0.56f;   // minus the side rail, the right part of the board
        return Math.max(2, Math.min(4, (int) (right / 165f)));
    }

    // ---------------- horizontal view: the selection actions as a card on the right edge ----------------
    /** layout of one selection action: horizontal view = icon over label in the right-side card, vertical view = the bottom bar's button */
    static int selItemRes(Context c) { return isLand(c) ? R.layout.item_sel_side : R.layout.item_sel_action; }
    /** the three dots of "More": lying (horizontal) in the right-side panel of the horizontal view, standing in the bottom bar of the vertical view */
    static int moreIcon(Context c) { return isLand(c) ? R.drawable.ic_more_horiz : R.drawable.ic_more; }
    /** the width of the right-side panel's own buttons (the system bar on the right comes on top of it) */
    static int sidePanelW(Context c) { return Math.round(84 * c.getResources().getDisplayMetrics().density); }

    /** system bars + camera cut-out of the window right now (zero when unknown) */
    static androidx.core.graphics.Insets barInsets(View v) {
        try {
            androidx.core.view.WindowInsetsCompat r = androidx.core.view.ViewCompat.getRootWindowInsets(v);
            if (r != null) return r.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() | androidx.core.view.WindowInsetsCompat.Type.displayCutout());
        } catch (RuntimeException e) { log(e); }
        return androidx.core.graphics.Insets.NONE;
    }

    /**
     * Horizontal view: the selection panel must reach the top and the bottom of the screen (behind the status bar and the navigation bar) and the right edge.
     * The screens pad their content by the bars and EdgeFix paints two strips over the bar areas, so a panel inside the layout stops at the bars.
     * This moves the panel into the window's top level (above those strips); Android 10+ only (older versions keep it in the layout, flush and full height).
     */
    static void liftPanel(Activity a, View bar) {
        if (bar == null || !isLand(a) || android.os.Build.VERSION.SDK_INT < 29) return;
        View dv = a.getWindow().getDecorView();
        if (!(dv instanceof ViewGroup)) return;
        if (bar.getParent() instanceof ViewGroup) ((ViewGroup) bar.getParent()).removeView(bar);
        ((ViewGroup) dv).addView(bar, new android.widget.FrameLayout.LayoutParams(sidePanelW(a), ViewGroup.LayoutParams.MATCH_PARENT, android.view.Gravity.END));
    }
    /** a ready made right-side panel (sel_bar > sel_row), lifted to the top level when possible, otherwise added to the given parent */
    static com.google.android.material.card.MaterialCardView newPanel(Activity a, android.widget.FrameLayout fallback) {
        com.google.android.material.card.MaterialCardView bar = (com.google.android.material.card.MaterialCardView) a.getLayoutInflater().inflate(R.layout.view_sel_panel, fallback, false);
        bar.setCardBackgroundColor(raisedColor(a));
        if (android.os.Build.VERSION.SDK_INT >= 29 && a.getWindow().getDecorView() instanceof ViewGroup)
            ((ViewGroup) a.getWindow().getDecorView()).addView(bar, new android.widget.FrameLayout.LayoutParams(sidePanelW(a), ViewGroup.LayoutParams.MATCH_PARENT, android.view.Gravity.END));
        else fallback.addView(bar, new android.widget.FrameLayout.LayoutParams(sidePanelW(a), ViewGroup.LayoutParams.MATCH_PARENT, android.view.Gravity.END));
        return bar;
    }

    /**
     * Horizontal view only: the selection panel slides in from the right edge (right to left) while the content makes room for it, and slides back out.
     * bar = the panel (sel_bar), content = the view that holds the screen (its right padding makes the room). Safe to call again while it is moving.
     */
    static void sidePanel(final View bar, final View content, final boolean show) {
        if (bar == null) return;
        final Context c = bar.getContext();
        final int w = sidePanelW(c);
        Object on = bar.getTag(R.id.fm_side_on);
        if (on != null && ((Boolean) on) == show && (show ? bar.getVisibility() == View.VISIBLE : bar.getVisibility() != View.VISIBLE)) return;
        bar.setTag(R.id.fm_side_on, show);
        bar.animate().cancel();
        if (show) {
            // the colour reaches the top, the bottom and the right edge: the panel is as wide as its buttons + the bar on the right, its buttons stay clear of the bars
            androidx.core.graphics.Insets s = barInsets(bar);
            ViewGroup.LayoutParams lp = bar.getLayoutParams();
            if (lp != null && lp.width != w + s.right) { lp.width = w + s.right; bar.setLayoutParams(lp); }
            if (bar instanceof com.google.android.material.card.MaterialCardView) ((com.google.android.material.card.MaterialCardView) bar).setContentPadding(0, s.top, s.right, s.bottom);
            if (bar.getVisibility() != View.VISIBLE) {
                bar.setTranslationX(w + s.right); bar.setAlpha(1f); bar.setVisibility(View.VISIBLE);
                bar.bringToFront();   // above the strips that paint the status / navigation bar
            }
            // only the panel's translation moves (cheap, runs on the render thread): no fade, so no see-through gap while it comes
            bar.animate().translationX(0f).alpha(1f).setStartDelay(0).setDuration(300).setInterpolator(Motion.SOFT).start();
        } else {
            final float out = Math.max(bar.getWidth(), w);
            bar.animate().translationX(out).alpha(1f).setStartDelay(0).setDuration(240).setInterpolator(Motion.LEAVE)
                    .withEndAction(() -> { Object o = bar.getTag(R.id.fm_side_on); if (o == null || !((Boolean) o)) bar.setVisibility(View.GONE); }).start();
        }
        if (content == null) return;
        // The list used to be re-laid-out on EVERY frame of the slide (its right padding was animated): that is what made horizontal selection stutter.
        // Now the room is made ONCE (one layout pass); the panel itself slides over it with a plain translation.
        Object a0 = content.getTag(R.id.fm_side_pad);
        if (a0 instanceof android.animation.ValueAnimator) ((android.animation.ValueAnimator) a0).cancel();
        content.setTag(R.id.fm_side_pad, null);
        final int to = show ? w : 0;
        if (content.getPaddingRight() != to) content.setPadding(content.getPaddingLeft(), content.getPaddingTop(), to, content.getPaddingBottom());
    }

    /** number of grid columns that fits the screen: wide screens / tablets / landscape simply get more columns */
    static int cols(Context c, int minColDp, int min) {
        float w = c.getResources().getConfiguration().screenWidthDp;
        return Math.max(min, (int) (w / minColDp));
    }
    /** every grid view: the column count chosen in Settings > Grid size (3 or 4, 4 by default) */
    static int gridCols(Context c) {
        if (isLand(c)) return gridPrefLand(c);   // horizontal: 8 or 10 columns (Settings > Grid size) - portrait is untouched
        return prefs(c).getInt("grid_cols", 4) == 3 ? 3 : 4;
    }
    /** horizontal grid: 8 or 10 columns (10 by default) */
    static int gridPrefLand(Context c) { return prefs(c).getInt("grid_cols_land", 10) == 8 ? 8 : 10; }
    static void setGridColsLand(Context c, int n) { prefs(c).edit().putInt("grid_cols_land", n == 8 ? 8 : 10).apply(); }
    /** horizontal with the status bar hidden: a small comfortable gap at the very top instead of the (missing) status bar, so nothing sits on the screen edge */
    static int topGap(Context c) {
        return isLand(c) && Profile.hideStatusLand(c) ? Math.round(14 * c.getResources().getDisplayMetrics().density) : 0;
    }
    /** the 3 / 4 choice from Settings (portrait columns), whatever the orientation */
    static int gridPref(Context c) { return prefs(c).getInt("grid_cols", 4) == 3 ? 3 : 4; }
    /**
     * Split screen / pop-up window: a window that is wide and short (a phone's top half in split screen) is reported as "landscape" by the system,
     * and the horizontal layout (side rail, columns, two-sided cards) then came up although the phone is held upright.
     * Called from every screen's attachBaseContext: when the window is only a part of the display, the screen is told it is portrait,
     * so it uses the normal (vertical) layout. A phone really held horizontally and full screen keeps the horizontal mode.
     */
    static Context noSplitLand(Context base) {
        try {
            if (android.os.Build.VERSION.SDK_INT < 30) return base;
            android.content.res.Configuration c = base.getResources().getConfiguration();
            android.view.WindowManager wm = (android.view.WindowManager) base.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return base;
            android.graphics.Rect cur = wm.getCurrentWindowMetrics().getBounds(), max = wm.getMaximumWindowMetrics().getBounds();
            boolean part = cur.width() < max.width() * 0.9f || cur.height() < max.height() * 0.9f;
            if (!part) return base;   // full screen
            android.content.res.Configuration o = new android.content.res.Configuration(c);
            if (c.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) o.orientation = android.content.res.Configuration.ORIENTATION_PORTRAIT;
            // small floating window (smaller than the display both ways): same layout as full screen, everything scaled down (see FloatKit)
            if (cur.width() < max.width() * 0.9f && cur.height() < max.height() * 0.9f) FloatKit.shrink(o, c, cur, max);
            else if (o.orientation == c.orientation) return base;   // split screen in portrait: untouched
            return base.createConfigurationContext(o);
        } catch (Throwable t) { log(t); return base; }
    }
    /** the screen is held horizontally */
    static boolean isLand(Context c) { return c.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE; }
    static void setGridCols(Context c, int n) { prefs(c).edit().putInt("grid_cols", n == 3 ? 3 : 4).apply(); }
    /** wide screens show the list in two columns, phones in one */
    static int listCols(Context c) {
        float w = c.getResources().getConfiguration().screenWidthDp;
        if (isLand(c)) return Math.max(2, Math.min(4, (int) (w / 340)));   // horizontal: the list flows into several columns
        return w >= 720 ? 2 : 1;
    }
    /** horizontal: the window also fills the camera-cutout side, so the content really runs edge to edge (content itself stays clear of the notch) */
    private static int lastOri;   // orientation of the last screen that was built (0 = none yet)
    /** rotation (portrait <-> landscape): the wave plays on the screen that was just rebuilt */
    private static void rotationWave(final Activity a) {
        int now = a.getResources().getConfiguration().orientation;
        boolean turned = lastOri != 0 && lastOri != now;
        lastOri = now;
        if (!turned) return;
        a.getWindow().getDecorView().post(() -> { if (!a.isFinishing() && !a.isDestroyed()) { try { WaveView.play(a); } catch (Throwable t) { log(t); } } });
    }
    static void edgeToEdge(Activity a) {
        rotationWave(a);
        if (android.os.Build.VERSION.SDK_INT >= 28 && isLand(a)) {
            android.view.WindowManager.LayoutParams lp = a.getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            a.getWindow().setAttributes(lp);
        }
    }
    static void bars(Activity a, int top, int body) {
        boolean night = isNight(a);
        edgeToEdge(a);
        a.getWindow().setBackgroundDrawable(new ColorDrawable(body));
        a.getWindow().setStatusBarColor(top);
        a.getWindow().setNavigationBarColor(body);
        WindowInsetsControllerCompat c = WindowCompat.getInsetsController(a.getWindow(), a.getWindow().getDecorView());
        c.setAppearanceLightStatusBars(!night);
        c.setAppearanceLightNavigationBars(!night);
    }

    static void bars(Activity a) {
        boolean night = isNight(a);
        int bg = bgColor(a);
        edgeToEdge(a);
        a.getWindow().setBackgroundDrawable(new ColorDrawable(bg));
        a.getWindow().setStatusBarColor(bg);
        a.getWindow().setNavigationBarColor(bg);
        WindowInsetsControllerCompat c = WindowCompat.getInsetsController(a.getWindow(), a.getWindow().getDecorView());
        c.setAppearanceLightStatusBars(!night);
        c.setAppearanceLightNavigationBars(!night);
    }

    // ---------- change counter: lets screens know that files changed (so cached sizes / lists refresh) ----------
    static volatile long fsVersion = 0;
    static void touch() { fsVersion++; }

    /** files / folders the user just deleted: hidden from every list at once, until the real delete has finished */
    private static final java.util.Set<String> GONE = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<String, Boolean>());
    static void goneAdd(java.util.Collection<File> fs) { for (File f : fs) if (f != null) GONE.add(f.getAbsolutePath()); }
    static void goneRemove(java.util.Collection<File> fs) { for (File f : fs) if (f != null) GONE.remove(f.getAbsolutePath()); }
    static boolean anyGone() { return !GONE.isEmpty(); }
    /** the path itself or anything inside a hidden folder */
    static boolean isGone(String path) {
        if (path == null || GONE.isEmpty()) return false;
        if (GONE.contains(path)) return true;
        for (String g : GONE) if (path.startsWith(g + "/")) return true;
        return false;
    }

    // ---- the user is using the screen (any screen): background warm-ups wait instead of competing with the touch / scroll / animation ----
    private static volatile long lastUserTouch;
    static void userTouched() { lastUserTouch = android.os.SystemClock.uptimeMillis(); }
    static boolean userBusy() { return android.os.SystemClock.uptimeMillis() - lastUserTouch < 700; }
    /** a finger touched the screen within the last ms milliseconds */
    static boolean userBusy(long ms) { return android.os.SystemClock.uptimeMillis() - lastUserTouch < ms; }
    /** background threads only: sleeps while the screen is being touched (at most ~4 s per call, so a warm-up is only delayed, never starved) */
    static void politeWait() {
        for (int n = 0; n < 40 && userBusy(); n++) {
            try { Thread.sleep(100); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); return; }
        }
    }

    // ---------- zip / unzip ----------
    /** zips files/folders into out (entries are relative to each item's parent folder) */
    static void zip(List<File> src, File out) throws IOException {
        try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(new BufferedOutputStream(new FileOutputStream(out), 64 * 1024))) {
            byte[] buf = new byte[64 * 1024];
            java.util.Set<String> used = new java.util.HashSet<>();
            for (File f : src) {
                String nm = f.getName();
                for (int i = 1; !used.add(nm); i++) {   // two items with the same name (e.g. from search results) would make the zip fail
                    int dot = nm.lastIndexOf('.');
                    String b0 = f.getName(); dot = f.isFile() ? b0.lastIndexOf('.') : -1;
                    nm = dot > 0 ? b0.substring(0, dot) + " (" + i + ")" + b0.substring(dot) : b0 + " (" + i + ")";
                }
                zipAdd(z, f, nm, buf, out);
            }
        } catch (IOException e) { out.delete(); throw e; }
    }
    private static void zipAdd(java.util.zip.ZipOutputStream z, File f, String entry, byte[] buf, File out) throws IOException {
        if (f.equals(out)) return;
        if (f.isDirectory()) {
            if (isLink(f) && !entry.equals(f.getName())) return;   // a link to a folder could loop forever
            z.putNextEntry(new java.util.zip.ZipEntry(entry + "/")); z.closeEntry();
            File[] k = f.listFiles();
            if (k != null) for (File c : k) zipAdd(z, c, entry + "/" + c.getName(), buf, out);
        } else {
            java.util.zip.ZipEntry ze = new java.util.zip.ZipEntry(entry);
            ze.setTime(f.lastModified());
            z.putNextEntry(ze);
            try (InputStream in = new FileInputStream(f)) { int n; while ((n = in.read(buf)) > 0) z.write(buf, 0, n); }
            z.closeEntry();
        }
    }
    /** extracts zip into a new folder next to it (named like the zip); returns that folder */
    static File unzip(File zip) throws IOException { return unzip(zip, zip.getParentFile()); }

    /** extracts zip into a new folder (named like the zip) inside the given parent folder; returns that folder */
    static File unzip(File zip, File parent) throws IOException {
        String base = zip.getName();
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        File dest = unique(parent, base);
        dest.mkdirs();
        String root = dest.getCanonicalPath() + File.separator;
        final long room = parent.getUsableSpace() - (16L << 20);
        long written = 0; int entries = 0;
        try (java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(new BufferedInputStream(new FileInputStream(zip)))) {
            java.util.zip.ZipEntry e; byte[] buf = new byte[64 * 1024];
            while ((e = z.getNextEntry()) != null) {
                if (++entries > 200000) throw new IOException("Too many files in this zip");
                File t = new File(dest, e.getName().replace('\\', '/'));   // zips made on Windows use backslashes
                if (!t.getCanonicalPath().startsWith(root)) continue; // zip-slip guard
                if (e.isDirectory()) { t.mkdirs(); continue; }
                t.getParentFile().mkdirs();
                try (OutputStream o = new FileOutputStream(t)) {
                    int n;
                    while ((n = z.read(buf)) > 0) {
                        written += n;
                        if (written > room) throw new IOException("Not enough storage space");   // zip bombs / full storage stop here
                        o.write(buf, 0, n);
                    }
                }
                if (e.getTime() > 0) t.setLastModified(e.getTime());
            }
        } catch (IOException | RuntimeException ex) { deleteRec(dest); throw ex; }
        return dest;
    }
    static int countRec(File f) {
        File[] k = f.listFiles();
        if (k == null) return 0;
        int n = 0;
        for (File c : k) n += 1 + (c.isDirectory() && !isLink(c) ? countRec(c) : 0);
        return n;
    }
    static String kind(File f) {
        if (f.isDirectory()) return "Folder";
        String e = ext(f.getName());
        if (isImage(f.getName())) return "Image (" + e.toUpperCase(Locale.ROOT) + ")";
        if (isVideo(f.getName())) return "Video (" + e.toUpperCase(Locale.ROOT) + ")";
        if (isAudio(f.getName())) return "Audio (" + e.toUpperCase(Locale.ROOT) + ")";
        return e.isEmpty() ? "File" : e.toUpperCase(Locale.ROOT) + " file";
    }

    // ---------- "Recently opened" (search screen) ----------
    static void addRecent(Context c, File f) {
        List<String> l = new ArrayList<>();
        l.add(System.currentTimeMillis() + "\t" + f.getAbsolutePath());
        String old = prefs(c).getString("recent", "");
        for (String e : old.split("\n")) {
            int t = e.indexOf('\t');
            if (t < 0 || e.substring(t + 1).equals(f.getAbsolutePath())) continue;
            if (l.size() < 40) l.add(e);
        }
        prefs(c).edit().putString("recent", android.text.TextUtils.join("\n", l)).apply();
    }
    /** {opened-at millis, path} pairs, newest first */
    static List<String[]> recents(Context c) {
        List<String[]> r = new ArrayList<>();
        for (String e : prefs(c).getString("recent", "").split("\n")) {
            int t = e.indexOf('\t');
            if (t > 0) r.add(new String[]{e.substring(0, t), e.substring(t + 1)});
        }
        return r;
    }

    static void removeRecent(Context c, String path) {
        List<String> l = new ArrayList<>();
        for (String e : prefs(c).getString("recent", "").split("\n")) {
            int t = e.indexOf('\t');
            if (t > 0 && !e.substring(t + 1).equals(path)) l.add(e);
        }
        prefs(c).edit().putString("recent", android.text.TextUtils.join("\n", l)).apply();
    }
    // ---------- Recent page: files that were hidden by hand ("Remove from recent") ----------
    static Set<String> recentHidden(Context c) {
        Set<String> s = new HashSet<>();
        for (String e : prefs(c).getString("recent_hidden", "").split("\n")) if (!e.isEmpty()) s.add(e);
        return s;
    }
    static void hideRecent(Context c, Collection<String> paths) {
        List<String> l = new ArrayList<>(recentHidden(c));
        for (String p : paths) if (!l.contains(p)) l.add(p);
        while (l.size() > 2000) l.remove(0);
        prefs(c).edit().putString("recent_hidden", android.text.TextUtils.join("\n", l)).apply();
    }
    static void clearRecents(Context c) { prefs(c).edit().remove("recent").apply(); }

    // ---------- search categories: 0 Images, 1 Videos, 2 Audio, 3 Documents, 4 Other ----------
    static final String[] CAT_NAMES = {"Images", "Videos", "Audio", "Documents", "Other"};
    static final List<String> DOCS = Arrays.asList("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "rtf", "odt", "ods", "epub", "odp", "odg", "json", "xml", "html", "htm", "md", "log", "docm", "xlsm", "pptm", "dot", "dotx", "dotm", "xlt", "xltx", "xlsb", "pot", "potx", "pps", "ppsx", "pages", "numbers", "key", "tex", "tsv", "wps", "djvu", "mobi", "azw3", "fb2", "xps", "oxps", "sql", "vcf", "ics", "yaml", "yml", "ini");
    static int catOf(String name, boolean dir) {
        if (dir) return 4;
        if (isImage(name)) return 0;
        if (isVideo(name)) return 1;
        if (isAudio(name)) return 2;
        if (DOCS.contains(ext(name))) return 3;
        return 4;
    }

    /** device style sizes: "252 kB", "91.73 kB", "76.64 MB" */
    static String size(Context c, long b) { return android.text.format.Formatter.formatFileSize(c, b); }

    /** "just now", "5 minutes ago", "1 hour ago", "Yesterday", "10 Sept" */
    static String ago(long ms) {
        long d = System.currentTimeMillis() - ms;
        if (d < 60_000) return "just now";
        if (d < 3_600_000) { long m = d / 60_000; return m + (m == 1 ? " minute ago" : " minutes ago"); }
        if (d < DAY) { long h = d / 3_600_000; return h + (h == 1 ? " hour ago" : " hours ago"); }
        Calendar a = Calendar.getInstance(), b = Calendar.getInstance(); b.setTimeInMillis(ms);
        Calendar y = Calendar.getInstance();   // calendar "yesterday", not "less than 48 hours ago"
        y.set(Calendar.HOUR_OF_DAY, 0); y.set(Calendar.MINUTE, 0); y.set(Calendar.SECOND, 0); y.set(Calendar.MILLISECOND, 0);
        long startToday = y.getTimeInMillis();
        if (ms >= startToday - DAY && ms < startToday) return "Yesterday";
        String pat = a.get(Calendar.YEAR) == b.get(Calendar.YEAR) ? "d MMM" : "d MMM yyyy";
        return new java.text.SimpleDateFormat(pat, Locale.getDefault()).format(new Date(ms));
    }

    /** the real QuickChat launcher icon (falls back to the bundled one) */
    static android.graphics.drawable.Drawable qcIcon(Context c) {
        try { return c.getPackageManager().getApplicationIcon(QC_PKG); }
        catch (Exception e) { return androidx.appcompat.content.res.AppCompatResources.getDrawable(c, R.drawable.ic_quickchat); }
    }
}
