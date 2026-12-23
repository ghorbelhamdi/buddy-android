package app.buddy.assistant;

import java.util.ArrayDeque;

/**
 * How far an agent's update or first install is (Account.update, Account.install), from what it says of it
 * (linux/buddy-progress): bytes that came in, packages put in place, files compiled, each of how many. Nothing here goes
 * by a clock: without a size there is no share, only what has come so far. No Android here: tools/update-test.sh runs it.
 */
final class UpdateProgress {
    /** Looking for the version; its download; the packages it needs; those put in place; the rest; tried; its lists. */
    static final int FIND = 0, DOWNLOAD = 1, PACKAGES = 2, PLACE = 3, INSTALL = 4, CHECK = 5, LISTS = 6;
    /** Before an install's own download: Buddy's Linux, then the tools the agent needs. */
    static final int LINUX = -2, TOOLS = -1;
    /** The speed is that of the last seconds. */
    private static final long WINDOW = 5000;
    /** Nothing came for this long: without a network that is why; with one, after a while the server is the reason. */
    static final long STILL_OFFLINE = 3000, STILL_ONLINE = 20_000;

    /** What a screen shows of it. share: 0 to 1, or -1 when it isn't known; total 0: not known; speed in bytes a second. */
    static final class Look {
        int phase;
        long done, total, speed;
        float share = -1;
        boolean waiting;
    }

    private int phase;
    private long done, total, movedAt;
    /** The download's size was said; or it wasn't, and the packages after it have one (Hermes). */
    private boolean sized, packages;
    private float share = -1;
    private final ArrayDeque<long[]> came = new ArrayDeque<>();

    synchronized void start(long now) {
        phase = FIND;
        done = total = 0;
        sized = packages = false;
        share = -1;
        came.clear();
        movedAt = now;
    }

    /** An install begins, with Buddy's Linux. (The agent's own part then begins as an update does: start.) */
    synchronized void install(long now) {
        start(now);
        phase = LINUX;
    }

    /** The tools come in. */
    synchronized void tools(long now) {
        start(now);
        phase = TOOLS;
    }

    /** A line's words after BUDDY_PROGRESS: "<what> <done> <total>". Others are left. */
    synchronized void read(String line, long now) {
        String[] w = line.trim().split("\\s+");
        if (w.length != 3 || phase >= CHECK) return;
        int p = "download".equals(w[0]) ? DOWNLOAD : "packages".equals(w[0]) ? PACKAGES : "place".equals(w[0]) ? PLACE
                : "install".equals(w[0]) ? INSTALL : "tools".equals(w[0]) ? TOOLS : LINUX;
        long d, t;
        try {
            d = Long.parseLong(w[1]);
            t = Long.parseLong(w[2]);
        } catch (NumberFormatException e) {
            return;
        }
        // (the tools' lines count in their own step only)
        if (p == LINUX || (p == TOOLS) != (phase == TOOLS) || p < phase && phase != INSTALL) return;
        if (d < 0 || t < 0 || t > 0 && d > t) return;
        if (p != phase) {
            phase = p;
            done = 0;
            came.clear();
            movedAt = now;
        }
        if (d != done) movedAt = now;
        done = d;
        total = t;
        if (p == DOWNLOAD) {
            came.addLast(new long[]{now, d});
            // (one from before the window stays: the speed is from there)
            while (came.size() > 2 && secondAt() <= now - WINDOW) came.removeFirst();
            if (sized && t == 0) share = -1; // (the size it said was not this file's)
            sized = t > 0;
        } else if (p == PACKAGES) packages = true;
        // Where the download has a size it is nearly all of the work. Where it has none (Hermes's, from GitHub), what
        // comes after it is counted: its packages, and the thousands of files compiled, which take longest.
        // (the tools have no share: the agent's download, whose size isn't known yet, is most of an install)
        float of = t > 0 ? (float) d / t : 0;
        float s = p == TOOLS ? -1 : p == DOWNLOAD ? t > 0 ? 0.9f * of : -1
                : p == PACKAGES ? t > 0 ? 0.2f * of : -1
                : p == PLACE ? packages && t > 0 ? 0.2f + 0.25f * of : -1
                : sized ? 0.9f + 0.05f * of : packages && t > 0 ? 0.45f + 0.5f * of : -1;
        if (s > share) share = s;
    }

    private long secondAt() {
        java.util.Iterator<long[]> i = came.iterator();
        i.next();
        return i.next()[0];
    }

    /** The new version is there and is being tried. */
    synchronized void check() {
        if (phase < CHECK) next(CHECK, 0.95f);
    }

    /** The update is over, the agent's lists are looked at again. */
    synchronized void lists() {
        next(LISTS, 0.98f);
    }

    private void next(int p, float s) {
        phase = p;
        done = total = 0;
        if (share >= 0) share = Math.max(share, s); // (never known: it doesn't become so by coming to an end)
    }

    synchronized Look look(long now, boolean online) {
        Look l = new Look();
        l.phase = phase;
        l.done = done;
        l.total = total;
        l.share = share;
        boolean fetches = phase <= PACKAGES;
        // (looking for the version says nothing as it goes, nor do an install's first steps while they unpack: there
        // only the missing network tells)
        l.waiting = fetches && (online ? phase > FIND && now - movedAt >= STILL_ONLINE : now - movedAt >= STILL_OFFLINE);
        if (phase == DOWNLOAD && !l.waiting && came.size() > 1) {
            long[] a = came.peekFirst();
            // (nothing came since the last line: that time counts too)
            long ms = Math.max(came.peekLast()[0], now - 1000) - a[0];
            if (ms >= 1000) l.speed = Math.max(0, (done - a[1]) * 1000 / ms);
        }
        return l;
    }
}
