package app.buddy.assistant;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Ends what Buddy keeps running in its Linux (a remote session, the SSH server) for good. Process.destroy() can't: it
 * sends SIGTERM, which proot ignores, and everything in it goes on (issue #211). What to end is found by the command
 * Buddy started, so it works too when an earlier process of Buddy's started it. Without Android, so
 * tools/linux-runs-test.sh can try it.
 */
final class LinuxRuns {
    interface Signals {
        void send(int pid, int signal);
    }

    /** ABORT makes proot end all it runs. So would SIGQUIT, but Android starts an app's programs with that one blocked. */
    private static final int ABORT = 6, KILL = 9, TERM = 15;

    private LinuxRuns() {
    }

    /** One process, as /proc shows it: its number alone could be another's later, its start time tells. */
    private static final class Proc {
        final int pid, parent;
        final String began;

        Proc(int pid, int parent, String began) {
            this.pid = pid;
            this.parent = parent;
            this.began = began;
        }
    }

    /**
     * Ends every process running one of these commands, with all it started: those in Buddy's Linux (the proot around
     * them) and those whose proot is gone. A command is its first arguments, whole, the last one as far as given.
     * Takes up to a few seconds: not on the main thread.
     */
    static void end(Signals signals, String[]... commands) {
        for (String[] command : commands) {
            for (int pid : running(command)) end(signals, pid);
        }
    }

    static List<Integer> running(String... command) {
        List<Integer> found = new ArrayList<>();
        for (Proc p : all().values()) {
            try {
                String line = new String(Files.readAllBytes(new File("/proc/" + p.pid + "/cmdline").toPath()), StandardCharsets.UTF_8);
                if (runs(line.split("\0", -1), command)) found.add(p.pid);
            } catch (IOException ignored) { // gone
            }
        }
        return found;
    }

    /** args: a process's own arguments. Those of a proot of Buddy's count from the program it runs (Linux.command). */
    static boolean runs(String[] args, String... command) {
        int from = 0;
        if (args[0].endsWith("/libproot.so")) {
            from = Arrays.asList(args).indexOf("/usr/bin/env") + 1;
            if (from == 0) return false;
            while (from < args.length && (args[from].equals("-i") || args[from].matches("(?s)[A-Z_]+=.*"))) from++;
        }
        if (args.length - from < command.length) return false;
        int last = command.length - 1;
        for (int i = 0; i < last; i++) if (!args[from + i].equals(command[i])) return false;
        return args[from + last].startsWith(command[last]);
    }

    /** Asks its programs to stop, so they can say goodbye; then proot ends all of them, also those that left its tree. */
    private static void end(Signals signals, int pid) {
        Map<Integer, Proc> now = all();
        Proc root = now.get(pid);
        if (root == null) return;
        List<Proc> left = below(now, pid);
        for (Proc p : left) signals.send(p.pid, TERM);
        left.add(root);
        if (gone(left, 3000)) return;
        now = all();
        if (alive(now, root)) {
            for (Proc p : below(now, pid)) if (!alive(left, p)) left.add(p); // (started meanwhile)
            signals.send(pid, ABORT);
        }
        if (gone(left, 1000)) return;
        now = all();
        for (Proc p : left) if (alive(now, p)) signals.send(p.pid, KILL);
        gone(left, 1000);
    }

    private static boolean gone(List<Proc> procs, long ms) {
        for (long until = System.nanoTime() + ms * 1_000_000; ; ) {
            Map<Integer, Proc> now = all();
            boolean any = false;
            for (Proc p : procs) any |= alive(now, p);
            if (!any) return true;
            if (System.nanoTime() > until) return false;
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    private static boolean alive(Map<Integer, Proc> now, Proc p) {
        Proc q = now.get(p.pid);
        return q != null && q.began.equals(p.began);
    }

    private static boolean alive(List<Proc> among, Proc p) {
        for (Proc q : among) if (q.pid == p.pid && q.began.equals(p.began)) return true;
        return false;
    }

    private static List<Proc> below(Map<Integer, Proc> all, int root) {
        List<Proc> below = new ArrayList<>();
        for (Proc p : all.values()) {
            Proc up = all.get(p.parent);
            for (int hops = 0; up != null && hops < 64; hops++) {
                if (up.pid == root) {
                    below.add(p);
                    break;
                }
                up = all.get(up.parent);
            }
        }
        return below;
    }

    /** The processes that can be read (on Android only this app's own), without those that ended and wait to be collected. */
    private static Map<Integer, Proc> all() {
        Map<Integer, Proc> all = new HashMap<>();
        String[] names = new File("/proc").list();
        for (String name : names == null ? new String[0] : names) {
            if (!name.matches("\\d+")) continue;
            try {
                String stat = new String(Files.readAllBytes(new File("/proc/" + name + "/stat").toPath()), StandardCharsets.UTF_8);
                String[] f = stat.substring(stat.lastIndexOf(')') + 2).split(" "); // from the third field: the state
                if (f[0].equals("Z") || f[0].equals("X")) continue;
                int pid = Integer.parseInt(name);
                all.put(pid, new Proc(pid, Integer.parseInt(f[1]), f[19]));
            } catch (IOException | RuntimeException ignored) { // gone, or another app's
            }
        }
        return all;
    }
}
