package app.melodix;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.RequestBody;
import okhttp3.ResponseBody;

import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;
import org.schabi.newpipe.extractor.search.SearchInfo;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;

import static org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory.MUSIC_SONGS;

final class ExtractorMusicSource implements YouTubeMusicSource {
    static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
    private static final Pattern VIDEO_ID = Pattern.compile("[A-Za-z0-9_-]{11}");

    ExtractorMusicSource() {
        NewPipe.init(new HttpDownloader());
    }

    @Override
    public List<Track> search(String query) throws IOException {
        try {
            var service = ServiceList.YouTube;
            var extractor = service.getSearchExtractor(query, Collections.singletonList(MUSIC_SONGS), "");
            var tracks = new ArrayList<Track>();
            for (InfoItem item : SearchInfo.getInfo(extractor).getRelatedItems()) {
                if (!(item instanceof StreamInfoItem)) {
                    continue;
                }
                var song = (StreamInfoItem) item;
                String id;
                try {
                    id = service.getStreamLHFactory().fromUrl(song.getUrl()).getId();
                } catch (ExtractionException malformedResult) {
                    continue;
                }
                if (!VIDEO_ID.matcher(id).matches()) {
                    continue;
                }
                var images = song.getThumbnails();
                String artwork = images.isEmpty() ? null : images.get(images.size() - 1).getUrl();
                tracks.add(new Track(id, song.getName(), song.getUploaderName(), artwork));
            }
            return tracks;
        } catch (ExtractionException exception) {
            throw new IOException("YouTube Music search failed", exception);
        }
    }

    @Override
    public String resolveAudio(String trackId) throws IOException {
        if (!VIDEO_ID.matcher(trackId).matches()) {
            throw new IOException("Invalid YouTube Music track");
        }
        try {
            var info = StreamInfo.getInfo(ServiceList.YouTube, "https://music.youtube.com/watch?v=" + trackId);
            return info.getAudioStreams().stream()
                    .filter(audio -> audio.isUrl() && audio.getDeliveryMethod() == DeliveryMethod.PROGRESSIVE_HTTP)
                    .filter(audio -> audio.getContent().startsWith("https://"))
                    .max(Comparator.comparingInt(AudioStream::getAverageBitrate))
                    .map(AudioStream::getContent)
                    .orElseThrow(() -> new IOException("No playable audio for this track"));
        } catch (ExtractionException exception) {
            throw new IOException("This YouTube Music track is unavailable", exception);
        }
    }

    private static final class HttpDownloader extends Downloader {
        private final OkHttpClient client = new OkHttpClient.Builder()
                .callTimeout(20, TimeUnit.SECONDS)
                .build();

        @Override
        public Response execute(Request request) throws IOException, ReCaptchaException {
            var builder = new okhttp3.Request.Builder().url(request.url()).header("User-Agent", USER_AGENT);
            request.headers().forEach((name, values) -> {
                builder.removeHeader(name);
                values.forEach(value -> builder.addHeader(name, value));
            });
            byte[] bytes = request.dataToSend();
            RequestBody body = bytes == null ? null : RequestBody.create(bytes, null);
            try (var response = MusicAccount.awaitResponse(client.newCall(builder.method(request.httpMethod(), body).build()))) {
                if (response.code() == 429) {
                    throw new ReCaptchaException("YouTube Music requested verification", request.url());
                }
                ResponseBody responseBody = response.body();
                return new Response(response.code(), response.message(), response.headers().toMultimap(),
                        responseBody == null ? "" : responseBody.string(), response.request().url().toString());
            }
        }
    }
}
