package app.buddy.assistant;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Other devices: the user's chats and approval cards in a browser on their computer or another phone, straight from
 * this phone over Tailscale (no server, no account). Off until the user turns it on (Settings → Other devices).
 *
 * A device pairs from the page: the user approves it on a card on the phone, which shows the code the page shows.
 * It then gets a key of its own; Buddy keeps only that key's hash (so a copy of Buddy's files doesn't let anyone in),
 * and the user removes the device in Settings. Connections from the phone itself are refused: an agent working in
 * Buddy's Linux, or the background browser, shares the phone's network and must never answer its own cards.
 *
 * The page (assets/web/index.html) asks for /web/* on the Tailscale address; McpServer hands those here.
 */
final class WebDevices {
    private WebDevices() {
    }

    private static SharedPreferences sp(Context c) {
        // not one of Backup's: a backup restored elsewhere mustn't let these devices in there
        return c.getApplicationContext().getSharedPreferences("web_devices", Context.MODE_PRIVATE);
    }

    static boolean on(Context c) {
        return sp(c).getBoolean("on", false);
    }

    static void setOn(Context c, boolean on) {
        sp(c).edit().putBoolean("on", on).apply();
        if (Edition.ON_DEMAND_SERVICE) hold(c);
        changed();
    }

    /** Buddy Code: its service runs while other devices may come in (the switch as it is now). */
    static void hold(Context c) {
        if (on(c)) CoreService.need(c, CoreService.Why.DEVICES, "web", c.getString(R.string.core_why_devices));
        else CoreService.release(c, CoreService.Why.DEVICES, "web");
    }

    /** A paired device: its name, its key's hash, when it was added and last seen. */
    static final class Device {
        final String id, name, hash;
        final long added;
        long seen;

        Device(String id, String name, String hash, long added, long seen) {
            this.id = id;
            this.name = name;
            this.hash = hash;
            this.added = added;
            this.seen = seen;
        }
    }

    static synchronized List<Device> devices(Context c) {
        List<Device> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp(c).getString("devices", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new Device(o.getString("id"), o.optString("name"), o.getString("hash"), o.optLong("added"), o.optLong("seen")));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static synchronized void save(Context c, List<Device> ds) {
        JSONArray a = new JSONArray();
        try {
            for (Device d : ds) a.put(new JSONObject().put("id", d.id).put("name", d.name).put("hash", d.hash)
                    .put("added", d.added).put("seen", d.seen));
        } catch (Exception ignored) {
        }
        sp(c).edit().putString("devices", a.toString()).apply();
    }

    static void remove(Context c, String id) {
        synchronized (WebDevices.class) { // one read-change-write at a time: a removed device mustn't come back
            List<Device> ds = devices(c);
            ds.removeIf(d -> d.id.equals(id));
            save(c, ds);
        }
        changed();
    }

    private static String hash(String token) {
        try {
            byte[] h = java.security.MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (byte x : h) b.append(String.format("%02x", x));
            return b.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** The paired device this key belongs to, or null. */
    static Device device(Context c, String token) {
        if (token == null || !token.startsWith("wd-")) return null;
        byte[] shown = hash(token).getBytes(StandardCharsets.UTF_8);
        Device found = null;
        for (Device d : devices(c)) if (java.security.MessageDigest.isEqual(d.hash.getBytes(StandardCharsets.UTF_8), shown)) found = d;
        return found;
    }

    private static void seen(Context c, Device d) {
        if (System.currentTimeMillis() - d.seen < 60_000) return;
        synchronized (WebDevices.class) {
            List<Device> ds = devices(c);
            for (Device o : ds) if (o.id.equals(d.id)) o.seen = System.currentTimeMillis();
            save(c, ds);
        }
    }

    /**
     * Cards only the phone answers: letting a device or a computer in. A paired browser never sees them, nor answers
     * them (it could otherwise let in more devices, or a computer with the phone tools).
     */
    private static final java.util.Map<String, Integer> phoneOnly = new java.util.concurrent.ConcurrentHashMap<>();
    /** This thread's next card is the phone's only (askOnPhone); the card marks itself with the text it shows. */
    private static final ThreadLocal<Boolean> NEXT_PHONE_ONLY = new ThreadLocal<>();

    /**
     * BuddyCore.card, as a card goes up: whether it's the phone's only. It is marked by the text it really shows
     * (a reviewer's reason may have been added to what was asked), and counted: two cards can say the same.
     */
    static boolean cardShown(String shownText) {
        if (!Boolean.TRUE.equals(NEXT_PHONE_ONLY.get())) return false;
        phoneOnly.merge(shownText, 1, Integer::sum);
        changed();
        return true;
    }

    static void cardGone(String shownText) {
        phoneOnly.computeIfPresent(shownText, (k, n) -> n <= 1 ? null : n - 1);
        changed();
    }

    /** Is a card with this text the phone's only? */
    static boolean phoneOnly(String shownText) {
        return phoneOnly.containsKey(shownText);
    }

    /** The card waiting in the bubble is not for a paired browser: the phone's only, or an incognito chat's. */
    static boolean privateCard() {
        return !phoneOnly.isEmpty() || onMain(() -> hidden(BuddyCore.get().cards())) != Boolean.FALSE;
    }

    /** The same for the card that waits in b now, on the main thread (a watch asks too). */
    static boolean hidden(Cards b) {
        String text = b.pendingConfirmText();
        if (text == null) return false;
        Sessions.Session cs = b.pendingChat();
        return phoneOnly.containsKey(text) || (cs != null && cs.incognito);
    }

    static String askOnPhone(BuddyCore svc, String text) throws InterruptedException {
        return askOnPhone(svc, text, false);
    }

    static String askOnPhone(BuddyCore svc, String text, boolean canAuto) throws InterruptedException {
        NEXT_PHONE_ONLY.set(true);
        try {
            return svc.askConfirm(text, canAuto);
        } finally {
            NEXT_PHONE_ONLY.remove();
        }
    }

    /** Setup questions also stay on the phone, including while queued behind another card. */
    static String questionOnPhone(BuddyCore svc, String question, List<String> options, boolean handsOn,
                                  java.util.function.Supplier<String> done) throws InterruptedException {
        final String text = SeenText.of(question); // (as the card has it)
        phoneOnly.merge(text, 1, Integer::sum);
        changed();
        try {
            return svc.askQuestion(text, options, handsOn, done, "read_screen"); // (only screen code asks one)
        } finally {
            // A timed-out question is removed on the main thread.
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> cardGone(text));
        }
    }

    /** Money: paying, buying, ordering, a transfer (the user chose: those are approved on the phone only). */
    static boolean money(String text) {
        return ApprovalWords.money(text);
    }

    /**
     * A computer added from the page: agents could then run commands on it, so the phone asks first (a card answered
     * there only, as pairing), and SSH is tried once it's allowed. Its own words when it can't get in.
     */
    private static final java.util.concurrent.atomic.AtomicBoolean adding = new java.util.concurrent.atomic.AtomicBoolean();

    private static JSONObject addComputer(Context c, JSONObject in) throws Exception {
        String n = in.optString("name").trim(), h = in.optString("host").trim(), u = in.optString("user").trim();
        int pt = in.optInt("port", 22);
        if (n.isEmpty() || n.length() > 40 || !Computers.validHost(h) || !Computers.validUser(u) || pt < 1 || pt > 65535)
            return new JSONObject().put("error", "Fill in a name, the computer's address and your user name there.");
        if (!Linux.installed(c)) return new JSONObject().put("error", "Adding a computer needs Buddy's Linux: install it on the phone first.");
        BuddyCore svc = BuddyCore.get();
        if (!adding.compareAndSet(false, true)) return new JSONObject().put("error", "Another computer is being added: answer that card first.");
        try {
            Computers.Computer m = new Computers.Computer(Computers.newId(), n, h, u, pt, "each");
            String answer = askOnPhone(svc, c.getString(R.string.web_card_computer, n, m.where()));
            if (!answer.startsWith("APPROVED")) return new JSONObject().put("error", "Not added: it wasn't allowed on the phone.");
            String why = Computers.check(c, m);
            if (why != null) return new JSONObject().put("error", "Buddy couldn't get in: " + why);
            Computers.add(c, m);
            changed();
            return new JSONObject().put("ok", true);
        } finally {
            adding.set(false);
        }
    }

    /** One pairing at a time. */
    private static final java.util.concurrent.atomic.AtomicBoolean pairing = new java.util.concurrent.atomic.AtomicBoolean();

    /** A device asks to pair: the card names it, its address and the code its page shows. The key, or null. */
    private static String pair(Context c, String name, String code, InetAddress from) throws InterruptedException {
        BuddyCore svc = BuddyCore.get();
        String n = name == null ? "" : name.replaceAll("[^\\p{L}\\p{N} ._-]", "").trim();
        if (n.length() > 40) n = n.substring(0, 40);
        if (n.isEmpty()) n = c.getString(R.string.web_device_unnamed);
        String shownCode = code == null ? "" : code.replaceAll("[^0-9]", "");
        if (shownCode.length() != 6) return null;
        if (!pairing.compareAndSet(false, true)) return null;
        try {
            String answer = askOnPhone(svc, c.getString(R.string.web_card_pair, n,
                    shownCode.substring(0, 3) + " " + shownCode.substring(3), from.getHostAddress())
                    + "\n\n" + c.getString(R.string.web_settings_access));
            if (!answer.startsWith("APPROVED")) return null;
            java.util.function.BooleanSupplier gone = McpServer.CALLER_GONE.get();
            if (gone != null && gone.getAsBoolean()) return null; // it stopped waiting: no key nobody receives
            byte[] b = new byte[32];
            new java.security.SecureRandom().nextBytes(b);
            StringBuilder t = new StringBuilder("wd-");
            for (byte x : b) t.append(String.format("%02x", x));
            synchronized (WebDevices.class) {
                // two devices can have the same default name ("Chrome on Windows"): each keeps its own key, the
                // second gets a number; an old one is removed by the user, in Settings
                List<Device> ds = devices(c);
                String unique = n;
                for (int k = 2; ; k++) {
                    final String u = unique;
                    if (ds.stream().noneMatch(o -> o.name.equals(u))) break;
                    unique = n + " (" + k + ")";
                }
                ds.add(new Device(Long.toString(System.currentTimeMillis(), 36), unique, hash(t.toString()), System.currentTimeMillis(),
                        System.currentTimeMillis()));
                save(c, ds);
            }
            changed();
            return t.toString();
        } finally {
            pairing.set(false);
        }
    }

    // ------------------------------------------------------------ changes, for the page's long poll

    private static final Object lock = new Object();
    private static long version = 1;
    private static volatile boolean listening;

    static void changed() {
        synchronized (lock) {
            version++;
            lock.notifyAll();
        }
    }

    /** Follows the chats from now on (once). */
    private static void listen(Context c) {
        if (listening) return;
        onMain(() -> {
            if (listening) return null; // (two requests at once: one listener)
            listening = true; // (here, on the main thread: if this never ran, the next request tries again)
            ChatHub.get(c).addListener(new ChatHub.Listener() {
                @Override
                public void onChatsChanged() {
                    changed();
                }

                @Override
                public void onMessage(Sessions.Session ses, Sessions.Msg msg) {
                    changed();
                }
            });
            return null;
        });
    }

    static <T> T onMain(Callable<T> work) {
        BuddyCore svc = BuddyCore.get();
        AtomicReference<T> out = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean gaveUp = new java.util.concurrent.atomic.AtomicBoolean(),
                began = new java.util.concurrent.atomic.AtomicBoolean();
        Runnable r = () -> {
            try {
                began.set(true);
                // (told "Buddy didn't answer" already: a message sent now would come as a second one)
                if (!gaveUp.get()) out.set(work.call());
            } catch (Exception ignored) {
            } finally {
                done.countDown();
            }
        };
        svc.runOnMain(r);
        try {
            if (!done.await(10, TimeUnit.SECONDS)) {
                gaveUp.set(true);
                if (began.get()) done.await(20, TimeUnit.SECONDS); // already at it: its answer is the true one
            }
        } catch (InterruptedException ignored) {
        }
        return out.get();
    }

    // ------------------------------------------------------------ requests

    /** A reply: status and JSON (or the page). */
    static final class Reply {
        final int code;
        final String type, body;
        /** Or bytes (a picture), or a file to stream (a download: its length and the name it's saved as). */
        byte[] data;
        java.io.InputStream stream;
        long length = -1;
        String filename;

        Reply(int code, String type, String body) {
            this.code = code;
            this.type = type;
            this.body = body;
        }
    }

    private static Reply bytes(String type, byte[] b) {
        Reply r = new Reply(200, type, null);
        r.data = b;
        return r;
    }

    private static Reply json(Object o) {
        return new Reply(200, "application/json", o.toString());
    }

    private static Reply error(int code, String why) {
        try {
            return new Reply(code, "application/json", new JSONObject().put("error", why).toString());
        } catch (Exception e) {
            return new Reply(code, "application/json", "{}");
        }
    }

    /** Is this connection from the phone itself (an agent in Buddy's Linux, the background browser)? */
    static boolean fromPhone(InetAddress from, InetAddress local) {
        return from == null || from.isLoopbackAddress() || from.isAnyLocalAddress() || from.equals(local) || own(from);
    }

    private static boolean own(InetAddress a) {
        try {
            for (java.net.NetworkInterface ni : java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
                for (InetAddress x : java.util.Collections.list(ni.getInetAddresses())) if (x.equals(a)) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    /**
     * Serves "/" (the page) and "/web/..." for a connection to the Tailscale address. auth: the Authorization header;
     * gone: whether the device stopped waiting.
     */
    static Reply handle(Context c, String method, String path, String query, String auth, byte[] body, InetAddress from,
                        String host, Runnable authed, java.io.InputStream raw, long rawLength) throws Exception {
        if (!on(c)) return error(404, "off");
        // only a device on the tailnet, asking for the phone by its Tailscale address: a web page open on that device
        // can't reach Buddy through a name of its own (DNS rebinding)
        InetAddress at = Tailnet.address(c);
        if (from == null || !Tailnet.inRange(from) || at == null || host == null
                || !host.equals(at.getHostAddress() + ":" + McpServer.PORT)) return error(403, "not here");
        if ("/".equals(path) && "GET".equals(method)) return new Reply(200, "text/html", page(c));
        if ("/web/pair".equals(path) && "POST".equals(method)) {
            JSONObject in = new JSONObject(body.length == 0 ? "{}" : new String(body, StandardCharsets.UTF_8));
            String key = pair(c, in.optString("name"), in.optString("code"), from);
            return key == null ? error(403, "not paired") : json(new JSONObject().put("key", key));
        }
        // a download by a plain link: its one-use ticket stands for the key a link can't carry (WebPlaces.ticket)
        if ("/web/dl".equals(path) && "GET".equals(method)) {
            Object[] f = WebPlaces.redeem(c, param(query, "t"));
            if (f == null) return error(404, "that link was used already, or is too old: click the file again");
            Reply r = new Reply(200, "application/octet-stream", null);
            r.stream = (java.io.InputStream) f[0];
            r.length = (Long) f[1];
            r.filename = (String) f[2];
            return r;
        }
        String key = auth != null && auth.startsWith("Bearer ") ? auth.substring(7) : null;
        Device d = device(c, key);
        if (d == null) return error(401, "unauthorized");
        authed.run();
        seen(c, d);
        listen(c);
        switch (path) {
            case "/web/state": {
                JSONObject st = state(c, param(query, "v"));
                // removed, or switched off, while it waited: nothing more for it
                if (!on(c) || device(c, key) == null) return error(401, "unauthorized");
                return json(st);
            }
            case "/web/settings": {
                try {
                    if ("GET".equals(method)) {
                        JSONObject data = WebSettings.read(c, param(query, "section"));
                        return on(c) && device(c, key) != null ? json(data) : error(401, "unauthorized");
                    }
                    if (!"POST".equals(method)) return error(405, "POST");
                    return json(WebSettings.write(c, new JSONObject(new String(body, StandardCharsets.UTF_8)), d, key));
                } catch (Exception ignored) {
                    return json(WebSettings.failed(c)); // no service errors or credentials in replies
                }
            }
            case "/web/activity": {
                Sessions.Session s = shownOrMember(c, param(query, "id"));
                JSONObject a = onMain(() -> s == null || s.incognito ? null : WebTurns.activity(c, s));
                return a == null ? error(404, "unknown") : json(a);
            }
            case "/web/step":
            case "/web/step-picture": {
                Sessions.Session s = shownOrMember(c, param(query, "id"));
                boolean web = param(query, "web") != null;
                Sessions.Msg m = onMain(() -> {
                    int i = Integer.parseInt(param(query, "index"));
                    if (s == null || s.incognito || i < 0 || i >= s.messages.size()) return null;
                    Sessions.Msg x = s.messages.get(i);
                    // (rows move when a message is taken back: the page says which step it means, by its stamp)
                    String made = param(query, "at");
                    if (made != null && !made.equals(Long.toString(x.madeAt))) return null;
                    // (a turn's search is asked for by the turn's first message: also the agent's words, or a thought)
                    if (web && x.kind == Kind.BUDDY && x.fromName.isEmpty()) return x;
                    return x.kind == Kind.STEP && (web || x.thought == null) ? x : null;
                });
                if (m == null) return error(404, "unknown");
                if (path.endsWith("picture")) {
                    byte[] b = WebTurns.picture(c, s.id, m.work);
                    if (b == null || !on(c) || device(c, key) == null || !Prefs.webScreens(c)) return error(404, "unknown");
                    return bytes("image/jpeg", b);
                }
                if (web) return json(onMain(() -> WebTurns.search(c, s, m))); // (its whole turn's search of the web)
                return json(WebTurns.detail(c, m));
            }
            case "/web/take-back":
            case "/web/send-now":
            case "/web/next": {
                if (!"POST".equals(method)) return error(405, "POST");
                JSONObject in = new JSONObject(new String(body, StandardCharsets.UTF_8));
                JSONObject result = onMain(() -> {
                    ChatHub hub = ChatHub.get(c);
                    Sessions.Session s = hub.sessions.find(in.getString("chat"));
                    if (s == null || s.incognito || !s.parent.isEmpty() || !s.running) return null;
                    if (path.endsWith("next")) {
                        if (!WorkLine.showsNext(s, null)) return null;
                        hub.skip(s);
                        return new JSONObject();
                    }
                    int i = in.getInt("index");
                    Sessions.Msg m = i < 0 || i >= s.messages.size() ? null : s.messages.get(i);
                    boolean now = path.endsWith("send-now");
                    if (m == null || !Long.toString(m.madeAt).equals(in.getString("at")) || !m.text.equals(in.getString("text"))
                            || !hub.notePending(s, m) || !(now ? hub.sendNow(s, m) : hub.takeBack(s, m)))
                        return new JSONObject().put("error", c.getString(R.string.chat_take_back_late, s.brainName()));
                    return now ? new JSONObject() : new JSONObject().put("text", m.text);
                });
                return result == null ? error(409, c.getString(R.string.web_unchanged)) : json(result);
            }
            // after the page's own Stop: the words the agent never got, for the page's message box. Given once: none
            // when the chat on the phone or the bubble had them first
            case "/web/unsent": {
                if (!"POST".equals(method)) return error(405, "POST");
                Sessions.Session s = shownOrMember(c, new JSONObject(new String(body, StandardCharsets.UTF_8)).optString("chat"));
                JSONObject words = onMain(() -> s == null || s.running || s.incognito ? null
                        : new JSONObject().put("text", ChatHub.get(c).takeUnsent(s)));
                return words == null ? error(409, c.getString(R.string.web_unchanged)) : json(words);
            }
            case "/web/search": {
                if (!"POST".equals(method)) return error(405, "POST");
                String q = new JSONObject(new String(body, StandardCharsets.UTF_8)).getString("query").trim();
                if (q.isEmpty() || q.length() > 500) return error(400, c.getString(R.string.search_hint));
                JSONObject found = onMain(() -> {
                    java.util.Locale loc = Ui.locale(c);
                    String needle = q.toLowerCase(loc);
                    JSONArray hits = new JSONArray();
                    for (SearchActivity.Hit h : SearchActivity.matches(ChatHub.get(c), needle, loc)) {
                        if (h.chat.incognito || !h.chat.parent.isEmpty()) continue;
                        hits.put(new JSONObject().put("id", h.chat.id).put("index", h.at).put("count", h.count)
                                .put("preview", SearchActivity.around(h.text, needle, loc)));
                    }
                    return new JSONObject().put("hits", hits);
                });
                return found == null ? error(409, c.getString(R.string.web_unchanged)) : json(found);
            }
            case "/web/chat": return json(chat(c, param(query, "id"), param(query, "before")));
            case "/web/send": {
                JSONObject in = new JSONObject(new String(body, StandardCharsets.UTF_8));
                boolean fresh = in.isNull("chat");
                boolean linux = fresh && in.optBoolean("dev") && !Prefs.devMode(c);
                boolean hidden = fresh && in.optBoolean("background") && !Prefs.backgroundDefault(c);
                boolean shared = fresh && !in.isNull("folder");
                if (shared && !in.getString("folder").isEmpty()
                        && (in.getString("folder").contains("/") || !FilePlaces.offeredProject(in.getString("folder"))))
                    return json(WebSettings.failed(c));
                String chat = c.getString(R.string.main_new_chat);
                if (shared) chat += "\n" + c.getString(R.string.chat_project) + " · " + (in.getString("folder").isEmpty()
                        ? c.getString(R.string.files_projects) : in.getString("folder"));
                if ((linux || hidden || shared) && !access(c, d, key, chat, linux, hidden))
                    return json(WebSettings.failed(c));
                return json(send(c, fresh ? null : in.optString("chat"), in.optString("text"), in, linux, hidden));
            }
            case "/web/answer": {
                JSONObject in = new JSONObject(new String(body, StandardCharsets.UTF_8));
                return json(answer(in));
            }
            case "/web/options": return json(options(c, param(query, "id")));
            case "/web/places": return json(WebPlaces.places(c, shownChat(c, param(query, "chat"))));
            case "/web/devices": { // the paired devices (this one marked) and the computers
                JSONArray ds = new JSONArray(), cs = new JSONArray();
                for (Device x : devices(c)) ds.put(new JSONObject().put("id", x.id).put("name", x.name).put("seen", Math.max(x.seen, x.added))
                        .put("me", x.id.equals(d.id)));
                for (Computers.Computer m : Computers.all(c)) cs.put(new JSONObject().put("id", m.id).put("name", m.name).put("where", m.where()));
                return json(new JSONObject().put("devices", ds).put("computers", cs).put("linux", Linux.installed(c)));
            }
            case "/web/device-remove": { // taking access away needs no card (this device too: then it's out)
                remove(c, new JSONObject(new String(body, StandardCharsets.UTF_8)).optString("id"));
                return json(new JSONObject());
            }
            case "/web/computer-remove": {
                Computers.remove(c, new JSONObject(new String(body, StandardCharsets.UTF_8)).optString("id"));
                return json(new JSONObject());
            }
            case "/web/computer-key": { // Buddy's public key for computers (made the first time): to paste on the computer
                if (!Linux.installed(c)) return json(new JSONObject().put("error", "Adding a computer needs Buddy's Linux: install it on the phone first."));
                try {
                    return json(new JSONObject().put("key", Computers.publicKey(c)));
                } catch (Exception e) {
                    return json(new JSONObject().put("error", String.valueOf(e.getMessage())));
                }
            }
            case "/web/computer-add": return json(addComputer(c, new JSONObject(new String(body, StandardCharsets.UTF_8))));
            case "/web/files": {
                Sessions.Session s = shownChat(c, param(query, "chat"));
                try {
                    return json(WebPlaces.list(c, s == null ? null : s.id, param(query, "path"), "1".equals(param(query, "hidden"))));
                } catch (java.io.IOException e) {
                    return json(new JSONObject().put("error", FilePlaces.why(e)));
                }
            }
            case "/web/fs": {
                JSONObject in = new JSONObject(new String(body, StandardCharsets.UTF_8));
                Sessions.Session s = shownChat(c, in.optString("chat", null));
                String why = WebPlaces.change(c, s == null ? null : s.id, in);
                return json(why == null ? new JSONObject() : new JSONObject().put("error", why));
            }
            case "/web/upload": {
                java.util.Map<String, String> q = WebPlaces.query(query);
                Sessions.Session s = shownChat(c, q.get("chat"));
                if (raw == null) return json(new JSONObject().put("error", "nothing came"));
                try {
                    return json(WebPlaces.upload(c, q, s, raw, rawLength));
                } catch (java.io.IOException e) {
                    return json(new JSONObject().put("error", FilePlaces.why(e)));
                }
            }
            case "/web/ticket": {
                JSONObject in = new JSONObject(new String(body, StandardCharsets.UTF_8));
                Sessions.Session s = shownChat(c, in.optString("chat", null));
                String t;
                try {
                    t = WebPlaces.ticket(c, s, in);
                } catch (java.io.IOException e) {
                    t = null;
                }
                return json(t == null ? new JSONObject().put("error", "that file isn't one this page can have") : new JSONObject().put("t", t));
            }
            case "/web/pic": { // a picture attached in a chat, shown in it
                byte[] b = WebPlaces.picture(c, shownChat(c, param(query, "chat")), param(query, "id"));
                return b == null ? error(404, "no such picture") : bytes("image/jpeg", b);
            }
            case "/web/plans": return json(WebPlaces.plans(c));
            case "/web/schedule": {
                String[] next = new String[1];
                String why = WebPlaces.setPlan(c, new JSONObject(new String(body, StandardCharsets.UTF_8)), next, d, key);
                return json(why == null ? new JSONObject().put("next", next[0]) : new JSONObject().put("error", why));
            }
            case "/web/plan": {
                String why = WebPlaces.plan(c, new JSONObject(new String(body, StandardCharsets.UTF_8)), d, key);
                return json(why == null ? new JSONObject() : new JSONObject().put("error", why));
            }
            case "/web/routine": { // (this and the screens below: unknown to the page in an app without them)
                FullFeatures full = Edition.full();
                if (full == null) return error(404, "unknown");
                String why = full.webRoutine(c, new JSONObject(new String(body, StandardCharsets.UTF_8)));
                return json(why == null ? new JSONObject() : new JSONObject().put("error", why));
            }
            case "/web/screens": return Edition.full() == null ? error(404, "unknown") : json(Prefs.webScreens(c) ? WebPlaces.screens(c)
                    : new JSONObject().put("off", true).put("phone", false).put("screens", new JSONArray()));
            case "/web/close-screen": { // a chat's hidden screen ends (not while its agent works on it)
                if (Edition.full() == null) return error(404, "unknown");
                if (!Prefs.webScreens(c)) return json(new JSONObject().put("error", "Screens are off for other devices (Settings → Other devices on the phone)."));
                JSONObject in = new JSONObject(new String(body, StandardCharsets.UTF_8));
                String why = onMain(() -> {
                    Sessions.Session s = ChatHub.get(c).sessions.find(in.optString("chat"));
                    if (s == null || s.incognito) return "no such screen";
                    if (s.running) return "its agent is working on it: stop the chat first";
                    Hidden.close(c, s.id);
                    return "";
                });
                return json(why == null || !why.isEmpty() ? new JSONObject().put("error", why == null ? "Buddy didn't answer" : why) : new JSONObject());
            }
            case "/web/shot": { // a picture of a screen, to look at (never to touch)
                if (Edition.full() == null) return error(404, "unknown");
                String which = param(query, "id");
                int w = 900;
                try {
                    w = Math.max(200, Math.min(1600, Integer.parseInt(param(query, "w"))));
                } catch (Exception ignored) {
                }
                if (which == null) return error(404, "which screen?");
                if (!Prefs.webScreens(c)) return new Reply(423, "application/json",
                        new JSONObject().put("error", "Screens are off for other devices (Settings → Other devices on the phone).").toString());
                if (!"phone".equals(which) && onMain(() -> { // (a sub-agent's hidden screen too, not an incognito chat's)
                    Sessions.Session s = ChatHub.get(c).sessions.find(which);
                    return s != null && !s.incognito;
                }) != Boolean.TRUE) return error(404, "no such screen");
                String why = WebPlaces.hiddenWhy(c, which);
                if (why != null) return new Reply(423, "application/json", new JSONObject().put("error", why).toString());
                byte[] b = "phone".equals(which) ? WebPlaces.phone(c, w) : Hidden.frame(c, which, w, 72);
                if (!on(c) || device(c, key) == null || WebPlaces.hiddenWhy(c, which) != null)
                    return error(423, c.getString(R.string.web_on_phone));
                return b == null ? new Reply(404, "application/json", new JSONObject().put("error", "nothing to show yet").toString())
                        : bytes("image/jpeg", b);
            }
            case "/web/new": {
                JSONObject f = fresh(c, param(query, "agent"));
                return json(f == null ? new JSONObject().put("error", "Buddy didn't answer") : f);
            }
            case "/web/set": {
                JSONObject in = new JSONObject(new String(body, StandardCharsets.UTF_8));
                if (in.has("approvals")) {
                    Sessions.Session s = shownChat(c, in.optString("chat"));
                    String mode = in.getString("approvals");
                    if (s == null || !java.util.Arrays.asList("", "strict", "routine").contains(mode)) return error(400, "unknown");
                    if (!asksInApps()) return error(409, c.getString(R.string.web_unchanged)); // (the page shows no such line then)
                    String old = s.approvals;
                    boolean ask = WebPolicy.weaker(old, mode, "strict", "", "routine");
                    if (ask && !confirm(c, d, key, c.getString(R.string.chat_approvals) + " · " + Ui.approvalsName(c, mode)
                            + "\n" + s.label())) return error(403, c.getString(R.string.web_unchanged));
                    Boolean ok = onMain(() -> {
                        ChatHub hub = ChatHub.get(c);
                        if (hub.sessions.find(s.id) != s || s.incognito || !hub.approvalsEditable(s) || !s.approvals.equals(old)) return false;
                        hub.setApprovals(s, mode);
                        return true;
                    });
                    return ok == Boolean.TRUE ? json(new JSONObject()) : error(409, c.getString(R.string.web_unchanged));
                }
                if (in.optBoolean("dev") || in.optBoolean("background")) {
                    Sessions.Session s = shownChat(c, in.optString("chat"));
                    if (s == null || !access(c, d, key, s.label(), in.optBoolean("dev"), in.optBoolean("background")))
                        return json(WebSettings.failed(c));
                }
                return json(set(c, in));
            }
            case "/web/team": {
                JSONObject in = new JSONObject(new String(body, StandardCharsets.UTF_8));
                String act = in.optString("action");
                if (!"dismiss".equals(act) && !"off".equals(act) && Hidden.setUp(c)) {
                    // members with their own hidden screens, in a chat that works on the phone's screen: asked there first
                    JSONObject team = in.optJSONObject("team");
                    Sessions.Session s = shownChat(c, in.optString("chat"));
                    if (s != null && !s.background && !Team.NONE.equals(team == null ? "" : team.optString("apps"))
                            && !access(c, d, key, c.getString(R.string.team_start) + " · " + s.label(), false, true))
                        return json(WebSettings.failed(c));
                }
                return json(team(c, in));
            }
            case "/web/team-preset": { // a structure's members to start from, on the agents signed in (as the phone's setup)
                Sessions.Session s = shownChat(c, param(query, "chat"));
                if (s == null) return json(new JSONObject().put("error", "no such chat"));
                return json(new JSONObject().put("team", Team.preset(c, String.valueOf(param(query, "structure")), s.backend).json())
                        // (the leader's own: a member on the same agent and model starts with its effort)
                        .put("agent", s.backend).put("model", s.model == null ? "" : s.model).put("effort", s.effort)
                        .put("screens", Hidden.setUp(c)));
            }
            case "/web/edit": { // a message of the user's own, edited: asked again from there (the chat as it was is kept, archived)
                JSONObject in = new JSONObject(new String(body, StandardCharsets.UTF_8));
                String said = onMain(() -> {
                    ChatHub hub = ChatHub.get(c);
                    Sessions.Session s = hub.sessions.find(in.optString("chat"));
                    if (s == null || s.incognito || !s.parent.isEmpty()) return "no such chat";
                    String e = hub.edit(s, in.optInt("index", -1), in.optString("text"));
                    return e == null ? "" : e;
                });
                return json(said == null || !said.isEmpty() ? new JSONObject().put("error", said == null ? "Buddy didn't answer" : said) : new JSONObject());
            }
            case "/web/delete": { // the page asked "Delete this chat?" first; a working chat is stopped on the phone before
                JSONObject in = new JSONObject(new String(body, StandardCharsets.UTF_8));
                boolean folder = in.optBoolean("folder"), forget = in.optBoolean("forget");
                if (folder || forget) { // more than the chat goes, for good: the phone says yes to that (checked again below)
                    Sessions.Session s = shownChat(c, in.optString("chat"));
                    if (s == null) return json(new JSONObject().put("error", "no such chat"));
                    if (!confirm(c, d, key, c.getString(R.string.main_delete_title) + "\n" + s.label()
                            + (folder ? "\n" + c.getString(R.string.delete_own_folder) + " · " + in.optString("expected") : "")
                            + (forget ? "\n" + c.getString(R.string.delete_agent_records) : "")))
                        return json(new JSONObject().put("error", c.getString(R.string.web_unchanged)));
                }
                String said = onMain(() -> {
                    ChatHub hub = ChatHub.get(c);
                    Sessions.Session s = hub.sessions.find(in.optString("chat"));
                    if (s == null || s.incognito || !s.parent.isEmpty()) return "no such chat";
                    if (s.running) return "the chat is working: stop it first";
                    if (folder && (!s.folder.equals(in.optString("expected")) || hub.ownFolderOf(s) == null))
                        return c.getString(R.string.web_unchanged);
                    hub.delete(s, folder, forget);
                    return "";
                });
                return json(said == null || !said.isEmpty() ? new JSONObject().put("error", said == null ? "Buddy didn't answer" : said) : new JSONObject());
            }
            case "/web/fork": {
                JSONObject in = new JSONObject(new String(body, StandardCharsets.UTF_8));
                String made = onMain(() -> {
                    ChatHub hub = ChatHub.get(c);
                    Sessions.Session s = hub.sessions.find(in.optString("chat")), was = hub.sessions.current;
                    if (s == null || s.incognito || !s.parent.isEmpty()) return "";
                    Sessions.Session f = hub.fork(s, in.optInt("index", -1));
                    if (f != null && was != null) hub.sessions.select(was); // (the phone's bubble stays on its chat)
                    return f == null ? "" : f.id;
                });
                return json(made == null || made.isEmpty() ? new JSONObject().put("error", "that message isn't there any more")
                        : new JSONObject().put("chat", made));
            }
            case "/web/run": { // what the chat's agent runs now (the page's "Running now")
                Sessions.Session s = shownOrMember(c, param(query, "id"));
                return s == null ? json(new JSONObject().put("error", "no such chat")) : json(CommandSheet.snapshot(c, s));
            }
            case "/web/stop": { // Stop, as on the phone: the whole run, or with a pid one process under the agent
                JSONObject in = new JSONObject(new String(body, StandardCharsets.UTF_8));
                Sessions.Session s = shownOrMember(c, in.optString("chat"));
                if (s == null) return json(new JSONObject().put("error", "no such chat"));
                String said = "";
                if (in.has("pid")) said = CommandSheet.stop(c, s, in.optLong("pid"));
                else onMain(() -> {
                    ChatHub.get(c).stop(s);
                    return "";
                });
                return json(said.isEmpty() ? new JSONObject() : new JSONObject().put("error", said));
            }
            default: return error(404, "unknown");
        }
    }

    /**
     * What the page's pickers offer for a chat: its agent and the others signed in, the models and efforts that agent
     * has, its name and pin, Linux tools and background mode. Approvals, apps allowed without asking, the project
     * folder, schedules and deleting have their own controls.
     */
    private static JSONObject options(Context c, String id) throws Exception {
        JSONObject out = onMain(() -> {
            Sessions.Session s = id == null ? null : ChatHub.get(c).sessions.find(id);
            if (s == null || s.incognito || !s.parent.isEmpty()) return null;
            JSONArray agents = new JSONArray(), models = new JSONArray(), efforts = new JSONArray();
            for (Account a : Account.ALL) {
                if (a.agent.equals(s.backend) || SetupState.signedIn(c, a.agent))
                    agents.put(new JSONObject().put("id", a.agent).put("name", a.name())
                            .put("version", a.agent.equals(s.backend) ? a.version : ""));
            }
            NextAgent next = Models.next(s); // (an agent picked while the chat works: the models are that one's)
            String hint = Models.defaultHint(next);
            for (String[] m : Models.options(next.agent, true, next.model)) {
                models.put(m[0] == null ? new JSONObject().put("heading", m[1]) : new JSONObject().put("id", m[0])
                        .put("name", m[1]).put("detail", Models.detail(next.agent, m[0], hint)));
            }
            String[][] e = Models.efforts(next);
            if (e != null) for (String[] l : e) efforts.put(new JSONObject().put("id", l[0]).put("name", l[1]));
            JSONObject o = new JSONObject();
            int pct = next.agent.equals(s.backend) ? Models.contextPercent(s) : -1;
            if (pct >= 0) o.put("percent", pct).put("used", c.getString(R.string.chat_context_used,
                    Models.tokens(s.ctxUsed), Models.tokens(s.ctxWindow), pct))
                    .put("help", c.getString(R.string.chat_context_help, s.brainName()));
            if (Auto.eligible(c, s)) {
                boolean auto = Auto.next(c, s);
                o.put("auto", auto);
                if (auto) {
                    List<AutoPlan.Route> routes = Auto.routes(c, s);
                    Map<String, AutoPlan.Mark> marks = Auto.marks(c);
                    JSONArray groups = new JSONArray();
                    for (String g : Auto.order(c)) {
                        boolean ready = false;
                        for (AutoPlan.Route r : routes) ready |= r.group.equals(g) && r.ready;
                        groups.put(new JSONObject().put("id", g).put("ready", ready).put("on", ready && !s.autoOff.contains(g))
                                .put("name", Auto.groupName(c, g, routes)).put("state", Auto.state(c, g, routes, marks)));
                    }
                    o.put("groups", groups);
                }
            }
            boolean busy = Team.working(ChatHub.get(c), s);
            return o.put("working", busy).put("picked", next.agent)
                    .put("agent", s.backend).put("agents", agents).put("model", next.model).put("models", models)
                    .put("effort", next.effort).put("efforts", efforts).put("title", s.label()).put("pinned", s.pinned).put("archived", s.archived)
                    .put("running", s.running).put("dev", s.dev).put("folder", s.folder)
                    .put("background", s.background).put("canBackground", Prefs.backgroundPaired(c)).put("linux", Linux.installed(c));
        });
        return out == null ? new JSONObject().put("error", "no such chat") : out;
    }

    /**
     * What the page's New chat screen offers: the agents signed in (and which one new chats use), the models of the
     * one picked, and how Linux tools and background mode start, as the phone's settings say.
     */
    private static JSONObject fresh(Context c, String picked) throws Exception {
        return onMain(() -> {
            String def = Prefs.backend(c);
            JSONArray agents = new JSONArray(), models = new JSONArray();
            JSONObject effortNames = new JSONObject();
            String agent = null;
            for (Account a : Account.ALL) {
                if (!SetupState.signedIn(c, a.agent)) continue;
                agents.put(new JSONObject().put("id", a.agent).put("name", a.name()).put("about", a.tagline()).put("def", a.agent.equals(def)));
                if (a.agent.equals(picked) || (agent == null && a.agent.equals(def))) agent = a.agent;
            }
            if (agent == null && agents.length() > 0) agent = agents.getJSONObject(0).getString("id");
            if (agent != null) for (String[] m : Models.options(agent, true)) {
                JSONObject o = m[0] == null ? new JSONObject().put("heading", m[1]) : new JSONObject().put("id", m[0]).put("name", m[1]);
                String[][] e = m[0] == null ? null : Models.efforts(agent, m[0]); // (for a team's member, picked model by model)
                if (e != null) {
                    JSONArray levels = new JSONArray();
                    for (String[] l : e) {
                        levels.put(l[0]);
                        effortNames.put(l[0], l[1]);
                    }
                    o.put("efforts", levels);
                }
                models.put(o);
            }
            return new JSONObject().put("auto", Auto.firstAgent(c) != null).put("agents", agents).put("agent", agent == null ? "" : agent)
                    .put("models", models).put("effortNames", effortNames)
                    .put("dev", Prefs.devMode(c)).put("linux", Linux.installed(c))
                    .put("background", Prefs.backgroundPaired(c) && Prefs.backgroundDefault(c)).put("canBackground", Prefs.backgroundPaired(c));
        });
    }

    /** One change from the page's pickers: model, effort, agent, title, pinned, archived, Linux tools or background mode. */
    private static JSONObject set(Context c, JSONObject in) throws Exception {
        String err = onMain(() -> change(c, in));
        return err == null || !err.isEmpty() ? new JSONObject().put("error", err == null ? "Buddy didn't answer" : err) : new JSONObject();
    }

    /** Makes that change, here and from a watch. "" when done, else why not. Main thread. */
    static String change(Context c, JSONObject in) throws Exception {
        ChatHub hub = ChatHub.get(c);
        Sessions.Session s = hub.sessions.find(in.optString("chat"));
        if (s == null || s.incognito || !s.parent.isEmpty()) return "no such chat";
        if (in.has("auto")) {
            if (!Auto.eligible(c, s)) return c.getString(R.string.web_unchanged);
            if (in.getBoolean("auto") && !Auto.anyReady(c)) return c.getString(R.string.auto_none_set_up);
            hub.setAuto(s, in.getBoolean("auto"));
        } else if (in.has("group")) {
            String g = in.getString("group");
            List<String> order = Auto.order(c);
            int i = order.indexOf(g);
            if (i < 0 || !Auto.applies(c, s)) return c.getString(R.string.web_unchanged);
            if (in.has("move")) {
                int delta = in.getInt("move");
                if ((delta != 1 && delta != -1) || i + delta < 0 || i + delta >= order.size())
                    return c.getString(R.string.web_unchanged);
                java.util.Collections.swap(order, i, i + delta);
                hub.setAutoOrder(order);
            } else {
                boolean ready = false;
                for (AutoPlan.Route r : Auto.routes(c, s)) ready |= r.group.equals(g) && r.ready;
                if (!ready) return c.getString(R.string.web_unchanged);
                hub.setAutoRoute(s, g, in.getBoolean("on"));
            }
        } else if (in.has("agent")) {
            String a = in.optString("agent");
            boolean known = a.equals(s.backend);
            for (Account acc : Account.ALL) known |= acc.agent.equals(a) && SetupState.signedIn(c, a);
            if (!known) return "that agent isn't signed in on the phone";
            hub.pickAgent(s, a);
        } else if (in.has("model")) {
            String m = in.optString("model");
            boolean offered = m.isEmpty();
            for (String[] o : Models.options(Models.next(s).agent, true, m)) offered |= m.equals(o[0]);
            if (!offered) return "that model isn't one this chat's agent has";
            hub.pickModel(s, m);
        } else if (in.has("effort")) {
            String e = in.optString("effort");
            boolean has = e.isEmpty();
            String[][] levels = Models.efforts(Models.next(s));
            if (levels != null) for (String[] l : levels) has |= e.equals(l[0]);
            if (!has) return "this model doesn't have that effort level";
            hub.pickEffort(s, e);
        } else if (in.has("title")) {
            hub.rename(s, ChatHub.clip(in.optString("title"), 120));
        } else if (in.has("pinned")) {
            hub.setPinned(s, in.optBoolean("pinned"));
        } else if (in.has("unread")) { // read on the page (or marked unread again), as opening it in the app does
            s.unread = in.optBoolean("unread");
            hub.sessions.save(s);
            hub.changed();
        } else if (in.has("dev")) { // (the next message has them, as on the phone)
            if (in.optBoolean("dev") && !Linux.installed(c)) return "Buddy's Linux isn't installed on the phone";
            hub.setDev(s, in.optBoolean("dev"));
        } else if (in.has("background")) {
            if (in.optBoolean("background") && !Prefs.backgroundPaired(c)) return "background mode isn't set up on the phone";
            hub.setBackground(s, in.optBoolean("background"));
        } else if (in.has("archived")) {
            if (s.running && in.optBoolean("archived")) return "the chat is working: archive it when it's done";
            hub.setArchived(s, in.optBoolean("archived"));
        } else return "nothing to change";
        return "";
    }

    /** A team's member's chat: its team's chat (the leader's), while the member is in the team; else null. Main thread. */
    static Sessions.Session memberParent(Context c, Sessions.Session s) {
        if (s.member.isEmpty()) return null;
        Sessions.Session p = ChatHub.get(c).sessions.find(s.parent);
        return p == null || p.incognito || p.team == null || p.team.byId(s.member) == null ? null : p;
    }

    /** As shownChat, or a team's member's chat (to look at, write to and stop, as on the phone). */
    private static Sessions.Session shownOrMember(Context c, String id) throws Exception {
        return onMain(() -> {
            Sessions.Session s = id == null ? null : ChatHub.get(c).sessions.find(id);
            if (s == null || s.incognito) return null;
            return s.parent.isEmpty() || memberParent(c, s) != null ? s : null;
        });
    }

    /** A chat the page may show (as its list: not incognito or a sub-agent's), or null. */
    private static Sessions.Session shownChat(Context c, String id) throws Exception {
        return onMain(() -> {
            Sessions.Session s = id == null ? null : ChatHub.get(c).sessions.find(id);
            return s == null || s.incognito || !s.parent.isEmpty() ? null : s;
        });
    }

    private static String param(String query, String name) {
        if (query == null) return null;
        for (String p : query.split("&")) {
            int e = p.indexOf('=');
            if (e > 0 && p.substring(0, e).equals(name)) {
                try {
                    return java.net.URLDecoder.decode(p.substring(e + 1), "UTF-8");
                } catch (Exception ignored) {
                }
            }
        }
        return null;
    }

    /** The chats and the card waiting, once something changed since version v (or after 25 s). */
    private static JSONObject state(Context c, String v) throws Exception {
        long since = 0;
        try {
            since = v == null ? 0 : Long.parseLong(v);
        } catch (NumberFormatException ignored) {
        }
        long now;
        synchronized (lock) {
            long end = System.currentTimeMillis() + 25_000;
            while (version == since && System.currentTimeMillis() < end) lock.wait(Math.max(1, end - System.currentTimeMillis()));
            now = version;
        }
        final long ver = now;
        JSONObject out = onMain(() -> {
            ChatHub hub = ChatHub.get(c);
            Cards bubble = BuddyCore.get().cards();
            JSONArray chats = new JSONArray();
            for (Sessions.Session s : new ArrayList<>(hub.sessions.all)) {
                if (!s.parent.isEmpty() || s.incognito || (s.messages.isEmpty() && !s.running)) continue;
                String preview = "";
                for (int i = s.messages.size() - 1; i >= 0; i--) {
                    Sessions.Msg m = s.messages.get(i);
                    if (m.kind != Kind.USER && m.kind != Kind.BUDDY || m.preview().isEmpty()) continue;
                    preview = Ui.linkText(m.preview()).replace('\n', ' ');
                    if (m.kind == Kind.USER) preview = c.getString(R.string.main_chat_last_you, preview);
                    break;
                }
                chats.put(new JSONObject().put("id", s.id).put("title", s.label()).put("agent", Account.cliOf(s.backend))
                        .put("running", s.running).put("waiting", bubble != null && bubble.waitingIn(s))
                        .put("model", Models.shownModel(s)).put("scheduled", s.schedule != null).put("status", s.running ? s.status : "")
                        .put("ago", MainActivity.ago(s.updated))
                        .put("pinned", s.pinned).put("chatGroup", s.group).put("archived", s.archived).put("unread", s.unread).put("updated", s.updated)
                        .put("preview", ChatHub.clip(preview, 160)));
            }
            JSONArray groups = new JSONArray();
            for (ChatGroups.Group g : Prefs.chatGroups(c)) groups.put(new JSONObject().put("id", g.id).put("name", g.name));
            JSONObject o = new JSONObject().put("v", ver).put("chats", chats).put("groups", groups).put("palette", WebSettings.palette(c));
            // the page says one waits on the phone, without what it says; a step that the user's tap on the phone starts
            // (Cards.Card.handOff) shows so too, beside a card the page may answer
            if (bubble != null && (hidden(bubble) || bubble.handOffWaits())) o.put("phoneCard", true);
            if (bubble != null && !hidden(bubble) && bubble.pendingConfirmText() != null) {
                Sessions.Session cs = bubble.pendingChat();
                java.util.List<String> opts = bubble.pendingOptions();
                long[] timer = bubble.countdown();
                o.put("card", new JSONObject().put("chat", cs == null ? JSONObject.NULL : cs.id)
                        .put("text", bubble.pendingConfirmText())
                        .put("remaining", Math.max(0L, timer[0] - android.os.SystemClock.elapsedRealtime()))
                        .put("duration", timer[1])
                        .put("noSkip", bubble.currentCard() != null && bubble.currentCard().noSkip)
                        .put("options", opts == null ? JSONObject.NULL : new JSONArray(opts)));
            }
            return o;
        });
        return out == null ? new JSONObject().put("v", ver).put("chats", new JSONArray()) : out;
    }

    /** Whether a chat has its approvals line, as on the phone: it's about steps in other apps, so about the phone's screen. */
    static boolean asksInApps() {
        return Edition.FULL || Edition.screenReady();
    }

    private static final int MAX_MESSAGES = 300;

    private static JSONObject chat(Context c, String id, String before) throws Exception {
        JSONObject out = onMain(() -> {
            Sessions.Session s = id == null ? null : ChatHub.get(c).sessions.find(id);
            // an incognito chat stays on the phone; a sub-agent's chat isn't on the page's list either (a team's
            // member's opens from its team's chat, as on the phone)
            if (s == null || s.incognito || (!s.parent.isEmpty() && memberParent(c, s) == null)) return null;
            Sessions.Session lead = s.parent.isEmpty() ? null : memberParent(c, s);
            JSONArray msgs = new JSONArray();
            List<Sessions.Msg> all = s.messages;
            int end = before == null ? all.size() : Math.min(all.size(), Math.max(0, Integer.parseInt(before)));
            int first = WebPolicy.pageStart(end, MAX_MESSAGES, i -> all.get(i).kind == Kind.USER || all.get(i).turn);
            for (int i = first; i < end; i++) {
                Sessions.Msg m = all.get(i);
                // (the text alone: the page shows the files as files, not as the "📎 name" line the label adds)
                JSONObject o = new JSONObject().put("k", m.kind.name().toLowerCase(java.util.Locale.ROOT))
                        .put("t", m.files.isEmpty() && m.linux.isEmpty() ? m.label() : m.text)
                        .put("i", i).put("stamp", Long.toString(m.madeAt));
                if (ChatHub.get(c).notePending(s, m)) o.put("pending", Long.toString(m.madeAt)).put("now", ChatHub.get(c).canSendNow(s, m));
                if (m.scheduled) o.put("s", true); // (sent by a schedule: the page folds its long text)
                if (!m.files.isEmpty()) {
                    JSONArray f = new JSONArray();
                    for (String a : m.files) f.put(new JSONObject().put("id", a).put("name", Attachments.name(a)).put("image", Attachments.isImage(a)));
                    o.put("f", f);
                }
                if (!m.linux.isEmpty()) o.put("lx", new JSONArray(m.linux));
                // a chat with a team: who a message went to; who said this one (its colours: on dark, on light), and what it answers
                if (!m.to.isEmpty()) o.put("to", m.to);
                if (m.kind == Kind.USER && !m.editable()) o.put("ne", true); // (went to members: not asked again)
                if (!m.fromName.isEmpty()) {
                    o.put("fn", m.fromName).put("fo", m.fromOn).put("q", m.quote).put("qf", m.quoteFrom).put("from", m.from);
                    if (!m.from.isEmpty()) o.put("c", new JSONArray(java.util.Arrays.asList(Team.hex(m.color))));
                    if (m.direct) o.put("dr", true); // (an answer to the user directly: never folded into a round)
                }
                msgs.put(o);
            }
            WebTurns.rows(c, s, first, msgs);
            JSONObject team = null;
            String busy = "";
            // (a member's own chat shows its team's strip too: the team's chat's, with the leader's state)
            final Sessions.Session owner = lead != null ? lead : s;
            if (owner.team != null) { // its members as the app's strip shows them
                ChatHub hub = ChatHub.get(c);
                JSONArray members = new JSONArray();
                for (Team.Member m : owner.team.members) {
                    Sessions.Session h = Team.session(hub, owner.id, m.id);
                    boolean on = h != null && h.running;
                    String state = TeamUi.state(c, h);
                    if (on && busy.isEmpty() && lead == null) busy = c.getString(R.string.team_member_working, m.name, state);
                    String last = h == null ? "" : Ui.linkText(ChatHub.clip(h.lastReply, 600)).replace('\n', ' ').trim();
                    members.put(new JSONObject().put("id", m.id).put("chat", h == null ? "" : h.id).put("name", m.name).put("on", m.shown(owner, h)).put("goal", m.goal).put("state", state)
                            .put("running", on).put("c", new JSONArray(java.util.Arrays.asList(Team.hex(m.color))))
                            .put("last", last.length() > 200 ? last.substring(0, 200) + "…" : last)
                            // (an app on its hidden screen: the panel shows it through /web/shot, with its rules)
                            .put("screen", h != null && h.background && !h.incognito && Hidden.hasApp(h.id)));
                }
                team = new JSONObject().put("leader", new JSONObject().put("agent", Account.cliOf(owner.backend)).put("model", Models.chip(owner))
                                .put("running", owner.running).put("waiting", Team.waits(hub, owner)).put("chat", owner.id))
                        .put("structure", owner.team.structure).put("name", c.getString(Team.structureName(owner.team.structure)))
                        .put("members", members)
                        // the team in its shape (the page's own view of it): how it works, and what was set
                        .put("how", c.getString(Team.LEAD.equals(owner.team.structure) ? R.string.team_lead_info : Team.CHECK.equals(owner.team.structure)
                                ? R.string.team_check_info : Team.DOERS.equals(owner.team.structure) ? R.string.team_doers_info : R.string.team_pipe_info))
                        .put("workspace", c.getString(Team.SEP.equals(owner.team.workspace) ? R.string.team_ws_sep
                                : Team.LOOK.equals(owner.team.workspace) ? R.string.team_ws_look : R.string.team_ws_same))
                        .put("apps", c.getString(Team.TURN.equals(owner.team.apps) ? R.string.team_apps_turn
                                : Team.NONE.equals(owner.team.apps) ? R.string.team_apps_none : R.string.team_apps_diff))
                        .put("handoff", owner.team.handoff).put("rules", owner.team.rules);
            }
            if (owner.team == null) { // none: the setup the user asked for in the chat, waiting, and the last team, to start from
                if (s.teamDraft != null) team = new JSONObject().put("draft", s.teamDraft.json());
                else if (s.lastTeam != null) team = new JSONObject().put("last", s.lastTeam.json());
                if (team != null) team.put("off", true);
            }
            final JSONObject team0 = team;
            final String busy0 = busy;
            // first: where these begin in the chat, so the page knows a message again when earlier ones drop off
            return new JSONObject().put("id", s.id).put("title", s.label()).put("agent", Account.cliOf(s.backend))
                    .put("running", s.running).put("status", s.running && s.status != null ? s.status : "")
                    .put("model", Models.chip(s)).put("dev", s.dev).put("background", s.background).put("archived", s.archived)
                    .put("canBackground", Prefs.backgroundPaired(c)).put("linux", Linux.installed(c))
                    .put("screen", Prefs.webScreens(c) && Hidden.displayOf(s.id) != android.view.Display.DEFAULT_DISPLAY)
                    .put("activity", WebTurns.activity(c, s)).put("hint", ChatActivity.inputHint(c, s))
                    .put("approvals", asksInApps() && ChatHub.get(c).approvalsEditable(s) ? s.approvals : null)
                    .put("nextStamp", end < all.size() ? Long.toString(all.get(end).madeAt) : null)
                    .put("first", first).put("messages", msgs).put("team", team0 == null ? JSONObject.NULL : team0).put("busy", busy0)
                    .put("memberOf", lead == null ? JSONObject.NULL : new JSONObject().put("id", lead.id).put("title", lead.label()));
        });
        return out == null ? new JSONObject().put("error", "no such chat") : out;
    }

    /**
     * The page's team setup (what the phone's Chat options → Team does): start, with the team as set up there
     * (draft: the one the user asked for in the chat, whose follow-ups the leader then asks only where they left them
     * open), off, or dismiss the waiting setup.
     */
    private static JSONObject team(Context c, JSONObject in) throws Exception {
        String a = in.optString("action");
        String err = onMain(() -> {
            ChatHub hub = ChatHub.get(c);
            Sessions.Session s = hub.sessions.find(in.optString("chat"));
            if (s == null || s.incognito || !s.parent.isEmpty()) return "no such chat";
            if ("dismiss".equals(a)) {
                s.teamDraft = null;
                hub.changed();
                return "";
            }
            if ("off".equals(a)) {
                if (Team.working(hub, s)) return "not while the chat or a member is working";
                if (s.team != null) hub.setTeam(s, null, null);
                return "";
            }
            if (s.team != null) return "this chat has a team already";
            String[] why = new String[1];
            Team t = Team.fromPage(c, s, in.optJSONObject("team") == null ? new JSONObject() : in.optJSONObject("team"), why);
            if (t == null) return why[0];
            Team.Draft d = in.optBoolean("draft") ? s.teamDraft : null;
            // (kept until the team is on, as on the phone, so a start that fails gives it back; not opened on the phone)
            if (d != null) d.shown = true;
            String ask = d != null ? Team.KICKOFF : Team.interview(t); // (the leader proposed it: it goes on with the task)
            // (once the leader is free, as on the phone: it may still be ending the turn that asked for this setup)
            NextAgent lead = Models.next(s); // (an agent picked while the chat works leads, not the one before it)
            hub.startTeamWhenFree(s, t, ask, lead.agent, lead.model);
            return "";
        });
        return err == null ? new JSONObject().put("error", "Buddy didn't answer") : err.isEmpty() ? new JSONObject() : new JSONObject().put("error", err);
    }

    /** A message from the page: into its chat, or a new chat with the default agent. */
    private static JSONObject send(Context c, String id, String text, JSONObject in,
                                   boolean linuxApproved, boolean hiddenApproved) throws Exception {
        // files sent with it: attachments uploaded first (their ids), and files put in the chat's Linux tools (paths)
        java.util.List<String> files = new java.util.ArrayList<>(), linux = new java.util.ArrayList<>();
        for (String f : WebPlaces.list(in.optJSONArray("files"))) {
            if (Attachments.validId(f) && Attachments.file(c, f).isFile()) files.add(f);
        }
        for (String p : WebPlaces.list(in.optJSONArray("linux"))) if (p.startsWith("/root/.buddy/")) linux.add(p);
        if ((text == null || text.trim().isEmpty()) && files.isEmpty() && linux.isEmpty()) return new JSONObject().put("error", "empty");
        final String said = text == null ? "" : text.trim();
        String[] chat = new String[1];
        String err = onMain(() -> {
            ChatHub hub = ChatHub.get(c);
            if (id == null) for (String p : linux) { // (a new chat has no folder of its own yet: the workspace only)
                java.io.File real = FilePlaces.fromLinux(c, p).getCanonicalFile();
                if (!FilePlaces.inside(real, FilePlaces.work(c).getCanonicalFile())) return "that file isn't in this chat's places";
            }
            Sessions.Session s;
            if (id == null) { // a new chat, as the page's New chat screen set it up (else as the phone starts one)
                if (in.optBoolean("dev") && !Prefs.devMode(c) && !linuxApproved
                        || in.optBoolean("background") && !Prefs.backgroundDefault(c) && !hiddenApproved)
                    return c.getString(R.string.web_unchanged);
                boolean auto = in.optBoolean("auto");
                String agent = auto ? Auto.firstAgent(c) : in.optString("agent", Prefs.backend(c));
                if (agent == null || !Account.known(agent)) return c.getString(R.string.web_unchanged);
                String folder = in.isNull("folder") ? null : in.getString("folder");
                if (folder != null && !folder.isEmpty()) {
                    if (folder.contains("/") || !FilePlaces.offeredProject(folder)) return c.getString(R.string.files_outside);
                    FilePlaces.folder(c, null, FilePlaces.project(c, folder));
                }
                if (!SetupState.signedIn(c, agent)) return "that agent isn't signed in on the phone";
                String model = in.optString("model");
                boolean offered = model.isEmpty();
                for (String[] o : Models.options(agent, true, model)) offered |= model.equals(o[0]);
                if (!offered) return "that model isn't one this agent has";
                s = hub.create(agent, false, in.has("dev") ? in.optBoolean("dev") && Linux.installed(c) : Prefs.devMode(c));
                if (auto) hub.setAuto(s, true);
                if (folder != null) hub.setFolder(s, folder);
                if (in.has("background")) s.background = in.optBoolean("background") && Prefs.backgroundPaired(c);
                if (!auto && !model.isEmpty()) hub.setModel(s, model);
            } else s = hub.sessions.find(id);
            Sessions.Session lead = s == null || s.parent.isEmpty() ? null : memberParent(c, s);
            if (lead != null) { // a team's member's own chat: as a message ticked for it in the team's chat
                if (said.trim().isEmpty() && files.isEmpty() && linux.isEmpty()) return ""; // (nothing to tell it)
                if (!linux.isEmpty() && Lite.on(s)) return "this chat runs on a model on the phone, which has no Linux tools for files";
                for (String p : linux) { // only what is in its own or its team's places, as for any chat
                    java.io.File real = FilePlaces.fromLinux(c, p).getCanonicalFile();
                    if (!FilePlaces.inside(real, FilePlaces.incoming(c, s.id).getCanonicalFile())
                            && !FilePlaces.inside(real, FilePlaces.incoming(c, lead.id).getCanonicalFile())
                            && !FilePlaces.inside(real, FilePlaces.work(c).getCanonicalFile())) return "that file isn't in this chat's places";
                }
                chat[0] = s.id;
                String e = Team.tell(hub, lead, lead.team.byId(s.member), null, said, files, linux.isEmpty() ? null : linux);
                return e == null ? "" : e;
            }
            if (s == null || s.incognito || !s.parent.isEmpty()) return "no such chat";
            if (!linux.isEmpty() && Lite.on(s)) return "this chat runs on a model on the phone, which has no Linux tools for files";
            // (a team chat takes a message while its leader works: as a note to it, and to the members ticked)
            chat[0] = s.id;
            for (String p : linux) { // only what is in this chat's own places, as the app's chips are
                java.io.File real = FilePlaces.fromLinux(c, p).getCanonicalFile();
                if (!FilePlaces.inside(real, FilePlaces.incoming(c, s.id).getCanonicalFile())
                        && !FilePlaces.inside(real, FilePlaces.work(c).getCanonicalFile())) return "that file isn't in this chat's places";
            }
            String e = s.team != null ? hub.sendTeam(s, said, files, linux, WebPlaces.list(in.optJSONArray("to"))) // (who it goes to: the page's boxes)
                    : files.isEmpty() && linux.isEmpty() ? hub.send(s, said) : hub.send(s, said, files, linux);
            return e == null ? "" : e;
        });
        JSONObject o = new JSONObject().put("chat", chat[0] == null ? JSONObject.NULL : chat[0]);
        if (err == null || !err.isEmpty()) o.put("error", err == null ? "Buddy didn't answer" : err);
        return o;
    }

    /** An answer to the card the page showed (only if it's still the one waiting: its text is compared). */
    private static JSONObject answer(JSONObject in) throws Exception {
        String shown = in.optString("text");
        String result = onMain(() -> {
            Cards b = BuddyCore.get().cards();
            if (b == null || b.pendingConfirmText() == null || !b.pendingConfirmText().equals(shown)
                    || hidden(b)) return "that card isn't waiting any more";
            if (in.optBoolean("stopCountdown")) b.stopCountdown();
            else if (in.has("option")) b.pickFromApp(in.getString("option"));
            else if (in.has("change")) b.changeFromApp(in.getString("change"));
            else b.answerFromApp(in.optBoolean("approve"));
            return "";
        });
        JSONObject o = new JSONObject();
        if (result == null || !result.isEmpty()) o.put("error", result == null ? "Buddy didn't answer" : result);
        return o;
    }

    private static boolean access(Context c, Device d, String key, String chat, boolean linux, boolean background)
            throws InterruptedException {
        return confirm(c, d, key, (linux ? c.getString(R.string.chat_linux_tools_title) + "\n" : "")
                + (background ? c.getString(R.string.chat_background) + "\n" : "") + chat);
    }

    static boolean confirm(Context c, Device d, String key, String what) throws InterruptedException {
        BuddyCore svc = BuddyCore.get();
        return askOnPhone(svc, c.getString(R.string.web_confirm_change, d.name) + "\n\n" + what).startsWith("APPROVED")
                && on(c) && device(c, key) != null;
    }

    private static volatile String pageCache;
    /** The page's words in the phone's language, by their names; FullFeatures.webLabels adds the full Buddy's parts'. */
    private static final int[] LABELS = {
            R.string.agents_new_chats, R.string.api_keys_anthropic_hint, R.string.api_keys_choose_search,
            R.string.api_keys_key_hint, R.string.api_keys_key_keep_hint, R.string.api_keys_key_optional_hint,
            R.string.api_keys_local_info, R.string.api_keys_name_hint, R.string.api_keys_openai_hint, R.string.api_keys_save,
            R.string.auto_move_down, R.string.auto_move_up, R.string.auto_name, R.string.auto_new_chat_sub,
            R.string.auto_row_help, R.string.auto_sheet_footer, R.string.auto_sheet_title, R.string.auto_skip,
            R.string.backup_row, R.string.backup_title, android.R.string.cancel, R.string.card_countdown,
            R.string.chat_agent_help, R.string.chat_agent_help_busy, R.string.chat_allowed, R.string.chat_allowed_short,
            R.string.chat_answer_hint, R.string.chat_approvals, R.string.chat_approvals_ask, R.string.chat_approvals_ask_sum,
            R.string.chat_approvals_routine, R.string.chat_approvals_routine_sum, R.string.chat_approvals_short,
            R.string.chat_approvals_strict, R.string.chat_approvals_strict_sum, R.string.chat_approve,
            R.string.chat_attach_description, R.string.chat_attach_files_linux_sub, R.string.chat_back,
            R.string.chat_card_needs_ok,
            R.string.chat_card_question, R.string.chat_change, R.string.chat_change_hint, R.string.chat_context,
            R.string.chat_context_compact, R.string.chat_copy, R.string.chat_deny, R.string.chat_earlier,
            R.string.chat_earlier_load, R.string.chat_edit, R.string.chat_edit_info, R.string.chat_edit_send,
            R.string.chat_edit_title, R.string.chat_effort, R.string.chat_effort_help, R.string.chat_fork,
            R.string.chat_group_chat, R.string.chat_input_hint, R.string.chat_input_hint_running, R.string.chat_linux_tools,
            R.string.chat_linux_tools_info, R.string.chat_linux_tools_turn_on, R.string.chat_menu_archive,
            R.string.chat_menu_pin, R.string.chat_menu_rename, R.string.chat_menu_unarchive, R.string.chat_menu_unpin,
            R.string.chat_model, R.string.chat_model_search, R.string.chat_model_subtitle, R.string.chat_model_title,
            R.string.chat_options, R.string.chat_own_folder, R.string.chat_quote, R.string.chat_quote_remove,
            R.string.chat_read_reply, R.string.chat_rename_title, R.string.chat_send, R.string.chat_send_now, R.string.chat_skip, R.string.chat_stop,
            R.string.chat_take_back, R.string.chat_team, R.string.chat_type_own_answer, R.string.cmd_sheet_ended,
            R.string.cmd_sheet_no_command, R.string.cmd_sheet_none, R.string.cmd_sheet_output_note,
            R.string.cmd_sheet_proc_line, R.string.cmd_sheet_proc_line_idle, R.string.cmd_sheet_running_for,
            R.string.cmd_sheet_title, R.string.common_close, R.string.common_set_up, R.string.computers_add,
            R.string.computers_added, R.string.computers_check_add,
            R.string.computers_copy_key, R.string.computers_host, R.string.computers_intro, R.string.computers_key_info,
            R.string.computers_key_making, R.string.computers_name_default, R.string.computers_need_linux,
            R.string.computers_port, R.string.computers_remove_text, R.string.computers_title, R.string.computers_user,
            R.string.conn_status_signed_in, R.string.delete_agent_record_info, R.string.delete_agent_records,
            R.string.delete_own_folder, R.string.engine_loading_info, R.string.engine_phone, R.string.engine_speed,
            R.string.engine_time_left, R.string.event_bt_on_named, R.string.event_charger_on, R.string.event_wifi_on,
            R.string.files_all_chats, R.string.files_attachments, R.string.files_copy_path, R.string.files_create,
            R.string.files_delete_title, R.string.files_empty, R.string.files_incoming, R.string.files_intro,
            R.string.files_link, R.string.files_mention, R.string.files_menu, R.string.files_name_hint,
            R.string.files_new_folder, R.string.files_open, R.string.files_project_make, R.string.files_project_set,
            R.string.files_project_text, R.string.files_project_title, R.string.files_project_yes, R.string.files_projects,
            R.string.files_show_hidden, R.string.files_this_chat, R.string.files_title, R.string.files_upload,
            R.string.go_key_hint, R.string.later_cancel, R.string.main_archived_title, R.string.main_card_other_session,
            R.string.main_chat_waiting, R.string.main_chat_working, R.string.main_delete_action, R.string.main_delete_title,
            R.string.main_empty_title, R.string.main_new_chat, R.string.main_new_chat_default, R.string.main_section_pinned,
            R.string.main_section_recent, R.string.main_section_working, R.string.mcp_key_hint, R.string.mcp_key_info,
            R.string.mcp_name_hint, R.string.mcp_row_none, R.string.mcp_title, R.string.mcp_url_hint, R.string.menu_hide,
            R.string.menu_open_chat, R.string.models_default, R.string.monitor_loading, R.string.monitor_refresh,
            R.string.monitor_running_now, R.string.new_chat_works_in, R.string.onphone_download, R.string.onphone_downloaded,
            R.string.perms_add_hint, R.string.perms_all_apps, R.string.perms_apps, R.string.perms_mode_trust,
            R.string.perms_title, R.string.prefs_accent_ocean, R.string.prefs_theme_dark, R.string.prefs_theme_light,
            R.string.rules_agent, R.string.rules_app, R.string.rules_approval,
            R.string.rules_approval_ask, R.string.rules_approval_ask_info, R.string.rules_approval_countdown,
            R.string.rules_approval_countdown_info, R.string.rules_approval_now, R.string.rules_approval_now_info,
            R.string.rules_from, R.string.rules_from_hint, R.string.rules_instruction, R.string.rules_instruction_hint,
            R.string.rules_limit, R.string.rules_limit_off, R.string.rules_model_default, R.string.rules_pick_app,
            R.string.rules_save, R.string.rules_seconds, R.string.rules_tag_off, R.string.rules_words,
            R.string.rules_words_hint, R.string.schedule_add_time, R.string.schedule_at_times, R.string.schedule_bt_allow,
            R.string.schedule_cap, R.string.schedule_cap_info, R.string.schedule_daily, R.string.schedule_days,
            R.string.schedule_also, R.string.schedule_events_info, R.string.schedule_inexact, R.string.schedule_info,
            R.string.schedule_message, R.string.schedule_message_hint, R.string.schedule_quiet, R.string.schedule_remove,
            R.string.schedule_remove_time, R.string.schedule_save, R.string.schedule_set, R.string.schedule_time,
            R.string.schedule_title, R.string.schedule_unlock_from, R.string.schedule_unlock_from_info,
            R.string.schedule_wake, R.string.schedule_wake_info, R.string.schedule_weekdays,
            R.string.schedule_wifi_any, R.string.schedule_wifi_location, R.string.schedule_wifi_named_note,
            R.string.schedules_none, R.string.schedules_pause, R.string.schedules_paused, R.string.schedules_reminder,
            R.string.schedules_resume, R.string.schedules_run_now, R.string.schedules_title, R.string.search_archived,
            R.string.search_found, R.string.search_none, R.string.search_title, R.string.settings_about,
            R.string.settings_about_sub, R.string.settings_agents, R.string.settings_agents_sub,
            R.string.settings_appearance_sub, R.string.settings_background, R.string.settings_background_sub,
            R.string.settings_safety, R.string.settings_safety_sub,
            R.string.settings_tools, R.string.settings_tools_sub, R.string.settings_voice_sub, R.string.setup_accent,
            R.string.setup_agents_tap, R.string.setup_agents_tap_info, R.string.setup_app_permissions,
            R.string.setup_app_permissions_info, R.string.setup_appearance, R.string.setup_mirror_custom_alpine,
            R.string.setup_mirror_custom_npm, R.string.setup_open_guide,
            R.string.setup_remove, R.string.setup_rules, R.string.setup_rules_info, R.string.setup_settings_subtitle,
            R.string.setup_settings_title, R.string.setup_step_name_background,
            R.string.setup_step_name_install, R.string.setup_step_signin_title, R.string.setup_step_try_title,
            R.string.setup_theme_mode, R.string.setup_voice, R.string.setup_voice_phone, R.string.signin_done,
            R.string.skills_desc_hint, R.string.skills_instructions_hint, R.string.skills_name_hint,
            R.string.skills_row_none, R.string.skills_title, R.string.storage_row, R.string.storage_show_all,
            R.string.storage_title, R.string.team_add, R.string.team_apps_diff, R.string.team_apps_diff_info,
            R.string.team_apps_none, R.string.team_apps_none_info, R.string.team_apps_turn, R.string.team_apps_turn_info,
            R.string.team_back_to_team, R.string.team_change_hint_leader, R.string.team_check, R.string.team_check_info,
            R.string.team_doer_n, R.string.team_doers, R.string.team_doers_info, R.string.team_everyone,
            R.string.team_fact_handoff, R.string.team_fact_rules, R.string.team_from_message, R.string.team_lead,
            R.string.team_lead_info, R.string.team_leader, R.string.team_member_of, R.string.team_off_info,
            R.string.team_off_title, R.string.team_off_yes, R.string.team_open_chat_of, R.string.team_open_panel,
            R.string.team_pipe, R.string.team_pipe_info, R.string.team_q_apps, R.string.team_q_apps_no_background,
            R.string.team_q_workspace, R.string.team_ready, R.string.team_sec_members, R.string.team_sec_shape,
            R.string.team_send_to, R.string.team_setup_title, R.string.team_show_all, R.string.team_start,
            R.string.team_step_n, R.string.team_tab_screens, R.string.team_then_asks, R.string.team_this_chat,
            R.string.team_to, R.string.team_to_n, R.string.team_waiting, R.string.team_worker_n, R.string.team_ws_look,
            R.string.team_ws_look_info, R.string.team_ws_same, R.string.team_ws_same_info, R.string.team_ws_sep,
            R.string.team_ws_sep_info, R.string.tools_chat_intro, R.string.tools_chat_title, R.string.tools_intro,
            R.string.tools_title, R.string.ui_nav_chats, R.string.ui_nav_settings, R.string.voice_bar_to_end,
            R.string.waiting_title, R.string.web_device_seen, R.string.web_devices_title, R.string.web_match_code,
            R.string.web_on_phone, R.string.web_pair_how, R.string.web_remove_text, R.string.web_remove_title,
            R.string.web_row, R.string.web_screens_info, R.string.web_screens_switch, R.string.web_settings_access,
            R.string.web_this_device, R.string.web_title, R.string.web_unchanged, R.string.work_full_screen,
            R.string.work_less
    };

    private static String page(Context c) throws Exception {
        String p = pageCache;
        if (p == null) try (InputStream in = c.getAssets().open("web/index.html")) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            pageCache = p = b.toString("UTF-8");
        }
        JSONObject words = new JSONObject().put("lang", Ui.locale(c).toLanguageTag())
                .put("rtl", c.getResources().getConfiguration().getLayoutDirection() == android.view.View.LAYOUT_DIRECTION_RTL);
        FullFeatures full = Edition.full(); // (the words of the full Buddy's own parts of the page)
        // What this app has, for the page to leave the rest out: not what is on now, so the full Buddy's page is the same
        // with phone control off.
        boolean has = full != null;
        words.put("caps", new JSONObject().put("edition", Edition.NAME).put("screen", has).put("background", has)
                .put("routines", has).put("updates", has).put("phoneControl", has));
        for (int[] labels : new int[][]{LABELS, full == null ? new int[0] : full.webLabels()})
            for (int id : labels) words.put(c.getResources().getResourceEntryName(id), c.getString(id));
        return p.replace("/*phone*/null", words.toString().replace("<", "\\u003c"));
    }

    /** The address to open on the other device, or null when Tailscale isn't up. */
    static String url(Context c) {
        InetAddress a = Tailnet.address(c);
        return a == null ? null : "http://" + a.getHostAddress() + ":" + McpServer.PORT + "/";
    }
}
