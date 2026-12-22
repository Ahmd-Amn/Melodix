# Melodix

Melodix is an Android music player for YouTube Music, written in Java. Search public songs, artists, and playlists as a guest or use **Connect** to sign in on Google's page. **Home** shows recommendations from the signed-in account. **Library** and **Playlists** read saved music and playlists, including Liked songs. The account connection reads the catalog and uses the Android WebView cookie store. **Disconnect account** clears the app’s sign-in session. Open **Library → Playlists** to see your playlists. Tap **Play playlist** to queue every song from the playlist. Search shows suggestions as you type. Scroll to the bottom to load more results on catalog pages. Pull down from the top to reload the current screen.

The Media3 player handles the queue, background playback, and Android media controls. Tap the mini-player to open **Now Playing** for artwork, seeking, Shuffle, Repeat, and Queue. Turn **Autoplay similar songs** on or off in **Settings**. It defaults to on and keeps a YouTube Music recommendation queued ahead when there is no next track and repeat is off. Skip to it with **Next** or let it play automatically. Audio resolution still uses the public YouTube Music catalog, so account-only uploads and restricted tracks may be unavailable. The integration is unofficial. Google can restrict sign-in on some Android WebViews, and changes to YouTube Music can interrupt catalog or playback access.

## Build and install

Install [Melodix](Melodix.apk) on android.

Use JDK 17 or later, Android SDK platform 36, and Android SDK Build-Tools 35.0.0. Android Studio can install the SDK and open this directory as a project.

```sh
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The debug APK supports Android 8.0 and later. You can also copy it to an Android phone and open it there to install. Building and sideloading use free tooling and require no Play Console account or paid API key.

## Interface

The APK bundles Bootstrap, Bootstrap Icons, and compiled Tailwind utilities. Edit the HTML, CSS, and JavaScript under `app/src/main/assets/ui`. Rebuild the CSS with Node.js after changing Tailwind classes.

```sh
npm --prefix ui ci
npm --prefix ui run build
```

## Source and license

Melodix is licensed under [GPL-3.0](LICENSE). It uses AndroidX Media3, OkHttp, [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor/tree/v0.26.4), and the bundled [interface dependencies](app/src/main/assets/ui/licenses). [Square](https://github.com/Lelonio/Square) informed the separation between the account catalog and Android playback service.

### Rust catalog build

The first Rust unit validates video IDs used by catalog parsing and playback.
The default build uses the Java reference. To build the JNI variant, install
rust-anything, set `ANDROID_NDK_HOME` to an Android NDK installation, then run:

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
bash gradlew -PrustCatalog=true :app:assembleDebug
```

This variant packages arm64-v8a, armeabi-v7a, and x86_64 libraries.
Run `rust-anything gate rust/catalog-ids` with a JDK on PATH to replay the Java
reference cases against the host Rust build.

### In-app updates

Melodix checks the latest stable GitHub Release when opened. Tap **Update** to download its APK and confirm installation in Android. If Android asks, allow installs from Melodix and return to the app. **Not now** leaves the installed version unchanged.

To publish an update, increase both Android versionCode and versionName, sign the APK with the existing app signing key, and attach it as **Melodix.apk** to a stable release in **Ahmd-Amn/Melodix**. Use a tag matching versionName (for example, v0.3.0 for 0.3.0). Draft releases, prereleases, and commits alone do not trigger an update. Users of builds without the updater must install an updater-enabled APK manually once.
