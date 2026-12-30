package app.buddy.assistant;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.os.Handler;

import org.json.JSONObject;

import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * What the screen layer needs of the app it runs in: the user's yes and no, the calling chat, Stop, and the hidden
 * screens. The screen's own classes name this, ScreenCall and ScreenService only, never Buddy's core or its chats, so
 * that an app with nothing but the screen can carry them (tools/boundary.sh). Asked on the tool's own thread, unless it
 * says otherwise.
 */
interface ScreenHost {
    /** Keeps the one of this app. */
    final class One {
        private static volatile ScreenHost host;

        private One() {
        }
    }

    /** The app's one host (any thread). There from the start of the process, with or without the accessibility service. */
    static ScreenHost get() {
        return One.host;
    }

    /** Edition.onAppCreate sets it, before any screen of the app opens and before its service connects. */
    static void set(ScreenHost host) {
        One.host = host;
    }

    /** For resources, settings and Android's services (any thread). */
    Context context();

    /** The main thread. */
    Handler main();

    // ------------------------------------------------------------------ asking the user

    /** Has a risky action decided: null, it may go ahead; else what the agent is told. Waits for the user on a card. */
    String approve(Risk r, ScreenCall c) throws InterruptedException;

    /** Puts a question on a card and waits: "ANSWER: “…”" with the option picked, or what else became of it. */
    String ask(ScreenCall c, String question, List<String> options) throws InterruptedException;

    /**
     * A card waits for the user's answer, whoever asked: nothing is touched meanwhile. On a chat's hidden screen only
     * its own card counts, where the host can tell. c: null from the Routines page (any thread).
     */
    boolean cardWaiting(ScreenCall c);

    /** The phone is locked, or its screen is off (any thread). */
    boolean locked();

    // ------------------------------------------------------------------ may this call go on

    /**
     * The user stopped this work, or its run is over: what the agent is told. Null: go on. Asked in every loop, before
     * every step and right before anything is touched, so it answers at once.
     */
    String stopped(ScreenCall c);

    /** The tool is on for the caller: a step of do_steps or of a routine is that tool as much as a call of its own. */
    boolean toolOn(ScreenCall c, String tool);

    /** Counts a step of do_steps, a routine or a long scroll as a call of its own is. Null: go on; else why it ends. */
    String countStep(ScreenCall c, String tool, JSONObject args);

    /**
     * The chat's approvals choice as it is now ("", "routine" or "strict"): the user can change it while a call goes on,
     * and ScreenCall.approvals is from its start.
     */
    String approvals(ScreenCall c);

    /** A turn in an app that others of the caller's team use too: waits for it. Null: go on; else what the agent is told. */
    String takeApp(ScreenCall c, String pkg) throws InterruptedException;

    /** The app that was taken didn't open: it is free for the others. */
    void releaseApp(ScreenCall c, String pkg);

    /**
     * The apps no agent may see or touch, on any screen: the full Buddy switches itself off while the user has one open.
     * Asked at every look at the screen.
     */
    default Set<String> keptOut() {
        return Collections.emptySet();
    }

    // ------------------------------------------------------------------ telling

    /** A line in the caller's chat; nothing for a caller without one. */
    void note(ScreenCall c, String line);

    /** The caller's agent touched or typed in this app, which has an icon to open. */
    void appUsed(ScreenCall c, String pkg);

    /** Enter in a search field went ahead without a question: an approval given earlier wasn't for that. */
    void searched(ScreenCall c);

    /** What agents noted about the app on the screen, to go with what the agent reads; "" without any. */
    String tips(ScreenCall c, String app);

    /** What the call is doing right now, for the user. */
    void showActivity(ScreenCall c, String text);

    // ------------------------------------------------------------------ the agents' work as a whole (main thread)

    /** An agent of this app's chats is running, whatever it does right now. */
    boolean runsActive();

    /**
     * Since then (elapsedRealtime) every run has ended, or went on with something else than the phone's own screen: "Using
     * your phone" can go.
     */
    boolean phoneLeft(long since);

    /**
     * Should the screen stay on? Unlocked: for a chat at work that asked for it, while the app listens to the user, or
     * while a model on this phone works on an answer.
     * Locked: only for such a chat on a hidden screen that sleeps when the phone's own does. atWork: false while the runs
     * are paused or stopped, so no chat holds the screen then; listening still does.
     */
    boolean holdScreen(boolean locked, boolean atWork);

    /** Not held now, but it may be soon with nothing to tell of it: ask again in a while. Asked right after holdScreen. */
    default boolean holdsLater() {
        return false;
    }

    /** How bright the screen is while it is held, 0 to 1; -1: as the user has it. Asked right after holdScreen. */
    default float heldBrightness() {
        return -1;
    }

    /** The user touched the screen while it was held. */
    default void heldTouched() {
    }

    // ------------------------------------------------------------------ the app's own screens and notices (any thread)

    /** What a tap on the control chip opens. */
    Class<? extends Activity> home();

    /** Gets the buttons of the screen layer's notices: ControlIndicator.ACTION_STOP and AutoPause.ACTION_RESUME. */
    Class<? extends BroadcastReceiver> noticeReceiver();

    // ------------------------------------------------------------------ the Routines page

    /**
     * Runs a saved routine for the user, without an agent, with the usual checks and cards: how it went, step by step.
     * On a thread of its own: it takes as long as the steps do.
     */
    String runRoutine(String name, JSONObject values);

    /** The app has chats, so an agent can finish a routine that stopped. */
    boolean hasChats();

    /** Opens a new chat with this text to send, from that screen (main thread; only where hasChats). */
    void finishInChat(Activity a, String draft);

    // ------------------------------------------------------------------ hidden screens

    /** The hidden screens chats can work on; null where every call works on the phone's own (any thread). */
    HiddenDisplays displays();
}
