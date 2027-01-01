package app.buddy.assistant;

import android.app.Notification;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;

/**
 * Keeps BuddyCore reachable while Buddy is in the background. Android 14's specialUse fits an interactive
 * local agent server that waits for tools, callbacks and user decisions. It isn't a file sync or a short task.
 * When Android is already keeping the screen service bound, WorkNotice can go back to appearing only during work.
 *
 * In Buddy Code (Edition.ON_DEMAND_SERVICE) it runs only while something needs it: whoever does long work, or is
 * switched on to be reached, holds a named reason (need) until it is over (release). Without one Android may put Buddy
 * to sleep once it isn't in front, and there is no notification.
 */
public final class CoreService extends Service {
    /** What the service runs for in Buddy Code, in the order its notification names them. */
    enum Why {
        /** A chat's agent works. */
        RUN,
        /** A card waits for the user's answer. */
        CARD,
        /** A session outside Buddy uses its phone tools, or the user wants Buddy reachable for them (terminalTools). */
        OUTSIDE,
        /** A scheduled task or a notification rule's run is due and waits its turn. */
        SCHEDULE,
        /** A schedule starts on an event of the phone, which only a running app hears of. */
        EVENTS,
        /** Other devices, or computers on Tailscale, may connect. */
        DEVICES,
        /** A watch the user added may connect, over Bluetooth: Android has a service type for that alone (ServiceTypes). */
        WATCH,
        /** The SSH server is on. */
        SSH,
        /** A Remote Control session, Claude Code's or Codex's, is on. */
        REMOTE,
        /** Linux, an agent or the background browser is installed, updated or removed. */
        INSTALL,
        /** A model for this phone is downloaded or prepared. */
        DOWNLOAD,
        /** A backup is made or restored. */
        BACKUP,
        /** Files are copied to Linux, saved to Downloads or deleted. */
        FILES,
        /** A shell runs in the Terminal. */
        TERMINAL,
        /** A sign-in waits for the user, who is in the browser. */
        SIGNIN,
        /** A reply is read aloud. */
        SPEECH,
        /**
         * A live voice call without phone control: the user goes on talking with another app in front, which Android lets
         * Buddy hear only through a service of the microphone type (front). CodexLive holds it, and only for a call from
         * the open chat, as Android gives the microphone only to a service started while Buddy is in front. The one
         * reason the full Buddy has too.
         */
        LIVE
    }

    private static volatile CoreService running;
    /**
     * A start was asked for and its onStartCommand hasn't come yet. A second request meanwhile would only race the
     * first, and stopping a service Android still expects to go foreground ends Buddy with a crash.
     */
    private static volatile boolean starting;
    /** Why and when Android last refused to keep Buddy running in the background (English, for Check Buddy). */
    private static volatile String refused;
    /** The last start's id: stopping by it leaves a start that came after it to run. */
    private int lastStart;

    static void ensure(Context c) {
        if (running != null || starting) return;
        starting = true;
        try {
            c.startForegroundService(new Intent(c, CoreService.class));
        } catch (RuntimeException e) {
            // A background wake may not allow a foreground start. The core is live and the next open retries.
            starting = false;
            refused(e);
        }
    }

    /** Android's last refusal, or null if it never refused in this process or the service has run since. */
    static String refused() {
        return refused;
    }

    private static void refused(Exception e) {
        refused = "Android refused to keep Buddy running in the background at "
                + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(new java.util.Date())
                + " (" + e.getClass().getSimpleName() + ")";
    }

    // ------------------------------------------------------------------ Buddy Code: only while it is needed

    /**
     * After the last reason ends the service stays this long: what follows on by itself (a team's leader carries on
     * 1.5 s after its run, Team.carryOnSoon) must not have to start it again, which Android refuses in the background.
     */
    private static final long LINGER_MS = 5000;
    /** Between a refusal and its notice: a screen of Buddy's that is just opening asks again by itself. */
    private static final long SAY_MS = 1500;
    private static final String TAG = "continue";

    /** One holder of a reason: the agent, the file, the tab. */
    private static final class Hold {
        final Why why;
        final String key;
        /** What the notification says for it, in the user's language; null when WorkNotice names it itself. */
        String text;
        /** When it ends by itself (elapsedRealtime); 0: when it is released. */
        long until;

        Hold(Why why, String key) {
            this.why = why;
            this.key = key;
        }
    }

    /** What the service is needed for now. This and the two below: under the class's lock. */
    private static final List<Hold> held = new ArrayList<>();
    /** Android refused to start the service for what is held: the next screen of Buddy's asks again (retry). */
    private static volatile boolean denied;
    private static final Runnable IDLE = CoreService::stopIfIdle, SAY = CoreService::sayDenied, SHOW = CoreService::show,
            EXPIRE = CoreService::expire;

    /**
     * The service is needed for this, by this holder, until it says release: any thread. detail is what the notification
     * says for it. Take it where the work starts, while the user is in Buddy: Android lets an app in the background
     * start such a service only after an exact alarm, a restart of the phone or a tap on its notification, or when it is
     * exempt from battery optimization. A refusal is kept, and a notification asks the user to come back (sayDenied).
     *
     * In the full Buddy, whose service always runs without phone control, it is BuddyCore.keepRunning for every reason
     * but LIVE, which changes what the service may do.
     */
    static void need(Context c, Why why, String key, String detail) {
        need(c, why, key, detail, 0);
    }

    /** The same for at most ms, for what may never say that it is over (0: until it is released). */
    static void need(Context c, Why why, String key, String detail, long ms) {
        if (!Edition.ON_DEMAND_SERVICE && why != Why.LIVE) {
            BuddyCore.get().keepRunning();
            return;
        }
        final Context app = c.getApplicationContext();
        final android.os.Handler main = BuddyCore.get().mainHandler();
        synchronized (CoreService.class) {
            Hold h = find(why, key);
            final boolean fresh = h == null;
            if (fresh) held.add(h = new Hold(why, key));
            final boolean said = java.util.Objects.equals(h.text, detail);
            h.text = detail;
            h.until = ms <= 0 ? 0 : SystemClock.elapsedRealtime() + ms;
            if (ms > 0) main.postDelayed(EXPIRE, ms + 500);
            // (one more try for a new reason only: the same one was just refused)
            if (fresh || !denied) start(app, why == Why.LIVE);
            if (!fresh && said) return; // (nothing new to show)
        }
        main.removeCallbacks(SHOW);
        main.post(SHOW);
    }

    /** That holder is done with it (any thread). The service stops LINGER_MS after the last one. */
    static void release(Context c, Why why, String key) {
        if (!Edition.ON_DEMAND_SERVICE && why != Why.LIVE) return;
        final android.os.Handler main = BuddyCore.get().mainHandler();
        synchronized (CoreService.class) {
            Hold h = find(why, key);
            if (h == null) return;
            held.remove(h);
            if (Edition.ON_DEMAND_SERVICE && held.isEmpty()) { // (the full Buddy's service goes on, as before the call)
                if (denied) { // nothing left to continue
                    denied = false;
                    sayNothing(c);
                }
                main.removeCallbacks(IDLE);
                main.postDelayed(IDLE, LINGER_MS);
            }
        }
        if (why == Why.LIVE) main.post(CoreService::stopHearing);
        main.removeCallbacks(SHOW);
        main.post(SHOW);
    }

    /**
     * Buddy may start the service now (a screen of its own is in front, the user answered from a notification, an exact
     * alarm came): if Android refused it before and it is still needed, ask again.
     */
    static void retry(Context c) {
        synchronized (CoreService.class) {
            if (denied && !held.isEmpty()) start(c.getApplicationContext(), false);
        }
    }

    /**
     * Android refused the service while it is needed. A task that is due waits then: without the service Android would
     * put Buddy to sleep seconds into its run.
     */
    static boolean denied() {
        return denied;
    }

    /** The service runs, so work Buddy starts by itself isn't cut off. */
    static boolean up() {
        return running != null;
    }

    /** It runs, or Android took a start that is on its way. */
    static boolean coming() {
        return running != null || starting;
    }

    /** Who holds this reason now. */
    static List<String> holders(Why why) {
        List<String> l = new ArrayList<>();
        synchronized (CoreService.class) {
            for (Hold h : held) if (h.why == why) l.add(h.key);
        }
        return l;
    }

    /** What the service runs for, for its notification: each once, in the order of Why. */
    static List<String> reasons() {
        List<String> l = new ArrayList<>();
        synchronized (CoreService.class) {
            for (Why w : Why.values())
                for (Hold h : held) if (h.why == w && h.text != null && !l.contains(h.text)) l.add(h.text);
        }
        return l;
    }

    /** Call holding the lock. */
    private static Hold find(Why why, String key) {
        for (Hold h : held) if (h.why == why && h.key.equals(key)) return h;
        return null;
    }

    /**
     * Call holding the lock. again: also while it runs, for a new reason that changes its types: onStartCommand sets
     * them, and Android looks at such a start anew, so a service that came up in the background gets the microphone too.
     */
    private static void start(Context app, boolean again) {
        if (starting || running != null && !again) return;
        starting = true;
        try {
            app.startForegroundService(new Intent(app, CoreService.class));
        } catch (RuntimeException e) { // (Android 12+: ForegroundServiceStartNotAllowedException)
            starting = false;
            refused(e);
            if (Edition.ON_DEMAND_SERVICE) deny();
        }
    }

    private static void deny() {
        denied = true;
        android.os.Handler main = BuddyCore.get().mainHandler();
        main.removeCallbacks(SAY);
        main.postDelayed(SAY, SAY_MS);
    }

    private static void show() {
        BuddyCore.get().workNotice.update();
        if (denied && !starting && !BuddyCore.get().mainHandler().hasCallbacks(SAY)) sayDenied(); // (what is held now)
    }

    /** The refused service's notice, with what waits for it: a tap opens Buddy, whose screen asks again (retry). */
    private static void sayDenied() {
        final Context c = BuddyCore.get();
        if (Screen.foreground != null) { // Buddy is in front meanwhile
            retry(c);
            return;
        }
        List<String> why = BuddyCore.get().workNotice.reasons();
        String text = android.text.TextUtils.join(" \u00b7 ", why);
        RunNotices.channel(c);
        android.app.PendingIntent open = android.app.PendingIntent.getActivity(c, 12, new Intent(c, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
        android.app.Notification n = new android.app.Notification.Builder(c, RunNotices.CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(c.getString(R.string.core_continue))
                .setContentText(text)
                .setStyle(new android.app.Notification.BigTextStyle().bigText(text))
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .setContentIntent(open)
                .build();
        synchronized (CoreService.class) { // (it may have been let go, or have started, meanwhile)
            if (!denied || starting || held.isEmpty()) return;
            try {
                c.getSystemService(android.app.NotificationManager.class).notify(TAG, 1, n);
            } catch (SecurityException ignored) { // notifications off: the next screen of Buddy's asks again all the same
            }
        }
    }

    /** That notice goes: the service runs, nothing needs it any more, or it is an earlier process's. */
    static void sayNothing(Context c) {
        BuddyCore.get().mainHandler().removeCallbacks(SAY);
        c.getSystemService(android.app.NotificationManager.class).cancel(TAG, 1);
    }

    /** Lets go what was only needed for a time (need with ms). */
    private static void expire() {
        List<Hold> over = new ArrayList<>();
        long now = SystemClock.elapsedRealtime();
        synchronized (CoreService.class) {
            for (Hold h : held) if (h.until > 0 && h.until <= now) over.add(h);
        }
        for (Hold h : over) release(BuddyCore.get(), h.why, h.key);
    }

    /** Main thread, LINGER_MS after the last reason ended. */
    private static void stopIfIdle() {
        final CoreService service;
        synchronized (CoreService.class) {
            // (a start still on its way must go foreground first, or Android ends Buddy: onStartCommand looks again)
            if (!held.isEmpty() || running == null || starting) return;
            service = running;
            running = null; // (from here on a new reason starts it anew)
        }
        service.stopForeground(STOP_FOREGROUND_REMOVE);
        BuddyCore.get().workNotice.foreground(null);
        service.stopSelf(service.lastStart);
    }

    /** The service is in the foreground: what waited for it goes on, and it stops soon if nothing needs it any more. */
    private void ready() {
        final boolean waited;
        synchronized (CoreService.class) {
            waited = denied;
            denied = false;
            if (held.isEmpty()) { // released before it came up, or Android started it again after ending Buddy
                android.os.Handler main = BuddyCore.get().mainHandler();
                main.removeCallbacks(IDLE);
                main.postDelayed(IDLE, LINGER_MS);
            }
        }
        if (!waited) return;
        sayNothing(this);
        Schedules.serviceReady(this);
        Triggers.get(this).wake();
    }

    // ------------------------------------------------------------------ the microphone, during a live call

    /** A live call hears the user through the service (LIVE is held). */
    private static boolean hears() {
        return !holders(Why.LIVE).isEmpty();
    }

    /**
     * In the foreground with this notice (WorkNotice). The types are always given: without them Android takes all that
     * the manifest names, and from Android 14 on it refuses the microphone's to an app in the background or without the
     * microphone permission. So that one is asked for only during a live call, and where it is refused all the same, the
     * call goes deaf in other apps but Buddy keeps its service. The same goes for a watch's type without Nearby devices.
     */
    void front(int id, Notification n) {
        int t = asked = types();
        while (true) {
            try {
                startForeground(id, n, t);
                return;
            } catch (RuntimeException e) { // (a SecurityException, or ForegroundServiceStartNotAllowedException)
                int less = ServiceTypes.less(t);
                if (less == 0) throw e;
                if (ServiceTypes.hears(t)) CodexLive.log("no microphone in other apps: " + e);
                t = less;
            }
        }
    }

    /** The types it last asked Android for; 0 before the first time. Main thread. */
    private int asked;

    /** What it runs for has other types than it asked for: front() again. Main thread. */
    boolean otherTypes() {
        return types() != asked;
    }

    private int types() {
        boolean watch = false, other = false;
        synchronized (CoreService.class) {
            for (Hold h : held) {
                if (h.why == Why.WATCH) watch = true;
                else other = true;
            }
        }
        if (!watch && !other && asked != 0) return ServiceTypes.deaf(asked); // (it stops in a few seconds)
        return ServiceTypes.of(watch && Events.bluetoothAllowed(this), other, hears(), android.os.Build.VERSION.SDK_INT);
    }

    /** Main thread, after a live call: the service, if it still runs, goes on without the microphone's type. */
    private static void stopHearing() {
        CoreService service = running;
        if (service == null || hears()) return;
        try {
            BuddyCore.get().workNotice.foreground(service);
        } catch (RuntimeException ignored) { // it keeps the type until it stops: nothing records with it any more
        }
    }

    // ------------------------------------------------------------------ the service

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        running = this; // (before starting ends: whoever looks in between would start it a second time)
        starting = false;
        lastStart = id;
        try {
            BuddyCore.get().workNotice.foreground(this);
        } catch (RuntimeException e) {
            refused(e);
            release();
            if (Edition.ON_DEMAND_SERVICE) deny();
            return START_NOT_STICKY;
        }
        refused = null; // (it runs now: an earlier refusal in this process is no longer a problem to show)
        if (Edition.ON_DEMAND_SERVICE) {
            ready();
            return START_STICKY;
        }
        // Android already asked for the foreground start above, so stopping now can't crash. The screen service may
        // have connected meanwhile, or Phone control may have been switched on since this start was asked for (or
        // before Android restarted a sticky service): either way the accessibility service is what keeps Buddy.
        // (It is away for an app of the user's: this service keeps Buddy until it is back.)
        if (!Prefs.staysUp(this) && (BuddyCore.get().localScreen() != null || Prefs.accessWanted(this) && !SetupState.aside())) {
            release();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    /** The full Buddy: phone control's service keeps Buddy now, or no run can start until it does. */
    static void release() {
        CoreService service = running;
        if (service == null) return;
        running = null;
        service.stopForeground(STOP_FOREGROUND_REMOVE);
        BuddyCore.get().workNotice.foreground(null);
        service.stopSelf(service.lastStart);
    }

    @Override
    public void onDestroy() {
        if (running == this) {
            running = null;
            BuddyCore.get().workNotice.foreground(null);
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
