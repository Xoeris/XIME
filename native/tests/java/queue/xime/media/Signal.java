package xime.media;

/** Desktop stand-in for the Android class: counts emissions. */
public class Signal<T> {
    public int emissions;

    public void emit(T value) {
        emissions++;
    }
}
