package app.buddy.assistant;

/** Run by tools/retry-test.sh. */
public final class RetryTest {
    private static int checks, failed;

    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) {
            failed++;
            System.out.println("FAIL " + what);
        }
    }

    public static void main(String[] a) {
        DebugRetry r = new DebugRetry();
        String one = "2e:78:95:00:00:01", two = "2e:78:95:00:00:02", channel = "f5180";
        check("a new access point is tried", r.may(one, true, 0));
        r.refused(one, 0);
        check("one that refused isn't", !r.may(one, true, 1000));
        check("not even much later", !r.may(one, true, 100 * DebugRetry.UNSURE_MS));
        check("the mesh's next one is", r.may(two, true, 1000));
        check("and the first still isn't after it", !r.may(one, true, 2000));
        r.allowed(one);
        check("allowed by the user: tried", r.may(one, true, 3000));
        r.refused(channel, 0);
        check("only the channel known: not at once", !r.may(channel, false, 1000));
        check("but after a while", r.may(channel, false, DebugRetry.UNSURE_MS));
        r.refused(two, 0);
        r.forget();
        check("the user's switch: tried everywhere", r.may(two, true, 1) && r.may(channel, false, 1));
        System.out.println("retry: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
