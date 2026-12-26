package app.buddy.assistant;

import android.content.Context;
import android.content.Intent;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.text.NumberFormat;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The screens that are lists of things to choose or switch: a new chat and what it starts with, a chat's options, its team,
 * the controls, routines, rules, usage and the watch's own settings. Each is started as a screen of its own, so a swipe goes
 * back one step. What a screen lists is asked for when it opens; what this phone's Buddy doesn't have is left out.
 */
public class WearList extends WearScreen {
    static final int CONTROLS = 1, QUICK = 2, FRESH = 3, AGENTS = 4, MODELS = 5, EFFORTS = 6, OPTIONS = 7, APPROVALS = 8, TEAM = 9,
            ROUTINES = 10, ROUTINE = 11, RULES = 12, USAGE = 13, SETTINGS = 14;
    private static final String PAGE = "page", CHAT = "chat", ITEM = "item", AUTO = "auto";

    /** What the next new chat starts with, as chosen so far; empty for what the phone takes by itself. */
    private static JSONObject fresh = new JSONObject();

    private int kind;
    /** The chat it's about, or null for a new one. */
    private String chat;
    /** What the phone answered to this screen's question; null until then. */
    private JSONObject data;
    private String error = "";
    private boolean asked, speaks, sure;
    /** The phone is getting new numbers for this screen. */
    private boolean renewing;
    /** What the team's screen was made of. */
    private String drawn = "";
    /** The row whose change the phone hasn't answered yet. */
    private WearRow changing;

    static void open(Context c, int page) {
        open(c, page, null);
    }

    static void open(Context c, int page, String chat) {
        if (page == FRESH) fresh = new JSONObject();
        c.startActivity(new Intent(c, WearList.class).putExtra(PAGE, page).putExtra(CHAT, chat));
    }

    @Override
    protected void onStart() {
        kind = getIntent().getIntExtra(PAGE, CONTROLS);
        chat = getIntent().getStringExtra(CHAT);
        super.onStart();
    }

    @Override
    void front() {
        if (kind == TEAM && chat != null && !link.opened(this)) link.open(this, chat);
        // (what was chosen on the screen after this one shows in it)
        asked = false;
        if (made() && data != null) remake();
        ask();
    }

    @Override
    protected void onStop() {
        super.onStop();
        link.close(this);
    }

    @Override
    boolean alone() {
        return kind == SETTINGS;
    }

    /** The question whose answer this screen shows, or null when it needs none. */
    private JSONObject question() {
        switch (kind) {
            case FRESH:
            case AGENTS:
            case MODELS:
            case EFFORTS:
            case OPTIONS:
            case APPROVALS: {
                JSONObject o = WearLink.json("choices", "chat", chat);
                // (the models are the chosen agent's, and how hard it can think is the chosen model's)
                for (String k : new String[]{"agent", "model"}) if (chat == null && fresh.has(k)) put(o, k, fresh.optString(k));
                return o;
            }
            case ROUTINES:
            case ROUTINE: return WearLink.json("routines");
            case RULES: return WearLink.json("rules");
            case USAGE: return WearLink.json("usage");
            default: return null;
        }
    }

    private void ask() {
        if (asked || link.at != WearLink.At.ON) return;
        JSONObject q = question();
        if (q == null) return;
        asked = true;
        link.ask(q, (answer, why) -> {
            if (isFinishing()) return;
            if (answer == null) asked = false; // (lost: asked again when the connection is back)
            if (why == null) data = answer;
            error = why != null && answer != null ? why : "";
            if (why == null && kind == USAGE) renew();
            remake();
        });
    }

    /** The numbers that the phone had can be seen at once; to get new ones takes it a while. */
    private void renew() {
        if (renewing) return;
        renewing = true;
        link.ask(WearLink.json("usage", "fresh", true), (answer, why) -> {
            renewing = false;
            if (isFinishing()) return;
            boolean none = array(data, "usage").length() == 0;
            boolean other = why == null && !array(answer, "usage").toString().equals(array(data, "usage").toString());
            if (other) data = answer;
            if (other || none) remake();
        });
    }

    @Override
    void state() {
        if (bare && made() && link.state != null) remake(); // (what this phone can do was missing)
    }

    @Override
    void link() {
        super.link();
        if (link.at == WearLink.At.ON) ask();
        if (kind == SETTINGS && made()) remake();
    }

    @Override
    void chat() {
        if (kind == TEAM && made() && !drawn.equals(members(link.open))) remake();
    }

    /** All that the team's screen shows of this chat: the phone sends it again with every word of an agent. */
    private String members(WearState.Open o) {
        if (o == null || !o.id.equals(chat)) return "";
        if (o.team == null) return "-";
        StringBuilder s = new StringBuilder(o.title + "\n" + o.run + o.running);
        for (WearState.Member m : o.team) {
            s.append('\n').append(m.chat).append(' ').append(m.name).append(' ').append(m.agent).append(' ').append(m.state).append(' ')
                    .append(m.color).append(m.running);
        }
        return s.toString();
    }

    @Override
    void make() {
        if (question() != null && data == null) {
            waiting();
            return;
        }
        switch (kind) {
            case CONTROLS: controls(); break;
            case QUICK: quick(); break;
            case FRESH: fresh(); break;
            case AGENTS: agents(); break;
            case MODELS: names("models", "model", R.string.wear_model); break;
            case EFFORTS: names("efforts", "effort", R.string.wear_effort); break;
            case OPTIONS: options(); break;
            case APPROVALS: approvals(); break;
            case TEAM: team(); break;
            case ROUTINES: routines(); break;
            case ROUTINE: routine(); break;
            case RULES: rules(); break;
            case USAGE:
                if (renewing && array(data, "usage").length() == 0) waiting();
                else usage();
                break;
            default: settings();
        }
    }

    private void waiting() {
        if (!error.isEmpty()) {
            WearTrouble.page(this, page, R.drawable.wear_face_sad, error, null,
                    WearUi.round(this, R.drawable.wear_again, 50, WearUi.DARK, 100, WearUi.ORANGE, R.string.wear_try_again, () -> {
                        error = "";
                        asked = false;
                        ask();
                        remake();
                    }));
            return;
        }
        rim(page).arc(WearUi.ORANGE, -60, 120).turning(true);
        LinearLayout l = middle(page, 110, 60, 14);
        l.addView(WearUi.face(this, R.drawable.wear_face_work, 128));
    }

    // ------------------------------------------------------------ small things

    private static void put(JSONObject o, String key, Object value) {
        try {
            o.put(key, value);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
    }

    private static JSONArray array(JSONObject o, String key) {
        JSONArray a = o.optJSONArray(key);
        return a == null ? new JSONArray() : a;
    }

    /** The name of what is chosen now, out of a list of {id, name}. */
    private static String named(JSONArray a, String id) {
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null && id.equals(WearState.text(x, "id"))) return WearState.text(x, "name");
        }
        return "";
    }

    /** Changes something of this chat, or of the new one. */
    private void set(WearRow row, String key, Object value, Runnable ok) {
        if (chat == null) {
            put(fresh, key, value);
            if (ok != null) ok.run();
            else remake();
            return;
        }
        change(row, WearLink.json("set", "chat", chat, "key", key, "value", value), 0, ok);
    }

    /** done: the words for it once it went, or 0. The phone may have others, where it went another way than that. */
    private void change(WearRow row, JSONObject o, int done, Runnable ok) {
        row.setEnabled(false);
        changing = row;
        link.ask(o, (answer, why) -> {
            if (changing == row) changing = null;
            if (isFinishing()) return;
            if (why != null) {
                toast(why);
            } else {
                WearBuzz.tick(this);
                String note = WearState.text(answer, "note");
                if (!note.isEmpty()) toast(note);
                else if (done != 0) toast(getText(done));
                if (ok != null) {
                    ok.run();
                    return;
                }
            }
            // as it is now on the phone
            asked = false;
            ask();
        });
    }

    /** What was tapped needs a yes on the phone: the row says so, and the display stays on for the walk to it. */
    @Override
    void asking() {
        if (changing == null) return;
        changing.sub(getText(R.string.wear_confirm), WearUi.ORANGE);
        stayOn(60_000);
    }

    private WearRow row(LinearLayout l, CharSequence title) {
        WearRow r = new WearRow(this, title);
        l.addView(r);
        return r;
    }

    // ------------------------------------------------------------ the controls

    private void controls() {
        float s = WearUi.low(1, 0.9f);
        LinearLayout all = list(WearUi.low(46, 30), 60, 0, 10 * s);
        WearState now = link.state;
        LinearLayout a = WearUi.across(this, 10 * s), b = WearUi.across(this, 10 * s), d = WearUi.across(this, 10 * s);
        boolean team = false;
        if (now != null) for (WearState.Chat x : now.chats) team |= x.team;
        if (now != null && now.screen) a.addView(cell(R.string.wear_screen, R.drawable.ms_smartphone, s, this::watch));
        if (team) a.addView(cell(R.string.wear_team, R.drawable.ms_forum, s, this::toTeam));
        if (now != null && now.routines) b.addView(cell(R.string.wear_routines, R.drawable.ms_schedule, s, () -> open(this, ROUTINES)));
        b.addView(cell(R.string.wear_stop_all, 0, s, this::stopAll));
        if (now != null && now.rules) b.addView(cell(R.string.wear_rules, R.drawable.ms_notifications, s, () -> open(this, RULES)));
        d.addView(cell(R.string.wear_usage, R.drawable.ms_speed, s, () -> open(this, USAGE)));
        d.addView(cell(R.string.wear_settings, R.drawable.ms_tune, s, () -> open(this, SETTINGS)));
        if (a.getChildCount() == 0) all.setPadding(0, WearUi.px(100), 0, WearUi.px(60));
        for (LinearLayout row : new LinearLayout[]{a, b, d}) {
            if (row.getChildCount() == 0) continue;
            for (int i = 0; i < row.getChildCount(); i++) { // (two have more room for their names than three)
                row.getChildAt(i).getLayoutParams().width = WearUi.px((row.getChildCount() > 2 ? 132 : 150) * s);
            }
            all.addView(row);
        }
    }

    /** A round button with its name under it, which are one thing to tap; without an icon it's the big Stop. */
    private View cell(int name, int icon, float s, Runnable tap) {
        LinearLayout l = WearUi.column(this, 6 * s);
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        l.addView(icon == 0 ? WearUi.disc(this, R.drawable.ic_stop, 60 * s, WearUi.DARK, 96 * s, WearUi.RED)
                : WearUi.disc(this, icon, 40 * s, WearUi.TEXT, 80 * s, WearUi.BUTTON));
        TextView t = WearUi.clip(WearUi.text(this, getText(name), 23 * s, WearUi.TEXT, 500), 2);
        t.setGravity(Gravity.CENTER);
        t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        l.addView(t, WearUi.wide());
        WearUi.tap(l, tap);
        l.setContentDescription(getText(name));
        l.setMinimumHeight(WearUi.touch(this));
        l.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT)); // (controls() says how wide)
        return l;
    }

    /** The first chat that works, or the newest one. */
    private void watch() {
        String to = null;
        for (WearState.Chat x : link.state.chats) if (x.running && to == null) to = x.id;
        if (to == null) toast(getText(R.string.wear_nothing_works));
        else WearShot.open(this, to);
    }

    private void toTeam() {
        for (WearState.Chat x : link.state.chats) {
            if (!x.team) continue;
            open(this, TEAM, x.id);
            return;
        }
        toast(getText(R.string.wear_no_team));
    }

    private void stopAll() {
        link.ask(WearLink.json("stopAll"), (answer, why) -> {
            if (why == null) WearBuzz.tick(this);
            toast(why == null ? getText(R.string.wear_stopped) : why);
        });
    }

    // ------------------------------------------------------------ words

    /** Short answers for the newest chat, whose name is at the top, so that nobody wonders where they go. */
    private void quick() {
        WearState.Chat x = link.state == null ? null : newest();
        LinearLayout l = list(30, 90, 42, 10);
        if (x != null) {
            head(l, x.title);
            for (int words : new int[]{R.string.wear_yes, R.string.wear_no, R.string.wear_go_on, R.string.wear_explain}) {
                row(l, getText(words)).to(() -> {
                    if (isFinishing() || card(x.id)) return;
                    startActivity(WearTalk.say(this, x.id, null).putExtra(WearTalk.TEXT, getString(words)));
                    finish();
                });
            }
            row(l, getText(R.string.wear_type)).icon(R.drawable.wear_keyboard, WearUi.TEXT).to(() -> type(x.id));
        } else {
            head(l, getText(R.string.wear_type));
        }
        row(l, getText(R.string.wear_new_chat)).icon(R.drawable.ms_add, WearUi.DARK).fill(WearUi.ORANGE, WearUi.DARK).to(() -> type(null));
    }

    /**
     * The chat that asks something, or the one something was last heard from: pinned ones may stand before it in the list.
     * Not one that waits for something the watch isn't told, as a Yes sent to it wouldn't answer that.
     */
    private WearState.Chat newest() {
        WearState.Card card = link.state.card;
        WearState.Chat asks = card == null ? null : link.state.chat(card.chat), first = null;
        if (asks != null) return asks;
        for (WearState.Chat x : link.state.chats) {
            if (x.waiting) continue;
            if (x.unread) return x;
            if (first == null) first = x;
        }
        return first;
    }

    /** Opens the question that waits in this chat: only what is tapped there answers it. False: none does. */
    private boolean card(String of) {
        WearState.Card card = link.state == null ? null : link.state.card;
        if (card == null || !card.chat.equals(of)) return false;
        startActivity(new Intent(this, WearCard.class));
        finish();
        return true;
    }

    private void type(String to) {
        if (isFinishing() || card(to)) return;
        WearType.open(this, WearTalk.say(this, to, null));
        finish();
    }

    // ------------------------------------------------------------ a new chat, and a chat's options

    private String now(String key) {
        return chat == null && fresh.has(key) ? fresh.optString(key) : WearState.text(data, key);
    }

    private boolean isOn(String key) {
        return chat == null && fresh.has(key) ? fresh.optBoolean(key) : data.optBoolean(key);
    }

    /** Agent, model and how hard it thinks: the same for a new chat and for one that is there. */
    private void who(LinearLayout l) {
        String agent = now("agent");
        JSONArray agents = array(data, "agents");
        for (int i = 0; i < agents.length(); i++) {
            JSONObject a = agents.optJSONObject(i);
            if (a == null || !agent.equals(WearState.text(a, "id"))) continue;
            sign(row(l, WearState.text(a, "name")).sub(getText(R.string.wear_agent)), agent).more().to(() -> open(this, AGENTS, chat));
        }
        if (AUTO.equals(agent)) return; // (it picks the model too)
        JSONArray models = array(data, "models"), efforts = array(data, "efforts");
        if (models.length() > 0) {
            String name = named(models, now("model"));
            // (an older chat's model may have left the list)
            if (name.isEmpty() && chat != null && !now("model").isEmpty()) name = WearState.text(data, "modelName");
            row(l, name.isEmpty() ? getText(R.string.wear_by_agent) : name).sub(getText(R.string.wear_model)).more().to(() -> open(this, MODELS, chat));
        }
        if (efforts.length() > 0) {
            String name = named(efforts, now("effort"));
            row(l, name.isEmpty() ? getText(R.string.wear_by_agent) : name).sub(getText(R.string.wear_effort)).more().to(() -> open(this, EFFORTS, chat));
        }
    }

    private static WearRow sign(WearRow r, String agent) {
        if (AUTO.equals(agent)) return r.icon(R.drawable.ms_auto_awesome, WearUi.ORANGE);
        return r.tile(WearUi.letters(agent), WearUi.agent(agent));
    }

    private void places(LinearLayout l) {
        if (link.state != null && link.state.background) {
            WearRow r = row(l, getText(R.string.wear_background)).sub(getText(R.string.wear_background_sub)).toggle(isOn("background"));
            r.to(() -> set(r, "background", !r.on(), null));
        }
        if (link.state != null && link.state.linux) {
            WearRow r = row(l, getText(R.string.wear_linux)).toggle(isOn("dev"));
            r.to(() -> set(r, "dev", !r.on(), null));
        }
    }

    private void fresh() {
        LinearLayout l = list(30, 140, 42, 10);
        head(l, getText(R.string.wear_new_chat));
        who(l);
        places(l);
        if (WearType.possible(this)) {
            row(l, getText(R.string.wear_type)).icon(R.drawable.wear_keyboard, WearUi.ORANGE).to(() -> {
                if (isFinishing()) return;
                WearType.open(this, WearTalk.say(this, null, chosen()).putExtra(WearTalk.AGENT, named(array(data, "agents"), now("agent"))));
                finish();
            });
        }
        if (WearMic.has(this)) {
            talkButton(R.string.wear_talk, () -> {
                if (isFinishing()) return;
                startActivity(WearTalk.say(this, null, chosen()).putExtra(WearTalk.AGENT, named(array(data, "agents"), now("agent"))));
                finish();
            });
        }
    }

    /** What the user chose, together with what the screen showed for the rest: that is what the chat should start with. */
    private JSONObject chosen() {
        JSONObject o = new JSONObject();
        boolean auto = AUTO.equals(now("agent")); // (which picks the model itself)
        for (String k : new String[]{"agent", "model", "effort"}) if (!now(k).isEmpty() && (!auto || k.equals("agent"))) put(o, k, now(k));
        put(o, "dev", isOn("dev"));
        put(o, "background", isOn("background"));
        return o;
    }

    private void agents() {
        LinearLayout l = list(30, 100, 42, 10);
        head(l, getText(R.string.wear_agent));
        String now = now("agent");
        JSONArray a = array(data, "agents");
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x == null) continue;
            String id = WearState.text(x, "id");
            WearRow r = sign(row(l, WearState.text(x, "name")).sub(WearState.text(x, "about")), id);
            if (id.equals(now)) r.tail(R.drawable.ms_check, WearUi.ORANGE);
            r.to(() -> {
                // (another agent has other models)
                if (chat == null) {
                    fresh.remove("model");
                    fresh.remove("effort");
                }
                set(r, "agent", id, this::finish);
            });
        }
    }

    private void names(String list, String key, int title) {
        LinearLayout l = list(30, 100, 42, 10);
        head(l, getText(title));
        String now = now(key);
        JSONArray a = array(data, list);
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x == null) continue;
            if (x.has("heading")) {
                l.addView(WearUi.line(this, WearState.text(x, "heading"), 24, WearUi.MUTED, 600));
                continue;
            }
            String id = WearState.text(x, "id");
            WearRow r = row(l, WearState.text(x, "name")).twoLines();
            if (id.equals(now)) r.tail(R.drawable.ms_check, WearUi.ORANGE);
            r.to(() -> {
                // (another model may not think as hard as was chosen)
                if (chat == null && key.equals("model")) fresh.remove("effort");
                set(r, key, id, this::finish);
            });
        }
    }

    private static int approvals(String now) {
        return "routine".equals(now) ? R.string.wear_routine_ok : "strict".equals(now) ? R.string.wear_strict : R.string.wear_ask;
    }

    private void options() {
        WearState.Chat x = link.state == null ? null : link.state.chat(chat);
        LinearLayout l = list(30, 100, 42, 10);
        head(l, x == null ? getText(R.string.wear_more) : x.title);
        who(l);
        if (data.has("approvals") && !data.isNull("approvals")) {
            row(l, getText(approvals(WearState.text(data, "approvals")))).sub(getText(R.string.wear_approvals)).more().to(() -> open(this, APPROVALS, chat));
        }
        boolean team = x != null && x.team || link.open != null && link.open.id.equals(chat) && link.open.team != null;
        if (team) {
            row(l, getText(R.string.wear_team)).icon(R.drawable.ms_forum, WearUi.TEXT).to(() -> open(this, TEAM, chat));
        } else if (link.state != null && link.state.team && WearMic.has(this)) {
            row(l, getText(R.string.wear_make_team)).icon(R.drawable.ms_person, WearUi.TEXT).to(() -> startActivity(
                    WearTalk.say(this, chat, null).putExtra(WearTalk.HEAD, R.string.wear_make_team)));
        }
        places(l);
        WearRow pin = row(l, getText(R.string.wear_pinned)).toggle(data.optBoolean("pinned"));
        pin.to(() -> set(pin, "pinned", !pin.on(), null));
        boolean old = data.optBoolean("archived"), works = x != null && x.running;
        if (old || !works) {
            WearRow archive = row(l, getText(old ? R.string.wear_unarchive : R.string.wear_archive)).icon(R.drawable.ms_archive, WearUi.TEXT);
            archive.to(() -> set(archive, "archived", !old, old ? null : this::toChats));
        }
        if (works) return; // (it can't be deleted then)
        WearRow delete = row(l, getText(sure ? R.string.wear_delete_sure : R.string.wear_delete)).icon(R.drawable.ms_delete, WearUi.RED).ink(WearUi.RED);
        delete.to(() -> {
            if (sure) {
                change(delete, WearLink.json("delete", "chat", chat), 0, this::toChats);
            } else {
                sure = true;
                delete.title(getText(R.string.wear_delete_sure));
            }
        });
    }

    /** The chat is gone from the list, and so are the screens that were about it. */
    private void toChats() {
        startActivity(new Intent(this, WearHome.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        startActivity(new Intent(this, WearChats.class));
    }

    private void approvals() {
        LinearLayout l = list(30, 90, 42, 12);
        head(l, getText(R.string.wear_approvals));
        String now = WearState.text(data, "approvals");
        String[] ids = {"", "routine", "strict"};
        int[] subs = {R.string.wear_ask_sub, R.string.wear_routine_sub, R.string.wear_strict_sub};
        for (int i = 0; i < ids.length; i++) {
            String id = ids[i];
            WearRow r = row(l, getText(approvals(id))).sub(getText(subs[i])).twoLines().picked(id.equals(now));
            if (!id.equals(now)) r.to(() -> set(r, "approvals", id, null));
        }
    }

    // ------------------------------------------------------------ a team

    private void team() {
        WearState.Open o = link.open;
        drawn = members(o);
        if (o == null || !o.id.equals(chat)) { // (another screen's chat may still come in)
            waiting();
            return;
        }
        if (o.team == null) {
            finish();
            return;
        }
        WearRim r = rim(page);
        LinearLayout l = list(30, 130, 54, 10);
        head(l, o.title);
        int running = 0;
        for (WearState.Member m : o.team) if (m.running) running++;
        float step = 360f / Math.max(1, running), from = -step / 2;
        for (WearState.Member m : o.team) {
            if (m.running) {
                r.arc(m.color, from + 5, step - 10);
                from += step;
            }
            WearRow row = row(l, m.name).sub(m.state, m.running ? WearUi.ORANGE : WearUi.MUTED).tile(WearUi.letters(m.agent), m.color);
            if (!m.chat.isEmpty()) row.to(() -> {
                if (m.chat.equals(chat)) WearChat.open(this, chat);
                else WearChat.member(this, m.chat);
            });
        }
        if (o.running || running > 0) {
            row(l, getText(R.string.wear_stop_team)).icon(R.drawable.ic_stop, WearUi.RED).ink(WearUi.RED).to(() ->
                    link.ask(WearLink.json("stop", "chat", chat, "run", o.run), (answer, why) -> {
                        if (why != null) toast(why);
                        else WearBuzz.tick(this);
                    }));
        }
        if (WearMic.has(this)) talkButton(R.string.wear_tell_team, () -> startActivity(WearTalk.say(this, chat, null).putExtra(WearTalk.BACK, true)));
    }

    // ------------------------------------------------------------ routines and rules

    private void routines() {
        LinearLayout l = list(30, 110, 42, 10);
        head(l, getText(R.string.wear_routines));
        JSONArray a = array(data, "routines");
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x == null) continue;
            boolean on = x.optBoolean("on"), runs = x.optBoolean("running");
            row(l, WearState.text(x, "name")).sub(runs ? getText(R.string.wear_working) : on ? WearState.text(x, "when") : getText(R.string.wear_off),
                            runs ? WearUi.ORANGE : WearUi.MUTED)
                    .icon(R.drawable.ms_schedule, on ? WearUi.ORANGE : WearUi.MUTED)
                    .to(() -> startActivity(new Intent(this, WearList.class).putExtra(PAGE, ROUTINE).putExtra(ITEM, WearState.text(x, "id"))));
        }
        if (WearMic.has(this)) {
            row(l, getText(R.string.wear_new_routine)).icon(R.drawable.ms_mic_fill, WearUi.DARK).fill(WearUi.ORANGE, WearUi.DARK)
                    .to(() -> startActivity(WearTalk.say(this, null, null).putExtra(WearTalk.HEAD, R.string.wear_new_routine)));
        } else if (a.length() == 0) {
            l.addView(WearUi.line(this, getText(R.string.wear_none), 27, WearUi.MUTED, 400));
        }
    }

    private void routine() {
        String id = getIntent().getStringExtra(ITEM);
        JSONObject x = null;
        JSONArray a = array(data, "routines");
        for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i) != null && WearState.text(a.optJSONObject(i), "id").equals(id)) x = a.optJSONObject(i);
        if (x == null) {
            finish();
            return;
        }
        LinearLayout l = list(30, 90, 42, 10);
        head(l, getText(R.string.wear_routines));
        l.addView(WearUi.line(this, WearState.text(x, "name"), 34, WearUi.TEXT, 700));
        String about = WearState.text(x, "about");
        TextView when = WearUi.clip(WearUi.line(this, about.isEmpty() ? WearState.text(x, "when") : about, 27, WearUi.TEXT2, 400), 4);
        when.setPadding(0, 0, 0, WearUi.px(8));
        l.addView(when);
        WearRow run = row(l, getText(R.string.wear_run_now)).icon(R.drawable.ms_auto_awesome, WearUi.DARK).fill(WearUi.ORANGE, WearUi.DARK);
        run.to(() -> change(run, WearLink.json("routine", "routine", id, "do", "run"), R.string.wear_started, this::finish));
        // (saved steps have no time of their own, so there is nothing to switch)
        WearRow on = !x.optBoolean("canSwitch", true) ? null : row(l, getText(R.string.wear_on)).toggle(x.optBoolean("on"));
        if (on != null) on.to(() -> change(on, WearLink.json("routine", "routine", id, "do", on.on() ? "off" : "on"), 0, null));
        String last = WearState.text(x, "chat");
        if (!last.isEmpty()) {
            row(l, getText(R.string.wear_last_result)).sub(WearState.text(x, "last")).more().to(() -> WearChat.open(this, last));
        }
    }

    private void rules() {
        LinearLayout l = list(30, 110, 42, 10);
        head(l, getText(R.string.wear_rules));
        JSONArray a = array(data, "rules");
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x == null) continue;
            WearRow r = row(l, WearState.text(x, "name")).sub(WearState.text(x, "text")).toggle(x.optBoolean("on"));
            r.to(() -> change(r, WearLink.json("rule", "rule", WearState.text(x, "id"), "on", !r.on()), 0, null));
        }
        if (a.length() == 0) l.addView(WearUi.line(this, getText(R.string.wear_none), 27, WearUi.MUTED, 400));
    }

    // ------------------------------------------------------------ usage

    /** Two agents have a ring each, round their numbers. More than two don't fit in there: it's a list then, with lines. */
    private void usage() {
        JSONArray a = array(data, "usage");
        boolean many = a.length() > 2;
        float[] radius = {206, 176};
        int rings = 0;
        for (int i = 0; i < a.length() && !many; i++) {
            JSONObject x = a.optJSONObject(i);
            if (x == null || !x.has("percent")) continue;
            rim(page).size(radius[rings++], 20).arc(WearUi.color(WearState.text(x, "color"), WearUi.ORANGE), 0,
                    360 * Math.min(100, Math.max(0, x.optInt("percent"))) / 100f);
        }
        LinearLayout l = many ? list(30, 90, 92, 6) : list(112, 100, 92, 6);
        if (many) head(l, getText(R.string.wear_usage));
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x == null) continue;
            int color = WearUi.color(WearState.text(x, "color"), WearUi.ORANGE), percent = x.optInt("percent");
            if (x.has("percent")) l.addView(WearUi.line(this, NumberFormat.getPercentInstance().format(percent / 100.0), 54, color, 700));
            if (x.has("percent") && many) l.addView(used(color, percent));
            String until = WearState.text(x, "until"), name = WearState.text(x, "name");
            TextView t = WearUi.line(this, until.isEmpty() ? name : getString(R.string.wear_until, name, until), 24, WearUi.TEXT2, 400);
            t.setPadding(0, 0, 0, WearUi.px(10));
            l.addView(t);
        }
        if (a.length() == 0) l.addView(WearUi.line(this, getText(R.string.wear_none), 27, WearUi.MUTED, 400));
    }

    /** How much is used, as a line. */
    private View used(int color, int percent) {
        FrameLayout all = new FrameLayout(this);
        all.setBackground(WearUi.shape(WearUi.CARD, WearUi.px(6)));
        View part = new View(this);
        part.setBackground(WearUi.shape(color, WearUi.px(6)));
        all.addView(part, new FrameLayout.LayoutParams(WearUi.px(272 * Math.min(100, Math.max(0, percent)) / 100f), ViewGroup.LayoutParams.MATCH_PARENT));
        all.setLayoutParams(new LinearLayout.LayoutParams(WearUi.px(272), WearUi.px(12)));
        return all;
    }

    // ------------------------------------------------------------ this watch's settings

    private void settings() {
        LinearLayout l = list(30, 100, 42, 10);
        head(l, getText(R.string.wear_settings));
        if (WearSpeak.output(this)) {
            if (speaks) toggle(l, R.string.wear_aloud, 0, WearSecrets.ALOUD);
            else WearSpeak.ready(this, () -> {
                speaks = true;
                if (made() || speaks) link.main.post(this::remake);
            });
        }
        toggle(l, R.string.wear_vibrate, 0, WearSecrets.BUZZ);
        if (WearMic.has(this)) toggle(l, R.string.wear_auto_send, R.string.wear_auto_send_sub, WearSecrets.AUTO);
        if (WearSecrets.paired(this)) {
            boolean on = link.at == WearLink.At.ON;
            row(l, WearSecrets.name(this)).sub(getText(on ? R.string.wear_connected : link.at == WearLink.At.OUT ? R.string.wear_not_connected : R.string.wear_connecting))
                    .icon(R.drawable.ms_smartphone, on ? WearUi.OK : WearUi.MUTED).to(on ? null : link::again);
            WearRow forget = row(l, getText(sure ? R.string.wear_forget_sure : R.string.wear_forget)).ink(WearUi.RED);
            forget.to(() -> {
                if (sure) {
                    link.forget();
                    finish();
                } else {
                    sure = true;
                    forget.title(getText(R.string.wear_forget_sure));
                }
            });
        } else {
            row(l, getText(R.string.wear_connect)).icon(R.drawable.ms_smartphone, WearUi.ORANGE).to(() -> startActivity(new Intent(this, WearPair.class)));
        }
        if (WearLink.debuggable(this)) testing(l);
    }

    private void toggle(LinearLayout l, int title, int sub, String setting) {
        WearRow r = row(l, getText(title)).toggle(WearSecrets.on(this, setting));
        if (sub != 0) r.sub(getText(sub));
        r.to(() -> {
            WearSecrets.set(this, setting, !r.on());
            r.toggle(!r.on());
        });
    }

    /** Only in a build for testing: the phone inside the app, and what it can be made to do. */
    private void testing(LinearLayout l) {
        WearRow r = row(l, "Sample phone").sub("Starts the app anew").toggle(link.demo != null);
        r.to(() -> {
            // (each has a key of its own)
            link.forget();
            WearSecrets.sp(this).edit().putBoolean("sample", link.demo == null).commit();
            android.os.Process.killProcess(android.os.Process.myPid());
        });
        if (link.demo == null) return;
        String[] tricks = link.demo.tricks();
        for (int i = 0; i < tricks.length; i++) {
            int which = i;
            row(l, tricks[i]).to(() -> {
                link.demo.trick(which);
                finish();
            });
        }
    }
}
