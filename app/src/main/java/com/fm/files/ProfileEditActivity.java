package com.fm.files;

import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.Toast;
import com.google.android.material.color.MaterialColors;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;

/** Settings > Profile: the photo and the name (shared with QuickChat, see Profile). */
public class ProfileEditActivity extends FmActivity {
    @Override protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Utils.noSplitLand(base)); }   // split screen: never the horizontal layout

    private AvatarView avatar;
    private android.widget.LinearLayout host;   // the name row (+ Remove photo row while there is a photo), same card look as Settings
    private final Runnable onProfile = this::refreshProfile;

    private final androidx.activity.result.ActivityResultLauncher<PickVisualMediaRequest> picker =
            registerForActivityResult(new ActivityResultContracts.PickVisualMedia(), uri -> {
                if (uri == null) return;
                Profile.setPhoto(this, uri, ok -> {
                    if (isDestroyed()) return;
                    if (ok) refreshProfile(); else Toast.makeText(this, "Couldn't use that photo", Toast.LENGTH_SHORT).show();
                });
            });

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Utils.bars(this);
        setContentView(R.layout.activity_profile_edit);
        MaterialToolbar tb = findViewById(R.id.toolbar);
        tb.setNavigationOnClickListener(v -> finish());
        avatar = findViewById(R.id.avatar);
        host = findViewById(R.id.profileHost);
        Runnable pick = () -> picker.launch(new PickVisualMediaRequest.Builder()
                .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE).build());
        avatar.setOnClickListener(v -> pick.run());
        findViewById(R.id.badge).setOnClickListener(v -> pick.run());
        refreshProfile();
        Profile.playShot(this);   // light / dark was switched from this stack: the old picture fades into the new colours
    }

    @Override protected void onStart() {
        super.onStart();
        Profile.addListener(onProfile);   // QuickChat changed the profile: this page follows
        Profile.sync(this);
        refreshProfile();
    }

    @Override protected void onStop() {
        super.onStop();
        Profile.removeListener(onProfile);
    }

    private void refreshProfile() {
        avatar.refresh();
        host.removeAllViews();
        View nm = row(Profile.name(this), "Name");
        ImageView pen = new ImageView(this);   // edit icon on the right: only the icon, no background
        pen.setImageResource(R.drawable.ic_edit_outline);
        pen.setImageTintList(android.content.res.ColorStateList.valueOf(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF666666)));
        pen.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        android.widget.LinearLayout.LayoutParams pl = new android.widget.LinearLayout.LayoutParams(dp(24), dp(24));
        pl.setMarginStart(dp(8));
        ((android.widget.LinearLayout) nm).addView(pen, pl);
        nm.setOnClickListener(v -> editName());
        if (Profile.hasPhoto(this)) {
            View rm = row("Remove photo", null);
            ((android.widget.TextView) rm.findViewById(R.id.rowTitle)).setTextColor(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorError, 0xFFB3261E));
            rm.setOnClickListener(v -> { Profile.removePhoto(this); refreshProfile(); });
        }
        ProfileActivity.styleRows(this, host);
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    /** a list row like the ones on the Settings page (title, and the small line under it) */
    private View row(String title, String sub) {
        View r = getLayoutInflater().inflate(R.layout.row_setting, host, false);
        ((android.widget.TextView) r.findViewById(R.id.rowTitle)).setText(title);
        android.widget.TextView st = r.findViewById(R.id.rowSub);
        if (sub == null || sub.isEmpty()) st.setVisibility(View.GONE); else st.setText(sub);
        host.addView(r);
        return r;
    }

    private void editName() {
        View v = getLayoutInflater().inflate(R.layout.dialog_input, null);
        final com.google.android.material.textfield.TextInputLayout til = v.findViewById(R.id.til);
        final TextInputEditText et = v.findViewById(R.id.et);
        til.setHint("Name");
        til.setHelperText("Up to 15 characters");
        et.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(Profile.NAME_MAX)});
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        et.setText(Profile.name(this));
        et.setSelection(et.getText() == null ? 0 : et.getText().length());
        final androidx.appcompat.app.AlertDialog d = new MaterialAlertDialogBuilder(this)
                .setTitle("Edit name").setView(v)
                .setPositiveButton("Save", null).setNegativeButton("Cancel", null).create();
        d.setOnShowListener(x -> {
            final android.widget.Button ok = d.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE);
            ok.setOnClickListener(y -> {
                String s = et.getText() == null ? "" : et.getText().toString().trim();
                if (s.isEmpty()) { til.setError("Enter a name"); return; }
                if (s.length() > Profile.NAME_MAX) s = s.substring(0, Profile.NAME_MAX).trim();
                Profile.setName(this, s);
                refreshProfile();
                d.dismiss();
            });
        });
        d.show();
    }
}
