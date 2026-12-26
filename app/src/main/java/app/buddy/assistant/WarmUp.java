package app.buddy.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;

/**
 * Reads an agent's system prompt again with the on-phone engine after a Buddy update (the saved state of an older
 * engine can't be used), while the phone charges with its screen off: the next on-phone chat starts from it instead of
 * reading thousands of tokens first. Not while memory is short: Android would close other apps for it. A notification
 * shows how far it is; a chat started meanwhile takes over. Checked a minute after the screen goes off or the charger is
 * connected, then every two minutes while charging; each decision goes to engine-warmup.log in the onphone folder.
 */
final class WarmUp {
    private static final String CHANNEL = "onphone_prepare";
    private static final int NOTE = 0x0b0d1e;
    private static final long EVERY_MS = 2 * 60_000;
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static BroadcastReceiver receiver;
    private static volatile boolean running;
    private static String lastSkip = "";
    private static Runnable check;

    private WarmUp() {
    }

    /** The service started: from now on charging with the screen off can start a warm-up. */
    static void start(Context svc) {
        if (receiver != null) return;
        Context app = svc.getApplicationContext();
        check = () -> {
            main.removeCallbacks(check);
            if (receiver == null) return; // (the service ended)
            maybe(app);
            if (charging(app)) main.postDelayed(check, EVERY_MS); // (stops with the charger; plugging in starts it)
        };
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                if (Intent.ACTION_POWER_DISCONNECTED.equals(i.getAction())) {
                    // off the charger: a run that started by itself ends (the button's goes on; the screen coming on
                    // ends neither, that is how its progress is looked at)
                    if (running && !byHand) {
                        OnPhone.warmUpLog(app, "the charger was unplugged");
                        giveWay(app);
                    }
                    return;
                }
                // a short wait: the screen may come back on (a glance at the time), the charger may be pulled
                main.removeCallbacks(check);
                main.postDelayed(check, 60_000);
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_POWER_CONNECTED);
        f.addAction(Intent.ACTION_POWER_DISCONNECTED);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        app.registerReceiver(receiver, f); // (system broadcasts only)
        // Buddy was stopped in the middle of a preload (an update, Android short of memory): its notification stayed
        // at the last percent for good, and the engine's last status line read as a preload still going
        try {
            app.getSystemService(NotificationManager.class).cancel(NOTE);
            String status = OnPhone.DIR + "/" + BuddyEngine.STATUS;
            if (LinuxPath.text(Linux.root(app), status, 1) != null) LinuxPath.write(Linux.root(app), status, "idle", 0600);
        } catch (Exception ignored) {
        }
        OnPhone.warmUpLog(app, "watching (Buddy started)");
        main.postDelayed(check, 60_000); // also when Buddy starts while charging
    }

    /** The service ended: nothing starts by itself any more, and a run that did ends. */
    static void end(Context svc) {
        Context app = svc.getApplicationContext();
        if (receiver != null) app.unregisterReceiver(receiver);
        receiver = null;
        if (check != null) main.removeCallbacks(check);
        if (running && !byHand) giveWay(app);
    }

    private static void skip(Context c, String why) {
        if (why.equals(lastSkip)) return; // (once per reason, not every two minutes)
        lastSkip = why;
        OnPhone.warmUpLog(c, "not now: " + why);
    }

    private static void maybe(Context c) {
        if (running) return;
        if (!charging(c)) {skip(c, "not charging"); return;}
        if (c.getSystemService(PowerManager.class).isInteractive()) {skip(c, "screen on"); return;}
        // (Buddy Code: by itself only while its service runs anyway, or Android would put Buddy to sleep halfway)
        if (Edition.ON_DEMAND_SERVICE && !CoreService.up()) {skip(c, "Buddy isn't kept running now"); return;}
        go(c, false);
    }

    /** A warm-up runs now (its card shows it, see EngineUi). */
    static boolean running() {
        return running;
    }

    /** A Preload button: the warm-up at once, whatever the charger and the screen, for chats with Linux tools or without. */
    static void now(Context c, boolean dev) {
        if (running) return;
        kind = dev;
        go(c.getApplicationContext(), true);
    }

    /** The kind the button asked for (null: by itself, as the latest on-phone chat is set), and the one being read. */
    private static volatile Boolean kind;
    private static volatile boolean devNow;

    /** The warm-up running reads the instructions of chats with Linux tools. */
    static boolean dev() {
        return devNow;
    }

    /** The user's Stop on the warm-up's card. */
    static void stop(Context c) {
        giveWay(c.getApplicationContext());
    }

    /** Runs by themselves that ended without a saved state since Buddy started: after two, only the button starts one. */
    private static int failures;
    /** The run going on was asked for with the button (it goes on without the charger). */
    private static volatile boolean byHand;

    private static void go(Context c, boolean asked) {
        if (Account.OPENCODE.updating) return; // (it runs through OpenCode, which is being replaced)
        dropped = false;
        givingWay = false; // (before running is set: a Stop or a chat from now on is this run's)
        problem = "";
        byHand = asked;
        final Boolean want = asked ? kind : null;
        kind = null;
        running = true;
        if (Edition.ON_DEMAND_SERVICE) CoreService.need(c, CoreService.Why.DOWNLOAD, "preload", c.getString(R.string.onphone_prepare_title));
        new Thread(() -> {
            try {
                Sessions.Session t = ChatHub.get(c).warmTemplate();
                String why = asked ? (OnPhone.warmable(c) ? null : "Qwen4 isn't set up for it") : OnPhone.warmUpWhyNot(c, t != null && t.dev);
                if (why == null && !asked && failures >= 2) why = "failed twice since Buddy started";
                if (why == null && OnPhone.busy()) why = "the engine is busy with a chat";
                // (looked at again every two minutes; a message or the button starts the model whatever is free)
                if (why == null && !asked && !OnPhone.roomToWarm(c)) why = "too little free memory (" + (OnPhone.freeMemory(c) >> 30) + " GB)";
                if (why != null) {
                    skip(c, why);
                    if (asked) problem = why;
                    return;
                }
                lastSkip = "";
                // no on-phone OpenCode chat to go by: the saved prompts again if there are any; by itself nothing
                // more (the user may never chat with it), with the button a fresh chat's defaults
                boolean replay = t == null && want == null && OnPhone.savedTokens(c);
                devNow = want != null ? want : t != null && t.dev;
                if (t == null && !replay && !asked) {skip(c, "no on-phone OpenCode chat yet"); return;}
                OnPhone.warmUpLog(c, (asked ? "asked for: " : "starting: ") + (replay ? "the saved prompts again" : "a fresh OpenCode run"));
                final java.util.concurrent.atomic.AtomicBoolean over = new java.util.concurrent.atomic.AtomicBoolean();
                Runnable tick = new Runnable() {
                    @Override
                    public void run() {
                        if (over.get()) return; // (set on this thread's queue before the notification goes: it can't come back)
                        note(c, OnPhone.preparing(c));
                        main.postDelayed(this, 1000);
                    }
                };
                main.post(tick);
                try {
                    String err = givingWay ? "stopped before it began" : replay ? OnPhone.warmUp(c, devNow) : realRun(c, t, devNow);
                    if (err != null && !asked && !givingWay) failures++;
                    if (err != null && asked && !givingWay) problem = err;
                    OnPhone.warmUpLog(c, err == null ? "done" : "stopped: " + err);
                } finally {
                    main.post(() -> {
                        over.set(true);
                        main.removeCallbacks(tick);
                        c.getSystemService(NotificationManager.class).cancel(NOTE);
                    });
                }
            } catch (RuntimeException e) {
                OnPhone.warmUpLog(c, "failed: " + e);
                if (asked) problem = String.valueOf(e.getMessage());
            } finally {
                running = false;
                if (Edition.ON_DEMAND_SERVICE) CoreService.release(c, CoreService.Why.DOWNLOAD, "preload");
            }
        }, "onphone-warmup").start();
    }

    private static volatile boolean givingWay;
    /** Why the last run asked for with the button ended without a saved start ("": it didn't, or was stopped). */
    private static volatile String problem = "";

    static String problem() {
        return problem;
    }

    /** This run is to end (a Stop, a chat, the charger): one that still loads the model looks here once it has. */
    static boolean givingWay() {
        return givingWay;
    }

    /** A chat was put on another model on this phone while this run goes on: the model it loads is given up at once. */
    private static volatile boolean dropped;

    static boolean dropped() {
        return dropped;
    }

    /**
     * The user put a chat on this model: a preload of another model on this phone that began by itself ends, before a
     * message has to wait for it. One asked for with the button goes on until a message needs the room.
     */
    static void modelPicked(Context c, String ref) {
        if (!running || byHand || !OnPhone.ID.equals(Providers.idOf(ref)) || BuddyEngine.ID.equals(Providers.model(ref))) return;
        dropped = true;
        OnPhone.warmUpLog(c, "a chat moved to another model on this phone");
        giveWay(c);
        OnPhone.makeRoom(Providers.model(ref));
    }

    /** A chat of the user's starts a run: the warm-up's run stops at once, the engine is the chat's. */
    static void giveWay(Context c) {
        if (!running) return;
        givingWay = true; // (a run that hasn't started its agent yet sees this and doesn't)
        final boolean agent = Lite.warm != null;
        new Thread(() -> {
            try {
                if (agent) {
                    Helper.run(c, "stop", Lite.WARM_ID);
                    return;
                }
                // the saved prompts read again: the engine's own stop, said until it took (its server may still be
                // starting, or the read not have begun)
                for (int i = 0; i < 60 && running && givingWay; i++) {
                    OnPhone.warmStop(c);
                    Thread.sleep(1000);
                }
            } catch (RuntimeException | InterruptedException ignored) {
            }
        }, "onphone-warmup-stop").start();
    }

    /**
     * The warm-up as a chat would do it: OpenCode on Qwen4, with the effort and mode of the latest on-phone OpenCode
     * chat, in a folder of its own under chats/ (the engine keeps the system prompt up to that folder's line, the
     * start every new chat shares) and a fresh lite chat's tools (Lite.warm). Stopped once the engine has read the
     * prompt and starts writing: nothing is answered, no tool runs. Null when done, else why not.
     */
    private static String realRun(Context c, Sessions.Session t, boolean dev) {
        Sessions.Session w = new Sessions.Session(Lite.WARM_ID, "opencode");
        // always Qwen4 on the Buddy Engine (the chat copied may be on another model on this phone: Gemma ran instead)
        w.model = "@" + OnPhone.ID + "/" + BuddyEngine.ID;
        final String effort = t == null ? "" : t.effort; // (no chat to go by: a new chat's own)
        w.effort = effort;
        w.dev = dev;
        w.lite = true;
        Lite.warm = w;
        java.util.concurrent.CountDownLatch ended = new java.util.concurrent.CountDownLatch(1);
        long started = System.currentTimeMillis() - 2000;
        boolean read = false;
        String why = null;
        try {
            if (givingWay) return "gave way to a chat"; // (asked before the agent was there to stop)
            Helper.runFor(c, Lite.WARM_ID, code -> ended.countDown(), "ask", Lite.WARM_ID, "opencode", dev ? "1" : "0",
                    "Hi", w.model, "", effort, "", "lite", "chats/warm-up-000000");
            long until = android.os.SystemClock.elapsedRealtime() + 30 * 60_000;
            for (;;) {
                if (ended.await(1, java.util.concurrent.TimeUnit.SECONDS)) {why = read ? null : "OpenCode ended before the engine read"; break;}
                if (givingWay) {why = "gave way to a chat"; break;}
                String s = OnPhone.statusWord(c, started);
                if ("reading".equals(s)) read = true;
                // (only after this run's reading was seen: a "writing" left by the request before says nothing of it)
                if (read && ("writing".equals(s) || "idle".equals(s))) break;
                if (android.os.SystemClock.elapsedRealtime() > until) {why = "took over 30 minutes"; break;}
            }
        } catch (InterruptedException e) {
            why = "interrupted";
        } catch (RuntimeException e) {
            why = String.valueOf(e.getMessage());
        } finally {
            try {
                Helper.run(c, "stop", Lite.WARM_ID);
                ended.await(20, java.util.concurrent.TimeUnit.SECONDS);
            } catch (RuntimeException | InterruptedException ignored) {
            }
            Lite.warm = null;
            try { // (its run's folder in Buddy's Linux: nothing in it is the user's; what the agent said on error kept)
                if (why != null) {
                    String err = Linux.exec(c, "tail -c 600 /root/.buddy/sessions/" + Lite.WARM_ID + "/last-error.log 2>/dev/null", 20).trim();
                    if (!err.isEmpty()) OnPhone.warmUpLog(c, "OpenCode said: " + err.replace('\n', ' '));
                }
                Linux.exec(c, "rm -rf /root/.buddy/sessions/" + Lite.WARM_ID, 20);
            } catch (Exception ignored) {
            }
        }
        // done only when a state was really saved with this engine (a run that ended midway through reading saved none)
        // (of this kind of chat: one of the other kind passed for it)
        if (why == null && !OnPhone.preloaded(c)[dev ? 1 : 0]) why = "the engine saved no state";
        if (why == null) OnPhone.warmed(c, dev);
        return why;
    }

    /**
     * On a charger (as Buddy's battery status says it: plugged in). BatteryManager.isCharging() said no on a plugged
     * phone at 51% (a phone may hold the charge while plugged), and the warm-up never ran.
     */
    private static boolean charging(Context c) {
        Intent bat = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return bat != null && bat.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
    }

    /** percent < 0: the model is still starting. */
    private static void note(Context c, int percent) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, c.getString(R.string.onphone_prepare_channel),
                NotificationManager.IMPORTANCE_LOW));
        Notification.Builder b = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(c.getString(R.string.onphone_prepare_title))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                // a tap: the Models page, where the card shows the tokens, the speed and Stop
                .setContentIntent(android.app.PendingIntent.getActivity(c, NOTE, new Intent(c, OnPhoneActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE))
                .setVisibility(Notification.VISIBILITY_PUBLIC); // (its text says nothing private: seen on the lock screen)
        if (percent < 0) b.setContentText(c.getString(R.string.onphone_prepare_starting)).setProgress(0, 0, true);
        else b.setContentText(c.getString(R.string.onphone_prepare_text, percent)).setProgress(100, percent, false);
        nm.notify(NOTE, b.build());
    }
}
