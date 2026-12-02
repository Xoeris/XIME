package xime.media.ui;


import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.FileObserver;
import android.util.AttributeSet;
import android.util.Log;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.constraintlayout.widget.ConstraintSet;
import androidx.core.content.ContextCompat;
import androidx.dynamicanimation.animation.FloatValueHolder;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.transition.Transition;
import androidx.transition.TransitionManager;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.json.JSONArray;
import org.json.JSONObject;
import xime.R;
import xime.core.theme.ThemeManager;
import xime.imaging.Prism;
import xime.imaging.PrismOptions;
import xime.media.MediaPrefs;
import xime.media.Metadata;
import xime.media.PlaybackSession;
import xime.media.MediaFilePlaybackSession;
import android.net.Uri;
import xime.media.PlaybackSessionListener;
import xime.media.PlaybackSnapshot;
import xime.media.Queue;
import xime.media.Signal;
import xime.media.music.Music;
import xime.media.music.MusicEngine;
import xime.media.music.lyrics.Lyrics;
import xime.media.music.lyrics.LyricsSystem;
import xime.ui.bar.LinearProgressBar;
import xime.ui.common.IconButton;
import xime.ui.layout.BlurLayout;
import xime.ui.layout.ConstraintLayout;
import xime.ui.layout.FlowLayout;
import xime.ui.layout.Layout;
import xime.ui.layout.PagerLayout;
import xime.ui.layout.ReflectLayout;
import xime.ui.menu.HeaderMenu;
import xime.ui.view.BlurView;
import xime.ui.view.GapView;
import xime.ui.view.PictureView;

public class MediaPlayerView extends Layout {
    /** MPW is the searchable abbreviation for MediaPlayerView. */
    public static final String MPW = "MediaPlayerView";

    /** Named presentation states controlled by {@link #setState(State)}. */
    public enum State {
        MINI,
        COMPACT,
        EXPAND,
        FULLSCREEN
    }

    /** The latest state, shared by every player view of the process and saved for the next launch. */
    private static volatile State processSessionState = State.MINI;
    private static boolean processSessionStateInitialized;
    private static final String STATE_PREFS = "xime_player_view";
    private static final String STATE_KEY = "state";

    private void rememberProcessState(State state) {
        synchronized (MediaPlayerView.class) {
            processSessionState = state;
            processSessionStateInitialized = true;
        }
        getContext().getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
                .edit().putString(STATE_KEY, state.name()).apply();
    }

    /** The state left by the last run. A fresh launch never starts in fullscreen, where nothing may be loaded yet. */
    private State savedState(State fallback) {
        String saved = getContext().getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE).getString(STATE_KEY, null);
        for (State state : State.values()) {
            if (state.name().equals(saved)) return state == State.FULLSCREEN ? State.EXPAND : state;
        }
        return fallback;
    }

    /** Set while a restored fullscreen is waiting for the view to be attached. */
    private boolean restoringFullscreen;

    /** What is on screen now. Reading it changes nothing. */
    private State currentState() {
        if (isFullscreenOpen() || restoringFullscreen) return State.FULLSCREEN;
        if (pausedCompact) return State.MINI;
        return isProgressCollapsed ? State.COMPACT : State.EXPAND;
    }

    /** Restore the current app-process state, using the supplied default on first creation. */
    public void initializeSessionState(State defaultState) {
        if (defaultState == null) throw new IllegalArgumentException("defaultState cannot be null");
        State restore;
        synchronized (MediaPlayerView.class) {
            if (!processSessionStateInitialized) {
                processSessionState = savedState(defaultState);
                processSessionStateInitialized = true;
            }
            restore = processSessionState;
        }

        // This is a newly created activity-local view. Restore its geometry before
        // attaching it so activity navigation does not animate from the default Mini state.
        // A restored state was the user's choice: a "paused" update on attach must not shrink it.
        pausedCompactDismissedByUser = restore != State.MINI;
        restoringFullscreen = restore == State.FULLSCREEN;
        autoPausedCompact = false;
        pausedCompact = restore == State.MINI;
        isProgressCollapsed = restore == State.MINI || restore == State.COMPACT;
        expandedBeforePausedCompact = restore == State.EXPAND;
        if (restore == State.FULLSCREEN) isProgressCollapsed = false;
        if (flexRoot != null && playerContent != null) applyLayoutState();
        updateCompactArtworkRotation();
        if (restore == State.FULLSCREEN) {
            addOnAttachStateChangeListener(new OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View view) {
                    removeOnAttachStateChangeListener(this);
                    post(MediaPlayerView.this::openFullscreenPlayer);
                }
                @Override public void onViewDetachedFromWindow(View view) {}
            });
        }
        rememberProcessState(restore);
    }


    /** Internal gesture-order representation for the public named player states. */
    private enum PlayerPresentationStage {
        VERY_COMPACT,
        COMPACT,
        EXPANDED,
        FULLSCREEN;

        PlayerPresentationStage next() {
            int next = Math.min(ordinal() + 1, values().length - 1);
            return values()[next];
        }

        PlayerPresentationStage previous() {
            int previous = Math.max(ordinal() - 1, 0);
            return values()[previous];
        }
    }

    public boolean isAnimating = false;
    /** Which expand or collapse owns the card right now. */
    private int expandGeneration = 0;
    public boolean isProgressCollapsed = true;
    /** The bevel of the card while it is collapsed: top left, top right, bottom left, bottom right. */
    private static final float[] BEVEL_COLLAPSED = {0.75f, 0.50f, 0.25f, 0.15f};
    /** The bevel of the card while it is expanded, which is softer on purpose. */
    private static final float[] BEVEL_EXPANDED = {0.60f, 0.40f, 0.20f, 0.10f};
    public boolean playerHiddenAttr = false;
    private boolean suppressAutoVisibility = false;

    public interface OnMediaSwipeNavigateListener {
        /** @param direction +1 for next (swipe left), -1 for previous (swipe right). */
        boolean onMediaSwipeNavigate(int direction);
    }

    private boolean galleryVideoGesturesEnabled = false;
    private OnMediaSwipeNavigateListener mediaSwipeNavigateListener;

    public void setGalleryVideoGesturesEnabled(boolean enabled) {
        this.galleryVideoGesturesEnabled = enabled;
    }

    public boolean isGalleryVideoGesturesEnabled() {
        return galleryVideoGesturesEnabled;
    }

    public void setOnMediaSwipeNavigateListener(@Nullable OnMediaSwipeNavigateListener listener) {
        this.mediaSwipeNavigateListener = listener;
    }

    boolean hasMediaSwipeNavigateListener() {
        return mediaSwipeNavigateListener != null;
    }

    boolean dispatchMediaSwipeNavigate(int direction) {
        if (mediaSwipeNavigateListener != null) {
            return mediaSwipeNavigateListener.onMediaSwipeNavigate(direction);
        }
        if (playbackSession != null) {
            if (direction > 0) playbackSession.next();
            else playbackSession.previous();
            return true;
        }
        if (musicEngine != null) {
            if (direction > 0) musicEngine.playNext();
            else musicEngine.playPrevious();
            return true;
        }
        return false;
    }

    public void setSuppressAutoVisibility(boolean suppress) {
        this.suppressAutoVisibility = suppress;
        if (suppress) setVisibility(GONE);
    }
    /** Opt-in paused state used by the persistent mini players in supported apps. */
    private boolean pausedCompactEnabled = false;
    private boolean pausedCompact = false;
    private boolean pausedCompactDismissedByUser = false;
    /** True only when pause caused this compact state, so playback can restore it. */
    private boolean autoPausedCompact = false;
    private boolean expandedBeforePausedCompact = false;
    /** Slow, continuous spin used by the album-art disc in Very Compact mode. */
    private android.animation.ObjectAnimator compactArtworkRotation;
    private float compactArtworkRotationAngle;
    public static final int LAYOUT_COMPACT = 1;
    public static final int LAYOUT_EXPAND = 2;
    public static final int LAYOUT_MINI = 3;

    public int compactLayoutResId = LAYOUT_COMPACT;
    public int expandLayoutResId = LAYOUT_EXPAND;
    public int miniLayoutResId = LAYOUT_MINI;

    private final ConstraintSet compactSet = new ConstraintSet();
    private final ConstraintSet expandSet = new ConstraintSet();
    private final ConstraintSet widgetSet = new ConstraintSet();
    private boolean isLayoutCached = false;

    private ConstraintLayout flexRoot;
    private BlurLayout glassWrapper;
    private ConstraintLayout playerContent;
    private AnimatedGradientLayout animatedGradientBackground;
    private SpectrumLayout spectrumBackground;
    private PagerLayout mainPager;
    private View albumArtContainer;
    private FrameLayout expandedVideoLayer;
    private ImageView albumArt;
    public TextView trackTitle;
    public TextView trackArtist;
    public ImageView playPauseButton;
    public ImageView shuffleButton;
    public ImageView repeatButton;
    private View nextButton;
    private View previousButton;
    public LinearProgressBar progressBar;
    private TextView currentTimeText;
    private TextView totalTimeText;

    private FlowLayout lyricsPage;
    private LyricsView lyricsView;
    private IconButton btnSyncLyrics;
    private IconButton btnFullscreenLyrics;
    private FullscreenPlayerView fullscreenPlayerView;
    private Lyrics currentLyrics = new Lyrics();
    private boolean isLyricsAutoScrollEnabled = true;
    private boolean isUserScrollingLyrics = false;
    private long lastUserScrollTime = 0;
    private static final long SCROLL_RESUME_DELAY = 3000;

    private FileObserver lyricFileObserver;

    private PagerLayout bioPager;
    private View bioItemView;
    private String currentBioArtist = "";
    private ArtistInfo currentArtistInfo;

    private OrbitLayout queueRecyclerView;
    private TextView queueStatusText;

    private boolean isLightContrastMode = false;
    private boolean lastShuffleEnabled = false;
    private Queue.RepeatMode lastRepeatMode = Queue.RepeatMode.NONE;

    private MusicEngine musicEngine;
    /** The active PlaybackSession that drives transport commands and core UI. */
    private PlaybackSession playbackSession;
    private MediaContentView mediaContentView;
    private MediaFilePlaybackSession renderedSession;
    private Uri displayedMediaUri;
    private int displayedQueueRevision = -1;
    private final PlaybackSessionListener sessionListener = new PlaybackSessionListener() {
        @Override
        public void onSnapshotUpdated(PlaybackSnapshot snapshot) {
            PlaybackSession source = playbackSession;
            post(() -> { if (source == playbackSession) applySnapshot(snapshot); });
        }
        @Override
        public void onSessionAvailabilityChanged(boolean available) {
            post(() -> {
                setVisibility(available ? VISIBLE : GONE);
            });
        }
    };
    private View.OnClickListener externalClickListener;
    private GestureDetector gestureDetector;
    private float initialTouchX;
    private float initialTouchY;
    private boolean isSwiping = false;
    private static final int SWIPE_THRESHOLD = 100;
    /** How far the card has been dragged with the finger. */
    private float swipeDragOffset = 0f;
    /** True while the card is being dragged with the finger. */
    private boolean swipeDragging = false;
    /** True while the card is being morphed by a drag. */
    private boolean swipeMorphing = false;
    /** True while a touch is taking the card over from a settle. */
    private boolean dragTakeover = false;
    /** The speed of the release, in progress a second. */
    private float dragReleaseVelocity = 0f;
    /** How far out the card was pulled at its widest. */
    private float dragPeakProgress = 0f;
    /** How far the finger has travelled since it went down. */
    private float swipePathLength = 0f;
    /** Where the finger was the last time it moved. */
    private float lastTouchX, lastTouchY;
    /**
     * How much of the pull has to be taken back for the gesture to count as
     * a cancellation.
     *
     * <p>It is a share of the travel, so it is the same distance on every
     * screen.
     */
    private static final float REVERSE_TOLERANCE = 0.05f;
    /** The speed of the last flick, kept for the decision when the finger is lifted. */
    private float swipeVelocityY = 0f;
    private boolean horizontalSkipGesture;
    private boolean horizontalSkipHandled;
    private boolean horizontalSkipOwnedByDispatch;
    private boolean horizontalPreviewShown;
    private String horizontalOriginalTitle;
    private String horizontalOriginalArtist;
    private String horizontalPreviewTitle;
    private String horizontalPreviewArtist;
    /** Direction waiting for the next compact metadata update: -1 forward, +1 backward. */
    private int pendingTrackTextSwipeDirection;
    private int trackTextSwipeGeneration;
    private boolean trackTextSwipeAnimating;
    private String queuedTrackTitle;
    private String queuedTrackArtist;
    private float dragProgress;
    private boolean dragStartedCollapsed;
    private boolean dragReleasePending;
    private boolean dragSettling;
    private boolean dragFinalizing;
    private ValueAnimator swipeSettleAnimator;
    private final PlayerSwipePolicy.RecentMotion recentSwipe = new PlayerSwipePolicy.RecentMotion();
    private boolean dragCommit;
    private androidx.transition.TransitionSeekController dragController;
    private int swipePointerId = -1;
    private android.view.VelocityTracker swipeTracker;
    private boolean rejectMorphGesture;
    private boolean rejectTouchStream;
    private float dragAnchorY;
    private float dragTravel;
    private float swipeVelocityX;

    private void recycleSwipeTracker() {
        if (swipeTracker != null) swipeTracker.recycle();
        swipeTracker = null;
        swipePointerId = -1;
    }

    private boolean hitsControl(View view, MotionEvent event) {
        if (view == null || !view.isShown()) return false;
        android.graphics.Rect bounds = new android.graphics.Rect();
        if (!view.getGlobalVisibleRect(bounds)) return false;
        int horizontalPadding = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        // The compact bar is visually thin, so keep a taller touch target and
        // route near-bar drags into the host's fallback seek path.
        int verticalPadding = Math.max(horizontalPadding, dpToPx(18f));
        bounds.inset(-horizontalPadding, -verticalPadding);
        // Global visible bounds are in root coordinates, unlike raw screen coordinates.
        int[] rootLocation = new int[2];
        getRootView().getLocationOnScreen(rootLocation);
        return bounds.contains((int) event.getRawX() - rootLocation[0],
                (int) event.getRawY() - rootLocation[1]);
    }
    // Host-driven seek fallback (collapsed mode): set when DOWN lands on the seek bar
    // but this view (not the bar) owns the gesture. Used to drive seeking directly.
    private boolean downOnSeekBar = false;
    private boolean fallbackSeekUsed = false;

    /**
     * Hit-test for the (seekable) progress bar with extra slop, since the bar is thin.
     */
    private boolean isTouchOnSeekBar(MotionEvent ev) {
        if (progressBar == null || !progressBar.isSeekable()) return false;
        if (progressBar.getVisibility() != VISIBLE || !progressBar.isShown()) return false;
        try {
            int[] barLoc = new int[2];
            progressBar.getLocationOnScreen(barLoc);
            float bx = ev.getRawX() - barLoc[0];
            float by = ev.getRawY() - barLoc[1];
            float slop = 16 * getResources().getDisplayMetrics().density;
            return bx >= -slop && bx <= progressBar.getWidth() + slop
                    && by >= -slop && by <= progressBar.getHeight() + slop;
        } catch (Exception ignored) {
            return false;
        }
    }

    private final Signal.Observer<Metadata> metadataObserver = metadata -> { if (!isFilePlayback()) updateMetadata(metadata); };
    private final Signal.Observer<Music.Progress> progressObserver = progress -> { if (!isFilePlayback()) updateProgress(progress); };
    private final Signal.Observer<Music.PlaybackState> stateObserver = state -> {
        if (state == Music.PlaybackState.PLAYING && isFilePlayback()) useMusicPlayback();
        if (!isFilePlayback()) updateState(state);
    };
    private final Signal.Observer<Boolean> shuffleObserver = this::updateShuffleState;
    private final Signal.Observer<Queue.RepeatMode> repeatObserver = this::updateRepeatState;
    private final Signal.Observer<Void> queueObserver = v -> updateQueue();

    public interface OnExpandStateChangeListener {
        void onExpandStateChanged(boolean isExpanded);
    }
    private OnExpandStateChangeListener expandStateChangeListener;

    private final BroadcastReceiver spectrumVisibilityReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (spectrumBackground != null) {
                boolean visible = intent.getBooleanExtra("visible", true);
                spectrumBackground.setSpectrumEnabled(visible);
            }
        }
    };

    public MediaPlayerView(Context context) {
        super(context);
        init(null);
    }

    public MediaPlayerView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(attrs);
    }

    public MediaPlayerView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(attrs);
    }

    public void setPlayerHidden(boolean hidden) {
        this.playerHiddenAttr = hidden;
        if (musicEngine != null) {
            updateState(musicEngine.getMusic().getCurrentState());
        }
    }

    /**
     * Enable the album-art-only square shown while a track is paused. Tapping
     * it opens the player; resuming playback restores the previous player size.
     */
    public void setPausedCompactEnabled(boolean enabled) {
        if (pausedCompactEnabled == enabled) return;
        pausedCompactEnabled = enabled;
        if (!enabled && pausedCompact) {
            setPausedCompact(false, false);
        } else if (enabled && musicEngine != null) {
            updateState(musicEngine.getMusic().getCurrentState());
        }
    }

    public boolean isPausedCompact() {
        return pausedCompact;
    }

    /** Set the initial presentation to the artwork-only Very Compact stage. */
    public void setDefaultVeryCompact(boolean enabled) {
        if (pausedCompact == enabled) return;
        pausedCompact = enabled;
        autoPausedCompact = false;
        expandedBeforePausedCompact = false;
        isProgressCollapsed = true;
        rememberProcessState(enabled ? State.MINI : State.COMPACT);
        if (flexRoot != null && playerContent != null) applyLayoutState();
    }

    /**
     * Takes a word by word version of the lyrics when one turns up after the
     * track was already shown with line synced lyrics.
     */
    private final LyricsSystem.LyricsUpgradeListener lyricsUpgradeListener =
            (metadata, lrc) -> {
                Lyrics lyrics = new Lyrics();
                lyrics.parse(lrc);
                if (lyrics.getLines().isEmpty()) return;
                // Only replace the lyrics of the track that is playing.
                Metadata current = (musicEngine != null) ? musicEngine.getMusic().getCurrentMetadata() : null;
                if (current != null && metadata != null
                        && !LyricsSystem.getLyricsKey(current).equals(LyricsSystem.getLyricsKey(metadata))) {
                    return;
                }
                post(() -> applyLyricsToViews(lyrics, metadata));
            };

    public void setCompactLayout(int resId) {
        boolean changed = this.compactLayoutResId != resId || this.miniLayoutResId != resId;
        this.compactLayoutResId = resId;
        this.miniLayoutResId = resId;
        
        if (changed && mainPager != null) {
            View oldContent = findViewById(R.id.playerContent);
            if (oldContent != null) {
                mainPager.removeView(oldContent);
            }
            
            LayoutFactory.Variant variant = (miniLayoutResId == LAYOUT_MINI)
                    ? LayoutFactory.Variant.MINI
                    : LayoutFactory.Variant.COMPACT;
            View pContent = LayoutFactory.buildPlayerContent(getContext(), variant);
            mainPager.addPage(pContent, 0);
            this.playerContent = (ConstraintLayout) pContent;
            
            // Re-bind views
            this.albumArtContainer = findViewById(R.id.albumArtContainer);
            this.albumArt = (ImageView) findViewById(R.id.albumArt);
            this.trackTitle = (TextView) findViewById(R.id.trackTitle);
            this.trackArtist = (TextView) findViewById(R.id.artistName);
            this.playPauseButton = (ImageView) findViewById(R.id.playPauseButton);
            this.shuffleButton = (ImageView) findViewById(R.id.shuffleButton);
            this.repeatButton = (ImageView) findViewById(R.id.repeatButton);
            this.nextButton = findViewById(R.id.nextButton);
            this.previousButton = findViewById(R.id.previousButton);
            this.progressBar = (LinearProgressBar) findViewById(R.id.linearTrackBar);
            this.currentTimeText = (TextView) findViewById(R.id.currentTimeText);
            this.totalTimeText = (TextView) findViewById(R.id.totalTimeText);
            
            setupInternalListeners();
            applyLayoutState();
            applyContrastTheme(isLightContrastMode);
        }
    }

    public void setExpandLayout(int resId) {
        this.expandLayoutResId = resId;
    }

    /**
     * Forces a specific theme mode for all glass/blur elements owned by this MediaPlayerView.
     * Reverts to system-following behaviour if {@link BlurLayout.ThemeMode#AUTO} is passed.
     *
     * @param mode {@link BlurLayout.ThemeMode#DARK}, {@link BlurLayout.ThemeMode#LIGHT} or {@link BlurLayout.ThemeMode#AUTO}
     */
    public void setThemeMode(BlurLayout.ThemeMode mode) {
        if (mode == null) return;
        
        if (this.glassWrapper != null) {
            this.glassWrapper.setThemeMode(mode);
        }

        // For global overrides, we still use ThemeManager if not AUTO.
        // If it is AUTO, we clear the force mode.
        try {
            if (mode == BlurLayout.ThemeMode.AUTO) {
                ThemeManager.get().clearForceMode();
            } else {
                ThemeManager.get().setForceMode(mode == BlurLayout.ThemeMode.DARK ? ThemeManager.Mode.DARK : ThemeManager.Mode.LIGHT);
            }
        } catch (IllegalStateException ignored) {
            // ThemeManager not yet initialised.
        }
    }

    public void refreshImmediately() {
        if (glassWrapper != null) {
            glassWrapper.refreshImmediately();
        }
    }

    public boolean isPlayerHidden() {
        return playerHiddenAttr;
    }

    private void init(AttributeSet attrs) {
        setClipChildren(false);
        setClipToPadding(false);
        BlurLayout glassLayout = LayoutFactory.buildWidgetShell(getContext());
        addView(glassLayout);
        this.glassWrapper = glassLayout;
        this.flexRoot = (ConstraintLayout) findViewById(R.id.flexRoot);
        this.animatedGradientBackground = (AnimatedGradientLayout) findViewById(R.id.animatedGradientBackground);
        this.spectrumBackground = (SpectrumLayout) findViewById(R.id.spectrumBackground);
        
        if (attrs != null) {
            TypedArray a = getContext().obtainStyledAttributes(attrs, R.styleable.MediaPlayerView);
            try {
                this.playerHiddenAttr = a.getBoolean(R.styleable.MediaPlayerView_xoerisPlayerHidden, false);
                this.compactLayoutResId = a.getResourceId(R.styleable.MediaPlayerView_xoerisPlayerLayout, LAYOUT_COMPACT);
                this.expandLayoutResId = a.getResourceId(R.styleable.MediaPlayerView_xoerisPlayerExpandLayout, LAYOUT_EXPAND);
                if (a.hasValue(R.styleable.MediaPlayerView_xoerisPlayerLayout)) {
                    this.miniLayoutResId = this.compactLayoutResId;
                }
            } finally {
                a.recycle();
            }
        }
        
        if (attrs != null && spectrumBackground != null) {
            TypedArray a = getContext().obtainStyledAttributes(attrs, R.styleable.MediaPlayerView);
            try {
                if (a.hasValue(R.styleable.MediaPlayerView_xoerisPlayerSpectrumEnabled)) {
                    spectrumBackground.setSpectrumEnabled(a.getBoolean(R.styleable.MediaPlayerView_xoerisPlayerSpectrumEnabled, true));
                }
                if (a.hasValue(R.styleable.MediaPlayerView_xoerisPlayerSpectrumColor)) {
                    spectrumBackground.setBarColor(a.getColor(R.styleable.MediaPlayerView_xoerisPlayerSpectrumColor, 0x30FFFFFF));
                }
            } finally {
                a.recycle();
            }
        }

        this.mainPager = (PagerLayout) findViewById(R.id.mainPager);

        LayoutFactory.Variant variant = (miniLayoutResId == LAYOUT_MINI)
                ? LayoutFactory.Variant.MINI
                : LayoutFactory.Variant.COMPACT;
        View pContent = LayoutFactory.buildPlayerContent(getContext(), variant);
        View queuePageView = LayoutFactory.buildQueuePage(getContext());
        View lyricsPageView = LayoutFactory.buildLyricsPage(getContext());
        View bioPageView = LayoutFactory.buildBioPage(getContext());

        if (mainPager != null) {
            if (flexRoot != null && expandedVideoLayer == null) {
                expandedVideoLayer = new FrameLayout(getContext());
                expandedVideoLayer.setBackgroundColor(android.graphics.Color.BLACK);
                expandedVideoLayer.setVisibility(GONE);
                androidx.constraintlayout.widget.ConstraintLayout.LayoutParams evLp =
                        new androidx.constraintlayout.widget.ConstraintLayout.LayoutParams(0, 0);
                evLp.topToTop = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID;
                evLp.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID;
                evLp.startToStart = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID;
                evLp.endToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID;
                int pagerIdx = flexRoot.indexOfChild(mainPager);
                flexRoot.addView(expandedVideoLayer, Math.max(0, pagerIdx), evLp);
            }
            mainPager.addPage(pContent, 0);
            mainPager.addPage(queuePageView, 1);
            mainPager.addPage(lyricsPageView, 2);
            mainPager.addPage(bioPageView, 3);
            mainPager.setCurrentPage(0);
        }
        this.playerContent = (ConstraintLayout) pContent;

        this.albumArtContainer = findViewById(R.id.albumArtContainer);
        this.albumArt = findViewById(R.id.albumArt);
        this.trackTitle = findViewById(R.id.trackTitle);
        this.trackArtist = findViewById(R.id.artistName);

        this.shuffleButton = findViewById(R.id.shuffleButton);
        this.repeatButton = findViewById(R.id.repeatButton);
        this.playPauseButton = findViewById(R.id.playPauseButton);
        this.nextButton = findViewById(R.id.nextButton);
        this.previousButton = findViewById(R.id.previousButton);
        this.progressBar = (LinearProgressBar) findViewById(R.id.linearTrackBar);
        this.currentTimeText = findViewById(R.id.currentTimeText);
        this.totalTimeText = findViewById(R.id.totalTimeText);

        this.lyricsPage = (FlowLayout) findViewById(R.id.lyricsPage);
        this.lyricsView = (LyricsView) findViewById(R.id.lyricsView);
        this.btnSyncLyrics = findViewById(R.id.btnSyncLyrics);

        // Bind fullscreen buttons across all pages (Queue, Lyrics, Bio)
        View.OnClickListener fsListener = v -> openFullscreenPlayer();
        View qBtn = queuePageView.findViewById(R.id.btnFullscreenLyrics);
        if (qBtn != null) qBtn.setOnClickListener(fsListener);
        View lBtn = lyricsPageView.findViewById(R.id.btnFullscreenLyrics);
        if (lBtn != null) lBtn.setOnClickListener(fsListener);
        View bBtn = bioPageView.findViewById(R.id.btnFullscreenLyrics);
        if (bBtn != null) bBtn.setOnClickListener(fsListener);

        View fsExpandBtn = findViewById(R.id.btnFullscreenExpand);
        if (fsExpandBtn != null) fsExpandBtn.setOnClickListener(fsListener);

        if (this.lyricsView != null) {
            this.lyricsView.setOnActiveLineChangedListener((position, top, height) -> {
                if (isLyricsAutoScrollEnabled && !isUserScrollingLyrics && lyricsPage != null) {
                    int centerY = top + (height / 2) - (lyricsPage.getHeight() / 2);
                    lyricsPage.smoothScrollTo(0, Math.max(0, centerY));
                }
            });
            this.lyricsView.setOnWordClickListener((line, wordIndex, targetTimeMs) -> {
                if (targetTimeMs >= 0) {
                    if (playbackSession != null && playbackSession.supportsSeek()) {
                        playbackSession.seekTo(targetTimeMs);
                    } else if (musicEngine != null) {
                        musicEngine.getMusic().seekTo(targetTimeMs);
                    }
                }
            });
            this.lyricsView.addOnScrollListener(new androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
                @Override
                public void onScrollStateChanged(@NonNull androidx.recyclerview.widget.RecyclerView recyclerView, int newState) {
                    if (newState == androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_DRAGGING) {
                        isUserScrollingLyrics = true;
                        lastUserScrollTime = System.currentTimeMillis();
                        if (btnSyncLyrics != null) btnSyncLyrics.setVisibility(VISIBLE);
                    }
                }
            });
        }

        this.bioPager = (PagerLayout) findViewById(R.id.bioPager);

        if (this.btnSyncLyrics != null) {
            this.btnSyncLyrics.setOnClickListener(v -> {
                isUserScrollingLyrics = false;
                btnSyncLyrics.setVisibility(GONE);
                if (lyricsView != null) {
                    lyricsView.resumeAutoScroll();
                }
                if (playbackSession != null) {
                    applySnapshot(playbackSession.getSnapshot());
                } else if (musicEngine != null) {
                    updateProgress(musicEngine.getMusic().getProgressSignal().getLastEvent());
                }
            });
        }

        if (this.lyricsPage != null) {
            this.lyricsPage.setOnScrollStateChangeListener((view, newState) -> {
                if (newState == FlowLayout.SCROLL_STATE_DRAGGING) {
                    isUserScrollingLyrics = true;
                    lastUserScrollTime = System.currentTimeMillis();
                    if (btnSyncLyrics != null) btnSyncLyrics.setVisibility(VISIBLE);
                }
            });
        }

        this.queueRecyclerView = findViewById(R.id.queueRecyclerView);
        this.queueStatusText = findViewById(R.id.queueStatus);

        if (this.queueRecyclerView != null) {
            this.queueRecyclerView.setOnItemClickListener(new xime.media.ui.MediaOrbitAdapter.OnItemClickListener() {
                @Override
                public void onItemClick(Metadata metadata, int position) {
                    if (isFilePlayback()) {
                        ((MediaFilePlaybackSession) playbackSession).openAt(position);
                        return;
                    }
                    if (musicEngine != null) {
                        musicEngine.getQueue().jumpTo(position);
                        musicEngine.getMusic().play(metadata);
                    }
                }
            });
        }
        
        setupInternalListeners();
        
        if (spectrumBackground != null) {
            MediaPrefs prefs = new MediaPrefs(getContext());
            spectrumBackground.setSpectrumEnabled(prefs.isShowSpectrum());
            try {
                spectrumBackground.setBarColor(ContextCompat.getColor(getContext(), R.color.xoeris_primary));
            } catch (Exception ignored) {}
        }

        if (animatedGradientBackground != null) {
            animatedGradientBackground.setOnPaletteChangeListener((colors, isLight) -> {
                post(() -> applyContrastTheme(isLight));
            });
        }

        super.setClickable(true);
        super.setFocusable(true);
        super.setOnClickListener(v -> {
            if (externalClickListener != null) externalClickListener.onClick(v);
        });

        setupGestures();
        applyLayoutState();
        if (!isInEditMode()) {
            Context ctx = getContext();
            if (ctx != null) {
                this.musicEngine = MusicEngine.getInstance(ctx);
            }
        }
    }

    /**
     * Binds this MediaPlayerView to a PlaybackSession.
     * Transport controls (play/pause/seek/next/prev) will be routed through the session.
     * Capability flags (supportsSeek, supportsNextPrevious) will be used to adapt the UI.
     * @param session The session to bind. May be Internal or External.
     */
    public void bindSession(PlaybackSession session) {
        MediaFilePlaybackSession files = MediaFilePlaybackSession.get(getContext());
        if (session instanceof xime.media.InternalPlaybackSession && files.isActive()) session = files;
        if (this.playbackSession == session) return;
        if (this.playbackSession != null) {
            this.playbackSession.removeListener(sessionListener);
            this.playbackSession.detach();
        }
        this.playbackSession = session;
        if (session != null) {
            session.addListener(sessionListener);
            session.attach();
            // Adapt UI to session capabilities
            if (progressBar != null) {
                progressBar.setEnabled(session.supportsSeek());
                progressBar.setVisibility(session.supportsSeek() ? VISIBLE : GONE);
            }
            if (nextButton != null) nextButton.setVisibility(session.supportsNextPrevious() ? VISIBLE : GONE);
            if (previousButton != null) previousButton.setVisibility(session.supportsNextPrevious() ? VISIBLE : GONE);
            // Trigger initial snapshot
            PlaybackSnapshot snap = session.getSnapshot();
            if (snap != null) applySnapshot(snap);
        }
    }

    /**
     * Applies a PlaybackSnapshot to the UI. Called from the PlaybackSessionListener.
     */
    private void applySnapshot(PlaybackSnapshot snapshot) {
        if (snapshot == null) return;
        refreshMediaVisual();
        if (isFilePlayback()) {
            MediaFilePlaybackSession files = (MediaFilePlaybackSession) playbackSession;
            updateShuffleState(files.isShuffleEnabled()); updateRepeatState(files.getRepeatMode());
        }
        // State
        boolean playing = snapshot.isPlaying;
        if (playPauseButton != null) {
            playPauseButton.setImageResource(playing ? R.drawable.xoeris_pause : R.drawable.xoeris_play);
        }
        if (spectrumBackground != null) {
            if (playing) spectrumBackground.startAnimation();
            else spectrumBackground.stopAnimation();
        }
        if (animatedGradientBackground != null) {
            animatedGradientBackground.setAnimating(playing);
        }
        if (!suppressAutoVisibility && (!playerHiddenAttr || playing)) setVisibility(VISIBLE);
        else setVisibility(GONE);
        // Progress
        if (progressBar != null && !progressBar.isDragging()) {
            progressBar.setMax((int) snapshot.durationMs);
            progressBar.setProgress((int) snapshot.positionMs);
        }
        if (currentTimeText != null) currentTimeText.setText(formatTime(snapshot.positionMs));
        if (totalTimeText != null) totalTimeText.setText(formatTime(snapshot.durationMs));
        // Metadata
        if (snapshot.title != null || snapshot.artist != null) {
            updateTrackText(snapshot.title, snapshot.artist);
        }
        if (snapshot.artwork != null) {
            if (albumArt != null) albumArt.setImageBitmap(snapshot.artwork);
            if (animatedGradientBackground != null) animatedGradientBackground.setArtwork(snapshot.artwork);
        } else if (!isFilePlayback() && musicEngine != null && musicEngine.getMusic().getCurrentMetadata() != null) {
            Metadata meta = musicEngine.getMusic().getCurrentMetadata();
            if (albumArt != null) {
                Object artworkSource = meta.getArtBytes() != null && meta.getArtBytes().length > 0
                        ? meta.getArtBytes() : meta.getArtUri();
                Prism.with(getContext())
                    .load(artworkSource)
                    .apply(new PrismOptions()
                        .placeholder(R.drawable.xoeris_music_note, getContext())
                        .error(R.drawable.xoeris_music_note, getContext())
                        .preferRgb565())
                    .into(albumArt);
            }
            if (animatedGradientBackground != null) {
                animatedGradientBackground.setArtwork(meta);
            }
        }
        // Bio hunt must follow track changes arriving through the session snapshot path,
        // not just the engine metadata signal (which only fires on pause/play cycles).
        // Cheap guard: currentBioArtist comparison makes per-tick calls no-ops.
        if (!isFilePlayback() && snapshot.artist != null && !snapshot.artist.trim().isEmpty()
                && !snapshot.artist.trim().equals(currentBioArtist)) {
            updateArtistBio(snapshot.artist, null);
        }
        // Lyrics progress (Internal mode only — MusicEngine is the source of truth)
        if (lyricsView != null) {
            lyricsView.updateProgress(snapshot.positionMs, currentLyrics);
        }
        if (isUserScrollingLyrics && System.currentTimeMillis() - lastUserScrollTime > SCROLL_RESUME_DELAY) {
            isUserScrollingLyrics = false;
            if (btnSyncLyrics != null) btnSyncLyrics.setVisibility(GONE);
        }
        if (fullscreenPlayerView != null && fullscreenPlayerView.isOpen()) {
            fullscreenPlayerView.applySnapshot(snapshot);
        }
    }

    private void unusedInit() {
    }

    private void setupInternalListeners() {
        // The artwork is the whole paused-square target. Give it an explicit
        // click handler because PagerLayout may consume the event before the
        // MediaPlayerView's own OnClickListener receives it.
        if (albumArtContainer != null) {
            albumArtContainer.setClickable(true);
            if (albumArt != null) albumArt.setClickable(false);
            albumArtContainer.setOnClickListener(v -> performClick());
        }

        if (mainPager != null) {
            mainPager.setOnClickListener(v -> performClick());
            mainPager.setStateChangeListener(new PagerLayout.OnPagerStateChangeListener() {
                @Override
                public void onDraggingStarted() {
                    if (glassWrapper != null) glassWrapper.setPauseUpdates(true);
                    if (spectrumBackground != null) spectrumBackground.stopAnimation();
                }

                @Override
                public void onDraggingStopped() {
                    if (glassWrapper != null) {
                        glassWrapper.setPauseUpdates(false);
                        glassWrapper.refreshImmediately();
                    }
                    if (spectrumBackground != null && musicEngine != null && 
                        musicEngine.getMusic().getCurrentState() == Music.PlaybackState.PLAYING) {
                        spectrumBackground.startAnimation();
                    }
                }
            });
        }

        if (nextButton != null) nextButton.setOnClickListener(v -> {
            if (playbackSession != null) playbackSession.next();
            else if (musicEngine != null) musicEngine.playNext();
        });
        if (previousButton != null) previousButton.setOnClickListener(v -> {
            if (playbackSession != null) playbackSession.previous();
            else if (musicEngine != null) musicEngine.playPrevious();
        });

        if (playPauseButton != null) {
            playPauseButton.setOnClickListener(v -> {
                if (playbackSession != null) {
                    PlaybackSnapshot snap = playbackSession.getSnapshot();
                    if (snap != null && snap.isPlaying) playbackSession.pause();
                    else playbackSession.play();
                } else if (musicEngine != null) musicEngine.togglePlayback();
            });
        }

        if (shuffleButton != null) {
            shuffleButton.setOnClickListener(v -> { if (isFilePlayback()) ((MediaFilePlaybackSession) playbackSession).toggleShuffle();
                    else if (musicEngine != null) musicEngine.toggleShuffle(); });
        }

        if (repeatButton != null) {
            repeatButton.setOnClickListener(v -> { if (isFilePlayback()) ((MediaFilePlaybackSession) playbackSession).cycleRepeatMode();
                    else if (musicEngine != null) musicEngine.cycleRepeatMode(); });
        }

        if (progressBar != null) {
            // Horizontal drags seek; clearly-vertical drags fall through so swipe to
            // expand/collapse starting on the bar still works (esp. collapsed mode).
            progressBar.setAllowParentVerticalSteal(true);
            progressBar.setOnSeekBarChangeListener(new LinearProgressBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(LinearProgressBar bar, int progress, boolean fromUser) {
                    if (fromUser) {
                        if (playbackSession != null && playbackSession.supportsSeek()) playbackSession.seekTo(progress);
                        else if (musicEngine != null) musicEngine.getMusic().seekTo(progress);
                    }
                }
                @Override public void onStartTrackingTouch(LinearProgressBar bar) {}
                @Override public void onStopTrackingTouch(LinearProgressBar bar) {}
            });
        }
    }

    /** Reset the reused compact labels before measuring the expanded card. */
    private static void configureMetadataText(TextView label, boolean compact,
                                               float compactSize, float expandedSize) {
        if (label == null) return;
        label.setSelected(false);
        label.setSingleLine(true);
        // Single-line mode enables horizontal scrolling; expanded labels must
        // measure against their actual width rather than the marquee viewport.
        label.setHorizontallyScrolling(compact);
        label.setEllipsize(compact ? android.text.TextUtils.TruncateAt.MARQUEE
                : android.text.TextUtils.TruncateAt.END);
        label.setGravity(compact ? (android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL)
                : android.view.Gravity.CENTER);
        label.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
        label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, compact ? compactSize : expandedSize);
        label.scrollTo(0, 0);
        label.setSelected(compact);
        label.requestLayout();
    }
    /**
     * Sets the horizontal gaps between the transport icons.
     *
     * The expanded card uses the same gaps as FullscreenPlayerView, so both rows
     * are laid out identically and the fullscreen morph only has to travel the
     * icons. The collapsed bar drops them again so it stays compact.
     */
    private void applyTransportGaps(boolean compact) {
        final int gap = compact ? 0 : dpToPx(5);
        setTransportGap(shuffleButton, 0, gap);
        setTransportGap(previousButton, gap, gap);
        setTransportGap(playPauseButton, compact ? dpToPx(3) : gap,
                compact ? dpToPx(3) : gap);
        setTransportGap(nextButton, gap, gap);
        setTransportGap(repeatButton, gap, 0);
        View ctrl = findViewById(R.id.controlContainer);
        if (ctrl != null) ctrl.requestLayout();
    }

    private static void setTransportGap(View view, int left, int right) {
        if (view == null) return;
        ViewGroup.LayoutParams lp = view.getLayoutParams();
        if (lp instanceof android.widget.LinearLayout.LayoutParams) {
            android.widget.LinearLayout.LayoutParams llp = (android.widget.LinearLayout.LayoutParams) lp;
            llp.leftMargin = left;
            llp.rightMargin = right;
            llp.setMarginStart(left);
            llp.setMarginEnd(right);
            view.setLayoutParams(llp);
        }
    }

    private void applyLayoutState() {
        if (flexRoot == null || playerContent == null) return;
        updateArtworkCorners();

        // The card is back where it belongs. A drag that is being turned into
        // an open or a close is undone by the transition, which animates the
        // drag back while the card changes shape.
        setTranslationY(0f);

        if (pausedCompact) {
            applyPausedCompactLayout();
            return;
        }

        stopCompactArtworkRotation(false);

        restoreNormalPlayerVisibility();
        applyDimension(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (glassWrapper != null) glassWrapper.setCornerRadius(dpToPx(20));
        applyDimension(glassWrapper, ViewGroup.LayoutParams.MATCH_PARENT,
                isProgressCollapsed ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT);
        applyDimension(flexRoot, ViewGroup.LayoutParams.MATCH_PARENT,
                isProgressCollapsed ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT);

        // The bevel of the card follows the mode: the compact card carries the
        // strongest light, and the expanded card, which is much larger, gets
        // a softer one so the edge does not turn into a hard outline.
        if (glassWrapper != null) {
            if (isProgressCollapsed) {
                glassWrapper.setBevelProfile(BEVEL_COLLAPSED[0], BEVEL_COLLAPSED[1],
                        BEVEL_COLLAPSED[2], BEVEL_COLLAPSED[3]);
            } else {
                glassWrapper.setBevelProfile(BEVEL_EXPANDED[0], BEVEL_EXPANDED[1],
                        BEVEL_EXPANDED[2], BEVEL_EXPANDED[3]);
            }
        }

        if (!isLayoutCached) {
            LayoutFactory.Variant variant = (compactLayoutResId == LAYOUT_MINI)
                    ? LayoutFactory.Variant.MINI
                    : LayoutFactory.Variant.COMPACT;
            compactSet.clone(ConstraintSets.buildCompactSet(getContext(), variant));
            expandSet.clone(ConstraintSets.buildExpandSet(getContext()));
            widgetSet.clone(ConstraintSets.buildWidgetSet());
            isLayoutCached = true;
        }

        ConstraintSet shellSet = new ConstraintSet();
        shellSet.clone(widgetSet);

        if (!isProgressCollapsed) {
            expandSet.applyTo(playerContent);
            refreshMediaVisual();

            if (glassWrapper != null) {
                ViewGroup.LayoutParams glp = glassWrapper.getLayoutParams();
                if (glp != null) {
                    glp.height = ViewGroup.LayoutParams.MATCH_PARENT;
                    glassWrapper.setLayoutParams(glp);
                }
            }

            ViewGroup.LayoutParams flp = flexRoot.getLayoutParams();
            if (flp != null) {
                flp.height = ViewGroup.LayoutParams.MATCH_PARENT;
                flexRoot.setLayoutParams(flp);
            }

            shellSet.constrainHeight(R.id.animatedGradientBackground, ConstraintSet.MATCH_CONSTRAINT);
            shellSet.connect(R.id.animatedGradientBackground, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP);
            shellSet.connect(R.id.animatedGradientBackground, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM);

            shellSet.constrainHeight(R.id.spectrumBackground, ConstraintSet.MATCH_CONSTRAINT);
            shellSet.connect(R.id.spectrumBackground, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP);
            shellSet.connect(R.id.spectrumBackground, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM);

            shellSet.constrainHeight(R.id.mainPager, ConstraintSet.MATCH_CONSTRAINT);
            shellSet.connect(R.id.mainPager, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP);
            shellSet.connect(R.id.mainPager, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM);
            
            ViewGroup.LayoutParams mlp = mainPager.getLayoutParams();
            if (mlp != null) {
                mlp.height = ViewGroup.LayoutParams.MATCH_PARENT;
                mainPager.setLayoutParams(mlp);
            }
        } else {
            compactSet.applyTo(playerContent);
            refreshMediaVisual();

            if (glassWrapper != null) {
                ViewGroup.LayoutParams glp = glassWrapper.getLayoutParams();
                if (glp != null) {
                    glp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    glassWrapper.setLayoutParams(glp);
                }
            }

            shellSet.constrainHeight(R.id.animatedGradientBackground, ConstraintSet.MATCH_CONSTRAINT);
            shellSet.connect(R.id.animatedGradientBackground, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP);
            shellSet.connect(R.id.animatedGradientBackground, ConstraintSet.BOTTOM, R.id.mainPager, ConstraintSet.BOTTOM);

            shellSet.constrainHeight(R.id.spectrumBackground, ConstraintSet.MATCH_CONSTRAINT);
            shellSet.connect(R.id.spectrumBackground, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP);
            shellSet.connect(R.id.spectrumBackground, ConstraintSet.BOTTOM, R.id.mainPager, ConstraintSet.BOTTOM);

            shellSet.constrainHeight(R.id.mainPager, ConstraintSet.WRAP_CONTENT);
            shellSet.connect(R.id.mainPager, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP);
            shellSet.clear(R.id.mainPager, ConstraintSet.BOTTOM);

            ViewGroup.LayoutParams flp = flexRoot.getLayoutParams();
            if (flp != null) {
                flp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                flexRoot.setLayoutParams(flp);
            }

            ViewGroup.LayoutParams mlp = mainPager.getLayoutParams();
            if (mlp != null) {
                mlp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                mainPager.setLayoutParams(mlp);
            }
        }
        
        shellSet.applyTo(flexRoot);

        if (shuffleButton != null) shuffleButton.setVisibility(isProgressCollapsed ? View.GONE : View.VISIBLE);
        if (repeatButton != null) repeatButton.setVisibility(isProgressCollapsed ? View.GONE : View.VISIBLE);
        applyTransportGaps(isProgressCollapsed);
        if (currentTimeText != null) {
            currentTimeText.setVisibility(isProgressCollapsed ? View.GONE : View.VISIBLE);
            currentTimeText.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f);
        }
        if (totalTimeText != null) {
            totalTimeText.setVisibility(isProgressCollapsed ? View.GONE : View.VISIBLE);
            totalTimeText.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f);
        }
        View playingNowHeader = findViewById(R.id.playingNowHeader);
        if (playingNowHeader != null) playingNowHeader.setVisibility(isProgressCollapsed ? View.GONE : View.VISIBLE);
        // Keep controls opaque throughout geometry transitions.
        resetRowAlphas();
        configureMetadataText(trackTitle, isProgressCollapsed, 14f, 22f);
        configureMetadataText(trackArtist, isProgressCollapsed, 12f, 15f);
        if (progressBar != null) {
            progressBar.setLabel("");
            progressBar.setBarHeight(dpToPx(4f));
            boolean seekable = playbackSession != null
                    ? playbackSession.supportsSeek() : progressBar.isSeekable();
            progressBar.setEnabled(seekable);
            progressBar.setVisibility(!pausedCompact && seekable ? VISIBLE : GONE);
        }
        
        ViewGroup.LayoutParams contentLp = playerContent.getLayoutParams();
        if (contentLp != null) {
            contentLp.width = ViewGroup.LayoutParams.MATCH_PARENT;
            contentLp.height = isProgressCollapsed ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT;
            playerContent.setLayoutParams(contentLp);
        }

        ViewGroup.LayoutParams myLp = getLayoutParams();
        if (myLp != null) {
            int targetH = isProgressCollapsed ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT;
            if (myLp.height != targetH) {
                myLp.height = targetH;
                setLayoutParams(myLp);
            }
        }

        if (animatedGradientBackground != null) {
            animatedGradientBackground.setVignetteMode(isProgressCollapsed ?
                    AnimatedGradientLayout.VignetteMode.COLLAPSED :
                    AnimatedGradientLayout.VignetteMode.EXPANDED);
        }

        if (mainPager != null) {
            ViewGroup.LayoutParams pagerLp = mainPager.getLayoutParams();
            if (pagerLp != null && pagerLp.width != ViewGroup.LayoutParams.MATCH_PARENT) {
                pagerLp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                mainPager.setLayoutParams(pagerLp);
            }
            if (isProgressCollapsed) {
                mainPager.setCurrentPage(0);
                mainPager.setPagingEnabled(false);
            } else {
                mainPager.setPagingEnabled(true);
            }
        }
        
        if (albumArtContainer != null) {
            if (albumArtContainer instanceof BlurView) {
                ((BlurView) albumArtContainer).setCornerRadius(dpToPx(isProgressCollapsed ? 14 : 28));
            }
            // Keep the BlurView at the full square size so the glass shell and
            // rim remain visible around the album artwork in Very Compact.
            int inset = pausedCompact ? dpToPx(5f) : 0;
            albumArtContainer.setPadding(inset, inset, inset, inset);
            if (!isAnimating) {
                albumArtContainer.setScaleX(1.0f);
                albumArtContainer.setScaleY(1.0f);
            }
        }

        if (musicEngine != null) {
            updateState(musicEngine.getMusic().getCurrentState());
        }
    }

    private final android.view.ViewOutlineProvider artworkOutline = new android.view.ViewOutlineProvider() {
        @Override
        public void getOutline(View view, android.graphics.Outline outline) {
            // The padded artwork needs its own inner radius; rounding only
            // the glass shell leaves the inset image's corners square.
            float radius = dpToPx(pausedCompact
                    ? Math.min(27f, Math.min(view.getWidth(), view.getHeight()) / getResources().getDisplayMetrics().density / 2f)
                    : (isProgressCollapsed ? 14 : 28));
            radius = Math.min(radius, Math.min(view.getWidth(), view.getHeight()) / 2f);
            outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
        }
    };

    private void updateArtworkCorners() {
        if (albumArt == null) return;
        albumArt.setOutlineProvider(artworkOutline);
        albumArt.setClipToOutline(true);
        albumArt.invalidateOutline();
    }

    private void restoreNormalPlayerVisibility() {
        View[] normalViews = {trackTitle, trackArtist, playPauseButton, nextButton, previousButton};
        for (View view : normalViews) if (view != null) view.setVisibility(VISIBLE);
    }

    private static void applyDimension(View view, int width, int height) {
        if (view == null) return;
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params == null) return;
        params.width = width;
        params.height = height;
        view.setLayoutParams(params);
    }

    private void applyPausedCompactLayout() {
        final int size = dpToPx(64f);
        startCompactArtworkRotation();
        if (glassWrapper != null) {
            // Keep the same glass surface and standalone RimShader around the
            // artwork in the square state; the compact layout can otherwise
            // inherit a stale expanded-card profile during the morph.
            glassWrapper.setVisibility(VISIBLE);
            glassWrapper.setAlpha(1f);
            glassWrapper.setCornerRadius(size / 2f);
            glassWrapper.setBevelProfile(BEVEL_COLLAPSED[0], BEVEL_COLLAPSED[1],
                    BEVEL_COLLAPSED[2], BEVEL_COLLAPSED[3]);
            glassWrapper.refreshBevelImmediately();
        }
        View[] hiddenViews = {trackTitle, trackArtist, playPauseButton, shuffleButton,
                repeatButton, nextButton, previousButton, progressBar, currentTimeText,
                totalTimeText, findViewById(R.id.playingNowHeader)};
        for (View view : hiddenViews) if (view != null) view.setVisibility(GONE);

        if (mainPager != null) {
            mainPager.setCurrentPage(0);
            mainPager.setPagingEnabled(false);
            ViewGroup.LayoutParams pagerLp = mainPager.getLayoutParams();
            if (pagerLp != null) {
                pagerLp.width = size;
                pagerLp.height = size;
                mainPager.setLayoutParams(pagerLp);
            }
        }

        if (albumArtContainer != null) {
            ConstraintSet square = new ConstraintSet();
            square.clone(playerContent);
            square.clear(R.id.albumArtContainer);
            square.connect(R.id.albumArtContainer, ConstraintSet.START, ConstraintSet.PARENT_ID,
                    ConstraintSet.START, 0);
            square.connect(R.id.albumArtContainer, ConstraintSet.END, ConstraintSet.PARENT_ID,
                    ConstraintSet.END, 0);
            square.connect(R.id.albumArtContainer, ConstraintSet.TOP, ConstraintSet.PARENT_ID,
                    ConstraintSet.TOP, 0);
            square.connect(R.id.albumArtContainer, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID,
                    ConstraintSet.BOTTOM, 0);
            square.constrainWidth(R.id.albumArtContainer, size);
            square.constrainHeight(R.id.albumArtContainer, size);
            square.applyTo(playerContent);
            albumArtContainer.setPadding(dpToPx(5f), dpToPx(5f), dpToPx(5f), dpToPx(5f));
            if (albumArtContainer instanceof BlurView) {
                ((BlurView) albumArtContainer).setCornerRadius(size / 2f);
            }
        }

        ViewGroup.LayoutParams contentLp = playerContent.getLayoutParams();
        if (contentLp != null) {
            contentLp.width = size;
            contentLp.height = size;
            playerContent.setLayoutParams(contentLp);
        }
        ViewGroup.LayoutParams rootLp = flexRoot.getLayoutParams();
        if (rootLp != null) {
            rootLp.width = size;
            rootLp.height = size;
            flexRoot.setLayoutParams(rootLp);
        }
        ViewGroup.LayoutParams glassLp = glassWrapper.getLayoutParams();
        if (glassLp != null) {
            glassLp.width = size;
            glassLp.height = size;
            glassWrapper.setLayoutParams(glassLp);
        }
        glassWrapper.setCornerRadius(size / 2f);
        ViewGroup.LayoutParams playerLp = getLayoutParams();
        if (playerLp != null) {
            playerLp.width = size;
            playerLp.height = size;
            setLayoutParams(playerLp);
        }
        if (glassWrapper != null) {
            glassWrapper.post(() -> {
                if (pausedCompact && glassWrapper.isAttachedToWindow()) {
                    glassWrapper.refreshImmediately();
                }
            });
        }
    }

    private void startCompactArtworkRotation() {
        if (isFilePlayback()) { stopCompactArtworkRotation(false); return; }
        if (!pausedCompact || musicEngine == null
                || musicEngine.getMusic().getCurrentState() != Music.PlaybackState.PLAYING
                || albumArt == null || (compactArtworkRotation != null && compactArtworkRotation.isRunning())) return;
        if (compactArtworkRotation != null) compactArtworkRotation.cancel();
        compactArtworkRotation = android.animation.ObjectAnimator.ofFloat(
                albumArt, View.ROTATION, compactArtworkRotationAngle, compactArtworkRotationAngle + 360f);
        compactArtworkRotation.setDuration(12000L);
        compactArtworkRotation.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        compactArtworkRotation.setInterpolator(new android.view.animation.LinearInterpolator());
        compactArtworkRotation.addUpdateListener(animator -> {
            if (albumArt != null) compactArtworkRotationAngle = albumArt.getRotation() % 360f;
        });
        compactArtworkRotation.start();
    }

    private void stopCompactArtworkRotation(boolean preserveAngle) {
        if (compactArtworkRotation != null) {
            if (albumArt != null) compactArtworkRotationAngle = albumArt.getRotation() % 360f;
            compactArtworkRotation.cancel();
            compactArtworkRotation = null;
        }
        if (!preserveAngle) compactArtworkRotationAngle = 0f;
        if (albumArt != null) albumArt.setRotation(compactArtworkRotationAngle);
    }

    private void updateCompactArtworkRotation() {
        boolean shouldRotate = pausedCompact && musicEngine != null
                && musicEngine.getMusic().getCurrentState() == Music.PlaybackState.PLAYING;
        if (shouldRotate) {
            startCompactArtworkRotation();
        } else {
            // Keep the disc's angle across pause/resume while Very Compact is
            // active. Leaving Very Compact resets it in applyLayoutState().
            stopCompactArtworkRotation(true);
        }
    }

    private void setPausedCompact(boolean compact, boolean animate) {
        setPausedCompact(compact, animate, compact);
    }

    private void setPausedCompact(boolean compact, boolean animate, boolean automaticPause) {
        if (pausedCompact == compact) return;
        if (compact) {
            expandedBeforePausedCompact = !isProgressCollapsed;
            if (!automaticPause) pausedCompactDismissedByUser = false;
        } else if (!automaticPause && pausedCompact) {
            // Keep a manual move to Compact while playback remains paused;
            // repeated PAUSED notifications must not snap the card back.
            pausedCompactDismissedByUser = true;
        }
        pausedCompact = compact;
        autoPausedCompact = compact && automaticPause;
        isProgressCollapsed = true;
        rememberProcessState(compact ? State.MINI : State.COMPACT);
        isAnimating = animate;
        final int generation = ++expandGeneration;
        if (animate) {
            androidx.transition.Transition transition = xime.animation.LayoutMorpher.createContinuousMorph(300);
            transition.setInterpolator(new android.view.animation.PathInterpolator(0.25f, 1f, 0.25f, 1f));
            transition.addListener(new Transition.TransitionListener() {
                @Override public void onTransitionStart(@NonNull Transition t) {}
                @Override public void onTransitionEnd(@NonNull Transition t) {
                    if (generation != expandGeneration) return;
                    isAnimating = false;
                    if (glassWrapper != null) glassWrapper.refreshImmediately();
                }
                @Override public void onTransitionCancel(@NonNull Transition t) {
                    if (generation == expandGeneration) isAnimating = false;
                }
                @Override public void onTransitionPause(@NonNull Transition t) {}
                @Override public void onTransitionResume(@NonNull Transition t) {}
            });
            beginPlayerMorphTransition(transition);
        }
        applyLayoutState();
        if (expandStateChangeListener != null) expandStateChangeListener.onExpandStateChanged(false);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        if (isProgressCollapsed && MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            heightMeasureSpec = MeasureSpec.makeMeasureSpec(
                    MeasureSpec.getSize(heightMeasureSpec), MeasureSpec.AT_MOST);
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    private void setupGestures() {
        this.gestureDetector = new GestureDetector(getContext(), new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY) {
                if (e1 == null || e2 == null || downOnSeekBar || swipeDragging
                        || rejectTouchStream || rejectMorphGesture) return false;
                float diffY = e2.getY() - e1.getY();
                float diffX = e2.getX() - e1.getX();
                
                if (Math.abs(diffX) > Math.abs(diffY)) {
                    if ((!isProgressCollapsed && !pausedCompact) || Math.abs(diffX) <= 100
                            || Math.abs(velocityX) <= 100) return false;
                    if (!horizontalSkipHandled) {
                        skipTrack(diffX < 0f);
                        horizontalSkipHandled = true;
                    }
                    if (horizontalSkipGesture) {
                        return true;
                    }
                    return false;
                } else {
                    if (Math.abs(diffY) > 150 && Math.abs(velocityY) > 150) {
                        if (mainPager != null && mainPager.getCurrentPage() != 0) {
                            return false;
                        }
                        // The card is expanded or collapsed when the finger is
                        // lifted, not while it is still moving. The speed of
                        // the flick is kept for that decision.
                        // Vertical release velocity is tracked continuously by pointer ID.
                    }
                }
                return false;
            }
        });
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (action != MotionEvent.ACTION_MOVE) Log.d("MusifySwipe", "event=" + action + " y=" + ev.getRawY() + " dragging=" + swipeDragging + " settling=" + dragSettling + " collapsed=" + isProgressCollapsed + " progress=" + dragProgress);
        if (action == MotionEvent.ACTION_DOWN) {
            recycleSwipeTracker();
            swipePointerId = ev.getPointerId(0);
            swipeTracker = android.view.VelocityTracker.obtain();
            initialTouchX = ev.getRawX();
            initialTouchY = ev.getRawY();
            lastTouchX = ev.getRawX();
            lastTouchY = ev.getRawY();
            swipePathLength = 0f;
            isSwiping = false;
            horizontalSkipGesture = false;
            horizontalSkipHandled = false;
            horizontalSkipOwnedByDispatch = false;
            horizontalPreviewShown = false;
            horizontalOriginalTitle = trackTitle == null ? null : trackTitle.getText().toString();
            horizontalOriginalArtist = trackArtist == null ? null : trackArtist.getText().toString();
            horizontalPreviewTitle = null;
            horizontalPreviewArtist = null;
            downOnSeekBar = isTouchOnSeekBar(ev);
            fallbackSeekUsed = false;
            swipeVelocityX = swipeVelocityY = 0f;
            recentSwipe.reset(ev.getRawY(), ev.getEventTime());
            // A card that is still settling can be taken over, the way a panel
            // in the control centre can be grabbed while it is moving. The
            // touch is only refused when a morph is running and the card is
            // not on its way anywhere.
            // A fresh swipe can take over a click-driven stage morph too. The
            // transition manager will cancel/rebase the old morph when the
            // swipe requests its next stage.
            dragTakeover = (swipeMorphing && dragSettling) || isAnimating;
            rejectTouchStream = swipeMorphing && !dragTakeover;
            int edge = ViewConfiguration.get(getContext()).getScaledEdgeSlop();
            rejectMorphGesture = downOnSeekBar || ev.getX() < edge || ev.getX() > getWidth() - edge
                    || hitsControl(playPauseButton, ev) || hitsControl(previousButton, ev)
                    || hitsControl(nextButton, ev) || hitsControl(shuffleButton, ev)
                    || hitsControl(repeatButton, ev);
        }
        if (rejectTouchStream) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) recycleSwipeTracker();
            return true;
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN
                || (swipePointerId != -1 && ev.findPointerIndex(swipePointerId) < 0)) {
            // An extra finger cannot take over the morph or accidentally click a control.
            MotionEvent cancel = MotionEvent.obtain(ev);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            cancel.recycle();
            if (swipeDragging) { swipeDragging = false; finishSwipe(true); }
            if (gestureDetector != null) {
                MotionEvent reset = MotionEvent.obtain(ev);
                reset.setAction(MotionEvent.ACTION_CANCEL);
                gestureDetector.onTouchEvent(reset);
                reset.recycle();
            }
            rejectTouchStream = true;
            recycleSwipeTracker();
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) {
            recentSwipe.add(ev.getRawY(), ev.getEventTime(),
                    ViewConfiguration.get(getContext()).getScaledTouchSlop());
        }
        if (action == MotionEvent.ACTION_MOVE) {
            // How far the finger has travelled in total, not how far from
            // where it started. A finger that goes up and comes back has
            // travelled twice as far as it is from the start, and that is
            // what tells a gesture apart from a tap.
            final float stepX = Math.abs(ev.getRawX() - lastTouchX);
            final float stepY = Math.abs(ev.getRawY() - lastTouchY);
            swipePathLength += stepX + stepY;
            lastTouchX = ev.getRawX();
            lastTouchY = ev.getRawY();

            int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
            if (Math.abs(ev.getRawX() - initialTouchX) > slop
                    || Math.abs(ev.getRawY() - initialTouchY) > slop) isSwiping = true;
        }
        if (swipeTracker != null) {
            // Track in screen coordinates: this view's local origin moves during the morph.
            MotionEvent screenEvent = MotionEvent.obtain(ev);
            screenEvent.offsetLocation(ev.getRawX() - ev.getX(), ev.getRawY() - ev.getY());
            swipeTracker.addMovement(screenEvent);
            screenEvent.recycle();
            if (action == MotionEvent.ACTION_UP) {
                swipeTracker.computeCurrentVelocity(1000,
                        ViewConfiguration.get(getContext()).getScaledMaximumFlingVelocity());
                swipeVelocityY = swipeTracker.getYVelocity(swipePointerId);
                swipeVelocityX = swipeTracker.getXVelocity(swipePointerId);
            }
        }
        if (action == MotionEvent.ACTION_MOVE && !horizontalSkipGesture && !rejectMorphGesture
                && !swipeDragging && (pausedCompact || isProgressCollapsed)) {
            float dx = Math.abs(ev.getRawX() - initialTouchX);
            float dy = Math.abs(ev.getRawY() - initialTouchY);
            int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
            if (dx > slop && dx >= dy * 1.25f) {
                MotionEvent cancelChild = MotionEvent.obtain(ev);
                cancelChild.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancelChild);
                cancelChild.recycle();
                horizontalSkipGesture = true;
                horizontalSkipOwnedByDispatch = true;
            }
        }
        if (horizontalSkipOwnedByDispatch) {
            if (action == MotionEvent.ACTION_MOVE) {
                updateCompactTextSwipeProgress(ev);
                return true;
            }
            if (action == MotionEvent.ACTION_UP) {
                float dx = ev.getRawX() - initialTouchX;
                float dy = ev.getRawY() - initialTouchY;
                float flingThreshold = ViewConfiguration.get(getContext()).getScaledMinimumFlingVelocity();
                boolean committed = Math.abs(dx) >= dpToPx(48f)
                        && Math.abs(dx) >= Math.abs(dy) * 1.25f;
                committed |= Math.abs(swipeVelocityX) >= flingThreshold
                        && Math.abs(swipeVelocityX) >= Math.abs(swipeVelocityY) * 1.25f;
                if (committed) skipTrack(dx < 0f);
                finishCompactTextSwipe(committed);
                horizontalSkipGesture = false;
                horizontalSkipOwnedByDispatch = false;
                requestDisallowInterceptTouchEvent(false);
                recycleSwipeTracker();
                return true;
            }
            if (action == MotionEvent.ACTION_CANCEL) {
                finishCompactTextSwipe(false);
                horizontalSkipGesture = false;
                horizontalSkipOwnedByDispatch = false;
                requestDisallowInterceptTouchEvent(false);
                recycleSwipeTracker();
                return true;
            }
            return true;
        }
        // Pager/artwork children may own the stream, so compact horizontal
        // swipes are claimed directly above before this vertical recognizer.
        if (action == MotionEvent.ACTION_MOVE && !horizontalSkipGesture && !swipeDragging) {
            updateSwipeDrag(ev);
            if (swipeDragging) requestDisallowInterceptTouchEvent(false);
        }
        if (action == MotionEvent.ACTION_UP && swipeDragging) updateSwipeDrag(ev);
        if (gestureDetector != null) gestureDetector.onTouchEvent(ev);
        boolean handled = super.dispatchTouchEvent(ev);
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            // Release is owned by dispatch, even if a child consumed the final event.
            if (swipeDragging) {
                swipeDragging = false;
                finishSwipe(action == MotionEvent.ACTION_CANCEL);
            }
            recycleSwipeTracker();
        }
        return handled;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (ev.getActionMasked() == MotionEvent.ACTION_MOVE) {
            float dx = Math.abs(ev.getRawX() - initialTouchX);
            float dy = Math.abs(ev.getRawY() - initialTouchY);
            int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
            if (dx > slop || dy > slop) isSwiping = true;
            if (!horizontalSkipGesture && !rejectMorphGesture
                    && (pausedCompact || isProgressCollapsed)
                    && dx > slop && dx >= dy * 1.25f) {
                horizontalSkipGesture = true;
                requestDisallowInterceptTouchEvent(true);
                return true;
            }
            if (horizontalSkipGesture) return true;
            updateSwipeDrag(ev);
            if (swipeDragging) return true;
        }
        return super.onInterceptTouchEvent(ev);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        boolean handled = super.onTouchEvent(ev);
        int action = ev.getActionMasked();
        if (horizontalSkipGesture && action == MotionEvent.ACTION_UP) {
            boolean committed = horizontalSkipHandled;
            if (!committed) {
                float dx = ev.getRawX() - initialTouchX;
                float dy = ev.getRawY() - initialTouchY;
                float flingThreshold = ViewConfiguration.get(getContext()).getScaledMinimumFlingVelocity();
                boolean distanceSwipe = Math.abs(dx) >= dpToPx(48f) && Math.abs(dx) >= Math.abs(dy) * 1.25f;
                boolean velocitySwipe = Math.abs(swipeVelocityX) >= flingThreshold
                        && Math.abs(swipeVelocityX) >= Math.abs(swipeVelocityY) * 1.25f;
                if (distanceSwipe || velocitySwipe) {
                    skipTrack(dx < 0f);
                    horizontalSkipHandled = true;
                    committed = true;
                }
            }
            finishCompactTextSwipe(committed);
            horizontalSkipGesture = false;
            requestDisallowInterceptTouchEvent(false);
            return true;
        }
        // Fallback seek: this view owns a gesture that started on the seek bar (the bar
        // itself never took it). Drive horizontal drags as seeks; leave vertical drags
        // to the normal swipe/expand flow.
        if (downOnSeekBar && progressBar != null
                && (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP)) {
            float dx = Math.abs(ev.getRawX() - initialTouchX);
            float dy = Math.abs(ev.getRawY() - initialTouchY);
            int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
            if (fallbackSeekUsed) {
                if (dx >= dy) {
                    progressBar.moveFallbackSeek(ev.getRawX());
                } else {
                    progressBar.endFallbackSeek();
                }
            } else if (dx > slop && dx >= dy) {
                progressBar.beginFallbackSeek(ev.getRawX());
                // begin no-ops if the bar took over meanwhile; only count real starts.
                fallbackSeekUsed = true;
                Log.d("PlayerViewTouch", "fallbackSeek begin collapsed=" + isProgressCollapsed);
            }
        }
        // The seek bar consumes its own taps/drags, so reaching here means the gesture
        // was not a seek — a clean tap toggles expand as usual. A fallback-driven seek
        // must never also expand.
        if (action == MotionEvent.ACTION_MOVE) {
            if (horizontalSkipGesture) updateCompactTextSwipeProgress(ev);
            // The gesture may have been taken by the view already, in which
            // case the moves arrive here and the card keeps following the
            // finger.
            updateSwipeDrag(ev);
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (fallbackSeekUsed && progressBar != null) progressBar.endFallbackSeek();
            downOnSeekBar = false;
            fallbackSeekUsed = false;
            if (action == MotionEvent.ACTION_CANCEL) {
                if (horizontalSkipGesture) finishCompactTextSwipe(false);
                horizontalSkipGesture = false;
            }
            if (swipeDragging) {
                swipeDragging = false;
                finishSwipe(action == MotionEvent.ACTION_CANCEL);
            }
        }
        return handled || isSwiping || swipeMorphing || horizontalSkipGesture;
    }

    /** Swipe left skips forward; swipe right returns to the previous track. */
    private void skipTrack(boolean forward) {
        if (isProgressCollapsed && !pausedCompact && !horizontalPreviewShown) {
            pendingTrackTextSwipeDirection = forward ? -1 : 1;
        }
        if (playbackSession != null) {
            if (forward) playbackSession.next();
            else playbackSession.previous();
        } else if (musicEngine != null) {
            if (forward) musicEngine.playNext();
            else musicEngine.playPrevious();
        }
    }

    private void updateCompactTextSwipeProgress(MotionEvent event) {
        if ((!isProgressCollapsed && !pausedCompact) || trackTitle == null || trackArtist == null) return;
        float dx = event.getRawX() - initialTouchX;
        float width = Math.max(dpToPx(120f), trackTitle.getWidth());
        float translation = Math.max(-width, Math.min(width, dx));
        trackTitle.setTranslationX(translation);
        trackArtist.setTranslationX(translation);

        if (pausedCompact || musicEngine == null) return;
        boolean showPreview = Math.abs(dx) >= width * 0.45f;
        if (!showPreview) {
            horizontalPreviewShown = false;
            horizontalPreviewTitle = null;
            horizontalPreviewArtist = null;
            trackTitle.setText(horizontalOriginalTitle);
            trackArtist.setText(horizontalOriginalArtist);
            return;
        }
        Metadata preview = dx < 0f
                ? musicEngine.getMusic().getQueue().peekNext()
                : musicEngine.getMusic().getQueue().peekPrevious();
        if (preview == null) return;
        horizontalPreviewShown = true;
        horizontalPreviewTitle = preview.getTitle();
        horizontalPreviewArtist = preview.getArtist();
        // Once the incoming item becomes visible, bring it in from the side
        // opposite the drag so both text views read like pages sliding past.
        translation = dx < 0f ? width + dx : -width + dx;
        trackTitle.setTranslationX(translation);
        trackArtist.setTranslationX(translation);
        trackTitle.setText(horizontalPreviewTitle);
        trackArtist.setText(horizontalPreviewArtist);
    }

    private void finishCompactTextSwipe(boolean committed) {
        if (trackTitle == null || trackArtist == null) return;
        if (!committed) {
            if (horizontalOriginalTitle != null) trackTitle.setText(horizontalOriginalTitle);
            if (horizontalOriginalArtist != null) trackArtist.setText(horizontalOriginalArtist);
        }
        trackTitle.animate().cancel();
        trackArtist.animate().cancel();
        trackTitle.animate().translationX(0f).setDuration(140L).start();
        trackArtist.animate().translationX(0f).setDuration(140L).start();
        horizontalPreviewShown = false;
        horizontalPreviewTitle = null;
        horizontalPreviewArtist = null;
        horizontalOriginalTitle = null;
        horizontalOriginalArtist = null;
    }

    private void updateTrackText(@Nullable String title, @Nullable String artist) {
        if (trackTitle == null || trackArtist == null) {
            if (trackTitle != null && title != null) trackTitle.setText(title);
            if (trackArtist != null && artist != null) trackArtist.setText(artist);
            return;
        }
        boolean titleChanged = title != null && !android.text.TextUtils.equals(
                title, trackTitle.getText());
        boolean artistChanged = artist != null && !android.text.TextUtils.equals(
                artist, trackArtist.getText());
        if (!titleChanged && !artistChanged) return;

        if (trackTextSwipeAnimating) {
            if (title != null) queuedTrackTitle = title;
            if (artist != null) queuedTrackArtist = artist;
            return;
        }

        final int direction = pendingTrackTextSwipeDirection;
        if (direction == 0 || !isProgressCollapsed || pausedCompact
                || trackTitle.getVisibility() != VISIBLE || trackArtist.getVisibility() != VISIBLE) {
            if (title != null) trackTitle.setText(title);
            if (artist != null) trackArtist.setText(artist);
            return;
        }

        pendingTrackTextSwipeDirection = 0;
        final int generation = ++trackTextSwipeGeneration;
        queuedTrackTitle = title != null ? title : trackTitle.getText().toString();
        queuedTrackArtist = artist != null ? artist : trackArtist.getText().toString();
        trackTextSwipeAnimating = true;
        float offset = direction * dpToPx(24f);
        trackTitle.animate().cancel();
        trackArtist.animate().cancel();
        trackTitle.animate().translationX(offset).alpha(0f).setDuration(90L)
                .withEndAction(() -> {
                    if (generation != trackTextSwipeGeneration) return;
                    if (queuedTrackTitle != null) trackTitle.setText(queuedTrackTitle);
                    if (queuedTrackArtist != null) trackArtist.setText(queuedTrackArtist);
                    queuedTrackTitle = null;
                    queuedTrackArtist = null;
                    trackTextSwipeAnimating = false;
                    trackTitle.setTranslationX(-offset);
                    trackArtist.setTranslationX(-offset);
                    trackTitle.animate().translationX(0f).alpha(1f).setDuration(170L).start();
                    trackArtist.animate().translationX(0f).alpha(1f).setDuration(170L).start();
                }).start();
        trackArtist.animate().translationX(offset).alpha(0f).setDuration(90L).start();
    }

    /**
     * A swipe up opens the card and a swipe down closes it.
     *
     * <p>The card does not follow the finger. The swipe is a trigger, the
     * way it was before the card was made to grow with the gesture: the card
     * opens and closes with its own transition, and the finger is not tied to
     * it.
     */
    private void updateSwipeDrag(MotionEvent ev) {
        if (progressBar != null && progressBar.isDragging()) return;
        if (mainPager != null && mainPager.getCurrentPage() != 0) return;
        if (swipeDragging) return;
        if (rejectMorphGesture) return;
        int pointerIndex = ev.findPointerIndex(swipePointerId);
        if (pointerIndex < 0) return;
        float rawY = android.os.Build.VERSION.SDK_INT >= 29 ? ev.getRawY(pointerIndex) : ev.getRawY();
        float rawX = android.os.Build.VERSION.SDK_INT >= 29 ? ev.getRawX(pointerIndex) : ev.getRawX();
        float dy = rawY - initialTouchY;
        float dx = rawX - initialTouchX;
        float slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        if (android.os.Build.VERSION.SDK_INT >= 29
                && ev.getClassification() == MotionEvent.CLASSIFICATION_AMBIGUOUS_GESTURE) slop *= 2f;
        if (Math.abs(dx) > slop && Math.abs(dx) >= Math.abs(dy)) {
            rejectMorphGesture = true; // A horizontal gesture stays with the pager.
            return;
        }
        if (!PlayerSwipePolicy.canStart(dx, dy, slop)) return;
        swipeDragging = true;
        isSwiping = true;
        moveSwipeStage(dy < 0f);
    }

    private PlayerPresentationStage getPresentationStage() {
        if (isFullscreenOpen()) return PlayerPresentationStage.FULLSCREEN;
        if (pausedCompact) return PlayerPresentationStage.VERY_COMPACT;
        return isProgressCollapsed ? PlayerPresentationStage.COMPACT : PlayerPresentationStage.EXPANDED;
    }

    /** Move one stage: very compact, compact, expanded, then fullscreen. */
    private void moveSwipeStage(boolean upward) {
        PlayerPresentationStage target = upward
                ? getPresentationStage().next()
                : getPresentationStage().previous();
        switch (target) {
            case VERY_COMPACT:
                setPausedCompact(true, true, false);
                break;
            case COMPACT:
                if (pausedCompact) setPausedCompact(false, true, false);
                else if (!isProgressCollapsed) toggleProgressVisibility(true, false);
                break;
            case EXPANDED:
                if (isFullscreenOpen()) closeFullscreenPlayer();
                else if (isProgressCollapsed) toggleProgressVisibility(false, false);
                break;
            case FULLSCREEN:
                if (!isFullscreenOpen()) openFullscreenPlayer();
                break;
        }
    }

    private void setDragLayout(boolean collapsed) {
        isProgressCollapsed = collapsed;
        rememberProcessState(collapsed ? State.COMPACT : State.EXPAND);
        applyLayoutState();
        if (expandStateChangeListener != null) {
            expandStateChangeListener.onExpandStateChanged(!collapsed);
        }
    }

    private void finishSwipe(boolean cancelled) {
        // The swipe has already opened or closed the card, so there is nothing
        // left to decide here.
        swipeDragging = false;
        swipeVelocityY = 0f;
        swipeDragOffset = 0f;
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
    }

    private void resetRowAlphas() {
        // Visibility is controlled by layout; the morph never crossfades content.
        View[] rows = {shuffleButton, repeatButton, currentTimeText, totalTimeText,
                findViewById(R.id.playingNowHeader)};
        for (View row : rows) if (row != null) row.setAlpha(1f);
    }

    @Override
    public boolean performClick() {
        // A tap is a finger that barely moved. A finger that went up and came
        // back has travelled twice as far as it is from where it started, and
        // that is a gesture, not a tap - it must not open the card. Before
        // this, a small swipe up and down was read as a tap and the card
        // opened.
        final boolean moved = swipePathLength > dpToPx(6f);
        Log.d("MusifySwipe", "TAP path=" + swipePathLength + " moved=" + moved
                + " isSwiping=" + isSwiping + " swipeMorphing=" + swipeMorphing
                + " fallbackSeek=" + fallbackSeekUsed);
        if (isSwiping || swipeMorphing || fallbackSeekUsed || moved) return true;
        advanceClickStage();
        return super.performClick();
    }

    /** A tap moves up one step in the same presentation ladder as swipe-up. */
    private void advanceClickStage() {
        PlayerPresentationStage target = getPresentationStage().next();
        switch (target) {
            case COMPACT:
                setPausedCompact(false, true, false);
                break;
            case EXPANDED:
                toggleProgressVisibility(false, false);
                break;
            case FULLSCREEN:
                openFullscreenPlayer();
                break;
            case VERY_COMPACT:
                // next() cannot move down to this stage.
                break;
        }
    }

    public void toggleProgressVisibility(boolean collapsed) {
        toggleProgressVisibility(collapsed, true);
    }

    private void toggleProgressVisibility(boolean collapsed, boolean allowPauseCompact) {
        // A request that comes while the card is still moving takes over from
        // the one that is running: the transition framework interrupts it and
        // the card carries on from where it is, instead of the request being
        // dropped until the first one has finished.
        if (isProgressCollapsed == collapsed && !pausedCompact) return;
        if (allowPauseCompact && collapsed && pausedCompactEnabled && musicEngine != null
                && musicEngine.getMusic().getCurrentState() == Music.PlaybackState.PAUSED
                && musicEngine.getMusic().getCurrentMetadata() != null) {
            setPausedCompact(true, true);
            return;
        }
        // A tap on the paused square restores the regular player card.
        if (pausedCompact && !collapsed) expandedBeforePausedCompact = true;
        pausedCompact = false;
        autoPausedCompact = false;
        isAnimating = true;
        isProgressCollapsed = collapsed;
        rememberProcessState(collapsed ? State.COMPACT : State.EXPAND);

        // Which transition owns the card right now. A request that comes
        // while the card is still moving takes a number of its own, so the
        // one it replaces knows it is no longer in charge.
        final int generation = ++expandGeneration;

        // The glass keeps capturing while the card grows. Pausing it here
        // left the backdrop frozen at the size the card had before the
        // transition, and the shader stretched that small, heavily smeared
        // capture over the whole card - the panel went flat for the length of
        // the animation and only settled into a real blur afterwards.

        // The same transition every card uses, so opening and closing behave
        // the same way wherever the card is.
        androidx.transition.Transition transition =
                xime.animation.LayoutMorpher.createContinuousMorph(360);

        // Unified smooth Ease-Out curve matching iOS / HyperOS continuous morphs
        android.view.animation.Interpolator easeOutInterpolator = new android.view.animation.PathInterpolator(0.25f, 1.0f, 0.25f, 1.0f);

        transition.setDuration(360);
        transition.setInterpolator(easeOutInterpolator);

        transition.setDuration(360);
        transition.addListener(new Transition.TransitionListener() {
            @Override public void onTransitionStart(@NonNull Transition t) {}
            @Override public void onTransitionEnd(@NonNull Transition t) {
                // A newer transition took over while this one was running, so
                // it is the one that owns the card.
                if (generation != expandGeneration) return;
                isAnimating = false;
                if (glassWrapper != null) glassWrapper.refreshImmediately();
            }
            @Override public void onTransitionCancel(@NonNull Transition t) {
                if (generation != expandGeneration) return;
                isAnimating = false;
                if (glassWrapper != null) glassWrapper.refreshImmediately();
            }
            @Override public void onTransitionPause(@NonNull Transition t) {}
            @Override public void onTransitionResume(@NonNull Transition t) {}
        });

        beginPlayerMorphTransition(transition);
        applyLayoutState();

        if (albumArtContainer != null) {
            albumArtContainer.animate().cancel();
            albumArtContainer.setScaleX(1.0f);
            albumArtContainer.setScaleY(1.0f);
        }
        if (expandStateChangeListener != null) {
            expandStateChangeListener.onExpandStateChanged(!isProgressCollapsed);
        }
    }

    public void toggleExpand() {
        toggleProgressVisibility(!isProgressCollapsed);
    }

    public void togglePanel(boolean expand) {
        toggleProgressVisibility(!expand);
    }

    private void beginPlayerMorphTransition(Transition transition) {
        ViewGroup root = findTransitionRoot();
        if (root == null) return;
        excludeFooterMorph(root, transition, false);
        TransitionManager.beginDelayedTransition(root, transition);
    }

    private void excludeFooterMorph(View view, Transition transition, boolean insideFooter) {
        boolean footer = insideFooter || view instanceof xime.ui.menu.FooterMenu;
        if (footer) transition.excludeTarget(view, true);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (footer && child.getParent() instanceof View) {
                    transition.excludeTarget((View) child.getParent(), true);
                }
                excludeFooterMorph(child, transition, footer);
            }
        }
    }

    private ViewGroup findTransitionRoot() {
        ViewParent parent = getParent();
        while (parent != null) {
            if (parent instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) parent;
                if (vg.getId() == android.R.id.content) return vg;
                if (vg.getClass().getSimpleName().equals("DecorView")) return vg;
            }
            parent = parent.getParent();
        }
        return (ViewGroup) getRootView();
    }

    public boolean isExpanded() {
        return !isProgressCollapsed;
    }

    public boolean isProgressCollapsed() {
        return isProgressCollapsed;
    }

    /** Returns the current named presentation state. */
    public State getState() {
        return currentState();
    }

    /**
     * Moves the player to a named presentation state using the normal morph.
     * MINI is the album-art-only state; COMPACT shows the compact controls.
     */
    public void setState(State state) {
        if (state == null) throw new IllegalArgumentException("state cannot be null");
        rememberProcessState(state);
        switch (state) {
            case MINI:
                pausedCompactDismissedByUser = false;
                if (isFullscreenOpen()) closeFullscreenPlayer();
                setPausedCompact(true, true, false);
                break;
            case COMPACT:
                pausedCompactDismissedByUser = true;
                if (isFullscreenOpen()) closeFullscreenPlayer();
                if (pausedCompact) setPausedCompact(false, true, false);
                else if (!isProgressCollapsed) toggleProgressVisibility(true, false);
                break;
            case EXPAND:
                pausedCompactDismissedByUser = true;
                if (isFullscreenOpen()) closeFullscreenPlayer();
                if (pausedCompact) setPausedCompact(false, true, false);
                if (isProgressCollapsed) toggleProgressVisibility(false, false);
                break;
            case FULLSCREEN:
                openFullscreenPlayer();
                break;
        }
    }

    public boolean handleBackPressed() {
        if (isFullscreenOpen()) {
            closeFullscreenPlayer();
            return true;
        }
        // Very Compact is the resting mini-player. Back should leave the
        // current activity/fragment instead of expanding the player to Compact.
        if (pausedCompact) return false;
        if (!isProgressCollapsed) {
            toggleProgressVisibility(true);
            return true;
        }
        return false;
    }

    public void openFullscreenPlayer() {
        if (fullscreenPlayerView != null && fullscreenPlayerView.isOpen()) return;
        Activity activity = getActivity();
        if (activity == null) return;
        if (fullscreenPlayerView == null) {
            fullscreenPlayerView = new FullscreenPlayerView(activity);
        }
        restoringFullscreen = false;
        rememberProcessState(State.FULLSCREEN);
        fullscreenPlayerView.mirror(this);
        fullscreenPlayerView.show(activity, this);
        notifyPresentationChanged();
        refreshMediaVisual();
    }

    /** Fullscreen has just closed, by any route; the card underneath is the state now. */
    private void rememberAfterFullscreen() {
        rememberProcessState(currentState());
    }

    /** Tells the host that the player took or gave back the screen; it asks isExpanded() and isFullscreenOpen(). */
    private void notifyPresentationChanged() {
        if (expandStateChangeListener != null) expandStateChangeListener.onExpandStateChanged(isExpanded());
    }

    public void closeFullscreenPlayer() {
        if (fullscreenPlayerView != null && fullscreenPlayerView.isOpen()) {
            fullscreenPlayerView.dismiss();
        }
        rememberProcessState(pausedCompact ? State.MINI
                : (isProgressCollapsed ? State.COMPACT : State.EXPAND));
    }

    /** Closes fullscreen immediately without morphing (e.g. when handing off to an image viewer). */
    public void closeFullscreenPlayerImmediate() {
        if (fullscreenPlayerView != null && fullscreenPlayerView.isOpen()) {
            fullscreenPlayerView.dismissImmediate();
        }
        prepareForCompactReturn();
    }

    public boolean isFullscreenOpen() {
        return fullscreenPlayerView != null && fullscreenPlayerView.isOpen();
    }

    private boolean isFilePlayback() {
        return playbackSession instanceof MediaFilePlaybackSession
                && ((MediaFilePlaybackSession) playbackSession).isActive();
    }

    /** Change only the source. Mini/Compact/Expand/Fullscreen remain untouched. */
    public void setMediaURI(Uri uri) { setMediaURI(uri, null, true); }

    public void setMediaURI(Uri uri, String title, boolean autoplay) {
        MediaFilePlaybackSession files = MediaFilePlaybackSession.get(getContext());
        bindSession(files);
        if (!uri.equals(files.getUri())) files.open(uri, title, autoplay);
        else if (autoplay) files.play();
        if (musicEngine != null) musicEngine.getMusic().pause();
        refreshMediaVisual();
        if (fullscreenPlayerView != null && fullscreenPlayerView.isOpen()) {
            fullscreenPlayerView.bindSession(files);
        }
    }

    public void useMusicPlayback() {
        MediaFilePlaybackSession.get(getContext()).close();
        if (musicEngine != null) bindSession(new xime.media.InternalPlaybackSession(musicEngine));
        refreshMediaVisual();
    }

    /** Transitions the underlying player card into Expand mode before FullscreenPlayerView morphs back. */
    void prepareForExpandReturn() {
        pausedCompact = false;
        autoPausedCompact = false;
        pausedCompactDismissedByUser = true;
        isProgressCollapsed = false;
        expandedBeforePausedCompact = true;
        rememberProcessState(State.EXPAND);
        applyLayoutState();
        if (expandStateChangeListener != null) {
            expandStateChangeListener.onExpandStateChanged(true);
        }
        requestLayout();
    }

    /** Transitions the underlying player card into Compact mode before FullscreenPlayerView morphs back. */
    void prepareForCompactReturn() {
        pausedCompact = false;
        autoPausedCompact = false;
        pausedCompactDismissedByUser = true;
        isProgressCollapsed = true;
        expandedBeforePausedCompact = false;
        rememberProcessState(State.COMPACT);
        applyLayoutState();
        if (expandStateChangeListener != null) {
            expandStateChangeListener.onExpandStateChanged(false);
        }
        requestLayout();
    }

    /** Dismisses active visual (video/GIF) playback cleanly when swiped down from fullscreen. */
    void dismissVisualPlayback() {
        MediaFilePlaybackSession.get(getContext()).close();
        if (musicEngine != null) {
            bindSession(new xime.media.InternalPlaybackSession(musicEngine));
            refreshMediaVisual();
            setVisibility(VISIBLE);
        } else {
            refreshMediaVisual();
            setVisibility(GONE);
        }
    }

    public void start() { if (playbackSession != null) playbackSession.play(); }
    public void pause() { if (playbackSession != null) playbackSession.pause(); }
    public boolean isPlaying() {
        return playbackSession != null && playbackSession.getSnapshot() != null
                && playbackSession.getSnapshot().isPlaying;
    }
    public int getDuration() { return playbackSession == null ? 0 : (int) playbackSession.getSnapshot().durationMs; }
    public int getCurrentPosition() { return playbackSession == null ? 0 : (int) playbackSession.getSnapshot().positionMs; }
    public void seekTo(int ms) { if (playbackSession != null) playbackSession.seekTo(ms); }
    public void setPlaybackSpeed(float speed) { if (isFilePlayback()) ((MediaFilePlaybackSession) playbackSession).setSpeed(speed); }
    public void setMuted(boolean muted) { if (isFilePlayback()) ((MediaFilePlaybackSession) playbackSession).setMuted(muted); }
    public android.media.MediaPlayer getMediaPlayer() {
        return isFilePlayback() ? ((MediaFilePlaybackSession) playbackSession).getMediaPlayer() : null;
    }
    public void setMediaTransform(android.graphics.Matrix matrix) {
        if (mediaContentView != null) mediaContentView.setContentTransform(matrix);
    }
    public void handleVerticalSwipe(float deltaY) {
        State[] states = State.values();
        int index = getState().ordinal() + (deltaY < 0 ? 1 : -1);
        setState(states[Math.max(0, Math.min(states.length - 1, index))]);
    }

    private void refreshMediaVisual() {
        boolean file = isFilePlayback();
        MediaFilePlaybackSession session = file ? (MediaFilePlaybackSession) playbackSession : null;
        boolean visual = file && session.getKind() != MediaFilePlaybackSession.Kind.AUDIO;
        boolean fullscreenOpen = isFullscreenOpen();
        boolean expandedVisual = !fullscreenOpen && !isProgressCollapsed && visual;
        View target = fullscreenOpen
                ? (fullscreenPlayerView.fullscreenVideoLayer != null ? fullscreenPlayerView.fullscreenVideoLayer : fullscreenPlayerView.albumArtContainer)
                : (expandedVisual && expandedVideoLayer != null ? expandedVideoLayer : albumArtContainer);
        if (expandedVideoLayer != null) {
            expandedVideoLayer.setVisibility(expandedVisual ? VISIBLE : GONE);
        }
        if (albumArtContainer != null) {
            albumArtContainer.setVisibility(expandedVisual ? INVISIBLE : VISIBLE);
        }
        applyVisualContainerAspect(albumArtContainer, visual, session, false);
        if (fullscreenPlayerView != null) {
            boolean isLandscapeVideo = visual && session != null
                    && session.getVideoWidth() > session.getVideoHeight()
                    && session.getVideoHeight() > 0;
            fullscreenPlayerView.setLandscapeVideoDetected(isLandscapeVideo);
            fullscreenPlayerView.updateSpeedButton();
            if (fullscreenPlayerView.mainPager != null) {
                fullscreenPlayerView.mainPager.setPagingEnabled(!visual);
                if (visual && fullscreenPlayerView.mainPager.getCurrentPage() != 0) {
                    fullscreenPlayerView.mainPager.setCurrentPageInstant(0);
                }
            }
            if (fullscreenPlayerView.fullscreenVideoLayer != null) {
                fullscreenPlayerView.fullscreenVideoLayer.setVisibility(fullscreenOpen && visual ? VISIBLE : GONE);
            }
            if (fullscreenPlayerView.albumArtContainer != null) {
                fullscreenPlayerView.albumArtContainer.setVisibility(fullscreenOpen && visual ? INVISIBLE : VISIBLE);
            }
            applyVisualContainerAspect(fullscreenPlayerView.albumArtContainer, visual, session, true);
        }
        if (albumArt != null) albumArt.setVisibility(visual ? INVISIBLE : VISIBLE);
        if (fullscreenPlayerView != null && fullscreenPlayerView.albumArt != null) {
            fullscreenPlayerView.albumArt.setVisibility(visual ? INVISIBLE : VISIBLE);
        }
        if (file && !session.getUri().equals(displayedMediaUri)) {
            displayedMediaUri = session.getUri();
            updateQueue();
            stopCompactArtworkRotation(false);
            if (albumArt != null) albumArt.setImageResource(R.drawable.xoeris_music_note);
            if (fullscreenPlayerView != null && fullscreenPlayerView.albumArt != null)
                fullscreenPlayerView.albumArt.setImageResource(R.drawable.xoeris_music_note);
        }
        if (file && displayedQueueRevision != session.getQueueRevision()) {
            displayedQueueRevision = session.getQueueRevision();
            updateQueue();
        }
        if (!visual) {
            if (mediaContentView != null) mediaContentView.setVisibility(GONE);
            return;
        }
        if (!(target instanceof ViewGroup)) return;
        if (mediaContentView == null) mediaContentView = new MediaContentView(getContext());
        if (mediaContentView.getParent() != target) {
            if (mediaContentView.getParent() instanceof ViewGroup)
                ((ViewGroup) mediaContentView.getParent()).removeView(mediaContentView);
            ((ViewGroup) target).addView(mediaContentView, new FrameLayout.LayoutParams(-1, -1));
        }
        if (renderedSession != session) { renderedSession = session; mediaContentView.bind(session); }
        mediaContentView.setVisibility(VISIBLE);
    }

    private void applyVisualContainerAspect(
            @Nullable View container,
            boolean visual,
            @Nullable MediaFilePlaybackSession session,
            boolean isFullscreen) {
        if (container == null) return;
        if (!isFullscreen && isProgressCollapsed) return;
        ViewGroup.LayoutParams rawLp = container.getLayoutParams();
        if (!(rawLp instanceof ConstraintLayout.LayoutParams)) return;
        ConstraintLayout.LayoutParams lp = (ConstraintLayout.LayoutParams) rawLp;

        String desiredRatio = "1:1";
        int desiredMaxWidth = isFullscreen ? dpToPx(310) : lp.matchConstraintMaxWidth;
        if (visual && session != null) {
            int vw = session.getVideoWidth();
            int vh = session.getVideoHeight();
            if (vw > 0 && vh > 0) {
                if (isFullscreen) desiredMaxWidth = 0;
                if (vw >= vh) {
                    desiredRatio = "H," + vw + ":" + vh;
                } else {
                    View parent = container.getParent() instanceof View ? (View) container.getParent() : null;
                    if (parent != null && parent.getWidth() > 0 && parent.getHeight() > 0) {
                        int availW = Math.max(1, parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight()
                                - lp.leftMargin - lp.rightMargin);
                        int reservedH = dpToPx(isFullscreen ? 260 : 300);
                        int availH = Math.max(1, parent.getHeight() - parent.getPaddingTop() - parent.getPaddingBottom() - reservedH);
                        desiredRatio = ((float) vw / vh <= (float) availW / availH)
                                ? ("W," + vw + ":" + vh)
                                : ("H," + vw + ":" + vh);
                    } else {
                        desiredRatio = "W," + vw + ":" + vh;
                    }
                }
            }
        }

        boolean changed = !desiredRatio.equals(lp.dimensionRatio) || lp.matchConstraintMaxWidth != desiredMaxWidth;
        if (changed) {
            lp.dimensionRatio = desiredRatio;
            lp.matchConstraintMaxWidth = desiredMaxWidth;
            container.setLayoutParams(lp);
        }
    }

    public PlaybackSession getPlaybackSession() {
        return playbackSession;
    }

    public MusicEngine getMusicEngine() {
        return musicEngine;
    }

    public PagerLayout getMainPager() {
        return mainPager;
    }

    public Lyrics getCurrentLyrics() {
        return currentLyrics;
    }

    public Metadata getCurrentMetadata() {
        if (isFilePlayback()) return ((MediaFilePlaybackSession) playbackSession).getMetadata();
        if (musicEngine != null) {
            return musicEngine.getMusic().getCurrentMetadata();
        }
        return null;
    }

    public TextView getTrackTitleView() {
        return trackTitle;
    }

    public TextView getTrackArtistView() {
        return trackArtist;
    }

    public ImageView getAlbumArtView() {
        return albumArt;
    }

    public View getAlbumArtContainer() {
        return albumArtContainer;
    }

    public LinearProgressBar getProgressBar() {
        return progressBar;
    }

    public View getPreviousButton() {
        return previousButton;
    }

    public ImageView getPlayPauseButton() {
        return playPauseButton;
    }

    public View getNextButton() {
        return nextButton;
    }

    public ImageView getShuffleButton() {
        return shuffleButton;
    }

    public ImageView getRepeatButton() {
        return repeatButton;
    }

    public TextView getCurrentTimeTextView() {
        return currentTimeText;
    }

    public TextView getTotalTimeTextView() {
        return totalTimeText;
    }

    public LyricsView getLyricsView() {
        return lyricsView;
    }

    public AnimatedGradientLayout getAnimatedGradientBackground() {
        return animatedGradientBackground;
    }

    public ArtistInfo getCurrentArtistInfo() {
        return currentArtistInfo;
    }

    public List<Metadata> getQueueItems() {
        if (isFilePlayback()) return ((MediaFilePlaybackSession) playbackSession).getQueueMetadata();
        if (musicEngine != null && musicEngine.getQueue() != null) {
            return musicEngine.getQueue().getActiveQueue();
        }
        return java.util.Collections.emptyList();
    }

    private Activity getActivity() {
        Context c = getContext();
        while (c instanceof android.content.ContextWrapper) {
            if (c instanceof Activity) {
                return (Activity) c;
            }
            c = ((android.content.ContextWrapper) c).getBaseContext();
        }
        return null;
    }

    public int getReservedHeight() {
        if (pausedCompact) return dpToPx(64);
        return dpToPx(isProgressCollapsed ? 80 : 0);
    }

    public int getReservedTotalHeight() {
        if (getVisibility() != VISIBLE) return 0;
        
        int measuredHeight = getMeasuredHeight();
        if (measuredHeight > 0) return measuredHeight;

        if (isProgressCollapsed) {
            return dpToPx(180); // Realistic fallback for player_mini.xml
        }
        return 0; // If expanded but not measured, don't reserve space yet to avoid jumps
    }

    public void setBlurRootView(View view) {
        if (glassWrapper != null) glassWrapper.setBlurRootView(view);
        if (spectrumBackground != null) {
            spectrumBackground.invalidate();
        }
    }

    public void setOnExpandStateChangeListener(OnExpandStateChangeListener listener) {
        this.expandStateChangeListener = listener;
    }

    public void setOnClickListener(OnClickListener l) {
        this.externalClickListener = l;
    }

    private void updateProgress(Music.Progress progress) {
        if (progress == null || progressBar == null) return;
        
        if (!progressBar.isDragging()) {
            progressBar.setMax((int) progress.duration);
            progressBar.setProgress((int) progress.position);
        }

        if (currentTimeText != null) currentTimeText.setText(formatTime(progress.position));
        if (totalTimeText != null) totalTimeText.setText(formatTime(progress.duration));

        if (lyricsView != null) {
            lyricsView.updateProgress(progress.position, currentLyrics);
        }

        if (isUserScrollingLyrics && System.currentTimeMillis() - lastUserScrollTime > SCROLL_RESUME_DELAY) {
            isUserScrollingLyrics = false;
            if (btnSyncLyrics != null) btnSyncLyrics.setVisibility(GONE);
        }

        if (fullscreenPlayerView != null && fullscreenPlayerView.isOpen()) {
            fullscreenPlayerView.updateProgress(progress);
        }
    }

    private void updateState(Music.PlaybackState state) {
        if (playPauseButton == null) return;
        
        boolean isPlaying = state == Music.PlaybackState.PLAYING;
        updateCompactArtworkRotation();
        if (isPlaying) pausedCompactDismissedByUser = false;

        boolean hasCurrentTrack = musicEngine != null
                && musicEngine.getMusic().getCurrentMetadata() != null;
        if (pausedCompactEnabled && state == Music.PlaybackState.PAUSED && hasCurrentTrack
                && !pausedCompactDismissedByUser
                && !pausedCompact) {
            setPausedCompact(true, true);
        } else if (pausedCompact && autoPausedCompact
                && (isPlaying || state != Music.PlaybackState.PAUSED)) {
            boolean restoreExpanded = expandedBeforePausedCompact;
            pausedCompact = false;
            autoPausedCompact = false;
            isProgressCollapsed = !restoreExpanded;
            rememberProcessState(restoreExpanded ? State.EXPAND : State.COMPACT);
            if (glassWrapper != null) glassWrapper.setCornerRadius(dpToPx(20));
            isAnimating = true;
            final int generation = ++expandGeneration;
            androidx.transition.Transition transition = xime.animation.LayoutMorpher.createContinuousMorph(300);
            transition.setInterpolator(new android.view.animation.PathInterpolator(0.25f, 1f, 0.25f, 1f));
            transition.addListener(new Transition.TransitionListener() {
                @Override public void onTransitionStart(@NonNull Transition t) {}
                @Override public void onTransitionEnd(@NonNull Transition t) {
                    if (generation != expandGeneration) return;
                    isAnimating = false;
                    if (glassWrapper != null) glassWrapper.refreshImmediately();
                }
                @Override public void onTransitionCancel(@NonNull Transition t) {
                    if (generation == expandGeneration) isAnimating = false;
                }
                @Override public void onTransitionPause(@NonNull Transition t) {}
                @Override public void onTransitionResume(@NonNull Transition t) {}
            });
            beginPlayerMorphTransition(transition);
            applyLayoutState();
            if (expandStateChangeListener != null) expandStateChangeListener.onExpandStateChanged(restoreExpanded);
        }

        if (!suppressAutoVisibility && (!playerHiddenAttr || isPlaying || pausedCompact)) {
            setVisibility(VISIBLE);
        } else {
            setVisibility(GONE);
        }

        playPauseButton.setImageResource(isPlaying ? R.drawable.xoeris_pause : R.drawable.xoeris_play);
        
        if (spectrumBackground != null) {
            if (isPlaying) spectrumBackground.startAnimation();
            else spectrumBackground.stopAnimation();
        }

        if (musicEngine != null) {
            updateMetadata(musicEngine.getMusic().getCurrentMetadata());
            updateShuffleState(musicEngine.isShuffleEnabled());
            updateRepeatState(musicEngine.getQueue().getRepeatMode());
        }

        if (fullscreenPlayerView != null && fullscreenPlayerView.isOpen()) {
            fullscreenPlayerView.updateState(state);
        }
    }

    private void updateShuffleState(boolean enabled) {
        this.lastShuffleEnabled = enabled;
        if (shuffleButton == null) return;
        shuffleButton.setImageResource(this.lastShuffleEnabled ? R.drawable.xoeris_shuffle_on : R.drawable.xoeris_shuffle);
        int activeColor = isLightContrastMode ? 0xFF000000 : ContextCompat.getColor(getContext(), R.color.xoeris_primary);
        int inactiveColor = isLightContrastMode ? 0x66000000 : ContextCompat.getColor(getContext(), R.color.xoeris_text_secondary);
        shuffleButton.setColorFilter(enabled ? activeColor : inactiveColor);

        if (fullscreenPlayerView != null && fullscreenPlayerView.isOpen()) {
            fullscreenPlayerView.updateShuffleState(enabled);
        }
    }

    private void updateRepeatState(Queue.RepeatMode mode) {
        this.lastRepeatMode = mode;
        if (repeatButton == null) return;
        int icon = R.drawable.xoeris_repeat;
        boolean enabled = mode != Queue.RepeatMode.NONE;
        if (mode == Queue.RepeatMode.ONE) icon = R.drawable.xoeris_repeat_one;
        else if (mode == Queue.RepeatMode.ALL) icon = R.drawable.xoeris_repeat_all;
        repeatButton.setImageResource(icon);
        int activeColor = isLightContrastMode ? 0xFF000000 : ContextCompat.getColor(getContext(), R.color.xoeris_primary);
        int inactiveColor = isLightContrastMode ? 0x66000000 : ContextCompat.getColor(getContext(), R.color.xoeris_text_secondary);
        repeatButton.setColorFilter(enabled ? activeColor : inactiveColor);

        if (fullscreenPlayerView != null && fullscreenPlayerView.isOpen()) {
            fullscreenPlayerView.updateRepeatState(mode);
        }
    }

    /**
     * Dynamically adjusts foreground text colors, icon tints, and progress bar elements
     * to guarantee crisp WCAG readability whether the album palette is pale/bright or dark.
     */
    public void applyContrastTheme(boolean isLight) {
        this.isLightContrastMode = isLight;

        int primaryTextColor = isLight ? 0xFF1C1C1E : 0xFFFFFFFF;
        int secondaryTextColor = isLight ? 0xFF636366 : 0xB3FFFFFF;
        int controlIconColor = isLight ? 0xFF1C1C1E : 0xFFFFFFFF;
        int trackBarProgressColor = isLight ? 0xFF1C1C1E : ContextCompat.getColor(getContext(), R.color.xoeris_primary);
        int trackBarBgColor = isLight ? 0x33000000 : 0x33FFFFFF;

        if (trackTitle != null) {
            trackTitle.setTextColor(primaryTextColor);
        }
        if (trackArtist != null) {
            trackArtist.setTextColor(secondaryTextColor);
        }
        if (currentTimeText != null) {
            currentTimeText.setTextColor(secondaryTextColor);
        }
        if (totalTimeText != null) {
            totalTimeText.setTextColor(secondaryTextColor);
        }

        // Transport buttons
        if (playPauseButton != null) {
            playPauseButton.setColorFilter(controlIconColor);
        }
        if (previousButton instanceof ImageView) {
            ((ImageView) previousButton).setColorFilter(controlIconColor);
        }
        if (nextButton instanceof ImageView) {
            ((ImageView) nextButton).setColorFilter(controlIconColor);
        }

        // Shuffle & Repeat
        updateShuffleState(lastShuffleEnabled);
        updateRepeatState(lastRepeatMode);

        // Progress bar
        if (progressBar != null) {
            progressBar.setProgressColor(trackBarProgressColor);
            progressBar.setIndicatorColor(trackBarProgressColor);
            progressBar.setTrackColor(trackBarBgColor);
            progressBar.setIndicatorTextColor(isLight ? 0xFFFFFFFF : 0xFF000000);
        }

        // Expand header title & fullscreen button
        View headerTitle = findViewById(R.id.playingNowHeaderTitle);
        if (headerTitle instanceof TextView) {
            ((TextView) headerTitle).setTextColor(primaryTextColor);
        }
        View btnFs = findViewById(R.id.btnFullscreenExpand);
        if (btnFs instanceof ImageView) {
            ((ImageView) btnFs).setColorFilter(controlIconColor);
        }

        // Queue page header & list items
        View qTitle = findViewById(R.id.queueTitle);
        if (qTitle instanceof TextView) {
            ((TextView) qTitle).setTextColor(primaryTextColor);
        }
        if (queueStatusText != null) {
            queueStatusText.setTextColor(secondaryTextColor);
        }
        if (queueRecyclerView != null) {
            int primaryAccent = ContextCompat.getColor(getContext(), R.color.xoeris_primary);
            queueRecyclerView.applyTheme(primaryAccent, 0xFF000000, 0, primaryTextColor);
        }

        // Bio page items
        if (bioItemView != null) {
            TextView bioName = bioItemView.findViewById(R.id.artistBioName);
            if (bioName != null) bioName.setTextColor(primaryTextColor);
            TextView bioSource = bioItemView.findViewById(R.id.artistBioSource);
            if (bioSource != null) bioSource.setTextColor(secondaryTextColor);
            TextView bioText = bioItemView.findViewById(R.id.artistBioText);
            if (bioText != null) bioText.setTextColor(primaryTextColor);
        }

        // Fullscreen expand icon buttons in child pages
        View qFs = findViewById(R.id.queuePage);
        if (qFs != null) {
            View b = qFs.findViewById(R.id.btnFullscreenLyrics);
            if (b instanceof ImageView) ((ImageView) b).setColorFilter(controlIconColor);
        }
        View bFs = findViewById(R.id.bioPageLayout);
        if (bFs != null) {
            View b = bFs.findViewById(R.id.btnFullscreenLyrics);
            if (b instanceof ImageView) ((ImageView) b).setColorFilter(controlIconColor);
        }

        // Lyrics page sync button (always white icon for LyricsPage)
        if (btnSyncLyrics != null) {
            btnSyncLyrics.setColorFilter(0xFFFFFFFF);
        }
    }

    private void updateMetadata(Metadata metadata) {
        if (metadata == null) return;

        updateTrackText(metadata.getTitle(), metadata.getArtist());

        if (albumArt != null) {
            Object artworkSource = metadata.getArtBytes() != null && metadata.getArtBytes().length > 0
                    ? metadata.getArtBytes() : metadata.getArtUri();
            Prism.with(getContext())
                .load(artworkSource)
                .apply(new PrismOptions()
                    .placeholder(R.drawable.xoeris_music_note, getContext())
                    .error(R.drawable.xoeris_music_note, getContext())
                    .preferRgb565())
                .into(albumArt);
        }

        if (animatedGradientBackground != null) {
            animatedGradientBackground.setArtwork(metadata);
        }

        if (musicEngine != null) {
            updateProgress(musicEngine.getMusic().getProgressSignal().getLastEvent());
            updateQueue();
        }

        reloadLyrics(metadata, false);
        updateArtistBio(metadata.getArtist(), metadata.getAlbum());

        if (fullscreenPlayerView != null && fullscreenPlayerView.isOpen()) {
            fullscreenPlayerView.updateMetadata(metadata);
        }
    }

    private final ExecutorService lyricExecutor = Executors.newSingleThreadExecutor();
    private Future<?> lyricTask;
    private final ExecutorService bioExecutor = Executors.newSingleThreadExecutor();
    private Future<?> bioTask;

    private void reloadLyrics(Metadata metadata, boolean force) {
        if (metadata == null) return;
        if (lyricTask != null) lyricTask.cancel(true);

        // If lyrics are already preloaded in memory, skip showing the loading flicker and display immediately
        // (pure in-memory lookup — NEVER run disk/network I/O on the Main UI thread!)
        String preloaded = force ? null : LyricsSystem.getCachedLyrics(getContext(), metadata);
        if (preloaded != null && !preloaded.isEmpty()) {
            Lyrics lyrics = new Lyrics();
            lyrics.parse(preloaded);
            if (!lyrics.getLines().isEmpty()) {
                post(() -> {
                    isUserScrollingLyrics = false;
                    if (btnSyncLyrics != null) btnSyncLyrics.setVisibility(GONE);
                    currentLyrics = lyrics;
                    if (lyricsPage != null) lyricsPage.scrollTo(0, 0);
                    if (lyricsView != null) {
                        lyricsView.setLyrics(lyrics);
                        lyricsView.scrollToPosition(0);
                    }
                    if (fullscreenPlayerView != null && fullscreenPlayerView.isOpen()) {
                        fullscreenPlayerView.setLyrics(lyrics);
                    }
                    startWatchingLyrics(metadata);
                });
                return;
            }
        }

        // Show centered loading state while lyrics are being retrieved and reset scroll to top
        post(() -> {
            isUserScrollingLyrics = false;
            if (btnSyncLyrics != null) btnSyncLyrics.setVisibility(GONE);
            if (lyricsPage != null) lyricsPage.scrollTo(0, 0);
            if (lyricsView != null) {
                lyricsView.setLoading(true);
                lyricsView.scrollToPosition(0);
            }
            if (fullscreenPlayerView != null && fullscreenPlayerView.isOpen()) {
                fullscreenPlayerView.setLyricsLoading(true);
            }
        });

        lyricTask = lyricExecutor.submit(() -> {
            String lrc = LyricsSystem.getLyrics(getContext(), metadata, force);
            if (lrc != null && !lrc.isEmpty()) {
                Lyrics lyrics = new Lyrics();
                lyrics.parse(lrc);
                if (!lyrics.getLines().isEmpty()) {
                    post(() -> applyLyricsToViews(lyrics, metadata));
                    return;
                }
            }
            post(() -> {
                currentLyrics = new Lyrics();
                if (lyricsView != null) lyricsView.setMessage("No lyrics found");
                if (fullscreenPlayerView != null && fullscreenPlayerView.isOpen()) {
                    fullscreenPlayerView.setLyricsMessage("No lyrics found");
                }
            });
        });
    }

    /** Pushes parsed lyrics into the lyrics views and starts following them. */
    private void applyLyricsToViews(@NonNull Lyrics lyrics, @NonNull Metadata metadata) {
        currentLyrics = lyrics;
        if (lyricsPage != null) lyricsPage.scrollTo(0, 0);
        if (lyricsView != null) {
            lyricsView.setLyrics(lyrics);
            lyricsView.scrollToPosition(0);
        }
        if (fullscreenPlayerView != null && fullscreenPlayerView.isOpen()) {
            fullscreenPlayerView.setLyrics(lyrics);
        }
        startWatchingLyrics(metadata);
    }

    private void startWatchingLyrics(Metadata metadata) {
        stopWatchingLyrics();
        if (metadata.getPath() == null) return;
        
        File file = new File(metadata.getPath());
        String parent = file.getParent();
        if (parent == null) return;

        lyricFileObserver = new FileObserver(parent, FileObserver.MODIFY | FileObserver.CLOSE_WRITE) {
            @Override
            public void onEvent(int event, @Nullable String path) {
                if (path != null && path.endsWith(".lrc")) {
                    post(() -> reloadLyrics(metadata, true));
                }
            }
        };
        lyricFileObserver.startWatching();
    }

    private void stopWatchingLyrics() {
        if (lyricFileObserver != null) {
            lyricFileObserver.stopWatching();
            lyricFileObserver = null;
        }
    }

    private void updateArtistBio(String artist, String album) {
        if (artist == null) return;
        artist = artist.trim();
        if (artist.isEmpty() || artist.equals(currentBioArtist)) return;
        currentBioArtist = artist;
        if (bioPager == null) return;

        if (this.bioItemView == null || bioItemView.getParent() != bioPager) {
            bioPager.clearPages();
            this.bioItemView = addBioPage(artist, "Source: Neural Hunt", "Retrieving artist information...", null);
        } else {
            TextView titleView = bioItemView.findViewById(R.id.artistBioName);
            TextView subtitleView = bioItemView.findViewById(R.id.artistBioSource);
            TextView contentView = bioItemView.findViewById(R.id.artistBioText);
            ImageView imageView = bioItemView.findViewById(R.id.artistBioImage);
            if (titleView != null) titleView.setText(artist);
            if (subtitleView != null) subtitleView.setText("Source: Neural Hunt");
            if (contentView != null) contentView.setText("Retrieving artist information...");
            if (imageView != null) imageView.setImageResource(R.drawable.xoeris_person);
        }

        if (this.bioItemView == null) return;
        bioItemView.setVisibility(VISIBLE);
        bioPager.setCurrentPage(0);
        huntArtistIntelligence(artist, bioItemView);
    }

    private View addBioPage(String title, String subtitle, String content, String imageUrl) {
        if (bioPager == null) return null;

        View view = LayoutInflater.from(getContext()).inflate(R.layout.player_bio_item, bioPager, false);
        TextView titleView = view.findViewById(R.id.artistBioName);
        TextView subtitleView = view.findViewById(R.id.artistBioSource);
        TextView contentView = view.findViewById(R.id.artistBioText);
        ImageView imageView = view.findViewById(R.id.artistBioImage);

        if (titleView != null) titleView.setText(title);
        if (subtitleView != null) subtitleView.setText(subtitle);
        if (contentView != null) {
            contentView.setText(content);
            contentView.setSingleLine(false);
            contentView.setEllipsize(null);
            contentView.setGravity(android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL);
        }

        if (imageView != null && imageUrl != null) {
            Prism.with(getContext()).load(imageUrl).into(imageView);
        }

        bioPager.addPage(view);
        return view;
    }

    private void huntArtistIntelligence(final String artist, final View bioView) {
        if (bioTask != null) bioTask.cancel(true);
        bioTask = bioExecutor.submit(() -> {
            ArtistInfo info;
            try {
                info = fetchFromWikipedia(artist);
                if (info == null) info = fetchFromMusicBrainz(artist);
            } catch (Exception fetchFailure) {
                return;
            }
            if (info == null) {
                info = new ArtistInfo();
                info.subtitle = "Neural Hunt";
                info.bio = "No biography found for " + artist
                        + ". The artist may not be listed online or the network is unavailable.";
            }
            final ArtistInfo result = info;
            post(() -> {
                if (!artist.equals(currentBioArtist)) return;
                applyArtistInfo(bioView, result);
            });
        });
    }

    private void applyArtistInfo(View bioView, ArtistInfo info) {
        this.currentArtistInfo = info;
        if (fullscreenPlayerView != null && fullscreenPlayerView.isOpen()) {
            fullscreenPlayerView.applyArtistInfo(info);
        }
        if (bioView.getVisibility() != VISIBLE) bioView.setVisibility(VISIBLE);
        TextView subtitleView = bioView.findViewById(R.id.artistBioSource);
        TextView contentView = bioView.findViewById(R.id.artistBioText);
        ImageView imageView = bioView.findViewById(R.id.artistBioImage);

        int primaryTextColor = isLightContrastMode ? 0xFF1C1C1E : 0xFFFFFFFF;
        int secondaryTextColor = isLightContrastMode ? 0xFF636366 : 0xB3FFFFFF;
        TextView nameView = bioView.findViewById(R.id.artistBioName);
        if (nameView != null) nameView.setTextColor(primaryTextColor);
        if (subtitleView != null) {
            subtitleView.setText("Source: " + info.subtitle);
            subtitleView.setTextColor(secondaryTextColor);
        }
        if (contentView != null) {
            contentView.setText(info.bio);
            contentView.setTextColor(primaryTextColor);
        }
        if (imageView != null && info.imageUrl != null && !info.imageUrl.isEmpty()) {
            Prism.with(getContext()).load(info.imageUrl).into(imageView);
        }
    }

    private ArtistInfo fetchFromWikipedia(String artist) throws Exception {
        String encoded = URLEncoder.encode(artist.replace(' ', '_'), "UTF-8");
        String body = httpGetString("https://en.wikipedia.org/api/rest_v1/page/summary/" + encoded);
        if (body == null) return null;

        JSONObject json = new JSONObject(body);
        if (!"standard".equals(json.optString("type"))) return null;

        String extract = json.optString("extract", "");
        if (extract.isEmpty()) return null;

        ArtistInfo info = new ArtistInfo();
        info.subtitle = "Wikipedia";
        info.bio = extract;
        JSONObject original = json.optJSONObject("originalimage");
        JSONObject thumb = json.optJSONObject("thumbnail");
        if (original != null) info.imageUrl = original.optString("source", null);
        if (info.imageUrl == null && thumb != null) info.imageUrl = thumb.optString("source", null);
        return info;
    }

    private ArtistInfo fetchFromMusicBrainz(String artist) throws Exception {
        String encoded = URLEncoder.encode(artist, "UTF-8");
        String body = httpGetString("https://musicbrainz.org/ws/2/artist?query=" + encoded + "&fmt=json&limit=1");
        if (body == null) return null;

        JSONObject json = new JSONObject(body);
        JSONArray artists = json.optJSONArray("artists");
        if (artists == null || artists.length() == 0) return null;

        JSONObject a = artists.getJSONObject(0);
        String name = a.optString("name", artist);
        String type = a.optString("type", "");
        String country = a.optString("country", "");
        JSONObject area = a.optJSONObject("area");
        if (country.isEmpty() && area != null) country = area.optString("name", "");
        JSONObject lifeSpan = a.optJSONObject("life-span");
        String begin = lifeSpan != null ? lifeSpan.optString("begin", "") : "";
        String end = lifeSpan != null ? lifeSpan.optString("end", "") : "";

        StringBuilder bio = new StringBuilder();
        bio.append(name);
        if ("Group".equalsIgnoreCase(type) || "Orchestra".equalsIgnoreCase(type) || "Choir".equalsIgnoreCase(type)) {
            bio.append(" is a musical group");
        } else if ("Person".equalsIgnoreCase(type)) {
            bio.append(" is a musician");
        } else if (!type.isEmpty()) {
            bio.append(" is a music act");
        }
        if (!country.isEmpty()) bio.append(" from ").append(country);
        boolean hasBegin = !begin.isEmpty();
        if (hasBegin) bio.append(", active since ").append(begin);
        if (!end.isEmpty()) {
            bio.append(" until ").append(end);
        } else if (hasBegin) {
            bio.append(" and still active");
        }
        bio.append('.');

        JSONArray tags = a.optJSONArray("tags");
        if (tags != null && tags.length() > 0) {
            StringBuilder genres = new StringBuilder();
            int limit = Math.min(3, tags.length());
            for (int i = 0; i < limit; i++) {
                String genre = tags.getJSONObject(i).optString("name", "");
                if (genre.isEmpty()) continue;
                if (genres.length() > 0) genres.append(", ");
                genres.append(genre);
            }
            if (genres.length() > 0) bio.append(" Genres: ").append(genres).append('.');
        }

        ArtistInfo info = new ArtistInfo();
        info.subtitle = "MusicBrainz";
        info.bio = bio.toString();
        return info;
    }

    private static String httpGetString(String urlString) throws Exception {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlString);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("User-Agent", "XIME-MediaPlayerView/1.0 (Android music player)");
            conn.setRequestProperty("Accept", "application/json");
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) return null;
            BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
            StringBuilder response = new StringBuilder();
            char[] buffer = new char[2048];
            int read;
            while ((read = reader.read(buffer)) != -1) response.append(buffer, 0, read);
            reader.close();
            return response.toString();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static final class ArtistInfo {
        public String subtitle;
        public String bio;
        public String imageUrl;
    }

    public void setMetadata(String title, String artist, Bitmap art) {
        updateTrackText(title, artist);
        if (albumArt != null && art != null) {
            albumArt.setImageBitmap(art);
        }
        if (animatedGradientBackground != null && art != null) {
            animatedGradientBackground.setArtwork(art);
        }
    }

    public void setPlaybackState(boolean playing) {
        if (playPauseButton != null) {
            playPauseButton.setImageResource(playing ? R.drawable.xoeris_pause : R.drawable.xoeris_play);
        }
        if (spectrumBackground != null) {
            if (playing) spectrumBackground.startAnimation();
            else spectrumBackground.stopAnimation();
        }
        if (animatedGradientBackground != null) {
            animatedGradientBackground.setAnimating(playing);
        }
    }

    public void setProgress(long currentMs, long totalMs) {
        if (progressBar != null) {
            progressBar.setMax((int) totalMs);
            progressBar.setProgress((int) currentMs);
        }
    }

    private void updateQueue() {
        if (isFilePlayback()) {
            MediaFilePlaybackSession files = (MediaFilePlaybackSession) playbackSession;
            List<Metadata> items = files.getQueueMetadata();
            if (queueRecyclerView != null) {
                queueRecyclerView.setMediaItems(items);
                if (files.getUri() != null) queueRecyclerView.setPlayingId(files.getUri().toString());
            }
            if (queueStatusText != null) queueStatusText.setText(String.format(Locale.getDefault(), "%d media files", items.size()));
            if (fullscreenPlayerView != null && fullscreenPlayerView.isOpen()) fullscreenPlayerView.updateQueue();
            return;
        }
        if (queueRecyclerView != null && musicEngine != null) {
            List<Metadata> queueItems = musicEngine.getQueue().getActiveQueue();
            queueRecyclerView.setMediaItems(queueItems);
            if (queueStatusText != null) {
                queueStatusText.setText(String.format(Locale.getDefault(), "%d tracks", queueItems.size()));
            }
            if (musicEngine.getMusic() != null && musicEngine.getMusic().getCurrentMetadata() != null) {
                Metadata current = musicEngine.getMusic().getCurrentMetadata();
                String id = current.getPath() != null ? current.getPath() : current.getTitle();
                if (id != null) {
                    queueRecyclerView.setPlayingId(id);
                }
            }

            // Pre-load lyrics for upcoming queue items so next tracks have lyrics instantly ready
            int currIdx = musicEngine.getQueue().getCurrentIndex();
            int preloadCount = Math.min(queueItems.size(), currIdx + 6);
            for (int i = Math.max(0, currIdx + 1); i < preloadCount; i++) {
                xime.media.music.lyrics.LyricsSystem.preloadLyrics(getContext(), queueItems.get(i));
            }
        }

        if (fullscreenPlayerView != null && fullscreenPlayerView.isOpen()) {
            fullscreenPlayerView.updateQueue();
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        MediaFilePlaybackSession files = MediaFilePlaybackSession.get(getContext());
        if (files.isActive()) bindSession(files);

        applyLayoutState();
        LyricsSystem.addLyricsUpgradeListener(lyricsUpgradeListener);
        // MusicEngine signals retained for Queue, Shuffle/Repeat, Lyrics (Internal-only concerns)
        if (musicEngine != null) {
            musicEngine.getMusic().getMetadataSignal().observe(metadataObserver);
            musicEngine.getMusic().getStateSignal().observe(stateObserver);
            musicEngine.getShuffleSignal().observe(shuffleObserver);
            musicEngine.getRepeatSignal().observe(repeatObserver);
            musicEngine.getQueue().getQueueSignal().observe(queueObserver);
        }
        // PlaybackSession handles state + progress observation
        if (playbackSession != null) {
            playbackSession.addListener(sessionListener);
            playbackSession.attach();
            PlaybackSnapshot snap = playbackSession.getSnapshot();
            if (snap != null) applySnapshot(snap);
        } else if (musicEngine != null) {
            // Fallback: no session bound yet, observe directly from engine
            musicEngine.getMusic().getStateSignal().observe(stateObserver);
            musicEngine.getMusic().getProgressSignal().observe(progressObserver);
            updateMetadata(musicEngine.getMusic().getCurrentMetadata());
            updateState(musicEngine.getMusic().getCurrentState());
        }
        LocalBroadcastManager.getInstance(getContext()).registerReceiver(spectrumVisibilityReceiver, new IntentFilter("xime.media.SPECTRUM_VISIBILITY_CHANGED"));
    }

    @Override
    protected void onDetachedFromWindow() {
        // Saved before fullscreen is torn down: this is what the user was looking at.
        rememberProcessState(currentState());
        if (fullscreenPlayerView != null && fullscreenPlayerView.isOpen()) {
            fullscreenPlayerView.isOpen = false;
            if (fullscreenPlayerView.getParent() instanceof ViewGroup) {
                ((ViewGroup) fullscreenPlayerView.getParent()).removeView(fullscreenPlayerView);
            }
        }
        recycleSwipeTracker();
        stopCompactArtworkRotation(true);
        super.onDetachedFromWindow();
        LyricsSystem.removeLyricsUpgradeListener(lyricsUpgradeListener);
        // Detach PlaybackSession
        if (playbackSession != null) {
            playbackSession.removeListener(sessionListener);
            playbackSession.detach();
        }
        // Always clean up MusicEngine observers
        if (musicEngine != null) {
            musicEngine.getMusic().getStateSignal().removeObserver(stateObserver);
            musicEngine.getMusic().getProgressSignal().removeObserver(progressObserver);
            musicEngine.getMusic().getMetadataSignal().removeObserver(metadataObserver);
            musicEngine.getShuffleSignal().removeObserver(shuffleObserver);
            musicEngine.getRepeatSignal().removeObserver(repeatObserver);
            musicEngine.getQueue().getQueueSignal().removeObserver(queueObserver);
        }
        LocalBroadcastManager.getInstance(getContext()).unregisterReceiver(spectrumVisibilityReceiver);
        stopWatchingLyrics();
        if (lyricTask != null) lyricTask.cancel(true);
        if (bioTask != null) bioTask.cancel(true);
    }

    private String formatTime(long ms) {
        int sec = (int) (ms / 1000);
        return String.format(Locale.getDefault(), "%d:%02d", sec / 60, sec % 60);
    }

    private int dpToPx(float dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    private int dpToPx(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    public static class LayoutFactory {

        enum Variant {
            MINI(true),
            COMPACT(false);

            final boolean isMini;

            Variant(boolean isMini) {
                this.isMini = isMini;
            }
        }

        private static int dpToPx(Context context, float dp) {
            return Math.round(dp * context.getResources().getDisplayMetrics().density);
        }

        private static int resolveAttrColor(Context context, int attrResId, int defaultColor) {
            TypedValue tv = new TypedValue();
            if (context.getTheme().resolveAttribute(attrResId, tv, true)) {
                return tv.data;
            }
            return defaultColor;
        }

        private static int resolveAttrResourceId(Context context, int attrResId, int defaultResId) {
            TypedValue tv = new TypedValue();
            if (context.getTheme().resolveAttribute(attrResId, tv, true)) {
                return tv.resourceId;
            }
            return defaultResId;
        }

        public static BlurLayout buildWidgetShell(Context context) {
            BlurLayout glassWrapper = new BlurLayout(context);
            glassWrapper.setId(R.id.playerGlassWrapper);
            glassWrapper.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            glassWrapper.setCornerRadius(dpToPx(context, 20));
            glassWrapper.setBlurRadius(18.0f);
            glassWrapper.setBlurType(BlurLayout.BlurType.GLASS);
            glassWrapper.setClipChildren(false);
            glassWrapper.setClipToPadding(false);

            ConstraintLayout flexRoot = new ConstraintLayout(context);
            flexRoot.setId(R.id.flexRoot);
            flexRoot.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            flexRoot.setClipChildren(false);
            flexRoot.setClipToPadding(false);

            AnimatedGradientLayout animatedGradientBackground = new AnimatedGradientLayout(context);
            animatedGradientBackground.setId(R.id.animatedGradientBackground);
            flexRoot.addView(animatedGradientBackground, new ConstraintLayout.LayoutParams(0, 0));

            SpectrumLayout spectrumBackground = new SpectrumLayout(context);
            spectrumBackground.setId(R.id.spectrumBackground);
            flexRoot.addView(spectrumBackground, new ConstraintLayout.LayoutParams(0, 0));

            PagerLayout mainPager = new PagerLayout(context);
            mainPager.setId(R.id.mainPager);
            mainPager.setClipChildren(false);
            mainPager.setClipToPadding(false);
            flexRoot.addView(mainPager, new ConstraintLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT));

            glassWrapper.addView(flexRoot);
            return glassWrapper;
        }

        public static ConstraintLayout buildPlayerContent(Context context, Variant variant) {
            ConstraintLayout root = new ConstraintLayout(context);
            root.setId(R.id.playerContent);
            root.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            root.setClipChildren(false);
            root.setClipToPadding(false);
            if (variant.isMini) {
                root.setPadding(0, 0, 0, 0);
            }

            // Playing Now Header (Row with "Playing Now" title and Fullscreen icon)
            android.widget.RelativeLayout playingNowHeader = new android.widget.RelativeLayout(context);
            playingNowHeader.setId(R.id.playingNowHeader);
            ConstraintLayout.LayoutParams headerLp = new ConstraintLayout.LayoutParams(
                    ConstraintLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            playingNowHeader.setLayoutParams(headerLp);
            playingNowHeader.setGravity(android.view.Gravity.CENTER_VERTICAL);
            playingNowHeader.setVisibility(View.GONE);

            TextView headerTitle = new TextView(context);
            headerTitle.setId(R.id.playingNowHeaderTitle);
            headerTitle.setText("Playing Now");
            headerTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 20f);
            headerTitle.setTypeface(headerTitle.getTypeface(), android.graphics.Typeface.BOLD);
            headerTitle.setTextColor(resolveAttrColor(context, com.google.android.material.R.attr.colorOnSurface, 0xFFFFFFFF));
            android.widget.RelativeLayout.LayoutParams htLp = new android.widget.RelativeLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            htLp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_START);
            htLp.addRule(android.widget.RelativeLayout.CENTER_VERTICAL);
            headerTitle.setLayoutParams(htLp);
            playingNowHeader.addView(headerTitle);

            IconButton btnFullscreen = new IconButton(context);
            btnFullscreen.setId(R.id.btnFullscreenExpand);
            btnFullscreen.setImageDrawable(androidx.appcompat.content.res.AppCompatResources.getDrawable(context, R.drawable.xoeris_fullscreen));
            android.widget.RelativeLayout.LayoutParams fsLp = new android.widget.RelativeLayout.LayoutParams(
                    dpToPx(context, 40), dpToPx(context, 40));
            fsLp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_END);
            fsLp.addRule(android.widget.RelativeLayout.CENTER_VERTICAL);
            btnFullscreen.setLayoutParams(fsLp);
            playingNowHeader.addView(btnFullscreen);

            root.addView(playingNowHeader);

            // Album Art Container
            BlurView albumArtContainer = new BlurView(context);
            albumArtContainer.setId(R.id.albumArtContainer);
            ConstraintLayout.LayoutParams artContainerLp = new ConstraintLayout.LayoutParams(
                    dpToPx(context, 54), dpToPx(context, 54));
            artContainerLp.leftMargin = dpToPx(context, 16);
            artContainerLp.setMarginStart(dpToPx(context, 16));
            artContainerLp.topMargin = dpToPx(context, 16);
            albumArtContainer.setLayoutParams(artContainerLp);
            albumArtContainer.setCornerRadius(dpToPx(context, 14));
            albumArtContainer.setSkipBlur(true);
            albumArtContainer.setBlurType(BlurLayout.BlurType.NONE);
            albumArtContainer.setClipToOutline(true);
            albumArtContainer.setElevation(dpToPx(context, 4));
            albumArtContainer.setTransitionName("mini_art_morph");

            PictureView albumArt = new PictureView(context);
            albumArt.setId(R.id.albumArt);
            albumArt.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            albumArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
            albumArt.setBackgroundColor(resolveAttrColor(context,
                    com.google.android.material.R.attr.colorSurfaceVariant, 0xFF303036));
            albumArt.setImageResource(R.drawable.xoeris_music_note);
            albumArt.setTransitionName("mini_art_image_morph");
            albumArtContainer.addView(albumArt);
            root.addView(albumArtContainer);

            // Track Title
            TextView trackTitle = new TextView(context);
            trackTitle.setId(R.id.trackTitle);
            ConstraintLayout.LayoutParams titleLp = new ConstraintLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT);
            titleLp.leftMargin = dpToPx(context, 16);
            titleLp.setMarginStart(dpToPx(context, 16));
            titleLp.rightMargin = dpToPx(context, 16);
            titleLp.setMarginEnd(dpToPx(context, 16));
            trackTitle.setLayoutParams(titleLp);
            trackTitle.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
            trackTitle.setSingleLine(true);
            trackTitle.setText(R.string.no_track_playing);
            trackTitle.setTextColor(resolveAttrColor(context, com.google.android.material.R.attr.colorOnSurface, 0xFF000000));
            trackTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f);
            trackTitle.setTypeface(trackTitle.getTypeface(), android.graphics.Typeface.BOLD);
            trackTitle.setTransitionName("mini_title_morph");
            root.addView(trackTitle);

            // Artist Name
            TextView artistName = new TextView(context);
            artistName.setId(R.id.artistName);
            ConstraintLayout.LayoutParams artistLp = new ConstraintLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT);
            artistLp.leftMargin = dpToPx(context, 16);
            artistLp.setMarginStart(dpToPx(context, 16));
            artistLp.rightMargin = dpToPx(context, 16);
            artistLp.setMarginEnd(dpToPx(context, 16));
            artistName.setLayoutParams(artistLp);
            artistName.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
            artistName.setSingleLine(true);
            artistName.setText(R.string.unknown_artist);
            artistName.setTextColor(resolveAttrColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF666666));
            artistName.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f);
            artistName.setTransitionName("mini_artist_morph");
            root.addView(artistName);

            // Current Time Text
            TextView currentTimeText = new TextView(context);
            currentTimeText.setId(R.id.currentTimeText);
            ConstraintLayout.LayoutParams timeLp = new ConstraintLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            timeLp.rightMargin = dpToPx(context, 8);
            timeLp.setMarginEnd(dpToPx(context, 8));
            currentTimeText.setLayoutParams(timeLp);
            currentTimeText.setText("0:00");
            currentTimeText.setTextColor(resolveAttrColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF666666));
            currentTimeText.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 10f);
            currentTimeText.setVisibility(View.GONE);
            root.addView(currentTimeText);

            // Control Container
            android.widget.LinearLayout controlContainer = new android.widget.LinearLayout(context);
            controlContainer.setId(R.id.controlContainer);
            ConstraintLayout.LayoutParams controlLp = new ConstraintLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            controlLp.topMargin = dpToPx(context, 16);
            controlContainer.setLayoutParams(controlLp);
            controlContainer.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            controlContainer.setGravity(android.view.Gravity.CENTER_VERTICAL);
            controlContainer.setVisibility(View.VISIBLE);

            int selectableBg = resolveAttrResourceId(context, androidx.appcompat.R.attr.selectableItemBackgroundBorderless, 0);
            int primaryColor = resolveAttrColor(context, androidx.appcompat.R.attr.colorPrimary, 0xFFFFFFFF);
            if (primaryColor == 0) primaryColor = 0xFFFFFFFF;

            // Shuffle Button
            // The transport icons use exactly the same box sizes, scale type and
            // gaps as FullscreenPlayerView, so both views lay the row out
            // identically. The morph can then travel the icons unchanged instead
            // of resizing and re-spacing them one by one, which made the play
            // button grow faster than its neighbours and read as the icons
            // drifting around each other.
            // The collapsed bar drops the gaps again (see applyTransportGaps).
            IconButton shuffleBtn = new IconButton(context);
            shuffleBtn.setId(R.id.shuffleButton);
            shuffleBtn.setLayoutParams(new ViewGroup.LayoutParams(dpToPx(context, 30), dpToPx(context, 30)));
            shuffleBtn.setVisibility(View.GONE);
            if (selectableBg != 0) shuffleBtn.setBackgroundResource(selectableBg);
            shuffleBtn.setScaleType(ImageView.ScaleType.FIT_CENTER);
            shuffleBtn.setImageDrawable(androidx.appcompat.content.res.AppCompatResources.getDrawable(context, R.drawable.xoeris_shuffle));
            controlContainer.addView(shuffleBtn);

            // Previous Button
            androidx.appcompat.widget.AppCompatImageView prevBtn = new androidx.appcompat.widget.AppCompatImageView(context);
            prevBtn.setId(R.id.previousButton);
            android.widget.LinearLayout.LayoutParams prevLp = new android.widget.LinearLayout.LayoutParams(dpToPx(context, 35), dpToPx(context, 35));
            prevBtn.setLayoutParams(prevLp);
            if (selectableBg != 0) prevBtn.setBackgroundResource(selectableBg);
            prevBtn.setScaleType(ImageView.ScaleType.FIT_CENTER);
            prevBtn.setImageResource(R.drawable.xoeris_skip_previous);
            prevBtn.setColorFilter(primaryColor);
            controlContainer.addView(prevBtn);

            // Play/Pause Button
            androidx.appcompat.widget.AppCompatImageView playPauseBtn = new androidx.appcompat.widget.AppCompatImageView(context);
            playPauseBtn.setId(R.id.playPauseButton);
            android.widget.LinearLayout.LayoutParams playLp = new android.widget.LinearLayout.LayoutParams(dpToPx(context, 44), dpToPx(context, 44));
            playPauseBtn.setLayoutParams(playLp);
            if (selectableBg != 0) playPauseBtn.setBackgroundResource(selectableBg);
            playPauseBtn.setScaleType(ImageView.ScaleType.FIT_CENTER);
            playPauseBtn.setImageResource(R.drawable.xoeris_play);
            playPauseBtn.setColorFilter(primaryColor);
            controlContainer.addView(playPauseBtn);

            // Next Button
            androidx.appcompat.widget.AppCompatImageView nextBtn = new androidx.appcompat.widget.AppCompatImageView(context);
            nextBtn.setId(R.id.nextButton);
            android.widget.LinearLayout.LayoutParams nextLp = new android.widget.LinearLayout.LayoutParams(dpToPx(context, 35), dpToPx(context, 35));
            nextBtn.setLayoutParams(nextLp);
            if (selectableBg != 0) nextBtn.setBackgroundResource(selectableBg);
            nextBtn.setScaleType(ImageView.ScaleType.FIT_CENTER);
            nextBtn.setImageResource(R.drawable.xoeris_skip_next);
            nextBtn.setColorFilter(primaryColor);
            controlContainer.addView(nextBtn);

            // Repeat Button
            IconButton repeatBtn = new IconButton(context);
            repeatBtn.setId(R.id.repeatButton);
            repeatBtn.setLayoutParams(new ViewGroup.LayoutParams(dpToPx(context, 30), dpToPx(context, 30)));
            repeatBtn.setVisibility(View.GONE);
            if (selectableBg != 0) repeatBtn.setBackgroundResource(selectableBg);
            repeatBtn.setScaleType(ImageView.ScaleType.FIT_CENTER);
            repeatBtn.setImageDrawable(androidx.appcompat.content.res.AppCompatResources.getDrawable(context, R.drawable.xoeris_repeat));
            controlContainer.addView(repeatBtn);

            root.addView(controlContainer);

            // Total Time Text
            TextView totalTimeText = new TextView(context);
            totalTimeText.setId(R.id.totalTimeText);
            ConstraintLayout.LayoutParams totalTimeLp = new ConstraintLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (variant.isMini) {
                totalTimeLp.leftMargin = dpToPx(context, 8);
                totalTimeLp.setMarginStart(dpToPx(context, 8));
            }
            totalTimeText.setLayoutParams(totalTimeLp);
            totalTimeText.setText("0:00");
            totalTimeText.setTextColor(resolveAttrColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF666666));
            totalTimeText.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 10f);
            totalTimeText.setVisibility(View.GONE);
            root.addView(totalTimeText);

            // Linear Track Bar
            LinearProgressBar trackBar = new LinearProgressBar(context);
            trackBar.setId(R.id.linearTrackBar);
            ConstraintLayout.LayoutParams barLp = new ConstraintLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT);
            barLp.topMargin = dpToPx(context, 20);
            barLp.leftMargin = dpToPx(context, 16);
            barLp.setMarginStart(dpToPx(context, 16));
            barLp.rightMargin = dpToPx(context, 16);
            barLp.setMarginEnd(dpToPx(context, 16));
            barLp.bottomMargin = dpToPx(context, variant.isMini ? 20 : 24);
            trackBar.setLayoutParams(barLp);
            trackBar.setVisibility(View.VISIBLE);
            trackBar.setProgressStyle(2);
            trackBar.setProgressHeight(dpToPx(context, 10));
            trackBar.setBarHeight(dpToPx(context, 3));
            trackBar.setShowIndicator(!variant.isMini);
            trackBar.setLabel(variant.isMini ? "" : "Now Playing");
            trackBar.setLabelAlignWithIndicator(true);
            trackBar.setProgressColor(ContextCompat.getColor(context, R.color.xoeris_primary));
            trackBar.setTrackColor(resolveAttrColor(context, com.google.android.material.R.attr.colorSurfaceVariant, 0xFFE0E0E0));
            trackBar.setIndicatorColor(ContextCompat.getColor(context, R.color.xoeris_primary));
            trackBar.setProgress(0);
            trackBar.setMax(100);
            root.addView(trackBar);

            return root;
        }

        public static View buildQueuePage(Context context) {
            ConstraintLayout root = new ConstraintLayout(context);
            root.setId(R.id.queuePage);
            root.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            android.widget.LinearLayout queueHeader = new android.widget.LinearLayout(context);
            queueHeader.setId(R.id.queueHeader);
            queueHeader.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            queueHeader.setPadding(dpToPx(context, 24), dpToPx(context, 24), dpToPx(context, 72), dpToPx(context, 24));
            ConstraintLayout.LayoutParams headerLp = new ConstraintLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            headerLp.topToTop = ConstraintSet.PARENT_ID;
            headerLp.startToStart = ConstraintSet.PARENT_ID;
            headerLp.endToEnd = ConstraintSet.PARENT_ID;
            queueHeader.setLayoutParams(headerLp);

            TextView queueTitle = new TextView(context);
            queueTitle.setId(R.id.queueTitle);
            android.widget.LinearLayout.LayoutParams titleLp = new android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f);
            queueTitle.setLayoutParams(titleLp);
            queueTitle.setText("Playing Queue");
            queueTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 20f);
            queueTitle.setTypeface(queueTitle.getTypeface(), android.graphics.Typeface.BOLD);
            queueTitle.setTextColor(resolveAttrColor(context, com.google.android.material.R.attr.colorOnSurface, 0xFFFFFFFF));
            queueHeader.addView(queueTitle);

            TextView queueStatus = new TextView(context);
            queueStatus.setId(R.id.queueStatus);
            queueStatus.setLayoutParams(new android.widget.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            queueStatus.setText("0 tracks");
            queueStatus.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f);
            queueStatus.setAlpha(0.7f);
            queueStatus.setTextColor(resolveAttrColor(context, com.google.android.material.R.attr.colorOnSurface, 0xFFFFFFFF));
            queueHeader.addView(queueStatus);

            root.addView(queueHeader);

            IconButton btnFullscreen = new IconButton(context);
            btnFullscreen.setId(R.id.btnFullscreenLyrics);
            ConstraintLayout.LayoutParams fsLp = new ConstraintLayout.LayoutParams(
                    dpToPx(context, 44), dpToPx(context, 44));
            fsLp.topToTop = ConstraintSet.PARENT_ID;
            fsLp.endToEnd = ConstraintSet.PARENT_ID;
            fsLp.rightMargin = dpToPx(context, 16);
            fsLp.topMargin = dpToPx(context, 16);
            btnFullscreen.setLayoutParams(fsLp);
            btnFullscreen.setImageDrawable(androidx.appcompat.content.res.AppCompatResources.getDrawable(context, R.drawable.xoeris_fullscreen));
            root.addView(btnFullscreen);

            ReflectLayout sineReflect = new ReflectLayout(context);
            sineReflect.setId(R.id.queueSineReflect);
            sineReflect.setOrientation(ReflectLayout.ORIENTATION_VERTICAL);
            ConstraintLayout.LayoutParams sineLp = new ConstraintLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0);
            sineLp.topToBottom = R.id.queueHeader;
            sineLp.bottomToBottom = ConstraintSet.PARENT_ID;
            sineLp.startToStart = ConstraintSet.PARENT_ID;
            sineLp.endToEnd = ConstraintSet.PARENT_ID;
            int marginHorizontal = dpToPx(context, 8);
            sineLp.leftMargin = marginHorizontal;
            sineLp.rightMargin = marginHorizontal;
            sineReflect.setLayoutParams(sineLp);

            OrbitLayout recyclerView = new OrbitLayout(context);
            recyclerView.setId(R.id.queueRecyclerView);
            recyclerView.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            sineReflect.addView(recyclerView);

            root.addView(sineReflect);
            return root;
        }

        public static View buildLyricsPage(Context context) {
            android.widget.FrameLayout root = new android.widget.FrameLayout(context);
            root.setId(R.id.lyricsPageContainer);
            root.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            ReflectLayout sineReflect = new ReflectLayout(context);
            sineReflect.setId(R.id.lyricsSineReflect);
            sineReflect.setOrientation(ReflectLayout.ORIENTATION_VERTICAL);
            sineReflect.setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            int padding = dpToPx(context, 32);
            LyricsView lyricsView = new LyricsView(context);
            lyricsView.setId(R.id.lyricsView);
            lyricsView.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            lyricsView.setPadding(padding, dpToPx(context, 24), padding, dpToPx(context, 48));
            sineReflect.addView(lyricsView);

            root.addView(sineReflect);

            IconButton btnSync = new IconButton(context);
            btnSync.setId(R.id.btnSyncLyrics);
            android.widget.FrameLayout.LayoutParams btnLp = new android.widget.FrameLayout.LayoutParams(
                    dpToPx(context, 48), dpToPx(context, 48));
            btnLp.gravity = android.view.Gravity.BOTTOM | android.view.Gravity.END;
            btnLp.rightMargin = dpToPx(context, 24);
            btnLp.bottomMargin = dpToPx(context, 24);
            btnSync.setLayoutParams(btnLp);
            btnSync.setImageDrawable(androidx.appcompat.content.res.AppCompatResources.getDrawable(context, R.drawable.xoeris_lyrics));
            btnSync.setVisibility(View.GONE);
            root.addView(btnSync);

            IconButton btnFullscreen = new IconButton(context);
            btnFullscreen.setId(R.id.btnFullscreenLyrics);
            android.widget.FrameLayout.LayoutParams fsLp = new android.widget.FrameLayout.LayoutParams(
                    dpToPx(context, 44), dpToPx(context, 44));
            fsLp.gravity = android.view.Gravity.TOP | android.view.Gravity.END;
            fsLp.rightMargin = dpToPx(context, 16);
            fsLp.topMargin = dpToPx(context, 16);
            btnFullscreen.setLayoutParams(fsLp);
            btnFullscreen.setImageDrawable(androidx.appcompat.content.res.AppCompatResources.getDrawable(context, R.drawable.xoeris_fullscreen));
            root.addView(btnFullscreen);

            return root;
        }

        public static View buildBioPage(Context context) {
            android.widget.FrameLayout root = new android.widget.FrameLayout(context);
            root.setId(R.id.bioPageLayout);
            root.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            PagerLayout bioPager = new PagerLayout(context);
            bioPager.setId(R.id.bioPager);
            bioPager.setOrientation(PagerLayout.ORIENTATION_HORIZONTAL);
            bioPager.setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            root.addView(bioPager);

            IconButton btnFullscreen = new IconButton(context);
            btnFullscreen.setId(R.id.btnFullscreenLyrics);
            android.widget.FrameLayout.LayoutParams fsLp = new android.widget.FrameLayout.LayoutParams(
                    dpToPx(context, 44), dpToPx(context, 44));
            fsLp.gravity = android.view.Gravity.TOP | android.view.Gravity.END;
            fsLp.rightMargin = dpToPx(context, 16);
            fsLp.topMargin = dpToPx(context, 16);
            btnFullscreen.setLayoutParams(fsLp);
            btnFullscreen.setImageDrawable(androidx.appcompat.content.res.AppCompatResources.getDrawable(context, R.drawable.xoeris_fullscreen));
            root.addView(btnFullscreen);

            return root;
        }

        public static ConstraintLayout buildExpandContent(Context context) {
            ConstraintLayout root = new ConstraintLayout(context);
            root.setId(R.id.playerContent);
            root.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            // Playing Now Header (Row with "Playing Now" title and Fullscreen icon)
            android.widget.RelativeLayout playingNowHeader = new android.widget.RelativeLayout(context);
            playingNowHeader.setId(R.id.playingNowHeader);
            ConstraintLayout.LayoutParams headerLp = new ConstraintLayout.LayoutParams(
                    ConstraintLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            playingNowHeader.setLayoutParams(headerLp);
            playingNowHeader.setGravity(android.view.Gravity.CENTER_VERTICAL);

            TextView headerTitle = new TextView(context);
            headerTitle.setId(R.id.playingNowHeaderTitle);
            headerTitle.setText("Playing Now");
            headerTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 20f);
            headerTitle.setTypeface(headerTitle.getTypeface(), android.graphics.Typeface.BOLD);
            headerTitle.setTextColor(resolveAttrColor(context, com.google.android.material.R.attr.colorOnSurface, 0xFFFFFFFF));
            android.widget.RelativeLayout.LayoutParams htLp = new android.widget.RelativeLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            htLp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_START);
            htLp.addRule(android.widget.RelativeLayout.CENTER_VERTICAL);
            headerTitle.setLayoutParams(htLp);
            playingNowHeader.addView(headerTitle);

            IconButton btnFullscreen = new IconButton(context);
            btnFullscreen.setId(R.id.btnFullscreenExpand);
            btnFullscreen.setImageDrawable(androidx.appcompat.content.res.AppCompatResources.getDrawable(context, R.drawable.xoeris_fullscreen));
            android.widget.RelativeLayout.LayoutParams fsLp = new android.widget.RelativeLayout.LayoutParams(
                    dpToPx(context, 40), dpToPx(context, 40));
            fsLp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_END);
            fsLp.addRule(android.widget.RelativeLayout.CENTER_VERTICAL);
            btnFullscreen.setLayoutParams(fsLp);
            playingNowHeader.addView(btnFullscreen);

            root.addView(playingNowHeader);

            // Album Art Container
            BlurView albumArtContainer = new BlurView(context);
            albumArtContainer.setId(R.id.albumArtContainer);
            ConstraintLayout.LayoutParams artLp = new ConstraintLayout.LayoutParams(0, 0);
            artLp.topMargin = dpToPx(context, 16);
            albumArtContainer.setLayoutParams(artLp);
            albumArtContainer.setCornerRadius(dpToPx(context, 48));
            albumArtContainer.setBlurRadius(25.0f);
            albumArtContainer.setTransitionName("mini_art_morph");

            PictureView albumArt = new PictureView(context);
            albumArt.setId(R.id.albumArt);
            albumArt.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            albumArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
            albumArt.setBackgroundColor(resolveAttrColor(context,
                    com.google.android.material.R.attr.colorSurfaceVariant, 0xFF303036));
            albumArt.setImageResource(R.drawable.xoeris_music_note);
            albumArt.setTransitionName("mini_art_image_morph");
            albumArtContainer.addView(albumArt);
            root.addView(albumArtContainer);

            // Track Title
            TextView trackTitle = new TextView(context);
            trackTitle.setId(R.id.trackTitle);
            ConstraintLayout.LayoutParams titleLp = new ConstraintLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT);
            titleLp.topMargin = dpToPx(context, 24);
            titleLp.leftMargin = dpToPx(context, 32);
            titleLp.setMarginStart(dpToPx(context, 32));
            titleLp.rightMargin = dpToPx(context, 32);
            titleLp.setMarginEnd(dpToPx(context, 32));
            trackTitle.setLayoutParams(titleLp);
            trackTitle.setGravity(android.view.Gravity.CENTER);
            trackTitle.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
            trackTitle.setText(R.string.no_track_playing);
            trackTitle.setTextColor(resolveAttrColor(context, com.google.android.material.R.attr.colorOnSurface, 0xFF000000));
            trackTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 32f);
            trackTitle.setTypeface(trackTitle.getTypeface(), android.graphics.Typeface.BOLD);
            trackTitle.setTransitionName("mini_title_morph");
            root.addView(trackTitle);

            // Artist Name
            TextView artistName = new TextView(context);
            artistName.setId(R.id.artistName);
            ConstraintLayout.LayoutParams artistLp = new ConstraintLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT);
            artistLp.topMargin = dpToPx(context, 8);
            artistLp.leftMargin = dpToPx(context, 32);
            artistLp.setMarginStart(dpToPx(context, 32));
            artistLp.rightMargin = dpToPx(context, 32);
            artistLp.setMarginEnd(dpToPx(context, 32));
            artistName.setLayoutParams(artistLp);
            artistName.setGravity(android.view.Gravity.CENTER);
            artistName.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
            artistName.setText(R.string.unknown_artist);
            artistName.setTextColor(resolveAttrColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF666666));
            artistName.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 22f);
            artistName.setTransitionName("mini_artist_morph");
            root.addView(artistName);

            // Controls
            xime.ui.layout.LinearLayout controlContainer = new xime.ui.layout.LinearLayout(context);
            controlContainer.setId(R.id.controlContainer);
            ConstraintLayout.LayoutParams controlLp = new ConstraintLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            controlLp.topMargin = dpToPx(context, 32);
            controlContainer.setLayoutParams(controlLp);
            controlContainer.setOrientation(xime.ui.layout.LinearLayout.HORIZONTAL);
            controlContainer.setGravity(android.view.Gravity.CENTER);

            int selectableBg = resolveAttrResourceId(context, androidx.appcompat.R.attr.selectableItemBackgroundBorderless, 0);
            int primaryColor = resolveAttrColor(context, androidx.appcompat.R.attr.colorPrimary, 0xFFD81B60);

            IconButton shuffleBtn = new IconButton(context);
            shuffleBtn.setId(R.id.shuffleButton);
            shuffleBtn.setLayoutParams(new xime.ui.layout.LinearLayout.LayoutParams(dpToPx(context, 50), dpToPx(context, 50)));
            if (selectableBg != 0) shuffleBtn.setBackgroundResource(selectableBg);
            shuffleBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            shuffleBtn.setImageDrawable(androidx.appcompat.content.res.AppCompatResources.getDrawable(context, R.drawable.xoeris_shuffle));
            controlContainer.addView(shuffleBtn);

            IconButton prevBtn = new IconButton(context);
            prevBtn.setId(R.id.previousButton);
            xime.ui.layout.LinearLayout.LayoutParams prevLp = new xime.ui.layout.LinearLayout.LayoutParams(dpToPx(context, 50), dpToPx(context, 50));
            prevLp.leftMargin = dpToPx(context, 16);
            prevLp.setMarginStart(dpToPx(context, 16));
            prevBtn.setLayoutParams(prevLp);
            if (selectableBg != 0) prevBtn.setBackgroundResource(selectableBg);
            prevBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            prevBtn.setImageDrawable(androidx.appcompat.content.res.AppCompatResources.getDrawable(context, R.drawable.xoeris_skip_previous));
            androidx.core.widget.ImageViewCompat.setImageTintList(prevBtn, android.content.res.ColorStateList.valueOf(primaryColor));
            controlContainer.addView(prevBtn);

            IconButton playPauseBtn = new IconButton(context);
            playPauseBtn.setId(R.id.playPauseButton);
            xime.ui.layout.LinearLayout.LayoutParams playLp = new xime.ui.layout.LinearLayout.LayoutParams(dpToPx(context, 50), dpToPx(context, 50));
            playLp.leftMargin = dpToPx(context, 16);
            playLp.rightMargin = dpToPx(context, 16);
            playLp.setMarginStart(dpToPx(context, 16));
            playLp.setMarginEnd(dpToPx(context, 16));
            playPauseBtn.setLayoutParams(playLp);
            if (selectableBg != 0) playPauseBtn.setBackgroundResource(selectableBg);
            playPauseBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            playPauseBtn.setImageDrawable(androidx.appcompat.content.res.AppCompatResources.getDrawable(context, R.drawable.xoeris_play));
            androidx.core.widget.ImageViewCompat.setImageTintList(playPauseBtn, android.content.res.ColorStateList.valueOf(primaryColor));
            controlContainer.addView(playPauseBtn);

            IconButton nextBtn = new IconButton(context);
            nextBtn.setId(R.id.nextButton);
            xime.ui.layout.LinearLayout.LayoutParams nextLp = new xime.ui.layout.LinearLayout.LayoutParams(dpToPx(context, 50), dpToPx(context, 50));
            nextLp.rightMargin = dpToPx(context, 16);
            nextLp.setMarginEnd(dpToPx(context, 16));
            nextBtn.setLayoutParams(nextLp);
            if (selectableBg != 0) nextBtn.setBackgroundResource(selectableBg);
            nextBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            nextBtn.setImageDrawable(androidx.appcompat.content.res.AppCompatResources.getDrawable(context, R.drawable.xoeris_skip_next));
            androidx.core.widget.ImageViewCompat.setImageTintList(nextBtn, android.content.res.ColorStateList.valueOf(primaryColor));
            controlContainer.addView(nextBtn);

            IconButton repeatBtn = new IconButton(context);
            repeatBtn.setId(R.id.repeatButton);
            repeatBtn.setLayoutParams(new xime.ui.layout.LinearLayout.LayoutParams(dpToPx(context, 50), dpToPx(context, 50)));
            if (selectableBg != 0) repeatBtn.setBackgroundResource(selectableBg);
            repeatBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            repeatBtn.setImageDrawable(androidx.appcompat.content.res.AppCompatResources.getDrawable(context, R.drawable.xoeris_repeat));
            controlContainer.addView(repeatBtn);

            root.addView(controlContainer);

            // Progress Bar
            LinearProgressBar trackBar = new LinearProgressBar(context);
            trackBar.setId(R.id.linearTrackBar);
            ConstraintLayout.LayoutParams barLp = new ConstraintLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT);
            barLp.topMargin = dpToPx(context, 24);
            barLp.leftMargin = dpToPx(context, 24);
            barLp.setMarginStart(dpToPx(context, 24));
            barLp.rightMargin = dpToPx(context, 24);
            barLp.setMarginEnd(dpToPx(context, 24));
            trackBar.setLayoutParams(barLp);
            trackBar.setVisibility(View.VISIBLE);
            trackBar.setProgressStyle(2);
            trackBar.setProgressHeight(dpToPx(context, 14));
            trackBar.setBarHeight(dpToPx(context, 4));
            trackBar.setShowIndicator(true);
            trackBar.setLabel("Now Playing");
            trackBar.setLabelAlignWithIndicator(true);
            trackBar.setProgressColor(ContextCompat.getColor(context, R.color.xoeris_primary));
            trackBar.setTrackColor(resolveAttrColor(context, com.google.android.material.R.attr.colorSurfaceVariant, 0xFFE0E0E0));
            trackBar.setIndicatorColor(ContextCompat.getColor(context, R.color.xoeris_primary));
            trackBar.setProgress(0);
            trackBar.setMax(100);
            root.addView(trackBar);

            // Time Container
            xime.ui.layout.LinearLayout timeContainer = new xime.ui.layout.LinearLayout(context);
            timeContainer.setId(R.id.timeContainer);
            ConstraintLayout.LayoutParams timeLp = new ConstraintLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT);
            timeLp.topMargin = dpToPx(context, 4);
            timeLp.bottomMargin = dpToPx(context, 16);
            timeLp.leftMargin = dpToPx(context, 24);
            timeLp.setMarginStart(dpToPx(context, 24));
            timeLp.rightMargin = dpToPx(context, 24);
            timeLp.setMarginEnd(dpToPx(context, 24));
            timeContainer.setLayoutParams(timeLp);
            timeContainer.setOrientation(xime.ui.layout.LinearLayout.HORIZONTAL);
            timeContainer.setGravity(android.view.Gravity.CENTER);

            TextView currentTimeText = new TextView(context);
            currentTimeText.setId(R.id.currentTimeText);
            currentTimeText.setLayoutParams(new xime.ui.layout.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            currentTimeText.setText("0:00");
            currentTimeText.setTextColor(resolveAttrColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF666666));
            currentTimeText.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f);
            currentTimeText.setVisibility(View.VISIBLE);
            timeContainer.addView(currentTimeText);

            GapView gapView = new GapView(context);
            xime.ui.layout.LinearLayout.LayoutParams spaceLp = new xime.ui.layout.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, 0);
            spaceLp.weight = 1.0f;
            gapView.setLayoutParams(spaceLp);
            timeContainer.addView(gapView);

            TextView totalTimeText = new TextView(context);
            totalTimeText.setId(R.id.totalTimeText);
            totalTimeText.setLayoutParams(new xime.ui.layout.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            totalTimeText.setText("0:00");
            totalTimeText.setTextColor(resolveAttrColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF666666));
            totalTimeText.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f);
            totalTimeText.setVisibility(View.VISIBLE);
            timeContainer.addView(totalTimeText);

            root.addView(timeContainer);

            return root;
        }
    }

    private static class ConstraintSets {

        private static int dpToPx(Context context, float dp) {
            return Math.round(dp * context.getResources().getDisplayMetrics().density);
        }

        public static ConstraintSet buildWidgetSet() {
            ConstraintSet set = new ConstraintSet();
            
            set.connect(R.id.animatedGradientBackground, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START);
            set.connect(R.id.animatedGradientBackground, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END);
            set.connect(R.id.animatedGradientBackground, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP);
            set.connect(R.id.animatedGradientBackground, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM);
            set.constrainWidth(R.id.animatedGradientBackground, ConstraintSet.MATCH_CONSTRAINT);
            set.constrainHeight(R.id.animatedGradientBackground, ConstraintSet.MATCH_CONSTRAINT);

            set.connect(R.id.spectrumBackground, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START);
            set.connect(R.id.spectrumBackground, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END);
            set.connect(R.id.spectrumBackground, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP);
            set.connect(R.id.spectrumBackground, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM);
            set.constrainWidth(R.id.spectrumBackground, ConstraintSet.MATCH_CONSTRAINT);
            set.constrainHeight(R.id.spectrumBackground, ConstraintSet.MATCH_CONSTRAINT);

            set.connect(R.id.mainPager, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START);
            set.connect(R.id.mainPager, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END);
            set.connect(R.id.mainPager, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP);
            set.connect(R.id.mainPager, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM);
            set.constrainWidth(R.id.mainPager, ConstraintSet.MATCH_CONSTRAINT);
            set.constrainHeight(R.id.mainPager, ConstraintSet.MATCH_CONSTRAINT);

            return set;
        }

        public static ConstraintSet buildCompactSet(Context context, LayoutFactory.Variant variant) {
            ConstraintSet set = new ConstraintSet();

            int margin16 = dpToPx(context, 16);
            int margin8 = dpToPx(context, 8);

            set.connect(R.id.albumArtContainer, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START, margin16);
            set.connect(R.id.albumArtContainer, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP, margin16);
            set.constrainWidth(R.id.albumArtContainer, dpToPx(context, 54));
            set.constrainHeight(R.id.albumArtContainer, dpToPx(context, 54));

            // Control Container positioned to the right of the text elements
            set.connect(R.id.controlContainer, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END, margin16);
            set.connect(R.id.controlContainer, ConstraintSet.TOP, R.id.albumArtContainer, ConstraintSet.TOP);
            set.connect(R.id.controlContainer, ConstraintSet.BOTTOM, R.id.albumArtContainer, ConstraintSet.BOTTOM);
            set.constrainWidth(R.id.controlContainer, ConstraintSet.WRAP_CONTENT);
            set.constrainHeight(R.id.controlContainer, ConstraintSet.WRAP_CONTENT);

            // The expanded card uses the fullscreen icon sizes so the morph can
            // travel the icons unchanged. The collapsed bar keeps the smaller
            // icons so it stays compact.
            set.constrainWidth(R.id.shuffleButton, dpToPx(context, 30));
            set.constrainHeight(R.id.shuffleButton, dpToPx(context, 30));
            set.constrainWidth(R.id.previousButton, dpToPx(context, 27));
            set.constrainHeight(R.id.previousButton, dpToPx(context, 27));
            set.constrainWidth(R.id.playPauseButton, dpToPx(context, 27));
            set.constrainHeight(R.id.playPauseButton, dpToPx(context, 27));
            set.constrainWidth(R.id.nextButton, dpToPx(context, 27));
            set.constrainHeight(R.id.nextButton, dpToPx(context, 27));
            set.constrainWidth(R.id.repeatButton, dpToPx(context, 30));
            set.constrainHeight(R.id.repeatButton, dpToPx(context, 30));

            // Track Title (Between albumArtContainer and controlContainer)
            set.connect(R.id.trackTitle, ConstraintSet.START, R.id.albumArtContainer, ConstraintSet.END, margin16);
            set.connect(R.id.trackTitle, ConstraintSet.END, R.id.controlContainer, ConstraintSet.START, margin8);
            set.connect(R.id.trackTitle, ConstraintSet.TOP, R.id.albumArtContainer, ConstraintSet.TOP);
            set.connect(R.id.trackTitle, ConstraintSet.BOTTOM, R.id.artistName, ConstraintSet.TOP);
            set.setVerticalChainStyle(R.id.trackTitle, ConstraintSet.CHAIN_PACKED);
            set.constrainWidth(R.id.trackTitle, ConstraintSet.MATCH_CONSTRAINT);

            // Artist Name (Between albumArtContainer and controlContainer)
            set.connect(R.id.artistName, ConstraintSet.START, R.id.albumArtContainer, ConstraintSet.END, margin16);
            set.connect(R.id.artistName, ConstraintSet.END, R.id.controlContainer, ConstraintSet.START, margin8);
            set.connect(R.id.artistName, ConstraintSet.TOP, R.id.trackTitle, ConstraintSet.BOTTOM);
            set.connect(R.id.artistName, ConstraintSet.BOTTOM, R.id.albumArtContainer, ConstraintSet.BOTTOM);
            set.constrainWidth(R.id.artistName, ConstraintSet.MATCH_CONSTRAINT);

            // Linear Track Bar
            set.connect(R.id.linearTrackBar, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START, margin16);
            set.connect(R.id.linearTrackBar, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END, margin16);
            set.connect(R.id.linearTrackBar, ConstraintSet.TOP, R.id.albumArtContainer, ConstraintSet.BOTTOM, dpToPx(context, 20));
            set.connect(R.id.linearTrackBar, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM, dpToPx(context, 20));
            set.constrainWidth(R.id.linearTrackBar, ConstraintSet.MATCH_CONSTRAINT);

            return set;
        }

        public static ConstraintSet buildExpandSet(Context context) {
            ConstraintSet set = new ConstraintSet();

            int margin24 = dpToPx(context, 24);
            int margin16 = dpToPx(context, 16);
            int margin8 = dpToPx(context, 8);
            int margin6 = dpToPx(context, 6);

            // Playing Now Header (Row with title and fullscreen icon)
            set.connect(R.id.playingNowHeader, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START, margin24);
            set.connect(R.id.playingNowHeader, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END, margin24);
            set.connect(R.id.playingNowHeader, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP, margin24);
            set.constrainWidth(R.id.playingNowHeader, ConstraintSet.MATCH_CONSTRAINT);
            set.constrainHeight(R.id.playingNowHeader, ConstraintSet.WRAP_CONTENT);

            // Album Art Container (large rounded square filling top area)
            set.connect(R.id.albumArtContainer, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START, margin24);
            set.connect(R.id.albumArtContainer, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END, margin24);
            set.connect(R.id.albumArtContainer, ConstraintSet.TOP, R.id.playingNowHeader, ConstraintSet.BOTTOM, margin16);
            set.connect(R.id.albumArtContainer, ConstraintSet.BOTTOM, R.id.trackTitle, ConstraintSet.TOP, margin24);
            set.constrainWidth(R.id.albumArtContainer, ConstraintSet.MATCH_CONSTRAINT);
            set.constrainHeight(R.id.albumArtContainer, 0);
            set.setDimensionRatio(R.id.albumArtContainer, "1:1");

            // Track Title (Centered under album art, matching FullscreenPlayerView Page 0)
            set.connect(R.id.trackTitle, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START, margin24);
            set.connect(R.id.trackTitle, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END, margin24);
            set.connect(R.id.trackTitle, ConstraintSet.TOP, R.id.albumArtContainer, ConstraintSet.BOTTOM, margin24);
            set.connect(R.id.trackTitle, ConstraintSet.BOTTOM, R.id.artistName, ConstraintSet.TOP, margin8);
            set.setHorizontalBias(R.id.trackTitle, 0.5f);
            set.setVerticalChainStyle(R.id.trackTitle, ConstraintSet.CHAIN_SPREAD);
            set.constrainWidth(R.id.trackTitle, ConstraintSet.MATCH_CONSTRAINT);
            set.constrainHeight(R.id.trackTitle, ConstraintSet.WRAP_CONTENT);

            // Artist Name (Centered under track title, above progress bar)
            set.connect(R.id.artistName, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START, margin24);
            set.connect(R.id.artistName, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END, margin24);
            set.connect(R.id.artistName, ConstraintSet.TOP, R.id.trackTitle, ConstraintSet.BOTTOM, margin8);
            set.connect(R.id.artistName, ConstraintSet.BOTTOM, R.id.linearTrackBar, ConstraintSet.TOP, margin24);
            set.setHorizontalBias(R.id.artistName, 0.5f);
            set.constrainWidth(R.id.artistName, ConstraintSet.MATCH_CONSTRAINT);
            set.constrainHeight(R.id.artistName, ConstraintSet.WRAP_CONTENT);

            // Linear Track Bar (Below artist name, above time row, matching FullscreenPlayerView Page 0)
            set.connect(R.id.linearTrackBar, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START, margin24);
            set.connect(R.id.linearTrackBar, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END, margin24);
            set.connect(R.id.linearTrackBar, ConstraintSet.BOTTOM, R.id.currentTimeText, ConstraintSet.TOP, margin6);
            set.constrainWidth(R.id.linearTrackBar, ConstraintSet.MATCH_CONSTRAINT);
            set.constrainHeight(R.id.linearTrackBar, ConstraintSet.WRAP_CONTENT);

            // Current Time Text (Left edge below progress bar, above controls)
            set.connect(R.id.currentTimeText, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START, margin24);
            set.connect(R.id.currentTimeText, ConstraintSet.BOTTOM, R.id.controlContainer, ConstraintSet.TOP, margin16);
            set.constrainWidth(R.id.currentTimeText, ConstraintSet.WRAP_CONTENT);
            set.constrainHeight(R.id.currentTimeText, ConstraintSet.WRAP_CONTENT);

            // Total Time Text (Right edge below progress bar, aligned with currentTimeText)
            set.connect(R.id.totalTimeText, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END, margin24);
            set.connect(R.id.totalTimeText, ConstraintSet.TOP, R.id.currentTimeText, ConstraintSet.TOP);
            set.connect(R.id.totalTimeText, ConstraintSet.BOTTOM, R.id.currentTimeText, ConstraintSet.BOTTOM);
            set.constrainWidth(R.id.totalTimeText, ConstraintSet.WRAP_CONTENT);
            set.constrainHeight(R.id.totalTimeText, ConstraintSet.WRAP_CONTENT);

            // Control Container (Centered horizontally at the bottom, matching FullscreenPlayerView Page 0)
            set.connect(R.id.controlContainer, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START);
            set.connect(R.id.controlContainer, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END);
            set.connect(R.id.controlContainer, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM, margin24);
            set.constrainWidth(R.id.controlContainer, ConstraintSet.WRAP_CONTENT);
            set.constrainHeight(R.id.controlContainer, ConstraintSet.WRAP_CONTENT);

            // The expanded card uses the same icon sizes as FullscreenPlayerView so
            // both views draw the transport icons identically and the morph can
            // travel the icons without resizing them.
            set.constrainWidth(R.id.shuffleButton, dpToPx(context, 30));
            set.constrainHeight(R.id.shuffleButton, dpToPx(context, 30));
            set.constrainWidth(R.id.previousButton, dpToPx(context, 35));
            set.constrainHeight(R.id.previousButton, dpToPx(context, 35));
            set.constrainWidth(R.id.playPauseButton, dpToPx(context, 44));
            set.constrainHeight(R.id.playPauseButton, dpToPx(context, 44));
            set.constrainWidth(R.id.nextButton, dpToPx(context, 35));
            set.constrainHeight(R.id.nextButton, dpToPx(context, 35));
            set.constrainWidth(R.id.repeatButton, dpToPx(context, 30));
            set.constrainHeight(R.id.repeatButton, dpToPx(context, 30));

            return set;
        }

        private static int margin4To8(Context context) {
            return dpToPx(context, 4);
        }
    }

    // Immersive player implementation kept alongside the other MediaPlayerView states.
    public static class FullscreenPlayerView extends Layout {

        private static final String TAG_MORPH = "MorphDismiss";
        private static final boolean DEBUG_MORPH = false;

        /** The glass panel the background sits on, over the app. */
        private BlurLayout glassBackground;
        private AnimatedGradientLayout animatedGradientBackground;
        private SpectrumLayout spectrumBackground;
        private PagerLayout mainPager;
        private HeaderMenu headerMenu;
        private IconButton btnHeaderBack;
        private IconButton btnHeaderRotate;
        private IconButton btnHeaderExit;
        private boolean isLandscapeMode = false;
        private int savedRequestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;

        // Player content views (Page 0)
        private BlurView albumArtContainer;
        private FrameLayout fullscreenVideoLayer;
        private PictureView albumArt;
        private TextView trackTitle;
        private TextView trackArtist;
        private LinearProgressBar progressBar;
        private android.widget.LinearLayout timeContainer;
        private TextView currentTimeText;
        private TextView totalTimeText;
        private android.widget.LinearLayout controlContainer;
        private IconButton playPauseButton;
        private IconButton nextButton;
        private IconButton previousButton;
        private IconButton shuffleButton;
        private IconButton repeatButton;

        // Queue page views (Page 1)
        private OrbitLayout queueRecyclerView;
        private TextView queueStatusText;

        // Lyrics page views (Page 2)
        private FlowLayout lyricsPage;
        private LyricsView lyricsView;
        private IconButton btnSyncLyrics;
        private Lyrics currentLyrics = new Lyrics();
        private boolean isLyricsAutoScrollEnabled = true;
        private boolean isUserScrollingLyrics = false;
        private long lastUserScrollTime = 0;
        private static final long SCROLL_RESUME_DELAY = 3000;

        // Bio page views (Page 3)
        private PagerLayout bioPager;

        // Animation & Morph (pre-allocated to avoid per-frame allocations)
        private float currentCornerRadius = 0f;
        private final Rect currentBounds = new Rect();
        private final Rect originPlayerBounds = new Rect();
        private final Rect originArtBounds = new Rect();
        private final Rect prevTargetRect = new Rect();
        private final int[] tmpDecorLoc = new int[2];
        private final int[] tmpPlayerLoc = new int[2];
        private final int[] tmpViewLoc = new int[2];
        private final int[] tmpViewLoc2 = new int[2];
        private final float[] tmpButtonBounds = new float[4];
        private final float[] tmpButtonPivot = new float[2];
        private final Target liveTarget = new Target();
        private final FullscreenOrigin fsOrigin = new FullscreenOrigin();
        private ValueAnimator activeDismissAnimator;
        private SpringAnimation activeDismissSpring;
        /**
         * How far the morph has gone: 0 is the player card, 1 is the full screen.
         *
         * <p>It is kept between the two directions so that a request that comes
         * while the card is still moving can carry on from where the card is
         * instead of starting again.
         */
        private float morphProgress = 0f;
        /**
         * Which morph owns the card right now.
         *
         * <p>Every morph takes a number of its own. The one that is running
         * ignores the end of an older one, so a request that takes over is not
         * followed by the old animation tidying up after it.
         */
        private int morphGeneration = 0;
        private GestureDetector swipeDismissGestureDetector;
        private GestureDetector videoTapGestureDetector;
        private float videoDragStartX;
        private float videoDragStartY;
        private boolean isVideoDraggingDismiss = false;
        private boolean isVideoDraggingHorizontal = false;
        private boolean videoTouchOnControl = false;
        private boolean videoTouchMoved = false;
        private boolean videoChromeHidden = false;
        private android.view.VelocityTracker videoDragVelocityTracker;

        // Mirroring & Session
        private MediaPlayerView mirroredPlayerView;
        private PlaybackSession playbackSession;
        private MusicEngine musicEngine;
        private boolean isOpen = false;

        private boolean isLightContrastMode = false;
        private boolean lastShuffleEnabled = false;
        private Queue.RepeatMode lastRepeatMode = Queue.RepeatMode.NONE;

        private final PlaybackSessionListener sessionListener = new PlaybackSessionListener() {
            @Override
            public void onSnapshotUpdated(PlaybackSnapshot snapshot) {
                post(() -> applySnapshot(snapshot));
            }

            @Override
            public void onSessionAvailabilityChanged(boolean available) {
                post(() -> {
                    if (!available && isOpen) {
                        dismiss();
                    }
                });
            }
        };

        private boolean isFilePlayback() {
            return playbackSession instanceof MediaFilePlaybackSession
                    && ((MediaFilePlaybackSession) playbackSession).isActive();
        }

        private boolean isVisualPlayback() {
            return isFilePlayback()
                    && ((MediaFilePlaybackSession) playbackSession).getKind() != MediaFilePlaybackSession.Kind.AUDIO;
        }
        private final Signal.Observer<Metadata> metadataObserver = metadata -> { if (!isFilePlayback()) updateMetadata(metadata); };
        private final Signal.Observer<Music.Progress> progressObserver = progress -> { if (!isFilePlayback()) updateProgress(progress); };
        private final Signal.Observer<Music.PlaybackState> stateObserver = state -> { if (!isFilePlayback()) updateState(state); };
        private final Signal.Observer<Boolean> shuffleObserver = this::updateShuffleState;
        private final Signal.Observer<Queue.RepeatMode> repeatObserver = this::updateRepeatState;
        private final Signal.Observer<Void> queueObserver = v -> updateQueue();

        public FullscreenPlayerView(@NonNull Context context) {
            super(context);
            init(context);
        }

        public FullscreenPlayerView(@NonNull Context context, @Nullable AttributeSet attrs) {
            super(context, attrs);
            init(context);
        }

        public FullscreenPlayerView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
            super(context, attrs, defStyleAttr);
            init(context);
        }

        private void init(Context context) {
            setId(R.id.fullscreenPlayerView);
            setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            setClipChildren(false);
            setClipToPadding(false);

            setBackgroundColor(0xFF000000);

            // Rounded morphing outline provider for iOS-style card corner radius and container bounds
            setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    if (currentBounds.isEmpty()) {
                        outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), Math.max(0f, currentCornerRadius));
                    } else {
                        outline.setRoundRect(
                                currentBounds.left,
                                currentBounds.top,
                                currentBounds.right,
                                currentBounds.bottom,
                                Math.max(0f, currentCornerRadius));
                    }
                }
            });
            setClipToOutline(false);

            // 1. The background is a glass panel over the app, the same as the
            // player card. The app behind shows through, blurred, instead of the
            // screen being painted over in one flat colour.
            glassBackground = new BlurLayout(context);
            glassBackground.setBlurType(BlurLayout.BlurType.GLASS);
            glassBackground.setBlurRadius(18.0f);
            // The panel fills the screen, so it has no edge of its own for the
            // bevel to describe.
            glassBackground.setShowHighlight(false);
            glassBackground.setCornerRadius(0f);
            glassBackground.setTopCornerRadius(0f);
            glassBackground.setBottomCornerRadius(0f);
            glassBackground.setClipToOutline(false);
            addView(glassBackground, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            // 2. Edge-to-edge Animated Gradient Background
            animatedGradientBackground = new AnimatedGradientLayout(context);
            animatedGradientBackground.setId(R.id.fullscreenGradientBackground);
            animatedGradientBackground.setOnPaletteChangeListener((colors, isLight) -> {
                post(() -> applyContrastTheme(isLight));
            });
            glassBackground.addView(animatedGradientBackground, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            // 3. Spectrum Background
            spectrumBackground = new SpectrumLayout(context);
            spectrumBackground.setId(R.id.spectrumBackground);
            spectrumBackground.setAlpha(0.35f);
            glassBackground.addView(spectrumBackground, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            // 3. Pager Layout for mirrored pages (Player, Queue, Lyrics, Bio)
            mainPager = new PagerLayout(context);
            mainPager.setId(R.id.mainPager);
            mainPager.setClipChildren(false);
            mainPager.setClipToPadding(false);
            mainPager.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            // Build Pages
            View playerPage = buildFullscreenPlayerPage(context);
            View queuePage = MediaPlayerView.LayoutFactory.buildQueuePage(context);
            View lyricsPageView = buildFullscreenLyricsPage(context);
            View bioPage = MediaPlayerView.LayoutFactory.buildBioPage(context);

            mainPager.addPage(playerPage, 0);
            mainPager.addPage(queuePage, 1);
            mainPager.addPage(lyricsPageView, 2);
            mainPager.addPage(bioPage, 3);
            fullscreenVideoLayer = new FrameLayout(context);
            fullscreenVideoLayer.setBackgroundColor(android.graphics.Color.BLACK);
            fullscreenVideoLayer.setVisibility(GONE);
            addView(fullscreenVideoLayer, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            mainPager.setCurrentPage(0);
            addView(mainPager);

            // Bind Queue Views
            this.queueRecyclerView = queuePage.findViewById(R.id.queueRecyclerView);
            this.queueStatusText = queuePage.findViewById(R.id.queueStatus);
            View queueTitle = queuePage.findViewById(R.id.queueTitle);
            if (queueTitle != null) {
                queueTitle.setVisibility(GONE);
            }

            // Setup Queue item click listener
            if (this.queueRecyclerView != null) {
                this.queueRecyclerView.setOnItemClickListener(new MediaOrbitAdapter.OnItemClickListener() {
                    @Override
                    public void onItemClick(Metadata metadata, int position) {
                        if (isFilePlayback()) {
                            ((MediaFilePlaybackSession) playbackSession).openAt(position);
                            return;
                        }
                        if (musicEngine != null) {
                            musicEngine.getQueue().jumpTo(position);
                            musicEngine.getMusic().play(metadata);
                        }
                    }
                    @Override
                    public void onItemMoreClick(Metadata metadata, View view) {}
                });
            }

            // Bind Bio Views
            this.bioPager = bioPage.findViewById(R.id.bioPager);

            // Hide child page fullscreen buttons since FullscreenPlayerView has HeaderMenu
            View qBtn = queuePage.findViewById(R.id.btnFullscreenLyrics);
            if (qBtn != null) qBtn.setVisibility(GONE);
            View lBtn = lyricsPageView.findViewById(R.id.btnFullscreenLyrics);
            if (lBtn != null) lBtn.setVisibility(GONE);
            View bBtn = bioPage.findViewById(R.id.btnFullscreenLyrics);
            if (bBtn != null) bBtn.setVisibility(GONE);

            // 4. HeaderMenu (safely below status bar with back on left and exit fullscreen on right)
            headerMenu = new HeaderMenu(context);
            FrameLayout.LayoutParams headerLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            headerLp.gravity = Gravity.TOP;
            headerMenu.setLayoutParams(headerLp);
            headerMenu.setElevation(dpToPx(context, 4));
            headerMenu.setFixedCollapsed(true);
            headerMenu.setItemColor(0xFFFFFFFF);
            // The floating card style, the same one the other screens use, so the
            // header reads as a piece of glass rather than as a band.
            headerMenu.setHeaderStyle(HeaderMenu.STYLE_FLOATING_CARD);

            int headerHeight = headerMenu.getCollapsedHeight();
            // The gap between the header and whatever sits below it. It is the
            // same gap the mini player keeps above the navigation bar, so the
            // fullscreen view is framed the same way at the top as it is at the
            // bottom.
            final int headerGap = dpToPx(context, 16);
            // Adjust page top padding so contents sit comfortably below the HeaderMenu
            playerPage.setPadding(dpToPx(context, 24), headerHeight + headerGap, dpToPx(context, 24), dpToPx(context, 16));
            View qHeader = queuePage.findViewById(R.id.queueHeader);
            if (qHeader != null) {
                qHeader.setPadding(dpToPx(context, 24), headerHeight + headerGap, dpToPx(context, 24), dpToPx(context, 16));
            }
            if (lyricsView != null) {
                lyricsView.setPadding(dpToPx(context, 32), headerHeight + headerGap, dpToPx(context, 32), dpToPx(context, 48));
            }
            View bioLayout = bioPage.findViewById(R.id.bioPageLayout);
            if (bioLayout != null) {
                bioLayout.setPadding(0, headerHeight + headerGap, 0, 0);
            }

            // Left Navigation Icon: Arrow Back / Left
            btnHeaderBack = new IconButton(context);
            btnHeaderBack.setId(R.id.navExitButton);
            btnHeaderBack.setImageResource(R.drawable.xoeris_arrow_back);
            btnHeaderBack.setContentDescription("Back");
            btnHeaderBack.setImageTintList(ColorStateList.valueOf(0xFFFFFFFF));
            btnHeaderBack.setOnClickListener(v -> handleNavigationBack());
            xime.ui.layout.RelativeLayout.LayoutParams backLp = new xime.ui.layout.RelativeLayout.LayoutParams(
                    dpToPx(context, 40), dpToPx(context, 40));
            backLp.addRule(xime.ui.layout.RelativeLayout.ALIGN_PARENT_START);
            backLp.setMarginStart(dpToPx(context, 8));
            headerMenu.addView(btnHeaderBack, backLp);

            // Rotate button: shown only when a landscape video is detected (added before Exit so it sits to its left)
            btnHeaderRotate = new IconButton(context);
            btnHeaderRotate.setId(View.generateViewId());
            btnHeaderRotate.setImageResource(R.drawable.xoeris_screen_rotation);
            btnHeaderRotate.setContentDescription("Rotate to Landscape");
            btnHeaderRotate.setImageTintList(ColorStateList.valueOf(0xFFFFFFFF));
            btnHeaderRotate.setVisibility(GONE);
            btnHeaderRotate.setOnClickListener(v -> toggleLandscapeMode());
            xime.ui.layout.RelativeLayout.LayoutParams rotateLp = new xime.ui.layout.RelativeLayout.LayoutParams(
                    dpToPx(context, 40), dpToPx(context, 40));
            rotateLp.addRule(xime.ui.layout.RelativeLayout.ALIGN_PARENT_END);
            rotateLp.setMarginEnd(dpToPx(context, 4));
            headerMenu.addView(btnHeaderRotate, rotateLp);

            // Right Navigation Icon: Exit Fullscreen
            btnHeaderExit = new IconButton(context);
            btnHeaderExit.setId(View.generateViewId());
            btnHeaderExit.setImageResource(R.drawable.xoeris_fullscreen_exit);
            btnHeaderExit.setContentDescription("Exit Fullscreen");
            btnHeaderExit.setImageTintList(ColorStateList.valueOf(0xFFFFFFFF));
            btnHeaderExit.setOnClickListener(v -> dismiss());
            xime.ui.layout.RelativeLayout.LayoutParams exitLp = new xime.ui.layout.RelativeLayout.LayoutParams(
                    dpToPx(context, 40), dpToPx(context, 40));
            exitLp.addRule(xime.ui.layout.RelativeLayout.ALIGN_PARENT_END);
            exitLp.setMarginEnd(dpToPx(context, 8));
            headerMenu.addView(btnHeaderExit, exitLp);

            // Set initial header title
            updateHeaderTitleForPage(0);
            addView(headerMenu);
            addSpeedButton(context);

            setupListeners();
            setupSwipeToDismiss();
        }

        private View buildFullscreenPlayerPage(Context context) {
            ConstraintLayout root = new ConstraintLayout(context);
            root.setClipChildren(false);
            root.setClipToPadding(false);
            root.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            int padH = dpToPx(context, 28);
            root.setPadding(padH, dpToPx(context, 16), padH, dpToPx(context, 20));

            // Album Art Container (Responsive width up to 310dp, 1:1 aspect ratio)
            albumArtContainer = new BlurView(context);
            albumArtContainer.setId(R.id.albumArtContainer);
            ConstraintLayout.LayoutParams artLp = new ConstraintLayout.LayoutParams(0, 0);
            artLp.dimensionRatio = "1:1";
            artLp.matchConstraintMaxWidth = dpToPx(context, 310);
            artLp.topToTop = ConstraintSet.PARENT_ID;
            artLp.bottomToTop = R.id.trackTitle;
            artLp.startToStart = ConstraintSet.PARENT_ID;
            artLp.endToEnd = ConstraintSet.PARENT_ID;
            artLp.verticalChainStyle = ConstraintLayout.LayoutParams.CHAIN_PACKED;
            artLp.verticalBias = 0.40f;
            albumArtContainer.setLayoutParams(artLp);
            albumArtContainer.setCornerRadius(dpToPx(context, 24));
            albumArtContainer.setBlurRadius(12.0f);

            albumArt = new PictureView(context);
            albumArt.setId(R.id.albumArt);
            albumArt.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            albumArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
            albumArt.setBackgroundColor(LayoutFactory.resolveAttrColor(context,
                    com.google.android.material.R.attr.colorSurfaceVariant, 0xFF303036));
            albumArt.setImageResource(R.drawable.xoeris_music_note);
            albumArtContainer.addView(albumArt);
            root.addView(albumArtContainer);

            // Track Title (Modern typography, bold, centered)
            trackTitle = new TextView(context);
            trackTitle.setId(R.id.trackTitle);
            ConstraintLayout.LayoutParams titleLp = new ConstraintLayout.LayoutParams(
                    ConstraintLayout.LayoutParams.MATCH_PARENT, ConstraintLayout.LayoutParams.WRAP_CONTENT);
            titleLp.topToBottom = R.id.albumArtContainer;
            titleLp.bottomToTop = R.id.artistName;
            titleLp.startToStart = ConstraintSet.PARENT_ID;
            titleLp.endToEnd = ConstraintSet.PARENT_ID;
            titleLp.topMargin = dpToPx(context, 32);
            trackTitle.setLayoutParams(titleLp);
            trackTitle.setText(R.string.no_track_playing);
            trackTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f);
            trackTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            trackTitle.setGravity(Gravity.CENTER);
            trackTitle.setTextColor(0xFFFFFFFF);
            trackTitle.setSingleLine(true);
            trackTitle.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
            root.addView(trackTitle);

            // Track Artist
            trackArtist = new TextView(context);
            trackArtist.setId(R.id.artistName);
            ConstraintLayout.LayoutParams artistLp = new ConstraintLayout.LayoutParams(
                    ConstraintLayout.LayoutParams.MATCH_PARENT, ConstraintLayout.LayoutParams.WRAP_CONTENT);
            artistLp.topToBottom = R.id.trackTitle;
            artistLp.bottomToTop = R.id.linearTrackBar;
            artistLp.startToStart = ConstraintSet.PARENT_ID;
            artistLp.endToEnd = ConstraintSet.PARENT_ID;
            artistLp.topMargin = dpToPx(context, 8);
            trackArtist.setLayoutParams(artistLp);
            trackArtist.setText(R.string.unknown_artist);
            trackArtist.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
            trackArtist.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            trackArtist.setGravity(Gravity.CENTER);
            trackArtist.setTextColor(0xB3FFFFFF);
            trackArtist.setSingleLine(true);
            trackArtist.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
            root.addView(trackArtist);

            // Progress Bar
            progressBar = new LinearProgressBar(context);
            progressBar.setId(R.id.linearTrackBar);
            ConstraintLayout.LayoutParams barLp = new ConstraintLayout.LayoutParams(
                    ConstraintLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            barLp.topToBottom = R.id.artistName;
            barLp.bottomToTop = R.id.timeContainer;
            barLp.startToStart = ConstraintSet.PARENT_ID;
            barLp.endToEnd = ConstraintSet.PARENT_ID;
            barLp.topMargin = dpToPx(context, 28);
            progressBar.setLayoutParams(barLp);
            progressBar.setProgressStyle(2);
            progressBar.setProgressHeight(dpToPx(context, 10));
            progressBar.setBarHeight(dpToPx(context, 4));
            progressBar.setShowIndicator(true);
            progressBar.setProgressColor(ContextCompat.getColor(context, R.color.xoeris_primary));
            progressBar.setTrackColor(0x33FFFFFF);
            progressBar.setIndicatorColor(ContextCompat.getColor(context, R.color.xoeris_primary));
            progressBar.setProgress(0);
            progressBar.setMax(100);
            root.addView(progressBar);

            // Time Container
            timeContainer = new android.widget.LinearLayout(context);
            timeContainer.setId(R.id.timeContainer);
            timeContainer.setClipChildren(false);
            timeContainer.setClipToPadding(false);
            ConstraintLayout.LayoutParams timeLp = new ConstraintLayout.LayoutParams(
                    ConstraintLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            timeLp.topToBottom = R.id.linearTrackBar;
            timeLp.bottomToTop = R.id.controlContainer;
            timeLp.startToStart = ConstraintSet.PARENT_ID;
            timeLp.endToEnd = ConstraintSet.PARENT_ID;
            timeLp.topMargin = dpToPx(context, 6);
            timeContainer.setLayoutParams(timeLp);
            timeContainer.setOrientation(android.widget.LinearLayout.HORIZONTAL);

            currentTimeText = new TextView(context);
            currentTimeText.setId(R.id.currentTimeText);
            android.widget.LinearLayout.LayoutParams curLp = new android.widget.LinearLayout.LayoutParams(0, -2, 1f);
            currentTimeText.setLayoutParams(curLp);
            currentTimeText.setText("0:00");
            currentTimeText.setTextColor(0x99FFFFFF);
            currentTimeText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            timeContainer.addView(currentTimeText);

            totalTimeText = new TextView(context);
            totalTimeText.setId(R.id.totalTimeText);
            android.widget.LinearLayout.LayoutParams totLp = new android.widget.LinearLayout.LayoutParams(-2, -2);
            totalTimeText.setLayoutParams(totLp);
            totalTimeText.setText("0:00");
            totalTimeText.setTextColor(0x99FFFFFF);
            totalTimeText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            timeContainer.addView(totalTimeText);
            root.addView(timeContainer);

            // Controls Container
            controlContainer = new android.widget.LinearLayout(context);
            controlContainer.setId(R.id.controlContainer);
            controlContainer.setClipChildren(false);
            controlContainer.setClipToPadding(false);
            ConstraintLayout.LayoutParams ctrlLp = new ConstraintLayout.LayoutParams(
                    ConstraintLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ctrlLp.topToBottom = R.id.timeContainer;
            ctrlLp.bottomToBottom = ConstraintSet.PARENT_ID;
            ctrlLp.startToStart = ConstraintSet.PARENT_ID;
            ctrlLp.endToEnd = ConstraintSet.PARENT_ID;
            ctrlLp.topMargin = dpToPx(context, 16);
            controlContainer.setLayoutParams(ctrlLp);
            controlContainer.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            controlContainer.setGravity(Gravity.CENTER);

            shuffleButton = new IconButton(context);
            shuffleButton.setId(R.id.shuffleButton);
            shuffleButton.setLayoutParams(new ViewGroup.LayoutParams(dpToPx(context, 30), dpToPx(context, 30)));
            shuffleButton.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            shuffleButton.setImageDrawable(AppCompatResources.getDrawable(context, R.drawable.xoeris_shuffle));
            controlContainer.addView(shuffleButton);

            controlContainer.addView(new View(context), new android.widget.LinearLayout.LayoutParams(dpToPx(context, 10), 1));

            previousButton = new IconButton(context);
            previousButton.setId(R.id.previousButton);
            previousButton.setLayoutParams(new ViewGroup.LayoutParams(dpToPx(context, 35), dpToPx(context, 35)));
            previousButton.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            previousButton.setImageDrawable(AppCompatResources.getDrawable(context, R.drawable.xoeris_skip_previous));
            controlContainer.addView(previousButton);

            controlContainer.addView(new View(context), new android.widget.LinearLayout.LayoutParams(dpToPx(context, 10), 1));

            playPauseButton = new IconButton(context);
            playPauseButton.setId(R.id.playPauseButton);
            playPauseButton.setLayoutParams(new ViewGroup.LayoutParams(dpToPx(context, 44), dpToPx(context, 44)));
            playPauseButton.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            playPauseButton.setImageDrawable(AppCompatResources.getDrawable(context, R.drawable.xoeris_play));
            controlContainer.addView(playPauseButton);

            controlContainer.addView(new View(context), new android.widget.LinearLayout.LayoutParams(dpToPx(context, 10), 1));

            nextButton = new IconButton(context);
            nextButton.setId(R.id.nextButton);
            nextButton.setLayoutParams(new ViewGroup.LayoutParams(dpToPx(context, 35), dpToPx(context, 35)));
            nextButton.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            nextButton.setImageDrawable(AppCompatResources.getDrawable(context, R.drawable.xoeris_skip_next));
            controlContainer.addView(nextButton);

            controlContainer.addView(new View(context), new android.widget.LinearLayout.LayoutParams(dpToPx(context, 10), 1));

            repeatButton = new IconButton(context);
            repeatButton.setId(R.id.repeatButton);
            repeatButton.setLayoutParams(new ViewGroup.LayoutParams(dpToPx(context, 30), dpToPx(context, 30)));
            repeatButton.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            repeatButton.setImageDrawable(AppCompatResources.getDrawable(context, R.drawable.xoeris_repeat));
            controlContainer.addView(repeatButton);

            root.addView(controlContainer);
            return root;
        }

        private View buildFullscreenLyricsPage(Context context) {
            FrameLayout root = new FrameLayout(context);
            root.setId(R.id.lyricsPageContainer);
            root.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            lyricsView = new LyricsView(context);
            lyricsView.setId(R.id.fullscreenLyricsView);
            lyricsView.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            lyricsView.setClipToPadding(false);
            int padH = dpToPx(context, 32);
            int padTop = headerMenu != null ? (headerMenu.getCollapsedHeight() + dpToPx(context, 16)) : dpToPx(context, 72);
            lyricsView.setPadding(padH, padTop, padH, dpToPx(context, 48));
            root.addView(lyricsView);

            btnSyncLyrics = new IconButton(context);
            btnSyncLyrics.setId(R.id.btnSyncLyrics);
            FrameLayout.LayoutParams btnLp = new FrameLayout.LayoutParams(
                    dpToPx(context, 48), dpToPx(context, 48));
            btnLp.gravity = Gravity.BOTTOM | Gravity.END;
            btnLp.rightMargin = dpToPx(context, 24);
            btnLp.bottomMargin = dpToPx(context, 32);
            btnSyncLyrics.setLayoutParams(btnLp);
            btnSyncLyrics.setImageDrawable(AppCompatResources.getDrawable(context, R.drawable.xoeris_lyrics));
            btnSyncLyrics.setVisibility(GONE);
            btnSyncLyrics.setOnClickListener(v -> {
                isUserScrollingLyrics = false;
                btnSyncLyrics.setVisibility(GONE);
                if (lyricsView != null) {
                    lyricsView.resumeAutoScrollAfterMorph();
                }
                if (playbackSession != null) {
                    applySnapshot(playbackSession.getSnapshot());
                } else if (musicEngine != null) {
                    updateProgress(musicEngine.getMusic().getProgressSignal().getLastEvent());
                }
            });
            root.addView(btnSyncLyrics);

            return root;
        }

        private void setupListeners() {
            if (playPauseButton != null) {
                playPauseButton.setOnClickListener(v -> {
                    if (playbackSession != null) {
                        PlaybackSnapshot snap = playbackSession.getSnapshot();
                        if (snap != null && snap.isPlaying) playbackSession.pause();
                        else playbackSession.play();
                    } else if (musicEngine != null) {
                        musicEngine.togglePlayback();
                    }
                });
            }

            if (nextButton != null) {
                nextButton.setOnClickListener(v -> {
                    if (mirroredPlayerView != null && mirroredPlayerView.hasMediaSwipeNavigateListener()) {
                        mirroredPlayerView.dispatchMediaSwipeNavigate(1);
                    } else if (playbackSession != null) {
                        playbackSession.next();
                    } else if (musicEngine != null) {
                        musicEngine.playNext();
                    }
                });
            }

            if (previousButton != null) {
                previousButton.setOnClickListener(v -> {
                    if (mirroredPlayerView != null && mirroredPlayerView.hasMediaSwipeNavigateListener()) {
                        mirroredPlayerView.dispatchMediaSwipeNavigate(-1);
                    } else if (playbackSession != null) {
                        playbackSession.previous();
                    } else if (musicEngine != null) {
                        musicEngine.playPrevious();
                    }
                });
            }

            if (shuffleButton != null) {
                shuffleButton.setOnClickListener(v -> {
                    if (isFilePlayback()) ((MediaFilePlaybackSession) playbackSession).toggleShuffle();
                    else if (musicEngine != null) musicEngine.toggleShuffle();
                });
            }

            if (repeatButton != null) {
                repeatButton.setOnClickListener(v -> {
                    if (isFilePlayback()) ((MediaFilePlaybackSession) playbackSession).cycleRepeatMode();
                    else if (musicEngine != null) musicEngine.cycleRepeatMode();
                });
            }

            if (progressBar != null) {
                progressBar.setOnSeekBarChangeListener(new LinearProgressBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(LinearProgressBar bar, int progress, boolean fromUser) {
                        if (fromUser) {
                            if (playbackSession != null && playbackSession.supportsSeek()) {
                                playbackSession.seekTo(progress);
                            } else if (musicEngine != null) {
                                musicEngine.getMusic().seekTo(progress);
                            }
                        }
                    }
                    @Override public void onStartTrackingTouch(LinearProgressBar bar) {}
                    @Override public void onStopTrackingTouch(LinearProgressBar bar) {}
                });
            }

            if (lyricsView != null) {
                lyricsView.setOnWordClickListener((line, wordIndex, targetTimeMs) -> {
                    if (targetTimeMs >= 0) {
                        if (playbackSession != null && playbackSession.supportsSeek()) {
                            playbackSession.seekTo(targetTimeMs);
                        } else if (musicEngine != null) {
                            musicEngine.getMusic().seekTo(targetTimeMs);
                        }
                    }
                });
                lyricsView.addOnScrollListener(new androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
                    @Override
                    public void onScrollStateChanged(@NonNull androidx.recyclerview.widget.RecyclerView recyclerView, int newState) {
                        if (newState == androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_DRAGGING) {
                            isUserScrollingLyrics = true;
                            lastUserScrollTime = System.currentTimeMillis();
                            if (btnSyncLyrics != null) btnSyncLyrics.setVisibility(VISIBLE);
                        }
                    }
                });
            }

            if (mainPager != null) {
                mainPager.setOnPageChangeListener(this::updateHeaderTitleForPage);
            }
        }

        private void handleNavigationBack() {
            if (mainPager != null && mainPager.getCurrentPage() > 0) {
                mainPager.setCurrentPage(0);
            } else {
                dismiss();
            }
        }

        private static final float[] VIDEO_SPEEDS = {0.25f, 0.5f, 0.75f, 1f};
        private static final String[] VIDEO_SPEED_LABELS = {"0.25x", "0.50x", "0.75x", "1.00x"};
        private static final int[] VIDEO_SPEED_ICONS = {R.drawable.xoeris_speed_0_25, R.drawable.xoeris_speed_0_50,
                R.drawable.xoeris_speed_0_75, R.drawable.xoeris_speed_1_00};
        /** Round button at the right of the header, for video only: press and hold for the speed menu. */
        private xime.ui.menu.SideHeaderMenu speedButton;
        private int headerPage;

        private void addSpeedButton(Context context) {
            speedButton = new xime.ui.menu.SideHeaderMenu(context);
            speedButton.setImageResource(VIDEO_SPEED_ICONS[VIDEO_SPEED_ICONS.length - 1]);
            speedButton.getIconView().setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
            speedButton.getIconView().setImageTintList(ColorStateList.valueOf(0xFFFFFFFF));
            speedButton.setContentDescription("Playback speed");
            speedButton.setBlurRootView(this);
            // Layout's own params: it would drop the gravity and margins of any other kind.
            xime.ui.layout.Layout.LayoutParams params = new xime.ui.layout.Layout.LayoutParams(
                    dpToPx(context, 56), dpToPx(context, 56), Gravity.TOP | Gravity.END);
            int statusId = context.getResources().getIdentifier("status_bar_height", "dimen", "android");
            params.topMargin = statusId > 0 ? context.getResources().getDimensionPixelSize(statusId) : 0;
            params.setMarginEnd(dpToPx(context, 16));
            speedButton.setElevation(dpToPx(context, 4));
            speedButton.setVisibility(GONE);
            addView(speedButton, params);

            // A plain tap (and a screen reader) gets the same choices as a list.
            speedButton.setOnClickListener(v -> {
                xime.ui.menu.BlurPopupMenu list = new xime.ui.menu.BlurPopupMenu(getContext(), v);
                int current = currentSpeedIndex();
                for (int i = 0; i < VIDEO_SPEEDS.length; i++) {
                    list.getMenu().add(0, i, i, VIDEO_SPEED_LABELS[i]).setCheckable(true).setChecked(i == current);
                }
                list.setOnMenuItemClickListener(item -> {
                    setVideoSpeed(item.getItemId());
                    return true;
                });
                list.show();
            });
            speedButton.setOnTouchListener(new OnTouchListener() {
                private boolean held;
                private final Runnable hold = () -> {
                    held = true;
                    speedButton.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                    headerMenu.showFloatingMenu(VIDEO_SPEED_ICONS, currentSpeedIndex(),
                            FullscreenPlayerView.this::setVideoSpeed);
                };

                @Override
                public boolean onTouch(View view, MotionEvent event) {
                    switch (event.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            held = false;
                            view.getParent().requestDisallowInterceptTouchEvent(true);
                            view.postDelayed(hold, 400);
                            return true;
                        case MotionEvent.ACTION_MOVE:
                            if (held) headerMenu.updateFloatingMenuTouch(event.getRawX(), event.getRawY());
                            return true;
                        case MotionEvent.ACTION_UP:
                        case MotionEvent.ACTION_CANCEL:
                            view.removeCallbacks(hold);
                            boolean cancelled = event.getActionMasked() == MotionEvent.ACTION_CANCEL;
                            if (held) {
                                if (cancelled) {
                                    // The middle of the menu means "no change".
                                    View screen = view.getRootView();
                                    headerMenu.updateFloatingMenuTouch(screen.getWidth() / 2f, screen.getHeight() / 2f);
                                }
                                headerMenu.finishFloatingMenuTouch();
                            } else if (!cancelled) {
                                view.performClick();
                            }
                            return true;
                        default:
                            return false;
                    }
                }
            });
        }

        private int currentSpeedIndex() {
            float speed = playbackSession != null && playbackSession.getSnapshot() != null
                    ? playbackSession.getSnapshot().playbackSpeed : 1f;
            int nearest = VIDEO_SPEEDS.length - 1;
            for (int i = 0; i < VIDEO_SPEEDS.length; i++) {
                if (Math.abs(VIDEO_SPEEDS[i] - speed) < Math.abs(VIDEO_SPEEDS[nearest] - speed)) nearest = i;
            }
            return nearest;
        }

        private void setVideoSpeed(int index) {
            if (index < 0 || index >= VIDEO_SPEEDS.length || !isFilePlayback()) return;
            ((MediaFilePlaybackSession) playbackSession).setSpeed(VIDEO_SPEEDS[index]);
            speedButton.setImageResource(VIDEO_SPEED_ICONS[index]);
            speedButton.setContentDescription("Playback speed " + VIDEO_SPEED_LABELS[index]);
            android.widget.Toast.makeText(getContext(), "Speed " + VIDEO_SPEED_LABELS[index],
                    android.widget.Toast.LENGTH_SHORT).show();
        }

        /** Shown over video while the controls are; the header makes room for it. */
        private void updateSpeedButton() {
            if (speedButton == null || headerMenu == null) return;
            boolean show = headerPage == 0 && isVisualPlayback() && !videoChromeHidden;
            boolean room = headerPage == 0 && isVisualPlayback();
            speedButton.setVisibility(show ? VISIBLE : GONE);
            if (show) speedButton.setImageResource(VIDEO_SPEED_ICONS[currentSpeedIndex()]);
            ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) headerMenu.getLayoutParams();
            int end = room ? dpToPx(getContext(), 64) : 0;
            if (params.getMarginEnd() != end) {
                params.setMarginEnd(end);
                headerMenu.setLayoutParams(params);
            }
        }

        private void updateHeaderTitleForPage(int page) {
            if (headerMenu == null) return;
            headerPage = page;
            updateSpeedButton();
            switch (page) {
                case 1:
                    headerMenu.setTitle("Playing Queue");
                    break;
                case 2:
                    headerMenu.setTitle("Lyrics");
                    break;
                case 3:
                    headerMenu.setTitle("About Artist");
                    break;
                case 0:
                default:
                    if (trackTitle != null && trackTitle.getText() != null && trackTitle.getText().length() > 0) {
                        headerMenu.setTitle(trackTitle.getText());
                    } else {
                        headerMenu.setTitle("Now Playing");
                    }
                    break;
            }
        }

        /**
         * Mirrors this FullscreenPlayerView with an existing MediaPlayerView instance.
         */
        public void mirror(@NonNull MediaPlayerView playerView) {
            this.mirroredPlayerView = playerView;

            // 1. Always bind MusicEngine (supplies queue, shuffle/repeat signals, metadata)
            MusicEngine engine = playerView.getMusicEngine();
            if (engine == null) {
                engine = MusicEngine.getInstance(getContext());
            }
            bindEngine(engine);

            // 2. Bind PlaybackSession if present
            if (playerView.getPlaybackSession() != null) {
                bindSession(playerView.getPlaybackSession());
            }

            // 3. Immediate snapshot sync from playerView's widgets
            if (playerView.getTrackTitleView() != null && trackTitle != null) {
                trackTitle.setText(playerView.getTrackTitleView().getText());
            }
            if (playerView.getTrackArtistView() != null && trackArtist != null) {
                trackArtist.setText(playerView.getTrackArtistView().getText());
            }
            if (playerView.getAlbumArtView() != null && albumArt != null && playerView.getAlbumArtView().getDrawable() != null) {
                albumArt.setImageDrawable(playerView.getAlbumArtView().getDrawable());
            }
            if (playerView.getAnimatedGradientBackground() != null && animatedGradientBackground != null) {
                animatedGradientBackground.setColorsImmediate(playerView.getAnimatedGradientBackground().getCurrentColors());
            }
            if (playerView.getProgressBar() != null && progressBar != null) {
                progressBar.setMax(playerView.getProgressBar().getMax());
                progressBar.setProgress(playerView.getProgressBar().getProgress());
            }
            if (playerView.getCurrentTimeTextView() != null && currentTimeText != null) {
                currentTimeText.setText(playerView.getCurrentTimeTextView().getText());
            }
            if (playerView.getTotalTimeTextView() != null && totalTimeText != null) {
                totalTimeText.setText(playerView.getTotalTimeTextView().getText());
            }

            // 4. Lyrics sync
            if (playerView.getLyricsView() != null && lyricsView != null) {
                if (playerView.getLyricsView().isLoading()) {
                    setLyricsLoading(true);
                } else if (playerView.getCurrentLyrics() != null && !playerView.getCurrentLyrics().getLines().isEmpty()) {
                    setLyrics(playerView.getCurrentLyrics());
                    int activeLine = playerView.getLyricsView().getActiveLineIndex();
                    if (activeLine >= 0) {
                        lyricsView.setActiveLine(activeLine, false);
                        // Line up the playing line with the offset the embedded card
                        // shows it at, so the block of lyrics does not shift when the
                        // morph hands over to the card.
                        lyricsView.scrollToActiveLineInstantMatching(playerView.getLyricsView());
                    }
                } else {
                    setLyricsMessage("No lyrics found");
                }
            }

            // 5. Queue sync
            updateQueue();

            // 6. Bio sync
            if (playerView.getCurrentArtistInfo() != null) {
                applyArtistInfo(playerView.getCurrentArtistInfo());
            }

            // 7. Page sync
            if (playerView.getMainPager() != null && mainPager != null) {
                int targetPage = playerView.getMainPager().getCurrentPage();
                mainPager.setCurrentPageInstant(targetPage);
                updateHeaderTitleForPage(targetPage);
            }

            // 8. Contrast theme sync
            if (playerView.getAnimatedGradientBackground() != null) {
                applyContrastTheme(playerView.getAnimatedGradientBackground().isLightBackground());
            }
        }

        public void bindSession(@Nullable PlaybackSession session) {
            if (this.playbackSession != null) {
                this.playbackSession.removeListener(sessionListener);
                this.playbackSession.detach();
            }
            this.playbackSession = session;
            if (session != null) {
                session.addListener(sessionListener);
                session.attach();
                if (progressBar != null) {
                    progressBar.setEnabled(session.supportsSeek());
                    progressBar.setVisibility(session.supportsSeek() ? VISIBLE : GONE);
                }
                if (nextButton != null) nextButton.setVisibility(session.supportsNextPrevious() ? VISIBLE : GONE);
                if (previousButton != null) previousButton.setVisibility(session.supportsNextPrevious() ? VISIBLE : GONE);
                PlaybackSnapshot snap = session.getSnapshot();
                if (snap != null) applySnapshot(snap);
            }
        }

        public void bindEngine(@Nullable MusicEngine engine) {
            this.musicEngine = engine;
            if (engine != null) {
                engine.getMusic().getMetadataSignal().observe(metadataObserver);
                engine.getMusic().getStateSignal().observe(stateObserver);
                engine.getMusic().getProgressSignal().observe(progressObserver);
                engine.getShuffleSignal().observe(shuffleObserver);
                engine.getRepeatSignal().observe(repeatObserver);
                engine.getQueue().getQueueSignal().observe(queueObserver);

                updateMetadata(engine.getMusic().getCurrentMetadata());
                updateState(engine.getMusic().getCurrentState());
                updateProgress(engine.getMusic().getProgressSignal().getLastEvent());
                updateQueue();
            }
        }

        public void applySnapshot(@Nullable PlaybackSnapshot snapshot) {
            if (snapshot == null) return;
            if (isFilePlayback()) {
                MediaFilePlaybackSession files = (MediaFilePlaybackSession) playbackSession;
                updateShuffleState(files.isShuffleEnabled()); updateRepeatState(files.getRepeatMode());
            }
            boolean playing = snapshot.isPlaying;
            if (playPauseButton != null) {
                playPauseButton.setImageResource(playing ? R.drawable.xoeris_pause : R.drawable.xoeris_play);
            }
            if (spectrumBackground != null) {
                if (playing) spectrumBackground.startAnimation();
                else spectrumBackground.stopAnimation();
            }
            if (animatedGradientBackground != null) {
                animatedGradientBackground.setAnimating(playing);
            }

            if (progressBar != null && !progressBar.isDragging()) {
                progressBar.setMax((int) snapshot.durationMs);
                progressBar.setProgress((int) snapshot.positionMs);
            }
            if (currentTimeText != null) currentTimeText.setText(formatTime(snapshot.positionMs));
            if (totalTimeText != null) totalTimeText.setText(formatTime(snapshot.durationMs));

            if (snapshot.title != null && trackTitle != null) trackTitle.setText(snapshot.title);
            if (snapshot.artist != null && trackArtist != null) trackArtist.setText(snapshot.artist);
            if (snapshot.metadata != null) {
                updateMetadata(snapshot.metadata);
            } else if (snapshot.artwork != null) {
                if (albumArt != null) albumArt.setImageBitmap(snapshot.artwork);
                if (animatedGradientBackground != null) animatedGradientBackground.setArtwork(snapshot.artwork);
            }

            if (lyricsView != null) {
                lyricsView.updateProgress(snapshot.positionMs, currentLyrics);
            }
            if (isUserScrollingLyrics && System.currentTimeMillis() - lastUserScrollTime > SCROLL_RESUME_DELAY) {
                isUserScrollingLyrics = false;
                if (btnSyncLyrics != null) btnSyncLyrics.setVisibility(GONE);
            }
        }

        public void updateMetadata(@Nullable Metadata metadata) {
            if (metadata == null) return;
            if (trackTitle != null) trackTitle.setText(metadata.getTitle());
            if (trackArtist != null) trackArtist.setText(metadata.getArtist());
            if (mainPager != null && mainPager.getCurrentPage() == 0 && headerMenu != null) {
                updateHeaderTitleForPage(0);
            }

            if (albumArt != null) {
                Object artworkSource = metadata.getArtBytes() != null && metadata.getArtBytes().length > 0
                        ? metadata.getArtBytes() : metadata.getArtUri();
                Prism.with(getContext())
                    .load(artworkSource)
                        .apply(new PrismOptions()
                                .placeholder(R.drawable.xoeris_music_note, getContext())
                                .error(R.drawable.xoeris_music_note, getContext())
                                .preferRgb565())
                        .into(albumArt);
            }

            if (animatedGradientBackground != null) {
                animatedGradientBackground.setArtwork(metadata);
            }
        }

        public void updateProgress(@Nullable Music.Progress progress) {
            if (progress == null) return;
            if (progressBar != null && !progressBar.isDragging()) {
                progressBar.setMax((int) progress.duration);
                progressBar.setProgress((int) progress.position);
            }
            if (currentTimeText != null) currentTimeText.setText(formatTime(progress.position));
            if (totalTimeText != null) totalTimeText.setText(formatTime(progress.duration));

            if (lyricsView != null) {
                lyricsView.updateProgress(progress.position, currentLyrics);
            }
            if (isUserScrollingLyrics && System.currentTimeMillis() - lastUserScrollTime > SCROLL_RESUME_DELAY) {
                isUserScrollingLyrics = false;
                if (btnSyncLyrics != null) btnSyncLyrics.setVisibility(GONE);
            }
        }

        public void updateState(@Nullable Music.PlaybackState state) {
            if (state == null) return;
            boolean playing = (state == Music.PlaybackState.PLAYING);
            if (playPauseButton != null) {
                playPauseButton.setImageResource(playing ? R.drawable.xoeris_pause : R.drawable.xoeris_play);
            }
            if (spectrumBackground != null) {
                if (playing) spectrumBackground.startAnimation();
                else spectrumBackground.stopAnimation();
            }
            if (animatedGradientBackground != null) {
                animatedGradientBackground.setAnimating(playing);
            }
        }

        public void updateShuffleState(Boolean enabled) {
            this.lastShuffleEnabled = Boolean.TRUE.equals(enabled);
            if (shuffleButton != null) {
                shuffleButton.setImageDrawable(AppCompatResources.getDrawable(getContext(),
                        this.lastShuffleEnabled ? R.drawable.xoeris_shuffle_on : R.drawable.xoeris_shuffle));
                int activeColor = isLightContrastMode ? 0xFF000000 : ContextCompat.getColor(getContext(), R.color.xoeris_primary);
                int inactiveColor = isLightContrastMode ? 0x66000000 : ContextCompat.getColor(getContext(), R.color.xoeris_text_secondary);
                shuffleButton.setImageTintList(ColorStateList.valueOf(this.lastShuffleEnabled ? activeColor : inactiveColor));
            }
        }

        public void updateRepeatState(Queue.RepeatMode mode) {
            this.lastRepeatMode = mode != null ? mode : Queue.RepeatMode.NONE;
            if (repeatButton != null) {
                int res = R.drawable.xoeris_repeat;
                boolean enabled = this.lastRepeatMode != Queue.RepeatMode.NONE;
                if (this.lastRepeatMode == Queue.RepeatMode.ONE) res = R.drawable.xoeris_repeat_one;
                else if (this.lastRepeatMode == Queue.RepeatMode.ALL) res = R.drawable.xoeris_repeat_all;
                repeatButton.setImageDrawable(AppCompatResources.getDrawable(getContext(), res));
                int activeColor = isLightContrastMode ? 0xFF000000 : ContextCompat.getColor(getContext(), R.color.xoeris_primary);
                int inactiveColor = isLightContrastMode ? 0x66000000 : ContextCompat.getColor(getContext(), R.color.xoeris_text_secondary);
                repeatButton.setImageTintList(ColorStateList.valueOf(enabled ? activeColor : inactiveColor));
            }
        }

        /**
         * Dynamically adjusts foreground text colors, icon tints, headerMenu and progress bar
         * to guarantee WCAG readability whether the album palette is pale/bright or dark.
         */
        public void applyContrastTheme(boolean isLight) {
            this.isLightContrastMode = isLight;

            int primaryTextColor = isLight ? 0xFF1C1C1E : 0xFFFFFFFF;
            int secondaryTextColor = isLight ? 0xFF636366 : 0xB3FFFFFF;
            int controlIconColor = isLight ? 0xFF1C1C1E : 0xFFFFFFFF;
            int trackBarProgressColor = isLight ? 0xFF1C1C1E : ContextCompat.getColor(getContext(), R.color.xoeris_primary);
            int trackBarBgColor = isLight ? 0x33000000 : 0x33FFFFFF;

            // Header Menu & Icons
            if (headerMenu != null) {
                headerMenu.setItemColor(primaryTextColor);
            }
            if (btnHeaderBack != null) {
                btnHeaderBack.setImageTintList(ColorStateList.valueOf(controlIconColor));
            }
            if (btnHeaderExit != null) {
                btnHeaderExit.setImageTintList(ColorStateList.valueOf(controlIconColor));
            }

            // Texts
            if (trackTitle != null) {
                trackTitle.setTextColor(primaryTextColor);
            }
            if (trackArtist != null) {
                trackArtist.setTextColor(secondaryTextColor);
            }
            if (currentTimeText != null) {
                currentTimeText.setTextColor(secondaryTextColor);
            }
            if (totalTimeText != null) {
                totalTimeText.setTextColor(secondaryTextColor);
            }

            // Transport buttons
            if (playPauseButton != null) {
                playPauseButton.setImageTintList(ColorStateList.valueOf(controlIconColor));
            }
            if (previousButton != null) {
                previousButton.setImageTintList(ColorStateList.valueOf(controlIconColor));
            }
            if (nextButton != null) {
                nextButton.setImageTintList(ColorStateList.valueOf(controlIconColor));
            }

            // Shuffle & Repeat
            updateShuffleState(lastShuffleEnabled);
            updateRepeatState(lastRepeatMode);

            // Progress bar
            if (progressBar != null) {
                progressBar.setProgressColor(trackBarProgressColor);
                progressBar.setIndicatorColor(trackBarProgressColor);
                progressBar.setTrackColor(trackBarBgColor);
                progressBar.setIndicatorTextColor(isLight ? 0xFFFFFFFF : 0xFF000000);
            }

            // Lyrics sync button (always white on Lyrics page)
            if (btnSyncLyrics != null) {
                btnSyncLyrics.setImageTintList(ColorStateList.valueOf(0xFFFFFFFF));
            }

            // Queue status text & list items
            if (queueStatusText != null) {
                queueStatusText.setTextColor(secondaryTextColor);
            }
            if (queueRecyclerView != null) {
                int primaryAccent = ContextCompat.getColor(getContext(), R.color.xoeris_primary);
                queueRecyclerView.applyTheme(primaryAccent, 0xFF000000, 0, primaryTextColor);
            }

            // Bio page items
            if (bioPager != null && bioPager.getPageCount() > 0) {
                View bioView = bioPager.getChildAt(0);
                if (bioView != null) {
                    TextView titleView = bioView.findViewById(R.id.artistBioName);
                    if (titleView != null) titleView.setTextColor(primaryTextColor);
                    TextView subtitleView = bioView.findViewById(R.id.artistBioSource);
                    if (subtitleView != null) subtitleView.setTextColor(secondaryTextColor);
                    TextView contentView = bioView.findViewById(R.id.artistBioText);
                    if (contentView != null) contentView.setTextColor(primaryTextColor);
                }
            }
        }

        public void applyArtistInfo(@Nullable MediaPlayerView.ArtistInfo info) {
            if (bioPager == null || info == null) return;
            post(() -> {
                try {
                    if (bioPager == null) return;
                    View bioView = null;
                    if (bioPager.getPageCount() > 0) {
                        bioView = bioPager.getChildAt(0);
                    }
                    if (bioView == null) {
                        bioPager.clearPages();
                        View newView = LayoutInflater.from(getContext()).inflate(R.layout.player_bio_item, bioPager, false);
                        TextView titleView = newView.findViewById(R.id.artistBioName);
                        TextView subtitleView = newView.findViewById(R.id.artistBioSource);
                        TextView contentView = newView.findViewById(R.id.artistBioText);
                        ImageView imageView = newView.findViewById(R.id.artistBioImage);

                        int primaryTextColor = isLightContrastMode ? 0xFF1C1C1E : 0xFFFFFFFF;
                        int secondaryTextColor = isLightContrastMode ? 0xFF636366 : 0xB3FFFFFF;
                        if (titleView != null && trackArtist != null) {
                            titleView.setText(trackArtist.getText());
                            titleView.setTextColor(primaryTextColor);
                        }
                        if (subtitleView != null) {
                            subtitleView.setText("Source: " + info.subtitle);
                            subtitleView.setTextColor(secondaryTextColor);
                        }
                        if (contentView != null) {
                            contentView.setText(info.bio);
                            contentView.setTextColor(primaryTextColor);
                            contentView.setSingleLine(false);
                            contentView.setEllipsize(null);
                            contentView.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
                        }
                        if (imageView != null && info.imageUrl != null && !info.imageUrl.isEmpty()) {
                            Prism.with(getContext()).load(info.imageUrl).into(imageView);
                        }
                        bioPager.addPage(newView);
                    } else {
                        int primaryTextColor = isLightContrastMode ? 0xFF1C1C1E : 0xFFFFFFFF;
                        int secondaryTextColor = isLightContrastMode ? 0xFF636366 : 0xB3FFFFFF;
                        TextView titleView = bioView.findViewById(R.id.artistBioName);
                        TextView subtitleView = bioView.findViewById(R.id.artistBioSource);
                        TextView contentView = bioView.findViewById(R.id.artistBioText);
                        ImageView imageView = bioView.findViewById(R.id.artistBioImage);

                        if (titleView != null && trackArtist != null) {
                            titleView.setText(trackArtist.getText());
                            titleView.setTextColor(primaryTextColor);
                        }
                        if (subtitleView != null) {
                            subtitleView.setText("Source: " + info.subtitle);
                            subtitleView.setTextColor(secondaryTextColor);
                        }
                        if (contentView != null) {
                            contentView.setText(info.bio);
                            contentView.setTextColor(primaryTextColor);
                        }
                        if (imageView != null && info.imageUrl != null && !info.imageUrl.isEmpty()) {
                            Prism.with(getContext()).load(info.imageUrl).into(imageView);
                        }
                    }
                } catch (Exception ignored) {}
            });
        }

        public void updateQueue() {
            if (isFilePlayback()) {
                MediaFilePlaybackSession files = (MediaFilePlaybackSession) playbackSession;
                List<Metadata> items = files.getQueueMetadata();
                if (queueRecyclerView != null) {
                    queueRecyclerView.setMediaItems(items);
                    if (files.getUri() != null) queueRecyclerView.setPlayingId(files.getUri().toString());
                }
                if (queueStatusText != null) queueStatusText.setText(String.format(Locale.getDefault(), "%d media files", items.size()));
                return;
            }
            if (queueRecyclerView == null) return;
            List<Metadata> queueItems = null;
            if (musicEngine != null && musicEngine.getQueue() != null) {
                queueItems = musicEngine.getQueue().getActiveQueue();
            } else if (mirroredPlayerView != null) {
                queueItems = mirroredPlayerView.getQueueItems();
            }
            if (queueItems != null) {
                queueRecyclerView.setMediaItems(queueItems);
                if (queueStatusText != null) {
                    queueStatusText.setText(String.format(Locale.getDefault(), "%d tracks", queueItems.size()));
                }
                Metadata current = null;
                if (musicEngine != null && musicEngine.getMusic() != null) {
                    current = musicEngine.getMusic().getCurrentMetadata();
                }
                if (current == null && mirroredPlayerView != null) {
                    current = mirroredPlayerView.getCurrentMetadata();
                }
                if (current != null) {
                    String id = current.getPath() != null ? current.getPath() : current.getTitle();
                    if (id != null) {
                        queueRecyclerView.setPlayingId(id);
                    }
                }
            }
        }

        public void setLyrics(@Nullable Lyrics lyrics) {
            this.currentLyrics = lyrics != null ? lyrics : new Lyrics();
            isUserScrollingLyrics = false;
            if (btnSyncLyrics != null) btnSyncLyrics.setVisibility(GONE);
            if (lyricsView != null) {
                lyricsView.setLyrics(lyrics);
                lyricsView.scrollToPosition(0);
            }
        }

        public void setLyricsLoading(boolean loading) {
            if (lyricsView != null) {
                isUserScrollingLyrics = false;
                if (btnSyncLyrics != null) btnSyncLyrics.setVisibility(GONE);
                lyricsView.setLoading(loading);
                lyricsView.scrollToPosition(0);
            }
        }

        public void setLyricsMessage(@Nullable String message) {
            if (lyricsView != null) {
                lyricsView.setMessage(message);
            }
        }

        public void show(@NonNull Activity activity) {
            show(activity, mirroredPlayerView);
        }

        public void show(@NonNull Activity activity, @Nullable MediaPlayerView sourcePlayerView) {
            if (isOpen) return;
            this.mirroredPlayerView = sourcePlayerView;
            setVideoChromeHidden(false, false);
            if (fullscreenVideoLayer != null) {
                fullscreenVideoLayer.animate().cancel();
                fullscreenVideoLayer.setTranslationX(0f);
                fullscreenVideoLayer.setAlpha(1f);
            }
            if (sourcePlayerView != null) {
                mirror(sourcePlayerView);
            }

            ViewGroup decorView = (ViewGroup) activity.getWindow().getDecorView();
            if (getParent() != null) {
                ((ViewGroup) getParent()).removeView(this);
            }

            if (sourcePlayerView != null && sourcePlayerView.getAnimatedGradientBackground() != null
                    && animatedGradientBackground != null) {
                animatedGradientBackground.setColorsImmediate(
                        sourcePlayerView.getAnimatedGradientBackground().getCurrentColors());
                animatedGradientBackground.setPhase(
                        sourcePlayerView.getAnimatedGradientBackground().getPhase());
                applyContrastTheme(sourcePlayerView.getAnimatedGradientBackground().isLightBackground());
            }

            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT);
            decorView.addView(this, lp);
            bringToFront();
            setElevation(10000f);
            setTranslationZ(5000f);
            setZ(100000f);

            // The glass panel blurs the app behind it, the same way the player
            // card does. The content of the activity is what is behind, not the
            // whole window, so the mini player is not part of the picture.
            if (this.glassBackground != null) {
                this.glassBackground.setBlurRootView(activity.findViewById(android.R.id.content));
                this.glassBackground.refreshImmediately();
            }

            final boolean sourceCollapsed = sourcePlayerView == null || sourcePlayerView.isProgressCollapsed();
            final float startOverlayRadius = dpToPx(getContext(), 20);

            setClipToOutline(true);
            setAlpha(1f);
            setVisibility(VISIBLE);

            final ViewTreeObserver.OnPreDrawListener[] listenerRef = new ViewTreeObserver.OnPreDrawListener[1];
            listenerRef[0] = new ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    if (getViewTreeObserver().isAlive()) {
                        getViewTreeObserver().removeOnPreDrawListener(listenerRef[0]);
                    }

                    final int endW = getWidth() > 0 ? getWidth() : decorView.getWidth();
                    final int endH = getHeight() > 0 ? getHeight() : decorView.getHeight();

                    int currentPage = mainPager != null ? mainPager.getCurrentPage() : 0;
                    final boolean morphAlbumArt = (currentPage == 0);

                    resetAllMorphTransforms();
                    // Pin any marquee scroll so the text anchors describe what is rendered.
                    freezeMarquees();
                    freezeLyricsAutoScroll();
                    syncQueueScrollOffset();
                    captureFullscreenOrigin(decorView, fsOrigin);
                    resolveTarget(decorView, liveTarget);
                    final Target t = liveTarget;

                    if (animatedGradientBackground != null && sourceCollapsed) {
                        animatedGradientBackground.setVignetteMode(AnimatedGradientLayout.VignetteMode.COLLAPSED);
                    }

                    currentBounds.left = t.x;
                    currentBounds.top = t.y;
                    currentBounds.right = t.x + t.w;
                    currentBounds.bottom = t.y + t.h;
                    currentCornerRadius = startOverlayRadius;
                    invalidateOutline();

                    applyBackgroundMorph(t, endW, endH, 1f);
                    applyHeaderMorph(1f);

                    if (morphAlbumArt) {
                        applyPage0ElementMorph(t, 1f, sourceCollapsed);
                    } else if (mainPager != null) {
                        applySubpageContainerMorph(t, 1f);
                    }

                    if (sourcePlayerView != null) {
                        sourcePlayerView.setVisibility(INVISIBLE);
                        sourcePlayerView.setAlpha(1f);
                    }
                    setMorphLayoutFrozen(true);
                setMorphLayerType(LAYER_TYPE_HARDWARE);

                    // Take over from whatever is moving the card now. The old
                    // animation is cancelled and left to finish nothing: this one
                    // continues from the place the card has reached, so the motion
                    // turns around instead of jumping back to the start.
                    final int generation = ++morphGeneration;
                    if (activeDismissAnimator != null) {
                        activeDismissAnimator.cancel();
                        activeDismissAnimator = null;
                    }
                    if (activeDismissSpring != null) {
                        activeDismissSpring.cancel();
                        activeDismissSpring = null;
                    }

                    ValueAnimator animIn = ValueAnimator.ofFloat(morphProgress, 1f);
                    // The part of the way that is left decides how long the move
                    // takes, so turning around halfway does not take as long as
                    // the whole trip.
                    final float remaining = Math.max(0.05f, 1f - morphProgress);
                    animIn.setDuration(Math.max(120L, (long) (360f * remaining)));
                    animIn.setInterpolator(new PathInterpolator(0.35f, 0.0f, 0.15f, 1.0f));
                    activeDismissAnimator = animIn;

                    animIn.addUpdateListener(anim -> {
                        float f = (float) anim.getAnimatedValue();
                        morphProgress = f;
                        float rev = 1f - f;
                        // Use the endpoint captured before animation; never chase a moving layout.
                        final Target curT = liveTarget;

                        currentBounds.left = Math.round(curT.x * rev);
                        currentBounds.top = Math.round(curT.y * rev);
                        currentBounds.right = Math.round(endW - (endW - (curT.x + curT.w)) * rev);
                        currentBounds.bottom = Math.round(endH - (endH - (curT.y + curT.h)) * rev);
                        currentCornerRadius = startOverlayRadius * rev;
                        invalidateOutline();

                        applyBackgroundMorph(curT, endW, endH, rev);
                        applyHeaderMorph(rev);

                        if (morphAlbumArt) {
                            applyPage0ElementMorph(curT, rev, sourceCollapsed);
                        } else if (mainPager != null) {
                            applySubpageContainerMorph(curT, rev);
                        }
                    });

                    animIn.addListener(new AnimatorListenerAdapter() {
                        @Override
                        public void onAnimationEnd(Animator animation) {
                            // A newer morph took over while this one was running,
                            // so it owns the card now and this one tidies up
                            // nothing.
                            if (generation != morphGeneration) return;
                            if (activeDismissAnimator == animation) activeDismissAnimator = null;
                            setAlpha(1f);
                            if (sourcePlayerView != null) {
                                sourcePlayerView.setVisibility(INVISIBLE);
                                sourcePlayerView.setAlpha(1f);
                            }
                            setClipToOutline(false);
                            currentBounds.setEmpty();
                            currentCornerRadius = 0f;
                            invalidateOutline();
                            setMorphLayerType(LAYER_TYPE_NONE);
                            if (animatedGradientBackground != null) {
                                animatedGradientBackground.setVignetteMode(AnimatedGradientLayout.VignetteMode.EXPANDED);
                            }
                            resetAllMorphTransforms();
                            setMorphLayoutFrozen(false);
                            restoreMarquees();
                            restoreLyricsAutoScroll();
                        }
                    });
                    animIn.start();

                    return true;
                }
            };
            getViewTreeObserver().addOnPreDrawListener(listenerRef[0]);

            isOpen = true;
            setFocusableInTouchMode(true);
            requestFocus();
        }

        /**
         * Reusable target snapshot in decor-view coordinates, populated per frame without allocations.
         */
        private static final class Target {
            int x, y, w, h;                  // mirroredPlayerView bounds in decor space
            int pagerX, pagerY, pagerW, pagerH;
            int queueX, queueY;
            int queueListW;
            boolean hasQueueAnchor;
            int artX, artY, artW, artH;      // albumArtContainer bounds in decor space
            float artCenterX, artCenterY;    // albumArtContainer center in decor space
            float artCornerRadiusPx;         // mini art target corner radius (14dp collapsed, 28dp expanded)
            float titleTextX, titleTextY;    // true text left/top edge of trackTitle in decor space
            float titleBaselineY;            // true text baseline of trackTitle in decor space
            float titleTextSize;             // mini trackTitle text size in px
            float artistTextX, artistTextY;  // true text left/top edge of trackArtist in decor space
            float artistBaselineY;           // true text baseline of trackArtist in decor space
            float artistTextSize;            // mini trackArtist text size in px
            int barX, barY, barW, barH;      // progressBar bounds in decor space
            float prevCenterX, prevCenterY, prevDrawnW;
            boolean hasPrev;
            float playCenterX, playCenterY, playDrawnW;
            boolean hasPlay;
            float nextCenterX, nextCenterY, nextDrawnW;
            boolean hasNext;
            float shuffleCenterX, shuffleCenterY, shuffleDrawnW;
            boolean hasShuffle;
            float repeatCenterX, repeatCenterY, repeatDrawnW;
            boolean hasRepeat;
            int curTimeX, curTimeY, totTimeX, totTimeY;
            int totTimeRight;
            boolean hasTime;
            int headerX, headerY, headerW, headerH;
            boolean hasHeader;
            boolean hasPager;
            // Pivot of the drawable inside each icon button, in the view's own
            // coordinates. The morph pivots on the drawable instead of the view box
            // so the icon never drifts from its interpolated path.
            float prevPivotX, prevPivotY;
            float playPivotX, playPivotY;
            float nextPivotX, nextPivotY;
            float shufflePivotX, shufflePivotY;
            float repeatPivotX, repeatPivotY;
            // Content anchors of the subpages, indexed by page index in the pager.
            final int[] anchorLeft = new int[4];
            final int[] anchorTop = new int[4];
            final int[] anchorRight = new int[4];
            final boolean[] hasAnchor = new boolean[4];
        }

        /**
         * Resting fullscreen geometry captured once before starting the morph animation
         * (after all translations/scales are reset to 0/1).
         */
        private static final class FullscreenOrigin {
            int pagerX, pagerY, pagerW, pagerH;
            int queueX, queueY;
            int queueListW;
            boolean hasQueueAnchor;
            int artX, artY, artW, artH;
            float artCenterX, artCenterY;
            float artCornerRadiusPx;
            int titleViewX, titleViewY;
            float titleTextLocalLeft, titleTextLocalTop;
            float titleBaselineY;
            float titleTextSize;
            int artistViewX, artistViewY;
            float artistTextLocalLeft, artistTextLocalTop;
            float artistBaselineY;
            float artistTextSize;
            int barX, barY, barW, barH;
            float prevCenterX, prevCenterY, prevDrawnW;
            float playCenterX, playCenterY, playDrawnW;
            float nextCenterX, nextCenterY, nextDrawnW;
            float shuffleCenterX, shuffleCenterY, shuffleDrawnW;
            float repeatCenterX, repeatCenterY, repeatDrawnW;
            // Pivot of the drawable inside each icon button, in the view's own
            // coordinates.
            float prevPivotX, prevPivotY;
            float playPivotX, playPivotY;
            float nextPivotX, nextPivotY;
            float shufflePivotX, shufflePivotY;
            float repeatPivotX, repeatPivotY;
            // Position of the current time label, the anchor of the time row.
            int curTimeX, curTimeY;
            // Right edge of the total time label, which sits at the end of the row.
            int totTimeRight;
            int timeX, timeY, timeW, timeH;
            int headerY, headerH;
            // Content anchors of the subpages, indexed by page index in the pager.
            final int[] anchorLeft = new int[4];
            final int[] anchorTop = new int[4];
            final int[] anchorRight = new int[4];
            final boolean[] hasAnchor = new boolean[4];
        }

        /**
         * Returns the direct child of {@code pager} that contains {@code child},
         * or {@code null} when {@code child} does not belong to that pager.
         */
        @Nullable
        private static View getPageOf(@Nullable View child, @Nullable ViewGroup pager) {
            if (child == null || pager == null) return null;
            View page = child;
            while (page != null && page.getParent() != pager) {
                ViewParent parent = page.getParent();
                if (!(parent instanceof View)) return null;
                page = (View) parent;
            }
            return page;
        }

        /**
         * The view that represents the content of a subpage. Its position is the
         * anchor a subpage morph travels between, so the subpage content keeps its
         * place while the surrounding card grows into the full screen view.
         * <ul>
         *   <li>Queue - the list itself, which is left aligned.</li>
         *   <li>Lyrics - the lyrics view, which is centre aligned.</li>
         *   <li>Bio - the bio pager, which is centre aligned.</li>
         * </ul>
         */
        @Nullable
        private static View findPageAnchor(@Nullable ViewGroup pager, int pageIndex) {
            if (pager == null) return null;
            View page = pager.getChildAt(pageIndex);
            if (page == null) return null;
            switch (pageIndex) {
                case 1:
                    return page.findViewById(R.id.queueRecyclerView);
                case 2: {
                    View v = page.findViewById(R.id.fullscreenLyricsView);
                    if (v == null) v = page.findViewById(R.id.lyricsView);
                    return v;
                }
                case 3:
                    return page.findViewById(R.id.bioPager);
                default:
                    return null;
            }
        }

        /**
         * Measures the content anchor of {@code pageIndex} inside {@code pager} and
         * writes its left, top and right edge into the given arrays, in decor space.
         *
         * The anchor is measured relative to its own page, so a page that the pager
         * keeps parked one page-width away does not shift the result. That keeps the
         * anchor identical no matter which page the pager is currently showing and
         * no matter whether it is still settling from a swipe.
         *
         * The content box of the anchor is used (the frame without its padding),
         * because that is where the actual text sits. The two views pad their pages
         * differently - the full screen view reserves room for its header bar - and
         * measuring the padded box keeps the content in the same place in both.
         *
         * @return true when a usable anchor was found.
         */
        private boolean measurePageAnchor(
                @Nullable ViewGroup pager, int pageIndex, int decorX, int decorY,
                @NonNull int[] outLeft, @NonNull int[] outTop, @NonNull int[] outRight) {
            View anchor = findPageAnchor(pager, pageIndex);
            if (anchor == null || anchor.getWidth() <= 0) return false;
            View page = getPageOf(anchor, pager);
            if (page == null) return false;

            anchor.getLocationInWindow(tmpViewLoc2);
            page.getLocationInWindow(tmpViewLoc);
            final int offsetX = tmpViewLoc2[0] - tmpViewLoc[0];
            final int offsetY = tmpViewLoc2[1] - tmpViewLoc[1];

            pager.getLocationInWindow(tmpViewLoc);
            final int left = tmpViewLoc[0] - decorX + offsetX + anchor.getPaddingLeft();
            final int top = tmpViewLoc[1] - decorY + offsetY + anchor.getPaddingTop();
            outLeft[pageIndex] = left;
            outTop[pageIndex] = top;
            outRight[pageIndex] = left + Math.max(1, anchor.getWidth()
                    - anchor.getPaddingLeft() - anchor.getPaddingRight());
            return true;
        }

        /**
         * Freezes a marquee text view so its rendered position is deterministic for the
         * duration of the morph.
         *
         * A marquee scrolls on its own. While the morph interpolates the text towards
         * its target, the marquee would keep moving it, and the text would drift or
         * jump - and it would land somewhere else again once the morph ends. Pinning
         * the scroll makes the captured anchor describe exactly what is rendered.
         */
        private static void freezeMarquee(@Nullable TextView tv) {
            if (tv == null) return;
            if (tv.getEllipsize() == android.text.TextUtils.TruncateAt.MARQUEE) {
                tv.setSelected(false);
                tv.scrollTo(0, 0);
            }
        }

        /** Restarts a marquee that was frozen for a morph. */
        private static void restoreMarquee(@Nullable TextView tv) {
            if (tv == null) return;
            if (tv.getEllipsize() == android.text.TextUtils.TruncateAt.MARQUEE) {
                tv.setSelected(true);
            }
        }

        /** Freezes the marquee of both the full screen view and the mirrored card. */
        private void freezeMarquees() {
            freezeMarquee(trackTitle);
            freezeMarquee(trackArtist);
            if (mirroredPlayerView != null) {
                freezeMarquee(mirroredPlayerView.getTrackTitleView());
                freezeMarquee(mirroredPlayerView.getTrackArtistView());
            }
        }

        /** Restarts the marquee of the mirrored card after a morph finished. */
        private void restoreMarquees() {
            if (mirroredPlayerView == null) return;
            restoreMarquee(mirroredPlayerView.getTrackTitleView());
            restoreMarquee(mirroredPlayerView.getTrackArtistView());
        }

        /**
         * Puts the full screen queue list at the same scroll offset as the embedded
         * one, so both show the same rows while the morph travels.
         */
        private void syncQueueScrollOffset() {
            if (mirroredPlayerView == null || queueRecyclerView == null) return;
            View miniQueue = mirroredPlayerView.findViewById(R.id.queueRecyclerView);
            if (!(miniQueue instanceof androidx.recyclerview.widget.RecyclerView)) return;
            androidx.recyclerview.widget.RecyclerView mini = (androidx.recyclerview.widget.RecyclerView) miniQueue;
            int delta = mini.computeVerticalScrollOffset() - queueRecyclerView.computeVerticalScrollOffset();
            if (delta != 0) {
                queueRecyclerView.scrollBy(0, delta);
            }
        }

        /**
         * Holds back the follow scroll of the lyrics.
         *
         * The lyrics follow the song while it plays. A morph interpolates the lines
         * towards the embedded card, and a follow scroll would move the lines on
         * their own at the same time, so a whole line slides away in the middle of
         * the transition.
         */
        private void freezeLyricsAutoScroll() {
            if (lyricsView != null) lyricsView.suspendAutoScroll();
            if (mirroredPlayerView != null && mirroredPlayerView.getLyricsView() != null) {
                mirroredPlayerView.getLyricsView().suspendAutoScroll();
            }
        }

        /** Lets the lyrics follow the song again after a morph finished. */
        private void restoreLyricsAutoScroll() {
            if (lyricsView != null) lyricsView.resumeAutoScrollAfterMorph();
            if (mirroredPlayerView != null && mirroredPlayerView.getLyricsView() != null) {
                mirroredPlayerView.getLyricsView().resumeAutoScrollAfterMorph();
            }
        }

        /**
         * Computes the horizontal pixel offset from a TextView's left edge to the rendered text's
         * true left edge on line 0 (handling centered vs. start-aligned gravity even when MARQUEE is set).
         */
        private static float getTextLeftOffset(@NonNull TextView tv) {
            int padLeft = tv.getTotalPaddingLeft();
            int padRight = tv.getTotalPaddingRight();
            int avail = Math.max(0, tv.getWidth() - padLeft - padRight);
            int gravity = tv.getGravity() & Gravity.HORIZONTAL_GRAVITY_MASK;
            android.text.Layout layout = tv.getLayout();
            if (layout != null && layout.getLineCount() > 0) {
                float lineLeft = layout.getLineLeft(0);
                if (lineLeft > 0f && lineLeft <= avail) {
                    return padLeft + lineLeft;
                }
                if (gravity == Gravity.CENTER_HORIZONTAL || gravity == Gravity.CENTER) {
                    float lineWidth = layout.getLineWidth(0);
                    if (lineWidth > 0f && lineWidth < avail) {
                        return padLeft + (avail - lineWidth) * 0.5f;
                    }
                }
            }
            CharSequence text = tv.getText();
            if (text == null || text.length() == 0) {
                return padLeft;
            }
            if (gravity == Gravity.CENTER_HORIZONTAL || gravity == Gravity.CENTER) {
                float textWidth = tv.getPaint().measureText(text, 0, text.length());
                return padLeft + Math.max(0f, (avail - textWidth) * 0.5f);
            }
            return padLeft;
        }

        /**
         * Computes the vertical pixel offset from a TextView's top edge to line 0's top edge.
         */
        private static float getTextTopOffset(@NonNull TextView tv) {
            android.text.Layout layout = tv.getLayout();
            if (layout != null && layout.getLineCount() > 0) {
                return tv.getTotalPaddingTop() + layout.getLineTop(0);
            }
            return tv.getTotalPaddingTop();
        }

        /**
         * Stops any active scroll or fling on the nearest scrollable ancestors of the target view
         * so the underlying layout does not drift while the dismiss morph runs.
         */
        private static void stopUnderlyingScroll(@Nullable View view) {
            if (view == null) return;
            ViewParent parent = view.getParent();
            while (parent instanceof View) {
                if (parent instanceof androidx.recyclerview.widget.RecyclerView) {
                    ((androidx.recyclerview.widget.RecyclerView) parent).stopScroll();
                } else if (parent instanceof androidx.core.widget.NestedScrollView) {
                    ((androidx.core.widget.NestedScrollView) parent).smoothScrollBy(0, 0);
                } else if (parent instanceof android.widget.ScrollView) {
                    ((android.widget.ScrollView) parent).smoothScrollBy(0, 0);
                } else if (parent instanceof android.widget.AbsListView) {
                    ((android.widget.AbsListView) parent).smoothScrollBy(0, 0);
                }
                parent = parent.getParent();
            }
        }

        /**
         * Resolves the on-screen center of an icon's <em>drawable</em> and its drawn
         * dimensions, taking into account View padding and the ImageView.ScaleType.
         *
         * The drawable is not necessarily centred inside the view, so the view box
         * cannot be used as the anchor. The morph pivots the icon on the drawable's
         * own center instead, which keeps the icon exactly on its interpolated path
         * for any padding, scale type, icon size or screen density.
         *
         * Populates {@code outBounds} as [centerX, centerY, drawnW, drawnH] in decor
         * space and {@code outPivot} as [pivotX, pivotY], the drawable center in the
         * view's own (unscaled) coordinates.
         */
        private static void resolveButtonTarget(
                @Nullable View buttonView,
                int decorX, int decorY,
                int[] outLoc,
                float[] outBounds,
                float[] outPivot) {
            if (buttonView == null) {
                outBounds[0] = 0f;
                outBounds[1] = 0f;
                outBounds[2] = 0f;
                outBounds[3] = 0f;
                outPivot[0] = 0f;
                outPivot[1] = 0f;
                return;
            }
            buttonView.getLocationInWindow(outLoc);
            int viewX = outLoc[0] - decorX;
            int viewY = outLoc[1] - decorY;
            int viewW = buttonView.getWidth();
            int viewH = buttonView.getHeight();

            float drawnW = viewW;
            float drawnH = viewH;
            float localCenterX = viewW * 0.5f;
            float localCenterY = viewH * 0.5f;

            if (buttonView instanceof android.widget.ImageView) {
                android.widget.ImageView iv = (android.widget.ImageView) buttonView;
                android.graphics.drawable.Drawable d = iv.getDrawable();
                if (d != null && d.getIntrinsicWidth() > 0 && d.getIntrinsicHeight() > 0) {
                    int padLeft = iv.getPaddingLeft();
                    int padTop = iv.getPaddingTop();
                    float availW = Math.max(1f, viewW - padLeft - iv.getPaddingRight());
                    float availH = Math.max(1f, viewH - padTop - iv.getPaddingBottom());
                    float scale = Math.min(availW / d.getIntrinsicWidth(), availH / d.getIntrinsicHeight());
                    if (iv.getScaleType() == android.widget.ImageView.ScaleType.CENTER_INSIDE) {
                        scale = Math.min(1f, scale);
                    }
                    drawnW = d.getIntrinsicWidth() * scale;
                    drawnH = d.getIntrinsicHeight() * scale;
                    // The drawable is centered inside the content box.
                    localCenterX = padLeft + (availW - drawnW) * 0.5f + drawnW * 0.5f;
                    localCenterY = padTop + (availH - drawnH) * 0.5f + drawnH * 0.5f;
                }
            }
            outBounds[0] = viewX + localCenterX;
            outBounds[1] = viewY + localCenterY;
            outBounds[2] = drawnW;
            outBounds[3] = drawnH;
            outPivot[0] = localCenterX;
            outPivot[1] = localCenterY;
        }

        /**
         * Resolves live counterpart positions in decor-view coordinates into the reusable {@code t} Target.
         * Performs zero heap allocations per frame.
         */
        private void resolveTarget(@NonNull ViewGroup decorView, @NonNull Target t) {
            decorView.getLocationInWindow(tmpDecorLoc);
            final int decorX = tmpDecorLoc[0];
            final int decorY = tmpDecorLoc[1];
            final Context ctx = getContext();

            t.pagerW = 0;
            t.hasQueueAnchor = false;
            t.hasPager = false;
            t.hasPrev = false;
            t.hasPlay = false;
            t.hasNext = false;
            t.hasShuffle = false;
            t.hasRepeat = false;
            t.hasTime = false;
            t.hasHeader = false;

            if (mirroredPlayerView != null && mirroredPlayerView.isAttachedToWindow()
                    && mirroredPlayerView.getWidth() > 0) {
                mirroredPlayerView.getLocationInWindow(tmpPlayerLoc);
                t.x = tmpPlayerLoc[0] - decorX;
                t.y = tmpPlayerLoc[1] - decorY;
                t.w = mirroredPlayerView.getWidth();
                t.h = mirroredPlayerView.getHeight();

                View targetPager = mirroredPlayerView.getMainPager();
                if (targetPager != null && targetPager.getWidth() > 0) {
                    targetPager.getLocationInWindow(tmpViewLoc);
                    t.pagerX = tmpViewLoc[0] - decorX;
                    t.pagerY = tmpViewLoc[1] - decorY;
                    t.pagerW = targetPager.getWidth();
                    t.pagerH = targetPager.getHeight();
                    t.hasPager = true;
                }
                PagerLayout miniPager = mirroredPlayerView.getMainPager();
                View targetQueue = mirroredPlayerView.findViewById(R.id.queueRecyclerView);
                if (targetQueue != null && targetQueue.getWidth() > 0) {
                    targetQueue.getLocationInWindow(tmpViewLoc);
                    int listX = tmpViewLoc[0];
                    int listY = tmpViewLoc[1];
                    // The mini pager parks every page that is not the current one one
                    // page-width away, and it may still be settling from a swipe.
                    // Measure the list relative to its own page so the anchor always
                    // describes where the list sits inside the mini card, no matter
                    // which page the mini pager happens to show. Without this the
                    // anchor is off by a whole page width, which drags the queue in
                    // from the side and pulls the parked album-art page into view.
                    View queuePage = getPageOf(targetQueue, miniPager);
                    if (queuePage != null) {
                        queuePage.getLocationInWindow(tmpViewLoc);
                        listX -= tmpViewLoc[0];
                        listY -= tmpViewLoc[1];
                    }
                    t.queueX = Math.round((t.hasPager ? t.pagerX : t.x) + listX);
                    t.queueY = Math.round((t.hasPager ? t.pagerY : t.y) + listY);
                    t.queueListW = targetQueue.getWidth();
                    t.hasQueueAnchor = true;
                }

                // Content anchors of the subpages inside the mini card.
                for (int p = 1; p <= 3; p++) {
                    t.hasAnchor[p] = measurePageAnchor(miniPager, p, decorX, decorY,
                            t.anchorLeft, t.anchorTop, t.anchorRight);
                }
                final boolean collapsed = mirroredPlayerView.isProgressCollapsed();
                t.artCornerRadiusPx = dpToPx(ctx, collapsed ? 14f : 28f);

                // 1. Album Art Container (or Expanded Video Layer when playing video in Expanded mode)
                View art = (mirroredPlayerView.expandedVideoLayer != null
                        && mirroredPlayerView.expandedVideoLayer.getVisibility() == VISIBLE)
                        ? mirroredPlayerView.expandedVideoLayer
                        : mirroredPlayerView.getAlbumArtContainer();
                if (art == null || art.getVisibility() != VISIBLE) art = mirroredPlayerView.getAlbumArtView();
                if (art != null && art.getVisibility() == VISIBLE) {
                    art.getLocationInWindow(tmpViewLoc);
                    t.artX = tmpViewLoc[0] - decorX;
                    t.artY = tmpViewLoc[1] - decorY;
                    t.artW = art.getWidth() > 0 ? art.getWidth() : art.getMeasuredWidth();
                    t.artH = art.getHeight() > 0 ? art.getHeight() : art.getMeasuredHeight();
                    if (t.artW <= 0) t.artW = dpToPx(ctx, 54);
                    if (t.artH <= 0) t.artH = t.artW;
                } else {
                    t.artX = t.x + dpToPx(ctx, 16);
                    t.artY = t.y + dpToPx(ctx, 16);
                    t.artW = dpToPx(ctx, 54);
                    t.artH = t.artW;
                }
                t.artCenterX = t.artX + t.artW * 0.5f;
                t.artCenterY = t.artY + t.artH * 0.5f;

                // 2. Track Title (true text edge & baseline)
                TextView miniTitle = mirroredPlayerView.getTrackTitleView();
                if (miniTitle != null && miniTitle.getVisibility() == VISIBLE) {
                    miniTitle.getLocationInWindow(tmpViewLoc);
                    t.titleTextX = (tmpViewLoc[0] - decorX) + getTextLeftOffset(miniTitle);
                    t.titleTextY = (tmpViewLoc[1] - decorY) + getTextTopOffset(miniTitle);
                    int b = miniTitle.getBaseline();
                    t.titleBaselineY = (tmpViewLoc[1] - decorY) + (b > 0 ? b : (miniTitle.getTotalPaddingTop() + miniTitle.getTextSize() * 0.8f));
                    t.titleTextSize = miniTitle.getTextSize();
                } else {
                    t.titleTextX = t.artX + t.artW + dpToPx(ctx, 16);
                    t.titleTextY = t.artY + dpToPx(ctx, 6);
                    t.titleTextSize = TypedValue.applyDimension(
                            TypedValue.COMPLEX_UNIT_SP, 14f, getResources().getDisplayMetrics());
                    t.titleBaselineY = t.titleTextY + t.titleTextSize * 0.8f;
                }

                // 3. Track Artist (true text edge & baseline)
                TextView miniArtist = mirroredPlayerView.getTrackArtistView();
                if (miniArtist != null && miniArtist.getVisibility() == VISIBLE) {
                    miniArtist.getLocationInWindow(tmpViewLoc);
                    t.artistTextX = (tmpViewLoc[0] - decorX) + getTextLeftOffset(miniArtist);
                    t.artistTextY = (tmpViewLoc[1] - decorY) + getTextTopOffset(miniArtist);
                    int b = miniArtist.getBaseline();
                    t.artistBaselineY = (tmpViewLoc[1] - decorY) + (b > 0 ? b : (miniArtist.getTotalPaddingTop() + miniArtist.getTextSize() * 0.8f));
                    t.artistTextSize = miniArtist.getTextSize();
                } else {
                    t.artistTextX = t.artX + t.artW + dpToPx(ctx, 16);
                    t.artistTextY = t.artY + dpToPx(ctx, 28);
                    t.artistTextSize = TypedValue.applyDimension(
                            TypedValue.COMPLEX_UNIT_SP, 12f, getResources().getDisplayMetrics());
                    t.artistBaselineY = t.artistTextY + t.artistTextSize * 0.8f;
                }

                // 4. Progress Bar
                LinearProgressBar miniBar = mirroredPlayerView.getProgressBar();
                int fsBarH = (progressBar != null && progressBar.getHeight() > 0)
                        ? progressBar.getHeight() : dpToPx(ctx, 18);
                if (miniBar != null && miniBar.getVisibility() == VISIBLE) {
                    miniBar.getLocationInWindow(tmpViewLoc);
                    t.barX = tmpViewLoc[0] - decorX;
                    t.barY = tmpViewLoc[1] - decorY;
                    t.barW = miniBar.getWidth() > 0 ? miniBar.getWidth() : miniBar.getMeasuredWidth();
                    t.barH = miniBar.getHeight() > 0 ? miniBar.getHeight() : miniBar.getMeasuredHeight();
                    if (t.barW <= 0) t.barW = Math.max(1, t.w - dpToPx(ctx, 32));
                    if (t.barH <= 0) t.barH = fsBarH;
                } else {
                    t.barX = t.x + dpToPx(ctx, 16);
                    t.barY = t.y + t.h - dpToPx(ctx, 38);
                    t.barW = Math.max(1, t.w - dpToPx(ctx, 32));
                    t.barH = fsBarH;
                }

                // 5. Transport Buttons (Previous, Play/Pause, Next, Shuffle, Repeat)
                View prev = mirroredPlayerView.getPreviousButton();
                if (prev != null && prev.getVisibility() == VISIBLE) {
                    resolveButtonTarget(prev, decorX, decorY, tmpViewLoc, tmpButtonBounds, tmpButtonPivot);
                    t.prevCenterX = tmpButtonBounds[0];
                    t.prevCenterY = tmpButtonBounds[1];
                    t.prevDrawnW = tmpButtonBounds[2];
                    t.prevPivotX = tmpButtonPivot[0];
                    t.prevPivotY = tmpButtonPivot[1];
                    t.hasPrev = true;
                }

                View play = mirroredPlayerView.getPlayPauseButton();
                if (play != null && play.getVisibility() == VISIBLE) {
                    resolveButtonTarget(play, decorX, decorY, tmpViewLoc, tmpButtonBounds, tmpButtonPivot);
                    t.playCenterX = tmpButtonBounds[0];
                    t.playCenterY = tmpButtonBounds[1];
                    t.playDrawnW = tmpButtonBounds[2];
                    t.playPivotX = tmpButtonPivot[0];
                    t.playPivotY = tmpButtonPivot[1];
                    t.hasPlay = true;
                } else {
                    int btnS = dpToPx(ctx, 36);
                    float drawS = dpToPx(ctx, 24);
                    t.playCenterX = t.x + t.w - dpToPx(ctx, 16) - btnS * 1.5f - dpToPx(ctx, 4);
                    t.playCenterY = t.artY + t.artH * 0.5f;
                    t.playDrawnW = drawS;
                    t.hasPlay = true;
                }

                View next = mirroredPlayerView.getNextButton();
                if (next != null && next.getVisibility() == VISIBLE) {
                    resolveButtonTarget(next, decorX, decorY, tmpViewLoc, tmpButtonBounds, tmpButtonPivot);
                    t.nextCenterX = tmpButtonBounds[0];
                    t.nextCenterY = tmpButtonBounds[1];
                    t.nextDrawnW = tmpButtonBounds[2];
                    t.nextPivotX = tmpButtonPivot[0];
                    t.nextPivotY = tmpButtonPivot[1];
                    t.hasNext = true;
                }

                View shuf = mirroredPlayerView.getShuffleButton();
                if (shuf != null && shuf.getVisibility() == VISIBLE) {
                    resolveButtonTarget(shuf, decorX, decorY, tmpViewLoc, tmpButtonBounds, tmpButtonPivot);
                    t.shuffleCenterX = tmpButtonBounds[0];
                    t.shuffleCenterY = tmpButtonBounds[1];
                    t.shuffleDrawnW = tmpButtonBounds[2];
                    t.shufflePivotX = tmpButtonPivot[0];
                    t.shufflePivotY = tmpButtonPivot[1];
                    t.hasShuffle = true;
                }

                View rep = mirroredPlayerView.getRepeatButton();
                if (rep != null && rep.getVisibility() == VISIBLE) {
                    resolveButtonTarget(rep, decorX, decorY, tmpViewLoc, tmpButtonBounds, tmpButtonPivot);
                    t.repeatCenterX = tmpButtonBounds[0];
                    t.repeatCenterY = tmpButtonBounds[1];
                    t.repeatDrawnW = tmpButtonBounds[2];
                    t.repeatPivotX = tmpButtonPivot[0];
                    t.repeatPivotY = tmpButtonPivot[1];
                    t.hasRepeat = true;
                }

                TextView curTime = mirroredPlayerView.getCurrentTimeTextView();
                TextView totTime = mirroredPlayerView.getTotalTimeTextView();
                if (curTime != null && curTime.getVisibility() == VISIBLE && totTime != null && totTime.getVisibility() == VISIBLE) {
                    curTime.getLocationInWindow(tmpViewLoc);
                    t.curTimeX = tmpViewLoc[0] - decorX;
                    t.curTimeY = tmpViewLoc[1] - decorY;
                    totTime.getLocationInWindow(tmpViewLoc);
                    t.totTimeX = tmpViewLoc[0] - decorX;
                    t.totTimeY = tmpViewLoc[1] - decorY;
                    t.totTimeRight = t.totTimeX + totTime.getWidth();
                    t.hasTime = true;
                }

                View pHeader = mirroredPlayerView.findViewById(R.id.playingNowHeader);
                if (pHeader != null && pHeader.getVisibility() == VISIBLE) {
                    pHeader.getLocationInWindow(tmpViewLoc);
                    t.headerX = tmpViewLoc[0] - decorX;
                    t.headerY = tmpViewLoc[1] - decorY;
                    t.headerW = pHeader.getWidth() > 0 ? pHeader.getWidth() : pHeader.getMeasuredWidth();
                    t.headerH = pHeader.getHeight() > 0 ? pHeader.getHeight() : pHeader.getMeasuredHeight();
                    t.hasHeader = true;
                }
                return;
            }

            // Fallback if mirroredPlayerView is detached
            if (!originPlayerBounds.isEmpty()) {
                t.x = originPlayerBounds.left;
                t.y = originPlayerBounds.top;
                t.w = originPlayerBounds.width();
                t.h = originPlayerBounds.height();
            } else {
                t.w = Math.max(1, decorView.getWidth() - dpToPx(ctx, 32));
                t.h = dpToPx(ctx, 140);
                t.x = dpToPx(ctx, 16);
                t.y = decorView.getHeight() - t.h - dpToPx(ctx, 16);
            }
            if (!originArtBounds.isEmpty()) {
                t.artX = originArtBounds.left;
                t.artY = originArtBounds.top;
                t.artW = originArtBounds.width();
                t.artH = originArtBounds.height();
            } else {
                t.artX = t.x + dpToPx(ctx, 16);
                t.artY = t.y + dpToPx(ctx, 16);
                t.artW = dpToPx(ctx, 54);
                t.artH = t.artW;
            }
            t.artCornerRadiusPx = dpToPx(ctx, 14f);
            t.artCenterX = t.artX + t.artW * 0.5f;
            t.artCenterY = t.artY + t.artH * 0.5f;
            t.titleTextX = t.artX + t.artW + dpToPx(ctx, 16);
            t.titleTextY = t.artY + dpToPx(ctx, 6);
            t.titleTextSize = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, 14f, getResources().getDisplayMetrics());
            t.titleBaselineY = t.titleTextY + t.titleTextSize * 0.8f;
            t.artistTextX = t.titleTextX;
            t.artistTextY = t.artY + dpToPx(ctx, 28);
            t.artistTextSize = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, 12f, getResources().getDisplayMetrics());
            t.artistBaselineY = t.artistTextY + t.artistTextSize * 0.8f;
            int fsBarH = (progressBar != null && progressBar.getHeight() > 0)
                    ? progressBar.getHeight() : dpToPx(ctx, 18);
            t.barX = t.x + dpToPx(ctx, 16);
            t.barY = t.y + t.h - dpToPx(ctx, 38);
            t.barW = Math.max(1, t.w - dpToPx(ctx, 32));
            t.barH = fsBarH;

            int btnS = dpToPx(ctx, 36);
            float drawS = dpToPx(ctx, 24);
            float nextCenterX = t.x + t.w - dpToPx(ctx, 16) - btnS * 0.5f;
            float btnCenterY = t.artY + t.artH * 0.5f;
            t.nextCenterX = nextCenterX;
            t.nextCenterY = btnCenterY;
            t.nextDrawnW = drawS;
            t.hasNext = true;

            float playCenterX = nextCenterX - dpToPx(ctx, 4) - btnS;
            t.playCenterX = playCenterX;
            t.playCenterY = btnCenterY;
            t.playDrawnW = drawS;
            t.hasPlay = true;

            float prevCenterX = playCenterX - dpToPx(ctx, 4) - btnS;
            t.prevCenterX = prevCenterX;
            t.prevCenterY = btnCenterY;
            t.prevDrawnW = drawS;
            t.hasPrev = true;
        }

        /**
         * Captures resting fullscreen positions of Page 0 elements once, after resetting transforms to 0/1.
         */
        private void captureFullscreenOrigin(@NonNull ViewGroup decorView, @NonNull FullscreenOrigin o) {
            decorView.getLocationInWindow(tmpDecorLoc);
            final int decorX = tmpDecorLoc[0];
            final int decorY = tmpDecorLoc[1];
            final Context ctx = getContext();

            View page0 = (mainPager != null && mainPager.getChildCount() > 0) ? mainPager.getChildAt(0) : null;
            final int page0Tx = page0 != null ? Math.round(page0.getTranslationX()) : 0;
            final int page0Ty = page0 != null ? Math.round(page0.getTranslationY()) : 0;

            if (mainPager != null) {
                mainPager.getLocationInWindow(tmpViewLoc);
                o.pagerX = tmpViewLoc[0] - decorX;
                o.pagerY = tmpViewLoc[1] - decorY;
                o.pagerW = mainPager.getWidth();
                o.pagerH = mainPager.getHeight();
            }
            o.hasQueueAnchor = queueRecyclerView != null && queueRecyclerView.getWidth() > 0;
            if (o.hasQueueAnchor) {
                queueRecyclerView.getLocationInWindow(tmpViewLoc);
                o.queueX = tmpViewLoc[0] - decorX;
                o.queueY = tmpViewLoc[1] - decorY;
                o.queueListW = queueRecyclerView.getWidth();
            }

            // Content anchors of the subpages inside the full screen view.
            for (int p = 1; p <= 3; p++) {
                o.hasAnchor[p] = measurePageAnchor(mainPager, p, decorX, decorY,
                        o.anchorLeft, o.anchorTop, o.anchorRight);
            }

            o.artCornerRadiusPx = dpToPx(ctx, 24f);
            if (albumArtContainer != null) {
                albumArtContainer.getLocationInWindow(tmpViewLoc);
                o.artX = tmpViewLoc[0] - decorX - page0Tx;
                o.artY = tmpViewLoc[1] - decorY - page0Ty;
                o.artW = albumArtContainer.getWidth() > 0 ? albumArtContainer.getWidth() : dpToPx(ctx, 260);
                o.artH = albumArtContainer.getHeight() > 0 ? albumArtContainer.getHeight() : o.artW;
                o.artCenterX = o.artX + o.artW * 0.5f;
                o.artCenterY = o.artY + o.artH * 0.5f;
            }

            if (trackTitle != null) {
                trackTitle.getLocationInWindow(tmpViewLoc);
                o.titleViewX = tmpViewLoc[0] - decorX - page0Tx;
                o.titleViewY = tmpViewLoc[1] - decorY - page0Ty;
                o.titleTextLocalLeft = getTextLeftOffset(trackTitle);
                o.titleTextLocalTop = getTextTopOffset(trackTitle);
                int b = trackTitle.getBaseline();
                o.titleBaselineY = o.titleViewY + (b > 0 ? b : (trackTitle.getTotalPaddingTop() + trackTitle.getTextSize() * 0.8f));
                o.titleTextSize = trackTitle.getTextSize();
            }

            if (trackArtist != null) {
                trackArtist.getLocationInWindow(tmpViewLoc);
                o.artistViewX = tmpViewLoc[0] - decorX - page0Tx;
                o.artistViewY = tmpViewLoc[1] - decorY - page0Ty;
                o.artistTextLocalLeft = getTextLeftOffset(trackArtist);
                o.artistTextLocalTop = getTextTopOffset(trackArtist);
                int b = trackArtist.getBaseline();
                o.artistBaselineY = o.artistViewY + (b > 0 ? b : (trackArtist.getTotalPaddingTop() + trackArtist.getTextSize() * 0.8f));
                o.artistTextSize = trackArtist.getTextSize();
            }

            if (progressBar != null) {
                progressBar.getLocationInWindow(tmpViewLoc);
                o.barX = tmpViewLoc[0] - decorX - page0Tx;
                o.barY = tmpViewLoc[1] - decorY - page0Ty;
                o.barW = Math.max(1, progressBar.getWidth());
                o.barH = Math.max(1, progressBar.getHeight());
            }

            if (previousButton != null) {
                resolveButtonTarget(previousButton, decorX, decorY, tmpViewLoc, tmpButtonBounds, tmpButtonPivot);
                o.prevCenterX = tmpButtonBounds[0] - page0Tx;
                o.prevCenterY = tmpButtonBounds[1] - page0Ty;
                o.prevDrawnW = tmpButtonBounds[2];
                o.prevPivotX = tmpButtonPivot[0];
                o.prevPivotY = tmpButtonPivot[1];
            }

            if (playPauseButton != null) {
                resolveButtonTarget(playPauseButton, decorX, decorY, tmpViewLoc, tmpButtonBounds, tmpButtonPivot);
                o.playCenterX = tmpButtonBounds[0] - page0Tx;
                o.playCenterY = tmpButtonBounds[1] - page0Ty;
                o.playDrawnW = tmpButtonBounds[2];
                o.playPivotX = tmpButtonPivot[0];
                o.playPivotY = tmpButtonPivot[1];
            }

            if (nextButton != null) {
                resolveButtonTarget(nextButton, decorX, decorY, tmpViewLoc, tmpButtonBounds, tmpButtonPivot);
                o.nextCenterX = tmpButtonBounds[0] - page0Tx;
                o.nextCenterY = tmpButtonBounds[1] - page0Ty;
                o.nextDrawnW = tmpButtonBounds[2];
                o.nextPivotX = tmpButtonPivot[0];
                o.nextPivotY = tmpButtonPivot[1];
            }

            if (shuffleButton != null) {
                resolveButtonTarget(shuffleButton, decorX, decorY, tmpViewLoc, tmpButtonBounds, tmpButtonPivot);
                o.shuffleCenterX = tmpButtonBounds[0] - page0Tx;
                o.shuffleCenterY = tmpButtonBounds[1] - page0Ty;
                o.shuffleDrawnW = tmpButtonBounds[2];
                o.shufflePivotX = tmpButtonPivot[0];
                o.shufflePivotY = tmpButtonPivot[1];
            }

            if (repeatButton != null) {
                resolveButtonTarget(repeatButton, decorX, decorY, tmpViewLoc, tmpButtonBounds, tmpButtonPivot);
                o.repeatCenterX = tmpButtonBounds[0] - page0Tx;
                o.repeatCenterY = tmpButtonBounds[1] - page0Ty;
                o.repeatDrawnW = tmpButtonBounds[2];
                o.repeatPivotX = tmpButtonPivot[0];
                o.repeatPivotY = tmpButtonPivot[1];
            }

            if (timeContainer != null) {
                timeContainer.getLocationInWindow(tmpViewLoc);
                o.timeX = tmpViewLoc[0] - decorX - page0Tx;
                o.timeY = tmpViewLoc[1] - decorY - page0Ty;
                o.timeW = Math.max(1, timeContainer.getWidth());
                o.timeH = Math.max(1, timeContainer.getHeight());
            }
            if (currentTimeText != null) {
                currentTimeText.getLocationInWindow(tmpViewLoc);
                o.curTimeX = tmpViewLoc[0] - decorX - page0Tx;
                o.curTimeY = tmpViewLoc[1] - decorY - page0Ty;
            }
            if (totalTimeText != null) {
                totalTimeText.getLocationInWindow(tmpViewLoc);
                o.totTimeRight = tmpViewLoc[0] - decorX - page0Tx + totalTimeText.getWidth();
            }

            if (headerMenu != null) {
                headerMenu.getLocationInWindow(tmpViewLoc);
                o.headerY = tmpViewLoc[1] - decorY;
                o.headerH = headerMenu.getHeight() > 0 ? headerMenu.getHeight() : dpToPx(ctx, 56);
            } else {
                o.headerY = 0;
                o.headerH = dpToPx(ctx, 56);
            }
        }

        /**
         * Morphs a button/icon view around the center of its drawable so its rendered
         * drawable bounds match the target counterpart exactly with zero stretching
         * and zero icon-size mismatch.
         *
         * The pivot is the drawable's own center inside the view, not the view's box.
         * That way the icon's rendered center follows the interpolated path exactly,
         * whatever padding, scale type, icon size or screen density the device uses.
         */
        private static void morphButtonElement(
                @Nullable View view,
                float pivotX, float pivotY,
                float origCenterX, float origCenterY, float origDrawnW,
                float dstCenterX, float dstCenterY, float dstDrawnW,
                float f) {
            if (view == null) return;
            float targetScale = dstDrawnW / Math.max(1f, origDrawnW);
            float s = 1f - (1f - targetScale) * f;
            view.setPivotX(pivotX);
            view.setPivotY(pivotY);
            view.setTranslationX((dstCenterX - origCenterX) * f);
            view.setTranslationY((dstCenterY - origCenterY) * f);
            view.setScaleX(s);
            view.setScaleY(s);
        }

        /**
         * Collapses a non-counterpart sibling (e.g., shuffle/repeat) toward a surviving sibling's center
         * down to scale 0 at f=1, with pivot at the drawable's center.
         */
        private static void collapseTowardSiblingCenter(
                @Nullable View view,
                float pivotX, float pivotY,
                float origCenterX, float origCenterY,
                float siblingDstCenterX, float siblingDstCenterY,
                float f) {
            if (view == null) return;
            float s = Math.max(0f, 1f - f);
            view.setPivotX(pivotX);
            view.setPivotY(pivotY);
            view.setTranslationX((siblingDstCenterX - origCenterX) * f);
            view.setTranslationY((siblingDstCenterY - origCenterY) * f);
            view.setScaleX(s);
            view.setScaleY(s);
        }

        /**
         * Morphs a TextView with pivot (0,0) using its true rendered text edge horizontally
         * and text baseline vertically so centered fullscreen text lands seamlessly on
         * start-aligned mini-player text with zero vertical jump and zero horizontal pop.
         */
        private static void morphTextElement(
                @Nullable TextView tv,
                int origViewX, int origViewY,
                float origTextLocalLeft, float origBaselineY, float origTextSize,
                float dstTextX, float dstBaselineY, float dstTextSize,
                float f) {
            if (tv == null) return;
            tv.setPivotX(0f);
            tv.setPivotY(0f);
            float targetScale = dstTextSize / Math.max(1f, origTextSize);
            float s = 1f - (1f - targetScale) * f;

            float origAbsTextLeft = origViewX + origTextLocalLeft;
            float currentTextLeft = origAbsTextLeft + (dstTextX - origAbsTextLeft) * f;
            tv.setTranslationX(currentTextLeft - (origViewX + origTextLocalLeft * s));

            float baselineOffset = origBaselineY - origViewY;
            float currentBaselineY = origBaselineY + (dstBaselineY - origBaselineY) * f;
            tv.setTranslationY(currentBaselineY - (origViewY + baselineOffset * s));

            tv.setScaleX(s);
            tv.setScaleY(s);
        }

        /**
         * Morphs AnimatedGradientLayout and SpectrumLayout coordinate space from full screen (0, 0, endW, endH)
         * down to the player card bounds (t.x, t.y, t.w, t.h) so vignettes and spectrum bars match 1:1.
         */
        private void applyBackgroundMorph(@NonNull Target t, int endW, int endH, float f) {
            float bgScaleX = 1f - (1f - (float) t.w / Math.max(1, endW)) * f;
            float bgScaleY = 1f - (1f - (float) t.h / Math.max(1, endH)) * f;
            if (animatedGradientBackground != null) {
                animatedGradientBackground.setPivotX(0f);
                animatedGradientBackground.setPivotY(0f);
                animatedGradientBackground.setTranslationX(t.x * f);
                animatedGradientBackground.setTranslationY(t.y * f);
                animatedGradientBackground.setScaleX(bgScaleX);
                animatedGradientBackground.setScaleY(bgScaleY);
            }
            if (spectrumBackground != null) {
                spectrumBackground.setPivotX(0f);
                spectrumBackground.setPivotY(0f);
                spectrumBackground.setTranslationX(t.x * f);
                spectrumBackground.setTranslationY(t.y * f);
                spectrumBackground.setScaleX(bgScaleX);
                spectrumBackground.setScaleY(bgScaleY);
            }
        }

        /**
         * Slides HeaderMenu up off-screen on dismiss, and down into resting position on show.
         * Does not morph, distort, or scale the header.
         */
        private void applyHeaderMorph(float f) {
            if (headerMenu == null) return;
            float slideDistance = fsOrigin.headerH + Math.max(0, fsOrigin.headerY);
            headerMenu.setTranslationX(0f);
            headerMenu.setTranslationY(-slideDistance * f);
            if (speedButton != null) speedButton.setTranslationY(-slideDistance * f);
            headerMenu.setScaleX(1f);
            headerMenu.setScaleY(1f);
        }

        /**
         * Synchronizes all metadata, progress, drawables, and palette state from FullscreenPlayerView
         * directly into the mirrored MediaPlayerView so that handoff is 100% pixel-identical.
         */
        private void syncToMirroredPlayer(@Nullable MediaPlayerView target) {
            if (target == null) return;
            if (trackTitle != null && target.getTrackTitleView() != null) {
                target.getTrackTitleView().setText(trackTitle.getText());
            }
            if (trackArtist != null && target.getTrackArtistView() != null) {
                target.getTrackArtistView().setText(trackArtist.getText());
            }
            if (albumArt != null && albumArt.getDrawable() != null && target.getAlbumArtView() != null) {
                target.getAlbumArtView().setImageDrawable(albumArt.getDrawable());
            }
            if (progressBar != null && target.getProgressBar() != null) {
                target.getProgressBar().setMax(progressBar.getMax());
                target.getProgressBar().setProgress(progressBar.getProgress());
            }
            if (currentTimeText != null && target.getCurrentTimeTextView() != null) {
                target.getCurrentTimeTextView().setText(currentTimeText.getText());
            }
            if (totalTimeText != null && target.getTotalTimeTextView() != null) {
                target.getTotalTimeTextView().setText(totalTimeText.getText());
            }
            if (playPauseButton != null && target.getPlayPauseButton() != null) {
                target.getPlayPauseButton().setImageDrawable(playPauseButton.getDrawable());
            }
            if (shuffleButton != null && target.getShuffleButton() != null) {
                target.getShuffleButton().setImageDrawable(shuffleButton.getDrawable());
                target.getShuffleButton().setImageTintList(shuffleButton.getImageTintList());
            }
            if (repeatButton != null && target.getRepeatButton() != null) {
                target.getRepeatButton().setImageDrawable(repeatButton.getDrawable());
                target.getRepeatButton().setImageTintList(repeatButton.getImageTintList());
            }
            if (animatedGradientBackground != null && target.getAnimatedGradientBackground() != null) {
                target.getAnimatedGradientBackground().setColorsImmediate(animatedGradientBackground.getCurrentColors());
                target.getAnimatedGradientBackground().setPhase(animatedGradientBackground.getPhase());
            }
        }

        private static void resetViewTransform(@Nullable View v) {
            if (v == null) return;
            v.setTranslationX(0f);
            v.setTranslationY(0f);
            v.setScaleX(1f);
            v.setScaleY(1f);
            v.setPivotX(0f);
            v.setPivotY(0f);
        }

        private void resetAllMorphTransforms() {
            resetViewTransform(animatedGradientBackground);
            resetViewTransform(spectrumBackground);
            resetViewTransform(albumArtContainer);
            if (albumArtContainer != null) {
                albumArtContainer.setCornerRadius(dpToPx(getContext(), 24));
                albumArtContainer.setPivotX(albumArtContainer.getWidth() * 0.5f);
                albumArtContainer.setPivotY(albumArtContainer.getHeight() * 0.5f);
            }
            resetViewTransform(trackTitle);
            resetViewTransform(trackArtist);
            resetViewTransform(progressBar);
            if (progressBar != null) {
                progressBar.setPivotX(0f);
                progressBar.setPivotY(progressBar.getHeight() * 0.5f);
                progressBar.clearMorphDrawWidth();
            }
            resetViewTransform(timeContainer);
            if (totalTimeText != null) {
                totalTimeText.setTranslationX(0f);
                totalTimeText.setTranslationY(0f);
            }
            resetViewTransform(controlContainer);
            resetViewTransform(previousButton);
            resetViewTransform(playPauseButton);
            resetViewTransform(nextButton);
            resetViewTransform(shuffleButton);
            resetViewTransform(repeatButton);
            resetViewTransform(headerMenu);
            resetViewTransform(btnSyncLyrics);
            resetViewTransform(mainPager);
            if (mainPager != null) {
                // Drop any morph offsets first so the pages are re-anchored to their
                // laid-out positions instead of to a half-finished animation frame.
                mainPager.clearPageOffsets();
                for (int i = 0; i < mainPager.getChildCount(); i++) {
                    View page = mainPager.getChildAt(i);
                    if (page != null) {
                        page.setTranslationY(0f);
                        page.setScaleX(1f);
                        page.setScaleY(1f);
                    }
                }
                mainPager.setCurrentPageInstant(mainPager.getCurrentPage());
            }
        }

        private void setMorphLayoutFrozen(boolean frozen) {
            // Playback updates can request layout while text sizes and constraints
            // are being morphed. Defer those requests until the endpoint is reached.
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                suppressLayout(frozen);
                if (mainPager != null) mainPager.suppressLayout(frozen);
                if (mirroredPlayerView != null) mirroredPlayerView.suppressLayout(frozen);
            }
        }
        private void setMorphLayerType(int layerType) {
            if (albumArtContainer != null) albumArtContainer.setLayerType(layerType, null);
            if (trackTitle != null) trackTitle.setLayerType(layerType, null);
            if (trackArtist != null) trackArtist.setLayerType(layerType, null);
            if (progressBar != null) progressBar.setLayerType(layerType, null);
            if (timeContainer != null) timeContainer.setLayerType(layerType, null);
            if (previousButton != null) previousButton.setLayerType(layerType, null);
            if (playPauseButton != null) playPauseButton.setLayerType(layerType, null);
            if (nextButton != null) nextButton.setLayerType(layerType, null);
            if (shuffleButton != null) shuffleButton.setLayerType(layerType, null);
            if (repeatButton != null) repeatButton.setLayerType(layerType, null);
            if (headerMenu != null) headerMenu.setLayerType(layerType, null);
            if (btnSyncLyrics != null && btnSyncLyrics.getVisibility() == VISIBLE) {
                btnSyncLyrics.setLayerType(layerType, null);
            }
        }

        /**
         * iOS / HyperOS container-transform for subpages (Queue, Lyrics, Bio):
         * transforms the frozen pager hierarchy toward the measured embedded viewport
         * and translates to the measured pager origin so the subpage content aligns
         * with MediaPlayerView's subpage inside the card without shifting off-center.
         */
        /**
         * Re-measures the queue list at a different width without waiting for a
         * layout pass, so the rows are laid out for the width they are drawn at.
         */
        private void setQueueListWidth(int widthPx) {
            if (queueRecyclerView == null || widthPx <= 0) return;
            if (queueRecyclerView.getWidth() == widthPx) return;
            final int h = queueRecyclerView.getHeight();
            if (h <= 0) return;
            final int left = queueRecyclerView.getLeft();
            final int top = queueRecyclerView.getTop();
            queueRecyclerView.measure(
                    View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
            queueRecyclerView.layout(left, top, left + widthPx, top + h);
        }

        private void applySubpageContainerMorph(@NonNull Target t, float f) {
            if (mainPager == null) return;

            // Only the visible page moves. Translating the whole pager would drag the
            // parked pages (album art, lyrics, bio) back into the viewport.
            final int curPage = mainPager.getCurrentPage();

            float dx;
            float dy;
            if (t.hasAnchor[curPage] && fsOrigin.hasAnchor[curPage]) {
                if (curPage == 1) {
                    // The queue list is left aligned, so it travels with its left edge.
                    dx = t.anchorLeft[curPage] - fsOrigin.anchorLeft[curPage];
                } else {
                    // Lyrics and bio are centre aligned inside their page. Moving a
                    // full width page by its left edge would push the centred text
                    // off screen and clip it, and it would snap back when the morph
                    // ends. Travel with the centre instead.
                    float miniCenter = (t.anchorLeft[curPage] + t.anchorRight[curPage]) * 0.5f;
                    float fsCenter = (fsOrigin.anchorLeft[curPage] + fsOrigin.anchorRight[curPage]) * 0.5f;
                    dx = miniCenter - fsCenter;
                }
                dy = t.anchorTop[curPage] - fsOrigin.anchorTop[curPage];
                if (curPage == 1) {
                    // The duration and the file extension sit at the right edge of
                    // every row, so they follow the width of the list. The embedded
                    // list is narrower than the full screen one, which would leave
                    // those cells off by the difference in width and snap them
                    // sideways when the morph ends. The list is therefore measured
                    // at the width it has at this point of the morph, so the rows
                    // always match the width they are drawn at.
                    setQueueListWidth(Math.round(fsOrigin.queueListW
                            + (t.queueListW - fsOrigin.queueListW) * f));
                }
            } else if (curPage == 1 && t.hasQueueAnchor && fsOrigin.hasQueueAnchor) {
                // Fallback for the queue when no list anchor could be measured.
                dx = t.queueX - fsOrigin.queueX;
                dy = t.queueY - fsOrigin.queueY;
            } else {
                // Fallback: keep the page centred and anchored to its top edge.
                float miniCenter = (t.hasPager ? t.pagerX : t.x) + (t.hasPager ? t.pagerW : t.w) * 0.5f;
                float fsCenter = fsOrigin.pagerX + fsOrigin.pagerW * 0.5f;
                dx = miniCenter - fsCenter;
                dy = (t.hasPager ? t.pagerY : t.y) - fsOrigin.pagerY;
            }

            // The rows keep their native size; only the page viewport travels.
            mainPager.setPageOffset(curPage, dx * f, dy * f);
        }

        /**
         * Applies Page 0 shared-element morph for fraction {@code f} (used symmetrically by both show and dismiss).
         * Uses uniform scaling on every element so icons and text never stretch or jump in size.
         */
        private void applyPage0ElementMorph(@NonNull Target t, float f, boolean playerCollapsed) {
            // 1. Album Art Container (uniform scale around center pivot + center translation + corner radius)
            if (albumArtContainer != null) {
                albumArtContainer.setPivotX(albumArtContainer.getWidth() * 0.5f);
                albumArtContainer.setPivotY(albumArtContainer.getHeight() * 0.5f);
                float targetScale = Math.min(
                        (float) t.artW / Math.max(1, fsOrigin.artW),
                        (float) t.artH / Math.max(1, fsOrigin.artH));
                float s = 1f - (1f - targetScale) * f;
                albumArtContainer.setTranslationX((t.artCenterX - fsOrigin.artCenterX) * f);
                albumArtContainer.setTranslationY((t.artCenterY - fsOrigin.artCenterY) * f);
                albumArtContainer.setScaleX(s);
                albumArtContainer.setScaleY(s);

                float wantedRadiusPx = fsOrigin.artCornerRadiusPx + (t.artCornerRadiusPx - fsOrigin.artCornerRadiusPx) * f;
                albumArtContainer.setCornerRadius(wantedRadiusPx / Math.max(s, 0.01f));
            }
            if (fullscreenVideoLayer != null && fullscreenVideoLayer.getVisibility() == VISIBLE) {
                float vidW = Math.max(1f, fullscreenVideoLayer.getWidth());
                float vidH = Math.max(1f, fullscreenVideoLayer.getHeight());
                fullscreenVideoLayer.setPivotX(vidW * 0.5f);
                fullscreenVideoLayer.setPivotY(vidH * 0.5f);
                float targetScale = Math.min((float) t.artW / vidW, (float) t.artH / vidH);
                float s = 1f - (1f - targetScale) * f;
                fullscreenVideoLayer.setTranslationX((t.artCenterX - vidW * 0.5f) * f);
                fullscreenVideoLayer.setTranslationY((t.artCenterY - vidH * 0.5f) * f);
                fullscreenVideoLayer.setScaleX(s);
                fullscreenVideoLayer.setScaleY(s);
                fullscreenVideoLayer.setAlpha(playerCollapsed ? Math.max(0.25f, 1f - f * 0.5f) : 1f);
            }

            // 2. Track Title (true text-edge translation + baseline vertical alignment + uniform textSize ratio scale)
            morphTextElement(
                    trackTitle,
                    fsOrigin.titleViewX, fsOrigin.titleViewY,
                    fsOrigin.titleTextLocalLeft, fsOrigin.titleBaselineY, fsOrigin.titleTextSize,
                    t.titleTextX, t.titleBaselineY, t.titleTextSize,
                    f);

            // 3. Track Artist (true text-edge translation + baseline vertical alignment + uniform textSize ratio scale)
            morphTextElement(
                    trackArtist,
                    fsOrigin.artistViewX, fsOrigin.artistViewY,
                    fsOrigin.artistTextLocalLeft, fsOrigin.artistBaselineY, fsOrigin.artistTextSize,
                    t.artistTextX, t.artistBaselineY, t.artistTextSize,
                    f);

            // 4. Progress Bar
            // The bar lays its segments out from the available width, so it is not
            // scaled horizontally. Instead it is drawn at the width it will have at
            // this point of the morph, which keeps the segment layout identical to a
            // real bar of that width and stops the whole bar from rearranging when
            // the morph ends.
            if (progressBar != null) {
                progressBar.setPivotX(0f);
                progressBar.setPivotY(progressBar.getHeight() * 0.5f);
                float targetDx = t.barX - fsOrigin.barX;
                float targetDy = (t.barY + t.barH * 0.5f) - (fsOrigin.barY + fsOrigin.barH * 0.5f);
                progressBar.setTranslationX(targetDx * f);
                progressBar.setTranslationY(targetDy * f);
                progressBar.setScaleX(1f);
                progressBar.setScaleY(1f);
                int drawW = Math.round(fsOrigin.barW + (t.barW - fsOrigin.barW) * f);
                progressBar.setMorphDrawWidth(drawW);
            }

            // 5. Previous / Play-Pause / Next Buttons (drawn-bounds icon scaling with center pivot)
            if (t.hasPlay) {
                morphButtonElement(playPauseButton,
                        fsOrigin.playPivotX, fsOrigin.playPivotY,
                        fsOrigin.playCenterX, fsOrigin.playCenterY, fsOrigin.playDrawnW,
                        t.playCenterX, t.playCenterY, t.playDrawnW, f);
            } else {
                collapseTowardSiblingCenter(playPauseButton,
                        fsOrigin.playPivotX, fsOrigin.playPivotY,
                        fsOrigin.playCenterX, fsOrigin.playCenterY,
                        t.playCenterX, t.playCenterY, f);
            }

            if (t.hasPrev) {
                morphButtonElement(previousButton,
                        fsOrigin.prevPivotX, fsOrigin.prevPivotY,
                        fsOrigin.prevCenterX, fsOrigin.prevCenterY, fsOrigin.prevDrawnW,
                        t.prevCenterX, t.prevCenterY, t.prevDrawnW, f);
            } else {
                collapseTowardSiblingCenter(previousButton,
                        fsOrigin.prevPivotX, fsOrigin.prevPivotY,
                        fsOrigin.prevCenterX, fsOrigin.prevCenterY,
                        t.playCenterX, t.playCenterY, f);
            }

            if (t.hasNext) {
                morphButtonElement(nextButton,
                        fsOrigin.nextPivotX, fsOrigin.nextPivotY,
                        fsOrigin.nextCenterX, fsOrigin.nextCenterY, fsOrigin.nextDrawnW,
                        t.nextCenterX, t.nextCenterY, t.nextDrawnW, f);
            } else {
                collapseTowardSiblingCenter(nextButton,
                        fsOrigin.nextPivotX, fsOrigin.nextPivotY,
                        fsOrigin.nextCenterX, fsOrigin.nextCenterY,
                        t.playCenterX, t.playCenterY, f);
            }

            // 6. Shuffle & Repeat
            if (t.hasShuffle) {
                morphButtonElement(shuffleButton,
                        fsOrigin.shufflePivotX, fsOrigin.shufflePivotY,
                        fsOrigin.shuffleCenterX, fsOrigin.shuffleCenterY, fsOrigin.shuffleDrawnW,
                        t.shuffleCenterX, t.shuffleCenterY, t.shuffleDrawnW, f);
            } else {
                collapseTowardSiblingCenter(shuffleButton,
                        fsOrigin.shufflePivotX, fsOrigin.shufflePivotY,
                        fsOrigin.shuffleCenterX, fsOrigin.shuffleCenterY,
                        t.playCenterX, t.playCenterY, f);
            }

            if (t.hasRepeat) {
                morphButtonElement(repeatButton,
                        fsOrigin.repeatPivotX, fsOrigin.repeatPivotY,
                        fsOrigin.repeatCenterX, fsOrigin.repeatCenterY, fsOrigin.repeatDrawnW,
                        t.repeatCenterX, t.repeatCenterY, t.repeatDrawnW, f);
            } else {
                collapseTowardSiblingCenter(repeatButton,
                        fsOrigin.repeatPivotX, fsOrigin.repeatPivotY,
                        fsOrigin.repeatCenterX, fsOrigin.repeatCenterY,
                        t.playCenterX, t.playCenterY, f);
            }

            // 7. Time Row
            if (timeContainer != null) {
                if (!playerCollapsed && t.hasTime) {
                    timeContainer.setPivotX(0f);
                    timeContainer.setPivotY(0f);
                    // Anchor on the current time label itself. The embedded card puts
                    // the time labels straight into its content, the full screen view
                    // wraps them in a container, so the container and the label do not
                    // share an origin. Using the container origin here moved the
                    // labels by the difference between the two.
                    final float tx = (t.curTimeX - fsOrigin.curTimeX) * f;
                    timeContainer.setTranslationX(tx);
                    timeContainer.setTranslationY((t.curTimeY - fsOrigin.curTimeY) * f);
                    timeContainer.setScaleX(1f);
                    timeContainer.setScaleY(1f);
                    // The total time sits at the far end of the row, so it follows the
                    // width of the row. The embedded card is narrower than the full
                    // screen view, which left the total time short of its target and
                    // made it snap sideways when the morph ended.
                    if (totalTimeText != null) {
                        totalTimeText.setTranslationX(
                                (t.totTimeRight - fsOrigin.totTimeRight) * f - tx);
                        totalTimeText.setTranslationY(0f);
                    }
                } else {
                    float targetBottomY = t.y + t.h + fsOrigin.timeH;
                    timeContainer.setTranslationY((targetBottomY - fsOrigin.timeY) * f);
                }
            }
        }

        /**
         * Debug-only frame logger and end-state assertion checker.
         */
        private void logAndVerifyMorphFrame(float f, @NonNull Target t) {
            if (!DEBUG_MORPH && !Log.isLoggable(TAG_MORPH, Log.DEBUG)) return;

            boolean targetDrifted = !prevTargetRect.isEmpty() && (
                    Math.abs(t.x - prevTargetRect.left) > 1 ||
                    Math.abs(t.y - prevTargetRect.top) > 1 ||
                    Math.abs((t.x + t.w) - prevTargetRect.right) > 1 ||
                    Math.abs((t.y + t.h) - prevTargetRect.bottom) > 1);
            prevTargetRect.set(t.x, t.y, t.x + t.w, t.y + t.h);

            float artScale = albumArtContainer != null ? albumArtContainer.getScaleX() : 1f;
            float artTx = albumArtContainer != null ? albumArtContainer.getTranslationX() : 0f;
            float artTy = albumArtContainer != null ? albumArtContainer.getTranslationY() : 0f;

            Log.d(TAG_MORPH, String.format(Locale.US,
                    "f=%.3f target=[%d,%d,%d,%d] bounds=[%d,%d,%d,%d] artScale=%.3f artTrans=(%.1f,%.1f)%s",
                    f,
                    t.x, t.y, t.x + t.w, t.y + t.h,
                    currentBounds.left, currentBounds.top, currentBounds.right, currentBounds.bottom,
                    artScale, artTx, artTy,
                    targetDrifted ? " [TARGET_DRIFT > 1px]" : ""));

            if (f >= 0.999f) {
                int boundsDiff = Math.max(
                        Math.max(Math.abs(currentBounds.left - t.x), Math.abs(currentBounds.top - t.y)),
                        Math.max(Math.abs(currentBounds.right - (t.x + t.w)), Math.abs(currentBounds.bottom - (t.y + t.h))));
                int scaledArtW = Math.round(fsOrigin.artW * artScale);
                float expectedCorner = dpToPx(getContext(), 20);
                if (boundsDiff > 1 || Math.abs(scaledArtW - t.artW) > 1 || Math.abs(currentCornerRadius - expectedCorner) > 1f) {
                    Log.w(TAG_MORPH, String.format(Locale.US,
                            "End-state mismatch at f=1: boundsDiff=%dpx scaledArtW=%d vs %d corner=%.1f vs %.1f",
                            boundsDiff, scaledArtW, t.artW, currentCornerRadius, expectedCorner));
                }
            }
        }

        public void dismiss() {
            if (!isOpen) return;
            setVideoChromeHidden(false, false);
            restoreOrientationIfNeeded();
            isOpen = false;
            if (mirroredPlayerView != null) {
                mirroredPlayerView.rememberAfterFullscreen();
                mirroredPlayerView.post(mirroredPlayerView::notifyPresentationChanged);
            }

            final ViewGroup decorView = (ViewGroup) getParent();
            if (decorView == null) return;

            // Take the card over before anything is cancelled. The morph that is
            // running sees that it is no longer the one in charge, so it does not
            // tidy up after the one that replaces it.
            morphGeneration++;

            if (activeDismissAnimator != null && activeDismissAnimator.isRunning()) {
                activeDismissAnimator.cancel();
            }
            if (activeDismissSpring != null && activeDismissSpring.isRunning()) {
                activeDismissSpring.cancel();
            }

            final int activePage = mainPager != null ? mainPager.getCurrentPage() : 0;
            final boolean playerCollapsed = mirroredPlayerView == null || mirroredPlayerView.isProgressCollapsed();

            // 1. Freeze underlying scroll/fling and prepare mirroredPlayerView BEFORE pre-draw measurement.
            //    Do not mutate mirroredPlayerView's page, visibility, or layout params during the animation.
            if (mirroredPlayerView != null) {
                stopUnderlyingScroll(mirroredPlayerView);

                // Sync state to mirroredPlayerView BEFORE layout pre-draw and coordinate capture
                syncToMirroredPlayer(mirroredPlayerView);

                // Sync overlay gradient palette and contrast theme to mirroredPlayerView before starting
                if (mirroredPlayerView.getAnimatedGradientBackground() != null && animatedGradientBackground != null) {
                    animatedGradientBackground.setColorsImmediate(
                            mirroredPlayerView.getAnimatedGradientBackground().getCurrentColors());
                    animatedGradientBackground.setPhase(
                            mirroredPlayerView.getAnimatedGradientBackground().getPhase());
                    applyContrastTheme(mirroredPlayerView.getAnimatedGradientBackground().isLightBackground());
                }

                ViewParent p = mirroredPlayerView.getParent();
                while (p instanceof View) {
                    View pv = (View) p;
                    if (pv.getTag() != null && pv.getTag().getClass().getSimpleName().contains("PlayerLayoutState")) {
                        pv.setVisibility(VISIBLE);
                        break;
                    }
                    p = p.getParent();
                }

                if (mirroredPlayerView.getMainPager() != null) {
                    if (playerCollapsed) {
                        // Collapsed MediaPlayerView forces page 0 and WRAP_CONTENT; never sync it to page 1..3
                        mirroredPlayerView.getMainPager().setCurrentPageInstant(0);
                    } else {
                        mirroredPlayerView.getMainPager().setCurrentPageInstant(activePage);
                    }
                }

                if (!playerCollapsed && activePage == 2 && lyricsView != null && mirroredPlayerView.getLyricsView() != null) {
                    int activeLine = lyricsView.getActiveLineIndex();
                    if (activeLine >= 0) {
                        mirroredPlayerView.getLyricsView().setActiveLine(activeLine, false);
                        mirroredPlayerView.getLyricsView().scrollToActiveLineInstant(activeLine);
                    }
                }

                // Keep mirroredPlayerView INVISIBLE during morph so it does not ghost/shine through the translucent overlay
                mirroredPlayerView.setVisibility(INVISIBLE);
                mirroredPlayerView.setAlpha(1f);
            }

            // Block touch on the overlay immediately
            setClickable(true);
            setOnTouchListener((v, event) -> true);

            final int endW = getWidth() > 0 ? getWidth() : decorView.getWidth();
            final int endH = getHeight() > 0 ? getHeight() : decorView.getHeight();

            // 2. Wait one layout/pre-draw pass so mirroredPlayerView's bounds and child positions are settled
            Runnable startMorphOut = () -> {
                resetAllMorphTransforms();
                prevTargetRect.setEmpty();


                // Measure resting fullscreen coordinates once after resetting transforms to 0/1
                // Pin any marquee scroll so the text anchors describe what is rendered.
                freezeMarquees();
                freezeLyricsAutoScroll();
                syncQueueScrollOffset();
                captureFullscreenOrigin(decorView, fsOrigin);
                resolveTarget(decorView, liveTarget);

                if (animatedGradientBackground != null && playerCollapsed) {
                    animatedGradientBackground.setVignetteMode(AnimatedGradientLayout.VignetteMode.COLLAPSED);
                }
                if (albumArtContainer != null) {
                    albumArtContainer.setPivotX(albumArtContainer.getWidth() * 0.5f);
                    albumArtContainer.setPivotY(albumArtContainer.getHeight() * 0.5f);
                }
                if (trackTitle != null) {
                    trackTitle.setPivotX(0f);
                    trackTitle.setPivotY(0f);
                }
                if (trackArtist != null) {
                    trackArtist.setPivotX(0f);
                    trackArtist.setPivotY(0f);
                }
                if (progressBar != null) {
                    progressBar.setPivotX(0f);
                    progressBar.setPivotY(progressBar.getHeight() * 0.5f);
                }
                if (previousButton != null) {
                    previousButton.setPivotX(previousButton.getWidth() * 0.5f);
                    previousButton.setPivotY(previousButton.getHeight() * 0.5f);
                }
                if (playPauseButton != null) {
                    playPauseButton.setPivotX(playPauseButton.getWidth() * 0.5f);
                    playPauseButton.setPivotY(playPauseButton.getHeight() * 0.5f);
                }
                if (nextButton != null) {
                    nextButton.setPivotX(nextButton.getWidth() * 0.5f);
                    nextButton.setPivotY(nextButton.getHeight() * 0.5f);
                }
                if (shuffleButton != null) {
                    shuffleButton.setPivotX(shuffleButton.getWidth() * 0.5f);
                    shuffleButton.setPivotY(shuffleButton.getHeight() * 0.5f);
                }
                if (repeatButton != null) {
                    repeatButton.setPivotX(repeatButton.getWidth() * 0.5f);
                    repeatButton.setPivotY(repeatButton.getHeight() * 0.5f);
                }
                if (timeContainer != null) {
                    timeContainer.setPivotX(0f);
                    timeContainer.setPivotY(0f);
                }
                if (btnSyncLyrics != null) {
                    btnSyncLyrics.setPivotX(btnSyncLyrics.getWidth() * 0.5f);
                    btnSyncLyrics.setPivotY(btnSyncLyrics.getHeight() * 0.5f);
                }
                if (mainPager != null) {
                    mainPager.setPivotX(0f);
                    mainPager.setPivotY(0f);
                }

                // If dismissing from subpage (1..3) into collapsed MediaPlayerView (Page 0), prepare Option 2
                // slide-out reveal: active subpage slides out while Page 0 rises into the shrinking card.
                final View page0View = (mainPager != null && mainPager.getChildCount() > 0)
                        ? mainPager.getChildAt(0) : null;
                final View activeSubpageView = (activePage > 0 && mainPager != null && activePage < mainPager.getChildCount())
                        ? mainPager.getChildAt(activePage) : null;
                if (activePage > 0 && playerCollapsed && page0View != null) {
                    page0View.setVisibility(VISIBLE);
                    // Offsets live on the pager so a layout pass cannot re-anchor the
                    // pages and make them jump while the morph is running. Page 0 is
                    // parked one page-width away, so it is pulled back to x = 0 first.
                    mainPager.setPageOffset(0, mainPager.getPageOriginOffsetX(0), endH - liveTarget.y);
                }

                setMorphLayoutFrozen(true);
                setMorphLayerType(LAYER_TYPE_HARDWARE);

                currentBounds.set(0, 0, endW, endH);
                currentCornerRadius = 0f;
                setClipToOutline(true);
                invalidateOutline();

                final float targetOverlayCornerRadius = dpToPx(getContext(), 20);

                // Take over from whatever is moving the card now. The morph that
                // was running is cancelled and left to finish nothing, and this
                // one carries on from the place the card has reached.
                final int generation = ++morphGeneration;
                if (activeDismissAnimator != null) {
                    activeDismissAnimator.cancel();
                    activeDismissAnimator = null;
                }
                if (activeDismissSpring != null) {
                    activeDismissSpring.cancel();
                    activeDismissSpring = null;
                }

                ValueAnimator anim = ValueAnimator.ofFloat(1f - morphProgress, 1f);
                // The part of the way that is left decides how long the move
                // takes, so turning around halfway does not take as long as the
                // whole trip.
                final float remaining = Math.max(0.05f, morphProgress);
                anim.setDuration(Math.max(120L, (long) (360f * remaining)));
                anim.setInterpolator(new PathInterpolator(0.35f, 0.0f, 0.15f, 1.0f));
                activeDismissAnimator = anim;

                anim.addUpdateListener(animation -> {
                    final float f = (float) animation.getAnimatedValue();
                    morphProgress = 1f - f;
                    // Destination geometry remains fixed throughout this morph.
                    final Target t = liveTarget;

                    // 1. Shrinking card outline bounds & 20dp glass wrapper corner radius
                    currentBounds.left = Math.round(t.x * f);
                    currentBounds.top = Math.round(t.y * f);
                    currentBounds.right = Math.round(endW - (endW - (t.x + t.w)) * f);
                    currentBounds.bottom = Math.round(endH - (endH - (t.y + t.h)) * f);
                    currentCornerRadius = targetOverlayCornerRadius * f;
                    invalidateOutline();

                    // 2. Background vignette and spectrum morph
                    applyBackgroundMorph(t, endW, endH, f);

                    // 3. HeaderMenu morph (slide only)
                    applyHeaderMorph(f);

                    // 4. Sync-lyrics floating button scales uniformly to 0 around its center
                    if (btnSyncLyrics != null && btnSyncLyrics.getVisibility() == VISIBLE) {
                        float syncScale = Math.max(0f, 1f - f);
                        btnSyncLyrics.setScaleX(syncScale);
                        btnSyncLyrics.setScaleY(syncScale);
                    }

                    // 5. Shared-element and subpage container morph
                    if (activePage == 0) {
                        applyPage0ElementMorph(t, f, playerCollapsed);
                    } else if (playerCollapsed) {
                        if (activeSubpageView != null && mainPager != null) {
                            // The active subpage slides up and out of the viewport.
                            mainPager.setPageOffset(activePage, 0f, -endH * f);
                        }
                        if (page0View != null && mainPager != null) {
                            // Page 0 rises from below into the shrinking card.
                            mainPager.setPageOffset(0, mainPager.getPageOriginOffsetX(0), (1f - f) * (endH - t.y));
                            applyPage0ElementMorph(t, f, true);
                        }
                    } else {
                        applySubpageContainerMorph(t, f);
                    }

                    logAndVerifyMorphFrame(f, t);
                });

                anim.addListener(new AnimatorListenerAdapter() {
                    private void finishAnimation() {
                        // A newer morph took over while this one was running, so
                        // it owns the card now.
                        if (generation != morphGeneration) return;
                        if (activeDismissAnimator == anim) activeDismissAnimator = null;

                        // Apply exact final frame state at f=1
                        // Use the endpoint captured before animation; never chase a moving layout.
                        final Target t = liveTarget;
                        currentBounds.set(t.x, t.y, t.x + t.w, t.y + t.h);
                        currentCornerRadius = targetOverlayCornerRadius;
                        if (activePage == 0 || playerCollapsed) {
                            applyPage0ElementMorph(t, 1f, playerCollapsed);
                        }
                        applyBackgroundMorph(t, endW, endH, 1f);
                        applyHeaderMorph(1f);

                        // Sync state to mirroredPlayerView before revealing it
                        syncToMirroredPlayer(mirroredPlayerView);

                        if (mirroredPlayerView != null) {
                            mirroredPlayerView.setVisibility(VISIBLE);
                            mirroredPlayerView.setAlpha(1f);
                        }
                        restoreMarquees();
                        restoreLyricsAutoScroll();
                        // The queue list was measured at the embedded width during the
                        // morph. Put it back to the full screen width so the next morph
                        // measures the correct target.
                        if (fsOrigin.queueListW > 0) setQueueListWidth(fsOrigin.queueListW);

                        setMorphLayoutFrozen(false);
                        setVisibility(GONE);
                        setOnTouchListener(null);
                        setClickable(false);
                        setMorphLayerType(LAYER_TYPE_NONE);

                        if (getParent() != null) {
                            ((ViewGroup) getParent()).removeView(FullscreenPlayerView.this);
                            if (mirroredPlayerView != null) mirroredPlayerView.refreshMediaVisual();
                        }
                    }

                    @Override
                    public void onAnimationEnd(Animator animation) {
                        finishAnimation();
                    }

                    @Override
                    public void onAnimationCancel(Animator animation) {
                        finishAnimation();
                    }
                });
                anim.start();
            };

            if (mirroredPlayerView != null && mirroredPlayerView.getViewTreeObserver().isAlive()) {
                final ViewTreeObserver.OnPreDrawListener[] listenerRef = new ViewTreeObserver.OnPreDrawListener[1];
                listenerRef[0] = new ViewTreeObserver.OnPreDrawListener() {
                    @Override
                    public boolean onPreDraw() {
                        if (mirroredPlayerView != null && mirroredPlayerView.getViewTreeObserver().isAlive()) {
                            mirroredPlayerView.getViewTreeObserver().removeOnPreDrawListener(listenerRef[0]);
                        }
                        startMorphOut.run();
                        return true;
                    }
                };
                mirroredPlayerView.getViewTreeObserver().addOnPreDrawListener(listenerRef[0]);
                mirroredPlayerView.invalidate();
            } else {
                post(startMorphOut);
            }
        }

        private boolean isGalleryVideoGestures() {
            return mirroredPlayerView != null && mirroredPlayerView.isGalleryVideoGesturesEnabled();
        }

        private void setVideoChromeHidden(boolean hidden, boolean animate) {
            if (videoChromeHidden == hidden && animate) return;
            videoChromeHidden = hidden;
            updateSpeedButton();

            if (headerMenu != null) {
                headerMenu.animate().cancel();
                if (hidden) {
                    if (animate) {
                        int h = headerMenu.getHeight() > 0 ? headerMenu.getHeight() : dpToPx(getContext(), 96f);
                        headerMenu.animate()
                                .alpha(0f)
                                .translationY(-h)
                                .setDuration(200)
                                .withEndAction(() -> {
                                    if (videoChromeHidden && headerMenu != null) {
                                        headerMenu.setVisibility(INVISIBLE);
                                    }
                                })
                                .start();
                    } else {
                        headerMenu.setAlpha(0f);
                        headerMenu.setVisibility(INVISIBLE);
                    }
                } else {
                    headerMenu.setVisibility(VISIBLE);
                    if (animate) {
                        headerMenu.animate()
                                .alpha(1f)
                                .translationY(0f)
                                .setDuration(200)
                                .start();
                    } else {
                        headerMenu.setAlpha(1f);
                        headerMenu.setTranslationY(0f);
                    }
                }
            }

            if (mainPager != null) {
                mainPager.animate().cancel();
                if (hidden) {
                    if (animate) {
                        mainPager.animate()
                                .alpha(0f)
                                .setDuration(200)
                                .withEndAction(() -> {
                                    if (videoChromeHidden && mainPager != null) {
                                        mainPager.setVisibility(INVISIBLE);
                                    }
                                })
                                .start();
                    } else {
                        mainPager.setAlpha(0f);
                        mainPager.setVisibility(INVISIBLE);
                    }
                } else {
                    mainPager.setVisibility(VISIBLE);
                    if (animate) {
                        mainPager.animate()
                                .alpha(1f)
                                .setDuration(200)
                                .start();
                    } else {
                        mainPager.setAlpha(1f);
                    }
                }
            }

            applyStatusBarVisibility(!hidden);
        }

        private void applyStatusBarVisibility(boolean show) {
            Activity activity = resolveHostActivity(getContext());
            if (activity == null || activity.getWindow() == null) return;
            View decor = activity.getWindow().getDecorView();
            androidx.core.view.WindowInsetsControllerCompat controller =
                    androidx.core.view.WindowCompat.getInsetsController(activity.getWindow(), decor);
            if (controller != null) {
                controller.setSystemBarsBehavior(
                        androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                if (show) {
                    controller.show(androidx.core.view.WindowInsetsCompat.Type.statusBars());
                } else {
                    controller.hide(androidx.core.view.WindowInsetsCompat.Type.statusBars());
                }
            }
        }

        private void switchToCompactModeFromVideo() {
            if (!isOpen) return;
            setVideoChromeHidden(false, false);
            resetVideoDragDismiss(false);
            if (mirroredPlayerView != null) {
                mirroredPlayerView.prepareForCompactReturn();
            }
            dismiss();
        }

        public void dismissImmediate() {
            if (!isOpen) return;
            setVideoChromeHidden(false, false);
            restoreOrientationIfNeeded();
            isOpen = false;
            if (mirroredPlayerView != null) {
                mirroredPlayerView.rememberAfterFullscreen();
                mirroredPlayerView.post(mirroredPlayerView::notifyPresentationChanged);
            }
            isVideoDraggingDismiss = false;
            isVideoDraggingHorizontal = false;
            morphGeneration++;
            if (activeDismissAnimator != null && activeDismissAnimator.isRunning()) {
                activeDismissAnimator.cancel();
            }
            if (activeDismissSpring != null && activeDismissSpring.isRunning()) {
                activeDismissSpring.cancel();
            }
            resetVideoDragDismiss(false);
            if (fullscreenVideoLayer != null) {
                fullscreenVideoLayer.animate().cancel();
                fullscreenVideoLayer.setTranslationX(0f);
            }
            setMorphLayoutFrozen(false);
            setVisibility(GONE);
            setOnTouchListener(null);
            setClickable(false);
            setMorphLayerType(LAYER_TYPE_NONE);
            if (getParent() instanceof ViewGroup) {
                ((ViewGroup) getParent()).removeView(this);
            }
            if (mirroredPlayerView != null) {
                mirroredPlayerView.setVisibility(VISIBLE);
                mirroredPlayerView.setAlpha(1f);
                mirroredPlayerView.refreshMediaVisual();
            }
        }

        private void setupSwipeToDismiss() {
            swipeDismissGestureDetector = new GestureDetector(getContext(), new GestureDetector.SimpleOnGestureListener() {
                @Override
                public boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY) {
                    if (e1 == null || e2 == null || isVisualPlayback()) return false;
                    float diffY = e2.getY() - e1.getY();
                    float diffX = e2.getX() - e1.getX();
                    if (diffY > 150 && Math.abs(velocityY) > 150 && Math.abs(diffY) > Math.abs(diffX)) {
                        if (mainPager != null && mainPager.getCurrentPage() == 0) {
                            dismiss();
                            return true;
                        }
                    }
                    return false;
                }
            });

            videoTapGestureDetector = new GestureDetector(getContext(), new GestureDetector.SimpleOnGestureListener() {
                @Override
                public boolean onSingleTapConfirmed(MotionEvent e) {
                    if (isOpen && isVisualPlayback()
                            && !videoTouchOnControl && !isVideoDraggingDismiss && !isVideoDraggingHorizontal) {
                        setVideoChromeHidden(!videoChromeHidden, true);
                        return true;
                    }
                    return false;
                }

                @Override
                public boolean onDoubleTap(MotionEvent e) {
                    if (isOpen && isVisualPlayback()
                            && !videoTouchOnControl && !isVideoDraggingDismiss && !isVideoDraggingHorizontal) {
                        if (mirroredPlayerView != null) mirroredPlayerView.prepareForExpandReturn();
                        dismiss();
                        return true;
                    }
                    return false;
                }
            });
        }

        private boolean isPointInsideView(@Nullable View view, float rawX, float rawY) {
            if (view == null || view.getVisibility() != VISIBLE) return false;
            int[] loc = new int[2];
            view.getLocationOnScreen(loc);
            return rawX >= loc[0] && rawX <= loc[0] + view.getWidth()
                    && rawY >= loc[1] && rawY <= loc[1] + view.getHeight();
        }

        private boolean isTouchOnInteractiveControl(MotionEvent ev) {
            if (videoChromeHidden) return false;
            float rx = ev.getRawX();
            float ry = ev.getRawY();
            return isPointInsideView(headerMenu, rx, ry)
                    || isPointInsideView(speedButton, rx, ry)
                    || isPointInsideView(progressBar, rx, ry)
                    || isPointInsideView(controlContainer, rx, ry)
                    || isPointInsideView(playPauseButton, rx, ry)
                    || isPointInsideView(nextButton, rx, ry)
                    || isPointInsideView(previousButton, rx, ry)
                    || isPointInsideView(shuffleButton, rx, ry)
                    || isPointInsideView(repeatButton, rx, ry);
        }

        private void recycleVideoVelocityTracker() {
            if (videoDragVelocityTracker != null) {
                videoDragVelocityTracker.recycle();
                videoDragVelocityTracker = null;
            }
        }

        private void resetVideoDragDismiss(boolean animate) {
            isVideoDraggingDismiss = false;
            isVideoDraggingHorizontal = false;
            if (animate) {
                animate()
                        .translationX(0f)
                        .translationY(0f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(1f)
                        .setDuration(180)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator())
                        .start();
            } else {
                animate().cancel();
                setTranslationX(0f);
                setTranslationY(0f);
                setScaleX(1f);
                setScaleY(1f);
                setAlpha(1f);
            }
        }

        private void dismissVideoBySwipeDown() {
            if (!isOpen) return;
            setVideoChromeHidden(false, false);
            restoreOrientationIfNeeded();
            isOpen = false;
            if (mirroredPlayerView != null) {
                mirroredPlayerView.rememberAfterFullscreen();
                mirroredPlayerView.post(mirroredPlayerView::notifyPresentationChanged);
            }
            isVideoDraggingDismiss = false;
            isVideoDraggingHorizontal = false;
            morphGeneration++;
            if (activeDismissAnimator != null && activeDismissAnimator.isRunning()) {
                activeDismissAnimator.cancel();
            }
            if (activeDismissSpring != null && activeDismissSpring.isRunning()) {
                activeDismissSpring.cancel();
            }
            setClickable(true);
            setOnTouchListener((v, event) -> true);
            float targetY = Math.max(getHeight() * 0.65f, dpToPx(getContext(), 280f));
            animate()
                    .translationY(targetY)
                    .scaleX(0.78f)
                    .scaleY(0.78f)
                    .alpha(0f)
                    .setDuration(200)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator())
                    .withEndAction(() -> {
                        resetVideoDragDismiss(false);
                        setMorphLayoutFrozen(false);
                        setVisibility(GONE);
                        setOnTouchListener(null);
                        setClickable(false);
                        setMorphLayerType(LAYER_TYPE_NONE);
                        if (getParent() instanceof ViewGroup) {
                            ((ViewGroup) getParent()).removeView(FullscreenPlayerView.this);
                        }
                        if (mirroredPlayerView != null) {
                            mirroredPlayerView.dismissVisualPlayback();
                        }
                    })
                    .start();
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            if (isOpen && isVisualPlayback() && (mainPager == null || mainPager.getCurrentPage() == 0)) {
                final boolean galleryGestures = isGalleryVideoGestures();
                int action = ev.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    videoDragStartX = ev.getRawX();
                    videoDragStartY = ev.getRawY();
                    isVideoDraggingDismiss = false;
                    isVideoDraggingHorizontal = false;
                    videoTouchMoved = false;
                    videoTouchOnControl = isTouchOnInteractiveControl(ev);
                    recycleVideoVelocityTracker();
                    if (!videoTouchOnControl) {
                        videoDragVelocityTracker = android.view.VelocityTracker.obtain();
                        videoDragVelocityTracker.addMovement(ev);
                    }
                }

                if (!videoTouchOnControl && videoTapGestureDetector != null
                        && !isVideoDraggingDismiss && !isVideoDraggingHorizontal) {
                    videoTapGestureDetector.onTouchEvent(ev);
                }

                if (action == MotionEvent.ACTION_POINTER_DOWN) {
                    if (isVideoDraggingDismiss) {
                        resetVideoDragDismiss(true);
                    }
                    if (isVideoDraggingHorizontal && fullscreenVideoLayer != null) {
                        fullscreenVideoLayer.animate().translationX(0f).setDuration(150).start();
                        isVideoDraggingHorizontal = false;
                    }
                    videoTouchMoved = true;
                    recycleVideoVelocityTracker();
                } else if (action == MotionEvent.ACTION_MOVE && ev.getPointerCount() == 1 && !videoTouchOnControl) {
                    if (videoDragVelocityTracker != null) videoDragVelocityTracker.addMovement(ev);
                    float dx = ev.getRawX() - videoDragStartX;
                    float dy = ev.getRawY() - videoDragStartY;
                    float slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
                    if (Math.abs(dx) > slop || Math.abs(dy) > slop) {
                        videoTouchMoved = true;
                    }
                    if (!isVideoDraggingDismiss && !isVideoDraggingHorizontal) {
                        if (dy > slop * 1.5f && dy > Math.abs(dx) * 1.25f) {
                            isVideoDraggingDismiss = true;
                            MotionEvent cancel = MotionEvent.obtain(ev);
                            cancel.setAction(MotionEvent.ACTION_CANCEL);
                            super.dispatchTouchEvent(cancel);
                            cancel.recycle();
                        } else if (galleryGestures && Math.abs(dx) > slop * 1.5f && Math.abs(dx) > Math.abs(dy) * 1.25f) {
                            isVideoDraggingHorizontal = true;
                            MotionEvent cancel = MotionEvent.obtain(ev);
                            cancel.setAction(MotionEvent.ACTION_CANCEL);
                            super.dispatchTouchEvent(cancel);
                            cancel.recycle();
                        }
                    }
                    if (isVideoDraggingDismiss) {
                        float clampedDy = Math.max(0f, dy);
                        float h = Math.max(1f, getHeight());
                        float progress = Math.min(1f, clampedDy / (h * 0.45f));
                        float scale = 1f - progress * 0.22f;
                        setTranslationX(dx * 0.35f);
                        setTranslationY(clampedDy);
                        setScaleX(scale);
                        setScaleY(scale);
                        setAlpha(Math.max(0.25f, 1f - progress * 0.7f));
                        return true;
                    }
                    if (isVideoDraggingHorizontal) {
                        if (fullscreenVideoLayer != null) {
                            fullscreenVideoLayer.setTranslationX(dx * 0.38f);
                        }
                        return true;
                    }
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    if (isVideoDraggingDismiss) {
                        float dy = Math.max(0f, ev.getRawY() - videoDragStartY);
                        float yVel = 0f;
                        if (videoDragVelocityTracker != null) {
                            videoDragVelocityTracker.addMovement(ev);
                            videoDragVelocityTracker.computeCurrentVelocity(1000);
                            yVel = videoDragVelocityTracker.getYVelocity();
                        }
                        recycleVideoVelocityTracker();
                        isVideoDraggingDismiss = false;
                        float threshold = dpToPx(getContext(), 110f);
                        if (action == MotionEvent.ACTION_UP && (dy > threshold || yVel > 800f)) {
                            if (galleryGestures) {
                                switchToCompactModeFromVideo();
                            } else {
                                dismissVideoBySwipeDown();
                            }
                        } else {
                            resetVideoDragDismiss(true);
                        }
                        return true;
                    }
                    if (isVideoDraggingHorizontal) {
                        float dx = ev.getRawX() - videoDragStartX;
                        float xVel = 0f;
                        if (videoDragVelocityTracker != null) {
                            videoDragVelocityTracker.addMovement(ev);
                            videoDragVelocityTracker.computeCurrentVelocity(1000);
                            xVel = videoDragVelocityTracker.getXVelocity();
                        }
                        recycleVideoVelocityTracker();
                        isVideoDraggingHorizontal = false;
                        float hThreshold = dpToPx(getContext(), 64f);
                        boolean committed = action == MotionEvent.ACTION_UP
                                && (Math.abs(dx) > hThreshold || Math.abs(xVel) > 600f);
                        if (fullscreenVideoLayer != null) {
                            fullscreenVideoLayer.animate()
                                    .translationX(0f)
                                    .setDuration(180)
                                    .setInterpolator(new android.view.animation.DecelerateInterpolator())
                                    .start();
                        }
                        if (committed && mirroredPlayerView != null) {
                            int direction = dx < 0 ? 1 : -1; // Swipe left -> next, swipe right -> previous
                            mirroredPlayerView.dispatchMediaSwipeNavigate(direction);
                        }
                        return true;
                    }
                    recycleVideoVelocityTracker();
                }
            }
            return super.dispatchTouchEvent(ev);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            if (swipeDismissGestureDetector != null) {
                swipeDismissGestureDetector.onTouchEvent(ev);
            }
            return super.onInterceptTouchEvent(ev);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (isOpen && isVisualPlayback() && event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                return true;
            }
            if (swipeDismissGestureDetector != null && swipeDismissGestureDetector.onTouchEvent(event)) {
                return true;
            }
            return super.onTouchEvent(event);
        }

        public boolean isOpen() {
            return isOpen;
        }

        public void setLandscapeVideoDetected(boolean detected) {
            if (btnHeaderRotate != null) {
                btnHeaderRotate.setVisibility(detected ? VISIBLE : GONE);
            }
            if (!detected && isLandscapeMode) {
                restoreOrientationIfNeeded();
            }
        }

        private void toggleLandscapeMode() {
            Activity activity = resolveHostActivity(getContext());
            if (activity == null) return;
            if (!isLandscapeMode) {
                savedRequestedOrientation = activity.getRequestedOrientation();
                isLandscapeMode = true;
                activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            } else {
                restoreOrientationIfNeeded();
            }
        }

        private void restoreOrientationIfNeeded() {
            if (!isLandscapeMode) return;
            isLandscapeMode = false;
            Activity activity = resolveHostActivity(getContext());
            if (activity != null) {
                activity.setRequestedOrientation(savedRequestedOrientation);
            }
        }

        @Nullable
        private static Activity resolveHostActivity(@Nullable Context ctx) {
            while (ctx instanceof ContextWrapper) {
                if (ctx instanceof Activity) return (Activity) ctx;
                ctx = ((ContextWrapper) ctx).getBaseContext();
            }
            return null;
        }

        public PagerLayout getMainPager() {
            return mainPager;
        }

        public LyricsView getLyricsView() {
            return lyricsView;
        }

        public AnimatedGradientLayout getAnimatedGradientBackground() {
            return animatedGradientBackground;
        }

        @Override
        public boolean dispatchKeyEvent(KeyEvent event) {
            if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                if (event.getAction() == KeyEvent.ACTION_UP) {
                    handleNavigationBack();
                }
                return true;
            }
            return super.dispatchKeyEvent(event);
        }

        @Override
        protected void onDetachedFromWindow() {
            setVideoChromeHidden(false, false);
            recycleVideoVelocityTracker();
            if (activeDismissAnimator != null && activeDismissAnimator.isRunning()) {
                activeDismissAnimator.cancel();
            }
            if (activeDismissSpring != null && activeDismissSpring.isRunning()) {
                activeDismissSpring.cancel();
            }
            super.onDetachedFromWindow();
            if (playbackSession != null) {
                playbackSession.removeListener(sessionListener);
                // Do NOT call playbackSession.detach(): MediaPlayerView owns the session lifecycle.
            }
            if (musicEngine != null) {
                musicEngine.getMusic().getMetadataSignal().removeObserver(metadataObserver);
                musicEngine.getMusic().getStateSignal().removeObserver(stateObserver);
                musicEngine.getMusic().getProgressSignal().removeObserver(progressObserver);
                musicEngine.getShuffleSignal().removeObserver(shuffleObserver);
                musicEngine.getRepeatSignal().removeObserver(repeatObserver);
                musicEngine.getQueue().getQueueSignal().removeObserver(queueObserver);
            }
        }

        private static String formatTime(long ms) {
            int sec = (int) (ms / 1000);
            return String.format(Locale.getDefault(), "%d:%02d", sec / 60, sec % 60);
        }

        private static int dpToPx(Context context, float dp) {
            return Math.round(dp * context.getResources().getDisplayMetrics().density);
        }
    }
}



