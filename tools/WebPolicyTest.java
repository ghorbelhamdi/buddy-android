package app.buddy.assistant;

public class WebPolicyTest {
    public static void main(String[] args) {
        for (String[] choices : new String[][]{{"smart","hard","trust"}, {"strict","","routine"}, {"ask","countdown","now"}}) {
            for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) {
                if (WebPolicy.weaker(choices[i], choices[j], choices[0], choices[1], choices[2]) != (j > i))
                    throw new AssertionError(choices[i] + " to " + choices[j]);
            }
        }
        for (String h : new String[]{"100.64.0.7:8765", "my-phone:8765", "My-Phone:8765", "my-phone.tail1234.ts.net:8765"})
            check(WebPolicy.phoneHost(h, "100.64.0.7", 8765));
        for (String h : new String[]{null, "", "100.64.0.7", "100.64.0.7:80", "100.64.0.8:8765", "example.com:8765", "ts.net.example.com:8765",
                "xts.net:8765", "127.0.0.1:8765", "1681915911:8765", "a/b.ts.net:8765"})
            check(!WebPolicy.phoneHost(h, "100.64.0.7", 8765));
        check(WebPolicy.weaker("unknown", "trust", "smart", "hard", "trust"));
        check(WebPolicy.rule("ask", "now", 30, 30, 20, 20));
        check(WebPolicy.rule("countdown", "countdown", 30, 10, 20, 20));
        check(!WebPolicy.rule("now", "ask", 30, 10, 0, 5));
        check(!WebPolicy.rule("countdown", "countdown", 10, 30, 50, 20));
        check(WebPolicy.rule("ask", "ask", 30, 30, 50, 0));
        check(WebPolicy.rule("ask", "ask", 30, 30, 5, 20));
        check(WebPolicy.pageStart(0, 300, i -> true) == 0);
        check(WebPolicy.pageStart(300, 300, i -> i == 10) == 0);
        check(WebPolicy.pageStart(400, 300, i -> i == 100) == 100);
        check(WebPolicy.pageStart(400, 300, i -> i == 80 || i == 115 || i == 120) == 115);
        check(WebPolicy.pageStart(401, 300, i -> i == 0) == 101);
        check(WebPolicy.pageStart(401, 300, i -> i == 400) == 400);
        int[] both = {540, 990}, morning = {540};
        check(!WebPolicy.moreTimes(127, both, 62, morning));
        check(WebPolicy.moreTimes(62, both, 127, morning));
        check(WebPolicy.moreTimes(127, morning, 62, both));
        check(!WebPolicy.moreTimes(127, both, 127, new int[]{990, 540}));
        for (String p : new String[]{"/root/.buddy/work/.claude", "/root/.buddy/work/app/.claude/settings.json", "/root/.buddy/work/a/.mcp.json",
                "/root/.buddy/work/opencode.json", "/root/.buddy/work/x/.agents/hooks.json"}) check(WebPolicy.agentSetting(p));
        for (String p : new String[]{"/root/.buddy/work/app", "/root/.buddy/work/app/CLAUDE.md", "/root/.buddy/work/.github/x.yml",
                "/root/.buddy/work/claude/settings.json", "/root/.buddy/sessions/c/incoming/a.txt"}) check(!WebPolicy.agentSetting(p));
        System.out.println("Web policy passed");
    }

    private static void check(boolean yes) {
        if (!yes) throw new AssertionError();
    }
}
