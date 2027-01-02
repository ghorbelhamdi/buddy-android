package app.buddy.assistant;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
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

    // ------------------------------------------------------------------ back to its hidden screen

    /**
     * What an agent is told whose app the user sent back from their own screen to its hidden one: a tap meant for that
     * app would land on whatever the user looks at now.
     */
    static final String MOVED = "MOVED: the user sent your app back from their own screen to your hidden background screen. "
            + "Nothing was done. You work on that hidden screen again: call read_screen, then carry on with the task (open "
            + "your app again if it isn't there).";

    /** Chats (and outside sessions) whose app is on its way back now, and those not told of it yet. */
    private static final Set<String> LEAVING = new HashSet<>(), UNTOLD = new HashSet<>();
    /** How often each went back: a step that began before knows by it that it must not touch the phone's screen. */
    private static final Map<String, Integer> MOVES = new HashMap<>();

    /**
     * Its app is to go back: from now on none of its steps touches the phone's screen (moving), and once those under way
     * are over (busy) the app can go. left must follow.
     */
    static synchronized void leave(String key) {
        LEAVING.add(key);
    }

    static synchronized boolean leaving(String key) {
        return LEAVING.contains(key);
    }

    /** A step of it is under way on the phone's screen (one can wait for an approval). */
    static synchronized boolean busy(String key) {
        Use u = USES.get(key);
        return u != null && u.steps > 0;
    }

    /** The app is back on the hidden screen (gone), or it stays where it was. */
    static synchronized void left(String key, boolean gone) {
        LEAVING.remove(key);
        if (!gone) return;
        MOVES.merge(key, 1, Integer::sum);
        UNTOLD.add(key);
        USES.remove(key); // (nobody waits for it any more)
    }

    /** Its step got the turn only after its app had gone: it has no claim on the screen. */
    static synchronized void drop(String key) {
        Use u = USES.get(key);
        if (u != null && u.steps == 0) USES.remove(key);
    }

    /** Is anyone at work using the phone's screen: a step under way, or one not long ago? */
    static synchronized boolean inUse(long now, Predicate<String> works) {
        for (Map.Entry<String, Use> e : USES.entrySet()) {
            Use u = e.getValue();
            if ((u.steps > 0 || now - u.last < KEEP_MS) && works.test(e.getKey())) return true;
        }
        return false;
    }

    static synchronized int moves(String key) {
        Integer n = MOVES.get(key);
        return n == null ? 0 : n;
    }

    /** For a step that began when moves was that: its app is going back, or went. */
    static synchronized boolean moving(String key, int moves) {
        return LEAVING.contains(key) || moves(key) != moves;
    }

    /** Has its agent yet to hear that its app went back? Asked by the step that then says so (once). */
    static synchronized boolean tell(String key) {
        return UNTOLD.remove(key);
    }

    /** A new run of the chat: what its last one did on the screen is over. */
    static synchronized void forget(String key) {
        USES.remove(key);
        UNTOLD.remove(key);
    }
}
