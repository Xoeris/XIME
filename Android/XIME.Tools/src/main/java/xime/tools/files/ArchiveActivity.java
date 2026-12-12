package xime.tools.files;

import android.app.AlertDialog;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;

import androidx.activity.OnBackPressedCallback;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import xime.media.Metadata;
import xime.media.ui.MediaOrbitAdapter;
import xime.media.ui.OrbitLayout;
import xime.tools.R;
import xime.ui.dialog.BlurPopup;
import xime.ui.layout.ReflectLayout;

/**
 * Browses an archive like a folder. The footer extracts (the picked entries, or everything), extracts beside the
 * archive in one tap, tests, and shows details. Long press picks entries.
 */
public class ArchiveActivity extends FileScreen {
    private final List<ArchiveEngine.Entry> entries = new ArrayList<>();
    private OrbitLayout list;
    private String folder = "";
    private char[] password;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (file == null) return;
        ReflectLayout reflect = new ReflectLayout(this);
        list = new OrbitLayout(this);
        list.setClipToPadding(false);
        reflect.addView(list, new FrameLayout.LayoutParams(-1, -1));
        content.addView(reflect, new FrameLayout.LayoutParams(-1, -1));
        list.setOnItemClickListener(new MediaOrbitAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(Metadata item, int position) {
                if (MediaOrbitAdapter.isParentLink(item)) {
                    goUp();
                } else if (item.getPath().endsWith("/")) {
                    folder = item.getPath();
                    showFolder();
                } else {
                    openEntry(item.getPath(), null);
                }
            }

            @Override
            public void onItemClick(Metadata item, int position, View source) {
                if (MediaOrbitAdapter.isParentLink(item) || item.getPath().endsWith("/")) {
                    onItemClick(item, position);
                } else {
                    openEntry(item.getPath(), source);
                }
            }

            @Override
            public void onItemMoreClick(Metadata item, View view) {
                extractDialog(java.util.Collections.singleton(item.getPath()));
            }
        });
        list.setSwipeToSelect(true);
        list.setSelectionListener(new MediaOrbitAdapter.SelectionListener() {
            @Override
            public void onSelectionModeChanged(boolean selecting) {
                updateTitle();
            }

            @Override
            public void onSelectionCountChanged(int count) {
                if (count == 0 && list.isSelectionMode()) list.setSelectionMode(false);
                updateTitle();
            }
        });
        setFooter(R.menu.xime_archive_menu, id -> {
            if (id == R.id.xime_archive_extract) {
                extractDialog(list.isSelectionMode() ? new java.util.HashSet<>(list.getSelectedIds()) : null);
            } else if (id == R.id.xime_archive_quick) {
                extract(null, new File(file.getParentFile(), baseName()), ArchiveEngine.Conflict.KEEP_BOTH);
            } else if (id == R.id.xime_archive_test) {
                test();
            } else if (id == R.id.xime_archive_info) {
                info();
            }
        });
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (list.isSelectionMode()) {
                    list.setSelectionMode(false);
                } else if (!folder.isEmpty()) {
                    goUp();
                } else {
                    finishAfterTransition();
                }
            }
        });
        load();
    }

    private void load() {
        runBusy("Opening", progress -> ArchiveEngine.list(file, password), found -> {
            entries.clear();
            entries.addAll(found);
            showFolder();
        }, error -> askPasswordOr(error, this::load, this::finish));
    }

    private void goUp() {
        int slash = folder.lastIndexOf('/', folder.length() - 2);
        folder = slash < 0 ? "" : folder.substring(0, slash + 1);
        showFolder();
    }

    /** Lists the entries directly under {@link #folder}; folders that only exist as part of a path are made up. */
    private void showFolder() {
        Map<String, Long> folders = new LinkedHashMap<>();
        List<ArchiveEngine.Entry> files = new ArrayList<>();
        for (ArchiveEngine.Entry entry : entries) {
            if (!entry.name.startsWith(folder) || entry.name.equals(folder)) continue;
            int slash = entry.name.indexOf('/', folder.length());
            if (slash >= 0) {
                folders.merge(entry.name.substring(0, slash + 1), Math.max(0, entry.size), Long::sum);
            } else {
                files.add(entry);
            }
        }
        List<String> names = new ArrayList<>(folders.keySet());
        names.sort(String.CASE_INSENSITIVE_ORDER);
        files.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        List<Metadata> rows = new ArrayList<>();
        if (!folder.isEmpty()) rows.add(MediaOrbitAdapter.parentLink(folder));
        for (String name : names) {
            rows.add(row(name.substring(folder.length(), name.length() - 1),
                    "Folder • " + formatSize(folders.get(name)), name));
        }
        for (ArchiveEngine.Entry entry : files) {
            rows.add(row(entry.name.substring(folder.length()), formatSize(entry.size), entry.name));
        }
        list.setSelectionMode(false);
        list.setMediaItems(rows);
        updateTitle();
    }

    private static Metadata row(String title, String subtitle, String path) {
        return new Metadata.Builder().setTitle(title).setArtist(subtitle).setPath(path).build();
    }

    private void updateTitle() {
        header.setTitle(list.isSelectionMode() ? list.getSelectedIds().size() + " selected"
                : folder.isEmpty() ? file.getName() : folder);
    }

    private String baseName() {
        String name = file.getName();
        for (String end : new String[]{".tar.gz", ".tar.bz2", ".tar.xz"}) {
            if (name.toLowerCase(java.util.Locale.ROOT).endsWith(end)) {
                return name.substring(0, name.length() - end.length());
            }
        }
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name + " files";
    }

    /** Asks where to extract and what to do with files that already exist. */
    private void extractDialog(Set<String> selected) {
        float density = getResources().getDisplayMetrics().density;
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(Math.round(24 * density), Math.round(8 * density), Math.round(24 * density), 0);
        EditText destination = new EditText(this);
        destination.setText(new File(file.getParentFile(), baseName()).getAbsolutePath());
        destination.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        destination.setHint("Destination folder");
        form.addView(destination);
        RadioGroup conflicts = new RadioGroup(this);
        String[] labels = {"Keep both (rename new files)", "Overwrite existing files", "Skip existing files"};
        for (int i = 0; i < labels.length; i++) {
            RadioButton option = new RadioButton(this);
            option.setId(i + 1);
            option.setText(labels[i]);
            conflicts.addView(option);
        }
        conflicts.check(1);
        form.addView(conflicts);
        String title = selected == null ? "Extract all"
                : "Extract " + selected.size() + (selected.size() == 1 ? " item" : " items");
        BlurPopup.show(new AlertDialog.Builder(this).setTitle(title).setView(form)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Extract", (d, w) -> {
                    String path = destination.getText().toString().trim();
                    if (!path.startsWith("/")) {
                        showText("Extract", "Enter a full folder path that starts with /.");
                        return;
                    }
                    extract(selected, new File(path),
                            ArchiveEngine.Conflict.values()[conflicts.getCheckedRadioButtonId() - 1]);
                }).create());
    }

    private void extract(Set<String> selected, File destination, ArchiveEngine.Conflict conflict) {
        // Picked entries keep their paths below the folder being viewed.
        String strip = selected == null ? "" : folder;
        runBusy("Extracting",
                progress -> ArchiveEngine.extract(file, password, selected, strip, destination, conflict, progress),
                result -> {
                    list.setSelectionMode(false);
                    String message = result.extracted + " extracted to\n" + destination;
                    if (result.skipped > 0) message += "\n\n" + result.skipped + " skipped (already there)";
                    if (!result.refused.isEmpty()) {
                        message += "\n\n" + result.refused.size() + " refused: they point outside the folder";
                    }
                    showText("Done", message);
                },
                error -> askPasswordOr(error, () -> extract(selected, destination, conflict), null));
    }

    private void test() {
        runBusy("Testing", progress -> ArchiveEngine.test(file, password, progress),
                count -> showText("No errors found", count + " files read correctly."),
                error -> askPasswordOr(error, this::test, null));
    }

    private void info() {
        long unpacked = 0;
        int files = 0;
        for (ArchiveEngine.Entry entry : entries) {
            if (entry.directory) continue;
            files++;
            unpacked += Math.max(0, entry.size);
        }
        showText(file.getName(), "Location: " + file.getParent() + "\nArchive size: " + formatSize(file.length())
                + "\nFiles: " + files + "\nUnpacked size: " + formatSize(unpacked));
    }

    /** Opens one entry by extracting it to the cache and passing it to the right screen. */
    private void openEntry(String name, View source) {
        File into = new File(getCacheDir(), "archive-open/" + Integer.toHexString(
                (file.getAbsolutePath() + file.lastModified() + name).hashCode()));
        String strip = name.substring(0, name.lastIndexOf('/') + 1);
        runBusy("Opening", progress -> {
            ArchiveEngine.extract(file, password, java.util.Collections.singleton(name), strip, into,
                    ArchiveEngine.Conflict.OVERWRITE, progress);
            return new File(into, name.substring(strip.length()));
        }, extracted -> {
            if (!extracted.isFile()) {
                showText("Open", "This entry could not be extracted.");
                return;
            }
            Class<?> editor = null;
            String editorName = getIntent().getStringExtra(XimeFiles.EXTRA_TEXT_EDITOR);
            try {
                if (editorName != null) editor = Class.forName(editorName);
            } catch (ClassNotFoundException ignored) {
            }
            XimeFiles.open(this, extracted, editor, null, source);
        }, error -> askPasswordOr(error, () -> openEntry(name, source), null));
    }

    private void askPasswordOr(Exception error, Runnable retry, Runnable giveUp) {
        boolean askable = error instanceof ArchiveEngine.PasswordException
                && !file.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".zip");
        if (!askable) {
            showError(error);
            if (giveUp != null) giveUp.run();
            return;
        }
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setHint("Password");
        BlurPopup.show(new AlertDialog.Builder(this).setTitle(error.getMessage()).setView(input).setCancelable(false)
                .setNegativeButton(android.R.string.cancel, (d, w) -> {
                    password = null;
                    if (giveUp != null) giveUp.run();
                })
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    password = input.getText().toString().toCharArray();
                    retry.run();
                }).create());
    }
}
