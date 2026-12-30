package app.melodix;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;

import com.google.common.util.concurrent.ListenableFuture;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.Set;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class MainActivity extends Activity {
    private static final String UI_HOST = "melodix.invalid";
    private static final String UI_URL = "https://" + UI_HOST + "/index.html";
    private static final int ACCOUNT_REQUEST = 1;
    private static final Set<String> ASSETS = new java.util.HashSet<>(java.util.Arrays.asList(
            "index.html", "app.js", "local-library.js", "listening.js", "glass.css", "bootstrap.min.css", "tailwind.min.css",
            "bootstrap-icons.min.css", "fonts/bootstrap-icons.woff2", "fonts/bootstrap-icons.woff"));
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService workers = Executors.newFixedThreadPool(3);
    private final MusicAccount account = new MusicAccount();
    private final okhttp3.OkHttpClient feedbackClient = new okhttp3.OkHttpClient.Builder()
            .followRedirects(false).retryOnConnectionFailure(false).build();
    private AppUpdates updates;
    private WebView web;
    private boolean ready;
    private String backup;
    private String recent;
    private static final int EXPORT = 2, IMPORT = 3;
    private static final int BACKUP_LIMIT = 8 * 1024 * 1024;
    private boolean sessionRefused;
    private boolean changingAccount;
    private int accountRevision;
    private MediaController controller;
    private ListenableFuture<MediaController> pendingController;
    private Future<?> pendingSearch;
    private Future<?> pendingSuggestions;
    private Future<?> pendingPlaylist;
    private List<MediaItem> loadedPlaylist;
    private int playlistGeneration;
    private Future<?> pendingCatalog;
    private int latestCatalogRequest;

    private final Player.Listener listener = new Player.Listener() {
        @Override
        public void onEvents(Player player, Player.Events events) {
            publishPlayback();
        }
    };
    private final Runnable positionTicker = new Runnable() {
        @Override
        public void run() {
            send("position", position());
            if (ready) {
                var prefs = getSharedPreferences(PlaybackService.PREFERENCES, MODE_PRIVATE);
                var value = prefs.getString("recent", "[]");
                if (!value.equals(recent)) {
                    recent = value;
                    send("recent", value);
                }
                var session = PlaybackService.listening;
                send("timer", session == null ? 0L : session.remaining());
            }
            main.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        updates = new AppUpdates(this, workers);
        web = new WebView(this);
        web.setBackgroundColor(getColor(R.color.canvas));
        var settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return true;
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if ("GET".equals(request.getMethod()) && isHttps(uri) && UI_HOST.equals(uri.getHost())) {
                    String path = uri.getPath();
                    String asset = path == null || path.isEmpty() ? "" : path.substring(1);
                    if (ASSETS.contains(asset)) return localAsset(asset);
                }
                if ("GET".equals(request.getMethod()) && isArtwork(uri)) return null;
                return new WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden",
                        Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
            }
        });
        web.addJavascriptInterface(new Bridge(), "Melodix");
        var root = new FrameLayout(this);
        root.setBackgroundColor(getColor(R.color.canvas));
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            var edges = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            view.setPadding(edges.left, edges.top, edges.right, edges.bottom);
            return insets;
        });
        setContentView(root);
        web.loadUrl(UI_URL);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updates.resume();
    }

    @Override
    protected void onPause() {
        updates.pause();
        super.onPause();
    }

    private WebResourceResponse localAsset(String asset) {
        String type = asset.endsWith(".html") ? "text/html" : asset.endsWith(".js") ? "application/javascript"
                : asset.endsWith(".css") ? "text/css" : asset.endsWith(".woff2") ? "font/woff2" : "font/woff";
        try {
            return new WebResourceResponse(type, type.startsWith("font/") ? null : "UTF-8",
                    getAssets().open("ui/" + asset));
        } catch (IOException error) {
            return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found",
                    Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
        }
    }

    private static boolean isHttps(Uri uri) {
        return "https".equals(uri.getScheme()) && uri.getUserInfo() == null
                && (uri.getPort() == -1 || uri.getPort() == 443);
    }

    static boolean isArtwork(Uri uri) {
        String host = uri.getHost();
        return isHttps(uri) && host != null && (host.equals("i.ytimg.com") || host.equals("i9.ytimg.com")
                || host.matches("lh[0-9]+[.]googleusercontent[.]com")
                || host.matches("yt[0-9]+[.]googleusercontent[.]com")
                || host.matches("yt[0-9]+[.]ggpht[.]com"));
    }

    @Override
    protected void onStart() {
        super.onStart();
        var token = new SessionToken(this, new ComponentName(this, PlaybackService.class));
        var future = new MediaController.Builder(this, token).buildAsync();
        pendingController = future;
        future.addListener(() -> {
            if (future != pendingController) return;
            try {
                controller = future.get();
                controller.addListener(listener);
                startLoadedPlaylist();
                publishPlayback();
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException error) {
                send("notice", "Player unavailable. Reopen Melodix to retry.");
            }
        }, main::post);
        main.post(positionTicker);
    }

    @Override
    protected void onStop() {
        main.removeCallbacks(positionTicker);
        if (controller != null) {
            controller.removeListener(listener);
            controller = null;
        }
        if (pendingController != null) {
            MediaController.releaseFuture(pendingController);
            pendingController = null;
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        workers.shutdownNow();
        main.removeCallbacksAndMessages(null);
        web.removeJavascriptInterface("Melodix");
        ((FrameLayout) web.getParent()).removeView(web);
        web.destroy();
        web = null;
        super.onDestroy();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (!ready) {
            super.onBackPressed();
            return;
        }
        web.evaluateJavascript("window.melodixBack()", handled -> {
            if (!"true".equals(handled) && !isFinishing()) super.onBackPressed();
        });
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == EXPORT || requestCode == IMPORT) {
            String payload = backup;
            backup = null;
            if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
            Uri uri = data.getData();
            if (!"content".equals(uri.getScheme())) return;
            workers.execute(() -> {
                try {
                    if (requestCode == EXPORT) {
                        try (var out = getContentResolver().openOutputStream(uri, "wt")) {
                            out.write(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        }
                        main.post(() -> send("notice", "Playlists exported"));
                    } else {
                        try (var in = getContentResolver().openInputStream(uri);
                             var bytes = new java.io.ByteArrayOutputStream()) {
                            byte[] buffer = new byte[8192];
                            int n;
                            while ((n = in.read(buffer)) != -1) {
                                if (bytes.size() + n > BACKUP_LIMIT) throw new IOException();
                                bytes.write(buffer, 0, n);
                            }
                            String json = bytes.toString("UTF-8");
                            main.post(() -> send("backup", json));
                        }
                    }
                } catch (IOException | RuntimeException error) {
                    main.post(() -> send("notice", "Could not open backup. Use a JSON file up to 8 MB."));
                }
            });
            return;
        }
        if (requestCode == ACCOUNT_REQUEST && resultCode == RESULT_OK) {
            sessionRefused = false;
            accountRevision++;
            publishAccount(true);
        }
    }

    private void send(String event, Object data) {
        if (ready && web != null) {
            web.evaluateJavascript("window.melodixEvent(" + JSONObject.quote(event) + ","
                    + (data instanceof String ? JSONObject.quote((String) data) : String.valueOf(data)) + ")", null);
        }
    }

    private static JSONObject json(Object... values) {
        var result = new JSONObject();
        try {
            for (int i = 0; i < values.length; i += 2) result.put((String) values[i], values[i + 1]);
            return result;
        } catch (JSONException error) {
            throw new IllegalArgumentException(error);
        }
    }

    private void publishAccount(boolean returnHome) {
        send("account", json("connected", !sessionRefused && MusicAccount.hasSession(),
                "revision", accountRevision, "returnHome", returnHome));
    }

    private void search(int request, String query) {
        if (pendingSearch != null) pendingSearch.cancel(true);
        pendingSearch = workers.submit(() -> {
            try {
                JSONArray items;
                try {
                    items = account.search(query).searchItems();
                } catch (IOException primaryError) {
                    if (Thread.currentThread().isInterrupted()) return;
                    if (primaryError instanceof java.io.InterruptedIOException) throw primaryError;
                    JSONArray fallback = fallbackSearch(query);
                    main.post(() -> send("search", json("request", request, "items", fallback)));
                    return;
                }
                JSONArray result = items;
                main.post(() -> send("search", json("request", request, "items", result)));
            } catch (IOException | RuntimeException error) {
                main.post(() -> send("search", json("request", request,
                        "error", "YouTube Music search is unavailable. Try again.")));
            }
        });
    }

    private JSONArray fallbackSearch(String query) throws IOException {
        var tracks = new JSONArray();
        var source = ((MelodixApplication) getApplication()).musicSource();
        for (var track : source.search(query)) {
            tracks.put(json("id", track.id(), "title", track.title(), "artist", track.artist(),
                    "art", track.artworkUrl(), "type", "track"));
        }
        return tracks;
    }

    private void browse(int request, String browseId, String continuation) {
        if (pendingCatalog != null) pendingCatalog.cancel(true);
        int revision = accountRevision;
        latestCatalogRequest = request;
        pendingCatalog = workers.submit(() -> {
            try {
                JSONObject page = account.browse(browseId, continuation).json();
                main.post(() -> {
                    if (revision == accountRevision && request == latestCatalogRequest) send("catalog", json("request", request, "page", page));
                });
            } catch (MusicAccount.SignInRequired error) {
                main.post(() -> {
                    if (revision != accountRevision || request != latestCatalogRequest) return;
                    sessionRefused = true;
                    accountRevision++;
                    publishAccount(false);
                    send("notice", "Reconnect YouTube Music to load your account.");
                });
            } catch (IOException | JSONException | RuntimeException error) {
                main.post(() -> {
                    if (revision == accountRevision && request == latestCatalogRequest) send("catalog", json("request", request,
                            "error", "YouTube Music couldn’t load this page. Try again."));
                });
            }
        });
    }

    private JSONObject position() {
        return json("position", controller == null ? 0 : controller.getCurrentPosition(),
                "duration", controller == null ? 0 : Math.max(0, controller.getDuration()),
                "seekable", controller != null && controller.isCurrentMediaItemSeekable());
    }

    private void publishPlayback() {
        if (!ready) return;
        var queue = new JSONArray();
        var order = new JSONArray();
        if (controller != null) {
            var timeline = controller.getCurrentTimeline();
            for (int i = 0; i < timeline.getWindowCount(); i++) {
                queue.put(trackJson(controller.getMediaItemAt(i)));
            }
            // Keep original indices for seeks, including duplicate tracks.
            // Traverse one cycle even when repeat-all wraps back to the start.
            boolean shuffle = controller.getShuffleModeEnabled();
            int repeat = controller.getRepeatMode();
            if (repeat == Player.REPEAT_MODE_ONE) repeat = Player.REPEAT_MODE_OFF;
            int index = controller.getCurrentMediaItemIndex();
            while (index >= 0 && index < queue.length() && order.length() < queue.length()) {
                order.put(index);
                index = timeline.getNextWindowIndex(index, repeat, shuffle);
            }
        }
        int current = order.optInt(0, -1);
        send("playback", json("queue", queue, "order", order, "current", current,
                "loading", controller != null && controller.getPlaybackState() == Player.STATE_BUFFERING,
                "playing", controller != null && controller.getPlayWhenReady()
                        && controller.getPlaybackState() != Player.STATE_ENDED,
                "error", controller != null && controller.getPlayerError() != null,
                "retrying", controller != null && controller.getPlayerError() != null && controller.getPlayWhenReady(),
                "shuffle", controller != null && controller.getShuffleModeEnabled(),
                "repeat", controller == null ? Player.REPEAT_MODE_OFF : controller.getRepeatMode(),
                "next", controller != null && controller.hasNextMediaItem(),
                "autoplay", getSharedPreferences(PlaybackService.PREFERENCES, MODE_PRIVATE)
                        .getBoolean(PlaybackService.AUTOPLAY, true)));
        send("position", position());
    }

    static JSONObject trackJson(MediaItem item) {
        var meta = item.mediaMetadata;
        return json("id", item.mediaId, "title", string(meta.title), "artist", string(meta.artist),
                "art", string(meta.artworkUri));
    }

    private static String string(Object value) {
        return value == null ? "" : value.toString();
    }

    private void playTrack(JSONObject track, boolean append) {
        if (controller == null) {
            send("notice", "Player is connecting. Try again in a moment.");
            return;
        }
        var item = MusicAccount.mediaItem(track);
        if (item == null) return;
        if (append) {
            controller.addMediaItem(item);
            send("notice", "Added to queue");
            return;
        }
        cancelPlaylist();
        if (controller.getMediaItemCount() == 0) {
            controller.setMediaItem(item);
        } else {
            int index = controller.getCurrentMediaItemIndex() + 1;
            controller.addMediaItem(index, item);
            controller.seekToDefaultPosition(index);
        }
        controller.prepare();
        controller.play();
    }

    private void cancelPlaylist() {
        playlistGeneration++;
        loadedPlaylist = null;
        if (pendingPlaylist != null) {
            pendingPlaylist.cancel(true);
            pendingPlaylist = null;
            send("playlistLoading", "");
        }
    }

    private void playPlaylist(String id) {
        if (controller == null || changingAccount) {
            send("notice", "Player is connecting. Try again in a moment.");
            return;
        }
        cancelPlaylist();
        int generation = playlistGeneration;
        send("playlistLoading", id);
        pendingPlaylist = workers.submit(() -> {
            try {
                var tracks = account.playlist(id);
                main.post(() -> {
                    if (playlistGeneration != generation) return;
                    pendingPlaylist = null;
                    send("playlistLoading", "");
                    if (tracks.isEmpty()) {
                        send("notice", "This playlist has no playable songs.");
                    } else {
                        loadedPlaylist = tracks;
                        startLoadedPlaylist();
                    }
                });
            } catch (IOException | RuntimeException error) {
                main.post(() -> {
                    if (playlistGeneration != generation) return;
                    pendingPlaylist = null;
                    send("playlistLoading", "");
                    send("notice", "Couldn’t load the full playlist. Try again.");
                });
            }
        });
    }

    private void startLoadedPlaylist() {
        if (controller == null || loadedPlaylist == null) return;
        controller.setMediaItems(loadedPlaylist, true);
        loadedPlaylist = null;
        controller.prepare();
        controller.play();
    }

    private void toggle() {
        if (controller == null || controller.getMediaItemCount() == 0) return;
        int state = controller.getPlaybackState();
        if (controller.getPlayerError() != null && controller.getPlayWhenReady()) {
            controller.pause();
        } else if (state == Player.STATE_IDLE) {
            controller.prepare();
            controller.play();
        } else if (state == Player.STATE_ENDED) {
            controller.seekToDefaultPosition();
            controller.play();
        } else if (controller.getPlayWhenReady()) {
            controller.pause();
        } else {
            controller.play();
        }
    }

    private final class Bridge {
        @JavascriptInterface
        public void ready() {
            main.post(() -> {
                ready = true;
                recent = null;
                publishAccount(false);
                publishPlayback();
            });
        }

        @JavascriptInterface
        public void playlists(String payload) {
            main.post(() -> {
                boolean export = !payload.isEmpty();
                if (payload.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > BACKUP_LIMIT) {
                    send("notice", "Backup exceeds 8 MB");
                    return;
                }
                backup = payload;
                var intent = new Intent(export ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json");
                if (export) intent.putExtra(Intent.EXTRA_TITLE, "Melodix-playlists.json");
                try {
                    startActivityForResult(intent, export ? EXPORT : IMPORT);
                } catch (android.content.ActivityNotFoundException error) {
                    backup = null;
                    send("notice", "File picker unavailable");
                }
            });
        }

        @JavascriptInterface
        public boolean remembers() {
            return getSharedPreferences(PlaybackService.PREFERENCES, MODE_PRIVATE).getBoolean("remember", true);
        }

        @JavascriptInterface
        public void history(boolean enabled, boolean clear) {
            var edit = getSharedPreferences(PlaybackService.PREFERENCES, MODE_PRIVATE).edit().putBoolean("remember", enabled);
            if (clear) edit.remove("recent");
            edit.apply();
        }

        @JavascriptInterface
        public void sleep(int minutes) {
            if (minutes < -1 || minutes > 1440) return;
            main.post(() -> {
                var session = PlaybackService.listening;
                if (session != null) {
                    session.timer(minutes);
                    send("timer", session.remaining());
                }
            });
        }

        @JavascriptInterface
        public void editQueue(String action, int from, int to, String encoded) {
            main.post(() -> {
                var session = PlaybackService.listening;
                if (controller == null || session == null) return;
                try {
                    session.edit(action, from, to, encoded);
                } catch (JSONException error) {
                    send("notice", "Could not edit queue");
                }
            });
        }

        @JavascriptInterface
        public boolean feedbackAvailable() {
            return !getString(R.string.feedback_form_id).isEmpty();
        }

        @JavascriptInterface
        public void submitFeedback(String message) {
            if (!feedbackAvailable() || message == null || message.trim().isEmpty() || message.length() > 4000) {
                main.post(() -> send("feedback", false));
                return;
            }
            workers.execute(() -> {
                var request = new okhttp3.Request.Builder()
                        .url("https://formspree.io/f/" + getString(R.string.feedback_form_id))
                        .header("Accept", "application/json")
                        .post(new okhttp3.FormBody.Builder().add("message", message.trim()).build())
                        .build();
                boolean accepted = false;
                try (var response = feedbackClient.newCall(request).execute()) {
                    accepted = response.isSuccessful();
                } catch (IOException ignored) {
                    // The form retains the message for retry.
                }
                final boolean result = accepted;
                main.post(() -> send("feedback", result));
            });
        }

        @JavascriptInterface
        public void checkForUpdates() {
            main.post(updates::checkNow);
        }

        @JavascriptInterface
        public void connect() {
            main.post(() -> {
                if (!changingAccount) startActivityForResult(new Intent(MainActivity.this, AccountActivity.class), ACCOUNT_REQUEST);
            });
        }

        @JavascriptInterface
        public void disconnect() {
            main.post(() -> {
                if (changingAccount) return;
                changingAccount = true;
                cancelPlaylist();
                accountRevision++;
                if (pendingCatalog != null) pendingCatalog.cancel(true);
                CookieManager.getInstance().removeAllCookies(removed -> {
                    CookieManager.getInstance().flush();
                    changingAccount = false;
                    sessionRefused = false;
                    publishAccount(false);
                });
            });
        }

        @JavascriptInterface
        public void search(int request, String term) {
            if (term != null && term.length() <= 200 && !term.trim().isEmpty()) {
                main.post(() -> MainActivity.this.search(request, term.trim()));
            }
        }

        @JavascriptInterface
        public void suggest(int request, String term) {
            if (term == null || term.length() > 200) return;
            main.post(() -> {
                if (pendingSuggestions != null) pendingSuggestions.cancel(true);
                if (term.trim().length() < 2) return;
                pendingSuggestions = workers.submit(() -> {
                    try {
                        var suggestions = account.suggestions(term.trim());
                        main.post(() -> send("suggestions", json("request", request, "items", suggestions)));
                    } catch (IOException | RuntimeException ignored) {
                        // Suggestions are optional; submitting a search still works.
                    }
                });
            });
        }

        @JavascriptInterface
        public void likeSong(String id) {
            if (!CatalogIds.isVideoId(id)) return;
            main.post(() -> {
                int revision = accountRevision;
                workers.execute(() -> {
                    boolean success = false;
                    try {
                        account.likeSong(id);
                        success = true;
                    } catch (IOException | RuntimeException ignored) {
                        // Report the failed write to the song menu.
                    }
                    final boolean saved = success;
                    main.post(() -> send("songLiked", json("id", id, "ok", saved && revision == accountRevision)));
                });
            });
        }

        @JavascriptInterface
        public void importPlaylist(int request, String id) {
            if (!MusicAccount.isPlaylist(id)) return;
            main.post(() -> {
                int revision = accountRevision;
                workers.execute(() -> {
                    var tracks = new JSONArray();
                    try {
                        for (var item : account.playlist(id)) tracks.put(trackJson(item));
                        main.post(() -> send("importedPlaylist", revision == accountRevision
                                ? json("request", request, "tracks", tracks)
                                : json("request", request, "error", "Account changed. Try again.")));
                    } catch (IOException | RuntimeException error) {
                        main.post(() -> send("importedPlaylist", json("request", request,
                                "error", "Couldn’t load the full playlist. Try again.")));
                    }
                });
            });
        }

        @JavascriptInterface
        public void playLocal(String encoded) {
            try {
                var entries = new JSONArray(encoded);
                var tracks = new java.util.ArrayList<MediaItem>();
                for (int i = 0; i < entries.length(); i++) {
                    var track = MusicAccount.mediaItem(entries.optJSONObject(i));
                    if (track != null) tracks.add(track);
                }
                if (tracks.isEmpty()) return;
                main.post(() -> {
                    if (controller == null || changingAccount) {
                        send("notice", "Player is connecting. Try again in a moment.");
                        return;
                    }
                    cancelPlaylist();
                    loadedPlaylist = tracks;
                    startLoadedPlaylist();
                });
            } catch (JSONException ignored) {}
        }

        @JavascriptInterface
        public void playPlaylist(String id) {
            if (MusicAccount.isPlaylist(id)) main.post(() -> MainActivity.this.playPlaylist(id));
        }

        @JavascriptInterface
        public void autoplay(boolean enabled) {
            main.post(() -> {
                getSharedPreferences(PlaybackService.PREFERENCES, MODE_PRIVATE).edit()
                        .putBoolean(PlaybackService.AUTOPLAY, enabled).apply();
                publishPlayback();
            });
        }

        @JavascriptInterface
        public void browse(int request, String id, String cursor) {
            if (MusicAccount.EXPLORE.equals(id) || MusicAccount.HOME.equals(id) || MusicAccount.LIBRARY.equals(id)
                    || MusicAccount.PLAYLISTS.equals(id) || MusicAccount.isCollection(id)) {
                if (cursor != null && cursor.length() > 8192) return;
                String continuation = cursor == null || cursor.isEmpty() ? null : cursor;
                main.post(() -> {
                    if (!changingAccount) MainActivity.this.browse(request, id, continuation);
                });
            }
        }

        @JavascriptInterface
        public void play(String item, boolean append) {
            if (item == null || item.length() > 4096) return;
            try {
                var track = new JSONObject(item);
                main.post(() -> playTrack(track, append));
            } catch (JSONException ignored) {}
        }

        @JavascriptInterface
        public void control(String command, long value) {
            main.post(() -> {
                if (controller == null || controller.getMediaItemCount() == 0) return;
                switch (command) {
                    case "toggle": toggle(); break;
                    case "shuffle": controller.setShuffleModeEnabled(!controller.getShuffleModeEnabled()); break;
                    case "repeat":
                        controller.setRepeatMode((controller.getRepeatMode() + 1) % 3);
                        break;
                    case "previous": controller.seekToPrevious(); break;
                    case "next":
                        controller.seekToNextMediaItem();
                        if (controller.getPlaybackState() == Player.STATE_IDLE) controller.prepare();
                        break;
                    case "seek":
                        long duration = controller.getDuration();
                        if (duration > 0 && controller.isCurrentMediaItemSeekable()) {
                            controller.seekTo(Math.max(0, Math.min(value, duration)));
                        }
                        break;
                    case "queue":
                        if (value >= 0 && value < controller.getMediaItemCount()) {
                            cancelPlaylist();
                            controller.seekToDefaultPosition((int) value);
                            controller.prepare();
                            controller.play();
                        }
                        break;
                    default: break;
                }
            });
        }
    }
}
