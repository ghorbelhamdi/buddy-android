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
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static app.buddy.assistant.Ui.*;

/**
 * What a chat's agent does now, over the message box: a spinner, what goes on and for how long ("Working", under it
 * "2 min 48 s"; or that it waits for its model's answer, or for the user), and Stop (Stop all for a team; Auto's Next
 * when it applies). A tap on it shows the command that runs and its processes (issue #81); for a team, its members at
 * work, each a tile. In its place, while a model on this phone works, the engine's card (EngineUi.ChatCard), which folds
 * to its line. Once there is a live picture of the hidden screen or the page the agent works on, the card with it
 * (LiveCard), or this line with a tiny one while that is folded, until the run ends; what the engine does is its second
 * line then. What the agent does is in the chat itself: each step opens under its own row (WorkUi.Row). Only its search
 * of the web isn't: a run that has one gets a card of its own here (WebUi.Card), with the picture and the engine in it.
 */
final class WorkLine {
    interface Host {
        /** A tap on the line: the sheet with the command that runs and its processes. */
        void command();

        void member(Sessions.Session h);

        /** Each second while the chat is on the screen and its agent works: the live picture, the running step's text. */
        void tick();

        /** A tap on the live picture, which is of this step. */
        void picture(Sessions.Msg m);

        /** All the running run searched and read on the web opens over the chat, or closes. */
        void web();
    }

    private static final long EVERY_MS = 1000;
    /** How often the chat screen paints the line and the engine's card again, and while a model on this phone works. */
    static final long STRIP_TICK_MS = 5000, LIVE_TICK_MS = 250;
    /** The agent has had no word from its model this long: the line says it waits; Auto's Next shows after SKIP_MS. */
    static final long QUIET_MS = 30_000, SKIP_MS = 60_000;

    final LinearLayout view;
    final StatusLine head;
    final Button skip;
    final EngineUi.ChatCard engine;
    /** The engine's card's place: away while there is a live picture, whatever the card itself does. */
    private final LinearLayout engineBox;
    private final LiveCard live;
    private final WebUi.Card webCard;
    /** The running run's search of the web while its card stands here, else null. */
    private WebRun web;
    private final WebUi.Kept kept = new WebUi.Kept();
    private final WorkPane pane;
    /** The latest step on the hidden screen or a page: the live picture is of it. */
    private Sessions.Msg pictureOf;
    /** There is a live picture; the engine works for the chat; there is little height (the picture is folded then). */
    private boolean pictured, engineLive, low;
    /** The picture stood still while the chat was out of sight: the run's latest step on a screen counts as just run. */
    private boolean away;
    /** The chats where the user folded the live picture. */
    private static final java.util.Set<String> FOLDED = new java.util.HashSet<>();
    private final Activity a;
    private final ChatHub hub;
    private final Sessions.Session ses;
    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::tick;
    private String line = "";
    private boolean timed, shown;
    /** The team's members while the sheet with them is open. */
    private final Map<String, Tile> tiles = new LinkedHashMap<>();
    private Dialog crewSheet;
    private TextView crewTitle;
    private LinearLayout crewGrid, crewWeb;
    /** The search of the web that sheet has a line for, or null; all of it is open over the chat. */
    private WebRun crewRun;
    private boolean webOpen;
    private String crewShown = "";

    WorkLine(Activity a, ChatHub hub, Sessions.Session ses, Host host) {
        this.a = a;
        this.hub = hub;
        this.ses = ses;
        this.host = host;
        view = column(a);
        head = new StatusLine(a);
        // Auto: an agent waiting long for its model's answer can be skipped (ChatActivity.paintSkip)
        skip = pill(a, a.getString(R.string.auto_skip), ACCENT_TEXT, ACCENT_SOFT);
        skip.setContentDescription(a.getString(R.string.auto_skip_desc));
        skip.setVisibility(View.GONE);
        LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(a, 44));
        kp.setMarginEnd(dp(a, 6));
        head.addView(skip, head.getChildCount() - 1, kp);
        head.stop.setOnClickListener(v -> hub.stop(ses));
        head.setClipToOutline(true); // (the ripple keeps to its round ends)
        head.setForeground(a.getDrawable(ripple(a, false)));
        View.OnClickListener more = v -> {
            if (!crew(hub, ses).isEmpty()) crewSheet();
            // (an agent that tells of a command only once it has run has no command here: its processes are still there)
            // (the search has no row in the chat: where its card has no room, the line opens it)
            else if (ses.running && ses.cmd == null && web() != null) host.web();
            else if (ses.running && (ses.cmd != null || ses.dev && !ses.phoneStep)) host.command();
        };
        head.setOnClickListener(more);
        view.addView(head, full());
        final EngineUi.ChatCard[] card = new EngineUi.ChatCard[1];
        engine = card[0] = new EngineUi.ChatCard(a, () -> hub.stop(ses), () -> {
            EngineUi.toggle(ses.id);
            card[0].fold(EngineUi.folded(ses.id));
        });
        engine.fold(EngineUi.folded(ses.id));
        engine.view.setVisibility(View.GONE);
        engine.view.setBackground(outlined(a, CARD, 24, LINE, 1));
        engineBox = column(a);
        engineBox.addView(engine.view, full());
        view.addView(engineBox, full());
        live = new LiveCard(a, () -> {
            if (pictureOf != null) host.picture(pictureOf);
        });
        live.view.setOnClickListener(more);
        live.stop.setOnClickListener(v -> hub.stop(ses));
        live.skip.setOnClickListener(v -> {
            live.next(false);
            skip.performClick();
        });
        live.fold.setOnClickListener(v -> fold(true));
        live.unfold.setOnClickListener(v -> fold(false));
        view.addView(live.view);
        webCard = new WebUi.Card(a, () -> {
            if (pictureOf != null) host.picture(pictureOf);
        }, host::web, () -> {
            if (ses.running && ses.cmd != null) host.command();
            else host.web();
        });
        webCard.stop.setOnClickListener(v -> hub.stop(ses));
        webCard.skip.setOnClickListener(v -> {
            webCard.skip.setVisibility(View.GONE);
            skip.performClick();
        });
        view.addView(webCard.view, full());
        // on the line: the picture where the spinner is, in a place wide enough for a finger, and the button before Stop
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(dp(a, 44), dp(a, 44));
        pp.setMarginStart(-dp(a, 12));
        pp.setMarginEnd(-dp(a, 12));
        head.addView(live.tiny, 0, pp);
        LinearLayout.LayoutParams up = new LinearLayout.LayoutParams(dp(a, 44), dp(a, 44));
        up.setMarginEnd(dp(a, 4));
        head.addView(live.unfold, head.getChildCount() - 1, up);
        pane = new WorkPane(hub, ses.id, live.picture, () -> { // (the run's first picture: the line grows to the card)
            arrange();
            words(crew(hub, ses));
        });
        arrange();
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
     * that wait, that its service's server can't be reached (and that the VPN is off, when that is likely why). After
     * Stop, that it is stopping, whatever it waited for.
     */
    static String line(Context c, Sessions.Session ses, Sessions.Session busy) {
        if (busy != null) return c.getString(R.string.team_member_working, busy.title, busy.status.isEmpty() ? c.getString(R.string.chat_working) : busy.status);
        if (stopping(ses)) return c.getString(R.string.hub_stopping);
        // a model on this phone: what its engine is doing (loading, reading the request, writing), not just a wait
        // (its own request's, as the card: while another chat's is answered this one waits, and says so below)
        String engine = OnPhone.chat(ses) && ses.open.isEmpty() ? OnPhone.workLine(c, ses.id) : null;
        if (engine != null) return engine;
        String waits = waits(c, ses);
        return waits != null ? waits : ses.status.isEmpty() ? c.getString(R.string.chat_working) : ses.status;
    }

    /**
     * What is said instead of what the agent searches: it stops, a card waits for the user, or it waits itself, also to
     * try a failed request again (not while the engine on this phone works for it, which says so); null when none of these.
     */
    static String urgent(Context c, Sessions.Session ses, boolean engine) {
        if (stopping(ses)) return c.getString(R.string.hub_stopping);
        if (needs(ses)) return c.getString(R.string.work_waiting_you);
        if (engine) return null;
        String waits = waits(c, ses); // (first, as in line)
        ApiRetry retry = ses.retry;
        return waits == null && retry != null && retry.stands(ses.status) ? retry.line : waits;
    }

    /** That its server can't be reached, or that it waits for its model's answer; null when neither. */
    private static String waits(Context c, Sessions.Session ses) {
        String lost = cantReach(ses);
        if (lost != null) return c.getString(VpnHint.off(lost) ? R.string.chat_cant_reach_vpn : R.string.chat_cant_reach, lost);
        long quiet = waitingModel(ses);
        return quiet < QUIET_MS ? null : c.getString(R.string.chat_waiting_model, ses.brainName(), Rules.Rule.duration(c, (int) (quiet / 1000)));
    }

    /** How long the chat's agent has been waiting for its model's answer (ms), or 0 when it isn't. */
    static long waitingModel(Sessions.Session ses) {
        if (!ses.running || ses.streamAt <= 0 || !ses.open.isEmpty()) return 0;
        if (BuddyCore.get().cards().pendingChat() == ses) return 0; // (a card waits for the user)
        // (some agents tell of a call of Buddy's tools only once it is over)
        return Math.max(0, SystemClock.elapsedRealtime()
                - ApiRetry.waitingSince(Math.max(ses.streamAt, Tools.lastCall(ses.id)), ses.retry));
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
        if (!OnPhone.chat(ses)) return STRIP_TICK_MS;
        if (OnPhone.paused(ses.id)) return 2000; // (nothing moves, and painting warms the phone it waits for)
        return OnPhone.busy() || OnPhone.waiting(ses.id) ? LIVE_TICK_MS : STRIP_TICK_MS;
    }

    /** What Stop says: Stop all while the team's members work (they stop with the chat). */
    static int stopLabel(List<Sessions.Session> crew) {
        return crew.isEmpty() ? R.string.chat_stop : R.string.work_stop_all;
    }

    /** For how long the chat's agent has worked, or "". */
    static String ran(Context c, Sessions.Session ses) {
        return ses.running && ses.runFrom > 0 ? WorkUi.time(c, SystemClock.elapsedRealtime() - ses.runFrom) : "";
    }

    /** The line and how long the run goes on (when timed); for a team at work, how many work and how many need the user. */
    static String words(Context c, ChatHub hub, Sessions.Session ses, String line, boolean timed, List<Sessions.Session> crew) {
        if (crew.isEmpty()) {
            String t = timed ? ran(c, ses) : "";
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

    /** The same on a status line, here and in the bubble; a card that waits for the user is said instead of the line. */
    static void say(Context c, ChatHub hub, Sessions.Session ses, String line, boolean timed, List<Sessions.Session> crew, StatusLine to) {
        say(c, hub, ses, line, timed ? ran(c, ses) : "", crew, to);
    }

    private static void say(Context c, ChatHub hub, Sessions.Session ses, String line, String under, List<Sessions.Session> crew, StatusLine to) {
        String what = line;
        int needs = 0;
        if (!crew.isEmpty()) {
            int busy = ses.running && !Team.waits(hub, ses) ? 1 : 0;
            for (Sessions.Session h : crew) {
                if (needs(h)) needs++;
                else if (h.running) busy++;
            }
            what = c.getString(R.string.work_team_of, busy, ses.team.members.size() + 1);
            under = needs == 0 ? ran(c, ses) : c.getResources().getQuantityString(R.plurals.work_team_needs, needs, needs);
        } else if (ses.running && !stopping(ses) && needs(ses)) { // its card is in the chat, or in the bubble
            needs = 1;
            what = c.getString(R.string.work_waiting_you);
        }
        to.say(what, under);
        to.mark(needs == 0 ? 0 : R.drawable.ms_shield_person);
        to.setContentDescription(under.isEmpty() ? what : what + " · " + under);
    }

    // ------------------------------------------------------------------ the line

    /** As the chat is now. line: what is going on, in words; timed: how long the run goes on is said after it. */
    void refresh(boolean running, String line, boolean timed) {
        this.line = line;
        this.timed = timed;
        view.setVisibility(running ? View.VISIBLE : View.GONE);
        List<Sessions.Session> crew = crew(hub, ses);
        head.stop.setText(a.getString(stopLabel(crew)));
        live.stop.setText(head.stop.getText());
        webCard.stop.setText(head.stop.getText());
        arrange();
        words(crew);
        if (crewSheet != null && crew.isEmpty()) crewSheet.dismiss();
        again();
    }

    private void words(List<Sessions.Session> crew) {
        // beside a live picture: what the agent does, and under it always something (the engine's own line while a model
        // on this phone works), so neither line comes and goes
        EngineUi.Status engineNow = pictured && engineLive ? engine.status : null;
        String what = engineNow == null || stopping(ses) ? line : ses.status.isEmpty() ? a.getString(R.string.chat_working) : ses.status;
        // (between two steps the chat only knows that its model has the result; the engine knows whether it thinks yet)
        if (engineNow != null && what.equals(a.getString(R.string.hub_thinking))) what = engineNow.loading ? a.getString(R.string.engine_title_loading)
                : engineNow.reading ? EngineUi.ChatCard.readsWhat(a, ses) : EngineUi.ChatCard.writes(a, ses);
        say(a, hub, ses, what, engineNow != null ? engineNow.line : timed || pictured ? ran(a, ses) : "", crew, head);
        head.time.setTextColor(engineNow != null && engineNow.warm ? WARN : MUTED);
        if (pictured) live.say(head);
        if (web != null) {
            EngineUi.Status engineSays = engineLive ? engine.status : null;
            webCard.say(web, urgent(a, ses, engineSays != null), !stopping(ses) && needs(ses), engineSays, ran(a, ses), pictured ? pictureOf : null, opens(pictureOf));
        }
        if (crewSheet != null && crewTitle != null) { // (its heading and members as the team is now: one that started since comes in)
            crewTitle.setText(words(a, hub, ses, line, timed, crew));
            fillCrew(crew);
            fillWeb();
        }
    }

    /** The engine's card is live: in place of the line, or its status on the line when there is a live picture. */
    void engineLive(boolean on) {
        engineLive = on;
        arrange();
    }

    /** There is little height (the keyboard is open, a low window): the picture is folded, whatever the user chose. */
    void low(boolean on) {
        low = on;
    }

    private void fold(boolean on) {
        if (on) FOLDED.add(ses.id);
        else FOLDED.remove(ses.id);
        arrange();
        // (TalkBack goes on at the button that undoes it: the one tapped is gone)
        View to = on ? live.unfold : live.fold;
        to.post(() -> to.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
    }

    /** The live picture of this step can be opened big: the page is still in the background browser, or it is the phone's. */
    private boolean opens(Sessions.Msg m) {
        return m != null && WorkUi.Row.onScreen(m.work) && (m.work.kind != Work.WEB || Browser.hasTab(Browser.key(ses.id)));
    }

    /** The running run's search of the web, or null. */
    private WebRun web() {
        return ses.running ? kept.of(ses, WebUi.turn(ses, WebUi.first(ses), true)) : null;
    }

    /** All of it is open over the chat, or closed: the card's arrow does the other. */
    void webOpen(boolean on) {
        webOpen = on;
        webCard.open(on);
    }

    /** A screen reader goes on at the arrow that opened it, if it is still there. */
    boolean focusWeb() {
        if (web == null || view.getVisibility() != View.VISIBLE) return false;
        webCard.focusList();
        return true;
    }

    /** What stands here now: the line, the engine's card, or the live picture's card (or the line with it, folded). */
    private void arrange() {
        if (!ses.running) {
            pane.forget();
            pictureOf = null;
        }
        pictured = ses.running && pane.of(ses.runFrom);
        web = low || !webCard.fits() || !crew(hub, ses).isEmpty() ? null : web();
        boolean folded = web == null && pictured && (low || FOLDED.contains(ses.id)), card = web == null && pictured && !folded, next = skip.getVisibility() == View.VISIBLE;
        head.setVisibility(web != null || card || !pictured && engineLive ? View.GONE : View.VISIBLE);
        engineBox.setVisibility(web != null || pictured ? View.GONE : View.VISIBLE);
        webCard.view.setVisibility(web != null ? View.VISIBLE : View.GONE);
        webCard.skip.setVisibility(next ? View.VISIBLE : View.GONE);
        live.view.setVisibility(card ? View.VISIBLE : View.GONE);
        head.pictured(pictured);
        live.tiny.setVisibility(folded ? View.VISIBLE : View.GONE);
        // (not where it can't open, nor beside Next or a long Stop all on a narrow screen: there is no room for both)
        live.unfold.setVisibility(folded && !low && !next && roomToUnfold() ? View.VISIBLE : View.GONE);
        if (web != null) live.lend(webCard.place);
        else live.folded(folded);
        live.next(next);
    }

    /** The folded line has room for its button beside the picture, a few words and the whole of Stop. */
    private boolean roomToUnfold() {
        Button s = head.stop;
        float stop = s.getPaint().measureText(s.getText().toString()) + s.getPaddingStart() + s.getPaddingEnd();
        // (its edges 22, the picture 20, the words 56 and their edges 20, the button 48)
        return view.getWidth() == 0 || view.getWidth() - stop >= dp(a, 22 + 20 + 56 + 20 + 48);
    }

    // ------------------------------------------------------------------ live

    /**
     * The live picture as it is now. m: the running step, if it is one on the hidden screen or a page; null: another
     * kind, or the agent thinks, and the last picture stays. on: the chat is in sight, and nothing over it has it.
     */
    void look(boolean on, Sessions.Msg m) {
        if (!on || !ses.running) {
            pane.close();
            away = true;
            return;
        }
        // (no picture yet, back in the chat, or a step too short to be seen: the run's latest such step has it)
        boolean known = pane.of(ses.runFrom) && !away;
        for (int i = ses.messages.size() - 1, n = 0; m == null && i >= 0 && n < 60; i--, n++) {
            Sessions.Msg x = ses.messages.get(i);
            if (x.madeAt < ses.runFrom || known && x == pictureOf) break;
            if (WorkUi.Row.onScreen(x.work)) m = x;
        }
        away = false;
        if (m != null) pictureOf = m;
        pane.keep(m == null ? null : m.work);
    }

    /** The chat's screen goes: no picture is held or fetched. */
    void close() {
        setShown(false);
        pane.detach();
    }

    /** The chat is on the screen or not: the clock and the live pictures go only while it is. */
    void setShown(boolean on) {
        shown = on;
        if (!on) {
            pane.close(); // (it keeps what it shows; a page's frames would go on, and keep the browser up)
            away = true;
        }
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
        crewTitle = Ui.title(a, words(a, hub, ses, line, timed, crew(hub, ses)), 18);
        box.addView(crewTitle);
        crewGrid = column(a);
        LinearLayout.LayoutParams gp = full();
        gp.topMargin = dp(a, 12);
        box.addView(crewGrid, gp);
        crewShown = "";
        fillCrew(crew(hub, ses));
        crewWeb = column(a);
        box.addView(crewWeb, full());
        crewRun = null;
        fillWeb();
        crewSheet = bottomSheet(a, box);
        crewSheet.setOnDismissListener(d -> {
            rest();
            tiles.clear();
            crewSheet = null;
            crewGrid = crewWeb = null;
            crewTitle = null;
        });
        crewSheet.show();
    }

    /** What the leader itself searches on the web: no rows in the chat have it, and no card here while its team works. */
    private void fillWeb() {
        WebRun r = web();
        if (r == crewRun || crewWeb == null) return;
        crewRun = r;
        crewWeb.removeAllViews();
        if (r == null) return;
        View v = WebUi.line(a, r, "", () -> {
            if (crewSheet != null) crewSheet.dismiss();
            if (!webOpen) host.web();
        });
        v.setBackground(outlined(a, CARD, 22, OUTLINE, 1));
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(a, 12);
        crewWeb.addView(v, p);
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
     * live: the chat has one live picture at most, its own agent's.)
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
