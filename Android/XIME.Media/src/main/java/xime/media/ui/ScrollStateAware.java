package xime.media.ui;

/**
 * Implemented by adapters that want to know when their list is scrolling, so
 * they can stop doing expensive per row work while it moves - entrance
 * animations, waveform redraws and the like.
 *
 * <p>{@link OrbitLayout} drives this itself, so an adapter only has to
 * implement it and honour the flag.
 */
public interface ScrollStateAware {
    /**
     * Called when the list starts or stops scrolling.
     *
     * @param scrolling true while the list is being dragged or is settling
     */
    void setScrolling(boolean scrolling);
}
