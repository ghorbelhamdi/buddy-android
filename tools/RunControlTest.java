package app.buddy.assistant;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * RunControl (pause and Stop) on a computer, run by tools/runcontrol-test.sh, with a fake clock: Stop's refusal lasts
 * its minute, the browser's pause holds the browser's tools and the phone's, resume and Stop release them, a pause with
 * nothing in it ends when the runs do, and one nobody ends runs out after five minutes, stopping what was behind it, also when the phone slept meanwhile.
 * The test's own thread plays the main thread; tool calls that wait run on threads of their own.
 */
public final class RunControlTest {
    static int n, failed;

    /** Time that moves only when the test says, running the work that falls due on the test's thread. */
    static final class FakeClock implements RunControl.Clock {
        private long now = 1_000_000_000L;
        private final List<Object[]> due = new ArrayList<>(); // {Runnable, Long when}
        private final Set<Object> locks = Collections.newSetFromMap(new IdentityHashMap<>());

        @Override
        public synchronized long now() {
            return now;
        }

        @Override
        public synchronized void later(Runnable r, long ms) {
            due.add(new Object[]{r, now + ms});
        }

        @Override
        public synchronized void cancel(Runnable r) {
            due.removeIf(d -> d[0] == r);
        }

        /** Waits until notified: advance notifies after moving the time, and the waiter looks at the time again. */
        @Override
        public void await(Object lock, long ms) throws InterruptedException {
            synchronized (this) {
                locks.add(lock);
            }
            lock.wait();
        }

        /** The phone sleeps for ms: the time goes on, later work stands still and is due that much later. */
        synchronized void sleep(long ms) {
            now += ms;
            for (Object[] d : due) d[1] = (Long) d[1] + ms;
        }

        /** Moves the time on by ms, running what falls due on the way, in order. */
        void advance(long ms) {
            long end;
            synchronized (this) {
                end = now + ms;
            }
            while (true) {
                Object[] next = null;
                synchronized (this) {
                    for (Object[] d : due) if ((Long) d[1] <= end && (next == null || (Long) d[1] < (Long) next[1])) next = d;
                    if (next == null) break;
                    due.remove(next);
                    now = Math.max(now, (Long) next[1]);
                }
                ((Runnable) next[0]).run();
            }
            List<Object> wake;
            synchronized (this) {
                now = end;
                wake = new ArrayList<>(locks);
            }
            for (Object lock : wake) {
                synchronized (lock) {
                    lock.notifyAll();
                }
            }
        }
    }

    /** Counts what RunControl told it, and answers its questions as the test sets them. */
    static final class Events implements RunControl.Listener {
        int paused, browserPaused, ended, resumed, expired, stopped, allowed, pauseStopped, runsEnded;
        int lastNote, lastToast;
        boolean runs, allowBrowser = true;

        @Override
        public boolean mayPauseForBrowser(String key) {
            return allowBrowser;
        }

        @Override
        public boolean runsGoing() {
            return runs;
        }

        @Override
        public void paused(boolean browser, int note, int toast) {
            if (browser) browserPaused++;
            else paused++;
            lastNote = note;
            lastToast = toast;
        }

        @Override
        public void pauseEnded() {
            ended++;
        }

        @Override
        public void resumed() {
            resumed++;
        }

        @Override
        public void expired() {
            expired++;
        }

        @Override
        public void stopped() {
            stopped++;
        }

        @Override
        public void allowed() {
            allowed++;
        }

        @Override
        public void pauseStopped() {
            if (ended == 0 || RunControl.revoked() == null) throw new IllegalStateException("the pause has ended and tools are refused by then");
            pauseStopped++;
        }

        @Override
        public void runsEnded() {
            if (RunControl.paused()) throw new IllegalStateException("the pause has ended by then");
            runsEnded++;
        }
    }

    static final FakeClock clock = new FakeClock();
    static Events events;

    /** A tool call waiting in awaitResume on a thread of its own; its answer once it returns. */
    static final class Call {
        final Thread thread;
        final AtomicReference<String> answer = new AtomicReference<>();
        volatile boolean done;

        Call(String tool, boolean phone) {
            thread = new Thread(() -> {
                try {
                    answer.set(RunControl.awaitResume(tool, phone));
                } catch (InterruptedException e) {
                    answer.set("interrupted");
                }
                done = true;
            });
            thread.setDaemon(true);
            thread.start();
        }

        /** True once the call waits on RunControl's lock (or has returned). */
        boolean waits() throws InterruptedException {
            long until = System.currentTimeMillis() + 5000;
            while (System.currentTimeMillis() < until) {
                if (done) return false;
                Thread.State s = thread.getState();
                if (s == Thread.State.WAITING || s == Thread.State.TIMED_WAITING) return true;
                Thread.sleep(2);
            }
            return false;
        }

        String join() throws InterruptedException {
            thread.join(5000);
            return done ? answer.get() : "still waiting";
        }
    }

    public static void main(String[] args) throws Exception {
        RunControl.setClock(clock);

        fresh("Stop's refusal");
        check("tools allowed at first", RunControl.revoked() == null);
        RunControl.stop();
        check("Stop calls the stop listener once", events.stopped == 1);
        check("Stop refuses", RunControl.revoked() != null && RunControl.revoked().startsWith("The user tapped Stop"));
        clock.advance(RunControl.REVOKE_MS - 1);
        check("still refused just before 60 s", RunControl.revoked() != null);
        clock.advance(1);
        check("allowed again at 60 s", RunControl.revoked() == null);
        RunControl.revoke(RunControl.REVOKE_MS);
        RunControl.allow();
        check("a new message (allow) lifts the refusal", RunControl.revoked() == null);
        check("REVOKE_MS is 60 s", RunControl.REVOKE_MS == 60_000);
        String held = RunControl.awaitResume("tap", true);
        check("not paused, not refused: a call goes ahead", held == null);
        RunControl.stop();
        held = RunControl.awaitResume("browser_open", false);
        check("refused calls get the Stop text", held != null && held.startsWith("The user tapped Stop"));
        RunControl.allow();

        fresh("a call whose app leaves the phone's screen");
        RunControl.pausePhone(1, 2);
        java.util.concurrent.atomic.AtomicBoolean gone = new java.util.concurrent.atomic.AtomicBoolean();
        String[] answer = {"still waiting"};
        Thread waits = new Thread(() -> {
            try {
                answer[0] = RunControl.awaitResume("tap", true, gone::get);
            } catch (InterruptedException ignored) {
            }
        });
        waits.start();
        waits.join(300);
        check("it waits in the pause", waits.isAlive());
        gone.set(true);
        RunControl.lookAgain();
        waits.join(5000);
        check("and no longer once its app goes", !waits.isAlive() && answer[0] == null);
        check("the pause stays for the others", RunControl.paused());
        RunControl.stop();
        check("after Stop it is refused all the same", RunControl.awaitResume("tap", true, gone::get) != null);
        RunControl.allow();

        fresh("the browser's pause");
        RunControl.pauseForBrowser("chat-1");
        check("pauseForBrowser pauses", RunControl.paused() && RunControl.pausedForBrowser());
        check("the listener hears a browser pause", events.browserPaused == 1 && events.paused == 0);
        Call browser = new Call("browser_click", false);
        check("a browser tool waits in it", browser.waits());
        clock.advance(RunControl.WAIT_MS - 1);
        check("still waiting just before 45 s", browser.waits());
        clock.advance(1);
        held = browser.join();
        check("after 45 s awaitResume(tool, false) gives the browser's PAUSED text",
                held != null && held.startsWith("PAUSED: the user is using the background browser")
                        && held.contains("call browser_click again"));
        Call phone = new Call("notifications", true);
        check("a phone tool waits in the browser's pause too", phone.waits());
        RunControl.resume();
        check("resume releases the phone tool", phone.join() == null);
        check("resume ends the pause and says so", !RunControl.paused() && events.ended == 1 && events.resumed == 1);
        check("a browser pause asks for no re-read", RunControl.awaitResume("tap", true) == null);
        RunControl.pauseForBrowser("chat-1");
        browser = new Call("browser_read", false);
        check("waits again in a new pause", browser.waits());
        RunControl.resume();
        check("resume releases the browser tool", browser.join() == null);

        fresh("a listener says no");
        events.allowBrowser = false;
        RunControl.pauseForBrowser("chat-1");
        check("no pause when a listener refuses (a card waits)", !RunControl.paused() && events.browserPaused == 0);

        fresh("the phone's pause");
        check("pausePhone pauses", RunControl.pausePhone(11, 12) && RunControl.paused() && !RunControl.pausedForBrowser());
        check("the listener gets the note and toast", events.paused == 1 && events.lastNote == 11 && events.lastToast == 12);
        check("a second pausePhone is no new pause", !RunControl.pausePhone(13, 13) && events.paused == 1);
        check("a browser tool goes on in the phone's pause", RunControl.awaitResume("browser_open", false) == null);
        phone = new Call("tap", true);
        check("a phone tool waits", phone.waits());
        clock.advance(RunControl.WAIT_MS);
        held = phone.join();
        check("after 45 s the phone's PAUSED text", held != null && held.startsWith("PAUSED: the user paused you to use the phone"));
        RunControl.resume();
        held = RunControl.awaitResume("tap", true);
        check("after the phone's pause, tap first hears SCREEN CHANGED", held != null && held.startsWith("SCREEN CHANGED"));
        check("a tool that doesn't act on the screen goes ahead", RunControl.awaitResume("open_app", true) == null);
        check("read_screen goes ahead", RunControl.awaitResume("read_screen", true) == null);
        // (it may still be held back after that, while another chat uses the screen)
        check("but tap doesn't before the read was made", RunControl.awaitResume("tap", true) != null);
        RunControl.screenRead();
        check("and then tap does too", RunControl.awaitResume("tap", true) == null);
        RunControl.screenChanged();
        check("screenChanged asks for a re-read", RunControl.awaitResume("swipe", true) != null);
        RunControl.allow();
        check("allow drops the re-read", RunControl.awaitResume("swipe", true) == null);

        fresh("the browser's pause, then the phone taken");
        RunControl.pauseForBrowser("chat-1");
        check("pausePhone while paused for the browser is no new pause", !RunControl.pausePhone(1, 1));
        check("but it is the phone's pause now", RunControl.paused() && !RunControl.pausedForBrowser());
        check("so browser tools go on", RunControl.awaitResume("browser_open", false) == null);

        fresh("stopPaused");
        RunControl.pauseForBrowser("chat-1");
        browser = new Call("browser_type", false);
        check("waits", browser.waits());
        RunControl.stopPaused();
        held = browser.join();
        check("stopPaused ends the pause", !RunControl.paused() && events.ended == 1);
        check("the waiting call gets the Stop text, not go ahead", held != null && held.startsWith("The user tapped Stop"));
        check("and tools are refused for 60 s", RunControl.revoked() != null);
        clock.advance(RunControl.REVOKE_MS);
        check("then allowed", RunControl.revoked() == null);
        check("stopPaused is no Stop of everything", events.stopped == 0);
        RunControl.stopPaused();
        check("stopPaused without a pause does nothing", RunControl.revoked() == null);

        fresh("runsEnded");
        RunControl.pauseForBrowser("chat-1");
        phone = new Call("tap", true);
        check("waits", phone.waits());
        RunControl.runsEnded();
        check("runsEnded leaves a pause a call waits in", RunControl.paused());
        RunControl.resume();
        phone.join();
        RunControl.pausePhone(1, 1);
        RunControl.runsEnded();
        check("runsEnded ends a pause nothing waits in", !RunControl.paused() && events.ended == 2);
        check("and refuses nothing", RunControl.revoked() == null && events.stopped == 0);

        fresh("a phone pause runs out");
        check("PAUSE_MAX_MS is 5 min", RunControl.PAUSE_MAX_MS == 5 * 60_000 && RunControl.WAIT_MS == 45_000);
        RunControl.pausePhone(1, 1);
        phone = new Call("tap", true);
        check("a call waits in it", phone.waits());
        clock.advance(RunControl.WAIT_MS);
        check("it got PAUSED", phone.join().startsWith("PAUSED"));
        clock.advance(RunControl.PAUSE_MAX_MS - RunControl.WAIT_MS - 1);
        check("still paused just before 5 min", RunControl.paused() && events.stopped == 0);
        clock.advance(1);
        check("after 5 min the pause expired", events.expired == 1);
        check("and the stop listener was called", events.stopped == 1);
        check("the pause ended", !RunControl.paused() && events.ended == 1);
        check("tools are refused for a minute", RunControl.revoked() != null);
        clock.advance(RunControl.REVOKE_MS);
        check("then allowed", RunControl.revoked() == null);

        fresh("a pause runs out with a call still waiting");
        RunControl.pausePhone(1, 1);
        clock.advance(RunControl.PAUSE_MAX_MS - 10_000);
        phone = new Call("tap", true);
        check("a call waits in it", phone.waits());
        clock.advance(10_000);
        held = phone.join();
        check("the stop listener was called", events.expired == 1 && events.stopped == 1);
        check("the waiting call gets the Stop text", held != null && held.startsWith("The user tapped Stop"));

        fresh("a pause with nothing behind it runs out");
        RunControl.pausePhone(1, 1);
        clock.advance(RunControl.PAUSE_MAX_MS);
        check("it ends quietly", !RunControl.paused() && events.ended == 1);
        check("without Stop", events.expired == 0 && events.stopped == 0 && RunControl.revoked() == null);

        fresh("a pause runs out while a chat runs");
        events.runs = true;
        RunControl.pauseForBrowser("chat-1");
        clock.advance(RunControl.PAUSE_MAX_MS);
        check("the chat is stopped", events.expired == 1 && events.stopped == 1 && RunControl.revoked() != null);

        fresh("the phone sleeps through a pause's end");
        events.runs = true;
        RunControl.pausePhone(1, 1);
        clock.sleep(RunControl.PAUSE_MAX_MS - 1);
        RunControl.checkOverdue();
        check("awake before the end: still paused", RunControl.paused() && events.expired == 0);
        clock.sleep(1);
        RunControl.checkOverdue();
        RunControl.checkOverdue(); // (the screen goes on, then the unlock)
        check("awake after it: it ran out, said once", events.expired == 1);
        clock.advance(0);
        check("and the chat is stopped", !RunControl.paused() && events.stopped == 1 && events.ended == 1);
        clock.advance(2 * RunControl.PAUSE_MAX_MS);
        check("the timer that was behind does nothing more", events.expired == 1 && events.stopped == 1);
        RunControl.pausePhone(1, 1);
        RunControl.checkOverdue();
        check("a new pause has its own five minutes", RunControl.paused());
        RunControl.resume();
        RunControl.checkOverdue();
        check("no pause: nothing", events.expired == 1);
        events.runs = false;
        RunControl.pausePhone(1, 1);
        clock.sleep(RunControl.PAUSE_MAX_MS);
        RunControl.checkOverdue();
        check("with nothing behind it, it ends quietly", !RunControl.paused() && events.expired == 1);

        fresh("a resumed pause doesn't run out later");
        events.runs = true;
        RunControl.pausePhone(1, 1);
        clock.advance(60_000);
        RunControl.resume();
        clock.advance(RunControl.PAUSE_MAX_MS);
        check("no expiry after resume", events.expired == 0 && events.stopped == 0);

        fresh("endPause");
        RunControl.pausePhone(1, 1);
        phone = new Call("tap", true);
        check("waits", phone.waits());
        RunControl.endPause();
        check("endPause (the screen service gone) releases the call", phone.join() == null);
        check("without a resumed note", events.ended == 1 && events.resumed == 0);

        fresh("what a screen in another app is told");
        RunControl.allow();
        check("allow", events.allowed == 1);
        RunControl.stopPaused();
        check("stopPaused without a pause is no news", events.pauseStopped == 0);
        RunControl.pausePhone(1, 1);
        RunControl.stopPaused();
        check("stopPaused in one is, once it has ended", events.pauseStopped == 1 && events.stopped == 0);
        RunControl.allow();
        RunControl.runsEnded();
        check("the end of the runs without a pause", events.runsEnded == 1);
        RunControl.pausePhone(1, 1);
        RunControl.runsEnded();
        check("and with one, once it has ended", events.runsEnded == 2);
        RunControl.pausePhone(1, 1);
        phone = new Call("tap", true);
        check("waits", phone.waits());
        RunControl.runsEnded();
        check("not while a call waits in it", events.runsEnded == 2 && RunControl.paused());
        RunControl.resume();
        phone.join();

        fresh("whose pause it is");
        RunControl.pausePhone(21, 22, "chat-1");
        check("its chat and its note", "chat-1".equals(RunControl.pausedChat()) && RunControl.pauseNote() == 21);
        RunControl.resume();
        check("known for the note that it goes on", "chat-1".equals(RunControl.pausedChat()));
        RunControl.pausePhone(1, 1);
        check("without one it is the chat that works", RunControl.pausedChat() == null);
        RunControl.resume();
        RunControl.pausePhone(1, 1, "chat-1");
        RunControl.resume();
        RunControl.pauseForBrowser("chat-2");
        check("so it is in the browser's", RunControl.pausedChat() == null);

        fresh("only the phone's part ends");
        RunControl.pauseForBrowser("chat-1");
        RunControl.endPhonePause();
        check("the browser's pause stays", RunControl.pausedForBrowser() && events.ended == 0);
        RunControl.pausePhone(1, 1, "chat-1");
        check("taken by the phone", RunControl.paused() && !RunControl.pausedForBrowser());
        RunControl.endPhonePause();
        check("it is the browser's again", RunControl.pausedForBrowser() && events.ended == 0);
        RunControl.resume();
        RunControl.pausePhone(1, 1);
        RunControl.endPhonePause();
        check("one of the phone alone ends", !RunControl.paused() && events.ended == 2);

        fresh("a pause that ran out in the other app");
        RunControl.pauseRanOut();
        check("nothing without a pause", events.expired == 0 && events.stopped == 0);
        RunControl.pausePhone(1, 1);
        RunControl.pauseRanOut();
        check("stops, and says why", events.expired == 1 && events.stopped == 1 && !RunControl.paused() && RunControl.revoked() != null);

        System.out.println(failed == 0 ? "RunControlTest: all " + n + " checks passed" : "RunControlTest: " + failed + " of " + n + " checks FAILED");
        if (failed > 0) System.exit(1);
    }

    /** A new part of the test: nothing paused or refused, and a new listener in place of the last. */
    static void fresh(String part) {
        System.out.println("-- " + part);
        RunControl.endPause();
        RunControl.allow();
        if (events != null) RunControl.removeListener(events);
        events = new Events();
        RunControl.addListener(events);
    }

    static void check(String what, boolean ok) {
        n++;
        if (!ok) {
            failed++;
            System.out.println("FAIL: " + what);
        }
    }
}
