package app.buddy.assistant;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A backup's chats as they go onto this phone, whichever version made the backup: each in a file of its own (2.2.26 on),
 * or all of them in one setting (before). Plain Java: tools/backup-words-test.sh.
 */
final class BackupChats {
    private BackupChats() {
    }

    /**
     * A chat from a backup, without what lets it do more here than a new one: null when it isn't one, or not named as
     * its file is (its id is also its folder's name). full: the full Buddy; linuxTools: new chats have them here.
     */
    static String restored(String json, String id, boolean full, boolean linuxTools) {
        try {
            JSONObject o = new JSONObject(json);
            if (!id(id) || !id.equals(o.optString("id"))) return null;
            if (!o.optString("parent").isEmpty() && !id(o.optString("parent"))) o.put("parent", "");
            // every restored chat asks as App permissions say: "Routine allowed", and the apps it may send in without a
            // card, are chosen on this phone, by hand
            o.remove("approvals");
            o.remove("allowed");
            o.remove("shell_ask"); // (nor does it run phone commands without cards: chosen on this phone, by hand)
            if (!full) o.remove("background"); // (about other apps' screens, which nothing here shows)
            // nor does a chat switch on a tool for itself that this phone has off (say, reading SMS): only its
            // "off" choices come along (Chat options → Tools)
            JSONObject tools = o.optJSONObject("tools");
            if (tools != null) {
                JSONObject off = new JSONObject();
                for (Iterator<String> k = tools.keys(); k.hasNext(); ) {
                    String n = k.next();
                    if (!tools.optBoolean(n, true)) off.put(n, false);
                }
                o.put("tools", off);
            }
            // nor does a chat bring Linux tools along onto a phone that starts chats without them: a chat with a
            // scheduled task would run with a shell there unseen. The user switches them on again in the chat
            if (!linuxTools) o.put("dev", false);
            return o.toString();
        } catch (JSONException notAChat) {
            return null;
        }
    }

    /**
     * The chats of a backup from before 2.2.26, by id in the list's order: they are in the setting "all". Null when the
     * backup has none there, or none that can be read.
     */
    static Map<String, String> before(Object all, boolean full, boolean linuxTools) {
        if (!(all instanceof String)) return null;
        Map<String, String> out = new LinkedHashMap<>();
        try {
            JSONArray a = new JSONArray((String) all);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                String id = o == null ? "" : o.optString("id"), chat = o == null ? null : restored(o.toString(), id, full, linuxTools);
                if (chat != null) out.put(id, chat);
            }
        } catch (JSONException odd) {
            return null;
        }
        return out.isEmpty() ? null : out;
    }

    /** A settings file as Android writes it, with these texts of has and nothing else it holds. */
    static String settings(Map<String, ?> has, String... names) {
        StringBuilder b = new StringBuilder("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n");
        for (String n : names) {
            if (has.get(n) instanceof String) b.append("    <string name=\"").append(n).append("\">")
                    .append(BackupWords.escaped((String) has.get(n))).append("</string>\n");
        }
        return b.append("</map>\n").toString();
    }

    private static boolean id(String s) {
        return s.matches("[A-Za-z0-9_-][A-Za-z0-9._-]{0,63}");
    }
}
