package app.melodix;

public class SleepFadeTest {
    public static void main(String[] args) {
        var fade = new SleepFade();
        check(fade.level(.8f, 900000), .8f);
        check(fade.level(.4f, 899500), .4f);
        check(fade.restore(.4f), .4f);
        check(fade.level(.4f, 2500), .2f);
        check(fade.level(.2f, 1250), .1f);
        check(fade.restore(.1f), .4f);
        check(fade.level(.6f, 2500), .3f);
        check(fade.level(.3f, 30000), .6f);
        check(fade.level(.6f, 2500), .3f);
        check(fade.restore(.15f), .15f);
    }

    private static void check(float actual, float expected) {
        if (Math.abs(actual - expected) > .0001f) throw new AssertionError(actual);
    }
}
