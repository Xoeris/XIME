package xime.tools.files;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.system.ErrnoException;
import android.system.Os;
import android.system.StructStat;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import xime.ui.dialog.BlurPopup;

/** The "more tools" popup of a file manager, for one file or folder or a selection of them. */
public final class FileToolsMenu {
    private final Activity activity;
    private final List<File> files;
    private final File otherFolder;
    private final Runnable changed;
    private final Handler main = new Handler(Looper.getMainLooper());

    private FileToolsMenu(Activity activity, List<File> files, File otherFolder, Runnable changed) {
        this.activity = activity;
        this.files = new ArrayList<>(files);
        this.otherFolder = otherFolder;
        this.changed = changed;
    }

    /**
     * @param otherFolder where "Extract to" suggests to unpack, such as the other pane's folder; may be null
     * @param changed     run after a tool has made or altered files, to reload the lists
     */
    public static void show(Activity activity, List<File> files, File otherFolder, Runnable changed) {
        if (!files.isEmpty()) new FileToolsMenu(activity, files, otherFolder, changed).menu();
    }

    private void menu() {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        File one = files.size() == 1 ? files.get(0) : null;
        boolean onlyFiles = true;
        for (File file : files) onlyFiles &= !file.isDirectory();
        if (one != null && onlyFiles) {
            add(labels, actions, "Open with", () -> XimeFiles.openWith(activity, one));
            if (ArchiveEngine.supports(one.getName().toLowerCase(Locale.ROOT))) {
                add(labels, actions, "Extract to…", () -> extractTo(one));
            }
            add(labels, actions, "Split file…", () -> split(one));
            if (FileTools.isFirstPart(one.getName())) {
                add(labels, actions, "Merge files", () -> run("Merging",
                        () -> "Created " + FileTools.merge(one).getName()));
            }
        }
        if (onlyFiles) {
            add(labels, actions, "Encrypt file…", this::encrypt);
            if (one != null && one.getName().endsWith(FileTools.ENCRYPTED)) {
                add(labels, actions, "Decrypt file…", () -> decrypt(one));
            }
            add(labels, actions, "Checksum", this::checksum);
        }
        if (one != null && onlyFiles && Build.VERSION.SDK_INT >= 26) {
            add(labels, actions, "Create shortcut", () -> shortcut(one));
        }
        add(labels, actions, "Export file list", this::exportList);
        add(labels, actions, "Modify time…", this::modifyTime);
        add(labels, actions, "Permissions…", this::permissions);
        add(labels, actions, "Owner and group… (root)", this::owner);
        String title = one != null ? one.getName() : files.size() + " items";
        BlurPopup.show(new AlertDialog.Builder(activity).setTitle(title)
                .setItems(labels.toArray(new String[0]), (d, which) -> actions.get(which).run()).create());
    }

    private static void add(List<String> labels, List<Runnable> actions, String label, Runnable action) {
        labels.add(label);
        actions.add(action);
    }

    private void extractTo(File archive) {
        String name = archive.getName();
        int dot = name.indexOf('.');
        File base = otherFolder != null ? otherFolder : archive.getParentFile();
        EditText path = field(new File(base, dot > 0 ? name.substring(0, dot) : name + "-files").getAbsolutePath(),
                "Destination folder", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        ask("Extract to", () -> {
            File target = new File(path.getText().toString().trim());
            if (!target.isAbsolute()) {
                text("Extract to", "Enter a full folder path that starts with /.");
                return;
            }
            run("Extracting", () -> {
                ArchiveEngine.Result result = ArchiveEngine.extract(archive, null, null, "", target,
                        ArchiveEngine.Conflict.KEEP_BOTH, entry -> { });
                return result.extracted + " extracted to\n" + target;
            });
        }, path);
    }

    private void split(File file) {
        EditText size = field("100", "Size of each part in MB", InputType.TYPE_CLASS_NUMBER);
        ask("Split file", () -> {
            long megabytes;
            try {
                megabytes = Long.parseLong(size.getText().toString().trim());
            } catch (NumberFormatException e) {
                megabytes = 0;
            }
            if (megabytes <= 0 || megabytes > 1_000_000) {
                text("Split file", "Enter a part size in whole megabytes.");
                return;
            }
            long bytes = megabytes << 20;
            run("Splitting", () -> FileTools.split(file, bytes, file.getParentFile()) + " parts created.");
        }, size);
    }

    private static final int SECRET = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD;

    private void encrypt() {
        EditText first = field("", "Password", SECRET);
        EditText again = field("", "Password again", SECRET);
        ask("Encrypt (AES-256)", () -> {
            char[] password = first.getText().toString().toCharArray();
            if (password.length == 0 || !first.getText().toString().equals(again.getText().toString())) {
                text("Encrypt", "The passwords are empty or differ.");
                return;
            }
            run("Encrypting", () -> {
                for (File file : files) FileTools.encrypt(file, password);
                return files.size() + " encrypted as " + FileTools.ENCRYPTED + " files. The originals are kept, and a "
                        + "forgotten password cannot be recovered.";
            });
        }, first, again);
    }

    private void decrypt(File file) {
        EditText password = field("", "Password", SECRET);
        ask("Decrypt", () -> run("Decrypting", () -> "Created "
                + FileTools.decrypt(file, password.getText().toString().toCharArray()).getName()), password);
    }

    private void checksum() {
        run("Reading", () -> {
            StringBuilder result = new StringBuilder();
            for (File file : files) {
                if (files.size() > 1) result.append(file.getName()).append('\n');
                for (Map.Entry<String, String> sum : FileTools.checksums(file).entrySet()) {
                    result.append(sum.getKey()).append(": ").append(sum.getValue()).append('\n');
                }
                result.append('\n');
            }
            return result.toString().trim();
        });
    }

    private void shortcut(File file) {
        ShortcutManager shortcuts = activity.getSystemService(ShortcutManager.class);
        if (shortcuts == null || !shortcuts.isRequestPinShortcutSupported()) {
            text("Create shortcut", "This launcher does not accept shortcuts.");
            return;
        }
        Intent intent = new Intent(activity, ShortcutActivity.class).setAction(Intent.ACTION_VIEW)
                .putExtra(XimeFiles.EXTRA_FILE_PATH, file.getAbsolutePath());
        shortcuts.requestPinShortcut(new ShortcutInfo.Builder(activity, "file:" + file.getAbsolutePath())
                .setShortLabel(file.getName())
                .setIcon(Icon.createWithResource(activity, activity.getApplicationInfo().icon))
                .setIntent(intent)
                .build(), null);
    }

    private void exportList() {
        File first = files.get(0);
        File folder = files.size() == 1 && first.isDirectory() ? first : first.getParentFile();
        run("Listing", () -> {
            File target = FileTools.freeName(new File(folder, "file-list.txt"));
            // The list names what is inside a chosen folder, so the folder's own list must not name itself.
            List<File> sources = new ArrayList<>(files);
            if (files.size() == 1 && first.isDirectory()) {
                File[] children = first.listFiles();
                if (children == null) throw new IOException("Cannot read " + first);
                java.util.Arrays.sort(children);
                sources = java.util.Arrays.asList(children);
            }
            return FileTools.exportList(sources, target) + " entries written to\n" + target;
        });
    }

    private void modifyTime() {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
        format.setLenient(false);
        EditText time = field(format.format(new Date(files.get(0).lastModified())), "yyyy-MM-dd HH:mm:ss",
                InputType.TYPE_CLASS_DATETIME);
        ask("Modify time", () -> {
            Date date;
            try {
                date = format.parse(time.getText().toString().trim());
            } catch (ParseException e) {
                text("Modify time", "Use the form yyyy-MM-dd HH:mm:ss.");
                return;
            }
            run("Updating", () -> {
                for (File file : files) {
                    if (!file.setLastModified(date.getTime())) {
                        root("touch -m -d @" + date.getTime() / 1000 + " " + FileTools.quote(file.getAbsolutePath()));
                    }
                }
                return "Time updated.";
            });
        }, time);
    }

    private void permissions() {
        String current = "644";
        try {
            current = Integer.toOctalString(Os.stat(files.get(0).getAbsolutePath()).st_mode & 07777);
        } catch (ErrnoException ignored) {
        }
        EditText mode = field(current, "Octal mode, such as 644 or 755", InputType.TYPE_CLASS_NUMBER);
        ask("Permissions", () -> {
            String value = mode.getText().toString().trim();
            int bits;
            try {
                bits = FileTools.parseMode(value);
            } catch (IllegalArgumentException e) {
                text("Permissions", e.getMessage());
                return;
            }
            run("Updating", () -> {
                for (File file : files) {
                    String path = file.getAbsolutePath();
                    try {
                        Os.chmod(path, bits);
                    } catch (ErrnoException denied) {
                        root("chmod " + value + " " + FileTools.quote(path));
                    }
                    // Shared storage accepts the call and keeps its own mode, so look at what really happened.
                    try {
                        if ((Os.stat(path).st_mode & 0777) != (bits & 0777)) {
                            throw new IOException("This storage does not keep permissions: " + path);
                        }
                    } catch (ErrnoException unreadable) {
                        // A root-only path cannot be read back; the command itself reported success.
                    }
                }
                return "Permissions set to " + value + ".";
            });
        }, mode);
    }

    private void owner() {
        String user = "";
        String group = "";
        try {
            StructStat stat = Os.stat(files.get(0).getAbsolutePath());
            user = String.valueOf(stat.st_uid);
            group = String.valueOf(stat.st_gid);
        } catch (ErrnoException ignored) {
        }
        EditText owner = field(user, "Owner (name or number)", InputType.TYPE_CLASS_TEXT);
        EditText members = field(group, "Group (name or number)", InputType.TYPE_CLASS_TEXT);
        ask("Owner and group", () -> {
            String o = owner.getText().toString().trim();
            String g = members.getText().toString().trim();
            if (!FileTools.isAccountName(o) || !FileTools.isAccountName(g)) {
                text("Owner and group", "Use a user name or number, without spaces.");
                return;
            }
            run("Updating", () -> {
                for (File file : files) root("chown " + o + ":" + g + " " + FileTools.quote(file.getAbsolutePath()));
                return "Owner set to " + o + ":" + g + ".";
            });
        }, owner, members);
    }

    private static void root(String command) throws IOException, InterruptedException {
        Process process;
        try {
            process = new ProcessBuilder("su", "-c", command).redirectErrorStream(true).start();
        } catch (IOException e) {
            throw new IOException("This needs root access, which this device does not give");
        }
        StringBuilder output = new StringBuilder();
        try (InputStream in = process.getInputStream()) {
            byte[] buffer = new byte[1024];
            int read;
            while ((read = in.read(buffer)) > 0) {
                if (output.length() < 2000) output.append(new String(buffer, 0, read));
            }
            if (process.waitFor() != 0) {
                String reason = output.toString().trim();
                throw new IOException(reason.isEmpty() ? "Root access was refused" : reason);
            }
        } finally {
            process.destroy();
        }
    }

    private EditText field(String value, String hint, int type) {
        EditText field = new EditText(activity);
        field.setInputType(type);
        field.setText(value);
        field.setHint(hint);
        return field;
    }

    private void ask(String title, Runnable ok, EditText... fields) {
        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        int side = Math.round(24 * activity.getResources().getDisplayMetrics().density);
        form.setPadding(side, 0, side, 0);
        for (EditText field : fields) form.addView(field);
        BlurPopup.show(new AlertDialog.Builder(activity).setTitle(title).setView(form)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d, w) -> ok.run()).create());
    }

    private void text(String title, String message) {
        BlurPopup.show(new AlertDialog.Builder(activity).setTitle(title).setMessage(message)
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton("Copy", (d, w) -> {
                    ((ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE))
                            .setPrimaryClip(ClipData.newPlainText(title, message));
                    Toast.makeText(activity, "Copied", Toast.LENGTH_SHORT).show();
                }).create());
    }

    /** Runs a tool off the main thread behind a popup that can cancel it, then shows what it reports. */
    private void run(String title, Callable<String> work) {
        ExecutorService worker = Executors.newSingleThreadExecutor();
        Future<?>[] task = new Future<?>[1];
        AlertDialog busy = new AlertDialog.Builder(activity).setTitle(title).setMessage("Please wait…")
                .setCancelable(false)
                .setNegativeButton(android.R.string.cancel, (d, w) -> task[0].cancel(true)).create();
        BlurPopup.show(busy);
        task[0] = worker.submit(() -> {
            String message;
            boolean ok = false;
            try {
                message = work.call();
                ok = true;
            } catch (Exception e) {
                message = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            }
            String shown = message;
            String heading = ok ? "Done" : "Could not finish";
            main.post(() -> {
                // A cancelled or failed tool may still have changed some of the files.
                if (changed != null) changed.run();
                if (activity.isFinishing() || activity.isDestroyed()) return;
                busy.dismiss();
                if (!task[0].isCancelled()) text(heading, shown);
            });
        });
        worker.shutdown();
    }
}
