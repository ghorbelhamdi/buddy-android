package app.buddy.assistant;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Settings → Memory → Dream, off at first: at night, while the phone charges and nobody uses it, a model on this phone reads
 * what the user wrote in their chats and picks out what says something lasting about them. That is kept in their own words: on
 * their Hindsight server when that is on and can be reached, else in Buddy's own memory notes. Nothing else leaves the phone.
 *
 * It reads only the user's own words: no answers, web pages, notifications or scheduled messages, whose facts would be
 * someone else's, and no incognito chat. Each chat is read once, and goes on where it stopped. One of Android's jobs
 * (Maintenance is another), about every half hour: a night has room for several, and each ends within minutes.
 */
public final class Dream extends JobService {
    /** Buddy Code has only the big models on the phone, which are too much for this (see models): no Dream there. */
    static final boolean CAN = Edition.DOWNLOADED_NATIVE;
    private static final int ID = 44311;
    private static final long EVERY_MS = 30 * 60_000, MOST_MS = 8 * 60_000;
    private volatile JobParameters current;

    static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("dream", MODE_PRIVATE); // (its own file: in no backup, as Maintenance's)
    }

    static boolean on(Context c) {
        return CAN && sp(c).getBoolean("on", false);
    }

    /** Buddy starts: the job again if it is gone (Android drops an app's jobs when it is force-stopped). */
    static void ensure(Context c) {
        if (on(c)) try {
            schedule(c);
        } catch (RuntimeException ignored) { // (the next start tries again)
        }
    }

    private static boolean schedule(Context c) {
        JobScheduler jobs = c.getSystemService(JobScheduler.class);
        return jobs.getPendingJob(ID) != null || jobs.schedule(new JobInfo.Builder(ID, new ComponentName(c, Dream.class))
                .setPeriodic(EVERY_MS).setPersisted(true).setRequiresCharging(true).setRequiresDeviceIdle(true).build()) == JobScheduler.RESULT_SUCCESS;
    }

    /** The switch. False: Android didn't take the job, and it stays off. */
    static boolean set(Context c, boolean on) {
        try {
            if (on && !schedule(c)) return false;
            if (!on) {
                c.getSystemService(JobScheduler.class).cancel(ID);
                giveWay();
            }
            sp(c).edit().putBoolean("on", on).apply();
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ which model

    /** The models that can do it: those here, but not the ones that need most of the phone's memory. */
    static List<OnPhone.Model> models(Context c) {
        List<OnPhone.Model> l = new ArrayList<>();
        for (OnPhone.Model m : OnPhone.downloaded(c)) if (!m.forBuddyEngine) l.add(m);
        return l;
    }

    /** Of the two tried it picks better (see DreamWork.ASK), and it was quicker. The second is made from it, and wasn't tried. */
    private static final List<String> FIRST = java.util.Arrays.asList("gemma-4-e2b", "gemma-4-e2b-buddy");

    /** Lower goes first: FIRST, then the rest of Buddy's list, then what the user added, which can be anything. */
    private static int rank(OnPhone.Model m) {
        int i = FIRST.indexOf(m.id);
        return i >= 0 ? i : m.own ? FIRST.size() + 1 : FIRST.size();
    }

    /** The user's pick while it is here, else the first by rank, the smallest of several; null: none. */
    static OnPhone.Model model(Context c) {
        String pick = sp(c).getString("model", "");
        OnPhone.Model best = null;
        for (OnPhone.Model m : models(c)) {
            if (m.id.equals(pick)) return m;
            if (best == null || rank(m) < rank(best) || rank(m) == rank(best) && m.size < best.size) best = m;
        }
        return best;
    }

    // ------------------------------------------------------------------ the job

    @Override
    public boolean onStartJob(JobParameters p) {
        if (!on(this) || !DreamWork.night(java.time.LocalTime.now().getHour())) return false;
        current = p;
        new Thread(() -> {
            run(this, () -> current != p, true);
            getMainExecutor().execute(() -> {
                if (current != p) return;
                current = null;
                jobFinished(p, false);
            });
        }, "dream").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters p) { // (the user took the phone, or unplugged it)
        current = null;
        giveWay();
        return false;
    }

    // ------------------------------------------------------------------ one run

    /** Why a run did nothing, when there is something the user can do. */
    static final String NO_MODEL = "no model", NO_PLACE = "no place";
    private static final Object ONE = new Object();
    private static volatile boolean running, ended;
    /** Its request with the model, so that it can be hung up. */
    private static final AtomicReference<java.net.HttpURLConnection> ASKING = new AtomicReference<>();

    static boolean running() {
        return running;
    }

    /** A chat wants the model, or the phone is in use again: the run ends now; what it did stays. */
    static void giveWay() {
        ended = true;
        java.net.HttpURLConnection h = ASKING.get();
        if (h != null) new Thread(h::disconnect, "dream-end").start();
    }

    private interface Stop {
        boolean now();
    }

    /** "Dream now" in Settings: the same, whatever the hour. */
    static void now(Context c, Runnable done) {
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            run(app, () -> false, false);
            app.getMainExecutor().execute(done);
        }, "dream-now").start();
    }

    /** job: nobody asked for it now, so nothing is downloaded for it on a metered network. */
    private static void run(Context c, Stop stop, boolean job) {
        final SharedPreferences p = sp(c);
        synchronized (ONE) {
            if (running) return;
            running = true;
            ended = false;
        }
        int saved = 0, odd = 0;
        String error = "";
        try {
            final long until = android.os.SystemClock.elapsedRealtime() + MOST_MS;
            OnPhone.Model m = model(c);
            if (m == null) error = NO_MODEL;
            else if (!Hindsight.on(c) && !notes(c)) error = NO_PLACE;
            else if (job && !OnPhone.backendReady(c, m) && c.getSystemService(android.net.ConnectivityManager.class).isActiveNetworkMetered()) return;
            else if (job && p.getString("answers", "").equals("not " + m.id)) error = c.getString(R.string.dream_odd, m.name);
            else for (Chat chat : chats(c)) {
                if (error.length() > 0 || odd == 3) break;
                for (Sessions.Msg msg : chat.unread.keySet()) {
                    if (ended || stop.now() || android.os.SystemClock.elapsedRealtime() > until || busy(c)) return;
                    String words = DreamWork.words(chat.unread.get(msg));
                    String said = words.isEmpty() ? "" : ask(c, m, words, () -> ended || stop.now());
                    if (!words.isEmpty() && !p.getString("answers", "").equals(m.id)) {
                        // (until a model has once answered as asked, it may be one that can't: the message stays for a
                        // better one, and the nights don't go on with this one)
                        if (!DreamWork.answered(said)) {
                            if (++odd < 3) continue;
                            p.edit().putString("answers", "not " + m.id).apply();
                            break;
                        }
                        odd = 0;
                        p.edit().putString("answers", m.id).apply();
                    }
                    if (DreamWork.keep(said)) {
                        // (asked again right before it is written: an agent may have begun, and work on the notes too)
                        if (ended || stop.now() || hidden(c, chat.id) || busy(c)) return;
                        if (!keep(c, words, msg.at != 0 ? msg.at : -System.currentTimeMillis())) { // (read again another night)
                            error = NO_PLACE;
                            break;
                        }
                        saved++;
                    }
                    read(c, chat.id, msg);
                }
            }
            if (odd > 0) error = c.getString(R.string.dream_odd, m.name);
        } catch (Exception e) {
            if (!ended) error = String.valueOf(e.getMessage());
        } finally {
            // (the runs of one night count together)
            long at = System.currentTimeMillis();
            boolean same = at - p.getLong("at", 0) < 3 * 3600_000;
            p.edit().putLong("at", at).putInt("saved", saved + (same ? p.getInt("saved", 0) : 0)).putString("error", error).apply();
            synchronized (ONE) {
                running = false;
            }
        }
    }

    /** The user's own chat works now: it comes first (also one with an agent online, whose tools need the phone). */
    private static boolean busy(Context c) throws InterruptedException {
        return onMain(c, () -> {
            for (Sessions.Session s : ChatHub.get(c).sessions.all) if (s.running) return true;
            return WarmUp.running(); // (the user has another model loaded for later)
        }, true);
    }

    /** Incognito since it was read, or deleted: nothing of it is kept. */
    private static boolean hidden(Context c, String id) throws InterruptedException {
        return onMain(c, () -> {
            Sessions.Session s = ChatHub.get(c).sessions.find(id);
            return s == null || s.incognito;
        }, true);
    }

    private static final class Chat {
        final String id;
        /** The user's messages that weren't gone through yet, with their words now. */
        final java.util.Map<Sessions.Msg, String> unread = new java.util.LinkedHashMap<>();

        Chat(String id) {
            this.id = id;
        }
    }

    /** The chats with something new in them, the latest first. */
    private static List<Chat> chats(Context c) throws InterruptedException {
        return onMain(c, () -> {
            List<Chat> out = new ArrayList<>();
            for (Sessions.Session s : ChatHub.get(c).sessions.all) {
                if (s.incognito || !s.parent.isEmpty() || s.running) continue;
                Chat chat = new Chat(s.id);
                for (Sessions.Msg m : s.messages) if (own(m) && !m.dreamt) chat.unread.put(m, m.text == null ? "" : m.text);
                if (!chat.unread.isEmpty()) out.add(chat);
            }
            return out;
        }, Collections.emptyList());
    }

    /** This message is done with: marked on it, so an edit, a copy or a fork of the chat doesn't bring it again. */
    private static void read(Context c, String id, Sessions.Msg m) throws InterruptedException {
        onMain(c, () -> {
            m.dreamt = true;
            Sessions.Session s = ChatHub.get(c).sessions.find(id);
            if (s != null) ChatHub.get(c).sessions.saveSoon(s);
            return true;
        }, true);
    }

    /** The user wrote it: not a rule's run with someone else's words (older ones are known by their text), nor what Buddy sends. */
    static boolean own(Sessions.Msg m) {
        return m.kind == Kind.USER && !m.rule && !m.byAgent && !m.byBuddy && !m.scheduled && !ChatWords.ruleLine(m.text);
    }

    private interface Get<T> {
        T get();
    }

    /** The chats are the main thread's: asked there. */
    private static <T> T onMain(Context c, Get<T> get, T none) throws InterruptedException {
        AtomicReference<T> got = new AtomicReference<>(none);
        CountDownLatch done = new CountDownLatch(1);
        c.getMainExecutor().execute(() -> {
            try {
                got.set(get.get());
            } finally {
                done.countDown();
            }
        });
        return done.await(20, TimeUnit.SECONDS) ? got.get() : none;
    }

    private static String ask(Context c, OnPhone.Model m, String words, java.util.function.BooleanSupplier quit) throws Exception {
        JSONObject q = new JSONObject().put("model", m.id).put("max_tokens", DreamWork.ANSWER).put("temperature", 0)
                .put("chat_template_kwargs", new JSONObject().put("enable_thinking", false)) // (one word: also when chats think)
                .put("messages", new JSONArray().put(new JSONObject().put("role", "system").put("content", DreamWork.ASK))
                        .put(new JSONObject().put("role", "user").put("content", DreamWork.message(words))));
        JSONObject a = new JSONObject(OnPhone.ask(c, m.id, q.toString(), ASKING, quit));
        return a.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content");
    }

    // ------------------------------------------------------------------ where the facts go

    private static final String FOLDER = "root/.buddy/work/buddy-memory/";

    /** Buddy's memory notes are in use: the Memory skill is on. */
    static boolean notes(Context c) {
        if (!Linux.installed(c)) return false;
        Skills.Skill s = Skills.find(c, Skills.MEMORY);
        return s != null && s.buddys();
    }

    /** On the server, else in the notes; at: as in Sessions.Msg. False: nowhere. */
    private static boolean keep(Context c, String words, long at) {
        if (Hindsight.save(c, words, at)) return true;
        if (!notes(c)) return false;
        try {
            String day = java.time.Instant.ofEpochMilli(Math.abs(at)).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString();
            write(Linux.root(c), Collections.singletonList(words), at < 0 ? "by " + day : day);
            return true;
        } catch (IOException e) {
            android.util.Log.w("BuddyDream", "notes: " + e);
            return false;
        }
    }

    private static void write(File root, List<String> words, String day) throws IOException {
        List<String> notes = new ArrayList<>();
        String[] names = LinuxPath.folder(root, FOLDER).list();
        if (names != null) for (String n : names) if (n.endsWith(".md")) notes.add(read(root, n));
        List<String> fresh = DreamWork.fresh(words, notes);
        if (fresh.isEmpty()) return;
        int n = 1;
        while (DreamWork.full(read(root, DreamWork.file(n)))) n++;
        String file = DreamWork.file(n);
        // (each read again right before it is written: a chat may write at the same time)
        LinuxPath.write(root, FOLDER + file, DreamWork.added(read(root, file), fresh, day), 0600);
        String main = read(root, DreamWork.MAIN), now = DreamWork.listed(main, file);
        if (!now.equals(main)) LinuxPath.write(root, FOLDER + DreamWork.MAIN, now, 0600);
    }

    /** "" only when it isn't there: one that can't be read whole is never written over. */
    private static String read(File root, String name) throws IOException {
        if (!LinuxPath.file(root, FOLDER + name).exists()) return "";
        byte[] b = LinuxPath.read(root, FOLDER + name, 1 << 20);
        if (b.length >= 1 << 20) throw new IOException(name + " is too long");
        return new String(b, java.nio.charset.StandardCharsets.UTF_8);
    }
}
