package app.melodix;

import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import androidx.media3.common.Player;

/** Handles focus on the player thread without changing the user's gain. */
final class PlaybackFocus implements Player.Listener, AudioManager.OnAudioFocusChangeListener {
    private final AudioManager audio;
    private final Player player;
    private final AudioFocusRequest request;
    private boolean held;
    private boolean interrupted;

    PlaybackFocus(AudioManager audio, Player player) {
        this.audio = audio;
        this.player = player;
        request = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                // Ask Android to deliver brief duck requests to this listener.
                .setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener(this)
                .build();
        player.addListener(this);
    }

    @Override public void onEvents(Player ignored, Player.Events events) {
        if (!events.containsAny(Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED)) return;
        if (player.getPlaybackState() == Player.STATE_ENDED || player.getPlaybackState() == Player.STATE_IDLE) {
            abandon();
        } else if (player.getPlayWhenReady()) {
            if (interrupted) abandon();
            if (!held) {
                held = audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
                if (!held) player.pause();
            }
        } else if (!interrupted) {
            abandon();
        }
    }

    @Override public void onAudioFocusChange(int change) {
        if (!held) return;
        switch (change) {
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                // Mixing is allowed. Keep the current level for short alerts.
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                if (player.getPlayWhenReady()) {
                    interrupted = true;
                    player.pause();
                }
                break;
            case AudioManager.AUDIOFOCUS_GAIN:
                if (interrupted) {
                    interrupted = false;
                    player.play();
                }
                break;
            case AudioManager.AUDIOFOCUS_LOSS:
                abandon();
                player.pause();
                break;
        }
    }

    private void abandon() {
        interrupted = false;
        if (held) {
            held = false;
            audio.abandonAudioFocusRequest(request);
        }
    }

    void close() {
        player.removeListener(this);
        abandon();
    }
}
