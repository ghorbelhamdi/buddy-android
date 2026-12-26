package app.buddy.assistant;

public final class HeatBrakeTest {
    private static int checks, failed;

    private static void eq(String what, long want, long got) {
        checks++;
        if (want == got) return;
        failed++;
        System.out.println("FAILED " + what + ": " + got + ", not " + want);
    }

    public static void main(String[] a) {
        float none = Float.NaN;
        HeatBrake b = new HeatBrake();
        eq("cool", HeatBrake.NONE, b.rest(0, none, 0));
        eq("light", HeatBrake.NONE, b.rest(1, 0.5f, 1000));
        eq("moderate", HeatBrake.SOME, b.rest(2, none, 2000));
        eq("the forecast nears severe", HeatBrake.SOME, b.rest(0, 0.9f, 3000));
        eq("the forecast is at severe", HeatBrake.MUCH, b.rest(2, 0.97f, 4000));
        eq("severe", HeatBrake.ALL, b.rest(3, 1.0f, 5000));
        eq("just below severe", HeatBrake.ALL, b.rest(2, 0.9f, 6000));
        eq("severe again", HeatBrake.ALL, b.rest(3, 1.0f, 7000));
        eq("below it, counted anew", HeatBrake.ALL, b.rest(2, 0.9f, 8000));
        eq("not yet", HeatBrake.ALL, b.rest(2, 0.9f, 8000 + HeatBrake.COOL_MS - 1));
        eq("goes on, still slower", HeatBrake.SOME, b.rest(2, 0.9f, 8000 + HeatBrake.COOL_MS));
        eq("not over", 0, b.over(8000 + HeatBrake.LONGEST_MS * 2) ? 1 : 0);

        b = new HeatBrake();
        b.rest(4, none, 1000);
        eq("hot for long", 0, b.over(1000 + HeatBrake.LONGEST_MS - 1) ? 1 : 0);
        eq("hot for too long", 1, b.over(1000 + HeatBrake.LONGEST_MS) ? 1 : 0);
        b.idle();
        eq("nothing to pause", 0, b.over(1000 + HeatBrake.LONGEST_MS) ? 1 : 0);
        eq("the next request counts anew", HeatBrake.NONE, b.rest(0, none, 1000 + HeatBrake.LONGEST_MS));
        b = new HeatBrake();
        b.rest(3, none, 0);
        eq("cooling just before the end", HeatBrake.ALL, b.rest(2, none, HeatBrake.LONGEST_MS - 1000));
        eq("so it isn't over", 0, b.over(HeatBrake.LONGEST_MS) ? 1 : 0);
        eq("and goes on", HeatBrake.SOME, b.rest(2, none, HeatBrake.LONGEST_MS - 1000 + HeatBrake.COOL_MS));
        b = new HeatBrake();
        b.rest(0, 0.97f, 0);
        eq("no forecast this time: the last one counts", HeatBrake.MUCH, b.rest(0, none, HeatBrake.FORECAST_MS - 1));
        eq("but not for good", HeatBrake.NONE, b.rest(0, none, HeatBrake.FORECAST_MS));
        b.rest(0, 0.97f, 20_000);
        b.idle();
        eq("nor for the next request", HeatBrake.NONE, b.rest(0, none, 21_000));
        eq("an unknown status", HeatBrake.NONE, b.rest(-1, none, 0));
        System.out.println("heat brake: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
