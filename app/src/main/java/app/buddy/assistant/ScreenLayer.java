package app.buddy.assistant;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.service.notification.StatusBarNotification;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * The phone's screen as the core sees it: what reads and uses it for the agents, and what shows Buddy over other apps.
 * The core holds at most one (BuddyCore.screen, null without one) and works without it. The core is to name only this
 * interface, so that an app without phone control compiles without the accessibility service and the bubble. In the
 * full Buddy the layer is that service, while it is connected.
 *
 * A hook a layer doesn't override does nothing, or answers that the layer can't do it: one without a bubble has nothing
 * to restyle or open. Everything is called on the main thread unless it says otherwise.
 */
interface ScreenLayer extends ToolProvider {
    /** What state answers: the screen can be used now. */
    int READY = 0;
    /** The user has it switched off. */
    int OFF = 1;
    /** The app that holds it doesn't answer. */
    int UNREACHABLE = 2;
    /** The app that held it isn't on the phone any more. */
    int MISSING = 3;
    /** The app that holds it is too old for this one. */
    int OUTDATED = 4;

    /** showActivity's tab for a chat that works on a hidden screen: this and the key of the screen (Tools.screenKey). */
    String HIDDEN = "bg:";

    /** READY, or why the screen can't be used now (any thread). */
    int state();

    default boolean ready() {
        return state() == READY;
    }

    /**
     * The layer is this app's own accessibility service: while it is connected, Android lets Buddy open screens from the
     * background (Foreground). False: the layer is in another app, which lends Buddy nothing of the kind (any thread).
     */
    default boolean local() {
        return true;
    }

    /** What an agent is told when the screen can't be used now; null while ready (any thread). */
    String unavailable(Context c);

    /**
     * What agents are told about using the screen, as blocks for the marks of the prompts every app has (PromptParts);
     * null: nothing. Asked while ready (any thread).
     */
    String prompt(Context c);

    /**
     * A run is about to start: looks how the app that lends the screen stands, for at most ms (the run's own thread, never
     * the main one). A layer in this process knows.
     */
    default void prepare(long ms) throws InterruptedException {
    }

    /** The name of the app that lends the screen; null: it is this app's own (any thread). */
    default String provider() {
        return null;
    }

    /** Over that app's tools on the Tools page, and on the row that opens it from a chat's Approvals. */
    default String toolsHeading(Context c) {
        return "";
    }

    default String modesHint(Context c) {
        return "";
    }

    /** What opens that app, or null. */
    default Intent opens(Context c) {
        return null;
    }

    /** How that app asks before steps in pkg ("trust", "hard" or "smart"), as it last said; null: not known (any thread). */
    default String modeOf(String pkg) {
        return null;
    }

    /**
     * What the user allows without being asked, in the app that lends the screen: {trusted: [{pkg, name}], trustsRest,
     * neverAsk: [{label, app}]}, where app is missing for a button of every app. Null: this app's own settings say so.
     */
    default JSONObject permissions() {
        return null;
    }

    /** An agent is using the phone's own screen now (any thread). */
    boolean controlActive();

    /**
     * What the core did that a layer in another app can't see for itself: one of the names below, and what it is about.
     * Returns at once (any thread). A layer in this process hears of it from RunControl and the cards.
     */
    void control(String op, String about);

    /** For control: the user asked for something new after a Stop. */
    String ALLOW = "allow";
    /** For control: a Stop, of the run with this tag (McpServer.runTag), of this session outside Buddy, or of all (null). */
    String STOP = "stop";
    /** What STOP is about when a chat was stopped in a pause, which ended with it: the calls that wait in it don't go on. */
    String IN_PAUSE = "in-pause";
    /** For control: the user tapped Continue. */
    String RESUME = "resume";
    /** For control: no chat is running any more. */
    String RUNS_ENDED = "runs-ended";
    /** For control: the chat with this id was deleted, so nothing of it is to be kept. */
    String FORGET = "forget";

    /**
     * A card for the user is about to show (the tool's own thread): an app that lends the screen has to keep its hands
     * off it from before the card is there, so this waits until it said so, or was told to end what it does. Whatever
     * comes of the card, control(CARD_CLOSED) follows once it is gone. False: the card would have asked for a step of a
     * call that has ended meanwhile, so it is not to be shown, and nothing follows. A layer in this process sees the
     * cards itself.
     */
    default boolean cardComing() {
        return true;
    }

    /** For control, once for each card that cardComing said yes to: the other app hears of it when none is left. */
    String CARD_CLOSED = "cards-closed";

    /**
     * The app the calling chat works in, {pkg, appName, mode}, for confirm's shortcuts (an app the user trusts) and the
     * money card; null: not known (the tool's own thread).
     */
    default JSONObject front(ScreenCall c) {
        return null;
    }

    /**
     * Which screen a call works on (the phone's own, or its chat's hidden one), before the checks for a locked and a
     * paused phone, as a hidden screen needs neither. Asked for each screen tool, and for an ask with a highlight just
     * before the outlines show. Null: go on; else what the agent gets in place of the call (the tool's own thread; it
     * can wait for the user).
     */
    default String route(String tool, JSONObject args, ScreenCall c) throws Exception {
        return null;
    }

    /** A step of this chat or session that acts on the phone's own screen went through, and still has its turn there. */
    default void acted(String key, String tool) {
    }

    /**
     * A call of any tool was answered with this text (failed: refused, or it didn't work): the layer notes what can be
     * a routine's step. Returns the text of what a tap touched, for the chat's line; null: nothing to say (the tool's
     * own thread).
     */
    default String answered(String tool, JSONObject args, ScreenCall c, String text, boolean failed) {
        return null;
    }

    /** Where approval cards show over any app; null: nowhere, so they show in the chat screens (any thread). */
    default Cards cards() {
        return null;
    }

    /** An agent called a tool; background: on its chat's hidden screen, not the phone's own (any thread). */
    default void onToolActivity(String tool, boolean background) {
    }

    /**
     * What a tool is doing right now. tab: the background browser's tab it is in, or HIDDEN and the key of its chat's
     * hidden screen, or null (the tool's own thread).
     */
    default void showActivity(String text, String tab) {
    }

    /** A status for the calling chat's line (the tool's own thread). False: not shown, so the core puts it there. */
    default boolean showStatus(String text) {
        return false;
    }

    /** The bubble's settings changed, or one of Buddy's screens came or went: it shows or hides (any thread). */
    default void uiSettingsChanged() {
    }

    /** The appearance changed: Buddy's windows over other apps are restyled (any thread). */
    default void themeChanged() {
    }

    /** Buddy's face, or how an animated one plays, changed (any thread). */
    default void faceChanged() {
    }

    /**
     * The phone's assistant gesture or a headset's button: Buddy listens over the app in front, or shows what waits
     * there. live: with live voice. False: it can't, so the caller opens a chat instead.
     */
    default boolean assist(boolean live) {
        return false;
    }

    /** Opens the chat panel over the app in front. False: there is none, so the caller opens a chat instead. */
    default boolean expand() {
        return false;
    }

    /** The full-screen browser came to the front or went away: no second picture of the page it shows. */
    default void browserScreenChanged() {
    }

    /** The chat's earlier messages changed: where the layer shows it, it is drawn anew on the next change. */
    default void redrawLater(Sessions.Session s) {
    }

    /** Opens the file the shown chat got under that name (a link in a reply). False: the chat has none by it. */
    default boolean openFileNamed(String name) {
        return false;
    }

    /** What keeps the phone's screen on may have changed (a long task, Buddy listening): look again. */
    default void holdScreenChanged() {
    }

    /** The app in front on the phone's own screen; null: not known (any thread). */
    default String foregroundPkg() {
        return null;
    }

    /** A picture of that display now, or null (not the main thread). */
    default Bitmap frame(int display) {
        return null;
    }

    /** The app in front on that display, or null (any thread). */
    default String appOn(int display) {
        return null;
    }

    /** The apps in sight on that display, both halves of a split screen; empty: not known (any thread). */
    default java.util.Set<String> appsOn(int display) {
        return java.util.Collections.emptySet();
    }

    /**
     * Looks on the screen for text like p (the code a sign-in page shows) for up to 10 minutes and hands the first to
     * found. False: it can't look, so the user types the code.
     */
    default boolean watchForCode(Pattern p, Consumer<String> found) {
        return false;
    }

    default void stopCodeWatch() {
    }

    /**
     * As watchForCode, for the agent whose sign-in waits for its code (Account.waiting): the code goes to that account
     * by itself, and its sign-in screen comes back to the front. False: it can't look, so the user pastes the code.
     */
    default boolean watchForLoginCode() {
        return false;
    }

    /**
     * Outlines on the screen what a question asks the user to do. done hears what they did ("DONE: …") once each target
     * is done, if every one is a button or a switch: the end of typing can't be seen. Closing the result takes the
     * outlines away. Null: nothing is outlined (the tool's own thread).
     */
    default AutoCloseable highlight(JSONArray targets, ScreenCall c, Consumer<String> done) throws JSONException {
        return null;
    }

    /** Starts a saved routine: null once it runs, else why it didn't (any thread). Only for one of routineNames. */
    default String runRoutine(String id) {
        return null;
    }

    /** The saved routines (any thread). */
    default List<String> routineNames() {
        return Collections.emptyList();
    }

    /** An app's notification was posted or went away: one of a call means the user takes the phone (main thread). */
    default void onCallNotification(StatusBarNotification n, boolean posted) {
    }

    /**
     * The notifications showing now, in place of the ones told before (null: Buddy can't see any). Notification access
     * connected, or this layer did, which heard nothing of those that came and went without it (main thread).
     */
    default void onCallNotifications(StatusBarNotification[] showing) {
    }
}
