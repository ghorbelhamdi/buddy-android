package app.buddy.assistant;

/** The chat header's pills at many widths: they always fit while the agent's name can give way, and words go in order. */
public final class PillFitTest {
    static int checks;

    static void ok(boolean b, String what) {
        checks++;
        if (!b) throw new AssertionError(what);
    }

    public static void main(String[] a) {
        // dp at text size 1: agent, approvals, Linux, Hidden, each with its 5 dp gap
        int[] step = {3, 2, 1, 1};
        for (double k = 0.85; k <= 2.0; k += 0.05) {
            int[] full = {(int) (39 + 72 * k), (int) (59 + 64 * k), (int) (47 + 31 * k), (int) (47 + 40 * k)};
            int[] small = {full[0], 59, 49, 49};
            int last = 9;
            for (int w = 280; w <= 900; w++) {
                int room = w - 19, s = PillFit.step(room, full, small, step);
                ok(s <= last, "more room never takes words away: " + w);
                last = s;
                ok(s == 0 || PillFit.wide(s - 1, full, small, step) > room, "no words are given up without need: " + w);
                int name = PillFit.first(room, s, full, small, step, 72);
                int all = PillFit.wide(s, full, small, step) - full[0] + Math.min(full[0], name);
                ok(all <= room, "all in sight at " + w + " dp, text " + k);
            }
        }
        int[] full = {111, 123, 78, 87}, small = {111, 59, 49, 49};
        ok(PillFit.step(360 - 19, full, small, step) == PillFit.SWITCHES, "360 dp: the switches are icons");
        ok(PillFit.step(320 - 19, full, small, step) == PillFit.NAME_ONLY, "320 dp: approvals too");
        ok(PillFit.step(448 - 19, full, small, step) == PillFit.ALL, "448 dp: every word");
        // no agent pill (one agent only), then none at all
        ok(PillFit.step(320, new int[]{123, 78, 87}, new int[]{59, 49, 49}, new int[]{2, 1, 1}) == PillFit.ALL, "three pills");
        ok(PillFit.step(10, new int[0], new int[0], new int[0]) == PillFit.ALL, "none");
        System.out.println("PillFit: " + checks + " checks ok");
    }
}
