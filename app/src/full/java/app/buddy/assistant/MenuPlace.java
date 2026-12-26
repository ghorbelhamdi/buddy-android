package app.buddy.assistant;

/**
 * Where the bubble's menu goes (see RadialMenu), in screen pixels: its actions in a column over the bubble, the first
 * one next to it; under it when the bubble is high; closer together when neither side has the room for them all; and
 * beside it, towards the middle, when the screen is too low even for that (landscape). Plain numbers, so it is tested
 * on a computer (tools/menu-place-test.sh).
 */
final class MenuPlace {
    /** The column's centre, and each action's (the first action's first). */
    final int x;
    final int[] y;
    /** An action's circle across, and from one action's centre to the next one's. */
    final int circle, pitch;
    final boolean beside;

    /**
     * left, top, right, bottom: the room on the screen. cx, cy: the bubble's centre; clear: how far from it the first
     * circle starts. right side: the bubble sits there. circle, pitch: as wanted; least: the least pitch over or under
     * the bubble (beside it the pitch is whatever fits); air: at least that much between two circles.
     */
    MenuPlace(int left, int top, int right, int bottom, int cx, int cy, int clear, boolean onRight, int n,
              int circle, int pitch, int least, int air) {
        int up = cy - clear - top, down = bottom - cy - clear, all = (n - 1) * pitch + circle;
        boolean over = up >= all || down < all && up >= down;
        int p = Math.min(pitch, fits(over ? up : down, n, circle, pitch, air));
        beside = p < least && n > 1 || Math.max(up, down) < circle;
        if (beside) p = Math.min(pitch, fits(bottom - top, n, circle, pitch, air));
        this.pitch = p;
        this.circle = n > 1 ? Math.min(circle, p - air) : circle;
        int half = this.circle / 2;
        y = new int[n];
        if (beside) {
            x = onRight ? cx - clear - half : cx + clear + half;
            int tall = (n - 1) * p, first = Math.max(top + half, Math.min(cy - tall / 2, bottom - half - tall));
            for (int i = 0; i < n; i++) y[i] = first + i * p;
        } else {
            x = Math.max(left + half, Math.min(cx, right - half));
            for (int i = 0; i < n; i++) y[i] = over ? cy - clear - half - i * p : cy + clear + half + i * p;
        }
    }

    /** The pitch at which n circles fill this much room: a circle gets smaller only where it must. */
    private static int fits(int room, int n, int circle, int pitch, int air) {
        if (n < 2) return pitch;
        int p = (room - circle) / (n - 1);
        return p - air >= circle ? p : (room + air) / n;
    }

    /** The action a finger is on (rows as high as the pitch, from x1 to x2), or -1. */
    int at(float fx, float fy, float x1, float x2) {
        if (fx < x1 || fx > x2) return -1;
        for (int i = 0; i < y.length; i++) if (Math.abs(fy - y[i]) <= pitch / 2f) return i;
        return -1;
    }
}
