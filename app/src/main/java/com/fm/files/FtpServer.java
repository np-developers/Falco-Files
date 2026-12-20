package com.fm.files;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A small, complete FTP server (RFC 959 + the common extensions: EPSV/EPRT, MLSD/MLST, SIZE, MDTM, REST, FEAT, OPTS UTF8).
 * The settings live in the "fm" preferences (ftp_*) and are edited on the Settings page; {@link FtpService} keeps the server
 * alive in the background. Clients are locked into the shared folder: ".." can never leave it, symlinks that point out are refused.
 */
final class FtpServer {
    // ---------------- settings ----------------
    static final String K_PORT = "ftp_port", K_USER = "ftp_user", K_PASS = "ftp_pass", K_ANON = "ftp_anon",
            K_RO = "ftp_ro", K_ROOT = "ftp_root", K_HIDDEN = "ftp_hidden";
    static final int DEF_PORT = 2121;

    static int port(Context c) { int p = Utils.prefs(c).getInt(K_PORT, DEF_PORT); return p < 1024 || p > 65535 ? DEF_PORT : p; }
    static String user(Context c) { String u = Utils.prefs(c).getString(K_USER, null); return u == null || u.isEmpty() ? "admin" : u; }
    static boolean anon(Context c) { return Utils.prefs(c).getBoolean(K_ANON, false); }
    static boolean readOnly(Context c) { return Utils.prefs(c).getBoolean(K_RO, false); }
    static boolean showHidden(Context c) { return Utils.prefs(c).getBoolean(K_HIDDEN, true); }

    /** the password; the first time one is needed a random one is made (so the server is never open by default) */
    static String pass(Context c) {
        SharedPreferences sp = Utils.prefs(c);
        String p = sp.getString(K_PASS, null);
        if (p == null || p.isEmpty()) {
            String abc = "abcdefghijkmnpqrstuvwxyz23456789";
            SecureRandom r = new SecureRandom();
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 8; i++) b.append(abc.charAt(r.nextInt(abc.length())));
            p = b.toString();
            sp.edit().putString(K_PASS, p).apply();
        }
        return p;
    }

    static File root(Context c) {
        String p = Utils.prefs(c).getString(K_ROOT, null);
        if (p != null) { File f = new File(p); if (f.isDirectory()) return f; }
        return Environment.getExternalStorageDirectory();
    }

    // ---------------- state ----------------
    interface Listener { void onFtpChanged(); }
    private static final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static volatile FtpServer cur;
    private static volatile String lastError;

    static void addListener(Listener l) { if (!listeners.contains(l)) listeners.add(l); }
    static void removeListener(Listener l) { listeners.remove(l); }
    private static void changed() { ui.post(() -> { for (Listener l : listeners) l.onFtpChanged(); }); }

    static boolean isRunning() { FtpServer s = cur; return s != null && !s.ss.isClosed(); }
    static int runningPort() { FtpServer s = cur; return s == null ? 0 : s.ss.getLocalPort(); }
    static int clients() { FtpServer s = cur; return s == null ? 0 : s.live.get(); }
    static String lastError() { return lastError; }

    /** starts the server with the saved settings (does nothing when it already runs) */
    static synchronized boolean start(Context c) {
        if (isRunning()) return true;
        lastError = null;
        try {
            FtpServer s = new FtpServer(c.getApplicationContext());
            cur = s;
            s.begin();
            changed();
            return true;
        } catch (Exception e) {
            cur = null;
            lastError = e instanceof java.net.BindException ? "Port " + port(c) + " is already in use" : "Couldn't start: " + e.getMessage();
            Utils.log(e);
            changed();
            return false;
        }
    }

    static synchronized void stop() {
        FtpServer s = cur;
        cur = null;
        if (s != null) s.end();
        changed();
    }

    /** this phone's address on the Wi-Fi / hotspot (null when there is no network) */
    static String ip() {
        String best = null, any = null;
        try {
            for (Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces(); en != null && en.hasMoreElements(); ) {
                NetworkInterface ni = en.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                String n = ni.getName().toLowerCase(Locale.US);
                for (Enumeration<InetAddress> ad = ni.getInetAddresses(); ad.hasMoreElements(); ) {
                    InetAddress a = ad.nextElement();
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress()) continue;
                    String h = a.getHostAddress();
                    if (n.startsWith("wlan") || n.startsWith("ap") || n.startsWith("swlan") || n.startsWith("eth")) { if (best == null) best = h; }
                    else if (a.isSiteLocalAddress() && !n.startsWith("rmnet") && !n.startsWith("ccmni") && any == null) any = h;
                }
            }
        } catch (Exception e) { Utils.log(e); }
        return best != null ? best : any;
    }

    static String url(Context c) {
        String ip = ip();
        return ip == null ? null : "ftp://" + ip + ":" + (isRunning() ? runningPort() : port(c));
    }

    /** new / changed / removed files show up in Gallery, Music ... */
    private static void scan(Context c, File f) {
        try { android.media.MediaScannerConnection.scanFile(c, new String[]{f.getAbsolutePath()}, null, null); } catch (Exception e) { Utils.log(e); }
    }

    // ---------------- wrong-password lockout (per client address) ----------------
    private static final int LOCK_AFTER = 5;
    private static final long LOCK_MS = 5 * 60_000L;
    private static final java.util.concurrent.ConcurrentHashMap<String, long[]> LOGIN = new java.util.concurrent.ConcurrentHashMap<>();   // ip -> {fails, lockedUntil}

    private static long lockedLeft(String ip) {
        long[] r = LOGIN.get(ip);
        return r == null ? 0 : r[1] - System.currentTimeMillis();
    }
    private static void loginFailed(String ip) {
        long[] r = LOGIN.get(ip);
        if (r == null) { r = new long[2]; LOGIN.put(ip, r); }
        synchronized (r) {
            if (r[1] != 0 && r[1] < System.currentTimeMillis()) { r[0] = 0; r[1] = 0; }   // an old lock ran out
            if (++r[0] >= LOCK_AFTER) r[1] = System.currentTimeMillis() + LOCK_MS;
        }
        if (LOGIN.size() > 500) LOGIN.clear();
    }
    private static void loginOk(String ip) { LOGIN.remove(ip); }

    // ---------------- server ----------------
    private static final int MAX_CLIENTS = 6;
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private final Context app;
    private final File root, rootCanon;
    private final String user, pass;
    private final boolean allowAnon, readOnly, hidden;
    private final ServerSocket ss;
    private final AtomicInteger live = new AtomicInteger();
    private final List<Session> sessions = new CopyOnWriteArrayList<>();
    private volatile boolean closed;

    private FtpServer(Context c) throws IOException {
        app = c;
        root = root(c);
        rootCanon = root.getCanonicalFile();
        user = user(c); pass = pass(c);
        allowAnon = anon(c); readOnly = readOnly(c); hidden = showHidden(c);
        ss = new ServerSocket();
        ss.setReuseAddress(true);
        ss.bind(new InetSocketAddress(InetAddress.getByName("0.0.0.0"), port(c)), 16);
    }

    private void begin() {
        Thread t = new Thread(() -> {
            while (!closed) {
                try {
                    Socket s = ss.accept();
                    if (live.get() >= MAX_CLIENTS) {
                        try { s.getOutputStream().write("421 Too many connections\r\n".getBytes(UTF8)); } catch (IOException ignored) { }
                        try { s.close(); } catch (IOException ignored) { }
                        continue;
                    }
                    Session se = new Session(s);
                    sessions.add(se);
                    live.incrementAndGet();
                    changed();
                    Thread th = new Thread(se, "ftp-session");
                    th.setDaemon(true);
                    th.start();
                } catch (IOException e) {
                    if (closed) break;
                    Utils.log(e);
                }
            }
        }, "ftp-accept");
        t.setDaemon(true);
        t.start();
    }

    private void end() {
        closed = true;
        try { ss.close(); } catch (IOException ignored) { }
        for (Session s : sessions) s.kill();
        sessions.clear();
    }

    // ---------------- one client ----------------
    private final class Session implements Runnable {
        private final Socket ctl;
        private BufferedReader in;
        private OutputStream out;
        private String cwd = "/";
        private boolean userOk, authed, isAnon, utf8 = true, binary = true;
        private String pendingUser;
        private int fails;
        private long rest;
        private File renameFrom;
        private ServerSocket pasv;
        private InetSocketAddress active;
        private volatile Socket data;

        Session(Socket s) { ctl = s; }

        void kill() {
            try { ctl.close(); } catch (IOException ignored) { }
            closeData();
        }

        private void closeData() {
            try { if (pasv != null) pasv.close(); } catch (IOException ignored) { }
            pasv = null;
            Socket d = data; data = null;
            try { if (d != null) d.close(); } catch (IOException ignored) { }
        }

        private void reply(String s) throws IOException {
            out.write((s + "\r\n").getBytes(utf8 ? UTF8 : Charset.forName("ISO-8859-1")));
            out.flush();
        }

        @Override public void run() {
            try {
                ctl.setSoTimeout(5 * 60_000);
                ctl.setTcpNoDelay(true);
                in = new BufferedReader(new InputStreamReader(ctl.getInputStream(), UTF8));
                out = ctl.getOutputStream();
                reply("220 FileManager FTP ready");
                String line;
                while (!closed && (line = in.readLine()) != null) {
                    if (line.isEmpty()) continue;
                    String cmd = line, arg = "";
                    int sp = line.indexOf(' ');
                    if (sp > 0) { cmd = line.substring(0, sp); arg = line.substring(sp + 1).trim(); }
                    cmd = cmd.toUpperCase(Locale.US);
                    if (!handle(cmd, arg)) break;
                }
            } catch (SocketTimeoutException e) {
                try { reply("421 Timeout"); } catch (IOException ignored) { }
            } catch (IOException e) {
                // the client left
            } catch (RuntimeException e) {
                Utils.log(e);
            } finally {
                kill();
                sessions.remove(this);
                live.decrementAndGet();
                if (!closed) changed();
            }
        }

        /** @return false to close the connection */
        private boolean handle(String cmd, String arg) throws IOException {
            switch (cmd) {
                case "USER": {
                    authed = false; isAnon = false; userOk = false; pendingUser = arg;
                    if (allowAnon && (arg.equalsIgnoreCase("anonymous") || arg.equalsIgnoreCase("ftp"))) { userOk = true; isAnon = true; reply("331 Any password will do (read-only)"); }
                    else { userOk = arg.equals(user); reply("331 Password required"); }
                    return true;
                }
                case "PASS": {
                    if (pendingUser == null) { reply("503 Send USER first"); return true; }
                    if (isAnon && userOk) { authed = true; cwd = "/"; reply("230 Logged in (read-only)"); return true; }
                    String ipKey = ctl.getInetAddress().getHostAddress();
                    if (lockedLeft(ipKey) > 0) { reply("421 Too many wrong passwords, try again later"); return false; }
                    boolean ok = userOk && MessageDigest.isEqual(arg.getBytes(UTF8), pass.getBytes(UTF8));
                    if (ok) { loginOk(ipKey); authed = true; cwd = "/"; reply("230 Logged in"); return true; }
                    loginFailed(ipKey);   // counted per address, so reconnecting does not reset it
                    try { Thread.sleep(1000); } catch (InterruptedException ignored) { }
                    reply("530 Login incorrect");
                    pendingUser = null;
                    return ++fails < 3;
                }
                case "QUIT": reply("221 Goodbye"); return false;
                case "NOOP": reply("200 OK"); return true;
                case "SYST": reply("215 UNIX Type: L8"); return true;
                case "FEAT":
                    out.write(("211-Features:\r\n UTF8\r\n SIZE\r\n MDTM\r\n REST STREAM\r\n EPSV\r\n EPRT\r\n MLST type*;size*;modify*;perm*;\r\n211 End\r\n").getBytes(UTF8));
                    out.flush();
                    return true;
                case "OPTS":
                    if (arg.toUpperCase(Locale.US).startsWith("UTF8")) { utf8 = !arg.toUpperCase(Locale.US).endsWith("OFF"); reply("200 UTF8 " + (utf8 ? "on" : "off")); }
                    else if (arg.toUpperCase(Locale.US).startsWith("MLST")) reply("200 MLST OPTS type;size;modify;perm;");
                    else reply("501 Option not understood");
                    return true;
                case "AUTH": case "PBSZ": case "PROT": reply("502 Not supported (plain FTP only)"); return true;
                case "TYPE": binary = !arg.toUpperCase(Locale.US).startsWith("A"); reply("200 Type " + (binary ? "I" : "A")); return true;
                case "MODE": case "STRU": reply("200 OK"); return true;
                case "ALLO": reply("202 Not needed"); return true;
            }
            if (!authed) { reply("530 Please log in"); return true; }
            switch (cmd) {
                case "PWD": case "XPWD": reply("257 \"" + cwd.replace("\"", "\"\"") + "\" is the current folder"); return true;
                case "CWD": case "XCWD": {
                    String v = virt(arg);
                    File f = file(v);
                    if (f != null && f.isDirectory()) { cwd = v; reply("250 OK"); } else reply("550 No such folder");
                    return true;
                }
                case "CDUP": case "XCUP": cwd = virt(".."); reply("250 OK"); return true;
                case "PASV": return pasv(false);
                case "EPSV": return pasv(true);
                case "PORT": return port(arg);
                case "EPRT": return eprt(arg);
                case "LIST": case "NLST": case "MLSD": return list(cmd, arg);
                case "MLST": {
                    File f = file(virt(arg.isEmpty() ? "." : arg));
                    if (f == null || !f.exists()) { reply("550 Not found"); return true; }
                    out.write(("250-Listing\r\n " + mlsd(f, f.getName()) + "\r\n250 End\r\n").getBytes(UTF8));
                    out.flush();
                    return true;
                }
                case "SIZE": {
                    File f = file(virt(arg));
                    if (f != null && f.isFile()) reply("213 " + f.length()); else reply("550 No such file");
                    return true;
                }
                case "MDTM": {
                    File f = file(virt(arg));
                    if (f != null && f.exists()) reply("213 " + stamp(f.lastModified())); else reply("550 No such file");
                    return true;
                }
                case "STAT": reply("211 FileManager FTP, " + (isAnon ? "anonymous" : user) + (isReadOnly() ? ", read-only" : "")); return true;
                case "REST": {
                    try { rest = Math.max(0, Long.parseLong(arg)); reply("350 Restarting at " + rest); }
                    catch (NumberFormatException e) { reply("501 Bad offset"); }
                    return true;
                }
                case "RETR": return retr(arg);
                case "STOR": return stor(arg, false);
                case "APPE": return stor(arg, true);
                case "STOU": reply("502 Not supported"); return true;
                case "DELE": {
                    if (denyWrite()) return true;
                    File f = file(virt(arg));
                    if (f != null && f.isFile() && f.delete()) { scan(app, f); reply("250 Deleted"); } else reply("550 Couldn't delete");
                    return true;
                }
                case "MKD": case "XMKD": {
                    if (denyWrite()) return true;
                    String v = virt(arg);
                    File f = file(v);
                    if (f != null && !f.exists() && f.mkdirs()) reply("257 \"" + v.replace("\"", "\"\"") + "\" created"); else reply("550 Couldn't create the folder");
                    return true;
                }
                case "RMD": case "XRMD": {
                    if (denyWrite()) return true;
                    File f = file(virt(arg));
                    if (f != null && !f.equals(root) && f.isDirectory() && f.delete()) reply("250 Removed");
                    else reply("550 Couldn't remove (is it empty?)");
                    return true;
                }
                case "RNFR": {
                    if (denyWrite()) return true;
                    File f = file(virt(arg));
                    if (f != null && f.exists() && !f.equals(root)) { renameFrom = f; reply("350 Ready for the new name"); } else reply("550 Not found");
                    return true;
                }
                case "RNTO": {
                    if (denyWrite()) return true;
                    File to = file(virt(arg));
                    File from = renameFrom; renameFrom = null;
                    if (from == null) { reply("503 Send RNFR first"); return true; }
                    if (to != null && !to.exists() && from.renameTo(to)) { scan(app, from); scan(app, to); reply("250 Renamed"); } else reply("550 Couldn't rename");
                    return true;
                }
                case "ABOR": closeData(); reply("226 OK"); return true;
                case "SITE": reply("502 Not supported"); return true;
                case "HELP": reply("214 Standard FTP commands are supported"); return true;
                default: reply("502 Command not implemented"); return true;
            }
        }

        private boolean isReadOnly() { return readOnly || isAnon; }

        private boolean denyWrite() throws IOException {
            if (!isReadOnly()) return false;
            reply("550 Read-only server");
            return true;
        }

        // ---- paths: always inside the shared folder ----
        /** the clean virtual path ("/a/b") for what the client sent; ".." stops at the top */
        private String virt(String arg) {
            String p = arg;
            if (p.startsWith("-")) { int sp = p.indexOf(' '); p = sp < 0 ? "" : p.substring(sp + 1).trim(); }   // "LIST -a"
            String base = p.startsWith("/") ? "" : cwd;
            List<String> parts = new ArrayList<>(Arrays.asList((base + "/" + p).split("/")));
            List<String> clean = new ArrayList<>();
            for (String s : parts) {
                if (s.isEmpty() || s.equals(".")) continue;
                if (s.equals("..")) { if (!clean.isEmpty()) clean.remove(clean.size() - 1); continue; }
                clean.add(s);
            }
            StringBuilder b = new StringBuilder();
            for (String s : clean) b.append('/').append(s);
            return b.length() == 0 ? "/" : b.toString();
        }

        /** the real file for a virtual path, or null when it would leave the shared folder (symlinks included) */
        private File file(String v) {
            try {
                File f = v.equals("/") ? root : new File(root, v.substring(1));
                File c = f.getCanonicalFile();
                String rc = rootCanon.getPath();
                if (c.getPath().equals(rc) || c.getPath().startsWith(rc.endsWith("/") ? rc : rc + "/")) return f;
            } catch (IOException ignored) { }
            return null;
        }

        // ---- data connection ----
        private boolean pasv(boolean ext) throws IOException {
            closeData();
            try {
                pasv = new ServerSocket(0, 1, InetAddress.getByName("0.0.0.0"));
                pasv.setSoTimeout(30_000);
            } catch (IOException e) { reply("425 Can't open a data port"); return true; }
            int p = pasv.getLocalPort();
            active = null;
            if (ext) { reply("229 Entering Extended Passive Mode (|||" + p + "|)"); return true; }
            byte[] a = ctl.getLocalAddress().getAddress();
            if (a.length != 4) a = new byte[]{127, 0, 0, 1};
            reply("227 Entering Passive Mode (" + (a[0] & 255) + "," + (a[1] & 255) + "," + (a[2] & 255) + "," + (a[3] & 255) + "," + (p >> 8) + "," + (p & 255) + ")");
            return true;
        }

        private boolean port(String arg) throws IOException {
            String[] s = arg.split(",");
            if (s.length != 6) { reply("501 Bad PORT"); return true; }
            try {
                String ip = (Integer.parseInt(s[0].trim())) + "." + Integer.parseInt(s[1].trim()) + "." + Integer.parseInt(s[2].trim()) + "." + Integer.parseInt(s[3].trim());
                int p = (Integer.parseInt(s[4].trim()) << 8) | Integer.parseInt(s[5].trim());
                return setActive(ip, p);
            } catch (NumberFormatException e) { reply("501 Bad PORT"); return true; }
        }

        private boolean eprt(String arg) throws IOException {
            // |1|192.168.1.5|50000|
            if (arg.length() < 5) { reply("501 Bad EPRT"); return true; }
            String[] s = arg.split("\\" + arg.charAt(0));
            if (s.length < 4 || !s[1].equals("1")) { reply("522 Only IPv4 is supported (1)"); return true; }
            try { return setActive(s[2], Integer.parseInt(s[3])); } catch (NumberFormatException e) { reply("501 Bad EPRT"); return true; }
        }

        private boolean setActive(String ip, int p) throws IOException {
            closeData();
            // only the client's own address: never connect somewhere else on a stranger's say-so
            if (!ip.equals(ctl.getInetAddress().getHostAddress()) || p < 1024 || p > 65535) { reply("504 Refused: the address must be yours"); return true; }
            active = new InetSocketAddress(ip, p);
            reply("200 OK");
            return true;
        }

        private Socket openData() throws IOException {
            if (pasv != null) {
                ServerSocket ps = pasv;
                try {
                    // only the client that logged in may use the data port: a stranger on the same Wi-Fi who connects first is dropped
                    String me = ctl.getInetAddress().getHostAddress();
                    long end = System.currentTimeMillis() + 30_000;
                    while (true) {
                        long left = end - System.currentTimeMillis();
                        if (left <= 0) throw new SocketTimeoutException("no data connection");
                        ps.setSoTimeout((int) left);
                        Socket d = ps.accept();
                        if (!d.getInetAddress().getHostAddress().equals(me)) { try { d.close(); } catch (IOException ignored) { } continue; }
                        d.setSoTimeout(60_000); data = d; return d;
                    }
                }
                finally { try { ps.close(); } catch (IOException ignored) { } pasv = null; }
            }
            if (active != null) {
                Socket d = new Socket();
                d.connect(active, 15_000);
                d.setSoTimeout(60_000);
                active = null;
                data = d;
                return d;
            }
            throw new IOException("no data connection");
        }

        private boolean needData() throws IOException {
            if (pasv == null && active == null) { reply("425 Use PASV or PORT first"); return false; }
            return true;
        }

        // ---- listings ----
        private boolean list(String cmd, String arg) throws IOException {
            if (!needData()) return true;
            String v = virt(arg.isEmpty() ? "." : arg);
            File f = file(v);
            if (f == null || !f.exists()) { closeData(); reply("550 Not found"); return true; }
            File[] kids = f.isDirectory() ? f.listFiles() : new File[]{f};
            List<File> l = new ArrayList<>();
            if (kids != null) for (File k : kids) if (hidden || !k.getName().startsWith(".")) l.add(k);
            Collections.sort(l, new Comparator<File>() {
                @Override public int compare(File a, File b) {
                    if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
                    return a.getName().compareToIgnoreCase(b.getName());
                }
            });
            reply("150 Here comes the listing");
            Socket d;
            try { d = openData(); } catch (IOException e) { reply("425 Can't open the data connection"); return true; }
            try {
                StringBuilder b = new StringBuilder();
                SimpleDateFormat recent = new SimpleDateFormat("MMM dd HH:mm", Locale.US), old = new SimpleDateFormat("MMM dd  yyyy", Locale.US);
                long now = System.currentTimeMillis();
                for (File k : l) {
                    if (cmd.equals("NLST")) b.append(k.getName()).append("\r\n");
                    else if (cmd.equals("MLSD")) b.append(mlsd(k, k.getName())).append("\r\n");
                    else {
                        long m = k.lastModified();
                        String when = Math.abs(now - m) < 180L * 86400_000L ? recent.format(new Date(m)) : old.format(new Date(m));
                        b.append(k.isDirectory() ? "drwxr-xr-x" : "-rw-r--r--").append(" 1 owner group ")
                                .append(String.format(Locale.US, "%13d", k.isDirectory() ? 4096 : k.length())).append(' ').append(when).append(' ').append(k.getName()).append("\r\n");
                    }
                }
                OutputStream o = d.getOutputStream();
                o.write(b.toString().getBytes(utf8 ? UTF8 : Charset.forName("ISO-8859-1")));
                o.flush();
                closeData();
                reply("226 Done");
            } catch (IOException e) {
                closeData();
                reply("426 Connection closed");
            }
            return true;
        }

        private String mlsd(File f, String name) {
            String type = f.isDirectory() ? "dir" : "file";
            String perm = f.isDirectory() ? (isReadOnly() ? "el" : "elcmfpd") : (isReadOnly() ? "r" : "rwadf");
            return "type=" + type + ";size=" + (f.isDirectory() ? 0 : f.length()) + ";modify=" + stamp(f.lastModified()) + ";perm=" + perm + "; " + name;
        }

        private String stamp(long t) {
            SimpleDateFormat s = new SimpleDateFormat("yyyyMMddHHmmss", Locale.US);
            s.setTimeZone(TimeZone.getTimeZone("UTC"));
            return s.format(new Date(t));
        }

        // ---- transfers ----
        private boolean retr(String arg) throws IOException {
            if (!needData()) return true;
            File f = file(virt(arg));
            long off = rest; rest = 0;
            if (f == null || !f.isFile() || !f.canRead()) { closeData(); reply("550 No such file"); return true; }
            reply("150 Sending " + f.length() + " bytes");
            Socket d;
            try { d = openData(); } catch (IOException e) { reply("425 Can't open the data connection"); return true; }
            try (FileInputStream fi = new FileInputStream(f)) {
                long skipped = 0;
                while (skipped < off) { long s = fi.skip(off - skipped); if (s <= 0) break; skipped += s; }
                OutputStream o = d.getOutputStream();
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = fi.read(buf)) > 0) o.write(buf, 0, n);
                o.flush();
                closeData();
                reply("226 Transfer complete");
            } catch (IOException e) {
                closeData();
                reply("426 Transfer aborted");
            }
            return true;
        }

        private boolean stor(String arg, boolean append) throws IOException {
            if (denyWrite()) return true;
            if (!needData()) return true;
            String v = virt(arg);
            File f = file(v);
            long off = rest; rest = 0;
            File dir = f == null ? null : f.getParentFile();
            if (f == null || f.isDirectory() || f.equals(root) || dir == null || !dir.isDirectory()) { closeData(); reply("553 Can't write there"); return true; }
            reply("150 Ready to receive");
            Socket d;
            try { d = openData(); } catch (IOException e) { reply("425 Can't open the data connection"); return true; }
            OutputStream fo = null;
            try {
                if (!append && off > 0) { RandomAccessFile raf = new RandomAccessFile(f, "rw"); raf.seek(Math.min(off, raf.length())); fo = new FileOutputStream(raf.getFD()) { @Override public void close() throws IOException { super.close(); raf.close(); } }; }
                else fo = new FileOutputStream(f, append);
                InputStream is = d.getInputStream();
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = is.read(buf)) > 0) fo.write(buf, 0, n);
                fo.close(); fo = null;
                closeData();
                scan(app, f);
                reply("226 Transfer complete");
            } catch (IOException e) {
                try { if (fo != null) fo.close(); } catch (IOException ignored) { }
                closeData();
                reply("426 Transfer aborted");
            }
            return true;
        }
    }
}
