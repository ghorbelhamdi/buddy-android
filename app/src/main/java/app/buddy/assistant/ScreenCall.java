package app.buddy.assistant;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Who a tool call is for (its chat, or the session outside Buddy that makes it) and what that caller may do. It goes to
 * a ToolProvider with the call, so that screen code never reads McpServer's thread-locals, which say nothing in another
 * app.
 */
final class ScreenCall {
    /** The chat whose agent calls, and its title; null for a session outside Buddy. */
    String chat, chatTitle;
    /** The tag of the run the call comes from (McpServer.tag), not its token: that lets who has it call as that run. */
    String run;
    /** The session outside Buddy that calls (see OutsideSessions.outside); null for a chat. */
    String key;
    /** The chat's run is a notification rule's (Triggers.ruleRun), or a scheduled task's. */
    boolean rule, scheduled;
    /** It works over other people's messages, a rule's run or Check again (Triggers.othersRun): some tools are off. */
    boolean others;
    /** The chat is a sub-agent or a team's member (Helpers.is), and one that only looks things up. */
    boolean helper, lookOnly;
    /** The chat is in lite mode (Lite). */
    boolean lite;
    /** A card waits for the user now, this chat's or another's. */
    boolean cardOpen;
    /** The chat's approvals choice: "", "routine" or "strict" (ChatHub.approvalsFor). */
    String approvals;
    /** The apps on the chat's "Allowed without asking". */
    List<String> allowedApps;
    /** The chat is incognito: its steps are never noted for a routine. */
    boolean incognito;
    /** The chat keeps the screen on while it works. */
    boolean awake;
    /** The screen's tools that are switched off for this caller: a step of do_steps or a routine is refused too. */
    List<String> off;
    /** The user's language, for what the call shows them. */
    String locale;
    /** When the caller stops waiting for the answer (elapsedRealtime, the same clock in every app); 0: not known. */
    long deadlineMs;
    /** True once the caller hung up; null: not known. Only in this app: the other end hears of it by itself. */
    BooleanSupplier gone;
    /**
     * Buddy MCP makes this call itself: a routine the user started on its page, or its own test ("Try it", in a build for
     * testing). Never written, nor read from another app.
     */
    transient boolean tryIt;

    private ScreenCall() {
    }

    /** The tool call this thread runs. */
    static ScreenCall current(BuddyCore c) {
        ScreenCall call = new ScreenCall();
        ChatHub hub = ChatHub.get(c);
        call.chat = McpServer.CALLER_CHAT.get();
        Sessions.Session ses = call.chat == null ? null : hub.sessions.find(call.chat);
        call.chatTitle = ses == null ? null : ses.title;
        call.run = McpServer.tag(McpServer.CALLER_RUN.get());
        String key = McpServer.CALLER_KEY.get();
        call.key = OutsideSessions.outside(key) ? key : null;
        call.rule = Triggers.ruleRun(call.chat);
        call.others = Triggers.othersRun(call.chat);
        call.scheduled = ses != null && ses.scheduledRun;
        call.helper = Helpers.is(c, call.chat);
        call.lookOnly = Helpers.lookOnly(c, call.chat);
        call.lite = Lite.caller(c) != null;
        call.cardOpen = c.cards().confirming();
        call.approvals = hub.approvalsFor(call.chat);
        call.allowedApps = new ArrayList<>(hub.allowedFor(call.chat));
        call.incognito = ses != null && ses.incognito;
        call.awake = ses != null && ses.awake;
        call.off = new ArrayList<>();
        Sessions.Session by = ToolSwitch.caller(c);
        for (String tool : Tools.SCREEN) if (!ToolSwitch.on(c, tool, by)) call.off.add(tool);
        call.locale = c.getResources().getConfiguration().getLocales().get(0).toLanguageTag();
        Long deadline = McpServer.CALLER_DEADLINE.get();
        call.deadlineMs = deadline == null ? 0 : deadline;
        call.gone = McpServer.CALLER_GONE.get();
        return call;
    }

    /** The key of the hidden screen it works on, and of the steps noted for a routine: the chat's id, or the session's. */
    String screenKey() {
        return key != null ? key : chat;
    }

    /** For a screen layer in another app. */
    JSONObject toJson() throws JSONException {
        return new JSONObject() // (a null is left out)
                .put("chat", chat).put("chatTitle", chatTitle).put("run", run).put("key", key).put("rule", rule).put("others", others)
                .put("scheduled", scheduled).put("helper", helper).put("lookOnly", lookOnly).put("lite", lite)
                .put("cardOpen", cardOpen).put("approvals", approvals).put("allowedApps", new JSONArray(allowedApps))
                .put("incognito", incognito).put("awake", awake).put("off", new JSONArray(off)).put("locale", locale)
                .put("deadlineMs", deadlineMs);
    }

    /**
     * What another app wrote. A field that is missing reads as the answer that lets the caller do the least: a rule's
     * run by a look-only helper, "Always ask", no app allowed, a card open, and every tool of the screen off.
     */
    static ScreenCall fromJson(JSONObject o) {
        ScreenCall call = new ScreenCall();
        call.chat = o.optString("chat", null);
        call.chatTitle = o.optString("chatTitle", null);
        call.run = o.optString("run", null);
        call.key = o.optString("key", null);
        call.rule = o.optBoolean("rule", true);
        call.others = o.optBoolean("others", call.rule); // (a Buddy from before it had this says only rule)
        call.scheduled = o.optBoolean("scheduled", true);
        call.helper = o.optBoolean("helper", true);
        call.lookOnly = o.optBoolean("lookOnly", true);
        call.lite = o.optBoolean("lite", false); // (a choice of screen, no limit)
        call.cardOpen = o.optBoolean("cardOpen", true);
        call.approvals = o.optString("approvals", "strict");
        call.allowedApps = strings(o.optJSONArray("allowedApps"), new ArrayList<>());
        call.incognito = o.optBoolean("incognito", true);
        call.awake = o.optBoolean("awake", false);
        call.off = strings(o.optJSONArray("off"), new ArrayList<>(Tools.SCREEN));
        call.locale = o.optString("locale", null);
        call.deadlineMs = o.optLong("deadlineMs", 0);
        return call;
    }

    private static List<String> strings(JSONArray a, List<String> without) {
        if (a == null) return without;
        List<String> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) out.add(a.optString(i));
        return out;
    }
}
