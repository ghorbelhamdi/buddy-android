package app.buddy.assistant;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** tools/tpuwire-test.sh */
public final class TpuWireTest {
    private static int checks, failed;

    private static void check(String what, Object got, Object want) {
        checks++;
        if (String.valueOf(want).equals(String.valueOf(got))) return;
        failed++;
        System.out.println("FAILED " + what + "\n  got  " + got + "\n  want " + want);
    }

    private static JSONObject msg(String role, Object content) throws JSONException {
        return new JSONObject().put("role", role).put("content", content);
    }

    private static TpuWire wire(JSONObject more, JSONObject... messages) throws JSONException {
        JSONObject r = new JSONObject(more.toString()).put("messages", new JSONArray());
        for (JSONObject m : messages) r.getJSONArray("messages").put(m);
        return new TpuWire(r);
    }

    private static String said(JSONObject m) throws JSONException {
        return m.getJSONArray("content").getJSONObject(0).getString("text");
    }

    /** An answer in these pieces: the call it comes out as, or its words; and why it ended. */
    private static String inWords(JSONObject request, String... pieces) throws JSONException {
        TpuWire w = wire(request, msg("user", "x"));
        StringBuilder b = new StringBuilder();
        for (int i = 0; i <= pieces.length; i++) {
            JSONObject d = i < pieces.length ? w.piece(new JSONObject().put("content", pieces[i]).toString()) : w.rest();
            if (d == null) continue;
            b.append(d.optString("content"));
            JSONArray c = d.optJSONArray("tool_calls");
            if (c == null) continue;
            for (int j = 0; j < c.length(); j++) {
                JSONObject f = c.getJSONObject(j).getJSONObject("function"), a = new JSONObject(f.getString("arguments"));
                b.append(f.getString("name"));
                for (String k : new java.util.TreeSet<>(a.keySet())) if (!"b".equals(k) && !"n".equals(k)) b.append(' ').append(a.get(k));
                for (String k : new String[]{"n", "b"}) if (a.has(k)) b.append(' ').append(a.get(k));
            }
        }
        return b + " | " + w.reason(null, 1, 10, 4096);
    }

    public static void main(String[] a) throws Exception {
        JSONObject none = new JSONObject();
        // a plain question
        TpuWire w = wire(none, msg("system", "Be brief."), msg("user", "Hi"));
        check("history", w.history.length() + " " + w.history.getJSONObject(0).getString("role") + " " + said(w.history.getJSONObject(0)), "1 system Be brief.");
        check("message", w.message.getString("role") + " " + said(w.message), "user Hi");
        check("no stream, no limit", w.stream + " " + w.usage + " " + w.most, "false false -1");
        // options
        w = wire(new JSONObject("{\"stream\":true,\"stream_options\":{\"include_usage\":true},\"max_tokens\":9,\"tools\":[{}],\"tool_choice\":\"none\"}"), msg("user", "x"));
        check("options", w.stream + " " + w.usage + " " + w.most + " " + w.tools.length(), "true true 9 0");
        // a call and its answer: by the tool's name, and two made at once in one message
        JSONObject calls = new JSONObject("{\"role\":\"assistant\",\"content\":null,\"tool_calls\":[{\"id\":\"1\",\"type\":\"function\",\"function\":{\"name\":\"t1\",\"arguments\":\"{\\\"n\\\":2}\"}},"
                + "{\"id\":\"2\",\"type\":\"function\",\"function\":{\"name\":\"t2\",\"arguments\":\"not json\"}}]}");
        w = wire(none, msg("user", "do"), calls, msg("tool", "one").put("tool_call_id", "1"), msg("tool", "two").put("tool_call_id", "2"));
        JSONArray made = w.history.getJSONObject(1).getJSONArray("tool_calls");
        check("arguments", made.getJSONObject(0).getJSONObject("function").getJSONObject("arguments").getInt("n") + " "
                + made.getJSONObject(1).getJSONObject("function").getJSONObject("arguments").length(), "2 0");
        check("no empty words", w.history.getJSONObject(1).has("content"), false);
        check("answers together", w.message.getString("role") + " " + w.message.getJSONArray("content").length(), "tool 2");
        check("by name", w.message.getJSONArray("content").getJSONObject(1).getString("name") + " "
                + w.message.getJSONArray("content").getJSONObject(1).getString("response"), "t2 two");
        // parts of a message
        w = wire(none, msg("user", new JSONArray("[{\"type\":\"text\",\"text\":\"a\"},{\"type\":\"image_url\",\"image_url\":{}}]")));
        check("a picture", said(w.message), "a\n(an attachment this model can't see)");
        // nothing to answer
        for (JSONObject[] m : new JSONObject[][]{{}, {msg("system", "s")}, {msg("user", "u"), msg("assistant", "done")}}) {
            String err = "";
            try {
                wire(none, m);
            } catch (JSONException e) {
                err = "refused";
            }
            check("refused", err, "refused");
        }
        // OpenCode's own prompt goes, Buddy's and the tools' line stay
        String oc = "You are an AI agent running in OpenCode, a coding agent harness.\n\n# Harness\n- x\n- Model ID: m\n"
                + "<mcp_instructions>\n  <server name=\"phone\">P</server>\n</mcp_instructions>\n\nInstructions from: /root/.buddy/prompts/1.md\nYou are Buddy.\n\nInstructions from: /x\nmore";
        check("own", TpuWire.own(oc), "<mcp_instructions>\n  <server name=\"phone\">P</server>\n</mcp_instructions>\n\nYou are Buddy.\n\nInstructions from: /x\nmore");
        check("own, no tools", TpuWire.own("You are an AI agent running in OpenCode.\nz\nInstructions from: /a\nYou are Buddy."), "You are Buddy.");
        check("another prompt stays", TpuWire.own("You help.\nInstructions from: /a\nB"), "You help.\nInstructions from: /a\nB");
        check("no instructions: stays", TpuWire.own("You are an AI agent running in OpenCode.\nz"), "You are an AI agent running in OpenCode.\nz");
        // the answer
        w = wire(new JSONObject("{\"max_tokens\":3}"), msg("user", "x"));
        check("a piece", w.piece("{\"content\":[{\"type\":\"text\",\"text\":\"Hel\"}]}"), "{\"content\":\"Hel\"}");
        check("nothing in it", w.piece("{\"role\":\"assistant\"}"), null);
        w.piece("{\"content\":\"lo\"}");
        check("its end", w.reason(null, 2, 50, 4096) + " " + w.reason("{}", 3, 50, 4096), "stop length");
        check("its end, the window full", w.reason(null, 2, 4095, 4096) + " " + w.reason(null, 2, 4000, 4096), "length stop");
        JSONObject whole = w.whole("i", "m", "stop", TpuWire.usage(10, 3));
        check("whole", whole.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content") + " " + whole.getJSONObject("usage").getInt("prompt_tokens"), "Hello 7");
        JSONObject d = w.piece("{\"tool_calls\":[{\"function\":{\"name\":\"t\",\"arguments\":{\"q\":1}}}]}");
        check("a call", d.getJSONArray("tool_calls").getJSONObject(0).getInt("index") + " " + d.getJSONArray("tool_calls").getJSONObject(0).getJSONObject("function").getString("arguments"), "0 {\"q\":1}");
        check("ends in a call", w.reason(null, 3, 4096, 4096), "tool_calls");
        check("its speed, as the models' page reads it", LastSpeed.none().after(TpuWire.speed(TpuWire.usage(2600, 200), 1_200_000_000L, 2_500_000_000L) + "\n").keep(), "80.00 2000.00");
        // a call the model wrote without the mark before it, which the library takes for words
        JSONObject own = new JSONObject("{\"tools\":[{\"function\":{\"name\":\"phone_set_timer\",\"parameters\":{\"required\":[\"seconds\"]}}},"
                + "{\"function\":{\"name\":\"phone_set_alarm\",\"parameters\":{\"required\":[\"time\"]}}},{\"function\":{\"name\":\"phone_ask\",\"parameters\":{}}},"
                + "{\"function\":{\"name\":\"phone_device_status\"}}]}");
        check("in words", inWords(own, "phone_set_timer", "{label:<|\"|>10 min, {ok}<|\"|>,", "seconds:600}"), "phone_set_timer 10 min, {ok} 600 | tool_calls");
        check("in words, brackets", inWords(own, "pho", "ne_set_alarm(time=", "\"07:\\\"00\")", "\n"), "phone_set_alarm 07:\"00 | tool_calls");
        check("in words, a list", inWords(own, "phone_ask{options:[<|\"|>tea<|\"|>,<|\"|>coffee<|\"|>],question: \"Which?\", n:-1.5, b : true}"), "phone_ask [\"tea\",\"coffee\"] Which? -1.5 true | tool_calls");
        check("in words, its name alone", inWords(own, "phone_device", "_status"), "phone_device_status | tool_calls");
        check("in words, after a new line", inWords(own, "\n", "phone_set_timer", "{seconds:600}"), "phone_set_timer 600 | tool_calls");
        check("in words, two", inWords(own, "phone_set_timer{seconds:600}", "\n", "phone_set_alarm(time=\"07:00\")"), "phone_set_timer 600phone_set_alarm 07:00 | tool_calls");
        check("only a new line", inWords(own, "\n"), "\n | stop");
        check("no call after it", inWords(own, "\n", "Hi"), "\nHi | stop");
        check("the second not ended", inWords(own, "phone_set_timer{seconds:6}phone_set_timer{sec"), "phone_set_timer{seconds:6}phone_set_timer{sec | stop");
        // what only looks like one stays what it is, and is told as soon as that is clear
        check("one without what it needs", inWords(own, "phone_set_timer", "{label:\"x\"}"), "phone_set_timer{label:\"x\"} | stop");
        check("its name alone, without what it needs", inWords(own, "phone_set_timer"), "phone_set_timer | stop");
        check("not ended", inWords(own, "phone_set_timer{seconds:6"), "phone_set_timer{seconds:6 | stop");
        check("a text not ended", inWords(own, "phone_set_alarm{time:\"07\\"), "phone_set_alarm{time:\"07\\ | stop");
        check("words after it", inWords(own, "phone_set_timer{seconds:6}", " sets a timer"), "phone_set_timer{seconds:6} sets a timer | stop");
        check("of no tool", inWords(own, "phone_call{to:\"x\"}"), "phone_call{to:\"x\"} | stop");
        check("no tools", inWords(new JSONObject(), "phone_device_status"), "phone_device_status | stop");
        check("within words", inWords(own, "Use ", "phone_device_status"), "Use phone_device_status | stop");
        check("deep", inWords(own, "phone_ask{a:" + new String(new char[5000]).replace((char) 0, '[')).endsWith("| stop"), true);
        w = wire(own, msg("user", "x"));
        check("kept back", w.piece("{\"content\":\"ph\"}") + " " + w.holds(), "null true");
        check("told again", w.piece("{\"content\":\"ew\"}") + " " + w.holds() + " " + w.rest(), "{\"content\":\"phew\"} false null");
        w = wire(own, msg("user", "x"));
        w.piece("{\"content\":\"phone_set_timer{seconds:600}\"}");
        d = w.piece("{\"tool_calls\":[{\"function\":{\"name\":\"phone_set_timer\",\"arguments\":{\"seconds\":1200}}}]}");
        check("a call in words, then one as one", d.optString("content") + d.getJSONArray("tool_calls").length() + d.getJSONArray("tool_calls").getJSONObject(1).getInt("index"), "21");
        w = wire(own, msg("user", "x"));
        w.piece("{\"content\":\"phone_set_timer{seconds:600}\"}");
        check("the same one twice", w.piece("{\"tool_calls\":[{\"function\":{\"name\":\"phone_set_timer\",\"arguments\":{\"seconds\":600}}}]}").getJSONArray("tool_calls").length(), 1);
        w = wire(own, msg("user", "x"));
        w.piece("{\"content\":\"phone_ask (a tool)\"}");
        check("an error meanwhile: as words", w.words() + " " + w.words(), "{\"content\":\"phone_ask (a tool)\"} null");
        w = wire(own, msg("user", "x"));
        w.piece("{\"content\":\"phone_ask\"}");
        d = w.piece("{\"tool_calls\":[{\"function\":{\"name\":\"phone_ask\",\"arguments\":{}}}]}");
        check("words, then a call as one", d.getString("content") + " " + d.getJSONArray("tool_calls").length() + " " + w.rest(), "phone_ask 1 null");
        w = wire(own, msg("user", "x"));
        w.piece("{\"content\":\"Hi\"}");
        check("its tokens, without a call", w.uncounted, 0);
        w.piece("{\"tool_calls\":[{\"function\":{\"name\":\"phone_set_timer\",\"arguments\":{\"seconds\":600}}}]}");
        check("with one", w.uncounted > 10 && w.uncounted < 25, true);
        // what it is doing, as the screens read it
        SlotProgress now = new SlotProgress();
        now.look(SlotProgress.parse(TpuWire.slots(0, true, 0)), null, 1000, 0);
        check("reading", now.line(1000, 30, false), "idle 30.0 0"); // (how far isn't known: "Reading your request" alone)
        now.look(SlotProgress.parse(TpuWire.slots(0, true, 1)), null, 2000, 0);
        now.look(SlotProgress.parse(TpuWire.slots(0, true, 41)), null, 3500, 0);
        check("writing", now.line(3500, 30, false).startsWith("writing 41 20.00 2.0 "), true);
        now.look(SlotProgress.parse(TpuWire.slots(0, false, 41)), null, 4000, 0);
        check("done", now.line(4000, 30, false), "idle 30.0 0");
        // too long
        check("its count", TpuWire.tooLong("INVALID_ARGUMENT: Exceeding the maximum number of tokens allowed: 13509 >= 4096", w, 4096), 13509);
        check("no count", TpuWire.tooLong("Input is too long", w, 4096), 4097);
        check("another error", TpuWire.tooLong("Internal", w, 4096), 0);
        JSONObject e = TpuWire.error(400, "x", 5000, 4096).getJSONObject("error");
        check("as llama.cpp says it", e.getString("type") + " " + e.getInt("n_prompt_tokens") + " " + e.getInt("n_ctx"), "exceed_context_size_error 5000 4096");
        System.out.println(checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
