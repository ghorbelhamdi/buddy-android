package app.buddy.assistant;

import android.os.SystemClock;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** What the phone last said: its chats, the question that waits, and what it can do. Read once, then never changed. */
final class WearState {
    static final class Chat {
        String id, title, agent, name, status, preview, ago, run;
        int color;
        boolean running, waiting, unread, pinned, team;
    }

    /** A question on the phone: something to approve, or something to choose. */
    static final class Card {
        /** What approve says: yes; the phone must be unlocked first; only on the phone. */
        static final String YES = "yes", UNLOCK = "unlock";

        String id, chat, title, text, approve;
        /** What to choose from; null when it's a yes or a no. */
        List<String> options;
        /** An option or own words answer it. If not, a step on the phone comes first. */
        boolean open;
        /** When it goes ahead by itself, by this watch's clock, and how long it waits in all; 0 when it only waits. */
        long ends, lasts;
    }

    static final class Message {
        String kind, text;
    }

    static final class Member {
        String chat, name, state, agent;
        int color;
        boolean running;
    }

    /** The chat that is open on the watch. */
    static final class Open {
        String id, title, agent, name, status, run, outcome;
        int color, step;
        /** When the run began, by this watch's clock; 0 when none goes on, or the phone didn't say. */
        long since;
        boolean running, waiting;
        final List<Message> messages = new ArrayList<>();
        /** Null when no team works in it. */
        List<Member> team;

        /** What the agent said last, or "" when the last word is the user's. */
        String answer() {
            StringBuilder s = new StringBuilder();
            for (int i = messages.size() - 1; i >= 0; i--) {
                Message m = messages.get(i);
                if ("user".equals(m.kind)) break;
                if ("buddy".equals(m.kind)) s.insert(0, s.length() == 0 ? m.text : m.text + "\n");
            }
            return s.toString();
        }
    }

    final List<Chat> chats = new ArrayList<>();
    Card card;
    /** Something waits that only the phone may answer. */
    boolean phoneCard;
    /** What this phone's Buddy has; the rest is left out on the watch. */
    boolean talk, screen, background, linux, routines, rules, team;
    /** Why it can't turn speech into words, when talk is false. */
    String talkWhy;

    static WearState of(JSONObject o) {
        WearState s = new WearState();
        JSONArray a = o.optJSONArray("chats");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject c = a.optJSONObject(i);
            if (c == null || text(c, "id").isEmpty()) continue;
            Chat x = new Chat();
            x.id = text(c, "id");
            x.title = text(c, "title");
            x.agent = text(c, "agent");
            x.name = text(c, "name");
            x.color = WearUi.color(text(c, "color"), WearUi.TEXT2);
            x.running = c.optBoolean("running");
            x.waiting = c.optBoolean("waiting");
            x.unread = c.optBoolean("unread");
            x.pinned = c.optBoolean("pinned");
            x.team = c.optBoolean("team");
            x.status = text(c, "status");
            x.preview = text(c, "preview");
            x.ago = text(c, "ago");
            x.run = text(c, "run");
            s.chats.add(x);
        }
        JSONObject c = o.optJSONObject("card");
        if (c != null && !text(c, "card").isEmpty()) {
            Card x = new Card();
            x.id = text(c, "card");
            x.chat = text(c, "chat");
            x.title = text(c, "title");
            x.text = text(c, "text");
            x.approve = text(c, "approve");
            x.open = c.optBoolean("open");
            JSONArray options = c.optJSONArray("options");
            if (options != null) {
                x.options = new ArrayList<>();
                for (int i = 0; i < options.length(); i++) x.options.add(options.optString(i));
            }
            x.lasts = c.optLong("duration");
            long left = c.optLong("remaining");
            if (x.lasts > 0 && left > 0) x.ends = SystemClock.elapsedRealtime() + left;
            s.card = x;
        }
        s.phoneCard = o.optBoolean("phoneCard");
        JSONObject can = o.optJSONObject("can");
        if (can == null) can = new JSONObject();
        s.talk = can.optBoolean("talk");
        s.talkWhy = text(can, "talkWhy");
        s.screen = can.optBoolean("screen");
        s.background = can.optBoolean("background");
        s.linux = can.optBoolean("linux");
        s.routines = can.optBoolean("routines");
        s.rules = can.optBoolean("rules");
        s.team = can.optBoolean("team");
        return s;
    }

    static Open open(JSONObject o) {
        Open s = new Open();
        s.id = text(o, "id");
        s.title = text(o, "title");
        s.agent = text(o, "agent");
        s.name = text(o, "name");
        s.color = WearUi.color(text(o, "color"), WearUi.TEXT2);
        s.running = o.optBoolean("running");
        s.waiting = o.optBoolean("waiting");
        s.status = text(o, "status");
        s.run = text(o, "run");
        s.outcome = text(o, "outcome");
        s.step = o.optInt("step");
        // (both by the phone's clock, which may be another than the watch's)
        long began = o.optLong("began"), now = o.optLong("now");
        if (began > 0 && now > 0) s.since = SystemClock.elapsedRealtime() - Math.max(0, now - began);
        JSONArray a = o.optJSONArray("messages");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject m = a.optJSONObject(i);
            if (m == null || text(m, "t").trim().isEmpty()) continue;
            Message x = new Message();
            x.kind = text(m, "k");
            x.text = text(m, "t").trim();
            s.messages.add(x);
        }
        a = o.optJSONArray("team");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject m = a.optJSONObject(i);
            if (m == null) continue;
            Member x = new Member();
            x.chat = text(m, "chat");
            x.name = text(m, "name");
            x.state = text(m, "state");
            x.agent = text(m, "agent");
            x.color = WearUi.color(text(m, "color"), WearUi.TEXT2);
            x.running = m.optBoolean("running");
            if (s.team == null) s.team = new ArrayList<>();
            s.team.add(x);
        }
        return s;
    }

    Chat chat(String id) {
        for (Chat c : chats) if (c.id.equals(id)) return c;
        return null;
    }

    /** A text of a message, "" when it isn't there: Android's own optString makes the word "null" of a null. */
    static String text(JSONObject o, String key) {
        return o.isNull(key) ? "" : o.optString(key);
    }
}
