package app.melodix;

import android.net.Uri;
import android.webkit.CookieManager;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.regex.Pattern;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class MusicAccount {
    static final String ORIGIN = "https://music.youtube.com";
    static final String EXPLORE = "FEmusic_explore";
    static final String HOME = "FEmusic_home";
    static final String LIBRARY = "FEmusic_library_landing";
    static final String PLAYLISTS = "FEmusic_liked_playlists";
    private static final String CLIENT_VERSION = "1.20260114.03.00";
    private static final Pattern COLLECTION = Pattern.compile("(?:VL|MPREb_|UC)[A-Za-z0-9_-]{1,160}");
    private static final MediaType JSON = MediaType.get("application/json");
    private final OkHttpClient http = new OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .callTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
            .build();

    static boolean hasSession() {
        return sessionCredential() != null;
    }

    static String sessionCredential() {
        return sessionToken(CookieManager.getInstance().getCookie(ORIGIN));
    }

    static boolean isCollection(String id) {
        return id != null && COLLECTION.matcher(id).matches();
    }

    CatalogPage browse(String browseId, String continuation) throws IOException {
        boolean sessionRequired = (!isCollection(browseId) && !EXPLORE.equals(browseId) && !HOME.equals(browseId)) || "VLLM".equals(browseId);
        try {
            var response = request("browse", new JSONObject()
                    .put("browseId", continuation == null ? browseId : null)
                    .put("continuation", continuation), continuation, true, sessionRequired);
            return isPlaylist(browseId) ? CatalogPage.readPlaylist(response) : CatalogPage.read(response);
        } catch (JSONException exception) {
            throw new IOException("Invalid YouTube Music browse response", exception);
        }
    }

    CatalogPage search(String query) throws IOException {
        try {
            return CatalogPage.read(request("search", new JSONObject().put("query", query), null, false, false));
        } catch (JSONException exception) {
            throw new IOException("Invalid YouTube Music search response", exception);
        }
    }

    static boolean isPlaylist(String id) {
        return isCollection(id) && id.startsWith("VL");
    }

    List<MediaItem> playlist(String id) throws IOException {
        var tracks = new ArrayList<MediaItem>();
        var cursors = new HashSet<String>();
        String cursor = null;
        do {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            CatalogPage page = browse(id, cursor);
            addTracks(page, tracks);
            cursor = page.continuation();
            if (cursor != null && !cursors.add(cursor)) throw new IOException("Repeated playlist page");
        } while (cursor != null);
        return tracks;
    }

    void likeSong(String id) throws IOException {
        try {
            var target = new JSONObject().put("videoId", id);
            var result = request("like/like", new JSONObject().put("target", target), null, true, true);
            if (result.has("error") || !result.has("responseContext")) throw new IOException("Like failed");
        } catch (JSONException error) {
            throw new IOException("Invalid like response", error);
        }
    }

    List<MediaItem> radio(String id) throws IOException {
        try {
            var payload = new JSONObject().put("videoId", id).put("playlistId", "RDAMVM" + id);
            var result = new ArrayList<MediaItem>();
            addTracks(CatalogPage.read(request("next", payload, null, false, false)), result);
            return result;
        } catch (JSONException error) {
            throw new IOException("Invalid YouTube Music radio response", error);
        }
    }

    JSONArray suggestions(String query) throws IOException {
        try {
            return parseSuggestions(request("music/get_search_suggestions", new JSONObject().put("input", query),
                    null, false, false));
        } catch (JSONException error) {
            throw new IOException("Invalid YouTube Music suggestions response", error);
        }
    }

    static JSONArray parseSuggestions(JSONObject response) {
        var suggestions = new JSONArray();
        var sections = response.optJSONArray("contents");
        for (int i = 0; sections != null && i < sections.length(); i++) {
            var section = sections.optJSONObject(i);
            var renderer = section == null ? null : section.optJSONObject("searchSuggestionsSectionRenderer");
            var entries = renderer == null ? null : renderer.optJSONArray("contents");
            for (int j = 0; entries != null && j < entries.length() && suggestions.length() < 6; j++) {
                var entry = entries.optJSONObject(j);
                var suggestion = entry == null ? null : entry.optJSONObject("searchSuggestionRenderer");
                var navigation = suggestion == null ? null : suggestion.optJSONObject("navigationEndpoint");
                var search = navigation == null ? null : navigation.optJSONObject("searchEndpoint");
                String term = search == null ? "" : search.optString("query").trim();
                if (!term.isEmpty() && term.length() <= 200) suggestions.put(term);
            }
        }
        return suggestions;
    }

    private static void addTracks(CatalogPage page, List<MediaItem> tracks) {
        var items = page.items();
        for (int i = 0; i < items.length(); i++) {
            var item = mediaItem(items.optJSONObject(i));
            if (item != null) tracks.add(item);
        }
    }

    static MediaItem mediaItem(JSONObject track) {
        if (track == null || "collection".equals(track.optString("type"))) return null;
        String id = track.optString("id");
        if (!CatalogIds.isVideoId(id)) return null;
        var metadata = new MediaMetadata.Builder().setTitle(track.optString("title")).setArtist(track.optString("artist"));
        var artwork = Uri.parse(track.optString("art"));
        if (MainActivity.isArtwork(artwork)) metadata.setArtworkUri(artwork);
        return new MediaItem.Builder().setMediaId(id).setUri("melodix://track/" + id)
                .setMediaMetadata(metadata.build()).build();
    }

    private JSONObject request(String endpoint, JSONObject body, String continuation,
                                boolean useSession, boolean sessionRequired) throws IOException, JSONException {
        String cookie = useSession ? CookieManager.getInstance().getCookie(ORIGIN) : null;
        String token = sessionToken(cookie);
        if (sessionRequired && token == null) throw new SignInRequired();

        var client = new JSONObject()
                .put("clientName", "WEB_REMIX")
                .put("clientVersion", CLIENT_VERSION)
                .put("hl", Locale.getDefault().getLanguage())
                .put("gl", Locale.getDefault().getCountry().isEmpty() ? "US" : Locale.getDefault().getCountry());
        body.put("context", new JSONObject().put("client", client));
        var url = new okhttp3.HttpUrl.Builder().scheme("https").host("music.youtube.com")
                .addPathSegments("youtubei/v1").addPathSegments(endpoint).addQueryParameter("prettyPrint", "false");
        if (continuation != null) {
            url.addQueryParameter("continuation", continuation)
                    .addQueryParameter("ctoken", continuation).addQueryParameter("type", "next");
        }
        var request = new Request.Builder().url(url.build())
                .header("Origin", ORIGIN)
                .header("X-Origin", ORIGIN)
                .header("Referer", ORIGIN + "/")
                .header("X-Goog-Api-Format-Version", "1")
                .header("X-YouTube-Client-Name", "67")
                .header("X-YouTube-Client-Version", CLIENT_VERSION)
                .header("User-Agent", ExtractorMusicSource.USER_AGENT)
                .post(RequestBody.create(body.toString(), JSON));
        if (token != null) request.header("Cookie", cookie).header("Authorization", signature(token));

        try (var response = awaitResponse(http.newCall(request.build()))) {
            if (sessionRequired && (response.code() == 401 || response.code() == 403)) throw new SignInRequired();
            if (!response.isSuccessful() || response.body() == null) {
                throw new IOException("YouTube Music " + endpoint + " failed");
            }
            var data = new JSONObject(response.body().string());
            var context = data.optJSONObject("responseContext");
            var web = context == null ? null : context.optJSONObject("mainAppWebResponseContext");
            if (sessionRequired && web != null && web.optBoolean("loggedOut", false)) throw new SignInRequired();
            return data;
        }
    }

    static Response awaitResponse(Call call) throws IOException {
        var result = new CompletableFuture<Response>();
        call.enqueue(new Callback() {
            @Override
            public void onFailure(Call ignored, IOException error) {
                result.completeExceptionally(error);
            }

            @Override
            public void onResponse(Call ignored, Response response) {
                result.complete(response);
            }
        });
        try {
            return result.get();
        } catch (InterruptedException error) {
            call.cancel();
            result.thenAccept(Response::close);
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("YouTube Music request canceled");
        } catch (ExecutionException error) {
            if (error.getCause() instanceof IOException) throw (IOException) error.getCause();
            throw new IOException("YouTube Music request failed", error.getCause());
        }
    }

    private static String sessionToken(String cookie) {
        if (cookie == null) return null;
        String secureFallback = null;
        for (String part : cookie.split(";")) {
            String trimmed = part.trim();
            if (trimmed.startsWith("SAPISID=") && trimmed.length() > 8) return trimmed.substring(8);
            if (trimmed.startsWith("__Secure-3PAPISID=") && trimmed.length() > 18) {
                secureFallback = trimmed.substring(18);
            }
        }
        return secureFallback;
    }

    private static String signature(String secret) {
        long timestamp = System.currentTimeMillis() / 1000;
        String input = timestamp + " " + secret + " " + ORIGIN;
        try {
            byte[] hash = MessageDigest.getInstance("SHA-1").digest(input.getBytes(StandardCharsets.UTF_8));
            var hex = new StringBuilder(40);
            for (byte value : hash) hex.append(String.format(Locale.ROOT, "%02x", value & 0xff));
            return "SAPISIDHASH " + timestamp + "_" + hex;
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    static final class SignInRequired extends IOException {}
}
