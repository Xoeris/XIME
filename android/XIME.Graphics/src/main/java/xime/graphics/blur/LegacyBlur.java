package xime.graphics.blur;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;

import java.util.concurrent.atomic.AtomicInteger;

public class LegacyBlur {
    static final int MAX_RADIUS = 25; // Increased slightly for better look if needed

    // Time available per frame at each refresh rate; a capture too big for it is blurred on a smaller copy.
    public static final long FRAME_BUDGET_120FPS_NS = 8_333_333L;
    public static final long FRAME_BUDGET_90FPS_NS = 11_111_111L;
    public static final long FRAME_BUDGET_60FPS_NS = 16_666_667L;

    private static final int CPU_CORES = Math.max(1, Runtime.getRuntime().availableProcessors());
    // Only sizes the estimate in recommendedDownscaleFactor, which sets how sharp the glass is.
    private static final int BLUR_WORKER_COUNT = Math.max(1, CPU_CORES - 1);

    // Global capture depth tracker for multi-layer blur rendering
    private static final AtomicInteger sCaptureDepth = new AtomicInteger(0);

    public static int getCaptureDepth() {
        return sCaptureDepth.get();
    }

    public static void setCaptureDepth(int depth) {
        sCaptureDepth.set(depth);
    }

    public static int incrementCaptureDepth() {
        return sCaptureDepth.incrementAndGet();
    }

    public static int decrementCaptureDepth() {
        int val = sCaptureDepth.decrementAndGet();
        if (val < 0) {
            sCaptureDepth.set(0);
            return 0;
        }
        return val;
    }

    public static boolean isCapturing() {
        return sCaptureDepth.get() > 0;
    }

    // Caches for instance-based blur to avoid frequent allocations

    // --- Crystal (V2) Fields ------------------------------------------------------
    /**
     * How far the red and blue channels are pulled apart at the edge, as a
     * fraction of the panel. The reference material shows a fringe of a few
     * pixels, so this stays small.
     */
    private static final float CHROMATIC_SHIFT_FACTOR = 0.0015f;
    private static final int MESH_HEIGHT = 24;
    private static final int MESH_WIDTH = 24;
    private static final float TWO_OVER_PI = 0.63661975f;

    private final Paint basePaint;
    private LinearGradient baseShader;
    private final Paint domeFeatherPaint;
    private RadialGradient domeFeatherShader;
    private final Paint glowPaint;
    private final Paint highlightPaint;
    private ThemeMode lastTheme;
    private RadialGradient liquidShader;
    private final Paint maskPaint;
    private final Paint meshPaint;
    private final Paint crystalBackdropPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private android.graphics.BitmapShader crystalBackdropShader;
    private Bitmap crystalBackdropSource;
    private final Paint meshPaintB;
    private final Paint meshPaintR;
    private float[] meshVertices;
    private float[] meshVerticesB;
    private float[] meshVerticesR;
    private final Paint rimInnerPaint;
    private LinearGradient rimInnerShader;
    private final Paint rimPaint;
    private LinearGradient rimShader;
    private final Paint surfaceSheenPaint;
    private LinearGradient surfaceSheenShader;

    private final Matrix crystalShaderMatrix = new Matrix();
    private final RectF crystalLastBounds = new RectF();

    // Cache for applyToBitmap() so we don't rebuild the mesh/gradients every single frame
    private final RectF lastBitmapBounds = new RectF();
    private ThemeMode lastBitmapTheme;
    private int lastBitmapBlurRadius = -1;
    private Bitmap crystalScratchBitmap;

    private static final int BLUR_DOWNSCALE_THRESHOLD = 400;
    private static final int BLUR_DOWNSCALE_FACTOR = 4;

    private long targetFrameBudgetNanos = FRAME_BUDGET_120FPS_NS;

    private final Path bitmapRectPath = new Path();

    private float depthAmount = 0.05f;
    private float distortionAmount = 0.25f;
    private float fluidWarpAmount = 0.025f;
    private float warpFrequency = 0.0f;
    private float saturationAmount = 1.5f;
    private float bevelPlateau = 0.86f;
    private float bevelSteepness = 1.5f;

    private BlurType blurType = BlurType.GLASS;

    /**
     * Defines the type of blur effect to be rendered.
     */
    public enum BlurType {
        /**
         * Original LegacyBlur blur renderer.
         */
        GLASS,
        /**
         * Crystal liquid glass blur renderer.
         */
        CRYSTAL
    }

    /**
     * Theme modes supported by the V2 liquid glass renderer.
     */
    public enum ThemeMode {
        /**
         * Dark theme mode.
         */
        DARK,
        /**
         * Light theme mode.
         */
        LIGHT
    }

    /**
     * Constructs a new LegacyBlur instance and initializes the V2 paint objects.
     */
    public LegacyBlur() {
        this.basePaint = new Paint(1);
        this.basePaint.setStyle(Paint.Style.FILL);

        this.surfaceSheenPaint = new Paint(1);
        this.surfaceSheenPaint.setStyle(Paint.Style.FILL);

        this.highlightPaint = new Paint(1);
        this.highlightPaint.setStyle(Paint.Style.FILL);
        this.highlightPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP));

        this.glowPaint = new Paint(1);
        this.glowPaint.setStyle(Paint.Style.STROKE);

        this.rimPaint = new Paint(1);
        this.rimPaint.setStyle(Paint.Style.STROKE);
        this.rimPaint.setStrokeWidth(1.5f);

        this.rimInnerPaint = new Paint(1);
        this.rimInnerPaint.setStyle(Paint.Style.STROKE);
        this.rimInnerPaint.setStrokeWidth(1.0f);

        this.maskPaint = new Paint(1);
        this.meshPaint = new Paint(3);

        this.domeFeatherPaint = new Paint(1);
        this.domeFeatherPaint.setStyle(Paint.Style.FILL);

        updateColorFilter();

        this.meshPaintR = new Paint(3);
        this.meshPaintR.setAlpha(42);
        this.meshPaintR.setColorFilter(new ColorMatrixColorFilter(new ColorMatrix(new float[]{
                1.0f, 0.0f, 0.0f, 0.0f, 0.0f,
                0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
                0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
                0.0f, 0.0f, 0.0f, 1.0f, 0.0f})));

        this.meshPaintB = new Paint(3);
        this.meshPaintB.setAlpha(42);
        this.meshPaintB.setColorFilter(new ColorMatrixColorFilter(new ColorMatrix(new float[]{
                0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
                0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
                0.0f, 0.0f, 1.0f, 0.0f, 0.0f,
                0.0f, 0.0f, 0.0f, 1.0f, 0.0f})));
    }

    /**
     * Sets the blur type of the glass renderer.
     *
     * @param blurType The blur type to use (V1 or V2).
     */
    public void setBlurType(BlurType blurType) {
        this.blurType = blurType;
    }

    /**
     * Configures the 3D bevel properties for the V2 renderer.
     *
     * @param plateau The width of the flat center plateau.
     * @param steepness The steepness of the bevel edge.
     */
    public void set3DBevel(float plateau, float steepness) {
        this.bevelPlateau = Math.max(0.0f, Math.min(5.0f, plateau));
        this.bevelSteepness = Math.max(0.0f, Math.min(1.0f, steepness));
        this.crystalLastBounds.setEmpty();
    }

    /**
     * Sets the depth effect strength for V2.
     *
     * @param depth The depth factor (0.0f to 1.0f).
     */
    public void setDepthEffect(float depth) {
        this.depthAmount = Math.max(0.0f, Math.min(1.0f, depth));
        this.crystalLastBounds.setEmpty();
    }

    /**
     * Sets the refraction/bevel distortion amount for V2.
     *
     * @param distortion The distortion factor.
     */
    public void setDistortionAmount(float distortion) {
        this.distortionAmount = distortion;
        this.crystalLastBounds.setEmpty();
    }

    /**
     * Sets fluid warp distortion parameters for V2.
     *
     * @param amount The amplitude of the warp.
     * @param frequency The spatial frequency of the warp waves.
     */
    public void setFluidWarp(float amount, float frequency) {
        this.fluidWarpAmount = amount;
        this.warpFrequency = frequency;
        this.crystalLastBounds.setEmpty();
    }

    /**
     * Sets the color saturation boost for the V2 renderer.
     *
     * @param saturation The saturation multiplier.
     */
    public void setSaturation(float saturation) {
        this.saturationAmount = saturation;
        updateColorFilter();
    }

    /**
     * Adjusts V2 distortion based on a blur radius.
     *
     * @param radius The radius value.
     */
    public void setBlurRadius(float radius) {
        this.distortionAmount = 0.15f + (radius / 100f);
        this.crystalLastBounds.setEmpty();
    }

    /**
     * Sets outer glow color and stroke size for V2.
     *
     * @param color The ARGB color of the glow.
     * @param size The stroke width of the glow.
     */
    public void setOuterGlow(int color, float size) {
        this.glowPaint.setColor(color);
        this.glowPaint.setStrokeWidth(size);
    }

    /**
     * Sets the mesh resolution for V2 (retained for compatibility).
     *
     * @param width The mesh width.
     * @param height The mesh height.
     */
    public void setMeshResolution(int width, int height) {
        // Kept for API compatibility
    }

    /**
     * Sets the target frame budget in nanoseconds for the V2 blur pipeline.
     *
     * @param frameBudgetNanos The frame budget limit.
     */
    public void setTargetFrameBudgetNanos(long frameBudgetNanos) {
        this.targetFrameBudgetNanos = frameBudgetNanos > 0 ? frameBudgetNanos : LegacyBlur.FRAME_BUDGET_120FPS_NS;
    }

    /**
     * Draws the blur effect on the canvas using either the V1 or V2 renderer based on the current blur type.
     */
    public void draw(Canvas canvas, RectF bounds, Path clipPath, Bitmap displayBitmap,
                     Matrix shaderMatrix, Paint bitmapPaint, Paint tintPaint,
                     Paint noisePaint, Paint highlightPaint, Paint strokePaint,
                     boolean showHighlight, boolean showBorder, float cornerRadius,
                     float hX, float hY, ThemeMode theme) {
        if (blurType == BlurType.CRYSTAL) {
            drawLiquidGlass(canvas, displayBitmap, bounds, clipPath, cornerRadius, hX, hY, theme);
        } else {
            drawV1(canvas, bounds, clipPath, displayBitmap, shaderMatrix, bitmapPaint,
                   tintPaint, noisePaint, highlightPaint, strokePaint, showHighlight, showBorder);
        }
    }

    /**
     * @deprecated Use the unified {@link #draw(Canvas, RectF, Path, Bitmap, Matrix, Paint, Paint, Paint, Paint, Paint, boolean, boolean, float, float, float, ThemeMode)} instead.
     */
    @Deprecated
    public void draw(Canvas canvas, RectF bounds, Path clipPath, Bitmap displayBitmap, Matrix shaderMatrix, Paint bitmapPaint, Paint tintPaint, Paint noisePaint, Paint highlightPaint, Paint strokePaint, boolean showHighlight, boolean showBorder) {
        drawV1(canvas, bounds, clipPath, displayBitmap, shaderMatrix, bitmapPaint, tintPaint, noisePaint, highlightPaint, strokePaint, showHighlight, showBorder);
    }

    private void drawV1(Canvas canvas, RectF bounds, Path clipPath, Bitmap displayBitmap, Matrix shaderMatrix, Paint bitmapPaint, Paint tintPaint, Paint noisePaint, Paint highlightPaint, Paint strokePaint, boolean showHighlight, boolean showBorder) {
        if (displayBitmap != null && !displayBitmap.isRecycled() && bitmapPaint.getShader() != null) {
            shaderMatrix.setScale(bounds.width() / displayBitmap.getWidth(), bounds.height() / displayBitmap.getHeight());
            bitmapPaint.getShader().setLocalMatrix(shaderMatrix);
            canvas.drawPath(clipPath, bitmapPaint);
        }
        canvas.drawPath(clipPath, tintPaint);
        canvas.drawPath(clipPath, noisePaint);

        if (showHighlight && highlightPaint != null) {
            canvas.drawPath(clipPath, highlightPaint);
        }
        if (showBorder && strokePaint != null) {
            canvas.drawPath(clipPath, strokePaint);
        }
    }

    /**
     * Draws the backdrop through the glass.
     *
     * <p>The backdrop is drawn as it is. The lens of the reference material
     * was tried here and taken back out: it needs a mesh, and the mesh was
     * never stable enough to ship - it pulled content in from all over the
     * screen and the panels came out smeared. The crystal style draws the
     * same glass as the plain one.
     *
     * @param blurredBackground The blurred capture of what is behind the panel.
     */
    public void drawLiquidGlass(Canvas canvas, Bitmap blurredBackground, RectF bounds, Path clipPath, float cornerRadius, float hX, float hY, ThemeMode theme) {
        if (bounds.width() <= 0 || bounds.height() <= 0) return;
        if (blurredBackground == null || blurredBackground.isRecycled()) return;
        if (this.crystalBackdropShader == null || this.crystalBackdropSource != blurredBackground) {
            this.crystalBackdropShader = new android.graphics.BitmapShader(blurredBackground,
                    Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            this.crystalBackdropSource = blurredBackground;
        }
        final int save = canvas.save();
        canvas.clipPath(clipPath);
        this.crystalBackdropPaint.setShader(this.crystalBackdropShader);
        canvas.drawPath(clipPath, this.crystalBackdropPaint);
        canvas.restoreToCount(save);
    }


    private void updateMesh(RectF bounds) {
        int vertCount = (MESH_WIDTH + 1) * (MESH_HEIGHT + 1);
        int arrayLen = vertCount * 2;

        if (this.meshVertices == null || this.meshVertices.length != arrayLen) {
            this.meshVertices = new float[arrayLen];
            this.meshVerticesR = new float[arrayLen];
            this.meshVerticesB = new float[arrayLen];
        }

        float w = bounds.width();
        float h = bounds.height();
        float cX = bounds.centerX();
        float cY = bounds.centerY();
        float halfW = w * 0.5f;
        float halfH = h * 0.5f;
        float baseShift = CHROMATIC_SHIFT_FACTOR * w;

        int idx = 0;
        for (int row = 0; row <= MESH_HEIGHT; row++) {
            float fy0 = bounds.top + (row * h / MESH_HEIGHT);
            for (int col = 0; col <= MESH_WIDTH; col++) {
                float fx0 = bounds.left + (col * w / MESH_WIDTH);
                float dx = fx0 - cX;
                float dy = fy0 - cY;
                float dist = (float) Math.sqrt(dx * dx + dy * dy);

                float fx = fx0;
                float fy = fy0;
                float edgeWeight = 0.0f;

                if (dist > 1.0E-4f) {
                    float absDx = Math.abs(dx);
                    float absDy = Math.abs(dy);
                    float tx = absDx > 1.0E-4f ? halfW / absDx : Float.MAX_VALUE;
                    float ty = absDy > 1.0E-4f ? halfH / absDy : Float.MAX_VALUE;
                    float tBorder = Math.min(tx, ty);
                    float maxRayDist = dist * tBorder;

                    float normDist = Math.min(1.0f, dist / maxRayDist);
                    float clampedU = Math.min(normDist, 0.99999f);
                    float sphericalU = (float) Math.asin(clampedU) * TWO_OVER_PI;

                    // The lens. The glass has thickness, so the content near
                    // the edge is bent and pulled towards the middle, and the
                    // middle is magnified a little. The bend lives in a band
                    // along the edge and is gone well before the middle of the
                    // panel, which is what the reference material does: the
                    // wallpaper outside the panel is straight, and it kinks as
                    // it crosses the edge.
                    final float bevelProgress = Math.max(0.0f, Math.min(1.0f,
                            (normDist - this.bevelPlateau) / (1.0f - this.bevelPlateau)));
                    // Smoothstep, so the band has no edge of its own.
                    final float bend = bevelProgress * bevelProgress * (3.0f - 2.0f * bevelProgress);

                    // How far the content is pulled in, as a fraction of the
                    // panel, and the slight magnification in the middle.
                    final float pull = this.distortionAmount * bend * 0.12f * this.bevelSteepness;
                    final float bulge = this.depthAmount * (1.0f - sphericalU) * 0.5f;
                    final float scale = 1.0f - pull + bulge;

                    edgeWeight = bend;

                    float bulgedX = cX + (dx * scale);
                    float bulgedY = cY + (dy * scale);

                    float normX = dx / halfW;
                    float normY = dy / halfH;
                    float waveEnvelope = (float) Math.sin(normDist * Math.PI);
                    float warpX = (float) Math.sin(normY * Math.PI * this.warpFrequency) * w * this.fluidWarpAmount * waveEnvelope;
                    float warpY = (float) Math.cos(normX * Math.PI * this.warpFrequency) * h * this.fluidWarpAmount * waveEnvelope;

                    fx = bulgedX + warpX;
                    fy = bulgedY + warpY;
                }

                float distShift = baseShift * edgeWeight;
                this.meshVertices[idx] = fx;
                this.meshVertices[idx + 1] = fy;
                this.meshVerticesR[idx] = fx - distShift;
                this.meshVerticesR[idx + 1] = fy;
                this.meshVerticesB[idx] = fx + distShift;
                this.meshVerticesB[idx + 1] = fy;

                idx += 2;
            }
        }
    }


    private void rebuildShaders(RectF bounds, ThemeMode theme) {
        int baseTop = theme == ThemeMode.DARK ? Color.argb(13, 255, 255, 255) : Color.argb(95, 230, 233, 238);
        int baseBottom = theme == ThemeMode.DARK ? Color.argb(3, 255, 255, 255) : Color.argb(45, 215, 220, 228);
        this.baseShader = new LinearGradient(bounds.left, bounds.top, bounds.left, bounds.bottom, baseTop, baseBottom, Shader.TileMode.CLAMP);
        this.basePaint.setShader(this.baseShader);

        int sheenColor = Color.argb(theme == ThemeMode.DARK ? 8 : 75, 255, 255, 255);
        this.surfaceSheenShader = new LinearGradient(bounds.left, bounds.top, bounds.right, bounds.bottom,
                new int[]{sheenColor, 0}, new float[]{0.0f, 0.55f}, Shader.TileMode.CLAMP);
        this.surfaceSheenPaint.setShader(this.surfaceSheenShader);

        int rimBright = theme == ThemeMode.DARK ? Color.argb(180, 255, 255, 255) : Color.argb(230, 255, 255, 255);
        int rimDim = Color.argb(theme == ThemeMode.DARK ? 15 : 60, 255, 255, 255);
        this.rimShader = new LinearGradient(bounds.left, bounds.top, bounds.right, bounds.bottom,
                new int[]{rimBright, 0, rimDim}, new float[]{0.0f, 0.5f, 1.0f}, Shader.TileMode.CLAMP);
        this.rimPaint.setShader(this.rimShader);

        int innerDark = Color.argb(theme == ThemeMode.DARK ? 90 : 50, 0, 0, 0);
        this.rimInnerShader = new LinearGradient(bounds.left, bounds.top, bounds.right, bounds.bottom,
                new int[]{0, innerDark}, new float[]{0.45f, 1.0f}, Shader.TileMode.CLAMP);
        this.rimInnerPaint.setShader(this.rimInnerShader);

        float hRadius = Math.max(bounds.width(), bounds.height()) * 0.75f;
        int hColor = Color.argb(theme == ThemeMode.DARK ? 12 : 80, 255, 255, 255);
        this.liquidShader = new RadialGradient(0.0f, 0.0f, hRadius, hColor, Color.TRANSPARENT, Shader.TileMode.CLAMP);
        this.highlightPaint.setShader(this.liquidShader);

        float fRadius = (float) Math.sqrt(bounds.width() * bounds.width() + bounds.height() * bounds.height()) * 0.5f;
        int fEdge = theme == ThemeMode.DARK ? Color.argb(70, 0, 0, 0) : Color.argb(30, 180, 185, 195);
        this.domeFeatherShader = new RadialGradient(bounds.centerX(), bounds.centerY(), fRadius,
                new int[]{0, 0, fEdge}, new float[]{0.0f, 0.68f, 1.0f}, Shader.TileMode.CLAMP);
        this.domeFeatherPaint.setShader(this.domeFeatherShader);
    }


    private void updateColorFilter() {
        // The backdrop is drawn exactly as it was captured, the same way the
        // plain glass draws it. A saturation boost on top of that turned the
        // panel into a coloured slab.
        this.meshPaint.setColorFilter(null);
    }

    /**
     * Applies stack blur and V2 mesh distortion to the given bitmap.
     *
     * @param bitmap The mutable bitmap to modify in place.
     * @param blurRadius The radius of the stack blur pass.
     * @param x Unused position coordinate.
     * @param y Unused position coordinate.
     * @param theme The theme mode to use for rendering overlays.
     */
    public void applyToBitmap(Bitmap bitmap, int blurRadius, int x, int y, ThemeMode theme) {
        if (bitmap == null || bitmap.isRecycled()) return;
        if (bitmap.isMutable()) {
            int w = bitmap.getWidth();
            int h = bitmap.getHeight();

            // 1. Apply stack blur using the local blurRealtime method
            this.blurRealtime(bitmap, blurRadius, this.targetFrameBudgetNanos);

            // 2. Apply mesh distortion by drawing the bitmap onto itself via a reused scratch buffer
            RectF bounds = new RectF(0, 0, w, h);
            if (this.crystalScratchBitmap == null || this.crystalScratchBitmap.isRecycled()
                    || this.crystalScratchBitmap.getWidth() != w || this.crystalScratchBitmap.getHeight() != h) {
                if (this.crystalScratchBitmap != null && !this.crystalScratchBitmap.isRecycled()) {
                    this.crystalScratchBitmap.recycle();
                }
                this.crystalScratchBitmap = bitmap.copy(bitmap.getConfig(), true);
            } else {
                Canvas copyCanvas = new Canvas(this.crystalScratchBitmap);
                copyCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);
                copyCanvas.drawBitmap(bitmap, 0, 0, null);
            }

            Canvas canvas = new Canvas(bitmap);
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);

            ThemeMode activeTheme = theme != null ? theme : ThemeMode.LIGHT;
            boolean boundsChanged = !bounds.equals(this.lastBitmapBounds);
            boolean themeChanged = activeTheme != this.lastBitmapTheme;
            boolean radiusChanged = blurRadius != this.lastBitmapBlurRadius;
            if (boundsChanged || themeChanged || this.meshVertices == null) {
                updateMesh(bounds);
                rebuildShaders(bounds, activeTheme);
                this.bitmapRectPath.reset();
                this.bitmapRectPath.addRect(bounds, Path.Direction.CW);
                this.lastBitmapBounds.set(bounds);
                this.lastBitmapTheme = activeTheme;
                this.lastBitmapBlurRadius = blurRadius;
            } else if (radiusChanged) {
                this.lastBitmapBlurRadius = blurRadius;
            }

            // Draw distorted mesh using old logic order (R, B, then Main)
            canvas.drawBitmapMesh(this.crystalScratchBitmap, MESH_WIDTH, MESH_HEIGHT, this.meshVerticesR, 0, null, 0, this.meshPaintR);
            canvas.drawBitmapMesh(this.crystalScratchBitmap, MESH_WIDTH, MESH_HEIGHT, this.meshVerticesB, 0, null, 0, this.meshPaintB);
            canvas.drawBitmapMesh(this.crystalScratchBitmap, MESH_WIDTH, MESH_HEIGHT, this.meshVertices, 0, null, 0, this.meshPaint);

            // Add overlays
            canvas.drawPath(this.bitmapRectPath, this.domeFeatherPaint);
            canvas.drawPath(this.bitmapRectPath, this.basePaint);
            canvas.drawPath(this.bitmapRectPath, this.surfaceSheenPaint);
        }
    }

    /**
     * Releases cached resources such as the V2 scratch bitmap.
     */
    public void release() {
        if (this.crystalScratchBitmap != null && !this.crystalScratchBitmap.isRecycled()) {
            this.crystalScratchBitmap.recycle();
        }
        this.crystalScratchBitmap = null;
    }

    /** Stack blur in place, in C++ ({@code native/blur}). */
    public void blur(Bitmap bitmap, int radius) {
        NativeBlur.blur(bitmap, radius, 1);
    }

    /**
     * Blurs at a scale chosen for the time available: see {@link #recommendedDownscaleFactor}.
     */
    public void blurRealtime(Bitmap bitmap, int radius, long frameBudgetNanos) {
        int scale = bitmap == null || bitmap.isRecycled() || frameBudgetNanos <= 0 ? 1
                : recommendedDownscaleFactor(bitmap.getWidth(), bitmap.getHeight(), frameBudgetNanos);
        NativeBlur.blur(bitmap, radius, scale);
    }

    /**
     * Blurs at a scale that was chosen earlier.
     *
     * <p>The scale must not change from one frame to the next. It decides how
     * sharp the backdrop is, and a backdrop that changes sharpness while the
     * content behind it moves reads as a flicker. Whatever the frame is doing,
     * the glass has to keep the same resolution.
     *
     * @param scale How much to downscale before blurring. 1 means no
     *               downscaling.
     * @return A hash of the bitmap as it was given, to tell whether anything changed; 0 if nothing was done.
     */
    public long blurAtScale(Bitmap bitmap, int radius, int scale) {
        return NativeBlur.blur(bitmap, radius, scale);
    }

    /**
     * Estimates how much to downscale so the blur (parallelized across
     * {@link #BLUR_WORKER_COUNT} workers) fits inside {@code frameBudgetNanos}. This is a
     * throughput estimate, not a hard guarantee - thermal throttling and other UI-thread
     * work still apply - but it's grounded in the same O(w*h) cost model the blur actually
     * has, split across the same worker count actually used at blur time.
     */
    public static int recommendedDownscaleFactor(int width, int height, long frameBudgetNanos) {
        if (width <= 0 || height <= 0 || frameBudgetNanos <= 0) return 1;

        // Conservative empirical throughput for the inner stack-blur loop on a mid-range
        // core: ~45M pixel-passes/sec per worker (two passes - horizontal + vertical - per
        // pixel, buffer-reuse, no allocation). Downscaling is the safety margin, not a
        // precise predictor, so this only needs to be right to within a factor of ~2.
        final long pixelPassesPerSecondPerWorker = 45_000_000L;
        int workers = BLUR_WORKER_COUNT;
        long budgetPixelPasses = (frameBudgetNanos * pixelPassesPerSecondPerWorker * workers) / 1_000_000_000L;
        long neededPixelPasses = (long) width * height * 2L;

        if (neededPixelPasses <= budgetPixelPasses || budgetPixelPasses <= 0) return 1;

        double ratio = (double) neededPixelPasses / (double) budgetPixelPasses;
        // Area scales with the square of the linear downscale factor.
        int scale = (int) Math.ceil(Math.sqrt(ratio));
        return Math.max(1, Math.min(scale, 8));
    }

    public static void stackBlur(Bitmap bitmap, int radius) {
        NativeBlur.blur(bitmap, radius, 1);
    }

    public static void scaledStackBlur(Bitmap bitmap, int radius, int scale) {
        NativeBlur.blur(bitmap, radius, scale);
    }
}
