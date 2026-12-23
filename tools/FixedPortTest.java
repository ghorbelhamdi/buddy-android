package app.buddy.assistant;

/** Prints the shell lines tools/fixedport-test.sh runs with a stand-in adb. */
public final class FixedPortTest {
    public static void main(String[] a) {
        if ("open".equals(a[0])) {
            // as Background.launch has it: in the loops over ports and addresses, once $d is connected
            System.out.println("ok=''; for p in 40001 40002; do for h in 127.0.0.1 10.0.0.2; do d=$h:$p; ok=1; "
                    + FixedPort.open() + "echo HELPER $d; break; done; [ -n \"$ok\" ] && break; done; echo END");
        } else System.out.println(FixedPort.close() + "echo END");
    }
}
