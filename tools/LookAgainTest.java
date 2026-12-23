package app.buddy.assistant;

/** When the look before a touch is done once more. */
public final class LookAgainTest {
    private static int checks, failed;

    private static void check(String what, boolean got, boolean want) {
        checks++;
        if (got == want) return;
        failed++;
        System.out.println("FAIL " + what + ": " + got);
    }

    public static void main(String[] a) throws Exception {
        LookAgain l = LookAgain.start(1000);
        check("the first look couldn't read it", l.may(1010), true);
        l.begins(1410);
        check("nor could the second", l.may(1420), false);
        check("and it stays at two", l.may(1430), false);

        check("just short of a busy app", LookAgain.start(1000).may(5499), true);
        check("a busy app", LookAgain.start(1000).may(5500), false);
        check("a very busy app", LookAgain.start(1000).may(11000), false);

        l = LookAgain.start(0);
        check("nothing done yet", l.hasActed(), false);
        LookAgain.acted();
        check("a question was put", l.hasActed(), true);
        check("no look from the start after a question", l.may(10), false);
        LookAgain after = new LookAgain(60_000); // the look after a card, however long the user took
        check("the look after the card has a second one of its own", after.may(60_010), true);
        after.begins(60_410);
        check("one, too", after.may(60_420), false);
        check("which doesn't bring back the first", l.may(60_430), false);

        l = LookAgain.start(0);
        check("the second look is asked for", l.may(10), true);
        l.begins(410);
        LookAgain.acted();
        check("a question in the second look", l.hasActed(), true);

        LookAgain typed = LookAgain.start(0);
        LookAgain.acted();
        LookAgain enter = LookAgain.start(500); // the look before Enter, after the text was typed
        check("typing doesn't count for Enter", enter.may(510), true);
        check("typing isn't done again", typed.may(510), false);
        LookAgain.acted();
        check("Enter's own question counts for it", enter.hasActed(), true);

        LookAgain mine = LookAgain.start(0);
        Thread other = new Thread(() -> {
            LookAgain.acted(); // (a thread without a look: nothing to mark)
            LookAgain.start(0);
            LookAgain.acted();
        });
        other.start();
        other.join();
        check("another call's question", mine.hasActed(), false);
        System.out.println("look again: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
