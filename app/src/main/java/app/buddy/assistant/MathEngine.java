package app.buddy.assistant;

import org.scilab.forge.jlatexmath.TeXConstants;
import org.scilab.forge.jlatexmath.TeXFormula;
import org.scilab.forge.jlatexmath.TeXIcon;

/**
 * Lays out formulas (issue #110) with the formula engine (JLaTeXMath, third_party/jlatexmath) on one worker thread,
 * never on the screen's thread: the engine's own state isn't safe to share, and a formula from a reply (and through
 * it, from a web page) may take it a long time. Each formula has a deadline (the engine's start a longer one): a
 * worker past it is left behind and that formula counts as failed. Interrupting can't stop the engine, so the rest
 * wait until the worker left behind has finished; then a new worker carries on with them. After three left behind,
 * one still busy ten deadlines after it was left behind, or when the engine can't start, formulas stay as written for
 * the rest of the run.
 *
 * No Android here, so tools can run it on a computer: results go out through the given executor (the main thread's
 * Handler in the app).
 */
final class MathEngine {
    /** A formula the engine could not lay out: its own message (as it gave it), or null (refused, too big, too slow). */
    static final class Failed {
        final String message;

        Failed(String message) {
            this.message = message;
        }
    }

    interface Listener {
        /** A formula is done: a TeXIcon or Failed. Called through the executor given to the engine. */
        void done(String key, Object result);
    }

    /** Formulas are laid out at this size in pixels, and drawn scaled to the text's size. */
    static final float SIZE = 100f;
    /** Bigger than this (in ems) is never drawn: \rule{100000cm}{…} and the like. */
    private static final float MAX_WIDTH_EM = 400, MAX_HEIGHT_EM = 100;
    private static final int CACHE = 300, MAX_LEFT_BEHIND = 3;

    private final Runnable start;
    private final java.util.concurrent.Executor deliver;
    private final Listener listener;
    private final long startLimit, limit;
    private final java.util.LinkedHashMap<String, Object> cache = new java.util.LinkedHashMap<String, Object>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<String, Object> eldest) {
            return size() > CACHE;
        }
    };
    /** Asked for and not done yet (queued, or being laid out). */
    private final java.util.Set<String> pending = new java.util.HashSet<>();
    private final java.util.concurrent.LinkedBlockingDeque<String> queue = new java.util.concurrent.LinkedBlockingDeque<>();
    private Worker worker;
    /** A worker left behind that is still in the engine (no other worker runs until it is out), and since when. */
    private Worker behind;
    private long behindSince;
    private Thread watchdog;
    private int leftBehind;
    private boolean off;
    /** The engine has started (its fonts and tables are loaded); only ever once per run. */
    private volatile boolean started;

    /**
     * start runs on the worker before its first formula (the engine's own start); then each formula has limitMs, and
     * the start startLimitMs.
     */
    MathEngine(Runnable start, java.util.concurrent.Executor deliver, Listener listener, long startLimitMs, long limitMs) {
        this.start = start;
        this.deliver = deliver;
        this.listener = listener;
        this.startLimit = startLimitMs;
        this.limit = limitMs;
    }

    /** "D" or "T" (display or in-line style) and the tex as the engine gets it (MathText.forEngine). */
    static String key(String tex, boolean display) {
        return (display ? "D" : "T") + tex;
    }

    /** The finished result for key (a TeXIcon or Failed), or null when it isn't done (or no longer remembered). */
    synchronized Object result(String key) {
        Object r = cache.get(key);
        return r == null && off ? new Failed(null) : r;
    }

    /** Lays the formula out unless it is done or on its way; the listener hears when it is done. */
    synchronized void request(String key) {
        if (off || cache.containsKey(key) || !pending.add(key)) return;
        queue.add(key);
        notifyAll(); // (the watchdog waits while there is nothing to do)
        if (worker == null && behind == null) {
            worker = new Worker();
            worker.start();
        }
        if (watchdog == null) {
            watchdog = new Thread(this::watch, "Buddy formulas watch");
            watchdog.setDaemon(true);
            watchdog.start();
        }
    }

    private void finish(String key, Object result) {
        synchronized (this) {
            if (!pending.remove(key)) return; // (already counted as failed)
            cache.put(key, result);
        }
        deliver.execute(() -> listener.done(key, result));
    }

    private Object build(String key) {
        try {
            // (true values: no margin of 0.18 em around the box, which MathRender would otherwise draw the formula
            // shifted by, low and to the right, its end cut off: issue #126; MathRender keeps its own small margin)
            TeXIcon icon = new TeXFormula(key.substring(1)).new TeXIconBuilder()
                    .setStyle(key.charAt(0) == 'D' ? TeXConstants.STYLE_DISPLAY : TeXConstants.STYLE_TEXT)
                    .setSize(SIZE).setTrueValues(true).build();
            if (icon.getTrueIconWidth() > MAX_WIDTH_EM * SIZE || icon.getTrueIconHeight() > MAX_HEIGHT_EM * SIZE
                    || !(icon.getTrueIconWidth() >= 0) || !(icon.getTrueIconHeight() >= 0)) return new Failed(null);
            return icon;
        } catch (Throwable t) { // the engine's own words; it throws more than ParseException (and may run out of stack)
            String m = t.getMessage();
            return new Failed(m != null && !m.trim().isEmpty() ? m.trim() : t.toString());
        }
    }

    private final class Worker extends Thread {
        volatile String job;
        volatile long since;
        volatile boolean starting;

        Worker() {
            super(null, null, "Buddy formulas", 16L << 20); // a deep formula needs a deep stack
            setDaemon(true);
            setPriority(Thread.MIN_PRIORITY);
        }

        private boolean current() {
            synchronized (MathEngine.this) {
                return worker == this;
            }
        }

        @Override
        public void run() {
            try {
                work();
            } finally {
                retired(this);
            }
        }

        private void work() {
            if (!started) {
                since = System.nanoTime();
                starting = true;
                try {
                    start.run();
                    started = true;
                } catch (Throwable t) {
                    stop();
                    return;
                }
                starting = false;
            }
            while (current()) {
                String key;
                try {
                    key = queue.poll(30, java.util.concurrent.TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    return;
                }
                if (key == null) continue;
                since = System.nanoTime();
                job = key;
                Object r = build(key);
                job = null;
                if (!current()) return; // left behind: its formula already counts as failed
                finish(key, r);
            }
        }
    }

    /** A worker has ended: when it was the one left behind, a new one carries on with what is waiting. */
    private synchronized void retired(Worker w) {
        if (worker == w) worker = null;
        if (behind == w) behind = null;
        if (!off && worker == null && behind == null && !queue.isEmpty()) {
            worker = new Worker();
            worker.start();
        }
    }

    /**
     * Every 100 ms while there is work (and waiting while there is none): a worker past its deadline is left behind,
     * and one left behind that is still busy ten deadlines later turns formulas off.
     */
    private void watch() {
        while (true) {
            try {
                synchronized (this) {
                    while (!off && pending.isEmpty()) wait();
                }
                Thread.sleep(100);
            } catch (InterruptedException e) {
                return;
            }
            Worker w, b;
            long bs;
            synchronized (this) {
                if (off) return;
                w = worker;
                b = behind;
                bs = behindSince;
            }
            if (w == null) {
                if (b != null && (System.nanoTime() - bs) / 1_000_000 > 10 * limit) stop();
                continue;
            }
            String job = w.job;
            boolean starting = w.starting;
            if (!starting && job == null) continue;
            if ((System.nanoTime() - w.since) / 1_000_000 <= (starting ? startLimit : limit)) continue;
            if (job != null && job != w.job) continue; // (it just moved on)
            leaveBehind(w, job, starting);
        }
    }

    private void leaveBehind(Worker w, String job, boolean starting) {
        synchronized (this) {
            if (worker != w) return;
            worker = null;
            behind = w; // (the next worker starts when this one is out of the engine: see retired)
            behindSince = System.nanoTime();
            leftBehind++;
        }
        w.interrupt();
        if (job != null) finish(job, new Failed(null));
        if (starting || leftBehind >= MAX_LEFT_BEHIND) stop();
    }

    /** No more formulas this run: what is waiting fails (and shows as written). */
    private void stop() {
        java.util.List<String> waiting = new java.util.ArrayList<>();
        synchronized (this) {
            off = true;
            worker = null;
            queue.drainTo(waiting);
            notifyAll();
        }
        for (String k : waiting) finish(k, new Failed(null));
    }
}
