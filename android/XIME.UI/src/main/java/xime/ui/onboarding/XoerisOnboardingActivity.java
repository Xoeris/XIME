package xime.ui.onboarding;

import android.app.Activity;
import android.animation.ValueAnimator;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import xime.R;
import xime.ui.auth.XoerisAuthActivity;
import xime.ui.layout.BlurLayout;
import xime.ui.layout.PagerLayout;

/** App-specific introduction that continues into the shared Xoeris login. */
public class XoerisOnboardingActivity extends Activity {
    public static final String EXTRA_MAIN_ACTIVITY = "xime.onboarding.main_activity";
    public static final String EXTRA_APP_NAME = "xime.onboarding.app_name";
    public static final String EXTRA_LOGIN_ACTIVITY = "xime.onboarding.login_activity";
    public static final String EXTRA_RESTART_ON_R = "xime.onboarding.restart_on_r";
    public static final String EXTRA_SKIP_AUTH = "xime.onboarding.skip_auth";

    private static final int DARK_BACKGROUND = Color.rgb(15, 15, 15);
    private static final int DARK_CARD = Color.rgb(28, 28, 30);
    private static final int DARK_CARD_HIGH = Color.rgb(44, 44, 46);
    private int ink = Color.WHITE;
    private int muted = Color.rgb(179, 179, 179);
    private int backdrop = DARK_BACKGROUND;
    private int cardSurface = DARK_CARD;
    private int panelSurface = DARK_CARD_HIGH;
    private int illustrationSurface = DARK_CARD;
    private static final int ACCENT_FALLBACK = Color.rgb(56, 189, 248);
    private static final int MOVA_FEATURE_PAGES = 5;
    private static final int MUSIFY_FEATURE_PAGES = 3;
    private static final int APEX_FEATURE_PAGES = 4;

    private String mainActivityName;
    private String loginActivityName;
    private String appName;
    private boolean isMusify;
    private boolean isApex, isFilewave, isMedialux, isYellow;
    private boolean isMova;
    private boolean restartOnR;
    private boolean skipAuth;
    private PagerLayout pager;
    private LinearLayout infoPanel;
    private LinearLayout topPanel;
    private int panelColor;
    private FrameLayout rootFrame;
    private LinearLayout screenCard;
    private RailView rail;
    private FrameLayout bottomBar;
    private int lastDotPage = -1;
    private ValueAnimator panelMorph;
    private TextView skipButton;
    private final MovaArt[] artPages = new MovaArt[1 + MOVA_FEATURE_PAGES];
    private int accent = ACCENT_FALLBACK;

    /** Number of pages the host app adds after the introduction. They share its pager and dots. */
    protected int hostPageCount() { return 0; }

    /** Content of one added page. It fills the area above the footer. */
    protected View createHostPage(int index) { return new View(this); }

    /** Fills the header above an added page. */
    protected void bindHostHeader(LinearLayout header, int index) { }

    /** Fills the footer below an added page. */
    protected void bindHostFooter(LinearLayout footer, int index) { }

    /** Pager position relative to the first added page; negative while still in the introduction. */
    protected void onHostScroll(float position) { }

    /** Called once when onboarding ends, whether it was completed or skipped. */
    protected void onOnboardingFinished() { }

    /** Called when the user finishes or skips. Run {@code proceed} to leave; a host may ask for things first. */
    protected void onBeforeFinish(Runnable proceed) { proceed.run(); }

    protected final int pageIndex() { return pager.getCurrentPage(); }

    protected final int totalPageCount() { return featurePageCount() + 1 + hostPageCount(); }

    protected final void goToPage(int page) { pager.setCurrentPage(page); }

    /** Advances one page, or finishes onboarding from the last one. */
    protected final void nextPage() { next(); }

    /** Ends onboarding now and continues to sign-in. */
    protected final void finishOnboarding() { continueToLogin(); }

    public static Intent intent(Activity context, Class<?> mainActivity, String appName) {
        return new Intent(context, XoerisOnboardingActivity.class)
                .putExtra(EXTRA_MAIN_ACTIVITY, mainActivity.getName())
                .putExtra(EXTRA_APP_NAME, appName);
    }

    /** Opens the host app's own login screen after onboarding instead of shared XIME login. */
    public static Intent appLoginIntent(Activity context, Class<?> loginActivity, String appName) {
        return new Intent(context, XoerisOnboardingActivity.class)
                .putExtra(EXTRA_LOGIN_ACTIVITY, loginActivity.getName())
                .putExtra(EXTRA_APP_NAME, appName);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        mainActivityName = getIntent().getStringExtra(EXTRA_MAIN_ACTIVITY);
        loginActivityName = getIntent().getStringExtra(EXTRA_LOGIN_ACTIVITY);
        appName = getIntent().getStringExtra(EXTRA_APP_NAME);
        if (appName == null || appName.trim().isEmpty()) {
            appName = getApplicationInfo().loadLabel(getPackageManager()).toString();
        }
        isMusify = "musify".equalsIgnoreCase(appName);
        isApex = "apex".equalsIgnoreCase(appName);
        isFilewave = "filewave".equalsIgnoreCase(appName);
        isMedialux = "medialux".equalsIgnoreCase(appName);
        isYellow = isApex || isFilewave || isMedialux;
        isMova = !isMusify && !isYellow;
        restartOnR = getIntent().getBooleanExtra(EXTRA_RESTART_ON_R, false)
                || "mova".equalsIgnoreCase(appName);
        skipAuth = getIntent().getBooleanExtra(EXTRA_SKIP_AUTH, false);
        accent = isYellow ? hostColor("yellow_primary", Color.rgb(255, 214, 0))
                : hostColor(isMusify ? "musify_accent" : "mova_accent", ACCENT_FALLBACK);
        backdrop = hostColor(isMusify ? "musify_background" : "mova_background", DARK_BACKGROUND);
        cardSurface = hostColor(isMusify ? "musify_card" : "mova_card", DARK_CARD);
        panelSurface = hostColor(isMusify ? "musify_card_high" : "mova_card_high", DARK_CARD_HIGH);
        ink = hostColor(isMusify ? "musify_text_primary" : "mova_text_primary", Color.WHITE);
        muted = hostColor(isMusify ? "musify_text_secondary" : "mova_text_secondary", Color.rgb(179, 179, 179));
        illustrationSurface = cardSurface;
        getWindow().setStatusBarColor(backdrop);
        getWindow().setNavigationBarColor(backdrop);
        getWindow().getDecorView().setSystemUiVisibility(0);
        setContentView(build());
    }

    private View build() {
        FrameLayout frame = new FrameLayout(this);
        rootFrame = frame;
        frame.setBackgroundColor(backdrop);
        frame.setPadding(dp(18), dp(18), dp(18), dp(18));
        // The background fills the whole screen; the content stays clear of the status and navigation bars.
        frame.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(dp(18) + insets.getSystemWindowInsetLeft(), dp(18) + insets.getSystemWindowInsetTop(),
                    dp(18) + insets.getSystemWindowInsetRight(), dp(18) + insets.getSystemWindowInsetBottom());
            return insets;
        });

        LinearLayout screen = card();
        screenCard = screen;
        // MOVA art sits directly on the app background (black), not on a grey card.
        if (!isMusify) screen.setBackgroundColor(Color.TRANSPARENT);
        frame.addView(screen, new FrameLayout.LayoutParams(-1, -1));
        rail = new RailView(this);
        rail.setVisibility(View.GONE);
        frame.addView(rail, new FrameLayout.LayoutParams(dp(32), -1, Gravity.LEFT));
        bottomBar = new FrameLayout(this);
        bottomBar.setBackground(round(Color.rgb(13, 13, 16), dp(36)));
        bottomBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams barP = new FrameLayout.LayoutParams(-1, dp(100), Gravity.BOTTOM);
        frame.addView(bottomBar, barP);
        TextView go = text("Let\u2019s go", 16, Color.rgb(8, 25, 40), true);
        go.setGravity(Gravity.CENTER);
        go.setBackground(round(accent, dp(29)));
        go.setOnClickListener(v -> next());
        FrameLayout.LayoutParams goP = new FrameLayout.LayoutParams(-1, dp(58), Gravity.TOP);
        goP.setMargins(dp(20), dp(21), dp(20), 0);
        bottomBar.addView(go, goP);

        topPanel = new LinearLayout(this);
        topPanel.setOrientation(LinearLayout.VERTICAL);
        topPanel.setVisibility(View.GONE);
        screen.addView(topPanel, new LinearLayout.LayoutParams(-1, -2));

        FrameLayout artArea = new FrameLayout(this);
        LinearLayout.LayoutParams artAreaParams = new LinearLayout.LayoutParams(-1, 0, 1f);
        artAreaParams.bottomMargin = dp(8);
        screen.addView(artArea, artAreaParams);

        pager = new PagerLayout(this);
        pager.setPagingEnabled(true);
        artArea.addView(pager, new FrameLayout.LayoutParams(-1, -1));
        for (int pose = 0; pose <= featurePageCount(); pose++) {
            addArtPage(pose);
        }
        for (int i = 0; i < hostPageCount(); i++) {
            View page = createHostPage(i);
            page.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            pager.addPage(page);
        }

        skipButton = action("Skip", cardSurface, ink, 13);
        skipButton.setPadding(dp(16), 0, dp(16), 0);
        skipButton.setBackground(roundStroke(illustrationSurface, dp(20)));
        FrameLayout.LayoutParams skipParams = new FrameLayout.LayoutParams(-2, dp(38), Gravity.TOP | Gravity.RIGHT);
        skipParams.setMargins(0, dp(16), dp(16), 0);
        artArea.addView(skipButton, skipParams);
        skipButton.setOnClickListener(v -> continueToLogin());

        infoPanel = new LinearLayout(this);
        infoPanel.setOrientation(LinearLayout.VERTICAL);
        infoPanel.setGravity(Gravity.CENTER_HORIZONTAL);
        infoPanel.setBackground(round(panelSurface, dp(28)));
        infoPanel.setPadding(dp(20), dp(16), dp(20), dp(20));
        screen.addView(infoPanel, new LinearLayout.LayoutParams(-1, dp(272)));

        pager.setOnScrollListener(this::onPagerScroll);
        pager.setOnPageChangeListener(this::showPanel);
        showPanel(0);

        return frame;
    }

    private void addArtPage(int pose) {
        MovaArt page = new MovaArt(this, pose);
        artPages[pose] = page;
        page.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pager.addPage(page);
    }

    /** Whole-UI morph: Skip and the text/panel layers follow the finger instead of snapping per page. */
    private void onPagerScroll(float pos) {
        if (skipButton == null || infoPanel == null) return;
        applySkip(pos);
        applyChrome(pos);
        onHostScroll(pos - (featurePageCount() + 1));
        float frac = pos - Math.round(pos);
        float dist = Math.min(1f, Math.abs(frac) * 2f);
        for (View v : new View[] {infoPanel, topPanel}) {
            v.setTranslationX(-frac * dp(70));
            v.setScaleX(1f - .06f * dist);
            v.setScaleY(1f - .06f * dist);
        }
        // A page that has settled is always fully opaque, even if the morph started before the scroll ended.
        if (dist == 0f || panelMorph == null || !panelMorph.isRunning()) {
            infoPanel.setAlpha(1f - .7f * dist);
            if (topPanel.getVisibility() == View.VISIBLE) topPanel.setAlpha(1f - .7f * dist);
        }
    }

    /** Rail (page 5) and accent page + black bar (page 6) are driven by scroll position, not by page selection. */
    private void applyChrome(float pos) {
        float r = !isMova ? 0f : Math.max(0f, 1f - Math.abs(pos - 4f));
        float c6 = Math.max(0f, Math.min(1f, pos - (featurePageCount() - 1)));
        if (hostPageCount() > 0) c6 = Math.min(c6, Math.max(0f, 1f - (pos - featurePageCount())));
        rail.setAlpha(r);
        rail.setVisibility(r > .01f ? View.VISIBLE : View.GONE);
        // Shrink (not resize) the art so the pager width never changes mid-scroll; resizing re-anchors pages.
        float shrink = 1f - dp(40) * r / Math.max(1, pager.getWidth());
        pager.setPivotX(pager.getWidth());
        pager.setPivotY(pager.getHeight() / 2f);
        pager.setScaleX(shrink);
        pager.setScaleY(shrink);
        rootFrame.setBackgroundColor((int) new android.animation.ArgbEvaluator().evaluate(c6, backdrop, accent));
        screenCard.setBackground(c6 > .01f
                ? round(Color.argb((int) (255 * c6), Color.red(cardSurface), Color.green(cardSurface), Color.blue(cardSurface)), dp(36))
                : null);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) screenCard.getLayoutParams();
        int margin = (int) (dp(108) * c6);
        if (lp.bottomMargin != margin) { lp.bottomMargin = margin; screenCard.setLayoutParams(lp); }
        bottomBar.setVisibility(c6 > .01f ? View.VISIBLE : View.GONE);
        bottomBar.setAlpha(c6);
        bottomBar.setTranslationY((1f - c6) * dp(112));
    }

    /** Skip is hidden on welcome and on page 3 (which carries its own), faded in between. */
    private void applySkip(float pos) {
        // Pages that carry their own Skip (or none) hide the shared one.
        float[] vis = isYellow ? new float[] {0, 1, 0, 0, 1} : isMusify ? new float[] {0, 1, 0, 1} : new float[] {0, 1, 0, 0, 1, 1};
        int lo = (int) Math.floor(Math.max(0f, Math.min(vis.length - 1f, pos)));
        int hi = Math.min(vis.length - 1, lo + 1);
        float a = vis[lo] + (vis[hi] - vis[lo]) * (Math.max(0f, Math.min(vis.length - 1f, pos)) - lo);
        if (hostPageCount() > 0) a *= Math.max(0f, Math.min(1f, 1f - (pos - featurePageCount())));
        skipButton.setVisibility(a < .02f ? View.GONE : View.VISIBLE);
        skipButton.setAlpha(a);
        skipButton.setScaleX(.85f + .15f * a);
        skipButton.setScaleY(.85f + .15f * a);
    }

    /** Morphs the bottom container (height, colour, content) from the previous page's layout. */
    private void showPanel(int page) {
        int fromH = infoPanel.getLayoutParams().height, fromColor = panelColor;
        boolean animate = infoPanel.isLaidOut();
        showPanelContent(page);
        if (animate) morphPanel(fromH, fromColor);
    }

    private void morphPanel(int fromH, int fromColor) {
        final ViewGroup.LayoutParams lp = infoPanel.getLayoutParams();
        final int toH = lp.height, toColor = panelColor;
        final int c0 = Color.alpha(fromColor) == 0 ? (toColor & 0xFFFFFF) : fromColor;
        final int c1 = Color.alpha(toColor) == 0 ? (fromColor & 0xFFFFFF) : toColor;
        final android.graphics.drawable.GradientDrawable bg = round(c0, dp(28));
        infoPanel.setBackground(bg);
        final android.animation.ArgbEvaluator ev = new android.animation.ArgbEvaluator();
        final boolean top = topPanel.getVisibility() == View.VISIBLE;
        if (panelMorph != null) panelMorph.cancel();
        panelMorph = ValueAnimator.ofFloat(0f, 1f);
        panelMorph.setDuration(560);
        panelMorph.setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f));
        panelMorph.addUpdateListener(an -> {
            float f = (float) an.getAnimatedValue();
            lp.height = (int) (fromH + (toH - fromH) * f);
            infoPanel.setLayoutParams(lp);
            bg.setColor((int) ev.evaluate(f, c0, c1));
            float a = Math.max(0f, (f - .3f) / .7f);
            int n = infoPanel.getChildCount();
            for (int i = 0; i < n; i++) {
                View child = infoPanel.getChildAt(i);
                float own = Math.max(0f, Math.min(1f, (f - .15f - .4f * i / Math.max(1, n)) / .45f));
                child.setAlpha(own);
                child.setTranslationY((1f - own) * dp(26));
            }
            if (top) { topPanel.setAlpha(a); topPanel.setTranslationY((a - 1f) * dp(14)); }
        });
        panelMorph.start();
    }

    private void showPanelContent(int page) {
        for (int i = 0; i < artPages.length; i++) {
            if (i != page && artPages[i] != null) artPages[i].rest();
        }
        if (page >= 0 && page < artPages.length && artPages[page] != null) {
            artPages[page].animateEntrance();
        }
        topPanel.setVisibility(View.GONE);
        topPanel.removeAllViews();
        infoPanel.removeAllViews();
        infoPanel.setBackground(round(panelSurface, dp(28)));
        infoPanel.setPadding(dp(20), dp(16), dp(20), dp(20));
        infoPanel.setGravity(Gravity.CENTER_HORIZONTAL);
        infoPanel.getLayoutParams().height = dp(272);
        panelColor = panelSurface;
        applyChrome(page);
        topPanel.setAlpha(1f);
        topPanel.setTranslationY(0f);
        applySkip(page);
        if (page > featurePageCount()) showHostPanel(page - featurePageCount() - 1);
        else showMovaPanel(page);
        if (isMova) {
            addPressAnimation(topPanel);
            addPressAnimation(infoPanel);
        }
    }

    private void showHostPanel(int index) {
        topPanel.setVisibility(View.VISIBLE);
        topPanel.setPadding(0, 0, 0, 0);
        bindHostHeader(topPanel, index);
        panelColor = 0;
        infoPanel.setBackground(null);
        infoPanel.setPadding(0, 0, 0, 0);
        infoPanel.getLayoutParams().height = dp(66);
        bindHostFooter(infoPanel, index);
    }

    /** MOVA pages 1-3 use the v7 / v2 / v3 layouts (left-aligned text, MOVA colours). */
    private void showMovaPanel(int page) {
        int dark = Color.rgb(8, 25, 40);
        int variant = isYellow ? new int[] {0, 1, 2, 3, 5}[page] : isMusify ? new int[] {0, 1, 2, 5}[page] : page;
        String[] titles = isFilewave ? new String[] {"Welcome\nto " + appName, "All your files,\nin one place", "Open almost\nanything", "Search and\norganise fast", "Your storage,\nat a glance"} : isMedialux ? new String[] {"Welcome\nto " + appName, "Your media,\nreimagined", "Albums that\norganise themselves", "Smooth viewing,\nphotos and video", "Pin what\nyou love"} : isApex ? new String[] {"Welcome\nto " + appName, "Unpack and\nrebuild firmware", "Edit anything\nin place", "Tools\nbuilt right in", "Files, media\nand terminal"} : isMusify ? new String[] {"Welcome\nto " + appName, "Your music,\nyour library", "Playlists that\nfollow you", "Lyrics and tools\nfor every session"} : new String[] {"Welcome\nto " + appName, "Plan your day\none task at a time", "Check in with\nyour mood", "Stay in\nfocus", "Build\nroutines", "See your mood\npatterns over time"};
        String[] subs = isFilewave ? new String[] {"A fast, friendly file manager.", "Browse folders, recents and storage easily.", "Archives, PDFs, text, hex and music built in.", "Find, copy, move and share without hassle.", "See what is using space and clean up."} : isMedialux ? new String[] {"Your photos and videos, beautifully organised.", "A gallery built for speed and clarity.", "Browse by album, date or pinned favourites.", "Zoom, swipe and play without lag.", "Keep favourite albums one tap away."} : isApex ? new String[] {"Your Android firmware toolkit, in your pocket.", "super.img, sparse images, vbmeta and boot patching.", "Hex, smali, text and APK editors.", "Everything runs inside APEX, nothing to install.", "Browse storage, view media and open a terminal."} : isMusify ? new String[] {"Your music, your library, your rules.", "Everything you own, in one place.", "Pick up where you left off, anywhere.", "Synced lyrics and tools for every session."} : new String[] {"Plan your day. Check in with your mood.",
                "Pick what matters now and let the rest wait.",
                "A daily check-in that learns how you feel.",
                "Gentle timers keep you on track.",
                "Small habits that repeat until they feel natural.",
                "Understand what shapes your days."};
        String[] marks = isFilewave ? new String[] {appName, "one place", "anything", "organise", "at a glance"} : isMedialux ? new String[] {appName, "reimagined", "organise themselves", "photos and video", "you love"} : isApex ? new String[] {appName, "firmware", "in place", "built right in", "terminal"} : isMusify ? new String[] {appName, "library", "follow you", "every session"} : new String[] {appName, "one task", "mood", "focus", "routines", "mood patterns"};
        TextView title = text(titles[page], variant == 0 ? 36 : 30, ink, true);
        title.setLineSpacing(0, 1.05f);
        title.setText(highlight(titles[page], marks[page]));
        title.setGravity(Gravity.LEFT);
        TextView sub = text(subs[page], 15, muted, false);
        sub.setGravity(Gravity.LEFT);

        if (variant == 2) {
            // v3: segmented progress + text above the art, accent sheet with black pill below.
            topPanel.setVisibility(View.VISIBLE);
            topPanel.setPadding(dp(8), dp(4), dp(8), dp(8));
            TextView skip = text("Skip", 13, muted, true);
            skip.setGravity(Gravity.RIGHT);
            skip.setPadding(0, dp(10), dp(4), dp(6));
            skip.setOnClickListener(v -> continueToLogin());
            topPanel.addView(skip, new LinearLayout.LayoutParams(-1, -2));
            topPanel.addView(title, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams subP = new LinearLayout.LayoutParams(-1, -2);
            subP.topMargin = dp(6);
            topPanel.addView(sub, subP);
            LinearLayout.LayoutParams dotsP2 = new LinearLayout.LayoutParams(-2, dp(8));
            dotsP2.topMargin = dp(14);
            topPanel.addView(pageDots(page), dotsP2);
            infoPanel.getLayoutParams().height = dp(112);
            panelColor = accent;
            infoPanel.setBackground(round(accent, dp(28)));
            infoPanel.setPadding(dp(14), dp(14), dp(14), dp(14));
            LinearLayout pill = new LinearLayout(this);
            pill.setGravity(Gravity.CENTER_VERTICAL);
            pill.setBackground(round(Color.rgb(13, 13, 16), dp(36)));
            pill.addView(knob(48), new LinearLayout.LayoutParams(dp(48), dp(48)));
            TextView go = text("Continue", 16, Color.WHITE, true);
            go.setGravity(Gravity.CENTER);
            pill.addView(go, new LinearLayout.LayoutParams(0, -1, 1f));
            View ghost = new View(this);
            pill.addView(ghost, new LinearLayout.LayoutParams(dp(48), dp(48)));
            pill.setPadding(dp(8), 0, dp(8), 0);
            pill.setOnClickListener(v -> next());
            infoPanel.addView(pill, new LinearLayout.LayoutParams(-1, -1));
            return;
        }

        if (variant == 3) {
            // v8: compact header (Skip, title, accent rule), feature rows, dots + small Next pill.
            topPanel.setVisibility(View.VISIBLE);
            topPanel.setPadding(dp(8), dp(4), dp(8), dp(8));
            TextView skip = text("Skip", 13, muted, true);
            skip.setGravity(Gravity.RIGHT);
            skip.setPadding(0, dp(6), dp(4), dp(6));
            skip.setOnClickListener(v -> continueToLogin());
            topPanel.addView(skip, new LinearLayout.LayoutParams(-1, -2));
            topPanel.addView(title, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams subP3 = new LinearLayout.LayoutParams(-1, -2);
            subP3.topMargin = dp(6);
            topPanel.addView(sub, subP3);
            View rule = new View(this);
            rule.setBackground(round(accent, dp(2)));
            LinearLayout.LayoutParams ruleP = new LinearLayout.LayoutParams(-1, dp(4));
            ruleP.topMargin = dp(12);
            topPanel.addView(rule, ruleP);
            panelColor = 0;
            infoPanel.getLayoutParams().height = dp(284);
            infoPanel.setBackground(null);
            infoPanel.setPadding(dp(8), dp(4), dp(8), dp(4));
            infoPanel.setGravity(Gravity.LEFT);
            String[][] rows = isFilewave ? new String[][] {{"Built-in viewers", "Archives, PDFs, text and hex"},
                    {"Music player", "Play audio right from your files"},
                    {"File operations", "Copy, move, rename and share"}}
                    : isMedialux ? new String[][] {{"Albums and dates", "Browse the way you remember"},
                    {"Fast viewer", "Zoom, swipe and play video"},
                    {"Pinned albums", "Favourites on top"}}
                    : isApex ? new String[][] {{"Hex and smali editors", "Edit bytes and code in place"},
                    {"APK decompile and sign", "Rebuild, sign and install"},
                    {"Root shell and terminal", "Run commands without leaving"}}
                    : new String[][] {{"25-minute focus timer", "One target, one sweep of the ring"},
                    {"Quiet while you work", "Mutes distractions until you finish"},
                    {"Breaks that fit", "A nudge to rest when the timer ends"}};
            for (String[] r : rows) {
                LinearLayout item = new LinearLayout(this);
                item.setGravity(Gravity.CENTER_VERTICAL);
                item.setPadding(dp(12), 0, dp(12), 0);
                item.setBackground(round(panelSurface, dp(18)));
                View icon = new View(this);
                icon.setBackground(round(accent, dp(10)));
                item.addView(icon, new LinearLayout.LayoutParams(dp(32), dp(32)));
                LinearLayout col = new LinearLayout(this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setPadding(dp(12), 0, 0, 0);
                col.addView(text(r[0], 14, ink, true));
                col.addView(text(r[1], 12, muted, false));
                item.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
                LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(-1, dp(58));
                ip.bottomMargin = dp(8);
                infoPanel.addView(item, ip);
            }
            infoPanel.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 1f));
            LinearLayout bottom = new LinearLayout(this);
            bottom.setGravity(Gravity.CENTER_VERTICAL);
            bottom.addView(pageDots(page), new LinearLayout.LayoutParams(0, dp(8), 1f));
            TextView nextPill = text("Next", 14, dark, true);
            nextPill.setGravity(Gravity.CENTER);
            nextPill.setBackground(round(accent, dp(22)));
            nextPill.setOnClickListener(v -> next());
            bottom.addView(nextPill, new LinearLayout.LayoutParams(dp(92), dp(44)));
            infoPanel.addView(bottom, new LinearLayout.LayoutParams(-1, dp(44)));
            return;
        }

        if (variant == 4) {
            // v9: vertical timeline rail on the left, content to its right, one wide pill.
            rail.setPage(page);
            panelColor = 0;
            infoPanel.setBackground(null);
            infoPanel.setPadding(dp(48), 0, dp(8), dp(4));
            infoPanel.setGravity(Gravity.LEFT);
            infoPanel.addView(title, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams subP9 = new LinearLayout.LayoutParams(-1, -2);
            subP9.topMargin = dp(8);
            infoPanel.addView(sub, subP9);
            infoPanel.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 1f));
            TextView pill = text("Next \u2192", 16, dark, true);
            pill.setGravity(Gravity.CENTER);
            pill.setBackground(round(accent, dp(30)));
            pill.setOnClickListener(v -> next());
            infoPanel.addView(pill, new LinearLayout.LayoutParams(-1, dp(60)));
            return;
        }

        if (variant == 5) {
            // v10: accent page, dark card holding art + text + dots, black bottom bar with a wide button.
            panelColor = 0;
            infoPanel.setBackground(null);
            infoPanel.setPadding(dp(20), 0, dp(20), dp(16));
            infoPanel.setGravity(Gravity.LEFT);
            infoPanel.getLayoutParams().height = dp(190);
            infoPanel.addView(title, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams subP10 = new LinearLayout.LayoutParams(-1, -2);
            subP10.topMargin = dp(6);
            infoPanel.addView(sub, subP10);
            infoPanel.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 1f));
            infoPanel.addView(pageDots(page), new LinearLayout.LayoutParams(-2, dp(8)));
            return;
        }

        infoPanel.setGravity(Gravity.LEFT);
        infoPanel.addView(title, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams subP = new LinearLayout.LayoutParams(-1, -2);
        subP.topMargin = dp(8);
        infoPanel.addView(sub, subP);
        infoPanel.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        if (variant == 0) {
            // v7: no card, big text straight on black; sign-in link left, round arrow right.
            panelColor = 0;
            infoPanel.setBackground(null);
            infoPanel.setPadding(dp(8), 0, dp(8), dp(4));
            LinearLayout.LayoutParams dotsP0 = new LinearLayout.LayoutParams(-2, dp(8));
            dotsP0.bottomMargin = dp(18);
            infoPanel.addView(pageDots(page), dotsP0);
            TextView signIn = text(skipAuth ? "Skip" : "Already have an account?  Sign in", 13, muted, false);
            signIn.setOnClickListener(v -> continueToLogin());
            row.addView(signIn, new LinearLayout.LayoutParams(0, -2, 1f));
        } else {
            // v2: pill-style page indicator left-aligned, Back on the left, round arrow right.
            LinearLayout.LayoutParams dotsP = new LinearLayout.LayoutParams(-2, dp(8));
            dotsP.bottomMargin = dp(18);
            infoPanel.addView(pageDots(page), dotsP);
            TextView back = text("Back", 14, ink, true);
            back.setOnClickListener(v -> pager.setCurrentPage(page - 1));
            row.addView(back, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        row.addView(knob(64), new LinearLayout.LayoutParams(dp(64), dp(64)));
        infoPanel.addView(row, new LinearLayout.LayoutParams(-1, dp(64)));
        View nextKnob = row.getChildAt(row.getChildCount() - 1);
        nextKnob.setOnClickListener(v -> next());
        if (page == 0) {
            nextKnob.setOnLongClickListener(v -> {
                skipToHome();
                return true;
            });
        }
    }

    /** A quick springy press, used to answer taps. */
    protected static void bounce(View view) {
        view.setScaleX(.92f);
        view.setScaleY(.92f);
        view.animate().scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(420)
                .setInterpolator(new android.view.animation.OvershootInterpolator(3f)).start();
    }

    /** Makes everything tappable under {@code view} shrink while pressed and spring back. */
    protected static void addPressAnimation(View view) {
        if (view.hasOnClickListeners() && !(view instanceof MovaArt)) {
            view.setOnTouchListener((v, event) -> {
                int action = event.getActionMasked();
                if (action == android.view.MotionEvent.ACTION_DOWN) {
                    v.animate().scaleX(.93f).scaleY(.93f).setDuration(90).start();
                } else if (action == android.view.MotionEvent.ACTION_UP) {
                    bounce(v);
                } else if (action == android.view.MotionEvent.ACTION_CANCEL) {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                }
                return false;
            });
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) addPressAnimation(group.getChildAt(i));
        }
    }

    /** The round arrow button, drawn as blurred glass. */
    private View knob(int sizeDp) {
        BlurLayout knob = new BlurLayout(this);
        knob.setBlurRootView(rootFrame);
        knob.setCornerRadius(dp(sizeDp / 2f));
        knob.setContentDescription("Next");
        android.widget.ImageView arrow = new android.widget.ImageView(this);
        arrow.setImageResource(R.drawable.xoeris_arrow_right);
        arrow.setColorFilter(ink);
        arrow.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        arrow.setPadding(dp(sizeDp / 4f), dp(sizeDp / 4f), dp(sizeDp / 4f), dp(sizeDp / 4f));
        knob.addView(arrow, new FrameLayout.LayoutParams(-1, -1));
        return knob;
    }

    /** Page dots for all pages (welcome included); the active pill slides from the previous page. */
    private LinearLayout pageDots(int page) {
        final int n = totalPageCount(), grey = Color.rgb(77, 77, 80);
        final int prev = lastDotPage >= 0 && lastDotPage != page && lastDotPage < n ? lastDotPage : -1;
        lastDotPage = page;
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        final View[] dots = new View[n];
        final android.graphics.drawable.GradientDrawable[] bgs = new android.graphics.drawable.GradientDrawable[n];
        for (int i = 0; i < n; i++) {
            dots[i] = new View(this);
            boolean on = i == (prev >= 0 ? prev : page);
            bgs[i] = round(on ? accent : grey, dp(4));
            dots[i].setBackground(bgs[i]);
            // With added pages the dots sit closer so they all fit.
            int size = hostPageCount() > 0 ? 6 : 8;
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(on ? 22 : size), dp(8));
            if (!on && size < 8) p.height = dp(size);
            p.rightMargin = dp(size);
            row.addView(dots[i], p);
        }
        if (prev >= 0) {
            final android.animation.ArgbEvaluator ev = new android.animation.ArgbEvaluator();
            ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
            a.setDuration(380);
            a.setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f));
            a.addUpdateListener(an -> {
                float f = (float) an.getAnimatedValue();
                int size = hostPageCount() > 0 ? 6 : 8;
                dots[prev].getLayoutParams().width = dp(22 - (22 - size) * f);
                dots[page].getLayoutParams().width = dp(size + (22 - size) * f);
                dots[prev].getLayoutParams().height = dp(8 - (8 - size) * f);
                dots[page].getLayoutParams().height = dp(size + (8 - size) * f);
                dots[prev].requestLayout();
                dots[page].requestLayout();
                bgs[prev].setColor((int) ev.evaluate(f, accent, grey));
                bgs[page].setColor((int) ev.evaluate(f, grey, accent));
            });
            a.start();
        }
        return row;
    }

    private void next() {
        int page = pager.getCurrentPage();
        if (page < totalPageCount() - 1) pager.setCurrentPage(page + 1);
        else continueToLogin();
    }

    private int featurePageCount() {
        return isYellow ? APEX_FEATURE_PAGES : isMusify ? MUSIFY_FEATURE_PAGES : MOVA_FEATURE_PAGES;
    }

    private void skipToHome() {
        // Tries destination/home activity directly (e.g. MainActivity or HomeActivity)
        try {
            Class<?> homeClass = null;
            if (mainActivityName != null && !mainActivityName.trim().isEmpty()) {
                String candidate = mainActivityName;
                // If the app target was set to MoodScanActivity (login/scan step), route to MainActivity/HomeActivity
                if (candidate.contains("MoodScanActivity")) {
                    candidate = candidate.replace("MoodScanActivity", "MainActivity");
                }
                try {
                    homeClass = Class.forName(candidate);
                } catch (ClassNotFoundException ignored) { }
            }
            if (homeClass == null) {
                // Fallback checks
                try {
                    homeClass = Class.forName("com.xoeris.android.app.mova.activity.MainActivity");
                } catch (ClassNotFoundException ignored) { }
            }
            if (homeClass != null) {
                Intent intent = new Intent(this, homeClass);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                startActivity(intent);
                finish();
                return;
            }
        } catch (Exception ignored) { }

        // Fallback to regular continue if home class not resolved
        continueToLogin();
    }

    private void continueToLogin() {
        onBeforeFinish(this::leaveOnboarding);
    }

    private void leaveOnboarding() {
        onOnboardingFinished();
        boolean hasAppLogin = loginActivityName != null && !loginActivityName.trim().isEmpty();
        if (!hasAppLogin && (mainActivityName == null || mainActivityName.trim().isEmpty())) {
            finish();
            return;
        }
        try {
            if (hasAppLogin) {
                startActivity(new Intent(this, Class.forName(loginActivityName)));
                finish();
                return;
            }
            Class<?> destination = Class.forName(mainActivityName);
            Intent authIntent = XoerisAuthActivity.loginIntent(this, destination, appName);
            authIntent.putExtra(XoerisAuthActivity.EXTRA_RESTART_ON_R, restartOnR);
            startActivity(authIntent);
            finish();
        } catch (ClassNotFoundException e) {
            finish();
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (restartOnR && event.getAction() == KeyEvent.ACTION_DOWN
                && !(getCurrentFocus() instanceof android.widget.EditText)
                && event.getKeyCode() == KeyEvent.KEYCODE_R && event.getRepeatCount() == 0) {
            restartApp();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void restartApp() {
        Intent launchIntent = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (launchIntent == null) return;
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(launchIntent);
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(cardSurface, dp(30)));
        return card;
    }

    private TextView action(String label, int background, int foreground, int size) {
        TextView view = text(label, size, foreground, true);
        view.setGravity(Gravity.CENTER);
        view.setBackground(round(background, dp(32)));
        return view;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(android.graphics.Typeface.create("sans-serif-rounded",
                bold ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL));
        return view;
    }

    private CharSequence highlight(String text, String fragment) {
        SpannableString result = new SpannableString(text);
        int start = text.indexOf(fragment);
        if (start >= 0) result.setSpan(new ForegroundColorSpan(accent), start, start + fragment.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return result;
    }

    private android.graphics.drawable.GradientDrawable round(int color, float radius) {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    private android.graphics.drawable.GradientDrawable roundStroke(int color, float radius) {
        android.graphics.drawable.GradientDrawable d = round(color, radius);
        d.setStroke(dp(1), Color.rgb(49, 65, 87));
        return d;
    }

    private LinearLayout.LayoutParams centered(int width, int height) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(width, height);
        p.gravity = Gravity.CENTER_HORIZONTAL;
        return p;
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + .5f);
    }

    @Override protected void onDestroy() {
        if (panelMorph != null) panelMorph.cancel();
        for (MovaArt art : artPages) {
            if (art != null) art.stopAnimations();
        }
        super.onDestroy();
    }

    private int hostColor(String name, int fallback) {
        int id = getResources().getIdentifier(name, "color", getPackageName());
        if (id == 0) return fallback;
        try { return getResources().getColor(id, getTheme()); }
        catch (Exception ignored) { return fallback; }
    }

    /** v9 timeline: six nodes on a vertical line, filled up to the current page. */
    private final class RailView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int page;
        RailView(Activity c) { super(c); }
        void setPage(int page) { this.page = page; invalidate(); }
        @Override protected void onDraw(Canvas c) {
            int n = featurePageCount() + 1;
            float cx = dp(14), top = dp(40), bot = getHeight() - dp(40), step = (bot - top) / (n - 1);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(3));
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(Color.argb(60, 255, 255, 255));
            c.drawLine(cx, top, cx, bot, p);
            p.setColor(accent);
            c.drawLine(cx, top, cx, top + step * page, p);
            for (int k = 0; k < n; k++) {
                float y = top + step * k;
                p.setStyle(Paint.Style.FILL);
                if (k == page) {
                    p.setColor(accent);
                    c.drawCircle(cx, y, dp(13), p);
                    p.setColor(Color.rgb(8, 25, 40));
                    p.setTextAlign(Paint.Align.CENTER);
                    p.setTextSize(dp(13));
                    p.setFakeBoldText(true);
                    c.drawText(String.valueOf(k + 1), cx, y + dp(4.5f), p);
                    p.setFakeBoldText(false);
                } else if (k < page) {
                    p.setColor(accent);
                    c.drawCircle(cx, y, dp(6), p);
                } else {
                    p.setColor(backdrop);
                    c.drawCircle(cx, y, dp(6), p);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(dp(2));
                    p.setColor(Color.rgb(77, 77, 80));
                    c.drawCircle(cx, y, dp(6), p);
                }
            }
        }
    }

    /** MOVA illustrations for daily planning, mood check-ins, and focused work. */
    private final class MovaArt extends View {
        // Only the page on screen keeps animating.
        void rest() {
            if (idleLoop != null) idleLoop.cancel();
            // Pages far from the one on screen give their bitmaps back.
            if (vector != null && Math.abs(pose - pageIndex()) > 1) vector.release();
        }

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int pose;
        private ValueAnimator timerEntrance;
        private ValueAnimator sceneEntrance;
        private float timerSweep;
        private float sceneProgress;
        private float idle;
        private ValueAnimator idleLoop;
        private VectorIllustration vector;
        private boolean vectorMissing;
        private long shownAt = android.os.SystemClock.uptimeMillis();

        MovaArt(Activity context, int pose) {
            super(context);
            this.pose = pose;
            if (isMova) setOnClickListener(v -> bounce(this));
        }

        void animateEntrance() {
            animate().cancel();
            setAlpha(0f);
            if (isMova) {
                // Rises and settles each time its page is opened.
                shownAt = android.os.SystemClock.uptimeMillis();
                setScaleX(.9f);
                setScaleY(.9f);
                setTranslationY(dp(28));
                animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(620)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(1.1f)).start();
            } else {
                animate().alpha(1f).setDuration(420).start();
            }
            if ((pose >= 0 && pose <= 5) && !isMusify) {
                if (idleLoop != null) idleLoop.cancel();
                idleLoop = ValueAnimator.ofFloat(0f, 1f);
                idleLoop.setDuration(3600);
                idleLoop.setRepeatCount(ValueAnimator.INFINITE);
                idleLoop.setInterpolator(new android.view.animation.LinearInterpolator());
                idleLoop.addUpdateListener(an -> { idle = (float) an.getAnimatedValue(); invalidate(); });
                idleLoop.start();
            }
            if (pose == 3 && !isMusify) {
                if (timerEntrance != null) timerEntrance.cancel();
                timerSweep = 0f;
                timerEntrance = ValueAnimator.ofFloat(0f, 270f);
                timerEntrance.setDuration(1400);
                timerEntrance.addUpdateListener(animation -> {
                    timerSweep = (float) animation.getAnimatedValue();
                    invalidate();
                });
                timerEntrance.start();
            } else {
                if (sceneEntrance != null) sceneEntrance.cancel();
                sceneProgress = 0f;
                sceneEntrance = ValueAnimator.ofFloat(0f, 1f);
                long duration = pose == 1 ? 1100 : pose == 4 ? 1050 : pose == 5 ? 1250 : 900;
                sceneEntrance.setDuration(duration);
                sceneEntrance.addUpdateListener(animation -> {
                    sceneProgress = (float) animation.getAnimatedValue();
                    invalidate();
                });
                sceneEntrance.start();
            }
        }

        void stopAnimations() {
            animate().cancel();
            if (timerEntrance != null) timerEntrance.cancel();
            if (sceneEntrance != null) sceneEntrance.cancel();
            if (idleLoop != null) idleLoop.cancel();
        }

        private void line(Canvas c, float x1, float y1, float x2, float y2, int color, float width) {
            paint.setColor(color);
            paint.setStrokeWidth(width);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStyle(Paint.Style.STROKE);
            c.drawLine(x1, y1, x2, y2, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        /** APEX: simple flat scenes in the app's yellow, one per page (chip, layers, editor, tools, files). */
        private void drawApex(Canvas c, float w, float h) {
            float side = Math.min(w, h) * .92f, k = side / 256f;
            float t = idle * (float) (Math.PI * 2), bob = (float) Math.sin(t) * 3f * k;
            c.save();
            c.translate((w - side) / 2f, (h - side) / 2f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(panelSurface);
            c.drawCircle(128 * k, 128 * k, 108 * k, paint);
            c.translate(0, bob);
            if (pose == 0 && isFilewave) { // folder
                rr(c, 56 * k, 92 * k, 200 * k, 188 * k, 16 * k, accent);
                rr(c, 56 * k, 70 * k, 120 * k, 100 * k, 10 * k, accent);
                rr(c, 72 * k, 120 * k, 184 * k, 128 * k, 4 * k, Color.rgb(8, 25, 40));
                rr(c, 72 * k, 138 * k, 150 * k, 146 * k, 4 * k, Color.rgb(8, 25, 40));
            } else if (pose == 0 && isMedialux) { // photo frame: sun + mountains
                rr(c, 52 * k, 62 * k, 204 * k, 194 * k, 20 * k, cardSurface);
                rr(c, 64 * k, 74 * k, 192 * k, 182 * k, 12 * k, Color.rgb(8, 25, 40));
                paint.setColor(accent);
                c.drawCircle(160 * k, 106 * k, 12 * k, paint);
                android.graphics.Path m = new android.graphics.Path();
                m.moveTo(64 * k, 182 * k); m.lineTo(110 * k, 124 * k); m.lineTo(144 * k, 164 * k); m.lineTo(164 * k, 144 * k); m.lineTo(192 * k, 182 * k); m.close();
                c.drawPath(m, paint);
            } else if (pose == 0) { // device with a chip
                rr(c, 82 * k, 40 * k, 174 * k, 216 * k, 18 * k, cardSurface);
                rr(c, 90 * k, 52 * k, 166 * k, 204 * k, 12 * k, Color.rgb(8, 25, 40));
                rr(c, 106 * k, 96 * k, 150 * k, 140 * k, 8 * k, accent);
                for (int i = 0; i < 4; i++) {
                    line(c, (112 + i * 10) * k, 90 * k, (112 + i * 10) * k, 96 * k, accent, 3 * k);
                    line(c, (112 + i * 10) * k, 140 * k, (112 + i * 10) * k, 146 * k, accent, 3 * k);
                }
                rr(c, 110 * k, 166 * k, 146 * k, 174 * k, 4 * k, ink);
            } else if (pose == 1) { // stacked image layers + rebuild arrow
                for (int i = 0; i < 3; i++) rr(c, 60 * k, (62 + i * 40) * k, 196 * k, (92 + i * 40) * k, 10 * k, i == 1 ? accent : cardSurface);
                paint.setColor(accent);
                c.drawCircle(190 * k, 190 * k, 26 * k, paint);
                line(c, 178 * k, 190 * k, 202 * k, 190 * k, Color.rgb(8, 25, 40), 5 * k);
                line(c, 193 * k, 180 * k, 203 * k, 190 * k, Color.rgb(8, 25, 40), 5 * k);
                line(c, 193 * k, 200 * k, 203 * k, 190 * k, Color.rgb(8, 25, 40), 5 * k);
            } else if (pose == 2) { // editor window with hex rows
                rr(c, 52 * k, 62 * k, 204 * k, 194 * k, 16 * k, cardSurface);
                rr(c, 52 * k, 62 * k, 204 * k, 82 * k, 16 * k, accent);
                for (int i = 0; i < 5; i++) {
                    float y = (102 + i * 18) * k;
                    line(c, 68 * k, y, (68 + 30) * k, y, accent, 5 * k);
                    line(c, 106 * k, y, (106 + 24 + (i % 3) * 14) * k, y, ink, 5 * k);
                }
            } else if (pose == 3) { // 2x2 tool tiles
                for (int i = 0; i < 4; i++) {
                    float x = (62 + (i % 2) * 70) * k, y = (62 + (i / 2) * 70) * k;
                    rr(c, x, y, x + 60 * k, y + 60 * k, 14 * k, i == 0 ? accent : cardSurface);
                    rr(c, x + 18 * k, y + 18 * k, x + 42 * k, y + 42 * k, 6 * k, i == 0 ? Color.rgb(8, 25, 40) : accent);
                }
            } else { // folder + terminal prompt
                rr(c, 56 * k, 92 * k, 200 * k, 190 * k, 14 * k, accent);
                rr(c, 56 * k, 76 * k, 112 * k, 100 * k, 8 * k, accent);
                rr(c, 72 * k, 120 * k, 184 * k, 174 * k, 10 * k, Color.rgb(8, 25, 40));
if (isMedialux) {
                    android.graphics.Path play = new android.graphics.Path();
                    play.moveTo(116 * k, 130 * k); play.lineTo(116 * k, 164 * k); play.lineTo(146 * k, 147 * k); play.close();
                    paint.setColor(accent);
                    c.drawPath(play, paint);
                } else if (isFilewave) {
                    for (int i = 0; i < 3; i++) line(c, 86 * k, (134 + i * 14) * k, (130 + (i % 2) * 30) * k, (134 + i * 14) * k, i == 0 ? accent : ink, 5 * k);
                } else {
                    line(c, 84 * k, 136 * k, 96 * k, 146 * k, accent, 5 * k);
                    line(c, 96 * k, 146 * k, 84 * k, 156 * k, accent, 5 * k);
                    line(c, 106 * k, 158 * k, 130 * k, 158 * k, ink, 5 * k);
                }
            }
            c.restore();
        }

        private void rr(Canvas c, float l, float t, float r, float b, float rad, int color) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            c.drawRoundRect(l, t, r, b, rad, rad, paint);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            if (isYellow) { drawApex(canvas, w, h); return; }
            if (isMova) { drawMovaPage(canvas, w, h); return; }
            canvas.save();
            float scale = Math.min(w * .84f / 360f, h * .84f / 300f);
            canvas.translate((w - 360f * scale) / 2f, (h - 300f * scale) / 2f);
            canvas.scale(scale, scale);
            paint.setStyle(Paint.Style.FILL);
            if (pose == 0) drawOverview(canvas);
            else if (pose == 1) drawPlanner(canvas);
            else if (pose == 2) drawMood(canvas);
            else if (pose == 3) drawFocusTimer(canvas);
            else if (pose == 4) drawHabits(canvas);
            else drawMoodTrends(canvas);
            canvas.restore();
        }

        private android.graphics.drawable.Drawable vec(int id) {
            return getResources().getDrawable(id, getTheme());
        }

        /** Redesigned page art: one flat vector illustration per page (drawable mova_page_N), centred with a gentle bob. */
        private void drawMovaPage(Canvas c, float w, float h) {
            int id = getResources().getIdentifier("mova_page_" + (pose + 1), "drawable", getPackageName());
            if (id == 0) return;
            android.graphics.drawable.Drawable d = vec(id);
            float ar = (float) d.getIntrinsicWidth() / d.getIntrinsicHeight();
            float pw = Math.min(w * .96f, h * .96f * ar), ph = pw / ar;
            boolean raster = pose == 0 && d instanceof android.graphics.drawable.BitmapDrawable; // only page 1 is the full-height portrait
            if (raster) {
                // Portrait cut-out: the top of the picture (its empty space) stays at the top and the zoom is chosen so the
                // area ends at the chest (first 72% of the image), cropping everything below.
                ph = h / .72f;
                pw = ph * ar;
                if (pw > w) { pw = w; ph = pw / ar; }
            }
            float bob = raster ? 0f : (float) Math.sin(idle * Math.PI * 2) * 3f;
            c.save();
            c.translate((w - pw) / 2f, raster ? 0f : (h - ph) / 2f + bob);
            if (vector == null && !vectorMissing) {
                // The layered SVG (raw/mova_art_N) is what moves; the flat picture is the fallback.
                int svg = getResources().getIdentifier("mova_art_" + (pose + 1), "raw", getPackageName());
                if (svg != 0) vector = VectorIllustration.load(getResources(), svg);
                vectorMissing = vector == null;
            }
            if (vector != null) {
                vector.draw(c, pw, ph, (android.os.SystemClock.uptimeMillis() - shownAt) / 1000f);
            } else {
                d.setBounds(0, 0, (int) pw, (int) ph);
                d.draw(c);
            }
            c.restore();
        }

        private void drawOverview(Canvas c) {
            if (isMusify) { drawMusicOverview(c); return; }
        }

        private void drawMusicOverview(Canvas c) {
            roundRect(c, 44, 36, 316, 264, 25, illustrationSurface);
            text(c, "YOUR MUSIC", 68, 74, 14, ink, true);
            paint.setColor(Color.rgb(36, 36, 38));
            c.drawCircle(178, 158, 74, paint);
            paint.setColor(Color.rgb(70, 70, 73));
            c.drawCircle(178, 158, 57, paint);
            paint.setColor(Color.rgb(36, 36, 38));
            c.drawCircle(178, 158, 38, paint);
            paint.setColor(accent);
            c.drawCircle(178, 158, 14, paint);
            text(c, "♪", 277, 214, 52, accent, true, true);
            for (int i = 0; i < 4; i++) {
                float barHeight = (18 + 26 * (float) Math.abs(Math.sin(sceneProgress * 5 + i))) * sceneProgress;
                roundRect(c, 82 + i * 18, 232 - barHeight, 91 + i * 18, 232,
                        5, accent);
            }
        }

        private void drawPlanner(Canvas c) {
            if (isMusify) { drawMusicLibrary(c); return; }
            roundRect(c, 58, 30, 302, 268, 25, illustrationSurface);
            text(c, "TODAY", 82, 70, 17, ink, true);
            text(c, "A little progress adds up", 82, 91, 10, muted, false);
            float[] taskWidths = {142, 108, 158};
            for (int i = 0; i < 3; i++) {
                float rowProgress = Math.max(0f, Math.min(1f, (sceneProgress - i * .2f) / .45f));
                if (rowProgress <= 0f) continue;
                float top = 113 + i * 49;
                roundRect(c, 78, top, 78 + 204 * rowProgress, top + 40, 12, panelSurface);
                if (rowProgress > .45f) {
                    paint.setColor(i == 0 ? accent : Color.rgb(55, 72, 96));
                    c.drawCircle(99, top + 20, 9, paint);
                }
                if (i == 0 && rowProgress > .65f) {
                    line(c, 94, top + 20, 98, top + 24, Color.rgb(8, 25, 40), 2.5f);
                    line(c, 98, top + 24, 104, top + 16, Color.rgb(8, 25, 40), 2.5f);
                }
                roundRect(c, 118, top + 13, 118 + taskWidths[i] * rowProgress, top + 19, 3,
                        i == 0 ? Color.rgb(213, 229, 242) : Color.rgb(109, 126, 149));
                roundRect(c, 118, top + 24, 118 + taskWidths[i] * .55f * rowProgress, top + 29, 3,
                        Color.rgb(73, 91, 115));
            }
        }

        private void drawMusicLibrary(Canvas c) {
            roundRect(c, 54, 28, 306, 272, 25, illustrationSurface);
            text(c, "LIBRARY", 78, 68, 17, ink, true);
            text(c, "Play your way", 78, 89, 10, muted, false);
            for (int i = 0; i < 3; i++) {
                float progress = Math.max(0f, Math.min(1f, (sceneProgress - i * .18f) / .48f));
                if (progress <= 0f) continue;
                float top = 108 + i * 48;
                roundRect(c, 74, top, 74 + 210 * progress, top + 40, 10, panelSurface);
                roundRect(c, 83, top + 7, 109, top + 33, 6,
                        i == 1 ? Color.rgb(95, 73, 22) : Color.rgb(62, 62, 65));
                paint.setColor(accent);
                c.drawCircle(96, top + 20, 5, paint);
                roundRect(c, 119, top + 12, 119 + 112 * progress, top + 18, 3, ink);
                roundRect(c, 119, top + 24, 119 + 68 * progress, top + 29, 3, muted);
            }
        }

        private void drawMood(Canvas c) {
            if (isMusify) { drawMusicPlaylists(c); return; }
            paint.setColor(Color.rgb(24, 50, 76));
            c.drawCircle(180, 150, 85 + 23 * sceneProgress, paint);
            paint.setColor(Color.rgb(29, 68, 98));
            c.drawCircle(180, 150, 72 + 10 * sceneProgress, paint);
            drawMoodFace(c, 180, 150, 40 + 13 * sceneProgress);
            double orbit = sceneProgress * Math.PI * 2;
            paint.setColor(accent);
            c.drawCircle(180 + (float) Math.cos(orbit) * 105,
                    150 + (float) Math.sin(orbit) * 105, 8, paint);
            paint.setColor(Color.rgb(42, 127, 172));
            c.drawCircle(180 + (float) Math.cos(orbit + 2.1) * 105,
                    150 + (float) Math.sin(orbit + 2.1) * 105, 11, paint);
            paint.setColor(Color.rgb(42, 127, 172));
            c.drawCircle(180 + (float) Math.cos(orbit + 4.2) * 105,
                    150 + (float) Math.sin(orbit + 4.2) * 105, 6, paint);
            text(c, "PAUSE · NOTICE · REFLECT", 72, 278, 11, muted, true);
        }

        private void drawMusicPlaylists(Canvas c) {
            roundRect(c, 44, 38, 316, 262, 25, illustrationSurface);
            text(c, "PLAYLISTS", 68, 75, 16, ink, true);
            float offset = 18 * (1f - sceneProgress);
            roundRect(c, 88 + offset, 107, 260 + offset, 227, 15, Color.rgb(68, 54, 21));
            roundRect(c, 73 + offset / 2, 96, 245 + offset / 2, 216, 15, Color.rgb(51, 51, 54));
            roundRect(c, 58, 85, 230, 205, 15, panelSurface);
            roundRect(c, 72, 99, 216, 191, 10, Color.rgb(76, 61, 24));
            paint.setColor(accent);
            c.drawCircle(144, 145, 27 + 4 * sceneProgress, paint);
            text(c, "▶", 144, 153, 21, Color.BLACK, true, true);
            text(c, "MADE FOR YOU", 64, 240, 11, muted, true);
        }

        private void drawMoodFace(Canvas c, float x, float y, float radius) {
            paint.setColor(accent);
            c.drawCircle(x, y, radius, paint);
            paint.setColor(Color.rgb(8, 35, 55));
            c.drawCircle(x - radius * .34f, y - radius * .13f, radius * .07f, paint);
            c.drawCircle(x + radius * .34f, y - radius * .13f, radius * .07f, paint);
            paint.setColor(Color.rgb(8, 35, 55));
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(2.5f, radius * .075f));
            c.drawArc(x - radius * .34f, y - radius * .05f, x + radius * .34f,
                    y + radius * .48f, 15, 150, false, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        private void drawFocusTimer(Canvas c) {
            if (isMusify) { drawMusicTools(c); return; }
            float cx = 180, cy = 146;
            paint.setColor(panelSurface);
            c.drawCircle(cx, cy, 108, paint);
            paint.setColor(Color.rgb(51, 70, 94));
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(9);
            c.drawCircle(cx, cy, 82, paint);
            paint.setColor(accent);
            c.drawArc(cx - 82, cy - 82, cx + 82, cy + 82, -90, timerSweep, false, paint);
            paint.setStyle(Paint.Style.FILL);
            text(c, "25:00", 180, 151, 32, ink, true, true);
            text(c, "FOCUS SESSION", 180, 181, 10, muted, true, true);
            roundRect(c, 115, 253, 245, 274, 10, accent);
            text(c, "START FOCUS", 180, 268, 10, Color.rgb(8, 25, 40), true, true);
        }

        /** Shows small routine steps checking off in sequence, then the streak grows. */
        private void drawHabits(Canvas c) {
            roundRect(c, 42, 32, 318, 268, 25, illustrationSurface);
            text(c, "YOUR ROUTINE", 68, 68, 17, ink, true);
            text(c, "Small steps count", 68, 88, 10, muted, false);

            String[] steps = {"Plan today", "Take a short break", "Check in with yourself"};
            for (int i = 0; i < steps.length; i++) {
                float progress = Math.max(0f, Math.min(1f, (sceneProgress - i * .19f) / .42f));
                if (progress <= 0f) continue;
                float top = 105 + i * 43;
                roundRect(c, 64, top, 64 + 222 * progress, top + 34, 11, panelSurface);
                if (progress > .48f) {
                    paint.setColor(i == 0 ? accent : Color.rgb(70, 119, 151));
                    c.drawCircle(83, top + 17, 8, paint);
                    if (progress > .75f) {
                        line(c, 79, top + 17, 82, top + 20, Color.rgb(8, 25, 40), 2f);
                        line(c, 82, top + 20, 88, top + 13, Color.rgb(8, 25, 40), 2f);
                    }
                    text(c, steps[i], 99, top + 21, 10, ink, true);
                }
            }

            float streakProgress = Math.max(0f, Math.min(1f, (sceneProgress - .64f) / .36f));
            if (streakProgress > 0f) {
                roundRect(c, 64, 242, 64 + 222 * streakProgress, 260, 8,
                        Color.rgb(44, 83, 112));
                text(c, "A STEADY RHYTHM", 175, 255, 9, accent, true, true);
            }
        }

        /** Draws the week as animated bars so the new page has its own entrance motion. */
        private void drawMoodTrends(Canvas c) {
            roundRect(c, 42, 32, 318, 268, 25, illustrationSurface);
            text(c, "MOOD OVER TIME", 66, 68, 17, ink, true);
            text(c, "Notice patterns, without judgment", 66, 88, 9, muted, false);
            roundRect(c, 62, 103, 298, 245, 17, panelSurface);

            float[] heights = {45, 66, 52, 86, 72, 104, 82};
            String[] days = {"M", "T", "W", "T", "F", "S", "S"};
            float base = 220;
            for (int i = 0; i < heights.length; i++) {
                float progress = Math.max(0f, Math.min(1f, (sceneProgress - i * .085f) / .48f));
                if (progress <= 0f) continue;
                float left = 78 + i * 29;
                float barHeight = heights[i] * progress;
                roundRect(c, left, base - barHeight, left + 14, base, 6,
                        i == 5 ? accent : Color.rgb(63, 119, 153));
                text(c, days[i], left + 7, 236, 8, muted, true, true);
            }

            float insightProgress = Math.max(0f, Math.min(1f, (sceneProgress - .68f) / .32f));
            if (insightProgress > 0f) {
                roundRect(c, 66, 247, 66 + 226 * insightProgress, 263, 7,
                        Color.rgb(36, 67, 88));
                text(c, "A LITTLE MORE BALANCED", 179, 258, 8, accent, true, true);
            }
        }

        private void drawMusicTools(Canvas c) {
            roundRect(c, 48, 42, 312, 258, 25, illustrationSurface);
            text(c, "NOW PLAYING", 180, 77, 12, muted, true, true);
            roundRect(c, 83, 91, 277, 180, 18, panelSurface);
            paint.setColor(Color.rgb(66, 53, 23));
            c.drawCircle(180, 135, 34, paint);
            text(c, "♪", 180, 151, 42, accent, true, true);
            int[] heights = {22, 42, 28, 60, 35, 51, 24, 44, 18};
            for (int i = 0; i < heights.length; i++) {
                float wave = .55f + .45f * (float) Math.abs(Math.sin(sceneProgress * 7 + i * .65f));
                float barHeight = heights[i] * wave;
                roundRect(c, 74 + i * 27, 232 - barHeight, 84 + i * 27, 232, 5, accent);
            }
            roundRect(c, 81, 242, 279, 246, 3, Color.rgb(74, 74, 77));
            roundRect(c, 81, 242, 81 + 198 * sceneProgress, 246, 3, accent);
        }

        private void roundRect(Canvas c, float left, float top, float right, float bottom,
                               float radius, int color) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            c.drawRoundRect(left, top, right, bottom, radius, radius, paint);
        }

        private void text(Canvas c, String value, float x, float baseline, float size,
                          int color, boolean bold) {
            text(c, value, x, baseline, size, color, bold, false);
        }

        private void text(Canvas c, String value, float x, float baseline, float size,
                          int color, boolean bold, boolean centered) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            paint.setTextSize(size);
            paint.setTypeface(android.graphics.Typeface.create("sans-serif-rounded",
                    bold ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL));
            if (centered) x -= paint.measureText(value) / 2f;
            c.drawText(value, x, baseline, paint);
        }
    }
}

