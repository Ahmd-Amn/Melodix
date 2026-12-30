package app.melodix;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.SystemClock;
import androidx.annotation.OptIn;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.ShuffleOrder;
import org.json.*;
import java.util.*;

@OptIn(markerClass = UnstableApi.class)
final class ListeningSession implements Player.Listener {
    private final ExoPlayer player;
    private final SharedPreferences prefs;
    private final Handler main;
    private boolean recorded;
    boolean suppressRadio;
    private long deadline;
    private final SleepFade sleepFade = new SleepFade();
    private MediaItem removed;
    private int removedAt;
    private int[] previousOrder;
    private List<MediaItem> afterRemoval;

    ListeningSession(ExoPlayer player, SharedPreferences prefs, Handler main) {
        this.player = player;
        this.prefs = prefs;
        this.main = main;
        player.setRepeatMode(prefs.getInt("repeat", 0));
        player.setShuffleModeEnabled(prefs.getBoolean("shuffle", false));
        try {
            var tracks = new JSONArray(prefs.getString("tracks", "[]"));
            var items = new ArrayList<MediaItem>();
            int[] order = new int[tracks.length()];
            for (int i = 0; i < tracks.length(); i++) {
                var entry = tracks.getJSONObject(i);
                var item = MusicAccount.mediaItem(entry);
                if (item == null) throw new JSONException("Invalid track");
                items.add(item);
                order[i] = entry.getInt("order");
            }
            if (!items.isEmpty()) {
                player.setMediaItems(items, prefs.getInt("index", 0), prefs.getLong("offset", 0));
                shuffle(order);
            }
        } catch (JSONException | RuntimeException invalid) {
            player.clearMediaItems();
            prefs.edit().remove("tracks").apply();
        }
        player.addListener(this);
    }

    private int[] order() {
        var timeline = player.getCurrentTimeline();
        int[] result = new int[timeline.getWindowCount()];
        int index = timeline.getFirstWindowIndex(true);
        for (int i = 0; i < result.length; i++) {
            result[i] = index;
            index = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, true);
        }
        return result;
    }

    private void shuffle(int[] order) {
        player.setShuffleOrder(new ShuffleOrder.DefaultShuffleOrder(order, SystemClock.elapsedRealtime()));
    }

    private void save(boolean queueChanged) {
        var edit = prefs.edit().putLong("offset", player.getCurrentPosition())
                .putInt("index", player.getCurrentMediaItemIndex())
                .putBoolean("shuffle", player.getShuffleModeEnabled()).putInt("repeat", player.getRepeatMode());
        if (queueChanged) {
            var tracks = new JSONArray();
            int[] order = order();
            for (int i = 0; i < order.length; i++) {
                var track = MainActivity.trackJson(player.getMediaItemAt(i));
                try { track.put("order", order[i]); } catch (JSONException impossible) { throw new AssertionError(impossible); }
                tracks.put(track);
            }
            edit.putString("tracks", tracks.toString());
        }
        edit.apply();
    }

    private final Runnable checkpoint = new Runnable() {
        public void run() {
            save(false);
            if (player.isPlaying()) main.postDelayed(this, 5000);
        }
    };

    @Override public void onMediaItemTransition(MediaItem item, int reason) {
        recorded = false;
        suppressRadio = false;
        if (deadline == -1) timer(0);
    }

    @Override public void onEvents(Player ignored, Player.Events events) {
        boolean changed = events.contains(Player.EVENT_TIMELINE_CHANGED);

        if (events.contains(Player.EVENT_IS_PLAYING_CHANGED)) {
            main.removeCallbacks(checkpoint);
            if (player.isPlaying()) main.postDelayed(checkpoint, 5000);
        }
        if (changed || events.containsAny(Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED)) save(changed);
        if (player.isPlaying() && !recorded) {
            recorded = true;
            if (prefs.getBoolean("remember", true)) {
                try {
                    var recent = new JSONArray().put(MainActivity.trackJson(player.getCurrentMediaItem())
                            .put("at", System.currentTimeMillis()));
                    var old = new JSONArray(prefs.getString("recent", "[]"));
                    for (int i = 0; i < Math.min(old.length(), 199); i++) recent.put(old.get(i));
                    prefs.edit().putString("recent", recent.toString()).apply();
                } catch (JSONException ignoredEntry) {}
            }
        }
        if (deadline == -1 && (player.getPlaybackState() == Player.STATE_ENDED ||
                (events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) && !player.getPlayWhenReady()))) timer(0);
    }

    long remaining() {
        return deadline > 0 ? Math.max(0, deadline - SystemClock.elapsedRealtime()) : deadline;
    }

    private final Runnable tick = this::fade;
    void timer(int minutes) {
        main.removeCallbacks(tick);
        float current = player.getVolume();
        float restored = sleepFade.restore(current);
        if (restored != current) player.setVolume(restored);
        deadline = minutes > 0 ? SystemClock.elapsedRealtime() + minutes * 60000L : minutes;
        player.setPauseAtEndOfMediaItems(minutes == -1);
        if (minutes != 0) main.post(tick);
    }

    private void fade() {
        long left = remaining();
        if (deadline == -1) {
            left = player.getDuration() > 0 ? player.getDuration() - player.getCurrentPosition() : 6000;
        }
        if (left <= 0) {
            player.pause();
            timer(0);
            return;
        }
        float current = player.getVolume();
        float level = sleepFade.level(current, left);
        if (level != current) player.setVolume(level);
        main.postDelayed(tick, left > 5500 ? 500 : 100);
    }

    void edit(String action, int from, int to, String encoded) throws JSONException {
        int count = player.getMediaItemCount();
        int current = player.getCurrentMediaItemIndex();
        boolean shuffled = player.getShuffleModeEnabled();
        int[] indices = order();
        if (action.equals("next")) {
            var item = MusicAccount.mediaItem(new JSONObject(encoded));
            if (item == null) return;
            if (player.getRepeatMode() == Player.REPEAT_MODE_ONE) player.setRepeatMode(Player.REPEAT_MODE_OFF);
            player.addMediaItem(count == 0 ? 0 : current + 1, item);
            if (shuffled && count > 0) {
                int[] updated = new int[count + 1];
                int k = 0;
                for (int index : indices) {
                    updated[k++] = index > current ? index + 1 : index;
                    if (index == current) updated[k++] = current + 1;
                }
                shuffle(updated);
            }
        } else if (action.equals("undo")) {
            if (removed == null || count != afterRemoval.size()) return;
            for (int i = 0; i < count; i++) {
                if (player.getMediaItemAt(i) != afterRemoval.get(i)) return;
            }
            player.addMediaItem(removedAt, removed);
            shuffle(previousOrder);
            removed = null;
            afterRemoval = null;
            suppressRadio = false;
        } else if (action.equals("clear")) {
            suppressRadio = true;
            if (!shuffled || player.getRepeatMode() == Player.REPEAT_MODE_ALL) {
                player.removeMediaItems(current + 1, count);
                if (player.getRepeatMode() == Player.REPEAT_MODE_ALL) player.removeMediaItems(0, current);
                return;
            }
            boolean past = true;
            var remove = new ArrayList<Integer>();
            for (int i = 0; i < count; i++) {
                int index = indices[i];
                if (index == current) past = false;
                else if (!past) remove.add(index);
            }
            remove.sort(Collections.reverseOrder());
            for (int index : remove) player.removeMediaItem(index);
        } else if (from >= 0 && from < count && from != current) {
            if (action.equals("remove")) {
                removed = player.getMediaItemAt(from);
                removedAt = from;
                previousOrder = indices;
                suppressRadio = true;
                player.removeMediaItem(from);
                afterRemoval = new ArrayList<>();
                for (int i = 0; i < count - 1; i++) afterRemoval.add(player.getMediaItemAt(i));
            } else if (action.equals("move") && to >= 0 && to < count && to != current) {
                if (!shuffled) {
                    player.moveMediaItem(from, destination(from, to, current));
                } else {
                    var list = new ArrayList<Integer>();
                    for (int index : indices) list.add(index);
                    int target = destination(list.indexOf(from), list.indexOf(to), list.indexOf(current));
                    list.remove(Integer.valueOf(from));
                    list.add(target, from);
                    shuffle(list.stream().mapToInt(Integer::intValue).toArray());
                }
            }
        }
    }

    // Repeat-all displays the tail followed by the queue before the current song.
    static int destination(int from, int to, int current) {
        if (from < current && to > current) return to - 1;
        if (from > current && to < current) return to + 1;
        return to;
    }

    void close() {
        save(true);
        player.removeListener(this);
        main.removeCallbacks(tick);
        main.removeCallbacks(checkpoint);
    }
}
