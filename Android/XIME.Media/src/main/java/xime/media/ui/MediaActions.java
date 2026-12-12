package xime.media.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.BitmapFactory;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.format.Formatter;
import android.view.Menu;
import android.view.View;
import android.webkit.MimeTypeMap;
import android.widget.EditText;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.text.DateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import xime.ui.dialog.BlurPopup;
import xime.ui.menu.BlurPopupMenu;

/**
 * What the viewer's Send, Edit, Favorites, Delete and More buttons do with a picture or video, whether it is a media
 * store entry or a plain file. A host that shares plain files declares a FileProvider as "{package}.provider".
 */
final class MediaActions {
    private MediaActions() {
    }

    private static final String FAVORITES = "xime_media_favorites";
    private static final int OPEN_WITH = 1, WALLPAPER = 2, CLIPBOARD = 3, ROTATE = 4, DETAILS = 5, RENAME = 6,
            COPY = 7;

    static boolean isFavorite(Context context, Uri uri) {
        return context.getSharedPreferences(FAVORITES, Context.MODE_PRIVATE).getBoolean(uri.toString(), false);
    }

    /** Remembered by this app only. Returns the new state. */
    static boolean toggleFavorite(Context context, Uri uri) {
        boolean favorite = !isFavorite(context, uri);
        android.content.SharedPreferences.Editor edit =
                context.getSharedPreferences(FAVORITES, Context.MODE_PRIVATE).edit();
        if (favorite) edit.putBoolean(uri.toString(), true);
        else edit.remove(uri.toString());
        edit.apply();
        return favorite;
    }

    private static File fileOf(Uri uri) {
        String scheme = uri.getScheme();
        if (scheme != null && !"file".equals(scheme)) return null;
        String path = uri.getPath();
        return path == null ? null : new File(path);
    }

    private static String mimeType(Context context, Uri uri, boolean video) {
        File file = fileOf(uri);
        String type = file == null ? context.getContentResolver().getType(uri) : null;
        if (type == null && file != null) {
            String name = file.getName();
            type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                    name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT));
        }
        return type != null ? type : video ? "video/*" : "image/*";
    }

    /** The address another app is given: a plain file goes through the host's FileProvider. */
    private static Uri shareable(Context context, Uri uri) {
        File file = fileOf(uri);
        return file == null ? uri
                : FileProvider.getUriForFile(context, context.getPackageName() + ".provider", file);
    }

    private static void launch(Context context, Uri uri, boolean video, String action, String title, int flags) {
        try {
            Uri shared = shareable(context, uri);
            String type = mimeType(context, uri, video);
            Intent intent = new Intent(action).addFlags(flags);
            if (Intent.ACTION_SEND.equals(action)) {
                intent.setType(type).putExtra(Intent.EXTRA_STREAM, shared);
                intent.setClipData(ClipData.newRawUri(null, shared));
            } else {
                intent.setDataAndType(shared, type);
                if (Intent.ACTION_ATTACH_DATA.equals(action)) intent.putExtra("mimeType", type);
            }
            context.startActivity(Intent.createChooser(intent, title).addFlags(flags));
        } catch (ActivityNotFoundException | IllegalArgumentException | SecurityException e) {
            toast(context, "No app can do that with this file");
        }
    }

    static void send(Context context, Uri uri, boolean video) {
        launch(context, uri, video, Intent.ACTION_SEND, "Send", Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    static void edit(Context context, Uri uri, boolean video) {
        launch(context, uri, video, Intent.ACTION_EDIT, "Edit with",
                Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
    }

    static void delete(Context context, Uri uri, Runnable removed) {
        File file = fileOf(uri);
        Runnable done = () -> {
            context.getSharedPreferences(FAVORITES, Context.MODE_PRIVATE).edit().remove(uri.toString()).apply();
            toast(context, "Deleted");
            if (removed != null) removed.run();
        };
        if (file == null && MediaStore.AUTHORITY.equals(uri.getAuthority())
                && android.os.Build.VERSION.SDK_INT >= 29) {
            // The system asks the user itself.
            MediaDeleteActivity.start(context, uri, done);
            return;
        }
        BlurPopup.show(new AlertDialog.Builder(context).setTitle("Delete")
                .setMessage("Delete " + name(context, uri) + "? This cannot be undone.")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Delete", (dialog, which) -> {
                    boolean gone;
                    try {
                        gone = file != null ? file.delete()
                                : context.getContentResolver().delete(uri, null, null) > 0;
                    } catch (SecurityException e) {
                        gone = false;
                    }
                    if (!gone) {
                        toast(context, "This file could not be deleted");
                        return;
                    }
                    if (file != null) {
                        MediaScannerConnection.scanFile(context, new String[]{file.getPath()}, null, null);
                    }
                    done.run();
                }).create());
    }

    static void more(MediaView view, View anchor, Uri uri, boolean video) {
        Context context = view.getContext();
        File file = fileOf(uri);
        BlurPopupMenu popup = new BlurPopupMenu(context, anchor);
        Menu menu = popup.getMenu();
        menu.add(0, OPEN_WITH, 0, "Open with");
        if (!video) {
            menu.add(0, WALLPAPER, 0, "Set as wallpaper or photo");
            menu.add(0, ROTATE, 0, "Rotate view");
        }
        menu.add(0, CLIPBOARD, 0, "Copy to clipboard");
        if (file != null) {
            menu.add(0, RENAME, 0, "Rename");
            menu.add(0, COPY, 0, "Make a copy");
        }
        menu.add(0, DETAILS, 0, "Details");
        popup.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case OPEN_WITH:
                    launch(context, uri, video, Intent.ACTION_VIEW, "Open with",
                            Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    break;
                case WALLPAPER:
                    launch(context, uri, false, Intent.ACTION_ATTACH_DATA, "Set as",
                            Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    break;
                case ROTATE:
                    view.rotateImage();
                    break;
                case CLIPBOARD:
                    copyToClipboard(context, uri);
                    break;
                case RENAME:
                    rename(view, file);
                    break;
                case COPY:
                    duplicate(context, file);
                    break;
                case DETAILS:
                    details(context, uri, video);
                    break;
                default:
                    break;
            }
            return true;
        });
        popup.show();
    }

    private static void copyToClipboard(Context context, Uri uri) {
        try {
            ((ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(
                    ClipData.newUri(context.getContentResolver(), name(context, uri), shareable(context, uri)));
            toast(context, "Copied");
        } catch (IllegalArgumentException | SecurityException e) {
            toast(context, "This file cannot be copied");
        }
    }

    private static void rename(MediaView view, File file) {
        Context context = view.getContext();
        EditText input = new EditText(context);
        input.setSingleLine(true);
        input.setText(file.getName());
        BlurPopup.show(new AlertDialog.Builder(context).setTitle("Rename").setView(input)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    String next = input.getText().toString().trim();
                    if (next.equals(file.getName())) return;
                    File target = new File(file.getParentFile(), next);
                    if (next.isEmpty() || next.contains("/") || target.exists() || !file.renameTo(target)) {
                        toast(context, target.exists() ? "That name is taken" : "Could not rename");
                        return;
                    }
                    if (isFavorite(context, Uri.fromFile(file))) {
                        toggleFavorite(context, Uri.fromFile(file));
                        toggleFavorite(context, Uri.fromFile(target));
                    }
                    MediaScannerConnection.scanFile(context, new String[]{file.getPath(), target.getPath()},
                            null, null);
                    view.renamed(Uri.fromFile(target));
                    toast(context, "Renamed");
                }).create());
    }

    private static void duplicate(Context context, File file) {
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        File target = new File(file.getParentFile(), stem + " copy" + extension);
        for (int i = 2; target.exists(); i++) {
            target = new File(file.getParentFile(), stem + " copy " + i + extension);
        }
        File made = target;
        new Thread(() -> {
            String message;
            try {
                Files.copy(file.toPath(), made.toPath());
                MediaScannerConnection.scanFile(context, new String[]{made.getPath()}, null, null);
                message = "Saved " + made.getName();
            } catch (IOException e) {
                message = "Could not copy the file";
            }
            String shown = message;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> toast(context, shown));
        }).start();
    }

    private static String name(Context context, Uri uri) {
        File file = fileOf(uri);
        if (file != null) return file.getName();
        try (Cursor cursor = context.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && cursor.getString(0) != null) return cursor.getString(0);
        } catch (RuntimeException ignored) {
        }
        return String.valueOf(uri.getLastPathSegment());
    }

    private static void details(Context context, Uri uri, boolean video) {
        File file = fileOf(uri);
        StringBuilder text = new StringBuilder("Name: ").append(name(context, uri))
                .append("\nType: ").append(mimeType(context, uri, video));
        long size = file != null ? file.length() : 0;
        if (file == null) {
            try (Cursor cursor = context.getContentResolver().query(uri,
                    new String[]{OpenableColumns.SIZE}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) size = cursor.getLong(0);
            } catch (RuntimeException ignored) {
            }
        }
        text.append("\nSize: ").append(Formatter.formatFileSize(context, size));
        if (!video) {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            ContentResolver resolver = context.getContentResolver();
            try (InputStream in = resolver.openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, bounds);
            } catch (IOException | SecurityException ignored) {
            }
            if (bounds.outWidth > 0) {
                text.append("\nDimensions: ").append(bounds.outWidth).append(" × ").append(bounds.outHeight);
            }
        }
        if (file != null) {
            text.append("\nModified: ").append(DateFormat.getDateTimeInstance().format(new Date(file.lastModified())))
                    .append("\nLocation: ").append(file.getParent());
        }
        BlurPopup.show(new AlertDialog.Builder(context).setTitle("Details").setMessage(text)
                .setPositiveButton(android.R.string.ok, null).create());
    }

    static Activity activityOf(Context context) {
        while (context instanceof ContextWrapper && !(context instanceof Activity)) {
            context = ((ContextWrapper) context).getBaseContext();
        }
        return context instanceof Activity ? (Activity) context : null;
    }

    private static void toast(Context context, String message) {
        Toast.makeText(context.getApplicationContext(), message, Toast.LENGTH_SHORT).show();
    }
}
