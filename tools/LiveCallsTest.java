package app.buddy.assistant;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The file or the command a model writes, out of its answer (LiveCalls.java). */
public final class LiveCallsTest {
    private static int n, bad;

    static void is(String what, Object got, Object want) {
        n++;
        if (String.valueOf(got).equals(String.valueOf(want))) return;
        bad++;
        System.out.println("FAIL " + what + "\n  got  " + got + "\n  want " + want);
    }

    /** What the chat heard: the parts of each step joined, and the order of it all. */
    static final class Heard implements LiveCalls.Chat {
        final Map<String, StringBuilder> json = new LinkedHashMap<>();
        final List<String> order = new ArrayList<>();
        final StringBuilder mind = new StringBuilder();
        /** All it heard, the thinking and the ids too. */
        final List<String> all = new ArrayList<>();

        @Override
        public void thinks(String text) {
            mind.append(text);
            all.add("thinks");
        }

        @Override
        public void thought() {
            all.add("thought");
        }

        @Override
        public void call(String id) {
            all.add("call " + id);
        }

        @Override
        public void over(boolean known) {
            all.add("over " + known);
        }

        @Override
        public void piece(String id, String name, String part) {
            json.computeIfAbsent(id + " " + name, k -> new StringBuilder()).append(part);
            order.add("piece");
            all.add("piece");
        }

        @Override
        public void whole(String id, String name) {
            order.add("whole " + id + " " + name);
        }

        @Override
        public void none() {
            order.add("none");
        }

        String at(String key) {
            return String.valueOf(json.get(key));
        }
    }

    /** The answer in parts of so many bytes, each a tenth of a second after the one before. */
    static Heard run(String answer, int size) {
        Heard h = new Heard();
        LiveCalls l = new LiveCalls(h);
        byte[] all = answer.getBytes(StandardCharsets.UTF_8);
        long now = 5000;
        for (int at = 0; at < all.length; at += size, now += 100) {
            byte[] b = java.util.Arrays.copyOfRange(all, at, Math.min(all.length, at + size));
            l.saw(b, b.length, now);
        }
        l.over();
        l.over();
        return h;
    }

    /** As the Buddy Engine sends what the model writes: so many letters a piece. */
    static String engine(String id, String text, int size) {
        StringBuilder b = new StringBuilder("data: {\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\"},\"finish_reason\":null}]}\n\n");
        for (int at = 0; at < text.length(); ) {
            int to = Math.min(text.length(), at + size);
            if (to < text.length() && Character.isLowSurrogate(text.charAt(to))) to++;
            b.append(": call ").append(id).append(' ').append(JSONObject.quote(text.substring(at, to))).append("\n\n");
            if (at % 5 == 0) b.append(": working\n\n");
            at = to;
        }
        return b.toString();
    }

    static String end(String why) {
        return "data: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"" + why + "\"}]}\n\ndata: [DONE]\n\n";
    }

    static String delta(String calls) {
        return "data: {\"choices\":[{\"index\":0,\"delta\":{\"tool_calls\":[" + calls + "]},\"finish_reason\":null}]}\n\n";
    }

    public static void main(String[] args) {
        String code = "class A {\n  String s = \"<b>\\n</b>\"; // 😀 ü </param> <parameter=x>\n}\n";
        String two = "<tool_call>\n<function=write>\n<parameter=path>\n/root/a b/A.java\n</parameter>\n<parameter=content>\n" + code
                + "\n</parameter>\n</function>\n</tool_call>\n<tool_call>\n<function=shell>\n<parameter=command>\nls -la\n</parameter>\n"
                + "<parameter=timeout>\n3000\n</parameter>\n</function>\n</tool_call>";
        String given = delta("{\"index\":0,\"id\":\"call_7_0\",\"type\":\"function\",\"function\":{\"name\":\"write\",\"arguments\":\"{}\"}}");
        for (int letters : new int[]{1, 3, 7, 1000}) for (int bytes : new int[]{1, 64, 100000}) {
            String how = " (" + letters + " letters a piece, " + bytes + " bytes a read)";
            Heard h = run(engine("7", two, letters) + given + end("tool_calls"), bytes);
            JSONObject w = new JSONObject(h.at("call_7_0 Write"));
            is("the file's path" + how, w.optString("path"), "/root/a b/A.java");
            is("its text" + how, w.optString("content"), code);
            is("the command after it" + how, new JSONObject(h.at("call_7_1 Bash")).toString(), new JSONObject("{\"command\":\"ls -la\",\"timeout\":\"3000\"}").toString());
            is("both whole at the end" + how, h.order.subList(h.order.size() - 2, h.order.size()), "[whole call_7_0 Write, whole call_7_1 Bash]");
        }
        // as MiniCPM5 writes them: a text between marks of its own, a number without
        String mini = "<function name=\"write\"><param name=\"path\"><![CDATA[/root/a b/A.java]]></param><param name=\"content\"><![CDATA[" + code
                + "]]></param></function>\n<function name=\"shell\"><param name=\"command\"><![CDATA[ls -la]]></param><param name=\"timeout\">3000</param></function>";
        for (int letters : new int[]{1, 3, 7, 1000}) for (int bytes : new int[]{1, 64, 100000}) {
            String how = " (MiniCPM5, " + letters + " letters a piece, " + bytes + " bytes a read)";
            Heard h = run(engine("7", mini, letters) + given + end("tool_calls"), bytes);
            JSONObject w = new JSONObject(h.at("call_7_0 Write"));
            is("the file's path" + how, w.optString("path"), "/root/a b/A.java");
            is("its text" + how, w.optString("content"), code);
            is("the command after it" + how, new JSONObject(h.at("call_7_1 Bash")).toString(), new JSONObject("{\"command\":\"ls -la\",\"timeout\":\"3000\"}").toString());
        }
        String half = two.substring(0, two.indexOf("</param>") + 4);
        Heard h = run(engine("7", half, 2), 64);
        is("a text on its way, but for what may be its end", h.at("call_7_0 Write").startsWith("{\"path\":\"\\/root") || h.at("call_7_0 Write").startsWith("{\"path\":\"/root"), true);
        is("and none once the answer broke off", h.order.get(h.order.size() - 1), "none");
        is("no call after all", last(run(engine("7", half, 2) + end("stop"), 64)), "none");
        is("cut at its longest", last(run(engine("7", half, 2) + end("length"), 64)), "none");
        is("other words in its place", run(engine("7", "<tool_call>\nhello <b>", 3) + end("stop"), 64).order, "[]");
        is("a phone tool isn't followed", run(engine("7", "<tool_call>\n<function=phone_tap>\n<parameter=element>\n5\n</parameter>\n</function>\n</tool_call>", 3)
                + given + end("tool_calls"), 64).order, "[]");

        String open = delta("{\"index\":0,\"id\":\"c1\",\"type\":\"function\",\"function\":{\"name\":\"write\",\"arguments\":\"\"}}");
        StringBuilder b = new StringBuilder(open);
        String in = new JSONObject().put("filePath", "/w/x.py").put("content", code).toString();
        for (int i = 0; i < in.length(); i += 4) b.append(delta("{\"index\":0,\"function\":{\"arguments\":" + JSONObject.quote(in.substring(i, Math.min(in.length(), i + 4))) + "}}"));
        b.append(delta("{\"index\":1,\"id\":\"c2\",\"function\":{\"name\":\"phone_tap\",\"arguments\":\"{\\\"element\\\":3}\"}}"));
        for (int bytes : new int[]{1, 50, 100000}) {
            h = run(b + end("tool_calls"), bytes);
            is("OpenAI's form, read by " + bytes, new JSONObject(h.at("c1 Write")).toString(), new JSONObject(in).toString());
            is("the step is whole, the phone's isn't told", last(h) + h.json.size(), "whole c1 Write1");
        }
        h = run(b + end("tool_calls"), 50);
        long told = h.order.stream().filter("piece"::equals).count(), reads = (b + end("tool_calls")).length() / 50;
        is("told about once a second, not at each read", told <= reads / 10 + 2 && told > 2, true);
        is("cut off", last(run(b + end("length"), 50)), "none");
        for (String why : new String[]{"error", "content_filter", "model_length"}) is("an answer that ends with " + why, last(run(b + end(why), 50)), "none");
        is("an error in the middle", last(run(b + "data: {\"error\":{\"message\":\"overloaded\"}}\n\ndata: [DONE]\n\n", 50)), "none");
        is("no error", last(run(b + "data: {\"error\":null,\"choices\":[{\"delta\":{},\"finish_reason\": \"stop\"}]}\n\n", 50)), "whole c1 Write");
        is("its stream broke off", last(run(b.toString(), 50)), "none");
        for (String index : new String[]{"\"index\":0,", ""}) { // (each call's id is new, its index isn't)
            h = run(delta("{" + index + "\"id\":\"a\",\"function\":{\"name\":\"phone_ask\",\"arguments\":\"{\\\"question\\\":\\\"ok?\\\"}\"}}")
                    + delta("{" + index + "\"id\":\"b\",\"function\":{\"name\":\"write\",\"arguments\":\"{\\\"filePath\\\":\"}}")
                    + delta("{" + index + "\"function\":{\"arguments\":\"\\\"/w/b.py\\\"}\"}}")
                    + delta("{" + index + "\"id\":\"c\",\"function\":{\"name\":\"edit\",\"arguments\":\"{\\\"filePath\\\":\\\"/w/c.py\\\"}\"}}") + end("tool_calls"), 100000);
            is("calls under one index (" + index + ")", h.json + " " + h.order.subList(h.order.size() - 2, h.order.size()),
                    "{b Write={\"filePath\":\"/w/b.py\"}, c Edit={\"filePath\":\"/w/c.py\"}} [whole b Write, whole c Edit]");
        }
        is("an answer in words", run("data: {\"choices\":[{\"delta\":{\"content\":\"say \\\"tool_calls\\\" : call 7\"},\"finish_reason\":null}]}\n\n" + end("stop"), 9).order, "[]");
        is("broken lines", run("data: {\"tool_calls\"\n\ndata: nothing\n\n: call\n: call 7\n: call 7 {\n: call 7 \"a\n\n" + end("stop"), 9).order, "[]");
        is("Windows line ends", last(run((open + end("tool_calls")).replace("\n", "\r\n"), 9)), "whole c1 Write");
        StringBuilder big = new StringBuilder(open);
        for (int i = 0; i < 300; i++) big.append(delta("{\"index\":0,\"function\":{\"arguments\":\"" + "x".repeat(1000) + "\"}}"));
        is("a very long one is followed only so far", run(big + end("tool_calls"), 4000).at("c1 Write").length() < 260_000, true);
        thinking(given, two);
        tools();
        System.out.println("live calls: " + n + " checks, " + bad + " failed");
        if (bad > 0) System.exit(1);
    }

    static String says(String key, String text) {
        return "data: {\"choices\":[{\"index\":0,\"delta\":{\"" + key + "\":" + JSONObject.quote(text) + "},\"finish_reason\":null}]}\n\n";
    }

    static void thinking(String given, String calls) {
        String mind = "First \"content\":\"x\" and {\"tool_calls\"…\n\nthen 😀 the rest.";
        for (String key : new String[]{"reasoning_content", "reasoning"}) for (int bytes : new int[]{1, 40, 100000}) {
            StringBuilder b = new StringBuilder(says("content", ""));
            for (int i = 0; i < mind.length(); i += 6) b.append(says(key, mind.substring(i, Math.min(mind.length(), i + 6))));
            Heard h = run(b + says("content", "Hello") + says("content", " you") + end("stop"), bytes);
            is(key + ", read by " + bytes, h.mind, mind);
            is("it has thought once its answer begins", h.all.subList(h.all.size() - 2, h.all.size()), "[thought, over true]");
            is("no step", h.order, "[]");
            h = run(b + engine("7", calls, 5) + given + end("tool_calls"), bytes);
            is("and once a step does", h.mind + " " + h.all.stream().filter("thought"::equals).count(), mind + " 1");
            is("before the step", h.all.indexOf("thought") < h.all.indexOf("piece") && h.all.lastIndexOf("thinks") < h.all.indexOf("thought"), true);
            is("each call's id", h.all.contains("call call_7_0") + " " + h.all.contains("call call_7_1") + " " + h.all.get(h.all.size() - 1), "true true over true");
            h = run(b.toString(), bytes);
            is("broken off", h.mind + " " + h.all.subList(h.all.size() - 2, h.all.size()), mind + " [thought, over true]");
        }
        is("both names at once are one thought", run("data: {\"choices\":[{\"delta\":{\"reasoning\":\"a\",\"reasoning_content\":\"a\",\"reasoning_details\":[{\"text\":\"a\"}]}}]}\n\n" + end("stop"), 9).mind, "a");
        is("none is no word", run("data: {\"choices\":[{\"delta\":{\"reasoning_content\":null,\"reasoning\":null,\"content\":\"b\"}}]}\n\n" + end("stop"), 9).all, "[over true]");
        is("a call without an id", run(delta("{\"index\":0,\"function\":{\"name\":\"write\",\"arguments\":\"{}\"}}") + end("tool_calls"), 9).all, "[over false]");
        is("a phone tool's id", run(delta("{\"index\":0,\"id\":\"p\",\"function\":{\"name\":\"phone_tap\",\"arguments\":\"{}\"}}") + end("tool_calls"), 9).all, "[call p, over true]");
    }

    static void tools() {
        for (int size : new int[]{1, 7, 1000}) {
            is("tools in a request", seen("{\"model\":\"x\",\"messages\":[],\"tools\":[{\"type\":\"function\"}]}", size), true);
            is("a title's request", seen("{\"messages\":[{\"content\":\"write \\\"tools\\\":[{ now\"}],\"tools\":[]}", size), false);
            is("a summary's request", seen("{\"messages\":[{\"content\":\"Sum it up. Do not continue the task or call tools. x\"}],\"tools\":[{\"type\":\"function\"}]}", size), false);
            is("a summary's, its tools first", seen("{\"tools\":[{\"type\":\"function\"}],\"messages\":[{\"content\":\"Do Do not continue the task or call tools.\"}]}", size), false);
            is("almost twice", seen("{\"\"tools\":[\"tools\":[{", size), true);
        }
    }

    private static boolean seen(String request, int size) {
        LiveCalls.Tools t = new LiveCalls.Tools();
        byte[] all = request.getBytes(StandardCharsets.UTF_8);
        for (int at = 0; at < all.length; at += size) {
            byte[] b = java.util.Arrays.copyOfRange(all, at, Math.min(all.length, at + size));
            t.saw(b, b.length);
        }
        return t.turn();
    }

    private static String last(Heard h) {
        return h.order.isEmpty() ? "" : h.order.get(h.order.size() - 1);
    }
}
