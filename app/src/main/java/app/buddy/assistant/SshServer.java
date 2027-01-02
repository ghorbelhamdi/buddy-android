package app.buddy.assistant;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An SSH server (OpenSSH) inside Buddy's Linux, so Termux can sign in to it with a key. It listens on 127.0.0.1
 * only, so only apps on this phone reach it. A key gets in once: Settings copies a Termux command with a one-time
 * code, and the command posts its public key to the local server (POST /ssh-key). Buddy restarts the server if it
 * stops. Dropbear can't be used: it re-executes itself through a file descriptor, which proot doesn't support.
 */
final class SshServer {
    enum State { OFF, STARTING, ACTIVE, ERROR }

    interface Listener {
        void onSshChanged();
    }

    static final int PORT = Edition.SSH_PORT;
    private static final String CONFIG = "/etc/buddy/sshd_config";
    /** How long a copied command's code works. */
    private static final long CODE_MS = 10 * 60_000;
    private static final Pattern KEY = Pattern.compile("((?:ssh-ed25519|ssh-rsa|ecdsa-sha2-nistp(?:256|384|521)"
            + "|sk-ssh-ed25519@openssh\\.com|sk-ecdsa-sha2-nistp256@openssh\\.com) [A-Za-z0-9+/]+={0,3})(?: ([^\\r\\n]*))?");

    static volatile State state = State.OFF;
    static volatile String detail = "";

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final List<Listener> listeners = new ArrayList<>();
    private static Context app;
    private static Process proc;
    private static long lastStart;
    private static int quickFails;
    private static boolean starting;
    /** Raised by every start and stop: the threads of an earlier one change nothing any more. */
    private static int turn;
    /** One start or end at a time: a start first ends what is left of the session before. */
    private static final Object ONE = new Object();
    private static String code;
    private static long codeUntil;

    private SshServer() {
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
            if (s == State.OFF || s == State.ERROR) CoreService.release(BuddyApp.context(), CoreService.Why.SSH, "ssh");
            else CoreService.need(BuddyApp.context(), CoreService.Why.SSH, "ssh", BuddyApp.str(R.string.core_why_ssh));
        }
        main.post(() -> {
            for (Listener l : new ArrayList<>(listeners)) l.onSshChanged();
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
        final int t;
        synchronized (SshServer.class) {
            app = c.getApplicationContext();
        }
        if (!Prefs.sshServer(app)) {
            stop(); // (one an earlier process of Buddy's left running)
            return;
        }
        synchronized (SshServer.class) {
            if (proc != null || starting) return;
            if (!Linux.installed(app)) {
                set(State.ERROR, app.getString(R.string.helper_linux_missing));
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
        synchronized (SshServer.class) {
            t = ++turn;
            starting = false;
            p = proc;
            proc = null;
            code = null;
        }
        new Thread(() -> {
            synchronized (ONE) {
                if (mine(t)) end(p); // (else a later start or stop does it)
            }
        }, "ssh-off").start();
        quickFails = 0; // turning it off and on again starts with fresh retries
        set(t, State.OFF, ""); // (not over a start that came right after)
    }

    /** The server with its connections: the proot, by the command run() gives it, and sshd's own name, should the proot be gone. */
    private static void end(Process p) {
        Linux.end(p, new String[]{"/usr/sbin/sshd", "-D", "-e", "-f", CONFIG},
                new String[]{"sshd: /usr/sbin/sshd -D -e -f " + CONFIG + " "});
    }

    private static void run(Context app, int t) {
        String prev = "", last = ""; // its last two lines, for the error (a failed bind is two)
        try {
            Process p;
            synchronized (ONE) {
                if (!mine(t)) return;
                end(null); // (it would hold the port)
                prepare(app);
                synchronized (SshServer.class) {
                    if (turn != t) return; // switched off meanwhile
                    p = Linux.builder(app, "/usr/sbin/sshd", "-D", "-e", "-f", CONFIG).start();
                    starting = false;
                    proc = p;
                }
            }
            p.getOutputStream().close();
            lastStart = System.currentTimeMillis();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    if (line.trim().isEmpty()) continue;
                    prev = last;
                    last = line.trim();
                    if (state != State.ACTIVE && line.contains("Server listening on")) {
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
        synchronized (SshServer.class) {
            if (turn != t) return;
            starting = false;
            wanted = proc != null && Prefs.sshServer(app);
            proc = null;
        }
        if (!wanted) return;
        // it stopped on its own: start again, backing off if it keeps failing right away
        if (System.currentTimeMillis() - lastStart < 30_000) quickFails++;
        if (quickFails >= 3) {
            set(t, State.ERROR, app.getString(R.string.ssh_keeps_stopping, (prev + " " + last).trim()));
            return;
        }
        set(t, State.STARTING, "");
        main.postDelayed(() -> {
            if (mine(t)) ensure(app);
        }, 3000L * (quickFails + 1));
    }

    /** OpenSSH, host keys, the key file and Buddy's own server settings (rewritten each start). */
    private static void prepare(Context app) throws Exception {
        String out = Linux.exec(app, "set -e; [ -x /usr/sbin/sshd ] || " + Linux.apk(120) + "add -q openssh-server; ssh-keygen -A >/dev/null;"
                + " mkdir -p /etc/buddy /root/.ssh; chmod 700 /root/.ssh; touch /root/.ssh/authorized_keys;"
                + " chmod 600 /root/.ssh/authorized_keys; echo PREP_OK", 300);
        if (!out.contains("PREP_OK")) throw new Exception(Linux.lockNote(app, out.trim()));
        LinuxPath.write(Linux.root(app), CONFIG, "# Buddy's SSH server (Settings > Remote Control)."
                + " Buddy rewrites this file each time it starts the server.\n"
                + "ListenAddress 127.0.0.1\nPort " + PORT + "\n"
                + "PermitRootLogin prohibit-password\nPasswordAuthentication no\nKbdInteractiveAuthentication no\n"
                + "AuthorizedKeysFile .ssh/authorized_keys\nAllowTcpForwarding yes\nPrintMotd no\nPidFile none\n"
                + "Subsystem sftp internal-sftp\n"
                // sessions get a fresh environment: Buddy's PATH (Claude Code lives in ~/.local/bin) and UTF-8;
                // Antigravity finds its sign-in only when told to keep to files (issue #254)
                + "SetEnv PATH=/root/.local/bin:/root/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
                + " LANG=C.UTF-8 COLORTERM=truecolor AGY_CLI_FORCE_FILE_TOKEN_STORAGE=true\n", 0600);
    }

    /** A fresh one-time code for the Termux command: it lets one key in, within ten minutes. */
    static synchronized String newCode() {
        byte[] b = new byte[18];
        new SecureRandom().nextBytes(b);
        code = android.util.Base64.encodeToString(b, android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP
                | android.util.Base64.NO_PADDING);
        codeUntil = SystemClock.elapsedRealtime() + CODE_MS;
        return code;
    }

    /** The command for Termux with this code (see SshCommand); null while the server has no key of its own. */
    static String command(Context c, String code) {
        String key;
        try {
            File root = Linux.root(c);
            key = SshCommand.hostKey(LinuxPath.text(root, LinuxPath.followed(root, "/etc/ssh/ssh_host_ed25519_key.pub"), 4096));
        } catch (java.io.IOException e) {
            key = null;
        }
        return key == null ? null : SshCommand.of(code, McpServer.PORT, Edition.SSH_HOST, PORT, key);
    }

    /** The code is over: Buddy's server didn't have its port until now, and something else there may have been shown it. */
    static synchronized void dropCode() {
        code = null;
    }

    /** POST /ssh-key: adds the public key in the body if the code is the current one. The reply is for the terminal. */
    static String addKey(String given, String body) {
        Matcher m = KEY.matcher(body.trim());
        Context c;
        synchronized (SshServer.class) {
            c = app;
            if (c == null || code == null || given == null || SystemClock.elapsedRealtime() > codeUntil
                    || !MessageDigest.isEqual(code.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8))
                    || !m.matches()) {
                return null;
            }
            code = null; // used once
            // no options in front of the key, and a comment that stays on its line
            String comment = m.group(2) == null ? "" : m.group(2).replaceAll("[^A-Za-z0-9@._:+=-]", "_");
            try {
                File root = Linux.root(c);
                String f = LinuxPath.followed(root, "root/.ssh/authorized_keys"), have; // (it may be a link of the user's)
                try {
                    have = new String(LinuxPath.read(root, f, Integer.MAX_VALUE), StandardCharsets.UTF_8);
                } catch (java.io.FileNotFoundException none) {
                    have = "";
                }
                if (!have.contains(m.group(1))) {
                    LinuxPath.append(root, f, (have.isEmpty() || have.endsWith("\n") ? "" : "\n") + m.group(1)
                            + (comment.isEmpty() ? "" : " " + comment) + "\n");
                }
            } catch (Exception e) {
                android.util.Log.w("Buddy", "ssh key not saved", e);
                return null;
            }
        }
        String done = c.getString(R.string.ssh_key_added);
        main.post(() -> Toast.makeText(c, done, Toast.LENGTH_LONG).show());
        return done;
    }
}
