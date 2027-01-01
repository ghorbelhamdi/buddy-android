package app.buddy.assistant;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** What Buddy keeps of the user's groups of chats, see tools/chat-groups-test.sh. */
final class ChatGroupsTest {
    private static int checks, failed;

    private static void is(String what, Object got, Object want) {
        checks++;
        if (want.equals(got)) return;
        failed++;
        System.out.println("FAIL " + what + ": got " + got + ", want " + want);
    }

    private static String times(String s, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.append(s);
        return b.toString();
    }

    public static void main(String[] a) throws Exception {
        List<ChatGroups.Group> all = new ArrayList<>();
        ChatGroups.Group work = ChatGroups.make("Work"), home = ChatGroups.make("Home");
        work.prompt = "Short \"answers\".\nIn euros.";
        work.agent = "claude";
        work.model = "opus";
        work.effort = "high";
        work.folded = true;
        all.add(work);
        all.add(home);
        is("ids differ", work.id.equals(home.id), false);
        List<ChatGroups.Group> back = ChatGroups.read(ChatGroups.write(all));
        ChatGroups.Group w = back.get(0), h = back.get(1);
        is("order", w.name + h.name, "WorkHome");
        is("all of it", w.id + w.prompt + w.agent + w.model + w.effort + w.folded,
                work.id + work.prompt + "claudeopushightrue");
        is("nothing set", h.prompt + h.agent + h.model + h.effort + h.folded, "false");
        is("found", ChatGroups.find(back, home.id) == h, true);
        is("a deleted one", String.valueOf(ChatGroups.find(back, "gone")), "null");
        is("none", String.valueOf(ChatGroups.find(back, "")), "null");

        is("no groups yet", ChatGroups.read("").size() + ChatGroups.read(null).size(), 0);
        is("not readable", ChatGroups.read("{oops").size(), 0);
        is("what isn't a group is left out", ChatGroups.read("[1, {}, {\"id\":\"a\"}, {\"name\":\"b\"}, {\"id\":\"c\",\"name\":\" \"},"
                + "{\"id\":\"d\",\"name\":\"D\"}, {\"id\":\"d\",\"name\":\"again\"}]").size(), 1);
        is("a newer Buddy's setting stays", ChatGroups.write(ChatGroups.read("[{\"id\":\"d\",\"name\":\"D\",\"colour\":7}]")).contains("\"colour\":7"), true);

        is("a name is one line", ChatGroups.name("  My\n\twork "), "My work");
        is("a name of nothing", ChatGroups.name(" \n "), "");
        is("a long name", ChatGroups.name(times("x", 100)).length(), ChatGroups.MAX_NAME);
        is("a name isn't cut in a character", ChatGroups.name(times("x", ChatGroups.MAX_NAME - 1) + "\ud83d\ude00"), times("x", ChatGroups.MAX_NAME - 1));
        is("no NUL in an argument", ChatGroups.prompt(" a\0b\n"), "ab");
        is("long instructions", ChatGroups.prompt(times("x", 5000)).length(), ChatGroups.MAX_PROMPT);

        is("fits", ChatGroups.fit("héllo", 6), "héllo");
        is("cut by bytes", ChatGroups.fit("héllo", 2), "h");
        is("a face isn't cut", ChatGroups.fit("a\ud83d\ude00b", 4), "a");
        is("a face fits", ChatGroups.fit("a\ud83d\ude00b", 5), "a\ud83d\ude00");
        String most = times("語", ChatGroups.MAX_PROMPT);
        is("all that the box takes goes along", ChatGroups.fit(most, ChatGroups.BYTES).getBytes(StandardCharsets.UTF_8).length, ChatGroups.BYTES);
        System.out.println("chat groups: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
