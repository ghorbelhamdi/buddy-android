package app.buddy.assistant;

/** Compare the phone's choices before asking for a change from the page. */
final class WebPolicy {
    private WebPolicy() {
    }

    static boolean weaker(String old, String next, String strict, String middle, String loose) {
        java.util.List<String> modes = java.util.Arrays.asList(strict, middle, loose);
        int a = modes.indexOf(old), b = modes.indexOf(next);
        return a < 0 || b < 0 || b > a;
    }

    /** Start at a turn boundary when possible. A single long run may need more than one page. */
    static int pageStart(int end, int max, java.util.function.IntPredicate startsTurn) {
        if (end <= max) return 0;
        int first = end - max;
        for (int i = first; i < end; i++) if (startsTurn.test(i)) return i;
        return first;
    }

    static boolean moreTimes(int oldDays, int[] oldMinutes, int days, int[] minutes) {
        if ((days & ~oldDays) != 0) return true;
        for (int minute : minutes) {
            boolean had = false;
            for (int old : oldMinutes) if (old == minute) had = true;
            if (!had) return true;
        }
        return false;
    }

    static boolean rule(String old, String next, int seconds, int newSeconds, int limit, int newLimit) {
        return weaker(old, next, "ask", "countdown", "now")
                || "countdown".equals(old) && "countdown".equals(next) && newSeconds < seconds
                || limit != 0 && (newLimit == 0 || newLimit > limit);
    }
}
