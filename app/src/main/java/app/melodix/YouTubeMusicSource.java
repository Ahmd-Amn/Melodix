package app.melodix;

import java.io.IOException;
import java.util.List;

interface YouTubeMusicSource {
    record Track(String id, String title, String artist, String artworkUrl) {}

    List<Track> search(String query) throws IOException;
    String resolveAudio(String trackId) throws IOException;
}
