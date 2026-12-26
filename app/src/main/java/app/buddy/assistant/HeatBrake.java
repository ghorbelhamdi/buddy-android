package app.buddy.assistant;

/**
 * How much a llama.cpp model on this phone works while the phone is hot, second by second: less from Android's
 * "moderate", nothing at "severe", and on again with the same answer once the phone has cooled. The Buddy Engine does
 * this by itself; llama.cpp's server knows no heat, so OnPhone halts its process for a part of each second. Plain
 * rules, without Android: tools/heatbrake-test.sh runs them.
 */
final class HeatBrake {
    /** Rests in a second: none, a part, all of it (ms). */
    static final int NONE = 0, SOME = 300, MUCH = 600, ALL = 1000;
    /** Android's thermal status. */
    private static final int MODERATE = 2, SEVERE = 3;
    /** Goes on this long after "severe" ended (it comes and goes at its edge). */
    static final long COOL_MS = 5000;
    /** Still hot after this long: the engine is stopped and the chat gets the reason (its memory is better freed then). */
    static final long LONGEST_MS = 10 * 60_000;

    /** A forecast counts this long when no new one comes (Android gives none when asked too often, some phones for good). */
    static final long FORECAST_MS = 10_000;

    private long pausedAt = -1, coolAt = -1;
    private float forecast = Float.NaN;
    private long forecastAt;

    /**
     * What the engine rests in the next second. status: Android's (0 to 6); headroom: its forecast for the next
     * seconds, 1 is "severe" (NaN: none now); now: ms of a clock that only goes on, and not while the phone sleeps.
     */
    int rest(int status, float headroom, long now) {
        if (!Float.isNaN(headroom)) {
            forecast = headroom;
            forecastAt = now;
        } else if (now - forecastAt >= FORECAST_MS) forecast = Float.NaN;
        if (status >= SEVERE) {
            if (pausedAt < 0) pausedAt = now;
            coolAt = -1;
            return ALL;
        }
        if (pausedAt >= 0) {
            if (coolAt < 0) coolAt = now;
            if (now - coolAt < COOL_MS) return ALL;
            pausedAt = coolAt = -1;
        }
        if (forecast >= 0.95f) return MUCH;
        return status >= MODERATE || forecast >= 0.85f ? SOME : NONE;
    }

    /** It has been too hot for too long (a phone that is cooling at last goes on instead). */
    boolean over(long now) {
        return pausedAt >= 0 && coolAt < 0 && now - pausedAt >= LONGEST_MS;
    }

    /** No request is with the engine: a pause counts from its next one. */
    void idle() {
        pausedAt = coolAt = -1;
        forecast = Float.NaN;
    }
}
