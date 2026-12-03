package app.buddy.assistant;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.Display;
import android.widget.Toast;
import java.util.List;
import org.json.JSONObject;

/**
 * Shortcuts from the home screen: Talk, New chat and Bubble on Buddy's icon (res/xml/shortcuts.xml), and routines put
 * on the home screen from the Routines page (HomeShortcuts). No screen of its own.
 *
 * Not exported: the launcher starts a shortcut as Buddy itself, so no other app can make Buddy listen or run a
 * routine. Nothing happens on the lock screen, or on a hidden screen an agent works on. An agent can still tap the
 * home screen while it uses the phone: then Talk only opens the chat, and a routine asks first on Buddy's own sheet,
 * which agents can't press.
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
                HomeShortcuts.used(this, "talk");
                talk();
                break;
            case NEW_CHAT:
                HomeShortcuts.used(this, "new_chat");
                newChat();
                break;
            case BUBBLE:
                HomeShortcuts.used(this, "bubble");
                bubble();
                break;
            case ROUTINE:
                routine(in.getStringExtra("name"), in.getLongExtra("saved", 0));
                break;
            default:
        }
    }

    private void openBuddy(boolean newChat) {
        Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (newChat) i.putExtra("newChat", true);
        startActivity(i);
    }

    /** As the assistant gesture; while an agent uses the screen (its tap, maybe), only the chat opens: no listening. */
    private void talk() {
        BuddyService svc = BuddyService.get();
        Bubble bubble = svc == null ? null : svc.bubble();
        if (bubble == null) openBuddy(false);
        else if (svc.controlActive()) bubble.expand();
        else bubble.assist();
    }

    /** A new chat with the default agent; else the one agent set up; else the list to pick from (as New chat in Buddy). */
    private void newChat() {
        String agent = Prefs.backend(this);
        if (!SetupState.signedIn(this, agent)) agent = SetupState.onlyReady(this);
        if (agent == null) {
            openBuddy(true);
            return;
        }
        Sessions.Session s = ChatHub.get(this).create(agent, true, Prefs.devMode(this));
        startActivity(new Intent(this, ChatActivity.class).putExtra("id", s.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    /** The bubble back (if it was dragged away), and its chat open. */
    private void bubble() {
        BuddyService svc = BuddyService.get();
        if (svc == null) {
            openBuddy(false);
            return;
        }
        Prefs.setBubbleEnabled(this, true);
        HiddenNotice.cancel(this);
        svc.applyBubbleSetting();
        svc.mainHandler().post(() -> { // after the bubble shows again
            Bubble b = svc.bubble();
            if (b != null) b.expand();
        });
    }

    /**
     * A routine's button: it runs as Run on the Routines page does, with the same checks and cards. The Routines page
     * opens instead when there are blanks to fill in, when the routine was saved again since the button was made (its
     * new steps show first), or when an agent is using the phone; there the user decides.
     */
    private void routine(String name, long stamp) {
        Context app = getApplicationContext();
        JSONObject r = Routines.find(this, name);
        if (r == null) {
            Toast.makeText(app, R.string.shortcut_routine_gone, Toast.LENGTH_SHORT).show();
            HomeShortcuts.routinesChanged(this);
            return;
        }
        HomeShortcuts.used(this, HomeShortcuts.routineId(name));
        String real = r.optString("name");
        List<String> blanks = Routines.blanks(r.optJSONArray("steps"));
        BuddyService svc = BuddyService.get();
        if (r.optLong("saved") != stamp || !blanks.isEmpty() || (svc != null && svc.controlActive())) {
            startActivity(new Intent(this, RoutinesActivity.class).putExtra("run", real).putExtra("saved", stamp)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP));
            return;
        }
        String say = RoutinesActivity.said(app, RoutinesActivity.runNow(app, real, new JSONObject()), real, true);
        if (say != null) Toast.makeText(app, say, Toast.LENGTH_LONG).show();
    }
}
