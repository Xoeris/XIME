package xime.ui.layout;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.RadialGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;

import java.lang.reflect.Method;
import java.util.Random;

import xime.R;
import xime.core.theme.ThemeManager;

import xime.graphics.blur.AdaptiveBlur;
import xime.graphics.blur.LegacyBlur;
import xime.graphics.shader.rim.RimShader;
import xime.ui.manager.BlurManager;

public class BlurLayout extends Layout {
    private LegacyBlur.ThemeMode activeTheme;
    private ThemeMode mManualThemeMode = ThemeMode.AUTO;
    private final Paint bitmapPaint;
    private int blurIntervalMs = 16;
    private float blurRadius = 15.0f;
    private View blurRootView;
    private View[] excludedContentViews;
    private View[] excludedLayers;
    private boolean excludeOtherBlurLayouts = true;
    private BitmapShader blurShader;
    private BlurType blurType = BlurType.GLASS;
    private BlurManager blurManager;
    private Bitmap blurredBackground;
    private float bottomLeftRadius;
    private float bottomRightRadius;
    private Canvas captureCanvas;
    private float captureScale = 0.25f;
    /** The capture scale the blur radius is calibrated against. */
    private static final float CAPTURE_SCALE_BASE = 0.25f;
    private final Path clipPath = new Path();
    private final Path outsideClipPath = new Path();
    private final Paint cornerMaskPaint = createCornerMaskPaint();
    private boolean clipPathDirty = true;
    private final float[] cornerRadii = new float[8];
    private final float[] rimCornerRadii = new float[8];
    public final LegacyBlur crystal = new LegacyBlur();
    public final AdaptiveBlur adaptive = new AdaptiveBlur();
    private final Paint glassTintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** GPU shader applies the highlight curve without copying/rewriting bitmap pixels. */
    private final Paint brightBackdropTonePaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    /** Lightweight API 23-32 fallback: one translucent overlay based on sparse samples. */
    private final Paint fallbackBrightShadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int fallbackBrightShadeAlpha;
    private RuntimeShader brightBackdropRuntimeShader;
    /**
     * Tone of the blurred backdrop. Glass (crystal == 0) only dims bright pixels. Crystal follows the Voltrix
     * compositor's Liquid Glass body: UIVibrancy saturation, a faint sky sheen and the auto-darken, which averages the
     * brightness over a wide 3x3 neighbourhood (so text under the glass does not mottle it) and ramps in
     * continuously above 0.55, so a near-white backdrop never turns the light text on the panel unreadable.
     */
    private static final String BRIGHT_BACKDROP_TONE_SHADER =
            "uniform shader content;" +
            "uniform float darken;" +
            "uniform float crystal;" +
            "uniform float reach;" +
            "half4 main(float2 p) {" +
            "  half4 c = content.eval(p);" +
            "  if (crystal > 0.5) {" +
            "    half l = dot(c.rgb, half3(0.299, 0.587, 0.114));" +
            "    c.rgb = mix(half3(l), c.rgb, 1.32);" +
            "    c.rgb = mix(c.rgb, half3(0.94, 0.97, 1.0), 0.045) + half3(0.02);" +
            "    float around = 0.0;" +
            "    for (int i = -1; i <= 1; i++) {" +
            "      for (int j = -1; j <= 1; j++) {" +
            "        around += dot(content.eval(p + float2(float(i), float(j)) * reach).rgb, half3(0.299, 0.587, 0.114));" +
            "      }" +
            "    }" +
            "    c.rgb *= 1.0 - 0.62 * smoothstep(0.55, 0.95, around / 9.0);" +
            "    return c;" +
            "  }" +
            "  half y = dot(c.rgb, half3(0.2126, 0.7152, 0.0722));" +
            "  half t = clamp((y - 0.52) / 0.48, 0.0, 1.0);" +
            "  half curve = t * t * (3.0 - 2.0 * t);" +
            "  c.rgb *= 1.0 - darken * curve;" +
            "  return c;" +
            "}";
    /** Voltrix Crystal bevel: bright key light top-left and a glossy rim glow bottom-right, so every edge shines. */
    private final RimShader crystalRimShader = new RimShader().setLightProfile(1.0f, 0.80f, 0.65f, 0.75f);
    private final RimShader rimShader = new RimShader().setLightProfile(0.50f, 0.35f, 0.15f, 0.05f);
    /** The corner profile is kept for the existing public setBevelProfile API. */
    private float bevelTopLeft = 0.50f;
    private float bevelTopRight = 0.35f;
    private float bevelBottomLeft = 0.15f;
    private float bevelBottomRight = 0.05f;
    private boolean isCapturing = false;
    private long lastBlurTime = 0L;
    /** Reused so that a capture does not allocate on every refresh. */
    private final int[] captureTargetLoc = new int[2];
    private final int[] captureMyLoc = new int[2];
    /** The scale the blur runs at, fixed when the capture is made. */
    private int blurCaptureScale = 1;
    /** What the last capture looked like before blurring; 0 when there is none. */
    private long lastCaptureHash = 0;
    private boolean pauseUpdates = false;
    private final RectF rectF = new RectF();
    private final Matrix shaderMatrix = new Matrix();
    private boolean showBorder = true;
    /**
     * Whether the bevel around the panel is drawn.
     *
     * <p>A panel that fills the screen has no edge of its own to catch the
     * light, so there is nothing for the bevel to describe there.
     */
    private boolean highlightsEnabled = true;
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** ThemeManager listener — held as a field so we can remove it in onDetachedFromWindow. */
    private final ThemeManager.OnThemeChangedListener mThemeListener = mode -> {
        if (mManualThemeMode == ThemeMode.AUTO) {
            updateTheme(mode == ThemeManager.Mode.DARK ? LegacyBlur.ThemeMode.DARK : LegacyBlur.ThemeMode.LIGHT);
            notifyChildrenThemeRefresh();
            invalidate();
        }
    };
    private final BlurManager.OnBlurChangedListener mBlurChangedListener = isBlurDisabled -> {
        // The style may have changed with it, so the cached answer is dropped.
        this.crystalStyle = null;
        if (isBlurDisabled) {
            recycleBlur();
        }
        invalidate();
    };
    /** The cached answer of {@link #isCrystalStyle()}. */
    private Boolean crystalStyle = null;
    private float topLeftRadius;
    private float topRightRadius;
    private BlurCallback blurCallback;
    /** API 31+: the backdrop as a display list that the GPU blurs; null while the bitmap path is in use. */
    private RenderNode backdropNode;
    /** Every attached panel, so a capture can tell which branches of the screen hold one. UI thread only. */
    private static final java.util.List<BlurLayout> ATTACHED = new java.util.ArrayList<>();
    private int backdropWidth;
    private int backdropHeight;
    private float backdropRadius = -1f;
    private float backdropDarken = -1f;
    private float backdropCrystal = -1f;

    private final ViewTreeObserver.OnPreDrawListener preDrawListener = new ViewTreeObserver.OnPreDrawListener() {
        @Override
        public boolean onPreDraw() {
            if (blurManager != null && blurManager.isBlurDisabled()) {
                return true;
            }
            if (isShown() && getVisibility() == VISIBLE && !isCapturing && !pauseUpdates) {
                // Recording costs little and happens only in frames that are being drawn anyway, so no throttle.
                if (usesGpuBackdrop()) {
                    refreshBlur();
                    return true;
                }
                long currentTime = System.currentTimeMillis();
                if (currentTime - lastBlurTime >= blurIntervalMs) {
                    lastBlurTime = currentTime;
                    refreshBlur();
                }
            }
            return true;
        }
    };

    public enum BlurType {
        GLASS,
        CRYSTAL,
        NONE
    }

    public enum ThemeMode {
        DARK,
        LIGHT,
        AUTO
    }

    public BlurLayout(Context context) {
        super(context);
        this.bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        init(context, null, 0);
    }

    public BlurLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
        this.bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        init(context, attrs, 0);
    }

    public BlurLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        this.bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        init(context, attrs, defStyleAttr);
    }

    public BlurLayout(android.view.View rootView, android.os.Handler handler) {
        this(rootView.getContext());
        this.blurRootView = rootView;
    }

    private float getSafeDimensionOrFloat(TypedArray a, int index, float defaultValue) {
        if (!a.hasValue(index)) return defaultValue;
        TypedValue tv = new TypedValue();
        a.getValue(index, tv);
        if (tv.type == TypedValue.TYPE_DIMENSION) {
            return a.getDimension(index, defaultValue);
        } else if (tv.type == TypedValue.TYPE_FLOAT || tv.type == TypedValue.TYPE_INT_DEC) {
            return a.getFloat(index, defaultValue);
        }
        try {
            return a.getDimension(index, defaultValue);
        } catch (Exception e) {
            try {
                return a.getFloat(index, defaultValue);
            } catch (Exception ex) {
                return defaultValue;
            }
        }
    }

    /**
     * Re-applies the device profile to the blur pipeline. A hot device or power
     * saver mode forces the cheap, cached blur instead of the live one.
     */
    private void applyDeviceTier() {
        if (adaptive == null) return;
        AdaptiveBlur.DeviceTier tier;
        switch (xime.graphics.perf.DeviceProfile.getBlurTierCap()) {
            case LOW:
                tier = AdaptiveBlur.DeviceTier.LOW;
                break;
            case MID:
                tier = AdaptiveBlur.DeviceTier.MID;
                break;
            default:
                tier = AdaptiveBlur.DeviceTier.HIGH;
                break;
        }
        adaptive.setDeviceTierOverride(tier);
        adaptive.invalidateResultCache();
    }

    private final xime.graphics.perf.DeviceProfile.Listener mDeviceProfileListener =
            () -> applyDeviceTier();

    private void init(Context context, AttributeSet attrs, int defStyleAttr) {        setWillNotDraw(false);
        setLayerType(LAYER_TYPE_HARDWARE, null);
        configureBrightBackdropEffect();
        this.blurManager = new BlurManager(context);

        // Calibrate the device tier (RAM class, core count, Android version) so a
        // low end device with plenty of cores still gets the cheap blur path.
        xime.graphics.blur.AdaptiveBlur.init(context);
        applyDeviceTier();

        if (Layout.isLowEndDevice(context)) {
            this.blurIntervalMs = 64;
            this.captureScale = 0.15f;
        }

        // Follow the device profile so a hot or power saving device drops to the
        // cheap blur path instead of cooking itself.
        xime.graphics.perf.DeviceProfile.addListener(mDeviceProfileListener);

        TypedArray a = context.obtainStyledAttributes(attrs, xime.graphics.R.styleable.BlurView, defStyleAttr, 0);
        try {
            int blurTypeOrdinal = a.getInteger(xime.graphics.R.styleable.BlurView_xoerisBlurType, 0);
            this.blurType = (blurTypeOrdinal >= 0 && blurTypeOrdinal < BlurType.values().length) ? BlurType.values()[blurTypeOrdinal] : BlurType.GLASS;
            this.blurRadius = getSafeDimensionOrFloat(a, xime.graphics.R.styleable.BlurView_xoerisBlurRadius, 15.0f);
            float cornerRadius = getSafeDimensionOrFloat(a, xime.graphics.R.styleable.BlurView_xoerisCornerRadius, dp(32.0f));
            this.topLeftRadius = getSafeDimensionOrFloat(a, xime.graphics.R.styleable.BlurView_xoerisTopLeftCornerRadius, cornerRadius);
            this.topRightRadius = getSafeDimensionOrFloat(a, xime.graphics.R.styleable.BlurView_xoerisTopRightCornerRadius, cornerRadius);
            this.bottomLeftRadius = getSafeDimensionOrFloat(a, xime.graphics.R.styleable.BlurView_xoerisBottomLeftCornerRadius, cornerRadius);
            this.bottomRightRadius = getSafeDimensionOrFloat(a, xime.graphics.R.styleable.BlurView_xoerisBottomRightCornerRadius, cornerRadius);
            this.showBorder = a.getBoolean(xime.graphics.R.styleable.BlurView_xoerisShowBorder, true);
            this.excludeOtherBlurLayouts = a.getBoolean(xime.graphics.R.styleable.BlurView_xoerisExcludeOtherBlurLayouts, true);
            
            int themeModeOrdinal = a.getInteger(xime.graphics.R.styleable.BlurView_xoerisThemeMode, 2); // default to AUTO
            this.mManualThemeMode = ThemeMode.values()[themeModeOrdinal];
        } finally {
            a.recycle();
        }

        this.strokePaint.setStyle(Paint.Style.STROKE);
        this.strokePaint.setStrokeWidth(dp(1.0f));
        updateCornerRadii();

        if (mManualThemeMode == ThemeMode.AUTO) {
            // Use ThemeManager if already initialised; fall back to direct uiMode read if init
            // hasn't been called yet (e.g. during layout inflation in tests or preview).
            boolean darkAtInit;
            try {
                darkAtInit = ThemeManager.get().isDark();
            } catch (IllegalStateException e) {
                int nightMode = context.getResources().getConfiguration().uiMode
                        & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
                darkAtInit = nightMode == android.content.res.Configuration.UI_MODE_NIGHT_YES;
            }
            updateTheme(darkAtInit ? LegacyBlur.ThemeMode.DARK : LegacyBlur.ThemeMode.LIGHT);
        } else {
            updateTheme(mManualThemeMode == ThemeMode.DARK ? LegacyBlur.ThemeMode.DARK : LegacyBlur.ThemeMode.LIGHT);
        }
    }

    private void configureBrightBackdropEffect() {
        if (Build.VERSION.SDK_INT < 33) return;
        try {
            brightBackdropRuntimeShader = new RuntimeShader(BRIGHT_BACKDROP_TONE_SHADER);
        } catch (RuntimeException ignored) {
            // Keep the blur functional on devices whose GPU cannot compile this shader.
            brightBackdropRuntimeShader = null;
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ATTACHED.add(this);
        getViewTreeObserver().addOnPreDrawListener(this.preDrawListener);
        BlurManager.addListener(this.mBlurChangedListener);
        // Sync to the current ThemeManager state on attach, then subscribe for live updates.
        try {
            ThemeManager tm = ThemeManager.get();
            updateTheme(tm.isDark() ? LegacyBlur.ThemeMode.DARK : LegacyBlur.ThemeMode.LIGHT);
            tm.addListener(mThemeListener);
        } catch (IllegalStateException ignored) {
            // ThemeManager not yet initialised — theme stays at the value set during init().
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        ATTACHED.remove(this);
        getViewTreeObserver().removeOnPreDrawListener(this.preDrawListener);
        BlurManager.removeListener(this.mBlurChangedListener);
        try {
            ThemeManager.get().removeListener(mThemeListener);
        } catch (IllegalStateException ignored) {}
        recycleBlur();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        // Clear old geometry even when the view temporarily loses its size.
        this.rectF.set(0.0f, 0.0f, Math.max(0, w), Math.max(0, h));
        updateCornerRadii();
    }

    @Override
    public void draw(Canvas canvas) {
        if (this.isCapturing) return;
        // A sibling or parent BlurLayout is currently capturing the background.
        // Skip drawing entirely during capture without mutating View visibility,
        // preventing layout invalidation loops and glowing repaint artifacts.
        // One with blur switched off is a plain container, such as the media viewer's page: its content belongs in
        // the backdrop, or a popup over it blurs nothing.
        if (sGlassCaptureDepth > 0 && this.excludeOtherBlurLayouts && this.blurType != BlurType.NONE) {
            return;
        }
        ensureClipGeometry();
        if (this.rectF.isEmpty()) return;
        // A panel without rounded corners has nothing to mask, and the layer
        // the mask needs is the size of the panel. A panel that fills the
        // screen would pay for that layer on every frame.
        final boolean rounded = this.topLeftRadius > 0f || this.topRightRadius > 0f
                || this.bottomLeftRadius > 0f || this.bottomRightRadius > 0f;
        if (!rounded) {
            super.draw(canvas);
            return;
        }
        // Mask the completed panel, including its background and children.
        // clipPath alone does not provide a consistently antialiased boundary
        // on hardware canvases. The bounded layer keeps DST_OUT local to us.
        int layer = canvas.saveLayer(this.rectF, null);
        try {
            super.draw(canvas);
            canvas.drawPath(this.outsideClipPath, this.cornerMaskPaint);
        } finally {
            canvas.restoreToCount(layer);
        }
    }

    private static Paint createCornerMaskPaint() {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.BLACK);
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        return paint;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (getWidth() <= 0 || getHeight() <= 0) return;
        ensureClipGeometry();

        // Render 100% transparently during capture if not skipped
        if (sGlassCaptureDepth > 0) {
            return;
        }

        // Two blurs live side by side.
        //
        // Crystal draws the whole composite: the backdrop as it is, the flat
        // wash over it and the bevel that runs around the panel.
        //
        // Glass draws the plain blurred backdrop with the shared XIME rim.
        final boolean composite = isCrystalStyle();

        if (this.blurManager != null && this.blurManager.isBlurDisabled()) {
            // No backdrop to refract, but the panel should still read as glass
            // rather than as a flat rectangle.
            drawGlassTint(canvas);
            drawGlassHighlights(canvas, composite ? 1f : 0.10f);
            return;
        }

        if (this.blurType != BlurType.NONE && usesGpuBackdrop() && canvas.isHardwareAccelerated()
                && this.backdropNode != null && this.backdropNode.hasDisplayList()) {
            canvas.save();
            canvas.clipPath(this.clipPath);
            // Stretched from the captured size, so a panel that grows while updates are paused stays covered.
            canvas.scale(getWidth() / (this.backdropWidth * this.captureScale),
                    getHeight() / (this.backdropHeight * this.captureScale));
            canvas.drawRenderNode(this.backdropNode);
            canvas.restore();
            if (composite) drawGlassTint(canvas);
            drawGlassHighlights(canvas, composite ? 1f : 0.10f);
            return;
        }

        if (this.blurType != BlurType.NONE && this.blurredBackground != null && !this.blurredBackground.isRecycled() && this.blurShader != null) {
            LegacyBlur.ThemeMode themeToApply = this.activeTheme;
            if (themeToApply == null) themeToApply = getActiveTheme();

            if (this.blurManager.isAdaptive()) {
                this.adaptive.setBlurV2Type(this.blurManager.getAdaptiveBlurType());
                this.adaptive.draw(canvas, this.rectF, this.clipPath, this.blurredBackground, this.topLeftRadius, this.rectF.centerX(), this.rectF.centerY(), themeToApply == LegacyBlur.ThemeMode.DARK ? AdaptiveBlur.ThemeMode.DARK : AdaptiveBlur.ThemeMode.LIGHT);
                // AdaptiveBlur's mesh renderer owns its own paints; use the sampled
                // overlay there, while the legacy bitmap path uses the exact GPU curve.
                drawFallbackBrightShade(canvas, false);
                drawGlassHighlights(canvas, composite ? 1f : 0.10f);
                return;
            } else {
                // The backdrop is the same for both styles. It already carries
                // the colour of whatever is behind the panel, which is what
                // makes a glass panel read as glass. Everything on top of it is
                // deliberately kept to a minimum - a heavy tint, a magnified
                // edge pass or visible grain turn the panel into a coloured
                // slab instead.
                final float bw = this.blurredBackground.getWidth();
                final float bh = this.blurredBackground.getHeight();
                if (bw > 0 && bh > 0) {
                    this.shaderMatrix.setScale(this.rectF.width() / bw, this.rectF.height() / bh);
                    this.blurShader.setLocalMatrix(this.shaderMatrix);
                    if (Build.VERSION.SDK_INT >= 33 && brightBackdropRuntimeShader != null
                            && canvas.isHardwareAccelerated()) {
                        brightBackdropRuntimeShader.setInputShader("content", this.blurShader);
                        brightBackdropRuntimeShader.setFloatUniform(
                                "darken", themeToApply == LegacyBlur.ThemeMode.LIGHT ? 0.005f : 0.20f);
                        brightBackdropRuntimeShader.setFloatUniform("crystal", composite ? 1f : 0f);
                        // The bitmap shader is stretched to the panel, so its pixels are panel pixels.
                        brightBackdropRuntimeShader.setFloatUniform("reach", 28f);
                        brightBackdropTonePaint.setShader(brightBackdropRuntimeShader);
                        canvas.drawPath(this.clipPath, brightBackdropTonePaint);
                    } else {
                        this.bitmapPaint.setShader(this.blurShader);
                        canvas.drawPath(this.clipPath, this.bitmapPaint);
                    }
                }

                drawFallbackBrightShade(canvas, true);
                if (composite) drawGlassTint(canvas);
                drawGlassHighlights(canvas, composite ? 1f : 0.10f);
                return;
            }
        }

        // Keep the rim visible while the backdrop is disabled or not captured yet.
        drawGlassTint(canvas);
        drawGlassHighlights(canvas, composite ? 1f : 0.10f);
    }

    /**
     * True when the crystal style is in use.
     *
     * <p>The style is the app wide one from the settings. Without a manager
     * there is nothing to read it from, so the composite is drawn - it is the
     * look the panels are built around.
     *
     * <p>The answer is cached, because the setting is read on every frame and
     * the panels are redrawn on every frame.
     */
    /** Crystal is Liquid Glass: it blurs less than matte Glass, so the backdrop still reads through the lens. */
    private float crystalBlurScale() {
        return isCrystalStyle() ? 0.15f : 1f;
    }

    private boolean isCrystalStyle() {
        if (this.crystalStyle == null) {
            this.crystalStyle = (this.blurManager == null)
                    || this.blurManager.getLegacyBlurType() == LegacyBlur.BlurType.CRYSTAL;
        }
        return this.crystalStyle;
    }

    /** The flat wash that sits between the backdrop and the highlights. */
    private void drawGlassTint(Canvas canvas) {
        if (isCrystalStyle()) {
            // Voltrix Crystal has no flat wash: the blurred backdrop carries the panel. Cap the wash so a dialog's
            // near-opaque tint cannot turn the glass into a dark slab.
            int color = this.glassTintPaint.getColor();
            int alpha = Math.min(Color.alpha(color), 0x3A);
            this.glassTintPaint.setColor(Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color)));
            canvas.drawPath(this.clipPath, this.glassTintPaint);
            this.glassTintPaint.setColor(color);
            return;
        }
        canvas.drawPath(this.clipPath, this.glassTintPaint);
    }

    private boolean canUseGpuToneShader() {
        return Build.VERSION.SDK_INT >= 33 && brightBackdropRuntimeShader != null;
    }

    private void drawFallbackBrightShade(Canvas canvas, boolean gpuToneWasApplied) {
        if (gpuToneWasApplied && canUseGpuToneShader() && canvas.isHardwareAccelerated()) return;
        if (fallbackBrightShadeAlpha <= 0) return;
        int overlayAlpha = activeTheme == LegacyBlur.ThemeMode.LIGHT
                ? Math.round(fallbackBrightShadeAlpha * 0.035f)
                : fallbackBrightShadeAlpha;
        fallbackBrightShadePaint.setColor(Color.argb(overlayAlpha, 0, 0, 0));
        canvas.drawPath(clipPath, fallbackBrightShadePaint);
    }

    /**
     * API 23-32 have no RuntimeShader. Sample the already blurred bitmap sparsely,
     * then apply one GPU overlay; this avoids the costly full-bitmap CPU rewrite.
     */
    private void updateFallbackBrightShade() {
        if (canUseGpuToneShader() && isHardwareAccelerated()
                && blurManager != null && !blurManager.isAdaptive()) return;
        Bitmap bitmap = blurredBackground;
        if (bitmap == null || bitmap.isRecycled()) {
            fallbackBrightShadeAlpha = 0;
            return;
        }
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        if (width <= 0 || height <= 0) {
            fallbackBrightShadeAlpha = 0;
            return;
        }
        int step = Math.max(1, Math.max(width / 24, height / 24));
        double sum = 0d;
        double sumSquares = 0d;
        int brightCount = 0;
        int count = 0;
        for (int y = 0; y < height; y += step) {
            for (int x = 0; x < width; x += step) {
                int color = bitmap.getPixel(x, y);
                if (Color.alpha(color) < 32) continue;
                double luma = (0.2126d * Color.red(color)
                        + 0.7152d * Color.green(color)
                        + 0.0722d * Color.blue(color));
                sum += luma;
                sumSquares += luma * luma;
                if (luma >= 190d) brightCount++;
                count++;
            }
        }
        if (count < 8) {
            fallbackBrightShadeAlpha = 0;
            return;
        }
        double mean = sum / count;
        double deviation = Math.sqrt(Math.max(0d, sumSquares / count - mean * mean));
        double averageBright = Math.max(0d, Math.min(1d, (mean - 145d) / 95d));
        double brightCoverage = Math.max(0d, Math.min(1d, (brightCount / (double) count - 0.10d) / 0.45d));
        double detail = Math.max(0d, Math.min(1d, (deviation - 5d) / 22d));
        double strength = Math.max(averageBright * averageBright, brightCoverage * brightCoverage) * detail;
        int targetAlpha = (int) Math.round(36d * strength);
        fallbackBrightShadeAlpha = Math.round(fallbackBrightShadeAlpha * 0.65f + targetAlpha * 0.35f);
    }

    private void endBackdropToneLayer(Canvas canvas, int saveCount) {
        if (saveCount >= 0) canvas.restoreToCount(saveCount);
    }

    /** Draws the standalone XIME rim renderer over this blur panel. */
    private void drawGlassHighlights(Canvas canvas, float opacity) {
        if (!highlightsEnabled || rectF.isEmpty()) return;
        rimCornerRadii[0] = rimCornerRadii[1] = topLeftRadius;
        rimCornerRadii[2] = rimCornerRadii[3] = topRightRadius;
        rimCornerRadii[4] = rimCornerRadii[5] = bottomRightRadius;
        rimCornerRadii[6] = rimCornerRadii[7] = bottomLeftRadius;
        final float density = getResources().getDisplayMetrics().density;
        if (opacity >= 1f && isCrystalStyle()) {
            // One pass: the luminous meniscus band and the thin specular lip of Voltrix's bevel.
            // The shader caps a pass at 0.95 alpha, so 0.368 peaks at 35% opacity.
            crystalRimShader.draw(canvas, rectF, rimCornerRadii, 0.368f, density);
            return;
        }
        rimShader.draw(canvas, rectF, rimCornerRadii, opacity, density);
    }

    public void refreshBlur() {
        if (this.blurType == BlurType.NONE) return;
        if (this.blurManager != null && this.blurManager.isBlurDisabled()) return;
        View target = this.blurRootView;
        if (target == null) {
            Object parent = getParent();
            if (parent instanceof View) target = (View) parent;
        }
        if (target == null) return;

        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        if (usesGpuBackdrop()) {
            recordBackdrop(target, w, h);
            return;
        }

        int bw = Math.max(1, (int) (w * this.captureScale));
        int bh = Math.max(1, (int) (h * this.captureScale));

        if (this.blurredBackground == null || this.blurredBackground.getWidth() != bw || this.blurredBackground.getHeight() != bh) {
            try {
                recycleBlur();
                this.blurredBackground = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                this.blurShader = new BitmapShader(this.blurredBackground, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                this.captureCanvas = new Canvas(this.blurredBackground);
                // The scale the blur runs at is fixed here, for the life of
                // this capture, so that the backdrop cannot change sharpness
                // between frames.
                this.blurCaptureScale = LegacyBlur.recommendedDownscaleFactor(
                        bw, bh, LegacyBlur.FRAME_BUDGET_60FPS_NS);
            } catch (Exception e) {
                return;
            }
        }

        if (this.captureCanvas == null && this.blurredBackground != null) {
            try {
                this.captureCanvas = new Canvas(this.blurredBackground);
            } catch (Exception e) {
                return;
            }
        }
        if (this.captureCanvas == null) return;

        int[] targetLoc = this.captureTargetLoc;
        int[] myLoc = this.captureMyLoc;
        target.getLocationOnScreen(targetLoc);
        getLocationOnScreen(myLoc);

        this.captureCanvas.save();
        this.captureCanvas.drawColor(0, PorterDuff.Mode.CLEAR);
        this.captureCanvas.scale(this.captureScale, this.captureScale);
        drawWindowBackground(this.captureCanvas, target, myLoc);
        this.captureCanvas.translate(targetLoc[0] - myLoc[0], targetLoc[1] - myLoc[1]);

        try {
            this.isCapturing = true;
            incrementGlassCaptureDepth();
            Drawable originalBg = target.getBackground();
            if (target == this) target.setBackground(null);

            int[] excludedVisibility = hideExcludedContentViews();
            int[] excludedLayersVis = hideViews(this.excludedLayers);

            try {
                target.draw(this.captureCanvas);
            } finally {
                restoreViews(this.excludedLayers, excludedLayersVis);
                restoreExcludedContentViews(excludedVisibility);
            }
            if (target == this) target.setBackground(originalBg);
            this.isCapturing = false;
            this.captureCanvas.restore();

            // Both the Legacy (Glass/Crystal) and Adaptive (Obscura/Aura) draw paths do their
            // own mesh-warp/tint/rim compositing every onDraw() frame from a *pre-blurred* raw
            // capture - refreshBlur() only needs to blur the raw pixels once per capture
            // interval here. AdaptiveBlur.applyToBitmap() is a separate, complete standalone
            // pass (blur + full composite in one call) meant for callers who don't have their
            // own canvas/onDraw loop - it was previously being called here *in addition to*
            // adaptive.draw() in onDraw(), which meant Aura's mesh-warp and tint were being
            // applied twice per frame (once baked into blurredBackground, then again on top of
            // that already-warped result). That double-application is what was producing the
            // broken/garbled Aura render. Just blur the raw pixels here for both paths; the
            // draw() call in onDraw() owns compositing, exactly once.
            int rawRadius = (int) (this.blurRadius * 2.8f * crystalBlurScale());
            // The radius is applied to the downscaled capture, so it has to
            // follow the capture scale. Without this a low end device, which
            // captures at 0.15 instead of 0.25, would spread the same radius
            // over a third more of the screen and end up with a much heavier
            // smear than everyone else.
            rawRadius = Math.max(1, Math.round(rawRadius * (this.captureScale / CAPTURE_SCALE_BASE)));
            if (this.blurManager.isAdaptive() && this.blurManager.getAdaptiveBlurType() == AdaptiveBlur.XoerisBlurV2Type.AURA) {
                // Aura intentionally runs a lighter blur than Legacy/Obscura - see
                // AdaptiveBlur#setAuraBlurScale. Only scales the radius for AURA; GLASS,
                // CRYSTAL and OBSCURA are unaffected.
                rawRadius = Math.round(rawRadius * this.adaptive.getAuraBlurScale());
            }
            // The blur is given a frame budget. When it cannot be finished in
            // that time it is done on a smaller copy and scaled back up, so a
            // long panel can never turn into a stall.
            //
            // The scale is worked out once, when the capture is made, and then
            // kept. Deciding it per frame would let the sharpness of the
            // backdrop change from one frame to the next, and a backdrop that
            // changes sharpness while the content behind it moves reads as a
            // flicker.
            long captured = this.crystal.blurAtScale(this.blurredBackground, Math.max(1, rawRadius),
                    this.blurCaptureScale);
            int shade = this.fallbackBrightShadeAlpha;
            updateFallbackBrightShade();
            // Redraw only for a new picture. Invalidating every capture asked for the next frame, which captured
            // again, so a screen with a panel never came to rest. The adaptive styles redraw as before.
            if (captured == 0 || captured != this.lastCaptureHash || shade != this.fallbackBrightShadeAlpha
                    || this.blurManager.isAdaptive()) {
                this.lastCaptureHash = captured;
                invalidate();
            }
        } catch (Throwable th) {
            this.isCapturing = false;
            try { this.captureCanvas.restore(); } catch (Exception ignored) {}
        } finally {
            decrementGlassCaptureDepth();
        }
    }

    /**
     * Glass and Crystal on a hardware canvas, Android 12 and newer. Obscura and Aura read the pixels, and a panel
     * that wants other panels in its backdrop could end up containing itself, so both keep the bitmap path.
     */
    private boolean usesGpuBackdrop() {
        return Build.VERSION.SDK_INT >= 31 && isHardwareAccelerated() && excludeOtherBlurLayouts
                && blurManager != null && !blurManager.isAdaptive()
                // A dialog blurs its Activity: another window's display lists are not safe to share, so it copies pixels.
                && (blurRootView == null || blurRootView.getRootView() == getRootView());
    }

    /** Records what is behind this panel; the blur itself runs on the render thread. */
    @android.annotation.TargetApi(31)
    private void recordBackdrop(View target, int w, int h) {
        // Sized in steps: a panel that grows or shrinks would otherwise make the GPU reallocate on every frame.
        int bw = roundUp((int) Math.ceil(w * captureScale));
        int bh = roundUp((int) Math.ceil(h * captureScale));
        boolean first = backdropNode == null;
        if (first) {
            recycleBlur();
            backdropNode = new RenderNode("XimeBackdrop");
            // The picture changes every frame, so a cached layer of the whole panel would only add a GPU pass.
            setLayerType(LAYER_TYPE_NONE, null);
        }
        backdropWidth = w;
        backdropHeight = h;
        backdropNode.setPosition(0, 0, bw, bh);

        // 0.7 gives the Gaussian about the same spread as the stack blur of the bitmap path.
        float radius = Math.max(1f, blurRadius * 2.8f * (captureScale / CAPTURE_SCALE_BASE) * 0.7f * crystalBlurScale());
        float darken = activeTheme == LegacyBlur.ThemeMode.LIGHT ? 0.005f : 0.20f;
        float crystalFlag = isCrystalStyle() ? 1f : 0f;
        if (radius != backdropRadius || darken != backdropDarken || crystalFlag != backdropCrystal) {
            backdropCrystal = crystalFlag;
            backdropRadius = radius;
            backdropDarken = darken;
            RenderEffect effect = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP);
            if (Build.VERSION.SDK_INT >= 33 && brightBackdropRuntimeShader != null) {
                brightBackdropRuntimeShader.setFloatUniform("darken", darken);
                brightBackdropRuntimeShader.setFloatUniform("crystal", crystalFlag);
                // 28 panel pixels, expressed in the capture's pixels.
                brightBackdropRuntimeShader.setFloatUniform("reach", 28f * captureScale);
                effect = RenderEffect.createChainEffect(RenderEffect.createRuntimeShaderEffect(
                        brightBackdropRuntimeShader, "content"), effect);
            }
            backdropNode.setRenderEffect(effect);
        }

        target.getLocationOnScreen(captureTargetLoc);
        getLocationOnScreen(captureMyLoc);
        RecordingCanvas canvas = backdropNode.beginRecording(bw, bh);
        try {
            isCapturing = true;
            incrementGlassCaptureDepth();
            canvas.scale(captureScale, captureScale);
            // A solid base: with a transparent window (Medialux) the backdrop came out half see-through, and the
            // screen showed through sharp.
            canvas.drawColor(activeTheme == LegacyBlur.ThemeMode.LIGHT ? 0xFFF5F5F5 : 0xFF0F0F0F);
            drawWindowBackground(canvas, target, captureMyLoc);
            canvas.translate(captureTargetLoc[0] - captureMyLoc[0], captureTargetLoc[1] - captureMyLoc[1]);
            drawBehind(canvas, target);
        } finally {
            decrementGlassCaptureDepth();
            isCapturing = false;
            backdropNode.endRecording();
        }
        // Later recordings reach the screen without redrawing this panel.
        if (first) invalidate();
    }

    /**
     * The screen's own background, when the captured view does not include it. Without it the backdrop is see-through
     * between the views, and whatever is behind the panel shows through sharp.
     */
    private void drawWindowBackground(Canvas canvas, View target, int[] myLoc) {
        View root = target.getRootView();
        Drawable background = root == target ? null : root.getBackground();
        if (background == null) return;
        if (background instanceof android.graphics.drawable.ColorDrawable) {
            // Filled directly: drawing the drawable paints only its bounds, which left the backdrop see-through.
            canvas.drawColor(((android.graphics.drawable.ColorDrawable) background).getColor());
            return;
        }
        int[] rootLoc = new int[2];
        root.getLocationOnScreen(rootLoc);
        int save = canvas.save();
        canvas.translate(rootLoc[0] - myLoc[0], rootLoc[1] - myLoc[1]);
        background.draw(canvas);
        canvas.restoreToCount(save);
    }

    private static int roundUp(int size) {
        return (Math.max(1, size) + 63) / 64 * 64;
    }

    /**
     * Draws a view without any blur panel inside it. A branch that holds a panel is walked by hand: drawn the usual
     * way, a hardware canvas would reuse the panel's own display list, which contains this backdrop.
     */
    /** A panel that shows blur; those stay out of each other's backdrop. */
    private static boolean isGlass(View view) {
        return view instanceof BlurLayout && ((BlurLayout) view).blurType != BlurType.NONE;
    }

    private void drawBehind(Canvas canvas, View view) {
        if (isGlass(view) || isExcluded(view, excludedContentViews) || isExcluded(view, excludedLayers)) return;
        if (!holdsSkippedView(view)) {
            view.draw(canvas);
            return;
        }
        ViewGroup group = (ViewGroup) view;
        Drawable background = group.getBackground();
        if (background != null) background.draw(canvas);
        java.util.List<View> children = new java.util.ArrayList<>(group.getChildCount());
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            // FooterMenu and others report their inner panel's children as their own; those belong to the panel.
            if (child.getParent() == group) children.add(child);
        }
        java.util.Collections.sort(children, (a, b) -> Float.compare(a.getZ(), b.getZ()));
        for (View child : children) {
            if (child.getVisibility() != VISIBLE || child.getAlpha() <= 0f) continue;
            int save = canvas.save();
            canvas.translate(child.getLeft() - group.getScrollX(), child.getTop() - group.getScrollY());
            canvas.concat(child.getMatrix());
            if (group.getClipChildren()) canvas.clipRect(0, 0, child.getWidth(), child.getHeight());
            if (child.getAlpha() < 1f) {
                canvas.saveLayerAlpha(0, 0, child.getWidth(), child.getHeight(),
                        Math.round(child.getAlpha() * 255f));
            }
            // View.draw expects the canvas to be scrolled already.
            if (!holdsSkippedView(child)) canvas.translate(-child.getScrollX(), -child.getScrollY());
            drawBehind(canvas, child);
            canvas.restoreToCount(save);
        }
    }

    /** Follows parent links, which a group cannot misreport the way it can getChildAt. */
    private boolean holdsSkippedView(View view) {
        if (!(view instanceof ViewGroup)) return false;
        for (BlurLayout panel : ATTACHED) {
            if (isInside(panel, view)) return true;
        }
        return holdsAny(view, excludedContentViews) || holdsAny(view, excludedLayers);
    }

    private static boolean holdsAny(View ancestor, View[] views) {
        if (views == null) return false;
        for (View view : views) {
            if (view != null && isInside(view, ancestor)) return true;
        }
        return false;
    }

    private static boolean isInside(View view, View ancestor) {
        for (android.view.ViewParent p = view.getParent(); p != null; p = p.getParent()) {
            if (p == ancestor) return true;
        }
        return false;
    }

    private static boolean isExcluded(View view, View[] excluded) {
        if (excluded == null) return false;
        for (View candidate : excluded) {
            if (candidate == view) return true;
        }
        return false;
    }

    public void setExcludeOtherBlurLayouts(boolean exclude) {
        this.excludeOtherBlurLayouts = exclude;
        invalidate();
    }

    public boolean isExcludeOtherBlurLayouts() {
        return this.excludeOtherBlurLayouts;
    }

    public void setExcludedLayers(View... layers) {
        this.excludedLayers = layers;
    }

    /**
     * Views registered here (typically this card's own foreground text/content) are hidden
     * while this panel captures "what's behind it", so its own content never gets baked into
     * its own blur source.
     */
    public void setExcludedContentViews(View... views) {
        this.excludedContentViews = views;
    }

    public View[] getExcludedLayers() {
        return this.excludedLayers;
    }

    private int[] hideViews(View[] views) {
        if (views == null || views.length == 0) return null;
        int[] prevVisibility = new int[views.length];
        for (int i = 0; i < views.length; i++) {
            if (views[i] != null) {
                prevVisibility[i] = views[i].getVisibility();
                views[i].setVisibility(INVISIBLE);
            }
        }
        return prevVisibility;
    }

    private void restoreViews(View[] views, int[] prevVisibility) {
        if (views == null || prevVisibility == null) return;
        for (int i = 0; i < views.length && i < prevVisibility.length; i++) {
            if (views[i] != null) {
                views[i].setVisibility(prevVisibility[i]);
            }
        }
    }

    private int[] hideExcludedContentViews() {
        if (this.excludedContentViews == null || this.excludedContentViews.length == 0) return null;
        int[] prevVisibility = new int[this.excludedContentViews.length];
        for (int i = 0; i < this.excludedContentViews.length; i++) {
            View v = this.excludedContentViews[i];
            if (v != null) {
                prevVisibility[i] = v.getVisibility();
                v.setVisibility(INVISIBLE);
            }
        }
        return prevVisibility;
    }

    private void restoreExcludedContentViews(int[] prevVisibility) {
        if (prevVisibility == null || this.excludedContentViews == null) return;
        for (int i = 0; i < this.excludedContentViews.length && i < prevVisibility.length; i++) {
            View v = this.excludedContentViews[i];
            if (v != null) v.setVisibility(prevVisibility[i]);
        }
    }

    private void updateTheme(LegacyBlur.ThemeMode theme) {
        this.activeTheme = theme;
        if (theme == LegacyBlur.ThemeMode.DARK) {
            // A white wash at two percent. Over a black background the glass
            // would otherwise be pitch black and would not read as a surface
            // at all; this is the blend the reference material uses, where the
            // panel is a shade lighter than whatever is behind it.
            this.glassTintPaint.setColor(Color.argb(5, 255, 255, 255));
            this.strokePaint.setColor(Color.argb(27, 255, 255, 255));
        } else {
            // The same blend the other way round: a shade darker than the
            // background instead of a shade lighter.
            this.glassTintPaint.setColor(Color.argb(5, 0, 0, 0));
            this.strokePaint.setColor(Color.argb(18, 0, 0, 0));
        }
    }

    /** Sets the directional rim light strength at each corner. */
    public void setBevelProfile(float topLeft, float topRight, float bottomLeft, float bottomRight) {
        if (topLeft == this.bevelTopLeft && topRight == this.bevelTopRight
                && bottomLeft == this.bevelBottomLeft && bottomRight == this.bevelBottomRight) return;
        this.bevelTopLeft = topLeft;
        this.bevelTopRight = topRight;
        this.bevelBottomLeft = bottomLeft;
        this.bevelBottomRight = bottomRight;
        rimShader.setLightProfile(topLeft, topRight, bottomLeft, bottomRight);
        invalidate();
    }

    /**
     * Rebuilds the clip path from the current bounds and the current radii.
     *
     * <p>This path is the shape of the panel. The blurred backdrop is drawn
     * into it, the bevel strokes follow it, and the children are clipped to
     * it. If it is ever left stale or empty, the panel draws square - and the
     * radii are often set before the view has been laid out, which is exactly
     * when the bounds are not known yet.
     */
    private void rebuildClipPath() {
        this.cornerRadii[0] = this.cornerRadii[1] = this.topLeftRadius;
        this.cornerRadii[2] = this.cornerRadii[3] = this.topRightRadius;
        this.cornerRadii[4] = this.cornerRadii[5] = this.bottomRightRadius;
        this.cornerRadii[6] = this.cornerRadii[7] = this.bottomLeftRadius;
        this.clipPath.reset();
        this.outsideClipPath.reset();
        if (this.rectF.isEmpty()) {
            // Radii remain cached; layout or the next draw will retry with bounds.
            this.clipPathDirty = true;
            return;
        }
        this.clipPath.addRoundRect(this.rectF, this.cornerRadii, Path.Direction.CW);
        this.outsideClipPath.setFillType(Path.FillType.EVEN_ODD);
        this.outsideClipPath.addRect(this.rectF, Path.Direction.CW);
        this.outsideClipPath.addPath(this.clipPath);
        this.clipPathDirty = false;
    }

    private void ensureClipGeometry() {
        final int width = Math.max(0, getWidth());
        final int height = Math.max(0, getHeight());
        if (this.clipPathDirty || this.rectF.width() != width || this.rectF.height() != height) {
            this.rectF.set(0f, 0f, width, height);
            rebuildClipPath();
            invalidateOutline();
        }
    }

    private void updateCornerRadii() {
        // The clip path is rebuilt from the radii that were just set, whether
        // or not the view has a size yet. It must never be left over from
        // before, because everything that draws the panel follows it.
        this.clipPathDirty = true;
        ensureClipGeometry();

        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                if (topLeftRadius != topRightRadius || topLeftRadius != bottomLeftRadius || topLeftRadius != bottomRightRadius) {
                    outline.setRect(0, 0, view.getWidth(), view.getHeight());
                } else {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), topLeftRadius);
                }
            }
        });
        // Keep the outline for shadows; the antialiased mask owns clipping,
        // including unequal corner radii that Outline cannot represent.
        setClipToOutline(false);
        invalidateOutline();
        invalidate();
    }

    private void notifyChildrenThemeRefresh() {
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            try {
                Method m = child.getClass().getMethod("refreshTheme");
                m.invoke(child);
            } catch (Exception ignored) {}
        }
    }

    private void recycleBlur() {
        if (Build.VERSION.SDK_INT >= 31 && this.backdropNode != null) {
            this.backdropNode.discardDisplayList();
            setLayerType(LAYER_TYPE_HARDWARE, null);
        }
        this.backdropNode = null;
        this.backdropRadius = -1f;
        if (this.blurredBackground != null && !this.blurredBackground.isRecycled()) {
            this.blurredBackground.recycle();
        }
        this.blurredBackground = null;
        this.lastCaptureHash = 0;
        this.blurShader = null;
        this.captureCanvas = null;
    }

    public void setBlurRootView(View view) {
        if (this.blurRootView == view) return;
        this.blurRootView = view;
        // A cached capture is positioned relative to its root. Drop it when
        // the root changes (common during Activity/Fragment morphs), then
        // capture again once the current layout pass has settled.
        recycleBlur();
        invalidate();
        scheduleBlurRefresh();
    }

    private void scheduleBlurRefresh() {
        post(() -> {
            if (isAttachedToWindow() && isShown() && getVisibility() == VISIBLE
                    && !pauseUpdates && getWidth() > 0 && getHeight() > 0) {
                lastBlurTime = 0L;
                refreshBlur();
                invalidate();
            }
        });
    }

    public void refreshImmediately() {
        recycleBlur();
        refreshBlur();
    }

    /** Invalidates this panel so the standalone RimShader redraws immediately. */
    public void refreshBevelImmediately() {
        ensureClipGeometry();
        invalidate();
    }

    /**
     * Returns the current effective theme as a {@link LegacyBlur.ThemeMode} rendering hint.
     * Delegates to {@link ThemeManager} as the single source of truth.
     *
     * <p>Callers such as {@code HeaderMenu.refreshTheme()} should prefer calling
     * {@code ThemeManager.get().isDark()} directly; this method is kept for API
     * compatibility with existing callers.
     */
    public LegacyBlur.ThemeMode getActiveTheme() {
        try {
            return ThemeManager.get().isDark() ? LegacyBlur.ThemeMode.DARK : LegacyBlur.ThemeMode.LIGHT;
        } catch (IllegalStateException e) {
            // ThemeManager not yet initialised — fall back to the cached activeTheme.
            return this.activeTheme != null ? this.activeTheme : LegacyBlur.ThemeMode.LIGHT;
        }
    }

    public void setThemeMode(ThemeMode mode) {
        if (mode == null) return;
        this.mManualThemeMode = mode;
        if (mode == ThemeMode.AUTO) {
            try {
                ThemeManager tm = ThemeManager.get();
                updateTheme(tm.isDark() ? LegacyBlur.ThemeMode.DARK : LegacyBlur.ThemeMode.LIGHT);
            } catch (IllegalStateException ignored) {}
        } else {
            updateTheme(mode == ThemeMode.DARK ? LegacyBlur.ThemeMode.DARK : LegacyBlur.ThemeMode.LIGHT);
        }
        notifyChildrenThemeRefresh();
        invalidate();
    }
    
    public ThemeMode getThemeMode() {
        return mManualThemeMode;
    }

    public void setBlurType(BlurType type) {
        this.blurType = type;
        invalidate();
    }

    public void setPauseUpdates(boolean pause) {
        boolean wasPaused = this.pauseUpdates;
        this.pauseUpdates = pause;
        if (wasPaused && !pause) {
            // A morph can temporarily hide or replace the backdrop. Force a
            // fresh capture on resume so a stale/empty frame cannot persist.
            scheduleBlurRefresh();
        }
    }

    public void setSkipBlur(boolean skip) {
        this.blurType = skip ? BlurType.NONE : BlurType.GLASS;
        invalidate();
    }

    private int dp(float value) {
        return (int) (getResources().getDisplayMetrics().density * value);
    }

    public void setBlurRatio(float ratio, boolean animate) {
        setAlpha(ratio);
    }

    public void showBlur(boolean show, boolean animate, boolean isNPV, boolean isSwitch) {
        setVisibility(show ? VISIBLE : GONE);
        setAlpha(show ? 1.0f : 0.0f);
    }


    public void setBlurRadius(float radius) {
        this.blurRadius = radius;
        this.crystal.setBlurRadius(radius);
        invalidate();
    }

    public void setCornerRadius(float radius) {
        if (topLeftRadius == radius && topRightRadius == radius && bottomLeftRadius == radius && bottomRightRadius == radius) return;
        this.topLeftRadius = radius;
        this.topRightRadius = radius;
        this.bottomLeftRadius = radius;
        this.bottomRightRadius = radius;
        updateCornerRadii();
    }

    /** Sets top-left and top-right radii only, leaving bottom radii unchanged. */
    public void setTopCornerRadius(float radius) {
        if (topLeftRadius == radius && topRightRadius == radius) return;
        this.topLeftRadius = radius;
        this.topRightRadius = radius;
        updateCornerRadii();
    }

    /** Sets bottom-left and bottom-right radii only, leaving top radii unchanged. */
    public void setBottomCornerRadius(float radius) {
        if (bottomLeftRadius == radius && bottomRightRadius == radius) return;
        this.bottomLeftRadius = radius;
        this.bottomRightRadius = radius;
        updateCornerRadii();
    }

    public float getCornerRadius() {
        return this.topLeftRadius;
    }

    public void setGlassAlpha(float alpha) {
        setAlpha(alpha);
    }

    public void setGlassTint(int color) {
        this.glassTintPaint.setColor(color);
        invalidate();
    }

    public void setShowBorder(boolean show) {
        this.showBorder = show;
        invalidate();
    }

    /**
     * Turns the bevel around the panel on or off.
     *
     * <p>A panel that fills the screen has no edge of its own to catch the
     * light, so there is nothing for the bevel to describe there.
     */
    public void setShowHighlight(boolean show) {
        this.highlightsEnabled = show;
        invalidate();
    }

    public void setDisableGlass(boolean disable) {
        if (disable) {
            this.blurType = BlurType.NONE;
        }
        invalidate();
    }

    public boolean isGlassDisabled() {
        return this.blurType == BlurType.NONE;
    }

    public void setGlassEnabled(boolean enabled) {
        setDisableGlass(!enabled);
    }

    public boolean isGlassEnabled() {
        return !isGlassDisabled();
    }

    public void set3DBevel(float plateauStart, float steepness) {
        this.crystal.set3DBevel(plateauStart, steepness);
        this.adaptive.setBevel(plateauStart, steepness);
        invalidate();
    }

    public void setHighlightPosition(float x, float y) {
        invalidate();
    }

    public void setForceInitialBlurWhenPaused(boolean force) {
        invalidate();
    }

    public void setCallback(BlurCallback callback) {
        this.blurCallback = callback;
    }

    public interface BlurCallback {
        void setBlurRatio(float ratio);
        void notifyBlurRatioChanged(float ratio);
        void setSwitchedFromNPV(boolean switched);
    }
}




