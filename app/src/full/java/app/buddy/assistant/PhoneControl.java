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
            BuddyCore.get().awaitScreen();
            BuddyService.restoreAccess(app, true);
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
        } else if (Screen.foreground != null) Edition.full().openAccessibility(Screen.foreground, null); // (set() has checked full)
        else continueOnPhone(app);
    }

    /** Approved from the shade with Buddy in the background. Android needs a user tap to open an activity. */
    private static void continueOnPhone(Context c) {
        pendingUntil = android.os.SystemClock.elapsedRealtime() + 5 * 60_000L;
        RunNotices.channel(c);
        PendingIntent open = PendingIntent.getActivity(c, NOTICE, new Intent(c, SetupActivity.class)
                        .putExtra("phoneControl", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(c, RunNotices.CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(c.getString(R.string.phone_control))
                .setContentText(c.getString(R.string.onboarding_access_open))
                .setContentIntent(open).setAutoCancel(true).build();
        try {
            c.getSystemService(NotificationManager.class).notify(NOTICE, n);
        } catch (SecurityException ignored) {
        }
    }

    private PhoneControl() {
    }
}
