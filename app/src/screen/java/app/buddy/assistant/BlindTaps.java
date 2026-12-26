package app.buddy.assistant;

import java.util.HashMap;
import java.util.Map;

/**
 * Where the user allowed taps on a screen that Buddy can't read: one OK covers the same run's taps in the same app for a
 * while, so a task there isn't a card for each tap. Plain Java: tools/stroke-press-test.sh runs it. Times are in ms, by
 * the clock that keeps counting (elapsedRealtime).
 */
final class BlindTaps {
    /** As the card says (tools_card_blind_app). */
    static final long VALID_MS = 10 * 60_000;

    private final Map<String, Long> until = new HashMap<>();

    synchronized void allow(String run, String app, long now) {
        until.values().removeIf(t -> t <= now);
        until.put(run + "|" + app, now + VALID_MS);
    }

    synchronized boolean allowed(String run, String app, long now) {
        Long t = until.get(run + "|" + app);
        return t != null && now < t;
    }
}
