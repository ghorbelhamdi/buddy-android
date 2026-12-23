package app.buddy.assistant;

/**
 * Whether the look at the screen before a touch may be done once more after a part of it couldn't be read: now and then
 * one can't be for a moment, as when windows change. Only in Buddy MCP. Once, and only while nothing came of the first
 * look: no question was put to the user or the reviewer, and nothing on the screen was touched. Plain rules, without
 * Android: tools/lookagain-test.sh runs them. Times are in ms, by the clock that keeps counting (elapsedRealtime).
 */
final class LookAgain {
    /** How long to wait before the second look. */
    static final int WAIT_MS = 400;
    /** A look that took this long met an app that is busy, or lost messages: another would take as long for nothing. */
    static final int BUSY_MS = 4500;

    /** The look the touch on this thread goes by: whoever asks a question or touches the screen says so here (acted). */
    private static final ThreadLocal<LookAgain> CURRENT = new ThreadLocal<>();

    private long began;
    private boolean again, acted;

    LookAgain(long now) {
        began = now;
    }

    /** A new touch's look, which acted() on this thread means from now on. */
    static LookAgain start(long now) {
        LookAgain l = new LookAgain(now);
        CURRENT.set(l);
        return l;
    }

    /** A question goes out or the screen is touched now: that isn't done a second time. */
    static void acted() {
        LookAgain l = CURRENT.get();
        if (l != null) l.acted = true;
    }

    boolean hasActed() {
        return acted;
    }

    /** The look ended now without an answer: may there be another? Says yes once. */
    boolean may(long now) {
        if (again || acted || now - began >= BUSY_MS) return false;
        again = true;
        return true;
    }

    /** The second look begins, after the wait. */
    void begins(long now) {
        began = now;
    }
}
