package xime.media.ui;

import android.content.Context;
import android.content.res.TypedArray;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;
import java.util.Set;

import xime.ui.layout.CycleLayout;
import xime.ui.view.OrbitScroller;
import xime.media.Metadata;
import xime.media.ui.MediaOrbitAdapter;
import xime.ui.adapter.SingleAdapter;

public class OrbitLayout extends CycleLayout {
    private ConcatAdapter concatAdapter;
    private SingleAdapter footerAdapter;
    private SingleAdapter headerAdapter;
    private MediaOrbitAdapter mediaAdapter;
    private OrbitScroller scrollLine;
    private boolean fileThumbnailsEnabled;

    public OrbitLayout(Context context) {
        super(context);
        init(context, null);
    }

    public OrbitLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context, attrs);
    }

    public OrbitLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context, attrs);
    }

    private void init(Context context, AttributeSet attrs) {
        setClipToPadding(false);
        setOverScrollMode(View.OVER_SCROLL_NEVER);
        
        int orientation = RecyclerView.VERTICAL;
        if (attrs != null) {
            int[] attrsArray = new int[] { android.R.attr.orientation };
            TypedArray a = context.obtainStyledAttributes(attrs, attrsArray);
            orientation = a.getInt(0, RecyclerView.VERTICAL);
            a.recycle();
        }

        LinearLayoutManager lm = new LinearLayoutManager(context, orientation, false);
        lm.setItemPrefetchEnabled(false);
        setLayoutManager(lm);
        setItemViewCacheSize(2);
        setItemAnimator(null);
        
        if (orientation == RecyclerView.VERTICAL) {
            this.scrollLine = new OrbitScroller(4, 4);
            this.scrollLine.attachTo(this);
        }
        
        ConcatAdapter.Config config = new ConcatAdapter.Config.Builder()
                .setIsolateViewTypes(true)
                .setStableIdMode(ConcatAdapter.Config.StableIdMode.ISOLATED_STABLE_IDS)
                .build();
        this.concatAdapter = new ConcatAdapter(config);

        this.mediaAdapter = new MediaOrbitAdapter(null);
        this.mediaAdapter.setFileThumbnailsEnabled(this.fileThumbnailsEnabled);
        this.concatAdapter.addAdapter(this.mediaAdapter);
        setAdapter(this.concatAdapter);

        setupSmoothScroll();
    }

    /**
     * Keeps the list cheap while it is moving.
     *
     * <p>Two things happen when a scroll starts. The adapters are told about
     * it, so they can leave their per row animations alone, and the image
     * requests are paused, so no artwork is decoded while the rows are moving
     * past. Both are undone as soon as the list settles.
     */
    private void setupSmoothScroll() {
        addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                super.onScrollStateChanged(recyclerView, newState);
                try {
                    final boolean scrolling = (newState == RecyclerView.SCROLL_STATE_DRAGGING
                            || newState == RecyclerView.SCROLL_STATE_SETTLING);
                    setScrollingState(scrolling);
                    if (scrolling) {
                        xime.imaging.Prism.pauseRequests(getContext());
                    } else if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                        xime.imaging.Prism.resumeRequests(getContext());
                    }
                } catch (Exception ignored) {}
            }
        });
    }

    /** Tells every adapter in the list that the list is moving. */
    private void setScrollingState(boolean scrolling) {
        if (this.concatAdapter == null) return;
        for (RecyclerView.Adapter<?> adapter : this.concatAdapter.getAdapters()) {
            if (adapter instanceof ScrollStateAware) {
                ((ScrollStateAware) adapter).setScrolling(scrolling);
            }
        }
    }

    /**
     * Replaces the built in media adapter with one of your own.
     *
     * <p>The adapter takes the place of the media adapter, so the header and
     * footer views and the scroll handling all keep working. Doing it through
     * here rather than by calling {@code setAdapter} keeps the list on the
     * single adapter the layout was built around.
     */
    public void setContentAdapter(RecyclerView.Adapter<?> adapter) {
        if (adapter == null || this.concatAdapter == null) return;
        if (!adapter.hasStableIds()) {
            // The chain the layout is built around keeps stable ids, so that
            // the rows keep their identity while the list is filtered. An
            // adapter that does not have them gets a chain of its own that
            // does not ask for them, rather than bringing the whole list
            // down.
            ConcatAdapter.Config config = new ConcatAdapter.Config.Builder()
                    .setIsolateViewTypes(true)
                    .setStableIdMode(ConcatAdapter.Config.StableIdMode.NO_STABLE_IDS)
                    .build();
            ConcatAdapter replacement = new ConcatAdapter(config);
            if (this.headerAdapter != null) replacement.addAdapter(this.headerAdapter);
            replacement.addAdapter(adapter);
            if (this.footerAdapter != null) replacement.addAdapter(this.footerAdapter);
            this.concatAdapter = replacement;
            setAdapter(replacement);
            return;
        }
        final int index = this.concatAdapter.getAdapters().indexOf(this.mediaAdapter);
        this.concatAdapter.removeAdapter(this.mediaAdapter);
        if (index >= 0) {
            this.concatAdapter.addAdapter(index, adapter);
        } else {
            this.concatAdapter.addAdapter(adapter);
        }
    }

    public OrbitScroller getScrollLine() {
        return this.scrollLine;
    }

    public void setScrollOffsets(int topDp, int bottomDp) {
        if (this.scrollLine != null) {
            this.scrollLine.setOffsets(topDp, bottomDp);
        }
    }

    public void setHeaderView(View headerView) {
        if (this.headerAdapter != null) {
            this.concatAdapter.removeAdapter(this.headerAdapter);
        }
        if (headerView != null) {
            this.headerAdapter = new SingleAdapter(headerView);
            this.concatAdapter.addAdapter(0, this.headerAdapter);
        }
    }

    public View getHeaderView() {
        return this.headerAdapter != null ? this.headerAdapter.getView() : null;
    }

    public void setFooterView(View footerView) {
        if (this.footerAdapter != null) {
            this.concatAdapter.removeAdapter(this.footerAdapter);
        }
        if (footerView != null) {
            this.footerAdapter = new SingleAdapter(footerView);
            this.concatAdapter.addAdapter(this.concatAdapter.getAdapters().size(), this.footerAdapter);
        }
    }

    public void setMediaItems(List<Metadata> items) {
        this.mediaAdapter.setItems(items);
    }

    /** Enables image/video previews for filesystem rows in this list. */
    public void setFileThumbnailsEnabled(boolean enabled) {
        this.fileThumbnailsEnabled = enabled;
        if (this.mediaAdapter != null) this.mediaAdapter.setFileThumbnailsEnabled(enabled);
    }

    public void setOnItemClickListener(MediaOrbitAdapter.OnItemClickListener listener) {
        this.mediaAdapter.setListener(listener);
    }

    public void setPlayingId(String playingId) {
        this.mediaAdapter.setPlayingId(playingId);
    }

    public void applyTheme(int primaryColor, int onPrimaryColor, int surfaceColor, int onSurfaceColor) {
        this.mediaAdapter.applyTheme(primaryColor, onPrimaryColor, surfaceColor, onSurfaceColor);
    }

    private SwipeSelector swipeSelector;

    /** File manager gestures: swiping a row sideways picks it, a second swipe picks the range between them, and a
     * long press shows the options instead of starting a selection. */
    public void setSwipeToSelect(boolean enabled) {
        this.mediaAdapter.setSwipeSelects(enabled);
        if (enabled && swipeSelector == null) {
            swipeSelector = new SwipeSelector();
            addOnItemTouchListener(swipeSelector);
        } else if (!enabled && swipeSelector != null) {
            removeOnItemTouchListener(swipeSelector);
            swipeSelector = null;
        }
    }

    private final class SwipeSelector extends RecyclerView.SimpleOnItemTouchListener {
        private float downX, downY;
        private RecyclerView.ViewHolder row;
        private boolean swiping;

        @Override
        public boolean onInterceptTouchEvent(@androidx.annotation.NonNull RecyclerView list,
                                             @androidx.annotation.NonNull android.view.MotionEvent event) {
            switch (event.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    downX = event.getX();
                    downY = event.getY();
                    swiping = false;
                    android.view.View child = findChildViewUnder(downX, downY);
                    row = child == null ? null : getChildViewHolder(child);
                    break;
                case android.view.MotionEvent.ACTION_MOVE:
                    float dx = Math.abs(event.getX() - downX);
                    // Clearly sideways, so that scrolling the list never picks a row.
                    if (row instanceof MediaOrbitAdapter.ViewHolder
                            && dx > android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop()
                            && dx > 1.5f * Math.abs(event.getY() - downY)) {
                        swiping = true;
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    break;
                default:
                    break;
            }
            return swiping;
        }

        @Override
        public void onTouchEvent(@androidx.annotation.NonNull RecyclerView list,
                                 @androidx.annotation.NonNull android.view.MotionEvent event) {
            if (!swiping || row == null) return;
            float density = getResources().getDisplayMetrics().density;
            float dx = event.getX() - downX;
            int action = event.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_MOVE) {
                row.itemView.setTranslationX(Math.max(-96 * density, Math.min(96 * density, dx)));
            } else if (action == android.view.MotionEvent.ACTION_UP
                    || action == android.view.MotionEvent.ACTION_CANCEL) {
                row.itemView.animate().translationX(0f).setDuration(160).start();
                swiping = false;
                if (action == android.view.MotionEvent.ACTION_UP && Math.abs(dx) >= 48 * density) {
                    mediaAdapter.swipeSelect(row.getBindingAdapterPosition());
                }
            }
        }
    }

    public void setSelectionMode(boolean mode) {
        this.mediaAdapter.setSelectionMode(mode);
    }

    public boolean isSelectionMode() {
        return this.mediaAdapter.isSelectionMode();
    }

    public Set<String> getSelectedIds() {
        return this.mediaAdapter.getSelectedIds();
    }

    public void setSelectionListener(MediaOrbitAdapter.SelectionListener listener) {
        this.mediaAdapter.setSelectionListener(listener);
    }

    /**
     * The multi selection of the list.
     *
     * <p>It is the same state in every list, so a screen can show how many
     * rows are picked and leave the selection when the back button is used.
     */
    public ListSelection getSelection() {
        return this.mediaAdapter.getSelection();
    }

    public void toggleSelection(String id) {
        this.mediaAdapter.toggleSelection(id);
    }

    public void selectAll() {
        this.mediaAdapter.selectAll();
    }

    public void clearSelection() {
        this.mediaAdapter.clearSelection();
    }
}

