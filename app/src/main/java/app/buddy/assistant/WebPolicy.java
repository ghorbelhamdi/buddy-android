package app.buddy.assistant;

/** Compare the phone's choices before asking for a change from the page. */
final class WebPolicy {
    private WebPolicy() {
    }

    /**
     * Does a request's Host name the phone as its owner would: by its Tailscale address, or by the name Tailscale gives it
     * (one word, or under ts.net)? Any other name is somebody else's that leads here.
     */
    static boolean phoneHost(String host, String address, int port) {
        if (host == null || !host.endsWith(":" + port)) return false;
        String h = host.substring(0, host.length() - (":" + port).length()).toLowerCase(java.util.Locale.ROOT);
        return h.equals(address) || h.matches("[a-z0-9-]*[a-z-][a-z0-9-]*") || h.matches("([a-z0-9-]+\\.)+ts\\.net\\.?");
    }

    private static final java.util.Set<String> AGENT_FOLDERS = new java.util.HashSet<>(java.util.Arrays.asList(".claude", ".codex",
            ".opencode", ".grok", ".muse", ".vibe", ".pi", ".copilot", ".gemini", ".agents", ".agent", "_agents", "_agent"));
    private static final java.util.Set<String> AGENT_FILES = new java.util.HashSet<>(java.util.Arrays.asList(".mcp.json",
            "opencode.json", "opencode.jsonc"));

    /** Is this file or folder part of an agent's settings in a project? They can start commands: set on the phone only. */
    static boolean agentSetting(String path) {
        for (String part : path.split("/")) if (AGENT_FOLDERS.contains(part)) return true;
        return AGENT_FILES.contains(path.substring(path.lastIndexOf('/') + 1));
    }

    static boolean weaker(String old, String next, String strict, String middle, String loose) {
        java.util.List<String> modes = java.util.Arrays.asList(strict, middle, loose);
        int a = modes.indexOf(old), b = modes.indexOf(next);
        return a < 0 || b < 0 || b > a;
    }

    /** Start at a turn boundary when possible. A single long run may need more than one page. */
    static int pageStart(int end, int max, java.util.function.IntPredicate startsTurn) {
        if (end <= max) return 0;
        int first = end - max;
        for (int i = first; i < end; i++) if (startsTurn.test(i)) return i;
        return first;
    }

    static boolean moreTimes(int oldDays, int[] oldMinutes, int days, int[] minutes) {
        if ((days & ~oldDays) != 0) return true;
        for (int minute : minutes) {
            boolean had = false;
            for (int old : oldMinutes) if (old == minute) had = true;
            if (!had) return true;
        }
        return false;
    }

    static boolean rule(String old, String next, int seconds, int newSeconds, int limit, int newLimit) {
        return weaker(old, next, "ask", "countdown", "now")
                || "countdown".equals(old) && "countdown".equals(next) && newSeconds < seconds
                || limit != 0 && (newLimit == 0 || newLimit > limit);
    }
}
