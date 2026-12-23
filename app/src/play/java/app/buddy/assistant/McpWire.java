package app.buddy.assistant;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.Closeable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Buddy Code's half of the connection to the app that lends the phone's screen (McpProtocol has the messages): the one
 * connection there is and what it is held for, HELLO, the calls with all that can become of them, and what the agent is
 * told when one didn't work. How the other app is found and bound is McpLink's.
 *
 * A call is sent again only when it never went out. One that was delivered and got no answer may have been carried out,
 * so the agent is told to look before it does anything else.
 *
 * Every message leaves under one lock (lock), so what is sent first arrives first. Whoever wants an answer waits on a
 * thread of its own, never on the main one; nothing else here waits.
 *
 * Plain Java and org.json, with nothing of Android's own in it, so tools/mcp-wire-test.sh runs it on a computer against
 * the real other half. B: a message's bytes, which may be memory that has to be closed when nobody reads it.
 */
final class McpWire<B extends Closeable> {
    /** From the bind to WELCOME: the other app's process may have to start first. */
    static final long WELCOME_MS = 5000;
    /** WELCOME says that screen access is off: after an update Android needs a moment to connect it again. */
    static final long ACCESS_MS = 3000;
    /** A call that hasn't gone out by then is taken back. */
    static final long OUT_MS = 5000;
    /** How often a waiting call looks whether anybody still wants it. */
    static final long LOOK_MS = 500;
    static final long HERE_MS = 2000;
    /** The connection ends this long after the last thing that needed it. */
    static final long LET_GO_MS = 5000;
    /** A BYE that hasn't gone out by then never does. */
    static final long BYE_MS = 10_000;
    /** Far more deleted chats than the other app can have noted steps of. */
    private static final int MOST_FORGETS = 500;

    /** The answer to HELLO. */
    static final class Welcome {
        /** McpProtocol's ON, OFF, ASK_USER, NOT_PAIRED or OUTDATED. */
        final String state;
        /** With OUTDATED: is it this app that is the older one? */
        final boolean thisIsOlder;
        /** With ASK_USER: the class of the screen on which the user allows this app. */
        final String dialog;

        private Welcome(String state, boolean thisIsOlder, String dialog) {
            this.state = state;
            this.thisIsOlder = thisIsOlder;
            this.dialog = dialog;
        }

        /** The user has allowed this app, and there is a line. */
        boolean paired() {
            return McpProtocol.ON.equals(state) || McpProtocol.OFF.equals(state);
        }
    }

    /** How the other app stands, as far as is known. */
    enum How {
        READY,
        /** Its screen access is off. */
        OFF,
        /** It doesn't answer. */
        UNREACHABLE,
        /** The user doesn't let it accept this app any more. */
        REFUSED,
        /** It isn't on the phone any more. */
        MISSING,
        /** The versions of the two apps don't match. */
        OUTDATED
    }

    /** What became of a call. */
    static final class Answer {
        /** The method's result, without what was for this app alone; null when there is none. */
        final JSONObject result;
        /** What the result said to this app alone (McpProtocol.RESULT_META); empty without any. */
        final JSONObject told;
        /** Without a result: what the agent is told. */
        final String text;
        /** Nobody wants the call any more, for the reason in text. */
        final boolean stopped;
        /** Without a result: how the other app stands, when that is the reason; else null. */
        final How how;

        private Answer(JSONObject result, JSONObject told, String text, boolean stopped, How how) {
            this.result = result;
            this.told = told;
            this.text = text;
            this.stopped = stopped;
            this.how = how;
        }

        private static Answer said(String text) {
            return new Answer(null, new JSONObject(), text, false, null);
        }

        private static Answer stopped(String why) {
            return new Answer(null, new JSONObject(), why, true, null);
        }

        private static Answer off(How how, String label) {
            return new Answer(null, new JSONObject(), screenOff(how, label), false, how);
        }
    }

    /** What Android holds of a connection. */
    interface Binding {
        /** The connection is over: let go of everything. Once, on any thread. */
        void close();
    }

    /** How a call gets to the other app. */
    interface Way<B extends Closeable> {
        /** The connection there is, or a new one that may still wait for its WELCOME. Null: the app is gone. Not on the main thread. */
        McpWire<B>.Conn connection();

        /** The other app's name. */
        String label();
    }

    /** Decides a risk of a step that waits for it in the other app: null for a yes (Risk.by says how), else what the agent is told. */
    interface Decides {
        /** On the call's own thread; it may wait for the user. gone: true once no answer is wanted any more. */
        String decide(Risk r, BooleanSupplier gone) throws Exception;
    }

    /**
     * What the other app did by itself, in the order it said so. Called under the lock, so that nothing of a connection
     * comes after its end: whoever hears it only passes it on, and doesn't wait.
     */
    interface Hears {
        /** An EVENT about more than this connection. Screen access that went off is one too. */
        void event(JSONObject e);

        /** A connection that was open has ended, whoever ended it. */
        void lost();

        /** The chats the other app is still to forget are these now. */
        void forgets(List<String> chats);
    }

    enum Why {
        /** Nothing needs it any more, or it never opened: this side ends it. */
        DONE,
        /** The other app has ended it. */
        ENDED,
        /** The other app's process has died. */
        DIED
    }

    final Object lock = new Object();
    private final RunControl.Clock clock;
    /** A body's bytes, once; null when they can't be read, or are too many. */
    private final Function<B, byte[]> read;
    /**
     * Hears how the other app stands, each time that is seen (any thread, without the lock). One word at a time, each as
     * it is by then (under saying), so that the last one heard is the one that holds.
     */
    private final Consumer<How> stands;
    private final Object saying = new Object();
    private final Hears hears;
    private final CallTable<B> calls;
    private final AtomicLong asked = new AtomicLong();

    // guarded by lock
    private Conn current;
    /** How many cards wait for the user, or are about to show. */
    private int cards;
    /** The calls of the other app's tools that are under way. */
    private final Set<CallTable<B>.Call> steps = new HashSet<>();
    /** The one whose risk this thread is deciding; null: none. */
    private final ThreadLocal<CallTable<B>.Call> deciding = new ThreadLocal<>();
    /** What the connection is held for. */
    private final Set<String> reasons = new HashSet<>();
    private final Runnable letGo = this::letGo;
    /** Deleted chats that the other app hasn't heard of yet: the next connection begins with them. */
    private final Set<String> forgets = new LinkedHashSet<>();
    /** The user asked for something new while there was no connection: the other app may still refuse tools after a Stop. */
    private boolean allowOwed;

    McpWire(RunControl.Clock clock, Function<B, byte[]> read, Consumer<How> stands, Hears hears) {
        this.hears = hears;
        this.clock = clock;
        this.read = read;
        this.stands = stands;
        calls = new CallTable<>(clock);
    }

    // ------------------------------------------------------------------ the one connection

    /** The connection is needed for this, until release says otherwise. */
    void hold(String why) {
        synchronized (lock) {
            reasons.add(why);
            clock.cancel(letGo);
        }
    }

    void release(String why) {
        synchronized (lock) {
            if (reasons.remove(why) && reasons.isEmpty()) {
                clock.cancel(letGo);
                clock.later(letGo, LET_GO_MS);
            }
        }
    }

    private void letGo() {
        Conn k;
        synchronized (lock) {
            if (!reasons.isEmpty()) return;
            k = current;
        }
        if (k != null) k.end(Why.DONE);
    }

    /** The connection there is; null: none (under the lock). */
    Conn current() {
        return current;
    }

    /**
     * Says how the other app stands as far as the connection there is knows it, for one that began to listen after that
     * was heard: an open connection has no reason to say it again. Without one, or before its WELCOME, nothing is said.
     */
    void sayAgain() {
        Conn k;
        synchronized (lock) {
            k = current;
        }
        if (k != null) k.say();
    }

    /** A new connection in place of the one there is, which the caller ends (under the lock). Its bind comes next. */
    Conn open(Binding of, boolean pair) {
        current = new Conn(of, pair);
        clock.later(current.tooLate, WELCOME_MS);
        return current;
    }

    /** One connection, from its bind to its end. */
    final class Conn {
        final Binding of;
        private final boolean pair;
        private final CallTable.Line line = calls.line();
        private final Runnable tooLate = () -> {
            if (this.welcome == null) end(Why.DONE);
        };
        private final Runnable here = this::here;
        /** Set once, before the line counts as open. */
        volatile Welcome welcome;
        /** Is the other app's screen access on? */
        volatile boolean access;
        /** It ended as the user doesn't allow this app any more. */
        volatile boolean refused;
        volatile boolean over;
        // guarded by lock
        private McpOutbox door, out;
        private boolean saysHere;
        /** What this connection has told of the forgets, and that something new was asked for after the last Stop. */
        private final Set<String> forgot = new HashSet<>();
        private boolean allowed;

        private Conn(Binding of, boolean pair) {
            this.of = of;
            this.pair = pair;
        }

        /** The other app has said yes, and there is a line. */
        boolean paired() {
            Welcome w = welcome;
            return w != null && w.paired();
        }

        /** Bound: this is the way to its door. */
        void bound(McpPipe toDoor) {
            synchronized (lock) {
                if (over || door != null) return;
                door = new McpOutbox(toDoor, clock, null);
                door.send(McpProtocol.HELLO, 0, hello(pair));
            }
        }

        /** WELCOME. toLine: the way to the line, which comes only with a yes. */
        void welcomed(Welcome w, McpPipe toLine) {
            if (w == null || w.paired() && toLine == null) {
                end(Why.DONE);
                return;
            }
            synchronized (lock) {
                if (over || welcome != null) return;
                if (w.paired()) out = new McpOutbox(toLine, clock, calls::notSent);
                access = McpProtocol.ON.equals(w.state);
                welcome = w;
                // before any call: the other app touches nothing until it hears that the card is gone
                if (out != null && cards > 0) cardsOpen(this).giveUp(); // (nobody waits for its answer)
                if (out != null) {
                    for (String chat : forgets) tellForget(chat);
                    if (allowOwed) tellAllow();
                }
            }
            clock.cancel(tooLate);
            calls.opened(line);
            say();
        }

        private void say() {
            synchronized (saying) {
                How now;
                synchronized (lock) {
                    if (over || welcome == null) return; // (its end says what there is to say)
                    now = how(welcome, access);
                }
                stands.accept(now);
            }
        }

        /** EVENT; null: it couldn't be read. */
        void event(JSONObject e) {
            if (e == null) return;
            String name = e.optString("event");
            switch (name) {
                case McpProtocol.EVENT_ON:
                case McpProtocol.EVENT_OFF:
                    synchronized (lock) {
                        access = McpProtocol.EVENT_ON.equals(name);
                        lock.notifyAll();
                        if (!access && !over) hears.event(e);
                    }
                    say();
                    break;
                case McpProtocol.EVENT_ENDED:
                    if (McpProtocol.WHY_NOT_PAIRED.equals(e.optString("why"))) refused = true;
                    end(Why.ENDED);
                    break;
                default:
                    synchronized (lock) {
                        if (!over) hears.event(e);
                    }
            }
        }

        /** ANSWER or RISK, for the call with this id. */
        void came(int code, long id, B body) {
            if (!calls.came(line, code, id, body)) McpWire.close(body);
        }

        /** Waits for WELCOME. False: it didn't come. */
        boolean awaitWelcome() throws InterruptedException {
            return calls.awaitOpen(line, WELCOME_MS);
        }

        /** Once, whatever comes first. Any thread; doesn't wait. */
        void end(Why why) {
            boolean leaving = false;
            synchronized (lock) {
                if (over) return;
                over = true;
                if (current == this) current = null;
                if (door != null) door.clear();
                if (out == null) {
                    calls.over(line, id -> true);
                } else {
                    leaving = why == Why.DONE;
                    if (!leaving) settle();
                    if (why == Why.DIED) out.died(); // (which says of each call that still waited that it wasn't sent)
                    calls.over(line, out::takeBackAsk);
                    // what else waits still goes out before the BYE: it may be that the pairing is to be forgotten
                    if (leaving) out.send(McpProtocol.BYE, 0, null);
                    else out.clear();
                    hears.lost();
                }
                clock.cancel(here);
                lock.notifyAll();
            }
            clock.cancel(tooLate);
            if (leaving) leave(clock.now() + BYE_MS);
            else of.close();
            synchronized (saying) {
                if (refused) stands.accept(How.REFUSED);
                else if (welcome == null) stands.accept(How.UNREACHABLE);
            }
        }

        /**
         * Lets go of the other app once the BYE has gone out, or at that time: Android may freeze it from then on, and what
         * would still be on its way there would wait with it.
         */
        private void leave(long by) {
            synchronized (lock) {
                if (!out.idle() && out.alive() && clock.now() < by) {
                    clock.later(() -> leave(by), McpOutbox.AGAIN_MS);
                    return;
                }
                settle();
                out.clear();
            }
            of.close();
        }

        // ------------------------------------------------------------ under the lock

        /** The connection carries nothing more: what may not have got through is told again on the next one. */
        private void settle() {
            if (!out.idle()) {
                allowOwed |= allowed;
            } else if (forgets.removeAll(forgot)) {
                hears.forgets(new ArrayList<>(forgets));
            }
        }

        private void tellForget(String chat) {
            forgot.add(chat);
            tell(McpWire.tell(McpProtocol.TELL_FORGET, "chat", chat));
        }

        private void tellAllow() {
            allowOwed = false;
            allowed = true;
            tell(McpWire.tell(McpProtocol.TELL_ALLOW));
        }

        /** Tells the other app something, if it can still be told. */
        void tell(byte[] what) {
            if (!over && out != null) out.send(McpProtocol.TELL, 0, what);
        }

        /**
         * While a call is under way the other app hears from this one every 2 s: when it doesn't, a Stop wouldn't get
         * through either, and it ends the call itself. With something waiting to go out that says as much, and a "here"
         * more would only stand behind it.
         */
        private void here() {
            synchronized (lock) {
                saysHere = !over && calls.busy(line);
                if (!saysHere) return;
                if (out.idle()) tell(McpWire.tell(McpProtocol.TELL_HERE));
                clock.later(here, HERE_MS);
            }
        }

        private void startHere() {
            if (saysHere) return;
            saysHere = true;
            clock.later(here, HERE_MS);
        }
    }

    // ------------------------------------------------------------------ pause, Stop and what else this app has to say

    /** The connection, if it is open (under the lock): without one no run of this app's is on the screen, and nothing is said. */
    private Conn open() {
        return current == null || current.out == null ? null : current;
    }

    private void say(String op, String... more) {
        synchronized (lock) {
            Conn k = open();
            if (k != null) k.tell(tell(op, more));
        }
    }

    /** Pauses have numbers, given by the other app; 0: none. */
    private static String number(long pause) {
        return pause == 0 ? null : String.valueOf(pause);
    }

    /**
     * A Stop: of the run with this tag, of the session outside Buddy with this key, or of all (neither). Whatever yes of
     * theirs still waits to go out never does. pause: the one that is over with it.
     */
    void stop(String run, String key, long pause) {
        synchronized (lock) {
            boolean all = run == null && key == null;
            if (all) allowOwed = false;
            Conn k = open();
            if (k == null) return;
            if (all) k.allowed = false;
            k.out.takeBackGoes(run, key);
            k.tell(tell(McpProtocol.TELL_STOP, "run", run, "key", key, "pause", number(pause)));
        }
    }

    /** A chat was stopped in this pause, which ends without anything that waits in it going on. */
    void stopPaused(long pause) {
        synchronized (lock) {
            Conn k = open();
            if (k == null) return;
            k.out.takeBackGoes(null, null);
            k.tell(tell(McpProtocol.TELL_STOP_PAUSED, "pause", number(pause)));
        }
    }

    void resume(long pause) {
        say(McpProtocol.TELL_RESUME, "pause", number(pause));
    }

    void runsEnded(long pause) {
        say(McpProtocol.TELL_RUNS_ENDED, "pause", number(pause));
    }

    void movedOn(long pause) {
        say(McpProtocol.TELL_MOVED_ON, "pause", number(pause));
    }

    void unhighlight(String token) {
        say(McpProtocol.TELL_UNHIGHLIGHT, "token", token);
    }

    /** The user asked for something new. The other app refuses tools for a minute after a Stop, so it hears of this in any case. */
    void allow() {
        synchronized (lock) {
            Conn k = open();
            if (k != null) k.tellAllow();
            else allowOwed = true;
        }
    }

    /** These chats were deleted: the other app is told now, or as soon as there is a connection. False: there is none. */
    boolean forget(List<String> chats) {
        synchronized (lock) {
            boolean more = false;
            for (String chat : chats) more |= forgets.add(chat);
            java.util.Iterator<String> oldest = forgets.iterator();
            while (forgets.size() > MOST_FORGETS) {
                oldest.next();
                oldest.remove();
            }
            if (more) hears.forgets(new ArrayList<>(forgets));
            Conn k = open();
            if (k == null) return forgets.isEmpty();
            for (String chat : chats) k.tellForget(chat);
            return true;
        }
    }

    // ------------------------------------------------------------------ cards

    /** Without an answer to cards-open for this long, the other app is told to end what it does. */
    static final long CARDS_MS = 2000;
    /** After this long without a message the other app has given up, which counts from when it got the last one. */
    private static final long SILENT_HERE_MS = McpProtocol.SILENT_MS + 200;

    /** Tells the other app that a card waits (under the lock). Null: the line is over. */
    private CallTable<B>.Call cardsOpen(Conn k) {
        CallTable<B>.Call c = calls.extra(k.line);
        if (c != null) k.out.send(McpProtocol.ASK, c.id, bytes(new JSONObject(Collections.singletonMap("method", McpProtocol.CARDS_OPEN))));
        return c;
    }

    /**
     * A card for the user is about to show (not on the main thread): returns once the other app has said that it touches
     * nothing now. When it doesn't say so, its calls under way are cancelled, and this returns when it has been told, or
     * when it has heard nothing for so long that it ended them by itself (McpProtocol.SILENT_MS). False: the card would ask
     * for a step of one of those, so there is nothing to ask any more; only after a true does cardGone follow.
     */
    boolean cardComing() throws InterruptedException {
        CallTable<B>.Call mine = deciding.get();
        Conn k;
        CallTable<B>.Call told;
        synchronized (lock) {
            cards++;
            k = current;
            told = k == null || k.out == null ? null : cardsOpen(k);
        }
        boolean shows = false;
        try {
            boolean heard = told == null; // (with no connection nothing is under way over there)
            if (told != null) try {
                CallTable.Message<B> m = told.next(CARDS_MS);
                heard = m != null || k.over;
                if (m != null) close(m.body);
            } finally {
                told.giveUp();
            }
            if (!heard) {
                synchronized (lock) {
                    for (CallTable<B>.Call c : new ArrayList<>(steps)) if (c.line == k.line) cancel(k, c);
                    for (long left; !k.over && !k.out.idle() && (left = k.out.lastOut() + SILENT_HERE_MS - clock.now()) > 0; )
                        clock.await(lock, Math.min(McpOutbox.AGAIN_MS, left));
                }
            }
            return shows = mine == null || !mine.over();
        } finally {
            if (!shows) cardGone();
        }
    }

    /** That card is gone, or never showed. The other app hears of it when no other waits. */
    void cardGone() {
        synchronized (lock) {
            if (--cards > 0) return;
            cards = 0;
            if (current != null) current.tell(tell(McpProtocol.TELL_CARDS_CLOSED));
        }
    }

    /** What a WELCOME says of the other app. access: as it is now. */
    static How how(Welcome w, boolean access) {
        return McpProtocol.OUTDATED.equals(w.state) ? How.OUTDATED : !w.paired() ? How.REFUSED : access ? How.READY : How.OFF;
    }

    // ------------------------------------------------------------------ a call

    /** As below, for a method that never asks for a yes. */
    Answer call(Way<B> way, String method, JSONObject params, boolean access, long deadline, Supplier<String> stopped)
            throws InterruptedException {
        try {
            return call(way, method, params, access, deadline, stopped, null);
        } catch (InterruptedException | RuntimeException e) {
            throw e;
        } catch (Exception e) { // (only decides throws others)
            throw new IllegalStateException(e);
        }
    }

    /**
     * Has the other app do something and waits for its answer (not on the main thread).
     * access: it needs screen access, so one that is off gets a moment to come back.
     * deadline: the clock's time at which nobody waits for it any more.
     * stopped: why nobody wants it any more, or null. Asked every 500 ms while it waits, right before it goes out, and
     * right before a yes does. decides: for the risks of its steps; null: each gets a no.
     */
    Answer call(Way<B> way, String method, JSONObject params, boolean access, long deadline, Supplier<String> stopped, Decides decides)
            throws Exception {
        JSONObject ask;
        try {
            ask = new JSONObject().put("method", method).put("params", params);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        String why = "call " + asked.incrementAndGet();
        hold(why);
        try {
            for (boolean again = false; ; again = true) {
                Conn k = way.connection();
                if (k == null) return Answer.off(How.MISSING, way.label());
                Answer a = on(k, ask, way.label(), access, deadline, stopped, decides);
                if (a != null) return a;
                k.end(Why.DIED); // (its messages found out before Android said so: the next try needs a new one)
                if (again) return Answer.off(How.UNREACHABLE, way.label());
            }
        } finally {
            release(why);
        }
    }

    /** The call on this connection; null: the other app has died, or ended the session, before the call went out. */
    private Answer on(Conn k, JSONObject ask, String label, boolean access, long deadline, Supplier<String> stopped, Decides decides)
            throws Exception {
        long by = Math.min(clock.now() + WELCOME_MS, deadline);
        while (!calls.awaitOpen(k.line, slice(by))) {
            String no = stopped.get();
            if (no != null) return Answer.stopped(no);
            if (k.over || clock.now() >= by) return Answer.off(How.UNREACHABLE, label);
        }
        if (!k.paired()) return Answer.off(how(k.welcome, false), label);

        by = Math.min(clock.now() + ACCESS_MS, deadline);
        while (access && !k.access && !k.over) {
            String no = stopped.get();
            if (no != null) return Answer.stopped(no);
            if (clock.now() >= by) return Answer.off(How.OFF, label);
            synchronized (lock) {
                if (!k.access && !k.over) clock.await(lock, slice(by));
            }
        }

        JSONObject params = ask.optJSONObject("params"), meta = params == null ? null : params.optJSONObject("_meta"),
                caller = meta == null ? null : meta.optJSONObject(McpProtocol.CALL_META);
        CallTable<B>.Call c;
        synchronized (lock) {
            if (k.over) return k.refused ? Answer.off(How.REFUSED, label) : null;
            // the waits above can take 8 s: a Stop since then sends nothing
            String no = stopped.get();
            if (no != null) return Answer.stopped(no);
            c = calls.call(k.line);
            if (c == null) return Answer.said("Too many screen steps at once. Nothing was done: wait for one to finish, then try again.");
            try {
                if (caller != null) caller.put("cardOpen", cards > 0); // (as it is in the order the messages leave in)
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            }
            k.out.send(McpProtocol.ASK, c.id, bytes(ask));
            k.startHere();
            if (caller != null) steps.add(c);
        }
        boolean settled = false;
        try {
            Answer a = answer(k, c, label, deadline, stopped, decides, caller);
            settled = true;
            return a;
        } finally {
            if (!settled) cancel(k, c); // (the waiting thread was interrupted, or a risk couldn't be decided)
            synchronized (lock) {
                steps.remove(c);
            }
        }
    }

    private Answer answer(Conn k, CallTable<B>.Call c, String label, long deadline, Supplier<String> stopped, Decides decides, JSONObject by)
            throws Exception {
        long outBy = clock.now() + OUT_MS;
        boolean out = false; // (known to have gone out)
        while (true) {
            CallTable.Message<B> m = c.next(slice(out ? deadline : Math.min(outBy, deadline)));
            if (m != null) {
                if (m.code == McpProtocol.ANSWER) return read(m.body, label);
                out = true;
                Answer ended = risk(k, c, m.body, label, stopped, decides, by);
                if (ended != null) return ended;
                continue;
            }
            CallTable.End end = c.end();
            if (end == CallTable.End.NOT_SENT) return k.refused ? Answer.off(How.REFUSED, label) : null;
            if (end == CallTable.End.GIVEN_UP) return Answer.said(label + " isn't answering, so Buddy ended this step, which may have gone through. " + LOOK);
            if (end != null) return lost(label);
            String no = stopped.get();
            if (no != null) {
                cancel(k, c);
                return Answer.stopped(no);
            }
            if (clock.now() >= deadline) {
                return cancel(k, c) ? Answer.off(How.UNREACHABLE, label)
                        : Answer.said(label + " didn't answer in time, and the step may have gone through. " + LOOK);
            }
            if (!out && clock.now() >= outBy) {
                out = true;
                synchronized (lock) {
                    if (k.out.takeBackAsk(c.id)) {
                        c.giveUp();
                        return Answer.off(How.UNREACHABLE, label);
                    }
                }
            }
        }
    }

    /**
     * A step of the call waits for a yes: has it decided and sends the answer, on this connection only. Null: the call goes
     * on; else what became of it.
     */
    private Answer risk(Conn k, CallTable<B>.Call c, B body, String label, Supplier<String> stopped, Decides decides, JSONObject by)
            throws Exception {
        Risk r;
        try {
            JSONObject o = json(read.apply(body)), risk = o == null ? null : o.optJSONObject("risk");
            r = Risk.fromJson(risk == null ? new JSONObject() : risk);
        } finally {
            close(body);
        }
        String no = "BLOCKED: this step couldn't be decided, so it was not done. Don't retry it; ask the user what they want.";
        boolean decided = false;
        deciding.set(c);
        try {
            if (decides != null) no = decides.decide(r, () -> k.over || c.over());
            decided = true;
        } finally {
            deciding.remove();
            if (!decided) verdict(k, c, r, no, by);
        }
        synchronized (lock) {
            String ended = stopped.get();
            if (ended != null) {
                cancel(k, c);
                return Answer.stopped(ended);
            }
            // (over with its answer here: that says how it ended, and is read next)
            if (k.over || c.end() != null) return Answer.said(label + " stopped answering, so this step was not done. The steps before it in "
                    + "the same call may have gone through: call read_screen before anything else.");
            verdict(k, c, r, no, by);
        }
        return null;
    }

    /** no: what the agent is told; null: a yes, which can be taken back while it waits to go out. */
    private void verdict(Conn k, CallTable<B>.Call c, Risk r, String no, JSONObject by) {
        synchronized (lock) {
            if (k.over || c.over()) return;
            try {
                JSONObject v = new JSONObject().put("risk", r.id).put("go", no == null);
                if (no != null) k.out.send(McpProtocol.VERDICT, c.id, bytes(v.put("said", no.length() > MOST_SAID ? no.substring(0, MOST_SAID) + "…" : no)));
                else k.out.sendGo(c.id, bytes(v.put("by", r.by)), by == null ? null : by.optString("run", null), by == null ? null : by.optString("key", null));
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** The other app reads an answer only from the message itself, which has room for this many characters. */
    private static final int MOST_SAID = 4000;

    /** Nobody waits for the call any more. True: it never went out. */
    private boolean cancel(Conn k, CallTable<B>.Call c) {
        synchronized (lock) {
            boolean never = k.out.takeBackAsk(c.id);
            if (!never && !k.over) {
                k.out.takeBackGoes(c.id); // (an approval must not get there after the Stop)
                k.out.send(McpProtocol.CANCEL, c.id, null);
            }
            c.giveUp();
            return never;
        }
    }

    private Answer read(B body, String label) {
        JSONObject o;
        try {
            o = json(read.apply(body));
        } finally {
            close(body);
        }
        JSONObject r = o == null ? null : o.optJSONObject("result");
        if (r != null) {
            Object meta = r.remove("_meta");
            JSONObject told = meta instanceof JSONObject ? ((JSONObject) meta).optJSONObject(McpProtocol.RESULT_META) : null;
            return new Answer(r, told == null ? new JSONObject() : told, null, false, null);
        }
        String error = o == null ? "" : o.optString("error");
        if (McpProtocol.ERROR_OFF.equals(error)) return Answer.off(How.OFF, label);
        if (!error.isEmpty()) return Answer.said("Error: " + label + " couldn't read this step, so nothing was done.");
        return lost(label);
    }

    private long slice(long until) {
        return Math.max(0, Math.min(LOOK_MS, until - clock.now()));
    }

    private static final String LOOK = "Call read_screen before anything else, and do the step again only if you see that it wasn't done.";

    /** It was delivered, and no answer came, or none that can be read. */
    private static Answer lost(String label) {
        return Answer.said(label + " stopped before it could say how this step went, so it may have gone through. " + LOOK);
    }

    /** What the agent is told in place of a result when the screen can't be used. */
    static String screenOff(How how, String label) {
        switch (how) {
            case OFF:
                return "SCREEN OFF: " + label + "'s screen access is off. Ask the user to open " + label
                        + " and turn it on, and don't retry until they say so.";
            case UNREACHABLE:
                return "SCREEN OFF: " + label + " isn't answering; its screen access may be off. Ask the user to open " + label
                        + " and turn it on, and don't retry until they say so.";
            case REFUSED:
                return "SCREEN OFF: " + label + " doesn't accept Buddy Code any more. Ask the user to connect it again in "
                        + "Settings → Tools and connections, and don't retry until they say so.";
            case MISSING:
                return "SCREEN OFF: " + label + " is no longer installed. Tell the user; don't retry.";
            case OUTDATED:
                return "SCREEN OFF: this version of " + label + " and this version of Buddy Code don't work together. Ask the "
                        + "user to update both apps, and don't retry until they say so.";
            default:
                return null;
        }
    }

    // ------------------------------------------------------------------ messages

    /** pair: the user wants to connect, so the other app may ask them. */
    static byte[] hello(boolean pair) {
        try {
            return bytes(new JSONObject().put("protocol", McpProtocol.VERSION).put("version", BuildInfo.VERSION).put("pair", pair));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Null for bytes that are missing, or make no sense as a WELCOME. */
    static Welcome welcome(byte[] b) {
        JSONObject o = json(b);
        int protocol = o == null ? 0 : o.optInt("protocol");
        if (protocol <= 0) return null;
        String state = o.optString("state"), dialog = o.optString("dialog");
        // (a version that doesn't match may say more than this one knows, or less)
        if (protocol != McpProtocol.VERSION) return new Welcome(McpProtocol.OUTDATED, protocol > McpProtocol.VERSION, null);
        switch (state) {
            case McpProtocol.ON:
            case McpProtocol.OFF:
            case McpProtocol.NOT_PAIRED:
                return new Welcome(state, false, null);
            case McpProtocol.ASK_USER:
                return dialog.isEmpty() ? null : new Welcome(state, false, dialog);
            default:
                return null;
        }
    }

    /** An EVENT; null when it can't be read. */
    static JSONObject event(byte[] b) {
        return json(b);
    }

    /** A TELL, and what more there is to it: names and values by turns. One without a value (null) is left out. */
    static byte[] tell(String op, String... more) {
        try {
            JSONObject o = new JSONObject().put("op", op);
            for (int i = 0; i + 1 < more.length; i += 2) if (more[i + 1] != null) o.put(more[i], more[i + 1]);
            return bytes(o);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The ASK highlight's: what to outline, and whose question it goes with (ScreenCall). */
    static JSONObject highlight(JSONArray targets, JSONObject by) throws JSONException {
        return params(null, null, by).put("targets", targets);
    }

    /** What an ASK says beside its method. tool, args: null for a method that runs none; by: whose call it is (ScreenCall). */
    static JSONObject params(String tool, JSONObject args, JSONObject by) throws JSONException {
        return new JSONObject().put("name", tool).put("arguments", args)
                .put("_meta", new JSONObject().put(McpProtocol.CALL_META, by));
    }

    private static JSONObject json(byte[] b) {
        if (b == null) return null;
        try {
            return new JSONObject(new String(b, StandardCharsets.UTF_8));
        } catch (JSONException e) {
            return null;
        }
    }

    private static byte[] bytes(JSONObject o) {
        return o.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void close(Closeable body) {
        try {
            body.close();
        } catch (IOException ignored) {
        }
    }
}
