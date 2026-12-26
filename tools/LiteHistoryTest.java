package app.buddy.assistant;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * LiteHistory (a lite chat's conversation in words only) on a computer, run by tools/lite-history-test.sh. A made-up
 * chat shaped like a real on-phone one: the agent narrates its steps with element ids and coordinates, a task is
 * stopped half way, a question gets a plain answer, a picture comes with a message. What the history must hold: the
 * user's messages and the answers after each task's last step, in order; never a step, a narration, an element id,
 * a note or an error. And its limits: the last exchanges only, oldest out first, said so.
 */
public final class LiteHistoryTest {
    static int n, failed;

    /** With the phone's screen, as the agent was told before there was a choice. */
    static String of(List<LiteHistory.Item> items) {
        return LiteHistory.of(items, true);
    }

    public static void main(String[] args) {
        List<LiteHistory.Item> chat = Arrays.asList(
                user("Find the last message from Sam in Messenger"),
                agent("I'll open Messenger and read the screen first."),
                step("Opened Messenger"),
                step("Read the screen"),
                agent("The chat list shows Sam at [22] (540,616). Tapping it."),
                step("Tapped “Sam”"),
                step("Read the screen"),
                agent("Sam's last message, at 17:02: \"See you at 6 at the station\"."),
                other("Done in 41 s"),
                user("and what did I answer?"),
                step("Read the screen"),
                agent("You answered \"OK, see you then\"."),
                user("What's 12 times 7?"),
                agent("84."),
                user("Open the lofi video on YouTube"),
                agent("Opening YouTube, then the search field [6]."),
                step("Opened YouTube"),
                step("Tapped [6]"),
                step("Stopped"), // (Buddy's Stopped line is a step in the chat: ChatHub hands it as one)
                user("", "IMG_0001.jpg"),
                agent("A cat on a sofa."),
                user("Who won the race yesterday?"),
                agent("Let me look it up."),
                step("Loaded the browser tools"),
                step("Opened example.org/results"),
                step("The engine stopped: connection reset")); // (an error that ended the run: ChatHub hands it as a step)
        String h = of(chat);
        System.out.println("---- synthetic example ----\n" + h + "send it to her\n---------------------------");

        // the words, in order
        String[] want = {"User: Find the last message from Sam in Messenger\n",
                "You: Sam's last message, at 17:02: \"See you at 6 at the station\".\n",
                "User: and what did I answer?\n", "You: You answered \"OK, see you then\".\n",
                "User: What's 12 times 7?\n", "You: 84.\n",
                "User: Open the lofi video on YouTube\n", "You: (no answer: that task ended without one)\n",
                "User: (attached: IMG_0001.jpg; not shown here)\n", "You: A cat on a sofa.\n",
                "User: Who won the race yesterday?\n", "You: (no answer: that task ended without one)\n"};
        int at = 0;
        for (String w : want) {
            int i = h.indexOf(w, at);
            check("in order: " + w.trim(), i >= at);
            if (i >= 0) at = i + w.length();
        }
        check("starts with the header", h.startsWith("[Earlier in this chat, oldest first:"));
        check("says the screens are not here", h.contains("read it again before you act on it"));
        String off = LiteHistory.of(chat, false);
        check("without the screen: only that is left out", !off.contains("screen has changed") && off.contains(
                "don't do them again. Their steps and tool results are not here. Use this to understand")
                && off.substring(off.indexOf("User: ")).equals(h.substring(h.indexOf("User: "))));
        check("says the tasks are done", h.contains("Those tasks are done: don't do them again."));
        check("ends with its end mark", h.endsWith("[End of the earlier conversation. The new message follows.]\n\n"));
        check("none left out", !h.contains("left out"));
        // nothing of the steps: no narration, no element id or coordinates, no step, note or error
        for (String bad : new String[]{"[22]", "[6]", "540,616", "Tapping", "Opening YouTube", "I'll open", "Let me look",
                "Opened", "Tapped", "Read the screen", "Loaded", "example.org", "Done in", "Stopped", "engine", "“"}) {
            check("no \"" + bad + "\"", !h.contains(bad));
        }
        check("no bracketed number at all", !h.matches("(?s).*\\[\\d+\\].*"));

        // a follow-up: "and tomorrow?" after a question the agent answered with steps; the history the new message
        // goes after has that question and its answer, as the last exchange, and nothing of the steps
        String w = of(Arrays.asList(user("What's the weather in Lyon today?"),
                agent("Opening the Weather app, then the city at [4] (200,310)."), step("Opened Weather"),
                step("Read the screen"), agent("Lyon today: sunny, 18°C, rain later.")));
        check("follow-up: the question and answer it refers to, last",
                w.endsWith("User: What's the weather in Lyon today?\nYou: Lyon today: sunny, 18°C, rain later.\n\n"
                        + "[End of the earlier conversation. The new message follows.]\n\n"));
        check("follow-up: no narration", !w.contains("[4]") && !w.contains("200,310") && !w.contains("Opening"));

        // narration cut off by an error, no step between: not an answer
        String er = of(Arrays.asList(user("Call the pharmacy"), agent("Tapping the call button [9]."),
                step("context overflow"), user("ok")));
        check("error: narration before it isn't an answer", !er.contains("[9]")
                && er.contains("User: Call the pharmacy\nYou: (no answer: that task ended without one)\n"));

        // any other error after an answer (a message that couldn't go: ChatHub hands it as OTHER): the answer stands
        String ok = of(Arrays.asList(user("What's 2 + 2?"), agent("4."), other("Accessibility is off")));
        check("other error: the answer stands", ok.contains("User: What's 2 + 2?\nYou: 4.\n") && !ok.contains("Accessibility"));

        // Continue: Buddy's interrupted line, then Continue's message (ChatHub hands it as OTHER): one task, one answer
        String co = of(Arrays.asList(user("Rename the file to notes.txt"), agent("Opening Files [5]."),
                step("Opened Files"), step("Buddy was closed"), other("Continue where you stopped"), step("Read the screen"),
                step("Renamed"), agent("Renamed to notes.txt.")));
        check("continue: one exchange", count(co, "User: ") == 1 && co.contains("User: Rename the file to notes.txt\n"
                + "You: Renamed to notes.txt.\n") && !co.contains("Continue where") && !co.contains("[5]"));

        // a notification rule's run: someone else's message stays out, the answer to it stays
        String ru = of(Arrays.asList(user("hi"), agent("Hello."),
                new LiteHistory.Item(LiteHistory.Kind.RULE, "", "", ""), step("Opened Messages"),
                agent("Drafted a reply to the new message; waiting for your approval."), user("send it")));
        check("rule: its own exchange, the message out", ru.contains("You: Hello.\n\n(A notification rule of the user's ran "
                + "here, on a message someone else sent: that message is left out.)\nYou: Drafted a reply"));
        check("rule: the next message after it", ru.contains("approval.\n\nUser: send it\n"));
        String ru2 = of(Arrays.asList(new LiteHistory.Item(LiteHistory.Kind.RULE, "", "", ""), step("x")));
        check("rule: no answer", ru2.contains("left out.)\nYou: (no answer: that task ended without one)\n"));

        // nothing to say: none
        check("empty chat", of(new ArrayList<>()).isEmpty());
        check("only Buddy's notes", of(Arrays.asList(other("Team on"), step("x"), agent("hi"))).isEmpty());

        // a team: who a message went to, a member's answer
        String t = of(Arrays.asList(new LiteHistory.Item(LiteHistory.Kind.USER, "Leader, Writer", "Draft a note", ""),
                step("team"), new LiteHistory.Item(LiteHistory.Kind.MEMBER, "Writer", "Here is the draft: hello", ""),
                agent("The Writer drafted it.")));
        check("team: to whom", t.contains("User (to Leader, Writer): Draft a note\n"));
        check("team: member", t.contains("Writer (team member): Here is the draft: hello\n"));
        check("team: leader", t.contains("You: The Writer drafted it.\n"));
        String m = of(Arrays.asList(user("Ask the Writer"), step("team"),
                new LiteHistory.Item(LiteHistory.Kind.MEMBER, "Writer", "Done", "")));
        check("team: a member's answer is an answer", m.contains("Writer (team member): Done\n") && !m.contains("no answer"));

        // a note the user added while the agent worked: part of that exchange, the answer after it is the task's
        String nt = of(Arrays.asList(user("Text Sam I'm late"), agent("Opening Messages [3]."), step("Opened"),
                new LiteHistory.Item(LiteHistory.Kind.NOTE, "", "say 10 minutes", ""), other("Added while working"),
                step("Typed"), agent("Sent: \"I'm late, 10 minutes\"."), user("thanks")));
        check("note: in its exchange", nt.contains("User: Text Sam I'm late\nUser (added while you worked): say 10 minutes\n"
                + "You: Sent: \"I'm late, 10 minutes\".\n\nUser: thanks\n"));
        check("note: no exchange of its own", count(nt, "\nUser: ") == 2 && !nt.contains("no answer: that task ended without one)\n\nUser: say"));
        check("note: no narration", !nt.contains("[3]"));
        check("note before any message: out", of(Arrays.asList(
                new LiteHistory.Item(LiteHistory.Kind.NOTE, "", "early", ""), user("hi"), agent("Hello."))).indexOf("early") < 0);

        // two answers after the last step: both, in order
        String two = of(Arrays.asList(user("q"), step("s"), agent("first"), agent("second")));
        check("both final parts", two.contains("You: first\n  second\n"));

        // the limits: the last MAX_EXCHANGES exchanges, said so
        List<LiteHistory.Item> many = new ArrayList<>();
        for (int i = 1; i <= 15; i++) {
            many.add(user("question " + i + "?"));
            many.add(agent("answer " + i + "."));
        }
        String c = of(many);
        check("count cap: oldest out", !c.contains("question 5?") && c.contains("question 6?") && c.contains("question 15?"));
        check("count cap: said", c.contains("(the last 10 of 15 exchanges: the older ones are left out)"));

        // ... and about MAX_CHARS characters: whole exchanges, oldest first; a long message is cut, marked
        List<LiteHistory.Item> big = new ArrayList<>();
        for (int i = 1; i <= 8; i++) {
            big.add(user("long " + i + " " + rep('u', 5000)));
            big.add(agent(rep('a', 5000) + " end of answer " + i));
        }
        String g = of(big);
        check("size cap: within", bytes(g) < LiteHistory.MAX_BYTES + 1000);
        check("size cap: the latest kept", g.contains("long 8 ") && g.contains("end of answer 8"));
        check("size cap: oldest out", !g.contains("long 1 ") && !g.contains("end of answer 1\n"));
        check("size cap: whole exchanges", count(g, "User: ") == count(g, "You: "));
        check("size cap: said", g.contains(" of 8 exchanges: the older ones are left out)"));
        check("cut user keeps its start", g.contains("User: long 8 uuu") && g.contains("u […]\n"));
        check("cut answer keeps its end", g.contains("You: […] aaa") && g.contains("end of answer 8\n"));
        // the cap is in bytes: a script of three bytes a character keeps fewer exchanges
        List<LiteHistory.Item> ko = new ArrayList<>();
        for (int i = 1; i <= 8; i++) {
            ko.add(user("질문 " + i + " " + rep('가', 1500)));
            ko.add(agent(rep('나', 1500) + " 답 " + i));
        }
        String k = of(ko);
        check("byte cap: within", bytes(k) < LiteHistory.MAX_BYTES + 1000 && k.contains("답 8\n"));
        check("byte cap: said", k.contains(" of 8 exchanges: the older ones are left out)"));
        // one exchange bigger than the cap still goes (it's the last one)
        String one = of(Arrays.asList(user(rep('x', 50000)), agent(rep('y', 50000))));
        check("one huge exchange kept, cut", one.contains("User: xxx") && one.length() < 2 * LiteHistory.MAX_MESSAGE + 1000);
        // a cut never splits a character in two
        String emoji = new String(Character.toChars(0x1F600));
        StringBuilder e = new StringBuilder();
        while (e.length() < LiteHistory.MAX_MESSAGE + 10) e.append(emoji);
        String s = of(Arrays.asList(user("x" + e), agent("y" + e)));
        boolean whole = true;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (Character.isHighSurrogate(ch) && (i + 1 >= s.length() || !Character.isLowSurrogate(s.charAt(i + 1)))) whole = false;
            if (Character.isLowSurrogate(ch) && (i == 0 || !Character.isHighSurrogate(s.charAt(i - 1)))) whole = false;
        }
        check("no half characters", whole);

        System.out.println(n + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    static LiteHistory.Item user(String text) {
        return user(text, "");
    }

    static LiteHistory.Item user(String text, String files) {
        return new LiteHistory.Item(LiteHistory.Kind.USER, "", text, files);
    }

    static LiteHistory.Item agent(String text) {
        return new LiteHistory.Item(LiteHistory.Kind.AGENT, "", text, "");
    }

    /** With its text (ChatHub.liteHistory hands none): it must stay out all the same. */
    static LiteHistory.Item step(String text) {
        return new LiteHistory.Item(LiteHistory.Kind.STEP, "", text, "");
    }

    static LiteHistory.Item other(String text) {
        return new LiteHistory.Item(LiteHistory.Kind.OTHER, "", text, "");
    }

    static String rep(char ch, int k) {
        char[] a = new char[k];
        Arrays.fill(a, ch);
        return new String(a);
    }

    static int bytes(String s) {
        return s.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
    }

    static int count(String s, String sub) {
        int k = 0;
        for (int i = s.indexOf(sub); i >= 0; i = s.indexOf(sub, i + 1)) k++;
        return k;
    }

    static void check(String what, boolean ok) {
        n++;
        if (!ok) {
            failed++;
            System.out.println("FAIL " + what);
        }
    }
}
