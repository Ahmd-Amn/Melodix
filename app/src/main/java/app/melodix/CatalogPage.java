package app.melodix;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

final class CatalogPage {
    private static final Set<String> SHELVES = new HashSet<>(Arrays.asList(
            "musicCarouselShelfRenderer", "musicShelfRenderer", "musicPlaylistShelfRenderer",
            "musicImmersiveCarouselShelfRenderer", "musicShelfContinuation",
            "musicPlaylistShelfContinuation", "gridRenderer", "gridContinuation",
            "appendContinuationItemsAction", "reloadContinuationItemsCommand"));
    private static final Set<String> ITEMS = new HashSet<>(Arrays.asList(
            "musicTwoRowItemRenderer", "musicResponsiveListItemRenderer", "musicMultiRowListItemRenderer", "playlistPanelVideoRenderer"));
    private final JSONArray sections = new JSONArray();
    private JSONArray looseItems = new JSONArray();
    private final Set<String> looseIds = new HashSet<>();
    private String continuation;
    private String pageContinuation;
    private String cover;
    private boolean preserveRepeats;

    static CatalogPage read(JSONObject response) throws JSONException {
        var page = new CatalogPage();
        page.visit(response, null, null);
        page.flushLooseItems();
        return page;
    }

    static CatalogPage readPlaylist(JSONObject response) throws JSONException {
        var page = new CatalogPage();
        page.preserveRepeats = true;
        var shelf = findRenderer(response, "musicPlaylistShelfRenderer", "musicPlaylistShelfContinuation");
        if (shelf == null) {
            page.visit(response, null, null);
            page.flushLooseItems();
        } else {
            var tracks = new JSONArray();
            page.visit(shelf, tracks, new HashSet<>());
            page.section(shelfTitle(shelf), tracks);
            var header = findRenderer(response, "musicResponsiveHeaderRenderer", "musicDetailHeaderRenderer");
            if (header != null) page.cover = artwork(header);
        }
        return page;
    }

    private static JSONObject findRenderer(Object value, String first, String second) {
        if (value instanceof JSONObject) {
            var object = (JSONObject) value;
            var shelf = object.optJSONObject(first);
            if (shelf == null) shelf = object.optJSONObject(second);
            if (shelf != null) return shelf;
            for (Iterator<String> keys = object.keys(); keys.hasNext();) {
                shelf = findRenderer(object.opt(keys.next()), first, second);
                if (shelf != null) return shelf;
            }
        } else if (value instanceof JSONArray) {
            var array = (JSONArray) value;
            for (int i = 0; i < array.length(); i++) {
                var shelf = findRenderer(array.opt(i), first, second);
                if (shelf != null) return shelf;
            }
        }
        return null;
    }

    JSONArray items() {
        var result = new JSONArray();
        for (int i = 0; i < sections.length(); i++) {
            var items = sections.optJSONObject(i).optJSONArray("items");
            for (int j = 0; j < items.length(); j++) result.put(items.optJSONObject(j));
        }
        return result;
    }

    JSONArray searchItems() {
        var result = new JSONArray();
        var seen = new HashSet<String>();
        var items = items();
        for (int i = 0; i < items.length(); i++) {
            var item = items.optJSONObject(i);
            if (seen.add(item.optString("id"))) result.put(item);
        }
        return result;
    }

    String continuation() {
        return pageContinuation == null ? continuation : pageContinuation;
    }

    JSONObject json() throws JSONException {
        return new JSONObject().put("sections", sections)
                .putOpt("continuation", continuation())
                .putOpt("cover", cover);
    }

    private void visit(Object value, JSONArray items, Set<String> ids) throws JSONException {
        if (value instanceof JSONArray) {
            var array = (JSONArray) value;
            for (int i = 0; i < array.length(); i++) visit(array.opt(i), items, ids);
            return;
        }
        if (!(value instanceof JSONObject)) return;
        var object = (JSONObject) value;
        for (Iterator<String> keys = object.keys(); keys.hasNext();) {
            String key = keys.next();
            JSONObject child = object.optJSONObject(key);
            if (child != null && ("musicResponsiveHeaderRenderer".equals(key)
                    || "musicDetailHeaderRenderer".equals(key) || "musicEditablePlaylistDetailHeaderRenderer".equals(key))) {
                String artwork = artwork(child);
                if (!artwork.isEmpty() && cover == null) cover = artwork;
                visit(child, items, ids);
            } else if (child != null && ("sectionListRenderer".equals(key) || "sectionListContinuation".equals(key))) {
                var pagination = child.optJSONArray("continuations");
                for (int i = 0; pagination != null && i < pagination.length() && pageContinuation == null; i++) {
                    String token = field(object(pagination.optJSONObject(i), "nextContinuationData"), "continuation");
                    if (!token.isEmpty()) pageContinuation = token;
                }
                visit(child, items, ids);
            } else if (child != null && SHELVES.contains(key)) {
                if (items != null) {
                    visit(child, items, ids);
                } else {
                    var shelf = new JSONArray();
                    visit(child, shelf, new HashSet<>());
                    if (shelf.length() > 0) {
                        flushLooseItems();
                        section(shelfTitle(child), shelf);
                    }
                }
            } else if (child != null && (ITEMS.contains(key) || "musicCardShelfRenderer".equals(key))) {
                JSONObject entry = item(child);
                if (entry != null) {
                    String id = entry.getString("id");
                    if (items == null) {
                        if (preserveRepeats || looseIds.add(id)) looseItems.put(entry);
                    } else if (preserveRepeats || ids.add(id)) {
                        items.put(entry);
                    }
                }
                if ("musicCardShelfRenderer".equals(key)) visit(child.optJSONArray("contents"), items, ids);
            } else if (child != null && ("nextContinuationData".equals(key) || "continuationCommand".equals(key))) {
                String token = child.optString("continuation", child.optString("token"));
                if (continuation == null && !token.trim().isEmpty()) continuation = token;
            } else {
                visit(object.opt(key), items, ids);
            }
        }
    }

    private void flushLooseItems() throws JSONException {
        if (looseItems.length() == 0) return;
        section("", looseItems);
        looseItems = new JSONArray();
    }

    private void section(String title, JSONArray items) throws JSONException {
        sections.put(new JSONObject().put("title", title).put("items", items));
    }

    private static String shelfTitle(JSONObject shelf) {
        String title = text(shelf.optJSONObject("title"));
        if (!title.trim().isEmpty()) return title;
        var header = shelf.optJSONObject("header");
        if (header == null) return "";
        var basic = header.optJSONObject("musicCarouselShelfBasicHeaderRenderer");
        if (basic == null) basic = header.optJSONObject("gridHeaderRenderer");
        return basic == null ? "" : text(basic.optJSONObject("title"));
    }

    private static JSONObject item(JSONObject renderer) throws JSONException {
        var first = column(renderer, 0);
        String title = text(renderer.optJSONObject("title"));
        if (title.trim().isEmpty()) title = text(first);
        if (title.trim().isEmpty()) return null;
        String subtitle = text(renderer.optJSONObject("subtitle"));
        if (subtitle.trim().isEmpty()) subtitle = text(column(renderer, 1));
        if (subtitle.trim().isEmpty()) subtitle = text(renderer.optJSONObject("longBylineText"));

        var endpoint = renderer.optJSONObject("navigationEndpoint");
        var titleText = renderer.optJSONObject("title");
        if (titleText == null) titleText = first;
        if (endpoint == null && titleText != null) {
            var runs = titleText.optJSONArray("runs");
            var firstRun = runs == null ? null : runs.optJSONObject(0);
            if (firstRun != null) endpoint = firstRun.optJSONObject("navigationEndpoint");
        }
        String collection = field(object(endpoint, "browseEndpoint"), "browseId");
        if (MusicAccount.isCollection(collection)) {
            return new JSONObject().put("id", collection).put("title", title).put("artist", subtitle)
                    .put("type", "collection").put("art", artwork(renderer));
        }
        String id = renderer.optString("videoId");
        if (id.isEmpty()) id = field(renderer.optJSONObject("playlistItemData"), "videoId");
        if (id.isEmpty()) id = field(object(endpoint, "watchEndpoint"), "videoId");
        if (id.isEmpty()) {
            var overlay = object(renderer.optJSONObject("overlay"), "musicItemThumbnailOverlayRenderer");
            var play = object(object(overlay, "content"), "musicPlayButtonRenderer");
            id = field(object(object(play, "playNavigationEndpoint"), "watchEndpoint"), "videoId");
        }
        if (!CatalogIds.isVideoId(id)) return null;
        return new JSONObject().put("id", id).put("title", title).put("artist", subtitle)
                .put("type", "track").put("art", artwork(renderer));
    }

    private static String artwork(JSONObject renderer) {
        var thumbnail = renderer.optJSONObject("thumbnailRenderer");
        if (thumbnail == null) thumbnail = renderer.optJSONObject("thumbnail");
        var images = object(object(thumbnail, "musicThumbnailRenderer"), "thumbnail");
        if (images == null) images = object(object(thumbnail, "croppedSquareThumbnailRenderer"), "thumbnail");
        if (images == null) images = thumbnail;
        var choices = images == null ? null : images.optJSONArray("thumbnails");
        String url = "";
        long largest = -1;
        for (int i = 0; choices != null && i < choices.length(); i++) {
            var image = choices.optJSONObject(i);
            String candidate = field(image, "url");
            if (candidate.isEmpty()) continue;
            long area = (long) Math.max(0, image.optInt("width")) * Math.max(0, image.optInt("height"));
            if (area >= largest) {
                largest = area;
                url = candidate;
            }
        }
        return url;
    }

    private static JSONObject column(JSONObject renderer, int index) {
        var columns = renderer.optJSONArray("flexColumns");
        return columns == null ? null
                : object(object(columns.optJSONObject(index), "musicResponsiveListItemFlexColumnRenderer"), "text");
    }

    private static String text(JSONObject object) {
        String simple = field(object, "simpleText");
        if (!simple.isEmpty() || object == null) return simple;
        var runs = object.optJSONArray("runs");
        var output = new StringBuilder();
        for (int i = 0; runs != null && i < runs.length(); i++) {
            output.append(field(runs.optJSONObject(i), "text"));
        }
        return output.toString().trim();
    }

    private static JSONObject object(JSONObject parent, String key) {
        return parent == null ? null : parent.optJSONObject(key);
    }

    private static String field(JSONObject parent, String key) {
        return parent == null ? "" : parent.optString(key);
    }
}
