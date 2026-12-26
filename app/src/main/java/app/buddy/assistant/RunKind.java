package app.buddy.assistant;

/**
 * For whom a chat's run works, kept with the run's token (McpServer.grant): what it may use goes by the run, so it is
 * the same after Buddy restarts, and ends with that run, not with the chat, which the user may carry on by hand.
 * Plain Java that names no other class of Buddy, so tools/run-kind-test.sh runs it on a computer.
 */
final class RunKind {
    private RunKind() {
    }

    /**
     * The user's own message, a scheduled task and the like; a notification rule's run; and "Check again" in a rule's
     * chat: the user started it and is there, so their approval settings apply, but what it reads are other people's
     * messages, as in a rule's run.
     */
    static final String OWN = "", RULE = "rule", CHECK = "check";

    /** args: the helper's (ChatHub.send); live: a rule's run was just begun in the chat (Triggers.start). */
    static String of(String[] args, boolean live) {
        return args.length > 3 && "ask".equals(args[0]) && "rule".equals(args[3]) ? live ? RULE : CHECK : OWN;
    }

    /** Does it work over other people's messages? Then the tools that reach the user's things or the web are off. */
    static boolean others(String kind) {
        return RULE.equals(kind) || CHECK.equals(kind);
    }

    /** A run as it is saved: its chat, when it began and its kind. One saved before there were kinds has none. */
    static String save(String chat, long at, String kind) {
        return chat + "|" + at + (OWN.equals(kind) ? "" : "|" + kind);
    }

    static String chat(String saved) {
        return part(saved, 0);
    }

    static long at(String saved) {
        try {
            return Long.parseLong(part(saved, 1));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    static String kind(String saved) {
        return part(saved, 2);
    }

    private static String part(String saved, int i) {
        String[] p = saved.split("\\|", 3);
        return i < p.length ? p[i] : "";
    }
}
