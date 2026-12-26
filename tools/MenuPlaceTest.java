package app.buddy.assistant;

/** The bubble's menu on a screen: every set of actions, wherever the bubble is (tools/menu-place-test.sh). */
public class MenuPlaceTest {
    static int n, bad;

    static void check(boolean ok, String what) {
        n++;
        if (ok) return;
        bad++;
        System.out.println("FAILED " + what);
    }

    public static void main(String[] a) {
        int circle = 52, pitch = 62, clear = 47;
        // {width, height}: phones upright and sideways, a small one, a tablet, an unfolded one
        for (int[] s : new int[][]{{360, 800}, {412, 915}, {320, 568}, {800, 360}, {568, 320}, {1280, 800}, {700, 720}}) {
            int left = 8, top = 32, right = s[0] - 8, bottom = s[1] - 24;
            for (boolean onRight : new boolean[]{true, false}) {
                int cx = onRight ? s[0] - 43 : 43;
                for (int cy = 77; cy <= s[1] - 80; cy += 7) for (int k = 1; k <= 7; k++) {
                    MenuPlace m = new MenuPlace(left, top, right, bottom, cx, cy, clear, onRight, k, circle, pitch, 48, 4);
                    String what = s[0] + "x" + s[1] + (onRight ? " right" : " left") + " y " + cy + ", " + k + " actions";
                    int half = m.circle / 2;
                    for (int i = 0; i < k; i++) {
                        check(m.y[i] - half >= top && m.y[i] + half <= bottom, what + ": " + i + " off the screen");
                        if (i > 0) check(Math.abs(m.y[i] - m.y[i - 1]) >= m.circle + 4, what + ": two overlap");
                        check(m.beside || Math.abs(m.y[i] - cy) >= clear + half, what + ": over the bubble");
                        check(m.at(m.x, m.y[i], m.x - 100, m.x + 30) == i, what + ": the finger is on another");
                    }
                    check(m.x - half >= left && m.x + half <= right, what + ": off the side");
                    check(m.beside == (Math.abs(m.x - cx) > 10), what + ": the column isn't at the bubble");
                    check(m.at(cx, cy, m.x - 100, m.x + 30) == -1 || m.beside, what + ": the bubble itself counts as an action");
                    check(m.circle >= (s[1] > 500 ? 44 : 34), what + ": too small, " + m.circle);
                }
            }
        }
        // as drawn: the bubble low on the right, five actions over it, the first next to it
        MenuPlace m = new MenuPlace(8, 32, 352, 776, 317, 683, clear, true, 5, circle, pitch, 48, 4);
        check(!m.beside && m.x == 317 && m.circle == 52 && m.y[0] == 610 && m.y[4] == 610 - 4 * 62, "the usual place");
        // high: under it
        m = new MenuPlace(8, 32, 352, 776, 43, 90, clear, false, 5, circle, pitch, 48, 4);
        check(!m.beside && m.y[0] == 163 && m.y[1] == 225, "under a high bubble");
        System.out.println("menu-place: " + n + " checks, " + bad + " failed");
        if (bad > 0) System.exit(1);
    }
}
