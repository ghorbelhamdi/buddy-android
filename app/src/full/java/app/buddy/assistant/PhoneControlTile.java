package app.buddy.assistant;

import android.accessibilityservice.AccessibilityService;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * The Phone control tile in Android's Quick Settings (issue #227): the switch at the top of Buddy's settings, without
 * opening them. It is on while the accessibility service is connected, so it shows what agents really have. TileTap
 * says what a tap does. The tap is the user's alone: OwnTile knows this class by its name and keeps agents off it.
 */
public final class PhoneControlTile extends TileService {
    /** The tile the user sees, while Quick Settings is open. */
    private static volatile PhoneControlTile shown;
    /** Tapped since Quick Settings opened: before that Android lets a tile open nothing. */
    private volatile boolean tapped;

    @Override
    public void onStartListening() {
        tapped = false;
        shown = this;
        draw();
    }

    @Override
    public void onStopListening() {
        gone();
    }

    @Override
    public void onDestroy() {
        gone();
        super.onDestroy();
    }

    private void gone() {
        tapped = false;
        if (shown == this) shown = null;
    }

    /** Phone control went on or off, from here or elsewhere. */
    static void changed() {
        PhoneControlTile t = shown;
        if (t != null) t.draw();
    }

    private void draw() {
        Tile t = getQsTile();
        if (t == null) return; // (Quick Settings has just closed)
        t.setState(BuddyService.get() != null ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.setSubtitle(Aside.line(this)); // (none: Android says On or Off)
        t.updateTile();
    }

    @Override
    public void onClick() {
        tapped = true;
        String front = front();
        act(TileTap.of(BuddyService.get() != null, Prefs.a11yConsent(this), isLocked(),
                front != null && Guard.moneyApp(this, front)));
    }

    /** The app under the open Quick Settings, or null: also with one of Buddy's own screens there, which the service leaves out. */
    private static String front() {
        BuddyService s = BuddyService.get();
        return s == null || Screen.anyOpen() ? null : s.lastApp();
    }

    private void act(TileTap.Do what) {
        switch (what) {
            case ASIDE: {
                BuddyService s = BuddyService.get();
                if (s != null) s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE); // (off the app)
                if (s == null || !Aside.begin(s, front())) PhoneControl.set(this, false);
                break;
            }
            case OFF:
                PhoneControl.set(this, false);
                break;
            case UNLOCK:
                unlockAndRun(() -> act(TileTap.afterUnlock(BuddyService.get() != null, Prefs.a11yConsent(this))));
                break;
            case ASK: // (not PhoneControl.set: with one of Buddy's screens behind Quick Settings it would ask there, unseen)
                PhoneControl.continueOnPhone(this);
                break;
            case ON:
                PhoneControl.set(this, true);
                break;
            default:
        }
    }

    /** The user tapped the tile and still has Quick Settings open, over whatever is on the screen. */
    static boolean inUse() {
        PhoneControlTile t = shown;
        return t != null && t.tapped;
    }

    /** Buddy's settings, which go on with switching it on, in place of Quick Settings. False: not from here (see inUse). */
    @SuppressWarnings("deprecation") // (the older call throws from Android 14 on, the newer one isn't there before)
    static boolean openSettings() {
        PhoneControlTile t = shown;
        if (t == null || !t.tapped) return false;
        t.tapped = false; // (once per tap: those settings may end up here too, before Quick Settings has closed)
        if (Build.VERSION.SDK_INT >= 34) t.startActivityAndCollapse(PhoneControl.openSettings(t));
        else t.startActivityAndCollapse(PhoneControl.settings(t));
        return true;
    }
}
