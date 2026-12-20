package com.fm.files;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;
import java.io.File;

/** A home-screen shortcut was tapped: opens the file (viewer / player / app) or the folder, then goes away. */
public class ShortcutOpenActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        try { open(); } catch (Throwable t) { Utils.log(t); Toast.makeText(this, "Can't open this shortcut", Toast.LENGTH_SHORT).show(); }
        finish();
        overridePendingTransition(0, 0);
    }

    private void open() {
        String p = getIntent().getStringExtra("path");
        if (p == null) return;
        if (!Utils.hasAccess(this)) {   // no storage access yet: the app asks for it
            startActivity(new Intent(this, MainActivity.class));
            return;
        }
        File f = new File(p);
        if (!f.exists()) { Toast.makeText(this, "This file or folder is no longer there", Toast.LENGTH_LONG).show(); return; }
        if (f.isDirectory()) {
            startActivity(new Intent(this, BrowserActivity.class)
                    .putExtra(BrowserActivity.X_MODE, "path").putExtra(BrowserActivity.X_PATH, f.getPath())
                    .putExtra(BrowserActivity.X_TITLE, f.getName()));
        } else if (FileViewerActivity.isZip(f) && !ArchiveKit.zipLooksEncrypted(f)) {
            FileViewerActivity.open(this, f);   // the zip's own viewer (the Open / Extract sheet needs a screen that stays)
        } else if (ArchiveKit.canExtract(f)) {
            Utils.openExternal(this, f);   // 7z / rar / tar.gz / tar.zst / a protected zip: the Open / Extract sheet needs a screen that stays, so the phone's own app opens it
        } else {
            Utils.open(this, f);
        }
    }
}
