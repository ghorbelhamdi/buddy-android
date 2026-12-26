package app.buddy.assistant;

/**
 * Who has the port of Buddy's server. What Buddy sends there, tokens too, reaches Buddy only while this process listens
 * on it; until then nothing is sent. When another app had it before, Buddy's own token is replaced (McpServer.acceptLoop).
 * Plain Java: tools/port-hold-test.sh tries it.
 */
final class PortHold {
    /** An earlier process of Buddy's own that is still ending (an update) gives the port up within this time. */
    static final long OWN_MS = 5_000;

    private boolean held;
    /** Since when it couldn't be had, or -1. */
    private long since = -1;
    private boolean others;

    /** The port couldn't be had. */
    synchronized void refused(long now) {
        if (since < 0) since = now;
        if (now - since >= OWN_MS) others = true;
        notifyAll();
    }

    /** This process has the port, but doesn't answer on it yet: had another app got it before? */
    synchronized boolean wasTaken() {
        return others;
    }

    /** From now on what is sent there reaches Buddy. */
    synchronized void held() {
        held = true;
        others = false;
        since = -1;
        notifyAll();
    }

    synchronized void lost() {
        held = false;
    }

    /** Waits until this process has the port; false when it hasn't after ms, or another app has it. */
    synchronized boolean await(long ms) {
        long by = System.nanoTime() + ms * 1_000_000;
        while (!held && !others) {
            long left = (by - System.nanoTime()) / 1_000_000;
            if (left <= 0) return false;
            try {
                wait(left);
            } catch (InterruptedException e) {
                return false;
            }
        }
        return held;
    }

    /** Another app has it now. */
    synchronized boolean taken() {
        return others && !held;
    }
}
