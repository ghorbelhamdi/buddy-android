package app.buddy.assistant;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What HiddenMute does with Android's `cmd appops`, and what it makes of its answers (issue #121): muting an app,
 * putting it back and the one-time repair, given a way to run a command and Buddy's list. Plain Java, no Android:
 * tools/mute-test.sh runs it on a computer, against a stand-in for appops.
 *
 * PLAY_AUDIO's own default mode is "allow", and Android drops an app's entry when its mode is set to the op's default,
 * so "set … PLAY_AUDIO allow" puts an app back exactly as it was before anyone touched it (with no entry), and as it
 * was when it had an explicit "allow". An explicit "default" is something else: audioserver plays an app's sound only
 * when its mode is "allow", so an app left at "default" stays silent for good. Buddy 2.4.0 to 2.7.0 put apps back that
 * way; the repair finds them.
 *
 * Every command names Buddy's own Android user (--user): without it appops acts on the user in front, which is another
 * one while someone else uses the phone.
 */
final class HiddenMuteOps {
    static final Pattern PKG = Pattern.compile("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+");
    /** A package query-op lists: a name like PKG, or one word ("android"); nothing a shell would read as more. */
    private static final Pattern LISTED = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)*");
    /** One word appops reads as a uid, not a package (u0a123, u0s1000: AppOpsService.parseUserPackageOp). */
    private static final Pattern UID_LIKE = Pattern.compile("u[0-9]+[as][0-9][^.]*");
    private static final Pattern LINE = Pattern.compile("^(Uid mode: )?PLAY_AUDIO: ([a-z]+)\\b.*");
    /** The mode an app Buddy muted is put back to, whatever it had before (see above). */
    static final String RESTORE = "allow";

    /** Runs a command through background mode's helper: {its exit code, what it printed}, or null when none answers. */
    interface Helper {
        String[] run(String command);
    }

    /**
     * Buddy's list of the apps it muted, each with the mode it is put back to (kept across a crash or a restart:
     * putting them back reads it).
     */
    interface Store {
        void put(String pkg, String mode);

        void remove(String pkg);
    }

    private HiddenMuteOps() {
    }

    /**
     * `cmd appops get <pkg> PLAY_AUDIO`: {the uid's mode, the package's mode} ("" where there is none), or null for an
     * answer that isn't one of AppOpsService's: "No operations." (then "Default mode: …"), "Uid mode: PLAY_AUDIO: x",
     * "PLAY_AUDIO: x; time=…".
     */
    static String[] modes(String out) {
        String uid = "", pkg = "";
        boolean known = false;
        for (String l : out.split("\n")) {
            l = l.trim();
            if (l.isEmpty() || l.startsWith("Default mode:")) continue;
            if (l.equals("No operations.")) {
                known = true;
                continue;
            }
            Matcher m = LINE.matcher(l);
            if (!m.matches()) return null;
            known = true;
            if (m.group(1) != null) uid = m.group(2);
            else pkg = m.group(2);
        }
        return known ? new String[]{uid, pkg} : null;
    }

    /**
     * May Buddy mute an app with these modes (from modes)? Only when nobody chose its sound: no mode of its own or
     * "allow", for the package also the explicit "default" an older Buddy left behind (putting it back then mends it).
     * A uid mode of its own, or a package muted or limited by someone else: hands off.
     */
    static boolean mayMute(String[] m) {
        return m != null && (m[0].isEmpty() || "allow".equals(m[0]))
                && (m[1].isEmpty() || "allow".equals(m[1]) || "default".equals(m[1]));
    }

    /**
     * The mode to put a muted app back to, given its modes now (from modes): RESTORE while it is still at Buddy's
     * "ignore", null when it isn't (changed since by someone else, or the mute never took: nothing of Buddy's to undo).
     */
    static String restoreTo(String[] m) {
        return m != null && "ignore".equals(m[1]) ? RESTORE : null;
    }

    static String get(int user, String pkg) {
        return "cmd appops get --user " + user + " " + pkg + " PLAY_AUDIO";
    }

    static String set(int user, String pkg, String mode) {
        return "cmd appops set --user " + user + " " + pkg + " PLAY_AUDIO " + mode;
    }

    /**
     * Lists the apps whose PLAY_AUDIO is an explicit "default" (see stuck): of every user (appops doesn't filter it by
     * user), so the repair reads each one's mode for Buddy's own user before it changes anything.
     */
    static final String QUERY_STUCK = "cmd appops query-op PLAY_AUDIO default";

    /**
     * QUERY_STUCK's answer: the apps it lists (one package a line), none for "No operations." or an empty answer (some
     * apps have an entry, none at "default"), or null for an answer that isn't one of these (tried again later).
     */
    static List<String> stuck(String out) {
        List<String> apps = new ArrayList<>();
        for (String l : out.split("\n")) {
            l = l.trim();
            if (l.isEmpty() || l.equals("No operations.")) continue;
            if (!LISTED.matcher(l).matches() || UID_LIKE.matcher(l).matches()) return null;
            apps.add(l);
        }
        return apps;
    }

    // ------------------------------------------------------------------ what HiddenMute does

    private static boolean ok(String[] r) {
        return r != null && "0".equals(r[0].trim());
    }

    /** Android's answer for a package this user doesn't have (AppOpsService.parseUserPackageOp). */
    private static boolean noSuchApp(String out) {
        return out.contains("No UID for ");
    }

    /**
     * Mutes an app (on a hidden screen) unless someone else chose its sound: written down in the store first, so a
     * crash in between still gets undone. Without the helper, or with an answer Buddy doesn't know, nothing is done.
     */
    static void mute(int user, String pkg, Helper sh, Store st) {
        if (!PKG.matcher(pkg).matches()) return;
        String[] got = sh.run(get(user, pkg));
        if (!ok(got) || !mayMute(modes(got[1]))) return;
        st.put(pkg, RESTORE);
        // (whatever this answers, the entry stays: putting it back reads the mode first, and lets go of an app whose
        // mode isn't Buddy's "ignore")
        sh.run(set(user, pkg, "ignore"));
    }

    /**
     * Puts an app Buddy muted back to RESTORE (whatever an older Buddy wrote down for it), only while it is still at
     * Buddy's "ignore", and takes it off the store once that's done or there is nothing of Buddy's left to undo. Kept
     * for later when the helper doesn't answer, or answers something Buddy doesn't know.
     */
    static void restore(int user, String pkg, Helper sh, Store st, Predicate<String> installed) {
        if (!PKG.matcher(pkg).matches()) {
            st.remove(pkg);
            return;
        }
        String[] got = sh.run(get(user, pkg));
        if (got == null) return; // no helper now: kept, for when it answers again
        if (!ok(got)) {
            // (Android's own word only: Buddy can't see every app, so "not installed" from its side proves nothing)
            if (noSuchApp(got[1])) st.remove(pkg); // uninstalled: nothing left to undo
            return; // otherwise a failed read: kept, tried again
        }
        String[] m = modes(got[1]);
        if (m == null) return; // an answer Buddy doesn't know: kept, tried again
        String to = restoreTo(m);
        if (to == null) { // changed since by someone else (or never took): nothing of Buddy's to undo
            st.remove(pkg);
            return;
        }
        if (ok(sh.run(set(user, pkg, to)))) st.remove(pkg);
    }

    /**
     * The one-time repair: every app of Buddy's user whose package mode is an explicit "default" (what Buddy 2.4.0 to
     * 2.7.0 left behind) gets RESTORE, and is read again to see that it took. True when it is done: the helper listed
     * them and each one has taken it, or isn't this user's app (or isn't at "default" for this user). False when it is
     * to be tried again; what Android said that stood in the way (its own words) is then added to said.
     */
    static boolean repair(int user, Helper sh, Predicate<String> installed, List<String> said) {
        String[] got = sh.run(QUERY_STUCK);
        if (got == null) return false; // no helper
        if (!ok(got)) {
            said.add(QUERY_STUCK + " (exit " + got[0].trim() + "): " + got[1].trim());
            return false;
        }
        List<String> stuck = stuck(got[1]);
        if (stuck == null) {
            said.add(QUERY_STUCK + ": " + got[1].trim());
            return false;
        }
        boolean all = true;
        for (String pkg : stuck) {
            String[] now = sh.run(get(user, pkg));
            if (now == null) return false; // the helper went away: all of it again later
            if (!ok(now)) {
                if (noSuchApp(now[1])) continue; // another user's app only (Android's own word, not Buddy's view)
                all = false;
                said.add(get(user, pkg) + " (exit " + now[0].trim() + "): " + now[1].trim());
                continue;
            }
            String[] m = modes(now[1]);
            if (m == null) {
                all = false;
                said.add(get(user, pkg) + ": " + now[1].trim());
                continue;
            }
            if (!"default".equals(m[1])) continue; // not stuck for this user (another user's, or changed since)
            String[] set = sh.run(set(user, pkg, RESTORE));
            if (set == null) return false;
            String[] after = sh.run(get(user, pkg));
            if (after == null) return false;
            String[] a = ok(after) ? modes(after[1]) : null;
            if (!ok(set) || a == null || !(a[1].isEmpty() || RESTORE.equals(a[1]))) {
                all = false;
                said.add(set(user, pkg, RESTORE) + " (exit " + set[0].trim() + "): " + set[1].trim()
                        + (a == null ? "; then " + after[1].trim() : "; then " + (a[1].isEmpty() ? "no entry" : a[1])));
            }
        }
        return all;
    }
}
