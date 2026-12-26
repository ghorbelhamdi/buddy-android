package app.buddy.assistant;

/**
 * Notices that the user stopped talking, from the microphone's loudness (Claude's, ChatGPT's and Parakeet's
 * dictation have no end-of-speech of their own; Android's recognizer does). Follows the room's noise so a car or a
 * street works. Plain Java (tools/voice-test.sh runs it on a computer).
 */
final class EndOfSpeech {
    /** The pause when Settings → Voice → Stops after a pause of is on Auto. */
    static final long PAUSE_MS = 1800;
    static final long NOTHING_SAID_MS = 8000;
    /** The setting on Off: no pause ends the listening, only the user does. */
    static final long OFF = -1;
    /** Off, and forgotten: this long with no new sound or words ends it all the same. */
    static final long OFF_IDLE_MS = 5 * 60_000;
    /**
     * Levels come every 40 ms; speech is this many loud ones in a row. One alone is a knock or a click (one was
     * measured 0.2 s into every recording on a Pixel 6a): counted as speech, it ended the listening a pause later
     * with nothing said (issue #118).
     */
    static final int SPEECH_FRAMES = 3;
    /** Levels this close together (about 7 dB) for this long are a noise around, not talking, which dips between words. */
    static final float STEADY = 0.18f;
    static final long STEADY_MS = 3000;
    private final long start, pauseMs;
    private final boolean off;
    private float floor = -1;
    private boolean spoke;
    private int loud;
    private long quietSince;
    /** When the user was last heard, by the level or by words. */
    private long heardAt;
    /** The levels since steadySince: all within STEADY of each other. */
    private float low, high;
    private long steadySince;

    /** Ends after this pause, the one chosen in Settings → Voice; 0 (Auto) is {@link #PAUSE_MS}, -1 is {@link #OFF}. */
    EndOfSpeech(long pauseMs) {
        this(pauseMs, System.currentTimeMillis());
    }

    EndOfSpeech(long pauseMs, long now) {
        off = pauseMs == OFF;
        this.pauseMs = pauseMs > 0 ? pauseMs : PAUSE_MS;
        start = now;
    }

    /** Whether the user has spoken at all yet (loud against the room's noise a moment). */
    boolean spoke() {
        return spoke;
    }

    /** New words came: they count as heard also where the level says nothing (a quiet voice). */
    void words(long now) {
        spoke = true;
        heardAt = now;
    }

    /**
     * On Off, whether it ends without the user: nothing said at all, or nothing new for long. Without a single level
     * (no sound to judge by) only the latter.
     */
    boolean forgotten(long now) {
        if (!off) return false;
        return spoke ? now - heardAt >= OFF_IDLE_MS : floor >= 0 ? now - start > NOTHING_SAID_MS : now - start >= OFF_IDLE_MS;
    }

    /** A level (0..1); true once the user has spoken and then paused. */
    boolean feed(float v) {
        return feed(v, System.currentTimeMillis());
    }

    boolean feed(float v, long now) {
        // the noise floor: follows quiet levels at once, louder ones only slowly
        floor = floor < 0 || v < floor ? v : floor + (v - floor) * 0.003f;
        low = Math.min(low, v);
        high = Math.max(high, v);
        if (steadySince == 0 || high - low > STEADY) {
            low = high = v;
            steadySince = now;
        }
        if (v > floor + 0.18f) {
            if (++loud >= SPEECH_FRAMES) words(now);
            quietSince = 0;
        } else {
            loud = 0;
            if (v < floor + 0.10f && quietSince == 0) quietSince = now;
        }
        if (off) return forgotten(now);
        if (spoke) return quietSince != 0 && now - quietSince > pauseMs;
        return now - start > NOTHING_SAID_MS;
    }

    /**
     * Only a noise is left: no new words since wordsAt, and as long a level as steady as no speech is. A noise that
     * began after the recording did (a fan, a car) is loud against the quiet before it until the floor has followed, 10
     * seconds and more, and feed() waits for it to stop (issue #118). Neither sign is enough alone: words may come late,
     * and a noise can hide the dips of the speech in it.
     */
    boolean noiseLeft(long wordsAt, long now) {
        if (off) return false;
        long wait = Math.max(pauseMs, STEADY_MS);
        return steadySince != 0 && now - steadySince >= wait && now - wordsAt >= wait;
    }
}
