package app.buddy.assistant;

/**
 * The name the user gave the assistant, as typed, sent by the web page or read from a backup. It goes into the agents'
 * instructions, so only what names are written with is kept. No Android here: tools/assistant-name-test.sh runs it.
 */
final class AssistantName {
    /** Longer ones are cut to this many characters. */
    static final int MAX = 24;

    private AssistantName() {
    }

    /** The name on one line, or "" when that leaves none or the one it has anyway. */
    static String clean(String in) {
        if (in == null) return "";
        String t = java.text.Normalizer.normalize(in, java.text.Normalizer.Form.NFC).replaceAll("[\\s\\p{Z}]+", " ")
                .replaceAll("[^\\p{L}\\p{M}\\p{Nd} '’.\u200c\u200d-]", "");
        // (the two joiners, which Persian and Hindi names are written with, only within a word: elsewhere nobody sees them)
        t = t.replaceAll("(?<![\\p{L}\\p{M}])[\u200c\u200d]|[\u200c\u200d](?!\\p{L})", "").replaceAll(" +", " ").trim();
        if (t.codePointCount(0, t.length()) > MAX) t = t.substring(0, t.offsetByCodePoints(0, MAX)).replaceAll("[ \u200c\u200d]+$", "");
        return t.equalsIgnoreCase("Buddy") || !t.matches(".*\\p{L}.*") ? "" : t;
    }
}
