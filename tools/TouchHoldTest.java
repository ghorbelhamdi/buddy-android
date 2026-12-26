package app.buddy.assistant;

import java.util.ArrayDeque;

/** TouchHold on a computer, run by tools/touchhold-test.sh. The test plays the main thread and its queue. */
public final class TouchHoldTest {
    static int n, failed, drawn;
    static final ArrayDeque<Runnable> queue = new ArrayDeque<>();
    static TouchHold hold;

    static void render() {
        if (!hold.holds()) drawn++;
    }

    static void drain() {
        while (!queue.isEmpty()) queue.poll().run();
    }

    static void fresh() {
        queue.clear();
        drawn = 0;
        hold = new TouchHold(queue::add, TouchHoldTest::render);
    }

    public static void main(String[] args) {
        fresh();
        render();
        check("no finger: drawn at once", drawn == 1);
        hold.down();
        render();
        render();
        check("a finger down: not drawn", drawn == 1);
        int[] atTap = {-1};
        queue.add(() -> atTap[0] = drawn); // (the tap, which Android posts as the finger lifts)
        hold.up();
        drain();
        check("the tap comes before the redraw", atTap[0] == 1);
        check("drawn once after the finger", drawn == 2);
        hold.down();
        hold.up();
        drain();
        check("a tap with nothing held draws nothing", drawn == 2);

        fresh();
        hold.down();
        queue.add(TouchHoldTest::render); // (a redraw that was due while the main thread was busy)
        queue.add(() -> atTap[0] = drawn);
        hold.up();
        drain();
        check("a redraw due before the tap waits for it", atTap[0] == 0);
        check("and comes after it, once", drawn == 1);
        render();
        check("then drawn at once again", drawn == 2);

        fresh();
        hold.down();
        render();
        hold.up();
        hold.down();
        drain();
        check("a second finger before the redraw holds it on", drawn == 0);
        hold.up();
        drain();
        check("and it still comes", drawn == 1);

        fresh();
        hold.down();
        render();
        hold.up();
        render();
        drain();
        check("a drawing that came first isn't done twice", drawn == 1);

        System.out.println(failed == 0 ? "TouchHoldTest: all " + n + " checks passed" : "TouchHoldTest: " + failed + " of " + n + " checks FAILED");
        if (failed > 0) System.exit(1);
    }

    static void check(String what, boolean ok) {
        n++;
        if (!ok) {
            failed++;
            System.out.println("FAIL: " + what);
        }
    }
}
