package app.buddy.assistant;

import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;

/**
 * Pause and Stop between Buddy MCP and Buddy Code: what the user does here is told there (McpProtocol's EVENTs), and what
 * Buddy Code says is done here (its TELLs). Neither app is told what it asked for itself, and Buddy MCP never waits for
 * the other: a Stop counts here from the tap.
 *
 * Every pause has a number. A word of Buddy Code's that ends a pause names it, so one that crossed with the start of
 * another pause leaves that one alone, or Buddy Code hears that it is over.
 *
 * Plain Java with nothing of Android in it, so tools/mcp-session-test.sh runs it on a computer. Main thread.
 */
final class McpControl implements RunControl.Listener {
    private final McpSession session;
    private final RunControl.Clock clock;
    /** McpProtocol's WHY_ for the note a pause was given. */
    private final IntFunction<String> why;
    /** The step of the moment is this app's own test, which Buddy Code has no part in. */
    private final BooleanSupplier ownTest;
    /** A call that somebody still waits for is under way. */
    private final BooleanSupplier wanted;
    /** The number of the last pause there was, and of the one that is on (0: none). */
    private long number, on;
    /** Why the last one began. */
    private String because;
    /** The pause that Buddy Code knows is over. */
    private long known;
    /** A pause that has ended without Buddy Code having heard of it (0: none). */
    private long untold;
    /** The pause ran out: the Stop that comes next is that. */
    private boolean ranOut;
    private final Runnable over = () -> ended(McpProtocol.WHY_OVER);

    McpControl(McpSession session, RunControl.Clock clock, IntFunction<String> why, BooleanSupplier ownTest,
            BooleanSupplier wanted) {
        this.session = session;
        this.clock = clock;
        this.why = why;
        this.ownTest = ownTest;
        this.wanted = wanted;
    }

    // ------------------------------------------------------------------ what happens here

    @Override
    public boolean runsGoing() {
        return session.atWork();
    }

    @Override
    public void paused(boolean browser, int note, int toast) {
        on = ++number;
        because = why.apply(note);
        // (without a word of it Buddy Code needn't hear of the end either)
        if (ownTest.getAsBoolean() || !session.tell(McpProtocol.EVENT_PAUSED, because, on)) known = on;
    }

    @Override
    public void pauseEnded() {
        if (on != known) {
            untold = on;
            clock.later(over, 0); // (what ended it comes right after this: see below)
        }
        on = 0;
    }

    @Override
    public void resumed() {
        ended(null);
    }

    private void ended(String why) {
        clock.cancel(over);
        if (untold != 0) session.tell(McpProtocol.EVENT_RESUMED, why, untold);
        untold = 0;
    }

    @Override
    public void expired() {
        if (on != known) session.tell(McpProtocol.EVENT_PAUSE_EXPIRED, null, on);
        known = on;
        ranOut = true;
    }

    /** The runs that used the screen stay stopped, also when Buddy Code didn't hear of it. */
    @Override
    public void stopped() {
        boolean runs = session.atWork(); // (a chat of Buddy Code's at work beside this app's own test is stopped as well)
        boolean here = session.stoppedHere();
        if (here && !ranOut && (runs || !ownTest.getAsBoolean())) {
            session.tell(McpProtocol.EVENT_STOPPED, null, 0);
            clock.cancel(over);
            untold = 0;
        }
        ranOut = false;
    }

    // ------------------------------------------------------------------ what Buddy Code says

    /** One of its TELLs about pause and Stop. pause: the one it names, or 0. resume: ends the pause that is on, as Continue does. */
    void told(String op, long pause, Runnable resume) {
        if (pause != 0) known = pause;
        switch (op) {
            case McpProtocol.TELL_ALLOW:
                RunControl.allow();
                break;
            case McpProtocol.TELL_STOP:
                session.stopTold();
                break;
            case McpProtocol.TELL_STOP_PAUSED:
                if (pause != 0 && pause == on) RunControl.stopPaused();
                break;
            case McpProtocol.TELL_RESUME:
                if (pause != 0 && pause == on) resume.run();
                break;
            case McpProtocol.TELL_RUNS_ENDED:
            case McpProtocol.TELL_MOVED_ON:
                session.leftScreen();
                RunControl.runsEnded();
                if (pause != 0 && pause == on && !wanted.getAsBoolean()) {
                    RunControl.endPause(); // (only a call that was taken back waited in it)
                } else if (pause != 0 && pause == on) {
                    // a call waits in it, such as one of a session outside Buddy, so it stays: Buddy Code, where it has ended
                    // with the runs, hears of it anew, and of no chat, as the runs are over
                    known = 0;
                    session.tell(McpProtocol.eventWith(McpProtocol.EVENT_PAUSED, "why", because, "pause", String.valueOf(on)));
                }
                break;
            default:
        }
    }
}
