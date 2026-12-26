package app.buddy.assistant;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A Claude Code session with Remote Control, running inside Buddy's Linux, so it can be continued from the
 * Claude app (Code) anywhere. Claude Code's interactive mode needs a terminal, so it runs under `script`
 * (a hidden pseudo-terminal). Buddy restarts it if it stops and resumes the same conversation.
 */
final class RemoteSession {
    enum State { OFF, STARTING, ACTIVE, ERROR }

    interface Listener {
        void onRemoteChanged();
    }

    /** Its own folder, so `--continue` resumes this conversation and never a bubble chat. */
    static final String DIR = "/root/remote";

    private static final String CLAUDE = "stty cols 100 rows 40; exec claude --remote-control \"";

    static volatile State state = State.OFF;
    static volatile String detail = "", url = null;

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final List<Listener> listeners = new ArrayList<>();
    private static Process proc;
    private static OutputStream keepOpen; // the terminal's input; closing it would end the session
    private static long lastStart;
    private static int quickFails;
    /** A start is in progress (prepare() can take a while on first run): don't begin a second one. */
    private static boolean starting;
    /** Raised by every start and stop: the threads of an earlier one change nothing any more. */
    private static int turn;
    /** One start or end at a time: a start first ends what is left of the session before. */
    private static final Object ONE = new Object();

    private RemoteSession() {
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
            if (s == State.OFF || s == State.ERROR) CoreService.release(BuddyApp.context(), CoreService.Why.REMOTE, "claude");
            else CoreService.need(BuddyApp.context(), CoreService.Why.REMOTE, "claude", BuddyApp.str(R.string.core_why_remote, "Claude Code"));
        }
        main.post(() -> {
            for (Listener l : new ArrayList<>(listeners)) l.onRemoteChanged();
        });
    }

    static synchronized boolean running() {
        return proc != null || starting;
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
        if (!Prefs.remoteSession(app)) {
            stop(); // (one an earlier process of Buddy's left running)
            return;
        }
        final int t;
        synchronized (RemoteSession.class) {
            if (proc != null || starting) return;
            if (!SetupState.planSignedIn(app, "claude")) {
                set(State.ERROR, app.getString(R.string.remote_sign_in_first));
                return;
            }
            starting = true;
            t = ++turn;
        }
        set(t, State.STARTING, app.getString(R.string.remote_starting));
        new Thread(() -> run(app, t)).start();
    }

    static void stop() {
        final Process p;
        final int t;
        synchronized (RemoteSession.class) {
            t = ++turn;
            starting = false;
            p = proc;
            proc = null;
            keepOpen = null;
        }
        new Thread(() -> {
            synchronized (ONE) {
                if (mine(t)) end(p); // (else a later start or stop does it)
            }
        }, "remote-session-off").start();
        url = null;
        quickFails = 0; // turning it off and on again starts with fresh retries
        set(t, State.OFF, ""); // (not over a start that came right after)
    }

    /**
     * The session's processes: the proot, by the command run() gives it, and the terminal in it, should the proot be
     * gone. No other session of Claude Code is started that way, in a chat or in a terminal.
     */
    private static void end(Process p) {
        Linux.end(p, new String[]{"/bin/sh", "-c", "cd " + DIR + " && exec script -qfc '" + CLAUDE},
                new String[]{"script", "-qfc", CLAUDE});
    }

    private static void run(Context app, int t) {
        try {
            Process p;
            synchronized (ONE) {
                if (!mine(t)) return;
                end(null);
                prepare(app);
                boolean resume = hasConversation(app);
                String cmd = CLAUDE + Prefs.remoteName(app) + "\"" + (resume ? " --continue" : "");
                synchronized (RemoteSession.class) {
                    if (turn != t) return; // switched off meanwhile
                    p = Linux.builder(app, "/bin/sh", "-c",
                            "cd " + DIR + " && exec script -qfc '" + cmd.replace("'", "'\\''") + "' /root/.buddy/remote.log").start();
                    starting = false;
                    proc = p;
                    keepOpen = p.getOutputStream();
                }
            }
            lastStart = System.currentTimeMillis();
            Pattern u = Pattern.compile("https://claude\\.ai/code/session_[A-Za-z0-9_]+");
            StringBuilder tail = new StringBuilder();
            try (InputStream in = p.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    tail.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                    if (tail.length() > 20000) tail.delete(0, tail.length() - 10000);
                    String plain = tail.toString().replaceAll("\u001B\\[[0-9;?]*[ -/]*[@-~]", "");
                    Matcher m = u.matcher(plain);
                    if (state != State.ACTIVE && mine(t) && (m.find() || plain.contains("/rc active"))) {
                        Matcher all = u.matcher(plain);
                        while (all.find()) url = all.group();
                        quickFails = 0;
                        set(t, State.ACTIVE, "");
                    }
                }
            }
            p.waitFor();
        } catch (Exception e) {
            set(t, State.ERROR, app.getString(R.string.remote_start_failed, e.getMessage()));
        }
        boolean wanted;
        synchronized (RemoteSession.class) {
            if (turn != t) return;
            starting = false;
            wanted = proc != null && Prefs.remoteSession(app);
            proc = null;
            keepOpen = null;
        }
        url = null;
        if (!wanted) return;
        // it stopped on its own: start again, backing off if it keeps failing right away
        if (System.currentTimeMillis() - lastStart < 30_000) quickFails++;
        if (quickFails >= 3) {
            set(t, State.ERROR, app.getString(R.string.remote_keeps_stopping));
            return;
        }
        set(t, State.STARTING, app.getString(R.string.remote_restarting));
        main.postDelayed(() -> {
            if (mine(t)) ensure(app);
        }, 3000L * (quickFails + 1));
    }

    /** First-run answers, folder trust and the phone tools, so the hidden terminal never waits on a question. */
    private static void prepare(Context app) throws Exception {
        if (!McpServer.ready(10_000)) throw new Exception(McpServer.noPort(app)); // (its agent shows the token there)
        String url = "http://127.0.0.1:" + McpServer.PORT + "/mcp";
        // (the token comes in on its input, so it is on no command line)
        String out = Linux.exec(app, null, "set -e; cat > /tmp/buddy-auth.$$; trap 'rm -f /tmp/buddy-auth.$$' EXIT; command -v script >/dev/null || " + Linux.apk(120) + "add -q util-linux-misc; mkdir -p " + DIR + ";"
                + " f=/root/.claude.json; [ -s $f ] || echo '{}' > $f;"
                + " jq --arg d " + DIR + " --arg u " + url + " --rawfile a /tmp/buddy-auth.$$"
                + " '.hasCompletedOnboarding=true | .theme=(.theme // \"dark\") | .fullscreenUpsellSeenCount=99"
                + " | .hasSeenAutoDefaultNotice=true | .projects[$d].hasTrustDialogAccepted=true"
                + " | .projects[$d].hasCompletedProjectOnboarding=true"
                + " | .mcpServers.phone={type:\"http\", url:$u, headers:{Authorization:$a}}' $f > /tmp/claude.json"
                + " && cat /tmp/claude.json > $f && echo PREP_OK", "Bearer " + Prefs.token(app), 300);
        if (!out.contains("PREP_OK")) throw new Exception(Linux.lockNote(app, out.trim()));
    }

    private static boolean hasConversation(Context app) {
        File d = new File(Linux.root(app), "root/.claude/projects/-root-remote");
        String[] f = d.list((dir, name) -> name.endsWith(".jsonl"));
        return f != null && f.length > 0;
    }
}
