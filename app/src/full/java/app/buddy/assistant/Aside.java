package app.buddy.assistant;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Notification;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Display;
import android.view.accessibility.AccessibilityManager;
import android.widget.Toast;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * "Apps that need Buddy off" (issue #227): many bank apps refuse to open while an app like Buddy can read and tap the
 * screen. When the user opens one they picked (AsideActivity), Buddy steps aside: it really switches itself off, has that
 * app opened again from its start, and comes back once they have left it. Nothing is hidden from the app or made up for
 * it, and no agent sees or touches it meanwhile: the phone's tools wait (hold), and the helper refuses all else (Shell).
 *
 * The user still wants phone control, so Prefs.accessWanted stays as it is; what goes by it asks here too, whether the
 * service is only away for a while. The order at the start matters: first the visit is written down, then Buddy's
 * foreground service is up (Android lets it start only while the accessibility service is bound), then the helper is
 * told, and only then does the service go.
 *
 * visit and state change on the main thread; all talk with the helper is on one worker, so it keeps its order.
 */
final class Aside {
    private enum State {
        /** Written down; the service is on its way out. */
        LEAVING,
        AWAY,
        /** Asked to be put back: the service connects in a moment. */
        COMING,
        /** It didn't: only the user can switch Buddy on now, and the notice says so. */
        STUCK
    }

    private static final long TICK_MS = 15_000, FIRST_TICK_MS = 3_000, COMING_MS = 10_000, UNBIND_MS = 4_000, AWAKE_MS = 10_000;
    /** A held tool call waits this long, as in a take-over: Buddy's agents give one 10 minutes, others often one. */
    private static final long HOLD_MS = 8 * 60_000L;

    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static volatile AsideRules.Visit visit;
    private static volatile State state;
    /** Opens when Android has unbound the service that let go. */
    private static volatile CountDownLatch unbound = new CountDownLatch(0);
    /**
     * The user has just switched Buddy on over these apps: not left for them again until they are out of sight. overruled:
     * until when the first look at an app tells which those are; 0: known (main thread).
     */
    private static final Set<String> skip = new HashSet<>();
    private static long overruled;
    private static final long OVERRULED_MS = 60_000;
    /** Looks in a row at a helper that is gone or done, and whether this visit's times are kept (worker). */
    private static int misses;
    private static boolean timed;
    /** Chats with a tool call that waits, which were told so. */
    private static final Set<String> told = ConcurrentHashMap.newKeySet();

    private Aside() {
    }

    // ------------------------------------------------------------------ how it stands (any thread)

    /** Buddy has stepped aside, or couldn't come back yet. */
    static boolean active() {
        return visit != null;
    }

    /** Away for a while, and expected back: not the same as a service that is gone. */
    static boolean away() {
        return visit != null && state != State.STUCK;
    }

    /** Nobody but Aside switches Buddy on now. */
    static boolean keepsOff() {
        return visit != null && (state == State.LEAVING || state == State.AWAY);
    }

    static boolean coming() {
        return visit != null && state == State.COMING;
    }

    /** Somebody is to put Buddy back, and may be doing so just now. */
    static boolean returning() {
        AsideRules.Visit v = visit;
        return v != null && (state == State.COMING || v.way != AsideRules.Way.BY_HAND);
    }

    /** "Off for Birbank", for the tile and wherever Buddy says how it stands; null while it isn't away. */
    static String line(Context c) {
        AsideRules.Visit v = visit;
        return v == null ? null : c.getString(R.string.aside_off_for, v.label);
    }

    /** The app's name; "" while Buddy isn't away. */
    static String label() {
        AsideRules.Visit v = visit;
        return v == null ? "" : v.label;
    }

    /** How Buddy would come back on this phone right now. Asks the helper: not for the main thread. */
    static AsideRules.Way wayNow(Context c) {
        return AsideRules.way(Background.alive(c) ? "on" : null, self(c));
    }

    /**
     * Can Buddy put itself back into Android's list, without the helper? It takes the right to, and a list that names Buddy
     * while it is on: some phones show an app an empty one (issue #41), and writing that back with only Buddy in it would
     * switch the user's others off.
     */
    static boolean self(Context c) {
        AsideRules.Visit v = visit;
        return v != null ? v.self : Background.canSwitchWireless(c) && AsideRules.has(list(c), own(c));
    }

    private static String list(Context c) {
        return Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
    }

    private static String own(Context c) {
        return new ComponentName(c, BuddyService.class).flattenToString();
    }

    // ------------------------------------------------------------------ stepping aside (main thread)

    /** Windows changed, or the phone was unlocked: is an app of the user's list in sight? Costs nothing while that is empty. */
    static void look(BuddyService svc) {
        Set<String> picked = Prefs.asideApps(svc);
        if (picked.isEmpty() || visit != null || BuddyService.get() != svc) return;
        Set<String> inSight = svc.appsOn(Display.DEFAULT_DISPLAY);
        AsideRules.skips(skip, inSight, picked, SystemClock.elapsedRealtime() < overruled);
        if (!inSight.isEmpty()) overruled = 0;
        String pkg = AsideRules.begins(inSight, picked, skip);
        // (not in the dark, where Buddy has just come back: once the user has the phone in hand, see BuddyService.onUnlocked)
        if (pkg != null && svc.getSystemService(PowerManager.class).isInteractive() && !svc.keyguardLocked()) begin(svc, pkg);
    }

    /** Steps aside for this app, on the list or not (the tile). False: it can't be opened again, so nothing was done. */
    static boolean begin(BuddyService svc, String pkg) {
        final Intent launch = svc.getPackageManager().getLaunchIntentForPackage(pkg);
        if (visit != null || launch == null || launch.getComponent() == null) return false;
        final Context app = svc.getApplicationContext();
        final AsideRules.Visit v = new AsideRules.Visit();
        v.pkg = pkg;
        v.label = label(app, pkg);
        v.boot = boot(app);
        v.at = SystemClock.elapsedRealtime();
        v.paused = RunControl.paused();
        v.services = services(app);
        v.self = self(app);
        Prefs.setAside(app, v.save());
        overruled = 0;
        unbound = new CountDownLatch(1);
        state = State.LEAVING;
        visit = v;
        CoreService.ensure(app);
        listen(app, true);
        CodexLive.end(app.getString(R.string.live_ended_paused));
        Toast.makeText(app, app.getString(R.string.aside_toast, v.label), Toast.LENGTH_LONG).show();
        svc.letGo(); // no tools from here on; cards that wait go to the chats
        PhoneControl.changed();
        worker.execute(() -> leave(svc, v, launch));
        return true;
    }

    /** What is known of it by now, unless it is over: nothing may be left of that. */
    private static synchronized void save(Context app, AsideRules.Visit v) {
        if (visit == v) Prefs.setAside(app, v.save());
    }

    /** The service goes, in any case: also when the user has ended the visit by now, which is seen to after this (worker). */
    private static void leave(BuddyService svc, AsideRules.Visit v, Intent launch) {
        final Context app = svc.getApplicationContext();
        misses = 0;
        timed = false;
        HiddenMute.restoreAllNow(app); // (the helper refuses it later on)
        boolean debugging = Prefs.asideDebugging(app);
        // where Buddy switches USB debugging itself, the way back doesn't hang on the helper, which may end with it
        if (debugging && v.self && Settings.Global.getInt(app.getContentResolver(), Settings.Global.ADB_ENABLED, 0) == 1) {
            debugging = false;
            v.usb = true;
            save(app, v);
            usb(app, 0);
            sleep(500);
        }
        Background.forgetScreens();
        Set<String> pkgs = new HashSet<>(Prefs.asideApps(app));
        pkgs.add(v.pkg);
        String answer = ask(app, "aside\t" + String.join(",", v.services) + "\t" + launch.getComponent().flattenToString() + "\t"
                + String.join(",", pkgs) + "\t" + (debugging ? 1 : 0) + "\t" + Prefs.asideLeft(app) * 1000L + "\t"
                + Prefs.asideClosed(app) * 1000L + "\t" + Prefs.asideDark(app) * 1000L, 3_000);
        v.way = AsideRules.way(answer, v.self);
        v.took = answer != null;
        v.mcpOn = answer == null && v.services.size() > 1; // no helper: Buddy can take only itself out of Android's list
        save(app, v);
        if (answer == null) main.post(() -> {
            // (in this order: without its service Buddy may not open an app any more)
            try {
                Background.startOnUserScreen(svc, launch.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            } catch (Exception ignored) { // (the app stays as it is, in front)
            }
            svc.disableSelf();
        });
        try {
            if (!unbound.await(UNBIND_MS, TimeUnit.MILLISECONDS)) { // the helper didn't manage: Buddy's own way out
                main.post(svc::disableSelf);
                unbound.await(UNBIND_MS, TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException ignored) {
        }
        if (answer == null) Prefs.setAsideLast(app, "off after " + (SystemClock.elapsedRealtime() - v.at)
                + " ms, without background mode's helper");
        // (asked again: a helper that only answered too late sees to the way back all the same)
        final boolean byHand = v.way == AsideRules.Way.BY_HAND && !AsideRules.sees(ask(app, "aside", 3_000));
        main.post(() -> {
            if (visit != v || state != State.LEAVING) return;
            if (byHand && AsideRules.plainOff(v.way, Prefs.asideApps(app).contains(v.pkg))) {
                PhoneControl.set(app, false);
                return;
            }
            state = State.AWAY;
            changed();
            main.postDelayed(tick, FIRST_TICK_MS);
        });
    }

    /** The service that let go is unbound (BuddyService.onDestroy). */
    static void unbound() {
        unbound.countDown();
    }

    /** Buddy's own service, then those of Buddy's other apps that are on: Buddy MCP's reads the screen just the same. */
    private static List<String> services(Context c) {
        List<String> l = new ArrayList<>();
        l.add(own(c));
        for (AccessibilityServiceInfo i : on(c)) {
            ServiceInfo s = i.getResolveInfo().serviceInfo;
            String name = new ComponentName(s.packageName, s.name).flattenToString();
            if (Ids.ours(s.packageName) && !l.contains(name)) l.add(name);
        }
        return l;
    }

    /** Those of Buddy's other apps in Android's list, as it is right now. */
    private static List<String> others(Context c) {
        List<String> l = new ArrayList<>(services(c));
        String listed = list(c);
        if (listed != null) for (String s : listed.split(":")) {
            ComponentName n = ComponentName.unflattenFromString(s);
            if (n != null && Ids.ours(n.getPackageName()) && !l.contains(n.flattenToString())) l.add(n.flattenToString());
        }
        l.remove(own(c));
        return l;
    }

    /**
     * The user switched phone control off, for good or until they switch it on again. Buddy MCP reads and taps the screen
     * just the same, and an app that refuses beside Buddy refused beside it too: it goes off with Buddy, and comes back with
     * it (othersOn). Where nobody can switch it, the user is told. (After what the end of a visit put back: same worker.)
     */
    static void othersOff(Context c) {
        final Context app = c.getApplicationContext();
        worker.execute(() -> {
            List<String> others = others(app);
            if (others.isEmpty()) return;
            // (Buddy's own as well: it is just leaving that list, and one read before and written after would have it back)
            List<String> gone = new ArrayList<>(others);
            gone.add(own(app));
            if (ask(app, "off\t" + String.join(",", gone), 5_000) != null || Background.canSwitchWireless(app)
                    && AsideRules.has(list(app), others.get(0)) && write(app, AsideRules.without(list(app), gone)))
                Prefs.setAsideOffToo(app, String.join(",", others));
            else main.post(() -> android.widget.Toast.makeText(app, R.string.aside_mcp, android.widget.Toast.LENGTH_LONG).show());
        });
    }

    /** Phone control is on again: what went off with it is as it was, unless it was uninstalled meanwhile. */
    static void othersOn(Context c) {
        final Context app = c.getApplicationContext();
        if (Prefs.asideOffToo(app) == null) return;
        worker.execute(() -> {
            String was = Prefs.asideOffToo(app);
            if (was == null) return;
            List<String> there = new ArrayList<>();
            for (String s : was.split(",")) {
                try {
                    app.getPackageManager().getServiceInfo(ComponentName.unflattenFromString(s), 0);
                    there.add(s);
                } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
                }
            }
            if (there.isEmpty() || ask(app, "back\t" + String.join(",", there), 10_000) != null
                    || self(app) && write(app, AsideRules.with(list(app), there))) Prefs.setAsideOffToo(app, null);
        });
    }

    /** Android's list, where Buddy may write it. */
    private static boolean write(Context app, String services) {
        try {
            return Settings.Secure.putString(app.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, services);
        } catch (SecurityException e) { // (the right went meanwhile)
            return false;
        }
    }

    /** All accessibility services that are on, the user's others too. */
    static List<AccessibilityServiceInfo> on(Context c) {
        return c.getSystemService(AccessibilityManager.class).getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
    }

    // ------------------------------------------------------------------ while Buddy is away

    private static final Runnable tick = () -> worker.execute(Aside::check);

    /** Is the helper still there, and does it still see to it? (worker) */
    private static void check() {
        final AsideRules.Visit v = visit;
        if (v == null || state != State.AWAY) return;
        final Context app = BuddyApp.context();
        final String answer = ask(app, "aside", 3_000), seen = AsideRules.sees(answer) ? AsideRules.part(answer, 1) : null;
        if (seen != null) { // (maybe one that answered too late at the start: it took Buddy MCP out as well)
            v.took = true;
            v.mcpOn = false;
        }
        misses = AsideRules.missed(answer, v.took) ? misses + 1 : 0;
        final AsideRules.Tick now = AsideRules.tick(answer, misses, v.took);
        String times = timed ? null : AsideRules.times(answer, v.at);
        if (times != null) {
            timed = true;
            Prefs.setAsideLast(app, times);
        }
        main.post(() -> {
            if (visit != v || state != State.AWAY) return;
            if (now == AsideRules.Tick.OVER) {
                end(false);
                return;
            }
            // (one that came up since doesn't watch the app, but it can put Buddy back once the screen has been off)
            if (now == AsideRules.Tick.GONE || !AsideRules.missed(answer, v.took)) v.way = AsideRules.way(answer, v.self);
            if (seen != null && !seen.equals(v.pkg)) { // (another app of the list by now)
                v.pkg = seen;
                v.label = label(app, seen);
            }
            save(app, v);
            changed();
            if (now != AsideRules.Tick.GONE) main.postDelayed(tick, TICK_MS); // (until another helper is up: helperStarted)
        });
    }

    private static final Runnable dark = () -> {
        if (visit != null && state == State.AWAY && visit.way == AsideRules.Way.WHEN_DARK) end(false);
    };

    private static final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            main.removeCallbacks(dark);
            if (Intent.ACTION_SCREEN_OFF.equals(i.getAction())) {
                // (awake for as long as it takes, and a little: asleep, neither the helper's time nor this one would pass)
                long wait = Prefs.asideDark(c) * 1000L;
                stayAwake(c, wait + AWAKE_MS);
                main.postDelayed(dark, wait);
            } else if (Intent.ACTION_SCREEN_ON.equals(i.getAction())) {
                stayAwake(c, 0);
            } else if (Intent.ACTION_SHUTDOWN.equals(i.getAction()) && visit != null) {
                // the helper ends with the phone, and nobody would put Buddy back after the restart
                AsideRules.Visit v = visit;
                try {
                    worker.submit(() -> putBack(c, v, off(c, v))).get(1, TimeUnit.SECONDS);
                } catch (Exception ignored) { // (processStarted sees to it then)
                }
            }
        }
    };
    private static boolean listening;

    private static void listen(Context app, boolean on) {
        if (on == listening) return;
        listening = on;
        if (!on) {
            app.unregisterReceiver(screen);
            if (awake != null && awake.isHeld()) stayAwake(app, AWAKE_MS); // (what is left to put back, with the screen still off)
            return;
        }
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SHUTDOWN);
        app.registerReceiver(screen, f);
    }

    /** Keeps Android awake with the screen off. Never longer than something waits for it: that can be an hour (main thread). */
    private static PowerManager.WakeLock awake;

    /** Awake for so long from now on, whatever it was before; 0: no longer. */
    private static void stayAwake(Context c, long ms) {
        if (awake == null) {
            if (ms == 0) return;
            awake = c.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "buddy:aside");
            awake.setReferenceCounted(false);
        }
        if (ms > 0) awake.acquire(ms);
        else if (awake.isHeld()) awake.release();
    }

    /** Android ended Buddy's process while it was away, or the phone was restarted: it still is. Before anything looks. */
    static void processStarted(Context c) {
        AsideRules.Visit v = AsideRules.Visit.read(Prefs.aside(c));
        if (v == null) return;
        state = State.AWAY;
        visit = v;
        listen(c.getApplicationContext(), true);
        if (!c.getSystemService(PowerManager.class).isInteractive()) main.postDelayed(dark, Prefs.asideDark(c) * 1000L); // (it went off unheard)
        if (v.boot == boot(c)) main.postDelayed(tick, FIRST_TICK_MS);
        else main.post(() -> end(false));
    }

    // ------------------------------------------------------------------ coming back

    /** The user switches Buddy on: over an app of the list that is open now, too (main thread; see skip). */
    static void overrule(Context app) {
        overruled = Prefs.asideApps(app).isEmpty() ? 0 : SystemClock.elapsedRealtime() + OVERRULED_MS;
    }

    /**
     * Buddy on again now: the user wants it (byUser), or nobody else sees to it (main thread). Apps of the list may still
     * be in front: Buddy then stays on beside them, until they have been out of sight (skip).
     */
    static void end(boolean byUser) {
        final AsideRules.Visit v = visit;
        if (v == null || state == State.COMING) return;
        final Context app = BuddyApp.context();
        state = State.COMING;
        main.removeCallbacks(tick);
        overruled = 0;
        if (byUser) overrule(app);
        worker.execute(() -> {
            usbBack(app, v);
            // (in the list all the same: the helper may end right after that, with the debugging it switched on again)
            boolean back = putBack(app, v, off(app, v)) || AsideRules.has(list(app), own(app));
            main.post(() -> {
                if (visit == v) main.postDelayed(late, back ? COMING_MS : 0); // (nobody to wait for: only the user can)
            });
        });
        changed();
    }

    private static final Runnable late = () -> {
        if (!coming()) return;
        state = State.STUCK;
        changed();
    };

    /** The service is back, whoever switched it on (main thread; before the rest of Buddy takes it). */
    static void connected(BuddyService svc) {
        final AsideRules.Visit v = over();
        if (v == null) return;
        for (String chat : told) BuddyCore.get().tools.noteInChat(chat, svc.getString(R.string.aside_chat_back));
        told.clear();
        main.post(() -> { // (once all of Buddy is there again)
            // (nothing at work any more: a pause would only be in the way of the user's next task)
            if (v.paused && BuddyService.get() == svc && (ScreenHost.get().runsActive() || OutsideSessions.outsideWorkingOnRealScreen()))
                svc.pause();
            Triggers.get(svc).wake(); // notification rules' runs waited
        });
    }

    /** The user switches phone control off meanwhile: Buddy doesn't come back, all else is as it was (main thread). */
    static void cancel() {
        if (over() == null) return;
        told.clear();
        changed();
    }

    /** The visit ends here; what isn't Buddy's own service is put back. Its visit, or null when there was none. */
    private static AsideRules.Visit over() {
        final AsideRules.Visit v = visit;
        if (v == null) return null;
        final Context app = BuddyApp.context();
        synchronized (Aside.class) {
            visit = null;
            Prefs.setAside(app, null);
        }
        listen(app, false);
        main.removeCallbacks(tick);
        main.removeCallbacks(dark);
        main.removeCallbacks(late);
        worker.execute(() -> {
            usbBack(app, v);
            // (harmless where the helper has done it all; it forgets the visit, and puts debugging back)
            List<String> off = off(app, v), others = off.subList(1, off.size());
            boolean done = putBack(app, v, others);
            if (!others.isEmpty()) Prefs.setAsideOwed(app, done ? null : String.join(",", others));
            if (!v.took && ask(app, "ping", 3_000) != null) Background.stay(app); // (one came up meanwhile: see helperStarted)
        });
        return v;
    }

    /** The services this visit switched off. A helper that answered too late at the start took Buddy MCP out too. (worker) */
    private static List<String> off(Context app, AsideRules.Visit v) {
        if (v.mcpOn && AsideRules.sees(ask(app, "aside", 3_000))) v.mcpOn = false;
        return v.off();
    }

    /** Those services on again, by the helper or, without it, by Buddy itself where it can. False: by nobody. (worker) */
    private static boolean putBack(Context app, AsideRules.Visit v, List<String> services) {
        if (ask(app, "back\t" + String.join(",", services), 10_000) != null || services.isEmpty()) return true;
        try {
            return v.self && Settings.Secure.putString(app.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    AsideRules.with(list(app), services))
                    && Settings.Secure.putInt(app.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1);
        } catch (SecurityException e) { // (the right went meanwhile)
            return false;
        }
    }

    /**
     * A helper runs again: Buddy MCP's service, if the one that switched it off ended before it could put it back. During
     * a visit all that waits for its end (over); this helper knows nothing of the visit, but it can end it.
     */
    static void helperStarted(Context c) {
        if (keepsOff()) {
            worker.execute(() -> {
                AsideRules.Visit v = visit;
                if (v == null) { // (over just now)
                    Background.stay(c);
                    return;
                }
                v.took = false;
                save(c, v);
            });
            main.post(() -> {
                if (visit == null || state != State.AWAY) return;
                main.removeCallbacks(tick);
                main.postDelayed(tick, FIRST_TICK_MS);
            });
            return;
        }
        final String owed = Prefs.asideOwed(c);
        if (owed != null) worker.execute(() -> {
            if (ask(c, "back\t" + owed, 10_000) != null) Prefs.setAsideOwed(c, null);
        });
        if (visit != null && state == State.STUCK) main.post(() -> end(false));
        if (BuddyService.get() != null) othersOn(c); // (phone control came on while no helper was there for them)
    }

    /** USB debugging on again, where Buddy switched it off itself (worker). */
    private static void usbBack(Context app, AsideRules.Visit v) {
        if (!v.usb) return;
        v.usb = !usb(app, 1);
        save(app, v);
    }

    private static boolean usb(Context c, int on) {
        try {
            return Settings.Global.putInt(c.getContentResolver(), Settings.Global.ADB_ENABLED, on);
        } catch (SecurityException e) { // (the right went meanwhile)
            return false;
        }
    }

    // ------------------------------------------------------------------ the agents

    /**
     * Beside the tools that need the screen, these wait too: they read what may be the app's (its notification, a code in
     * a message, what was copied from it), change what the user is about to paste, open something over it, or start runs
     * that would be refused now.
     */
    private static final Set<String> WAIT = new HashSet<>(Arrays.asList("notifications", "reply_notification", "sms_list", "call_log",
            "clipboard_read", "clipboard_write", "take_photo", "share", "set_alarm", "set_timer", "team", "team_change", "team_start"));

    /** For a phone tool while Buddy is away, and to one that was cut off. It never names the app: that is the user's. */
    static String closed(String tool) {
        return "PAUSED: the user has an app open that needs Buddy switched off, so the phone is closed to you until they leave it. "
                + "Nothing was done. Don't use other phone tools; call " + tool + " again to keep waiting.";
    }

    /**
     * Holds a tool call until Buddy is back (tool thread). Null: go on, it isn't one that waits, or it can be done now.
     * Else what the agent is told instead: after a wait the screen has to be read anew. gone: nobody waits for it any more.
     */
    static String hold(String tool, BooleanSupplier gone) throws InterruptedException {
        final AsideRules.Visit v = visit;
        boolean screen = ToolSwitch.needsScreen(tool);
        if (v == null || !away() || !screen && !WAIT.contains(tool)) return null;
        String chat = McpServer.CALLER_CHAT.get();
        if (chat != null && told.add(chat)) BuddyCore.get().tools.noteInChat(chat, BuddyApp.str(R.string.aside_chat_wait));
        // (a session outside Buddy may give up on a call sooner: as long as in a pause)
        long until = SystemClock.elapsedRealtime() + (OutsideSessions.outside(Tools.screenKey()) ? RunControl.WAIT_MS : HOLD_MS);
        while (visit == v && away()) {
            if (gone.getAsBoolean()) return "Nothing was done.";
            if (SystemClock.elapsedRealtime() > until) return closed(tool);
            Thread.sleep(300);
        }
        if (visit == v || !screen) return null; // (it couldn't come back: the agent is told that, as ever)
        long minutes = Math.max(1, Math.round((SystemClock.elapsedRealtime() - v.at) / 60_000.0));
        return "Nothing was done: Buddy was switched off for about " + minutes + " min while the user used an app of theirs. "
                + "Hidden screens were closed. Open your app again if you need it, read the screen, then carry on.";
    }

    // ------------------------------------------------------------------ the notice

    /**
     * Fills the one notice Buddy has meanwhile (WorkNotice). What it says, so that it is posted again only when that
     * changes; null while Buddy isn't away. n: null for only that.
     */
    static String notice(Context c, Notification.Builder n) {
        AsideRules.Visit v = visit;
        if (v == null) return null;
        boolean stuck = state == State.STUCK, byHand = stuck || v.way == AsideRules.Way.BY_HAND, known = Prefs.asideApps(c).contains(v.pkg);
        String title = stuck ? c.getString(R.string.aside_stuck) : c.getString(R.string.aside_notice, v.label);
        String text = stuck ? c.getString(R.string.aside_stuck_text, v.label) : c.getString(byHand ? R.string.aside_notice_hand
                : v.way == AsideRules.Way.BY_ITSELF ? R.string.aside_notice_itself : R.string.aside_notice_dark);
        if (v.mcpOn) text += "\n" + c.getString(R.string.aside_mcp);
        if (n != null) {
            // by hand it takes one of Buddy's screens, which goes on to Android's settings
            PendingIntent on = byHand ? PhoneControl.openSettings(c) : HiddenNotice.button(c, HiddenNotice.ACTION_ASIDE_ON, 3);
            n.setContentTitle(title).setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text))
                    .setContentIntent(byHand ? on : PendingIntent.getActivity(c, 12, new Intent(c, AsideActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                    .addAction(new Notification.Action.Builder(null, c.getString(R.string.aside_on), on).build());
            if (!known) n.addAction(new Notification.Action.Builder(null, c.getString(R.string.aside_always, v.label),
                    HiddenNotice.button(c, HiddenNotice.ACTION_ASIDE_ALWAYS, 4)).build());
            if (v.mcpOn) n.addAction(new Notification.Action.Builder(null, c.getString(R.string.onboarding_access_open),
                    PendingIntent.getActivity(c, 13, FullUi.accessibilitySettings().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build());
        }
        return title + "\n" + text + "\n" + known;
    }

    /** "Always for …" on the notice: the app the tile stepped aside for goes on the list. */
    static void always(Context c) {
        AsideRules.Visit v = visit;
        if (v == null) return;
        Prefs.setAsideApp(c, v.pkg, true);
        changed();
    }

    // ------------------------------------------------------------------ small things

    /** The notice, the tile and an open Settings screen show how it stands (main thread). */
    private static void changed() {
        BuddyCore.get().workNotice.update();
        PhoneControl.changed();
    }

    /** One request to a helper that runs: its answer, or null. Never starts one. */
    private static String ask(Context c, String command, int waitMs) {
        try {
            return Background.call(c, command, waitMs).trim();
        } catch (IOException e) {
            return null;
        }
    }

    private static int boot(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    }

    private static String label(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }
}
