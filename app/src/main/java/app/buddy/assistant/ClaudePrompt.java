package app.buddy.assistant;

/**
 * Reads the words out of Claude Code's screen while it takes dictation (ClaudeDictation). Plain Java
 * (tools/voice-test.sh runs it on a computer).
 */
final class ClaudePrompt {
    private ClaudePrompt() {
    }

    /** Text in Claude Code's input box (after the ❯ prompt, up to the box's bottom rule). */
    static String text(String screen) {
        String[] lines = screen.split("\n");
        int start = -1;
        for (int i = lines.length - 1; i >= 0; i--) {
            if (lines[i].contains("❯")) {
                start = i;
                break;
            }
        }
        if (start < 0) return "";
        StringBuilder sb = new StringBuilder(lines[start].substring(lines[start].indexOf('❯') + 1));
        for (int i = start + 1; i < lines.length; i++) {
            String ln = lines[i];
            if (ln.trim().startsWith("─") || ln.trim().isEmpty()) break;
            sb.append(' ').append(ln.trim());
        }
        String t = sb.toString();
        if (t.contains("ALSA lib") || t.contains("keep holding")) return ""; // a status or error line, not words
        // While it records, Claude Code draws the microphone's loudness where the cursor is: one of ▁▂▃▄▅▆▇█, changing
        // many times a second. Read as a word, it ended the listening with nothing said, and with noise around it kept
        // "the words" changing, so the chosen pause never came (issue #118).
        t = t.replaceAll("[\u2581-\u2588]", " ");
        return t.replaceAll("\\s+", " ").trim();
    }
}
