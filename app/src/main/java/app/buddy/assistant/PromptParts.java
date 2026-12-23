package app.buddy.assistant;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Puts an agent's instructions together from a base text, which every agent gets in every Buddy app (linux/*.md), and
 * the parts that go with what an agent can use right now, such as the phone's screen (ScreenLayer.prompt).
 *
 * A base has a mark at each place a part may fill: {{name}}, or {{name|what stands there without the part}}. A part is
 * a text of blocks: a line [[name]], and below it what goes in at the mark of that name, to the next such line. Where a
 * part has no block for a mark, the mark's own text stays; an empty block takes that text away. A line that is left
 * empty by its marks goes. A block may hold marks of its own, for another part's blocks. What a part's file says before
 * its first block is a note for people and goes nowhere.
 *
 * Plain Java, so that tools/prompt-diff.sh puts the prompts together on a computer just as the phone does.
 */
final class PromptParts {
    private static final Pattern MARK = Pattern.compile("\\{\\{([a-z0-9-]+)(?:\\|(.*?))?\\}\\}");
    private static final Pattern BLOCK = Pattern.compile("^\\[\\[([a-z0-9-]+)\\]\\]$", Pattern.MULTILINE);

    private PromptParts() {
    }

    /** The parts of several files as one, without their notes. */
    static String join(String... files) {
        StringBuilder out = new StringBuilder();
        for (String file : files) {
            Matcher m = BLOCK.matcher(file);
            if (m.find()) out.append(out.length() > 0 ? "\n" : "").append(file, m.start(), file.length());
        }
        return out.toString();
    }

    /** The blocks of a part, by name (null: none; of two with one name the first counts). */
    static Map<String, String> blocks(String part) {
        Map<String, String> out = new HashMap<>();
        Matcher m = BLOCK.matcher(part == null ? "" : part);
        for (boolean more = m.find(); more; ) {
            String name = m.group(1);
            int from = Math.min(m.end() + 1, part.length()); // (from the next line on)
            more = m.find();
            int to = more ? m.start() : part.length(); // (without the line ends before it: the file's, not the text's)
            while (to > from && part.charAt(to - 1) == '\n') to--;
            if (!out.containsKey(name)) out.put(name, part.substring(from, to));
        }
        return out;
    }

    /** The base with each mark filled by its block, or by its own text without one. */
    static String fill(String base, Map<String, String> blocks) {
        StringBuilder out = new StringBuilder();
        String[] lines = base.split("\n", -1);
        boolean first = true;
        for (String line : lines) {
            Matcher m = MARK.matcher(line);
            StringBuilder now = new StringBuilder();
            int at = 0;
            while (m.find()) {
                String name = m.group(1), block = blocks.get(name);
                now.append(line, at, m.start());
                if (block == null) {
                    if (m.group(2) != null) now.append(m.group(2));
                } else {
                    Map<String, String> others = new HashMap<>(blocks);
                    others.remove(name); // (a block that names itself would go on for ever)
                    now.append(fill(block, others));
                }
                at = m.end();
            }
            if (at > 0 && now.append(line, at, line.length()).toString().trim().isEmpty()) continue;
            if (!first) out.append('\n');
            out.append(at > 0 ? now : line);
            first = false;
        }
        return out.toString();
    }

    /** What the parts change in the base: the lines it has with them and doesn't have without them, one after the other. */
    static String added(String base, Map<String, String> with, Map<String, String> without) {
        Set<String> plain = new HashSet<>(java.util.Arrays.asList(fill(base, without).split("\n")));
        List<String> out = new ArrayList<>();
        for (String line : fill(base, with).split("\n")) if (!plain.contains(line)) out.add(line);
        return String.join("\n", out);
    }
}
