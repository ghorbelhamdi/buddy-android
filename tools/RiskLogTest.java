package app.buddy.assistant;

import java.util.List;

/** Buddy MCP's list of the risky steps that were done (RiskLog). */
public final class RiskLogTest {
    private static int checks, failed;
    private static String kept = "";

    private static void check(String what, Object got, Object want) {
        checks++;
        if (String.valueOf(want).equals(String.valueOf(got))) return;
        failed++;
        System.out.println("FAIL " + what + ": " + got + ", not " + want);
    }

    private static String show(RiskLog.Entry e) {
        return e.at + " " + e.kind + " [" + e.app + "] [" + e.what + "] " + e.by;
    }

    private static String newest(RiskLog log) {
        return show(log.all().get(0));
    }

    public static void main(String[] args) throws InterruptedException {
        RiskLog log = new RiskLog(() -> kept, s -> kept = s);
        check("nothing yet", log.all().size(), 0);
        log.add(1, false, "TAP", "Messages", "Send", "See you at 6", "user");
        check("a tap", newest(log), "1 TAP [Messages] [Send] user");
        check("without the text", kept.contains("See you"), false);
        log.add(2, false, "ENTER", "Messages", null, "my secret", "countdown");
        check("Enter", newest(log), "2 ENTER [Messages] [] countdown");
        log.add(3, false, "ENTER", "Messages", "my secret", "my secret", "rule");
        check("nor what Enter's field is called", newest(log), "3 ENTER [Messages] [] rule");
        log.add(4, false, "TAP", "Messages", "my secret", "my  secret", "user");
        check("nor a tap on the field itself", newest(log), "4 TAP [Messages] [] user");
        log.add(5, false, "TAP", "Messages", "my sec…", "my secret", "user");
        check("nor its beginning", newest(log), "5 TAP [Messages] [] user");
        check("no typed text at all", kept.contains("secret") || kept.contains("my sec"), false);
        log.add(6, false, "TAP", "Messages", "S", "See you", "user");
        check("a button that only begins like it", newest(log), "6 TAP [Messages] [S] user");
        log.add(7, false, "TAP", "Two\nlines\there", "Pay\n12.00", null, "user");
        check("all on one line", newest(log), "7 TAP [Two lines here] [Pay 12.00] user");
        log.add(8, false, "TAP", null, null, null, null);
        check("nothing known", newest(log), "8 TAP [] [] ");

        String[][] links = {{"https://me:pass@example.com:8080/a?token=b#c", "example.com"}, {"http://a.b", "a.b"},
                {"https://a.b?q=private", "a.b"}, {"tel:+4917012345", "tel:"}, {"mailto:a@b.c?body=private", "mailto:"},
                {"file:///sdcard/x", "file:"}, {"nonsense", ""}, {null, ""}};
        for (String[] l : links) {
            log.add(9, false, "OPEN_URL", null, null, l[0], "user");
            check("link " + l[0], log.all().get(0).what, l[1]);
        }
        check("nothing private of a link", kept.matches("(?s).*(pass|token|private|4917|sdcard|nonsense).*"), false);

        log.clear();
        check("Clear", log.all().size() + kept, "0");
        log.add(1, true, "TAP", "Messages", "Send", "Hi", "user");
        check("an incognito call leaves nothing", log.all().size() + kept, "0");

        for (int i = 1; i <= 50; i++) log.add(i, false, "TAP", "App", "Send " + i, null, "user");
        check("50 are kept", log.all().size(), 50);
        log.add(51, false, "TAP", "App", "Send 51", null, "user");
        List<RiskLog.Entry> all = log.all();
        check("the 51st drops the oldest", all.size() + " " + all.get(0).what + " " + all.get(49).what, "50 Send 51 Send 2");
        check("another process reads the same", new RiskLog(() -> kept, s -> { }).all().size(), 50);

        // the step that waits writes it only once it has gone ahead (as McpScreenHost and ScreenGuard do it)
        log.clear();
        RunControl.Clock clock = new RunControl.Clock() {
            @Override
            public long now() {
                return 0;
            }

            @Override
            public void later(Runnable r, long ms) {
            }

            @Override
            public void cancel(Runnable r) {
            }

            @Override
            public void await(Object lock, long ms) {
            }
        };
        RiskHold hold = new RiskHold(clock);
        for (boolean go : new boolean[]{false, true}) {
            RiskHold.Asker by = new RiskHold.Asker("line", 1, "run", null);
            hold.park("r", by);
            hold.answer("r", by, go, go ? "user" : "DENIED");
            RiskHold.Answer a = hold.await("r", () -> null);
            if (a.go) log.add(1, false, "TAP", "Messages", "Send", "Hi", a.said);
            check(go ? "a step with a yes is there" : "a refused one leaves nothing", log.all().size(), go ? 1 : 0);
        }
        System.out.println("risk log: " + checks + " checks, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
