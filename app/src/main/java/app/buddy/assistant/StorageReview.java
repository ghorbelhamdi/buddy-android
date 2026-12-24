package app.buddy.assistant;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.os.SystemClock;
import android.text.format.DateUtils;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.DateFormat;
import java.util.Date;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;

import static app.buddy.assistant.Ui.*;
import static app.buddy.assistant.StorageActivity.size;

/**
 * Manual, read-only storage review (issue #201): finds old files in Linux /tmp and the user's own chat folders,
 * shows what could be disposable and lets the user copy a selection for a separate approval. It never deletes
 * anything or runs on a schedule. Before each manual run it saves a standard Buddy backup.
 */
final class StorageReview {
    private static final AtomicBoolean scanning = new AtomicBoolean();

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("space_review", 0);
    }

    private static final class Manual {
        final ReviewSequence flow = new ReviewSequence();
        final BackupProgress backup = new BackupProgress();
        final long since = SystemClock.elapsedRealtime();
        final ReviewScan scan;
        boolean completed;

        Manual(StorageActivity a) {
            scan = new ReviewScan(a);
        }
    }

    private static Manual running;

    private interface Result {
        void show(boolean ok);
    }

    private static void start(Manual m, Result result) {
        new Thread(() -> {
            final boolean done = m.flow.run(new ReviewSequence.Steps() {
                public boolean idle() {
                    return m.scan.idle();
                }

                public String backup() throws Exception {
                    return Backup.create(m.scan.app, m.backup);
                }

                public boolean scan() {
                    return m.scan.run();
                }
            });
            m.scan.app.getMainExecutor().execute(() -> {
                scanning.set(false);
                result.show(done);
            });
        }, "StorageReview").start();
    }

    static String summary(Context c, ReviewScan scan) {
        String tmp = scan.tmpRead
                ? c.getString(R.string.review_summary_tmp, scan.tmpFiles, scan.tmpLarge, scan.tmpOld)
                : c.getString(R.string.review_summary_tmp_unreadable);
        String chats = scan.chatsRead
                ? c.getString(R.string.review_summary_chats, scan.chatDirs, scan.chatFiles)
                : c.getString(R.string.review_summary_chats_unreadable);
        return (scan.partial ? c.getString(R.string.review_summary_partial) + "\n" : "")
                + tmp + "\n" + chats + "\n"
                + c.getString(R.string.review_summary_candidates, scan.hits.size())
                + "\n" + c.getString(R.string.review_summary_size, size(c, scan.disk), size(c, scan.logical));
    }

    private static void remember(Context c, ReviewScan scan) {
        prefs(c).edit().putString("last",
                DateFormat.getDateTimeInstance(3, 3).format(new Date()) + "\n" + summary(c, scan)).apply();
    }

    private static final class Indicator {
        final StorageActivity a;
        final TextView status;
        final Button check;
        final ProgressBar bar;
        Manual observing;

        Indicator(StorageActivity a, TextView status, Button check, ProgressBar bar) {
            this.a = a;
            this.status = status;
            this.check = check;
            this.bar = bar;
        }

        void show(Manual m) {
            if (a.isFinishing() || a.isDestroyed() || observing != m) return;
            if (running != m) {
                observing = null;
                check.setEnabled(true);
                check.setText(R.string.storage_review_check_now);
                bar.setVisibility(View.GONE);
                status.setTextColor(TEXT);
                status.setText(m.flow.failed ? a.getString(R.string.review_backup_failed)
                        : prefs(a).getString("last", a.getString(R.string.review_never)));
                if (m.completed && !m.scan.hits.isEmpty()) report(a, m.scan, 0);
                return;
            }
            check.setEnabled(false);
            bar.setVisibility(View.VISIBLE);
            status.setTextColor(ACCENT_TEXT);
            BackupProgress p = m.backup;
            int percent = -1;
            String label = a.getString(R.string.review_preparing_backup);
            if (p.finished()) {
                label = a.getString(p.success() ? R.string.review_checking_after_backup
                        : R.string.review_finishing_backup);
            } else {
                BackupProgress.Phase phase = p.phase();
                if (phase != null) {
                    long bytes = phase.bytes();
                    label = a.getString(phase.label);
                    if (phase.total > 0) {
                        percent = (int) Math.min(99, 100L * bytes / phase.total);
                        label = a.getString(R.string.review_phase_progress, label, percent,
                                size(a, bytes), size(a, phase.total));
                    } else if (bytes > 0) {
                        label = a.getString(R.string.review_phase_bytes, label, size(a, bytes));
                    }
                }
            }
            bar.setIndeterminate(percent < 0);
            if (percent >= 0) bar.setProgress(percent);
            String elapsed = DateUtils.formatElapsedTime((SystemClock.elapsedRealtime() - m.since) / 1000);
            String action = a.getString(p.finished() && p.success()
                    ? R.string.review_checking_files : R.string.review_backing_up);
            check.setText(a.getString(R.string.review_status_progress, action, elapsed));
            status.setText(label);
            status.postDelayed(() -> show(m), 400);
        }

        void watch(Manual m) {
            observing = m;
            show(m);
        }
    }

    static void addCard(StorageActivity a, LinearLayout body) {
        LinearLayout group = StorageActivity.card(a);
        LinearLayout.LayoutParams groupParams = full();
        groupParams.topMargin = dp(a, 12);
        body.addView(group, groupParams);
        LinearLayout box = column(a);
        int pad = dp(a, 16);
        box.setPadding(pad, pad, pad, pad);
        group.addView(box, full());
        box.addView(text(a, a.getString(R.string.storage_review_title), 16, TEXT), full());
        TextView status = text(a, prefs(a).getString("last", a.getString(R.string.review_never)), 14, TEXT);
        ProgressBar bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        bar.setProgressTintList(ColorStateList.valueOf(ACCENT));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(ACCENT_SOFT));
        bar.setVisibility(View.GONE);
        box.addView(bar, new LinearLayout.LayoutParams(-1, dp(a, 18)));
        box.addView(status, full());
        TextView info = text(a, a.getString(R.string.review_info), 13, MUTED);
        info.setPaddingRelative(0, dp(a, 8), 0, dp(a, 8));
        box.addView(info, full());
        Button check = button(a, a.getString(R.string.storage_review_check_now), false);
        box.addView(check, full());
        Indicator indicator = new Indicator(a, status, check, bar);
        if (running != null) indicator.watch(running);
        check.setOnClickListener(v -> {
            if (!scanning.compareAndSet(false, true)) {
                Toast.makeText(a, R.string.review_running, Toast.LENGTH_SHORT).show();
                return;
            }
            Manual m = running = new Manual(a);
            indicator.watch(m);
            start(m, ok -> {
                running = null;
                m.completed = ok;
                Context app = m.scan.app;
                if (ok) remember(app, m.scan);
                String saved = m.flow.saved == null ? ""
                        : app.getString(R.string.review_backup_saved, m.flow.saved) + "\n";
                String message = ok ? prefs(app).getString("last", "")
                        : m.flow.failed ? app.getString(R.string.review_backup_failed)
                        : app.getString(R.string.review_incomplete);
                prefs(app).edit().putString("last", saved + message).apply();
            });
        });
    }

    private static String why(StorageActivity a, int type) {
        switch (type) {
            case ReviewPolicy.BUILD: return a.getString(R.string.review_why_build);
            case ReviewPolicy.TEST: return a.getString(R.string.review_why_test);
            case ReviewPolicy.SPARSE: return a.getString(R.string.review_why_sparse);
            case ReviewPolicy.TEMP: return a.getString(R.string.review_why_tmp);
            case ReviewPolicy.COPY: return a.getString(R.string.review_why_copy);
            default: return "";
        }
    }

    private static void report(StorageActivity a, ReviewScan s, int from) {
        int end = Math.min(from + 20, s.hits.size());
        LinearLayout list = column(a);
        list.setBackgroundColor(BG);
        int pad = dp(a, 16);
        list.setPadding(pad, pad, pad, pad);
        list.addView(text(a, a.getString(R.string.review_pick_hint), 14, TEXT), full());
        Button copy = button(a, a.getString(R.string.review_prepare_list), false);
        copy.setEnabled(false);
        list.addView(copy, full());
        Map<Integer, String> checked = new TreeMap<>();
        for (int i = from; i < end; i++) {
            ReviewScan.Hit h = s.hits.get(i);
            final int key = i;
            String row = a.getString(R.string.review_item, i + 1, why(a, h.type), h.path,
                    size(a, h.disk), size(a, h.size),
                    h.copy == null ? a.getString(R.string.review_backup_unverified)
                            : a.getString(R.string.review_sha_match, h.copy));
            CheckBox item = new CheckBox(a);
            item.setText(row);
            item.setTextColor(TEXT);
            item.setTextSize(14);
            item.setPadding(pad, pad, pad, pad);
            item.setOnCheckedChangeListener((v, on) -> {
                if (on) checked.put(key, row);
                else checked.remove(key);
                copy.setEnabled(!checked.isEmpty());
                copy.setText(a.getString(R.string.review_prepare_list_count, checked.size()));
            });
            list.addView(item, full());
        }
        copy.setOnClickListener(v -> {
            String content = String.join("\n\n", checked.values());
            confirmSheet(a, a.getString(R.string.review_copy_title),
                    a.getString(R.string.review_copy_message, content),
                    a.getString(R.string.review_copy_action), false, true, () -> {
                        ClipData data = ClipData.newPlainText(a.getString(R.string.review_clip_label),
                                a.getString(R.string.review_clip_prefix) + content);
                        android.os.PersistableBundle extras = new android.os.PersistableBundle();
                        extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                        data.getDescription().setExtras(extras);
                        a.getSystemService(ClipboardManager.class).setPrimaryClip(data);
                        Toast.makeText(a, R.string.review_copied, Toast.LENGTH_LONG).show();
                    });
        });
        ScrollView scroll = new ScrollView(a);
        scroll.addView(list);
        AlertDialog.Builder b = new AlertDialog.Builder(a)
                .setTitle(a.getString(R.string.review_report_title, from + 1, end, s.hits.size()))
                .setView(protect(scroll))
                .setNegativeButton(a.getString(R.string.review_close), null);
        if (from > 0) b.setNeutralButton(a.getString(R.string.review_back), (d, w) -> report(a, s, from - 20));
        if (end < s.hits.size()) b.setPositiveButton(a.getString(R.string.review_next), (d, w) -> report(a, s, end));
        b.show();
    }
}
