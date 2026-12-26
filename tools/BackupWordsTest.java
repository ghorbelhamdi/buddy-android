package app.buddy.assistant;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Run by tools/backup-words-test.sh. */
public final class BackupWordsTest {
    private static int checks, failed;

    private static void check(String what, boolean ok) {
        checks++;
        if (ok) return;
        failed++;
        System.out.println("FAIL " + what);
    }

    /** A backup's chats, from chat files and from the one setting of before 2.2.26: neither does more here than a new chat. */
    private static void chats() {
        JSONObject chat = new JSONObject().put("id", "abc123").put("title", "Trip <1> & \"2\"").put("dev", true).put("background", true)
                .put("approvals", "routine").put("shell_ask", "never").put("allowed", new JSONArray().put("com.example.chat"))
                .put("tools", new JSONObject().put("sms_list", true).put("location", false))
                .put("schedule", new JSONObject().put("text", "Look at the news").put("days", 127))
                .put("messages", new JSONArray().put(new JSONObject().put("k", "USER").put("t", "Hi 👍")));
        for (boolean before : new boolean[]{false, true}) {
            String from = before ? " (before 2.2.26)" : "";
            String s = before ? BackupChats.before(new JSONArray().put(chat).toString(), true, false).get("abc123")
                    : BackupChats.restored(chat.toString(), "abc123", true, false);
            JSONObject o = new JSONObject(s);
            check("asks as a new chat" + from, !o.has("approvals") && !o.has("shell_ask") && !o.has("allowed"));
            check("no Linux tools" + from, o.has("dev") && !o.getBoolean("dev"));
            check("only the tools that are off" + from, "{\"location\":false}".equals(o.getJSONObject("tools").toString()));
            check("all else is kept" + from, o.getBoolean("background") && chat.getString("title").equals(o.getString("title"))
                    && chat.getJSONArray("messages").similar(o.get("messages")) && chat.getJSONObject("schedule").similar(o.get("schedule")));
        }
        check("Linux tools where new chats have them", new JSONObject(BackupChats.restored(chat.toString(), "abc123", true, true)).getBoolean("dev"));
        check("no hidden screen without the full Buddy", !new JSONObject(BackupChats.restored(chat.toString(), "abc123", false, false)).has("background"));
        check("named as its file", BackupChats.restored(chat.toString(), "other", true, false) == null);
        check("no path for a name", BackupChats.restored(new JSONObject().put("id", "../x").toString(), "../x", true, false) == null);
        check("not a chat", BackupChats.restored("[1]", "abc123", true, false) == null);
        check("none in the setting", BackupChats.before(null, true, false) == null && BackupChats.before(1, true, false) == null
                && BackupChats.before("[]", true, false) == null && BackupChats.before("{", true, false) == null);
        check("in the list's order", "[b, a, c]".equals(BackupChats.before("[{\"id\":\"b\"},{\"id\":\"a\"},7,{\"id\":\"c\"}]", true, false).keySet().toString()));

        java.util.Map<String, Object> has = new java.util.HashMap<>();
        has.put("order", "[\"a\",\"b\"]");
        has.put("current", "a & <b>");
        has.put("all", "[]");
        String file = BackupChats.settings(has, "order", "current", "none");
        check("only the named settings", file.contains("<string name=\"order\">[\"a\",\"b\"]</string>")
                && file.contains("<string name=\"current\">a &amp; &lt;b&gt;</string>") && !file.contains("all") && !file.contains("none"));
        has.put("order", 1);
        check("as a text or not at all", !BackupChats.settings(has, "order").contains("order"));
    }

    public static void main(String[] args) {
        List<String> saved = Arrays.asList("a", "b");
        chats();
        String waiting = new JSONArray()
                .put(new JSONObject().put("chat", "a").put("who", "Sam").put("draft", "a < b & \"c\" $1 \\ é 👍"))
                .put(new JSONObject().put("chat", "secret").put("who", "Alex").put("draft", "hidden words"))
                .put(new JSONObject().put("who", "Kim").put("draft", "no chat")).toString();
        JSONArray w = new JSONArray(BackupWords.waiting(waiting, saved));
        check("only the saved chat's reply", w.length() == 1 && "Sam".equals(w.getJSONObject(0).getString("who")));
        check("none saved", "[]".equals(BackupWords.waiting(waiting, Collections.emptyList())));
        check("not a list", "[]".equals(BackupWords.waiting("null", saved)) && "[]".equals(BackupWords.waiting("[1]", saved)));

        String chats = new JSONObject().put("r1|app|Sam", "a").put("r1|app|Alex", "secret").toString();
        check("only the saved chat's name", "{\"r1|app|Sam\":\"a\"}".equals(BackupWords.ruleChats(chats, saved)));
        check("not a map", "{}".equals(BackupWords.ruleChats("null", saved)));

        String xml = "<map>\n    <string name=\"waiting_x\">stays</string>\n    <string name=\"waiting\">Alex\n&quot;</string>\n"
                + "    <string name=\"last\">stays</string>\n</map>";
        String now = BackupWords.put(xml, "waiting", w.toString());
        check("the old text is gone", !now.contains("Alex"));
        check("the others stay", now.contains("<string name=\"waiting_x\">stays</string>") && now.contains("<string name=\"last\">stays</string>"));
        String text = now.substring(now.indexOf("name=\"waiting\">") + 15, now.indexOf("</string>\n    <string name=\"last\""));
        check("the text, escaped", text.indexOf('<') < 0
                && text.replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&").equals(w.toString()));
        check("one that isn't there isn't added", xml.equals(BackupWords.put(xml, "rule_chats", "{}")));
        check("an empty one", "<string name=\"waiting\">[]</string>".equals(BackupWords.put("<string name=\"waiting\" />", "waiting", "[]")));

        System.out.println(checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
