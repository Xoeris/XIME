package xime.media.ui;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The multi selection of a list.
 *
 * <p>Long pressing a row starts the selection. The rows that are picked show
 * a tick, the header says how many there are, and the back button puts the
 * list back the way it was.
 *
 * <p>It works the same in every list of the app, so the state lives here and
 * an adapter only has to say which row is which. The library's own track
 * list keeps its own copy of this, and the lists of the app use this one, so
 * the two behave the same way.
 */
public class ListSelection {

    public interface Listener {
        /** The selection was started or stopped. */
        void onSelectionModeChanged(boolean active);

        /** The number of picked rows changed. */
        void onSelectionCountChanged(int count);
    }

    private final Set<String> ids = new LinkedHashSet<>();
    private final java.util.List<Listener> listeners = new java.util.ArrayList<>();
    private boolean active;

    /** Sets the one listener, replacing any there were. */
    public void setListener(Listener listener) {
        this.listeners.clear();
        if (listener != null) this.listeners.add(listener);
    }

    /**
     * Adds a listener, keeping the ones that are already there.
     *
     * <p>The list itself listens, to redraw the rows, and the header listens
     * too, to say how many rows are picked. Both need to hear about it.
     */
    public void addListener(Listener listener) {
        if (listener == null) return;
        for (Listener existing : this.listeners) {
            if (existing == listener) return;
        }
        this.listeners.add(listener);
    }

    public void removeListener(Listener listener) {
        this.listeners.remove(listener);
    }

    /** True while the list is in the selection mode. */
    public boolean isActive() {
        return active;
    }

    /** How many rows are picked. */
    public int count() {
        return ids.size();
    }

    /** Whether the row is picked. */
    public boolean isSelected(String id) {
        return id != null && ids.contains(id);
    }

    /** The picked rows. */
    public Set<String> getSelectedIds() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(ids));
    }

    /**
     * Starts the selection and picks the row.
     *
     * <p>This is what a long press does.
     */
    public void start(String id) {
        if (!active) {
            active = true;
            for (Listener l : this.listeners) l.onSelectionModeChanged(true);
        }
        toggle(id);
    }

    /** Picks a row, or puts it back if it was picked already. */
    public void toggle(String id) {
        if (id == null) return;
        if (!ids.remove(id)) {
            ids.add(id);
        }
        for (Listener l : this.listeners) l.onSelectionCountChanged(ids.size());
    }

    /** Picks a row without saying anything about it. */
    public void add(String id) {
        if (id != null) {
            ids.add(id);
        }
    }

    /** Says how many rows are picked, for a bulk pick. */
    public void notifyCountChanged() {
        for (Listener l : this.listeners) l.onSelectionCountChanged(ids.size());
    }

    /**
     * Turns the selection mode on or off, without picking a row.
     *
     * <p>Turning it off puts every picked row back.
     */
    public void setActive(boolean active) {
        if (active == this.active) return;
        if (active) {
            this.active = true;
            for (Listener l : this.listeners) l.onSelectionModeChanged(true);
        } else {
            stop();
        }
    }

    /** Puts every picked row back, without leaving the selection mode. */
    public void clear() {
        if (ids.isEmpty()) return;
        ids.clear();
        for (Listener l : this.listeners) l.onSelectionCountChanged(0);
    }

    /** Leaves the selection mode and puts every picked row back. */
    public void stop() {
        if (!active) return;
        active = false;
        ids.clear();
        for (Listener l : this.listeners) l.onSelectionModeChanged(false);
        for (Listener l : this.listeners) l.onSelectionCountChanged(0);
    }
}
