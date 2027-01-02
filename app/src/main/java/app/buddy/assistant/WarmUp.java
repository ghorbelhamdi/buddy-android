package app.buddy.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

/**
 * Preload: reads an agent's system prompt with a model on this phone ahead of time and keeps the engine's state of it, so
 * the next new chat starts from there instead of reading thousands of tokens first. Only when the user asks for it with
 * the model's Preload button, never by itself. A notification shows how far it is; a chat started meanwhile takes over.
 * Each run goes to engine-warmup.log in the onphone folder.
 */
final class WarmUp {
    private static final String CHANNEL = "onphone_prepare";
    private static final int NOTE = 0x0b0d1e;
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static volatile boolean running;

    private WarmUp() {
    }

    /** The service started. */
    static void start(Context svc) {
        final Context app = svc.getApplicationContext();
        // Buddy was stopped in the middle of a preload (an update, Android short of memory): its notification stayed
        // at the last percent for good, and the engine's last status line read as a preload still going
        try {
            app.getSystemService(NotificationManager.class).cancel(NOTE);
            String status = OnPhone.DIR + "/" + BuddyEngine.STATUS;
            if (LinuxPath.text(Linux.root(app), status, 1) != null) LinuxPath.write(Linux.root(app), status, "idle", 0600);
        } catch (Exception ignored) {
        }
    }

    /** A warm-up runs now (its card shows it, see EngineUi). */
    static boolean running() {
        return running;
    }

    /** A Preload button: this model reads the instructions of chats with Linux tools, or without. */
    static void now(Context c, boolean dev, String id) {
        if (running) return;
        go(c.getApplicationContext(), dev, id);
    }

    /** The kind being read. */
    private static volatile boolean devNow;

    private static volatile String model = BuddyEngine.ID;

    /** The model the warm-up running (or the last one) is for. */
    static String model() {
        return model;
    }

    /** The warm-up running reads the instructions of chats with Linux tools. */
    static boolean dev() {
        return devNow;
    }

    /** The user's Stop on the warm-up's card. */
    static void stop(Context c) {
        stopped = running;
        giveWay(c.getApplicationContext());
    }

    private static void go(Context c, boolean dev, String id) {
        if (Account.OPENCODE.updating) return; // (it runs through OpenCode, which is being replaced)
        stopped = false;
        givingWay = false; // (before running is set: a Stop or a chat from now on is this run's)
        problem = "";
        model = id; // (as well: a chat on it doesn't end this run)
        devNow = dev;
        running = true;
        if (Edition.ON_DEMAND_SERVICE) CoreService.need(c, CoreService.Why.DOWNLOAD, "preload", c.getString(R.string.onphone_prepare_title));
        new Thread(() -> {
            try {
                Sessions.Session t = ChatHub.get(c).warmTemplate();
                String why = !OnPhone.warmable(c, id) ? id + " isn't set up for it" : OnPhone.busy() ? "the engine is busy with a chat" : null;
                if (why != null) {
                    OnPhone.warmUpLog(c, "not now: " + why);
                    problem = why;
                    return;
                }
                OnPhone.warmUpLog(c, "asked for: " + id + (dev ? ", with Linux tools" : ""));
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
                    String err = givingWay ? "stopped before it began" : realRun(c, t, dev, id);
                    if (err != null && !givingWay) problem = err;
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
                problem = String.valueOf(e.getMessage());
            } finally {
                running = false;
                if (Edition.ON_DEMAND_SERVICE) CoreService.release(c, CoreService.Why.DOWNLOAD, "preload");
            }
        }, "onphone-warmup").start();
    }

    private static volatile boolean givingWay;
    /** The user's own Stop ended this run. */
    private static volatile boolean stopped;

    /** So nobody wants the model it was loading, unless a chat waits for it (see EngineTurn.givesUpLoading). */
    static boolean stopped() {
        return stopped;
    }

    /** Why the last run ended without a saved start ("": it didn't, or was stopped). */
    private static volatile String problem = "";

    static String problem() {
        return problem;
    }

    /** This run is to end (a Stop, a chat): one that still loads the model looks here once it has. */
    static boolean givingWay() {
        return givingWay;
    }

    /** A chat of the user's starts a run: the warm-up's run stops at once, the engine is the chat's. */
    static void giveWay(Context c) {
        if (!running) return;
        givingWay = true; // (a run that hasn't started its agent yet sees this and doesn't)
        if (Lite.warm == null) return;
        new Thread(() -> {
            try {
                Helper.run(c, "stop", Lite.WARM_ID);
            } catch (RuntimeException ignored) {
            }
        }, "onphone-warmup-stop").start();
    }

    /**
     * The warm-up as a chat would do it: OpenCode on that model, with the effort and mode of the latest on-phone OpenCode
     * chat, in a folder of its own under chats/ (the engine keeps the system prompt up to that folder's line, the
     * start every new chat shares) and a fresh lite chat's tools (Lite.warm). Stopped once the engine has read the
     * prompt and starts writing: nothing is answered, no tool runs. Null when done, else why not.
     */
    private static String realRun(Context c, Sessions.Session t, boolean dev, String id) {
        Sessions.Session w = new Sessions.Session(Lite.WARM_ID, "opencode");
        // always one on the Buddy Engine (the chat copied may be on another model on this phone: Gemma ran instead)
        w.model = "@" + OnPhone.ID + "/" + id;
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
        if (why == null && !OnPhone.preloaded(c, id)[dev ? 1 : 0]) why = "the engine saved no state";
        return why;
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
