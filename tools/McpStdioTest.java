package app.buddy.assistant;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/** See tools/mcpstdio-test.sh. */
public class McpStdioTest {
    private static final String KEY = "sk-secret 123 $HOME'\"";
    private static int failed;
    private static String sh, python, script, folder;

    private static void check(String what, boolean ok) {
        if (!ok) failed++;
        if (!ok) System.out.println("FAIL " + what);
    }

    /** A server and what Buddy keeps around it: one process, started again when the last one is over. */
    private static final class Server implements McpStdio.Source {
        final String[] args;
        final Map<String, String> env = new LinkedHashMap<>();
        final AtomicInteger starts = new AtomicInteger();
        final List<String> ends = new ArrayList<>();
        volatile String shown = "";
        Process process;
        McpStdio live;

        Server(String... args) {
            this.args = args;
            env.put("API_KEY", KEY);
            env.put("OTHER", "1");
            env.put("FORMAT", "text");
        }

        McpStdio start() throws IOException {
            starts.incrementAndGet();
            List<String> all = new ArrayList<>(Arrays.asList(sh, "-c", McpStdio.START, "buddy-mcp:test", folder, "" + env.size(), python, script));
            all.addAll(Arrays.asList(args));
            process = new ProcessBuilder(all).start();
            StringBuilder first = new StringBuilder();
            for (Map.Entry<String, String> e : env.entrySet()) first.append(e.getKey()).append('=').append(e.getValue()).append('\n');
            return new McpStdio(process.getInputStream(), process.getErrorStream(), process.getOutputStream(), first.toString(),
                    env.values(), s -> shown = s, why -> {
                synchronized (ends) {
                    ends.add(why);
                }
            });
        }

        @Override
        public synchronized McpStdio get(BooleanSupplier gone) throws IOException {
            if (live == null || live.over()) {
                live = start();
                live.open(20_000, null);
            }
            return live;
        }

        @Override
        public McpStdio now() {
            return live;
        }

        JSONObject ask(String client, Object id, String tool, JSONObject arguments, long ms, BooleanSupplier gone) {
            JSONObject params = new JSONObject().put("name", tool).put("arguments", arguments)
                    .put("_meta", new JSONObject().put("progressToken", 1).put("kept", true));
            return new JSONObject(McpStdio.answer("POST", bytes(new JSONObject().put("jsonrpc", "2.0").put("id", id)
                    .put("method", "tools/call").put("params", params)), client, ms, gone, this).json);
        }

        String call(String client, Object id, String tool, String text) {
            return text(ask(client, id, tool, new JSONObject().put("text", text), 20_000, null));
        }

        void end() {
            if (live != null) live.close("over");
            if (process != null) process.destroyForcibly();
        }
    }

    private static byte[] bytes(Object o) {
        return o.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String text(JSONObject answer) {
        JSONObject r = answer.optJSONObject("result");
        return r == null ? "error: " + answer.getJSONObject("error").getString("message")
                : r.has("content") ? r.getJSONArray("content").getJSONObject(0).getString("text") : r.optString("text");
    }

    private static void pause(long ms) throws Exception {
        Thread.sleep(ms);
    }

    public static void main(String[] a) throws Exception {
        sh = a[0];
        python = a[1];
        script = a[2];
        folder = new java.io.File(a[3]).getCanonicalPath();
        agents();
        messages();
        ends();
        words();
        lines();
        System.out.println(failed == 0 ? "all passed" : failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }

    private static void agents() throws Exception {
        Server s = new Server("one two", "$HOME");
        byte[] hello = bytes(new JSONObject().put("jsonrpc", "2.0").put("id", "a").put("method", "initialize").put("params", new JSONObject()));
        McpStdio.Answer one = McpStdio.answer("POST", hello, "A", 20_000, null, s), two = McpStdio.answer("POST", hello, "B", 20_000, null, s);
        check("initialize", one.code == 200 && "a".equals(new JSONObject(one.json).get("id"))
                && "test".equals(new JSONObject(one.json).getJSONObject("result").getJSONObject("serverInfo").getString("name")));
        check("each agent a session of its own", one.session != null && !one.session.equals(two.session));
        check("a notification has no answer", McpStdio.answer("POST", bytes("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}"),
                "A", 1000, null, s).code == 202);
        check("GET", McpStdio.answer("GET", new byte[0], "A", 1000, null, s).code == 405);
        check("no JSON", McpStdio.answer("POST", bytes("hello"), "A", 1000, null, s).code == 400);

        // the same number from two agents, answered in the other order
        final JSONObject[] got = new JSONObject[2];
        Thread[] t = new Thread[2];
        for (int i = 0; i < 2; i++) {
            final int n = i;
            t[i] = new Thread(() -> got[n] = s.ask("agent" + n, 7, "later", new JSONObject().put("text", "for " + n), 20_000, null));
            t[i].start();
            pause(200);
        }
        check("now", "done".equals(s.call("C", 7, "now", "")));
        for (Thread x : t) x.join();
        for (int i = 0; i < 2; i++) check("its own answer " + i, ("for " + i).equals(text(got[i])) && Integer.valueOf(7).equals(got[i].get("id")));
        check("a name as the number", "x".equals(s.ask("A", "x", "echo", new JSONObject().put("text", ""), 9000, null).get("id")));
        check("no progress token goes on, the rest does", "{\"kept\": true}".equals(s.call("A", 1, "meta", "")));

        // cancelled by one agent: the other one's call with the same number goes on
        for (int i = 0; i < 2; i++) {
            final int n = i;
            t[i] = new Thread(() -> got[n] = s.ask("agent" + n, 9, "later", new JSONObject().put("text", "c" + n), 20_000, null));
            t[i].start();
            pause(200);
        }
        McpStdio.answer("POST", bytes("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\",\"params\":{\"requestId\":9}}"), "agent0", 1000, null, s);
        t[0].join(3000);
        check("cancelled", !t[0].isAlive() && text(got[0]).startsWith("error") && t[1].isAlive());
        s.call("A", 1, "now", "");
        t[1].join(3000);
        check("the other one isn't", "c1".equals(text(got[1])));
        AtomicBoolean gone = new AtomicBoolean();
        t[0] = new Thread(() -> got[0] = s.ask("A", 3, "later", new JSONObject().put("text", "never"), 20_000, gone::get));
        t[0].start();
        pause(200);
        gone.set(true);
        t[0].join(4000);
        check("an agent that hung up", !t[0].isAlive());
        JSONObject state = new JSONObject(s.call("A", 1, "state", ""));
        check("the server hears of both", state.getJSONArray("cancelled").length() == 2);
        check("one start, one initialize", s.starts.get() == 1 && state.getInt("starts") == 1);
        check("environment, folder, arguments", ("[" + JSONObject.quote(KEY) + ", \"1\", " + JSONObject.quote(folder) + ", [\"one two\", \"$HOME\"], false]")
                .equals(s.call("A", 1, "env", "")));
        s.end();
    }

    private static void messages() {
        Server s = new Server();
        check("noise on stdout", "after the noise".equals(s.call("A", 1, "noise", "")));
        check("an answer in pieces", "h\u00e9 \u20ac".equals(s.call("A", 1, "halves", "")));
        for (boolean last : new boolean[]{false, true}) {
            check("a line over the limit", text(s.ask("A", 1, "long", new JSONObject().put("last", last), 20_000, null)).contains("longer than"));
        }
        check("and the server goes on", "still".equals(s.call("A", 1, "echo", "still")) && s.starts.get() == 1);
        check("a request of its own is refused", s.call("A", 1, "asks", "").contains("-32601"));
        JSONObject error = s.ask("A", 1, "fails", new JSONObject(), 20_000, null).getJSONObject("error");
        check("an error without the value", error.getInt("code") == 5 && "bad key \u2026".equals(error.getString("message")) && !error.has("data"));
        JSONObject refused = s.ask("A", 1, "refused", new JSONObject().put("failed", true), 20_000, null).getJSONObject("result");
        check("a failed tool without the value", refused.getBoolean("isError")
                && "401 for https://api.example/x?key=\u2026 \u2026 \u2026".equals(refused.getJSONArray("content").getJSONObject(0).getString("text"))
                && !refused.toString().contains("secret"));
        check("its kind stays, also when a value is the same word", "text".equals(refused.getJSONArray("content").getJSONObject(0).get("type")));
        check("and the rest of it as it was", refused.getJSONArray("content").getJSONObject(1).getString("type").equals("resource")
                && refused.getJSONObject("structuredContent").getJSONArray("tried").similar(new org.json.JSONArray("[\"\u2026\",1,null]")));
        check("what a tool gives when it worked stays", s.ask("A", 1, "refused", new JSONObject().put("failed", false), 20_000, null).toString()
                .contains("secret"));
        long at = System.nanoTime();
        String slow = text(s.ask("A", 1, "later", new JSONObject().put("text", "x"), 2000, null));
        check("no answer in time", slow.contains("within 2 seconds") && System.nanoTime() - at < 5_000_000_000L);
        check("the user sees no value either", s.shown.contains("starting with \u2026") && !s.shown.contains("secret"));
        s.end();
    }

    private static void ends() throws Exception {
        Server s = new Server();
        String why = s.call("A", 1, "die", "");
        check("death in mid-call: its last words", why.contains("The server stopped.") && why.contains("last words 29") && !why.contains("last words 9 ")
                && !why.contains("secret") && !why.contains("somebody"));
        pause(300);
        check("it says so once", s.ends.size() == 1);
        check("the next call starts it again", "back".equals(s.call("A", 1, "echo", "back")) && s.starts.get() == 2);
        s.process.destroyForcibly().waitFor();
        pause(1500);
        check("killed while nobody asks", "again".equals(s.call("A", 1, "echo", "again")) && s.starts.get() == 3);

        check("not idle yet", s.live.closeIfIdle(60_000) > 50_000);
        Thread t = new Thread(() -> s.call("A", 1, "later", "x"));
        t.start();
        pause(500);
        check("not idle while one waits", s.live.closeIfIdle(100) == 100);
        s.live.close("switched off");
        t.join(2000);
        check("switched off in mid-call", !t.isAlive());
        check("its stdin closes, so it goes", s.process.waitFor(5, TimeUnit.SECONDS));
        s.call("A", 1, "echo", "");
        McpStdio live = s.live;
        pause(700);
        McpStdio.answer("POST", bytes("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\"}"), "B", 1000, null, s);
        check("not idle right after an agent connects", live.closeIfIdle(500) > 0);
        pause(200);
        check("idle", live.closeIfIdle(100) == 0 && live.over());
        pause(1500);
        check("none of that is a failure", s.ends.size() == 2);
        check("a call after that", "on".equals(s.call("A", 1, "echo", "on")));
        s.end();

        Server dies = new Server("dies");
        check("dies at once", dies.call("A", 1, "echo", "").contains("no such model"));
        Server silent = new Server("silent");
        McpStdio q = silent.start();
        try {
            q.open(1500, null);
            check("never answers", false);
        } catch (IOException e) {
            check("never answers", e.getMessage().contains("didn't answer \"initialize\""));
        }
        silent.live = q;
        silent.end();
        Server none = new Server();
        python = "/no/such-program";
        check("no such command", none.call("A", 1, "echo", "").contains("/no/such-program: not found"));
        String was = folder;
        folder = "/no/such-folder";
        check("no such folder", none.call("A", 1, "echo", "").contains("/no/such-folder"));
        folder = was;
    }

    private static void words() {
        check("words", McpStdio.words("  npx -y  @scope/pkg\t/a ").equals(Arrays.asList("npx", "-y", "@scope/pkg", "/a")));
        check("quotes", McpStdio.words("a 'b c' \"d \\\" $e\" f\\ g '' h'i j'k").equals(Arrays.asList("a", "b c", "d \" $e", "f g", "", "hi jk")));
        check("no shell", McpStdio.words("a|b ~ $X ;").equals(Arrays.asList("a|b", "~", "$X", ";")));
        check("an open quote", McpStdio.words("a 'b") == null);
        check("nothing", McpStdio.words(" ").isEmpty());
        List<String> w = Arrays.asList("npx", "", "a b", "it's", "\"q\"", "back\\slash", "$X", "a\\", "\u00e9");
        check("there and back", McpStdio.words(McpStdio.line(w)).equals(w));
        check("names", McpStdio.envName("API_KEY") && !McpStdio.envName("1A") && !McpStdio.envName("A-B") && !McpStdio.envName(""));
    }

    private static void lines() throws Exception {
        McpStdio.Lines l = new McpStdio.Lines(new ByteArrayInputStream("a\r\n\nbb\rc\n0123456789abc\nlast".getBytes("UTF-8")), 10, false);
        check("line", "a".equals(l.next()) && "".equals(l.next()) && "bb\rc".equals(l.next()) && !l.cut);
        String cut = l.next();
        check("too long", l.cut && cut.startsWith("0123456789") && cut.endsWith("\n0123456789abc"));
        check("the next one is whole", "last".equals(l.next()) && !l.cut && l.next() == null);
        l = new McpStdio.Lines(new ByteArrayInputStream("1%\r2%\r".getBytes("UTF-8")), 10, true);
        check("a download's progress", "1%".equals(l.next()) && "2%".equals(l.next()) && l.next() == null);
    }
}
