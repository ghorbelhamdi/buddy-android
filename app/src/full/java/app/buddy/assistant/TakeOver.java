package app.buddy.assistant;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The user has a background chat's app on their own screen: they took it over (the team's Screens tab), or opened that
 * app themselves, which moves its task off the hidden screen. The chat is paused meanwhile, not failed: its next screen
 * step waits here (hold) until the user gives the screen back, says something for it, or stops it in that app. The app
 * moves by its task id (am display move-stack, through the helper), both ways: a relaunch would open the user's own
 * copy of the app instead of the one the agent opened by a deep link, and it keeps the agent's page (measured: an
 * Airbnb listing two screens deep, there and back).
 */
final class TakeOver {
    private TakeOver() {
    }

    static final class State {
        final String chat, name;
        final int task;
        final long since = SystemClock.elapsedRealtime();
        /** When the user decided (or 0 while they haven't). */
        volatile long endedAt;
        /** When the one-minute card shows (again: More time). */
        long remindAt = since + 60_000;
        /** null while the user has it; "back" or "stop" once they decided. */
        volatile String outcome;
        /** What the user typed for the chat, given with the screen. */
        volatile String note = "";

        State(String chat, String name, int task) {
            this.chat = chat;
            this.name = name;
            this.task = task;
        }
    }

    private static final Map<String, State> taken = new ConcurrentHashMap<>();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static ScheduledExecutorService watch;
    /** Per chat: the task last seen in front on its hidden screen, to notice that very task arriving on the user's. */
    private static final Map<String, Integer> lastTask = new ConcurrentHashMap<>();
    /** Per chat: the app last seen there, so the task list is only read again when it changed (or now and then). */
    private static final Map<String, String> lastApp = new ConcurrentHashMap<>();
    private static final Map<String, Long> lastRead = new ConcurrentHashMap<>();
    /** Per chat: when it was given back; a moment after, the window lists may still show the app on the user's screen. */
    private static final Map<String, Long> backAt = new ConcurrentHashMap<>();
    /** Per chat: an outcome its agent hasn't heard yet (no step of it waited when the user decided). */
    private static final Map<String, State> unheard = new ConcurrentHashMap<>();
    /** Chats being taken over or given back right now (a second tap does nothing). */
    static final java.util.Set<String> BUSY = ConcurrentHashMap.newKeySet();
    private static View bar;
    private static String barChat;

    static boolean active(String chat) {
        return chat != null && taken.containsKey(chat);
    }

    static State of(String chat) {
        return chat == null ? null : taken.get(chat);
    }

    /** A name for the chat as the user knows it: its member name in a team, else its title. */
    private static String nameOf(Context c, String chat) {
        Sessions.Session s = ChatHub.get(c).sessions.find(chat);
        if (s == null) return "";
        if (!s.parent.isEmpty() && !s.title.isEmpty()) return s.title;
        return s.title.isEmpty() ? c.getString(R.string.app_name) : s.title;
    }

    // ------------------------------------------------------------------ moving

    /**
     * The window manager's list, only its display and top-level task lines (a whole dump can pass the helper's 200 KB;
     * the dump lists every task a second time, deeper in, and that listing came under another display's heading).
     */
    private static final String TASKS = "dumpsys activity activities | grep -E '^Display #|^  \\* Task\\{'";

    /** Each display's standard tasks, front first: {display, task, its app's uid or -1, 1 for a small
     * floating window (a video)}; null when that isn't known. */
    private static java.util.List<int[]> tasks(Context c, boolean start) throws Background.Unavailable {
        String[] r = start ? Background.exec(c, TASKS, 20) : Background.execIfRunning(c, TASKS, 20);
        if (r == null) return null;
        java.util.List<int[]> out = new java.util.ArrayList<>();
        if (!r[1].contains("Display #")) return null; // (Android didn't say: not "no app is open")
        int display = -1;
        Pattern dm = Pattern.compile("^Display #(\\d+)"), tm = Pattern.compile("^  \\* Task\\{\\S+ #(\\d+) type=standard(?: A=(\\d+):)?");
        for (String line : r[1].split("\n")) {
            Matcher d = dm.matcher(line);
            if (d.find()) {
                display = Integer.parseInt(d.group(1));
                continue;
            }
            Matcher m = tm.matcher(line);
            if (m.find() && display >= 0) {
                int id = Integer.parseInt(m.group(1));
                boolean seen = false;
                for (int[] x : out) seen |= x[1] == id;
                if (!seen) out.add(new int[]{display, id, m.group(2) == null ? -1 : Integer.parseInt(m.group(2)),
                        line.contains(" mode=pinned") ? 1 : 0});
            }
        }
        return out;
    }

    /** The front app's task on the user's screen, or -1 (none, or not known). */
    static int frontTask(Context c) {
        try {
            java.util.List<int[]> l = tasks(c, false);
            if (l != null) for (int[] x : l) if (x[0] == Display.DEFAULT_DISPLAY && x[3] == 0) return x[1];
        } catch (Background.Unavailable ignored) {
        }
        return -1;
    }

    private static int topTask(Context c, int display) throws Background.Unavailable {
        java.util.List<int[]> l = tasks(c, true);
        if (l != null) for (int[] x : l) if (x[0] == display) return x[1];
        return -1;
    }

    private static int displayOfTask(java.util.List<int[]> l, int task) {
        if (l != null) for (int[] x : l) if (x[1] == task) return x[0];
        return -1;
    }

    /** Null once the task is on that display (read back, not taken from the command's word), else why not. */
    private static String move(Context c, int task, int display) throws Background.Unavailable {
        String[] r = Background.exec(c, "am display move-stack " + task + " " + display + " 2>&1", 20);
        for (int i = 0; i < 6; i++) {
            if (displayOfTask(tasks(c, true), task) == display) return null;
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                break;
            }
        }
        String said = r[1].trim();
        return said.isEmpty() ? "the app didn't move (exit " + r[0].trim() + ")" : said;
    }

    /** The task in front on that hidden display to the user's screen (for "Show on my screen"): its id, -1 when none moved. */
    static int moveToUser(Context c, int display) throws Background.Unavailable {
        if (display == Display.DEFAULT_DISPLAY) return -1;
        int task = topTask(c, display);
        return task >= 0 && move(c, task, Display.DEFAULT_DISPLAY) == null ? task : -1;
    }

    /**
     * An agent's app from the user's screen to a hidden display (ScreenReturn): that task, or when it isn't known (-1) the
     * front one of that app. Null once it is there, or when it isn't on the user's screen any more (closed meanwhile), else
     * why not.
     */
    static String moveFromUser(Context c, int task, String app, int display) throws Background.Unavailable {
        java.util.List<int[]> l = tasks(c, true);
        if (l == null) return c.getString(R.string.background_back_busy); // (not known: not "closed")
        if (task < 0 && app != null) {
            int uid = -1;
            try {
                uid = c.getPackageManager().getPackageUid(app, 0);
            } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
            }
            for (int[] x : l) if (task < 0 && uid >= 0 && x[0] == Display.DEFAULT_DISPLAY && x[2] == uid) task = x[1];
        }
        if (task < 0 || displayOfTask(l, task) != Display.DEFAULT_DISPLAY) return null;
        String err = move(c, task, display);
        if (err == null) return null;
        try {
            Thread.sleep(1500); // (a slow phone: it may still arrive, and closing its display then would end the app)
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return displayOfTask(tasks(c, true), task) == display ? null : err;
    }

    /** As below, through the connected service; without one, nothing happens (null). */
    static String take(String chat) {
        BuddyService svc = BuddyService.get();
        return svc == null ? null : take(svc, chat);
    }

    /** Take over: the chat's app to the user's screen, the chat paused. Null when done, else why not. Not the main thread. */
    static String take(BuddyService svc, String chat) {
        if (active(chat) || !BUSY.add(chat)) return null;
        try {
            int d = Background.displayOf(chat);
            if (d == Display.DEFAULT_DISPLAY) return svc.getString(R.string.takeover_nothing);
            int task = topTask(svc, d);
            if (task < 0) return svc.getString(R.string.takeover_nothing);
            String err = move(svc, task, Display.DEFAULT_DISPLAY);
            if (err != null) return err;
            Sessions.Session s = ChatHub.get(svc).sessions.find(chat);
            // a member that isn't at work just hands its app over: nothing of it waits, nothing to give back
            // (its hidden screen, now empty, goes too: else it stays listed with nothing on it; its next work makes one)
            if (s != null && s.running) started(svc, new State(chat, nameOf(svc, chat), task));
            else Background.close(svc, chat);
            return null;
        } catch (Background.Unavailable e) {
            return e.getMessage();
        } finally {
            BUSY.remove(chat);
        }
    }

    private static void started(BuddyService svc, State s) {
        if (taken.putIfAbsent(s.chat, s) != null) return; // (one per chat: a step may already wait on the first)
        HiddenMute.check(svc); // on the user's screen, the app is heard again
        main.post(() -> {
            showBar(svc, s);
            ChatHub.get(svc).changed();
        });
        watch();
    }

    /** As below, through the connected service; without one, nothing happens (null). */
    static String giveBack(String chat, String note) {
        BuddyService svc = BuddyService.get();
        return svc == null ? null : giveBack(svc, chat, note);
    }

    /** Give it back: the app to the chat's hidden screen, the chat goes on (with what the user typed, if anything). */
    static String giveBack(BuddyService svc, String chat, String note) {
        State s = taken.get(chat);
        if (s == null || !BUSY.add(chat)) return null;
        String err = null;
        boolean still = false;
        try {
            int d = Background.display(svc, chat); // (made again if it went meanwhile)
            err = move(svc, s.task, d);
            if (err != null) still = displayOfTask(tasks(svc, false), s.task) == Display.DEFAULT_DISPLAY;
        } catch (Background.Unavailable e) {
            err = e.getMessage();
            still = true;
        } finally {
            BUSY.remove(chat);
        }
        if (still) { // the app is still on the user's screen: the chat stays paused (the bar again, to try once more)
            s.remindAt = SystemClock.elapsedRealtime() + 60_000;
            main.post(() -> showBar(svc, s));
            return err;
        }
        backAt.put(chat, SystemClock.elapsedRealtime());
        s.note = note == null ? "" : note.trim();
        end(svc, s, "back");
        HiddenMute.check(svc);
        return err;
    }

    /** Stop it here: the app stays with the user, and the chat is told to stop working in it. */
    static void stop(BuddyService svc, String chat) {
        State s = taken.get(chat);
        if (s != null) end(svc, s, "stop");
    }

    private static void end(BuddyService svc, State s, String outcome) {
        s.endedAt = SystemClock.elapsedRealtime();
        // (the task the user had isn't the chat's to watch for any more: after Stop it here it stays with the user, and
        // look() saw it there and took the chat over again)
        lastTask.remove(s.chat);
        lastApp.remove(s.chat);
        if (outcome != null) unheard.put(s.chat, s); // (until a step of it hears it: hold)
        taken.remove(s.chat);
        s.outcome = outcome == null ? "gone" : outcome;
        if (outcome == null) { // its run ended meanwhile: nothing to tell, only the bar goes
            main.post(() -> {
                if (s.chat.equals(barChat)) barForOthers(svc);
                ChatHub.get(svc).changed();
            });
            return;
        }
        long secs = (SystemClock.elapsedRealtime() - s.since) / 1000;
        main.post(() -> {
            if (s.chat.equals(barChat)) barForOthers(svc);
            ChatHub hub = ChatHub.get(svc);
            Sessions.Session ses = hub.sessions.find(s.chat);
            if (ses != null) hub.add(ses, Kind.NOTE, "back".equals(outcome)
                    ? svc.getString(R.string.takeover_note_back, duration(secs)) : svc.getString(R.string.takeover_note_stopped));
            hub.changed();
        });
    }

    /** One bar at a time: when its chat's take-over ends, another still taken over gets it, else it goes. */
    private static void barForOthers(BuddyService svc) {
        hideBar(svc);
        for (State o : taken.values()) {
            showBar(svc, o);
            return;
        }
    }

    /** "Show on my screen" for a chat taken over: it works on the user's screen from now on, nothing is held. */
    static void release(BuddyService svc, String chat) {
        State s = taken.get(chat);
        if (s != null) end(svc, s, null);
        unheard.remove(chat);
    }

    /** The chat's hidden screen went: an outcome it never heard isn't for a later run. */
    static void closed(String chat) {
        unheard.remove(chat);
        lastTask.remove(chat);
        lastApp.remove(chat);
    }

    private static String duration(long secs) {
        return secs < 60 ? secs + " s" : (secs / 60) + ":" + String.format(java.util.Locale.ROOT, "%02d", secs % 60);
    }

    // ------------------------------------------------------------------ the chat's side

    /**
     * A screen step of a chat whose app the user has: waits until they decide, then what the step answers instead of
     * running (the agent reads the screen anew after). Null when the chat isn't taken over.
     */
    static String hold(String chat, java.util.function.BooleanSupplier gone) throws InterruptedException {
        State s = taken.get(chat);
        if (s == null) s = unheard.get(chat); // decided while it was between steps: its next step hears it
        if (s == null) return null;
        long until = SystemClock.elapsedRealtime() + 8 * 60_000; // (agents give a phone tool call 10 minutes)
        while (s.outcome == null) {
            if (gone != null && gone.getAsBoolean()) return "Nothing was done.";
            if (SystemClock.elapsedRealtime() > until) {
                return "Nothing was done: the user still has your app on their own screen (they took it over). Wait for "
                        + "them: call read_screen again, which waits until they give it back. Don't open the app again.";
            }
            Thread.sleep(400);
        }
        unheard.remove(chat, s);
        long secs = ((s.endedAt > 0 ? s.endedAt : SystemClock.elapsedRealtime()) - s.since) / 1000;
        if ("gone".equals(s.outcome)) return "Nothing was done.";
        if ("stop".equals(s.outcome)) {
            return "Nothing was done. The user took the app you were using onto their own screen and asked you to stop "
                    + "working in it: don't open it again. Finish with what you have and say what is left undone.";
        }
        return "Nothing was done: the user had your app on their own screen for " + duration(secs) + " and gave it back. "
                + "The app may show something else now: read the screen again, then carry on with your task."
                + (s.note.isEmpty() ? "" : "\n" + Untrusted.MARK + " The user said, as they gave it back: " + s.note);
    }

    // ------------------------------------------------------------------ the user opened the app themselves

    private static synchronized void watch() {
        if (watch != null) return;
        watch = Executors.newSingleThreadScheduledExecutor();
        watch.scheduleWithFixedDelay(() -> {
            try {
                BuddyService svc = BuddyService.get(); // (asked each time: it goes and comes back, see Aside)
                if (svc != null) look(svc);
            } catch (Throwable ignored) {
            }
        }, 2, 2, TimeUnit.SECONDS);
    }

    /** Started with the first hidden screen of a chat (Background.display). */
    static void watchFrom(Context c) {
        watch();
    }

    /** The service is there again (main thread): the bar went with the one before, and a chat may still wait for its app. */
    static void connected(BuddyService svc) {
        if (!taken.isEmpty()) barForOthers(svc);
    }

    private static String appIn(List<AccessibilityWindowInfo> ws, boolean activeOnly) {
        AccessibilityWindowInfo top = null;
        if (ws != null) for (AccessibilityWindowInfo w : ws) {
            if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
            if (activeOnly && !w.isActive()) continue;
            if (top == null || w.getLayer() > top.getLayer()) top = w;
        }
        AccessibilityNodeInfo r = top == null ? null : top.getRoot();
        return r == null || r.getPackageName() == null ? null : r.getPackageName().toString();
    }

    /**
     * Every two seconds while chats have hidden screens: a chat at work whose hidden screen lost its app while the
     * user's screen now shows that same app had it taken away (the user opened it, and Android moved the chat's task
     * over): taken over from here on, so the chat waits instead of finding an empty screen and failing.
     */
    private static void look(BuddyService svc) throws Exception {
        if (taken.isEmpty() && Background.hiddenChats().isEmpty()) return; // (nothing to watch: no window lists asked for)
        android.util.SparseArray<List<AccessibilityWindowInfo>> all = svc.getWindowsOnAllDisplays();
        ChatHub hub = ChatHub.get(svc);
        long now = SystemClock.elapsedRealtime();
        java.util.List<int[]> list = null; // (the task list: read at most once a round, and only when needed)
        for (String chat : Background.hiddenChats()) {
            if (active(chat) || BUSY.contains(chat) || OutsideSessions.outside(chat)) continue;
            Sessions.Session s = hub.sessions.find(chat);
            if (s == null || !s.running) {
                lastApp.remove(chat);
                lastTask.remove(chat);
                unheard.remove(chat); // (a run that ended has nobody left to tell)
                continue;
            }
            int d = Background.displayOf(chat);
            if (d == Display.DEFAULT_DISPLAY) continue; // (its hidden screen closed meanwhile: the user's isn't its)
            String here = appIn(all.get(d), false);
            if (here != null) {
                // which task it is: read again when the app changed, else every ten seconds
                Long read = lastRead.get(chat);
                if (!here.equals(lastApp.get(chat)) || !lastTask.containsKey(chat) || read == null || now - read > 10_000) {
                    if (list == null) list = tasks(svc, false);
                    if (list == null) break; // no helper: nothing can move anyway (what follows still runs)
                    for (int[] x : list) if (x[0] == d) {
                        lastTask.put(chat, x[1]);
                        break;
                    }
                    lastRead.put(chat, now);
                }
                lastApp.put(chat, here);
                continue;
            }
            Long back = backAt.get(chat);
            if (back != null && now - back < 6000) continue; // (just given back: the lists may still be catching up)
            Integer task = lastTask.get(chat);
            if (task == null) continue;
            // its own task, the very one, is on the user's screen now: the user opened that app (not the same app's
            // other copy, theirs, nor whatever they happen to look at)
            if (list == null) list = tasks(svc, false);
            if (list == null) break;
            if (displayOfTask(list, task) == Display.DEFAULT_DISPLAY) {
                lastApp.remove(chat);
                lastTask.remove(chat);
                started(svc, new State(chat, nameOf(svc, chat), task));
            } else if (displayOfTask(list, task) < 0) {
                lastTask.remove(chat); // (the task is gone: closed by the agent or the user)
                lastApp.remove(chat);
            }
        }
        // a taken-over chat whose run ended meanwhile: nothing waits any more, the bar goes (no note: nobody decided)
        for (State st : taken.values()) {
            Sessions.Session s = hub.sessions.find(st.chat);
            if (s == null || !s.running) end(svc, st, null);
        }
        for (State st : taken.values()) remindIfDue(svc, st);
    }

    // ------------------------------------------------------------------ the bar and the one-minute card

    private static void remindIfDue(final BuddyService svc, final State s) {
        if (SystemClock.elapsedRealtime() < s.remindAt || s.outcome != null) return;
        s.remindAt = Long.MAX_VALUE; // (one card at a time)
        new Thread(() -> {
            String give = svc.getString(R.string.takeover_give_back), more = svc.getString(R.string.takeover_more_time),
                    stop = svc.getString(R.string.takeover_stop);
            String a;
            try {
                McpServer.CALLER_CHAT.set(s.chat);
                // (closed by Buddy itself once the user decides another way, on the bar or the team's screens)
                a = BuddyCore.get().askQuestion(svc.getString(R.string.takeover_reminder, s.name), java.util.Arrays.asList(give, more, stop),
                        false, () -> s.outcome != null ? "decided" : null, "read_screen", false);
            } catch (InterruptedException e) {
                return;
            }
            if (s.outcome != null || !taken.containsKey(s.chat)) return;
            boolean typed = a.startsWith("ANSWER (typed by the user): ");
            int q1 = a.indexOf('\u201c'), q2 = a.lastIndexOf('\u201d');
            String ans = (a.startsWith("ANSWER") && q1 >= 0 && q2 > q1) ? a.substring(q1 + 1, q2).trim() : "";
            if (typed && !ans.isEmpty()) giveBack(svc, s.chat, ans);
            else if (ans.equals(give)) giveBack(svc, s.chat, null);
            else if (ans.equals(stop)) stop(svc, s.chat);
            // More time, or the card closed or left unanswered: asked again in five minutes, not every minute
            else s.remindAt = SystemClock.elapsedRealtime() + 5 * 60_000;
        }, "takeover-remind").start();
    }

    private static int dp(Context c, int v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    private static void showBar(final BuddyService svc, final State s) {
        hideBar(svc);
        LinearLayout box = new LinearLayout(svc);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF21F1B17);
        bg.setCornerRadius(dp(svc, 22));
        box.setBackground(bg);
        box.setPadding(dp(svc, 16), dp(svc, 14), dp(svc, 16), dp(svc, 14));
        box.setElevation(dp(svc, 8));
        TextView t = new TextView(svc);
        t.setText(svc.getString(R.string.takeover_bar_title, s.name));
        t.setTextColor(0xFFFFFFFF);
        t.setTextSize(15);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        box.addView(t);
        TextView sub = new TextView(svc);
        sub.setText(svc.getString(R.string.takeover_bar_paused, s.name));
        sub.setTextColor(0xFFCFC6BA);
        sub.setTextSize(13);
        sub.setPadding(0, dp(svc, 2), 0, dp(svc, 10));
        box.addView(sub);
        LinearLayout row = new LinearLayout(svc);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button keep = barButton(svc, svc.getString(R.string.takeover_keep), 0xFF3A332C, 0xFFFFFFFF);
        keep.setOnClickListener(v -> hideBar(svc)); // (it stays paused: the one-minute card still asks)
        Button back = barButton(svc, svc.getString(R.string.takeover_give_back), 0xFF7FA8FF, 0xFF10151F);
        back.setOnClickListener(v -> {
            hideBar(svc);
            new Thread(() -> {
                String err = giveBack(svc, s.chat, null);
                if (err != null) main.post(() -> android.widget.Toast.makeText(svc,
                        svc.getString(R.string.takeover_failed, err), android.widget.Toast.LENGTH_LONG).show());
            }, "takeover-back").start();
        });
        LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(0, dp(svc, 48), 1);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, dp(svc, 48), 1.4f);
        bp.setMarginStart(dp(svc, 10));
        row.addView(keep, kp);
        row.addView(back, bp);
        box.addView(row);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.BOTTOM;
        p.x = 0;
        p.y = dp(svc, 24);
        p.horizontalMargin = 0;
        LinearLayout outer = new LinearLayout(svc);
        outer.setPadding(dp(svc, 12), 0, dp(svc, 12), 0);
        outer.addView(box, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        try {
            svc.getSystemService(WindowManager.class).addView(outer, p);
            bar = outer;
            barChat = s.chat;
        } catch (Exception ignored) { // no bar: the one-minute card still asks
        }
    }

    private static Button barButton(Context c, String label, int fill, int ink) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(ink);
        b.setTextSize(14);
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, 14));
        b.setBackground(g);
        return b;
    }

    private static void hideBar(Context c) {
        if (bar == null) return;
        try {
            c.getSystemService(WindowManager.class).removeView(bar);
        } catch (Exception ignored) {
        }
        bar = null;
        barChat = null;
    }
}
