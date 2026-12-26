package app.buddy.assistant;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What third_party/README.md says, for the licences sheet: its table as a list, its paragraphs as plain text. */
final class ThirdParty {
    /** One component Buddy brings along. Anything the README doesn't say is "". */
    static final class Part {
        String name = "", version = "", licence = "", url = "", file = "";
    }

    private static final Pattern FILE = Pattern.compile("\\(([\\w.-]+-LICENSE\\.txt)\\)");
    private static final Pattern URL = Pattern.compile("https?://[^\\s)|]+");
    private static final Pattern LINK = Pattern.compile("\\[([^\\]]*)\\]\\([^)]*\\)");

    /** The rows of the table: file in the APK | component | version | licence | source. */
    static List<Part> parts(String readme) {
        List<Part> out = new ArrayList<>();
        for (String line : readme.split("\n")) {
            if (!line.startsWith("|")) continue;
            String[] cell = line.substring(1).split("\\|");
            if (cell.length < 5 || cell[0].startsWith("-")) continue; // (the line under the headings)
            Matcher file = FILE.matcher(cell[3]), url = URL.matcher(cell[4]);
            if (!file.find()) continue; // (the headings)
            Part p = new Part();
            p.name = plain(cell[1].replaceAll("\\(\\[[^\\]]*\\]\\([^)]*\\)\\)", ""));
            p.version = plain(cell[2]);
            p.licence = plain(cell[3].replaceAll("\\s*\\(\\[texts?\\]\\([^)]*\\)\\)", ""));
            p.file = file.group(1);
            if (url.find()) p.url = url.group();
            out.add(p);
        }
        return out;
    }

    /** The text around the table, each paragraph on one line, without its Markdown. */
    static List<String> notes(String readme) {
        List<String> out = new ArrayList<>();
        for (String part : readme.split("\n\\s*\n")) {
            if (part.startsWith("|") || part.startsWith("#") || part.trim().isEmpty()) continue;
            out.add(plain(part));
        }
        return out;
    }

    private static String plain(String s) {
        return LINK.matcher(s).replaceAll("$1").replace("**", "").replace("`", "").replaceAll("\\s+", " ").replace(" ,", ",").trim();
    }

    private ThirdParty() {
    }
}
