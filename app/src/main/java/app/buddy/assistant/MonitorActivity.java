package app.buddy.assistant;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import static app.buddy.assistant.Ui.*;

/** Every agent's sessions on the phone, in Buddy or in a terminal: running processes and recent history. */
public class MonitorActivity extends Screen implements ChatHub.MonitorListener {
    private static final long REFRESH_MS = 3000;

    private ChatHub hub;
    private LinearLayout running, recent;
    private TextView runningEmpty, recentEmpty;
    private ListRow terminal;
    private FrameLayout navSlot;
    private ObjectAnimator pulse;
    private boolean visible;
    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (!visible) return;
            request("procs");
            running.postDelayed(this, REFRESH_MS);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        hub = ChatHub.get(this);

        LinearLayout root = column(this);
        root.setBackgroundColor(BG);
        root.setFitsSystemWindows(true);
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = column(this);
        list.setPaddingRelative(0, dp(this, 12), 0, dp(this, 24));
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        navSlot = new FrameLayout(this);
        navSlot.addView(bottomNav(this, NAV_SESSIONS, hub.runningCount()));
        root.addView(navSlot, full());
        setContentView(root);

        LinearLayout head = column(this);
        head.setPaddingRelative(dp(this, 20), dp(this, 8), dp(this, 20), dp(this, 4));
        TextView big = largeTitle(this, getString(R.string.monitor_title)); // as Chats and Settings
        big.setPaddingRelative(0, dp(this, 12), 0, 0);
        head.addView(big);
        TextView sub = text(this, getString(R.string.monitor_subtitle), 14, TEXT2);
        sub.setPaddingRelative(0, dp(this, 4), 0, 0);
        head.addView(sub);
        list.addView(head, full());

        FullFeatures full = Edition.full();
        outsideScreens = full == null ? null : full.outsideScreens(this);
        // sessions from outside Buddy (a paired computer, this phone's terminal) at work on the phone: what they see,
        // and Stop. Shown only while there is one
        outsideBox = column(this);
        TextView ol = sectionLabel(this, getString(R.string.monitor_outside));
        ol.setPaddingRelative(dp(this, 20), dp(this, 16), dp(this, 20), dp(this, 4));
        outsideBox.addView(ol);
        outsideList = column(this);
        outsideList.setPaddingRelative(dp(this, 16), 0, dp(this, 16), 0);
        outsideBox.addView(outsideList, full());
        outsideBox.setVisibility(View.GONE);
        list.addView(outsideBox, full());

        // the pulsing dot: this list keeps itself up to date
        FrameLayout beat = new FrameLayout(this);
        View pd = new View(this);
        pd.setBackground(oval(OK));
        beat.addView(pd, new FrameLayout.LayoutParams(dp(this, 7), dp(this, 7)));
        pulse = ObjectAnimator.ofFloat(pd, "alpha", 1f, 0.2f);
        pulse.setDuration(900);
        pulse.setRepeatMode(ValueAnimator.REVERSE);
        pulse.setRepeatCount(ValueAnimator.INFINITE);
        list.addView(sectionLabel(this, getString(R.string.monitor_working_now), beat), full());

        running = column(this);
        running.setPaddingRelative(dp(this, 16), 0, dp(this, 16), 0);
        list.addView(running, full());
        runningEmpty = empty(getString(R.string.monitor_checking));
        running.addView(runningEmpty);

        list.addView(sectionLabel(this, getString(R.string.monitor_earlier)));
        recent = column(this);
        list.addView(recent, full());
        recentEmpty = empty(getString(R.string.monitor_loading));
        recent.addView(recentEmpty);

        // a shell in Buddy's Linux
        LinearLayout tg = rowGroup(this, CARD, 50);
        terminal = linkRow(this, getString(R.string.terminal_title), null, null,
                v -> startActivity(new Intent(this, TerminalActivity.class)));
        tg.addView(lead(terminal, icon(this, R.drawable.ms_terminal, MUTED, 22)));
        LinearLayout.LayoutParams tp = inset(this);
        tp.topMargin = dp(this, 16);
        list.addView(tg, tp);
    }

    private LinearLayout outsideBox, outsideList;
    private String outsideShown = "";
    /** Each outside session's line: when it last did something. */
    private final java.util.Map<String, TextView> outsideRows = new java.util.HashMap<>();
    /** Their hidden screens in those rows, or null in an app without them. */
    private FullFeatures.OutsideScreens outsideScreens;
    private final Runnable outsidePoll = new Runnable() {
        @Override
        public void run() {
            if (!visible) return;
            refreshOutside();
            outsideList.postDelayed(this, 1500);
        }
    };

    /** The outside sessions working now (or still on a hidden screen): rebuilt when that set changes, else refreshed. */
    private void refreshOutside() {
        java.util.List<String> keys = OutsideSessions.outsideWorking();
        java.util.List<String> sorted = new java.util.ArrayList<>(keys);
        java.util.Collections.sort(sorted); // which sessions, not their order: taking turns doesn't rebuild the rows
        String sig = TextUtils.join(",", sorted);
        if (!sig.equals(outsideShown)) {
            outsideShown = sig;
            outsideList.removeAllViews();
            outsideRows.clear();
            if (outsideScreens != null) outsideScreens.clear();
            for (String k : keys) outsideList.addView(outsideRow(k));
        }
        outsideBox.setVisibility(keys.isEmpty() ? View.GONE : View.VISIBLE);
        for (String k : keys) {
            TextView line = outsideRows.get(k);
            if (line == null) continue;
            CharSequence when = DateUtils.getRelativeTimeSpanString(OutsideSessions.outsideLastCall(k),
                    System.currentTimeMillis(), DateUtils.SECOND_IN_MILLIS);
            line.setText(outsideScreens == null ? when : outsideScreens.refresh(k, when));
        }
    }

    private View outsideRow(final String key) {
        LinearLayout card = column(this);
        card.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        card.setBackground(rounded(this, CARD, 20));
        LinearLayout head = row(this);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        head.addView(dot(this, OK, 8));
        TextView name = title(this, OutsideSessions.outsideName(this, key), 15);
        name.setPaddingRelative(dp(this, 10), 0, 0, 0);
        head.addView(name, weight1());
        card.addView(head, full());
        TextView state = text(this, "", 13, MUTED);
        state.setPaddingRelative(0, dp(this, 4), 0, 0);
        card.addView(state, full());
        LinearLayout btns = row(this);
        btns.setPaddingRelative(0, dp(this, 10), 0, 0);
        if (outsideScreens != null) outsideScreens.row(key, card, btns);
        Button stop = button(this, getString(R.string.control_stop), false);
        stop.setTextColor(ERR);
        stop.setOnClickListener(v -> {
            OutsideSessions.stopOutside(BuddyCore.get(), key);
            Toast.makeText(this, R.string.monitor_outside_stopped, Toast.LENGTH_LONG).show();
            refreshOutside();
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, dp(this, 44), 1);
        if (outsideScreens != null) sp.setMarginStart(dp(this, 10));
        btns.addView(stop, sp);
        card.addView(btns, full());
        outsideRows.put(key, state);
        LinearLayout.LayoutParams cp = full();
        cp.topMargin = dp(this, 8);
        card.setLayoutParams(cp);
        return card;
    }

    private TextView empty(String s) {
        TextView t = text(this, s, 14, MUTED);
        t.setPaddingRelative(dp(this, 20), dp(this, 8), dp(this, 20), dp(this, 8));
        return t;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (isFinishing()) return;
        visible = true;
        hub.monitor = this;
        pulse.start();
        terminal.sub(getString(TermSession.current != null && !TermSession.current.exited
                ? R.string.monitor_terminal_running : R.string.monitor_terminal_info));
        request("recent");
        running.post(poll);
        outsideList.post(outsidePoll);
    }

    @Override
    protected void onPause() {
        visible = false;
        hold.up(); // (a touch may end elsewhere now)
        pulse.cancel();
        if (hub.monitor == this) hub.monitor = null;
        running.removeCallbacks(poll);
        outsideList.removeCallbacks(outsidePoll);
        super.onPause();
    }

    private void request(String... args) {
        try {
            Helper.run(this, args);
        } catch (Exception e) {
            runningEmpty.setText(e.getMessage());
        }
    }

    @Override
    public void onMonitor(JSONObject ev) {
        switch (ev.optString("type")) {
            case "buddy_procs":
                showProcs(ev.optJSONArray("procs"));
                break;
            case "buddy_recent":
                showRecent(ev.optJSONArray("sessions"));
                break;
            default:
                break;
        }
    }

    private JSONArray heldProcs;
    /** No drawing of the running sessions and the bottom bar under a finger: the row or button it is on would be replaced, and the tap lost. */
    private final TouchHold hold = new TouchHold(r -> running.post(r), () -> showProcs(heldProcs));

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        int a = e.getActionMasked();
        if (a == android.view.MotionEvent.ACTION_DOWN) hold.down();
        try {
            return super.dispatchTouchEvent(e);
        } finally {
            if (a == android.view.MotionEvent.ACTION_UP || a == android.view.MotionEvent.ACTION_CANCEL) hold.up();
        }
    }

    private void showProcs(JSONArray procs) {
        heldProcs = procs;
        if (hold.holds()) return;
        running.removeAllViews();
        // Claude Code's background service isn't a conversation: list it apart, without a Stop button.
        java.util.List<JSONObject> sessions = new java.util.ArrayList<>(), services = new java.util.ArrayList<>();
        for (int i = 0; procs != null && i < procs.length(); i++) {
            JSONObject p = procs.optJSONObject(i);
            if (p == null) continue;
            ("daemon".equals(p.optString("kind")) ? services : sessions).add(p);
        }
        int n = sessions.size();
        navSlot.removeAllViews();
        navSlot.addView(bottomNav(this, NAV_SESSIONS, n));
        if (n == 0) {
            runningEmpty.setText(R.string.monitor_nothing_running);
            running.addView(runningEmpty);
        }
        for (final JSONObject p : sessions) {
            final String backend = p.optString("agent");
            final String agent = Account.nameOf(backend);
            final Sessions.Session chat = hub.sessions.find(p.optString("buddy"));
            final String kind = p.optString("kind", "terminal");
            final boolean background = "background".equals(kind);
            String title = p.optString("title").trim();
            final String where = chat != null ? chat.label()
                    : !p.optString("buddy").isEmpty() ? getString(R.string.monitor_deleted_chat)
                    : !title.isEmpty() ? title
                    : getString(background ? R.string.monitor_background_session : R.string.monitor_terminal_session);

            // what tells it apart from the others, and what a command line would need: in Details and in Stop's question
            String id = p.optString("session"), cwd = p.optString("cwd");
            final String facts = (id.length() >= 8 ? "#" + id.substring(0, 8) + " · " : "")
                    + getString(R.string.monitor_proc_meta, Account.cliOf(backend), p.optLong("pid"), shortPath(cwd));

            LinearLayout card = column(this);
            card.setPaddingRelative(dp(this, 14), dp(this, 14), dp(this, 14), dp(this, 14));
            card.setBackground(rounded(this, CARD, 20));
            LinearLayout top = row(this);
            top.setGravity(android.view.Gravity.TOP);
            top.addView(agentTile(this, backend));
            LinearLayout col = column(this);
            col.setPaddingRelative(dp(this, 14), 0, 0, 0);
            LinearLayout first = row(this);
            first.addView(single(title(this, where, 15)), weight1());
            TextView el = text(this, lasted(p.optLong("seconds")), 12, MUTED);
            el.setPaddingRelative(dp(this, 8), 0, 0, 0);
            first.addView(el);
            col.addView(first, full());
            String from = getString(!p.optString("buddy").isEmpty() ? R.string.monitor_in_buddy
                    : background ? R.string.monitor_in_background : R.string.monitor_in_terminal, agent);
            TextView meta = text(this, chat != null ? from : withFolder(from, cwd), 12, MUTED);
            meta.setPaddingRelative(0, dp(this, 2), 0, 0);
            col.addView(meta);
            Cards cards = BuddyCore.get().cards();
            boolean waits = chat != null && cards != null && cards.waitingIn(chat);
            if (waits || chat != null && !chat.status.isEmpty())
                col.addView(MainActivity.nowRow(this, waits ? getString(R.string.main_chat_waiting) : chat.status, waits));
            top.addView(col, weight1());
            card.addView(top, full());

            Button open = button(this, getString(chat != null ? R.string.monitor_open_chat : R.string.signin_details), false);
            open.setOnClickListener(v -> {
                if (chat != null) openChat(chat);
                else infoSheet(this, where, from + "\n" + facts
                        + (background ? "\n\n" + getString(R.string.monitor_background_hint) : ""));
            });
            Button stop = dangerButton(this, getString(R.string.monitor_stop));
            stop.setOnClickListener(v -> confirmSheet(this, getString(R.string.monitor_stop_title, agent),
                    (chat != null ? where : getString(background ? R.string.monitor_stop_background_body
                            : R.string.monitor_stop_terminal_body)) + "\n\n" + facts,
                    getString(R.string.monitor_stop), true, () -> {
                        if (chat != null) hub.stop(chat);
                        else request("kill", String.valueOf(p.optLong("pid")));
                        Toast.makeText(this, R.string.monitor_stopping, Toast.LENGTH_SHORT).show();
                    }));
            LinearLayout.LayoutParams bp = full();
            bp.topMargin = dp(this, 14);
            card.addView(sheetButtons(this, open, stop), bp);
            if (chat != null) card.setOnClickListener(v -> openChat(chat));
            LinearLayout.LayoutParams cp = full();
            if (running.getChildCount() > 0) cp.topMargin = dp(this, 8);
            running.addView(card, cp);
        }
        for (JSONObject d : services) {
            LinearLayout r = row(this);
            r.setGravity(android.view.Gravity.TOP);
            r.setPaddingRelative(dp(this, 4), dp(this, 12), dp(this, 4), 0);
            r.addView(icon(this, R.drawable.ms_terminal, MUTED, 18));
            LinearLayout col = column(this);
            col.setPaddingRelative(dp(this, 10), 0, 0, 0);
            col.addView(text(this, getString(R.string.monitor_service_title), 14, TEXT));
            col.addView(text(this, getString(R.string.monitor_service_meta, d.optLong("pid"),
                    lasted(d.optLong("seconds"))), 12, MUTED));
            r.addView(col, weight1());
            running.addView(r, full());
        }
    }

    /** For how long, in words: "45 sec", "18 min", "3 hr". */
    private String lasted(long seconds) {
        android.icu.util.MeasureUnit unit = seconds < 60 ? android.icu.util.MeasureUnit.SECOND
                : seconds < 3600 ? android.icu.util.MeasureUnit.MINUTE : android.icu.util.MeasureUnit.HOUR;
        long n = Math.max(0, seconds < 60 ? seconds : seconds < 3600 ? seconds / 60 : seconds / 3600);
        return android.icu.text.MeasureFormat.getInstance(locale(this), android.icu.text.MeasureFormat.FormatWidth.SHORT)
                .format(new android.icu.util.Measure(n, unit));
    }

    /** "Claude Code · in a terminal · project": the folder's name tells two sessions apart (none for the home folder). */
    private static String withFolder(String from, String cwd) {
        String last = cwd.replaceFirst("/+$", "");
        if (last.isEmpty() || last.equals("/root")) return from;
        return from + " · " + last.substring(last.lastIndexOf('/') + 1);
    }

    private void showRecent(JSONArray list) {
        recent.removeAllViews();
        if (list == null || list.length() == 0) {
            recentEmpty.setText(R.string.monitor_no_history);
            recent.addView(recentEmpty);
            return;
        }
        LinearLayout g = rowGroup(this, CARD, 68);
        for (int i = 0; i < list.length(); i++) {
            final JSONObject s = list.optJSONObject(i);
            if (s == null) continue;
            final String backend = s.optString("agent");
            final Sessions.Session chat = hub.sessions.find(s.optString("buddy"));
            String title = s.optString("title");
            final String t = title.isEmpty() ? getString(R.string.monitor_no_messages) : title;

            LinearLayout r = row(this);
            r.setPaddingRelative(dp(this, 14), dp(this, 12), dp(this, 12), dp(this, 12));
            r.setBackgroundResource(ripple(this, false));
            r.addView(agentTile(this, backend));
            LinearLayout col = column(this);
            col.setPaddingRelative(dp(this, 14), 0, dp(this, 10), 0);
            col.addView(single(title(this, t, 15)));
            boolean buddy = !s.optString("buddy").isEmpty();
            String from = getString(buddy ? R.string.monitor_in_buddy : R.string.monitor_in_terminal, Account.nameOf(backend));
            TextView meta = text(this, buddy ? from : withFolder(from, s.optString("cwd")), 13, MUTED);
            meta.setMaxLines(2);
            meta.setEllipsize(TextUtils.TruncateAt.END);
            meta.setPaddingRelative(0, dp(this, 2), 0, 0);
            col.addView(meta);
            r.addView(col, weight1());
            r.addView(text(this, MainActivity.ago(s.optLong("mtime") * 1000), 12, MUTED), wrap());
            r.addView(MainActivity.chevron(this));
            r.setOnClickListener(v -> {
                if (chat != null) {
                    openChat(chat);
                } else {
                    startActivity(new Intent(this, TranscriptActivity.class)
                            .putExtra("file", s.optString("file")).putExtra("agent", backend)
                            .putExtra("id", s.optString("id")).putExtra("title", t)
                            .putExtra("cwd", shortPath(s.optString("cwd"))));
                }
            });
            g.addView(r, full());
        }
        recent.addView(g, inset(this));
    }

    private void openChat(Sessions.Session chat) {
        hub.select(chat);
        startActivity(new Intent(this, ChatActivity.class).putExtra("id", chat.id));
    }

    static String shortPath(String p) {
        return p.replaceFirst("^/root(?=/|$)", "~");
    }
}
