package app.buddy.assistant;

import java.util.regex.Pattern;

/** The text of a skill's SKILL.md: a header in YAML between two --- lines, then the instructions. */
final class SkillText {
    /** "description: >" or "|-": the text follows, indented, on the lines below. */
    private static final Pattern BLOCK = Pattern.compile("[>|][-+1-9]{0,2}(\\s+#.*)?");

    private SkillText() {
    }

    /** {name, description, body} of a SKILL.md ("" for what's missing). */
    static String[] frontMatter(String md) {
        md = md.replace("\r\n", "\n");
        String name = "", desc = "", body = md;
        if (md.startsWith("---")) {
            int end = md.indexOf("\n---", 3);
            if (end > 0) {
                String[] lines = md.substring(3, end).split("\n");
                for (int i = 0; i < lines.length; i++) {
                    int colon = lines[i].indexOf(':');
                    if (colon < 0 || under(lines[i])) continue;
                    String k = lines[i].substring(0, colon).trim(), v = lines[i].substring(colon + 1).trim();
                    // An indented line belongs to the key above it: more of its text, or keys of its own, which are not
                    // the skill's name or description.
                    StringBuilder text = new StringBuilder(BLOCK.matcher(v).matches() ? "" : v);
                    while (i + 1 < lines.length && under(lines[i + 1])) {
                        String more = lines[++i].trim();
                        if (!more.isEmpty()) text.append(' ').append(more);
                    }
                    v = unquote(text.toString().trim());
                    if (k.equals("name")) name = v;
                    else if (k.equals("description")) desc = v;
                }
                int nl = md.indexOf('\n', end + 4);
                body = nl < 0 ? "" : md.substring(nl + 1);
            }
        }
        return new String[]{name, desc, body.trim()};
    }

    private static boolean under(String line) {
        return line.isEmpty() || Character.isWhitespace(line.charAt(0));
    }

    private static String unquote(String v) {
        if (v.length() >= 2 && (v.startsWith("\"") && v.endsWith("\"") || v.startsWith("'") && v.endsWith("'"))) {
            return v.substring(1, v.length() - 1);
        }
        return v;
    }
}
