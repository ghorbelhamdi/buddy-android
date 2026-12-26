package app.buddy.assistant;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The phone's own screen when a scheduled task's run and another chat both want it: a task starts by itself while other
 * chats work, so the one that comes second waits (Schedules.awaitTurn). Only steps on that screen count: a chat in
 * background mode has a screen of its own, and one that writes code or browses holds nobody up. Two chats the user
 * started share the screen as they always did.
 *
 * Plain Java, so tools/screen-turn-test.sh runs it on a computer. Any thread.
 */
final class ScreenTurn {
    /** After its last step on the screen a chat still at work keeps it this long: agents think between steps. */
    static final long KEEP_MS = 5 * 60_000L;

    private static final class Use {
        /** Steps under way now (one can wait for an approval), and when the last one ended. */
        int steps;
        long last;
        boolean scheduled;
        /** Another chat used the screen since this one last read it. */
        boolean stale;
    }

    /** Held back again within this, it still waits: agents think a little before they call again. */
    static final long AGAIN_MS = 30_000L;

    /** How long a run has waited for the screen, over all its calls: what it did meanwhile without the screen is no wait. */
    static final class Wait {
        private long waited, last = -1;

        /** Held back now (elapsedRealtime): how long it has waited so far. */
        synchronized long held(long now) {
            if (last >= 0 && now - last <= AGAIN_MS) waited += Math.max(0, now - last);
            last = Math.max(last, now);
            return waited;
        }
    }

    private static final Map<String, Use> USES = new HashMap<>();

    private ScreenTurn() {
    }

    /**
     * A step of this chat (or outside session) on the phone's screen: false while it has to wait, else done(key) must
     * follow. works: whether another one is still at work; now: elapsedRealtime.
     */
    static synchronized boolean take(String key, boolean scheduled, long now, Predicate<String> works) {
        for (Iterator<Map.Entry<String, Use>> it = USES.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Use> e = it.next();
            if (e.getKey().equals(key)) continue;
            Use u = e.getValue();
            if (!works.test(e.getKey())) it.remove();
            else if ((scheduled || u.scheduled) && (u.steps > 0 || now - u.last < KEEP_MS)) return false;
        }
        for (Map.Entry<String, Use> e : USES.entrySet()) {
            if (!e.getKey().equals(key) && (scheduled || e.getValue().scheduled)) e.getValue().stale = true;
        }
        Use mine = USES.computeIfAbsent(key, k -> new Use());
        mine.scheduled = scheduled;
        mine.steps++;
        mine.last = now;
        return true;
    }

    static synchronized void done(String key, long now) {
        Use u = USES.get(key);
        if (u == null) return;
        u.steps = Math.max(0, u.steps - 1);
        u.last = now;
    }

    /** Must it read the screen again before it acts? reads: this step is that look. */
    static synchronized boolean stale(String key, boolean reads) {
        Use u = USES.get(key);
        if (u == null) return false;
        if (reads) u.stale = false;
        return u.stale;
    }

    /**
     * Must a touch wait because a card waits for the user? open: any does. On the phone's screen each one is in the way.
     * offScreen (the chat's hidden screen, the background browser): only one of the chat's own (its team's too), or it
     * would act before the answer; another chat's covers nothing there. chat null: not known whose, so any holds it.
     */
    static boolean cardHolds(boolean open, boolean offScreen, String chat, Predicate<String> waits) {
        return open && (!offScreen || chat == null || waits.test(chat));
    }

    /** A new run of the chat: what its last one did on the screen is over. */
    static synchronized void forget(String key) {
        USES.remove(key);
    }
}
