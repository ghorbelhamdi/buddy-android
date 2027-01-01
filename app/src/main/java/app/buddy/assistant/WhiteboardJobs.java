package app.buddy.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Whiteboard videos render one at a time from a queue saved on the phone, kept alive by a foreground notification. */
public final class WhiteboardJobs extends Service {
    interface Runner {
        String run(JSONObject args);
    }

    private static final String CHANNEL = "whiteboard_render";
    private static final String CANCEL = "app.buddy.assistant.CANCEL_RENDER";
    private static final int NOTICE = 7411, DONE_NOTICE = 7412, KEEP = 20;

    private static Runner runner;
    private static JSONArray queue; // guarded by the class lock
    private static String currentId;
    private static boolean working;
    private static int percent;
    private static String stage = "";
    private static int minutesLeft = -1;
    private static long drawStarted;
    private static volatile long lastPreview;
    private static final long PREVIEW_EVERY_MS = 3000;
    private static volatile boolean cancelled;
    private static volatile boolean timedOut; // Android 15+ ended the background time for this type
    private static volatile WhiteboardJobs running;

    private static final java.util.concurrent.ExecutorService SCENES =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    /** A video's scene pictures; the folder appears only once all of them are written. */
    static File sceneDir(Context ctx, String jobId) {
        return new File(ctx.getFilesDir(), "whiteboard_scenes/" + jobId);
    }

    /** Draws each scene in the background. A failure here must never stop the render. */
    private static void drawScenes(Context ctx, String id, JSONObject args) {
        Context app = ctx.getApplicationContext();
        String storyboard = args.optString("storyboard"); // copied now, before the render reads args
        SCENES.execute(() -> {
            File tmp = new File(sceneDir(app, id).getPath() + ".tmp");
            try {
                if (!tmp.mkdirs()) return;
                WhiteboardRenderer.preview(app, new JSONObject(storyboard), tmp);
                if (!tmp.renameTo(sceneDir(app, id))) deleteDir(tmp);
            } catch (Throwable e) {
                android.util.Log.w("Buddy", "scene pictures failed", e);
                deleteDir(tmp);
            }
        });
    }

    private static void deleteDir(File dir) {
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) f.delete();
        dir.delete();
    }

    static synchronized void attach(Runner r) {
        runner = r;
    }

    /** The queued or rendering job with exactly this storyboard, as a reply; null when there is none. */
    static synchronized String duplicate(Context ctx, Object storyboard) throws Exception {
        load(ctx);
        String wanted = String.valueOf(storyboard);
        for (int i = 0; i < queue.length(); i++) {
            JSONObject job = queue.getJSONObject(i);
            String status = job.getString("status");
            if (!"queued".equals(status) && !"running".equals(status)) continue;
            JSONObject args = job.optJSONObject("args");
            if (args != null && wanted.equals(String.valueOf(args.opt("storyboard")))) {
                return new JSONObject().put("status", "already_queued").put("job_id", job.getString("job_id"))
                        .put("next", "This video is already in the queue. Do NOT call render_whiteboard again; end your turn.")
                        .toString();
            }
        }
        return null;
    }

    /** A new, empty project for a long video: the settings now, the scenes in batches. */
    static synchronized String createProject(Context ctx, JSONObject settings) throws Exception {
        String id = "wbp" + System.currentTimeMillis();
        settings.put("scenes", new JSONArray());
        saveProject(ctx, id, new JSONObject().put("storyboard", settings));
        return new JSONObject().put("project_id", id)
                .put("next", "Add 5 to 10 scenes per whiteboard_add_scenes call, then call render_whiteboard once.")
                .toString();
    }

    static synchronized String addScenes(Context ctx, String id, JSONArray batch) throws Exception {
        JSONObject timeline = timeline(ctx, id);
        JSONArray clips = timeline.getJSONArray("clips");
        JSONObject last = clips.getJSONObject(clips.length() - 1);
        checkScenes(ctx, timeline, last.getString("module"), batch);
        int skipped = appendNew(timeline, last.getJSONArray("scenes"), batch);
        writeProject(ctx, id, timeline);
        return summary(id, timeline).put("skipped_repeats", skipped).toString();
    }

    /** Adds the next clip of the timeline, made by any module. */
    static synchronized String addClip(Context ctx, String id, String module, JSONArray batch) throws Exception {
        JSONObject timeline = timeline(ctx, id);
        checkScenes(ctx, timeline, module, batch);
        JSONArray clips = timeline.getJSONArray("clips");
        JSONArray own = new JSONArray();
        int skipped = appendNew(timeline, own, batch);
        if (own.length() > 0) {
            int at = clips.length();
            if (clips.getJSONObject(at - 1).getJSONArray("scenes").length() == 0) at--; // a new project's empty clip
            clips.put(at, VideoTimeline.clip("c" + (at + 1), module, own));
            writeProject(ctx, id, timeline);
        }
        return summary(id, timeline).put("skipped_repeats", skipped).toString();
    }

    /** Puts into `to` the scenes the timeline doesn't have yet: a batch sent twice must not lengthen the video. */
    private static int appendNew(JSONObject timeline, JSONArray to, JSONArray batch) throws Exception {
        java.util.Set<String> have = new java.util.HashSet<>();
        JSONArray clips = timeline.getJSONArray("clips");
        for (int c = 0; c < clips.length(); c++) {
            JSONArray scenes = clips.getJSONObject(c).getJSONArray("scenes");
            for (int i = 0; i < scenes.length(); i++) have.add(sceneKey(scenes.getJSONObject(i)));
        }
        int skipped = 0;
        for (int i = 0; i < batch.length(); i++) {
            JSONObject scene = batch.getJSONObject(i);
            if (have.add(sceneKey(scene))) to.put(scene);
            else skipped++;
        }
        return skipped;
    }

    /** Replaces one scene; the first is 1. */
    static synchronized String updateScene(Context ctx, String id, int number, JSONObject scene) throws Exception {
        JSONObject timeline = timeline(ctx, id);
        int total = VideoTimeline.sceneCount(timeline);
        if (number < 1 || number > total) {
            throw new IllegalArgumentException("there is no scene " + number + "; the project has " + total);
        }
        JSONArray clips = timeline.getJSONArray("clips");
        int c = 0, at = number - 1;
        while (at >= clips.getJSONObject(c).getJSONArray("scenes").length()) {
            at -= clips.getJSONObject(c++).getJSONArray("scenes").length();
        }
        JSONObject clip = clips.getJSONObject(c);
        checkScenes(ctx, timeline, clip.getString("module"), new JSONArray().put(scene));
        clip.getJSONArray("scenes").put(at, scene);
        writeProject(ctx, id, timeline);
        return summary(id, timeline).toString();
    }

    /** Checks new scenes with the project's settings, leaving the length for the render to check. */
    private static void checkScenes(Context ctx, JSONObject timeline, String module, JSONArray batch)
            throws Exception {
        JSONObject part = new JSONObject(timeline.getJSONObject("settings").toString())
                .put("scenes", new JSONArray(batch.toString())); // checking expands layouts: keep the saved ones as sent
        part.remove("targetSeconds");
        VideoModule.of(module).check(ctx, part);
    }

    private static String sceneKey(JSONObject scene) {
        return scene != null ? scene.toString() : "";
    }

    private static JSONObject summary(String id, JSONObject timeline) throws Exception {
        JSONObject project = VideoTimeline.flatten(new JSONObject(timeline.toString()));
        JSONArray scenes = project.getJSONArray("scenes");
        int words = 0;
        for (int i = 0; i < scenes.length(); i++) {
            String n = scenes.getJSONObject(i).optString("narration").trim();
            if (!n.isEmpty()) words += n.split("\\s+").length;
        }
        JSONObject out = new JSONObject().put("project_id", id).put("scenes", scenes.length()).put("words", words)
                .put("clips", project.getJSONArray("_clips").length());
        int target = project.optInt("targetSeconds", 0);
        if (target > 0) {
            out.put("words_wanted", Math.round(target * 2.5 * project.optDouble("speechRate", 1.0)));
        }
        return out;
    }

    static synchronized String add(Context ctx, JSONObject args, String name) throws Exception {
        load(ctx);
        String same = duplicate(ctx, args.opt("storyboard"));
        if (same != null) return same;
        String id = "wb" + System.currentTimeMillis();
        saveProject(ctx, id, args);
        queue.put(new JSONObject().put("job_id", id).put("name", name).put("status", "queued").put("args", args));
        save(ctx);
        drawScenes(ctx, id, args);
        kick(ctx);
        return new JSONObject().put("status", "queued").put("job_id", id).put("waiting", count("queued"))
                .put("next", "Do NOT check status now. Queue any other videos, tell the user what is queued, and end your turn. "
                        + "Call whiteboard_status once when the user says to continue.").toString();
    }

    /** Starts the service if videos are waiting; also resumes the queue after the app was killed. */
    static synchronized void kick(Context ctx) throws Exception {
        load(ctx);
        if (!working && runner != null && count("queued") > 0) {
            ctx.startForegroundService(new Intent(ctx, WhiteboardJobs.class));
        }
    }

    /** Every job without its arguments, newest last; one job if an id is given. */
    static synchronized JSONArray list(Context ctx, String jobId) throws Exception {
        load(ctx);
        JSONArray out = new JSONArray();
        for (int i = 0; i < queue.length(); i++) {
            JSONObject job = queue.getJSONObject(i);
            if (!jobId.isEmpty() && !jobId.equals(job.getString("job_id"))) continue;
            JSONObject o = new JSONObject(job, new String[]{"job_id", "name", "status", "result"});
            if (job.getString("job_id").equals(currentId)) {
                o.put("percent", percent).put("stage", stage);
                if (minutesLeft > 0) o.put("minutes_left", minutesLeft);
            }
            out.put(o);
        }
        return out;
    }

    static synchronized String status(Context ctx, String jobId) throws Exception {
        kick(ctx);
        return new JSONObject().put("jobs", list(ctx, jobId)).toString();
    }

    /** Empty id: the one rendering. "all": that one and everything waiting. */
    static synchronized String cancel(Context ctx, String jobId) throws Exception {
        load(ctx);
        boolean all = "all".equals(jobId);
        for (int i = 0; i < queue.length(); i++) {
            JSONObject job = queue.getJSONObject(i);
            String id = job.getString("job_id");
            if ("queued".equals(job.getString("status")) && (all || id.equals(jobId))) job.put("status", "cancelled");
        }
        if (currentId != null && (all || jobId.isEmpty() || jobId.equals(currentId))) cancelled = true;
        save(ctx);
        return new JSONObject().put("jobs", list(ctx, "")).toString();
    }

    /** Called by the renderer before each frame: stops on cancel, waits while the phone is very hot. */
    static void checkpoint(int frame, int total) throws InterruptedException {
        WhiteboardJobs s = running;
        if (s == null) return;
        while (true) {
            if (cancelled) throw new InterruptedException("Render cancelled");
            if (Build.VERSION.SDK_INT < 29
                    || s.getSystemService(PowerManager.class).getCurrentThermalStatus()
                    < PowerManager.THERMAL_STATUS_SEVERE) break;
            s.show("Paused: phone is very hot", percent, -1);
            Thread.sleep(5000);
        }
        long now = android.os.SystemClock.elapsedRealtime();
        if (drawStarted == 0) drawStarted = now;
        int p = (int) Math.min(99, frame * 100L / Math.max(1, total));
        // Estimate from the speed so far, once there is enough of it to mean something.
        int left = frame > 0 && now - drawStarted > 15_000
                ? (int) ((now - drawStarted) * (total - frame) / frame / 60_000) + 1 : -1;
        if (frame + 1 >= total) s.show("Finishing and saving", 99, -1);
        else s.show("Drawing", p, left);
    }

    private void show(String newStage, int p, int left) {
        synchronized (WhiteboardJobs.class) {
            if (newStage.equals(stage) && p == percent && left == minutesLeft) return;
            stage = newStage;
            percent = p;
            minutesLeft = left;
        }
        getSystemService(NotificationManager.class).notify(NOTICE, notice());
    }

    private static String describe() {
        return stage + (percent > 0 ? " · " + percent + "%" : "")
                + (minutesLeft > 0 ? " · about " + minutesLeft + " min left" : "");
    }

    /** The small picture of the frame being drawn, for the queue page. */
    static File previewFile(Context ctx) {
        return new File(ctx.getCacheDir(), "whiteboard_preview.jpg");
    }

    static boolean previewDue() {
        return running != null && android.os.SystemClock.elapsedRealtime() - lastPreview >= PREVIEW_EVERY_MS;
    }

    /** Saves a small copy of the frame. A failure here must never stop the render. */
    static void preview(android.graphics.Bitmap full) {
        WhiteboardJobs s = running;
        if (s == null) return;
        lastPreview = android.os.SystemClock.elapsedRealtime();
        try {
            float scale = Math.min(1f, 640f / Math.max(full.getWidth(), full.getHeight()));
            android.graphics.Bitmap small = android.graphics.Bitmap.createScaledBitmap(full,
                    Math.max(1, (int) (full.getWidth() * scale)), Math.max(1, (int) (full.getHeight() * scale)), true);
            File target = previewFile(s);
            File tmp = new File(target.getPath() + ".tmp");
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
                small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, out);
            }
            if (!tmp.renameTo(target)) tmp.delete();
            if (small != full) small.recycle();
        } catch (Exception e) {
            android.util.Log.w("Buddy", "render preview failed", e);
        }
    }

    private static File projectFile(Context ctx, String id) {
        return new File(ctx.getFilesDir(), "whiteboard_projects/" + id.replaceAll("[^A-Za-z0-9]", "") + ".json");
    }

    /** The storyboard as it was queued, kept as a timeline so the same video can be rendered again. */
    private static void saveProject(Context ctx, String id, JSONObject args) throws Exception {
        writeProject(ctx, id, VideoTimeline.fromStoryboard(new JSONObject(String.valueOf(args.get("storyboard")))));
    }

    private static void writeProject(Context ctx, String id, JSONObject timeline) throws Exception {
        File f = projectFile(ctx, id);
        File dir = f.getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("couldn't create the project folder");
        Files.write(f.toPath(), timeline.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static JSONObject timeline(Context ctx, String id) throws Exception {
        File f = projectFile(ctx, id);
        if (!f.isFile()) throw new IllegalArgumentException("no saved project " + id);
        JSONObject saved = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        // projects saved before timelines are plain storyboards
        return saved.has("timeline") ? saved : VideoTimeline.fromStoryboard(saved);
    }

    /** The project as one storyboard, ready to check or render. */
    static JSONObject project(Context ctx, String id) throws Exception {
        return VideoTimeline.flatten(timeline(ctx, id));
    }

    /** Removes what a killed app left behind. Only safe before anything renders, so load() calls it once. */
    private static void sweep(Context ctx) {
        File[] cache = ctx.getCacheDir().listFiles();
        if (cache != null) {
            for (File f : cache) if (f.isDirectory() && f.getName().matches("wb_\\d+")) deleteDir(f);
        }
        File[] scenes = new File(ctx.getFilesDir(), "whiteboard_scenes").listFiles();
        if (scenes != null) {
            for (File f : scenes) if (f.getName().endsWith(".tmp")) deleteDir(f);
        }
        File[] videos = new File(Linux.root(ctx), "root/whiteboard").listFiles();
        if (videos != null) {
            String suffix = ".video.tmp.mp4";
            for (File f : videos) {
                if (!f.getName().endsWith(suffix)) continue;
                // the finished name beside a temporary one was only half joined
                new File(f.getParentFile(), f.getName().substring(0, f.getName().length() - suffix.length())).delete();
                f.delete();
            }
        }
    }

    private static void load(Context ctx) throws Exception {
        if (queue != null) return;
        sweep(ctx);
        File f = new File(ctx.getFilesDir(), "whiteboard_queue.json");
        queue = f.isFile() ? new JSONArray(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8))
                : new JSONArray();
        for (int i = 0; i < queue.length(); i++) { // interrupted by a kill: start it again
            JSONObject job = queue.getJSONObject(i);
            if ("running".equals(job.getString("status"))) job.put("status", "queued");
        }
    }

    private static void save(Context ctx) throws Exception {
        for (int i = 0; queue.length() > KEEP && i < queue.length(); ) {
            String s = queue.getJSONObject(i).getString("status");
            if ("queued".equals(s) || "running".equals(s)) i++;
            else {
                deleteDir(sceneDir(ctx, queue.getJSONObject(i).getString("job_id")));
                queue.remove(i);
            }
        }
        Files.write(new File(ctx.getFilesDir(), "whiteboard_queue.json").toPath(),
                queue.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static int count(String status) {
        int n = 0;
        for (int i = 0; i < queue.length(); i++) {
            if (status.equals(queue.optJSONObject(i).optString("status"))) n++;
        }
        return n;
    }

    private PendingIntent page() {
        return PendingIntent.getActivity(this, 0, new Intent(this, WhiteboardQueueActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification notice() {
        PendingIntent stop = PendingIntent.getService(this, 0,
                new Intent(this, WhiteboardJobs.class).setAction(CANCEL), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("Rendering video")
                .setContentText(describe())
                .setProgress(100, percent, percent == 0)
                .setContentIntent(page())
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Cancel", stop).build())
                .build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && CANCEL.equals(intent.getAction())) {
            cancelled = true;
            if (running == null) stopSelf(startId);
            return START_NOT_STICKY;
        }
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "Video rendering", NotificationManager.IMPORTANCE_DEFAULT));
        try {
            if (Build.VERSION.SDK_INT >= 35) {
                startForeground(NOTICE, notice(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING);
            } else if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTICE, notice(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTICE, notice());
            }
        } catch (RuntimeException e) { // the background time is used up: videos stay queued
            android.util.Log.w("Buddy", "render service not allowed", e);
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        synchronized (WhiteboardJobs.class) {
            if (working) return START_NOT_STICKY;
            working = true;
            running = this;
            timedOut = false;
        }
        PowerManager.WakeLock lock = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Buddy:render");
        lock.acquire(12 * 60 * 60 * 1000L);
        new Thread(() -> work(lock, startId), "whiteboard-render").start();
        return START_NOT_STICKY;
    }

    private void work(PowerManager.WakeLock lock, int startId) {
        int ok = 0, failed = 0;
        try {
            while (!timedOut) {
                JSONObject job = null;
                synchronized (WhiteboardJobs.class) {
                    load(this);
                    for (int i = 0; job == null && i < queue.length(); i++) {
                        if ("queued".equals(queue.getJSONObject(i).getString("status"))) job = queue.getJSONObject(i);
                    }
                    if (job == null) break;
                    job.put("status", "running");
                    currentId = job.getString("job_id");
                    percent = 0;
                    stage = "Preparing voice and sound";
                    minutesLeft = -1;
                    drawStarted = 0;
                    cancelled = false;
                    previewFile(this).delete(); // not the last video's picture
                    lastPreview = android.os.SystemClock.elapsedRealtime(); // the first frames are still blank
                    save(this);
                }
                String out = null;
                boolean success = false;
                try {
                    out = runner.run(new JSONObject(job.getJSONObject("args").toString()));
                    success = new JSONObject(out).optBoolean("success");
                } catch (Throwable e) {
                    android.util.Log.e("Buddy", "render job failed", e);
                }
                synchronized (WhiteboardJobs.class) {
                    if (timedOut && !success) { // start it again when the user next opens the queue
                        job.put("status", "queued");
                        currentId = null;
                        save(this);
                        break;
                    }
                    job.put("status", success ? "done" : cancelled ? "cancelled" : "failed");
                    if (out != null) job.put("result", new JSONObject(out));
                    job.remove("args");
                    currentId = null;
                    save(this);
                }
                if (success) ok++;
                else failed++;
            }
        } catch (Exception e) {
            android.util.Log.e("Buddy", "render queue stopped", e);
        } finally {
            if (lock.isHeld()) lock.release();
            synchronized (WhiteboardJobs.class) {
                working = false;
                running = null;
                currentId = null;
            }
            stopForeground(STOP_FOREGROUND_REMOVE);
            getSystemService(NotificationManager.class).notify(DONE_NOTICE, new Notification.Builder(this, CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(timedOut ? "Video rendering paused" : "Video queue finished")
                    .setContentText(timedOut ? "Android's background time ran out. Open the queue to restart."
                            : ok + " done, " + failed + " failed or cancelled. Tell Buddy to continue.")
                    .setContentIntent(page())
                    .setAutoCancel(true)
                    .build());
            stopSelf(startId);
        }
    }

    /** Android 15+: the service must stop within a few seconds. */
    @Override
    public void onTimeout(int startId, int fgsType) {
        timedOut = true;
        cancelled = true;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
