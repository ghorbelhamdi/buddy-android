package app.buddy.assistant;

/**
 * Whether a finger that moves presses what it started on: a button is pressed as long as the finger lifts on it, however
 * far it moved meanwhile, and long-pressed when it hardly moved for long enough. Such a stroke is judged like a tap
 * (ScreenGuard.presses). A list or page that moves along with the finger takes the touch from the button, so ordinary
 * scrolling isn't. Plain rules, without Android: tools/stroke-press-test.sh runs them. Lengths in px, times in ms.
 */
final class StrokePress {
    /** The button's place on the screen. */
    int left, top, right, bottom;
    /** Web page: it drops a press as soon as the finger moves. */
    boolean web;
    /** Something around the button scrolls up and down, or sideways. */
    boolean vertical, sideways;
    /** A switch, which also follows a finger that leaves it. */
    boolean checkable;
    /** The phone's own: how far a finger may stray in a tap, how long a long press takes, and the screen's height. */
    int slop, longPressMs, screenHeight;

    boolean presses(int x1, int y1, int x2, int y2, long ms) {
        int dx = Math.abs(x2 - x1), dy = Math.abs(y2 - y1);
        double length = Math.hypot(dx, dy);
        if (length <= slop || ms * slop / length >= longPressMs) return true;
        if (web) return false;
        if (checkable && dx >= dy) return true;
        if (x2 < left - slop || x2 > right + slop || y2 < top - slop || y2 > bottom + slop) return false;
        if (dy > dx) return !vertical || dy <= 2 * slop;
        // (a pager can be set not to follow the finger, so only a page in it goes by, not a button)
        return !sideways || dx <= 2 * slop || bottom - top <= screenHeight / 3;
    }

    /** The same where nothing can be read: only a stroke up or down that is longer than a button is high passes for a scroll. */
    static boolean blind(int x1, int y1, int x2, int y2, float density) {
        int dx = Math.abs(x2 - x1), dy = Math.abs(y2 - y1);
        return dy <= dx || dy < 120 * density;
    }
}
