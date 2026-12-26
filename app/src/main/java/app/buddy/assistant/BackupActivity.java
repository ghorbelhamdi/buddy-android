package app.buddy.assistant;

import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import static app.buddy.assistant.Ui.*;

/** Settings → Backup and move: a backup file in Downloads/Buddy, or a restore from one (see Backup). */
public class BackupActivity extends Screen {
    private static final int PICK = 43;
    private LinearLayout body;
    /** How a new backup goes, in its card; how a restore goes, under its row at the end of the page. */
    private TextView status, restoring;
    private ScrollView scroll;
    /** The day of the last backup, and where it is; before there is one, what a backup is. */
    private TextView last, where;
    private Button backup;
    private ListRow restore;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = column(this);
        root.setBackgroundColor(BG);
        LinearLayout top = row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 16), dp(this, 4));
        ImageButton back = iconButton(this, R.drawable.ms_arrow_back, getString(R.string.perms_back));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        back.setOnClickListener(v -> finish());
        top.addView(back);
        TextView t = title(this, getString(R.string.backup_title), 18);
        t.setPaddingRelative(dp(this, 6), 0, 0, 0);
        top.addView(t, weight1());
        root.addView(top, full());
        ScrollView sv = scroll = new ScrollView(this);
        body = column(this);
        body.setPaddingRelative(dp(this, 16), dp(this, 4), dp(this, 16), dp(this, 32));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(root);
        setContentView(protect(frame)); // only the user backs up or restores

        // the last one, and a new one
        LinearLayout newest = group(this);
        newest.setPaddingRelative(dp(this, 16), dp(this, 16), dp(this, 16), dp(this, 16));
        LinearLayout head = row(this);
        LinearLayout words = column(this);
        last = title(this, getString(R.string.backup_title), 17);
        words.addView(last);
        where = text(this, getString(R.string.backup_row), 14, TEXT2);
        where.setPaddingRelative(0, dp(this, 2), 0, 0);
        words.addView(where);
        head.addView(words, weight1());
        head.addView(infoButton(this, getString(R.string.backup_title), getString(R.string.backup_intro) + "\n\n"
                + getString(R.string.backup_left_out)));
        newest.addView(head, full());
        status = said();
        newest.addView(status, gap(12));
        backup = button(this, getString(R.string.backup_now), true);
        backup.setOnClickListener(v -> run(true, null));
        newest.addView(backup, big(16));
        body.addView(newest, full());

        list(R.string.backup_has, R.drawable.ms_check, OK, R.string.backup_has_chats, R.string.backup_has_rules, R.string.backup_has_agents);
        list(R.string.backup_has_not, R.drawable.ms_close, MUTED, R.string.backup_not_keys, R.string.backup_not_builds);

        LinearLayout from = rowGroup(this, CARD, 16);
        restore = linkRow(this, getString(R.string.backup_restore), getString(R.string.backup_restore_short), null,
                v -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK));
        from.addView(restore);
        body.addView(from, gap(20));
        restoring = said();
        restoring.setPaddingRelative(dp(this, 4), 0, dp(this, 4), 0);
        body.addView(restoring, gap(12));
        lastOne();
        if (state == null && getIntent().getBooleanExtra("pick", false)) restore.performClick();
    }

    /** How it goes: a file's name or what went wrong can be copied. Hidden until there is something to say. */
    private TextView said() {
        TextView t = text(this, "", 14, TEXT);
        t.setTextIsSelectable(true);
        t.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        t.setVisibility(View.GONE);
        return t;
    }

    /** Writes it, and brings what is at the end of the page into sight. */
    private void say(TextView where, String what) {
        where.setText(what);
        where.setVisibility(View.VISIBLE);
        if (where == restoring) scroll.post(() -> scroll.smoothScrollTo(0, body.getHeight()));
    }

    /** What is in a backup, or isn't: a heading, then a line for each with a sign before it. */
    private void list(int heading, int icon, int color, int... lines) {
        TextView h = sectionLabel(this, getString(heading));
        h.setPaddingRelative(dp(this, 4), dp(this, 20), dp(this, 4), dp(this, 8));
        body.addView(h, full());
        LinearLayout c = group(this);
        c.setPaddingRelative(dp(this, 16), dp(this, 4), dp(this, 16), dp(this, 16));
        for (int line : lines) {
            LinearLayout r = row(this);
            r.setGravity(Gravity.TOP);
            r.addView(icon(this, icon, color, 20));
            TextView t = text(this, getString(line), 14, TEXT2);
            t.setPaddingRelative(dp(this, 12), 0, 0, 0);
            r.addView(t, weight1());
            c.addView(r, gap(12));
        }
        body.addView(c, full());
    }

    /** The newest backup of this phone that is still in Downloads/Buddy: its day and size. */
    private void lastOne() {
        new Thread(() -> {
            java.util.List<StorageActivity.BackupFile> files = StorageActivity.backups(this);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || files.isEmpty()) return;
                last.setText(getString(R.string.backup_last, day(this, files.get(0).time)));
                where.setText(getString(R.string.backup_last_where, StorageActivity.size(this, files.get(0).size)));
            });
        }, "last-backup").start();
    }

    /** "20 December", in the phone's language; with the year when it isn't this one. */
    static String day(android.content.Context c, long time) {
        return android.text.format.DateUtils.formatDateTime(c, time, android.text.format.DateUtils.FORMAT_SHOW_DATE);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != PICK || res != RESULT_OK || data == null || data.getData() == null) return;
        android.net.Uri uri = data.getData();
        confirmSheet(this, getString(R.string.backup_restore_title), getString(R.string.backup_restore_text),
                getString(R.string.backup_restore_action), true, true, () -> run(false, uri));
    }

    private void run(boolean make, android.net.Uri from) {
        backup.setEnabled(false);
        restore.setEnabled(false);
        restore.setAlpha(0.5f);
        status.setVisibility(View.GONE); // (what is left from the last time)
        restoring.setVisibility(View.GONE);
        TextView at = make ? status : restoring;
        say(at, getString(make ? R.string.backup_making : R.string.backup_restoring));
        new Thread(() -> {
            String msg;
            boolean restored = false; // (then Buddy starts again in a moment: Backup sees to it)
            try {
                if (make) {
                    msg = getString(R.string.backup_made, Backup.create(this));
                    if (Backup.opencodeLeftOut) msg += "\n" + getString(R.string.backup_opencode_left_out);
                } else {
                    boolean all = Backup.restore(this, from);
                    msg = getString(all ? R.string.backup_restored : R.string.backup_restored_no_linux);
                    // (installing OpenCode then helps only when Node was missing; otherwise the two files didn't fit together)
                    if (Backup.opencodeLeftOut) msg = getString(Backup.opencodeNoNode ? R.string.backup_opencode_kept
                            : R.string.backup_opencode_not_restored) + "\n" + msg;
                    restored = true;
                }
            } catch (Exception e) {
                msg = getString(R.string.backup_failed, String.valueOf(e.getMessage()));
            }
            final String m = msg;
            final boolean ends = restored;
            runOnUiThread(() -> {
                if (isDestroyed()) { // (left, or built again: this one's words are seen by nobody)
                    android.widget.Toast.makeText(getApplicationContext(), m, android.widget.Toast.LENGTH_LONG).show();
                    return;
                }
                say(at, m);
                if (!ends) { // (else the page is gone in a moment)
                    backup.setEnabled(true);
                    restore.setEnabled(true);
                    restore.setAlpha(1f);
                }
                if (make) lastOne();
            });
        }, "backup").start();
    }

    private LinearLayout.LayoutParams big(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 52));
        p.topMargin = dp(this, top);
        return p;
    }

    private LinearLayout.LayoutParams gap(int top) {
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, top);
        return p;
    }
}
