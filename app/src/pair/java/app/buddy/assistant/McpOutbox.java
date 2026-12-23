package app.buddy.assistant;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.function.LongConsumer;
import java.util.function.Predicate;

/**
 * Sends through another pipe, and keeps what doesn't get through. While the other app lives, a message that couldn't be
 * sent is tried again every 100 ms, and what is sent after it waits behind it: the order stays, and send returns at once.
 * What still waits can be taken back, if nobody wants it done any more. Any thread.
 */
final class McpOutbox implements McpPipe {
    static final long AGAIN_MS = 100;

    private static final class Message {
        final int code;
        final long id;
        final byte[] bytes;
        /** A VERDICT that lets the step go ahead, and whose call it is for. */
        final boolean go;
        final String run, key;

        Message(int code, long id, byte[] bytes, boolean go, String run, String key) {
            this.code = code;
            this.id = id;
            this.bytes = bytes;
            this.go = go;
            this.run = run;
            this.key = key;
        }
    }

    private final McpPipe pipe;
    private final RunControl.Clock clock;
    /** Hears the id of each ASK that never went out, as the other app has died: nothing was done for it. */
    private final LongConsumer notSent;
    // guarded by this
    private final ArrayDeque<Message> waiting = new ArrayDeque<>();
    private boolean retrying, dead;
    /** When the last message went out (the clock's time). */
    private long lastOut;

    /** notSent: null at the end that sends no ASK. */
    McpOutbox(McpPipe pipe, RunControl.Clock clock, LongConsumer notSent) {
        this.pipe = pipe;
        this.clock = clock;
        this.notSent = notSent;
    }

    @Override
    public void send(int code, long id, byte[] bytes) {
        put(new Message(code, id, bytes, false, null, null));
    }

    /** A VERDICT that lets the waiting step of this call go ahead; run, key: the call's (ScreenCall), for takeBackGoes. */
    void sendGo(long id, byte[] bytes, String run, String key) {
        put(new Message(McpProtocol.VERDICT, id, bytes, true, run, key));
    }

    @Override
    public boolean alive() {
        synchronized (this) {
            if (dead) return false;
        }
        return pipe.alive();
    }

    /** Nothing waits to go out. */
    synchronized boolean idle() {
        return waiting.isEmpty();
    }

    synchronized long lastOut() {
        return lastOut;
    }

    /** Takes a waiting ASK back: true when it hadn't gone out, and now never does. */
    synchronized boolean takeBackAsk(long id) {
        return takeBack(m -> m.code == McpProtocol.ASK && m.id == id);
    }

    /** Takes back the waiting goes of one call, before its CANCEL is sent. */
    synchronized boolean takeBackGoes(long id) {
        return takeBack(m -> m.go && m.id == id);
    }

    /** Takes back the waiting goes a stop covers, before the stop is sent: a run's, a session's, or all without either. */
    synchronized boolean takeBackGoes(String run, String key) {
        return takeBack(m -> m.go && (run == null && key == null || run != null && run.equals(m.run) || key != null && key.equals(m.key)));
    }

    private boolean takeBack(Predicate<Message> which) {
        return waiting.removeIf(which);
    }

    /** The other app has died (its death notice): what waits is dropped. */
    void died() {
        List<Long> asks;
        synchronized (this) {
            dead = true;
            asks = drop();
        }
        tell(asks);
    }

    /** The session is over and nobody waits for anything of it: what hasn't gone out never does. */
    synchronized void clear() {
        waiting.clear();
    }

    private void put(Message m) {
        List<Long> asks;
        synchronized (this) {
            waiting.add(m);
            asks = retrying && !dead ? new ArrayList<>() : flush();
        }
        tell(asks);
    }

    private void again() {
        List<Long> asks;
        synchronized (this) {
            retrying = false;
            asks = flush();
        }
        tell(asks);
    }

    /** Sends what it can (under the lock, which keeps the order between threads): the ASKs that were lost with the other app. */
    private List<Long> flush() {
        while (!waiting.isEmpty()) {
            if (dead || !pipe.alive()) {
                dead = true;
                return drop();
            }
            Message m = waiting.peek();
            try {
                pipe.send(m.code, m.id, m.bytes);
            } catch (IOException notDelivered) {
                if (!pipe.alive()) continue;
                retrying = true;
                clock.later(this::again, AGAIN_MS);
                break;
            }
            waiting.remove();
            lastOut = clock.now();
        }
        return new ArrayList<>();
    }

    private List<Long> drop() {
        List<Long> asks = new ArrayList<>();
        for (Iterator<Message> i = waiting.iterator(); i.hasNext(); i.remove()) {
            Message m = i.next();
            if (m.code == McpProtocol.ASK) asks.add(m.id);
        }
        return asks;
    }

    /** Not under the lock: whoever hears it may send. */
    private void tell(List<Long> asks) {
        if (notSent != null) for (long id : asks) notSent.accept(id);
    }
}
