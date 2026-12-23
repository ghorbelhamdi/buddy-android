package app.buddy.assistant;

/** Who the screen layer asks before a risky action: this app itself, or the one whose agent works through it. */
interface Approver {
    /** null: it may go ahead; else what the agent is told. Waits for the user when a card asks them. */
    String approve(Risk r, ScreenCall c) throws InterruptedException;
}
