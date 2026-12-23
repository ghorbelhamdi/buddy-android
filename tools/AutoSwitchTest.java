package app.buddy.assistant;

import com.sun.net.httpserver.HttpServer;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Auto's switch (issue #32) against two stub services on this computer, run by tools/limits-test.sh, so no agent's
 * quota is spent: the first answers 429 (with retry-after), the second "ok". A message goes to the first, its error
 * stays word for word, a note follows, the same message goes to the second without a second user bubble, and the first
 * is marked until the time its headers gave. Then both at their limit: a wait for the first one back; and each route at
 * most once per message. The chat here is a list of lines, kept as ChatHub keeps a chat's bubbles.
 */
public final class AutoSwitchTest {
    private static final AtomicInteger hitsA = new AtomicInteger(), hitsB = new AtomicInteger();
    private static volatile boolean bLimited;

    public static void main(String[] args) throws Exception {
        HttpServer a = stub(hitsA, true), b = stub(hitsB, false);
        try {
            run(a.getAddress().getPort(), b.getAddress().getPort());
        } finally {
            a.stop(0);
            b.stop(0);
        }
        System.out.println("auto switch: " + LimitsTest.n + " checks, " + LimitsTest.failed + " failed");
        if (LimitsTest.failed > 0) System.exit(1);
    }

    private static HttpServer stub(AtomicInteger hits, boolean limited) throws Exception {
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        s.createContext("/", ex -> {
            hits.incrementAndGet();
            InputStream in = ex.getRequestBody();
            while (in.read() != -1) {
                // (the request is read whole, as a service does)
            }
            byte[] body;
            int code;
            if (limited || bLimited) {
                code = 429;
                if (limited) ex.getResponseHeaders().add("Retry-After", "120");
                body = "{\"error\":{\"message\":\"Rate limit exceeded: free-models-per-day\",\"code\":429}}".getBytes(StandardCharsets.UTF_8);
            } else {
                code = 200;
                body = "{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}".getBytes(StandardCharsets.UTF_8);
            }
            ex.sendResponseHeaders(code, body.length);
            try (OutputStream o = ex.getResponseBody()) {
                o.write(body);
            }
        });
        s.start();
        return s;
    }

    /** One run on a route: its answer, as the relay sees it. */
    private static final class Answer {
        int code;
        String body;
        Map<String, List<String>> headers;
    }

    private static Answer call(int port, String message) throws Exception {
        HttpURLConnection c = (HttpURLConnection) java.net.URI.create("http://127.0.0.1:" + port + "/v1/chat/completions").toURL().openConnection();
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        try (OutputStream o = c.getOutputStream()) {
            o.write(("{\"messages\":[{\"role\":\"user\",\"content\":\"" + message + "\"}]}").getBytes(StandardCharsets.UTF_8));
        }
        Answer a = new Answer();
        a.code = c.getResponseCode();
        a.headers = c.getHeaderFields();
        try (InputStream in = a.code >= 400 ? c.getErrorStream() : c.getInputStream()) {
            a.body = new String(readAll(in), StandardCharsets.UTF_8);
        }
        return a;
    }

    private static byte[] readAll(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toByteArray();
    }

    private static void run(int portA, int portB) throws Exception {
        List<AutoPlan.Route> routes = new ArrayList<>();
        routes.add(new AutoPlan.Route("svc:a", "openrouter", "opencode", "@a/x:free", "Stub A", true, true));
        routes.add(new AutoPlan.Route("svc:b", "openrouter2", "opencode", "@b/y:free", "Stub B", true, true));
        routes.add(new AutoPlan.Route("grok", "grok", "grok", "", "Grok", false, false)); // not set up: never used
        Map<String, Integer> ports = new HashMap<>();
        ports.put("svc:a", portA);
        ports.put("svc:b", portB);
        Map<String, AutoPlan.Mark> marks = new HashMap<>();
        Set<String> tried = new HashSet<>();
        List<String> chat = new ArrayList<>();
        long now = System.currentTimeMillis();

        // the user's message, sent to the first route that is free
        String message = "Find three day trips";
        chat.add("USER " + message);
        AutoPlan.Route r = AutoPlan.next(routes, marks, tried, now);
        LimitsTest.check("first pick is A", r != null && r.key.equals("svc:a"));
        Answer ans = call(ports.get(r.key), message);
        LimitsTest.check("A answers 429", ans.code == 429);
        chat.add("ERROR " + ans.body); // the service's own words, as they came
        Limits.Limit lim = Limits.relay(ans.headers, now);
        LimitsTest.check("A's limit has its time", lim.timed && Math.abs(lim.until - (now + 120_000)) < 2000);
        AutoPlan.Outcome o = AutoPlan.afterLimit(routes, marks, tried, r, lim, now);
        LimitsTest.check("switch to B", o.kind == AutoPlan.Outcome.SWITCH && o.to.key.equals("svc:b"));
        chat.add("NOTE Auto: " + r.name + " is at its limit. Continuing with " + o.to.name + ".");
        Answer ok = call(ports.get(o.to.key), message); // the same message again, no new user line
        LimitsTest.check("B answers", ok.code == 200 && ok.body.contains("\"ok\""));
        chat.add("BUDDY ok");
        int users = 0;
        for (String l : chat) if (l.startsWith("USER ")) users++;
        LimitsTest.check("one user bubble", users == 1);
        LimitsTest.check("A's error word for word", chat.get(1).equals("ERROR {\"error\":{\"message\":\"Rate limit exceeded: free-models-per-day\",\"code\":429}}"));
        LimitsTest.check("note after the error", chat.get(2).startsWith("NOTE Auto: Stub A"));
        LimitsTest.check("A marked", AutoPlan.limited(marks.get("svc:a"), now + 60_000) && !AutoPlan.limited(marks.get("svc:a"), now + 121_000));
        LimitsTest.check("each stub asked once", hitsA.get() == 1 && hitsB.get() == 1);

        // the next message: A is still at its limit, so it starts on B; B is at its limit now too (no time given)
        tried.clear();
        bLimited = true;
        AutoPlan.Route r2 = AutoPlan.next(routes, marks, tried, now + 1000);
        LimitsTest.check("next message starts on B", r2 != null && r2.key.equals("svc:b"));
        Answer ans2 = call(ports.get(r2.key), "and a rainy day?");
        Limits.Limit lim2 = Limits.relay(ans2.headers, now + 1000);
        LimitsTest.check("B's 429 has no time", ans2.code == 429 && !lim2.timed);
        AutoPlan.Outcome w = AutoPlan.afterLimit(routes, marks, tried, r2, lim2, now + 1000);
        LimitsTest.check("all out: wait", w.kind == AutoPlan.Outcome.WAIT);
        LimitsTest.check("A comes back first", w.back != null && w.back.key.equals("svc:a"));
        LimitsTest.check("wakes when A is back", w.wakeAt == marks.get("svc:a").until);
        LimitsTest.check("B is tried hourly", w.hourly && marks.get("svc:b").until == now + 1000 + Limits.HOUR);
        LimitsTest.check("A not asked while at its limit", hitsA.get() == 1);

        // each route at most once per message: A's mark ran out mid-message, but A failed for it already
        Map<String, AutoPlan.Mark> m2 = new HashMap<>();
        Set<String> t2 = new HashSet<>();
        AutoPlan.Outcome p = AutoPlan.afterLimit(routes, m2, t2, routes.get(0), new Limits.Limit(now - 1, true), now);
        LimitsTest.check("A expired at once, B next", p.kind == AutoPlan.Outcome.SWITCH && p.to.key.equals("svc:b"));
        AutoPlan.Outcome q = AutoPlan.afterLimit(routes, m2, t2, routes.get(1), new Limits.Limit(0, false), now);
        LimitsTest.check("not back to A in the same message", q.kind == AutoPlan.Outcome.WAIT);
        // overloaded: the message moves on at once, nothing is marked, so the list can pick A again
        Map<String, AutoPlan.Mark> m3 = new HashMap<>();
        Set<String> t3 = new HashSet<>();
        AutoPlan.Outcome b1 = AutoPlan.afterLimit(routes, m3, t3, routes.get(0), Limits.Limit.busy(), now);
        LimitsTest.check("busy A: B now", b1.kind == AutoPlan.Outcome.SWITCH && b1.to.key.equals("svc:b") && m3.isEmpty());
        LimitsTest.check("busy A: not marked, the list picks it again", AutoPlan.next(routes, m3, new HashSet<>(), now).key.equals("svc:a"));
        AutoPlan.Outcome b2 = AutoPlan.afterLimit(routes, m3, t3, routes.get(1), Limits.Limit.busy(), now);
        LimitsTest.check("both busy: wait a minute", b2.kind == AutoPlan.Outcome.WAIT && b2.busy && !b2.hourly
                && b2.wakeAt == now + Limits.MINUTE && m3.isEmpty());
        // one busy, one at its limit for hours: a minute still
        Map<String, AutoPlan.Mark> m4 = new HashMap<>();
        Set<String> t4 = new HashSet<>();
        AutoPlan.afterLimit(routes, m4, t4, routes.get(0), new Limits.Limit(now + 3 * Limits.HOUR, true), now);
        AutoPlan.Outcome b3 = AutoPlan.afterLimit(routes, m4, t4, routes.get(1), Limits.Limit.busy(), now);
        LimitsTest.check("limit + busy: a minute", b3.kind == AutoPlan.Outcome.WAIT && b3.busy && b3.wakeAt == now + Limits.MINUTE);
        // an unticked route is never used
        routes.get(1).on = false;
        LimitsTest.check("unticked skipped", AutoPlan.next(routes, new HashMap<>(), new HashSet<>(), now).key.equals("svc:a"));
        routes.get(0).on = false;
        LimitsTest.check("none ticked: none", AutoPlan.next(routes, new HashMap<>(), new HashSet<>(), now) == null);
    }
}
