package app.buddy.assistant;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;

/**
 * Makes it obvious when an agent is operating the phone, so the user knows not to touch it:
 * a status-bar chip (an Android 16 "Live Update", like Google Maps navigation; a plain ongoing
 * notification on older Android), and whatever else the app shows for it (ScreenService.onControlChanged; in the full
 * Buddy the bubble in its "in control" state with a Stop button).
 * Shown from the first phone action until the task ends.
 *
 * No extra overlay windows on purpose: some phones' security features (e.g. OxygenOS "Block
 * suspicious app activities") treat a full-screen overlay from an accessibility app as an attack.
 */
final class ControlIndicator {
    static final String ACTION_STOP = "app.buddy.assistant.STOP_CONTROL";
    private static final int NOTIFICATION_ID = 7;
    /** Idle time before it hides when no Buddy chat is running (e.g. a terminal session using the tools). */
    private static final long IDLE_EXTERNAL_MS = 15_000, IDLE_BUDDY_MS = 4_000, TICK_MS = 1_000;

    private final ScreenService svc;
    private boolean active;
    /** The agent did more than look at the screen since the chip came (see acted). */
    private boolean acted;
    private long lastActivity;

    ControlIndicator(ScreenService svc) {
        this.svc = svc;
    }

    boolean active() {
        return active;
    }

    /** A phone tool was used within the last ms (main thread). */
    boolean recent(long ms) {
        return active && SystemClock.elapsedRealtime() - lastActivity < ms;
    }

    /** Did an agent touch, type or open something since the chip came, or only look at the screen? (main thread) */
    boolean acted() {
        return active && acted;
    }

    /** A phone tool is being used; looks: one that only reads the screen (main thread). */
    void onActivity(boolean looks) {
        if (!looks) acted = true;
        lastActivity = SystemClock.elapsedRealtime();
        if (active) {
            if (Edition.MCP && svc.chipOutdated()) notifyChip();
            return;
        }
        active = true;
        notifyChip();
        svc.onControlChanged();
        svc.autoPauser().start(); // the user taking the phone back pauses it
        svc.mainHandler().postDelayed(tick, TICK_MS);
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!active) return;
            long idle = SystemClock.elapsedRealtime() - lastActivity;
            ScreenHost host = ScreenHost.get();
            // A Buddy chat keeps it on while it thinks between actions; once the run ends it goes away.
            // Sessions outside Buddy (e.g. a terminal) only show their activity, so it times out.
            // The same when every agent went on with something else (Linux commands, files), see phoneLeft.
            if ((idle > IDLE_BUDDY_MS && host.phoneLeft(lastActivity)) || (idle > IDLE_EXTERNAL_MS && !host.runsActive())) {
                end();
            } else {
                svc.mainHandler().postDelayed(this, TICK_MS);
            }
        }
    };

    void end() {
        if (!active) return;
        active = acted = false;
        svc.mainHandler().removeCallbacks(tick);
        svc.autoPauser().stop();
        svc.getSystemService(NotificationManager.class).cancel(NOTIFICATION_ID);
        svc.onControlChanged();
    }

    // ------------------------------------------------------- notification

    private void notifyChip() {
        NotificationManager nm = svc.getSystemService(NotificationManager.class);
        RunNotices.channel(svc); // (shared with the other notices about Buddy's work)
        ScreenHost host = ScreenHost.get();
        PendingIntent stop = PendingIntent.getBroadcast(svc, 2,
                new Intent(svc, host.noticeReceiver()).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent open = PendingIntent.getActivity(svc, 3,
                new Intent(svc, host.home()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Bundle extras = new Bundle();
        // Android 16 Live Update: shows as a chip in the status bar (Notification.EXTRA_REQUEST_PROMOTED_ONGOING)
        extras.putBoolean("android.requestPromotedOngoing", true);
        Notification.Builder b = new Notification.Builder(svc, RunNotices.CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(svc.getString(R.string.control_title, Prefs.assistantShown(svc)))
                .setContentText(svc.getString(R.string.control_text))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setContentIntent(open)
                .addExtras(extras)
                .addAction(new Notification.Action.Builder(null, svc.getString(R.string.control_stop), stop).build());
        String name = Prefs.assistant(svc); // (the chip has room for about seven letters)
        if (android.os.Build.VERSION.SDK_INT >= 36) b.setShortCriticalText(name.length() > 7 ? "Buddy" : name);
        svc.onChipNotice(b);
        try {
            nm.notify(NOTIFICATION_ID, b.build());
        } catch (SecurityException ignored) {
            // notifications off: the bubble still shows it
        }
    }
}
