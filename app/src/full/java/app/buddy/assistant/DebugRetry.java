package app.buddy.assistant;

import java.util.HashMap;
import java.util.Map;

/**
 * Where Wireless debugging may be switched on again (see DebugLock). On a Wi-Fi access point the user hasn't allowed,
 * Android asks them and switches it off at once; trying there again would ask over and over. A mesh network has several
 * access points under one name, each allowed on its own, so this goes by access point and not by network: one that
 * refused is left alone, the others are tried. No Android here: tools/retry-test.sh runs it.
 */
final class DebugRetry {
    /** An access point Buddy can only tell by its channel may be another one by now: tried again after this long. */
    static final long UNSURE_MS = 30 * 60_000;
    private final Map<String, Long> refused = new HashMap<>();

    /** sure: ap names one access point (its address), not only its channel. */
    synchronized boolean may(String ap, boolean sure, long now) {
        Long at = refused.get(ap);
        return at == null || !sure && now - at >= UNSURE_MS;
    }

    /** It went off again at once there. */
    synchronized void refused(String ap, long now) {
        refused.put(ap, now);
    }

    /** It is on there. */
    synchronized void allowed(String ap) {
        refused.remove(ap);
    }

    /** The user acted (turned it on, or the switch in Settings): one more try everywhere. */
    synchronized void forget() {
        refused.clear();
    }
}
