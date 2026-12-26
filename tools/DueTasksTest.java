package app.buddy.assistant;

import java.util.Collections;
import java.util.TimeZone;

/** Run by tools/due-tasks-test.sh. */
public final class DueTasksTest {
    private static int checks, failed;
    private static final long MIN = 60_000L, HOUR = 60 * MIN, NOON = 1_766_660_400_000L; // 2025-12-25 11:00 UTC

    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) {
            failed++;
            System.out.println("FAIL " + what);
        }
    }

    private static DueTasks.Task one(DueTasks d) {
        d.add("a", NOON, null, NOON);
        return d.get("a");
    }

    /** The main thread up to this time. */
    private static void run(java.util.List<Object[]> queue, long[] now, long until) {
        while (true) {
            Object[] next = null;
            for (Object[] q : queue) if ((Long) q[1] <= until && (next == null || (Long) q[1] < (Long) next[1])) next = q;
            if (next == null) break;
            queue.remove(next);
            now[0] = Math.max(now[0], (Long) next[1]);
            ((Runnable) next[0]).run();
        }
        now[0] = until;
    }

    public static void main(String[] args) {
        DueTasks.Look start = DueTasks.Look.START, wait = DueTasks.Look.WAIT, over = DueTasks.Look.GIVE_UP;

        DueTasks.Task t = one(new DueTasks());
        check("nothing in the way: it starts", DueTasks.look(t, DueTasks.Hold.NONE, NOON, 0) == start);
        for (DueTasks.Hold h : new DueTasks.Hold[]{DueTasks.Hold.CHAT, DueTasks.Hold.PAUSE, DueTasks.Hold.SHARED}) {
            t = one(new DueTasks());
            check(h + ": waits", DueTasks.look(t, h, NOON, 0) == wait);
            check(h + ": still waits after 5 hours", DueTasks.look(t, h, NOON + 5 * HOUR, 5 * HOUR) == wait);
            check(h + ": over, it starts", DueTasks.look(t, DueTasks.Hold.NONE, NOON + 6 * HOUR, 6 * HOUR) == start);
            check(h + ": given up after a day", DueTasks.look(t, h, NOON + 24 * HOUR, 24 * HOUR) == over);
        }
        t = one(new DueTasks());
        check("offline waits", DueTasks.look(t, DueTasks.Hold.OFFLINE, NOON, 0) == wait);
        check("offline for 59 minutes", DueTasks.look(t, DueTasks.Hold.OFFLINE, NOON + 59 * MIN, 59 * MIN) == wait);
        check("offline for an hour", DueTasks.look(t, DueTasks.Hold.OFFLINE, NOON + HOUR, HOUR) == over);
        t = one(new DueTasks());
        DueTasks.look(t, DueTasks.Hold.CHAT, NOON, 0);
        check("the hour offline begins when it is what holds it", DueTasks.look(t, DueTasks.Hold.OFFLINE, NOON + 3 * HOUR, 3 * HOUR) == wait);
        t = one(new DueTasks());
        DueTasks.look(t, DueTasks.Hold.OFFLINE, NOON, 0);
        check("back online late, looked at late: it starts", DueTasks.look(t, DueTasks.Hold.NONE, NOON + 3 * HOUR, 3 * HOUR) == start);
        t = one(new DueTasks());
        check("the service has a moment to connect", DueTasks.look(t, DueTasks.Hold.SERVICE, NOON, 0) == wait);
        check("and no more", DueTasks.look(t, DueTasks.Hold.SERVICE, NOON + MIN, MIN) == over);

        // due again while it waits: one task, its newest time, and its day anew
        DueTasks d = new DueTasks();
        d.add("a", NOON, "the charger is connected", NOON);
        d.add("a", NOON + 23 * HOUR, null, NOON + 23 * HOUR);
        check("one task", d.keys().equals(Collections.singletonList("a")));
        check("its newest time", d.get("a").at == NOON + 23 * HOUR);
        check("the event is kept", "the charger is connected".equals(d.get("a").event));
        check("its day begins again", DueTasks.look(d.get("a"), DueTasks.Hold.CHAT, NOON + 25 * HOUR, 0) == wait);

        // a restart of Buddy
        d.add("b", NOON, null, NOON + 1);
        d.add("b/123456", NOON, null, NOON);
        DueTasks after = new DueTasks();
        after.load(d.save(), NOON + 30 * HOUR);
        check("both chats' tasks are back, the message its chat keeps isn't", after.keys().equals(java.util.Arrays.asList("a", "b")));
        check("with their times", after.get("b").at == NOON && after.get("b").since == NOON + 1);
        check("and the event", "the charger is connected".equals(after.get("a").event) && after.get("b").event == null);
        check("an old one is given up", DueTasks.look(after.get("b"), DueTasks.Hold.CHAT, NOON + 30 * HOUR, 0) == over);
        check("also with nothing in its way any more", DueTasks.look(after.get("b"), DueTasks.Hold.NONE, NOON + 48 * HOUR, 0) == over);
        check("one of 23 hours starts", DueTasks.look(after.get("b"), DueTasks.Hold.NONE, NOON + 23 * HOUR, 0) == start);
        after.add("b", NOON + 30 * HOUR, null, NOON + 30 * HOUR);
        after.load(d.save(), NOON + 30 * HOUR);
        check("read again, none is there twice, nor older", after.keys().size() == 2 && after.get("b").at == NOON + 30 * HOUR);
        d.remove("b");
        after = new DueTasks();
        after.load(d.save(), NOON);
        check("one that started isn't back", after.keys().equals(Collections.singletonList("a")));
        after = new DueTasks();
        after.load(java.util.Arrays.asList("old", "x\tbad\t1\t"), NOON);
        check("an earlier Buddy's, and a broken one", after.keys().equals(Collections.singletonList("old")) && after.get("old").since == NOON);

        // when what waits is looked at: behind what the end of a run posted (the main thread: work in the order of its time)
        java.util.List<Object[]> queue = new java.util.ArrayList<>(); // {Runnable, Long when}
        long[] now = {0};
        StringBuilder did = new StringBuilder();
        DueTasks.Looks looks = new DueTasks.Looks(new DueTasks.Main() {
            @Override
            public void post(Runnable r, long ms) {
                queue.add(new Object[]{r, now[0] + ms});
            }

            @Override
            public void cancel(Runnable r) {
                queue.removeIf(q -> q[0] == r);
            }
        }, () -> did.append("look "));
        Runnable end = () -> { // (ChatHub: Auto's hand-over and the user's notes are posted, then everyone hears of the end)
            did.append("end ");
            queue.add(new Object[]{(Runnable) () -> did.append("handed on "), now[0]});
            looks.soon();
            did.append("others hear ");
        };
        end.run();
        run(queue, now, 0);
        check("the look comes last: " + did, did.toString().equals("end others hear handed on look "));
        did.setLength(0);
        looks.soon(); // (some change just before)
        queue.add(0, new Object[]{end, 0L});
        run(queue, now, 0);
        check("also when one was on its way: " + did, did.toString().equals("end others hear handed on look "));
        did.setLength(0);
        looks.again(3000);
        queue.add(0, new Object[]{end, 3000L}); // (the run ends just as the time is up)
        run(queue, now, 2999);
        check("not before its time", did.length() == 0);
        run(queue, now, 3000);
        check("a timed one too: " + did, did.toString().startsWith("end others hear handed on look"));
        did.setLength(0);
        looks.again(3000);
        looks.again(30_000);
        run(queue, now, 32_999);
        check("one time only", did.length() == 0);
        looks.stop();
        run(queue, now, 99_000);
        check("none once nothing waits", did.length() == 0);

        // late
        t = one(new DueTasks());
        check("an alarm a few minutes late isn't", !t.late(NOON + 9 * MIN));
        check("late", t.late(NOON + 10 * MIN));

        // the same time of day again, an hour further west
        TimeZone was = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("GMT+1"));
        String ran = DueTasks.slot(NOON);
        check("another time", !DueTasks.slot(NOON + HOUR).equals(ran) && !DueTasks.slot(NOON + 24 * HOUR).equals(ran));
        TimeZone.setDefault(TimeZone.getTimeZone("GMT"));
        check("12:00 comes a second time that day", DueTasks.slot(NOON + HOUR).equals(ran));
        TimeZone.setDefault(was);

        System.out.println(checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
