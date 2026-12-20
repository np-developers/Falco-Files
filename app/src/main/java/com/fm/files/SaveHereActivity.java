package com.fm.files;

import android.app.Activity;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * "Falco Files" in the system share sheet. Any app can share any file (or text) to it: this screen opens the folder picker
 * (it starts in the folder used last time, otherwise Downloads), the person walks to any folder and taps "Save here",
 * and the shared files are copied there. No UI of its own: it is only the doorway to the picker and the copy.
 */
public class SaveHereActivity extends Activity {
    private static final int REQ = 41;
    private static final String K_LAST = "save_here_last";
    private final List<Uri> uris = new ArrayList<>();
    private String text;                                 // plain text shared (no file): saved as a .txt

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Utils.hasAccess(this)) {
            Toast.makeText(this, "Allow All files access in Falco Files first", Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }
        read(getIntent());
        if (uris.isEmpty() && (text == null || text.isEmpty())) {
            Toast.makeText(this, "Nothing to save", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        if (b != null) return;   // recreated while the picker is open: the picker's result comes back by itself
        File start = new File(Utils.prefs(this).getString(K_LAST, Utils.downloads().getPath()));
        if (!start.isDirectory()) start = Utils.downloads();
        startActivityForResult(new Intent(this, BrowserActivity.class)
                .putExtra(BrowserActivity.X_MODE, "path")
                .putExtra(BrowserActivity.X_PATH, start.getPath())
                .putExtra(BrowserActivity.X_TITLE, "Save to…")
                .putExtra("pick", true).putExtra("pick_cut", false).putExtra("pick_ok", "Save here"), REQ);
    }

    private void read(Intent in) {
        if (in == null) return;
        String act = in.getAction();
        if (Intent.ACTION_SEND_MULTIPLE.equals(act)) {
            ArrayList<Uri> l = in.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (l != null) for (Uri u : l) if (u != null) uris.add(u);
        } else if (Intent.ACTION_SEND.equals(act)) {
            Uri u = in.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) uris.add(u);
            else text = in.getStringExtra(Intent.EXTRA_TEXT);
        }
        if (uris.isEmpty() && text == null) {   // some apps only fill the ClipData
            ClipData cd = in.getClipData();
            if (cd != null) for (int i = 0; i < cd.getItemCount(); i++) {
                Uri u = cd.getItemAt(i).getUri();
                if (u != null) uris.add(u);
            }
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        String d = res == RESULT_OK && data != null ? data.getStringExtra(BrowserActivity.X_PATH) : null;
        if (req != REQ || d == null) { finish(); return; }
        final File dir = new File(d);
        Utils.prefs(this).edit().putString(K_LAST, dir.getPath()).apply();
        final android.content.Context app = getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        final List<Uri> list = new ArrayList<>(uris);
        final String txt = text;
        Toast.makeText(app, "Saving…", Toast.LENGTH_SHORT).show();
        Utils.IO.execute(() -> {
            int ok = 0, fail = 0;
            for (Uri u : list) { if (copy(app, u, dir)) ok++; else fail++; }
            if (list.isEmpty() && txt != null) {
                try (OutputStream o = new FileOutputStream(Utils.unique(dir, "Shared text.txt"))) { o.write(txt.getBytes("UTF-8")); ok++; }
                catch (Throwable t) { Utils.log(t); fail++; }
            }
            Utils.touch();
            final String msg = fail == 0 ? (ok == 1 ? "Saved to " : ok + " files saved to ") + dir.getName()
                    : ok + " saved, " + fail + " could not be saved";
            main.post(() -> Toast.makeText(app, msg, Toast.LENGTH_LONG).show());
        });
        finish();
    }

    private static boolean copy(android.content.Context c, Uri u, File dir) {
        File out = null;
        try {
            String name = nameOf(c, u);
            out = Utils.unique(dir, name);
            try (InputStream in = c.getContentResolver().openInputStream(u); OutputStream o = new FileOutputStream(out)) {
                if (in == null) return false;
                byte[] buf = new byte[128 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            }
            return true;
        } catch (Throwable t) {
            Utils.log(t);
            if (out != null) out.delete();
            return false;
        }
    }

    /** the file's own name: from the provider, else from the uri path, else a made-up one; never a path */
    private static String nameOf(android.content.Context c, Uri u) {
        String n = null;
        if (ContentResolver.SCHEME_CONTENT.equals(u.getScheme())) {
            try (Cursor q = c.getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (q != null && q.moveToFirst()) n = q.getString(0);
            } catch (Throwable ignored) { }
        }
        if (n == null || n.isEmpty()) n = u.getLastPathSegment();
        if (n == null || n.isEmpty()) n = "file";
        n = n.substring(n.lastIndexOf('/') + 1).replace('\n', ' ').trim();
        return n.isEmpty() || n.equals(".") || n.equals("..") ? "file" : n;
    }
}
