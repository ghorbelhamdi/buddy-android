package app.buddy.assistant;

import org.json.JSONObject;

import java.util.function.Consumer;
import java.util.function.ToIntFunction;

/**
 * Pause and Stop between this app and the one that lends the phone's screen: what the user does there is done here too
 * (RunControl), and what they do here is told there. Neither side hears back what it asked for itself.
 *
 * Every pause of the other app's has a number. An event about another pause than the one that is on here because of it
 * comes too late, and does nothing.
 *
 * Plain Java with nothing of Android in it, so tools/mcp-wire-test.sh runs it on a computer. Main thread, but for stopRun
 * and stopOutside.
 */
final class LentControl {
    private final McpWire<?> wire;
    /** The string resource a pause's note has, by McpProtocol's WHY_. */
    private final ToIntFunction<String> notes;
    /** Stops the session outside Buddy with this key. */
    private final Consumer<String> stopsOutside;
    /** The other app's number of the pause that is on here because of it; 0: none. */
    private long pause;
    /** An event is being carried out on this thread: the other app knows of it, and of what comes of it. */
    private volatile Thread hearing;

    LentControl(McpWire<?> wire, ToIntFunction<String> notes, Consumer<String> stopsOutside) {
        this.wire = wire;
        this.notes = notes;
        this.stopsOutside = stopsOutside;
    }

    // ------------------------------------------------------------------ what happens here

    private boolean known() {
        return hearing == Thread.currentThread();
    }

    /** The other app's pause is over here, or about to be: its number, once. */
    private long over() {
        long was = pause;
        pause = 0;
        return was;
    }

    void allowed() {
        if (!known()) wire.allow();
    }

    /** Stop for all. */
    void stopped() {
        if (!known()) wire.stop(null, null, over());
    }

    /** Stop for the run with this tag (any thread). */
    void stopRun(String tag) {
        if (!known()) wire.stop(tag, null, 0);
    }

    /** Stop for the session outside Buddy with this key (any thread). */
    void stopOutside(String key) {
        if (!known()) wire.stop(null, key, 0);
    }

    /** A chat was stopped in a pause, which ended with it. */
    void stoppedInPause() {
        if (known()) return;
        long was = over();
        if (was != 0) wire.stopPaused(was);
    }

    void resumed() {
        if (known()) return;
        long was = over();
        if (was != 0) wire.resume(was);
    }

    void runsEnded() {
        if (!known()) wire.runsEnded(over());
    }

    /** Every chat that used the screen has ended or gone on to other work: the pause had only them to hold. */
    void movedOn() {
        wire.movedOn(pause);
        lost();
    }

    // ------------------------------------------------------------------ what happens there

    /** The connection is over, or screen access is off: nothing holds the other app's pause any more. The browser's stays. */
    void lost() {
        if (over() != 0) here(RunControl::endPhonePause);
    }

    /** One of the other app's events, in the order it sent them. */
    void event(JSONObject e) {
        String key = e.optString("key", null), why = e.optString("why", null);
        long number = e.optLong("pause");
        switch (e.optString("event")) {
            case McpProtocol.EVENT_OFF:
                lost();
                break;
            case McpProtocol.EVENT_PAUSED:
                if (number == 0) return;
                pause = number;
                int note = notes.applyAsInt(why == null ? McpProtocol.WHY_USER : why);
                // (a session outside Buddy has no chat, and the one that happens to work isn't what the pause is about)
                here(() -> RunControl.pausePhone(note, note, key != null ? "" : e.optString("chat")));
                break;
            case McpProtocol.EVENT_RESUMED:
                if (number == 0 || number != pause) return;
                if (McpProtocol.WHY_OVER.equals(why)) {
                    lost();
                } else {
                    pause = 0;
                    here(RunControl::resume);
                }
                break;
            case McpProtocol.EVENT_PAUSE_EXPIRED:
                if (number == 0 || number != pause) return;
                pause = 0;
                here(RunControl::pauseRanOut);
                break;
            case McpProtocol.EVENT_STOPPED:
                pause = 0;
                here(() -> {
                    RunControl.stop();
                    if (key != null) stopsOutside.accept(key);
                });
                break;
            default: // (a newer version's)
        }
    }

    private void here(Runnable r) {
        Thread was = hearing;
        hearing = Thread.currentThread();
        try {
            r.run();
        } finally {
            hearing = was;
        }
    }
}
