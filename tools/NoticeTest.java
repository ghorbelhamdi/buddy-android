package app.buddy.assistant;

/** Run by tools/notice-test.sh. */
public final class NoticeTest {
    private static int checks, failed;

    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) {
            failed++;
            System.out.println("FAIL " + what);
        }
    }

    public static void main(String[] a) {
        long[] slept = {0};
        NoticeAnswer.Sleep sleep = ms -> slept[0] += ms;
        check("unlocked: at once", NoticeAnswer.unlocks(() -> false, 2000, sleep) && slept[0] == 0);
        check("unlocks after 700 ms", NoticeAnswer.unlocks(() -> slept[0] < 700, 2000, sleep) && slept[0] == 700);
        slept[0] = 0;
        check("stays locked: no", !NoticeAnswer.unlocks(() -> true, 2000, sleep));
        check("and it waited no longer", slept[0] == 2000);
        check("interrupted: no", !NoticeAnswer.unlocks(() -> true, 2000, ms -> {
            throw new InterruptedException();
        }));
        System.out.println("notice: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
