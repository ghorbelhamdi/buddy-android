package app.buddy.assistant;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What background mode's helper (Shell) goes by while Buddy has stepped aside for an app that refuses to open beside it
 * (Aside): when the user has left that app, and what the helper still does meanwhile. The helper decides alone when
 * Buddy comes back, as Android may put Buddy's own process to sleep until then.
 *
 * Plain Java with nothing of Android in it: tools/aside-test.sh runs it on a computer with a made-up clock.
 */
final class AsideWatch {
    /**
     * The user's times (Prefs.asideLeft and the others): after the app was last in sight, long enough for a code from a
     * message or another app in between; the same once no such app is open any more (swiped away, or it closed itself);
     * and with the phone's screen off, whatever was in front of it.
     */
    private final long leftMs, closedMs, darkMs;
    /** How often the helper looks. */
    static final long LOOK_MS = 3_000L;

    /** Where the apps Buddy steps aside for are: one is in sight (also in half of a split screen), only open, or neither. */
    enum Look { IN_SIGHT, OPEN, CLOSED }

    /**
     * The apps Buddy steps aside for, and which of them the user had in sight since it did. Only those hold it off: another
     * one that is still open from earlier, unseen, says nothing of whether they are done.
     */
    static final class Apps {
        private final Set<String> listed, visited = new HashSet<>();
        /** The one last in sight. */
        volatile String last;

        /** first: the app it all began with. */
        Apps(String first, Set<String> listed) {
            this.listed = listed;
            last = first;
            visited.add(first);
        }

        /** tasks: the packages of each open task; inSight: whether that task is. */
        Look look(List<Set<String>> tasks, List<Boolean> inSight) {
            Look out = Look.CLOSED;
            for (int i = 0; i < tasks.size(); i++) {
                for (String p : tasks.get(i)) {
                    if (!listed.contains(p)) continue;
                    if (inSight.get(i)) {
                        visited.add(p);
                        if (out != Look.IN_SIGHT) last = p;
                        out = Look.IN_SIGHT;
                    } else if (out == Look.CLOSED && visited.contains(p)) out = Look.OPEN;
                }
            }
            return out;
        }
    }

    private long seen;
    /** Since when the screen is off; -1 while it is on. */
    private long dark = -1;

    /** now: that app has just been opened (all times are elapsedRealtime, which goes on while the phone sleeps). */
    AsideWatch(long now, long leftMs, long closedMs, long darkMs) {
        seen = now;
        this.leftMs = leftMs;
        this.closedMs = closedMs;
        this.darkMs = darkMs;
    }

    /** Is the visit over? look: null when this phone doesn't tell which apps are open; then only a dark screen ends it. */
    boolean over(long now, Look look, boolean screenOn) {
        if (!screenOn) {
            if (dark < 0) dark = now;
            return now - dark >= darkMs;
        }
        dark = -1;
        if (look == Look.IN_SIGHT) seen = now;
        if (look == null || look == Look.IN_SIGHT) return false;
        return now - seen >= (look == Look.OPEN ? leftMs : closedMs);
    }

    /**
     * All the helper does meanwhile: say how it stands, put Buddy back, and end. Everything else is refused, whoever in
     * Buddy asks, so that no agent reaches the phone through the helper. The test knows all of its commands and fails when
     * a new one is on neither side.
     */
    private static final Set<String> MAY = new HashSet<>(Arrays.asList("ping", "aside", "back", "list", "close", "quit"));

    static boolean may(String command) {
        return MAY.contains(command);
    }
}
