package app.buddy.assistant;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutManager;
import android.os.Bundle;
import android.view.Display;

/**
 * Shortcuts from the home screen: Talk, New chat and Bubble on Buddy's icon (res/xml/shortcuts.xml), and routines put
 * on the home screen from the Routines page (HomeShortcuts). Bubble and routines are only in the full Buddy, which does
 * them itself (FullFeatures.shortcut). No screen of its own.
 *
 * Not exported: the launcher starts a shortcut as Buddy itself, so no other app can make Buddy listen or run a
 * routine. Nothing happens on the lock screen, or on a hidden screen an agent works on. An agent can still tap the
 * home screen while it uses the phone: then Talk only opens the chat, and a routine asks first on Buddy's own sheet,
 * which agents can't press.
 *
 * Without phone control there is no bubble to talk to: Talk, the phone's assistant gesture and a headset's button then
 * open a new chat that listens (listen).
 */
public final class ShortcutActivity extends Activity {
    static final String TALK = "app.buddy.assistant.shortcut.TALK", NEW_CHAT = "app.buddy.assistant.shortcut.NEW_CHAT",
            BUBBLE = "app.buddy.assistant.shortcut.BUBBLE", ROUTINE = "app.buddy.assistant.shortcut.ROUTINE";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            if (state == null) go(getIntent());
        } finally {
            finish(); // (no screen: it must be done before onResume)
        }
    }

    private void go(Intent in) {
        String action = in == null ? null : in.getAction();
        if (action == null) return;
        // the user's own screen only, not one an agent drives
        Display d = getDisplay();
        if (d == null || d.getDisplayId() != Display.DEFAULT_DISPLAY) return;
        android.app.KeyguardManager lock = getSystemService(android.app.KeyguardManager.class);
        android.os.PowerManager pm = getSystemService(android.os.PowerManager.class);
        if ((lock != null && lock.isKeyguardLocked()) || (pm != null && !pm.isInteractive())) return;
        if (!Prefs.onboarded(this)) {
            openBuddy(false);
            return;
        }
        switch (action) {
            case TALK:
                used("talk");
                talk();
                break;
            case NEW_CHAT:
                used("new_chat");
                newChat();
                break;
            case BUBBLE:
            case ROUTINE: // (the full Buddy's; no other app offers them)
                FullFeatures full = Edition.full();
                if (full != null) full.shortcut(this, in);
                break;
            default:
        }
    }

    /**
     * The launcher learns that the user picked Talk or New chat (it may offer them first); HomeShortcuts does the same
     * for the full Buddy's own buttons. Off the main thread, as it can be slow, and it may fail: then nothing changes.
     */
    private void used(String id) {
        Context app = getApplicationContext();
        new Thread(() -> {
            try {
                ShortcutManager sm = app.getSystemService(ShortcutManager.class);
                if (sm != null) sm.reportShortcutUsed(id);
            } catch (RuntimeException ignored) {
            }
        }, "shortcut-used").start();
    }

    void openBuddy(boolean newChat) {
        Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (newChat) i.putExtra("newChat", true);
        startActivity(i);
    }

    /** As the assistant gesture; while an agent uses the screen (its tap, maybe), only the chat opens: no listening. */
    private void talk() {
        ScreenLayer screen = BuddyCore.get().localScreen();
        boolean there = screen == null ? listen(this, false)
                : screen.controlActive() ? screen.expand() : screen.assist("live".equals(Prefs.assistMode(this)));
        if (!there) openBuddy(false);
    }

    /** A new chat with the default agent, or the one agent set up; else the list to pick from (as New chat in Buddy). */
    private void newChat() {
        String agent = readyAgent(this);
        if (agent == null) openBuddy(true);
        else open(this, ChatHub.get(this).create(agent, true, Prefs.devMode(this)), new Intent());
    }

    /** The default agent, else the one agent set up when no other is; null: the user has to pick, or set one up. */
    private static String readyAgent(Context c) {
        String agent = Prefs.backend(c);
        return SetupState.signedIn(c, agent) ? agent : SetupState.onlyReady(c);
    }

    private static void open(Activity a, Sessions.Session s, Intent with) {
        a.startActivity(with.setClass(a, ChatActivity.class).putExtra("id", s.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    /**
     * Without phone control: a new chat opens and listens at once. When the assistant is set to Live voice, and Codex,
     * which that goes through, is signed in, it goes live instead, with the agent (and its last chat, if so) picked in
     * Settings for it. During a live call the call's chat opens; while a chat opened like this still listens, that one.
     * headset: its button asked, so its microphone listens. False: nothing can listen, and the caller opens the chat
     * list. The phone is locked or dark, the setup guide isn't done, no agent is ready, or phone control is on and its
     * service isn't there, so that no run could start.
     */
    static boolean listen(Activity a, boolean headset) {
        if (Prefs.accessWanted(a) || !Prefs.onboarded(a) || Triggers.locked(a)) return false;
        Sessions.Session call = CodexLive.session();
        if (call != null) { // (as from the call's notification)
            open(a, call, press().addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP));
            return true;
        }
        // Asked again while a chat opened like this listens (this very press cut that off), or while what it heard is
        // still being written: back to that chat, where the words come into the box. Listening in a new one would end
        // that, and what was just said would be lost
        Sessions.Session talking = ChatActivity.talking();
        if (talking != null) {
            open(a, talking, press().addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | (ChatActivity.onlyScreen(talking) ? Intent.FLAG_ACTIVITY_SINGLE_TOP : 0)));
            return true;
        }
        boolean live = "live".equals(Prefs.assistMode(a)) && SetupState.planSignedIn(a, "codex");
        String agent = live ? Prefs.liveAgent(a) : "";
        if (!SetupState.signedIn(a, agent)) agent = readyAgent(a);
        if (agent == null) return false;
        Sessions.Session s = live ? CodexLive.last(a, agent) : null;
        Intent with = press().putExtra(ChatActivity.LISTEN, live ? ChatActivity.LIVE : ChatActivity.TALK);
        if (s == null) s = ChatHub.get(a).create(agent, true, Prefs.devMode(a));
        else with.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP); // (its screen may be open: a new one in its place, not over it)
        if (headset) HeadsetMic.start(a); // (before it listens: the headset's microphone, not the phone's)
        open(a, s, with);
        return true;
    }

    /**
     * An intent of its own for each press, also when it is for the same chat as the one before (the last chat, continued
     * live): Android compares intents without their extras, and where a chat opened like this is all there is of Buddy,
     * an equal one would only bring its screen back, which then doesn't listen.
     */
    private static Intent press() {
        return new Intent().setIdentifier("press-" + android.os.SystemClock.elapsedRealtimeNanos());
    }
}
