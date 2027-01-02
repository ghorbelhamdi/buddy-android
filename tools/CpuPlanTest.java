package app.buddy.assistant;

public final class CpuPlanTest {
    private static int checks, failed;

    private static void is(String what, String want, long... capacity) {
        checks++;
        CpuPlan p = CpuPlan.of(capacity);
        String got = p == null ? "its own" : String.join(" ", p.args());
        if (want.equals(got)) return;
        failed++;
        System.out.println("FAILED " + what + ": " + got + ", not " + want);
    }

    public static void main(String[] a) {
        // (as read on the phone: /sys/devices/system/cpu/cpu*/cpu_capacity)
        is("Tensor G5", "-t 5 -C 0xfc --cpu-strict 0", 207, 207, 824, 824, 824, 825, 825, 1024);
        is("the same by its clocks alone", "its own", 2246000, 2246000, 3052000, 3052000, 3052000, 3052000, 3052000, 3782000);
        is("small cores last", "-t 3 -C 0xf --cpu-strict 0", 1024, 1000, 1000, 1000, 200, 200);
        is("two fast cores", "its own", 1024, 1000, 200, 200);
        is("all alike", "its own", 1024, 1024, 1024, 1024);
        is("one fast core", "its own", 200, 200, 200, 1024);
        is("a core that can't be read", "its own", 207, 0, 824, 1024);
        is("one core", "its own", 1024);
        is("none", "its own");
        System.out.println("cpuplan: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
