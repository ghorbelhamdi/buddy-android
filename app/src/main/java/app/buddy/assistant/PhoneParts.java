package app.buddy.assistant;

/**
 * One listening over several runs of the phone's recognizer, which ends by itself on a pause ("Stops after a pause of"
 * on Off, Voice.overPauses): the words of all runs, and what comes after each. Plain Java (tools/voice-test.sh runs it).
 */
final class PhoneParts {
    /** What comes after a run. */
    enum Next {
        /** The recognizer starts again: the user goes on. */
        AGAIN,
        /** All was said: the words go out. */
        SEND,
        /** The recognizer failed: the words stay, but nobody said that they are all. */
        DRAFT,
        /** Nothing was heard at all. */
        NOTHING
    }

    private final MicRules.Retries retries = new MicRules.Retries();
    private String heard = "", partial = "";
    private long runAt;

    void begin(long now) {
        runAt = now;
    }

    /** The words of the run going on, as they come; returns all so far. */
    String partial(String text) {
        partial = text == null ? "" : text.trim();
        return all();
    }

    String all() {
        return HeardWords.join(heard, partial);
    }

    /** A run ended with these words. goesOn: the user hasn't ended the listening. */
    Next words(String text, boolean goesOn) {
        partial(text);
        keep();
        retries.reset();
        return goesOn ? Next.AGAIN : Next.SEND;
    }

    /** A run ended without a result; silent: nothing was heard in it, else it failed. */
    Next none(boolean silent, boolean goesOn, long now) {
        keep(); // (what it showed before it failed was heard)
        if (heard.isEmpty()) return Next.NOTHING;
        if (goesOn && retries.again(silent, now - runAt)) return Next.AGAIN;
        return silent && !goesOn ? Next.SEND : Next.DRAFT;
    }

    private void keep() {
        heard = all();
        partial = "";
    }
}
