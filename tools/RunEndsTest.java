package app.buddy.assistant;

/** The checks of tools/runends-test.sh: what still comes of a run that is over doesn't end the next one. */
public final class RunEndsTest {
    private static int checks, failed;

    private static void check(String what, boolean got, boolean want) {
        checks++;
        if (got != want) {
            failed++;
            System.out.println("FAIL " + what + ": got " + got + ", expected " + want);
        }
    }

    public static void main(String[] args) {
        RunEnds e = new RunEnds();
        check("the run's own end", e.late("buddy_done", "a", "a"), false);
        e.over("a");
        check("nothing new began", e.late("buddy_stopped", "a", "a"), false);
        check("the stop's word after the next run began", e.late("buddy_stopped", "a", "b"), true);
        check("its error", e.late("buddy_error", "a", "b"), true);
        check("its words are shown", e.late("assistant", "a", "b"), false);
        check("not said whose it is", e.late("buddy_done", "", "b"), false);
        check("the next run's own", e.late("buddy_done", "b", "b"), false);
        check("a run from before Buddy started again", e.late("buddy_done", "z", "b"), false);

        // given up after Stop, but at work still: the next message is refused, and it is the chat's run again
        check("not over yet", e.saidDone("a"), false);
        check("its end while the refused one was the latest", e.late("buddy_done", "a", "b"), true);
        check("then it has said so", e.saidDone("a"), true);
        check("not another", e.saidDone("b"), false);
        check("not known which", e.saidDone(""), false);
        check("its end once it is the latest again", e.late("buddy_done", "a", "a"), false);

        e.over("");
        check("no tag", e.late("buddy_done", "", "b"), false);
        for (int i = 0; i < RunEnds.KEPT; i++) e.over("n" + i);
        check("the oldest is forgotten", e.late("buddy_stopped", "a", "b"), false);
        check("the others aren't", e.late("buddy_stopped", "n0", "b"), true);

        System.out.println(checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
