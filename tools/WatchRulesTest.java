package app.buddy.assistant;

import java.util.Arrays;
import java.util.List;

/** Run by tools/watch-rules-test.sh. */
public final class WatchRulesTest {
    private static int checks, failed;

    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) {
            failed++;
            System.out.println("FAIL " + what);
        }
    }

    private static final WatchRules.Show CARD = WatchRules.Show.CARD, ON_PHONE = WatchRules.Show.ON_PHONE,
            NOTHING = WatchRules.Show.NOTHING;

    private static void cards() {
        check("a plain card shows", WatchRules.card(false, false, false, false, false) == CARD);
        check("a step for a tap stays on the phone", WatchRules.card(false, true, false, false, false) == ON_PHONE);
        check("one for Buddy only does", WatchRules.card(false, false, true, false, false) == ON_PHONE);
        check("a hidden one does", WatchRules.card(false, false, false, true, false) == ON_PHONE);
        check("money does", WatchRules.card(false, false, false, false, true) == ON_PHONE);
        for (int i = 0; i < 16; i++) check("nothing of an incognito chat " + i,
                WatchRules.card(true, (i & 1) != 0, (i & 2) != 0, (i & 4) != 0, (i & 8) != 0) == NOTHING);
    }

    private static void approve() {
        check("unlocked: yes", "yes".equals(WatchRules.approve(100, false, false, false, false)));
        check("unlocked: yes, also for a tap", "yes".equals(WatchRules.approve(100, false, false, false, true)));
        check("locked: unlock first", "unlock".equals(WatchRules.approve(100, false, true, false, false)));
        check("locked, allowed: yes", "yes".equals(WatchRules.approve(100, false, true, true, false)));
        check("locked, allowed, but a tap: unlock first", "unlock".equals(WatchRules.approve(100, false, true, true, true)));
        check("1500 characters still", "yes".equals(WatchRules.approve(1500, false, false, false, false)));
        check("1501: on the phone", "phone".equals(WatchRules.approve(1501, false, false, true, false)));
        check("a finger's yes: on the phone", "phone".equals(WatchRules.approve(10, true, false, true, false)));
    }

    private static WatchRules.Answer answer(WatchRules.Show s, boolean same, String what, boolean question, boolean open, String approve) {
        return WatchRules.answer(s, same, what, question, open, approve);
    }

    private static void answers() {
        WatchRules.Answer go = WatchRules.Answer.DO, gone = WatchRules.Answer.GONE, lock = WatchRules.Answer.UNLOCKED_FIRST,
                phone = WatchRules.Answer.ON_PHONE;
        check("approve", answer(CARD, true, "approve", false, true, "yes") == go);
        check("approve, locked", answer(CARD, true, "approve", false, true, "unlock") == lock);
        check("approve, on the phone only", answer(CARD, true, "approve", false, true, "phone") == phone);
        check("approve, no word on it", answer(CARD, true, "approve", false, true, null) == phone);
        check("deny, locked", answer(CARD, true, "deny", false, true, "unlock") == go);
        check("deny a long one", answer(CARD, true, "deny", false, true, "phone") == go);
        check("hold", answer(CARD, true, "hold", false, true, "unlock") == go);
        check("an option", answer(CARD, true, "option", true, true, "unlock") == go);
        check("words", answer(CARD, true, "words", true, true, "unlock") == go);
        check("a question with a step first: on the phone", answer(CARD, true, "option", true, false, "yes") == phone);
        check("words for it too", answer(CARD, true, "words", true, false, "yes") == phone);
        check("a question has no yes", answer(CARD, true, "approve", true, true, "yes") == gone);
        check("nor a no", answer(CARD, true, "deny", true, true, "yes") == gone);
        check("an approval has no options", answer(CARD, true, "option", false, true, "yes") == gone);
        check("nor words", answer(CARD, true, "words", false, true, "yes") == gone);
        check("anything else", answer(CARD, true, "", false, true, "yes") == gone);
        for (String what : new String[]{"approve", "deny", "option", "words", "hold", ""}) for (int q = 0; q < 2; q++) {
            check(what + ": another card", answer(CARD, false, what, q == 1, true, "yes") == gone);
            check(what + ": a card that isn't shown", answer(ON_PHONE, true, what, q == 1, true, "yes") == phone);
            check(what + ": an incognito chat's", answer(NOTHING, true, what, q == 1, true, "yes") == gone);
        }
    }

    private static void changes() {
        WatchRules.Need free = WatchRules.Need.FREE, confirm = WatchRules.Need.CONFIRM, refused = WatchRules.Need.REFUSED;
        for (String k : new String[]{"agent", "model", "effort", "pinned", "archived"}) check(k + " is free",
                WatchRules.change(k, true, true) == free && WatchRules.change(k, false, false) == free);
        check("approvals that ask less", WatchRules.change("approvals", false, true) == confirm);
        check("approvals that ask more", WatchRules.change("approvals", false, false) == free);
        for (String k : new String[]{"dev", "background"}) {
            check(k + " on", WatchRules.change(k, true, false) == confirm);
            check(k + " off", WatchRules.change(k, false, false) == free);
        }
        for (String k : new String[]{"", null, "title", "folder", "auto", "group", "unread", "schedule", "Dev"})
            check("no " + k, WatchRules.change(k, true, false) == refused && WatchRules.change(k, false, false) == refused);
        check("run", WatchRules.routine("run") == free);
        check("off", WatchRules.routine("off") == free);
        check("on", WatchRules.routine("on") == confirm);
        check("no delete", WatchRules.routine("delete") == refused && WatchRules.routine("") == refused && WatchRules.routine(null) == refused);
        check("a rule on", WatchRules.rule(true) == confirm);
        check("a rule off", WatchRules.rule(false) == free);
    }

    private static String n(int i) {
        return String.format("%016x", i);
    }

    private static void sent() {
        check("numbers", WatchRules.number(WatchWire.number()) && WatchRules.number(n(7)));
        for (String s : new String[]{null, "", "12", n(1) + "0", n(1).substring(1), "zzzzzzzzzzzzzzzz", "000000000000000 ", "00000000\n0000000"})
            check("no number: " + s, !WatchRules.number(s));
        WatchRules.Sent s = new WatchRules.Sent(null);
        check("new", s.answer(n(1)) == null);
        s.put(n(1), "");
        check("on its way", "".equals(s.answer(n(1))));
        check("on its way, after a restart", "".equals(new WatchRules.Sent(s.save()).answer(n(1))));
        s.put(n(1), "{\"chat\":\"a b\",\"run\":3}");
        check("sent", "{\"chat\":\"a b\",\"run\":3}".equals(new WatchRules.Sent(s.save()).answer(n(1))));
        s.put(n(2), "two\nlines");
        check("one line each", "two lines".equals(new WatchRules.Sent(s.save()).answer(n(2))) && new WatchRules.Sent(s.save()).answer("lines") == null);
        s.drop(n(2));
        check("dropped", s.answer(n(2)) == null && new WatchRules.Sent(s.save()).answer(n(2)) == null);
        for (int i = 10; i < 60; i++) s.put(n(i), "x" + i);
        check("the last 50", s.answer(n(1)) == null && "x10".equals(s.answer(n(10))) && "x59".equals(s.answer(n(59))));
        s.put(n(10), "again");
        s.put(n(60), "x60");
        check("one of them again keeps its place", s.answer(n(10)) == null && "x11".equals(s.answer(n(11))));
        WatchRules.Sent bad = new WatchRules.Sent("rubbish\n\n " + n(3) + " x\n" + n(4) + " good\n" + n(5));
        check("what can't be read is left out", bad.answer(n(3)) == null && "good".equals(bad.answer(n(4))) && bad.answer(n(5)) == null);
    }

    private static void clip() {
        check("short", "abc".equals(WatchRules.clip("abc", 3)) && "".equals(WatchRules.clip(null, 3)));
        check("long", "ab\u2026".equals(WatchRules.clip("abcd", 3)));
        String face = "\uD83D\uDE00";
        check("no half of a character", ("a\u2026").equals(WatchRules.clip("a" + face + "bc", 3)));
        check("a whole one", (face + "\u2026").equals(WatchRules.clip(face + "abc", 3)));
    }

    private static byte[] bytes(int from, int length) {
        byte[] b = new byte[length];
        for (int i = 0; i < length; i++) b[i] = (byte) (from + i);
        return b;
    }

    private static void pieces() {
        WatchRules.Pieces p = new WatchRules.Pieces();
        List<byte[]> l = p.add(bytes(0, 2560));
        check("two pieces of a frame", l.size() == 2 && l.get(0).length == 1280 && Arrays.equals(l.get(1), bytes(1280, 1280)));
        check("nothing left", p.rest() == null && p.total() == 2560);
        p = new WatchRules.Pieces();
        check("too little", p.add(bytes(0, 1000)).isEmpty());
        l = p.add(bytes(1000, 301));
        check("across frames", l.size() == 1 && Arrays.equals(l.get(0), bytes(0, 1280)));
        check("the rest in whole samples", Arrays.equals(p.rest(), bytes(1280, 20)));
        check("nothing twice", p.rest() == null);
        check("an empty frame", p.add(new byte[0]).isEmpty());
        p = new WatchRules.Pieces();
        int got = 0;
        for (int i = 0; i < WatchWire.TALK_MAX_BYTES / 2560 + 5; i++) got += p.add(new byte[2560]).size() * 1280;
        check("two minutes at most", p.full() && got == WatchWire.TALK_MAX_BYTES && p.total() == WatchWire.TALK_MAX_BYTES && p.rest() == null);
    }

    private static void door() {
        WatchRules.Door d = new WatchRules.Door();
        check("in", d.enter("a"));
        check("one from each", !d.enter("a"));
        check("three", d.enter("b") && d.enter("c") && !d.enter("d"));
        d.leave("a");
        check("room again", d.enter("d") && !d.enter("a"));
    }

    private static void outbox() throws Exception {
        long[] now = {1000};
        WatchRules.Outbox.What none = WatchRules.Outbox.What.NONE, state = WatchRules.Outbox.What.STATE, chat = WatchRules.Outbox.What.CHAT,
                say = WatchRules.Outbox.What.ANSWER, heard = WatchRules.Outbox.What.HEARD, closed = WatchRules.Outbox.What.CLOSED;
        WatchRules.Outbox o = new WatchRules.Outbox(() -> now[0]);
        check("nothing", o.take(0).what == none);
        o.changed(true, true, false);
        check("not yet", o.take(0).what == none);
        now[0] += 200;
        o.changed(true, false, false); // (a second change doesn't put the first one off)
        now[0] += 100;
        o.answer("a");
        o.answer("b");
        o.heard("one");
        o.heard("one two");
        WatchRules.Outbox.Item i = o.take(0);
        check("answers first", i.what == say && "a".equals(i.body) && "b".equals(o.take(0).body));
        i = o.take(0);
        check("then the newest words", i.what == heard && "one two".equals(i.body));
        check("then the state and the chat, once", o.take(0).what == state && o.take(0).what == chat && o.take(0).what == none);
        o.changed(true, false, true);
        check("at once", o.take(0).what == state);
        o.heard("late");
        o.heard(null);
        check("words that are over", o.take(0).what == none);
        for (int n = 0; n < WatchRules.Outbox.MOST; n++) check("room for " + n, o.answer(n));
        check("no more", !o.answer("x"));
        o.changed(true, true, true);
        o.last("bye");
        check("the last word", o.answer("after") && "bye".equals(o.take(0).body) && o.take(0).what == closed);
        o = new WatchRules.Outbox(() -> now[0]);
        o.answer("a");
        o.close();
        check("closed", o.take(0).what == closed && o.answer("b"));
        // a writer that waits wakes up for what comes
        WatchRules.Outbox w = new WatchRules.Outbox(() -> System.nanoTime() / 1_000_000);
        WatchRules.Outbox.What[] got = new WatchRules.Outbox.What[1];
        Thread t = new Thread(() -> {
            try {
                got[0] = w.take(20_000).what;
            } catch (InterruptedException ignored) {
            }
        });
        t.start();
        Thread.sleep(50);
        w.changed(true, false, false);
        t.join(5000);
        check("wakes up for a change", got[0] == state);
    }

    private static void runs() {
        WatchRules.Runs r = new WatchRules.Runs();
        check("never worked", !r.ended("a", false, 0));
        check("works", !r.ended("a", true, 1) && r.works("a") && r.working().contains("a"));
        check("still", !r.ended("a", true, 1));
        check("over", r.ended("a", false, 2) && !r.works("a"));
        check("once", !r.ended("a", false, 2));
        check("not from a watch: no notice", !r.notice("a", 2));
        r.fromWatch("a");
        check("from a watch", r.startedOnWatch("a") && r.any() && r.started().contains("a"));
        check("nobody saw it: a notice, once", r.notice("a", 2) && !r.notice("a", 2) && !r.any());
        r.fromWatch("a");
        r.seen("a", 3);
        check("seen: none", !r.notice("a", 3) && !r.startedOnWatch("a"));
        r.fromWatch("a");
        r.seen("a", 3);
        r.seen("a", 2);
        check("the next run's end wasn't seen", r.notice("a", 4));
        r.fromWatch("a");
        r.seen("a", 4);
        r.fromWatch("a");
        check("a new message starts anew", r.notice("a", 4));
        r.fromWatch("a");
        r.forget("a");
        check("stopped: none", !r.notice("a", 5));
        r.seen("b", 1);
        check("seen, but not from a watch", !r.any() && !r.notice("b", 2));
    }

    /** A run that ended while its task goes on: its team works, or it waits for a free agent. */
    private static void held() {
        WatchRules.Runs r = new WatchRules.Runs();
        r.fromWatch("a");
        r.ended("a", true, 1);
        check("the leader's turn is over", r.ended("a", false, 1));
        r.seen("a", 1);
        r.hold("a");
        check("held back", r.held("a") && r.startedOnWatch("a") && !r.works("a"));
        r.seen("a", 1);
        r.letGo("a");
        check("nothing comes any more: a notice, though its turn was seen", !r.held("a") && r.notice("a", 1) && !r.any());
        r.fromWatch("a");
        r.hold("a");
        r.letGo("a");
        r.seen("a", 1);
        check("seen after that: none", !r.notice("a", 1));
        r.fromWatch("a");
        r.hold("a");
        check("another run came after all", !r.ended("a", true, 2) && !r.held("a") && r.startedOnWatch("a"));
        check("and its end is the task's", r.ended("a", false, 2) && r.notice("a", 2));
        r.fromWatch("a");
        r.hold("a");
        r.forget("a");
        check("the user stopped the wait", !r.held("a") && !r.notice("a", 2));
        r.hold("b");
        check("one from the phone", r.held("b") && !r.startedOnWatch("b") && !r.any());
    }

    private static void words() {
        // the phone's recognizer: a pause ends it, and only the watch ends the dictation
        WatchRules.Words w = new WatchRules.Words(true);
        check("words so far", "Write to".equals(w.partial("Write to ")) && "Write to Anna".equals(w.partial("Write to Anna")));
        check("a pause: it goes on", w.heard("Write to Anna", false));
        check("nothing for a while: still", w.nothing(true, 5000, false) && "Write to Anna".equals(w.all()));
        check("both parts", "Write to Anna that".equals(w.partial("that")));
        check("the end", !w.heard("that I'm late", true) && "Write to Anna that I'm late".equals(w.all()));
        w = new WatchRules.Words(true);
        for (int i = 0; i < 50; i++) check("silence is no reason to stop " + i, w.nothing(true, 5000, false));
        check("silence to the end", !w.nothing(true, 5000, true) && w.all().isEmpty());
        w = new WatchRules.Words(true);
        w.partial("half a");
        check("an error in the middle keeps what was shown", w.nothing(false, 3000, false) && "half a".equals(w.all()));
        check("and what comes after it", w.heard("sentence", false) && "half a sentence".equals(w.all()));
        for (int i = 0; i < MicRules.FAILS; i++) check("tried again " + i, w.nothing(false, 10, false));
        check("until it is given up", !w.nothing(false, 10, false) && "half a sentence".equals(w.all()));
        w = new WatchRules.Words(true);
        for (int i = 0; i < 20; i++) check("words between the errors " + i, w.nothing(false, 10, false) && w.heard("a", false));
        // the other engines listen until they are told to end
        w = new WatchRules.Words(false);
        w.partial("all of");
        check("an end is an end", !w.heard("all of it", false) && "all of it".equals(w.all()));
        w = new WatchRules.Words(false);
        w.partial("all of");
        check("and so is an error", !w.nothing(false, 10, false) && "all of".equals(w.all()));
        check("nothing at all", new WatchRules.Words(true).partial(null).isEmpty());
        // Done was tapped while the recognizer ended on a pause: it only hears the rest when there is something in it
        w = new WatchRules.Words(true);
        float[] rest = new float[60];
        check("nothing left", !WatchRules.spoken(new float[0]) && !WatchRules.spoken(rest));
        java.util.Arrays.fill(rest, 0.1f);
        check("a room isn't a voice", !WatchRules.spoken(rest));
        for (int i = 20; i < 24; i++) rest[i] = 0.9f;
        check("nor is a click", !WatchRules.spoken(rest));
        for (int i = 20; i < 40; i++) rest[i] = 0.4f;
        check("a word is", WatchRules.spoken(rest));
        check("so it goes on after Done", w.heard("Write to Anna", !WatchRules.spoken(rest)) && !w.heard("that I'm late", !WatchRules.spoken(new float[3])));
        check("and has all of it", "Write to Anna that I'm late".equals(w.all()));
    }

    public static void main(String[] a) throws Exception {
        cards();
        approve();
        answers();
        changes();
        sent();
        clip();
        pieces();
        door();
        outbox();
        runs();
        held();
        words();
        System.out.println("watch rules: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
