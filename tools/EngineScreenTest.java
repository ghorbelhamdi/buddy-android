package app.buddy.assistant;

public final class EngineScreenTest {
    private static int checks, failed;

    private static void eq(String what, boolean want, boolean got) {
        checks++;
        if (want == got) return;
        failed++;
        System.out.println("FAILED " + what + ": " + got);
    }

    private static final long GAP = EngineScreen.GAP_MS, STUCK = EngineScreen.STUCK_MS, DIM = EngineScreen.DIM_MS;

    private static boolean dim(EngineScreen s, int own, long now) {
        return s.brightness(false, own, now) == EngineScreen.DIM;
    }

    public static void main(String[] a) {
        EngineScreen s = new EngineScreen();
        long t = 1_000_000;
        eq("nothing runs", false, s.hold(true, false, false, "", t));
        eq("a preload, or a model only loaded: no chat's run", false, s.hold(true, false, false, "", t));
        eq("a chat runs, the engine hasn't its request", false, s.hold(true, true, false, "", t));
        eq("loading for it", true, s.hold(true, true, true, "loading 5", t));
        eq("reading", true, s.hold(true, true, true, "reading 32", t + 60_000));
        eq("between two requests", true, s.hold(true, true, false, "", t + 60_000 + GAP - 1));
        eq("a long tool", false, s.hold(true, true, false, "", t + 60_000 + GAP));
        eq("the next request", true, s.hold(true, true, true, "reading 1", t + 200_000));
        eq("the run ended", false, s.hold(true, false, false, "", t + 200_001));
        eq("another run, not this one's gap", false, s.hold(true, true, false, "", t + 200_002));

        s = new EngineScreen();
        s.hold(true, true, true, "writing 1", t);
        eq("paused, stopped, locked or switched off", false, s.hold(false, true, true, "writing 2", t + 1000));
        eq("not dimmed then", false, dim(s, 200, t + 10 * DIM));
        eq("still locked", false, s.hold(false, true, true, "writing 3", t + STUCK * 3));
        eq("unlocked again while it works", true, s.hold(true, true, true, "writing 900", t + STUCK * 4));
        eq("not dimmed right away", false, dim(s, 200, t + STUCK * 4 + 5000));

        s = new EngineScreen();
        s.hold(true, true, true, "writing 1", t);
        eq("pausing for the heat", true, s.hold(true, true, true, "writing 1", t + 2 * 60_000));
        eq("no progress, almost too long", true, s.hold(true, true, true, "writing 1", t + STUCK - 1));
        eq("no progress for too long", false, s.hold(true, true, true, "writing 1", t + STUCK + GAP));
        eq("looks again, for when it moves", true, s.waits());
        eq("locked meanwhile", false, s.hold(false, true, true, "writing 1", t + STUCK + GAP));
        eq("then not", false, s.waits());
        eq("nor in the gap after it", false, s.hold(true, true, false, "", t + STUCK + GAP + 1));
        eq("no request: its next one tells", false, s.waits());
        eq("it moves again", true, s.hold(true, true, true, "writing 2", t + STUCK * 2));
        eq("held, not waiting", false, s.waits());
        eq("the engine crashed, the run goes on", true, s.hold(true, true, false, "", t + STUCK * 2 + 1000));
        eq("and nothing comes", false, s.hold(true, true, false, "", t + STUCK * 2 + GAP));

        s = new EngineScreen();
        s.hold(true, true, true, "writing 1", t);
        eq("just begun", false, dim(s, 200, t + DIM - 1));
        eq("nobody touched it", true, dim(s, 200, t + DIM));
        s.touched(t + DIM + 10);
        eq("touched", false, dim(s, 200, t + DIM + 10));
        eq("left alone again", true, dim(s, 200, t + 2 * DIM + 10));
        eq("the user's own is as dark", false, dim(s, 13, t + 2 * DIM + 10));
        eq("the darkest", false, dim(s, 1, t + 2 * DIM + 10));
        eq("a bit brighter", true, dim(s, 14, t + 2 * DIM + 10));
        eq("still readable", true, EngineScreen.DIM > 0);
        eq("talking to Buddy, a video, a call", true, s.brightness(true, 200, t + 4 * DIM) == -1);
        eq("just after it", false, dim(s, 200, t + 5 * DIM - 1));
        eq("a minute after it", true, dim(s, 200, t + 5 * DIM));
        s.hold(true, false, false, "", t + 2 * DIM + 11);
        eq("let go: the user's brightness", true, s.brightness(false, 200, t + 2 * DIM + 11) == -1);

        System.out.println(checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
