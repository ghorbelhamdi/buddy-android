package app.buddy.assistant;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongPredicate;

/**
 * What Buddy Code waits for from the app that lends the phone's screen: a connection (a line) that opens, and the
 * answers to its calls. Messages come on threads that may not wait, and are put here; the thread that wants one waits
 * here. An answer reaches the one call with its id, once, and only on the line that call belongs to. When a line is over
 * every call on it ends at once: one that was sent may have been carried out, one that never went out was not.
 *
 * Whoever makes a call and sends it holds one lock around both: the other app takes only ids that rise.
 *
 * Plain Java with nothing of Android in it, so tools/call-table-test.sh runs it on a computer. B: a message's bytes,
 * which may be memory that has to be closed when nobody reads it.
 */
final class CallTable<B extends Closeable> {
    /** How a call ended without an answer. */
    enum End {
        /** It went out, and then the line was over: the step may have been carried out. */
        NO_ANSWER,
        /** It never went out: nothing was done for it. */
        NOT_SENT,
        /** Whoever made it doesn't want it any more. */
        GIVEN_UP
    }

    static final class Message<B> {
        /** One of McpProtocol's codes to the ear: ANSWER, or RISK, after which the call goes on. */
        final int code;
        final B body;

        private Message(int code, B body) {
            this.code = code;
            this.body = body;
        }
    }

    /** One connection, from the moment it is asked for. */
    static final class Line {
        // guarded by the table
        private boolean open, over;

        private Line() {
        }
    }

    /** One call under way. */
    final class Call {
        final long id;
        final Line line;
        // guarded by the table
        private final ArrayDeque<Message<B>> came = new ArrayDeque<>();
        private End end;

        private Call(long id, Line line) {
            this.id = id;
            this.line = line;
        }

        /**
         * The next message for this call; waits for at most ms. Null when none came: see end(), which is null while the
         * call is still under way. Whoever gets a message closes its body.
         */
        Message<B> next(long ms) throws InterruptedException {
            synchronized (CallTable.this) {
                long until = clock.now() + ms;
                while (came.isEmpty() && end == null) {
                    long left = until - clock.now();
                    if (left <= 0) return null;
                    clock.await(CallTable.this, left);
                }
                return came.poll();
            }
        }

        End end() {
            synchronized (CallTable.this) {
                return end;
            }
        }

        /** Its answer is here, also while nobody has read it yet, or it ended without one. */
        boolean over() {
            synchronized (CallTable.this) {
                return end != null || calls.get(id) != this;
            }
        }

        /** Nobody wants the answer any more: one that still comes is refused. */
        void giveUp() {
            synchronized (CallTable.this) {
                finish(this, End.GIVEN_UP);
            }
        }
    }

    private final RunControl.Clock clock;
    // guarded by this
    private final Map<Long, Call> calls = new HashMap<>();
    /** Never starts again while the app's process lives, so an answer that is late can't meet another call. */
    private long lastId;

    CallTable(RunControl.Clock clock) {
        this.clock = clock;
    }

    // ------------------------------------------------------------------ lines

    Line line() {
        return new Line();
    }

    /** The other app has said WELCOME on it. */
    synchronized void opened(Line line) {
        line.open = true;
        notifyAll();
    }

    /** Waits until the other app has said WELCOME, for at most ms. False: not in this time, or the line was over before. */
    synchronized boolean awaitOpen(Line line, long ms) throws InterruptedException {
        long until = clock.now() + ms;
        while (!line.open && !line.over) {
            long left = until - clock.now();
            if (left <= 0) return false;
            clock.await(this, left);
        }
        return line.open;
    }

    /** The line is over. notSent: could the call with this id still be taken back, so that it never goes out? */
    synchronized void over(Line line, LongPredicate notSent) {
        line.over = true;
        List<Call> its = new ArrayList<>();
        for (Call c : calls.values()) if (c.line == line) its.add(c);
        for (Call c : its) finish(c, notSent.test(c.id) ? End.NOT_SENT : End.NO_ANSWER);
        notifyAll();
    }

    // ------------------------------------------------------------------ calls

    /** A new call on this line, to be sent now. Null when 16 are under way already, or the line is over: send nothing. */
    synchronized Call call(Line line) {
        return calls.size() >= McpProtocol.MAX_CALLS ? null : extra(line);
    }

    /** One that has no thread in the other app, so the limit isn't about it. Null: the line is over. */
    synchronized Call extra(Line line) {
        if (line.over) return null;
        Call c = new Call(++lastId, line);
        calls.put(c.id, c);
        return c;
    }

    /** A message for a call came on this line. False: no such call waits there, and the sender closes the body. */
    synchronized boolean came(Line line, int code, long id, B body) {
        Call c = calls.get(id);
        if (c == null || c.line != line) return false;
        c.came.add(new Message<>(code, body));
        if (code == McpProtocol.ANSWER) calls.remove(id); // (nothing more comes for it)
        notifyAll();
        return true;
    }

    /** This call never went out, as the other app died first (McpOutbox says so). */
    synchronized void notSent(long id) {
        Call c = calls.get(id);
        if (c != null) finish(c, End.NOT_SENT);
    }

    /** Are there calls under way on this line? */
    synchronized boolean busy(Line line) {
        for (Call c : calls.values()) if (c.line == line) return true;
        return false;
    }

    /** Ends a call (under the lock). What came for it and wasn't read goes; an answer that is there already counts. */
    private void finish(Call c, End end) {
        if (c.end != null) return;
        boolean answered = calls.remove(c.id) == null;
        if (answered && end != End.GIVEN_UP) return;
        c.end = end;
        for (Message<B> m : c.came) close(m.body);
        c.came.clear();
        notifyAll();
    }

    private static void close(Closeable body) {
        try {
            body.close();
        } catch (IOException ignored) {
        }
    }
}
