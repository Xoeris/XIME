package xime.ui.security;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.SystemClock;
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.security.MessageDigest;
import java.security.SecureRandom;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

import xime.R;

/**
 * Asks for the app's password, PIN or biometrics before a guarded setting changes.
 * The first use creates the lock. Finishes with RESULT_OK once the person is verified.
 */
public class XoerisLockActivity extends Activity {
    public static final String EXTRA_TITLE = "xime.lock.title";

    private static final String PREFS = "xoeris_lock";
    private static final String PASSWORD = "password", PIN4 = "pin4", PIN6 = "pin6";
    private static final int ACCENT = 0xFF4C8DFF;

    private static int failures;
    private static long blockedUntil;

    private final CancellationSignal cancel = new CancellationSignal();
    private String title;

    private interface Entry {
        void entered(String secret);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        title = getIntent().getStringExtra(EXTRA_TITLE);
        if (title == null) title = "Locked";
        if (prefs().contains("hash")) unlock();
        else chooseType();
    }

    @Override
    protected void onDestroy() {
        cancel.cancel();
        super.onDestroy();
    }

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private void chooseType() {
        LinearLayout column = column("Protect this setting", "Choose how to lock it");
        String[] names = {"Password", "4-digit PIN", "6-digit PIN"};
        String[] types = {PASSWORD, PIN4, PIN6};
        for (int i = 0; i < names.length; i++) {
            String type = types[i];
            column.addView(wide(names[i], 0xFF2C2C2E, v -> create(type)));
        }
    }

    private void create(String type) {
        ask(type, "Set your " + label(type), "Forgetting it locks this setting.", first ->
                ask(type, "Confirm your " + label(type), "Enter it once more", second -> {
                    if (!first.equals(second)) {
                        toast("They do not match");
                        create(type);
                        return;
                    }
                    byte[] salt = new byte[16];
                    new SecureRandom().nextBytes(salt);
                    prefs().edit().putString("type", type)
                            .putString("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
                            .putString("hash", hash(second, salt)).apply();
                    offerBiometric();
                }));
    }

    private void unlock() {
        String type = prefs().getString("type", PASSWORD);
        ask(type, title, "Enter your " + label(type), secret -> {
            long wait = blockedUntil - SystemClock.elapsedRealtime();
            byte[] salt = Base64.decode(prefs().getString("salt", ""), Base64.NO_WRAP);
            if (wait > 0) {
                toast("Try again in " + (wait / 1000 + 1) + " seconds");
                unlock();
            } else if (MessageDigest.isEqual(hash(secret, salt).getBytes(), prefs().getString("hash", "").getBytes())) {
                failures = 0;
                verified();
            } else {
                if (++failures >= 5) blockedUntil = SystemClock.elapsedRealtime() + 30_000;
                toast("Wrong " + label(type));
                unlock();
            }
        });
        if (prefs().getBoolean("biometric", false)) getWindow().getDecorView().post(this::biometric);
    }

    private void verified() {
        setResult(RESULT_OK);
        finish();
    }

    private void offerBiometric() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            verified();
            return;
        }
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Fingerprint or face unlock")
                .setMessage("Also unlock with the biometrics enrolled on this phone?")
                .setCancelable(false)
                .setPositiveButton("Enable", (d, w) -> {
                    prefs().edit().putBoolean("biometric", true).apply();
                    verified();
                })
                .setNegativeButton("Not now", (d, w) -> verified())
                .show();
    }

    private void biometric() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || isFinishing()) return;
        String type = prefs().getString("type", PASSWORD);
        new BiometricPrompt.Builder(this)
                .setTitle(title)
                .setNegativeButton("Use " + label(type), getMainExecutor(), (d, w) -> {
                })
                .build()
                .authenticate(cancel, getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                    @Override
                    public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                        verified();
                    }
                });
    }

    private void ask(String type, String heading, String detail, Entry done) {
        LinearLayout column = column(heading, detail);
        if (PASSWORD.equals(type)) {
            EditText input = new EditText(this);
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            input.setTextColor(Color.WHITE);
            input.setHint("Password");
            input.setHintTextColor(0xFF9A9AA5);
            input.setGravity(Gravity.CENTER);
            column.addView(input, new LinearLayout.LayoutParams(dp(260), -2));
            column.addView(wide("OK", ACCENT, v -> {
                if (input.length() < 4) toast("At least 4 characters");
                else done.entered(input.getText().toString());
            }));
            return;
        }
        int length = PIN4.equals(type) ? 4 : 6;
        LinearLayout dots = new LinearLayout(this);
        dots.setGravity(Gravity.CENTER);
        dots.setPadding(0, dp(8), 0, dp(20));
        for (int i = 0; i < length; i++) {
            ImageView dot = new ImageView(this);
            dot.setImageResource(R.drawable.xoeris_guard_pin_dot_empty);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(18), dp(18));
            size.setMargins(dp(8), 0, dp(8), 0);
            dots.addView(dot, size);
        }
        column.addView(dots);
        StringBuilder pin = new StringBuilder();
        GridLayout pad = new GridLayout(this);
        pad.setColumnCount(3);
        for (String key : new String[]{"1", "2", "3", "4", "5", "6", "7", "8", "9", "", "0", "delete"}) {
            View cell;
            if (key.equals("delete")) {
                ImageView icon = new ImageView(this);
                icon.setImageResource(R.drawable.xoeris_guard_backspace);
                icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                icon.setPadding(dp(20), dp(20), dp(20), dp(20));
                icon.setContentDescription("Delete");
                cell = icon;
            } else {
                TextView digit = text(key, 26, Color.WHITE);
                digit.setPadding(0, 0, 0, 0);
                cell = digit;
            }
            if (key.isEmpty()) cell.setVisibility(View.INVISIBLE);
            else cell.setBackground(round(0xFF1C1C1E, 36));
            cell.setOnClickListener(v -> {
                if (key.equals("delete")) {
                    if (pin.length() > 0) pin.setLength(pin.length() - 1);
                } else if (pin.length() < length) {
                    pin.append(key);
                }
                for (int i = 0; i < length; i++) {
                    ((ImageView) dots.getChildAt(i)).setImageResource(i < pin.length()
                            ? R.drawable.xoeris_guard_pin_dot : R.drawable.xoeris_guard_pin_dot_empty);
                }
                if (pin.length() == length) {
                    String entered = pin.toString();
                    pin.setLength(0);
                    dots.postDelayed(() -> done.entered(entered), 120);
                }
            });
            GridLayout.LayoutParams params = new GridLayout.LayoutParams();
            params.width = dp(72);
            params.height = dp(72);
            params.setMargins(dp(8), dp(6), dp(8), dp(6));
            pad.addView(cell, params);
        }
        column.addView(pad);
        if (prefs().getBoolean("biometric", false)) {
            ImageView print = new ImageView(this);
            print.setImageResource(R.drawable.xoeris_guard_fingerprint);
            print.setColorFilter(ACCENT);
            print.setContentDescription("Use fingerprint or face");
            print.setOnClickListener(v -> biometric());
            column.addView(print, new LinearLayout.LayoutParams(dp(56), dp(56)));
        }
    }

    private LinearLayout column(String heading, String detail) {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER);
        column.setBackgroundColor(0xFF0F0F0F);
        ImageView lock = new ImageView(this);
        lock.setImageResource(R.drawable.xoeris_guard_lock);
        column.addView(lock, new LinearLayout.LayoutParams(dp(48), dp(48)));
        column.addView(text(heading, 24, Color.WHITE));
        column.addView(text(detail, 14, 0xFF9A9AA5));
        setContentView(column);
        return column;
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(24), dp(6), dp(24), dp(6));
        return view;
    }

    private View wide(String label, int color, View.OnClickListener click) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextColor(Color.WHITE);
        button.setAllCaps(false);
        button.setBackground(round(color, 26));
        button.setOnClickListener(click);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(260), dp(52));
        params.topMargin = dp(12);
        button.setLayoutParams(params);
        return button;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private static String label(String type) {
        return PASSWORD.equals(type) ? "password" : "PIN";
    }

    private static String hash(String secret, byte[] salt) {
        try {
            byte[] out = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
                    .generateSecret(new PBEKeySpec(secret.toCharArray(), salt, 100_000, 256)).getEncoded();
            return Base64.encodeToString(out, Base64.NO_WRAP);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
