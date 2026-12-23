package app.buddy.assistant;

/**
 * Whether text pasted into a web page's field that took nothing may be pasted once more: an editor that had just been
 * opened (the reply box of a mail app) let the first paste go by. Only when nothing at all came of it, so nothing is
 * typed twice. Plain rules, without Android: tools/pasteagain-test.sh runs them.
 */
final class PasteAgain {
    /**
     * The least size of a field that shows its own text (dp). Some editors take the text in a field as good as
     * invisible and draw it elsewhere: that field reads empty after every paste.
     */
    static final int WIDE_DP = 48, HIGH_DP = 14;

    private PasteAgain() {
    }

    /** What a field says it holds: "" while it only shows its hint, null when it doesn't say. */
    static String holds(boolean read, boolean hint, CharSequence text) {
        return !read ? null : hint ? "" : text == null ? null : text.toString();
    }

    /** before, now: what the field held before the paste and holds after it (holds); its size on the screen, in dp. */
    static boolean may(String before, String now, float wideDp, float highDp) {
        return before != null && before.isEmpty() && now != null && now.isEmpty() && wideDp >= WIDE_DP && highDp >= HIGH_DP;
    }
}
