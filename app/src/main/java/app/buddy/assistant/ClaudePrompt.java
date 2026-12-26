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
        // Only what's between the box's two rules. A long text makes the box scroll ("↑ 1
        // more" in its top rule) and hides its ❯ line: the last ❯ on screen was then the "/voice hold" command above,
        // read as the words, and the dictation was lost.
        int bottom = -1, top = -1;
        for (int i = lines.length - 1; i >= 0; i--) {
            if (!rule(lines[i])) continue;
            if (bottom < 0) bottom = i;
            else {
                top = i;
                break;
            }
        }
        StringBuilder sb = new StringBuilder();
        if (top >= 0) {
            for (int i = top + 1; i < bottom; i++) {
                String ln = lines[i];
                int m = ln.indexOf('❯');
                sb.append(' ').append((m >= 0 ? ln.substring(m + 1) : ln).trim());
            }
        } else { // no box drawn (yet): as before, from the last ❯
            int start = -1;
            for (int i = lines.length - 1; i >= 0; i--) {
                if (lines[i].contains("❯")) {
                    start = i;
                    break;
                }
            }
            if (start < 0) return "";
            sb.append(lines[start].substring(lines[start].indexOf('❯') + 1));
            for (int i = start + 1; i < lines.length; i++) {
                String ln = lines[i];
                if (ln.trim().startsWith("─") || ln.trim().isEmpty()) break;
                sb.append(' ').append(ln.trim());
            }
        }
        String t = sb.toString();
        if (t.contains("ALSA lib") || t.contains("keep holding")) return ""; // a status or error line, not words
        // While it records, Claude Code draws the microphone's loudness where the cursor is: one of ▁▂▃▄▅▆▇█, changing
        // many times a second. Read as a word, it ended the listening with nothing said, and with noise around it kept
        // "the words" changing, so the chosen pause never came (issue #118).
        t = t.replaceAll("[\u2581-\u2588]", " ");
        return t.replaceAll("\\s+", " ").trim();
    }

    /**
     * The screen without what's inside the input box (Claude Code's own status lines), so the
     * user's words ("transcribing", "listening"...) are never taken for its status.
     */
    static String outsideBox(String screen) {
        String[] lines = screen.split("\n");
        int bottom = -1, top = -1;
        for (int i = lines.length - 1; i >= 0; i--) {
            if (!rule(lines[i])) continue;
            if (bottom < 0) bottom = i;
            else {
                top = i;
                break;
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            if (top >= 0 && i > top && i < bottom) continue;
            if (top < 0 && lines[i].contains("❯")) continue; // (no box: at least not the prompt's line)
            sb.append(lines[i]).append('\n');
        }
        return sb.toString();
    }

    /** "/voice hold" was sent waited ms ago: is it still too early to hold the key? */
    static boolean voiceStarting(String screen, long waited) {
        // Never sooner than the fixed wait there was, and never much longer: a later Claude Code may word it differently
        return waited < 1500 || waited < 6000 && !voiceOn(screen);
    }

    /** Claude Code says that its voice mode is on: its answer to "/voice hold", or its hint about the key. */
    static boolean voiceOn(String screen) {
        String s = outsideBox(screen).toLowerCase(java.util.Locale.ROOT);
        return s.contains("turned on voice mode") || s.contains("hold space to record");
    }

    /** One of the input box's rules: a line of ─, the top one maybe with "↑ 1 more" in it. */
    private static boolean rule(String line) {
        return line.trim().startsWith("───");
    }
}
