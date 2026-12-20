package com.fm.files;

import android.animation.ValueAnimator;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.ColorUtils;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.DynamicColors;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;

/** Profile + look. Same page as QuickChat's settings: the profile is shared with QuickChat (see Profile). */
public class ProfileActivity extends FmActivity {
    @Override protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Utils.noSplitLand(base)); }   // split screen: never the horizontal layout
    private static final long ANIM_MS = 220;

    private AvatarView avatar;                 // the small photo on the Profile card
    private android.widget.TextView tvName;     // the name on the Profile card
    private MaterialButton[] themeBtns;
    private final float[] themeT = new float[3];   // 1 = selected, 0 = not
    private final ValueAnimator[] themeAnims = new ValueAnimator[3];
    private final Runnable onProfile = this::refreshProfile;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Utils.bars(this);
        setContentView(R.layout.activity_profile);
        MaterialToolbar tb = findViewById(R.id.toolbar);
        tb.setNavigationOnClickListener(v -> finish());

        // ---- cards: same soft tint as the home screen
        int card = Utils.cardColor(this);
        ((MaterialCardView) findViewById(R.id.cardTheme)).setCardBackgroundColor(card);
        ((MaterialCardView) findViewById(R.id.cardNav)).setCardBackgroundColor(card);
        setupNavTiles();

        // ---- theme: three buttons, the selected one is filled with the theme colour and less round
        themeBtns = new MaterialButton[]{findViewById(R.id.btnThemeSystem), findViewById(R.id.btnThemeDark), findViewById(R.id.btnThemeLight)};
        int sel = Profile.theme(this);
        for (int i = 0; i < 3; i++) {
            themeT[i] = i == sel ? 1f : 0f;
            styleThemeBtn(i);
            final int idx = i;
            themeBtns[i].setOnClickListener(v -> selectTheme(idx));
        }
        buildSettings();
        Profile.playShot(this);   // light / dark was switched from this page: the old picture fades into the new colours (no jump, no reload)
    }

    @Override protected void onStart() {
        super.onStart();
        if (fiSub != null) fiSub.setText(FOLDER_ICONS_SUB + FolderIcons.summary());
        Profile.addListener(onProfile);   // QuickChat changed the profile: this page follows
        Profile.sync(this);
        refreshProfile();
        FtpServer.addListener(onFtp);
        refreshFtp();
    }

    @Override protected void onStop() {
        super.onStop();
        Profile.removeListener(onProfile);
        FtpServer.removeListener(onFtp);
    }

    private void refreshProfile() {
        if (tvName == null) return;
        tvName.setText(Profile.name(this));
        avatar.refresh();
    }

    private void selectTheme(int idx) {
        if (idx == Profile.theme(this) && themeT[idx] == 1f) return;
        for (int i = 0; i < 3; i++) animateThemeBtn(i, i == idx ? 1f : 0f);   // the round button turns boxy, the others round again (with the touch effect)
        // when that is done: a true picture of the screen (PixelCopy: round corners stay round), then the theme is applied; the picture fades out over the rebuilt screen
        themeBtns[idx].postDelayed(() -> {
            if (isFinishing() || isDestroyed()) return;
            Profile.grabShot(this, () -> {
                if (isFinishing() || isDestroyed()) return;
                Profile.setTheme(this, idx);
                themeBtns[idx].postDelayed(Profile::dropShot, 2500);   // the mode did not change (e.g. System while the phone is already like that): nothing was rebuilt
            });
        }, ANIM_MS + 20);
    }

    private void animateThemeBtn(int i, float to) {
        if (themeAnims[i] != null) themeAnims[i].cancel();
        ValueAnimator a = ValueAnimator.ofFloat(themeT[i], to);
        a.setDuration(ANIM_MS);
        a.addUpdateListener(an -> { themeT[i] = (float) an.getAnimatedValue(); styleThemeBtn(i); });
        themeAnims[i] = a;
        a.start();
    }

    /** t = 1: filled primary, small corners. t = 0: tonal, fully round. */
    private void styleThemeBtn(int i) {
        MaterialButton b = themeBtns[i];
        float t = themeT[i];
        int onBg = MaterialColors.getColor(b, com.google.android.material.R.attr.colorSecondaryContainer);
        int onFg = MaterialColors.getColor(b, com.google.android.material.R.attr.colorOnSecondaryContainer);
        int selBg = MaterialColors.getColor(b, androidx.appcompat.R.attr.colorPrimary);
        int selFg = MaterialColors.getColor(b, com.google.android.material.R.attr.colorOnPrimary);
        b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(ColorUtils.blendARGB(onBg, selBg, t)));
        b.setTextColor(ColorUtils.blendARGB(onFg, selFg, t));
        float dp = getResources().getDisplayMetrics().density;
        float round = 26 * dp, small = 12 * dp;
        b.setCornerRadius(Math.round(round + (small - round) * t));
    }

    // ---- navigation style: two preview tiles, the chosen one gets a coloured border + tick (same as QuickChat) ----
    private MaterialCardView[] navTiles;
    private View[] navChecks;
    private final float[] navT = new float[2];
    private final ValueAnimator[] navAnims = new ValueAnimator[2];

    private void setupNavTiles() {
        navTiles = new MaterialCardView[]{findViewById(R.id.tileClassic), findViewById(R.id.tileCapsule)};
        navChecks = new View[]{findViewById(R.id.tileClassicCheck), findViewById(R.id.tileCapsuleCheck)};
        int sel = tileOf(Profile.navStyle(this));
        for (int i = 0; i < 2; i++) {
            navT[i] = i == sel ? 1f : 0f;
            styleNavTile(i);
            final int idx = i;
            navTiles[i].setOnClickListener(v -> selectNav(idx));
        }
    }

    /** tile 0 = classic (style 1), tile 1 = capsule (style 0) */
    private static int styleOf(int tile) { return tile == 0 ? 1 : 0; }
    private static int tileOf(int style) { return style == 1 ? 0 : 1; }

    private void selectNav(int tile) {
        int style = styleOf(tile);
        if (Profile.navStyle(this) == style) return;
        Profile.setNavStyle(this, style);   // the home screen switches when you go back to it
        for (int i = 0; i < 2; i++) animateNavTile(i, i == tile ? 1f : 0f);
    }

    private void animateNavTile(int i, float to) {
        if (navAnims[i] != null) navAnims[i].cancel();
        ValueAnimator a = ValueAnimator.ofFloat(navT[i], to);
        a.setDuration(ANIM_MS);
        a.addUpdateListener(an -> { navT[i] = (float) an.getAnimatedValue(); styleNavTile(i); });
        navAnims[i] = a;
        a.start();
    }

    private void styleNavTile(int i) {
        float t = navT[i];
        int off = MaterialColors.getColor(navTiles[i], com.google.android.material.R.attr.colorOutlineVariant);
        int on = MaterialColors.getColor(navTiles[i], androidx.appcompat.R.attr.colorPrimary);
        navTiles[i].setStrokeColor(ColorUtils.blendARGB(off, on, t));
        navChecks[i].setAlpha(t);
        navChecks[i].setScaleX(0.6f + 0.4f * t);
        navChecks[i].setScaleY(0.6f + 0.4f * t);
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    // ---- all the other settings: small cards with switch / choice / action rows ----
    private android.widget.LinearLayout host;
    private static final String FOLDER_ICONS_SUB = "Customise the icons shown on folders \u00b7 ";
    private android.widget.TextView fiSub;   // "... On / Off" of the Folder icons row: updated in place when coming back (the page itself is not rebuilt)

    private android.widget.LinearLayout card(String title) {
        View c = getLayoutInflater().inflate(R.layout.card_setting, host, false);
        ((android.widget.TextView) c.findViewById(R.id.cardTitle)).setText(title);
        host.addView(c);
        return c.findViewById(R.id.cardBody);
    }

    private View row(android.widget.LinearLayout parent, String title, String sub) {
        View r = getLayoutInflater().inflate(R.layout.row_setting, parent, false);
        ((android.widget.TextView) r.findViewById(R.id.rowTitle)).setText(title);
        android.widget.TextView st = r.findViewById(R.id.rowSub);
        if (sub == null || sub.isEmpty()) st.setVisibility(View.GONE); else st.setText(sub);
        parent.addView(r);
        return r;
    }

    /** Chrome-style group: every row is its own tile with a thin gap; only the outer corners of the group are big. */
    private void styleGroup(android.widget.LinearLayout body) { styleRows(this, body); }

    static void styleRows(android.app.Activity a, android.widget.LinearLayout body) {
        float dp = a.getResources().getDisplayMetrics().density;
        float big = 28 * dp, small = 6 * dp;
        int n = body.getChildCount();
        int fill = Utils.cardColor(a);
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
            android.widget.LinearLayout.LayoutParams lp = (android.widget.LinearLayout.LayoutParams) r.getLayoutParams();
            lp.bottomMargin = i == n - 1 ? 0 : Math.round(2 * dp);
            r.setLayoutParams(lp);
        }
    }

    private void switchRow(android.widget.LinearLayout parent, String title, String sub, boolean on, final java.util.function.Consumer<Boolean> change) {
        View r = row(parent, title, sub);
        final MaterialSwitch sw = r.findViewById(R.id.rowSwitch);
        sw.setVisibility(View.VISIBLE);
        // every row has a switch with the SAME id: when the screen was rebuilt (dark mode / dynamic colour change, rotation) Android handed
        // one switch's saved state to all of them and their listeners then wrote those wrong values into the settings. Never restore, never write an unchanged value.
        sw.setSaveEnabled(false);
        sw.setChecked(on);
        final boolean[] now = {on};
        sw.setOnCheckedChangeListener((b, v) -> { if (v == now[0]) return; now[0] = v; change.accept(v); });
        r.setOnClickListener(v -> sw.toggle());
    }

    private void choiceRow(android.widget.LinearLayout parent, final String title, String sub, final String[] options, int cur, final java.util.function.IntConsumer pick) {
        View r = row(parent, title, null);
        final android.widget.TextView st = r.findViewById(R.id.rowSub);
        final int[] now = {cur};
        st.setVisibility(View.VISIBLE);
        st.setText(options[cur]);
        r.setOnClickListener(v -> new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setSingleChoiceItems(options, now[0], (d, which) -> {
                    now[0] = which;
                    st.setText(options[which]);
                    pick.accept(which);
                    d.dismiss();
                })
                .setNegativeButton("Cancel", null).show());
    }

    private void actionRow(android.widget.LinearLayout parent, String title, String sub, Runnable go) {
        View r = row(parent, title, sub);
        r.setOnClickListener(v -> go.run());
    }

    /** a row that opens another page: same as an action row, with a ">" arrow on the right */
    private View pageRow(android.widget.LinearLayout parent, String title, String sub, Runnable go) {
        actionRow(parent, title, sub, go);
        View r = parent.getChildAt(parent.getChildCount() - 1);
        showArrow(r);
        return r;
    }

    private static void showArrow(View row) {
        View a = row.findViewById(R.id.rowChevron);
        if (a != null) a.setVisibility(View.VISIBLE);
    }


    // ---- FTP server: start / stop, address, port, login, shared folder ----
    private MaterialSwitch ftpSw;
    private android.widget.TextView ftpSub, ftpAddr, ftpPort, ftpUser, ftpPass, ftpRoot;
    private boolean ftpSync, ftpStarting;
    private final FtpServer.Listener onFtp = this::refreshFtp;

    private final androidx.activity.result.ActivityResultLauncher<String> notifPerm =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), ok -> startFtpNow());   // the server runs either way; the permission only shows the notification

    private final androidx.activity.result.ActivityResultLauncher<android.content.Intent> ftpFolder =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), r -> {
                if (r.getResultCode() != RESULT_OK || r.getData() == null) return;
                String d = r.getData().getStringExtra(BrowserActivity.X_PATH);
                if (d == null || !new java.io.File(d).isDirectory()) return;
                Utils.prefs(this).edit().putString(FtpServer.K_ROOT, d).apply();
                ftpRoot.setText(prettyPath(d));
                ftpApply();
            });

    private static String prettyPath(String p) {
        String base = android.os.Environment.getExternalStorageDirectory().getPath();
        if (p.equals(base)) return "Internal storage";
        return p.startsWith(base + "/") ? "Internal storage/" + p.substring(base.length() + 1) : p;
    }

    private void startFtp() {
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            notifPerm.launch(android.Manifest.permission.POST_NOTIFICATIONS);
            return;
        }
        startFtpNow();
    }

    private void startFtpNow() {
        if (FtpServer.ip() == null)
            Toast.makeText(this, "Not connected to Wi-Fi - other devices can't reach the server yet", Toast.LENGTH_LONG).show();
        ftpStarting = true;
        FtpService.start(this);
        ftpSw.postDelayed(() -> { ftpStarting = false; refreshFtp(); }, 4000);   // safety net: never stay "starting"
        refreshFtp();
    }

    /** the settings changed: a running server restarts with them */
    private void ftpApply() {
        if (FtpServer.isRunning()) { ftpStarting = true; FtpService.restart(this); }
    }

    private void refreshFtp() {
        if (ftpSw == null) return;
        boolean on = FtpServer.isRunning();
        String err = FtpServer.lastError();
        if (on || err != null) ftpStarting = false;
        ftpSync = true;
        ftpSw.setChecked(on || ftpStarting);
        ftpSync = false;
        int n = FtpServer.clients();
        ftpSub.setText(on ? "Running" + (n > 0 ? " - " + n + (n == 1 ? " client connected" : " clients connected") : " - waiting for a connection")
                : err != null ? err : ftpStarting ? "Starting..." : "Off - share this phone's files with a computer");
        String url = FtpServer.url(this);
        ftpAddr.setText(url == null ? "No Wi-Fi connection" : url + "  (tap to copy)");
        if (err != null && !on) { Toast.makeText(this, err, Toast.LENGTH_LONG).show(); }
    }

    private interface Check { String bad(String s); }

    private void ftpEdit(String title, String hint, String cur, int type, Check check, java.util.function.Consumer<String> save) {
        View v = getLayoutInflater().inflate(R.layout.dialog_input, null);
        final com.google.android.material.textfield.TextInputLayout til = v.findViewById(R.id.til);
        final TextInputEditText et = v.findViewById(R.id.et);
        til.setHint(hint);
        et.setInputType(type);
        et.setText(cur);
        et.setSelection(et.getText() == null ? 0 : et.getText().length());
        final androidx.appcompat.app.AlertDialog d = new MaterialAlertDialogBuilder(this)
                .setTitle(title).setView(v)
                .setPositiveButton("Save", null).setNegativeButton("Cancel", null).create();
        d.setOnShowListener(x -> d.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(y -> {
            String s = et.getText() == null ? "" : et.getText().toString();
            String err = check.bad(s);
            if (err != null) { til.setError(err); return; }
            save.accept(s);
            ftpApply();
            d.dismiss();
        }));
        d.show();
    }

    private void buildFtp() {
        android.widget.LinearLayout ftp = card("FTP server");

        View main = row(ftp, "FTP server", "Off");
        ftpSub = main.findViewById(R.id.rowSub);
        ftpSw = main.findViewById(R.id.rowSwitch);
        ftpSw.setVisibility(View.VISIBLE);
        ftpSw.setSaveEnabled(false);
        ftpSw.setOnCheckedChangeListener((b, on) -> {
            if (ftpSync) return;
            if (on) startFtp(); else { ftpStarting = false; FtpService.stop(this); refreshFtp(); }
        });
        main.setOnClickListener(v -> ftpSw.toggle());

        View a = row(ftp, "Address", "...");
        ftpAddr = a.findViewById(R.id.rowSub);
        a.setOnClickListener(v -> {
            String url = FtpServer.url(this);
            if (url == null) { Toast.makeText(this, "Connect to Wi-Fi first", Toast.LENGTH_SHORT).show(); return; }
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("FTP address", url));
            Toast.makeText(this, "Address copied", Toast.LENGTH_SHORT).show();
        });

        View pt = row(ftp, "Port", String.valueOf(FtpServer.port(this)));
        ftpPort = pt.findViewById(R.id.rowSub);
        pt.setOnClickListener(v -> ftpEdit("Port", "Port (1024 - 65535)", String.valueOf(FtpServer.port(this)),
                android.text.InputType.TYPE_CLASS_NUMBER, s -> {
                    try { int p = Integer.parseInt(s.trim()); return p < 1024 || p > 65535 ? "Use a number from 1024 to 65535" : null; }
                    catch (NumberFormatException e) { return "Enter a number"; }
                }, s -> { int p = Integer.parseInt(s.trim()); Utils.prefs(this).edit().putInt(FtpServer.K_PORT, p).apply(); ftpPort.setText(String.valueOf(p)); }));

        View us = row(ftp, "Username", FtpServer.user(this));
        ftpUser = us.findViewById(R.id.rowSub);
        us.setOnClickListener(v -> ftpEdit("Username", "Username", FtpServer.user(this),
                android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
                s -> s.trim().isEmpty() ? "Enter a username" : s.trim().length() > 32 ? "Up to 32 characters" : s.contains(" ") ? "No spaces" : null,
                s -> { Utils.prefs(this).edit().putString(FtpServer.K_USER, s.trim()).apply(); ftpUser.setText(s.trim()); }));

        View pw = row(ftp, "Password", mask(FtpServer.pass(this)));
        ftpPass = pw.findViewById(R.id.rowSub);
        pw.setOnClickListener(v -> ftpEdit("Password", "Password", FtpServer.pass(this),
                android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
                s -> s.length() < 8 ? "At least 8 characters" : s.length() > 64 ? "Up to 64 characters" : null,
                s -> { Utils.prefs(this).edit().putString(FtpServer.K_PASS, s).apply(); ftpPass.setText(mask(s)); }));

        View rt = row(ftp, "Shared folder", prettyPath(FtpServer.root(this).getPath()));
        ftpRoot = rt.findViewById(R.id.rowSub);
        showArrow(rt);   // opens the folder picker page
        rt.setOnClickListener(v -> ftpFolder.launch(new android.content.Intent(this, BrowserActivity.class)
                .putExtra(BrowserActivity.X_MODE, "path")
                .putExtra(BrowserActivity.X_PATH, FtpServer.root(this).getPath())
                .putExtra(BrowserActivity.X_TITLE, "Shared folder")
                .putExtra("pick", true).putExtra("pick_cut", false).putExtra("pick_ok", "Share this folder")));

        switchRow(ftp, "Read-only", "Computers can browse and download, not change anything", FtpServer.readOnly(this),
                on -> { Utils.prefs(this).edit().putBoolean(FtpServer.K_RO, on).apply(); ftpApply(); });
        switchRow(ftp, "Allow anonymous login", "Anyone on your network can browse and download without a password (read-only)", FtpServer.anon(this),
                on -> { Utils.prefs(this).edit().putBoolean(FtpServer.K_ANON, on).apply(); ftpApply(); });
        switchRow(ftp, "Show hidden files", "Items whose name starts with a dot", FtpServer.showHidden(this),
                on -> { Utils.prefs(this).edit().putBoolean(FtpServer.K_HIDDEN, on).apply(); ftpApply(); });
        styleGroup(ftp);
        refreshFtp();
    }

    private static String mask(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < Math.min(s.length(), 12); i++) b.append('\u2022');
        return b.toString();
    }

    private void buildSettings() {
        host = findViewById(R.id.settingsHost);
        host.setSaveFromParentEnabled(false);   // rows are rebuilt from the saved settings every time
        host.removeAllViews();

        // every card has a heading above it (no card without a category)
        android.widget.LinearLayout prof = card("Profile");
        View pr = row(prof, Profile.name(this), "Photo and name");
        tvName = pr.findViewById(R.id.rowTitle);
        avatar = new AvatarView(this);
        android.widget.LinearLayout.LayoutParams alp = new android.widget.LinearLayout.LayoutParams(dp(44), dp(44));
        alp.setMarginEnd(dp(14));
        ((android.widget.LinearLayout) pr).addView(avatar, 0, alp);
        showArrow(pr);
        pr.setOnClickListener(v -> startActivity(new android.content.Intent(this, ProfileEditActivity.class)));

        android.widget.LinearLayout th = card("Theme");
        View themeCard = findViewById(R.id.cardTheme);
        ((android.view.ViewGroup) themeCard.getParent()).removeView(themeCard);
        android.view.ViewGroup thBox = (android.view.ViewGroup) th.getParent();
        thBox.removeView(th);
        thBox.addView(themeCard, new android.widget.LinearLayout.LayoutParams(-1, -2));

        android.widget.LinearLayout nav = card("Navigation");
        View navCard = findViewById(R.id.cardNav);   // the style tiles are the first thing in the Navigation category
        ((android.view.ViewGroup) navCard.getParent()).removeView(navCard);
        android.widget.LinearLayout.LayoutParams nlp = new android.widget.LinearLayout.LayoutParams(-1, -2);
        nlp.bottomMargin = dp(8);
        ((android.view.ViewGroup) nav.getParent()).addView(navCard, 1, nlp);
        switchRow(nav, "Swipe between pages", null, Profile.swipe(this),
                on -> Profile.setFlag(this, "opt_swipe", on));
        switchRow(nav, "Hide quick folders line", null, Profile.flag(this, "opt_qline_hide", false),
                on -> Profile.setFlag(this, "opt_qline_hide", on));
        switchRow(nav, "Hide storage dots", null, Profile.flag(this, "opt_sdots_hide", false),
                on -> Profile.setFlag(this, "opt_sdots_hide", on));
        pageRow(nav, "App tour", "See the main features again", () -> startActivity(new android.content.Intent(this, TourActivity.class).putExtra(TourActivity.X_FULL, true)));
        actionRow(nav, "Reset capsule and tab order", "Restore the original order", () -> {
            Reorder.clearAll(this);
            Profile.uiVersion++;   // open screens rebuild with the original order
            Toast.makeText(this, "Order reset", Toast.LENGTH_SHORT).show();
        });

        android.widget.LinearLayout files = card("Files and folders");
        switchRow(files, "Show hidden files", null, Profile.showHidden(this),
                on -> Profile.setFlag(this, "opt_hidden", on));
        switchRow(files, "Show counts on capsules", "Show item numbers on Recent", Profile.chipCounts(this),
                on -> { Profile.setFlag(this, "opt_counts", on); Profile.uiVersion++; });

        fiSub = pageRow(files, "Folder icons", FOLDER_ICONS_SUB + FolderIcons.summary(),
                () -> startActivity(new android.content.Intent(this, FolderIconsActivity.class))).findViewById(R.id.rowSub);
        switchRow(files, "Themed folder icon", null, Profile.themedFolder(this),
                on -> { Profile.setThemedFolder(this, on); ShortcutStore.refreshAsync(this); });   // folder shortcuts on the home screen follow

        if (Utils.isLand(this)) {
            choiceRow(files, "Grid size", "Columns in every grid view (horizontal)",
                    new String[]{"8 columns", "10 columns (default)"}, Utils.gridPrefLand(this) == 8 ? 0 : 1,
                    i -> { Utils.setGridColsLand(this, i == 0 ? 8 : 10); Profile.uiVersion++; });
        } else {
            choiceRow(files, "Grid size", "Columns in every grid view",
                    new String[]{"3 columns", "4 columns (default)"}, Utils.gridPref(this) == 3 ? 0 : 1,
                    i -> { Utils.setGridCols(this, i == 0 ? 3 : 4); Profile.uiVersion++; });
        }

        android.widget.LinearLayout media = card("Media settings");
        switchRow(media, "Auto-play videos", "Start playing as soon as a video is opened", Profile.videoAutoplay(this),
                on -> Profile.setFlag(this, "opt_video_autoplay", on));
        switchRow(media, "Play videos with sound", "When this is off, videos start muted", Profile.videoSound(this),
                on -> Profile.setFlag(this, "opt_video_sound", on));
        switchRow(media, "Continue from last position", "Resume a video from where you stopped watching it", Profile.videoResume(this),
                on -> Profile.setFlag(this, "opt_video_resume", on));

        android.widget.LinearLayout screen = card("Screen");
        switchRow(screen, "Hide status bar in horizontal", "Status bar and navigation buttons stay hidden; swipe from the edge to see them briefly", Profile.hideStatusLand(this),
                on -> { Profile.setFlag(this, "opt_hide_status_land", on); Immersive.apply(this); });

        android.widget.LinearLayout feel = card("Feel");
        switchRow(feel, "Vibration feedback", null, Profile.haptics(this),
                on -> Profile.setFlag(this, "opt_haptic", on));

        buildFtp();

        android.widget.LinearLayout privacy = card("Privacy");
        switchRow(privacy, "Hide app in recent apps", "Blank preview, no screenshots", Profile.secure(this),
                on -> { Profile.setFlag(this, "opt_secure", on); Profile.uiVersion++; recreate(); });

        for (android.widget.LinearLayout g : new android.widget.LinearLayout[]{prof, nav, files, media, screen, feel, privacy}) styleGroup(g);
    }
}
