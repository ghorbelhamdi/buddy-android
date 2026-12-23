package app.buddy.assistant;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.Closeable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

/**
 * Buddy Code's half of the connection (McpWire) against a Buddy MCP made for this test, which keeps the real McpSession.
 * The two pipes between them deliver in order, one millisecond later, and can be full or cut. Everything runs on this one
 * thread: whoever waits lets the time pass, and with it the work that falls due.
 */
public final class McpWireTest {
    private static int checks, failed;

    private static void check(String what, Object got, Object want) {
        checks++;
        if (String.valueOf(want).equals(String.valueOf(got))) return;
        failed++;
        System.out.println("FAIL " + what + ": " + got + ", not " + want);
    }

    private static void has(String what, String got, String part) {
        checks++;
        if (got != null && got.contains(part)) return;
        failed++;
        System.out.println("FAIL " + what + ": \"" + got + "\" doesn't say \"" + part + "\"");
    }

    /** Time that moves only when somebody waits, or the test says. */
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

        /** Up to the next thing that happens, or the end of the wait. */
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

        void advance(long ms) {
            for (long end = now + ms; now < end; ) await(null, end - now);
        }
    }

    /** A message's bytes, which may be memory that has to be closed. */
    private static final class Body implements Closeable {
        static int open;
        final byte[] bytes;
        private boolean closed;

        Body(byte[] bytes) {
            this.bytes = bytes;
            open++;
        }

        @Override
        public void close() {
            if (!closed) open--;
            closed = true;
        }
    }

    private interface Arrives {
        void got(int code, long id, byte[] bytes);
    }

    /** One direction. full: Android has no room for more; dead: the process at the other end has died. */
    private static final class Pipe implements McpPipe {
        private final FakeClock clock;
        private final Arrives to;
        private final ArrayDeque<Runnable> way = new ArrayDeque<>();
        boolean full, dead;

        Pipe(FakeClock clock, Arrives to) {
            this.clock = clock;
            this.to = to;
        }

        @Override
        public void send(int code, long id, byte[] bytes) throws IOException {
            if (full || dead) throw new IOException("not delivered");
            way.add(() -> to.got(code, id, bytes));
            clock.later(() -> way.remove().run(), 1);
        }

        @Override
        public boolean alive() {
            return !dead;
        }
    }

    private static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static JSONObject o(byte[] b) {
        try {
            return new JSONObject(new String(b, StandardCharsets.UTF_8));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------------ the made-up Buddy MCP

    /** One process of it. */
    private static final class Mcp {
        final FakeClock clock;
        final McpSession session;
        /** What it has been asked to do: the tool names, in order. */
        final List<String> asks = new ArrayList<>();
        /** When it did something on the screen. */
        final List<Long> steps = new ArrayList<>();
        boolean paired = true, access = true, mute, dead;
        /** Its next answer to a call as it is, instead of a result. */
        byte[] raw;
        /** The risky steps of a call that are still to come, by its id. */
        final java.util.Map<Long, Integer> risks = new java.util.HashMap<>();
        final RiskHold hold;
        /** What the app that called decided, in order: the risk's number, and yes or no. */
        final List<String> verdicts = new ArrayList<>();
        /** The risky steps it did, and how each was approved. */
        final List<String> sent = new ArrayList<>();
        /** It doesn't answer cards-open. */
        boolean deafToCards;
        /** Its next risk as it is. */
        byte[] rawRisk;
        /** What happens as a tool runs. */
        Runnable acting;
        int cancelled;
        long heardAt;
        World world;
        Pipe door, line, ear;
        McpSession.Line at;

        Mcp(World world) {
            this.world = world;
            clock = world.clock;
            hold = new RiskHold(clock);
            session = new McpSession(clock, () -> clock.now, new McpSession.Around() {
                @Override
                public void released() {
                }

                @Override
                public void quiet() {
                }
            });
            door = new Pipe(clock, (code, id, bytes) -> hello(o(bytes)));
        }

        String state() {
            return !paired ? McpProtocol.NOT_PAIRED : access ? McpProtocol.ON : McpProtocol.OFF;
        }

        void hello(JSONObject hello) {
            world.hellos++;
            check("HELLO says the version", hello.optInt("protocol"), McpProtocol.VERSION);
            if (mute || dead) return;
            McpWire<Body>.Conn k = world.conn;
            Pipe to = new Pipe(clock, this::got);
            Pipe back = new Pipe(clock, (code, id, bytes) -> {
                if (code == McpProtocol.WELCOME) k.welcomed(McpWire.welcome(bytes), paired ? to : null);
                else if (code == McpProtocol.EVENT) k.event(McpWire.event(bytes));
                else k.came(code, id, new Body(bytes));
            });
            ear = back;
            if (!paired) {
                new McpOutbox(back, clock, null).send(McpProtocol.WELCOME, 0, welcome());
                return;
            }
            line = to;
            line.full = world.fullLine;
            at = session.line(new McpOutbox(back, clock, null), () -> { });
            at.start(this::welcome);
        }

        byte[] welcome() {
            return b(new JSONObject().put("protocol", McpProtocol.VERSION).put("state", state()).toString());
        }

        void got(int code, long id, byte[] bytes) {
            if (dead || !at.heard(paired)) return;
            heardAt = clock.now;
            if (code == McpProtocol.ASK && McpProtocol.CARDS_OPEN.equals(o(bytes).optString("method"))) {
                world.words.add("cards-open");
                if (!deafToCards) at.cardsOpen(id, b("{\"result\":{}}"));
            } else if (code == McpProtocol.ASK) {
                world.words.add("ask");
                McpSession.Call c = at.ask(id);
                if (c != null) ask(c, id, o(bytes));
            } else if (code == McpProtocol.VERDICT) {
                verdict(id, o(bytes));
            } else if (code == McpProtocol.TELL && McpProtocol.TELL_CARDS_CLOSED.equals(o(bytes).optString("op"))) {
                world.words.add("cards-closed");
                at.cardsClosed();
            } else if (code == McpProtocol.CANCEL) {
                cancelled++;
                world.words.add("cancel");
                at.cancel(id);
            } else if (code == McpProtocol.TELL && McpProtocol.TELL_UNPAIR.equals(o(bytes).optString("op"))) {
                paired = false;
                session.unpaired();
            } else if (code == McpProtocol.TELL && !McpProtocol.TELL_HERE.equals(o(bytes).optString("op"))) {
                JSONObject told = o(bytes);
                StringBuilder word = new StringBuilder(told.getString("op"));
                for (String more : new String[]{"run", "key", "chat", "token", "pause"}) if (told.has(more)) word.append(' ').append(told.getString(more));
                world.words.add(word.toString());
                if (McpProtocol.TELL_STOP.equals(told.getString("op"))) session.stop(told.optString("run", null), told.optString("key", null));
            } else if (code == McpProtocol.BYE) {
                world.words.add("bye");
                at.bye();
            }
        }

        void ask(McpSession.Call c, long id, JSONObject asked) {
            String method = asked.getString("method");
            JSONObject params = asked.optJSONObject("params");
            if (McpProtocol.TOOLS_LIST.equals(method)) {
                done(c, new JSONObject().put("result", new JSONObject().put("tools", new JSONArray()
                        .put(new JSONObject().put("name", "tap")).put(new JSONObject().put("name", "list_apps")))));
                return;
            }
            JSONObject by = params.getJSONObject("_meta").getJSONObject(McpProtocol.CALL_META);
            c.by(by.optString("run", null), by.optString("key", null));
            if (!access) {
                done(c, new JSONObject().put("error", McpProtocol.ERROR_OFF));
                return;
            }
            if (McpProtocol.HIGHLIGHT.equals(method)) {
                done(c, new JSONObject().put("result", new JSONObject().put("token", "t" + params.getJSONArray("targets").getInt(0))));
                return;
            }
            String tool = params.getString("name");
            asks.add(tool);
            if (by.optBoolean("cardOpen", true) || session.cardOpen()) {
                done(c, new JSONObject().put("result", new JSONObject().put("content", new JSONArray()).put("isError", true)));
                return;
            }
            if (tool.startsWith("send")) {
                risks.put(id, tool.length() - 3); // (send: one; send2: two)
                risk(c, id);
                return;
            }
            if ("wait_for".equals(tool)) {
                step(c, 120);
                return;
            }
            steps.add(clock.now);
            if (acting != null) acting.run();
            if (dead) return;
            done(c, new JSONObject().put("result", new JSONObject()
                    .put("content", new JSONArray().put(new JSONObject().put("type", "text").put("text", tool + " done")))
                    .put("_meta", new JSONObject().put(McpProtocol.RESULT_META, new JSONObject().put("app", "a.b").put("touched", "OK")))));
        }

        /** Its next risky step, which waits for the answer. */
        void risk(McpSession.Call c, long id) {
            String number = "risk " + id + "." + risks.get(id);
            hold.park(number, c.asker());
            Risk r = new Risk(Risk.Kind.TAP);
            r.id = number;
            r.label = "Send";
            r.send = true;
            c.risk(rawRisk != null ? rawRisk : b(new JSONObject().put("risk", r.toJson()).toString()));
        }

        /** The step goes on, as far as RiskHold and the waiting card let it. */
        void verdict(long id, JSONObject v) {
            world.words.add(v.getBoolean("go") ? "go" : "no");
            McpSession.Call c = at.call(id);
            verdicts.add(v.optString("risk") + " " + v.getBoolean("go"));
            if (c == null || !hold.answer(v.optString("risk"), c.asker(), v.getBoolean("go"), v.optString("by"))) return;
            if (v.getBoolean("go")) sent.add(session.cardOpen() ? "held by a card" : v.optString("by"));
            int left = risks.get(id) - 1;
            risks.put(id, left);
            if (left > 0) risk(c, id);
            else done(c, new JSONObject().put("result", new JSONObject().put("content", new JSONArray())));
        }

        /** A long one: something every half second, for as long as somebody wants it. */
        void step(McpSession.Call c, int left) {
            if (dead || c.gone()) {
                done(c, new JSONObject().put("result", new JSONObject().put("content", new JSONArray())));
                return;
            }
            steps.add(clock.now);
            if (left > 0) clock.later(() -> step(c, left - 1), 500);
            else done(c, new JSONObject().put("result", new JSONObject().put("content", new JSONArray())));
        }

        void done(McpSession.Call c, JSONObject answer) {
            c.answer(raw != null ? raw : b(answer.toString()));
            c.finished();
        }

        /** What the user does over there: an event of McpProtocol's, with the pause's number (0: none). */
        void does(String event, String why, long pause, String chat, String key) {
            session.tell(McpProtocol.eventWith(event, "why", why, "pause", pause == 0 ? null : "" + pause, "chat", chat, "key", key));
        }

        /** Screen access comes or goes. */
        void access(boolean on) {
            access = on;
            session.tell(McpProtocol.event(on ? McpProtocol.EVENT_ON : McpProtocol.EVENT_OFF, null));
        }

        /** The process is gone: nothing gets through any more, and Android tells the other side a moment later. */
        void die() {
            dead = true;
            door.dead = true;
            if (line != null) line.dead = true;
            McpWire<Body>.Conn k = world.conn;
            clock.later(() -> k.end(McpWire.Why.DIED), 5);
        }
    }

    // ------------------------------------------------------------------ the phone they are both on

    private static final class World implements McpWire.Way<Body> {
        final FakeClock clock = new FakeClock();
        final List<McpWire.How> stands = new ArrayList<>();
        final McpWire<Body> wire = new McpWire<>(clock, b -> b.bytes.length > McpProtocol.MAX_ANSWER ? null : b.bytes, stands::add,
                new McpWire.Hears() {
                    // (passed on, as the app does it to its main thread)
                    @Override
                    public void event(JSONObject e) {
                        clock.later(() -> {
                            events.add(e.optString("event"));
                            control.event(e);
                        }, 0);
                    }

                    @Override
                    public void lost() {
                        clock.later(() -> control.lost(), 0);
                    }

                    @Override
                    public void forgets(List<String> chats) {
                        forgets = chats;
                    }
                });
        /** The other app's events as they are carried out, what it is still to forget, and the outside sessions that were stopped. */
        final List<String> events = new ArrayList<>(), stoppedOutside = new ArrayList<>();
        List<String> forgets = new ArrayList<>();
        final LentControl control = new LentControl(wire, why -> why.length(), stoppedOutside::add);
        Mcp mcp = new Mcp(this);
        McpWire<Body>.Conn conn;
        boolean installed = true, refusesBind, fullLine;
        int hellos, binds, unbinds;
        /** What came over there on the line, in order. */
        final List<String> words = new ArrayList<>();
        McpWire.Decides decides;
        /** The cards that showed, and those that are up. */
        int cards, up;
        /** Why the caller doesn't want its call any more. */
        String stopped;
        boolean gone;

        @Override
        public McpWire<Body>.Conn connection() {
            synchronized (wire.lock) {
                if (wire.current() != null) return wire.current();
                if (!installed) return null;
                binds++;
                conn = wire.open(() -> unbinds++, false);
            }
            McpWire<Body>.Conn k = conn;
            if (refusesBind) k.end(McpWire.Why.DONE);
            else clock.later(() -> {
                if (mcp.dead) mcp = new Mcp(this); // (Android starts it again for the bind)
                k.bound(mcp.door);
            }, 20);
            return k;
        }

        @Override
        public String label() {
            return "Lender";
        }

        McpWire.Answer call(String tool) {
            return call(tool, clock.now + 15 * 60_000, () -> gone ? "gone" : stopped);
        }

        McpWire.Answer call(String tool, long deadline, Supplier<String> no) {
            try {
                return wire.call(this, McpProtocol.TOOLS_CALL, McpWire.params(tool, new JSONObject().put("x", 1),
                        new JSONObject().put("run", "r1")), true, deadline, no);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }

        /** The run's call, whose risky steps are decided. */
        McpWire.Answer risky(String tool) {
            try {
                return wire.call(this, McpProtocol.TOOLS_CALL, McpWire.params(tool, new JSONObject(), new JSONObject().put("run", "r1")),
                        true, clock.now + 15 * 60_000, () -> stopped, decides);
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        String risky2() {
            decides = (r, gone) -> {
                r.by = Risk.BY_USER;
                return null;
            };
            risky("send");
            return mcp.sent.toString();
        }

        /** A card, as BuddyCore shows it: the user says yes after ms. */
        String card(Risk r, java.util.function.BooleanSupplier gone, long ms) throws InterruptedException {
            if (!wire.cardComing()) return "NOT ASKED";
            cards++;
            up++;
            try {
                for (long end = clock.now + ms; clock.now < end; clock.advance(Math.min(500, end - clock.now)))
                    if (gone.getAsBoolean()) return "GONE";
                r.by = Risk.BY_USER;
                return null;
            } finally {
                up--;
                wire.cardGone();
            }
        }

        McpWire.Answer list() {
            try {
                return wire.call(this, McpProtocol.TOOLS_LIST, new JSONObject(), false, clock.now + 5000, () -> null);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private static void off(String what, McpWire.Answer a, McpWire.How how) {
        check(what + ": no result", a.result, null);
        check(what + ": how it stands", a.how, how);
        check(what + ": the text", a.text, McpWire.screenOff(how, "Lender"));
        has(what, a.text, "SCREEN OFF");
    }

    private static void maybeDone(String what, McpWire.Answer a) {
        check(what + ": no result", a.result, null);
        has(what, a.text, "may have gone through");
        has(what, a.text, "read_screen before anything else");
    }

    public static void main(String[] args) {
        forward();
        sayAgain();
        hangUp();
        noAnswer();
        accessOff();
        dies();
        fullPipe();
        neverOut();
        stopBeforeAsk();
        unpaired();
        cutAfterAsk();
        neverOn();
        unreadable();
        deadline();
        letGo();
        merge();
        risks();
        riskThrows();
        noCard();
        goTakenBack();
        cardAtHello();
        cardAndCall();
        unpairedAtCard();
        lateYes();
        emptyRisk();
        stopReaches();
        stopWaits();
        stopTakesGoes();
        forgetKept();
        allowOwed();
        byeWaits();
        pausedThere();
        pausedHere();
        lostInPause();
        stoppedThere();
        highlighted();
        check("every body was closed", Body.open, 0);
        System.out.println(checks + " checks, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }

    private static void forward() {
        World w = new World();
        McpWire.Answer a = w.call("tap");
        check("the result comes back", a.result.getJSONArray("content").getJSONObject(0).getString("text"), "tap done");
        check("without its _meta", a.result.has("_meta"), false);
        check("which this app has", a.told.optString("app") + " " + a.told.optString("touched"), "a.b OK");
        w.call("swipe");
        check("in order", w.mcp.asks, Arrays.asList("tap", "swipe"));
        check("over one connection", w.binds + " " + w.hellos, "1 1");
        check("it stands", w.stands, Arrays.asList(McpWire.How.READY));
    }

    /** Who listens only once the connection is open (the first pairing) has to hear how things stand all the same. */
    private static void sayAgain() {
        World w = new World();
        w.wire.sayAgain();
        check("without a connection nothing is known", w.stands.size(), 0);
        w.connection();
        w.wire.sayAgain();
        check("nor before its WELCOME", w.stands.size(), 0);
        w.call("tap");
        w.stands.clear();
        w.call("tap");
        check("an open connection doesn't say it by itself", w.stands.size(), 0);
        w.wire.sayAgain();
        check("asked, it does", w.stands, Arrays.asList(McpWire.How.READY));
        w.mcp.access(false);
        w.clock.advance(100);
        w.stands.clear();
        w.wire.sayAgain();
        check("as it is by now", w.stands, Arrays.asList(McpWire.How.OFF));
        check("over one connection", w.binds + " " + w.hellos, "1 1");
        w.clock.advance(6000);
        w.stands.clear();
        w.wire.sayAgain();
        check("and once that has ended nothing is said", w.stands.size(), 0);
    }

    private static void hangUp() {
        World w = new World();
        w.clock.later(() -> w.gone = true, 3000);
        long from = w.clock.now;
        McpWire.Answer a = w.call("wait_for");
        check("a caller that hangs up", a.stopped + " " + a.text, "true gone");
        check("is seen within a second", w.clock.now - from <= 4000, true);
        w.clock.advance(100);
        check("the call is cancelled over there", w.mcp.cancelled, 1);
        int steps = w.mcp.steps.size();
        w.clock.advance(3000);
        check("and nothing is done any more", w.mcp.steps.size(), steps);
        check("within a second", w.mcp.steps.get(steps - 1) - from <= 4000, true);

        // an answer that is on its way already as the caller hangs up
        World late = new World();
        late.mcp.acting = () -> late.gone = true;
        late.call("tap");
        late.mcp.ear.full = true;
        late.gone = false;
        a = late.call("tap"); // (its answer waits over there)
        check("the late answer's caller is gone", a.stopped, true);
        late.mcp.ear.full = false;
        late.gone = false;
        late.mcp.acting = null;
        late.clock.advance(1000);
        a = late.call("swipe");
        check("a late answer isn't the next call's", a.result.getJSONArray("content").getJSONObject(0).getString("text"), "swipe done");
    }

    private static void noAnswer() {
        World w = new World();
        w.installed = false;
        off("no service", w.call("tap"), McpWire.How.MISSING);

        w = new World();
        w.refusesBind = true;
        off("a refused bind", w.call("tap"), McpWire.How.UNREACHABLE);
        check("nothing was asked", w.mcp.asks.size(), 0);

        w = new World();
        w.mcp.mute = true;
        long from = w.clock.now;
        off("HELLO without an answer", w.call("tap"), McpWire.How.UNREACHABLE);
        check("after 5 s", w.clock.now - from, 5000L);
        check("the bind is let go of", w.unbinds, 1);
        check("it is remembered", w.stands.contains(McpWire.How.UNREACHABLE), true);

        w = new World();
        w.mcp.paired = false;
        off("not paired", w.call("tap"), McpWire.How.REFUSED);
        check("not paired asks nothing", w.mcp.asks.size(), 0);
    }

    private static void accessOff() {
        World w = new World();
        w.mcp.access = false;
        long from = w.clock.now;
        off("access off", w.call("tap"), McpWire.How.OFF);
        check("after a moment for it to come back", w.clock.now - from >= 3000 && w.clock.now - from < 3500, true);
        check("nothing was asked", w.mcp.asks.size(), 0);

        World back = new World();
        back.mcp.access = false;
        back.clock.later(() -> back.mcp.access(true), 2500);
        McpWire.Answer a = back.call("tap");
        check("off and then on goes ahead", a.result != null, true);
        check("it stands now", back.stands, Arrays.asList(McpWire.How.OFF, McpWire.How.READY));

        World lost = new World();
        lost.call("tap");
        lost.mcp.access = false; // (the event isn't here yet)
        off("access lost just now", lost.call("tap"), McpWire.How.OFF);
    }

    private static void dies() {
        World w = new World();
        Mcp first = w.mcp;
        first.acting = first::die;
        maybeDone("it acts and dies", w.call("tap"));
        check("it saw one call", first.asks.size(), 1);
        w.clock.advance(1000);
        check("and nothing is repeated", w.hellos, 1);
        check("the next one starts anew", w.call("read_screen").result != null, true);
        check("with a new HELLO", w.hellos + " " + w.mcp.asks, "2 [read_screen]");
    }

    private static void fullPipe() {
        World w = new World();
        w.call("tap");
        w.mcp.line.full = true;
        w.clock.later(() -> w.mcp.line.full = false, 1700);
        long from = w.clock.now;
        McpWire.Answer a = w.call("swipe");
        check("sends that throw are repeated", a.result != null, true);
        check("once there is room", w.clock.now - from >= 1700, true);
        check("and arrive once", w.mcp.asks, Arrays.asList("tap", "swipe"));

        World order = new World();
        order.call("tap");
        order.mcp.line.full = true;
        order.clock.later(() -> order.stopped = "STOPPED", 600);
        a = order.call("swipe");
        check("a call taken back never goes out", a.stopped, true);
        order.stopped = null;
        order.clock.later(() -> order.mcp.line.full = false, 300);
        order.call("press");
        check("what comes after it does", order.mcp.asks, Arrays.asList("tap", "press"));

        World never = new World();
        never.call("tap");
        never.mcp.line.full = true;
        from = never.clock.now;
        off("no room for 5 s", never.call("swipe"), McpWire.How.UNREACHABLE);
        check("it is taken back then", never.clock.now - from >= 5000 && never.clock.now - from < 5600, true);
        never.mcp.line.full = false;
        never.clock.advance(1000);
        check("for good", never.mcp.asks, Arrays.asList("tap"));
    }

    private static void neverOut() {
        World w = new World();
        w.call("tap");
        Mcp first = w.mcp;
        first.line.full = true;
        w.clock.later(first::die, 800);
        McpWire.Answer a = w.call("swipe");
        check("a call that still waited is sent again", a.result != null, true);
        check("after a new HELLO", w.hellos, 2);
        check("only once", first.asks + " " + w.mcp.asks, "[tap] [swipe]");

        // the second one dies in the same way
        World twice = new World();
        twice.fullLine = true;
        Mcp one = twice.mcp;
        twice.clock.later(one::die, 800);
        twice.clock.later(() -> twice.mcp.die(), 1800);
        off("and not a third time", twice.call("swipe"), McpWire.How.UNREACHABLE);
        check("two HELLOs", twice.hellos, 2);
        check("nothing was done", one.asks.size() + twice.mcp.asks.size(), 0);
    }

    private static void stopBeforeAsk() {
        World w = new World();
        w.mcp.mute = true;
        w.clock.later(() -> w.stopped = "STOPPED", 10);
        long from = w.clock.now;
        McpWire.Answer a = w.call("tap");
        check("a Stop between HELLO and WELCOME", a.stopped + " " + a.text, "true STOPPED");
        check("is seen soon", w.clock.now - from <= 1000, true);
        check("sends no ASK", w.mcp.asks.size(), 0);

        // WELCOME comes before the next look at the Stop
        World quick = new World();
        quick.clock.later(() -> quick.stopped = "STOPPED", 20);
        a = quick.call("tap");
        quick.clock.advance(1000);
        check("a Stop right before WELCOME sends none either", a.stopped + " " + quick.mcp.asks.size(), "true 0");

        World off = new World();
        off.mcp.access = false;
        off.clock.later(() -> off.stopped = "STOPPED", 1000);
        off.clock.later(() -> off.mcp.access(true), 1001);
        a = off.call("tap");
        off.clock.advance(1000);
        check("nor does one while access is awaited", a.stopped + " " + off.mcp.asks.size(), "true 0");
    }

    private static void unpaired() {
        World w = new World();
        long from = w.clock.now;
        w.clock.later(() -> {
            w.mcp.paired = false;
            w.mcp.session.unpaired();
        }, 2000);
        maybeDone("removed over there during a call", w.call("wait_for"));
        check("the call ends at once", w.clock.now - from < 2100, true);
        check("and it is known", w.stands.get(w.stands.size() - 1), McpWire.How.REFUSED);
        off("the next call", w.call("tap"), McpWire.How.REFUSED);
        int steps = w.mcp.steps.size();
        w.clock.advance(2000);
        check("nothing is done any more", w.mcp.steps.size(), steps);

        World here = new World();
        from = here.clock.now;
        here.clock.later(() -> {
            synchronized (here.wire.lock) {
                here.conn.tell(McpWire.tell(McpProtocol.TELL_UNPAIR));
            }
            here.conn.end(McpWire.Why.DONE);
        }, 2000);
        maybeDone("removed here during a call", here.call("wait_for"));
        check("that ends at once too", here.clock.now - from < 2100, true);
        here.clock.advance(100);
        check("the other app has heard", here.mcp.paired, false);
    }

    private static void cutAfterAsk() {
        World w = new World();
        Mcp mcp = w.mcp;
        w.clock.later(() -> mcp.line.full = true, 3000);
        w.clock.later(() -> w.stopped = "STOPPED", 4000);
        check("the caller is let go", w.call("wait_for").stopped, true);
        w.clock.advance(60_000);
        long last = mcp.steps.get(mcp.steps.size() - 1);
        check("the CANCEL didn't get there", mcp.cancelled, 0);
        check("no step later than 10 s after the last message", last - mcp.heardAt <= 10_000, true);
        check("but it had gone on until then", last - mcp.heardAt > 5000, true);

        World alive = new World();
        alive.clock.later(() -> alive.stopped = "STOPPED", 40_000);
        alive.call("wait_for");
        check("with messages getting through a long call goes on", alive.mcp.steps.size() > 75, true);
    }

    private static void neverOn() {
        World w = new World();
        w.mcp.access = false;
        McpWire.Answer a = w.list();
        check("the tools are listed without access", a.result.getJSONArray("tools").length(), 2);
        off("and a call says so", w.call("tap"), McpWire.How.OFF);
    }

    private static void unreadable() {
        World w = new World();
        w.mcp.raw = b("{\"result\":{\"content\":[");
        maybeDone("an answer that isn't JSON", w.call("tap"));
        w.mcp.raw = b("[1]");
        maybeDone("nor an object", w.call("tap"));
        w.mcp.raw = new byte[McpProtocol.MAX_ANSWER + 1];
        maybeDone("one over 4 MB", w.call("tap"));
        check("each was asked once", w.mcp.asks.size(), 3);
        w.mcp.raw = b("{\"error\":\"" + McpProtocol.ERROR_UNREADABLE + "\"}");
        has("one that wasn't understood", w.call("tap").text, "nothing was done");
    }

    private static void deadline() {
        World w = new World();
        long from = w.clock.now;
        maybeDone("at the deadline", w.call("wait_for", from + 10_000, () -> null));
        check("it returns", w.clock.now - from, 10_000L);
        w.clock.advance(100);
        check("and the call is cancelled", w.mcp.cancelled, 1);
    }

    private static void letGo() {
        World w = new World();
        w.call("tap");
        w.clock.advance(4000);
        w.call("tap");
        w.clock.advance(4900);
        check("it is kept for a while after a call", w.unbinds, 0);
        w.clock.advance(200);
        check("and then let go of", w.unbinds, 1);
        check("one HELLO for both", w.hellos, 1);
    }

    // ------------------------------------------------------------------ risky steps and cards

    private static void risks() {
        World w = new World();
        w.decides = (r, gone) -> w.card(r, gone, 60_000);
        McpWire.Answer a = w.risky("send2");
        check("a call with two risks gets to its answer", a.result != null, true);
        check("each is asked about and done once", w.cards + " " + w.mcp.sent, "2 [user, user]");
        check("with an answer for each", w.mcp.verdicts, Arrays.asList("risk 1.2 true", "risk 1.1 true"));
        check("the call went out once", w.mcp.asks, Arrays.asList("send2"));
        check("the card's end comes before the yes", w.words, Arrays.asList("ask", "cards-open", "cards-closed", "go",
                "cards-open", "cards-closed", "go"));

        World no = new World();
        no.decides = (r, gone) -> "DENIED: no " + new String(new char[9000]);
        a = no.risky("send");
        check("a no reaches the step", a.result != null && no.mcp.sent.isEmpty() && no.words.contains("no"), true);
        check("a rule's yes shows no card", no.cards, 0);
        no.decides = null;
        no.risky("send");
        check("a call that decides nothing says no", no.mcp.sent.size() + " " + no.mcp.verdicts.size(), "0 2");

        World late = new World();
        late.decides = (r, gone) -> {
            String s = late.card(r, gone, 1000);
            late.stopped = "STOPPED";
            return s;
        };
        a = late.risky("send");
        late.clock.advance(100);
        check("a Stop right after the yes sends no go", a.text + " " + late.mcp.verdicts + " " + late.mcp.cancelled, "STOPPED [] 1");
    }

    private static void riskThrows() {
        World w = new World();
        w.decides = (r, gone) -> {
            throw new IllegalArgumentException("broken");
        };
        String thrown = null;
        try {
            w.risky("send2");
        } catch (IllegalArgumentException e) {
            thrown = e.getMessage();
        }
        w.clock.advance(100);
        check("a decision that fails is heard here", thrown, "broken");
        check("and the risk is answered with a no", w.mcp.verdicts, Arrays.asList("risk 1.2 false"));
        check("before the call ends", w.words, Arrays.asList("ask", "no", "cancel"));
        check("nothing was sent", w.mcp.sent.size(), 0);
        check("no card counts any more", w.risky2(), "[user]");
    }

    private static void noCard() {
        World w = new World();
        w.mcp.deafToCards = true;
        w.decides = (r, gone) -> w.card(r, gone, 1000);
        long from = w.clock.now;
        McpWire.Answer a = w.risky("send");
        w.clock.advance(100);
        check("cards-open without an answer: no card", w.cards, 0);
        check("soon", w.clock.now - from < 3000, true);
        has("the agent hears it", a.text, "stopped answering, so this step was not done");
        has("and what to do", a.text, "read_screen");
        check("the call is ended over there", w.words, Arrays.asList("ask", "cards-open", "cancel", "cards-closed"));
        check("and nothing sent", w.mcp.verdicts.size() + w.mcp.sent.size(), 0);

        // the user's card for something else, while a long call goes on and nothing gets through
        World other = new World();
        Long[] at = new Long[2];
        other.clock.later(() -> {
            other.mcp.line.full = true;
            at[0] = other.clock.now;
            try {
                check("another card shows", other.wire.cardComing(), true);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            at[1] = other.clock.now;
        }, 3000);
        a = other.risky("wait_for");
        has("the call it ended", a.text, "may have gone through");
        long last = other.mcp.steps.get(other.mcp.steps.size() - 1);
        check("not before the other app has given up", last <= at[1] && at[1] - other.mcp.heardAt >= McpProtocol.SILENT_MS, true);
        check("nor much later", at[1] - at[0] <= McpProtocol.SILENT_MS, true);
        int steps = other.mcp.steps.size();
        other.clock.advance(5000);
        check("nothing is touched behind the card", other.mcp.steps.size(), steps);
        other.wire.cardGone();
    }

    private static void goTakenBack() {
        World w = new World();
        w.decides = (r, gone) -> {
            String s = w.card(r, gone, 1000);
            w.clock.advance(100);
            w.mcp.line.full = true;
            w.clock.later(() -> w.stopped = "STOPPED", 700);
            w.clock.later(() -> w.mcp.line.full = false, 2500);
            return s;
        };
        McpWire.Answer a = w.risky("send");
        check("Stop while the yes still waits to go out", a.text, "STOPPED");
        w.clock.advance(5000);
        check("the yes never goes out, the CANCEL does", w.words, Arrays.asList("ask", "cards-open", "cards-closed", "cancel"));
        check("nothing is sent", w.mcp.sent.size(), 0);
    }

    private static void cardAtHello() {
        World w = new World();
        try {
            check("a card without a connection just shows", w.wire.cardComing(), true);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
        // HELLO goes out after 20 ms and the WELCOME is here at 22
        w.clock.later(() -> {
            check("(the HELLO has gone out)", w.wire.current() != null && w.conn.welcome == null, true);
            w.wire.cardGone();
        }, 21);
        check("a card answered between HELLO and WELCOME", w.call("tap").result.has("isError"), false);
        check("the first call acts", w.mcp.steps.size() + " " + w.words, "1 [ask]");
    }

    private static void cardAndCall() {
        World w = new World();
        try {
            w.wire.cardComing();
            w.wire.cardComing();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
        check("a card that waits at WELCOME holds the first call", w.call("tap").result.has("isError"), true);
        check("as it hears of the card first", w.words, Arrays.asList("cards-open", "ask"));
        w.wire.cardGone();
        check("one of two is gone", w.call("tap").result.has("isError"), true);
        w.wire.cardGone();
        check("with the last one the next call acts", w.call("tap").result.has("isError") + " " + w.mcp.steps.size(), "false 1");
        check("it is told once", w.words, Arrays.asList("cards-open", "ask", "ask", "cards-closed", "ask"));
    }

    private static void unpairedAtCard() {
        World w = new World();
        w.decides = (r, gone) -> w.card(r, gone, 60_000);
        long from = w.clock.now;
        w.clock.later(() -> {
            check("(the card is up)", w.up, 1);
            w.mcp.paired = false;
            w.mcp.session.unpaired();
        }, 3000);
        McpWire.Answer a = w.risky("send");
        check("the pair removed while a card waits: it goes at once", w.up + " " + (w.clock.now - from < 4000), "0 true");
        has("the agent hears that it wasn't done", a.text, "this step was not done");
        check("nothing was", w.mcp.sent.size() + w.mcp.verdicts.size(), 0);
    }

    /** The yes for a step of a process that has died must not be taken for one of the next. */
    private static void lateYes() {
        World w = new World();
        Mcp first = w.mcp;
        // the first call has a thread of its own; only one of the two ever runs
        java.util.concurrent.SynchronousQueue<String> toMain = new java.util.concurrent.SynchronousQueue<>(),
                toFirst = new java.util.concurrent.SynchronousQueue<>();
        McpWire.Answer[] answer = new McpWire.Answer[1];
        w.decides = (r, gone) -> {
            toMain.put("the card waits");
            toFirst.take();
            check("its card should go", gone.getAsBoolean(), true);
            return null; // (the yes that came all the same)
        };
        Thread t = new Thread(() -> {
            answer[0] = w.risky("send");
            try {
                toMain.put("over");
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
        t.setDaemon(true);
        t.start();
        try {
            toMain.take();
            first.die();
            w.clock.advance(100);
            w.decides = (r, gone) -> {
                toFirst.put("yes");
                toMain.take();
                w.clock.advance(1000);
                check("the first card's yes is sent to nobody", first.verdicts.size() + w.mcp.verdicts.size(), 0);
                check("the second risk still waits", w.mcp.sent.size() + " " + gone.getAsBoolean(), "0 false");
                return "DENIED";
            };
            McpWire.Answer second = w.risky("send");
            check("in a new session", w.hellos + " " + (first != w.mcp), "2 true");
            has("the first agent hears it", answer[0].text, "this step was not done");
            check("the second gets its own answer", w.mcp.verdicts.size() + " " + w.mcp.sent.size() + " " + (second.result != null), "1 0 true");
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void emptyRisk() {
        for (String raw : new String[]{"{}", "{\"risk\":{}}", "[", "{\"risk\":7}"}) {
            World w = new World();
            w.mcp.rawRisk = b(raw);
            Risk[] got = new Risk[1];
            w.decides = (r, gone) -> {
                got[0] = r;
                w.stopped = "STOPPED";
                return "DENIED";
            };
            w.risky("send");
            Risk r = got[0];
            check("what isn't said is the strict answer: " + raw, r.kind + " " + r.id + " " + r.label + " " + r.app + " " + r.pkg + " "
                    + r.draft + " " + r.send + r.ruleEligible + " " + r.otherRisk + r.money + r.floor + r.listedOnly + r.named + r.searched,
                    "null null null null null null falsefalse truetruetruetruetruetrue");
        }
    }

    // ------------------------------------------------------------------ pause, Stop and what else is said

    private static String words(World w) {
        String all = String.join(", ", w.words);
        w.words.clear();
        return all;
    }

    /** A stop sent right after a call reaches that call, and no other run's. */
    private static void stopReaches() {
        World w = new World();
        w.clock.later(() -> w.wire.stop("r1", null, 0), 60);
        w.clock.later(() -> w.stopped = "STOPPED", 60);
        McpWire.Answer a = w.call("wait_for");
        w.clock.advance(100);
        check("the call ends", a.stopped, true);
        check("the stop came after it", words(w), "ask, stop r1, cancel");
        check("its run is refused over there", w.mcp.session.stopped("r1", null), McpSession.STOPPED);
        check("another isn't", w.mcp.session.stopped("r2", null), null);

        World none = new World();
        none.wire.stop("r1", null, 0);
        none.wire.runsEnded(0);
        none.wire.resume(1);
        none.clock.advance(20_000);
        check("without a connection nothing is said, and none is made", none.binds + words(none), "0");
    }

    /** With no room for 3 s the stop arrives after them, and before anything that was sent later. */
    private static void stopWaits() {
        World w = new World();
        w.call("tap");
        w.wire.hold("test");
        w.words.clear();
        w.mcp.line.full = true;
        w.wire.stop("r1", null, 0);
        w.wire.allow();
        w.wire.runsEnded(0);
        w.clock.advance(3000);
        check("not yet", words(w), "");
        w.mcp.line.full = false;
        w.clock.advance(200);
        check("then in their order", words(w), "stop r1, allow, runs-ended");
    }

    /** A yes that still waits to go out when its Stop comes never does; the Stop does. */
    private static void stopTakesGoes() {
        String[] what = {"its run", "all", "a pause", "another run", "a session"};
        for (int i = 0; i < what.length; i++) {
            int which = i;
            World w = new World();
            w.decides = (r, gone) -> {
                w.mcp.line.full = true;
                w.clock.later(() -> {
                    switch (which) {
                        case 0: w.wire.stop("r1", null, 0); break;
                        case 1: w.wire.stop(null, null, 0); break;
                        case 2: w.wire.stopPaused(7); break;
                        case 3: w.wire.stop("r9", null, 0); break;
                        default: w.wire.stop(null, "outside", 0);
                    }
                    w.clock.later(() -> w.mcp.line.full = false, 500);
                    w.clock.later(() -> w.stopped = "STOPPED", 1500);
                }, 50);
                return null;
            };
            w.risky("send");
            w.clock.advance(1000);
            String said = words(w), stop = new String[]{"stop r1", "stop", "stop-paused 7", "stop r9", "stop outside"}[i];
            has("the stop for " + what[i] + " is sent", said, stop);
            check("the yes, after a stop for " + what[i], said.contains("go"), i > 2);
            check("the step", w.mcp.sent.size(), i > 2 ? 1 : 0);
        }
        World k = new World();
        k.decides = (r, gone) -> {
            k.mcp.line.full = true;
            k.clock.later(() -> {
                k.wire.stop(null, "outside", 0);
                k.stopped = "STOPPED";
                k.mcp.line.full = false;
            }, 50);
            return null;
        };
        try {
            k.wire.call(k, McpProtocol.TOOLS_CALL, McpWire.params("send", new JSONObject(), new JSONObject().put("key", "outside")), true,
                    k.clock.now + 60_000, () -> k.stopped, k.decides);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        k.clock.advance(1000);
        check("a stop for its session's key", words(k), "ask, stop outside, cancel");
        check("the step wasn't done", k.mcp.sent.size(), 0);
    }

    /** A chat that was deleted while the other app didn't answer is told as the next connection begins, after the cards. */
    private static void forgetKept() {
        World w = new World();
        w.mcp.mute = true;
        check("no connection", w.wire.forget(Arrays.asList("a")), false);
        w.connection();
        w.wire.hold("forget");
        w.wire.release("forget");
        w.clock.advance(6000);
        check("it didn't answer", w.unbinds + words(w), "1");
        check("kept", w.forgets, Arrays.asList("a"));
        w.wire.forget(Arrays.asList("b"));
        w.mcp.mute = false;
        try {
            w.wire.cardComing();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
        w.wire.allow();
        w.call("tap");
        check("after cards-open, before anything else", words(w), "cards-open, forget a, forget b, allow, ask");
        w.wire.cardGone();
        check("one on an open connection", w.wire.forget(Arrays.asList("c")), true);
        w.clock.advance(6000);
        check("goes at once", words(w), "cards-closed, forget c, bye");
        check("none is kept", w.forgets.size(), 0);
        w.call("tap");
        check("and none told twice", words(w), "ask");

        w.wire.hold("test");
        w.mcp.line.full = true;
        w.wire.forget(Arrays.asList("d"));
        w.mcp.die();
        w.clock.advance(100);
        check("one that waited when the other app died is kept", w.forgets, Arrays.asList("d"));
        w.call("tap");
        check("and told next", words(w), "forget d, ask");
    }

    /** Asked for something new after a Stop, with the connection gone: the other app still refuses tools, so it hears of it. */
    private static void allowOwed() {
        World w = new World();
        w.call("tap");
        w.wire.stop(null, null, 0);
        w.clock.advance(6000);
        check("the connection ended", words(w) + " " + w.unbinds, "ask, stop, bye 1");
        w.wire.allow();
        check("no new one for that", w.binds, 1);
        w.call("tap");
        check("the next begins with it", words(w), "allow, ask");
        w.wire.allow();
        w.clock.advance(6000);
        w.wire.allow();
        w.wire.stop(null, null, 0);
        words(w);
        w.call("tap");
        check("a Stop after it takes it back", words(w), "ask");
    }

    /** The other app is let go of once the BYE has gone out, or after 10 s. */
    private static void byeWaits() {
        World w = new World();
        w.call("tap");
        w.mcp.line.full = true;
        w.clock.advance(6000);
        check("not while the BYE waits", w.unbinds, 0);
        check("but over for whoever wants a connection", w.wire.current() == null, true);
        w.mcp.line.full = false;
        w.clock.advance(200);
        check("then", w.unbinds + " " + words(w), "1 ask, bye");
        w.call("tap");
        w.mcp.line.full = true;
        w.clock.advance(14_000);
        check("not yet", w.unbinds, 1);
        w.clock.advance(2000);
        check("after 10 s all the same", w.unbinds, 2);
    }

    /** What this app's own RunControl tells its listeners; the core hands it on to the other app in this way (PairedScreen.control). */
    private static final class Core implements RunControl.Listener {
        final World w = new World();
        final List<String> did = new ArrayList<>();

        Core() {
            RunControl.setClock(w.clock);
            RunControl.allow();
            RunControl.addListener(this);
            w.call("tap");
            w.wire.hold("runs");
            w.words.clear();
        }

        void end() {
            RunControl.endPause();
            RunControl.removeListener(this);
        }

        /** What happened here, and what the other app was told since the last time. */
        String seen() {
            w.clock.advance(100);
            String all = String.join(", ", did) + " / " + words(w);
            did.clear();
            return all;
        }

        @Override
        public boolean runsGoing() {
            return true;
        }

        @Override
        public void paused(boolean browser, int note, int toast) {
            did.add(browser ? "browser" : "paused " + note + " " + RunControl.pausedChat());
        }

        @Override
        public void pauseEnded() {
            did.add("ended");
        }

        @Override
        public void resumed() {
            did.add("resumed");
            w.control.resumed();
        }

        @Override
        public void expired() {
            did.add("expired");
        }

        @Override
        public void stopped() {
            did.add("stopped");
            w.control.stopped();
            w.control.stopRun("r1"); // (each chat's own Stop)
        }

        @Override
        public void allowed() {
            w.control.allowed();
        }

        @Override
        public void pauseStopped() {
            w.control.stoppedInPause();
        }

        @Override
        public void runsEnded() {
            w.control.runsEnded();
        }
    }

    private static void pausedThere() {
        Core c = new Core();
        Mcp m = c.w.mcp;
        m.does(McpProtocol.EVENT_PAUSED, McpProtocol.WHY_TOUCH, 1, "chat", null);
        check("a touch over there", c.seen(), "paused 5 chat / ");
        check("pauses here", RunControl.paused() + " " + RunControl.pauseNote(), "true 5");
        m.does(McpProtocol.EVENT_RESUMED, null, 4, "chat", null);
        check("the end of another pause", c.seen() + RunControl.paused(), " / true");
        m.does(McpProtocol.EVENT_RESUMED, null, 1, "chat", null);
        check("its end isn't sent back", c.seen(), "ended, resumed / ");
        m.does(McpProtocol.EVENT_PAUSED, McpProtocol.WHY_CALL, 2, null, "outside");
        check("a session outside Buddy's has no chat", c.seen(), "paused 4  / ");
        m.does(McpProtocol.EVENT_RESUMED, McpProtocol.WHY_OVER, 2, null, "outside");
        check("over, but not resumed", c.seen(), "ended / ");
        m.does(McpProtocol.EVENT_PAUSED, McpProtocol.WHY_TOUCH, 3, "chat", null);
        m.does(McpProtocol.EVENT_PAUSE_EXPIRED, null, 3, "chat", null);
        check("run out", c.seen(), "paused 5 chat, expired, ended, stopped / ");
        RunControl.allow();
        check("and allowed again", c.seen(), " / allow");
        m.does(McpProtocol.EVENT_PAUSED, McpProtocol.WHY_TOUCH, 4, "chat", null);
        c.seen();
        RunControl.resume();
        m.does(McpProtocol.EVENT_PAUSE_EXPIRED, null, 4, "chat", null); // (the two crossed)
        check("a pause that ran out as it was resumed stops nothing here", c.seen(), "ended, resumed / resume 4");
        c.end();
    }

    private static void pausedHere() {
        Core c = new Core();
        Mcp m = c.w.mcp;
        RunControl.pauseForBrowser("tab");
        RunControl.resume();
        check("the browser's pause is this app's own", c.seen(), "browser, ended, resumed / ");
        m.does(McpProtocol.EVENT_PAUSED, McpProtocol.WHY_TOUCH, 1, "chat", null);
        c.seen();
        RunControl.stopPaused();
        check("a chat stopped in it", c.seen(), "ended / stop-paused 1");
        RunControl.allow();
        m.does(McpProtocol.EVENT_PAUSED, McpProtocol.WHY_TOUCH, 2, "chat", null);
        c.seen();
        RunControl.runsEnded();
        check("the runs end in it", c.seen(), "ended / runs-ended 2");
        m.does(McpProtocol.EVENT_PAUSED, McpProtocol.WHY_TOUCH, 2, null, null);
        check("but a call waits in it over there: it is on here too, for no chat", c.seen() + RunControl.paused(), "paused 5  / true");
        RunControl.resume();
        check("and Continue ends it there", c.seen(), "ended, resumed / resume 2");
        RunControl.runsEnded();
        check("and without one", c.seen(), " / runs-ended");
        m.does(McpProtocol.EVENT_PAUSED, McpProtocol.WHY_TOUCH, 3, "chat", null);
        c.seen();
        RunControl.stop();
        check("Stop", c.seen(), "ended, stopped / stop 3, stop r1");
        RunControl.allow();
        m.does(McpProtocol.EVENT_PAUSED, McpProtocol.WHY_TOUCH, 4, "chat", null);
        c.seen();
        c.w.control.movedOn();
        check("moved on", c.seen(), "ended / moved-on 4");
        c.end();
    }

    private static void lostInPause() {
        for (int i = 0; i < 4; i++) {
            Core c = new Core();
            Mcp m = c.w.mcp;
            McpWire<Body>.Conn k = c.w.conn;
            m.does(McpProtocol.EVENT_PAUSED, McpProtocol.WHY_TOUCH, 1, "chat", null);
            c.seen();
            if (i == 0) m.die();
            else if (i == 1) k.end(McpWire.Why.ENDED);
            else if (i == 2) m.session.unpaired();
            else m.access(false);
            check("nothing holds its pause any more " + i, c.seen() + RunControl.paused(), "ended / false");
            c.end();
        }
        Core c = new Core();
        RunControl.pauseForBrowser("tab");
        c.w.mcp.die();
        check("the browser's stays", c.seen() + RunControl.pausedForBrowser(), "browser / true");
        c.end();

        c = new Core();
        RunControl.pauseForBrowser("tab");
        c.w.mcp.does(McpProtocol.EVENT_PAUSED, McpProtocol.WHY_TOUCH, 1, "chat", null);
        c.seen();
        check("both at once hold the phone", RunControl.paused() + " " + RunControl.pausedForBrowser(), "true false");
        c.w.mcp.die();
        c.seen();
        check("then it is the browser's again", RunControl.paused() + " " + RunControl.pausedForBrowser(), "true true");
        c.end();

        c = new Core();
        c.w.mcp.does(McpProtocol.EVENT_PAUSED, McpProtocol.WHY_TOUCH, 1, "chat", null);
        c.w.clock.advance(1); // (it is here, and waits for the main thread)
        c.w.conn.end(McpWire.Why.ENDED);
        check("an event that came just before the end", c.seen() + RunControl.paused(), "paused 5 chat, ended / false");
        c.end();
    }

    private static void stoppedThere() {
        Core c = new Core();
        c.w.mcp.does(McpProtocol.EVENT_STOPPED, null, 0, "chat", null);
        check("Stop over there", c.seen(), "stopped / ");
        check("refuses here", RunControl.revoked() != null, true);
        check("no session outside Buddy", c.w.stoppedOutside.size(), 0);
        RunControl.allow();
        c.w.mcp.does(McpProtocol.EVENT_STOPPED, null, 0, null, "outside-pc");
        check("one of its steps", c.seen() + c.w.stoppedOutside, "stopped / allow[outside-pc]");
        c.w.mcp.does("something-new", null, 0, null, null);
        check("an event of a newer version", c.seen(), " / ");
        c.end();
    }

    private static void highlighted() {
        World w = new World();
        try {
            McpWire.Answer a = w.wire.call(w, McpProtocol.HIGHLIGHT, McpWire.highlight(new JSONArray().put(3), new JSONObject().put("run", "r1")),
                    true, w.clock.now + 5000, () -> null);
            check("the outlines have a name", a.result.optString("token"), "t3");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        w.mcp.session.tell(McpProtocol.eventWith(McpProtocol.EVENT_MARKS_DONE, "token", "t3", "said", "DONE: the user tapped \"OK\" \\ \n."));
        w.clock.advance(100);
        check("the user did it", w.events, Arrays.asList("marks-done"));
        w.wire.unhighlight("t3");
        w.clock.advance(100);
        check("the question is over", words(w), "ask, unhighlight t3");
    }

    private static void merge() {
        List<String> dropped = new ArrayList<>();
        List<String> merged = new ArrayList<>(Arrays.asList("ask", "list_apps"));
        merged.addAll(ToolMerge.beside(merged, Arrays.asList("tap", "list_apps", "tap"), dropped));
        check("one list_apps", merged, Arrays.asList("ask", "list_apps", "tap"));
        check("the other ones are named", dropped, Arrays.asList("list_apps", "tap"));
        check("an outside caller sees nothing with the switch off", ToolMerge.open(true, false), false);
        check("and all with it on", ToolMerge.open(true, true), true);
        check("a chat always does", ToolMerge.open(false, false), true);
    }
}
