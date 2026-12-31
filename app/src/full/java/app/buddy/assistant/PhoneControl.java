package app.buddy.assistant;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

/** The switch records intent. Only a live connection gives a tool access to the screen. */
final class PhoneControl {
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final int NOTICE = 154;
    private static int request;
    private static long pendingUntil;

    static void changed() {
        if (Screen.foreground instanceof SetupActivity) ((SetupActivity) Screen.foreground).refreshControl();
        if (Screen.foreground instanceof AsideActivity) ((AsideActivity) Screen.foreground).refresh();
        PhoneControlTile.changed();
        WebDevices.changed();
    }

    static boolean pending() {
        return android.os.SystemClock.elapsedRealtime() < pendingUntil;
    }

    static void set(Context c, boolean on) {
        FullFeatures full = Edition.full();
        if (full == null) return; // only the full Buddy has phone control
        int mine = ++request;
        pendingUntil = 0;
        c.getSystemService(NotificationManager.class).cancel(NOTICE);
        if (!on) {
            BuddyService.turnOff(c);
            Aside.othersOff(c);
            return;
        }
        Activity a = c instanceof Activity ? (Activity) c : Screen.foreground;
        if (a == null && !Prefs.a11yConsent(c)) {
            continueOnPhone(c);
            return;
        }
        Context app = c.getApplicationContext();
        Runnable enable = () -> {
            if (mine != request) return;
            pendingUntil = 0;
            Prefs.setPhoneControl(app, true);
            changed();
            if (BuddyService.get() != null) return;
            if (Aside.active()) { // (only away for an app: back now)
                Aside.end(true);
            } else {
                Aside.overrule(app);
                BuddyCore.get().awaitScreen();
                BuddyService.restoreAccess(app, true);
            }
            awaitConnection(app, mine);
        };
        if (a == null) enable.run();
        else {
            pendingUntil = android.os.SystemClock.elapsedRealtime() + 5 * 60_000L;
            full.disclose(a, enable, () -> {
                if (mine != request) return;
                pendingUntil = 0;
                changed();
            });
        }
    }

    /** The helper answers asynchronously. Fall back to the system screen if it couldn't do it. */
    private static void awaitConnection(Context app, int mine) {
        if (request != mine || !Prefs.accessWanted(app) || BuddyService.get() != null) return;
        if (BuddyService.accessRestoring()) {
            main.postDelayed(() -> awaitConnection(app, mine), 300);
        } else if (Screen.foreground != null && !PhoneControlTile.inUse()) { // (not behind Quick Settings)
            Edition.full().openAccessibility(Screen.foreground, null); // (set() has checked full)
        } else if (!Aside.active() || PhoneControlTile.inUse()) continueOnPhone(app); // (else its own notice says it)
    }

    /**
     * Buddy's settings, which switch it on: with the disclosure, and Android's page where Buddy can't do it itself. Made
     * anew each time: settings that are still open further down would only come to the front, and ask nothing.
     */
    static Intent settings(Context c) {
        return new Intent(c, SetupActivity.class).putExtra("phoneControl", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
    }

    static PendingIntent openSettings(Context c) {
        return PendingIntent.getActivity(c, NOTICE, settings(c), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /**
     * Those settings, at once after a tap on the tile in Quick Settings. Else (approved from the shade with Buddy in the
     * background) in a notification: Android needs a user tap to open an activity.
     */
    static void continueOnPhone(Context c) {
        pendingUntil = android.os.SystemClock.elapsedRealtime() + 5 * 60_000L;
        if (PhoneControlTile.openSettings()) return;
        RunNotices.channel(c);
        Notification n = new Notification.Builder(c, RunNotices.CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(c.getString(R.string.phone_control))
                .setContentText(c.getString(R.string.onboarding_access_open))
                .setContentIntent(openSettings(c)).setAutoCancel(true).build();
        try {
            c.getSystemService(NotificationManager.class).notify(NOTICE, n);
        } catch (SecurityException ignored) {
        }
    }

    private PhoneControl() {
    }
}
