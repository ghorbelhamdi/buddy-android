package app.buddy.assistant;

/** RunKind on a computer, run by tools/run-kind-test.sh: which runs are a rule's or Check again's, also after a restart. */
public final class RunKindTest {
    static int n, failed;

    public static void main(String[] args) {
        String rule = RunKind.of(new String[]{"ask", "c1", "codex", "rule", "text"}, true);
        String check = RunKind.of(new String[]{"ask", "c1", "codex", "rule", "text"}, false);
        String own = RunKind.of(new String[]{"ask", "c1", "codex", "1", "text"}, false);
        check("a rule's run", RunKind.RULE.equals(rule) && RunKind.others(rule));
        check("Check again is no rule's run, but reads others' messages", RunKind.CHECK.equals(check) && RunKind.others(check));
        check("the user's own message", RunKind.OWN.equals(own) && !RunKind.others(own));
        check("  also when it is the word rule", RunKind.OWN.equals(RunKind.of(new String[]{"ask", "c1", "codex", "0", "rule"}, false)));
        check("another command of the helper's", RunKind.OWN.equals(RunKind.of(new String[]{"stop", "c1", "tag", "rule"}, false)));
        for (String kind : new String[]{rule, check, own}) {
            String saved = RunKind.save("c1", 1234567890123L, kind);
            check("“" + kind + "” over a restart", "c1".equals(RunKind.chat(saved)) && RunKind.at(saved) == 1234567890123L
                    && kind.equals(RunKind.kind(saved)));
        }
        check("saved by an earlier Buddy", "c1".equals(RunKind.chat("c1|5")) && RunKind.at("c1|5") == 5 && RunKind.OWN.equals(RunKind.kind("c1|5")));
        check("unreadable: as old as can be, so it is dropped", RunKind.at("c1") == 0 && RunKind.at("c1|x") == 0);
        System.out.println(n + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static void check(String what, boolean ok) {
        n++;
        if (ok) return;
        failed++;
        System.out.println("FAIL " + what);
    }
}
