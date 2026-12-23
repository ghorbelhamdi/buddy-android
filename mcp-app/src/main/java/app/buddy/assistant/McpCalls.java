package app.buddy.assistant;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Every call of a screen tool in Buddy MCP goes through here: the checks the full Buddy's core makes around one
 * (Tools.call), which doesn't run in this app. Each step of do_steps and of a routine gets them again (step), as it is
 * that tool as much as a call of its own.
 */
final class McpCalls {
    /** Calls under way: the chip and the watch for the user's touch stay on for as long as one is (ScreenHost.runsActive). */
    private static final Set<ScreenCall> UNDER_WAY = ConcurrentHashMap.newKeySet();
    /** The one that came last: whose name the chip has. */
    private static volatile ScreenCall last;

    private McpCalls() {
    }

    /** Not one that nobody waits for any more: it touches nothing, however long its thread still takes to end. */
    static boolean underWay() {
        for (ScreenCall c : UNDER_WAY) if (c.gone == null || !c.gone.getAsBoolean()) return true;
        return false;
    }

    /** Is one that this app makes itself under way, a routine's or its own test's? */
    static boolean testUnderWay() {
        for (ScreenCall c : UNDER_WAY) if (c.tryIt) return true;
        return false;
    }

    static ScreenCall last() {
        return last;
    }

    /**
     * Runs a screen tool and returns its result, or why it didn't run (a thread of its own: it can wait for the user).
     * Null: screen access is off, or went off meanwhile.
     */
    static JSONObject call(String tool, JSONObject a, ScreenCall c) throws Exception {
        // this thread's last call may have left them
        Tools.DISPLAY.remove();
        Tools.USER_SCREEN.remove();
        Tools.WENT.remove();
        ScreenGuard.noGo();
        ScreenService s = ScreenService.get();
        if (s == null) return null;
        if (!s.owns(tool)) throw new IllegalArgumentException("Unknown tool " + tool);
        UNDER_WAY.add(c);
        McpScreenHost.begin();
        try {
            JSONObject r = checked(s, tool, a, c);
            JSONObject told = McpScreenHost.told();
            return told.length() == 0 ? r : r.put("_meta", new JSONObject().put(McpProtocol.RESULT_META, told));
        } catch (Tools.Disconnected gone) {
            return null;
        } finally {
            UNDER_WAY.remove(c);
        }
    }

    private static JSONObject checked(ScreenService s, String tool, JSONObject a, ScreenCall c) throws Exception {
        ScreenHost host = ScreenHost.get();
        String stopped = host.stopped(c); // (RunControl.revoked among the rest)
        if (stopped != null) return Tools.text(stopped);
        if (!host.toolOn(c, tool)) return Tools.text(ToolSwitch.refusal(tool));
        // find and collect scroll: not with scrolling off
        if (("find".equals(tool) || "collect".equals(tool)) && !host.toolOn(c, "scroll")) return Tools.text(ToolSwitch.refusal("scroll"));
        // a routine's list, its noted steps and saving one use nothing of the screen: no card, lock or pause is in their way
        if ("routine".equals(tool) && !"run".equals(a.optString("action"))) {
            if (c.helper && "save".equals(a.optString("action")))
                return Tools.text("Not for a sub-agent: saving a routine is for the chat the user talks to.");
            return s.call(tool, a, c);
        }
        String capped = count(s, c, tool, a);
        if (capped != null) return Tools.text(capped);
        String held = held(s, tool, c);
        if (held != null) return Tools.text(held);
        if (!"point_out".equals(tool)) { // (pointing something out goes on while the user has the phone)
            held = s.awaitResume(tool);
            if (held == null) held = host.stopped(c); // the wait can be long: nobody may want it any more
            if (held == null) held = held(s, tool, c); // a card may have come, or the lock screen
            if (held != null) return Tools.text(held);
        }
        if (ScreenService.get() != s) throw new Tools.Disconnected();
        last = c;
        if (!c.tryIt && !McpHandler.CALL.get().works(c.chat, c.run, c.key, c.awake)) return Tools.text(host.stopped(c)); // (just now)
        s.onToolActivity(tool, false);
        s.mainHandler().post(c.tryIt ? McpScreenHost::holdScreenChanged : ((McpScreenHost) host)::stepBegan);
        Tools.WENT.set(true);
        JSONObject r = s.call(tool, a, c);
        JSONArray content = r.optJSONArray("content");
        JSONObject first = content == null ? null : content.optJSONObject(0);
        boolean failed = Tools.notDone(r) || first != null && first.optString("text").startsWith(McpScreenHost.CHANGED);
        String touched = s.answered(tool, a, c, first == null ? "" : first.optString("text"), failed);
        tell(s, tool, c, touched, !failed && marked(s, "acts").contains(tool));
        return r;
    }

    /**
     * What Buddy Code goes by after a step that went ahead: the app in front now and the user's choice for it, what was
     * touched, and for a chat's View steps a picture.
     */
    private static void tell(ScreenService s, String tool, ScreenCall c, String touched, boolean changed) {
        try {
            JSONObject front = s.front(c);
            if (front != null) {
                McpScreenHost.tell("app", front.opt("pkg"));
                McpScreenHost.tell("appName", front.opt("appName"));
                // (not front's mode: that is for this caller, and "Always ask" or a rule's run makes Trust something else)
                McpScreenHost.tell("mode", Guard.mode(s, front.optString("pkg"), null));
            }
            McpScreenHost.tell("touched", touched);
            McpScreenHost.tell("changed", changed);
            if (c.chat != null && !c.incognito && !c.tryIt) McpScreenHost.tell("picture", StepPicture.of(s, tool, c.chat, changed));
        } catch (Tools.Disconnected gone) { // (the step is done all the same, and its result counts)
        }
    }

    /** What stands in the way of this tool now: a card that waits for the user, or a locked phone. Null: nothing. */
    private static String held(ScreenService s, String tool, ScreenCall c) throws JSONException {
        ScreenHost host = ScreenHost.get();
        // Back, Home or another app would take away what the card asks about, as a tap would
        if (host.cardWaiting(c) && marked(s, "acts").contains(tool)) return "BLOCKED: a card is waiting for the user's answer. Wait for it; don't touch the phone.";
        if (host.locked()) return "Phone is locked: the screen tools work again once the user unlocks it. Tell the user to unlock the phone, or stop here.";
        return null;
    }

    private static final Map<String, Set<String>> MARKED = new ConcurrentHashMap<>();

    /** The tools whose own schema has this mark: "acts" (it changes the screen), "counted" (see count). As ToolProvider.list. */
    private static Set<String> marked(ScreenService s, String mark) throws JSONException {
        Set<String> known = MARKED.get(mark);
        if (known == null) {
            known = new HashSet<>();
            JSONArray all = new JSONArray();
            s.list(all);
            for (int i = 0; i < all.length(); i++) {
                JSONObject t = all.getJSONObject(i);
                if (ToolProvider.meta(t).optBoolean(mark)) known.add(t.getString("name"));
            }
            MARKED.put(mark, known);
        }
        return known;
    }

    // ------------------------------------------------------------------ the same action again and again

    /** The same action this many times in a row looks like a loop, as in the full Buddy (Tools.countStep). */
    private static final int MAX_REPEATS = 6;
    /** Going over a list again and again is normal. */
    private static final Set<String> REPEATS_OK = new HashSet<>(java.util.Arrays.asList("scroll", "swipe"));
    /** For each run: its last action, and how often that came in a row. */
    private static final Map<String, Repeats> REPEATS = new ConcurrentHashMap<>();

    private static final class Repeats {
        private String last;
        private int times;

        /** Is this one too many? Then so is every action after it in this run, as the agent was told to stop. */
        synchronized boolean tooMany(String action, boolean repeatsOk) {
            if (times >= MAX_REPEATS) return true;
            times = !repeatsOk && action.equals(last) ? times + 1 : 1;
            last = action;
            return times >= MAX_REPEATS;
        }
    }

    /**
     * Counts a run's actions, a call of its own and a step alike: any other action in between starts the count again. A
     * session without a run isn't counted: nothing would ever start its count again. Null: go ahead; else what the agent
     * is told.
     */
    private static String count(ScreenService s, ScreenCall c, String tool, JSONObject a) throws JSONException {
        if (c.run == null || c.run.isEmpty() || !marked(s, "counted").contains(tool)) return null;
        if (!REPEATS.computeIfAbsent(c.run, k -> new Repeats()).tooMany(tool + " " + a, REPEATS_OK.contains(tool))) return null;
        return "STOPPED by Buddy: the same action " + MAX_REPEATS + " times in a row looks"
                + " like a loop. Don't try more actions; tell the user what's done and what's left. They can tell you to go on.";
    }

    /**
     * May this step of do_steps or of a routine go ahead? Its switch, Stop and the pause are ScreenTools' to check; here
     * is the rest of what a call of its own gets. Null: yes; else what the agent is told.
     */
    static String step(ScreenCall c, String tool, JSONObject a) {
        ScreenService s = ScreenService.get();
        if (s == null) throw new Tools.Disconnected();
        ScreenGuard.noGo();
        try {
            String capped = count(s, c, tool, a);
            return capped != null ? capped : held(s, tool, c);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }
}
