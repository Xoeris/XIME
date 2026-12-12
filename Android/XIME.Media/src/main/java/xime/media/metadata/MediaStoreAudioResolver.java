package xime.media.metadata;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;

import java.io.File;

/** Resolves a filesystem audio file to the same MediaStore identity used by library playback. */
public final class MediaStoreAudioResolver {
    private static final Uri AUDIO_URI = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
    private static final Uri ALBUM_ART_URI = Uri.parse("content://media/external/audio/albumart");

    private MediaStoreAudioResolver() {}

    /** Returns null when MediaStore has not indexed the file or the caller cannot query it. */
    public static AudioRecord resolve(Context context, File file) {
        if (context == null || file == null) return null;
        String path = file.getAbsolutePath();
        String[] projection = {
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.ALBUM_ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.DURATION
        };
        ContentResolver resolver = context.getContentResolver();
        try (Cursor cursor = resolver.query(
                AUDIO_URI,
                projection,
                MediaStore.Audio.Media.DATA + " = ?",
                new String[] { path },
                null)) {
            if (cursor == null || !cursor.moveToFirst()) return null;
            long id = cursor.getLong(0);
            long albumId = cursor.getLong(1);
            if (id <= 0) return null;
            Uri albumArt = albumId > 0 ? Uri.withAppendedPath(ALBUM_ART_URI, Long.toString(albumId)) : null;
            return new AudioRecord(
                    id,
                    albumId,
                    cursor.getString(2),
                    cursor.getString(3),
                    cursor.getString(4),
                    cursor.getLong(5),
                    albumArt);
        } catch (Exception ignored) {
            return null;
        }
    }

    public static final class AudioRecord {
        public final long id;
        public final long albumId;
        public final String title;
        public final String artist;
        public final String album;
        public final long durationMs;
        public final Uri albumArtUri;

        private AudioRecord(long id, long albumId, String title, String artist, String album,
                            long durationMs, Uri albumArtUri) {
            this.id = id;
            this.albumId = albumId;
            this.title = title;
            this.artist = artist;
            this.album = album;
            this.durationMs = durationMs;
            this.albumArtUri = albumArtUri;
        }
    }
}
