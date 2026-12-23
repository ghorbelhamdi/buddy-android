package app.buddy.assistant;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static app.buddy.assistant.Ui.*;

/**
 * The slim line under a chat's top bar while its agent works: a spinner, what goes on and for how long ("Working ·
 * 2 min 48 s", or that it waits for its model's answer), and Stop (Stop all for a team; Auto's Next when it applies).
 * A tap on it shows the command that runs and its processes (issue #81); for a team, its members at work, each a tile.
 * Under it, while a model on this phone works, the engine's card (EngineUi.ChatCard), which folds to its line. What
 * the agent does is in the chat itself: each step opens under its own row (WorkUi.Row), the running one by itself.
 */
final class WorkLine {
    interface Host {
        /** A tap on the line: the sheet with the command that runs and its processes. */
        void command();

        void member(Sessions.Session h);

        /** Each second while the chat is on the screen and its agent works: the running step's live picture. */
        void tick();
    }

    private static final long EVERY_MS = 1000;
    /** How often the chat screen paints the line and the engine's card again, and while a model on this phone works. */
    static final long STRIP_TICK_MS = 5000, LIVE_TICK_MS = 250;
    /** The agent has had no word from its model this long: the line says it waits; Auto's Next shows after SKIP_MS. */
    static final long QUIET_MS = 30_000, SKIP_MS = 60_000;

    final LinearLayout view, head;
    final Button skip;
    final EngineUi.ChatCard engine;
    private final Activity a;
    private final ChatHub hub;
    private final Sessions.Session ses;
    private final Host host;
    private final TextView title;
    private final Button stop;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::tick;
    private String line = "";
    private boolean timed, shown;
    /** The team's members while the sheet with them is open. */
    private final Map<String, Tile> tiles = new LinkedHashMap<>();
    private Dialog crewSheet;
    private TextView crewTitle;
    private LinearLayout crewGrid;
    private String crewShown = "";

    WorkLine(Activity a, ChatHub hub, Sessions.Session ses, Host host) {
        this.a = a;
        this.hub = hub;
        this.ses = ses;
        this.host = host;
        view = column(a);
        head = row(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setMinimumHeight(dp(a, 48));
        head.setPaddingRelative(dp(a, 16), dp(a, 2), dp(a, 8), dp(a, 2));
        FrameLayout mark = new FrameLayout(a);
        mark.addView(spinner(a, 18), new FrameLayout.LayoutParams(dp(a, 18), dp(a, 18), Gravity.CENTER));
        head.addView(mark, new LinearLayout.LayoutParams(dp(a, 20), dp(a, 20)));
        title = text(a, "", 14, TEXT);
        title.setMaxLines(2); // ("Waiting for Codex's answer · 40 s" beside Stop)
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setFontFeatureSettings("tnum");
        title.setPaddingRelative(dp(a, 10), 0, dp(a, 8), 0);
        head.addView(title, weight1());
        // Auto: an agent waiting long for its model's answer can be skipped (ChatActivity.paintSkip)
        skip = pill(a, a.getString(R.string.auto_skip), ACCENT_TEXT, ACCENT_SOFT);
        skip.setContentDescription(a.getString(R.string.auto_skip_desc));
        skip.setVisibility(View.GONE);
        LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(a, 44));
        kp.setMarginEnd(dp(a, 6));
        head.addView(skip, kp);
        stop = pill(a, a.getString(R.string.chat_stop), ERR, ERR_SOFT);
        stop.setOnClickListener(v -> hub.stop(ses));
        head.addView(stop, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(a, 44)));
        head.setBackgroundResource(ripple(a, false));
        head.setOnClickListener(v -> {
            if (!crew(hub, ses).isEmpty()) crewSheet();
            // (an agent that tells of a command only once it has run has no command here: its processes are still there)
            else if (ses.running && (ses.cmd != null || ses.dev && !ses.phoneStep)) host.command();
        });
        view.addView(head, full());
        final EngineUi.ChatCard[] card = new EngineUi.ChatCard[1];
        engine = card[0] = new EngineUi.ChatCard(a, () -> hub.stop(ses), () -> {
            EngineUi.toggle(ses.id);
            card[0].fold(EngineUi.folded(ses.id));
        });
        engine.fold(EngineUi.folded(ses.id));
        engine.view.setVisibility(View.GONE);
        view.addView(engine.view, full());
        View rule = new View(a);
        rule.setBackgroundColor(OUTLINE);
        view.addView(rule, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(a, 1))));
        view.setVisibility(View.GONE);
    }

    /** Stop and Auto's Next, here and in the bubble's strip. */
    static Button pill(Context c, String s, int ink, int fill) {
        Button b = button(c, s, false);
        b.setTextColor(ink);
        b.setBackground(rounded(c, fill, 20));
        b.setMinHeight(dp(c, 40));
        b.setMinimumHeight(dp(c, 40));
        b.setPaddingRelative(dp(c, 16), 0, dp(c, 16), 0);
        return b;
    }

    // ------------------------------------------------------------------ what it says (here and in the bubble)

    /** The members of the chat's team while any works. */
    static List<Sessions.Session> crew(ChatHub hub, Sessions.Session ses) {
        List<Sessions.Session> l = new ArrayList<>();
        if (ses.team == null || !ses.parent.isEmpty()) return l;
        boolean any = false;
        for (Team.Member m : ses.team.members) {
            Sessions.Session h = Team.session(hub, ses.id, m.id);
            if (h == null || h.messages.isEmpty()) continue;
            l.add(h);
            any |= h.running;
        }
        if (!any) l.clear();
        return l;
    }

    static boolean needs(Sessions.Session h) {
        return Hidden.takeOverActive(h.id) || BuddyCore.cardWaiting(h.id);
    }

    /** The first of the team's members at work while the chat's own agent isn't (the line and Stop are theirs), or null. */
    static Sessions.Session busyMember(ChatHub hub, Sessions.Session ses) {
        if (ses.running || ses.team == null || !ses.parent.isEmpty()) return null;
        for (Sessions.Session h : Team.all(hub, ses.id)) if (h.running) return h;
        return null;
    }

    /**
     * What the line says. A team member at work; or, when the agent has sent nothing for a while and runs no shell
     * command, no phone step and no card for the user is waiting, that it waits for its model's answer and for how
     * long (its last step, still shown otherwise, was over long ago: seen with a slow model server); or, instead of
     * that wait, that its service's server can't be reached. After Stop, that it is stopping, whatever it waited for.
     */
    static String line(Context c, Sessions.Session ses, Sessions.Session busy) {
        if (busy != null) return c.getString(R.string.team_member_working, busy.title, busy.status.isEmpty() ? c.getString(R.string.chat_working) : busy.status);
        if (stopping(ses)) return c.getString(R.string.hub_stopping);
        // a model on this phone: what its engine is doing (loading, reading the request, writing), not just a wait
        // (its own request's, as the card: while another chat's is answered this one waits, and says so below)
        String engine = OnPhone.chat(ses) && ses.open.isEmpty() ? OnPhone.workLine(c, ses.id) : null;
        if (engine != null) return engine;
        String lost = cantReach(ses);
        if (lost != null) return c.getString(R.string.chat_cant_reach, lost);
        long quiet = waitingModel(ses);
        if (quiet >= QUIET_MS)
            return c.getString(R.string.chat_waiting_model, ses.brainName(), Rules.Rule.duration(c, (int) (quiet / 1000)));
        return ses.status.isEmpty() ? c.getString(R.string.chat_working) : ses.status;
    }

    /** How long the chat's agent has been waiting for its model's answer (ms), or 0 when it isn't. */
    static long waitingModel(Sessions.Session ses) {
        if (!ses.running || ses.streamAt <= 0 || !ses.open.isEmpty()) return 0;
        if (BuddyCore.get().cards().pendingChat() == ses) return 0; // (a card waits for the user)
        // (some agents tell of a call of Buddy's tools only once it is over)
        return Math.max(0, SystemClock.elapsedRealtime() - Math.max(ses.streamAt, Tools.lastCall(ses.id)));
    }

    /** The service whose server the chat's agent can't reach, or null (also while a step runs: the line is that step's). */
    private static String cantReach(Sessions.Session ses) {
        return ses.running && ses.open.isEmpty() ? ses.unreachable : null;
    }

    /** The user pressed Stop and the run hasn't ended yet (see ChatHub.stop). */
    private static boolean stopping(Sessions.Session ses) {
        return ses.running && "stopped".equals(ses.outcome);
    }

    /** How long it has worked goes after the line, unless the line says a wait of its own or the engine's work. */
    static boolean timed(Sessions.Session ses, Sessions.Session busy) {
        return busy == null && !OnPhone.chat(ses) && (stopping(ses) || cantReach(ses) == null && waitingModel(ses) < QUIET_MS);
    }

    /** Next shows in a chat set to Auto once its agent has waited a minute for its model (not a team's leader). */
    static boolean showsNext(Sessions.Session ses, Sessions.Session busy) {
        return busy == null && ses.autoRun && !ses.autoSkip && ses.team == null && waitingModel(ses) >= SKIP_MS;
    }

    /** When to paint the line again: a model on this phone at work, its progress and speed a few times a second. */
    static long tickMs(Sessions.Session ses) {
        return OnPhone.chat(ses) && (OnPhone.busy() || OnPhone.waiting(ses.id)) ? LIVE_TICK_MS : STRIP_TICK_MS;
    }

    /** What Stop says: Stop all while the team's members work (they stop with the chat). */
    static int stopLabel(List<Sessions.Session> crew) {
        return crew.isEmpty() ? R.string.chat_stop : R.string.work_stop_all;
    }

    /** The line and how long the run goes on (when timed); for a team at work, how many work and how many need the user. */
    static String words(Context c, ChatHub hub, Sessions.Session ses, String line, boolean timed, List<Sessions.Session> crew) {
        if (crew.isEmpty()) {
            String t = timed && ses.running && ses.runFrom > 0 ? WorkUi.time(c, SystemClock.elapsedRealtime() - ses.runFrom) : "";
            return t.isEmpty() ? line : line + " · " + t;
        }
        int needs = 0, busy = ses.running && !Team.waits(hub, ses) ? 1 : 0;
        for (Sessions.Session h : crew) {
            if (needs(h)) needs++;
            else if (h.running) busy++;
        }
        return c.getResources().getQuantityString(R.plurals.work_team_busy, busy, busy)
                + (needs == 0 ? "" : " · " + c.getResources().getQuantityString(R.plurals.work_team_needs, needs, needs));
    }

    // ------------------------------------------------------------------ the line

    /** As the chat is now. line: what is going on, in words; timed: how long the run goes on is said after it. */
    void refresh(boolean running, String line, boolean timed) {
        this.line = line;
        this.timed = timed;
        view.setVisibility(running ? View.VISIBLE : View.GONE);
        List<Sessions.Session> crew = crew(hub, ses);
        stop.setText(a.getString(stopLabel(crew)));
        words(crew);
        if (crewSheet != null && crew.isEmpty()) crewSheet.dismiss();
        again();
    }

    private void words(List<Sessions.Session> crew) {
        String s = words(a, hub, ses, line, timed, crew);
        title.setText(s);
        head.setContentDescription(s);
        if (crewSheet != null && crewTitle != null) { // (its heading and members as the team is now: one that started since comes in)
            crewTitle.setText(s);
            fillCrew(crew);
        }
    }

    // ------------------------------------------------------------------ live

    /** The chat is on the screen or not: the clock and the live pictures go only while it is. */
    void setShown(boolean on) {
        shown = on;
        again();
    }

    private void again() {
        main.removeCallbacks(tick);
        if (shown && view.getVisibility() == View.VISIBLE) tick();
        else rest();
    }

    private void rest() {
        for (Tile t : tiles.values()) t.pane.close();
    }

    private void tick() {
        main.removeCallbacks(tick);
        if (!shown || view.getVisibility() != View.VISIBLE) {
            rest();
            return;
        }
        words(crew(hub, ses));
        for (Tile t : tiles.values()) t.look();
        host.tick();
        main.postDelayed(tick, EVERY_MS);
    }

    // ------------------------------------------------------------------ a team

    /** The team's members at work, side by side (a tap on the line). */
    private void crewSheet() {
        if (crewSheet != null) return;
        LinearLayout box = column(a);
        crewTitle = Ui.title(a, title.getText().toString(), 18);
        box.addView(crewTitle);
        crewGrid = column(a);
        LinearLayout.LayoutParams gp = full();
        gp.topMargin = dp(a, 12);
        box.addView(crewGrid, gp);
        crewShown = "";
        fillCrew(crew(hub, ses));
        crewSheet = bottomSheet(a, box);
        crewSheet.setOnDismissListener(d -> {
            rest();
            tiles.clear();
            crewSheet = null;
            crewGrid = null;
            crewTitle = null;
        });
        crewSheet.show();
    }

    /** The tiles for the leader (while it works) and the members at work; made again when that changes. */
    private void fillCrew(List<Sessions.Session> l) {
        boolean lead = ses.running && !Team.waits(hub, ses);
        StringBuilder ids = new StringBuilder(lead ? "lead|" : "");
        for (Sessions.Session h : l) ids.append(h.id).append('|');
        if (ids.toString().equals(crewShown) || crewGrid == null) return;
        crewShown = ids.toString();
        rest();
        tiles.clear();
        crewGrid.removeAllViews();
        int n = l.size() + (lead ? 1 : 0), high = n > 2 ? 110 : 150;
        if (lead) tiles.put(ses.id, new Tile(ses, a.getString(R.string.team_leader), Team.leaderColor(a), high));
        for (Team.Member m : ses.team.members) {
            Sessions.Session h = Team.session(hub, ses.id, m.id);
            if (h != null && l.contains(h)) tiles.put(h.id, new Tile(h, m.name, Team.color(a, m.color), high));
        }
        LinearLayout row = null;
        int i = 0;
        for (Tile t : tiles.values()) {
            if (i % 2 == 0) {
                row = row(a);
                LinearLayout.LayoutParams lp = full();
                if (i > 0) lp.topMargin = dp(a, 8);
                crewGrid.addView(row, lp);
            }
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            if (i % 2 == 1) p.setMarginStart(dp(a, 8));
            row.addView(t.view, p);
            i++;
        }
        if (i % 2 == 1) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, 1, 1);
            p.setMarginStart(dp(a, 8));
            row.addView(new View(a), p);
        }
    }

    /**
     * A member at work: a picture of its latest step, its name in its colour, what it does and for how long. (Not
     * live: the chat has one live picture at most, its own running step's.)
     */
    private final class Tile {
        final Sessions.Session h;
        final LinearLayout view;
        final WorkPane pane;
        private final TextView does, more;
        private String edge = "";

        Tile(Sessions.Session h, String name, int color, int high) {
            this.h = h;
            view = column(a);
            view.setClipToOutline(true);
            view.setPadding(dp(a, 2), dp(a, 2), dp(a, 2), 0);
            WorkView v = new WorkView(a, true);
            v.setBackground(corners(a, 0xFF0B0A09, 18, 18, 0, 0));
            v.setClipToOutline(true);
            view.addView(v, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(a, high)));
            pane = new WorkPane(hub, h.id, v, null);
            LinearLayout words = column(a);
            words.setPadding(dp(a, 10), dp(a, 7), dp(a, 10), dp(a, 9));
            LinearLayout who = row(a);
            who.setGravity(Gravity.CENTER_VERTICAL);
            who.addView(dot(a, color, 9));
            TextView n = single(text(a, name, 13, color));
            n.setTypeface(sans(a, 600));
            n.setPaddingRelative(dp(a, 7), 0, 0, 0);
            who.addView(n, weight1());
            words.addView(who, full());
            does = single(text(a, "", 15, TEXT));
            does.setTypeface(sans(a, 500));
            words.addView(does);
            more = single(text(a, "", 13, MUTED));
            words.addView(more);
            view.addView(words, full());
            view.setForeground(a.getDrawable(ripple(a, false)));
            view.setOnClickListener(x -> {
                if (crewSheet != null) crewSheet.dismiss();
                // the leader is this chat: its command and processes, when it runs one (issue #81)
                if (h == ses) {
                    if (ses.running && (ses.cmd != null || ses.dev && !ses.phoneStep)) host.command();
                } else {
                    host.member(h);
                }
            });
            view.setContentDescription(a.getString(R.string.team_open_chat_of, name));
            look();
        }

        void look() {
            boolean needs = needs(h);
            String e = needs ? "needs" : "";
            if (!e.equals(edge) || view.getBackground() == null) {
                edge = e;
                view.setBackground(outlined(a, CARD2, 20, needs ? 0xFFF0CF78 : CARD2, 2));
            }
            does.setText(needs ? a.getString(R.string.work_waiting_you) : h.running ? h.status : TeamUi.state(a, h));
            long at = h.running && h.runFrom > 0 ? SystemClock.elapsedRealtime() - h.runFrom : -1;
            more.setText(h.running ? WorkUi.time(a, at) : h.lastReply.replace('\n', ' ').trim());
            more.setTextColor(needs ? DARK ? 0xFFF0CF78 : 0xFF7A5600 : MUTED);
            pane.look(false);
        }
    }
}
