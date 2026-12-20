package com.fm.files;

import android.content.Context;
import android.content.Intent;
import android.media.MediaScannerConnection;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AnimationUtils;
import android.widget.FrameLayout;
import android.widget.Toast;
import android.graphics.Color;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import com.google.android.material.color.MaterialColors;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Built-in viewer for plain text (.txt) files only. Images / videos use MediaViewerActivity, HTML opens in Chrome
 * (LocalWeb), everything else (PDF, Office, audio, zip, fonts, code ...) opens with the phone's own apps.
 */
public class FileViewerActivity extends FmActivity {
    @Override protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Utils.noSplitLand(base)); }   // split screen: never the horizontal layout
    static final String X_PATH = "fpath";
    @Override public void onConfigurationChanged(android.content.res.Configuration c) { super.onConfigurationChanged(c); Immersive.apply(this); }

    /** the only file type with a built-in page */
    static boolean canView(File f) { return "txt".equals(Utils.ext(f.getName())) || isZip(f); }
    /** zip files get the in-app archive viewer (browse folders, tap a file to open it, Extract) */
    static boolean isZip(File f) { return f != null && "zip".equals(Utils.ext(f.getName())); }

    static void open(Context c, File f) {
        c.startActivity(new Intent(c, FileViewerActivity.class).putExtra(X_PATH, f.getPath()));
    }

    /** one screen of content inside the shared toolbar */
    abstract static class Page {
        abstract View create(LayoutInflater li, ViewGroup parent);
        void pause() { }
        void destroy() { }
        boolean onBack() { return false; }
        /** true while onBack() would really do something (edit mode / inside a zip folder) */
        boolean wantsBack() { return false; }
        String extra() { return null; }
        /** every touch of the screen, before it is delivered (pinch to zoom) */
        void touch(MotionEvent e) { }
        void copyAll() { }
        void startEdit() { }
        void applyEdit() { }
        void cancelEdit() { }
        boolean isEditing() { return false; }
        boolean isDirty() { return false; }
        void undo() { }
        void redo() { }
        boolean canUndo() { return false; }
        boolean canRedo() { return false; }
    }

    final Handler h = new Handler(Looper.getMainLooper());
    final ExecutorService ex = Executors.newSingleThreadExecutor();
    private File cur;
    private Page page;
    private FrameLayout content;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        String p = getIntent().getStringExtra(X_PATH);
        if (p == null) { finish(); return; }
        cur = new File(p);
        // v328: the .txt viewer has a Material grey heading (Grey 200 in light, Grey 900 in dark) - status bar and toolbar the same grey; zip view keeps the flat page colour
        final int headColor = isZip(cur) ? Utils.barColor(this) : (Utils.isNight(this) ? 0xFF212121 : 0xFFEEEEEE);
        Utils.bars(this, headColor, Utils.bodyColor(this));
        if (!isZip(cur)) greyBehindStatusBar(headColor, Utils.bodyColor(this));
        setContentView(R.layout.activity_fileviewer);

        MaterialToolbar tb = findViewById(R.id.toolbar);
        tb.setBackgroundColor(headColor);   // same colour as the status bar
        setSupportActionBar(tb);
        tb.setNavigationIcon(R.drawable.ic_back);
        tb.setNavigationOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());
        content = findViewById(R.id.content);

        final OnBackPressedCallback pageBack = new OnBackPressedCallback(false) {   // predictive back: ON only while the page has something to close
            @Override public void handleOnBackPressed() {
                if (page != null && page.onBack()) return;
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
            }
        };
        getOnBackPressedDispatcher().addCallback(this, pageBack);
        getWindow().getDecorView().getViewTreeObserver().addOnPreDrawListener(() -> {
            boolean w = page != null && page.wantsBack();
            if (pageBack.isEnabled() != w) pageBack.setEnabled(w);
            return true;
        });

        page = isZip(cur) ? new ArchivePage(this, cur) : new TextPage(this, cur);
        if (page instanceof ArchivePage) tb.setTitleTextAppearance(this, R.style.ToolbarTitleSmall);   // zip view: smaller heading
        setCurrent(cur);
        View v = page.create(getLayoutInflater(), content);
        content.addView(v);
        v.setAlpha(0f);
        v.animate().alpha(1f).setDuration(260)
                .setInterpolator(AnimationUtils.loadInterpolator(this, R.interpolator.m3_emphasized_decelerate)).start();
    }

    /**
     * v328: Android 15+ ignores setStatusBarColor, so the grey behind the status bar must not depend on it: the window background itself is the page colour
     * with a grey strip (as tall as the status bar / cut-out) at the top. The insets are only read here, the normal handling goes on unchanged.
     */
    private void greyBehindStatusBar(final int head, final int body) {
        final View decor = getWindow().getDecorView();
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(decor, (v, wi) -> {
            try {
                androidx.core.graphics.Insets bi = wi.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars() | androidx.core.view.WindowInsetsCompat.Type.displayCutout());
                int top = Math.max(bi.top, Utils.topGap(this));   // status bar hidden in horizontal: the small gap above the heading is grey too
                int left = bi.left;                                // horizontal: cut-out / bar side on the left is grey too
                int headH = Math.round(56 * getResources().getDisplayMetrics().density);
                android.graphics.drawable.LayerDrawable ld = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                        new android.graphics.drawable.ColorDrawable(body), new android.graphics.drawable.ColorDrawable(head), new android.graphics.drawable.ColorDrawable(head)});
                ld.setLayerGravity(1, android.view.Gravity.TOP);
                ld.setLayerHeight(1, Math.max(top, 1));
                ld.setLayerGravity(2, android.view.Gravity.TOP | android.view.Gravity.START);
                ld.setLayerWidth(2, Math.max(left, 1));
                ld.setLayerHeight(2, top + headH);
                getWindow().setBackgroundDrawable(ld);
            } catch (Throwable t) { Utils.log(t); }
            return androidx.core.view.ViewCompat.onApplyWindowInsets(v, wi);
        });
    }

    /** pages (audio: next track) tell the toolbar which file is current - share / QuickChat / delete use it */
    void setCurrent(File f) {
        cur = f;
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(f.getName());
            if (page instanceof ArchivePage) getSupportActionBar().setSubtitle(null);   // zip view: files / folders count, set once it is read
            else getSupportActionBar().setSubtitle(Utils.fmt(f.length()) + " • " + Utils.date(f.lastModified()));
        }
    }

    void setSubtitleText(String s) { if (getSupportActionBar() != null) getSupportActionBar().setSubtitle(s); }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    // ---------------- menu ----------------
    @Override public boolean onCreateOptionsMenu(Menu m) {
        getMenuInflater().inflate(R.menu.menu_viewer, m);
        return true;
    }

    /** edit mode: the heading shows only the back arrow, Cancel and Apply edit (Apply is greyed until something changed) */
    @Override public boolean onPrepareOptionsMenu(Menu m) {
        boolean e = page != null && page.isEditing();
        m.setGroupVisible(R.id.grp_view, !e);
        boolean zip = page instanceof ArchivePage;
        MenuItem cp = m.findItem(R.id.vm_copy);
        if (cp != null) cp.setVisible(!e && !zip);   // zip view: no "Copy all"
        MenuItem exm = m.findItem(R.id.vm_extract);
        if (exm != null) {
            exm.setVisible(!e && zip);
            View av = exm.getActionView();
            if (av != null) av.setOnClickListener(v -> { if (page instanceof ArchivePage) ((ArchivePage) page).extractAll(); });
        }
        m.setGroupVisible(R.id.grp_edit, e);
        tintStep(m.findItem(R.id.vm_undo), page != null && page.canUndo());
        tintStep(m.findItem(R.id.vm_redo), page != null && page.canRedo());
        MenuItem ap = m.findItem(R.id.vm_apply);
        if (ap != null) {
            boolean on = page != null && page.isDirty();
            ap.setEnabled(on);
            int c = on ? MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, Color.BLACK)
                    : (MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, Color.BLACK) & 0x00FFFFFF) | 0x61000000;
            SpannableString ss = new SpannableString("Apply edit");
            ss.setSpan(new ForegroundColorSpan(c), 0, ss.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            ap.setTitle(ss);
        }
        return super.onPrepareOptionsMenu(m);
    }

    /** undo / redo icon: full colour when there is a step to go to, faded and not tappable otherwise */
    private void tintStep(MenuItem mi, boolean on) {
        if (mi == null) return;
        mi.setEnabled(on);
        if (mi.getIcon() != null) { mi.getIcon().mutate(); mi.getIcon().setAlpha(on ? 255 : 90); }
    }

    /** called by the page when edit mode starts / ends or the text changes */
    void editStateChanged() {
        boolean e = page != null && page.isEditing();
        if (getSupportActionBar() != null && cur != null) {
            if (e) { getSupportActionBar().setTitle(""); getSupportActionBar().setSubtitle(null); }
            else setCurrent(cur);
        }
        invalidateOptionsMenu();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent ev) {
        if (page != null) page.touch(ev);
        return super.dispatchTouchEvent(ev);
    }

    @Override public boolean onOptionsItemSelected(MenuItem it) {
        int id = it.getItemId();
        if (cur == null) return super.onOptionsItemSelected(it);
        if (id == R.id.vm_copy) { if (page != null) page.copyAll(); return true; }
        if (id == R.id.vm_more) { showMore(); return true; }
        if (id == R.id.vm_undo) { if (page != null) page.undo(); return true; }
        if (id == R.id.vm_redo) { if (page != null) page.redo(); return true; }
        if (id == R.id.vm_apply) { if (page != null) page.applyEdit(); return true; }
        if (id == R.id.vm_cancel) { if (page != null) page.cancelEdit(); return true; }
        return super.onOptionsItemSelected(it);
    }

    /** the 3 dots: Edit, Share, QuickChat, Open with, Details, Move to Bin */
    private void showMore() {
        View anchor = findViewById(R.id.vm_more);
        if (anchor == null) anchor = findViewById(R.id.toolbar);
        List<String> n = new ArrayList<>(); List<Integer> ic = new ArrayList<>(), id = new ArrayList<>();
        if (!(page instanceof ArchivePage)) { n.add("Edit"); ic.add(R.drawable.ic_edit); id.add(1); }
        n.add("Share"); ic.add(R.drawable.ic_share); id.add(2);
        if (Utils.qcInstalled(this)) { n.add("Send via QuickChat"); ic.add(R.drawable.ic_quickchat); id.add(3); }
        n.add("Open with\u2026"); ic.add(R.drawable.ic_open); id.add(4);
        n.add("Details"); ic.add(R.drawable.ic_info); id.add(5);
        n.add(inBin(cur) ? "Delete permanently" : "Move to Bin"); ic.add(R.drawable.ic_delete); id.add(6);
        int[] icons = new int[n.size()], ids = new int[n.size()];
        for (int k = 0; k < icons.length; k++) { icons[k] = ic.get(k); ids[k] = id.get(k); }
        Sheets.dropdown(this, anchor, n.toArray(new String[0]), icons, ids, which -> {
            if (cur == null) return;
            if (which == 1) { if (page != null) page.startEdit(); }
            else if (which == 2) Utils.sendFiles(this, Collections.singletonList(cur), null);
            else if (which == 3) Utils.sendFiles(this, Collections.singletonList(cur), Utils.QC_PKG);
            else if (which == 4) Utils.openWith(this, cur);
            else if (which == 5) details();
            else if (which == 6) confirmDelete();
        });
    }

    private void details() {
        final File f = cur;
        String ext = page == null ? null : page.extra();
        InfoPanel.show(this, f, ext == null || ext.isEmpty() ? null : Arrays.asList(ext.split("\n")));   // same bottom card as everywhere
    }

    private boolean inBin(File f) { return f != null && (Utils.inBinFolder(f.getPath()) || Utils.isSysTrashed(this, f)); }

    private void confirmDelete() {
        final File f = cur;
        if (f == null) return;
        if (inBin(f)) {
            Sheets.confirm(this, "Delete permanently?", "This item will be deleted permanently. This can't be undone.", "Delete", true, () -> deleteForever(f));
            return;
        }
        Sheets.confirm(this, "Move to Bin?", "You can restore it from the Bin within " + Utils.BIN_DAYS + " days.", "Move to Bin", true, () -> deleteFile(f));
    }

    private void deleteForever(final File f) {
        if (page != null) page.pause();
        final java.util.List<File> one = java.util.Collections.singletonList(f);
        FileAdapter.hideNow(one);
        final android.content.Context app = getApplicationContext();
        Utils.IO.execute(() -> {
            try { Utils.deleteFromBin(app, f); Utils.touch(); FileIndex.ensure(app, true); }
            catch (Exception e) {
                Utils.goneRemove(one);
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> Toast.makeText(app, "Couldn't delete", Toast.LENGTH_SHORT).show());
            }
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> Utils.goneRemove(one), 1500);
        });
        toast("Deleted permanently");
        finish();
    }

    private void deleteFile(final File f) {
        if (page != null) page.pause();
        final java.util.List<File> one = java.util.Collections.singletonList(f);
        FileAdapter.hideNow(one);   // the file is gone from every list behind this screen at once
        final android.content.Context app = getApplicationContext();
        Utils.IO.execute(() -> {
            try {
                List<String> paths = new ArrayList<>();
                Utils.collect(f, paths);
                Utils.moveToBin(app, f);
                Map<String, Integer> st = Utils.tags(app);
                Utils.untag(st, f.getAbsolutePath()); Utils.setTags(app, st);
                MediaScannerConnection.scanFile(app, paths.toArray(new String[0]), null, null);
                Utils.touch();
                FileIndex.ensure(app, true);
            } catch (Exception e) {
                Utils.goneRemove(one);
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> Toast.makeText(app, "Couldn't move to Bin", Toast.LENGTH_SHORT).show());
            }
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> Utils.goneRemove(one), 1500);
        });
        toast("Moved to Bin");
        finish();   // closes straight away, no waiting for the move
    }

    // ---------------- lifecycle ----------------
    @Override protected void onPause() {
        super.onPause();
        if (page != null) page.pause();
    }
    @Override protected void onDestroy() {
        if (page != null) page.destroy();
        h.removeCallbacksAndMessages(null);
        ex.shutdownNow();
        super.onDestroy();
    }
}
