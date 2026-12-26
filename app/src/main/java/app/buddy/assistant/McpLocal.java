package app.buddy.assistant;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * The user's MCP servers that run as a command (issue #43): one process each in Buddy's Linux, for all chats. It
 * starts when a chat's run asks for it (before its agent does, see warm_servers in linux/buddy-run), never with Buddy,
 * and ends after a while without a request, or at once when the server is switched off, changed or removed. McpStdio
 * talks to it.
 */
final class McpLocal {
    enum State { STOPPED, STARTING, RUNNING, FAILED }

    private static final long IDLE_MS = 10 * 60_000;
    /** A tool may take long: as long as one of a server with an address (McpServers.relay). */
    private static final long ANSWER_MS = 10 * 60_000;
    /** npx and uvx download the server the first time, and again when their cache was cleared. */
    private static final long START_MS = 10 * 60_000;
    /** One that ends sooner than this has failed; after GIVE_UP in a row it isn't started again by itself. */
    private static final long QUICK_MS = 30_000;
    private static final int GIVE_UP = 3;

    /** The name each process carries on its command line (then the server's, and a number of its own), to end it by. */
    private static final String MARK = "buddy-mcp:";
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final Map<String, McpLocal> all = new HashMap<>();
    private static boolean cleaned;
    /** The screen that shows how they stand (any thread calls it), or null. */
    static volatile Runnable listener;

    private final String id;
    /** The process, also while it starts. This and what follows: under this object's lock. */
    private Run run;
    /** Under way: whoever needs the server waits for it. */
    private Start start;
    private int quickFails;
    private String error = "";
    /** The last process on its way out: the next one waits for it, as both may want the same file. */
    private Thread ending;
    /** Raised by every stop: a start from before it changes nothing any more. */
    private int turn;

    private McpLocal(String id) {
        this.id = id;
    }

    private static McpLocal of(String id) {
        synchronized (all) {
            McpLocal l = all.get(id);
            if (l == null) all.put(id, l = new McpLocal(id));
            return l;
        }
    }

    static State state(String id) {
        McpLocal l = of(id);
        synchronized (l) {
            if (l.start != null) return State.STARTING;
            if (l.run != null && !l.run.stdio.over()) return State.RUNNING;
            return l.error.isEmpty() ? State.STOPPED : State.FAILED;
        }
    }

    /** Why it stopped by itself or didn't start, in its own words; "" when it didn't. */
    static String error(String id) {
        McpLocal l = of(id);
        synchronized (l) {
            return l.error;
        }
    }

    private static void changed() {
        Runnable r = listener;
        if (r != null) r.run();
    }

    // ------------------------------------------------------------ for the agents

    /** An agent's request (see McpServers.relay). client: what tells it from the other agents. */
    static McpStdio.Answer relay(String id, String method, byte[] body, String client) {
        final McpLocal l = of(id);
        return McpStdio.answer(method, body, client, ANSWER_MS, McpServer.CALLER_GONE.get(), new McpStdio.Source() {
            @Override
            public McpStdio get(BooleanSupplier gone) throws IOException {
                return l.running(gone);
            }

            @Override
            public McpStdio now() {
                synchronized (l) {
                    return l.run == null ? null : l.run.stdio;
                }
            }
        });
    }

    private McpStdio running(BooleanSupplier gone) throws IOException {
        Start s;
        synchronized (this) {
            if (start == null) {
                if (run != null && !run.stdio.over()) return run.stdio;
                if (quickFails >= GIVE_UP) throw new IOException("The MCP server \"" + id + "\" failed " + GIVE_UP
                        + " times in a row, so Buddy doesn't start it again until the user checks it in Settings → MCP servers. " + error);
                start = new Start(turn);
                start.start();
            }
            s = start;
        }
        changed();
        try {
            while (s.isAlive()) {
                s.join(1000);
                if (gone != null && gone.getAsBoolean()) throw new IOException("Cancelled."); // (the start goes on: the next call needs it)
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Cancelled.");
        }
        if (s.failed != null) throw new IOException("The MCP server \"" + id + "\" didn't start: " + s.failed);
        return s.stdio;
    }

    private final class Start extends Thread {
        final int mine;
        volatile String failed;
        volatile McpStdio stdio;

        Start(int turn) {
            super("mcp-start");
            mine = turn;
        }

        @Override
        public void run() {
            Run r = null;
            String why = null;
            try {
                McpServers.S s;
                synchronized (McpServers.class) {
                    s = McpServers.runnable(id);
                }
                if (s == null) throw new IOException("It is switched off in Buddy.");
                Context c = BuddyApp.context();
                Map<String, String> env = McpServers.env(c, s);
                clean();
                waitForEnd();
                synchronized (McpLocal.this) {
                    if (turn != mine) throw new IOException("It was switched off or changed.");
                    r = new Run(c, id, s.command, s.folder, env, null, McpLocal.this);
                    r.turn = mine;
                    McpLocal.this.run = r;
                }
                r.stdio.open(START_MS, null);
            } catch (Exception e) {
                why = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            synchronized (McpLocal.this) {
                if (turn == mine) {
                    if (why == null) {
                        if (McpLocal.this.run == r) error = ""; // (else it ended right after: that is its error)
                    } else failed(r, why, true);
                } else if (why == null) why = "It was switched off or changed.";
                if (start == this) start = null;
            }
            if (why != null && r != null) r.stop(why);
            stdio = r == null ? null : r.stdio;
            failed = why;
            if (why == null) watchIdle(r);
            changed();
        }
    }

    /** Holding the lock. r: the process that failed, counted once; null when there was none to start. */
    private void failed(Run r, String why, boolean quick) {
        if (r != null && r.counted) return;
        if (r != null) r.counted = true;
        if (run == r) run = null;
        error = why;
        quickFails = quick ? quickFails + 1 : 0;
    }

    /** The process r ended by itself. */
    private void ended(Run r, String why) {
        synchronized (this) {
            if (turn != r.turn) return; // switched off, changed or removed meanwhile
            failed(r, why, (System.nanoTime() - r.began) / 1_000_000 < QUICK_MS);
        }
        r.stop(why); // (what it started may go on)
        changed();
    }

    private void waitForEnd() throws InterruptedException {
        Thread t;
        synchronized (this) {
            t = ending;
        }
        if (t != null) t.join(8000);
    }

    /** Ends r once nobody asked it anything for IDLE_MS. */
    private void watchIdle(Run r) {
        long left = r.stdio.closeIfIdle(IDLE_MS);
        if (left > 0) {
            if (!r.stdio.over()) main.postDelayed(() -> watchIdle(r), left + 500);
            return;
        }
        synchronized (this) {
            if (run == r) {
                run = null;
                quickFails = 0;
            }
        }
        r.stop("");
        changed();
    }

    /** Ends it at once; what waits for an answer hears why. After this it may start afresh. */
    static void stop(String id, String why) {
        McpLocal l = of(id);
        Run r;
        synchronized (l) {
            l.turn++;
            l.start = null;
            l.quickFails = 0;
            l.error = "";
            r = l.run;
            l.run = null;
        }
        if (r != null) r.stop(why);
        changed();
    }

    /** Ends what an earlier process of Buddy's left running: once, before the first start. Takes seconds if there is any. */
    static void clean() {
        synchronized (MARK) {
            if (cleaned) return;
            Linux.end(null, new String[]{"/bin/sh", "-c", McpStdio.START, MARK});
            cleaned = true;
        }
    }

    // ------------------------------------------------------------ one process

    private static final class Run {
        final McpStdio stdio;
        final long began = System.nanoTime();
        private final Process process;
        private final String id, mark;
        private boolean stopped;
        /** These two: under its McpLocal's lock. */
        int turn;
        boolean counted;

        /** owner: null for a check. Quick, but not for the main thread. */
        Run(Context c, String id, List<String> command, String folder, Map<String, String> env, Consumer<String> shown,
            McpLocal owner) throws IOException {
            if (!Linux.installed(c)) throw new IOException(c.getString(R.string.helper_linux_missing));
            this.id = id;
            mark = MARK + id + ":" + UUID.randomUUID();
            List<String> all = new ArrayList<>(Arrays.asList("/bin/sh", "-c", McpStdio.START, mark, folder.isEmpty() ? "." : folder,
                    String.valueOf(env.size())));
            all.addAll(command);
            ProcessBuilder b = Linux.builder(c, all.toArray(new String[0]));
            b.redirectErrorStream(false); // stdout is the protocol's alone
            process = b.start();
            StringBuilder values = new StringBuilder();
            for (Map.Entry<String, String> e : env.entrySet()) values.append(e.getKey()).append('=').append(e.getValue()).append('\n');
            stdio = new McpStdio(process.getInputStream(), process.getErrorStream(), process.getOutputStream(), values.toString(),
                    env.values(), shown, why -> {
                if (owner != null) owner.ended(this, why);
            });
        }

        /** Whoever waits hears why; then the process goes, with all it started. */
        void stop(String why) {
            stdio.close(why);
            synchronized (this) {
                if (stopped) return;
                stopped = true;
            }
            Thread t = new Thread(() -> Linux.end(process, new String[]{"/bin/sh", "-c", McpStdio.START, mark}), "mcp-end");
            t.start();
            McpLocal l = of(id);
            synchronized (l) {
                l.ending = t;
            }
        }
    }

    // ------------------------------------------------------------ a check from Settings

    /** Starts a command to see that it works and what it offers, before it is saved. The process ends with the check. */
    static final class Check {
        private final String id, folder;
        private final List<String> command;
        private final Map<String, String> env;
        private final Consumer<String> shown;
        private volatile boolean cancelled;

        /** shown: its last lines, whenever it says something (from any thread). */
        Check(String id, List<String> command, String folder, Map<String, String> env, Consumer<String> shown) {
            this.id = id;
            this.command = command;
            this.folder = folder;
            this.env = env;
            this.shown = shown;
        }

        void cancel() {
            cancelled = true;
        }

        boolean cancelled() {
            return cancelled;
        }

        /** Its tools. Throws with the server's own words. Up to START_MS: not on the main thread. */
        JSONArray run(Context c) throws Exception {
            // Buddy Code would be put to sleep in the middle of a download once the user looks elsewhere
            String key = "mcp " + UUID.randomUUID();
            CoreService.need(c, CoreService.Why.INSTALL, key, c.getString(R.string.core_why_mcp));
            Run r = null;
            try {
                clean();
                stop(id, "The user is checking this server in Settings."); // (two at once could be in each other's way)
                of(id).waitForEnd();
                if (cancelled) throw new IOException("Cancelled.");
                r = new Run(c, id, command, folder, env, shown, null);
                final McpStdio stdio = r.stdio;
                stdio.open(START_MS, () -> cancelled);
                return McpServers.tools((method, params) -> stdio.ask(method, params, 60_000, () -> cancelled));
            } finally {
                if (r != null) r.stop("");
                CoreService.release(c, CoreService.Why.INSTALL, key);
            }
        }
    }
}
