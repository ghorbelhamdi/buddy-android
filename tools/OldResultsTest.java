package app.buddy.assistant;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Checks OldResults on a computer: tools/old-results-test.sh. */
public class OldResultsTest {
    static int bad, n;

    static void is(String what, Object got, Object want) {
        n++;
        if (String.valueOf(got).equals(String.valueOf(want))) return;
        bad++;
        System.out.println("FAIL " + what + "\n  got  " + cut(got) + "\n  want " + cut(want));
    }

    static String cut(Object o) {
        String t = String.valueOf(o);
        return t.length() > 300 ? t.substring(0, 300) + "…" : t;
    }

    /**
     * So many tokens of text, as the stand-in engine counts them: a word is one, and so is each digit. perToken: how many
     * bytes one takes, times ten (words from 20 on, else digits).
     */
    static String words(int tokens, int perToken) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < tokens; i++) {
            int end = (int) ((i + 1L) * perToken / 10);
            if (perToken < 20) b.append(i % 10);
            else while (b.length() < end - 1) b.append((char) ('a' + i % 26));
            if (b.length() < end) b.append(i % 12 == 11 ? '\n' : ' ');
        }
        return b.toString();
    }

    static int tokens(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9' || c > ' ' && (i == 0 || s.charAt(i - 1) <= ' ' || Character.isDigit(s.charAt(i - 1)))) n++;
        }
        return n;
    }

    // ------------------------------------------------------------------ OpenCode's part

    /** A conversation as OpenCode sends it: all of it with each request, never changed. */
    static final class Chat {
        final JSONArray messages = new JSONArray();
        final JSONArray tools = new JSONArray();
        int calls;

        Chat(String system, String user) {
            if (system != null) messages.put(message("system", system));
            messages.put(message("user", user));
        }

        static JSONObject message(String role, Object content) {
            return new JSONObject().put("role", role).put("content", content);
        }

        void step(String tool, Object result) {
            step(tool, result, "call_" + calls++);
        }

        void step(String tool, Object result, String id) {
            messages.put(message("assistant", "I look at that.").put("tool_calls", new JSONArray().put(call(tool, id))));
            messages.put(message("tool", result).put("tool_call_id", id));
        }

        /** The model's words alone: an answer that ended, or one that was cut. */
        void says(String text) {
            messages.put(message("assistant", text));
        }

        /** After an answer that was cut. */
        void goOn() {
            messages.put(message("user", "Your last response hit the output token limit (stop reason: length). Do not apologize, recap, or repeat yourself."
                    + " Break the remaining work into smaller pieces."));
        }

        /** What a command printed that ended in the background. */
        void background(String id, String command, String printed) {
            messages.put(message("user", "<background-result kind=\"shell\" id=\"" + id + "\" state=\"completed\" command=\"" + command + "\">\n"
                    + printed + "\n</background-result>"));
        }

        static JSONObject call(String tool, String id) {
            return new JSONObject().put("id", id).put("type", "function")
                    .put("function", new JSONObject().put("name", tool).put("arguments", "{}"));
        }

        byte[] request(int answer) {
            return new JSONObject().put("model", "m").put("stream", true).put("tools", tools).put("max_tokens", answer)
                    .put("messages", messages).toString().getBytes(StandardCharsets.UTF_8);
        }
    }

    static JSONObject json(byte[] b) {
        return new JSONObject(new String(b, StandardCharsets.UTF_8));
    }

    static String content(byte[] b, int message) {
        return json(b).getJSONArray("messages").getJSONObject(message).get("content").toString();
    }

    // ------------------------------------------------------------------ the engine's part

    /** The tokens of a request. */
    static int count(byte[] b) {
        JSONObject o = json(b);
        int tokens = 0;
        JSONArray m = o.getJSONArray("messages"), t = o.getJSONArray("tools");
        for (int i = 0; i < m.length(); i++) tokens += tokens(m.getJSONObject(i).get("content").toString());
        for (int i = 0; i < t.length(); i++) tokens += tokens(t.getJSONObject(i).getString("description"));
        return tokens;
    }

    /** What the engine of this window says to a request: null when it answers it. */
    static String refusal(byte[] b, int window) {
        int tokens = count(b);
        if (window == 32768) return tokens <= window + 1 - Math.min(json(b).getInt("max_tokens"), 1024) ? null
                : "{\"error\":{\"message\":\"Prompt and completion exceed model context (" + tokens + " of " + window + " tokens used)\",\"type\":\"invalid_request_error\"}}";
        return tokens < window ? null : "{\"error\":{\"code\":400,\"message\":\"request (" + tokens + " tokens) exceeds the available context size ("
                + window + " tokens), try increasing it\",\"type\":\"exceed_context_size_error\",\"n_prompt_tokens\":" + tokens + ",\"n_ctx\":" + window + "}}";
    }

    static void answer(OldResults o, byte[] sent) {
        answer(o, sent, "stop", 40);
    }

    static void answer(OldResults o, byte[] sent, String finish, int wrote) {
        byte[] end = ("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"" + finish + "\",\"index\":0}]}\n\n"
                + "data: {\"choices\":[],\"usage\":{\"completion_tokens\":" + wrote + ",\"prompt_tokens\":" + count(sent)
                + ",\"prompt_tokens_details\":{\"cached_tokens\":7}}}\n\ndata: [DONE]\n\n").getBytes(StandardCharsets.UTF_8);
        o.saw(end, 60); // (it comes in parts)
        o.saw(java.util.Arrays.copyOfRange(end, 60, end.length), end.length - 60);
        o.answered();
    }

    // ------------------------------------------------------------------ the run that ended, and longer ones

    /**
     * The size of each request of the run that ended after 23 steps with "request (52074 tokens) exceeds the available
     * context size (49152 tokens)": eight of its steps read a long page or screen, some 5,000 tokens each.
     */
    static final int[] MEASURED = {8700, 8900, 9300, 9500, 10500, 10600, 10700, 10900, 11000, 11100, 16200, 16300, 21400, 26500,
            26600, 26800, 31800, 31900, 36900, 37000, 42000, 47000, 52074};

    /** That run up to its request `step` (from 0), and then on with pages like those; page: the tokens of each instead. */
    static Chat measured(int step, String tool, int perToken, int page) {
        Chat c = new Chat(words(3000, 45), "Find out what's new in the world this week");
        c.tools.put(new JSONObject().put("name", "phone_browser_read").put("minimum", 1).put("description", words(8700 - 3000 - 9, 45)));
        for (int i = 1; i <= step; i++) {
            int more = i < MEASURED.length ? MEASURED[i] - MEASURED[i - 1] : i % 2 == 0 ? 5000 : 300;
            if (more > 4000 && page > 0) more = page;
            c.step(tool, words(more - 4, perToken)); // (4: the model's own words)
        }
        return c;
    }

    /** The run between the stand-ins, with the rule; what stays the same and what may change is checked at each request. */
    static void run(String name, int window, int steps, String tool, int perToken, int page, int mostTrims, int mostRefusals) {
        List<String> before = new ArrayList<>();
        int trims = 0, refusals = 0, biggest = 0, untouched = 0, leastRoom = window, reread = 0, cleared = 0;
        String wrong = "";
        for (int step = 0; step < steps; step++) {
            Chat c = measured(step, tool, perToken, page);
            int asks = Math.min(window / 4, Math.max(1024, window - count(c.request(0)))); // (as OpenCode fits it)
            byte[] came = c.request(asks);
            OldResults o = OldResults.of(name, window, came);
            byte[] sent = o.body();
            for (int again = 0; ; again++) {
                String no = refusal(sent, window);
                if (no == null) break;
                refusals++;
                if (again == OldResults.TRIES || !o.refused(no)) {
                    wrong += " step " + step + " ends with " + no;
                    break;
                }
                sent = o.body();
            }
            if (sent == came) untouched++;
            // only contents of tool results differ from what came, and none of the newest
            JSONArray was = json(came).getJSONArray("messages"), now = json(sent).getJSONArray("messages");
            List<String> on = new ArrayList<>();
            int notes = 0;
            for (int i = 0; i < was.length(); i++) {
                JSONObject a = was.getJSONObject(i), b = now.getJSONObject(i);
                on.add(b.toString());
                if (a.similar(b)) continue;
                if (!"tool".equals(a.getString("role")) || i == was.length() - 1) wrong += " step " + step + " changed message " + i;
                if (!OldResults.NOTE.equals(b.get("content"))) wrong += " step " + step + " has " + cut(b.get("content"));
                a.remove("content");
                b.remove("content");
                if (!a.similar(b)) wrong += " step " + step + " changed more of message " + i;
                notes++;
            }
            if (now.length() != was.length() || !json(came).getJSONArray("tools").similar(json(sent).getJSONArray("tools"))) wrong += " step " + step + " differs";
            // what the engine has read stays valid between two trims: the request before is the start of this one
            boolean goesOn = on.size() >= before.size() && on.subList(0, before.size()).equals(before);
            if (goesOn != (notes == cleared)) wrong += " step " + step + ": " + notes + " notes after " + cleared + ", goes on: " + goesOn;
            if (!goesOn) {
                trims++;
                reread += count(sent);
                if (count(sent) > window * 5 / 8 && perToken > 25) wrong += " step " + step + " still has " + count(sent);
            }
            if (notes < cleared) wrong += " step " + step + " has a result back";
            // the same request once more (a connection that dropped): the same goes on
            byte[] twice = OldResults.of(name, window, came).body();
            if (!json(twice).getJSONArray("messages").similar(json(sent).getJSONArray("messages"))) wrong += " step " + step + " isn't the same twice";
            before = on;
            cleared = notes;
            biggest = Math.max(biggest, count(sent));
            leastRoom = Math.min(leastRoom, Math.min(json(sent).getInt("max_tokens"), window - count(sent)));
            answer(o, sent);
        }
        is(name + ": what is wrong", wrong, "");
        is(name + ": no more than " + mostTrims + " trims in " + steps + " requests (" + trims + ") and " + mostRefusals + " refusals (" + refusals + ")",
                trims <= mostTrims && refusals <= mostRefusals, true);
        is(name + ": the biggest request (" + biggest + ") and the least room for an answer (" + leastRoom + ")", biggest < window && leastRoom >= 1024, true);
        System.out.println(name + ": " + steps + " requests, " + untouched + " as they came, " + trims + " trims, " + refusals + " refusals, biggest "
                + biggest + ", least room " + leastRoom + ", read again " + reread);
    }

    static void runs() {
        // the bug: without the rule the 23rd request is refused, as it was
        is("today, request 22", refusal(measured(21, "phone_browser_read", 31, 0).request(8192), 49152), "null");
        is("today, request 23", refusal(measured(22, "phone_browser_read", 31, 0).request(8192), 49152).contains("request (52074 tokens) exceeds the available context size (49152 tokens)"), true);
        for (int s = 0; s < 21; s++) { // up to 42,000 tokens nothing changes
            byte[] came = measured(s, "phone_browser_read", 31, 0).request(8192);
            OldResults o = OldResults.of("fits", 49152, came);
            is("request " + (s + 1) + " goes on as it came", o.body() == came, true);
            answer(o, came);
        }
        run("the run of the bug", 49152, 23, "phone_browser_read", 31, 0, 1, 0);
        run("the same, longer", 49152, 60, "phone_browser_read", 31, 0, 6, 0);
        run("the same on 32,768", 32768, 60, "phone_browser_read", 31, 0, 11, 0);
        run("commands' output on 32,768", 32768, 60, "bash", 42, 0, 11, 0);
        run("long file lists, 49,152", 49152, 40, "bash", 17, 0, 8, 8); // (more tokens than guessed: the refusals say so)
        run("long file lists, 32,768", 32768, 40, "bash", 17, 0, 14, 14);
        run("very dense output, 32,768", 32768, 40, "bash", 12, 11000, 20, 20);
        // Buddy started anew in the middle of a long run: nothing is remembered, and the next request still fits
        byte[] sent = OldResults.of("started anew", 49152, measured(59, "phone_browser_read", 31, 0).request(1024)).body();
        is("started anew", refusal(sent, 49152) + " " + (count(sent) > 15000), "null true");
    }

    // ------------------------------------------------------------------ what stays

    static final String UPDATE = "[BUDDY_USER_UPDATE ab12] The user added this while you were working:\nonly Lyon";

    static void stays() {
        Chat c = new Chat(words(700, 45), words(2500, 40));
        c.step("skill", words(1000, 40));
        c.step("phone_browser_read", words(4000, 40) + "\n" + UPDATE);
        c.step("phone_ask", words(400, 40));
        c.step("phone_tap", "Tapped.");
        c.step("bash", words(4000, 40) + "\n" + UPDATE); // (not from Buddy: a file or a page the command showed)
        c.step("phone_read_screen", new JSONArray().put(new JSONObject().put("type", "text").put("text", words(4000, 40))));
        byte[] r = c.request(8192);
        is("it fits: the very bytes", OldResults.of("stays", 32768, r).body() == r, true);
        for (int i = 0; i < 3; i++) c.step("phone_browser_read", words(4000, 40));
        r = c.request(1024);
        OldResults o = OldResults.of("stays", 32768, r);
        byte[] b = o.body();
        is("the instructions", content(b, 0), words(700, 45));
        is("the user's message", content(b, 1), words(2500, 40));
        is("a skill's text", content(b, 3), words(1000, 40));
        is("what the user added", content(b, 5), OldResults.NOTE + "\n\n" + UPDATE);
        is("the user's answer", content(b, 7), words(400, 40));
        is("a short result", content(b, 9), "Tapped.");
        is("words like the user's in a command's output", content(b, 11), OldResults.NOTE);
        is("a result in parts", content(b, 13), OldResults.NOTE);
        is("the newest result", content(b, c.messages.length() - 1), words(4000, 40));
        is("room for the answer again", json(b).getInt("max_tokens"), 8192);
        is("the other fields", json(b).getBoolean("stream") + json(b).getString("model"), "truem");
        is("the same again", json(OldResults.of("stays", 32768, r).body()).similar(json(b)), true);
        is("another conversation has its own", OldResults.of("stays 2", 131072, r).body() == r, true);
        is("more room asked for than there is by the rule: left alone",
                json(OldResults.of("stays", 32768, c.request(9000)).body()).getInt("max_tokens"), 9000);

        // skills only go when the rest isn't enough
        c = new Chat("s", words(1000, 30));
        c.step("skill", words(12000, 30));
        c.step("skill", words(12000, 30));
        c.step("phone_tap", "Tapped.");
        c.step("phone_browser_read", words(6000, 30));
        b = OldResults.of("skills", 32768, c.request(1024)).body();
        is("the oldest skill, for lack of room", content(b, 3), OldResults.NOTE);
        is("not the other", content(b, 5), words(12000, 30));

        // the same id twice: each result is itself, and one the model hasn't read is never a note
        c = new Chat("s", "u");
        c.step("phone_read_screen", words(16000, 30), "call_0");
        c.step("phone_read_screen", words(9000, 30), "call_0");
        c.step("phone_read_screen", words(4500, 30), "call_0");
        b = OldResults.of("ids", 32768, c.request(1024)).body();
        is("one id, first", content(b, 3), OldResults.NOTE);
        is("one id, second", content(b, 5), words(9000, 30));
        is("one id, third", content(b, 7), words(4500, 30));
        c = new Chat("s", "u");
        c.step("phone_read_screen", words(16000, 30), "call_0");
        is("that result again, new", content(OldResults.of("ids", 32768, c.request(1024)).body(), 3), words(16000, 30));

        // several calls in one step: all their results are new
        c = new Chat("s", "u");
        c.step("phone_browser_read", words(12000, 30));
        JSONArray calls = new JSONArray();
        for (String id : new String[]{"a", "b", "c"}) calls.put(Chat.call("bash", id));
        c.messages.put(Chat.message("assistant", "").put("tool_calls", calls));
        for (String id : new String[]{"a", "b", "c"}) c.messages.put(Chat.message("tool", words(6000, 30)).put("tool_call_id", id));
        b = OldResults.of("several", 32768, c.request(1024)).body();
        is("several new results", content(b, 3) + content(b, 5).length() + " " + content(b, 6).length() + " " + content(b, 7).length(),
                OldResults.NOTE + "18000 18000 18000");
    }

    // ------------------------------------------------------------------ answers that were cut

    /** A run on 32,768 that has read these: 8,700 tokens of instructions and tools, then each tool's result of so many. */
    static Chat read(String talk, Object... results) {
        Chat c = new Chat(words(8700, 31), "Find out what's new in the world this week");
        for (int i = 0; i < results.length; i += 2) {
            ends(talk, c, "tool_calls", 40);
            c.step((String) results[i], words((int) results[i + 1], 31));
        }
        return c;
    }

    /** Four pages: 27,200 tokens. */
    static Chat pages(String talk) {
        return read(talk, "phone_browser_read", 4900, "phone_browser_read", 4900, "phone_browser_read", 4900, "phone_browser_read", 3800);
    }

    /** Which results of a request still are what the tool said (P), and which became the note (-), the oldest first. */
    static String kept(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (Object m : json(b).getJSONArray("messages")) {
            String t = ((JSONObject) m).get("content").toString();
            if ("tool".equals(((JSONObject) m).getString("role")) || t.startsWith("<background-result ")) s.append(t.contains(OldResults.NOTE) ? "-" : "P");
        }
        return s.toString();
    }

    /** A request goes on, and its answer ends like this. */
    static byte[] ends(String talk, Chat c, String finish, int wrote) {
        OldResults o = OldResults.of(talk, 32768, c.request(8192));
        answer(o, o.body(), finish, wrote);
        return o.body();
    }

    static void cuts() {
        // only thinking, cut at the end of the window (or a little before it, as OpenCode asks for less than there is)
        Chat c = pages("thinking");
        byte[] b = ends("thinking", c, "length", 4900);
        is("it went on whole", kept(b) + " " + (count(b) > 27000 && count(b) < 28672), "PPPP true");
        c.goOn();
        OldResults o = OldResults.of("thinking", 32768, c.request(4900));
        b = o.body();
        is("cut thinking: the next request has half the window free", kept(b) + " " + (count(b) < 16384), "---P true");
        is("and room for a whole answer", json(b).getInt("max_tokens"), 8192);
        is("once more: the same", json(OldResults.of("thinking", 32768, c.request(4900)).body()).similar(json(b)), true);
        answer(o, b, "length", 8192); // (as long as an answer gets at most: no lack of room)
        c.goOn();
        is("cut at the most it may write: nothing more goes", kept(OldResults.of("thinking", 32768, c.request(8192)).body()), "---P");

        // a call that was cut comes back empty, with an error
        c = pages("call");
        ends("call", c, "length", 5300);
        c.step("write", words(60, 40));
        is("a cut call: the page before it stays", kept(OldResults.of("call", 32768, c.request(5300)).body()), "---PP");

        // the words that were cut are in the next request
        c = pages("words");
        int room = 32768 - count(ends("words", c, "length", 5400));
        c.says(words(room, 50));
        c.goOn();
        b = OldResults.of("words", 32768, c.request(1024)).body();
        is("cut words: the page the model works with stays", kept(b) + " " + json(b).getInt("max_tokens"), "---P 8192");

        c = read("long words", "phone_browser_read", 5500, "phone_browser_read", 5500, "phone_browser_read", 5500);
        room = 32768 - count(ends("long words", c, "length", 7400));
        c.says(words(room, 50));
        c.goOn();
        b = OldResults.of("long words", 32768, c.request(1024)).body();
        is("the model's own words count as the engine counted them", kept(b) + " " + json(b).getInt("max_tokens"), "--P 8192");

        // no lack of room, and answers that weren't cut
        for (Object[] a : new Object[][]{{"length", 8192}, {"stop", 5000}, {"tool_calls", 5000}}) {
            c = pages("whole " + a[0]);
            ends("whole " + a[0], c, (String) a[0], (int) a[1]);
            c.goOn();
            byte[] r = c.request(5000);
            is("nothing goes after an answer that ended with " + a[0] + " at " + a[1], OldResults.of("whole " + a[0], 32768, r).body() == r, true);
        }
        c = pages("quoted");
        o = OldResults.of("quoted", 32768, c.request(8192));
        b = ("data: {\"delta\":\"it says \\\"finish_reason\\\":\\\"length\\\"\"}\n\ndata: {\"usage\":{\"prompt_tokens\":27300,\"completion_tokens\":50}}\n\n").getBytes(StandardCharsets.UTF_8);
        o.saw(b, b.length);
        o.answered();
        c.step("phone_tap", "Tapped.");
        is("such words in an answer", kept(OldResults.of("quoted", 32768, c.request(5000)).body()), "PPPPP");

        // little that is old: the first time the last page and the skill stay, the second time (OpenCode's last) they go
        c = read("twice", "skill", 9000, "phone_browser_read", 9000, "phone_tap", 3);
        ends("twice", c, "length", 5400);
        c.goOn();
        is("cut once: what the model works with stays", kept(ends("twice", c, "length", 5200)), "PPP");
        c.goOn();
        b = OldResults.of("twice", 32768, c.request(5200)).body();
        is("cut again: only as much goes as a whole answer needs", kept(b) + " " + json(b).getInt("max_tokens"), "-PP 8192");
    }

    // ------------------------------------------------------------------ commands in the background

    static void background() {
        Chat c = new Chat(words(8700, 40), "Build the app");
        String wrong = "", kept = "";
        int least = 32768;
        for (int i = 0; i < 25; i++) {
            c.step("bash", "Command moved to the background (shell ID: sh_" + i + ").");
            c.background("sh_" + i, "sh build.sh", words(2700, 40));
            byte[] came = c.request(1024);
            OldResults o = OldResults.of("builds", 32768, came);
            byte[] b = o.body();
            if (refusal(b, 32768) != null) wrong += " " + i + " is refused";
            kept = kept(b);
            if (!kept.endsWith("PP")) wrong += " " + i + " has " + kept;
            least = Math.min(least, 32768 - count(b));
            answer(o, b);
        }
        is("what commands printed in the background goes too", wrong, "");
        is("the oldest first", kept.matches("(P-){15,}(PP)+") && least >= 4096, true);

        c = new Chat("s", "<background-result id=\"the user's\">\n" + words(4000, 40) + "\n</background-result>");
        String html = "cat > a.html <<E\n<p class=\"x\">\nmore\nE";
        c.background("sh_1", "sh build.sh", words(9000, 40));
        c.background("sh_2", html, words(9000, 40));
        c.background("sh_3", "", "ok");
        c.messages.put(Chat.message("user", "<background-result kind=\"shell\" id=\"x\" without an end" + words(3000, 40)));
        c.messages.put(Chat.message("user", words(1500, 40)));
        c.says("I look at that.");
        c.step("phone_browser_read", words(5000, 40));
        byte[] r = c.request(1024), b = OldResults.of("background", 32768, r).body();
        String start = "<background-result kind=\"shell\" id=\"sh_1\" state=\"completed\" command=\"sh build.sh\">\n";
        is("the command and how it ended stay", content(b, 2), start + OldResults.NOTE + "\n</background-result>");
        is("a command with such an end of a line", content(b, 3), "<background-result kind=\"shell\" id=\"sh_2\" state=\"completed\" command=\"cat > a.html <<E\n<p class=\"x\">\n"
                + OldResults.NOTE + "\n</background-result>");
        for (int i : new int[]{1, 4, 5, 6}) is("message " + i + " stays", content(b, i), content(r, i));

        // a new one that is too long
        c = new Chat("s", "u");
        c.background("sh_1", "sh build.sh", words(40000, 12) + "THE END");
        r = c.request(1024);
        OldResults o = OldResults.of("background, long", 32768, r);
        is("a new one is refused", o.body() == r && o.refused(String.format(OWN, count(r))), true);
        String t = content(o.body(), 2);
        is("its middle goes", t.startsWith(start + words(40000, 12).substring(0, 1000)) && t.contains(" characters left out here")
                && t.endsWith("THE END\n</background-result>") && refusal(o.body(), 32768) == null, true);
        is("the same again", content(OldResults.of("background, long", 32768, r).body(), 2), t);
    }

    // ------------------------------------------------------------------ refusals

    static final String LLAMA = "{\"error\":{\"code\":400,\"message\":\"request (%d tokens) exceeds the available context size (49152 tokens), try increasing it\"}}";
    static final String OWN = "{\"error\":{\"message\":\"Prompt and completion exceed model context (%d of 32768 tokens used)\"}}";

    static void refusals() {
        Chat c = new Chat("s", "u");
        for (int i = 0; i < 4; i++) c.step("bash", words(5000, 40));
        byte[] r = c.request(8192);
        OldResults o = OldResults.of("no", 32768, r);
        is("another error", o.refused("{\"error\":{\"message\":\"Invalid chat request\"}}"), false);
        is("nothing changed for it", o.body() == r, true);
        is("no words", o.refused(""), false);
        is("a refusal without a number (older engines)", o.refused("{\"error\":{\"message\":\"Prompt and completion exceed model context\"}}"), true);
        is("the oldest result went", content(o.body(), 3), OldResults.NOTE);
        is("the newest stayed", content(o.body(), 9), words(5000, 40));

        c = new Chat("s", words(60000, 40));
        o = OldResults.of("user", 49152, c.request(1024));
        is("nothing to shorten: the engine's error stands", o.refused(String.format(LLAMA, 60002)), false);
        c.step("phone_tap", "Tapped.");
        o = OldResults.of("user", 49152, c.request(1024));
        is("a short result isn't cut", o.refused(String.format(LLAMA, 60010)), false);

        // one new result longer than the window: refused, then its middle goes, as far as needed
        c = new Chat("s", "u");
        c.step("bash", words(40000, 12) + "THE END");
        r = c.request(1024);
        o = OldResults.of("long", 32768, r);
        is("guessed to fit: sent as it came", o.body() == r, true);
        is("refused", o.refused(String.format(OWN, count(r))), true);
        String t = content(o.body(), 3);
        is("start and end stay", t.startsWith(words(40000, 12).substring(0, 1000)) && t.endsWith("THE END"), true);
        is("a line says it", t.contains(" characters left out here: the result is too long for this chat]"), true);
        is("it fits now, with most of it there", refusal(o.body(), 32768) == null && count(o.body()) > 24000, true);
        is("the same for the same request", content(OldResults.of("long", 32768, r).body(), 3), t);
        is("cut again: counted from the whole", o.refused(String.format(OWN, 33000)), true);
        String t2 = content(o.body(), 3);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\n\n\\[(\\d+) characters left out here[^\\]]*\\]\n\n").matcher(t2);
        is("one line, the right number", m.find() ? t2.length() - m.group().length() + Integer.parseInt(m.group(1)) : -1, words(40000, 12).length() + 7);
        is("shorter", t2.length() < t.length(), true);
        answer(o, o.body());
        c.step("bash", words(20000, 30));
        is("read by the model, it goes like any other", content(OldResults.of("long", 32768, c.request(1024)).body(), 3), OldResults.NOTE);

        // what the user added stays behind a cut
        c = new Chat("s", "u");
        c.step("phone_browser_read", words(50000, 20) + "\n" + UPDATE);
        o = OldResults.of("cut, user", 49152, c.request(1024));
        o.refused(String.format(LLAMA, 50020));
        is("the user's words behind a cut", content(o.body(), 3).contains(" characters left out here") && content(o.body(), 3).endsWith("\n" + UPDATE), true);

        // letters of other languages and pictures of two halves
        for (String s : new String[]{"😀", "x😀", "नमस्ते दुनिया ", "日本語の長い文章です。"}) {
            StringBuilder b = new StringBuilder();
            while (b.length() < 90000) b.append(s);
            c = new Chat("s", "u");
            c.step("phone_read_screen", b.toString());
            o = OldResults.of("letters " + s, 49152, c.request(1024));
            is("cut: " + s, o.refused(String.format(LLAMA, 70000)), true);
            t = content(o.body(), 3);
            is("whole letters: " + s, new String(t.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8).equals(t) && !t.contains("?"), true);
            is("much of it is there: " + s, t.length() > 30000 && t.length() < 70000, true);
        }
    }

    static void other() {
        is("not a chat request", OldResults.of("x", 32768, "{\"input\":\"x\"}".getBytes()), null);
        is("no JSON", OldResults.of("x", 32768, new byte[]{1, 2}), null);
        is("no body", OldResults.of("x", 32768, new byte[0]), null);
        is("a model whose window isn't known", OldResults.of("x", 0, new Chat("s", "u").request(1)), null);
        // the count is the engine's, not one in the model's own words
        Chat c = new Chat("s", "u");
        c.step("bash", words(3000, 30));
        OldResults o = OldResults.of("count", 32768, c.request(1024));
        byte[] b = "data: {\"delta\":\"it says \\\"prompt_tokens\\\":31000\"}\n\ndata: [DONE]\n\n".getBytes(StandardCharsets.UTF_8);
        o.saw(b, b.length);
        o.answered();
        c.step("phone_tap", "Tapped.");
        is("the model's own words", content(OldResults.of("count", 32768, c.request(1024)).body(), 3), words(3000, 30));
        o = OldResults.of("count", 32768, c.request(1024));
        b = "data: {\"usage\":{\"prompt_tokens\": 31000}}\n\n".getBytes(StandardCharsets.UTF_8);
        o.saw(b, b.length);
        o.answered();
        is("the engine's count", content(OldResults.of("count", 32768, c.request(1024)).body(), 3), OldResults.NOTE);
    }

    public static void main(String[] a) {
        runs();
        stays();
        cuts();
        background();
        refusals();
        other();
        System.out.println(n - bad + " of " + n + " checks passed");
        if (bad > 0) System.exit(1);
    }
}
