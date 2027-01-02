package app.buddy.assistant;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;

/**
 * Between an agent's request (OpenAI's chat completions, as llama.cpp's server takes it) and LiteRT-LM's messages: the
 * conversation so far and the message to answer, and back the answer's pieces. Without Android: tools/tpuwire-test.sh runs it.
 */
final class TpuWire {
    /** The conversation before the message to answer, that message, and the tools; each as LiteRT-LM's JSON. */
    final JSONArray history = new JSONArray();
    JSONObject message;
    final JSONArray tools;
    final boolean stream, usage;
    /** At most so many tokens of an answer; -1: no limit of the request's. */
    final int most;

    TpuWire(JSONObject request) throws JSONException {
        stream = request.optBoolean("stream");
        JSONObject options = request.optJSONObject("stream_options");
        usage = options != null && options.optBoolean("include_usage");
        int n = request.optInt("max_completion_tokens", request.optInt("max_tokens", -1));
        most = n > 0 ? n : -1;
        JSONArray t = request.optJSONArray("tools");
        tools = t == null || "none".equals(request.optString("tool_choice")) ? new JSONArray() : t;
        JSONArray in = request.optJSONArray("messages");
        if (in == null || in.length() == 0) throw new JSONException("The request has no messages.");
        StringBuilder system = new StringBuilder(); // (the model's template takes one, at the start)
        JSONArray talk = new JSONArray();
        Map<String, String> names = new HashMap<>(); // (a tool's answer names its call's id, LiteRT-LM wants the tool's name)
        for (int i = 0; i < in.length(); i++) {
            JSONObject m = in.getJSONObject(i);
            String role = m.optString("role"), text = text(m.opt("content"));
            if ("system".equals(role) || "developer".equals(role)) {
                if (!text.isEmpty()) system.append(system.length() > 0 ? "\n\n" : "").append(own(text));
            } else if ("assistant".equals(role)) {
                JSONObject o = new JSONObject().put("role", "assistant");
                if (!text.isEmpty()) o.put("content", words(text));
                JSONArray calls = m.optJSONArray("tool_calls"), made = new JSONArray();
                for (int j = 0; calls != null && j < calls.length(); j++) {
                    JSONObject f = calls.getJSONObject(j).optJSONObject("function");
                    if (f == null) continue;
                    names.put(calls.getJSONObject(j).optString("id"), f.optString("name"));
                    made.put(new JSONObject().put("type", "function").put("function",
                            new JSONObject().put("name", f.optString("name")).put("arguments", arguments(f.opt("arguments")))));
                }
                if (made.length() > 0) o.put("tool_calls", made);
                if (o.length() > 1) talk.put(o);
            } else if ("tool".equals(role)) {
                String name = names.get(m.optString("tool_call_id"));
                JSONObject answer = new JSONObject().put("type", "tool_response").put("name", name == null ? m.optString("name", "tool") : name)
                        .put("response", text);
                JSONObject last = talk.length() == 0 ? null : talk.getJSONObject(talk.length() - 1);
                if (last != null && "tool".equals(last.optString("role"))) last.getJSONArray("content").put(answer); // (calls made at once)
                else talk.put(new JSONObject().put("role", "tool").put("content", new JSONArray().put(answer)));
            } else talk.put(new JSONObject().put("role", "user").put("content", words(text)));
        }
        if (talk.length() == 0 || "assistant".equals(talk.getJSONObject(talk.length() - 1).optString("role")))
            throw new JSONException("The request's last message isn't one to answer.");
        if (system.length() > 0) history.put(new JSONObject().put("role", "system").put("content", words(system.toString())));
        for (int i = 0; i < talk.length() - 1; i++) history.put(talk.get(i));
        message = talk.getJSONObject(talk.length() - 1);
    }

    private static final java.util.regex.Pattern OPENCODE = java.util.regex.Pattern.compile("^You are an AI agent running in OpenCode.*?\n"
            + "(<mcp_instructions>.*?</mcp_instructions>\n)?\\s*Instructions from: [^\n]*\n", java.util.regex.Pattern.DOTALL);

    /**
     * OpenCode's prompt without what it says of itself, before Buddy's instructions: 700 tokens on editing code, a sixth of
     * this model's window, and no tool it speaks of is there. Another prompt, or one that looks otherwise, stays whole.
     */
    static String own(String system) {
        java.util.regex.Matcher m = OPENCODE.matcher(system);
        return m.find() ? (m.group(1) == null ? "" : m.group(1) + "\n") + system.substring(m.end()) : system;
    }

    private static JSONArray words(String text) throws JSONException {
        return new JSONArray().put(new JSONObject().put("type", "text").put("text", text));
    }

    /** A message's content as words: pictures and sound aren't for this model. */
    private static String text(Object content) {
        if (content instanceof String) return (String) content;
        StringBuilder b = new StringBuilder();
        if (content instanceof JSONArray) for (int i = 0; i < ((JSONArray) content).length(); i++) {
            JSONObject p = ((JSONArray) content).optJSONObject(i);
            if (p == null) continue;
            String t = "text".equals(p.optString("type")) ? p.optString("text") : p.has("type") ? "(an attachment this model can't see)" : "";
            if (!t.isEmpty()) b.append(b.length() > 0 ? "\n" : "").append(t);
        }
        return b.toString();
    }

    /** A call's arguments: agents send them as a text of JSON. */
    private static JSONObject arguments(Object a) {
        if (a instanceof JSONObject) return (JSONObject) a;
        try {
            return new JSONObject(String.valueOf(a));
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    // ---- the answer

    private final StringBuilder said = new StringBuilder(), thought = new StringBuilder();
    private final JSONArray calls = new JSONArray();
    /**
     * About how many tokens the calls have that came as one piece. The library tells of a call once it is whole, and on this
     * chip not how many tokens it wrote: how long those took isn't known, so such an answer says nothing of the speed.
     */
    int uncounted;
    /** The answer so far while it may still be a call in words (see written). */
    private final StringBuilder held = new StringBuilder();

    /** A piece of the answer, as the delta of a streamed chunk; null when there is nothing in it to tell. */
    JSONObject piece(String json) throws JSONException {
        JSONObject m = new JSONObject(json), delta = new JSONObject();
        String t = text(m.opt("content"));
        if (!t.isEmpty()) {
            held.append(t);
            if (said.length() > 0 || calls.length() > 0 || !mayBeCall(held.toString())) tell(delta);
        }
        JSONObject channels = m.optJSONObject("channels");
        if (channels != null) {
            StringBuilder b = new StringBuilder();
            for (java.util.Iterator<String> k = channels.keys(); k.hasNext(); ) b.append(channels.optString(k.next()));
            if (b.length() > 0) {
                thought.append(b);
                delta.put("reasoning_content", b.toString());
            }
        }
        JSONArray made = m.optJSONArray("tool_calls"), out = new JSONArray();
        for (int i = 0; made != null && i < made.length(); i++) {
            JSONObject f = made.getJSONObject(i).optJSONObject("function");
            if (f == null) continue;
            JSONObject args = arguments(f.opt("arguments"));
            if (held.length() > 0) { // (what came before a call that came as one: a call without its mark, or words)
                String before = held.toString().trim();
                JSONArray own = before.indexOf('{') < 0 && before.indexOf('(') < 0 ? null : written(before);
                if (own == null) tell(delta);
                else {
                    held.setLength(0);
                    for (int j = 0; j < own.length(); j++) {
                        JSONObject o = own.getJSONObject(j);
                        if (!o.getString("name").equals(f.optString("name")) || !o.getJSONObject("arguments").toString().equals(args.toString()))
                            out.put(call(o.getString("name"), o.getJSONObject("arguments"))); // (not the same one twice)
                    }
                }
            }
            JSONObject c = call(f.optString("name"), args);
            uncounted += Math.max(1, c.getJSONObject("function").toString().length() / 4);
            out.put(c);
        }
        if (out.length() > 0) delta.put("tool_calls", out);
        return delta.length() == 0 ? null : delta;
    }

    /** Part of the answer is kept back for now. */
    boolean holds() {
        return held.length() > 0;
    }

    /** The answer is over: what was kept back, as the call it is or as words; null when nothing was. */
    JSONObject rest() throws JSONException {
        if (held.length() == 0) return null;
        JSONArray own = written(held.toString().trim()), out = new JSONArray();
        if (own == null) return words();
        held.setLength(0);
        for (int i = 0; i < own.length(); i++) out.put(call(own.getJSONObject(i).getString("name"), own.getJSONObject(i).getJSONObject("arguments")));
        return new JSONObject().put("tool_calls", out);
    }

    /** What was kept back, as words; null when nothing was. */
    JSONObject words() throws JSONException {
        if (held.length() == 0) return null;
        JSONObject delta = new JSONObject();
        tell(delta);
        return delta;
    }

    private void tell(JSONObject delta) throws JSONException {
        said.append(held);
        delta.put("content", held.toString());
        held.setLength(0);
    }

    private JSONObject call(String name, JSONObject arguments) throws JSONException {
        int at = calls.length();
        JSONObject c = new JSONObject().put("id", "call_" + Integer.toHexString(System.identityHashCode(this)) + "_" + at).put("type", "function")
                .put("function", new JSONObject().put("name", name).put("arguments", arguments.toString()));
        calls.put(c);
        return new JSONObject(c.toString()).put("index", at);
    }

    private String tool(int i) {
        JSONObject f = tools.optJSONObject(i) == null ? null : tools.optJSONObject(i).optJSONObject("function");
        return f == null ? "" : f.optString("name");
    }

    /** An answer that begins like this can still turn out to be one of the request's tools, called in words. */
    private boolean mayBeCall(String s) {
        s = s.trim();
        for (int i = 0; i < tools.length(); i++) {
            String n = tool(i);
            if (n.isEmpty()) continue;
            if (n.startsWith(s)) return true; // (also nothing but a space or a new line yet)
            if (s.startsWith(n) && "{(".indexOf(s.substring(n.length()).trim().charAt(0)) >= 0) return true;
        }
        return false;
    }

    /**
     * The model now and then leaves out the mark before a call, mostly when the request isn't in English, and the library
     * then takes it for words: phone_set_timer{label:<|"|>Tea<|"|>,seconds:600}, phone_set_alarm(time="07:00"), or only a
     * tool's name. The calls, each {name, arguments}, when the whole answer reads as calls of tools of the request, with
     * all the arguments they have to have; else null.
     */
    private JSONArray written(String s) throws JSONException {
        for (int i = 0; i < tools.length(); i++) {
            String n = tool(i);
            if (n.isEmpty() || !s.startsWith(n)) continue;
            String r = s.substring(n.length()).trim();
            if (!r.isEmpty() && "{(".indexOf(r.charAt(0)) < 0) continue; // (another tool's name begins with this one's)
            JSONObject a = new JSONObject();
            JSONArray more = null;
            if (!r.isEmpty()) {
                Written w = new Written(r);
                try {
                    a = w.object(0);
                } catch (JSONException e) {
                    return null;
                }
                r = r.substring(w.at).trim();
                if (!r.isEmpty() && (more = written(r)) == null) return null;
            }
            JSONObject p = tools.getJSONObject(i).getJSONObject("function").optJSONObject("parameters");
            JSONArray must = p == null ? null : p.optJSONArray("required");
            for (int j = 0; must != null && j < must.length(); j++) if (!a.has(must.getString(j))) return null;
            JSONArray all = new JSONArray().put(new JSONObject().put("name", n).put("arguments", a));
            for (int j = 0; more != null && j < more.length(); j++) all.put(more.get(j));
            return all;
        }
        return null;
    }

    /** Reads a call's arguments as the model writes them: {key:value,…} or (key=value,…), a text in <|"|> or in quotes. */
    private static final class Written {
        private static final String MARK = "<|\"|>";
        private final String s;
        int at;

        Written(String s) {
            this.s = s;
        }

        /** The next character that isn't a space; 0 at the end. */
        private char next() {
            while (at < s.length() && Character.isWhitespace(s.charAt(at))) at++;
            return at < s.length() ? s.charAt(at) : 0;
        }

        private static JSONException no() {
            return new JSONException("not a call");
        }

        JSONObject object(int deep) throws JSONException {
            char end = next() == '(' ? ')' : '}';
            at++;
            JSONObject o = new JSONObject();
            while (next() != end) {
                String key = next() == '"' || s.startsWith(MARK, at) ? String.valueOf(value(deep)) : word();
                if (key.isEmpty() || next() != ':' && next() != '=') throw no();
                at++;
                o.put(key, value(deep));
                if (next() == ',') at++;
                else if (next() != end) throw no();
            }
            at++;
            return o;
        }

        private String word() {
            int from = at;
            while (at < s.length() && (Character.isLetterOrDigit(s.charAt(at)) || "_-.+".indexOf(s.charAt(at)) >= 0)) at++;
            return s.substring(from, at);
        }

        private Object value(int deep) throws JSONException {
            char c = next();
            if (c == 0 || deep > 8) throw no();
            if (s.startsWith(MARK, at)) {
                int from = at + MARK.length(), to = s.indexOf(MARK, from);
                if (to < 0) throw no();
                at = to + MARK.length();
                return s.substring(from, to);
            }
            if (c == '"') {
                int from = at++;
                while (at < s.length() && s.charAt(at) != '"') at += s.charAt(at) == '\\' ? 2 : 1;
                if (at >= s.length()) throw no();
                return new JSONArray("[" + s.substring(from, ++at) + "]").getString(0);
            }
            if (c == '{') return object(deep + 1);
            if (c == '[') {
                at++;
                JSONArray a = new JSONArray();
                while (next() != ']') {
                    a.put(value(deep + 1));
                    if (next() == ',') at++;
                    else if (next() != ']') throw no();
                }
                at++;
                return a;
            }
            String w = word();
            if ("true".equals(w) || "false".equals(w)) return "true".equals(w);
            if ("null".equals(w)) return JSONObject.NULL;
            if (w.matches("-?\\d{1,15}")) return Long.parseLong(w);
            if (w.matches("-?\\d{1,15}\\.\\d{1,15}")) return Double.parseDouble(w);
            throw no();
        }
    }

    /**
     * Why the answer ended, in OpenAI's words. end: what the library said at its end, or null; all: the tokens of the whole
     * conversation now, of the window's.
     */
    String reason(String end, int written, int all, int window) {
        if (calls.length() > 0) return "tool_calls"; // (rest first: it may be one)
        if (window > 0 && all >= window - 8) return "length"; // (full)
        if (most > 0 && written >= most) return "length"; // (the library calls that an ordinary end)
        String why = "";
        try {
            if (end != null) why = new JSONObject(end).optString("finish_reason");
        } catch (JSONException ignored) {
        }
        return why.toLowerCase(java.util.Locale.ROOT).contains("length") || why.toLowerCase(java.util.Locale.ROOT).contains("max") ? "length" : "stop";
    }

    /** One chunk of a streamed answer. */
    static JSONObject chunk(String id, String model, JSONObject delta, String reason) throws JSONException {
        return new JSONObject().put("id", id).put("object", "chat.completion.chunk").put("created", System.currentTimeMillis() / 1000)
                .put("model", model).put("choices", new JSONArray().put(new JSONObject().put("index", 0).put("delta", delta)
                        .put("finish_reason", reason == null ? JSONObject.NULL : reason)));
    }

    /** The count of a request and its answer: all is every token of the conversation, written those of the answer. */
    static JSONObject usage(int all, int written) throws JSONException {
        return new JSONObject().put("prompt_tokens", Math.max(0, all - written)).put("completion_tokens", written).put("total_tokens", all);
    }

    /** How long a request and its answer took (nanoseconds), in the words of llama.cpp's log, which LastSpeed reads. */
    static String speed(JSONObject usage, long read, long wrote) {
        return String.format(java.util.Locale.US, "| prompt eval time = %.2f ms / %d tokens%n| eval time = %.2f ms / %d tokens",
                read / 1e6, usage.optInt("prompt_tokens"), wrote / 1e6, usage.optInt("completion_tokens"));
    }

    /** What it is doing, as llama.cpp's server tells it (SlotProgress reads it). How far it has read, the library doesn't say. */
    static String slots(int task, boolean working, int written) {
        return "[{\"id\":0,\"id_task\":" + task + ",\"is_processing\":" + working + ",\"n_decoded\":" + written + "}]";
    }

    /** The whole answer, for a request that isn't streamed. */
    JSONObject whole(String id, String model, String reason, JSONObject usage) throws JSONException {
        JSONObject m = new JSONObject().put("role", "assistant").put("content", said.length() == 0 && calls.length() > 0 ? JSONObject.NULL : said.toString());
        if (thought.length() > 0) m.put("reasoning_content", thought.toString());
        if (calls.length() > 0) m.put("tool_calls", calls);
        return new JSONObject().put("id", id).put("object", "chat.completion").put("created", System.currentTimeMillis() / 1000).put("model", model)
                .put("choices", new JSONArray().put(new JSONObject().put("index", 0).put("message", m).put("finish_reason", reason))).put("usage", usage);
    }

    /** An error as llama.cpp's server says it. tokens above 0: the request is too long for the model (OldResults reads the count). */
    static JSONObject error(int code, String message, int tokens, int window) throws JSONException {
        JSONObject e = new JSONObject().put("code", code).put("message", message).put("type", tokens > 0 ? "exceed_context_size_error" : "server_error");
        if (tokens > 0) e.put("n_prompt_tokens", tokens).put("n_ctx", window);
        return new JSONObject().put("error", e);
    }

    /**
     * The library's words for a conversation that doesn't fit: how many tokens it has ("Exceeding the maximum number of
     * tokens allowed: 13509 >= 4096"), or about how many where it doesn't say; else 0.
     */
    static int tooLong(String why, TpuWire w, int window) {
        String s = why == null ? "" : why.toLowerCase(java.util.Locale.ROOT);
        if (!s.contains("too long") && !s.contains("exceed") && !s.contains("maximum number of tokens") && !s.contains("max number of tokens")) return 0;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,9}) >=? " + window + "\\b").matcher(s);
        if (m.find()) return Math.max(window + 1, Integer.parseInt(m.group(1)));
        int bytes = (w.history.toString() + w.tools + w.message).getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        return Math.max(window + 1, bytes / 4);
    }
}
