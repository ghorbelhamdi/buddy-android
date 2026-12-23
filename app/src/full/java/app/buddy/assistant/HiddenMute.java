package app.buddy.assistant;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * "Mute apps on hidden screens" (Background mode settings): an app in front on a chat's hidden screen plays its sound
 * through the phone's speaker (a video that starts by itself). While it's there, and not also on the user's own
 * screen, Buddy silences it through background mode's helper with Android's PLAY_AUDIO app op (audioserver then plays
 * its sound at volume 0), and puts the op back to "allow", the op's own default, once the app leaves the hidden screen,
 * comes to the real one, the hidden screen closes or the switch goes off (never to an explicit "default", which
 * silences an app for good: issue #121, see HiddenMuteOps).
 *
 * What Buddy changed is written down before the change (a list kept in Buddy's storage), so it is undone after a crash
 * or a restart too, as soon as the helper answers again: the op outlives Buddy, the helper and a restart of the phone.
 * An app whose op someone else set (the user, with adb) is never touched, and one changed again since Buddy muted it is
 * left as it is then; an explicit "default" (what Buddy 2.4.0 to 2.7.0 left behind) is mended (repair). Without the
 * helper running Buddy does nothing and says nothing. One worker thread.
 */
final class HiddenMute {
    /**
     * Looks again this often while a hidden screen is up, something is still muted or the repair isn't done (the
     * helper may be back).
     */
    private static final long TICK_MS = 10_000, IDLE_TICK_MS = 60_000, SETTLE_MS = 1500;
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Context app;
    private static volatile boolean ticking;

    private HiddenMute() {
    }

    /** Something may have changed (a window, a hidden screen, the switch): a look a moment later, once. Any thread. */
    static void check(Context c) {
        if (app == null) app = c.getApplicationContext();
        main.removeCallbacks(look);
        main.postDelayed(look, SETTLE_MS);
    }

    private static final Runnable look = () -> worker.execute(HiddenMute::reconcile);

    private static final Runnable tick = new Runnable() {
        @Override
        public void run() {
            ticking = false;
            look.run();
        }
    };

    /** Everything Buddy muted is put back now (the helper is about to quit). Blocks: not for the main thread. */
    static void restoreAllNow(Context c) {
        if (app == null) app = c.getApplicationContext();
        try {
            worker.submit(() -> {
                for (String pkg : muted().keySet()) restore(pkg);
            }).get();
        } catch (Exception ignored) {
        }
    }

    private static SharedPreferences prefs() {
        return app.getSharedPreferences("hidden_mute", Context.MODE_PRIVATE);
    }

    /**
     * Package → "allow", the mode it is put back to (Buddy 2.4.0 to 2.7.0 wrote the mode it found, "allow" or
     * "default", here; putting it back is "allow" for those too: see HiddenMuteOps).
     */
    @SuppressWarnings("unchecked")
    private static Map<String, String> muted() {
        return (Map<String, String>) prefs().getAll();
    }

    private static void reconcile() {
        repair();
        Set<String> want = wanted();
        Map<String, String> done = muted();
        for (String pkg : want) if (!done.containsKey(pkg)) mute(pkg);
        for (String pkg : done.keySet()) if (!want.contains(pkg)) restore(pkg);
        // while a hidden screen is up, or something waits to be put back (or the repair to be done), look again now
        // and then
        boolean screens = !Background.hiddenChats().isEmpty();
        boolean repair = !Prefs.muteRepaired(app) && Background.setUp(app);
        if ((screens || !muted().isEmpty() || repair) && !ticking) {
            ticking = true;
            main.postDelayed(tick, screens ? TICK_MS : IDLE_TICK_MS);
        }
    }

    /** Apps in front on a hidden screen and not on the real one; none with the switch off or the service gone. */
    private static Set<String> wanted() {
        Set<String> out = new HashSet<>();
        BuddyService svc = BuddyService.get();
        if (svc == null || !Prefs.muteHidden(app) || !Background.setUp(app)) return out;
        for (String chat : Background.hiddenChats()) {
            String pkg = Background.appOn(svc, chat);
            if (pkg != null) out.add(pkg);
        }
        if (out.isEmpty()) return out;
        out.removeAll(onRealScreen(svc));
        out.remove(app.getPackageName());
        out.remove("android");
        out.remove("com.android.systemui");
        ResolveInfo home = app.getPackageManager().resolveActivity(new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME), 0);
        if (home != null && home.activityInfo != null) out.remove(home.activityInfo.packageName);
        return out;
    }

    private static Set<String> onRealScreen(BuddyService svc) {
        Set<String> out = new HashSet<>();
        try {
            List<AccessibilityWindowInfo> ws = svc.getWindowsOnAllDisplays().get(Display.DEFAULT_DISPLAY);
            if (ws != null) for (AccessibilityWindowInfo w : ws) {
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo r = w.getRoot();
                if (r != null && r.getPackageName() != null) out.add(r.getPackageName().toString());
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    // ------------------------------------------------------------------ the op (decided in HiddenMuteOps)

    /** Buddy's own Android user (appops acts on the user in front otherwise). */
    private static final int USER = android.os.Process.myUid() / 100_000;

    /** What Android said the last time the repair couldn't be done: logged again only when it changes. */
    private static String lastSaid = "";

    /** A command through the helper, only one that already runs (null when none answers). */
    private static String[] run(String command) {
        return Background.execIfRunning(app, command, 10);
    }

    private static final HiddenMuteOps.Store store = new HiddenMuteOps.Store() {
        @Override
        public void put(String pkg, String mode) {
            prefs().edit().putString(pkg, mode).commit();
        }

        @Override
        public void remove(String pkg) {
            prefs().edit().remove(pkg).commit();
        }
    };

    private static void mute(String pkg) {
        HiddenMuteOps.mute(USER, pkg, HiddenMute::run, store);
    }

    private static void restore(String pkg) {
        HiddenMuteOps.restore(USER, pkg, HiddenMute::run, store, HiddenMute::installed);
    }

    /**
     * Once after the update to 2.7.1 (issue #121): apps Buddy 2.4.0 to 2.7.0 put back at an explicit "default" (silent
     * for good, see HiddenMuteOps) get "allow" back, through the helper, with the switch on or off. Tried again on the
     * tick until it is done; what Android says against it goes to the log, in its own words, when that changes.
     */
    private static void repair() {
        if (Prefs.muteRepaired(app)) return;
        List<String> said = new ArrayList<>();
        if (HiddenMuteOps.repair(USER, HiddenMute::run, HiddenMute::installed, said)) {
            Prefs.setMuteRepaired(app);
            return;
        }
        String now = String.join("\n", said);
        if (now.isEmpty() || now.equals(lastSaid)) return; // (no helper, or the same words again)
        for (String l : said) android.util.Log.w("Buddy", "PLAY_AUDIO repair: " + l);
        lastSaid = now;
    }

    private static boolean installed(String pkg) {
        try {
            app.getPackageManager().getApplicationInfo(pkg, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
