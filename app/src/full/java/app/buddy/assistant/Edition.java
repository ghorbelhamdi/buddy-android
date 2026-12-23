package app.buddy.assistant;

import android.content.ComponentName;
import android.content.Context;
import android.provider.Settings;
import android.text.TextUtils;

/**
 * The full Buddy (the GitHub and F-Droid builds). Buddy Code and Buddy MCP have their own copy of this class with the
 * same members, so shared code can ask which app it is in; the values are constants, so javac drops the branches
 * an app doesn't take.
 */
final class Edition {
    static final String NAME = "full";
    static final boolean FULL = true;
    static final boolean PLAY = false;
    static final boolean MCP = false;

    // The ports Buddy listens on, on 127.0.0.1 (and the server's also on Tailscale). Each app has its own, so the
    // apps can run side by side; the full Buddy keeps the ports it always had. Constants, so the classes that use them
    // compile exactly as they did when the numbers were written there.
    /** The server for agents, the helper and the web page (McpServer). */
    static final int PORT = 8765;
    /** The terminal's microphone (MicServer). */
    static final int MIC_PORT = 8766;
    /** SSH into Buddy's Linux from Termux (SshServer). */
    static final int SSH_PORT = 8767;
    /** The on-phone engine (OnPhone). */
    static final int ENGINE_PORT = 8772;
    /** The name `ssh` knows Buddy's Linux by in Termux (the Termux command in Settings adds it there). */
    static final String SSH_HOST = "buddy";

    /**
     * Buddy's apps (Ids.ours): their windows are off-limits to agents, none may be allowed without asking, and their
     * calls never pause the phone. Buddy Code's and Buddy MCP's count too, as they can be installed beside this one.
     */
    static final String[] OWN_APPS = {"app.buddy.assistant", "app.buddy.code", "app.buddy.mcp"};

    /** The one of them with the chats the screen's agents answer in: they may bring the user back to it (open_app). */
    static final String CHAT_APP = "app.buddy.assistant";

    /**
     * CoreService runs only while something needs it, with a notification that says what (CoreService.Why). Not here:
     * without phone control the full Buddy keeps its service running, as it always did.
     */
    static final boolean ON_DEMAND_SERVICE = false;

    /**
     * This app may download programs that run a model on the phone (llama.cpp's engine for OnPhone, sherpa-onnx's
     * libraries for Parakeet).
     */
    static final boolean DOWNLOADED_NATIVE = true;

    /**
     * Python comes with the tools every agent gets (Account.install). Not here: only the agents written in it get it.
     */
    static final boolean PYTHON = false;

    /**
     * The line before the user's own message, where an agent gets Buddy's instructions with it (Linux.command). Both apps'
     * lines are known to what reads old conversations (linux/buddy-run, linux/buddy-hermes.py).
     */
    static final String MSG_MARK = "User message from the Buddy bubble:";

    /** What Help opens. */
    static final String GUIDE_URL = Ui.REPO + "/blob/main/docs/GUIDE.md";
    static final String PRIVACY_URL = Ui.REPO + "/blob/main/docs/PRIVACY.md";
    /** Where reports of a reply go: only Buddy Code has them. */
    static final String REPORT_URL = null;

    private static final FullFeatures FULL_FEATURES = new FullFeaturesImpl();

    /** Android started the app's process: opened, or woken after a restart of the phone or an update (BuddyApp). */
    static void onAppCreate(BuddyApp a) {
        restoreAccess(a); // the accessibility service, if Android dropped it and Buddy may put it back
        BuddyCore.start(a);
        ScreenHost.set(new CoreScreenHost(BuddyCore.get())); // the Routines page needs it too, without the service
        if (!Prefs.accessWanted(a)) BuddyCore.get().keepRunning();
        HomeShortcuts.routinesChanged(a); // routine buttons on the home screen: those of deleted routines greyed out
    }

    /** The core is starting: what only this app does then. */
    static void onCoreStart(BuddyCore c) {
        HiddenMute.check(c); // apps an earlier Buddy silenced on a hidden screen are heard again
        // after an update: the earlier version's helper, still running, starts this one's (issue #79)
        c.mainHandler().postDelayed(() -> Background.afterUpdate(c), 5000);
        // update notices: GitHub is asked at most once a day (F-Droid updates its build itself)
        if (!Flavor.FDROID) {
            c.mainHandler().postDelayed(new Runnable() {
                @Override
                public void run() {
                    full().sideload().maybeCheck(c);
                    c.mainHandler().postDelayed(this, 6 * 3600_000L);
                }
            }, 20_000);
        }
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
     * user approves it (Cards.Card.smallScreen). card: its number. Null: a notice approves by itself here, as no other
     * app lends the screen.
     */
    static android.content.Intent approveIntent(Context c, long card) {
        return null;
    }

    /** What only the full Buddy has; null in the other apps. */
    static FullFeatures full() {
        return FULL_FEATURES;
    }

    // Here phone control's service is the layer. A screen of Buddy's asks these only where the constant FULL doesn't answer
    // already.

    /**
     * Can agents use the phone's screen now? What a chat asks before steps in other apps matters only then, and only then
     * are agents told of the screen (their instructions, the tools' descriptions and answers).
     */
    static boolean screenReady() {
        ScreenLayer s = BuddyCore.get().screen();
        return s != null && s.ready();
    }

    /** Does this app reach the phone's screen itself? Only then does it decide what agents may do in which app. */
    static boolean localScreen() {
        ScreenLayer s = BuddyCore.get().screen();
        return s != null && s.local();
    }

    /** A setting in a backup that this app has no use for (Backup.merge): the full Buddy takes them all. */
    static boolean restoreSkips(String key, Object value) {
        return false;
    }

    // Phone control's accessibility service, for the core, which doesn't name it. What each does: see BuddyService.

    /** Puts the service back in Android's list when Android dropped it and Buddy may. True: it connects in a moment. */
    static boolean restoreAccess(Context c) {
        return BuddyService.restoreAccess(c);
    }

    /** The same; requested: the user just asked for the service, so it comes back even after an Off of theirs. */
    static boolean restoreAccess(Context c, boolean requested) {
        return BuddyService.restoreAccess(c, requested);
    }

    /** The service was just put back, or background mode's helper is being asked to: it may connect in a moment. */
    static boolean accessRestoring() {
        return BuddyService.accessRestoring();
    }

    /** Why Buddy didn't put the service back by itself, in English, or null: for Check Buddy's report. */
    static String notRestored() {
        return BuddyService.notRestored();
    }

    /** The user switches phone control off. */
    static void turnOff(Context c) {
        BuddyService.turnOff(c);
    }

    /** An Off saved while Android still listed the service: does it still stand? Watched while it does. */
    static void checkOffList(Context c) {
        BuddyService.checkOffList(c);
    }

    /**
     * Is Buddy's accessibility service on? The service being connected says so by itself; before it has connected,
     * the setting that names the enabled services does. Some systems (seen on a custom Android 17 ROM, issue #41)
     * don't let an app read that setting, and Buddy then kept asking for a switch that was on already.
     */
    static boolean accessibilityEnabled(Context c) {
        if (BuddyService.get() != null) return true;
        ComponentName me = new ComponentName(c, BuddyService.class);
        String enabled = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null) return false;
        TextUtils.SimpleStringSplitter s = new TextUtils.SimpleStringSplitter(':');
        s.setString(enabled);
        while (s.hasNext()) {
            if (me.equals(ComponentName.unflattenFromString(s.next()))) return true;
        }
        return false;
    }

    private Edition() {
    }
}
