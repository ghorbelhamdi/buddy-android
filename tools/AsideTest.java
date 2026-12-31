package app.buddy.assistant;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Run by tools/aside-test.sh, from the project's folder. */
public final class AsideTest {
    private static int checks, failed;

    private static void check(String what, Object got, Object want) {
        checks++;
        if (java.util.Objects.equals(got, want)) return;
        failed++;
        System.out.println("FAIL " + what + ": got " + got + ", expected " + want);
    }

    /** What the helper refuses while Buddy is off for an app: with what AsideWatch.may lets through, all it knows. */
    private static final Set<String> REFUSED = new HashSet<>(Arrays.asList("off", "open", "rest", "keep", "light", "start", "view", "show",
            "gesture", "key", "text", "stay", "frame", "exec"));

    private static final String ME = "app.buddy.assistant/app.buddy.assistant.BuddyService", MCP = "app.buddy.mcp/app.buddy.assistant.McpService",
            OTHER = "com.example.passwords/.Fill", BANK = "com.example.bank", BANK2 = "com.example.pay";

    public static void main(String[] args) throws Exception {
        watch();
        gate(read("app/src/full/java/app/buddy/assistant/Shell.java"));
        waits(read("app/src/main/java/app/buddy/assistant/Tools.java"));
        nameless();
        list();
        rules();
        visits();
        late();
        System.out.println(checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static String read(String file) throws Exception {
        return new String(Files.readAllBytes(Paths.get(file)), StandardCharsets.UTF_8);
    }

    /** What stands in the text from the first of these on, up to the second. */
    private static String between(String text, String from, String to) {
        int at = text.indexOf(from);
        return text.substring(at, text.indexOf(to, at));
    }

    private static Set<String> set(String... l) {
        return new HashSet<>(Arrays.asList(l));
    }

    // ------------------------------------------------------------------ when the user has left

    private static final AsideWatch.Look SEEN = AsideWatch.Look.IN_SIGHT, OPEN = AsideWatch.Look.OPEN, CLOSED = AsideWatch.Look.CLOSED;

    private static long clock;
    private static AsideWatch w;

    private static void begin() {
        clock = 1_000_000;
        w = new AsideWatch(clock, 120_000, 10_000, 30_000);
    }

    /** Looks as the helper does, for that long, or until it says that the visit is over: the seconds it took, or -1. */
    private static long pass(long seconds, AsideWatch.Look look, boolean on) {
        long from = clock;
        while (clock - from < seconds * 1000) {
            clock += 1000;
            if (w.over(clock, look, on)) return (clock - from) / 1000;
        }
        return -1;
    }

    private static void watch() {
        begin();
        check("hours in front of the user", pass(5 * 3600, SEEN, true), -1L);
        check("left: 2 minutes", pass(3600, OPEN, true), 120L);
        begin();
        check("in another app for a code", pass(119, OPEN, true), -1L);
        pass(5, SEEN, true);
        check("and back: the time begins anew", pass(119, OPEN, true), -1L);
        begin();
        check("closed: 10 seconds", pass(3600, CLOSED, true), 10L);
        begin();
        pass(60, OPEN, true);
        check("left, and closed later", pass(3600, CLOSED, true), 1L);
        begin();
        check("being opened again takes a moment", pass(8, CLOSED, true), -1L);
        check("there it is", pass(8, SEEN, true), -1L);
        begin();
        check("the screen off for a moment", pass(20, SEEN, false), -1L);
        check("on again", pass(300, SEEN, true), -1L);
        check("off again: from the start", pass(29, SEEN, false), -1L);
        begin();
        pass(60, SEEN, true);
        // the look that finds it dark first is one second in
        check("dark: 30 seconds, whatever is in front", pass(3600, SEEN, false), 31L);
        begin();
        pass(1, SEEN, true);
        clock += 3_600_000; // asleep at once: nobody looked
        check("asleep for an hour, and awake with the app in front", w.over(clock, SEEN, true), false);
        clock += 3_600_000;
        check("asleep for an hour, and awake elsewhere", w.over(clock, OPEN, true), true);
        begin();
        check("a phone that doesn't say what is open", pass(24 * 3600, null, true), -1L);
        check("comes back in the dark", pass(3600, null, false), 31L);
        // the user's own times
        w = new AsideWatch(clock, 0, 0, 0);
        check("right away: not while it is in sight", w.over(clock, SEEN, true), false);
        check("right away: left", w.over(clock, OPEN, true), true);
        check("right away: closed", new AsideWatch(clock, 0, 0, 0).over(clock, AsideWatch.Look.CLOSED, true), true);
        check("right away: dark", new AsideWatch(clock, 0, 0, 0).over(clock, SEEN, false), true);
        w = new AsideWatch(clock, 3_600_000, 90_000, 600_000);
        pass(60, SEEN, true);
        check("an hour after leaving", pass(4000, OPEN, true), 3600L);
        w = new AsideWatch(clock, 3_600_000, 90_000, 600_000);
        pass(60, SEEN, true);
        check("a minute and a half after closing", pass(4000, AsideWatch.Look.CLOSED, true), 90L);

        // two apps of the list: only those the user had in sight hold Buddy off
        String other = "org.other.bank", chat = "org.chat";
        java.util.function.BiFunction<AsideWatch.Apps, Object[][], AsideWatch.Look> at = (a, open) -> {
            java.util.List<java.util.Set<String>> tasks = new java.util.ArrayList<>();
            java.util.List<Boolean> sight = new java.util.ArrayList<>();
            for (Object[] o : open) {
                tasks.add(new java.util.HashSet<>(Arrays.asList((String) o[0])));
                sight.add((Boolean) o[1]);
            }
            return a.look(tasks, sight);
        };
        AsideWatch.Apps a = new AsideWatch.Apps(BANK, new java.util.HashSet<>(Arrays.asList(BANK, other)));
        check("in sight, the other open from earlier", at.apply(a, new Object[][]{{BANK, true}, {other, false}}), SEEN);
        check("left", at.apply(a, new Object[][]{{chat, true}, {BANK, false}, {other, false}}), OPEN);
        check("swiped away: the other, never in sight, doesn't count", at.apply(a, new Object[][]{{chat, true}, {other, false}}),
                AsideWatch.Look.CLOSED);
        check("the other one after it", at.apply(a, new Object[][]{{other, true}}), SEEN);
        check("and it is the last", a.last, other);
        check("now it counts", at.apply(a, new Object[][]{{chat, true}, {other, false}}), OPEN);
        check("both in sight: the first is named", at.apply(a, new Object[][]{{BANK, true}, {other, true}}), SEEN);
        check("the first", a.last, BANK);
        check("none open", at.apply(a, new Object[][]{{chat, true}}), AsideWatch.Look.CLOSED);
    }

    // ------------------------------------------------------------------ what the helper still does

    private static void gate(String shell) {
        Set<String> commands = new TreeSet<>();
        String run = shell.substring(shell.indexOf("private static String run(String[] a)"));
        run = run.substring(0, run.indexOf("default:"));
        for (Matcher m = Pattern.compile("case \"(\\w+)\"").matcher(run); m.find(); ) commands.add(m.group(1));
        String serve = shell.substring(shell.indexOf("private static void serve("), shell.indexOf("private static final class Refused"));
        for (Matcher m = Pattern.compile("\"(\\w+)\"\\.equals\\(a\\[0]\\)").matcher(serve); m.find(); ) commands.add(m.group(1));
        check("the commands were found", commands.containsAll(Arrays.asList("ping", "exec", "frame", "aside", "back", "quit"))
                && commands.size() >= 19, true);
        for (String c : commands) {
            check("\"" + c + "\" of the helper is either refused while Buddy is off, or let through (AsideWatch.may), and this test knows which",
                    AsideWatch.may(c) != REFUSED.contains(c), true);
        }
        for (String c : REFUSED) check(c + " is still a command", commands.contains(c), true);
        check("one nobody knows", AsideWatch.may("anything"), false);
        int at = serve.indexOf("if (aside != null && !AsideWatch.may(a[0])) throw");
        check("asked before anything is done", at > 0 && at < serve.indexOf("a[0])) {") && at < serve.indexOf("run(a)"), true);
        // switching USB debugging on may end the helper: Buddy has to be back in Android's list by then
        String back = between(shell, "private static void putBack(Stepped s", "aside = null;");
        check("the services first, then debugging", back.contains("switchOn(services)") && back.indexOf("switchOn(services)") < back.indexOf("debuggingOn(s)"), true);
    }

    // ------------------------------------------------------------------ what agents get to know

    /** A phone tool is held at its start, and once more after the last thing it can wait in: that ends when Buddy goes. */
    private static void waits(String tools) {
        String call = between(tools, "private JSONObject call0(", "switch (name) {");
        int first = call.indexOf("asideNow(name)"), last = call.lastIndexOf("asideNow(name)");
        check("held at the start", first > 0 && first < call.indexOf("ToolSwitch.needsScreen(name)"), true);
        check("and again after every wait", last > first && last > call.lastIndexOf("awaitResume(") && last > call.lastIndexOf("awaitTurn(")
                && last > call.lastIndexOf("lockedNow("), true);
        check("before anything is done", last < call.indexOf("PhoneTools.NAMES.contains(name)"), true);
    }

    /** These go into chats, to live voice's provider, to paired devices or into a report: without the app's name. */
    private static void nameless() throws Exception {
        java.io.File[] all = new java.io.File("app/src/full/res").listFiles();
        int languages = 0;
        for (java.io.File d : all) {
            java.io.File f = new java.io.File(d, "strings_full.xml");
            if (!f.isFile()) continue;
            languages++;
            String text = read(f.getPath());
            for (String name : new String[]{"aside_run", "aside_chat_wait", "aside_chat_back"}) {
                String s = between(text, "<string name=\"" + name + "\">", "</string>");
                check(name + " in " + d.getName() + " has no name in it", s.contains("%"), false);
            }
        }
        check("all languages", languages >= 20, true);
    }

    // ------------------------------------------------------------------ Android's list

    private static void list() {
        List<String> ours = Arrays.asList(ME, MCP);
        check("the short form", AsideRules.full("a.b/.C"), "a.b/a.b.C");
        check("the long form", AsideRules.full(MCP), MCP);
        for (String none : new String[]{null, "", "null", "null\n"}) {
            check("empty, out", AsideRules.without(none, ours), "");
            check("empty, in", AsideRules.with(none, ours), ME + ":" + MCP);
            check("empty, has", AsideRules.has(none, ME), false);
        }
        for (String l : new String[]{null, "null", "", ME, ME + ":" + OTHER, "a/.B$C"}) check("a list: " + l, AsideRules.list(l), true);
        for (String no : new String[]{"cmd: Can't find service: settings", "Exception occurred while executing 'get':\na.b/.C", "x"}) {
            check("not a list: " + no, AsideRules.list(no), false);
        }
        check("Buddy alone", AsideRules.without(ME, ours), "");
        check("the others stay, in their order", AsideRules.without("z/.Z:" + ME + ":" + OTHER + ":" + MCP + ":a/.A", ours), "z/.Z:" + OTHER + ":a/.A");
        check("listed in short", AsideRules.without("app.buddy.assistant/.BuddyService:" + OTHER, ours), OTHER);
        check("listed twice", AsideRules.without(ME + ":" + ME + ":" + OTHER, ours), OTHER);
        check("at the end", AsideRules.with(OTHER, ours), OTHER + ":" + ME + ":" + MCP);
        check("one is in it", AsideRules.with("app.buddy.assistant/.BuddyService:" + OTHER, ours), "app.buddy.assistant/.BuddyService:" + OTHER + ":" + MCP);
        check("all are in it", AsideRules.with(ME + ":" + MCP, ours), ME + ":" + MCP);
        check("nothing to put back", AsideRules.with(OTHER, Collections.<String>emptyList()), OTHER);
        check("to put back: those that were in it", AsideRules.taken(OTHER + ":" + ME, ours), Arrays.asList(ME));
        check("both", AsideRules.taken(MCP + ":app.buddy.assistant/.BuddyService", ours), ours);
        check("Buddy was quicker than the helper: it comes back all the same", AsideRules.taken(OTHER + ":" + MCP, ours), ours);
        check("and alone", AsideRules.taken("", ours), Arrays.asList(ME));
        check("another app's of a like name", AsideRules.without(ME + "2:" + OTHER, ours), ME + "2:" + OTHER);
    }

    // ------------------------------------------------------------------ the decisions

    private static void rules() {
        Set<String> picked = new HashSet<>(Arrays.asList(BANK, BANK2));
        Collection<String> none = Collections.emptyList(), home = Collections.singletonList("com.example.home"), bank = Collections.singletonList(BANK);
        check("the app of the list", AsideRules.begins(bank, picked, set()), BANK);
        check("in half of a split screen", AsideRules.begins(Arrays.asList("com.example.notes", BANK), picked, set()), BANK);
        check("another app", AsideRules.begins(home, picked, set()), null);
        check("nothing picked", AsideRules.begins(bank, set(), set()), null);
        check("switched on over it", AsideRules.begins(bank, picked, set(BANK)), null);
        check("the other one all the same", AsideRules.begins(Arrays.asList(BANK, BANK2), picked, set(BANK)), BANK2);

        Set<String> skip = new HashSet<>();
        AsideRules.skips(skip, none, picked, true);
        check("switched on under the shade: not known yet over what", skip, set());
        AsideRules.skips(skip, Arrays.asList(BANK, "com.example.notes", BANK2), picked, true);
        check("over both halves of a split screen", skip, set(BANK, BANK2));
        check("so it stays on", AsideRules.begins(Arrays.asList(BANK, BANK2), picked, skip), null);
        AsideRules.skips(skip, none, picked, false);
        check("the shade over it", skip, set(BANK, BANK2));
        AsideRules.skips(skip, bank, picked, false);
        check("still there, the other one is gone", skip, set(BANK));
        check("which counts again", AsideRules.begins(Arrays.asList(BANK, BANK2), picked, skip), BANK2);
        AsideRules.skips(skip, home, picked, false);
        check("out of sight", skip, set());
        AsideRules.skips(skip, home, picked, true);
        check("switched on elsewhere", skip, set());

        check("the helper sees to it", AsideRules.way("on", false), AsideRules.Way.BY_ITSELF);
        check("the helper is blind", AsideRules.way("blind", true), AsideRules.Way.WHEN_DARK);
        check("no helper, Buddy may write the list", AsideRules.way(null, true), AsideRules.Way.WHEN_DARK);
        check("neither", AsideRules.way(null, false), AsideRules.Way.BY_HAND);

        check("the tile, and nobody to put Buddy back", AsideRules.plainOff(AsideRules.Way.BY_HAND, false), true);
        check("the same with an app of the list", AsideRules.plainOff(AsideRules.Way.BY_HAND, true), false);
        check("the tile, and it comes back", AsideRules.plainOff(AsideRules.Way.BY_ITSELF, false)
                || AsideRules.plainOff(AsideRules.Way.WHEN_DARK, false), false);

        check("fine", AsideRules.tick("on " + BANK + " 5 9", 0, true), AsideRules.Tick.FINE);
        check("blind is fine too", AsideRules.tick("blind " + BANK + " 5 9", 0, true), AsideRules.Tick.FINE);
        check("one look without an answer", AsideRules.tick(null, 1, true), AsideRules.Tick.FINE);
        check("two", AsideRules.tick(null, 2, true), AsideRules.Tick.GONE);
        check("two, and there never was a helper", AsideRules.tick(null, 2, false), AsideRules.Tick.GONE);
        check("done just now", AsideRules.tick("none", 1, true), AsideRules.Tick.FINE);
        check("done, and Buddy isn't back", AsideRules.tick("none", 2, true), AsideRules.Tick.OVER);
        check("another helper knows of no visit", AsideRules.missed("none", false), false);
        check("and that ends none", AsideRules.tick("none", 2, false), AsideRules.Tick.FINE);
        check("it can put Buddy back in the dark", AsideRules.way("none", false), AsideRules.Way.WHEN_DARK);
        for (String a : new String[]{"on " + BANK + " 0 0", "blind " + BANK + " 1 2", "on"}) check("sees to it: " + a, AsideRules.sees(a), true);
        for (String a : new String[]{"none", null}) check("doesn't: " + a, AsideRules.sees(a), false);
        check("the app", AsideRules.part("on " + BANK + " 5 0", 1), BANK);
        check("a time", AsideRules.part("on " + BANK + " 5 0", 3), "0");
        check("no such part", AsideRules.part("none", 1), null);
        check("no answer", AsideRules.part(null, 1), null);
        check("how long it took", AsideRules.times("on " + BANK + " 1450 2300", 1000),
                "left Android's list after 450 ms, app opened again after 1300 ms");
        check("on its way", AsideRules.times("on " + BANK + " 1450 0", 1000), null);
        check("a phone that didn't take the list", AsideRules.times("blind " + BANK + " 0 8000", 1000),
                "didn't leave Android's list, app opened again after 7000 ms");
        for (String a : new String[]{null, "none"}) check("no times: " + a, AsideRules.times(a, 1000), null);

        // phone control off: Buddy and Buddy MCP leave together, whether Buddy was still in the list or not
        for (String was : new String[]{OTHER + ":" + ME + ":" + MCP, OTHER + ":" + MCP, MCP + ":" + OTHER})
            check("off: only the others stay, of " + was, AsideRules.without(was, Arrays.asList(MCP, ME)), OTHER);
        check("on again: Buddy MCP as well, once", AsideRules.with(AsideRules.with(OTHER + ":" + ME, Arrays.asList(MCP)), Arrays.asList(MCP)),
                OTHER + ":" + ME + ":" + MCP);

        check("debugging: Buddy may switch it", AsideRules.debugging(true, 30, false), true);
        check("debugging: the helper on Android 17", AsideRules.debugging(false, 37, true), true);
        check("debugging: before that the helper would end with the Wi-Fi", AsideRules.debugging(false, 36, true), false);
        check("debugging: nobody to switch it on again", AsideRules.debugging(false, 37, false), false);

        AsideRules.Visit v = new AsideRules.Visit();
        v.pkg = BANK;
        v.label = "My\nBank\t24";
        v.way = AsideRules.Way.WHEN_DARK;
        v.boot = 7;
        v.at = 123456789012L;
        v.usb = v.self = v.took = true;
        v.services = Arrays.asList(ME, MCP);
        AsideRules.Visit r = AsideRules.Visit.read(v.save());
        check("written down and read", Arrays.asList(r.pkg, r.label, r.way, r.boot, r.at, r.paused, r.usb, r.self, r.mcpOn, r.took, r.services),
                Arrays.asList(BANK, "My Bank 24", AsideRules.Way.WHEN_DARK, 7, 123456789012L, false, true, true, false, true, Arrays.asList(ME, MCP)));
        check("again the same", r.save(), v.save());
        check("both to put back", r.off(), Arrays.asList(ME, MCP));
        r.mcpOn = true;
        check("nobody took Buddy MCP out: what the user does with it stands", r.off(), Arrays.asList(ME));
        check("but it is known", r.services, Arrays.asList(ME, MCP));
        for (String bad : new String[]{null, "", "x", v.save().replace("WHEN_DARK", "LATER"), v.save().replace("\t7\t", "\tseven\t")}) {
            check("not a visit: " + bad, AsideRules.Visit.read(bad), null);
        }
    }

    // ------------------------------------------------------------------ both together

    /** The helper as Shell has it, with a list in place of Android's and no phone. */
    private static final class Helper {
        String list = OTHER + ":" + ME + ":" + MCP;
        AsideWatch watch;
        List<String> out;
        boolean alive = true;

        String ask(String... a) {
            if (!alive) return null;
            if (watch != null && !AsideWatch.may(a[0])) return null;
            switch (a[0]) {
                case "aside":
                    if (a.length == 1) return watch == null ? "none" : "on " + BANK + " 1 2";
                    out = AsideRules.taken(list, Arrays.asList(a[1].split(",")));
                    list = AsideRules.without(list, Arrays.asList(a[1].split(",")));
                    watch = new AsideWatch(clock, 120_000, 10_000, 30_000);
                    return "on";
                case "back":
                    watch = null;
                    list = AsideRules.with(list, a[1].isEmpty() ? Collections.<String>emptyList() : Arrays.asList(a[1].split(",")));
                    return "";
                default:
                    return "done";
            }
        }

        void look(AsideWatch.Look look, boolean on) {
            clock += AsideWatch.LOOK_MS;
            if (alive && watch != null && watch.over(clock, look, on)) ask("back", String.join(",", out));
        }
    }

    private static void visits() {
        Helper h = new Helper();
        check("a command before", h.ask("exec"), "done");
        check("it begins", h.ask("aside", ME + "," + MCP), "on");
        check("both of Buddy's are off, the other stays", h.list, OTHER);
        check("no command meanwhile", h.ask("exec"), null);
        check("no picture either", h.ask("frame"), null);
        for (int i = 0; i < 100; i++) h.look(SEEN, true);
        check("still off", h.list, OTHER);
        for (int i = 0; i < 41; i++) h.look(OPEN, true);
        check("both are back", h.list, OTHER + ":" + ME + ":" + MCP);
        check("asked once more", h.ask("back", ME + "," + MCP), "");
        check("changes nothing", h.list, OTHER + ":" + ME + ":" + MCP);
        check("and it works again", h.ask("exec"), "done");

        h.list = ME;
        h.ask("aside", ME + "," + MCP);
        for (int i = 0; i < 5; i++) h.look(CLOSED, true);
        check("Buddy MCP was off before: it stays off", h.list, ME);

        h.list = ME + ":" + MCP;
        h.ask("aside", ME + "," + MCP);
        h.ask("back", MCP); // (the user switched phone control off meanwhile)
        for (int i = 0; i < 100; i++) h.look(CLOSED, true);
        check("switched off for good: only Buddy MCP is back", h.list, MCP);

        h.list = ME + ":" + OTHER;
        h.ask("aside", ME);
        h.alive = false;
        int misses = 0;
        AsideRules.Tick t = AsideRules.Tick.FINE;
        for (int i = 0; i < 2; i++) t = AsideRules.tick(h.ask("aside"), ++misses, true);
        check("the helper ended", t, AsideRules.Tick.GONE);
        check("so the way back is another", AsideRules.way(h.ask("aside"), false), AsideRules.Way.BY_HAND);
    }

    /** As Aside.check does, once: what Buddy makes of the helper. */
    private static AsideRules.Tick check(Helper h, AsideRules.Visit v, int[] misses) {
        String answer = h.ask("aside");
        if (AsideRules.sees(answer)) {
            v.took = true;
            v.mcpOn = false;
        }
        misses[0] = AsideRules.missed(answer, v.took) ? misses[0] + 1 : 0;
        AsideRules.Tick t = AsideRules.tick(answer, misses[0], v.took);
        if (t == AsideRules.Tick.GONE || !AsideRules.missed(answer, v.took)) v.way = AsideRules.way(answer, v.self);
        return t;
    }

    /** A helper that is only starting, or slow, when the user opens their app. */
    private static void late() {
        Helper h = new Helper();
        h.alive = false;
        AsideRules.Visit v = new AsideRules.Visit();
        v.services = Arrays.asList(ME, MCP);
        int[] misses = {0};
        v.took = h.ask("aside", ME + "," + MCP) != null;
        v.way = AsideRules.way(null, false);
        v.mcpOn = true;
        h.list = AsideRules.without(h.list, Arrays.asList(ME)); // (Buddy took itself out)
        check("one look", check(h, v, misses), AsideRules.Tick.FINE);
        h.alive = true;
        for (int i = 0; i < 100; i++) check("it came up: Buddy stays off, look " + i, check(h, v, misses), AsideRules.Tick.FINE);
        check("and comes back in the dark now", v.way, AsideRules.Way.WHEN_DARK);
        h.ask("back", String.join(",", v.off()));
        check("which it does", h.list, OTHER + ":" + MCP + ":" + ME);

        h = new Helper();
        v.services = Arrays.asList(ME, MCP);
        v.way = AsideRules.way(null, false); // (no answer in time)
        v.took = false;
        v.mcpOn = true;
        misses[0] = 0;
        h.ask("aside", ME + "," + MCP); // (done all the same)
        check("a helper that answered too late", check(h, v, misses), AsideRules.Tick.FINE);
        check("sees to the way back", v.way, AsideRules.Way.BY_ITSELF);
        h.ask("back", String.join(",", v.off()));
        check("Turn on now brings both back", h.list, OTHER + ":" + ME + ":" + MCP);
        check("done", check(h, v, misses), AsideRules.Tick.FINE);
        check("and Buddy isn't there", check(h, v, misses), AsideRules.Tick.OVER);
    }
}
