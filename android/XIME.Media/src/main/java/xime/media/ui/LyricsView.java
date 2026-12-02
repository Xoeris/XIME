package xime.media.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import xime.ui.layout.CycleLayout;
import xime.ui.view.TextView;
import xime.media.music.lyrics.Lyrics;

import android.text.style.StyleSpan;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import androidx.recyclerview.widget.LinearSmoothScroller;

public class LyricsView extends CycleLayout {
    /** Where the active line rests inside the view, as a share of its height. */
    private static final float FOCAL_RATIO = 0.36f;

    private int activeLineIndex = -1;
    private final int inactiveColor = 0x60FFFFFF;
    private final int highlightColor = 0xFFFFFFFF;
    private final int futureColor = 0x80FFFFFF;
    private int primaryColor = 0xFF00FFFF;
    private LyricsAdapter adapter;

    public interface OnActiveLineChangedListener {
        void onActiveLineChanged(int position, int top, int height);
    }
    private OnActiveLineChangedListener activeLineListener;

    public interface OnWordClickListener {
        void onWordClick(Lyrics.LyricLine line, int wordIndex, long targetTimeMs);
    }
    private OnWordClickListener wordClickListener;

    public void setOnActiveLineChangedListener(OnActiveLineChangedListener listener) {
        this.activeLineListener = listener;
    }

    public void setOnWordClickListener(OnWordClickListener listener) {
        this.wordClickListener = listener;
    }

    public LyricsView(@NonNull Context context) {
        super(context);
        init(context);
    }

    public LyricsView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public LyricsView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private boolean isUserScrolling = false;
    /** True while a full screen morph owns the lines and the follow scroll is held back. */
    private boolean isAutoScrollSuspended = false;
    private long lastUserScrollTime = 0;
    private static final long SCROLL_RESUME_DELAY_MS = 4000;

    private void init(Context context) {
        setLayoutManager(new LinearLayoutManager(context));
        // Change animations cross-fade/replace holders on every notifyItemChanged, which
        // leaves the per-word highlight frozen on stale text. Lyrics must update in place.
        setItemAnimator(null);
        this.adapter = new LyricsAdapter();
        setAdapter(this.adapter);
        setClipToPadding(false);
        setOverScrollMode(OVER_SCROLL_NEVER);

        addOnScrollListener(new OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                if (newState == SCROLL_STATE_DRAGGING) {
                    isUserScrolling = true;
                    lastUserScrollTime = System.currentTimeMillis();
                }
            }
        });

        addItemDecoration(new ItemDecoration() {
            @Override
            public void getItemOffsets(@NonNull android.graphics.Rect outRect, @NonNull android.view.View view, @NonNull RecyclerView parent, @NonNull State state) {
                int pos = parent.getChildAdapterPosition(view);
                int count = state.getItemCount();
                if (pos == RecyclerView.NO_POSITION || adapter == null || adapter.getItemViewType(pos) == VIEW_TYPE_STATUS) {
                    outRect.set(0, 0, 0, 0);
                    return;
                }
                int parentH = parent.getHeight();
                int bottomPadding = parentH > 0 ? (parentH / 2) : dp(200);
                int bottom = (pos == count - 1) ? bottomPadding : 0;
                outRect.set(0, 0, 0, bottom);
            }
        });
        
        try {
            primaryColor = androidx.core.content.ContextCompat.getColor(context, xime.R.color.xoeris_primary);
        } catch (Exception ignored) {}
    }

    /**
     * A parent inside the player can be left marked "layout requested", and Android then drops every later request.
     * New lines would be drawn into the old line heights, or not appear until a scroll, so lay out here if the
     * normal pass did not.
     */
    @Override
    public void requestLayout() {
        super.requestLayout();
        // RecyclerView calls this from its constructor, before the field below exists.
        if (relayout != null) {
            removeCallbacks(relayout);
            post(relayout);
        }
    }

    // A posted message runs after any pending layout pass, so isLayoutRequested() here means it was missed.
    private final Runnable relayout = () -> {
        if (!isLayoutRequested() || isInLayout() || getWidth() == 0 || getHeight() == 0) return;
        measure(MeasureSpec.makeMeasureSpec(getWidth(), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(getHeight(), MeasureSpec.EXACTLY));
        layout(getLeft(), getTop(), getRight(), getBottom());
    };

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w != oldw && w > 0) {
            post(() -> {
                for (int i = 0; i < getChildCount(); i++) {
                    getChildAt(i).requestLayout();
                }
                if (adapter != null) {
                    adapter.notifyDataSetChanged();
                }
                if (activeLineIndex >= 0) {
                    scrollToActiveLineInstant();
                }
            });
        }
        if (h != oldh) {
            invalidateItemDecorations();
            if (activeLineIndex >= 0 && oldh == 0) {
                post(this::scrollToActiveLineInstant);
            }
        }
    }

    private static final int VIEW_TYPE_LINE = 0;
    private static final int VIEW_TYPE_STATUS = 1;

    private boolean isLoading = false;
    private String statusMessage = null;

    public void setLoading(boolean loading) {
        setLoading(loading, "Loading lyrics...");
    }

    public void setLoading(boolean loading, @Nullable String message) {
        this.isLoading = loading;
        this.statusMessage = message;
        if (loading) {
            this.activeLineIndex = -1;
        }
        if (this.adapter != null) {
            this.adapter.notifyDataSetChanged();
        }
    }

    public void setMessage(@Nullable String message) {
        this.isLoading = false;
        this.statusMessage = message;
        if (message != null) {
            this.activeLineIndex = -1;
        }
        if (this.adapter != null) {
            this.adapter.notifyDataSetChanged();
        }
    }

    public boolean isLoading() {
        return isLoading;
    }

    public void setLyrics(@Nullable Lyrics lyrics) {
        this.isLoading = false;
        this.statusMessage = null;
        this.isUserScrolling = false;
        if (lyrics != null && !lyrics.getLines().isEmpty()) {
            this.adapter.setLines(lyrics.getLines());
        } else {
            this.adapter.setLines(new ArrayList<>());
            this.statusMessage = "No lyrics found";
        }
        this.activeLineIndex = -1;
        scrollToPosition(0);
        post(() -> scrollToPosition(0));
    }

    /**
     * Pushes an updated set of lines whose per-word timings have been refined
     * live (e.g. by AsrEngine/LyricsAligner as offline ASR recognizes more of
     * the track). Unlike setLyrics(), this preserves the current active line
     * and scroll position instead of resetting them, since it represents a
     * timing refinement of the same song rather than a new song being loaded.
     */
    public void setAlignedLines(@Nullable List<Lyrics.LyricLine> lines) {
        if (lines == null) return;
        this.adapter.setLinesPreservingPosition(lines);
    }

    public void setActiveLine(int index) {
        setActiveLine(index, !isUserScrolling && !isAutoScrollSuspended);
    }

    /**
     * Suspends the automatic follow of the active line.
     *
     * The lyrics follow the song while it plays. During a full screen morph the
     * lines are interpolated towards the embedded card, and a follow scroll would
     * move them on their own at the same time, which shows up as a whole line
     * sliding away mid-transition.
     */
    public void suspendAutoScroll() {
        isAutoScrollSuspended = true;
    }

    /** Resumes the automatic follow of the active line. */
    public void resumeAutoScrollAfterMorph() {
        isAutoScrollSuspended = false;
    }

    public void setActiveLine(int index, boolean shouldScroll) {
        if (index == this.activeLineIndex || index < 0 || index >= this.adapter.getItemCount()) {
            return;
        }
        int oldIndex = this.activeLineIndex;
        this.activeLineIndex = index;
        this.adapter.resetWordIndex();
        
        if (oldIndex != -1) {
            this.adapter.notifyItemChanged(oldIndex);
        }
        this.adapter.notifyItemChanged(this.activeLineIndex);

        if (shouldScroll) {
            scrollToActiveLine(index);
        }
        
        if (activeLineListener != null) {
            post(() -> {
                RecyclerView.ViewHolder holder = findViewHolderForAdapterPosition(index);
                if (holder != null) {
                    activeLineListener.onActiveLineChanged(index, holder.itemView.getTop(), holder.itemView.getHeight());
                }
            });
        }
    }

    public int getActiveLineIndex() {
        return activeLineIndex;
    }

    public void resumeAutoScroll() {
        this.isUserScrolling = false;
        scrollToActiveLine();
    }

    public void scrollToActiveLine() {
        if (activeLineIndex >= 0) {
            scrollToActiveLine(activeLineIndex);
            if (activeLineListener != null) {
                post(() -> {
                    RecyclerView.ViewHolder holder = findViewHolderForAdapterPosition(activeLineIndex);
                    if (holder != null) {
                        activeLineListener.onActiveLineChanged(activeLineIndex, holder.itemView.getTop(), holder.itemView.getHeight());
                    }
                });
            }
        }
    }

    public void scrollToActiveLineInstant() {
        if (activeLineIndex >= 0) {
            scrollToActiveLineInstant(activeLineIndex);
        }
    }

    public void scrollToActiveLineInstant(int index) {
        scrollToActiveLineInstant(index, (int) (getHeight() * FOCAL_RATIO));
    }

    /**
     * Scrolls the active line to the same offset inside {@code reference}'s
     * content that the embedded card shows it at.
     *
     * The full screen view and the embedded card are different heights, so
     * scrolling to the same ratio would leave the active line at a different
     * place in each. The line that is playing has to end up exactly where the
     * embedded card shows it, otherwise the whole block of lyrics jumps when
     * the morph ends.
     */
    public void scrollToActiveLineInstantMatching(@Nullable View reference) {
        final int h = reference != null ? reference.getHeight() : 0;
        if (h <= 0) {
            scrollToActiveLineInstant(activeLineIndex);
            return;
        }
        scrollToActiveLineInstant(activeLineIndex, (int) (h * FOCAL_RATIO));
    }

    private void scrollToActiveLineInstant(int index, int focalY) {
        if (index < 0 || adapter == null || index >= adapter.getItemCount()) return;
        RecyclerView.LayoutManager lm = getLayoutManager();
        if (!(lm instanceof LinearLayoutManager)) return;
        LinearLayoutManager llm = (LinearLayoutManager) lm;

        if (getHeight() == 0) {
            post(() -> scrollToActiveLineInstant(index, focalY));
            return;
        }

        llm.scrollToPositionWithOffset(index, focalY);
    }

    public void scrollToActiveLine(int index) {
        if (index < 0 || adapter == null || index >= adapter.getItemCount()) return;

        RecyclerView.LayoutManager lm = getLayoutManager();
        if (!(lm instanceof LinearLayoutManager)) return;

        if (getHeight() == 0) {
            post(() -> scrollToActiveLine(index));
            return;
        }

        LinearSmoothScroller smoothScroller = new LinearSmoothScroller(getContext()) {
            @Override
            protected int getVerticalSnapPreference() {
                return LinearSmoothScroller.SNAP_TO_START;
            }

            @Override
            public int calculateDyToMakeVisible(android.view.View view, int snapPreference) {
                final RecyclerView.LayoutManager layoutManager = getLayoutManager();
                if (layoutManager == null) {
                    return super.calculateDyToMakeVisible(view, snapPreference);
                }
                int viewTop = layoutManager.getDecoratedTop(view);
                int viewHeight = layoutManager.getDecoratedMeasuredHeight(view);
                int viewCenter = viewTop + viewHeight / 2;
                // Target focal point at ~36% down the container (comfortably in upper third/half, matching modern music players)
                int targetFocalY = (int) (layoutManager.getHeight() * FOCAL_RATIO);
                return targetFocalY - viewCenter;
            }

            @Override
            protected float calculateSpeedPerPixel(android.util.DisplayMetrics displayMetrics) {
                return 35f / displayMetrics.densityDpi;
            }
        };
        smoothScroller.setTargetPosition(index);
        lm.startSmoothScroll(smoothScroller);
    }

    public void updateProgress(long timeMs, @Nullable Lyrics lyrics) {
        if (lyrics == null) return;
        int index = lyrics.getLineIndexForTime(timeMs);
        adapter.currentTime = timeMs;
        if (isUserScrolling && System.currentTimeMillis() - lastUserScrollTime > SCROLL_RESUME_DELAY_MS) {
            isUserScrolling = false;
        }
        if (index != -1) {
            if (index != activeLineIndex) {
                setActiveLine(index, !isUserScrolling && !isAutoScrollSuspended);
            }
            adapter.setCurrentTime(timeMs, index);
        }
        // Long instrumental bridge: animate the dots that sit above the upcoming line.
        if (lyrics.isSynced()) {
            adapter.driveInterlude(index + 1, timeMs);
        }
    }

    private class LyricsAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        /** Gaps at least this long between lines get the triple-dot interlude. */
        private static final long INTERLUDE_MIN_MS = 5000;

        private List<Lyrics.LyricLine> lines = new ArrayList<>();
        private long[] gapStarts = new long[0];
        private long[] gapEnds = new long[0];
        private long currentTime = -1;
        private int interludeScrolledTo = -1;

        public void setLines(List<Lyrics.LyricLine> lines) {
            this.lines = lines;
            this.interludeScrolledTo = -1;
            computeGaps();
            notifyDataSetChanged();
        }

        public void setLinesPreservingPosition(List<Lyrics.LyricLine> lines) {
            this.lines = lines;
            computeGaps();
            // Timing refinement of the same song: rebind, no scroll/active-line reset.
            notifyItemRangeChanged(0, lines.size(), "WORD_SYNC");
        }

        public void resetWordIndex() {
        }

        private long lineEnd(Lyrics.LyricLine l) {
            if (l.words.isEmpty()) return l.time + Math.min(Math.max(l.duration, 0), 2500);
            Lyrics.LyricLine.Word w = l.words.get(l.words.size() - 1);
            long s = w.startTime < 0 ? l.time : w.startTime;
            return s + Math.min(Math.max(w.duration, 0), 2500);
        }

        private void computeGaps() {
            int n = lines.size();
            gapStarts = new long[n];
            gapEnds = new long[n];
            for (int i = 0; i < n; i++) {
                long start = i == 0 ? 0 : lineEnd(lines.get(i - 1));
                long end = lines.get(i).time;
                if (end - start >= INTERLUDE_MIN_MS && end > 0) {
                    gapStarts[i] = start;
                    gapEnds[i] = end;
                } else {
                    gapStarts[i] = -1;
                    gapEnds[i] = -1;
                }
            }
        }

        public void setCurrentTime(long time, int activeIndex) {
            if (activeIndex < 0 || activeIndex >= lines.size()) return;
            this.currentTime = time;
            RecyclerView.ViewHolder vh = findViewHolderForAdapterPosition(activeIndex);
            if (vh instanceof LyricViewHolder) {
                ((LyricViewHolder) vh).view.setClock(time);
            }
        }

        public void driveInterlude(int next, long time) {
            if (next < 0 || next >= lines.size() || gapStarts.length <= next) return;
            if (gapStarts[next] < 0 || time < gapStarts[next] || time > gapEnds[next]) return;
            if (interludeScrolledTo != next) {
                interludeScrolledTo = next;
                scrollToActiveLine(next);
            }
            RecyclerView.ViewHolder vh = findViewHolderForAdapterPosition(next);
            if (vh instanceof LyricViewHolder) {
                ((LyricViewHolder) vh).view.setClock(time);
            }
        }

        @Override
        public int getItemViewType(int position) {
            if (isLoading || statusMessage != null || lines.isEmpty()) {
                return VIEW_TYPE_STATUS;
            }
            return VIEW_TYPE_LINE;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            if (viewType == VIEW_TYPE_STATUS) {
                android.widget.FrameLayout container = new android.widget.FrameLayout(parent.getContext());
                container.setLayoutParams(new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        parent.getHeight() > 0 ? parent.getHeight() : dp(260)));
                TextView tv = new TextView(parent.getContext());
                tv.setId(android.R.id.text1);
                android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.gravity = Gravity.CENTER;
                tv.setLayoutParams(lp);
                tv.setTextColor(0xB3FFFFFF);
                tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 17f);
                tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                tv.setGravity(Gravity.CENTER);
                container.addView(tv);
                return new StatusViewHolder(container, tv);
            }

            LyricLineView v = new LyricLineView(parent.getContext());
            v.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            v.setGlowColor(primaryColor);
            v.setOnWordClickListener((line, wordIndex, targetTimeMs) -> {
                if (wordClickListener != null) {
                    wordClickListener.onWordClick(line, wordIndex, targetTimeMs);
                }
            });
            return new LyricViewHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder rawHolder, int position) {
            onBindViewHolder(rawHolder, position, new ArrayList<>());
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder rawHolder, int position, @NonNull List<Object> payloads) {
            if (rawHolder instanceof StatusViewHolder) {
                StatusViewHolder holder = (StatusViewHolder) rawHolder;
                if (isLoading) {
                    holder.text.setText(statusMessage != null ? statusMessage : "Loading lyrics...");
                } else if (statusMessage != null) {
                    holder.text.setText(statusMessage);
                } else {
                    holder.text.setText("No lyrics available");
                }
                return;
            }

            LyricViewHolder holder = (LyricViewHolder) rawHolder;
            Lyrics.LyricLine line = this.lines.get(position);
            LyricLineView v = holder.view;
            v.setLine(line, gapStarts[position], gapEnds[position]);
            if (currentTime >= 0) v.setClock(currentTime);
            if (payloads.contains("WORD_SYNC")) return;

            boolean act = position == activeLineIndex;
            v.setActive(act);
            boolean hasDots = gapStarts[position] >= 0;
            // Lines with dots must not be dimmed/blurred as a whole view, or the dots look inactive.
            v.setTextAlpha(hasDots && !act ? 0.45f : 1f);
            float alpha = (act || hasDots) ? 1.0f : 0.45f;
            float scale = act ? 1.0f : 0.92f;
            v.animate().cancel();
            if (holder.boundPosition != position) {
                // Freshly (re)used for another line: snap, don't animate from stale values.
                v.setAlpha(alpha);
                v.setScaleX(scale);
                v.setScaleY(scale);
            } else {
                v.animate().alpha(alpha).scaleX(scale).scaleY(scale)
                        .setDuration(380).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
            }
            holder.boundPosition = position;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                v.setRenderEffect((act || hasDots) ? null : RenderEffect.createBlurEffect(6f, 6f, Shader.TileMode.CLAMP));
            }
        }

        @Override
        public int getItemCount() {
            if (isLoading || statusMessage != null || lines.isEmpty()) {
                return 1;
            }
            return this.lines.size();
        }
    }

    private static class StatusViewHolder extends RecyclerView.ViewHolder {
        final TextView text;
        StatusViewHolder(android.view.View itemView, TextView text) {
            super(itemView);
            this.text = text;
        }
    }

    private static class LyricViewHolder extends RecyclerView.ViewHolder {
        final LyricLineView view;
        int boundPosition = -1;

        LyricViewHolder(LyricLineView itemView) {
            super(itemView);
            this.view = itemView;
        }
    }

    private int dp(float value) {
        return (int) (getResources().getDisplayMetrics().density * value);
    }
}
