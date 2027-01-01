package app.buddy.assistant;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * What a model thinks, and the file or the command it writes, out of its answer as it passes through Buddy (Relay): the
 * chat shows it grow instead of "Writing the answer" for minutes. For OpenCode, which tells of its thinking only once its
 * answer is whole, and of a step only once that is over. Claude Code, Copilot and Pi send theirs in pieces themselves
 * (see typed in buddy-run); these go the same way (ChatHub.think and typing).
 *
 * Two forms: OpenAI's, whose tool calls come in pieces (llama.cpp and most services), and the Buddy Engine's, which gives
 * a call only once it is whole and says what it writes meanwhile in comment lines, that no agent looks at:
 * {@code : call <answer's id> "<the next piece, as the model writes it>"}.
 *
 * It only looks: what the agent gets stays as it came. Plain Java, so tools/live-calls-test.sh runs it on a computer. One
 * for each answer, on one thread.
 */
final class LiveCalls {
    interface Chat {
        /** The next part of what it thinks. */
        void thinks(String text);

        /** It has thought: its answer or a step begins, or the answer is over. */
        void thought();

        /** The answer has a call of this id, of any tool: OpenCode will tell of it under that. */
        void call(String id);

        /** The answer is over. known: every call of it had an id. */
        void over(boolean known);

        /** The next part of the input of this step, as JSON. name: as Claude Code calls such a tool. */
        void piece(String id, String name, String json);

        /** It has written this one whole: its agent runs it now, and tells of it once it is over. */
        void whole(String id, String name);

        /** What it wrote was no call after all. */
        void none();
    }

    /**
     * What a request is. Without tools it is no turn of the chat: OpenCode asks for its title so. Nor is one for a summary
     * of a long chat, which has the tools with it and can be under way beside a turn: only its words tell.
     */
    static final class Tools {
        private static final byte[] KEY = "\"tools\":[{".getBytes(StandardCharsets.US_ASCII),
                SUMMARY = "Do not continue the task or call tools.".getBytes(StandardCharsets.US_ASCII);
        boolean seen, summary;
        private int at, said;

        boolean turn() {
            return seen && !summary;
        }

        /** Its next bytes. (In a text of its messages the quotes of such words are escaped.) */
        void saw(byte[] b, int n) {
            for (int i = 0; i < n && !seen; i++) {
                at = b[i] == KEY[at] ? at + 1 : b[i] == KEY[0] ? 1 : 0;
                seen = at == KEY.length;
            }
            for (int i = 0; i < n && !summary; i++) {
                said = b[i] == SUMMARY[said] ? said + 1 : b[i] == SUMMARY[0] ? 1 : 0;
                summary = said == SUMMARY.length;
            }
        }
    }

    /** So often the chat hears of it. */
    static final long EVERY_MS = 1000;
    /** A longer line of a stream is no piece of a call (a whole file at once has nothing to follow). */
    private static final int LINE = 256 * 1024;
    /** So much of one call is followed (ChatHub.typing shows no more either). */
    private static final int MOST = 200_000;

    private static final class Call {
        String id = "", name = "";
        final StringBuilder next = new StringBuilder();
        int told;
    }

    private final Chat chat;
    private final ByteArrayOutputStream line = new ByteArrayOutputStream();
    private boolean skip;
    private final List<Call> calls = new ArrayList<>();
    private final java.util.Map<Integer, Call> byIndex = new java.util.HashMap<>();
    private long last = Long.MIN_VALUE;
    private Raw raw;
    /** What it thought since the chat heard last; it has thought and not yet begun anything else; so much was told. */
    private final StringBuilder mind = new StringBuilder();
    private boolean thinking;
    private int told;
    /** The answer had calls in it for the agent; it has ended (its last event is there); it was cut off at its longest. */
    private boolean given, ended, cut, over;
    private static final java.util.regex.Pattern SAYS = java.util.regex.Pattern.compile("\"content\"\\s*:\\s*\"[^\"]");
    private static final java.util.regex.Pattern FINISH = java.util.regex.Pattern.compile("\"finish_reason\"\\s*:\\s*\"(\\w+)");

    LiveCalls(Chat chat) {
        this.chat = chat;
    }

    /** The next bytes of the answer. now: any clock, in ms. */
    void saw(byte[] b, int n, long now) {
        if (over) return;
        for (int i = 0; i < n; i++) {
            if (b[i] != '\n') {
                if (skip) continue;
                line.write(b[i]);
                if (line.size() > LINE) {
                    line.reset();
                    skip = true;
                }
                continue;
            }
            if (!skip && line.size() > 0) line(new String(line.toByteArray(), StandardCharsets.UTF_8));
            line.reset();
            skip = false;
        }
        if (ended) over();
        else if (last == Long.MIN_VALUE || now - last >= EVERY_MS) tell(now);
    }

    /**
     * The answer is over: what is left of it goes. With its last event, so before the agent has that and begins the step;
     * and when its stream ends, if none came.
     */
    void over() {
        if (over) return;
        over = true;
        tell(0);
        thought();
        if (!calls.isEmpty()) {
            if (!ended || cut || !given) chat.none();
            else for (Call c : calls) if (!c.name.isEmpty() && !c.id.isEmpty()) chat.whole(c.id, c.name);
        }
        boolean known = true;
        for (Call c : calls) known &= !c.id.isEmpty();
        chat.over(known);
    }

    /** It goes on to something else than thinking. */
    private void thought() {
        if (!thinking) return;
        thinks();
        thinking = false;
        chat.thought();
    }

    private void thinks() {
        if (mind.length() == 0) return;
        String s = mind.toString();
        mind.setLength(0);
        if (told < MOST) chat.thinks(s);
        told += s.length();
    }

    private void tell(long now) {
        if (mind.length() > 0) {
            thinks();
            last = now;
        }
        for (Call c : calls) {
            if (c.name.isEmpty() && !c.id.isEmpty()) c.next.setLength(0); // (a tool that isn't followed)
            if (c.next.length() == 0 || c.id.isEmpty()) continue;
            String s = c.next.toString();
            c.next.setLength(0);
            if (c.told >= MOST) continue;
            c.told += s.length();
            last = now;
            chat.piece(c.id, c.name, s);
        }
    }

    private void line(String s) {
        if (s.endsWith("\r")) s = s.substring(0, s.length() - 1);
        if (s.startsWith("data:")) {
            java.util.regex.Matcher m = FINISH.matcher(s);
            boolean last = m.find();
            ended |= last || s.trim().equals("data: [DONE]");
            // (OpenCode runs a call after these only, not after "length", "content_filter", "error"…)
            cut |= last && !m.group(1).matches("stop|end|tool_calls|function_call");
        }
        try {
            if (s.startsWith(": call ")) {
                int cut = s.indexOf(' ', 7);
                if (cut < 0) return;
                Object piece = new JSONTokener(s.substring(cut + 1)).nextValue();
                if (raw == null) raw = new Raw("call_" + s.substring(7, cut) + "_");
                thought();
                if (piece instanceof String) raw.saw((String) piece);
            } else if (s.startsWith("data:") && (s.contains("\"tool_calls\"") || s.contains("\"error\"") || s.contains("\"reasoning")
                    || thinking && SAYS.matcher(s).find())) {
                JSONObject said = new JSONObject(s.substring(5));
                cut |= !said.isNull("error");
                JSONArray all = said.optJSONArray("choices");
                JSONObject first = all == null ? null : all.optJSONObject(0), delta = first == null ? null : first.optJSONObject("delta");
                String mind = delta == null ? "" : text(delta, "reasoning_content");
                if (mind.isEmpty() && delta != null) mind = text(delta, "reasoning"); // (OpenRouter's name for it)
                if (!mind.isEmpty()) {
                    this.mind.append(mind);
                    thinking = true;
                } else if (delta != null && !text(delta, "content").isEmpty()) {
                    thought();
                }
                JSONArray parts = delta == null ? null : delta.optJSONArray("tool_calls");
                if (parts != null && parts.length() > 0) thought();
                for (int i = 0; parts != null && i < parts.length(); i++) if (parts.optJSONObject(i) != null) part(parts.getJSONObject(i), i);
            }
        } catch (Exception ignored) { // (no line of either form: the agent makes of it what it can)
        }
    }

    private static String text(JSONObject o, String key) {
        return o.opt(key) instanceof String ? o.optString(key) : "";
    }

    private void part(JSONObject p, int place) {
        given = true;
        if (raw != null) return; // (the Buddy Engine's: followed already)
        int index = Math.max(0, Math.min(63, p.optInt("index", place)));
        String id = p.isNull("id") ? "" : p.optString("id");
        Call c = byIndex.get(index);
        // (some servers send all the calls of an answer under one index, each with an id of its own)
        if (c == null || !id.isEmpty() && !c.id.isEmpty() && !c.id.equals(id)) {
            c = null;
            for (Call x : calls) if (!id.isEmpty() && x.id.equals(id)) c = x;
            if (c == null && calls.size() < 64) calls.add(c = new Call());
            if (c == null) return;
            byIndex.put(index, c);
        }
        if (c.id.isEmpty() && !id.isEmpty()) chat.call(c.id = id);
        JSONObject f = p.optJSONObject("function");
        if (f == null) return;
        if (c.name.isEmpty() && !f.isNull("name")) c.name = name(f.optString("name"));
        if (!f.isNull("arguments")) c.next.append(f.optString("arguments"));
    }

    /** OpenCode's tools whose input is worth following, by Claude Code's names (as buddy-run gives them); "" for others. */
    private static String name(String tool) {
        switch (tool) {
            case "write": return "Write";
            case "edit": return "Edit";
            case "bash":
            case "shell": return "Bash";
            default: return "";
        }
    }

    /**
     * A call as Qwen writes one, made into the JSON of its input: {@code <tool_call><function=write><parameter=path>…},
     * or as MiniCPM5 does: {@code <function name="write"><param name="path"><![CDATA[…]]></param>…}.
     * A text goes on as it comes, but for its last letters while they could be the beginning of its end.
     */
    private final class Raw {
        private static final String QWEN = "</parameter>", CDATA = "<![CDATA[", CDATA_END = "]]></param>", PLAIN = "</param>";
        /** What ends the text it is in. */
        private String end = QWEN;
        private final StringBuilder left = new StringBuilder();
        private final String ids;
        private int at = -1;
        private Call c;
        private boolean text, any, broken;

        Raw(String ids) {
            this.ids = ids;
        }

        void saw(String s) {
            if (broken) return;
            left.append(s);
            while (step()) ;
        }

        /** One part further; false when it takes more of the text to tell. */
        private boolean step() {
            if (text) return text();
            int from = 0;
            while (from < left.length() && Character.isWhitespace(left.charAt(from))) from++;
            left.delete(0, from);
            if (left.length() == 0) return false;
            int to = left.indexOf(">");
            if (to < 0) {
                broken = left.charAt(0) != '<' || left.length() > 200;
                return false;
            }
            String tag = left.substring(0, to + 1);
            if (tag.startsWith("<function=")) {
                calls.add(c = new Call());
                chat.call(c.id = ids + ++at);
                c.name = name(tag.substring(10, to));
                c.next.append('{');
                any = false;
            } else if (tag.startsWith("<parameter=") && c != null) {
                if (left.length() == to + 1) return false; // (a line break after it isn't the text's)
                if (left.charAt(to + 1) == '\n') to++;
                c.next.append(any ? "," : "").append(JSONObject.quote(tag.substring(11, tag.length() - 1))).append(":\"");
                any = text = true;
            } else if (tag.matches("<function name=\"[^\"]*\">")) {
                calls.add(c = new Call());
                chat.call(c.id = ids + ++at);
                c.name = name(tag.substring(16, to - 1));
                c.next.append('{');
                any = false;
            } else if (tag.matches("<param name=\"[^\"]*\">") && c != null) {
                String value = left.substring(to + 1, Math.min(left.length(), to + 1 + CDATA.length()));
                if (value.length() < CDATA.length() && CDATA.startsWith(value)) return false; // (either could follow)
                boolean cdata = value.equals(CDATA);
                end = cdata ? CDATA_END : PLAIN;
                // (a number or a word, without the marks: short, so it is taken whole)
                if (!cdata && left.indexOf(end, to) < 0) return false;
                c.next.append(any ? "," : "").append(JSONObject.quote(tag.substring(13, tag.length() - 2))).append(":\"");
                any = text = true;
                if (cdata) to += CDATA.length();
            } else if (tag.equals("</function>") && c != null) {
                c.next.append('}');
                c = null;
            } else if (!tag.equals("<tool_call>") && !tag.equals("</tool_call>")) {
                broken = true;
                return false;
            }
            left.delete(0, to + 1);
            return true;
        }

        private boolean text() {
            int end = left.indexOf(this.end);
            boolean qwen = this.end.equals(QWEN);
            // (the line break before its end isn't the text's either, with Qwen)
            int to = end < 0 ? Math.max(0, left.length() - this.end.length()) : qwen && end > 0 && left.charAt(end - 1) == '\n' ? end - 1 : end;
            String q = JSONObject.quote(left.substring(0, to));
            c.next.append(q, 1, q.length() - 1);
            if (end < 0) {
                left.delete(0, to);
                return false;
            }
            c.next.append('"');
            left.delete(0, end + this.end.length());
            this.end = QWEN;
            text = false;
            return true;
        }
    }
}
