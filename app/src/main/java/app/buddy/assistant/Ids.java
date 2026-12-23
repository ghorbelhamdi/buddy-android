package app.buddy.assistant;

/**
 * Which apps are Buddy's own. The full Buddy, Buddy Code and Buddy MCP can be installed side by side, so the screen
 * control must count every one of them as Buddy: an agent must not tap another Buddy app's approval card, allow it
 * without asking, or take its call notification for a phone call. Windows, nodes and notifications carry the
 * application id, which differs per app; the Java package (app.buddy.assistant everywhere) says nothing about it.
 */
final class Ids {
    private Ids() {
    }

    /** Is pkg (a window's, node's, notification's or app's package) one of Buddy's apps (Edition.OWN_APPS)? */
    static boolean ours(CharSequence pkg) {
        if (pkg == null) return false;
        for (String own : Edition.OWN_APPS) {
            if (own.contentEquals(pkg)) return true;
        }
        return false;
    }
}
