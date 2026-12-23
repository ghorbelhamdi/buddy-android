package app.buddy.assistant;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.widget.LinearLayout;

import java.util.List;
import java.util.function.Consumer;

/**
 * Background mode as the core sees it: a chat's agent works on a hidden screen of its own, through a helper that Buddy
 * starts as the shell user, and the user keeps their screen. The core reaches it through Hidden, which answers for an
 * app without it, and names no class behind it (Background, TakeOver, TeamScreens, HiddenMute, DebugLock).
 *
 * "Blocks" marks what talks to the helper and waits for its answer: not for the main thread.
 */
interface BackgroundMode {
    /** Set-up, step by step, with the names Background gives its steps. */
    enum Step {IDLE, INSTALLING, WAITING, PAIRING, STARTING, READY, FAILED}

    // ------------------------------------------------------------------ which chats, which screen

    /** Paired with this phone's Wireless debugging: background mode can be used. */
    boolean setUp(Context c);

    /** Does this chat work in the background (its switch is on and the phone is set up for it)? */
    boolean on(Context c, String chat);

    /** The same for the key a call carries: a chat's id, or an outside session's (OutsideSessions). */
    boolean onFor(Context c, String key);

    /** The hidden screen a chat has now, else the phone's own. Doesn't make one. */
    int displayOf(String chat);

    /** The chats and outside sessions that have a hidden screen now. */
    List<String> hiddenChats();

    /** An app is open on the chat's hidden screen (the answer of the last look, a second or so old). */
    boolean hasApp(String chat);

    /** The app in front on the chat's hidden screen, or null. */
    String appOn(String chat);

    /** A JPEG of the chat's hidden screen (maxWidth 0: full size), or null when there is nothing to show. Blocks. */
    byte[] frame(Context c, String chat, int maxWidth, int quality);

    /** The chat's hidden screen goes, with what's on it. */
    void close(Context c, String chat);

    /** The chat's run ended: its hidden screen sleeps until its next tool call. */
    void rest(Context c, String chat);

    /** An outside session's app comes to the phone's own screen, and the session works there from now on. Blocks. */
    String bringOutsideToScreen(String key);

    /** Opens a screen on the phone's own screen, also when a hidden one is in use. */
    void startOnUserScreen(Context c, Intent i);

    // ------------------------------------------------------------------ the helper

    /** Runs a command as the shell user, starting the helper if it isn't running: {exit code, output}. Blocks. */
    String[] exec(Context c, String command, int seconds) throws Hidden.Unavailable;

    /** Closes the apps resting in the background, not the one in front nor one with a notification. Blocks. */
    void closeResting(Context c) throws Hidden.Unavailable;

    /** The name of the Wi-Fi network the phone is on, asked of the helper if it runs, or null. Blocks. */
    String wifiName(Context c);

    /** Is the helper running, and this version's? Blocks. */
    boolean alive(Context c);

    /** What the running helper says is wrong with it, or null. Blocks. */
    String problem(Context c);

    /** Why the last set-up or start didn't work, kept until one works, or null. */
    String keptWhy(Context c);

    // ------------------------------------------------------------------ setting it up

    /** Where the set-up is. */
    Step step();

    /** What the set-up says about that step: why it failed. */
    String detail();

    /** Called each time the step changes (null: no longer). */
    void listen(Runnable r);

    /** Begins the set-up, which waits for the user to open the pairing code. False: it can't here, and nothing began. */
    boolean beginSetup();

    /** Starts the helper: null once it runs, else why not. asked: the user tapped Start now. Blocks. */
    String start(Context c, boolean asked);

    /** Forgets the pairing and stops the helper. */
    void remove(Context c);

    /** May Buddy switch Wireless debugging on by itself? */
    boolean canSwitchWireless(Context c);

    /** The user switched "Start again after a restart". */
    void setRestart(Context c, boolean on);

    /** The user switched "Start again without Wi-Fi": the fixed port is asked for, or given up. */
    void setFixedPort(Context c, boolean on);

    /** The user switched "Mute apps on hidden screens": those apps are silenced, or heard again. */
    void muteCheck(Context c);

    /** The user switched "Keep Wireless debugging on". */
    void debugLockChanged();

    // ------------------------------------------------------------------ the user has a chat's app on their own screen

    /** Has the user this chat's app on their own screen? The chat waits meanwhile. */
    boolean takeOverActive(String chat);

    /** The chat's app to the user's screen: null once done, else why not. Blocks. */
    String takeOver(String chat);

    /** The app back to the chat, which goes on with what the user typed (note, or null): null once done, else why not. Blocks. */
    String giveBack(String chat, String note);

    // ------------------------------------------------------------------ a team's Screens tab

    /** The chats of the team's members with something to show there: a hidden screen, or a page in the browser. */
    List<String> teamScreens(Context c, ChatHub hub, Sessions.Session ses);

    /** The tab this team's panel showed last, "screens" or "members", or null when the user chose none yet. */
    String teamTab(String chat);

    void setTeamTab(String chat, String tab);

    /** The tab's content into box. open: a member's chat. True while something on it is live, and is to be drawn again. */
    boolean buildTeamScreens(Activity a, ChatHub hub, Sessions.Session ses, LinearLayout box,
                             Consumer<Sessions.Session> open, Runnable redraw);

    /** The panel closed: its pictures stop. */
    void forgetTeamScreens();
}
