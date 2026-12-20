package com.fm.files;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import java.io.File;
import java.util.ArrayList;

/**
 * v358: "Falco Files" in the system file picker's "Open from" list (the one every upload / attach button opens), with the arrow on the
 * right - exactly like the phone's own Files app. A tap opens Falco Files' own picker; the chosen file(s) go back to the app that asked.
 *
 * Answers android.intent.action.GET_CONTENT:
 *  - one file (default): a tap on a file returns it at once (folders open as usual)
 *  - EXTRA_ALLOW_MULTIPLE: tap files, "Add", then "Done"
 *  - EXTRA_MIME_TYPES / the intent type ("image/*", "application/pdf" ...): other files are faded and cannot be chosen
 * Files go back as content uris (FileProvider) with read permission for the caller.
 */
public class GetContentActivity extends Activity {

    private String[] mimes;
    private boolean multi;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Utils.hasAccess(this)) {   // the picker needs "All files access" like the rest of the app
            Toast.makeText(this, "Allow file access in Falco Files first", Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, MainActivity.class));
            setResult(RESULT_CANCELED);
            finish();
            return;
        }
        Intent in = getIntent();
        multi = in.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false);
        mimes = in.getStringArrayExtra(Intent.EXTRA_MIME_TYPES);
        if ((mimes == null || mimes.length == 0) && in.getType() != null) mimes = new String[]{in.getType()};
        if (b != null) return;   // turned / recreated: the picker screen is still open and will answer
        BrowserActivity.CHAT_BASKET.clear();   // a new picker session starts with an empty list
        Intent i = new Intent(this, BrowserActivity.class)
                .putExtra(BrowserActivity.X_MODE, "path")
                .putExtra(BrowserActivity.X_PATH, Environment.getExternalStorageDirectory().getPath())
                .putExtra(BrowserActivity.X_TITLE, multi ? "Select files" : "Select file")
                .putExtra("onepick_mimes", mimes)
                .putExtra("uploadpick", true);
        if (multi) i.putExtra("chatpick", true).putExtra("chatmode", "files").putExtra("tagpick", 0);
        else i.putExtra("onepick", "file");
        startActivityForResult(i, 1);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        BrowserActivity.CHAT_BASKET.clear();
        ArrayList<String> ps = data == null ? null : data.getStringArrayListExtra("tagpick_paths");
        if (res != RESULT_OK || ps == null || ps.isEmpty()) { setResult(RESULT_CANCELED); finish(); return; }
        ClipData clip = null;
        Uri first = null;
        for (String p : ps) {
            File f = new File(p);
            if (!f.isFile() || !Utils.mimeMatches(f.getName(), mimes)) continue;
            Uri u;
            try { u = FileProvider.getUriForFile(this, getPackageName() + ".provider", f); }
            catch (Exception e) { Utils.log(e); continue; }
            if (first == null) first = u;
            if (!multi) break;
            if (clip == null) clip = new ClipData("files", new String[]{"*/*"}, new ClipData.Item(u));
            else clip.addItem(new ClipData.Item(u));
        }
        if (first == null) { setResult(RESULT_CANCELED); finish(); return; }
        Intent out = new Intent().setData(first).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (clip != null) out.setClipData(clip);
        else out.setClipData(ClipData.newRawUri("file", first));
        setResult(RESULT_OK, out);
        finish();
    }
}
