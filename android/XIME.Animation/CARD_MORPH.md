# Activity card morph

`xime.animation.CardMorpher` provides a reusable rounded-card to Activity
transition. It snapshots the source window and card, covers the destination
before its first frame, then grows a rounded mask over a destination snapshot.
During expansion, the mask samples a downscaled, blurred source capture through
a `BitmapShader`, adds a translucent wash, and draws a moving crystal rim. The
glass fades as the destination settles. The reverse path contracts back to the
original card and restores the source window. The rim renderer is the standalone
`xime.graphics.shader.rim.RimShader` from XIME.Graphics, so it can also be used on
ordinary views without running a card morph.

## Source Activity

Pass the tapped card and the intent that opens the destination:

```java
CardMorpher.Options options = new CardMorpher.Options()
        .setCornerRadiusPx(cardRadiusPx)
        .setDurationMs(480)
        .setGlassOpacity(0.72f)
        .setRimIntensity(0.9f)
        .setGlassBlurRadius(12);
CardMorpher.open(this, cardView, intent, options);
```

Use `open(activity, card, intent)` for the default 12dp radius and 480ms
forward duration.

## Destination Activity

Call `prepareEnter()` early in `onCreate()`, before the first draw. Start the
morph when the destination view is measured and has the content you want to
show in its opening snapshot. The completion callback can resume effects paused
for the transition.

```java
CardMorpher.prepareEnter(this);
// After layout/data readiness:
CardMorpher.startEnter(this, contentRoot, this::resumeEffects);
```

Override the Activity `finishAfterTransition()` path so Back uses the reverse
morph, and release the transition state from `onDestroy()`:

```java
@Override public void finishAfterTransition() {
    if (!CardMorpher.finish(this)) super.finishAfterTransition();
}

@Override protected void onDestroy() {
    CardMorpher.release(this);
    super.onDestroy();
}
```

On the source Activity, call `CardMorpher.consumeReturn(this)` when it resumes
to fade the captured source image back to live content. If no matching card
morph was started, the lifecycle methods safely do nothing or return `false`.

`Options.setCornerRadiusPx()` uses physical pixels. Provide the actual radius
from the source card so the corners interpolate continuously into the full
screen surface.
