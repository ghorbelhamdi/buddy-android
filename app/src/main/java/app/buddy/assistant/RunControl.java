package app.buddy.assistant;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Pause and Stop for the agents at work, in every app: the user's pause (the phone's, which the screen layer starts,
 * or the background browser's, from its live view), the tool calls held while it lasts, and the minute after Stop in
 * which tools are refused. The browser's pause needs no screen layer, so it lives here, in the core, rather than in
 * the accessibility service.
 *
 * Plain Java with nothing of Android in it, so tools/runcontrol-test.sh runs it on a computer with a fake clock. What
 * a pause or Stop does on the phone (a note in the chat, a toast, the bubble, the control chip, the screen held on)
 * is up to its listeners: BuddyCore adds the core's and the screen service the screen's.
 *
 * awaitResume, revoked and the getters are called on any thread; everything else on the main thread, which is the
 * one the clock runs its later work on.
 */
final class RunControl {
    /** How long one tool call waits in a pause: agents with a short tool timeout would fail a longer call. */
    static final long WAIT_MS = 45_000;
    /** A pause nobody ends runs out after this. Something still at work behind it is stopped then. */
    static final long PAUSE_MAX_MS = 5 * 60_000;
    /** After Stop, tools are refused this long, unless the user asks for something new first (see allow). */
    static final long REVOKE_MS = 60_000;

    /** The time and the main thread's later work: elapsedRealtime and a Handler on the phone, a fake in the test. */
    interface Clock {
        long now();

        void later(Runnable r, long ms);

        void cancel(Runnable r);

        /** Waits on lock, which the caller holds, for at most ms of this clock's time or until it is notified. */
        default void await(Object lock, long ms) throws InterruptedException {
            lock.wait(ms);
        }
    }

    /** What a pause and Stop do around this class (main thread). */
    interface Listener {
        /**
         * May the user's touch on the live view of browser tab key pause the agent? Every listener must agree: a touch
         * that is the user doing their part (answering a card, tapping what a question points out) isn't taking over.
         */
        default boolean mayPauseForBrowser(String key) {
            return true;
        }

        /** Is a chat at work? A pause that runs out stops it then, even when no tool call waited in the pause. */
        default boolean runsGoing() {
            return false;
        }

        /**
         * A pause began. browser: the background browser's; otherwise the phone's, and note and toast are the string
         * resources the screen layer gave for it.
         */
        default void paused(boolean browser, int note, int toast) {
        }

        /** The pause ended, however it did: resumed, stopped, run out, or nothing left to hold. */
        default void pauseEnded() {
        }

        /** The user resumed (after pauseEnded). */
        default void resumed() {
        }

        /** A pause ran out while something was at work behind it. stopped follows. */
        default void expired() {
        }

        /** Stop: the user took back control, or a pause ran out (after the refusal began and the pause ended). */
        default void stopped() {
        }

        /** The user asked for something new: tools may act again (see allow). */
        default void allowed() {
        }

        /** A chat was stopped during a pause, which ended with it (after pauseEnded): tools are refused, as after Stop. */
        default void pauseStopped() {
        }

        /** No chat is running any more, with a pause or without one. Not while a call still waits in a pause, which stays. */
        default void runsEnded() {
        }
    }

    private static volatile Clock clock;
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    /** Until then (the clock's time) tools are refused: the user tapped Stop. */
    private static volatile long revokedUntil;
    /** paused: tool calls wait (see awaitResume). rereadNeeded: the user used the screen, so element ids are stale. */
    private static volatile boolean paused, rereadNeeded;
    /** The pause is the user using the background browser in a chat's live view (see pauseForBrowser). */
    private static volatile boolean pausedForBrowser;
    /** The pause began as the browser's: the phone's part of it can end alone (see endPhonePause). */
    private static boolean browserFirst;
    /** What the pause says, and the chat that hears of it (see pausePhone). Known until the next one begins. */
    private static volatile int pauseNote;
    private static volatile String pausedChat;
    /** A tool call waited in this pause: an agent is still at work behind it. */
    private static volatile boolean heldInPause;
    /** Tool calls waiting in awaitResume right now (guarded by LOCK). */
    private static int waiters;
    private static final Object LOCK = new Object();

    /** When the pause runs out (the clock's time); Long.MAX_VALUE once it has (main thread). */
    private static long pauseEnds;

    /** A pause nobody ended: it ends quietly when nothing is behind it, and otherwise the work behind it stops. */
    private static final Runnable EXPIRED = () -> {
        if (!paused) return;
        pauseEnds = Long.MAX_VALUE;
        // nothing waited in it and no chat is running (a session outside Buddy that had finished): it just ends
        if (!heldInPause && !runsGoing()) {
            endPause();
            return;
        }
        for (Listener l : LISTENERS) l.expired();
        clock.later(RunControl::stop, 0);
    };

    private RunControl() {
    }

    /** The core sets the clock when the process starts, before anything can pause or stop. */
    static void setClock(Clock c) {
        clock = c;
    }

    static void addListener(Listener l) {
        LISTENERS.addIfAbsent(l);
    }

    static void removeListener(Listener l) {
        LISTENERS.remove(l);
    }

    // ------------------------------------------------------------------ Stop

    /** Null while tools may act, else what the agent is told: the user took back control. */
    static String revoked() {
        long left = revokedUntil - clock.now();
        if (left <= 0) return null;
        return "The user tapped Stop to take back control of the phone. Don't use the phone tools for now; "
                + "stop and ask the user what they want.";
    }

    /** Tools are refused for ms from now. */
    static void revoke(long ms) {
        revokedUntil = clock.now() + ms;
    }

    /** The user asked for something new: tools may act again, on a screen they read afresh anyway. */
    static void allow() {
        revokedUntil = 0;
        rereadNeeded = false;
        for (Listener l : LISTENERS) l.allowed();
    }

    /** Stop (main thread): the user took back control. Tools are refused for a minute and every chat stops. */
    static void stop() {
        revoke(REVOKE_MS);
        endPause(); // after revoking, so tool calls waiting in a pause get "stopped", not go ahead
        for (Listener l : LISTENERS) l.stopped();
    }

    // ----------------------------------------------------------------- pause

    static boolean paused() {
        return paused;
    }

    /**
     * The user takes the phone (main thread): the agent's next phone action waits until they resume. note and toast are
     * string resources for the listeners. False when a pause was on already: one for the browser then holds the phone's
     * tools too, as the screen may have changed.
     */
    static boolean pausePhone(int note, int toast) {
        return pausePhone(note, toast, null);
    }

    /** The same for the work of this chat, which hears of it: null for the one that works now, "" for none. */
    static boolean pausePhone(int note, int toast, String chat) {
        pauseNote = note;
        pausedChat = chat;
        if (paused) {
            pausedForBrowser = false;
            return false;
        }
        start(false, note, toast);
        return true;
    }

    /** What the phone's pause says: the note pausePhone got. */
    static int pauseNote() {
        return pauseNote;
    }

    /** Whom the pause is about: a chat's id, null for the chat that works now, "" for none of them. */
    static String pausedChat() {
        return pausedChat;
    }

    /**
     * The user touched the background browser's live view while a chat works (main thread): pause like the phone's
     * pause does, until they tap Continue or write, if every listener agrees (see Listener.mayPauseForBrowser).
     */
    static void pauseForBrowser(String key) {
        if (paused) return;
        for (Listener l : LISTENERS) if (!l.mayPauseForBrowser(key)) return;
        pausedChat = null;
        start(true, 0, 0);
    }

    static boolean pausedForBrowser() {
        return paused && pausedForBrowser;
    }

    private static void start(boolean browser, int note, int toast) {
        paused = true;
        pausedForBrowser = browserFirst = browser;
        heldInPause = false;
        pauseEnds = clock.now() + PAUSE_MAX_MS;
        clock.later(EXPIRED, PAUSE_MAX_MS);
        for (Listener l : LISTENERS) l.paused(browser, note, toast);
    }

    /** Resume (main thread): waiting tool calls go on, phone actions after the agent re-reads the screen. */
    static void resume() {
        if (!paused) return;
        if (!pausedForBrowser) rereadNeeded = true; // the phone wasn't touched when the pause was the browser's
        endPause();
        for (Listener l : LISTENERS) l.resumed();
    }

    /** A chat was stopped while paused (main thread): end the pause without letting waiting calls go ahead. */
    static void stopPaused() {
        if (!paused) return;
        revoke(REVOKE_MS);
        endPause();
        for (Listener l : LISTENERS) l.pauseStopped();
    }

    /** No Buddy chat is running anymore (main thread): a pause nothing waits in has nothing left to hold. */
    static void runsEnded() {
        if (paused) {
            synchronized (LOCK) {
                if (waiters > 0) return;
            }
            endPause();
        }
        for (Listener l : LISTENERS) l.runsEnded();
    }

    /** What the phone was paused for is over (main thread); a pause that began as the browser's is the browser's again. */
    static void endPhonePause() {
        if (paused && browserFirst) {
            pausedForBrowser = true;
            pausedChat = null;
        } else {
            endPause();
        }
    }

    /** The pause has run out where it was made, in the app that lends the screen (main thread): what is behind it stops. */
    static void pauseRanOut() {
        if (!paused) return;
        for (Listener l : LISTENERS) l.expired();
        stop();
    }

    /**
     * The phone is awake again (main thread): later work stands still while it sleeps, so a pause may be past its end.
     * Such a one runs out now.
     */
    static void checkOverdue() {
        if (!paused || clock.now() < pauseEnds) return;
        clock.cancel(EXPIRED);
        EXPIRED.run();
    }

    /** Ends the pause (main thread), also when the screen service that started it goes away. */
    static void endPause() {
        if (!paused) return;
        paused = false;
        heldInPause = false;
        clock.cancel(EXPIRED);
        synchronized (LOCK) {
            LOCK.notifyAll();
        }
        for (Listener l : LISTENERS) l.pauseEnded();
    }

    /** The user did something on the screen the agent asked for: the agent re-reads it before acting. */
    static void screenChanged() {
        rereadNeeded = true;
    }

    /** A tool reads the screen now, with nothing left that holds it back (tool thread): what comes next acts on that read. */
    static void screenRead() {
        rereadNeeded = false;
    }

    private static boolean runsGoing() {
        for (Listener l : LISTENERS) if (l.runsGoing()) return true;
        return false;
    }

    // ------------------------------------------------------- tool threads

    /**
     * For a tool call (tool thread): while paused, wait for resume, at most WAIT_MS per call. Null to go ahead, else
     * the tool's answer. phone: a phone tool, which re-reads the screen first after the user used it, and which every
     * pause holds; the background browser's tools (phone false) wait only in the browser's own pause, and have their
     * own check for a page the user changed (see Browser.takeTouched).
     */
    static String awaitResume(String tool, boolean phone) throws InterruptedException {
        return awaitResume(tool, phone, () -> false);
    }

    /** Does a tool call wait in a pause right now? */
    static boolean waiting() {
        synchronized (LOCK) {
            return waiters > 0;
        }
    }

    /** Calls waiting in a pause ask their "over" again (see awaitResume). */
    static void lookAgain() {
        synchronized (LOCK) {
            LOCK.notifyAll();
        }
    }

    /**
     * over: the pause is no longer this call's concern (its app left the phone's screen, see ScreenTurn.moving), and the
     * caller then says what became of it. Null for that too, but not after Stop.
     */
    static String awaitResume(String tool, boolean phone, java.util.function.BooleanSupplier over) throws InterruptedException {
        Clock c = clock;
        long until = c.now() + WAIT_MS;
        if (paused && (phone || pausedForBrowser)) heldInPause = true;
        synchronized (LOCK) {
            long left;
            waiters++;
            try {
                // the background browser doesn't use the screen: a pause for the phone doesn't hold it up
                while (paused && (phone || pausedForBrowser) && !over.getAsBoolean() && (left = until - c.now()) > 0) {
                    c.await(LOCK, left);
                }
            } finally {
                waiters--;
            }
        }
        if (over.getAsBoolean()) return revoked();
        if (paused && pausedForBrowser) {
            return "PAUSED: the user is using the background browser in the live view. Nothing was done. Don't use other "
                    + "tools; call " + tool + " again to keep waiting until they tap Continue.";
        }
        if (paused && phone) {
            return "PAUSED: the user paused you to use the phone themselves. Nothing was done. Don't use other phone "
                    + "tools; call " + tool + " again to keep waiting until they resume.";
        }
        String revoked = revoked();
        if (revoked != null) return revoked;
        if (rereadNeeded && phone) {
            // only what acts on the screen by what was read there: a phone command, the notifications, the clipboard
            // or opening an app don't depend on it, and go ahead (the flag stays for the next tap, until screenRead)
            if (ON_SCREEN.contains(tool)) {
                return "SCREEN CHANGED: the user used the phone themselves (they paused you, or did something on the "
                        + "screen while you waited for their answer), so the screen may have changed and element ids are "
                        + "stale. Nothing was done. Call read_screen, then continue the task.";
            }
        }
        return null;
    }

    /** Tools that act on what the agent last read on the screen (element ids, points), so a stale read misleads them. */
    static final Set<String> ON_SCREEN = new HashSet<>(Arrays.asList(
            "tap", "long_press", "type_text", "scroll", "swipe", "press", "do_steps", "collect", "find"));
}
