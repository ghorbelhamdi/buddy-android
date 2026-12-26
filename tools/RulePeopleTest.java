package app.buddy.assistant;

import org.json.JSONObject;

/** Run by tools/rule-people-test.sh. */
public class RulePeopleTest {
    static int failed;

    static void check(String what, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failed++;
    }

    static String key(String who, String id) {
        return RulePeople.key("r1", "chat.app", who, id);
    }

    public static void main(String[] a) throws Exception {
        String old = key("Sam", ""), one = key("Sam", "s:1"), two = key("Sam", "s:2");
        check("without an id the key is as before", "r1|chat.app|Sam".equals(old));
        check("two with one name have two keys", !one.equals(two) && RulePeople.name(one).equals(old));
        check("the id comes back", "s:1".equals(RulePeople.id(one)) && RulePeople.id(old).isEmpty());
        check("a name can't pass for an id", RulePeople.id(key("Sam\ns:1", "")).isEmpty() && "s:2".equals(RulePeople.id(key("Sam\ns:1", "s:2"))));
        check("a name with bars", "r1|chat.app|A | B".equals(RulePeople.name(key("A | B", "s:1"))));

        // a rule with a From, with a chat from before
        JSONObject chats = new JSONObject().put(old, "c1").put(RulePeople.key("r2", "chat.app", "Sam", ""), "c2");
        JSONObject known = new JSONObject();
        check("the first with the name takes it over", RulePeople.takeOver(chats, known, one, "s:1", false));
        check("its chat goes on", "c1".equals(chats.optString(one)) && !chats.has(old));
        check("another rule's stays", "c2".equals(chats.optString(RulePeople.key("r2", "chat.app", "Sam", ""))));
        check("and the rule knows it", RulePeople.knows(known, one, "s:1"));
        check("the second one doesn't get it", !RulePeople.takeOver(chats, known, two, "s:2", true) && !chats.has(two));
        check("nor is it known", !RulePeople.knows(known, two, "s:2"));
        check("a new name for a known one", RulePeople.knows(known, key("Sam W", "s:1"), "s:1"));
        check("not in another app", !RulePeople.knows(known, RulePeople.key("r1", "other.app", "Sam", "s:1"), "s:1"));
        check("not for another rule", !RulePeople.knows(known, RulePeople.key("r2", "chat.app", "Sam", "s:1"), "s:1"));

        // a new rule
        chats = new JSONObject();
        known = new JSONObject();
        check("nobody is known to a new rule", !RulePeople.takeOver(chats, known, one, "s:1", false) && !RulePeople.knows(known, one, "s:1"));
        chats.put(one, "c3");
        check("nor by having written once", !RulePeople.takeOver(chats, known, one, "s:1", false) && !RulePeople.knows(known, one, "s:1"));
        check("without an id nobody can tell", !RulePeople.takeOver(chats, known, old, "", false) && RulePeople.knows(known, old, ""));

        // a rule bound to a chat: only the log tells
        chats = new JSONObject();
        check("handled before", RulePeople.takeOver(chats, known, one, "s:1", true) && RulePeople.knows(known, one, "s:1") && chats.length() == 0);
        check("once only", !RulePeople.takeOver(chats, known, two, "s:2", true) && !RulePeople.knows(known, two, "s:2"));

        // a rule that names nobody keeps its chats, and learns nobody
        chats = new JSONObject().put(old, "c1");
        known = new JSONObject();
        check("no From", RulePeople.takeOver(chats, known, one, "", false) && "c1".equals(chats.optString(one)) && known.length() == 0);
        check("no From, the next", !RulePeople.takeOver(chats, known, two, "", false));

        // in a group the rule names who writes, not the group
        String sam = RulePeople.person(false, "s:g", "p:1"), other = RulePeople.person(false, "s:g", "p:2");
        check("two in a group", !sam.equals(other));
        check("the group itself", "s:g".equals(RulePeople.person(true, "s:g", "p:2")));
        check("nothing to go by", RulePeople.person(false, "", "").isEmpty());
        known = new JSONObject().put(RulePeople.name(key("Club", "s:g")) + "\n" + sam, "c1");
        check("only the one it knows", RulePeople.knows(known, key("Club", "s:g"), sam) && !RulePeople.knows(known, key("Club", "s:g"), other));

        System.out.println(failed == 0 ? "all ok" : failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
