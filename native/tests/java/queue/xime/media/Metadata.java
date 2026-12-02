package xime.media;

/** Desktop stand-in: like the real class, tracks are compared by identity. */
public final class Metadata {
    public final String name;

    public Metadata(String name) {
        this.name = name;
    }

    @Override
    public String toString() {
        return name;
    }
}
