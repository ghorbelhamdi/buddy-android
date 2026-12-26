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
        check("the Buddy Engine has it", EngineTurn.listens("buddy-engine listening 127.0.0.1:8772\nthermal status=0\n", 8772), true);
        check("another port", EngineTurn.listens("buddy-engine listening 127.0.0.1:87721\n", 8772), false);
        check("it couldn't have it", EngineTurn.listens("couldn't bind HTTP server socket, hostname: 127.0.0.1, port: 8772\n", 8772), false);
        check("nothing said yet", EngineTurn.listens("", 8772), false);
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
