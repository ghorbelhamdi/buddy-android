package app.buddy.assistant;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An MCP server that runs as a command (issue #43): one JSON message per line on its stdin and stdout. Every chat's
 * agent talks to the same process, and each counts its requests from 1, so a request goes on under a number of
 * Buddy's and its answer comes back under the agent's own. Without Android, so tools/mcpstdio-test.sh can try it;
 * McpLocal starts and ends the process.
 */
final class McpStdio {
    /**
     * What starts the process, for /bin/sh -c: its name, the folder, how many values, the command. The values come first on stdin,
     * one a line: on the command line every process here could read them.
     */
    static final String START = "cd -- \"$1\" || exit 126; _buddy_n=$2; shift 2;"
            + " while [ \"$_buddy_n\" -gt 0 ]; do IFS= read -r _buddy_v || exit 1; export \"$_buddy_v\"; _buddy_n=$((_buddy_n - 1)); done;"
            + " unset _buddy_n _buddy_v;"
            + " command -v \"$1\" >/dev/null || { echo \"$1: not found in Buddy's Linux\" >&2; exit 127; }; exec \"$@\"";
    /** The longest message taken from a server, in bytes. */
    static final int LINE_MAX = 8 * 1024 * 1024;
    /** How much of what the server says on stderr is kept, for the error when it stops. */
    private static final int KEPT_LINES = 20, KEPT_CHARS = 500;
    private static final String VERSION = "2025-06-18";

    /** Who gives the process a request goes to: get starts one if none runs, now is the one that runs, or null. */
    interface Source {
        McpStdio get(BooleanSupplier gone) throws IOException;

        McpStdio now();
    }

    /** What an agent's HTTP request is answered with. */
    static final class Answer {
        final int code;
        /** Null: no body. */
        final String json;
        /** The session's name, for an answer to "initialize". */
        String session;

        Answer(int code, String json) {
            this.code = code;
            this.json = json;
        }
    }

    /** The process was over before the request got to it: another one can take it. */
    private static final class NotSent extends IOException {
        NotSent(String why) {
            super(why);
        }
    }

    /** A request the server hasn't answered yet. */
    private static final class Wait {
        final String client;
        final Object clientId;
        JSONObject answer;
        String failed;

        Wait(String client, Object clientId) {
            this.client = client;
            this.clientId = clientId;
        }
    }

    private static final byte[] LAST = new byte[0];
    private final LinkedBlockingQueue<byte[]> toServer = new LinkedBlockingQueue<>();
    /** By the number the server knows each one by. This and the three below: under this object's lock. */
    private final Map<Long, Wait> waiting = new HashMap<>();
    private long numbers;
    /** Why nothing can be asked any more; null while the server can be. */
    private String over;
    private long lastUse = System.nanoTime();
    private final ArrayDeque<String> said = new ArrayDeque<>();
    private final List<String> secrets = new ArrayList<>();
    private final Consumer<String> shown;
    private final Consumer<String> ended;
    /** The server's own answer to "initialize", for every agent that asks. */
    private volatile JSONObject opened;

    /**
     * first: what goes to its stdin before the first message, "" for nothing. secrets: values never to be repeated in an error or in what it prints. shown: gets its last lines whenever it says
     * something (null: nobody). ended: the server stopped by itself, with the reason (on a thread of this class).
     */
    McpStdio(InputStream out, InputStream err, OutputStream in, String first, Collection<String> secrets, Consumer<String> shown,
             Consumer<String> ended) {
        if (!first.isEmpty()) toServer.add(first.getBytes(StandardCharsets.UTF_8));
        for (String s : secrets) {
            if (s.trim().isEmpty()) continue;
            this.secrets.add(s);
            String quoted = JSONObject.quote(s); // (as it looks inside JSON, where a quote or a backslash is escaped)
            this.secrets.add(quoted.substring(1, quoted.length() - 1));
            this.secrets.addAll(inAddress(s));
        }
        this.secrets.sort((a, b) -> b.length() - a.length()); // (one may be part of another)
        this.shown = shown;
        this.ended = ended;
        Thread errors = thread("mcp-stderr", () -> listen(err));
        thread("mcp-stdin", () -> write(in));
        thread("mcp-stdout", () -> read(out, errors));
    }

    /** A value as it looks in an address, which an error about a request often holds whole. */
    private static List<String> inAddress(String s) {
        List<String> l = new ArrayList<>();
        try {
            String form = java.net.URLEncoder.encode(s, "UTF-8"), path = form.replace("+", "%20");
            for (String e : new String[]{form, path, path.replace("%2F", "/")}) if (!e.equals(s) && !l.contains(e)) l.add(e);
        } catch (java.io.UnsupportedEncodingException ignored) { // (every Java has UTF-8)
        }
        return l;
    }

    private static Thread thread(String name, Runnable r) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        t.start();
        return t;
    }

    // ------------------------------------------------------------ an agent's request

    /**
     * An agent's HTTP request. client: what tells this agent from the others (their request numbers are the same). ms:
     * how long the server may take; gone: the agent hung up.
     */
    static Answer answer(String http, byte[] body, String client, long ms, BooleanSupplier gone, Source source) {
        if (!"POST".equals(http)) return new Answer(405, null); // (no stream of the server's own messages is offered)
        JSONObject msg;
        try {
            msg = new JSONObject(new String(body, StandardCharsets.UTF_8));
        } catch (JSONException | StackOverflowError e) {
            return new Answer(400, error(null, -32700, "Not a JSON-RPC message."));
        }
        String method = msg.optString("method");
        Object id = msg.isNull("id") ? null : msg.opt("id");
        if (id == null || method.isEmpty()) { // a notification has no answer; Buddy itself asks the agent nothing
            McpStdio now = "notifications/cancelled".equals(method) ? source.now() : null;
            JSONObject p = msg.optJSONObject("params");
            if (now != null && p != null) now.cancel(client, p.opt("requestId"));
            return new Answer(202, null);
        }
        try {
            for (boolean again = false; ; again = true) {
                McpStdio server = source.get(gone);
                try {
                    return server.answer(method, id, msg.optJSONObject("params"), client, ms, gone);
                } catch (NotSent e) { // it ended just now (idle, or killed): the next one takes it
                    if (again) throw e;
                }
            }
        } catch (IOException | JSONException | StackOverflowError e) {
            return new Answer(200, error(id, -32000, String.valueOf(e.getMessage())));
        }
    }

    private Answer answer(String method, Object id, JSONObject params, String client, long ms, BooleanSupplier gone)
            throws IOException, JSONException {
        JSONObject out;
        boolean initialize = "initialize".equals(method);
        if (initialize) {
            synchronized (this) { // (its tools are asked for next: it doesn't end as idle in between)
                if (over != null) throw new NotSent(over);
                lastUse = System.nanoTime();
            }
            out = new JSONObject().put("jsonrpc", "2.0").put("result", opened);
        } else {
            // Progress couldn't be passed on (the answer is one JSON message), and two agents' tokens may be the same
            JSONObject meta = params == null ? null : params.optJSONObject("_meta");
            if (meta != null) meta.remove("progressToken");
            out = ask(method, params, client, id, ms, gone);
            hideError(out);
        }
        Answer a = new Answer(200, out.put("id", id).toString());
        if (initialize) a.session = java.util.UUID.randomUUID().toString();
        return a;
    }

    private static String error(Object id, int code, String message) {
        try {
            return new JSONObject().put("jsonrpc", "2.0").put("id", id == null ? JSONObject.NULL : id)
                    .put("error", new JSONObject().put("code", code).put("message", message)).toString();
        } catch (JSONException e) {
            return "{}";
        }
    }

    /** An error may quote a value of the server's environment back; so may a tool that failed, whose result says so. */
    private void hideError(JSONObject answer) throws JSONException {
        JSONObject result = answer.optJSONObject("result");
        if (result != null && result.optBoolean("isError")) answer.put("result", hideAll(result));
        if (!answer.has("error")) return;
        JSONObject error = answer.optJSONObject("error");
        if (error == null) answer.put("error", error = new JSONObject().put("code", -32000).put("message", answer.optString("error")));
        error.put("message", hide(error.optString("message")));
        String data = String.valueOf(error.opt("data"));
        if (!hide(data).equals(data)) error.remove("data");
    }

    /** The same with hide() over every text in it, but what says how to read the rest (its kind) and a picture's bytes. */
    private Object hideAll(Object o) throws JSONException {
        if (o instanceof String) return hide((String) o);
        if (o instanceof JSONObject) {
            JSONObject in = (JSONObject) o, out = new JSONObject();
            for (java.util.Iterator<String> it = in.keys(); it.hasNext(); ) {
                String key = it.next();
                boolean keep = key.equals("type") || key.equals("mimeType") || key.equals("data") && in.has("mimeType");
                out.put(key, keep ? in.get(key) : hideAll(in.get(key)));
            }
            return out;
        }
        if (o instanceof org.json.JSONArray) {
            org.json.JSONArray in = (org.json.JSONArray) o, out = new org.json.JSONArray();
            for (int i = 0; i < in.length(); i++) out.put(hideAll(in.get(i)));
            return out;
        }
        return o;
    }

    /** The agent doesn't want that answer any more: the server hears it under its own number. */
    private void cancel(String client, Object clientId) {
        Long number = null;
        synchronized (this) {
            for (Map.Entry<Long, Wait> e : waiting.entrySet()) {
                Wait w = e.getValue();
                if (w.client != null && w.client.equals(client) && same(w.clientId, clientId)) number = e.getKey();
            }
            if (number == null) return;
            waiting.remove(number).failed = "Cancelled.";
            lastUse = System.nanoTime();
            notifyAll();
        }
        sendCancelled(number);
    }

    /** 1 isn't "1", but 1 read as an Integer is 1 read as a Long. */
    private static boolean same(Object a, Object b) {
        return a instanceof Number && b instanceof Number ? ((Number) a).doubleValue() == ((Number) b).doubleValue() : a.equals(b);
    }

    private void sendCancelled(long number) {
        try {
            send(new JSONObject().put("jsonrpc", "2.0").put("method", "notifications/cancelled")
                    .put("params", new JSONObject().put("requestId", number)));
        } catch (JSONException ignored) {
        }
    }

    // ------------------------------------------------------------ Buddy's requests

    /** Connects, once, before anything else is asked. */
    void open(long ms, BooleanSupplier gone) throws IOException {
        try {
            JSONObject r = ask("initialize", new JSONObject().put("protocolVersion", VERSION)
                    .put("capabilities", new JSONObject())
                    .put("clientInfo", new JSONObject().put("name", "Buddy").put("version", BuildInfo.VERSION)), null, null, ms, gone);
            hideError(r);
            JSONObject result = r.optJSONObject("result");
            JSONObject e = r.optJSONObject("error");
            if (result == null) throw new IOException(e != null ? e.optString("message") : "The server didn't answer \"initialize\"." + after());
            opened = result;
            send(new JSONObject().put("jsonrpc", "2.0").put("method", "notifications/initialized"));
        } catch (JSONException e) {
            throw new IOException(e.getMessage());
        }
    }

    /** One request of Buddy's own; the whole answer, with its result or its error. */
    JSONObject ask(String method, JSONObject params, long ms, BooleanSupplier gone) throws IOException, JSONException {
        JSONObject r = ask(method, params, null, null, ms, gone);
        hideError(r);
        return r;
    }

    private JSONObject ask(String method, JSONObject params, String client, Object clientId, long ms, BooleanSupplier gone)
            throws IOException, JSONException {
        Wait w = new Wait(client, clientId);
        JSONObject msg = new JSONObject().put("jsonrpc", "2.0").put("method", method);
        if (params != null) msg.put("params", params);
        final long number, until = System.nanoTime() + ms * 1_000_000;
        synchronized (this) {
            if (over != null) throw new NotSent(over);
            number = ++numbers;
            waiting.put(number, w);
            lastUse = System.nanoTime();
        }
        String why = "Cancelled.";
        try {
            send(msg.put("id", number));
            while (true) {
                synchronized (this) {
                    long left = (until - System.nanoTime()) / 1_000_000;
                    if (w.answer == null && w.failed == null && left > 0) wait(Math.min(left, 1000));
                    if (w.answer != null) return w.answer;
                    if (w.failed != null) throw new IOException(w.failed);
                }
                if (gone != null && gone.getAsBoolean()) break;
                if (System.nanoTime() - until >= 0) {
                    why = "The server didn't answer \"" + method + "\" within " + (ms < 60_000 ? ms / 1000 + " seconds."
                            : ms / 60_000 + " minutes.") + after();
                    break;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            synchronized (this) {
                waiting.remove(number);
                lastUse = System.nanoTime();
            }
        }
        if (!"initialize".equals(method)) sendCancelled(number);
        throw new IOException(why);
    }

    // ------------------------------------------------------------ its end

    synchronized boolean over() {
        return over != null;
    }

    /** Nothing goes to the server any more, and every waiting request fails with this. Its stdin is closed. */
    void close(String why) {
        fail(why);
        toServer.clear();
        toServer.add(LAST);
    }

    /** Closes when nothing was asked for ms; otherwise how long until that could be. 0: closed. */
    long closeIfIdle(long ms) {
        synchronized (this) {
            long idle = (System.nanoTime() - lastUse) / 1_000_000;
            if (over == null && !waiting.isEmpty()) return ms;
            if (over == null && idle < ms) return ms - idle;
            if (over == null) over = "The server was idle."; // (in one go with the look: no request slips in between)
        }
        close("");
        return 0;
    }

    private synchronized void fail(String why) {
        if (over == null) over = why;
        for (Wait w : waiting.values()) if (w.failed == null) w.failed = over;
        notifyAll();
    }

    private void stopped(String what) {
        String why = what + after();
        synchronized (this) {
            if (over != null) return;
            over = why;
        }
        ended.accept(why); // (before those who wait hear of it: one that asks again at once finds the failure counted)
        fail(why);
        toServer.add(LAST);
    }

    // ------------------------------------------------------------ the process's streams

    private void send(JSONObject msg) {
        toServer.add((msg.toString() + "\n").getBytes(StandardCharsets.UTF_8));
    }

    /** On a thread of its own: a server that doesn't read would hold up whoever writes to it. */
    private void write(OutputStream in) {
        try (OutputStream o = in) {
            for (byte[] b; (b = toServer.take()) != LAST; ) {
                o.write(b);
                o.flush();
            }
        } catch (IOException e) {
            // it ends (the reader says so, with its last words), or it only closed its stdin: no use either
            try {
                Thread.sleep(2000);
            } catch (InterruptedException ignored) {
            }
            stopped("The server stopped listening.");
        } catch (InterruptedException ignored) {
        }
    }

    private void read(InputStream out, Thread errors) {
        try {
            Lines lines = new Lines(out, LINE_MAX, false);
            for (String line; (line = lines.next()) != null; ) {
                if (lines.cut) tooLong(line);
                else if (!line.trim().isEmpty()) take(line);
            }
        } catch (IOException | OutOfMemoryError ignored) { // it was ended, or it is no use any more
        }
        try {
            errors.join(1000); // (its last words may come after its last message)
        } catch (InterruptedException ignored) {
        }
        stopped("The server stopped.");
    }

    private void take(String line) {
        JSONObject msg;
        try {
            msg = new JSONObject(line);
        } catch (JSONException | StackOverflowError e) { // a greeting, a log line
            if (!line.trim().startsWith("{")) say(line); // (half a message stays out: it may be another chat's answer)
            return;
        }
        Object id = msg.isNull("id") ? null : msg.opt("id");
        if (msg.has("method")) {
            if (id != null) refuse(msg.optString("method"), id);
            return; // (its notifications: nobody listens for them)
        }
        if (!(id instanceof Number) || !msg.has("result") && !msg.has("error")) return;
        synchronized (this) {
            Wait w = waiting.get(((Number) id).longValue());
            if (w == null) return; // cancelled, or too late
            w.answer = msg;
            notifyAll();
        }
    }

    /** A request of the server's (sampling, roots, elicitation): which agent it is for can't be told, and Buddy has none of it. */
    private void refuse(String method, Object id) {
        try {
            JSONObject r = new JSONObject().put("jsonrpc", "2.0").put("id", id);
            send("ping".equals(method) ? r.put("result", new JSONObject()) : r.put("error", new JSONObject()
                    .put("code", -32601).put("message", "Buddy doesn't offer \"" + method + "\".")));
        } catch (JSONException ignored) {
        }
    }

    private static final Pattern ID_FIRST = Pattern.compile("^\\s*\\{\\s*(?:\"jsonrpc\"\\s*:\\s*\"2\\.0\"\\s*,\\s*)?\"id\"\\s*:\\s*(\\d{1,18})\\s*,"),
            ID_LAST = Pattern.compile("[,{]\\s*\"id\"\\s*:\\s*(\\d{1,18})\\s*(?:,\\s*\"jsonrpc\"\\s*:\\s*\"2\\.0\"\\s*)?\\}\\s*$"),
            NO_ANSWER = Pattern.compile("^\\s*\\{\\s*(?:\"jsonrpc\"\\s*:\\s*\"2\\.0\"\\s*,\\s*)?\"method\"\\s*:");

    /** A message over the limit, of which only the start and the end are here: the request it answers fails, or, if that can't be told, all. */
    private void tooLong(String ends) {
        String[] part = ends.split("\n", 2);
        Matcher first = ID_FIRST.matcher(part[0]), last = ID_LAST.matcher(part[1]);
        long number = first.find() ? Long.parseLong(first.group(1)) : last.find() ? Long.parseLong(last.group(1)) : -1;
        if (number < 0 && NO_ANSWER.matcher(part[0]).find()) return;
        synchronized (this) {
            for (Map.Entry<Long, Wait> e : waiting.entrySet()) {
                if (number < 0 || number == e.getKey()) e.getValue().failed = "The server's answer is longer than Buddy takes ("
                        + LINE_MAX / 1024 / 1024 + " MB).";
            }
            notifyAll();
        }
    }

    private void listen(InputStream err) {
        try {
            Lines lines = new Lines(err, 64 * 1024, true);
            for (String line; (line = lines.next()) != null; ) say(line);
        } catch (IOException ignored) {
        }
    }

    private void say(String line) {
        line = hide(line.replaceAll("\u001b\\[[0-9;?]*[ -/]*[@-~]", "")).trim(); // (without a terminal's colours)
        if (line.isEmpty()) return;
        if (line.length() > KEPT_CHARS) line = line.substring(0, KEPT_CHARS) + "…";
        synchronized (said) {
            said.add(line);
            if (said.size() > KEPT_LINES) said.remove();
        }
        if (shown != null) shown.accept(said());
    }

    /** Its last lines on stderr (and what it wrote to stdout that is no message). */
    private String said() {
        synchronized (said) {
            return String.join("\n", said);
        }
    }

    private String after() {
        String s = said();
        return s.isEmpty() ? "" : "\n" + s;
    }

    /** Without the values of its environment. One of a few characters ("1") goes only where it stands alone. */
    private String hide(String s) {
        for (String v : secrets) {
            s = v.length() > 3 ? s.replace(v, "…") : s.replaceAll("(?<![\\p{L}\\p{N}])" + Pattern.quote(v) + "(?![\\p{L}\\p{N}])", "…");
        }
        return s;
    }

    /** Lines of a stream, none kept longer than max bytes. */
    static final class Lines {
        private static final int ENDS = 256;
        private final InputStream in;
        private final int max;
        /** A carriage return ends a line too (a download's progress). */
        private final boolean returns;
        private final byte[] buf = new byte[16 * 1024];
        private int at, len;
        /** The last line was longer than max: next gave its first and its last ENDS bytes, as two lines. */
        boolean cut;

        Lines(InputStream in, int max, boolean returns) {
            this.in = in;
            this.max = max;
            this.returns = returns;
        }

        /** The next line without its end, or null after the last. */
        String next() throws IOException {
            ByteArrayOutputStream line = new ByteArrayOutputStream();
            byte[] first = null, last = null;
            boolean any = false;
            while (true) {
                if (at == len) {
                    len = in.read(buf);
                    at = 0;
                    if (len <= 0) {
                        len = 0;
                        if (!any) return null;
                        break;
                    }
                }
                any = true;
                int from = at;
                while (at < len && buf[at] != '\n' && !(returns && buf[at] == '\r')) at++;
                if (first == null && line.size() + at - from > max) {
                    line.write(buf, from, Math.min(ENDS, at - from));
                    byte[] all = line.toByteArray();
                    first = java.util.Arrays.copyOf(all, Math.min(ENDS, all.length));
                    last = new byte[0];
                    line = new ByteArrayOutputStream();
                }
                if (first == null) line.write(buf, from, at - from);
                else last = end(last, buf, from, at);
                if (at < len) { // (at the line's end, which goes too)
                    at++;
                    break;
                }
            }
            cut = first != null;
            if (cut) return text(first).replace('\n', ' ') + "\n" + text(last);
            String s = text(line.toByteArray());
            return s.endsWith("\r") ? s.substring(0, s.length() - 1) : s;
        }

        /** The last ENDS bytes of both. */
        private static byte[] end(byte[] before, byte[] b, int from, int to) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            o.write(before, 0, before.length);
            o.write(b, from, to - from);
            byte[] all = o.toByteArray();
            return java.util.Arrays.copyOfRange(all, Math.max(0, all.length - ENDS), all.length);
        }

        private static String text(byte[] b) {
            return new String(b, StandardCharsets.UTF_8);
        }
    }

    // ------------------------------------------------------------ what the user types

    /**
     * A command line as its words: quotes and a backslash keep a space, as in a shell, and nothing else means anything
     * ("$HOME", "~", "|" stay as they are). Null when a quote isn't closed.
     */
    static List<String> words(String line) {
        List<String> words = new ArrayList<>();
        StringBuilder w = null;
        char quote = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i), next = i + 1 < line.length() ? line.charAt(i + 1) : 0;
            if (quote == 0 && Character.isWhitespace(c)) {
                if (w != null) words.add(w.toString());
                w = null;
                continue;
            }
            if (w == null) w = new StringBuilder();
            if (c == quote) quote = 0;
            else if (quote == 0 && (c == '"' || c == '\'')) quote = c;
            else if (c == '\\' && next != 0 && (quote == 0 || quote == '"' && (next == '"' || next == '\\'))) {
                w.append(next);
                i++;
            } else w.append(c);
        }
        if (quote != 0) return null;
        if (w != null) words.add(w.toString());
        return words;
    }

    /** The line that words reads back as these. */
    static String line(List<String> words) {
        StringBuilder b = new StringBuilder();
        for (String w : words) {
            if (b.length() > 0) b.append(' ');
            b.append(w.matches("[^\\s\"'\\\\]+") ? w : "'" + w.replace("'", "'\\''") + "'");
        }
        return b.toString();
    }

    /** A name a program can find in its environment. */
    static boolean envName(String name) {
        return name.matches("[A-Za-z_][A-Za-z0-9_]*");
    }

    /** Fits in one line of the editor and of the process's stdin. */
    static boolean oneLine(String s) {
        return s.indexOf('\n') < 0 && s.indexOf('\r') < 0 && s.indexOf('\0') < 0;
    }
}
