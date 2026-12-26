package app.buddy.assistant;

import java.util.concurrent.Executor;

/**
 * Holds a screen's redraw while a finger is on it: a row or button replaced under the finger loses the tap. What was
 * held is drawn once the finger is gone, after the tap it made. Main thread. Plain Java, so tools/touchhold-test.sh
 * checks it on a computer.
 */
final class TouchHold {
    private final Executor post;
    private final Runnable draw;
    private boolean down, held;
    /** Which touch it is: a new one may begin before the last one's end is dealt with. */
    private int touch;

    /** post: runs work after what the main thread has waiting (a tap is waiting there when the finger lifts). */
    TouchHold(Executor post, Runnable draw) {
        this.post = post;
        this.draw = draw;
    }

    void down() {
        down = true;
        touch++;
    }

    /**
     * The finger is lifted, the touch was taken away, or the screen goes. The hold ends with the posted work, not at
     * once: a redraw already due comes before the tap otherwise, and takes it away with the row.
     */
    void up() {
        final int t = touch;
        post.execute(() -> {
            if (t != touch) return; // (a new touch: its end draws)
            down = false;
            if (!held) return;
            held = false;
            draw.run();
        });
    }

    /** Asked before drawing: true while a finger is down or its tap is still to come, and the drawing then comes by itself. */
    boolean holds() {
        held = down;
        return down;
    }
}
