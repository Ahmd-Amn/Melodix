package app.melodix;

final class SleepFade {
    private float baseline;
    private float last = -1f;

    float level(float current, long remainingMs) {
        if (remainingMs >= 5000) return restore(current);
        if (current != last) baseline = current;
        last = baseline * (remainingMs / 5000f);
        return last;
    }

    float restore(float current) {
        float result = current == last ? baseline : current;
        last = -1f;
        return result;
    }
}
