package app.buddy.assistant;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.WindowManager;
import android.widget.FrameLayout;

import static app.buddy.assistant.Ui.*;

/**
 * The background browser full screen (see BrowserPanel): a chat's tab, from its live card, or the user's own tab from
 * Settings, where they sign in to sites for the agents.
 */
public class BrowserActivity extends Screen implements Browser.Listener {
    /** The tab shown full screen while this is in front, or null (the bubble then leaves out its thumbnail). */
    static volatile String front;
    private BrowserPanel panel;
    /** Opened for an agent's question (ask with browser_highlight): it closes once the question is answered. */
    private boolean guided;
    private String key;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (!Browser.available(this)) {
            finish();
            return;
        }
        key = getIntent().getStringExtra("key");
        if (key == null) key = Browser.USER;
        guided = getIntent().getBooleanExtra("guided", false);
        panel = new BrowserPanel(this, key, true);
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(panel);
        setContentView(frame);
        Browser.start(this);
        if (guided) {
            Browser.addListener(this);
            cancelGuided(this, key); // (opened: its notification has done its job)
        }
    }

    private static final String GUIDED = "guided";

    /**
     * An agent's question waits for the user's step on this page (ask with browser_highlight), and Android won't let
     * Buddy open it from the background: a notification opens it on a tap, which Android allows.
     */
    static void notifyGuided(Context c, String key, String question) {
        RunNotices.channel(c);
        PendingIntent open = PendingIntent.getActivity(c, key.hashCode(), new Intent(c, BrowserActivity.class)
                        .putExtra("key", key).putExtra("guided", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(c, RunNotices.CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(c.getString(R.string.browser_guided_open))
                .setContentText(question)
                .setStyle(new Notification.BigTextStyle().bigText(question))
                .setContentIntent(open).setAutoCancel(true).build();
        try {
            c.getSystemService(NotificationManager.class).notify(GUIDED, key.hashCode(), n);
        } catch (SecurityException ignored) { // notifications off: the question in the chat still says it
        }
    }

    /** The question was answered, or the page opened. */
    static void cancelGuided(Context c, String key) {
        c.getSystemService(NotificationManager.class).cancel(GUIDED, key.hashCode());
    }

    @Override
    public void onBrowserChanged() {
        if (guided && Browser.marks(key) == null) finish(); // the user answered: back to where they were
    }

    @Override
    protected void onDestroy() {
        Browser.removeListener(this);
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (panel != null) panel.setShown(true);
        front = key;
        bubbleRefresh();
    }

    @Override
    protected void onPause() {
        if (panel != null) panel.setShown(false);
        front = null;
        bubbleRefresh();
        super.onPause();
    }

    private static void bubbleRefresh() {
        ScreenLayer screen = BuddyCore.get().screen();
        if (screen != null) screen.browserScreenChanged();
    }
}
