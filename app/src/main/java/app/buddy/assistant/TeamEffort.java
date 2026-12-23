package app.buddy.assistant;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * The effort of a team's member (see Team.Member): null where it was never picked, "" where Auto was, else a level of its
 * model. Levels are as Models.efforts gives them: {id, name}, Auto ("") first, or null where the model has none.
 * Plain Java, so tools/teameffort-test.sh checks it on a computer.
 */
final class TeamEffort {
    private TeamEffort() {
    }

    /** Whether a model with these levels takes this one (Auto: any does). */
    static boolean has(String effort, String[][] levels) {
        if (effort.isEmpty()) return true;
        if (levels != null) for (String[] l : levels) if (effort.equals(l[0])) return true;
        return false;
    }

    /** What stays of a pick on another model: the pick where that model has the level, else none (null). */
    static String keep(String effort, String[][] levels) {
        return effort == null || !has(effort, levels) ? null : effort;
    }

    /**
     * What a member works on: its own pick; without one, what its chat has (chats, null before it has one), and before
     * that the leader's where it is on the leader's agent and model, else Auto.
     */
    static String of(String own, String chats, boolean asLeader, String leaders) {
        return own != null ? own : chats != null ? chats : asLeader && leaders != null ? leaders : "";
    }

    /** Written only where it was picked: a team without one reads as before. */
    static void save(JSONObject o, String effort) throws JSONException {
        if (effort != null) o.put("effort", effort);
    }

    static String load(JSONObject o) {
        return o.isNull("effort") ? null : o.optString("effort");
    }
}
