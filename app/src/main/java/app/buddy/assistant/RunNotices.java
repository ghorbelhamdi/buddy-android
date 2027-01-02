package app.buddy.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

/**
 * The quiet notification channel for notices about Buddy's work (a chat working, a run that ended or waits, live
 * voice, files sent to Linux, a question that needs the browser page, and the full Buddy's control chip), and the
 * notices a chat's run posts when it ends or waits. Every app has them, so they live apart from the screen code.
 */
final class RunNotices {
    /**
     * The channel's id. It stays the one the control chip always used: Android keeps the user's settings for a
     * channel by its id, so the full Buddy's users keep theirs across updates.
     */
    static final String CHANNEL = "control";
    private static final String TAG = "run_end";

    /**
     * Creates the channel, or renames it to this app's name for it: quiet, no sound or vibration. The full Buddy and
     * Buddy MCP name it for an agent using the phone, as the control chip was its first notice; Buddy Code never
     * operates the phone, so there it's named for Buddy's work.
     */
    static void channel(Context c) {
        final boolean phone = Edition.FULL || Edition.MCP; // (a constant: javac keeps only this app's strings)
        NotificationChannel ch = new NotificationChannel(CHANNEL,
                c.getString(phone ? R.string.control_channel_name : R.string.work_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT);
        ch.setDescription(c.getString(phone ? R.string.control_channel_description : R.string.work_channel_description));
        ch.setSound(null, null);
        ch.enableVibration(false);
        c.getSystemService(NotificationManager.class).createNotificationChannel(ch);
    }

    /** A chat on Auto waits for a free agent (every one at its limit or overloaded): what its note says. */
    static void notifyWaiting(Context c, Sessions.Session ses, String note) {
        channel(c);
        PendingIntent open = PendingIntent.getActivity(c, ses.id.hashCode(), new Intent(c, ChatActivity.class)
                        .putExtra("id", ses.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(c.getString(R.string.auto_waiting_card))
                .setContentText(ses.incognito ? null : note)
                .setStyle(ses.incognito ? null : new Notification.BigTextStyle().bigText(note))
                .setLocalOnly(ses.incognito)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build();
        try {
            c.getSystemService(NotificationManager.class).notify(TAG, ses.id.hashCode(), n);
        } catch (SecurityException ignored) { // notifications off: the chat says it
        }
    }

    /**
     * A long-task chat's run ended: one notification with how it went, opening the chat. The full Buddy's control chip
     * has its own notification while the agent acts; this one comes once, at the end, and goes when tapped. An
     * incognito chat's says only that it ended, here and in notifyWaiting: what it is about stays in the chat.
     * With Reply from notifications on, it has a Reply, and the answer to one (ses.answerNotice) alerts.
     */
    static void notifyEnded(Context c, Sessions.Session ses) {
        final boolean reply = ReplyNotices.takes(c, ses);
        if (ses.answerNotice) {
            ReplyNotices.channel(c);
            WatchDesk.told(ses.id); // (a task from a watch gets no second one)
        } else channel(c);
        // (interrupted: Android closed Buddy in the middle of it, and outcome is still an earlier run's)
        int title = ses.interrupted ? R.string.run_end_failed : "stopped".equals(ses.outcome) ? R.string.run_end_stopped
                : "failed".equals(ses.outcome) ? R.string.run_end_failed : R.string.run_end_done;
        String text = ses.interrupted ? c.getString(R.string.hub_interrupted)
                : ses.outcome == null && !ses.lastReply.isEmpty() ? Ui.linkText(ses.lastReply) : ses.label();
        if (ses.answerNotice && !ses.interrupted && "failed".equals(ses.outcome)) { // (they wrote from elsewhere: why it got no answer)
            String why = ReplyNotices.last(ses, Kind.ERROR);
            if (!why.isEmpty()) text = why;
        }
        PendingIntent open = PendingIntent.getActivity(c, ses.id.hashCode(), new Intent(c, ChatActivity.class)
                        .putExtra("id", ses.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(c, ses.answerNotice ? ReplyNotices.CHANNEL : CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(c.getString(title, title == R.string.run_end_done ? ses.calledName(c) : ses.brainName()))
                .setContentText(ses.incognito ? null : text)
                .setStyle(ses.incognito ? null : new Notification.BigTextStyle().bigText(reply ? NoticeReply.end(text, NoticeReply.TEXT_MAX) : text))
                .setLocalOnly(ses.incognito)
                .setContentIntent(open)
                .setAutoCancel(true);
        if (reply) b.addAction(ReplyNotices.action(c, ses, null));
        post(c, ses.id, b.build());
    }

    /** The chat's one notice about its run: a newer one takes its place. */
    static void post(Context c, String chat, Notification n) {
        try {
            c.getSystemService(NotificationManager.class).notify(TAG, chat.hashCode(), n);
        } catch (SecurityException ignored) { // notifications off: the chat says it
        }
    }

    /** The chat is open now: what its notice says is on the screen. */
    static void seen(Context c, String chat) {
        c.getSystemService(NotificationManager.class).cancel(TAG, chat.hashCode());
    }

    private RunNotices() {
    }
}
