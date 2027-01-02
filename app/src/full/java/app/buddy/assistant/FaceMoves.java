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

        void rest(Mood mood) {
            eyes[0] = eyes[1] = mood == Mood.PAUSED ? 1 : 0;
            lookX = lookY = shake = 0;
            tilt = 0;
            mouth = tall = 1;
            dots[0] = dots[1] = dots[2] = 0;
        }
    }

    static final float EYE_LINE = 0.3f;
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
    private boolean calm;
    private Act act;
    private long since, actAt, nextAt = NEVER;
    private int turn;
    /** How far it leaned last, and then when its mood changed: it straightens up over EASE_MS. */
    private float leaned, left;
    private static final long EASE_MS = 250;

    Mood mood() {
        return mood;
    }

    /** True when something changed, so the face needs drawing. */
    boolean set(Mood m, boolean loops, long now) {
        if (m == mood && loops == loop) return false;
        mood = m;
        loop = loops;
        act = null;
        left = loop ? leaned : 0;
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
        left = 0;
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
        if (left != 0) {
            float still = 1 - (now - since) / (float) EASE_MS;
            if (still > 0) {
                p.tilt += left * still;
                if (next == NONE || next > FRAME_MS) next = FRAME_MS;
            } else left = 0;
        }
        leaned = p.tilt;
        return next;
    }

    private long pose(long now, Pose p) {
        p.rest(mood);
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
        if (loop) {
            float t = (now - since) / 1000f;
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
