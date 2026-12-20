package com.fm.files;

import android.animation.ObjectAnimator;
import android.app.KeyguardManager;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.WindowManager;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.res.ResourcesCompat;
import com.google.android.material.color.MaterialColors;

/**
 * Safe folder lock screen. No PIN yet: "Create PIN, "Confirm PIN" (4-6 digits), then a security question + answer.
 * "Forgot PIN?" asks that question; a right answer lets the person create a new PIN (old PINs without a question fall back to the phone lock).
 * (older note) No PIN yet: "Create PIN" then "Confirm PIN" (4-6 digits).
 * PIN exists: "Enter PIN" (opens by itself once the stored length is typed), 5 wrong tries lock it for 30 s.
 * "Forgot PIN?" (only when the phone itself has a lock) verifies the phone lock and lets the person create a new PIN.
 * Result: RESULT_OK = unlocked, canceled = closed.
 */
public class SafePinActivity extends FmActivity {
    @Override protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Utils.noSplitLand(base)); }   // split screen: never the horizontal layout
    private static final int MIN = 4, MAX = 6, MAX_FAILS = 5;
    private static final long LOCK_MS = 30_000L;
    private static final int NEW = 0, CONFIRM = 1, VERIFY = 2, QSET = 3, QASK = 4;
    private static final String[] QUESTIONS = {"What was the name of your first pet?", "In which city were you born?", "What is your mother's maiden name?",
            "What was the name of your first school?", "What is your favourite food?", "Who was your childhood best friend?"};
    private String question = QUESTIONS[0];

    private int mode;
    private final StringBuilder pin = new StringBuilder();
    private String first = "";
    private TextView title, sub, msg;
    private LinearLayout dots;
    private View okKey, delKey;
    private View[] keys = new View[10];
    private boolean locked;
    private final Handler h = new Handler(Looper.getMainLooper());
    private ActivityResultLauncher<Intent> resetLauncher;
    private int ink, outline, accent, onAccent;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);   // no screenshots / recents preview of the PIN screen
        setContentView(R.layout.activity_pin);
        title = findViewById(R.id.pin_title); sub = findViewById(R.id.pin_sub); msg = findViewById(R.id.pin_msg);
        dots = findViewById(R.id.pin_dots);
        accent = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, 0xFF006D3B);
        outline = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOutline, 0xFF777777);
        ink = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, 0xFF1A1C1B);
        onAccent = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnPrimary, 0xFFFFFFFF);
        findViewById(R.id.pin_close).setOnClickListener(v -> cancel());
        // back = default finish (result stays RESULT_CANCELED), so the phone can show its predictive back animation
        resetLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), r -> {
            if (r.getResultCode() == RESULT_OK) { Utils.clearSafePin(this); setMode(NEW); }
        });
        buildPad();
        View forgot = findViewById(R.id.pin_forgot);
        forgot.setOnClickListener(v -> forgotPin());
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        findViewById(R.id.pin_q).setOnClickListener(v -> {
            if (mode != QSET) return;
            new com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle("Security question")
                    .setItems(QUESTIONS, (dlg, which) -> { question = QUESTIONS[which]; ((TextView) findViewById(R.id.pin_q)).setText(question); }).show();
        });
        findViewById(R.id.pin_qa_btn).setOnClickListener(v -> submitQA());
        ((android.widget.EditText) findViewById(R.id.pin_a)).setOnEditorActionListener((v, id, ev) -> { submitQA(); return true; });
        setMode(Utils.hasSafePin(this) ? VERIFY : NEW);
    }

    private boolean deviceLock() {
        KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        return km != null && km.isDeviceSecure();
    }

    private void forgotPin() {
        if (Utils.hasSafeQA(this)) { setMode(QASK); return; }
        KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        Intent a = km == null ? null : km.createConfirmDeviceCredentialIntent("Reset Safe folder PIN", "Verify it's you to create a new PIN");
        if (a == null) { Toast.makeText(this, "No security question was set for this PIN", Toast.LENGTH_SHORT).show(); return; }
        resetLauncher.launch(a);
    }

    private void cancel() { setResult(RESULT_CANCELED); finish(); }

    // ---------------- keypad ----------------
    private void buildPad() {
        GridLayout g = findViewById(R.id.pin_pad);
        float d = getResources().getDisplayMetrics().density;
        final boolean land = Utils.isLand(this);   // horizontal: a smaller keypad (4 rows of 56 dp) so it fits the short screen
        // a short window (split screen, pop-up): the keys shrink to fit (never below 44 dp) and the big lock icon is dropped; what still does not fit scrolls
        float keyDp = land ? 54 : 72, gapDp = land ? 4 : 8;
        if (!land) {
            int hDp = getResources().getConfiguration().screenHeightDp;
            boolean noLock = hDp > 0 && hDp < 640;
            View lock = findViewById(R.id.pin_lock);
            if (lock != null && noLock) lock.setVisibility(View.GONE);
            if (hDp > 0) {
                float fit = (hDp - (noLock ? 276 : 360)) / 4f - 2 * gapDp;
                keyDp = Math.max(44f, Math.min(72f, fit));
                if (keyDp < 60f) gapDp = 4;
            }
        }
        int size = (int) (keyDp * d), gap = (int) (gapDp * d);
        final float k2 = land ? 0.76f : keyDp / 72f;
        String[] order = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "del", "0", "ok"};
        for (String k : order) {
            View v;
            if (k.equals("del")) {
                ImageView iv = new ImageView(this);
                iv.setImageResource(R.drawable.ic_backspace); iv.setImageTintList(android.content.res.ColorStateList.valueOf(ink));
                iv.setPadding((int) (22 * k2 * d), (int) (22 * k2 * d), (int) (22 * k2 * d), (int) (22 * k2 * d));
                iv.setBackgroundResource(R.drawable.bg_pin_key);
                iv.setContentDescription("Delete");
                iv.setOnClickListener(x -> back());
                iv.setOnLongClickListener(x -> { pin.setLength(0); render(); return true; });
                v = iv; delKey = v;
            } else if (k.equals("ok")) {
                ImageView iv = new ImageView(this);
                iv.setImageResource(R.drawable.ic_pin_check); iv.setImageTintList(android.content.res.ColorStateList.valueOf(onAccent));
                iv.setPadding((int) (20 * k2 * d), (int) (20 * k2 * d), (int) (20 * k2 * d), (int) (20 * k2 * d));
                iv.setBackgroundResource(R.drawable.bg_pin_key_ok);
                iv.setContentDescription("Confirm");
                iv.setOnClickListener(x -> submit());
                v = iv; okKey = v;
            } else {
                TextView t = new TextView(this);
                t.setText(k); t.setGravity(Gravity.CENTER); t.setTextSize(land ? 21 : Math.max(18f, 26f * k2));
                t.setTextColor(ink); t.setTypeface(ResourcesCompat.getFont(this, R.font.rubik_bold));
                t.setBackgroundResource(R.drawable.bg_pin_key);
                t.setOnClickListener(x -> digit(k));
                v = t; keys[k.charAt(0) - '0'] = v;
            }
            v.setClickable(true); v.setFocusable(true);
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = size; lp.height = size; lp.setMargins(gap, gap, gap, gap);
            g.addView(v, lp);
        }
    }

    private void digit(String k) {
        if (locked) return;
        if (pin.length() >= MAX) return;
        pin.append(k); msg.setText("");
        render();
        // an existing PIN opens as soon as its own length is typed
        if (mode == VERIFY && pin.length() == Utils.safePinLength(this)) h.postDelayed(this::submit, 120);
    }

    private void back() {
        if (locked || pin.length() == 0) return;
        pin.setLength(pin.length() - 1); render();
    }

    // ---------------- state ----------------
    private void setMode(int m) {
        mode = m; pin.setLength(0); msg.setText("");
        if (m != QSET) first = m == NEW ? "" : first;
        boolean qa = m == QSET || m == QASK;
        if (m == NEW) { title.setText("Create Safe folder PIN"); sub.setText("Choose a PIN of 4 or 6 digits"); }
        else if (m == CONFIRM) { title.setText("Confirm your PIN"); sub.setText("Enter the same PIN once more"); }
        else if (m == QSET) { title.setText("Security question"); sub.setText("Used to reset your PIN if you forget it"); }
        else if (m == QASK) { title.setText("Forgot PIN?"); sub.setText("Answer your security question"); }
        else { title.setText("Safe folder"); sub.setText("Enter your PIN to open"); }
        findViewById(R.id.pin_pad).setVisibility(qa ? View.GONE : View.VISIBLE);
        findViewById(R.id.pin_qa).setVisibility(qa ? View.VISIBLE : View.GONE);
        dots.setVisibility(qa ? View.GONE : View.VISIBLE);
        android.widget.EditText ans = findViewById(R.id.pin_a);
        ans.setText("");
        TextView q = findViewById(R.id.pin_q);
        android.widget.TextView btn = findViewById(R.id.pin_qa_btn);
        if (m == QSET) { question = QUESTIONS[0]; q.setText(question); q.setClickable(true); q.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_arrow_drop_down, 0); btn.setText("Save"); }
        if (m == QASK) { q.setText(Utils.safeQuestion(this)); q.setClickable(false); q.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, 0, 0); btn.setText("Continue"); }
        findViewById(R.id.pin_forgot).setVisibility(m == VERIFY && (Utils.hasSafeQA(this) || deviceLock()) ? View.VISIBLE : View.INVISIBLE);
        okKey.setVisibility(m == VERIFY ? View.INVISIBLE : View.VISIBLE);
        render();
        if (m == VERIFY) checkLock();
    }

    private void submitQA() {
        String ans = ((android.widget.EditText) findViewById(R.id.pin_a)).getText().toString().trim();
        if (ans.isEmpty()) { msg.setText("Type your answer"); return; }
        if (mode == QSET) {
            Utils.setSafePin(this, first);
            Utils.setSafeQA(this, question, ans);
            Toast.makeText(this, "PIN set", Toast.LENGTH_SHORT).show();
            setResult(RESULT_OK); finish();
        } else if (mode == QASK) {
            if (Utils.checkSafeAnswer(this, ans)) { Utils.clearSafePin(this); setMode(NEW); }
            else msg.setText("Wrong answer, try again");
        }
    }

    /** dots: while a PIN is created one dot appears per typed digit (0 to 6); when verifying, one per digit of the stored PIN; filled = typed */
    private void render() {
        boolean making = mode == NEW || mode == CONFIRM;
        int n = making ? pin.length() : Math.max(MIN, Utils.safePinLength(this));
        float d = getResources().getDisplayMetrics().density;
        if (mode != QSET && mode != QASK) dots.setVisibility(View.VISIBLE);
        if (dots.getChildCount() != n) {
            dots.removeAllViews();
            for (int i = 0; i < n; i++) {
                View v = new View(this);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (14 * d), (int) (14 * d));
                lp.setMargins((int) (7 * d), 0, (int) (7 * d), 0);
                dots.addView(v, lp);
            }
        }
        for (int i = 0; i < n && i < dots.getChildCount(); i++) {
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            if (i < pin.length()) g.setColor(accent); else { g.setColor(0); g.setStroke((int) (1.5f * d), outline); }
            dots.getChildAt(i).setBackground(g);
        }
        boolean ok = validLen(pin.length());
        okKey.setAlpha(ok ? 1f : .38f); okKey.setEnabled(ok);
        delKey.setAlpha(pin.length() > 0 ? 1f : .38f);
    }

    /** a new PIN has 4 or 6 digits, nothing in between */
    private static boolean validLen(int n) { return n == 4 || n == 6; }

    private void submit() {
        if (locked) return;
        if (mode == VERIFY) {
            if (pin.length() == 0) return;
            if (Utils.checkSafePin(this, pin.toString())) {
                Utils.prefs(this).edit().putInt("safe_pin_fails", 0).putLong("safe_pin_lock", 0).apply();
                setResult(RESULT_OK); finish();
                return;
            }
            int fails = Utils.prefs(this).getInt("safe_pin_fails", 0) + 1;
            if (fails >= MAX_FAILS) {
                Utils.prefs(this).edit().putInt("safe_pin_fails", 0).putLong("safe_pin_lock", System.currentTimeMillis() + LOCK_MS).apply();
                wrong("Too many wrong tries");
                checkLock();
            } else {
                Utils.prefs(this).edit().putInt("safe_pin_fails", fails).apply();
                int left = MAX_FAILS - fails;
                wrong("Wrong PIN • " + left + (left == 1 ? " try left" : " tries left"));
            }
            return;
        }
        if (!validLen(pin.length())) return;
        if (mode == NEW) {
            first = pin.toString(); pin.setLength(0);
            mode = CONFIRM;
            title.setText("Confirm your PIN"); sub.setText("Enter the same PIN once more");
            render();
        } else {
            if (pin.toString().equals(first)) {
                setMode(QSET);   // the PIN is saved together with its security question
            } else {
                wrong("PINs do not match, try again");
                h.postDelayed(() -> setMode(NEW), 650);
            }
        }
    }

    private void wrong(String text) {
        msg.setText(text);
        dots.performHapticFeedback(android.os.Build.VERSION.SDK_INT >= 30 ? HapticFeedbackConstants.REJECT : HapticFeedbackConstants.LONG_PRESS);
        ObjectAnimator.ofFloat(dots, "translationX", 0f, -26f, 26f, -18f, 18f, -9f, 9f, 0f).setDuration(380).start();
        h.postDelayed(() -> { pin.setLength(0); render(); }, 380);
    }

    /** after too many wrong tries the keypad stays off until the 30 s are over */
    private void checkLock() {
        long left = Utils.prefs(this).getLong("safe_pin_lock", 0) - System.currentTimeMillis();
        if (left <= 0) { setLocked(false); return; }
        setLocked(true);
        msg.setText("Try again in " + ((left + 999) / 1000) + " s");
        h.postDelayed(this::checkLock, 500);
    }

    private void setLocked(boolean on) {
        locked = on;
        for (View k : keys) if (k != null) k.setEnabled(!on);
        if (!on && mode == VERIFY && msg.getText().toString().startsWith("Try again")) msg.setText("");
        float a = on ? .38f : 1f;
        for (View k : keys) if (k != null) k.setAlpha(a);
    }

    @Override protected void onDestroy() { super.onDestroy(); h.removeCallbacksAndMessages(null); }
}
