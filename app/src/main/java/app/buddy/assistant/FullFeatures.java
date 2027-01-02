package app.buddy.assistant;

import android.app.Activity;
import android.app.Dialog;
import android.app.Notification;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.view.View;
import android.widget.LinearLayout;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * What only the full Buddy has. The core reaches it through Edition.full(), which is null in Buddy Code and Buddy MCP,
 * so every caller handles null. The core names only this interface, so those apps compile without what is behind it.
 */
interface FullFeatures {
    /** Buddy's own updates. */
    Sideload sideload();

    /** Background mode; the core calls it through Hidden. */
    BackgroundMode background();

    /** A chat's run starts: what it does on the phone from now on is noted as a new run's, for a routine. */
    void runStarted(String chat);

    // ------------------------------------------------------------------ Settings, the setup card and the guide

    /**
     * Settings' own rows of the full Buddy, at one place of a page. The places, a page can have two: "phone control" (the
     * menu's first card), "bubble page", "assist" and "voice" (the assistant gesture's choice, then live voice's rows),
     * "voice cards", "new apps", "agents tap", "background", "routines", "outside", "face" and "updates".
     * into: the card the rows go to, or the page itself for a card of their own.
     */
    void settingsRows(SetupActivity a, String place, LinearLayout into);

    /**
     * How a page of Settings stands, for its row in the menu: "bubble" (what a tap on it does) or "background" (whether
     * background mode is ready; it asks the helper, so not on the main thread). Null: nothing to say yet.
     */
    String settingsLine(Context c, String page);

    /** The setup card's step for phone control's accessibility service, which comes first while phone control is on. */
    SetupActivity.Step accessStep(SetupActivity a);

    /**
     * Draws a step of the first-run guide into its page and its bar of buttons: phone control's access, how careful
     * agents are, and with phone control on the first task to try. False: not one of these, and nothing was drawn.
     * done: that step is.
     */
    boolean onboardingPage(OnboardingActivity a, int step, boolean done);

    /** The user switches phone control on or off: on asks for what is still missing, on this screen. */
    void phoneControl(Activity a, boolean on);

    /** What only this app can be missing and this phone can grant (SetupState.A11Y): it comes before the other permissions. */
    String[] extraPermissions(Context c);

    /**
     * What Buddy's accessibility service does, for the user to agree to before it is switched on; at once when they
     * have agreed before. open: they agree. declined: they say no or close it; may be null.
     */
    void disclose(Activity a, Runnable open, Runnable declined);

    /** Android's accessibility settings, after disclose. declined: as there. */
    void openAccessibility(Activity a, Runnable declined);

    /** A button of the full Buddy's on the home screen was tapped: the bubble, or a routine. */
    void shortcut(ShortcutActivity a, Intent in);

    // ------------------------------------------------------------------ phone control's accessibility service

    /** accessText's places: a run that phone control holds back without its service, as the chat says it. */
    int ACCESS_RUN = 0;
    /** The same for a schedule's or a rule's run, in their log, after "Didn't run:". */
    int ACCESS_LOG = 1;
    /** The Chats header's line while phone control's service isn't connected and nothing else is left to set up. */
    int ACCESS_HEADER = 2;
    /** Why the web page can't show the phone's screen: there is no screen layer. */
    int ACCESS_PICTURE = 3;
    /** The setup steps' first, by its short name (SetupState.step). */
    int ACCESS_STEP = 4;
    /** The accessibility service among the permissions Buddy can be missing (SetupState.name). */
    int ACCESS_NAME = 5;

    /** What the user reads about phone control's accessibility service at one of the places above (any thread). */
    String accessText(Context c, int place);

    /** What an agent is told when it calls a tool that needs the screen while there is none (any thread). */
    String screenOff(Context c);

    /**
     * Buddy has switched itself off for an app the user has open, and comes back when they leave it (Aside; any thread). Not
     * a service that is gone: what waits for the screen waits on, and what doesn't need it goes on.
     */
    boolean aside();

    /**
     * Holds a tool call while that lasts, if the tool is one that must (tool thread). Null: go on; else what the agent is
     * told, as nothing was done. gone: nobody waits for the call any more.
     */
    String asideHold(String tool, BooleanSupplier gone) throws InterruptedException;

    /**
     * Buddy's one notice says so meanwhile: fills it (n null: doesn't), and returns what it says; null when there is
     * nothing of the kind to say (main thread).
     */
    String asideNotice(Context c, Notification.Builder n);

    /**
     * The same while the user has phone control off and nothing is at work: that it is off, what still works, and a button
     * to turn it on.
     */
    String controlOff(Context c, Notification.Builder n);

    /** The notice's text while phone control is on but its service isn't running: no chat can start. */
    String controlGone(Context c);

    // ------------------------------------------------------------------ chats, teams and the other sessions

    /** What a chat's screen has only in the full Buddy: one for each screen that opens. */
    ChatExtras chatExtras(ChatActivity a, ChatHub hub, Sessions.Session ses);

    /**
     * Background mode on a chat's screen: its chip and its sheet, the chat's hidden screen and its sub-agents', and the
     * rows of Chat options and Schedule that only the full Buddy has. Everything is called on the main thread.
     */
    interface ChatExtras {
        /** The pill beside Linux tools: how background mode is doing, and a tap opens its sheet. */
        void chip(PillRow pills);

        /** The chat changed, or its screen came back: the chip is painted anew, and the helper asked how it is. */
        void refresh();

        /** Opens the sheet in a moment, which connects right away when the helper isn't running. from: any view here. */
        void connect(View from);

        /** The panel with the chat's hidden screen goes here; it shows once an app is open there. */
        void panel(LinearLayout root);

        /** The panel may show (true), or its picture stops (false): the chat isn't in front, or its run has the picture. */
        void showPanel(boolean on);

        /** The panel goes from view now: the same picture is somewhere else on the screen. */
        void hidePanel();

        /** Has this chat (this one or a sub-agent's) a hidden screen now? */
        boolean hasScreen(String chat);

        /** This chat's hidden screen, bigger, with Show on my screen. closes: it goes when the chat is left (closeScreen). */
        void openScreen(boolean closes);

        void closeScreen();

        /** Does the chat's own hidden screen get a card beside its sub-agents'? helpers: there are any. */
        boolean ownCard(boolean helpers);

        /**
         * Looks which app is on the chat's own hidden screen, while none is known: found runs once one is there, and
         * ownCard says so from then on. False: there was nothing to look for.
         */
        boolean lookForApp(Runnable found);

        /**
         * Takes a picture of a hidden screen for its card, off the main thread. first: the card has none yet, so
         * whether an app is there is asked too.
         */
        void picture(String chat, boolean first, int width, ScreenPicture done);

        /** Chat options: this chat works in the background. sheet: the options' own, closed when the set-up opens. */
        void backgroundRow(LinearLayout group, Dialog[] sheet);

        /** Chat options: this chat's commands on the phone ask first, where it can run them at all. */
        void commandsRow(LinearLayout group);

        /** Schedule: wake the phone for the task. */
        void wakeRow(LinearLayout group, Schedules.Plan plan);
    }

    /** ChatExtras.picture's answer. */
    interface ScreenPicture {
        /** open: an app is there. picture: null when there was none to take. app: its name, for the chat's own card, else null. */
        void got(boolean open, Bitmap picture, String app);
    }

    /**
     * The question of a team's setup sheet: how its members share the phone's apps, which takes background mode. known:
     * the user said so in the chat already. changed: draws the sheet again.
     */
    void teamApps(Activity a, LinearLayout box, Team team, boolean known, Runnable changed);

    /**
     * The team panel's tabs. Returns the one shown now: "screens" (Hidden.buildTeamScreens draws it) or "members".
     * changed: draws the panel again.
     */
    String teamTabs(Activity a, ChatHub hub, Sessions.Session ses, LinearLayout box, Runnable changed);

    /** The hidden screen of a member's chat on its card, live, with Take over (or Give back). */
    void memberScreen(Context c, String chat, LinearLayout card);

    /** The team panel closed: its pictures go. */
    void teamClosed();

    /** The hidden screens of sessions outside Buddy, for the Sessions screen's list of them. */
    OutsideScreens outsideScreens(Activity a);

    /** What shows those screens in the sessions' rows. */
    interface OutsideScreens {
        /** The list is drawn anew. */
        void clear();

        /** A new row: its session's picture into the card, and Bring to my screen before Stop. */
        void row(String key, LinearLayout card, LinearLayout buttons);

        /** Shows or hides those as the session works there or not, with a new picture now and then; returns the row's line. */
        String refresh(String key, CharSequence when);
    }

    /** The page of a chat's runs from 2.9.0 and older, step by step. */
    void openSteps(Activity a, String chat);

    /** A chat was deleted: what it did on the phone isn't kept for a routine any more. */
    void chatDeleted(String chat);

    /**
     * A scheduled task that may wake the phone needs the screen: it comes on (main thread). It never unlocks a PIN,
     * pattern or fingerprint.
     */
    void wakeForTask(Context c);

    /** That task's run ended, or the user unlocked: what woke the phone goes, if it's still there (main thread). */
    void wakeOver();

    // ------------------------------------------------------------------ Check Buddy and the web page

    /**
     * Check Buddy's rows at one place of its list: "phone control" (first; it waits a moment for a service that is
     * coming back) or "background". Not on the main thread. False: a row it added isn't OK.
     */
    boolean checkRows(CheckActivity a, String place, List<CheckActivity.Result> into);

    /**
     * The web page's settings rows of the full Buddy, at one place of a page: "guide", "bubble", "assist", "voice",
     * "voice cards", "new apps", "agents tap", "background", "routines", "permissions", "screens", "outside", "phone
     * commands", "face", "update rows", "updates", "check phone control" and "check background". chat: the chat a
     * page's options are for ("phone commands"), else null.
     */
    void webSections(WebSettings page, String place, Sessions.Session chat) throws Exception;

    /**
     * The words of the web page's parts only the full Buddy has (background mode, a chat's hidden screen, phone control
     * and the bubble, routines), which the page gets on top of WebDevices' own.
     */
    int[] webLabels();

    /** The saved routines, for the web page. */
    JSONArray webRoutines(Context c) throws JSONException;

    /** The web page runs a routine, with what the user filled in, or deletes one: null, or why not. */
    String webRoutine(Context c, JSONObject in);
}
