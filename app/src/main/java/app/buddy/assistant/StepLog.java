package app.buddy.assistant;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.graphics.Bitmap;
import android.view.Display;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/**
 * "View steps" for a chat's runs: each phone action an agent took (the chat's step line, its result) with a small
 * screenshot just after it, and the run's time and outcome. Kept in Buddy's own storage for the chat's last 3 runs,
 * deleted with the chat, never for an incognito chat. Screens an app protects come out black.
 */
final class StepLog {
    /** Steps kept per run (a runaway can't fill the phone), and screenshots: the latest ones (space). */
    private static final int KEEP_RUNS = 3, MAX_SHOTS = 80, SHORT_SIDE = 480;
    /** Screenshots not taken yet: fast steps (do_steps) skip theirs rather than queue up behind the screen. */
    private static final java.util.concurrent.atomic.AtomicInteger pending = new java.util.concurrent.atomic.AtomicInteger();
    /** The folder of each chat's run in progress. */
    private static final Map<String, File> current = new ConcurrentHashMap<>();
    private static final Map<String, Integer> counts = new ConcurrentHashMap<>();
    private static final ExecutorService shots = Executors.newSingleThreadExecutor(), files = Executors.newSingleThreadExecutor(),
            scaling = Executors.newSingleThreadExecutor();
    /** Each chat's pictures of its run, oldest first (the shots thread only). */
    private static final Map<String, java.util.ArrayDeque<File>> taken = new java.util.HashMap<>();
    /** Its last picture of a screen (not of a page), the display it is of, and when it was taken (the shots thread only). */
    private static final Map<String, Object[]> screens = new java.util.HashMap<>();
    /** The details written in each chat's run, oldest first: a run without an end doesn't fill the phone (the files thread only). */
    private static final int MAX_DETAILS = 1000;
    private static final Map<String, java.util.ArrayDeque<File>> written = new java.util.HashMap<>();
    /** A picture of no display: of a screen that isn't the chat's to keep. */
    static final int NOWHERE = -1;
    private static final java.util.concurrent.atomic.AtomicInteger made = new java.util.concurrent.atomic.AtomicInteger();

    private StepLog() {
    }

    static File dir(Context c, String chat) {
        return new File(c.getFilesDir(), "steps/" + chat);
    }

    static void runStarted(Context c, Sessions.Session s) {
        current.remove(s.id);
        counts.remove(s.id);
        if (s.incognito) return;
        File d = new File(dir(c, s.id), String.valueOf(System.currentTimeMillis()));
        if (!d.mkdirs()) return;
        current.put(s.id, d);
        final String id = s.id;
        shots.execute(() -> { // (the earlier run's pictures are no longer this map's to count)
            taken.remove(id);
            screens.remove(id);
        });
        files.execute(() -> {
            written.remove(id);
            File[] runs = dir(c, id).listFiles();
            if (runs == null || runs.length <= KEEP_RUNS) return;
            java.util.Arrays.sort(runs);
            for (int i = 0; i < runs.length - KEEP_RUNS; i++) Linux.deleteTree(runs[i]);
        });
    }

    static void runEnded(Context c, Sessions.Session s) {
        File d = current.remove(s.id);
        counts.remove(s.id);
        if (d == null) return;
        try {
            Linux.write(new File(d, "run.json"), new JSONObject().put("end", System.currentTimeMillis())
                    .put("outcome", s.outcome == null ? "done" : s.outcome).put("agent", s.brainName())
                    .put("context", s.ctxUsed).toString());
        } catch (Exception ignored) {
        }
    }

    /**
     * The phone actions of the chat's run in progress, in order: {label, first line of its result}. For Auto (issue
     * #32), whose next agent is told what was done and how it went; read before the run is over.
     */
    static java.util.List<String[]> steps(String chat) {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        File d = chat == null ? null : current.get(chat);
        if (d == null) return out;
        try {
            for (String l : new String(java.nio.file.Files.readAllBytes(new File(d, "steps.jsonl").toPath()), StandardCharsets.UTF_8).split("\n")) {
                if (l.trim().isEmpty()) continue;
                JSONObject o = new JSONObject(l);
                out.add(new String[]{o.optString("label"), o.optString("result")});
            }
        } catch (Exception ignored) { // (none yet, or a line cut off)
        }
        return out;
    }

    /** The chat goes, or becomes incognito (a run under way keeps nothing from here on). */
    static void deleteChat(Context c, String chat) {
        current.remove(chat);
        counts.remove(chat);
        Linux.deleteTree(dir(c, chat));
        // and once more after what was on its way: a picture being taken, details waiting to be written
        shots.execute(() -> {
            taken.remove(chat);
            screens.remove(chat);
            files.execute(() -> {
                written.remove(chat);
                if (!current.containsKey(chat)) Linux.deleteTree(dir(c, chat));
            });
        });
    }

    /**
     * One action of a chat's run, and a screenshot of how the screen looks right after it. display: the one it was done
     * on (NOWHERE: no picture).
     */
    static void record(BuddyService svc, String chat, String tool, JSONObject args, String result, int display, ChatHub.Seen seen) {
        File d = chat == null ? null : current.get(chat);
        if (d == null) return;
        int n = counts.merge(chat, 1, Integer::sum);
        try {
            String label = ChatHub.describeTool(tool, args, true); // whole: the reply it sent, the command it ran
            String first = result == null ? "" : result.trim();
            int nl = first.indexOf('\n');
            if (nl > 0) first = first.substring(0, nl);
            if (first.length() > 400) first = first.substring(0, 399) + "…";
            String line = new JSONObject().put("n", n).put("t", System.currentTimeMillis()).put("tool", tool)
                    .put("label", label == null ? tool : label).put("result", first).toString() + "\n";
            try (FileOutputStream o = new FileOutputStream(new File(d, "steps.jsonl"), true)) {
                o.write(line.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
        }
        if (display != NOWHERE) shot(svc, chat, tool, d, new File(d, n + ".jpg"), false, display, seen);
    }

    /** Tools that only look (no line in View steps), whose picture the chat's live window shows (see Work). */
    private static final java.util.Set<String> LOOKS = new java.util.HashSet<>(java.util.Arrays.asList(
            "read_screen", "screenshot", "wait_for", "browser_open", "browser_read", "browser_click", "browser_type",
            "browser_scroll", "browser_back", "browser_screenshot"));

    /**
     * A step that looked at the screen, or used the background browser: a picture of it for the live window. display: the
     * one it looked at (NOWHERE: it was refused, or looked at the user's own screen).
     */
    static void look(BuddyService svc, String chat, String tool, int display, ChatHub.Seen seen, byte[] image) {
        File d = chat == null || display == NOWHERE || !LOOKS.contains(tool) ? null : current.get(chat);
        if (d == null) return;
        File out = new File(d, "s" + made.incrementAndGet() + ".jpg");
        if (image != null) given(svc, chat, d, out, display, seen, image);
        else shot(svc, chat, tool, d, out, true, display, seen);
    }

    /**
     * The picture the tool already made for the agent (screenshot), as the step's: the same screen at the same moment,
     * no second capture. Smaller, as the step pictures are. (Only where a picture would be taken: not for the user's
     * own screen, nor in an incognito chat.)
     */
    private static void given(BuddyService svc, String chat, File run, File out, int display, ChatHub.Seen seen, byte[] jpg) {
        shots.execute(() -> {
            if (!run.isDirectory()) return;
            try {
                Bitmap b = android.graphics.BitmapFactory.decodeByteArray(jpg, 0, jpg.length);
                if (b == null) return;
                int side = Math.min(b.getWidth(), b.getHeight());
                Bitmap small = side <= SHORT_SIDE ? b : Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * (SHORT_SIDE / (float) side)),
                        Math.round(b.getHeight() * (SHORT_SIDE / (float) side)), true);
                try (FileOutputStream o = new FileOutputStream(out)) {
                    small.compress(Bitmap.CompressFormat.JPEG, 60, o);
                }
                if (small != b) small.recycle();
                b.recycle();
            } catch (Exception e) {
                return;
            }
            java.util.ArrayDeque<File> all = taken.computeIfAbsent(chat, k -> new java.util.ArrayDeque<>());
            all.add(out);
            screens.put(chat, new Object[]{out, display, android.os.SystemClock.elapsedRealtime()});
            while (all.size() > MAX_SHOTS) dropPicture(all.removeFirst());
            final String path = chat + "/" + run.getName() + "/" + out.getName(), app = app(svc, chat, display);
            svc.runOnMain(() -> ChatHub.get(svc).stepPicture(chat, seen, path, app, ""));
        });
    }

    private static void dropPicture(File f) {
        new File(f + ".web").delete();
        f.delete();
    }

    /** look: the step changed nothing on the phone's screen, so a picture just taken is its picture too. */
    private static void shot(BuddyService svc, String chat, String tool, File run, File shot, boolean look, int display, ChatHub.Seen seen) {
        if (pending.get() >= 2) return; // the screen moves faster than screenshots: this step goes without
        pending.incrementAndGet();
        shots.execute(() -> {
            try {
                // (the folder goes with the chat, and when it becomes incognito; a run just over keeps its last picture)
                if (!run.isDirectory()) return;
                boolean web = tool.startsWith("browser_");
                Object[] last = web ? null : screens.get(chat);
                File f = shot;
                String at = "";
                if (web) {
                    at = page(chat, shot);
                } else if (look && last != null && (Integer) last[1] == display && ((File) last[0]).isFile()
                        && android.os.SystemClock.elapsedRealtime() - (Long) last[2] < 1500) {
                    f = (File) last[0];
                } else {
                    shoot(svc, chat, display, shot);
                }
                if (!f.isFile()) return;
                if (f == shot) {
                    java.util.ArrayDeque<File> all = taken.computeIfAbsent(chat, k -> new java.util.ArrayDeque<>());
                    all.add(f);
                    if (!web) screens.put(chat, new Object[]{f, display, android.os.SystemClock.elapsedRealtime()});
                    while (all.size() > MAX_SHOTS) dropPicture(all.removeFirst()); // a long run keeps its latest screenshots
                }
                final String path = chat + "/" + run.getName() + "/" + f.getName(), url = at;
                final String app = web ? "" : app(svc, chat, display);
                svc.runOnMain(() -> ChatHub.get(svc).stepPicture(chat, seen, path, app, url));
            } finally {
                pending.decrementAndGet();
            }
        });
    }

    /** The name of the app on the screen the step used, or "". */
    private static String app(BuddyService svc, String chat, int display) {
        try {
            String pkg = null;
            if (display != Display.DEFAULT_DISPLAY) pkg = Background.displayOf(chat) == display ? Background.appOn(svc, chat) : null;
            else if (svc.getRootInActiveWindow() != null) pkg = String.valueOf(svc.getRootInActiveWindow().getPackageName());
            return pkg == null ? "" : String.valueOf(svc.getPackageManager().getApplicationLabel(svc.getPackageManager().getApplicationInfo(pkg, 0)));
        } catch (Exception e) { // (gone meanwhile, or not to be seen)
            return "";
        }
    }

    /** The chat's page in the background browser, as it is now; returns its address ("" when it isn't known). */
    private static String page(String chat, File out) {
        try {
            String key = Browser.key(chat);
            if (!Browser.running() || !Browser.hasTab(key)) return "";
            String[] at = Browser.page(key);
            byte[] jpg = Browser.screenshot(key);
            Bitmap b = android.graphics.BitmapFactory.decodeByteArray(jpg, 0, jpg.length);
            if (b == null) return "";
            Bitmap small = b.getWidth() <= SHORT_SIDE ? b
                    : Bitmap.createScaledBitmap(b, SHORT_SIDE, Math.round(b.getHeight() * (SHORT_SIDE / (float) b.getWidth())), true);
            try (FileOutputStream o = new FileOutputStream(out)) {
                small.compress(Bitmap.CompressFormat.JPEG, 65, o);
            } finally { // (a run of pages left to the garbage collector got Buddy ended, as in given())
                if (small != b) small.recycle();
                b.recycle();
            }
            return at == null || at[0] == null ? "" : at[0];
        } catch (Exception ignored) { // (the page went meanwhile)
            return "";
        }
    }

    /** A step's details into its run's folder (not an incognito chat's: they stay in memory). */
    static void keep(Sessions.Session s, Work w) {
        // once kept, always in the folder its ref names: a picture that came late, after the next run began, belongs to
        // its own run, not to the next one's folder (where details() wouldn't look)
        File now = s.incognito ? null : !w.ref.isEmpty()
                ? new File(dir(BuddyApp.context(), s.id).getParentFile(), w.ref).getParentFile() : current.get(s.id);
        if (now == null) return;
        final File d = now;
        if (w.ref.isEmpty()) w.ref = s.id + "/" + d.getName() + "/w" + made.incrementAndGet() + ".json";
        final String json = w.toKeep(), id = s.id; // (as it is now: it may be dropped from memory before its turn comes)
        if (json == null) return;
        final File f = new File(d, w.ref.substring(w.ref.lastIndexOf('/') + 1));
        files.execute(() -> {
            if (!d.isDirectory()) return;
            try {
                Linux.write(f, json);
                w.kept();
            } catch (Exception ignored) { // (no room: it stays in memory)
                return;
            }
            if (!d.equals(current.get(id))) return;
            java.util.ArrayDeque<File> all = written.computeIfAbsent(id, k -> new java.util.ArrayDeque<>());
            all.remove(f);
            all.add(f);
            while (all.size() > MAX_DETAILS) all.removeFirst().delete();
        });
    }

    /** A small JPEG of the screen, a moment after the action (the screen needs it to settle). */
    private static void shoot(BuddyService svc, String chat, int display, File out) {
        try {
            Thread.sleep(600);
            if (display != Display.DEFAULT_DISPLAY) {
                // a background chat's steps happen on its own display: the picture comes from there, or from nowhere
                String pkg = Prefs.webScreens(svc) ? Background.appOn(svc, chat) : null;
                String before = eligible(svc, pkg) ? pkg : null;
                byte[] jpg = Background.displayOf(chat) == display ? Background.frame(svc, chat, SHORT_SIDE, 60) : null;
                if (jpg != null) try (FileOutputStream o = new FileOutputStream(out)) {
                    o.write(jpg);
                }
                // Only a known hidden app, checked on both sides of this frame.
                if (jpg != null && eligible(svc, before)
                        && Background.displayOf(chat) == display && before.equals(Background.appOn(svc, chat)))
                    new File(out + ".web").createNewFile();
                return;
            }
            java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
            String pkg = Prefs.webScreens(svc) ? svc.foregroundPkg() : null;
            String before = eligible(svc, pkg) ? pkg : null;
            svc.takeScreenshot(Display.DEFAULT_DISPLAY, scaling, new AccessibilityService.TakeScreenshotCallback() {
                @Override
                public void onSuccess(AccessibilityService.ScreenshotResult r) {
                    try {
                        Bitmap hw = Bitmap.wrapHardwareBuffer(r.getHardwareBuffer(), r.getColorSpace());
                        r.getHardwareBuffer().close();
                        if (hw != null) {
                            float scale = Math.min(1f, (float) SHORT_SIDE / Math.min(hw.getWidth(), hw.getHeight()));
                            Bitmap full = hw.copy(Bitmap.Config.ARGB_8888, false);
                            hw.recycle();
                            Bitmap small = Bitmap.createScaledBitmap(full,
                                    Math.round(full.getWidth() * scale), Math.round(full.getHeight() * scale), true);
                            try (FileOutputStream o = new FileOutputStream(out)) {
                                small.compress(Bitmap.CompressFormat.JPEG, 60, o);
                            }
                            if (small != full) small.recycle(); // (at once, as in Tools.picture: one a step adds up)
                            full.recycle();
                            if (eligible(svc, before) && before.equals(svc.foregroundPkg()))
                                new File(out + ".web").createNewFile();
                        }
                    } catch (Exception ignored) {
                    }
                    done.countDown();
                }

                @Override
                public void onFailure(int code) { // too soon after another screenshot: this step goes without
                    done.countDown();
                }
            });
            done.await(3, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception ignored) {
        }
    }

    private static boolean eligible(BuddyService svc, String pkg) {
        return pkg != null && !pkg.isEmpty() && !pkg.equals(svc.getPackageName())
                && Prefs.webScreens(svc) && !Guard.moneyApp(svc, pkg)
                && (svc.bubble() == null || svc.bubble().pendingConfirmText() == null);
    }
}
