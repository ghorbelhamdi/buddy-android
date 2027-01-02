package app.buddy.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.database.ContentObserver;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

/**
 * "Keep Wireless debugging on" (Settings → Background mode): the phone switches Wireless debugging off by itself (a
 * Wi-Fi change, a timeout, some phones now and then), and without it background mode's helper can't be started again,
 * nor do what needs it (putting Buddy's accessibility back, phone commands). When it goes off while background mode
 * is set up, Buddy turns it straight back on: itself where the phone gave it the right, else through the helper while
 * that still runs (as the shell user, it may). It needs Wi-Fi, so with none Buddy waits for Wi-Fi to come back. When
 * neither can (the helper ended with it), a notification says so once, with the way to start it again.
 * While the helper can be started again over the fixed port (FixedPort), Wireless debugging isn't needed: it is then
 * left as it is, on or off, or switched off again where Buddy had switched it on (see release).
 */
final class DebugLock {
    private static final String CHANNEL = "debug_lock";
    private static final int NOTE_ID = 0x0de6;
    private static final long SETTLE_MS = 3000;
    private static boolean started;
    private static Handler main;
    /** Told once per time it went off and couldn't be put back; again only after it was on in between. */
    private static boolean told;
    /** The access points that refused it, which aren't tried again: Android would ask the user there every time. */
    private static final DebugRetry RETRY = new DebugRetry();
    /** The access point the last look was on, and the one that refused while Buddy waits for another (or null). */
    private static volatile String lastAp, waitingOn;
    /** When the access point was last looked up among the network's many small changes, and when USB last cleared the pause. */
    private static volatile long apLookedAt;
    private static long usbClearedAt;
    private static final long AP_LOOK_MS = 30_000, USB_CLEAR_MS = 60_000;
    private static ContentObserver observer;
    private static ConnectivityManager.NetworkCallback wifiBack;
    /** USB plugged in or out: on some phones (a OnePlus 12, measured) that restarts adbd, and the helper ends with it. */
    private static android.content.BroadcastReceiver usb;
    private static final Handler again = new Handler(Looper.getMainLooper());
    /** When starting the helper again by itself last failed (0: it didn't): not tried again for a while after. */
    private static long restartFailedAt;
    private static final long RESTART_PAUSE_MS = 10 * 60_000;
    private static Network lastWifi;

    private DebugLock() {
    }

    static void start(BuddyService svc) {
        if (started) return;
        started = true;
        main = new Handler(Looper.getMainLooper());
        observer = new ContentObserver(main) {
            @Override
            public void onChange(boolean self) {
                later(svc);
            }
        };
        svc.getContentResolver().registerContentObserver(Settings.Global.getUriFor("adb_wifi_enabled"), false, observer);
        try {
            ConnectivityManager cm = svc.getSystemService(ConnectivityManager.class);
            wifiBack = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network n) {
                    if (!n.equals(lastWifi)) {
                        lastWifi = n;
                        restartFailedAt = 0;
                    }
                    later(svc); // Wi-Fi back: now it can be on again
                }

                @Override
                public void onLost(Network n) {
                    if (Prefs.backgroundFixed(svc)) later(svc); // (Wireless debugging goes with it: is the helper still there?)
                }

                /**
                 * A mesh's next access point is still the same network to Android: the only sign is a change like this
                 * one, which comes with every change of the signal too. Looked at only while Buddy waits for another.
                 */
                @Override
                public void onCapabilitiesChanged(Network n, NetworkCapabilities nc) {
                    String on = waitingOn;
                    long now = android.os.SystemClock.elapsedRealtime();
                    if (on == null || now - apLookedAt < AP_LOOK_MS) return;
                    apLookedAt = now;
                    if (!on.equals(accessPoint(svc))) later(svc);
                }
            };
            cm.registerNetworkCallback(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),
                    wifiBack);
        } catch (Exception ignored) {
        }
        try {
            usb = new android.content.BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent i) {
                    // (adbd may just have restarted, so an earlier failure says nothing; the broadcast comes several
                    // times per plug, and each start that fails takes a while)
                    long now = android.os.SystemClock.elapsedRealtime();
                    if (usbClearedAt == 0 || now - usbClearedAt > USB_CLEAR_MS) {
                        usbClearedAt = now;
                        restartFailedAt = 0;
                    }
                    later(svc);
                    // (and again once adbd is surely back: not cancelled by later; one pending at a time, as the
                    // broadcast comes several times per plug)
                    again.removeCallbacksAndMessages(null);
                    again.postDelayed(() -> later(svc), 15000);
                }
            };
            svc.registerReceiver(usb, new android.content.IntentFilter("android.hardware.usb.action.USB_STATE"),
                    Context.RECEIVER_EXPORTED);
        } catch (Exception ignored) {
        }
        later(svc);
    }

    /** After a moment: the phone switches it off and on itself around a Wi-Fi change. */
    private static void later(BuddyService svc) {
        main.removeCallbacksAndMessages(null);
        main.postDelayed(() -> new Thread(() -> check(svc), "debug-lock").start(), SETTLE_MS);
    }

    /** As this app reads it: quick, but Android 17 hides adb's settings from apps on some phones (see reallyOn). */
    static boolean on(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), "adb_wifi_enabled", 0) == 1;
    }

    /**
     * Is Wireless debugging on? When the app's own read says no, the helper is asked too, if it runs: the shell user
     * reads the real value. A Pixel on Android 17 answers 0 to apps with it on (as it does for Developer options,
     * issue #29), and Buddy then said "Wireless debugging is off" on a phone that was connected (issue #105).
     * Blocks: not for the main thread.
     */
    static boolean reallyOn(Context c) {
        if (on(c)) return true;
        String[] r = Background.execIfRunning(c, "settings get global adb_wifi_enabled", 5);
        return r != null && "1".equals(r[1].trim());
    }

    /**
     * The helper runs and could be started again over the fixed port, so nothing needs Wireless debugging until the
     * phone restarts. Only with USB debugging on: without either, the phone ends its debugging, the port and the helper
     * with it. Android 17 hides that setting from apps on some phones: the helper, which runs then, is asked too. (Taken
     * as off there, Buddy would switch Wireless debugging on although nothing needs it.)
     * Blocks: not for the main thread.
     */
    static boolean notNeeded(Context c) {
        return Prefs.backgroundFixed(c) && Background.fixedOpen() && Background.alive(c) && usbDebugging(c);
    }

    /** USB debugging, as this app reads it, else as the helper does. */
    private static boolean usbDebugging(Context c) {
        if (Settings.Global.getInt(c.getContentResolver(), Settings.Global.ADB_ENABLED, 0) == 1) return true;
        String[] r = Background.execIfRunning(c, "settings get global adb_enabled", 5);
        return r != null && "1".equals(r[1].trim());
    }

    private static boolean wifi(Context c) {
        try {
            ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    /**
     * The access point the phone is on: its address where Android tells it (it wants the location permission for that),
     * else only its channel ("f5180"), which two access points can share.
     */
    private static String accessPoint(Context c) {
        try {
            android.net.wifi.WifiInfo w = c.getApplicationContext().getSystemService(android.net.wifi.WifiManager.class).getConnectionInfo();
            String b = w == null ? null : w.getBSSID();
            if (b != null && !b.isEmpty() && !"02:00:00:00:00:00".equals(b) && !"00:00:00:00:00:00".equals(b)) return b;
            return "f" + (w == null ? 0 : w.getFrequency());
        } catch (Exception e) {
            return "f0";
        }
    }

    private static synchronized void check(BuddyService svc) {
        if (Aside.active()) return; // (what is switched off for that app stays off; looked at again when Buddy is back)
        final String ap = accessPoint(svc);
        if (!ap.equals(lastAp)) { // another access point: what failed on the last one may work here
            lastAp = ap;
            restartFailedAt = 0;
        }
        // the helper is gone, and the fixed port is there: started again over that, on Wi-Fi or not (see FixedPort)
        if (Prefs.backgroundFixed(svc) && Background.setUp(svc) && Background.fixedOpen() && startDue() && !Background.alive(svc)) {
            startAgain(svc);
        }
        boolean free = notNeeded(svc);
        if (!free && Prefs.backgroundFixed(svc) && Background.setUp(svc) && Background.fixedOpen()) {
            // (the port is there, so the phone's debugging or the helper may only be starting anew: one more look before
            // Wireless debugging is switched on, which makes Android ask on a Wi-Fi it doesn't know)
            try {
                Thread.sleep(5000);
            } catch (InterruptedException ignored) {
            }
            free = notNeeded(svc);
        }
        if (free) {
            told = false;
            waitingOn = null;
            clearNote(svc);
            release(svc);
            return;
        }
        if (reallyOn(svc)) {
            told = false;
            waitingOn = null;
            RETRY.allowed(ap);
            clearNote(svc);
            // on, but the helper may be gone (adbd restarted, as a USB change does on some phones): started again now,
            // which needs no screen while Wireless debugging is on. Else the next time it goes off nothing could put
            // it back, and it would wait for the user's Start now
            // (not again and again when it fails, e.g. the pairing is gone: once per network or every ten minutes)
            if (Prefs.debugLock(svc) && Background.setUp(svc) && startDue() && !Background.alive(svc)) startAgain(svc);
            return;
        }
        // off, and the helper says so too: whoever switches it on next, it isn't the one Buddy had switched on
        if (Prefs.wirelessOurs(svc) && !Background.usesWireless() && Background.alive(svc)) Prefs.setWirelessOurs(svc, false);
        if (!Prefs.debugLock(svc) || !Background.setUp(svc) || !wifi(svc)) return;
        if (!RETRY.may(ap, ap.contains(":"), android.os.SystemClock.elapsedRealtime())) {
            waitingOn = ap; // (on one that refused: the next access point is waited for)
            return;
        }
        if (Aside.active()) return; // (since the look above, which can take a while)
        boolean done = false;
        String why; // what happened, in the phone's own words where it said any (shown on the notification)
        if (Background.canSwitchWireless(svc)) {
            try {
                done = Settings.Global.putInt(svc.getContentResolver(), "adb_wifi_enabled", 1);
            } catch (Exception e) {
                why = String.valueOf(e.getMessage());
            }
        }
        if (!done) {
            String[] r = Background.execIfRunning(svc, "settings put global adb_wifi_enabled 1 2>&1; echo \"exit $?\"", 10);
            done = r != null && (r[0] + " " + r[1]).contains("exit 0");
            why = r == null ? "the helper isn't running" : ("helper: " + (r[0] + " " + r[1]).trim());
        } else why = "set by Buddy";
        boolean asks = false;
        if (done) {
            // (as the app reads it, or the helper, which was asked above and said off)
            if (on(svc) || Background.alive(svc)) Prefs.setWirelessOurs(svc, true);
            try {
                Thread.sleep(2000);
            } catch (InterruptedException ignored) {
            }
            if (reallyOn(svc)) return;
            // set, and off again at once: Android does that on a Wi-Fi access point the user hasn't allowed yet, and
            // asks them ("Allow wireless debugging on this network?"). A mesh network has several access points
            asks = true;
            RETRY.refused(ap, android.os.SystemClock.elapsedRealtime());
            waitingOn = ap;
            why += "; it went off again within 2 s";
        }
        if (!told) {
            told = true;
            note(svc, why, asks);
        }
    }

    /**
     * Wireless debugging off again once nothing needs it (see notNeeded), where Buddy switched it on: since Android 17
     * (and late versions of 16) it stays on from one Wi-Fi to the next, also after the user's Cancel, and Android asks
     * "Allow wireless debugging on this network?" on every Wi-Fi that isn't always allowed. One the user switched on
     * stays on.
     */
    private static void release(BuddyService svc) {
        if (android.os.Build.VERSION.SDK_INT < 36 || !Prefs.wirelessOurs(svc) || Background.usesWireless() || Aside.active()) return;
        if (reallyOn(svc)) {
            if (!Prefs.backgroundFixed(svc)) return; // ("Without Wi-Fi" switched off just now: it is needed again)
            String[] r = Background.execIfRunning(svc, "settings put global adb_wifi_enabled 0 2>&1; echo \"exit $?\"", 10);
            if (r == null || !(r[0] + " " + r[1]).contains("exit 0")) return; // (still marked: tried again at the next look)
        }
        Prefs.setWirelessOurs(svc, false);
    }

    /** The helper has just started: is Wireless debugging still needed? */
    static void look() {
        BuddyService svc = BuddyService.get();
        if (svc != null && started && main != null) later(svc);
    }

    /** Not right after a start that failed. */
    private static boolean startDue() {
        return restartFailedAt == 0 || android.os.SystemClock.elapsedRealtime() - restartFailedAt > RESTART_PAUSE_MS;
    }

    private static void startAgain(BuddyService svc) {
        restartFailedAt = Background.start(svc, false) == null ? 0 : android.os.SystemClock.elapsedRealtime();
    }

    private static void note(Context c, String why, boolean asks) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, c.getString(R.string.debug_lock_channel),
                NotificationManager.IMPORTANCE_DEFAULT));
        // (asks: a tap tries once more, so Android's question comes up in front of the user)
        PendingIntent open = PendingIntent.getActivity(c, NOTE_ID, new Intent(c, BackgroundActivity.class)
                .putExtra("debug_lock_again", asks).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String text = asks ? c.getString(R.string.debug_lock_ask_text) : c.getString(R.string.debug_lock_off_text) + "\n(" + why + ")";
        Notification n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(c.getString(asks ? R.string.debug_lock_ask_title : R.string.debug_lock_off_title))
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build();
        try {
            nm.notify(NOTE_ID, n);
        } catch (SecurityException ignored) { // notifications off
        }
    }

    private static void clearNote(Context c) {
        c.getSystemService(NotificationManager.class).cancel(NOTE_ID);
    }

    /** The switch changed: act on it now (turned on by the user: one more try). */
    static void changed() {
        RETRY.forget();
        restartFailedAt = 0;
        BuddyService svc = BuddyService.get();
        if (svc != null && main != null) later(svc);
    }

    /** The service ends: its watchers go with it, and the next one starts them again. */
    static void stop(BuddyService svc) {
        if (!started) return;
        started = false;
        if (main != null) main.removeCallbacksAndMessages(null);
        again.removeCallbacksAndMessages(null);
        try {
            if (observer != null) svc.getContentResolver().unregisterContentObserver(observer);
            if (wifiBack != null) svc.getSystemService(ConnectivityManager.class).unregisterNetworkCallback(wifiBack);
            if (usb != null) svc.unregisterReceiver(usb);
        } catch (Exception ignored) {
        }
        observer = null;
        wifiBack = null;
        usb = null;
    }
}
