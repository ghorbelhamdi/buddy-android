package app.buddy.assistant;

/** Run by tools/skill-text-test.sh. */
public final class SkillTextTest {
    private static int checks, failed;

    private static void check(String what, String md, String name, String description, String body) {
        String[] got = SkillText.frontMatter(md), want = {name, description, body};
        for (int i = 0; i < want.length; i++) {
            checks++;
            if (got[i].equals(want[i])) continue;
            failed++;
            System.out.println("FAIL " + what + ": got '" + got[i] + "', want '" + want[i] + "'");
        }
    }

    /** A header with this description, a key after it, and a body. */
    private static void description(String what, String yaml, String want) {
        check(what, "---\nname: report\ndescription: " + yaml + "\nlicense: MIT\n---\n\nDo it.\n", "report", want, "Do it.");
    }

    public static void main(String[] a) {
        check("plain", "---\nname: weekly-report\ndescription: Writes the week's report\n---\n\n# Steps\n\n1. Look.\n",
                "weekly-report", "Writes the week's report", "# Steps\n\n1. Look.");
        check("description first", "---\ndescription: One\nname: two\n---\nDo it.", "two", "One", "Do it.");
        check("no space after the colon, space before it", "---\nname:two\ndescription : One\n---\nDo it.", "two", "One", "Do it.");
        description("double quotes", "\"Use when: the user asks\"", "Use when: the user asks");
        description("single quotes", "'Use when: the user asks'", "Use when: the user asks");
        description("a colon without quotes", "Use when: the user asks", "Use when: the user asks");
        description("spaces inside", "One.  Two.", "One.  Two.");
        description("quotes inside", "Use for \"reports\" only", "Use for \"reports\" only");

        for (String sign : new String[]{">", "|", ">-", "|-", ">+", "|+", "|2", ">2-", "|-2", "> # folded", ">-  "}) {
            description("block " + sign, sign + "\n  Writes the report.\n  Use when: the user asks.",
                    "Writes the report. Use when: the user asks.");
        }
        description("a block with paragraphs and a list", "|\n  Writes the report.\n\n  - weekly\n    - daily\n",
                "Writes the report. - weekly - daily");
        description("a block indented with a tab", ">\n\tWrites the report.", "Writes the report.");
        description("a block with nothing in it", ">", "");
        description("text that only starts like a block", ">5 files at once", ">5 files at once");
        description("text over several lines", "Writes the report.\n  Use when the user asks.",
                "Writes the report. Use when the user asks.");
        description("text on the next line", "\n  Writes the report.", "Writes the report.");
        description("quotes over several lines", "\"Writes the report.\n  Use when: asked.\"", "Writes the report. Use when: asked.");
        check("a block at the end of the header", "---\nname: report\ndescription: |-\n  Writes the report.\n---\nDo it.",
                "report", "Writes the report.", "Do it.");

        check("an indented name under another key, after", "---\nname: report\ndescription: One\nmetadata:\n  name: other\n"
                + "  description: Two\n---\nDo it.", "report", "One", "Do it.");
        check("an indented name under another key, before", "---\nmetadata:\n  author:\n    name: other\nname: report\n"
                + "description: One\n---\nDo it.", "report", "One", "Do it.");
        check("a name inside a block", "---\nname: report\ndescription: >\n  Fills in\n  name: and more\n---\nDo it.", "report",
                "Fills in name: and more", "Do it.");
        check("only an indented name", "---\nmetadata:\n  name: other\n---\nDo it.", "", "", "Do it.");

        check("no header", "# Steps\n\nname: other\n", "", "", "# Steps\n\nname: other");
        check("a header that never ends", "---\nname: report\n\nDo it.", "", "", "---\nname: report\n\nDo it.");
        check("an empty header", "---\n---\nDo it.", "", "", "Do it.");
        check("no body", "---\nname: report\ndescription: One\n---", "report", "One", "");
        check("empty", "", "", "", "");
        check("a line across the body", "---\nname: report\n---\nOne.\n\n---\n\nTwo.", "report", "", "One.\n\n---\n\nTwo.");

        check("Windows line ends", "---\r\nname: report\r\ndescription: \"One: two\"\r\n---\r\n\r\nDo it.\r\nTwice.\r\n", "report",
                "One: two", "Do it.\nTwice.");
        check("Windows line ends and a block", "---\r\nname: report\r\ndescription: |-\r\n  One.\r\n\r\n  Two.\r\nlicense: MIT\r\n"
                + "---\r\nDo it.\r\n", "report", "One. Two.", "Do it.");
        System.out.println("skill text: " + checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
