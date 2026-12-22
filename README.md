# Melodix

An Android music player for YouTube Music. Requires Android 8 or later.

## Install

Download [Melodix.apk](Melodix.apk) and open it on your phone. On updater-enabled versions, tap **Update** when a new release is offered, then confirm in Android.

## Use

1. **Search** in the top bar to find music or revisit your last five searches.
2. **Explore** to browse music. Connect your account for personalized recommendations.
3. **Library → On this device** to create and edit local playlists. Use a song’s playlist button to save it, then tap **Play playlist** on the cover.
4. Tap the mini-player for playback controls and the queue. Manage autoplay in **Settings**.

## Build

Use JDK 17, Android SDK platform 36, and Build-Tools 35.0.0.

```sh
bash gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

After changing Tailwind classes, run `npm --prefix ui ci` and `npm --prefix ui run build`. For the optional Rust catalog build, see [catalog-ids](rust/catalog-ids/README.md).

## Feedback email

Create a Formspree form linked to your verified inbox. Set `melodixFeedbackFormId` in your user Gradle properties to the public ID from its form URL, then rebuild. The recipient address stays in Formspree.

## Publish an update

Increase both `versionCode` and `versionName`. Sign with the existing app key, then attach **Melodix.apk** to a stable GitHub Release tagged with the version (for example, **v0.3.0**). Users on older builds without the updater must install the first update manually.

## License

[GPL-3.0](LICENSE). Melodix uses Media3, OkHttp, [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor), and [bundled interface dependencies](app/src/main/assets/ui/licenses). [Square](https://github.com/Lelonio/Square) informed its catalog and playback architecture.
