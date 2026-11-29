package app.buddy.assistant;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * Text written by others (a web page, a notification, a calendar invite, a command's output) on its way to an agent:
 * kept from passing for Buddy's own words. Buddy marks what comes from the user or from itself with lines such as
 * [BUDDY_USER_UPDATE …]; outside text that carries such a marker has it taken apart, a block of it sits between two
 * lines with a code made for that one prompt, and the user's mid-task messages carry a code only the run was told.
 */
final class Untrusted {
    private Untrusted() {
    }

    /**
     * In a tool's answer, where a real update of the user's goes (Tools.call puts the chat's mark there). Made anew
     * each time Buddy starts: outside text can't hold it.
     */
    static final String MARK = "\u0001" + code() + "\u0001";

    /** Buddy's markers in outside text, taken apart: they no longer read as Buddy's. */
    static String defuse(String s) {
        if (s == null || s.indexOf('[') < 0 && s.indexOf('\u0001') < 0) return s;
        return s.replace(MARK, "").replaceAll("(?i)\\[[\\s\\p{Z}\\p{Cf}]*BUDDY_", "[(not Buddy's) BUDDY-");
    }

    /** A field that is one line (a title, a name): line breaks gone, markers taken apart. */
    static String line(String s) {
        return s == null ? "" : defuse(s.replaceAll("\\s*[\\r\\n\\u2028\\u2029]+\\s*", " ").trim());
    }

    /** Text of several lines under a "- Field:" heading: every further line indented, so none starts a heading of Buddy's. */
    static String block(String s) {
        return s == null ? "" : defuse(s.replaceAll("\\r\\n?|[\\u2028\\u2029]", "\n").trim()).replace("\n", "\n  ");
    }

    /** A code for one prompt's fence: outside text can't know it, so it can't close the fence. */
    static String code() {
        byte[] b = new byte[5];
        new SecureRandom().nextBytes(b);
        StringBuilder t = new StringBuilder();
        for (byte x : b) t.append(String.format("%02x", x));
        return t.toString();
    }

    /** content between two lines that carry the code (see code): "<<<code" and "code>>>". */
    static String fenced(String code, String content) {
        return "<<<" + code + "\n" + (content == null ? "" : content.replace(code, "")) + "\n" + code + ">>>";
    }

    /**
     * Before a chat's run: its update code, the same for the chat every time (its agent's instructions don't change
     * from run to run, so what the agent's service has cached of the chat stays good), put where buddy-run reads it.
     * buddy-run may change the file: a conversation that only got its instructions with its first message (Codex,
     * Antigravity) keeps the code it was told then, and an OpenCode that reads one file for every chat gets none.
     */
    static void arm(android.content.Context c, String chat) {
        if (chat == null) return;
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(("update:" + Prefs.token(c) + ":" + chat).getBytes(StandardCharsets.UTF_8));
            StringBuilder t = new StringBuilder();
            for (int i = 0; i < 3; i++) t.append(String.format("%02x", d[i]));
            java.io.File dir = new java.io.File(Linux.root(c), "root/.buddy/sessions/" + chat);
            dir.mkdirs();
            try (java.io.FileOutputStream o = new java.io.FileOutputStream(new java.io.File(dir, "update-code"))) {
                o.write(t.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception e) { // (no code in its instructions: the plain mark, as before)
            new java.io.File(Linux.root(c), "root/.buddy/sessions/" + chat + "/update-code").delete();
        }
    }

    /** The line that starts a real update of the user's in a tool's answer, for that chat's agent. */
    static String updateMark(String chat) {
        // read from the file each time: it is what the run's agent was told, also for a run that goes on after
        // Buddy's own process was started anew (kept in memory, the code was gone then and the agent, told to trust
        // only the coded line, no longer followed what the user added)
        String c = null;
        android.content.Context app = BuddyApp.context();
        if (chat != null && app != null && chat.matches("[A-Za-z0-9._-]+")) {
            try {
                java.io.File f = new java.io.File(Linux.root(app), "root/.buddy/sessions/" + chat + "/update-code");
                if (f.isFile() && f.length() <= 32) {
                    String t = new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
                    if (t.matches("[a-f0-9]{1,12}")) c = t;
                }
            } catch (Exception ignored) {
            }
        }
        return c == null ? "[BUDDY_USER_UPDATE]" : "[BUDDY_USER_UPDATE " + c + "]";
    }
}
