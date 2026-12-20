package com.fm.files;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import androidx.core.content.ContextCompat;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * HTML files are not shown inside the app: they open in Chrome through a small web server that runs on this phone
 * (http://localhost:PORT/...). Because the whole folder tree is served, a single .html file and a linked project
 * (css / js / images / other pages, relative or "/root" paths) both work like on a normal website.
 * Only this phone can reach it (loopback), every address carries a private key, and it stops itself after a while unused.
 */
final class LocalWeb {
    private LocalWeb() {}

    static final int PREFERRED_PORT = 8765;
    static final long IDLE_MS = 30L * 60 * 1000;
    private static final String CHROME = "com.android.chrome";

    private static volatile ServerSocket server;
    private static volatile boolean running;
    private static volatile int port;
    private static volatile String token;
    private static volatile long lastHit;
    private static final Set<String> extraRoots = ConcurrentHashMap.newKeySet();   // folders outside the main storage (SD card ...)
    private static final ExecutorService POOL = Executors.newCachedThreadPool(r -> { Thread t = new Thread(r, "fm-web"); t.setDaemon(true); return t; });

    static boolean isHtml(File f) {
        String e = Utils.ext(f.getName());
        return e.equals("html") || e.equals("htm") || e.equals("xhtml");
    }

    // ---------------- open in Chrome ----------------
    /** starts the server (if needed) and opens the file in Chrome; the browser's default is the fallback */
    static void open(final Context c, final File f) {
        final Context app = c.getApplicationContext();
        Utils.IO.execute(() -> {
            String url = null;
            try { url = start(app, f); } catch (Exception e) { Utils.log(e); }
            final String u = url;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (u == null) { Toast.makeText(app, "Can't start the local server", Toast.LENGTH_SHORT).show(); return; }
                try {
                    ContextCompat.startForegroundService(app, new Intent(app, WebServerService.class));
                } catch (Exception e) { Utils.log(e); }
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    app.startActivity(new Intent(i).setPackage(CHROME));
                } catch (ActivityNotFoundException e) {
                    try { app.startActivity(i); }
                    catch (Exception e2) { Toast.makeText(app, "Chrome not found", Toast.LENGTH_SHORT).show(); }
                } catch (Exception e) { Toast.makeText(app, "Can't open Chrome", Toast.LENGTH_SHORT).show(); }
            });
        });
    }

    /** the address of this file on the local server (server is started first when it is not running) */
    static synchronized String start(Context c, File f) throws IOException {
        String t = Utils.prefs(c).getString("web_token", null);
        if (t == null) {
            byte[] b = new byte[12];
            new SecureRandom().nextBytes(b);
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format(Locale.US, "%02x", x));
            t = sb.toString();
            Utils.prefs(c).edit().putString("web_token", t).apply();
        }
        token = t;
        File cf = f.getCanonicalFile();
        if (!underMain(cf)) { File p = cf.getParentFile(); if (p != null) extraRoots.add(p.getPath()); }
        if (running && (server == null || server.isClosed())) running = false;   // stale state: start again
        if (!running) {
            ServerSocket ss;
            InetAddress lo = InetAddress.getByName("127.0.0.1");
            try { ss = new ServerSocket(PREFERRED_PORT, 50, lo); }
            catch (IOException busy) { ss = new ServerSocket(0, 50, lo); }
            server = ss; port = ss.getLocalPort(); running = true; lastHit = System.currentTimeMillis();
            final ServerSocket fs = ss;
            POOL.execute(() -> acceptLoop(fs));
        }
        lastHit = System.currentTimeMillis();
        StringBuilder u = new StringBuilder("http://localhost:").append(port).append('/').append(token);
        for (String seg : cf.getPath().split("/")) if (!seg.isEmpty()) u.append('/').append(enc(seg));
        return u.toString();
    }

    static synchronized void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (Exception ignored) { }
        server = null;
    }
    static boolean isRunning() { return running; }
    static int port() { return port; }
    static boolean idle() { return System.currentTimeMillis() - lastHit > IDLE_MS; }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8").replace("+", "%20"); } catch (Exception e) { return s; }
    }

    // ---------------- server ----------------
    private static void acceptLoop(ServerSocket ss) {
        while (running && !ss.isClosed()) {
            try {
                final Socket s = ss.accept();
                POOL.execute(() -> handle(s));
            } catch (IOException e) { break; }
        }
        running = false;
    }

    private static boolean underMain(File cf) {
        try {
            String root = Environment.getExternalStorageDirectory().getCanonicalPath();
            String p = cf.getPath();
            return p.equals(root) || p.startsWith(root + "/");
        } catch (IOException e) { return false; }
    }

    private static boolean allowed(File cf) {
        if (underMain(cf)) return true;
        String p = cf.getPath();
        for (String r : extraRoots) if (p.equals(r) || p.startsWith(r + "/")) return true;
        return false;
    }

    private static String dec(String s) {
        try { return URLDecoder.decode(s.replace("+", "%2B"), "UTF-8"); } catch (Exception e) { return s; }
    }

    private static void handle(Socket s) {
        try {
            s.setSoTimeout(30000);
            InputStream in = new BufferedInputStream(s.getInputStream(), 8192);
            OutputStream out = s.getOutputStream();
            String line = readLine(in);
            if (line == null || line.isEmpty()) return;
            Map<String, String> h = new HashMap<>();
            for (int n = 0; n < 100; n++) {
                String l = readLine(in);
                if (l == null || l.isEmpty()) break;
                int c = l.indexOf(':');
                if (c > 0) h.put(l.substring(0, c).trim().toLowerCase(Locale.US), l.substring(c + 1).trim());
            }
            String[] parts = line.split(" ");
            if (parts.length < 2) { send(out, 400, "Bad request", null); return; }
            String method = parts[0];
            boolean head = method.equals("HEAD");
            if (!head && !method.equals("GET")) { send(out, 405, "Method not allowed", null); return; }
            lastHit = System.currentTimeMillis();

            String raw = parts[1];
            int q = raw.indexOf('?'); if (q >= 0) raw = raw.substring(0, q);
            int fr = raw.indexOf('#'); if (fr >= 0) raw = raw.substring(0, fr);
            String path = dec(raw);

            File target = null;
            String pre = "/" + token + "/";
            String ref = h.get("referer");
            String refDir = null;   // folder of the page that made the request ("/root" links are looked up from there)
            if (ref != null) {
                int k = ref.indexOf(pre);
                if (k >= 0) {
                    String rp = ref.substring(k + pre.length() - 1);
                    int e = rp.indexOf('?'); if (e >= 0) rp = rp.substring(0, e);
                    e = rp.indexOf('#'); if (e >= 0) rp = rp.substring(0, e);
                    File rf = new File(dec(rp));
                    refDir = rf.getPath().endsWith("/") || rf.isDirectory() ? rf.getPath() : rf.getParent();
                }
            }
            if (path.startsWith(pre) || path.equals("/" + token)) {
                String rest = path.length() > pre.length() - 1 ? path.substring(pre.length() - 1) : "/";
                target = new File(rest.isEmpty() ? "/" : rest);
            } else if (refDir != null) {
                // "/css/app.css" style link: try the page's folder, then each folder above it
                File d = new File(refDir);
                while (d != null) {
                    File cand = new File(d, path);
                    if (cand.exists()) { target = cand; break; }
                    d = d.getParentFile();
                }
            }
            if (target == null) { send(out, 404, "Not found", null); return; }
            File cf = target.getCanonicalFile();
            if (!allowed(cf)) { send(out, 403, "Forbidden", null); return; }
            if (!cf.exists()) { send(out, 404, "Not found: " + cf.getName(), null); return; }

            if (cf.isDirectory()) {
                if (!path.endsWith("/")) {
                    Map<String, String> hh = new HashMap<>();
                    hh.put("Location", raw + "/");
                    send(out, 301, "Moved", hh);
                    return;
                }
                File idx = new File(cf, "index.html");
                if (!idx.isFile()) idx = new File(cf, "index.htm");
                if (idx.isFile()) cf = idx;
                else { listing(out, cf, path, head); return; }
            }
            serveFile(out, cf, h.get("range"), head);
        } catch (Exception ignored) {
        } finally { try { s.close(); } catch (Exception ignored) { } }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') b.write(c);
            if (b.size() > 16384) break;
        }
        if (c == -1 && b.size() == 0) return null;
        return new String(b.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static void send(OutputStream out, int code, String msg, Map<String, String> extra) throws IOException {
        byte[] body = msg.getBytes(StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder("HTTP/1.1 ").append(code).append(' ').append(reason(code)).append("\r\n");
        sb.append("Content-Type: text/plain; charset=utf-8\r\nContent-Length: ").append(body.length).append("\r\nConnection: close\r\n");
        if (extra != null) for (Map.Entry<String, String> e : extra.entrySet()) sb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
        sb.append("\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
        out.write(body); out.flush();
    }

    private static String reason(int c) {
        switch (c) { case 200: return "OK"; case 206: return "Partial Content"; case 301: return "Moved Permanently";
            case 400: return "Bad Request"; case 403: return "Forbidden"; case 404: return "Not Found";
            case 405: return "Method Not Allowed"; case 416: return "Range Not Satisfiable"; default: return "Error"; }
    }

    private static void serveFile(OutputStream out, File f, String range, boolean head) throws IOException {
        long len = f.length(), start = 0, end = len - 1;
        int code = 200;
        if (range != null && range.startsWith("bytes=") && len > 0) {
            String r = range.substring(6).split(",")[0].trim();
            int d = r.indexOf('-');
            try {
                if (d == 0) { long n = Long.parseLong(r.substring(1)); start = Math.max(0, len - n); }
                else {
                    start = Long.parseLong(r.substring(0, d));
                    if (d < r.length() - 1) end = Math.min(len - 1, Long.parseLong(r.substring(d + 1)));
                }
                if (start > end || start >= len) {
                    Map<String, String> hh = new HashMap<>(); hh.put("Content-Range", "bytes */" + len);
                    send(out, 416, "Range not satisfiable", hh);
                    return;
                }
                code = 206;
            } catch (NumberFormatException | IndexOutOfBoundsException ignored) { start = 0; end = len - 1; }   // "bytes=5" (no dash) threw out of the handler
        }
        long n = len == 0 ? 0 : end - start + 1;
        StringBuilder sb = new StringBuilder("HTTP/1.1 ").append(code).append(' ').append(reason(code)).append("\r\n");
        sb.append("Content-Type: ").append(mime(f.getName())).append("\r\n");
        sb.append("Content-Length: ").append(n).append("\r\n");
        sb.append("Accept-Ranges: bytes\r\nCache-Control: no-cache\r\nConnection: close\r\n");
        if (code == 206) sb.append("Content-Range: bytes ").append(start).append('-').append(end).append('/').append(len).append("\r\n");
        sb.append("\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
        if (!head && n > 0) {
            try (FileInputStream in = new FileInputStream(f)) {
                long sk = start;
                while (sk > 0) { long k = in.skip(sk); if (k <= 0) break; sk -= k; }
                byte[] buf = new byte[32768];
                long left = n;
                while (left > 0) {
                    int k = in.read(buf, 0, (int) Math.min(buf.length, left));
                    if (k < 0) break;
                    out.write(buf, 0, k);
                    left -= k;
                }
            }
        }
        out.flush();
    }

    private static void listing(OutputStream out, File dir, String path, boolean head) throws IOException {
        File[] fs = dir.listFiles();
        if (fs != null) Arrays.sort(fs, (a, b) -> a.isDirectory() != b.isDirectory() ? (a.isDirectory() ? -1 : 1) : a.getName().compareToIgnoreCase(b.getName()));
        StringBuilder sb = new StringBuilder("<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>")
                .append("<title>").append(esc(dir.getName())).append("</title><style>body{font:16px sans-serif;margin:16px}a{display:block;padding:8px 0;text-decoration:none}</style>")
                .append("<h3>").append(esc(dir.getName())).append("</h3>");
        if (dir.getParentFile() != null) sb.append("<a href='../'>..</a>");
        if (fs != null) for (File f : fs) {
            if (f.getName().startsWith(".")) continue;
            String n = f.getName() + (f.isDirectory() ? "/" : "");
            sb.append("<a href='").append(enc(f.getName())).append(f.isDirectory() ? "/" : "").append("'>").append(esc(n)).append("</a>");
        }
        byte[] body = sb.toString().getBytes(StandardCharsets.UTF_8);
        String hd = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n";
        out.write(hd.getBytes(StandardCharsets.ISO_8859_1));
        if (!head) out.write(body);
        out.flush();
    }

    private static String esc(String s) { return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"); }

    private static final Map<String, String> MIME = new HashMap<>();
    static {
        String[][] m = {
            {"html", "text/html; charset=utf-8"}, {"htm", "text/html; charset=utf-8"}, {"xhtml", "application/xhtml+xml; charset=utf-8"},
            {"css", "text/css; charset=utf-8"}, {"js", "text/javascript; charset=utf-8"}, {"mjs", "text/javascript; charset=utf-8"},
            {"json", "application/json; charset=utf-8"}, {"map", "application/json; charset=utf-8"}, {"webmanifest", "application/manifest+json; charset=utf-8"},
            {"xml", "application/xml; charset=utf-8"}, {"txt", "text/plain; charset=utf-8"}, {"csv", "text/csv; charset=utf-8"}, {"md", "text/plain; charset=utf-8"},
            {"svg", "image/svg+xml"}, {"png", "image/png"}, {"jpg", "image/jpeg"}, {"jpeg", "image/jpeg"}, {"gif", "image/gif"},
            {"webp", "image/webp"}, {"avif", "image/avif"}, {"ico", "image/x-icon"}, {"bmp", "image/bmp"},
            {"woff", "font/woff"}, {"woff2", "font/woff2"}, {"ttf", "font/ttf"}, {"otf", "font/otf"},
            {"wasm", "application/wasm"}, {"pdf", "application/pdf"},
            {"mp4", "video/mp4"}, {"webm", "video/webm"}, {"ogv", "video/ogg"}, {"mp3", "audio/mpeg"}, {"ogg", "audio/ogg"}, {"wav", "audio/wav"}, {"m4a", "audio/mp4"},
        };
        for (String[] k : m) MIME.put(k[0], k[1]);
    }
    private static String mime(String name) {
        String e = Utils.ext(name);
        String m = MIME.get(e);
        if (m != null) return m;
        try { String x = Utils.mime(name); if (x != null) return x; } catch (Exception ignored) { }
        return "application/octet-stream";
    }
}
