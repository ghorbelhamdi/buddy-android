package app.buddy.assistant;

/** See tools/face-moves-test.sh. */
public final class FaceMovesTest {
    private static int bad;
    /** The biggest step of the lean in the last run, in degrees. */
    private static float lean;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "ok    " : "WRONG ") + what);
        if (!ok) bad++;
    }

    /** Runs the face from `from` for `ms`, as LiveFace does: {frames, longest wait, 1 when every pose was sound, biggest step of an eye}. */
    private static double[] run(FaceMoves f, long from, long ms) {
        FaceMoves.Pose p = new FaceMoves.Pose();
        long t = from, longest = 0;
        int frames = 0;
        boolean sound = true;
        float last = -1;
        float lastTilt = 0;
        lean = 0;
        double step = 0;
        while (t < from + ms) {
            long next = f.frame(t, p);
            frames++;
            for (float e : p.eyes) sound &= e >= 0 && e <= 1;
            sound &= Math.abs(p.tilt) <= 12 && p.tall > 0.9f && p.tall <= 1;
            if (last >= 0) lean = Math.max(lean, Math.abs(p.tilt - lastTilt));
            lastTilt = p.tilt;
            for (float d : p.dots) sound &= d >= 0 && d <= 2.5f;
            sound &= Math.abs(p.lookX) <= 2.1f && Math.abs(p.lookY) <= 2.1f && p.mouth > 0.8f && p.mouth < 1.35f && Math.abs(p.shake) <= 1;
            if (last >= 0) step = Math.max(step, Math.abs(p.eyes[0] - last));
            last = p.eyes[0];
            if (next == FaceMoves.NONE) return new double[]{frames, -1, sound ? 1 : 0, step};
            if (next < 1) return new double[]{frames, longest, 0, step}; // (it would spin)
            longest = Math.max(longest, next);
            t += next;
        }
        return new double[]{frames, longest, sound ? 1 : 0, step};
    }

    private static boolean atRest(FaceMoves f, long t, FaceMoves.Mood m) {
        FaceMoves.Pose p = new FaceMoves.Pose(), r = new FaceMoves.Pose();
        f.frame(t, p);
        r.rest(m);
        return p.eyes[0] == r.eyes[0] && p.eyes[1] == r.eyes[1] && p.lookX == 0 && p.lookY == 0 && p.mouth == 1 && p.shake == 0 && p.tilt == 0 && p.tall == 1
                && p.dots[0] == 0 && p.dots[1] == 0 && p.dots[2] == 0;
    }

    public static void main(String[] a) {
        FaceMoves f = new FaceMoves();
        f.set(FaceMoves.Mood.IDLE, true, false, 1000);
        check("idle starts as the still drawing", atRest(f, 1000, FaceMoves.Mood.IDLE));
        double[] r = run(f, 1000, 60_000);
        check("idle moves in the first minute, " + (int) r[0] + " frames, and waits without frames in between", r[0] > 100 && r[0] < 500 && r[1] >= 5_900);
        check("every pose is sound", r[2] == 1);
        check("eyes never jump (biggest step " + String.format("%.2f", r[3]) + ")", r[3] < 0.45);
        check("a picture never jerks (biggest step " + String.format("%.1f", lean) + " degrees)", lean < 5.5);
        r = run(f, 61_000, 3600_000);
        check("an hour idle: " + (int) r[0] + " frames (a display at 120 Hz draws 432000)", r[0] < 6_000 && r[1] >= 29_000);

        f.set(FaceMoves.Mood.WORKING, true, false, 0);
        r = run(f, 0, 10_000);
        check("working: 30 frames a second at most (" + (int) r[0] + " in 10 s)", r[0] >= 290 && r[0] <= 304 && r[2] == 1);
        f.set(FaceMoves.Mood.IDLE, true, false, 0);
        f.set(FaceMoves.Mood.WORKING, true, false, 0);
        f.calm(true);
        r = run(f, 0, 6_000);
        check("working in the background: 15 a second (" + (int) r[0] + " in 6 s, the first 0.25 s straightening up)", r[0] <= 96);

        FaceMoves h = new FaceMoves();
        FaceMoves.Pose o = new FaceMoves.Pose();
        h.set(FaceMoves.Mood.IDLE, true, true, 0);
        long calm = h.frame(1000, o);
        check("a hologram at rest: its light, and no frames", o.glow == FaceMoves.HOLO_REST && o.rise == 0 && o.scan < 0 && calm > 1000);
        h.set(FaceMoves.Mood.WORKING, true, true, 1000);
        float glow = 0, high = 0, jump = 0, before = 0;
        boolean swept = false, within = true;
        for (long t = 1000; t < 11_000; t += h.frame(t, o)) {
            jump = Math.max(jump, Math.abs(o.rise - before));
            before = o.rise;
            glow = Math.max(glow, o.glow);
            high = Math.max(high, o.rise);
            swept |= o.scan > 0.5f;
            within &= o.scan <= 1 && o.rise >= 0 && o.glow >= 0;
        }
        check("at work it lights up, floats smoothly and the line goes over it", glow == 1 && high > 4 && high < 5 && swept && within && jump < 0.8);
        h.set(FaceMoves.Mood.IDLE, true, true, 11_000);
        h.frame(11_000, o);
        boolean stays = Math.abs(o.rise - before) < 0.8;
        h.frame(11_400, o);
        check("after work it comes down softly", stays && o.rise == 0 && o.glow == FaceMoves.HOLO_REST);

        FaceMoves w = new FaceMoves();
        FaceMoves.Pose q = new FaceMoves.Pose();
        w.set(FaceMoves.Mood.WORKING, true, false, 0);
        w.frame(600, q);
        float was = q.tilt;
        w.set(FaceMoves.Mood.IDLE, true, false, 600);
        long soon = w.frame(600, q);
        check("work ends while it leans " + Math.round(was) + " degrees: it straightens up, then waits", was > 3 && Math.abs(q.tilt - was) < 0.01f
                && soon == FaceMoves.FRAME_MS && w.frame(725, q) == FaceMoves.FRAME_MS && q.tilt < was && w.frame(900, q) > 1000 && q.tilt == 0);

        for (FaceMoves.Mood m : FaceMoves.Mood.values()) {
            FaceMoves g = new FaceMoves();
            g.set(m, false, false, 0);
            check(m + ", only when unlocked: still, and no frames", atRest(g, 0, m) && g.frame(0, new FaceMoves.Pose()) == FaceMoves.NONE);
            g.greet(1000);
            r = run(g, 1000, 60_000);
            check(m + ", greeted: at most one move, then still for good (" + (int) r[0] + " frames)", r[1] == -1 && r[0] <= 70 && atRest(g, 90_000, m));
        }

        f = new FaceMoves();
        f.set(FaceMoves.Mood.IDLE, true, false, 0);
        f.cheer(100);
        FaceMoves.Pose p = new FaceMoves.Pose();
        f.frame(250, p);
        check("a task that went well: a bigger smile", p.mouth > 1.1f);
        f.set(FaceMoves.Mood.WORKING, true, false, 300);
        f.cheer(300);
        f.frame(450, p);
        check("no cheer while it works again", p.mouth == 1);
        check("the same face again changes nothing", !f.set(FaceMoves.Mood.WORKING, true, false, 500));

        System.out.println(bad == 0 ? "all right" : bad + " wrong");
        System.exit(bad == 0 ? 0 : 1);
    }
}
