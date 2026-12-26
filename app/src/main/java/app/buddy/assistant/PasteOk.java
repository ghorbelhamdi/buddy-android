package app.buddy.assistant;

/**
 * May an agent tap an app's own Paste? That puts what the user last copied on the screen, where the agent can read it, so
 * it asks as reading the clipboard does (Approvals). Free is a text the agent put there itself a moment ago, and one
 * Paste after the user's yes: the card takes the app's little menu away, so the agent has to open it again.
 *
 * Who a time is for is ScreenCall.screenKey(). Times are in ms, by the clock that keeps counting (elapsedRealtime). Plain
 * Java: tools/owncopy-test.sh runs it.
 */
final class PasteOk {
    static final long VALID_MS = 2 * 60_000;

    private static String writer, allowed;
    private static long wroteAt, allowedAt;

    private PasteOk() {
    }

    /** This agent's own text is on the clipboard now, in the place of any other. */
    static synchronized void wrote(String who, long now) {
        writer = who;
        wroteAt = now;
    }

    /** The user said yes on a card. */
    static synchronized void allow(String who, long now) {
        allowed = who;
        allowedAt = now;
    }

    /** Needs this Paste no question? A yes is used up by it. */
    static synchronized boolean free(String who, long now) {
        if (who == null) return false;
        if (who.equals(writer) && now - wroteAt < VALID_MS) return true;
        if (!who.equals(allowed) || now - allowedAt >= VALID_MS) return false;
        allowed = null;
        return true;
    }

    /**
     * Is this button Android's Paste? words: what Android calls it in the languages an app may be in. Also one that goes on,
     * as "Paste as plain text" does.
     */
    static boolean named(String label, Iterable<String> words) {
        if (label == null) return false;
        String l = simple(label);
        if (l.isEmpty() || l.length() > 40) return false;
        for (String w : words) {
            String word = simple(w);
            if (!word.isEmpty() && (l.equals(word) || l.startsWith(word + " "))) return true;
        }
        return false;
    }

    private static String simple(String s) {
        return s.toLowerCase(java.util.Locale.ROOT).replaceAll("[\\s\\u00a0]+", " ").replaceAll("[.…]+$", "").trim();
    }
}
