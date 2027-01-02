package app.buddy.assistant;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** tools/dream-test.sh */
public final class DreamTest {
    private static int checks, failed;

    private static void check(String what, Object got, Object want) {
        checks++;
        if (String.valueOf(want).equals(String.valueOf(got))) return;
        failed++;
        System.out.println("FAILED " + what + "\n  got  " + got + "\n  want " + want);
    }

    public static void main(String[] a) throws Exception {
        check("words", DreamWork.words(" I moved\n to  Lyon "), "I moved to Lyon");
        check("a secret's line is left out", DreamWork.words("I like tea\nmy password is x"), "I like tea");
        check("not asked", DreamWork.words("ok") + DreamWork.words("/memory list") + DreamWork.words("my password is x") + DreamWork.words(null), "");
        check("five signs can't be a fact, six can", DreamWork.words("猫が好きだ") + DreamWork.words("私は猫が好き"), "私は猫が好き");
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 700; i++) big.append(i % 7 == 0 ? ' ' : 'x');
        check("a pasted page isn't asked about", DreamWork.words(big.toString()), "");
        // an answer
        for (String s : new String[]{"KEEP", " keep.", "**KEEP**", "KEEP: it names a pet"}) check("keep " + s, DreamWork.keep(s), true);
        for (String s : new String[]{"SKIP", "", "I would KEEP it", "No"}) check("skip " + s, DreamWork.keep(s), false);
        for (String s : new String[]{"KEEP", "skip.", "**SKIP**"}) check("answered " + s, DreamWork.answered(s), true);
        for (String s : new String[]{"", "No", "I would KEEP it", "<think>"}) check("not answered " + s, DreamWork.answered(s), false);
        // the notes
        String note = DreamWork.added("", Arrays.asList("The user lives in Lyon."), "2026-01-02");
        check("a note", note, "- 2026-01-02: The user lives in Lyon.\n");
        check("added after no newline", DreamWork.added("x", Arrays.asList("y"), "2026-01-02"), "x\n- 2026-01-02: y\n");
        check("only what is new", DreamWork.fresh(Arrays.asList("the user lives in Lyon", "The user likes tea.", "The user likes tea"), Arrays.asList(note)), "[The user likes tea.]");
        check("known with any date", DreamWork.fresh(Arrays.asList("y"), Arrays.asList(DreamWork.added("", Arrays.asList("y"), "by 2026-01-02"))), "[]");
        check("files", DreamWork.file(1) + DreamWork.file(2), "from-chats.mdfrom-chats-2.md");
        String line = "- from-chats.md: what the user wrote about themselves in earlier chats, in their words, picked out at night (a few may be texts they worked on). Read it when knowing the user helps.";
        check("listed in none", DreamWork.listed("", "from-chats.md"), "## Topics\n" + line + "\n");
        String main = DreamWork.listed("# Memory\n- Name: Ana\n\n## Topics\n- work.md: work\n\n## Other\nkeep\n", "from-chats.md");
        check("listed under topics", main, "# Memory\n- Name: Ana\n\n## Topics\n- work.md: work\n" + line + "\n\n## Other\nkeep\n");
        check("listed once", DreamWork.listed(main, "from-chats.md"), main);
        check("the second file too", DreamWork.listed(main, "from-chats-2.md").contains("- from-chats-2.md: "), true);
        List<Integer> night = new ArrayList<>();
        for (int h = 0; h < 24; h++) if (DreamWork.night(h)) night.add(h);
        check("night", night, "[0, 1, 2, 3, 4, 5, 6, 22, 23]");
        System.out.println(checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
