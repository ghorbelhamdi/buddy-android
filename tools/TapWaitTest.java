package app.buddy.assistant;

/** Run by tools/tapwait-test.sh. */
public final class TapWaitTest {
    private static int checks, failed;

    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) {
            failed++;
            System.out.println("FAIL " + what);
        }
    }

    private static void later(long ms, Runnable r) {
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(ms);
            } catch (InterruptedException e) {
                return;
            }
            r.run();
        });
        t.setDaemon(true);
        t.start();
    }

    /** How long that wait took, in ms, or -1 when it ended another way. */
    private static long took(TapWait w, long ms, java.util.function.BooleanSupplier gone, TapWait.End want) throws Exception {
        long t0 = System.nanoTime();
        TapWait.End end = w.await(ms, gone);
        return end == want ? (System.nanoTime() - t0) / 1_000_000 : -1;
    }

    public static void main(String[] a) throws Exception {
        TapWait w = new TapWait();
        final TapWait tapped = w;
        later(100, tapped::open);
        long ms = took(w, 5000, () -> false, TapWait.End.OPENED);
        check("a tap ends the wait at once", ms >= 0 && ms < 900);
        check("it is open", w.opened() && !w.over());
        check("a second tap opens nothing", !w.open());

        w = new TapWait();
        ms = took(w, 300, () -> false, TapWait.End.LATE);
        check("no tap: late after its time", ms >= 290 && ms < 900);
        check("a tap after that opens nothing", !w.open() && !w.opened());

        w = new TapWait();
        ms = took(w, 60_000, () -> true, TapWait.End.LATE);
        check("the run is over: it ends", ms >= 0 && ms < 900);
        check("and a tap opens nothing", !w.open());

        w = new TapWait();
        final TapWait closed = w;
        later(100, () -> closed.answer(false));
        ms = took(w, 5000, () -> false, TapWait.End.CLOSED);
        check("closed by the user", ms >= 0 && ms < 900);
        check("a tap on its notice after that opens nothing", !w.open());

        w = new TapWait();
        w.answer(true);
        check("Buddy can open it itself", w.await(5000, () -> false) == TapWait.End.DIRECT);
        check("then its screen still opens", !w.over() && w.open());

        w = new TapWait();
        w.answer(true);
        w.await(5000, () -> false);
        check("a second card waits anew", w.await(50, () -> false) == TapWait.End.LATE);

        // the tap and the end at the same moment: exactly one of them counts, whichever it is
        int both = 0, neither = 0;
        for (int i = 0; i < 300; i++) {
            TapWait r = new TapWait();
            boolean[] came = {false};
            Thread t = new Thread(() -> came[0] = r.open());
            t.start();
            TapWait.End end = r.await(0, () -> false);
            t.join();
            if (came[0] && end != TapWait.End.OPENED) both++;
            if (!came[0] && end == TapWait.End.OPENED) neither++;
        }
        check("a tap in the last moment opens the screen or nothing, never half", both == 0 && neither == 0);

        w = new TapWait();
        check("opened by itself, without a card", w.open());
        w = new TapWait();
        w.end();
        check("the call ended: its screen has nothing to do", !w.open());

        System.out.println("tapwait: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
