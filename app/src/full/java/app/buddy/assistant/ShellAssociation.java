package app.buddy.assistant;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The companion device Android wants to see before the shell user may make a virtual device (see ShellDevice): Buddy's
 * own entry among the shell's associations, made, found and removed with `cmd companiondevice`, given a way to run a
 * command. Plain Java, no Android: tools/displaypower-test.sh runs it on a computer, against a stand-in for each
 * Android version's command.
 *
 * Other tools make associations for the shell's package too. Buddy's has an address of its own, and nothing here
 * touches one with another address or of another package.
 */
final class ShellAssociation {
    /** Made up: the 02 marks an address as given by hand, which no maker's device has. No letters: case can't matter. */
    static final String MAC = "02:42:75:64:64:79";
    static final String PKG = "com.android.shell";
    /** Streaming apps is what a virtual device is for; its role lets the shell make one (Android 15 and newer ask). */
    static final String PROFILE = "android.app.role.COMPANION_DEVICE_APP_STREAMING";

    /** Runs a command as the shell user: its exit code, a line break, and what it printed, errors too (Shell.exec). */
    interface Phone {
        String run(String command) throws Exception;

        void pause(long ms) throws InterruptedException;
    }

    private final Phone phone;
    /** The form of the commands this phone takes: with named options (Android 17), or one value after the other. */
    private boolean named = true;
    /** The association exists, or was asked for. */
    private boolean asked;

    ShellAssociation(Phone phone) {
        this.phone = phone;
    }

    /**
     * Its id, made now if there is none. Android adds it a moment after the command has returned, and says nothing when
     * it doesn't: two seconds, then this fails.
     *
     * The named form goes first. Android 17 also accepts the older one, but drops the address from it, and leaves an
     * association that can't be told from others; the older versions refuse the named one, and only then the older one
     * is right.
     */
    int get() throws Exception {
        asked = true;
        int id = find();
        if (id >= 0) return id; // (an earlier helper's, not tidied up yet)
        named = true;
        String out = said(command("associate", true) + " --profile " + PROFILE + " --self-managed false");
        if (misread(out)) {
            named = false;
            out = said(command("associate", false) + " " + PROFILE + " false");
        }
        for (int i = 0; i < 10; i++) {
            id = find();
            if (id >= 0) return id;
            phone.pause(200);
        }
        throw new IllegalStateException("no association" + (out.isEmpty() ? "" : ": " + out));
    }

    /** Removes it if this helper asked for it. False: it may still be there. */
    boolean end() throws Exception {
        return !asked || remove();
    }

    /**
     * Removes one that is there. The form that a version doesn't take finds nothing, and does nothing. False: it may
     * still be there, because neither worked, or because the phone's list couldn't be read.
     */
    boolean remove() throws Exception {
        int id = find();
        for (int i = 0; i < 2 && id >= 0; i++) {
            phone.run(command("disassociate", named));
            id = find();
            if (id >= 0) named = !named; // (an earlier helper's: which form this phone takes wasn't known yet)
        }
        if (id == NONE) asked = false;
        return id == NONE;
    }

    private String said(String command) throws Exception {
        String all = phone.run(command);
        return all.substring(all.indexOf('\n') + 1).trim();
    }

    private static String command(String what, boolean named) {
        return "cmd companiondevice " + what + " 0 " + PKG + (named ? " --mac-address " : " ") + MAC;
    }

    /** Did a version without options take the named form's words for an address and a yes or no, and refuse them? */
    private static boolean misread(String out) {
        return out.contains("valid MAC address") || out.contains("Expected a boolean argument");
    }

    /** Not in the phone's list; and: the list couldn't be read, so nobody knows. */
    static final int NONE = -1, UNREAD = -2;

    /** Its id in the phone's list, or one of these two. */
    int find() throws Exception {
        String list = DisplayPower.printed(phone.run("cmd companiondevice list 0"));
        return list == null ? UNREAD : id(list);
    }

    private static final Pattern ID = Pattern.compile("\\bmId=(\\d+)");

    /**
     * Three formats: "package address id" (Android 14), "id | package | address" (15 and 16) and "Association{mId=…,
     * mUserId=0, mPackageName='…', mDeviceMacAddress=…, …" (17).
     */
    static int id(String list) {
        for (String l : list.split("\n")) {
            l = l.trim();
            String id = null;
            if (l.startsWith("Association{")) {
                Matcher m = ID.matcher(l);
                if (l.contains(" mPackageName='" + PKG + "', mDeviceMacAddress=" + MAC + ",") && m.find()) id = m.group(1);
            } else {
                String[] bars = l.split("\\s*\\|\\s*"), words = l.split("\\s+");
                if (bars.length == 3 && bars[1].equals(PKG) && bars[2].equals(MAC)) id = bars[0];
                else if (words.length == 3 && words[0].equals(PKG) && words[1].equals(MAC)) id = words[2];
            }
            if (id != null && id.matches("\\d{1,9}")) return Integer.parseInt(id);
        }
        return NONE;
    }
}
