package app.buddy.assistant;

import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Buddy Code's connection, as Buddy MCP keeps it: the calls under way, whether a card waits over there, which runs were
 * stopped, when Buddy Code was last heard, and the end of it all. The stopped runs outlive a connection, as a run can.
 *
 * A session ends once, whatever comes first: BYE, the death of Buddy Code's process, a new HELLO, the end of the user's
 * permission, or no word from Buddy Code for 10 s while a call is under way. It says "here" every 2 s then, so silence
 * means that its messages don't get through, and a Stop wouldn't either. From that moment no call touches anything.
 *
 * Plain Java with nothing of Android in it, so tools/mcp-session-test.sh runs it on a computer with a fake clock. Any
 * thread; nothing here waits.
 */
final class McpSession {
    /** What Buddy MCP does around a session. Called without this class's lock, on any thread. */
    interface Around {
        /** The session is over: everything it held is let go of (once for each session). */
        void released();

        /** Nothing from Buddy Code for 10 minutes, and no call: the screen is let go of, but the session stays. */
        void quiet();
    }

    /** What the agent is told in a run or a session that the user stopped. */
    static final String STOPPED = "STOPPED: the user stopped your work on the phone. Don't use the phone tools now; stop and "
            + "ask the user what they want.";

    private static final long LOOK_MS = 1000;
    /** Far more than are ever at work: only so that the lists can't grow for ever. */
    private static final int MOST_RUNS = 1000;

    private final RunControl.Clock clock;
    /** For when Buddy Code was last heard: it stands still while the phone sleeps (uptimeMillis). */
    private final LongSupplier awake;
    private final Around around;

    // all of it guarded by this
    private Line line;
    /** Calls whose thread hasn't finished, also those nobody waits for any more. */
    private int threads;
    /** The runs, by their tag, and the sessions outside Buddy that called: what a Stop for all covers. */
    private final Set<String> runs = new LinkedHashSet<>(), keys = new LinkedHashSet<>();
    /** Runs that were stopped: refused for good, as a new message starts a run with a new tag. */
    private final Set<String> stoppedRuns = new LinkedHashSet<>();
    /** Sessions outside Buddy that were stopped, and until when (the clock's time). */
    private final Map<String, Long> stoppedKeys = new HashMap<>();

    /**
     * The runs that work on the screen, by their tag, and whether their chat keeps it on. From a step that went ahead until
     * Buddy Code says that they ended or went on to other work, a Stop, a release, or the end of the session.
     */
    private final Map<String, Boolean> atWork = new HashMap<>();
    /** Whose step was the last in this session: {chat, run, key}; null: none yet. */
    private String[] last;

    /** RunControl is stopping because Buddy Code said so (main thread only). */
    private boolean stoppingTold;

    McpSession(RunControl.Clock clock, LongSupplier awake, Around around) {
        this.clock = clock;
        this.awake = awake;
        this.around = around;
    }

    // ------------------------------------------------------------------ the session there is now

    /**
     * A line for an app that said HELLO, whose ear this is. Nothing of it counts before start. atEnd runs once, as its
     * session ends (under this class's lock).
     */
    Line line(McpOutbox ear, Runnable atEnd) {
        return new Line(ear, atEnd);
    }

    /** A card waits for the user in Buddy Code. */
    synchronized boolean cardOpen() {
        return line != null && line.cardOpen;
    }

    /** Tells Buddy Code, if it is there. */
    synchronized void tell(byte[] event) {
        if (line != null) line.ear.send(McpProtocol.EVENT, 0, event);
    }

    /** The same with whose step was the last. False: none of its agents has used the screen, so it isn't told. */
    synchronized boolean tell(String event, String why, long pause) {
        if (line == null || last == null) return false;
        tell(McpProtocol.eventWith(event, "why", why, "pause", pause == 0 ? null : String.valueOf(pause), "chat", last[0], "run", last[1],
                "key", last[2]));
        return true;
    }

    // ------------------------------------------------------------------ the runs at work

    /** A step of this caller goes ahead (see ScreenCall). awake: its chat keeps the screen on. */
    synchronized void works(String chat, String run, String key, boolean awake) {
        if (line == null) return; // (it ended just now, and this step does nothing any more)
        last = new String[]{chat, run, key};
        // (a session outside Buddy has no run whose end would be heard of: it counts by its steps alone)
        if (run != null && !run.isEmpty() && key == null && stopped(run, null) == null) atWork.put(run, awake);
    }

    /** Has a step gone ahead in the session there is now? Without one the chip and the watch for a touch are of one that is over. */
    synchronized boolean used() {
        return last != null;
    }

    /** Is a run at work on the screen, also while it thinks between two steps? */
    synchronized boolean atWork() {
        return !atWork.isEmpty();
    }

    /** Is one of them of a chat that keeps the screen on? */
    synchronized boolean awake() {
        return atWork.containsValue(true);
    }

    /** Was the last step a run's, whose end is known? */
    synchronized boolean lastByRun() {
        return last != null && last[2] == null;
    }

    /** No run works on the screen any more: they have ended, or went on to other work. */
    synchronized void leftScreen() {
        atWork.clear();
    }

    /** The user doesn't let the app use the screen any more: its session ends at once. */
    void unpaired() {
        Line now;
        synchronized (this) {
            now = line;
        }
        if (now != null) now.finish(McpProtocol.WHY_NOT_PAIRED, true);
    }

    // ------------------------------------------------------------------ Stop

    /** The user stopped this run, this session outside Buddy (key), or without either everything. */
    synchronized void stop(String run, String key) {
        long until = clock.now() + RunControl.REVOKE_MS;
        stoppedKeys.values().removeIf(t -> t <= clock.now());
        if (run != null) {
            add(stoppedRuns, run);
            atWork.remove(run);
        }
        if (key != null) stoppedKeys.put(key, until);
        if (run != null || key != null) return;
        for (String r : runs) add(stoppedRuns, r);
        for (String k : keys) stoppedKeys.put(k, until);
        runs.clear();
        keys.clear();
        atWork.clear();
        // (one that came just now, and whose run isn't known yet)
        if (line != null) for (Call c : line.calls.values()) c.stopped = true;
    }

    /**
     * The main thread's part of Buddy Code's Stop for all, whose steps stop heard of as it came. A call that is here now
     * may have come after it, for something new the user asked for: this part must not stop that one.
     */
    void stopTold() {
        stoppingTold = true;
        try {
            RunControl.stop();
        } finally {
            stoppingTold = false;
        }
    }

    /** RunControl's Stop has happened (main thread): one made in this app covers every call there is now. False: Buddy Code's. */
    boolean stoppedHere() {
        if (stoppingTold) return false;
        stop(null, null);
        return true;
    }

    /** What a call of this run or session is told when it was stopped; null: it wasn't. */
    synchronized String stopped(String run, String key) {
        if (run != null && stoppedRuns.contains(run)) return STOPPED;
        Long until = key == null ? null : stoppedKeys.get(key);
        if (until == null) return null;
        if (clock.now() < until) return STOPPED;
        stoppedKeys.remove(key);
        return null;
    }

    private static void add(Set<String> to, String s) {
        to.remove(s); // (the newest stands last)
        to.add(s);
        Iterator<String> oldest = to.iterator();
        while (to.size() > MOST_RUNS) {
            oldest.next();
            oldest.remove();
        }
    }

    // ------------------------------------------------------------------ one connection

    /** One connection of Buddy Code's, from its HELLO to its end. */
    final class Line {
        private final McpOutbox ear;
        private final Runnable atEnd;
        private final Map<Long, Call> calls = new HashMap<>();
        private long lastId, heardAt;
        private boolean cardOpen, over, quiet;
        /** Why it ended, for a message that still comes. */
        private String why;
        private final Runnable look = this::look;

        private Line(McpOutbox ear, Runnable atEnd) {
            this.ear = ear;
            this.atEnd = atEnd;
        }

        /** The session begins, and the one before it ends. welcome is asked for under the lock, so no event gets lost between. */
        void start(Supplier<byte[]> welcome) {
            boolean replaced;
            synchronized (McpSession.this) {
                if (over) return; // (the app died just now)
                replaced = line != null && line.end(McpProtocol.WHY_REPLACED, true);
                line = this;
                heardAt = awake.getAsLong();
                ear.send(McpProtocol.WELCOME, 0, welcome.get());
                again();
            }
            if (replaced) around.released();
        }

        /**
         * A message of Buddy Code's came. allowed: the user still lets it use the screen. False: the session is over,
         * Buddy Code is told so (again), and the message does nothing.
         */
        boolean heard(boolean allowed) {
            boolean ended = false;
            synchronized (McpSession.this) {
                if (over) {
                    ear.send(McpProtocol.EVENT, 0, McpProtocol.event(McpProtocol.EVENT_ENDED, why));
                    return false;
                }
                if (allowed) {
                    ended = silent(); // (that one is over, whatever comes late)
                    if (!ended) {
                        heardAt = awake.getAsLong();
                        if (quiet) {
                            quiet = false;
                            again();
                        }
                        return true;
                    }
                } else {
                    ended = end(McpProtocol.WHY_NOT_PAIRED, true);
                }
            }
            if (ended) around.released();
            return false;
        }

        void bye() {
            finish(McpProtocol.WHY_REPLACED, false); // (what still came on it later would be told to say HELLO again)
        }

        /** Buddy Code's process has died. */
        void died() {
            ear.died();
            finish(McpProtocol.WHY_REPLACED, false);
        }

        private void finish(String why, boolean say) {
            boolean ended;
            synchronized (McpSession.this) {
                ended = end(why, say);
            }
            if (ended) around.released();
        }

        /** True the first time (under the lock). say: Buddy Code hears of it, as the last thing on its ear. */
        private boolean end(String why, boolean say) {
            if (over) return false;
            over = true;
            this.why = why;
            clock.cancel(look);
            for (Call c : calls.values()) c.gone = true;
            calls.clear();
            cardOpen = false;
            if (line == this) {
                line = null;
                atWork.clear();
                last = null;
            }
            if (say) ear.send(McpProtocol.EVENT, 0, McpProtocol.event(McpProtocol.EVENT_ENDED, why));
            else ear.clear();
            atEnd.run();
            return true;
        }

        /** A call is under way and nothing was heard for 10 s: ends the session (under the lock). */
        private boolean silent() {
            return !calls.isEmpty() && awake.getAsLong() - heardAt >= McpProtocol.SILENT_MS && end(McpProtocol.WHY_SILENT, true);
        }

        /** Looks each second while a call is under way, and otherwise once it has been quiet for long enough (under the lock). */
        private void again() {
            clock.cancel(look);
            if (over || quiet) return;
            clock.later(look, !calls.isEmpty() ? LOOK_MS : Math.max(LOOK_MS, heardAt + McpProtocol.QUIET_MS - awake.getAsLong()));
        }

        private void look() {
            boolean ended, nowQuiet = false;
            synchronized (McpSession.this) {
                if (over) return;
                ended = silent();
                if (!ended) {
                    if (calls.isEmpty() && awake.getAsLong() - heardAt >= McpProtocol.QUIET_MS) {
                        nowQuiet = quiet = true;
                        atWork.clear();
                    }
                    again();
                }
            }
            if (ended) around.released();
            else if (nowQuiet) around.quiet();
        }

        // -------------------------------------------------------------- calls

        /** An ASK that runs on a thread of its own; null: its id isn't new, or the session is over. */
        Call ask(long id) {
            synchronized (McpSession.this) {
                if (over || !isNew(id)) return null;
                Call c = new Call(this, id, threads >= McpProtocol.MAX_CALLS);
                if (!c.tooMany) threads++;
                calls.put(id, c);
                again();
                return c;
            }
        }

        /** Nobody waits for this call any more. */
        void cancel(long id) {
            synchronized (McpSession.this) {
                Call c = calls.remove(id);
                if (c == null) return;
                c.gone = true;
                again();
            }
        }

        /** The ASK cards-open: from now on nothing on the screen is touched. Answered at once, with these bytes. */
        void cardsOpen(long id, byte[] answer) {
            synchronized (McpSession.this) {
                if (over || !isNew(id)) return;
                cardOpen = true;
                ear.send(McpProtocol.ANSWER, id, answer);
            }
        }

        /** The call with this id, while somebody waits for it; else null. */
        Call call(long id) {
            synchronized (McpSession.this) {
                return calls.get(id);
            }
        }

        void cardsClosed() {
            synchronized (McpSession.this) {
                cardOpen = false;
            }
        }

        private boolean isNew(long id) {
            if (id <= lastId) return false;
            lastId = id;
            return true;
        }
    }

    /** One call under way, from its ASK to its ANSWER. */
    final class Call {
        /** 16 are at work already: it only gets an answer that says so. */
        final boolean tooMany;
        private final Line of;
        private final long id;
        private boolean gone, stopped, finished;
        /** Whose it is, once that is known (see by). */
        private String run, key;

        private Call(Line of, long id, boolean tooMany) {
            this.of = of;
            this.id = id;
            this.tooMany = tooMany;
        }

        /** Whose call it is, once that was read (see ScreenCall). */
        void by(String run, String key) {
            synchronized (McpSession.this) {
                this.run = run;
                this.key = key;
                if (stopped) { // (while it was being read)
                    if (run != null || key != null) stop(run, key);
                    return;
                }
                if (run != null) add(runs, run);
                if (key != null) add(keys, key);
            }
        }

        /** Nobody waits for it any more, or it was stopped: asked before every step and right before each touch. */
        boolean gone() {
            boolean ended = false;
            synchronized (McpSession.this) {
                if (!gone) ended = of.silent();
                if (!ended) return gone || stopped;
            }
            around.released();
            return true;
        }

        /**
         * A step of it goes ahead (see McpSession.works). False: it was stopped or its session has ended, so it does nothing
         * more, and the session there is now hears nothing of it.
         */
        boolean works(String chat, String run, String key, boolean awake) {
            synchronized (McpSession.this) {
                if (gone || stopped) return false;
                McpSession.this.works(chat, run, key, awake);
                return true;
            }
        }

        /** Who asks when a step of it needs a yes, and who may give it. */
        RiskHold.Asker asker() {
            synchronized (McpSession.this) {
                return new RiskHold.Asker(of, id, run, key);
            }
        }

        /** Sends a risk one of its steps waits with; false when nobody waits for the call any more. */
        boolean risk(byte[] bytes) {
            synchronized (McpSession.this) {
                if (of.calls.get(id) != this) return false;
                of.ear.send(McpProtocol.RISK, id, bytes);
                return true;
            }
        }

        /** Sends its answer, once, and only while somebody waits for it. */
        void answer(byte[] bytes) {
            synchronized (McpSession.this) {
                if (of.calls.remove(id) == null) return;
                gone = true;
                of.ear.send(McpProtocol.ANSWER, id, bytes);
                of.again();
            }
        }

        /** Its thread is done with it. */
        void finished() {
            synchronized (McpSession.this) {
                if (tooMany || finished) return;
                finished = true;
                threads--;
            }
        }
    }
}
