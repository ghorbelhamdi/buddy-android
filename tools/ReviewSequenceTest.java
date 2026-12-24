package app.buddy.assistant;

class ReviewSequenceTest {
    static int n;

    static void ok(boolean b) {
        if (!b) throw new AssertionError(n);
        n++;
    }

    static final class Steps implements ReviewSequence.Steps {
        final String fail;
        final String expected;
        final StringBuilder order = new StringBuilder();
        int idleCalls;

        Steps(String fail, String expected) {
            this.fail = fail;
            this.expected = expected;
        }

        public boolean idle() {
            order.append('I');
            return !fail.equals("busy" + (++idleCalls));
        }

        public String backup() throws Exception {
            order.append('B');
            if ("error".equals(fail)) throw new java.io.IOException("no space");
            return "empty".equals(fail) ? "" : "backup.zip";
        }

        public boolean scan() {
            order.append('S');
            return !"scan".equals(fail);
        }
    }

    static void test(String fail, String expected, boolean success, boolean failed) {
        Steps steps = new Steps(fail, expected);
        ReviewSequence result = new ReviewSequence();
        ok(result.run(steps) == success);
        ok(expected.equals(steps.order.toString()));
        ok(result.failed == failed);
    }

    public static void main(String[] args) {
        test("", "IBIS", true, false);
        test("busy1", "I", false, false);
        test("busy2", "IBI", false, false);
        test("error", "IB", false, true);
        test("empty", "IB", false, true);
        test("scan", "IBIS", false, false);
        System.out.println("OK " + n);
    }
}
