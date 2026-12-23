package app.buddy.assistant;

/**
 * The option "Start again without Wi-Fi" (Settings → Background mode): the phone's debugging also listens on one port
 * of Buddy's choice. Wireless debugging needs Wi-Fi and changes its port, so once the helper was gone (some phones end
 * it when a cable is plugged in or out) nothing could start it again away from Wi-Fi. adb's own "tcpip" command asks for
 * the port: Android keeps it until the phone restarts, takes the key Buddy is paired with there, and starts its
 * debugging service anew at once, which ends whatever ran under it. So it is asked for just before the helper is
 * started, never while one runs. "usb" gives the port up again, with the same new start.
 * Only shell lines here, no Android: tools/fixedport-test.sh runs them with a stand-in adb.
 */
final class FixedPort {
    /** Outside the range Wireless debugging picks from, and none of Buddy's other ports. */
    static final int PORT = 8774;
    private static final String HERE = "127.0.0.1:" + PORT;

    private FixedPort() {
    }

    /**
     * In launch's loop, once $d is connected: asks for the port and goes on over it ($d is then its address). When it
     * doesn't answer there, says FIXED=no and leaves the loop: Wireless debugging has a new port by then as well.
     */
    static String open() {
        return "adb -s $d tcpip " + PORT + " >/dev/null 2>&1; s=''; for i in 1 2 3 4 5 6 7 8 9 10; do sleep 1; "
                + connect() + "[ \"$s\" = device ] && break; done; "
                + "if [ \"$s\" = device ]; then echo FIXED=yes; adb disconnect $d >/dev/null 2>&1; d=" + HERE + "; "
                + "else echo \"FIXED=no $s\"; break; fi; ";
    }

    /** Gives the port up, over the port itself. */
    static String close() {
        return connect() + "if [ \"$s\" = device ]; then adb -s " + HERE + " usb >/dev/null 2>&1; echo CLOSED=yes; "
                + "else echo \"CLOSED=no $s\"; fi; ";
    }

    private static String connect() {
        return "timeout 5 adb connect " + HERE + " >/dev/null 2>&1; s=$(timeout 5 adb -s " + HERE + " get-state 2>&1); ";
    }
}
