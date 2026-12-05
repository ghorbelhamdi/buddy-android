package app.buddy.assistant;

/**
 * Notices that the user stopped talking, from the microphone's loudness (Claude's, ChatGPT's and Parakeet's
 * dictation have no end-of-speech of their own; Android's recognizer does). Follows the room's noise so a car or a
 * street works. Plain Java (tools/voice-test.sh runs it on a computer).
 */
final class EndOfSpeech {
    /** The pause when Settings → Voice → Stop listening after a pause of is on Auto. */
    static final long PAUSE_MS = 1800;
    static final long NOTHING_SAID_MS = 8000;
    /**
     * Levels come every 40 ms; speech is this many loud ones in a row. One alone is a knock or a click (one was
     * measured 0.2 s into every recording on a Pixel 6a): counted as speech, it ended the listening a pause later
     * with nothing said (issue #118).
     */
    static final int SPEECH_FRAMES = 3;
    private final long start, pauseMs;
    private float floor = -1;
    private boolean spoke;
    private int loud;
    private long quietSince;

    /** Ends after this pause, the one chosen in Settings → Voice; 0 or less (Auto) is {@link #PAUSE_MS}. */
    EndOfSpeech(long pauseMs) {
        this(pauseMs, System.currentTimeMillis());
    }

    EndOfSpeech(long pauseMs, long now) {
        this.pauseMs = pauseMs > 0 ? pauseMs : PAUSE_MS;
        start = now;
    }

    /** Whether the user has spoken at all yet (loud against the room's noise a moment). */
    boolean spoke() {
        return spoke;
    }

    /** A level (0..1); true once the user has spoken and then paused. */
    boolean feed(float v) {
        return feed(v, System.currentTimeMillis());
    }

    boolean feed(float v, long now) {
        // the noise floor: follows quiet levels at once, louder ones only slowly
        floor = floor < 0 || v < floor ? v : floor + (v - floor) * 0.003f;
        if (v > floor + 0.18f) {
            if (++loud >= SPEECH_FRAMES) spoke = true;
            quietSince = 0;
        } else {
            loud = 0;
            if (v < floor + 0.10f && quietSince == 0) quietSince = now;
        }
        if (spoke) return quietSince != 0 && now - quietSince > pauseMs;
        return now - start > NOTHING_SAID_MS;
    }
}
