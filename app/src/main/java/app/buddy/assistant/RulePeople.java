package app.buddy.assistant;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;

/**
 * Who a notification rule's conversations are with. A name is only what the app shows, and two people can have the same
 * one, so a conversation goes by the app's own id for it where the app gives one (Triggers.Note.id): as the key of its
 * chat (Prefs.ruleChats), and among the people a rule with a From knows (Prefs.ruleKnown), who are the ones it may
 * answer without the user's OK. Both are {key: chat}, with keys "rule|app|name", and after a line break the id.
 * Conversations from before Buddy kept ids have the name alone: the first one with that name to come in takes it over.
 * Plain Java: tools/rule-people-test.sh.
 */
final class RulePeople {
    private RulePeople() {
    }

    /** A conversation's key; id: "" when the app gives none. */
    static String key(String rule, String pkg, String who, String id) {
        return rule + "|" + pkg + "|" + line(who) + (id.isEmpty() ? "" : "\n" + line(id));
    }

    /** The app's names and ids are one line here: a name can't pass for one with an id. */
    private static String line(String s) {
        return s.replaceAll("[\\r\\n]+", " ");
    }

    /** The key without its id: "rule|app|name". */
    static String name(String key) {
        int at = key.indexOf('\n');
        return at < 0 ? key : key.substring(0, at);
    }

    /** The key's id, or "". */
    static String id(String key) {
        int at = key.indexOf('\n');
        return at < 0 ? "" : key.substring(at + 1);
    }

    /**
     * Who a rule with this From knows a message by: its conversation when that is what the rule names, else, in a group,
     * the one who wrote it. "" when the app gives no id.
     */
    static String person(boolean namesConversation, String id, String sender) {
        String s = line(id);
        return namesConversation || s.isEmpty() && sender.isEmpty() ? s : s + "\t" + line(sender);
    }

    /** Does the rule know this person (or can nobody tell, as the app gives no id)? key: any of the rule's in that app. */
    static boolean knows(JSONObject known, String key, String person) {
        if (person.isEmpty()) return true;
        String app = key.substring(0, key.indexOf('|', key.indexOf('|') + 1) + 1);
        for (Iterator<String> it = known.keys(); it.hasNext(); ) {
            String k = it.next();
            if (k.startsWith(app) && id(k).equals(person)) return true;
        }
        return false;
    }

    /** Has anyone with an id this conversation's name already? */
    private static boolean taken(JSONObject map, String key) {
        for (Iterator<String> it = map.keys(); it.hasNext(); ) {
            String k = it.next();
            if (!id(k).isEmpty() && name(k).equals(name(key))) return true;
        }
        return false;
    }

    /**
     * A message came in for this key. If the rule had this conversation by its name alone (its chat is there under the
     * name, or handled: the rules' log has it from then), and nobody has the name yet, it is this one: its chat goes on
     * under the key, and the rule knows the person ("": the rule names nobody). True when anything changed.
     */
    static boolean takeOver(JSONObject chats, JSONObject known, String key, String person, boolean handled) throws JSONException {
        String name = name(key);
        if (name.equals(key) || !chats.has(name) && !handled || taken(chats, key) || taken(known, key)) return false;
        String chat = chats.optString(name);
        if (chats.has(name)) {
            chats.remove(name);
            chats.put(key, chat);
        }
        if (!person.isEmpty()) known.put(name + "\n" + person, chat);
        return true;
    }
}
