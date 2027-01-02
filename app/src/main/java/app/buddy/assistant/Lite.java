package app.buddy.assistant;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Lite mode, for small models (a model on this phone, issue #63): the agent starts with a dozen phone tools and
 * a short prompt instead of all of them, and loads a group of the others with more_tools when the task needs it. A
 * small model reads its whole prompt again at every step: 24k tokens made each step take minutes on a phone. Only
 * OpenCode chats (buddy-run also leaves out its own tools, skills and the user's MCP servers there).
 */
final class Lite {
    static final String MORE = "more_tools";

    /** The warm-up's run (WarmUp): a fresh lite chat of its own, never in Buddy's list, so it gets a new chat's tools. */
    static final String WARM_ID = "warmup-chat";
    static volatile Sessions.Session warm;

    /** Always there, with the tools a provider marks so (the screen's: ToolProvider.list) and what isCore adds. */
    private static final Set<String> CORE = new HashSet<>(Arrays.asList("ask", "confirm", "notify", "device_status", MORE));

    /**
     * {name, what it's for, its tools} while agents can use the phone's screen; a tool in none of them goes with
     * "advanced". The engine on the phone starts a chat from a saved state of these texts, so they never change with what
     * is switched on or off.
     */
    private static final String[][] GROUPS = {
            {"screen", "more screen tools: long press, screenshot, scroll until some text shows or gather a long list, "
                    + "several steps in one call, saved routines, open a link, list the apps, point something out to the user",
                    "long_press", "screenshot", "find", "collect", "do_steps", "routine", "wait", "open_url", "list_apps", "point_out"},
            {"info", "the phone's status, its notifications (read them, reply to one), location, calendar events, "
                    + "recent calls and SMS (when the user allowed them), what's playing, the clipboard",
                    "device_status", "notifications", "reply_notification", "location", "calendar_events", "call_log",
                    "sms_list", "media",
                    "clipboard_read", "clipboard_write"},
            {"quick", "set an alarm or a timer, add a calendar event, share something, take a photo",
                    "set_alarm", "set_timer", "add_calendar_event", "share", "take_photo"},
            {"browser", "the background browser, for web pages",
                    "browser_open", "browser_read", "browser_click", "browser_type", "browser_scroll", "browser_back",
                    "browser_screenshot", "browser_tabs"},
            {"schedule", "messages to yourself at a later time, rules for incoming notifications",
                    "schedule_message", "list_scheduled", "cancel_scheduled", "add_notification_rule"},
            {"advanced", "a team of other agents, phone commands, installing an app, saving a file to Downloads, updating Buddy"},
    };

    /**
     * The same without the phone's screen: {name, a tool, what it's for, a tool, what it's for, ...}, where "" is said
     * with another tool or needs no word. A group is told as what it still has (groups).
     */
    private static final String[][] PLAIN = {
            {"info", "device_status", "", "notifications", "", "reply_notification", "answer a notification",
                    "location", "the phone's location", "calendar_events", "calendar events", "call_log", "recent calls",
                    "sms_list", "text messages", "media", "what's playing", "clipboard_read", "read the clipboard",
                    "clipboard_write", "copy a text to the clipboard", "list_apps", "the names of the installed apps"},
            {"quick", "set_alarm", "set an alarm", "set_timer", "set a timer", "add_calendar_event", "add a calendar event",
                    "share", "share something", "take_photo", "take a photo", "wait", "wait a moment"},
            {"browser", "browser_open", "the background browser, for web pages", "browser_read", "", "browser_click", "",
                    "browser_type", "", "browser_scroll", "", "browser_back", "", "browser_screenshot", "", "browser_tabs", ""},
            {"schedule", "schedule_message", "messages to yourself at a later time", "list_scheduled", "",
                    "cancel_scheduled", "", "add_notification_rule", "rules for incoming notifications"},
            {"advanced", "team", "a team of other agents", "team_start", "", "team_change", "",
                    "run_on_computer", "commands on the user's own computers", "save_to_downloads", "saving a file to Downloads"},
    };

    /** The group the same list starts with where another app lends the screen (this app's own has the groups above). */
    private static final String[] LENT = {"screen", "long_press", "long press", "screenshot", "a picture of the screen",
            "find", "scroll until some text shows", "collect", "gather a long list", "do_steps", "several steps in one call",
            "routine", "saved routines", "open_url", "open a link", "point_out", "point something out to the user"};

    /** GROUPS where this app has a screen of its own to use, else the lists that name only what the app has. */
    private static String[][] groups(boolean own) {
        if (own) return GROUPS;
        ScreenLayer screen = BuddyCore.get().screen();
        if (screen == null || screen.provider() == null) return PLAIN;
        String[][] all = new String[PLAIN.length + 1][];
        all[0] = LENT;
        System.arraycopy(PLAIN, 0, all, 1, PLAIN.length);
        return all;
    }

    /** The screen can be used now, and it is this app's own. */
    private static boolean own() {
        return Edition.screenReady() && Edition.localScreen();
    }

    /** Set while a call loaded tools: the reply tells the agent's client the list changed (see McpServer). */
    static final ThreadLocal<Boolean> CHANGED = new ThreadLocal<>();

    /** How many times each chat's agent asked for its tool list (see McpServer: more_tools waits for the next). */
    private static final java.util.Map<String, Long> LISTED = new java.util.concurrent.ConcurrentHashMap<>();

    static void listing(String chat) {
        if (chat != null) LISTED.merge(chat, 1L, Long::sum);
    }

    static long listed(String chat) {
        Long n = chat == null ? null : LISTED.get(chat);
        return n == null ? 0 : n;
    }

    private Lite() {
    }

    /**
     * Is this chat in lite mode? Automatic: an OpenCode chat on a model on this phone (OnPhone). One on the user's own
     * computer can be a big model that does fine with everything (and with Linux tools): there it's the user's pick.
     */
    static boolean on(Sessions.Session ses) {
        if (ses == null || !"opencode".equals(ses.backend)) return false;
        if (small(ses)) return true; // (everything else is many times its window)
        if (ses.lite != null) return ses.lite;
        Providers.P p = Providers.of(Models.effective(ses));
        return p != null && OnPhone.ID.equals(p.id);
    }

    /** The calling chat, when it's in lite mode; else null. */
    static Sessions.Session caller(Context c) {
        String chat = McpServer.CALLER_CHAT.get();
        Sessions.Session w = warm;
        if (w != null && WARM_ID.equals(chat)) return w; // (the warm-up's chat, not in Buddy's list: see WarmUp)
        ChatHub hub = chat == null ? null : ChatHub.get(c);
        Sessions.Session ses = hub == null ? null : hub.sessions.find(chat);
        return on(ses) ? ses : null;
    }

    private static String group(String tool, boolean own) {
        for (String[] g : groups(own)) {
            for (int i = own ? 2 : 1; i < g.length; i += own ? 1 : 2) if (g[i].equals(tool)) return g[0];
        }
        return "advanced";
    }

    /** What more_tools says a group is for; without a screen of its own, of the tools in this list. */
    private static String about(String[] g, JSONArray all, boolean own) {
        if (own) return g[1];
        Set<String> there = new HashSet<>();
        for (int i = 0; i < all.length(); i++) there.add(all.optJSONObject(i).optString("name"));
        StringBuilder b = new StringBuilder();
        for (int i = 1; i < g.length; i += 2) {
            if (there.contains(g[i]) && !g[i + 1].isEmpty()) b.append(b.length() > 0 ? ", " : "").append(g[i + 1]);
        }
        return b.toString();
    }

    /**
     * Is this one always there? Without the phone's screen the notifications and the browser are too: they are what such
     * a chat's phone tools mostly do.
     */
    private static boolean isCore(JSONObject tool, boolean screen) {
        String n = tool.optString("name");
        return CORE.contains(n) || "core".equals(ToolProvider.meta(tool).optString("lite"))
                || !screen && ("notifications".equals(n) || n.startsWith("browser_"));
    }

    /**
     * Qwen4 (or MiniCPM5) on the phone's own engine gets one fixed list (see buddy-run): the core without more_tools, and what
     * installing a built app takes (liteFixed, see ToolProvider.list; where Buddy can't install one, the tool that saves
     * it for the user). The engine starts every step from a saved state of the prompt; a list that grows during a chat
     * made it read the whole prompt again. The one on the Pixel's TPU has a fixed list too, a shorter one (SMALL).
     */
    static boolean fixed(Sessions.Session ses) {
        String ref = Models.effective(ses);
        Providers.P p = Providers.of(ref);
        return p != null && OnPhone.ID.equals(p.id) && (BuddyEngine.runs(Providers.model(ref)) || TpuEngine.runs(Providers.model(ref)));
    }

    /**
     * All that a chat on the Pixel's TPU gets: its model's window (4,096 tokens) also holds the instructions, the earlier
     * chat and the answer, so there is no room for reading screens or web pages. What the phone does in one call stays.
     */
    private static final Set<String> SMALL = new HashSet<>(Arrays.asList("ask", "confirm", "device_status", "notifications", "calendar_events",
            "add_calendar_event", "set_alarm", "set_timer", "media", "open_app", "clipboard_write"));

    /** This chat's model is the one with the small window (TpuEngine). */
    static boolean small(Sessions.Session ses) {
        String ref = Models.effective(ses);
        Providers.P p = Providers.of(ref);
        return p != null && OnPhone.ID.equals(p.id) && TpuEngine.runs(Providers.model(ref));
    }

    /** The same tool in few words, for the small window: these two come with a page of them. */
    private static JSONObject brief(JSONObject tool) throws JSONException {
        String n = tool.optString("name");
        if (!"ask".equals(n) && !"confirm".equals(n)) return tool;
        JSONObject t = new JSONObject(tool.toString());
        JSONObject props = t.getJSONObject("inputSchema").getJSONObject("properties");
        if ("ask".equals(n)) {
            t.put("description", "Ask the user a question and wait for the answer: 2 to 4 answer buttons, or the user types their own.");
            props.remove("highlight");
            props.remove("browser_highlight");
        } else t.put("description", "Ask the user to approve an action and wait. Returns APPROVED, DENIED or CHANGES REQUESTED.");
        return t;
    }

    /** What a lite chat's agent sees of all: the core, the groups it loaded, more_tools; read_screen without "screen". */
    static JSONArray filter(JSONArray all, Sessions.Session ses) throws JSONException {
        JSONArray out = new JSONArray();
        final boolean screen = Edition.screenReady(), own = own();
        if (!screen && Tools.othersRun()) { // (the browser isn't for a notification rule's run)
            JSONArray some = new JSONArray();
            for (int i = 0; i < all.length(); i++) {
                if (!all.getJSONObject(i).optString("name").startsWith("browser_")) some.put(all.getJSONObject(i));
            }
            all = some;
        }
        if (small(ses)) {
            for (int i = 0; i < all.length(); i++) {
                JSONObject t = all.getJSONObject(i);
                if (SMALL.contains(t.optString("name"))) out.put(brief(t));
            }
            return out;
        }
        if (fixed(ses)) {
            boolean team = ses.team != null, installs = Edition.FULL && screen;
            for (int i = 0; i < all.length(); i++) {
                JSONObject t = all.getJSONObject(i);
                String n = t.optString("name");
                boolean extra = ToolProvider.meta(t).optBoolean("liteFixed") || !installs && "save_to_downloads".equals(n);
                if (MORE.equals(n) || !(isCore(t, screen) || extra || (team && "team".equals(n)))) continue;
                if ("read_screen".equals(n)) { // it reads its own screen, never the user's
                    t = new JSONObject(t.toString());
                    JSONObject props = t.getJSONObject("inputSchema").optJSONObject("properties");
                    if (props != null) props.remove("screen");
                }
                out.put(t);
            }
            return out;
        }
        Set<String> loaded;
        synchronized (ses.liteGroups) {
            loaded = new HashSet<>(ses.liteGroups);
        }
        StringBuilder groups = new StringBuilder();
        // every group, loaded ones too: the list (and so this tool's text) stays the same in every chat, so the engine
        // on the phone can start a new chat from the saved start of an earlier one (a loaded group's tools come in
        // their place among the others; this text changing too would part the chats sooner)
        for (String[] g : groups(own)) {
            boolean any = false; // (the browser's group only while the browser is on)
            for (int i = 0; i < all.length() && !any; i++) {
                JSONObject t = all.getJSONObject(i);
                any = !isCore(t, screen) && group(t.optString("name"), own).equals(g[0]);
            }
            if (any) groups.append(groups.length() > 0 ? "; " : "").append(g[0]).append(": ").append(about(g, all, own));
        }
        // a chat with a team has the team's tool at hand: a small model didn't load "advanced" for it, and gave its
        // hand-off to "ask" instead (the user's question card), so no member ever started
        boolean team = ses.team != null;
        for (int i = 0; i < all.length(); i++) {
            JSONObject t = all.getJSONObject(i);
            String n = t.optString("name");
            if (!isCore(t, screen) && !loaded.contains(group(n, own)) && !(team && "team".equals(n))) continue;
            if ("read_screen".equals(n) || "screenshot".equals(n)) { // it reads its own screen, never the user's
                t = new JSONObject(t.toString());
                JSONObject props = t.getJSONObject("inputSchema").optJSONObject("properties");
                if (props != null) props.remove("screen");
            }
            if (team && "team".equals(n)) { // the full description is about splitting work: a small leader named nobody
                t = new JSONObject(t.toString());
                t.put("description", "Hand a task or a question to members of this chat's team, which you lead, and get "
                        + "their answers: to (their names) and message. Members named in one call work at the same "
                        + "time. This is how you ask or tell a member anything.");
                JSONObject props = t.getJSONObject("inputSchema").optJSONObject("properties");
                if (props != null) {
                    props.remove("workspace");
                    props.remove("wait");
                    props.put("to", new JSONObject().put("type", "array").put("items", new JSONObject().put("type", "string"))
                            .put("description", "The members' names"));
                }
            }
            out.put(t);
        }
        if (groups.length() > 0) {
            out.put(Tools.tool(MORE, "Load more phone tools when the task needs something the tools you have don't "
                            + "do. They are ready from your next step (a group you loaded already is in your tools). Groups: " + groups + ".",
                    new JSONObject().put("group", Tools.strProp("The group's name")), "group"));
        }
        return out;
    }

    /** more_tools: adds the group to the chat's tools. all: every tool there is (Tools.list). */
    static String more(Context c, JSONObject a, JSONArray all) {
        Sessions.Session ses = caller(c);
        if (ses == null) return "Every tool is already there in this chat.";
        String want = a.optString("group").trim().toLowerCase(java.util.Locale.ROOT);
        final boolean screen = Edition.screenReady(), own = own();
        final String[][] known = groups(own);
        String[] g = null;
        for (String[] x : known) if (x[0].equals(want)) g = x;
        // small models copy more of the description ("quick: set an alarm…"): the group named first
        if (g == null) for (String w : want.split("[^a-z]+")) {
            for (String[] x : known) if (g == null && x[0].equals(w)) g = x;
            if (g != null || !w.isEmpty()) break;
        }
        if (g == null) {
            StringBuilder names = new StringBuilder();
            for (String[] x : known) names.append(names.length() > 0 ? ", " : "").append(x[0]);
            return "No group \"" + want + "\". The groups: " + names + ".";
        }
        if ("browser".equals(g[0]) && !Browser.available(c)) {
            return "The background browser is off in Buddy's Settings, so there are no browser tools. " + (screen
                    ? "Open web pages in the phone's browser with phone_open_app instead."
                    : "Give the user the page's address to open themselves.");
        }
        if ("browser".equals(g[0]) && !screen && Tools.othersRun()) {
            return "The background browser isn't available in a notification rule's run.";
        }
        // the group's tools that are on for this chat (Settings, or its Chat options → Tools); "advanced" is every
        // tool in no other group
        StringBuilder names = new StringBuilder();
        java.util.List<String> members = new java.util.ArrayList<>();
        if (!"advanced".equals(g[0])) {
            for (int i = own ? 2 : 1; i < g.length; i += own ? 1 : 2) members.add(g[i]);
        } else {
            for (String[] sg : ToolSwitch.GROUPS) {
                for (int i = 1; i < sg.length; i++) if (group(sg[i], own).equals(g[0])) members.add(sg[i]);
            }
        }
        java.util.Map<String, JSONObject> schemas = new java.util.HashMap<>();
        for (int i = 0; i < all.length(); i++) schemas.put(all.optJSONObject(i).optString("name"), all.optJSONObject(i));
        boolean more = false; // (has it a tool that isn't always there?)
        for (String t : members) {
            JSONObject schema = schemas.get(t);
            if (schema == null || !ToolSwitch.offered(c, schema, ses)) continue; // (null: not in this app)
            if ("advanced".equals(g[0]) && isCore(schema, screen)) continue;
            more |= !isCore(schema, screen);
            if ("browser".equals(g[0]) || !t.startsWith("browser_")) {
                names.append(names.length() > 0 ? ", " : "").append("phone_").append(t);
            }
        }
        if (names.length() == 0) {
            return "The user turned the " + g[0] + " tools off (Buddy's Settings → Tools and connections → Tools, or "
                    + "this chat's Chat options → Tools).";
        }
        if (!own && !more) return "You have the " + g[0] + " tools already: " + names + ".";
        boolean added = ses.liteGroups.add(g[0]);
        if (added) { // saved where the chat is (the main thread owns its messages)
            final ChatHub hub = ChatHub.get(c);
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> hub.sessions.save(ses));
            CHANGED.set(true); // (only then: an already loaded group answers at once)
        }
        return (added ? "Loaded the " : "Already loaded: the ") + g[0] + " tools: " + names
                + (added ? ". They are ready from your next step." : ".");
    }
}
