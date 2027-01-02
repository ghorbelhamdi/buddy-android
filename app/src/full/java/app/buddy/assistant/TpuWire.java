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

    /** A piece of the answer, as the delta of a streamed chunk; null when there is nothing in it to tell. */
    JSONObject piece(String json) throws JSONException {
        JSONObject m = new JSONObject(json), delta = new JSONObject();
        String t = text(m.opt("content"));
        if (!t.isEmpty()) {
            said.append(t);
            delta.put("content", t);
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
            int at = calls.length();
            JSONObject c = new JSONObject().put("id", "call_" + Integer.toHexString(System.identityHashCode(this)) + "_" + at).put("type", "function")
                    .put("function", new JSONObject().put("name", f.optString("name")).put("arguments", arguments(f.opt("arguments")).toString()));
            calls.put(c);
            out.put(new JSONObject(c.toString()).put("index", at));
        }
        if (out.length() > 0) delta.put("tool_calls", out);
        return delta.length() == 0 ? null : delta;
    }

    /**
     * Why the answer ended, in OpenAI's words. end: what the library said at its end, or null; all: the tokens of the whole
     * conversation now, of the window's.
     */
    String reason(String end, int written, int all, int window) {
        if (calls.length() > 0) return "tool_calls";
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
