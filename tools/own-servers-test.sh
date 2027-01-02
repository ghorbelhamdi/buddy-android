#!/usr/bin/env bash
# Model servers of the user's own: which hosts count as theirs (Providers.localHost: plain http and no key there), and
# the context size read from their model lists (Relay.parseModels), and which services' addresses the add sheet folds
# away (ServiceEditor.known), and which models the lists to pick from leave out (Providers.pickable). And the user's own MCP servers that run as a command, with what they need of Android made
# up: a pasted list runs nothing, no list and no error holds a value, and when the process starts and ends (McpServers,
# McpLocal; McpStdio has its own tools/mcpstdio-test.sh). Needs a JDK (javac and java, 8 or newer), and the
# org.json tools/mcp-wire-test.sh takes from Maven Central, checked by its sha256 and kept in ~/.cache/buddy-tests.
#   tools/own-servers-test.sh
set -eu
cd "$(dirname "$0")/.."
src=app/src/main/java/app/buddy/assistant
jar=${XDG_CACHE_HOME:-$HOME/.cache}/buddy-tests/json-20240303.jar
[ -f "$jar" ] || bash tools/mcp-wire-test.sh
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
method() { sed -n "/^    \(private \)\?static [a-zA-Z.]* $2(/,/^    }\$/p" "$src/$1.java"; }
{ # only the methods: the rest of their classes needs Android
  echo 'import java.util.*; import org.json.*; public class Own {'
  method Providers localHost
  method Providers isLocal | sed 's/android.net.Uri.parse/java.net.URI.create/'
  sed -n '/ PRESETS = {/,/^    };$/p' "$src/Providers.java"
  sed -n '/^    static boolean \(localOnly\|known\)(/,/^    }$/p' "$src/ServiceEditor.java" | sed 's/Providers\.//g'
  method Relay parseModels
  method Relay has
  method Providers chats
  method Providers pickable
  sed -n '/^    static List<String> chatModels(/,/^    }$/p' "$src/Providers.java"
  echo '    static class OnPhone { static final String ID = "onphone"; }'
  echo '    static class P { String id = "service"; JSONArray models; String model = ""; Set<String> shown = new LinkedHashSet<>();'
  sed -n '/^        \(JSONArray \(offered\|choosable\)\|String defaultModel\)(/,/^        }$/p' "$src/Providers.java"
  echo '    }'
  cat <<'JAVA'
    static int failed;
    static void check(String what, boolean ok) { if (!ok) { failed++; System.out.println("FAIL " + what); } }
    static long window(String model) throws Exception {
        return parseModels("{\"data\":[" + model + "]}", false).getJSONObject(0).getLong("window");
    }
    static JSONArray list(String... ids) {
        JSONArray a = new JSONArray();
        for (String id : ids) a.put(new JSONObject().put("id", id));
        return a;
    }
    static String ids(JSONArray a) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) out.add(a.getJSONObject(i).getString("id"));
        return String.join(" ", out);
    }
    static void models() {
        for (String m : new String[]{"gpt-live-1", "gpt-live", "gemini-live-2.5-flash", "gpt-image-1", "chatgpt-image-latest", "dall-e-3", "gpt-realtime", "gpt-audio",
                "gpt-4o-transcribe", "gpt-4o-mini-tts", "whisper-1", "sora-2", "omni-moderation-latest", "text-embedding-3-small", "davinci-002",
                "gpt-3.5-turbo-instruct", "GPT-Live-1"}) check("can't chat: " + m, !chats(m));
        for (String m : new String[]{"gpt-5.6", "gpt-5.6-luna", "o4-mini", "gpt-3.5-turbo", "olive-7b", "alive2", "deliver-1", "llama-3.3-70b-instruct", "qwen4-35b-a3b",
                "claude-opus-5-6", "openai/gpt-oss-120b:free"}) check("can: " + m, chats(m));
        P p = new P();
        p.models = list("gpt-live-1", "gpt-5.6", "gpt-image-1", "o4-mini");
        check("the ones that can chat", ids(p.offered()).equals("gpt-5.6 o4-mini") && ids(p.choosable()).equals("gpt-5.6 o4-mini"));
        check("the default is one of them", p.defaultModel().equals("gpt-5.6"));
        check("and the one a chat uses", ids(p.offered("gpt-image-1")).equals("gpt-5.6 gpt-image-1 o4-mini"));
        check("a name the service doesn't list adds nothing", ids(p.offered("mine")).equals("gpt-5.6 o4-mini"));
        p.model = "gpt-live-1";
        check("the service's own model stays", ids(p.offered()).equals("gpt-live-1 gpt-5.6 o4-mini"));
        P own = new P();
        own.id = OnPhone.ID;
        own.models = list("own-image-guard-8b", "own-qwen3-4b");
        check("on this phone a file's name leaves none out", ids(own.offered()).equals("own-image-guard-8b own-qwen3-4b"));
        check("nor from being the default", own.defaultModel().equals("own-image-guard-8b"));
        p.model = "";
        p.shown.add("gpt-image-1");
        check("one ticked stays", ids(p.offered()).equals("gpt-image-1") && ids(p.choosable()).equals("gpt-5.6 gpt-image-1 o4-mini"));
        p.shown.clear();
        p.shown.add("gone");
        check("ticked ones the service no longer lists", ids(p.offered()).equals("gpt-5.6 o4-mini"));
        p.shown.clear();
        p.models = list("gpt-image-1", "whisper-1");
        check("none can: all of them", ids(p.offered()).equals("gpt-image-1 whisper-1") && ids(p.offered("whisper-1")).equals("gpt-image-1 whisper-1"));
        p.models = new JSONArray();
        check("no list", p.offered().length() == 0 && p.defaultModel().isEmpty());
    }
    public static void main(String[] a) throws Exception {
        models();
        for (String h : new String[]{"localhost", "127.0.0.1", "192.168.1.20", "10.0.0.2", "172.16.0.1", "100.64.0.1", "100.127.1.1", "pc.local",
                "my-pc.tail1a2b.ts.net", "MY-PC.cat-dog.TS.NET"}) check("the user's own: " + h, localHost(h));
        for (String h : new String[]{null, "", "example.com", "172.32.0.1", "100.128.0.1", "100.63.0.1", "ts.net", ".ts.net", "cat-dog.ts.net",
                "pc.cat-dog.ts.net.example.com", "pc.cat-dog.ts.net.", "pcts.net", "pc.cat-dogts.net", "example.com/.a.ts.net",
                "example.com:80.a.ts.net", "example.com#.a.ts.net", "a..ts.net"}) check("not: " + h, !localHost(h));
        check("vLLM", window("{\"id\":\"m\",\"object\":\"model\",\"owned_by\":\"vllm\",\"root\":\"m\",\"max_model_len\":32768}") == 32768);
        check("a list that says it otherwise", window("{\"id\":\"m\",\"context_length\":8192,\"max_model_len\":32768}") == 8192);
        check("one that doesn't say", window("{\"id\":\"m\",\"max_model_len\":null}") == 0);
        check("a known service's addresses fold away", known("https://api.deepseek.com/anthropic", "https://api.deepseek.com"));
        check("not once one is changed", !known("https://api.deepseek.com/anthropic", "https://api.deepseek.com/v1"));
        check("not a server of the user's own", !known("", "http://localhost:11434/v1"));
        check("not when there are none", !known("", ""));
        System.out.println(failed == 0 ? "all passed" : failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
JAVA
} > "$out/Own.java"
javac -encoding UTF-8 -cp "$jar" -d "$out" "$out/Own.java"
java -cp "$out:$jar" Own

mkdir -p "$out/mcp/b"
cat > "$out/mcp/b/Uri.java" <<'JAVA'
package android.net;
public class Uri {
    private final String s;
    private Uri(String s) { this.s = s; }
    public static Uri parse(String s) { return new Uri(s); }
    public String getHost() { return java.net.URI.create(s).getHost(); }
}
JAVA
echo 'package android.content; public class Context { public Context getApplicationContext() { return this; } public String getString(int id) { return "text " + id; } }' > "$out/mcp/b/Context.java"
echo 'package android.os; public class Looper { public static Looper getMainLooper() { return null; } }' > "$out/mcp/b/Looper.java"
echo 'package android.os; public class Handler { public Handler(Looper l) { } public boolean postDelayed(Runnable r, long ms) { return true; } }' > "$out/mcp/b/Handler.java"
cat > "$out/mcp/b/Stand.java" <<'JAVA'
package app.buddy.assistant;
import android.content.Context;
import java.util.*;
final class BuildInfo { static final String VERSION = "1"; }
final class BuddyApp { static Context context() { return new Context(); } }
final class R { static final class string { static final int helper_linux_missing = 1, core_why_mcp = 2; } }
final class Providers { static boolean isLocal(String url) { return url.startsWith("http://127.0.0.1"); } }
final class McpServer { static final ThreadLocal<java.util.function.BooleanSupplier> CALLER_GONE = new ThreadLocal<>(); }
final class CoreService {
    enum Why { INSTALL }
    static final Set<String> held = new HashSet<>();
    static void need(Context c, Why w, String key, String detail) { held.add(key); }
    static void release(Context c, Why w, String key) { held.remove(key); }
}
final class Prefs {
    static String servers = "[]";
    static String mcpServers(Context c) { return servers; }
    static void setMcpServers(Context c, String s) { servers = s; }
}
final class Secrets {
    static final Map<String, String> all = new HashMap<>();
    static void put(Context c, String n, String v) { all.put(n, v); }
    static String get(Context c, String n) { return all.get(n); }
    static void remove(Context c, String n) { all.remove(n); }
}
final class Linux {
    static String file = "";
    static boolean installed(Context c) { return true; }
    static java.io.File root(Context c) { return new java.io.File("/"); }
    static ProcessBuilder builder(Context c, String... cmd) {
        return new ProcessBuilder(cmd);
    }
    static void end(Process p, String[]... commands) { if (p != null) p.destroyForcibly(); }
}
final class LinuxPath {
    static void write(java.io.File root, String path, String s, int mode) { Linux.file = s; }
}
JAVA
cat > "$out/mcp/b/Lists.java" <<'JAVA'
package app.buddy.assistant;
import android.content.Context;
import org.json.*;
import java.io.*;
import java.util.*;
public class Lists {
    static int failed;
    static void check(String what, boolean ok) { if (!ok) { failed++; System.out.println("FAIL " + what); } }
    static String ask(String id, String auth, String body) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Map<String, String> h = new HashMap<>();
        h.put("authorization", auth);
        McpServers.relay(new Context(), "POST", "/mcpx/" + id, h, body.getBytes("UTF-8"), out);
        return out.toString("UTF-8");
    }
    static String call(String id, String what) throws Exception {
        return ask(id, "A", "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + what + "\"}");
    }
    static int runs(File log) throws Exception { return log.exists() ? java.nio.file.Files.readAllLines(log.toPath()).size() : 0; }
    public static void main(String[] a) throws Exception {
        Context c = new Context();
        String python = a[0], script = a[1];
        File log = new File(a[2]);
        JSONObject files = new JSONObject().put("command", python).put("args", new JSONArray(Arrays.asList(script, log.getPath(), "a b")))
                .put("env", new JSONObject().put("API_KEY", "sk-secret")).put("cwd", "/");
        String list = new JSONObject().put("mcpServers", new JSONObject().put("Files", files)
                .put("web", new JSONObject().put("url", "http://127.0.0.1:1/mcp").put("headers", new JSONObject().put("Authorization", "Bearer hidden")))
                .put("two lines", new JSONObject().put("command", "x").put("env", new JSONObject().put("K", "a\nb")))
                .put("bad name", new JSONObject().put("command", "x").put("env", new JSONObject().put("K-1", "a")))
                .put("nothing", new JSONObject())).toString();
        int[] n = McpServers.imported(c, list);
        check("two of them taken", n[0] == 2 && n[1] == 3);
        McpServers.S s = McpServers.find("files");
        check("a command comes switched off", s != null && !s.on && !s.checked && McpServers.find("web").on);
        McpServers.setOn(c, s, true);
        check("and can't be switched on unchecked", !s.on && McpServers.runnable("files") == null);
        McpServers.fillIn(c, null); // (asks "web", which isn't there: no answer is waited for)
        check("a request to it is refused", call("files", "tools/list").startsWith("HTTP/1.1 404"));
        Thread.sleep(500);
        check("a pasted list ran nothing", runs(log) == 0);
        check("the value is a secret", Secrets.all.get("mcpenv_files").contains("sk-secret") && !Prefs.servers.contains("sk-secret"));
        String copied = McpServers.exported();
        check("the copied list has its name alone", copied.contains("API_KEY") && !copied.contains("sk-secret") && !copied.contains("hidden"));
        JSONObject back = new JSONObject(copied).getJSONObject("mcpServers").getJSONObject("files");
        check("and the command", python.equals(back.getString("command")) && back.getJSONArray("args").length() == 3 && "/".equals(back.getString("cwd")));
        check("Buddy's Linux isn't told of it", !Linux.file.contains("files") && Linux.file.contains("web"));

        String[] said = {""};
        JSONArray tools = new McpLocal.Check("files", s.command, s.folder, McpServers.env(c, s), x -> said[0] = x).run(c);
        check("its tools, from two pages", tools.length() == 2 && "add(a, b?)".equals(tools.getJSONObject(0).getString("sig")));
        check("what it says is shown", said[0].contains("hello") && !said[0].contains("sk-secret"));
        check("nothing holds the service any more", CoreService.held.isEmpty());
        McpServers.save(c, s, s.command, s.folder, McpServers.env(c, s), tools);
        check("checked: on", s.on && s.checked && Linux.file.contains("\"files\"") && !Linux.file.contains(python) && !Linux.file.contains("API_KEY"));
        JSONArray both = new JSONArray(Prefs.servers);
        JSONObject saved = both.getJSONObject("files".equals(both.getJSONObject(0).getString("id")) ? 0 : 1);
        check("saved", saved.getBoolean("checked") && saved.getJSONArray("env").length() == 1 && saved.getJSONArray("command").length() == 4);

        int before = runs(log);
        check("nothing runs until it is asked", McpLocal.state("files") == McpLocal.State.STOPPED);
        String hello = call("files", "initialize");
        check("initialize", hello.startsWith("HTTP/1.1 200") && hello.contains("Mcp-Session-Id: "));
        check("a list", call("files", "tools/list").contains("\"add\""));
        check("one process", runs(log) == before + 1 && McpLocal.state("files") == McpLocal.State.RUNNING);
        final String[] got = {null};
        Thread t = new Thread(() -> { try { got[0] = call("files", "wait"); } catch (Exception e) { got[0] = "" + e; } });
        t.start();
        Thread.sleep(300);
        McpServers.setOn(c, s, false);
        t.join(2000);
        check("switched off in mid-call", got[0] != null && got[0].contains("switched off") && McpLocal.state("files") == McpLocal.State.STOPPED);
        check("off: refused", call("files", "tools/list").startsWith("HTTP/1.1 404"));
        McpServers.setOn(c, s, true);
        check("and on again", call("files", "tools/list").contains("\"add\"") && runs(log) == before + 2);

        for (int i = 0; i < 3; i++) check("it dies", call("files", "die").contains("The server stopped."));
        String over = call("files", "die");
        check("after three it isn't started again", over.contains("3 times in a row") && over.contains("bye") && !over.contains("sk-secret")
                && runs(log) == before + 4 && McpLocal.state("files") == McpLocal.State.FAILED);
        McpServers.save(c, s, s.command, s.folder, McpServers.env(c, s), tools);
        check("until it is checked", call("files", "tools/list").contains("\"add\""));
        Secrets.all.remove("mcpenv_files");
        McpLocal.stop("files", "");
        check("a value that can't be read", call("files", "tools/list").contains("The value of API_KEY can't be read"));
        McpLocal.Check wrong = new McpLocal.Check("x", Arrays.asList("/no/such"), "", new HashMap<>(), null);
        try {
            wrong.run(c);
            check("no such command", false);
        } catch (IOException e) {
            check("no such command", e.getMessage().contains("/no/such: not found"));
        }
        McpServers.remove(c, "files");
        check("removed", McpServers.find("files") == null && McpLocal.state("files") == McpLocal.State.STOPPED);

        // one with an address is asked the same way as before
        com.sun.net.httpserver.HttpServer web = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        web.createContext("/", x -> {
            byte[] b = new byte[65536];
            JSONObject m = new JSONObject(new String(b, 0, Math.max(0, x.getRequestBody().read(b)), "UTF-8"));
            boolean more = m.has("params") && m.getJSONObject("params").has("cursor");
            JSONObject r = "initialize".equals(m.getString("method")) ? new JSONObject() : new JSONObject().put("tools",
                    new JSONArray().put(new JSONObject().put("name", more ? "two" : "one"))).put("nextCursor", more ? "" : "next");
            byte[] o = m.has("id") ? new JSONObject().put("id", m.get("id")).put("result", r).toString().getBytes("UTF-8") : new byte[0];
            x.sendResponseHeaders(o.length == 0 ? 202 : 200, o.length == 0 ? -1 : o.length);
            x.getResponseBody().write(o);
            x.close();
        });
        web.start();
        check("one with an address", McpServers.discover("http://127.0.0.1:" + web.getAddress().getPort() + "/", null).length() == 2);
        System.out.println(failed == 0 ? "all passed" : failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
JAVA
cat > "$out/server.py" <<'PY'
import json, os, sys
open(sys.argv[1], "a").write("run\n")
print("hello", os.environ["API_KEY"], file=sys.stderr, flush=True)
for line in iter(sys.stdin.readline, ""):
    m = json.loads(line)
    if "id" not in m or m["method"] == "wait": continue
    if m["method"] == "die": print("bye", os.environ["API_KEY"], file=sys.stderr, flush=True); sys.exit(1)
    r = {"protocolVersion": "2025-06-18", "capabilities": {}} if m["method"] == "initialize" else \
        {"tools": [{"name": "last"}]} if "cursor" in (m.get("params") or {}) else \
        {"tools": [{"name": "add", "inputSchema": {"properties": {"a": {}, "b": {}}, "required": ["a"]}}], "nextCursor": "2"}
    print(json.dumps({"jsonrpc": "2.0", "id": m["id"], "result": r}), flush=True)
PY
mkdir "$out/lists"
javac -encoding UTF-8 -XDsuppressNotes -nowarn -XDignore.symbol.file -cp "$jar" -d "$out/lists" "$out"/mcp/b/*.java "$src"/McpServers.java "$src"/McpLocal.java "$src"/McpStdio.java
java -cp "$out/lists:$jar" app.buddy.assistant.Lists "$(command -v python3)" "$out/server.py" "$out/runs.log"
