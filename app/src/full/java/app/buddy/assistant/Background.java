package app.buddy.assistant;

import android.content.Context;
import android.content.pm.PackageManager;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Background mode: a chat's agent works on an invisible display of its own, so the user keeps their screen, their
 * keyboard and their Back button. Android lets only the shell user make such a display, so Buddy pairs with the
 * phone's own Wireless debugging once (adb, run in Buddy's Linux) and starts a small helper as the shell user (see
 * Shell). From then on Buddy talks to the helper directly; adb is needed again only to start it after a reboot or an
 * update.
 *
 * The phone tools ask here which display a chat works on (display), and send the helper what the accessibility
 * service can only do on the real screen: touches, Back, opening an app, a picture.
 */
final class Background {
    /** In front of a chat's id: the bubble's live picture is that chat's background screen, not a browser tab. */
    static final String KEY = ScreenLayer.HIDDEN;
    /** Where the helper listens (this phone only). */
    static final int PORT = 8771;
    /** Where the helper's own output goes (the shell user's folder): read back when it doesn't start. */
    private static final String LOG = "/data/local/tmp/buddy-helper.log";
    private static final String SECURE = "android.permission.WRITE_SECURE_SETTINGS";

    /** Set up, step by step; the screen shows it. */
    enum Step {IDLE, INSTALLING, WAITING, PAIRING, STARTING, READY, FAILED}

    private static volatile Step step = Step.IDLE;
    private static volatile String detail = "";
    private static volatile Runnable listener;
    private static volatile long waitUntil;
    /** chat → the id of its display, while the helper has one for it. */
    private static final Map<String, Integer> displays = new ConcurrentHashMap<>();
    private static final Object starting = new Object();

    private Background() {
    }

    static final class Unavailable extends Exception {
        Unavailable(String why) {
            super(why);
        }
    }

    // ------------------------------------------------------------------ which chats, which display

    /** Paired with this phone's Wireless debugging: background mode can be used. */
    static boolean setUp(Context c) {
        return Prefs.backgroundPaired(c);
    }

    /** Does a call for this key (a chat id, or an outside key) work on a hidden screen? */
    static boolean onFor(Context c, String key) {
        if (!OutsideSessions.outside(key)) return on(c, key);
        // (asked from within the session's call, which counts as one going)
        if (OutsideSessions.outsideOnScreen.contains(key) && OutsideSessions.idle(key, 1)) OutsideSessions.outsideOnScreen.remove(key);
        return !OutsideSessions.outsideOnScreen.contains(key) && setUp(c)
                && (OutsideSessions.ROUTINES.equals(key) || Prefs.outsideBackground(c));
    }

    /** As below, through the connected service; without one, nothing happens (null). */
    static String bringOutsideToScreen(String key) {
        BuddyService svc = BuddyService.get();
        return svc == null ? null : bringOutsideToScreen(svc, key);
    }

    /** An outside session's app comes to the real screen; the session works there from now on (see onFor). */
    static String bringOutsideToScreen(BuddyService svc, String key) {
        String pkg = appOn(svc, key);
        android.content.Intent launch = pkg == null ? null : svc.getPackageManager().getLaunchIntentForPackage(pkg);
        int task = -1; // (its own task, with the page it has open; a relaunch only when that fails, as in bringToScreen)
        try {
            task = TakeOver.moveToUser(svc, displayOf(key));
        } catch (Unavailable ignored) {
        }
        if (task < 0 && launch != null && launch.getComponent() != null) {
            try {
                call(svc, "show\t" + launch.getComponent().flattenToString());
            } catch (IOException ignored) {
            }
        }
        if (OutsideSessions.outsideStopped(key) == null) { // (stopped meanwhile: it starts hidden again when it goes on)
            OutsideSessions.outsideUsed(key); // (first: without a recent call, onFor takes it off the real screen again)
            OutsideSessions.outsideOnScreen.add(key);
            final int its = task;
            svc.runOnMain(() -> ScreenReturn.went(svc, key, its, pkg));
        }
        close(svc, key);
        return launch == null ? null : pkg;
    }

    /** Does this chat work in the background (its switch is on and the phone is set up for it)? */
    static boolean on(Context c, String chat) {
        if (chat == null || !setUp(c)) return false;
        Sessions.Session s = ChatHub.get(c).sessions.find(chat);
        return s != null && s.background;
    }

    /**
     * The display the chat works on, made now if it has none (and the helper started if it isn't running). Called for
     * every phone tool of a background chat, which also tells the helper the display is still in use.
     */
    static int display(Context c, String chat) throws Unavailable {
        DisplayMetrics m = c.getResources().getDisplayMetrics();
        String open = "open\t" + chat + "\t" + m.widthPixels + "\t" + m.heightPixels + "\t" + m.densityDpi;
        String made;
        try {
            made = call(c, open);
        } catch (IOException e) {
            String why = start(c);
            if (why != null) throw new Unavailable(why);
            try {
                made = call(c, open);
            } catch (IOException e2) {
                throw new Unavailable(String.valueOf(e2.getMessage()));
            }
        }
        int d = DisplayPower.id(made);
        // whether the hidden screen goes dark with the phone's: this phone may have been one of those until an update of
        // Android, or of Buddy ("unreadable", or a helper that doesn't say, as before Android 14: what is known stays)
        String kind = DisplayPower.kindIn(made);
        if (kind.equals(DisplayPower.SHARED)) Prefs.setBackgroundSharedPower(c, true);
        else if (kind.equals(DisplayPower.OWN) || kind.equals(DisplayPower.DEVICE)) Prefs.setBackgroundSharedPower(c, false);
        TakeOver.watchFrom(c); // (the user opening this chat's app themselves pauses it, see TakeOver)
        displays.put(chat, d);
        keepAlive(c.getApplicationContext());
        HiddenMute.check(c); // an app that starts playing there stays quiet
        return d;
    }

    /** hasApp's last answers, per chat {when, yes}, and the chats being looked at now. */
    private static final Map<String, long[]> hasAppSeen = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Set<String> hasAppLooking = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final ExecutorService hasAppPool = Executors.newSingleThreadExecutor();

    /**
     * An app is on the chat's hidden screen now (one it opened and left, or none yet: no). Never blocks: the answer
     * looked at last (within a second or so), and a fresh look in the background when it's older. Looking means asking
     * the app on that screen for its window, which waits as long as that app is busy, and its callers (the chat screen,
     * the team panel, the page's chat) run on the main thread: there it held the whole app up.
     */
    static boolean hasApp(String chat) {
        final int d = displayOf(chat);
        final BuddyService svc = BuddyService.get();
        if (d == Display.DEFAULT_DISPLAY || svc == null) return false;
        long now = android.os.SystemClock.elapsedRealtime();
        long[] seen = hasAppSeen.get(chat);
        if ((seen == null || now - seen[0] >= 1000) && hasAppLooking.add(chat)) {
            hasAppPool.execute(() -> {
                try {
                    boolean yes = hasAppNow(svc, d);
                    hasAppSeen.put(chat, new long[]{android.os.SystemClock.elapsedRealtime(), yes ? 1 : 0});
                } finally {
                    hasAppLooking.remove(chat);
                }
            });
        }
        return seen != null && seen[1] == 1;
    }

    private static boolean hasAppNow(BuddyService svc, int d) {
        try {
            java.util.List<android.view.accessibility.AccessibilityWindowInfo> l = svc.getWindowsOnAllDisplays().get(d);
            if (l != null) for (android.view.accessibility.AccessibilityWindowInfo w : l) {
                android.view.accessibility.AccessibilityNodeInfo r = w.getRoot();
                if (w.getType() == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION && r != null
                        && r.getPackageName() != null) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    /** The chat's display if it has one right now, else the real screen's id. Doesn't make one. */
    static int displayOf(String chat) {
        Integer d = chat == null ? null : displays.get(chat);
        return d == null ? Display.DEFAULT_DISPLAY : d;
    }

    /** The chats (and outside sessions) that have a hidden screen now. */
    static List<String> hiddenChats() {
        return new ArrayList<>(displays.keySet());
    }

    /** No chat has a hidden screen any more: Buddy steps aside (Aside), and the helper closes them all itself. */
    static void forgetScreens() {
        for (String chat : hiddenChats()) {
            displays.remove(chat);
            if (OutsideSessions.outside(chat)) ScreenTurn.tell(chat);
            TakeOver.closed(chat);
        }
    }

    /** The chat's display goes, with what's on it. */
    static void close(Context c, String chat) {
        boolean had = displays.remove(chat) != null;
        if (OutsideSessions.outside(chat)) ScreenTurn.tell(chat); // (a later session has nothing to hear of this one's)
        TakeOver.closed(chat); // (after: a look() under way finds no display for it, and stores nothing new)
        if (!had) return;
        HiddenMute.check(c); // its apps are heard again
        new Thread(() -> {
            try {
                call(c, "close\t" + chat);
            } catch (IOException ignored) {
            }
        }).start();
    }

    /**
     * The chat's run ended: its display sleeps until the next tool call wakes it. An app left awake there counts as
     * on screen, so a messenger would mark new messages read and post no notification (which notification rules wait
     * for).
     */
    static void rest(final Context c, final String chat) {
        if (!displays.containsKey(chat)) return;
        new Thread(() -> {
            try {
                call(c, "rest\t" + chat);
            } catch (IOException ignored) {
            }
        }).start();
    }

    /** What the chat's display shows, as JPEG (maxWidth 0: full size); null when there's nothing to show. */
    static byte[] frame(Context c, String chat, int maxWidth, int quality) {
        if (!displays.containsKey(chat)) return null;
        try {
            byte[] b = request(c, "frame\t" + chat + "\t" + maxWidth + "\t" + quality);
            return b.length == 0 ? null : b;
        } catch (IOException e) {
            if (String.valueOf(e.getMessage()).contains("no display")) displays.remove(chat); // let go after idling
            return null;
        }
    }

    /**
     * One finger along the points on the chat's display, in that time (a tap or a long press: one point). False: it
     * didn't take it. A display that sleeps and can't be woken is an exception that says why, for the agent.
     */
    static boolean gesture(Context c, String chat, List<float[]> points, long ms) {
        if (points.isEmpty()) return false;
        StringBuilder b = new StringBuilder("gesture\t").append(chat).append('\t').append(ms);
        for (float[] xy : points) b.append('\t').append(Math.round(xy[0])).append(',').append(Math.round(xy[1]));
        try {
            call(c, b.toString());
            return true;
        } catch (IOException e) {
            if (DisplayPower.asleep(e.getMessage())) throw new IllegalStateException(e.getMessage());
            return false;
        }
    }

    /** As below, through the connected service; null too while there is none. */
    static String appOn(String chat) {
        BuddyService svc = BuddyService.get();
        return svc == null ? null : appOn(svc, chat);
    }

    /** The app in front on the chat's display (its package), or null. */
    static String appOn(BuddyService svc, String chat) {
        int d = displayOf(chat);
        return d == Display.DEFAULT_DISPLAY ? null : svc.appOn(d);
    }

    /**
     * "Show on my screen": the app the chat works in comes to the real screen, the chat's display goes and the chat
     * works on the real screen from here on. Returns the app's package, or null when the display was empty. Not for
     * the main thread (it talks to the helper).
     */
    static String bringToScreen(BuddyService svc, Sessions.Session ses) {
        String pkg = appOn(svc, ses.id);
        android.content.Intent launch = pkg == null ? null : svc.getPackageManager().getLaunchIntentForPackage(pkg);
        // the chat's own task, by its id: a relaunch brought up the user's own copy of the app instead of the page the
        // agent opened by a link (see TakeOver); only when that fails, the relaunch as before
        int task = -1;
        // (not a take-over: TakeOver's watch would see the chat's task arrive on the user's screen and pause the chat)
        boolean mine = TakeOver.BUSY.add(ses.id);
        TakeOver.State had = TakeOver.of(ses.id); // (taken over: it is on the user's screen already)
        if (had != null) task = had.task;
        try {
            if (task < 0) try {
                task = TakeOver.moveToUser(svc, displayOf(ses.id));
            } catch (Unavailable ignored) {
            }
            if (task < 0 && !TakeOver.active(ses.id) && launch != null && launch.getComponent() != null) {
                try {
                    call(svc, "show\t" + launch.getComponent().flattenToString());
                } catch (IOException ignored) {
                }
            }
            if (displays.remove(ses.id) != null) {
                try {
                    call(svc, "close\t" + ses.id);
                } catch (IOException ignored) {
                }
            }
            TakeOver.release(svc, ses.id); // (one taken over is on the user's screen already: its bar goes)
            TakeOver.closed(ses.id);
        } finally {
            if (mine) TakeOver.BUSY.remove(ses.id);
        }
        HiddenMute.check(svc); // on the user's screen, the app is heard again
        final int its = task;
        svc.runOnMain(() -> {
            ScreenReturn.went(svc, ses.id, its, pkg);
            ChatHub.get(svc).setBackground(ses, false);
        });
        return launch == null ? null : pkg;
    }

    /** Displays of chats that are still at work stay, however long the agent thinks or a card waits (see Shell.IDLE_MS). */
    private static java.util.concurrent.ScheduledExecutorService keeper;

    private static synchronized void keepAlive(final Context c) {
        if (keeper != null) return;
        keeper = Executors.newSingleThreadScheduledExecutor();
        keeper.scheduleWithFixedDelay(() -> {
            for (String chat : new ArrayList<>(displays.keySet())) {
                if (TakeOver.BUSY.contains(chat)) continue; // (its app is on its way: closing would end it)
                if (OutsideSessions.outside(chat)) { // no run to end it: it goes after a while without calls, or when switched off
                    if (OutsideSessions.idle(chat, 0) || !Prefs.outsideBackground(c)) {
                        close(c, chat);
                    } else {
                        try {
                            call(c, "keep\t" + chat);
                        } catch (IOException e) {
                            displays.remove(chat);
                        }
                    }
                    continue;
                }
                Sessions.Session s = ChatHub.get(c).sessions.find(chat);
                if (s == null || !s.background) {
                    close(c, chat);
                } else if (s.running) {
                    try {
                        call(c, "keep\t" + chat);
                    } catch (IOException e) {
                        displays.remove(chat); // the helper let it go, or is gone itself
                    }
                }
            }
        }, 2, 2, TimeUnit.MINUTES);
    }

    // ------------------------------------------------------------------ the helper

    /** One request to the helper: its answer without the "OK ", or an IOException saying what went wrong. */
    static String call(Context c, String command) throws IOException {
        return new String(request(c, command), StandardCharsets.UTF_8);
    }

    /** The same with less patience, for a question the helper answers at once. */
    static String call(Context c, String command, int waitMs) throws IOException {
        return new String(ask(c, command, waitMs), StandardCharsets.UTF_8);
    }

    private static byte[] request(Context c, String command) throws IOException {
        return request(c, command, 70_000);
    }

    private static byte[] request(Context c, String command, int waitMs) throws IOException {
        try {
            return ask(c, command, waitMs);
        } catch (IOException e) {
            // the hidden screen went dark with the phone's own: such a phone (issue #91). Kept, so
            // "Keep the screen on while it works" holds the screen for a background chat there, also locked
            if (!DisplayPower.dark(e.getMessage())) throw e;
            Prefs.setBackgroundSharedPower(c, true);
            String[] a = command.split("\t", 3);
            String why = light(c, a.length > 1 ? a[1] : "");
            if (why != null) throw new IOException(e.getMessage() + why);
        }
        return ask(c, command, waitMs); // (it's on now: the step once more)
    }

    // ------------------------------------------------------------------ the phone's screen turned on for a run

    /**
     * chat → the message it works on (Session.said) for which the phone's screen was turned on last. By the message and
     * not by the agent's turn: a team's leader that carries on by itself is still at the same work.
     */
    private static final Map<String, Long> lit = new ConcurrentHashMap<>();

    /** The chat whose work this one does: a sub-agent's is its parent's, and so is what a team's leader gave a member. */
    private static Sessions.Session top(Context c, Sessions.Session s) {
        Sessions.Session p = s.parent.isEmpty() ? null : ChatHub.get(c).sessions.find(s.parent);
        return p == null || !s.member.isEmpty() && s.toldBy.isEmpty() /* the user wrote to the member */ ? s : p;
    }

    /** Was the phone's screen turned on for the run this chat works in now? KeepAwake then holds it. */
    static boolean litFor(Context c, Sessions.Session s) {
        Sessions.Session top = top(c, s);
        Long at = lit.get(top.id);
        return at != null && at == top.said;
    }

    /** Did the user ask for the screen: "Keep the screen on while it works", or a scheduled run's "Wake the phone"? */
    private static boolean wantsScreen(Sessions.Session s) {
        return s.awake || (s.scheduledRun || s.carryScheduled) && s.schedule != null && s.schedule.wake;
    }

    /**
     * A step met a hidden screen that is dark with the phone's own (issue #91). Where the user asked for the screen,
     * it is turned on, locked, once in a run: off again after that, it was the user or the half hour is over, and it
     * stays off. Null: it's on, the step can be tried again. Else what the agent is told after the reason.
     */
    private static String light(Context c, String chat) {
        Sessions.Session s = ChatHub.get(c).sessions.find(chat);
        if (s == null) return ""; // (a session outside Buddy has no such switch)
        Sessions.Session top = top(c, s);
        boolean wanted = wantsScreen(s) || wantsScreen(top);
        synchronized (lit) { // (a team's steps can meet it at once: the second waits for the first's light)
            if (!DisplayPower.light(wanted, top.said, lit.get(top.id))) {
                if (!wanted) return ". With \"Keep the screen on while it works\" on for the chat (Chat options), Buddy turns "
                        + "the phone's screen on when a step needs it, without unlocking the phone, and keeps it on while "
                        + "the chat works";
                return BuddyCore.screenOn(c) ? null : ". Buddy turned the phone's screen on for this run once and it went off "
                        + "again, so it stays off: the user can turn it on";
            }
            lit.put(top.id, (long) top.said); // (before it comes on: KeepAwake looks as soon as it does)
            try {
                ask(c, "light\t" + chat, 20_000);
            } catch (IOException e) {
                if (!BuddyCore.screenOn(c)) lit.remove(top.id); // (it didn't come on: not this run's one time)
                return String.valueOf(e.getMessage()).contains("unknown command") ? "" // (an earlier Buddy's helper)
                        : ". Buddy couldn't turn the phone's screen on for it: " + e.getMessage();
            }
        }
        ScreenLayer screen = BuddyCore.get().screen();
        if (screen != null) BuddyCore.get().runOnMain(screen::holdScreenChanged);
        return null;
    }

    private static byte[] ask(Context c, String command, int waitMs) throws IOException {
        String key = Prefs.backgroundKey(c);
        if (key == null) throw new IOException("no answer"); // (no helper of this kind was ever started)
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", PORT), 1500);
            s.setSoTimeout(Math.min(waitMs, 5_000));
            HelperWire.Asked asked = HelperWire.ask(s.getInputStream(), s.getOutputStream(), key, command);
            s.setSoTimeout(waitMs);
            return asked.answer(command.startsWith("frame\t") || command.startsWith("exec\t"));
        }
    }

    /**
     * A line to a helper of Buddy 3.0 or older, which takes a token: only to see that one still runs and to have it start
     * this version's (handOver). The token opens nothing else, and it is forgotten once this version's helper has its key.
     * What it answers isn't proved by anything: null when nothing does.
     */
    private static String askOld(Context c, String command, int waitMs) {
        String token = Prefs.backgroundToken(c);
        if (token == null) return null;
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", PORT), 1500);
            s.setSoTimeout(waitMs);
            s.getOutputStream().write((token + "\n" + command + "\n").getBytes(StandardCharsets.UTF_8));
            s.getOutputStream().flush();
            InputStream in = s.getInputStream();
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            for (int ch; head.size() < 4096 && (ch = in.read()) >= 0 && ch != '\n'; ) head.write(ch);
            String line = new String(head.toByteArray(), StandardCharsets.UTF_8);
            return line.startsWith("OK ") ? line.substring(3) : null;
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Phone commands (issue #22): a command line run on the phone itself by the helper, as the shell user (what
     * `adb shell` gives). {exit code, output}; the helper is started first if it isn't running.
     */
    static String[] exec(Context c, String command, int seconds) throws Unavailable {
        String line = "exec\t" + seconds + "\t" + android.util.Base64.encodeToString(
                command.getBytes(StandardCharsets.UTF_8), android.util.Base64.NO_WRAP);
        byte[] body;
        try {
            if (!alive(c)) {
                String why = start(c);
                if (why != null) throw new Unavailable(why);
            }
            body = request(c, line, (seconds + 20) * 1000);
        } catch (IOException e) {
            throw new Unavailable(String.valueOf(e.getMessage()));
        }
        String all = new String(body, StandardCharsets.UTF_8);
        int nl = all.indexOf('\n');
        return nl < 0 ? new String[]{all.trim(), ""} : new String[]{all.substring(0, nl), all.substring(nl + 1)};
    }

    /**
     * A command through the helper only if it already runs: never starts it, so
     * nothing opens on the user's screen. {exit code, output}, or null when no helper answers. Blocks: not for the
     * main thread.
     */
    static String[] execIfRunning(Context c, String command, int seconds) {
        try {
            if (call(c, "ping").trim().isEmpty()) return null;
            String all = new String(request(c, "exec\t" + seconds + "\t" + android.util.Base64.encodeToString(
                    command.getBytes(StandardCharsets.UTF_8), android.util.Base64.NO_WRAP), (seconds + 20) * 1000), StandardCharsets.UTF_8);
            int nl = all.indexOf('\n');
            return nl < 0 ? new String[]{all.trim(), ""} : new String[]{all.substring(0, nl), all.substring(nl + 1)};
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Installs an APK through the helper, as the shell user: Android then shows no dialog of its own (measured on a
     * OnePlus 12 with Android 16). The caller has the user's yes, on Buddy's own card. Only through a helper that
     * already runs. {"1" or "0", pm's own words ("Success", "Failure [REASON]")}, or null when no helper answers or
     * the file can't be handed to it.
     */
    static String[] install(Context c, File apk) {
        File f = handOver(c, apk);
        if (f == null) return new String[]{"0", "Buddy couldn't hand the file to its helper (no shared storage, or no room for a copy)"};
        String q = sq(f.getAbsolutePath());
        // (pm can't open a file under /sdcard itself; it reads the bytes from the pipe)
        String[] r = execIfRunning(c, "cat " + q + " | pm install -r -S " + f.length() + " 2>&1; rm -f " + q, 180);
        f.delete();
        if (r == null) return null;
        String said = r[1].trim();
        return new String[]{said.contains("Success") ? "1" : "0", said.isEmpty() ? "Android's pm said nothing" : said};
    }

    /**
     * Buddy's own update, the same way, after the user's tap on Update. Replacing Buddy ends this process, so the
     * command opens Buddy again itself once pm says Success. Returns only when it did not install: pm's words, or
     * null when no helper answers (the caller then opens Android's installer).
     */
    static String installSelf(Context c, File apk) {
        File f = handOver(c, apk);
        if (f == null) return null;
        String q = sq(f.getAbsolutePath());
        String[] r = execIfRunning(c, "out=$(cat " + q + " | pm install -r -S " + f.length() + " 2>&1); echo \"$out\"; rm -f " + q
                + "; case \"$out\" in *Success*) am start -n " + c.getPackageName() + "/.MainActivity >/dev/null 2>&1;; esac", 180);
        f.delete();
        return r == null ? null : r[1].trim().isEmpty() ? "Android's pm said nothing" : r[1].trim();
    }

    /** A copy of the file where the shell user can read it (Buddy's own storage is closed to it). */
    private static File handOver(Context c, File apk) {
        File dir = c.getExternalFilesDir("install");
        if (dir == null) return null;
        File f = new File(dir, "app-" + System.nanoTime() + ".apk");
        try (java.io.InputStream in = new java.io.FileInputStream(apk); java.io.OutputStream o = new java.io.FileOutputStream(f)) {
            byte[] buf = new byte[64 * 1024];
            for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
            return f;
        } catch (IOException e) {
            f.delete();
            return null;
        }
    }

    private static String sq(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    /**
     * Is a helper from an earlier Buddy still running (it answers, with another version)? It can start this version's by
     * itself (handOver); where that fails, Wireless debugging is needed (issue #79: it showed as just "not running").
     */
    static boolean olderRunning(Context c) {
        try {
            String r = call(c, "ping").trim();
            return !r.isEmpty() && !r.startsWith(Shell.VERSION + " ");
        } catch (IOException e) {
            return askOld(c, "ping", 5_000) != null;
        }
    }

    /** Is the helper running, and this version's? */
    static boolean alive(Context c) {
        try {
            return call(c, "ping").trim().startsWith(Shell.VERSION + " ");
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Starts the helper over adb (once per boot, or after an update changed it). null when it runs; else why not, in
     * words for the agent and the user.
     */
    static String start(Context c) {
        return start(c, false);
    }

    /**
     * asked: the user tapped Start now, so where Wireless debugging is off Buddy may switch it on itself by walking
     * Settings (a phone that lets Buddy's adb grant it the right needs no walk).
     */
    static String start(Context c, boolean asked) {
        if (asked) startBusy.incrementAndGet();
        String why;
        try {
            why = startNow(c, asked);
        } finally {
            if (asked) startBusy.decrementAndGet();
        }
        if (why == null) { // (it runs: why it didn't before is history)
            restartNote = null;
            keepWhy(null, false);
            if (Prefs.wirelessOurs(c)) DebugLock.look(); // (switched on for this start: maybe not needed any more)
        } else { // whoever asked (Start now, a chat's task, Buddy itself after a restart): Check Buddy says it too
            keepWhy(why, why.contains("paired")); // (Wireless debugging forgot Buddy: Pair again)
        }
        if (asked) { // the user's Start now: why it didn't work, kept for the screen that asked (issue #89)
            Runnable l = startShown; // (the Background mode screen, if open, shows it; nothing else is opened)
            if (l != null) l.run();
        }
        return why;
    }

    private static final java.util.concurrent.atomic.AtomicInteger startBusy = new java.util.concurrent.atomic.AtomicInteger();
    /** The Background mode screen while it is in front: drawn again when a Start now ends. */
    private static volatile Runnable startShown;

    static void onStartEnded(Runnable r) {
        startShown = r;
    }

    /** Buddy sets background mode up, starts it or walks Settings for it right now: Wireless debugging is in use. */
    static boolean usesWireless() {
        return step == Step.INSTALLING || step == Step.WAITING || step == Step.PAIRING || step == Step.STARTING || walking || startBusy();
    }

    /** A user's Start now is still at it (the screen may have been drawn anew meanwhile). */
    static boolean startBusy() {
        return startBusy.get() > 0;
    }

    /**
     * Why the last set-up, Pair again or Start now didn't work, kept until one works, also when Buddy's process starts
     * anew. The paired screen never drew a failed Pair again's reason, a Start now's was gone after half an hour, and
     * Check Buddy said nothing of either: reports came with "no error" (issues #93, #105).
     */
    private static void keepWhy(String why, boolean pair) {
        Context c = BuddyApp.context();
        if (c == null || why == null && Prefs.backgroundWhy(c) == null) return; // (nothing kept, nothing to forget)
        Prefs.setBackgroundWhy(c, why, pair);
    }

    /** That reason and, when it's more than a few minutes old, how long ago (in the phone's words); null when none. */
    static String keptWhy(Context c) {
        String why = Prefs.backgroundWhy(c);
        if (why == null || why.trim().isEmpty()) return null;
        long at = Prefs.backgroundWhyAt(c), now = System.currentTimeMillis();
        if (at <= 0 || now - at < 3 * 60_000) return why;
        return why + "\n(" + android.text.format.DateUtils.getRelativeTimeSpanString(at, now,
                android.text.format.DateUtils.MINUTE_IN_MILLIS) + ")";
    }

    private static String startNow(Context c, boolean asked) {
        synchronized (starting) {
            if (alive(c)) return null;
            if (!setUp(c)) return "background mode isn't set up (Settings → Background mode)";
            if (Aside.keepsOff()) return "Buddy has switched itself off for an app the user has open";
            if (handOver(c)) return null; // an earlier Buddy's helper starts this one's: no Wireless debugging needed
            if (!Linux.installed(c)) return "background mode needs Buddy's Linux, which isn't installed";
            if (Prefs.backgroundFixed(c) && fixedOpen()) { // no Wi-Fi needed: the port stays until the phone restarts
                launch(c, Collections.singletonList(FixedPort.PORT));
                if (cameUp(c)) return null;
            }
            int known = Prefs.backgroundAdbPort(c);
            if (known > 0 && listening(known)) { // the port it had last time, or the one Settings just showed
                launch(c, Collections.singletonList(known));
                if (cameUp(c)) return null;
            }
            BuddyService svc = BuddyService.get();
            boolean walked = false;
            List<Integer> ports = null;
            // The phone says Wireless debugging is off. Where Buddy may switch it on itself, it does so first; where
            // it may not and the user tapped Start now, it goes straight to Settings, where the switch and its port
            // are. Before, it scanned for open ports first, found other apps' ones and spent a minute or more trying
            // those with adb before it looked in Settings (and with the right to switch, never switched)
            if (!wirelessDebuggingOn(c)) {
                if (wirelessDebugging(c, true)) {
                    sleep(1500);
                } else if (asked && svc != null) {
                    walked = true;
                    walk(svc, false);
                    List<Integer> on = portsOnceOn(c);
                    if (!on.isEmpty()) ports = on;
                }
            }
            if (ports == null) {
                ports = adbPorts(c);
                if (ports.isEmpty() && wirelessDebugging(c, true)) {
                    for (int i = 0; i < 12 && ports.isEmpty(); i++) {
                        sleep(700);
                        ports = adbPorts(c);
                    }
                }
                if (ports.isEmpty() && asked && svc != null && !walked) {
                    walked = true;
                    walk(svc, false);
                    ports = portsOnceOn(c);
                }
            }
            // (on, with no port found by the scan: adb's own discovery in launch may still find it)
            if (ports.isEmpty() && !wirelessDebuggingOn(c)) {
                return "Wireless debugging is off, and background mode needs it once after a restart of the phone: the "
                        + "user opens Buddy → Settings → Background mode and taps Start now (Wi-Fi must be connected)";
            }
            String out = "";
            for (int round = 0; ; round++) {
                // once more with a fresh adb server (a stale one can fail), unless Settings can still be asked: then
                // that comes next, with the right port, sooner than the same ports again
                int tries = round == 0 && !walked && asked && svc != null ? 1 : 2;
                for (int attempt = 0; attempt < tries; attempt++) {
                    out = launch(c, ports);
                    if (out.contains("FIXED=no")) { // (once per start of Buddy at most: see fixedRefused)
                        ports = adbPorts(c); // Wireless debugging came back on another port
                        attempt--;
                        continue;
                    }
                    // (the helper takes a moment to answer once adb has started it; without a connection nothing was)
                    for (int i = 0; i < (out.contains("PORT=") ? 20 : 2); i++) {
                        if (alive(c)) {
                            stay(c);
                            return null;
                        }
                        sleep(300);
                    }
                    if (out.contains("PORT=")) break; // adb worked: the helper itself didn't start
                }
                // Nothing behind the open ports was Wireless debugging (other apps listen in that range too), and
                // nothing turned Buddy's key away: Wireless debugging may simply be off, as after a restart of the
                // phone. Buddy then looks in Settings, as it does when no port is open at all. It didn't before: with
                // a stray port open, Start now only ever said that adb couldn't connect, at length
                if (round > 0 || walked || !asked || svc == null || out.contains("PORT=") || out.contains("unauthorized")
                        || out.contains("failed to authenticate") || refusedKey(out)) break;
                walked = true;
                walk(svc, false);
                List<Integer> on = portsOnceOn(c);
                if (on.isEmpty()) break;
                ports = on;
            }
            if (out.contains("PORT=")) return "its helper didn't start" + said(out);
            String tried = tried(out);
            // only what adb itself says means the pairing is gone; anything else is shown as adb said it
            if (out.contains("unauthorized") || out.contains("failed to authenticate")) {
                return "Buddy isn't paired with this phone's Wireless debugging any more (Settings → Background mode → "
                        + "Pair again). adb said: " + tried;
            }
            if (refusedKey(out)) { // issue #89: Settings said paired, Wireless debugging no longer listed Buddy
                return "Buddy isn't paired with this phone's Wireless debugging any more: it refused Buddy's key, which "
                        + "it does once it has forgotten the pairing (Buddy is then missing from Wireless debugging → "
                        + "Paired devices). Tap Pair again (Settings → Background mode). adb said: " + tried;
            }
            return "adb couldn't connect to this phone's Wireless debugging. adb said: " + tried;
        }
    }

    /**
     * adb's answers per port from launch's output (its TRIED lines), or the whole output when it had none. adb names
     * the address again inside every answer and Buddy tries each port on every address the phone has, so the same
     * words came eight times over and filled the screen: here each answer stands once per port, in adb's own words,
     * with the addresses that got it counted.
     */
    private static String tried(String out) {
        Map<String, Map<String, List<String>>> ports = new java.util.LinkedHashMap<>();
        StringBuilder other = new StringBuilder();
        for (String l : out.split("\n")) {
            if (!l.startsWith("TRIED ")) continue;
            String t = l.substring(6).trim();
            Matcher m = Pattern.compile("^(\\S+?):(\\d+):\\s*(.*)$").matcher(t);
            if (!m.find()) {
                other.append(other.length() == 0 ? "" : "; ").append(t);
                continue;
            }
            String host = m.group(1), port = m.group(2), at = host + ":" + port;
            String said = m.group(3).replace("'" + at + "'", "").replace(at, "")
                    .replaceAll("\\s*/\\s*error: device\\s+not found", "") // (only says again that it didn't connect)
                    .replaceAll("failed to connect to\\s*:", "failed to connect:").replaceAll("failed to connect to\\s*$", "failed to connect")
                    .replaceAll("^\\s*/\\s*", "").replaceAll("\\s+", " ").trim();
            if (said.isEmpty()) said = "no answer";
            Map<String, List<String>> answers = ports.get(port);
            if (answers == null) ports.put(port, answers = new java.util.LinkedHashMap<>());
            List<String> hosts = answers.get(said);
            if (hosts == null) answers.put(said, hosts = new ArrayList<>());
            hosts.add(host);
        }
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, Map<String, List<String>>> p : ports.entrySet()) {
            b.append(b.length() == 0 ? "" : "; ").append("port ").append(p.getKey()).append(": ");
            int n = 0;
            for (Map.Entry<String, List<String>> a : p.getValue().entrySet()) {
                List<String> h = a.getValue();
                b.append(n++ == 0 ? "" : ", ").append(a.getKey()).append(" (")
                        .append(h.size() == 1 ? h.get(0) : h.size() + " addresses").append(')');
            }
        }
        if (other.length() > 0) b.append(b.length() == 0 ? "" : "; ").append(other);
        String s = b.length() > 0 ? b.toString() : out.trim().isEmpty() ? "nothing" : out.trim();
        return s.length() > 500 ? s.substring(0, 500) + "…" : s;
    }

    /**
     * Did Wireless debugging turn Buddy's key away? adb then says just "failed to connect to host:port", with no
     * reason after it (measured with a key the phone doesn't trust; a closed port adds ": Connection refused", a port
     * that isn't adb's gives "offline").
     */
    private static boolean refusedKey(String out) {
        for (String l : out.split("\n")) {
            Matcher m = Pattern.compile("^TRIED (\\S+): failed to connect to (\\S+)\\s*/").matcher(l.trim());
            if (m.find() && m.group(1).equals(m.group(2))) return true;
        }
        return false;
    }

    /** What the helper itself printed before it gave up (launch's output after LOG=), as ": …", or "". */
    private static String said(String out) {
        int at = out.indexOf("LOG=");
        String log = at < 0 ? "" : out.substring(at + 4).trim();
        if (log.length() > 1200) log = "…" + log.substring(log.length() - 1200);
        return log.isEmpty() ? " (it printed nothing)" : ": " + log;
    }

    /** What the running helper says is wrong with it (this phone gives it no screens of its own), or null. */
    static String problem(Context c) {
        try {
            String p = call(c, "ping").trim();
            int at = p.indexOf(" nodisplays ");
            return at < 0 ? null : "this phone doesn't let the helper make a screen of its own (" + p.substring(at + 12) + ")";
        } catch (IOException e) {
            return null;
        }
    }

    /** How the running helper's hidden screens get their power (see DisplayPower), for a report, or null. */
    static String power(Context c) {
        try {
            return DisplayPower.powerIn(call(c, "ping").trim());
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * The helper runs: its key is given out to nobody else, and it switches USB debugging on, so it outlives Wireless
     * debugging going off (see Shell's "stay"). Not while Buddy is off for an app of the user's, for which USB debugging may
     * have been switched off: Aside comes here again when that is over.
     */
    static void stay(Context c) {
        HelperKeys.done();
        if (!Aside.keepsOff()) try {
            call(c, "stay");
        } catch (IOException ignored) {
        }
        Aside.helperStarted(c);
    }

    /** adb in Buddy's Linux: connect to the first port that is this phone's adb, and start the helper there. */
    /**
     * The command line, run as the shell user, that ends a running helper and starts this version's. The pattern is
     * anchored: unanchored it also matches the shell that runs this very line (which names the helper further on), and
     * killed it before the new helper started. Nothing secret is in it: whoever gets to see it learns nothing (HelperKeys).
     */
    private static String helperLine(Context c) {
        return "pkill -f '^app_process.*assistant.Shell'; CLASSPATH=" + c.getPackageCodePath()
                + " setsid app_process / " + Shell.class.getName() + " " + PORT + " " + HelperKeys.authority(c)
                + " " + android.os.Process.myUid() / 100_000
                + " >" + LOG + " 2>&1 </dev/null &";
    }

    /**
     * After an update (issue #79): the earlier Buddy's helper still runs, as the shell user, and runs commands; it
     * starts this version's itself, as adb would (its exec has been there since the first helper), so an update no
     * longer needs Wireless debugging, nor Wi-Fi. True once this version's answers.
     */
    static boolean handOver(Context c) {
        if (!olderRunning(c)) return false;
        // (the old helper ends on the way, before its answer: no answer is expected)
        HelperKeys.expect(STARTED_MS);
        String line = "pm grant " + c.getPackageName() + " " + SECURE + " >/dev/null 2>&1; " + helperLine(c);
        if (execIfRunning(c, line, 15) == null) {
            askOld(c, "exec\t15\t" + android.util.Base64.encodeToString(line.getBytes(StandardCharsets.UTF_8),
                    android.util.Base64.NO_WRAP), 35_000);
        }
        return cameUp(c);
    }

    /** Buddy started after an update: an earlier version's helper hands over to this one's, by itself. */
    static void afterUpdate(final Context c) {
        if (!setUp(c)) return;
        new Thread(() -> {
            while (Aside.keepsOff()) sleep(1000); // (the earlier helper sees that through, and puts Buddy back)
            synchronized (starting) {
                if (!alive(c)) handOver(c);
                if (!alive(c)) return;
                BuddyService.restoreAccess(c); // (asked at Buddy's start already, when no helper could answer yet)
                moveKey(c);
            }
        }, "helper-handover").start();
    }

    /** The helper answers within a few seconds of its start (it asks Buddy for its key first). */
    private static boolean cameUp(Context c) {
        long by = android.os.SystemClock.elapsedRealtime() + 9_000;
        do {
            if (alive(c)) {
                stay(c);
                return true;
            }
            sleep(300);
        } while (android.os.SystemClock.elapsedRealtime() < by);
        return false;
    }

    /** The phone didn't answer on the fixed port: not asked for again until Buddy starts anew or the user switches it. */
    private static volatile boolean fixedRefused;

    /** Something listens on the fixed port (adb there answers only Buddy's key). */
    static boolean fixedOpen() {
        return listening(FixedPort.PORT);
    }

    /**
     * The user switched "Without Wi-Fi" (see FixedPort). On: with the helper running, Wireless debugging on
     * and no chat on a hidden screen, now (the helper starts anew); else with the helper's next start. Off: the port is
     * given up now, which ends the helper too; it starts again at once where Wireless debugging is on. done: told after.
     */
    static void setFixedPort(final Context c, final boolean on, final Runnable done) {
        Prefs.setBackgroundFixed(c, on);
        fixedRefused = false;
        new Thread(() -> {
            while (Aside.keepsOff()) sleep(1000); // (it may end the helper, which is to put Buddy back)
            synchronized (starting) {
                if (Prefs.backgroundFixed(c) != on) return; // (switched back meanwhile: that one's turn is next)
                if (on && setUp(c) && !fixedOpen() && alive(c) && displays.isEmpty() && wirelessDebuggingOn(c)) {
                    launch(c, adbPorts(c));
                    if (!cameUp(c)) start(c, false);
                    DebugLock.look(); // (Wireless debugging may not be needed any more)
                } else if (!on && fixedOpen()) {
                    // (without the port the helper starts over Wireless debugging, which may be off by now: put on
                    // while the helper can still do it)
                    // (also with "Keep Wireless debugging on" off: Buddy may have switched it off itself, see
                    // DebugLock.release, and the helper couldn't start again)
                    if (!DebugLock.reallyOn(c)) {
                        if (!wirelessDebugging(c, true)) {
                            String[] r = execIfRunning(c, "settings put global adb_wifi_enabled 1 2>&1; echo \"exit $?\"", 10);
                            if (r != null && (r[0] + " " + r[1]).contains("exit 0")) Prefs.setWirelessOurs(c, true);
                        }
                        sleep(2000);
                    }
                    closeFixedPort(c);
                    sleep(3000); // (the phone's debugging starts anew)
                    if (setUp(c) && !alive(c)) start(c, false);
                }
            }
            if (done != null) done.run();
        }, "fixed-port").start();
    }

    /**
     * Runs a line of Buddy's own adb, with its key (see AdbKey). paired: the phone trusts that key, or did until this
     * moment (remove).
     */
    private static String adb(Context c, boolean paired, String script, int timeoutSec) throws Exception {
        return adb(c, paired, script, null, timeoutSec);
    }

    /** input: what the line reads, for what doesn't belong on a command line; null: nothing. */
    private static String adb(Context c, boolean paired, String script, String input, int timeoutSec) throws Exception {
        java.io.File key = new java.io.File(c.getFilesDir(), "adb"); // Buddy's own storage, not Buddy's Linux
        key.mkdirs();
        boolean own = key.isDirectory();
        return Linux.exec(c, own ? key.getAbsolutePath() + ":" + AdbKey.DIR : null,
                AdbKey.home(own, paired) + script, input, timeoutSec);
    }

    /**
     * An earlier Buddy's key still in the old place, and the helper runs without adb: moved now if debugging can be
     * reached as it is, so that the old copy doesn't stay until the helper's next start. Else that start does it.
     */
    private static void moveKey(Context c) {
        if (!Linux.installed(c) || !new java.io.File(Linux.root(c), "root/.android/adbkey").isFile()) return;
        int port = fixedOpen() ? FixedPort.PORT : Prefs.backgroundAdbPort(c);
        if (port <= 0 || !listening(port)) return;
        try {
            adb(c, true, AdbKey.tryOn(port), 40);
        } catch (Exception ignored) { // (the old key is still there)
        }
    }

    private static void closeFixedPort(Context c) {
        try {
            adb(c, true, AdbKey.START + FixedPort.close() + "adb kill-server >/dev/null 2>&1", 40);
        } catch (Exception ignored) { // (it ends with the phone's next restart)
        }
    }

    /** How long a helper that was started may take to ask for its key. */
    private static final long STARTED_MS = 60_000;

    private static String launch(Context c, List<Integer> ports) {
        boolean overFixed = ports.size() == 1 && ports.get(0) == FixedPort.PORT;
        boolean fix = Prefs.backgroundFixed(c) && !fixedRefused && !fixedOpen();
        StringBuilder list = new StringBuilder();
        for (int p : ports) list.append(' ').append(p);
        // an old helper goes first (see helperLine)
        String helper = helperLine(c);
        // the port Wireless debugging announces on the Wi-Fi first (adb's own discovery): it moves now and then, and a
        // scan can miss it while finding other apps' ports, which adb only calls "offline"
        // each port on the phone's own address first, then on its Wi-Fi address: a Pixel on Android 17 answered
        // "failed to connect to 127.0.0.1" while Wireless debugging listened there (issue #79)
        // (over the fixed port there is nothing to discover)
        // what takes the connection has to prove that it is this phone's adb: other apps can listen on a port too, and adb
        // itself doesn't tell (see HelperKeys)
        String proof = HelperKeys.expect(150_000 + STARTED_MS);
        String script = "read -r proof; " + AdbKey.START + "mp=''; for i in " + (overFixed ? "" : "1 2 3 4") + "; do "
                + "mp=$(adb mdns services 2>/dev/null | awk '/_adb-tls-connect._tcp/ {n=split($NF,a,\":\"); print a[n]; exit}'); "
                + "[ -n \"$mp\" ] && break; sleep 1; done; ok=''; for p in $mp" + list + "; do for h in " + hosts() + "; do "
                // what adb said for each port, for the reason when none works (it was guessed as "not paired")
                + "d=$h:$p; r=$(timeout 8 adb connect $d 2>&1); s=$(timeout 5 adb -s $d get-state 2>&1); "
                + "echo \"TRIED $d: $r / $s\" | tr '\\n' ' '; echo; "
                + "if [ \"$s\" = device ]; then " + AdbKey.proved("content call --uri content://" + HelperKeys.authority(c)
                + " --user " + android.os.Process.myUid() / 100_000 + " --method proof") + "echo PORT=$p; ok=1; " + AdbKey.used()
                + "adb -s $d shell \"pm grant " + c.getPackageName() + " " + SECURE + "\" >/dev/null 2>&1; "
                + (fix ? FixedPort.open() : "")
                + "adb -s $d shell \"" + helper + "\"; sleep 2; echo LOG=; "
                + "adb -s $d shell \"tail -c 1500 " + LOG + "\" 2>&1; break; fi; "
                + "adb disconnect $d >/dev/null 2>&1; done; [ -n \"$ok\" ] && break; done; adb kill-server >/dev/null 2>&1";
        try {
            String out = adb(c, true, script, proof + "\n", 150);
            Matcher m = Pattern.compile("PORT=(\\d+)").matcher(out);
            if (m.find() && Integer.parseInt(m.group(1)) != FixedPort.PORT) Prefs.setBackgroundAdbPort(c, Integer.parseInt(m.group(1)));
            if (out.contains("FIXED=no")) fixedRefused = true;
            return out;
        } catch (Exception e) {
            return String.valueOf(e.getMessage());
        }
    }

    /**
     * Where Wireless debugging may listen, in the order to try: the phone's own address, then its Wi-Fi (and other
     * network) IPv4 addresses. Some phones listen on the Wi-Fi address only (issue #79).
     */
    static String hosts() {
        StringBuilder b = new StringBuilder("127.0.0.1");
        try {
            for (java.net.NetworkInterface n : Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback()) continue;
                for (java.net.InetAddress a : Collections.list(n.getInetAddresses())) {
                    if (a instanceof java.net.Inet4Address && !a.isLoopbackAddress()) {
                        // Wi-Fi first: mobile data addresses aren't where Wireless debugging listens
                        if (n.getName().startsWith("wlan")) b.insert("127.0.0.1".length(), " " + a.getHostAddress());
                        else b.append(' ').append(a.getHostAddress());
                    }
                }
            }
        } catch (Exception ignored) { // (the phone's own address only, as before)
        }
        return b.toString();
    }

    private static boolean listening(int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", port), 300);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** Ports on this phone that something listens on, in the range Wireless debugging picks its port from. */
    /**
     * Wireless debugging's ports once Buddy's walk has switched it on (they open a moment later). The walk no longer
     * opens the Wireless debugging page to read the port there: on a phone that is already paired only the switch is
     * needed, and the port is found as adb finds it. Empty when it isn't on, or nothing opened in time.
     */
    private static List<Integer> portsOnceOn(Context c) {
        List<Integer> p = new ArrayList<>();
        for (int i = 0; i < 6 && p.isEmpty() && wirelessDebuggingOn(c); i++) {
            if (i > 0) sleep(1000);
            p = adbPorts(c);
        }
        return p;
    }

    private static List<Integer> adbPorts(Context c) {
        final List<Integer> open = Collections.synchronizedList(new ArrayList<>());
        ExecutorService ex = Executors.newFixedThreadPool(32);
        for (int p = 30000; p < 50000; p++) {
            final int port = p;
            ex.execute(() -> {
                try (Socket s = new Socket()) {
                    s.connect(new InetSocketAddress("127.0.0.1", port), 200);
                    open.add(port);
                } catch (IOException ignored) {
                }
            });
        }
        ex.shutdown();
        try {
            ex.awaitTermination(30, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
        List<Integer> out = new ArrayList<>(open);
        int last = Prefs.backgroundAdbPort(c);
        if (out.remove((Integer) last)) out.add(0, last); // the one that worked last time first
        return out;
    }

    /**
     * Where to pair: the port the dialog shows, or, when it shows none, the one the phone announces on the local
     * network for pairing (as adb on a computer finds it), then the other ports listening on this phone that could
     * be it. The first that takes the code is the one; at most six are tried.
     */
    private static List<Integer> pairingPorts(Context c, String shown) {
        List<Integer> out = new ArrayList<>();
        if (shown != null) {
            out.add(Integer.parseInt(shown));
            return out;
        }
        int announced = announcedPairingPort(c, 6000);
        if (announced > 0) out.add(announced);
        int connect = Prefs.backgroundAdbPort(c);
        for (int p : adbPorts(c)) if (p != connect && !out.contains(p) && out.size() < 6) out.add(p);
        return out;
    }

    /** The port this phone announces for pairing (_adb-tls-pairing._tcp), or 0 when none shows up in time. */
    private static int announcedPairingPort(Context c, long ms) {
        final android.net.nsd.NsdManager nsd = (android.net.nsd.NsdManager) c.getSystemService(Context.NSD_SERVICE);
        if (nsd == null) return 0;
        final int[] port = {0};
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        android.net.nsd.NsdManager.DiscoveryListener l = new android.net.nsd.NsdManager.DiscoveryListener() {
            @Override
            public void onServiceFound(android.net.nsd.NsdServiceInfo info) {
                try {
                    nsd.resolveService(info, new android.net.nsd.NsdManager.ResolveListener() {
                        @Override
                        public void onResolveFailed(android.net.nsd.NsdServiceInfo i, int error) {
                        }

                        @Override
                        public void onServiceResolved(android.net.nsd.NsdServiceInfo i) {
                            try { // this phone's own, not another device pairing on the same network
                                java.net.InetAddress host = i.getHost();
                                if (host != null && !host.isLoopbackAddress()
                                        && java.net.NetworkInterface.getByInetAddress(host) == null) return;
                            } catch (Exception ignored) {
                            }
                            port[0] = i.getPort();
                            done.countDown();
                        }
                    });
                } catch (Exception ignored) {
                }
            }

            @Override
            public void onServiceLost(android.net.nsd.NsdServiceInfo info) {
            }

            @Override
            public void onDiscoveryStarted(String type) {
            }

            @Override
            public void onDiscoveryStopped(String type) {
            }

            @Override
            public void onStartDiscoveryFailed(String type, int error) {
                done.countDown();
            }

            @Override
            public void onStopDiscoveryFailed(String type, int error) {
            }
        };
        try {
            nsd.discoverServices("_adb-tls-pairing._tcp", android.net.nsd.NsdManager.PROTOCOL_DNS_SD, l);
            done.await(ms, TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
        } finally {
            try {
                nsd.stopServiceDiscovery(l);
            } catch (Exception ignored) {
            }
        }
        return port[0];
    }

    /** Wireless debugging on or off, if Buddy was given the right to (granted over adb when it paired). */
    private static boolean wirelessDebugging(Context c, boolean on) {
        if (c.checkSelfPermission(SECURE) != PackageManager.PERMISSION_GRANTED) return false;
        try {
            boolean was = on && DebugLock.on(c);
            boolean done = android.provider.Settings.Global.putInt(c.getContentResolver(), "adb_wifi_enabled", on ? 1 : 0);
            // (one that was on already is the user's, or marked before; where Android hides the setting from apps, it
            // still reads as off now, and whose it is can't be told: left on, as the user's would be)
            if (done && !on) Prefs.setWirelessOurs(c, false);
            else if (done && !was && DebugLock.on(c)) Prefs.setWirelessOurs(c, true);
            return done;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean wirelessDebuggingOn(Context c) {
        return android.provider.Settings.Global.getInt(c.getContentResolver(), "adb_wifi_enabled", 0) == 1;
    }

    /** May Buddy switch Wireless debugging on by itself (the right its adb gave it when it paired, where the phone allows that)? */
    static boolean canSwitchWireless(Context c) {
        return c.checkSelfPermission(SECURE) == PackageManager.PERMISSION_GRANTED;
    }

    // ------------------------------------------------------------------ after a restart of the phone

    private static final int RESTART_TRIES = 3;
    /** How long Buddy waits for Wi-Fi after a restart before it leaves the helper to Start now. */
    private static final long RESTART_WIFI_MS = 30 * 60_000L;
    private static volatile boolean restarting;
    private static volatile String restartNote;
    private static android.net.ConnectivityManager.NetworkCallback wifiWait;
    /** Until when Buddy waits for Wi-Fi after this restart (ms since boot, sleep included; 0: it hasn't had to yet). */
    private static long wifiUntil;
    /** No try before then (ms since boot): the wait between two tries, which an unlock in between doesn't cut short. */
    private static volatile long restartNotBefore;

    /** Android's count of this phone's boots, or -1. */
    private static int boot(Context c) {
        return android.provider.Settings.Global.getInt(c.getContentResolver(), android.provider.Settings.Global.BOOT_COUNT, -1);
    }

    /**
     * The switch "After a restart". Turned on, it is for the restarts to come: the boot the phone is in
     * counts as done, so a helper that isn't running now is still the user's to start.
     */
    static void setRestart(Context c, boolean on) {
        Prefs.setBackgroundRestart(c, on);
        restartNote = null;
        if (on) Prefs.setBackgroundRestartTries(c, boot(c), RESTART_TRIES);
    }

    /** Why the helper wasn't started again after this restart, for the Background mode screen, or null. */
    static String restartNote() {
        return restartNote;
    }

    /**
     * The phone was restarted, which ended the helper, and the user asked Buddy to start it again by itself (main
     * thread; called when the accessibility service connects and each time the phone is unlocked, and it does
     * something once per boot). With the phone unlocked and on Wi-Fi (it waits RESTART_WIFI_MS for one), Buddy switches Wireless debugging on if the
     * phone gave it the right to, and starts the helper the way Start now does, only without walking Settings on the
     * user's screen. At most RESTART_TRIES tries per boot, a minute and then two apart, kept in Prefs so that Buddy
     * being restarted doesn't begin anew. It stops at once where trying again can't help: Buddy has no right to
     * switch Wireless debugging on, Android took the switch back (on a Wi-Fi that isn't "always allowed" it asks the
     * user instead), or the pairing is gone. Nothing is said to the user; the Background mode screen shows why.
     */
    static void afterRestart(final BuddyService svc) {
        if (BuddyService.get() != svc || !Prefs.backgroundRestart(svc) || !setUp(svc) || restarting) return;
        final int boot = boot(svc);
        if (boot < 0) return;
        if (Prefs.backgroundRestartBoot(svc) != boot) Prefs.setBackgroundRestartTries(svc, boot, 0);
        if (Prefs.backgroundRestartTries(svc) >= RESTART_TRIES) return;
        if (android.os.SystemClock.elapsedRealtime() < restartNotBefore) return; // (its turn comes: see below)
        if (svc.getSystemService(android.app.KeyguardManager.class).isKeyguardLocked()) return; // again when it's unlocked
        restarting = true;
        new Thread(() -> {
            long again = 0;
            try {
                again = restartTry(svc, boot);
            } catch (Exception ignored) {
            } finally {
                restarting = false;
            }
            if (again > 0) {
                restartNotBefore = android.os.SystemClock.elapsedRealtime() + again;
                svc.mainHandler().postDelayed(() -> afterRestart(svc), again + 500);
            }
        }, "background-restart").start();
    }

    /** One try. When to try again (ms from now), or 0: it runs, it waits for Wi-Fi, or it's given up for this boot. */
    private static long restartTry(BuddyService svc, int boot) {
        if (alive(svc)) { // nothing to do in this boot (the switch came on, or the service came back, with it running)
            Prefs.setBackgroundRestartTries(svc, boot, RESTART_TRIES);
            return 0;
        }
        // the wait for Wi-Fi ran out, whether or not anything was still listening for one (a Wi-Fi that came while the
        // phone was locked ended that) and however long the phone slept: not hours later on whatever Wi-Fi it finds
        synchronized (Background.class) {
            if (wifiUntil != 0 && android.os.SystemClock.elapsedRealtime() >= wifiUntil) {
                stopWifiWait(svc);
                return gaveUp(svc, boot, "there was no Wi-Fi after the restart");
            }
        }
        if (!onWifi(svc)) { // Wireless debugging only exists on Wi-Fi: waiting for it isn't a try
            waitForWifi(svc, boot);
            return 0;
        }
        int tries = Prefs.backgroundRestartTries(svc) + 1;
        Prefs.setBackgroundRestartTries(svc, boot, tries);
        boolean was = wirelessDebuggingOn(svc);
        if (!was) {
            if (!wirelessDebugging(svc, true)) {
                return gaveUp(svc, boot, "this phone doesn't let Buddy switch Wireless debugging on by itself after a restart");
            }
            sleep(3000);
            if (!wirelessDebuggingOn(svc)) {
                // (off again in Buddy's own words too: Android may be asking the user about this Wi-Fi, and a yes
                // after Buddy has left would leave Wireless debugging on with nothing using it)
                wirelessDebugging(svc, false);
                return gaveUp(svc, boot, "Android didn't keep Wireless debugging on after the restart (it asks first on a "
                        + "Wi-Fi it isn't always allowed on)");
            }
        }
        String why;
        try {
            why = start(svc);
        } catch (RuntimeException e) {
            if (!was) wirelessDebugging(svc, false); // not started: as it was
            throw e;
        }
        if (why == null) { // (Wireless debugging stays on, as after Start now; it goes off with the Wi-Fi)
            restartNote = null;
            Prefs.setBackgroundRestartTries(svc, boot, RESTART_TRIES);
            return 0;
        }
        if (!was) wirelessDebugging(svc, false); // not started: as it was
        restartNote = why; // (kept by start() too)
        // the pairing is gone, or Wireless debugging didn't come up although it was switched on: no use trying again
        if (tries >= RESTART_TRIES || why.contains("paired") || why.startsWith("Wireless debugging is off")) {
            Prefs.setBackgroundRestartTries(svc, boot, RESTART_TRIES);
            return 0;
        }
        return tries * 60_000L;
    }

    private static long gaveUp(Context c, int boot, String why) {
        restartNote = why;
        keepWhy(why, why.contains("paired")); // (newer than the last Start now's: this one shows)
        Prefs.setBackgroundRestartTries(c, boot, RESTART_TRIES);
        return 0;
    }

    /** Is the phone on a Wi-Fi network (under a VPN or not)? */
    private static boolean onWifi(Context c) {
        try {
            android.net.ConnectivityManager cm = c.getSystemService(android.net.ConnectivityManager.class);
            for (android.net.Network n : cm.getAllNetworks()) {
                android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc != null && nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                        && !nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    /**
     * No Wi-Fi after the restart: afterRestart goes on when one connects. If none does within RESTART_WIFI_MS, that
     * was it for this boot: Wireless debugging isn't switched on hours later, on whatever Wi-Fi the phone then finds.
     */
    private static synchronized void waitForWifi(final BuddyService svc, final int boot) {
        if (wifiWait != null) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (wifiUntil == 0) wifiUntil = now + RESTART_WIFI_MS; // (one wait in all: a Wi-Fi that comes and goes doesn't stretch it)
        if (now >= wifiUntil) {
            gaveUp(svc, boot, "there was no Wi-Fi after the restart");
            return;
        }
        final android.net.ConnectivityManager.NetworkCallback cb = new android.net.ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(android.net.Network n) {
                stopWifiWait(svc);
                restartNotBefore = android.os.SystemClock.elapsedRealtime() + 5000; // (a moment for it to settle)
                svc.mainHandler().postDelayed(() -> afterRestart(svc), 5500);
            }
        };
        try {
            svc.getSystemService(android.net.ConnectivityManager.class).registerNetworkCallback(
                    new android.net.NetworkRequest.Builder().addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI).build(), cb);
        } catch (Exception e) {
            return;
        }
        wifiWait = cb;
        svc.mainHandler().postDelayed(() -> {
            synchronized (Background.class) {
                if (wifiWait != cb) return;
                stopWifiWait(svc);
                gaveUp(svc, boot, "there was no Wi-Fi after the restart");
            }
        }, wifiUntil - now);
    }

    /** Stops waiting for Wi-Fi (it came, it took too long, or the accessibility service ends). */
    static synchronized void stopWifiWait(Context c) {
        if (wifiWait == null) return;
        try {
            c.getSystemService(android.net.ConnectivityManager.class).unregisterNetworkCallback(wifiWait);
        } catch (Exception ignored) {
        }
        wifiWait = null;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    // ------------------------------------------------------------------ setting up: adb, then pairing

    static Step step() {
        return step;
    }

    static String detail() {
        return detail;
    }

    /** The set-up screen redraws when the step changes (null when it closes). */
    static void listen(Runnable r) {
        listener = r;
    }

    /**
     * The set-up stopped: why, kept for the screen and Check Buddy. pair: pairing is what failed, so Pair again is
     * the way on (not when adb didn't install, or it paired and only the helper didn't start).
     */
    private static void fail(String why, boolean pair) {
        keepWhy(why, pair);
        set(Step.FAILED, why);
    }

    /** As it was before this try: a set-up that never got to pairing leaves Pair again where it was. */
    private static boolean pairWanted() {
        Context c = BuddyApp.context();
        return c != null && Prefs.backgroundWhy(c) != null && Prefs.backgroundWhyPair(c);
    }

    private static void set(Step s, String d) {
        step = s;
        detail = d == null ? "" : d;
        if (s == Step.READY) keepWhy(null, false);
        Runnable r = listener;
        if (r != null) r.run();
    }

    /** Set up, as below, through the connected service. False: there is none, and nothing began. */
    static boolean beginSetup() {
        BuddyService svc = BuddyService.get();
        if (svc == null) return false;
        beginSetup(svc);
        return true;
    }

    /**
     * Set up: installs adb in Buddy's Linux if it isn't there, then waits (5 minutes) for the user to open "Pair
     * device with pairing code" in Wireless debugging. Buddy's accessibility service reads the code and the port
     * off that dialog, pairs, and starts the helper. Only this flow reads that dialog, and only while it waits.
     */
    static void beginSetup(final BuddyService svc) {
        if (step == Step.INSTALLING || step == Step.WAITING || step == Step.PAIRING || step == Step.STARTING) return;
        set(Step.INSTALLING, "");
        new Thread(() -> {
            try {
                if (!Linux.installed(svc)) {
                    fail(svc.getString(R.string.background_needs_linux), pairWanted());
                    return;
                }
                String out = Linux.exec(svc, "command -v adb >/dev/null && echo ADB_OK && exit 0; "
                        + "grep -q '^@edge .*/edge/community' /etc/apk/repositories || "
                        + "echo '@edge " + Mirrors.alpine(svc) + "/edge/community' >>/etc/apk/repositories; "
                        + "grep -q '^@edge .*/edge/main' /etc/apk/repositories || "
                        + "echo '@edge " + Mirrors.alpine(svc) + "/edge/main' >>/etc/apk/repositories; "
                        + Linux.apk(240) + "update -q 2>&1 | tail -2; " + Linux.apk(240) + "add -q android-tools-adb@edge 2>&1 | tail -3; "
                        + "command -v adb >/dev/null && echo ADB_OK", 900);
                if (!out.contains("ADB_OK")) {
                    fail(Linux.lockNote(svc, out.trim()), pairWanted());
                    return;
                }
                // (Settings.Global.DEVELOPMENT_SETTINGS_ENABLED isn't asked: a Pixel on Android 17 answers 0 with
                // Developer options on, issue #29. Whether they're on shows when Buddy opens them.)
                // (this attempt's: a question left open by an earlier one counts for nothing in it, see askForCode)
                final int mine = ++attempt;
                typed = null;
                lastSeen = null;
                settingsInFront = false;
                frontUnread = false;
                dialogSeen = false;
                tappedPair = false;
                asking = false;
                askAgainAt = 0;
                asks = 0;
                waitUntil = System.currentTimeMillis() + 5 * 60_000;
                set(Step.WAITING, "");
                // Buddy goes there itself; wherever that stops short, the user does the step and it carries on
                final java.util.concurrent.atomic.AtomicBoolean walked = new java.util.concurrent.atomic.AtomicBoolean();
                new Thread(() -> {
                    try {
                        walkNote(svc, true); // (it uses the screen now: said on it)
                        try {
                            openWireless(svc, true);
                        } finally {
                            walkNote(svc, false);
                        }
                    } catch (Exception ignored) {
                    } finally {
                        walked.set(true);
                    }
                }).start();
                String[] found = null;
                long inSettings = 0; // since when Settings has been in front with Buddy's walk over, unread
                while (step == Step.WAITING && System.currentTimeMillis() < waitUntil && found == null) {
                    sleep(700);
                    found = pairingDialog(svc);
                    if (found == null) found = typed;
                    // some phones don't let Buddy read that dialog (a Pixel on Android 17, issue #93): the user types
                    // the code into the bubble instead, over Settings, as the code only works while the dialog is open.
                    // Asked once Settings has been in front for a while after Buddy's own way there ended: 20 s where
                    // the dialog is likely open (Buddy tapped its row, sees its fields, or an app window it can't
                    // read), a minute and a half otherwise (someone still turning Developer options or Wi-Fi on isn't
                    // asked for a code they can't have yet). "It isn't open yet" asks again later; setup goes on
                    long now = System.currentTimeMillis();
                    if (found != null || !walked.get() || !(settingsInFront || frontUnread)) inSettings = 0;
                    else if (inSettings == 0) inSettings = now;
                    long need = tappedPair || dialogSeen || frontUnread ? 20_000 : 90_000;
                    if (found == null && !asking && asks < 3 && inSettings != 0 && now - inSettings > need && now > askAgainAt) {
                        asking = true;
                        asks++;
                        askForCode(svc, mine);
                    }
                }
                if (step != Step.WAITING) return; // cancelled
                if (found == null) { // the likeliest reason comes along when the phone says Developer options are off
                    fail(svc.getString(R.string.background_no_dialog)
                            + (walkStopped.isEmpty() ? "" : "\n(" + walkStopped + ")")
                            + (lastSeen == null ? "" : "\n(Buddy saw " + lastSeen + ")"), true);
                    return;
                }
                set(Step.PAIRING, "");
                StringBuilder tryPorts = new StringBuilder();
                for (int port : pairingPorts(svc, found[1])) tryPorts.append(' ').append(port);
                if (tryPorts.length() == 0) {
                    fail(svc.getString(R.string.background_no_dialog) + "\n(no pairing port found)", true);
                    return;
                }
                // (on the phone's own address, then its Wi-Fi one, as for connecting: issue #79)
                String paired = adb(svc, setUp(svc), AdbKey.START + "ok=''; for p in" + tryPorts + "; do "
                        + "for h in " + hosts() + "; do "
                        + "r=$(timeout 15 adb pair $h:$p " + found[0] + " 2>&1 | tail -2); echo \"$h:$p: $r\"; "
                        + "case \"$r\" in *'Successfully paired'*) ok=1; break;; esac; done; [ -n \"$ok\" ] && break; done; "
                        + "adb kill-server >/dev/null 2>&1", 150);
                if (!paired.contains("Successfully paired")) {
                    fail(paired.trim(), true);
                    return;
                }
                Prefs.setBackgroundPaired(svc, true);
                set(Step.STARTING, "");
                sleep(1500); // the dialog closes and Wireless debugging lists the new device
                String why = start(svc);
                if (why != null) {
                    fail(why, why.contains("paired")); // (paired just now: Start now is the way on)
                    return;
                }
                set(Step.READY, "");
            } catch (Exception e) {
                fail(e.getMessage() == null ? e.toString() : e.getMessage(), true);
            }
        }).start();
    }

    static void cancelSetup() {
        if (step == Step.WAITING) set(Step.IDLE, "");
    }

    /** Forget the pairing and stop the helper (its displays go with it). */
    static void remove(final Context c) {
        final boolean paired = setUp(c);
        Prefs.setBackgroundPaired(c, false);
        displays.clear();
        keepWhy(null, false);
        set(Step.IDLE, "");
        new Thread(() -> {
            HiddenMute.restoreAllNow(c); // while the helper still runs: what Buddy silenced is heard again
            try {
                call(c, "quit");
            } catch (IOException e) {
                askOld(c, "quit", 5_000);
            }
            Prefs.forgetBackgroundKey(c);
            if (Prefs.backgroundFixed(c) && fixedOpen()) closeFixedPort(c); // (while its key is still there)
            Prefs.setBackgroundFixed(c, false);
            Prefs.setWirelessOurs(c, false);
            try {
                if (paired) adb(c, true, AdbKey.forget(), 30); // (unpaired, a key in the old place isn't Buddy's)
            } catch (Exception ignored) {
            }
        }).start();
    }

    // ------------------------------------------------------------------ Settings, walked by Buddy itself

    /** A label of Android's Settings app in the phone's language (its own text, by its name there), or null. */
    private static String settingsLabel(Context c, String name) {
        try {
            Context s = c.createPackageContext("com.android.settings", 0);
            int id = s.getResources().getIdentifier(name, "string", "com.android.settings");
            return id == 0 ? null : s.getString(id);
        } catch (Exception e) {
            return null;
        }
    }

    private interface Match {
        boolean is(AccessibilityNodeInfo n);
    }

    private static AccessibilityNodeInfo first(AccessibilityNodeInfo n, Match m, int depth) {
        if (n == null || depth > 40) return null;
        if (m.is(n)) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo f = first(n.getChild(i), m, depth + 1);
            if (f != null) return f;
        }
        return null;
    }

    /** The first node in a window of Settings that matches, or null. */
    private static AccessibilityNodeInfo inSettings(BuddyService svc, Match m) {
        try {
            for (AccessibilityWindowInfo w : svc.getWindows()) {
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null || !"com.android.settings".contentEquals(String.valueOf(root.getPackageName()))) continue;
                AccessibilityNodeInfo f = first(root, m, 0);
                if (f != null) return f;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static Match text(final String label) {
        return n -> n.getText() != null && label.contentEquals(n.getText().toString().trim()) && n.isVisibleToUser();
    }

    private static AccessibilityNodeInfo await(BuddyService svc, Match m, long ms) {
        long until = System.currentTimeMillis() + ms;
        do {
            AccessibilityNodeInfo n = inSettings(svc, m);
            if (n != null) return n;
            sleep(300);
        } while (System.currentTimeMillis() < until && going());
        return null;
    }

    /** Buddy walks Settings only while the set-up waits for the pairing dialog, or Start now asked for it. */
    private static volatile boolean walking;

    private static boolean going() {
        return step == Step.WAITING || walking;
    }

    private static boolean click(AccessibilityNodeInfo n) {
        for (int i = 0; n != null && i < 5; i++, n = n.getParent())
            if (n.isClickable()) return n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        return false;
    }

    /**
     * Developer options → Wireless debugging (switched on if it's off, "Allow" on Android's question), and only with
     * pair on into the Wireless debugging page and its "Pair device with pairing code" (a phone that is paired already
     * needs just the switch: the port is found as adb finds it, see portsOnceOn). The rows are found by Settings' own labels, so in any language; where one
     * isn't found this stops and the user goes on by hand (the set-up's loop sees the pairing dialog either way).
     * With pair, returns the port the page shows for connecting (0 when it didn't get that far); without, 0.
     */
    /** Where Buddy's own walk through Settings stopped short, for the error the user reports ("" when it didn't). */
    private static volatile String walkStopped = "";

    private static int stopped(String where) {
        walkStopped = where;
        return 0;
    }

    /** One walk through Settings at a time (Start now's and the lock notification's shared walking and alwaysAllow). */
    private static final Object WALK = new Object();

    /** Buddy's own walk through Settings for Start now, with the note on the screen while it lasts. */
    private static int walk(BuddyService svc, boolean pairToo) {
        return walk(svc, pairToo, false);
    }

    /** always: tick "Always allow on this network" on Android's question too. */
    private static int walk(BuddyService svc, boolean pairToo, boolean always) {
        synchronized (WALK) {
            walking = true;
            alwaysAllow = always;
            walkNote(svc, true);
            try {
                return openWireless(svc, pairToo);
            } finally {
                walking = false;
                alwaysAllow = false;
                walkNote(svc, false);
            }
        }
    }

    /** Tick "Always allow on this network" on Android's question too (the lock's notification: see below). */
    private static volatile boolean alwaysAllow;

    /**
     * For the lock's "allow it on this Wi-Fi" notification: the walk Start now does (Developer options, the switch
     * flipped there the way a finger does, so Android asks about this Wi-Fi; "Always allow" ticked and Allow tapped).
     * Before, the notification only opened Settings on the switch and left the tap to the user, which read as "it
     * opened Developer options and did nothing". True when Wireless debugging is on afterwards.
     */
    static boolean switchWirelessInSettings(BuddyService svc) {
        walk(svc, false, true);
        sleep(1500); // (the phone takes a moment to say it is on)
        return DebugLock.reallyOn(svc);
    }

    private static android.view.View walkNote;

    /**
     * A line at the bottom of the screen while Buddy itself works in Settings (it opens Developer options and flips
     * Wireless debugging): without it the screen changed by itself with no word of who did it. A small window that
     * takes no touches, like the bubble; the walk reads Settings' own window only, so the line can't mislead it.
     */
    private static void walkNote(final BuddyService svc, final boolean show) {
        svc.runOnMain(() -> {
            android.view.WindowManager wm = svc.getSystemService(android.view.WindowManager.class);
            if (walkNote != null) {
                try {
                    wm.removeView(walkNote);
                } catch (Exception ignored) {
                }
                walkNote = null;
            }
            if (!show) return;
            android.widget.TextView t = Ui.text(svc, svc.getString(R.string.background_using_screen), 14, Ui.TEXT);
            int pad = Ui.dp(svc, 16);
            t.setPaddingRelative(pad, Ui.dp(svc, 12), pad, Ui.dp(svc, 12));
            t.setBackground(Ui.rounded(svc, Ui.CARD2, 22));
            android.view.WindowManager.LayoutParams lp = new android.view.WindowManager.LayoutParams(
                    android.view.WindowManager.LayoutParams.WRAP_CONTENT, android.view.WindowManager.LayoutParams.WRAP_CONTENT,
                    android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    android.graphics.PixelFormat.TRANSLUCENT);
            lp.gravity = android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL;
            lp.y = Ui.dp(svc, 96);
            try {
                wm.addView(t, lp);
                walkNote = t;
            } catch (Exception ignored) { // then it walks without the line, as before
            }
        });
    }

    private static int openWireless(final BuddyService svc, boolean pairToo) {
        walkStopped = "";
        final String wireless = settingsLabel(svc, "enable_adb_wireless"), pair = settingsLabel(svc, "adb_pair_method_code_title");
        svc.runOnMain(() -> {
            try {
                // Android's own Settings scrolls to a row named this way and marks it (its key has been the same since
                // Android 11); a maker's Settings that doesn't know the extras just opens the page
                android.os.Bundle row = new android.os.Bundle();
                row.putString(":settings:fragment_args_key", "toggle_adb_wireless");
                svc.startActivity(new android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                        .putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
                        .putExtra(":settings:show_fragment_args", row)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP));
            } catch (Exception ignored) {
            }
        });
        if (wireless == null || pair == null) return stopped("Settings has no text named " + (wireless == null ? "enable_adb_wireless" : "adb_pair_method_code_title"));
        if (await(svc, n -> n.isScrollable(), 5000) == null) return stopped("Developer options didn't open as a list");
        sleep(500);
        AccessibilityNodeInfo title = null;
        for (int i = 0; i < 40 && going() && title == null; i++) {
            title = inSettings(svc, text(wireless));
            if (title != null) break;
            // the list itself: on stock Android the page's collapsing title bar is scrollable too, comes first, and
            // answers "scrolled" for ever without moving the list (issue #29, a Pixel)
            AccessibilityNodeInfo list = inSettings(svc, n -> n.isScrollable() && isList(n));
            if (list == null) list = inSettings(svc, n -> n.isScrollable());
            if (list == null || !list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) break;
            sleep(450);
        }
        if (title == null) return stopped("no row named \"" + wireless + "\" in Developer options");
        sleep(400); // the list comes to rest
        title = inSettings(svc, text(wireless));
        if (title == null) return stopped("the row \"" + wireless + "\" went out of sight");
        AccessibilityNodeInfo row = title, sw = null;
        for (int i = 0; i < 4 && row != null && sw == null; i++, row = row.getParent()) sw = first(row, n -> n.isCheckable(), 0);
        if (sw != null && !sw.isChecked()) {
            if (!sw.isEnabled() || !click(sw)) return stopped("the switch of \"" + wireless + "\" can't be turned on (no Wi-Fi?)"); // the user sees why
            Prefs.setWirelessOurs(svc, true);
            AccessibilityNodeInfo allow = await(svc, n -> "android:id/button1".equals(n.getViewIdResourceName()), 4000);
            if (allow != null && alwaysAllow) {
                // Android's question about this Wi-Fi: "Always allow on this network" ticked too, as the lock's
                // notification asks for, or the phone asks again at every access point change (its own check box, by
                // its id; where a maker named it otherwise nothing is ticked)
                try {
                    android.view.accessibility.AccessibilityWindowInfo w = allow.getWindow();
                    AccessibilityNodeInfo root = w == null ? null : w.getRoot();
                    AccessibilityNodeInfo always = root == null ? null : first(root, n -> n.isCheckable() && !n.isChecked()
                            && n.getViewIdResourceName() != null && n.getViewIdResourceName().endsWith(":id/alwaysUse"), 0);
                    if (always != null) {
                        always.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                        sleep(200);
                    }
                } catch (Exception ignored) {
                }
            }
            if (allow != null) click(allow);
            sleep(1500);
            title = inSettings(svc, text(wireless));
            if (title == null) return stopped("the row \"" + wireless + "\" was gone after switching it on");
        }
        if (!pairToo) return 0; // switched on (or on already): the page itself is only for pairing
        if (!click(title)) return stopped("the row \"" + wireless + "\" took no tap");
        AccessibilityNodeInfo code = await(svc, text(pair), 6000);
        if (code == null) return stopped("no \"" + pair + "\" on the " + wireless + " screen");
        // this screen also shows the port to connect to: no need to look for it
        int port = 0;
        AccessibilityNodeInfo address = inSettings(svc, n -> n.getText() != null && ADDRESS.matcher(n.getText().toString().trim()).matches());
        if (address != null) {
            Matcher m = ADDRESS.matcher(address.getText().toString().trim());
            if (m.matches()) port = Integer.parseInt(m.group(1));
        }
        if (port > 0) Prefs.setBackgroundAdbPort(svc, port);
        if (pairToo) {
            click(code);
            tappedPair = true; // (the dialog is likely open now: see beginSetup's wait)
        }
        return port;
    }

    /** The pairing code the user typed into the bubble (askForCode), as {code, null}, or null. */
    private static volatile String[] typed;
    /** That question is open; not before when it is asked again (after "It isn't open yet"); how often it was asked. */
    private static volatile boolean asking;
    private static volatile long askAgainAt;
    private static volatile int asks;
    /** Signs the dialog is open: Buddy's walk tapped its row; its own fields are on screen (pairingDialog's last look). */
    private static volatile boolean tappedPair, dialogSeen;
    /** Settings is in front right now, or a window Buddy can't read at all (pairingDialog's last look). */
    private static volatile boolean settingsInFront, frontUnread;
    /** Which setup attempt runs: an earlier one's question, still open, is told apart by it. */
    private static volatile int attempt;

    /**
     * Asks in the bubble for the code that "Pair with device" shows, next to the bubble so the dialog stays open; it
     * closes by itself if Buddy reads the dialog meanwhile. A code goes to typed (Buddy finds the port itself, see
     * pairingPorts: a number typed beside the code is as likely the connect port, which doesn't pair); an answer
     * without one is asked again at once; "It isn't open yet", a closed question or none in time asks again later
     * (see beginSetup's wait). mine: the setup attempt it belongs to; in a later one it counts for nothing.
     */
    private static void askForCode(BuddyService svc, final int mine) {
        new Thread(() -> {
            McpServer.CALLER_REMOTE.set("Buddy"); // (the card's label: Buddy's own question, of no chat or session)
            try {
                for (int i = 0; i < 3 && step == Step.WAITING && attempt == mine; i++) {
                    // what closes the question by itself: Buddy read the dialog after all (kept: the question looks
                    // twice, and a second look that finds nothing must not undo the first), or this setup is over
                    final String[][] read = {null};
                    final boolean[] over = {false};
                    String a = WebDevices.questionOnPhone(BuddyCore.get(), svc.getString(R.string.background_type_code),
                            java.util.Collections.singletonList(svc.getString(R.string.background_no_code)), true, () -> {
                                if (read[0] == null && !over[0]) {
                                    if (step != Step.WAITING || attempt != mine) over[0] = true;
                                    else read[0] = pairingDialog(svc);
                                }
                                return read[0] != null || over[0] ? "read" : null;
                            });
                    if (attempt != mine || step != Step.WAITING) return; // (another attempt's by now, or over)
                    if (read[0] != null) {
                        typed = read[0];
                        return;
                    }
                    if (over[0] || !a.startsWith("ANSWER (typed")) return; // the button, closed, or no answer in time
                    String code = codeIn(a.substring(a.indexOf(':') + 1));
                    if (code != null) {
                        typed = new String[]{code, null};
                        return;
                    }
                }
            } catch (Exception ignored) {
            } finally {
                McpServer.CALLER_REMOTE.remove();
                if (attempt == mine) { // (asked again in a while, if the code still isn't there)
                    askAgainAt = System.currentTimeMillis() + 45_000;
                    asking = false;
                }
            }
        }, "pair-code-ask").start();
    }

    /**
     * The 6-digit pairing code in what the user typed, or null: digits of any script, written in one piece or as
     * "482 913" (with spaces or dashes inside it).
     */
    static String codeIn(String said) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < said.length(); ) {
            int cp = said.codePointAt(i), d = Character.digit(cp, 10);
            b.append(d >= 0 ? String.valueOf(d) : new String(Character.toChars(cp)));
            i += Character.charCount(cp);
        }
        Matcher whole = Pattern.compile("(?<!\\d)(\\d{6})(?!\\d)").matcher(b);
        if (whole.find()) return whole.group(1);
        Matcher parts = Pattern.compile("(?<!\\d)(\\d{3})[ \\-\u00a0](\\d{3})(?!\\d)").matcher(b);
        return parts.find() ? parts.group(1) + parts.group(2) : null;
    }

    private static boolean isList(AccessibilityNodeInfo n) {
        String cls = String.valueOf(n.getClassName()), id = String.valueOf(n.getViewIdResourceName());
        return cls.endsWith("RecyclerView") || cls.endsWith("ListView") || id.endsWith(":id/recycler_view") || id.endsWith(":id/list");
    }

    private static final Pattern CODE = Pattern.compile("^\\d{6}$");
    private static final Pattern ADDRESS = Pattern.compile("^(?:\\d{1,3}\\.){3}\\d{1,3}:(\\d{4,5})$");

    /**
     * {code, port} when Settings shows its "Pair with device" dialog right now, else null. The port is null when the
     * dialog doesn't show it: Android 17 moved the address to a page of its own (issue #29), so it's found another
     * way (see pairingPorts).
     */
    private static String[] pairingDialog(BuddyService svc) {
        try {
            java.util.Set<String> apps = new java.util.LinkedHashSet<>();
            boolean settings = false, unread = false;
            sawDialogFields = false;
            java.util.Set<String> shapes = new java.util.LinkedHashSet<>();
            int[] texts = {0};
            for (AccessibilityWindowInfo w : svc.getWindows()) {
                AccessibilityNodeInfo root = w.getRoot();
                String pkg = root == null ? "(a window Buddy can't read)" : String.valueOf(root.getPackageName());
                // (an app's window, as the dialog would be: bars and overlays that give nothing don't count)
                if (root == null && w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION) unread = true;
                apps.add(pkg);
                if (root == null || !"com.android.settings".contentEquals(pkg)) continue;
                settings = true;
                String[] found = new String[2];
                scan(root, found, 0, shapes, texts);
                if (found[0] != null) return found;
            }
            settingsInFront = settings;
            frontUnread = unread;
            dialogSeen = sawDialogFields;
            // what Buddy could see instead, for the reason when setup gives up (issue #93): the apps in front and, in
            // Settings, how many texts and the shapes of the numbers among them (digits as #, never the numbers)
            String now = "in front: " + (apps.isEmpty() ? "no window" : android.text.TextUtils.join(", ", apps)) + (settings
                    ? "; in Settings " + texts[0] + " texts, numbers shaped: " + (shapes.isEmpty() ? "none" : shapes) : "");
            if (settings || lastSeen == null || !lastSeen.contains("in Settings")) lastSeen = now; // (Settings' last look stays)
        } catch (Exception e) {
            lastSeen = "reading the screen failed: " + e;
            frontUnread = true;
        }
        return null;
    }

    /** scan's note for pairingDialog: the dialog's own fields were among what it read. */
    private static volatile boolean sawDialogFields;

    /** What pairingDialog last saw in place of the dialog (see there), for the reason when setup gives up. */
    private static volatile String lastSeen;

    private static void scan(AccessibilityNodeInfo n, String[] found, int depth, java.util.Set<String> shapes, int[] texts) {
        if (n == null || depth > 30) return;
        CharSequence t = n.getText();
        if (t != null) {
            String s = t.toString().trim(), id = String.valueOf(n.getViewIdResourceName());
            texts[0]++;
            // (Android's own names for the dialog's fields: it is open, also where its code isn't one Buddy knows)
            if (id.endsWith(":id/pairing_code") || id.endsWith(":id/ip_addr") || id.endsWith(":id/pairing_caption")) sawDialogFields = true;
            if (s.length() <= 30 && s.matches(".*\\d.*") && shapes.size() < 12) shapes.add(s.replaceAll("\\d", "#").replaceAll("[^#:. -]", "x"));
            if (CODE.matcher(s).matches()) found[0] = s;
            Matcher m = ADDRESS.matcher(s);
            if (m.matches()) found[1] = m.group(1);
            else if (id.endsWith(":id/ip_addr")) { // the dialog's own address field, whatever kind of address it shows
                Matcher last = Pattern.compile(":(\\d{4,5})$").matcher(s);
                if (last.find()) found[1] = last.group(1);
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) scan(n.getChild(i), found, depth + 1, shapes, texts);
    }

    /**
     * Opens a screen on the user's real screen, not a session's hidden one: Android's installer and its "allow from
     * this source" page are for the user to tap (an agent's taps are refused there), so on a hidden screen they'd
     * wait where nobody can see them.
     */
    static void startOnUserScreen(android.content.Context c, android.content.Intent i) {
        android.app.ActivityOptions o = android.app.ActivityOptions.makeBasic().setLaunchDisplayId(android.view.Display.DEFAULT_DISPLAY);
        c.startActivity(i, o.toBundle());
    }
}
