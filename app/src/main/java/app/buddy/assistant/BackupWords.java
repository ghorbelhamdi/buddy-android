package app.buddy.assistant;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Collection;
import java.util.Iterator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What Buddy's settings hold of its chats, as it goes into a backup: only what belongs to a chat that is saved
 * (BackupPlan). Not that of an incognito chat, nor of one that isn't there any more: nobody knows what that was.
 * Plain Java: tools/backup-words-test.sh.
 */
final class BackupWords {
    private BackupWords() {
    }

    /** The replies that wait for the user (Waiting): others' messages, a draft, a name. */
    static String waiting(String json, Collection<String> saved) {
        JSONArray out = new JSONArray();
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                if (saved.contains(o.optString("chat"))) out.put(o);
            }
        } catch (JSONException e) {
            return "[]";
        }
        return out.toString();
    }

    /** The chat of each rule's conversation (Triggers.chat), or of each person it knows: the keys name who wrote. */
    static String ruleChats(String json, Collection<String> saved) {
        JSONObject out = new JSONObject();
        try {
            JSONObject all = new JSONObject(json);
            for (Iterator<String> it = all.keys(); it.hasNext(); ) {
                String k = it.next(), chat = all.optString(k);
                if (saved.contains(chat)) out.put(k, chat);
            }
        } catch (JSONException e) {
            return "{}";
        }
        return out.toString();
    }

    /** A settings file with this text in the place of the one it has under that name (one it hasn't stays out). */
    static String put(String xml, String name, String value) {
        String text = escaped(value);
        return Pattern.compile("<string\\s+name=\"" + Pattern.quote(name) + "\"[^>]*?(?:/>|>.*?</string>)", Pattern.DOTALL)
                .matcher(xml).replaceAll(Matcher.quoteReplacement("<string name=\"" + name + "\">" + text + "</string>"));
    }

    /** A text as it stands in a settings file. */
    static String escaped(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
