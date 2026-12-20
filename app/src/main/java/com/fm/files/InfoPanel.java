package com.fm.files;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.bumptech.glide.Glide;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.imageview.ShapeableImageView;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** File / folder info as a rounded bottom card: hero preview, name + size, then a rounded list of details. Works for one or many items. */
final class InfoPanel {
    private static final ExecutorService EX = Executors.newSingleThreadExecutor();
    private static final Handler H = new Handler(Looper.getMainLooper());

    private InfoPanel() { }

    static void show(Activity act, File f) { show(act, Collections.singletonList(f), null); }
    static void show(final Activity act, final List<File> files) { show(act, files, null); }
    /** one item with extra detail lines from the screen that opened it ("Label: value", e.g. Duration, Artist, Lines) */
    static BottomSheetDialog show(Activity act, File f, List<String> extra) { return show(act, Collections.singletonList(f), extra); }

    static BottomSheetDialog show(final Activity act, final List<File> files, final List<String> extra) {
        Utils.hideKeyboard(act);
        final BottomSheetDialog d = new Sheets.SmoothSheet(act);   // the card glides up from the bottom at normal speed
        View v = LayoutInflater.from(act).inflate(R.layout.info_sheet, null);
        d.setContentView(v);
        View sheet = d.findViewById(com.google.android.material.R.id.design_bottom_sheet);
        if (sheet != null) sheet.setBackgroundTintList(ColorStateList.valueOf(
                MaterialColors.getColor(act, com.google.android.material.R.attr.colorSurfaceContainerLow, 0xFFEEF5F3)));
        Sheets.expand(d);
        v.findViewById(R.id.info_close).setOnClickListener(x -> d.dismiss());

        final TextView name = v.findViewById(R.id.info_name), sub = v.findViewById(R.id.info_sub), badge = v.findViewById(R.id.info_badge);
        final LinearLayout rows = v.findViewById(R.id.info_rows);
        final ShapeableImageView pv = v.findViewById(R.id.info_preview);
        float dp = act.getResources().getDisplayMetrics().density;

        if (files.size() == 1) single(act, d, files.get(0), name, sub, badge, rows, pv, dp, extra);
        else multi(act, d, files, name, sub, badge, rows, pv, dp);
        Sheets.present(act, d);
        return d;
    }

    /** detail lines that were read after the card opened ("Label: value"): added above the Location row */
    static void addExtra(Activity act, BottomSheetDialog d, List<String> extra) {
        LinearLayout rows = d.findViewById(R.id.info_rows);
        if (rows == null || extra == null || extra.isEmpty()) return;
        int before = rows.getChildCount();
        for (String line : extra) {
            int k = line.indexOf(": ");
            if (k > 0) addRow(act, rows, R.drawable.ic_info, line.substring(0, k), line.substring(k + 2), false);
        }
        int after = rows.getChildCount();
        if (before < 2 || after == before) return;
        View[] added = new View[after - before];
        for (int i = 0; i < added.length; i++) added[i] = rows.getChildAt(before + i);
        for (View v : added) rows.removeView(v);
        int at = before - 2;   // in front of the divider + Location row
        for (View v : added) rows.addView(v, at++);
    }

    // ---------------- one item ----------------
    private static void single(final Activity act, final BottomSheetDialog d, final File f, final TextView name, final TextView sub,
                               TextView badge, LinearLayout rows, ShapeableImageView pv, float dp, List<String> extra) {
        name.setText(f.getName());
        final SimpleDateFormat day = new SimpleDateFormat("d MMM yyyy", Locale.getDefault());
        final String dayStr = day.format(new Date(f.lastModified()));
        sub.setText(f.isDirectory() ? "Calculating…" : Utils.size(act, f.length()) + "  •  " + dayStr);
        badge.setVisibility(View.GONE);   // no "Image (JPG)" label on the preview

        boolean thumb = f.isFile() && (Utils.isImage(f.getName()) || Utils.isVideo(f.getName()));
        if (thumb) {
            pv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            if (SvgLoader.is(f.getName())) { pv.setScaleType(ImageView.ScaleType.FIT_CENTER); SvgLoader.into(pv, f, 900, null); }
            else Glide.with(pv).load(f).override(900, 600).centerCrop().transition(com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions.withCrossFade(180)).listener(new com.bumptech.glide.request.RequestListener<android.graphics.drawable.Drawable>() {
                @Override public boolean onLoadFailed(com.bumptech.glide.load.engine.GlideException e, Object m, com.bumptech.glide.request.target.Target<android.graphics.drawable.Drawable> tg, boolean first) {
                    pv.setScaleType(ImageView.ScaleType.FIT_CENTER); int p = (int) (24 * dp); pv.setPadding(p, p, p, p);
                    pv.setImageResource(FileAdapter.typeStyle(FileItem.of(f))[0]);
                    return true;
                }
                @Override public boolean onResourceReady(android.graphics.drawable.Drawable r, Object m, com.bumptech.glide.request.target.Target<android.graphics.drawable.Drawable> tg, com.bumptech.glide.load.DataSource s, boolean first) { return false; }
            }).into(pv);
        } else {
            ((View) pv.getParent()).setVisibility(View.GONE);   // no file / folder icon in the dialog: only a real image / video preview
        }

        final TextView[] size = new TextView[1], contents = new TextView[1];
        size[0] = addRow(act, rows, R.drawable.ic_sd_card, "Size", f.isDirectory() ? "Calculating…" : Utils.size(act, f.length()) + " (" + String.format(Locale.US, "%,d", f.length()) + " bytes)", true);
        addRow(act, rows, R.drawable.ic_schedule, "Last modified", new SimpleDateFormat("EEE, d MMM yyyy • h:mm a", Locale.getDefault())
                .format(new Date(f.lastModified())).replace(" AM", " am").replace(" PM", " pm"), false);
        if (f.isDirectory()) contents[0] = addRow(act, rows, R.drawable.ic_copy, "Contains", "Calculating…", false);
        else {
            addRow(act, rows, R.drawable.ic_category, "Type", Utils.kind(f), false);
            if (Utils.isImage(f.getName())) {
                BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(f.getPath(), o);
                if (o.outWidth > 0) addRow(act, rows, R.drawable.ic_image, "Resolution", o.outWidth + " × " + o.outHeight, false);
            }
        }
        if (extra != null) for (String line : extra) {   // Duration, Artist, Lines ... from the viewer that opened this
            int k = line.indexOf(": ");
            if (k > 0) addRow(act, rows, R.drawable.ic_info, line.substring(0, k), line.substring(k + 2), false);
        }
        addRow(act, rows, R.drawable.ic_place, "Location", pretty(f.getAbsolutePath()), false);

        if (f.isDirectory()) EX.execute(() -> {
            final long sz = Utils.dirSize(f);
            int dirs = 0, fl = 0;
            File[] k = f.listFiles();
            final boolean hid = Profile.showHidden(act);
            if (k != null) for (File c : k) { if ((!hid && c.getName().startsWith(".")) || Utils.isBinRoot(c)) continue; if (c.isDirectory()) dirs++; else fl++; }
            final String txt = count(dirs, fl);
            H.post(() -> {
                if (!d.isShowing()) return;
                sub.setText(Utils.size(act, sz) + "  •  " + dayStr);
                size[0].setText(Utils.size(act, sz));
                contents[0].setText(txt);
            });
        });
    }

    // ---------------- several items ----------------
    private static void multi(final Activity act, final BottomSheetDialog d, final List<File> files, final TextView name, final TextView sub,
                              TextView badge, LinearLayout rows, ShapeableImageView pv, float dp) {
        int dirs = 0, fl = 0; long latest = 0;
        for (File f : files) { if (f.isDirectory()) dirs++; else fl++; latest = Math.max(latest, f.lastModified()); }
        name.setText(files.size() + " items selected");
        sub.setText("Calculating…");
        badge.setVisibility(View.GONE);
        ((View) pv.getParent()).setVisibility(View.GONE);

        final TextView total = addRow(act, rows, R.drawable.ic_sd_card, "Total size", "Calculating…", true);
        addRow(act, rows, R.drawable.ic_copy, "Selected", count(dirs, fl), false);
        addRow(act, rows, R.drawable.ic_schedule, "Latest modified", new SimpleDateFormat("EEE, d MMM yyyy • h:mm a", Locale.getDefault())
                .format(new Date(latest)).replace(" AM", " am").replace(" PM", " pm"), false);
        String parent = null; boolean same = true;
        for (File f : files) { String p = f.getParent(); if (parent == null) parent = p; else if (p == null || !p.equals(parent)) same = false; }
        addRow(act, rows, R.drawable.ic_place, "Location", same && parent != null ? pretty(parent) : "Multiple locations", false);

        EX.execute(() -> {
            long sz = 0;
            for (File f : files) sz += Utils.dirSize(f);
            final String s = Utils.size(act, sz);
            H.post(() -> { if (!d.isShowing()) return; sub.setText(s + " in total"); total.setText(s); });
        });
    }

    // ---------------- helpers ----------------
    private static void icon(ShapeableImageView pv, int res, float dp) {
        pv.setImageResource(res);
        int pad = (int) (34 * dp);
        pv.setPadding(pad, pad, pad, pad);
        pv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        pv.setImageTintList(null); // custom icons keep their own colours
    }

    private static String count(int dirs, int files) {
        List<String> p = new ArrayList<>();
        if (dirs > 0) p.add(dirs + (dirs == 1 ? " folder" : " folders"));
        if (files > 0 || dirs == 0) p.add(files + (files == 1 ? " file" : " files"));
        return android.text.TextUtils.join(" • ", p);
    }

    private static String pretty(String path) {
        String base = android.os.Environment.getExternalStorageDirectory().getPath();
        return path.startsWith(base) ? "Device storage" + path.substring(base.length()) : path;
    }

    /** icon in a soft circle + small label + value; rows are separated by hairlines */
    private static TextView addRow(Activity a, LinearLayout parent, int iconRes, String label, String value, boolean first) {
        float dp = a.getResources().getDisplayMetrics().density;
        if (!first) {
            View line = new View(a);
            line.setBackgroundColor(MaterialColors.getColor(a, com.google.android.material.R.attr.colorOutlineVariant, 0x33000000));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, (int) Math.max(1, dp));
            lp.setMarginStart((int) (72 * dp)); lp.setMarginEnd((int) (20 * dp));
            parent.addView(line, lp);
        }
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding((int) (18 * dp), (int) (13 * dp), (int) (20 * dp), (int) (13 * dp));

        ImageView ic = new ImageView(a);
        ic.setImageResource(iconRes);
        ic.setBackgroundResource(R.drawable.bg_icon_circle);
        int pad = (int) (9 * dp);
        ic.setPadding(pad, pad, pad, pad);
        ic.setImageTintList(ColorStateList.valueOf(MaterialColors.getColor(a, androidx.appcompat.R.attr.colorPrimary, Color.DKGRAY)));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams((int) (40 * dp), (int) (40 * dp));
        ilp.setMarginEnd((int) (14 * dp));
        row.addView(ic, ilp);

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView l = new TextView(a);
        l.setText(label); l.setTextSize(12.5f);
        l.setTextColor(MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY));
        col.addView(l);
        TextView v = new TextView(a);
        v.setText(value); v.setTextSize(15.5f); v.setTextIsSelectable(true);
        v.setTextColor(MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnSurface, Color.DKGRAY));
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(-2, -2); vp.topMargin = (int) (1 * dp);
        col.addView(v, vp);
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        parent.addView(row);
        return v;
    }
}
