package com.fm.files;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Outline;
import android.graphics.SweepGradient;
import android.app.WallpaperManager;
import android.graphics.drawable.Drawable;
import android.view.ViewOutlineProvider;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.radiobutton.MaterialRadioButton;
import androidx.activity.result.PickVisualMediaRequest;
import android.animation.ValueAnimator;
import android.view.animation.OvershootInterpolator;
import android.widget.RadioGroup;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import java.io.File;

/**
 * "Add shortcut" screen: shape, icon (standard / thumbnail / own picture), size, name on-off and background of a
 * home-screen shortcut of one file or folder. "Add to home screen" asks the launcher to place it.
 */
public class ShortcutEditActivity extends FmActivity {
    @Override protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Utils.noSplitLand(base)); }   // split screen: never the horizontal layout
    static final String X_PATH = "path";

    /** opens the screen for one file / folder */
    static void start(android.app.Activity a, File f) {
        a.startActivity(new Intent(a, ShortcutEditActivity.class).putExtra(X_PATH, f.getAbsolutePath()));
    }

    private ShortcutStore.Cfg cfg;
    private Bitmap content;                // thumbnail / own picture, null = standard icon
    private ImageView preview;
    private TextView previewName, sizeLabel;
    private LinearLayout shapeRow, bgRow;
    private RadioGroup modeGroup;
    private Slider size;
    private float dp;
    private int onSurface, onVariant, primary, onPrimary, outline;
    private ActivityResultLauncher<PickVisualMediaRequest> imageLauncher;

    private static final int[] PALETTE = {
            0xFFFFFFFF, 0xFF000000, 0xFFE53935, 0xFFFB8C00, 0xFFFDD835, 0xFF43A047, 0xFF00897B, 0xFF1E88E5, 0xFF8E24AA, 0xFFD81B60, 0xFF757575};

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        try { build(); }
        catch (Throwable t) {   // never a crash: the reason is shown on screen (and in logcat, tag FM)
            Utils.log(t); CrashLog.write(this, "ShortcutEditActivity.build", t);
            Toast.makeText(this, "Shortcut screen error (saved in Downloads/FileManager_crash_log.txt): " + t, Toast.LENGTH_LONG).show();
            finish();
        }
    }

    private void build() {
        Utils.bars(this, Utils.barColor(this), Utils.bodyColor(this));
        dp = getResources().getDisplayMetrics().density;
        String p = getIntent().getStringExtra(X_PATH);
        File target = p == null ? null : new File(p);
        if (target == null || !target.exists()) { Toast.makeText(this, "File or folder not found", Toast.LENGTH_SHORT).show(); finish(); return; }
        cfg = ShortcutStore.create(target);
        onSurface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, Color.BLACK);
        onVariant = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY);
        primary = Utils.primary(this);
        onPrimary = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnPrimary, Color.WHITE);
        outline = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOutline, Color.GRAY);

        imageLauncher = registerForActivityResult(new ActivityResultContracts.PickVisualMedia(), uri -> {
            if (uri == null) {   // cancelled: no picture yet = back to the standard icon
                if (cfg.mode == ShortcutStore.MODE_IMAGE && cfg.img == null) cfg.mode = ShortcutStore.MODE_DEFAULT;
                syncMode(); refreshPreview(); return;
            }
            Utils.IO.execute(() -> {
                final String saved = ShortcutStore.copyImage(this, uri, cfg.id);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (saved == null) {
                        Toast.makeText(this, "Can't read this picture", Toast.LENGTH_SHORT).show();
                        if (cfg.mode == ShortcutStore.MODE_IMAGE && cfg.img == null) cfg.mode = ShortcutStore.MODE_DEFAULT;
                        syncMode(); refreshPreview(); return;
                    }
                    cfg.img = saved; cfg.mode = ShortcutStore.MODE_IMAGE;
                    reloadContent(); syncMode(); refreshPreview();
                });
            });
        });

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        MaterialToolbar tb = new MaterialToolbar(this);
        tb.setBackgroundColor(Utils.barColor(this));
        tb.setTitle("Add shortcut");
        tb.setNavigationIcon(R.drawable.ic_back);
        tb.setNavigationOnClickListener(v -> finish());
        root.addView(tb, new LinearLayout.LayoutParams(-1, (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 56, getResources().getDisplayMetrics())));

        final boolean land = Utils.isLand(this);
        final boolean wide = getResources().getConfiguration().screenWidthDp >= 720;

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        FrameLayout holder = new FrameLayout(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(px(20), px(4), px(20), px(24));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(-1, -2);
        clp.gravity = Gravity.CENTER_HORIZONTAL;
        if (land || wide) clp.width = px(560);
        holder.addView(col, clp);
        sv.addView(holder, new ViewGroup.LayoutParams(-1, -2));

        // the preview is NOT inside the ScrollView: it stays where it is while the settings scroll
        // (portrait: on top of the settings, landscape: on the left of them)
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(land ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        FrameLayout pv = new FrameLayout(this);
        FrameLayout.LayoutParams pl;
        if (land) {
            pl = new FrameLayout.LayoutParams(-1, -2);
            pl.gravity = Gravity.CENTER_VERTICAL;
            pv.setPadding(px(20), px(4), px(8), px(4));
            body.addView(pv, new LinearLayout.LayoutParams(px(280), -1));
            body.addView(sv, new LinearLayout.LayoutParams(0, -1, 1f));
        } else {
            pl = new FrameLayout.LayoutParams(wide ? px(560) : -1, -2);
            pl.gravity = Gravity.CENTER_HORIZONTAL;
            pv.setPadding(px(20), px(8), px(20), px(4));
            body.addView(pv, new LinearLayout.LayoutParams(-1, -2));
            body.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        }
        pv.addView(buildPreview(), pl);
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1f));

        buildName(card(col));
        buildIcon(card(col));
        buildShape(card(col));
        buildBackground(card(col));
        buildSize(card(col));

        MaterialButton add = new MaterialButton(this);
        add.setText("Add to home screen");
        add.setAllCaps(false);
        add.setOnClickListener(v -> addToHome());
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, px(52));
        alp.setMargins(px(20), px(8), px(20), px(4));
        if (Utils.isLand(this)) { alp.leftMargin = px(120); alp.rightMargin = px(120); }
        root.addView(add, alp);
        MaterialButton wid = new MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        wid.setText("Add as widget");
        wid.setAllCaps(false);
        wid.setOnClickListener(v -> addAsWidget());
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-1, px(52));
        wlp.setMargins(px(20), 0, px(20), px(16));
        if (Utils.isLand(this)) { wlp.leftMargin = px(120); wlp.rightMargin = px(120); }
        root.addView(wid, wlp);
        setContentView(root);

        reloadContent(); syncMode(); syncShape(false); syncBg(false); refreshPreview();
    }

    private int px(float v) { return Math.round(v * dp); }

    private TextView heading(LinearLayout col, String t) {
        TextView h = new TextView(this);
        h.setText(t);
        h.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        h.setTextColor(primary);
        h.setTypeface(h.getTypeface(), android.graphics.Typeface.BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = col.getChildCount() == 0 ? 0 : px(18); lp.bottomMargin = px(8);
        col.addView(h, lp);
        return h;
    }

    /** a rounded section card; the section is built inside it */
    private LinearLayout card(LinearLayout col) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(px(16), px(16), px(16), px(14));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(px(24));
        g.setColor(Utils.raisedColor(this));
        c.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = px(12);
        col.addView(c, lp);
        return c;
    }

    // ---------------- preview ----------------
    /** the wallpaper, centre-cropped (a View so its own size never stretches the card) */
    private static final class Wall extends View {
        Bitmap bm;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        Wall(Context c) { super(c); }
        /** never asks for room of its own: it only fills the card (whose height comes from the icon + name), so the card can't grow to the whole screen */
        @Override protected void onMeasure(int wSpec, int hSpec) {
            int w = MeasureSpec.getMode(wSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(wSpec) : 0;
            int h = MeasureSpec.getMode(hSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(hSpec) : 0;
            setMeasuredDimension(w, h);
        }
        @Override protected void onDraw(Canvas cv) {
            if (bm == null) return;
            float w = getWidth(), h = getHeight(), sc = Math.max(w / bm.getWidth(), h / bm.getHeight());
            float bw = bm.getWidth() * sc, bh = bm.getHeight() * sc;
            cv.drawBitmap(bm, null, new RectF((w - bw) / 2f, (h - bh) / 2f, (w + bw) / 2f, (h + bh) / 2f), p);
        }
    }

    private View buildPreview() {
        FrameLayout card = new FrameLayout(this);
        final float rad = px(28);
        card.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), rad); }
        });
        card.setClipToOutline(true);
        card.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF4B6A9B, 0xFF1F2A44}));   // until the wallpaper is read (or when it can't be)
        final Wall wall = new Wall(this);
        card.addView(wall, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout in = new LinearLayout(this);
        in.setOrientation(LinearLayout.VERTICAL);
        in.setGravity(Gravity.CENTER_HORIZONTAL);
        in.setPadding(px(16), px(20), px(16), px(16));
        preview = new ImageView(this);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        in.addView(preview, new LinearLayout.LayoutParams(px(120), px(120)));
        previewName = new TextView(this);
        previewName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        previewName.setTextColor(Color.WHITE);   // like a launcher label on the wallpaper
        previewName.setGravity(Gravity.CENTER);
        previewName.setSingleLine(true);
        previewName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        previewName.setMaxWidth(px(220));
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-2, -2);
        nl.topMargin = px(6);
        in.addView(previewName, nl);
        card.addView(in, new FrameLayout.LayoutParams(-1, -2));
        Utils.IO.execute(() -> {   // the phone's own wallpaper behind the icon (needs file access; without it the gradient stays)
            try {
                Drawable d = WallpaperManager.getInstance(this).getDrawable();
                if (d == null) return;
                int iw = d.getIntrinsicWidth(), ih = d.getIntrinsicHeight();
                if (iw <= 0 || ih <= 0) return;
                float sc = Math.min(1f, 1000f / Math.max(iw, ih));
                int w = Math.max(1, Math.round(iw * sc)), h = Math.max(1, Math.round(ih * sc));
                final Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                d.setBounds(0, 0, w, h);
                d.draw(new Canvas(b));
                runOnUiThread(() -> { if (isFinishing() || isDestroyed()) return; wall.bm = b; wall.invalidate(); });
            } catch (Throwable t) { Utils.log(t); }
        });
        return card;
    }

    private void refreshPreview() {
        if (preview == null) return;
        Bitmap bm = ShortcutStore.render(this, cfg, content);
        // the launcher shows the middle 72 of the 108 dp: show that same part
        int inset = Math.round(bm.getWidth() * 18f / 108f);
        Bitmap shown = Bitmap.createBitmap(bm, inset, inset, bm.getWidth() - 2 * inset, bm.getHeight() - 2 * inset);
        preview.setImageBitmap(shown);
        previewName.setVisibility(cfg.showName ? View.VISIBLE : View.INVISIBLE);
        previewName.setText(cfg.label());
    }

    // ---------------- name ----------------
    private void buildName(LinearLayout col) {
        heading(col, "Name");
        TextInputLayout til = new TextInputLayout(this, null, com.google.android.material.R.attr.textInputOutlinedStyle);
        til.setHint("Shortcut name");
        final TextInputEditText et = new TextInputEditText(til.getContext()); et.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        et.setSingleLine(true);
        et.setText(cfg.name);
        et.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b2, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b2, int c) { cfg.name = s.toString(); refreshPreview(); }
            @Override public void afterTextChanged(Editable s) { }
        });
        til.addView(et, new LinearLayout.LayoutParams(-1, -2));   // TextInputLayout is a LinearLayout: it needs LinearLayout params
        col.addView(til, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, px(10), 0, 0);
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView t1 = new TextView(this);
        t1.setText("Show name");
        t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t1.setTextColor(onSurface);
        tx.addView(t1);
        row.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
        MaterialSwitch sw = new MaterialSwitch(this);
        sw.setChecked(true);
        sw.setOnCheckedChangeListener((v, on) -> { cfg.showName = on; refreshPreview(); });
        row.addView(sw);
        col.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    // ---------------- icon source ----------------
    private MaterialRadioButton radio(String t, int id) {
        MaterialRadioButton rb = new MaterialRadioButton(this);
        rb.setId(id);
        rb.setText(t);
        rb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        rb.setTextColor(onSurface);
        rb.setPadding(px(6), 0, 0, 0);
        return rb;
    }

    private void buildIcon(LinearLayout col) {
        heading(col, "Icon");
        modeGroup = new RadioGroup(this);
        modeGroup.setOrientation(RadioGroup.VERTICAL);
        final boolean media = !cfg.dir && (Utils.isImage(new File(cfg.path).getName()) || Utils.isVideo(new File(cfg.path).getName()));
        modeGroup.addView(radio("Default", 100), new RadioGroup.LayoutParams(-1, px(48)));
        if (media) modeGroup.addView(radio("Thumbnail", 101), new RadioGroup.LayoutParams(-1, px(48)));
        MaterialRadioButton mine = radio("My picture", 102);
        modeGroup.addView(mine, new RadioGroup.LayoutParams(-1, px(48)));
        modeGroup.check(100);
        modeGroup.setOnCheckedChangeListener((g, id) -> {
            if (syncing) return;
            if (id == 100) cfg.mode = ShortcutStore.MODE_DEFAULT;
            else if (id == 101) cfg.mode = ShortcutStore.MODE_THUMB;
            else cfg.mode = ShortcutStore.MODE_IMAGE;
            reloadContent(); syncMode(); refreshPreview();
        });
        mine.setOnClickListener(v -> chooseImage());   // every tap on "My picture": the gallery slides up from the bottom
        col.addView(modeGroup, new LinearLayout.LayoutParams(-1, -2));
    }

    private boolean syncing;
    /** radio buttons follow cfg.mode */
    private void syncMode() {
        syncing = true;
        int id = cfg.mode == ShortcutStore.MODE_THUMB ? 101 : cfg.mode == ShortcutStore.MODE_IMAGE ? 102 : 100;
        if (modeGroup.findViewById(id) == null) id = 100;
        modeGroup.check(id);
        syncing = false;
    }

    private void chooseImage() {
        imageLauncher.launch(new PickVisualMediaRequest.Builder()
                .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE).build());
    }

    private void reloadContent() {
        final int mode = cfg.mode;
        if (mode == ShortcutStore.MODE_DEFAULT) { content = null; return; }
        final ShortcutStore.Cfg snap = cfg;
        Utils.IO.execute(() -> {
            final Bitmap bm = ShortcutStore.loadContent(this, snap);
            runOnUiThread(() -> { if (isFinishing() || isDestroyed() || snap.mode != mode) return; content = bm; refreshPreview(); });
        });
    }

    // ---------------- shape ----------------
    /** one small picture of a shape; when chosen it pops and a tick draws itself in its centre */
    private final class ShapeTile extends View {
        final int shape;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path tick = new Path();
        final Path part = new Path();
        final android.graphics.PathMeasure pm = new android.graphics.PathMeasure();
        float prog;                 // 0 = not chosen, 1 = chosen
        boolean on;
        ValueAnimator anim;
        ShapeTile(Context c, int shape) { super(c); this.shape = shape; p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND); }

        void set(boolean now, boolean animate) {
            if (now == on && (animate || prog == (now ? 1f : 0f))) return;
            on = now;
            if (anim != null) anim.cancel();
            float to = now ? 1f : 0f;
            if (!animate) { prog = to; invalidate(); return; }
            anim = ValueAnimator.ofFloat(prog, to);
            anim.setDuration(now ? 380 : 180);
            anim.setInterpolator(now ? new OvershootInterpolator(2.2f) : new android.view.animation.DecelerateInterpolator());
            anim.addUpdateListener(a -> { prog = (float) a.getAnimatedValue(); invalidate(); });
            anim.start();
        }

        @Override protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight(), s = Math.min(w, h) * 0.52f;
            float k = 1f + 0.16f * Math.max(0f, Math.min(1.3f, prog));   // pop: grows a little, settles back
            s *= k;
            RectF r = new RectF(w / 2f - s / 2f, h / 2f - s / 2f, w / 2f + s / 2f, h / 2f + s / 2f);
            float t = Math.max(0f, Math.min(1f, prog));
            p.setColor(blend(onVariant, primary, t));
            if (shape == ShortcutStore.SHAPE_NONE) {   // dashed outline = no shape
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(px(2));
                p.setPathEffect(new android.graphics.DashPathEffect(new float[]{px(4), px(4)}, 0));
                cv.drawRoundRect(r, px(6), px(6), p);
                p.setPathEffect(null);
            } else {
                p.setStyle(Paint.Style.FILL);
                cv.drawPath(ShortcutStore.shapePath(shape, r), p);
            }
            if (t > 0f) {   // the tick draws itself from the short arm to the long arm
                float bw = r.width();
                tick.reset();
                tick.moveTo(r.left + bw * 0.27f, r.top + bw * 0.53f);
                tick.lineTo(r.left + bw * 0.43f, r.top + bw * 0.69f);
                tick.lineTo(r.left + bw * 0.74f, r.top + bw * 0.33f);
                pm.setPath(tick, false);
                part.reset();
                pm.getSegment(0, pm.getLength() * t, part, true);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(px(3.2f) * k);
                p.setColor(shape == ShortcutStore.SHAPE_NONE ? primary : onPrimary);
                cv.drawPath(part, p);
            }
        }
    }

    private static int blend(int a, int b, float t) {
        return Color.argb(255, Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    private void buildShape(LinearLayout col) {
        heading(col, "Shape");
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        shapeRow = new LinearLayout(this);
        shapeRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < ShortcutStore.SHAPE_NAMES.length; i++) {
            final int shape = i;
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setPadding(px(4), px(2), px(4), px(2));
            ShapeTile t = new ShapeTile(this, i);
            cell.addView(t, new LinearLayout.LayoutParams(px(64), px(64)));
            TextView n = new TextView(this);
            n.setText(ShortcutStore.SHAPE_NAMES[i]);
            n.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            n.setGravity(Gravity.CENTER);
            cell.addView(n, new LinearLayout.LayoutParams(-2, -2));
            cell.setTag(n);
            cell.setOnClickListener(v -> {
                cfg.shape = shape;
                // a shape without any colour would be invisible: start with the theme colour (the person can change it below)
                if (shape != ShortcutStore.SHAPE_NONE && cfg.mode == ShortcutStore.MODE_DEFAULT && cfg.bg == 0 && !cfg.bgTheme) cfg.bgTheme = true;
                syncShape(true); syncBg(true); refreshPreview();
            });
            shapeRow.addView(cell);
        }
        hs.addView(shapeRow);
        col.addView(hs, new LinearLayout.LayoutParams(-1, -2));
    }

    private void syncShape(boolean animate) {
        for (int i = 0; i < shapeRow.getChildCount(); i++) {
            ViewGroup cell = (ViewGroup) shapeRow.getChildAt(i);
            boolean on = i == cfg.shape;
            ((TextView) cell.getTag()).setTextColor(on ? onSurface : onVariant);
            ((ShapeTile) cell.getChildAt(0)).set(on, animate);
        }
    }

    // ---------------- background ----------------
    private int customColor;        // last colour made with the colour picker, 0 = none yet
    private boolean customSel;      // the current background is that custom colour

    /** one background choice: no colour, theme colour, a palette colour or (square) the colour picker. Chosen = ring + a tick that draws itself */
    private final class Dot extends View {
        final int color; final boolean theme, square;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path tick = new Path(), part = new Path();
        final android.graphics.PathMeasure pm = new android.graphics.PathMeasure();
        float prog; boolean on; ValueAnimator anim; SweepGradient sweep;
        Dot(Context c, int color, boolean theme, boolean square) {
            super(c); this.color = color; this.theme = theme; this.square = square;
            p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
        }
        boolean chosen() {
            if (square) return customSel && !cfg.bgTheme && cfg.bg != 0;
            if (theme) return cfg.bgTheme;
            if (color == 0) return !cfg.bgTheme && cfg.bg == 0;
            return !cfg.bgTheme && !customSel && cfg.bg == color;
        }
        int fill() {
            if (square) return customColor;
            if (theme) return MaterialColors.getColor(ShortcutEditActivity.this, com.google.android.material.R.attr.colorPrimaryContainer, 0xFFB6F2C8);
            return color;
        }
        void sync(boolean animate) {
            boolean now = chosen();
            if (now == on && (animate || prog == (now ? 1f : 0f))) { invalidate(); return; }
            on = now;
            if (anim != null) anim.cancel();
            float to = now ? 1f : 0f;
            if (!animate) { prog = to; invalidate(); return; }
            anim = ValueAnimator.ofFloat(prog, to);
            anim.setDuration(now ? 380 : 160);
            anim.setInterpolator(now ? new OvershootInterpolator(2f) : new android.view.animation.DecelerateInterpolator());
            anim.addUpdateListener(a -> { prog = (float) a.getAnimatedValue(); invalidate(); });
            anim.start();
        }
        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            sweep = new SweepGradient(w / 2f, h / 2f, new int[]{0xFFE53935, 0xFFFDD835, 0xFF43A047, 0xFF00ACC1, 0xFF1E88E5, 0xFF8E24AA, 0xFFE53935}, null);
        }
        @Override protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight(), r = Math.min(w, h) / 2f - px(5);
            float t = Math.max(0f, Math.min(1f, prog));
            int f = fill();
            RectF box = new RectF(w / 2f - r, h / 2f - r, w / 2f + r, h / 2f + r);
            float cr = px(10);
            p.setStyle(Paint.Style.FILL);
            if (square) p.setShader(sweep); else p.setColor(f == 0 ? Color.TRANSPARENT : f);   // the picker is always a full rainbow circle
            cv.drawCircle(w / 2f, h / 2f, r, p);   // the colour picker is a full rainbow circle too
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(px(1.5f)); p.setColor(outline);
            cv.drawCircle(w / 2f, h / 2f, r, p);
            if (!square && !theme && color == 0) { p.setStrokeWidth(px(2)); cv.drawLine(w / 2f - r * 0.6f, h / 2f + r * 0.6f, w / 2f + r * 0.6f, h / 2f - r * 0.6f, p); }   // slashed circle = no background
            if (t > 0f) {
                p.setStrokeWidth(px(3)); p.setColor(primary); p.setAlpha(Math.round(255 * t));
                float rr = r + px(3) * t;
                RectF rb = new RectF(w / 2f - rr, h / 2f - rr, w / 2f + rr, h / 2f + rr);
                cv.drawCircle(w / 2f, h / 2f, rr, p);
                p.setAlpha(255);
                if (square) {   // picker: ring + a small dot of the colour that was made
                    if (f != 0) { p.setStyle(Paint.Style.FILL); p.setColor(f); cv.drawCircle(w / 2f, h / 2f, r * 0.38f * t, p); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(px(2)); p.setColor(Color.WHITE); cv.drawCircle(w / 2f, h / 2f, r * 0.38f * t, p); }
                    return;
                }
                if (!theme && color == 0) return;   // "no background": the ring is enough, no tick
                // the tick, drawn from its short arm to its long arm, in a colour that reads on this fill
                double lum = f == 0 ? 0 : (0.299 * Color.red(f) + 0.587 * Color.green(f) + 0.114 * Color.blue(f)) / 255.0;
                int tc = f == 0 ? onSurface : lum > 0.6 ? Color.BLACK : Color.WHITE;
                tick.reset();
                tick.moveTo(w / 2f - r * 0.42f, h / 2f + r * 0.02f);
                tick.lineTo(w / 2f - r * 0.1f, h / 2f + r * 0.34f);
                tick.lineTo(w / 2f + r * 0.46f, h / 2f - r * 0.32f);
                pm.setPath(tick, false);
                part.reset();
                pm.getSegment(0, pm.getLength() * t, part, true);
                p.setStrokeWidth(px(3)); p.setColor(tc);
                cv.drawPath(part, p);
            }
        }
    }

    private void buildBackground(LinearLayout col) {
        heading(col, "Background");
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        bgRow = new LinearLayout(this);
        bgRow.setOrientation(LinearLayout.HORIZONTAL);
        bgRow.setPadding(0, px(2), 0, px(2));
        addDot(0, false, false, "none");
        addDot(0, true, false, "theme");
        for (int c : PALETTE) addDot(c, false, false, "c");
        addDot(0, false, true, "colour picker");   // last: any colour of your own
        hs.addView(bgRow);
        col.addView(hs, new LinearLayout.LayoutParams(-1, -2));
    }

    private void addDot(final int color, final boolean theme, final boolean square, String kind) {
        Dot d = new Dot(this, color, theme, square);
        d.setOnClickListener(v -> {
            if (cfg.shape == ShortcutStore.SHAPE_NONE) { Toast.makeText(this, "Pick a shape first", Toast.LENGTH_SHORT).show(); return; }
            if (square) { pickColor(); return; }
            customSel = false;
            cfg.bgTheme = theme; cfg.bg = theme ? 0 : color;
            syncBg(true); refreshPreview();
        });
        d.setContentDescription(kind);
        bgRow.addView(d, new LinearLayout.LayoutParams(px(46), px(46)));
    }

    private void syncBg(boolean animate) {
        boolean none = cfg.shape == ShortcutStore.SHAPE_NONE;
        bgRow.setAlpha(none ? 0.4f : 1f);
        for (int i = 0; i < bgRow.getChildCount(); i++) ((Dot) bgRow.getChildAt(i)).sync(animate);
    }

    // ---------------- colour picker ----------------
    /** grey / white squares behind a see-through colour, so the opacity can be seen */
    private void checker(Canvas cv, RectF r, float cell) {
        Paint cp = new Paint();
        cp.setColor(0xFFFFFFFF);
        cv.drawRect(r, cp);
        cp.setColor(0xFFCCCCCC);
        int rows = (int) Math.ceil(r.height() / cell), cols = (int) Math.ceil(r.width() / cell);
        for (int i = 0; i < rows; i++)
            for (int j = 0; j < cols; j++)
                if (((i + j) & 1) == 1)
                    cv.drawRect(r.left + j * cell, r.top + i * cell, Math.min(r.right, r.left + (j + 1) * cell), Math.min(r.bottom, r.top + (i + 1) * cell), cp);
    }

    /** a round colour wheel: angle = colour, distance from the middle = saturation (white in the middle). Brightness / opacity are the two bars under it */
    private final class Wheel extends View {
        final float[] hsv;
        final Runnable changed, touched;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        SweepGradient sweep; android.graphics.RadialGradient fade;
        Wheel(Context c, float[] hsv, Runnable changed, Runnable touched) { super(c); this.hsv = hsv; this.changed = changed; this.touched = touched; }
        float radius() { return Math.min(getWidth(), getHeight()) / 2f - px(14); }   // room around the wheel for the round marker
        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            sweep = new SweepGradient(w / 2f, h / 2f, new int[]{0xFFFF0000, 0xFFFFFF00, 0xFF00FF00, 0xFF00FFFF, 0xFF0000FF, 0xFFFF00FF, 0xFFFF0000}, null);
            fade = new android.graphics.RadialGradient(w / 2f, h / 2f, Math.max(1f, radius()), 0xFFFFFFFF, 0x00FFFFFF, android.graphics.Shader.TileMode.CLAMP);
        }
        @Override protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight(), r = radius();
            p.setStyle(Paint.Style.FILL);
            p.setShader(sweep); cv.drawCircle(w / 2f, h / 2f, r, p);
            p.setShader(fade); cv.drawCircle(w / 2f, h / 2f, r, p);
            p.setShader(null);
            double ang = Math.toRadians(hsv[0]);
            float tx = (float) (w / 2f + Math.cos(ang) * hsv[1] * r), ty = (float) (h / 2f + Math.sin(ang) * hsv[1] * r);
            p.setStyle(Paint.Style.STROKE);   // a thin dark ring (with a light edge so it shows on dark colours too)
            p.setStrokeWidth(px(3.5f)); p.setColor(0xCCFFFFFF); cv.drawCircle(tx, ty, px(10), p);
            p.setStrokeWidth(px(1.5f)); p.setColor(0xFF000000); cv.drawCircle(tx, ty, px(10), p);
        }
        @Override public boolean onTouchEvent(android.view.MotionEvent e) {
            float w = getWidth(), h = getHeight(), r = radius();
            float dx = e.getX() - w / 2f, dy = e.getY() - h / 2f;
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) { getParent().requestDisallowInterceptTouchEvent(true); touched.run(); }
            float d = (float) Math.sqrt(dx * dx + dy * dy);
            float deg = (float) Math.toDegrees(Math.atan2(dy, dx)); if (deg < 0) deg += 360f;
            hsv[0] = deg % 360f; hsv[1] = Math.min(1f, d / r);
            invalidate(); changed.run();
            return true;
        }
    }

    /** a thin gradient bar with a round white handle: brightness (black > colour) or opacity (see-through > colour) */
    private final class Bar extends View {
        final float[] hsv, alpha; final boolean isAlpha; final Runnable changed, touched;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF track = new RectF();
        final Path clip = new Path();
        Bar(Context c, float[] hsv, float[] alpha, boolean isAlpha, Runnable changed, Runnable touched) {
            super(c); this.hsv = hsv; this.alpha = alpha; this.isAlpha = isAlpha; this.changed = changed; this.touched = touched;
        }
        float pad() { return px(14); }
        @Override protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight(), cy = h / 2f, th = px(8), rad = th / 2f;
            track.set(pad(), cy - rad, w - pad(), cy + rad);
            if (isAlpha) {
                clip.reset(); clip.addRoundRect(track, rad, rad, Path.Direction.CW);
                cv.save(); cv.clipPath(clip); checker(cv, track, px(4)); cv.restore();
                int c = Color.HSVToColor(hsv);
                p.setShader(new android.graphics.LinearGradient(track.left, 0, track.right, 0, c & 0x00FFFFFF, c | 0xFF000000, android.graphics.Shader.TileMode.CLAMP));
            } else {
                p.setShader(new android.graphics.LinearGradient(track.left, 0, track.right, 0, Color.BLACK,
                        Color.HSVToColor(new float[]{hsv[0], hsv[1], 1f}), android.graphics.Shader.TileMode.CLAMP));
            }
            p.setStyle(Paint.Style.FILL);
            cv.drawRoundRect(track, rad, rad, p);
            p.setShader(null);
            float v = isAlpha ? alpha[0] : hsv[2];
            float tx = track.left + Math.max(0f, Math.min(1f, v)) * track.width();
            p.setColor(0x26000000); cv.drawCircle(tx, cy + px(1), px(12.5f), p);   // soft edge under the handle
            p.setColor(Color.WHITE); cv.drawCircle(tx, cy, px(11), p);
        }
        @Override public boolean onTouchEvent(android.view.MotionEvent e) {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) { getParent().requestDisallowInterceptTouchEvent(true); touched.run(); }
            float v = Math.max(0f, Math.min(1f, (e.getX() - pad()) / Math.max(1f, getWidth() - 2 * pad())));
            if (isAlpha) alpha[0] = v; else hsv[2] = v;
            invalidate(); changed.run();
            return true;
        }
    }

    /** the round preview of the colour that is being made (on grey / white squares when it is see-through) */
    private final class Swatch extends View {
        final float[] hsv, alpha;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path clip = new Path();
        final RectF box = new RectF();
        Swatch(Context c, float[] hsv, float[] alpha) { super(c); this.hsv = hsv; this.alpha = alpha; }
        @Override protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight(), r = Math.min(w, h) / 2f - px(1);
            box.set(w / 2f - r, h / 2f - r, w / 2f + r, h / 2f + r);
            clip.reset(); clip.addCircle(w / 2f, h / 2f, r, Path.Direction.CW);
            cv.save(); cv.clipPath(clip);
            checker(cv, box, px(5));
            p.setStyle(Paint.Style.FILL); p.setColor(Color.HSVToColor(Math.round(alpha[0] * 255f), hsv));
            cv.drawCircle(w / 2f, h / 2f, r, p);
            cv.restore();
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(px(1)); p.setColor(outline);
            cv.drawCircle(w / 2f, h / 2f, r, p);
        }
    }

    /**
     * colour picker: a round colour wheel, the hex code (tap it to type a code) and, under it, the colour made so far
     * with a brightness bar and an opacity bar. Buttons: Select / Cancel.
     */
    private void pickColor() {
        final float[] hsv = new float[3];
        final float[] alpha = {1f};
        int init = customColor != 0 ? customColor : cfg.bg != 0 && !cfg.bgTheme ? cfg.bg : primary;
        Color.colorToHSV(init, hsv);
        alpha[0] = Color.alpha(init) / 255f;

        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(px(24), px(16), px(24), px(8));
        box.setFocusableInTouchMode(true);   // takes the focus when the dialog opens, so the code field doesn't pop the keyboard up by itself
        box.setDefaultFocusHighlightEnabled(false);

        // the code: looks like plain text ("#RRGGBB", same size / colour / place as before), but a tap lets you type it
        final EditText hex = new EditText(this); hex.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        final java.util.ArrayList<View> live = new java.util.ArrayList<>();   // views that redraw when the colour changes
        final boolean[] quiet = new boolean[1];

        final Runnable refresh = () -> { for (View v : live) v.invalidate(); };
        final Runnable sync = () -> {   // colour changed by wheel / bars / a finished code: write the code, redraw
            String t = String.format("#%06X", Color.HSVToColor(hsv) & 0xFFFFFF);
            if (!t.contentEquals(hex.getText())) { quiet[0] = true; hex.setText(t); quiet[0] = false; }
            refresh.run();
        };
        final Runnable commit = () -> {   // typed code (3 or 6 digits) -> colour
            String t = hex.getText().toString().replace("#", "");
            if (t.length() == 3) t = "" + t.charAt(0) + t.charAt(0) + t.charAt(1) + t.charAt(1) + t.charAt(2) + t.charAt(2);
            if (t.length() != 6) return;
            try { Color.colorToHSV(0xFF000000 | Integer.parseInt(t, 16), hsv); } catch (NumberFormatException ignored) { }
        };
        final Runnable unfocus = () -> {   // touching the wheel / a bar closes the keyboard
            if (hex.hasFocus()) { hex.clearFocus(); box.requestFocus(); }
            android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(hex.getWindowToken(), 0);
        };

        Wheel wheel = new Wheel(this, hsv, sync, unfocus);
        live.add(wheel);
        LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(px(240), px(240));
        wl.gravity = Gravity.CENTER_HORIZONTAL;
        box.addView(wheel, wl);

        hex.setBackground(null);
        hex.setPadding(0, px(6), 0, px(6));
        hex.setMinHeight(0); hex.setMinimumHeight(0);
        hex.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        hex.setTextColor(onVariant);
        hex.setGravity(Gravity.CENTER);
        hex.setSingleLine(true);
        hex.setSelectAllOnFocus(true);
        hex.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        hex.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        hex.setFilters(new android.text.InputFilter[]{(src, s, e, dst, ds, de) -> {   // only 0-9 A-F (and one leading #), capitals, at most 6 digits
            String before = dst.subSequence(0, ds).toString(), after = dst.subSequence(de, dst.length()).toString();
            boolean hash = before.indexOf('#') >= 0 || after.indexOf('#') >= 0;
            StringBuilder sb = new StringBuilder();
            for (int i = s; i < e; i++) {
                char ch = Character.toUpperCase(src.charAt(i));
                if (ch == '#') { if (!hash && ds == 0 && sb.length() == 0) { sb.append('#'); hash = true; } }
                else if ((ch >= '0' && ch <= '9') || (ch >= 'A' && ch <= 'F')) sb.append(ch);
            }
            int room = (hash ? 7 : 6) - (before.length() + after.length());
            if (sb.length() > Math.max(0, room)) sb.setLength(Math.max(0, room));
            return sb.toString().contentEquals(src.subSequence(s, e)) ? null : sb.toString();
        }});
        hex.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b2, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b2, int c) { }
            @Override public void afterTextChanged(Editable s) {
                if (quiet[0]) return;
                if (s.toString().replace("#", "").length() == 6) { commit.run(); refresh.run(); }   // a full code: wheel and bars follow while typing
            }
        });
        hex.setOnEditorActionListener((v, id, ev) -> { commit.run(); sync.run(); unfocus.run(); return true; });
        hex.setOnFocusChangeListener((v, has) -> { if (!has) { commit.run(); sync.run(); } });
        hex.setText(String.format("#%06X", Color.HSVToColor(hsv) & 0xFFFFFF));
        LinearLayout.LayoutParams xl = new LinearLayout.LayoutParams(-1, -2);
        xl.topMargin = px(2);
        box.addView(hex, xl);

        // colour made so far + the two bars
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        Swatch swatch = new Swatch(this, hsv, alpha);
        live.add(swatch);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(px(44), px(44));
        sl.rightMargin = px(4);
        row.addView(swatch, sl);
        LinearLayout bars = new LinearLayout(this);
        bars.setOrientation(LinearLayout.VERTICAL);
        Bar bright = new Bar(this, hsv, alpha, false, sync, unfocus);
        bright.setContentDescription("Brightness");
        Bar opacity = new Bar(this, hsv, alpha, true, sync, unfocus);
        opacity.setContentDescription("Opacity");
        live.add(bright); live.add(opacity);
        bars.addView(bright, new LinearLayout.LayoutParams(-1, px(32)));
        bars.addView(opacity, new LinearLayout.LayoutParams(-1, px(32)));
        row.addView(bars, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
        rl.topMargin = px(6);
        box.addView(row, rl);

        ScrollView dsv = new ScrollView(this);   // a small phone with the keyboard up can still reach everything
        dsv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        dsv.addView(box, new ViewGroup.LayoutParams(-1, -2));
        androidx.appcompat.app.AlertDialog dlg = new MaterialAlertDialogBuilder(this)
                .setTitle("Pick a colour")
                .setView(dsv)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Select", (d, w) -> {
                    commit.run();
                    int c = Color.HSVToColor(Math.round(alpha[0] * 255f), hsv);
                    if (c == 0) c = 0x01000000;   // 0 means "no colour yet"
                    customColor = c;
                    customSel = true;
                    cfg.bgTheme = false; cfg.bg = customColor;
                    syncBg(true); refreshPreview();
                }).create();
        if (dlg.getWindow() != null)
            dlg.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE | android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        dlg.show();
        box.requestFocus();
    }

    // ---------------- size ----------------
    private void buildSize(LinearLayout col) {
        LinearLayout head = new LinearLayout(this);   // "Size" on the left, Reset on the right
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView h = new TextView(this);
        h.setText("Size");
        h.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        h.setTextColor(primary);
        h.setTypeface(h.getTypeface(), android.graphics.Typeface.BOLD);
        head.addView(h, new LinearLayout.LayoutParams(0, -2, 1f));
        MaterialButton reset = new MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        reset.setText("Reset");
        reset.setAllCaps(false);
        reset.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        reset.setInsetTop(0); reset.setInsetBottom(0);
        reset.setMinWidth(0); reset.setMinimumWidth(0);
        reset.setPadding(px(16), 0, px(16), 0);
        head.addView(reset, new LinearLayout.LayoutParams(-2, px(36)));
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
        hl.bottomMargin = px(4);
        col.addView(head, hl);
        sizeLabel = new TextView(this);
        sizeLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        sizeLabel.setTextColor(onVariant);
        col.addView(sizeLabel, new LinearLayout.LayoutParams(-2, -2));
        size = new Slider(this);
        size.setValueFrom(ShortcutStore.SIZE_MIN);
        size.setValueTo(ShortcutStore.SIZE_MAX);
        size.setStepSize(5);
        size.setTickVisible(false);   // no dots along the line
        size.setValue(ShortcutStore.SIZE_DEF);
        sizeLabel.setText("Icon size  " + ShortcutStore.SIZE_DEF + "%");
        size.addOnChangeListener((s, v, fromUser) -> {
            cfg.size = Math.round(v);
            sizeLabel.setText("Icon size  " + cfg.size + "%");
            refreshPreview();
        });
        col.addView(size, new LinearLayout.LayoutParams(-1, -2));
        reset.setOnClickListener(v -> size.setValue(ShortcutStore.SIZE_DEF));
    }

    // ---------------- finish ----------------
    private void addAsWidget() {
        if (cfg.mode == ShortcutStore.MODE_IMAGE && cfg.img == null) { Toast.makeText(this, "Choose a picture first", Toast.LENGTH_SHORT).show(); return; }
        if (!ShortcutStore.widgetSupported(this)) { Toast.makeText(this, "Your launcher can't add widgets this way. Add it from the widget list: Falco Files", Toast.LENGTH_LONG).show(); return; }
        if (ShortcutStore.pinWidget(this, cfg)) finish();
        else Toast.makeText(this, "Couldn't add the widget", Toast.LENGTH_SHORT).show();
    }

    private void addToHome() {
        if (cfg.mode == ShortcutStore.MODE_IMAGE && cfg.img == null) { Toast.makeText(this, "Choose a picture first", Toast.LENGTH_SHORT).show(); return; }
        if (!ShortcutStore.supported(this)) { Toast.makeText(this, "Your launcher can't add shortcuts", Toast.LENGTH_LONG).show(); return; }
        final Bitmap c = content;
        boolean ok = ShortcutStore.pin(this, cfg, c);
        if (ok) finish();
        else Toast.makeText(this, "Couldn't add the shortcut", Toast.LENGTH_SHORT).show();
    }
}
