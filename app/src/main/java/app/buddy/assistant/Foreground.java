package app.buddy.assistant;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.widget.Toast;

import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Opens a screen, Buddy's own or another app's, for an agent's tool or for work that went on by itself. Android lets an
 * app do so only while one of its screens is in front or its accessibility service is connected, and drops any other
 * start without a word. The user's tap allows it too, so when Buddy can't open a screen itself it asks for one: launch
 * waits for it on a card (BuddyCore.handOff), and open, which nobody waits for, leaves a notification.
 */
final class Foreground {
    private Foreground() {
    }

    /** Nothing was opened: the message says why, for the agent. */
    static final class NotStarted extends Exception {
        NotStarted(String why) {
            super(why);
        }
    }

    /** Can Buddy open a screen by itself now? (any thread) */
    static boolean direct() {
        ScreenLayer s = BuddyCore.get().screen();
        return s != null && s.local() || Screen.foreground != null;
    }

    /**
     * Starts it now if Buddy can open a screen by itself; false: it can't, and nothing was started. Throws what Android
     * throws (no app for it). Not on the main thread.
     */
    static boolean start(Context c, Intent i) throws InterruptedException {
        final AtomicReference<Object> got = new AtomicReference<>();
        final CountDownLatch done = new CountDownLatch(1);
        BuddyCore.get().runOnMain(() -> {
            try {
                if (direct()) { // (looked at here, where Buddy's screens come and go)
                    startedAt = SystemClock.elapsedRealtime();
                    c.startActivity(i);
                    got.set(true);
                }
            } catch (RuntimeException e) {
                got.set(e);
            }
            done.countDown();
        });
        done.await();
        if (got.get() instanceof RuntimeException) throw (RuntimeException) got.get();
        return got.get() != null;
    }

    /**
     * Opens another app's screen for a tool: at once, or on the user's tap, which it waits for. Null once it was started;
     * else nothing was, and this is why, for the agent. what: what the tap does, for the user. chat: the calling chat.
     * Not on the main thread. Throws what Android throws.
     */
    static String launch(Context c, Intent i, String what, String chat) throws Exception {
        return launch(c, i, null, what, chat);
    }

    /** The same. before: what has to be there by then, done just before the start (a file made for a waiting card gets old). */
    static String launch(Context c, Intent i, Callable<?> before, String what, String chat) throws Exception {
        PhoneToolActivity.Job job = new PhoneToolActivity.Job(PhoneToolActivity.START, i, before);
        try {
            String not = launch(c, job, what, chat);
            if (not != null || !job.tap.opened()) return not;
            Object r = job.await(START_SECONDS);
            if (r instanceof Exception) throw (Exception) r;
            return r != null ? null : BuddyCore.NOT_STARTED + "the user left before it opened. Don't try again by yourself; "
                    + "say in your reply what you wanted to do.";
        } finally {
            job.end();
        }
    }

    /** From the tap: a big file for the share sheet is copied first. */
    private static final int START_SECONDS = 300;

    /** The same for a job of PhoneToolActivity's (which the caller ends): null once its screen is opening. */
    static String launch(Context c, PhoneToolActivity.Job job, String what, String chat) throws Exception {
        for (;;) {
            if (direct()) {
                if (job.before != null) job.before.call();
                if (start(c, job.direct(c))) return null;
            }
            if (backSoon()) continue;
            String told = BuddyCore.get().handOff(job, what, chat);
            if (!BuddyCore.GO_AHEAD.equals(told)) return told;
        }
    }

    /** When Buddy last opened a screen itself. */
    private static volatile long startedAt;
    private static final long COVERED_MS = 3000;

    /**
     * The screen Buddy just opened itself covers its own, often only for a moment (the clock takes an alarm and is gone).
     * An agent that sets three alarms at once must not get a card for the second: waits that moment for Buddy's screen
     * to be back.
     */
    private static boolean backSoon() throws InterruptedException {
        while (SystemClock.elapsedRealtime() - startedAt < COVERED_MS) {
            if (direct()) return true;
            Thread.sleep(100);
        }
        return false;
    }

    // ------------------------------------------------------------------ nobody waits for it

    /** Buddy's own screens a notification of open's leads to, by their class. */
    private static final Set<String> NOTICES = ConcurrentHashMap.newKeySet();

    /**
     * Opens a screen nobody waits for (Buddy's own again, after a sign-in in the browser): at once, or from a "Tap to
     * continue" notification that says what the tap does. Any thread.
     */
    static void open(Context c, Intent i, String what) {
        BuddyCore.get().runOnMain(() -> {
            if (direct()) {
                try {
                    c.startActivity(i);
                } catch (RuntimeException e) {
                    Toast.makeText(c, R.string.chat_no_app_for_action, Toast.LENGTH_LONG).show();
                }
                return;
            }
            String screen = i.getComponent() == null ? null : i.getComponent().getClassName();
            if (screen != null) NOTICES.add(screen);
            Triggers.openShown(c, i, what, screen == null ? what : screen);
        });
    }

    /** One of Buddy's screens is in front: a notification that leads to it has nothing left to do (main thread). */
    static void seen(Screen s) {
        String screen = s.getClass().getName();
        if (NOTICES.remove(screen)) Triggers.openDone(s, screen);
    }
}
