package xime.tools.files;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.webkit.MimeTypeMap;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Locale;

import xime.animation.CardMorpher;

/** Sends a file to the screen that can show it. The host app declares a FileProvider as "{package}.provider". */
public final class XimeFiles {
    private XimeFiles() {
    }

    public static final String EXTRA_FILE_PATH = "extra_file_path";
    /** Class name of the host's text editor, which receives {@link #EXTRA_FILE_PATH}. */
    static final String EXTRA_TEXT_EDITOR = "xime.files.text_editor";
    /** Class name of the host's APK tools screen, or null. */
    static final String EXTRA_APK_TOOLS = "xime.files.apk_tools";

    public static void open(Activity activity, File file, Class<?> textEditor, Class<?> apkTools) {
        open(activity, file, textEditor, apkTools, null);
    }

    /** @param source the tapped card, which grows into the screen that opens; may be null */
    public static void open(Activity activity, File file, Class<?> textEditor, Class<?> apkTools, View source) {
        String name = file.getName().toLowerCase(Locale.ROOT);
        Class<?> screen = null;
        if (name.endsWith(".apk")) {
            screen = ApkActivity.class;
        } else if (ArchiveEngine.supports(name)) {
            screen = ArchiveActivity.class;
        } else if (name.endsWith(".pdf") || name.endsWith(".md") || name.endsWith(".markdown")
                || DocumentText.supports(name)) {
            screen = DocumentActivity.class;
        } else if (textEditor != null && looksLikeText(file)) {
            screen = textEditor;
        }
        if (screen == null) {
            openWith(activity, file);
            return;
        }
        Intent intent = new Intent(activity, screen).putExtra(EXTRA_FILE_PATH, file.getAbsolutePath());
        if (textEditor != null) intent.putExtra(EXTRA_TEXT_EDITOR, textEditor.getName());
        if (apkTools != null) intent.putExtra(EXTRA_APK_TOOLS, apkTools.getName());
        start(activity, intent, source);
    }

    /** Starts a screen with the card morph when there is a visible card to grow from. */
    static void start(Activity activity, Intent intent, View source) {
        if (source != null && source.isAttachedToWindow() && source.getWidth() > 0 && source.getHeight() > 0) {
            CardMorpher.open(activity, source, intent);
        } else {
            activity.startActivity(intent);
        }
    }

    /** Hands the file to another app of the user's choice. */
    public static void openWith(Activity activity, File file) {
        try {
            Intent view = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uriFor(activity, file), mimeType(file.getName()))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivity(Intent.createChooser(view, "Open with"));
        } catch (ActivityNotFoundException | IllegalArgumentException e) {
            Toast.makeText(activity, "No app can open this file", Toast.LENGTH_SHORT).show();
        }
    }

    static Uri uriFor(Activity activity, File file) {
        return FileProvider.getUriForFile(activity, activity.getPackageName() + ".provider", file);
    }

    static String mimeType(String name) {
        String extension = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        String type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
        return type != null ? type : "*/*";
    }

    /** Small enough to edit, and no zero byte near the start. An empty file counts as text. */
    static boolean looksLikeText(File file) {
        if (!file.isFile() || file.length() > 1024 * 1024) return false;
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] head = new byte[4096];
            int read = in.read(head);
            for (int i = 0; i < read; i++) {
                if (head[i] == 0) return false;
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }
}
