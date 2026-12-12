# Standalone rim shader

`xime.graphics.shader.rim.RimShader` draws the same soft crystal rim used by the
XIME card morph, independently of any transition. Create and keep one instance
in a custom `View`, then call `draw()` after the view's surface in `onDraw()`:

```java
private final RimShader rim = new RimShader();
private final RectF surface = new RectF();
private final float[] corners = new float[8];

@Override protected void onDraw(Canvas canvas) {
    super.onDraw(canvas);
    // Draw the view's surface first.
    surface.set(0, 0, getWidth(), getHeight());
    float radius = 24f * getResources().getDisplayMetrics().density;
    for (int i = 0; i < corners.length; i++) corners[i] = radius;
    rim.draw(canvas, surface, corners, 0.9f,
            getResources().getDisplayMetrics().density);
}
```

The radii array follows `Path.addRoundRect()` order: TL x/y, TR x/y, BR x/y,
BL x/y. `intensity` ranges from 0 to 1 and can be animated with a
`ValueAnimator`. Android 13+ hardware canvases use the GPU bevel shader; other
canvases draw a simple stroked rim. Tune the GPU falloff with
`setRimWidthDp()`, and the fallback appearance with `setStrokeWidthDp()` and
`setFallbackColor()`.
