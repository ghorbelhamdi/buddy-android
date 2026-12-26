package app.buddy.assistant;

import android.app.Dialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import static app.buddy.assistant.Ui.*;

/**
 * Settings → Routines: the routines agents saved (see Routines). Run one here, without an agent: Buddy does its steps
 * on the screen, with the usual approval cards, and says how it went in a notification; when a step doesn't fit, that
 * notification opens a new chat with what's left, for an agent to finish (this page, in an app without chats). Tap one to
 * see its steps, delete it, or put a button for it on the home screen.
 */
public class RoutinesActivity extends Screen {
    private static final String CHANNEL = "routines", TAG = "routine";
    /** The routine Buddy is doing now from this page (one at a time: they'd share the screen). */
    // (the routine running now: Routines.RUNNING, shared with the page for other devices)
    private LinearLayout body;
    private final Runnable refresh = this::render;
    /** The launcher can take buttons on the home screen (asked at each render: the launcher may change). */
    private boolean canPin;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String draft = getIntent().getStringExtra("finish");
        // from the "stopped" notification: a new chat with what's left, for an agent
        if (draft != null && ScreenHost.get().hasChats()) {
            ScreenHost.get().finishInChat(this, draft);
            finish();
            return;
        }
        LinearLayout root = column(this);
        root.setBackgroundColor(BG);
        LinearLayout top = row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 16), dp(this, 4));
        ImageButton back = iconButton(this, R.drawable.ms_arrow_back, getString(R.string.perms_back));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        back.setOnClickListener(v -> finish());
        top.addView(back);
        TextView t = title(this, getString(R.string.routines_title), 18);
        t.setPaddingRelative(dp(this, 6), 0, 0, 0);
        top.addView(t, weight1());
        root.addView(top, full());
        ScrollView sv = new ScrollView(this);
        body = column(this);
        body.setPaddingRelative(dp(this, 20), dp(this, 4), dp(this, 20), dp(this, 32));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(root);
        setContentView(protect(frame)); // only the user runs or deletes them
        if (state == null) askToRun(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        askToRun(intent);
    }

    /**
     * From a routine's home screen button that couldn't just run (see FullUi.routine): it never runs from here by
     * itself. Its new steps first when it was saved again since the button was made, its blanks, or a sheet saying an
     * agent is using the phone (its steps, when the agent stopped meanwhile); only the user can answer them. Not when
     * the page is reopened from Recents with the button's old intent. Buddy MCP's buttons always come here, and always
     * show the steps first.
     */
    private void askToRun(Intent in) {
        String want = in == null ? null : in.getStringExtra("run");
        if (want == null || body == null) return;
        long stamp = in.getLongExtra("saved", 0);
        in.removeExtra("run");
        // reopened from Recents: the system hands back the button's old intent; the user didn't tap it now
        if ((in.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return;
        body.post(() -> ask(want, stamp));
    }

    /** The sheet for that routine, whose button was stamped with this save time. */
    private void ask(String want, long stamp) {
        if (isFinishing() || isDestroyed()) return;
        JSONObject r = Routines.find(this, want);
        if (r == null) {
            Toast.makeText(this, R.string.shortcut_routine_gone, Toast.LENGTH_SHORT).show();
            return;
        }
        String name = r.optString("name");
        long saved = r.optLong("saved");
        boolean changed = saved != stamp;
        List<String> blanks = Routines.blanks(r.optJSONArray("steps"));
        Runnable go = () -> {
            JSONObject now = Routines.find(this, name);
            if (now == null || now.optLong("saved") != saved) { // saved again while the sheet was open: those steps first
                ask(name, saved);
                return;
            }
            if (changed) HomeShortcuts.restamp(this, r); // seen: the button runs these steps from now on
            if (blanks.isEmpty()) start(name, new JSONObject());
            else blanksSheet(name, blanks);
        };
        ScreenService svc = ScreenService.get();
        boolean agent = svc != null && svc.controlActive();
        String title = getString(R.string.routines_agent_title, name), run = getString(R.string.routines_run);
        if (Edition.MCP || changed) { // the steps it would do now, before anything runs
            String text = (Edition.MCP && !changed ? "" : getString(R.string.routines_changed) + "\n\n") + stepsText(this, r, false)
                    + (agent ? "\n\n" + getString(R.string.routines_agent_text) : "");
            confirmSheet(this, title, text, run, false, true, go);
        } else if (!blanks.isEmpty()) blanksSheet(name, blanks, agent); // (protected too; with the agent's note)
        else confirmSheet(this, title, agent ? getString(R.string.routines_agent_text) : stepsText(this, r, false), run, false, true, go);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Routines.Listeners.add(refresh);
        render();
    }

    @Override
    protected void onPause() {
        super.onPause();
        Routines.Listeners.remove(refresh);
    }

    private void render() {
        if (body == null) return;
        body.removeAllViews();
        body.addView(text(this, getString(R.string.routines_intro), 13, MUTED), full());
        HiddenDisplays displays = ScreenHost.get().displays();
        // where Run here does them: the user's screen, or a hidden one of their own
        if (displays != null && displays.setUp(this)) {
            LinearLayout sw = switchRow(this, getString(R.string.routines_hidden), getString(R.string.routines_hidden_info),
                    Prefs.routinesHidden(this), on -> Prefs.setRoutinesHidden(this, on));
            sw.setBackground(outlined(this, CARD, 16, OUTLINE, 1));
            body.addView(sw, gap(14));
        }
        canPin = HomeShortcuts.canPin(this);
        List<JSONObject> all = Routines.all(this);
        int n = 0;
        for (JSONObject r : all) body.addView(card(r), gap(n++ == 0 ? 14 : 8));
        if (n == 0) body.addView(text(this, getString(R.string.routines_none), 15, TEXT), gap(18));
    }

    private LinearLayout card(JSONObject r) {
        String name = r.optString("name");
        JSONArray steps = r.optJSONArray("steps");
        List<String> blanks = Routines.blanks(steps);
        LinearLayout card = column(this);
        card.setBackground(outlined(this, CARD, 16, OUTLINE, 1));
        card.setPaddingRelative(dp(this, 14), dp(this, 12), dp(this, 14), dp(this, 10));
        card.addView(single(title(this, name, 15)), full());
        if (!r.optString("about").isEmpty()) card.addView(text(this, r.optString("about"), 13, MUTED), gap(2));
        card.addView(text(this, details(this, r, blanks), 13, MUTED), gap(8));
        int stopped = r.optLong("ran") > 0 ? r.optInt("stopped") : 0;
        if (stopped > 0) { // it didn't get to the end last time: said on a line of its own
            TextView at = text(this, getString(R.string.routines_stopped_last, stopped), 13, ERR);
            at.setTypeface(sans(this, 600));
            card.addView(at, gap(4));
        }
        card.setOnClickListener(v -> stepsSheet(r));
        LinearLayout btns = row(this);
        String running = Routines.RUNNING.get();
        Button run = button(this, getString(name.equals(running) ? R.string.routines_running : R.string.routines_run), true);
        run.setEnabled(running == null);
        run.setOnClickListener(v -> {
            if (blanks.isEmpty()) start(name, new JSONObject());
            else blanksSheet(name, blanks);
        });
        Button open = button(this, getString(R.string.routines_show_steps), false); // (Delete and the home screen are there)
        open.setOnClickListener(v -> stepsSheet(r));
        btns.addView(run, new LinearLayout.LayoutParams(0, dp(this, 44), 1));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, dp(this, 44), 1);
        sp.setMarginStart(dp(this, 8));
        btns.addView(open, sp);
        card.addView(btns, gap(10));
        return card;
    }

    /** The steps, in plain words; under them, always in sight, a button for it on the home screen, and Delete. */
    private void stepsSheet(JSONObject r) {
        String name = r.optString("name");
        LinearLayout c = column(this);
        sheetTitle(c, name, null);
        TextView list = text(this, stepsText(this, r, false), 14, TEXT);
        list.setTextIsSelectable(true);
        c.addView(list, gap(12));
        Dialog[] d = new Dialog[1];
        Button del = dangerButton(this, getString(R.string.routines_delete));
        del.setOnClickListener(v -> {
            d[0].dismiss();
            confirmSheet(this, getString(R.string.routines_delete_title, name), getString(R.string.routines_delete_text),
                    getString(R.string.routines_delete), true, true, () -> Routines.delete(this, name));
        });
        Button home = button(this, getString(R.string.routines_home), false); // (the launcher asks where)
        home.setOnClickListener(v -> {
            d[0].dismiss();
            HomeShortcuts.pinRoutine(this, r);
        });
        d[0] = footerSheet(this, c, canPin ? sheetButtons(this, home, del) : sheetButtons(this, del), true);
        d[0].show();
    }

    static String summary(Context c, JSONObject r, List<String> blanks) {
        String all = details(c, r, blanks);
        return r.optLong("ran") > 0 && r.optInt("stopped") > 0
                ? all + " · " + c.getString(R.string.routines_stopped_at, r.optInt("stopped")) : all;
    }

    /** How many steps, its blanks and when it ran last. */
    private static String details(Context c, JSONObject r, List<String> blanks) {
        JSONArray steps = r.optJSONArray("steps");
        StringBuilder meta = new StringBuilder(c.getResources().getQuantityString(R.plurals.routines_steps,
                steps == null ? 0 : steps.length(), steps == null ? 0 : steps.length()));
        if (!blanks.isEmpty()) meta.append(" · ").append(c.getString(R.string.routines_blanks, android.text.TextUtils.join(", ", blanks)));
        if (r.optLong("ran") > 0) {
            meta.append(" · ").append(c.getString(R.string.routines_last_run, android.text.format.DateUtils
                    .getRelativeTimeSpanString(r.optLong("ran"), System.currentTimeMillis(), 60000)));
        }
        return meta.toString();
    }

    /** Its steps, one numbered line each. */
    static String stepsText(Context c, JSONObject r, boolean web) {
        JSONArray steps = r.optJSONArray("steps");
        StringBuilder b = new StringBuilder();
        for (int i = 0; steps != null && i < steps.length(); i++) {
            JSONObject st = steps.optJSONObject(i);
            if (st == null) continue;
            b.append(i + 1).append(". ").append(describe(c, st, web)).append('\n');
        }
        return b.toString().trim();
    }

    private static String describe(Context c, JSONObject st, boolean web) {
        String text = st.optString("text"), what = !text.isEmpty() ? "“" + text + "”" : !st.optString("id").isEmpty()
                ? st.optString("id").replaceFirst(".*/", "") : st.has("x") ? st.optInt("x") + ", " + st.optInt("y") : "";
        switch (st.optString("action")) {
            case "open_app": return c.getString(R.string.routines_step_open, label(c, st.optString("app")));
            case "open_url": return c.getString(R.string.routines_step_open, web ? "…" : st.optString("url"));
            case "tap": return c.getString(R.string.routines_step_tap, what);
            case "long_press": return c.getString(R.string.routines_step_hold, what);
            case "type": return c.getString(R.string.routines_step_type, text,
                    st.optString("target").isEmpty() ? "" : " → “" + st.optString("target") + "”");
            case "scroll": return c.getString(R.string.routines_step_scroll);
            case "swipe": return c.getString(R.string.routines_step_swipe);
            case "press": return c.getString("back".equals(st.optString("button")) ? R.string.routines_step_back : R.string.routines_step_press);
            case "find": return c.getString(R.string.routines_step_find, text);
            default: return c.getString(R.string.routines_step_wait);
        }
    }

    private static String label(Context c, String pkg) {
        try {
            return String.valueOf(c.getPackageManager().getApplicationLabel(c.getPackageManager().getApplicationInfo(pkg, 0)));
        } catch (Exception e) {
            return pkg;
        }
    }

    /** What to type into the routine's blanks this time. */
    private void blanksSheet(String name, List<String> blanks) {
        blanksSheet(name, blanks, false);
    }

    /** agent: an agent is using the phone now (a home-screen button came here for that too): said on the sheet. */
    private void blanksSheet(String name, List<String> blanks, boolean agent) {
        LinearLayout c = column(this);
        c.addView(title(this, name, 18));
        if (agent) c.addView(text(this, getString(R.string.routines_agent_text), 13, ERR), gap(4));
        c.addView(text(this, getString(R.string.routines_blanks_info), 13, MUTED), gap(4));
        List<EditText> fields = new ArrayList<>();
        for (String b : blanks) {
            EditText et = new EditText(this);
            Ui.caret(et);
            et.setHint(b);
            et.setHintTextColor(MUTED);
            et.setTextColor(TEXT);
            et.setTextSize(14);
            et.setPaddingRelative(dp(this, 12), dp(this, 12), dp(this, 12), dp(this, 12));
            et.setBackground(outlined(this, BG, 12, OUTLINE, 1));
            fields.add(et);
            c.addView(et, gap(8));
        }
        Button go = button(this, getString(R.string.routines_run), true);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 52));
        sp.topMargin = dp(this, 14);
        c.addView(go, sp);
        Dialog d = bottomSheet(this, protect(c));
        go.setOnClickListener(v -> {
            JSONObject values = new JSONObject();
            try {
                for (int i = 0; i < blanks.size(); i++) {
                    String val = fields.get(i).getText().toString();
                    if (val.trim().isEmpty()) {
                        Toast.makeText(this, R.string.routines_blanks_need, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    values.put(blanks.get(i), val);
                }
            } catch (Exception ignored) {
            }
            d.dismiss();
            start(name, values);
        });
        d.show();
    }

    /** Runs it now, off the main thread; the notification says how it went. */
    private void start(String name, JSONObject values) {
        String say = said(this, runNow(this, name, values), name, false);
        if (say != null) Toast.makeText(this, say, Toast.LENGTH_LONG).show();
        render();
    }

    /** What runNow did. */
    static final int STARTED = 0, STARTED_BEHIND_CARD = 1, NO_ACCESS = 2, BUSY = 3;

    /**
     * Starts the routine as Run here does (also from its home screen button): off the main thread, with the usual
     * checks and cards, on the hidden screen if the user chose that; the notification says how it went. Main thread.
     */
    static int runNow(Context c, String name, JSONObject values) {
        if (ScreenService.get() == null) return NO_ACCESS;
        if (!Routines.RUNNING.compareAndSet(null, name)) return BUSY;
        ScreenHost host = ScreenHost.get();
        boolean card = host.cardWaiting(null); // it waits behind that card
        Context app = c.getApplicationContext();
        new Thread(() -> {
            String result;
            try {
                result = host.runRoutine(name, values);
            } finally {
                Routines.RUNNING.set(null);
            }
            done(app, name, result);
            Routines.Listeners.changed();
        }, "routine").start();
        return card ? STARTED_BEHIND_CARD : STARTED;
    }

    /** What to tell the user after runNow, or null; "Running …" only when asked (the page shows it on the card). */
    static String said(Context c, int how, String name, boolean sayStarted) {
        switch (how) {
            case NO_ACCESS: return c.getString(R.string.routines_need_access);
            case BUSY: {
                String running = Routines.RUNNING.get();
                return c.getString(R.string.routines_busy, running != null ? running : name);
            }
            case STARTED_BEHIND_CARD: return c.getString(R.string.routines_card_waiting);
            default: return sayStarted ? c.getString(R.string.routines_started, name) : null;
        }
    }

    /** How the run went: a short notice when it's done, and a way on when it stopped. */
    static void done(Context c, String name, String result) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, c.getString(R.string.routines_title),
                NotificationManager.IMPORTANCE_DEFAULT));
        boolean ok = result.contains("Done: all");
        String why = ok ? c.getString(R.string.routines_done_text) : reason(result);
        Notification.Builder n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(c.getString(ok ? R.string.routines_done_title : R.string.routines_stopped_title, name))
                .setContentText(why)
                .setStyle(new Notification.BigTextStyle().bigText(why))
                .setAutoCancel(true);
        if (!ok && ScreenHost.get().hasChats()) {
            // the agent gets what Buddy did and the steps left; the user sends it (or doesn't)
            String draft = "The routine \"" + name + "\" stopped before it was done. Finish it from where it stopped, "
                    + "on the screen as it is now.\n\n" + result;
            n.setContentIntent(PendingIntent.getActivity(c, name.hashCode(), new Intent(c, RoutinesActivity.class)
                            .putExtra("finish", draft).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            n.addAction(new Notification.Action.Builder(null, c.getString(R.string.routines_finish),
                    PendingIntent.getActivity(c, name.hashCode() + 1, new Intent(c, RoutinesActivity.class)
                                    .putExtra("finish", draft).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build());
        } else {
            n.setContentIntent(PendingIntent.getActivity(c, name.hashCode(), new Intent(c, RoutinesActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        }
        try {
            nm.notify(TAG, name.hashCode(), n.build());
        } catch (SecurityException ignored) { // notifications off
        }
    }

    /** The line of the step it stopped at, as Buddy wrote it (the original words, not rewritten). */
    private static String reason(String result) {
        String last = null;
        for (String line : result.split("\n")) {
            if (line.matches("^\\d+\\. .*")) last = line;
            if (line.startsWith("Stopped at step")) break;
        }
        if (last == null) {
            int nl = result.indexOf('\n');
            last = nl > 0 ? result.substring(0, nl) : result;
        }
        last = last.replace('\n', ' ');
        return last.length() > 300 ? last.substring(0, 299) + "…" : last;
    }

    private LinearLayout.LayoutParams gap(int top) {
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, top);
        return p;
    }
}
