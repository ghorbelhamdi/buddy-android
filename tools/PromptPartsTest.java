package app.buddy.assistant;

import java.util.HashMap;
import java.util.Map;

/** PromptParts' rules on small texts. The prompts themselves: tools/prompt-diff.sh. */
final class PromptPartsTest {
    private static int n, failed;

    private static void check(String what, String got, String want) {
        n++;
        if (got.equals(want)) return;
        failed++;
        System.out.println("FAIL " + what + ": got <" + got + ">, expected <" + want + ">");
    }

    public static void main(String[] args) {
        String base = "You are {{who|an app}}. {{what}}\n{{more}}\n\n- See {{where|the chat}}{{also}}.\n{{end|- Done.}}\n";
        Map<String, String> none = new HashMap<>();
        check("without a part the marks' own texts stay, and a line left empty goes",
                PromptParts.fill(base, none), "You are an app. \n\n- See the chat.\n- Done.\n");

        String part = "A note, with a [[name]] in it.\n\n[[who]]\na bubble\n\n[[what]]\nIt {{how|helps}}.\n\n[[more]]\n- One\n- Two\n"
                + "\n[[also]]\n, and more\n\n[[end]]\n\n[[unused]]\nx\n";
        Map<String, String> with = PromptParts.blocks(part);
        check("a block's lines, without the empty ones after it", with.get("more"), "- One\n- Two");
        check("an empty block", with.get("end"), "");
        check("a note names no block", String.valueOf(with.get("name")), "null");
        check("blocks fill their marks, an empty one takes the line away",
                PromptParts.fill(base, with), "You are a bubble. It helps.\n- One\n- Two\n\n- See the chat, and more.\n");

        // two files: the second's note is nobody's text, and its blocks go into the first's marks
        String both = PromptParts.join(part, "Another note.\n\n[[how]]\nhelps {{whom|you}}\n");
        check("a file's note goes nowhere", both.contains("note") ? both : "", "");
        check("a mark within a block", PromptParts.fill("{{what}}", PromptParts.blocks(both)), "It helps you.");
        check("of two blocks with one name the first counts",
                PromptParts.fill("{{a}}", PromptParts.blocks("[[a]]\n1\n[[a]]\n2\n")), "1");
        check("a block that names itself ends", PromptParts.fill("{{a}}", PromptParts.blocks("[[a]]\nx{{a|y}}\n")), "xy");
        check("no part", PromptParts.blocks(null).toString(), "{}");
        check("nothing after the last block's name", PromptParts.blocks("[[a]]").toString(), "{a=}");

        check("what a part adds: the lines that change", PromptParts.added(base, with, none),
                "You are a bubble. It helps.\n- One\n- Two\n- See the chat, and more.");
        check("a part that changes nothing adds nothing", PromptParts.added(base, PromptParts.blocks("[[unused]]\nx\n"), none), "");
        check("braces and brackets of the text's own stay",
                PromptParts.fill("[{\"ref\": 4}, {\"a\": {}}] {disabled} [[x]]\n", with), "[{\"ref\": 4}, {\"a\": {}}] {disabled} [[x]]\n");
        System.out.println(n + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
