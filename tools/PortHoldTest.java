package app.buddy.assistant;

/** Run by tools/port-hold-test.sh. */
public final class PortHoldTest {
    private static int checks, failed;

    private static void check(String what, boolean got, boolean want) {
        checks++;
        if (got == want) return;
        failed++;
        System.out.println("FAIL " + what + ": " + got);
    }

    public static void main(String[] a) throws Exception {
        PortHold p = new PortHold();
        check("nothing is sent before the port is held", p.await(20), false);
        p.held();
        check("held", p.await(0), true);
        check("nobody else had it", p.wasTaken(), false);

        p = new PortHold(); // an update: the process before is still ending
        p.refused(1000);
        p.refused(5900);
        check("an earlier Buddy still ending isn't another app", p.wasTaken() || p.taken(), false);
        final PortHold q = p;
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(50);
            } catch (InterruptedException ignored) {
            }
            q.held();
        });
        t.start();
        check("who waits goes on once it is held", p.await(5000), true);
        t.join();

        p = new PortHold();
        p.refused(1000);
        p.refused(1000 + PortHold.OWN_MS);
        check("another app has it", p.taken(), true);
        long at = System.nanoTime();
        check("nobody waits for that one", p.await(60_000) || System.nanoTime() - at > 5_000_000_000L, false);
        check("known when the port comes free: the token is replaced first", p.wasTaken(), true);
        p.held();
        check("then all goes on", p.await(0) && !p.taken() && !p.wasTaken(), true);
        p.lost();
        check("lost: nothing is sent", p.await(20), false);
        p.refused(900_000);
        check("a new refusal counts from its own beginning", p.taken(), false);
        System.out.println("port: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
