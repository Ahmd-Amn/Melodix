package app.melodix;

import android.app.Application;

public final class MelodixApplication extends Application {
    private YouTubeMusicSource source;

    @Override
    public void onCreate() {
        super.onCreate();
        source = new ExtractorMusicSource();
    }

    YouTubeMusicSource musicSource() {
        return source;
    }
}
