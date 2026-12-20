package com.fm.files;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Point;
import android.media.MediaScannerConnection;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Makes "Falco Files" appear in the system file picker (the "Open from" list that every app's upload / attach / save button opens).
 * The person picks a file from Falco Files there and the app that asked for it gets that file.
 *
 * Document id = the absolute path of the file / folder. Roots = device storage (+ memory card / USB if mounted).
 * The provider is only visible while "All files access" is granted (same permission the file manager itself uses).
 * It is exported, but protected with android.permission.MANAGE_DOCUMENTS: only the system picker can talk to it,
 * other apps only get the single files the person chose (uri permission grants).
 */
public class FmDocumentsProvider extends DocumentsProvider {

    private static final String[] DEFAULT_ROOT_PROJECTION = {
            Root.COLUMN_ROOT_ID, Root.COLUMN_FLAGS, Root.COLUMN_ICON, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY,
            Root.COLUMN_DOCUMENT_ID, Root.COLUMN_MIME_TYPES, Root.COLUMN_AVAILABLE_BYTES, Root.COLUMN_CAPACITY_BYTES
    };
    private static final String[] DEFAULT_DOC_PROJECTION = {
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS
    };
    private static final int MAX_SEARCH_RESULTS = 60;

    /** v358: false = the picker's "Open from" list shows only the "Falco Files" app entry with the arrow (GetContentActivity: a tap opens Falco Files'
     *  own picker, like the phone's Files app). true = Falco Files is ALSO offered as a storage the system picker browses itself - that also works for
     *  apps that ask with ACTION_OPEN_DOCUMENT (those never list app entries), but a tap then browses inside the system screen instead of opening the app. */
    static final boolean SHOW_ROOT_IN_PICKER = false;

    /** storage roots (cached a few seconds: every listed file is checked against them) */
    private volatile List<File> rootCache = new ArrayList<>();
    private volatile long rootCacheTime = 0;

    @Override public boolean onCreate() { return true; }

    static String authority(Context c) { return c.getPackageName() + ".documents"; }

    /** tell the system picker that the root list changed (call when "All files access" was just granted / taken away) */
    static void notifyRootsChanged(Context c) {
        try { c.getContentResolver().notifyChange(DocumentsContract.buildRootsUri(authority(c)), null); }
        catch (Throwable t) { Utils.log(t); }
    }

    // ------------------------------------------------------------------ roots

    private List<File> rootDirs() {
        long now = System.currentTimeMillis();
        List<File> cached = rootCache;
        if (!cached.isEmpty() && now - rootCacheTime < 10_000) return cached;
        List<File> out = new ArrayList<>();
        out.add(Environment.getExternalStorageDirectory());
        try {
            StorageManager sm = (StorageManager) getContext().getSystemService(Context.STORAGE_SERVICE);
            for (StorageVolume v : sm.getStorageVolumes()) {
                if (v.isPrimary() || !v.isRemovable()) continue;
                if (!Environment.MEDIA_MOUNTED.equals(v.getState())) continue;
                File d = volDir(v);
                if (d != null && d.isDirectory()) out.add(d);
            }
        } catch (Throwable t) { Utils.log(t); }
        rootCache = out;
        rootCacheTime = now;
        return out;
    }

    private static File volDir(StorageVolume v) {
        try {
            if (Build.VERSION.SDK_INT >= 30) return v.getDirectory();
            return new File((String) v.getClass().getMethod("getPath").invoke(v));
        } catch (Throwable t) { return null; }
    }

    @Override public Cursor queryRoots(String[] projection) {
        final MatrixCursor result = new MatrixCursor(projection != null ? projection : DEFAULT_ROOT_PROJECTION);
        final Context c = getContext();
        if (!SHOW_ROOT_IN_PICKER || c == null || !Utils.hasAccess(c)) return result;   // hidden by choice, or no "All files access" yet
        rootCacheTime = 0;
        rootCache = new ArrayList<>();
        String app = c.getString(R.string.app_name);
        boolean first = true;
        for (File dir : rootDirs()) {
            boolean primary = first;
            first = false;
            String summary = null;   // no "Device storage" line under the name: just "Falco Files"
            if (!primary) {
                for (Utils.Vol v : Utils.volumes(c)) if (!v.primary && v.dir != null && v.dir.equals(dir)) { summary = v.name; break; }
                if (summary == null || summary.trim().isEmpty()) summary = "SD card";
            }
            MatrixCursor.RowBuilder row = result.newRow();
            row.add(Root.COLUMN_ROOT_ID, dir.getPath());
            row.add(Root.COLUMN_FLAGS, Root.FLAG_LOCAL_ONLY | Root.FLAG_SUPPORTS_CREATE | Root.FLAG_SUPPORTS_SEARCH | Root.FLAG_SUPPORTS_IS_CHILD);
            row.add(Root.COLUMN_ICON, R.mipmap.ic_launcher);
            row.add(Root.COLUMN_TITLE, primary ? app : app + " - " + summary);
            row.add(Root.COLUMN_SUMMARY, null);
            row.add(Root.COLUMN_DOCUMENT_ID, dir.getPath());
            row.add(Root.COLUMN_MIME_TYPES, "*/*");
        }
        return result;
    }

    // ------------------------------------------------------------------ path safety

    private boolean isRoot(File f) {
        String p = canon(f);
        if (p == null) return false;
        for (File r : rootDirs()) if (p.equals(canon(r))) return true;
        return false;
    }

    private static String canon(File f) {
        try { return f.getCanonicalPath(); } catch (IOException e) { return null; }
    }

    /** the file for a document id - only inside the storage roots, and never inside other apps' Android/data and Android/obb */
    private File fileFor(String documentId) throws FileNotFoundException {
        if (documentId == null || documentId.isEmpty()) throw new FileNotFoundException("No document id");
        File f = new File(documentId);
        String p = canon(f);
        if (p == null) throw new FileNotFoundException("Bad path: " + documentId);
        for (File r : rootDirs()) {
            String rp = canon(r);
            if (rp == null) continue;
            if (p.equals(rp) || p.startsWith(rp + "/")) {
                String rel = p.length() > rp.length() ? p.substring(rp.length() + 1) : "";
                if (rel.equals("Android/data") || rel.startsWith("Android/data/") || rel.equals("Android/obb") || rel.startsWith("Android/obb/"))
                    throw new FileNotFoundException("Not available: " + documentId);
                return f;
            }
        }
        throw new FileNotFoundException("Outside storage: " + documentId);
    }

    private static String docId(File f) { return f.getPath(); }

    @Override public boolean isChildDocument(String parentDocumentId, String documentId) {
        try {
            String pp = canon(fileFor(parentDocumentId)), cp = canon(fileFor(documentId));
            return pp != null && cp != null && cp.startsWith(pp.endsWith("/") ? pp : pp + "/");
        } catch (FileNotFoundException e) { return false; }
    }

    // ------------------------------------------------------------------ documents

    private static String mimeOf(File f) {
        if (f.isDirectory()) return Document.MIME_TYPE_DIR;
        String n = f.getName();
        int i = n.lastIndexOf('.');
        if (i >= 0 && i < n.length() - 1) {
            String t = MimeTypeMap.getSingleton().getMimeTypeFromExtension(n.substring(i + 1).toLowerCase(Locale.ROOT));
            if (t != null) return t;
        }
        return "application/octet-stream";
    }

    @Override public String getDocumentType(String documentId) throws FileNotFoundException {
        return mimeOf(fileFor(documentId));
    }

    private void includeFile(MatrixCursor result, File f) {
        int flags = 0;
        boolean parentWritable = false;
        File par = f.getParentFile();
        if (par != null && !isRoot(f)) parentWritable = par.canWrite();
        if (f.isDirectory()) {
            if (f.canWrite()) flags |= Document.FLAG_DIR_SUPPORTS_CREATE;
        } else if (f.canWrite()) {
            flags |= Document.FLAG_SUPPORTS_WRITE;
        }
        if (parentWritable) flags |= Document.FLAG_SUPPORTS_DELETE | Document.FLAG_SUPPORTS_RENAME | Document.FLAG_SUPPORTS_MOVE;
        String mime = mimeOf(f);
        if (mime.startsWith("image/") && !mime.contains("svg")) flags |= Document.FLAG_SUPPORTS_THUMBNAIL;
        String name = isRoot(f) ? getContext().getString(R.string.app_name) : f.getName();
        MatrixCursor.RowBuilder row = result.newRow();
        row.add(Document.COLUMN_DOCUMENT_ID, docId(f));
        row.add(Document.COLUMN_DISPLAY_NAME, name);
        row.add(Document.COLUMN_SIZE, f.isDirectory() ? null : f.length());
        row.add(Document.COLUMN_MIME_TYPE, mime);
        row.add(Document.COLUMN_LAST_MODIFIED, f.lastModified());
        row.add(Document.COLUMN_FLAGS, flags);
    }

    @Override public Cursor queryDocument(String documentId, String[] projection) throws FileNotFoundException {
        MatrixCursor result = new MatrixCursor(projection != null ? projection : DEFAULT_DOC_PROJECTION);
        includeFile(result, fileFor(documentId));
        return result;
    }

    @Override public Cursor queryChildDocuments(String parentDocumentId, String[] projection, String sortOrder) throws FileNotFoundException {
        MatrixCursor result = new MatrixCursor(projection != null ? projection : DEFAULT_DOC_PROJECTION);
        File parent = fileFor(parentDocumentId);
        File[] kids = parent.listFiles();
        if (kids != null) {
            for (File k : kids) {
                try { fileFor(docId(k)); } catch (FileNotFoundException e) { continue; }   // skips Android/data + Android/obb
                includeFile(result, k);
            }
        }
        result.setNotificationUri(getContext().getContentResolver(), DocumentsContract.buildChildDocumentsUri(authority(getContext()), parentDocumentId));
        return result;
    }

    @Override public Cursor querySearchDocuments(String rootId, String query, String[] projection) throws FileNotFoundException {
        MatrixCursor result = new MatrixCursor(projection != null ? projection : DEFAULT_DOC_PROJECTION);
        File root = fileFor(rootId);
        String q = query == null ? "" : query.toLowerCase(Locale.ROOT).trim();
        if (q.isEmpty()) return result;
        ArrayDeque<File> todo = new ArrayDeque<>();
        todo.add(root);
        long stop = System.currentTimeMillis() + 8000;   // a search never runs longer than 8 seconds
        while (!todo.isEmpty() && result.getCount() < MAX_SEARCH_RESULTS && System.currentTimeMillis() < stop) {
            File dir = todo.removeFirst();
            File[] kids = dir.listFiles();
            if (kids == null) continue;
            for (File k : kids) {
                if (result.getCount() >= MAX_SEARCH_RESULTS) break;
                try { fileFor(docId(k)); } catch (FileNotFoundException e) { continue; }
                if (k.getName().toLowerCase(Locale.ROOT).contains(q)) includeFile(result, k);
                if (k.isDirectory() && !k.getName().startsWith(".")) todo.add(k);
            }
        }
        return result;
    }

    // ------------------------------------------------------------------ open / thumbnails

    @Override public ParcelFileDescriptor openDocument(String documentId, String mode, CancellationSignal signal) throws FileNotFoundException {
        final File f = fileFor(documentId);
        int m = ParcelFileDescriptor.parseMode(mode);
        if (mode != null && mode.indexOf('w') >= 0) {
            // written by the other app: when it closes the file, let the gallery / music apps see it
            final Context c = getContext();
            try {
                return ParcelFileDescriptor.open(f, m, new Handler(Looper.getMainLooper()), e -> {
                    if (e == null && c != null) MediaScannerConnection.scanFile(c, new String[]{f.getPath()}, null, null);
                });
            } catch (IOException e) { throw new FileNotFoundException("Failed to open " + documentId + ": " + e.getMessage()); }
        }
        return ParcelFileDescriptor.open(f, m);
    }

    @Override public AssetFileDescriptor openDocumentThumbnail(String documentId, Point sizeHint, CancellationSignal signal) throws FileNotFoundException {
        File f = fileFor(documentId);
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        if (o.outWidth <= 0 || o.outHeight <= 0) throw new FileNotFoundException("No thumbnail");
        int target = sizeHint == null ? 256 : Math.max(sizeHint.x, sizeHint.y);
        if (target <= 0) target = 256;
        int s = 1;
        while (o.outWidth / (s * 2) >= target && o.outHeight / (s * 2) >= target) s *= 2;
        o.inJustDecodeBounds = false;
        o.inSampleSize = s;
        Bitmap bm = BitmapFactory.decodeFile(f.getPath(), o);
        if (bm == null) throw new FileNotFoundException("No thumbnail");
        File dir = new File(getContext().getCacheDir(), "docthumb");
        dir.mkdirs();
        File out = new File(dir, Integer.toHexString((f.getPath() + f.lastModified() + target).hashCode()) + ".jpg");
        try {
            if (!out.exists()) {
                try (FileOutputStream os = new FileOutputStream(out)) { bm.compress(Bitmap.CompressFormat.JPEG, 85, os); }
            }
        } catch (IOException e) {
            out.delete();
            throw new FileNotFoundException("No thumbnail");
        } finally { bm.recycle(); }
        return new AssetFileDescriptor(ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_ONLY), 0, AssetFileDescriptor.UNKNOWN_LENGTH);
    }

    // ------------------------------------------------------------------ create / rename / move / delete

    private void notifyChildren(File parent) {
        try {
            if (parent != null) getContext().getContentResolver().notifyChange(
                    DocumentsContract.buildChildDocumentsUri(authority(getContext()), docId(parent)), null);
        } catch (Throwable t) { Utils.log(t); }
    }

    /** name that does not exist yet in that folder: "photo.jpg" -> "photo (1).jpg" */
    private static File uniqueFile(File parent, String name) {
        File f = new File(parent, name);
        if (!f.exists()) return f;
        String base = name, ext = "";
        int i = name.lastIndexOf('.');
        if (i > 0) { base = name.substring(0, i); ext = name.substring(i); }
        for (int n = 1; n < 10000; n++) {
            f = new File(parent, base + " (" + n + ")" + ext);
            if (!f.exists()) return f;
        }
        return new File(parent, base + "_" + System.currentTimeMillis() + ext);
    }

    private static String cleanName(String n) {
        String s = n == null ? "" : n.replace('/', '_').replace('\\', '_').trim();
        if (s.isEmpty() || s.equals(".") || s.equals("..")) s = "file";
        return s;
    }

    @Override public String createDocument(String parentDocumentId, String mimeType, String displayName) throws FileNotFoundException {
        File parent = fileFor(parentDocumentId);
        if (!parent.isDirectory()) throw new FileNotFoundException("Not a folder: " + parentDocumentId);
        File f = uniqueFile(parent, cleanName(displayName));
        try {
            if (Document.MIME_TYPE_DIR.equals(mimeType)) {
                if (!f.mkdir()) throw new IOException("mkdir failed");
            } else {
                if (!f.createNewFile()) throw new IOException("create failed");
            }
        } catch (IOException e) {
            throw new FileNotFoundException("Failed to create " + displayName + ": " + e.getMessage());
        }
        notifyChildren(parent);
        return docId(f);
    }

    @Override public String renameDocument(String documentId, String displayName) throws FileNotFoundException {
        File f = fileFor(documentId);
        if (isRoot(f)) throw new FileNotFoundException("Can't rename storage");
        File target = uniqueFile(f.getParentFile(), cleanName(displayName));
        if (target.getPath().equals(f.getPath())) return null;
        if (!f.renameTo(target)) throw new FileNotFoundException("Failed to rename " + documentId);
        notifyChildren(f.getParentFile());
        MediaScannerConnection.scanFile(getContext(), new String[]{f.getPath(), target.getPath()}, null, null);
        return docId(target);
    }

    @Override public String moveDocument(String sourceDocumentId, String sourceParentDocumentId, String targetParentDocumentId) throws FileNotFoundException {
        File src = fileFor(sourceDocumentId);
        File dstDir = fileFor(targetParentDocumentId);
        if (isRoot(src)) throw new FileNotFoundException("Can't move storage");
        if (!dstDir.isDirectory()) throw new FileNotFoundException("Not a folder: " + targetParentDocumentId);
        File dst = uniqueFile(dstDir, src.getName());
        if (!src.renameTo(dst)) {
            // other storage (memory card <-> phone): copy, then delete the original
            try { copyRecursive(src, dst); } catch (IOException e) { deleteRecursive(dst); throw new FileNotFoundException("Failed to move: " + e.getMessage()); }
            deleteRecursive(src);
        }
        notifyChildren(src.getParentFile());
        notifyChildren(dstDir);
        MediaScannerConnection.scanFile(getContext(), new String[]{src.getPath(), dst.getPath()}, null, null);
        return docId(dst);
    }

    @Override public void deleteDocument(String documentId) throws FileNotFoundException {
        File f = fileFor(documentId);
        if (isRoot(f)) throw new FileNotFoundException("Can't delete storage");
        File parent = f.getParentFile();
        if (!deleteRecursive(f)) throw new FileNotFoundException("Failed to delete " + documentId);
        notifyChildren(parent);
        MediaScannerConnection.scanFile(getContext(), new String[]{f.getPath()}, null, null);
    }

    private static boolean deleteRecursive(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRecursive(k);
        }
        return f.delete() || !f.exists();
    }

    private static void copyRecursive(File src, File dst) throws IOException {
        if (src.isDirectory()) {
            if (!dst.mkdirs() && !dst.isDirectory()) throw new IOException("mkdir failed");
            File[] kids = src.listFiles();
            if (kids != null) for (File k : kids) copyRecursive(k, new File(dst, k.getName()));
        } else {
            try (InputStream in = new java.io.FileInputStream(src); OutputStream out = new FileOutputStream(dst)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
        }
    }
}
