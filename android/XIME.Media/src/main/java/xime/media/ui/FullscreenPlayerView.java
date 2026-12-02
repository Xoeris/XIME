package xime.media.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.Log;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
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

import java.util.List;
import java.util.Locale;

import xime.R;
import xime.imaging.Prism;
import xime.imaging.PrismOptions;
import xime.media.Metadata;
import xime.media.PlaybackSession;
import xime.media.PlaybackSessionListener;
import xime.media.PlaybackSnapshot;
import xime.media.Signal;
import xime.media.Queue;
import xime.media.music.Music;
import xime.media.music.MusicEngine;
import xime.media.music.lyrics.Lyrics;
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
import xime.ui.view.PictureView;

/**
 * FullscreenPlayerView provides an immersive, edge-to-edge player experience.
 * It mirrors PlayerView's state, playback controls, queue, bio, and synchronized lyrics
 * against an edge-to-edge AnimatedGradientLayout background.
 */
public class FullscreenPlayerView extends Layout {

    private static final String TAG_MORPH = "MorphDismiss";
    private static final boolean DEBUG_MORPH = false;

    /** The glass panel the background sits on, over the app. */
    private BlurLayout glassBackground;
    private AnimatedGradientLayout animatedGradientBackground;
    private SpectrumLayout spectrumBackground;
    private PagerLayout mainPager;
    private HeaderMenu headerMenu;
    private IconButton btnHeaderBack;
    private IconButton btnHeaderExit;

    // Player content views (Page 0)
    private BlurView albumArtContainer;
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

    // Mirroring & Session
    private PlayerView mirroredPlayerView;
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

    private final Signal.Observer<Metadata> metadataObserver = this::updateMetadata;
    private final Signal.Observer<Music.Progress> progressObserver = this::updateProgress;
    private final Signal.Observer<Music.PlaybackState> stateObserver = this::updateState;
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
        View queuePage = PlayerView.LayoutFactory.buildQueuePage(context);
        View lyricsPageView = buildFullscreenLyricsPage(context);
        View bioPage = PlayerView.LayoutFactory.buildBioPage(context);

        mainPager.addPage(playerPage, 0);
        mainPager.addPage(queuePage, 1);
        mainPager.addPage(lyricsPageView, 2);
        mainPager.addPage(bioPage, 3);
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
                if (playbackSession != null) playbackSession.next();
                else if (musicEngine != null) musicEngine.playNext();
            });
        }

        if (previousButton != null) {
            previousButton.setOnClickListener(v -> {
                if (playbackSession != null) playbackSession.previous();
                else if (musicEngine != null) musicEngine.playPrevious();
            });
        }

        if (shuffleButton != null) {
            shuffleButton.setOnClickListener(v -> {
                if (musicEngine != null) musicEngine.toggleShuffle();
            });
        }

        if (repeatButton != null) {
            repeatButton.setOnClickListener(v -> {
                if (musicEngine != null) musicEngine.cycleRepeatMode();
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

    private void updateHeaderTitleForPage(int page) {
        if (headerMenu == null) return;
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
     * Mirrors this FullscreenPlayerView with an existing PlayerView instance.
     */
    public void mirror(@NonNull PlayerView playerView) {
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
            Prism.with(getContext())
                    .load(metadata.getArtUri())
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

    public void applyArtistInfo(@Nullable PlayerView.ArtistInfo info) {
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

    public void show(@NonNull Activity activity, @Nullable PlayerView sourcePlayerView) {
        if (isOpen) return;
        this.mirroredPlayerView = sourcePlayerView;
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

            // 1. Album Art Container
            View art = mirroredPlayerView.getAlbumArtContainer();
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
        headerMenu.setScaleX(1f);
        headerMenu.setScaleY(1f);
    }

    /**
     * Synchronizes all metadata, progress, drawables, and palette state from FullscreenPlayerView
     * directly into the mirrored PlayerView so that handoff is 100% pixel-identical.
     */
    private void syncToMirroredPlayer(@Nullable PlayerView target) {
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
     * with PlayerView's subpage inside the card without shifting off-center.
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
        isOpen = false;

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
                    // Collapsed PlayerView forces page 0 and WRAP_CONTENT; never sync it to page 1..3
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

            // If dismissing from subpage (1..3) into collapsed PlayerView (Page 0), prepare Option 2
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

    private void setupSwipeToDismiss() {
        swipeDismissGestureDetector = new GestureDetector(getContext(), new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY) {
                if (e1 == null || e2 == null) return false;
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
        if (swipeDismissGestureDetector != null && swipeDismissGestureDetector.onTouchEvent(event)) {
            return true;
        }
        return super.onTouchEvent(event);
    }

    public boolean isOpen() {
        return isOpen;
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
        if (activeDismissAnimator != null && activeDismissAnimator.isRunning()) {
            activeDismissAnimator.cancel();
        }
        if (activeDismissSpring != null && activeDismissSpring.isRunning()) {
            activeDismissSpring.cancel();
        }
        super.onDetachedFromWindow();
        if (playbackSession != null) {
            playbackSession.removeListener(sessionListener);
            // Do NOT call playbackSession.detach(): PlayerView owns the session lifecycle.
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








