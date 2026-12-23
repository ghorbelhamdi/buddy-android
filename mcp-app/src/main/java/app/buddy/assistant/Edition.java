package app.buddy.assistant;

import android.content.Context;
import android.os.Process;
import android.os.SystemClock;

/**
 * Buddy MCP, the companion app that lends the phone's screen to Buddy Code (app.buddy.mcp). The full Buddy and Buddy
 * Code have their own copy of this class with the same members, so shared code can ask which app it is in.
 */
final class Edition {
    static final String NAME = "mcp";
    static final boolean FULL = false;
    static final boolean PLAY = false;
    static final boolean MCP = true;

    // Buddy MCP starts none of the shared code's servers (its manifest declares none of them). The ports are still
    // set apart from the other apps' ones, so that a mistake there could never take one of theirs.
    /** The server for agents, the helper and the web page (McpServer). */
    static final int PORT = 8785;
    /** The terminal's microphone (MicServer). */
    static final int MIC_PORT = 8786;
    /** SSH into Buddy's Linux from Termux (SshServer). */
    static final int SSH_PORT = 8787;
    /** The on-phone engine (OnPhone). */
    static final int ENGINE_PORT = 8788;
    /** The name `ssh` would know this app's Linux by in Termux (Buddy MCP has no Linux). */
    static final String SSH_HOST = "buddy-mcp";

    /**
     * Buddy's apps (Ids.ours): their windows are off-limits to agents, Buddy Code's approval cards included, and none
     * may be allowed without asking.
     */
    static final String[] OWN_APPS = {"app.buddy.assistant", "app.buddy.code", "app.buddy.mcp"};

    /** The one of them with the chats the screen's agents answer in: they may bring the user back to it (open_app). */
    static final String CHAT_APP = "app.buddy.code";

    /**
     * The SHA-256 of the certificate Google Play signs Buddy Code with, as 64 hex digits, from Play Console (App signing).
     * This is the one Android 16 and lower see: Play Console lists it under "Previous app signing keys". Without it Buddy
     * MCP wouldn't know the Buddy Code from Google Play (`tools/guard.py mcp --release` checks that it is here).
     */
    static final String PLAY_CERT = "78c82463552d13d8f16a4dfb704ea56c081196b27e5a1e5b5687b80b5d143503";

    /** The pair Google Play signs with for Android 17 and newer (APK signature scheme v3.2): classical, post-quantum. */
    static final String PLAY_CERT_17 = "916fa1664df7eaf84099605f39f4fef0d3ce9a2115fdefe4291fb1ca249a1267";
    static final String PLAY_CERT_17_PQ = "c8075044c75e558b4284d5aa9c168680af6c1c54270b8df0218156b2a2e101c6";

    /**
     * The apps whose agents may use the screen once the user allows it: the package, then the SHA-256 of each signing
     * certificate it may have (CallerRules): Buddy's release key, and what Google Play signs Buddy Code with.
     */
    static final String[][] KNOWN_CLIENTS = {
            {"app.buddy.code", "5d9ab7ef95182d6e5350e422c1eb402ccda51df3c3f3cc416ec4eb55d1fc9e00", PLAY_CERT,
                    PLAY_CERT_17, PLAY_CERT_17_PQ},
    };

    /** CoreService runs only while something needs it (CoreService.Why). Buddy MCP never starts it. */
    static final boolean ON_DEMAND_SERVICE = false;

    /** This app may download programs that run a model on the phone. Buddy MCP runs no models. */
    static final boolean DOWNLOADED_NATIVE = false;

    /**
     * Python comes with the tools every agent gets (Account.install). Buddy MCP installs no agents.
     */
    static final boolean PYTHON = false;

    /** The line before the user's own message, where an agent gets Buddy's instructions with it (none runs in Buddy MCP). */
    static final String MSG_MARK = "User message from Buddy:";

    /** What Help and Privacy policy open, under About: Buddy MCP's own, as the full Buddy's tell of another app. */
    static final String GUIDE_URL = Ui.REPO + "/blob/main/docs/MCP-PAIRING.md";
    static final String PRIVACY_URL = Ui.REPO + "/blob/main/docs/PRIVACY-MCP.md";
    /** Where reports of a reply go: only Buddy Code has them. */
    static final String REPORT_URL = null;

    /**
     * Android started the app's process: its screen was opened, or its accessibility service is on. Nothing of the shared
     * code's core starts here (asking for it throws, see BuddyCore.get), so what the screen layer needs is set up apart.
     */
    static void onAppCreate(BuddyApp a) {
        RunControl.Clock clock = new McpScreenHost.MainClock();
        RunControl.setClock(clock);
        McpScreenHost host = new McpScreenHost(a, clock);
        ScreenHost.set(host);
        RunControl.addListener(host.control);
        Theme.load(a); // the outlines over other apps use the colours too, with none of the app's screens open
    }

    /** The core is starting: what only this app does then. */
    static void onCoreStart(BuddyCore c) {
    }

    /** More buttons at the end of the row under a reply in a chat: only Buddy Code has one (Report). */
    static void replyActions(ChatActivity a, Sessions.Session s, Sessions.Msg m, String text, android.widget.LinearLayout row) {
    }

    // The app that lends the phone's screen to agents: only Buddy Code looks for one.

    static void toolProviderRow(SetupActivity a, android.widget.LinearLayout card) {
    }

    static boolean pairResult(SetupActivity a, int code) {
        return false;
    }

    static void checkRow(CheckActivity a, java.util.List<CheckActivity.Result> into) {
    }

    /**
     * What Approve on the notice of a card for a step on the screen opens: a small screen over the app in front, where the
     * user approves it (Cards.Card.smallScreen). card: its number. Null: there are no such cards here.
     */
    static android.content.Intent approveIntent(Context c, long card) {
        return null;
    }

    /** What only the full Buddy has. */
    static FullFeatures full() {
        return null;
    }

    // The shared code's questions about Buddy's core, which doesn't run in Buddy MCP.

    static boolean screenReady() {
        return false;
    }

    static boolean localScreen() {
        return false;
    }

    static boolean restoreSkips(String key, Object value) {
        return false;
    }

    // The shared code's questions about the app's accessibility service. Only the user switches this app's on or off.

    static boolean restoreAccess(Context c) {
        return false;
    }

    static boolean restoreAccess(Context c, boolean requested) {
        return false;
    }

    static boolean accessRestoring() {
        return false;
    }

    static String notRestored() {
        return null;
    }

    static void turnOff(Context c) {
    }

    static void checkOffList(Context c) {
    }

    /**
     * Is this app's accessibility service on? Connected, it says so by itself; while the app has only just started,
     * Android's setting does. After that a service that is on there and not connected doesn't work.
     */
    static boolean accessibilityEnabled(Context c) {
        return ScreenService.get() != null || starting() && McpAccessService.listed(c, c.getPackageName());
    }

    /** Android connects the service soon after it started the app. */
    private static boolean starting() {
        return SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime() < McpScreenHost.STARTS_MS;
    }

    private Edition() {
    }
}
