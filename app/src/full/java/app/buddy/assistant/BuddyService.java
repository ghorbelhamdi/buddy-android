package app.buddy.assistant;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

/**
 * The full Buddy's screen layer, which the core reaches as a ScreenLayer: ScreenService, and around it the bubble, the
 * chats, background mode and the sign-in codes read from the screen. Disconnecting it leaves the chats, server and
 * waiting approvals alive.
 */
public class BuddyService extends ScreenService {
    private Bubble bubble;
    private int bubbleDisplay = android.view.Display.DEFAULT_DISPLAY;
    private int requestedBubbleDisplay = android.view.Display.DEFAULT_DISPLAY;
    private final Runnable moveBubble = this::applyBubbleDisplay;

    @Override
    public boolean externalDisplayAllowed(int id) {
        android.view.Display d = ExternalScreen.get(this, id);
        return id != android.view.Display.DEFAULT_DISPLAY && d != null
                && (d.getFlags() & android.view.Display.FLAG_PRIVATE) == 0 && !Background.ownsDisplay(id);
    }

    @Override
    public void externalDisplayOpened(int id) {
        if (!externalDisplayAllowed(id)) return;
        requestedBubbleDisplay = id;
        main.removeCallbacks(moveBubble);
        main.post(moveBubble);
    }

    private void applyBubbleDisplay() {
        if (bubble == null || bubbleDisplay == requestedBubbleDisplay) return;
        int target = requestedBubbleDisplay;
        android.view.Display display = target == android.view.Display.DEFAULT_DISPLAY ? null : ExternalScreen.get(this, target);
        if (target != android.view.Display.DEFAULT_DISPLAY && !externalDisplayAllowed(target)) return;
        if (!bubble.canRehost()) {
            main.postDelayed(moveBubble, 800);
            return;
        }
        Bubble next = null;
        try {
            Context window = this;
            if (display != null) {
                int type = android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
                window = android.os.Build.VERSION.SDK_INT >= 31 ? createWindowContext(display, type, null)
                        : createDisplayContext(display).createWindowContext(type, null);
            }
            next = new Bubble(this, window, target);
            next.show();
        } catch (RuntimeException unsupported) {
            if (next != null) try { next.remove(); } catch (RuntimeException ignored) { }
            android.util.Log.w("Buddy", "Could not move original bubble to external display", unsupported);
            return;
        }
        Bubble old = bubble;
        bubble = next;
        bubbleDisplay = target;
        old.remove();
        onLock(keyguardLocked());
    }

    private final android.hardware.display.DisplayManager.DisplayListener externalListener =
            new android.hardware.display.DisplayManager.DisplayListener() {
                @Override public void onDisplayAdded(int id) { }
                @Override public void onDisplayRemoved(int id) {
                    ExternalScreen.detached(id);
                    if (id != bubbleDisplay && id != requestedBubbleDisplay) return;
                    requestedBubbleDisplay = android.view.Display.DEFAULT_DISPLAY;
                    main.removeCallbacks(moveBubble);
                    main.post(moveBubble);
                }
                @Override public void onDisplayChanged(int id) {
                    if (id == bubbleDisplay && id != android.view.Display.DEFAULT_DISPLAY && bubble != null) {
                        onLock(keyguardLocked());
                        bubble.onRotated();
                    }
                }
            };

    /** The connected service, as what the full Buddy has. */
    static BuddyService get() {
        return (BuddyService) ScreenService.get(); // (no other class of this app extends it)
    }

    @Override
    protected void onServiceConnected() {
        if (Prefs.phoneControlOff(this)) {
            // A bind that Buddy itself set off before the user switched Phone control off can arrive after that tap.
            // Their Off stands against it. Any other bind is the user switching Buddy on in Android's own settings,
            // and that is their choice now, so Phone control follows it instead of flipping their switch back.
            if (leftoverOfOff()) {
                disableSelf();
                return;
            }
            Prefs.setPhoneControl(this, true);
        }
        Prefs.setAccessWanted(this, true); // the user has it on (see restoreAccess)
        orientation = getResources().getConfiguration().orientation;
        bubble = new Bubble(this); // (before the layer connects: cards ask for it from then on)
        super.onServiceConnected();
    }

    @Override
    void connected() {
        bubble.show();
        getSystemService(android.hardware.display.DisplayManager.class).registerDisplayListener(externalListener, main);
        bubble.setLocked(keyguardLocked());
        // Restoring a pending card can expand the panel. It must already know whether the phone is locked.
        BuddyCore.get().connected(this);
        PhoneControl.changed();
        if (!Prefs.onboarded(this)) main.postDelayed(this::showGuide, 600);
        DebugLock.start(this); // Wireless debugging back on when the phone switches it off
        // background mode's helper, when the phone was restarted and the user asked for that (not right away: the
        // phone is still busy starting up, and Wi-Fi may not be there yet)
        main.postDelayed(() -> Background.afterRestart(this), 20_000);
    }

    // ------------------------------------------- what the screen layer tells of (main thread)

    /** Hides the bubble on the lock screen. */
    @Override
    void onLock(boolean locked) {
        bubble.setLocked(bubbleDisplay == android.view.Display.DEFAULT_DISPLAY ? locked : ExternalScreen.blocked(this, bubbleDisplay) != null);
    }

    @Override
    void onUnlocked(boolean byUser) {
        if (byUser) Background.afterRestart(this); // (it waits for the phone to be unlocked)
        onLock(false);
        bubble.replayFace(); // an animated picture plays once each time the phone is unlocked (issue #68)
    }

    @Override
    void onScreenOff() {
        if (bubbleDisplay != android.view.Display.DEFAULT_DISPLAY && ExternalScreen.blocked(this, bubbleDisplay) == null) return;
        bubble.screenOff();
        bubble.noticeWaitingCard(); // a card that was on screen when it went dark: its notification now
    }

    @Override
    void onWindowsChanged() {
        if (!Background.hiddenChats().isEmpty()) HiddenMute.check(this); // another app in front on a hidden screen?
    }

    @Override
    void onKeyboard(int top, int bottom) {
        if (bubbleDisplay == android.view.Display.DEFAULT_DISPLAY) bubble.onKeyboardTop(top, bottom);
    }

    /**
     * Opening Home or Recents folds the panel. Recents may belong to another launcher than Home (e.g. the phone's own
     * while Nova handles Home).
     */
    @Override
    void onAppInFront(String pkg) {
        if (bubbleDisplay == android.view.Display.DEFAULT_DISPLAY && isLauncher(pkg)) bubble.onLauncherShown();
    }

    private java.util.Set<String> launchers;

    /**
     * Every installed home app. Recents is often shown by the phone's built-in launcher even when
     * another one (e.g. Nova) handles Home, so all of them count.
     */
    private boolean isLauncher(String pkg) {
        if (launchers == null) {
            launchers = new java.util.HashSet<>();
            try {
                for (android.content.pm.ResolveInfo r : getPackageManager().queryIntentActivities(
                        new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)) {
                    String p = r.activityInfo.packageName;
                    if (!"com.android.settings".equals(p)) launchers.add(p); // Settings' fallback home
                }
            } catch (Exception ignored) {
            }
        }
        return launchers.contains(pkg);
    }

    /**
     * Android unbinds the service in an orderly way when it is switched off in Settings: the user's own doing, so
     * Buddy won't switch it back on. A force stop, an update or a crash ends the process without coming here.
     */
    @Override
    public boolean onUnbind(Intent intent) {
        boolean on = get() == this;
        if (on) Prefs.setAccessWanted(this, false); // (before it is gone: restoreAccess goes by it)
        boolean again = super.onUnbind(intent);
        if (on) PhoneControl.changed();
        return again;
    }

    /** How long after an Off a bind from an enable Buddy had under way still counts as that enable's (uptime ms). */
    private static final long LATE_BIND_MS = 15_000L;
    /** When the user last switched Phone control off (uptime ms). */
    private static volatile long offAt;
    /** Buddy was switching its service on itself (the helper, or a write just before) when the user switched off. */
    private static volatile boolean offDuringEnable;

    /**
     * Is this bind the leftover of something Buddy started before the user's Off, rather than the user's own
     * switch in Android's settings? Only the first bind after the Off can be that.
     */
    private boolean leftoverOfOff() {
        boolean listed = Prefs.offWhileListed(this);
        Prefs.setOffWhileListed(this, false);
        return listed || offDuringEnable && android.os.SystemClock.uptimeMillis() - offAt < LATE_BIND_MS;
    }

    static void turnOff(Context c) {
        BuddyService s = get();
        // Android still lists the service without it being connected (an enable not bound yet, or a crash): it binds
        // it later by itself (at the latest after a restart of the phone), and only a connected service can take
        // itself off that list, or Buddy where it may write the setting.
        boolean listed = s == null && SetupState.accessibilityEnabled(c) && !unlist(c);
        long now = android.os.SystemClock.uptimeMillis();
        offAt = now;
        offDuringEnable = helperRestoring.get() || restoredAt > 0 && now - restoredAt < LATE_BIND_MS;
        Prefs.setPhoneControl(c, false);
        Prefs.setOffWhileListed(c, listed);
        checkOffList(c);
        if (s != null) {
            s.letGo(); // stop offering tools before Android finishes unbinding
            s.disableSelf();
        } else {
            // Phone control was on without its service (the events waited for it): chat-only runs start without it
            BuddyCore.get().startSchedules();
        }
        BuddyCore.get().keepRunning();
        PhoneControl.changed();
    }

    /**
     * Takes Buddy out of Android's list of enabled accessibility services where Buddy may write it (the reverse of
     * restoreAccess), so the Off holds without waiting for a bind to refuse. The other services stay as they are.
     */
    private static boolean unlist(Context c) {
        if (c.checkSelfPermission(SECURE) != android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
        try {
            android.content.ContentResolver cr = c.getContentResolver();
            android.content.ComponentName me = new android.content.ComponentName(c, BuddyService.class);
            String list = android.provider.Settings.Secure.getString(cr, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (list == null) return false;
            StringBuilder rest = new StringBuilder();
            for (String n : list.split(":")) {
                if (n.isEmpty() || me.equals(android.content.ComponentName.unflattenFromString(n))) continue;
                if (rest.length() > 0) rest.append(':');
                rest.append(n);
            }
            return android.provider.Settings.Secure.putString(cr, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    rest.toString());
        } catch (Exception e) { // (a phone that refuses the write after all: the saved Off below refuses the bind)
            return false;
        }
    }

    /** Watches Android's list while an Off made with Buddy still listed stands (see checkOffList). */
    private static android.database.ContentObserver listWatch;

    /**
     * The saved Off (Prefs.offWhileListed) only stands while Buddy has stayed in Android's list since then. Once it
     * leaves the list (the user switched it off in Android's settings, often to switch it on again), the next bind
     * can only be the user's own, and refusing it would undo their switch. Checked when Buddy starts, on every Buddy
     * screen, and on every change of the list while the Off stands.
     */
    static void checkOffList(Context c) {
        Context app = c.getApplicationContext();
        boolean stands = Prefs.offWhileListed(app);
        if (stands && !SetupState.accessibilityEnabled(app)) {
            Prefs.setOffWhileListed(app, false);
            stands = false;
        }
        watchList(app, stands);
    }

    private static synchronized void watchList(Context app, boolean on) {
        if (on == (listWatch != null)) return;
        android.content.ContentResolver cr = app.getContentResolver();
        try {
            if (on) {
                listWatch = new android.database.ContentObserver(new Handler(Looper.getMainLooper())) {
                    @Override
                    public void onChange(boolean self) {
                        checkOffList(app);
                    }
                };
                cr.registerContentObserver(android.provider.Settings.Secure.getUriFor(
                        android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, listWatch);
            } else {
                android.database.ContentObserver w = listWatch;
                listWatch = null;
                cr.unregisterContentObserver(w);
            }
        } catch (Exception ignored) { // (no watching: Buddy's screens and its next start still check)
        }
    }

    private static final String SECURE = "android.permission.WRITE_SECURE_SETTINGS";
    private static final long RESTORE_EVERY_MS = 3 * 60_000L;
    /** When restoreAccess last wrote the setting (uptime ms): the service connects a moment later. */
    private static volatile long restoredAt;

    /**
     * Android dropped Buddy's accessibility service although the user had it on (after a force stop; on some phones
     * after an update or a crash): Buddy puts it back in Android's list itself. Only with the right background mode's
     * set-up gave it (WRITE_SECURE_SETTINGS; without it this does nothing and the user is asked as before), only when
     * the service last ended without the user switching it off (Prefs.accessWanted), and at most once every few
     * minutes, so a service Android keeps dropping isn't fought over. The other services in the list stay as they are.
     * True when it was put back: the service connects a moment later.
     */
    static boolean restoreAccess(Context c) {
        return restoreAccess(c, false);
    }

    /** A tap after the disclosure can enable the service even when the last stop was intentional. */
    static boolean restoreAccess(Context c, boolean requested) {
        try {
            if (get() != null) return false;
            if (!Prefs.accessWanted(c)) return not("it was switched off by you");
            boolean secure = c.checkSelfPermission(SECURE) == android.content.pm.PackageManager.PERMISSION_GRANTED;
            if (!Background.setUp(c) && !(requested && secure)) return not("background mode isn't set up");
            if (!requested && !stoppedFromOutside(c)) return not("Buddy last ended with reason " + lastEnd(c) + ", not a stop from outside");
            long now = System.currentTimeMillis(), last = Prefs.accessRestoredAt(c);
            if (!requested && last <= now && now - last < RESTORE_EVERY_MS) return not("it was put back less than 3 minutes ago");
            if (!secure) {
                restoreThroughHelper(c.getApplicationContext());
                return false; // (it answers a moment later: see accessRestoring)
            }
            android.content.ContentResolver cr = c.getContentResolver();
            String me = new android.content.ComponentName(c, BuddyService.class).flattenToString();
            String list = android.provider.Settings.Secure.getString(cr, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            boolean anyOn = android.provider.Settings.Secure.getInt(cr, android.provider.Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1;
            // no list although accessibility is on, or although Android names services that are: this phone doesn't
            // let Buddy read it (issue #41), and writing one with only Buddy in it would switch the user's others off
            if ((list == null || list.isEmpty()) && (anyOn || !c.getSystemService(android.view.accessibility.AccessibilityManager.class)
                    .getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK).isEmpty())) {
                return false;
            }
            if (list == null || list.isEmpty()) { // read as empty: Buddy doesn't trust that enough to write a list of its
                restoreThroughHelper(c.getApplicationContext()); // own (early after a boot the checks above say nothing
                return false;                                    // yet); the helper reads Android's real list
            }
            if (list != null) for (String s : list.split(":")) {
                android.content.ComponentName n = android.content.ComponentName.unflattenFromString(s);
                // listed: it's on and Android will bind it, or it's on and dead, which only off and on again mends
                if (n != null && n.flattenToString().equals(me)) return false;
            }
            Prefs.setAccessRestoredAt(c, now); // (before writing: a write that fails isn't tried over and over either)
            if (!android.provider.Settings.Secure.putString(cr, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    list + ":" + me)) return false;
            android.provider.Settings.Secure.putInt(cr, android.provider.Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            restoredAt = android.os.SystemClock.uptimeMillis();
            return true;
        } catch (Exception e) { // (a phone that refuses the write after all: as before, the user switches it on)
            return false;
        }
    }

    /**
     * Did Buddy's process last end by a stop from outside (a force stop, the package stopped or updated)? That is when
     * Android takes the service out of its list by itself. After a crash or a kill it stays listed, so "not listed"
     * then means the user switched it off, in Settings, while Buddy wasn't running to notice (onUnbind never came):
     * that choice stands. Unknown (an older Android, no record) counts as no.
     */
    private static boolean stoppedFromOutside(Context c) {
        int why = lastEnd(c);
        // REASON_USER_REQUESTED, REASON_USER_STOPPED, REASON_PACKAGE_STATE_CHANGE, REASON_PACKAGE_UPDATED
        return why == 10 || why == 11 || why == 15 || why == 16;
    }

    /** Why Buddy's process last ended (ApplicationExitInfo's reason), or -1 when Android doesn't say. */
    private static int lastEnd(Context c) {
        if (android.os.Build.VERSION.SDK_INT < 30) return -1;
        try {
            java.util.List<android.app.ApplicationExitInfo> ends = c.getSystemService(android.app.ActivityManager.class)
                    .getHistoricalProcessExitReasons(c.getPackageName(), 0, 1);
            return ends.isEmpty() ? -1 : ends.get(0).getReason();
        } catch (Exception e) {
            return -1;
        }
    }

    private static volatile String notRestored;

    /** Why Buddy didn't switch its service back on by itself, for Check Buddy's report (English, like other reasons). */
    static String notRestored() {
        return notRestored;
    }

    private static boolean not(String why) {
        notRestored = why;
        return false;
    }

    private static final java.util.concurrent.atomic.AtomicBoolean helperRestoring = new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * The same on phones that don't give Buddy that right (OxygenOS refuses the grant): background mode's helper runs
     * as the shell user, which may write the setting, and it outlives the force stop or update that dropped the
     * service. Only a helper that already runs is asked (starting one would open Settings on the user's screen), so
     * not after a restart of the phone. The helper reads Android's real list, also where an app can't (issue #41).
     */
    private static void restoreThroughHelper(Context c) {
        if (!helperRestoring.compareAndSet(false, true)) return;
        new Thread(() -> {
            try {
                android.content.ComponentName n = new android.content.ComponentName(c, BuddyService.class);
                String me = n.flattenToString(), brief = n.flattenToShortString(); // (Android lists either form)
                String cmd = "l=$(settings get secure enabled_accessibility_services); "
                        + "case \":$l:\" in *\":" + me + ":\"*|*\":" + brief + ":\"*) exit 3;; esac; "
                        + "if [ -z \"$l\" ] || [ \"$l\" = null ]; then n='" + me + "'; else n=\"$l:" + me + "\"; fi; "
                        + "settings put secure enabled_accessibility_services \"$n\" && settings put secure accessibility_enabled 1";
                if (!Prefs.accessWanted(c)) return;
                String[] r = Background.execIfRunning(c, cmd, 10);
                // no helper, back meanwhile, or listed after all (exit 3): nothing was written, the limit isn't spent
                not(r == null ? "background mode's helper isn't running" : "the helper answered " + r[0].trim() + " " + r[1].trim());
                if (r == null || get() != null || "3".equals(r[0].trim())) return;
                Prefs.setAccessRestoredAt(c, System.currentTimeMillis());
                if ("0".equals(r[0].trim())) restoredAt = android.os.SystemClock.uptimeMillis();
            } catch (Exception ignored) { // as before: the user switches it on
            } finally {
                helperRestoring.set(false);
            }
        }, "buddy-access").start();
    }

    /** restoreAccess put the service back within the last seconds: it may not have connected yet. */
    static boolean accessRestoring() {
        return get() == null && (helperRestoring.get() // (the helper is being asked: Check Buddy waits for it)
                || (restoredAt > 0 && android.os.SystemClock.uptimeMillis() - restoredAt < 5000));
    }

    @Override
    public void onDestroy() {
        main.removeCallbacks(moveBubble);
        try {
            getSystemService(android.hardware.display.DisplayManager.class).unregisterDisplayListener(externalListener);
            Background.stopWifiWait(this);
            DebugLock.stop(this);
        } catch (Exception ignored) {
        }
        super.onDestroy();
    }

    @Override
    void disconnected() {
        BuddyCore.get().disconnected(this);
    }

    @Override
    void removeWindows() {
        bubble.remove();
    }

    // ------------------------------------------- ScreenLayer

    /** The blocks of both files (PromptParts): using the phone's screen, and what only the full Buddy has. */
    @Override
    public String prompt(Context c) {
        return PromptParts.join(super.prompt(c), raw(c, R.raw.full_prompt));
    }

    @Override
    public Cards cards() {
        return bubble;
    }

    @Override
    public boolean assist(boolean live) {
        if (bubble == null) return false;
        bubble.assist(live); // hidden or not: it opens the chat when it is
        return true;
    }

    @Override
    public boolean expand() {
        if (bubble == null) return false;
        bubble.expand();
        return true;
    }

    @Override
    public void browserScreenChanged() {
        if (bubble != null) bubble.onBrowserScreen();
    }

    @Override
    public void redrawLater(Sessions.Session s) {
        if (bubble != null) bubble.redrawLater(s);
    }

    @Override
    public boolean openFileNamed(String name) {
        return bubble != null && bubble.openFileNamed(name);
    }

    /** Show or hide the bubble after the setting changes in the app. */
    @Override
    public void uiSettingsChanged() {
        main.post(() -> {
            if (bubble != null) bubble.applyEnabled();
        });
    }

    /** Buddy's look changed in Settings: the bubble shows the new face. */
    @Override
    public void faceChanged() {
        main.post(() -> {
            if (bubble != null) bubble.applyFace();
        });
    }

    /** Restyle the bubble after the appearance settings (or the system dark mode) change. */
    @Override
    public void themeChanged() {
        main.post(() -> {
            if (bubble != null) bubble.applyTheme();
        });
    }

    private int orientation = android.content.res.Configuration.ORIENTATION_UNDEFINED;

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (Theme.load(this)) themeChanged();
        if (newConfig.orientation != orientation) {
            orientation = newConfig.orientation;
            main.post(() -> {
                if (bubble != null) bubble.onRotated();
            });
        }
    }

    // ---------------------------------------- Claude / Antigravity sign-in (built-in Linux)

    private final Runnable codeWatch = new Runnable() {
        @Override
        public void run() {
            Account acc = Account.waiting();
            if (acc == null || System.currentTimeMillis() > codeWatchUntil) return;
            String code = null;
            try {
                for (android.view.accessibility.AccessibilityWindowInfo w : getWindows()) {
                    android.view.accessibility.AccessibilityNodeInfo r = w.getRoot();
                    if (r == null) continue;
                    code = scanForCode(acc, r, new int[]{0});
                    r.recycle();
                    if (code != null) break;
                }
            } catch (Exception ignored) {
            }
            if (code != null && acc.submit(code)) {
                startActivity(new Intent(BuddyService.this, SignInActivity.class).putExtra("agent", acc.agent)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
                return;
            }
            main.postDelayed(this, 700);
        }
    };

    /** While a Claude or Antigravity sign-in waits for its code, look for it on screen (the browser's confirmation page). */
    private long codeWatchUntil;

    /**
     * The same for another sign-in (Pi's to Claude, see SignInActivity): the first text on screen that matches, to
     * found (main thread), for up to 10 minutes or until stopCodeWatch.
     */
    private java.util.regex.Pattern otherCode;
    private java.util.function.Consumer<String> otherFound;
    private long otherUntil;
    private final Runnable otherWatch = new Runnable() {
        @Override
        public void run() {
            java.util.regex.Pattern p = otherCode;
            if (p == null || System.currentTimeMillis() > otherUntil) return;
            String code = null;
            try {
                for (android.view.accessibility.AccessibilityWindowInfo w : getWindows()) {
                    android.view.accessibility.AccessibilityNodeInfo r = w.getRoot();
                    if (r == null) continue;
                    if (getPackageName().contentEquals(String.valueOf(r.getPackageName()))) {
                        r.recycle();
                        continue;
                    }
                    code = scanFor(p, r, new int[]{0});
                    r.recycle();
                    if (code != null) break;
                }
            } catch (Exception ignored) {
            }
            java.util.function.Consumer<String> f = otherFound;
            if (code != null && f != null) {
                otherCode = null;
                otherFound = null;
                f.accept(code);
                return;
            }
            main.postDelayed(this, 700);
        }
    };

    @Override
    public boolean watchForCode(java.util.regex.Pattern p, java.util.function.Consumer<String> found) {
        otherCode = p;
        otherFound = found;
        otherUntil = System.currentTimeMillis() + 10 * 60_000L;
        main.removeCallbacks(otherWatch);
        main.postDelayed(otherWatch, 1500);
        return true;
    }

    @Override
    public void stopCodeWatch() {
        otherCode = null;
        otherFound = null;
        main.removeCallbacks(otherWatch);
    }

    private static String scanFor(java.util.regex.Pattern p, android.view.accessibility.AccessibilityNodeInfo n, int[] seen) {
        if (n == null || ++seen[0] > 4000) return null;
        for (CharSequence t : new CharSequence[]{n.getText(), n.getContentDescription()}) {
            if (t == null) continue;
            java.util.regex.Matcher m = p.matcher(t);
            if (m.find()) return m.group();
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            String c = scanFor(p, n.getChild(i), seen);
            if (c != null) return c;
        }
        return null;
    }

    @Override
    public boolean watchForLoginCode() {
        codeWatchUntil = System.currentTimeMillis() + 10 * 60_000L; // the old Termux watcher also gave up eventually
        main.removeCallbacks(codeWatch);
        main.postDelayed(codeWatch, 1500);
        return true;
    }

    private static String scanForCode(Account acc, android.view.accessibility.AccessibilityNodeInfo n, int[] seen) {
        if (n == null || ++seen[0] > 4000) return null;
        String c = acc.findCode(n.getText());
        if (c == null) c = acc.findCode(n.getContentDescription());
        if (c != null) return c;
        for (int i = 0; i < n.getChildCount(); i++) {
            android.view.accessibility.AccessibilityNodeInfo k = n.getChild(i);
            if (k == null) continue;
            c = scanForCode(acc, k, seen);
            k.recycle(); // these are pooled before Android 13; scanning repeats every 0.7 s
            if (c != null) return c;
        }
        return null;
    }

    // ------------------------------------------------- first-run guide

    void showGuide() {
        try {
            startActivity(new Intent(this, OnboardingActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
        } catch (Exception ignored) {
        }
    }

    void runOnMain(Runnable r) {
        main.post(r);
    }

    Bubble bubble() {
        return bubble;
    }

    // ------------------------------------------- the chip, a pause, the user's touches (main thread)

    /**
     * The control chip came or went: the bubble shows it too, and the notice for work off the screen goes
     * or comes back.
     */
    @Override
    void onControlChanged() {
        bubble.setControlling(controlActive());
        BuddyCore.get().workNotice.update();
    }

    @Override
    void onPauseChanged(boolean on) {
        if (!on) HiddenNotice.pauseEnded(this); // the hidden bubble's notice loses its Resume
        bubble.onPauseChanged();
    }

    /** Typing in Buddy's panel, say: the keyboard is over it. */
    @Override
    boolean touchInOwnPanel() {
        return bubble.expanded();
    }

    /** The agent waits on them (a card, Android's installer): the touch is them doing their part. */
    @Override
    boolean touchExpected() {
        return bubble.confirming() || installWaits > 0 || installerInFront();
    }

    @Override
    void onExpectedTouch() {
        BuddyCore.get().cardTouches++;
    }

    /** With a hidden screen of its own for every agent at work (background mode), the user's touches aren't in the way. */
    @Override
    boolean agentOnScreen() {
        return !onlyRuleRuns() && anyOnRealScreen();
    }

    /** Is an agent working on the user's real screen: a chat without background mode, or a session from outside? */
    private boolean anyOnRealScreen() {
        if (OutsideSessions.outsideOnRealScreenWithin(10 * 60_000)) return true; // (one may think for minutes between taps)
        for (Sessions.Session s : ChatHub.get(this).sessions.all) {
            if (!s.running || Triggers.ruleRun(s.id)) continue;
            if (!Background.on(this, s.id)) return true;
        }
        return false;
    }

    /** Agents waiting for the user to confirm an install (wait_for_install, update_buddy): touches are theirs. */
    volatile int installWaits;

    /** Android's package installer is in front (its Install/Update dialog). */
    private boolean installerInFront() {
        String pkg = foregroundPkg();
        return pkg != null && pkg.contains("packageinstaller");
    }

    /** Only notification rules' runs are working: they start on their own, often while the user is on the phone. */
    private boolean onlyRuleRuns() {
        boolean any = false;
        for (Sessions.Session s : ChatHub.get(this).sessions.all) {
            if (!s.running) continue;
            if (!Triggers.ruleRun(s.id)) return false;
            any = true;
        }
        return any;
    }

    /** Short vibration to get the user's attention (e.g. "tap Update"). */
    void nudge() {
        try {
            android.os.Vibrator v = getSystemService(android.os.Vibrator.class);
            if (v != null) v.vibrate(android.os.VibrationEffect.createWaveform(new long[]{0, 60, 80, 60}, -1));
        } catch (Exception ignored) {
        }
    }

    /**
     * What a tool is doing right now, for the bubble's pill (see Bubble.setActivity); browserTab: the background
     * browser's tab it's in (Browser.key), or null.
     */
    @Override
    public void showActivity(final String text, final String browserTab) {
        final String chat = McpServer.CALLER_CHAT.get(); // (asked on the tool's own thread)
        main.post(() -> {
            if (bubble != null) bubble.setActivity(text, browserTab, chat);
        });
    }

    /** A status for the calling chat's line (the notify tool, an install's steps), until its next step. */
    @Override
    public boolean showStatus(final String text) {
        final String chat = McpServer.CALLER_CHAT.get(); // (asked on the tool's own thread)
        main.post(() -> {
            if (bubble != null) bubble.setStatus(text, chat);
        });
        return true;
    }

    @Override
    boolean passThrough(boolean on) {
        boolean dimmed = bubble.dimming();
        bubble.setPassThrough(on);
        return dimmed; // (the compact panel's dimming fades out first)
    }
}
