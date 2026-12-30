# Melodix

Melodix is a music player for YouTube Music on Android 8.0 and later. Search for songs, discover recommendations, and keep playlists on your device.

**[Download Melodix for Android (.apk)](https://github.com/Ahmd-Amn/Melodix/releases/latest/download/Melodix.apk)**

## Install on your phone

1. Tap the download link above, then open **Melodix.apk** from your downloads.
2. If Android asks for permission, allow the browser or file manager you used to install this app.
3. Tap **Install**, then **Open**.

When Melodix offers an update, tap **Update** and confirm in Android. Older versions without the updater can use the same download link.

## Using Melodix

- **Find music.** Tap **Search** to find a song or revisit your last five searches. Open **Explore** to browse recommendations, or connect your YouTube Music account for personalized picks.
- **Make a playlist.** Open **Library → Create playlist**. Use the playlist button beside a song to add it, then tap **Play playlist** on the playlist cover.
- **Control playback.** Tap the mini-player to see the queue and playback controls. You can change autoplay in **Settings**.
- **Edit the queue.** Use the three-dot menu on a song to play it next or add it to the queue. Open the queue in Now playing to drag a handle, swipe a song away, undo a removal, clear upcoming songs, or save the displayed queue as a playlist.
- **Listen again.** Home shows Play Again and Recently Played. Tap See all for history by date. Settings lets you clear or disable history. The last 200 plays are stored on this device. The playback service separately restores your queue and position paused after a restart.
- **Set a sleep timer.** Tap the moon in Now playing to choose a preset, custom minutes, or the end of the current song. Playback fades over the final five seconds.
- **Back up playlists.** Export a JSON file from Settings. Import adds copies alongside existing playlists. The backup contains playlist metadata, with an 8 MB limit.
- **Send feedback.** Open **Settings → Feedback → Write feedback**, enter your message, and tap **Send**.

## Build from source

See [build requirements](requirement.txt). On Windows, run [build-debug.bat](build-debug.bat) from PowerShell.

Use JDK 17, Android SDK platform 36, and Build-Tools 35.0.0. From the repository root, build the debug APK and install it on a connected Android device:

```sh
bash gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

After changing Tailwind classes, run `npm --prefix ui ci` and `npm --prefix ui run build`. For the optional Rust catalog build, see the [catalog build guide](rust/catalog-ids/README.md).

### Configure feedback for a fork

Create a Formspree form linked to your verified inbox. Set `melodixFeedbackFormId` in your user Gradle properties to the public ID from the form URL, then rebuild. The recipient address stays in Formspree.

### Publish an update

Increase both `versionCode` and `versionName`, sign the APK with the existing app key, and attach it as **Melodix.apk** to a stable GitHub Release tagged with the version (for example, `v0.3.0`). Mark the release as latest to keep the download link above current.

## License and credits

Melodix is licensed under [GPL-3.0](LICENSE). It uses Media3, OkHttp, [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor), and [bundled interface dependencies](app/src/main/assets/ui/licenses). [Square](https://github.com/Lelonio/Square) informed its catalog and playback architecture.
