package com.fm.files;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.widget.Toast;

import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Safe folder encryption: every file inside the Safe folder is AES-256-GCM encrypted at rest.
 *
 * File format (names are kept, so the type icon / sort / rename keep working; contents are ciphertext):
 *   8 bytes  magic "FMSF1\0\0\0"
 *   8 bytes  random nonce prefix
 *   then chunks of 64 KB plaintext, each stored as ciphertext + 16 byte GCM tag.
 *   chunk nonce = prefix (8) + chunk counter (4); AAD = 1 byte "this is the last chunk" flag
 *   (a cut-off file or a swapped / edited chunk fails the tag check).
 *
 * Key: one random 256-bit master key, stored only in wrapped form (AES-GCM, key held by the Android Keystore,
 * hardware-backed where the phone has it). It does not depend on the PIN, so changing the PIN or using the
 * security question never makes files unreadable, and a 4-6 digit PIN can not be brute forced offline against the files.
 *
 * Viewing / sharing: the file is decrypted to cache/safe_view (read-only copy) and removed again (app start, Safe closed, 15 min).
 */
final class SafeCrypt {
    private SafeCrypt() { }

    private static final byte[] MAGIC = {'F', 'M', 'S', 'F', '1', 0, 0, 0};
    private static final int CHUNK = 64 * 1024, TAG = 16, NONCE_PREFIX = 8;
    private static final String KS = "AndroidKeyStore", WRAP_ALIAS = "fm_safe_wrap", PREF_KEY = "safe_mk_v1";
    private static final String TMP_EXT = ".enc~", PART_EXT = ".part";
    static final long KEEP_MS = 15 * 60 * 1000L;

    private static volatile String rootAbs, rootCanon;
    private static SecretKey master;
    private static final SecureRandom RND = new SecureRandom();
    private static final AtomicBoolean migrating = new AtomicBoolean();

    // ------------------------------------------------------------ where is the Safe folder

    /** call once at app start (no disk access) */
    static void init(Context c) {
        File r = new File(c.getFilesDir(), "safe");
        rootAbs = r.getAbsolutePath();
        try { rootCanon = r.getCanonicalPath(); } catch (IOException e) { rootCanon = rootAbs; }
    }

    static boolean isSafePath(String p) {
        if (p == null) return false;
        String a = rootAbs, c = rootCanon;
        if (a == null) return false;
        return p.equals(a) || p.startsWith(a + "/") || (c != null && (p.equals(c) || p.startsWith(c + "/")));
    }

    static boolean isSafe(File f) { return f != null && isSafePath(f.getPath()); }

    /** a file that has to be decrypted before any other app / viewer can use it */
    static boolean needs(File f) { return f != null && isSafePath(f.getPath()) && f.isFile(); }

    // ------------------------------------------------------------ key

    private static SecretKey wrapKey() throws GeneralSecurityException, IOException {
        KeyStore ks = KeyStore.getInstance(KS);
        ks.load(null);
        if (!ks.containsAlias(WRAP_ALIAS)) {
            KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KS);
            kg.init(new KeyGenParameterSpec.Builder(WRAP_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build());
            kg.generateKey();
        }
        return (SecretKey) ks.getKey(WRAP_ALIAS, null);
    }

    /**
     * The master key. A stored key that can not be unwrapped is an ERROR (never replaced by a new one:
     * a new key would orphan every encrypted file).
     */
    private static synchronized SecretKey master(Context c) throws GeneralSecurityException, IOException {
        if (master != null) return master;
        SharedPreferences p = Utils.prefs(c);
        SecretKey wrap = wrapKey();
        String s = p.getString(PREF_KEY, null);
        if (s != null) {
            byte[] b = Base64.decode(s, Base64.NO_WRAP);
            Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
            ci.init(Cipher.DECRYPT_MODE, wrap, new GCMParameterSpec(128, b, 0, 12));
            byte[] raw = ci.doFinal(b, 12, b.length - 12);
            master = new SecretKeySpec(raw, "AES");
            Arrays.fill(raw, (byte) 0);
            return master;
        }
        byte[] raw = new byte[32];
        RND.nextBytes(raw);
        Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
        ci.init(Cipher.ENCRYPT_MODE, wrap);
        byte[] iv = ci.getIV(), ct = ci.doFinal(raw);
        byte[] all = new byte[iv.length + ct.length];
        System.arraycopy(iv, 0, all, 0, iv.length);
        System.arraycopy(ct, 0, all, iv.length, ct.length);
        if (!p.edit().putString(PREF_KEY, Base64.encodeToString(all, Base64.NO_WRAP)).commit())   // commit: the key must be on disk before any file is encrypted with it
            throw new IOException("Could not save the Safe key");
        master = new SecretKeySpec(raw, "AES");
        Arrays.fill(raw, (byte) 0);
        return master;
    }

    // ------------------------------------------------------------ stream format

    static boolean isEncrypted(File f) {
        if (f == null || !f.isFile() || f.length() < MAGIC.length + NONCE_PREFIX + TAG) return false;
        try (InputStream in = new FileInputStream(f)) {
            byte[] h = new byte[MAGIC.length];
            return readFull(in, h, h.length) == h.length && Arrays.equals(h, MAGIC);
        } catch (IOException e) { return false; }
    }

    private static int readFull(InputStream in, byte[] b, int n) throws IOException {
        int t = 0;
        while (t < n) { int r = in.read(b, t, n - t); if (r < 0) break; t += r; }
        return t;
    }

    private static byte[] nonce(byte[] prefix, int ctr) {
        byte[] n = new byte[12];
        System.arraycopy(prefix, 0, n, 0, NONCE_PREFIX);
        n[8] = (byte) (ctr >>> 24); n[9] = (byte) (ctr >>> 16); n[10] = (byte) (ctr >>> 8); n[11] = (byte) ctr;
        return n;
    }

    static void encryptStream(SecretKey key, InputStream in, OutputStream out) throws GeneralSecurityException, IOException {
        byte[] prefix = new byte[NONCE_PREFIX];
        RND.nextBytes(prefix);
        out.write(MAGIC); out.write(prefix);
        Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
        byte[] cur = new byte[CHUNK], nxt = new byte[CHUNK];
        int curN = readFull(in, cur, CHUNK);
        int ctr = 0;
        while (true) {
            int nxtN = curN < CHUNK ? 0 : readFull(in, nxt, CHUNK);   // read ahead: tells whether the chunk in hand is the last one
            boolean last = nxtN <= 0;
            ci.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, nonce(prefix, ctr++)));
            ci.updateAAD(new byte[]{(byte) (last ? 1 : 0)});
            out.write(ci.doFinal(cur, 0, curN));
            if (last) break;
            byte[] t = cur; cur = nxt; nxt = t; curN = nxtN;
        }
    }

    static void decryptStream(SecretKey key, InputStream in, OutputStream out) throws GeneralSecurityException, IOException {
        byte[] h = new byte[MAGIC.length + NONCE_PREFIX];
        if (readFull(in, h, h.length) != h.length) throw new EOFException("Not an encrypted Safe file");
        for (int i = 0; i < MAGIC.length; i++) if (h[i] != MAGIC[i]) throw new IOException("Not an encrypted Safe file");
        byte[] prefix = Arrays.copyOfRange(h, MAGIC.length, h.length);
        Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
        int full = CHUNK + TAG;
        byte[] cur = new byte[full], nxt = new byte[full];
        int curN = readFull(in, cur, full);
        int ctr = 0;
        while (true) {
            if (curN < TAG) throw new EOFException("File is cut off");
            int nxtN = curN < full ? 0 : readFull(in, nxt, full);
            boolean last = nxtN <= 0;
            ci.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, nonce(prefix, ctr++)));
            ci.updateAAD(new byte[]{(byte) (last ? 1 : 0)});
            out.write(ci.doFinal(cur, 0, curN));   // AEADBadTagException when the data was changed or cut
            if (last) break;
            byte[] t = cur; cur = nxt; nxt = t; curN = nxtN;
        }
    }

    // ------------------------------------------------------------ files / folders

    /** encrypts one file in place (temp file + rename: a crash never leaves a half-written original) */
    static void encryptFile(Context c, File f) throws GeneralSecurityException, IOException {
        if (!f.isFile() || isEncrypted(f)) return;
        SecretKey k = master(c);
        File tmp = new File(f.getParentFile(), "." + f.getName() + TMP_EXT);
        long stamp = f.lastModified();
        try {
            try (InputStream in = new FileInputStream(f); FileOutputStream out = new FileOutputStream(tmp)) {
                java.io.BufferedOutputStream bo = new java.io.BufferedOutputStream(out, CHUNK + TAG);
                encryptStream(k, new java.io.BufferedInputStream(in, CHUNK), bo);
                bo.flush();           // the buffer first ...
                out.getFD().sync();   // ... then the disk, and only then the rename
            }
            tmp.setLastModified(stamp);
            if (!tmp.renameTo(f)) throw new IOException("Could not replace " + f.getName());
        } finally {
            if (tmp.exists()) tmp.delete();
        }
    }

    /** a file or a whole folder; one bad file does not stop the others (it stays as it was and is retried by migrate) */
    static int encryptTree(Context c, File f) {
        int n = 0;
        if (f == null) return 0;
        if (f.isDirectory()) {
            if (Utils.isLink(f)) return 0;
            File[] k = f.listFiles();
            if (k != null) for (File x : k) n += encryptTree(c, x);
        } else if (f.isFile() && !f.getName().endsWith(TMP_EXT) && !isEncrypted(f)) {
            try { encryptFile(c, f); n++; } catch (Exception e) { Utils.log(e); }
        }
        return n;
    }

    /** decrypts src into the exact file dst (a not encrypted legacy file is just copied) */
    static void decryptTo(Context c, File src, File dst) throws GeneralSecurityException, IOException {
        File part = new File(dst.getParentFile(), dst.getName() + PART_EXT);
        try {
            try (InputStream in = new java.io.BufferedInputStream(new FileInputStream(src), CHUNK + TAG);
                 OutputStream out = new java.io.BufferedOutputStream(new FileOutputStream(part), CHUNK)) {
                if (isEncrypted(src)) decryptStream(master(c), in, out);
                else { byte[] b = new byte[64 * 1024]; int r; while ((r = in.read(b)) > 0) out.write(b, 0, r); }
            }
            part.setLastModified(src.lastModified());
            if (!part.renameTo(dst)) throw new IOException("Could not write " + dst.getName());
        } finally {
            if (part.exists()) part.delete();
        }
    }

    /** the Safe item (file or folder) decrypted into dstDir under a unique name. cut = the encrypted original is removed afterwards */
    static File exportTree(Context c, File src, File dstDir, boolean cut) throws GeneralSecurityException, IOException {
        dstDir.mkdirs();
        File dst = Utils.unique(dstDir, src.getName());
        try { exportInner(c, src, dst); }
        catch (GeneralSecurityException | IOException | RuntimeException e) { Utils.deleteRec(dst); throw e; }
        if (cut) Utils.deleteRec(src);
        return dst;
    }

    private static void exportInner(Context c, File src, File dst) throws GeneralSecurityException, IOException {
        if (src.isDirectory()) {
            if (Utils.isLink(src)) return;
            dst.mkdirs();
            File[] k = src.listFiles();
            if (k != null) for (File x : k) { if (x.getName().endsWith(TMP_EXT)) continue; exportInner(c, x, Utils.unique(dst, x.getName())); }
        } else decryptTo(c, src, dst);
    }

    /** copy / move for every screen: out of the Safe = decrypt, into the Safe = encrypt, inside the Safe = as it is */
    static File transfer(Context c, File f, File target, boolean cut) throws Exception {
        boolean from = isSafe(f), to = isSafe(target);
        if (from && !to) return exportTree(c, f, target, cut);
        File n = cut ? Utils.moveRec(f, target) : Utils.copyRec(f, target);
        if (n != null && to && !from) encryptTree(c, n);
        return n;
    }

    // ------------------------------------------------------------ read-only plain copies in the cache (viewing / sharing)

    private static File viewRoot(Context c) { return new File(c.getCacheDir(), "safe_view"); }

    private static File viewDir(Context c, File f) {
        return new File(viewRoot(c), Integer.toHexString(f.getAbsolutePath().hashCode()) + "_" + f.lastModified() + "_" + f.length());
    }

    /** the decrypted copy of a Safe file (made once, reused until it is wiped). A file that is not encrypted (old Safe content) is returned as it is */
    static File plainCopy(Context c, File f) throws GeneralSecurityException, IOException {
        if (!f.isFile() || !isEncrypted(f)) return f;
        File dir = viewDir(c, f);
        File out = new File(dir, f.getName());
        if (out.isFile()) return out;   // only a finished copy has the final name (see decryptTo)
        dir.mkdirs();
        decryptTo(c, f, out);
        out.setReadOnly();   // an editor can not save into it (the changes would be lost when the copy is wiped)
        return out;
    }

    /** a file -> its plain copy; a folder -> a plain copy of the whole folder (used by share) */
    static File plainTree(Context c, File f) throws GeneralSecurityException, IOException {
        if (!isSafe(f)) return f;
        if (f.isFile()) return plainCopy(c, f);
        File dir = new File(viewRoot(c), "t" + Integer.toHexString(f.getAbsolutePath().hashCode()) + "_" + System.nanoTime());
        return exportTree(c, f, dir, false);
    }

    /** removes the plain copies older than minAgeMs (0 = all of them) */
    static void wipeCache(Context c, long minAgeMs) {
        try {
            File[] k = viewRoot(c).listFiles();
            if (k == null) return;
            long now = System.currentTimeMillis();
            for (File x : k) if (minAgeMs <= 0 || now - x.lastModified() >= minAgeMs) Utils.deleteRec(x);
        } catch (Throwable t) { Utils.log(t); }
    }

    // ------------------------------------------------------------ background helpers (decrypt off the main thread, then continue on it)

    interface Done<T> { void run(T result); }

    private static void fail(Context c) { Toast.makeText(c.getApplicationContext(), "Can't decrypt this file", Toast.LENGTH_SHORT).show(); }

    static void plainAsync(final Context c, final File f, final Done<File> d) {
        final Handler h = new Handler(Looper.getMainLooper());
        if (f.length() > (24L << 20)) Toast.makeText(c.getApplicationContext(), "Decrypting\u2026", Toast.LENGTH_SHORT).show();
        Utils.IO.execute(() -> {
            File p = null;
            try { p = plainCopy(c, f); } catch (Throwable t) { Utils.log(t); }
            final File r = p;
            h.post(() -> { if (r == null) fail(c); else d.run(r); });
        });
    }

    /** every item that lives in the Safe is swapped for its plain copy; the others stay. Calls d with the new list */
    static void plainAllAsync(final Context c, final List<File> fs, final Done<List<File>> d) {
        final Handler h = new Handler(Looper.getMainLooper());
        Toast.makeText(c.getApplicationContext(), "Decrypting\u2026", Toast.LENGTH_SHORT).show();
        Utils.IO.execute(() -> {
            List<File> out = new ArrayList<>();
            boolean ok = true;
            for (File f : fs) {
                try { out.add(plainTree(c, f)); } catch (Throwable t) { Utils.log(t); ok = false; }
            }
            final boolean good = ok && !out.isEmpty();
            h.post(() -> { if (!good) fail(c); else d.run(out); });
        });
    }

    static boolean anySafe(List<File> fs) {
        if (fs != null) for (File f : fs) if (isSafe(f)) return true;
        return false;
    }

    // ------------------------------------------------------------ old plain files already in the Safe

    /** encrypts everything in the Safe that is not encrypted yet (files put there by older versions). Runs on a background thread */
    static void migrate(Context c) {
        if (!migrating.compareAndSet(false, true)) return;
        try {
            File root = Utils.safeDir(c);
            cleanTemps(root);
            int n = encryptTree(c, root);
            if (n > 0) {
                Utils.touch();
                // thumbnails of the files that were in the Safe as plain pictures are in Glide's cache: they go too
                try { com.bumptech.glide.Glide.get(c).clearDiskCache(); } catch (Throwable t) { Utils.log(t); }
                new Handler(Looper.getMainLooper()).post(() -> { try { com.bumptech.glide.Glide.get(c).clearMemory(); } catch (Throwable ignored) { } });
            }
        } catch (Throwable t) { Utils.log(t); }
        finally { migrating.set(false); }
    }

    private static void cleanTemps(File dir) {
        File[] k = dir.listFiles();
        if (k == null) return;
        for (File x : k) {
            if (x.isDirectory() && !Utils.isLink(x)) cleanTemps(x);
            else if (x.getName().endsWith(TMP_EXT) || x.getName().endsWith(PART_EXT)) x.delete();
        }
    }
}
