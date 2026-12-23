package app.buddy.assistant;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The risky steps that wait for Buddy Code's answer, each with the thread that is about to take it. An answer counts once,
 * for the one risk it names, and only from the run or session that asked, over the connection it asked on. Nobody else
 * lets a step go ahead: without an answer it ends after 10 minutes, and before that as soon as its call does (cancelled,
 * stopped, the session over), which McpSession says.
 *
 * Between the question and the answer the screen goes on. What the target said as the question went out is kept, and the
 * step goes ahead only if the target still says it (same).
 *
 * Plain Java with nothing of Android in it, so tools/risk-hold-test.sh runs it on a computer.
 */
final class RiskHold {
    static final long TTL_MS = 10 * 60_000;
    /** How often a waiting step looks whether anybody still wants it. */
    private static final long LOOK_MS = 250;
    /** What the agent is told of a step nobody answered for. */
    static final String TOO_LATE = "DENIED: nobody answered in time, so this step was not done. Don't retry it; ask the user what they want.";

    /** Who asked: the connection (McpSession.Line) with the call's id, and its run or its session outside Buddy (ScreenCall). */
    static final class Asker {
        private final Object line;
        private final long call;
        private final String run, key;

        Asker(Object line, long call, String run, String key) {
            this.line = line;
            this.call = call;
            this.run = run;
            this.key = key;
        }

        private boolean same(Asker o) {
            return line == o.line && call == o.call && equal(run, o.run) && equal(key, o.key);
        }

        private static boolean equal(String a, String b) {
            return a == null ? b == null : a.equals(b);
        }
    }

    /** What became of the question. */
    static final class Answer {
        /** The step may go ahead, if its target is still the one that was asked about. */
        final boolean go;
        /** With a go: how Buddy Code says it was approved (Risk.by). Else: what the agent is told. */
        final String said;

        private Answer(boolean go, String said) {
            this.go = go;
            this.said = said;
        }
    }

    private static final class Held {
        final Asker by;
        Answer answer;

        Held(Asker by) {
            this.by = by;
        }
    }

    private final RunControl.Clock clock;
    /** By the risk's number (guarded by itself). */
    private final Map<String, Held> held = new HashMap<>();

    RiskHold(RunControl.Clock clock) {
        this.clock = clock;
    }

    /** From here on an answer to this risk is taken. Before the question goes out, as the answer may be quick. */
    void park(String risk, Asker by) {
        synchronized (held) {
            held.put(risk, new Held(by));
        }
    }

    /**
     * Buddy Code's answer (any thread; doesn't wait). said: see Answer. False: no such risk waits, or it isn't for whoever
     * this comes from, and then the one that waits goes on waiting.
     */
    boolean answer(String risk, Asker from, boolean go, String said) {
        synchronized (held) {
            Held h = held.get(risk);
            if (h == null || h.answer != null || !h.by.same(from)) return false;
            h.answer = new Answer(go, said);
            held.notifyAll();
            return true;
        }
    }

    /**
     * Waits for the answer (the step's own thread), after which the risk is gone. ended: what the agent is told when
     * nobody wants the step any more, else null; that is asked last, so an answer never outruns a Stop.
     */
    Answer await(String risk, Supplier<String> ended) throws InterruptedException {
        long until = clock.now() + TTL_MS;
        try {
            while (true) {
                Held h;
                Answer a;
                synchronized (held) {
                    h = held.get(risk);
                    a = h == null ? null : h.answer;
                }
                String why = ended.get(); // (not under the lock: it asks others)
                if (why != null) return new Answer(false, why);
                if (a != null) return a;
                long left = until - clock.now();
                if (h == null || left <= 0) return new Answer(false, TOO_LATE);
                synchronized (held) {
                    if (h.answer == null) clock.await(held, Math.min(left, LOOK_MS));
                }
            }
        } finally {
            synchronized (held) {
                held.remove(risk);
            }
        }
    }

    // ------------------------------------------------------------------ is it still what was asked about

    // Risk.seen's parts, with U+0000 between them. A link has only one: itself.
    private static final int APP = 1, LABEL = 2, ROW = 3, FIELD = 4, PARTS = 5;

    /** A time of day, as beside the messages of a chat: it changes by itself. */
    private static final Pattern TIME = Pattern.compile("(?<![\\p{Nd}\\p{Sc}.,:])(?:[01]?[0-9]|2[0-4]):[0-5][0-9](?![\\p{Nd}\\p{Sc}:]|[.,]\\p{Nd})");

    /**
     * Does the target still say what it said? Every character counts, except, for a risk that is just a send (it can't
     * pay, buy or delete), the times of day in the texts beside the button. null: it is gone.
     */
    static boolean same(String was, String now, boolean justASend) {
        if (was == null || now == null) return false;
        if (was.equals(now)) return true;
        String[] a = was.split("\0", -1), b = now.split("\0", -1);
        if (!justASend || a.length != PARTS || b.length != PARTS) return false;
        a[ROW] = TIME.matcher(a[ROW]).replaceAll(":");
        b[ROW] = TIME.matcher(b[ROW]).replaceAll(":");
        return java.util.Arrays.equals(a, b);
    }

    /**
     * Is this what the card will say? It has the button's label, cut where it is long, and what was in the field; both were
     * read a moment before the rest, and the screen may have changed in between. null: none.
     */
    static boolean shows(String seen, String label, String draft) {
        String[] p = seen == null ? new String[0] : seen.split("\0", -1);
        if (p.length != PARTS) return false;
        String l = label == null ? "" : label;
        boolean cut = l.endsWith("…") && p[LABEL].startsWith(l.substring(0, l.length() - 1));
        return (cut || p[LABEL].equals(l)) && p[FIELD].equals(draft == null ? "" : draft.replace('\0', ' '));
    }

    /** The window the target is in, and its app. */
    static int window(String seen) {
        return Integer.parseInt(seen.substring(0, seen.indexOf('\0')));
    }

    static String app(String seen) {
        return seen.split("\0", -1)[APP];
    }
}
