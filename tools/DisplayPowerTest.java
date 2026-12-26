package app.buddy.assistant;

import java.util.ArrayList;
import java.util.List;

/**
 * Cases for DisplayPower and ShellAssociation (the hidden screens' power, issue #91): the decisions, Buddy's reading of
 * the helper's answers, and Buddy's association against a stand-in for `cmd companiondevice` (Companion below, after
 * CompanionDeviceShellCommand of Android 14 to 17, which takes its arguments in one of two ways). Whatever the version,
 * exactly one association of Buddy's own is made, with its address, and other tools' are left alone.
 * Run by tools/displaypower-test.sh; exits 1 when one fails.
 */
public final class DisplayPowerTest {
    private static int failed, n;

    private static void check(String what, Object got, Object want) {
        n++;
        boolean ok = String.valueOf(want).equals(String.valueOf(got));
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + "  ->  [" + got + "]" + (ok ? "" : "  want [" + want + "]"));
    }

    private static final String MAC = ShellAssociation.MAC, SHELL = ShellAssociation.PKG;

    private static final class Entry {
        final int id;
        final String pkg, mac, profile;

        Entry(int id, String pkg, String mac, String profile) {
            this.id = id;
            this.pkg = pkg;
            this.mac = mac;
            this.profile = profile;
        }

        @Override
        public String toString() {
            return pkg + " " + mac + " " + profile;
        }
    }

    /** The phone's companion device service. version: 14, 15, 16, 17, or 18 for a 17 whose command takes options. */
    private static final class Companion implements ShellAssociation.Phone {
        final int version;
        final List<Entry> entries = new ArrayList<>();
        final List<String> ran = new ArrayList<>();
        /** Lists printed before a new association is in them (Android adds it a moment later); -1: it never comes. */
        int late;
        /** Lists it is too busy to print in full: the command is stopped for time, with a part of the list at most. */
        int busy;
        private Entry coming;
        private int wait, last = 6;

        Companion(int version) {
            this.version = version;
            entries.add(new Entry(3, SHELL, "02:00:00:00:00:01", "other")); // another tool's, as the shell too
            entries.add(new Entry(4, "com.example.watch", MAC, "watch")); // and another app's, with the same address
        }

        @Override
        public void pause(long ms) {
        }

        @Override
        public String run(String command) {
            ran.add(command);
            String[] a = command.split(" ");
            if (a[2].equals("list") && busy > 0) {
                busy--;
                return "-1\n" + (version == 14 ? "" : "Max ID: " + last + "\n");
            }
            try {
                if (!"0".equals(a[3])) throw new IllegalArgumentException("user");
                switch (a[2]) {
                    case "list": return "0\n" + list();
                    case "associate": return "0\n" + associate(a);
                    case "disassociate": return "0\n" + disassociate(a);
                    default: throw new IllegalArgumentException(a[2]);
                }
            } catch (RuntimeException e) { // (as ShellCommand prints one)
                return "255\nException occurred while executing '" + a[2] + "':\n" + e + "\n\tat com.android.server.X";
            }
        }

        private static String mac(String s) {
            if (s.split(":").length != 6) throw new IllegalArgumentException(s + " was not a valid MAC address");
            return s;
        }

        private static String arg(String[] a, int i) {
            return i < a.length ? a[i] : null;
        }

        private String associate(String[] a) {
            String mac = null, profile = null;
            if (version == 18) {
                for (int i = 5; i < a.length && a[i].startsWith("--"); i += 2) {
                    if (a[i].equals("--mac-address")) mac = mac(a[i + 1]);
                    if (a[i].equals("--profile")) profile = a[i + 1];
                }
            } else {
                if (version >= 15) profile = arg(a, 6);
                String self = arg(a, 7);
                if (version == 16 && self != null && !self.equals("true") && !self.equals("false"))
                    throw new IllegalArgumentException("Expected a boolean argument but was: " + self);
                mac = mac(a[5]);
            }
            coming = new Entry(++last, a[4], mac, profile);
            wait = late;
            return "";
        }

        private String disassociate(String[] a) {
            String mac = version != 18 ? a[5] : a[5].equals("--mac-address") ? a[6] : null;
            for (Entry e : entries) if (e.pkg.equals(a[4]) && e.mac != null && e.mac.equals(mac)) {
                entries.remove(e);
                return "";
            }
            return version == 14 ? "" : "Association doesn't exist.";
        }

        private String list() {
            if (coming != null && wait-- == 0) {
                entries.add(coming);
                coming = null;
            }
            StringBuilder b = new StringBuilder(version == 14 ? "" : "Max ID: " + last + "\n");
            if (version == 15 || version == 16) b.append("Association ID | Package Name | Mac Address\n");
            for (Entry e : entries) {
                if (version == 14) b.append(e.pkg).append(' ').append(e.mac).append(' ').append(e.id).append('\n');
                else if (version <= 16) b.append(e.id).append(" | ").append(e.pkg).append(" | ").append(e.mac).append('\n');
                else b.append("Association{mId=").append(e.id).append(", mUserId=0, mPackageName='").append(e.pkg)
                        .append("', mDeviceMacAddress=").append(e.mac).append(", mDisplayName='x', mDeviceProfile='")
                        .append(e.profile).append("', mSelfManaged=false}\n\n");
            }
            return b.toString().trim();
        }

        String others() {
            return entries.subList(0, 2).toString();
        }
    }

    private static void associations() throws Exception {
        for (int v = 14; v <= 18; v++) {
            String on = v == 18 ? "Android 17 with options: " : "Android " + v + ": ";
            Companion c = new Companion(v);
            c.late = 3;
            String others = c.others();
            ShellAssociation a = new ShellAssociation(c);
            check(on + "none yet", a.find(), -1);
            check(on + "made", a.get(), 7);
            check(on + "one, Buddy's own", c.entries.subList(2, c.entries.size()), "[" + SHELL + " " + MAC + " "
                    + (v == 14 ? null : ShellAssociation.PROFILE) + "]");
            check(on + "asked for again: the same", a.get(), 7);
            check(on + "known to be gone", a.end(), true);
            check(on + "removed, the others left", c.entries, others);
            int before = c.ran.size();
            check(on + "removed already", a.end(), true);
            check(on + "removed already: nothing is run", c.ran.size() - before, 0);

            // a helper that was killed left one: the next one, which doesn't know the form yet, removes it or uses it
            c.entries.add(new Entry(9, SHELL, MAC, null));
            check(on + "left behind, gone at the start", new ShellAssociation(c).remove(), true);
            check(on + "left behind, removed at the start", c.entries, others);
            check(on + "none left behind", new ShellAssociation(c).remove(), true);
            c.entries.add(new Entry(9, SHELL, MAC, null));
            ShellAssociation next = new ShellAssociation(c);
            check(on + "left behind, used", next.get(), 9);
            next.end();
            check(on + "and removed with it", c.entries, others);

            // the phone is too busy to say what is there: not taken for "nothing", and a later try removes it
            c.entries.add(new Entry(9, SHELL, MAC, null));
            ShellAssociation later = new ShellAssociation(c);
            c.busy = 1;
            check(on + "too busy at the start: may still be there", later.remove(), false);
            check(on + "asked again: gone", later.remove(), true);
            check(on + "asked again: removed", c.entries, others);
            c.late = 0;
            later.get();
            c.busy = 1;
            check(on + "too busy at the end: may still be there", later.end(), false);
            check(on + "the end again: gone", later.end(), true);
            check(on + "the end again: removed", c.entries, others);

            c.late = -1;
            String said = "nothing";
            try {
                new ShellAssociation(c).get();
            } catch (IllegalStateException e) {
                said = e.getMessage();
            }
            check(on + "it never comes", said, "no association");
        }
        check("an empty list", ShellAssociation.id(""), -1);
        check("an error for a list", ShellAssociation.id("cmd: Can't find service: companiondevice"), -1);
        check("another's name with Buddy's words in it", ShellAssociation.id("Association{mId=8, mUserId=0, mPackageName='a.b', "
                + "mDeviceMacAddress=null, mDisplayName='" + SHELL + " " + MAC + "', mDeviceProfile='null'}"), -1);
    }

    public static void main(String[] args) throws Exception {
        // which way a display is made
        check("group 0, Android 14", DisplayPower.tryDevice(0, 34, null), true);
        check("group 0, Android 17", DisplayPower.tryDevice(0, 37, null), true);
        check("group 0, Android 13", DisplayPower.tryDevice(0, 33, null), false);
        check("a group of its own", DisplayPower.tryDevice(3, 36, null), false);
        check("unreadable", DisplayPower.tryDevice(DisplayPower.UNREAD, 36, null), false);
        check("refused before", DisplayPower.tryDevice(0, 36, "no"), false);
        check("kept in group 4", DisplayPower.alone(4), true);
        check("not in group 0", DisplayPower.alone(0), false);
        check("not when unreadable", DisplayPower.alone(DisplayPower.UNREAD), false);
        check("its group asleep on Android 14: steps go on", DisplayPower.worksAsleep(2, false), true);
        check("the same, group unreadable", DisplayPower.worksAsleep(DisplayPower.UNREAD, false), true);
        check("asleep with the phone's screen on Android 14: they don't", DisplayPower.worksAsleep(0, false), false);
        check("asleep where it can be woken: it is woken first", DisplayPower.worksAsleep(2, true)
                || DisplayPower.worksAsleep(0, true) || DisplayPower.worksAsleep(DisplayPower.UNREAD, true), false);
        check("kind own", DisplayPower.kind(2, false), "own");
        check("kind device", DisplayPower.kind(2, true), "device");
        check("kind shared", DisplayPower.kind(0, false), "shared");
        check("kind unreadable", DisplayPower.kind(DisplayPower.UNREAD, false), "unreadable");

        // the helper's answers, this version's and an earlier one's
        check("open: id", DisplayPower.id("12 device"), 12);
        check("open: kind", DisplayPower.kindIn("12 device"), "device");
        check("open, earlier: id", DisplayPower.id("5"), 5);
        check("open, earlier: kind", DisplayPower.kindIn("5 "), "");
        check("open, before Android 14: no kind", DisplayPower.kindIn("5"), "");
        check("ping", DisplayPower.powerIn("15 4711 power shared (group 0), no virtual device: x"), "shared (group 0), no virtual device: x");
        check("ping, no display yet", DisplayPower.powerIn("15 4711"), null);
        check("ping, no displays at all", DisplayPower.powerIn("15 4711 nodisplays no power here"), null);
        check("ping, both", DisplayPower.powerIn("15 4711 power own (group 2) nodisplays y"), "own (group 2)");
        String earlier = "java.lang.IllegalStateException: the phone's screen is off, and on this phone the hidden screen "
                + "sleeps and wakes with it: background mode works here only while the phone's screen is on";
        check("dark with the phone's", DisplayPower.dark(DisplayPower.DARK), true);
        check("dark, group unread", DisplayPower.dark(DisplayPower.DARK_UNREAD + " (x)"), true);
        check("dark, an earlier helper's words", DisplayPower.dark(earlier), true);
        check("asleep for another reason: the phone's screen won't help", DisplayPower.dark(DisplayPower.ASLEEP + ", and x"), false);
        check("asleep", DisplayPower.asleep(DisplayPower.ASLEEP + ", and x") && DisplayPower.asleep(DisplayPower.DARK)
                && DisplayPower.asleep(DisplayPower.DARK_UNREAD), true);
        check("another error", DisplayPower.asleep("the display didn't take the touch") || DisplayPower.asleep(null), false);

        // lockdown
        String trust = "0\nTrust manager state:\n User \"Owner\" (id=0, flags=0x4c13) (current): trustState=UNTRUSTED, "
                + "trustManaged=0, deviceLocked=1, isActiveUnlockRunning=0, strongAuthRequired=0x";
        check("lockdown", DisplayPower.lockdown(trust + "20\n   Enabled agents:"), true);
        check("lockdown and a time-out", DisplayPower.lockdown(trust + "30\n"), true);
        check("after a restart", DisplayPower.lockdown(trust + "1\n"), false);
        check("none", DisplayPower.lockdown(trust + "0\n"), false);
        check("two users, the second's is lockdown", DisplayPower.lockdown(trust + "0\n" + trust.substring(2) + "20\n"), true);
        check("a profile without one of its own", DisplayPower.lockdown(trust + "0\n User \"Work\" (id=10, flags=0x1030) "
                + "(profile with unified challenge): deviceLocked=1\n"), false);
        // it doesn't say: as in lockdown
        check("nothing printed", DisplayPower.lockdown("0\n"), true);
        check("too busy for the users", DisplayPower.lockdown("0\nTrust manager state:\n"), true);
        check("safe mode", DisplayPower.lockdown("0\ndisabled because the system is in safe mode."), true);
        check("no such service", DisplayPower.lockdown("20\ncmd: Can't find service: trust"), true);
        check("stopped for time after the first user", DisplayPower.lockdown("-1\n" + trust.substring(2) + "0\n"), true);
        check("no answer at all", DisplayPower.lockdown(""), true);

        // an app that a virtual device's display may not show
        check("refused app", DisplayPower.refusal("android/com.android.internal.app.BlockedAppStreamingActivity"), true);
        check("an app", DisplayPower.refusal("com.example/.Main"), false);
        check("nothing there", DisplayPower.refusal("") || DisplayPower.refusal(null), false);

        // the phone's screen, once in a run
        check("not asked for", DisplayPower.light(false, 100, null), false);
        check("first time", DisplayPower.light(true, 100, null), true);
        check("again in the same run", DisplayPower.light(true, 100, 100L), false);
        check("the next run", DisplayPower.light(true, 200, 100L), true);

        associations();
        System.out.println(failed == 0 ? n + " cases, all ok" : failed + " of " + n + " FAILED");
        if (failed > 0) System.exit(1);
    }
}
