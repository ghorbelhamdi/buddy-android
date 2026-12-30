package app.buddy.assistant;

import android.content.Context;

import java.io.IOException;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * The hidden screens that chats and sessions can work on instead of the phone's own (background mode), for the screen
 * layer. key: a chat's id or an outside session's key (ScreenCall.screenKey). An app without background mode has none
 * (ScreenHost.displays is null). What asks the helper waits for its answer: not for the main thread.
 */
interface HiddenDisplays {
    /** Background mode is set up on this phone. */
    boolean setUp(Context c);

    /** Does a call with this key work on a hidden screen (it may have none yet)? */
    boolean onFor(Context c, String key);

    /** The hidden screen it has now, else the phone's own. Doesn't make one. */
    int displayOf(String key);

    /** The hidden screen it works on, made now when it has none. */
    int display(Context c, String key) throws Unavailable;

    /**
     * Waits while the user has the app of this key on their own screen (they took it over). Null: go on; else what the
     * agent is told, as nothing was done. gone: nobody waits for the call any more.
     */
    String hold(String key, BooleanSupplier gone) throws InterruptedException;

    /**
     * An outside session's app comes to the phone's own screen, and the session works there from now on. Its package,
     * or null when there was none to bring.
     */
    String bringOutsideToScreen(String key);

    /** The same for a chat, whose background mode goes off with it. Unavailable: the chat is gone. */
    String bringToScreen(String chat) throws Unavailable;

    /** A step of it on the phone's own screen went through: the app in front is the one it works in now. opened: it opened one. */
    void worked(String key, boolean opened);

    /**
     * One finger along the points, in that time (a tap or a long press: one point). False: it didn't happen. An
     * IllegalStateException says why when the hidden screen is dark and can't be woken.
     */
    boolean gesture(Context c, String key, List<float[]> points, long ms);

    /** One request to the helper, its parts apart by tabs, and its answer. */
    String call(Context c, String command) throws IOException;

    /** The package of the app in front there, or null. */
    String appOn(String key);

    /** A JPEG of it (maxWidth 0: full size), or null when it shows nothing. */
    byte[] frame(Context c, String key, int maxWidth, int quality);

    /** There is no hidden screen to work on now: the message says why. */
    final class Unavailable extends Exception {
        Unavailable(String why) {
            super(why);
        }
    }
}
