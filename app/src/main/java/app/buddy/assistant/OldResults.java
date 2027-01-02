package app.buddy.assistant;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Keeps a long run of a lite chat inside the window of its model on this phone. OpenCode sends the whole conversation
 * with every request, and nothing sums it up there (see buddy-run): a run that read some long pages ended with the
 * engine's "exceeds the available context size", its work lost. So once a request comes near the window, the contents
 * of the oldest tool results are replaced by a fixed note, as OpenCode 1 did by itself (2.x has no setting for it). The
 * instructions, the tools, what the user and the model said, the model's calls and the results it hasn't read yet stay
 * as they are, and so do the last ones it read, as long as there is room for them.
 *
 * Few large steps, not a little with each request: the engines keep what they have read, and read everything after a
 * change again. What was replaced once is replaced the same way in every later request.
 *
 * Plain Java and org.json (tools/old-results-test.sh runs it on a computer).
 */
final class OldResults {
    /** OpenCode 1's own words. They ask for nothing: a tool called again can do something twice. */
    static final String NOTE = "[Old tool result content cleared]";
    /** Where a message of the user's starts in the result of one of Buddy's tools (Untrusted.updateMark): it stays. */
    private static final String USER = "[BUDDY_USER_UPDATE";
    /**
     * What a command that went on in the background printed, as OpenCode hands it over once it ended: a message of the
     * user's role, with the command in its first tag. (As it is: with a "> at the end of a line in the command itself,
     * what follows there counts as printed. The model's call has it too.)
     */
    private static final String BACKGROUND = "<background-result ", BACKGROUND_TEXT = "\">\n", BACKGROUND_END = "\n</background-result>";
    /** Results up to this many bytes stay (some 200 tokens): there is little to gain. */
    private static final int SMALL = 600;
    /**
     * Bytes of JSON a token takes in what the engine hasn't counted yet. Measured with Gemma's and Qwen's tokenizers:
     * English pages and screens 2.9 to 3.2, other languages 3.0 to 5.8, code 4.0 to 4.3, file lists 1.6 to 1.8, hex 1.2
     * (where this is too few tokens, the engine's refusal says so).
     */
    private static final int BYTES = 3;

    /**
     * A conversation: what stands for which result, the engine's last count of it with its size and its number of
     * messages then, and the tokens of the answer to it.
     */
    private static final class Talk {
        final Map<String, String> instead = new HashMap<>();
        long tokens, size, wrote;
        int messages;
        /** So many answers in a row were cut for lack of room, and whether the next request still has to make some. */
        int cuts;
        boolean cut;
    }

    /** The latest few conversations (chats run at the same time). In memory only: after a restart it is chosen anew. */
    private static final Map<String, Talk> TALKS = new LinkedHashMap<String, Talk>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Talk> e) {
            return size() > 8;
        }
    };

    private final Talk talk;
    private final long window;
    private final byte[] raw;
    private final JSONObject req;
    private final JSONArray messages;
    /** Of each message, as it goes on: its bytes. */
    private final long[] sizes;
    /**
     * Of each tool result (null for other messages): which one it is, its tool, its text as OpenCode sent it and as it
     * goes on, and the tag before it (only a background command's has one).
     */
    private final String[] ids, tools, texts, now, tags;
    /** The first message after the model's last one: it hasn't read the results from here on. */
    private int fresh;
    private long size, tokens;
    private boolean changed;
    /** Old results went since the engine's last count. */
    private boolean cleared;
    private double dense;
    private String tail = "";

    private OldResults(Talk talk, long window, byte[] raw, JSONObject req) throws JSONException {
        this.talk = talk;
        this.window = window;
        this.raw = raw;
        this.req = req;
        messages = req.getJSONArray("messages");
        int n = messages.length();
        sizes = new long[n];
        ids = new String[n];
        tools = new String[n];
        texts = new String[n];
        now = new String[n];
        tags = new String[n];
        boolean asked = false; // (the user's message is the first of that role)
        Map<String, String> called = new HashMap<>();
        for (int i = 0; i < n; i++) {
            JSONObject m = messages.getJSONObject(i);
            String role = m.optString("role"), id = m.optString("tool_call_id");
            if ("assistant".equals(role)) {
                fresh = i + 1;
                JSONArray calls = m.optJSONArray("tool_calls");
                for (int k = 0; calls != null && k < calls.length(); k++) {
                    JSONObject f = calls.getJSONObject(k).optJSONObject("function");
                    if (f != null) called.put(calls.getJSONObject(k).optString("id"), f.optString("name"));
                }
            } else if ("tool".equals(role) && !id.isEmpty()) {
                result(i, id, called.containsKey(id) ? called.get(id) : "", "", text(m));
            } else if ("user".equals(role)) {
                String t = text(m);
                int from = asked && t.startsWith(BACKGROUND) && t.endsWith(BACKGROUND_END) ? t.indexOf(BACKGROUND_TEXT) : -1;
                int to = t.length() - BACKGROUND_END.length();
                if (from >= 0 && (from += BACKGROUND_TEXT.length()) <= to) result(i, "", "", t.substring(0, from), t.substring(from, to));
                asked = true;
            }
        }
        size = req.has("tools") ? utf8(String.valueOf(req.get("tools"))) : 0;
        long said = 0; // the model, since the last count
        for (int i = 0; i < n; i++) {
            String instead = ids[i] == null ? null : talk.instead.get(ids[i]);
            if (instead != null && (i < fresh || !instead.startsWith(NOTE))) put(i, instead);
            sizes[i] = utf8(messages.getJSONObject(i).toString());
            size += sizes[i];
            if (i >= talk.messages && "assistant".equals(messages.getJSONObject(i).optString("role"))) said += sizes[i];
        }
        // (the engine counted the model's own words too, with its thinking, which doesn't come back)
        tokens = talk.tokens > 0 ? talk.tokens + Math.min(said / BYTES, talk.wrote) + (size - said - talk.size) / BYTES : size / BYTES;
        answerRoom();
    }

    private void result(int i, String id, String tool, String tag, String text) {
        String content = String.valueOf(messages.optJSONObject(i).opt("content"));
        ids[i] = id + "/" + content.length() + "/" + content.hashCode(); // (should an id come twice)
        tools[i] = tool;
        tags[i] = tag;
        texts[i] = now[i] = text;
    }

    /**
     * A request on its way to the engine. talk names the conversation and its model; window is the model's, in tokens.
     * Null when it isn't a chat request that can be read, or the window isn't known: it goes on as it came.
     */
    static OldResults of(String talk, long window, byte[] body) {
        if (window <= 0) return null;
        try {
            JSONObject req = new JSONObject(new String(body, StandardCharsets.UTF_8));
            Talk t;
            synchronized (TALKS) {
                t = TALKS.get(talk);
                if (t == null) TALKS.put(talk, t = new Talk());
            }
            synchronized (t) {
                OldResults r = new OldResults(t, window, body, req);
                if (t.cut || r.tokens > r.most()) r.clear(t.cuts > 1 ? window - window / 4 : r.most());
                t.cut = false;
                return r;
            }
        } catch (Exception e) { // (JSONException is a RuntimeException elsewhere than on Android)
            return null;
        }
    }

    /** What goes to the engine: the very bytes that came, unless something in them was replaced. */
    byte[] body() {
        return changed ? req.toString().getBytes(StandardCharsets.UTF_8) : raw;
    }

    /**
     * The engine refused the request with this error. True: it was too long, and body() is a shorter one to send
     * instead. False: another error, or nothing is left to shorten, and the engine's error goes to the agent. Old
     * results go first, by themselves: what the model hasn't read is cut only once the engine says that this isn't
     * enough. It refuses before it reads anything, so to ask it costs next to nothing (TRIES).
     */
    boolean refused(String error) {
        long n = count(error);
        if (n < 0) return false;
        synchronized (talk) {
            // the new results' tokens a byte, from the engine's last two counts when only these differ between them
            if (talk.tokens > 0 && !cleared && Math.abs(size - talk.size) > SMALL)
                dense = (double) (n - talk.tokens) / (size - talk.size);
            tokens = n;
            counted(n, 0);
            cleared = false;
            long before = size;
            clear(most());
            if (!cleared) shorten(likely(dense > 0 ? dense : (double) n / size));
            return size < before;
        }
    }

    /** So often a refused request is sent again: without its old results, then with a new one cut, and cut better. */
    static final int TRIES = 3;

    /** Some of the answer as it comes in: at its end is why it ended, and the engine's count of the request and of it. */
    void saw(byte[] b, int n) {
        String s = tail + new String(b, 0, n, StandardCharsets.ISO_8859_1);
        tail = s.substring(Math.max(0, s.length() - 4096));
    }

    /** (In the model's own words such a quotation mark has a backslash before it.) */
    private static final Pattern USED = Pattern.compile("(?<!\\\\)\"prompt_tokens\"\\s*:\\s*(\\d{1,9})"),
            WROTE = Pattern.compile("(?<!\\\\)\"completion_tokens\"\\s*:\\s*(\\d{1,9})"),
            CUT = Pattern.compile("(?<!\\\\)\"finish_reason\"\\s*:\\s*\"length\"");

    private long last(Pattern p) {
        long n = 0;
        for (Matcher m = p.matcher(tail); m.find(); ) n = Long.parseLong(m.group(1));
        return n;
    }

    /**
     * The answer is through. When it was cut with less room than it gets in a short chat (a quarter of the window),
     * the next request makes some, however long it is: OpenCode has the model go on twice, then it ends the run, and
     * thinking that was cut, or a call, isn't in the next request, which would have the same small room again.
     */
    void answered() {
        long n = last(USED), wrote = last(WROTE);
        if (n > 0) synchronized (talk) {
            counted(n, wrote);
            talk.cut = wrote > 0 && wrote < window / 4 && CUT.matcher(tail).find();
            talk.cuts = talk.cut ? talk.cuts + 1 : 0;
        }
    }

    private void counted(long n, long wrote) {
        talk.tokens = n;
        talk.size = size;
        talk.messages = sizes.length;
        talk.wrote = wrote;
    }

    /** An eighth of the window is kept for the answer (see answered() for one that needs more). */
    private long most() {
        return window - window / 8;
    }

    /** Tokens a byte, kept to what tokenizers do (see BYTES). */
    private static double likely(double tokensPerByte) {
        return Math.max(1.0 / 6, Math.min(1, tokensPerByte));
    }

    /**
     * The oldest results, until half the window is free. Those of the last step that had a long one stay (the page the
     * model works with), and so does a skill's text: they only go, the oldest first, when there is still more than
     * `most` without the others.
     */
    private void clear(long most) {
        double perByte = talk.tokens > 0 ? likely((double) talk.tokens / talk.size) : 1.0 / BYTES; // (this conversation's own)
        int recent = sizes.length - 1;
        while (recent >= 0 && !lengthy(recent)) recent--;
        while (recent > 0 && !"assistant".equals(messages.optJSONObject(recent - 1).optString("role"))) recent--;
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < fresh && tokens > (pass == 0 ? window / 2 : most); i++) {
                if (!lengthy(i) || pass == 0 && (i >= recent || "skill".equals(tools[i]))) continue;
                if ("phone_ask".equals(tools[i]) || "phone_confirm".equals(tools[i])) continue; // (the user's answers)
                String user = user(i);
                cleared |= replace(i, NOTE + (user.isEmpty() ? "" : "\n\n") + user, perByte);
            }
        }
        answerRoom();
    }

    private boolean lengthy(int i) {
        return ids[i] != null && sizes[i] > SMALL && !now[i].startsWith(NOTE);
    }

    /** The results the model hasn't read are too long by themselves: the longest one loses its middle. */
    private void shorten(double dense) {
        for (int tries = 0; tries < 8 && tokens > most(); tries++) {
            int at = -1;
            for (int i = fresh; i < sizes.length; i++) if (ids[i] != null && (at < 0 || sizes[i] > sizes[at])) at = i;
            if (at < 0 || sizes[at] <= 2 * SMALL) break;
            String user = user(at), all = texts[at].substring(0, texts[at].length() - user.length());
            // (what stays of it, as a part of what goes on now: it may have been cut before)
            double part = 1 - (tokens - most()) / (sizes[at] * dense);
            int rest = now[at].length() - user.length();
            int half = (int) Math.max(SMALL, Math.min(rest * part - 100, all.length() - 1)) / 2, a = half, b = all.length() - half;
            if (a >= b) break;
            if (Character.isHighSurrogate(all.charAt(a - 1))) a--;
            if (Character.isLowSurrogate(all.charAt(b))) b++;
            if (!replace(at, all.substring(0, a) + "\n\n[" + (b - a) + " characters left out here: the result is too long for this chat]\n\n"
                    + all.substring(b) + user, dense)) break;
        }
        answerRoom();
    }

    /** False when that wouldn't be shorter. */
    private boolean replace(int i, String with, double tokensPerByte) {
        JSONObject m = messages.optJSONObject(i);
        if (tagged(i, with).length() >= String.valueOf(m.opt("content")).length()) return false;
        long was = sizes[i];
        put(i, with);
        sizes[i] = utf8(m.toString());
        talk.instead.put(ids[i], with);
        size += sizes[i] - was;
        tokens -= Math.round((was - sizes[i]) * tokensPerByte);
        return true;
    }

    private String tagged(int i, String text) {
        return tags[i].isEmpty() ? text : tags[i] + text + BACKGROUND_END;
    }

    private void put(int i, String with) {
        try {
            messages.getJSONObject(i).put("content", tagged(i, with));
            now[i] = with;
            changed = true;
        } catch (JSONException e) { // (only for a number that is none)
            throw new IllegalStateException(e);
        }
    }

    /**
     * OpenCode fits the answer it asks for to the room its longer request leaves (1,024 tokens at worst). With results
     * replaced there is more: up to a quarter of the window, which is what it asks for in a short chat.
     */
    private void answerRoom() {
        if (!changed) return;
        long room = window - tokens, want = Math.min(window / 4, room - room / 8);
        for (String k : new String[]{"max_completion_tokens", "max_tokens"}) {
            if (!req.has(k) || req.optLong(k) >= want) continue;
            try {
                req.put(k, want);
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private static final Pattern LLAMA = Pattern.compile("request \\((\\d{1,9}) tokens\\) exceeds the available context size");
    private static final Pattern OWN = Pattern.compile("exceed model context(?: \\((\\d{1,9}) of \\d{1,9} tokens used\\))?");

    /** The tokens of a request the engine refused as too long; -1 for another error. */
    private long count(String error) {
        Matcher m = LLAMA.matcher(error);
        if (m.find()) return Long.parseLong(m.group(1));
        m = OWN.matcher(error);
        if (!m.find()) return -1;
        return m.group(1) != null ? Long.parseLong(m.group(1)) : Math.max(tokens, window); // (older engines give no number)
    }

    /**
     * What the user added while the agent worked, at the end of this result; "" for none. Only Buddy's own tools hand
     * it over, and they take such a mark apart in all other text; in a command's output it would be somebody else's.
     */
    private String user(int i) {
        int at = tools[i].startsWith("phone_") ? texts[i].indexOf(USER) : -1;
        return at < 0 ? "" : texts[i].substring(at);
    }

    private static String text(JSONObject m) {
        JSONArray parts = m.optJSONArray("content");
        if (parts == null) return m.optString("content");
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject p = parts.optJSONObject(i);
            if (p != null && "text".equals(p.optString("type"))) b.append(b.length() > 0 ? "\n" : "").append(p.optString("text"));
        }
        return b.toString();
    }

    private static long utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }
}
