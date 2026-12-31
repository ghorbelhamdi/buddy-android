package app.buddy.assistant;

import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Buddy's helper for background mode. It is NOT part of the app's own process: Buddy starts it over adb as the shell
 * user (app_process with the APK as its class path), because only the shell user may make a display that other apps
 * run on. It owns one invisible display per chat and does there what Buddy's accessibility service does on the real
 * screen: open an app, tap, swipe, press Back, and hand out a picture of it. On phones where Android ties such a
 * display to the phone's own screen, it makes them through a virtual device instead (ShellDevice, issue #91).
 *
 * It listens on 127.0.0.1 only and does nothing for anyone but Buddy: both prove on each connection that they know the
 * key the helper fetched from Buddy at its start (HelperWire, HelperKeys). For background mode
 * it acts on the displays it made itself and nowhere else (what it does on the real screen is bring an app there, for
 * "Show on my screen", and turn it on, locked, for a chat that may ask for that: see light). `exec` is the exception:
 * it runs a command line as the shell user, for Buddy's phone_shell tool. Buddy sends it only when the user turned
 * Phone commands on, and after their approval card unless they turned that off too (see SideloadTools.phoneShell): the
 * key is what stands between an app on this phone and that. Buddy also sends it to install an app without Android's
 * dialog, after the user's yes on Buddy's own card or their tap on Update (see Background.install), when they turned
 * that on.
 *
 * One request per connection, lines of UTF-8: the command and its arguments, separated by tabs. The answer is
 * "OK …" or "ERR …" in one line; `frame` and `exec` answer "OK <bytes>" followed by that many bytes (a JPEG; the
 * exit code, a line break and the output).
 *
 * `aside` is the user's own way out: they opened an app that refuses to run beside Buddy. The helper takes Buddy out of
 * Android's list of accessibility services, opens that app anew, does nothing else for anyone until the user has left it
 * (AsideWatch), and puts Buddy back.
 */
public final class Shell {
    /** Raised when the protocol changes: Buddy restarts a helper that answers another number. */
    static final int VERSION = 20; // (20: "off"; 19: "aside" and "back", with the user's times; 17: both sides prove the key on every connection; 16: a refused touch is tried once more; 15: virtual devices and "light"; "open" and "ping" name a display's power, issue #91)
    /** A chat's display goes when nothing was asked of it for this long (Buddy keeps the ones in use alive). */
    private static final long IDLE_MS = 10 * 60_000;

    private static final class Screen {
        VirtualDisplay display;
        ImageReader reader;
        Image latest;
        int id, w, h;
        long used = SystemClock.uptimeMillis();
        /** Asleep between runs (see rest), and how it looked just before: what "frame" shows meanwhile. */
        volatile boolean resting;
        volatile Bitmap still;
        /** When the chat last acted on it or said it's still at work (looking at it doesn't count). */
        volatile long active = SystemClock.uptimeMillis();
        /** The display's power group, asked of the system when it is made (0: the phone's own, see DisplayPower). */
        int group;
        /** It belongs to the helper's virtual device (see ShellDevice). */
        boolean device;
        /** Why it doesn't, where the phone's own power group made it worth a try; null: it does, or needn't. */
        String noDevice;
    }

    /**
     * Sleeping or waking one of the helper's displays did the same to the phone's own screen: on this phone they
     * share their power whatever the system said. From then on no display is put to sleep or woken (issue #40: on a
     * Samsung foldable the real screen went dark again every few seconds and the phone couldn't be unlocked).
     */
    private static volatile boolean sharedPower;

    /** An app that Android doesn't let on a virtual device's display, and one that didn't come there. */
    private static final String REFUSED = "this app doesn't allow itself to be shown on a hidden screen like this phone's:"
            + " it can be used only on the phone's own screen, without background mode";
    private static final String NOT_THERE = "nothing opened on the hidden screen: the app may not allow itself to be shown"
            + " there. It can still be used on the phone's own screen, without background mode";

    /** Why the last power group couldn't be read. */
    private static volatile String unread;
    /** How the display made last gets its power, for "ping": a bug report then shows it. Null before the first. */
    private static volatile String lastPower;

    /** The display's power group (0 is the phone's own), or DisplayPower.UNREAD. */
    @android.annotation.SuppressLint({"BlockedPrivateApi", "SoonBlockedPrivateApi", "DiscouragedPrivateApi", "PrivateApi"})
    private static int powerGroup(android.view.Display d) {
        try {
            Class<?> ic = Class.forName("android.view.DisplayInfo");
            Object info = ic.getDeclaredConstructor().newInstance();
            android.view.Display.class.getMethod("getDisplayInfo", ic).invoke(d, info);
            return ic.getField("displayGroupId").getInt(info);
        } catch (Throwable t) {
            unread = String.valueOf(cause(t)).replace('\n', ' ');
            return DisplayPower.UNREAD;
        }
    }

    private static final Map<String, Screen> screens = new HashMap<>();
    private static DisplayManager dm;
    /** The shell package's context dm was made with. */
    private static Context context;
    /** Why this phone gives the helper no display manager (then there are no screens of its own), or null. */
    private static String noDisplays;
    private static Handler frames;
    private static Object inputManager;
    private static Method inject, setDisplayId;
    /** The Android user Buddy is installed for: its accessibility services and its apps. */
    private static String user;

    private Shell() {
    }

    /** port, where Buddy gives out the key (HelperKeys), and the Android user Buddy is installed for. */
    public static void main(String[] a) throws Exception {
        final int port = Integer.parseInt(a[0]);
        user = a[2];
        Looper.prepareMainLooper();
        try {
            dm = displayManager();
        } catch (Throwable e) { // an Android version or a maker's build that differs: the commands still work, and "open" says why
            Throwable cause = cause(e);
            noDisplays = String.valueOf(cause);
            System.err.println("BUDDY_SHELL no displays: " + noDisplays);
            cause.printStackTrace();
        }
        HandlerThread ht = new HandlerThread("frames");
        ht.start();
        frames = new Handler(ht.getLooper());
        final ServerSocket server;
        final String key;
        try {
            server = new ServerSocket(port, 16, InetAddress.getByName("127.0.0.1"));
            key = key(a[1], a[2]); // (with the port in hand: a helper that can't listen takes no key)
        } catch (Exception e) { // why goes to its log, which Buddy reads; the port is free again
            System.err.println("BUDDY_SHELL not started: " + e);
            System.exit(1);
            return;
        }
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                while (true) {
                    try {
                        final Socket s = server.accept();
                        new Thread(new Runnable() {
                            @Override
                            public void run() {
                                serve(s, key);
                            }
                        }).start();
                    } catch (Exception e) {
                        return;
                    }
                }
            }
        });
        t.setDaemon(true);
        t.start();
        final Handler main = new Handler(Looper.getMainLooper());
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                releaseIdle();
                main.postDelayed(this, 30_000);
            }
        }, 30_000);
        main.post(new Runnable() {
            @Override
            public void run() {
                synchronized (screens) {
                    ShellDevice.tidy();
                }
                main.postDelayed(this, 60_000);
            }
        });
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                keepResting();
                main.postDelayed(this, 5_000);
            }
        }, 5_000);
        System.out.println("BUDDY_SHELL " + VERSION + " " + android.os.Process.myPid());
        System.out.flush();
        Looper.loop();
    }

    /** This helper's key, from Buddy, which gives it to the shell user alone. */
    private static String key(String authority, String user) throws Exception {
        Process p = new ProcessBuilder("content", "call", "--uri", "content://" + authority, "--user", user,
                "--method", "key").redirectErrorStream(true).start();
        p.getOutputStream().close();
        if (!p.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly();
        StringBuilder said = new StringBuilder();
        for (String l; (l = line(p.getInputStream())) != null; ) said.append(l).append('\n');
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\bkey=([0-9a-f]{64})\\b").matcher(said);
        if (!m.find()) throw new IllegalStateException("Buddy gave the helper no key: " + said.toString().trim());
        return m.group(1);
    }

    /** What a call by reflection really failed with. */
    private static Throwable cause(Throwable t) {
        return t instanceof java.lang.reflect.InvocationTargetException && t.getCause() != null ? t.getCause() : t;
    }

    /** A system service by its name, or null when this phone has none. */
    @android.annotation.SuppressLint("PrivateApi")
    static android.os.IBinder binder(String name) throws Exception {
        return (android.os.IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, name);
    }

    /** The same as its interface (an AIDL class of Android's own), or null. */
    @android.annotation.SuppressLint("PrivateApi")
    static Object service(String name, String type) throws Exception {
        return Class.forName(type + "$Stub").getMethod("asInterface", android.os.IBinder.class).invoke(null, binder(name));
    }

    /** A DisplayManager that acts as the shell user: there is no app here, so its context is the system's, renamed. */
    // (this runs under app_process as the shell user, not in the app: the hidden-API rules lint checks don't apply)
    @android.annotation.SuppressLint({"BlockedPrivateApi", "SoonBlockedPrivateApi", "DiscouragedPrivateApi", "PrivateApi"})
    private static DisplayManager displayManager() throws Exception {
        Class<?> at = Class.forName("android.app.ActivityThread");
        Constructor<?> c = at.getDeclaredConstructor();
        c.setAccessible(true);
        Object thread = c.newInstance();
        Field cur = at.getDeclaredField("sCurrentActivityThread");
        cur.setAccessible(true);
        cur.set(null, thread);
        Field sys = at.getDeclaredField("mSystemThread");
        sys.setAccessible(true);
        sys.setBoolean(thread, true);
        // Samsung's framework asks the thread for its configuration while the system context is made (issue #23:
        // a NullPointerException in ActivityThread.getConfiguration on a Galaxy S24, Android 17). A thread made this
        // way has no configuration controller yet (attach() makes it, and isn't run here): give it one. Android 12+.
        try {
            Field cc = at.getDeclaredField("mConfigurationController");
            cc.setAccessible(true);
            if (cc.get(thread) == null) {
                Constructor<?> make = Class.forName("android.app.ConfigurationController")
                        .getDeclaredConstructor(Class.forName("android.app.ActivityThreadInternal"));
                make.setAccessible(true);
                cc.set(thread, make.newInstance(thread));
            }
        } catch (Throwable ignored) { // an Android without it doesn't need it
        }
        Context system = (Context) at.getMethod("getSystemContext").invoke(thread);
        Context ctx = new ContextWrapper(system) {
            @Override
            public String getPackageName() {
                return "com.android.shell";
            }

            @Override
            public String getOpPackageName() {
                return "com.android.shell";
            }

            @Override
            public AttributionSource getAttributionSource() {
                return new AttributionSource.Builder(android.os.Process.SHELL_UID).setPackageName("com.android.shell").build();
            }

            @Override
            public Context getApplicationContext() {
                return this;
            }
        };
        Constructor<DisplayManager> dc = DisplayManager.class.getDeclaredConstructor(Context.class);
        dc.setAccessible(true);
        context = ctx;
        return dc.newInstance(ctx);
    }

    private static void serve(Socket s, String key) {
        try {
            s.setSoTimeout(15_000);
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            HelperWire.Request asked = HelperWire.take(in, out, key);
            if (asked == null) return;
            String[] a = asked.command.split("\t", -1);
            byte[] body = null;
            String answer;
            try {
                if (aside != null && !AsideWatch.may(a[0])) throw new Refused(ASIDE_SAYS);
                if ("frame".equals(a[0])) {
                    body = frame(a[1], a.length > 2 ? Integer.parseInt(a[2]) : 0, a.length > 3 ? Integer.parseInt(a[3]) : 80);
                    answer = "OK " + body.length;
                } else if ("exec".equals(a[0])) { // exec <seconds> <the command line, Base64>
                    body = command(Integer.parseInt(a[1]), new String(android.util.Base64.decode(a[2], android.util.Base64.NO_WRAP),
                            StandardCharsets.UTF_8));
                    answer = "OK " + body.length;
                } else {
                    answer = "OK " + run(a);
                }
            } catch (Throwable e) {
                Throwable c = cause(e);
                // (the helper's own reasons are sentences for the agent: without the exception's name in front)
                answer = "ERR " + (c instanceof Refused ? c.getMessage() : String.valueOf(c)).replace('\n', ' ');
                body = null;
            }
            asked.answer(answer, body);
        } catch (Exception ignored) {
        } finally {
            try {
                s.close();
            } catch (Exception ignored) {
            }
        }
    }

    /** Not done, for a reason the agent is told as it stands. */
    private static final class Refused extends IllegalStateException {
        Refused(String why) {
            super(why);
        }
    }

    /** One line (without its end), or null at the end of the stream; lines here are short. */
    private static String line(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int c; (c = in.read()) >= 0; ) {
            if (c == '\n') return new String(b.toByteArray(), StandardCharsets.UTF_8);
            if (b.size() > 65536) return null;
            b.write(c);
        }
        return b.size() == 0 ? null : new String(b.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String run(String[] a) throws Exception {
        switch (a[0]) {
            case "ping": // version, pid, how its last display gets its power, and what's wrong with it if anything
                return VERSION + " " + android.os.Process.myPid() + (lastPower == null ? "" : " power "
                        + (sharedPower ? "shared after all, seen when it slept or woke; read as " : "") + lastPower)
                        + (noDisplays == null ? "" : " nodisplays " + noDisplays);
            case "open": { // open <chat> <w> <h> <dpi>: the chat's display, made now if it has none → its id and kind
                Screen s = open(a[1], Integer.parseInt(a[2]), Integer.parseInt(a[3]), Integer.parseInt(a[4]));
                // (no kind before Android 14: no step there can tell that the display sleeps, so the phone's screen is
                // never turned on for one, and Buddy isn't to hold it on while the phone is locked either)
                return s.id + (tellsSleep() ? " " + kind(s) : "");
            }
            case "close":
                close(a[1]);
                return "";
            case "list": {
                StringBuilder b = new StringBuilder();
                synchronized (screens) {
                    for (Map.Entry<String, Screen> e : screens.entrySet()) {
                        e.getValue().used = "keep".equals(a.length > 1 ? a[1] : "") ? SystemClock.uptimeMillis() : e.getValue().used;
                        b.append(b.length() == 0 ? "" : " ").append(e.getKey()).append('=').append(e.getValue().id);
                    }
                }
                return b.toString();
            }
            case "rest": // the chat's run ended: its display sleeps until the next
                rest(screen(a[1]));
                return "";
            case "keep": // the chat is still at work: its display stays
                screen(a[1]).active = SystemClock.uptimeMillis();
                return "";
            case "light": // light <chat>: the phone's own screen on, for a chat whose display sleeps and wakes with it
                light(screen(a[1]));
                return "";
            case "start": { // start <chat> <component>: the app's screen, on the chat's display
                Screen s = awake(a[1]);
                component(a[2]);
                return start(s, a[2].substring(0, a[2].indexOf('/')), "start", "--display", String.valueOf(s.id), "-n", a[2], "-a", "android.intent.action.MAIN",
                        "-c", "android.intent.category.LAUNCHER");
            }
            case "view": { // view <chat> <uri> [package]: a link, opened on the chat's display
                Screen s = awake(a[1]);
                List<String> c = new ArrayList<>(java.util.Arrays.asList("start", "--display", String.valueOf(s.id),
                        "-a", "android.intent.action.VIEW", "-d", a[2]));
                if (a.length > 3 && !a[3].isEmpty()) {
                    pkg(a[3]);
                    c.add("-p");
                    c.add(a[3]);
                }
                return start(s, a.length > 3 ? a[3] : "", c.toArray(new String[0]));
            }
            case "show": // show <component>: bring that app to the real screen ("Show on my screen")
                component(a[1]);
                return am("start", "--display", "0", "-n", a[1], "-a", "android.intent.action.MAIN",
                        "-c", "android.intent.category.LAUNCHER");
            case "gesture": { // gesture <chat> <ms> x,y x,y …: one finger along the points in that time (a tap: one point)
                Screen s = awake(a[1]);
                long ms = Long.parseLong(a[2]);
                float[] xs = new float[a.length - 3], ys = new float[a.length - 3];
                for (int i = 3; i < a.length; i++) {
                    int comma = a[i].indexOf(',');
                    xs[i - 3] = Float.parseFloat(a[i].substring(0, comma));
                    ys[i - 3] = Float.parseFloat(a[i].substring(comma + 1));
                }
                gesture(s, ms, xs, ys);
                return "";
            }
            case "key": { // key <chat> <keycode>
                Screen s = awake(a[1]);
                key(s.id, Integer.parseInt(a[2]));
                return "";
            }
            case "text": { // text <chat> <text>: typed as keys (what a keyboard can type; Buddy sets other text itself)
                Screen s = awake(a[1]);
                KeyEvent[] events = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(a[2].toCharArray());
                if (events == null) throw new IllegalArgumentException("can't be typed as keys");
                for (KeyEvent e : events) inject(e, s.id);
                return "";
            }
            case "aside": // aside <services> <app to open> <packages> <1: USB debugging off too> <left, closed, dark: ms>; alone: how it stands
                return a.length == 1 ? asideNow() : stepAside(a[1].split(","), a[2], a[3].split(","), "1".equals(a[4]),
                        Long.parseLong(a[5]), Long.parseLong(a[6]), Long.parseLong(a[7]));
            case "off": // off <services>: phone control is off, and those of Buddy's other apps go with it (Aside.othersOff)
                for (String x : a[1].split(",")) component(x);
                synchronized (ASIDE) {
                    if (!takeOut(java.util.Arrays.asList(a[1].split(",")))) throw new Refused("Android didn't take the list of accessibility services");
                }
                return "";
            case "back": // back <services>: the user is through with it: those services on again, whatever the helper knew
                back(a[1].isEmpty() ? new String[0] : a[1].split(","));
                return "";
            case "stay": // USB debugging on: with it, Android keeps its debugging service (this helper's parent) running
                // when Wireless debugging goes off, which it does whenever Wi-Fi drops. Without it the helper is
                // stopped right then (seen on a OnePlus 12: no more background mode until the next Start now).
                return String.valueOf(new ProcessBuilder("settings", "put", "global", "adb_enabled", "1")
                        .redirectErrorStream(true).start().waitFor());
            case "quit":
                synchronized (ASIDE) { // (nobody else would put Buddy back)
                    if (aside != null) putBack(aside, aside.out);
                }
                synchronized (screens) {
                    for (String k : new ArrayList<>(screens.keySet())) close(k);
                }
                new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        System.exit(0);
                    }
                }, 200);
                return "";
            default:
                throw new IllegalArgumentException("unknown command");
        }
    }

    /** Only a plain "package/class" goes to `am`: nothing that could read as another option. */
    private static void component(String c) {
        if (!c.matches("[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+")) throw new IllegalArgumentException("not a component");
    }

    private static void pkg(String p) {
        if (!p.matches("[A-Za-z0-9_.]+")) throw new IllegalArgumentException("not a package");
    }

    private static Screen screen(String chat) {
        Screen s;
        synchronized (screens) {
            s = screens.get(chat);
            if (s == null) throw new IllegalStateException("no display");
            s.used = SystemClock.uptimeMillis();
        }
        return s;
    }

    /**
     * The chat's display, for acting on it: awake (see wake), or the action fails saying why: touches on a sleeping
     * display are refused and its picture stands still. Looking at it (frame) and keeping it don't wake it.
     */
    private static Screen awake(String chat) {
        Screen s = screen(chat);
        s.active = SystemClock.uptimeMillis();
        String dark = wake(s);
        if (dark != null) throw new Refused(dark);
        return s;
    }

    /**
     * The chat's run is over: its display goes to sleep until the next one. An app left open and awake there counts
     * as on screen: a messenger showing a conversation marks what comes in as read and posts no notification for
     * it, so the user missed messages (and a notification rule its trigger). Asleep, the app is stopped as it is
     * when the phone's screen is off, and wakes where it was.
     */
    private static void rest(Screen s) throws Exception {
        powerCalls();
        if (interactive == null) return;
        if (!s.resting) s.still = shot(s); // asleep it draws nothing: the chat's small picture keeps this one
        s.resting = true;
        sleepIfAllRest(s);
    }

    /**
     * The helper's displays share one power group (seen on Android 16: two displays, one group, whatever the flags),
     * so sleep is for all of them or none. One chat resting while another works must not put the working one's
     * display to sleep: its touches were refused and its picture went black. So the group sleeps only when every
     * display rests; until then a resting display's app stays awake.
     */
    private static void sleepIfAllRest(Screen any) throws Exception {
        if (!alone(any)) return; // its sleep would be the phone's screen's too
        // Android 14 and the first 15: only the group would sleep, its app would stay resumed (DisplayPower.worksAsleep)
        if (wakeDisplay == null) return;
        synchronized (screens) {
            for (Screen x : screens.values()) if (!x.resting) return;
        }
        sleep(any);
    }

    /**
     * Asleep for real, not dozing (the flag): a dozing display keeps its app resumed, as if someone were looking at
     * it, and that is exactly what must end. Seen on Android 16: dozing left the activity RESUMED, this stops it.
     */
    private static void sleep(Screen s) throws Exception {
        boolean phoneOn = on(android.view.Display.DEFAULT_DISPLAY);
        sleepDisplay(s.id);
        // the phone's screen was on: it must still be. The power service has done it when the call returns, so one
        // look right away tells (no waiting: the user's own power button a moment later must not count). If it went
        // dark with this display, they share their power after all: it is lit again at once, and nothing is put to
        // sleep on this phone any more
        if (!phoneOn || on(android.view.Display.DEFAULT_DISPLAY)) return;
        sharedPower = true;
        wakeDisplay.invoke(power, SystemClock.uptimeMillis(), 2 /* an application asked */, "buddy:background",
                "com.android.shell", android.view.Display.DEFAULT_DISPLAY);
    }

    private static boolean on(int displayId) throws Exception {
        return Boolean.TRUE.equals(interactive.invoke(power, displayId));
    }

    private static void sleepDisplay(int displayId) throws Exception {
        power.getClass().getMethod("goToSleepWithDisplayId", int.class, long.class, int.class, int.class)
                .invoke(power, displayId, SystemClock.uptimeMillis(), 0 /* an application asked */, 1 /* no doze */);
    }

    /** A display nobody acted on or kept for this long rests by itself (Buddy keeps a working chat's every 2 minutes). */
    private static final long UNATTENDED_MS = 5 * 60_000;

    /** Something else woke a resting display (Android wakes displays for reasons of its own): back to sleep. */
    private static void keepResting() {
        List<Screen> all;
        synchronized (screens) {
            all = new ArrayList<>(screens.values());
        }
        for (Screen s : all) {
            try {
                if (s.resting && interactive != null && on(s.id)) sleepIfAllRest(s);
                // nobody said the run ended (Buddy was restarted or updated mid-run): no app stays awake for good
                else if (!s.resting && SystemClock.uptimeMillis() - s.active > UNATTENDED_MS) rest(s);
            } catch (Throwable ignored) {
            }
        }
    }

    private static volatile Object power;
    /** The power service's calls, looked up once: null where this Android doesn't have one. */
    private static volatile Method wakeDisplay, interactive;

    private static synchronized void powerCalls() throws Exception {
        if (power != null) return;
        Object p = service("power", "android.os.IPowerManager");
        interactive = method(p, "isDisplayInteractive", int.class);
        wakeDisplay = method(p, "wakeUpWithDisplayId", long.class, int.class, String.class, String.class, int.class);
        power = p;
    }

    /** Can this Android say whether a single display sleeps (14 and newer)? */
    private static boolean tellsSleep() {
        try {
            powerCalls();
            return interactive != null;
        } catch (Exception e) {
            return false;
        }
    }

    private static Method method(Object o, String name, Class<?>... takes) {
        try {
            return o.getClass().getMethod(name, takes);
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    /** May this display sleep and wake by itself? Not when the phone's own screen does the same with it. */
    private static boolean alone(Screen s) {
        return !sharedPower && DisplayPower.alone(s.group);
    }

    private static String kind(Screen s) {
        return sharedPower ? DisplayPower.SHARED : DisplayPower.kind(s.group, s.device);
    }

    /**
     * The chat's display, awake. It has a power state of its own, and Android puts it to sleep with the phone (the
     * power button, the screen's timeout): its apps then stop drawing and take no touches, while the phone's own
     * screen stays off, as it should. Waking it is for this display alone (from Android 15's second quarterly release;
     * before that there's no such call, and waking "the device" would light the phone's screen: not done, and not
     * needed, because its apps go on there, see DisplayPower.worksAsleep). Whether it sleeps is asked of the power
     * service: the display's own state goes on saying "on".
     *
     * Null: a step can be tried (it is awake, or its apps go on all the same, or this Android can't say). Else it sleeps
     * and stays so, and this is why, for the agent.
     */
    private static String wake(Screen s) {
        s.resting = false;
        s.still = null;
        boolean asleep = false;
        try {
            powerCalls();
            if (interactive == null || on(s.id) || DisplayPower.worksAsleep(s.group, wakeDisplay != null)) return null;
            asleep = true;
            if (!alone(s)) return !sharedPower && s.group < 0 ? DisplayPower.DARK_UNREAD + " (" + unread + ")" : DisplayPower.DARK;
            // Android itself holds a virtual device's displays back in lockdown (from Android 16's second quarterly
            // release), and wakes them after it
            if (s.device && lockdown()) return DisplayPower.ASLEEP + ", and " + LOCKDOWN + ": it isn't woken until the user"
                    + " unlocks the phone";
            boolean phoneOff = !on(android.view.Display.DEFAULT_DISPLAY);
            wakeDisplay.invoke(power, SystemClock.uptimeMillis(), 2 /* an application asked */, "buddy:background",
                    "com.android.shell", s.id);
            // the phone's screen was off: it must still be (one look right away, as in sleep). Lit with this display,
            // they share their power after all: it goes dark again, and no display is woken on this phone any more
            if (phoneOff && on(android.view.Display.DEFAULT_DISPLAY)) {
                sharedPower = true;
                sleepDisplay(android.view.Display.DEFAULT_DISPLAY);
                return DisplayPower.DARK;
            }
            if (!comesOn(s.id)) return DisplayPower.ASLEEP + ", and Android didn't wake it when asked";
            Thread.sleep(800); // its apps come back to life
        } catch (Throwable t) { // an Android whose calls differ: as it is
            if (asleep) return DisplayPower.ASLEEP + ", and waking it failed: " + cause(t);
        }
        return null;
    }

    /** Waits a moment for a display that was asked to wake. */
    private static boolean comesOn(int displayId) throws Exception {
        for (int i = 0; i < 40 && !on(displayId); i++) Thread.sleep(50);
        return on(displayId);
    }

    private static final String LOCKDOWN = "the user has put the phone in lockdown (or it doesn't say whether they have)";

    /** Has the user put the phone in lockdown? Then nothing here wakes; nor when the phone doesn't say. */
    private static boolean lockdown() {
        try {
            return DisplayPower.lockdown(ShellDevice.run("dumpsys trust"));
        } catch (Exception e) {
            return true;
        }
    }

    /**
     * The phone's own screen turned on, for a chat whose display sleeps and wakes with it and is dark: only there, and
     * only when Buddy asks for it (the user chose that, see Background.light). It is never unlocked by this. When the
     * screen has gone dark only moments ago the phone isn't locked yet, and waking it would call the lock off: then it
     * is locked first, and stays dark if that doesn't work.
     */
    private static synchronized void light(Screen s) throws Exception {
        powerCalls();
        if (interactive == null || on(s.id)) return;
        if (alone(s)) throw new Refused("the hidden screen has its own power");
        if (!on(android.view.Display.DEFAULT_DISPLAY)) {
            if (lockdown()) throw new Refused(LOCKDOWN);
            if (!lock()) throw new Refused("the phone didn't lock first");
            power.getClass().getMethod("wakeUp", long.class, int.class, String.class, String.class)
                    .invoke(power, SystemClock.uptimeMillis(), 2 /* an application asked */, "buddy:background", "com.android.shell");
        }
        if (!comesOn(s.id)) throw new Refused("the hidden screen stayed asleep with the phone's screen turned on");
        Thread.sleep(800); // its apps come back to life
    }

    /** The phone is locked, now if it wasn't yet. True too for one whose lock screen asks for nothing. */
    private static boolean lock() throws Exception {
        Object wm = service("window", "android.view.IWindowManager");
        Method locked = wm.getClass().getMethod("isKeyguardLocked");
        if (Boolean.TRUE.equals(locked.invoke(wm))) return true;
        wm.getClass().getMethod("lockNow", android.os.Bundle.class).invoke(wm, (Object) null);
        for (int i = 0; i < 40; i++) {
            Thread.sleep(50);
            if (Boolean.TRUE.equals(locked.invoke(wm))) return true;
        }
        return Boolean.FALSE.equals(wm.getClass().getMethod("isKeyguardSecure", int.class).invoke(wm, 0));
    }

    private static Screen open(String chat, int w, int h, int dpi) throws Exception {
        if (!chat.matches("[A-Za-z0-9_-]{1,64}")) throw new IllegalArgumentException("bad chat");
        if (dm == null) throw new IllegalStateException("this phone doesn't let the helper make a screen of its own (" + noDisplays + ")");
        synchronized (screens) {
            if (aside != null) throw new Refused(ASIDE_SAYS); // (since the look in serve)
            dropGone();
            Screen old = screens.get(chat);
            if (old != null) {
                old.used = SystemClock.uptimeMillis();
                old.active = old.used;
                wake(old);
                return old;
            }
            if (w < 200 || h < 200 || w > 4096 || h > 4096 || dpi < 80 || dpi > 800) throw new IllegalArgumentException("bad size");
            Screen s = make(chat, w, h, dpi);
            lastPower = kind(s) + (s.group < 0 ? " (" + unread + ")" : " (group " + s.group + ")")
                    + (s.noDevice == null ? "" : ", no virtual device: " + s.noDevice);
            System.err.println("BUDDY_SHELL display " + s.id + ": " + lastPower);
            screens.put(chat, s);
            return s;
        }
    }

    /**
     * A display for the chat. The ordinary one first, as on every phone. One that Android put in the phone's own power
     * group would go dark with the phone's screen, so there, before anything runs on it, it goes again and one of a
     * virtual device takes its place; if this phone refuses that, or it lands in the same group, it's the ordinary one
     * after all. In lockdown no virtual device is tried, since a refusal then would say nothing of the phone: this
     * display stays an ordinary one until it closes ("ping" says so), and the next one made is tried again. Only the
     * display that stays is ever named to Buddy.
     */
    private static Screen make(String chat, int w, int h, int dpi) throws Exception {
        Screen s = display(chat, w, h, dpi, false);
        if (!DisplayPower.tryDevice(s.group, Build.VERSION.SDK_INT, ShellDevice.refused())) {
            if (s.group == 0) s.noDevice = ShellDevice.refused();
            return s;
        }
        if (lockdown()) {
            s.noDevice = "not tried, " + LOCKDOWN;
            return s;
        }
        drop(s);
        Screen d = null;
        String why;
        try {
            d = display(chat, w, h, dpi, true);
            if (DisplayPower.alone(d.group)) return d;
            why = "its display landed in group " + d.group;
        } catch (Throwable t) {
            why = String.valueOf(cause(t));
        }
        if (d != null) drop(d);
        ShellDevice.refuse(why);
        dropDevice();
        s = display(chat, w, h, dpi, false);
        s.noDevice = ShellDevice.refused();
        return s;
    }

    private static Screen display(String chat, int w, int h, int dpi, boolean device) throws Exception {
        final Screen s = new Screen();
        s.w = w;
        s.h = h;
        s.device = device;
        s.reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
        s.reader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
            @Override
            public void onImageAvailable(ImageReader r) {
                try {
                    Image img = r.acquireLatestImage();
                    if (img == null) return;
                    synchronized (s) {
                        if (s.latest != null) s.latest.close();
                        s.latest = img;
                    }
                } catch (Exception ignored) {
                }
            }
        }, frames);
        // a display of its own that others' apps may run on: with its own focus (so the user's keyboard stays
        // theirs), never locked, and whatever is on it ends with it instead of landing on the real screen
        int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC | DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
                | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY | (1 << 6) /* supports touch */
                | (1 << 8) /* destroy content on removal */;
        if (Build.VERSION.SDK_INT >= 33) flags |= (1 << 10) /* trusted */ | (1 << 11) /* own display group */
                | (1 << 12) /* always unlocked */ | (1 << 13) /* no touch feedback */;
        // own focus, and it never takes the top focus from the phone's screen: when its app started or was touched,
        // the phone's own window lost focus and the keyboard wouldn't open in Buddy's chat until it was reopened
        if (Build.VERSION.SDK_INT >= 34) flags |= (1 << 14) /* own focus */ | (1 << 15) /* device display group */
                | (1 << 16) /* steal top focus disabled */;
        // (asking for a group of its own would take a device's display out of the device's group, back to the phone's)
        if (device) flags &= ~(1 << 11);
        try {
            String name = "buddy-" + chat;
            s.display = device ? ShellDevice.display(context, name, w, h, dpi, s.reader.getSurface(), flags)
                    : dm.createVirtualDisplay(name, w, h, dpi, s.reader.getSurface(), flags);
            if (s.display == null) throw new IllegalStateException("the system made no display");
            s.id = s.display.getDisplay().getDisplayId();
            s.group = powerGroup(s.display.getDisplay());
            hideKeyboard(s.id);
            return s;
        } catch (Throwable t) {
            drop(s);
            throw t;
        }
    }

    /** No on-screen keyboard for this display: by default it would pop up on the real screen, over what the user does. */
    private static void hideKeyboard(int displayId) {
        try {
            Object wm = service("window", "android.view.IWindowManager");
            wm.getClass().getMethod("setDisplayImePolicy", int.class, int.class).invoke(wm, displayId, 2 /* hide */);
        } catch (Throwable ignored) {
        }
    }

    private static void close(String chat) {
        Screen s;
        synchronized (screens) {
            s = screens.remove(chat);
        }
        if (s == null) return;
        drop(s);
        if (s.device) dropDevice();
    }

    /** The virtual device goes with the last display that belongs to it. */
    private static void dropDevice() {
        synchronized (screens) {
            for (Screen x : screens.values()) if (x.device) return;
            ShellDevice.close();
        }
    }

    /** Displays that Android took away with the virtual device (the user can forget it in Settings): closed here too. */
    private static void dropGone() {
        for (String k : new ArrayList<>(screens.keySet())) {
            Screen s = screens.get(k);
            if (s.device && !s.display.getDisplay().isValid()) close(k);
        }
    }

    private static void drop(Screen s) {
        try {
            if (s.display != null) s.display.release();
        } catch (Exception ignored) {
        }
        synchronized (s) {
            if (s.latest != null) s.latest.close();
            s.latest = null;
        }
        try {
            s.reader.close();
        } catch (Exception ignored) {
        }
    }

    private static void releaseIdle() {
        long now = SystemClock.uptimeMillis();
        List<String> idle = new ArrayList<>();
        synchronized (screens) {
            for (Map.Entry<String, Screen> e : screens.entrySet()) if (now - e.getValue().used > IDLE_MS) idle.add(e.getKey());
        }
        for (String k : idle) close(k);
    }

    /** What the chat's display shows now, as JPEG, at most maxWidth wide (0: as it is). Empty when nothing was drawn yet. */
    private static byte[] frame(String chat, int maxWidth, int quality) {
        Screen s = screen(chat);
        Bitmap still = s.still;
        Bitmap b = s.resting && still != null ? still : shot(s);
        if (b == null) return new byte[0];
        if (maxWidth > 0 && b.getWidth() > maxWidth)
            b = Bitmap.createScaledBitmap(b, maxWidth, Math.round(b.getHeight() * (maxWidth / (float) b.getWidth())), true);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, Math.max(10, Math.min(100, quality)), o);
        return o.toByteArray();
    }

    /** What the display shows now, or null before its first picture. */
    private static Bitmap shot(Screen s) {
        synchronized (s) {
            if (s.latest == null) return null;
            Image.Plane p = s.latest.getPlanes()[0];
            int rowW = p.getRowStride() / p.getPixelStride();
            Bitmap full = Bitmap.createBitmap(rowW, s.h, Bitmap.Config.ARGB_8888);
            p.getBuffer().rewind();
            full.copyPixelsFromBuffer(p.getBuffer());
            return rowW == s.w ? full : Bitmap.createBitmap(full, 0, 0, s.w, s.h);
        }
    }

    /**
     * An app or a link started on the chat's display. Some apps don't allow themselves on a virtual device's display:
     * Android says nothing of it in the command's answer and opens a notice there instead, or nothing. So the helper
     * looks at what is on the display, for two seconds at most, and says so rather than leave the agent a black
     * screen. pkg: the app that is to open, or "" (a link: whichever takes it).
     */
    private static String start(Screen s, String pkg, String... args) throws Exception {
        String before = s.device ? top(s.id) : null;
        if (DisplayPower.refusal(before)) { // (left from something an app tried earlier)
            leaveNotice(s);
            before = top(s.id);
        }
        String said = am(args);
        String top = before;
        for (int i = 0; s.device && top != null && i < 10; i++) {
            Thread.sleep(200);
            top = top(s.id);
            if (DisplayPower.refusal(top)) {
                leaveNotice(s);
                throw new Refused(REFUSED);
            }
            if (top != null && (pkg.isEmpty() ? !top.isEmpty() && !top.equals(before) : top.startsWith(pkg + "/"))) break;
        }
        if ("".equals(top)) throw new Refused(NOT_THERE);
        return said;
    }

    private static void leaveNotice(Screen s) throws Exception {
        try {
            key(s.id, KeyEvent.KEYCODE_BACK);
        } catch (Exception ignored) { // (it stays then: the next app opens over it)
        }
        Thread.sleep(300);
    }

    /** The activity in front on a display ("package/class"), "" when there is none, or null when it can't be read. */
    private static String top(int displayId) {
        try {
            android.app.ActivityManager.RunningTaskInfo t = front(displayId);
            return t == null || t.topActivity == null ? "" : t.topActivity.flattenToString();
        } catch (Throwable t) {
            return null;
        }
    }

    /** The task in front on a display, or null when there is none. */
    private static android.app.ActivityManager.RunningTaskInfo front(int displayId) throws Exception {
        Object tasks = service("activity_task", "android.app.IActivityTaskManager");
        List<?> l = (List<?>) tasks.getClass().getMethod("getTasks", int.class, boolean.class, boolean.class, int.class)
                .invoke(tasks, 1, false, false, displayId);
        return l.isEmpty() ? null : (android.app.ActivityManager.RunningTaskInfo) l.get(0);
    }

    /**
     * No window of the chat's display took a touch, though an app shows there (seen once, after the app had been on the
     * user's screen and came back; opening it again brought touch back). The task in front there is brought to its front
     * once more, by its number: nothing is started, and it stays on its display. t: what was in front there before the
     * touch was first tried. True: it still is, and the display shows exactly what it showed before, so the touch meets
     * what it was meant for. Else it isn't tried again: the agent looks first.
     */
    private static boolean toFront(Screen s, android.app.ActivityManager.RunningTaskInfo t) {
        try {
            if (t == null) return false;
            Bitmap before = shot(s);
            if (!same(t, front(s.id))) return false; // (another app came up, or the user took this one to their screen)
            Object tasks = service("activity_task", "android.app.IActivityTaskManager");
            tasks.getClass().getMethod("moveTaskToFront", Class.forName("android.app.IApplicationThread"), String.class, int.class,
                    int.class, android.os.Bundle.class).invoke(tasks, null, "com.android.shell", t.taskId,
                    android.app.ActivityManager.MOVE_TASK_NO_USER_ACTION, null);
            Thread.sleep(600);
            Bitmap after = shot(s);
            return same(t, front(s.id)) && before != null && after != null && before.sameAs(after);
        } catch (Throwable x) {
            System.err.println("BUDDY_SHELL not brought to the front: " + cause(x));
            return false;
        }
    }

    /** The same task on the same screen of its app? (A picture alone doesn't tell: an app may forbid them, all black.) */
    private static boolean same(android.app.ActivityManager.RunningTaskInfo a, android.app.ActivityManager.RunningTaskInfo b) {
        return b != null && a.taskId == b.taskId && a.topActivity != null && a.topActivity.equals(b.topActivity);
    }

    private static String am(String... args) throws Exception {
        String[] cmd = new String[args.length + 2];
        cmd[0] = "cmd";
        cmd[1] = "activity";
        System.arraycopy(args, 0, cmd, 2, args.length);
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        StringBuilder b = new StringBuilder();
        BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
        for (String l; (l = r.readLine()) != null; ) b.append(b.length() == 0 ? "" : " | ").append(l.trim());
        p.waitFor();
        String out = b.toString();
        if (out.contains("Error") || out.contains("Exception")) throw new IllegalStateException(out);
        return out;
    }

    /**
     * A command line, run by sh as the shell user, for at most that many seconds: its exit code (-1: it ran out of
     * time and was stopped), a line break, and what it printed (errors too), the last 200,000 bytes of it.
     */
    static byte[] exec(int seconds, String command) throws Exception {
        return exec(seconds, new ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start());
    }

    /** The same for a command line that Buddy sent: known while it runs, so that it can be ended (endCommands). */
    private static byte[] command(int seconds, String command) throws Exception {
        ProcessBuilder sh = new ProcessBuilder("sh", "-c", command).redirectErrorStream(true);
        sh.environment().put(COMMAND, "1");
        final Process p;
        synchronized (commands) {
            if (aside != null) throw new Refused(ASIDE_SAYS); // (since the look in serve)
            p = sh.start();
            commands.add(p);
        }
        try {
            return exec(seconds, p);
        } finally {
            synchronized (commands) {
                commands.remove(p);
            }
        }
    }

    private static byte[] exec(int seconds, final Process p) throws Exception {
        p.getOutputStream().close();
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final boolean[] cut = new boolean[1];
        Thread reader = new Thread(new Runnable() {
            @Override
            public void run() {
                try (InputStream in = p.getInputStream()) {
                    byte[] buf = new byte[8192];
                    for (int n; (n = in.read(buf)) > 0; ) {
                        synchronized (out) {
                            out.write(buf, 0, n);
                            if (out.size() > 400_000) { // keep the end: that's where a build or a log says how it went
                                byte[] all = out.toByteArray();
                                out.reset();
                                out.write(all, all.length - 200_000, 200_000);
                                cut[0] = true;
                            }
                        }
                    }
                } catch (Exception ignored) {
                }
            }
        });
        reader.start();
        boolean done = p.waitFor(Math.max(1, Math.min(seconds, 600)), java.util.concurrent.TimeUnit.SECONDS);
        if (!done) p.destroyForcibly();
        reader.join(2000);
        byte[] text;
        synchronized (out) {
            text = out.toByteArray();
        }
        boolean less = cut[0] || text.length > 200_000;
        if (text.length > 200_000) text = java.util.Arrays.copyOfRange(text, text.length - 200_000, text.length);
        // never quietly: whoever reads the output knows its start is missing
        byte[] head = ((done ? p.exitValue() : -1) + "\n" + (less ? "(Only the last 200,000 bytes of the output follow; "
                + "the start was dropped. Send long output to a file to keep all of it.)\n" : "")).getBytes(StandardCharsets.UTF_8);
        byte[] all = new byte[head.length + text.length];
        System.arraycopy(head, 0, all, 0, head.length);
        System.arraycopy(text, 0, all, head.length, text.length);
        return all;
    }

    // ------------------------------------------------------------------ Buddy steps aside for an app (see Aside)

    /** One such app of the user's: from the moment the helper refuses everything else until all is as it was. */
    private static final class Stepped {
        /** The services of Buddy's apps to take out of Android's list, and those that were in it: they come back. */
        final String[] services;
        final List<String> out = new ArrayList<>();
        /** The app's own screen to open, and all the apps Buddy steps aside for. */
        final String app;
        final AsideWatch.Apps apps;
        /** When the services had left the list, and when the app was opened again (elapsedRealtime; 0: not yet). */
        volatile long left, opened;
        /** Switched for this: USB debugging off, and Wireless debugging on, which keeps this helper alive meanwhile. */
        boolean usbOff, wirelessOn;

        Stepped(String[] services, String app, String[] pkgs) {
            this.services = services;
            this.app = app;
            apps = new AsideWatch.Apps(app.substring(0, app.indexOf('/')), new java.util.HashSet<>(java.util.Arrays.asList(pkgs)));
        }
    }

    /** What every other command is told meanwhile. */
    private static final String ASIDE_SAYS = "Buddy has switched itself off for an app the user has open";
    /** Held while Android's settings are changed for it, so that taking out and putting back never cross. */
    private static final Object ASIDE = new Object();
    private static volatile Stepped aside;

    /**
     * Command lines under way, and the mark that they and all they start carry in their environment: the same from every
     * helper, as a command that went on by itself outlives the one that began it.
     */
    private static final java.util.Set<Process> commands = new java.util.HashSet<>();
    private static final String COMMAND = "BUDDY_COMMAND";

    /** Android's list of accessibility services that are on, and the two switches of its debugging. */
    private static final String SERVICES = "enabled_accessibility_services", USB = "adb_enabled", WIRELESS = "adb_wifi_enabled";

    /**
     * From here on nothing of Buddy's is on the phone: its hidden screens close, the commands it runs end, and what is asked
     * of the helper is refused. The answer goes out first; a thread of its own does the rest. "on", or "blind": this phone
     * doesn't say which apps are open, so only a dark screen ends it.
     */
    private static String stepAside(String[] services, String app, String[] pkgs, final boolean debugging, final long leftMs,
                                    final long closedMs, final long darkMs) throws Exception {
        for (String s : services) component(s);
        component(app);
        for (String p : pkgs) pkg(p);
        final Stepped s = new Stepped(services, app, pkgs);
        synchronized (ASIDE) {
            if (aside != null) putBack(aside, aside.out); // (one Buddy forgot: this one begins as if it hadn't been)
            aside = s;
        }
        synchronized (screens) {
            for (String k : new ArrayList<>(screens.keySet())) close(k);
        }
        endCommands();
        String answer = look(s) == null ? "blind" : "on";
        new Thread(new Runnable() {
            @Override
            public void run() {
                visit(s, debugging, leftMs, closedMs, darkMs);
            }
        }, "aside").start();
        return answer;
    }

    /** "none", or "on" ("blind"), the app last in sight, and when the list was left and the app opened (see Stepped). */
    private static String asideNow() {
        Stepped s = aside;
        return s == null ? "none" : (look(s) == null ? "blind " : "on ") + s.apps.last + " " + s.left + " " + s.opened;
    }

    private static void visit(Stepped s, boolean debugging, long leftMs, long closedMs, long darkMs) {
        try {
            synchronized (ASIDE) {
                if (aside != s) return;
                if (debugging) try {
                    debuggingOff(s);
                } catch (Exception e) { // (the services go all the same)
                    System.err.println("BUDDY_SHELL aside: " + cause(e));
                    debuggingOn(s);
                }
                leave(s);
            }
            // (this phone didn't take the list from here: Buddy takes itself out a few seconds later, see Aside)
            for (int i = 0; s.left == 0 && aside == s && i < 12; i++) {
                Thread.sleep(500);
                if (!AsideRules.has(services(), s.services[0])) s.left = SystemClock.elapsedRealtime();
            }
            Thread.sleep(300); // Android unbinds the services, and their windows go
            // anew (-S ends it first): it may have looked already, and an app that goes on keeps what it found
            if (aside == s) am("start", "-S", "--user", user, "--display", "0", "-n", s.app, "-a", "android.intent.action.MAIN",
                    "-c", "android.intent.category.LAUNCHER");
            s.opened = SystemClock.elapsedRealtime();
        } catch (Throwable t) { // (the app didn't open: Buddy comes back in a few seconds)
            System.err.println("BUDDY_SHELL aside: " + cause(t));
        }
        AsideWatch watch = new AsideWatch(SystemClock.elapsedRealtime(), leftMs, closedMs, darkMs);
        while (aside == s) {
            try {
                Thread.sleep(AsideWatch.LOOK_MS);
                synchronized (ASIDE) {
                    if (aside != s) return;
                    // (Wireless debugging went off: with both off Android ends its debugging, and this helper with it)
                    if (s.usbOff && !"1".equals(setting("global", WIRELESS))) debuggingOn(s);
                    if (watch.over(SystemClock.elapsedRealtime(), look(s), screenOn())) putBack(s, s.out);
                }
            } catch (Throwable t) {
                System.err.println("BUDDY_SHELL aside: " + cause(t));
            }
        }
    }

    /**
     * Takes the services out of Android's list, which switches them off; the user's others stay in it as they are. When that
     * was is noted only once they are really gone.
     */
    private static void leave(Stepped s) throws Exception {
        List<String> gone = java.util.Arrays.asList(s.services);
        s.out.addAll(AsideRules.taken(services(), gone));
        if (takeOut(gone)) s.left = SystemClock.elapsedRealtime();
    }

    /** Those services out of Android's list, the others as they are. False: this phone doesn't take the list from here. */
    private static boolean takeOut(List<String> gone) throws Exception {
        String list = services();
        for (int i = 0; i < 3; i++) {
            String rest = AsideRules.without(list, gone);
            // (nothing left, and the empty text wasn't taken)
            if (i > 0 && rest.isEmpty()) out("settings", "delete", "--user", user, "secure", SERVICES);
            else put("secure", SERVICES, rest);
            list = services();
            boolean still = false;
            for (String x : gone) still |= AsideRules.has(list, x);
            if (!still) return true;
            Thread.sleep(200);
        }
        return false;
    }

    /**
     * All as it was: the services at the end of the list as it is by now, and only then debugging. With a USB cable in,
     * switching that on may restart it (as plugging one in does on a OnePlus 12, see DebugLock), and this helper ends with
     * it: nobody would put Buddy back. Holding ASIDE.
     */
    private static void putBack(Stepped s, List<String> services) {
        try {
            try {
                switchOn(services);
            } finally {
                debuggingOn(s);
            }
        } catch (Throwable t) { // (Buddy finds itself still off, and asks again: see Aside)
            System.err.println("BUDDY_SHELL aside: " + cause(t));
        }
        aside = null;
    }

    private static void back(String[] services) throws Exception {
        for (String x : services) component(x);
        synchronized (ASIDE) {
            if (aside != null) putBack(aside, java.util.Arrays.asList(services));
            switchOn(java.util.Arrays.asList(services)); // (once more, where it must be known whether it worked)
        }
    }

    private static void switchOn(List<String> services) throws Exception {
        for (int i = 0; ; i++) {
            String list = services(), want = AsideRules.with(list, services);
            if (want.equals(AsideRules.with(list, new ArrayList<String>()))) return; // (they are all in it)
            if (i == 3) throw new Refused("Android didn't take the list of accessibility services");
            put("secure", SERVICES, want);
            put("secure", "accessibility_enabled", "1");
        }
    }

    /**
     * USB debugging off as well, for an app that refuses because of it. Android ends its debugging, and this helper, when
     * USB and Wireless debugging are both off, so the latter must be on first, and still be on a moment later: on a Wi-Fi
     * the user hasn't allowed it goes off again at once. Before Android 17 it goes off with the Wi-Fi: not done there.
     */
    private static void debuggingOff(Stepped s) throws Exception {
        if (Build.VERSION.SDK_INT < AsideRules.WIRELESS_STAYS_SDK || !"1".equals(setting("global", USB))) return;
        if (!"1".equals(setting("global", WIRELESS))) {
            s.wirelessOn = true;
            put("global", WIRELESS, "1");
            Thread.sleep(2000);
            s.wirelessOn = "1".equals(setting("global", WIRELESS));
            if (!s.wirelessOn) return;
        }
        s.usbOff = true;
        put("global", USB, "0");
        Thread.sleep(300);
        if (!"running".equals(out("getprop", "init.svc.adbd"))) debuggingOn(s);
    }

    /** USB debugging first, and Wireless debugging as it was only once that is surely on. */
    private static void debuggingOn(Stepped s) throws Exception {
        for (int i = 0; s.usbOff && i < 3; i++) {
            put("global", USB, "1");
            s.usbOff = !"1".equals(setting("global", USB));
        }
        if (!s.wirelessOn || s.usbOff) return;
        put("global", WIRELESS, "0");
        s.wirelessOn = false;
    }

    /** Where the apps are on the phone's own screen, or null when this phone doesn't say. */
    private static AsideWatch.Look look(Stepped s) {
        try {
            List<java.util.Set<String>> tasks = new ArrayList<>();
            List<Boolean> inSight = new ArrayList<>();
            for (Object o : openTasks()) {
                android.app.ActivityManager.RunningTaskInfo t = (android.app.ActivityManager.RunningTaskInfo) o;
                // (before Android 12L no task says whether it is in sight: the one in front is)
                inSight.add(Build.VERSION.SDK_INT >= 32 ? t.isVisible() : tasks.isEmpty());
                java.util.Set<String> pkgs = new java.util.HashSet<>();
                for (android.content.ComponentName c : new android.content.ComponentName[]{t.topActivity, t.baseActivity,
                        t.baseIntent == null ? null : t.baseIntent.getComponent()}) {
                    if (c != null) pkgs.add(c.getPackageName());
                }
                tasks.add(pkgs);
            }
            return s.apps.look(tasks, inSight);
        } catch (Throwable t) { // an Android whose call differs
            return null;
        }
    }

    /** The latest tasks, the one in front first. The call takes the first one, three or all of these, by the Android version. */
    private static List<?> openTasks() throws Exception {
        Object tasks = service("activity_task", "android.app.IActivityTaskManager");
        for (Method m : tasks.getClass().getMethods()) {
            if ("getTasks".equals(m.getName())) return (List<?>) m.invoke(tasks, java.util.Arrays.copyOf(
                    new Object[]{20, false, false, android.view.Display.DEFAULT_DISPLAY}, m.getParameterTypes().length));
        }
        throw new NoSuchMethodException("getTasks");
    }

    private static boolean screenOn() throws Exception {
        powerCalls();
        return Boolean.TRUE.equals(power.getClass().getMethod("isInteractive").invoke(power));
    }

    /**
     * Ends the command lines under way with all they started, also what went on by itself since an earlier helper: none looks
     * at the screen now. This helper may carry the mark too, when an earlier one's command line started it.
     */
    private static void endCommands() {
        synchronized (commands) {
            for (Process p : commands) p.destroyForcibly();
        }
        String mark = COMMAND + "=1", me = String.valueOf(android.os.Process.myPid());
        for (int round = 0; round < 2; round++) { // (twice: one may have started another just then)
            String[] all = new java.io.File("/proc").list();
            for (String pid : all == null ? new String[0] : all) {
                if (!pid.matches("[0-9]+") || pid.equals(me)) continue;
                try {
                    String env = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("/proc/" + pid + "/environ")),
                            StandardCharsets.UTF_8);
                    if (java.util.Arrays.asList(env.split("\0")).contains(mark)) android.os.Process.killProcess(Integer.parseInt(pid));
                } catch (Exception ignored) { // (over by now, or not the shell user's)
                }
            }
        }
    }

    /** Android's list of accessibility services, or an exception: what isn't one is never written back in its place. */
    private static String services() throws Exception {
        String list = setting("secure", SERVICES);
        if (!AsideRules.list(list)) throw new IllegalStateException("not a list: " + list);
        return list;
    }

    private static String setting(String table, String name) throws Exception {
        return "secure".equals(table) ? out("settings", "get", "--user", user, table, name) : out("settings", "get", table, name);
    }

    private static void put(String table, String name, String value) throws Exception {
        if ("secure".equals(table)) out("settings", "put", "--user", user, table, name, value);
        else out("settings", "put", table, name, value);
    }

    /** What one of Android's own commands prints. */
    private static String out(String... command) throws Exception {
        Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
        p.getOutputStream().close();
        StringBuilder b = new StringBuilder();
        for (String l; (l = line(p.getInputStream())) != null; ) b.append(b.length() == 0 ? "" : "\n").append(l);
        p.waitFor();
        return b.toString().trim();
    }

    // ------------------------------------------------------------------ input, sent to one display

    private static void inject(InputEvent e, int displayId) throws Exception {
        if (inject == null) {
            Class<?> c;
            try {
                c = Class.forName("android.hardware.input.InputManagerGlobal"); // Android 14+
            } catch (ClassNotFoundException x) {
                c = Class.forName("android.hardware.input.InputManager");
            }
            Method get = c.getDeclaredMethod("getInstance");
            get.setAccessible(true);
            inputManager = get.invoke(null);
            inject = inputManager.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
            setDisplayId = InputEvent.class.getMethod("setDisplayId", int.class);
        }
        setDisplayId.invoke(e, displayId);
        // Wait for the event to be handed to the window, not for the app to finish with it: a busy app (a shop's
        // result list) took too long for that, the touch counted as failed and its finger was left down.
        Object ok = inject.invoke(inputManager, e, 1 /* wait for the result */);
        if (Boolean.FALSE.equals(ok)) throw new IllegalStateException("the display didn't take the touch");
    }

    /** Lifts a finger that may still be down on the display (no waiting, no complaint): the next touch starts clean. */
    private static void cancelTouch(int displayId, long down, float x, float y) {
        try {
            MotionEvent e = touch(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, x, y);
            setDisplayId.invoke(e, displayId);
            inject.invoke(inputManager, e, 0 /* don't wait */);
        } catch (Throwable ignored) {
        }
    }

    private static void key(int displayId, int code) throws Exception {
        long now = SystemClock.uptimeMillis();
        inject(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0,
                InputDevice.SOURCE_KEYBOARD), displayId);
        inject(new KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0,
                InputDevice.SOURCE_KEYBOARD), displayId);
    }

    private static MotionEvent touch(long down, long at, int action, float x, float y) {
        MotionEvent.PointerProperties[] pp = {new MotionEvent.PointerProperties()};
        pp[0].id = 0;
        pp[0].toolType = MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords[] pc = {new MotionEvent.PointerCoords()};
        pc[0].x = x;
        pc[0].y = y;
        pc[0].pressure = action == MotionEvent.ACTION_UP ? 0f : 1f;
        pc[0].size = 1f;
        return MotionEvent.obtain(down, at, action, 1, pp, pc, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
    }

    /**
     * The finger goes down: when it did. Refused, it is tried once more for a finger left down by an earlier touch that
     * broke off, and once after toFront. Only the finger's coming down is ever tried again, never a touch that has begun;
     * and the last time only after refusals that came at once: no window took it. One that took its time ran out of it
     * instead (a window that doesn't answer), and may still arrive.
     */
    private static long down(Screen s, float x, float y) throws Exception {
        android.app.ActivityManager.RunningTaskInfo at = null;
        try {
            at = front(s.id);
        } catch (Exception ignored) { // (an Android whose call differs: no toFront there)
        }
        long from = SystemClock.uptimeMillis();
        for (int i = 0; ; i++) {
            long down = SystemClock.uptimeMillis();
            try {
                inject(touch(down, down, MotionEvent.ACTION_DOWN, x, y), s.id);
                return down;
            } catch (Exception e) {
                cancelTouch(s.id, down, x, y);
                if (i == 0) Thread.sleep(60);
                else if (i > 1 || SystemClock.uptimeMillis() - from > 1000 || !toFront(s, at)) throw e;
            }
        }
    }

    /** One finger down at the first point, along the others in ms, and up: a tap, a long press (one point, long) or a swipe. */
    private static void gesture(Screen s, long ms, float[] xs, float[] ys) throws Exception {
        int displayId = s.id;
        ms = Math.max(1, Math.min(ms, 60_000));
        long down = down(s, xs[0], ys[0]);
        boolean lifted = false;
        try {
            int steps = xs.length == 1 ? 0 : (int) Math.max(xs.length - 1, ms / 12);
            for (int i = 1; i <= steps; i++) {
                float at = i * (xs.length - 1) / (float) steps; // where along the points
                int k = Math.min((int) at, xs.length - 2);
                float f = at - k;
                long when = down + ms * i / steps;
                long wait = when - SystemClock.uptimeMillis();
                if (wait > 0) Thread.sleep(wait);
                inject(touch(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, xs[k] + (xs[k + 1] - xs[k]) * f,
                        ys[k] + (ys[k + 1] - ys[k]) * f), displayId);
            }
            long wait = down + ms - SystemClock.uptimeMillis();
            if (wait > 0) Thread.sleep(wait);
            inject(touch(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, xs[xs.length - 1], ys[ys.length - 1]), displayId);
            lifted = true;
        } finally {
            // never leave the finger down: every later touch on this display would be refused
            if (!lifted) cancelTouch(displayId, down, xs[xs.length - 1], ys[ys.length - 1]);
        }
    }
}
