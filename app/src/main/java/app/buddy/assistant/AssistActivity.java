package app.buddy.assistant;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

/**
 * Buddy picked as the phone's digital assistant (Settings → Apps → Default apps): long-pressing the power button or
 * the corner swipe lands here, and Buddy starts listening beside the bubble, as a tap does when set to talk. Nothing
 * listens before that: there's no wake word. No screen of its own; with Buddy's service off it opens the app.
 * The voice button of a Bluetooth headset or car sends VOICE_COMMAND (or VOICE_SEARCH_HANDS_FREE) instead (issue
 * #119): the same, through that headset's microphone (HeadsetMic). On the lock screen it follows "Only when
 * unlocked" like the power button: any app can send what these buttons send. A headset's long press (the button on a wired
 * one's cable) sends VOICE_SEARCH_HANDS_FREE while the phone is locked and WEB_SEARCH while it is in use (issue #172):
 * WEB_SEARCH without words to look up is that button; with words it is another app's search, which Buddy leaves.
 */
public final class AssistActivity extends Activity {
    /** Is Buddy the phone's assistant app? */
    static boolean held(Context c) {
        android.app.role.RoleManager roles = c.getSystemService(android.app.role.RoleManager.class);
        return roles != null && roles.isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT);
    }

    /**
     * The headset and car buttons (the AssistButtons alias) answer only while Buddy is the assistant app: looked at
     * when Buddy starts, comes to the front, or is called as the assistant (Android says nothing when it changes).
     */
    static void syncButtons(Context c) {
        try {
            int want = held(c) ? android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    : android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
            android.content.ComponentName alias = new android.content.ComponentName(c, c.getPackageName() + ".AssistButtons");
            android.content.pm.PackageManager pm = c.getPackageManager();
            if (pm.getComponentEnabledSetting(alias) != want) pm.setComponentEnabledSetting(alias, want, android.content.pm.PackageManager.DONT_KILL_APP);
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        syncButtons(this);
        // exported, as the system needs: only while the user has picked Buddy as the assistant app does it answer, so
        // another app can't make it listen (launching "the user's assistant" is open to any app, by Android's design)
        if (!held(this)) {
            finish();
            return;
        }
        String act = getIntent() == null ? null : getIntent().getAction();
        boolean web = android.speech.RecognizerIntent.ACTION_WEB_SEARCH.equals(act);
        if (web) {
            String q = getIntent().getStringExtra(android.app.SearchManager.QUERY);
            if (q != null && !q.trim().isEmpty()) {
                finish();
                return;
            }
        }
        boolean button = web || Intent.ACTION_VOICE_COMMAND.equals(act)
                || android.speech.RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE.equals(act);
        // the user's choice (issue #80): not from the lock screen or standby. That holds for the headset's and car's
        // buttons too: any app can send what they send, and nothing tells Buddy which one did (with "Only when
        // unlocked" off they work on the lock screen, issue #119)
        android.app.KeyguardManager lock = getSystemService(android.app.KeyguardManager.class);
        android.os.PowerManager pm = getSystemService(android.os.PowerManager.class);
        // (a dark screen too: with no lock set, or in the minutes before the lock comes on, the keyguard says "unlocked")
        if (Prefs.assistUnlockedOnly(this) && ((lock != null && lock.isKeyguardLocked()) || (pm != null && !pm.isInteractive()))) {
            finish();
            return;
        }
        BuddyService svc = BuddyService.get();
        if (button && svc != null) HeadsetMic.start(this); // (before it listens: the headset's microphone, not the phone's)
        Bubble bubble = svc == null ? null : svc.bubble();
        if (bubble != null) bubble.assist(); // hidden or not: assist() opens the chat when it is
        else startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
    }
}
