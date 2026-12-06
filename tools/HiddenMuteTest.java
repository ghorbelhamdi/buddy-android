package app.buddy.assistant;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Cases for HiddenMuteOps ("Mute apps on hidden screens", issue #121): HiddenMute's own mute, restore and repair, run
 * against a stand-in for `cmd appops` (Appops below, after AppOpsService: per user, "set … allow" drops the entry), and
 * what they make of each answer. An app Buddy muted is always put back to "allow", never to an explicit "default".
 * Run by tools/mute-test.sh; exits 1 when one fails.
 */
public final class HiddenMuteTest {
    private static int failed, n;

    private static void check(String what, String got, String want) {
        n++;
        boolean ok = want.equals(got);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + "  ->  [" + got + "]" + (ok ? "" : "  want [" + want + "]"));
    }

    /**
     * `cmd appops` as AppOpsService's shell answers it, for PLAY_AUDIO: package modes per user ("user:pkg", none = no
     * entry), the apps each user has, apps whose "set" Android refuses or ignores, and a helper that may go away.
     */
    private static final class Appops implements HiddenMuteOps.Helper {
        final Map<String, String> mode = new HashMap<>();
        final Map<String, String> uidMode = new HashMap<>();
        final Set<String> apps = new HashSet<>(), refuse = new HashSet<>(), ignored = new HashSet<>();
        final List<String> ran = new ArrayList<>();
        /** Commands answered before the helper goes away (-1: never). */
        int answers = -1;

        Appops app(int user, String pkg, String m) {
            apps.add(user + ":" + pkg);
            if (m != null) mode.put(user + ":" + pkg, m);
            return this;
        }

        @Override
        public String[] run(String c) {
            if (answers == 0) return null;
            if (answers > 0) answers--;
            ran.add(c);
            String[] w = c.split(" ");
            if (c.equals(HiddenMuteOps.QUERY_STUCK)) { // every user's, as AppOpsService.getPackagesForOps
                if (mode.isEmpty()) return new String[]{"0", "No operations.\n"};
                Set<String> out = new java.util.TreeSet<>();
                for (Map.Entry<String, String> e : mode.entrySet())
                    if (e.getValue().equals("default")) out.add(e.getKey().substring(e.getKey().indexOf(':') + 1));
                StringBuilder b = new StringBuilder();
                for (String p : out) b.append(p).append('\n');
                return new String[]{"0", b.toString()};
            }
            // cmd appops get|set --user U PKG PLAY_AUDIO [MODE]
            String key = w[4] + ":" + w[5];
            if (!apps.contains(key)) return new String[]{"255", "Error: No UID for " + w[5] + " in user " + w[4] + "\n"};
            if (w[2].equals("get")) {
                String m = mode.get(key), u = uidMode.get(key);
                if (m == null && u == null) return new String[]{"0", "No operations.\nDefault mode: allow\n"};
                return new String[]{"0", (u == null ? "" : "Uid mode: PLAY_AUDIO: " + u + "\n")
                        + (m == null ? "" : "PLAY_AUDIO: " + m + "; time=+1d2h ago\n")};
            }
            if (refuse.contains(w[5]))
                return new String[]{"255", "Exception occurred while executing 'set':\njava.lang.SecurityException: refused\n"};
            if (ignored.contains(w[5])) return new String[]{"0", ""};
            if (w[7].equals("allow")) mode.remove(key); // the op's default: Android drops the entry
            else mode.put(key, w[7]);
            return new String[]{"0", ""};
        }

        String state(int user, String pkg) {
            String m = mode.get(user + ":" + pkg);
            return m == null ? "no entry" : m;
        }
    }

    /** Buddy's list, as HiddenMute keeps it. */
    private static final class List0 implements HiddenMuteOps.Store {
        final Map<String, String> kept = new HashMap<>();

        @Override
        public void put(String pkg, String mode) {
            kept.put(pkg, mode);
        }

        @Override
        public void remove(String pkg) {
            kept.remove(pkg);
        }
    }

    private static final String P = "com.example.clock";

    /**
     * An app with this package mode (null: no entry) comes to a hidden screen and leaves it again, as HiddenMute does
     * it: its mode while muted, then after, and what is left on Buddy's list.
     */
    private static String visit(String before) {
        Appops a = new Appops().app(0, P, before);
        List0 l = new List0();
        HiddenMuteOps.mute(0, P, a, l);
        String muted = a.state(0, P);
        for (String pkg : new ArrayList<>(l.kept.keySet())) HiddenMuteOps.restore(0, pkg, a, l, p -> true);
        return muted + " -> " + a.state(0, P) + ", list " + l.kept;
    }

    private static String modes(String out) {
        String[] m = HiddenMuteOps.modes(out);
        return m == null ? "unknown" : "uid=" + m[0] + ",pkg=" + m[1];
    }

    private static String stuck(String out) {
        List<String> l = HiddenMuteOps.stuck(out);
        return l == null ? "unknown" : l.toString();
    }

    /** The repair on this appops: done or not, then what Android said against it. */
    private static String repair(Appops a) {
        List<String> said = new ArrayList<>();
        boolean done = HiddenMuteOps.repair(0, a, p -> a.apps.contains("0:" + p), said);
        return (done ? "done" : "again") + (said.isEmpty() ? "" : " " + said);
    }

    public static void main(String[] x) {
        // the three starting states from the issue: each one is muted, then put back to "allow" (no entry)
        check("no entry -> mute -> restore", visit(null), "ignore -> no entry, list {}");
        check("explicit allow -> mute -> restore", visit("allow"), "ignore -> no entry, list {}");
        check("explicit default (left by 2.4-2.7) -> mute -> restore", visit("default"), "ignore -> no entry, list {}");
        // set by someone else: never touched
        check("package ignore (the user muted it)", visit("ignore"), "ignore -> ignore, list {}");
        check("package deny", visit("deny"), "deny -> deny, list {}");
        check("package foreground", visit("foreground"), "foreground -> foreground, list {}");
        Appops u = new Appops().app(0, P, null);
        u.uidMode.put("0:" + P, "ignore");
        HiddenMuteOps.mute(0, P, u, new List0());
        check("uid mode ignore: hands off", String.valueOf(u.ran), "[cmd appops get --user 0 " + P + " PLAY_AUDIO]");

        // what mute writes down, and that every command names Buddy's user
        Appops a = new Appops().app(10, P, null);
        List0 l = new List0();
        HiddenMuteOps.mute(10, P, a, l);
        check("mute: written down as", String.valueOf(l.kept), "{" + P + "=allow}");
        check("mute: the commands", String.valueOf(a.ran), "[cmd appops get --user 10 " + P + " PLAY_AUDIO, "
                + "cmd appops set --user 10 " + P + " PLAY_AUDIO ignore]");

        // putting back: only while it is still at Buddy's "ignore"; an old list entry ("default") comes back as allow
        a = new Appops().app(0, P, "ignore");
        l = new List0();
        l.kept.put(P, "default");
        HiddenMuteOps.restore(0, P, a, l, p -> true);
        check("restore of a 2.7.0 entry \"default\"", a.state(0, P) + ", list " + l.kept, "no entry, list {}");
        a = new Appops().app(0, P, "allow");
        l.kept.put(P, "allow");
        HiddenMuteOps.restore(0, P, a, l, p -> true);
        check("restore after the user set allow", a.state(0, P) + ", list " + l.kept + ", " + a.ran.size(), "allow, list {}, 1");
        a = new Appops().app(0, P, "deny");
        l.kept.put(P, "allow");
        HiddenMuteOps.restore(0, P, a, l, p -> true);
        check("restore after the user set deny", a.state(0, P) + ", list " + l.kept, "deny, list {}");
        a = new Appops().app(0, P, "ignore");
        a.answers = 0;
        l.kept.put(P, "allow");
        HiddenMuteOps.restore(0, P, a, l, p -> true);
        check("restore with no helper: kept", a.state(0, P) + ", list " + l.kept, "ignore, list {" + P + "=allow}");
        a = new Appops().app(0, P, "ignore");
        a.refuse.add(P);
        HiddenMuteOps.restore(0, P, a, l, p -> true);
        check("restore refused: kept", a.state(0, P) + ", list " + l.kept, "ignore, list {" + P + "=allow}");
        a = new Appops();
        HiddenMuteOps.restore(0, P, a, l, p -> false);
        check("restore of an uninstalled app: dropped", "list " + l.kept, "list {}");
        a = new Appops().app(10, P, "ignore");
        l.kept.put(P, "allow");
        HiddenMuteOps.restore(10, P, a, l, p -> true);
        check("restore for user 10", a.state(10, P) + ", list " + l.kept, "no entry, list {}");

        // the answers of `cmd appops get`
        check("modes: none", modes("No operations.\nDefault mode: allow\n"), "uid=,pkg=");
        check("modes: package", modes("PLAY_AUDIO: default; time=+1d2h ago\n"), "uid=,pkg=default");
        check("modes: uid and package", modes("Uid mode: PLAY_AUDIO: ignore\nPLAY_AUDIO: allow; time=+1s ago\n"), "uid=ignore,pkg=allow");
        check("modes: CRLF", modes("PLAY_AUDIO: ignore; time=+1s ago\r\n"), "uid=,pkg=ignore");
        check("modes: unknown line", modes("PLAY_AUDIO: allow\nsomething else\n"), "unknown");
        check("mayMute: uid default", String.valueOf(HiddenMuteOps.mayMute(HiddenMuteOps.modes("Uid mode: PLAY_AUDIO: default\n"))), "false");
        check("mayMute: uid allow", String.valueOf(HiddenMuteOps.mayMute(HiddenMuteOps.modes("Uid mode: PLAY_AUDIO: allow\n"))), "true");
        check("mayMute: unknown answer", String.valueOf(HiddenMuteOps.mayMute(HiddenMuteOps.modes("Error: Unknown operation string: PLAY_AUDIO\n"))), "false");
        check("mayMute: empty answer", String.valueOf(HiddenMuteOps.mayMute(HiddenMuteOps.modes(""))), "false");

        // query-op's answers
        check("query-op: No operations.", stuck("No operations.\n"), "[]");
        check("query-op: entries, none at default (prints nothing)", stuck(""), "[]");
        check("query-op: packages", stuck("com.example.clock\norg.example.math\r\ncom.example.files\n"),
                "[com.example.clock, org.example.math, com.example.files]");
        check("query-op: an error", stuck("Error: Unknown operation string: PLAY_AUDIO\n"), "unknown");
        check("query-op: not a package", stuck("com.example.clock\nrm -rf /\n"), "unknown");
        check("query-op: a one-word package", stuck("android\n"), "[android]");
        check("query-op: a uid number", stuck("1000\n"), "unknown");
        check("query-op: a uid name", stuck("u0a123\n"), "unknown");
        check("query-op: a uid name with more", stuck("u10s1000x\n"), "unknown");
        check("query-op: a dotted name starting like one", stuck("u0a1.example\n"), "[u0a1.example]");

        // the one-time repair
        a = new Appops().app(0, P, "default").app(0, "org.example.math", "default").app(0, "com.example.files", "ignore");
        check("repair: two stuck apps", repair(a), "done");
        check("repair: put back", a.state(0, P) + ", " + a.state(0, "org.example.math") + ", "
                + a.state(0, "com.example.files"), "no entry, no entry, ignore");
        check("repair: nothing stuck", repair(new Appops().app(0, P, "ignore")), "done");
        check("repair: no app has an entry", repair(new Appops()), "done");
        a = new Appops().app(0, P, "ignore").app(10, P, "default").app(10, "org.example.math", "default");
        check("repair: stuck for user 10 only", repair(a), "done");
        check("repair: user 0's own mute and user 10 untouched", a.state(0, P) + ", " + a.state(10, P) + ", "
                + a.state(10, "org.example.math"), "ignore, default, default");
        a = new Appops().app(0, P, "default");
        a.refuse.add(P);
        check("repair: refused", repair(a), "again [cmd appops set --user 0 " + P + " PLAY_AUDIO allow (exit 255): "
                + "Exception occurred while executing 'set':\njava.lang.SecurityException: refused; then default]");
        a = new Appops().app(0, P, "default");
        a.ignored.add(P);
        check("repair: answered 0 but didn't take", repair(a),
                "again [cmd appops set --user 0 " + P + " PLAY_AUDIO allow (exit 0): ; then default]");
        a = new Appops().app(0, P, "default").app(0, "org.example.math", "default");
        a.answers = 3;
        check("repair: the helper goes away halfway", repair(a), "again");
        a.answers = -1; // (back)
        check("repair: then again, all of it", repair(a) + ", " + a.state(0, P) + ", " + a.state(0, "org.example.math"),
                "done, no entry, no entry");
        a = new Appops().app(0, P, "default");
        a.answers = 0;
        check("repair: no helper", repair(a) + ", " + a.state(0, P), "again, default");
        HiddenMuteOps.Helper err = c -> new String[]{"255", "Error: Unknown operation string: PLAY_AUDIO\n"};
        List<String> said = new ArrayList<>();
        check("repair: query-op fails", HiddenMuteOps.repair(0, err, p -> true, said) + " " + said,
                "false [" + HiddenMuteOps.QUERY_STUCK + " (exit 255): Error: Unknown operation string: PLAY_AUDIO]");
        said.clear();
        HiddenMuteOps.Helper odd = c -> new String[]{"0", "com.example.clock\nrm -rf /\n"};
        check("repair: an answer Buddy doesn't know", HiddenMuteOps.repair(0, odd, p -> true, said) + " " + said,
                "false [" + HiddenMuteOps.QUERY_STUCK + ": com.example.clock\nrm -rf /]");
        check("query command", HiddenMuteOps.QUERY_STUCK, "cmd appops query-op PLAY_AUDIO default");

        System.out.println(n + " cases, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
