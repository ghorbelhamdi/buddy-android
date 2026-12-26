package app.buddy.assistant;

import java.io.File;
import java.util.Set;
import java.util.TreeSet;

/** See tools/linux-runs-test.sh. Arguments: how to start the stand-in for Buddy's Linux, then a folder of its own. */
public final class LinuxRunsTest {
    private static int checks, failed;

    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) {
            failed++;
            System.out.println("FAIL " + what);
        }
    }

    /** Whether LinuxRuns had to use SIGKILL, its last resort. */
    private static boolean forced;

    private static final LinuxRuns.Signals KILL = (pid, signal) -> {
        forced |= signal == 9;
        try {
            new ProcessBuilder("kill", "-" + signal, "" + pid).redirectErrorStream(true).start().waitFor();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    };

    private static Process linux(String launcher, String script, String mark) throws Exception {
        return new ProcessBuilder("bash", launcher, "/bin/sh", "-c", script, mark).redirectErrorStream(true).inheritIO().start();
    }

    /** (they come in any order) */
    private static Set<Integer> set(java.util.List<Integer> pids) {
        return new TreeSet<>(pids);
    }

    private static boolean soon(java.util.concurrent.Callable<Boolean> c) throws Exception {
        for (int i = 0; i < 100; i++) {
            if (c.call()) return true;
            Thread.sleep(100);
        }
        return false;
    }

    public static void main(String[] a) throws Exception {
        String[] proot = "/data/app/x/lib/arm64/libproot.so --kill-on-exit -0 -r /root/fs -w /root /usr/bin/env -i HOME=/root A_B=1".split(" ");
        String[] args = java.util.Arrays.copyOf(proot, proot.length + 3);
        System.arraycopy(new String[]{"/bin/sh", "-c", "cd /root/remote && exec script -qfc 'x"}, 0, args, proot.length, 3);
        check("the proot around it", LinuxRuns.runs(args, "/bin/sh", "-c", "cd /root/remote && exec script"));
        check("the first words must be whole", !LinuxRuns.runs(args, "/bin/s", "-c", "cd /root/remote"));
        check("another command", !LinuxRuns.runs(args, "/bin/sh", "-c", "cd /root/work"));
        args[args.length - 1] = "echo 'cd /root/remote && exec script'";
        check("words said in another command", !LinuxRuns.runs(args, "/bin/sh", "-c", "cd /root/remote && exec script"));
        check("a proot with nothing to run", !LinuxRuns.runs(proot, "/bin/sh"));
        check("a claude typed in a terminal", !LinuxRuns.runs(new String[]{"claude", "--remote-control", "Buddy", ""}, "script", "-qfc", "stty"));
        check("the terminal without its proot", LinuxRuns.runs(new String[]{"script", "-qfc", "stty cols; exec claude", "/log", ""}, "script", "-qfc", "stty"));

        String mark = "runs" + System.nanoTime(), other = "other" + System.nanoTime();
        File dir = new File(a[1]);
        // the session: a child, one that left its tree, and one that won't hear of SIGTERM
        String script = "cd " + dir + " && : " + mark + "; sleep 301 & (sleep 302 & echo $! > left); trap '' TERM; sleep 303 & echo $! > deaf; wait; wait; sleep 304";
        Process p = linux(a[0], script, "0"), q = linux(a[0], ": " + other + "; sleep 305; :", "0");
        String[] ours = {"/bin/sh", "-c", "cd " + dir + " && : " + mark}, theirs = {"/bin/sh", "-c", ": " + other};
        // (found twice: the proot and the shell in it)
        check("both run", soon(() -> new File(dir, "deaf").length() > 0 && !LinuxRuns.running(ours).isEmpty() && LinuxRuns.running(theirs).size() == 2));
        // (a program that is just being started shows for a moment as one more of its shell: counted once it holds still)
        Set<Integer> before = set(LinuxRuns.running(theirs));
        for (int i = 0; i < 50; i++) {
            Thread.sleep(200);
            Set<Integer> now = set(LinuxRuns.running(theirs));
            if (now.size() == 2 && now.equals(before)) break;
            before = now;
        }
        p.destroy();
        Thread.sleep(500);
        check("Process.destroy() doesn't end it (issue #211)", p.isAlive());
        long at = System.nanoTime();
        LinuxRuns.end(KILL, ours);
        long ms = (System.nanoTime() - at) / 1_000_000;
        check("ended, " + ms + " ms", !p.isAlive() && LinuxRuns.running(ours).isEmpty() && ms < 10_000);
        // (proot ends all when asked; killed itself, it would leave nobody to end the programs outside its tree)
        check("proot ended them, " + ms + " ms", !forced);
        for (String f : new String[]{"left", "deaf"}) {
            String pid = new String(java.nio.file.Files.readAllBytes(new File(dir, f).toPath())).trim();
            check("the one that is " + f + " too", soon(() -> !new File("/proc/" + pid).exists()));
        }
        Set<Integer> after = set(LinuxRuns.running(theirs));
        check("the other session goes on, " + before + " " + after, q.isAlive() && after.equals(before));
        LinuxRuns.end(KILL, theirs);
        check("one that hears SIGTERM ends too", soon(() -> !q.isAlive()));
        LinuxRuns.end(KILL, theirs); // nothing there: nothing happens
        System.out.println("linux runs: " + checks + " checks, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
