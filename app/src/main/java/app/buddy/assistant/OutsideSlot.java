package app.buddy.assistant;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * The names a paired computer's sessions give themselves with the X-Buddy-Screen header, so that each gets a hidden
 * screen of its own (#213). A name makes the session's key "outside-<device>-<name>"; without one it is
 * "outside-<device>", which all the computer's other sessions share. The computer's token is what lets a call in: a name
 * is a label, and gives no rights.
 *
 * It also keeps which of them are at work: a computer has room for MAX names, and after the user's Stop no session of it
 * comes in under a name that wasn't at work, or the one just stopped could go on by calling itself something else. That
 * goes for a name it had only announced, too: what the user didn't see at work stops with it.
 */
final class OutsideSlot {
    static final String HEADER = "X-Buddy-Screen";
    /** Names at work per computer: each can hold a hidden screen, which takes memory. */
    static final int MAX = 4;
    /** A name without a call or a screen this long gives its place back. */
    static final long IDLE_MS = 10 * 60_000L;
    private static final String PREFIX = "outside-", ROUTINES = "outside-routines";

    static final String BAD_NAME = HEADER + " takes a name of 1 to 16 letters and digits (A to Z, a to z, 0 to 9).";
    static final String FULL = "This computer already has " + MAX + " sessions with a name in " + HEADER + ", as many as "
            + "Buddy takes at once. Leave the header out to use the screen the computer's other sessions share, or try "
            + "again when one of them has made no call for 10 minutes.";

    /** What the slots ask about a session, and tell when its place is free. */
    interface Work {
        /** A call still going, one in the last while, a hidden screen, or the minute after a Stop. */
        boolean busy(String key);

        void freed(String key);
    }

    private final Map<String, Long> seen = new HashMap<>();
    /** Computer → until when the user's Stop keeps new sessions of it out. */
    private final Map<String, Long> stopped = new HashMap<>();

    // ------------------------------------------------------------------ the key

    static boolean valid(String name) {
        return name.matches("[A-Za-z0-9]{1,16}");
    }

    /** name: null for a session that gives none. */
    static String key(String device, String name) {
        return PREFIX + device + (name == null ? "" : "-" + name);
    }

    /** The paired computer's id in a session's key (ids are letters and digits, see Tailnet.add); null when it has none. */
    static String device(String key) {
        if (key == null || !key.startsWith(PREFIX) || key.equals(ROUTINES)) return null;
        int end = key.indexOf('-', PREFIX.length());
        return key.substring(PREFIX.length(), end < 0 ? key.length() : end);
    }

    /** The name the session gave itself, or null. */
    static String name(String key) {
        if (device(key) == null) return null;
        int end = key.indexOf('-', PREFIX.length());
        return end < 0 ? null : key.substring(end + 1);
    }

    // ------------------------------------------------------------------ who is at work

    enum Answer {IN, FULL, STOPPED}

    /** A session's request comes in: may it, with this name (null: none)? */
    synchronized Answer take(String device, String name, long now, Work work) {
        for (Iterator<Map.Entry<String, Long>> it = seen.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Long> e = it.next();
            if (now - e.getValue() <= IDLE_MS || work.busy(e.getKey())) continue;
            it.remove();
            work.freed(e.getKey());
        }
        String key = key(device, name);
        if (!seen.containsKey(key)) {
            if (stoppedUntil(device, now) > 0) return Answer.STOPPED;
            if (name != null) {
                int n = 0;
                for (String k : seen.keySet()) if (device.equals(device(k)) && name(k) != null) n++;
                if (n >= MAX) return Answer.FULL;
            }
        }
        seen.put(key, now);
        return Answer.IN;
    }

    /** A session's call ended (it may have taken long): its name's ten minutes begin again. */
    synchronized void used(String key, long now) {
        if (seen.containsKey(key)) seen.put(key, now);
    }

    /**
     * The user stopped this session. shown: the sessions they see at work, which go on. The computer's others that have
     * come in before are the answer: they are to be stopped as well.
     */
    synchronized List<String> stop(String key, long until, Collection<String> shown) {
        List<String> more = new ArrayList<>();
        String device = device(key);
        if (device == null) return more;
        stopped.put(device, until);
        for (String k : seen.keySet()) if (!k.equals(key) && device.equals(device(k)) && !shown.contains(k)) more.add(k);
        return more;
    }

    /** Until when new sessions of the computer are kept out, or 0. */
    synchronized long stoppedUntil(String device, long now) {
        Long until = stopped.get(device);
        if (until == null) return 0;
        if (until > now) return until;
        stopped.remove(device);
        return 0;
    }

    /** The computer is no longer paired. */
    synchronized void forget(String device) {
        seen.keySet().removeIf(k -> device.equals(device(k)));
        stopped.remove(device);
    }
}
