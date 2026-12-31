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

/**
 * Settings → Backup and move: a backup file in Downloads/Buddy, or a restore from one (see Backup). What is in it and
 * what isn't, then the two buttons, always in sight at the bottom with how it goes over them.
 */
public class BackupActivity extends Screen {
    private static final int PICK = 43;
    private LinearLayout body;
    /** How it goes, or how it went; and the day and size of the last backup. */
    private TextView status, last;
    private ScrollView said;
    private Button backup, restore;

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
        ScrollView sv = new ScrollView(this);
        body = column(this);
        body.setPaddingRelative(dp(this, 20), dp(this, 12), dp(this, 20), dp(this, 16));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(root);
        setContentView(protect(frame)); // only the user backs up or restores

        LinearLayout lead = row(this);
        lead.addView(faceTile(this, 48));
        LinearLayout words = column(this);
        words.setPaddingRelative(dp(this, 14), 0, 0, 0);
        TextView file = text(this, getString(R.string.backup_lead), 16, TEXT);
        file.setTypeface(sans(this, 500));
        words.addView(file);
        TextView where = text(this, getString(R.string.backup_lead_where), 14, MUTED);
        where.setPaddingRelative(0, dp(this, 2), 0, 0);
        words.addView(where);
        lead.addView(words, weight1());
        body.addView(lead, full());

        heading(R.string.backup_has);
        LinearLayout in = group(this);
        in.setPaddingRelative(dp(this, 14), dp(this, 7), dp(this, 14), dp(this, 7));
        has(in, R.drawable.ms_chat_bubble, R.string.ui_nav_chats);
        has(in, R.drawable.ms_tune, R.string.ui_nav_settings);
        has(in, R.drawable.ms_notifications, R.string.rules_section);
        has(in, R.drawable.ms_image, R.string.backup_pictures);
        has(in, R.drawable.ms_auto_awesome, R.string.skills_title);
        has(in, R.drawable.ms_folder, R.string.backup_projects);
        has(in, R.drawable.ms_forum, R.string.backup_kept);
        body.addView(in, full());
        LinearLayout care = row(this); // (what is in there that the list doesn't show)
        care.setGravity(Gravity.TOP);
        care.addView(icon(this, R.drawable.ms_key, ACCENT_TEXT, 18));
        TextView pass = text(this, getString(R.string.backup_passwords), 13, TEXT2);
        pass.setPaddingRelative(dp(this, 12), 0, 0, 0);
        care.addView(pass, weight1());
        care.setPaddingRelative(dp(this, 14), dp(this, 12), dp(this, 14), 0);
        body.addView(care, full());

        heading(R.string.backup_has_not);
        hasNot(R.string.backup_signins, R.string.backup_signins_again);
        hasNot(R.string.conn_tab_keys, R.string.backup_keys_again);
        hasNot(R.string.backup_builds, R.string.backup_builds_out);
        if (SetupState.installed(this, "hermes")) { // (its records aren't among the ones a backup takes: Backup.TAR_PARTS)
            TextView hermes = text(this, getString(R.string.backup_hermes), 13, TEXT2);
            hermes.setPaddingRelative(0, dp(this, 6), 0, 0);
            body.addView(hermes, full());
        }

        LinearLayout foot = column(this);
        status = text(this, "", 14, TEXT); // (a file's name or what went wrong can be copied)
        status.setTextIsSelectable(true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        said = new ScrollView(this) { // (what went wrong can be long: the buttons stay in sight)
            @Override
            protected void onMeasure(int w, int h) {
                int most = getResources().getDisplayMetrics().heightPixels / 4;
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(most, MeasureSpec.AT_MOST));
            }
        };
        said.addView(status);
        said.setVisibility(View.GONE);
        LinearLayout.LayoutParams sp = full();
        sp.bottomMargin = dp(this, 12);
        foot.addView(said, sp);
        last = text(this, "", 13, MUTED);
        last.setGravity(Gravity.CENTER);
        last.setPaddingRelative(0, 0, 0, dp(this, 10));
        last.setVisibility(View.GONE);
        foot.addView(last, full());
        backup = button(this, getString(R.string.backup_now), true);
        backup.setOnClickListener(v -> run(true, null));
        foot.addView(backup, big(0));
        restore = button(this, getString(R.string.backup_restore), false);
        restore.setOnClickListener(v -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK));
        foot.addView(restore, big(8));
        TextView replaces = text(this, getString(R.string.backup_restore_short), 13, MUTED);
        replaces.setGravity(Gravity.CENTER);
        replaces.setPaddingRelative(0, dp(this, 8), 0, 0);
        foot.addView(replaces, full());
        android.content.res.Configuration now = getResources().getConfiguration();
        if (now.screenHeightDp < 560 || now.fontScale > 1.4f) { // (low, or large letters: the lists need the room)
            foot.setPaddingRelative(0, dp(this, 24), 0, 0);
            body.addView(foot, full());
        } else {
            foot.setPaddingRelative(dp(this, 20), dp(this, 8), dp(this, 20), dp(this, 20));
            root.addView(foot, full());
        }
        lastOne();
        if (state == null && getIntent().getBooleanExtra("pick", false)) restore.performClick();
    }

    private void heading(int words) {
        TextView h = sectionLabel(this, getString(words));
        h.setPaddingRelative(0, dp(this, 24), 0, dp(this, 8));
        body.addView(h, full());
    }

    /** A line of what is in a backup. */
    private void has(LinearLayout in, int icon, int words) {
        LinearLayout r = row(this);
        r.setMinimumHeight(dp(this, 36));
        r.addView(icon(this, icon, ACCENT_TEXT, 18));
        TextView t = text(this, getString(words), 14, TEXT);
        t.setPaddingRelative(dp(this, 12), dp(this, 4), 0, dp(this, 4));
        r.addView(t, weight1());
        in.addView(r, full());
    }

    /** A line of what isn't, and what to do about it. */
    private void hasNot(int words, int then) {
        LinearLayout r = row(this);
        r.setMinimumHeight(dp(this, 30));
        r.setPaddingRelative(0, dp(this, 4), 0, dp(this, 4));
        TextView t = text(this, getString(words), 14, TEXT);
        t.setMaxWidth(getResources().getDisplayMetrics().widthPixels * 2 / 5);
        r.addView(t);
        TextView d = text(this, getString(then), 13, MUTED);
        d.setGravity(Gravity.END);
        d.setPaddingRelative(dp(this, 12), 0, 0, 0);
        r.addView(d, weight1());
        body.addView(r, full());
    }

    private void say(String what) {
        status.setText(what);
        said.setVisibility(View.VISIBLE);
        // (where the buttons are at the end of the page, it is brought into sight)
        said.post(() -> said.requestRectangleOnScreen(new android.graphics.Rect(0, 0, said.getWidth(), said.getHeight())));
    }

    /** The newest backup of this phone that is still in Downloads/Buddy: its day and size. */
    private void lastOne() {
        new Thread(() -> {
            java.util.List<StorageActivity.BackupFile> files = StorageActivity.backups(this);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || files.isEmpty()) return;
                last.setText(getString(R.string.backup_last, day(this, files.get(0).time)) + " · "
                        + StorageActivity.size(this, files.get(0).size));
                last.setVisibility(View.VISIBLE);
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
        enable(false);
        say(getString(make ? R.string.backup_making : R.string.backup_restoring));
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
                say(m);
                if (!ends) enable(true); // (else the page is gone in a moment)
                if (make) lastOne();
            });
        }, "backup").start();
    }

    private void enable(boolean on) {
        for (Button b : new Button[]{backup, restore}) {
            b.setEnabled(on);
            b.setAlpha(on ? 1f : 0.5f);
        }
    }

    private LinearLayout.LayoutParams big(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 52));
        p.topMargin = dp(this, top);
        return p;
    }
}
