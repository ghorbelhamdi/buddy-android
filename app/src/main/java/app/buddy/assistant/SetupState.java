package app.buddy.assistant;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.PowerManager;
import android.provider.Settings;

/** Setup progress from saved state: used for the Chats header, the Settings card and the guide. */
final class SetupState {
    /** The steps' short names as string resources, in order; the first, phone control's, is the full Buddy's. */
    private static final int[] STEP_NAMES = {
            0, R.string.setup_step_name_install, R.string.setup_step_signin_title,
            R.string.setup_step_name_background, R.string.setup_step_try_title,
    };

    /** Short name of step n (0 to 4) in the app's language, e.g. after "Next:" in the Chats header. */
    static String step(int n) {
        return n == 0 ? accessText(BuddyApp.context(), FullFeatures.ACCESS_STEP) : BuddyApp.str(STEP_NAMES[n]);
    }

    /**
     * What the user reads about phone control's accessibility service at one place (FullFeatures.accessText). Null in
     * an app without phone control, which never asks for that service or waits for it.
     */
    static String accessText(Context c, int place) {
        FullFeatures full = Edition.full();
        return full == null ? null : full.accessText(c, place);
    }

    /** Buddy is off only for an app the user has open (FullFeatures.aside): never in an app without phone control. */
    static boolean aside() {
        FullFeatures full = Edition.full();
        return full != null && full.aside();
    }

    final boolean[] done = new boolean[5];
    final int total;

    SetupState(Context c) {
        String agent = Prefs.backend(c);
        // (Buddy Code: the battery step is there only once something needs it, see needed)
        if (Edition.ON_DEMAND_SERVICE) total = needed(c, BATTERY) ? done.length - 1 : done.length - 2;
        else total = Prefs.accessWanted(c) ? done.length : done.length - 1;
        done[0] = total < done.length || accessibilityEnabled(c) || aside();
        done[1] = installed(c, agent);
        done[2] = signedIn(c, agent);
        done[3] = Edition.ON_DEMAND_SERVICE && !needed(c, BATTERY) || batteryOk(c);
        done[4] = Prefs.hadReply(c);
    }

    static boolean installed(Context c, String agent) {
        String s = Prefs.agentState(c, agent);
        return Linux.installed(c) && s != null && !"NEED_INSTALL".equals(s);
    }

    static boolean signedIn(Context c, String agent) {
        return Linux.installed(c) && "SIGNED_IN".equals(Prefs.agentState(c, agent));
    }

    /**
     * The one agent that's set up when no other is, else null: New chat then has nothing to ask and opens a chat
     * with it (issue #106). The list of all agents stays a long press away.
     */
    static String onlyReady(Context c) {
        String one = null;
        for (Account a : Account.ALL) {
            if (!signedIn(c, a.agent)) continue;
            if (one != null) return null;
            one = a.agent;
        }
        return one;
    }

    /**
     * Signed in with the plan itself, not an API key: what voice input, live voice, Remote Control and the ChatGPT
     * app's Codex session need.
     */
    static boolean planSignedIn(Context c, String agent) {
        return signedIn(c, agent) && Prefs.agentPlan(c, agent);
    }

    /** The agent's own models can run chats: it's signed in with its plan, or (Claude Code) with a token. */
    static boolean ownModels(Context c, String agent) {
        return signedIn(c, agent) && (Prefs.agentPlan(c, agent) || Prefs.agentToken(c, agent));
    }

    int count() {
        int n = 0;
        if (Edition.ON_DEMAND_SERVICE) { // steps 1 to 4, the battery one (3) only when it counts in total
            for (int i = 1; i < done.length; i++) if (done[i] && (i != 3 || total == done.length - 1)) n++;
            return n;
        }
        for (int i = done.length - total; i < done.length; i++) if (done[i]) n++;
        return n;
    }

    /** Index of the first unfinished step, or -1. */
    int next() {
        for (int i = 0; i < done.length; i++) if (!done[i]) return i;
        return -1;
    }

    /**
     * With Phone control off, the default agent can chat as soon as it is signed in. With it on, chats also need the
     * service on and connected, as runs are refused without it.
     */
    boolean canRun() {
        return done[2] && (total < done.length || done[0] && (BuddyCore.get().localScreen() != null || aside()));
    }

    /** Is Buddy's accessibility service on? Never in an app without phone control. */
    static boolean accessibilityEnabled(Context c) {
        return Edition.accessibilityEnabled(c);
    }

    /** Buddy may keep working in the background: Android doesn't hold it back to save battery. */
    static boolean batteryOk(Context c) {
        return c.getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(c.getPackageName());
    }

    // ------------------------------------------------------------------ permissions

    /**
     * The permissions Buddy can be missing, in the order "Set up what's missing" goes through them (Check Buddy): in the
     * full Buddy the accessibility service first (FullFeatures.extraPermissions), then notifications, battery and the
     * ones only some choices need.
     */
    static final String A11Y = "a11y", NOTIFY = "notify", BATTERY = "battery", LISTENER = "listener", EXACT = "exact",
            BLUETOOTH = "bluetooth", LOCATION = "location";
    private static final String[] PERMISSIONS = {NOTIFY, BATTERY, LISTENER, EXACT, BLUETOOTH, LOCATION};

    /**
     * Does the user's setup need it? (Notification access only for rules or pausing media, exact alarms for schedules,
     * Nearby devices and location only for schedules that start on a Bluetooth device or a named Wi-Fi network. In
     * Buddy Code the battery exemption only for what starts without the user: a schedule, a scheduled message, a rule.)
     */
    static boolean needed(Context c, String id) {
        // (a watch comes in at any time, also while the phone sleeps in a pocket)
        if (Edition.ON_DEMAND_SERVICE && BATTERY.equals(id)) return startsByItself(c) || !WatchLink.none(c);
        switch (id) {
            case A11Y: return Prefs.accessWanted(c);
            case NOTIFY: return android.os.Build.VERSION.SDK_INT >= 33;
            case LISTENER: return rulesWanted(c) || Prefs.speakReplies(c) && Prefs.pauseMediaForSpeech(c) || Prefs.pauseMediaForListening(c); // (#136)
            case EXACT: return android.os.Build.VERSION.SDK_INT >= 31 && timedTasks(c);
            // a schedule that starts when a Bluetooth device connects, or on a named Wi-Fi network (see Events); a watch
            case BLUETOOTH: return android.os.Build.VERSION.SDK_INT >= 31 && (Events.anyWants(c, true) || !WatchLink.none(c));
            case LOCATION: return Events.anyWants(c, false);
            default: return true;
        }
    }

    /** Is it granted? */
    static boolean granted(Context c, String id) {
        switch (id) {
            case A11Y: return accessibilityEnabled(c);
            case NOTIFY: return android.os.Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(
                    android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
            case BATTERY: return batteryOk(c);
            case LISTENER: return NotificationWatcher.enabled(c);
            case EXACT: return Schedules.exact(c);
            case BLUETOOTH: return Events.bluetoothAllowed(c);
            case LOCATION: return Events.locationAllowed(c);
            default: return true;
        }
    }

    /** A permission Buddy asks Android for itself, in Android's own dialog: its names; null for the others. */
    static String[] asked(String id) {
        switch (id) {
            case NOTIFY: return new String[]{android.Manifest.permission.POST_NOTIFICATIONS};
            case BLUETOOTH: return new String[]{android.Manifest.permission.BLUETOOTH_CONNECT};
            case LOCATION: return new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION};
            default: return null;
        }
    }

    /**
     * The system screen where the user grants it; null for a permission Buddy asks for itself (see asked), and for the
     * accessibility service, whose screen opens after the disclosure (FullFeatures.openAccessibility). Notification
     * access is here only for grantable: its screen opens after a disclosure too (RulesActivity.openAccess).
     */
    static Intent screen(Context c, String id) {
        Uri me = Uri.parse("package:" + c.getPackageName());
        switch (id) {
            case BATTERY: return new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, me);
            case LISTENER: return new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
            case EXACT: return new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, me);
            default: return null;
        }
    }

    /** Can this phone grant it? A screen some phones leave out (notification access on low-memory ones) can't. */
    static boolean grantable(Context c, String id) {
        Intent i = screen(c, id);
        return i == null || i.resolveActivity(c.getPackageManager()) != null;
    }

    /** What the user's setup needs, isn't granted and this phone can grant, in order. */
    static java.util.List<String> missing(Context c) {
        java.util.List<String> out = new java.util.ArrayList<>();
        FullFeatures full = Edition.full();
        if (full != null) for (String id : full.extraPermissions(c)) if (needed(c, id) && !granted(c, id)) out.add(id);
        for (String id : PERMISSIONS) if (needed(c, id) && !granted(c, id) && grantable(c, id)) out.add(id);
        return out;
    }

    /** Its name as the user knows it. */
    static String name(Context c, String id) {
        switch (id) {
            case A11Y: return accessText(c, FullFeatures.ACCESS_NAME);
            case NOTIFY: return c.getString(R.string.walk_notify);
            case BATTERY: return c.getString(R.string.check_battery);
            case LISTENER: return c.getString(R.string.check_notifications);
            case BLUETOOTH: return c.getString(R.string.walk_bluetooth);
            case LOCATION: return c.getString(R.string.walk_location);
            default: return c.getString(R.string.walk_exact);
        }
    }

    /** A notification rule is switched on (they all need notification access). */
    static boolean rulesWanted(Context c) {
        for (Rules.Rule r : Rules.all(c)) if (r.on) return true;
        return false;
    }

    /**
     * Something of the user's starts while Buddy isn't open: a schedule, by time or event, a message an agent scheduled,
     * or a notification rule. Only then may Android refuse Buddy Code's service, which is what the exemption prevents.
     */
    private static boolean startsByItself(Context c) {
        for (Sessions.Session s : new java.util.ArrayList<>(ChatHub.get(c).sessions.all)) {
            if (s.schedule != null && !s.schedule.paused || !s.later.isEmpty()) return true;
        }
        return Prefs.rulesOn(c) && rulesWanted(c);
    }

    /** A chat has a schedule at set times, or a message its agent scheduled: their alarms should be on time. */
    private static boolean timedTasks(Context c) {
        for (Sessions.Session s : new java.util.ArrayList<>(ChatHub.get(c).sessions.all)) {
            if (s.schedule != null && s.schedule.timed && !s.schedule.paused || !s.later.isEmpty()) return true;
        }
        return false;
    }
}
