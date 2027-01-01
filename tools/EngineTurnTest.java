package app.buddy.assistant;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;

/** When a preload makes room for another model, and that nothing else ever does. */
public final class EngineTurnTest {
    private static int checks, failed;

    private static void check(String what, boolean got, boolean want) {
        checks++;
        if (got == want) return;
        failed++;
        System.out.println("FAIL " + what + ": " + got);
    }

    private static String lines(String s) {
        java.nio.charset.Charset utf8 = java.nio.charset.StandardCharsets.UTF_8;
        return new String(EngineTurn.withReason(s.getBytes(utf8), () -> "{\"zu hei\u00df\"}"), utf8);
    }

    public static void main(String[] a) {
        String big = "big", small = "small";
        Collection<String> none = Collections.emptyList(), forSmall = Collections.singletonList(small),
                forBig = Collections.singletonList(big), both = Arrays.asList(small, big);

        check("a preload nobody waits behind loads on", EngineTurn.givesUpLoading(big, true, false, none), false);
        check("a message on another model ends it", EngineTurn.givesUpLoading(big, true, false, forSmall), true);
        check("a message on the same model waits for it", EngineTurn.givesUpLoading(big, true, false, forBig), false);
        check("so does one of two", EngineTurn.givesUpLoading(big, true, false, both), false);
        check("a chat put on another model ends it", EngineTurn.givesUpLoading(big, true, true, none), true);
        check("not while another chat waits for it", EngineTurn.givesUpLoading(big, true, true, forBig), false);

        check("a preload's reading ends for another model", EngineTurn.stopsPreload(big, small, 0, 1, forSmall), true);
        check("not for the same model", EngineTurn.stopsPreload(big, big, 0, 1, forBig), false);
        check("not while a chat waits for the loaded one", EngineTurn.stopsPreload(big, small, 0, 1, both), false);
        check("a model with nothing to do is left to the request that needs the room", EngineTurn.stopsPreload(big, small, 0, 0, forSmall), false);
        check("no model, nothing to stop", EngineTurn.stopsPreload("", small, 0, 0, forSmall), false);

        // whatever else holds: a chat's own model is never given up while it loads, nor one that answers a chat stopped
        for (Collection<String> w : Arrays.asList(none, forSmall, forBig, both)) {
            for (int i = 0; i < 2; i++) {
                check("a chat's own load", EngineTurn.givesUpLoading(big, false, i == 1, w), false);
            }
            for (int answers = 1; answers < 3; answers++) for (int more = 0; more < 2; more++) {
                for (String m : new String[]{big, small}) {
                    check("a model that answers", EngineTurn.stopsPreload(big, m, answers, answers + more, w), false);
                }
            }
        }
        // (what each engine writes, and what else has the port's number in it)
        check("llama.cpp's server has the port", EngineTurn.listens("load: done\n0.04.716.781 I srv  server_on_li: listening on http://127.0.0.1:8772\n", 8772), true);
        check("a newer server has it", EngineTurn.listens("0.00.890.108 I srv  server_on_li: listening on http://localhost:8772\n", 8772), true);
        check("a newer server, another port", EngineTurn.listens("srv  server_on_li: listening on http://localhost:18772\n", 8772), false);
        check("the Buddy Engine has it", EngineTurn.listens("buddy-engine listening 127.0.0.1:8772\nthermal status=0\n", 8772), true);
        check("another port", EngineTurn.listens("buddy-engine listening 127.0.0.1:87721\n", 8772), false);
        check("it couldn't have it", EngineTurn.listens("couldn't bind HTTP server socket, hostname: 127.0.0.1, port: 8772\n", 8772), false);
        check("nothing said yet", EngineTurn.listens("", 8772), false);
        // why one didn't start: the reason comes long before the end of llama.cpp's log
        String load = "0.00.101.003 E llama_model_load: error loading model: unknown model architecture: 'new'\n",
                rest = "0.00.101.010 E llama_model_load_from_file_impl: failed to load model\n"
                        + "0.00.101.022 E common_init_from_params: failed to load model '/m/own-x.gguf'\n"
                        + "0.00.101.030 E srv    load_model: failed to load model, '/m/own-x.gguf'\n"
                        + "0.00.101.041 I srv    operator(): operator(): cleaning up before exit...\n"
                        + "0.00.101.090 E srv  llama_server: exiting due to model loading error\n";
        String why = EngineTurn.why("0.00.000.001 I main: loading\n" + load.replace("new", "first try") + "x\n" + load + rest);
        check("the reason a model doesn't load, as the engine wrote it", why.startsWith(load.trim() + " "), true);
        check("and the last three lines after it", why.endsWith("own-x.gguf' 0.00.101.041 I srv    operator(): operator(): cleaning up before exit... "
                + "0.00.101.090 E srv  llama_server: exiting due to model loading error"), true);
        check("once", why.indexOf("error loading model: ") == why.lastIndexOf("error loading model: "), true);
        check("a chat template it can't read", EngineTurn.why("srv    load_model: chat template parsing error: Unexpected 'x'\na\nb\nc\nd").equals(
                "srv    load_model: chat template parsing error: Unexpected 'x' b c d"), true);
        // (jinja/runtime.cpp in b12800: a template that stops with an error of its own, or breaks while it runs)
        String ran = "0.01.000.000 E srv    load_model: chat template parsing error: \n------------\nWhile executing CallExpression at line 5, column 3 in source:\n"
                + "...{{ raise_exception('x') }}...\n   ^\nError: Jinja Exception: ", after = "\n0.01.000.001 E srv    load_model: please consider disabling jinja\n"
                + "0.01.000.002 E srv    load_model: for example: --no-jinja\n0.01.000.003 I srv    operator(): cleaning up\n0.01.000.004 E exiting\n";
        check("a chat template that stops with an error", EngineTurn.why(ran + "Only two roles" + after).startsWith(
                "0.01.000.000 E srv    load_model: chat template parsing error: Error: Jinja Exception: Only two roles 0.01.000.002 E"), true);
        char[] xs = new char[5 << 20];
        java.util.Arrays.fill(xs, 'x');
        String endless = new String(xs);
        check("one that writes 5 MB there is cut", EngineTurn.why(ran + endless + after).length() < 1500, true);
        check("and so are the last three lines", EngineTurn.why(endless + "\n" + endless + "\n" + endless).length() == 3 * 1001 + 2, true);
        check("no memory for its context", EngineTurn.why("llama_init_from_model: failed to initialize the context: no buffer\na\nb\nc").equals(
                "llama_init_from_model: failed to initialize the context: no buffer a b c"), true);
        check("a reason among the last three stays where it is", EngineTurn.why("a\nb: error loading model: x\nc\n").equals("a b: error loading model: x c"), true);
        check("no reason: the last three, as before", EngineTurn.why("a\nb\nE fastrpc_mmap failed\n d \n").equals("b E fastrpc_mmap failed d"), true);
        check("an empty log", EngineTurn.why("").isEmpty(), true);
        check("Android closed it", EngineTurn.ended(137, false).contains("closed by Android"), true);
        check("it crashed", EngineTurn.ended(139, false).contains("(signal 11)"), true);
        check("it ended by itself", EngineTurn.ended(1, false).contains("(code 1)"), true);
        check("the heat comes before the signal it was ended with", EngineTurn.ended(143, true).contains("too hot"), true);

        String hot = "thermal stop: the phone stayed too hot for two minutes";
        String log = "generation failed: an earlier one\nthermal pause: cooling before continuing\ngeneration failed: " + hot + "\n";
        check("the latest reason in its log", EngineTurn.reason(log).equals(hot), true);
        check("it is the heat", EngineTurn.stayedHot(EngineTurn.reason(log)), true);
        check("another one isn't", EngineTurn.stayedHot(EngineTurn.reason("generation failed: an earlier one")), false);
        check("a log without a reason", EngineTurn.reason("thermal status=0\n").isEmpty(), true);

        String words = "data: {\"choices\":[{\"delta\":{\"content\":\"Generation interrupted, \u00e9\u4e2d\"}}]}\n\n";
        String event = "data: {\"error\": {\"message\": \"Generation interrupted\", \"type\": \"server_error\"}}\n\n", end = "data: [DONE]\n\n";
        check("the answer's own words stay", lines(words + end).equals(words + end), true);
        check("the engine's event gets the reason", lines(words + event + end).equals(words + "data: {\"zu hei\u00df\"}\n\n" + end), true);
        String asSent = "data: {\"error\":{\"message\":\"Generation interrupted\",\"type\":\"server_error\"}}\n\n"; // (the engine writes no spaces)
        check("as the engine writes it", lines(asSent + end).equals("data: {\"zu hei\u00df\"}\n\n" + end), true);
        byte[] cut = "data: a\n\ndata: {\"err".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        check("a line that isn't whole waits for its rest", EngineTurn.wholeLines(cut, cut.length) == 9, true);
        check("no line yet", EngineTurn.wholeLines(cut, 5) == 0, true);

        System.out.println("engine turn: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
