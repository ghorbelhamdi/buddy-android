package app.buddy.assistant;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Limits (Auto's limit recogniser, issue #32) on a computer, run by tools/limits-test.sh: every limit_* fixture's error
 * (what the helper makes of the agent's output, the .expected.jsonl) is a limit, every error_* fixture's is not, and
 * the times in texts and headers come out right. Plain Java, no JSON library: the fixtures' lines are read by hand.
 */
public final class LimitsTest {
    static int n, failed;

    public static void main(String[] args) throws Exception {
        File fixtures = new File(args.length > 0 ? args[0] : "linux/test/fixtures");
        File[] agents = fixtures.listFiles(File::isDirectory);
        if (agents == null) throw new IllegalStateException("no fixtures in " + fixtures);
        long now = 1_800_000_000_000L;
        int limits = 0;
        for (File dir : agents) {
            File[] files = dir.listFiles((d, name) -> name.endsWith(".expected.jsonl")
                    && (name.startsWith("limit_") || name.startsWith("error_")));
            if (files == null) continue;
            for (File f : files) {
                boolean limit = f.getName().startsWith("limit_");
                List<String> errors = errors(f);
                check(f + ": has an error", !errors.isEmpty());
                for (String e : errors) {
                    Limits.Limit l = Limits.of(dir.getName(), e, now);
                    check(f + ": " + (limit ? "a limit" : "not a limit") + ": " + clip(e), limit == (l != null));
                }
                if (limit) limits++;
            }
        }
        check("limit_* fixtures found", limits >= 3);

        // the time in Antigravity's sentence
        Limits.Limit agy = Limits.of("agy", "Antigravity: Individual quota reached. Please upgrade your subscription to "
                + "increase your limits. Resets in 166h45m35s.", now);
        check("agy timed", agy != null && agy.timed && agy.until == now + (166 * 3600 + 45 * 60 + 35) * 1000L);
        check("agy RESOURCE_EXHAUSTED without a time", isUntimed(Limits.of("agy", "Antigravity: 429 RESOURCE_EXHAUSTED", now)));
        // "Resets in" alone isn't a limit, nor is another agent's limit wording
        check("resets alone", Limits.of("agy", "Antigravity: something else. Resets in 2h.", now) == null);
        check("grok words from another agent", Limits.of("copilot", "Copilot: usage limit reached", now) == null);
        check("unknown agent", Limits.of("claude", "Claude Code: You've hit your usage limit", now) == null);
        // Mistral Vibe and Muse Code aren't Auto's agents: their texts are never taken for a limit
        check("vibe never", Limits.of("vibe", "Mistral Vibe failed: Error: 429 rate limit. Resets in 2h. Free tier", now) == null);
        check("muse never", Limits.of("muse", "Muse Code: quota reached, usage limit, free tier", now) == null);
        check("grok untimed", isUntimed(Limits.of("grok", "Grok: subscription:free-usage-exhausted", now)));
        check("opencode free tier", isUntimed(Limits.of("opencode", "OpenCode: Free tier limit", now)));
        check("opencode other", Limits.of("opencode", "OpenCode: Invalid model reference: x", now) == null);
        // the texts Auto missed before (research of 2026-12-03, from the agents' own code)
        check("opencode 2.3 free", isUntimed(Limits.of("opencode", "OpenCode: Free usage limit reached. Connect a provider or subscribe to OpenCode Go to keep going, or switch models.", now)));
        check("opencode go", isUntimed(Limits.of("opencode", "OpenCode: OpenCode Go weekly usage limit reached. Switch to a free model, or turn on Extra Usage", now)));
        check("opencode budget", isUntimed(Limits.of("opencode", "OpenCode: You've reached the spend limit for this model", now)));
        Limits.Limit cp = Limits.of("copilot", "Copilot: You've used all your Copilot Free chat requests for the month. Upgrade your plan to keep chatting.", now);
        check("copilot free monthly", cp != null && cp.timed && cp.until == Limits.nextMonth(now) && cp.until > now);
        check("copilot quota", isUntimed(Limits.of("copilot", "Copilot: quota exceeded: premium_interactions", now)));
        check("copilot model rate limit: busy", isBusy(Limits.of("copilot", "Copilot: rate limited on the current model. Would you like to switch", now)));
        check("grok weekly", isUntimed(Limits.of("grok", "Grok: You hit your weekly limit.", now)));
        check("grok plan", isUntimed(Limits.of("grok", "Grok: You've hit the rate limit for your plan", now)));
        check("grok cap", isUntimed(Limits.of("grok", "Grok: You've reached your spending cap", now)));
        check("next month", Limits.nextMonth(1_798_761_600_000L - 1) == 1_798_761_600_000L); // 2026-12-31T23:59:59.999 → 2027-01-01
        Limits.Limit busy = Limits.of("agy", "Antigravity: HTTP 503: No capacity available for model gemini-4-hydrogen-low on the server", now);
        check("agy no capacity: busy", isBusy(busy));
        // overloaded (2026-12-03: the message moves on, nothing marked), and what isn't
        check("opencode overloaded", isBusy(Limits.of("opencode", "OpenCode: Provider returned error: Overloaded", now)));
        check("opencode 529", isBusy(Limits.of("opencode", "OpenCode: AI_APICallError: status 529", now)));
        check("grok 503", isBusy(Limits.of("grok", "Grok: HTTP 503 Service Unavailable", now)));
        check("copilot (503)", isBusy(Limits.of("copilot", "Copilot: request failed (503)", now)));
        check("upstream", isBusy(Limits.of("opencode", "OpenCode: model is temporarily rate-limited upstream. Please retry shortly", now)));
        check("limit wins over busy", isUntimed(Limits.of("grok", "Grok: You hit your weekly limit. Try again later, servers are at capacity", now)));
        check("not an Auto agent", Limits.of("claude", "Claude: API Error: 529 overloaded_error", now) == null);
        check("a number is not a status", Limits.of("grok", "Grok: wrote 503 lines to /root/x.txt", now) == null);
        check("port is not a status", Limits.of("opencode", "OpenCode: connect ECONNREFUSED 127.0.0.1:5030", now) == null);
        check("empty", Limits.of("agy", "", now) == null && Limits.of("agy", null, now) == null);
        // a model that isn't available (issue #138): not a limit, but Auto moves on
        check("copilot model unavailable", Limits.unavailable("Copilot: Execution failed: Model \"gpt-5.1\" is not available."));
        check("opencode model reference", Limits.unavailable("OpenCode: Invalid model reference: no-such-model-xyz"));
        check("opencode model not found", Limits.unavailable("OpenCode: ProviderModelNotFoundError"));
        check("pi not supported", Limits.unavailable("Pi: 400: {\"message\":\"The requested model is not supported.\"}"));
        check("openrouter no endpoints", Limits.unavailable("OpenCode: No endpoints found for qwen/qwen3-coder:free."));
        check("no capacity isn't unavailable", !Limits.unavailable("Antigravity: HTTP 503: No capacity available for model x"));
        check("a limit isn't unavailable", !Limits.unavailable("OpenCode: Free usage limit reached."));
        check("mcp server isn't a model", !Limits.unavailable("MCP error: Model Context Protocol server 'phone' not found"));
        check("model file isn't a model", !Limits.unavailable("Error: model.json not found"));
        check("far apart isn't unavailable", !Limits.unavailable("Using model x for this task; the file you asked for was not found in the folder"));
        // a service whose server can't be reached (Relay's answer to the agent, with Android's reason): the model is there
        // and nothing is overloaded, so Auto has no reason to move on
        for (String why : new String[]{"OpenRouter can't be reached: Unable to resolve host \"openrouter.ai\": No address associated with hostname",
                "OpenRouter can't be reached: failed to connect to /192.0.2.7 (port 503) from /192.0.2.20 (port 40312) after 30000ms",
                "OpenRouter can't be reached: Connection refused"}) {
            check("not unavailable or overloaded: " + why, !Limits.unavailable(why) && !Limits.overloaded(why.toLowerCase(java.util.Locale.ROOT))
                    && !Limits.unavailable("OpenCode: " + why) && Limits.of("opencode", "OpenCode: " + why, now) == null);
        }
        check("words", Limits.resetsIn("resets in 2 hours 5 minutes") == (2 * 3600 + 5 * 60) * 1000L);
        check("days", Limits.resetsIn("Resets in 7 days") == 7 * 24 * 3600 * 1000L);

        // how much of a plan's window is used: always a fraction, over 1 once the limit is passed (issue #231)
        check("percent: a little used", Limits.percent(0.12) == 12 && Limits.percent(0.004) == 0);
        check("percent: rounded, not cut", Limits.percent(0.29) == 29 && Limits.percent(0.71) == 71 && Limits.percent(0.999) == 100);
        check("percent: the whole window", Limits.percent(1.0) == 100);
        check("percent: a limit that was passed", Limits.percent(1.05) == 105 && Limits.percent(2) == 200);

        // a service's 429: retry-after first, then the reset headers in their several forms
        java.util.Map<String, List<String>> h = new java.util.HashMap<>();
        h.put("Retry-After", one("120"));
        h.put("X-RateLimit-Reset", one(String.valueOf(now + 999_999)));
        check("retry-after seconds", Limits.relay(h, now).until == now + 120_000);
        h.remove("Retry-After");
        check("openrouter ms", Limits.relay(h, now).until == now + 999_999);
        h.put("X-RateLimit-Reset", one(String.valueOf(now / 1000 + 60)));
        check("epoch seconds", Limits.relay(h, now).until == now + 60_000);
        h.clear();
        h.put("x-ratelimit-reset-requests", one("2m59.56s"));
        h.put("x-ratelimit-reset-tokens", one("7.66s"));
        check("groq durations: the later", Limits.relay(h, now).until == now + 179_560);
        h.clear();
        h.put("retry-after", one("Wed, 21 Oct 2015 07:28:00 GMT"));
        check("http date in the past: no time", isUntimed(Limits.relay(h, now)));
        check("no headers", isUntimed(Limits.relay(new java.util.HashMap<>(), now)));

        // where a chat on Auto sends its next message (ticket 135): it stays with the agent that answered last
        java.util.Map<String, AutoPlan.Mark> marks = new java.util.HashMap<>();
        marks.put("agy", new AutoPlan.Mark(now - 2 * Limits.HOUR, now - 1, true)); // (was at its limit: free again)
        check("stays with its own, an earlier one free again", "copilot".equals(startOn(routes(), marks, "copilot", now)));
        check("empty own: from the top", "agy".equals(startOn(routes(), marks, "", now)));
        check("unknown own: from the top", "agy".equals(startOn(routes(), marks, "opencode:gone", now)));
        List<AutoPlan.Route> off = routes();
        off.get(1).on = false;
        check("own unticked: from the top", "agy".equals(startOn(off, marks, "copilot", now)));
        List<AutoPlan.Route> notReady = routes();
        notReady.set(1, route("copilot", false));
        check("own not ready: from the top", "agy".equals(startOn(notReady, marks, "copilot", now)));
        marks.put("copilot", new AutoPlan.Mark(now, now + 1, true));
        check("own at its limit: from the top", "agy".equals(startOn(routes(), marks, "copilot", now)));
        check("own back from its limit: stays", "copilot".equals(startOn(routes(), marks, "copilot", now + 1)));
        marks.put("agy", new AutoPlan.Mark(now, now + Limits.HOUR, false));
        check("own and the first at their limit: the next free one", "grok".equals(startOn(routes(), marks, "copilot", now)));
        marks.put("grok", new AutoPlan.Mark(now, now + Limits.HOUR, false));
        check("every one at its limit: none", startOn(routes(), marks, "copilot", now) == null);

        System.out.println("limits: " + n + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static AutoPlan.Route route(String key, boolean ready) {
        return new AutoPlan.Route(key, key, key, "", key, ready, false);
    }

    /** Three agents set up and ticked, in the user's order. */
    private static List<AutoPlan.Route> routes() {
        List<AutoPlan.Route> l = new ArrayList<>();
        for (String key : new String[]{"agy", "copilot", "grok"}) l.add(route(key, true));
        return l;
    }

    /** The key of the route a message goes to, or null. */
    private static String startOn(List<AutoPlan.Route> routes, java.util.Map<String, AutoPlan.Mark> marks, String own, long now) {
        AutoPlan.Route r = AutoPlan.start(routes, marks, own, now);
        return r == null ? null : r.key;
    }

    private static boolean isBusy(Limits.Limit l) {
        return l != null && l.busy && !l.timed;
    }

    private static boolean isUntimed(Limits.Limit l) {
        return l != null && !l.timed && !l.busy;
    }

    private static List<String> one(String v) {
        List<String> l = new ArrayList<>();
        l.add(v);
        return l;
    }

    static void check(String what, boolean ok) {
        n++;
        if (ok) return;
        failed++;
        System.out.println("FAIL " + what);
    }

    private static String clip(String s) {
        s = s.replace('\n', ' ');
        return s.length() > 80 ? s.substring(0, 79) + "…" : s;
    }

    /** The errors Buddy shows from a fixture's events: an error result's "result", a buddy_error's "text". */
    static List<String> errors(File f) throws Exception {
        List<String> out = new ArrayList<>();
        for (String line : new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).split("\n")) {
            if (line.contains("\"is_error\":true")) {
                String r = field(line, "result");
                if (r != null) out.add(r);
            } else if (line.contains("\"type\":\"buddy_error\"")) {
                String t = field(line, "text");
                if (t != null) out.add(t);
            }
        }
        return out;
    }

    /** A string field of a one-line JSON object (top level or not: the first with that name), unescaped. */
    static String field(String json, String name) {
        int i = json.indexOf("\"" + name + "\":\"");
        if (i < 0) return null;
        StringBuilder b = new StringBuilder();
        for (i += name.length() + 4; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '"') return b.toString();
            if (c != '\\') {
                b.append(c);
                continue;
            }
            char e = json.charAt(++i);
            switch (e) {
                case 'n': b.append('\n'); break;
                case 't': b.append('\t'); break;
                case 'r': b.append('\r'); break;
                case 'b': b.append('\b'); break;
                case 'f': b.append('\f'); break;
                case 'u': b.append((char) Integer.parseInt(json.substring(i + 1, i + 5), 16)); i += 4; break;
                default: b.append(e);
            }
        }
        return null;
    }
}
