package xime.media.ui;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.File;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Loads small, recycled-safe previews for filesystem image and video rows. */
public final class FileThumbnailLoader {
    private static final int THUMBNAIL_SIZE_PX = 256;
    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(2);
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(8 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) {
            return Math.max(1, value.getAllocationByteCount());
        }
    };

    private FileThumbnailLoader() {}

    public static boolean supports(String path) {
        String extension = extension(path);
        switch (extension) {
            case "jpg": case "jpeg": case "png": case "gif": case "webp": case "bmp": case "heic": case "heif":
            case "mp4": case "m4v": case "mkv": case "mov": case "webm": case "avi": case "3gp": case "mpeg": case "mpg":
                return true;
            default: return false;
        }
    }

    public static boolean isVideoPath(String path) {
        return isVideo(extension(path));
    }

    public static void load(ImageView target, String path, int fallbackResource) {
        if (target == null || path == null || path.isEmpty()) return;
        File file = new File(path);
        String key = path + ':' + file.lastModified() + ':' + file.length();
        target.setScaleType(ImageView.ScaleType.CENTER_CROP);
        target.setTag(xime.media.R.id.file_thumbnail_request, key);
        target.setImageResource(fallbackResource);
        Bitmap cached = CACHE.get(key);
        if (cached != null) {
            target.setImageBitmap(cached);
            return;
        }
        int width = target.getWidth() > 0 ? target.getWidth() : THUMBNAIL_SIZE_PX;
        int height = target.getHeight() > 0 ? target.getHeight() : THUMBNAIL_SIZE_PX;
        EXECUTOR.execute(() -> {
            Bitmap bitmap = decode(file, width, height);
            if (bitmap == null) return;
            CACHE.put(key, bitmap);
            target.post(() -> {
                if (key.equals(target.getTag(xime.media.R.id.file_thumbnail_request))) target.setImageBitmap(bitmap);
            });
        });
    }

    public static void clear(ImageView target, int fallbackResource) {
        if (target == null) return;
        target.setTag(xime.media.R.id.file_thumbnail_request, null);
        target.setImageResource(fallbackResource);
    }

    private static Bitmap decode(File file, int width, int height) {
        if (!file.isFile()) return null;
        String extension = extension(file.getName());
        try {
            if (isVideo(extension)) {
                MediaMetadataRetriever retriever = new MediaMetadataRetriever();
                try {
                    retriever.setDataSource(file.getAbsolutePath());
                    Bitmap frame = retriever.getFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                    return frame == null ? null : squareThumbnail(frame);
                } finally {
                    retriever.release();
                }
            }
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sampleSize(bounds, width, height);
            options.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap image = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
            return image == null ? null : squareThumbnail(image);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static int sampleSize(BitmapFactory.Options bounds, int width, int height) {
        int reqWidth = Math.max(1, Math.min(width, THUMBNAIL_SIZE_PX));
        int reqHeight = Math.max(1, Math.min(height, THUMBNAIL_SIZE_PX));
        int sample = 1;
        while (bounds.outWidth / (sample * 2) >= reqWidth && bounds.outHeight / (sample * 2) >= reqHeight) sample *= 2;
        return sample;
    }

    private static Bitmap squareThumbnail(Bitmap bitmap) {
        int side = Math.min(bitmap.getWidth(), bitmap.getHeight());
        int left = (bitmap.getWidth() - side) / 2;
        int top = (bitmap.getHeight() - side) / 2;
        Bitmap square = bitmap;
        if (bitmap.getWidth() != side || bitmap.getHeight() != side) {
            square = Bitmap.createBitmap(bitmap, left, top, side, side);
            bitmap.recycle();
        }
        if (side == THUMBNAIL_SIZE_PX) return square;
        Bitmap scaled = Bitmap.createScaledBitmap(square, THUMBNAIL_SIZE_PX, THUMBNAIL_SIZE_PX, true);
        if (scaled != square) square.recycle();
        return scaled;
    }

    private static String extension(String path) {
        if (path == null) return "";
        String name = path.toLowerCase(Locale.ROOT);
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        int dot = name.lastIndexOf('.');
        return dot > slash ? name.substring(dot + 1) : "";
    }

    private static boolean isVideo(String extension) {
        switch (extension) {
            case "mp4": case "m4v": case "mkv": case "mov": case "webm": case "avi": case "3gp": case "mpeg": case "mpg":
                return true;
            default: return false;
        }
    }
}
