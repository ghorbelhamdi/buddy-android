package app.buddy.assistant;

import android.content.Context;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Buddy Code, the Google Play app (app.buddy.code). The full Buddy and Buddy MCP have their own copy of this class
 * with the same members, so shared code can ask which app it is in.
 */
final class Edition {
    static final String NAME = "play";
    static final boolean FULL = false;
    static final boolean PLAY = true;
    static final boolean MCP = false;

    // The ports Buddy Code listens on, on 127.0.0.1 (and the server's also on Tailscale): the full Buddy's plus ten,
    // so both apps can be installed and run side by side.
    /** The server for agents, the helper and the web page (McpServer). */
    static final int PORT = 8775;
    /** The terminal's microphone (MicServer). */
    static final int MIC_PORT = 8776;
    /** SSH into Buddy Code's Linux from Termux (SshServer). */
    static final int SSH_PORT = 8777;
    /** The on-phone engine (OnPhone). */
    static final int ENGINE_PORT = 8782;
    /** The name `ssh` knows Buddy Code's Linux by in Termux: "buddy" stays the full Buddy's. */
    static final String SSH_HOST = "buddy-code";

    /** Buddy's apps (Ids.ours): Buddy Code knows only itself. */
    static final String[] OWN_APPS = {"app.buddy.code"};

    /**
     * CoreService runs only while something needs it, with a notification that says what (CoreService.Why): Google Play
     * wants a foreground service for work the user can see, and none for an app that waits.
     */
    static final boolean ON_DEMAND_SERVICE = true;

    /**
     * This app may download programs that run a model on the phone. Not here: Google Play wants an app's native code in
     * the app itself, so the only engine is the Buddy Engine that comes with it (OnPhone), and there is no Parakeet.
     * The builds leave out the libraries only those programs need, and tools/guard.py checks that the code holds none
     * of their addresses.
     */
    static final boolean DOWNLOADED_NATIVE = false;

    /**
     * Python comes with the tools every agent gets (Account.install): coding is what this app is for, and an agent
     * that finds none spends its first steps on installing it.
     */
    static final boolean PYTHON = true;

    /**
     * The line before the user's own message, where an agent gets Buddy's instructions with it (Linux.command). Both apps'
     * lines are known to what reads old conversations (linux/buddy-run, linux/buddy-hermes.py).
     */
    static final String MSG_MARK = "User message from Buddy:";

    /**
     * What Help opens, and what agents are pointed to: Buddy Code's own guide, and its privacy policy. Pages made from
     * docs/GUIDE-CODE.md and docs/PRIVACY-CODE.md (tools/site_pages.py).
     */
    static final String GUIDE_URL = "https://ghorbelhamdi.github.io/buddy-android/code/guide.html";
    static final String PRIVACY_URL = "https://ghorbelhamdi.github.io/buddy-android/code/privacy.html";
    /**
     * Where Report under a reply sends its report (ReportSheet; report-endpoint/ is what answers there). Google Play
     * wants a Report button in an app with AI chats. Empty, there is none.
     */
    static final String REPORT_URL = "https://buddy-code-reports.ghorbelhamdi.workers.dev";

    /**
     * The certificates of the app that may lend the phone's screen to this one's agents (McpLink), as SHA-256 in 64 hex
     * digits: Buddy's release key. An app without one of them is never bound, whatever it offers.
     */
    static final String[] TOOL_PROVIDER_CERTS = {"5d9ab7ef95182d6e5350e422c1eb402ccda51df3c3f3cc416ec4eb55d1fc9e00"};

    /** Android started the app's process: opened, or woken after a restart of the phone or an update (BuddyApp). */
    static void onAppCreate(BuddyApp a) {
        BuddyCore.start(a); // (the service comes with what needs it: BuddyCore.startSchedules takes what is switched on)
    }

    /** The core is starting: what only this app does then. */
    static void onCoreStart(BuddyCore c) {
        ReportSheet.start(c);
        PairedScreen.start(c);
    }

    /** At the end of the row under a reply in a chat: Report. m: the reply (null: just added to the open chat). */
    static void replyActions(ChatActivity a, Sessions.Session s, Sessions.Msg m, String text, android.widget.LinearLayout row) {
        ReportSheet.addButton(a, s, m, text, row);
    }

    /** Settings → Tools and connections: the row of the app that lends the phone's screen, when there is one. */
    static void toolProviderRow(SetupActivity a, android.widget.LinearLayout card) {
        ScreenAppRow.add(a, card);
    }

    /** SetupActivity got an answer from a screen it started. True: it was that of the row above. */
    static boolean pairResult(SetupActivity a, int code) {
        return ScreenAppRow.result(a, code);
    }

    /** Check Buddy: the same app's row, on the check's thread. */
    static void checkRow(CheckActivity a, java.util.List<CheckActivity.Result> into) {
        ScreenAppRow.check(a, into);
    }

    /**
     * What Approve on the notice of a card for a step on the screen opens: a small screen over the app in front, where the
     * user approves it (Cards.Card.smallScreen). card: its number.
     */
    static android.content.Intent approveIntent(Context c, long card) {
        return ScreenApprovalActivity.intent(c, card);
    }

    /** What only the full Buddy has. */
    static FullFeatures full() {
        return null;
    }

    /**
     * Can agents use the phone's screen now? What a chat asks before steps in other apps matters only then, and only then
     * are agents told of the screen (their instructions, the tools' descriptions and answers). While a session outside
     * Buddy calls that may not use it (Tools.shut), that session is told nothing of it either.
     */
    static boolean screenReady() {
        ScreenLayer s = BuddyCore.get().screen();
        return s != null && s.ready() && Tools.shut(s) == null;
    }

    /** Does this app reach the phone's screen itself? Only then does it decide what agents may do in which app. */
    static boolean localScreen() {
        ScreenLayer s = BuddyCore.get().screen();
        return s != null && s.local();
    }

    /**
     * Settings only the full Buddy has: the bubble and its menu, background mode, what the assistant gesture and live
     * voice do there, its updates, the phone's screen on paired devices. (Those a backup never holds or never changes
     * are in Backup's own lists.)
     */
    private static final Set<String> FULL_ONLY = new HashSet<>(Arrays.asList(
            "bubble", "bubble_hide_in_app", "tap_action", "tap_to_talk", "panel_size", "bx", "by",
            "menu_hinted", "menu_peeks", "menu_tips", "thumb_mini", "thumb_scale", "thumb_x", "thumb_y",
            "bg_default", "bg_mute", "debug_lock", "assist_mode", "assist_unlocked_only", "live_agent", "live_continue",
            "voice_cards", "face_anim", "web_screens", "routines_hidden", "update_notices", "update_checked_at", "update_notified",
            "phone_control_off_listed", "guard_seen"));

    /**
     * A setting in a backup that this app has no use for (Backup.merge); its own value stays, if it has one. That is what
     * only the full Buddy has, and Parakeet as the voice engine: Buddy Code doesn't offer it, so the microphone would
     * only say that it isn't downloaded. An app's mode never counts here: the app that lends the screen has its own.
     */
    static boolean restoreSkips(String key, Object value) {
        return FULL_ONLY.contains(key) || "voice_engine".equals(key) && "parakeet".equals(value)
                || key.startsWith("app_safety_");
    }

    // Buddy Code has no accessibility service: it is never on, and there is nothing to put back.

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

    static boolean accessibilityEnabled(Context c) {
        return false;
    }

    private Edition() {
    }
}
