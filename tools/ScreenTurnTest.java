package app.buddy.assistant;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Run by tools/screen-turn-test.sh. */
public final class ScreenTurnTest {
    private static int checks, failed;
    private static final long MIN = 60_000L;
    private static final Set<String> atWork = new HashSet<>();

    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) {
            failed++;
            System.out.println("FAIL " + what);
        }
    }

    private static void working(String... chats) {
        atWork.clear();
        atWork.addAll(Arrays.asList(chats));
        for (String c : new String[]{"me", "me2", "task", "task2"}) ScreenTurn.forget(c);
    }

    /** One whole step. */
    private static boolean step(String chat, long at) {
        boolean ok = ScreenTurn.take(chat, chat.startsWith("task"), at, atWork::contains);
        if (ok) ScreenTurn.done(chat, at);
        return ok;
    }

    public static void main(String[] a) {
        working("me", "task");
        check("a chat that never used the screen holds nobody up", step("task", 0));

        working("me", "task");
        step("me", 0);
        check("the task waits for a chat that uses it", !step("task", MIN));
        check("that chat goes on", step("me", 2 * MIN));
        check("from its last step on", !step("task", 6 * MIN));
        check("not for one that does other things by now", step("task", 7 * MIN));
        check("then the chat waits for the task", !step("me", 8 * MIN));
        check("and has to read the screen again", ScreenTurn.stale("me", false));
        atWork.remove("task");
        check("the task ended", step("me", 9 * MIN));
        check("a tap by the old read isn't made", ScreenTurn.stale("me", false));
        check("reading it", !ScreenTurn.stale("me", true));
        check("then it goes on", !ScreenTurn.stale("me", false));

        working("me", "task");
        ScreenTurn.take("me", false, 0, atWork::contains); // (a tap whose approval waits)
        check("a step under way keeps the screen however long", !step("task", 60 * MIN));
        ScreenTurn.done("me", 60 * MIN);
        atWork.remove("me");
        check("until its chat's run is over", step("task", 60 * MIN));

        working("task", "task2");
        step("task", 0);
        check("two tasks take turns", !step("task2", 1));

        working("me", "me2");
        step("me", 0);
        check("two chats of the user's share the screen as before", step("me2", 1) && step("me", 2));
        check("and no re-read is asked", !ScreenTurn.stale("me", false) && !ScreenTurn.stale("me2", false));

        // how long a task has waited: 45 s a call, again and again
        ScreenTurn.Wait w = new ScreenTurn.Wait();
        long now = 0, waited = 0;
        for (int s = 0; s <= 45; s++) waited = w.held(now = s * 1000L);
        check("one call's wait", waited == 45_000);
        check("an hour of other work is no wait", w.held(now += 60 * MIN) == 45_000);
        check("nor is it all forgotten", w.held(now += 1000) == 46_000);
        check("a second call beside it doesn't count twice", w.held(now) == 46_000);
        w = new ScreenTurn.Wait();
        now = 5 * MIN;
        long from = now;
        w.held(now);
        for (int call = 0; (waited = w.held(now)) < 60 * MIN && call < 1000; call++) { // (10 s of thinking between the calls)
            for (int s = 0; s < 45; s++) w.held(now += 1000);
            now += 10_000;
        }
        check("one that only waits has waited an hour after an hour", waited >= 60 * MIN && now - from < 61 * MIN);

        // a card that waits for the user
        atWork.clear(); // (here: the chats with a card open)
        atWork.add("me");
        check("on the phone's screen any card is in the way", ScreenTurn.cardHolds(true, false, "task", atWork::contains));
        check("off it another chat's isn't", !ScreenTurn.cardHolds(true, true, "task", atWork::contains));
        check("the chat's own is", ScreenTurn.cardHolds(true, true, "me", atWork::contains));
        check("a session outside Buddy waits for any", ScreenTurn.cardHolds(true, true, null, atWork::contains));
        check("no card, nothing to wait for", !ScreenTurn.cardHolds(false, false, "me", atWork::contains));

        // its app goes back from the user's screen to its hidden one
        working("me", "me2");
        int before = ScreenTurn.moves("me");
        ScreenTurn.take("me", false, 0, atWork::contains);
        check("a step at work isn't told to stop", !ScreenTurn.moving("me", before));
        ScreenTurn.leave("me");
        check("the app waits for that step", ScreenTurn.busy("me"));
        check("a step that has only begun may not touch the screen", ScreenTurn.moving("me", before));
        check("another chat's may", !ScreenTurn.moving("me2", ScreenTurn.moves("me2")));
        ScreenTurn.done("me", 1);
        check("then the app can go", !ScreenTurn.busy("me"));
        ScreenTurn.left("me", false);
        check("it stayed: the steps go on", !ScreenTurn.moving("me", before) && !ScreenTurn.tell("me"));
        ScreenTurn.leave("me");
        ScreenTurn.left("me", true);
        check("it went: a step from before is held", ScreenTurn.moving("me", before));
        check("one that begins now isn't", !ScreenTurn.moving("me", ScreenTurn.moves("me")));
        check("its agent hears it once", ScreenTurn.tell("me") && !ScreenTurn.tell("me"));
        ScreenTurn.left("me", true);
        ScreenTurn.forget("me");
        check("a new run has nothing to hear", !ScreenTurn.tell("me"));

        // and it has no claim on the user's screen then
        working("me", "timer");
        ScreenTurn.take("me", false, 0, atWork::contains);
        check("a step under way uses the screen", ScreenTurn.inUse(1, atWork::contains));
        ScreenTurn.drop("me");
        check("its claim stays while it does", ScreenTurn.inUse(1, atWork::contains));
        ScreenTurn.done("me", 1);
        check("a scheduled task waits for it", !ScreenTurn.take("timer", true, 2, atWork::contains));
        ScreenTurn.leave("me");
        ScreenTurn.left("me", true);
        check("nobody uses the screen once it went", !ScreenTurn.inUse(2, atWork::contains));
        check("the scheduled task goes on at once", ScreenTurn.take("timer", true, 2, atWork::contains));
        ScreenTurn.done("timer", 3);
        check("a run that is over doesn't use it", !ScreenTurn.inUse(4, k -> false));

        System.out.println(checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
