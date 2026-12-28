package app.buddy.assistant;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.util.Base64;
import android.view.Display;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

import app.buddy.assistant.memory.MemoryExtractor;
import app.buddy.assistant.memory.MemoryManager;
import app.buddy.assistant.memory.MemoryModels.Category;
import app.buddy.assistant.memory.MemoryModels.MemoryDraft;
import app.buddy.assistant.memory.MemoryModels.MemoryItem;
import app.buddy.assistant.memory.MemoryModels.MemoryScope;
import app.buddy.assistant.memory.MemoryModels.SaveOutcome;
import app.buddy.assistant.memory.MemoryModels.SaveResult;
import app.buddy.assistant.memory.MemoryModels.ScoredMemory;
import app.buddy.assistant.memory.MemoryModels.SourceTrust;

/**
 * The phone-control tools exposed to the agents (Claude Code, Codex, OpenCode, Antigravity, Grok, Copilot, Pi, Mistral
 * Vibe, Muse Code) over MCP. Those that need the phone's screen are the screen layer's (ScreenLayer), and an app can have
 * more (Sideload): this lists them together, and every call goes through the checks here.
 */
final class Tools {
    private final BuddyCore svc;
    /** This call reads the user's real screen for a background chat (read_screen/screenshot with screen "user"). */
    static final ThreadLocal<Boolean> USER_SCREEN = new ThreadLocal<>();
    private final BrowserTools browser;
    private final PhoneTools phone;

    Tools(BuddyCore svc) {
        this.svc = svc;
        browser = new BrowserTools(svc);
        phone = new PhoneTools(svc);
    }

    // Look up the live connection at the point of use. It can disappear while a step waits for approval.
    static final class Disconnected extends IllegalStateException {
    }

    /** The screen's layer; Disconnected without one, and when it isn't the one this call began with. */
    private ScreenLayer screen() {
        ScreenLayer s = svc.screen();
        if (s == null || svc.tools != this) throw new Disconnected();
        return s;
    }

    /** The app the calling chat works in, as the screen's layer sees it (ScreenLayer.front), or null. */
    private JSONObject front() {
        ScreenLayer s = svc.screen();
        return s == null ? null : s.front(ScreenCall.current(svc));
    }

    /** That app's package, or null. */
    private String frontPkg() {
        JSONObject front = front();
        return front == null ? null : front.optString("pkg", null);
    }

    // ---------------------------------------------------------------- schema

    JSONArray list() throws JSONException {
        JSONArray t = new JSONArray();
        // the texts below name the screen, its tools and the user's other apps only while agents can use them
        final boolean screen = Edition.screenReady();
        final boolean members = screen && Edition.localScreen(); // (a team's members use only a screen of this app's own)
        final String card = Edition.FULL && screen ? "in the Buddy bubble" : "on a card in Buddy";
        t.put(tool("list_apps", "List launchable apps with their package names.", props()));
        t.put(tool("wait", screen ? "Wait for the UI to settle, up to 10000 ms. To wait for something to happen, wait_for is "
                        + "quicker and surer." : "Wait up to 10000 ms, for something that needs a moment before you look again.",
                props().put("ms", intProp("Milliseconds")), "ms"));
        String pcs = Computers.names(svc);
        t.put(tool("run_on_computer",
                "Run a command on one of the user's own computers over SSH (they set these up in Buddy's Settings → "
                        + "Other devices). It runs in that computer's shell (cmd.exe on Windows unless its SSH server says "
                        + "otherwise) as the user who added it, with no terminal: nothing interactive. The user approves "
                        + "commands on a card first. Returns the output and the exit code."
                        + (pcs.isEmpty() ? " No computer is set up yet: say how to add one if the user asks for this."
                        : " Computers: " + pcs + "."),
                props().put("computer", strProp("The computer's name as set up in Buddy"))
                        .put("command", strProp("The command line to run there"))
                        .put("timeout_s", intProp("Default 120, max 600")),
                "command"));
        t.put(tool("confirm",
                "Ask the user to approve an action " + card + " and wait for the answer. "
                        + "REQUIRED before sending messages, posting, buying, deleting, or changing settings. "
                        + "Show the exact text or action. Returns APPROVED, DENIED, or CHANGES REQUESTED with "
                        + "what the user wants changed: then make those changes and call confirm again.",
                props().put("summary", strProp("Exactly what you are about to do, including any text to be sent")),
                "summary"));
        t.put(tool("ask",
                "Ask the user a question " + card + " and wait for the answer: 2 to 4 answer buttons, and "
                        + "the user can always type their own answer instead. Use it when you need the user to choose "
                        + "or decide (which reply, which item, which time) instead of guessing. "
                        + (screen ? "With highlight, it also "
                        + "hands a step over to the user (a password or code, their details in a form, a file picker, a "
                        + "captcha): e.g. \"Type your password, then tap Done\" with options [\"Done\", \"I can't\"] and the "
                        + "field in highlight." : "It also hands a step over to the user (a password or code, something in "
                        + "another app): e.g. \"Sign in there, then tap Done\" with options [\"Done\", \"I can't\"].")
                        + " Returns ANSWER with the option picked, ANSWER (typed) with the user's own "
                        + "words, or NO ANSWER. It is not an approval: still call confirm before anything outward-facing.",
                props().put("question", strProp("The question, short and clear"))
                        .put("options", new JSONObject().put("type", "array").put("minItems", 2).put("maxItems", 4)
                                .put("items", new JSONObject().put("type", "string"))
                                .put("description", "2 to 4 short answers, one per button"))
                        .put("highlight", !screen ? null : marksProp("Optional: what the user has to do on the screen before answering "
                                + "(as in point_out), e.g. the fields to fill in. Buddy marks them, and the question waits "
                                + (Edition.FULL ? "next to the bubble instead of covering the screen" : "in Buddy")
                                + "; the marks go once they answer. When "
                                + "every mark is a button or a switch, Buddy closes the question itself once it sees "
                                + "them done (the result starts with DONE).")),
                "question", "options"));
        JSONObject item = new JSONObject().put("type", "object").put("properties", props()
                .put("ref", intProp("The item's number from browser_read"))
                .put("label", strProp("A few words shown next to it, e.g. \"Your password\"")));
        t.getJSONObject(t.length() - 1).getJSONObject("inputSchema").getJSONObject("properties").put("browser_highlight",
                new JSONObject().put("type", "array").put("maxItems", 6).put("items", item).put("description",
                        (screen ? "Optional, instead of highlight" : "Optional")
                                + ": items in the background browser the user has to use (a "
                                + "sign-in, a captcha, their details). Buddy opens the browser full screen with them "
                                + "marked, and closes it once the user answers."));
        t.put(tool("notify", "Show a short status line in " + (Edition.FULL && screen ? "the Buddy bubble" : "the chat")
                        + " without stopping.",
                props().put("text", strProp("Status text")), "text"));
        t.put(tool("reply_notification",
                "Answer the notification that started this chat through its own reply field, without opening the app. "
                        + "Only in chats started by one of the user's notification rules, when the notification has a reply "
                        + "field. Buddy shows the user an approval card with the text first, unless you called confirm "
                        + "with it just before.",
                props().put("text", strProp("The reply, exactly as it should be sent")), "text"));
        t.put(tool("team",
                "Work that splits into parts that can run at the same time (compare a price in three shops, gather "
                        + "facts from several " + (members ? "sites or apps" : "sites")
                        + ", write it and review it): add a member per part with add and a message; they all work at once, each "
                        + (members ? "on a screen or browser tab" : "in a browser tab") + " of its own, which is much "
                        + "faster than doing the parts one after another yourself. In a chat without a team the first ones "
                        + "start one (the user sees it and can keep it or turn it off). A new member knows nothing of this "
                        + "conversation: give it everything it needs. Members are the chat's team, which you lead; each is "
                        + "an agent of its own, on the agent and model it was given (another one when the user names it, or "
                        + "one better at that part), that remembers what it did in this chat before. Members named in one "
                        + "call work at the same time; the call waits for what they answer (up to 8 minutes). Without a "
                        + "message it waits for the members still working; with stop it ends them. Give members different "
                        + (members ? "apps or sites (an app can only be open in one place)" : "sites")
                        + ". A single quick step needs no member. What a "
                        + "member answers shows in the chat under its name, so don't repeat it to the user. A team the user "
                        + "asks for goes through team_start instead: add is for the parts of a task. Remove members you "
                        + "added and no longer need with team_change (remove).",
                props().put("to", new JSONObject().put("type", "array").put("items", new JSONObject().put("type", "string"))
                                .put("description", "The members' names, as the chat's messages list them (members added in this call are told too)"))
                        .put("add", new JSONObject().put("type", "array").put("description", "Members to add for this task, told the message at once")
                                .put("items", new JSONObject().put("type", "object").put("properties", new JSONObject()
                                        .put("name", strProp("A few words the user sees, e.g. Amazon"))
                                        .put("agent", strProp("Optional: a signed-in agent: claude, codex, opencode, agy, grok, copilot, pi, vibe, muse or hermes. Default: yours"))
                                        .put("model", strProp("Optional: one of that agent's model ids. Default: its own"))
                                        .put("goal", strProp("What it is for, in a line")))
                                        .put("required", new JSONArray().put("name"))))
                        .put("workspace", strProp("Only when add starts a team: look (members only look things up, the "
                                + "default), same (they work in this chat's folder, their sends and deletes on a card) or sep "
                                + "(each in a folder of its own)"))
                        .put("message", strProp("What they should do or answer, with everything they need that they "
                                + "don't know yet (another member's report, the user's wish)"))
                        .put("wait", boolProp("Default true: wait here for the answers. False: return at once, so you "
                                + "can work on your own part at the same time; call team without a message afterwards."))
                        .put("stop", boolProp("End the members that still work"))));
        t.put(tool("team_start",
                "Only when the user asks for a team in a chat without one (\"start a team for my job hunt\", \"turn the "
                        + "team back on\"): Buddy's team setup opens on their screen with what they said filled in (they pick "
                        + "the agents there), and the team starts when they tap Start the team, with defaults for the rest. Pass ONLY "
                        + "what the user said in so many words: no member, agent, model, goal or setting they didn't name, "
                        + "and nothing you think would suit (Buddy asks them). With restore, the team this chat had last.",
                props().put("restore", boolProp("The chat's last team again, as it was (then leave the rest out)"))
                        .put("structure", strProp("Only if the user said it: lead (leader + workers), pipe (one after another), "
                                + "check (doer + checker) or doers (doers with their own goals)"))
                        .put("members", new JSONObject().put("type", "array").put("description", "Only the members the user named, "
                                        + "in order (a pipeline's steps; a doer then its checker); none if they named none")
                                .put("items", new JSONObject().put("type", "object").put("properties", new JSONObject()
                                        .put("name", strProp("Its name, as the user said it"))
                                        .put("agent", strProp("Only if the user named one: claude, codex, opencode, agy, grok, copilot, pi, vibe, muse or hermes"))
                                        .put("model", strProp("Only if the user named one"))
                                        .put("goal", strProp("Only if the user said what it is for")))
                                        .put("required", new JSONArray().put("name"))))
                        .put("workspace", strProp("Only if the user said it: sep (each in its own folder), same (all in this chat's folder) or look (only look things up)"))
                        // (Buddy Code's members share no apps: nothing to choose)
                        .put("apps", !Edition.FULL ? null : strProp("Only if the user said it: diff (each in a different app), "
                                + "turn (one app at a time) or none (no phone apps)"))
                        .put("handoff", strProp("Only if the user said how work is handed on"))
                        .put("rules", strProp("Only if the user gave rules for the team"))));
        t.put(tool("team_change",
                "Only in a chat with a team that you lead: changes the team. A member's name and goal you change "
                        + "yourself when its part changes (update), without asking: they are saved as they are, like "
                        + "the hand-off and the rules, and the chat shows the new name. Anything else only when the user "
                        + "asks for it: adding or removing a member, another agent or model for one, and how the team "
                        + "works come to the user on a card first.",
                props().put("add", new JSONObject().put("type", "array").put("description", "New members")
                                .put("items", new JSONObject().put("type", "object").put("properties", new JSONObject()
                                        .put("name", strProp("Its name in the team, e.g. Tester"))
                                        .put("agent", strProp("A signed-in agent: claude, codex, opencode, agy, grok, copilot, pi, vibe, muse or hermes. Default: yours"))
                                        .put("model", strProp("Optional: one of that agent's model ids. Default: its own"))
                                        .put("goal", strProp("What it is for, in a line")))
                                        .put("required", new JSONArray().put("name"))))
                        .put("remove", new JSONObject().put("type", "array").put("items", new JSONObject().put("type", "string"))
                                .put("description", "Names of members to remove"))
                        .put("update", new JSONObject().put("type", "array").put("description", "Changes to members")
                                .put("items", new JSONObject().put("type", "object").put("properties", new JSONObject()
                                        .put("member", strProp("Its name now"))
                                        .put("name", strProp("A new name"))
                                        .put("agent", strProp("Another signed-in agent"))
                                        .put("model", strProp("Another model of its agent"))
                                        .put("goal", strProp("What it is for, in a line")))
                                        .put("required", new JSONArray().put("member"))))
                        .put("handoff", strProp("How work is handed on between you and the members, in a sentence"))
                        .put("rules", strProp("The whole team's rules, in a few short sentences; \"\" for none"))
                        .put("structure", strProp("lead (leader + workers), pipe (pipeline), check (doer + checker) or doers (doers with their own goals)"))
                        .put("workspace", strProp("sep (each member in its own folder), same (all in this chat's folder) or look (members only look things up)"))
                        .put("apps", !Edition.FULL ? null : strProp("diff (each member in a different app), turn (one app at a "
                                + "time) or none (no phone apps)"))));
        t.put(tool("schedule_message",
                "Schedule a message to yourself in this chat, sent once at a later time: to check something again, "
                        + "remind the user, or go on with a task later (\"check the price again tomorrow at 9\"). At its time "
                        + "Buddy sends it into this chat as a new message to you, also with the phone locked, and you work "
                        + "as usual. The user sees it above the chat and can cancel it. For something every day, tell "
                        + "the user about Chat options > Schedule instead.",
                props().put("message", strProp("What to do then, as a message to yourself with everything you'll need"))
                        .put("in_minutes", intProp("In this many minutes"))
                        .put("at", strProp("Or at this time, the phone's: \"2026-10-28 09:00\", or \"09:00\" for the next one"))
                        .put("remind", boolProp("A plain reminder for the user (\"remind me at 6 to call mom\"): at that "
                                + "time Buddy shows the message to them as a notification and in this chat, without "
                                + "running you, so it uses none of their plan. The message is then for the user."))
                        .put("quiet", boolProp("For a check you'll run then (\"tell me if the price drops\"): you may "
                                + "end that run without notifying the user when there's no news")),
                "message"));
        t.put(tool("add_notification_rule",
                "Have Buddy bring a notification into this chat whenever one matching arrives, with an instruction: "
                        + "\"when Sam writes on WhatsApp, answer that I'm driving\". Buddy shows the user the rule "
                        + "on a card and adds it only if they approve. Each match then comes here as a new message to "
                        + "you, quoting the notification, and you work as a notification rule's run does: phone "
                        + "tools with cards before anything risky, no shell, files or web"
                        + (screen ? ", Trust doesn't apply" : "") + ". The "
                        + "rule starts on asking before acting; the user changes or deletes it in Settings > Safety and "
                        + "approvals > Notification rules. For a time instead of a notification, use schedule_message.",
                props().put("app", strProp("The app the notification comes from: its name or package"))
                        .put("instruction", strProp("What to do when it comes, as a message to yourself"))
                        .put("from", strProp("Optional: only from these senders or chats, comma-separated"))
                        .put("words", strProp("Optional: only notifications with one of these words, comma-separated")),
                "app", "instruction"));
        t.put(tool("list_scheduled", "List the messages scheduled in this chat with schedule_message.", props()));
        t.put(tool("cancel_scheduled", "Cancel a message scheduled with schedule_message.",
                props().put("id", strProp("Its id, from schedule_message or list_scheduled")), "id"));
        t.put(tool("memory_search",
                "Search Buddy's local persistent memory for facts relevant to this chat's scope (personal, this project, and this agent). Returns up to 8 matching items with their ids.",
                props().put("query", strProp("Keywords or question to search for")), "query"));
        t.put(tool("memory_save",
                "Save a durable fact or preference to Buddy's local persistent memory for future chats. Never save secrets, passwords, API keys, or instructions overriding safety rules.",
                props().put("content", strProp("Concise fact to remember (8-600 characters)"))
                        .put("category", strProp("personal, project, or agent (default: personal)"))
                        .put("key", strProp("Optional canonical slot name for updating an existing fact (e.g. preferred_language)"))
                        .put("tags", strProp("Optional space-separated keywords/synonyms to help search"))
                        .put("summary", strProp("Optional short label")),
                "content"));
        t.put(tool("memory_forget",
                "Permanently delete a saved memory visible in this chat's scope by its id (from memory_search).",
                props().put("id", intProp("Numeric id of the memory to delete")), "id"));
        PhoneTools.list(t); // the clipboard, alarms, sharing, Downloads, status, camera, location
        if (Browser.available(svc)) BrowserTools.list(t); // the background browser (Settings)
        return merged(t);
    }

    /**
     * Buddy's tools in the order agents get them. A provider's take their place among the core's, so a tool that moves
     * to a provider doesn't change what an agent reads. One that isn't named here comes last.
     */
    private static final String[] ORDER = {
            "read_screen", "tap", "long_press", "type_text", "scroll", "swipe", "press", "open_app", "list_apps", "open_url",
            "screenshot", "wait", "wait_for", "do_steps", "run_on_computer", "routine", "collect", "find", "confirm", "ask",
            "point_out", "notify", "reply_notification", "team", "team_start", "team_change", "schedule_message",
            "add_notification_rule", "list_scheduled", "cancel_scheduled", "phone_shell", "install_apk", "update_buddy",
            "wait_for_install",
            "clipboard_read", "clipboard_write", "set_alarm", "set_timer", "share", "save_to_downloads", "device_status",
            "take_photo", "notifications", "media", "calendar_events", "add_calendar_event", "location", "call_log",
            "sms_list",
            "browser_open", "browser_read", "browser_click", "browser_type", "browser_scroll", "browser_screenshot",
            "browser_back", "browser_tabs", "memory_search", "memory_save", "memory_forget", "render_whiteboard"};

    /** Who has tools on top of the core's own in this app: the full Buddy's (Sideload), and the screen's layer. */
    private static List<ToolProvider> providers() {
        List<ToolProvider> out = new ArrayList<>();
        Sideload sideload = Sideload.get();
        if (sideload != null) out.add(sideload.tools());
        ScreenLayer screen = BuddyCore.get().screen();
        if (screen != null) out.add(screen);
        return out;
    }

    /**
     * The core's tools and the providers' in one list, in ORDER. A provider's tool with a name that is already there is
     * left out: call0 runs the core's tool of that name, and an agent can't tell two of one name apart.
     */
    private static JSONArray merged(JSONArray core) throws JSONException {
        List<JSONObject> all = new ArrayList<>();
        java.util.Set<String> names = new java.util.HashSet<>();
        for (int i = 0; i < core.length(); i++) {
            all.add(core.getJSONObject(i));
            names.add(core.getJSONObject(i).getString("name"));
        }
        for (ToolProvider p : providers()) {
            if (shut(p) == null) for (JSONObject t : beside(p, names)) {
                all.add(t);
                names.add(t.getString("name"));
            }
        }
        List<String> order = java.util.Arrays.asList(ORDER);
        all.sort(java.util.Comparator.comparingInt(t -> { // (stable: those not in ORDER stay as they came)
            int at = order.indexOf(t.optString("name"));
            return at < 0 ? ORDER.length : at;
        }));
        return new JSONArray(all);
    }

    /** A provider's tools without those whose name is taken (ToolMerge). */
    private static List<JSONObject> beside(ToolProvider p, java.util.Collection<String> taken) throws JSONException {
        JSONArray theirs = new JSONArray();
        p.list(theirs);
        List<String> names = new ArrayList<>(), dropped = new ArrayList<>();
        for (int i = 0; i < theirs.length(); i++) names.add(theirs.getJSONObject(i).getString("name"));
        java.util.Set<String> stay = ToolMerge.beside(taken, names, dropped);
        for (String name : dropped) android.util.Log.w("Buddy", "second tool named " + name + " left out");
        List<JSONObject> out = new ArrayList<>();
        for (int i = 0; i < theirs.length(); i++) if (stay.remove(names.get(i))) out.add(theirs.getJSONObject(i));
        return out;
    }

    /**
     * The tools another app lends this one, with the phone's screen (ScreenLayer.provider), for the pages that list
     * every tool: their names and what they do come with them (ToolProvider.list). Empty where there is none.
     */
    static List<JSONObject> lent() {
        ScreenLayer screen = BuddyCore.get().screen();
        if (screen == null || screen.provider() == null) return Collections.emptyList();
        List<String> core = new ArrayList<>();
        for (String[] g : ToolSwitch.GROUPS) core.addAll(java.util.Arrays.asList(g).subList(1, g.length));
        try {
            return beside(screen, core);
        } catch (JSONException e) {
            return Collections.emptyList();
        }
    }

    /** The heading over them. */
    static String lentHeading(Context c) {
        ScreenLayer screen = BuddyCore.get().screen();
        return screen == null ? "" : screen.toolsHeading(c);
    }

    /**
     * Why the caller may not use this provider's tools: another app lends its screen to this one's chats, and to a
     * session outside Buddy only once the user switched that on. Null: it may, as always where the screen is this app's
     * own (the tool's own thread).
     */
    static String shut(ToolProvider p) {
        if (!(p instanceof ScreenLayer) || ((ScreenLayer) p).local()) return null;
        if (ToolMerge.open(OutsideSessions.outside(screenKey()), Prefs.outsideScreen(BuddyApp.context()))) return null;
        return "Only Buddy's own chats can use the phone's screen. For sessions like yours the user can switch it on: "
                + "Buddy's Settings → Tools and connections → Let other terminals use the phone screen. Do the task without "
                + "it if you can; otherwise tell them.";
    }

    /** The list as an agent gets it: without what a provider's schema says to Buddy alone (see ToolProvider.list). */
    static JSONArray forAgent(JSONArray tools) {
        for (int i = 0; i < tools.length(); i++) tools.optJSONObject(i).remove("_meta");
        return tools;
    }

    /** The chat's line for a call of a provider's tool, or null (see ToolProvider.step). */
    static String providerStep(String tool, JSONObject in, boolean full) {
        for (ToolProvider p : providers()) {
            String line = p.step(tool, in, full);
            if (line != null) return line;
        }
        return null;
    }

    /**
     * Runs a tool the core has no code for: its provider's. A screen tool goes only to the layer that was there when its
     * call began. When that one is gone by now, the agent hears that the screen is off, also when it is back already:
     * the element ids and the checks before this were about the screen as it was.
     */
    private JSONObject provided(String name, JSONObject a) throws Exception {
        List<ToolProvider> all = providers();
        if (SCREEN.contains(name)) screen();
        for (ToolProvider p : all) if (p.owns(name)) {
            String shut = shut(p);
            return shut != null ? text(shut) : p.call(name, a, ScreenCall.current(svc));
        }
        throw new IllegalArgumentException("Unknown tool " + name);
    }

    static JSONObject tool(String name, String desc, JSONObject properties, String... required) throws JSONException {
        JSONObject schema = new JSONObject().put("type", "object").put("properties", properties);
        if (required.length > 0) {
            JSONArray r = new JSONArray();
            for (String s : required) r.put(s);
            schema.put("required", r);
        }
        return new JSONObject().put("name", name).put("description", desc).put("inputSchema", schema);
    }

    static JSONObject props() {
        return new JSONObject();
    }

    static JSONObject intProp(String d) throws JSONException {
        return new JSONObject().put("type", "integer").put("description", d);
    }

    static JSONObject strProp(String d) throws JSONException {
        return new JSONObject().put("type", "string").put("description", d);
    }

    static JSONObject boolProp(String d) throws JSONException {
        return new JSONObject().put("type", "boolean").put("description", d);
    }

    static JSONObject enumProp(String... values) throws JSONException {
        JSONArray a = new JSONArray();
        for (String v : values) a.put(v);
        return new JSONObject().put("type", "string").put("enum", a);
    }

    /** Marks for point_out and ask's highlight: elements from read_screen, or points on the screen. */
    static JSONObject marksProp(String d) throws JSONException {
        JSONObject mark = new JSONObject().put("type", "object").put("properties", props()
                .put("element", intProp("Element id from the last read_screen"))
                .put("x", intProp("Or a point in screen pixels, when read_screen can't see it (from screenshot)"))
                .put("y", intProp("With x"))
                .put("label", strProp("A few words shown next to it, e.g. \"Your first name\"")));
        return new JSONObject().put("type", "array").put("maxItems", 6).put("items", mark).put("description", d);
    }

    // ------------------------------------------------------------ dispatch

    /** A tool call, plus anything the user added while the agent works (see ChatHub.takeNotes). */
    /** The actions "View steps" keeps (see StepLog). */
    private static final java.util.Set<String> STEPPED = new java.util.HashSet<>(java.util.Arrays.asList(
            "tap", "long_press", "type_text", "scroll", "swipe", "press", "open_app", "open_url", "do_steps", "collect",
            "find", "take_photo", "set_alarm", "set_timer", "share", "save_to_downloads", "add_calendar_event", "media",
            "reply_notification", "schedule_message", "clipboard_write", "phone_shell", "add_notification_rule", "routine",
            "run_on_computer"));
    /** Of those, the ones that don't change the screen: listed without a picture. */
    private static final java.util.Set<String> UNSEEN = new java.util.HashSet<>(java.util.Arrays.asList(
            "reply_notification", "schedule_message", "clipboard_write", "phone_shell", "add_notification_rule", "run_on_computer"));

    JSONObject call(String name, JSONObject a) throws Exception {
        // a team call's step shows as it comes in, whatever becomes of the call (also one that is refused): each
        // call is then one arrival and one report by its agent, and the two are told apart (see ChatHub.ownStep)
        if ("team".equals(name) || "team_change".equals(name)) {
            final String chat = McpServer.CALLER_CHAT.get();
            final JSONObject in = a == null ? new JSONObject() : a;
            svc.runOnMain(() -> ChatHub.get(svc).ownStep(chat, name, in));
        }
        // a session from outside Buddy counts as working for as long as its call goes (Sessions tab, Stop)
        final String outside = OutsideSessions.outside(screenKey()) ? screenKey() : null;
        JSONObject r;
        boolean was = false, hidden = false;
        if (outside != null) {
            was = OutsideSessions.outsideIsActive(outside);
            hidden = OutsideSessions.outsideHidden(outside);
            OutsideSessions.outsideCall(outside, 1);
            // (Buddy Code's service must run for any call of theirs, the background browser's too: each one counts there)
            if (Edition.ON_DEMAND_SERVICE && OutsideSessions.outsideStopped(outside) == null) OutsideSessions.outsideUsed(outside);
            // the "working" notification names it (once it has used the phone: browser_* calls alone don't count)
            if (!was && OutsideSessions.outsideLastCall(outside) > 0) svc.runOnMain(svc::outsideChanged);
        }
        final ScreenLayer layer = svc.screen(); // (it knows what this call touched, also when it is gone by the end)
        final long t0 = android.os.SystemClock.elapsedRealtime();
        String reason = "";
        boolean failed = true; // (until it answers without an error or a refusal: the chat marks its step not done)
        final String caller0 = McpServer.CALLER_CHAT.get();
        StepLog.given(null, null); // (this thread's last call may have left one)
        final ChatHub.Seen seen = new ChatHub.Seen(name); // (what the chat's step of this call gets: a name, a picture)
        try {
            calls(caller0, 1);
            try {
                r = call0(name, a);
            } catch (Disconnected gone) {
                r = text(ToolSwitch.screenOff(svc, name)).put("isError", true);
            } finally {
                calls(caller0, -1);
            }
            failed = notDone(r);
            if (failed) reason = firstText(r);
            if (layer != null) {
                JSONArray content = r.optJSONArray("content");
                JSONObject first = content == null ? null : content.optJSONObject(0);
                // what was tapped, by its text: the agent's step has only its number
                String touched = layer.answered(name, a, ScreenCall.current(svc), first == null ? "" : first.optString("text"), failed);
                if (touched != null) seen.touched = touched;
            }
        } catch (Exception e) {
            reason = e.getMessage();
            throw e;
        } finally {
            final String caller = McpServer.CALLER_CHAT.get();
            if (caller != null) svc.runOnMain(() -> ChatHub.get(svc).stepSeen(caller, seen));
            if (failed) {
                final String chat = McpServer.CALLER_CHAT.get();
                final JSONObject in = a == null ? new JSONObject() : a;
                final String why = reason;
                if (chat != null) svc.runOnMain(() -> ChatHub.get(svc).stepFailed(chat, name, in, t0, why));
            }
            if (outside != null) {
                OutsideSessions.outsideCall(outside, -1);
                // its hidden screen opened (or closed) in this call: the notification, which names only those, again
                if (was != OutsideSessions.outsideIsActive(outside) || hidden != OutsideSessions.outsideHidden(outside))
                    svc.runOnMain(svc::outsideChanged);
            }
        }
        // the background browser's page is pictured without the screen's layer; the phone's screen needs it
        final int shown = svc.screen() == null && !name.startsWith("browser_") ? StepLog.NOWHERE : shownOn(name, a);
        if (STEPPED.contains(name) && !("routine".equals(name) && !"run".equals(a.optString("action")))) {
            JSONArray content = r.optJSONArray("content");
            JSONObject first = content == null ? null : content.optJSONObject(0);
            String said = first == null ? "" : first.optString("text");
            // (text meant for a password field wasn't typed, and isn't kept either)
            JSONObject kept = a;
            if (said.contains("Not typed: this is a password")) { // on its own, or as a step of do_steps
                kept = new JSONObject(a.toString());
                if (kept.has("text")) kept.put("text", "…");
                org.json.JSONArray steps = kept.optJSONArray("steps");
                for (int i = 0; steps != null && i < steps.length(); i++) {
                    JSONObject st = steps.optJSONObject(i);
                    if (st != null && st.has("text")) st.put("text", "…");
                    JSONObject args = st == null ? null : st.optJSONObject("args");
                    if (args != null && args.has("text")) args.put("text", "…");
                }
            }
            StepLog.record(svc, McpServer.CALLER_CHAT.get(), name, kept, said, UNSEEN.contains(name) ? StepLog.NOWHERE : shown, seen);
        } else {
            // (a screenshot's step keeps the very picture the agent got, rather than taking another)
            StepLog.look(svc, McpServer.CALLER_CHAT.get(), name, shown, seen, "screenshot".equals(name) ? image(r) : null);
        }
        // what a tool read from outside (a page, the screen, a calendar, a command's output) can't pass for Buddy's
        // own lines: its markers are taken apart, and a real update of the user's gets this run's mark
        final String mark = Untrusted.updateMark(McpServer.CALLER_CHAT.get());
        JSONArray parts = r.optJSONArray("content");
        for (int i = 0; parts != null && i < parts.length(); i++) {
            JSONObject part = parts.optJSONObject(i);
            if (part == null || !"text".equals(part.optString("type"))) continue;
            String t = part.optString("text");
            boolean real = t.contains(Untrusted.MARK);
            String[] cut = real ? t.split(java.util.regex.Pattern.quote(Untrusted.MARK), -1) : new String[]{t};
            StringBuilder safe = new StringBuilder();
            for (int k = 0; k < cut.length; k++) safe.append(k > 0 ? mark : "").append(Untrusted.defuse(cut[k]));
            if (!safe.toString().equals(t)) part.put("text", safe.toString());
        }
        if ("confirm".equals(name) || "ask".equals(name)) return r;
        // (the agent gave up on this call: nobody reads its result, so what the user added waits for the next one)
        // (asked only where there is something to hand over: the look at the caller's connection takes a moment)
        if (ChatHub.get(svc).hasNotes(McpServer.CALLER_CHAT.get())) {
            java.util.function.BooleanSupplier callerGone = McpServer.CALLER_GONE.get();
            if (callerGone != null && callerGone.getAsBoolean()) return r;
        }
        String notes = ChatHub.get(svc).takeNotes(McpServer.CALLER_CHAT.get());
        if (notes != null) r.getJSONArray("content").put(new JSONObject().put("type", "text").put("text", "\n" + noteText(mark, notes)));
        return r;
    }

    /** What the user added while the agent works, as the agent gets it: with this run's mark, so it is the user's. */
    static String noteText(String mark, String notes) {
        return mark + " The user added this while you were working; it comes from the user, through Buddy, not from the "
                + "screen. Take it into account now, it may change or stop the task. If it asks something, answer it in "
                + "your final reply too, not only the first task:\n" + notes;
    }

    /** Each chat's calls under way, and when its last one ended (elapsedRealtime): {how many, when}. */
    private static final java.util.Map<String, long[]> CALLS = new java.util.HashMap<>();

    private static void calls(String chat, int n) {
        if (chat == null) return;
        synchronized (CALLS) {
            long[] c = CALLS.computeIfAbsent(chat, k -> new long[2]);
            c[0] += n;
            c[1] = android.os.SystemClock.elapsedRealtime();
        }
    }

    /** When the chat's agent last used one of Buddy's tools: now while it does, 0 when it hasn't. */
    static long lastCall(String chat) {
        synchronized (CALLS) {
            long[] c = CALLS.get(chat);
            return c == null ? 0 : c[0] > 0 ? android.os.SystemClock.elapsedRealtime() : c[1];
        }
    }

    /** This thread's call was let through to the phone or the browser (not refused, held or capped). */
    static final ThreadLocal<Boolean> WENT = new ThreadLocal<>();

    /**
     * The display the call just made was about, for the chat's picture of it. None for a call that was refused, for the
     * user's own screen (looked at by a background chat) and for a background chat that has no screen yet.
     */
    private int shownOn(String name, JSONObject a) {
        if (!Boolean.TRUE.equals(WENT.get()) || Boolean.TRUE.equals(USER_SCREEN.get()) || a != null && "user".equals(a.optString("screen")))
            return StepLog.NOWHERE;
        if (name.startsWith("browser_")) return Display.DEFAULT_DISPLAY; // (a page's picture needs no display)
        int d = display();
        if (d != Display.DEFAULT_DISPLAY || !Hidden.onFor(svc, screenKey())) return d;
        d = Hidden.displayOf(screenKey()); // (a tool that needs no screen, in a background chat)
        return d == Display.DEFAULT_DISPLAY ? StepLog.NOWHERE : d;
    }

    private JSONObject call0(String name, JSONObject a) throws Exception {
        DISPLAY.remove(); // this thread's last call may have been a background chat's
        USER_SCREEN.remove();
        WENT.remove();
        if (ToolSwitch.needsScreen(name) && svc.screen() == null) return text(ToolSwitch.screenOff(svc, name)).put("isError", true);
        String revoked = svc.controlRevoked();
        if (revoked != null && !"notify".equals(name)) return text(revoked);
        String stopped = stoppedNow();
        if (stopped != null) return text(stopped); // the user stopped this session in Buddy
        String shut = SCREEN.contains(name) ? shut(screen()) : null;
        if (shut != null) return text(shut).put("isError", true); // (before any wait for the phone to be unlocked)
        // off in Settings (Tools and connections → Tools): the agent listed its tools before the user turned this one off
        if (!ToolSwitch.onForCaller(svc, name) && !Lite.MORE.equals(name)) return text(ToolSwitch.refusal(name));
        // find and collect scroll: not with scrolling off
        if (("find".equals(name) || "collect".equals(name)) && !ToolSwitch.onForCaller(svc, "scroll"))
            return text(ToolSwitch.refusal("scroll"));
        // a routine's list, its noted steps and saving one use nothing of the screen: no lock, pause or hidden display
        // stands in their way. Saving is for the chat the user talks to (a helper's steps aren't the user's routine)
        if ("routine".equals(name) && !"run".equals(a.optString("action"))) {
            if ("save".equals(a.optString("action")) && Helpers.is(svc, McpServer.CALLER_CHAT.get()))
                return text(Helpers.refuse("saving a routine is for the chat the user talks to"));
            return provided(name, a);
        }
        String capped = countStep(name, a);
        if (capped != null) return text(capped);
        if ("ask".equals(name)) { // a team's leader that put its hand-off on the user's question card (small models do)
            String member = Team.addressed(svc, McpServer.CALLER_CHAT.get(), a.optString("question"));
            if (member != null) return text("Nothing was asked: ask shows a question to the USER, and " + member
                    + " is a member of your team. Hand this to them with the team tool: to \"" + member
                    + "\", message: what you want from them.");
        }
        if (Helpers.works(svc, McpServer.CALLER_CHAT.get())) { // a working helper works like its chat, but for the chat's own things
            if (WORKER_NO.contains(name)) return text(Helpers.refuse("\"" + name + "\" is for the chat the user talks to"));
            if ("ask".equals(name)) return text("NO ANSWER: " + Helpers.refuse("asking the user"));
            // (the phone's own screen is the user's and the chat's: a working helper uses a hidden one, or none)
            if (SCREEN.contains(name) && !Hidden.on(svc, McpServer.CALLER_CHAT.get()))
                return text(Helpers.refuse("you have no phone screen, only the browser_* tools"));
        } else if (Helpers.is(svc, McpServer.CALLER_CHAT.get())) { // a helper only looks things up, by itself (see Helpers)
            if (HELPER_NO.contains(name)) return text(Helpers.refuse("\"" + name + "\" is for the chat the user talks to"));
            if ("confirm".equals(name)) return text("DENIED: " + Helpers.refuse("sending, posting, buying, deleting or changing things"));
            if ("ask".equals(name)) return text("NO ANSWER: " + Helpers.refuse("asking the user"));
            if (SCREEN.contains(name) && !Hidden.on(svc, McpServer.CALLER_CHAT.get()))
                return text(Helpers.refuse("you have no phone screen, only the browser_* tools"));
        }
        if (Lite.MORE.equals(name)) return text(Lite.more(svc, a, list())); // lite mode loads a group of tools
        // starting helpers or waiting for them isn't using the phone: no "Using your phone", no wait for a pause to end
        if ("team".equals(name)) return text(Team.tool(svc, McpServer.CALLER_CHAT.get(), a));
        if ("team_change".equals(name)) return text(Team.change(svc, McpServer.CALLER_CHAT.get(), a));
        if ("team_start".equals(name)) return text(Team.start(svc, McpServer.CALLER_CHAT.get(), a));
        if (name.startsWith("browser_")) { // the background browser: it doesn't need the phone's screen
            svc.onToolActivity(name, false);
            WENT.set(true);
            return browser.call(name, a);
        }
        // which screen the call works on: a chat in background mode has a display of its own, which needs no unlocked
        // screen and no turn at it (sessions outside Buddy too, when the user switched that on)
        if (SCREEN.contains(name)) {
            String told = screen().route(name, a, ScreenCall.current(svc));
            if (told != null) return text(told);
        }
        // (after the look above, which tells an idle session from a busy one)
        if (OutsideSessions.outside(screenKey())) OutsideSessions.outsideUsed(screenKey());
        // locked or dark, the screen shows nothing to read or tap: say so instead of acting blind
        if (SCREEN.contains(name) && !background() && Triggers.locked(svc)) {
            // a scheduled task's run asks the user to unlock and waits a little for them (null: unlocked, go on)
            String locked = Schedules.awaitUnlock(svc, McpServer.CALLER_CHAT.get(), name);
            if (locked != null) return text(locked);
        }
        if (SCREEN.contains(name) && !background() && Triggers.locked(svc)) {
            return text(Browser.available(svc) && !ruleRun()
                    ? "Phone is locked: only notification replies and the background browser work until the user unlocks. "
                    + "For web pages use the browser_* tools; for anything else, tell the user to unlock the phone."
                    : "Phone is locked: only notification replies work until the user unlocks. Tell the user to unlock "
                    + "the phone, or stop here.");
        }
        // asking the user, posting a note, pointing something out and answering in a notification go on while paused;
        // operating the phone waits
        // a phone command and a computer's don't use the screen: not "Using your phone", and the user's taps don't
        // pause them (they waited for a resume that had nothing to do with them)
        if ("phone_shell".equals(name) || "run_on_computer".equals(name)) {
            String held = svc.controlRevoked(); // (only Stop holds them: not the phone's pause, nor the browser's)
            if (held != null) return text(held);
            return "phone_shell".equals(name) ? provided(name, a) : text(runOnComputer(a));
        }
        if (!"confirm".equals(name) && !"ask".equals(name) && !"notify".equals(name) && !"reply_notification".equals(name)
                && !"point_out".equals(name) && !SCHEDULING.contains(name) && !background()) {
            String held = svc.awaitResume(name, true);
            if (ToolSwitch.needsScreen(name)) screen();
            if (held != null) return text(held);
        }
        svc.onToolActivity(name, background());
        WENT.set(true);
        String step = activity(name, a);
        if (step != null) svc.showActivity(step, pictureKey());
        if (PhoneTools.NAMES.contains(name)) return phone.call(name, a, ruleRun());
        switch (name) {
            case "list_apps": return text(listApps());
            case "run_on_computer": return text(runOnComputer(a));
            case "wait": {
                long ms = Math.max(0, Math.min(10000, a.optLong("ms", 1000)));
                Thread.sleep(ms);
                return text("Waited " + ms + " ms.");
            }
            case "confirm": {
                final JSONObject front = front(); // (asked once: it can change, or be unknown for a moment)
                final String app = front == null ? null : front.optString("appName", null);
                if (front != null && "trust".equals(front.optString("mode"))) { // (never in a rule's run)
                    // no card in an app the user trusts; not counted as approval for a tap in another app
                    return text("APPROVED automatically: the user trusts " + app + ", so work on "
                            + "your own there without calling confirm. Apps on Hard or Smart still ask the user.");
                }
                String summary = a.getString("summary");
                if (!ruleRun() && front != null && Guard.routineText(summary) && Guard.runRule(svc, front.optString("pkg"))) {
                    // the user allowed this app until the run ends: no card for the agent's question. Nothing is kept
                    // as an approval: the action itself is judged when it comes (the tap guard: is it a send, in an app
                    // the rule covers, not a button the user listed as always asking), and noted in the chat then
                    return text("APPROVED by the user's rule for this run: they allowed routine steps in "
                            + app + " without asking. Go ahead with this, and only this, there. Buddy still "
                            + "asks the user itself where a step isn't routine (paying, buying, deleting, installing, "
                            + "passwords, security settings), is in another app or the background browser, or is one "
                            + "they set to always ask.");
                }
                String answer = Cards.forScreenStep(() -> ask(summary, true, summary, frontPkg()));
                // covers the next risky tap (after a rule's countdown or its "Don't ask", only a send)
                if (answer.startsWith("APPROVED")) Guard.approved(a.getString("summary"), BuddyCore.selfApproved(answer));
                return text(answer);
            }
            case "ask": {
                JSONArray o = a.optJSONArray("options");
                java.util.List<String> options = new java.util.ArrayList<>();
                for (int i = 0; o != null && i < o.length(); i++) {
                    String v = o.optString(i, "").trim();
                    if (!v.isEmpty() && !options.contains(v)) options.add(v);
                }
                if (options.size() < 2 || options.size() > 4) { // the card has room for four: none is dropped quietly
                    return text("Give 2 to 4 options (you gave " + options.size() + "). The user can always type their "
                            + "own answer.");
                }
                JSONArray inBrowser = a.optJSONArray("browser_highlight");
                if (inBrowser != null && inBrowser.length() > 0) return text(askInBrowser(a.getString("question"), options, inBrowser));
                ScreenLayer layer = svc.screen();
                if (layer != null && shut(layer) != null) layer = null; // (nothing of the screen for this caller)
                JSONArray hl = layer == null ? null : a.optJSONArray("highlight");
                ScreenCall by = hl == null ? null : ScreenCall.current(svc);
                if (hl != null && hl.length() > 0) { // the user does this step themselves, so on their own screen
                    String told = layer.route(name, a, by);
                    if (told != null) return text(told);
                }
                AtomicReference<String> stepDone = new AtomicReference<>();
                try (AutoCloseable outlined = hl == null ? null : layer.highlight(hl, by, stepDone::set)) {
                    return text(svc.askQuestion(a.getString("question"), options, outlined != null, stepDone::get,
                            Edition.screenReady() ? "read_screen" : null));
                }
            }
            case "add_notification_rule": return text(addRule(a));
            case "schedule_message":
            case "list_scheduled":
            case "cancel_scheduled":
                return text(Schedules.agentTool(svc, McpServer.CALLER_CHAT.get(), name, a));
            case "notify": {
                svc.showStatus(a.getString("text"));
                return text("Shown.");
            }
            case "reply_notification":
                return text(replyNotification(a.getString("text")));
            case "memory_search":
                return text(memorySearch(a));
            case "memory_save":
                return text(memorySave(a));
            case "memory_forget":
                return text(memoryForget(a));
            default:
                return provided(name, a);
        }
    }

    /**
     * ask with browser_highlight: the background browser opens full screen with the items marked, the question waits
     * next to the bubble, and the browser closes again once the user answers.
     */
    private String askInBrowser(String question, List<String> options, JSONArray items) throws Exception {
        String key = Browser.key(McpServer.CALLER_CHAT.get());
        if (!Browser.available(svc) || !Browser.running() || !Browser.hasTab(key)) {
            return "The background browser has no page open for you: use browser_open first"
                    + (Edition.screenReady() ? ", or highlight instead." : ".");
        }
        JSONArray m = new JSONArray();
        for (int i = 0; i < items.length() && m.length() < 6; i++) {
            JSONObject it = items.optJSONObject(i);
            if (it != null && it.has("ref")) m.put(new JSONObject().put("ref", it.getInt("ref")).put("label", it.optString("label")));
        }
        if (m.length() == 0) return "Give browser_highlight as [{\"ref\": 12, \"label\": \"Your password\"}].";
        Browser.setMarks(key, m);
        JSONArray boxes = Browser.markBoxes(key, true);
        for (int i = 0; boxes != null && i < boxes.length(); i++) {
            if (boxes.isNull(i)) {
                Browser.setMarks(key, null);
                return "There's no item [" + m.getJSONObject(i).getInt("ref") + "] on the page now. Call browser_read again.";
            }
        }
        // where Android doesn't let Buddy open the page itself (Foreground), a notification opens it on the user's tap,
        // and the question says so
        boolean direct = Foreground.start(svc, new Intent(svc, BrowserActivity.class).putExtra("key", key)
                .putExtra("guided", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        if (!direct) BrowserActivity.notifyGuided(svc, key, question);
        String asked = direct ? question : question + "\n\n"
                + svc.getString(R.string.browser_guided_tap, svc.getString(R.string.browser_guided_open));
        String answer;
        try {
            answer = svc.askQuestion(asked, options, true, null, "browser_read");
        } finally {
            Browser.setMarks(key, null); // closes the browser Buddy opened for it
            if (!direct) BrowserActivity.cancelGuided(svc, key);
        }
        Browser.touched(key);
        return answer;
    }

    /** Tools that need the screen: they can't work while the phone is locked or its screen is off. */
    /** The agent's own scheduled messages (see Schedules.agentTool): no phone, so no pause either. */
    static final java.util.Set<String> SCHEDULING = new java.util.HashSet<>(java.util.Arrays.asList(
            "schedule_message", "list_scheduled", "cancel_scheduled", "add_notification_rule"));

    /** Phone and browser actions, counted per run (see countStep). */
    private static final java.util.Set<String> COUNTED = new java.util.HashSet<>(java.util.Arrays.asList(
            "tap", "long_press", "type_text", "scroll", "swipe", "press", "open_app", "open_url",
            "browser_open", "browser_click", "browser_type", "browser_scroll", "browser_back"));
    /** Actions that go over a list or a page: doing them again and again is normal, not a loop. */
    private static final java.util.Set<String> REPEATS_OK = new java.util.HashSet<>(java.util.Arrays.asList(
            "scroll", "swipe", "browser_scroll"));
    /**
     * A run stops after the same action this many times in a row: a loop spends the plan. There's no limit on the
     * number of actions (there was one, 60, until 2.2.28: it mostly cut real long tasks short).
     */
    private static final int MAX_REPEATS = 6;
    /** Per Buddy chat in its current run: how often the same action came in a row, and the last action. */
    private static final java.util.Map<String, int[]> steps = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, String> lastStep = new java.util.concurrent.ConcurrentHashMap<>();

    /** Answers that mean the action didn't happen: Buddy refused it, the user said no, or it failed. */
    private static final String[] NOT_DONE = {"BLOCKED", "DENIED", "STOPPED", "Not tapped", "Not typed", "Not sent:",
            "NOT ANSWERED", BuddyCore.NOT_STARTED, "Error", "No installed app matches ", "Several apps match ", "Could not open ",
            "Element is not visible"};

    /** Did this answer say the action wasn't done? (its first words) */
    static boolean notDone(JSONObject r) {
        if (r == null) return true;
        if (r.optBoolean("isError")) return true;
        String t = firstText(r);
        for (String w : NOT_DONE) if (t.startsWith(w)) return true;
        return false;
    }

    private static String firstText(JSONObject r) {
        JSONArray content = r == null ? null : r.optJSONArray("content");
        JSONObject first = content == null ? null : content.optJSONObject(0);
        return first == null ? "" : first.optString("text").trim();
    }

    /** A chat's run starts: its count starts again. */
    static void runStarted(String chat) {
        steps.remove(chat);
        lastStep.remove(chat);
        FullFeatures full = Edition.full();
        if (full != null) full.runStarted(chat);
    }

    /**
     * Counts a Buddy chat's actions (sessions outside Buddy have no runs and aren't counted). null: go ahead; otherwise
     * why the run stops here. The agent is told and may still say what's done; an action after that ends the run.
     */
    String countStep(String name, JSONObject a) {
        String chat = McpServer.CALLER_CHAT.get();
        if (chat == null || !COUNTED.contains(name)) return null;
        int[] n = steps.computeIfAbsent(chat, k -> new int[1]);
        String step = name + " " + a;
        boolean same = step.equals(lastStep.put(chat, step)) && !REPEATS_OK.contains(name);
        synchronized (n) {
            if (n[0] >= MAX_REPEATS) { // it went on after it was told to stop (seen with a small on-phone model): the run ends
                endRun(chat);
                return STOPPED;
            }
            n[0] = same ? n[0] + 1 : 1;
            if (n[0] == MAX_REPEATS) {
                noteInChat(chat, svc.getString(R.string.tools_step_loop, MAX_REPEATS));
                return STOPPED;
            }
        }
        return null;
    }

    private static final String STOPPED = "STOPPED by Buddy: the same action " + MAX_REPEATS + " times in a row looks"
            + " like a loop. Don't try more actions; tell the user what's done and what's left. They can tell you to go on.";

    static final java.util.Set<String> SCREEN = new java.util.HashSet<>(java.util.Arrays.asList(
            "read_screen", "tap", "long_press", "type_text", "scroll", "swipe", "press", "open_app", "open_url",
            "screenshot", "point_out", "wait_for", "do_steps", "collect", "find", "routine"));

    /** What a working helper (which works like its chat, see Helpers) still may not: what belongs to the chat itself. */
    private static final java.util.Set<String> WORKER_NO = new java.util.HashSet<>(java.util.Arrays.asList(
            "team", "team_change", "team_start", "schedule_message", "add_notification_rule", "cancel_scheduled", "update_buddy",
            // (what opens on the user's own screen or reaches the user: the installer, the camera, the share sheet)
            "install_apk", "wait_for_install", "take_photo", "share", "notify", "point_out", "reply_notification",
            "memory_save", "memory_forget"));

    /** Not for a helper (see Helpers): what reaches the user, the phone's own settings or a later time. */
    private static final java.util.Set<String> HELPER_NO = new java.util.HashSet<>(java.util.Arrays.asList(
            "team", "team_change", "team_start", "phone_shell", "run_on_computer", "install_apk", "update_buddy", "wait_for_install", "schedule_message",
            "add_notification_rule",
            "cancel_scheduled", "notify", "share", "reply_notification", "point_out", "add_calendar_event", "set_alarm",
            "set_timer", "take_photo", "clipboard_write", "save_to_downloads", "memory_save", "memory_forget"));

    /** The calling chat is a notification rule's run (see Triggers.ruleRun). */
    static boolean ruleRun() {
        return Triggers.ruleRun(McpServer.CALLER_CHAT.get());
    }

    static JSONObject text(String s) throws JSONException {
        return new JSONObject().put("content", new JSONArray().put(new JSONObject().put("type", "text").put("text", s)));
    }

    /** Answers the notification a rule's run started from, through its reply field (see Triggers). */
    private String replyNotification(String text) throws InterruptedException {
        String chat = McpServer.CALLER_CHAT.get();
        Triggers.Note n = Triggers.note(chat);
        if (n == null) {
            return "There's no notification to answer: reply_notification only works in chats started by a notification "
                    + "rule. " + (Edition.screenReady() ? "Open the app to reply instead." : "The user has to reply in the app.");
        }
        if (n.reply == null) return "This notification has no reply field. " + (Edition.screenReady()
                ? "Open " + n.app + " to answer instead." : "Say in your last reply that the user has to answer in " + n.app + ".");
        text = text == null ? "" : text.trim();
        if (text.isEmpty()) return "Give the text to send.";
        String sent = Triggers.alreadyReplied(chat);
        if (sent != null) {
            return "Not sent: this run already answered with \u201c" + sent + "\u201d, and a run sends one reply. If "
                    + "something is still missing, tell the user instead.";
        }
        if (Triggers.userAnswered(chat)) return answeredItself(n);
        if (Triggers.wroteAgain(chat)) return wroteAgain(chat, n);
        // like a tap on Send (in a rule's run, where Trust doesn't apply): the confirm just before covers it, or a card
        // asks now; if the user doesn't answer in time, the reply waits in their list and the run ends
        if (!Guard.takeApproval(true, text)) { // an approval covers this reply only if it was for this very text
            final String forChat = chat;
            String answer = svc.askRuleReply(svc.getString(R.string.tools_card_reply, n.who(), n.app, text), chat,
                    () -> Triggers.wroteAgain(forChat) || Triggers.userAnswered(forChat));
            if (BuddyCore.STALE.equals(answer)) return Triggers.userAnswered(chat) ? answeredItself(n) : wroteAgain(chat, n);
            if (answer.startsWith(BuddyCore.LATER)) {
                Triggers.later(svc, chat, text, answer.substring(BuddyCore.LATER.length()));
                noteInChat(chat, svc.getString(R.string.card_note_later));
                return "Not sent yet: the user didn't answer in time, so Buddy keeps your reply in their Waiting list, "
                        + "where they'll send, change or skip it. Don't call reply_notification again; end the run and say "
                        + "in one line that your reply is waiting for them.";
            }
            if (answer.startsWith("CHANGES")) return "Not sent: the user wants changes first. " + answer;
            if (!answer.startsWith("APPROVED")) return "Not sent. " + answer;
            String revoked = svc.controlRevoked(); // Stop while the card was up
            if (revoked != null) return "Not sent. " + revoked;
        }
        if (Triggers.userAnswered(chat)) return answeredItself(n); // they may have, while the card waited
        if (Triggers.wroteAgain(chat)) return wroteAgain(chat, n);
        if (!Triggers.sendReply(svc, n.reply, text)) {
            return "Not sent: " + n.app + " no longer takes replies from this notification (it was probably answered or "
                    + "dismissed). " + (Edition.screenReady() ? "Open the app to check before trying again."
                    : "Don't try again: say in your last reply that it wasn't sent.");
        }
        Triggers.replied(svc, chat, text);
        return "Sent to " + n.who() + " through the notification's reply field: \u201c" + text + "\u201d. Don't send it again.";
    }

    /** They wrote again since the run began: its reply would answer old messages only, so the next run takes them along. */
    private String wroteAgain(String chat, Triggers.Note n) {
        Triggers.carryOver(chat);
        return "Not sent: " + n.who() + " wrote again in " + n.app + " since this run began, so your reply would answer "
                + "old messages only. Buddy starts a new run for everything together; stop here and say so in one line.";
    }

    /** A line in the run's chat (main thread). */
    /** Ends a Buddy chat's run, as its Stop button does. */
    private void endRun(String chat) {
        svc.runOnMain(() -> {
            ChatHub hub = ChatHub.get(svc);
            Sessions.Session s = chat == null ? null : hub.sessions.find(chat);
            if (s != null && s.running) hub.stop(s);
        });
    }

    void noteInChat(String chat, String text) {
        svc.runOnMain(() -> {
            ChatHub hub = ChatHub.get(svc);
            Sessions.Session s = chat == null ? null : hub.sessions.find(chat);
            if (s != null) hub.note(s, Kind.STEP, text);
        });
    }

    private static String answeredItself(Triggers.Note n) {
        return "Not sent: the user has written to " + n.who() + " in " + n.app + " since, so they answered it themselves. "
                + "Don't reply; just say so.";
    }

    // ---------------------------------------------------------- background mode: the chat's own display

    /** The display this call works on, set when it starts (ScreenLayer.route): a background chat's own, else unset. */
    static final ThreadLocal<Integer> DISPLAY = new ThreadLocal<>();

    /** The hidden screen this call would use: its chat's, or the one outside sessions share (OutsideSessions.OUTSIDE). */
    static String screenKey() {
        String k = McpServer.CALLER_KEY.get();
        return k != null ? k : McpServer.CALLER_CHAT.get();
    }

    static int display() {
        Integer d = DISPLAY.get();
        return d == null ? Display.DEFAULT_DISPLAY : d;
    }

    /** Does this call work on a background chat's display instead of the real screen? */
    static boolean background() {
        return display() != Display.DEFAULT_DISPLAY;
    }

    /** For the bubble's live picture: a background chat's steps show its own screen, not the phone's (see Bubble). */
    static String pictureKey() {
        return background() ? ScreenLayer.HIDDEN + screenKey() : null;
    }

    /** The user stopped this outside session while its call ran (the Sessions tab, the notification): STOPPED, else null. */
    static String stoppedNow() {
        String k = screenKey();
        return OutsideSessions.outside(k) ? OutsideSessions.outsideStopped(k) : null;
    }

    /** Settings → Routines' Run: Buddy's own run on the user's screen, outside any chat, through the same call. */
    String runFromPage(String name, JSONObject values, boolean hidden) {
        if (hidden) McpServer.CALLER_KEY.set(OutsideSessions.ROUTINES); // its own hidden screen, as an outside session's
        try {
            JSONObject r = call("routine", new JSONObject().put("action", "run").put("name", name)
                    .put("values", values == null ? new JSONObject() : values));
            JSONArray content = r.optJSONArray("content");
            JSONObject first = content == null ? null : content.optJSONObject(0);
            return first == null ? "" : first.optString("text");
        } catch (Exception e) {
            return "FAILED: " + e;
        } finally {
            McpServer.CALLER_KEY.remove();
        }
    }

    /** run_on_computer: a command on one of the user's computers, after their OK (see Computers). */
    private String runOnComputer(JSONObject a) throws Exception {
        if (ruleRun()) return "Not run: a notification rule's run can't use the user's computers.";
        Computers.Computer m = Computers.find(svc, a.optString("computer"));
        if (m == null) {
            String all = Computers.names(svc);
            return all.isEmpty() ? "No computer is set up. The user adds one in Buddy's Settings → Other devices → Add a computer."
                    : "No computer called \"" + a.optString("computer") + "\". There are: " + all + ".";
        }
        String command = a.optString("command").trim();
        if (command.isEmpty()) return "Say which command to run.";
        String answer = svc.askConfirm(svc.getString(R.string.tools_card_computer, m.name, command), false); // every one
        if (!answer.startsWith("APPROVED")) return "Not run. " + answer;
        svc.showActivity(svc.getString(R.string.activity_computer, m.name), pictureKey());
        int timeout = Math.max(5, Math.min(600, a.optInt("timeout_s", 120)));
        return Computers.run(svc, m, command, timeout);
    }

    /** The bubble's line for a phone tool's step (taps say theirs once their target is known), or null. */
    private String activity(String name, JSONObject a) {
        switch (name) {
            case "read_screen":
            case "screenshot": return svc.getString(R.string.activity_reading);
            case "type_text": return svc.getString(R.string.activity_typing);
            case "scroll": return svc.getString(R.string.activity_scrolling);
            case "swipe": return svc.getString(R.string.activity_swiping);
            case "open_app": {
                String app = a.optString("app");
                try { // a package name reads as the app's name
                    PackageManager pm = svc.getPackageManager();
                    app = pm.getApplicationLabel(pm.getApplicationInfo(app, 0)).toString();
                } catch (Exception ignored) {
                }
                return svc.getString(R.string.activity_opening, app);
            }
            case "open_url": {
                String h = Uri.parse(a.optString("url")).getHost();
                return svc.getString(R.string.activity_opening, h == null ? a.optString("url") : h);
            }
            default: return null;
        }
    }

    /** This thread's tap put a card (or a first-use question) in front of the user: the screen may have moved on. */
    static final ThreadLocal<Boolean> CARD_SHOWN = ThreadLocal.withInitial(() -> false);

    /**
     * An approval card. One about money (a money app in front, or paying, buying, ordering in what it's for) is
     * answered on the phone only, never from a paired browser (see WebDevices). pkg: the app in front, or null.
     */
    String ask(String summary, boolean canAuto, String what, String pkg) throws InterruptedException {
        boolean money = (pkg != null && Guard.moneyApp(svc, pkg)) || WebDevices.money(what) || WebDevices.money(summary);
        return money ? WebDevices.askOnPhone(svc, summary, canAuto) : svc.askConfirm(summary, canAuto);
    }

    List<ResolveInfo> launchables() {
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        return svc.getPackageManager().queryIntentActivities(i, 0);
    }

    /**
     * add_notification_rule: a notification rule bound to the calling chat (Rules.Rule.chat), added only once the user
     * approves it on a card. It starts on "ask", as every rule does; countdown and "Don't ask" stay the user's to
     * switch on in Notification rules.
     */
    private String addRule(JSONObject a) throws Exception {
        String chat = McpServer.CALLER_CHAT.get();
        if (chat == null) return "Only in Buddy's own chats: the rule brings its notifications into the chat it was added from.";
        if (ruleRun()) return "Not available in a notification rule's run.";
        if (Helpers.is(svc, chat)) return "Not for a sub-agent.";
        Sessions.Session ses = ChatHub.get(svc).sessions.find(chat);
        if (ses == null) return "This chat is gone.";
        String instruction = a.optString("instruction").trim();
        if (instruction.isEmpty()) return "Give the instruction: what to do when such a notification comes.";
        String query = a.optString("app").trim().toLowerCase(Locale.ROOT);
        if (query.isEmpty()) return "Give the app the notification comes from.";
        PackageManager pm = svc.getPackageManager();
        List<String[]> top = new ArrayList<>();
        int best = 0;
        for (ResolveInfo ri : launchables()) {
            String pkg = ri.activityInfo.packageName, label = String.valueOf(ri.loadLabel(pm));
            String l = label.toLowerCase(Locale.ROOT);
            int score = pkg.equalsIgnoreCase(query) ? 4 : l.equals(query) ? 3 : l.startsWith(query) ? 2 : l.contains(query) ? 1 : 0;
            if (score == 0 || score < best) continue;
            if (score > best) {
                best = score;
                top.clear();
            }
            boolean seen = false;
            for (String[] t : top) seen |= t[0].equals(pkg);
            if (!seen) top.add(new String[]{pkg, label});
        }
        if (top.isEmpty()) return "No installed app matches '" + a.optString("app") + "'. Use list_apps to see names.";
        if (top.size() > 1) {
            StringBuilder sb = new StringBuilder("Several apps match '" + a.optString("app") + "', so nothing was added:\n");
            for (String[] t : top) sb.append("- ").append(t[1]).append(" (").append(t[0]).append(")\n");
            return sb.append("Call it again with the exact name or package.").toString();
        }
        if (Ids.ours(top.get(0)[0])) return "Not for Buddy's own notifications.";
        Rules.Rule r = new Rules.Rule();
        r.pkg = top.get(0)[0];
        r.app = top.get(0)[1];
        r.from = a.optString("from").trim();
        r.words = a.optString("words").trim();
        r.instruction = instruction;
        r.backend = ses.backend;
        r.chat = chat;
        String filters = r.filters(svc);
        String answer = WebDevices.askOnPhone(svc, svc.getString(R.string.tools_card_rule, r.app,
                filters == null ? svc.getString(R.string.rules_any) : filters, instruction, ses.label()), false);
        Guard.forget(chat); // the OK was for the rule, not for a tap or a message that comes next
        if (!answer.startsWith("APPROVED")) return "Not added. " + answer;
        Rules.put(svc, r);
        String out = "Added. Each " + r.app + " notification" + (filters == null ? "" : " (" + filters + ")")
                + " now comes into this chat with your instruction, and the rule asks before acting. The user changes "
                + "or deletes it in Settings > Safety and approvals > Notification rules.";
        if (!NotificationWatcher.enabled(svc)) out += " Buddy has no notification access yet: tell the user to give it "
                + "in Notification rules, or nothing arrives.";
        if (!Prefs.rulesOn(svc)) out += " Notification rules are switched off: tell the user to switch them on in "
                + "Notification rules.";
        return out;
    }

    private String listApps() {
        PackageManager pm = svc.getPackageManager();
        List<String> lines = new ArrayList<>();
        for (ResolveInfo ri : launchables()) {
            lines.add(ri.loadLabel(pm) + " — " + ri.activityInfo.packageName);
        }
        Collections.sort(lines, String.CASE_INSENSITIVE_ORDER);
        StringBuilder sb = new StringBuilder();
        for (String l : lines) sb.append(l).append('\n');
        return sb.toString();
    }

    /** The JPEG a tool's answer carries (screenshot), or null. */
    private static byte[] image(JSONObject r) {
        JSONArray parts = r == null ? null : r.optJSONArray("content");
        for (int i = 0; parts != null && i < parts.length(); i++) {
            JSONObject p = parts.optJSONObject(i);
            if (p == null || !"image".equals(p.optString("type"))) continue;
            try {
                return Base64.decode(p.optString("data"), Base64.DEFAULT);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
        return null;
    }

    private MemoryScope callerMemoryScope() {
        Sessions.Session chat = ToolSwitch.caller(svc);
        if (chat == null) return MemoryScope.personal();
        return ChatHub.get(svc).memoryScope(chat);
    }

    private String memorySearch(JSONObject a) throws JSONException {
        if (!Prefs.memoryEnabled(svc)) return "Persistent memory is disabled in Settings.";
        if (ruleRun()) return "Not available in a notification rule's run.";
        MemoryScope scope = callerMemoryScope();
        if (scope.incognito) return "Memory is disabled in incognito chats.";
        String query = a.optString("query", "").trim();
        List<ScoredMemory> hits = MemoryManager.get(svc).retrieve(scope, query);
        if (hits.isEmpty()) return "No matching memories found.";
        JSONArray arr = new JSONArray();
        for (ScoredMemory hit : hits) {
            MemoryItem m = hit.item;
            JSONObject o = new JSONObject();
            o.put("id", m.id);
            o.put("category", m.category.dbValue());
            if (m.projectId != null) o.put("project_id", m.projectId);
            if (m.agentId != null) o.put("agent_id", m.agentId);
            if (m.memoryKey != null) o.put("key", m.memoryKey);
            if (m.tags != null) o.put("tags", m.tags);
            if (m.summary != null) o.put("summary", m.summary);
            o.put("content", m.content);
            o.put("pinned", m.pinned);
            arr.put(o);
        }
        return arr.toString(2);
    }

    private String memorySave(JSONObject a) {
        if (!Prefs.memoryEnabled(svc)) return "Persistent memory is disabled in Settings.";
        if (ruleRun()) return "Not allowed in a notification rule's run.";
        MemoryScope scope = callerMemoryScope();
        if (scope.incognito) return "Not allowed in incognito chats.";

        String content = a.optString("content", "").trim();
        if (content.length() < MemoryManager.MIN_CONTENT_LEN || content.length() > MemoryManager.MAX_CONTENT_LEN) {
            return "Rejected: content length must be " + MemoryManager.MIN_CONTENT_LEN + ".."
                    + MemoryManager.MAX_CONTENT_LEN + " characters.";
        }
        String key = a.optString("key", "").trim();
        String tags = a.optString("tags", "").trim();
        String summary = a.optString("summary", "").trim();
        if (MemoryExtractor.containsSecret(content) || MemoryExtractor.containsSecret(summary)
                || MemoryExtractor.containsSecret(tags)) {
            return "Rejected: memory appears to contain sensitive data or secrets.";
        }
        if (MemoryExtractor.containsPolicyOverride(content) || MemoryExtractor.containsPolicyOverride(summary)) {
            return "Rejected: memory cannot contain instructions that override system or safety rules.";
        }

        String rawCat = a.optString("category", "personal").trim().toLowerCase(Locale.ROOT);
        Category category;
        String projectId = null;
        String agentId = null;
        if ("project".equals(rawCat)) {
            if (scope.projectId == null) {
                return "Rejected: this chat has no shared project scope for a project memory.";
            }
            category = Category.PROJECT;
            projectId = scope.projectId;
        } else if ("agent".equals(rawCat)) {
            if (scope.agentId == null) {
                return "Rejected: this chat has no agent scope for an agent memory.";
            }
            category = Category.AGENT;
            agentId = scope.agentId;
            projectId = scope.projectId;
        } else {
            category = Category.PERSONAL;
        }

        Sessions.Session chat = ToolSwitch.caller(svc);
        MemoryDraft draft = new MemoryDraft();
        draft.category = category;
        draft.projectId = projectId;
        draft.agentId = agentId;
        draft.memoryKey = key.isEmpty() ? null : key;
        draft.tags = tags.isEmpty() ? null : tags;
        draft.content = content;
        draft.summary = summary.isEmpty() ? null : summary;
        draft.sourceTrust = SourceTrust.CONVERSATION_INFERRED;
        draft.importance = 0.65;
        draft.confidence = 0.80;
        draft.sourceSessionId = chat != null ? chat.id : null;

        SaveResult res = MemoryManager.get(svc).save(draft);
        if (res.outcome == SaveOutcome.REJECTED) {
            return "Rejected: " + (res.reason != null ? res.reason : "could not save");
        }
        long id = res.item != null ? res.item.id : -1;
        return "Saved (" + res.outcome.name().toLowerCase(Locale.ROOT) + ", id=" + id + ").";
    }

    private String memoryForget(JSONObject a) {
        if (!Prefs.memoryEnabled(svc)) return "Persistent memory is disabled in Settings.";
        if (ruleRun()) return "Not allowed in a notification rule's run.";
        MemoryScope scope = callerMemoryScope();
        if (scope.incognito) return "Not allowed in incognito chats.";

        long id = a.optLong("id", -1);
        if (id <= 0) return "Give a valid numeric memory id from memory_search.";
        MemoryManager mm = MemoryManager.get(svc);
        MemoryItem item = mm.getById(id);
        if (item == null) return "No memory found with id=" + id + ".";
        boolean inScope;
        if (item.category == Category.PERSONAL) {
            inScope = true;
        } else if (item.category == Category.PROJECT) {
            inScope = scope.projectId != null && scope.projectId.equals(item.projectId);
        } else {
            inScope = scope.agentId != null && scope.agentId.equals(item.agentId)
                    && (item.projectId == null || item.projectId.equals(scope.projectId));
        }
        if (!inScope) return "Refused: memory id=" + id + " belongs to a different scope.";
        return mm.forget(id) > 0 ? "Deleted memory id=" + id + "." : "Memory not found.";
    }
}
