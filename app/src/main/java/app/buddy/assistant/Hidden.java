package app.buddy.assistant;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.view.Display;
import android.widget.LinearLayout;

import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

/**
 * Background mode (BackgroundMode, which says what each of these does) for the core, in every app. In an app without it
 * no chat ever has a hidden screen: setUp is false, displayOf the phone's own screen, a list empty, and the rest null,
 * false or nothing at all. Callers ask setUp first where they need the helper, so they don't get to those answers.
 * Only startOnUserScreen does its work without background mode too: it opens the screen as any other (Foreground).
 */
final class Hidden {
    private Hidden() {
    }

    /** The helper isn't running and can't be started now: the message says why. */
    static final class Unavailable extends Exception {
        Unavailable(String why) {
            super(why);
        }
    }

    /** This app's background mode, or null. */
    private static BackgroundMode mode() {
        FullFeatures full = Edition.full();
        return full == null ? null : full.background();
    }

    // ------------------------------------------------------------------ which chats, which screen

    static boolean setUp(Context c) {
        BackgroundMode m = mode();
        return m != null && m.setUp(c);
    }

    static boolean on(Context c, String chat) {
        BackgroundMode m = mode();
        return m != null && m.on(c, chat);
    }

    static boolean onFor(Context c, String key) {
        BackgroundMode m = mode();
        return m != null && m.onFor(c, key);
    }

    static int displayOf(String chat) {
        BackgroundMode m = mode();
        return m == null ? Display.DEFAULT_DISPLAY : m.displayOf(chat);
    }

    static List<String> hiddenChats() {
        BackgroundMode m = mode();
        return m == null ? Collections.emptyList() : m.hiddenChats();
    }

    static boolean hasApp(String chat) {
        BackgroundMode m = mode();
        return m != null && m.hasApp(chat);
    }

    static String appOn(String chat) {
        BackgroundMode m = mode();
        return m == null ? null : m.appOn(chat);
    }

    static byte[] frame(Context c, String chat, int maxWidth, int quality) {
        BackgroundMode m = mode();
        return m == null ? null : m.frame(c, chat, maxWidth, quality);
    }

    static void close(Context c, String chat) {
        BackgroundMode m = mode();
        if (m != null) m.close(c, chat);
    }

    static void rest(Context c, String chat) {
        BackgroundMode m = mode();
        if (m != null) m.rest(c, chat);
    }

    static String bringOutsideToScreen(String key) {
        BackgroundMode m = mode();
        return m == null ? null : m.bringOutsideToScreen(key);
    }

    /** what: what the user's tap does, for the notification that opens it when Buddy can't. */
    static void startOnUserScreen(Context c, Intent i, String what) {
        BackgroundMode m = mode();
        if (m == null) Foreground.open(c, i, what);
        else m.startOnUserScreen(c, i);
    }

    // ------------------------------------------------------------------ the helper

    static String[] exec(Context c, String command, int seconds) throws Unavailable {
        BackgroundMode m = mode();
        return m == null ? null : m.exec(c, command, seconds);
    }

    static void closeResting(Context c) throws Unavailable {
        BackgroundMode m = mode();
        if (m != null) m.closeResting(c);
    }

    static String wifiName(Context c) {
        BackgroundMode m = mode();
        return m == null ? null : m.wifiName(c);
    }

    static boolean alive(Context c) {
        BackgroundMode m = mode();
        return m != null && m.alive(c);
    }

    static String problem(Context c) {
        BackgroundMode m = mode();
        return m == null ? null : m.problem(c);
    }

    static String keptWhy(Context c) {
        BackgroundMode m = mode();
        return m == null ? null : m.keptWhy(c);
    }

    // ------------------------------------------------------------------ setting it up

    static BackgroundMode.Step step() {
        BackgroundMode m = mode();
        return m == null ? null : m.step();
    }

    static String detail() {
        BackgroundMode m = mode();
        return m == null ? null : m.detail();
    }

    static void listen(Runnable r) {
        BackgroundMode m = mode();
        if (m != null) m.listen(r);
    }

    static boolean beginSetup() {
        BackgroundMode m = mode();
        return m != null && m.beginSetup();
    }

    static String start(Context c, boolean asked) {
        BackgroundMode m = mode();
        return m == null ? null : m.start(c, asked);
    }

    static void remove(Context c) {
        BackgroundMode m = mode();
        if (m != null) m.remove(c);
    }

    static boolean canSwitchWireless(Context c) {
        BackgroundMode m = mode();
        return m != null && m.canSwitchWireless(c);
    }

    static void setRestart(Context c, boolean on) {
        BackgroundMode m = mode();
        if (m != null) m.setRestart(c, on);
    }

    static void setFixedPort(Context c, boolean on) {
        BackgroundMode m = mode();
        if (m != null) m.setFixedPort(c, on);
    }

    static void muteCheck(Context c) {
        BackgroundMode m = mode();
        if (m != null) m.muteCheck(c);
    }

    static void debugLockChanged() {
        BackgroundMode m = mode();
        if (m != null) m.debugLockChanged();
    }

    // ------------------------------------------------------------------ the user has a chat's app on their own screen

    static boolean takeOverActive(String chat) {
        BackgroundMode m = mode();
        return m != null && m.takeOverActive(chat);
    }

    static String takeOver(String chat) {
        BackgroundMode m = mode();
        return m == null ? null : m.takeOver(chat);
    }

    static String giveBack(String chat, String note) {
        BackgroundMode m = mode();
        return m == null ? null : m.giveBack(chat, note);
    }

    // ------------------------------------------------------------------ a team's Screens tab

    static List<String> teamScreens(Context c, ChatHub hub, Sessions.Session ses) {
        BackgroundMode m = mode();
        return m == null ? Collections.emptyList() : m.teamScreens(c, hub, ses);
    }

    static String teamTab(String chat) {
        BackgroundMode m = mode();
        return m == null ? null : m.teamTab(chat);
    }

    static void setTeamTab(String chat, String tab) {
        BackgroundMode m = mode();
        if (m != null) m.setTeamTab(chat, tab);
    }

    static boolean buildTeamScreens(Activity a, ChatHub hub, Sessions.Session ses, LinearLayout box,
                                    Consumer<Sessions.Session> open, Runnable redraw) {
        BackgroundMode m = mode();
        return m != null && m.buildTeamScreens(a, hub, ses, box, open, redraw);
    }

    static void forgetTeamScreens() {
        BackgroundMode m = mode();
        if (m != null) m.forgetTeamScreens();
    }
}
