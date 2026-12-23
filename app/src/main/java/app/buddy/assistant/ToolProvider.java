package app.buddy.assistant;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Tools for the agents from outside the core's own (Tools), so an app only offers the ones it carries. Tools lists them
 * among its own and calls them after its checks.
 */
interface ToolProvider {
    /** Where a schema's _meta says what Buddy goes by for that tool (see list). */
    String META = "app.buddy/tool";

    /**
     * Adds each tool's schema, as tools/list gives it to the agents, in objects made for this call: Tools takes _meta
     * off them. What a schema says there under META is for Buddy alone, and what it leaves out is false:
     * - group: its place on the Tools page (ToolSwitch.GROUPS);
     * - lite: in a lite chat, "core" (always there) or the group more_tools loads it with (Lite);
     * - liteFixed: also in the fixed list of a chat on the phone's own engine (Lite.fixed);
     * - counted: the same call over and over ends the run (Tools.countStep);
     * - stepped, unseen: View steps keeps it, and without a picture (StepLog);
     * - acts: it changes what is on the screen;
     * - needsUnlock: it can't work while the phone is locked;
     * - needsHelper: it works through background mode's helper, so it isn't offered without it;
     * - label, info: its name and what it does, in the user's language.
     */
    void list(JSONArray into) throws JSONException;

    /** Is this tool one of these? */
    boolean owns(String tool);

    /** The chat's line for a call of one of these, from its arguments (full: whole, not cut short); null: no line of its own. */
    default String step(String tool, JSONObject in, boolean full) {
        return null;
    }

    /** Runs one of these tools for call and returns its result (a tool's own thread). */
    JSONObject call(String tool, JSONObject args, ScreenCall call) throws Exception;

    /** What this schema's provider says to Buddy (see list); empty for one of the core's own tools. */
    static JSONObject meta(JSONObject schema) {
        JSONObject all = schema.optJSONObject("_meta");
        JSONObject own = all == null ? null : all.optJSONObject(META);
        return own == null ? new JSONObject() : own;
    }
}
