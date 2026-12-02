package xime.tools.files;

import java.io.File;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.EditText;
import android.text.InputType;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import androidx.core.widget.NestedScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;

import xime.tools.R;
import xime.ui.dialog.BlurPopup;

/** An APK file: what it is, and everything that can be done with it, one button each. */
public class ApkActivity extends FileScreen {
    private PackageInfo info;
    private LinearLayout column;
    /** The button last tapped, which the next screen grows from. */
    private View tapped;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (file == null) return;
        int flags = PackageManager.GET_PERMISSIONS
                | (Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : 0);
        info = getPackageManager().getPackageArchiveInfo(file.getAbsolutePath(), flags);
        if (info != null && info.applicationInfo != null) {
            // The label and icon loaders need to know where the package's resources are.
            info.applicationInfo.sourceDir = file.getAbsolutePath();
            info.applicationInfo.publicSourceDir = file.getAbsolutePath();
        } else {
            info = null;
        }
        column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(16), 0, dp(16), dp(16));
        NestedScrollView scroll = new NestedScrollView(this);
        scroll.setClipToPadding(false);
        scroll.addView(column);
        addBouncing(scroll);
    }

    /** Rebuilt on return, since installing or uninstalling changes which buttons apply. */
    @Override
    protected void onResume() {
        super.onResume();
        if (column == null) return;
        column.removeAllViews();
        addSummary();
        boolean readable = info != null;
        PackageInfo installed = installed();
        boolean launchable = installed != null
                && getPackageManager().getLaunchIntentForPackage(info.packageName) != null;
        row(button("Install APK", R.drawable.xime_file_install, true, this::install),
                button("Install as root", R.drawable.xime_file_root, true, this::confirmRootInstall));
        row(button("Modify APK", R.drawable.xime_file_edit, true, this::modify),
                button("View as archive", R.drawable.xime_file_browse, true, this::browse));
        row(button("Detailed information", R.drawable.xime_file_info, true, this::details),
                button("Share", R.drawable.xime_file_share, true, this::share));
        row(button("Open app", R.drawable.xime_file_open, launchable, this::openInstalled),
                button("App info", R.drawable.xime_file_tools, installed != null, this::appSettings));
        row(button("Copy package name", R.drawable.xime_file_copy, readable, this::copyPackageName),
                button("Uninstall", R.drawable.xime_file_delete, installed != null, this::uninstall));
        addRebuildTools(readable);
    }

    private void addSummary() {
        ImageView icon = new ImageView(this);
        if (info != null) {
            icon.setImageDrawable(info.applicationInfo.loadIcon(getPackageManager()));
        } else {
            icon.setImageResource(R.drawable.xime_file_install);
        }
        icon.setContentDescription("App icon");
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(72), dp(72));
        iconParams.gravity = Gravity.CENTER_HORIZONTAL;
        column.addView(icon, iconParams);
        text(info != null ? String.valueOf(info.applicationInfo.loadLabel(getPackageManager())) : file.getName(),
                20, 0xFFF0F0F5);
        String summary;
        if (info == null) {
            summary = "Android cannot read this APK. It may be incomplete, damaged, or one part of a split package.\n"
                    + formatSize(file.length());
        } else {
            PackageInfo installed = installed();
            summary = info.packageName + "\nVersion " + info.versionName + " (" + versionCode(info) + ")  •  "
                    + formatSize(file.length()) + "\n"
                    + (installed == null ? "Not installed" : "Installed: " + installed.versionName);
        }
        text(summary, 13, 0xB3F0F0F5);
    }

    private void text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER_HORIZONTAL);
        view.setTextIsSelectable(true);
        view.setPadding(0, dp(8), 0, dp(4));
        column.addView(view, new LinearLayout.LayoutParams(-1, -2));
    }

    private View button(String label, int icon, boolean enabled, Runnable action) {
        TextView button = new TextView(this);
        button.setText(label);
        button.setTextSize(13);
        button.setTextColor(0xFFF0F0F5);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(8), dp(14), dp(8), dp(12));
        button.setCompoundDrawablesWithIntrinsicBounds(0, icon, 0, 0);
        button.setCompoundDrawablePadding(dp(8));
        android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
        shape.setColor(0x14FFFFFF);
        shape.setStroke(dp(1), 0x1FFFFFFF);
        shape.setCornerRadius(dp(18));
        button.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x33FFFFFF), shape, null));
        button.setEnabled(enabled);
        button.setClickable(enabled);
        button.setFocusable(enabled);
        button.setAlpha(enabled ? 1f : 0.35f);
        button.setOnClickListener(enabled ? v -> {
            tapped = v;
            action.run();
        } : null);
        return button;
    }

    private void row(View first, View second) {
        LinearLayout row = new LinearLayout(this);
        row.setBaselineAligned(false);
        for (View view : new View[]{first, second}) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, 1f);
            params.setMargins(dp(5), dp(5), dp(5), dp(5));
            row.addView(view, params);
        }
        column.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private PackageInfo installed() {
        if (info == null) return null;
        try {
            return getPackageManager().getPackageInfo(info.packageName, 0);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    private static long versionCode(PackageInfo p) {
        return Build.VERSION.SDK_INT >= 28 ? p.getLongVersionCode() : p.versionCode;
    }

    /** The tools that write a new APK beside this one. */
    private void addRebuildTools(boolean readable) {
        text("Make a changed copy", 15, 0xFFF0F0F5);
        text("The original stays. Copies are signed with this app's own key, so they cannot update an app signed "
                + "with another key.", 13, 0xFF9A9AA5);
        row(button("Sign and align", R.drawable.xime_file_test, readable,
                        () -> rebuild("signed", null)),
                button("Clone with new package", R.drawable.xime_file_copy, readable, this::askCloneName));
        row(button("Shorten resource paths", R.drawable.xime_file_quick, readable,
                        () -> rebuild("minified", (in, out) -> ApkTools.shortenResourcePaths(in, out)
                                + " resource files renamed.")),
                button("Replace text in XML", R.drawable.xime_file_edit, readable, this::askReplacement));
        row(button("Redivide DEX", R.drawable.xime_file_extract, readable, this::askDexSize),
                button("Restore resource paths", R.drawable.xime_file_quick, readable,
                        () -> rebuild("restored", (in, out) -> ApkTools.restoreResourcePaths(in, out)
                                + " resource files restored.")));
        row(button("Data multiplexing", R.drawable.xime_file_quick, readable,
                        () -> rebuild("multiplexed", (in, out) -> ApkTools.multiplexResources(in, out)
                                + " duplicate resource files merged.")),
                button("Translate XML", R.drawable.xime_file_edit, readable, this::askTranslateXml));
        row(button("DEX anti-confusion", R.drawable.xime_file_tools, readable,
                        () -> rebuild("deobf", (in, out) -> ApkTools.deobfuscateDex(in, out)
                                + " DEX identifiers/sources cleaned.")),
                button("Decrypt DEX strings", R.drawable.xime_file_tools, readable,
                        () -> rebuild("decrypted", (in, out) -> ApkTools.decryptDexStrings(in, out)
                                + " encrypted strings decrypted.")));
        row(button("Inject document provider", R.drawable.xime_file_browse, readable,
                        () -> rebuild("docprovider", (in, out) -> {
                            ApkTools.injectDocumentsProvider(in, out);
                            return "Injected AppDataDocumentsProvider (" + info.packageName + ".xime.files).";
                        })),
                button("Inject method logs", R.drawable.xime_file_info, readable, this::askLogPrefix));
    }

    private void askTranslateXml() {
        EditText lang = input("id", "Target language code (e.g. id, es, ja, zh-CN)");
        ask("Translate XML strings", lang, () -> {
            String target = lang.getText().toString().trim();
            if (target.isEmpty()) {
                showText("Translate XML", "Enter a target language code.");
                return;
            }
            java.util.Map<String, String> cache = new java.util.HashMap<>();
            rebuild("translated-" + target, (in, out) -> ApkTools.translateXmlStrings(in, out, text -> {
                String cached = cache.get(text);
                if (cached != null) return cached;
                String translated = translateViaWeb(text, target);
                cache.put(text, translated);
                return translated;
            }) + " strings translated.");
        });
    }

    private static String translateViaWeb(String text, String targetLang) throws IOException {
        String encoded = java.net.URLEncoder.encode(text, "UTF-8");
        java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(
                "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl="
                        + java.net.URLEncoder.encode(targetLang, "UTF-8") + "&dt=t&q=" + encoded).openConnection();
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(5000);
        try (InputStream is = conn.getInputStream()) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = is.read(buf)) != -1; ) baos.write(buf, 0, n);
            String json = baos.toString("UTF-8");
            org.json.JSONArray root = new org.json.JSONArray(json);
            org.json.JSONArray segments = root.getJSONArray(0);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < segments.length(); i++) {
                sb.append(segments.getJSONArray(i).getString(0));
            }
            return sb.toString();
        } catch (org.json.JSONException e) {
            return text;
        } finally {
            conn.disconnect();
        }
    }

    private void askLogPrefix() {
        EditText prefix = input(info != null ? info.packageName : "", "Class/package prefix to log");
        ask("Inject method logs", prefix, () -> {
            String p = prefix.getText().toString().trim();
            rebuild("logged", (in, out) -> ApkTools.injectMethodLogs(in, out, p) + " methods instrumented.");
        });
    }

    private interface Change {
        String apply(File in, File out) throws Exception;
    }

    private void rebuild(String suffix, Change change) {
        String name = file.getName().replaceAll("(?i)\\.apk$", "");
        File target = FileTools.freeName(new File(file.getParentFile(), name + "-" + suffix + ".apk"));
        runBusy("Building APK", progress -> {
            File unsigned = File.createTempFile("unsigned", ".apk", getCacheDir());
            boolean done = false;
            try {
                String message = "";
                if (change != null) message = change.apply(file, unsigned) + "\n\n";
                ApkKeys.sign(change != null ? unsigned : file, target);
                done = true;
                return message + "Saved as\n" + target;
            } catch (OutOfMemoryError e) {
                throw new java.io.IOException("This APK is too large for the memory this app may use");
            } finally {
                unsigned.delete();
                if (!done) target.delete();
            }
        }, message -> showText("Done", message), this::showError);
    }

    private void askCloneName() {
        EditText name = input(info.packageName + ".clone", "New package name");
        ask("Clone APK", name, () -> {
            String value = name.getText().toString().trim();
            if (!ApkTools.isPackageName(value) || value.equals(info.packageName)) {
                showText("Clone APK", "Enter a different package name, such as com.example.copy.");
                return;
            }
            rebuild("clone", (in, out) -> {
                ApkTools.changePackage(in, out, value);
                return "Package renamed to " + value + ". Apps that check their own name or signature may not run.";
            });
        });
    }

    private void askReplacement() {
        EditText find = input("", "Text to find");
        EditText replacement = input("", "Replace with");
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.addView(find);
        form.addView(replacement);
        ask("Replace text in XML", form, () -> rebuild("edited", (in, out) -> ApkTools.replaceInXml(in, out,
                find.getText().toString(), replacement.getText().toString()) + " strings changed."));
    }

    private void askDexSize() {
        EditText size = input("0", "Classes per DEX file (0 = as few files as possible)");
        size.setInputType(InputType.TYPE_CLASS_NUMBER);
        ask("Redivide DEX", size, () -> {
            int classes;
            try {
                classes = Integer.parseInt(size.getText().toString().trim());
            } catch (NumberFormatException e) {
                classes = -1;
            }
            if (classes != 0 && classes < 100) {
                showText("Redivide DEX", "Enter 0, or 100 classes or more.");
                return;
            }
            int perFile = classes;
            rebuild("redex", (in, out) -> ApkTools.redivideDex(in, out, perFile) + " DEX files written.");
        });
    }

    private EditText input(String value, String hint) {
        EditText field = new EditText(this);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setText(value);
        field.setHint(hint);
        return field;
    }

    private void ask(String title, View form, Runnable ok) {
        FrameLayout padded = new FrameLayout(this);
        padded.setPadding(dp(24), 0, dp(24), 0);
        padded.addView(form);
        BlurPopup.show(new AlertDialog.Builder(this).setTitle(title).setView(padded)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d, w) -> ok.run()).create());
    }

    private void install() {
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(this, "Allow this app to install apps, then tap Install again", Toast.LENGTH_LONG).show();
            start(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
            return;
        }
        // The system installer shows what will be installed and asks before doing it.
        start(new Intent(Intent.ACTION_VIEW)
                .setDataAndType(XimeFiles.uriFor(this, file), "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    /** A root install shows no system prompt, so it asks here first. */
    private void confirmRootInstall() {
        BlurPopup.show(new AlertDialog.Builder(this).setTitle("Install as root")
                .setMessage("Install " + (info != null ? info.packageName : file.getName())
                        + " with root access, without Android's install prompt?")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Install", (d, w) -> runBusy("Installing as root", progress -> rootInstall(),
                        message -> {
                            showText("Install as root", message);
                            onResume();
                        }, this::showError))
                .create());
    }

    /** The file is piped in, so its name never reaches the shell. */
    private String rootInstall() throws InterruptedException {
        Process process;
        try {
            process = new ProcessBuilder("su", "-c", "pm install -r -S " + file.length())
                    .redirectErrorStream(true).start();
        } catch (IOException e) {
            return "Root is not available on this device.";
        }
        try {
            try (InputStream in = new FileInputStream(file); OutputStream out = process.getOutputStream()) {
                byte[] buffer = new byte[64 * 1024];
                for (int n; (n = in.read(buffer)) != -1; ) out.write(buffer, 0, n);
            } catch (IOException ignored) {
                // The shell closed early; its message below says why.
            }
            ByteArrayOutputStream said = new ByteArrayOutputStream();
            try (InputStream in = process.getInputStream()) {
                byte[] buffer = new byte[4096];
                for (int n; (n = in.read(buffer)) != -1; ) said.write(buffer, 0, n);
            } catch (IOException ignored) {
            }
            int code = process.waitFor();
            String message = said.toString().trim();
            if (code == 0 && message.contains("Success")) return "Installed.";
            return "Not installed (exit " + code + ")." + (message.isEmpty() ? "" : "\n\n" + message);
        } finally {
            process.destroy();
        }
    }

    private void modify() {
        String tools = getIntent().getStringExtra(XimeFiles.EXTRA_APK_TOOLS);
        if (tools != null) {
            XimeFiles.start(this, new Intent().setClassName(this, tools)
                    .putExtra(XimeFiles.EXTRA_FILE_PATH, file.getAbsolutePath()), tapped);
            return;
        }
        Intent apex = getPackageManager().getLaunchIntentForPackage("com.xoeris.android.app.apex");
        AlertDialog.Builder popup = new AlertDialog.Builder(this).setTitle("Modify APK")
                .setMessage("Decompiling, rebuilding and signing APKs is part of APEX."
                        + (apex == null ? " APEX is not installed." : " Open APEX, then pick this APK there."))
                .setNegativeButton(android.R.string.cancel, null);
        if (apex != null) popup.setPositiveButton("Open APEX", (d, w) -> start(apex));
        BlurPopup.show(popup.create());
    }

    private void browse() {
        XimeFiles.start(this, new Intent(this, ArchiveActivity.class)
                .putExtra(XimeFiles.EXTRA_FILE_PATH, file.getAbsolutePath()), tapped);
    }

    private void details() {
        StringBuilder text = new StringBuilder("Location: ").append(file.getAbsolutePath())
                .append("\nFile size: ").append(formatSize(file.length()))
                .append("\nModified: ").append(java.text.DateFormat.getDateTimeInstance().format(file.lastModified()));
        if (info != null) {
            ApplicationInfo app = info.applicationInfo;
            text.append("\n\nPackage: ").append(info.packageName)
                    .append("\nVersion name: ").append(info.versionName)
                    .append("\nVersion code: ").append(versionCode(info))
                    .append("\nTarget SDK: ").append(app.targetSdkVersion);
            if (Build.VERSION.SDK_INT >= 24) text.append("\nMinimum SDK: ").append(app.minSdkVersion);
            text.append("\nDebuggable: ").append((app.flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0 ? "yes" : "no");
            Signature[] signers = Build.VERSION.SDK_INT >= 28 && info.signingInfo != null
                    ? info.signingInfo.getApkContentsSigners() : null;
            if (signers != null && signers.length > 0) {
                text.append("\n\nSigner SHA-256:\n").append(sha256(signers[0].toByteArray()));
            }
            String[] permissions = info.requestedPermissions;
            text.append("\n\nPermissions (").append(permissions == null ? 0 : permissions.length).append(')');
            if (permissions != null) {
                for (String permission : permissions) text.append("\n• ").append(permission);
            }
        }
        showText("Detailed information", text.toString());
    }

    private static String sha256(byte[] data) {
        try {
            StringBuilder hex = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(data)) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            return "unavailable";
        }
    }

    private void share() {
        Intent send = new Intent(Intent.ACTION_SEND).setType("application/vnd.android.package-archive")
                .putExtra(Intent.EXTRA_STREAM, XimeFiles.uriFor(this, file))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        start(Intent.createChooser(send, "Share APK"));
    }

    private void openInstalled() {
        Intent launch = getPackageManager().getLaunchIntentForPackage(info.packageName);
        if (launch != null) start(launch);
    }

    private void appSettings() {
        start(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + info.packageName)));
    }

    private void copyPackageName() {
        getSystemService(ClipboardManager.class)
                .setPrimaryClip(ClipData.newPlainText("Package name", info.packageName));
        Toast.makeText(this, "Copied " + info.packageName, Toast.LENGTH_SHORT).show();
    }

    /** The system asks before removing anything. */
    private void uninstall() {
        start(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + info.packageName)));
    }

    private void start(Intent intent) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, "This device cannot do that", Toast.LENGTH_SHORT).show();
        }
    }
}
