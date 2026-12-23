package app.buddy.assistant;

import java.util.function.BooleanSupplier;

/**
 * A screen that opens once, for one tool call: by itself, or on the user's tap on a card, which the call waits for. The
 * tap and the end of the wait can come at the same moment, so only one of the two counts. No Android here:
 * tools/tapwait-test.sh runs it.
 */
final class TapWait {
    enum End {
        /** The user tapped: the screen is open. */
        OPENED,
        /** Buddy can open the screen itself after all (answer with true). */
        DIRECT,
        /** The user closed the card. */
        CLOSED,
        /** Nobody tapped in time, or whoever asked is gone. */
        LATE
    }

    /** How often a waiting call looks whether whoever asked is still there. */
    private static final long LOOK_MS = 1000;

    private boolean opened, over;
    private Boolean answer;

    /** The screen came up. False: it had come already (a second tap), or nobody waits for it any more (over). */
    synchronized boolean open() {
        if (opened || over) return false;
        opened = true;
        notifyAll();
        return true;
    }

    /** The card is answered without the screen: closed by the user, or (go) no longer needed. */
    synchronized void answer(boolean go) {
        if (answer == null) answer = go;
        notifyAll();
    }

    synchronized boolean opened() {
        return opened;
    }

    synchronized boolean over() {
        return over;
    }

    /** The call is done with it: a screen that comes now has nothing to do. */
    synchronized void end() {
        over = true;
    }

    /**
     * Blocks until the user taps or closes the card, for ms at most, or until gone says that whoever asked no longer
     * waits. After CLOSED and LATE a tap that comes anyway opens nothing.
     */
    End await(long ms, BooleanSupplier gone) throws InterruptedException {
        final long until = System.currentTimeMillis() + ms;
        for (;;) {
            // (asked without the lock: it takes a moment, and the tap must not wait for it)
            final boolean late = System.currentTimeMillis() >= until || gone.getAsBoolean();
            synchronized (this) {
                if (opened) return End.OPENED;
                if (answer != null && answer) {
                    answer = null; // (Buddy may be out of sight again by the time it opens the screen: a new card then)
                    return End.DIRECT;
                }
                if (answer != null || late) {
                    over = true;
                    return answer != null ? End.CLOSED : End.LATE;
                }
                wait(Math.max(1, Math.min(LOOK_MS, until - System.currentTimeMillis())));
            }
        }
    }
}
