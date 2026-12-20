package com.fm.files;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.media.MediaScannerConnection;
import android.os.Environment;
import android.view.View;
import android.widget.Toast;
import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Tapping a zip / 7z / rar / tar.gz / tar.zst: bottom sheet (Open / Extract) -> where to extract (parent folder / choose folder) -> "Extracted" bar with View. */
final class ZipPrompt {
    private ZipPrompt() {}

    /** any archive the app can extract: zip, 7z, rar, tar.gz, tar.zst */
    static boolean is(File f) { return ArchiveKit.canExtract(f); }

    private static Activity activity(Context c) {
        while (c instanceof ContextWrapper) {
            if (c instanceof Activity) return (Activity) c;
            c = ((ContextWrapper) c).getBaseContext();
        }
        return null;
    }

    /** returns false when no screen is available (the caller then opens the zip as before) */
    static boolean show(Context c, File zip, List<File> list) {
        final Activity a = activity(c);
        if (a == null || a.isFinishing() || a.isDestroyed()) return false;
        // only a zip without a password has the in-app viewer; every other archive opens in another app
        final boolean viewer = FileViewerActivity.isZip(zip) && !ArchiveKit.zipLooksEncrypted(zip);
        Sheets.actions(a, zip.getName(), null, 0, new String[]{viewer ? "Open" : "Open with\u2026", "Extract"},
                new int[]{R.drawable.ic_open, R.drawable.ic_extract}, new int[]{0, 1}, true, id -> {
                    if (id == 0) { if (viewer) FileViewerActivity.open(a, zip); else Utils.openWith(a, zip); }
                    else extractFlow(a, zip);
                });
        return true;
    }

    /** every extract starts here: "Extract to" (parent folder / choose folder), then onDest gets the folder to unpack into */
    static void chooseDest(final Activity a, final File zip, final java.util.function.Consumer<File> onDest) {
        File p = zip.getParentFile();
        final File parent = p != null ? p : Utils.downloads();
        String sub = "Parent folder: " + parent.getName();
        Sheets.actions(a, "Extract to", sub, 0, new String[]{"Parent folder", "Choose folder"},
                new int[]{R.drawable.ic_folder, R.drawable.ic_folder_open}, new int[]{0, 1}, true, id -> {
                    if (id == 0) onDest.accept(parent);
                    else if (a instanceof ComponentActivity) pickFolder(a, onDest);
                    else onDest.accept(parent);
                });
    }

    /** the whole extract flow for one archive: ask where, unpack (asks for the password of a protected one), show the "Extracted" bar */
    static void extractFlow(final Activity a, final File zip) { chooseDest(a, zip, d -> extract(a, zip, d)); }

    /** opens the folder picker (confirm button says "Extract"); onPick gets the chosen folder */
    static void pickFolder(final Activity a, final java.util.function.Consumer<File> onPick) {
        final ActivityResultLauncher<Intent>[] launcher = new ActivityResultLauncher[1];
        launcher[0] = ((ComponentActivity) a).getActivityResultRegistry().register("zip_dest_" + System.nanoTime(),
                new ActivityResultContracts.StartActivityForResult(), r -> {
                    launcher[0].unregister();
                    if (r.getResultCode() == Activity.RESULT_OK && r.getData() != null) {
                        String d = r.getData().getStringExtra(BrowserActivity.X_PATH);
                        if (d != null) onPick.accept(new File(d));
                    }
                });
        launcher[0].launch(new Intent(a, BrowserActivity.class)
                .putExtra(BrowserActivity.X_MODE, "path")
                .putExtra(BrowserActivity.X_PATH, Environment.getExternalStorageDirectory().getPath())
                .putExtra(BrowserActivity.X_TITLE, "Extract to…")
                .putExtra("pick", true).putExtra("pick_cut", false).putExtra("pick_ok", "Extract"));
    }

    private static File pending;
    /** shows the "Extracted" bar on the next visible screen (used when the zip viewer closes itself) */
    static void extractedLater(File dest) { pending = dest; }
    static void showPending(final Activity a) {
        final File d = pending;
        if (d == null) return;
        pending = null;
        a.getWindow().getDecorView().post(() -> extracted(a, d));
    }

    private static void extract(final Activity a, final File zip, final File parent) {
        if (parent == null) { Toast.makeText(a, "Choose a folder to extract into", Toast.LENGTH_SHORT).show(); return; }
        Toast.makeText(a, "Extracting…", Toast.LENGTH_SHORT).show();
        Utils.IO.execute(() -> {
            File d = null;
            try { d = ArchiveKit.extract(zip, parent, ArchiveKit.asker(a)); } catch (Exception ignored) { Utils.log(ignored); }
            final File dest = d;
            if (dest != null) {
                List<String> p = new ArrayList<>(); Utils.collect(dest, p);
                try { MediaScannerConnection.scanFile(a.getApplicationContext(), p.toArray(new String[0]), null, null); } catch (Exception ignored) { Utils.log(ignored); }
                Utils.touch();
                try { FileIndex.ensure(a.getApplicationContext(), true); } catch (Exception ignored) { Utils.log(ignored); }
            }
            a.runOnUiThread(() -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                if (dest == null) { Toast.makeText(a, ArchiveKit.failText(), Toast.LENGTH_SHORT).show(); return; }
                extracted(a, dest);
            });
        });
    }

    private static java.lang.ref.WeakReference<View> shownCard;

    /**
     * "Extracted" + View (opens the new folder): a rounded card that glides up from the bottom edge (same motion as the zip
     * sheets), stays a few seconds, then glides back down. A new one replaces the old one.
     */
    static void extracted(final Activity a, final File dest) {
        if (a.isFinishing() || a.isDestroyed()) return;
        final ViewGroup root = a.findViewById(android.R.id.content);
        if (root == null) return;
        final float dp = a.getResources().getDisplayMetrics().density;
        View old = shownCard != null ? shownCard.get() : null;
        if (old != null && old.getParent() instanceof ViewGroup) ((ViewGroup) old.getParent()).removeView(old);

        final MaterialCardView card = new MaterialCardView(a);
        card.setRadius(18 * dp); card.setCardElevation(6 * dp); card.setStrokeWidth(0);
        card.setCardBackgroundColor(MaterialColors.getColor(a, com.google.android.material.R.attr.colorSurfaceInverse, 0xFF2E3130));
        int onInv = MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnSurfaceInverse, 0xFFEFF1EF);
        int priInv = MaterialColors.getColor(a, com.google.android.material.R.attr.colorPrimaryInverse, 0xFF7ADCA0);
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding((int) (20 * dp), (int) (4 * dp), (int) (8 * dp), (int) (4 * dp));
        TextView msg = new TextView(a);
        msg.setText("Extracted"); msg.setTextSize(15); msg.setTextColor(onInv); msg.setMaxLines(1);
        row.addView(msg, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView view = new TextView(a);
        view.setText("View"); view.setTextSize(15); view.setTextColor(priInv); view.setAllCaps(false);
        view.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(a, R.font.rubik_bold));
        view.setGravity(Gravity.CENTER);
        view.setPadding((int) (16 * dp), 0, (int) (16 * dp), 0);
        android.util.TypedValue tv = new android.util.TypedValue();
        if (a.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)) view.setBackgroundResource(tv.resourceId);
        row.addView(view, new LinearLayout.LayoutParams(-2, (int) (48 * dp)));
        card.addView(row, new FrameLayout.LayoutParams(-1, (int) (56 * dp)));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        lp.setMargins((int) (12 * dp), 0, (int) (12 * dp), (int) (16 * dp));
        card.setVisibility(View.INVISIBLE);
        root.addView(card, lp);
        shownCard = new java.lang.ref.WeakReference<>(card);

        final Handler h = new Handler(Looper.getMainLooper());
        final boolean[] gone = {false};
        final Runnable leave = () -> {
            if (gone[0]) return;
            gone[0] = true;
            card.animate().cancel();
            card.animate().translationY(card.getHeight() + 40 * dp).alpha(0f).setDuration(280).setInterpolator(Motion.EMPH_ACC)
                    .withEndAction(() -> { if (card.getParent() instanceof ViewGroup) ((ViewGroup) card.getParent()).removeView(card); }).start();
        };
        view.setOnClickListener(v -> {
            h.removeCallbacksAndMessages(null);
            leave.run();
            a.startActivity(new Intent(a, BrowserActivity.class)
                    .putExtra(BrowserActivity.X_MODE, "path")
                    .putExtra(BrowserActivity.X_PATH, dest.getPath())
                    .putExtra(BrowserActivity.X_TITLE, dest.getName()));
        });
        // first frame: the card is put below the edge, then it glides up
        card.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                card.getViewTreeObserver().removeOnPreDrawListener(this);
                card.setTranslationY(card.getHeight() + 40 * dp);
                card.setAlpha(0f);
                card.setVisibility(View.VISIBLE);
                card.animate().translationY(0f).alpha(1f).setDuration(460).setInterpolator(Motion.EMPH_DEC).start();
                h.postDelayed(leave, 460 + 3600);
                return true;
            }
        });
    }
}
