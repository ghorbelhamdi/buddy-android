package app.buddy.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * The "Buddy is hidden" notification shown after the bubble is dragged away, and the buttons of the full Buddy's own
 * notices: this one's, the control chip's Stop and the paused task's Resume. CoreNotice has the ones every app posts.
 */
public final class HiddenNotice extends BroadcastReceiver {
    private static final String CHANNEL = "bubble_hidden";
    private static final int ID = 1;
    static final String ACTION_SHOW = "app.buddy.assistant.SHOW_BUBBLE";
    /** Resume, on the notice of a bubble hidden while a task was paused (issue #72). */
    static final String ACTION_RESUME = "app.buddy.assistant.RESUME_HIDDEN";
    /** Turn on now, and Always for this app, on the notice while Buddy is off for an app (Aside). */
    /** "Turn on" on the notice that says phone control is off (WorkNotice). */
    static final String ACTION_CONTROL_ON = "app.buddy.assistant.CONTROL_ON";
    static final String ACTION_ASIDE_ON = "app.buddy.assistant.ASIDE_ON", ACTION_ASIDE_ALWAYS = "app.buddy.assistant.ASIDE_ALWAYS";

    static void show(Context c) {
        show(c, false);
    }

    static void show(Context c, boolean paused) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, c.getString(R.string.notice_channel_name),
                NotificationManager.IMPORTANCE_LOW));
        PendingIntent showBubble = PendingIntent.getBroadcast(c, 0,
                new Intent(c, HiddenNotice.class).setAction(ACTION_SHOW),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent openApp = PendingIntent.getActivity(c, 1,
                new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder nb = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(c.getString(R.string.notice_hidden_title))
                .setContentText(c.getString(R.string.notice_hidden_text))
                .setContentIntent(showBubble)
                .addAction(new Notification.Action.Builder(null, c.getString(R.string.notice_open_chats), openApp).build())
                .setOngoing(false)
                .setAutoCancel(true);
        if (paused) { // the pill that resumes went with the bubble
            nb.addAction(new Notification.Action.Builder(null, c.getString(R.string.menu_resume), PendingIntent.getBroadcast(c, 2,
                    new Intent(c, HiddenNotice.class).setAction(ACTION_RESUME),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build());
        }
        Notification n = nb.build();
        try {
            nm.notify(ID, n);
        } catch (SecurityException ignored) {
            // notifications not allowed; the bubble can still be shown again from Settings
        }
    }

    /** A pause ended: the notice of a bubble hidden during it, if it's still up, without Resume now. */
    static void pauseEnded(Context c) {
        try {
            for (android.service.notification.StatusBarNotification n
                    : c.getSystemService(NotificationManager.class).getActiveNotifications()) {
                if (n.getId() == ID && n.getNotification().actions != null && n.getNotification().actions.length > 1) {
                    show(c, false);
                    return;
                }
            }
        } catch (RuntimeException ignored) {
        }
    }

    static void cancel(Context c) {
        c.getSystemService(NotificationManager.class).cancel(ID);
    }

    /** A button of Buddy's notices that comes here. */
    static PendingIntent button(Context c, String action, int id) {
        return PendingIntent.getBroadcast(c, id, new Intent(c, HiddenNotice.class).setAction(action),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    @Override
    public void onReceive(Context c, Intent intent) {
        // a notice an earlier version posted, before CoreNotice took the buttons of Buddy's work, still sends them here
        if (CoreNotice.handle(c, intent)) return;
        if (ControlIndicator.ACTION_STOP.equals(intent.getAction())) {
            BuddyService s = BuddyService.get();
            if (s != null) s.takeBackControl();
            return;
        }
        if (AutoPause.ACTION_RESUME.equals(intent.getAction())) { // "Call ended": resume the paused task
            BuddyService s = BuddyService.get();
            if (s != null) s.resumeFromShade();
            AutoPause.cancelCallEnded(c); // also when it had ended already
            return;
        }
        if (ACTION_RESUME.equals(intent.getAction())) { // the task goes on; the bubble stays hidden (its notice, plain)
            BuddyService s = BuddyService.get();
            if (s != null && s.paused()) s.resumeFromShade(); // (a pause still on: the one it was shown for)
            show(c, false);
            return;
        }
        if (ACTION_ASIDE_ON.equals(intent.getAction())) {
            if (Aside.active()) PhoneControl.set(c, true); // (a tap that came late: Buddy may have been switched off for good since)
            return;
        }
        if (ACTION_CONTROL_ON.equals(intent.getAction())) { // (off by the user; a late tap finds it on, or away for an app)
            if (Prefs.accessWanted(c) || Aside.active()) return;
            // (before Android 12 the button works on a locked phone too: there Buddy's settings wait for the unlock)
            if (c.getSystemService(android.app.KeyguardManager.class).isKeyguardLocked()) PhoneControl.continueOnPhone(c);
            else PhoneControl.set(c, true);
            return;
        }
        if (ACTION_ASIDE_ALWAYS.equals(intent.getAction())) {
            Aside.always(c);
            return;
        }
        if (!ACTION_SHOW.equals(intent.getAction())) return;
        Prefs.setBubbleEnabled(c, true);
        cancel(c);
        BuddyService svc = BuddyService.get();
        if (svc != null) svc.uiSettingsChanged();
    }
}
