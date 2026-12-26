package app.buddy.assistant;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What background mode's helper (Shell) and Buddy (Background) decide about the power of a hidden screen (issue #91).
 * Plain Java, no Android: tools/displaypower-test.sh runs it on a computer.
 *
 * Android sleeps and wakes screens by group, and group 0 is the phone's own screen. A hidden screen asks for a group of
 * its own, but Android 16's second quarterly release and the first Android 17 put every ordinary one in group 0: it
 * then goes dark with the phone. A display that belongs to a virtual device gets the device's group there, so the
 * helper makes that kind when, and only when, the ordinary one was measured in group 0.
 */
final class DisplayPower {
    /** The group couldn't be read: not the same as group 0, though the display is left as carefully alone. */
    static final int UNREAD = -1;

    /** The kinds of hidden screen, as the helper names them ("open", "ping"). */
    static final String OWN = "own", DEVICE = "device", SHARED = "shared", UNREADABLE = "unreadable";

    private DisplayPower() {
    }

    // ------------------------------------------------------------------ which way a display is made

    /** Is an ordinary display that landed in this group to be made again through a virtual device? */
    static boolean tryDevice(int group, int sdk, String refused) {
        return group == 0 && sdk >= 34 && refused == null;
    }

    /** Can a display in this group sleep and wake without the phone's own screen? */
    static boolean alone(int group) {
        return group > 0;
    }

    /**
     * Do steps work on a display whose group sleeps? They do before Android 15's second quarterly release: a group of
     * its own falls asleep there by itself after the screen's timeout, but the display stays on and its apps go on.
     * Those versions are the ones without a call that wakes a single display (canWake). Not in group 0: the phone's own
     * screen is off then too, and that is something the agent is told.
     */
    static boolean worksAsleep(int group, boolean canWake) {
        return !canWake && group != 0;
    }

    static String kind(int group, boolean device) {
        return group < 0 ? UNREADABLE : group == 0 ? SHARED : device ? DEVICE : OWN;
    }

    // ------------------------------------------------------------------ the helper's answers

    /** The display's id in the answer to "open": "5 own", or just "5" from an earlier Buddy's helper. */
    static int id(String answer) {
        return Integer.parseInt(answer.trim().split(" ")[0]);
    }

    /** The kind in that answer, or "" when the helper names none. */
    static String kindIn(String answer) {
        String[] p = answer.trim().split(" ");
        return p.length > 1 ? p[1] : "";
    }

    /** What the answer to "ping" says of the hidden screens' power, or null (none made yet, or an earlier helper). */
    static String powerIn(String ping) {
        int at = ping.indexOf(" power "), end = ping.indexOf(" nodisplays ");
        if (at < 0 || end >= 0 && end < at) return null;
        return ping.substring(at + 7, end < 0 ? ping.length() : end).trim();
    }

    /** What an action answers when the hidden screen sleeps with the phone's own and can't be woken alone. */
    static final String DARK = "the phone's screen is off, and on this phone the hidden screen sleeps and wakes with it:"
            + " background mode works here only while the phone's screen is on";
    /** Its group couldn't be read: left alone in the same way, and the reason follows. */
    static final String DARK_UNREAD = "the hidden screen is asleep, and Buddy couldn't find out whether it sleeps and wakes with"
            + " the phone's own here, so it doesn't wake it";
    /** What the other reasons for a dark hidden screen begin with. */
    static final String ASLEEP = "the hidden screen is asleep";

    /** Is the hidden screen dark because the phone's own is, as far as anyone knows (also in an earlier helper's words)? */
    static boolean dark(String why) {
        return why != null && why.contains("sleeps and wakes");
    }

    /** Is it dark, whatever the reason? */
    static boolean asleep(String why) {
        return dark(why) || why != null && why.contains(ASLEEP);
    }

    // ------------------------------------------------------------------ what the system says

    /**
     * What a command printed, from Shell.exec's answer (its exit code, a line break, the output), or null when it
     * failed or was stopped for time: what it printed until then may not be all.
     */
    static String printed(String answer) {
        return answer.startsWith("0\n") ? answer.substring(2).trim() : null;
    }

    private static final Pattern STRONG_AUTH = Pattern.compile("strongAuthRequired=0x([0-9a-fA-F]{1,8})\\b");

    /**
     * Has the user put the phone in lockdown (the power menu's Lockdown), by Shell.exec's answer to `dumpsys trust`?
     * Yes too when that doesn't say it of any user: a busy system leaves it out, and the command still ends well.
     */
    static boolean lockdown(String trust) {
        String said = printed(trust);
        if (said == null) return true;
        boolean known = false;
        for (Matcher m = STRONG_AUTH.matcher(said); m.find(); known = true)
            if ((Long.parseLong(m.group(1), 16) & 0x20 /* after the user's lockdown */) != 0) return true;
        return !known;
    }

    /** Is this the notice Android opens instead of an app that a virtual device's display may not show? */
    static boolean refusal(String component) {
        return component != null && component.endsWith("BlockedAppStreamingActivity");
    }

    // ------------------------------------------------------------------ the phone's screen turned on for a run

    /**
     * Is the phone's own screen to be turned on for a run that met a dark hidden screen? Only where the user asked for
     * the screen (wanted: "Keep the screen on while it works", or a scheduled run's "Wake the phone for this task"),
     * and once in a run: when it is off again after that, the user turned it off, or the half hour is over.
     * run: the message the chat works on; litRun: the one it was turned on for last (null: none).
     */
    static boolean light(boolean wanted, long run, Long litRun) {
        return wanted && !(litRun != null && litRun == run);
    }
}
