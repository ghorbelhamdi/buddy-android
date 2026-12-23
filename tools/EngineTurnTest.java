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
        System.out.println("engine turn: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
