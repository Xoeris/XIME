package xime.media.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.Choreographer;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import xime.graphics.perf.DeviceProfile;
import xime.media.Metadata;
import xime.ui.layout.LayerLayout;

/**
 * AnimatedGradientLayout
 * 
 * Android XIME.Media port of Musify Avalonia's AlbumGradientBackground.
 * Renders slowly drifting, organic radial color fields sampled dynamically from the current album artwork.
 * Supports smooth cross-palette transitions, Choreographer frame rendering, and custom color palettes.
 */
public class AnimatedGradientLayout extends LayerLayout {

    private static final int[] FALLBACK_COLORS = new int[]{
            Color.parseColor("#414875"),
            Color.parseColor("#663B62"),
            Color.parseColor("#245965")
    };

    private static final ExecutorService PALETTE_EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private final int[] currentColors = new int[3];
    private final int[] targetColors = new int[3];

    private final Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint radialPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint overlayPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint topVignettePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bottomVignettePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private double phase = 0.0;
    private boolean isAnimating = true;
    private int paletteGeneration = 0;
    private long lastFrameNanos = 0L;
    private boolean isWindowVisible = true;

    /** Cached radial shaders. Rebuilt only when the size or the palette changes. */
    private final RadialGradient[] radialGradients = new RadialGradient[3];
    private final Matrix radialMatrix = new Matrix();
    private int radialShaderSize = 0;
    private int radialShaderGeneration = -1;

    public double getPhase() {
        return phase;
    }

    public void setPhase(double phase) {
        this.phase = phase;
        invalidate();
    }

    public enum VignetteMode {
        COLLAPSED,
        EXPANDED
    }

    private VignetteMode vignetteMode = VignetteMode.EXPANDED;

    public void setVignetteMode(VignetteMode mode) {
        if (this.vignetteMode != mode) {
            this.vignetteMode = mode;
            invalidate();
        }
    }

    public VignetteMode getVignetteMode() {
        return vignetteMode;
    }

    public interface OnPaletteChangeListener {
        void onPaletteChanged(int[] colors, boolean isLightBackground);
    }

    private OnPaletteChangeListener paletteChangeListener;
    private boolean isLightBackground = false;

    public void setOnPaletteChangeListener(OnPaletteChangeListener listener) {
        this.paletteChangeListener = listener;
        if (listener != null) {
            listener.onPaletteChanged(currentColors.clone(), isLightBackground);
        }
    }

    public boolean isLightBackground() {
        return isLightBackground;
    }

    private static double calculateLuminance(int color) {
        double r = Color.red(color) / 255.0;
        double g = Color.green(color) / 255.0;
        double b = Color.blue(color) / 255.0;
        r = (r <= 0.03928) ? r / 12.92 : Math.pow((r + 0.055) / 1.055, 2.4);
        g = (g <= 0.03928) ? g / 12.92 : Math.pow((g + 0.055) / 1.055, 2.4);
        b = (b <= 0.03928) ? b / 12.92 : Math.pow((b + 0.055) / 1.055, 2.4);
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    private static boolean computeIsLight(int[] colors) {
        if (colors == null || colors.length == 0) return false;
        double avgLum = (calculateLuminance(colors[0]) * 0.5) +
                        (calculateLuminance(colors[Math.min(1, colors.length - 1)]) * 0.3) +
                        (calculateLuminance(colors[Math.min(2, colors.length - 1)]) * 0.2);
        return avgLum > 0.42;
    }

    private final Choreographer.FrameCallback frameCallback = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            if (!isAnimating) return;

            // Smooth color interpolation towards target palette (factor 0.045).
            // This is a handful of integer ops, it is not the expensive part.
            boolean paletteChanged = false;
            for (int i = 0; i < 3; i++) {
                int before = currentColors[i];
                currentColors[i] = mixColor(currentColors[i], targetColors[i], 0.045f);
                if (before != currentColors[i]) paletteChanged = true;
            }

            final long dtNanos = (lastFrameNanos == 0L) ? 0L : (frameTimeNanos - lastFrameNanos);
            lastFrameNanos = frameTimeNanos;

            final boolean drift = DeviceProfile.shouldAnimateBackground();
            if (drift) {
                // The drift is throttled. It moves slowly, so a lower frame rate
                // looks the same and costs a fraction of the GPU time. The phase
                // step is scaled by the elapsed time so the speed is unchanged.
                final long minFrameNanos = DeviceProfile.getBackgroundFrameIntervalMs() * 1_000_000L;
                if (dtNanos >= minFrameNanos) {
                    if (dtNanos > 0L) {
                        phase += 0.004 * (dtNanos / (1000.0 * 1000.0 * 16.6667));
                    }
                    invalidate();
                }
            } else if (paletteChanged) {
                invalidate();
            } else {
                // Nothing left to animate: stop asking for frames so an idle
                // player costs no GPU time at all.
                lastFrameNanos = 0L;
                return;
            }

            if (isAnimating) {
                Choreographer.getInstance().postFrameCallback(this);
            }
        }
    };



    public AnimatedGradientLayout(@NonNull Context context) {
        this(context, null);
    }

    public AnimatedGradientLayout(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        setWillNotDraw(false);
        System.arraycopy(FALLBACK_COLORS, 0, currentColors, 0, 3);
        System.arraycopy(FALLBACK_COLORS, 0, targetColors, 0, 3);

        basePaint.setStyle(Paint.Style.FILL);
        radialPaint.setStyle(Paint.Style.FILL);

        // Subtle dark dimming overlay: 25/255 alpha (~10%) so colors remain vibrant and bright behind blur
        overlayPaint.setStyle(Paint.Style.FILL);
        overlayPaint.setColor(Color.argb(25, 0, 0, 0));
    }

    /**
     * Starts or stops drifting radial gradient animation.
     */
    public void setAnimating(boolean active) {
        if (this.isAnimating == active) return;
        this.isAnimating = active;
        if (active) {
            ensureFrameCallback();
        } else {
            Choreographer.getInstance().removeFrameCallback(frameCallback);
            lastFrameNanos = 0L;
        }
        invalidate();
    }

    /**
     * Makes sure the frame loop is running. The loop stops by itself once there is
     * nothing left to animate, so anything that changes the appearance has to
     * start it again.
     */
    private void ensureFrameCallback() {
        if (!isAnimating || !isWindowVisible) return;
        Choreographer.getInstance().removeFrameCallback(frameCallback);
        Choreographer.getInstance().postFrameCallback(frameCallback);
    }

    public boolean isAnimating() {
        return isAnimating;
    }

    /**
     * Loads and animates the background color palette from a Metadata object.
     */
    public void setArtwork(@Nullable Metadata metadata) {
        if (metadata == null) {
            setFallbackColors();
            return;
        }

        if (metadata.getArtBytes() != null && metadata.getArtBytes().length > 0) {
            setArtwork(metadata.getArtBytes());
        } else if (metadata.getCoverImage() != null && !metadata.getCoverImage().trim().isEmpty()) {
            setArtwork(metadata.getCoverImage(), metadata.getPath());
        } else if (metadata.getPath() != null && !metadata.getPath().trim().isEmpty()) {
            setArtwork(metadata.getPath(), null);
        } else if (metadata.getMediaUri() != null) {
            setArtwork(metadata.getMediaUri().toString(), null);
        } else {
            setFallbackColors();
        }
    }

    public void setArtwork(@Nullable String pathOrUri) {
        setArtwork(pathOrUri, null);
    }

    /**
     * Loads palette from an image file path or URI string, with an optional audio fallback path.
     */
    public void setArtwork(@Nullable String pathOrUri, @Nullable String fallbackAudioPath) {
        if ((pathOrUri == null || pathOrUri.trim().isEmpty()) && 
            (fallbackAudioPath == null || fallbackAudioPath.trim().isEmpty())) {
            setFallbackColors();
            return;
        }

        final int gen = ++paletteGeneration;
        PALETTE_EXECUTOR.execute(() -> {
            Bitmap bitmap = decodeSampledBitmap(getContext(), pathOrUri);
            if (bitmap == null && fallbackAudioPath != null && !fallbackAudioPath.trim().isEmpty()) {
                bitmap = decodeSampledBitmap(getContext(), fallbackAudioPath);
            }

            final int[] palette = extractPalette(bitmap);
            if (bitmap != null && !bitmap.isRecycled()) {
                bitmap.recycle();
            }

            MAIN_HANDLER.post(() -> {
                if (gen != paletteGeneration) return;
                applyTargetPalette(palette);
            });
        });
    }

    /**
     * Loads palette from raw artwork byte array.
     */
    public void setArtwork(@Nullable byte[] artBytes) {
        if (artBytes == null || artBytes.length == 0) {
            setFallbackColors();
            return;
        }

        final int gen = ++paletteGeneration;
        PALETTE_EXECUTOR.execute(() -> {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(artBytes, 0, artBytes.length, opts);

            opts.inSampleSize = calculateInSampleSize(opts, 64, 64);
            opts.inJustDecodeBounds = false;
            Bitmap bitmap = BitmapFactory.decodeByteArray(artBytes, 0, artBytes.length, opts);

            final int[] palette = extractPalette(bitmap);
            if (bitmap != null && !bitmap.isRecycled()) {
                bitmap.recycle();
            }

            MAIN_HANDLER.post(() -> {
                if (gen != paletteGeneration) return;
                applyTargetPalette(palette);
            });
        });
    }

    /**
     * Loads palette from an existing in-memory Bitmap.
     */
    public void setArtwork(@Nullable Bitmap artworkBitmap) {
        if (artworkBitmap == null || artworkBitmap.isRecycled()) {
            setFallbackColors();
            return;
        }

        final int gen = ++paletteGeneration;
        // Make a small copy or extract directly if fast
        PALETTE_EXECUTOR.execute(() -> {
            Bitmap scaled = null;
            try {
                if (artworkBitmap.getWidth() > 64 || artworkBitmap.getHeight() > 64) {
                    scaled = Bitmap.createScaledBitmap(artworkBitmap, 64, 64, true);
                } else {
                    scaled = artworkBitmap;
                }
                final int[] palette = extractPalette(scaled);
                if (scaled != artworkBitmap && scaled != null && !scaled.isRecycled()) {
                    scaled.recycle();
                }
                MAIN_HANDLER.post(() -> {
                    if (gen != paletteGeneration) return;
                    applyTargetPalette(palette);
                });
            } catch (Throwable e) {
                if (scaled != artworkBitmap && scaled != null && !scaled.isRecycled()) {
                    scaled.recycle();
                }
            }
        });
    }

    /**
     * Loads palette from Android content/file Uri.
     */
    public void setArtwork(@Nullable Uri uri) {
        if (uri == null) {
            setFallbackColors();
            return;
        }
        setArtwork(uri.toString());
    }

    /**
     * Tones down color brightness if it is very bright (e.g. white, light blue, light yellow, light green)
     * so that the background remains deeply colorful without blowing out or requiring black scrims.
     */
    private static int clampColorBrightness(int color) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        // hsv[0] is Hue (0-360), hsv[1] is Saturation (0-1), hsv[2] is Value/Brightness (0-1)
        double lum = calculateLuminance(color);

        // Check if the color is very bright (high luminance / high HSV value):
        // Examples: white (sat ~ 0, val ~ 1), light yellow/green/cyan/blue (high val & lum)
        if (lum > 0.40 || hsv[2] > 0.75f) {
            // If saturation is very low (e.g. white/near-white), add gentle saturation so it doesn't become dull gray
            if (hsv[1] < 0.15f) {
                hsv[1] = 0.20f;
            }
            // Lower the brightness (Value) so it sits comfortably between 0.45 and 0.58
            hsv[2] = Math.min(hsv[2], 0.52f);
            return Color.HSVToColor(Color.alpha(color), hsv);
        }
        return color;
    }

    private static int[] clampPaletteBrightness(int[] colors) {
        if (colors == null) return null;
        int[] adjusted = new int[colors.length];
        for (int i = 0; i < colors.length; i++) {
            adjusted[i] = clampColorBrightness(colors[i]);
        }
        return adjusted;
    }

    /**
     * Sets palette directly from explicit colors.
     */
    public void setColors(int color1, int color2, int color3) {
        paletteGeneration++;
        radialShaderGeneration = -1;
        ensureFrameCallback();
        int[] adjusted = clampPaletteBrightness(new int[]{color1, color2, color3});
        targetColors[0] = adjusted[0];
        targetColors[1] = adjusted[1];
        targetColors[2] = adjusted[2];
        isLightBackground = computeIsLight(targetColors);
        if (paletteChangeListener != null) {
            paletteChangeListener.onPaletteChanged(targetColors.clone(), isLightBackground);
        }
        invalidate();
    }

    public void setFallbackColors() {
        setColors(FALLBACK_COLORS[0], FALLBACK_COLORS[1], FALLBACK_COLORS[2]);
    }

    public int[] getCurrentColors() {
        return currentColors.clone();
    }

    public int[] getTargetColors() {
        return targetColors.clone();
    }

    public void setColorsImmediate(int[] colors) {
        if (colors == null || colors.length < 3) return;
        paletteGeneration++;
        radialShaderGeneration = -1;
        ensureFrameCallback();
        int[] adjusted = clampPaletteBrightness(colors);
        System.arraycopy(adjusted, 0, currentColors, 0, 3);
        System.arraycopy(adjusted, 0, targetColors, 0, 3);
        isLightBackground = computeIsLight(targetColors);
        if (paletteChangeListener != null) {
            paletteChangeListener.onPaletteChanged(targetColors.clone(), isLightBackground);
        }
        invalidate();
    }

    private void applyTargetPalette(int[] palette) {
        int[] adjusted = clampPaletteBrightness(palette);
        System.arraycopy(adjusted, 0, targetColors, 0, 3);
        isLightBackground = computeIsLight(targetColors);
        if (paletteChangeListener != null) {
            paletteChangeListener.onPaletteChanged(targetColors.clone(), isLightBackground);
        }
        invalidate();
    }

    /**
     * Rebuilds the cached radial shaders when the view size or the palette
     * changed. The shaders are anchored at the origin and moved with a local
     * matrix, so the per frame cost is a matrix update instead of three new
     * gradient objects.
     */
    private void ensureRadialShaders(int w, int h) {
        final int size = Math.max(w, h);
        if (radialShaderSize == size && radialShaderGeneration == paletteGeneration) return;
        radialShaderSize = size;
        radialShaderGeneration = paletteGeneration;

        final float radius = (float) (size * 0.90);
        for (int i = 0; i < 3; i++) {
            int color = currentColors[i];
            int vibrantColor = Color.argb(160, Color.red(color), Color.green(color), Color.blue(color));
            int transparentColor = Color.argb(0, Color.red(color), Color.green(color), Color.blue(color));
            radialGradients[i] = new RadialGradient(
                    0f, 0f, radius,
                    vibrantColor, transparentColor,
                    Shader.TileMode.CLAMP
            );
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        float w = getWidth();
        float h = getHeight();
        if (w <= 0f || h <= 0f) return;

        // 1. Draw translucent base background fill (allows content below to show through blurry like iOS Liquid Glass)
        int color0 = currentColors[0];
        int baseColor = Color.argb(185, Color.red(color0), Color.green(color0), Color.blue(color0));
        basePaint.setColor(baseColor);
        canvas.drawRect(0, 0, w, h, basePaint);

        // 2. Draw 3 floating radial color fields orbiting across phase with additive/screen blending.
        // The shaders are cached and moved with a local matrix. Creating three
        // RadialGradients every frame allocated ~180 shader objects per second,
        // which is a steady source of GC pressure and GPU uploads.
        ensureRadialShaders((int) w, (int) h);
        radialPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.ADD));
        for (int i = 0; i < 3; i++) {
            RadialGradient gradient = radialGradients[i];
            if (gradient == null) continue;
            float cx = (float) (w * (0.5 + 0.42 * Math.sin(phase + i * 2.1)));
            float cy = (float) (h * (0.5 + 0.42 * Math.cos(phase * 0.73 + i * 2.1)));
            radialMatrix.setTranslate(cx, cy);
            gradient.setLocalMatrix(radialMatrix);

            radialPaint.setShader(gradient);
            canvas.drawRect(0, 0, w, h, radialPaint);
        }
        radialPaint.setXfermode(null);

        // 3. Adaptive dimming overlay:
        // When colors are adjusted / bright colors have their brightness lowered directly,
        // no harsh black scrim overlay is needed (0 alpha when bright, subtle 20 when dark).
        int overlayAlpha = isLightBackground ? 0 : 20;
        if (overlayAlpha > 0) {
            overlayPaint.setColor(Color.argb(overlayAlpha, 0, 0, 0));
            canvas.drawRect(0, 0, w, h, overlayPaint);
        }

        // 4. Vignette black shading:
        // When the animated colors are very bright, remove black shading to prevent muddy/dirty contrast.
        // In normal/dark modes, apply subtle soft vignette.
        if (!isLightBackground) {
            float density = getResources().getDisplayMetrics().density;
            float topVignetteHeight;
            float bottomVignetteHeight;
            int topPeakAlpha;
            int bottomPeakAlpha;

            if (vignetteMode == VignetteMode.COLLAPSED || h < 140 * density) {
                // Thin vignette for collapsed mini-player on both top and bottom (top opacity reduced by an additional 15%)
                topVignetteHeight = Math.min(h * 0.28f, 26f * density);
                bottomVignetteHeight = Math.min(h * 0.32f, 30f * density);
                topPeakAlpha = 108;
                bottomPeakAlpha = 180;
            } else {
                // Lower, gentle vignette for expanded & fullscreen player on both top and bottom (top opacity 15% lower)
                topVignetteHeight = Math.min(h * 0.20f, 150f * density);
                bottomVignetteHeight = Math.min(h * 0.24f, 180f * density);
                topPeakAlpha = 148;
                bottomPeakAlpha = 200;
            }

            if (topVignetteHeight > 0) {
                topVignettePaint.setMaskFilter(null);
                topVignettePaint.setShader(new LinearGradient(
                        0, 0, 0, topVignetteHeight,
                        new int[]{
                                Color.argb(topPeakAlpha, 0, 0, 0),
                                Color.argb((int) (topPeakAlpha * 0.70f), 0, 0, 0),
                                Color.argb((int) (topPeakAlpha * 0.38f), 0, 0, 0),
                                Color.argb((int) (topPeakAlpha * 0.12f), 0, 0, 0),
                                Color.TRANSPARENT
                        },
                        new float[]{0f, 0.25f, 0.55f, 0.80f, 1f},
                        Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, w, topVignetteHeight, topVignettePaint);
            }

            if (bottomVignetteHeight > 0) {
                bottomVignettePaint.setMaskFilter(null);
                bottomVignettePaint.setShader(new LinearGradient(
                        0, h - bottomVignetteHeight, 0, h,
                        new int[]{
                                Color.TRANSPARENT,
                                Color.argb((int) (bottomPeakAlpha * 0.12f), 0, 0, 0),
                                Color.argb((int) (bottomPeakAlpha * 0.38f), 0, 0, 0),
                                Color.argb((int) (bottomPeakAlpha * 0.70f), 0, 0, 0),
                                Color.argb(bottomPeakAlpha, 0, 0, 0)
                        },
                        new float[]{0f, 0.20f, 0.45f, 0.75f, 1f},
                        Shader.TileMode.CLAMP));
                canvas.drawRect(0, h - bottomVignetteHeight, w, h, bottomVignettePaint);
            }
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ensureFrameCallback();
    }

    @Override
    protected void onDetachedFromWindow() {
        Choreographer.getInstance().removeFrameCallback(frameCallback);
        lastFrameNanos = 0L;
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        boolean visible = (visibility == VISIBLE);
        if (visible == isWindowVisible) return;
        isWindowVisible = visible;
        if (!visible) {
            // A backgrounded or covered player must not keep asking for frames.
            Choreographer.getInstance().removeFrameCallback(frameCallback);
            lastFrameNanos = 0L;
        } else if (isAnimating) {
            ensureFrameCallback();
        }
    }

    /**
     * Color quantization algorithm ported from Musify Avalonia's Extract method.
     * Uses 32-level color binning and diversity ranking.
     */
    private static int[] extractPalette(@Nullable Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled()) {
            return FALLBACK_COLORS.clone();
        }

        try {
            int width = bitmap.getWidth();
            int height = bitmap.getHeight();
            int stride = Math.max(1, Math.max(width, height) / 64);

            Map<Integer, ColorBin> bins = new HashMap<>();

            for (int y = 0; y < height; y += stride) {
                for (int x = 0; x < width; x += stride) {
                    int c = bitmap.getPixel(x, y);
                    int a = Color.alpha(c);
                    int r = Color.red(c);
                    int g = Color.green(c);
                    int b = Color.blue(c);

                    if (a < 128 || Math.max(r, Math.max(g, b)) < 25) {
                        continue;
                    }

                    int key = ((r / 32) << 6) | ((g / 32) << 3) | (b / 32);
                    ColorBin bin = bins.get(key);
                    if (bin == null) {
                        bin = new ColorBin();
                        bins.put(key, bin);
                    }
                    bin.r += r;
                    bin.g += g;
                    bin.b += b;
                    bin.count++;
                }
            }

            List<ColorBin> rankedBins = new ArrayList<>(bins.values());
            Collections.sort(rankedBins, (o1, o2) -> Long.compare(o2.count, o1.count));

            if (rankedBins.isEmpty()) {
                return FALLBACK_COLORS.clone();
            }

            List<Integer> rankedColors = new ArrayList<>();
            for (ColorBin bin : rankedBins) {
                int r = (int) (bin.r / bin.count);
                int g = (int) (bin.g / bin.count);
                int b = (int) (bin.b / bin.count);
                rankedColors.add(Color.rgb(r, g, b));
            }

            List<Integer> selected = new ArrayList<>();
            selected.add(rankedColors.get(0));

            for (int i = 1; i < rankedColors.size(); i++) {
                int c = rankedColors.get(i);
                int cr = Color.red(c);
                int cg = Color.green(c);
                int cb = Color.blue(c);

                boolean diverseEnough = true;
                for (int s : selected) {
                    int diff = Math.abs(Color.red(s) - cr) +
                               Math.abs(Color.green(s) - cg) +
                               Math.abs(Color.blue(s) - cb);
                    if (diff <= 110) {
                        diverseEnough = false;
                        break;
                    }
                }

                if (diverseEnough) {
                    selected.add(c);
                }

                if (selected.size() == 3) break;
            }

            while (selected.size() < 3) {
                int idx = Math.min(selected.size(), rankedColors.size() - 1);
                selected.add(rankedColors.get(idx));
            }

            return new int[]{selected.get(0), selected.get(1), selected.get(2)};
        } catch (Exception e) {
            return FALLBACK_COLORS.clone();
        }
    }

    private static int mixColor(int a, int b, float t) {
        int ar = Color.red(a), ag = Color.green(a), ab = Color.blue(a);
        int br = Color.red(b), bg = Color.green(b), bb = Color.blue(b);

        int r = Math.round(ar + (br - ar) * t);
        int g = Math.round(ag + (bg - ag) * t);
        int bl = Math.round(ab + (bb - ab) * t);

        return Color.rgb(Math.min(255, Math.max(0, r)),
                         Math.min(255, Math.max(0, g)),
                         Math.min(255, Math.max(0, bl)));
    }

    private static Bitmap decodeSampledBitmap(Context context, String pathOrUri) {
        if (pathOrUri == null || pathOrUri.trim().isEmpty()) return null;
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;

            if (pathOrUri.startsWith("content://") || pathOrUri.startsWith("android.resource://")) {
                Uri uri = Uri.parse(pathOrUri);
                boolean opened = false;
                try (InputStream in = context.getContentResolver().openInputStream(uri)) {
                    if (in != null) {
                        BitmapFactory.decodeStream(in, null, options);
                        opened = true;
                    }
                } catch (Exception ignored) {}

                if (opened && options.outWidth > 0 && options.outHeight > 0) {
                    options.inSampleSize = calculateInSampleSize(options, 64, 64);
                    options.inJustDecodeBounds = false;
                    try (InputStream in = context.getContentResolver().openInputStream(uri)) {
                        return BitmapFactory.decodeStream(in, null, options);
                    } catch (Exception ignored) {}
                }

                // If content uri could not be directly decoded as image, try MediaMetadataRetriever
                try (android.media.MediaMetadataRetriever retriever = new android.media.MediaMetadataRetriever()) {
                    retriever.setDataSource(context, uri);
                    byte[] embedded = retriever.getEmbeddedPicture();
                    if (embedded != null && embedded.length > 0) {
                        options.inJustDecodeBounds = true;
                        BitmapFactory.decodeByteArray(embedded, 0, embedded.length, options);
                        options.inSampleSize = calculateInSampleSize(options, 64, 64);
                        options.inJustDecodeBounds = false;
                        return BitmapFactory.decodeByteArray(embedded, 0, embedded.length, options);
                    }
                } catch (Exception ignored) {}
            } else {
                String path = pathOrUri.startsWith("file://") ? Uri.parse(pathOrUri).getPath() : pathOrUri;
                if (path != null && new File(path).exists()) {
                    BitmapFactory.decodeFile(path, options);
                    if (options.outWidth > 0 && options.outHeight > 0) {
                        options.inSampleSize = calculateInSampleSize(options, 64, 64);
                        options.inJustDecodeBounds = false;
                        return BitmapFactory.decodeFile(path, options);
                    }

                    // Direct file decode didn't yield an image (e.g. it's an MP3 or FLAC file)
                    // Extract embedded ID3/Vorbis cover art
                    try (android.media.MediaMetadataRetriever retriever = new android.media.MediaMetadataRetriever()) {
                        retriever.setDataSource(path);
                        byte[] embedded = retriever.getEmbeddedPicture();
                        if (embedded != null && embedded.length > 0) {
                            options.inJustDecodeBounds = true;
                            BitmapFactory.decodeByteArray(embedded, 0, embedded.length, options);
                            options.inSampleSize = calculateInSampleSize(options, 64, 64);
                            options.inJustDecodeBounds = false;
                            return BitmapFactory.decodeByteArray(embedded, 0, embedded.length, options);
                        }
                    } catch (Exception ignored) {}
                }
            }
        } catch (Throwable ignored) {
            return null;
        }
        return null;
    }

    private static int calculateInSampleSize(BitmapFactory.Options options, int reqWidth, int reqHeight) {
        final int height = options.outHeight;
        final int width = options.outWidth;
        int inSampleSize = 1;

        if (height > reqHeight || width > reqWidth) {
            final int halfHeight = height / 2;
            final int halfWidth = width / 2;
            while ((halfHeight / inSampleSize) >= reqHeight && (halfWidth / inSampleSize) >= reqWidth) {
                inSampleSize *= 2;
            }
        }
        return Math.max(1, inSampleSize);
    }

    private static class ColorBin {
        long r;
        long g;
        long b;
        int count;
    }
}
