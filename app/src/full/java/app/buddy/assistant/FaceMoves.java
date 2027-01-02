package app.buddy.assistant;

/**
 * When and how Buddy moves on the bubble (LiveFace draws it): its own face, or a still picture of the user's, which
 * leans and sways as a whole. Plain Java: tools/face-moves-test.sh.
 *
 * At rest it is exactly the still drawing, and between two moves it asks for no frames at all: a phone shows the
 * bubble all day. Idle, it opens its eyes and looks around for a second or two, ever more rarely. Only while an agent
 * works, or a finger drags it, does it move all the time, at FRAME_MS (or CALM_MS) instead of the display's own rate.
 */
final class FaceMoves {
    enum Mood {IDLE, WORKING, PAUSED, DRAGGED, BRACED}

    /** What to draw. An eye: 0 happily closed, EYE_LINE a line, 1 wide open. */
    static final class Pose {
        final float[] eyes = new float[2];
        /** Where the open eyes look, the mouth's height (1: as drawn), the whole expression's shift, the dots' rise. */
        float lookX, lookY, mouth, shake;
        final float[] dots = new float[3];
        /** A picture of the user's: how far it leans, in degrees, and its height (1: as it is). */
        float tilt, tall;
        /** As a hologram: its light (0 none, HOLO_REST at rest, 1 at work), how high it floats, where the scan line is (0 top to 1, or -1). */
        float glow, rise, scan;

        void rest(Mood mood) {
            eyes[0] = eyes[1] = mood == Mood.PAUSED ? 1 : 0;
            lookX = lookY = shake = 0;
            tilt = 0;
            mouth = tall = 1;
            glow = rise = 0;
            scan = -1;
            dots[0] = dots[1] = dots[2] = 0;
        }
    }

    static final float EYE_LINE = 0.3f, HOLO_REST = 0.5f;
    static final long FRAME_MS = 33, CALM_MS = 66;
    /** No more frames until something changes. */
    static final long NONE = -1;
    private static final long NEVER = Long.MAX_VALUE;

    private enum Act {
        GLANCE(2000), BLINK(1500), GIGGLE(900), WINK(900), LOOK_UP(1800), LIDS(160);
        final long ms;

        Act(long ms) {
            this.ms = ms;
        }
    }

    private static final Act[] IDLE_ACTS = {Act.GLANCE, Act.WINK, Act.BLINK, Act.GIGGLE};

    private Mood mood = Mood.IDLE;
    /** Moves by itself; else only when greeted (once each time the phone is unlocked). */
    private boolean loop;
    private boolean holo;
    private boolean calm;
    private Act act;
    private long since, actAt, nextAt = NEVER;
    private int turn;
    /** Its lean, light and height last, and when its mood changed: from those it goes over to the new ones in EASE_MS. */
    private final float[] last = new float[3], from = new float[3];
    private boolean easing;
    private static final long EASE_MS = 300;

    Mood mood() {
        return mood;
    }

    boolean holo() {
        return holo;
    }

    boolean loops() {
        return loop;
    }

    /** As it stands still. */
    void rest(Pose p) {
        p.rest(mood);
        if (holo) p.glow = HOLO_REST;
    }

    /** True when something changed, so the face needs drawing. */
    boolean set(Mood m, boolean loops, boolean hologram, long now) {
        if (m == mood && loops == loop && hologram == holo) return false;
        holo = hologram;
        mood = m;
        loop = loops;
        act = null;
        easing = loop;
        System.arraycopy(last, 0, from, 0, last.length);
        since = now;
        nextAt = loop ? now + gap(now) : NEVER;
        return true;
    }

    /** The agent works in the background and the phone is free: the dots move at half the frames. */
    void calm(boolean on) {
        calm = on;
    }

    /** The phone was unlocked, or the face came on: a look around now. */
    void greet(long now) {
        since = now;
        easing = false;
        act = null;
        nextAt = now;
    }

    /** A task went well. */
    void cheer(long now) {
        if (mood != Mood.IDLE || !loop) return;
        act = Act.GIGGLE;
        actAt = now;
    }

    /** Fills in how the face is now; returns when it has to be drawn again, in ms, or NONE. */
    long frame(long now, Pose p) {
        long next = pose(now, p);
        if (easing && now - since >= EASE_MS) easing = false;
        if (easing) {
            float k = (now - since) / (float) EASE_MS, l = p.tilt, g = p.glow, r = p.rise;
            p.tilt = from[0] + (l - from[0]) * k;
            p.glow = from[1] + (g - from[1]) * k;
            p.rise = from[2] + (r - from[2]) * k;
            if (p.tilt != l || p.glow != g || p.rise != r) next = next == NONE ? FRAME_MS : Math.min(next, FRAME_MS);
        }
        last[0] = p.tilt;
        last[1] = p.glow;
        last[2] = p.rise;
        return next;
    }

    private long pose(long now, Pose p) {
        rest(p);
        if (act != null && now - actAt >= act.ms) {
            act = null;
            nextAt = loop ? now + gap(now) : NEVER;
        }
        if (act == null && now >= nextAt) {
            act = pick();
            actAt = now;
            if (act == null) nextAt = NEVER;
        }
        boolean moving = act != null;
        if (moving) play(act, now - actAt, p);
        if (holo && moving && act != Act.LIDS) { // it lights up, and the line goes over it once
            p.glow = HOLO_REST + (1 - HOLO_REST) * swell(now - actAt, act.ms, 300);
            p.scan = (now - actAt) / (float) act.ms;
            p.rise = 2.5f * swell(now - actAt, act.ms, 400);
        }
        if (loop) {
            float t = (now - since) / 1000f;
            if (holo && (mood == Mood.WORKING || mood == Mood.DRAGGED)) { // it floats
                p.glow = 1;
                p.rise = 3 + 1.8f * (float) Math.sin(2 * Math.PI * t / 2.6f);
                p.scan = t % 2.8f < 1.5f ? t % 2.8f / 1.5f : -1;
            }
            switch (mood) {
                case WORKING: // one after the other, as in a chat where someone types
                    for (int i = 0; i < 3; i++) p.dots[i] = 2.4f * Math.max(0, (float) Math.sin(2 * Math.PI * (t / 1.2f - i * 0.15f)));
                    p.tilt += 4 * (float) Math.sin(2 * Math.PI * t / 2.4f);
                    return moving || !calm ? FRAME_MS : CALM_MS;
                case DRAGGED:
                    p.mouth = 1 + 0.1f * (float) Math.sin(2 * Math.PI * t / 0.5f);
                    p.tilt = 6 * (float) Math.sin(2 * Math.PI * t / 0.8f);
                    return FRAME_MS;
                case BRACED:
                    p.shake = 0.8f * (float) Math.sin(2 * Math.PI * t / 0.15f);
                    return FRAME_MS;
                default:
            }
        }
        return moving ? FRAME_MS : nextAt == NEVER ? NONE : nextAt - now;
    }

    private Act pick() {
        switch (mood) {
            case IDLE:
                return IDLE_ACTS[turn++ % IDLE_ACTS.length];
            case WORKING:
                return loop ? Act.LOOK_UP : null;
            case PAUSED:
                return Act.LIDS;
            default:
                return null;
        }
    }

    /** The longer nothing happens, the more rarely it moves. */
    private long gap(long now) {
        long age = now - since;
        return age < 60_000 ? 6_000 : age < 5 * 60_000 ? 12_000 : 30_000;
    }

    private static void play(Act act, long t, Pose p) {
        float open;
        switch (act) {
            case GLANCE: // to one side, a blink, to the other
                open = swell(t, act.ms, 180) * blink(t, 1000);
                p.eyes[0] = p.eyes[1] = open;
                p.lookX = 2f * (swell(t - 200, 800, 120) - swell(t - 1000, 800, 120));
                p.tilt = 7 * (swell(t - 100, 900, 250) - swell(t - 1000, 900, 250));
                break;
            case BLINK:
                p.eyes[0] = p.eyes[1] = swell(t, act.ms, 180) * blink(t, 550) * blink(t, 850);
                p.tall = 1 - 0.07f * swell(t, act.ms, 150) * (float) Math.abs(Math.sin(Math.PI * t / 500f)); // (nods)
                break;
            case GIGGLE:
                p.mouth = 1 + 0.3f * swell(t, act.ms, 150) * (float) Math.abs(Math.sin(Math.PI * t / 300f));
                p.tilt = 5 * swell(t, act.ms, 150) * (float) Math.sin(2 * Math.PI * t / 300f);
                break;
            case WINK: // one eye opens, the other stays closed
                p.eyes[0] = swell(t, act.ms, 150);
                p.mouth = 1 + 0.15f * swell(t, act.ms, 150);
                p.tilt = -8 * swell(t, act.ms, 250);
                break;
            case LOOK_UP:
                p.eyes[0] = p.eyes[1] = swell(t, act.ms, 180) * blink(t, 900);
                p.lookX = 1.4f * swell(t, act.ms, 250);
                p.lookY = -1.4f * swell(t, act.ms, 250);
                break;
            case LIDS:
                p.eyes[0] = p.eyes[1] = blink(t, act.ms / 2);
                break;
        }
    }

    /** 0 to 1, a while there, and back to 0 at ms, smoothly. */
    private static float swell(long t, long ms, long edge) {
        float x = Math.max(0, Math.min(1, Math.min(t, ms - t) / (float) edge));
        return x * x * (3 - 2 * x);
    }

    /** 1, but for a moment around at: open eyes close to a line. */
    private static float blink(long t, long at) {
        return 1 - (1 - EYE_LINE) * Math.max(0, 1 - Math.abs(t - at) / 80f);
    }
}
