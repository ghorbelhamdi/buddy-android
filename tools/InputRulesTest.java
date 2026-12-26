package app.buddy.assistant;

/** What comes in from outside: files another app shares, text pasted in the Terminal, a typed npm registry. */
public class InputRulesTest {
    private static int failed, n;

    private static void check(String what, Object got, Object want) {
        n++;
        if (String.valueOf(got).equals(String.valueOf(want))) return;
        failed++;
        System.out.println("FAIL " + what + ": got " + got + ", want " + want);
    }

    public static void main(String[] a) {
        String us = "app.buddy.assistant";
        check("a photo", Rules.theirs("content", "media", us), true);
        check("another app's files", Rules.theirs("content", "com.example.files", us), true);
        check("one of another user's", Rules.theirs("content", "10@media", us), true);
        check("Buddy Code's, for Buddy", Rules.theirs("content", "app.buddy.code.files", us), true);
        check("Buddy's own", Rules.theirs("content", us + ".files", us), false);
        check("the same with a user", Rules.theirs("content", "0@" + us + ".files", us), false);
        check("a path", Rules.theirs("file", null, us), false);
        check("a web address", Rules.theirs("https", "example.org", us), false);
        check("nothing", Rules.theirs(null, null, us), false);

        String esc = "\033", end = esc + "[201~";
        check("two lines", Rules.pasted("a\tb\r\nc\n", false), "a\tb\rc\r");
        check("in brackets", Rules.pasted("a b", true), esc + "[200~a b" + end);
        check("the end mark isn't the text's", Rules.pasted("a" + end + "b", true), esc + "[200~a[201~b" + end);
        check("nor put together from two", Rules.pasted(esc + "[20" + end + "1~b", true), esc + "[200~[20[201~1~b" + end);
        check("nor in one character", Rules.pasted("a\u009b201~b\u0003", true), esc + "[200~a201~b" + end);
        check("without brackets too", Rules.pasted("a" + esc + "[Ab\u0004\u007f", false), "a[Ab");
        check("other scripts stay", Rules.pasted("é 你好 \uD83D\uDE00", false), "é 你好 \uD83D\uDE00");

        check("https", Rules.npm(" https://npm.example.org/repo/ "), "https://npm.example.org/repo/");
        check("http", Rules.npm("http://npm.example.org"), null);
        check("none", Rules.npm(" "), "");
        check("no address", Rules.npm("npm.example.org"), null);
        check("Alpine's may be http", Rules.address("http://alpine.example.org/alpine/"), "http://alpine.example.org/alpine");
        System.out.println(n + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
