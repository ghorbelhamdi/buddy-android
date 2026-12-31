package app.buddy.assistant;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Scheduled tasks: a chat's "Schedule" (Chat options) sends its saved message into the chat at a time of day, on the
 * days picked, as if the user typed it: same agent, same chat options, the same approval cards. An exact alarm when
 * Android allows Buddy one, otherwise an inexact one (a few minutes late at most, usually); set again at boot, after
 * an update and when the clock or time zone changes.
 *
 * At its time the task starts, also with the phone locked: the background browser and Linux tools work without the
 * screen, and a partial wake lock lets the run finish with the screen off. Only when the agent needs the screen while
 * the phone is locked does the run wait (see awaitUnlock): a notification asks the user to unlock (with "Wake the
 * phone for this task" the screen comes on too, see WakeActivity), and after an hour without that the run stops.
 * An agent that isn't signed in, or Buddy's service being off while Phone control is on, skips the task with a
 * notification. Other chats at work, and their cards, don't hold it up; its own chat does, and what it really shares
 * with another (see holdFor, and awaitTurn for the phone's screen). How long it waits is in DueTasks, which keeps what
 * waits over a restart too.
 * Main thread, except awaitUnlock and awaitTurn (a phone tool's thread).
 *
 * A schedule can also start on events instead of, or as well as, times (see Events): the charger, Wi-Fi, a Bluetooth
 * device, the first unlock of the day. Those runs take the same way, within a daily cap and 10 minutes apart.
 *
 * The agent can schedule messages to itself too (schedule_message, see agentTool): "check the price again tomorrow at
 * 9". Each is sent once, into its own chat, and runs like a scheduled task; the chat lists them above its composer,
 * where the user can cancel them.
 */
public final class Schedules extends BroadcastReceiver {
    /** A message the agent scheduled for itself in a chat: sent once, at its time. */
    static final class Later {
        final String id;
        final long at;
        final String text;
        /** A plain reminder: at its time the user gets it as a notification, and the agent doesn't run. */
        boolean remind;
        /** The run may end without a notification when there's no news (see ChatHub, QUIET). */
        boolean quiet;

        Later(String id, long at, String text) {
            this.id = id;
            this.at = at;
            this.text = text;
        }

        JSONObject toJson() {
            try {
                return new JSONObject().put("id", id).put("at", at).put("text", text).put("remind", remind).put("quiet", quiet);
            } catch (Exception e) {
                return new JSONObject();
            }
        }

        static Later of(JSONObject o) {
            if (o == null || o.optString("id").isEmpty() || o.optLong("at") <= 0 || o.optString("text").trim().isEmpty()) return null;
            Later l = new Later(o.optString("id"), o.optLong("at"), o.optString("text"));
            l.remind = o.optBoolean("remind");
            l.quiet = o.optBoolean("quiet");
            return l;
        }
    }

    /** A chat's schedule: when, and what to send. */
    static final class Plan {
        /** Days of the week as bits (1 << (Calendar.DAY_OF_WEEK - 1)), Sunday first. */
        static final int EVERY_DAY = 0x7F, WEEKDAYS = 0x3E;
        /** The times of day it runs, as minutes after midnight (the phone's time), earliest first; at least one. */
        int[] minutes = {9 * 60};
        int days = EVERY_DAY;
        /** The message, sent as the user's own. */
        String text = "";
        /**
         * Wake the phone for this task: when the run needs the screen while the phone sleeps, the screen comes on, and
         * a lock screen without a PIN, pattern or fingerprint goes (see WakeActivity). A background chat's comes on
         * only where its hidden screen sleeps with the phone's, and stays locked. Off unless the user turns it on.
         */
        boolean wake;
        /** Only tell the user when there's news: the agent can end a run without a notification (see ChatHub, QUIET). */
        boolean quiet;
        /** Paused on the Scheduled page: kept, but doesn't run. */
        boolean paused;
        /** It runs at its times (minutes, days); off for a schedule that only starts on events. */
        boolean timed = true;
        /** The events that start it too (Events.ALL), in no order. */
        final java.util.Set<String> events = new java.util.LinkedHashSet<>();
        /** Wi-Fi connected: only this network's name ("" any); Bluetooth: only this device's address ("" any), its name. */
        String wifi = "", bt = "", btName = "";
        /** First unlock of the day: only one from this time on counts (minutes after midnight; 0: any, see FirstUnlock). */
        int unlockFrom = 0;
        /** Runs from events a day at most. */
        int cap = Events.CAP_DEFAULT;

        Plan copy() {
            Plan p = new Plan();
            p.minutes = minutes.clone();
            p.days = days;
            p.text = text;
            p.wake = wake;
            p.quiet = quiet;
            p.paused = paused;
            p.timed = timed;
            p.events.addAll(events);
            p.wifi = wifi;
            p.bt = bt;
            p.btName = btName;
            p.unlockFrom = unlockFrom;
            p.cap = cap;
            return p;
        }

        JSONObject toJson() {
            try {
                // "minute" (the first time) is what versions before several times read
                return new JSONObject().put("minute", minutes[0]).put("minutes", new org.json.JSONArray(minutes))
                        .put("days", days).put("text", text).put("wake", wake).put("quiet", quiet).put("paused", paused)
                        .put("timed", timed).put("events", new org.json.JSONArray(events)).put("wifi", wifi).put("bt", bt)
                        .put("bt_name", btName).put("unlock_from", unlockFrom).put("cap", cap);
            } catch (Exception e) {
                return new JSONObject();
            }
        }

        static Plan of(JSONObject o) {
            if (o == null || o.optString("text").trim().isEmpty()) return null;
            Plan p = new Plan();
            p.timed = o.optBoolean("timed", true);
            org.json.JSONArray ev = o.optJSONArray("events");
            for (int i = 0; ev != null && i < ev.length(); i++) {
                if (java.util.Arrays.asList(Events.ALL).contains(ev.optString(i))) p.events.add(ev.optString(i));
            }
            if (p.timed && (o.optInt("days") & EVERY_DAY) == 0 || !p.timed && p.events.isEmpty()) return null;
            p.wifi = o.optString("wifi");
            p.bt = o.optString("bt");
            p.btName = o.optString("bt_name", p.bt);
            p.unlockFrom = Math.max(0, Math.min(24 * 60 - 1, o.optInt("unlock_from")));
            p.cap = Math.max(Events.CAP_MIN, Math.min(Events.CAP_MAX, o.optInt("cap", Events.CAP_DEFAULT)));
            org.json.JSONArray ms = o.optJSONArray("minutes");
            int[] in = new int[ms == null || ms.length() == 0 ? 1 : ms.length()];
            if (ms == null || ms.length() == 0) in[0] = o.optInt("minute");
            else for (int i = 0; i < in.length; i++) in[i] = ms.optInt(i);
            p.minutes = tidy(in);
            p.days = o.optInt("days") & EVERY_DAY;
            if (p.days == 0) p.days = EVERY_DAY; // (an events-only schedule: what its times would be if switched on)
            p.text = o.optString("text");
            p.wake = o.optBoolean("wake");
            p.quiet = o.optBoolean("quiet");
            p.paused = o.optBoolean("paused");
            if (!Events.NAMED_WIFI && !p.wifi.isEmpty()) { // (from the full Buddy's backup)
                p.wifi = "";
                // kept but paused: it was never meant to run on every network
                if (p.events.contains(Events.WIFI_ON)) p.paused = true;
            }
            return p;
        }

        /** Times in range, earliest first, each once. */
        static int[] tidy(int[] in) {
            java.util.TreeSet<Integer> t = new java.util.TreeSet<>();
            for (int m : in) t.add(Math.max(0, Math.min(24 * 60 - 1, m)));
            int[] out = new int[t.size()];
            int i = 0;
            for (int m : t) out[i++] = m;
            return out;
        }

        boolean on(int dayOfWeek) {
            return (days & (1 << (dayOfWeek - 1))) != 0;
        }

        /** The first time after this moment (wall clock), or 0 with no days picked or no times at all. */
        long next(long after) {
            if (!timed) return 0;
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(after);
            for (int i = 0; i < 8; i++) {
                if (on(c.get(Calendar.DAY_OF_WEEK))) {
                    for (int minute : minutes) { // earliest first
                        c.set(Calendar.HOUR_OF_DAY, minute / 60); // each day again: a clock change can move it
                        c.set(Calendar.MINUTE, minute % 60);
                        c.set(Calendar.SECOND, 0);
                        c.set(Calendar.MILLISECOND, 0);
                        if (c.getTimeInMillis() > after) return c.getTimeInMillis();
                    }
                }
                c.add(Calendar.DAY_OF_YEAR, 1);
            }
            return 0;
        }

        /** The times of day in the user's format ("14:00", "9:00 AM, 2:00 PM"). */
        String time(Context c) {
            StringBuilder b = new StringBuilder();
            for (int minute : minutes) b.append(b.length() > 0 ? ", " : "").append(time(c, minute));
            return b.toString();
        }

        static String time(Context c, int minute) {
            Calendar t = Calendar.getInstance();
            t.set(Calendar.HOUR_OF_DAY, minute / 60);
            t.set(Calendar.MINUTE, minute % 60);
            return android.text.format.DateFormat.getTimeFormat(c).format(t.getTime());
        }

        /** Its times, then its events: "Every day at 14:00 · Charger connected". */
        String summary(Context c) {
            if (events.isEmpty()) return times(c);
            String ev = Events.summary(c, this);
            return timed ? times(c) + " · " + ev : ev;
        }

        /** "Every day at 14:00", "Weekdays at 14:00", "Mon, Thu at 14:00". */
        String times(Context c) {
            if (days == EVERY_DAY) return c.getString(R.string.schedule_summary_daily, time(c));
            if (days == WEEKDAYS) return c.getString(R.string.schedule_summary_weekdays, time(c));
            String[] names = new java.text.DateFormatSymbols(Ui.locale(c)).getShortWeekdays();
            StringBuilder b = new StringBuilder();
            for (int d : week()) if (on(d)) b.append(b.length() > 0 ? ", " : "").append(names[d]);
            return c.getString(R.string.schedule_summary_days, b.toString(), time(c));
        }

        /** For the agent: "every day at 14:00", "when the charger is connected", in English like its instructions. */
        String english() {
            StringBuilder w = new StringBuilder();
            for (String k : Events.ALL) {
                if (events.contains(k)) w.append(w.length() == 0 ? "when " : " or when ").append(Events.english(this, k));
            }
            if (!timed) return w.toString();
            return w.length() == 0 ? englishTimes() : englishTimes() + ", and " + w;
        }

        private String englishTimes() {
            StringBuilder t = new StringBuilder(" at ");
            for (int i = 0; i < minutes.length; i++) {
                t.append(i == 0 ? "" : i == minutes.length - 1 ? " and " : ", ")
                        .append(String.format(java.util.Locale.ROOT, "%02d:%02d", minutes[i] / 60, minutes[i] % 60));
            }
            String at = t.toString();
            if (days == EVERY_DAY) return "every day" + at;
            if (days == WEEKDAYS) return "on weekdays" + at;
            String[] names = new java.text.DateFormatSymbols(java.util.Locale.ENGLISH).getShortWeekdays();
            StringBuilder b = new StringBuilder("on ");
            for (int d = Calendar.SUNDAY; d <= Calendar.SATURDAY; d++) if (on(d)) b.append(b.length() > 3 ? ", " : "").append(names[d]);
            return b + at;
        }
    }

    /** The days of the week in the order of the user's calendar (Calendar.DAY_OF_WEEK values). */
    static int[] week() {
        int first = Calendar.getInstance().getFirstDayOfWeek();
        int[] out = new int[7];
        for (int i = 0; i < 7; i++) out[i] = (first - 1 + i) % 7 + 1;
        return out;
    }

    static final String ACTION_FIRE = "app.buddy.assistant.SCHEDULE";
    private static final String CHANNEL = "schedules", TAG = "schedule";
    /** How long a run waits for the user to unlock, or for another chat to leave the screen, before giving up. */
    private static final long WAIT_MS = 3600_000L, LOOK_MS = 30_000L, SOON_MS = 3000L, UNLOCK_WAIT_MS = 45_000L,
            LOOK_WAKE_MS = 10_000L;
    private static final Handler main = new Handler(Looper.getMainLooper());
    /** Tasks whose time came and that wait, from listen on. Main thread. */
    private static final DueTasks waiting = new DueTasks();
    /** Chats in a scheduled task's run (the phone tools look them up from their own threads). */
    private static final Set<String> running = ConcurrentHashMap.newKeySet();
    /** Runs waiting for the user to unlock, by chat id: until when (elapsedRealtime). */
    private static final Map<String, Long> needScreen = new ConcurrentHashMap<>();
    /** Runs waiting for another chat to leave the phone's screen, by chat id: how long already. */
    private static final Map<String, ScreenTurn.Wait> needTurn = new ConcurrentHashMap<>();
    private static PowerManager.WakeLock wake, lookWake;
    private static Context app;
    private static boolean pumping;

    @Override
    public void onReceive(Context c, Intent i) {
        if (!ACTION_FIRE.equals(i.getAction())) return;
        BuddyCore.get().keepRunning(); // (an exact alarm may start a foreground service, and the run may wait its turn)
        if (Edition.ON_DEMAND_SERVICE && i.getBooleanExtra("auto", false)) autoWake(c.getApplicationContext(), i.getStringExtra("id"));
        else if (i.getBooleanExtra("auto", false)) ChatHub.get(c.getApplicationContext()).autoWake(i.getStringExtra("id"));
        else if (i.hasExtra("later")) fireLater(c.getApplicationContext(), i.getStringExtra("id"), i.getStringExtra("later"));
        else fire(c.getApplicationContext(), i.getStringExtra("id"), i.getLongExtra("at", 0));
    }

    /** Boot, an update of Buddy, a clock or time zone change, exact alarms allowed: every chat's alarm is set again. */
    public static final class Boot extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            BuddyCore.get().keepRunning();
            sync(c.getApplicationContext());
            // what runs in the Linux by now looks there again, and SSH sessions start without Buddy
            if (Intent.ACTION_TIMEZONE_CHANGED.equals(i.getAction())) new Thread(() -> {
                if (Linux.installed(c)) LinuxZone.follow(Linux.root(c));
            }, "linux-zone").start();
        }
    }

    // ---------------------------------------------------------------- alarms

    /** Sets every scheduled chat's next alarm (main thread). */
    static void sync(Context c) {
        for (Sessions.Session s : new ArrayList<>(ChatHub.get(c).sessions.all)) {
            if (s.schedule != null) set(c, s);
            for (Later l : s.later) setLater(c, s, l); // one whose time passed while the phone was off comes at once
            if (s.autoWaitAt > 0) Auto.arm(c, s); // a chat set to Auto that waits for a free agent
        }
    }

    /** Sets the chat's next alarm, or cancels it when the chat has no schedule. */
    static void set(Context c, Sessions.Session s) {
        set(c, s, System.currentTimeMillis());
        if (Edition.ON_DEMAND_SERVICE) Events.hold(c, null); // (set, removed, paused or resumed: its events may be too)
    }

    private static void set(Context c, Sessions.Session s, long after) {
        long at = s.schedule == null || s.schedule.paused ? 0 : s.schedule.next(after);
        // the clock was set back, or the phone went west: this time of today had its run already
        if (at != 0 && DueTasks.slot(at).equals(due(c).getString(RAN + s.id, null))) at = s.schedule.next(at);
        if (at == 0 && s.schedule != null && !s.schedule.paused) {
            // no time of its own (a plan of events only): no alarm, but a run an event started still waits its turn
            c.getSystemService(AlarmManager.class).cancel(alarm(c, s.id, 0));
            return;
        }
        if (at == 0) {
            cancel(c, s.id);
            return;
        }
        setAlarm(c, at, alarm(c, s.id, at));
    }

    static void setAlarm(Context c, long at, PendingIntent pi) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (exact(c)) {
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
                return;
            } catch (SecurityException ignored) { // taken back meanwhile: the inexact one below
            }
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
    }

    /** The chat's alarm goes (its schedule was removed, or the chat deleted), and whatever of it waited. */
    static void cancel(Context c, String id) {
        c.getSystemService(AlarmManager.class).cancel(alarm(c, id, 0));
        drop(c, id);
        due(c).edit().remove(RAN + id).apply();
        if (Edition.ON_DEMAND_SERVICE) CoreService.release(c, CoreService.Why.SCHEDULE, id);
        clearNotice(c, id);
    }

    /** A chat goes: its schedule's alarm, and those of the messages its agent scheduled. */
    static void cancelAll(Context c, Sessions.Session s) {
        cancel(c, s.id);
        for (Later l : s.later) cancelLater(c, s, l);
        Auto.cancel(c, s.id);
        if (Edition.ON_DEMAND_SERVICE) Events.hold(c, s);
    }

    private static void setLater(Context c, Sessions.Session s, Later l) {
        setAlarm(c, l.at, laterAlarm(c, s.id, l.id));
    }

    private static void cancelLater(Context c, Sessions.Session s, Later l) {
        c.getSystemService(AlarmManager.class).cancel(laterAlarm(c, s.id, l.id));
        drop(c, s.id + "/" + l.id);
        if (Edition.ON_DEMAND_SERVICE) CoreService.release(c, CoreService.Why.SCHEDULE, s.id + "/" + l.id);
    }

    private static PendingIntent laterAlarm(Context c, String chat, String later) {
        Intent i = new Intent(c, Schedules.class).setAction(ACTION_FIRE).setData(Uri.parse("buddy-later:" + chat + "/" + later))
                .putExtra("id", chat).putExtra("later", later);
        return PendingIntent.getBroadcast(c, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** The user cancels one of the agent's scheduled messages (main thread). */
    static void cancelLater(Context c, Sessions.Session s, String id) {
        for (Later l : new ArrayList<>(s.later)) {
            if (!l.id.equals(id)) continue;
            cancelLater(c, s, l);
            s.later.remove(l);
            ChatHub.get(c).sessions.save(s);
            ChatHub.get(c).changed();
        }
    }

    private static PendingIntent alarm(Context c, String id, long at) {
        // one alarm per chat: told apart by its data, which the extras don't do
        Intent i = new Intent(c, Schedules.class).setAction(ACTION_FIRE).setData(Uri.parse("buddy-schedule:" + id))
                .putExtra("id", id).putExtra("at", at);
        return PendingIntent.getBroadcast(c, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** May Buddy set exact alarms? (Android 12+ asks the user; without, the alarm may come a few minutes late.) */
    static boolean exact(Context c) {
        return android.os.Build.VERSION.SDK_INT < 31 || c.getSystemService(AlarmManager.class).canScheduleExactAlarms();
    }

    /** A moment as the user reads it: weekday and time ("Tue 14:00"). */
    static String when(Context c, long at) {
        return android.text.format.DateUtils.formatDateTime(c, at, android.text.format.DateUtils.FORMAT_SHOW_WEEKDAY
                | android.text.format.DateUtils.FORMAT_ABBREV_WEEKDAY | android.text.format.DateUtils.FORMAT_SHOW_TIME);
    }

    // ------------------------------------------------------------------- runs

    /** A chat's time came: its next alarm is set at once, then the task starts, or waits until Buddy is free. */
    private static void fire(Context c, String id, long at) {
        Sessions.Session s = ChatHub.get(c).sessions.find(id);
        if (s == null || s.schedule == null) { // deleted meanwhile
            c.getSystemService(AlarmManager.class).cancel(alarm(c, String.valueOf(id), 0));
            return;
        }
        long now = System.currentTimeMillis();
        // an earlier time of this chat may still wait (several times a day): one run does for both
        enqueue(c, s, id, at > 0 ? at : now, null);
        if (at > 0) due(c).edit().putString(RAN + id, DueTasks.slot(at)).apply();
        set(c, s, Math.max(now, at)); // never this same time again
        lookSoon();
    }

    /** A task is due: it waits here until pump starts it, written down in case Buddy ends before that. */
    private static void enqueue(Context c, Sessions.Session s, String key, long at, String event) {
        listen(c);
        waiting.add(key, at, event, System.currentTimeMillis());
        save(c);
        if (Edition.ON_DEMAND_SERVICE) hold(c, s, key);
    }

    /** It waits no more: it starts now, or never. */
    private static void drop(Context c, String key) {
        listen(c); // (what was written down is read first, or this would write it away)
        if (waiting.remove(key)) save(c);
    }

    /** At once, not when Android gets to it: a task that is starting must not start again after a crash. */
    private static void save(Context c) {
        Set<String> now = waiting.save();
        android.content.SharedPreferences p = due(c);
        if (!now.equals(p.getStringSet("chats", new java.util.HashSet<>()))) p.edit().putStringSet("chats", now).commit();
    }

    /** Buddy Code: its service runs from a task's time on, until the task starts (its run holds it then) or is given up. */
    private static void hold(Context c, Sessions.Session s, String key) {
        CoreService.need(c, CoreService.Why.SCHEDULE, key, c.getString(R.string.core_why_schedule, s.label()));
    }

    /** In due: a chat's last time of day that came (DueTasks.slot). */
    private static final String RAN = "ran ";

    /** What waits (DueTasks.save); a message the agent scheduled isn't here, it stays in its chat until it is sent. */
    private static android.content.SharedPreferences due(Context c) {
        return c.getSharedPreferences("due_tasks", Context.MODE_PRIVATE);
    }

    /** Buddy Code: the service refused before runs now, so what waited for it starts, with its full wait again. */
    static void serviceReady(Context c) {
        listen(c);
        again();
        lookSoon();
        for (String key : CoreService.holders(CoreService.Why.SCHEDULE)) if (key.startsWith(AUTO)) autoWake(c, key.substring(AUTO.length()));
    }

    /** What waits only until the user opened Buddy (its notice asked them to) isn't given up for that. */
    private static void again() {
        for (String key : waiting.keys()) waiting.get(key).since = System.currentTimeMillis();
    }

    private static final String AUTO = "auto ";

    /** Buddy Code: a chat on Auto tries again, once the service may run (its run holds it from there). */
    private static void autoWake(Context c, String id) {
        Sessions.Session s = ChatHub.get(c).sessions.find(id);
        if (s != null && s.autoWaitAt > 0) hold(c, s, AUTO + id);
        if (s != null && CoreService.denied()) return; // (it goes on waiting: see serviceReady)
        ChatHub.get(c).autoWake(id);
        CoreService.release(c, CoreService.Why.SCHEDULE, AUTO + id);
    }

    /** Does this chat's task wait for its turn? Main thread. */
    static boolean waits(String chat) {
        return waiting.has(chat);
    }

    /** The Scheduled page's Run now: the chat's task starts as at its time (or waits, as it would then). */
    static void runNow(Context c, Sessions.Session s) {
        if (s.schedule == null || waiting.has(s.id)) return;
        enqueue(c, s, s.id, System.currentTimeMillis(), null);
        pump(); // (at once: who asked is told whether it started)
    }

    /**
     * An event this chat's schedule waits for happened (see Events; main thread): its run starts, or waits as a
     * scheduled one does. Not past the chat's cap for today, nor within 10 minutes of the last event that came for it.
     */
    static boolean fireEvent(Context c, Sessions.Session s, String english) {
        if (s.schedule == null || s.schedule.paused || waiting.has(s.id)) return false;
        if (!Events.allowed(c, s)) return false;
        Events.tried(c, s.id);
        enqueue(c, s, s.id, System.currentTimeMillis(), english);
        lookSoon();
        return true; // (taken: it runs, or waits its turn)
    }

    /** Pause or resume a chat's schedule. */
    static void setPaused(Context c, Sessions.Session s, boolean paused) {
        if (s.schedule == null) return;
        s.schedule.paused = paused;
        ChatHub.get(c).sessions.save(s);
        set(c, s);
        ChatHub.get(c).changed();
    }

    /** A message the agent scheduled came due: it starts, or waits as a task does (keyed "chat/message"). */
    private static void fireLater(Context c, String chat, String id) {
        Sessions.Session s = ChatHub.get(c).sessions.find(chat);
        Later l = s == null ? null : later(s, id);
        if (l == null) return; // cancelled or deleted meanwhile
        if (l.remind) { // a plain reminder: the user gets it, the agent doesn't run
            ChatHub hub = ChatHub.get(c);
            s.later.remove(l);
            hub.sessions.save(s);
            hub.note(s, Kind.STEP, c.getString(R.string.schedule_reminder_line, l.text));
            notice(c, s, c.getString(R.string.schedule_reminder_title), l.text);
            return;
        }
        enqueue(c, s, chat + "/" + id, l.at, null);
        lookSoon();
    }

    private static Later later(Sessions.Session s, String id) {
        for (Later l : s.later) if (l.id.equals(id)) return l;
        return null;
    }

    private static final DueTasks.Looks looks = new DueTasks.Looks(new DueTasks.Main() {
        @Override
        public void post(Runnable r, long ms) {
            main.postDelayed(r, ms);
        }

        @Override
        public void cancel(Runnable r) {
            main.removeCallbacks(r);
        }
    }, Schedules::pump);

    /**
     * Something may let a task start: pump looks once the main thread is through with what it has. The phone stays awake
     * for that, and for a team's leader about to carry on: the alarm or the run that kept it so may be over by then.
     */
    private static void lookSoon() {
        if (waiting.isEmpty()) return;
        if (lookWake == null) {
            lookWake = app.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "buddy:schedule-look");
            lookWake.setReferenceCounted(false);
        }
        lookWake.acquire(LOOK_WAKE_MS);
        looks.soon();
    }

    /** Starts what waits, skips what can't run, gives up on what waited too long. */
    private static void pump() {
        if (pumping || app == null) return;
        pumping = true;
        try {
            if (Edition.ON_DEMAND_SERVICE && CoreService.denied()) return; // (serviceReady comes back here)
            ChatHub hub = ChatHub.get(app);
            boolean soon = false; // (a chat's run is over but for its last seconds: see atWork)
            for (String key : waiting.keys()) {
                DueTasks.Task t = waiting.get(key);
                int slash = key.indexOf('/');
                Sessions.Session s = hub.sessions.find(slash < 0 ? key : key.substring(0, slash));
                Later l = s == null || slash < 0 ? null : later(s, key.substring(slash + 1));
                if (t == null || s == null || (slash < 0 ? s.schedule == null : l == null)) {
                    drop(app, key);
                    if (Edition.ON_DEMAND_SERVICE) CoreService.release(app, CoreService.Why.SCHEDULE, key);
                    continue;
                }
                // (an agent or model picked while the chat worked: this is its next message, so it goes there)
                if (!s.nextAgent.isEmpty() && !atWork(hub, s)) hub.switchNow(s, false);
                String agent = Models.next(s).agent; // (the picked one also while the chat still works)
                String skip = SetupState.signedIn(app, agent) ? null : app.getString(R.string.rules_log_not_signed_in, Account.nameOf(agent));
                if (skip == null) {
                    DueTasks.Hold hold = holdFor(hub, s);
                    DueTasks.Look look = DueTasks.look(t, hold, System.currentTimeMillis(), SystemClock.elapsedRealtime());
                    if (look == DueTasks.Look.WAIT) {
                        soon |= hold == DueTasks.Hold.CHAT && !s.running;
                        continue;
                    }
                    if (look == DueTasks.Look.GIVE_UP) skip = whyNot(hold);
                }
                drop(app, key); // (before it starts: whatever happens now, it doesn't start twice)
                if (Edition.ON_DEMAND_SERVICE) CoreService.release(app, CoreService.Why.SCHEDULE, key); // (its run holds it now)
                if (l != null) {
                    s.later.remove(l); // sent once, whatever happens now
                    hub.sessions.save(s);
                    hub.changed();
                }
                if (skip != null) notice(app, s, app.getString(R.string.schedule_skipped_title, s.label()), skip);
                else start(s, l, t);
            }
            if (waiting.isEmpty()) looks.stop();
            else looks.again(soon ? SOON_MS : LOOK_MS);
        } finally {
            pumping = false;
        }
    }

    /** What this chat's task has to wait for now. Other chats at work and cards waiting for the user are no reason. */
    private static DueTasks.Hold holdFor(ChatHub hub, Sessions.Session s) {
        if (atWork(hub, s)) return DueTasks.Hold.CHAT;
        if (SetupState.aside()) return DueTasks.Hold.PAUSE; // off for an app the user has open: back once they leave it
        if (noScreen(app)) return DueTasks.Hold.SERVICE; // its screen is how the agent works
        if (RunControl.paused() || RunControl.revoked() != null) return DueTasks.Hold.PAUSE;
        if (AgentUpdates.updating(s.backend)) return DueTasks.Hold.SHARED;
        boolean onPhone = onPhone(s);
        for (Sessions.Session o : new ArrayList<>(hub.sessions.all)) {
            if (o == s || !o.running) continue;
            // the engine answers one chat at a time and keeps one chat's text read: two in turns would both read all
            // of theirs again for every step. A chat whose card waits for the user isn't using it
            if (onPhone && onPhone(o) && !BuddyCore.get().cards().waitingIn(o)) return DueTasks.Hold.SHARED;
            if (memoryLow()) return DueTasks.Hold.SHARED; // one agent more, and Android may end the one at work
        }
        return !onPhone && !online() ? DueTasks.Hold.OFFLINE : DueTasks.Hold.NONE;
    }

    /** The chat itself works, or its team does, or its leader is about to carry on (Team.carryOnSoon). */
    private static boolean atWork(ChatHub hub, Sessions.Session s) {
        if (s.running || s.carrySoonUntil > SystemClock.elapsedRealtime() || outlived(s.id)) return true;
        for (Sessions.Session h : Team.all(hub, s.id)) if (h.running) return true;
        return false;
    }

    /**
     * Is a run of this chat still going that Buddy doesn't count: one from before Buddy restarted, or one just ending?
     * It would refuse the message (buddy-run looks at the same file), and the task would be lost.
     */
    private static boolean outlived(String chat) {
        String path = "root/.buddy/sessions/" + chat + "/pid";
        java.io.File f = new java.io.File(Linux.root(app), path);
        // (from before the phone's own restart: that number is some other process's now)
        if (f.lastModified() < System.currentTimeMillis() - SystemClock.elapsedRealtime()) return false;
        try {
            String pid = new String(LinuxPath.read(Linux.root(app), path, 200), java.nio.charset.StandardCharsets.UTF_8).trim().split(" ")[0];
            return pid.matches("[0-9]+") && new java.io.File("/proc/" + pid).exists();
        } catch (java.io.IOException e) { // (none, or it ended just now)
            return false;
        }
    }

    private static boolean onPhone(Sessions.Session s) {
        Providers.P p = Providers.of(Models.effective(s));
        return p != null && OnPhone.ID.equals(p.id);
    }

    private static boolean memoryLow() {
        android.app.ActivityManager.MemoryInfo m = new android.app.ActivityManager.MemoryInfo();
        app.getSystemService(android.app.ActivityManager.class).getMemoryInfo(m);
        return m.lowMemory;
    }

    /** Why a task that waited is skipped, as it is. */
    private static String whyNot(DueTasks.Hold hold) {
        switch (hold) {
            case SERVICE: return SetupState.accessText(app, FullFeatures.ACCESS_LOG);
            case OFFLINE: return app.getString(R.string.schedule_skip_offline);
            default: return app.getString(R.string.schedule_skip_day);
        }
    }

    /**
     * Another chat at work, a pause, Stop's minute, a card waiting for the user or no internet: a chat on Auto waits to
     * send its message again, as notification rules' runs do (occupied). Scheduled tasks wait for less (see holdFor).
     */
    static boolean busy(ChatHub hub) {
        return occupied(hub) || !online();
    }

    /**
     * Phone control is on but Buddy's accessibility service isn't connected: runs are refused or skipped, as they
     * were before chats could work without it. With Phone control off they go ahead without the screen.
     */
    static boolean noScreen(Context c) {
        return Prefs.accessWanted(c) && BuddyCore.get().localScreen() == null;
    }

    static boolean occupied(ChatHub hub) {
        return hub.runningCount() > 0 || Team.aboutToCarryOn(hub) || BuddyCore.get().cards().confirming()
                || RunControl.paused() || RunControl.revoked() != null;
    }

    private static void start(Sessions.Session s, Later l, DueTasks.Task due) {
        String event = due.event;
        String text = l != null ? l.text : s.schedule.text;
        boolean locked = Triggers.locked(app);
        StringBuilder prompt = new StringBuilder(l != null
                ? "[BUDDY_SCHEDULED] Earlier in this chat you scheduled the message below for " + english(l.at)
                + " (schedule_message), and Buddy sent it now: the user may not be watching. Do what it says; approval "
                + "cards still wait for them.\n"
                : event != null ? "[BUDDY_SCHEDULED] The user set this chat to send the message below when " + event
                + ", and that just happened, so Buddy sent it now on its own: they may not be watching. Do it as if they "
                + "had just typed it; approval cards still wait for them.\n"
                : "[BUDDY_SCHEDULED] The user set this chat to send the message below " + s.schedule.english()
                + ", and Buddy sent it now on its own: they may not be watching. Do it as if they had just typed it; "
                + "approval cards still wait for them.\n");
        if (due.late(System.currentTimeMillis())) {
            prompt.append("It is late: it was due ").append(english(due.at)).append(" and had to wait until now.\n");
        }
        if (locked && Hidden.on(app, s.id)) {
            // this chat works on a screen of its own: the lock doesn't stop its phone tools (issue #35: told
            // otherwise, the agent gave up without trying)
            prompt.append("The phone is locked right now, but this chat works in the background, on a screen of its ")
                    .append("own: the phone tools work there as usual. Only an approval or a question waits for the user.\n");
        } else if (locked) {
            prompt.append(Edition.screenReady() ? "The phone is locked right now. The background browser and Linux tools work as usual; a "
                    + "phone tool that needs the screen asks the user to unlock and waits for them, so use the "
                    + "screen only when the task needs it.\n"
                    : "The phone is locked right now. The background browser and Linux tools work as usual; a question, an "
                    + "approval, and what opens on the user's screen (the camera, the share sheet) wait for them.\n");
        }
        boolean quiet = l != null ? l.quiet : s.schedule.quiet;
        if (quiet) {
            prompt.append("Only tell the user when there's news: if this run finds nothing they need to hear about ")
                    .append("(nothing new or changed, nothing they must do), end your last reply with the line ")
                    .append(ChatHub.QUIET).append(", and Buddy won't notify them. Leave it out whenever there's news, ")
                    .append("a problem, or something for them to do.\n");
        }
        prompt.append('\n').append(text);
        String err = ChatHub.get(app).sendScheduled(s, text, prompt.toString(), l != null);
        if (err != null) {
            notice(app, s, app.getString(R.string.schedule_skipped_title, s.label()), err);
            return;
        }
        s.quietRun = quiet;
        if (event != null) Events.ran(app, s.id); // counts toward the chat's cap for today
        clearNotice(app, s.id);
        running.add(s.id);
        holdWake();
    }

    /** Is there a network to reach the agent's model? */
    static boolean online() {
        try {
            ConnectivityManager cm = app.getSystemService(ConnectivityManager.class);
            NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
            return nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Exception e) {
            return true;
        }
    }

    /** Runs that ended let the wake lock go, and maybe a waiting task start. */
    private static final ChatHub.Listener hubListener = new ChatHub.Listener() {
        @Override
        public void onChatsChanged() {
            // (not at once: Auto may be about to hand this chat's message on, and others hear of its end after this. First
            // here, so that the phone is kept awake for it before the ended run lets go below)
            lookSoon();
            if (!running.isEmpty()) {
                ChatHub hub = ChatHub.get(app);
                for (String id : new ArrayList<>(running)) {
                    Sessions.Session s = hub.sessions.find(id);
                    // (or its leader's turn is over and its team isn't done: the run goes on, see Team.carryOn)
                    if (s != null && ((s.running && s.scheduledRun) || s.carryScheduled)) continue;
                    running.remove(id);
                    needTurn.remove(id);
                    if (needScreen.remove(id) != null) clearNotice(app, id);
                }
                if (running.isEmpty()) {
                    releaseWake();
                    wakeOver();
                }
            }
        }

        @Override
        public void onMessage(Sessions.Session ses, Sessions.Msg msg) {
        }
    };

    private static void listen(Context c) {
        if (app != null) return;
        app = c.getApplicationContext();
        waiting.load(due(app).getStringSet("chats", new java.util.HashSet<>()), System.currentTimeMillis());
        ChatHub.get(app).addListener(hubListener);
    }

    /** The service started (after boot, an update, or being switched on): alarms are set again (main thread). */
    static void serviceStarted(Context c) {
        listen(c);
        sync(c);
        if (Edition.ON_DEMAND_SERVICE) {
            again();
            for (String key : waiting.keys()) {
                Sessions.Session s = ChatHub.get(c).sessions.find(key);
                if (s != null) hold(c, s, key);
            }
        }
        lookSoon(); // what still waited when Buddy ended
    }

    // --------------------------------------------------- the screen while locked

    /**
     * A phone tool that needs the screen was called while the phone is locked (a phone tool's thread). In a scheduled
     * task's run, the user is asked to unlock with a notification and the tool waits a little for that: null once
     * they have (the tool goes on), otherwise what the agent is told. Null too outside such runs, where the tools say
     * the phone is locked as before.
     */
    static String awaitUnlock(Context c, String chat, String tool) throws InterruptedException {
        if (chat == null || !running.contains(chat) || !Triggers.locked(c)) return null;
        long now = SystemClock.elapsedRealtime();
        Long until = needScreen.get(chat);
        if (until == null) {
            needScreen.put(chat, until = now + WAIT_MS);
            final long end = System.currentTimeMillis() + WAIT_MS;
            main.post(() -> {
                Sessions.Session s = ChatHub.get(c).sessions.find(chat);
                if (s != null && needScreen.containsKey(chat)) {
                    FullFeatures full = Edition.full();
                    if (full != null && s.schedule != null && s.schedule.wake) full.wakeForTask(c);
                    notice(c, s, c.getString(R.string.schedule_screen_title),
                            c.getString(R.string.schedule_screen_text, s.label(), android.text.format.DateFormat.getTimeFormat(c)
                                    .format(new java.util.Date(end))));
                }
            });
        }
        long stop = Math.min(until, now + UNLOCK_WAIT_MS);
        while (Triggers.locked(c) && SystemClock.elapsedRealtime() < stop) {
            Thread.sleep(1000);
            main.post(() -> ChatHub.get(c).onToolActivity(chat)); // waiting for the user isn't the agent hanging
        }
        if (!Triggers.locked(c)) {
            needScreen.remove(chat);
            main.post(() -> {
                clearNotice(c, chat);
                wakeOver(); // still over the screen the agent is about to use
            });
            return null;
        }
        if (SystemClock.elapsedRealtime() < until) {
            return "LOCKED: this is a scheduled task and the phone is locked, so the screen can't be used. Buddy asked "
                    + "the user to unlock it. Nothing was done. Call " + tool + " again to keep waiting for them, or "
                    + "finish what you can without the screen.";
        }
        main.post(() -> { // an hour without the user
            if (needScreen.remove(chat) != null) stopRun(c, chat, R.string.schedule_skip_screen);
        });
        return "STOPPED: the phone stayed locked for an hour, so this scheduled task is stopped. Don't call any more tools.";
    }

    /**
     * A step on the phone's own screen (a phone tool's thread), by a chat or a session outside Buddy (key). When a
     * scheduled task's run is one of the two that want the screen, the one that comes second waits a little for the
     * other (ScreenTurn): null when it may go on, and then ScreenTurn.done follows; otherwise what the agent is told, or
     * OVER once over says that its app left this screen.
     */
    static String awaitTurn(BuddyCore c, String key, String tool, java.util.function.BooleanSupplier over) throws InterruptedException {
        if (key == null) return null; // (Buddy's own run of a routine, which the user just started)
        String chat = McpServer.CALLER_CHAT.get();
        ChatHub hub = ChatHub.get(c);
        java.util.function.Predicate<String> works = k -> {
            Sessions.Session o = hub.sessions.find(k);
            return o == null ? OutsideSessions.outside(k) : o.running;
        };
        long stop = SystemClock.elapsedRealtime() + UNLOCK_WAIT_MS, waited = 0;
        while (true) {
            if (McpServer.over(McpServer.CALLER_RUN.get())) return "STOPPED: this run is over. Nothing was done.";
            if (over.getAsBoolean()) return OVER;
            boolean scheduled = chat != null && running.contains(chat);
            // (another chat's card shows over the screen, where nothing may be tapped until it is answered)
            boolean covered = scheduled && c.cards().ownsNotices() && c.cards().confirming();
            if (!covered && ScreenTurn.take(key, scheduled, SystemClock.elapsedRealtime(), works)) {
                if (chat != null) needTurn.remove(chat);
                return null;
            }
            long now = SystemClock.elapsedRealtime();
            if (scheduled) waited = needTurn.computeIfAbsent(chat, k -> new ScreenTurn.Wait()).held(now);
            if (now >= stop || waited >= WAIT_MS) break;
            Thread.sleep(1000);
            main.post(() -> hub.onToolActivity(chat)); // waiting for the other chat isn't the agent hanging
        }
        if (chat == null || !needTurn.containsKey(chat)) {
            return "BUSY: a scheduled task in another chat is using the phone's screen. Nothing was done. Call " + tool
                    + " again to keep waiting for it, or finish what you can without the screen.";
        }
        if (waited < WAIT_MS) {
            return "BUSY: another chat is using the phone's screen, or its question covers it. Nothing was done. Call " + tool
                    + " again to keep waiting for it, or finish what you can without the screen.";
        }
        main.post(() -> {
            if (needTurn.remove(chat) != null) stopRun(c, chat, R.string.schedule_skip_turn);
        });
        return "STOPPED: another chat used the phone's screen for an hour, so this scheduled task is stopped. Don't call any more tools.";
    }

    /** awaitTurn's answer when it isn't the phone's screen any more that the step is for: no turn was taken. */
    static final String OVER = "OVER";

    /** A run that waited an hour for something in vain stops, and says so once. */
    private static void stopRun(Context c, String chat, int why) {
        Sessions.Session s = ChatHub.get(c).sessions.find(chat);
        if (s == null) return;
        s.scheduledRun = false; // this notification instead of the usual one at the end
        ChatHub.get(c).stop(s);
        notice(c, s, c.getString(R.string.schedule_stopped_title, s.label()), c.getString(why));
    }

    // ---------------------------------------------------------- notifications

    /** One notification per chat, opening it: waiting for the screen, skipped or stopped. */
    private static void notice(Context c, Sessions.Session s, String title, String text) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, c.getString(R.string.schedule_channel),
                NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(c, s.id.hashCode(), new Intent(c, ChatActivity.class)
                        .putExtra("id", s.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build();
        try {
            nm.notify(TAG, s.id.hashCode(), n);
        } catch (SecurityException ignored) { // notifications off
        }
    }

    private static void clearNotice(Context c, String id) {
        c.getSystemService(NotificationManager.class).cancel(TAG, id.hashCode());
    }

    // ------------------------------------------------ the agent's own messages

    private static final int MAX_LATER = 10;
    private static final long MAX_AHEAD_MS = 30 * 24 * 3600_000L;

    /**
     * schedule_message, list_scheduled and cancel_scheduled, from a phone tool's thread: what the agent is told. The
     * chat's list changes on the main thread.
     */
    static String agentTool(Context c, String chat, String name, JSONObject a) throws Exception {
        if (chat == null) return "Only in Buddy's own chats.";
        if (Triggers.othersRun(chat)) return "Not available in a notification rule's run.";
        java.util.concurrent.FutureTask<String> t = new java.util.concurrent.FutureTask<>(() -> {
            Sessions.Session s = ChatHub.get(c).sessions.find(chat);
            if (s == null) return "This chat is gone.";
            listen(c);
            switch (name) {
                case "schedule_message": return scheduleMessage(c, s, a);
                case "cancel_scheduled": {
                    Later l = later(s, a.optString("id"));
                    if (l == null) return "No scheduled message " + a.optString("id") + " in this chat. " + list(s);
                    cancelLater(c, s, l.id);
                    return "Cancelled " + l.id + ".";
                }
                default: return list(s);
            }
        });
        main.post(t);
        return t.get();
    }

    private static String scheduleMessage(Context c, Sessions.Session s, JSONObject a) {
        String text = a.optString("message").trim();
        if (text.isEmpty()) return "Give the message to send.";
        long now = System.currentTimeMillis(), at;
        String when = a.optString("at").trim();
        if (a.has("in_minutes")) {
            at = now + Math.max(1, a.optLong("in_minutes")) * 60_000L;
        } else if (!when.isEmpty()) {
            at = parse(when, now);
            if (at <= 0) return "Couldn't read at=\"" + when + "\": use \"2026-10-28 09:00\" or \"09:00\" (the phone's time).";
        } else {
            return "Give in_minutes or at.";
        }
        if (at <= now) return "That time has passed: it's " + english(now) + " now.";
        if (at - now > MAX_AHEAD_MS) return "At most 30 days ahead.";
        if (s.later.size() >= MAX_LATER) return "This chat has " + MAX_LATER + " scheduled messages already. " + list(s);
        Later l = new Later(java.util.UUID.randomUUID().toString().substring(0, 6), at, text);
        l.remind = a.optBoolean("remind");
        l.quiet = a.optBoolean("quiet");
        int i = 0;
        while (i < s.later.size() && s.later.get(i).at <= at) i++;
        s.later.add(i, l);
        ChatHub.get(c).sessions.save(s);
        setLater(c, s, l);
        ChatHub.get(c).changed();
        return "Scheduled " + l.id + " for " + english(at) + (l.remind ? ". It's a reminder: Buddy shows it to the user "
                + "then as a notification, without running you." : ". Buddy sends it into this chat then, as a new message "
                + "to you, also with the phone locked; the user sees it above the chat and can cancel it.")
                + (exact(c) ? "" : " Android allows Buddy no exact alarms, so it may come a few minutes late.");
    }

    private static String list(Sessions.Session s) {
        if (s.later.isEmpty()) return "No scheduled messages in this chat.";
        StringBuilder b = new StringBuilder("Scheduled in this chat:");
        for (Later l : s.later) b.append("\n").append(l.id).append(": ").append(english(l.at)).append(": ").append(l.text);
        return b.toString();
    }

    /** "2026-10-28 09:00", "2026-10-28T09:00" or "09:00" (the next one), the phone's time; 0 if unreadable. */
    private static long parse(String s, long now) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?:(\\d{4})-(\\d{1,2})-(\\d{1,2})[ T])?(\\d{1,2}):(\\d{2})(?::\\d{2})?").matcher(s);
        if (!m.matches()) return 0;
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        c.setLenient(false);
        try {
            if (m.group(1) != null) c.set(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) - 1, Integer.parseInt(m.group(3)));
            c.set(Calendar.HOUR_OF_DAY, Integer.parseInt(m.group(4)));
            c.set(Calendar.MINUTE, Integer.parseInt(m.group(5)));
            c.set(Calendar.SECOND, 0);
            c.set(Calendar.MILLISECOND, 0);
            if (m.group(1) == null && c.getTimeInMillis() <= now) c.add(Calendar.DAY_OF_YEAR, 1);
            return c.getTimeInMillis();
        } catch (Exception e) {
            return 0;
        }
    }

    /** For the agent: "Tue 2026-10-28 09:00", the phone's time. */
    static String english(long at) {
        return new java.text.SimpleDateFormat("EEE yyyy-MM-dd HH:mm", java.util.Locale.ENGLISH).format(new java.util.Date(at));
    }

    // ---------------------------------------------------------------- helpers

    /** The screen that woke the phone for a task goes: the run ended, or the user unlocked. */
    private static void wakeOver() {
        FullFeatures full = Edition.full();
        if (full != null) full.wakeOver();
    }

    /**
     * A scheduled run goes on in a turn its team's leader began by itself (see Team.carryOn): running still, as after
     * the task was sent, so it waits for an unlock where it needs the screen and holds the phone awake.
     */
    static void carriedOn(Context c, Sessions.Session s) {
        running.add(s.id);
        holdWake();
    }

    /** The run keeps working with the screen off; an hour's wait for the user fits in, with time to finish. */
    private static void holdWake() {
        if (wake == null) {
            wake = app.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "buddy:schedule");
            wake.setReferenceCounted(false);
        }
        wake.acquire(WAIT_MS + 30 * 60_000L);
    }

    private static void releaseWake() {
        if (wake != null && wake.isHeld()) wake.release();
    }

    /** The chat's first message of the user's, to offer as the schedule's message (or ""). */
    static String firstMessage(Sessions.Session s) {
        List<Sessions.Msg> ms = s.messages;
        for (Sessions.Msg m : ms) if (m.kind == Kind.USER && !m.text.trim().isEmpty()) return m.text.trim();
        return "";
    }
}
