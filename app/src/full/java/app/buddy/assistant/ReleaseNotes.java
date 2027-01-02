package app.buddy.assistant;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A release's notes, in Markdown without HTML, cut into the rows of the update sheet: one for each heading that has
 * something under it. Any notes work: without headings they are one plain part. Plain Java, so tools/release-notes-test.sh
 * runs it on a computer.
 */
final class ReleaseNotes {
    /** A bullet (its words, and how deep it is) or other text, in Markdown. */
    static final class Block {
        final boolean bullet;
        final int depth;
        String text;

        Block(boolean bullet, int depth, String text) {
            this.bullet = bullet;
            this.depth = depth;
            this.text = text;
        }
    }

    static final class Part {
        /** The heading, without its Markdown; null for what comes before the first one. */
        final String title;
        final List<Block> blocks = new ArrayList<>();

        Part(String title) {
            this.title = title;
        }

        /** The row's grey line while it is shut: what its bullets begin with in bold, or else the first thing it says. */
        String preview() {
            StringBuilder names = new StringBuilder();
            int n = 0;
            for (Block b : blocks) {
                Matcher m = NAME.matcher(b.text);
                if (!b.bullet || !m.find()) continue;
                String name = plain(m.group(1)).replaceAll("[:.,\\s]+$", "");
                if (name.isEmpty()) continue;
                names.append(n++ > 0 ? ", " : "").append(name);
            }
            if (n > 1) return names.toString();
            for (Block b : blocks) {
                String s = plain(b.text).replaceAll("\\s+", " ").trim();
                if (!s.isEmpty()) return s;
            }
            return "";
        }
    }

    private static final Pattern HEADING = Pattern.compile("#{1,6}\\s+(.*?)\\s*#*\\s*"),
            BULLET = Pattern.compile("(\\s*)[-*+]\\s+(.*)"),
            NAME = Pattern.compile("^\\*\\*(.+?)\\*\\*"),
            BOLD_LINE = Pattern.compile("\\*\\*([^*]+)\\*\\*");

    /** The bold line the notes open with, when parts follow it; "" for none. */
    final String headline;
    /** One for each heading with something under it, in order. Empty when the notes have no headings. */
    final List<Part> parts = new ArrayList<>();
    /** What stands before the first heading (without the headline), and the closing link to all changes. */
    final Part rest = new Part(null);

    ReleaseNotes(String markdown) {
        Part at = rest;
        boolean code = false;
        for (String line : markdown.replace("\r", "").split("\n", -1)) {
            Matcher m;
            boolean fence = line.trim().startsWith("```");
            if (!code && !fence && (m = HEADING.matcher(line)).matches()) {
                at = new Part(plain(m.group(1)).trim());
                parts.add(at);
            } else if (!code && !fence && line.trim().startsWith("**Full Changelog**")) {
                add(rest, new Block(false, 0, line.trim()));
            } else if (!code && !fence && (m = BULLET.matcher(line)).matches() && !m.group(2).trim().isEmpty()) {
                add(at, new Block(true, Math.min(3, m.group(1).replace("\t", "  ").length() / 2), m.group(2).trim()));
            } else {
                Block last = at.blocks.isEmpty() ? null : at.blocks.get(at.blocks.size() - 1);
                if (last != null && last.bullet && !code && !fence && !line.trim().isEmpty() && !closed) last.text += " " + line.trim();
                else if (last != null && !last.bullet && !(closed && !code)) last.text += "\n" + line;
                else if (!line.trim().isEmpty()) add(at, new Block(false, 0, line));
            }
            if (fence) code = !code;
            closed = line.trim().isEmpty() && !code;
        }
        for (Block b : rest.blocks) b.text = b.text.replaceAll("\\s+$", "");
        for (Part p : parts) for (Block b : p.blocks) b.text = b.text.replaceAll("\\s+$", "");
        parts.removeIf(p -> p.preview().isEmpty()); // (a heading over a picture alone)
        String first = "";
        if (!parts.isEmpty() && !rest.blocks.isEmpty() && !rest.blocks.get(0).bullet) {
            Matcher m = BOLD_LINE.matcher(rest.blocks.get(0).text.trim());
            if (m.matches()) {
                first = plain(m.group(1)).trim();
                rest.blocks.remove(0);
            }
        }
        headline = first;
    }

    /** The line before was empty: what follows is a paragraph of its own. */
    private boolean closed;

    private static void add(Part p, Block b) {
        p.blocks.add(b);
    }

    /** The words of a line without its Markdown. */
    static String plain(String s) {
        return s.replaceAll("!\\[[^\\]]*\\]\\([^)]*\\)", "").replaceAll("`([^`]+)`", "$1")
                .replaceAll("\\[([^\\[\\]]+)\\]\\([^)]*\\)", "$1").replace("**", "");
    }
}
