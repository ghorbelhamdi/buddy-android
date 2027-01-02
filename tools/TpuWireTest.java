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
