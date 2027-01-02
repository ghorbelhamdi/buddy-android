package app.buddy.assistant;

import android.app.KeyguardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * What a watch sees and what it may do. Only what is listed in handle() can be reached from one, and each of them looks
 * everything up again on the main thread: the watch may have been removed, the chat may be incognito by now, or another card
 * may wait. Which card a watch may see and which change needs a yes on the phone is decided by WatchRules.
 *
 * The watch says {"op": ..., ...}. With an "id" it gets {"re": id, "ok": true, ...} or {"re": id, "error": words for the
 * user}. By itself the phone says {"push": "state" | "chat" | "ended" | "heard" | "removed" | "asking", ...}; "asking" with
 * "re" means that a yes on the phone is waited for before that request is answered. A new kind of push is one that an older
 * watch app skips.
 *
 *   choices {chat|null, agent?, model?}: chat, title, running, agent, agents [{id, name, about}] ("auto" first where a chat can pick
 *       a free one itself), models [{id, name} or {heading}], model, modelName (for one that isn't in that list), efforts
 *       [{id, name}], effort, approvals ("" | "routine" | "strict", left out where a chat has none), pinned, archived, dev,
 *       background, linux, canBackground
 *   set {chat, key, value}: note? (words for the user, when it takes effect later)
 *   usage {fresh?}: usage [{id, name, color, percent, text, until, bars [{percent, text, until}]}], as known now, or with
 *       fresh once the phone has asked for new numbers
 *   routines: routines [{id, name, when, about, chat|null, on, canSwitch, running, last}]
 *   routine {routine, do: "run" | "on" | "off"}: note?
 *   rules: rules [{id, name, text, on}]
 *   send {n, chat|null, text, fresh? {agent, model, effort, dev, background}}: chat, run
 *   shot {chat}: a picture (WatchWire), or an error; with "again": true there may be one later
 */
final class WatchDesk {
    /** A run may be followed by another one at once (a waiting message, a team's leader that carries on). */
    private static final long SETTLE_MS = 300;
    /** This long a watch in front has to show the end of a run before the phone's notice tells it. */
    private static final long SEEN_MS = 5000;
    /**
     * The phone stays awake this long for a task from a watch, from its last step on: a command may work for long without a
     * word. As for a scheduled one (Schedules.holdWake).
     */
    private static final long RUN_AWAKE_MS = 90 * 60_000;

    private static final Handler main = new Handler(Looper.getMainLooper());

    private WatchDesk() {
    }

    // ------------------------------------------------------------ what comes in

    /** One message, on the connection's own thread. */
    static void handle(WatchLink.Conn k, JSONObject o) throws JSONException {
        String op = o.optString("op");
        switch (op) {
            case "front": front(k, o); return;
            case "open": open(k, text(o, "chat").isEmpty() ? null : text(o, "chat")); return;
            case "close": k.chat = null; return;
            case "talk": WatchSpeech.start(k, o.optString("t"), o.optString("enc")); return;
            case "talkEnd": WatchSpeech.end(k, o.optString("t")); return;
            case "talkCancel": WatchSpeech.cancel(k, o.optString("t")); return;
            case "seen": seen(k, text(o, "chat"), o.optInt("run", -1)); return;
            default:
        }
        if (!o.has("id")) return; // (an op of a newer watch app that wants no answer)
        int id = o.optInt("id");
        JSONObject a = k.locked ? error(k.app().getString(R.string.watch_locked)) : ask(k, id, op, o);
        if (a != null) say(k, id, a);
    }

    /** The answer, or null: it comes later (a yes on the phone, a picture). */
    private static JSONObject ask(WatchLink.Conn k, int id, String op, JSONObject o) throws JSONException {
        switch (op) {
            case "send": return send(k, id, o);
            case "stop": return stop(k, text(o, "chat"), o.optInt("run", -1));
            case "stopAll": return stopAll(k);
            case "card": return card(k, o);
            case "choices": return choices(k, text(o, "chat"), text(o, "agent"), text(o, "model"));
            case "set": return set(k, id, text(o, "chat"), text(o, "key"), o);
            case "delete": return delete(k, text(o, "chat"));
            case "usage": return usage(k, id, o.optBoolean("fresh"));
            case "routines": return routines(k);
            case "routine": return routine(k, id, text(o, "routine"), text(o, "do"));
            case "rules": return rules(k);
            case "rule": return rule(k, id, text(o, "rule"), o.optBoolean("on"));
            case "shot": return shot(k, id, text(o, "chat"));
            default: return error(k.app().getString(R.string.watch_refused));
        }
    }

    /** A text, "" when it isn't there or null (org.json makes the word "null" of that). */
    private static String text(JSONObject o, String key) {
        return o.isNull(key) ? "" : o.optString(key);
    }

    private static JSONObject error(String why) throws JSONException {
        return new JSONObject().put("error", why);
    }

    private static JSONObject ok() {
        return new JSONObject();
    }

    private static void say(WatchLink.Conn k, int id, JSONObject answer) throws JSONException {
        answer.put("re", id);
        if (!answer.has("error")) answer.put("ok", true);
        k.say(answer);
    }

    /** Runs work on the main thread while this connection counts. Null: it doesn't, or Buddy was too busy. */
    private static <T> T onMain(WatchLink.Conn k, Callable<T> work) {
        return WebDevices.onMain(() -> k.live() ? work.call() : null);
    }

    /** Work that gives the answer, on the main thread. */
    private static JSONObject answer(WatchLink.Conn k, Callable<JSONObject> work) throws JSONException {
        JSONObject a = onMain(k, work);
        return a != null ? a : error(k.app().getString(R.string.watch_no_answer));
    }

    /**
     * The chat with this id, if a watch may have it: not an incognito one, nor a sub-agent's. members: also the one of a
     * team's member, which opens from its team's chat. Main thread.
     */
    private static Sessions.Session find(Context c, String id, boolean members) {
        ChatHub hub = ChatHub.get(c);
        Sessions.Session s = id == null || id.isEmpty() ? null : hub.sessions.find(id);
        if (s == null || s.incognito || hub.topChat(s).incognito) return null;
        return s.parent.isEmpty() || members && WebDevices.memberParent(c, s) != null ? s : null;
    }

    private static JSONObject gone(Context c) throws JSONException {
        return error(c.getString(R.string.notice_reply_gone));
    }

    /**
     * Is the phone locked, so that only its owner gets in? Not Triggers.locked, which a dark screen is too: a phone that lies
     * unlocked on the table may be used from the wrist.
     */
    static boolean phoneLocked(Context c) {
        KeyguardManager g = c.getSystemService(KeyguardManager.class);
        return g == null || g.isDeviceLocked();
    }

    // ------------------------------------------------------------ in front, and the chat that is open

    private static void front(final WatchLink.Conn k, JSONObject o) {
        k.width = o.optInt("w");
        k.height = o.optInt("h");
        k.locked = o.optBoolean("locked", true);
        k.front = o.optBoolean("on");
        if (k.front) k.away = 0;
        else if (k.away == 0) k.away = SystemClock.elapsedRealtime();
        if (!k.looks()) return;
        k.anew = true;
        k.box.changed(true, true, true);
        main.post(() -> {
            if (!k.looks()) return;
            Voice.prepareRemote(k.app());
            read(k);
        });
    }

    private static void open(final WatchLink.Conn k, String chat) {
        k.chat = chat;
        k.anew = true;
        k.box.changed(true, true, true);
        main.post(() -> read(k));
    }

    /** The open chat is on the wrist now: it isn't unread any more, and its notice has said enough. Main thread. */
    private static void read(WatchLink.Conn k) {
        if (!k.looks()) return;
        Sessions.Session s = find(k.app(), k.chat, true);
        if (s != null) read(k.app(), s);
    }

    private static void read(Context c, Sessions.Session s) {
        RunNotices.seen(c, s.id);
        if (!s.unread) return;
        s.unread = false;
        ChatHub hub = ChatHub.get(c);
        hub.sessions.save(s);
        hub.changed();
    }

    /** The watch showed how that run ended. */
    private static void seen(final WatchLink.Conn k, String chat, int run) {
        main.post(() -> {
            if (!k.looks()) return;
            Sessions.Session s = find(k.app(), chat, true);
            if (s == null || s.running || s.runId != run) return; // (it was the end of an earlier one)
            runs.seen(chat, run);
            read(k.app(), s);
        });
    }

    // ------------------------------------------------------------ what goes out

    private static String hex(int color) {
        return String.format("#%06X", color & 0xFFFFFF);
    }

    /** {push: "state"} as things are now; null when Buddy was too busy to say. */
    static String state(WatchLink.Conn k) {
        return onMain(k, () -> {
            Context c = k.app();
            WatchLink.Watch w = k.watch();
            if (w == null) return null;
            ChatHub hub = ChatHub.get(c);
            Cards cards = BuddyCore.get().cards();
            boolean locked = phoneLocked(c);
            k.toldLocked = locked;
            MainActivity.ChatLists lists = new MainActivity.ChatLists(hub.sessions, cards); // (as the app's own list)
            List<Sessions.Session> all = new ArrayList<>(lists.working);
            all.addAll(lists.pinned);
            all.addAll(lists.recent);
            JSONArray chats = new JSONArray();
            int working = 0;
            for (Sessions.Session s : all) {
                if (s.incognito) continue;
                if (s.running) working++;
                if (chats.length() < WatchRules.CHATS) chats.put(row(c, s, cards));
            }
            JSONObject o = new JSONObject().put("push", "state").put("locked", locked).put("working", working).put("chats", chats);
            waiting(c, hub, cards, w, locked, o);
            String why = Voice.remoteWhy(c);
            // (what this Buddy can do, not what there is already: the first team and the first routine can be made there, too)
            return o.put("can", new JSONObject().put("talk", why == null).put("talkWhy", why == null ? JSONObject.NULL : why)
                    .put("screen", Edition.full() != null && w.screen).put("background", Prefs.backgroundPaired(c))
                    .put("linux", Linux.installed(c)).put("routines", true).put("rules", !Rules.all(c).isEmpty())
                    .put("team", true)).toString();
        });
    }

    private static JSONObject row(Context c, Sessions.Session s, Cards cards) throws JSONException {
        String preview = "";
        for (int i = s.messages.size() - 1; i >= 0; i--) {
            Sessions.Msg m = s.messages.get(i);
            if (m.kind != Kind.USER && m.kind != Kind.BUDDY || m.preview().isEmpty()) continue;
            preview = Ui.linkText(m.preview()).replace('\n', ' ');
            if (m.kind == Kind.USER) preview = c.getString(R.string.main_chat_last_you, preview);
            break;
        }
        return head(c, s, cards).put("unread", s.unread).put("pinned", s.pinned).put("team", s.team != null)
                .put("ago", MainActivity.ago(s.updated)).put("preview", WatchRules.clip(preview, 160));
    }

    /** What the list and the open chat both say of a chat. */
    private static JSONObject head(Context c, Sessions.Session s, Cards cards) throws JSONException {
        boolean waits = cards != null && cards.waitingIn(s);
        Sessions.Session busy = WorkLine.busyMember(ChatHub.get(c), s); // (its team works while its own agent rests)
        String status = waits ? c.getString(R.string.main_chat_waiting) : busy != null ? WatchRules.clip(WorkLine.line(c, s, busy), 200)
                : !s.running ? "" : s.open.isEmpty() && OnPhone.chat(s) && OnPhone.paused(s.id) ? c.getString(R.string.engine_note_cooling)
                : s.status.isEmpty() ? c.getString(R.string.main_chat_working) : WatchRules.clip(s.status, 200);
        return new JSONObject().put("id", s.id).put("title", WatchRules.clip(s.label(), 200)).put("agent", s.backend)
                .put("name", s.brainName()).put("color", hex(Ui.agentColor(s.backend, true))).put("running", s.running || busy != null)
                .put("waiting", waits).put("status", status).put("run", s.runId);
    }

    /** card and phoneCard: what waits for the user, or only that something does. */
    private static void waiting(Context c, ChatHub hub, Cards cards, WatchLink.Watch w, boolean locked, JSONObject o) throws JSONException {
        Cards.Card card = cards == null ? null : cards.currentCard();
        WatchRules.Show show = card == null ? WatchRules.Show.NOTHING : show(c, cards, card);
        boolean onPhone = show == WatchRules.Show.ON_PHONE;
        // (a step that waits for a tap on the phone stands beside the card that waits)
        if (cards != null && cards.handOffWaits()) for (Sessions.Session s : hub.sessions.all)
            onPhone |= !s.incognito && !hub.topChat(s).incognito && cards.handOff(s) != null;
        o.put("phoneCard", onPhone);
        if (show != WatchRules.Show.CARD) {
            o.put("card", JSONObject.NULL);
            return;
        }
        Sessions.Session s = card.chat == null ? null : hub.sessions.find(card.chat);
        long[] timer = cards.countdown();
        o.put("card", new JSONObject().put("card", Long.toString(card.id)).put("chat", s == null ? JSONObject.NULL : s.id)
                .put("title", s != null ? WatchRules.clip(s.label(), 200) : card.from != null ? card.from : c.getString(R.string.watch_card_other))
                // (whole, up to a length that can't be approved there anyway)
                .put("text", WatchRules.clip(card.text, WatchRules.MESSAGE_MAX)).put("options", card.options == null ? JSONObject.NULL : new JSONArray(card.options))
                .put("open", card.open).put("approve", approve(card, w, locked))
                .put("remaining", timer[0] == 0 ? 0 : Math.max(0, timer[0] - SystemClock.elapsedRealtime())).put("duration", timer[1]));
    }

    private static WatchRules.Show show(Context c, Cards cards, Cards.Card card) {
        ChatHub hub = ChatHub.get(c);
        Sessions.Session s = card.chat == null ? null : hub.sessions.find(card.chat);
        String all = card.options == null ? card.text : card.text + "\n" + android.text.TextUtils.join("\n", card.options);
        // (a card of a chat that isn't there: nobody knows whether that was an incognito one)
        return WatchRules.card(s != null && (s.incognito || hub.topChat(s).incognito), card.handOff != null, card.inBuddyOnly,
                card.chat != null && s == null || WebDevices.hidden(cards), WebDevices.money(all));
    }

    private static String approve(Cards.Card card, WatchLink.Watch w, boolean locked) {
        return WatchRules.approve(card.text.length(), card.smallScreen, locked, w.whileLocked, card.onScreen);
    }

    /** {push: "chat"} with at most that many messages; null when Buddy was too busy to say. */
    static String chat(WatchLink.Conn k, int most) {
        return onMain(k, () -> {
            Context c = k.app();
            String id = k.chat;
            if (id == null) return "";
            ChatHub hub = ChatHub.get(c);
            Sessions.Session s = find(c, id, true);
            JSONArray messages = new JSONArray();
            if (s == null) { // (deleted, or incognito by now: it says so in the place of its messages)
                messages.put(new JSONObject().put("k", "error").put("t", c.getString(R.string.notice_reply_gone)));
                return new JSONObject().put("push", "chat").put("id", id).put("title", "").put("agent", "").put("name", "")
                        .put("color", hex(Ui.agentColor("claude", true))).put("running", false).put("status", "").put("run", -1)
                        .put("outcome", JSONObject.NULL).put("messages", messages).put("team", JSONObject.NULL).toString();
            }
            List<JSONObject> last = new ArrayList<>();
            for (int i = s.messages.size() - 1; i >= 0 && last.size() < most; i--) {
                Sessions.Msg m = s.messages.get(i);
                if (m.kind != Kind.USER && m.kind != Kind.BUDDY && m.kind != Kind.NOTE && m.kind != Kind.ERROR) continue;
                String t = Ui.linkText(m.label()).toString().trim();
                if (t.isEmpty()) continue;
                JSONObject x = new JSONObject().put("k", m.kind.name().toLowerCase(java.util.Locale.ROOT))
                        .put("t", WatchRules.clip(t, WatchRules.MESSAGE_MAX));
                if (!m.fromName.isEmpty()) x.put("from", m.fromName).put("color", m.from.isEmpty() ? JSONObject.NULL : Team.hex(m.color)[0]);
                last.add(0, x);
            }
            for (JSONObject x : last) messages.put(x);
            if (s.interrupted && !s.running) messages.put(new JSONObject().put("k", "error").put("t", c.getString(R.string.hub_interrupted)));
            JSONArray team = null;
            if (s.team != null) {
                team = new JSONArray();
                for (Team.Member m : s.team.members) {
                    Sessions.Session h = Team.session(hub, s.id, m.id);
                    team.put(new JSONObject().put("chat", h == null ? "" : h.id).put("name", m.name).put("agent", h == null ? m.agent : h.backend)
                            .put("state", TeamUi.state(c, h)).put("color", Team.hex(m.color)[0]).put("running", h != null && h.running));
                }
            }
            return head(c, s, BuddyCore.get().cards()).put("push", "chat").put("outcome", s.outcome == null ? JSONObject.NULL : s.outcome)
                    // (how far a run is: its steps, and when it began by the phone's clock, see WatchLink.dated)
                    .put("step", s.running ? s.runSteps : 0).put("began", s.running ? s.runStartedAt : 0)
                    .put("messages", messages).put("team", team == null ? JSONObject.NULL : team).toString();
        });
    }

    // ------------------------------------------------------------ a message

    /** One message at a time, whichever watch it comes from: a number is looked up and kept before the next is. */
    private static final Object SENDING = new Object();

    private static JSONObject send(final WatchLink.Conn k, final int id, final JSONObject o) throws JSONException {
        final Context c = k.app();
        final String n = text(o, "n"), words = text(o, "text").trim();
        final boolean fresh = o.isNull("chat") || text(o, "chat").isEmpty();
        if (!WatchRules.number(n) || words.isEmpty()) return error(c.getString(R.string.watch_refused));
        if (words.length() > WatchWire.TEXT_MAX) return error(c.getString(R.string.watch_too_long));
        String was = WatchLink.sent(c, k.id).answer(n);
        if (was != null) return again(c, was);
        JSONObject f = fresh ? o.optJSONObject("fresh") : null;
        final JSONObject with = f == null ? new JSONObject() : f;
        if (!fresh || !(with.optBoolean("dev") || with.optBoolean("background"))) return send(k, n, words, o, with, false);
        // a new chat that may do more than new chats do on this phone: the phone asks, as for a paired browser
        synchronized (k.asking) {
            if (n.equals(k.asksFor)) { // (the watch asks again how it goes: the same card, and the answer goes to this request)
                k.asksAs = id;
                return null;
            }
        }
        String what = onMain(k, () -> {
            String s = "";
            if (with.optBoolean("dev") && Linux.installed(c) && !Prefs.devMode(c)) s = c.getString(R.string.chat_linux_tools_title) + "\n";
            if (with.optBoolean("background") && Prefs.backgroundPaired(c) && !Prefs.backgroundDefault(c))
                s += c.getString(R.string.chat_background) + "\n";
            return s;
        });
        if (what == null) return error(c.getString(R.string.watch_no_answer));
        if (what.isEmpty()) return send(k, n, words, o, with, false);
        return confirm(k, id, n, what + c.getString(R.string.main_new_chat) + "\n\n" + WatchRules.clip(words, 600),
                () -> send(k, n, words, o, with, true));
    }

    /** What was said to that number before. */
    private static JSONObject again(Context c, String was) throws JSONException {
        // Buddy was closed, or the phone was too busy, in the middle of it: only the chat itself says whether it went
        return was.isEmpty() ? error(c.getString(R.string.watch_unsure)) : new JSONObject(was);
    }

    /** allowed: the phone said yes to what the new chat may do. Not on the main thread. */
    private static JSONObject send(WatchLink.Conn k, String n, String words, JSONObject o, JSONObject with, boolean allowed)
            throws JSONException {
        final Context c = k.app();
        synchronized (SENDING) {
            WatchRules.Sent sent = WatchLink.sent(c, k.id);
            String was = sent.answer(n);
            if (was != null) return again(c, was);
            sent.put(n, "");
            WatchLink.saveSent(c, k.id, sent);
            // 0: not at it yet, 1: it goes, 2: given up, so it never goes
            final AtomicInteger gate = new AtomicInteger();
            JSONObject a = onMain(k, () -> {
                Sessions.Session s = o.isNull("chat") || text(o, "chat").isEmpty() ? null : find(c, text(o, "chat"), true);
                boolean made = false;
                if (s == null) {
                    if (!text(o, "chat").isEmpty()) return gone(c);
                    String agent = agentFor(c, with);
                    String no = refused(c, with, agent, allowed);
                    if (no != null) return error(no);
                    if (!gate.compareAndSet(0, 1)) return null;
                    s = create(c, with, agent);
                    made = true;
                } else if (!gate.compareAndSet(0, 1)) return null;
                String no = ReplyNotices.send(c, s, words);
                if (no != null) {
                    if (made && s.messages.isEmpty() && !s.running) ChatHub.get(c).delete(s, false, false);
                    return error(no);
                }
                runs.fromWatch(s.id);
                look();
                return new JSONObject().put("chat", s.id).put("run", s.runId);
            });
            if (a == null && !gate.compareAndSet(0, 2)) return again(c, ""); // (it may still go: its number stays taken)
            if (a == null) a = error(c.getString(R.string.watch_no_answer));
            if (a.has("error")) sent.drop(n); // it certainly didn't go
            else sent.put(n, a.toString());
            WatchLink.saveSent(c, k.id, sent);
            return a;
        }
    }

    /** The agent of a new chat, or null: none of that name, or none that is free to be picked. */
    private static String agentFor(Context c, JSONObject with) {
        String a = text(with, "agent");
        if (a.equals("auto")) return Auto.firstAgent(c);
        if (a.isEmpty()) a = Prefs.backend(c);
        return Account.known(a) ? a : null;
    }

    /** Why there can't be such a chat, or null. */
    private static String refused(Context c, JSONObject with, String agent, boolean allowed) {
        if (agent == null) return c.getString("auto".equals(text(with, "agent")) ? R.string.auto_none_set_up : R.string.web_unchanged);
        if (!SetupState.signedIn(c, agent)) return c.getString(R.string.rules_log_not_signed_in, Account.nameOf(agent));
        if (!allowed && (with.optBoolean("dev") && Linux.installed(c) && !Prefs.devMode(c)
                || with.optBoolean("background") && Prefs.backgroundPaired(c) && !Prefs.backgroundDefault(c)))
            return c.getString(R.string.web_unchanged); // (the phone's settings changed since it was asked)
        return "auto".equals(text(with, "agent")) || offers(agent, text(with, "model")) ? null : c.getString(R.string.web_unchanged);
    }

    /** A model of that agent's list, or "" for its own choice. */
    private static boolean offers(String agent, String model) {
        if (model.isEmpty()) return true;
        for (String[] m : Models.options(agent, true, model)) if (model.equals(m[0])) return true;
        return false;
    }

    private static Sessions.Session create(Context c, JSONObject with, String agent) {
        ChatHub hub = ChatHub.get(c);
        boolean auto = "auto".equals(text(with, "agent"));
        Sessions.Session s = hub.create(agent, false, with.has("dev") ? with.optBoolean("dev") && Linux.installed(c) : Prefs.devMode(c));
        if (with.has("background")) s.background = with.optBoolean("background") && Prefs.backgroundPaired(c);
        if (auto) {
            hub.setAuto(s, true);
            return s;
        }
        if (!text(with, "model").isEmpty()) hub.setModel(s, text(with, "model"));
        String effort = text(with, "effort");
        String[][] levels = effort.isEmpty() ? null : Models.efforts(s);
        // (one the model picked after it doesn't have is left out: the agent takes its own)
        if (levels != null) for (String[] l : levels) if (effort.equals(l[0])) hub.setEffort(s, effort);
        return s;
    }

    // ------------------------------------------------------------ stopping

    private static JSONObject stop(WatchLink.Conn k, String chat, int run) throws JSONException {
        final Context c = k.app();
        return answer(k, () -> {
            Sessions.Session s = find(c, chat, true);
            if (s == null) return gone(c);
            ChatHub hub = ChatHub.get(c);
            // the run the user saw, never one that began since
            if (s.runId != run || !(s.running || s.parent.isEmpty() && Team.working(hub, s))) return error(c.getString(R.string.watch_not_running));
            runs.forget(s.id);
            hub.stop(s);
            return ok();
        });
    }

    /** As the phone's own Stop: also saved steps, live voice and whatever else uses the tools. */
    private static JSONObject stopAll(WatchLink.Conn k) throws JSONException {
        return answer(k, () -> {
            for (String id : runs.started()) runs.forget(id);
            RunControl.stop();
            return ok();
        });
    }

    // ------------------------------------------------------------ the card that waits

    private static JSONObject card(WatchLink.Conn k, JSONObject o) throws JSONException {
        final Context c = k.app();
        final String what = o.has("approve") ? o.optBoolean("approve") ? "approve" : "deny"
                : o.has("option") ? "option" : o.has("words") ? "words" : o.has("hold") ? "hold" : "";
        return answer(k, () -> {
            WatchLink.Watch w = k.watch();
            Cards cards = BuddyCore.get().cards();
            Cards.Card card = cards == null ? null : cards.currentCard();
            // (Approve is for what the user has before their eyes)
            if (w == null || card == null || !k.looks()) return error(c.getString(R.string.watch_card_gone));
            boolean locked = phoneLocked(c);
            switch (WatchRules.answer(show(c, cards, card), Long.toString(card.id).equals(text(o, "card")), what, card.options != null,
                    card.open, approve(card, w, locked))) {
                case GONE: return error(c.getString(R.string.watch_card_gone));
                case UNLOCKED_FIRST: return error(c.getString(R.string.watch_unlock_first));
                case ON_PHONE: return error(c.getString(R.string.web_on_phone));
                default:
            }
            String chat = card.chat;
            boolean done;
            switch (what) {
                case "approve":
                    card.whileLocked = locked; // (before its tool hears the yes)
                    done = cards.answerFromNotice(card.id, true, null);
                    break;
                case "deny": done = cards.answerFromNotice(card.id, false, null); break;
                case "option": done = card.options.contains(text(o, "option")) && cards.answerFromNotice(card.id, true, text(o, "option")); break;
                case "words": {
                    String words = WatchRules.clip(text(o, "words").trim(), WatchWire.TEXT_MAX);
                    done = !words.isEmpty() && cards.answerQuestion(card.id, words);
                    break;
                }
                default:
                    cards.stopCountdown();
                    return ok();
            }
            if (!done) card.whileLocked = false; // (it still waits: a later yes is another one)
            // as after a button of its notice (CoreNotice): that one goes, unless the chat's next card needs it
            if (cards.ownsNotices() && (done || !BuddyCore.cardWaiting(chat))) Triggers.approvalDone(c, chat);
            return done ? ok() : error(c.getString(R.string.watch_card_gone));
        });
    }

    // ------------------------------------------------------------ a yes on the phone

    /**
     * Asks on the phone whether this watch may do that, and answers the request then: with what yes gives, or with a no. On a
     * thread of its own, so that Stop works meanwhile; one question at a time for each watch. The card goes when the
     * connection does, so nothing happens that the watch has given up. n: the message's number, "" for anything else.
     */
    private static JSONObject confirm(final WatchLink.Conn k, int id, String n, String what, Callable<JSONObject> yes)
            throws JSONException {
        final Context c = k.app();
        final WatchLink.Watch w = k.watch();
        if (w == null || !k.asking.compareAndSet(false, true)) return error(c.getString(R.string.watch_asking));
        synchronized (k.asking) {
            k.asksFor = n.isEmpty() ? null : n;
            k.asksAs = id;
        }
        k.say(new JSONObject().put("push", "asking").put("re", id));
        new Thread(() -> {
            JSONObject a = null;
            try {
                McpServer.CALLER_GONE.set(() -> !k.live());
                boolean allowed;
                try {
                    allowed = WebDevices.askOnPhone(BuddyCore.get(), c.getString(R.string.web_confirm_change, w.name) + "\n\n" + what)
                            .startsWith("APPROVED");
                } finally {
                    McpServer.CALLER_GONE.remove();
                }
                a = allowed && k.live() ? yes.call() : error(c.getString(R.string.watch_not_allowed));
            } catch (Exception e) {
                // (nothing was changed, or nobody knows: the watch hears that there was no answer)
            }
            int as;
            synchronized (k.asking) {
                as = k.asksAs;
                k.asksFor = null;
            }
            k.asking.set(false);
            try {
                say(k, as, a != null ? a : error(c.getString(R.string.watch_no_answer)));
            } catch (JSONException ignored) {
            }
        }, "watch-ask").start();
        return null;
    }

    // ------------------------------------------------------------ a chat's settings

    /** What can be picked for a chat, or for a new one (chat ""), whose agent and model may be named. */
    private static JSONObject choices(WatchLink.Conn k, String chat, String picked, String model) throws JSONException {
        final Context c = k.app();
        return answer(k, () -> {
            Sessions.Session s = chat.isEmpty() ? null : find(c, chat, false);
            if (s == null && !chat.isEmpty()) return gone(c);
            JSONObject o = new JSONObject();
            JSONArray agents = new JSONArray(), models = new JSONArray(), efforts = new JSONArray();
            boolean canAuto = Auto.firstAgent(c) != null && (s == null || Auto.eligible(c, s));
            if (canAuto) agents.put(new JSONObject().put("id", "auto").put("name", c.getString(R.string.auto_name))
                    .put("about", c.getString(R.string.watch_auto)));
            // (picked while the chat works: it switches when that is done, and the models are that agent's)
            NextAgent next = s == null ? null : Models.next(s);
            String agent = s == null ? null : next.agent;
            for (Account a : Account.ALL) {
                if (!a.agent.equals(agent) && !SetupState.signedIn(c, a.agent)) continue;
                agents.put(new JSONObject().put("id", a.agent).put("name", a.name()).put("about", left(c, a.agent)));
                if (s == null && (a.agent.equals(picked) || agent == null || !agent.equals(picked) && a.agent.equals(Prefs.backend(c)))) agent = a.agent;
            }
            if (agent != null) for (String[] m : Models.options(agent, true, s == null ? model : next.model))
                models.put(m[0] == null ? new JSONObject().put("heading", m[1]) : new JSONObject().put("id", m[0]).put("name", m[1]));
            // (each model has levels of its own, or none)
            String[][] levels = s != null ? Models.efforts(next) : agent != null ? Models.efforts(agent, offers(agent, model) ? model : "") : null;
            if (levels != null) for (String[] l : levels) efforts.put(new JSONObject().put("id", l[0]).put("name", l[1]));
            boolean auto = s != null ? Auto.next(c, s) : canAuto && "auto".equals(picked);
            o.put("chat", s == null ? JSONObject.NULL : s.id).put("title", s == null ? "" : s.label()).put("running", s != null && s.running)
                    .put("agent", auto ? "auto" : agent == null ? "" : agent).put("agents", agents)
                    .put("models", models).put("model", s == null ? "" : next.model)
                    .put("modelName", s == null || next.model.isEmpty() ? "" : Models.label(next.agent, next.model))
                    .put("efforts", efforts).put("effort", s == null ? "" : next.effort)
                    .put("pinned", s != null && s.pinned).put("archived", s != null && s.archived)
                    .put("dev", s != null ? s.dev : Prefs.devMode(c)).put("linux", Linux.installed(c) && (s == null || !Lite.small(s)))
                    .put("background", s != null ? s.background : Prefs.backgroundPaired(c) && Prefs.backgroundDefault(c))
                    .put("canBackground", Prefs.backgroundPaired(c));
            if (s != null && WebDevices.asksInApps() && ChatHub.get(c).approvalsEditable(s)) o.put("approvals", s.approvals);
            return o;
        });
    }

    private static final String[] APPROVALS = {"", "routine", "strict"};

    /** What the agent's plan has left, where that is known. */
    private static String left(Context c, String agent) {
        FreeUsage.Gauge most = null;
        for (FreeUsage.Gauge g : gauges(c, agent)) if (most == null || g.used > most.used) most = g;
        return most == null ? "" : most.text;
    }

    /** What a change comes to, before it is made. */
    private static final class Change {
        String error, ask, old;
        Sessions.Session s;
    }

    private static JSONObject set(final WatchLink.Conn k, int id, final String chat, final String key, JSONObject o) throws JSONException {
        final Context c = k.app();
        final boolean on = o.optBoolean("value");
        final String value = text(o, "value");
        final Change x = onMain(k, () -> {
            Change y = new Change();
            y.s = find(c, chat, false);
            if (y.s == null) {
                y.error = c.getString(R.string.notice_reply_gone);
                return y;
            }
            y.old = y.s.approvals;
            if ("approvals".equals(key) && (!java.util.Arrays.asList(APPROVALS).contains(value) || !WebDevices.asksInApps()))
                y.error = c.getString(R.string.web_unchanged);
            // (what is on already needs no yes)
            boolean more = on && !("dev".equals(key) ? y.s.dev : "background".equals(key) && y.s.background);
            switch (WatchRules.change(key, more, WebPolicy.weaker(y.old, value, "strict", "", "routine") && !y.old.equals(value))) {
                case REFUSED: y.error = c.getString(R.string.watch_refused); break;
                case CONFIRM:
                    y.ask = "approvals".equals(key) ? c.getString(R.string.chat_approvals) + " \u00b7 " + Ui.approvalsName(c, value)
                            : c.getString("dev".equals(key) ? R.string.chat_linux_tools_title : R.string.chat_background);
                    break;
                default:
            }
            return y;
        });
        if (x == null) return error(c.getString(R.string.watch_no_answer));
        if (x.error != null) return error(x.error);
        Callable<JSONObject> change = () -> answer(k, () -> {
            Sessions.Session s = find(c, chat, false);
            if (s != x.s) return gone(c);
            if ("archived".equals(key) && on && s.running) return error(c.getString(R.string.watch_stop_first));
            if (!"approvals".equals(key)) {
                JSONObject a = done(c, change(c, s, key, value, on));
                if ("agent".equals(key) && !a.has("error") && !value.equals(s.backend) && value.equals(s.nextAgent))
                    a.put("note", c.getString(R.string.hub_agent_later, Account.nameOf(value)));
                return a;
            }
            ChatHub hub = ChatHub.get(c);
            if (!hub.approvalsEditable(s) || !s.approvals.equals(x.old)) return done(c, false); // (changed on the phone meanwhile)
            hub.setApprovals(s, value);
            return ok();
        });
        try {
            return x.ask == null ? change.call() : confirm(k, id, "", x.ask + "\n" + x.s.label(), change);
        } catch (JSONException e) {
            throw e;
        } catch (Exception e) {
            return error(c.getString(R.string.watch_no_answer));
        }
    }

    private static JSONObject done(Context c, boolean done) throws JSONException {
        return done ? ok() : error(c.getString(R.string.web_unchanged));
    }

    /** With the checks a paired browser's changes go through. Main thread. */
    private static boolean change(Context c, Sessions.Session s, String key, String value, boolean on) throws Exception {
        JSONObject in = new JSONObject().put("chat", s.id);
        switch (key) {
            case "agent":
                if ("auto".equals(value)) in.put("auto", true);
                else {
                    // (at work it goes on as it is, Auto too, and changes when that is done: ChatHub.switchLater)
                    boolean now = value.equals(s.backend) || !Team.working(ChatHub.get(c), s);
                    if (s.auto && now && !WebDevices.change(c, new JSONObject().put("chat", s.id).put("auto", false)).isEmpty()) return false;
                    in.put("agent", value);
                }
                break;
            case "model":
            case "effort": in.put(key, value); break;
            default: in.put(key, on);
        }
        return WebDevices.change(c, in).isEmpty();
    }

    private static JSONObject delete(WatchLink.Conn k, String chat) throws JSONException {
        final Context c = k.app();
        return answer(k, () -> {
            Sessions.Session s = find(c, chat, false);
            if (s == null) return gone(c);
            ChatHub hub = ChatHub.get(c);
            if (Team.working(hub, s)) return error(c.getString(R.string.watch_stop_first));
            runs.forget(s.id);
            hub.delete(s, false, false); // (the chat alone: its folder and what the agent keeps stay)
            return ok();
        });
    }

    // ------------------------------------------------------------ usage, routines, rules

    private static List<FreeUsage.Gauge> gauges(Context c, String agent) {
        List<FreeUsage.Gauge> l = Usage.gauges(c, agent);
        return l.isEmpty() ? FreeUsage.gauges(c, agent) : l;
    }

    private static JSONObject usage(final WatchLink.Conn k, final int id, boolean fresh) throws JSONException {
        final Context c = k.app();
        if (!fresh) return answer(k, () -> usage(c));
        main.post(() -> FreeUsage.refresh(c, false, () -> {
            if (!k.looks()) return; // (nobody waits for it any more)
            try {
                say(k, id, usage(c));
            } catch (JSONException ignored) {
            }
        }));
        return null;
    }

    private static JSONObject usage(Context c) throws JSONException {
        JSONArray all = new JSONArray();
        for (Account x : Account.ALL) {
            if (!SetupState.signedIn(c, x.agent)) continue;
            JSONArray bars = new JSONArray();
            FreeUsage.Gauge most = null;
            for (FreeUsage.Gauge g : gauges(c, x.agent)) {
                if (most == null || g.used > most.used) most = g;
                bars.put(bar(c, g));
            }
            if (most != null) all.put(bar(c, most).put("id", x.agent).put("name", x.name())
                    .put("color", hex(Ui.agentColor(x.agent, true))).put("bars", bars));
        }
        return new JSONObject().put("usage", all);
    }

    private static JSONObject bar(Context c, FreeUsage.Gauge g) throws JSONException {
        return new JSONObject().put("percent", g.used).put("text", g.text).put("until", g.reset > 0 ? FreeUsage.when(c, g.reset) : "");
    }

    /** A routine's id: a chat's schedule, or one of the full Buddy's saved steps. */
    private static final String CHAT = "chat:", STEPS = "steps:";

    private static JSONArray saved(Context c) {
        FullFeatures full = Edition.full();
        try {
            return full == null ? new JSONArray() : full.webRoutines(c);
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    private static JSONObject routines(WatchLink.Conn k) throws JSONException {
        final Context c = k.app();
        return answer(k, () -> {
            JSONArray out = new JSONArray();
            long now = System.currentTimeMillis();
            for (Sessions.Session s : new ArrayList<>(ChatHub.get(c).sessions.all)) {
                Schedules.Plan p = s.schedule;
                if (p == null || find(c, s.id, false) == null) continue;
                String when = p.paused ? "" : p.timed ? Schedules.when(c, p.next(now)) : Events.summary(c, p);
                out.put(new JSONObject().put("id", CHAT + s.id).put("name", s.label()).put("when", when).put("about", p.summary(c))
                        .put("chat", s.id).put("on", !p.paused).put("canSwitch", true).put("running", s.running)
                        .put("last", WatchRules.clip(Ui.linkText(s.lastReply).toString().trim(), 300)));
            }
            JSONArray steps = saved(c);
            for (int i = 0; i < steps.length(); i++) {
                JSONObject r = steps.getJSONObject(i);
                if (r.getJSONArray("blanks").length() > 0) continue; // (it asks for words first: on the phone)
                out.put(new JSONObject().put("id", STEPS + r.getString("name")).put("name", r.getString("name")).put("when", "")
                        .put("about", WatchRules.clip(r.optString("about"), 300)).put("chat", JSONObject.NULL).put("on", true)
                        .put("canSwitch", false).put("running", r.optBoolean("running")).put("last", ""));
            }
            return new JSONObject().put("routines", out);
        });
    }

    private static JSONObject routine(final WatchLink.Conn k, int id, final String routine, final String what) throws JSONException {
        final Context c = k.app();
        WatchRules.Need need = WatchRules.routine(what);
        if (need == WatchRules.Need.REFUSED) return error(c.getString(R.string.watch_refused));
        if (routine.startsWith(STEPS)) return "run".equals(what) ? steps(k, routine.substring(STEPS.length())) : error(c.getString(R.string.watch_refused));
        if (!routine.startsWith(CHAT)) return error(c.getString(R.string.watch_routine_gone));
        final String chat = routine.substring(CHAT.length());
        if (need == WatchRules.Need.FREE) return answer(k, () -> {
            Sessions.Session s = find(c, chat, false);
            if (s == null || s.schedule == null) return error(c.getString(R.string.watch_routine_gone));
            if ("off".equals(what)) {
                Schedules.setPaused(c, s, true);
                return ok();
            }
            if (s.running) return error(c.getString(R.string.watch_routine_runs));
            Schedules.runNow(c, s);
            if (s.running || s.autoWaitAt != 0) return ok();
            // (it waits for its turn, or it was skipped, which a notice on the phone explains)
            return Schedules.waits(s.id) ? ok().put("note", c.getString(R.string.schedules_started)) : error(c.getString(R.string.watch_routine_not));
        });
        final Object[] old = new Object[2];
        String ask = onMain(k, () -> {
            Sessions.Session s = find(c, chat, false);
            if (s == null || s.schedule == null) return "";
            old[0] = s;
            old[1] = s.schedule.toJson().toString();
            return s.schedule.paused ? WebPlaces.prompt(c, s, s.schedule) : null;
        });
        if (old[0] == null) return error(c.getString(ask == null ? R.string.watch_no_answer : R.string.watch_routine_gone));
        if (ask == null) return ok(); // (it is on)
        return confirm(k, id, "", ask, () -> answer(k, () -> {
            Sessions.Session s = find(c, chat, false);
            // only what the user has just read on the phone
            if (s != old[0] || s.schedule == null || !s.schedule.toJson().toString().equals(old[1])) return done(c, false);
            Schedules.setPaused(c, s, false);
            return ok();
        }));
    }

    /** Saved steps work on the phone's screen, with their own cards: nobody can see that through a lock. */
    private static JSONObject steps(WatchLink.Conn k, String name) throws JSONException {
        final Context c = k.app();
        return answer(k, () -> {
            if (phoneLocked(c)) return error(c.getString(R.string.watch_unlock_first));
            JSONArray all = saved(c);
            boolean there = false;
            for (int i = 0; i < all.length(); i++) there |= name.equals(all.getJSONObject(i).getString("name"))
                    && all.getJSONObject(i).getJSONArray("blanks").length() == 0;
            FullFeatures full = Edition.full();
            if (full == null || !there) return error(c.getString(R.string.watch_routine_gone));
            // (why it can't start is told in English, for a page: here it is that something else works, or no screen is there)
            return full.webRoutine(c, new JSONObject().put("name", name)) == null ? ok() : error(c.getString(R.string.watch_routine_not));
        });
    }

    private static String nameOf(Context c, Rules.Rule r) {
        String filters = r.filters(c);
        return filters == null ? r.app : r.app + " \u00b7 " + filters;
    }

    private static JSONObject rules(WatchLink.Conn k) throws JSONException {
        final Context c = k.app();
        return answer(k, () -> {
            JSONArray out = new JSONArray();
            for (Rules.Rule r : Rules.all(c)) out.put(new JSONObject().put("id", r.id).put("name", WatchRules.clip(nameOf(c, r), 120))
                    .put("text", WatchRules.clip(r.instruction, 300)).put("on", r.on));
            return new JSONObject().put("rules", out);
        });
    }

    private static JSONObject rule(final WatchLink.Conn k, int id, final String rule, final boolean on) throws JSONException {
        final Context c = k.app();
        final String[] old = new String[1];
        String ask = onMain(k, () -> {
            Rules.Rule r = Rules.find(c, rule);
            if (r == null) return null;
            old[0] = r.json().toString();
            if (r.on == on || WatchRules.rule(on) == WatchRules.Need.FREE) return "";
            return c.getString(R.string.rules_title) + " \u00b7 " + nameOf(c, r) + "\n"
                    + (r.countdown() ? c.getString(R.string.rules_tag_countdown, Rules.Rule.duration(c, r.seconds))
                    : c.getString(r.now() ? R.string.rules_tag_now : R.string.rules_tag_ask)) + "\n\n" + r.instruction;
        });
        if (old[0] == null) return error(c.getString(R.string.watch_rule_gone));
        if (ask == null) return error(c.getString(R.string.watch_no_answer));
        Callable<JSONObject> change = () -> answer(k, () -> {
            Rules.Rule r = Rules.find(c, rule);
            if (r == null || !r.json().toString().equals(old[0])) return done(c, false); // (another rule than the one asked about)
            r.on = on;
            Rules.put(c, r);
            Triggers.get(c).rulesChanged();
            return ok();
        });
        try {
            return ask.isEmpty() ? change.call() : confirm(k, id, "", ask, change);
        } catch (JSONException e) {
            throw e;
        } catch (Exception e) {
            return error(c.getString(R.string.watch_no_answer));
        }
    }

    // ------------------------------------------------------------ a picture of the screen, to look at

    /** One at a time: the watch asks for the next when it has shown this one. */
    private static JSONObject shot(final WatchLink.Conn k, final int id, final String chat) throws JSONException {
        final Context c = k.app();
        WatchLink.Watch w = k.watch();
        if (Edition.full() == null || w == null || !w.screen) return error(c.getString(R.string.watch_screen_off));
        if (!k.looks() || !k.looking.compareAndSet(false, true)) return error(c.getString(R.string.watch_no_answer)).put("again", true);
        new Thread(() -> {
            byte[] jpeg = null;
            // (what isn't to be seen now, another app's screen or a card's, may be over in a moment)
            String why = c.getString(R.string.watch_no_picture);
            boolean again = true;
            try {
                String which = onMain(k, () -> {
                    Sessions.Session s = find(c, chat, true);
                    return s == null ? "" : Hidden.displayOf(s.id) != android.view.Display.DEFAULT_DISPLAY ? s.id
                            : Hidden.on(c, s.id) ? NOT_YET : "phone";
                });
                if (which == null) why = c.getString(R.string.watch_no_answer);
                else if (which.isEmpty()) {
                    why = c.getString(R.string.notice_reply_gone);
                    again = false;
                } else if (BuddyCore.get().localScreen() == null) { // (only a switch on the phone changes that: which one)
                    String off = WebPlaces.hiddenWhy(c, which, true);
                    if (off != null) why = off;
                    again = false;
                } else if (!which.equals(NOT_YET) && WebPlaces.hiddenWhy(c, which, true) == null) {
                    int width = Math.max(200, Math.min(640, k.width));
                    jpeg = small("phone".equals(which) ? WebPlaces.phone(c, width, true) : Hidden.frame(c, which, width, 72));
                    // (another app may have come to the front while the picture was made, or the switch gone off)
                    WatchLink.Watch now = k.watch();
                    if (now == null || !now.screen) {
                        jpeg = null;
                        why = c.getString(R.string.watch_screen_off);
                        again = false;
                    } else if (!k.looks() || WebPlaces.hiddenWhy(c, which, true) != null) jpeg = null;
                }
            } catch (RuntimeException | OutOfMemoryError e) {
                jpeg = null;
            }
            k.looking.set(false);
            try {
                if (jpeg != null) k.picture(jpeg);
                else say(k, id, error(why).put("again", again));
            } catch (JSONException ignored) {
            }
        }, "watch-shot").start();
        return null;
    }

    /** The chat works in the background, and its hidden screen isn't there yet: the phone's own one isn't its business. */
    private static final String NOT_YET = "-";

    /** Small enough for one frame, or null. */
    private static byte[] small(byte[] jpeg) {
        if (jpeg == null || jpeg.length <= WatchWire.PICTURE_MAX) return jpeg;
        Bitmap b = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
        if (b == null) return null;
        try {
            for (int quality = 55; quality >= 25; quality -= 15) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                b.compress(Bitmap.CompressFormat.JPEG, quality, out);
                if (out.size() <= WatchWire.PICTURE_MAX) return out.toByteArray();
            }
            return null;
        } finally {
            b.recycle();
        }
    }

    // ------------------------------------------------------------ runs that end

    private static final WatchRules.Runs runs = new WatchRules.Runs();
    private static PowerManager.WakeLock wake;
    private static long wokenAt;
    /** No task from a watch goes on: the phone may sleep in a moment. */
    private static boolean ending;

    /** Hears of every change in the chats, on the main thread. */
    static final ChatHub.Listener CHATS = new ChatHub.Listener() {
        @Override
        public void onChatsChanged() {
            look();
        }

        @Override
        public void onMessage(Sessions.Session ses, Sessions.Msg msg) {
            WatchLink.changed();
        }
    };

    private static void look() {
        WatchLink.changed();
        final Context c = BuddyCore.get();
        if (WatchLink.none(c)) { // (the last one was removed: what it started is the phone's now)
            for (String id : runs.started()) runs.forget(id);
            WatchLink.keep(c, runs.started());
            awake(c, false);
            return;
        }
        ChatHub hub = ChatHub.get(c);
        boolean ours = false;
        for (Sessions.Session s : new ArrayList<>(hub.sessions.all)) {
            boolean held = runs.held(s.id);
            if (!s.running && !held && !runs.works(s.id)) continue;
            // (also while its team works and its leader doesn't. A wait for a free agent may take hours: an alarm ends it)
            ours |= runs.startedOnWatch(s.id) && (s.running || held && Team.moreToCome(hub, s));
            final int run = s.runId;
            if (runs.ended(s.id, s.running, run)) main.postDelayed(() -> ended(c, s.id, run, false), SETTLE_MS);
            else if (held && !s.running && !goesOn(hub, s)) { // (its last member failed, or the wait ended without an agent)
                runs.letGo(s.id);
                main.postDelayed(() -> ended(c, s.id, run, true), SETTLE_MS);
            }
        }
        for (String id : runs.working()) if (hub.sessions.find(id) == null) {
            runs.ended(id, false, 0);
            runs.forget(id);
        }
        WatchLink.keep(c, runs.started());
        awake(c, ours);
    }

    /** Buddy starts: what Android cut off with it is told now, for the tasks that came from a watch. Main thread. */
    static void cutOff(Context c, Set<String> started) {
        ChatHub hub = ChatHub.get(c);
        for (String id : started) {
            Sessions.Session s = hub.sessions.find(id);
            if (s == null || s.running || !s.parent.isEmpty()) continue;
            if (s.autoWaitAt != 0) { // (its wait for a free agent goes on, by an alarm)
                runs.fromWatch(id);
                runs.hold(id);
                continue;
            }
            boolean itself = s.interrupted, team = false;
            for (Sessions.Session h : Team.all(hub, id)) team |= h.interrupted;
            if (!itself && !team) continue;
            // (its leader rested while its team worked: only the members' chats say it so far)
            if (!itself) hub.sessions.add(s, Kind.STEP, c.getString(R.string.hub_interrupted), null);
            if (!ReplyNotices.may(c, s)) continue;
            s.answerNotice = s.interrupted = true;
            RunNotices.notifyEnded(c, s);
            s.answerNotice = false;
            s.interrupted = itself;
        }
        WatchLink.keep(c, runs.started());
    }

    /** Its run is over, but not its task: it waits for the next free agent, or its team has more to say. */
    private static boolean goesOn(ChatHub hub, Sessions.Session s) {
        return s.autoWaitAt != 0 || s.parent.isEmpty() && Team.moreToCome(hub, s);
    }

    /** That run is over, a moment later: is the task, too? later: it was held back until now, as another run was expected. */
    private static void ended(final Context c, final String chat, final int run, boolean later) {
        ChatHub hub = ChatHub.get(c);
        final Sessions.Session s = hub.sessions.find(chat);
        if (s == null) {
            runs.forget(chat);
            return;
        }
        if (s.running || s.runId != run) return; // (it goes on already, with a waiting message or the next free agent)
        if (goesOn(hub, s)) {
            runs.hold(chat);
            look(); // (the phone stays awake for a team that works)
            return;
        }
        boolean front = false;
        if (find(c, chat, true) != null) for (WatchLink.Conn k : WatchLink.all()) {
            if (!k.looks()) continue;
            front = true;
            if (later && chat.equals(k.chat)) runs.seen(chat, run); // (it said so when that run ended, and doesn't say it twice)
            try {
                k.say(new JSONObject().put("push", "ended").put("chat", chat).put("run", run)
                        .put("outcome", s.outcome == null ? JSONObject.NULL : s.outcome));
            } catch (JSONException ignored) {
            }
        }
        if (!runs.startedOnWatch(chat)) return;
        if (!s.parent.isEmpty() || "stopped".equals(s.outcome)) { // (a member's end is its team's business, and a Stop the user's own)
            runs.forget(chat);
            return;
        }
        if (front) main.postDelayed(() -> notice(c, chat, run), SEEN_MS);
        else notice(c, chat, run);
    }

    /** Nobody saw it on the watch: the phone's notice tells how it went, which reaches the wrist by itself. */
    private static void notice(Context c, String chat, int run) {
        ChatHub hub = ChatHub.get(c);
        Sessions.Session s = hub.sessions.find(chat);
        if (s == null || s.running || s.runId != run) return; // (the chat works again: told when that is over)
        boolean tell = runs.notice(chat, run);
        WatchLink.keep(c, runs.started());
        if (!tell || hub.viewing(s) || !ReplyNotices.may(c, s)) return;
        s.answerNotice = true; // (it alerts, as the answer to a reply from a notice does)
        RunNotices.notifyEnded(c, s);
        s.answerNotice = false;
    }

    /** A notice that alerts has told how this chat's run ended (RunNotices). Main thread. */
    static void told(String chat) {
        runs.forget(chat);
    }

    /**
     * A question of this chat, whose task came from a watch that isn't in front now: its notice brings it to the wrist, also
     * while the phone lies there unlocked. Main thread.
     */
    static boolean asksWrist(String chat) {
        if (chat == null || !runs.startedOnWatch(chat)) return false;
        for (WatchLink.Conn k : WatchLink.all()) if (k.looks()) return false;
        return true;
    }

    /** The user stopped what this chat still waited for on the phone: there is nothing more to tell. Main thread. */
    static void stopped(String chat) {
        runs.forget(chat);
    }

    /** on: a task from a watch goes on, and the phone in the pocket mustn't fall asleep over it. */
    private static void awake(Context c, boolean on) {
        long now = SystemClock.elapsedRealtime();
        if (!on) {
            // (a little longer: how it ended is told in a moment, see ended)
            if (!ending && wake != null && wake.isHeld()) wake.acquire(SEEN_MS + 5000);
            ending = true;
            return;
        }
        if (!ending && wake != null && wake.isHeld() && now - wokenAt < 60_000) return;
        ending = false;
        if (wake == null) {
            wake = c.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "buddy:watch-run");
            wake.setReferenceCounted(false);
        }
        wokenAt = now;
        wake.acquire(RUN_AWAKE_MS);
    }
}
