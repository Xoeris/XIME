package xime.ui.auth;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputConnectionWrapper;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import xime.ui.layout.BlurLayout;

import com.google.android.gms.auth.api.signin.GoogleSignIn;
import com.google.android.gms.auth.api.signin.GoogleSignInAccount;
import com.google.android.gms.auth.api.signin.GoogleSignInClient;
import com.google.android.gms.auth.api.signin.GoogleSignInOptions;
import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.tasks.Task;

import org.json.JSONObject;
import org.json.JSONArray;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Shared Xoeris Login / Guest / Signup flow for XIME apps. */
public class XoerisAuthActivity extends Activity {
    public static final String EXTRA_MAIN_ACTIVITY = "xime.auth.main_activity";
    public static final String EXTRA_APP_NAME = "xime.auth.app_name";
    public static final String EXTRA_PROVIDER = "xime.auth.provider";
    public static final String EXTRA_RESTART_ON_R = "xime.auth.restart_on_r";
    private static final String EXTRA_FORCE_AUTH = "xime.auth.force";
    public static final String PREFS = "xoeris_account";
    public static final String KEY_MODE = "account_mode";
    public static final String KEY_USERNAME = "user_username";
    public static final String KEY_EMAIL = "user_email";
    public static final String KEY_TOKEN = "xoeris_token";
    public static final String KEY_PROFILE_IMAGE = "profile_image_url";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    public static Intent gateIntent(Context context, Class<?> mainActivity, String appName) {
        return new Intent(context, XoerisAuthActivity.class)
                .putExtra(EXTRA_MAIN_ACTIVITY, mainActivity.getName())
                .putExtra(EXTRA_APP_NAME, appName);
    }

    public static Intent loginIntent(Context context, Class<?> mainActivity, String appName) {
        return gateIntent(context, mainActivity, appName).putExtra(EXTRA_FORCE_AUTH, true);
    }

    public static void clearAccess(Context context) {
        context.getSharedPreferences(PREFS, MODE_PRIVATE).edit().clear().apply();
    }

    public static boolean hasAccess(Context context) {
        String mode = context.getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_MODE, "");
        return "guest".equals(mode) || "account".equals(mode);
    }

    private LinearLayout form;
    private EditText identifier, password, username, email, otp;
    private TextView message;
    private TextView primaryAction;
    private TextView signupToggle;
    private boolean signup;
    private boolean waitingForOtp;
    private String pendingIdentifier, pendingPassword;
    private String appName;
    private boolean restartOnR;
    private GoogleSignInClient googleSignInClient;
    private static final int RC_GOOGLE_SIGN_IN = 9041;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        appName = getIntent().getStringExtra(EXTRA_APP_NAME);
        if (appName == null && getIntent().getData() != null) {
            appName = getIntent().getData().getQueryParameter("client");
        }
        if (appName == null) appName = getApplicationInfo().loadLabel(getPackageManager()).toString();
        restartOnR = getIntent().getBooleanExtra(EXTRA_RESTART_ON_R, false)
                || "mova".equalsIgnoreCase(appName);
        String mainActivity = getIntent().getStringExtra(EXTRA_MAIN_ACTIVITY);
        if (mainActivity != null) {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString("pending_main_activity", mainActivity).apply();
        }
        Uri launchData = getIntent().getData();
        boolean isHostedCallback = launchData != null && "xoeris-auth".equals(launchData.getScheme());
        if (hasAccess(this) && !getIntent().getBooleanExtra(EXTRA_FORCE_AUTH, false)
                && !isHostedCallback) { openMain(); return; }
        showForm();
        handleHostedCallback(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleHostedCallback(intent);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (restartOnR && event.getAction() == KeyEvent.ACTION_DOWN
                && event.getKeyCode() == KeyEvent.KEYCODE_R && event.getRepeatCount() == 0) {
            restartApp();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void restartApp() {
        Intent launchIntent = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (launchIntent == null) return;
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(launchIntent);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != RC_GOOGLE_SIGN_IN) return;
        try {
            Task<GoogleSignInAccount> task = GoogleSignIn.getSignedInAccountFromIntent(data);
            GoogleSignInAccount account = task.getResult(ApiException.class);
            String credential = account == null ? null : account.getIdToken();
            if (credential == null || credential.trim().isEmpty()) {
                if (message != null) message.setText("Google sign-in did not return an ID token.");
                return;
            }
            setBusy(true);
            final String fallbackEmail = account.getEmail() == null ? "" : account.getEmail();
            final String googlePhoto = account.getPhotoUrl() == null ? "" : account.getPhotoUrl().toString();
            IO.execute(() -> {
                try {
                    JSONObject payload = new JSONObject().put("credential", credential);
                    JSONObject result = postGoogleCredential(payload);
                    runOnUiThread(() -> {
                        setBusy(false);
                        saveAccount(result, fallbackEmail, googlePhoto, "google");
                        openMain();
                    });
                } catch (Exception e) {
                    fail(e.getMessage());
                }
            });
        } catch (ApiException e) {
            // 12501 is the normal user-cancel result; leave the login form ready.
            if (e.getStatusCode() != 12501 && message != null) {
                message.setText("Google sign-in failed (" + e.getStatusCode() + ").");
            }
        }
    }

    private void handleHostedCallback(Intent intent) {
        Uri data = intent == null ? null : intent.getData();
        if (data == null || !"xoeris-auth".equals(data.getScheme())) return;
        String token = data.getQueryParameter("token");
        if (token == null || token.trim().isEmpty()) {
            if (message != null) message.setText("Sign-in did not return an account token.");
            return;
        }
        String emailValue = "";
        String usernameValue = "";
        String profileImage = "";
        try {
            String[] jwtParts = token.split("\\.");
            if (jwtParts.length > 1) {
                byte[] payload = android.util.Base64.decode(jwtParts[1], android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
                JSONObject claims = new JSONObject(new String(payload, StandardCharsets.UTF_8));
                emailValue = claims.optString("email", "");
                usernameValue = claims.optString("username", claims.optString("preferred_username", ""));
                if (usernameValue.isEmpty()) usernameValue = claims.optString("display_name", claims.optString("name", ""));
                profileImage = findProfileImage(claims, 0);
            }
        } catch (Exception ignored) { }
        if (usernameValue.isEmpty()) usernameValue = emailValue.contains("@")
                ? emailValue.substring(0, emailValue.indexOf('@')) : "Account";
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_MODE, "account")
                .putString(KEY_USERNAME, usernameValue).putString(KEY_EMAIL, emailValue)
                .putString(KEY_TOKEN, token).putString(KEY_PROFILE_IMAGE, profileImage).apply();
        mirrorSession(usernameValue, emailValue, token, true, profileImage, "social");
        openMain();
    }

    private void showForm() {
        int bg = Color.rgb(12, 14, 20), card = Color.rgb(25, 28, 36), white = Color.WHITE;
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(bg);
        LinearLayout outer = new LinearLayout(this);
        outer.setGravity(Gravity.CENTER);
        outer.setPadding(dp(24), dp(30), dp(24), dp(30));
        scroll.addView(outer, new ScrollView.LayoutParams(-1, -1));
        BlurLayout cardBackdrop = new BlurLayout(this);
        cardBackdrop.setBlurType(BlurLayout.BlurType.GLASS);
        cardBackdrop.setThemeMode(BlurLayout.ThemeMode.AUTO);
        cardBackdrop.setBlurRadius(22f);
        cardBackdrop.setCornerRadius(dp(28));
        cardBackdrop.setGlassTint(Color.argb(196, Color.red(card), Color.green(card), Color.blue(card)));
        cardBackdrop.setShowBorder(true);
        cardBackdrop.setBlurRootView(getWindow().getDecorView());
        cardBackdrop.setExcludedLayers(cardBackdrop);
        outer.addView(cardBackdrop, new LinearLayout.LayoutParams(-1, -2));

        form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(24), dp(28), dp(24), dp(24));
        form.setBackgroundColor(Color.TRANSPARENT);
        cardBackdrop.addView(form, new ViewGroup.LayoutParams(-1, -2));

        TextView brand = label(appName, 14, 0xFFB7C2D8, true);
        brand.setLetterSpacing(.08f);
        form.addView(brand);
        TextView title = label("Welcome to " + appName, 27, white, true);
        LinearLayout.LayoutParams tp = params(-2, -2); tp.topMargin = dp(8); form.addView(title, tp);
        TextView subtitle = label("Sign in or create an account to continue.", 14, 0xFFB0B7C5, false);
        LinearLayout.LayoutParams sp = params(-2, -2); sp.topMargin = dp(8); form.addView(subtitle, sp);

        message = label("", 13, 0xFFFF8A80, false);
        LinearLayout.LayoutParams mp = params(-1, -2); mp.topMargin = dp(14); form.addView(message, mp);
        identifier = field("Username or email", false);
        password = field("Password", true);
        addField(identifier); addField(password);
        username = field("Username", false);
        email = field("Email", false);
        otp = field("Email verification code", false);

        int accent = 0xFFFFD600;
        int accentResource = getResources().getIdentifier("xoeris_accent", "color", getPackageName());
        if (accentResource != 0) {
            try {
                accent = getResources().getColor(accentResource, getTheme());
            } catch (Exception ignored) {
                // Keep XIME's yellow-gold default when the host has no accent override.
            }
        }
        primaryAction = action("Sign in", accent, 0xFF000000);
        primaryAction.setOnClickListener(v -> submit());
        form.addView(primaryAction, actionParams());
        signupToggle = action("Create account", 0xFF343A48, white);
        LinearLayout.LayoutParams cp = actionParams(); cp.topMargin = dp(10); form.addView(signupToggle, cp);
        signupToggle.setOnClickListener(v -> showSignupFields());
        if (supportsSocialSignIn()) {
            TextView divider = label("or continue with", 13, 0xFF9299A8, false);
            divider.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams dividerParams = params(-1, 32);
            dividerParams.topMargin = dp(8);
            form.addView(divider, dividerParams);
            LinearLayout google = socialAction("Continue with Google", "xoeris_auth_google", 0xFFE8EAF0, 0xFF202124);
            LinearLayout.LayoutParams gp = actionParams(); gp.topMargin = dp(0); form.addView(google, gp);
            google.setOnClickListener(v -> launchSocialSignIn("google"));
            LinearLayout github = socialAction("Continue with GitHub", "xoeris_auth_github", 0xFF24292E, white);
            LinearLayout.LayoutParams hp = actionParams(); hp.topMargin = dp(8); form.addView(github, hp);
            github.setOnClickListener(v -> launchSocialSignIn("github"));
        }
        TextView guest = label("Continue as Guest", 15, 0xFFE4E8F0, true);
        guest.setGravity(Gravity.CENTER); guest.setPadding(0, dp(20), 0, dp(8));
        form.addView(guest, params(-1, 52));
        guest.setOnClickListener(v -> {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_MODE, "guest")
                    .putString(KEY_USERNAME, "Guest").apply();
            mirrorSession("Guest", "", "", false);
            openMain();
        });
        setContentView(scroll);
    }

    private void showSignupFields() {
        signup = !signup;
        if (signup) addFieldBeforeActions(username, email);
        else { removeField(username); removeField(email); }
        identifier.setVisibility(signup ? View.GONE : View.VISIBLE);
        primaryAction.setText(signup ? "Create account" : "Sign in");
        signupToggle.setText(signup ? "Back to sign in" : "Create account");
    }

    private boolean supportsSocialSignIn() {
        return true;
    }

    private android.graphics.drawable.Drawable getDrawableByName(String name) {
        if ("xoeris_auth_google".equals(name)) {
            return getDrawableFromHostOrXime("ic_google_g", xime.R.drawable.xoeris_auth_google);
        }
        if ("xoeris_auth_github".equals(name)) {
            return getDrawableFromHostOrXime("ic_github", xime.R.drawable.xoeris_auth_github);
        }
        return null;
    }

    private android.graphics.drawable.Drawable getDrawableFromHostOrXime(String hostName, int fallbackId) {
        int hostId = getResources().getIdentifier(hostName, "drawable", getPackageName());
        return getDrawable(hostId != 0 ? hostId : fallbackId);
    }

    private LinearLayout socialAction(String text, String iconName, int bg, int fg) {
        LinearLayout button = new LinearLayout(this);
        button.setOrientation(LinearLayout.HORIZONTAL);
        button.setGravity(Gravity.CENTER);
        button.setBackground(round(bg, dp(15)));
        button.setClickable(true);
        button.setFocusable(true);

        android.widget.ImageView icon = new android.widget.ImageView(this);
        icon.setImageDrawable(getDrawableByName(iconName));
        // params() converts dp values itself; passing already converted pixels makes
        // the provider logos grow by the display density a second time.
        LinearLayout.LayoutParams iconParams = params(24, 24);
        iconParams.rightMargin = dp(10);
        button.addView(icon, iconParams);

        TextView title = label(text, 15, fg, true);
        button.addView(title, params(-2, -2));
        return button;
    }

    private void launchSocialSignIn(String provider) {
        if ("google".equals(provider)) {
            launchNativeGoogleSignIn();
        } else {
            launchHostedProvider(provider);
        }
    }

    private void launchNativeGoogleSignIn() {
        int idResource = getResources().getIdentifier(
                "google_web_client_id", "string", getPackageName());
        String webClientId = idResource == 0 ? "" : getString(idResource).trim();
        if (webClientId.isEmpty() || webClientId.contains("YOUR_GOOGLE")) {
            if (message != null) message.setText("Google sign-in is not configured for this app.");
            return;
        }
        try {
            GoogleSignInOptions options = new GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                    .requestIdToken(webClientId)
                    .requestEmail()
                    .build();
            googleSignInClient = GoogleSignIn.getClient(this, options);
            startActivityForResult(googleSignInClient.getSignInIntent(), RC_GOOGLE_SIGN_IN);
        } catch (Exception e) {
            if (message != null) message.setText("Unable to start Google sign-in.");
        }
    }

    private JSONObject postGoogleCredential(JSONObject body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(
                "https://api.xoeris.com/api/database1/google-login").openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        try (OutputStream out = c.getOutputStream()) {
            out.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        int status = c.getResponseCode();
        InputStream stream = status >= 200 && status < 300 ? c.getInputStream() : c.getErrorStream();
        StringBuilder responseText = new StringBuilder();
        if (stream != null) {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) responseText.append(line);
            }
        }
        c.disconnect();
        JSONObject response = new JSONObject(responseText.toString());
        if (status < 200 || status >= 300) {
            throw new Exception(response.optString("error", "Google login failed (" + status + ")"));
        }
        return response;
    }

    private void launchHostedProvider(String provider) {
        try {
            String client = appName == null ? "xoeris" : appName.toLowerCase(java.util.Locale.ROOT)
                    .replaceAll("[^a-z0-9_-]", "");
            String redirect = "xoeris-auth://callback";
            Uri authUri = Uri.parse("https://auth.xoeris.com")
                    .buildUpon().appendQueryParameter("client", client)
                    .appendQueryParameter("provider", provider)
                    .appendQueryParameter("redirect_uri", redirect).build();
            startActivity(new Intent(Intent.ACTION_VIEW, authUri));
        } catch (Exception e) {
            if (message != null) message.setText("Unable to start "
                    + ("google".equals(provider) ? "Google" : "GitHub") + " sign-in.");
        }
    }

    private void addFieldBeforeActions(EditText... fields) {
        int insert = actionInsertIndex();
        for (EditText field : fields) { form.addView(field, insert++); }
    }

    private int actionInsertIndex() {
        int index = primaryAction == null ? -1 : form.indexOfChild(primaryAction);
        return index >= 0 ? index : Math.max(0, form.getChildCount() - 3);
    }

    private void removeField(View view) { if (view.getParent() == form) form.removeView(view); }
    private void addField(EditText view) { LinearLayout.LayoutParams p = params(-1, 54); p.topMargin = dp(10); form.addView(view, p); }
    private EditText field(String hint, boolean secret) {
        EditText e = new EditText(this) {
            @Override public InputConnection onCreateInputConnection(EditorInfo outAttrs) {
                InputConnection target = super.onCreateInputConnection(outAttrs);
                if (!restartOnR || target == null) return target;
                return new InputConnectionWrapper(target, false) {
                    @Override public boolean commitText(CharSequence text, int newCursorPosition) {
                        if (text != null && ("r".contentEquals(text) || "R".contentEquals(text))) {
                            restartApp();
                            return true;
                        }
                        return super.commitText(text, newCursorPosition);
                    }
                };
            }
        };
        e.setSingleLine(true); e.setTextColor(Color.WHITE); e.setHintTextColor(0xFF9299A8);
        e.setHint(hint); e.setTextSize(15); e.setPadding(dp(15), 0, dp(15), 0); e.setBackground(round(0xFF171A22, dp(15)));
        e.setInputType(secret ? 129 : hint.equals("Email") ? 33 : 1); return e;
    }

    private void submit() {
        String id = signup ? email.getText().toString().trim() : identifier.getText().toString().trim();
        String pass = password.getText().toString();
        if (waitingForOtp) { verifyOtp(); return; }
        if (id.isEmpty() || pass.isEmpty() || (signup && username.getText().toString().trim().isEmpty())) {
            message.setText("Complete the fields to continue."); return;
        }
        pendingIdentifier = id; pendingPassword = pass;
        setBusy(true);
        IO.execute(() -> {
            try {
                JSONObject payload = new JSONObject().put("identifier", id).put("password", pass)
                        .put("device_id", Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID));
                if (signup) payload.put("mode", "signup").put("email", id).put("username", username.getText().toString().trim());
                JSONObject result = post(payload);
                runOnUiThread(() -> {
                    setBusy(false);
                    if (result.optBoolean("require_otp")) {
                        waitingForOtp = true; addOtpField();
                        message.setText("Enter the verification code sent to " + result.optString("email", id));
                        return;
                    }
                    saveAccount(result, id); openMain();
                });
            } catch (Exception e) { fail(e.getMessage()); }
        });
    }

    private void addOtpField() {
        if (otp.getParent() == null) {
            int actionIndex = actionInsertIndex();
            LinearLayout.LayoutParams p = params(-1, 54); p.topMargin = dp(10); form.addView(otp, actionIndex, p);
        }
        primaryAction.setText("Verify and sign in");
    }

    private void verifyOtp() {
        String code = otp.getText().toString().trim(); if (code.isEmpty()) { message.setText("Enter the verification code."); return; }
        setBusy(true);
        IO.execute(() -> {
            try {
                JSONObject payload = new JSONObject().put("identifier", pendingIdentifier).put("password", pendingPassword)
                        .put("otp", code).put("device_id", Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID));
                JSONObject result = post(payload);
                runOnUiThread(() -> { setBusy(false); saveAccount(result, pendingIdentifier); openMain(); });
            } catch (Exception e) { fail(e.getMessage()); }
        });
    }

    private JSONObject post(JSONObject body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("https://api.xoeris.com/api/database1/login").openConnection();
        c.setRequestMethod("POST"); c.setConnectTimeout(15000); c.setReadTimeout(20000); c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        try (OutputStream out = c.getOutputStream()) { out.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
        int status = c.getResponseCode(); InputStream stream = status >= 200 && status < 300 ? c.getInputStream() : c.getErrorStream();
        StringBuilder text = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line; while ((line = reader.readLine()) != null) text.append(line);
        }
        JSONObject response = new JSONObject(text.toString());
        if (status < 200 || status >= 300) throw new Exception(response.optString("error", "Sign in failed (" + status + ")"));
        return response;
    }

    private void saveAccount(JSONObject result, String fallback) {
        saveAccount(result, fallback, "", "password");
    }

    private void saveAccount(JSONObject result, String fallback, String fallbackImage, String loginMethod) {
        JSONObject user = result.optJSONObject("user");
        String name = result.optString("username", user == null ? "" : user.optString("username", ""));
        if (name.isEmpty()) name = fallback.contains("@") ? fallback.substring(0, fallback.indexOf('@')) : fallback;
        String emailValue = result.optString("email", user == null ? fallback : user.optString("email", fallback));
        String profileImage = findProfileImage(result, 0);
        if (profileImage.isEmpty()) profileImage = findProfileImage(user, 0);
        if (profileImage.isEmpty() && isHttpUrl(fallbackImage)) profileImage = fallbackImage;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_MODE, "account")
                .putString(KEY_USERNAME, name).putString(KEY_EMAIL, emailValue)
                .putString(KEY_TOKEN, result.optString("token", ""))
                .putString(KEY_PROFILE_IMAGE, profileImage).apply();
        mirrorSession(name, emailValue, result.optString("token", ""), true, profileImage, loginMethod);
    }

    private void mirrorSession(String username, String email, String token, boolean loggedIn) {
        mirrorSession(username, email, token, loggedIn, "", loggedIn ? "password" : "guest");
    }

    private void mirrorSession(String username, String email, String token, boolean loggedIn,
                               String profileImage, String loginMethod) {
        String prefsName;
        if ("musify".equalsIgnoreCase(appName)) prefsName = "musify_prefs";
        else if ("apex".equalsIgnoreCase(appName)) prefsName = "apex_prefs";
        else if ("mova".equalsIgnoreCase(appName)) prefsName = "mova_prefs";
        else return;

        SharedPreferences.Editor editor = getSharedPreferences(prefsName, MODE_PRIVATE).edit()
                .putBoolean("is_logged_in", loggedIn)
                .putString("user_username", username)
                .putString("user_display_name", username)
                .putString("user_email", email)
                .putString("login_method", loggedIn ? loginMethod : "guest")
                .putString("profile_image_url", profileImage == null ? "" : profileImage);
        if ("musify".equalsIgnoreCase(appName)) editor.putBoolean("is_guest", !loggedIn);
        if (loggedIn && token != null && !token.isEmpty()) editor.putString(KEY_TOKEN, token);
        editor.apply();
    }

    private static boolean isHttpUrl(String value) {
        return value != null && (value.startsWith("https://") || value.startsWith("http://"));
    }

    private static String findProfileImage(Object value, int depth) {
        if (value == null || depth > 6) return "";
        if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            String[] imageKeys = {"avatar_url", "avatarUrl", "avatar", "picture", "photo_url",
                    "photoUrl", "photo", "profile_image_url", "profileImageUrl", "profile_image",
                    "profile_picture", "profilePicture", "image_url", "imageUrl"};
            for (String key : imageKeys) {
                Object candidate = object.opt(key);
                if (candidate instanceof String && isHttpUrl((String) candidate)) return (String) candidate;
            }
            JSONArray names = object.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String nested = findProfileImage(object.opt(names.optString(i)), depth + 1);
                    if (!nested.isEmpty()) return nested;
                }
            }
        } else if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            for (int i = 0; i < array.length(); i++) {
                String nested = findProfileImage(array.opt(i), depth + 1);
                if (!nested.isEmpty()) return nested;
            }
        }
        return "";
    }

    private void fail(String error) { runOnUiThread(() -> { setBusy(false); message.setText(error == null ? "Unable to connect. Try again." : error); }); }
    private void setBusy(boolean busy) { for (int i = 0; i < form.getChildCount(); i++) form.getChildAt(i).setEnabled(!busy); if (busy) message.setText("Please wait…"); }
    private void openMain() {
        String name = getIntent().getStringExtra(EXTRA_MAIN_ACTIVITY);
        if (name == null) name = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getString("pending_main_activity", null);
        if (name == null) { finish(); return; }
        try {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove("pending_main_activity").apply();
            Intent i = new Intent(this, Class.forName(name));
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        }
        catch (Exception e) { Toast.makeText(this, "Unable to open app: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
        finish();
    }

    private TextView label(String text, int size, int color, boolean bold) { TextView t = new TextView(this); t.setText(text); t.setTextSize(size); t.setTextColor(color); if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD); return t; }
    private TextView action(String text, int bg, int fg) { TextView t = label(text, 15, fg, true); t.setGravity(Gravity.CENTER); t.setBackground(round(bg, dp(15))); return t; }
    private LinearLayout.LayoutParams actionParams() { LinearLayout.LayoutParams p = params(-1, 54); p.topMargin = dp(18); return p; }
    private LinearLayout.LayoutParams params(int w, int h) { return new LinearLayout.LayoutParams(w < 0 ? w : dp(w), h < 0 ? h : dp(h)); }
    private int dp(float value) { return (int) (value * getResources().getDisplayMetrics().density + .5f); }
    private android.graphics.drawable.GradientDrawable round(int color, float radius) { android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable(); d.setColor(color); d.setCornerRadius(radius); return d; }
}
