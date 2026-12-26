package app.buddy.assistant;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * A phone inside the watch app, to try it without one: it speaks the real protocol over two pipes, has a few made-up chats,
 * hears the same words in whatever is said, and works for some seconds on every message. Only in a build for testing
 * (BUDDY_DEBUG=1); tools/guard.py refuses it in a release.
 */
final class WearStub implements WearLink.Demo {
    private static final String CLAUDE = "#E89A7C", CODEX = "#9DB3FF", ANTI = "#BFA9FF", OPEN = "#7FD6A7";
    private static final int STEP_MS = 1500;

    private static final class Chat {
        String id, title, agent, name, color, status = "", preview = "", ago = "", approvals = "", model = "opus", effort = "medium", outcome = "";
        boolean running, unread, pinned, archived, dev = true, background = true;
        int run, step;
        long began;
        final List<String[]> messages = new ArrayList<>();
        final List<Object[]> team = new ArrayList<>();
    }

    private final Context c;
    private final SharedPreferences kept;
    /** All of the made-up phone's data belongs to this thread, as the real one's does to its main thread. */
    private final Handler h;
    private final List<Chat> chats = new ArrayList<>();
    /** The chat each message went to, by its number. */
    private final Map<String, String> sent = new HashMap<>();
    private JSONObject card;
    private long cardEnds;
    private boolean phoneCard, locked, flat, front, unpaired;
    private int next = 5, nextCard = 100, heardBytes;
    private boolean[] rules = {true, true, false}, routines = {true, true, false};
    private String openChat, lastState = "", lastChat = "";
    private volatile WatchWire.Link link;
    private volatile WearPipe up, down;

    /** The watch app for Google Play: its phone is Buddy Code, which has no screen to show, no background mode and no such routines. */
    private final boolean code;

    WearStub(Context c) {
        this.c = c;
        code = "app.buddy.code".equals(c.getPackageName());
        kept = c.getSharedPreferences("stub", Context.MODE_PRIVATE);
        flat = kept.getBoolean("flat", true);
        HandlerThread t = new HandlerThread("stub-phone");
        t.start();
        h = new Handler(t.getLooper());
        samples();
    }

    private Chat add(String id, String title, String agent, String name, String color) {
        Chat x = new Chat();
        x.id = id;
        x.title = title;
        x.agent = agent;
        x.name = name;
        x.color = color;
        chats.add(x);
        return x;
    }

    private void samples() {
        Chat a = add("1", "Train to Berlin", "claude", "Claude Code", CLAUDE);
        a.messages.add(new String[]{"user", "Find me a cheap train to Berlin on Friday morning"});
        a.running = true;
        a.run = 1;
        a.status = "Comparing trains";
        a.step = 6;
        a.began = System.currentTimeMillis() - 48_000;
        Chat b = add("2", "Login page", "codex", "Codex", CODEX);
        b.running = true;
        b.run = 1;
        b.status = "Running the tests";
        b.messages.add(new String[]{"user", "Fix the login page"});
        b.messages.add(new String[]{"buddy", "The button was outside the form. I moved it and now run the tests."});
        Chat d = add("3", "Watch deals", "claude", "Claude Code", CLAUDE);
        d.preview = "Top 3 with links";
        d.unread = true;
        d.run = 1;
        d.messages.add(new String[]{"user", "What are the best offers for a watch today?"});
        d.messages.add(new String[]{"note", "The team is done"});
        d.messages.add(new String[]{"buddy", "Top 3 with links:\n1. A round one for 89 \u20AC\n2. One with a crown for 119 \u20AC\n3. Last year's for 74 \u20AC"});
        d.team.add(new Object[]{"3", "Leader", "Waits for the others", CLAUDE, "claude", false});
        d.team.add(new Object[]{"31", "Shops", "Reading prices", CLAUDE, "claude", true});
        d.team.add(new Object[]{"32", "Forums", "Reading a thread", CODEX, "codex", true});
        d.team.add(new Object[]{"33", "Checker", "Not started", OPEN, "opencode", false});
        Chat e = add("4", "Photo folders", "agy", "Antigravity", ANTI);
        e.preview = "Done: 412 photos in 9 folders";
        e.run = 1;
        e.messages.add(new String[]{"user", "Sort my photos into folders by month"});
        e.messages.add(new String[]{"buddy", "Done: 412 photos in 9 folders."});
    }

    // ------------------------------------------------------------ for testing

    @Override
    public String[] tricks() {
        return new String[]{"Ask to approve", "Ask, with a countdown", "Ask a question", "Ask something long", "Ask on the phone only",
                locked ? "Unlock the phone" : "Lock the phone", "Finish all chats", "Lose the connection", "Remove this watch",
                flat ? "Round bottom" : "Flat bottom"};
    }

    private String send() {
        return code ? "Push 2 commits to GitHub?\nFix the login page\nTest the login page" : "Send this to Sami?\nOn my way, there in 10 minutes";
    }

    @Override
    public void trick(int which) {
        h.postDelayed(() -> {
            switch (which) {
                case 0: ask("1", send(), null, 0); break;
                case 1: ask("1", send(), null, 20_000); break;
                case 2: ask("2", "Which train should I open?", new String[]{"07:14, one change, 29.90 \u20AC", "08:31, direct, 54.90 \u20AC"}, 0); break;
                case 3: {
                    StringBuilder s = new StringBuilder("Run this on your computer?\n");
                    for (int i = 1; i < 12; i++) s.append("copy folder").append(i).append(" to backup, then check that nothing is missing\n");
                    ask("2", s.toString(), null, 0);
                    break;
                }
                case 4: phoneCard = true; card = null; break;
                case 5: locked = !locked; if (card != null && card.isNull("options")) put(card, "approve", locked ? "unlock" : "yes"); break;
                case 6: for (Chat x : chats) if (x.running) end(x, "Cheapest: 07:14, one change, 29.90 \u20AC.\nFastest: 08:31, direct, 54.90 \u20AC.\n\nShall I open the 07:14 on your phone?", ""); break;
                case 7: cut(); break;
                case 8: unpaired = true; kept.edit().remove("key").apply(); say(json("push", "removed")); h.postDelayed(this::cut, 500); break;
                default: flat = !flat; kept.edit().putBoolean("flat", flat).apply();
            }
            push();
        }, 1200);
    }

    /**
     * On a phone the app gets a round edge and, unless that is switched off, a flat bottom; a real watch stays as it is. The
     * one for Google Play without a flat bottom keeps its corners, as Google wants the pictures for the store.
     */
    @Override
    public void dress(WearRound screen) {
        if (code && !flat) return;
        if (!c.getPackageManager().hasSystemFeature("android.hardware.type.watch")) screen.pretend(flat ? 43 : 0);
    }

    // ------------------------------------------------------------ the connection

    @Override
    public WearLink.Road road(String address, java.util.UUID service) {
        WearPipe a = new WearPipe(), b = new WearPipe();
        return new WearLink.Road() {
            @Override
            void connect() {
                SystemClock.sleep(250); // (as long as Bluetooth takes)
                up = a;
                down = b;
                new Thread(() -> serve(a.in, b.out), "stub-in").start();
            }

            @Override
            InputStream in() {
                return b.in;
            }

            @Override
            OutputStream out() {
                return a.out;
            }

            @Override
            void close() {
                a.close();
                b.close();
            }
        };
    }

    private void cut() {
        if (up != null) up.close();
        if (down != null) down.close();
    }

    private void serve(InputStream in, OutputStream out) {
        try {
            WatchWire.Caller who = WatchWire.meet(in, out);
            WatchWire.Proven v;
            if (who.pairs) {
                WatchWire.PhonePairing p = who.pair();
                new Thread(() -> {
                    SystemClock.sleep(4000); // (somebody looks at the code and taps Approve)
                    try {
                        p.approve();
                    } catch (IOException e) {
                        // it gave up
                    }
                }, "stub-owner").start();
                v = p.proven();
                kept.edit().putString("id", WatchWire.hex(p.id)).putString("key", WatchWire.hex(p.key)).apply();
                unpaired = false;
            } else {
                byte[] key = WatchWire.bytes(kept.getString("key", null));
                if (key == null || unpaired || !WatchWire.hex(who.id).equals(kept.getString("id", ""))) {
                    who.refuse(WatchWire.UNKNOWN);
                    cut();
                    return;
                }
                v = who.prove(key);
            }
            WatchWire.Link l = v.accept();
            link = l;
            h.post(() -> {
                lastState = lastChat = "";
                front = false;
            });
            while (true) {
                WatchWire.Frame f = l.in.read();
                if (f.kind == WatchWire.AUDIO) {
                    int n = f.data.length;
                    h.post(() -> heardBytes += n);
                } else {
                    JSONObject o = new JSONObject(f.json());
                    h.post(() -> hear(o));
                }
            }
        } catch (IOException | JSONException e) {
            // the watch is gone, or never was one
        }
    }

    private void say(JSONObject o) {
        WatchWire.Link l = link;
        if (l == null) return;
        try {
            l.out.json(o.toString());
        } catch (IOException e) {
            // (the reader finds out too)
        }
    }

    private static JSONObject json(Object... pairs) {
        JSONObject o = new JSONObject();
        for (int i = 0; i < pairs.length; i += 2) put(o, (String) pairs[i], pairs[i + 1]);
        return o;
    }

    private static void put(JSONObject o, String key, Object value) {
        try {
            o.put(key, value == null ? JSONObject.NULL : value);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
    }

    // ------------------------------------------------------------ what it does

    private Chat chat(String id) {
        for (Chat x : chats) if (x.id.equals(id)) return x;
        return null;
    }

    private void ask(String chat, String text, String[] options, long left) {
        JSONArray a = null;
        if (options != null) {
            a = new JSONArray();
            for (String o : options) a.put(o);
        }
        cardEnds = left == 0 ? 0 : SystemClock.elapsedRealtime() + left;
        card = json("card", String.valueOf(++nextCard), "chat", chat, "title", chat(chat).title, "text", text, "options", a, "open", options != null,
                "approve", locked ? "unlock" : "yes", "duration", left);
        if (left > 0) {
            JSONObject mine = card;
            h.postDelayed(() -> {
                if (card != mine || cardEnds == 0) return;
                card = null;
                push();
            }, left);
        }
    }

    private void push() {
        if (!front) return;
        JSONArray list = new JSONArray();
        int working = 0;
        for (Chat x : chats) {
            if (x.archived) continue;
            boolean waits = card != null && x.id.equals(card.optString("chat"));
            if (x.running) working++;
            list.put(json("id", x.id, "title", x.title, "agent", x.agent, "name", x.name, "color", x.color, "running", x.running, "status",
                    waits ? "Asks you something" : x.status, "waiting", waits, "unread", x.unread, "ago", x.ago, "preview", x.preview, "run", x.run,
                    "pinned", x.pinned, "team", !x.team.isEmpty()));
        }
        if (card != null) put(card, "remaining", cardEnds == 0 ? 0 : Math.max(0, cardEnds - SystemClock.elapsedRealtime()));
        if (card != null && cardEnds == 0) put(card, "duration", 0);
        JSONObject s = json("push", "state", "locked", locked, "working", working, "chats", list, "card", card, "phoneCard", phoneCard, "can",
                json("talk", true, "screen", !code, "background", !code, "linux", true, "routines", true, "rules", true, "team", true));
        if (!s.toString().equals(lastState)) say(s);
        lastState = s.toString();
        Chat x = openChat == null ? null : chat(openChat);
        if (x == null) return;
        JSONArray m = new JSONArray(), team = null;
        for (String[] one : x.messages) m.put(json("k", one[0], "t", one[1]));
        for (Object[] one : x.team) {
            if (team == null) team = new JSONArray();
            team.put(json("chat", one[0], "name", one[1], "state", one[2], "color", one[3], "agent", one[4], "running", one[5]));
        }
        JSONObject o = json("push", "chat", "id", x.id, "title", x.title, "agent", x.agent, "name", x.name, "color", x.color, "running", x.running,
                "status", x.status, "run", x.run, "outcome", x.outcome, "messages", m, "team", team, "step", x.running ? x.step : 0,
                "began", x.running ? x.began : 0);
        String now = o.toString();
        put(o, "now", System.currentTimeMillis());
        if (!now.equals(lastChat)) say(o);
        lastChat = now;
    }

    private void work(Chat x, String text) {
        x.messages.add(new String[]{"user", text});
        x.running = true;
        x.run++;
        x.step = 0;
        x.began = System.currentTimeMillis();
        int run = x.run;
        String[] steps = {"Opening the timetable", "Comparing trains", "Reading the prices"};
        for (int i = 0; i < steps.length; i++) {
            int n = i;
            h.postDelayed(() -> {
                if (!x.running || x.run != run) return;
                x.status = steps[n];
                x.step = n + 1;
                push();
            }, i * STEP_MS);
        }
        h.postDelayed(() -> {
            if (!x.running || x.run != run) return;
            end(x, "You said: " + text + "\n\nCheapest: 07:14, one change, 29.90 \u20AC.\nFastest: 08:31, direct, 54.90 \u20AC.", "");
            push();
        }, steps.length * STEP_MS);
    }

    private void end(Chat x, String answer, String outcome) {
        x.running = false;
        x.status = "";
        x.outcome = outcome;
        if (!answer.isEmpty()) {
            x.messages.add(new String[]{"buddy", answer});
            x.preview = answer.replace('\n', ' ');
        }
        say(json("push", "ended", "chat", x.id, "run", x.run, "outcome", outcome));
    }

    private void hear(JSONObject o) {
        String op = o.optString("op");
        Chat x = chat(o.optString("chat"));
        JSONObject ok = json("re", o.optInt("id"), "ok", true);
        switch (op) {
            case "front":
                front = o.optBoolean("on") && !o.optBoolean("locked");
                lastState = lastChat = "";
                break;
            case "open": openChat = o.optString("chat"); lastChat = ""; break;
            case "close": openChat = null; return;
            case "talk": heardBytes = 0; return;
            case "talkCancel": return;
            case "talkEnd": {
                int t = o.optInt("t");
                boolean all = o.optInt("bytes") == heardBytes;
                h.postDelayed(() -> say(json("push", "heard", "t", t, "text", "Find me a cheap train", "final", false)), 300);
                h.postDelayed(() -> say(all ? json("push", "heard", "t", t, "text", "Find me a cheap train to Berlin on Friday morning", "final", true)
                        : json("push", "heard", "t", t, "error", "Some of the sound is missing")), 900);
                return;
            }
            case "send": {
                String was = sent.get(o.optString("n"));
                if (was != null) { // (the same message again, after a lost connection)
                    put(ok, "chat", was);
                    break;
                }
                JSONObject fresh = o.optJSONObject("fresh");
                if (x == null) {
                    x = add(String.valueOf(++next), o.optString("text"), "claude", "Claude Code", CLAUDE);
                    chats.remove(x);
                    chats.add(0, x);
                    if (fresh != null) agent(x, fresh.optString("agent"));
                }
                work(x, o.optString("text"));
                sent.put(o.optString("n"), x.id);
                put(ok, "chat", x.id);
                break;
            }
            case "stop": if (x != null) end(x, "", "stopped"); break;
            case "stopAll": for (Chat y : chats) if (y.running) end(y, "", "stopped"); break;
            case "seen": if (x != null) x.unread = false; break;
            case "delete": chats.remove(x); break;
            case "card":
                if (card == null || !card.optString("card").equals(o.optString("card"))) ok = json("re", o.optInt("id"), "error", "That question isn't waiting any more");
                else if (o.optBoolean("hold")) cardEnds = 0;
                else if (o.optBoolean("approve") && locked) ok = json("re", o.optInt("id"), "error", "Unlock the phone first");
                else card = null;
                break;
            case "choices": choices(ok, x, o.optString("agent"), o.optString("model")); break;
            case "set": {
                if (x == null) break;
                String key = o.optString("key"), value = o.optString("value");
                if (key.equals("pinned")) x.pinned = o.optBoolean("value");
                else if (key.equals("archived")) x.archived = o.optBoolean("value");
                else if (key.equals("dev")) x.dev = o.optBoolean("value");
                else if (key.equals("background")) x.background = o.optBoolean("value");
                else if (key.equals("approvals")) x.approvals = value;
                else if (key.equals("model")) x.model = value;
                else if (key.equals("effort")) x.effort = value;
                else if (key.equals("agent")) agent(x, value);
                JSONObject answer = ok;
                // (what needs a yes on the phone takes as long as it takes somebody to give it)
                if (o.optBoolean("value") && !key.equals("pinned") && !key.equals("archived") || value.equals("routine")) {
                    say(json("push", "asking", "re", o.optInt("id")));
                    h.postDelayed(() -> {
                        say(answer);
                        push();
                    }, 3000);
                    return;
                }
                break;
            }
            case "usage":
                put(ok, "usage", list(json("id", "claude", "name", "Claude Code", "color", CLAUDE, "percent", 62, "until", "14:00"),
                        json("id", "codex", "name", "Codex", "color", CODEX, "percent", 18, "until", "16:20")));
                break;
            case "routines":
                put(ok, "routines", list(json("id", "a", "name", "Morning news", "when", "Tomorrow 07:30", "about", "Every day at 07:30", "on", routines[0],
                        "canSwitch", true, "chat", "4", "last", "Done: 412 photos in 9 folders."),
                        json("id", "b", "name", "Tidy downloads", "when", "Sunday 20:00", "about", "Every Sunday at 20:00", "on", routines[1], "canSwitch", true),
                        json("id", "c", "name", "Watch prices", "when", "", "about", "Every hour", "on", routines[2], "canSwitch", true),
                        code ? null : json("id", "d", "name", "Empty the bin", "when", "", "about", "Opens Files and empties the bin", "on", true, "canSwitch", false)));
                break;
            case "routine":
                if (!o.optString("do").equals("run")) routines[o.optString("routine").charAt(0) - 'a'] = o.optString("do").equals("on");
                break;
            case "rules":
                put(ok, "rules", list(json("id", "a", "name", "Parcels", "text", "Into my calendar", "on", rules[0]),
                        json("id", "b", "name", "Bank alerts", "text", "Read them aloud", "on", rules[1]),
                        json("id", "c", "name", "Spam calls", "text", "Say no thanks", "on", rules[2])));
                break;
            case "rule": rules[o.optString("rule").charAt(0) - 'a'] = o.optBoolean("on"); break;
            case "shot": picture(); return;
            default: ok = json("re", o.optInt("id"), "error", "The sample phone doesn't know " + op);
        }
        if (o.has("id")) say(ok);
        push();
    }

    private static JSONArray list(JSONObject... all) {
        JSONArray a = new JSONArray();
        for (JSONObject o : all) if (o != null) a.put(o);
        return a;
    }

    private static void agent(Chat x, String id) {
        x.agent = id;
        x.name = id.equals("codex") ? "Codex" : id.equals("agy") ? "Antigravity" : id.equals("opencode") ? "OpenCode" : id.equals("auto") ? "Auto" : "Claude Code";
        x.color = id.equals("codex") ? CODEX : id.equals("agy") ? ANTI : id.equals("opencode") ? OPEN : CLAUDE;
        x.model = id.equals("codex") ? "gpt" : "opus";
    }

    private void choices(JSONObject to, Chat x, String agent, String model) {
        boolean codex = (x != null ? x.agent : agent).equals("codex");
        put(to, "agents", list(json("id", "auto", "name", "Auto", "about", "Picks a free one"),
                json("id", "claude", "name", "Claude Code", "about", "62% used"),
                json("id", "codex", "name", "Codex", "about", "18% used"),
                json("id", "agy", "name", "Antigravity", "about", ""),
                json("id", "opencode", "name", "OpenCode", "about", "")));
        put(to, "models", codex ? list(json("heading", "Codex"), json("id", "gpt", "name", "The usual one"), json("id", "mini", "name", "The small one"))
                : list(json("id", "opus", "name", "Opus 5.6"), json("id", "sonnet", "name", "Sonnet 5.5"), json("id", "haiku", "name", "Haiku 5.5")));
        // (the small models have no levels)
        String of = x != null ? x.model : model;
        if (!of.equals("mini") && !of.equals("haiku")) put(to, "efforts", list(json("id", "low", "name", "Low"), json("id", "medium", "name", "Medium"), json("id", "high", "name", "High")));
        put(to, "agent", x != null ? x.agent : agent.isEmpty() ? "claude" : agent);
        put(to, "model", x != null ? x.model : codex ? "gpt" : "opus");
        put(to, "effort", x != null ? x.effort : "medium");
        put(to, "dev", x == null || x.dev);
        put(to, "background", x == null || x.background);
        if (x == null) return;
        put(to, "approvals", x.approvals);
        put(to, "pinned", x.pinned);
        put(to, "archived", x.archived);
    }

    /** A made-up phone screen: a list of trains. */
    private void picture() {
        Bitmap b = Bitmap.createBitmap(WearUi.width, WearUi.width * 2, Bitmap.Config.RGB_565);
        Canvas k = new Canvas(b);
        k.scale(b.getWidth() / 456f, b.getWidth() / 456f);
        k.drawColor(0xFFFFFFFF);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextSize(26);
        p.setColor(0xFF16181D);
        k.drawText("Fri, to Berlin", 150, 112, p);
        String[] rows = {"07:14", "08:31", "09:14", "10:31", "11:14", "12:31", "13:14", "14:31"};
        for (int i = 0; i < rows.length; i++) {
            float y = 134 + i * 70;
            p.setColor(i == SystemClock.elapsedRealtime() / 1200 % 3 ? 0xFFDCE8FF : 0xFFF2F4F7);
            k.drawRoundRect(58, y, 398, y + 60, 16, 16, p);
            p.setColor(0xFF16181D);
            k.drawText(rows[i], 76, y + 39, p);
            k.drawText(i % 2 == 0 ? "29.90" : "54.90", 316, y + 39, p);
        }
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 70, o);
        try {
            WatchWire.Link l = link;
            if (l != null) l.out.write(WatchWire.PICTURE, o.toByteArray(), 0, o.size());
        } catch (IOException e) {
            // (the reader finds out too)
        }
    }
}
