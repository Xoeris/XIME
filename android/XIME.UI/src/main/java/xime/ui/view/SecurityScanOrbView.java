package xime.ui.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

/** Reusable animated security orb for live scanning and protection dashboards. */
public class SecurityScanOrbView extends View {
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sweepPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pulsePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sensorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path sweepPath = new Path();
    private RadialGradient glowShader;
    private RadialGradient coreShader;
    private float centerX;
    private float centerY;
    private float radius;
    private float density;
    private boolean overlayMode;

    public SecurityScanOrbView(Context context) { this(context, null); }
    public SecurityScanOrbView(Context context, AttributeSet attrs) { this(context, attrs, 0); }
    public SecurityScanOrbView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = getResources().getDisplayMetrics().density;
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(3.5f * density);
        ringPaint.setColor(0x66FF6A00);
        sweepPaint.setStyle(Paint.Style.STROKE);
        sweepPaint.setStrokeWidth(3f * density);
        pulsePaint.setStyle(Paint.Style.STROKE);
        pulsePaint.setStrokeWidth(2f * density);
        sensorPaint.setStyle(Paint.Style.FILL);
        sensorPaint.setColor(0xFFFFB45C);
        setWillNotDraw(false);
    }

    /** Draw only the animated scan over an existing orb face. */
    public void setOverlayMode(boolean overlayMode) {
        if (this.overlayMode == overlayMode) return;
        this.overlayMode = overlayMode;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        centerX = width * .5f;
        centerY = height * .5f;
        radius = Math.min(width, height) * .43f;
        if (radius <= 0f) return;

        glowShader = new RadialGradient(centerX, centerY, radius * 1.32f,
                new int[]{0x30FF6A00, 0x20FF4A00, 0x00FF3D00}, null, Shader.TileMode.CLAMP);
        coreShader = new RadialGradient(centerX - radius * .30f, centerY - radius * .42f,
                radius * 1.45f, new int[]{0xFF38251C, 0xFF1D1917, 0xFF090909},
                new float[]{0f, .55f, 1f}, Shader.TileMode.CLAMP);
        glowPaint.setShader(glowShader);
        corePaint.setShader(coreShader);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (radius <= 0f) return;

        // A scan cycle has several coordinated cues: a moving beam, a breathing
        // halo, a traveling pulse ring, and orbiting sensor points.
        long now = SystemClock.uptimeMillis();
        float sweepAngle = (now % 3600L) * (360f / 3600f);
        float phase = (float) ((now % 2200L) * (Math.PI * 2.0 / 2200L));
        float pulse = (float) ((Math.sin(phase) + 1.0) * .5);

        if (!overlayMode) {
            glowPaint.setAlpha(105 + Math.round(85f * pulse));
            ringPaint.setAlpha(145 + Math.round(90f * pulse));
            canvas.drawCircle(centerX, centerY, radius * (1.32f + .035f * pulse), glowPaint);
            canvas.drawCircle(centerX, centerY, radius, corePaint);
            canvas.drawCircle(centerX, centerY, radius, ringPaint);
        }

        pulsePaint.setColor(0xFFFF8A32);
        pulsePaint.setAlpha(overlayMode ? 55 + Math.round(130f * pulse)
                : 45 + Math.round(125f * pulse));
        float pulseRadius = overlayMode ? radius * (.34f + .46f * pulse)
                : radius * (.94f + .075f * pulse);
        canvas.drawCircle(centerX, centerY, pulseRadius, pulsePaint);

        // Draw a narrow, bright sweep along the exposed rim of the orb.
        sweepPaint.setColor(0xFFFFC27A);
        sweepPaint.setAlpha(185 + Math.round(70f * pulse));
        float beamRadius = radius * 1.015f;
        canvas.drawArc(centerX - beamRadius, centerY - beamRadius,
                centerX + beamRadius, centerY + beamRadius,
                sweepAngle, 24f, false, sweepPaint);

        // The triangular sector gives the scan a visible direction and motion,
        // rather than making the whole ring appear to rotate as one object.
        float innerRadius = overlayMode ? 0f : radius * .78f;
        float outerRadius = overlayMode ? radius * .96f : radius * 1.01f;
        float start = (float) Math.toRadians(sweepAngle - 11f);
        float end = (float) Math.toRadians(sweepAngle + 11f);
        sweepPath.reset();
        sweepPath.moveTo(centerX + (float) Math.cos(start) * innerRadius,
                centerY + (float) Math.sin(start) * innerRadius);
        sweepPath.lineTo(centerX + (float) Math.cos(start) * outerRadius,
                centerY + (float) Math.sin(start) * outerRadius);
        sweepPath.lineTo(centerX + (float) Math.cos(end) * outerRadius,
                centerY + (float) Math.sin(end) * outerRadius);
        sweepPath.lineTo(centerX + (float) Math.cos(end) * innerRadius,
                centerY + (float) Math.sin(end) * innerRadius);
        sweepPath.close();
        sweepPaint.setStyle(Paint.Style.FILL);
        sweepPaint.setColor(0x66FF7A00);
        sweepPaint.setAlpha(85 + Math.round(55f * pulse));
        canvas.drawPath(sweepPath, sweepPaint);
        sweepPaint.setStyle(Paint.Style.STROKE);
        if (overlayMode) {
            float headX = centerX + (float) Math.cos(Math.toRadians(sweepAngle)) * outerRadius;
            float headY = centerY + (float) Math.sin(Math.toRadians(sweepAngle)) * outerRadius;
            sweepPaint.setColor(0xFFFFC27A);
            sweepPaint.setAlpha(210 + Math.round(45f * pulse));
            canvas.drawLine(centerX, centerY, headX, headY, sweepPaint);
            canvas.drawCircle(headX, headY, 4f * density, sensorPaint);
        }

        // Three orbiting sensor lights reinforce that the scan is active.
        for (int i = 0; i < 3; i++) {
            float angle = (float) Math.toRadians(sweepAngle * .72f + i * 120f);
            float orbit = radius * (1.06f + .018f * (float) Math.sin(phase + i));
            float x = centerX + (float) Math.cos(angle) * orbit;
            float y = centerY + (float) Math.sin(angle) * orbit;
            sensorPaint.setAlpha(150 + Math.round(105f * pulse));
            canvas.drawCircle(x, y, (3.0f + pulse * 1.2f) * density, sensorPaint);
        }

        if (isAttachedToWindow() && getWindowVisibility() == VISIBLE) {
            postInvalidateOnAnimation();
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (getWindowVisibility() == VISIBLE) postInvalidateOnAnimation();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE && isAttachedToWindow()) postInvalidateOnAnimation();
    }
}
