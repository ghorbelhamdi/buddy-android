package app.buddy.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * The buttons of Buddy MCP's notices: Stop on the one shown while an agent uses the phone, Resume and Stop of a task paused
 * for a call, and Deny of the one that says a card waits. No button approves anything (see McpCards). And the notice that
 * screen access is off, whose button opens this app.
 */
public final class McpNotice extends BroadcastReceiver {
    /** Extra for McpMainActivity: what the accessibility service does, and the way to turn it on. */
    static final String EXTRA_TURN_ON = "turn_on";
    private static final String CHANNEL = "mcp_access";
    private static final int NOTICE_ID = 12;

    /**
     * Screen access is off, and an app the user connected needs it. "Turn on" opens this app, which says what the service
     * does before Android's settings: only the user turns it on, there.
     */
    static void accessOff(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        String title = c.getString(R.string.mcp_access_off);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, title, NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, McpMainActivity.class).setIdentifier(CHANNEL)
                .putExtra(EXTRA_TURN_ON, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE);
        try {
            nm.notify(NOTICE_ID, new Notification.Builder(c, CHANNEL)
                    .setSmallIcon(R.drawable.ic_mcp_monochrome)
                    .setContentTitle(title)
                    .setContentText(c.getString(R.string.mcp_access_off_info))
                    .setContentIntent(open)
                    .setOnlyAlertOnce(true)
                    .addAction(new Notification.Action.Builder(null, c.getString(R.string.mcp_turn_on), open).build())
                    .build());
        } catch (SecurityException ignored) { // (notifications off: the app's page says it)
        }
    }

    /** It is on, or nobody needs it any more. */
    static void accessOn(Context c) {
        c.getSystemService(NotificationManager.class).cancel(NOTICE_ID);
    }

    @Override
    public void onReceive(Context c, Intent intent) {
        ScreenService s = ScreenService.get();
        if (ControlIndicator.ACTION_STOP.equals(intent.getAction())) {
            if (s != null) s.takeBackControl();
        } else if (AutoPause.ACTION_RESUME.equals(intent.getAction())) { // "Call ended"
            if (s != null) s.resumeFromShade();
            AutoPause.cancelCallEnded(c); // also when the pause had ended already
        } else if (McpCards.ACTION_DENY.equals(intent.getAction())) {
            McpScreenHost.cards().answerFromNotice(intent.getLongExtra(McpCards.EXTRA_CARD, 0), false, null);
        }
    }
}
