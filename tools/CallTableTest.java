package app.buddy.assistant;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** What Buddy Code waits for from the app that lends the phone's screen (CallTable), behind the real McpOutbox. */
public final class CallTableTest {
    private static int checks, failed;

    private static void check(String what, Object got, Object want) {
        checks++;
        if (String.valueOf(want).equals(String.valueOf(got))) return;
        failed++;
        System.out.println("FAIL " + what + ": " + got + ", not " + want);
    }

    /** Time that moves only when the test says, or when somebody waits; it runs the work that falls due on the way. */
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

        /** Up to the next thing that happens, or the end of the wait. */
        @Override
        public void await(Object lock, long ms) {
            Object[] next = null;
            for (Object[] d : due) if ((Long) d[1] <= now + ms && (next == null || (Long) d[1] < (Long) next[1])) next = d;
            if (next == null) {
                now += ms;
                return;
            }
            due.remove(next);
            now = Math.max(now, (Long) next[1]);
            ((Runnable) next[0]).run();
        }
    }

    private static final class FakePipe implements McpPipe {
        final List<String> got = new ArrayList<>();
        boolean full, dead;

        @Override
        public void send(int code, long id, byte[] bytes) throws IOException {
            if (full || dead) throw new IOException("not delivered");
            got.add(code + "/" + id);
        }

        @Override
        public boolean alive() {
            return !dead;
        }
    }

    /** A message's bytes, which may be memory that has to be closed. */
    private static final class Body implements Closeable {
        final String text;
        boolean closed;

        Body(String text) {
            this.text = text;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private static final byte[] NONE = new byte[0];
    private static final int ANSWER = McpProtocol.ANSWER, RISK = McpProtocol.RISK;

    private static final FakeClock clock = new FakeClock();
    private static final CallTable<Body> table = new CallTable<>(clock);

    /** As McpLink's ear does: what the table refuses is closed. */
    private static Body comes(CallTable.Line line, int code, long id, String text) {
        Body b = new Body(text);
        if (!table.came(line, code, id, b)) b.close();
        return b;
    }

    private static String next(CallTable<Body>.Call c, long ms) throws InterruptedException {
        CallTable.Message<Body> m = c.next(ms);
        return m == null ? "none" : m.code + ":" + m.body.text;
    }

    public static void main(String[] args) throws Exception {
        answers();
        givenUp();
        dies();
        ended();
        earlierConnection();
        most();
        opens();
        threads();
        System.out.println("CallTable: " + (checks - failed) + " of " + checks + " checks passed");
        if (failed > 0) System.exit(1);
    }

    private static void answers() throws InterruptedException {
        CallTable.Line line = table.line();
        CallTable<Body>.Call a = table.call(line), b = table.call(line);
        check("ids rise", b.id > a.id, true);
        check("two calls are under way", table.busy(line), true);
        Body first = comes(line, ANSWER, b.id, "for b");
        check("the other call has nothing", next(a, 0), "none");
        check("and is still under way", a.end(), null);
        check("an answer reaches the call with its id", next(b, 0), "2:for b");
        check("whoever gets it closes it", first.closed, false);
        check("a second answer for the same call is refused, and closed", comes(line, ANSWER, b.id, "again").closed, true);
        check("and reaches nobody", next(b, 0), "none");
        check("an answer for an id that never was is refused", comes(line, ANSWER, b.id + 100, "?").closed, true);

        // a question on the way to the answer, then the answer, which comes while the call waits
        comes(line, RISK, a.id, "risk");
        check("a risk reaches the call", next(a, 0), "3:risk");
        clock.later(() -> comes(line, ANSWER, a.id, "done"), 300);
        long from = clock.now;
        check("the call goes on until its answer", next(a, 5000), "2:done");
        check("and has it as soon as it comes", clock.now - from, 300L);
        check("nothing is under way any more", table.busy(line), false);

        CallTable<Body>.Call c = table.call(line);
        from = clock.now;
        check("without a message the wait ends", next(c, 700), "none");
        check("when its time is up", clock.now - from, 700L);
        check("and the call is still under way", c.end(), null);
        c.giveUp();
    }

    private static void givenUp() throws InterruptedException {
        CallTable.Line line = table.line();
        CallTable<Body>.Call c = table.call(line);
        Body unread = comes(line, RISK, c.id, "risk");
        c.giveUp();
        check("a call that was given up says so", c.end(), CallTable.End.GIVEN_UP);
        check("what it didn't read is closed", unread.closed, true);
        check("an answer for it is refused, so its memory is closed", comes(line, ANSWER, c.id, "late").closed, true);
        check("and nothing is left", next(c, 0), "none");

        CallTable<Body>.Call d = table.call(line);
        Body there = comes(line, ANSWER, d.id, "just now");
        d.giveUp();
        check("an answer that came just before is closed too", there.closed, true);
        check("and not given out", next(d, 0), "none");
    }

    /** The other app dies: what went out may have been done, what still waited in the outbox was not. */
    private static void dies() throws InterruptedException {
        CallTable.Line line = table.line();
        FakePipe pipe = new FakePipe();
        McpOutbox out = new McpOutbox(pipe, clock, table::notSent);
        CallTable<Body>.Call answered = table.call(line), sent = table.call(line), waiting = table.call(line);
        out.send(McpProtocol.ASK, answered.id, NONE);
        out.send(McpProtocol.ASK, sent.id, NONE);
        comes(line, ANSWER, answered.id, "in time");
        pipe.full = true;
        out.send(McpProtocol.ASK, waiting.id, NONE);
        check("two of three went out", pipe.got.size(), 2);
        clock.later(() -> { // (while a call waits)
            pipe.dead = true;
            out.died();
            table.over(line, out::takeBackAsk);
        }, 40);
        long from = clock.now;
        check("a dead connection ends a waiting call", next(sent, 60_000), "none");
        check("at once", clock.now - from, 40L);
        check("as sent, without an answer", sent.end(), CallTable.End.NO_ANSWER);
        check("one that still waited to go out was not sent", waiting.end(), CallTable.End.NOT_SENT);
        check("an answer that had come still counts", next(answered, 0), "2:in time");
        check("no call can be made on it", table.call(line), null);
        check("an answer that is late is refused", comes(line, ANSWER, sent.id, "late").closed, true);

        // the death is first noticed by a send, before the notice of it
        CallTable.Line line2 = table.line();
        FakePipe pipe2 = new FakePipe();
        McpOutbox out2 = new McpOutbox(pipe2, clock, table::notSent);
        CallTable<Body>.Call lost = table.call(line2);
        pipe2.dead = true;
        out2.send(McpProtocol.ASK, lost.id, NONE);
        check("a call into a dead app was not sent", lost.end(), CallTable.End.NOT_SENT);
        table.over(line2, out2::takeBackAsk);
        check("and stays so", lost.end(), CallTable.End.NOT_SENT);
    }

    /** The other app lives and ends the session: an ASK that still waits never goes out. */
    private static void ended() {
        CallTable.Line line = table.line();
        FakePipe pipe = new FakePipe();
        McpOutbox out = new McpOutbox(pipe, clock, table::notSent);
        CallTable<Body>.Call sent = table.call(line), waiting = table.call(line);
        out.send(McpProtocol.ASK, sent.id, NONE);
        pipe.full = true;
        out.send(McpProtocol.ASK, waiting.id, NONE);
        table.over(line, out::takeBackAsk);
        check("ended: sent, no answer", sent.end(), CallTable.End.NO_ANSWER);
        check("ended: not sent", waiting.end(), CallTable.End.NOT_SENT);
        pipe.full = false;
        clock.await(null, 1000);
        check("it never goes out later", pipe.got, "[1/" + sent.id + "]");
    }

    private static void earlierConnection() throws InterruptedException {
        CallTable.Line old = table.line();
        CallTable<Body>.Call before = table.call(old);
        table.over(old, id -> false);
        CallTable.Line line = table.line();
        CallTable<Body>.Call now = table.call(line);
        check("ids go on over connections", now.id > before.id, true);
        check("an answer for an id of an earlier connection reaches nobody", comes(line, ANSWER, before.id, "old").closed, true);
        check("nor does one that comes on the earlier connection", comes(old, ANSWER, now.id, "old line").closed, true);
        check("the call now has nothing", next(now, 0), "none");
        CallTable.Line other = table.line();
        table.over(other, id -> true);
        check("the end of another line leaves it alone", now.end(), null);
        now.giveUp();
    }

    private static void most() {
        CallTable.Line line = table.line();
        List<CallTable<Body>.Call> all = new ArrayList<>();
        for (int i = 0; i < 16; i++) all.add(table.call(line));
        check("16 calls at once", all.contains(null), false);
        check("the 17th isn't sent", table.call(line), null);
        check("on another line neither", table.call(table.line()), null);
        comes(line, ANSWER, all.get(3).id, "done");
        CallTable<Body>.Call next = table.call(line);
        check("after an answer there is room again", next != null, true);
        table.over(line, id -> false);
        check("and after the end of the line", table.call(table.line()) != null, true);
    }

    private static void opens() throws InterruptedException {
        CallTable.Line line = table.line();
        long from = clock.now;
        check("no WELCOME in time", table.awaitOpen(line, 5000), false);
        check("after 5 s", clock.now - from, 5000L);
        clock.later(() -> table.opened(line), 200);
        from = clock.now;
        check("a WELCOME ends the wait", table.awaitOpen(line, 5000), true);
        check("as it comes", clock.now - from, 200L);
        CallTable.Line never = table.line();
        clock.later(() -> table.over(never, id -> true), 100);
        from = clock.now;
        check("so does the end of the line", table.awaitOpen(never, 5000), false);
        check("at once", clock.now - from, 100L);
    }

    /** With the time of a real clock: a thread that waits is woken from another. */
    private static void threads() throws InterruptedException {
        CallTable<Body> real = new CallTable<>(new RunControl.Clock() {
            @Override
            public long now() {
                return System.nanoTime() / 1_000_000;
            }

            @Override
            public void later(Runnable r, long ms) {
            }

            @Override
            public void cancel(Runnable r) {
            }
        });
        CallTable.Line line = real.line();
        CallTable<Body>.Call a = real.call(line), b = real.call(line);
        String[] got = new String[3];
        Thread ta = new Thread(() -> {
            try {
                got[0] = next(a, 20_000);
            } catch (InterruptedException ignored) {
            }
        }), tb = new Thread(() -> {
            try {
                got[1] = next(b, 20_000) + " " + b.end();
            } catch (InterruptedException ignored) {
            }
        }), tl = new Thread(() -> {
            try {
                got[2] = "" + real.awaitOpen(line, 20_000);
            } catch (InterruptedException ignored) {
            }
        });
        long from = System.nanoTime();
        ta.start();
        tb.start();
        tl.start();
        Thread.sleep(50);
        real.opened(line);
        real.came(line, ANSWER, a.id, new Body("x"));
        real.over(line, id -> false);
        ta.join(10_000);
        tb.join(10_000);
        tl.join(10_000);
        check("threads: the answer", got[0], "2:x");
        check("threads: the end", got[1], "none NO_ANSWER");
        check("threads: the opening", got[2], "true");
        check("threads: long before their time was up", (System.nanoTime() - from) / 1_000_000 < 5000, true);
    }
}
