package app.melodix;

public class ReleaseVersionTest {
    public static void main(String[] args) {
        check("v0.10.0", "0.2.0", true);
        check("v0.2.0", "0.2.0", false);
        check("v0.1.9", "0.2.0", false);
        check("v0.3.0-beta", "0.2.0", false);
        check("../v1.0.0", "0.2.0", false);
    }

    private static void check(String tag, String installed, boolean expected) {
        if (ReleaseVersion.isNewer(tag, installed) != expected) throw new AssertionError(tag);
    }
}
