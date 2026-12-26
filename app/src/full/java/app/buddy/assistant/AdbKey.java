package app.buddy.assistant;

/**
 * Where the key of Buddy's own adb lies (background mode): in Buddy's storage, shown only to Buddy's adb commands, at
 * DIR in their view of the Linux. It was in /root/.android before, where every agent's shell and adb found it. A key
 * the phone already trusts is moved, so nobody pairs again: copied, used, and only then removed from the old place;
 * where the copy fails, the old one goes on being used. This keeps the key out of an agent's way and is no wall: the
 * agents run as the same Android user as Buddy.
 * Only shell lines here, no Android: tools/adbkey-test.sh runs them with a stand-in adb.
 */
final class AdbKey {
    /** Buddy's folder for the key as Buddy's adb commands see it (Background.adb binds it there). */
    static final String DIR = "/mnt/buddy-adb";
    private static final String NEW = DIR + "/.android", OLD = "/root/.android";

    private AdbKey() {
    }

    /**
     * Before any adb: the HOME it finds its key in. paired: the phone trusts Buddy's key, so one still in the old place
     * is that key and is copied first. Not paired: a key there is somebody else's (an agent's, for another device), and
     * adb makes Buddy a new one. own: Buddy's folder is bound there. DIR alone doesn't say so: proot leaves an empty
     * folder of that name in the Linux when it is killed (a run out of time), and a key moved into that one would be
     * lost to the next run.
     */
    static String home(boolean own, boolean paired) {
        if (!own) return "S=''; export HOME=/root; ";
        return "S=" + DIR + "/server; export HOME=/root; if [ -d " + DIR + " ] && mkdir -p " + NEW + "; then "
                + (paired ? "if [ ! -s " + NEW + "/adbkey ] && [ -s " + OLD + "/adbkey ]; then "
                // (the public half and the list of known devices: adb does without them)
                + "cp " + OLD + "/adbkey.pub " + OLD + "/adb_known_hosts.pb " + NEW + "/ 2>/dev/null; "
                // (written out to the storage and compared before it gets its name: never half a key there)
                + "n=" + NEW + "/adbkey.$$; dd if=" + OLD + "/adbkey of=$n conv=fsync 2>/dev/null && chmod 600 $n "
                + "&& cmp -s " + OLD + "/adbkey $n && mv $n " + NEW + "/adbkey || rm -f $n; "
                + "[ ! -s " + NEW + "/adbkey ] || HOME=" + DIR + "; else HOME=" + DIR + "; fi; " : "HOME=" + DIR + "; ")
                + "fi; ";
    }

    /**
     * After home: starts the server of Buddy's adb, which has one of its own (another app's, Termux's, on the usual port
     * has other keys). It takes commands from whoever reaches it, so it listens on a socket in Buddy's folder, and on a
     * port only without that folder or with an adb that can't.
     */
    static final String START = "[ -n \"$S\" ] && rm -f \"$S\" && export ADB_SERVER_SOCKET=localfilesystem:$S && timeout 20 adb "
            + "start-server >/dev/null 2>&1 || { unset ADB_SERVER_SOCKET; export ANDROID_ADB_SERVER_PORT=5138; "
            + "adb start-server >/dev/null 2>&1; }; ";

    /**
     * In launch's loop, with $d connected: goes on to the next address unless the word $proof comes back from there
     * (command: asks this phone for it, as only its shell user can).
     */
    static String proved(String command) {
        return "w=$(timeout 20 adb -s $d shell \"" + command + "\" </dev/null 2>&1); case \"$w\" in *\"proof=$proof\"*) ;; *) "
                + "echo \"TRIED $d: not this phone's debugging: $w\" | tr '\\n' ' ' | cut -c1-300; echo; "
                + "adb disconnect $d >/dev/null 2>&1; continue;; esac; ";
    }

    /**
     * The phone let adb in: with the key in the new place, its old copy goes. Only that one: a key an agent's adb made
     * there since is its own.
     */
    static String used() {
        return "[ \"$HOME\" != " + DIR + " ] || " + dropOld();
    }

    /** After home, with the helper running (an update starts it without adb): tries the key on this port, for used. */
    static String tryOn(int port) {
        return "if [ \"$HOME\" = " + DIR + " ] && cmp -s " + NEW + "/adbkey " + OLD + "/adbkey; then "
                + START + "d=127.0.0.1:" + port + "; timeout 8 adb connect $d >/dev/null 2>&1; "
                + "if [ \"$(timeout 5 adb -s $d get-state 2>/dev/null)\" = device ]; then " + used() + "fi; "
                + "adb kill-server >/dev/null 2>&1; fi; ";
    }

    /** Background mode was removed: Buddy's key goes, wherever it is. */
    static String forget() {
        return "if [ -s " + NEW + "/adbkey ]; then " + dropOld() + "rm -rf " + NEW + "; "
                + "else rm -f " + OLD + "/adbkey " + OLD + "/adbkey.pub; fi; ";
    }

    private static String dropOld() {
        return "{ cmp -s " + NEW + "/adbkey " + OLD + "/adbkey && rm -f " + OLD + "/adbkey " + OLD + "/adbkey.pub; }; ";
    }
}
