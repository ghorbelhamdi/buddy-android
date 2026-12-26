package app.buddy.assistant;

/** Prints the shell lines tools/adbkey-test.sh runs with a stand-in adb. */
public final class AdbKeyTest {
    public static void main(String[] a) {
        boolean own = System.getenv("UNBOUND") == null; // Buddy's folder is bound at AdbKey.DIR
        String start = AdbKey.START;
        switch (a[0]) {
            case "launch": // as Background.launch has it, once per address
                System.out.println(AdbKey.home(own, true) + start + "s=$(adb -s x get-state); echo \"$s\"; "
                        + "if [ \"$s\" = device ]; then " + AdbKey.used() + "echo HELPER; fi");
                break;
            case "ports": // launch's loop, over two addresses: which one the helper is started on
                System.out.println("read -r proof; " + AdbKey.home(own, true) + start + "for p in 1 2; do for h in here; do d=$h:$p; "
                        + "s=$(adb -s $d get-state); if [ \"$s\" = device ]; then " + AdbKey.proved("content call") + "echo HELPER $d; "
                        + "break 2; fi; done; done; echo END");
                break;
            case "pair":
                System.out.println(AdbKey.home(own, "paired".equals(a[1])) + start + "echo END");
                break;
            case "update":
                System.out.println(AdbKey.home(own, true) + AdbKey.tryOn(8774) + "echo END");
                break;
            default:
                System.out.println(AdbKey.home(own, true) + AdbKey.forget() + "echo END");
        }
    }
}
