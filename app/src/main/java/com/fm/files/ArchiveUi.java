package com.fm.files;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import java.util.function.Consumer;

/** The two password sheets: "Protect with a password" (when compressing a zip / 7z) and "Password needed" (when extracting a protected archive). */
final class ArchiveUi {
    private ArchiveUi() {}

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final int PW_MAX = 128;

    /** a password field (masked, with the eye button) added to root */
    private static TextInputEditText field(Activity a, LinearLayout root, String hint, TextInputLayout[] tilOut) {
        View in = LayoutInflater.from(a).inflate(R.layout.dialog_input, root, false);
        root.addView(in);
        final TextInputLayout til = in.findViewById(R.id.til);
        final TextInputEditText et = in.findViewById(R.id.et);
        til.setHint(hint);
        float dp = a.getResources().getDisplayMetrics().density;
        til.setBoxCornerRadii(16 * dp, 16 * dp, 16 * dp, 16 * dp);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);   // before the eye button: it starts hidden
        et.setFilters(new InputFilter[]{new InputFilter.LengthFilter(PW_MAX)});
        til.setEndIconMode(TextInputLayout.END_ICON_PASSWORD_TOGGLE);
        tilOut[0] = til;
        return et;
    }

    private static abstract class Watch implements TextWatcher {
        @Override public void beforeTextChanged(CharSequence q, int b, int c, int e) { }
        @Override public void onTextChanged(CharSequence q, int b, int c, int e) { }
    }

    private static void showKeyboard(final Activity a, final BottomSheetDialog d, final TextInputEditText et) {
        d.setOnShowListener(x -> {
            et.requestFocus();
            final InputMethodManager imm = (InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE);
            H.postDelayed(() -> { if (imm != null && d.isShowing()) imm.showSoftInput(et, 0); }, 120);
        });
    }

    private static MaterialButton button(Activity a, String text, boolean outlined) {
        float dp = a.getResources().getDisplayMetrics().density;
        MaterialButton b = outlined
                ? new MaterialButton(a, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
                : new MaterialButton(a);
        b.setText(text); b.setAllCaps(false); b.setTextSize(15.5f); b.setCornerRadius((int) (28 * dp));
        return b;
    }

    private static TextView note(Activity a, String text) {
        float dp = a.getResources().getDisplayMetrics().density;
        TextView t = new TextView(a);
        t.setText(text); t.setTextSize(13);
        t.setTextColor(MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF444444));
        t.setPadding((int) (24 * dp), (int) (2 * dp), (int) (24 * dp), (int) (4 * dp));
        return t;
    }

    // ------------------------------------------------------------------------------------------------ compress: protect
    /**
     * "Protect with a password" for a zip / 7z. done gets the protection, or null for "No password".
     * Nothing happens when the sheet is dismissed (the compress is cancelled).
     */
    static void protect(final Activity a, final ArchiveKit.Fmt fmt, final Consumer<ArchiveKit.Opts> done) {
        final float dp = a.getResources().getDisplayMetrics().density;
        final boolean zip = fmt == ArchiveKit.Fmt.ZIP;
        LinearLayout[] rows = new LinearLayout[1];
        final BottomSheetDialog d = Sheets.panel(a, "Protect with a password", fmt.label + " \u2022 optional", rows, true);
        LinearLayout root = rows[0];

        final TextInputLayout[] t1 = new TextInputLayout[1], t2 = new TextInputLayout[1];
        final TextInputEditText p1 = field(a, root, "Password", t1);
        final TextInputEditText p2 = field(a, root, "Confirm password", t2);
        t1[0].setHelperText("Use 8 or more characters. If you forget it, nobody can open the archive.");

        // zip: AES-256 on / off; 7z: encrypt the file names on / off (7z always uses AES-256)
        LinearLayout opt = new LinearLayout(a);
        opt.setOrientation(LinearLayout.HORIZONTAL);
        opt.setGravity(Gravity.CENTER_VERTICAL);
        opt.setPadding((int) (24 * dp), (int) (8 * dp), (int) (24 * dp), 0);
        LinearLayout txt = new LinearLayout(a);
        txt.setOrientation(LinearLayout.VERTICAL);
        TextView ot = new TextView(a);
        ot.setText(zip ? "AES-256 encryption" : "Encrypt file names"); ot.setTextSize(15.5f);
        ot.setTextColor(MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnSurface, 0xFF1A1C1B));
        TextView os = new TextView(a);
        os.setText(zip ? "Strong. Opens in 7-Zip, WinRAR, Keka and this app. Off = old ZipCrypto: weak, but opens in more old tools."
                : "Names are hidden until the password is entered. The files themselves always use AES-256.");
        os.setTextSize(12.5f);
        os.setTextColor(MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF444444));
        txt.addView(ot); txt.addView(os);
        final MaterialSwitch sw = new MaterialSwitch(a);
        sw.setChecked(true);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -2, 1f);
        tl.setMarginEnd((int) (12 * dp));
        opt.addView(txt, tl);
        opt.addView(sw, new LinearLayout.LayoutParams(-2, -2));
        root.addView(opt);

        LinearLayout line = new LinearLayout(a);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setPadding((int) (18 * dp), (int) (14 * dp), (int) (18 * dp), (int) (6 * dp));
        final MaterialButton no = button(a, "No password", true);
        final MaterialButton go = button(a, "Compress", false);
        go.setEnabled(false);
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, (int) (54 * dp), 1f), l2 = new LinearLayout.LayoutParams(0, (int) (54 * dp), 1f);
        l1.setMarginEnd((int) (5 * dp)); l2.setMarginStart((int) (5 * dp));
        line.addView(no, l1); line.addView(go, l2);
        root.addView(line);

        final boolean[] answered = {false};
        final Runnable validate = () -> {
            String x = String.valueOf(p1.getText()), y = String.valueOf(p2.getText());
            boolean mismatch = !y.isEmpty() && !x.equals(y);
            t2[0].setError(mismatch ? "Passwords don't match" : null);
            go.setEnabled(!x.isEmpty() && x.equals(y));
        };
        Watch w = new Watch() { @Override public void afterTextChanged(Editable e) { validate.run(); } };
        p1.addTextChangedListener(w);
        p2.addTextChangedListener(w);

        final Runnable submit = () -> {
            if (answered[0] || !go.isEnabled()) return;
            answered[0] = true;
            final ArchiveKit.Opts o = new ArchiveKit.Opts(String.valueOf(p1.getText()), zip ? sw.isChecked() : true, !zip && sw.isChecked());
            d.dismiss();
            H.postDelayed(() -> done.accept(o), 330);   // the work starts after the card has slid away
        };
        go.setOnClickListener(x -> submit.run());
        p2.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        p2.setOnEditorActionListener((tv, ac, e) -> { submit.run(); return true; });
        no.setOnClickListener(x -> {
            if (answered[0]) return;
            answered[0] = true;
            d.dismiss();
            H.postDelayed(() -> done.accept(null), 330);
        });

        showKeyboard(a, d, p1);
        Sheets.present(a, d);
    }

    // ------------------------------------------------------------------------------------------------ extract: password needed
    /** "Password needed" for a protected archive. answer gets the password, or null when the person cancelled (called exactly once). */
    static void askPassword(final Activity a, String archiveName, boolean wrong, final Consumer<String> answer) {
        final float dp = a.getResources().getDisplayMetrics().density;
        LinearLayout[] rows = new LinearLayout[1];
        final BottomSheetDialog d = Sheets.panel(a, "Password needed", archiveName, rows, true);
        LinearLayout root = rows[0];

        final TextInputLayout[] t1 = new TextInputLayout[1];
        final TextInputEditText p1 = field(a, root, "Password", t1);
        if (wrong) t1[0].setError("Wrong password, try again");
        p1.addTextChangedListener(new Watch() {
            @Override public void afterTextChanged(Editable e) { t1[0].setError(null); }
        });

        LinearLayout line = new LinearLayout(a);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setPadding((int) (18 * dp), (int) (14 * dp), (int) (18 * dp), (int) (6 * dp));
        final MaterialButton no = button(a, "Cancel", true);
        final MaterialButton go = button(a, "Extract", false);
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, (int) (54 * dp), 1f), l2 = new LinearLayout.LayoutParams(0, (int) (54 * dp), 1f);
        l1.setMarginEnd((int) (5 * dp)); l2.setMarginStart((int) (5 * dp));
        line.addView(no, l1); line.addView(go, l2);
        root.addView(line);

        final boolean[] answered = {false};
        final Runnable submit = () -> {
            String pw = String.valueOf(p1.getText());
            if (answered[0] || pw.isEmpty()) return;
            answered[0] = true;
            d.dismiss();
            answer.accept(pw);
        };
        go.setOnClickListener(x -> submit.run());
        p1.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        p1.setOnEditorActionListener((tv, ac, e) -> { submit.run(); return true; });
        no.setOnClickListener(x -> d.dismiss());

        showKeyboard(a, d, p1);
        Sheets.present(a, d);
        // swiped away, back button, tap outside: the same as Cancel (the extract waits for this answer)
        d.setOnDismissListener(x -> { if (!answered[0]) { answered[0] = true; answer.accept(null); } });
    }
}
