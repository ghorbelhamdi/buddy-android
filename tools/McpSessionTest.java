package app.buddy.assistant;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Buddy Code's connection as Buddy MCP keeps it (McpSession), and the outbox both ends send through (McpOutbox). */
public final class McpSessionTest {
    private static int checks, failed;

    private static void check(String what, Object got, Object want) {
        checks++;
        if (String.valueOf(want).equals(String.valueOf(got))) return;
        failed++;
        System.out.println("FAIL " + what + ": " + got + ", not " + want);
    }

    /** Time that moves only when the test says, running the work that falls due on the way. */
    private static final class FakeClock implements RunControl.Clock {
        long now = 1_000_000;
        private final List<Object[]> due = new ArrayList<>(); // {Runnable, Long when}

        @Override
        public long now() {
            return now;
        }

        @Override
        public void later(Runnable r, long ms) {
            due.add(new Object[]{r, now + ms});
        }

        @Override
        public void cancel(Runnable r) {
            due.removeIf(d -> d[0] == r);
        }

        void advance(long ms) {
            long end = now + ms;
            while (true) {
                Object[] next = null;
                for (Object[] d : due) if ((Long) d[1] <= end && (next == null || (Long) d[1] < (Long) next[1])) next = d;
                if (next == null) break;
                due.remove(next);
                now = Math.max(now, (Long) next[1]);
                ((Runnable) next[0]).run();
            }
            now = end;
        }

        @Override
        public void await(Object lock, long ms) {
            advance(ms);
        }
    }

    /** The way to the other app: takes messages, has no room, or leads to one that has died. */
    private static final class FakePipe implements McpPipe {
        final List<String> got = new ArrayList<>();
        boolean full, dead;
        int tries;

        @Override
        public void send(int code, long id, byte[] bytes) throws IOException {
            tries++;
            if (full || dead) throw new IOException("not delivered");
            got.add(code + "/" + id + "/" + new String(bytes, StandardCharsets.UTF_8));
        }

        @Override
        public boolean alive() {
            return !dead;
        }

        /** What came since the last time. */
        String take() {
            String all = String.join(" ", got);
            got.clear();
            return all;
        }
    }

    private static final class Around implements McpSession.Around {
        int released, quiet;

        @Override
        public void released() {
            released++;
        }

        @Override
        public void quiet() {
            quiet++;
        }
    }

    private static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static String ended(String why) {
        return "4/0/{\"event\":\"ended\",\"why\":\"" + why + "\"}";
    }

    /** A Buddy MCP with a session in it. */
    private static final class Mcp {
        final FakeClock clock = new FakeClock();
        final Around around = new Around();
        final McpSession session = new McpSession(clock, () -> clock.now, around);
        FakePipe ear;
        int ends;
        McpSession.Line line;

        Mcp() {
            hello();
            check("WELCOME comes first", ear.take(), "1/0/hi");
        }

        McpSession.Line hello() {
            ear = new FakePipe();
            line = session.line(new McpOutbox(ear, clock, null), () -> ends++);
            line.start(() -> b("hi"));
            return line;
        }

        McpSession.Call ask(long id, String run, String key) {
            if (!line.heard(true)) return null;
            McpSession.Call c = line.ask(id);
            if (c != null) c.by(run, key);
            return c;
        }

        McpSession.Call ask(long id) {
            return ask(id, "run", null);
        }
    }

    public static void main(String[] a) {
        calls();
        stop();
        stopThenNewMessage();
        cards();
        cardAndStep();
        ends();
        silence();
        quiet();
        atWork();
        control();
        crossing();
        stoppedForGood();
        parked();
        releases();
        outbox();
        System.out.println("mcp session: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static void calls() {
        Mcp m = new Mcp();
        McpSession.Call one = m.ask(5);
        check("a call is under way", one != null && !one.gone(), true);
        check("its id again", m.ask(5) == null, true);
        check("a lower id", m.ask(4) == null, true);
        one.answer(b("yes"));
        one.answer(b("twice"));
        check("an answer goes out once", m.ear.take(), "2/5/yes");
        check("an answered id again", m.ask(5) == null, true);
        one.finished();

        McpSession.Call two = m.ask(6);
        m.line.heard(true);
        m.line.cancel(6);
        check("a cancelled call is hung up", two.gone(), true);
        two.answer(b("late"));
        check("and its answer isn't sent", m.ear.take(), "");
        m.line.cancel(6);
        m.line.cancel(77);
        check("a cancel for nothing", m.around.released, 0);

        List<McpSession.Call> all = new ArrayList<>();
        for (int i = 0; i < 15; i++) all.add(m.ask(10 + i)); // (the cancelled one's thread still runs)
        boolean refused = false;
        for (McpSession.Call c : all) refused |= c.tooMany;
        check("16 at once", refused, false);
        McpSession.Call more = m.ask(30);
        check("the 17th", more.tooMany, true);
        more.answer(b("wait"));
        more.finished();
        check("is told so", m.ear.take(), "2/30/wait");
        check("and doesn't make room", m.ask(31).tooMany, true);
        two.finished();
        two.finished();
        check("a finished thread does", m.ask(32).tooMany, false);
        check("for one", m.ask(33).tooMany, true);
        m.hello();
        check("threads of the last session still count", m.ask(1).tooMany, true);
    }

    private static void stop() {
        Mcp m = new Mcp();
        McpSession.Call a = m.ask(1, "a", null), other = m.ask(2, "b", null), key = m.ask(3, null, "k");
        m.session.stop("a", null);
        check("a stopped run", m.session.stopped("a", null), McpSession.STOPPED);
        check("another goes on", m.session.stopped("b", null), null);
        check("neither is hung up: both get an answer", a.gone() || other.gone(), false);
        m.session.stop(null, "k");
        check("a stopped session outside Buddy", m.session.stopped(null, "k"), McpSession.STOPPED);
        check("not the others", m.session.stopped("b", "l"), null);
        m.clock.advance(5_000);
        m.line.heard(true);
        m.clock.advance(5_000);
        m.line.heard(true);
        for (int i = 0; i < 10; i++) {
            m.clock.advance(5_000);
            m.line.heard(true);
        }
        check("which may go on after a minute", m.session.stopped(null, "k"), null);
        check("the run never", m.session.stopped("a", null), McpSession.STOPPED);
        check("nothing ended", m.around.released, 0);

        m.line.bye();
        m.hello();
        check("a stopped run in the next session", m.session.stopped("a", null), McpSession.STOPPED);
        check("a run that wasn't", m.session.stopped("b", null), null);
        m.session.stop(null, null);
        check("Stop for all covers a run of the last session", m.session.stopped("b", null), McpSession.STOPPED);
        check("a new run isn't covered", m.session.stopped("c", null), null);

        m.line.heard(true);
        McpSession.Call fresh = m.line.ask(1); // (nobody has read yet whose it is)
        m.session.stop(null, null);
        check("Stop right after a call reaches it", fresh.gone(), true);
        fresh.by("d", "k2");
        check("and its run", m.session.stopped("d", null), McpSession.STOPPED);
        check("and its session", m.session.stopped(null, "k2"), McpSession.STOPPED);
        m.ear.take();
        fresh.answer(b("stopped"));
        check("it still gets its answer", m.ear.take(), "2/1/stopped");
    }

    /** Buddy Code's Stop for all, then a new message, while the main thread is held up; and Stop in Buddy MCP itself. */
    private static void stopThenNewMessage() {
        Mcp m = new Mcp();
        RunControl.setClock(m.clock);
        RunControl.Listener host = new RunControl.Listener() {
            @Override
            public void stopped() {
                m.session.stoppedHere();
            }
        };
        RunControl.addListener(host);
        McpSession.Call old = m.ask(1, "old", "k");
        m.line.heard(true);
        m.session.stop(null, null); // the TELL stop, on its binder thread
        check("a Stop for all reaches a call at once", old.gone(), true);
        m.line.heard(true); // the TELL allow
        m.line.heard(true);
        McpSession.Call fresh = m.line.ask(2);
        m.session.stopTold(); // now the main thread gets to both
        check("tools are refused after it", RunControl.revoked() != null, true);
        RunControl.allow();
        fresh.by("new", "k2");
        check("a call after the allow goes on", fresh.gone() + " " + RunControl.revoked(), "false null");
        check("and its run", m.session.stopped("new", "k2"), null);
        check("the old run doesn't", m.session.stopped("old", null), McpSession.STOPPED);

        RunControl.stop(); // on the chip
        check("a Stop in Buddy MCP reaches it", fresh.gone(), true);
        check("and its run for good", m.session.stopped("new", null), McpSession.STOPPED);
        RunControl.allow();
        RunControl.removeListener(host);
    }

    private static void cards() {
        Mcp m = new Mcp();
        McpSession.Call before = m.ask(1);
        check("no card", m.session.cardOpen(), false);
        m.line.heard(true);
        m.line.cardsOpen(2, b("ok"));
        check("cards-open is answered at once", m.ear.take(), "2/2/ok");
        check("a card holds what acts, asked before it", m.session.cardOpen() && !before.gone(), true);
        McpSession.Call after = m.ask(3);
        check("and after it", m.session.cardOpen() && !after.gone(), true);
        m.line.cardsOpen(2, b("again"));
        check("its id again", m.ear.take(), "");
        m.line.heard(true);
        m.line.cardsClosed();
        check("cards-closed lets them go on", m.session.cardOpen() || before.gone() || after.gone(), false);
        m.line.cardsOpen(4, b("ok"));
        m.line.bye();
        check("the end of the session clears it", m.session.cardOpen(), false);
        m.hello();
        check("the next one starts without", m.session.cardOpen(), false);
    }

    /** What a call's next touch does, as Buddy MCP asks right before it (ScreenTools.touching). */
    private static String touch(Mcp m, McpSession.Call c) {
        return c.gone() ? "gone" : m.session.cardOpen() ? "refused" : "acts";
    }

    private static void cardAndStep() {
        Mcp m = new Mcp();
        McpSession.Call c = m.ask(1);
        check("a step before the card", touch(m, c), "acts");
        m.line.heard(true);
        m.line.cardsOpen(2, b("ok"));
        check("a call sent before cards-open is refused at its next step", touch(m, c), "refused");

        RiskHold hold = new RiskHold(m.clock);
        hold.park("r", c.asker());
        List<String> did = new ArrayList<>();
        m.clock.later(() -> {
            m.line.heard(true);
            did.add(touch(m, c));
            m.line.cardsClosed();
            m.line.heard(true);
            check("the VERDICT after cards-closed", hold.answer("r", m.line.call(1).asker(), true, "user"), true);
        }, 1000);
        try {
            if (hold.await("r", () -> c.gone() ? "gone" : null).go) did.add(touch(m, c));
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
        check("lets that step act", did, "[refused, acts]");

        m.line.bye();
        m.hello();
        m.line.heard(true);
        m.line.cardsOpen(3, b("ok"));
        McpSession.Call next = m.ask(4);
        check("a session that begins with cards-open refuses what acts after it", touch(m, next), "refused");
        m.line.heard(true);
        m.line.cardsClosed();
        check("until the card is gone", touch(m, next), "acts");
        check("a call of the last session has nobody to answer for", m.line.call(1), null);
    }

    private static void ends() {
        Mcp m = new Mcp();
        McpSession.Call c = m.ask(1);
        FakePipe first = m.ear;
        McpSession.Line old = m.line;
        m.hello();
        check("a second HELLO ends the first session", first.take(), ended("replaced"));
        check("whose calls are hung up", c.gone(), true);
        c.answer(b("late"));
        check("without an answer", first.take(), "");
        check("released once", m.around.released, 1);
        check("a message on the old line", old.heard(true), false);
        check("is told again", first.take(), ended("replaced"));
        check("and asks nothing", old.ask(9) == null, true);
        old.cardsOpen(10, b("ok"));
        check("not even about cards", first.take() + m.session.cardOpen(), "false");
        old.died();
        old.bye();
        check("the old one's death is nothing new", m.around.released + " " + m.ask(1).gone(), "1 false");
        check("the new session heard of none of it", m.ear.take(), "1/0/hi");

        c = m.ask(2);
        check("the end of the pairing, seen at the next message", m.line.heard(false), false);
        check("ends it", m.ear.take() + " " + c.gone() + " " + m.around.released, ended("not-paired") + " true 2");
        check("again", m.line.heard(false), false);
        check("said again", m.ear.take() + " " + m.around.released, ended("not-paired") + " 2");
        check("also once it is allowed again", m.line.heard(true) + " " + m.ear.take(), "false " + ended("not-paired"));

        m.hello();
        c = m.ask(1);
        m.session.unpaired();
        check("unpaired by a word of either app", m.ear.take() + " " + c.gone() + " " + m.around.released, "1/0/hi " + ended("not-paired") + " true 3");
        m.session.unpaired();
        check("and once more, without a session", m.ear.take() + " " + m.around.released, " 3");
        m.session.tell(b("on"));
        check("an event without a session goes nowhere", m.ear.take(), "");

        m.hello();
        c = m.ask(1);
        m.session.tell(b("on"));
        m.line.bye();
        check("BYE", c.gone() + " " + m.around.released + " " + m.ear.take(), "true 4 1/0/hi 4/0/on");
        m.hello();
        c = m.ask(1);
        m.ear.dead = true;
        m.line.died();
        check("a death", c.gone() + " " + m.around.released, "true 5");

        for (int order = 0; order < 6; order++) {
            Mcp n = new Mcp();
            n.ask(1);
            Runnable[] three = {n.line::bye, n.line::died, () -> n.clock.advance(11_000)};
            int x = order / 2, y = (x + 1 + order % 2) % 3, z = 3 - x - y;
            three[x].run();
            check("each releases, order " + order, n.around.released, 1);
            three[y].run();
            three[z].run();
            check("all three release once, order " + order, n.around.released + " " + n.ends, "1 1");
        }

        Mcp n = new Mcp();
        FakePipe gone = new FakePipe();
        McpSession.Line dead = n.session.line(new McpOutbox(gone, n.clock, null), () -> { });
        dead.died();
        dead.start(() -> b("hi"));
        check("an app that died before its session began has none", gone.take() + n.line.heard(true), "true");
    }

    private static void silence() {
        Mcp m = new Mcp();
        McpSession.Call c = m.ask(1);
        for (int i = 0; i < 60; i++) {
            m.clock.advance(2_000);
            m.line.heard(true); // "here"
        }
        check("a call with a here every 2 s goes on", c.gone() + " " + m.around.released, "false 0");
        m.clock.advance(9_900);
        check("not yet 10 s", c.gone(), false);
        m.ear.take();
        m.clock.now += 100; // (before the look of that second)
        check("10 s without a word: the next step doesn't happen", c.gone(), true);
        check("Buddy Code is told", m.ear.take() + " " + m.around.released, ended("silent") + " 1");
        c.answer(b("late"));
        check("nothing after ended", m.ear.take(), "");

        m = new Mcp();
        c = m.ask(1);
        m.clock.advance(10_000);
        check("the look each second finds it too", m.around.released + " " + m.ear.take(), "1 " + ended("silent"));

        m = new Mcp();
        m.ask(1);
        m.clock.now += 10_000;
        check("a word that comes too late", m.line.heard(true) + " " + m.ear.take() + " " + m.around.released,
                "false " + ended("silent") + " 1");

        m = new Mcp();
        m.ask(1).answer(b("ok"));
        m.clock.advance(60_000);
        check("without a call silence is fine", m.around.released + " " + m.line.heard(true), "0 true");
        m.ask(2);
        m.line.cancel(2);
        m.clock.advance(60_000);
        check("also after a cancel", m.around.released, 0);
        c = m.ask(3);
        check("a call after a long silence", c.gone(), false);
    }

    private static void quiet() {
        Mcp m = new Mcp();
        m.clock.advance(599_000);
        check("not yet", m.around.quiet, 0);
        m.clock.advance(1_000);
        check("10 minutes without a message", m.around.quiet + " " + m.around.released, "1 0");
        m.clock.advance(3_600_000);
        check("once", m.around.quiet, 1);
        m.line.heard(true);
        m.line.cardsOpen(1, b("ok"));
        m.clock.advance(600_000);
        check("again after a word", m.around.quiet, 2);
        check("a card stays", m.session.cardOpen(), true);
        check("the session too", m.line.heard(true), true);

        McpSession.Call c = m.ask(2);
        for (int i = 0; i < 200; i++) {
            m.clock.advance(4_000);
            m.line.heard(true);
        }
        check("not while a call runs", m.around.quiet + " " + c.gone(), "2 false");
        c.answer(b("ok"));
        m.clock.advance(599_000);
        check("nor soon after it", m.around.quiet, 2);
        m.clock.advance(1_000);
        check("but 10 minutes later", m.around.quiet, 3);
        m.line.bye();
        m.clock.advance(3_600_000);
        check("not after the end", m.around.quiet + " " + m.around.released, "3 1");
    }

    // ------------------------------------------------------------------ who is at work, pause and Stop

    /** A Buddy MCP with McpControl around RunControl, and what its screen layer holds for the runs. */
    private static final class Phone implements RunControl.Listener {
        final Mcp m = new Mcp();
        boolean test, wanted = true;
        final McpControl control = new McpControl(m.session, m.clock, note -> note == 1 ? McpProtocol.WHY_TOUCH : McpProtocol.WHY_USER, () -> test,
                () -> wanted);
        int pauses, ends;

        Phone() {
            RunControl.setClock(m.clock);
            RunControl.allow();
            RunControl.addListener(control);
            RunControl.addListener(this);
        }

        void end() {
            RunControl.endPause();
            RunControl.allow();
            RunControl.removeListener(control);
            RunControl.removeListener(this);
        }

        @Override
        public void paused(boolean browser, int note, int toast) {
            pauses++;
        }

        @Override
        public void pauseEnded() {
            ends++;
        }

        /** A step of this run goes ahead. */
        McpSession.Call step(long id, String run) {
            McpSession.Call c = m.ask(id, run, null);
            m.session.works("chat", run, null, false);
            return c;
        }

        /** What Buddy Code has heard since the last time. */
        String heard() {
            m.clock.advance(0);
            return m.ear.take().replace("\"", "").replace("4/0/", "");
        }
    }

    private static void atWork() {
        Mcp m = new Mcp();
        check("nobody", m.session.atWork() + " " + m.session.awake() + " " + m.session.lastByRun(), "false false false");
        m.session.works("c", "a", null, false);
        m.session.works("d", "b", null, true);
        check("two runs, one of a chat that keeps the screen on", m.session.atWork() + " " + m.session.awake(), "true true");
        m.session.stop("b", null);
        check("which is stopped", m.session.atWork() + " " + m.session.awake(), "true false");
        m.session.works("d", "b", null, true);
        check("a late step of it doesn't count", m.session.awake(), false);
        m.session.leftScreen();
        check("they ended, or moved on", m.session.atWork() + " " + m.session.lastByRun(), "false true");
        m.session.works(null, "", "outside", false);
        check("a session outside Buddy counts by its steps alone", m.session.atWork() + " " + m.session.lastByRun(), "false false");
        m.session.works("c", "e", null, true);
        m.session.stop(null, null);
        check("Stop for all", m.session.atWork(), false);
        m.session.works("c", "f", null, true);
        m.clock.advance(600_000);
        check("10 quiet minutes", m.around.quiet + " " + m.session.awake(), "1 false");
        m.session.works("c", "f", null, true);
        m.line.bye();
        check("the end of the session", m.session.atWork() + " " + m.session.lastByRun(), "false false");
        m.session.works("c", "f", null, true);
        check("a step that was on its way then", m.session.atWork(), false);
    }

    private static void control() {
        Phone p = new Phone();
        RunControl.pausePhone(1, 1);
        check("a pause nobody of Buddy Code's is in", p.heard(), "");
        RunControl.resume();
        check("nor its end", p.heard(), "");
        p.step(1, "a");
        RunControl.pausePhone(1, 1);
        check("a touch", p.heard(), "{event:paused,why:touch,pause:2,chat:chat,run:a}");
        RunControl.resume();
        check("Continue", p.heard(), "{event:resumed,pause:2,chat:chat,run:a}");
        RunControl.pausePhone(2, 2);
        p.heard();
        RunControl.endPause();
        check("nothing left to hold", p.heard(), "{event:resumed,why:over,pause:3,chat:chat,run:a}");
        RunControl.pausePhone(1, 1);
        p.heard();
        p.m.line.cancel(1);
        p.m.clock.advance(RunControl.PAUSE_MAX_MS);
        check("run out: one word, not two", p.heard(), "{event:pause_expired,pause:4,chat:chat,run:a}");
        check("and it stopped", RunControl.revoked() != null && p.m.session.stopped("a", null) != null, true);
        RunControl.allow();
        p.step(2, "b");
        RunControl.pausePhone(1, 1);
        p.heard();
        RunControl.stop();
        check("Stop, in a pause too", p.heard(), "{event:stopped,chat:chat,run:b}");
        RunControl.allow();
        p.m.session.works(null, null, "outside-\"pc", false);
        RunControl.stop();
        check("of a session outside Buddy", p.m.ear.take(), "4/0/{\"event\":\"stopped\",\"key\":\"outside-\\\"pc\"}");
        RunControl.allow();
        p.test = true;
        RunControl.pausePhone(1, 1);
        RunControl.resume();
        RunControl.stop();
        check("Buddy MCP's own test is no business of Buddy Code's", p.heard(), "");
        RunControl.allow();
        p.step(3, "c");
        RunControl.stop();
        check("but the Stop is, when one of its chats is at work beside it", p.heard(), "{event:stopped,chat:chat,run:c}");
        p.end();

        // what Buddy Code asked for isn't told to it
        p = new Phone();
        p.step(1, "a");
        String[] ops = {McpProtocol.TELL_RESUME, McpProtocol.TELL_STOP, McpProtocol.TELL_STOP_PAUSED, McpProtocol.TELL_RUNS_ENDED, McpProtocol.TELL_MOVED_ON};
        for (int i = 0; i < ops.length; i++) {
            RunControl.pausePhone(1, 1);
            p.heard();
            p.control.told(ops[i], i + 1, RunControl::resume);
            check(ops[i] + " ends the pause", RunControl.paused(), false);
            check("and isn't sent back", p.heard(), "");
            check("does it refuse tools", RunControl.revoked() != null, i == 1 || i == 2);
            p.control.told(McpProtocol.TELL_ALLOW, 0, null);
            check("allow", RunControl.revoked() + p.heard(), "null");
        }
        check("no more is at work", p.m.session.atWork(), false);
        p.end();

        for (String op : new String[]{McpProtocol.TELL_RUNS_ENDED, McpProtocol.TELL_MOVED_ON}) {
            Phone q = new Phone();
            q.step(1, "a");
            q.m.line.cancel(1); // (its silence isn't what this is about)
            RunControl.pausePhone(1, 1);
            q.heard();
            q.m.clock.later(() -> q.control.told(op, 1, null), 1000); // (while the call below waits)
            String held;
            try {
                held = RunControl.awaitResume("tap", true);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            check(op + " leaves a pause that a call waits in", RunControl.paused() + " " + held.startsWith("PAUSED"), "true true");
            check("and Buddy Code hears that it goes on, for no chat", q.m.ear.take().replace("\"", ""), "4/0/{event:paused,why:touch,pause:1}");
            RunControl.resume();
            check("and of its end", q.heard(), "{event:resumed,pause:1,chat:chat,run:a}");
            q.end();

            Phone gone = new Phone();
            gone.step(1, "a");
            gone.m.line.cancel(1);
            gone.wanted = false; // (the call was taken back, though its thread still waits)
            RunControl.pausePhone(1, 1);
            gone.heard();
            gone.m.clock.later(() -> gone.control.told(op, 1, null), 1000);
            try {
                RunControl.awaitResume("tap", true);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            check(op + " ends a pause that only a taken-back call waits in", RunControl.paused() + gone.m.ear.take(), "false");
            gone.end();
        }
    }

    /** The two apps' words cross: only the pause that is meant ends, and in the end both agree. */
    private static void crossing() {
        Phone p = new Phone();
        p.step(1, "a");
        RunControl.pausePhone(1, 1);
        p.heard();
        p.control.told(McpProtocol.TELL_RESUME, 9, RunControl::resume);
        p.control.told(McpProtocol.TELL_STOP_PAUSED, 9, null);
        check("another pause's end", RunControl.paused() + p.heard(), "true");
        p.control.told(McpProtocol.TELL_RUNS_ENDED, 0, null);
        check("the runs ended before Buddy Code had heard of the pause: it hears that it is over", p.heard(),
                "{event:resumed,why:over,pause:1,chat:chat,run:a}");
        p.step(2, "b");
        RunControl.pausePhone(1, 1);
        p.heard();
        p.control.told(McpProtocol.TELL_STOP, 0, null);
        check("so with its Stop", p.heard(), "{event:resumed,why:over,pause:2,chat:chat,run:b}");
        RunControl.allow();
        p.step(3, "c");
        RunControl.pausePhone(1, 1);
        p.heard();
        Runnable[] later = new Runnable[1];
        p.control.told(McpProtocol.TELL_RESUME, 3, () -> later[0] = RunControl::resume); // (the shade closes first)
        RunControl.stop();
        check("Stop while Continue waits for the shade", p.heard(), "{event:stopped,chat:chat,run:c}");
        p.end();
    }

    /** Stop in Buddy MCP counts without any answer of Buddy Code's. */
    private static void stoppedForGood() {
        Phone p = new Phone();
        McpSession.Call c = p.step(1, "a");
        p.m.ear.full = true; // (Buddy Code hears nothing)
        RunControl.stop();
        check("the step ends", c.gone(), true);
        for (int i = 0; i < 35; i++) {
            p.m.clock.advance(2_000);
            p.m.line.heard(true);
        }
        check("after 60 s other tools may act", RunControl.revoked(), null);
        check("not the run's", p.m.session.stopped("a", null), McpSession.STOPPED);
        p.control.told(McpProtocol.TELL_ALLOW, 0, null);
        check("nor after an allow", p.m.session.stopped("a", null), McpSession.STOPPED);
        p.m.line.died();
        p.m.hello();
        check("nor in the next session", p.m.session.stopped("a", null), McpSession.STOPPED);
        McpSession.Call next = p.step(1, "b");
        check("a new run's tag is accepted", next.gone() + " " + p.m.session.stopped("b", null), "false null");
        p.end();
    }

    /** What a step waiting for a yes hears. */
    private static RiskHold.Answer await(Mcp m, RiskHold hold, String risk, McpSession.Call c, String run) {
        try {
            return hold.await(risk, () -> m.session.stopped(run, null) != null ? "stopped" : c.gone() ? "gone" : null);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void parked() {
        Mcp m = new Mcp();
        RiskHold hold = new RiskHold(m.clock);
        McpSession.Call a = m.ask(1, "a", null), b = m.ask(2, "b", null);
        hold.park("ra", a.asker());
        hold.park("rb", b.asker());
        m.line.heard(true);
        m.session.stop("a", null);
        RiskHold.Answer said = await(m, hold, "ra", a, "a");
        a.answer(b("stopped"));
        check("the stopped run's step", said.go + " " + said.said, "false stopped");
        m.clock.later(() -> {
            m.line.heard(true);
            check("a yes for the other run's", hold.answer("rb", m.line.call(2).asker(), true, "user"), true);
        }, 3000);
        check("which still waited", await(m, hold, "rb", b, "b").go, true);

        // a card can wait for longer than the 10 minutes after which a quiet session lets go of the screen
        hold.park("rc", b.asker());
        for (int i = 0; i < 400; i++) {
            m.clock.advance(2_000);
            m.line.heard(true);
        }
        check("no quiet release while a risk waits", m.around.quiet, 0);
        b.answer(b("ok"));
        m.line.heard(true);
        m.line.cardsOpen(3, b("ok"));
        m.clock.advance(600_000);
        check("a quiet release leaves the card", m.around.quiet + " " + m.session.cardOpen(), "1 true");
    }

    /** Whatever ends the session lets go of all there is, once. */
    private static void releases() {
        String[] how = {"its process died", "BYE", "unpaired"};
        for (int i = 0; i < how.length; i++) {
            Phone p = new Phone();
            Mcp m = p.m;
            RiskHold hold = new RiskHold(m.clock);
            McpSession.Call c = m.ask(1, "a", null);
            check(how[i] + ": its step goes ahead", c.works("chat", "a", null, true) + " " + m.session.used(), "true true");
            hold.park("r", c.asker());
            m.line.heard(true);
            m.line.cardsOpen(2, b("ok"));
            RunControl.pausePhone(1, 1);
            Runnable[] ends = {m.line::died, m.line::bye, m.session::unpaired};
            ends[i].run();
            check(how[i] + ": the chip, the watcher, keep-awake and the outlines hear of it", m.around.released, 1);
            check(how[i] + ": nobody is at work", m.session.atWork() + " " + m.session.awake(), "false false");
            check(how[i] + ": the chip isn't kept for a call whose thread is still under way", m.session.used(), false);
            check(how[i] + ": nor put up again by it", c.works("chat", "a", null, true) + " " + m.session.used(), "false false");
            check(how[i] + ": cards-open", m.session.cardOpen(), false);
            RiskHold.Answer a = await(m, hold, "r", c, "a");
            check(how[i] + ": the held step", a.go + " " + a.said, "false gone");
            check(how[i] + ": its hold is gone", hold.answer("r", c.asker(), true, "user"), false);
            m.clock.later(RunControl::endPause, 0); // (McpScreenHost.released, on the main thread)
            m.clock.advance(0);
            check(how[i] + ": the pause", RunControl.paused() + " " + p.ends, "false 1");
            for (Runnable again : ends) again.run();
            m.clock.advance(1_000_000);
            check(how[i] + ": once", m.around.released + " " + m.around.quiet + " " + p.ends, "1 0 1");
            p.end();
        }

        Mcp m = new Mcp();
        McpSession.Call old = m.ask(1, "a", null);
        old.works("chat", "a", null, true);
        m.clock.advance(10_000);
        check("silence in the middle of a step", m.around.released + " " + m.session.used() + " " + old.gone(), "1 false true");
        m.hello();
        McpSession.Call next = m.ask(1, "b", null);
        check("a new session that has only asked", m.session.used(), false);
        check("a late step of the old one's call isn't its own", old.works("chat", "a", null, true) + " " + m.session.used()
                + " " + m.session.atWork(), "false false false");
        check("its first step", next.works("chat", "b", null, false) + " " + m.session.used(), "true true");
        m.hello();
        next = m.ask(1, "c", null);
        next.works("chat", "c", null, false);
        check("one that replaced it and is using the screen keeps the chip", m.around.released + " " + m.session.used(), "2 true");
        m.session.stop(null, null);
        check("no step after a Stop", next.works("chat", "c", null, false), false);
    }

    private static void outbox() {
        FakeClock clock = new FakeClock();
        FakePipe pipe = new FakePipe();
        List<Long> lost = new ArrayList<>();
        McpOutbox out = new McpOutbox(pipe, clock, lost::add);
        out.send(McpProtocol.TELL, 0, b("a"));
        check("sent at once", pipe.take(), "4/0/a");
        pipe.full = true;
        out.send(McpProtocol.ASK, 1, b("b"));
        out.send(McpProtocol.TELL, 0, b("c"));
        out.send(McpProtocol.ASK, 2, b("d"));
        check("no room: send returns, and what comes after it waits", pipe.tries, 2);
        clock.advance(1_000);
        check("tried again every 100 ms, the first one only", pipe.tries, 12);
        check("nothing came", pipe.take(), "");
        pipe.full = false;
        clock.advance(100);
        check("then all of it, in its order", pipe.take(), "1/1/b 4/0/c 1/2/d");
        clock.advance(10_000);
        check("once", pipe.take(), "");
        out.send(McpProtocol.TELL, 0, b("e"));
        check("and at once again", pipe.take(), "4/0/e");

        pipe.full = true;
        out.send(McpProtocol.TELL, 0, b("1"));
        out.send(McpProtocol.ASK, 3, b("2"));
        out.send(McpProtocol.TELL, 0, b("3"));
        out.sendGo(4, b("go4"), "r", null);
        out.sendGo(5, b("go5"), "s", null);
        out.sendGo(6, b("go6"), null, "k");
        out.send(McpProtocol.VERDICT, 5, b("no5"));
        out.sendGo(7, b("go7"), "s", null);
        out.send(McpProtocol.TELL, 0, b("4"));
        check("an ASK that waits is taken back", out.takeBackAsk(3), true);
        check("only once", out.takeBackAsk(3), false);
        check("a go is taken back by its call", out.takeBackGoes(4) + " " + out.takeBackGoes(4), "true false");
        check("a go by its session's key", out.takeBackGoes(null, "k"), true);
        check("a stop for a run without one", out.takeBackGoes("r", null), false);
        check("goes by their run", out.takeBackGoes("s", null), true);
        pipe.full = false;
        clock.advance(100);
        check("what waited behind them keeps its order, and a no stays", pipe.take(), "4/0/1 4/0/3 2/5/no5 4/0/4");
        check("what has gone out can't be taken back", out.takeBackAsk(1), false);
        pipe.full = true;
        out.sendGo(8, b("go8"), "s", null);
        out.sendGo(9, b("go9"), null, "k");
        check("a stop for all takes every go", out.takeBackGoes(null, null), true);
        pipe.full = false;
        clock.advance(100);
        check("none is sent", pipe.take(), "");

        pipe.full = true;
        out.send(McpProtocol.ASK, 10, b("x"));
        out.send(McpProtocol.TELL, 0, b("y"));
        out.send(McpProtocol.ASK, 11, b("z"));
        pipe.dead = true;
        pipe.full = false;
        clock.advance(100);
        check("after the other side's death the ASKs are named as not sent", lost, Arrays.asList(10L, 11L));
        out.send(McpProtocol.ASK, 12, b("late"));
        check("also one that comes later", lost, Arrays.asList(10L, 11L, 12L));
        pipe.dead = false; // (a dead process never comes back: nothing may be sent all the same)
        out.send(McpProtocol.TELL, 0, b("late"));
        clock.advance(10_000);
        check("nothing more is sent", pipe.take() + out.alive(), "false");

        FakePipe other = new FakePipe();
        lost.clear();
        out = new McpOutbox(other, clock, lost::add);
        other.full = true;
        out.send(McpProtocol.ASK, 1, b("a"));
        out.died();
        check("the death notice does it at once", lost, Arrays.asList(1L));
        other.full = false;
        clock.advance(1_000);
        check("with nothing sent", other.take(), "");

        out = new McpOutbox(other, clock, null);
        other.full = true;
        out.send(McpProtocol.ANSWER, 1, b("a"));
        out.clear();
        out.send(McpProtocol.EVENT, 0, b("last"));
        other.full = false;
        clock.advance(100);
        check("what was cleared isn't sent", other.take(), "4/0/last");
    }
}
