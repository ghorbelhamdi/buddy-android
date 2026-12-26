package app.buddy.assistant;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.icu.util.MeasureUnit;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static app.buddy.assistant.Ui.*;

/**
 * Settings → Backup and about → Storage (issue #85): what Buddy keeps on this phone, chat by chat and shared, and what
 * can be freed. Sizes fill in as they are measured (Storage). Every delete asks first, nothing runs while something
 * could be using what it removes, and the screen and its sheets are off-limits to agents (protect): only the user frees
 * space. A chat's sheet (chatSheet) and the delete sheet (deleteChatSheet) open from the chat list's long press too.
 */
public class StorageActivity extends Screen {
    /** Chats shown before "Show all chats". */
    private static final int FIRST = 20;
    /** What Buddy may use before it tells the user, in GB (0: never; CachePolicy.over knows them). */
    private static final int[] LIMITS = {0, 5, 8, 10, 15};
    private static final ExecutorService measurer = Executors.newSingleThreadExecutor();
    private static final ExecutorService clearer = Executors.newSingleThreadExecutor();

    private ChatHub hub;
    private TextView uses, freeText, progress, chatsHead, freeHead, useHead;
    private LinearLayout chatsCard, freeCard, useCard, upkeepCard, upkeep;
    private FilePlaces.Tally stop = new FilePlaces.Tally();
    /** The measuring under way: what an earlier one still posts is dropped. */
    private int gen;
    private long total = -1, free = -1;
    private final Map<String, Long> shared = new LinkedHashMap<>();
    private final List<ChatRow> chats = new ArrayList<>();
    private List<BackupFile> backups = new ArrayList<>();
    private boolean done, showAll, renderPosted;
    /**
     * A Clear or Delete under way (on clearer). Static, as the job: a page made again meanwhile (rotation, dark mode)
     * waits for it too, and is the one measured again when it ends (live).
     */
    static volatile boolean clearing; // (read by the automatic cleanup's thread too)
    /** The page open now (main thread only): what a job that ended measures again. */
    private static StorageActivity live;

    private static final class ChatRow {
        final Storage.Chat chat;
        final Storage.Parts parts;

        ChatRow(Storage.Chat chat, Storage.Parts parts) {
            this.chat = chat;
            this.parts = parts;
        }
    }

    /** A backup this install made, in Downloads/Buddy (Android shows an app only its own files there). */
    static final class BackupFile {
        Uri uri;
        String name;
        long size, time;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        hub = ChatHub.get(this);
        live = this;
        LinearLayout root = column(this);
        root.setBackgroundColor(BG);
        LinearLayout top = row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 16), dp(this, 4));
        ImageButton back = iconButton(this, R.drawable.ms_arrow_back, getString(R.string.perms_back));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        back.setOnClickListener(v -> finish());
        top.addView(back);
        TextView t = title(this, getString(R.string.storage_title), 18);
        t.setPaddingRelative(dp(this, 6), 0, 0, 0);
        top.addView(t, weight1());
        root.addView(top, full());
        ScrollView sv = new ScrollView(this);
        LinearLayout body = column(this);
        body.setPaddingRelative(dp(this, 16), dp(this, 4), dp(this, 16), dp(this, 32));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(root);
        setContentView(protect(frame)); // only the user frees space

        LinearLayout head = card(this);
        head.setPaddingRelative(dp(this, 18), dp(this, 16), dp(this, 18), dp(this, 16));
        uses = title(this, getString(R.string.storage_measuring_short), 22);
        head.addView(uses, full());
        freeText = text(this, "", 14, MUTED);
        freeText.setPaddingRelative(0, dp(this, 4), 0, 0);
        head.addView(freeText, full());
        progress = text(this, "", 13, MUTED);
        progress.setPaddingRelative(0, dp(this, 4), 0, 0);
        head.addView(progress, full());
        body.addView(head, full());

        upkeepCard = card(this);
        LinearLayout.LayoutParams up = full();
        up.topMargin = dp(this, 12);
        body.addView(upkeepCard, up);
        renderUpkeep();

        chatsHead = section(this, getString(R.string.storage_chats));
        body.addView(chatsHead, full());
        chatsCard = card(this);
        body.addView(chatsCard, full());
        freeHead = section(this, getString(R.string.storage_can_free));
        body.addView(freeHead, full());
        freeCard = card(this);
        body.addView(freeCard, full());
        useHead = section(this, getString(R.string.storage_in_use));
        body.addView(useHead, full());
        useCard = card(this);
        body.addView(useCard, full());
        measure();
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        live = this; // (back on top: a page opened over it may have gone)
        if (!clearing) measure(); // (back from Files or the models: something may have gone)
    }

    @Override
    protected void onDestroy() {
        stop.stop = true;
        if (live == this) live = null;
        super.onDestroy();
    }

    /** Measures again on the page open now, if one is (not on one that's gone: its walk would never be stopped). */
    static void remeasure() {
        StorageActivity a = live;
        if (a != null && !a.isFinishing() && !a.isDestroyed()) a.measure();
    }

    // ---------------------------------------------------------------- measuring

    private void measure() {
        stop.stop = true;
        final FilePlaces.Tally st = stop = new FilePlaces.Tally();
        final int g = ++gen;
        total = free = -1;
        shared.clear();
        chats.clear();
        done = false;
        final List<Storage.Chat> snap = Storage.snapshot(hub);
        final Context app = getApplicationContext();
        render();
        renderUpkeepOptions();
        measurer.execute(() -> {
            if (st.stop) return;
            final long t = Storage.total(app), f = Storage.free(app);
            post(g, () -> {
                total = t;
                free = f;
            });
            final List<BackupFile> b = backups(app);
            post(g, () -> backups = b);
            for (Map.Entry<String, File[]> e : Storage.sharedParts(app).entrySet()) {
                long n = 0;
                for (File x : e.getValue()) n += Storage.size(x, st);
                final long bytes = n;
                if (st.stop) return;
                post(g, () -> shared.put(e.getKey(), bytes));
            }
            Storage.Records rec = Linux.installed(app) ? new Storage.Records(app, st) : null;
            for (Storage.Chat ch : snap) {
                final Storage.Parts p = Storage.measure(app, ch, rec, st, false);
                if (st.stop) return;
                post(g, () -> chats.add(new ChatRow(ch, p)));
            }
            post(g, () -> done = true);
        });
    }

    private void post(int g, Runnable r) {
        runOnUiThread(() -> {
            if (g != gen || isFinishing() || isDestroyed()) return;
            r.run();
            if (done) render();
            else if (!renderPosted) {
                renderPosted = true;
                uses.postDelayed(() -> {
                    renderPosted = false;
                    render();
                }, 400);
            }
        });
    }

    /** Measured so far, each byte once (a chat's agent records and steps are in the shared rows). */
    private long measured() {
        long n = 0;
        for (long v : shared.values()) n += v;
        for (ChatRow r : chats) n += r.parts.counted();
        return n;
    }

    // ---------------------------------------------------------------- the page

    private void render() {
        if (isFinishing() || isDestroyed()) return;
        long sofar = measured();
        uses.setText(total >= 0 ? getString(R.string.storage_uses, size(this, total))
                : done ? getString(R.string.storage_uses, size(this, sofar)) : getString(R.string.storage_measuring_short));
        freeText.setText(free >= 0 ? getString(R.string.storage_free, size(this, free)) : "");
        freeText.setVisibility(free >= 0 ? View.VISIBLE : View.GONE);
        progress.setText(getString(R.string.storage_measuring, size(this, sofar)));
        progress.setVisibility(done ? View.GONE : View.VISIBLE);
        renderChats();
        renderShared();
    }

    // ---------------------------------------------------------------- the automatic cleanup (Maintenance)

    private void renderUpkeep() {
        upkeepCard.removeAllViews();
        upkeepCard.addView(switchRow(this, getString(R.string.maint_title), getString(R.string.maint_info),
                Maintenance.enabled(this), on -> {
                    if (Maintenance.set(this, on)) {
                        renderUpkeepOptions();
                        return;
                    }
                    Toast.makeText(this, R.string.maint_failed, Toast.LENGTH_LONG).show();
                    renderUpkeep(); // (the switch goes back)
                }), full());
        upkeep = column(this);
        upkeepCard.addView(upkeep, full());
        renderUpkeepOptions();
    }

    /** Only while it is on: what it does, what it tells the user, and what it did. */
    private void renderUpkeepOptions() {
        upkeep.removeAllViews();
        if (!Maintenance.enabled(this)) return;
        final android.content.SharedPreferences p = Maintenance.prefs(this);
        TextView about = text(this, getString(R.string.maint_details,
                Maintenance.unit(this, CachePolicy.CLEAR / 1_000_000, MeasureUnit.MEGABYTE)), 13, MUTED);
        about.setPaddingRelative(dp(this, 16), 0, dp(this, 16), dp(this, 14));
        upkeep.addView(about, full());
        upkeep.addView(divider(this), lineParams(this));
        upkeep.addView(switchRow(this, getString(R.string.maint_growth), getString(R.string.maint_rate,
                        Maintenance.unit(this, 1, MeasureUnit.GIGABYTE)),
                p.getBoolean("growth", true), v -> p.edit().putBoolean("growth", v).apply()), full());
        upkeep.addView(divider(this), lineParams(this));
        upkeep.addView(switchRow(this, getString(R.string.maint_residue), getString(R.string.maint_residue_info,
                        Maintenance.unit(this, CachePolicy.LEFT / 1_000_000, MeasureUnit.MEGABYTE)),
                p.getBoolean("left", true), v -> p.edit().putBoolean("left", v).apply()), full());
        upkeep.addView(divider(this), lineParams(this));
        LinearLayout limit = column(this);
        limit.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        limit.addView(title(this, getString(R.string.maint_limit), 15), full());
        String[][] options = new String[LIMITS.length][];
        for (int i = 0; i < LIMITS.length; i++) options[i] = new String[]{"" + LIMITS[i], LIMITS[i] == 0
                ? getString(R.string.maint_off) : Maintenance.unit(this, LIMITS[i], MeasureUnit.GIGABYTE)};
        LinearLayout.LayoutParams lp = full();
        lp.topMargin = dp(this, 10);
        limit.addView(segmented(this, options, "" + p.getInt("limit", 0), false, v -> {
            p.edit().putInt("limit", Integer.parseInt(v)).apply();
            renderUpkeepOptions();
        }), lp);
        upkeep.addView(limit, full());
        upkeep.addView(divider(this), lineParams(this));
        String status = Maintenance.status(this);
        TextView did = text(this, (status.isEmpty() ? "" : status + "\n") + p.getString("history", getString(R.string.maint_empty)), 13, MUTED);
        did.setPaddingRelative(dp(this, 16), dp(this, 12), dp(this, 16), dp(this, 14));
        upkeep.addView(did, full());
    }

    private void renderChats() {
        chatsCard.removeAllViews();
        List<ChatRow> l = new ArrayList<>(chats);
        Collections.sort(l, (a, b) -> Long.compare(b.parts.total(), a.parts.total()));
        long sum = 0;
        for (ChatRow r : l) sum += r.parts.total();
        chatsHead.setText(l.isEmpty() ? getString(R.string.storage_chats)
                : getResources().getQuantityString(R.plurals.storage_chats_count, l.size(), l.size(), size(this, sum)));
        boolean any = false;
        int shown = 0;
        for (ChatRow r : l) {
            if (!showAll && shown >= FIRST) break;
            final Sessions.Session ses = hub.sessions.find(r.chat.id);
            if (ses == null) continue;
            String sub = r.chat.agent + " · " + size(this, r.parts.total());
            if (r.chat.archived) sub += " · " + getString(R.string.main_archived_title);
            if (any) chatsCard.addView(divider(this), lineParams(this));
            chatsCard.addView(partRow(this, r.chat.label, sub, -1, null, true, null,
                    () -> chatSheet(this, ses, StorageActivity::remeasure)), full());
            any = true;
            shown++;
        }
        if (!showAll && l.size() > FIRST) {
            chatsCard.addView(divider(this), lineParams(this));
            TextView more = text(this, getString(R.string.storage_show_all), 15, ACCENT_TEXT);
            more.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
            more.setBackgroundResource(ripple(this, false));
            more.setOnClickListener(v -> {
                showAll = true;
                renderChats();
            });
            chatsCard.addView(more, full());
        }
        chatsHead.setVisibility(l.isEmpty() && done ? View.GONE : View.VISIBLE);
        chatsCard.setVisibility(any ? View.VISIBLE : View.GONE);
    }

    /** What isn't a chat's, the largest first: what the user can free, then what is only there to know. */
    private void renderShared() {
        final boolean busy = clearing || Maintenance.cleaning.get() || Storage.busy(hub);
        final boolean remote = !busy && Storage.remoteBusy();
        List<Map.Entry<String, Long>> l = new ArrayList<>(shared.entrySet());
        Collections.sort(l, (a, b) -> Long.compare(b.getValue(), a.getValue()));
        List<View> rows = new ArrayList<>(), used = new ArrayList<>();
        for (Map.Entry<String, Long> e : l) {
            if (e.getValue() <= 0) continue;
            View v = sharedRow(e.getKey(), e.getValue(), busy, remote);
            if (v != null) (e.getKey().startsWith("agent:") ? used : rows).add(v);
        }
        if (done && total >= 0) {
            long rest = Math.max(0, total - measured());
            if (rest > 0) used.add(partRow(this, getString(R.string.storage_rest), getString(R.string.storage_rest_info),
                    rest, null, true, null, null));
        }
        if (!backups.isEmpty()) {
            long b = 0;
            for (BackupFile f : backups) b += f.size;
            rows.add(partRow(this, getString(R.string.storage_backups),
                    getResources().getQuantityString(R.plurals.storage_backups_count, backups.size(), backups.size()),
                    b, null, true, null, this::backupsSheet));
        }
        fill(freeHead, freeCard, rows);
        fill(useHead, useCard, used);
    }

    private void fill(View head, LinearLayout card, List<View> rows) {
        card.removeAllViews();
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) card.addView(divider(this), lineParams(this));
            card.addView(rows.get(i), full());
        }
        head.setVisibility(rows.isEmpty() ? View.GONE : View.VISIBLE);
        card.setVisibility(rows.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private View sharedRow(final String key, final long bytes, boolean busy, boolean remote) {
        final String busyInfo = getString(R.string.storage_busy);
        switch (key) {
            case "models":
                return partRow(this, getString(R.string.storage_models), getString(R.string.storage_models_info), bytes,
                        null, true, null, () -> startActivity(new Intent(this, OnPhoneActivity.class)));
            case "browser":
                return partRow(this, getString(R.string.storage_browser), busy ? busyInfo : getString(R.string.storage_browser_info),
                        bytes, getString(R.string.browser_wipe_action), !busy, () -> confirmSheet(this,
                                getString(R.string.browser_wipe_title), getString(R.string.browser_wipe_body),
                                getString(R.string.browser_wipe_action), true, true, () -> clear(key, true, () -> {
                                    Browser.wipe(getApplicationContext());
                                    return null;
                                })), null);
            case "caches":
                return partRow(this, getString(R.string.storage_caches), busy ? busyInfo : getString(R.string.storage_caches_info),
                        bytes, getString(R.string.storage_clear), !busy, () -> confirmSheet(this,
                                getString(R.string.storage_caches_title), getString(R.string.storage_caches_body, size(this, bytes)),
                                getString(R.string.storage_clear), true, true,
                                () -> clear(key, true, () -> Storage.clearCaches(getApplicationContext()))), null);
            case "tmp":
                return partRow(this, getString(R.string.storage_tmp), busy ? busyInfo : remote
                                ? getString(R.string.storage_busy_remote) : getString(R.string.storage_tmp_info),
                        bytes, getString(R.string.storage_clear), !busy && !remote, () -> confirmSheet(this,
                                getString(R.string.storage_tmp_title), getString(R.string.storage_tmp_body, size(this, bytes)),
                                getString(R.string.storage_clear), true, true,
                                () -> clear(key, true, () -> Storage.clearTmp(getApplicationContext()))), null);
            case "android": // (no Remove when only the user's own files are left there)
                return partRow(this, getString(R.string.storage_android), busy ? busyInfo : getString(R.string.storage_android_info),
                        bytes, Storage.hasAndroidTools(this) ? getString(R.string.setup_remove) : null, !busy, () -> confirmSheet(this,
                                getString(R.string.storage_android_title), getString(R.string.storage_android_body),
                                getString(R.string.setup_remove), true, true,
                                () -> clear(key, true, () -> Storage.clearAndroid(getApplicationContext()))), null);
            case "steps":
                return partRow(this, getString(R.string.storage_steps), getString(R.string.storage_steps_info), bytes,
                        getString(R.string.main_delete_action), !clearing, () -> confirmSheet(this,
                                getString(R.string.storage_steps_title), getString(R.string.storage_steps_body),
                                getString(R.string.main_delete_action), true, true, () -> {
                                    // (a chat working keeps its own: its run is writing them. Which ones is taken
                                    // when the delete starts, not at the tap: a run may have started in between)
                                    clear(key, false, () -> {
                                        Set<String> working = Storage.runningNow(getApplicationContext());
                                        if (working == null) return getString(R.string.storage_busy);
                                        Storage.deleteSteps(getApplicationContext(), working);
                                        return null;
                                    });
                                }), null);
            case "projects":
                return partRow(this, getString(R.string.files_projects), getString(R.string.storage_projects_info), bytes,
                        getString(R.string.storage_open), true, () -> startActivity(new Intent(this, FilesActivity.class)), null);
            default:
                if (!key.startsWith("agent:")) return null;
                return partRow(this, Account.nameOf(key.substring(6)), getString(R.string.storage_agent_info), bytes,
                        null, true, null, null);
        }
    }

    /** What a Clear or Delete runs (on the worker): null, or the words for what went wrong, as they came. */
    private interface Job {
        String run() throws Exception;
    }

    /**
     * Frees one shared part on the worker: checked again for something using it first (guarded), then measured again
     * for what it freed. The error, if any, is shown as it came; nothing is tried again.
     */
    private void clear(final String key, final boolean guarded, final Job job) {
        if (clearing) return;
        if (Maintenance.cleaning.get()) { // (the automatic cleanup, at the same files)
            Toast.makeText(this, R.string.storage_busy, Toast.LENGTH_LONG).show();
            return;
        }
        final boolean tmp = "tmp".equals(key);
        if (guarded && (Storage.busy(hub) || tmp && Storage.remoteBusy())) {
            Toast.makeText(this, Storage.busy(hub) ? R.string.storage_busy : R.string.storage_busy_remote, Toast.LENGTH_LONG).show();
            render();
            return;
        }
        clearing = true;
        stop.stop = true; // (the measuring stops: it starts again after)
        render();
        final Context app = getApplicationContext();
        final Long before = shared.get(key);
        clearer.execute(() -> {
            String err;
            boolean wasBusy = false;
            if (guarded && Storage.busyNow(app, tmp)) {
                err = null;
                wasBusy = true;
            } else {
                try {
                    err = job.run();
                } catch (Exception e) {
                    err = FilePlaces.why(e);
                }
            }
            long after = 0;
            File[] files = Storage.sharedParts(app).get(key);
            if (files != null) for (File f : files) after += Storage.size(f, null);
            final long freed = Math.max(0, (before == null ? 0 : before) - after);
            final String e = err;
            final boolean b = wasBusy;
            runOnUiThread(() -> {
                clearing = false;
                if (b) Toast.makeText(app, tmp && !Storage.busy(hub) ? R.string.storage_busy_remote : R.string.storage_busy,
                        Toast.LENGTH_LONG).show();
                else if (e != null) Toast.makeText(app, app.getString(R.string.storage_failed, e), Toast.LENGTH_LONG).show();
                else Toast.makeText(app, app.getString(R.string.storage_freed, size(app, freed)), Toast.LENGTH_SHORT).show();
                remeasure();
            });
        });
    }

    // ---------------------------------------------------------------- backups

    static List<BackupFile> backups(Context c) {
        List<BackupFile> l = new ArrayList<>();
        String[] cols = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_MODIFIED};
        try (Cursor cur = c.getContentResolver().query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cols,
                MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ? AND " + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?",
                new String[]{"Download/Buddy/%", "buddy-backup-%.zip"}, MediaStore.MediaColumns.DATE_MODIFIED + " DESC")) {
            while (cur != null && cur.moveToNext()) {
                BackupFile f = new BackupFile();
                f.uri = android.content.ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cur.getLong(0));
                f.name = cur.getString(1);
                f.size = cur.getLong(2);
                f.time = cur.getLong(3) * 1000;
                l.add(f);
            }
        } catch (Exception ignored) {
        }
        return l;
    }

    private void backupsSheet() {
        LinearLayout c = column(this);
        c.addView(title(this, getString(R.string.storage_backups), 18));
        TextView info = text(this, getString(R.string.storage_backups_info), 14, MUTED);
        info.setPaddingRelative(0, dp(this, 4), 0, dp(this, 8));
        c.addView(info);
        final Dialog[] d = new Dialog[1];
        for (final BackupFile f : backups) {
            LinearLayout r = row(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPaddingRelative(dp(this, 4), dp(this, 8), 0, dp(this, 8));
            LinearLayout t = column(this);
            TextView name = single(text(this, f.name, 15, TEXT));
            name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            t.addView(name);
            t.addView(text(this, size(this, f.size) + " · " + android.text.format.DateUtils.formatDateTime(this, f.time,
                    android.text.format.DateUtils.FORMAT_SHOW_DATE | android.text.format.DateUtils.FORMAT_SHOW_TIME), 13, MUTED));
            r.addView(t, weight1());
            ImageButton del = iconButton(this, R.drawable.ms_delete, getString(R.string.main_delete_action), ERR);
            del.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
            del.setOnClickListener(v -> {
                d[0].dismiss();
                confirmSheet(this, getString(R.string.storage_backup_delete), f.name, getString(R.string.main_delete_action),
                        true, true, () -> deleteBackup(f));
            });
            r.addView(del);
            c.addView(r, full());
        }
        d[0] = bottomSheet(this, protect(c));
        d[0].show();
    }

    private void deleteBackup(final BackupFile f) {
        if (clearing) return;
        clearing = true;
        render();
        final Context app = getApplicationContext();
        clearer.execute(() -> {
            String err = null;
            try {
                if (app.getContentResolver().delete(f.uri, null, null) < 1) err = f.name;
            } catch (Exception e) {
                err = FilePlaces.why(e);
            }
            final String e = err;
            runOnUiThread(() -> {
                clearing = false;
                Toast.makeText(app, e != null ? app.getString(R.string.storage_failed, e)
                        : app.getString(R.string.storage_freed, size(app, f.size)), Toast.LENGTH_LONG).show();
                remeasure();
            });
        });
    }

    // ---------------------------------------------------------------- a chat's sheet

    /**
     * One chat's parts: its folder, files, steps, its agent's record of it, its team. Measured when it opens (just
     * this chat: well under a second). changed: run after something of it was deleted (may be null).
     */
    static void chatSheet(final Activity a, final Sessions.Session ses, final Runnable changed) {
        final ChatHub hub = ChatHub.get(a);
        final Storage.Chat ch = Storage.snapshot(hub, ses);
        LinearLayout c = column(a);
        c.addView(single(title(a, ch.label, 18)));
        final TextView sub = text(a, a.getString(R.string.storage_measuring_short), 14, MUTED);
        sub.setPaddingRelative(0, dp(a, 4), 0, dp(a, 8));
        c.addView(sub);
        final LinearLayout rows = column(a);
        c.addView(rows, full());
        Button del = button(a, a.getString(R.string.storage_delete_chat), false);
        del.setTextColor(ERR);
        del.setBackground(rounded(a, ERR_SOFT, 12));
        LinearLayout.LayoutParams delP = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(a, 48));
        delP.topMargin = dp(a, 12);
        c.addView(del, delP);
        final Dialog d = bottomSheet(a, protect(c));
        final FilePlaces.Tally stop = new FilePlaces.Tally();
        d.setOnDismissListener(x -> stop.stop = true);
        del.setOnClickListener(v -> {
            d.dismiss();
            deleteChatSheet(a, ses, changed);
        });
        d.show();
        final Context app = a.getApplicationContext();
        new Thread(() -> {
            Storage.Records rec = Linux.installed(app) ? new Storage.Records(app, stop) : null;
            final Storage.Parts p = Storage.measure(app, ch, rec, stop, true);
            a.runOnUiThread(() -> {
                if (stop.stop || a.isFinishing()) return;
                sub.setText(a.getString(R.string.storage_chat_total, ch.agent, size(a, p.all())));
                fillChat(a, rows, ses, ch, p, changed);
            });
        }, "chat-storage").start();
    }

    private static void fillChat(Activity a, LinearLayout rows, Sessions.Session ses, Storage.Chat ch,
                                 Storage.Parts p, Runnable changed) {
        if (!ch.folder.isEmpty()) {
            final String path = FilePlaces.WORK + "/" + ch.folder;
            Runnable open = () -> a.startActivity(new Intent(a, FilesActivity.class).putExtra(FilesActivity.EXTRA_PATH, path));
            if (ch.own != null) rows.addView(partRow(a, a.getString(R.string.storage_chat_folder), ch.folder, p.folder,
                    a.getString(R.string.storage_open), true, open, null), full());
            else if (ch.sharedFolder) rows.addView(partRow(a, a.getString(R.string.storage_chat_works_in, ch.folder),
                    a.getString(R.string.storage_chat_shared), -1, a.getString(R.string.storage_open), true, open, null), full());
        }
        if (p.incoming > 0) {
            final String path = "/root/.buddy/sessions/" + ch.id + "/incoming";
            rows.addView(partRow(a, a.getString(R.string.storage_chat_incoming),
                    ch.keepFiles && !ch.incognito ? a.getString(R.string.storage_chat_incoming_kept) : null, p.incoming,
                    a.getString(R.string.storage_open), true, () -> a.startActivity(new Intent(a, FilesActivity.class)
                            .putExtra(FilesActivity.EXTRA_CHAT, ch.id).putExtra(FilesActivity.EXTRA_PATH, path)), null), full());
        }
        if (p.attachments + p.linuxAttachments > 0) rows.addView(partRow(a, a.getString(R.string.storage_chat_attachments),
                null, p.attachments + p.linuxAttachments, null, true, null, null), full());
        if (p.steps > 0) {
            final View[] row = new View[1];
            row[0] = partRow(a, a.getString(R.string.storage_steps), null, p.steps, a.getString(R.string.main_delete_action),
                    !ch.running, () -> confirmSheet(a, a.getString(R.string.storage_steps_title),
                            a.getString(R.string.storage_steps_body_one), a.getString(R.string.main_delete_action), true, true, () -> {
                                if (ses.running) { // (its run started meanwhile: it is writing them)
                                    Toast.makeText(a, R.string.storage_busy, Toast.LENGTH_LONG).show();
                                    return;
                                }
                                final Context app = a.getApplicationContext();
                                clearer.execute(() -> {
                                    StepLog.deleteChat(app, ch.id);
                                    a.runOnUiThread(() -> {
                                        Toast.makeText(app, app.getString(R.string.storage_freed, size(app, p.steps)),
                                                Toast.LENGTH_SHORT).show();
                                        row[0].setVisibility(View.GONE);
                                        if (changed != null) changed.run();
                                    });
                                });
                            }), null);
            rows.addView(row[0], full());
        }
        if (p.record > 0 || p.recordInDb) { // (every agent's it had: forget removes them all)
            boolean several = p.recordAgents.size() > 1;
            rows.addView(partRow(a, several ? a.getString(R.string.storage_chat_records)
                            : a.getString(R.string.storage_chat_record, recordAgent(p.recordAgents, ch)),
                    several ? names(p.recordAgents) : p.record > 0 ? null
                            : a.getString(R.string.storage_chat_record_db, recordAgent(p.recordAgents, ch)),
                    p.record > 0 ? p.record : -1, null, true, null, null), full());
        }
        if (p.working > 0) rows.addView(partRow(a, a.getString(R.string.storage_chat_working), null, p.working,
                null, true, null, null), full());
        if (p.messages > 0) rows.addView(partRow(a, a.getString(R.string.storage_chat_messages), null, p.messages,
                null, true, null, null), full());
        if (p.team > 0) rows.addView(partRow(a, a.getString(R.string.storage_chat_team), null, p.team,
                null, true, null, null), full());
    }

    // ---------------------------------------------------------------- deleting a chat

    /**
     * Deleting a chat. One with a folder of its own that has something in it asks whether the folder goes too (ticked:
     * it is that chat's alone); a project folder, or one another chat works in, is never offered. When its agent keeps
     * a record of the conversation, it asks whether that goes too (not ticked: the agent could pick it up again, and an
     * adopted terminal conversation is the user's own). An incognito chat always takes both. changed may be null.
     */
    static void deleteChatSheet(final Activity a, final Sessions.Session ses, final Runnable changed) {
        final ChatHub hub = ChatHub.get(a);
        final Storage.Chat ch = Storage.snapshot(hub, ses);
        final Context app = a.getApplicationContext();
        new Thread(() -> {
            final long size = ch.own == null || ch.incognito ? 0 : Storage.folderSize(ch.own); // (incognito: it goes anyway)
            long rec = 0;
            final boolean[] inDb = {false};
            final Set<String> agents = new java.util.LinkedHashSet<>(); // (its members' and earlier agents' too)
            if (!ch.incognito && Linux.installed(app) && FilePlaces.validChat(ch.id)) {
                Storage.Records r = new Storage.Records(app, new FilePlaces.Tally());
                File base = new File(Linux.root(app), "root/.buddy/sessions");
                rec = r.of(new File(base, ch.id), inDb, agents);
                for (Storage.Chat m : ch.members) if (FilePlaces.validChat(m.id)) rec += r.of(new File(base, m.id), inDb, agents);
            }
            final long record = rec;
            a.runOnUiThread(() -> {
                if (a.isFinishing()) return;
                final Runnable after = () -> {
                    if (changed != null) changed.run();
                };
                boolean recordRow = record > 0 || inDb[0];
                if (size <= 0 && !recordRow) {
                    confirmSheet(a, a.getString(R.string.main_delete_title), ses.label(), a.getString(R.string.main_delete_action),
                            true, true, () -> {
                                hub.delete(ses);
                                after.run();
                            });
                    return;
                }
                LinearLayout c = column(a);
                c.addView(title(a, a.getString(R.string.main_delete_title), 18));
                TextView name = text(a, ses.label(), 14, MUTED);
                name.setPaddingRelative(0, dp(a, 4), 0, dp(a, 8));
                c.addView(name);
                final boolean[] with = {size > 0}, forget = {false};
                if (size > 0) {
                    LinearLayout sw = switchRow(a, a.getString(R.string.delete_own_folder),
                            a.getString(R.string.delete_own_folder_info,
                                    size(a, size).replace(' ', '\u00a0')), true, on -> with[0] = on); // (the size on one line)
                    sw.setPaddingRelative(dp(a, 4), dp(a, 8), dp(a, 4), dp(a, 12));
                    c.addView(sw, full());
                }
                if (recordRow) {
                    String what = record > 0 ? size(a, record) : a.getString(R.string.storage_chat_record_db,
                            agents.size() > 1 ? names(agents) : recordAgent(agents, ch));
                    boolean several = agents.size() > 1;
                    LinearLayout sw = switchRow(a, several ? a.getString(R.string.delete_agent_records)
                                    : a.getString(R.string.delete_agent_record, recordAgent(agents, ch)),
                            several ? a.getString(R.string.delete_agent_records_info, what, names(agents))
                                    : a.getString(R.string.delete_agent_record_info, what), false, on -> forget[0] = on);
                    sw.setPaddingRelative(dp(a, 4), dp(a, 8), dp(a, 4), dp(a, 12));
                    c.addView(sw, full());
                }
                final Dialog[] d = new Dialog[1];
                LinearLayout btns = row(a);
                Button no = button(a, a.getString(android.R.string.cancel), false);
                Button yes = button(a, a.getString(R.string.main_delete_action), false);
                yes.setTextColor(ERR); // (as every sheet that deletes)
                yes.setBackground(rounded(a, ERR_SOFT, 12));
                btns.addView(no, new LinearLayout.LayoutParams(0, dp(a, 48), 1));
                LinearLayout.LayoutParams yp = new LinearLayout.LayoutParams(0, dp(a, 48), 1);
                yp.setMarginStart(dp(a, 10));
                btns.addView(yes, yp);
                c.addView(btns, full());
                d[0] = bottomSheet(a, protect(c));
                no.setOnClickListener(v -> d[0].dismiss());
                yes.setOnClickListener(v -> {
                    d[0].dismiss();
                    hub.delete(ses, with[0], forget[0]);
                    after.run();
                });
                d[0].show();
            });
        }, "chat-delete-sizes").start();
    }

    /** The one agent whose record it is (the chat's agent when none was found by name). */
    private static String recordAgent(Set<String> agents, Storage.Chat ch) {
        return agents.size() == 1 ? Account.nameOf(agents.iterator().next()) : ch.agent;
    }

    private static String names(Set<String> agents) {
        List<String> l = new ArrayList<>();
        for (String x : agents) l.add(Account.nameOf(x));
        return TextUtils.join(", ", l);
    }

    // ---------------------------------------------------------------- building blocks

    static String size(Context c, long bytes) {
        return Formatter.formatShortFileSize(c, bytes);
    }

    /**
     * A part's row: its name, a line under it, its size (-1: none shown), and either an action button (enabled or
     * not) or, tapping the whole row, onTap (with an arrow).
     */
    static LinearLayout partRow(Context c, String name, String sub, long bytes, String action, boolean enabled,
                                Runnable onAction, Runnable onTap) {
        LinearLayout r = row(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        int v = action != null ? 8 : 12; // (a button is higher than the text beside it, which keeps its 12)
        r.setPaddingRelative(dp(c, 16), dp(c, v), dp(c, 12), dp(c, v));
        LinearLayout t = column(c);
        t.setPaddingRelative(0, dp(c, 12 - v), 0, dp(c, 12 - v));
        TextView n = text(c, name, 15, TEXT);
        n.setMaxLines(2);
        n.setEllipsize(TextUtils.TruncateAt.END);
        t.addView(n);
        if (sub != null && !sub.isEmpty()) {
            TextView s = text(c, sub, 13, MUTED);
            s.setPaddingRelative(0, dp(c, 2), 0, 0);
            t.addView(s);
        }
        r.addView(t, weight1());
        if (bytes >= 0) {
            TextView b = monoText(c, size(c, bytes), 13, MUTED);
            b.setPaddingRelative(dp(c, 10), 0, 0, 0);
            r.addView(b);
        }
        if (action != null) {
            Button btn = button(c, action, false);
            btn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
            btn.setPaddingRelative(dp(c, 12), 0, dp(c, 12), 0);
            btn.setEnabled(enabled);
            btn.setAlpha(enabled ? 1f : 0.4f);
            if (onAction != null) btn.setOnClickListener(x -> onAction.run());
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(c, 44));
            bp.setMarginStart(dp(c, 10));
            r.addView(btn, bp);
        } else if (onTap != null) {
            r.addView(MainActivity.chevron(c));
        }
        if (onTap != null) {
            r.setBackgroundResource(ripple(c, false));
            r.setOnClickListener(x -> onTap.run());
        }
        return r;
    }

    private static LinearLayout card(Context c) {
        LinearLayout l = column(c);
        l.setBackground(rounded(c, CARD, 20));
        l.setClipToOutline(true);
        return l;
    }

    private static TextView section(Context c, String s) {
        TextView t = text(c, s, 13, MUTED);
        t.setPaddingRelative(dp(c, 4), dp(c, 20), dp(c, 4), dp(c, 8));
        t.setTypeface(sans(c, 600));
        t.setAccessibilityHeading(true);
        return t;
    }

    private static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(LINE);
        return v;
    }

    private static LinearLayout.LayoutParams lineParams(Context c) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 1));
        p.leftMargin = p.rightMargin = dp(c, 16);
        return p;
    }
}
