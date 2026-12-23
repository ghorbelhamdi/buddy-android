package app.buddy.assistant;

/**
 * A chat's name from the model that was asked for one (Reviewer.title). It names a message that may quote anything, so
 * what comes back is only ever a short plain line. No Android here: tools/chatname-test.sh runs it.
 */
final class ChatName {
    /** Longer ones are cut to this, as a name from the first message is. */
    private static final int MAX = 40;

    private ChatName() {
    }

    /** The name in the model's answer, or null when that holds none: an error, a refusal, an answer to the message. */
    static String clean(String out) {
        if (out == null) return null;
        String t = "";
        for (String l : out.split("[\\r\\n\u2028\u2029]")) {
            t = l.replaceAll("[\\p{Cntrl}\u200b-\u200f\u202a-\u202e\u2066-\u2069\ufeff]", "").trim();
            if (!t.isEmpty()) break;
        }
        t = t.replaceAll("^(?i:title\\s*:)\\s*", "").replaceAll("^[\"'“”«»„‘’「『*#_` ]+|[\"'“”«»‘’」』*_` .。]+$", "").replaceAll("\\s+", " ");
        if (t.isEmpty() || t.length() > 60 || t.startsWith("{") || t.startsWith("<")
                || t.matches("(?i)(api )?error\\b.*|.*\\blimit reached\\b.*|not logged in\\b.*|invalid api key\\b.*")) return null;
        if (t.length() <= MAX) return t;
        int cut = MAX - 1;
        if (Character.isHighSurrogate(t.charAt(cut - 1))) cut--; // (never half an emoji)
        return t.substring(0, cut).trim() + "…";
    }
}
