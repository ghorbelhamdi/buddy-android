package app.buddy.assistant;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** The steps that wait for a yes in Buddy MCP (RiskHold), and what the target has to say still by then (RowText). */
public final class RiskHoldTest {
    private static int checks, failed;

    private static void check(String what, Object got, Object want) {
        checks++;
        if (String.valueOf(want).equals(String.valueOf(got))) return;
        failed++;
        System.out.println("FAIL " + what + ": " + got + ", not " + want);
    }

    /** Time that moves only when somebody waits, and with it the work that falls due. */
    private static final class FakeClock implements RunControl.Clock {
        long now = 1_000_000;
        private final List<Object[]> due = new ArrayList<>(); // {Runnable, Long when}

        @Override
        public long now() {
            return now;
        }

        @Override
        public void later(Runnable r, long ms) {
            due.add(new Object[]{r, now + ms});
        }

        @Override
        public void cancel(Runnable r) {
            due.removeIf(d -> d[0] == r);
        }

        @Override
        public void await(Object lock, long ms) {
            Object[] next = null;
            for (Object[] d : due) if ((Long) d[1] <= now + ms && (next == null || (Long) d[1] < (Long) next[1])) next = d;
            if (next == null) {
                now += ms;
                return;
            }
            due.remove(next);
            now = Math.max(now, (Long) next[1]);
            ((Runnable) next[0]).run();
        }
    }

    // ------------------------------------------------------------------ the question

    /** A Buddy MCP with a call that has come to a risky step, and Buddy Code, which says something every 2 s. */
    private static final class Mcp {
        final FakeClock clock = new FakeClock();
        final McpSession session = new McpSession(clock, () -> clock.now, new McpSession.Around() {
            @Override
            public void released() {
            }

            @Override
            public void quiet() {
            }
        });
        final RiskHold hold = new RiskHold(clock);
        final List<String> sent = new ArrayList<>();
        McpSession.Line line;
        McpSession.Call call;
        boolean silent;

        Mcp() {
            line = session.line(new McpOutbox(new McpPipe() {
                @Override
                public void send(int code, long id, byte[] bytes) throws IOException {
                    sent.add(code + "/" + id + "/" + new String(bytes, StandardCharsets.UTF_8));
                }

                @Override
                public boolean alive() {
                    return true;
                }
            }, clock, null), () -> { });
            line.start(() -> new byte[0]);
            sent.clear();
            call = ask(1, "run", null);
            clock.later(this::here, 2000);
        }

        void here() {
            if (!silent) line.heard(true);
            clock.later(this::here, 2000);
        }

        McpSession.Call ask(long id, String run, String key) {
            line.heard(true);
            McpSession.Call c = line.ask(id);
            c.by(run, key);
            return c;
        }

        /** As McpScreenHost asks it. */
        String stopped() {
            String s = session.stopped("run", null);
            return s != null ? s : call.gone() ? "GONE" : null;
        }

        /** The step, which waits; whether it acts, or what the agent hears. */
        String step() {
            hold.park("r", call.asker());
            call.risk("risk".getBytes(StandardCharsets.UTF_8));
            try {
                RiskHold.Answer a = hold.await("r", this::stopped);
                return a.go ? "acts by " + a.said : a.said;
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private static void answers() {
        Mcp m = new Mcp();
        List<Boolean> took = new ArrayList<>();
        m.clock.later(() -> {
            took.add(m.hold.answer("r", m.call.asker(), true, "user"));
            took.add(m.hold.answer("r", m.call.asker(), true, "user"));
            took.add(m.hold.answer("r", m.call.asker(), false, "no"));
        }, 3000);
        check("a go lets the step act", m.step(), "acts by user");
        check("one answer counts, and the next ones fail", took, "[true, false, false]");
        check("the question went out once, for its call", m.sent, "[3/1/risk]");
        check("after it nothing waits", m.hold.answer("r", m.call.asker(), true, "user"), false);

        Mcp q = new Mcp();
        q.hold.park("r", q.call.asker());
        check("an answer before the wait begins", q.hold.answer("r", q.call.asker(), true, "rule"), true);

        Mcp o = new Mcp();
        took.clear();
        McpSession.Call other = o.ask(2, "other", null), same = o.ask(3, "run", null);
        o.clock.later(() -> {
            took.add(o.hold.answer("r", other.asker(), true, "user"));
            took.add(o.hold.answer("r", same.asker(), true, "user"));
            took.add(o.hold.answer("r", new RiskHold.Asker(o.line, 1, "other", null), true, "user"));
            took.add(o.hold.answer("r", new RiskHold.Asker(o.line, 1, null, "run"), true, "user"));
            took.add(o.hold.answer("r", new RiskHold.Asker("another line", 1, "run", null), true, "user"));
            took.add(o.hold.answer("q", o.call.asker(), true, "user"));
        }, 1000);
        o.clock.later(() -> took.add(o.hold.answer("r", o.call.asker(), false, "DENIED")), 60_000);
        long from = o.clock.now;
        check("another run, call, session, connection or number leaves it waiting", o.step(), "DENIED");
        check("until its own answer", took, "[false, false, false, false, false, false, true]");
        check("which came a minute later", o.clock.now - from >= 60_000 && o.clock.now - from < 61_000, true);
    }

    private static void ends() {
        Mcp m = new Mcp();
        long from = m.clock.now;
        check("nobody answers", m.step(), RiskHold.TOO_LATE);
        check("for 10 minutes", m.clock.now - from, 600_000L);
        check("an answer after that", m.hold.answer("r", m.call.asker(), true, "user"), false);
        check("the agent hears that it wasn't done", RiskHold.TOO_LATE.contains("not done"), true);

        Mcp no = new Mcp();
        no.clock.later(() -> no.hold.answer("r", no.call.asker(), false, "DENIED: no"), 1000);
        check("a refusal", no.step(), "DENIED: no");

        Mcp c = new Mcp();
        c.clock.later(() -> c.line.cancel(1), 1000);
        from = c.clock.now;
        check("a cancel", c.step(), "GONE");
        check("ends it soon", c.clock.now - from <= 1500, true);

        Mcp s = new Mcp();
        s.clock.later(() -> s.session.stop("run", null), 1000);
        check("the run's Stop", s.step(), McpSession.STOPPED);

        Mcp e = new Mcp();
        e.clock.later(() -> e.line.bye(), 1000);
        check("the end of the session", e.step(), "GONE");

        Mcp quiet = new Mcp();
        quiet.silent = true;
        from = quiet.clock.now;
        check("Buddy Code falls silent", quiet.step(), "GONE");
        check("within 11 s", quiet.clock.now - from <= 11_000, true);

        // the Stop and the yes at the same moment
        Mcp both = new Mcp();
        both.clock.later(() -> {
            both.hold.answer("r", both.call.asker(), true, "user");
            both.session.stop("run", null);
        }, 1000);
        check("a Stop right after the yes", both.step(), McpSession.STOPPED);
        Mcp cut = new Mcp();
        cut.clock.later(() -> {
            cut.hold.answer("r", cut.call.asker(), true, "user");
            cut.line.cancel(1);
        }, 1000);
        check("a cancel right after the yes", cut.step(), "GONE");
    }

    // ------------------------------------------------------------------ the target

    private static final class View implements RowText.Part {
        final String text, described;
        final View[] in;
        View around;
        boolean item;

        View(String text, String described, View... in) {
            this.text = text;
            this.described = described;
            this.in = in;
            for (View v : in) v.around = this;
        }

        View item() {
            item = true;
            return this;
        }

        @Override
        public RowText.Part parent() {
            return around;
        }

        @Override
        public int children() {
            return in.length;
        }

        @Override
        public RowText.Part child(int i) {
            return in[i];
        }

        @Override
        public CharSequence[] says() {
            return new CharSequence[]{text, described};
        }

        @Override
        public boolean listItem() {
            return item;
        }

        @Override
        public boolean same(RowText.Part other) {
            return this == other;
        }
    }

    private static View t(String text) {
        return new View(text, null);
    }

    private static View box(View... in) {
        return new View(null, null, in);
    }

    private static String many(int n) {
        StringBuilder s = new StringBuilder();
        while (s.length() < n) s.append('x');
        return s.toString();
    }

    private static void rows() {
        View send = t("Send");
        box(t("Hello"), box(new View(null, null, new View("12:31", "Sent")), send));
        check("the nearest part with a text", RowText.of(send), "12:31\nSent");
        View deep = t("Pay");
        box(t("12.00"), box(box(deep)));
        check("three levels up", RowText.of(deep), "12.00");
        View deeper = t("Pay");
        box(t("12.00"), box(box(box(deeper))));
        check("not four", RowText.of(deeper), "");
        View labelled = new View(null, "Send", t("Send now"));
        box(labelled, t("to Sam"));
        check("not the button's own", RowText.of(labelled), "to Sam");

        View del = t("Delete");
        View first = box(t("Sam"), del).item(), second = box(t("Kim"), t("Delete")).item();
        box(first, second);
        check("a list item's own", RowText.of(del), "Sam");
        View alone = t("Delete");
        box(box(alone).item(), box(t("Kim")).item());
        check("and never the next item's", RowText.of(alone), "");
        View self = t("Kim").item();
        box(self, t("Sam").item());
        check("nor when it is an item itself", RowText.of(self), "");

        View full = t("Send");
        box(t(many(296)), full);
        check("300 characters are a row", RowText.of(full).length(), 296);
        View page = t("Send");
        box(t(many(297)), page);
        check("more are none", RowText.of(page), "");
        View none = t("Send");
        box(box(none));
        check("no text at all", RowText.of(none), "");
        check("a chat is a row", RowText.several(box(t("Anna"), box(t("Bitte Brot kaufen"), t("12:31")))), true);
        check("a menu's item is none", RowText.several(box(new View(null, "Delete"), t("Chat löschen"))), false);
        check("nor a button with its price", RowText.several(box(t("Jetzt kaufen"), t("19,99 €"))), false);
        check("nor one that says it twice", RowText.several(new View("Senden", null, t("Senden"))), false);
        View lost = t("Send");
        box(t("Hi"), new View(null, " "), lost);
        for (String[] b : new String[][]{{"\ue872", "Bild löschen"}, {"\ud83d\uddd1", "Chat löschen"}, {"3", "Fotos löschen"}, {"✓", "アイテムを削除"}, {"›", "Konto löschen"}}) {
            check("nor " + b[1] + " with an icon or a counter", RowText.several(box(t(b[0]), t(b[1]))), false);
            check("  or after it", RowText.several(box(t(b[1]), t(b[0]))), false);
        }
        check("empty pieces", RowText.of(lost), "Hi");
    }

    /** What a tap's target says, as ScreenGuard puts it together. */
    private static String tap(String label, String row, String field) {
        View b = t(label);
        box(t(row), b);
        return String.join("\0", "7", "com.chat", label, RowText.of(b), field);
    }

    private static void still() {
        check("nothing changed", RiskHold.same(tap("Pay 12.00", "Shop", ""), tap("Pay 12.00", "Shop", ""), false), true);
        check("Pay 12.00, then Pay 912.00", RiskHold.same(tap("Pay 12.00", "Shop", ""), tap("Pay 912.00", "Shop", ""), false), false);
        check("Delete, with another phone number beside it",
                RiskHold.same(tap("Delete", "+49 170 1234567", ""), tap("Delete", "+49 170 7654321", ""), false), false);
        check("Send €50, then €900", RiskHold.same(tap("Send €50", "Sam", ""), tap("Send €900", "Sam", ""), true), false);
        check("Send beside €12.00, then €912.00", RiskHold.same(tap("Send", "€12.00", ""), tap("Send", "€912.00", ""), true), false);
        check("beside 12.31, then 12.32", RiskHold.same(tap("Send", "12.31", ""), tap("Send", "12.32", ""), true), false);
        check("beside €12:31", RiskHold.same(tap("Send", "€12:31", ""), tap("Send", "€12:32", ""), true), false);
        check("beside 12:31:07", RiskHold.same(tap("Send", "12:31:07", ""), tap("Send", "12:32:07", ""), true), false);
        check("beside 112:31", RiskHold.same(tap("Send", "112:31", ""), tap("Send", "912:31", ""), true), false);
        check("Send beside 12:31, then 12:32", RiskHold.same(tap("Send", "12:31", "Hi"), tap("Send", "12:32", "Hi"), true), true);
        check("9:59, then 10:00", RiskHold.same(tap("Send", "Today 9:59", ""), tap("Send", "Today 10:00", ""), true), true);
        check("a time that wasn't there", RiskHold.same(tap("Send", "Sam", ""), tap("Send", "Sam 12:32", ""), true), false);
        check("the same time change beside Pay", RiskHold.same(tap("Pay", "12:31", ""), tap("Pay", "12:32", ""), false), false);
        check("changed text in Pay's row", RiskHold.same(tap("Pay", "Shop A", ""), tap("Pay", "Shop B", ""), false), false);
        check("a time in the button's own label", RiskHold.same(tap("Send 12:31", "", ""), tap("Send 12:32", "", ""), true), false);
        check("another message in the field", RiskHold.same(tap("Send", "", "At 6"), tap("Send", "", "At 7"), true), false);
        check("a time in it", RiskHold.same(tap("Send", "", "At 6:00"), tap("Send", "", "At 7:00"), true), false);
        check("a row too long before and after", RiskHold.same(tap("Send", many(400), ""), tap("Send", many(500), ""), true), true);
        check("another window", RiskHold.same(tap("Send", "", ""), tap("Send", "", "").replaceFirst("7", "8"), true), false);
        check("another app", RiskHold.same(tap("Send", "", ""), tap("Send", "", "").replace("chat", "shop"), true), false);
        check("the target is gone", RiskHold.same(tap("Send", "", ""), null, true), false);
        check("it was never there", RiskHold.same(null, null, true), false);
        check("a link", RiskHold.same("https://a.b/12:31", "https://a.b/12:31", true), true);
        check("another one", RiskHold.same("https://a.b/12:31", "https://a.b/12:32", true), false);

        String seen = tap("Send", "Sam", "See you at 6");
        check("the card says what is there", RiskHold.shows(seen, "Send", "See you at 6"), true);
        check("another label", RiskHold.shows(seen, "Pay", "See you at 6"), false);
        check("another text in the field", RiskHold.shows(seen, "Send", "See you at 7"), false);
        check("no text on the card, and one in the field", RiskHold.shows(seen, "Send", null), false);
        check("a label the card cuts", RiskHold.shows(tap("Pay the whole bill", "", ""), "Pay the…", null), true);
        check("a button without a name", RiskHold.shows(tap("", "", ""), null, null), true);
        check("a target that is gone", RiskHold.shows(null, "Send", null), false);
        check("its window and app", RiskHold.window(seen) + " " + RiskHold.app(seen), "7 com.chat");
    }

    public static void main(String[] args) {
        answers();
        ends();
        rows();
        still();
        System.out.println("risk hold: " + checks + " checks, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
