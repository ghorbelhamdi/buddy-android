package app.buddy.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.HashMap;
import java.util.Map;

/**
 * Buddy MCP's accessibility service: the screen layer's, with nothing around it. It has no bubble and starts no agent;
 * what it needs of the app it asks McpScreenHost.
 */
public final class McpAccessService extends ScreenService {
    private PillOverlay pill;
    /** Gestures and screenshots under way that nothing of this app may be in the way of. */
    private int passing;
    private boolean locked;
    /** Buddy Code heard that screen access is on. */
    private boolean said;

    /** The service while it is connected, else null (any thread). */
    static McpAccessService on() {
        return (McpAccessService) ScreenService.get();
    }

    @Override
    void connected() {
        Theme.load(this);
        pill = new PillOverlay(this);
        locked = ScreenHost.get().locked();
        McpScreenHost.cards().setLocked(locked);
        McpScreenHost.cards().setService(this);
        McpScreen.changed();
        said = true;
        McpScreenHost.session().tell(McpProtocol.event(McpProtocol.EVENT_ON, null));
        McpNotice.accessOn(this);
    }

    /** Off stays off until the user turns it on again: this app never does, it only says so. */
    @Override
    public boolean onUnbind(Intent intent) {
        boolean again = super.onUnbind(intent);
        if (on() == null && !McpScreenHost.pairs().all().isEmpty()) McpNotice.accessOff(this);
        return again;
    }

    @Override
    void disconnected() {
        removeWindows();
        McpScreen.changed();
        if (!said) return;
        said = false;
        McpScreenHost.session().tell(McpProtocol.event(McpProtocol.EVENT_OFF, null));
    }

    @Override
    void removeWindows() {
        McpScreenHost.cards().setService(on());
        if (pill != null) pill.hide();
    }

    // ------------------------------------------------------------------ the card and the pill

    // An overlay of an accessibility service shows over the lock screen, where anyone could answer it.

    @Override
    void onLock(boolean now) {
        setLocked(now);
    }

    @Override
    void onUnlocked(boolean byUser) {
        setLocked(false);
    }

    @Override
    void onScreenOff() {
        setLocked(true);
    }

    private void setLocked(boolean now) {
        locked = now;
        McpScreenHost.cards().setLocked(now); // (nothing happens there when it knows already)
        updatePill();
    }

    @Override
    void onPauseChanged(boolean on) {
        updatePill();
    }

    /**
     * "Paused" is there while the pause is, at the end of the screen that a card leaves free (main thread). Where Android
     * shows no notice of this app's, so no chip either, the pill has the chip's Stop for as long as the chip would be there.
     */
    void updatePill() {
        if (pill == null) return;
        Boolean card = McpScreenHost.cards().cardAtTop();
        PillOverlay.Says says = locked || on() != this ? null : RunControl.paused() ? PillOverlay.Says.PAUSED
                : controlActive() && !noticesShow() ? PillOverlay.Says.AT_WORK : null;
        pill.update(says, card == null || !card);
    }

    @Override
    void onControlChanged() {
        updatePill();
    }

    /** Does Android show the chip? Not with this app's notices off, or those of its channel. */
    private boolean noticesShow() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel channel = nm.getNotificationChannel(RunNotices.CHANNEL);
        return nm.areNotificationsEnabled() && (channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE);
    }

    // ------------------------------------------------------------------ the outlines, while the user reads the question

    /**
     * They look at one of Buddy's apps, to read the question that goes with the outlines: those are out of sight, and what
     * they are around can't be looked up behind it.
     */
    @Override
    boolean marksWait() {
        return Ids.ours(foregroundPkg());
    }

    private static final long GONE_MS = 2000;
    /** What couldn't be looked up: since when, and when last (uptime). */
    private final Map<AccessibilityNodeInfo, long[]> lost = new HashMap<>();

    /** As the app comes back to the front it takes a moment until what is in it can be looked up again. */
    @Override
    boolean mayComeBack(AccessibilityNodeInfo n) {
        long now = SystemClock.uptimeMillis();
        lost.values().removeIf(l -> now - l[1] > 1000);
        long[] l = lost.computeIfAbsent(n, k -> new long[]{now, now});
        l[1] = now;
        return now - l[0] < GONE_MS;
    }

    /** No agent presses a card, and none is in its picture (main thread). */
    @Override
    boolean passThrough(boolean on) {
        passing = Math.max(0, passing + (on ? 1 : -1));
        McpScreenHost.cards().passThrough(passing > 0);
        if (pill != null) pill.passThrough(passing > 0);
        return false;
    }

    // ------------------------------------------------------------------ the user's touch

    /**
     * A card waits: a touch beside it is them looking at what it asks about, and with a card in Buddy Code it is how they
     * get there and answer.
     */
    @Override
    boolean touchExpected() {
        return McpScreenHost.cards().waiting() || McpScreenHost.session().cardOpen();
    }

    @Override
    void onExpectedTouch() {
        McpScreenHost.cards().touched();
    }

    // ------------------------------------------------------------------ the chip

    /** Nobody uses the phone through this app any more: the chip goes, and the watch for the user's touch (main thread). */
    void letGoOfScreen() {
        stopped(); // (all the screen layer does then)
    }

    /** Whose name the chip has now (main thread). */
    private String chipFor;

    /** Another chat may go on with the phone before the chip has gone: its name goes there then. */
    @Override
    boolean chipOutdated() {
        updatePill(); // (its notices may have been switched on or off since)
        return !McpScreenHost.caller(McpCalls.last()).equals(chipFor);
    }

    /** It names the app that uses the phone, and its chat. */
    @Override
    void onChipNotice(Notification.Builder b) {
        ScreenCall c = McpCalls.last();
        chipFor = McpScreenHost.caller(c);
        String chat = McpScreenHost.chat(c);
        b.setSmallIcon(R.drawable.ic_mcp_monochrome)
                .setContentTitle(getString(R.string.mcp_using_title, McpScreenHost.client(c)))
                .setContentText(chat == null ? getString(R.string.mcp_using_text) : getString(R.string.mcp_using_text_chat, chat));
    }

    /**
     * Is an accessibility service of this app on in Android's settings? Each of Buddy's apps has at most one. False too
     * where Android doesn't let an app read that setting (seen on a custom ROM), so for this app's own service being
     * connected counts first (Edition.accessibilityEnabled).
     */
    static boolean listed(Context c, String pkg) {
        String enabled = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null) return false;
        TextUtils.SimpleStringSplitter s = new TextUtils.SimpleStringSplitter(':');
        s.setString(enabled);
        while (s.hasNext()) {
            ComponentName n = ComponentName.unflattenFromString(s.next());
            if (n != null && pkg.equals(n.getPackageName())) return true;
        }
        return false;
    }
}
