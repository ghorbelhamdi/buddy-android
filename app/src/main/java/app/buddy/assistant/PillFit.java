package app.buddy.assistant;

/**
 * Which of the chat header's pills keep their words, so that all of them are in sight at any width and text size; and
 * how wide the message box's "To" chip may get.
 */
final class PillFit {
    /** Every pill has its words. */
    static final int ALL = 0;
    /** The switches (Linux, Hidden) are icons: their colour says whether they are on. */
    static final int SWITCHES = 1;
    /** How the chat asks is an icon too, with its ▾. What is still too wide then is the agent's name: it gets an ellipsis. */
    static final int NAME_ONLY = 2;

    /** Pills with a finger's width, whatever is in them. */
    static final int LEAST_DP = 44;

    private PillFit() {
    }

    /**
     * The first step that fits. full: each pill's width with its words; small: without them (the same where it has none
     * to give up); step: the step from which the pill is small. All in px, gaps and paddings in them or in room.
     */
    static int step(int room, int[] full, int[] small, int[] step) {
        for (int s = ALL; s < NAME_ONLY; s++) if (wide(s, full, small, step) <= room) return s;
        return NAME_ONLY;
    }

    static int wide(int s, int[] full, int[] small, int[] step) {
        int w = 0;
        for (int i = 0; i < full.length; i++) w += s >= step[i] ? small[i] : full[i];
        return w;
    }

    /** What the first pill (the agent's) can have once the others have theirs, at least its smallest. */
    static int first(int room, int s, int[] full, int[] small, int[] step, int least) {
        int others = wide(s, full, small, step) - (s >= step[0] ? small[0] : full[0]);
        return Math.max(least, room - others);
    }

    /** What the message box's row takes of the screen's width beside the "To" chip and the model's, with Send there. */
    static final int ROW_DP = 186;

    /**
     * The most the "To" chip of a chat with a team takes, in dp, on a screen this wide: what the row's buttons leave
     * once the model's chip has a finger's width. Never under 130, for a name to be read (the model's chip gives way),
     * and no more than a long name needs.
     */
    static int to(int screenDp) {
        return Math.max(130, Math.min(260, screenDp - ROW_DP - LEAST_DP));
    }
}
