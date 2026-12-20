package com.fm.files;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import androidx.core.content.FileProvider;
import java.io.File;
import java.util.ArrayList;

/**
 * Other apps (QuickChat) call this to choose files / folders: action com.fm.files.action.PICK.
 * Files come back as content uris (ClipData), folders as paths in the "folders" extra.
 * No storage access yet -> RESULT_FIRST_USER (the caller falls back to its own picker).
 */
public class PickActivity extends Activity {
    /** "files" = only files can be selected, "folders" = only folders; missing = both (older callers) */
    static final String EXTRA_MODE = "com.fm.files.extra.MODE";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Utils.hasAccess(this)) { setResult(RESULT_FIRST_USER); finish(); return; }
        if (b != null) return;
        BrowserActivity.CHAT_BASKET.clear();   // a new picker session starts with an empty send list
        startActivityForResult(new Intent(this, BrowserActivity.class)
                .putExtra("chatmode", getIntent().getStringExtra(EXTRA_MODE))
                .putExtra(BrowserActivity.X_MODE, "path")
                .putExtra(BrowserActivity.X_PATH, Environment.getExternalStorageDirectory().getPath())
                .putExtra(BrowserActivity.X_TITLE, "Device storage")
                .putExtra("tagpick", 0).putExtra("chatpick", true), 1);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        BrowserActivity.CHAT_BASKET.clear();
        final String mode = getIntent().getStringExtra(EXTRA_MODE);
        ArrayList<String> ps = data == null ? null : data.getStringArrayListExtra("tagpick_paths");
        if (res != RESULT_OK || ps == null || ps.isEmpty()) { setResult(RESULT_CANCELED); finish(); return; }
        Intent out = new Intent();
        ClipData clip = null;
        ArrayList<String> folders = new ArrayList<>();
        for (String p : ps) {
            File f = new File(p);
            if (f.isDirectory()) { if (!"files".equals(mode)) folders.add(p); continue; }
            if (!f.isFile() || "folders".equals(mode)) continue;
            Uri u = FileProvider.getUriForFile(this, getPackageName() + ".provider", f);
            if (clip == null) clip = new ClipData("files", new String[]{"*/*"}, new ClipData.Item(u));
            else clip.addItem(new ClipData.Item(u));
        }
        if (clip != null) out.setClipData(clip);
        out.putStringArrayListExtra("folders", folders);
        out.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        setResult(RESULT_OK, out);
        finish();
    }
}
