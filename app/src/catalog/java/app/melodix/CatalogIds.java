package app.melodix;

import java.util.regex.Pattern;

public final class CatalogIds {
    private static final Pattern VIDEO = Pattern.compile("[A-Za-z0-9_-]{11}");

    private CatalogIds() {}

    public static boolean isVideoId(String id) {
        return VIDEO.matcher(id).matches();
    }
}
