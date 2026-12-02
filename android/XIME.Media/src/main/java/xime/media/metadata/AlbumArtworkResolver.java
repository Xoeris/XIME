package xime.media.metadata;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;

/** Resolves Android MediaStore album artwork for an audio file or media URI. */
public final class AlbumArtworkResolver {
    private static final Uri ALBUM_ART_BASE = Uri.parse("content://media/external/audio/albumart");

    private AlbumArtworkResolver() {}

    /** Returns the MediaStore album-art content URI, or null when the audio is not indexed. */
    public static Uri resolve(Context context, Uri audioUri) {
        if (context == null || audioUri == null) return null;

        String[] projection = { MediaStore.Audio.Media.ALBUM_ID };
        String selection = null;
        String[] selectionArgs = null;
        Uri queryUri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;

        if ("content".equals(audioUri.getScheme())) {
            queryUri = audioUri;
        } else {
            String path = audioUri.getPath();
            if (path == null || path.isEmpty()) return null;
            selection = MediaStore.Audio.Media.DATA + " = ?";
            selectionArgs = new String[] { path };
        }

        try (Cursor cursor = context.getContentResolver().query(
                queryUri, projection, selection, selectionArgs, null)) {
            if (cursor == null || !cursor.moveToFirst()) return null;
            int albumIdColumn = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM_ID);
            if (albumIdColumn < 0) return null;
            long albumId = cursor.getLong(albumIdColumn);
            return albumId > 0 ? Uri.withAppendedPath(ALBUM_ART_BASE, Long.toString(albumId)) : null;
        } catch (Exception ignored) {
            return null;
        }
    }
}
