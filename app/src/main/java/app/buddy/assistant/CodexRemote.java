package app.buddy.assistant;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * A Codex session with remote control: Codex's app-server inside Buddy's Linux, so Codex here can be used from the
 * ChatGPT app (Codex) on this phone or on a computer, with the phone tools. It runs linux/codex-remote, which also hands
 * out pairing codes: pairing has to run in the server's own proot (its socket path is too long for Android, so proot
 * moves it where only that proot finds it). Codex's own background service can't run under proot (it needs the boot
 * time, which Android hides), so Buddy runs the server itself and restarts it if it stops.
 */
final class CodexRemote {
    /** READY: the server answers on the phone, but isn't connected to ChatGPT (yet, or any more). ACTIVE: it is. */
    enum State { OFF, STARTING, READY, ACTIVE, ERROR }

    interface Listener {
        void onCodexRemoteChanged();
    }

    static volatile State state = State.OFF;
    static volatile String detail = "";

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final List<Listener> listeners = new ArrayList<>();
    private static Process proc;
    private static OutputStream commands; // the script's input: one command per line; closing it ends the session
    private static long lastStart;
    private static int quickFails;
    private static boolean starting;
    /** Raised by every start and stop: the threads of an earlier one change nothing any more. */
    private static int turn;
    /** One start or end at a time: a start first ends what is left of the session before. */
    private static final Object ONE = new Object();
    /** Who waits for the pairing code asked for last, and its time limit. */
    private static BiConsumer<JSONObject, String> pairDone;
    private static final Runnable pairTimeout = () -> paired(null, "no answer");

    /** What a run of the script has said so far. ChatGPT may be connected before the server answers here. */
    static final class Said {
        boolean ready, connected;

        /** Whether the line was about that. Codex logs "… next_status=Connected", Connecting, Errored or Disabled. */
        boolean read(String line) {
            int at = line.indexOf("next_status=");
            if (at >= 0) connected = line.startsWith("Connected", at + 12);
            else if (line.startsWith("BUDDY_READY")) ready = true;
            else return false;
            return true;
        }

        State state() {
            return !ready ? State.STARTING : connected ? State.ACTIVE : State.READY;
        }
    }

    private CodexRemote() {
    }

    /** It runs, or is about to: Codex's files are in use. */
    static boolean running() {
        return state == State.STARTING || state == State.READY || state == State.ACTIVE;
    }

    static void addListener(Listener l) {
        listeners.add(l);
    }

    static void removeListener(Listener l) {
        listeners.remove(l);
    }

    private static void set(State s, String d) {
        state = s;
        detail = d == null ? "" : d;
        if (Edition.ON_DEMAND_SERVICE) { // on until it is stopped or gives up (a restart of its own counts as on)
            if (s == State.OFF || s == State.ERROR) CoreService.release(BuddyApp.context(), CoreService.Why.REMOTE, "codex");
            else CoreService.need(BuddyApp.context(), CoreService.Why.REMOTE, "codex", BuddyApp.str(R.string.core_why_remote, "Codex"));
        }
        main.post(() -> {
            for (Listener l : new ArrayList<>(listeners)) l.onCodexRemoteChanged();
        });
    }

    private static synchronized boolean mine(int t) {
        return turn == t;
    }

    /** From a start's own thread: nothing once it was stopped. */
    private static synchronized void set(int t, State s, String d) {
        if (turn == t) set(s, d);
    }

    /** Start if switched on and not running (called on service start and from Settings). */
    static void ensure(Context c) {
        final Context app = c.getApplicationContext();
        if (!Prefs.codexRemote(app)) {
            stop(); // (one an earlier process of Buddy's left running)
            return;
        }
        final int t;
        synchronized (CodexRemote.class) {
            if (proc != null || starting) return;
            if (!SetupState.planSignedIn(app, "codex")) {
                set(State.ERROR, app.getString(R.string.setup_set_up_first, "Codex"));
                return;
            }
            starting = true;
            t = ++turn;
        }
        set(t, State.STARTING, "");
        new Thread(() -> run(app, t)).start();
    }

    static void stop() {
        final Process p;
        final int t;
        OutputStream o;
        synchronized (CodexRemote.class) {
            t = ++turn;
            starting = false;
            p = proc;
            o = commands;
            proc = null;
            commands = null;
        }
        if (o != null) {
            try {
                o.close();
            } catch (IOException ignored) {
            }
        }
        new Thread(() -> {
            synchronized (ONE) {
                if (mine(t)) end(p); // (else a later start or stop does it)
            }
        }, "codex-remote-off").start();
        quickFails = 0; // turning it off and on again starts with fresh retries
        paired(null, "stopped");
        set(t, State.OFF, ""); // (not over a start that came right after)
    }

    /** The script with the server it started: by its command, which only this session has. */
    private static void end(Process p) {
        Linux.end(p, new String[]{"/bin/sh", "/root/bin/codex-remote", ""});
    }

    private static void run(Context app, int t) {
        String prev = "", last = ""; // its last two lines, for the error
        Said said = new Said();
        try {
            Process p;
            synchronized (ONE) {
                if (!mine(t)) return;
                end(null);
                if (!McpServer.ready(10_000)) throw new Exception(McpServer.noPort(app)); // (its agent shows the token there)
                Helper.sync(app);
                synchronized (CodexRemote.class) {
                    if (turn != t) return; // switched off meanwhile
                    p = Linux.builder(app, "/bin/sh", "/root/bin/codex-remote", "-").start();
                    p.getOutputStream().write((Prefs.token(app) + "\n").getBytes(StandardCharsets.UTF_8));
                    p.getOutputStream().flush();
                    starting = false;
                    proc = p;
                    commands = p.getOutputStream();
                }
            }
            lastStart = System.currentTimeMillis();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    line = line.replaceAll("\u001B\\[[0-9;?]*[ -/]*[@-~]", "").trim();
                    // Codex warns that bubblewrap is missing on every start; its sandbox can't run under proot anyway
                    if (line.isEmpty() || line.contains("bubblewrap")) continue;
                    if (line.startsWith("BUDDY_PAIR ")) {
                        paired(line.substring(11), null);
                    } else if (line.startsWith("BUDDY_PAIR_ERROR ")) {
                        paired(null, line.substring(17));
                    } else if (said.read(line)) {
                        if (said.ready) quickFails = 0;
                        if (state != said.state()) set(t, said.state(), "");
                    } else {
                        prev = last;
                        last = line;
                    }
                }
            }
            p.waitFor();
        } catch (Exception e) {
            set(t, State.ERROR, app.getString(R.string.remote_start_failed, e.getMessage()));
        }
        if (mine(t)) paired(null, (prev + " " + last).trim());
        boolean wanted;
        synchronized (CodexRemote.class) {
            if (turn != t) return;
            starting = false;
            wanted = proc != null && Prefs.codexRemote(app);
            proc = null;
            commands = null;
        }
        if (!wanted) return;
        // it stopped on its own: start again, backing off if it keeps failing right away, or never gets to answer
        if (!said.ready || System.currentTimeMillis() - lastStart < 30_000) quickFails++;
        if (quickFails >= 3) {
            set(t, State.ERROR, app.getString(R.string.codex_keeps_stopping, (prev + " " + last).trim()));
            return;
        }
        set(t, State.STARTING, "");
        main.postDelayed(() -> {
            if (mine(t)) ensure(app);
        }, 3000L * (quickFails + 1));
    }

    /**
     * Asks the running server for a pairing code, for ChatGPT on a phone or a computer. done runs on the main thread
     * with the answer (manualPairingCode, expiresAt in seconds…) or, when that failed, null and the reason.
     */
    static void pair(BiConsumer<JSONObject, String> done) {
        OutputStream o;
        synchronized (CodexRemote.class) {
            o = commands;
            if (o == null || state != State.READY && state != State.ACTIVE) {
                main.post(() -> done.accept(null, "not running"));
                return;
            }
            pairDone = done;
        }
        main.removeCallbacks(pairTimeout);
        main.postDelayed(pairTimeout, 60_000);
        new Thread(() -> {
            try {
                synchronized (o) {
                    o.write("pair\n".getBytes(StandardCharsets.UTF_8));
                    o.flush();
                }
            } catch (IOException e) {
                paired(null, e.getMessage());
            }
        }).start();
    }

    private static void paired(String json, String error) {
        BiConsumer<JSONObject, String> d;
        synchronized (CodexRemote.class) {
            d = pairDone;
            pairDone = null;
        }
        if (d == null) return;
        main.removeCallbacks(pairTimeout);
        JSONObject code = null;
        String why = error;
        if (json != null) {
            try {
                code = new JSONObject(json);
                if (code.optString("manualPairingCode").isEmpty()) {
                    code = null;
                    why = json;
                }
            } catch (Exception e) {
                why = json;
            }
        }
        final JSONObject c = code;
        final String w = why == null || why.isEmpty() ? "?" : why;
        main.post(() -> d.accept(c, w));
    }
}
