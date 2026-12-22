package app.melodix;

import java.util.regex.Pattern;

final class ReleaseVersion {
    private static final Pattern STABLE = Pattern.compile("v?[0-9]{1,9}(?:[.][0-9]{1,9}){2}");

    static boolean isNewer(String tag, String installed) {
        if (tag == null || installed == null || !STABLE.matcher(tag).matches()
                || !STABLE.matcher(installed).matches()) return false;
        String[] candidate = tag.replace("v", "").split("[.]");
        String[] current = installed.replace("v", "").split("[.]");
        for (int i = 0; i < current.length; i++) {
            int delta = Integer.parseInt(candidate[i]) - Integer.parseInt(current[i]);
            if (delta != 0) return delta > 0;
        }
        return false;
    }
}
