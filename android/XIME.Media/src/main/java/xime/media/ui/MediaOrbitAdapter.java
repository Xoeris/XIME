package xime.media.ui;

import android.content.res.ColorStateList;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import xime.imaging.Prism;
import xime.imaging.PrismOptions;
import xime.imaging.DiskCacheStrategy;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import xime.ui.common.IconButton;

import xime.R;
import xime.media.Metadata;
import xime.ui.layout.CardLayout;

public class MediaOrbitAdapter extends RecyclerView.Adapter<MediaOrbitAdapter.ViewHolder> implements ScrollStateAware {
    private static final ExecutorService diffExecutor = Executors.newSingleThreadExecutor();
    private static final PrismOptions PRISM_OPTIONS = new PrismOptions()
            .placeholder(R.drawable.xoeris_music_note)
            .error(R.drawable.xoeris_music_note)
            .diskCacheStrategy(DiskCacheStrategy.ALL)
            .preferRgb565()
            .centerCrop();

    protected List<Metadata> items = new ArrayList<>();
    private int itemsGeneration = 0;
    private int lastAnimatedPosition = -1;
    private OnItemClickListener listener;
    private boolean isScrolling = false;
    
    private int primaryColor;
    private int surfaceColor;
    private int onSurfaceColor;
    private ColorStateList rippleColorList;
    private String playingId;
    private int playingIndex = -1;
    private boolean fileThumbnailsEnabled;

    private final ListSelection selection = new ListSelection();
    private SelectionListener selectionListener;

    public interface SelectionListener {
        void onSelectionModeChanged(boolean mode);
        void onSelectionCountChanged(int count);
    }

    /** The selection of the list. */
    public ListSelection getSelection() {
        return this.selection;
    }

    public void setSelectionListener(SelectionListener listener) {
        this.selectionListener = listener;
    }

    public void setSelectionMode(boolean mode) {
        if (mode == this.selection.isActive()) return;
        this.selection.setActive(mode);
    }

    public boolean isSelectionMode() {
        return this.selection.isActive();
    }

    public void toggleSelection(String id) {
        this.selection.toggle(id);
        notifyDataSetChanged();
    }

    /** File manager gestures: a long press shows a row's options, and swiping rows picks them. */
    private boolean swipeSelects;
    /** The row swiped first; the next swipe picks everything from it to the swiped row. */
    private String swipeAnchor;

    void setSwipeSelects(boolean enabled) {
        this.swipeSelects = enabled;
    }

    void swipeSelect(int position) {
        if (position < 0 || position >= items.size() || isParentLink(items.get(position))) return;
        String id = getItemIdentifier(items.get(position));
        if (!selection.isActive()) {
            swipeAnchor = null;
            setSelectionMode(true);
        }
        int anchor = -1;
        for (int i = 0; swipeAnchor != null && i < items.size(); i++) {
            if (getItemIdentifier(items.get(i)).equals(swipeAnchor)) anchor = i;
        }
        // An anchor that was unpicked or filtered away no longer starts a range.
        if (anchor >= 0 && !selection.isSelected(swipeAnchor)) anchor = -1;
        if (anchor >= 0 && anchor != position) {
            for (int i = Math.min(anchor, position); i <= Math.max(anchor, position); i++) {
                if (!isParentLink(items.get(i))) selection.add(getItemIdentifier(items.get(i)));
            }
            swipeAnchor = null;
            selection.notifyCountChanged();
            notifyDataSetChanged();
            return;
        }
        swipeAnchor = selection.isSelected(id) ? null : id;
        toggleSelection(id);
    }

    public void clearSelection() {
        this.selection.clear();
        notifyDataSetChanged();
    }

    /** The ".." row of a file list: it leads to the parent folder and can never be picked. */
    public static Metadata parentLink(String directory) {
        return new Metadata.Builder().setTitle("..").setArtist("Parent folder")
                .setPath(directory + "/..").build();
    }

    public static boolean isParentLink(Metadata item) {
        return item != null && "..".equals(item.getTitle())
                && item.getPath() != null && item.getPath().endsWith("/..");
    }

    public void selectAll() {
        for (Metadata item : items) {
            // Picking ".." would let Delete or Move act on the parent folder itself.
            if (isParentLink(item)) continue;
            this.selection.add(getItemIdentifier(item));
        }
        this.selection.notifyCountChanged();
        notifyDataSetChanged();
    }

    public Set<String> getSelectedIds() {
        return this.selection.getSelectedIds();
    }

    private String getItemIdentifier(Metadata item) {
        if (item.getPath() != null) return item.getPath();
        return item.getTitle() + "|" + (item.getArtist() != null ? item.getArtist() : "");
    }

    public interface OnItemClickListener {
        void onItemClick(Metadata metadata, int position);
        default void onItemClick(Metadata metadata, int position, View sourceCard) {
            onItemClick(metadata, position);
        }
        default void onItemMoreClick(Metadata metadata, View view) {}
        default void onItemLongClick(Metadata metadata, int position, View view) {}
    }

    private static final String SELECTION_CHANGED = "SELECTION_CHANGED";

    public MediaOrbitAdapter(OnItemClickListener listener) {
        this.listener = listener;
        setHasStableIds(true);
        this.selection.addListener(new ListSelection.Listener() {
            @Override
            public void onSelectionModeChanged(boolean active) {
                if (!active) swipeAnchor = null;
                if (selectionListener != null) selectionListener.onSelectionModeChanged(active);
                // The rows carry a tick while the list is picking them, so
                // they have to be drawn again when the picking ends.
                notifyDataSetChanged();
            }

            @Override
            public void onSelectionCountChanged(int count) {
                if (selectionListener != null) selectionListener.onSelectionCountChanged(count);
                // Only the ticks change, so the rows are not rebound in full.
                notifyItemRangeChanged(0, getItemCount(), SELECTION_CHANGED);
            }
        });
    }

    public void setListener(OnItemClickListener listener) {
        this.listener = listener;
    }

    /** Enables image/video previews for filesystem rows instead of file-type icons. */
    public void setFileThumbnailsEnabled(boolean enabled) {
        if (this.fileThumbnailsEnabled == enabled) return;
        this.fileThumbnailsEnabled = enabled;
        notifyDataSetChanged();
    }

    @Override
    public void setScrolling(boolean scrolling) {
        this.isScrolling = scrolling;
    }

    public void setPlayingId(String playingId) {
        if (!Objects.equals(this.playingId, playingId)) {
            String oldId = this.playingId;
            this.playingId = playingId;
            
            for (int i = 0; i < items.size(); i++) {
                Metadata item = items.get(i);
                String id = item.getPath() != null ? item.getPath() : item.getTitle();
                if (Objects.equals(id, oldId) || Objects.equals(id, playingId) || i == playingIndex) {
                    notifyItemChanged(i, "PLAYING_STATE_CHANGED");
                }
            }
        }
    }

    public void setPlayingIndex(int index) {
        if (this.playingIndex != index) {
            int oldIndex = this.playingIndex;
            this.playingIndex = index;
            if (oldIndex != -1) notifyItemChanged(oldIndex, "PLAYING_STATE_CHANGED");
            if (playingIndex != -1) notifyItemChanged(playingIndex, "PLAYING_STATE_CHANGED");
        }
    }

    public void setItems(List<Metadata> newItems) {
        final int generation = ++this.itemsGeneration;
        final List<Metadata> newList = newItems != null ? new ArrayList<>(newItems) : new ArrayList<>();
        final List<Metadata> oldList = new ArrayList<>(this.items);
        
        if (oldList.isEmpty() || newList.isEmpty()) {
            this.items = newList;
            this.lastAnimatedPosition = -1;
            notifyDataSetChanged();
            return;
        }

        diffExecutor.execute(() -> {
            if (generation != this.itemsGeneration) return;
            DiffUtil.DiffResult result = DiffUtil.calculateDiff(new DiffUtil.Callback() {
                @Override public int getOldListSize() { return oldList.size(); }
                @Override public int getNewListSize() { return newList.size(); }
                @Override
                public boolean areItemsTheSame(int oldPos, int newPos) {
                    Metadata oldItem = oldList.get(oldPos);
                    Metadata newItem = newList.get(newPos);
                    String oldId = oldItem.getPath() != null ? oldItem.getPath() : oldItem.getTitle();
                    String newId = newItem.getPath() != null ? newItem.getPath() : newItem.getTitle();
                    return Objects.equals(oldId, newId);
                }
                @Override
                public boolean areContentsTheSame(int oldPos, int newPos) {
                    Metadata oldItem = oldList.get(oldPos);
                    Metadata newItem = newList.get(newPos);
                    return Objects.equals(oldItem.getTitle(), newItem.getTitle()) &&
                           Objects.equals(oldItem.getArtist(), newItem.getArtist()) &&
                           Objects.equals(oldItem.getAlbum(), newItem.getAlbum()) &&
                           Objects.equals(oldItem.getArtUri(), newItem.getArtUri()) &&
                           oldItem.getDuration() == newItem.getDuration();
                }
            });
            
            new Handler(Looper.getMainLooper()).post(() -> {
                if (generation != this.itemsGeneration) return;
                boolean matchesOld = this.items.size() == oldList.size();
                this.items = newList;
                this.lastAnimatedPosition = -1;
                if (matchesOld) {
                    result.dispatchUpdatesTo(this);
                } else {
                    notifyDataSetChanged();
                }
            });
        });
    }

    public List<Metadata> getItems() { return items; }

    public void applyTheme(int primaryColor, int onPrimaryColor, int surfaceColor, int onSurfaceColor) {
        if (this.primaryColor == primaryColor && this.surfaceColor == surfaceColor && this.onSurfaceColor == onSurfaceColor) {
            return;
        }
        this.primaryColor = primaryColor;
        this.surfaceColor = surfaceColor;
        this.onSurfaceColor = onSurfaceColor;
        
        int alphaColor = (primaryColor & 0x00FFFFFF) | 0x15000000;
        int pressedColor = (primaryColor & 0x00FFFFFF) | 0x25000000;
        this.rippleColorList = new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_pressed}, new int[]{}},
                new int[]{pressedColor, alphaColor}
        );
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.media_row_item_standard, parent, false);
        ViewHolder hh = new ViewHolder(view);
        setupViewHolderListeners(hh);
        return hh;
    }

    protected void setupViewHolderListeners(ViewHolder hh) {
        View clickableArea = hh.mediaRowContent != null ? hh.mediaRowContent : hh.itemView;
        clickableArea.setOnClickListener(h -> {
            int currentPos = hh.getBindingAdapterPosition();
            if (currentPos != RecyclerView.NO_POSITION && currentPos < items.size()) {
                // Picking needs no item listener: a picking-only screen has none.
                if (selection.isActive()) {
                    if (!isParentLink(items.get(currentPos))) {
                        toggleSelection(getItemIdentifier(items.get(currentPos)));
                    }
                } else if (listener != null) {
                    Metadata item = items.get(currentPos);
                    View source = isFileThumbnailItem(item) ? hh.image : h;
                    listener.onItemClick(item, currentPos, source);
                }
            }
        });

        clickableArea.setOnLongClickListener(h -> {
            int currentPos = hh.getBindingAdapterPosition();
            if (listener != null && currentPos != RecyclerView.NO_POSITION && currentPos < items.size()) {
                if (isParentLink(items.get(currentPos))) return true;
                if (swipeSelects) {
                    // On a picked row the options are for the whole selection; elsewhere for that row.
                    if (selection.isActive()
                            && selection.isSelected(getItemIdentifier(items.get(currentPos)))) {
                        listener.onItemLongClick(items.get(currentPos), currentPos, h);
                    } else {
                        listener.onItemMoreClick(items.get(currentPos), h);
                    }
                    return true;
                }
                if (!selection.isActive()) {
                    setSelectionMode(true);
                    toggleSelection(getItemIdentifier(items.get(currentPos)));
                    return true;
                }
                listener.onItemLongClick(items.get(currentPos), currentPos, h);
                return true;
            }
            return false;
        });

        if (hh.checkbox != null) {
            hh.checkbox.setOnClickListener(h -> {
                int currentPos = hh.getBindingAdapterPosition();
                if (selection.isActive() && currentPos != RecyclerView.NO_POSITION && currentPos < items.size()) {
                    toggleSelection(getItemIdentifier(items.get(currentPos)));
                }
            });
        }

        if (hh.moreButton != null) {
            hh.moreButton.setOnClickListener(h -> {
                int currentPos = hh.getBindingAdapterPosition();
                if (listener != null && currentPos != RecyclerView.NO_POSITION && currentPos < items.size()) {
                    if (selection.isActive()) {
                        toggleSelection(getItemIdentifier(items.get(currentPos)));
                    } else {
                        listener.onItemMoreClick(items.get(currentPos), h);
                    }
                }
            });
        }
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder hh, int position, @NonNull List<Object> payloads) {
        if (position < 0 || position >= items.size()) {
            return;
        }
        if (payloads.contains(SELECTION_CHANGED)) {
            bindCheckbox(hh, items.get(position));
        } else if (!payloads.isEmpty() && (payloads.contains("PLAYING_STATE_CHANGED") || payloads.contains("PLAYING_ID_CHANGED"))) {
            updatePlayingState(hh, items.get(position), position);
        } else {
            super.onBindViewHolder(hh, position, payloads);
        }
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder hh, int position) {
        if (position < 0 || position >= items.size()) {
            return;
        }
        Metadata item = items.get(position);
        String transitionName = "xime-media-" + item.getPath();
        if (isFileThumbnailItem(item)) {
            // MediaViewerActivity resolves the return target by transition name;
            // put it on the thumbnail so both directions morph to the preview.
            hh.itemView.setTransitionName(null);
            hh.image.setTransitionName(transitionName);
        } else {
            hh.itemView.setTransitionName(transitionName);
            hh.image.setTransitionName(null);
        }
        
        hh.title.setText(item.getTitle() != null ? item.getTitle() : "");
        if (hh.subtitle != null) hh.subtitle.setText(item.getArtist() != null ? item.getArtist() : "");
        
        if (hh.duration != null && item.getDurationMs() > 0) {
            long sec = item.getDurationMs() / 1000;
            hh.duration.setText(String.format(Locale.getDefault(), "%d:%02d", sec / 60, sec % 60));
            hh.duration.setVisibility(View.VISIBLE);
        } else if (hh.duration != null) {
            hh.duration.setVisibility(View.GONE);
        }

        updatePlayingState(hh, item, position);
        
        if (this.onSurfaceColor != 0) {
            hh.title.setTextColor(this.onSurfaceColor);
            if (hh.subtitle != null) hh.subtitle.setTextColor(this.onSurfaceColor);
            if (hh.duration != null) {
                hh.duration.setTextColor(this.onSurfaceColor);
                hh.duration.setAlpha(0.6f);
            }
            if (hh.extension != null) {
                // The slot on the right carries the language code when the row
                // is a language rather than a file.
                final String lang = item.getLanguage();
                if (lang != null && !lang.trim().isEmpty()) {
                    hh.extension.setText(lang.trim());
                    hh.extension.setVisibility(View.VISIBLE);
                } else {
                    hh.extension.setText("");
                    hh.extension.setVisibility(View.GONE);
                }
                hh.extension.setTextColor(primaryColor != 0 ? primaryColor : 0xFFFFD600);
            }
        }

        if (hh.moreButton instanceof IconButton) {
            IconButton mb = (IconButton) hh.moreButton;
            if (selection.isActive() || isParentLink(item)) {
                mb.setVisibility(View.GONE);
            } else {
                mb.setVisibility(View.VISIBLE);
                mb.setImageResource(R.drawable.xoeris_more_vert);
                mb.setRotation(0);
                if (this.onSurfaceColor != 0) {
                    mb.setColorFilter(this.onSurfaceColor);
                }
            }
        }

        bindCheckbox(hh, item);

        int entryIcon = isParentLink(item) ? xime.media.R.drawable.ic_file_folder
                : item.getDurationMs() == 0 ? iconForPath(hh.itemView.getContext(), item.getPath()) : 0;
        // Invalidate any artwork request left by a recycled row before binding
        // either a file thumbnail or a filesystem icon.
        hh.image.setTag(xime.imaging.R.id.prism_request_id, null);
        if (isFileThumbnailItem(item) && entryIcon != 0) {
            FileThumbnailLoader.load(hh.image, item.getPath(), entryIcon);
        } else if (entryIcon != 0) {
            FileThumbnailLoader.clear(hh.image, entryIcon);
        } else {
            FileThumbnailLoader.clear(hh.image, R.drawable.xoeris_music_note);
            Object artSource = item.getArtUri() != null ? item.getArtUri() : item.getArtBytes();
            Prism.with(hh.itemView.getContext())
                    .load(artSource)
                    .apply(PRISM_OPTIONS)
                    .into(hh.image);
        }

        if (!isScrolling && position > lastAnimatedPosition) {
            hh.itemView.setAlpha(0f);
            hh.itemView.setTranslationY(50f);
            hh.itemView.animate().alpha(1f).translationY(0f).setDuration(300)
                    .setInterpolator(new DecelerateInterpolator()).start();
            lastAnimatedPosition = position;
        }
    }

    private boolean isFileThumbnailItem(Metadata item) {
        String path = item == null ? null : item.getPath();
        return this.fileThumbnailsEnabled && path != null
                && FileThumbnailLoader.supports(path)
                && new java.io.File(path).isFile();
    }

    /** Return a file/folder icon for filesystem rows; null for media rows. */
    private static int iconForPath(android.content.Context context, String path) {
        if (path == null || path.isEmpty()) return 0;
        // A trailing slash names a folder even when it is not on disk, as inside an archive.
        if (path.endsWith("/")) return xime.media.R.drawable.ic_file_folder;
        String normalized = path.toLowerCase(Locale.ROOT);
        String candidate = path.endsWith("/") || path.endsWith("\\")
                ? path.substring(0, path.length() - 1) : path;
        if (new java.io.File(candidate).isDirectory()) return xime.media.R.drawable.ic_file_folder;
        int slash = Math.max(normalized.lastIndexOf('/'), normalized.lastIndexOf('\\'));
        String name = normalized.substring(slash + 1);
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) return xime.media.R.drawable.ic_file_generic;
        String ext = name.substring(dot + 1);
        switch (ext) {
            case "jpg": case "jpeg": case "png": case "gif": case "webp":
            case "bmp": case "heic": case "heif": case "svg": case "ico":
                return xime.media.R.drawable.ic_file_image;
            case "mp4": case "m4v": case "mkv": case "mov": case "webm":
            case "avi": case "3gp": case "mpeg": case "mpg":
                return xime.media.R.drawable.ic_file_video;
            case "mp3": case "m4a": case "aac": case "flac": case "wav":
            case "ogg": case "opus": case "wma": case "mid": case "midi":
                return xime.media.R.drawable.ic_file_audio;
            case "zip": case "rar": case "7z": case "tar": case "gz":
            case "bz2": case "xz": case "zst": case "tgz": case "jar":
                return xime.media.R.drawable.ic_file_archive;
            case "apk": case "apks": case "xapk": case "aab":
                return xime.media.R.drawable.ic_android;
            case "java": case "kt": case "kts": case "c": case "h":
            case "cpp": case "hpp": case "cc": case "js": case "ts":
            case "jsx": case "tsx": case "py": case "sh": case "bash":
            case "gradle": case "xml": case "json": case "html": case "css":
            case "yaml": case "yml": case "toml": case "properties":
                return xime.media.R.drawable.ic_file_code;
            case "pdf": case "doc": case "docx": case "odt": case "rtf":
            case "xls": case "xlsx": case "csv": case "ppt": case "pptx":
                return xime.media.R.drawable.ic_file_document;
            default:
                return xime.media.R.drawable.ic_file_generic;
        }
    }

    private void updatePlayingState(ViewHolder hh, Metadata item, int position) {
        String id = item.getPath() != null ? item.getPath() : item.getTitle();
        
        boolean isPlaying = false;
        if (playingIndex != -1) {
            isPlaying = (position == playingIndex);
        } else if (playingId != null) {
            isPlaying = Objects.equals(id, playingId);
        }
        
        View highlightView = hh.mediaRowContent != null ? hh.mediaRowContent : hh.mediaCard;
        if (highlightView != null) {
            if (isPlaying) {
                highlightView.setBackgroundColor(primaryColor != 0 ? (primaryColor & 0x33FFFFFF) | 0x33000000 : 0x332196F3);
            } else {
                highlightView.setBackgroundColor(0);
            }
        }

        if (hh.mediaCard != null) {
            hh.mediaCard.setCardBackgroundColor(surfaceColor);
        }

    }

    @Override
    public int getItemCount() { return items.size(); }

    @Override
    public long getItemId(int position) {
        if (position < 0 || position >= items.size()) return RecyclerView.NO_ID;
        Metadata item = items.get(position);
        String id = item.getPath() != null ? item.getPath() : item.getTitle();
        return id != null ? id.hashCode() : RecyclerView.NO_ID;
    }

    private void bindCheckbox(ViewHolder hh, Metadata item) {
        if (!(hh.checkbox instanceof IconButton)) return;
        IconButton cb = (IconButton) hh.checkbox;
        if (selection.isActive() && !isParentLink(item)) {
            cb.setVisibility(View.VISIBLE);
            boolean isSelected = selection.isSelected(getItemIdentifier(item));
            cb.setImageResource(isSelected ? R.drawable.xoeris_check_box_marked : R.drawable.xoeris_check_box_blank);
        } else {
            cb.setVisibility(View.GONE);
        }
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {
        public ImageView image;
        public TextView title;
        public TextView subtitle;
        public TextView duration;
        public TextView extension;
        public View moreButton;
        public View dragHandle;
        public View checkbox;
        public CardLayout mediaCard;
        public View mediaRowContent;

        public ViewHolder(@NonNull View itemView) {
            super(itemView);
            image = itemView.findViewById(R.id.mediaImage);
            title = itemView.findViewById(R.id.mediaTitle);
            subtitle = itemView.findViewById(R.id.mediaSubtitle);
            duration = itemView.findViewById(R.id.mediaDuration);
            extension = itemView.findViewById(R.id.mediaExtension);
            moreButton = itemView.findViewById(R.id.mediaMoreButton);
            dragHandle = itemView.findViewById(R.id.mediaDragHandle);
            checkbox = itemView.findViewById(R.id.mediaCheckbox);
            mediaCard = (CardLayout) itemView.findViewById(R.id.mediaCard);
            mediaRowContent = itemView.findViewById(R.id.mediaRowContent);
        }
    }
}

