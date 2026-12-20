package com.fm.files;

import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.materialswitch.MaterialSwitch;

/**
 * Settings > Files and folders > Folder icons: main switch and one switch per folder type (Download, Music ...). The values live in FolderIcons; every change reaches the open screens through Profile.uiVersion.
 */
public class FolderIconsActivity extends FmActivity {
    @Override protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Utils.noSplitLand(base)); }   // split screen: never the horizontal layout

    private LinearLayout host;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Utils.bars(this);
        setContentView(R.layout.activity_folder_icons);
        MaterialToolbar tb = findViewById(R.id.toolbar);
        tb.setNavigationOnClickListener(v -> finish());
        host = findViewById(R.id.settingsHost);
        host.setSaveFromParentEnabled(false);
        FolderIcons.tipDone(this);   // the page was found: the first-time Tip has done its job
        build();
    }

    private void build() {
        host.removeAllViews();

        // ---- on / off
        final LinearLayout general = card("General");
        switchRow(general, null, "Show folder icons", "Use an icon that matches the folder name", FolderIcons.enabled(), on -> {
            FolderIcons.setEnabled(this, on);
            dim(kindRows, on);
            fadeGlyphs(on);
        });

        // ---- one switch per folder type
        final LinearLayout types = card("Folder types");
        kindRows.clear();
        for (final FolderIcons.Kind k : FolderIcons.KINDS)
            kindRows.add(switchRow(types, k, k.label, k.sub, FolderIcons.kindOn(k), on -> FolderIcons.setKind(this, k, on)));

        // ---- reset
        final LinearLayout more = card("More");
        View r = row(more, null, "Reset to default", "Show every folder type");
        r.setOnClickListener(v -> {
            FolderIcons.reset(this);
            Toast.makeText(this, "Folder icons reset", Toast.LENGTH_SHORT).show();
            build();
        });

        style(general); style(types); style(more);
        dim(kindRows, FolderIcons.enabled());
        glyphNow = FolderIcons.enabled() ? 1f : 0f;
        for (View kr : kindRows) FolderIcons.setGlyph(((ImageView) kr.findViewById(R.id.kindIcon)).getDrawable(), glyphNow);   // switched off: plain folders
    }

    private float glyphNow = 1f;
    private android.animation.ValueAnimator glyphAnim;

    /** the symbols on the folders of the list fade out (switch off) or smoothly come back (switch on) */
    private void fadeGlyphs(boolean on) {
        if (glyphAnim != null) glyphAnim.cancel();
        glyphAnim = android.animation.ValueAnimator.ofFloat(glyphNow, on ? 1f : 0f);
        glyphAnim.setDuration(260);
        glyphAnim.setInterpolator(new android.view.animation.DecelerateInterpolator());
        glyphAnim.addUpdateListener(a -> {
            glyphNow = (float) a.getAnimatedValue();
            for (View r : kindRows) FolderIcons.setGlyph(((ImageView) r.findViewById(R.id.kindIcon)).getDrawable(), glyphNow);
        });
        glyphAnim.start();
    }

    private final java.util.List<View> kindRows = new java.util.ArrayList<>();

    /** rows of a group that is switched off: faded, and their switches can't be touched */
    private static void dim(java.util.List<View> rows, boolean on) {
        for (View r : rows) {
            r.setAlpha(on ? 1f : .45f);
            r.setEnabled(on);
            View sw = r.findViewById(R.id.rowSwitch);
            if (sw != null) sw.setEnabled(on);
        }
    }

    // ---- small helpers (same look as the Settings page: titled card = group of rounded rows)
    private LinearLayout card(String title) {
        View c = getLayoutInflater().inflate(R.layout.card_setting, host, false);
        ((TextView) c.findViewById(R.id.cardTitle)).setText(title);
        host.addView(c);
        return c.findViewById(R.id.cardBody);
    }

    private View row(LinearLayout parent, FolderIcons.Kind kind, String title, String sub) {
        View r = getLayoutInflater().inflate(kind == null ? R.layout.row_setting : R.layout.row_folder_kind, parent, false);
        ((TextView) r.findViewById(R.id.rowTitle)).setText(title);
        TextView st = r.findViewById(R.id.rowSub);
        if (sub == null || sub.isEmpty()) st.setVisibility(View.GONE); else st.setText(sub);
        if (kind != null) ((ImageView) r.findViewById(R.id.kindIcon)).setImageDrawable(FolderIcons.drawable(this, kind));
        parent.addView(r);
        return r;
    }

    private View switchRow(LinearLayout parent, FolderIcons.Kind kind, String title, String sub, boolean on, final java.util.function.Consumer<Boolean> change) {
        final View r = row(parent, kind, title, sub);
        final MaterialSwitch sw = r.findViewById(R.id.rowSwitch);
        sw.setVisibility(View.VISIBLE);
        sw.setSaveEnabled(false);   // the value always comes from the saved setting, never from a restored view state
        sw.setChecked(on);
        final boolean[] now = {on};
        sw.setOnCheckedChangeListener((x, v) -> { if (v == now[0]) return; now[0] = v; change.accept(v); });
        r.setOnClickListener(v -> { if (sw.isEnabled()) sw.toggle(); });
        return r;
    }

    private void style(LinearLayout body) {
        float dp = getResources().getDisplayMetrics().density;
        float big = 28 * dp, small = 6 * dp;
        int n = body.getChildCount();
        int fill = Utils.cardColor(this);
        int ripple = MaterialColors.getColor(body, androidx.appcompat.R.attr.colorControlHighlight, 0x22000000);
        for (int i = 0; i < n; i++) {
            View r = body.getChildAt(i);
            float t = i == 0 ? big : small, bt = i == n - 1 ? big : small;
            float[] radii = {t, t, t, t, bt, bt, bt, bt};
            android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
            shape.setColor(fill);
            shape.setCornerRadii(radii);
            android.graphics.drawable.GradientDrawable mask = new android.graphics.drawable.GradientDrawable();
            mask.setColor(0xFF000000);
            mask.setCornerRadii(radii);
            r.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(ripple), shape, mask));
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) r.getLayoutParams();
            lp.bottomMargin = i == n - 1 ? 0 : Math.round(2 * dp);
            r.setLayoutParams(lp);
        }
    }
}
