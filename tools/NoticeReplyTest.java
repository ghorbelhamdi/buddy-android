package app.buddy.assistant;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Run by tools/notice-test.sh: which notices get a Reply, and where what is written there goes. */
public final class NoticeReplyTest {
    private static int checks, failed;

    private static void check(String what, boolean ok) {
        checks++;
        if (!ok) {
            failed++;
            System.out.println("FAIL " + what);
        }
    }

    public static void main(String[] a) {
        check("a chat takes replies", NoticeReply.chat(false, false));
        check("an incognito one doesn't", !NoticeReply.chat(true, false));
        check("nor a sub-agent's", !NoticeReply.chat(false, true));

        check("a question", NoticeReply.card(true, true, true, false, false));
        check("with the switch off or in an incognito chat: no", !NoticeReply.card(false, true, true, false, false));
        check("an approval: no", !NoticeReply.card(true, false, true, false, false));
        check("a step on the screen first: no", !NoticeReply.card(true, true, false, false, false));
        check("answered in Buddy only: no", !NoticeReply.card(true, true, true, true, false));
        check("about money: no", !NoticeReply.card(true, true, true, false, true));

        long one = NoticeReply.number(), two = NoticeReply.number();
        check("each notice's reply has its own number", one != two);
        check("it counts", NoticeReply.first(one));
        check("once", !NoticeReply.first(one));
        check("another notice's still does", NoticeReply.first(two));

        check("to the chat", NoticeReply.goes(true, true, "go") == NoticeReply.Goes.CHAT);
        check("turned off since", NoticeReply.goes(false, true, "go") == NoticeReply.Goes.OFF);
        check("off comes first", NoticeReply.goes(false, false, "go") == NoticeReply.Goes.OFF);
        check("a deleted chat", NoticeReply.goes(true, false, "go") == NoticeReply.Goes.GONE);
        check("nothing written", NoticeReply.goes(true, true, NoticeReply.words(" \n ")) == NoticeReply.Goes.EMPTY);
        check("no words at all", NoticeReply.words(null).isEmpty());

        List<String> options = Arrays.asList("Blue ", "Red");
        check("an option as it is", "Red".equals(NoticeReply.option(options, NoticeReply.words(" Red"))));
        check("an option with a space at its end", "Blue ".equals(NoticeReply.option(options, "Blue")));
        check("the user's own words", NoticeReply.option(options, "Red, but darker") == null);
        check("a question's own options", NoticeReply.choices(options, "Yes", "No").equals(options));
        check("ready answers else", NoticeReply.choices(null, "Yes", "No").equals(Arrays.asList("Yes", "No")));
        check("and for a question without options", NoticeReply.choices(Collections.emptyList(), "Yes").equals(Arrays.asList("Yes")));

        check("a short answer whole", "It is done.".equals(NoticeReply.end(" It is done. ", 100)));
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 500; i++) b.append("word").append(i).append(' ');
        String end = NoticeReply.end(b.toString(), NoticeReply.TEXT_MAX);
        check("a long one's end", end.endsWith("word499") && end.length() <= NoticeReply.TEXT_MAX);
        check("from the start of a word", end.startsWith("\u2026word"));
        String faces = String.join("", Collections.nCopies(900, "\uD83D\uDE00"));
        for (int max : new int[]{TEXT, TEXT + 1}) {
            String cut = NoticeReply.end(faces, max);
            check("no half emoji", cut.length() <= max && Character.isHighSurrogate(cut.charAt(1)));
        }

        System.out.println("notice reply: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static final int TEXT = NoticeReply.TEXT_MAX;
}
