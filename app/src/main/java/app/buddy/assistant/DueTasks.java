package app.buddy.assistant;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Scheduled tasks whose time came and that haven't started yet (see Schedules): each once, however often it came due
 * meanwhile, and what each waits for. Written down as they change, so a restart of Buddy loses none and starts none twice.
 *
 * Plain Java with nothing of Android in it, so tools/due-tasks-test.sh runs it on a computer. Main thread.
 */
final class DueTasks {
    /** What a task waits for now. */
    enum Hold {
        /** Nothing: it starts. */
        NONE,
        /** Its own chat, or that chat's team, works. */
        CHAT,
        /** Phone control is on, but its service isn't connected (Buddy may have just started). */
        SERVICE,
        /** The user's pause, or the minute after Stop. */
        PAUSE,
        /** What this task itself needs is taken: the one on-phone engine, its agent (being updated), the phone's memory. */
        SHARED,
        /** No internet, and its model needs it. */
        OFFLINE
    }

    enum Look { START, WAIT, GIVE_UP }

    static final long SERVICE_MS = 60_000L, OFFLINE_MS = 3600_000L, DAY_MS = 24 * 3600_000L, LATE_MS = 10 * 60_000L;

    static final class Task {
        /** Its time, and when it began to wait (the wall clock, which a restart keeps). */
        long at, since;
        /** The event that started it, for the agent ("the charger is connected"), or null. */
        String event;
        private Hold hold = Hold.NONE;
        private long holdSince;

        /** It couldn't start at its time: the agent is told, or "check the 9:00 train" would pass for the train of now. */
        boolean late(long now) {
            return now - at >= LATE_MS;
        }
    }

    /** The main thread's work: a Handler on the phone, a list in the test. */
    interface Main {
        void post(Runnable r, long ms);

        void cancel(Runnable r);
    }

    /**
     * When to look at what waits: never inside the change that calls for it, but as the main thread's last work so far.
     * What the end of a run set going comes first then: Auto handing the message on, the user's added notes, and
     * everyone else hearing of that end. One look at a time.
     */
    static final class Looks {
        private final Main main;
        private final Runnable look, tick = this::soon;

        Looks(Main main, Runnable look) {
            this.main = main;
            this.look = look;
        }

        /** Behind all that is posted by now, also when a look was already on its way. */
        void soon() {
            main.cancel(look);
            main.post(look, 0);
        }

        /** Again after ms, for what ends without a word. */
        void again(long ms) {
            stop();
            main.post(tick, ms);
        }

        void stop() {
            main.cancel(tick);
        }
    }

    /** By chat id, or "chat/message" for a message the agent scheduled (saved in its chat, so not here). */
    private final Map<String, Task> tasks = new LinkedHashMap<>();

    /** Its time came. One that still waits stays one task, with this newest time. */
    void add(String key, long at, String event, long now) {
        Task t = tasks.get(key);
        if (t == null) tasks.put(key, t = new Task());
        t.at = at;
        t.since = now;
        if (event != null) t.event = event;
    }

    Task get(String key) {
        return tasks.get(key);
    }

    boolean has(String key) {
        return tasks.containsKey(key);
    }

    boolean isEmpty() {
        return tasks.isEmpty();
    }

    boolean remove(String key) {
        return tasks.remove(key) != null;
    }

    List<String> keys() {
        return new ArrayList<>(tasks.keySet());
    }

    /**
     * Does it start now? A busy chat, a pause and the like end by themselves, so a task waits for them, but not past a
     * day: then it is old news, also when nothing holds it any more (Buddy was off for days). No internet is given up after an hour: nothing says when it ends, and Buddy Code's
     * service would run on for it. now: the wall clock; up: elapsedRealtime.
     */
    static Look look(Task t, Hold hold, long now, long up) {
        if (now - t.since >= DAY_MS) return Look.GIVE_UP;
        if (hold == Hold.NONE) return Look.START;
        if (t.hold != hold) {
            t.hold = hold;
            t.holdSince = up;
        }
        if (hold == Hold.SERVICE && up - t.holdSince >= SERVICE_MS || hold == Hold.OFFLINE && up - t.holdSince >= OFFLINE_MS) return Look.GIVE_UP;
        return Look.WAIT;
    }

    // ---------------------------------------------------------------- kept over a restart

    Set<String> save() {
        Set<String> out = new TreeSet<>();
        for (Map.Entry<String, Task> e : tasks.entrySet()) {
            if (e.getKey().indexOf('/') >= 0) continue;
            Task t = e.getValue();
            out.add(e.getKey() + "\t" + t.at + "\t" + t.since + "\t" + (t.event == null ? "" : t.event));
        }
        return out;
    }

    /** What save wrote. A chat's id alone is Buddy Code's at 3.0.0, which didn't write down when it was due. */
    void load(Collection<String> saved, long now) {
        for (String line : new TreeSet<>(saved)) {
            String[] f = line.split("\t", 4);
            if (tasks.containsKey(f[0])) continue;
            Task t = new Task();
            t.at = t.since = now;
            try {
                if (f.length == 4) {
                    t.at = Long.parseLong(f[1]);
                    t.since = Long.parseLong(f[2]);
                    if (!f[3].isEmpty()) t.event = f[3];
                }
            } catch (NumberFormatException e) {
                continue;
            }
            tasks.put(f[0], t);
        }
    }

    /**
     * A time of day as the user's clock shows it: the clock set back, or a time zone further west, brings the same one
     * again, and a task that ran at it doesn't run a second time.
     */
    static String slot(long at) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date(at));
    }
}
