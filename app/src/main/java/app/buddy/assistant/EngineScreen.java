package app.buddy.assistant;

/**
 * When the screen is kept on for a model on this phone: a locked phone caps its processor's clocks, and Buddy's engine
 * then runs at about half its speed (llama.cpp's far below that, without the fast cores). While it works on a chat's
 * answer the screen stays on, and is dimmed once nobody has touched it for a while. Plain rules, without Android:
 * tools/enginescreen-test.sh runs them. OnPhone.holdsScreen asks on the main thread, again every LOOK_MS while the
 * screen is held. Times are elapsedRealtime.
 */
final class EngineScreen {
    static final long LOOK_MS = 5_000;
    /** Between two requests of a run (a tool at work) it stays on this long; then Android's own timeout counts. */
    static final long GAP_MS = 30_000;
    /** Let go when the engine hasn't moved for this long (it gives up on a phone that stays too hot after 2 minutes). */
    static final long STUCK_MS = 5 * 60_000;
    /** Dimmed this long after the last touch. */
    static final long DIM_MS = 60_000;
    /** The dimmed screen, from 0 (its darkest) to 1: one still sees that the phone is on, and can read it. */
    static final float DIM = 0.05f;

    /** The engine works on a request; it did in this run, and moved, last at workedAt. */
    private boolean working, worked, held;
    /** As hold was told last. */
    private boolean free, runs;
    private long workedAt, movedAt, touchedAt;
    private String step = "";

    /**
     * Is the screen held now? free: the switch is on, the phone is unlocked and nothing is paused or stopped. runs: a
     * chat with such a model is running. works: the engine has its request, or gets ready for it. step: where the engine
     * is, a text that changes as it moves.
     */
    boolean hold(boolean free, boolean runs, boolean works, String step, long now) {
        this.free = free;
        this.runs = runs;
        if (!runs) worked = false;
        if (works && (!working || !step.equals(this.step))) movedAt = now;
        working = works;
        this.step = step;
        if (works && now - movedAt < STUCK_MS) {
            worked = true;
            workedAt = now;
        }
        boolean was = held;
        held = free && runs && worked && now - workedAt < GAP_MS;
        if (held && !was) touchedAt = now; // (the user just wrote, or unlocked the phone)
        return held;
    }

    /**
     * Let go because the engine hasn't moved for STUCK_MS, though it still has its request: nothing tells when it moves
     * again, so hold is to be asked again every LOOK_MS here too. Not once the phone is locked: unlocking it asks.
     */
    boolean waits() {
        return free && runs && working && !held;
    }

    /** The user touched the phone. */
    void touched(long now) {
        touchedAt = now;
    }

    /**
     * The brightness for the window that holds the screen; -1: as the user has it. own: the user's brightness, 1 to 255
     * as Android's setting has it; one as dark as the dimmed screen stays. used: the user is at something on the phone
     * without touching it (a video, a call, talking to Buddy), which counts as a touch.
     */
    float brightness(boolean used, int own, long now) {
        if (used) touchedAt = now;
        return held && now - touchedAt >= DIM_MS && (own - 1) / 254f > DIM ? DIM : -1;
    }
}
