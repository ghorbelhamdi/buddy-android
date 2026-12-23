package app.buddy.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.icu.text.MeasureFormat;
import android.icu.util.Measure;
import android.icu.util.MeasureUnit;
import android.text.format.DateUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Settings → Storage → Automatic cleanup, off at first: once a day a job clears the download caches of Buddy's Linux
 * (CachePolicy says what), and a second one, about every 3 hours, only reads how much Buddy uses, for the notices.
 *
 * Both are Android's jobs: Buddy Code's foreground service isn't started for them, and what they need runs in the time
 * Android gives a job. The cleanup waits while anything Buddy knows of may use the caches (guard) and stops within a
 * moment when such a thing starts; it goes on another time. It doesn't see what runs in a session over SSH.
 */
public final class Maintenance extends JobService {
    /** The jobs (and the ids of their notices): only the daily one removes anything. */
    static final int ID = 44301, SAMPLE = 44302;
    static final String CHANNEL = "storage_alert";
    /** A cleanup runs: the Storage page clears nothing meanwhile. */
    static final AtomicBoolean cleaning = new AtomicBoolean();
    private volatile JobParameters current;

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("storage_maintenance", MODE_PRIVATE);
    }

    static boolean enabled(Context c) {
        return prefs(c).getBoolean("enabled", false);
    }

    /** Buddy starts: the jobs again if they are gone (Android drops an app's jobs when it is force-stopped). */
    static void ensure(Context c) {
        if (!enabled(c)) return;
        try {
            schedule(c);
        } catch (RuntimeException ignored) { // (the next start tries again)
        }
    }

    private static boolean schedule(Context c) {
        JobScheduler jobs = c.getSystemService(JobScheduler.class);
        for (int id : new int[]{ID, SAMPLE}) {
            if (jobs.getPendingJob(id) != null) continue;
            JobInfo.Builder job = new JobInfo.Builder(id, new ComponentName(c, Maintenance.class))
                    .setPeriodic(id == ID ? StoragePlan.DAY : StoragePlan.DAY / 8)
                    .setPersisted(true).setRequiresBatteryNotLow(true);
            if (jobs.schedule(job.build()) != JobScheduler.RESULT_SUCCESS) return false;
        }
        return true;
    }

    /** The switch. False: Android didn't take the jobs, and it stays off. */
    static boolean set(Context c, boolean on) {
        JobScheduler jobs = c.getSystemService(JobScheduler.class);
        try {
            if (on && !schedule(c)) {
                jobs.cancel(ID);
                jobs.cancel(SAMPLE);
                return false;
            }
            SharedPreferences.Editor e = prefs(c).edit().putBoolean("enabled", on);
            if (!on) e.remove("series").remove("growthSent").remove("limitSent").remove("leftSent").remove("lastRead");
            e.apply();
            if (!on) {
                for (int id : new int[]{ID, SAMPLE}) jobs.cancel(id);
                for (int id : new int[]{ID, SAMPLE, SAMPLE + 1}) c.getSystemService(NotificationManager.class).cancel(id);
            }
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    /** What the page says under the options: the last reading, and that the notices can't show if they can't; or "". */
    static String status(Context c) {
        NotificationManager m = c.getSystemService(NotificationManager.class);
        NotificationChannel channel = m.getNotificationChannel(CHANNEL);
        String msg = prefs(c).getString("lastRead", "");
        if (!m.areNotificationsEnabled() || channel != null && channel.getImportance() == NotificationManager.IMPORTANCE_NONE)
            msg += "\n" + c.getString(R.string.maint_blocked);
        return msg.trim();
    }

    @Override
    public boolean onStartJob(JobParameters p) {
        if ((p.getJobId() != ID && p.getJobId() != SAMPLE) || !enabled(this)) return false;
        if (current != null || cleaning.get()) { // (one at a time; an earlier one that was stopped may still be ending)
            getMainExecutor().execute(() -> jobFinished(p, true));
            return true;
        }
        current = p;
        boolean clean = p.getJobId() == ID;
        if (clean) cleaning.set(true);
        new Thread(() -> {
            boolean retry = false;
            try {
                if (clean && Linux.installed(this)) clean(p);
                if (current != p || !enabled(this)) return;
                if (clean || prefs(this).getBoolean("growth", true) || prefs(this).getInt("limit", 0) > 0) {
                    long total = Storage.total(this);
                    if (total < 0) return; // (Android didn't say)
                    if (current == p && enabled(this)) measure(total);
                }
            } catch (Exception ex) {
                retry = true;
                if (clean && current == p && enabled(this)) history(ex instanceof CachePolicy.Busy
                        ? getString(R.string.maint_defer) : getString(R.string.storage_failed, FilePlaces.why(ex)), true);
            } finally {
                boolean later = retry;
                getMainExecutor().execute(() -> {
                    if (clean) {
                        cleaning.set(false);
                        StorageActivity.remeasure();
                    }
                    if (current == p) {
                        current = null;
                        jobFinished(p, later);
                    }
                });
            }
        }, "BuddyMaintenance").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters p) {
        if (current == p) current = null; // (the cleanup looks before every file)
        return enabled(this);
    }

    private void quick(JobParameters p) throws CachePolicy.Busy {
        if (current != p || !enabled(this) || StorageActivity.clearing || WarmUp.running()) throw new CachePolicy.Busy("busy");
    }

    private void clean(JobParameters p) throws Exception {
        Path files = getFilesDir().toPath();
        CachePolicy task = new CachePolicy(files, files.relativize(Linux.root(this).toPath()).toString(), new CachePolicy.Guard() {
            @Override
            public void quick() throws CachePolicy.Busy {
                Maintenance.this.quick(p);
            }

            // (Remote Control and Claude Code's dictation count too: an agent there may install something at any time)
            @Override
            public void full() throws CachePolicy.Busy {
                if (!OutsideSessions.outsideActive().isEmpty() || Storage.busyNow(Maintenance.this, true))
                    throw new CachePolicy.Busy("busy");
                Maintenance.this.quick(p); // (that may have taken a while)
            }
        });
        task.clean(Files::delete);
        history(getString(R.string.storage_freed, StorageActivity.size(this, task.freed)), false);
        SharedPreferences s = prefs(this);
        boolean left = s.getBoolean("left", true) && CachePolicy.warn(task.bytes);
        if (!left) getSystemService(NotificationManager.class).cancel(ID);
        // (said once, until there is less again)
        boolean said = left && (s.getBoolean("leftSent", false)
                || alert(ID, getString(R.string.maint_left, StorageActivity.size(this, task.bytes))));
        s.edit().putBoolean("leftSent", said).apply();
    }

    /** A line of what the cleanup did, the newest first. again: one like the newest takes its place (it is tried often). */
    private void history(String text, boolean again) {
        SharedPreferences p = prefs(this);
        String[] old = p.getString("history", "").split("\n");
        text = " · " + text.replace('\n', ' ');
        StringBuilder rows = new StringBuilder(when(System.currentTimeMillis()) + text);
        int from = again && old[0].endsWith(text) ? 1 : 0;
        for (int i = from; i < Math.min(from + 6, old.length); i++) if (!old[i].isEmpty()) rows.append('\n').append(old[i]);
        p.edit().putString("history", rows.toString()).apply();
    }

    private void measure(long total) {
        SharedPreferences p = prefs(this);
        long now = System.currentTimeMillis();
        StoragePlan.Reading r = StoragePlan.read(p.getString("series", ""), now, total);
        String size = StorageActivity.size(this, total);
        String delta = StorageActivity.size(this, Math.abs(r.change));
        long minutes = Math.max(1, Math.round(r.elapsed / 60_000.0));
        String duration = minutes < 60 ? unit(this, minutes, MeasureUnit.MINUTE) : unit(this, Math.round(minutes / 60.0), MeasureUnit.HOUR);
        String row = getString(R.string.maint_read) + " · " + when(now) + " · " + size;
        if (r.elapsed > 0) row += "\n" + (r.change < 0 ? "−" : "+") + delta + " / " + duration;
        if (r.gap) row += "\n" + getString(R.string.maint_gap);
        boolean growth = p.getBoolean("growth", true) && r.growth;
        int limit = p.getInt("limit", 0);
        boolean high = CachePolicy.over(total, limit);
        boolean g = growth && (p.getBoolean("growthSent", false) || alert(SAMPLE, getString(R.string.maint_grew, delta, duration)));
        boolean h = high && (p.getInt("limitSent", 0) == limit
                || alert(SAMPLE + 1, getString(R.string.maint_alert, size, unit(this, limit, MeasureUnit.GIGABYTE))));
        p.edit().putString("series", r.series).putString("lastRead", row)
                .putBoolean("growthSent", g).putInt("limitSent", h ? limit : 0).apply();
    }

    private String when(long at) {
        return DateUtils.formatDateTime(this, at, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_ABBREV_ALL);
    }

    /** A round amount in the app's language: 5 GB, 3 hr. */
    static String unit(Context c, long n, MeasureUnit u) {
        return MeasureFormat.getInstance(c.getResources().getConfiguration().getLocales().get(0), MeasureFormat.FormatWidth.SHORT)
                .formatMeasures(new Measure(n, u));
    }

    private boolean alert(int id, String message) {
        NotificationManager m = getSystemService(NotificationManager.class);
        String title = getString(R.string.storage_title);
        m.createNotificationChannel(new NotificationChannel(CHANNEL, title, NotificationManager.IMPORTANCE_DEFAULT));
        if (!enabled(this) || !m.areNotificationsEnabled()
                || m.getNotificationChannel(CHANNEL).getImportance() == NotificationManager.IMPORTANCE_NONE) return false;
        m.notify(id, new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(new Notification.BigTextStyle().bigText(message))
                .setContentIntent(PendingIntent.getActivity(this, ID, new Intent(this, StorageActivity.class), PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build());
        return true;
    }
}
