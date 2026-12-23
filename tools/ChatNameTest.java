package app.buddy.assistant;

/** What becomes a chat's name and what doesn't, see tools/chatname-test.sh. */
final class ChatNameTest {
    private static int checks, failed;

    private static void is(String in, String want) {
        checks++;
        String got = ChatName.clean(in);
        if (want == null ? got == null : want.equals(got)) return;
        failed++;
        System.out.println("FAIL " + in + ": got " + got + ", want " + want);
    }

    public static void main(String[] a) {
        is("Pacman game for Android", "Pacman game for Android");
        is("\"Trip to Rome in May.\"\n", "Trip to Rome in May");
        is("**Zugticket nach Kiel**", "Zugticket nach Kiel");
        is("Title: Weekly shopping list", "Weekly shopping list");
        is("\n\n  Réserver un   vol \nMore words", "Réserver un vol");
        is("「東京の天気」", "東京の天気");
        is("What's on TV tonight?", "What's on TV tonight?");
        is("Pay\u202etnuocca\u2069 now", "Paytnuocca now");
        is("Comparing three phones for my mother's birthday", "Comparing three phones for my mother's…");
        is("", null);
        is(null, null);
        is("\"\"", null);
        is("I'm sorry, but I can't open that app for you; let me know what else I can do.", null);
        is("{\"error\": \"x\"}", null);
        is("API Error: 529 overloaded", null);
        is("Claude usage limit reached", null);
        is("Not logged in · Please run /login", null);
        is("012345678901234567890123456789012345678\ud83d\ude00\ud83d\ude00", "012345678901234567890123456789012345678…");
        System.out.println("chat names: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
