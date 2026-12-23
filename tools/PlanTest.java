package app.buddy.assistant;

import static app.buddy.assistant.StoragePlan.*;

/** How fast Buddy grows, from the readings of a day (StoragePlan): tools/maintenance-test.sh. */
class PlanTest {
    static int n;

    static void ok(boolean v) {
        if (!v) throw new AssertionError(n);
        n++;
    }

    public static void main(String[] args) {
        long t = DAY * 10;
        Reading first = read("", t, GB);
        ok(!first.growth);
        ok(!read(first.series, t + DAY / 8, 2 * GB).growth);
        ok(read(first.series, t + DAY / 8, 2 * GB + 1).growth);
        ok(read(first.series, t + DAY, 2 * GB + 1).growth);
        Reading late = read(first.series, t + DAY + 1, 4 * GB);
        ok(!late.growth && late.gap && late.change == 3 * GB);
        ok(!read(first.series, t - 1, 4 * GB).growth);
        ok(!read("bad;3,NaN", t, 4 * GB).growth);
        String series = first.series;
        for (int i = 1; i <= 8; i++) series = read(series, t + i * DAY / 8, GB + i * 150000000L).series;
        ok(read(series, t + DAY, 2200000000L).growth);
        ok(!read(series, t + DAY * 2, 2200000000L).growth);
        ok(read(first.series, t + DAY / 2, 1).change == 1 - GB);
        System.out.println("OK " + n);
    }
}
