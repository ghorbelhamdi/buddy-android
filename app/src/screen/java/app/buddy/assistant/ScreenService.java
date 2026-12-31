package app.buddy.assistant;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.KeyguardManager;
import android.app.Notification;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * The accessibility service as every app with a screen layer has it: the windows, gestures and pictures of the screen,
 * the screen tools, the control chip, the outlines, the screen held on, and the pause when the user takes the phone. As
 * a RunControl.Listener it shows pause and Stop on the screen.
 *
 * It knows nothing of what the app shows over other apps or of its chats: it asks ScreenHost, and tells the app's own
 * service, which extends it, through the hooks below. A hook nobody overrides does nothing, or gives the answer of an
 * app without chats and without windows of its own over other apps.
 */
abstract class ScreenService extends AccessibilityService implements ScreenLayer, RunControl.Listener {
    /** The connected service. */
    private static volatile ScreenService instance;

    final Handler main = new Handler(Looper.getMainLooper());
    private final KeepAwake keepAwake = new KeepAwake(this);
    // these are there from the service's first connection on
    private ControlIndicator control;
    private AutoPause autoPause;
    private Marks marks;
    private ScreenTools screenTools;

    /** The service while it is connected, else null (any thread). */
    static ScreenService get() {
        return instance;
    }

    Handler mainHandler() {
        return main;
    }

    // ------------------------------------------------------------------ hooks for the app's service (main thread)

    /** The service is connected and offers its tools: the app takes it as its layer, and shows its own windows. */
    void connected() {
    }

    /** It offers no tools any more; can come twice for one connection. */
    void disconnected() {
    }

    /** The lock screen is there, or it isn't: how it is now, also when that is nothing new. */
    void onLock(boolean locked) {
    }

    /** The phone can be used again. byUser: they unlocked it; false: it came on without a lock screen. */
    void onUnlocked(boolean byUser) {
    }

    /** The phone's screen went dark; can come twice. */
    void onScreenOff() {
    }

    /** Windows came, went or changed, on any screen. */
    void onWindowsChanged() {
    }

    /** Where the keyboard is on the phone's own screen; 0 and 0 without one. */
    void onKeyboard(int top, int bottom) {
    }

    /** Another app than before is in front on the phone's own screen (never this one). */
    void onAppInFront(String pkg) {
    }

    /** The control chip came or went (see controlActive). */
    void onControlChanged() {
    }

    /** The control chip's notice is about to show: an app that isn't Buddy itself says there who uses the phone. */
    void onChipNotice(Notification.Builder b) {
    }

    /** Buddy MCP: does the notice that shows name another caller than the one that uses the phone now? */
    boolean chipOutdated() {
        return false;
    }

    /** Buddy MCP: the outlines stay as they are for now, out of sight. */
    boolean marksWait() {
        return false;
    }

    /** Buddy MCP: what an outline is around can't be looked up just now, but may be in a moment. */
    boolean mayComeBack(AccessibilityNodeInfo n) {
        return false;
    }

    /** A pause began, or it ended (however it did). */
    void onPauseChanged(boolean on) {
    }

    /** The user is in this app's own panel over the app in front: a touch now is no sign of them taking the phone. */
    boolean touchInOwnPanel() {
        return false;
    }

    /** The agent waits for the user to do something on the screen, so a touch is them doing it. */
    boolean touchExpected() {
        return false;
    }

    /** They touched the screen while the agent waits for them: what it read there may be old now. */
    void onExpectedTouch() {
    }

    /** An agent that works for the user right now is on the phone's own screen, where their touches are in its way. */
    boolean agentOnScreen() {
        return true;
    }

    /**
     * The app's own windows let a gesture through, and stay out of a picture, while on. True when they take a moment
     * longer than one frame to be out of sight.
     */
    boolean passThrough(boolean on) {
        return false;
    }

    /** The service goes for good: takes the app's own windows off the screen. */
    void removeWindows() {
    }

    // ------------------------------------------------------------------ connected and gone

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        autoPause = new AutoPause(this);
        marks = new Marks(this);
        screenTools = new ScreenTools(ScreenHost.get(), this);
        control = new ControlIndicator(this);
        // pause (the user's own, or by itself when they take the phone: see AutoPause) and Stop live in RunControl,
        // which the background browser's pause shares; this shows them on the screen
        RunControl.addListener(this);
        instance = this;
        // the lock screen: the app's windows aren't for everyone who picks up the phone
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(lockReceiver, f);
        // The same from the screen itself. A background chat's display has a power state of its own, and while one is
        // up Android may not announce that the real screen went off: the windows would then stay on the lock screen.
        getSystemService(DisplayManager.class).registerDisplayListener(screenListener, main);
        connected();
    }

    /** Stops offering the tools; Android may still take a moment to unbind the service (main thread). */
    final void letGo() {
        if (instance == this) instance = null;
        disconnected();
    }

    /** Switched off in Android's settings. A force stop, an update or a crash ends the process without coming here. */
    @Override
    public boolean onUnbind(Intent intent) {
        if (instance == this) letGo();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        try {
            unregisterReceiver(lockReceiver);
            getSystemService(DisplayManager.class).unregisterDisplayListener(screenListener);
        } catch (Exception ignored) { // (never connected)
        }
        if (marks != null) {
            letGo();
            RunControl.endPause(); // a pause goes with the service, as it always did
        }
        RunControl.removeListener(this);
        main.removeCallbacksAndMessages(null);
        if (marks != null) {
            autoPause.stop();
            keepAwake.remove();
            marks.clear();
            removeWindows();
            control.end();
        }
        super.onDestroy();
    }

    @Override
    public void onInterrupt() {
    }

    // ------------------------------------------------------------------ the lock screen

    private final BroadcastReceiver lockReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            keepAwake.update(); // locked: the screen may sleep; unlocked: a long task keeps it on again
            if (Intent.ACTION_USER_PRESENT.equals(i.getAction())) onUnlocked(true);
            else if (Intent.ACTION_SCREEN_OFF.equals(i.getAction())) onScreenOff();
            else if (keyguardLocked()) onLock(true);
            else onUnlocked(false); // (a phone without a lock screen: on is unlocked)
        }
    };

    private boolean screenWasOn = true;
    private long lockCheckedAt;

    private final DisplayManager.DisplayListener screenListener = new DisplayManager.DisplayListener() {
        @Override
        public void onDisplayAdded(int id) {
        }

        @Override
        public void onDisplayRemoved(int id) {
        }

        @Override
        public void onDisplayChanged(int id) {
            if (id != Display.DEFAULT_DISPLAY) return;
            boolean on = screenOn();
            if (on == screenWasOn) return;
            screenWasOn = on;
            keepAwake.update();
            if (on) onLock(keyguardLocked());
            else onScreenOff();
        }
    };

    /** The lock screen came or went (seen in the windows changing): the app follows, whoever did or didn't say so. */
    private void recheckLock() {
        long now = SystemClock.uptimeMillis();
        if (now - lockCheckedAt < 400) return;
        lockCheckedAt = now;
        onLock(!screenOn() || keyguardLocked());
    }

    final boolean keyguardLocked() {
        return getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    /** Is the phone's own screen on (not off, and not the always-on display)? */
    private boolean screenOn() {
        Display d = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        return d == null || d.getState() == Display.STATE_ON;
    }

    // ------------------------------------------------------------------ windows, taps and toasts

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (marks == null) return; // not connected yet
        int type = event.getEventType();
        if (type == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) { // only toasts; notifications aren't read here
            noteToast(event);
            return;
        }
        if (type == AccessibilityEvent.TYPE_VIEW_CLICKED) { // only while a mark waits for a tap (listenForClicks)
            marks.onClicked(event.getSource(), event.getEventTime());
            return;
        }
        if (type != AccessibilityEvent.TYPE_WINDOWS_CHANGED && type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && event.getPackageName() != null) {
            windowPkgs.put(event.getWindowId(), event.getPackageName().toString());
        }
        onWindowsChanged();
        recheckLock();
        int top = 0, bottom = 0;
        AccessibilityWindowInfo app = null;
        for (AccessibilityWindowInfo w : getWindows()) {
            if (w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                Rect r = new Rect();
                w.getBoundsInScreen(r);
                if (!r.isEmpty()) {
                    top = r.top;
                    bottom = r.bottom;
                }
            } else if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION
                    && (app == null || w.getLayer() > app.getLayer())) {
                app = w;
            }
        }
        if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) onKeyboard(top, bottom);
        // Decided by the app actually in front changing: the home screen also reports changes while it's already there
        // (e.g. the keyboard opening or closing over it).
        AccessibilityNodeInfo root = app == null ? null : app.getRoot();
        CharSequence pkg = root == null ? null : root.getPackageName();
        // This app's own windows don't count (the text cursor's handle over the bubble is one)
        if (pkg == null || ownApp(pkg)) return;
        String front = pkg.toString();
        if (!front.equals(frontApp)) {
            onAppInFront(front);
            // what they pointed at was in the app that's gone
            marks.clear("LEFT: the user switched to another app before doing it.");
        }
        frontApp = front;
    }

    /** This app's, and in Buddy MCP any of Buddy's apps': a look at Buddy Code isn't the user leaving, or taking the phone. */
    private boolean ownApp(CharSequence pkg) {
        return getPackageName().contentEquals(String.valueOf(pkg)) || Edition.MCP && Ids.ours(pkg);
    }

    /** The app in front (the home screen and Recents count as apps). */
    private String frontApp;

    /** The app in front last on the phone's own screen, also while the notification shade is open over it; or null. */
    final String lastApp() {
        return frontApp;
    }

    /** The apps with a window on that display now, this one's too: more than one in a split screen. */
    @Override
    public Set<String> appsOn(int display) {
        Set<String> l = new HashSet<>();
        List<AccessibilityWindowInfo> ws = display == Display.DEFAULT_DISPLAY ? getWindows() : getWindowsOnAllDisplays().get(display);
        if (ws != null) for (AccessibilityWindowInfo w : ws) {
            String pkg = w.isInPictureInPictureMode() ? null : appOf(w);
            if (pkg != null) l.add(pkg);
        }
        return l;
    }

    /** The app an app window belongs to, also while nothing in it can be read; null: none, or not known. */
    final String appOf(AccessibilityWindowInfo w) {
        if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) return null;
        AccessibilityNodeInfo root = w.getRoot();
        return root == null || root.getPackageName() == null ? windowPkg(w.getId()) : root.getPackageName().toString();
    }

    private String toast;
    private long toastAt;

    private synchronized void noteToast(AccessibilityEvent event) {
        if (!String.valueOf(event.getClassName()).contains("Toast") || getPackageName().contentEquals(String.valueOf(event.getPackageName()))) return;
        StringBuilder b = new StringBuilder();
        for (CharSequence c : event.getText()) if (c != null) b.append(b.length() > 0 ? " " : "").append(c);
        if (b.toString().trim().isEmpty()) return;
        toast = b.toString().trim();
        toastAt = SystemClock.elapsedRealtime();
    }

    /** The toast waiting to be told to the agent, if any (any thread). */
    synchronized String peekToast() {
        return toast;
    }

    /**
     * The last toast if it's at most maxAgeMs old (toasts are told once, and last only seconds); forgets it either way
     * (any thread).
     */
    synchronized String takeToast(long maxAgeMs) {
        String t = toast != null && SystemClock.elapsedRealtime() - toastAt <= maxAgeMs ? toast : null;
        toast = null;
        return t;
    }

    /**
     * Hear about taps on the screen (main thread): only while a mark waits for the user to tap it, so the rest of the
     * time Buddy gets no such events.
     */
    void listenForClicks(boolean on) {
        AccessibilityServiceInfo info = getServiceInfo();
        if (info == null) return;
        int types = on ? info.eventTypes | AccessibilityEvent.TYPE_VIEW_CLICKED
                : info.eventTypes & ~AccessibilityEvent.TYPE_VIEW_CLICKED;
        if (types == info.eventTypes) return;
        info.eventTypes = types;
        setServiceInfo(info);
    }

    // ------------------------------------------------------------------ the app in front and pictures (any thread)

    /** The name of the app on the phone's own screen (for approval cards), or null. */
    String foregroundAppName() {
        String pkg = foregroundPkg();
        if (pkg == null) return null;
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Exception e) {
            return pkg;
        }
    }

    /** The package of the app on screen, or null. */
    @Override
    public String foregroundPkg() {
        try {
            for (AccessibilityWindowInfo w : getWindows()) {
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION || !w.isActive()) continue;
                AccessibilityNodeInfo r = w.getRoot();
                if (r == null || r.getPackageName() == null) continue;
                return r.getPackageName().toString();
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /**
     * The same, but while something that is no app has the screen (the bubble's panel): the app under it. Null under the
     * open notification shade: Android doesn't list a window that others cover whole, but for an accessibility overlay's.
     */
    String appUnder() {
        String front = foregroundPkg();
        if (front != null) return front;
        AccessibilityWindowInfo top = null;
        try {
            for (AccessibilityWindowInfo w : getWindows())
                if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION && !w.isInPictureInPictureMode()
                        && (top == null || w.getLayer() > top.getLayer())) top = w;
        } catch (Exception ignored) {
        }
        AccessibilityNodeInfo r = top == null ? null : top.getRoot();
        return r == null || r.getPackageName() == null ? null : r.getPackageName().toString();
    }

    /** The apps of the last windows that said something: for one that hides what is in it. */
    private final Map<Integer, String> windowPkgs = Collections.synchronizedMap(new LinkedHashMap<Integer, String>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, String> oldest) {
            return size() > 40;
        }
    });

    /** The app a window belongs to, as Android said when it opened or changed; null: not known (any thread). */
    String windowPkg(int window) {
        return windowPkgs.get(window);
    }

    /** The number of the app window in use, or -1: another screen of the same app has another one. */
    int frontWindow() {
        try {
            for (AccessibilityWindowInfo w : getWindows())
                if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION && w.isActive()) return w.getId();
        } catch (Exception ignored) {
        }
        return -1;
    }

    /**
     * On the phone's own screen it is the window in use, whatever its kind; on another display the app window on top,
     * as nobody touches that one.
     */
    @Override
    public String appOn(int display) {
        AccessibilityNodeInfo root;
        if (display == Display.DEFAULT_DISPLAY) {
            root = getRootInActiveWindow();
        } else {
            List<AccessibilityWindowInfo> ws = getWindowsOnAllDisplays().get(display);
            AccessibilityWindowInfo top = null;
            if (ws != null) for (AccessibilityWindowInfo w : ws)
                if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION && (top == null || w.getLayer() > top.getLayer())) top = w;
            root = top == null ? null : top.getRoot();
        }
        return root == null || root.getPackageName() == null ? null : root.getPackageName().toString();
    }

    /** Copies Android's pictures of the screen off the main thread. */
    private static final ExecutorService frames = Executors.newSingleThreadExecutor();

    /** Null too when Android refuses it (too soon after another one). */
    @Override
    public Bitmap frame(int display) {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Bitmap> shot = new AtomicReference<>();
        takeScreenshot(display, frames, new TakeScreenshotCallback() {
            @Override
            public void onSuccess(ScreenshotResult r) {
                try {
                    Bitmap hw = Bitmap.wrapHardwareBuffer(r.getHardwareBuffer(), r.getColorSpace());
                    if (hw != null) {
                        shot.set(hw.copy(Bitmap.Config.ARGB_8888, false));
                        hw.recycle();
                    }
                    r.getHardwareBuffer().close();
                } catch (Exception ignored) {
                }
                done.countDown();
            }

            @Override
            public void onFailure(int code) {
                done.countDown();
            }
        });
        try {
            done.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return shot.get();
    }

    // ------------------------------------------------------------------ ScreenLayer

    @Override
    public void list(JSONArray into) throws JSONException {
        screenTools.list(into);
    }

    @Override
    public boolean owns(String tool) {
        return screenTools.owns(tool);
    }

    @Override
    public JSONObject call(String tool, JSONObject args, ScreenCall call) throws Exception {
        return screenTools.call(tool, args, call);
    }

    @Override
    public JSONObject front(ScreenCall call) {
        return screenTools.front(call);
    }

    @Override
    public String route(String tool, JSONObject args, ScreenCall call) throws Exception {
        return screenTools.route(tool, args, call);
    }

    @Override
    public void acted(String key, String tool) {
        HiddenDisplays d = ScreenHost.get().displays();
        if (d != null) d.worked(key, tool.startsWith("open_"));
    }

    @Override
    public String answered(String tool, JSONObject args, ScreenCall call, String text, boolean failed) {
        return screenTools.answered(tool, args, call, text, failed);
    }

    @Override
    public AutoCloseable highlight(JSONArray targets, ScreenCall call, Consumer<String> done) throws JSONException {
        return screenTools.highlight(targets, call, done);
    }

    @Override
    public int state() {
        return READY; // (the app has this layer only while the service is connected)
    }

    @Override
    public String unavailable(Context c) {
        return null;
    }

    /** The blocks about using the phone's screen, the same in every app that has it (see PromptParts). */
    @Override
    public String prompt(Context c) {
        return raw(c, R.raw.screen_prompt);
    }

    static String raw(Context c, int id) {
        try (InputStream in = c.getResources().openRawResource(id)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } catch (IOException e) { // (never without them: the agent would work the phone unprepared)
            throw new UncheckedIOException(e);
        }
    }

    /** Nothing to do: RunControl tells this service of a Stop or the end of the runs, and the cards are its app's own. */
    @Override
    public void control(String op, String about) {
    }

    @Override
    public void holdScreenChanged() {
        keepAwake.update();
    }

    @Override
    public void onCallNotification(StatusBarNotification n, boolean posted) {
        AutoPause.onNotification(n, posted);
    }

    @Override
    public void onCallNotifications(StatusBarNotification[] showing) {
        AutoPause.onNotifications(showing);
    }

    // ------------------------------------------------------------------ the chip and the outlines

    /** Watches for the user taking the phone (any thread for ownGesture). */
    AutoPause autoPauser() {
        return autoPause;
    }

    /** The outlines of point_out and of a question's highlight (main thread). */
    Marks marks() {
        return marks;
    }

    /** Tools that read the phone and change nothing on its screen: the user's touches aren't in their way. */
    private static final java.util.Set<String> LOOKS = new java.util.HashSet<>(java.util.Arrays.asList("read_screen", "screenshot",
            "wait_for", "device_status", "location", "notifications", "calendar_events", "clipboard_read", "call_log", "sms_list", "media"));

    /** background: the call works on a background chat's own display, not on the phone's screen (any thread). */
    @Override
    public void onToolActivity(final String tool, final boolean background) {
        main.post(() -> {
            // asking for approval, asking a question, posting a note, pointing something out or answering in a
            // notification isn't operating the phone
            // nor is waiting or listing apps
            if (!"confirm".equals(tool) && !"ask".equals(tool) && !"notify".equals(tool) && !"reply_notification".equals(tool)
                    && !"point_out".equals(tool) && !"wait".equals(tool) && !"list_apps".equals(tool)
                    && !Tools.SCHEDULING.contains(tool)
                    // installing: Android's installer asks the user, the agent doesn't touch the screen
                    && !"update_buddy".equals(tool) && !"install_apk".equals(tool) && !"wait_for_install".equals(tool)
                    && !tool.startsWith("browser_") && !background) { // neither of those is the phone's screen
                control.onActivity(LOOKS.contains(tool));
            }
        });
    }

    /** An agent is using the phone's own screen (the control chip shows; any thread). */
    @Override
    public boolean controlActive() {
        return control != null && control.active();
    }

    /** Ends the control chip and its touch watch without marking a Stop (main thread). */
    void endControl() {
        if (control != null) control.end();
    }

    /**
     * The app's windows and the marks let a gesture through, and stay out of a picture, while on (tool thread: it waits
     * for that).
     */
    void setBubblePassThrough(final boolean on) {
        final CountDownLatch done = new CountDownLatch(1);
        final boolean[] fades = {false};
        main.post(() -> {
            fades[0] = passThrough(on);
            marks.setPassThrough(on);
            done.countDown();
        });
        try {
            done.await(1, TimeUnit.SECONDS);
            if (on) Thread.sleep(fades[0] ? 350 : 120);
        } catch (InterruptedException ignored) {
        }
    }

    // ------------------------------------------------------------------ pause and Stop

    /** Stop from the chip, its notification or the app's own windows: stops the work and refuses phone actions for a minute. */
    void takeBackControl() {
        main.post(RunControl::stop);
    }

    /** The phone is the user's now: nothing is touched until they give it back (any thread). */
    boolean paused() {
        return RunControl.paused();
    }

    /** Pause (main thread): the agent's next phone action waits until resume, so the user can use the phone. */
    void pause() {
        if (!RunControl.paused()) RunControl.pausePhone(R.string.service_paused_note, R.string.service_paused_toast);
    }

    /**
     * The user took the phone while an agent operated it (AutoPause: a touch, a call; main thread): pause, saying why.
     * Only while a task is under way: a run of this app's, or another session that just acted. True if it paused.
     */
    boolean autoPause(int why) {
        // (a pause on already isn't a new one, but one for the browser holds the phone too: see RunControl.pausePhone)
        if (!RunControl.paused() && !ScreenHost.get().runsActive() && !control.recent(10_000)) return false;
        return RunControl.pausePhone(why, why);
    }

    /**
     * The user touched the screen outside this app's windows while an agent operates the phone (AutoPause, main thread).
     * While the agent waits for them (a card, marks) it isn't acting anyway: it re-reads the screen after the answer.
     */
    void onScreenTouched() {
        if (marks == null || RunControl.paused() || touchInOwnPanel()) return;
        if (marks.waiting() || touchExpected()) {
            onExpectedTouch();
            return;
        }
        if (ownApp(foregroundPkg()) || !agentOnScreen()) return;
        if (!control.acted()) { // it only looked (in a live voice call, say): nothing to take back, but what it read is old
            screenChangedByUser();
            return;
        }
        autoPause(R.string.service_autopaused_touch);
    }

    /** The user did something on the screen the agent asked for: the agent re-reads it before acting (any thread). */
    void screenChangedByUser() {
        RunControl.screenChanged();
    }

    /** Resume (main thread): waiting phone actions go on, after the agent re-reads the screen. */
    void resume() {
        RunControl.resume();
    }

    /**
     * Resume from a notification's button: the shade it was tapped in closes first (Android leaves it open, the agent's
     * next step saw it, and closing it by hand was a touch that paused again), then the task goes on.
     */
    void resumeFromShade() {
        if (!RunControl.paused()) return;
        performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE);
        main.removeCallbacks(shadeResume);
        main.postDelayed(shadeResume, 600); // (once it's gone: the agent reads the screen again first)
    }

    /** Resume from a notification, due once the shade is closed; called off when this pause ends some other way. */
    private final Runnable shadeResume = this::resume;

    /**
     * For a phone tool (tool thread): while paused, waits until the user gives the phone back. Null: go on; else what
     * the agent is told (see RunControl.awaitResume).
     */
    String awaitResume(String tool) throws InterruptedException {
        return RunControl.awaitResume(tool, true);
    }

    // ------------------------------------------------------------------ RunControl.Listener (main thread)

    @Override
    public boolean mayPauseForBrowser(String key) {
        return !marks.waiting(); // (they tap what point_out marked: that's their part)
    }

    @Override
    public void paused(boolean browser, int note, int toast) {
        control.end();
        keepAwake.update();
        onPauseChanged(true);
    }

    @Override
    public void pauseEnded() {
        main.removeCallbacks(shadeResume); // (a Resume tap was for this pause: not for the next one)
        autoPause.onPauseEnded();
        keepAwake.update();
        onPauseChanged(false);
    }

    @Override
    public void stopped() {
        control.end();
    }
}
