package app.buddy.assistant;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Settings → Tools and connections → Tools: each phone tool on or off, the user's choice (ToolsActivity). A tool that is off
 * is in no agent's tool list, and a call to it anyway (an agent that listed its tools earlier) is refused.
 */
final class ToolSwitch {
    /** Always on: the approval cards. Without them an agent couldn't ask the user before a risky step. */
    static final Set<String> LOCKED = new HashSet<>(Arrays.asList("confirm", "ask"));

    /** Off until the user turns them on. */
    private static final Set<String> DEFAULT_OFF = new HashSet<>(Arrays.asList("call_log", "sms_list"));

    // These can drive Android directly or use the installer. A browser tab belongs to Buddy, and notification
    // replies go through Android's notification API without touching the screen. The tools that open another
    // app's screen (the camera, the clock, the share sheet) work without it too: the user's tap opens it (Foreground).
    private static final Set<String> NEEDS_SCREEN = new HashSet<>(Arrays.asList(
            "phone_shell", "install_apk", "update_buddy", "wait_for_install", "return_to_background"));

    static boolean needsScreen(String tool) {
        return Tools.SCREEN.contains(tool) || NEEDS_SCREEN.contains(tool);
    }

    /**
     * What an agent is told when it calls a tool that needs the screen while it can't have it: the screen layer's own
     * reason, else the full Buddy's (phone control is off, or its service isn't running), else, in an app without
     * phone control, what it is told for a tool that is off.
     */
    static String screenOff(Context c, String tool) {
        BuddyCore core = BuddyCore.get();
        ScreenLayer layer = core == null ? null : core.screen();
        String why = layer == null ? null : layer.unavailable(c);
        if (why != null) return why;
        FullFeatures full = Edition.full();
        return full != null ? full.screenOff(c) : refusal(tool);
    }

    /**
     * {group, its tools}, as the screen shows them; every tool the app has is in one, but return_to_background: only
     * sessions outside Buddy get it, while they work in the background, so it has no switch. Outside the full Buddy the
     * tools that use the phone's screen, its installer or the background helper don't exist, so its lists leave them
     * out, and wait, which needs no screen, is with the quick actions.
     */
    static final String[][] GROUPS = Edition.FULL ? new String[][]{
            {"screen", "read_screen", "screenshot", "tap", "long_press", "type_text", "scroll", "swipe", "press",
                    "find", "collect", "do_steps", "routine", "wait", "wait_for", "point_out"},
            {"apps", "open_app", "list_apps", "open_url", "share", "save_to_downloads", "install_apk",
                    "wait_for_install", "update_buddy"},
            {"info", "device_status", "notifications", "reply_notification", "location", "calendar_events",
                    "add_calendar_event", "media", "clipboard_read", "clipboard_write", "call_log", "sms_list"},
            {"quick", "set_alarm", "set_timer", "take_photo", "notify", "rename_chat"},
            {"talk", "confirm", "ask"},
            {"browser", "browser_open", "browser_read", "browser_click", "browser_type", "browser_scroll",
                    "browser_back", "browser_screenshot", "browser_tabs"},
            {"schedule", "schedule_message", "list_scheduled", "cancel_scheduled", "add_notification_rule"},
            {"advanced", "team", "team_change", "team_start", "phone_shell", "run_on_computer"},
    } : new String[][]{
            {"apps", "list_apps", "share", "save_to_downloads"},
            {"info", "device_status", "notifications", "reply_notification", "location", "calendar_events",
                    "add_calendar_event", "media", "clipboard_read", "clipboard_write"},
            {"quick", "set_alarm", "set_timer", "take_photo", "notify", "rename_chat", "wait"},
            {"talk", "confirm", "ask"},
            {"browser", "browser_open", "browser_read", "browser_click", "browser_type", "browser_scroll",
                    "browser_back", "browser_screenshot", "browser_tabs"},
            {"schedule", "schedule_message", "list_scheduled", "cancel_scheduled", "add_notification_rule"},
            {"advanced", "team", "team_change", "team_start", "run_on_computer"},
    };

    private ToolSwitch() {
    }

    /** The group of the tools another app lends this one (Tools.lent), which has that app's name and theirs. */
    static final String LENT = "lent";

    /** GROUPS, and that one last while there is such an app. lent: its tools. */
    static String[][] groups(java.util.List<JSONObject> lent) {
        if (lent.isEmpty()) return GROUPS;
        String[][] all = Arrays.copyOf(GROUPS, GROUPS.length + 1);
        String[] last = all[GROUPS.length] = new String[lent.size() + 1];
        last[0] = LENT;
        for (int i = 0; i < lent.size(); i++) last[i + 1] = lent.get(i).optString("name");
        return all;
    }

    /** What a tool's schema says it is called ("label"), or does ("info"), in the user's language; "" when it says nothing. */
    static String said(java.util.List<JSONObject> lent, String tool, String what) {
        for (JSONObject t : lent) if (tool.equals(t.optString("name"))) return ToolProvider.meta(t).optString(what);
        return "";
    }

    /** In Settings: what every chat follows unless it has its own choice. */
    static boolean on(Context c, String tool) {
        return LOCKED.contains(tool) || Prefs.toolOn(c, tool, !DEFAULT_OFF.contains(tool));
    }

    /** In this chat: its own choice (Chat options → Tools), else Settings; null (no chat) is Settings. */
    static boolean on(Context c, String tool, Sessions.Session chat) {
        if (LOCKED.contains(tool)) return true;
        // a sub-agent goes by its chat's choices as they are now (changed while it works too)
        if (chat != null && !chat.parent.isEmpty()) {
            Sessions.Session p = ChatHub.get(c).sessions.find(chat.parent);
            if (p != null) chat = p;
        }
        Boolean own = chat == null ? null : chat.tools.get(tool);
        return own != null ? own : on(c, tool);
    }

    /**
     * On, and usable on this phone now: what an agent is offered. The schema is Tools.list's: a tool read through
     * background mode's helper isn't offered while background mode isn't set up (its switch stays).
     */
    static boolean offered(Context c, JSONObject schema, Sessions.Session chat) {
        String tool = schema.optString("name");
        return on(c, tool, chat) && (!needsScreen(tool) || BuddyCore.get().screen() != null)
                && (!ToolProvider.meta(schema).optBoolean("needsHelper") || Hidden.setUp(c));
    }

    /** For the agent calling now: its chat's choice, or Settings for a session outside Buddy. */
    static boolean onForCaller(Context c, String tool) {
        return on(c, tool, caller(c));
    }

    static Sessions.Session caller(Context c) {
        String id = McpServer.CALLER_CHAT.get();
        return id == null ? null : ChatHub.get(c).sessions.find(id);
    }

    static void set(Context c, String tool, boolean on) {
        if (!LOCKED.contains(tool)) Prefs.setToolOn(c, tool, on);
    }

    /** The tools that are on, of these. */
    static JSONArray filter(Context c, JSONArray tools) {
        Sessions.Session chat = caller(c);
        JSONArray out = new JSONArray();
        for (int i = 0; i < tools.length(); i++) {
            JSONObject t = tools.optJSONObject(i);
            if (t != null && offered(c, t, chat)) out.put(t);
        }
        return out;
    }

    /** What an agent is told when it calls a tool that is off. In Buddy MCP it can be off there or in Buddy Code. */
    static String refusal(String tool) {
        if (Edition.MCP) return "The user turned the " + tool + " tool off " + (on(BuddyApp.context(), tool)
                ? "(Buddy Code's Settings → Tools and connections → Tools, or this chat's Chat options → Tools)."
                : "(Buddy MCP → Tools).") + " Do the task without it if you can; otherwise tell them it needs that tool.";
        return "The user turned the " + tool + " tool off (Buddy's Settings → Tools and connections → Tools, or this chat's "
                + "Chat options → Tools). Do the task without it if you can; otherwise tell them it needs that tool.";
    }
}
