package app.buddy.assistant;

/** NextAgent on a computer, run by tools/nextagent-test.sh: what the model list shows while a picked agent waits. */
public final class NextAgentTest {
    static int n, failed;

    public static void main(String[] args) {
        NextAgent now = new NextAgent("claude", "opus", "high", "opus-1"), before = new NextAgent("codex", "gpt", "low", "gpt-1");
        is("nothing waits: what the chat has", NextAgent.of(now, null, "", null, null), "claude opus high opus-1");
        is("nor with an agent it came from", NextAgent.of(now, before, "", null, null), "claude opus high opus-1");
        is("another agent waits: its defaults, not the old one's model", NextAgent.of(now, null, "grok", null, null), "grok   ");
        is("and what was picked for it", NextAgent.of(now, null, "grok", "g4", "max"), "grok g4 max ");
        is("straight back to the agent it came from: its choices again", NextAgent.of(now, before, "codex", null, null), "codex gpt low gpt-1");
        is("a pick goes over them, Default too", NextAgent.of(now, before, "codex", "", null), "codex  low gpt-1");
        is("Auto as the effort too", NextAgent.of(now, before, "codex", null, ""), "codex gpt  gpt-1");
        is("a third agent has nothing of either", NextAgent.of(now, before, "pi", null, null), "pi   ");
        is("another model of the same agent waits (a team's leader)", NextAgent.of(now, null, "claude", "sonnet", null), "claude sonnet high opus-1");
        System.out.println(failed == 0 ? "NextAgentTest: all " + n + " checks passed" : "NextAgentTest: " + failed + " of " + n + " checks FAILED");
        if (failed > 0) System.exit(1);
    }

    static void is(String what, NextAgent a, String want) {
        n++;
        String got = a.agent + " " + a.model + " " + a.effort + " " + a.actual;
        if (got.equals(want)) return;
        failed++;
        System.out.println("FAIL: " + what + ": " + got + ", not " + want);
    }
}
