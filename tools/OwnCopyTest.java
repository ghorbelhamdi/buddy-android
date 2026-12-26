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

        long now = 1000, late = now + PasteOk.VALID_MS;
        is("Paste asks at first", PasteOk.free("A", now), false);
        PasteOk.wrote("A", now);
        is("the agent's own text", PasteOk.free("A", now + 1) && PasteOk.free("A", late - 1), true);
        is("another agent's text", PasteOk.free("B", now + 1), false);
        is("its own a while ago", PasteOk.free("A", late), false);
        PasteOk.wrote("B", now);
        is("another agent wrote since", PasteOk.free("A", now + 1), false);
        PasteOk.allow("A", now);
        is("not another agent's yes", PasteOk.free("C", now + 1), false);
        is("one Paste after the user's yes", PasteOk.free("A", now + 1), true);
        is("and no second", PasteOk.free("A", now + 2), false);
        PasteOk.allow("A", now);
        is("a yes from a while ago", PasteOk.free("A", late), false);
        PasteOk.wrote(null, now);
        is("nobody", PasteOk.free(null, now), false);
        java.util.List<String> words = java.util.Arrays.asList("Paste", "Coller", "लगाउने", "粘贴", "以纯文本形式粘贴");
        for (String s : new String[]{"Paste", " PASTE ", "Paste as plain text", "coller", "लगाउने", "粘贴", "以纯文本形式粘贴", "Paste…"}) is(s, PasteOk.named(s, words), true);
        for (String s : new String[]{"Pasteboard", "Copy", "", "Copy and paste", "Paste is what the whole long message in this row begins with"}) is(s, PasteOk.named(s, words), false);
        is("no label", PasteOk.named(null, words), false);
        System.out.println(n + " checks, " + bad + " failed");
        if (bad > 0) System.exit(1);
    }
}
