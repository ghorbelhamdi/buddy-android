package app.buddy.assistant;

/** When a paste that did nothing is tried again. */
public final class PasteAgainTest {
    private static int checks, failed;

    private static void check(String what, boolean got, boolean want) {
        checks++;
        if (got == want) return;
        failed++;
        System.out.println("FAIL " + what + ": " + got);
    }

    public static void main(String[] a) {
        String empty = PasteAgain.holds(true, false, ""), hint = PasteAgain.holds(true, true, "Write a mail"),
                unread = PasteAgain.holds(false, false, ""), silent = PasteAgain.holds(true, false, null);
        check("an empty field that stayed empty", PasteAgain.may(empty, empty, 300, 40), true);
        check("one that shows its hint", PasteAgain.may(hint, hint, 300, 40), true);
        for (String before : new String[]{empty, hint, unread, silent, "old"}) {
            check("it holds the text", PasteAgain.may(before, "text", 300, 40), false);
            check("it holds something else", PasteAgain.may(before, "x", 300, 40), false);
            check("a line break only", PasteAgain.may(before, "\n", 300, 40), false);
            check("it can't be read", PasteAgain.may(before, unread, 300, 40), false);
            check("it doesn't say", PasteAgain.may(before, silent, 300, 40), false);
        }
        check("it held a text that went: the paste did something", PasteAgain.may("old", empty, 300, 40), false);
        check("not known what it held", PasteAgain.may(silent, empty, 300, 40), false);
        check("not read before", PasteAgain.may(unread, empty, 300, 40), false);
        check("an editor's hidden field, thin", PasteAgain.may(empty, empty, 1, 40), false);
        check("an editor's hidden field, flat", PasteAgain.may(empty, empty, 300, 1), false);
        System.out.println("paste again: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
