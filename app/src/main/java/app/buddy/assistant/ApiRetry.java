package app.buddy.assistant;

/**
 * Claude Code's request failed and it tries again by itself after a wait (its system/api_retry event): what the chat's
 * line says meanwhile, and until when. Plain Java (no Android), so tools/apiretry-test.sh can check it on a computer.
 */
final class ApiRetry {
    /** The try to come, of how many. */
    final int attempt, of;
    /** Its own word for what failed and the server's number, as they come: "overloaded, 529". */
    final String why;
    /** When the next try starts. The answer may be coming from then on, so nothing says "trying again" any more. */
    final long until;
    /** What the chat's line says of it, in the user's language (ChatHub.tryingAgain). */
    volatile String line = "";
    /** What the line said before the first of the tries in a row (said): what it goes back to once this one starts. */
    String before = "";

    /** error: its word ("" when it gave none); status: the HTTP number, 0 when no server answered; now: the clock until is on. */
    ApiRetry(int attempt, int of, String error, int status, long waitMs, long now) {
        this.attempt = attempt;
        this.of = of;
        String word = error == null || error.isEmpty() ? status > 0 ? "" : "unknown" : error; // ("unknown" is its own word too)
        why = word + (status <= 0 ? "" : word.isEmpty() ? String.valueOf(status) : ", " + status);
        until = now + Math.max(0, waitMs);
    }

    /**
     * The chat says this one now (words), instead of status. last: the run's one before, or null: one that still stands
     * isn't what the agent was at, but what was said before it is.
     */
    void said(String words, String status, ApiRetry last) {
        before = last != null && last.stands(status) ? last.before : status;
        line = words;
    }

    /** Does the chat still say it? Not once the next try has started, or something else has gone on since. */
    boolean stands(String status) {
        return !line.isEmpty() && line.equals(status);
    }

    /**
     * Since when the chat waits for its model's answer (see WorkLine.waitingModel): the wait before a try isn't one.
     * since: the last sign of its agent; retry: its latest one in this run, or null.
     */
    static long waitingSince(long since, ApiRetry retry) {
        return retry == null ? since : Math.max(since, retry.until);
    }
}
