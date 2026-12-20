package com.fm.files;

import android.app.Activity;
import android.media.MediaScannerConnection;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.Toast;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The 3-dots menu of a file / folder selection, the same everywhere (folders, categories, Search, Recent):
 * QuickChat, Copy to, Rename, Compress / Extract, Details, Move to Safe folder (+ Show in folder where it makes sense).
 * Not used inside a zip (the archive viewer has its own, smaller actions).
 */
final class SelMore {
    private SelMore() { }

    interface Host {
        void copyTo(List<File> fs);          // opens the destination picker (the host ends the selection itself)
        void showInFolder(File f);           // null-safe no-op for screens that already are the folder
        boolean canShowInFolder();           // Search / Recent: yes, a folder screen: no
        void endSel();                       // leave selection mode
        void refresh();                      // list again after a change
    }

    private static final int QC = 1, COPY = 2, RENAME = 3, ZIP = 4, UNZIP = 5, INFO = 6, SAFE = 7, SHOW = 8, OPEN = 9, SHORTCUT = 10, BUBBLE = 11;

    static void show(final Activity a, View anchor, final List<File> fs, final Host host) {
        if (fs == null || fs.isEmpty()) return;
        List<String> n = new ArrayList<>(); List<Integer> ic = new ArrayList<>(), id = new ArrayList<>();
        boolean one = fs.size() == 1;
        if (one && fs.get(0).isFile()) { n.add("Open with\u2026"); ic.add(R.drawable.ic_open); id.add(OPEN); }
        if (Utils.qcInstalled(a)) { n.add("QuickChat"); ic.add(R.drawable.ic_quickchat); id.add(QC); }
        n.add("Copy to\u2026"); ic.add(R.drawable.ic_copy); id.add(COPY);
        if (one) { n.add("Rename"); ic.add(R.drawable.ic_edit); id.add(RENAME); }
        boolean allZip = true;   // "zip" here = any archive we can extract (zip, 7z, rar, tar.gz, tar.zst)
        for (File f : fs) if (!ArchiveKit.canExtract(f)) { allZip = false; break; }
        if (allZip) { if (one) { n.add("Extract"); ic.add(R.drawable.ic_extract); id.add(UNZIP); } }   // several archives: no Compress, no Extract
        else { n.add("Compress"); ic.add(R.drawable.ic_compress); id.add(ZIP); }
        n.add("Details"); ic.add(R.drawable.ic_info); id.add(INFO);
        if (one && fs.get(0).exists()) { n.add("Add shortcut"); ic.add(R.drawable.ic_shortcut); id.add(SHORTCUT); }   // only for exactly one file / folder
        n.add("Floating bubble"); ic.add(R.drawable.ic_bubble); id.add(BUBBLE);
        n.add("Move to Safe folder"); ic.add(R.drawable.ic_lock); id.add(SAFE);
        if (one && host.canShowInFolder()) { n.add("Show in folder"); ic.add(R.drawable.ic_folder_open); id.add(SHOW); }
        int[] icons = new int[n.size()], ids = new int[n.size()];
        for (int k = 0; k < n.size(); k++) { icons[k] = ic.get(k); ids[k] = id.get(k); }
        Sheets.popup(a, anchor, n.toArray(new String[0]), icons, ids, which -> run(a, which, fs, host));
    }

    private static void run(final Activity a, int which, final List<File> fs, final Host host) {
        if (which == OPEN) { Utils.openWith(a, fs.get(0)); host.endSel(); }
        else if (which == QC) { Utils.sendFiles(a, fs, Utils.QC_PKG); host.endSel(); }
        else if (which == COPY) host.copyTo(fs);
        else if (which == RENAME) rename(a, fs.get(0), host);
        else if (which == ZIP) zip(a, fs, host);
        else if (which == UNZIP) unzip(a, fs.get(0), host);
        else if (which == INFO) { if (fs.size() == 1) InfoPanel.show(a, fs.get(0)); else InfoPanel.show(a, fs); }
        else if (which == SAFE) moveToSafe(a, fs, host);
        else if (which == BUBBLE) { BubbleService.add(a, fs); host.endSel(); }
        else if (which == SHORTCUT) { ShortcutEditActivity.start(a, fs.get(0)); host.endSel(); }
        else if (which == SHOW) { host.showInFolder(fs.get(0)); host.endSel(); }
    }

    // ---------------- operations ----------------
    private interface Job { void run() throws Exception; }

    private static void bg(final Activity a, final Host host, final Job job) {
        Utils.IO.execute(() -> {
            try { job.run(); } catch (Exception e) { Utils.log(e); a.runOnUiThread(() -> Toast.makeText(a, "Operation failed", Toast.LENGTH_SHORT).show()); }
            Utils.touch(); FileIndex.ensure(a, true);
            a.runOnUiThread(() -> { if (a.isFinishing() || a.isDestroyed()) return; host.endSel(); host.refresh(); });
        });
    }

    private static void toast(Activity a, String s) { a.runOnUiThread(() -> Toast.makeText(a, s, Toast.LENGTH_SHORT).show()); }

    private static void scan(Activity a, List<String> paths) {
        if (!paths.isEmpty()) MediaScannerConnection.scanFile(a, paths.toArray(new String[0]), null, null);
    }

    private static void moveToSafe(final Activity a, final List<File> fs, final Host host) {
        final File target = Utils.safeDir(a);
        toast(a, "Moving to Safe folder");
        bg(a, host, () -> {
            List<String> paths = new ArrayList<>();
            Map<String, Integer> st = Utils.tags(a);
            for (File f : fs) {
                if (target.equals(f.getParentFile())) continue;
                try {
                    Utils.collect(f, paths);
                    File n = SafeCrypt.transfer(a, f, target, true);   // moved in, then encrypted
                    if (n == null) continue;
                    Utils.retag(st, f.getAbsolutePath(), n.getAbsolutePath());
                } catch (Exception e) { Utils.log(e); }
            }
            Utils.setTags(a, st); scan(a, paths);
        });
    }

    /** Compress: asks which type to make (zip, 7z, tar.gz, tar.zst) and, for zip / 7z, an optional password */
    private static void zip(final Activity a, final List<File> fs, final Host host) {
        if (SafeCrypt.anySafe(fs)) { Toast.makeText(a, "Restore the files from the Safe folder first", Toast.LENGTH_SHORT).show(); return; }
        ArchiveKit.chooseFormat(a, (fmt, opts) -> {
            final File dir = fs.get(0).getParentFile();
            String base = fs.size() == 1 ? fs.get(0).getName() : "Archive";
            if (fs.size() == 1 && fs.get(0).isFile()) { int dot = base.lastIndexOf('.'); if (dot > 0) base = base.substring(0, dot); }
            final File out = ArchiveKit.outFile(dir, base, fmt);
            toast(a, "Compressing\u2026");
            bg(a, host, () -> {
                ArchiveKit.compress(fs, out, fmt, opts);
                List<String> p = new ArrayList<>(); p.add(out.getAbsolutePath()); scan(a, p);
                toast(a, opts != null ? "Created " + out.getName() + " (protected)" : "Created " + out.getName());
            });
        });
    }

    private static void unzip(final Activity a, final File zf, final Host host) {
        ZipPrompt.chooseDest(a, zf, dest -> {
            toast(a, "Extracting\u2026");
            bg(a, host, () -> {
                File d = null;
                try { d = ArchiveKit.extract(zf, dest, ArchiveKit.asker(a)); } catch (Exception ex) { Utils.log(ex); }
                if (d != null && SafeCrypt.isSafe(d)) SafeCrypt.encryptTree(a, d);
                if (d != null) { List<String> p = new ArrayList<>(); Utils.collect(d, p); scan(a, p); }
                final File fl = d;
                a.runOnUiThread(() -> { if (fl == null) Toast.makeText(a, ArchiveKit.failText(), Toast.LENGTH_SHORT).show(); else ZipPrompt.extracted(a, fl); });
            });
        });
    }

    private static String nameError(File dir, String n, File self) {
        if (n.contains("/") || n.contains("\u0000")) return "Name can't contain /";
        if (n.equals(".") || n.equals("..")) return "Invalid name";
        if (n.length() > 255) return "Name is too long";
        File t = new File(dir, n);
        if (t.exists() && !t.equals(self) && !(self != null && n.equalsIgnoreCase(self.getName()))) return "\"" + n + "\" already exists here";
        return null;
    }

    private static void rename(final Activity a, final File f, final Host host) {
        View v = a.getLayoutInflater().inflate(R.layout.dialog_input, null);
        final TextInputLayout til = v.findViewById(R.id.til);
        final TextInputEditText et = v.findViewById(R.id.et);
        final String init = f.getName();
        til.setHint("Name");
        et.setText(init);
        int dot = init.lastIndexOf('.');
        et.setSelection(0, f.isFile() && dot > 0 ? dot : init.length());
        final androidx.appcompat.app.AlertDialog d = new MaterialAlertDialogBuilder(a)
                .setTitle(f.isDirectory() ? "Rename folder" : "Rename file").setView(v)
                .setPositiveButton("Rename", null).setNegativeButton("Cancel", null).create();
        d.setOnShowListener(x -> {
            final Button ok = d.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE);
            final Runnable validate = () -> {
                String s = et.getText() == null ? "" : et.getText().toString().trim();
                String err = s.isEmpty() ? null : nameError(f.getParentFile(), s, f);
                til.setError(err);
                ok.setEnabled(!s.isEmpty() && err == null && !s.equals(init));
            };
            et.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int b, int c, int e) { }
                @Override public void onTextChanged(CharSequence s, int b, int c, int e) { }
                @Override public void afterTextChanged(Editable e) { validate.run(); }
            });
            ok.setOnClickListener(y -> {
                if (!ok.isEnabled()) return;
                final String n = et.getText().toString().trim();
                d.dismiss();
                bg(a, host, () -> {
                    File t = new File(f.getParentFile(), n);
                    if ((t.exists() && !n.equalsIgnoreCase(f.getName())) || !f.renameTo(t)) { toast(a, "Rename failed"); return; }
                    Map<String, Integer> st = Utils.tags(a);
                    Utils.retag(st, f.getAbsolutePath(), t.getAbsolutePath()); Utils.setTags(a, st);
                    List<String> p = new ArrayList<>(); Utils.collect(f, p); Utils.collect(t, p); scan(a, p);
                    toast(a, "Renamed");
                });
            });
            validate.run();
            Utils.showKeyboard(d, et);
        });
        d.show();
    }
}
