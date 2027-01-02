package app.buddy.assistant;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;

import java.util.ArrayList;
import java.util.List;

/**
 * While a chat works without the phone's screen (on a hidden screen, in the background browser, with Linux tools, or
 * thinking), a quiet notification says so and can stop it. The bubble says the same, but it can be hidden, and with
 * the phone locked or a full-screen app in front nothing else told that an agent was at work. A task on the phone's
 * own screen has the control chip (ControlIndicator), a paused one AutoPause's notification: then this one goes.
 *
 * It is CoreService's notification too, while that runs: "Ready" with no work in the full Buddy, and in Buddy Code what
 * the service runs for (onDemand).
 */
final class WorkNotice implements ChatHub.Listener {
    static final String ACTION_STOP = "app.buddy.assistant.STOP_RUNS", EXTRA_OUTSIDE_ONLY = "outsideOnly",
            EXTRA_OUTSIDE = "outside";
    private static final int ID = 11;

    private final BuddyCore svc;
    /** The chats it names now (null: not showing), so it's posted again only when they change. */
    private String shown;
    /** Nothing was posted or cleared yet: a notice left by an earlier process (killed mid-run) may still be there. */
    private boolean fresh = true;
    private CoreService foreground;

    private final Runnable recheck = this::update;

    WorkNotice(BuddyCore svc) {
        this.svc = svc;
    }

    @Override
    public void onChatsChanged() {
        update();
    }

    @Override
    public void onMessage(Sessions.Session ses, Sessions.Msg msg) {
    }

    /** A run, the control chip or a pause changed (main thread). */
    void update() {
        ScreenLayer screen = svc.localScreen(); // (one in another app has a chip of its own)
        ChatHub hub = ChatHub.get(svc);
        List<String> names = new ArrayList<>();
        Sessions.Session first = hub.latestRunning();
        // a chat on the real screen has the control chip instead; only chats named here are opened or stopped from it
        if (screen != null && (screen.controlActive() || RunControl.paused())) first = null;
        if (first != null) {
            names.add(first.label());
            // (a sub-agent works for its chat, which is named)
            for (Sessions.Session s : hub.sessions.all) if (s.running && s.parent.isEmpty() && s != first) names.add(s.label());
        }
        // sessions from outside Buddy (a paired computer, this phone's terminal) working on the phone: named too,
        // and looked at again a minute on, when one that went quiet no longer counts as working
        java.util.List<String> outside = OutsideSessions.outsideActive();
        // one on the real screen has the control chip (Buddy Code without a screen has neither: it names them all)
        if (!Edition.ON_DEMAND_SERVICE || screen != null) outside.removeIf(k -> !OutsideSessions.outsideHidden(k));
        for (String k : outside) names.add(OutsideSessions.outsideName(svc, k));
        svc.mainHandler().removeCallbacks(recheck);
        if (!outside.isEmpty()) svc.mainHandler().postDelayed(recheck, 15_000);
        if (Edition.ON_DEMAND_SERVICE) {
            OutsideSessions.hold(svc, outside);
            onDemand(first, names, outside);
            return;
        }
        String key = first != null ? first.id : outside.isEmpty() ? "" : outside.get(0);
        // (which sessions too: two computers can have the same name, and Stop must stop the ones named now; the name in the title too)
        String want = names.isEmpty() ? null : key + "\n" + android.text.TextUtils.join(", ", names) + "\n"
                + android.text.TextUtils.join(",", outside) + "\n" + Prefs.assistant(svc);
        // Buddy is off for an app the user has open: this notice says so, and when it comes back
        FullFeatures full = Edition.full();
        final String aside = full == null ? null : full.asideNotice(svc, null);
        if (aside != null) want = aside + "\n" + want;
        // nothing at work: chats can start, and with phone control off that is what the notice says (it is why there is one)
        final boolean off = full != null && !Prefs.accessWanted(svc);
        // (on, but its service isn't there: no chat can start)
        final boolean gone = full != null && !off && svc.localScreen() == null && !SetupState.aside();
        final String idle = off ? full.controlOff(svc, null) : gone ? full.controlGone(svc) : svc.getString(R.string.conn_status_ready);
        final String now = want == null && foreground != null ? idle : want;
        if (!fresh && java.util.Objects.equals(now, shown)) return;
        boolean promote = fresh && foreground != null;
        fresh = false;
        shown = now;
        NotificationManager nm = svc.getSystemService(NotificationManager.class);
        if (want == null && foreground == null) {
            nm.cancel(ID);
            return;
        }
        RunNotices.channel(svc);
        PendingIntent stop = PendingIntent.getBroadcast(svc, ID, new Intent(svc, CoreNotice.class).setAction(ACTION_STOP)
                        .putExtra(EXTRA_OUTSIDE_ONLY, first == null)
                        .putExtra(EXTRA_OUTSIDE, outside.toArray(new String[0])), // the ones it names, no others
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        // a chat's run opens its chat; only outside sessions working: the Sessions tab, where they are listed
        Intent where = want == null ? new Intent(svc, MainActivity.class) : first != null ? new Intent(svc, ChatActivity.class).putExtra("id", first.id)
                : new Intent(svc, MonitorActivity.class);
        PendingIntent open = PendingIntent.getActivity(svc, ID,
                where.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder n = new Notification.Builder(svc, RunNotices.CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(want == null ? svc.getString(R.string.app_name) : svc.getString(R.string.work_title, Prefs.assistantShown(svc)))
                .setContentText(want == null ? idle : android.text.TextUtils.join(", ", names))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setContentIntent(open);
        if (aside != null) full.asideNotice(svc, n);
        else if (off && want == null) full.controlOff(svc, n);
        if (!names.isEmpty()) n.addAction(new Notification.Action.Builder(null, svc.getString(R.string.control_stop), stop).build());
        if (promote) {
            foreground.front(ID, n.build());
            return;
        }
        try {
            nm.notify(ID, n.build());
        } catch (SecurityException ignored) { // notifications off: the bubble still says it
        }
    }

    /** Buddy Code: who works now, for reasons(). */
    private List<String> working;

    /** Buddy Code: what goes on, "Running: <chats>" first, then what else CoreService runs for (main thread). */
    List<String> reasons() {
        List<String> l = new ArrayList<>();
        if (working != null && !working.isEmpty()) l.add(svc.getString(R.string.core_why_run, android.text.TextUtils.join(", ", working)));
        l.addAll(CoreService.reasons());
        return l;
    }

    /**
     * Buddy Code's notice. Its service runs only for a reason, so the notice always names one, and there is none that
     * says "Ready". A chat or an outside session at work shows also while the service isn't up, as in the full Buddy.
     */
    private void onDemand(Sessions.Session first, List<String> names, List<String> outside) {
        working = names;
        final Sessions.Session live = CodexLive.session();
        List<String> why = reasons();
        if (live != null) { // a call is one notice, this one: its title, its chat (at work or not), then the rest
            why.remove(CodexLive.title());
            if (names.size() == 1 && first == live) why.remove(0); // (that chat working is what a call looks like)
            why.add(0, CodexLive.title());
            why.add(1, live.label());
        }
        final boolean promote = fresh && foreground != null;
        NotificationManager nm = svc.getSystemService(NotificationManager.class);
        // (a call is named also while the service isn't up: End is here)
        if (names.isEmpty() && live == null && (foreground == null || why.isEmpty())) {
            if (foreground == null) {
                if (fresh || shown != null) nm.cancel(ID);
                fresh = false;
                shown = null;
                return;
            }
            // the last reason just ended: the service stops in a few seconds, and "Running" with Stop is over now
            why.add(svc.getString(R.string.core_why_ending));
        }
        // the chat a tap opens: a live call's, or the one at work
        Sessions.Session chat = live != null ? live : first;
        String want = (chat == null ? "" : chat.id) + "\n" + (live != null) + names.isEmpty() + "\n"
                + android.text.TextUtils.join("\n", why) + "\n"
                + android.text.TextUtils.join(",", outside);
        // (a watch's connection and an agent's work are different types of service)
        final boolean types = !fresh && foreground != null && foreground.otherTypes();
        if (!fresh && !types && want.equals(shown)) return;
        fresh = false;
        shown = want;
        RunNotices.channel(svc);
        Intent where = chat != null ? new Intent(svc, ChatActivity.class).putExtra("id", chat.id)
                : new Intent(svc, names.isEmpty() ? MainActivity.class : MonitorActivity.class);
        String more = why.size() < 2 ? null : android.text.TextUtils.join(" \u00b7 ", why.subList(1, why.size()));
        Notification.Builder n = new Notification.Builder(svc, RunNotices.CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(why.get(0))
                .setContentText(more)
                .setStyle(more == null ? null : new Notification.BigTextStyle().bigText(more))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(names.isEmpty() ? Notification.CATEGORY_SERVICE : Notification.CATEGORY_PROGRESS)
                .setContentIntent(PendingIntent.getActivity(svc, ID,
                        where.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        if (live != null) {
            n.setUsesChronometer(true).setShowWhen(true).setWhen(CodexLive.since()).addAction(CodexLive.endAction());
        }
        if (!names.isEmpty()) {
            PendingIntent stop = PendingIntent.getBroadcast(svc, ID, new Intent(svc, CoreNotice.class).setAction(ACTION_STOP)
                            .putExtra(EXTRA_OUTSIDE_ONLY, first == null)
                            .putExtra(EXTRA_OUTSIDE, outside.toArray(new String[0])),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            n.addAction(new Notification.Action.Builder(null, svc.getString(R.string.control_stop), stop).build());
        }
        if (promote) {
            foreground.front(ID, n.build());
            return;
        }
        if (types) {
            try {
                foreground.front(ID, n.build());
                return;
            } catch (RuntimeException ignored) { // it goes on with the types it has, and the notice is posted below
            }
        }
        try {
            nm.notify(ID, n.build());
        } catch (SecurityException ignored) { // notifications off: the chats say it
        }
    }

    void foreground(CoreService service) {
        foreground = service;
        fresh = true;
        update();
    }
}
