package xime.animation;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.widget.ImageView;
import android.os.SystemClock;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Matrix;
import android.graphics.Shader;
import android.graphics.RectF;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.RoundedCorner;
import android.view.WindowInsets;
import android.view.View;
import android.view.ViewGroup;
import androidx.window.embedding.ActivityEmbeddingController;
import android.view.animation.PathInterpolator;

import java.lang.ref.WeakReference;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import xime.graphics.blur.LegacyBlur;
import xime.graphics.shader.rim.RimShader;

/**
 * Reusable rounded-card-to-Activity morph with a matching reverse transition.
 *
 * <p>Call {@link #open(Activity, View, Intent, Options)} from the source card,
 * {@link #prepareEnter(Activity)} early in the destination Activity, and
 * {@link #startEnter(Activity, View, Runnable)} once its content is laid out.
 * Override back/finish with {@link #finish(Activity)} and call
 * {@link #release(Activity)} from the destination's {@code onDestroy()}.
 */
public final class CardMorpher {
    public static final long DEFAULT_DURATION_MS = 480L;
    private static final String EXTRA_TOKEN = "xime.animation.card-morph.token";
    private static final WeakHashMap<Activity, State> STATES = new WeakHashMap<>();
    private static Origin pending;
    private static long nextToken;
    private static WeakReference<Activity> returning = new WeakReference<>(null);
    private static WeakReference<Origin> returnOrigin = new WeakReference<>(null);
    private static final WeakHashMap<Activity, ReturnState> RETURN_LAYERS = new WeakHashMap<>();
    private static final ExecutorService GLASS_BLUR_WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "XimeCardMorphBlur");
        thread.setDaemon(true);
        thread.setPriority(Thread.NORM_PRIORITY - 1);
        return thread;
    });

    /** Configuration for reusable card morphs. Radius is in physical pixels. */
    public static final class Options {
        private float cornerRadiusPx = -1f;
        private long durationMs = DEFAULT_DURATION_MS;
        private boolean glassEnabled = true;
        private float glassOpacity = 0.72f;
        private float rimIntensity = 0.9f;
        private int glassTintColor = 0x24FFFFFF;
        private int glassBlurRadius = 12;
        private View sharedElementSource;

        /** Sets the source card's corner radius; a negative value uses 12dp. */
        public Options setCornerRadiusPx(float radiusPx) {
            cornerRadiusPx = radiusPx;
            return this;
        }

        /** Sets the forward morph duration. */
        public Options setDurationMs(long duration) {
            durationMs = Math.max(100L, duration);
            return this;
        }

        /** Enables the blurred translucent surface and moving rim. */
        public Options setGlassEnabled(boolean enabled) {
            glassEnabled = enabled;
            return this;
        }

        /** Sets the maximum blur-glass opacity from 0 (clear) to 1 (opaque). */
        public Options setGlassOpacity(float opacity) {
            glassOpacity = Math.max(0f, Math.min(1f, opacity));
            return this;
        }

        /** Sets the maximum rim intensity from 0 (off) to 1. */
        public Options setRimIntensity(float intensity) {
            rimIntensity = Math.max(0f, Math.min(1f, intensity));
            return this;
        }

        /** Sets the translucent wash color drawn over the blurred backdrop. */
        public Options setGlassTintColor(int color) {
            glassTintColor = color;
            return this;
        }

        /** Sets the blur radius used on the downsampled source capture. */
        public Options setGlassBlurRadius(int radius) {
            glassBlurRadius = Math.max(1, Math.min(25, radius));
            return this;
        }

        /** Animates this artwork or icon into its matching view in the destination. */
        public Options setSharedElementSource(View source) {
            sharedElementSource = source;
            return this;
        }
    }

    private CardMorpher() {}

    private static final class Origin {
        final long token = ++nextToken;
        final WeakReference<Activity> activity;
        final WeakReference<View> sourceSearchRoot;
        final RectF bounds;
        final Bitmap backdrop;
        Bitmap card;
        final float radius;
        final long durationMs;
        final boolean glassEnabled;
        final float glassOpacity;
        final float rimIntensity;
        final int glassTintColor;
        final int glassBlurRadius;
        final MorphElement sharedElement;
        Bitmap glassBackdrop;
        boolean released;
        boolean glassReleased;
        Origin(Activity activity, View cardView, Options options) {
            this.activity = new WeakReference<>(activity);
            View searchRoot = cardView;
            for (View parent = cardView; parent != null; parent = parent.getParent() instanceof View
                    ? (View) parent.getParent() : null) {
                if (parent.getClass().getName().contains("RecyclerView")) {
                    searchRoot = parent;
                    break;
                }
            }
            sourceSearchRoot = new WeakReference<>(searchRoot);
            View decor = activity.getWindow().getDecorView();
            int[] cardPosition = new int[2];
            int[] decorPosition = new int[2];
            cardView.getLocationOnScreen(cardPosition);
            decor.getLocationOnScreen(decorPosition);
            bounds = new RectF(cardPosition[0] - decorPosition[0],
                    cardPosition[1] - decorPosition[1],
                    cardPosition[0] - decorPosition[0] + cardView.getWidth(),
                    cardPosition[1] - decorPosition[1] + cardView.getHeight());
            float configuredRadius = options == null ? -1f : options.cornerRadiusPx;
            radius = configuredRadius >= 0f ? configuredRadius
                    : 12f * activity.getResources().getDisplayMetrics().density;
            durationMs = options == null ? DEFAULT_DURATION_MS : options.durationMs;
            glassEnabled = options == null || options.glassEnabled;
            glassOpacity = options == null ? 0.72f : options.glassOpacity;
            rimIntensity = options == null ? 0.9f : options.rimIntensity;
            glassTintColor = options == null ? 0x24FFFFFF : options.glassTintColor;
            glassBlurRadius = options == null ? 12 : options.glassBlurRadius;
            sharedElement = options == null ? null : MorphElement.capture(activity, options.sharedElementSource);
            backdrop = snapshotBuffer(decor);
            card = snapshotBuffer(cardView);
        }
        synchronized Bitmap getGlassBackdrop() {
            return released || glassReleased ? null : glassBackdrop;
        }
        synchronized void releaseGlassBackdrop() {
            glassReleased = true;
            if (glassBackdrop != null) {
                glassBackdrop.recycle();
                glassBackdrop = null;
            }
        }
        synchronized void release() {
            if (released) return;
            released = true;
            releaseGlassBackdrop();
            if (!backdrop.isRecycled()) backdrop.recycle();
            if (!card.isRecycled()) card.recycle();
            if (sharedElement != null) sharedElement.release();
        }
    }

    private static final class ReturnState {
        final Origin origin;
        final MorphLayer layer;
        final ValueAnimator animator;
        boolean released;
        ReturnState(Origin origin, MorphLayer layer, ValueAnimator animator) {
            this.origin = origin;
            this.layer = layer;
            this.animator = animator;
        }
        void release() {
            if (released) return;
            released = true;
            animator.removeAllListeners();
            animator.cancel();
            if (layer.getParent() instanceof ViewGroup) {
                ((ViewGroup) layer.getParent()).removeView(layer);
            }
            layer.release();
            origin.release();
        }
    }

    private static final class State {
        final Origin origin;
        MorphLayer layer;
        ValueAnimator animator;
        int generation;
        float progress;
        boolean closing;
        boolean enterPending;
        boolean interactiveDismiss;
        Runnable enterComplete;
        State(Origin origin) { this.origin = origin; }
    }

    private static Bitmap snapshotBuffer(View view) {
        int width = Math.max(1, view.getWidth());
        int height = Math.max(1, view.getHeight());
        float scale = Math.min(1f, (float) Math.sqrt(4000000d / ((double) width * height)));
        Bitmap bitmap = Bitmap.createBitmap(Math.max(1, Math.round(width * scale)),
                Math.max(1, Math.round(height * scale)), Bitmap.Config.ARGB_8888);
        return bitmap;
    }

    private static Bitmap snapshot(View view) {
        Bitmap bitmap = snapshotBuffer(view);
        Canvas canvas = new Canvas(bitmap);
        canvas.scale((float) bitmap.getWidth() / Math.max(1, view.getWidth()),
                (float) bitmap.getHeight() / Math.max(1, view.getHeight()));
        view.draw(canvas);
        return bitmap;
    }

    /** Starts a rounded card morph using the default duration and corner radius. */
    private static boolean isInSplitPane(Activity activity) {
        try {
            return ActivityEmbeddingController.getInstance(activity).isActivityEmbedded(activity);
        } catch (Throwable unsupported) {
            return false;
        }
    }

    public static void open(Activity activity, View card, Intent intent) {
        open(activity, card, intent, new Options());
    }

    /**
     * Starts the source side of a card morph. Call {@link #prepareEnter(Activity)}
     * in the destination Activity before its first draw, then call
     * {@link #startEnter(Activity, View, Runnable)} when destination content is ready.
     */
    public static void open(Activity activity, View card, Intent intent, Options options) {
        // Tablet Mode: the screen opens in another pane, which a card in this one cannot morph into.
        if (card == null || !card.isAttachedToWindow() || card.getWidth() == 0 || card.getHeight() == 0
                || isInSplitPane(activity)) {
            activity.startActivity(intent);
            return;
        }
        // Ignore a second tap while the source window is being captured.
        if (pending != null) return;
        card.setPressed(false);
        Origin origin = new Origin(activity, card, options);
        pending = origin;
        intent.putExtra(EXTRA_TOKEN, origin.token);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                // View.draw() omits hardware-rendered glass/icon content.
                // Capture the visible source window so returning to it cannot
                // make navigation icons or the live player suddenly reappear.
                PixelCopy.request(activity.getWindow(), origin.backdrop, result -> {
                    if (activity.isFinishing() || activity.isDestroyed()) {
                        pending = null;
                        origin.release();
                        return;
                    }
                    if (result == PixelCopy.SUCCESS) {
                        copySourceCard(activity, origin);
                    } else {
                        captureSourceFallback(activity, card, origin);
                    }
                    removeSharedSource(activity, card, origin);
                    prepareGlassBackdrop(origin);
                    launch(activity, intent, origin);
                }, new Handler(Looper.getMainLooper()));
                return;
            } catch (IllegalArgumentException unavailableSurface) {
                // Fall back to the already captured view if no surface exists.
            }
        }
        captureSourceFallback(activity, card, origin);
        removeSharedSource(activity, card, origin);
        prepareGlassBackdrop(origin);
        launch(activity, intent, origin);
    }

    /**
     * Paints the travelling element out of the source pictures, by drawing the card again without it and copying that
     * patch over. Otherwise the element is seen twice: where it started and where it is flying.
     */
    private static void removeSharedSource(Activity activity, View card, Origin origin) {
        View source = origin.sharedElement == null ? null : origin.sharedElement.source();
        if (source == null || source == card || source.getVisibility() != View.VISIBLE) return;
        int[] sourceAt = new int[2];
        int[] cardAt = new int[2];
        source.getLocationOnScreen(sourceAt);
        card.getLocationOnScreen(cardAt);
        android.graphics.Rect patch = new android.graphics.Rect(sourceAt[0] - cardAt[0], sourceAt[1] - cardAt[1],
                sourceAt[0] - cardAt[0] + source.getWidth(), sourceAt[1] - cardAt[1] + source.getHeight());
        if (patch.left < 0 || patch.top < 0 || patch.right > card.getWidth() || patch.bottom > card.getHeight()) return;
        Bitmap without;
        source.setVisibility(View.INVISIBLE);
        try {
            without = effectSnapshot(card);
        } finally {
            source.setVisibility(View.VISIBLE);
        }
        float sx = (float) without.getWidth() / card.getWidth();
        float sy = (float) without.getHeight() / card.getHeight();
        android.graphics.Rect from = new android.graphics.Rect(Math.round(patch.left * sx),
                Math.round(patch.top * sy), Math.round(patch.right * sx), Math.round(patch.bottom * sy));
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        new Canvas(origin.card).drawBitmap(without, from,
                scaled(patch, 0f, 0f, origin.card, card.getWidth(), card.getHeight()), paint);
        View decor = activity.getWindow().getDecorView();
        new Canvas(origin.backdrop).drawBitmap(without, from,
                scaled(patch, origin.bounds.left, origin.bounds.top, origin.backdrop, decor.getWidth(),
                        decor.getHeight()), paint);
        without.recycle();
    }

    private static RectF scaled(android.graphics.Rect rect, float dx, float dy, Bitmap into, int width, int height) {
        float sx = (float) into.getWidth() / Math.max(1, width);
        float sy = (float) into.getHeight() / Math.max(1, height);
        return new RectF((rect.left + dx) * sx, (rect.top + dy) * sy, (rect.right + dx) * sx,
                (rect.bottom + dy) * sy);
    }

    /** Builds a small blurred source sample away from the UI/render threads. */
    private static void prepareGlassBackdrop(Origin origin) {
        if (!origin.glassEnabled) return;
        GLASS_BLUR_WORKER.execute(() -> {
            Bitmap blurred;
            synchronized (origin) {
                if (origin.released || origin.glassReleased) return;
                int width = Math.max(1, origin.backdrop.getWidth() / 4);
                int height = Math.max(1, origin.backdrop.getHeight() / 4);
                blurred = Bitmap.createScaledBitmap(origin.backdrop, width, height, true);
                if (blurred == origin.backdrop) blurred = origin.backdrop.copy(Bitmap.Config.ARGB_8888, true);
            }
            if (blurred == null) return;
            LegacyBlur.stackBlur(blurred, origin.glassBlurRadius);
            synchronized (origin) {
                if (origin.released || origin.glassReleased) {
                    if (!blurred.isRecycled()) blurred.recycle();
                    return;
                }
                if (origin.glassBackdrop != null && !origin.glassBackdrop.isRecycled()) {
                    origin.glassBackdrop.recycle();
                }
                origin.glassBackdrop = blurred;
            }
            new Handler(Looper.getMainLooper()).post(() -> {
                for (State state : STATES.values()) {
                    if (state.origin == origin && state.layer != null) state.layer.invalidate();
                }
            });
        });
    }

    private static void copySourceCard(Activity activity, Origin origin) {
        View decor = activity.getWindow().getDecorView();
        float sx = (float) origin.backdrop.getWidth() / Math.max(1, decor.getWidth());
        float sy = (float) origin.backdrop.getHeight() / Math.max(1, decor.getHeight());
        android.graphics.Rect source = new android.graphics.Rect(
                Math.round(origin.bounds.left * sx), Math.round(origin.bounds.top * sy),
                Math.round(origin.bounds.right * sx), Math.round(origin.bounds.bottom * sy));
        Canvas canvas = new Canvas(origin.card);
        canvas.drawBitmap(origin.backdrop, source,
                new RectF(0, 0, origin.card.getWidth(), origin.card.getHeight()),
                new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG));
    }

    private static void captureSourceFallback(Activity activity, View card, Origin origin) {
        View decor = activity.getWindow().getDecorView();
        Canvas canvas = new Canvas(origin.backdrop);
        canvas.scale((float) origin.backdrop.getWidth() / Math.max(1, decor.getWidth()),
                (float) origin.backdrop.getHeight() / Math.max(1, decor.getHeight()));
        decor.draw(canvas);
        Bitmap image = effectSnapshot(card);
        new Canvas(origin.card).drawBitmap(image, null,
                new RectF(0, 0, origin.card.getWidth(), origin.card.getHeight()), null);
        image.recycle();
    }

    private static void launch(Activity activity, Intent intent, Origin origin) {
        try {
            activity.startActivity(intent);
            activity.overridePendingTransition(0, 0);
        } catch (RuntimeException error) {
            pending = null;
            origin.release();
            throw error;
        }
    }

    /** Installs a full-window cover before the destination Activity's first draw. */
    public static void prepareEnter(Activity activity) {
        Origin origin = pending;
        if (origin == null || activity.getIntent().getLongExtra(EXTRA_TOKEN, -1) != origin.token) return;
        pending = null;
        State state = new State(origin);
        STATES.put(activity, state);
        activity.overridePendingTransition(0, 0);
        state.layer = new MorphLayer(activity, origin);
        ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
        decor.addView(state.layer, new ViewGroup.LayoutParams(-1, -1));
    }

    public static boolean isActive(Activity activity) { return STATES.containsKey(activity); }

    /** Sets the destination view for an optional source artwork/icon element. */
    public static boolean setSharedElementTarget(Activity activity, View target) {
        State state = STATES.get(activity);
        if (state == null || state.closing || state.origin.sharedElement == null || target == null) return false;
        state.origin.sharedElement.setTarget(activity, target);
        return true;
    }

    /** Replace the return card with another visible source item while the viewer is open. */
    static boolean updateReturnSource(Activity activity, View source) {
        State state = STATES.get(activity);
        if (state == null || state.closing || source == null || !source.isAttachedToWindow()
                || source.getWidth() <= 0 || source.getHeight() <= 0) return false;
        Origin origin = state.origin;
        Activity sourceActivity = origin.activity.get();
        if (sourceActivity == null || sourceActivity.isFinishing() || sourceActivity.isDestroyed()) return false;
        View decor = sourceActivity.getWindow().getDecorView();
        int[] sourcePosition = new int[2];
        int[] decorPosition = new int[2];
        source.getLocationOnScreen(sourcePosition);
        decor.getLocationOnScreen(decorPosition);
        Bitmap replacement = snapshot(source);
        synchronized (origin) {
            if (origin.released) {
                replacement.recycle();
                return false;
            }
            origin.bounds.set(sourcePosition[0] - decorPosition[0], sourcePosition[1] - decorPosition[1],
                    sourcePosition[0] - decorPosition[0] + source.getWidth(),
                    sourcePosition[1] - decorPosition[1] + source.getHeight());
            Bitmap previous = origin.card;
            origin.card = replacement;
            if (previous != null && !previous.isRecycled()) previous.recycle();
        }
        return true;
    }

    static Activity getSourceActivity(Activity activity) {
        State state = STATES.get(activity);
        return state == null ? null : state.origin.activity.get();
    }

    static View getSourceSearchRoot(Activity activity) {
        State state = STATES.get(activity);
        if (state == null) return null;
        View root = state.origin.sourceSearchRoot.get();
        Activity source = state.origin.activity.get();
        return root != null ? root : source == null ? null : source.getWindow().getDecorView();
    }

    public static boolean consumeReturn(Activity activity) {
        if (returning.get() != activity) return false;
        returning.clear();
        Origin origin = returnOrigin.get();
        returnOrigin.clear();
        if (origin == null || origin.backdrop.isRecycled()) return true;

        ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
        MorphLayer layer = new MorphLayer(activity, origin);
        layer.progress = 0f;
        layer.exiting = false;
        layer.setDestination(origin.backdrop);
        decor.addView(layer, new ViewGroup.LayoutParams(-1, -1));
        ValueAnimator fade = ValueAnimator.ofFloat(1f, 0f);
        ReturnState returnState = new ReturnState(origin, layer, fade);
        RETURN_LAYERS.put(activity, returnState);
        fade.setDuration(220L);
        fade.setInterpolator(new PathInterpolator(0.22f, 0.8f, 0.2f, 1f));
        fade.addUpdateListener(value -> {
            layer.setAlpha((float) value.getAnimatedValue());
            layer.invalidate();
        });
        fade.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (RETURN_LAYERS.remove(activity) == returnState) {
                    returnState.release();
                }
            }
        });
        decor.postOnAnimation(fade::start);
        return true;
    }

    /** Starts the enter morph after destination content has been laid out. */
    public static void startEnter(Activity activity, View content) {
        startEnter(activity, content, null);
    }

    public static void startEnter(Activity activity, View content, Runnable complete) {
        State state = STATES.get(activity);
        if (state == null) {
            activity.startPostponedEnterTransition();
            if (complete != null) complete.run();
            return;
        }
        if (state.animator != null || state.enterPending || state.closing) return;
        state.enterComplete = complete;
        if (content == null || content.getWidth() == 0 || content.getHeight() == 0) {
            release(activity);
            return;
        }
        state.enterPending = true;
        state.layer.bringToFront();
        View decor = activity.getWindow().getDecorView();
        // Let the destination render one complete frame before snapshotting it.
        // The morph layer already covers the window, so this avoids capturing
        // a half-bound RecyclerView or an image view before its first layout.
        decor.postOnAnimation(() -> {
            if (!isEnterStateCurrent(activity, state)) {
                state.enterPending = false;
                return;
            }
            awaitContent(activity, state, decor, SystemClock.uptimeMillis() + AWAIT_CONTENT_MS);
        });
    }

    /** A view with this tag holds the morph back while it has no drawable, so the card never grows black. */
    public static final String TAG_AWAIT_DRAWABLE = "xime.morph.await-drawable";
    private static final long AWAIT_CONTENT_MS = 1500L;

    private static void awaitContent(Activity activity, State state, View decor, long deadline) {
        decor.postOnAnimation(() -> {
            if (isEnterStateCurrent(activity, state)
                    && SystemClock.uptimeMillis() < deadline && isAwaitingDrawable(decor)) {
                awaitContent(activity, state, decor, deadline);
                return;
            }
            state.enterPending = false;
            if (!isEnterStateCurrent(activity, state)) return;
            captureDestination(activity, state);
            animate(activity, state, false);
        });
    }

    private static ImageView findHero(View view) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (view instanceof ImageView && TAG_AWAIT_DRAWABLE.equals(view.getTag())) {
            boolean ready = ((ImageView) view).getDrawable() != null && view.getGlobalVisibleRect(new Rect());
            return ready ? (ImageView) view : null;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                ImageView found = findHero(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static boolean isAwaitingDrawable(View view) {
        if (view.getVisibility() != View.VISIBLE) return false;
        if (view instanceof ImageView && TAG_AWAIT_DRAWABLE.equals(view.getTag())) {
            return ((ImageView) view).getDrawable() == null && view.getGlobalVisibleRect(new Rect());
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (isAwaitingDrawable(group.getChildAt(i))) return true;
            }
        }
        return false;
    }

    private static boolean isEnterStateCurrent(Activity activity, State state) {
        return STATES.get(activity) == state && !state.closing && state.layer != null
                && !activity.isFinishing() && !activity.isDestroyed();
    }

    private static void captureDestination(Activity activity, State state) {
        state.layer.setVisibility(View.INVISIBLE);
        MorphElement element = state.origin.sharedElement;
        View target = element == null ? null : element.target();
        if (target != null) element.captureTarget();
        int visibility = target == null ? View.VISIBLE : target.getVisibility();
        if (target != null) target.setVisibility(View.INVISIBLE);
        Bitmap destination;
        try {
            ImageView hero = findHero(activity.getWindow().getDecorView());
            state.layer.setHero(hero);
            int heroVisibility = hero == null ? View.VISIBLE : hero.getVisibility();
            if (hero != null) hero.setVisibility(View.INVISIBLE);
            try {
                destination = effectSnapshot(activity.getWindow().getDecorView());
            } finally {
                if (hero != null) hero.setVisibility(heroVisibility);
            }
        } finally {
            if (target != null) target.setVisibility(visibility);
            state.layer.setVisibility(View.VISIBLE);
        }
        state.layer.setDestination(destination);
    }

    private static void completeEnter(State state) {
        Runnable complete = state.enterComplete;
        state.enterComplete = null;
        if (complete != null) complete.run();
    }

    private static void invalidateTree(View view) {
        view.invalidate();
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                invalidateTree(group.getChildAt(i));
            }
        }
    }

    /** Record with a hardware canvas so RuntimeShader glass and rims are included. */
    private static Bitmap effectSnapshot(View view) {
        if (Build.VERSION.SDK_INT < 29) return snapshot(view);
        int width = Math.max(1, view.getWidth());
        int height = Math.max(1, view.getHeight());
        float scale = Math.min(1f, (float) Math.sqrt(4000000d / ((double) width * height)));
        int w = Math.max(1, Math.round(width * scale));
        int h = Math.max(1, Math.round(height * scale));
        android.media.ImageReader reader = null;
        android.graphics.HardwareRenderer renderer = null;
        android.media.Image image = null;
        android.hardware.HardwareBuffer buffer = null;
        Bitmap hardware = null;
        android.graphics.RenderNode node = new android.graphics.RenderNode("XimeCardMorph");
        try {
            reader = android.media.ImageReader.newInstance(w, h,
                    android.graphics.PixelFormat.RGBA_8888, 2,
                    android.hardware.HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE
                            | android.hardware.HardwareBuffer.USAGE_GPU_COLOR_OUTPUT);
            node.setPosition(0, 0, w, h);
            android.graphics.RecordingCanvas canvas = node.beginRecording(w, h);
            try {
                canvas.scale(scale, scale);
                invalidateTree(view);
                view.draw(canvas);
            } finally {
                node.endRecording();
            }
            renderer = new android.graphics.HardwareRenderer();
            renderer.setSurface(reader.getSurface());
            renderer.setContentRoot(node);
            renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw();
            image = reader.acquireLatestImage();
            if (image != null) {
                buffer = image.getHardwareBuffer();
                hardware = Bitmap.wrapHardwareBuffer(buffer,
                        android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB));
                if (hardware != null) {
                    Bitmap result = hardware.copy(Bitmap.Config.ARGB_8888, false);
                    if (result != null) return result;
                }
            }
        } catch (RuntimeException error) {
            android.util.Log.w("CardMorpher", "Hardware effect capture unavailable", error);
        } finally {
            if (hardware != null) hardware.recycle();
            if (buffer != null) buffer.close();
            if (image != null) image.close();
            if (renderer != null) renderer.destroy();
            if (reader != null) reader.close();
            node.discardDisplayList();
        }
        return snapshot(view);
    }

    /** Prepare the reverse morph for a swipe-controlled dismissal. */
    public static boolean beginInteractiveDismiss(Activity activity) {
        State state = STATES.get(activity);
        if (state == null || state.closing || state.enterPending || state.animator != null) return false;
        if (state.layer == null) {
            state.layer = new MorphLayer(activity, state.origin);
            ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
            decor.addView(state.layer, new ViewGroup.LayoutParams(-1, -1));
            state.progress = 1f;
        }
        if (state.layer.destination == null) captureDestination(activity, state);
        state.interactiveDismiss = true;
        state.layer.exiting = true;
        state.layer.interactivePan = true;
        state.layer.settlingFromPan = false;
        state.layer.returningFromPan = false;
        state.layer.dragX = 0f;
        state.layer.dragY = 0f;
        state.layer.dragScale = 1f;
        state.layer.progress = state.progress = 1f;
        state.layer.invalidate();
        return true;
    }

    /** Update the interactive close position; 1 is full screen and 0 is the source card. */
    public static boolean updateInteractiveDismiss(Activity activity, float progress, float dragY) {
        return updateInteractiveDismiss(activity, progress, 0f, dragY);
    }

    /** Update the interactive close position using both finger-pan axes. */
    public static boolean updateInteractiveDismiss(Activity activity, float progress, float dragX, float dragY) {
        State state = STATES.get(activity);
        if (state == null || !state.interactiveDismiss || state.layer == null) return false;
        state.progress = Math.max(0f, Math.min(1f, progress));
        state.layer.exiting = true;
        state.layer.interactivePan = true;
        state.layer.dragX = dragX;
        state.layer.dragY = Math.max(0f, dragY);
        float height = Math.max(1f, state.layer.getHeight());
        state.layer.dragScale = 1f - Math.min(0.14f, state.layer.dragY / height * 0.14f);
        state.layer.progress = state.progress;
        state.layer.invalidate();
        return true;
    }

    /** Return the viewer to its full-screen state after an abandoned swipe. */
    public static boolean cancelInteractiveDismiss(Activity activity) {
        State state = STATES.get(activity);
        if (state == null || !state.interactiveDismiss || state.closing || state.layer == null) return false;
        state.interactiveDismiss = false;
        state.layer.returningFromPan = true;
        state.layer.panStartProgress = state.progress;
        state.layer.panStartX = state.layer.dragX;
        state.layer.panStartY = state.layer.dragY;
        state.layer.panStartScale = state.layer.dragScale;
        int generation = ++state.generation;
        if (state.animator != null) state.animator.cancel();
        ValueAnimator animator = ValueAnimator.ofFloat(state.progress, 1f);
        state.animator = animator;
        animator.setDuration(Math.max(100L, (long) (220L * (1f - state.progress))));
        animator.setInterpolator(new PathInterpolator(0.22f, 0.8f, 0.2f, 1f));
        animator.addUpdateListener(value -> {
            state.progress = (float) value.getAnimatedValue();
            state.layer.progress = state.progress;
            state.layer.invalidate();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (generation != state.generation) return;
                state.animator = null;
                state.layer.exiting = false;
                state.layer.interactivePan = false;
                state.layer.returningFromPan = false;
                detachLayer(state);
                completeEnter(state);
            }
        });
        animator.start();
        return true;
    }

    /** Starts the reverse morph; returns false when no morph is active. */
    public static boolean finish(Activity activity) {
        State state = STATES.get(activity);
        if (state == null) return false;
        if (state.closing) return true;
        state.closing = true;
        if (state.interactiveDismiss && state.layer != null) {
            state.layer.interactivePan = false;
            state.layer.returningFromPan = false;
            state.layer.settlingFromPan = true;
            state.layer.panStartProgress = Math.max(0.001f, state.progress);
            state.layer.panStartX = state.layer.dragX;
            state.layer.panStartY = state.layer.dragY;
            state.layer.panStartScale = state.layer.dragScale;
        }
        state.interactiveDismiss = false;
        if (state.layer == null) {
            state.layer = new MorphLayer(activity, state.origin);
            ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
            decor.addView(state.layer, new ViewGroup.LayoutParams(-1, -1));
            state.progress = 1f;
            captureDestination(activity, state);
        } else if (state.layer.destination == null) {
            captureDestination(activity, state);
        }
        animate(activity, state, true);
        return true;
    }

    private static void animate(Activity activity, State state, boolean closing) {
        state.layer.exiting = closing;
        int generation = ++state.generation;
        if (state.animator != null) state.animator.cancel();
        float target = closing ? 0f : 1f;
        ValueAnimator animator = ValueAnimator.ofFloat(state.progress, target);
        state.animator = animator;
        animator.setDuration(Math.max(100L, (long) ((closing ? 420L : state.origin.durationMs)
                * Math.abs(target - state.progress))));
        // Opening springs out of the card, overshoots a little and settles, the
        // way the Compositor opens a window. Closing keeps the plain ease.
        final boolean spring = !closing && state.progress <= 0.001f;
        animator.setInterpolator(spring ? new SpringCurve(SpringCurve.BOUNCY)
                : closing ? SpringCurve.clamped(SpringCurve.FIRM)
                : new PathInterpolator(0.22f, 0.8f, 0.2f, 1f));
        if (closing) animator.setDuration(Math.max(140L, (long) (520L * Math.abs(target - state.progress))));
        if (spring) animator.setDuration(Math.max(state.origin.durationMs, 560L));
        animator.addUpdateListener(value -> {
            float raw = (float) value.getAnimatedValue();
            state.progress = Math.min(1f, raw);
            state.layer.progress = raw;
            state.layer.invalidate();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (generation != state.generation) return;
                state.animator = null;
                if (closing) {
                    // Keep the collapsed frame covering the detail window until
                    // onDestroy releases it. Removing it here flashes the full
                    // detail screen before the source activity becomes visible.
                    returning = new WeakReference<>(state.origin.activity.get());
                    returnOrigin = new WeakReference<>(state.origin);
                    activity.finish();
                    activity.overridePendingTransition(0, 0);
                } else {
                    detachLayer(state);
                    completeEnter(state);
                }
            }
        });
        animator.start();
    }

    private static void detachLayer(State state) {
        if (state.layer == null) return;
        if (state.layer.getParent() instanceof ViewGroup) {
            ((ViewGroup) state.layer.getParent()).removeView(state.layer);
        }
        state.layer.release();
        state.layer = null;
    }

    /** Releases overlay bitmaps and animation state from Activity.onDestroy(). */
    public static void release(Activity activity) {
        ReturnState returnState = RETURN_LAYERS.remove(activity);
        if (returnState != null) returnState.release();
        State state = STATES.remove(activity);
        if (state == null) return;
        ++state.generation;
        if (state.animator != null) state.animator.cancel();
        detachLayer(state);
        completeEnter(state);
        if (!state.closing) state.origin.release();
    }

    /** Draw snapshots inside one moving mask; text is never stretched or re-laid out. */
    private static final class MorphLayer extends View {
        final Origin origin;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        final Paint glassPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        final Paint glassTintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Matrix glassShaderMatrix = new Matrix();
        final Path mask = new Path();
        final RectF screen = new RectF();
        final RectF bounds = new RectF();
        final RectF artwork = new RectF();
        final float[] cornerRadii = new float[8];
        final float[] screenCornerRadii = new float[8];
        Bitmap destination;
        Bitmap glassShaderBitmap;
        BitmapShader glassBlurShader;
        RimShader rimShader;
        float progress;
        boolean exiting;
        boolean interactivePan;
        boolean settlingFromPan;
        boolean returningFromPan;
        float dragY;
        float dragX;
        float dragScale = 1f;
        float panStartX;
        float panStartY;
        float panStartScale = 1f;
        float panStartProgress = 1f;
        MorphLayer(Activity activity, Origin origin) {
            super(activity);
            this.origin = origin;
            setClickable(true);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            setElevation(100000f);
        }
        @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            super.onSizeChanged(width, height, oldWidth, oldHeight);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                WindowInsets insets = getRootWindowInsets();
                if (insets == null) return;
                int[] positions = {RoundedCorner.POSITION_TOP_LEFT, RoundedCorner.POSITION_TOP_RIGHT,
                        RoundedCorner.POSITION_BOTTOM_RIGHT, RoundedCorner.POSITION_BOTTOM_LEFT};
                for (int i = 0; i < positions.length; i++) {
                    RoundedCorner corner = insets.getRoundedCorner(positions[i]);
                    float radius = corner == null ? 0f : corner.getRadius();
                    screenCornerRadii[i * 2] = radius;
                    screenCornerRadii[i * 2 + 1] = radius;
                }
            }
        }

        private android.graphics.drawable.Drawable hero;
        private final RectF heroRect = new RectF();

        /** The picture that grows from the card into its place on the destination screen. */
        void setHero(ImageView view) {
            hero = null;
            if (view == null) return;
            int[] at = new int[2];
            int[] own = new int[2];
            view.getLocationInWindow(at);
            getLocationInWindow(own);
            hero = view.getDrawable();
            heroRect.set(0, 0, hero.getIntrinsicWidth(), hero.getIntrinsicHeight());
            if (heroRect.isEmpty()) {
                hero = null;
                return;
            }
            view.getImageMatrix().mapRect(heroRect);
            // A view as tall as the window ends up at its top: the viewer is still pushed down by the
            // status bar inset at this point and slides back once the bar hides.
            int top = view.getHeight() >= getHeight() ? 0 : at[1] - own[1];
            heroRect.offset(at[0] - own[0] + view.getPaddingLeft(), top + view.getPaddingTop());
        }

        /**
         * Draws the picture between its card (amount 0) and {@code from}, where it sits on the
         * destination screen (amount 1), with that screen at {@code backdrop} opacity behind it.
         */
        private void drawHero(Canvas canvas, RectF from, float amount, float backdrop) {
            float open = smooth(0f, 1f, amount);
            paint.setAlpha(Math.round(255f * backdrop));
            canvas.drawBitmap(destination, null, screen, paint);
            bounds.set(mix(origin.bounds.left, from.left, amount), mix(origin.bounds.top, from.top, amount),
                    mix(origin.bounds.right, from.right, amount), mix(origin.bounds.bottom, from.bottom, amount));
            for (int i = 0; i < cornerRadii.length; i++) cornerRadii[i] = origin.radius * (1f - open);
            mask.reset();
            mask.addRoundRect(bounds, cornerRadii, Path.Direction.CW);
            int width = hero.getIntrinsicWidth();
            int height = hero.getIntrinsicHeight();
            float scale = Math.max(bounds.width() / width, bounds.height() / height);
            int saved = canvas.save();
            canvas.clipPath(mask);
            canvas.translate(bounds.centerX() - width * scale / 2f, bounds.centerY() - height * scale / 2f);
            canvas.scale(scale, scale);
            hero.draw(canvas);
            canvas.restoreToCount(saved);
            // Land on the card exactly, also when another picture was swiped to in the viewer.
            float cardAlpha = exiting ? 1f - smooth(0f, 0.25f, amount) : 0f;
            if (cardAlpha > 0f) {
                paint.setAlpha(Math.round(255f * cardAlpha));
                canvas.drawBitmap(origin.card, null, bounds, paint);
            }
        }

        private static float mix(float card, float full, float amount) {
            return card + (full - card) * amount;
        }

        /** Where the picture is while the whole screen is dragged by (x, y) and scaled. */
        private RectF panned(float x, float y, float scale) {
            float cx = screen.centerX();
            float cy = screen.centerY();
            return new RectF(cx + (heroRect.left - cx) * scale + x, cy + (heroRect.top - cy) * scale + y,
                    cx + (heroRect.right - cx) * scale + x, cy + (heroRect.bottom - cy) * scale + y);
        }

        void setDestination(Bitmap bitmap) {
            if (destination != null) destination.recycle();
            destination = bitmap;
        }
        void release() {
            if (destination != null && destination != origin.backdrop) destination.recycle();
            destination = null;
        }
        private float mix(float start, float end) { return start + (end - start) * progress; }
        private static float smooth(float start, float end, float value) {
            float t = Math.max(0f, Math.min(1f, (value - start) / (end - start)));
            return t * t * (3f - 2f * t);
        }
        private void drawGlassSurface(Canvas canvas) {
            float transitionOpacity = exiting
                    ? smooth(0.22f, 0.9f, progress)
                    : 1f - smooth(0.22f, 0.9f, progress);
            float opacity = origin.glassOpacity * transitionOpacity;
            if (opacity <= 0f) return;
            Bitmap backdrop = origin.getGlassBackdrop();
            if (backdrop != null && !backdrop.isRecycled()) {
                if (glassShaderBitmap != backdrop || glassBlurShader == null) {
                    glassShaderBitmap = backdrop;
                    glassBlurShader = new BitmapShader(backdrop, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                    glassPaint.setShader(glassBlurShader);
                }
                glassShaderMatrix.setScale(backdrop.getWidth() / Math.max(1f, screen.width()),
                        backdrop.getHeight() / Math.max(1f, screen.height()));
                glassBlurShader.setLocalMatrix(glassShaderMatrix);
                glassPaint.setAlpha(Math.round(255f * opacity));
                canvas.drawRect(screen, glassPaint);
            }
            glassTintPaint.setColor(Color.rgb(Color.red(origin.glassTintColor),
                    Color.green(origin.glassTintColor), Color.blue(origin.glassTintColor)));
            glassTintPaint.setAlpha(Math.round(Color.alpha(origin.glassTintColor) * opacity));
            canvas.drawPath(mask, glassTintPaint);
        }

        private void drawMovingRim(Canvas canvas) {
            float transitionOpacity = exiting
                    ? smooth(0.3f, 0.92f, progress)
                    : 1f - smooth(0.3f, 0.92f, progress);
            float intensity = origin.rimIntensity * transitionOpacity;
            if (intensity <= 0f || bounds.isEmpty()) return;
            float density = getResources().getDisplayMetrics().density;
            if (rimShader == null) {
                // Keep the morph rim balanced on both vertical edges. The default
                // directional profile is intentionally brighter at the left, which
                // can look like a white glitch as that edge sweeps across the screen.
                rimShader = new RimShader().setLightProfile(0.34f, 0.34f, 0.14f, 0.14f);
            }
            rimShader.draw(canvas, bounds, cornerRadii, intensity, density);
        }

        private void drawSharedElement(Canvas canvas) {
            if (origin.sharedElement != null) origin.sharedElement.draw(canvas, progress);
        }

        private void drawSwipeFrame(Canvas canvas) {
            paint.setAlpha(255);
            canvas.drawBitmap(origin.backdrop, null, screen, paint);
            if (destination == null) return;

            float panX;
            float panY;
            float panScale;
            float t;
            float dragFraction;
            if (settlingFromPan) {
                t = Math.max(0f, Math.min(1f, progress / panStartProgress));
                panX = panStartX * t;
                panY = panStartY * t;
                panScale = 1f + (panStartScale - 1f) * t;
                dragFraction = Math.min(1f, panStartY / Math.max(1f, screen.height() * 0.82f)) * t;
            } else if (returningFromPan) {
                float span = Math.max(0.001f, 1f - panStartProgress);
                t = Math.max(0f, Math.min(1f, (1f - progress) / span));
                panX = panStartX * t;
                panY = panStartY * t;
                panScale = 1f + (panStartScale - 1f) * t;
                dragFraction = Math.min(1f, panStartY / Math.max(1f, screen.height() * 0.82f)) * t;
            } else {
                panX = dragX;
                panY = dragY;
                panScale = dragScale;
                t = Math.max(0f, Math.min(1f, 1f - panY / Math.max(1f, screen.height() * 0.82f)));
                dragFraction = 1f - t;
            }

            if (hero != null) {
                if (settlingFromPan) {
                    float dragged = Math.min(1f, panStartY / Math.max(1f, screen.height() * 0.82f));
                    drawHero(canvas, panned(panStartX, panStartY, panStartScale), t, (1f - dragged) * t);
                } else {
                    drawHero(canvas, panned(panX, panY, panScale), 1f, 1f - dragFraction);
                }
                return;
            }

            float width = screen.width() * panScale;
            float height = screen.height() * panScale;
            float left = panX + (screen.width() - width) * 0.5f;
            float top = panY + (screen.height() - height) * 0.5f;
            RectF panBounds = new RectF(left, top, left + width, top + height);
            if (settlingFromPan) {
                bounds.set(origin.bounds.left + (panBounds.left - origin.bounds.left) * t,
                        origin.bounds.top + (panBounds.top - origin.bounds.top) * t,
                        origin.bounds.right + (panBounds.right - origin.bounds.right) * t,
                        origin.bounds.bottom + (panBounds.bottom - origin.bounds.bottom) * t);
            } else {
                bounds.set(panBounds);
            }

            // The source scene dims as the viewer pans away from it.
            paint.setColor(Color.BLACK);
            paint.setAlpha(Math.round(110f * dragFraction));
            canvas.drawRect(screen, paint);

            float maxRadius = 18f * getResources().getDisplayMetrics().density;
            float startRadius = maxRadius * dragFraction;
            float radius = settlingFromPan
                    ? startRadius * t + origin.radius * (1f - t)
                    : returningFromPan ? startRadius * t : startRadius;
            for (int i = 0; i < cornerRadii.length; i++) cornerRadii[i] = radius;
            mask.reset();
            mask.addRoundRect(bounds, cornerRadii, Path.Direction.CW);
            int saved = canvas.save();
            canvas.clipPath(mask);
            canvas.drawColor(Color.BLACK);
            float destinationAlpha = settlingFromPan ? t : 1f;
            paint.setAlpha(Math.round(255f * destinationAlpha));
            canvas.drawBitmap(destination, null, bounds, paint);
            if (settlingFromPan) {
                float cardAlpha = 1f - t;
                if (cardAlpha > 0f) {
                    paint.setAlpha(Math.round(255f * cardAlpha));
                    canvas.drawBitmap(origin.card, null, bounds, paint);
                }
            }
            drawGlassSurface(canvas);
            canvas.restoreToCount(saved);
            drawSharedElement(canvas);
            drawMovingRim(canvas);
        }

        @Override protected void onDraw(Canvas canvas) {
            screen.set(0, 0, getWidth(), getHeight());
            if (!exiting) {
                // Reveal the destination through an expanding rounded window.
                // Keep the source artwork at its original size so it fades in
                // place instead of zooming up and ghosting the screen content.
                paint.setAlpha(255);
                canvas.drawBitmap(origin.backdrop, null, screen, paint);
                if (destination == null) {
                    paint.setAlpha(255);
                    canvas.drawBitmap(origin.card, null, origin.bounds, paint);
                    // Waiting for the destination: the element was painted out of the backdrop, so draw it in place.
                    drawSharedElement(canvas);
                    return;
                }
                if (hero != null) {
                    drawHero(canvas, heroRect, progress, smooth(0f, 1f, progress));
                    return;
                }
                bounds.set(mix(origin.bounds.left, 0), mix(origin.bounds.top, 0),
                        mix(origin.bounds.right, getWidth()),
                        mix(origin.bounds.bottom, getHeight()));
                float cornerProgress = smooth(0f, 1f, progress);
                for (int i = 0; i < cornerRadii.length; i++) {
                    cornerRadii[i] = origin.radius
                            + (screenCornerRadii[i] - origin.radius) * cornerProgress;
                }
                mask.reset();
                mask.addRoundRect(bounds, cornerRadii, Path.Direction.CW);
                int saved = canvas.save();
                canvas.clipPath(mask);
                paint.setAlpha(255);
                canvas.drawBitmap(destination, null, screen, paint);
                drawGlassSurface(canvas);
                float cardAlpha = 1f - smooth(0.02f, 0.3f, progress);
                if (cardAlpha > 0f) {
                    paint.setAlpha(Math.round(255f * cardAlpha));
                    canvas.drawBitmap(origin.card, null, origin.bounds, paint);
                }
                canvas.restoreToCount(saved);
                drawSharedElement(canvas);
                drawMovingRim(canvas);
                return;
            }
            if (exiting && (interactivePan || settlingFromPan)) {
                drawSwipeFrame(canvas);
                return;
            }
            paint.setAlpha(exiting ? 255
                    : Math.round(255f * (1f - smooth(0.15f, 0.8f, progress))));
            canvas.drawBitmap(origin.backdrop, null, screen, paint);
            if (destination == null) return;
            if (hero != null) {
                drawHero(canvas, heroRect, progress, smooth(0f, 1f, progress));
                return;
            }
            // The background recedes gently while the card takes focus.
            paint.setColor(Color.BLACK);
            paint.setAlpha(Math.round(28f * progress));
            canvas.drawRect(screen, paint);
            bounds.set(mix(origin.bounds.left, 0), mix(origin.bounds.top, 0),
                    mix(origin.bounds.right, getWidth()), mix(origin.bounds.bottom, getHeight()));
            // Morph all four corners for the entire journey. The exact same
            // progress reverses the radius on close, with no late switch to
            // square corners or jump when the live screen replaces the layer.
            float cornerProgress = smooth(0f, 1f, progress);
            for (int i = 0; i < cornerRadii.length; i++) {
                cornerRadii[i] = origin.radius
                        + (screenCornerRadii[i] - origin.radius) * cornerProgress;
            }
            mask.reset();
            mask.addRoundRect(bounds, cornerRadii, Path.Direction.CW);
            int saved = canvas.save();
            canvas.clipPath(mask);
            // The card's own colour behind the cross fade: black showed as a dark box.
            paint.setColor(origin.card.getPixel(Math.min(4, origin.card.getWidth() - 1),
                    origin.card.getHeight() / 2) | 0xFF000000);
            paint.setAlpha(255);
            canvas.drawRect(bounds, paint);
            // Reveal destination at its real coordinates, instead of squeezing
            // the entire screen into a row or running nested shared elements.
            float destinationAlpha = exiting
                    ? smooth(0.03f, 0.55f, progress)
                    : 1f - smooth(0.03f, 0.55f, progress);
            paint.setAlpha(Math.round(255f * destinationAlpha));
            canvas.drawBitmap(destination, null, screen, paint);
            drawGlassSurface(canvas);
            float cardAlpha = 1f - smooth(0.02f, 0.32f, progress);
            if (cardAlpha > 0f) {
                float height = origin.card.getHeight() * bounds.width() / origin.card.getWidth();
                artwork.set(bounds.left, bounds.centerY() - height / 2f,
                        bounds.right, bounds.centerY() + height / 2f);
                paint.setAlpha(Math.round(255f * cardAlpha));
                canvas.drawBitmap(origin.card, null, artwork, paint);
            }
            canvas.restoreToCount(saved);
            drawSharedElement(canvas);
            drawMovingRim(canvas);
        }
    }
}
