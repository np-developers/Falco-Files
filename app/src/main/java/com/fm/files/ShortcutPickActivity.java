package com.fm.files;

import android.content.Intent;
import android.os.Bundle;
import android.os.Environment;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.io.File;
import java.util.ArrayList;

/**
 * Long press on the app icon > "Add shortcut": asks "Select file / Select folder", opens the app's own picker
 * (exactly one file or one folder) and then the shortcut editor.
 */
public class ShortcutPickActivity extends AppCompatActivity {
    @Override protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Utils.noSplitLand(base)); }   // split screen: never the horizontal layout
    private ActivityResultLauncher<Intent> picker;
    private boolean folder;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Utils.hasAccess(this)) {
            Toast.makeText(this, "Allow file access first", Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }
        picker = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), r -> {
            String path = null;
            if (r.getResultCode() == RESULT_OK && r.getData() != null) {
                if (folder) path = r.getData().getStringExtra(BrowserActivity.X_PATH);
                else {
                    ArrayList<String> ps = r.getData().getStringArrayListExtra("tagpick_paths");
                    if (ps != null && !ps.isEmpty()) path = ps.get(0);
                }
            }
            if (path != null && new File(path).exists()) ShortcutEditActivity.start(this, new File(path));
            finish();
        });
        if (b == null) choose();
    }

    private void choose() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Add shortcut")
                .setItems(new String[]{"Select file", "Select folder"}, (d, which) -> pick(which == 1))
                .setOnCancelListener(d -> finish())
                .show();
    }

    private void pick(boolean dir) {
        folder = dir;
        Intent i = new Intent(this, BrowserActivity.class)
                .putExtra(BrowserActivity.X_MODE, "path")
                .putExtra(BrowserActivity.X_PATH, Environment.getExternalStorageDirectory().getPath());
        if (dir) i.putExtra(BrowserActivity.X_TITLE, "Select folder").putExtra("pick", true).putExtra("pick_cut", false).putExtra("pick_ok", "Select this folder");
        else i.putExtra(BrowserActivity.X_TITLE, "Select file").putExtra("onepick", "file");
        picker.launch(i);
    }
}
