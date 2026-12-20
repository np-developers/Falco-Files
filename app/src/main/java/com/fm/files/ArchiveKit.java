package com.fm.files;

import android.app.Activity;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
// the 7-Zip engine (native): the classes sit in these two packages
import net.sf.sevenzipjbinding.*;
import net.sf.sevenzipjbinding.impl.*;
import net.lingala.zip4j.ZipFile;
import net.lingala.zip4j.exception.ZipException;
import net.lingala.zip4j.model.FileHeader;
import net.lingala.zip4j.model.ZipParameters;
import net.lingala.zip4j.model.enums.AesKeyStrength;
import net.lingala.zip4j.model.enums.CompressionLevel;
import net.lingala.zip4j.model.enums.CompressionMethod;
import net.lingala.zip4j.model.enums.EncryptionMethod;
import org.apache.commons.compress.archivers.ArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorInputStream;
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorOutputStream;

/**
 * The five archive types of the app:
 *   ZIP      extract + compress   (password: classic ZipCrypto or AES-256)
 *   7Z       extract + compress   (password: AES-256, file names can be encrypted too)
 *   TAR.GZ   extract + compress   (also .tgz)
 *   TAR.ZST  extract + compress   (also .tzst)
 *   RAR      extract only         (RAR4 and RAR5, password protected too; the format is closed, nobody but WinRAR may create it)
 * Plain zips without a password are still handled by Utils.zip / Utils.unzip.
 */
final class ArchiveKit {
    private ArchiveKit() {}

    // ---------------------------------------------------------------- what is an archive
    static final int NONE = 0, ZIP = 1, RAR = 2, SEVENZ = 3, TGZ = 4, TZST = 5;

    /** the archive type from the file name (.tar.gz / .tar.zst first) */
    static int type(String name) {
        if (name == null) return NONE;
        String n = name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".tar.gz") || n.endsWith(".tgz")) return TGZ;
        if (n.endsWith(".tar.zst") || n.endsWith(".tzst")) return TZST;
        if (n.endsWith(".zip")) return ZIP;
        if (n.endsWith(".rar")) return RAR;
        if (n.endsWith(".7z")) return SEVENZ;
        return NONE;
    }

    /** a file the app can extract */
    static boolean canExtract(File f) { return f != null && f.isFile() && type(f.getName()) != NONE; }

    /** the folder name an archive unpacks into: the file name without .zip / .tar.gz / .7z ... */
    static String baseName(String name) {
        String l = name.toLowerCase(Locale.ROOT);
        String[] dbl = {".tar.gz", ".tar.zst"};
        for (String d : dbl) if (l.endsWith(d)) return name.substring(0, name.length() - d.length());
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    /**
     * quick look at the first entry of a zip (flag bit 0 = encrypted, AES too): enough to decide "Open" or not on the UI thread.
     * (The real check, over every entry, is zipEncrypted().)
     */
    static boolean zipLooksEncrypted(File f) {
        try (InputStream in = new FileInputStream(f)) {
            byte[] b = new byte[8];
            int n = 0, r;
            while (n < 8 && (r = in.read(b, n, 8 - n)) > 0) n += r;
            return n >= 8 && b[0] == 'P' && b[1] == 'K' && b[2] == 3 && b[3] == 4 && (b[6] & 1) != 0;
        } catch (IOException e) { return false; }
    }

    /** true when any entry of the zip is password protected (reads the zip's directory; background thread) */
    static boolean zipEncrypted(File f) {
        try {
            for (FileHeader h : new ZipFile(f).getFileHeaders()) if (h.isEncrypted()) return true;
        } catch (Exception ignored) { }
        return false;
    }

    // ---------------------------------------------------------------- errors
    /** a message that is safe to show to the person as it is */
    static final class Unsupported extends IOException { Unsupported(String m) { super(m); } }
    /** the archive is password protected and no password was given */
    static final class NeedPassword extends IOException { NeedPassword() { super("Password needed"); } }
    /** a password was given but it does not fit (or the archive is damaged) */
    static final class WrongPassword extends IOException { WrongPassword() { super("Wrong password"); } }

    private static volatile String lastFail;

    /** text for the "couldn't extract" toast of the last failed extract() - says why when it is known */
    static String failText() {
        String s = lastFail;
        return s != null ? s : "Couldn't extract (storage full or damaged archive)";
    }

    // ---------------------------------------------------------------- password question (blocks the worker until the person answered)
    interface Asker { /** null = the person cancelled */ String ask(String archiveName, boolean wrong); }

    /** an Asker that shows the password sheet on the given screen and waits for the answer */
    static Asker asker(final Activity a) {
        return (name, wrong) -> {
            final CompletableFuture<String> f = new CompletableFuture<>();
            a.runOnUiThread(() -> {
                if (a.isFinishing() || a.isDestroyed()) { f.complete(null); return; }
                ArchiveUi.askPassword(a, name, wrong, f::complete);
            });
            try { return f.get(10, TimeUnit.MINUTES); } catch (Exception e) { return null; }
        };
    }

    // ---------------------------------------------------------------- extract
    /**
     * extracts the archive into a new folder (named like the archive) inside parent; returns that folder. Background thread only.
     * A protected archive asks for the password through asker (again after a wrong one); asker == null: no question, it just fails.
     */
    static File extract(File archive, File parent, Asker asker) throws IOException {
        lastFail = null;
        final int t = type(archive.getName());
        if (t == NONE) { lastFail = "This archive type isn't supported"; throw new Unsupported(lastFail); }
        String pw = null;
        while (true) {
            try {
                return run(archive, parent, pw, t);
            } catch (NeedPassword | WrongPassword e) {
                if (asker == null) { lastFail = e instanceof WrongPassword ? "Wrong password" : "This archive is password protected"; throw e; }
                pw = asker.ask(archive.getName(), e instanceof WrongPassword);
                if (pw == null) { lastFail = "Extract cancelled"; throw new Unsupported(lastFail); }
            }
        }
    }

    private static File run(File archive, File parent, String pw, int t) throws IOException {
        if (t == ZIP && !zipEncrypted(archive)) return Utils.unzip(archive, parent);   // a plain zip: the proven zip code
        File dest = Utils.unique(parent, baseName(archive.getName()));
        dest.mkdirs();
        try {
            Sink s = new Sink(dest, parent);
            switch (t) {
                case ZIP: zipExtract(archive, pw, s); break;
                case SEVENZ: case RAR: engineExtract(archive, t, pw, s); break;
                case TGZ: tar(new GZIPInputStream(new BufferedInputStream(new FileInputStream(archive), 64 * 1024), 64 * 1024), s); break;
                case TZST: tar(new ZstdCompressorInputStream(new BufferedInputStream(new FileInputStream(archive), 64 * 1024)), s); break;
                default: throw new Unsupported("This archive type isn't supported");
            }
        } catch (OutOfMemoryError oom) {
            Utils.deleteRec(dest);
            lastFail = "Not enough memory to open this archive";
            throw new IOException(lastFail);
        } catch (LinkageError le) {   // a native library (zstd) did not load on this phone
            Utils.deleteRec(dest);
            lastFail = "This archive type isn't available on this device";
            throw new Unsupported(lastFail);
        } catch (IOException | RuntimeException e) {
            Utils.deleteRec(dest);
            if (e instanceof Unsupported) lastFail = e.getMessage();
            else if (!(e instanceof NeedPassword) && !(e instanceof WrongPassword) && String.valueOf(e.getMessage()).contains("Not enough storage")) lastFail = "Not enough storage space";
            throw e;
        }
        return dest;
    }

    /** writes entries into the destination folder: zip-slip guard, entry limit, storage limit - the same rules Utils.unzip follows */
    private static final class Sink {
        final File dest; final String root; final long room; long written; int entries;
        Sink(File dest, File parent) throws IOException {
            this.dest = dest;
            this.root = dest.getCanonicalPath() + File.separator;
            this.room = parent.getUsableSpace() - (16L << 20);
        }
        /** the file for an entry name, or null when the name is empty or tries to leave the folder */
        File target(String name) throws IOException {
            if (++entries > 200000) throw new IOException("Too many files in this archive");
            if (name == null) return null;
            File t = new File(dest, name.replace('\\', '/'));
            return t.getCanonicalPath().startsWith(root) ? t : null;
        }
        void dir(String name) throws IOException {
            File t = target(name);
            if (t != null) t.mkdirs();
        }
        /** an output stream for one file entry (closed by the caller), or null to skip the entry */
        OutputStream open(String name) throws IOException {
            File t = target(name);
            if (t == null) return null;
            File p = t.getParentFile();
            if (p != null) p.mkdirs();
            final OutputStream o = new BufferedOutputStream(new FileOutputStream(t), 64 * 1024);
            return new OutputStream() {
                @Override public void write(int b) throws IOException {
                    if (++written > room) throw new IOException("Not enough storage space");
                    o.write(b);
                }
                @Override public void write(byte[] b, int off, int len) throws IOException {
                    written += len;
                    if (written > room) throw new IOException("Not enough storage space");   // archive bombs / full storage stop here
                    o.write(b, off, len);
                }
                @Override public void flush() throws IOException { o.flush(); }
                @Override public void close() throws IOException { o.close(); }
            };
        }
        void stamp(String name, long time) {
            if (time <= 0) return;
            try { File t = new File(dest, name.replace('\\', '/')); if (t.exists()) t.setLastModified(time); } catch (Exception ignored) { }
        }
        void copy(String name, long time, InputStream in) throws IOException {
            OutputStream o = open(name);
            if (o == null) return;
            try {
                byte[] buf = new byte[64 * 1024]; int n;
                while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            } finally { o.close(); }
            stamp(name, time);
        }
    }

    private static long time(Date d) { return d == null ? 0 : d.getTime(); }

    // ---- zip with a password (ZipCrypto or AES) --------------------------------------------------------------------------------
    private static void zipExtract(File f, String pw, Sink s) throws IOException {
        ZipFile z = new ZipFile(f);
        if (pw != null) z.setPassword(pw.toCharArray());
        boolean enc = false;
        try {
            for (FileHeader h : z.getFileHeaders()) {
                String name = h.getFileName();
                if (h.isDirectory()) { s.dir(name); continue; }
                if (h.isEncrypted()) { enc = true; if (pw == null) throw new NeedPassword(); }
                try (InputStream in = z.getInputStream(h)) { s.copy(name, h.getLastModifiedTimeEpoch(), in); }
            }
        } catch (ZipException e) {
            if (enc && (e.getType() == ZipException.Type.WRONG_PASSWORD || e.getType() == ZipException.Type.CHECKSUM_MISMATCH)) throw new WrongPassword();
            throw e;
        }
    }

    // ---- tar (the stream is already gunzipped / unzstd'd) -----------------------------------------------------------------------
    private static void tar(InputStream raw, Sink s) throws IOException {
        try (TarArchiveInputStream t = new TarArchiveInputStream(raw)) {
            ArchiveEntry ae;
            while ((ae = t.getNextEntry()) != null) {
                if (!(ae instanceof TarArchiveEntry)) continue;
                TarArchiveEntry e = (TarArchiveEntry) ae;
                if (e.isSymbolicLink() || e.isLink()) continue;   // links could point outside the folder
                if (e.isDirectory()) { s.dir(e.getName()); continue; }
                if (!e.isFile()) continue;
                s.copy(e.getName(), time(e.getLastModifiedDate()), t);
            }
        }
    }

    // ---- 7z and rar: the 7-Zip engine (password protected, encrypted file names, RAR4 + RAR5) ----------------------------------------
    /** the file starts like a real 7z / rar (so a failed open without password means "encrypted file names", not "not an archive") */
    private static boolean validSignature(File f, int t) {
        try (InputStream in = new FileInputStream(f)) {
            byte[] b = new byte[6];
            int n = 0, r;
            while (n < 6 && (r = in.read(b, n, 6 - n)) > 0) n += r;
            if (n < 6) return false;
            if (t == SEVENZ) return b[0] == '7' && b[1] == 'z' && (b[2] & 0xFF) == 0xBC && (b[3] & 0xFF) == 0xAF && b[4] == 0x27 && b[5] == 0x1C;
            return b[0] == 'R' && b[1] == 'a' && b[2] == 'r' && b[3] == '!' && b[4] == 0x1A && b[5] == 0x07;
        } catch (IOException e) { return false; }
    }

    private static void engineExtract(File f, int t, String pw, Sink s) throws IOException {
        RandomAccessFile raf = null;
        RandomAccessFileInStream in = null;
        IInArchive a = null;
        try {
            raf = new RandomAccessFile(f, "r");
            in = new RandomAccessFileInStream(raf);
            try {
                a = pw == null ? SevenZip.openInArchive(null, in) : SevenZip.openInArchive(null, in, pw);
            } catch (SevenZipException e) {
                // encrypted file names: the archive can't even be listed without the password
                if (!validSignature(f, t)) throw new Unsupported("This isn't a valid " + (t == RAR ? "RAR" : "7z") + " archive");
                if (pw == null) throw new NeedPassword();
                throw new WrongPassword();
            }
            boolean enc = false;
            int n = a.getNumberOfItems();
            for (int i = 0; i < n; i++) if (Boolean.TRUE.equals(a.getProperty(i, PropID.ENCRYPTED))) { enc = true; break; }
            if (enc && pw == null) throw new NeedPassword();
            ExtractCb cb = new ExtractCb(a, s, pw);
            try {
                a.extract(null, false, cb);
            } catch (SevenZipException e) {
                if (cb.io != null) throw cb.io;
                if (cb.bad != null) {
                    if (enc) throw new WrongPassword();
                    throw new IOException("This archive is damaged (" + cb.bad + ")");
                }
                throw new IOException(e.getMessage() != null ? e.getMessage() : "Can't read this archive");
            }
            if (cb.io != null) throw cb.io;
        } catch (SevenZipException e) {
            throw new IOException(e.getMessage() != null ? e.getMessage() : "Can't read this archive");
        } finally {
            try { if (a != null) a.close(); } catch (Exception ignored) { }
            try { if (in != null) in.close(); } catch (Exception ignored) { }
            try { if (raf != null) raf.close(); } catch (Exception ignored) { }
        }
    }

    /** the "last modified" property: its constant is named differently in different builds of the engine, so it is looked up by name (null = not found: no dates) */
    private static final PropID MTIME = findProp("LAST_MODIFICATION_TIME", "LAST_WRITE_TIME", "MODIFICATION_TIME");

    private static PropID findProp(String... names) {
        for (String n : names) { try { return PropID.valueOf(n); } catch (IllegalArgumentException ignored) { } }
        return null;
    }

    /** receives the files of 7z / rar one after the other in a single pass (also right for solid archives) */
    private static final class ExtractCb implements IArchiveExtractCallback, ICryptoGetTextPassword {
        final IInArchive a; final Sink s; final String pw;
        OutputStream out; String curName; long curTime;
        IOException io; String bad;
        ExtractCb(IInArchive a, Sink s, String pw) { this.a = a; this.s = s; this.pw = pw; }

        private void closeOut() {
            if (out == null) return;
            try { out.close(); } catch (IOException e) { if (io == null) io = e; }
            out = null;
        }

        @Override public ISequentialOutStream getStream(int index, ExtractAskMode mode) throws SevenZipException {
            closeOut();
            curName = null;
            if (mode != ExtractAskMode.EXTRACT) return null;
            try {
                String name = a.getStringProperty(index, PropID.PATH);
                if (name == null || name.isEmpty()) name = "item" + index;
                if (Boolean.TRUE.equals(a.getProperty(index, PropID.IS_FOLDER))) { s.dir(name); return null; }
                Object tm = MTIME != null ? a.getProperty(index, MTIME) : null;
                curTime = tm instanceof Date ? ((Date) tm).getTime() : 0;
                out = s.open(name);
                if (out == null) return null;   // an unsafe path: skipped
                curName = name;
            } catch (IOException e) {
                io = e;
                throw new SevenZipException(e);
            }
            return data -> {
                try { out.write(data); return data.length; }
                catch (IOException e) { io = e; throw new SevenZipException(e); }
            };
        }

        @Override public void prepareOperation(ExtractAskMode mode) { }

        @Override public void setOperationResult(ExtractOperationResult r) throws SevenZipException {
            closeOut();
            if (io != null) throw new SevenZipException(io);
            if (r != ExtractOperationResult.OK) { bad = r.name(); throw new SevenZipException(r.name()); }
            if (curName != null) s.stamp(curName, curTime);
            curName = null;
        }

        @Override public void setTotal(long total) { }
        @Override public void setCompleted(long complete) { }
        @Override public String cryptoGetTextPassword() { return pw == null ? "" : pw; }
    }

    // ---------------------------------------------------------------- compress
    /** how to protect a new archive (ZIP and 7Z only; the tar types can't be encrypted) */
    static final class Opts {
        final String password;     // never empty
        final boolean zipAes;      // zip: AES-256 (true) or the old ZipCrypto (false, opens in more tools but is weak)
        final boolean hideNames;   // 7z: encrypt the file names too
        Opts(String password, boolean zipAes, boolean hideNames) { this.password = password; this.zipAes = zipAes; this.hideNames = hideNames; }
    }

    /** the formats offered when compressing, in the order they are shown (RAR can't be created) */
    enum Fmt {
        ZIP("ZIP", ".zip", "Works everywhere \u2022 password, AES-256", true),
        SEVENZ("7Z", ".7z", "Smallest size \u2022 password, AES-256, hidden names", true),
        TGZ("TAR.GZ", ".tar.gz", "Common on Linux and Mac", false),
        TZST("TAR.ZST", ".tar.zst", "Fast and small", false);
        final String label, ext, hint; final boolean encrypts;
        Fmt(String label, String ext, String hint, boolean encrypts) { this.label = label; this.ext = ext; this.hint = hint; this.encrypts = encrypts; }
        String choice() { return label + "  (" + ext + ")"; }
    }

    /** "Compress as": asks which type to create, then (zip / 7z) for an optional password; onPick gets the type and the protection (null = none) */
    static void chooseFormat(final Activity a, final BiConsumer<Fmt, Opts> onPick) {
        final Fmt[] all = Fmt.values();
        String[] names = new String[all.length];
        int[] icons = new int[all.length], ids = new int[all.length];
        for (int i = 0; i < all.length; i++) { names[i] = all[i].choice(); icons[i] = R.drawable.ic_compress; ids[i] = i; }
        Sheets.actions(a, "Compress as", "Choose the archive type", 0, names, icons, ids, true, id -> {
            final Fmt f = all[id];
            if (f.encrypts) ArchiveUi.protect(a, f, o -> onPick.accept(f, o));
            else onPick.accept(f, null);
        });
    }

    /** a free file name for the archive: base + the chosen extension (a name that already ends with a known archive extension is cut first) */
    static File outFile(File dir, String base, Fmt f) {
        String b = base;
        String l = b.toLowerCase(Locale.ROOT);
        for (Fmt x : Fmt.values()) if (l.endsWith(x.ext)) { b = b.substring(0, b.length() - x.ext.length()); break; }
        return Utils.unique(dir, b + f.ext);
    }

    /** packs files / folders into out as the chosen type (entries are relative to each item's parent folder). Background thread only. */
    static void compress(List<File> src, File out, Fmt f, Opts o) throws IOException {
        try {
            switch (f) {
                case ZIP:
                    if (o != null) zipOut(src, out, o); else Utils.zip(src, out);
                    break;
                case SEVENZ: sevenZOut(src, out, o); break;
                default: tarOut(src, out, f); break;
            }
        } catch (OutOfMemoryError oom) {
            out.delete();
            throw new IOException("Not enough memory to compress this");
        } catch (LinkageError le) {   // the zstd / 7-Zip native library did not load on this phone
            out.delete();
            throw new IOException("This archive type isn't available on this device");
        } catch (IOException | RuntimeException e) { out.delete(); throw e; }
    }

    /** two items with the same name (e.g. from search results) get " (1)", " (2)" so the archive doesn't clash */
    private static String entryName(File f, Set<String> used) {
        String nm = f.getName();
        for (int i = 1; !used.add(nm); i++) {
            String b0 = f.getName();
            int dot = f.isFile() ? b0.lastIndexOf('.') : -1;
            nm = dot > 0 ? b0.substring(0, dot) + " (" + i + ")" + b0.substring(dot) : b0 + " (" + i + ")";
        }
        return nm;
    }

    // ---- zip with a password -------------------------------------------------------------------------------------------------
    private static void zipOut(List<File> src, final File out, Opts o) throws IOException {
        ZipFile z = new ZipFile(out, o.password.toCharArray());
        Set<String> used = new HashSet<>();
        for (File x : src) {
            if (x.equals(out)) continue;
            String nm = entryName(x, used);
            ZipParameters p = new ZipParameters();
            p.setCompressionMethod(CompressionMethod.DEFLATE);
            p.setCompressionLevel(CompressionLevel.NORMAL);
            p.setEncryptFiles(true);
            if (o.zipAes) {
                p.setEncryptionMethod(EncryptionMethod.AES);
                p.setAesKeyStrength(AesKeyStrength.KEY_STRENGTH_256);
            } else {
                p.setEncryptionMethod(EncryptionMethod.ZIP_STANDARD);
            }
            p.setExcludeFileFilter(file -> file.equals(out));   // an archive made inside the folder it packs never packs itself
            if (x.isDirectory()) { p.setRootFolderNameInZip(nm); z.addFolder(x, p); }
            else { p.setFileNameInZip(nm); z.addFile(x, p); }
        }
    }

    // ---- tar.gz / tar.zst ----------------------------------------------------------------------------------------------------
    private static void tarOut(List<File> src, File out, Fmt f) throws IOException {
        OutputStream raw = new BufferedOutputStream(new FileOutputStream(out), 64 * 1024);
        try {
            OutputStream comp = f == Fmt.TGZ ? new GZIPOutputStream(raw, 64 * 1024) : new ZstdCompressorOutputStream(raw);
            try (TarArchiveOutputStream t = new TarArchiveOutputStream(comp)) {
                t.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
                t.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX);
                byte[] buf = new byte[64 * 1024];
                Set<String> used = new HashSet<>();
                for (File x : src) tarAdd(t, x, entryName(x, used), buf, out);
                t.finish();
            }
        } finally { try { raw.close(); } catch (IOException ignored) { } }
    }

    private static void tarAdd(TarArchiveOutputStream t, File f, String entry, byte[] buf, File out) throws IOException {
        if (f.equals(out)) return;
        if (f.isDirectory()) {
            if (Utils.isLink(f) && !entry.equals(f.getName())) return;   // a link to a folder could loop forever
            t.putArchiveEntry(new TarArchiveEntry(f, entry));
            t.closeArchiveEntry();
            File[] k = f.listFiles();
            if (k != null) for (File c : k) tarAdd(t, c, entry + "/" + c.getName(), buf, out);
        } else {
            t.putArchiveEntry(new TarArchiveEntry(f, entry));
            try (InputStream in = new FileInputStream(f)) { int n; while ((n = in.read(buf)) > 0) t.write(buf, 0, n); }
            t.closeArchiveEntry();
        }
    }

    // ---- 7z (the 7-Zip engine): optional password = AES-256, file names encrypted on request -------------------------------------
    private static final class Item {
        final File file; final String path; final boolean dir;
        Item(File file, String path, boolean dir) { this.file = file; this.path = path; this.dir = dir; }
    }

    private static void collect(File f, String entry, File out, List<Item> into) {
        if (f.equals(out)) return;
        if (f.isDirectory()) {
            if (Utils.isLink(f) && entry.indexOf('/') >= 0) return;   // a link to a folder could loop forever
            into.add(new Item(f, entry, true));
            File[] k = f.listFiles();
            if (k != null) for (File c : k) collect(c, entry + "/" + c.getName(), out, into);
        } else {
            into.add(new Item(f, entry, false));
        }
    }

    private static void sevenZOut(List<File> src, File out, Opts o) throws IOException {
        final List<Item> items = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (File x : src) collect(x, entryName(x, used), out, items);
        RandomAccessFile raf = null;
        IOutCreateArchive7z arc = null;
        CreateCb cb = new CreateCb(items, o != null ? o.password : null);
        try {
            raf = new RandomAccessFile(out, "rw");
            raf.setLength(0);
            arc = SevenZip.openOutArchive7z();
            arc.setLevel(3);   // a moderate dictionary: the native encoder must fit in a phone's memory
            arc.setSolid(true);
            if (o != null) arc.setHeaderEncryption(o.hideNames);   // the password itself comes through the callback; AES-256 is what 7-Zip uses for it
            arc.createArchive(new RandomAccessFileOutStream(raf), items.size(), cb);
            if (cb.io != null) throw cb.io;
        } catch (SevenZipException e) {
            if (cb.io != null) throw cb.io;
            throw new IOException(e.getMessage() != null ? e.getMessage() : "Can't create the 7z archive");
        } finally {
            cb.closeCur();
            try { if (arc != null) arc.close(); } catch (Exception ignored) { }
            try { if (raf != null) raf.close(); } catch (Exception ignored) { }
        }
    }

    private static final class CreateCb implements IOutCreateCallback<IOutItem7z>, ICryptoGetTextPassword {
        final List<Item> items; final String pw;
        RandomAccessFile cur; IOException io;
        CreateCb(List<Item> items, String pw) { this.items = items; this.pw = pw; }

        void closeCur() {
            if (cur == null) return;
            try { cur.close(); } catch (IOException ignored) { }
            cur = null;
        }

        @Override public void setTotal(long total) { }
        @Override public void setCompleted(long complete) { }

        @Override public IOutItem7z getItemInformation(int index, OutItemFactory<IOutItem7z> factory) throws SevenZipException {
            Item it = items.get(index);
            IOutItem7z o = factory.createOutItem();
            o.setPropertyPath(it.path);
            o.setPropertyIsDir(it.dir);
            if (!it.dir) o.setDataSize(it.file.length());
            o.setPropertyLastModificationTime(new Date(it.file.lastModified()));
            return o;
        }

        @Override public ISequentialInStream getStream(int index) throws SevenZipException {
            closeCur();
            Item it = items.get(index);
            if (it.dir) return null;
            try {
                cur = new RandomAccessFile(it.file, "r");
                return new RandomAccessFileInStream(cur);
            } catch (IOException e) {
                io = e;
                throw new SevenZipException(e);
            }
        }

        @Override public void setOperationResult(boolean operationResultOk) throws SevenZipException {
            closeCur();
            if (!operationResultOk) throw new SevenZipException("A file could not be added");
        }

        @Override public String cryptoGetTextPassword() { return pw == null ? "" : pw; }
    }
}
