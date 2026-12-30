package app.buddy.assistant;

import java.util.Objects;

/** Checks ReleaseNotes on a computer: tools/release-notes-test.sh. */
public class ReleaseNotesTest {
    static int bad, n;

    static void is(String what, Object got, Object want) {
        n++;
        if (Objects.equals(got, want)) return;
        bad++;
        System.out.println("FAIL " + what + "\n  got  " + got + "\n  want " + want);
    }

    static String titles(ReleaseNotes r) {
        StringBuilder b = new StringBuilder();
        for (ReleaseNotes.Part p : r.parts) b.append(p.title).append('|');
        return b.toString();
    }

    public static void main(String[] a) {
        ReleaseNotes r = new ReleaseNotes("**A new design.**\n\nThank you all!\n\n\u2753 **Which file?** Take `buddy.apk`.\n\n"
                + "### New\n- **Chats** shows first who waits\n- **New chat:** one tap\n  goes on\n- plain\n  - deeper\n\n"
                + "### Picture\n\n\n### Watch\n\nTalk to [Buddy](https://x.y/z) from it.\nSame paragraph.\n\nNext.\n"
                + "### Fixed ###\n- It `works`\n\n**Full Changelog**: https://g.h/compare");
        is("headline", r.headline, "A new design.");
        is("titles, without the empty one", titles(r), "New|Watch|Fixed|");
        is("names", r.parts.get(0).preview(), "Chats, New chat");
        is("bullets", r.parts.get(0).blocks.size(), 4);
        is("a bullet that goes on", r.parts.get(0).blocks.get(1).text, "**New chat:** one tap goes on");
        is("depth", r.parts.get(0).blocks.get(3).depth, 1);
        is("first words", r.parts.get(1).preview(), "Talk to Buddy from it. Same paragraph.");
        is("paragraphs", r.parts.get(1).blocks.size(), 2);
        is("one bullet", r.parts.get(2).preview(), "It works");
        is("the changelog isn't Fixed's", r.parts.get(2).blocks.size(), 1);
        is("rest", r.rest.blocks.size(), 3);
        is("rest ends with the changelog", r.rest.blocks.get(2).text, "**Full Changelog**: https://g.h/compare");

        r = new ReleaseNotes("**Small fixes.**\n- one\n- two");
        is("no headings: no parts", r.parts.size(), 0);
        is("no headings: no headline", r.headline, "");
        is("no headings: all of it", r.rest.blocks.size(), 3);

        r = new ReleaseNotes("");
        is("nothing", r.parts.size() + r.rest.blocks.size(), 0);

        r = new ReleaseNotes("## Steps\n```\n# not a heading\n- not a bullet\n\nend\n```\nafter\n\n| a | b |\n|---|---|\n| 1 | 2 |");
        is("code stays whole", r.parts.get(0).blocks.get(0).text, "```\n# not a heading\n- not a bullet\n\nend\n```\nafter");
        is("a table is one block", r.parts.get(0).blocks.get(1).text, "| a | b |\n|---|---|\n| 1 | 2 |");
        is("code: one part", r.parts.size(), 1);

        r = new ReleaseNotes("Some words.\n\n## A\nx");
        is("no bold line: no headline", r.headline, "");
        is("its words stay", r.rest.blocks.get(0).text, "Some words.");
        System.out.println(bad == 0 ? "OK " + n : bad + " of " + n + " failed");
        if (bad > 0) System.exit(1);
    }
}
