package app.buddy.assistant;

/** What a chat's line says while Claude Code waits to try a failed request again (ApiRetry), run by tools/apiretry-test.sh. */
public final class ApiRetryTest {
    static int checks;

    static void ok(boolean b, String what) {
        checks++;
        if (!b) throw new AssertionError(what);
    }

    static String why(String error, int status) {
        return new ApiRetry(1, 10, error, status, 500, 0).why;
    }

    public static void main(String[] a) {
        ok("overloaded, 529".equals(why("overloaded", 529)), "its word and the number");
        ok("rate_limit, 429".equals(why("rate_limit", 429)), "its word as it comes");
        ok("server_error".equals(why("server_error", 0)), "no server answered: no number");
        ok("503".equals(why("", 503)) && "503".equals(why(null, 503)), "a number alone");
        ok("unknown".equals(why("", 0)) && "unknown".equals(why("unknown", 0)), "neither");

        ApiRetry r = new ApiRetry(2, 10, "overloaded", 529, 38_000, 100_000);
        ok(r.attempt == 2 && r.of == 10, "which try");
        ok(r.until == 138_000, "the line stands until the next try starts");
        ok(new ApiRetry(1, 10, "overloaded", 529, 0, 100_000).until == 100_000
                && new ApiRetry(1, 10, "overloaded", 529, -5, 100_000).until == 100_000, "no wait: over at once");

        // the card of a run that searched the web says it only as long as the chat's line does
        ok(!r.stands("") && !r.stands("Thinking…"), "not said yet");
        r.line = "Trying again (2 of 10): overloaded, 529";
        ok(r.stands("Trying again (2 of 10): overloaded, 529"), "said until the next try");
        ok(!r.stands("Thinking…") && !r.stands(null), "the try has started, or something else goes on");

        // once the next try starts the line is what it was before the first one, however many follow each other
        String work = "Compacting the conversation…";
        ApiRetry first = new ApiRetry(1, 10, "overloaded", 529, 500, 0), second = new ApiRetry(2, 10, "overloaded", 529, 500, 400),
                third = new ApiRetry(3, 10, "overloaded", 529, 500, 2_000), later = new ApiRetry(1, 10, "overloaded", 529, 500, 9_000);
        first.said("Trying again (1 of 10)", work, null);
        ok(first.line.equals("Trying again (1 of 10)") && first.before.equals(work), "what it said");
        second.said("Trying again (2 of 10)", first.line, first);
        ok(second.before.equals(work), "the first one's line still stood");
        third.said("Trying again (3 of 10)", second.before, second);
        ok(third.before.equals(work), "the second try had started");
        later.said("Trying again (1 of 10)", "Thinking…", third);
        ok(later.before.equals("Thinking…"), "it went on meanwhile, then another request failed");

        // the event came at 100 s: in the 38 s before the next try nothing waits for an answer, however long that is;
        // from then on the wait counts, and an event that comes later counts instead
        ok(ApiRetry.waitingSince(100_000, r) == 138_000, "the wait before a try isn't one for an answer");
        ok(ApiRetry.waitingSince(150_000, r) == 150_000, "an event after it");
        ok(ApiRetry.waitingSince(100_000, null) == 100_000, "no retry in this run");
        System.out.println("ApiRetry: " + checks + " checks ok");
    }
}
