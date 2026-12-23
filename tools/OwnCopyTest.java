package app.buddy.assistant;

/** Checks OwnCopy on a computer: tools/owncopy-test.sh. */
public class OwnCopyTest {
    static int bad, n;

    static void is(String what, boolean got, boolean want) {
        n++;
        if (got == want) return;
        bad++;
        System.out.println("FAIL " + what + ": got " + got);
    }

    static boolean own(String chat, long copiedAt, boolean secret) {
        OwnCopy.Tap t = OwnCopy.take(chat);
        return t != null && t.made(copiedAt, secret);
    }

    public static void main(String[] a) {
        is("no tap at all", own("A", 1000, false), false);
        OwnCopy.tapping("A", "shop", true, 1000);
        is("copied by the tap", own("A", 1300, false), true);
        is("counts for one read", own("A", 1300, false), false);
        OwnCopy.tapping("A", "shop", true, 1000);
        is("copied before the tap", own("A", 999, false), false);
        OwnCopy.tapping("A", "shop", true, 1000);
        is("copied long after the tap", own("A", 1000 + OwnCopy.AFTER_MS + 1, false), false);
        OwnCopy.tapping("A", "shop", true, 1000);
        is("time unknown", own("A", 0, false), false);
        OwnCopy.tapping("A", "shop", true, 1000);
        is("a password", own("A", 1300, true), false);
        OwnCopy.tapping("A", "bank", false, 1000);
        is("an app that asks", own("A", 1300, false), false);
        OwnCopy.tapping("A", "shop", true, 1000);
        OwnCopy.tapping("A", "bank", false, 5000);
        is("only the last tap counts", own("A", 1300, false), false);
        OwnCopy.tapping("A", "shop", true, 1000);
        is("another chat's tap", own("B", 1300, false), false);
        OwnCopy.tapping("A", "shop", true, 1000);
        OwnCopy.tapping("A", "com.android.intentresolver", false, 5000);
        is("Copy in the share sheet of a trusted app", own("A", 5200, false), true);
        OwnCopy.tapping("A", "bank", false, 1000);
        OwnCopy.tapping("A", "com.android.intentresolver", false, 5000);
        is("Copy in the share sheet of an app that asks", own("A", 5200, false), false);
        OwnCopy.tapping(null, "shop", true, 1000);
        is("no chat", own(null, 1300, false), false);
        System.out.println(n + " checks, " + bad + " failed");
        if (bad > 0) System.exit(1);
    }
}
