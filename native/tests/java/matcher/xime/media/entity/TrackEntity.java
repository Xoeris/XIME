package xime.media.entity;

/** Test stand-in with the parts of the Room entity the matcher reads. */
public class TrackEntity {
    private final long id;
    private final String title, artist;

    public TrackEntity(long id, String title, String artist) {
        this.id = id;
        this.title = title;
        this.artist = artist;
    }

    public long getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public String getArtist() {
        return artist;
    }

    @Override
    public String toString() {
        return id + " {" + title + "} {" + artist + "}";
    }
}
