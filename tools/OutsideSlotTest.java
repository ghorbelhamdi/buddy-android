package app.buddy.assistant;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Run by tools/outsideslot-test.sh. */
public final class OutsideSlotTest {
    private static int checks, failed;
    private static final long MIN = 60_000L;
    private static final Set<String> busy = new HashSet<>();
    private static final List<String> freed = new ArrayList<>();
    private static final OutsideSlot.Work WORK = new OutsideSlot.Work() {
        @Override
        public boolean busy(String key) {
            return busy.contains(key);
        }

        @Override
        public void freed(String key) {
            freed.add(key);
        }
    };

    private static void eq(String what, Object want, Object got) {
        checks++;
        if (want == null ? got == null : want.equals(got)) return;
        failed++;
        System.out.println("FAIL " + what + ": want " + want + ", got " + got);
    }

    private static String take(OutsideSlot s, String device, String name, long now) {
        return s.take(device, name, now, WORK).name();
    }

    private static String sorted(List<String> l) {
        l.sort(null);
        return l.toString();
    }

    public static void main(String[] a) {
        for (String ok : new String[]{"a", "Work2", "ABCDEFGHIJ123456"}) eq("valid " + ok, true, OutsideSlot.valid(ok));
        for (String bad : new String[]{"", " ", "ABCDEFGHIJ1234567", "a-b", "a b", "a\tb", "a\n", "é", "١", "../x"})
            eq("not valid " + bad, false, OutsideSlot.valid(bad));

        String dev = Long.toString(1_798_000_000_000L, 36); // as Tailnet.add makes them
        eq("key", "outside-" + dev, OutsideSlot.key(dev, null));
        eq("key with a name", "outside-" + dev + "-work", OutsideSlot.key(dev, "work"));
        eq("device", dev, OutsideSlot.device("outside-" + dev));
        eq("device of a named one", dev, OutsideSlot.device("outside-" + dev + "-work"));
        eq("name", "work", OutsideSlot.name("outside-" + dev + "-work"));
        eq("no name", null, OutsideSlot.name("outside-" + dev));
        for (String k : new String[]{"outside", "outside-routines", "a-chat", "", null}) {
            eq("no computer: " + k, null, OutsideSlot.device(k));
            eq("nor a name: " + k, null, OutsideSlot.name(k));
        }

        // four names at work, the fifth is refused; the session without one, and another computer's, take no place
        OutsideSlot s = new OutsideSlot();
        for (String n : new String[]{"a", "b", "c", "d"}) eq("place for " + n, "IN", take(s, "pc", n, 0));
        eq("the fifth", "FULL", take(s, "pc", "e", 1));
        eq("one of the four again", "IN", take(s, "pc", "a", 1));
        eq("without a name", "IN", take(s, "pc", null, 1));
        eq("another computer", "IN", take(s, "mac", "e", 1));

        // ten minutes without a call free a place, but not one that is busy (a long call, a screen, a Stop)
        busy.add("outside-pc-b");
        eq("still full at ten minutes", "FULL", take(s, "pc", "e", 10 * MIN));
        s.used("outside-pc-a", 9 * MIN); // (a call that took long ended)
        eq("then a place is free", "IN", take(s, "pc", "e", 10 * MIN + 1));
        freed.sort(null);
        eq("the idle ones, not the busy or used one", "[outside-pc-c, outside-pc-d]", freed.toString());
        s.used("outside-pc-c", 10 * MIN + 1);
        eq("one that is gone isn't back by a late end", "IN", take(s, "pc", "f", 10 * MIN + 1)); // a, b, e, f
        eq("full again", "FULL", take(s, "pc", "c", 10 * MIN + 1));

        // a session just stopped doesn't come back under another name, nor without one; the others go on
        busy.clear();
        s = new OutsideSlot();
        take(s, "pc", "a", 0);
        take(s, "pc", "b", 0);
        take(s, "pc", "c", 0); // (it only says its name: the user sees a and b at work)
        eq("what the user doesn't see stops too", "[outside-pc-c]",
                s.stop("outside-pc-a", MIN, Arrays.asList("outside-pc-a", "outside-pc-b", "outside-mac-c")).toString());
        eq("a new name in the minute", "STOPPED", take(s, "pc", "x", 1));
        eq("no name in the minute", "STOPPED", take(s, "pc", null, 1));
        eq("until", MIN, s.stoppedUntil("pc", 1));
        eq("the other at work", "IN", take(s, "pc", "b", 1));
        eq("the stopped one (its tools refuse it)", "IN", take(s, "pc", "a", 1));
        eq("another computer", "IN", take(s, "mac", "x", 1));
        eq("a new name after the minute", "IN", take(s, "pc", "x", MIN));
        eq("over", 0L, s.stoppedUntil("pc", MIN));
        take(s, "mac", "z", 2 * MIN);
        eq("without a name", "[outside-pc-a, outside-pc-b, outside-pc-c, outside-pc-x]",
                sorted(s.stop("outside-pc", 3 * MIN, new HashSet<>())));
        eq("the unnamed one stopped", "STOPPED", take(s, "pc", "y", 2 * MIN));
        eq("this phone's own terminal", "[]", s.stop("outside", 9 * MIN, new HashSet<>()).toString());
        s.stop("outside-routines", 9 * MIN, new HashSet<>());
        eq("no computer's", 0L, s.stoppedUntil("routines", 2 * MIN));

        // unpaired: nothing is kept of it
        s.forget("pc");
        eq("nor its Stop", 0L, s.stoppedUntil("pc", 2 * MIN));
        for (String n : new String[]{"p", "q", "r", "t"}) eq("nor its names " + n, "IN", take(s, "pc", n, 2 * MIN));

        System.out.println(failed == 0 ? "OK (" + checks + " checks)" : failed + " of " + checks + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
