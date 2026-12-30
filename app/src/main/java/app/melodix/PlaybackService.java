package app.melodix;

import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.OptIn;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.MediaItem;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.ResolvingDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.ShuffleOrder;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Collections;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

@OptIn(markerClass = UnstableApi.class)
public final class PlaybackService extends MediaSessionService {
    static final String PREFERENCES = "playback";
    static final String AUTOPLAY = "autoplay";
    private static final long STREAM_CACHE_MILLIS = 10 * 60 * 1000;
    private static final int STREAM_CACHE_SIZE = 16;
    private final Map<String, ResolvedStream> streams = new LinkedHashMap<>();
    private ExoPlayer player;
    private PlaybackFocus focus;
    static ListeningSession listening; // Same-process UI and service, main thread only.
    private MediaSession session;
    private final MusicAccount music = new MusicAccount();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final java.util.concurrent.ExecutorService radioWorker = Executors.newSingleThreadExecutor();
    private final java.util.concurrent.ExecutorService preloadWorker = Executors.newSingleThreadExecutor();
    private Future<?> preloadRequest;
    private String preloadId;
    private int retryAttempts;
    private MediaItem retryItem;
    private final Runnable retryLoad = this::retryCurrentSong;
    private final SharedPreferences.OnSharedPreferenceChangeListener preferenceListener = (prefs, key) -> {
        if (AUTOPLAY.equals(key)) {
            listening.suppressRadio = false;
            updateAutoplay();
        }
    };
    private SharedPreferences preferences;
    private Future<?> radioRequest;
    private MediaItem radioSeed;
    private List<MediaItem> recommendations = Collections.emptyList();
    private int radioGeneration;

    private record ResolvedStream(Uri uri, long resolvedAt) {}

    @Override
    public void onCreate() {
        super.onCreate();
        var http = new DefaultHttpDataSource.Factory().setUserAgent(ExtractorMusicSource.USER_AGENT);
        var dataSources = new ResolvingDataSource.Factory(http, this::resolveTrack);
        var audio = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build();
        var loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(DefaultLoadControl.DEFAULT_MIN_BUFFER_MS,
                        DefaultLoadControl.DEFAULT_MAX_BUFFER_MS, 750, 1500)
                .build();
        var sourceFactory = new DefaultMediaSourceFactory(dataSources)
                .setLoadErrorHandlingPolicy(new DefaultLoadErrorHandlingPolicy() {
                    @Override
                    public long getRetryDelayMsFor(LoadErrorHandlingPolicy.LoadErrorInfo error) {
                        // Retrying the same media source can reuse an expired stream URL.
                        return C.TIME_UNSET;
                    }
                });
        player = new ExoPlayer.Builder(this)
                .setLoadControl(loadControl)
                .setMediaSourceFactory(sourceFactory)
                .setAudioAttributes(audio, false)
                .setHandleAudioBecomingNoisy(true)
                .build();
        preferences = getSharedPreferences(PREFERENCES, MODE_PRIVATE);
        preferences.registerOnSharedPreferenceChangeListener(preferenceListener);
        focus = new PlaybackFocus(getSystemService(android.media.AudioManager.class), player);
        listening = new ListeningSession(player, preferences, main);
        player.addListener(new Player.Listener() {
            @Override
            public void onEvents(Player ignored, Player.Events events) {
                if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) || player.getPlaybackState() == Player.STATE_READY) {
                    retryAttempts = 0;
                }
                updateRetry();
                updateAutoplay();
                preloadNext();
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                var item = player.getCurrentMediaItem();
                if (item != null) {
                    synchronized (streams) {
                        streams.remove(item.mediaId);
                    }
                }
            }
        });
        var activity = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        session = new MediaSession.Builder(this, player).setSessionActivity(activity).build();
    }

    private void updateRetry() {
        var current = player.getCurrentMediaItem();
        if (!player.getPlayWhenReady() || player.getPlayerError() == null || retryItem != current) {
            main.removeCallbacks(retryLoad);
            retryItem = null;
        }
        if (retryItem == null && current != null && player.getPlayWhenReady() && player.getPlayerError() != null) {
            retryItem = current;
            main.postDelayed(retryLoad, songRetryDelay(retryAttempts));
            if (retryAttempts < 5) retryAttempts++;
        }
    }

    static long songRetryDelay(int attempt) {
        return Math.min(15_000, 1000L << Math.min(attempt, 4));
    }

    private void retryCurrentSong() {
        var scheduled = retryItem;
        retryItem = null;
        if (scheduled != null && player.getCurrentMediaItem() == scheduled
                && player.getPlayWhenReady() && player.getPlayerError() != null) {
            player.prepare();
        }
    }

    private void preloadNext() {
        int index = player.getNextMediaItemIndex();
        String next = player.getPlayWhenReady() && index != C.INDEX_UNSET
                ? player.getMediaItemAt(index).mediaId : null;
        if (java.util.Objects.equals(preloadId, next)) return;
        if (preloadRequest != null) preloadRequest.cancel(true);
        preloadId = next;
        if (next == null) return;
        preloadRequest = preloadWorker.submit(() -> {
            try {
                streamUri(next);
            } catch (IOException | RuntimeException ignored) {
                // The regular loader will resolve it when playback reaches this song.
            }
        });
    }

    private void updateAutoplay() {
        MediaItem current = player.getCurrentMediaItem();
        if (current == null || listening.suppressRadio || !preferences.getBoolean(AUTOPLAY, true) || player.hasNextMediaItem()
                || player.getRepeatMode() != Player.REPEAT_MODE_OFF || player.getPlayerError() != null) {
            clearRadio();
            return;
        }
        if (!player.getPlayWhenReady() || player.getPlaybackState() == Player.STATE_IDLE) return;
        if (radioSeed != current) {
            clearRadio();
            radioSeed = current;
            int generation = radioGeneration;
            radioRequest = radioWorker.submit(() -> {
                try {
                    var found = music.radio(current.mediaId);
                    main.post(() -> {
                        if (generation != radioGeneration) return;
                        recommendations = found;
                        updateAutoplay();
                    });
                } catch (IOException | RuntimeException ignored) {
                    // Keep the queue as-is when radio is unavailable.
                }
            });
        }
        if (recommendations.isEmpty()) return;
        var queued = new HashSet<String>();
        for (int i = 0; i < player.getMediaItemCount(); i++) queued.add(player.getMediaItemAt(i).mediaId);
        var next = new ArrayList<MediaItem>();
        for (var item : recommendations) {
            if (queued.add(item.mediaId)) next.add(item);
            if (next.size() == 5) break;
        }
        recommendations = Collections.emptyList();
        if (next.isEmpty()) return;

        boolean ended = player.getPlaybackState() == Player.STATE_ENDED;
        int index = player.getMediaItemCount();
        int[] shuffleOrder = player.getShuffleModeEnabled() ? shuffleOrderWithTail(index, next.size()) : null;
        player.addMediaItems(next);
        if (shuffleOrder != null) {
            player.setShuffleOrder(new ShuffleOrder.DefaultShuffleOrder(shuffleOrder, SystemClock.elapsedRealtime()));
        }
        if (ended) {
            player.seekToDefaultPosition(index);
            player.play();
        }
    }

    private int[] shuffleOrderWithTail(int nextIndex, int count) {
        var timeline = player.getCurrentTimeline();
        var order = new int[nextIndex + count];
        int index = timeline.getFirstWindowIndex(true);
        for (int i = 0; i < nextIndex; i++) {
            order[i] = index;
            index = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, true);
        }
        for (int i = nextIndex; i < order.length; i++) order[i] = i;
        return order;
    }

    private void clearRadio() {
        if (radioRequest != null) radioRequest.cancel(true);
        radioRequest = null;
        radioSeed = null;
        recommendations = Collections.emptyList();
        radioGeneration++;
    }

    private DataSpec resolveTrack(DataSpec request) throws IOException {
        String trackId = request.uri.getLastPathSegment();
        if (!"melodix".equals(request.uri.getScheme()) || trackId == null) {
            throw new IOException("Unsupported media item");
        }
        return request.withUri(streamUri(trackId));
    }

    private Uri streamUri(String trackId) throws IOException {
        synchronized (streams) {
            var cached = streams.get(trackId);
            if (cached != null && SystemClock.elapsedRealtime() - cached.resolvedAt() < STREAM_CACHE_MILLIS) {
                return cached.uri();
            }
        }

        var source = ((MelodixApplication) getApplication()).musicSource();
        Uri resolved = Uri.parse(source.resolveAudio(trackId));
        synchronized (streams) {
            streams.put(trackId, new ResolvedStream(resolved, SystemClock.elapsedRealtime()));
            if (streams.size() > STREAM_CACHE_SIZE) {
                streams.remove(streams.keySet().iterator().next());
            }
        }
        return resolved;
    }

    @Override
    public MediaSession onGetSession(MediaSession.ControllerInfo controller) {
        return session;
    }

    @Override
    public void onDestroy() {
        focus.close();
        listening.close();
        preferences.unregisterOnSharedPreferenceChangeListener(preferenceListener);
        clearRadio();
        radioWorker.shutdownNow();
        preloadWorker.shutdownNow();
        main.removeCallbacksAndMessages(null);
        if (session != null) {
            session.release();
            player.release();
            session = null;
        }
        listening = null;
        super.onDestroy();
    }
}
